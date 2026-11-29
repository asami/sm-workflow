package org.simplemodeling.textus.smworkflow.admission

import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import scala.util.control.NonFatal
import io.circe.Json
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.{Conclusion, Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.spi.ai.runner.{AiRecordResponse, AiRunner}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import GoalPhaseApiReview.{BoundedRecordResult, BoundedRecordTask}

/** Retains the provider attempt at the owning native workflow frontier.
  * @since   Nov. 29, 2026
  * @version Nov. 29, 2026
  */
private[admission] object NativeIncludedWorkAttempt {
  final case class Binding(session: String, sourceRevision: Long, kind: String, continuation: String,
    candidate: String, input: Json)
  final case class Outcome(status: String, reason: String, evidence: Option[Json] = None, result: Option[Json] = None)
  final case class Retained(record: InstanceRecord, binding: Binding, outcome: Option[Outcome])
  private final case class Attempt(binding: Binding, outcome: Option[Outcome])

  def identity(binding: Binding): String = _identity(binding.session, binding.kind, binding.continuation)

  def resultReference(binding: Binding): ContextReference = {
    val reference = _reference(identity(binding), "result")
    ContextReference(reference.identity, reference.revision)
  }

  def responseIdentity(outcome: Outcome): Option[String] = outcome.evidence.flatMap { facts =>
    val cursor = facts.hcursor
    cursor.get[String]("openai.response_id").toOption.filter(_.matches("(?:resp_|chatcmpl-)[A-Za-z0-9_-]{1,128}"))
      .orElse(cursor.downField("providerHttp").get[String]("requestId").toOption.filter(_.matches("req_[A-Za-z0-9_-]{1,128}")))
  }

  def summary(retained: Retained): String = {
    val work = "OpenAI " + retained.binding.kind + " " + retained.binding.continuation
    retained.outcome match {
      case None => work + " remains uncertain after its retained intent."
      case Some(outcome) =>
        val facts = outcome.evidence.toVector.flatMap(GoalPhaseApiReview.boundedUsageSummary)
        work + " " + outcome.status + " (" + (outcome.reason +: facts).mkString(", ") + ")."
    }
  }

  def startC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    configuration: Configuration, core: ActionCall.Core, original: InstanceRecord, binding: Binding,
    selected: Either[String, (AiRunner, BoundedRecordTask)]): Consequence[Retained] = for {
    _ <- if (_valid_binding(binding) && original.identity.value == binding.session &&
        original.revision.value == binding.sourceRevision && _valid_selection(binding, selected)) Consequence.unit
      else _conflict("dispatch crosses its source or task binding")
    adapter <- storage.bindMechanicalC(operation, _codec)
    initial = Attempt(binding, None)
    intended <- _save_c(adapter, configuration, core, original, initial, "intent")
    // Only the verified conditional transition above grants this call its send.
    outcome = selected match {
      case Left(reason) => Outcome("not-dispatched", reason)
      case Right((runner, task)) => _invoke(core, runner, task.copy(includedOnly = true))
    }
    saved <- _save_c(adapter, configuration, core, intended, initial.copy(outcome = Some(outcome)), "result")
  } yield Retained(saved, binding, Some(outcome))

  def retainedC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity, core: ActionCall.Core,
    current: InstanceRecord, kind: String, continuation: String): Consequence[Option[Retained]] = for {
    _ <- current.validateC
    _ <- if (_task_kinds.contains(kind) && _text(continuation)) Consequence.unit
      else _conflict("retained lookup crosses its work kind or continuation")
    key = _identity(current.identity.value, kind, continuation)
    intentref = _reference(key, "intent")
    resultref = _reference(key, "result")
    adapter <- storage.bindMechanicalC(operation, _codec)
    intent <- adapter.loadRetainedC(intentref)(using core.executionContext)
    saved <- adapter.loadRetainedC(resultref)(using core.executionContext)
    retained <- intent match {
      case None if saved.isEmpty && !current.history.exists(_.causation.value == intentref.identity) =>
        Consequence.success(Option.empty[Retained])
      case None => _conflict("retained result or history has no native intent")
      case Some(found) =>
        val initial = found.receipt.payload.value
        val binding = initial.binding
        for {
          _ <- if (binding.session == current.identity.value && binding.kind == kind && binding.continuation == continuation &&
              initial.outcome.isEmpty) Consequence.unit else _conflict("retained intent crosses its lookup")
          original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(binding.sourceRevision))
          _ <- if (found.receipt.current == original && original.suspension.isEmpty) Consequence.unit
            else _conflict("retained intent crosses its actual source")
          intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, original, found.receipt.next, intentref.identity)
          result <- saved match {
            case None if current == intended && found.current == intended => Consequence.success(Retained(intended, binding, None))
            case None => _conflict("native history crossed an incomplete provider attempt")
            case Some(completion) =>
              val actual = completion.receipt.payload.value
              for {
                _ <- if (actual.binding == binding && actual.outcome.nonEmpty && completion.receipt.current == intended)
                  Consequence.unit else _conflict("retained result crosses its actual intent")
                record <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, completion.receipt.next, resultref.identity)
              } yield Retained(record, binding, actual.outcome)
          }
        } yield Some(result)
    }
  } yield retained

  private val _task_kinds = Map("repository-review" -> "independent-review", "phase-review" -> "independent-review",
    "repository-repair" -> "program-repair", "phase-repair" -> "program-repair")
  private val _skip_reasons = Set("bounded-runner-unavailable", "incomplete-context", "package-size-limit",
    "unsupported-work-shape", "scope-unavailable", "independence-unavailable")
  private val _refusal_reasons = Set("no-verified-candidate", "known-exhausted", "provider-declined", "provider-budget-blocked")
  private val _unusable_reasons = Set("provider-terminal-failure", "unsupported-provider-result", "provider-context-incomplete")
  private val _uncertain_reasons = Set("provider-result-unbound", "provider-result-unconfirmed")

  private val _codec: WorkflowResultJsonV1.PayloadCodec[Attempt] = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "NativeIncludedWorkAttempt"
    def encode(value: Attempt): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-included-work-attempt.v1"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, Attempt] = for {
      attempt <- value.hcursor.get[Attempt]("payload").left.map(_.message)
      _ <- Either.cond(encode(attempt) == value && _valid_binding(attempt.binding) && attempt.outcome.forall(_valid_outcome),
        (), "invalid native included work attempt")
    } yield attempt
  }

  private def _valid_binding(binding: Binding): Boolean =
    binding.sourceRevision > 0 && binding.sourceRevision <= Long.MaxValue - 2 && _task_kinds.contains(binding.kind) &&
      Vector(binding.session, binding.continuation, binding.candidate).forall(_text) && binding.input != null &&
      WorkflowMechanicalTransition.keyC(_reference(identity(binding), "result")).isSuccess

  private def _valid_selection(binding: Binding, selected: Either[String, (AiRunner, BoundedRecordTask)]): Boolean = selected match {
    case Left(reason) => _skip_reasons(reason)
    case Right((_, task)) =>
      _task_kinds.get(binding.kind).contains(task.kind) && task.attempt == identity(binding) &&
        task.continuation == binding.continuation && task.inputReference == identity(binding) + ":input"
  }

  private def _valid_outcome(outcome: Outcome): Boolean = outcome.evidence.forall(_.isObject) && (outcome.status match {
    case "not-dispatched" => (_skip_reasons(outcome.reason) || _refusal_reasons(outcome.reason)) && outcome.result.isEmpty
    case "returned" => outcome.reason == "included-provider-result" && _included_receipt(outcome) && outcome.result.exists(_.isObject)
    case "returned-unusable" => _unusable_reasons(outcome.reason) && outcome.result.isEmpty &&
      (outcome.reason == "provider-terminal-failure" || _included_receipt(outcome))
    case "uncertain" => _uncertain_reasons(outcome.reason) && outcome.result.isEmpty
    case _ => false
  })

  private def _included_receipt(outcome: Outcome): Boolean = responseIdentity(outcome).nonEmpty && outcome.evidence.exists { facts =>
    val cursor = facts.hcursor
    cursor.get[String]("ai.execution.provider").toOption.contains("openai") &&
      cursor.get[String]("ai.execution.model").toOption.exists(_text) &&
      cursor.get[String]("ai.usage.reservation_basis").toOption.exists(Set("verified-daily-reservation",
        "verified-promotional-credit-reservation"))
  }

  private def _invoke(core: ActionCall.Core, runner: AiRunner, task: BoundedRecordTask): Outcome = try {
    var refusal = Option.empty[Json]
    def _capture_refusal_(failure: Conclusion): Unit = refusal = GoalPhaseApiReview.boundedFailureEvidence(failure)
    GoalPhaseApiReview.boundedRecord(runner, task, _capture_refusal_, _capture_refusal_)(using core.executionContext) match {
      case BoundedRecordResult.Completed(response) => _returned(response)
      case BoundedRecordResult.Declined =>
        val reason = refusal.flatMap(_.hcursor.get[String]("ai.usage.allowance_refusal").toOption)
          .filter(Set("no-verified-candidate", "known-exhausted")).getOrElse("provider-declined")
        Outcome("not-dispatched", reason, refusal)
      case BoundedRecordResult.Blocked(_) => Outcome("not-dispatched", "provider-budget-blocked", refusal)
      case BoundedRecordResult.Failed(conclusion) =>
        Outcome("returned-unusable", "provider-terminal-failure", GoalPhaseApiReview.boundedFailureEvidence(conclusion))
      case BoundedRecordResult.Unbound(_, _, _) => Outcome("uncertain", "provider-result-unbound")
      case BoundedRecordResult.Uncertain(conclusion) =>
        Outcome("uncertain", "provider-result-unconfirmed", GoalPhaseApiReview.boundedFailureEvidence(conclusion))
    }
  } catch {
    case NonFatal(_) => Outcome("uncertain", "provider-result-unconfirmed")
  }

  private def _returned(response: AiRecordResponse): Outcome = {
    val evidence = GoalPhaseApiReview.boundedRecordEvidence(response)
    val unbound = Outcome("uncertain", "provider-result-unbound", evidence)
    if (!_included_receipt(unbound) || !evidence.flatMap(_.hcursor.get[String]("ai.execution.model").toOption)
        .exists(response.model.contains)) unbound
    else response.record.toJsonStringC.toOption.flatMap(io.circe.parser.parse(_).toOption).filter(_.isObject) match {
      case Some(result) if result.hcursor.get[String]("outcome").toOption.contains("insufficient-context") =>
        Outcome("returned-unusable", "provider-context-incomplete", evidence)
      case Some(result) => Outcome("returned", "included-provider-result", evidence, Some(result))
      case None => Outcome("returned-unusable", "unsupported-provider-result", evidence)
    }
  }

  private def _save_c(adapter: WorkflowManagedMechanicalTransition[Attempt], configuration: Configuration,
    core: ActionCall.Core, previous: InstanceRecord, attempt: Attempt, boundary: String): Consequence[InstanceRecord] = for {
    progression <- previous.currentProgression.filter(_ => previous.lifecycle == Lifecycle.Active && previous.suspension.isEmpty)
      .map(Consequence.success).getOrElse(_conflict("provider attempt requires an active unsuspended frontier"))
    _ <- _codec.decode(_codec.encode(attempt)).fold(_conflict, _ => Consequence.unit)
    reference = _reference(identity(attempt.binding), boundary)
    entry = GoalPhaseNativeRun.history(previous, progression.value, reference.identity)
    expected <- previous.appendC(previous.revision, entry)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration, reference, previous, previous.revision,
      entry, TypedValue(_codec.typeIdentity, attempt)), pure)(using core.executionContext)
    _ <- if (saved.receipt.current == previous && saved.receipt.next == expected && saved.receipt.payload.value == attempt)
      Consequence.unit else _conflict("provider checkpoint did not retain the exact native transition")
  } yield saved.receipt.next

  private def _identity(session: String, kind: String, continuation: String): String =
    "native-included-work:" + URLEncoder.encode(session, UTF_8) + ":" + kind + ":" + URLEncoder.encode(continuation, UTF_8)

  private def _reference(attempt: String, boundary: String): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(attempt + ":" + boundary, "1")

  private def _text(value: String): Boolean =
    Option(value).exists(text => text.nonEmpty && text.length <= 4096 && text.trim == text && !text.exists(_.isControl))

  private def _conflict[A](reason: String): Consequence[A] = Consequence.stateConflict("Native included work: " + reason)
}
