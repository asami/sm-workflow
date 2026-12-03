package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as S
import GoalPhaseOrderedProgression as O

/** Owns the saved dispatch boundary for one independent native GoalPhase review.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec.  3, 2026
  */
private[admission] object GoalPhaseNativeReviewAttempt {
  val intentCause = "ordered-native-review-api:intent"
  val resultCause = "ordered-native-review-api:result"

  private val _result_not_admitted = "typed-result-not-admitted"
  private val _rejection_stage = "review.result.rejection-stage"
  private enum ResultRejection(val wire: String) {
    case PublicResult extends ResultRejection("public-result")
    case TypedConversion extends ResultRejection("typed-conversion")
    case CanonicalResult extends ResultRejection("canonical-result")
  }

  final case class Binding(session: String, sourceRevision: Long, kind: String, step: Option[String],
    plan: ContextReference, phase: String, repository: String, generation: Long, candidate: O.Snapshot,
    checksReceipt: String, attempt: String, continuation: String, revision: Long,
    origin: Option[String], profile: Option[GoalPhaseOperatingProfiles.Capture],
    intervening: Option[GoalPhaseNativeReview.InterveningEvidence] = None) {
    def matches(input: S.Request): Boolean =
      input.instanceIdentity == session && input.sourceRevision == (revision - 1).toString &&
        input.kind == kind && input.stepIdentity == step && input.generation == generation &&
        input.selectedPlan.identity == plan.identity && input.selectedPlan.revision == plan.revision &&
        input.selectedPlan.phase == phase && input.selectedPlan.repository == repository &&
        input.candidate.contains(candidate) && input.checksReceipt.contains(checksReceipt)
  }
  object Binding {
    given Encoder[Binding] = deriveEncoder
    given Decoder[Binding] = deriveDecoder
  }

  final case class Receipt(provider: Option[String], model: Option[String], facts: Json) {
    def responseIdentity: Option[String] =
      facts.hcursor.get[String]("openai.response_id").toOption.orElse(
        facts.hcursor.downField("providerHttp").get[String]("requestId").toOption)
  }

  final case class Outcome(status: String, reason: String, receipt: Option[Receipt] = None,
    result: Option[S.Result] = None)
  final case class Attempt(binding: Binding, outcome: Option[Outcome])
  final case class Retained(record: InstanceRecord, value: Attempt)

  enum Route {
    case Wait, Codex, Native
  }

  def route(value: Attempt): Route = value.outcome.map(_.status) match {
    case Some("completed") => Route.Native
    case Some("not-dispatched" | "terminated-failure" | "caller-execution") => Route.Codex
    case _ => Route.Wait
  }

  def summary(value: Attempt): String = (value.outcome match {
    case None => "Native provider review remains UNKNOWN after its retained intent."
    case Some(outcome) if outcome.status == "uncertain" =>
      val stage = Option.when(outcome.reason == _result_not_admitted)(outcome.receipt)
        .flatten.flatMap(_.facts.hcursor.get[String](_rejection_stage).toOption)
        .filter(wire => ResultRejection.values.exists(_.wire == wire))
      "Native provider review remains UNKNOWN (" + outcome.reason + stage.fold("")(", rejection stage=" + _) + ")."
    case Some(outcome) if outcome.status == "not-dispatched" =>
      "Native provider review was not dispatched (" + noSendDetail(outcome) + ")."
    case Some(outcome) if outcome.status == "caller-execution" =>
      "Native provider selected caller execution (" + outcome.reason +
        outcome.receipt.flatMap(_.facts.hcursor.get[String]("ai.task.api_disposition").toOption)
          .fold("")(status => ", prior API=" + status) + ")."
    case Some(outcome) =>
      val observed = outcome.receipt.filter(_completed_receipt(value.binding, _, None)).toVector.flatMap { receipt =>
        val cursor = receipt.facts.hcursor
        val allowance = cursor.get[String]("ai.usage.reservation_basis").toOption.map("allowance=" + _)
        val usage = Vector("input", "output", "total").flatMap { kind =>
          cursor.get[String]("ai.usage." + kind + "_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
            .map(amount => kind + " tokens=" + amount)
        }
        receipt.provider.map("provider=" + _).toVector ++ receipt.model.map("model=" + _) ++ allowance ++ usage
      }
      val details = if (observed.isEmpty) "" else ", " + observed.mkString(", ")
      "Native provider review ended (" + outcome.reason + details + ")."
  }) + value.outcome.flatMap(outcome => _local_input_limit(outcome).filterNot(_ == outcome.reason)).fold("")(" " + _ + ".")

  def sourceRevision(input: S.Request): Option[Long] =
    input.sourceRevision.toLongOption.filter(_ > 2).map(_ - 2)

  def bindingC(original: InstanceRecord, input: S.Request, order: WorkflowContinuation.WorkOrder[S.Request]):
    Consequence[Binding] = for {
    candidate <- input.candidate.map(Consequence.success).getOrElse(F.invalid("review candidate is missing"))
    checks <- input.checksReceipt.map(Consequence.success).getOrElse(F.invalid("review check receipt is missing"))
    selected = order.requirement.disposition.filter(d => d.placement == ExecutionPlacement.Delegated &&
      d.independence == ExecutionIndependence.Required)
    binding = Binding(input.instanceIdentity, original.revision.value, input.kind, input.stepIdentity,
      ContextReference(input.selectedPlan.identity, input.selectedPlan.revision), input.selectedPlan.phase,
      input.selectedPlan.repository, input.generation, candidate, checks,
      _attempt(input.instanceIdentity, original.revision.value), order.request.continuationId.value,
      order.request.expectedRevision.value.toLong, selected.map(_.originContextIdentity), input.operatingProfile,
      input.review.flatMap(_.intervening))
    _ <- if (_valid_binding(binding) && binding.session == original.identity.value && binding.matches(input))
      Consequence.unit else F.invalid("review attempt crosses its anticipated WorkOrder")
  } yield binding

  def anticipatedC(original: InstanceRecord): Consequence[InstanceRecord] = for {
    intended <- _append_c(original, intentCause)
    completed <- _append_c(intended, resultCause)
  } yield completed

  def skipped(reason: String): Outcome = Outcome("not-dispatched", reason)

  private val _package_oversized = "complete-review-package-too-large"
  private val _package_size_fields = Set("reviewPackageMinimumBytes", "reviewPackageLimitBytes")

  def packageOversized(minimumBytes: Long, limitBytes: Int): Outcome =
    skipped(_package_oversized).copy(receipt = Some(Receipt(None, None, Json.obj(
      "reviewPackageMinimumBytes" -> Json.fromLong(minimumBytes), "reviewPackageLimitBytes" -> Json.fromInt(limitBytes)))))

  def packageNonstart(value: Outcome): Boolean =
    value == skipped("complete-review-package-unavailable") || _package_size(value).nonEmpty

  def noSendDetail(value: Outcome): String =
    _package_size(value).fold(value.reason) { (minimum, limit) =>
      s"${value.reason}, at least $minimum UTF-8 bytes, limit $limit bytes"
    }

  private def _package_size(value: Outcome): Option[(Long, Int)] = for {
    receipt <- value.receipt if value.reason == _package_oversized && value.status == "not-dispatched" &&
      value.result.isEmpty && receipt.provider.isEmpty && receipt.model.isEmpty
    facts <- receipt.facts.asObject if facts.keys.toSet == _package_size_fields
    cursor = receipt.facts.hcursor
    minimum <- cursor.get[Long]("reviewPackageMinimumBytes").toOption
    limit <- cursor.get[Int]("reviewPackageLimitBytes").toOption
    if limit > 0 && limit <= WorkflowAiDispatch.reviewMaximumBytes && minimum > limit
  } yield (minimum, limit)

  private def _local_input_limit(value: Outcome): Option[String] = for {
    receipt <- value.receipt
    metadata = receipt.facts.hcursor
    raw <- metadata.get[String]("ai.task.route_attempts").toOption
    json <- io.circe.parser.parse(raw).toOption
    attempts <- json.hcursor.get[Vector[Json]]("attempts").toOption
    attempt <- attempts.map(_.hcursor).find(entry => entry.get[String]("route").contains("local-ollama") &&
      entry.get[String]("disposition").contains("declined"))
    inputlimit = attempt.downField("input_limit")
    model <- inputlimit.get[String]("model").toOption.filter(_identifier)
    bytes <- inputlimit.get[Int]("encoded_bytes").toOption
    limit <- inputlimit.get[Int]("maximum_bytes").toOption
    if limit > 0 && bytes > limit && metadata.get[String]("ai.task.encoded_bytes").contains(bytes.toString)
  } yield s"Local model $model skipped because $bytes UTF-8 bytes exceed its $limit-byte input limit"

  def genericObservation(binding: Binding, value: WorkflowAiDispatch.GenericOutcome, requireAcceptance: Boolean): Outcome = {
    val metadata = value.metadata - _rejection_stage - "ai.provider.http.body"
    val facts = Json.obj(metadata.toVector.map { case (key, entry) => key -> Json.fromString(entry) }*)
    val receipt = Some(Receipt(value.metadata.get("ai.execution.provider"), value.model.map(_.wire).orElse(
      value.metadata.get("ai.execution.model")), facts))
    def _rejected_(stage: ResultRejection): Outcome =
      Outcome("uncertain", _result_not_admitted, receipt.map(_.copy(
        facts = facts.mapObject(_.add(_rejection_stage, Json.fromString(stage.wire))))))
    value.disposition match {
      case WorkflowAiDispatch.Disposition.CallerExecution => Outcome("caller-execution", value.reason.map(_.wire).getOrElse("missing reason"), receipt)
      case WorkflowAiDispatch.Disposition.ApiCompleted =>
        val public = GoalPhaseApiReview.providerResult(binding.attempt, binding.continuation, value.record,
          value.model.map(_.wire), value.metadata, requireAcceptance = requireAcceptance, includedOnly = true)
        if (public.status == "COMPLETED") public.result.flatMap(_public_result_c(_).toOption) match {
          case Some(result) if _valid_result(result) => Outcome("completed", "included-provider-result", receipt, Some(result))
          case Some(_) => _rejected_(ResultRejection.CanonicalResult)
          case None => _rejected_(ResultRejection.TypedConversion)
        }
        else if (public.status == "CONTEXT_INCOMPLETE" && public.result.isEmpty &&
          receipt.exists(_completed_receipt(binding, _, None)))
          Outcome("terminated-failure", "review-context-incomplete", receipt)
        else _rejected_(ResultRejection.PublicResult)
      case _ => Outcome("uncertain", "provider-result-unconfirmed", receipt)
    }
  }

  private def _public_result_c(value: V.GoalPhaseWorkResult): Consequence[S.Result] = for {
    report <- GoalPhaseFixAssessment.internalReportC(value.fixAssessment)
    issues <- GoalPhaseFixIssues.internalReportC(value.issueReport)
    revision <- GoalPhasePlanRevision.fromPublicProposalC(value.planRevision)
    observations <- GoalPhaseFindingRecording.internalObservationsC(value.reviewObservations)
    dependency <- GoalPhaseDependencyScope.fromPublicProposalC(value.dependencyProposal)
    conditions <- GoalPhaseNativeReviewCompletion.fromPublicConditionsC(value.completionConditions)
    sources <- GoalPhasePurposeRepair.internalSourcesC(value.repairFindingSources)
    validation <- GoalPhaseDependencyValidation.fromPublicC(value.dependencyValidation)
    diagnostic <- IncrementalSbtDiagnosisRepair.fromPublicC(value.diagnosticRepair)
    assessment <- GoalPhaseWorkClassification.assessmentFromPublicC(value.contextAssessment)
  } yield S.Result(value.outcome, value.summary, value.findings,
    GoalPhaseAcceptanceBoundary.internalReport(value.acceptance), report, issues, revision, observations, dependency, conditions, sources,
    dependencyValidation = validation, diagnosticRepair = diagnostic, contextAssessment = assessment)

  def observation(binding: Binding, resource: String,
    observed: Consequence[V.GoalPhaseApiReviewResult]): Outcome = observed match {
    case Consequence.Success(value) if value.attemptIdentity == binding.attempt && value.continuationId == binding.continuation =>
      val projected = value.metadata.flatMap(_.toJsonStringC.toOption).flatMap(io.circe.parser.parse(_).toOption)
        .map(_project).getOrElse(Json.obj())
      val receipt = Option.when(projected != Json.obj() || value.provider.nonEmpty || value.model.nonEmpty)(
        Receipt(value.provider.filter(_identifier), value.model.filter(_identifier), projected))
      value.status match {
        case "COMPLETED" if receipt.exists(_completed_receipt(binding, _, Some(resource))) =>
          value.result.flatMap(_public_result_c(_).toOption) match {
            case Some(result) if _valid_result(result) => Outcome("completed", "included-provider-result", receipt, Some(result))
            case _ => Outcome("uncertain", _result_not_admitted, receipt)
          }
        case "COMPLETED" => Outcome("uncertain", "provider-result-unbound", receipt)
        case "CONTEXT_INCOMPLETE" if value.result.isEmpty && receipt.exists(_completed_receipt(binding, _, Some(resource))) =>
          Outcome("terminated-failure", "review-context-incomplete", receipt)
        case "CONTEXT_INCOMPLETE" => Outcome("uncertain", "provider-result-unbound", receipt)
        case "DECLINED" => Outcome("not-dispatched", projected.hcursor.get[String]("ai.usage.allowance_refusal").toOption
          .getOrElse("included-allowance-declined"), receipt)
        case "BLOCKED" => Outcome("not-dispatched", "provider-budget-blocked", receipt)
        case "UNAVAILABLE" => Outcome("not-dispatched", "bounded-runner-unavailable", receipt)
        case "FAILED" => Outcome("terminated-failure", "provider-terminal-failure", receipt)
        case _ => Outcome("uncertain", "provider-result-unconfirmed", receipt)
      }
    case Consequence.Success(_) => Outcome("uncertain", "provider-result-unbound")
    case Consequence.Failure(_) => Outcome("uncertain", "provider-result-unconfirmed")
  }

  def resultC(work: WorkflowInteraction[S.Request, Nothing], retained: Retained,
    resource: String, retainedReference: Option[ContextReference] = None): Consequence[ContinuationResult[S.Result]] = for {
    order <- work.current match {
      case value: WorkflowContinuation.WorkOrder[S.Request] => Consequence.success(value)
      case _ => F.invalid("native result requires its exact WorkOrder")
    }
    input <- NativeWorkflowOperationOutput.workInputC(work)
    binding = retained.value.binding
    disposition <- order.requirement.disposition.filter(d => d.placement == ExecutionPlacement.Delegated &&
      d.independence == ExecutionIndependence.Required && binding.origin.contains(d.originContextIdentity))
      .map(Consequence.success).getOrElse(F.invalid("native review has no retained independent disposition"))
    outcome <- retained.value.outcome.filter(_.status == "completed").map(Consequence.success)
      .getOrElse(F.invalid("native review has no completed retained result"))
    receipt <- outcome.receipt.filter(_completed_receipt(binding, _, Some(resource))).map(Consequence.success)
      .getOrElse(F.invalid("native review has no bound included provider receipt"))
    response <- receipt.responseIdentity.map(Consequence.success)
      .getOrElse(F.invalid("native review has no provider execution identity"))
    result <- outcome.result.map(Consequence.success).getOrElse(F.invalid("native review has no business result"))
    request = order.request
    _ <- if (binding.matches(input) && input.operatingProfile == binding.profile &&
        work.handle.instanceIdentity.value == binding.session && request.runId.value == binding.session &&
        request.continuationId.value == binding.continuation && request.expectedRevision.value == binding.revision.toString &&
        request.evidence.requiredEvidence.isEmpty && request.completion.requiredFacts.isEmpty) Consequence.unit
      else F.invalid("native review resource crosses its WorkOrder or adds unattested facts")
    reference = retainedReference.getOrElse(ContextReference(_reference(binding.session, binding.sourceRevision, "result").identity, "1"))
    worker = "openai:" + response
    evidence = ExecutionEvidence(Vector(reference), Some(worker), receipt.model, execution = Some(
      ExecutionObservation(ExecutionPlacement.Delegated, disposition.originContextIdentity, worker, "native-openai-included-review")))
  } yield ContinuationResult(work.handle, request.runId, request.continuationId, request.expectedRevision,
    request.context.snapshot, TypedValue(S.resultCodec.typeIdentity, result), reference, Vector.empty, evidence)

  def saveC(session: F.Session, configuration: Configuration, core: ActionCall.Core, previous: InstanceRecord,
    value: Attempt): Consequence[InstanceRecord] = for {
    _ <- codec.decode(codec.encode(value)).fold(F.invalid, _ => Consequence.unit)
    cause = if (value.outcome.isEmpty) intentCause else resultCause
    kind = if (value.outcome.isEmpty) "intent" else "result"
    _ <- if (previous.identity.value == value.binding.session &&
        previous.revision.value == value.binding.sourceRevision + (if (kind == "intent") 0 else 1) &&
        (kind == "intent" || previous.causation.value == intentCause)) Consequence.unit
      else F.invalid("review attempt write is not its exact next effect")
    entry <- _entry_c(previous, cause)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration,
      _reference(value.binding.session, value.binding.sourceRevision, kind), previous, previous.revision,
      entry, TypedValue(codec.typeIdentity, value)), pure)(using core.executionContext)
  } yield saved.receipt.next

  def retainedC(storage: WorkflowComponentStorage, current: InstanceRecord, original: InstanceRecord,
    core: ActionCall.Core): Consequence[Retained] = for {
    adapter <- storage.bindMechanicalC(F.advanceOperation, codec)
    found <- adapter.loadRetainedC(_reference(original.identity.value, original.revision.value, "intent"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("native review intent is missing")))
    initial <- codec.decode(codec.encode(found.receipt.payload.value)).fold(F.invalid, Consequence.success)
    _ <- if (initial.binding.session == original.identity.value && initial.binding.sourceRevision == original.revision.value &&
        initial.outcome.isEmpty) Consequence.unit else F.invalid("native review intent crosses its source")
    intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, original, found.receipt.next, intentCause)
    following <- GoalPhaseNativeHistory.nextC(current, intended)
    saved <- adapter.loadRetainedC(_reference(original.identity.value, original.revision.value, "result"))(using core.executionContext)
    result <- saved match {
      case None if following.isEmpty => Consequence.success(Retained(intended, initial))
      case None => F.invalid("native review history crossed an incomplete dispatch")
      case Some(value) => for {
        actual <- codec.decode(codec.encode(value.receipt.payload.value)).fold(F.invalid, Consequence.success)
        _ <- if (actual.binding == initial.binding && actual.outcome.nonEmpty) Consequence.unit
          else F.invalid("native review result crosses its intent")
        record <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, value.receipt.next, resultCause)
      } yield Retained(record, actual)
    }
  } yield result

  def publiclyReadableC(storage: WorkflowComponentStorage, current: InstanceRecord,
    work: WorkflowInteraction[S.Request, Nothing], core: ActionCall.Core): Consequence[Unit] = for {
    input <- NativeWorkflowOperationOutput.workInputC(work)
    _ <- if (Set("ReviewStep", "ReviewPhase")(input.kind) && current.history.exists(entry =>
      entry.causation.value == resultCause && entry.revision.value.toString == input.sourceRevision)) for {
      revision <- sourceRevision(input).map(Consequence.success).getOrElse(F.invalid("native review source is invalid"))
      original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(revision))
      attempt <- retainedC(storage, current, original, core)
      _ <- if (attempt.value.binding.matches(input) && route(attempt.value) == Route.Codex) Consequence.unit
        else F.invalid("issued review belongs to the native provider route")
    } yield () else Consequence.unit
  } yield ()

  val codec: WorkflowResultJsonV1.PayloadCodec[Attempt] = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "GoalPhaseNativeReviewAttempt"
    def encode(value: Attempt): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-review-attempt.v1"),
      "payload" -> value.asJson.mapObject(fields => fields.add("binding",
        fields("binding").get.mapObject(binding => if (value.binding.intervening.isEmpty) binding.remove("intervening") else binding))))
    def decode(value: Json): Either[String, Attempt] = for {
      attempt <- value.hcursor.get[Attempt]("payload").left.map(_.message)
      _ <- Either.cond(encode(attempt) == value && _valid_binding(attempt.binding) &&
        attempt.outcome.forall(_valid_outcome(attempt.binding, _)), (), "invalid native review attempt")
    } yield attempt
  }

  private val _no_dispatch = Set(WorkflowAiDispatch.RunnerRefusal.RequiredUnavailable.wire, WorkflowAiDispatch.RunnerRefusal.InvalidPolicy.wire, "runtime-api-route-not-selected", "bounded-runner-unavailable", "typed-dispatch-runner-unavailable", "independent-disposition-unavailable",
    "complete-review-package-unavailable", "dependency-review-context-unavailable", "included-allowance-declined", "provider-budget-blocked",
    "no-verified-candidate", "known-exhausted")
  private val _unknown = Set("provider-result-unconfirmed", "provider-result-unbound", _result_not_admitted)
  private val _usage = Vector("input_tokens", "output_tokens", "total_tokens", "cached_input_tokens", "reasoning_tokens")
    .flatMap(key => Vector("ai.usage." + key, "ai.usage." + key + "_source")).toSet
  private val _facts = Set("ai.execution.provider", "ai.execution.model", "ai.execution.profile", "ai.execution.reasoning_effort", "openai.response_id",
    "openai.finish_reason", "ai.usage.allowance_admission", "ai.usage.reservation_basis", "ai.usage.model_group",
    "ai.usage.allocation_provenance", "ai.usage.external_provenance", "ai.usage.external_tokens_bound",
    "ai.usage.pre_dispatch_exhaustions", "ai.task.contract", "ai.task.id", "ai.task.kind", "ai.task.continuation",
    "ai.task.input-reference", "providerCategory", "providerStatus", "taxonomyCategory", "taxonomySymptom", "causeKind") ++ _usage

  private def _project(value: Json): Json = Json.obj(value.asObject.toVector.flatMap(_.toVector).flatMap {
    case ("conclusionCauses", causes) if causes.asArray.exists(_.forall { item =>
      item.asObject.exists(_.keys.toSet == Set("code")) && item.hcursor.get[String]("code").toOption.exists(
        WorkflowAiDispatch._conclusion_codes)
    }) => Some("conclusionCauses" -> causes)
    case ("providerHttp", http) => Some("providerHttp" -> Json.obj(http.asObject.toVector.flatMap(_.toVector)
      .filter(pair => Set("status", "requestId")(pair._1))*))
    case ("ai.usage.allowance_refusal", fact) if fact.asString.exists(Set("no-verified-candidate", "known-exhausted")) =>
      Some("ai.usage.allowance_refusal" -> fact)
    case ("ai.usage.settlement_status", fact) if fact.asString.exists(Set("settled", "pending")) =>
      Some("ai.usage.settlement_status" -> fact)
    case (key, fact) if _facts(key) => Some(key -> fact)
    case _ => None
  }*)

  private def _valid_binding(binding: Binding): Boolean =
    binding.sourceRevision > 0 && binding.sourceRevision <= Long.MaxValue - 3 &&
      Set("ReviewStep", "ReviewPhase")(binding.kind) && (binding.kind == "ReviewStep") == binding.step.nonEmpty &&
      binding.generation > 0 && binding.revision == binding.sourceRevision + 3 &&
      Vector(binding.session, binding.plan.identity, binding.plan.revision, binding.phase, binding.repository,
        binding.candidate.head, binding.candidate.tree, binding.checksReceipt).forall(_text) &&
      binding.step.forall(_text) && binding.origin.forall(_text) && binding.profile.forall(GoalPhaseOperatingProfiles.captureValid) &&
      binding.intervening != null && binding.intervening.forall(value => GoalPhaseNativeReview.interveningValid(value) &&
        value.currentCandidate == binding.candidate && value.currentChecks == binding.checksReceipt) &&
      binding.attempt == _attempt(binding.session, binding.sourceRevision) &&
      binding.continuation == binding.session + ":ordered-review:" + (binding.revision - 1)

  private def _valid_outcome(binding: Binding, outcome: Outcome): Boolean = {
    val packagesize = _package_size(outcome).nonEmpty
    val valid = packagesize || outcome.receipt.forall(value => value.provider.forall(_identifier) && value.model.forall(_identifier) &&
      (_project(value.facts) == value.facts || _generic_receipt(binding, value)))
    valid && (outcome.status match {
      case "completed" => outcome.reason == "included-provider-result" && outcome.result.exists(_valid_result) &&
        outcome.receipt.exists(_completed_receipt(binding, _, None))
      case "not-dispatched" => packagesize || (_no_dispatch(outcome.reason) && outcome.result.isEmpty)
      case "caller-execution" => outcome.result.isEmpty && _text(outcome.reason) && outcome.receipt.exists { receipt =>
        val cursor = receipt.facts.hcursor
        val fallback = binding.profile.flatMap(_.fallbackDecision)
        _generic_receipt(binding, receipt) && cursor.get[String]("ai.task.disposition").contains("caller-execution") &&
          cursor.get[String]("ai.task.reason").contains(outcome.reason) &&
          fallback.exists(decision => WorkflowAiDispatch.retainedCaller(decision, receipt.facts).nonEmpty) &&
          cursor.get[Option[String]]("ai.task.api_disposition").toOption.flatten.forall(
            Set("api-declined", "api-failed", "api-uncertain"))
      }
      case "terminated-failure" => outcome.result.isEmpty && (outcome.reason == "provider-terminal-failure" ||
        (outcome.reason == "review-context-incomplete" && outcome.receipt.exists(_completed_receipt(binding, _, None))))
      case "uncertain" => _unknown(outcome.reason) && outcome.result.isEmpty
      case _ => false
    })
  }

  private def _generic_receipt(binding: Binding, receipt: Receipt): Boolean = {
    val cursor = receipt.facts.hcursor
    val api = cursor.get[Option[String]]("ai.task.api_disposition").toOption.flatten
    val result = cursor.get[Option[String]]("ai.task.api_result").toOption.flatten
    val observation = (api, result) match {
      case (None, None) => true
      case (Some(disposition), Some(raw)) => io.circe.parser.parse(raw).toOption.exists { value =>
        val fields = value.hcursor
        fields.get[String]("schema_version").contains("textus-ai.api-observation.v1") &&
          fields.get[String]("request_id").contains(binding.attempt) &&
          fields.get[String]("work_identity").contains(binding.continuation) &&
          fields.get[String]("result_identity").contains("GoalPhaseWorkResult") &&
          fields.get[String]("disposition").contains(disposition) &&
          fields.get[String]("reason").toOption == cursor.get[String]("ai.task.reason").toOption
      }
      case _ => false
    }
    receipt.facts.asObject.exists(_.values.forall(_.isString)) &&
      cursor.get[String]("ai.task.contract").contains("textus-ai.generic-dispatch.v1") &&
      cursor.get[String]("ai.task.id").contains(binding.attempt) && observation
  }

  private def _completed_receipt(binding: Binding, receipt: Receipt, resource: Option[String]): Boolean = {
    val cursor = receipt.facts.hcursor
    def _fact_(key: String): Option[String] = cursor.get[String](key).toOption
    val metadata = receipt.facts.asObject.toVector.flatMap(_.toVector).flatMap { case (key, value) => value.asString.map(key -> _) }.toMap
    val phaseReceipt = _generic_receipt(binding, receipt) &&
      WorkflowAiDispatch.phaseReceiptValid(metadata, binding.attempt, binding.continuation, receipt.model) &&
      receipt.provider == metadata.get("ai.execution.provider")
    binding.origin.nonEmpty && (phaseReceipt || (receipt.provider.contains("openai") && receipt.model.exists(_identifier) &&
      binding.profile.flatMap(_.dispatchDecision).forall(d => d.transport == "api" && receipt.model.contains(d.model)) &&
      _fact_("ai.execution.provider").contains("openai") && _fact_("ai.execution.model") == receipt.model &&
      _fact_("ai.usage.reservation_basis").exists(Set("verified-daily-reservation", "verified-promotional-credit-reservation")) &&
      (_generic_receipt(binding, receipt) || (_fact_("ai.task.contract").contains("textus-ai.bounded-included-task.v1") &&
      _fact_("ai.task.id").contains(binding.attempt) && _fact_("ai.task.kind").contains("independent-review") &&
      _fact_("ai.task.continuation").contains(binding.continuation) &&
      _fact_("ai.task.input-reference").exists(value => resource.forall(_ == value) &&
        WorkflowRetainedWork.decodeResourceC(value).toOption.exists(r => r.sessionId == binding.session &&
          r.identity == binding.continuation && r.revision == binding.revision.toString && r.owner == "GoalPhaseWorkflow" &&
          r.completionOperation == F.completionOperation.operation && r.materialType == S.inputCodec.typeIdentity)))) &&
      receipt.responseIdentity.exists(_.matches("(?:resp|req)_[A-Za-z0-9_-]{1,128}"))))
  }

  private def _valid_result(result: S.Result): Boolean =
    Set("accept", "repair", "decision-needed")(result.outcome) && result.callerRouteObservation.isEmpty &&
      S.resultCodec.decode(S.resultCodec.encode(result)).contains(result)

  private def _attempt(session: String, revision: Long): String = session + ":native-review-api:" + revision

  private def _reference(session: String, revision: Long, kind: String): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(_attempt(session, revision) + ":" + kind, "1")

  private def _text(value: String): Boolean =
    Option(value).exists(s => s.nonEmpty && s.length <= 4096 && !s.exists(_.isControl))

  private def _identifier(value: String): Boolean =
    Option(value).exists(_.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}"))

  private def _append_c(previous: InstanceRecord, cause: String): Consequence[InstanceRecord] =
    _entry_c(previous, cause).flatMap(previous.appendC(previous.revision, _))

  private def _entry_c(previous: InstanceRecord, cause: String): Consequence[HistoryEntry] =
    previous.currentProgression.filter(value => Set("phase.Review", "phase.PhaseReview")(value.value))
      .filter(_ => previous.suspension.isEmpty && previous.revision.value < Long.MaxValue)
      .map(value => Consequence.success(F.history(previous, value.value, cause)))
      .getOrElse(F.invalid("native review attempt requires an unsuspended review frontier"))
}
