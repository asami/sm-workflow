package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.ai.runner.{AiRecordResponse, AiRunner}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.WorkflowContinuation
import GoalPhaseCoreReview as Core
import GoalPhaseNativeProgramRepair as Repair
import GoalPhaseReviewRouteAdmission as Admission
import NativeIncludedWorkAttempt as Attempt
import WorkflowAiDispatch.{Disposition, GenericOutcome, Judgement}
import Repair.given

/** Connects one bound repair attempt to the AI Core WorkOrder operation. */
private[admission] object GoalPhaseCoreRepair {
  final case class Dispatch(wire: Core.WorkOrderWire, entry: Core.Entry, limit: Int,
    store: Admission.Store, current: () => Consequence[Boolean])

  private val _owner = "sm.workflow.repair_owner_"
  private val _attempt = _owner + "attempt"
  private val _route = _owner + "route"
  private val _model = _owner + "model"
  private val _disposition = _owner + "disposition"

  def applies(binding: Attempt.Binding): Boolean =
    binding.kind == "phase-repair" && Repair.usesWorkOrderRouting(binding.input)

  def matches(binding: Attempt.Binding, dispatch: Dispatch): Boolean = {
    val wire = dispatch.wire
    val request = wire.request
    val work = request.work
    val kind = wire.classification.kind
    applies(binding) && request.identity == Attempt.identity(binding) &&
      work.session == binding.session && work.work == binding.continuation && work.candidate == binding.candidate &&
      _revision(binding).contains(work.revision) && request.allowPrepaid == _prepaid(binding) &&
      !wire.classification.independenceRequired &&
      Set(WorkflowAiThinkingPolicy.WorkKind.ProgramRepair, WorkflowAiThinkingPolicy.WorkKind.CompilerRepair)(kind) &&
      wire.entry(dispatch.limit, Some(dispatch.entry)).contains(dispatch.entry) &&
      (binding.requestSuffix match {
        case None => request.continuation.isEmpty
        case Some("followup-1") => request.continuation.nonEmpty
        case _ => false
      })
  }

  def executeC(runner: AiRunner, dispatch: Dispatch, binding: Attempt.Binding, judge: WorkflowAiDispatch.Judge,
    supply: () => Consequence[String], retainRejected: Attempt.RejectionCapture)(using ExecutionContext):
    Consequence[(Attempt.Outcome, GenericOutcome)] =
    Core.executeC(runner, dispatch.wire, dispatch.entry, dispatch.limit, dispatch.store, dispatch.current, judge,
      encode = Some(supply)).map { (response, effect) =>
      val outcome = _observe(binding, dispatch.entry, response, effect, judge, retainRejected)
      val metadata = _metadata(outcome)
      val disposition = outcome.status match {
        case "returned" => Disposition.ApiCompleted
        case "returned-unusable" if outcome.result.nonEmpty && receiptValid(binding, outcome) =>
          Disposition.NeedsAdditionalContext
        case "returned-unusable" => Disposition.ApiFailed
        case "not-dispatched" => Disposition.Unavailable
        case _ => Disposition.ApiUncertain
      }
      outcome -> GenericOutcome(disposition, None, None, None, response.record, None, metadata)
    }

  private def _observe(binding: Attempt.Binding, entry: Core.Entry, response: AiRecordResponse,
    effect: Option[Admission.Effect], judge: WorkflowAiDispatch.Judge,
    retainRejected: Attempt.RejectionCapture): Attempt.Outcome = {
    val metadata = response.metadata
    val status = metadata.getOrElse("ai.task.disposition", "")
    val fields = metadata.filterNot((key, _) => key.startsWith(_owner) || key == "ai.provider.http.body" ||
      key.startsWith("ai.provider.http.headers") || key == WorkflowRejectedProviderRecord.referenceKey ||
      key == WorkflowRejectedProviderRecord.unavailableKey) ++ effect.toVector.flatMap(value => Vector(
      _route -> value.route, _attempt -> value.attempt, _model -> value.model, _disposition -> value.disposition))
    val evidence = Some(Json.obj(fields.toVector.map((key, value) => key -> Json.fromString(value))*))
    def _terminal_ = {
      val kept = evidence.map { facts =>
        WorkflowAiDispatch.refusedAnswers(facts).lastOption.fold(facts) { answer =>
          facts.mapObject(WorkflowRejectedProviderRecord.mark(_, retainRejected(binding, answer.reason, answer.answer)))
        }
      }
      Attempt.Outcome("returned-unusable", "provider-terminal-failure", kept)
    }
    def _uncertain_ = Attempt.Outcome("uncertain", "provider-result-unconfirmed", evidence)

    status match {
      case "api-completed" | "completed" | "needs-additional-context" =>
        val needs = status == "needs-additional-context"
        val appropriate = needs || (status == "api-completed" && entry == Core.Entry.Bounded) ||
          (status == "completed" && entry == Core.Entry.Large)
        if (!appropriate || !_receipt(binding, fields, entry, if (needs) "needs-evidence" else "completed") ||
            !effect.exists(_confirms(_, response)))
          Attempt.Outcome("uncertain", "provider-result-unbound", evidence)
        else (judge(response.record), WorkflowRejectedProviderRecord.snapshot(response.record)) match {
          case (Judgement.Accepted, Some(result)) if !needs =>
            Attempt.Outcome("returned", "included-provider-result", evidence, Some(result))
          case (Judgement.NeedsContext, Some(result)) if needs =>
            Attempt.contextIncomplete(binding, result, evidence, retainRejected)
          case _ => _terminal_
        }
      case "not-started" | "unavailable" | "api-declined" if effect.isEmpty =>
        Attempt.Outcome("not-dispatched", "provider-declined", evidence)
      case "unavailable" | "api-declined" if effect.exists(_.disposition == "failed") => _terminal_
      case "api-failed" | "no-usable-answer" | "evaluation-failed" | "route-preparation-failed"
          if effect.forall(_.disposition == "failed") => _terminal_
      case "api-uncertain" if effect.forall(_.disposition == "uncertain") =>
        Attempt.Outcome("returned-unusable", "provider-execution-uncertain", evidence)
      case _ => _uncertain_
    }
  }

  private def _confirms(effect: Admission.Effect, response: AiRecordResponse): Boolean = {
    val receipt = effect.receipt.hcursor
    val metadata = response.metadata
    response.model.nonEmpty && response.model == metadata.get("ai.execution.model") &&
      receipt.get[String]("model").toOption == response.model &&
      receipt.get[String]("provider").toOption == metadata.get("ai.execution.provider") &&
      receipt.get[String]("provider_request_id").toOption == metadata.get("ai.provider.http.request-id") &&
      receipt.get[String]("reservation_basis").toOption == metadata.get("ai.usage.reservation_basis")
  }

  def receiptValid(binding: Attempt.Binding, outcome: Attempt.Outcome): Boolean = {
    val expected = outcome.status match {
      case "returned" => Some("completed")
      case "returned-unusable" if outcome.reason == "provider-context-incomplete" => Some("needs-evidence")
      case _ => None
    }
    val metadata = _metadata(outcome)
    (for {
      entry <- retainedEntry(outcome)
      disposition <- expected
    } yield _receipt(binding, metadata, entry, disposition)).contains(true)
  }

  def terminalUncertaintyValid(binding: Attempt.Binding, outcome: Attempt.Outcome): Boolean = {
    val metadata = _metadata(outcome)
    applies(binding) && outcome.result.isEmpty &&
      retainedEntry(outcome).nonEmpty && metadata.get("ai.task.id").contains(Attempt.identity(binding)) &&
      metadata.get("ai.task.work_identity").contains(binding.continuation) &&
      metadata.get("ai.task.disposition").contains("api-uncertain") &&
      metadata.get(_disposition).forall(_ == "uncertain")
  }

  private def _receipt(binding: Attempt.Binding, metadata: Map[String, String], entry: Core.Entry,
    disposition: String): Boolean = {
    val id = Attempt.identity(binding)
    val model = metadata.get("ai.execution.model")
    val status = if (disposition == "needs-evidence") "needs-additional-context"
      else if (entry == Core.Entry.Bounded) "api-completed" else "completed"
    val contract = if (entry == Core.Entry.Bounded) Core.workOrderCapability else Core.largeWorkOrderCapability
    applies(binding) && metadata.get("ai.task.contract").contains(contract) &&
      metadata.get("ai.task.id").contains(id) && metadata.get("ai.task.work_identity").contains(binding.continuation) &&
      metadata.get("ai.task.disposition").contains(status) && metadata.get(_disposition).contains(disposition) &&
      metadata.get(_model).exists(_valid_id) && model.exists(_valid_id) && _response_identity(metadata).nonEmpty &&
      (entry match {
        case Core.Entry.Bounded =>
          val policy = if (_prepaid(binding)) Core.Policy.Default else Core.Policy.VerifiedFree
          metadata.get("ai.task.routing_policy").contains(policy.wire) && _active(metadata).exists { (route, attempt) =>
            metadata.get(_route).contains(route) && metadata.get(_attempt).contains(attempt)
          } && WorkflowAiDispatch.phaseReceiptValid(metadata, id, binding.continuation, model,
            allowClaude = true, allowPrepaid = _prepaid(binding))
        case Core.Entry.Large =>
          metadata.get("ai.task.route").contains("claude-cli") && metadata.get(_route).contains("claude-cli") &&
            metadata.get("ai.execution.provider").contains("claude-code") && !metadata.contains("ai.usage.reservation_basis") &&
            metadata.get("ai.task.candidate_identity").contains(binding.candidate) &&
            metadata.get("ai.task.candidate_revision").exists(value => _revision(binding).contains(value)) &&
            metadata.get("ai.task.attempt_id").contains(id) && metadata.get(_attempt).contains(id)
      })
  }

  private def _revision(binding: Attempt.Binding): Option[String] =
    binding.input.as[Repair.Material].toOption.flatMap(Repair.workC(_).toOption).flatMap(_.current match {
      case order: WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request] => Some(order.request.expectedRevision.value.toString)
      case _ => None
    })

  private def _prepaid(binding: Attempt.Binding): Boolean = Repair.usesPrepaidRouting(binding.input)

  private def _active(metadata: Map[String, String]): Option[(String, String)] = for {
    routes <- metadata.get("ai.task.route_attempts").flatMap(io.circe.parser.parse(_).toOption)
    active <- routes.hcursor.get[String]("active_attempt_id").toOption
    entries <- routes.hcursor.get[Vector[Json]]("attempts").toOption
    entry <- entries.find(_.hcursor.get[String]("attempt_id").contains(active))
    route <- entry.hcursor.get[String]("route").toOption
  } yield (route, active)

  def continuation(binding: Attempt.Binding, outcome: Attempt.Outcome, reference: String): Option[Admission.Continuation] = {
    val metadata = _metadata(outcome)
    if (binding.requestSuffix.nonEmpty || outcome.status != "returned-unusable" || outcome.result.isEmpty ||
      outcome.reason != "provider-context-incomplete" || !receiptValid(binding, outcome) || !_valid_id(reference)) None
    else for {
      attempt <- metadata.get(_attempt)
      route <- metadata.get(_route)
      model <- metadata.get(_model)
    } yield Admission.Continuation(Attempt.identity(binding), attempt, route, model, reference)
  }

  def retainedEntry(outcome: Attempt.Outcome): Option[Core.Entry] = _metadata(outcome).get("ai.task.contract") match {
    case Some(Core.workOrderCapability) => Some(Core.Entry.Bounded)
    case Some(Core.largeWorkOrderCapability) => Some(Core.Entry.Large)
    case _ => None
  }

  def responseIdentity(outcome: Attempt.Outcome): Option[String] = {
    val metadata = _metadata(outcome)
    retainedEntry(outcome).filter(_ => (outcome.status == "returned" && metadata.get(_disposition).contains("completed")) ||
      (outcome.status == "returned-unusable" && outcome.reason == "provider-context-incomplete" &&
        metadata.get(_disposition).contains("needs-evidence"))).flatMap(_ => _response_identity(metadata))
  }

  private def _response_identity(metadata: Map[String, String]): Option[String] =
    metadata.get("ai.provider.http.request-id").filter(_valid_id).orElse {
      metadata.get("ai.execution.provider") match {
        case Some("openai") => metadata.get("openai.response_id").filter(_.matches("(?:resp_|chatcmpl-)[A-Za-z0-9_-]{1,128}"))
        case Some("ollama" | "claude-code") => metadata.get(_attempt).filter(_valid_id)
        case _ => None
      }
    }

  private def _metadata(outcome: Attempt.Outcome): Map[String, String] =
    outcome.evidence.toVector.flatMap(_.asObject.toVector.flatMap(_.toVector)).flatMap { (key, value) =>
      value.asString.map(key -> _)
    }.toMap

  private def _valid_id(value: String): Boolean = WorkflowAiDispatch.WorkflowAiId.isValidValue(value)
}
