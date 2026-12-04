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
    candidate: String, input: Json, decision: Option[WorkflowAiDispatch.Decision] = None,
    requestSuffix: Option[String] = None)
  private given io.circe.Encoder.AsObject[Binding] = io.circe.generic.semiauto.deriveEncoder[Binding]
    .mapJsonObject(_.filter { case (key, value) => !Set("decision", "requestSuffix")(key) || !value.isNull })
  private given io.circe.Decoder[Binding] = io.circe.generic.semiauto.deriveDecoder[Binding]
  final case class Outcome(status: String, reason: String, evidence: Option[Json] = None, result: Option[Json] = None)
  final case class Retained(record: InstanceRecord, binding: Binding, outcome: Option[Outcome])
  private final case class Attempt(binding: Binding, outcome: Option[Outcome])

  def identity(binding: Binding): String = _identity(binding.session, binding.kind, binding.continuation) +
    binding.requestSuffix.fold("")(":" + _)

  def resultReference(binding: Binding): ContextReference = {
    val base = binding.copy(requestSuffix = None)
    val reference = _reference(identity(base), if (binding.requestSuffix.contains("followup-1")) "followup-result" else "result")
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
    runner: AiRunner, work: WorkflowAiDispatch.GenericWork, encode: () => Consequence[String],
    onDispatch: InstanceRecord => Unit = _ => ()): Consequence[Retained] = for {
    _ <- if (_valid_binding(binding) && original.identity.value == binding.session &&
      original.revision.value == binding.sourceRevision && work.scope.identity == identity(binding) &&
      work.workIdentity == binding.continuation && work.scope.candidate.contains(binding.candidate)) Consequence.unit
      else _conflict("generic dispatch crosses its source or task binding")
    adapter <- storage.bindMechanicalC(operation, _codec)
    initial = Attempt(binding, None)
    intended <- _save_c(adapter, configuration, core, original, initial, "intent")
    _ = try onDispatch(intended) catch { case NonFatal(_) => () }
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

  /** Two fixed optional repair slots, kept separate from the legacy initial
    * attempt. Creating this value neither sends nor applies an edit. */
  final case class RepairFollowup(first: Binding, firstOutcome: Outcome, second: Binding,
    phase: String, result: Option[Outcome], editEvidenceSha256: Option[String] = None)
  object RepairFollowup {
    given io.circe.Encoder[RepairFollowup] = io.circe.generic.semiauto.deriveEncoder[RepairFollowup].mapJson(
      _.mapObject(fields => if (fields("editEvidenceSha256").exists(_.isNull)) fields.remove("editEvidenceSha256") else fields))
    given io.circe.Decoder[RepairFollowup] = io.circe.generic.semiauto.deriveDecoder
  }
  final case class RetainedRepairFollowup(record: InstanceRecord, value: RepairFollowup)

  private[admission] def repairFollowupIntent(first: Retained, editEvidenceSha256: Option[String] = None): Either[String, RepairFollowup] = {
    if (first == null || first.binding == null || first.binding.kind != "phase-repair" ||
      first.binding.requestSuffix.nonEmpty || !_valid_binding(first.binding) || first.outcome == null ||
      !first.outcome.exists(_valid_outcome(first.binding, _))) Left("repair-first-result-invalid")
    else {
      val second = first.binding.copy(requestSuffix = Some("followup-1"))
      if (!_valid_binding(second) || identity(second) == identity(first.binding)) Left("repair-followup-identity-invalid")
      else if (editEvidenceSha256 == null || !editEvidenceSha256.forall(_.matches("[0-9a-f]{64}"))) Left("repair-followup-evidence-invalid")
      else Right(RepairFollowup(first.binding, first.outcome.get, second, "intent", None, editEvidenceSha256))
    }
  }

  private def _repairUsage(outcome: Outcome): Option[(Long, Long)] = for {
    evidence <- outcome.evidence
    in <- evidence.hcursor.get[String]("ai.usage.input_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
    out <- evidence.hcursor.get[String]("ai.usage.output_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
    total <- scala.util.Try(Math.addExact(in, out)).toOption
    reported = evidence.hcursor.get[String]("ai.usage.total_tokens").toOption
    if reported.forall(_.toLongOption.contains(total))
  } yield (in, out)

  private[admission] def repairFirstUsageKnown(value: RepairFollowup): Boolean =
    validRepairFollowup(value) && value.phase == "intent" && value.firstOutcome.status == "returned-unusable" &&
      value.firstOutcome.reason == "provider-context-incomplete" && responseIdentity(value.firstOutcome).nonEmpty &&
      _repairUsage(value.firstOutcome).nonEmpty

  private[admission] def repairCombinedUsage(value: RepairFollowup): Option[(Long, Long)] = for {
    first <- _repairUsage(value.firstOutcome)
    second <- value.result.flatMap(_repairUsage)
    in <- scala.util.Try(Math.addExact(first._1, second._1)).toOption
    out <- scala.util.Try(Math.addExact(first._2, second._2)).toOption
    _ <- scala.util.Try(Math.addExact(in, out)).toOption
  } yield (in, out)

  /** Call only after the owner has saved this exact follow-up intent. The
    * generic producer retains ownership of allowance and per-call gates. */
  private[admission] def invokeRepairFollowup(core: ActionCall.Core, runner: AiRunner,
    intent: RepairFollowup, work: WorkflowAiDispatch.GenericWork, encode: () => Consequence[String]): Outcome = {
    if (!repairFirstUsageKnown(intent) || work.scope.identity != identity(intent.second) ||
      work.workIdentity != intent.first.continuation || !work.scope.candidate.contains(intent.first.candidate))
      Outcome("not-dispatched", "followup-first-usage-unavailable")
    else try WorkflowAiDispatch.dispatchRetainedC(runner, work, encode, core)(using core.executionContext) match {
      case Consequence.Success(value) => _generic_outcome(value, intent.second)
      case Consequence.Failure(conclusion) => Outcome("uncertain", "provider-result-unconfirmed",
        Some(WorkflowAiDispatch.conclusionEvidence(conclusion)))
    } catch { case NonFatal(_) => Outcome("uncertain", "provider-result-unconfirmed") }
  }

  private[admission] def repairFollowupResult(intent: RepairFollowup, result: Outcome): Either[String, RepairFollowup] =
    if (!validRepairFollowup(intent) || intent.phase != "intent") Left("repair-followup-intent-invalid")
    else if (result == null || !_valid_outcome(intent.second, result)) Left("repair-followup-result-invalid")
    else Right(intent.copy(phase = "result", result = Some(result)))

  private[admission] def validRepairFollowup(value: RepairFollowup): Boolean =
    value != null && value.first != null && value.second != null && value.firstOutcome != null && value.result != null &&
      value.editEvidenceSha256 != null && value.editEvidenceSha256.forall(_.matches("[0-9a-f]{64}")) &&
      value.first.kind == "phase-repair" && value.first.requestSuffix.isEmpty && _valid_binding(value.first) &&
      _valid_outcome(value.first, value.firstOutcome) && value.second == value.first.copy(requestSuffix = Some("followup-1")) &&
      _valid_binding(value.second) && ((value.phase == "intent" && value.result.isEmpty) ||
        (value.phase == "result" && value.result.exists(_valid_outcome(value.second, _))))

  private[admission] val repairFollowupCodec: WorkflowResultJsonV1.PayloadCodec[RepairFollowup] =
    new WorkflowResultJsonV1.PayloadCodec[RepairFollowup] {
      val typeIdentity = "NativeIncludedRepairFollowup"
      def encode(value: RepairFollowup): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-repair-followup.v2"),
        "payload" -> value.asJson)
      def decode(value: Json): Either[String, RepairFollowup] = for {
        result <- value.hcursor.get[RepairFollowup]("payload").left.map(_.message)
        _ <- Either.cond(validRepairFollowup(result) && encode(result) == value, (), "invalid native repair follow-up")
      } yield result
    }

  private[admission] def saveRepairFollowupC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    configuration: Configuration, core: ActionCall.Core, first: Retained, previous: InstanceRecord,
    value: RepairFollowup): Consequence[InstanceRecord] = for {
    _ <- repairFollowupCodec.decode(repairFollowupCodec.encode(value)).fold(_conflict, _ => Consequence.unit)
    _ <- if (first != null && first.binding == value.first && first.outcome.contains(value.firstOutcome) &&
      first.record.identity.value == value.first.session && first.record.revision.value == value.first.sourceRevision + 2 &&
      previous.identity == first.record.identity) Consequence.unit else _conflict("repair follow-up crosses first result")
    originalAdapter <- storage.bindMechanicalC(operation, _codec)
    original <- originalAdapter.loadRetainedC(_reference(identity(value.first), "result"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(_conflict("repair first result is missing")))
    _ <- if (original.receipt.next == first.record && original.receipt.payload.value == Attempt(value.first, Some(value.firstOutcome)))
      Consequence.unit else _conflict("repair first result does not match storage")
    adapter <- storage.bindMechanicalC(operation, repairFollowupCodec)
    kind = value.phase
    _ <- if (kind == "intent" && previous == first.record) Consequence.unit
      else if (kind == "result") for {
        saved <- adapter.loadRetainedC(_reference(identity(value.first), "followup-intent"))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(_conflict("repair follow-up intent is missing")))
        intent = saved.receipt.payload.value
        _ <- if (saved.receipt.next == previous && intent.phase == "intent" && intent.first == value.first &&
          intent.firstOutcome == value.firstOutcome && intent.second == value.second &&
          intent.editEvidenceSha256 == value.editEvidenceSha256) Consequence.unit
          else _conflict("repair follow-up result crosses intent")
      } yield () else _conflict("repair follow-up is not adjacent to first result")
    progression <- previous.currentProgression.filter(_ => previous.suspension.isEmpty)
      .map(Consequence.success).getOrElse(_conflict("repair follow-up requires active frontier"))
    reference = _reference(identity(value.first), "followup-" + kind)
    entry = GoalPhaseNativeRun.history(previous, progression.value, reference.identity)
    expected <- previous.appendC(previous.revision, entry)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration, reference, previous, previous.revision,
      entry, TypedValue(repairFollowupCodec.typeIdentity, value)), pure)(using core.executionContext)
    _ <- if (saved.receipt.current == previous && saved.receipt.next == expected && saved.receipt.payload.value == value)
      Consequence.unit else _conflict("repair follow-up receipt differs from adjacent transition")
  } yield saved.receipt.next

  private[admission] def retainedRepairFollowupC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    core: ActionCall.Core, current: InstanceRecord, first: Retained): Consequence[Option[RetainedRepairFollowup]] = for {
    originalAdapter <- storage.bindMechanicalC(operation, _codec)
    original <- originalAdapter.loadRetainedC(_reference(identity(first.binding), "result"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(_conflict("repair first result is missing")))
    _ <- if (original.receipt.next == first.record && original.receipt.payload.value == Attempt(first.binding, first.outcome))
      Consequence.unit else _conflict("repair first result differs from storage")
    adapter <- storage.bindMechanicalC(operation, repairFollowupCodec)
    saved <- adapter.loadRetainedC(_reference(identity(first.binding), "followup-intent"))(using core.executionContext)
    result <- saved match {
      case None => GoalPhaseNativeHistory.nextC(current, first.record).flatMap { next =>
        if (next.isEmpty) Consequence.success(None) else _conflict("repair history crossed absent follow-up intent")
      }
      case Some(record) => for {
        intent <- repairFollowupCodec.decode(repairFollowupCodec.encode(record.receipt.payload.value)).fold(_conflict, Consequence.success)
        _ <- if (intent.phase == "intent" && intent.first == first.binding && first.outcome.contains(intent.firstOutcome))
          Consequence.unit else _conflict("repair follow-up intent crosses first result")
        intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, first.record, record.receipt.next,
          _reference(identity(first.binding), "followup-intent").identity)
        following <- GoalPhaseNativeHistory.nextC(current, intended)
        completed <- adapter.loadRetainedC(_reference(identity(first.binding), "followup-result"))(using core.executionContext)
        value <- completed match {
          case None if following.isEmpty => Consequence.success(Some(RetainedRepairFollowup(intended, intent)))
          case None => _conflict("repair history crossed unfinished follow-up intent")
          case Some(savedResult) => for {
            result <- repairFollowupCodec.decode(repairFollowupCodec.encode(savedResult.receipt.payload.value)).fold(_conflict, Consequence.success)
            _ <- if (result.phase == "result" && result.first == intent.first && result.firstOutcome == intent.firstOutcome &&
              result.second == intent.second && result.editEvidenceSha256 == intent.editEvidenceSha256) Consequence.unit else _conflict("repair follow-up result crosses intent")
            actual <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, savedResult.receipt.next,
              _reference(identity(first.binding), "followup-result").identity)
          } yield Some(RetainedRepairFollowup(actual, result))
        }
      } yield value
    }
  } yield result

  private val _task_kinds = Map("repository-review" -> "independent-review", "phase-review" -> "independent-review",
    "repository-repair" -> "program-repair", "phase-repair" -> "program-repair")
  private val _skip_reasons = Set("bounded-runner-unavailable", "incomplete-context", "package-size-limit",
    "unsupported-work-shape", "scope-unavailable", "independence-unavailable", "followup-not-required", "followup-evidence-unavailable", "followup-first-usage-unavailable", "followup-input-limit-exceeded")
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
      binding.requestSuffix != null && binding.requestSuffix.forall(suffix => binding.kind == "phase-repair" && suffix == "followup-1") &&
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
