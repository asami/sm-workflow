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
  *  version Nov. 30, 2026
  * @version Dec.  3, 2026
  */
private[admission] object NativeIncludedWorkAttempt {
  final case class Binding(session: String, sourceRevision: Long, kind: String, continuation: String,
    candidate: String, input: Json, decision: Option[WorkflowAiDispatch.Decision] = None)
  private given io.circe.Encoder.AsObject[Binding] = io.circe.generic.semiauto.deriveEncoder[Binding]
    .mapJsonObject(_.filter { case (key, value) => key != "decision" || !value.isNull })
  private given io.circe.Decoder[Binding] = io.circe.generic.semiauto.deriveDecoder[Binding]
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
    val legacy = cursor.get[String]("openai.response_id").toOption.filter(_.matches("(?:resp_|chatcmpl-)[A-Za-z0-9_-]{1,128}"))
      .orElse(cursor.downField("providerHttp").get[String]("requestId").toOption.filter(_.matches("req_[A-Za-z0-9_-]{1,128}")))
    val metadata = facts.asObject.toVector.flatMap(_.toVector).flatMap { case (key, value) => value.asString.map(key -> _) }.toMap
    val phase = metadata.get("ai.task.route_attempts").flatMap(io.circe.parser.parse(_).toOption).flatMap { json =>
      val c = json.hcursor
      for {
        request <- c.get[String]("request_id").toOption
        work <- c.get[String]("work_identity").toOption
        if WorkflowAiDispatch.phaseReceiptValid(metadata, request, work, metadata.get("ai.execution.model"))
        id <- metadata.get("ai.provider.http.request-id").filter(_text).orElse(
          Option.when(metadata.get("ai.execution.provider").contains("ollama"))(c.get[String]("active_attempt_id").toOption).flatten)
      } yield id
    }
    phase.orElse(legacy)
  }

  def workerIdentity(outcome: Outcome): Option[String] = for {
    id <- responseIdentity(outcome)
    provider = outcome.evidence.flatMap(_.hcursor.get[String]("ai.execution.provider").toOption).getOrElse("openai")
    if Set("openai", "ollama")(provider)
  } yield provider + ":" + id

  def summary(retained: Retained): String = {
    val provider = retained.outcome.flatMap(_.evidence).flatMap(_.hcursor.get[String]("ai.execution.provider").toOption)
      .filter(Set("openai", "ollama")).getOrElse("OpenAI")
    val work = provider + " " + retained.binding.kind + " " + retained.binding.continuation
    retained.outcome match {
      case None => work + " remains uncertain after its retained intent."
      case Some(outcome) =>
        val facts = outcome.evidence.toVector.flatMap(GoalPhaseApiReview.boundedUsageSummary)
        val prior = outcome.evidence.toVector.flatMap(_.hcursor.get[String]("ai.task.api_disposition").toOption)
          .map("prior API=" + _)
        val missing = outcome.result.toVector.flatMap(result => missingEvidence(retained.binding, result))
          .map(value => "missing evidence=" + value.reason)
        work + " " + outcome.status + " (" + (Vector(outcome.reason) ++ missing ++ prior ++ facts).mkString(", ") + ")."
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
      case Right((runner, task)) => _invoke(core, runner, task.copy(includedOnly = true), binding)
    }
    saved <- _save_c(adapter, configuration, core, intended, initial.copy(outcome = Some(outcome)), "result")
  } yield Retained(saved, binding, Some(outcome))

  def startGenericC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    configuration: Configuration, core: ActionCall.Core, original: InstanceRecord, binding: Binding,
    runner: AiRunner, work: WorkflowAiDispatch.GenericWork, encode: () => Consequence[String]): Consequence[Retained] = for {
    _ <- if (_valid_binding(binding) && original.identity.value == binding.session &&
      original.revision.value == binding.sourceRevision && work.scope.identity == identity(binding) &&
      work.workIdentity == binding.continuation && work.scope.candidate.contains(binding.candidate)) Consequence.unit
      else _conflict("generic dispatch crosses its source or task binding")
    adapter <- storage.bindMechanicalC(operation, _codec)
    initial = Attempt(binding, None)
    intended <- _save_c(adapter, configuration, core, original, initial, "intent")
    outcome = try WorkflowAiDispatch.dispatchRetainedC(runner, work, encode, core)(using core.executionContext) match {
      case Consequence.Success(value) => _generic_outcome(value, binding)
      case Consequence.Failure(conclusion) => Outcome("uncertain", "provider-result-unconfirmed",
        Some(WorkflowAiDispatch.conclusionEvidence(conclusion)))
    } catch { case NonFatal(_) => Outcome("uncertain", "provider-result-unconfirmed") }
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
      _ <- Either.cond(encode(attempt) == value && _valid_binding(attempt.binding) && attempt.outcome.forall(outcome =>
        _valid_outcome(attempt.binding, outcome) && (outcome.status != "caller-execution" || _generic_caller(attempt.binding, outcome)) &&
          (outcome.status != "returned" || _phase_receipt(attempt.binding, outcome) || attempt.binding.decision.forall(decision =>
          outcome.evidence.flatMap(_.hcursor.get[String]("ai.execution.model").toOption).contains(decision.model)))),
        (), "invalid native included work attempt")
    } yield attempt
  }

  private def _valid_binding(binding: Binding): Boolean =
    binding.sourceRevision > 0 && binding.sourceRevision <= Long.MaxValue - 2 && _task_kinds.contains(binding.kind) &&
      Vector(binding.session, binding.continuation, binding.candidate).forall(_text) && binding.input != null &&
      binding.decision != null && binding.decision.forall(d => WorkflowAiDispatch.decisionValid(
        GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, d.role, GoalPhaseDispatchPolicy.chain(d.role),
          "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges), d)) &&
      WorkflowMechanicalTransition.keyC(_reference(identity(binding), "result")).isSuccess

  private def _valid_selection(binding: Binding, selected: Either[String, (AiRunner, BoundedRecordTask)]): Boolean = selected match {
    case Left(reason) => _skip_reasons(reason)
    case Right((_, task)) =>
      _task_kinds.get(binding.kind).contains(task.kind) && task.attempt == identity(binding) &&
        task.continuation == binding.continuation && task.inputReference == identity(binding) + ":input" &&
        binding.decision.forall(d => d.transport == "api" && task.requestedModel.contains(d.model) &&
          task.executionClass == d.executionClass)
  }

  private def _valid_outcome(binding: Binding, outcome: Outcome): Boolean = outcome.evidence.forall(_.isObject) && (outcome.status match {
    case "not-dispatched" => (_skip_reasons(outcome.reason) || _refusal_reasons(outcome.reason)) && outcome.result.isEmpty
    case "returned" => outcome.reason == "included-provider-result" && (_included_receipt(outcome) || _phase_receipt(binding, outcome)) && outcome.result.exists(_.isObject)
    case "returned-unusable" => _unusable_reasons(outcome.reason) &&
      (outcome.result.isEmpty || (outcome.reason == "provider-context-incomplete" &&
        outcome.result.exists(missingEvidence(binding, _).nonEmpty))) &&
      (outcome.reason == "provider-terminal-failure" || _included_receipt(outcome) || _phase_receipt(binding, outcome))
    case "uncertain" => _uncertain_reasons(outcome.reason) && outcome.result.isEmpty
    case "caller-execution" => _text(outcome.reason) && outcome.result.isEmpty && outcome.evidence.nonEmpty
    case _ => false
  })

  private def _generic_caller(binding: Binding, outcome: Outcome): Boolean = outcome.evidence.exists { facts =>
    val cursor = facts.hcursor
    cursor.get[String]("ai.task.contract").contains("textus-ai.generic-dispatch.v1") &&
      cursor.get[String]("ai.task.id").contains(identity(binding)) &&
      cursor.get[String]("ai.task.disposition").contains("caller-execution") &&
      cursor.get[String]("ai.task.reason").contains(outcome.reason) &&
      cursor.get[String]("ai.task.caller_model").toOption.exists(_text) &&
      cursor.get[String]("ai.task.caller_effort").toOption.exists(_text) &&
      cursor.get[Option[String]]("ai.task.api_disposition").toOption.flatten.forall(
        Set("api-declined", "api-failed", "api-uncertain")) &&
      ((cursor.get[Option[String]]("ai.task.api_disposition").toOption.flatten,
        cursor.get[Option[String]]("ai.task.api_result").toOption.flatten) match {
      case (None, None) => true
      case (Some(disposition), Some(raw)) =>
        io.circe.parser.parse(raw).toOption.exists { value =>
          val result = value.hcursor
          result.get[String]("schema_version").contains("textus-ai.api-observation.v1") &&
            result.get[String]("request_id").contains(identity(binding)) &&
            result.get[String]("work_identity").contains(binding.continuation) &&
            result.get[String]("result_identity").contains("GoalPhaseWorkResult") &&
            result.get[String]("disposition").contains(disposition) &&
            result.get[String]("reason").contains(outcome.reason)
        }
      case _ => false
      })
  }

  private def _generic_outcome(value: WorkflowAiDispatch.GenericOutcome, binding: Binding): Outcome = {
    val evidence = Some(Json.obj(value.metadata.toVector.map { case (key, entry) => key -> Json.fromString(entry) }*))
    value.disposition match {
      case WorkflowAiDispatch.Disposition.CallerExecution => Outcome("caller-execution", value.reason.map(_.wire).getOrElse("missing reason"), evidence)
      case WorkflowAiDispatch.Disposition.ApiCompleted =>
        val bound = Outcome("uncertain", "provider-result-unbound", evidence)
        if (!_included_receipt(bound) && !value.metadata.contains("ai.task.route_attempts")) bound
        else value.record.toJsonStringC.toOption.flatMap(io.circe.parser.parse(_).toOption).filter(_.isObject) match {
          case Some(result) if result.hcursor.get[String]("outcome").toOption.contains("insufficient-context") =>
            Outcome("returned-unusable", "provider-context-incomplete", evidence,
              Option.when(missingEvidence(binding, result).nonEmpty)(result))
          case Some(result) => Outcome("returned", "included-provider-result", evidence, Some(result))
          case None => Outcome("returned-unusable", "unsupported-provider-result", evidence)
        }
      case WorkflowAiDispatch.Disposition.Unavailable | WorkflowAiDispatch.Disposition.ApiDeclined =>
        Outcome("not-dispatched", "provider-declined", evidence)
      case WorkflowAiDispatch.Disposition.ApiFailed => Outcome("returned-unusable", "provider-terminal-failure", evidence)
      case _ => Outcome("uncertain", "provider-result-unconfirmed", evidence)
    }
  }

  private def _phase_receipt(binding: Binding, outcome: Outcome): Boolean = outcome.evidence.exists { evidence =>
    val metadata = evidence.asObject.toVector.flatMap(_.toVector).flatMap { case (key, value) => value.asString.map(key -> _) }.toMap
    WorkflowAiDispatch.phaseReceiptValid(metadata, identity(binding), binding.continuation, metadata.get("ai.execution.model"))
  }

  private def _included_receipt(outcome: Outcome): Boolean = responseIdentity(outcome).nonEmpty && outcome.evidence.exists { facts =>
    val cursor = facts.hcursor
    cursor.get[String]("ai.execution.provider").toOption.contains("openai") &&
      cursor.get[String]("ai.execution.model").toOption.exists(_text) &&
      cursor.get[String]("ai.usage.reservation_basis").toOption.exists(Set("verified-daily-reservation",
        "verified-promotional-credit-reservation"))
  }

  private def _invoke(core: ActionCall.Core, runner: AiRunner, task: BoundedRecordTask, binding: Binding): Outcome = try {
    var refusal = Option.empty[Json]
    def _capture_refusal_(failure: Conclusion): Unit = refusal = GoalPhaseApiReview.boundedFailureEvidence(failure)
    GoalPhaseApiReview.boundedRecord(runner, task, _capture_refusal_, _capture_refusal_)(using core.executionContext) match {
      case BoundedRecordResult.Completed(response) => _returned(response, binding)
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

  private def _returned(response: AiRecordResponse, binding: Binding): Outcome = {
    val evidence = GoalPhaseApiReview.boundedRecordEvidence(response)
    val unbound = Outcome("uncertain", "provider-result-unbound", evidence)
    if (!_included_receipt(unbound) || !evidence.flatMap(_.hcursor.get[String]("ai.execution.model").toOption)
        .exists(response.model.contains)) unbound
    else response.record.toJsonStringC.toOption.flatMap(io.circe.parser.parse(_).toOption).filter(_.isObject) match {
      case Some(result) if result.hcursor.get[String]("outcome").toOption.contains("insufficient-context") =>
        Outcome("returned-unusable", "provider-context-incomplete", evidence,
          Option.when(missingEvidence(binding, result).nonEmpty)(result))
      case Some(result) => Outcome("returned", "included-provider-result", evidence, Some(result))
      case None => Outcome("returned-unusable", "unsupported-provider-result", evidence)
    }
  }

  final case class MissingRange(path: String, firstLine: Int, lastLine: Int)
  final case class MissingEvidence(reason: String, ranges: Vector[MissingRange])

  /** Validate against retained source, not a provider-supplied path inventory. */
  def missingEvidence(binding: Binding, result: Json): Option[MissingEvidence] = for {
    _ <- Option.when(binding.kind == "phase-repair")(())
    if binding.input.hcursor.get[String]("tree").toOption.contains(binding.candidate)
    if result.noSpaces.getBytes(UTF_8).length <= 16384
    _ <- result.asObject.filter(obj => obj.keys.toSet.subsetOf(Set("outcome", "summary", "files", "issues", "acceptance", "missingEvidence")))
    if result.hcursor.get[String]("outcome").toOption.contains("insufficient-context")
    request <- result.hcursor.downField("missingEvidence").focus
    fields <- request.asObject.filter(_.keys.toSet == Set("candidate", "continuation", "reason", "ranges"))
    if fields("candidate").flatMap(_.asString).contains(binding.candidate)
    if fields("continuation").flatMap(_.asString).contains(binding.continuation)
    reason <- fields("reason").flatMap(_.asString).filter(s => _text(s) && s.length <= 1024)
    files <- binding.input.hcursor.get[Vector[Json]]("files").toOption
    sources <- files.foldLeft(Option(Map.empty[String, String])) { (acc, file) => for {
      prior <- acc
      path <- file.hcursor.get[String]("path").toOption.filter(_text)
      text <- file.hcursor.get[String]("text").toOption
      if !prior.contains(path)
    } yield prior.updated(path, text) }
    values <- fields("ranges").flatMap(_.asArray).filter(v => v.nonEmpty && v.size <= 10)
    ranges <- values.foldLeft(Option(Vector.empty[MissingRange])) { (acc, value) => for {
      prior <- acc
      obj <- value.asObject.filter(_.keys.toSet == Set("path", "firstLine", "lastLine"))
      path <- obj("path").flatMap(_.asString)
      source <- sources.get(path)
      first <- obj("firstLine").flatMap(_.asNumber).flatMap(_.toInt)
      last <- obj("lastLine").flatMap(_.asNumber).flatMap(_.toInt)
      if first >= 1 && last >= first && last <= source.split("\\n", -1).length && last - first < 200
    } yield prior :+ MissingRange(path, first, last) }
    if ranges.distinct == ranges && ranges.map(r => r.lastLine - r.firstLine + 1).sum <= 500
  } yield MissingEvidence(reason, ranges)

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
