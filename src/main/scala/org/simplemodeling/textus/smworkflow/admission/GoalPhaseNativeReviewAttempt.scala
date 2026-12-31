package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Conclusion, Consequence, ConsequenceT}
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
  * @version Dec. 30, 2026
  */
private[admission] object GoalPhaseNativeReviewAttempt {
  val intentCause = "ordered-native-review-api:intent"
  val resultCause = "ordered-native-review-api:result"
  val followupIntentCause = "ordered-native-review-api:followup-intent:v2"
  val followupResultCause = "ordered-native-review-api:followup-result:v2"
  private val _reissue_cause = "ordered-native-review-api:reissue-unknown"
  private val _automatic_reissue_cause = "ordered-native-review-api:reissue-returned-daily"

  private val _result_not_admitted = "typed-result-not-admitted"
  private val _no_usable_answer = WorkflowAiDispatch.Disposition.NoUsableAnswer.wire
  private val _evaluation_failed = WorkflowAiDispatch.Disposition.EvaluationFailed.wire
  private val _route_preparation_failed = WorkflowAiDispatch.Disposition.RoutePreparationFailed.wire
  private val _rejection_stage = "review.result.rejection-stage"
  private val _rejection_reason = "review.result.rejection-reason"
  private val _provider_configuration = "provider-preflight-configuration-error"
  private enum ResultRejection(val wire: String) {
    case PublicResult extends ResultRejection("public-result")
    case TypedConversion extends ResultRejection("typed-conversion")
    case CanonicalResult extends ResultRejection("canonical-result")
  }
  /** The part of a typed review result that cannot be converted. The stage stays `typed-conversion`. */
  private enum ConversionRejection(val wire: String, val correction: String) {
    case ReviewObservations extends ConversionRejection("invalid-review-observations",
      "Omit reviewObservations, or give each item a unique identity of letters, digits and _ . : -, the category HYGIENE or " +
        "DEVELOPMENT_CANDIDATE, a summary and a rationale. An evidence gap is no observation.")
    case FixAssessment extends ConversionRejection("invalid-fix-assessment", "Omit fixAssessment.")
    case IssueReport extends ConversionRejection("invalid-issue-report",
      "Give each issue of issueReport one disposition and a rationale. Only RECURRING has a findingOrdinal.")
    case PlanRevision extends ConversionRejection("invalid-plan-revision", "Omit planRevision, or return its complete typed form.")
    case DependencyProposal extends ConversionRejection("invalid-dependency-proposal",
      "Omit dependencyProposal, or return its complete typed form.")
    case CompletionConditions extends ConversionRejection("invalid-completion-conditions",
      "Omit completionConditions, or return kind terminal-lf with one owned path for each finding.")
    case FindingSources extends ConversionRejection("invalid-finding-sources",
      "repairFindingSources needs exactly one source for each finding, with a kind and only the fields that this kind permits.")
    case DependencyValidation extends ConversionRejection("invalid-dependency-validation", "Omit dependencyValidation.")
    case DiagnosticRepair extends ConversionRejection("invalid-diagnostic-repair", "Omit diagnosticRepair.")
    case ContextAssessment extends ConversionRejection("invalid-context-assessment",
      "Omit contextAssessment, or return it with all its fields and exactly the issued candidate.")
    case AdvisorySelection extends ConversionRejection("invalid-advisory-selection",
      "Omit advisorySelection, or return its exact typed fields and matching finding ordinals.")
    case ReviewFollowup extends ConversionRejection("invalid-review-followup",
      "Omit reviewFollowup, or return the exact fields of its kind.")
  }
  private enum CanonicalRejection(val wire: String, val correction: String) {
    case InvalidOutcome extends CanonicalRejection("invalid-outcome",
      "Use exactly one of accept, repair or decision-needed.")
    case CallerObservation extends CanonicalRejection("caller-route-observation",
      "Omit callerRouteObservation. Runtime evidence is attached by the workflow.")
    case Codec extends CanonicalRejection("native-result-codec",
      "Use only the declared result fields and combinations for the selected verdict. Omit inapplicable optional fields.")
    case RepeatedConditions extends CanonicalRejection("repeated-condition-ids",
      "Report each issued acceptance condition ID exactly once.")
    case ConditionStatus extends CanonicalRejection("invalid-condition-status",
      "Use exactly satisfied, unsatisfied or not-evaluated as the status of a condition.")
    case MissingConditions extends CanonicalRejection("missing-condition-ids",
      "Include every applicable acceptance condition ID listed in the supplied contract.")
    case ExtraConditions extends CanonicalRejection("unexpected-condition-ids",
      "Use only IDs listed for this issued review. If none are listed, omit acceptance.")
    case UnexpectedReport extends CanonicalRejection("unexpected-acceptance-report",
      "No acceptance condition is issued for this review. Omit acceptance.")
    case CrossedConditions extends CanonicalRejection("missing-and-unexpected-condition-ids",
      "Replace the acceptance conditions with exactly the condition IDs listed for this issued review.")
    case PhaseSources extends CanonicalRejection("finding-sources-in-phase-review",
      "This review covers the whole Phase. Omit repairFindingSources.")
    case FindingSources extends CanonicalRejection("finding-sources-not-admitted",
      "Give repairFindingSources only with a repair verdict and evaluate every required condition. Each unsatisfied required condition needs one " +
        "required-condition source, in the order of the conditions, and its finding is exactly the detail of that condition. " +
        "Every other finding needs a step-purpose source of the issued Step with owned paths.")
    case Verdict extends CanonicalRejection("verdict-differs-from-conditions",
      "Accept only when every required condition is satisfied, and without findings. Without repairFindingSources, the findings of a repair " +
        "verdict are exactly the details of the unsatisfied required conditions, in the order of the conditions.")
  }

  private def _rejection_stage_of(outcome: Outcome): Option[ResultRejection] =
    Option.when(outcome.reason == _result_not_admitted)(outcome.receipt).flatten
      .flatMap(_.facts.hcursor.get[String](_rejection_stage).toOption)
      .flatMap(wire => ResultRejection.values.find(_.wire == wire))

  private def _rejection_detail(outcome: Outcome): Option[String] =
    outcome.receipt.flatMap(_.facts.hcursor.get[String](_rejection_reason).toOption)

  def rejectedResultRetryCorrection(prior: Retained): Option[String] =
    _returned_result_rejection(_effective_result_attempt(prior)).map {
      case ResultRejection.PublicResult =>
        prior.value.outcome.flatMap(_rejection_detail)
          .flatMap(wire => GoalPhaseApiReview.PublicRejection.values.find(_.wire == wire))
          .getOrElse(GoalPhaseApiReview.PublicRejection.InvalidRecord).correction
      case ResultRejection.TypedConversion =>
        "Keep the verdict and its typed fields consistent. Include only the optional fields allowed by the supplied review schema." +
          prior.value.outcome.flatMap(_rejection_detail).flatMap(wire => ConversionRejection.values.find(_.wire == wire))
            .fold("")(" " + _.correction)
      case ResultRejection.CanonicalResult =>
        prior.value.outcome.flatMap(_rejection_detail).flatMap(wire => CanonicalRejection.values.find(_.wire == wire))
          .map(_.correction).getOrElse(
            "Use only declared result fields for this verdict and exactly the applicable acceptance condition IDs.")
    }

  final case class Binding(session: String, sourceRevision: Long, kind: String, step: Option[String],
    plan: ContextReference, phase: String, repository: String, generation: Long, candidate: O.Snapshot,
    checksReceipt: String, attempt: String, continuation: String, revision: Long,
    origin: Option[String], profile: Option[GoalPhaseOperatingProfiles.Capture],
    intervening: Option[GoalPhaseNativeReview.InterveningEvidence] = None,
    followupSlotsVersion: Option[Int] = None, dailyOnly: Option[Boolean] = None,
    claudeProgram: Option[String] = None, groupedVerifiedFree: Option[Boolean] = None,
    verifiedFreePolicy: Option[Boolean] = None, prepaidRouting: Option[Boolean] = None,
    selectedEvidence: Option[Boolean] = None,
    reviewRouting: Option[WorkflowAiThinkingPolicy.ReviewRouting] = None,
    coreRouting: Option[Boolean] = None, workOrderRouting: Option[Boolean] = None) {
    /** An attempt that was retained before evidence was selected keeps its complete package. */
    def selectsEvidence: Boolean = selectedEvidence.contains(true)
    def usesPrepaidRouting: Boolean = prepaidRouting.contains(true)
    def usesCoreRouting: Boolean = coreRouting.contains(true)
    def usesWorkOrderRouting: Boolean = workOrderRouting.contains(true)
    def verifiedFree: Boolean =
      !usesPrepaidRouting && (claudeProgram.nonEmpty || groupedVerifiedFree.contains(true) || verifiedFreePolicy.contains(true))
    def managesProviderOrder: Boolean = verifiedFree || usesPrepaidRouting

    def matches(input: S.Request): Boolean =
      input.sourceRevision == (revision - 1).toString && matchesSubject(input)

    def matchesSubject(input: S.Request): Boolean =
      input.instanceIdentity == session &&
        input.kind == kind && input.stepIdentity == step && input.generation == generation &&
        input.selectedPlan.identity == plan.identity && input.selectedPlan.revision == plan.revision &&
        input.selectedPlan.phase == phase && input.selectedPlan.repository == repository &&
        input.candidate.contains(candidate) && input.checksReceipt.contains(checksReceipt)

    def sameReview(other: Binding): Boolean =
      session == other.session && kind == other.kind && step == other.step && plan == other.plan &&
        phase == other.phase && repository == other.repository && generation == other.generation &&
        candidate == other.candidate && checksReceipt == other.checksReceipt && origin == other.origin &&
        intervening == other.intervening && reviewRouting == other.reviewRouting && coreRouting == other.coreRouting &&
        workOrderRouting == other.workOrderRouting
  }
  object Binding {
    given Encoder[Binding] = deriveEncoder[Binding].mapJsonObject(fields =>
      Vector("dailyOnly", "claudeProgram", "groupedVerifiedFree", "verifiedFreePolicy", "prepaidRouting", "selectedEvidence", "reviewRouting",
        "coreRouting", "workOrderRouting").foldLeft(fields)((current, key) =>
        if (current(key).contains(Json.Null)) current.remove(key) else current))
    given Decoder[Binding] = deriveDecoder
  }

  final case class Receipt(provider: Option[String], model: Option[String], facts: Json) {
    def responseIdentity: Option[String] =
      facts.hcursor.get[String]("openai.response_id").toOption.orElse(
        facts.hcursor.downField("providerHttp").get[String]("requestId").toOption)
  }

  /** A validated Ollama route can complete without a provider response ID.
    * Its retained active attempt is the producer's execution identity. */
  private[admission] def reviewExecutor(binding: Binding, receipt: Receipt):
    Option[(String, String)] = {
    val facts = receipt.facts.hcursor
    val active = for {
      raw <- facts.get[String]("ai.task.route_attempts").toOption
      if _phase_receipt(binding, receipt) || (binding.usesWorkOrderRouting && _core_receipt(binding, receipt))
      routes <- io.circe.parser.parse(raw).toOption
      id <- routes.hcursor.get[String]("active_attempt_id").toOption.filter(_identifier)
      entries <- routes.hcursor.get[Vector[Json]]("attempts").toOption
      entry <- entries.find(_.hcursor.get[String]("attempt_id").contains(id))
    } yield (id, entry.hcursor.downField("receipt"))
    receipt.provider match {
      case Some("ollama") => active.map { case (id, _) => ("ollama:" + id, "native-ollama-included-review") }
      case Some("openai") =>
        val key = "ai.provider.http.request-id"
        val routeHttp = for {
          (_, selected) <- active
          id <- facts.get[String](key).toOption.filter(_.matches("req_[A-Za-z0-9_-]{1,128}"))
          if selected.get[String](key).contains(id)
        } yield id
        receipt.responseIdentity.filter(_.matches("(?:resp_|chatcmpl-|req_)[A-Za-z0-9_-]{1,128}")).orElse(routeHttp)
          .map(id => ("openai:" + id, "native-openai-included-review"))
      case Some("claude-code") if _core_receipt(binding, receipt) =>
        facts.get[String]("sm.workflow.review_owner_attempt").toOption.filter(_identifier)
          .map(id => ("claude:" + id, "native-claude-included-review"))
      case _ => None
    }
  }

  final case class CheckEvidenceRequest(candidate: String, continuation: String, criterion: String,
    checksReceipt: String, checkIdentity: String, stream: String, firstLine: Int, lastLine: Int)
  object CheckEvidenceRequest {
    given Encoder[CheckEvidenceRequest] = deriveEncoder
    given Decoder[CheckEvidenceRequest] = deriveDecoder
  }
  final case class SourceEvidenceRequest(candidate: String, continuation: String, criterion: String,
    checksReceipt: String, path: String, firstLine: Int, lastLine: Int, blob: String)
  object SourceEvidenceRequest {
    given Encoder[SourceEvidenceRequest] = deriveEncoder
    given Decoder[SourceEvidenceRequest] = deriveDecoder
  }
  /** Entries of the manifest of selected evidence. */
  final case class EvidenceItemsRequest(candidate: String, continuation: String, criterion: String,
    checksReceipt: String, evidence: Vector[String])
  object EvidenceItemsRequest {
    given Encoder[EvidenceItemsRequest] = deriveEncoder
    given Decoder[EvidenceItemsRequest] = deriveDecoder
  }
  /** One send of a review that did not give the outcome. It keeps its receipt, so its tokens stay counted. */
  final case class EarlierSend(suffix: String, status: String, reason: String, receipt: Option[Receipt])
  object EarlierSend {
    given Encoder[EarlierSend] = deriveEncoder
    given Decoder[EarlierSend] = deriveDecoder
  }
  /** `answered` is the part that the answering send adds to the identity of the attempt. `earlier` holds the sends
    * before it. Both are absent when the first send gave the outcome. */
  final case class Outcome(status: String, reason: String, receipt: Option[Receipt] = None,
    result: Option[S.Result] = None, missingEvidence: Option[CheckEvidenceRequest] = None,
    missingSource: Option[SourceEvidenceRequest] = None, missingItems: Option[EvidenceItemsRequest] = None,
    answered: Option[String] = None, earlier: Option[Vector[EarlierSend]] = None)
  object Outcome {
    given Encoder[Outcome] = deriveEncoder[Outcome].mapJson(value => value.mapObject(fields =>
      Vector("missingEvidence", "missingSource", "missingItems", "answered", "earlier").foldLeft(fields)((f, key) =>
        if (f(key).exists(_.isNull)) f.remove(key) else f)))
    given Decoder[Outcome] = deriveDecoder
  }
  /** `evidence` records how the input of the first round was selected. */
  final case class Attempt(binding: Binding, outcome: Option[Outcome], evidence: Option[Json] = None)
  object Attempt {
    given Encoder[Attempt] = deriveEncoder[Attempt].mapJsonObject(fields =>
      if (fields("evidence").contains(Json.Null)) fields.remove("evidence") else fields)
    given Decoder[Attempt] = deriveDecoder
  }
  final case class Retained(record: InstanceRecord, value: Attempt,
    followup: Option[RetainedFollowup] = None, grouped: Option[RetainedGrouped] = None,
    rejectedResultFallbackFrom: Option[String] = None) {
    def outcomeFollowup(outcome: Outcome): Option[RetainedFollowup] =
      followup.filter(item => item.value.phase == "result" &&
        item.value.first.status == "context-request" && item.value.second.contains(outcome))

    def route: Route = if (rejectedResultFallbackFrom.nonEmpty) Route.Codex else GoalPhaseNativeReviewAttempt.route(value)
  }

  private final case class Reissue(attempt: String, participant: String)
  private object Reissue {
    given Encoder[Reissue] = deriveEncoder
    given Decoder[Reissue] = deriveDecoder
  }
  private val _reissue_codec = new WorkflowResultJsonV1.PayloadCodec[Reissue] {
    val typeIdentity = "GoalPhaseNativeReviewUnknownReissue"
    def encode(value: Reissue): Json = value.asJson
    def decode(value: Json): Either[String, Reissue] = value.as[Reissue].left.map(_.message).flatMap { parsed =>
      Either.cond(encode(parsed) == value && _text(parsed.attempt) && _text(parsed.participant), parsed,
        "invalid unknown review reissue")
    }
  }

  // A returned unknown acknowledges completion of the owning call, not the
  // outcome of a provider. An intent with no recorded result can still be live.
  def reissuable(value: Retained): Boolean =
    value.grouped.isEmpty &&
      (value.value.outcome.exists(o => o.status == "uncertain" && o.reason == "provider-result-unconfirmed") ||
        returnedResultRejection(value)) &&
      _reissue_boundary(value, returnedResultRejection(value))

  private[admission] def returnedUnconfirmed(value: Retained): Boolean =
    value.grouped.isEmpty && value.value.outcome.exists(outcome =>
      outcome.status == "uncertain" && outcome.reason == "provider-result-unconfirmed") &&
      _reissue_boundary(value, allowFollowupRejection = false)

  def automaticReturnedDailyReissue(value: Retained): Boolean = {
    val effective = _effective_result_attempt(value)
    effective.binding.managesProviderOrder && reissuable(value) && returnedResultRejection(effective) &&
      effective.outcome.flatMap(_.receipt).exists { receipt =>
        val facts = receipt.facts.hcursor
        receipt.provider.contains("openai") &&
          facts.get[String]("ai.task.disposition").contains("api-completed") &&
          (if (effective.binding.usesPrepaidRouting) facts.get[String]("ai.usage.reservation_basis").toOption
              .exists(Set(_daily_reservation, _prepaid_balance))
            else facts.get[String]("ai.task.routing_policy").contains("verified-free-v1") &&
              facts.get[String]("ai.usage.reservation_basis").contains(_daily_reservation)) &&
          _phase_receipt(effective.binding, receipt) &&
          _single_terminal_route(receipt, verifiedfreeonly = effective.binding.verifiedFree)
      }
  }

  def automaticReissue(record: InstanceRecord): Boolean = record.causation.value == _automatic_reissue_cause

  def automaticReissueBinding(binding: Binding): Boolean =
    (binding.verifiedFreePolicy.contains(true) || binding.usesPrepaidRouting) && !binding.dailyOnly.contains(true) &&
      binding.profile.flatMap(_.dispatchDecision).exists(_.transport == "api")

  private def _is_reissue_cause(cause: String): Boolean =
    cause == _reissue_cause || cause == _automatic_reissue_cause

  private def _reissue_boundary(value: Retained, allowFollowupRejection: Boolean): Boolean =
    if (value.value.binding.followupSlotsVersion.contains(2))
      value.followup.exists(round => round.value.phase == "result" &&
        ((round.value.first.status == "uncertain" && round.value.second.contains(skippedFollowup(round.value.first))) ||
          (allowFollowupRejection && round.value.first.status == "context-request" &&
            round.value.first.receipt.exists(_conclusive_receipt(answering(value.value.binding, round.value.first), _)))))
    else value.record.causation.value == resultCause

  // Earlier releases admitted a canonical rejection using its completed
  // active route. This predicate only qualifies readback of an existing reissue.
  private def _legacy_canonical_rejection(value: Attempt): Boolean = value.outcome.exists(outcome =>
    outcome.status == "uncertain" && outcome.reason == _result_not_admitted && outcome.result.isEmpty &&
      _rejection_stage_of(outcome).contains(ResultRejection.CanonicalResult) &&
      outcome.receipt.exists(receipt => receipt.facts.hcursor.get[String]("ai.task.disposition").contains("api-completed") &&
        _phase_receipt(value.binding, receipt) && _completed_receipt(value.binding, receipt, None)))

  private[admission] def retainedReissuable(value: Retained): Boolean =
    reissuable(value) || (value.grouped.isEmpty && _legacy_canonical_rejection(value.value) &&
      _reissue_boundary(value, allowFollowupRejection = false))

  private[admission] def canResumeRetainedReissue(value: Retained, nextCause: Option[String]): Boolean =
    reissuable(value) || (retainedReissuable(value) && nextCause.contains(intentCause))

  def returnedResultRejection(value: Attempt): Boolean = _returned_result_rejection(value).nonEmpty
  def returnedResultRejection(value: Retained): Boolean = returnedResultRejection(_effective_result_attempt(value))

  private def _returned_result_rejection(value: Attempt): Option[ResultRejection] = for {
    outcome <- value.outcome.filter(o => o.status == "uncertain" && o.result.isEmpty)
    stage <- _rejection_stage_of(outcome)
    _ <- outcome.receipt.filter(_conclusive_receipt(answering(value.binding, outcome), _))
  } yield stage

  private def _effective_result_attempt(value: Retained): Attempt =
    value.value.outcome.flatMap(value.outcomeFollowup).fold(value.value)(round =>
      value.value.copy(binding = value.value.binding.copy(attempt = round.value.requestId)))

  /** The sends after the first one. A corrected request and the free route have their own identity. */
  val correctionSend = ":correction:1"
  /** Only attempts of earlier versions have the two sends that started after the local model. */
  val freeSend = ":free:1"
  val freeCorrectionSend = ":free:1:correction:1"
  val followupSend = ":followup:1"
  /** Only attempts of earlier versions sent a request with an unknown result again. The part follows that send. */
  val resendPart = ":resend:1"
  private val _later_sends = Vector(correctionSend, freeSend, freeCorrectionSend, followupSend)

  /** The call returned, but nobody knows whether the provider worked on the request. */
  private[admission] def unconfirmed(outcome: Outcome): Boolean =
    outcome.status == "uncertain" && outcome.reason == "provider-result-unconfirmed"

  /** The binding of the send that gave this outcome. */
  private[admission] def answering(binding: Binding, outcome: Outcome): Binding =
    Option(outcome).flatMap(_.answered).fold(binding)(suffix => binding.copy(attempt = binding.attempt + suffix))

  /** Adds the sends before the one that answered. */
  private[admission] def answeredBy(suffix: String, earlier: Vector[(String, Outcome)], outcome: Outcome): Outcome =
    if (earlier.isEmpty) outcome else outcome.copy(answered = Some(suffix),
      earlier = Some(earlier.map((id, value) => EarlierSend(id, value.status, value.reason, value.receipt))))

  private def _sends_valid(outcome: Outcome): Boolean = (outcome.answered, outcome.earlier) match {
    case (None, None) => true
    case (Some(suffix), Some(sends)) if sends != null && sends.nonEmpty && !sends.contains(null) =>
      val order = sends.map(_.suffix) :+ suffix
      val requests = order.map(_.stripSuffix(resendPart)).distinct
      val lost = sends.zip(order.tail).filter((send, next) => next == send.suffix + resendPart).map(_._1)
      requests.head.isEmpty && order.distinct == order && requests.tail == _later_sends.filter(requests.contains) &&
        order.count(_.endsWith(resendPart)) == lost.size && lost.size <= 1 && order.size == requests.size + lost.size &&
        lost.forall(send => send.status == "uncertain" && send.reason == "provider-result-unconfirmed") && sends.forall(send => _text(send.status) && _text(send.reason))
    case _ => false
  }

  def admittedResultBinding(value: Retained): Binding = _effective_result_attempt(value).binding

  def conclusiveCompletedResult(value: Retained): Option[S.Result] = {
    val attempt = _effective_result_attempt(value)
    for {
      outcome <- attempt.outcome.filter(outcome => value.grouped.isEmpty && outcome.status == "completed")
      receipt <- outcome.receipt if _conclusive_receipt(answering(attempt.binding, outcome), receipt)
      result <- outcome.result
    } yield result
  }

  private def _conclusive_receipt(binding: Binding, receipt: Receipt): Boolean = {
    val facts = receipt.facts.hcursor
    _completed_receipt(binding, receipt, None) && (if (binding.usesCoreRouting)
      facts.get[String]("ai.task.disposition").toOption.exists(Set("api-completed", "completed")) &&
        reviewExecutor(binding, receipt).nonEmpty
    else facts.get[String]("ai.task.contract").contains("textus-ai.bounded-included-task.v1") ||
      (facts.get[String]("ai.task.disposition").toOption.exists(WorkflowAiDispatch.answered) &&
        _phase_receipt(binding, receipt) && _single_terminal_route(receipt)))
  }

  def rejectionStage(value: Attempt): Option[String] = value.outcome.flatMap(_rejection_stage_of).map(_.wire)

  def reissueSuccessorMatches(original: Retained, successor: Binding): Boolean =
    !(returnedResultRejection(original) || _legacy_canonical_rejection(original.value)) ||
      original.value.binding.sameReview(successor)

  /** This is derived from the actual one-time reissue while walking history.
    * It never replaces the rejected provider outcome or allocates another attempt. */
  def rejectedResultReissueFallback(prior: Retained, successor: Retained): Option[String] = {
    val original = prior.value
    val next = successor.value
    val fallback = original.binding.profile.flatMap(_.fallbackDecision)
    Option.when(reissuable(successor) && returnedResultRejection(prior) && returnedResultRejection(successor) &&
      original.binding.sameReview(next.binding) && original.binding.attempt != next.binding.attempt &&
      original.binding.sourceRevision < next.binding.sourceRevision && !original.binding.dailyOnly.contains(true) &&
      !next.binding.dailyOnly.contains(true) && fallback.exists(_.transport == "codex") &&
      next.binding.profile.flatMap(_.fallbackDecision) == fallback)(original.binding.attempt)
  }

  /** A refused verdict that used no allowance gets no automatic correction. The caller then gets the review. */
  def refusedWithoutCorrection(value: Retained): Option[String] = {
    val binding = value.value.binding
    Option.when(binding.managesProviderOrder && !binding.dailyOnly.contains(true) && reissuable(value) &&
      returnedResultRejection(value) && !_effective_result_attempt(value).outcome.flatMap(_.receipt).exists(_.provider.contains("openai")) &&
      binding.profile.flatMap(_.fallbackDecision).exists(_.transport == "codex"))(binding.attempt)
  }

  private def _single_terminal_route(receipt: Receipt, verifiedfreeonly: Boolean = false): Boolean = {
    val routes = for {
      raw <- receipt.facts.hcursor.get[String]("ai.task.route_attempts").toOption
      json <- io.circe.parser.parse(raw).toOption
      attempts <- json.hcursor.get[Vector[Json]]("attempts").toOption
    } yield attempts.map(_.hcursor)
    routes.exists { attempts =>
      val dispositions = attempts.map(_.get[String]("disposition").toOption)
      dispositions.count(_.contains("completed")) == 1 &&
        dispositions.forall(_.exists(Set("completed", "failed", "declined"))) &&
        (!verifiedfreeonly || !attempts.exists(_.get[String]("route").contains("openai-prepaid-credit")))
    }
  }

  def rejectedResultFallbackWorkMatches(retained: Retained, input: S.Request,
    order: WorkflowContinuation.WorkOrder[S.Request]): Boolean = {
    val binding = retained.value.binding
    binding.matches(input) && binding.continuation == order.request.continuationId.value &&
      binding.revision == order.request.expectedRevision.value.toLong &&
      order.requirement.disposition.exists(value => value.placement == ExecutionPlacement.Delegated &&
        value.independence == ExecutionIndependence.Required && binding.origin.contains(value.originContextIdentity)) &&
      binding.profile.flatMap(_.fallbackDecision).exists(decision => decision.transport == "codex" &&
        input.operatingProfile.flatMap(_.dispatchDecision).contains(decision))
  }

  def reissueC(session: F.Session, configuration: Configuration, core: ActionCall.Core, original: Retained,
    automatic: Boolean = false):
    Consequence[InstanceRecord] = for {
    _ <- if (original.record == session.current && (if (automatic) automaticReturnedDailyReissue(original) else reissuable(original)))
      Consequence.unit
      else F.invalid("review reissue requires the current returned UNKNOWN attempt")
    cause = if (automatic) _automatic_reissue_cause else _reissue_cause
    entry <- _entry_c(original.record, cause)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, _reissue_codec)
    binding = original.value.binding
    value = Reissue(binding.attempt, session.participantIdentity)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration,
      _reference(binding.session, binding.sourceRevision, "reissue-unknown"), original.record, original.record.revision,
      entry, TypedValue(_reissue_codec.typeIdentity, value)), pure)(using core.executionContext)
  } yield saved.receipt.next

  def retainedReissueC(session: F.Session, core: ActionCall.Core, original: Retained):
    Consequence[Option[InstanceRecord]] =
    _retained_reissue_c(session.storage, session.current, session.participantIdentity, core, original)

  private def _retained_reissue_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    participant: String, core: ActionCall.Core, original: Retained):
    Consequence[Option[InstanceRecord]] = for {
    next <- GoalPhaseNativeHistory.nextC(current, original.record)
    result <- next.filter(entry => _is_reissue_cause(entry.causation.value)) match {
      case None => Consequence.success(None)
      case Some(entry) => for {
        _ <- if (if (entry.causation.value == _automatic_reissue_cause)
            automaticReturnedDailyReissue(original) else retainedReissuable(original)) Consequence.unit
          else F.invalid("reissue crosses an ineligible review attempt")
        adapter <- storage.bindMechanicalC(F.advanceOperation, _reissue_codec)
        binding = original.value.binding
        saved <- adapter.loadRetainedC(_reference(binding.session, binding.sourceRevision, "reissue-unknown"))(using core.executionContext)
          .flatMap(_.fold(F.invalid("review reissue receipt is missing"))(Consequence.success))
        _ <- if (saved.receipt.current == original.record &&
            saved.receipt.payload.value == Reissue(binding.attempt, participant)) Consequence.unit
          else F.invalid("review reissue crosses the retained attempt or participant")
        record <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, original.record, saved.receipt.next, entry.causation.value)
      } yield Some(record)
    }
  } yield result

  /** Versioned representation for the two additional fixed slots. This type
    * does not itself write a checkpoint or authorize a provider call. */
  final case class FollowupCheckpoint(binding: Binding, first: Outcome, requestId: String,
    phase: String, second: Option[Outcome])
  object FollowupCheckpoint {
    given Encoder[FollowupCheckpoint] = deriveEncoder
    given Decoder[FollowupCheckpoint] = deriveDecoder
  }

  private[admission] def followupRequestId(binding: Binding): String = binding.attempt + ":followup:1"

  private[admission] def followupIntent(first: Attempt): Either[String, FollowupCheckpoint] = {
    if (first == null || first.binding == null || !_valid_binding(first.binding) ||
        first.outcome == null || !first.outcome.exists(o => _valid_outcome(first.binding, o)))
      Left("first-result-not-admitted")
    else {
      val id = followupRequestId(first.binding)
      if (!WorkflowAiDispatch.WorkflowAiId.isValidValue(id)) Left("followup-identity-invalid")
      else Right(FollowupCheckpoint(first.binding, first.outcome.get, id, "intent", None))
    }
  }

  private[admission] def skippedFollowup(first: Outcome): Outcome =
    skipped(if (first.status == "context-request") "followup-not-configured" else "followup-not-required")

  private def _usage(receipt: Receipt): Option[(Long, Long)] = for {
    input <- receipt.facts.hcursor.get[String]("ai.usage.input_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
    output <- receipt.facts.hcursor.get[String]("ai.usage.output_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
    total <- scala.util.Try(Math.addExact(input, output)).toOption
    reported = receipt.facts.hcursor.get[String]("ai.usage.total_tokens").toOption
    if reported.forall(_.toLongOption.contains(total))
  } yield (input, output)

  /** The tokens of all sends of one outcome. `None` tells that a send did not report them. */
  private[admission] def usedTokens(value: Outcome): Option[Long] = {
    val sends = value.earlier.toVector.flatten.map(_.receipt) :+ value.receipt
    val counted = sends.flatMap(_.flatMap(receipt => WorkflowAiDispatch.reportedTokens(receipt.facts)))
    Option.when(counted.size == sends.size)(counted.sum)
  }

  private[admission] def combinedFollowupUsage(value: FollowupCheckpoint): Option[(Long, Long)] = for {
    initial <- value.first.receipt.flatMap(_usage)
    sends = value.first.earlier.toVector.flatten.map(_.receipt.flatMap(_usage))
    if sends.forall(_.nonEmpty)
    first = sends.flatten.foldLeft(initial) { case ((a, b), (c, d)) => (a + c, b + d) }
    second <- value.second.flatMap(_.receipt).flatMap(_usage)
    input <- scala.util.Try(Math.addExact(first._1, second._1)).toOption
    output <- scala.util.Try(Math.addExact(first._2, second._2)).toOption
    _ <- scala.util.Try(Math.addExact(input, output)).toOption
  } yield (input, output)

  private[admission] def combinedFollowupTokens(value: FollowupCheckpoint): Option[Long] = for {
    first <- usedTokens(value.first)
    second <- value.second.flatMap(usedTokens)
  } yield first + second

  /** Prepare one bounded second call, retaining the complete initial prompt.
    * The producer still owns the separate allowance and per-call admission. */
  private[admission] def followupPrompt(first: Outcome, material: Either[String, String],
    originalPrompt: String, limit: Int, retainedByProvider: Boolean = false,
    ceiling: Int = WorkflowAiDispatch.reviewMaximumBytes): Either[String, String] = {
    if (first.status != "context-request") Left("followup-not-required")
    else if (first.receipt.flatMap(receipt => WorkflowAiDispatch.reportedTokens(receipt.facts)).isEmpty) Left("followup-first-usage-unavailable")
    else material.left.map { reason =>
      if (_source_followup_failures(reason)) reason else "followup-evidence-unavailable"
    }.flatMap { text =>
      val parsed = for {
        json <- io.circe.parser.parse(text).toOption
        if Set("sm-workflow.review-check-followup.v1", "sm-workflow.review-source-followup.v1", GoalPhaseApiReview.evidenceFollowupSchema)
          .contains(json.hcursor.get[String]("schema").getOrElse(""))
        request <- json.hcursor.downField("request").focus
        evidence <- json.hcursor.downField("evidence").focus
      } yield Json.obj("request" -> request, "evidence" -> evidence).noSpaces
      parsed.toRight("followup-evidence-unavailable").flatMap { addition =>
        val prefix = if (retainedByProvider) "" else originalPrompt + "\n"
        val prompt = prefix + "Previously requested evidence follows. Use it together with the entire original review scope; produce one final independent review. No further evidence round is available.\n" + addition
        val cap = math.min(limit, ceiling)
        if (cap <= 0 || prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > cap)
          Left("followup-input-limit-exceeded") else Right(prompt)
      }
    }
  }

  private[admission] def followupResult(intent: FollowupCheckpoint, result: Outcome): Either[String, FollowupCheckpoint] =
    if (!validFollowupCheckpoint(intent) || intent.phase != "intent") Left("followup-intent-invalid")
    else {
      val binding = intent.binding.copy(attempt = intent.requestId)
      if (result == null || result.status == "context-request" || !_valid_outcome(binding, result))
        Left("followup-result-not-admitted")
      else Right(intent.copy(phase = "result", second = Some(result)))
    }

  private[admission] def validFollowupCheckpoint(value: FollowupCheckpoint): Boolean =
    value != null && value.binding != null && value.first != null && value.second != null &&
      _valid_binding(value.binding) && _valid_outcome(value.binding, value.first) &&
      value.requestId == followupRequestId(value.binding) && WorkflowAiDispatch.WorkflowAiId.isValidValue(value.requestId) &&
      ((value.phase == "intent" && value.second.isEmpty) || (value.phase == "result" &&
        value.second.exists(result => result.status != "context-request" &&
          _valid_outcome(value.binding.copy(attempt = value.requestId), result))))

  private[admission] val followupCodec: WorkflowResultJsonV1.PayloadCodec[FollowupCheckpoint] =
    new WorkflowResultJsonV1.PayloadCodec[FollowupCheckpoint] {
      val typeIdentity = "GoalPhaseNativeReviewFollowupCheckpoint"
      def encode(value: FollowupCheckpoint): Json = Json.obj(
        "schemaVersion" -> Json.fromString("sm-workflow.native-review-followup.v2"), "payload" -> value.asJson)
      def decode(value: Json): Either[String, FollowupCheckpoint] = for {
        checkpoint <- value.hcursor.get[FollowupCheckpoint]("payload").left.map(_.message)
        _ <- Either.cond(validFollowupCheckpoint(checkpoint) && encode(checkpoint) == value, (),
          "invalid native review follow-up checkpoint")
      } yield checkpoint
    }

  /** A grouped plan is deliberately a separate wire type. Neither scope is a
    * verdict, and a partially recorded pair cannot be admitted as one. */
  final case class GroupScope(identity: String, workResource: String, candidateTree: String,
    checksReceipt: String, paths: Vector[String], packetSha256: String)
  object GroupScope {
    given Encoder[GroupScope] = deriveEncoder
    given Decoder[GroupScope] = deriveDecoder
  }
  final case class GroupedCheckpoint(binding: Binding, workResource: String, first: GroupScope,
    second: GroupScope, phase: String, firstOutcome: Option[Outcome], secondOutcome: Option[Outcome])
  object GroupedCheckpoint {
    given Encoder[GroupedCheckpoint] = deriveEncoder
    given Decoder[GroupedCheckpoint] = deriveDecoder
  }

  private[admission] def validGroupScopes(work: String, candidate: String, checks: String,
    first: GroupScope, second: GroupScope): Boolean = {
    def valid(scope: GroupScope): Boolean = scope != null &&
      Option(scope.identity).exists(_.nonEmpty) && scope.workResource == work &&
      scope.candidateTree == candidate && scope.checksReceipt == checks &&
      scope.paths != null && scope.paths.nonEmpty && scope.paths.forall(p => p != null && p.nonEmpty) &&
      scope.paths.distinct == scope.paths && Option(scope.packetSha256).exists(_.matches("[0-9a-f]{64}"))
    Option(work).exists(_.nonEmpty) && Option(candidate).exists(_.nonEmpty) && Option(checks).exists(_.nonEmpty) &&
      valid(first) && valid(second) && first.identity != second.identity &&
      first.packetSha256 != second.packetSha256 && !first.paths.exists(second.paths.contains)
  }

  private[admission] def validGroupedCheckpoint(value: GroupedCheckpoint): Boolean =
    value != null && value.binding != null && _valid_binding(value.binding) &&
      value.firstOutcome != null && value.secondOutcome != null &&
      validGroupScopes(value.workResource, value.binding.candidate.tree, value.binding.checksReceipt, value.first, value.second) &&
      ((value.phase == "intent" && value.firstOutcome.isEmpty && value.secondOutcome.isEmpty) ||
        (value.phase == "first-result" && value.firstOutcome.exists(_valid_outcome(value.binding, _)) && value.secondOutcome.isEmpty) ||
        (value.phase == "second-intent" && value.firstOutcome.exists(_valid_outcome(value.binding, _)) && value.secondOutcome.isEmpty) ||
        (value.phase == "result" && value.firstOutcome.exists(_valid_outcome(value.binding, _)) &&
          value.secondOutcome.exists(_valid_outcome(value.binding.copy(attempt = followupRequestId(value.binding)), _))))

  private[admission] val groupedCodec: WorkflowResultJsonV1.PayloadCodec[GroupedCheckpoint] =
    new WorkflowResultJsonV1.PayloadCodec[GroupedCheckpoint] {
      val typeIdentity = "GoalPhaseNativeReviewGroupedCheckpoint"
      def encode(value: GroupedCheckpoint): Json = Json.obj(
        "schemaVersion" -> Json.fromString("sm-workflow.native-review-grouped.v3"), "payload" -> value.asJson)
      def decode(value: Json): Either[String, GroupedCheckpoint] = for {
        checkpoint <- value.hcursor.get[GroupedCheckpoint]("payload").left.map(_.message)
        _ <- Either.cond(validGroupedCheckpoint(checkpoint) && encode(checkpoint) == value, (),
          "invalid native grouped review checkpoint")
      } yield checkpoint
    }

  private val _group_phases = Vector("intent", "first-result", "second-intent", "result")
  private def _group_cause(phase: String): String = "ordered-native-review-api:grouped-v3:" + phase
  private[admission] val groupedIntentCause: String = _group_cause("intent")
  private def _group_reference(binding: Binding, phase: String): WorkflowMechanicalTransition.Reference =
    _reference(binding.session, binding.sourceRevision, "grouped-v3-" + phase)

  private def _group_successor(previous: GroupedCheckpoint, next: GroupedCheckpoint): Boolean = {
    val index = _group_phases.indexOf(previous.phase)
    index >= 0 && index + 1 < _group_phases.size && next.phase == _group_phases(index + 1) &&
      previous.binding == next.binding && previous.workResource == next.workResource &&
      previous.first == next.first && previous.second == next.second &&
      (previous.firstOutcome.isEmpty || previous.firstOutcome == next.firstOutcome) &&
      (previous.secondOutcome.isEmpty || previous.secondOutcome == next.secondOutcome)
  }

  private[admission] final case class RetainedGrouped(record: InstanceRecord, value: GroupedCheckpoint)

  private[admission] def saveGroupedC(session: F.Session, configuration: Configuration, core: ActionCall.Core,
    previous: InstanceRecord, value: GroupedCheckpoint): Consequence[InstanceRecord] = for {
    _ <- groupedCodec.decode(groupedCodec.encode(value)).fold(F.invalid, _ => Consequence.unit)
    index = _group_phases.indexOf(value.phase)
    _ <- if (index >= 0 && previous.identity.value == value.binding.session &&
      previous.revision.value == value.binding.sourceRevision + index &&
      (index == 0 || previous.causation.value == _group_cause(_group_phases(index - 1)))) Consequence.unit
      else F.invalid("grouped review is not its exact adjacent slot")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, groupedCodec)
    _ <- if (index == 0) Consequence.unit else for {
      prior <- adapter.loadRetainedC(_group_reference(value.binding, _group_phases(index - 1)))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("previous grouped checkpoint is missing")))
      checked <- groupedCodec.decode(groupedCodec.encode(prior.receipt.payload.value)).fold(F.invalid, Consequence.success)
      _ <- if (prior.receipt.next == previous && _group_successor(checked, value)) Consequence.unit
        else F.invalid("grouped checkpoint crosses its retained predecessor")
    } yield ()
    entry <- _entry_c(previous, _group_cause(value.phase))
    expected <- previous.appendC(previous.revision, entry)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration,
      _group_reference(value.binding, value.phase), previous, previous.revision, entry,
      TypedValue(groupedCodec.typeIdentity, value)), pure)(using core.executionContext)
    _ <- if (saved.receipt.current == previous && saved.receipt.next == expected && saved.receipt.payload.value == value)
      Consequence.unit else F.invalid("grouped checkpoint receipt differs from its transition")
  } yield saved.receipt.next

  private[admission] def retainedGroupedC(storage: WorkflowComponentStorage, current: InstanceRecord,
    original: InstanceRecord, binding: Binding, core: ActionCall.Core): Consequence[Option[RetainedGrouped]] = for {
    _ <- if (binding.session == original.identity.value && binding.sourceRevision == original.revision.value)
      Consequence.unit else F.invalid("grouped review source differs")
    adapter <- storage.bindMechanicalC(F.advanceOperation, groupedCodec)
    result <- _group_phases.foldLeft(Consequence.success(Option.empty[RetainedGrouped])) { (priorC, phase) =>
      priorC.flatMap { prior =>
        if (phase != "intent" && prior.isEmpty) Consequence.success(None)
        else {
          val previous = prior.fold(original)(_.record)
          adapter.loadRetainedC(_group_reference(binding, phase))(using core.executionContext).flatMap {
            case None if phase == "intent" => Consequence.success(None)
            case None => GoalPhaseNativeHistory.nextC(current, previous).flatMap { next =>
              if (next.isEmpty) Consequence.success(prior) else F.invalid("grouped history crossed a missing checkpoint")
            }
            case Some(saved) => for {
              value <- groupedCodec.decode(groupedCodec.encode(saved.receipt.payload.value)).fold(F.invalid, Consequence.success)
              _ <- if (value.phase == phase && value.binding == binding &&
                prior.forall(p => _group_successor(p.value, value))) Consequence.unit
                else F.invalid("grouped checkpoint differs from its predecessor")
              record <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, previous, saved.receipt.next, _group_cause(phase))
            } yield Some(RetainedGrouped(record, value))
          }
        }
      }
    }
  } yield result

  private[admission] def retainedGroupedStartC(storage: WorkflowComponentStorage, current: InstanceRecord,
    original: InstanceRecord, core: ActionCall.Core): Consequence[RetainedGrouped] = for {
    adapter <- storage.bindMechanicalC(F.advanceOperation, groupedCodec)
    ref = _reference(original.identity.value, original.revision.value, "grouped-v3-intent")
    saved <- adapter.loadRetainedC(ref)(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("grouped review intent is missing")))
    initial <- groupedCodec.decode(groupedCodec.encode(saved.receipt.payload.value)).fold(F.invalid, Consequence.success)
    _ <- if (initial.phase == "intent" && initial.binding.session == original.identity.value &&
      initial.binding.sourceRevision == original.revision.value) Consequence.unit
      else F.invalid("grouped review intent crosses its source")
    retained <- retainedGroupedC(storage, current, original, initial.binding, core)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("grouped review intent disappeared")))
  } yield retained

  private[admission] def anticipatedGroupedC(original: InstanceRecord): Consequence[InstanceRecord] =
    _group_phases.foldLeft(Consequence.success(original))((prior, phase) =>
      prior.flatMap(_append_c(_, _group_cause(phase))))

  /** The checkpoint's two scopes must have been bound to the actual packet
    * bytes by the dispatcher before each corresponding intent was executed. */
  private[admission] def reconcileGrouped(value: GroupedCheckpoint, resource: String,
    requiredCriteria: Set[String]): Either[String, S.Result] = {
    if (!validGroupedCheckpoint(value) || value.phase != "result") Left("grouped-review-incomplete")
    else if (resource != value.workResource) Left("grouped-review-work-mismatch")
    else if (value.first.identity != "complete-context-group-1" || value.second.identity != "complete-context-group-2")
      Left("grouped-review-context-unproven")
    else {
      val first = value.firstOutcome.get
      val second = value.secondOutcome.get
      val secondBinding = value.binding.copy(attempt = followupRequestId(value.binding))
      val receipts = for {
        a <- first.receipt.filter(_completed_receipt(value.binding, _, Some(resource)))
        b <- second.receipt.filter(_completed_receipt(secondBinding, _, Some(resource)))
        x <- reviewExecutor(value.binding, a).map(_._1)
        y <- reviewExecutor(secondBinding, b).map(_._1) if x != y
      } yield ()
      if (receipts.isEmpty) Left("grouped-review-receipt-unavailable")
      else (for {
        a <- first.result if first.status == "completed"
        b <- second.result if second.status == "completed"
        result <- _merge_grouped_verdicts(a, b, requiredCriteria)
      } yield result).toRight("grouped-review-verdict-not-reconciled")
    }
  }

  private def _merge_grouped_verdicts(a: S.Result, b: S.Result, requiredCriteria: Set[String]): Option[S.Result] = {
      def complete(result: S.Result): Boolean = result.outcome == "accept" && result.findings.isEmpty &&
        result.planRevision.isEmpty && result.dependencyProposal.isEmpty && result.repairFindingSources.isEmpty &&
        (result.acceptance.exists(r => r.conditions.map(_.identity).toSet == requiredCriteria &&
          r.conditions.map(_.identity).distinct.size == r.conditions.size &&
          r.conditions.forall(_.status == "satisfied")) || (requiredCriteria.isEmpty && result.acceptance.isEmpty))
      for {
        _ <- Option.when(complete(a) && complete(b) &&
          a.issueReport.isEmpty && b.issueReport.isEmpty &&
          a.copy(summary = b.summary, acceptance = b.acceptance) == b)(())
        summary = "Group 1: " + a.summary + "\nGroup 2: " + b.summary
        if summary.length <= 4096
        merged <- (a.acceptance, b.acceptance) match {
          case (None, None) => Some(None)
          case (Some(x), Some(y)) =>
            val other = y.conditions.map(c => c.identity -> c).toMap
            val observations = x.conditions.map(c => c.copy(detail = "Group 1: " + c.detail + "\nGroup 2: " + other(c.identity).detail))
            val advisories = (x.advisories.map("Group 1: " + _) ++ y.advisories.map("Group 2: " + _))
            Option.when(observations.forall(_.detail.length <= 4096) && advisories.forall(_.length <= 4096))(
              Some(x.copy(conditions = observations, advisories = advisories)))
          case _ => None
        }
      } yield a.copy(summary = summary, acceptance = merged)
  }

  private[admission] def groupedClaudeResultC(work: WorkflowInteraction[S.Request, Nothing],
    retained: RetainedGrouped, resource: String, claude: Vector[ClaudeCode.ReviewStore.GroupedResult]):
    Consequence[Option[ContinuationResult[S.Result]]] = for {
    input <- NativeWorkflowOperationOutput.workInputC(work)
    order <- work.current match {
      case value: WorkflowContinuation.WorkOrder[S.Request] => Consequence.success(value)
      case _ => F.invalid("grouped Claude review requires its exact WorkOrder")
    }
    value = retained.value
    binding = value.binding
    request = order.request
    disposition <- order.requirement.disposition.filter(d => d.placement == ExecutionPlacement.Delegated &&
      d.independence == ExecutionIndependence.Required && binding.origin.contains(d.originContextIdentity))
      .map(Consequence.success).getOrElse(F.invalid("grouped Claude review has no independent disposition"))
    _ <- if (validGroupedCheckpoint(value) && value.phase == "result" && value.workResource == resource &&
      value.first.identity == "complete-context-group-1" && value.second.identity == "complete-context-group-2" &&
      claude != null && claude.nonEmpty && claude.size <= 2 &&
      claude.forall(_.group.checkpoint == value) &&
      binding.matches(input) && work.handle.instanceIdentity.value == binding.session &&
      request.runId.value == binding.session && request.continuationId.value == binding.continuation &&
      request.expectedRevision.value == binding.revision.toString && request.evidence.requiredEvidence.isEmpty &&
      request.completion.requiredFacts.isEmpty) Consequence.unit else F.invalid("grouped Claude review crosses its retained scopes")
    ordinals = ClaudeCode.ReviewStore.groupedEligibleOrdinals(value)
    selected = ordinals.map(i => if (i == 1) value.first else value.second)
    _ <- if (ordinals.nonEmpty && claude.size == ordinals.size &&
      claude.map(x => x.group.identity -> x.group.packetDigest).toSet == selected.map(x => x.identity -> x.packetSha256).toSet &&
      claude.map(_.group.identity).distinct.size == claude.size)
      Consequence.unit else F.invalid("grouped Claude results cross their exact unresolved packets")
    parts <- Vector(1, 2).foldLeft(Consequence.success(Vector.empty[(S.Result, String, ContextReference)])) { (prior, ordinal) =>
      prior.flatMap { parts =>
        val scope = if (ordinal == 1) value.first else value.second
        claude.find(_.group.identity == scope.identity) match {
          case Some(result) => Consequence.success(parts :+ ((result.result, result.worker, result.reference)))
          case None =>
            val nativeBinding = if (ordinal == 1) binding else binding.copy(attempt = followupRequestId(binding))
            val outcome = if (ordinal == 1) value.firstOutcome else value.secondOutcome
            val native = for {
              actual <- outcome.filter(_.status == "completed")
              result <- actual.result
              receipt <- actual.receipt.filter(_completed_receipt(nativeBinding, _, Some(resource)))
              worker <- reviewExecutor(nativeBinding, receipt).map(_._1)
            } yield (result, worker, ContextReference(_group_reference(binding, if (ordinal == 1) "first-result" else "result").identity, "1"))
            native.map(x => Consequence.success(parts :+ x)).getOrElse(F.invalid("retained grouped verdict has no independent execution receipt"))
        }
      }
    }
    _ <- if (parts.size == 2 && parts.map(_._2).distinct.size == 2 &&
      parts.forall(_._2 != disposition.originContextIdentity)) Consequence.unit
      else F.invalid("grouped review executors must be independent")
    criteria = input.selectedPlan.effectiveAcceptance.toVector.flatMap(
      GoalPhaseAcceptanceBoundary.applicable(_, input.kind)).map(_.identity).toSet
    result = _merge_grouped_verdicts(parts(0)._1, parts(1)._1, criteria)
    providerRef = ContextReference(_group_reference(binding, "result").identity, "1")
    evidence = ExecutionEvidence((parts.map(_._3) :+ providerRef).distinct, Some(claude.last.worker), None,
      execution = Some(ExecutionObservation(ExecutionPlacement.Delegated, disposition.originContextIdentity,
        claude.last.worker, "native-grouped-claude-review")))
  } yield result.map(value => ContinuationResult(work.handle, request.runId, request.continuationId, request.expectedRevision,
    request.context.snapshot, TypedValue(S.resultCodec.typeIdentity, value), claude.last.reference, Vector.empty, evidence))

  enum Route {
    case Wait, Codex, Native
  }

  def dispatchFailure(conclusion: Conclusion, dailyProperty: Option[String] = None): Outcome =
    WorkflowAiDispatch.configurationPreflight(conclusion, dailyProperty) match {
      case Some(preflight) if preflight.stage == "daily-provider-preparation" => Outcome("configuration-error", _provider_configuration,
        Some(Receipt(None, None, preflight.asJson)))
      case _ if WorkflowAiDispatch.preparationNotDispatched(conclusion) =>
        Outcome("not-dispatched", _preparation_not_dispatched,
          Some(Receipt(None, None, WorkflowAiDispatch.conclusionEvidence(conclusion))))
      case Some(preflight) => Outcome("configuration-error", _provider_configuration,
        Some(Receipt(None, None, preflight.asJson)))
      case None => Outcome("uncertain", "provider-result-unconfirmed",
        Some(Receipt(None, None, WorkflowAiDispatch.conclusionEvidence(conclusion))))
    }

  private def _configuration(outcome: Outcome): Option[WorkflowAiDispatch.ConfigurationPreflight] =
    if (outcome.status != "configuration-error" || outcome.reason != _provider_configuration) None
    else for {
      receipt <- outcome.receipt.filter(r => r.provider.isEmpty && r.model.isEmpty)
      value <- receipt.facts.as[WorkflowAiDispatch.ConfigurationPreflight].toOption
      if value.valid && value.asJson == receipt.facts
    } yield value

  def configurationDiagnostic(binding: Binding, outcome: Option[Outcome]): Option[Conclusion] =
    outcome.flatMap(_configuration).map { value =>
      val property = value.property.fold("")(key => s", property=$key")
      val causes = value.causes.map(c => s"${c.category}/${c.symptom}/${c.code}").mkString(" -> ")
      val reason = if (value.stage == "daily-provider-preparation")
        " OpenAI daily allowance is not configured for the current UTC day. The daily route was not sent."
      else ""
      value.conclusion(
        s"GoalPhase review provider configuration error (stage=${value.stage}$property, attempt=${binding.attempt}, " +
          s"overall dispatch effect=${value.dispatchEffect}): $causes.$reason")
    }

  def timeout(binding: Binding, outcome: Outcome, terminalOnly: Boolean = false): Option[String] =
    Option.when(outcome.status == "timed-out")(outcome.receipt).flatten
      .flatMap(receipt => WorkflowAiDispatch.providerTimeout(receipt.facts, answering(binding, outcome).attempt, binding.continuation,
        terminalOnly || binding.usesPrepaidRouting))

  def configurationStopC(binding: Binding, outcome: Option[Outcome]): Consequence[Unit] =
    configurationDiagnostic(binding, outcome).fold(Consequence.unit)(Consequence.Failure(_))

  private val _daily_reservation = "verified-daily-reservation"
  private val _prepaid_balance = "provider-prepaid-balance"

  def dailyUncertain(issued: Binding, outcome: Outcome): Boolean = _daily_uncertain(answering(issued, outcome), outcome)

  private def _daily_uncertain(binding: Binding, outcome: Outcome): Boolean =
    outcome.status == "uncertain" && outcome.reason == "provider-result-unconfirmed" &&
      (binding.dailyOnly.contains(true) || outcome.receipt.exists { receipt =>
        val fields = receipt.facts.hcursor
        val routes = fields.get[String]("ai.task.route_attempts").toOption
        _generic_receipt(binding, receipt) && (routes match {
          case None => receipt.provider.contains("openai") &&
            fields.get[String]("ai.usage.reservation_basis").contains(_daily_reservation)
          case Some(raw) => io.circe.parser.parse(raw).toOption.exists { json =>
            val route = json.hcursor
            route.get[String]("schema_version").contains("textus-ai.route-attempts.v1") &&
              route.get[String]("request_id").contains(binding.attempt) &&
              route.get[String]("work_identity").contains(binding.continuation) &&
              route.get[Vector[Json]]("attempts").toOption.exists { attempts =>
                val possible = attempts.map(_.hcursor).filter(item => !item.get[String]("disposition").contains("declined") ||
                  item.downField("receipt").focus.exists(!_.isNull))
                possible.size == 1 && possible.head.get[String]("route").contains("openai-daily") &&
                  possible.head.get[String]("disposition").contains("uncertain")
              }
          }
        })
      })

  /** Whether an earlier release sent this review again by itself, or this one does after its route could not be used.
    * A request with an unknown result is no longer sent again automatically. */
  def dailyRetryable(retained: Retained): Boolean = {
    val binding = retained.value.binding
    val outcome = retained.value.outcome
    !binding.usesCoreRouting && retained.grouped.isEmpty && (retained.followup.isEmpty ||
      retained.followup.exists(item => item.value.phase == "result" &&
        item.value.second.contains(skippedFollowup(item.value.first)))) &&
      outcome.exists(o => timeout(binding, o).nonEmpty || (dailyUncertain(binding, o) && !o.answered.exists(_.endsWith(resendPart))) ||
        (o.status == "not-dispatched" && binding.dailyOnly.contains(true)) ||
        _configuration(o).exists(value => value.dispatchEffect == "not-dispatched" || value.stage == "daily-provider-preparation"))
  }

  def route(value: Attempt): Route = value.outcome.map(_.status) match {
    case Some("completed") => Route.Native
    case Some("uncertain") if value.binding.usesCoreRouting => Route.Codex
    case Some("timed-out") if value.binding.profile.flatMap(_.fallbackDecision).exists(_.transport == "codex") => Route.Codex
    case Some("not-dispatched" | "terminated-failure") if value.binding.dailyOnly.contains(true) => Route.Wait
    case Some("not-dispatched" | "terminated-failure" | "caller-execution") => Route.Codex
    case _ => Route.Wait
  }

  def retainedSummary(value: Retained): String = summary(_effective_result_attempt(value))

  def summary(value: Attempt): String = (value.outcome match {
    case None => "Native provider review remains UNKNOWN after its retained intent."
    case Some(outcome) if outcome.status == "uncertain" ||
        (outcome.status == "terminated-failure" && _rejection_stage_of(outcome).nonEmpty) =>
      val stage = _rejection_stage_of(outcome).map(_.wire)
      val detail = stage.flatMap(_ => _rejection_detail(outcome))
      val evidence = stage.toVector.flatMap(_ => outcome.receipt.toVector.flatMap(r => WorkflowRejectedProviderRecord.diagnostics(r.facts)))
      val summary = if (returnedResultRejection(value) ||
          (outcome.status == "terminated-failure" && outcome.receipt.exists(
            _rejected_file_receipt(answering(value.binding, outcome), _))))
        "Native provider returned an unusable review"
        else "Native provider review remains UNKNOWN"
      summary + " (" + outcome.reason + stage.fold("")(", rejection stage=" + _) +
        detail.fold("")(", rejection reason=" + _) + evidence.map(", " + _).mkString + ")."
    case Some(outcome) if outcome.status == "not-dispatched" =>
      val detail = _route_preflight(value.binding, outcome).map(_.detail)
      "Native provider review was not dispatched (" + detail.getOrElse(noSendDetail(outcome)) + ")."
    case Some(outcome) if outcome.status == "timed-out" =>
      "Native provider review declined after timeout (" + timeout(value.binding, outcome).getOrElse(outcome.reason) + ")."
    case Some(outcome) if outcome.status == "caller-execution" =>
      "Native provider selected caller execution (" + outcome.reason +
        outcome.receipt.flatMap(_.facts.hcursor.get[String]("ai.task.api_disposition").toOption)
          .fold("")(status => ", prior API=" + status) + ")."
    case Some(outcome) =>
      val observed = outcome.receipt.filter(_completed_receipt(answering(value.binding, outcome), _, None)).toVector.flatMap { receipt =>
        val cursor = receipt.facts.hcursor
        val allowance = cursor.get[String]("ai.usage.reservation_basis").toOption.map("allowance=" + _)
        val usage = Vector("input", "output", "total").flatMap { kind =>
          cursor.get[String]("ai.usage." + kind + "_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
            .map(amount => kind + " tokens=" + amount)
        }
        receipt.provider.map("provider=" + _).toVector ++ receipt.model.map("model=" + _) ++ allowance ++ usage
      }
      val evidence = outcome.receipt.toVector.flatMap(r => WorkflowRejectedProviderRecord.diagnostics(r.facts))
      val refused = outcome.receipt.toVector.flatMap(r => WorkflowAiDispatch.refusedAnswers(r.facts))
        .map(answer => s"${answer.route} answer refused: ${answer.reason}")
      val stopped = outcome.receipt.filter(_ => Set(_evaluation_failed, _route_preparation_failed)(outcome.reason))
        .flatMap(_.facts.hcursor.get[String]("ai.task.reason").toOption)
      val details = (stopped ++ refused ++ observed ++ evidence).map(", " + _).mkString
      "Native provider review ended (" + outcome.reason + details + ")."
  }) + value.outcome.flatMap(outcome => _local_input_limit(outcome).filterNot(_ == outcome.reason)).fold("")(" " + _ + ".") +
    value.outcome.filterNot(outcome => _answered_statuses(outcome.status)).fold("")(_earlier_summary)

  private val _answered_statuses = Set("completed", "context-request")

  /** What an earlier request of the review gave stays reported when the last one gave no answer. */
  private def _earlier_summary(outcome: Outcome): String = WorkflowAiDispatch.earlierRequests(
    outcome.earlier.toVector.flatten.map(send => send.reason -> send.receipt.map(_.facts)))

  def sourceRevision(input: S.Request, followupSlotsVersion: Option[Int] = None): Option[Long] = {
    val offset = if (followupSlotsVersion.contains(2)) 4L else 2L
    input.sourceRevision.toLongOption.filter(_ > offset).map(_ - offset)
  }

  def retainedVersion(current: InstanceRecord, input: S.Request): Option[Option[Int]] =
    current.history.find(entry => entry.revision.value.toString == input.sourceRevision &&
      Set(resultCause, followupResultCause)(entry.causation.value)).map(entry =>
        Option.when(entry.causation.value == followupResultCause)(2))

  def bindingC(original: InstanceRecord, input: S.Request, order: WorkflowContinuation.WorkOrder[S.Request]):
    Consequence[Binding] = for {
    candidate <- input.candidate.map(Consequence.success).getOrElse(F.invalid("review candidate is missing"))
    checks <- input.checksReceipt.map(Consequence.success).getOrElse(F.invalid("review check receipt is missing"))
    kind <- WorkflowAiThinkingPolicy.WorkKind.readC(input.kind)
    selected = order.requirement.disposition.filter(d => d.placement == ExecutionPlacement.Delegated &&
      d.independence == ExecutionIndependence.Required)
    binding = Binding(input.instanceIdentity, original.revision.value, input.kind, input.stepIdentity,
      ContextReference(input.selectedPlan.identity, input.selectedPlan.revision), input.selectedPlan.phase,
      input.selectedPlan.repository, input.generation, candidate, checks,
      _attempt(input.instanceIdentity, original.revision.value), order.request.continuationId.value,
      order.request.expectedRevision.value.toLong, selected.map(_.originContextIdentity), input.operatingProfile,
      input.review.flatMap(_.intervening),
      Option.when(order.request.expectedRevision.value.toLong == original.revision.value + 5)(2),
      reviewRouting = Some(WorkflowAiThinkingPolicy.nativeReviewRouting(kind,
        input.operatingProfile.flatMap(_.dispatchDecision).flatMap(_.executionClass))))
    _ <- if (_valid_binding(binding) && binding.session == original.identity.value && binding.matches(input))
      Consequence.unit else F.invalid("review attempt crosses its anticipated WorkOrder")
  } yield binding

  def anticipatedC(original: InstanceRecord, followupSlotsVersion: Option[Int] = None): Consequence[InstanceRecord] = for {
    intended <- _append_c(original, intentCause)
    completed <- _append_c(intended, resultCause)
    next <- followupSlotsVersion match {
      case None => Consequence.success(completed)
      case Some(2) => for {
        followup <- _append_c(completed, followupIntentCause)
        result <- _append_c(followup, followupResultCause)
      } yield result
      case _ => F.invalid("unsupported native review follow-up slot version")
    }
  } yield next

  def skipped(reason: String): Outcome = Outcome("not-dispatched", reason)

  private[admission] def coreDispatchFailure(conclusion: org.goldenport.Conclusion, notStarted: Boolean): Outcome = {
    val receipt = Receipt(None, None, _project(WorkflowAiDispatch.conclusionEvidence(conclusion)))
    if (notStarted) Outcome("not-dispatched", "core-review-work-order-refused-before-send", Some(receipt))
    else Outcome("uncertain", "provider-result-unconfirmed", Some(receipt))
  }

  def routePreflight(block: GoalPhaseOperatingProfiles.ProviderBlock): Outcome =
    skipped(block.reason).copy(receipt = Some(Receipt(None, None,
      Json.obj("routePreflightSource" -> Json.fromString(block.configurationSource)))))

  private def _route_preflight(binding: Binding, outcome: Outcome): Option[GoalPhaseOperatingProfiles.ProviderBlock] = for {
    profile <- binding.profile
    if outcome.status == "not-dispatched" && outcome.result.isEmpty
    if Set(GoalPhaseOperatingProfiles.providerPolicyMissing, GoalPhaseOperatingProfiles.providerPolicyExcluded)(outcome.reason)
    receipt <- outcome.receipt
    if receipt.provider.isEmpty && receipt.model.isEmpty &&
      receipt.facts.asObject.exists(_.keys.toSet == Set("routePreflightSource"))
    source <- receipt.facts.hcursor.get[String]("routePreflightSource").toOption
    if (outcome.reason == GoalPhaseOperatingProfiles.providerPolicyMissing && source == "absent") ||
      (outcome.reason == GoalPhaseOperatingProfiles.providerPolicyExcluded &&
        (Set("config", "default", "explicit", "unavailable")(source) ||
          org.goldenport.cncf.config.ComponentParameterProvenance.values.exists(_.token == source)))
  } yield GoalPhaseOperatingProfiles.ProviderBlock(outcome.reason, profile.selection, fatal = false, resolvedSource = Some(source))

  private val _package_oversized = "complete-review-package-too-large"
  private val _package_minimum_bytes = "reviewPackageMinimumBytes"
  private val _package_encoded_bytes = "reviewPackageEncodedBytes"
  private val _package_limit_bytes = "reviewPackageLimitBytes"

  final case class PackageSize(bytes: Long, limit: Int, measured: Boolean)

  def packageOversized(minimumBytes: Long, limitBytes: Int): Outcome =
    _package_size_outcome(minimumBytes, limitBytes, _package_minimum_bytes)

  def measuredPackageOversized(encodedBytes: Long, limitBytes: Int): Outcome =
    _package_size_outcome(encodedBytes, limitBytes, _package_encoded_bytes)

  private def _package_size_outcome(bytes: Long, limit: Int, bytefield: String): Outcome =
    skipped(_package_oversized).copy(receipt = Some(Receipt(None, None, Json.obj(
      bytefield -> Json.fromLong(bytes), _package_limit_bytes -> Json.fromInt(limit)))))

  def packageNonstart(value: Outcome): Boolean =
    value == skipped("complete-review-package-unavailable") || _package_size(value).nonEmpty

  /** The review was not sent because it is larger than the limit of the free route. */
  def packageOversizedOutcome(value: Option[Outcome]): Boolean = value.exists(_package_size(_).nonEmpty)

  def noSendDetail(value: Outcome): String =
    _package_size(value).fold(value.reason) { size =>
      val qualifier = if (size.measured) "" else "at least "
      s"${value.reason}, $qualifier${size.bytes} UTF-8 bytes, limit ${size.limit} bytes"
    }

  private def _package_size(value: Outcome): Option[PackageSize] = for {
    receipt <- value.receipt if value.reason == _package_oversized && value.status == "not-dispatched" &&
      value.result.isEmpty && receipt.provider.isEmpty && receipt.model.isEmpty
    size <- packageSizeFacts(receipt.facts)
  } yield size

  def packageSizeFacts(facts: Json): Option[PackageSize] = for {
    fields <- facts.asObject
    measured = fields.contains(_package_encoded_bytes)
    bytefield = if (measured) _package_encoded_bytes else _package_minimum_bytes
    if fields.keys.toSet == Set(bytefield, _package_limit_bytes)
    bytes <- facts.hcursor.get[Long](bytefield).toOption
    limit <- facts.hcursor.get[Int](_package_limit_bytes).toOption
    if limit > 0 && limit <= WorkflowAiDispatch.reviewMaximumBytes && bytes > limit
  } yield PackageSize(bytes, limit, measured)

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

  def genericObservation(binding: Binding, value: WorkflowAiDispatch.GenericOutcome, requireAcceptance: Boolean,
    expectedCriteria: Option[Vector[String]] = None, packet: Option[String] = None,
    retainedSource: Option[String] = None, retainRejected: (String, Json) => Option[String] = (_, _) => None,
    resolvable: String => Boolean = _ => false): Outcome = {
    val metadata = value.metadata - _rejection_stage - _rejection_reason - GoalPhaseApiReview.publicRejectionReason -
      WorkflowRejectedProviderRecord.referenceKey -
      WorkflowRejectedProviderRecord.unavailableKey - "ai.provider.http.body"
    val facts = Json.obj(metadata.toVector.map { case (key, entry) => key -> Json.fromString(entry) }*)
    val receipt = Some(Receipt(value.metadata.get("ai.execution.provider"), value.model.map(_.wire).orElse(
      value.metadata.get("ai.execution.model")), facts))
    // A route that timed out before another route answered or was refused does not decide the outcome.
    value.disposition match {
      case WorkflowAiDispatch.Disposition.NoUsableAnswer =>
        val reference = WorkflowAiDispatch.refusedAnswers(facts).lastOption.map(last => retainRejected(last.reason, last.answer))
        return Outcome("terminated-failure", _no_usable_answer, receipt.map(r => r.copy(facts = r.facts.mapObject(fields =>
          reference.fold(fields)(WorkflowRejectedProviderRecord.mark(fields, _))))))
      case WorkflowAiDispatch.Disposition.EvaluationFailed => return Outcome("terminated-failure", _evaluation_failed, receipt)
      case WorkflowAiDispatch.Disposition.RoutePreparationFailed => return Outcome("terminated-failure", _route_preparation_failed, receipt)
      case _ => ()
    }
    if (binding.usesPrepaidRouting && !value.disposition.answered && WorkflowAiDispatch.unresolvedApi(value))
      return Outcome("uncertain", "provider-result-unconfirmed", receipt)
    if (!value.disposition.answered &&
        WorkflowAiDispatch.providerTimeout(facts, binding.attempt, binding.continuation,
          terminalOnly = binding.managesProviderOrder).nonEmpty)
      return Outcome("timed-out", "provider-timeout", receipt)
    value.disposition match {
      case WorkflowAiDispatch.Disposition.CallerExecution if value.apiDisposition.contains(WorkflowAiDispatch.ApiDisposition.Uncertain) &&
          dailyUncertain(binding, Outcome("uncertain", "provider-result-unconfirmed", receipt)) =>
        Outcome("uncertain", "provider-result-unconfirmed", receipt)
      case WorkflowAiDispatch.Disposition.CallerExecution if _retained_caller(binding, facts).isEmpty =>
        Outcome("uncertain", "provider-result-unbound", receipt)
      case WorkflowAiDispatch.Disposition.CallerExecution => Outcome("caller-execution", value.reason.map(_.wire).getOrElse("missing reason"), receipt)
      case WorkflowAiDispatch.Disposition.ApiDeclined => Outcome("not-dispatched", "included-allowance-declined", receipt)
      case WorkflowAiDispatch.Disposition.Unavailable if binding.usesPrepaidRouting &&
          WorkflowAiDispatch.prepaidNoSend(value, binding.attempt, binding.continuation) =>
        Outcome("not-dispatched", "included-allowance-declined", receipt)
      case WorkflowAiDispatch.Disposition.Unavailable if binding.verifiedFree &&
          value.metadata.get("ai.task.routing_policy").contains("verified-free-v1") &&
          value.reason.exists(reason => Set("no-verified-candidate", "known-exhausted")(reason.wire)) =>
        Outcome("not-dispatched", value.reason.get.wire, receipt)
      case WorkflowAiDispatch.Disposition.ApiFailed => Outcome("terminated-failure", "provider-terminal-failure", receipt)
      case WorkflowAiDispatch.Disposition.ApiCompleted | WorkflowAiDispatch.Disposition.NeedsAdditionalContext =>
        val rawRecord = WorkflowRejectedProviderRecord.snapshot(value.record)
        _reading(binding, value.record, value.model.map(_.wire), value.metadata, Expected(requireAcceptance, expectedCriteria,
          packet, retainedSource, resolvable), receipt.exists(_completed_receipt(binding, _, None))) match {
          case Reading.Request(request) => request.copy(receipt = receipt)
          case Reading.Incomplete(_) => Outcome("terminated-failure", "review-context-incomplete", receipt)
          case Reading.Verdict(result) => Outcome("completed", "included-provider-result", receipt, Some(result))
          case Reading.Refused(stage @ ResultRejection.TypedConversion, detail) => _rejected_result(receipt, rawRecord, stage, detail,
            (_, raw) => retainRejected(stage.wire, raw))
          case Reading.Refused(stage, detail) => _rejected_result(receipt, rawRecord, stage, detail, retainRejected)
        }
      case _ => Outcome("uncertain", "provider-result-unconfirmed", receipt)
    }
  }

  /** What the issued review expects of an answer. */
  final case class Expected(requireAcceptance: Boolean, criteria: Option[Vector[String]] = None, packet: Option[String] = None,
    retainedSource: Option[String] = None, resolvable: String => Boolean = _ => false)

  private[admission] def coreObservation(binding: Binding,
    response: org.goldenport.cncf.spi.ai.runner.AiRecordResponse, effect: Option[GoalPhaseReviewRouteAdmission.Effect],
    expected: Expected, localContinuation: Boolean = false,
    retainRejected: (String, Json) => Option[String] = (_, _) => None): Outcome = {
    val metadata = response.metadata
    val status = metadata.getOrElse("ai.task.disposition", "")
    val provider = metadata.get("ai.execution.provider")
    val model = response.model
    val active = if (metadata.get("ai.task.contract").exists(_core_large_contracts(binding)))
      metadata.get("ai.task.attempt_id").filter(_ => !binding.usesWorkOrderRouting ||
        metadata.get("ai.task.route").contains("claude-cli")).map("claude-cli" -> _)
    else _core_bounded_attempt(metadata)
    val rejectedFileAnswer = metadata.get("ai.task.contract").contains(GoalPhaseCoreReview.fileWorkOrderCapability) &&
      Set("no-usable-answer", "evaluation-failed")(status)
    val disposition = if (rejectedFileAnswer) "failed"
      else if (status == "needs-additional-context") "needs-evidence" else "completed"
    val effectMatches = effect.exists { value =>
      val facts = value.receipt.hcursor
      value.disposition == disposition && active.contains(value.route -> value.attempt) &&
        facts.get[String]("provider").toOption == provider &&
        facts.get[String]("model").toOption == model &&
        facts.get[String]("provider_request_id").toOption == metadata.get("ai.provider.http.request-id") &&
        (provider match {
          case Some("openai") => Set("openai-daily", "openai-complimentary-monthly")(value.route) ||
            (binding.usesWorkOrderRouting && binding.usesPrepaidRouting && value.route == "openai-prepaid-credit")
          case Some("claude-code") => value.route == "claude-cli"
          case Some("ollama") => value.route == "local-ollama"
          case _ => false
        })
    }
    val ownerFacts = effect.toVector.flatMap(value => Vector(
      "sm.workflow.review_owner_attempt" -> value.attempt, "sm.workflow.review_owner_route" -> value.route,
      "sm.workflow.review_owner_disposition" -> value.disposition))
    val kept = metadata.filterNot((key, _) => key.startsWith("sm.workflow.review_") || key == "ai.provider.http.body" ||
      key == WorkflowRejectedProviderRecord.referenceKey || key == WorkflowRejectedProviderRecord.unavailableKey)
    val continuation = Option.when(localContinuation)("sm.workflow.review_continuation_route" -> "local-ollama").toVector
    val receipt = Receipt(provider, model, Json.obj((kept.toVector ++ ownerFacts ++ continuation).map((key, value) =>
      key -> Json.fromString(value))*))
    if (binding.usesWorkOrderRouting && !_core_wire_receipt(binding, receipt))
      return Outcome("uncertain", "provider-result-unbound")
    def rejected(stage: ResultRejection, detail: Option[String]): Outcome =
      _rejected_result(Some(receipt), WorkflowRejectedProviderRecord.snapshot(response.record), stage, detail, retainRejected,
        terminal = rejectedFileAnswer)
    status match {
      case "no-usable-answer" | "evaluation-failed" if rejectedFileAnswer && effectMatches &&
          _rejected_file_receipt(binding, receipt) =>
        _reading(binding, response.record, model, metadata, expected, attributable = true) match {
          case Reading.Refused(stage, detail) => rejected(stage, detail)
          case _ => Outcome("terminated-failure", "provider-terminal-failure", Some(receipt))
        }
      case "api-completed" | "completed" | "needs-additional-context"
          if effectMatches && _core_receipt(binding, receipt) =>
        _reading(binding, response.record, model, metadata, expected, attributable = true) match {
          case Reading.Verdict(result) if status != "needs-additional-context" =>
            Outcome("completed", "included-provider-result", Some(receipt), Some(result))
          case Reading.Request(outcome) if status == "needs-additional-context" => outcome.copy(receipt = Some(receipt))
          case Reading.Refused(stage, detail) => rejected(stage, detail)
          case _ => Outcome("terminated-failure", "provider-terminal-failure", Some(receipt))
        }
      case "not-started" | "unavailable" | "api-declined" if effect.isEmpty =>
        Outcome("not-dispatched", "core-review-not-started", Some(receipt))
      case "no-usable-answer" | "evaluation-failed" | "route-preparation-failed" | "api-failed"
          if !effect.exists(_.disposition == "uncertain") =>
        Outcome("terminated-failure", "provider-terminal-failure", Some(receipt))
      case "unavailable" | "api-declined" if effect.exists(_.disposition == "failed") =>
        Outcome("terminated-failure", "provider-terminal-failure", Some(receipt))
      case _ => Outcome("uncertain", "provider-result-unconfirmed", Some(receipt))
    }
  }

  private def _core_bounded_attempt(metadata: Map[String, String]): Option[(String, String)] = for {
    routes <- metadata.get("ai.task.route_attempts").flatMap(io.circe.parser.parse(_).toOption)
    active <- routes.hcursor.get[String]("active_attempt_id").toOption
    entries <- routes.hcursor.get[Vector[Json]]("attempts").toOption
    entry <- entries.find(_.hcursor.get[String]("attempt_id").contains(active))
    route <- entry.hcursor.get[String]("route").toOption
  } yield (route, active)

  /** What one answer is. It follows from the answer and the issued review alone. */
  private enum Reading {
    case Request(outcome: Outcome)
    case Incomplete(reason: String)
    case Refused(stage: ResultRejection, detail: Option[String])
    case Verdict(result: S.Result)
  }

  private def _reading(binding: Binding, record: org.goldenport.record.Record, model: Option[String], metadata: Map[String, String],
    expected: Expected, attributable: Boolean): Reading = {
    val rawRecord = WorkflowRejectedProviderRecord.snapshot(record)
    val supplied = for {
      text <- expected.packet if attributable
      json <- rawRecord
    } yield (text, json)
    def _request_ = supplied.flatMap { (text, json) =>
      val requested = Outcome("context-request", "review-evidence-requested")
      GoalPhaseApiReview.reviewMissingEvidence(text, json, binding.continuation, binding.candidate.tree, binding.checksReceipt)
        .map(value => requested.copy(missingEvidence = Some(value)))
        .orElse(GoalPhaseApiReview.reviewMissingSource(text, json, binding.continuation, binding.candidate.tree, binding.checksReceipt)
          .map(value => requested.copy(missingSource = Some(value))))
        .orElse(GoalPhaseApiReview.reviewMissingItems(text, json, binding.continuation, binding.candidate.tree, binding.checksReceipt,
          expected.resolvable).map(value => requested.copy(missingItems = Some(value))))
    }
    def _verdict_ : Reading = {
      val public = GoalPhaseApiReview.providerResult(binding.attempt, binding.continuation, record, model, metadata,
        requireAcceptance = expected.requireAcceptance && !expected.criteria.exists(_.isEmpty), includedOnly = true)
      val selected = expected.packet.filter(value => io.circe.parser.parse(value).toOption.exists(GoalPhaseApiReview.selectedPackage))
      if (public.status == "COMPLETED" && selected.isEmpty && expected.packet.exists(value => GoalPhaseNativeReviewPackage.hasSourceGaps(value) &&
        !expected.retainedSource.exists(GoalPhaseNativeReviewPackage.sourceGapsClosed(value, _))))
        Reading.Incomplete("review-source-gaps")
      else if (public.status == "COMPLETED") _public_result(public) match {
        case Some(result) if selected.exists(!_decided(_, expected.retainedSource, result)) => Reading.Incomplete("review-condition-undecided")
        case Some(result) => _answer_rejection(result, expected.criteria, _unreported(expected.packet))
          .orElse(_inadmissible(expected.packet, result)) match {
            case None => Reading.Verdict(result)
            case reason => Reading.Refused(ResultRejection.CanonicalResult, reason.map(_.wire))
          }
        case None => Reading.Refused(ResultRejection.TypedConversion, _conversion_rejection(public).map(_.wire))
      }
      else if (public.status == "CONTEXT_INCOMPLETE" && public.result.isEmpty && attributable) Reading.Incomplete("review-context-incomplete")
      else Reading.Refused(ResultRejection.PublicResult, _public_rejection(public))
    }
    // The caller can return an unusable request once with the reason. It is no verdict and no second round of evidence.
    _request_.map(Reading.Request(_)).getOrElse(
      if (supplied.exists(GoalPhaseApiReview.unusableRequest(_, _))) Reading.Incomplete("unusable-evidence-request") else _verdict_)
  }

  /** Judges an answer of any route by the rules that later admit it. After the last round, a further request for
    * evidence cannot be answered. */
  def judge(binding: Binding, expected: Expected, lastRound: Boolean = false): WorkflowAiDispatch.Judge = record => {
    import WorkflowAiDispatch.Judgement
    _reading(binding, record, None, Map.empty, expected, attributable = true) match {
      case Reading.Verdict(_) => Judgement.Accepted
      case Reading.Request(_) if !lastRound => Judgement.NeedsContext
      case Reading.Request(_) => Judgement.Rejected("review-evidence-round-exhausted")
      case Reading.Incomplete(reason) => Judgement.Rejected(reason)
      case Reading.Refused(stage, detail) => Judgement.Rejected(detail.getOrElse(stage.wire))
    }
  }

  /** Selected evidence supports a verdict only on the conditions that it decides. A finding needs no complete
    * evidence, so a repair verdict may leave a condition open. */
  private def _decided(packet: String, retained: Option[String], result: S.Result): Boolean =
    (result.outcome != "accept" || GoalPhaseNativeReviewPackage.groupResultsSupplied(packet, retained)) &&
      GoalPhaseNativeReviewPackage.undecidedConditions(packet, retained).exists(open => open.isEmpty || (result.outcome != "accept" &&
        !result.acceptance.exists(_.conditions.exists(c => c.status == "satisfied" && open.contains(c.identity)))))

  private def _public_rejection(value: V.GoalPhaseApiReviewResult): Option[String] =
    value.metadata.flatMap(_.getString(GoalPhaseApiReview.publicRejectionReason))
      .filter(wire => GoalPhaseApiReview.PublicRejection.values.exists(_.wire == wire))

  private def _rejected_result(receipt: Option[Receipt], raw: Option[Json], stage: ResultRejection,
    detail: Option[String], retain: (String, Json) => Option[String], terminal: Boolean = false): Outcome = {
    val reference = raw.flatMap(value => retain(detail.getOrElse(stage.wire), value))
    val observed = receipt.map(r => r.copy(facts = r.facts.mapObject { fields =>
      val staged = fields.add(_rejection_stage, Json.fromString(stage.wire))
      val explained = detail.fold(staged)(reason => staged.add(_rejection_reason, Json.fromString(reason)))
      if (raw.isDefined) WorkflowRejectedProviderRecord.mark(explained, reference) else explained
    }))
    Outcome(if (terminal) "terminated-failure" else "uncertain", _result_not_admitted, observed)
  }

  private def _conversion_rejection(value: V.GoalPhaseApiReviewResult): Option[ConversionRejection] = value.result.flatMap { result =>
    Vector[(ConversionRejection, () => Consequence[Any])](
      ConversionRejection.ReviewObservations -> (() => GoalPhaseFindingRecording.internalObservationsC(result.reviewObservations)),
      ConversionRejection.FixAssessment -> (() => GoalPhaseFixAssessment.internalReportC(result.fixAssessment)),
      ConversionRejection.IssueReport -> (() => GoalPhaseFixIssues.internalReportC(result.issueReport)),
      ConversionRejection.PlanRevision -> (() => GoalPhasePlanRevision.fromPublicProposalC(result.planRevision)),
      ConversionRejection.DependencyProposal -> (() => GoalPhaseDependencyScope.fromPublicProposalC(result.dependencyProposal)),
      ConversionRejection.CompletionConditions -> (() =>
        GoalPhaseNativeReviewCompletion.fromPublicConditionsC(result.completionConditions)),
      ConversionRejection.FindingSources -> (() => GoalPhasePurposeRepair.internalSourcesC(result.repairFindingSources)),
      ConversionRejection.DependencyValidation -> (() => GoalPhaseDependencyValidation.fromPublicC(result.dependencyValidation)),
      ConversionRejection.DiagnosticRepair -> (() => IncrementalSbtDiagnosisRepair.fromPublicC(result.diagnosticRepair)),
      ConversionRejection.ContextAssessment -> (() => GoalPhaseWorkClassification.assessmentFromPublicC(result.contextAssessment)),
      ConversionRejection.ReviewFollowup -> (() => value.providerRecord.fold[Consequence[Any]](Consequence.unit)(
        GoalPhaseReviewFollowup.fromResultC)),
      ConversionRejection.AdvisorySelection -> (() => value.providerRecord.fold[Consequence[Any]](Consequence.unit)(
        record => GoalPhaseNativeWork.AdvisorySelection.fromResultC(record, Some(result.findings.size)))))
      .collectFirst { case (reason, convert) if convert().toOption.isEmpty => reason }
  }

  private def _public_result(value: V.GoalPhaseApiReviewResult): Option[S.Result] =
    value.result.flatMap { result =>
      (for {
        followup <- value.providerRecord.fold(Consequence.success(Option.empty[GoalPhaseReviewFollowup.Request]))(
          GoalPhaseReviewFollowup.fromResultC)
        advisory <- value.providerRecord.fold(Consequence.success(Option.empty[GoalPhaseNativeWork.AdvisorySelection]))(
          record => GoalPhaseNativeWork.AdvisorySelection.fromResultC(record, Some(result.findings.size)))
        converted <- NativeWorkflowResultInput.goalReviewResultC(result, followup)
      } yield converted.copy(advisorySelection = advisory)).toOption
    }

  /** Decode the structured object of a terminated Claude invocation using the
    * same public and canonical review rules as the included provider route.
    * This is only semantic validation: it neither proves a process launch nor
    * authorizes admission. The caller must bind the result to its immutable
    * execution claim and candidate before using it. */
  private[admission] def claudeReviewResult(record: Json, attempt: String, continuation: String,
    criteria: Vector[String], kind: Option[String] = None): Either[String, S.Result] = {
    if (!record.isObject || criteria == null) Left("invalid-structured-review")
    // Record conversion may drop an explicitly null optional field.
    else if (record.asObject.exists(_.toVector.exists { case (key, value) =>
        org.goldenport.cncf.context.RuntimeContext.PropertyNameContext.default.normalizeInputName(key) ==
          "advisorySelection" && value.isNull
      })) Left(ConversionRejection.AdvisorySelection.wire)
    else scala.util.Try {
      val public = GoalPhaseApiReview.providerResult(attempt, continuation,
        GoalPhaseNativeMetadata.record(record), None, Map.empty,
        requireAcceptance = criteria.nonEmpty, includedOnly = true)
      if (public.status != "COMPLETED") Left("public-result")
      else _public_result(public) match {
        case None => Left(_conversion_rejection(public).fold("typed-conversion")(_.wire))
        case Some(value) => _answer_rejection(value, Some(criteria), unreported = criteria.isEmpty).orElse(
          Option.when(kind.contains("ReviewPhase") && value.repairFindingSources.nonEmpty)(CanonicalRejection.PhaseSources)) match {
          case Some(reason) => Left(reason.wire)
          case None => Right(value)
        }
      }
    }.getOrElse(Left("invalid-structured-review"))
  }

  private[admission] def checkCaptureSlice(capture: org.goldenport.cncf.processexecution.ProcessExecutionCapture,
    first: Int, last: Int): Option[String] = {
    if (capture == null || capture.truncated || first < 1 || last < first) None
    else {
      val text = WorkflowSbtCapture.text(capture)
      val lines = text.value.split("\n", -1).toVector
      Option.when(text.textStatus == "complete" && text.trailingUndecodedBytes == 0 && last <= lines.size) {
        lines.slice(first - 1, last).mkString("\n") + (if (last < lines.size) "\n" else "")
      }.filter(_.nonEmpty)
    }
  }

  /** Prepare a single bounded check-capture follow-up without dispatching it.
    * The supplied request and complete process capture remain owned by the
    * original issued review and its checks receipt. */
  private[admission] def prepareCheckFollowup(binding: Binding, input: S.Request, outcome: Outcome,
    workResource: String, packet: String, prior: Vector[CheckEvidenceRequest], routeLimit: Int,
    core: Option[ActionCall.Core] = None): Either[String, String] = {
    val request = Option(outcome).flatMap(_.missingEvidence)
    val bound = for {
      req <- request
      context <- Option(input).flatMap(_.review)
      receipt <- Option(outcome).flatMap(_.receipt)
      if binding != null && binding.matches(input) && outcome.status == "context-request" &&
        _valid_outcome(binding, outcome) && _completed_receipt(answering(binding, outcome), receipt, Some(workResource))
      result = Json.obj("outcome" -> Json.fromString("insufficient-context"),
        "summary" -> Json.fromString("Retained check evidence request"), "findings" -> Json.arr(),
        "missingEvidence" -> req.asJson)
      if GoalPhaseApiReview.reviewMissingEvidence(packet, result, binding.continuation,
        binding.candidate.tree, binding.checksReceipt).contains(req)
      original <- io.circe.parser.parse(packet).toOption
      if original.hcursor.downField("candidate").get[String]("head").toOption.contains(binding.candidate.head) &&
        GoalPhaseApiReview.packageDiffMatches(original, context.diff) &&
        original.hcursor.downField("review").get[Vector[String]]("changedPaths").toOption.contains(context.changedPaths)
      expectedCriteria = input.selectedPlan.effectiveAcceptance.toVector.flatMap(
        GoalPhaseAcceptanceBoundary.applicable(_, input.kind)).map(_.identity)
      if GoalPhaseApiReview.coverageCriteria(packet).contains(expectedCriteria)
      facts <- NativeWorkflowOperationOutput.goalReviewCheckFacts(context.checks)
      if original.hcursor.downField("review").downField("checks").focus.contains(facts)
      subject = WorkflowValidationOutput.Subject(binding.session, binding.candidate.tree,
        Some(binding.candidate.head), WorkflowValidationOutput.Scope.IssuedWork)
      selectedCapture <- WorkflowValidationOutput.selectC(subject, context.checks,
        WorkflowValidationOutput.Selector(req.checkIdentity)).toOption
      if prior != null && prior.forall(_ != null) && !prior.exists(p => p.checksReceipt == req.checksReceipt &&
        p.checkIdentity == req.checkIdentity && p.stream == req.stream &&
        p.firstLine <= req.lastLine && req.firstLine <= p.lastLine)
      selected <- selectedCapture match {
        case WorkflowValidationOutput.Selected.Managed(ref) =>
          core.flatMap(execution => WorkflowSbtCompletion.excerptC(execution, ref, ReviewCheckEvidence.Range(
            req.checkIdentity, req.stream, req.firstLine, req.lastLine, Some(req.checksReceipt))).toOption.flatten)
        case WorkflowValidationOutput.Selected.Inline(observation) =>
          val capture = if (req.stream == "stdout") observation.stdout else observation.stderr
          checkCaptureSlice(capture, req.firstLine, req.lastLine)
        case _ => None
      }
    } yield (req, selected)
    bound match {
      case None => Left("check-evidence-unavailable-or-crossed")
      case Some((req, selected)) =>
        val encoded = Json.obj("schema" -> Json.fromString("sm-workflow.review-check-followup.v1"),
          "request" -> req.asJson,
          "evidence" -> Json.obj("checksReceipt" -> Json.fromString(req.checksReceipt),
            "checkIdentity" -> Json.fromString(req.checkIdentity), "stream" -> Json.fromString(req.stream),
            "firstLine" -> Json.fromInt(req.firstLine), "lastLine" -> Json.fromInt(req.lastLine),
            "text" -> Json.fromString(selected))).noSpaces
        val limit = math.min(routeLimit, WorkflowAiDispatch.reviewMaximumBytes)
        if (limit <= 0 || encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > limit)
          Left("encoded-limit-exceeded") else Right(encoded)
    }
  }

  private[admission] final case class FollowupSend(material: String, prompt: String)

  private[admission] def measuredFollowup(first: Outcome, material: Either[String, String],
    originalPrompt: String, limit: Int, retainedByProvider: Boolean,
    ceiling: Int = WorkflowAiDispatch.reviewMaximumBytes): Either[String, FollowupSend] =
    followupPrompt(first, material, originalPrompt, limit, retainedByProvider, ceiling)
      .flatMap(prompt => material.map(FollowupSend(_, prompt)))

  /** Answer one request for entries of the manifest from the evidence that this review already collected. */
  private[admission] def prepareItemsFollowup(binding: Binding, input: S.Request, outcome: Outcome, workResource: String,
    packet: String, prepared: Option[ReviewEvidenceSelection.Prepared], originalPrompt: String, limit: Int,
    retainedByProvider: Boolean, ceiling: Int = WorkflowAiDispatch.reviewMaximumBytes): Either[String, FollowupSend] = (for {
    request <- Option(outcome).flatMap(_.missingItems)
    context <- Option(input).flatMap(_.review)
    receipt <- outcome.receipt
    if binding != null && binding.matches(input) && _valid_outcome(binding, outcome) && _completed_receipt(answering(binding, outcome), receipt, Some(workResource))
    original <- io.circe.parser.parse(packet).toOption
    if original.hcursor.get[String]("workResource").toOption.contains(workResource) &&
      original.hcursor.downField("candidate").get[String]("head").toOption.contains(binding.candidate.head) &&
      GoalPhaseApiReview.packageDiffMatches(original, context.diff)
    envelope = Json.obj("outcome" -> Json.fromString("insufficient-context"),
      "summary" -> Json.fromString("Retained evidence request"), "findings" -> Json.arr(), "missingEvidence" -> request.asJson)
    material <- prepared
    if GoalPhaseApiReview.reviewMissingItems(packet, envelope, binding.continuation, binding.candidate.tree,
      binding.checksReceipt, GoalPhaseBoundedContext.resolvable(material.request, _)).contains(request)
    if original.hcursor.downField("evidence").focus.exists(value => io.circe.parser.parse(material.first.text).toOption.contains(value)) &&
      material.first.candidate.revision == binding.candidate.tree
  } yield (request, material)).toRight("source-evidence-unavailable-or-crossed").flatMap { (request, material) =>
    measuredItemsFollowup(outcome, request, material, originalPrompt, limit, retainedByProvider, ceiling)
  }

  private[admission] def measuredItemsFollowup(outcome: Outcome, request: EvidenceItemsRequest,
    material: ReviewEvidenceSelection.Prepared, originalPrompt: String, limit: Int,
    retainedByProvider: Boolean, ceiling: Int = WorkflowAiDispatch.reviewMaximumBytes): Either[String, FollowupSend] =
    GoalPhaseBoundedContext.fitReviewFollowup(material.first, material.request, request.evidence, request.criterion) { (followup, omitted) =>
      val encoded = io.circe.parser.parse(followup.encoded).left.map(_ => "source-unavailable").map { evidence =>
        val supplied = if (omitted.isEmpty) evidence else evidence.mapObject(_.add("notSuppliedBecauseTooLarge", omitted.asJson))
        Json.obj("schema" -> Json.fromString(GoalPhaseApiReview.evidenceFollowupSchema),
          "request" -> request.copy(evidence = followup.ids).asJson, "evidence" -> supplied).noSpaces
      }
      measuredFollowup(outcome, encoded, originalPrompt, limit, retainedByProvider, ceiling)
    }

  /** Resolve source only from the immutable tree named by this issued review. */
  private[admission] def prepareSourceFollowupC(core: ActionCall.Core, binding: Binding, input: S.Request,
    outcome: Outcome, workResource: String, packet: String, routeLimit: Int,
    referencedPaths: Option[Set[String]] = None): Consequence[Either[String, String]] = {
    val bound = for {
      req <- Option(outcome).flatMap(_.missingSource)
      if referencedPaths.forall(_.contains(req.path))
      context <- Option(input).flatMap(_.review)
      receipt <- outcome.receipt
      if binding != null && binding.matches(input) && _valid_outcome(binding, outcome) &&
        _completed_receipt(answering(binding, outcome), receipt, Some(workResource))
      result = Json.obj("outcome" -> Json.fromString("insufficient-context"),
        "summary" -> Json.fromString("Retained source evidence request"), "findings" -> Json.arr(),
        "missingEvidence" -> req.asJson)
      if GoalPhaseApiReview.reviewMissingSource(packet, result, binding.continuation,
        binding.candidate.tree, binding.checksReceipt).contains(req)
      original <- io.circe.parser.parse(packet).toOption
      if original.hcursor.get[String]("workResource").toOption.contains(workResource) &&
        original.hcursor.downField("candidate").get[String]("head").toOption.contains(binding.candidate.head) &&
        original.hcursor.downField("review").get[String]("diff").toOption.contains(context.diff) &&
        original.hcursor.downField("review").get[Vector[String]]("changedPaths").toOption.contains(context.changedPaths)
      expectedCriteria = input.selectedPlan.effectiveAcceptance.toVector.flatMap(
        GoalPhaseAcceptanceBoundary.applicable(_, input.kind)).map(_.identity)
      if GoalPhaseApiReview.coverageCriteria(packet).contains(expectedCriteria)
      facts <- NativeWorkflowOperationOutput.goalReviewCheckFacts(context.checks)
      if original.hcursor.downField("review").downField("checks").focus.contains(facts)
      paths <- original.hcursor.downField("coverage").downField("groups").downArray.get[Vector[String]]("paths").toOption
      files <- original.hcursor.get[Vector[Json]]("files").toOption
      prior <- files.foldLeft(Option(Vector.empty[GoalPhaseBoundedContext.EvidenceRange])) { (found, file) => for {
        acc <- found
        name <- file.hcursor.get[String]("name").toOption
        content <- file.hcursor.get[String]("content").toOption
        path = name.stripSuffix(" [deleted from candidate]")
        if paths.contains(path)
        selected = GoalPhaseNativeReviewPackage.selectedRanges(content)
        if selected.forall(_.forall(_.path == path))
      } yield acc ++ selected.getOrElse(Vector(GoalPhaseBoundedContext.EvidenceRange(path, 1, Int.MaxValue))) }
    } yield (req, paths, if (referencedPaths.isDefined) Vector.empty else prior)
    bound match {
      case None => Consequence.success(Left("source-evidence-unavailable-or-crossed"))
      case Some((req, paths, prior)) =>
        val bindingContext = GoalPhaseBoundedContext.FollowupBinding(binding.continuation, binding.candidate.tree,
          req.criterion, paths, packet, prior)
        val request = GoalPhaseBoundedContext.FollowupRequest(binding.continuation, binding.candidate.tree,
          req.criterion, 1, Vector(GoalPhaseBoundedContext.EvidenceRange(req.path, req.firstLine, req.lastLine)))
        GoalPhaseNativeReviewPackage.resolveFollowupC(core, bindingContext, request, routeLimit, includePrior = false).map(_.flatMap { selected =>
          val evidence = io.circe.parser.parse(selected.encoded).toOption
          val actualBlob = evidence.flatMap(_.hcursor.downField("ranges").downArray.get[String]("blob").toOption)
          if (!actualBlob.exists(blob => req.blob.isEmpty || req.blob == blob)) Left("source-identity-mismatch")
          else {
            val encoded = Json.obj("schema" -> Json.fromString("sm-workflow.review-source-followup.v1"),
              "request" -> req.asJson, "evidence" -> evidence.get).noSpaces
            if (encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > math.min(routeLimit, WorkflowAiDispatch.reviewMaximumBytes))
              Left("encoded-limit-exceeded") else Right(encoded)
          }
        })
    }
  }

  def observation(binding: Binding, resource: String,
    observed: Consequence[V.GoalPhaseApiReviewResult], expectedCriteria: Option[Vector[String]] = None,
    rawRecord: Option[Json] = None, retainRejected: (String, Json) => Option[String] = (_, _) => None,
    packet: Option[String] = None): Outcome = observed match {
    case Consequence.Success(value) if value.attemptIdentity == binding.attempt && value.continuationId == binding.continuation =>
      val projected = value.metadata.flatMap(_.toJsonStringC.toOption).flatMap(io.circe.parser.parse(_).toOption)
        .map(_project).getOrElse(Json.obj())
      val receipt = Option.when(projected != Json.obj() || value.provider.nonEmpty || value.model.nonEmpty)(
        Receipt(value.provider.filter(_identifier), value.model.filter(_identifier), projected))
      value.status match {
        case "COMPLETED" if receipt.exists(_completed_receipt(binding, _, Some(resource))) =>
          _public_result(value) match {
            case Some(result) if packet.exists(text => io.circe.parser.parse(text).toOption.exists(GoalPhaseApiReview.selectedPackage) &&
              !_decided(text, None, result)) => Outcome("terminated-failure", "review-context-incomplete", receipt)
            case Some(result) => _answer_rejection(result, expectedCriteria, _unreported(packet)).orElse(_inadmissible(packet, result)) match {
              case None => Outcome("completed", "included-provider-result", receipt, Some(result))
              case detail => _rejected_result(receipt, rawRecord, ResultRejection.CanonicalResult, detail.map(_.wire), retainRejected)
            }
            case None => _rejected_result(receipt, rawRecord, ResultRejection.TypedConversion, _conversion_rejection(value).map(_.wire),
              (_, raw) => retainRejected(ResultRejection.TypedConversion.wire, raw))
          }
        case "COMPLETED" => Outcome("uncertain", "provider-result-unbound", receipt)
        case "CONTEXT_INCOMPLETE" if value.result.isEmpty && receipt.exists(_completed_receipt(binding, _, Some(resource))) =>
          Outcome("terminated-failure", "review-context-incomplete", receipt)
        case "CONTEXT_INCOMPLETE" => Outcome("uncertain", "provider-result-unbound", receipt)
        case "DECLINED" => Outcome("not-dispatched", projected.hcursor.get[String]("ai.usage.allowance_refusal").toOption
          .getOrElse("included-allowance-declined"), receipt)
        case "BLOCKED" => Outcome("not-dispatched", "provider-budget-blocked", receipt)
        case "UNAVAILABLE" => Outcome("not-dispatched", "bounded-runner-unavailable", receipt)
        case "FAILED" if rawRecord.nonEmpty && _public_rejection(value).nonEmpty =>
          _rejected_result(receipt, rawRecord, ResultRejection.PublicResult, _public_rejection(value), retainRejected)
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
    round = retained.outcomeFollowup(outcome)
    receiptBinding = round.fold(answering(binding, outcome))(item => binding.copy(attempt = item.value.requestId))
    _ <- if (WorkflowEvidenceSplit.admits(retained.value.evidence, outcome.result.map(_.outcome))) Consequence.unit
      else F.invalid("the verdict needs an accepting result of every group")
    receipt <- outcome.receipt.filter(_completed_receipt(receiptBinding, _, Some(resource))).map(Consequence.success)
      .getOrElse(F.invalid("native review has no bound included provider receipt"))
    executor <- reviewExecutor(receiptBinding, receipt).map(Consequence.success)
      .getOrElse(F.invalid("native review has no provider execution identity"))
    result <- outcome.result.map(Consequence.success).getOrElse(F.invalid("native review has no business result"))
    requiredCriteria = input.selectedPlan.effectiveAcceptance.toVector.flatMap(
      GoalPhaseAcceptanceBoundary.applicable(_, input.kind)).map(_.identity).toSet
    _ <- retained.grouped.fold(Consequence.unit) { grouped =>
      reconcileGrouped(grouped.value, resource, requiredCriteria).fold(F.invalid, checked =>
        if (checked == result && grouped.value.binding == binding && grouped.record == retained.record) Consequence.unit
        else F.invalid("grouped review result differs from its retained pair"))
    }
    _ <- if (round.isEmpty || result.acceptance.exists(report => report.conditions.map(_.identity).toSet == requiredCriteria) ||
      (requiredCriteria.isEmpty && result.acceptance.isEmpty)) Consequence.unit
      else F.invalid("follow-up verdict does not cover every applicable criterion")
    request = order.request
    // A released review keeps the API assignment of its unstarted attempt.
    assigned = if (retainedReference.exists(GoalPhaseSuspendedReviewRoute.ownsReference))
      GoalPhaseSuspendedReviewRoute.scope(resource, binding, input).binding.profile
      else input.operatingProfile
    _ <- if (binding.matches(input) && assigned == binding.profile &&
        work.handle.instanceIdentity.value == binding.session && request.runId.value == binding.session &&
        request.continuationId.value == binding.continuation && request.expectedRevision.value == binding.revision.toString &&
        request.evidence.requiredEvidence.isEmpty && request.completion.requiredFacts.isEmpty) Consequence.unit
      else F.invalid("native review resource crosses its WorkOrder or adds unattested facts")
    firstReference = ContextReference(_reference(binding.session, binding.sourceRevision, "result").identity, "1")
    reference = retainedReference.getOrElse(retained.grouped.fold(round.fold(firstReference)(_ =>
      ContextReference(_reference(binding.session, binding.sourceRevision, "followup-result").identity, "1")))(_ =>
      ContextReference(_group_reference(binding, "result").identity, "1")))
    groupReferences = retained.grouped.toVector.flatMap(_ => Vector("first-result", "result").map(phase =>
      ContextReference(_group_reference(binding, phase).identity, "1")))
    (worker, role) = executor
    evidence = ExecutionEvidence((if (retained.grouped.nonEmpty) groupReferences else Vector(firstReference, reference)).distinct, Some(worker), receipt.model, execution = Some(
      ExecutionObservation(ExecutionPlacement.Delegated, disposition.originContextIdentity, worker, role)))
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
    complete <- if (!result.value.binding.followupSlotsVersion.contains(2) || result.value.outcome.isEmpty ||
        result.value.outcome.exists(_.status == "configuration-error"))
      Consequence.success(result)
    else retainedFollowupC(storage, current, result, core).map { followup =>
      followup match {
        case Some(retained) if retained.value.phase == "result" =>
          val second = retained.value.second.get
          val effective = if (retained.value.first.status != "context-request" &&
              second.status == "not-dispatched" && second.reason == "followup-not-required") result.value.outcome
            else if (retained.value.first.status == "context-request") Some(second)
            else None
          Retained(retained.record, result.value.copy(outcome = effective), Some(retained))
        case Some(retained) => Retained(retained.record, result.value.copy(outcome = None), Some(retained))
        case None if unissuedFollowupResult(result).nonEmpty => result
        case None => result.copy(value = result.value.copy(outcome = None))
      }
    }
  } yield complete

  final case class RetainedFollowup(record: InstanceRecord, value: FollowupCheckpoint)

  private[admission] def unissuedFollowupResult(value: Retained): Option[Outcome] =
    Option.when(value.grouped.isEmpty && value.followup.isEmpty && value.value.binding.followupSlotsVersion.contains(2))(
      value.value.outcome).flatten.flatMap { first =>
      if (first.status == "timed-out") Some(skippedFollowup(first))
      else if (!value.value.binding.usesWorkOrderRouting || first.status == "configuration-error") None
      else if (first.status == "context-request") Some(skipped("followup-evidence-unavailable"))
      else Some(skippedFollowup(first))
    }

  /** Store exactly one adjacent follow-up slot. The initial result must
    * already be retained; a result must match the separately retained intent. */
  private[admission] def saveFollowupC(session: F.Session, configuration: Configuration, core: ActionCall.Core,
    first: Retained, previous: InstanceRecord, value: FollowupCheckpoint): Consequence[InstanceRecord] = for {
    _ <- followupCodec.decode(followupCodec.encode(value)).fold(F.invalid, _ => Consequence.unit)
    _ <- if (first != null && first.value.binding == value.binding && first.value.outcome.contains(value.first) &&
      first.record.identity.value == value.binding.session && first.record.revision.value == value.binding.sourceRevision + 2 &&
      first.record.causation.value == resultCause && previous.identity.value == value.binding.session)
      Consequence.unit else F.invalid("follow-up checkpoint crosses the original retained review result")
    initialAdapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    firstSaved <- initialAdapter.loadRetainedC(_reference(value.binding.session, value.binding.sourceRevision, "result"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("original review result is not retained")))
    firstValue <- codec.decode(codec.encode(firstSaved.receipt.payload.value)).fold(F.invalid, Consequence.success)
    _ <- if (firstSaved.receipt.next == first.record && firstValue == first.value) Consequence.unit
      else F.invalid("original review result does not match its retained checkpoint")
    kind = value.phase
    cause = if (kind == "intent") followupIntentCause else followupResultCause
    _ <- if ((kind == "intent" && previous == first.record) || (kind == "result" &&
      previous.revision.value == first.record.revision.value + 1 && previous.causation.value == followupIntentCause))
      Consequence.unit else F.invalid("follow-up checkpoint is not the exact adjacent slot")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, followupCodec)
    _ <- if (kind == "intent") Consequence.unit else for {
      retained <- adapter.loadRetainedC(_reference(value.binding.session, value.binding.sourceRevision, "followup-intent"))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("follow-up intent is not retained")))
      intent <- followupCodec.decode(followupCodec.encode(retained.receipt.payload.value)).fold(F.invalid, Consequence.success)
      _ <- if (retained.receipt.next == previous && intent.phase == "intent" &&
        intent.binding == value.binding && intent.first == value.first && intent.requestId == value.requestId)
        Consequence.unit else F.invalid("follow-up result crosses its retained intent")
    } yield ()
    entry <- _entry_c(previous, cause)
    expected <- previous.appendC(previous.revision, entry)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration,
      _reference(value.binding.session, value.binding.sourceRevision, "followup-" + kind), previous, previous.revision,
      entry, TypedValue(followupCodec.typeIdentity, value)), pure)(using core.executionContext)
    _ <- if (saved.receipt.current == previous && saved.receipt.next == expected && saved.receipt.payload.value == value)
      Consequence.unit else F.invalid("follow-up checkpoint receipt differs from its adjacent transition")
  } yield saved.receipt.next

  /** Read back the original intent before any result. An intent with no
    * adjacent result remains explicitly pending and is never a fresh grant. */
  private[admission] def retainedFollowupC(storage: WorkflowComponentStorage, current: InstanceRecord,
    first: Retained, core: ActionCall.Core): Consequence[Option[RetainedFollowup]] = for {
    initialAdapter <- storage.bindMechanicalC(F.advanceOperation, codec)
    firstSaved <- initialAdapter.loadRetainedC(_reference(first.value.binding.session, first.value.binding.sourceRevision, "result"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("original review result is not retained")))
    firstValue <- codec.decode(codec.encode(firstSaved.receipt.payload.value)).fold(F.invalid, Consequence.success)
    _ <- if (firstSaved.receipt.next == first.record && firstValue == first.value) Consequence.unit
      else F.invalid("original review result does not match its retained checkpoint")
    adapter <- storage.bindMechanicalC(F.advanceOperation, followupCodec)
    found <- adapter.loadRetainedC(_reference(first.value.binding.session, first.value.binding.sourceRevision, "followup-intent"))(using core.executionContext)
    result <- found match {
      case None => GoalPhaseNativeHistory.nextC(current, first.record).flatMap { next =>
        if (next.isEmpty || (first.value.outcome.exists(_.status == "timed-out") &&
            next.exists(_.causation.value == intentCause))) Consequence.success(None)
        else F.invalid("review history crossed an absent follow-up intent")
      }
      case Some(saved) => for {
        intent <- followupCodec.decode(followupCodec.encode(saved.receipt.payload.value)).fold(F.invalid, Consequence.success)
        _ <- if (intent.phase == "intent" && intent.binding == first.value.binding && first.value.outcome.contains(intent.first))
          Consequence.unit else F.invalid("follow-up intent crosses the first review result")
        intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, first.record, saved.receipt.next, followupIntentCause)
        following <- GoalPhaseNativeHistory.nextC(current, intended)
        finished <- adapter.loadRetainedC(_reference(intent.binding.session, intent.binding.sourceRevision, "followup-result"))(using core.executionContext)
        value <- finished match {
          case None if following.isEmpty => Consequence.success(Some(RetainedFollowup(intended, intent)))
          case None => F.invalid("review history crossed an unfinished follow-up intent")
          case Some(record) => for {
            resolved <- followupCodec.decode(followupCodec.encode(record.receipt.payload.value)).fold(F.invalid, Consequence.success)
            _ <- if (resolved.phase == "result" && resolved.binding == intent.binding && resolved.first == intent.first &&
              resolved.requestId == intent.requestId) Consequence.unit else F.invalid("follow-up result crosses its intent")
            actual <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, record.receipt.next, followupResultCause)
          } yield Some(RetainedFollowup(actual, resolved))
        }
      } yield value
    }
  } yield result

  def publiclyReadableC(storage: WorkflowComponentStorage, current: InstanceRecord,
    work: WorkflowInteraction[S.Request, Nothing], core: ActionCall.Core): Consequence[Unit] = for {
    input <- NativeWorkflowOperationOutput.workInputC(work)
    version = retainedVersion(current, input)
    _ <- if (Set("ReviewStep", "ReviewPhase")(input.kind) && version.nonEmpty) for {
      revision <- sourceRevision(input, version.flatten).map(Consequence.success).getOrElse(F.invalid("native review source is invalid"))
      original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(revision))
      attempt <- retainedC(storage, current, original, core)
      _ <- if (attempt.value.binding.matches(input) && route(attempt.value) == Route.Codex) Consequence.unit
        else if (refusedWithoutCorrection(attempt).nonEmpty) _caller_order_c(attempt, input, work)
        else if (_is_reissue_cause(original.causation.value) && returnedResultRejection(attempt))
          _rejected_result_caller_readable_c(storage, current, original, attempt, input, work, core)
        else F.invalid("issued review belongs to the native provider route")
    } yield () else Consequence.unit
  } yield ()

  private def _rejected_result_caller_readable_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    reissue: InstanceRecord, successor: Retained, input: S.Request,
    work: WorkflowInteraction[S.Request, Nothing], core: ActionCall.Core): Consequence[Unit] = for {
    _ <- if (!automaticReissue(reissue) || automaticReissueBinding(successor.value.binding)) Consequence.unit
      else F.invalid("automatic review reissue crosses its verified-free phase routing binding")
    previous <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(reissue.revision.value - 1))
    offset <- previous.causation.value match {
      case `resultCause` => Consequence.success(2)
      case `followupResultCause` => Consequence.success(4)
      case _ => F.invalid("review fallback has no prior returned attempt")
    }
    source <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(previous.revision.value - offset))
    prior <- retainedC(storage, current, source, core)
    participant = org.goldenport.cncf.security.SecuritySubject.from(core.executionContext.security).subjectId
    authorization <- _retained_reissue_c(storage, current, participant, core, prior)
    _ <- if (prior.record == previous && authorization.contains(reissue) && rejectedResultReissueFallback(prior, successor).nonEmpty)
      Consequence.unit else F.invalid("review fallback crosses its retained returned rejection or reissue")
    _ <- _caller_order_c(successor, input, work)
  } yield ()

  private def _caller_order_c(refused: Retained, input: S.Request, work: WorkflowInteraction[S.Request, Nothing]): Consequence[Unit] =
    work.current match {
      case order: WorkflowContinuation.WorkOrder[S.Request] if rejectedResultFallbackWorkMatches(refused, input, order) => Consequence.unit
      case _ => F.invalid("review fallback crosses its issued independent Codex WorkOrder")
    }

  val codec: WorkflowResultJsonV1.PayloadCodec[Attempt] = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "GoalPhaseNativeReviewAttempt"
    def encode(value: Attempt): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-review-attempt.v1"),
      "payload" -> value.asJson.mapObject(fields => fields.add("binding",
        fields("binding").get.mapObject { binding =>
          val prior = if (value.binding.intervening.isEmpty) binding.remove("intervening") else binding
          if (value.binding.followupSlotsVersion.isEmpty) prior.remove("followupSlotsVersion") else prior
        })))
    def decode(value: Json): Either[String, Attempt] = for {
      attempt <- value.hcursor.get[Attempt]("payload").left.map(_.message)
      _ <- Either.cond(encode(attempt) == value && _valid_binding(attempt.binding) &&
        attempt.outcome.forall(_valid_outcome(attempt.binding, _)) &&
        (!attempt.outcome.exists(_.status == "completed") ||
          WorkflowEvidenceSplit.admits(attempt.evidence, attempt.outcome.flatMap(_.result).map(_.outcome))), (), "invalid native review attempt")
    } yield attempt
  }

  private val _source_followup_failures = Set("unknown-evidence", "unauthorized-evidence", "input-byte-limit-exceeded",
    "input-token-limit-exceeded", "source-evidence-unavailable-or-crossed", "crossed-context", "invalid-context",
    "invalid-range", "duplicate-evidence", "source-unavailable", "crossed-source", "source-identity-mismatch",
    "range-unavailable", "encoded-limit-exceeded", "unsupported-round")
  private val _preparation_not_dispatched = "provider-preparation-not-dispatched"
  private val _no_dispatch = _source_followup_failures ++ Set(
    GoalPhaseOperatingProfiles.providerPolicyMissing, GoalPhaseOperatingProfiles.providerPolicyExcluded,
    WorkflowAiDispatch.RunnerRefusal.RequiredUnavailable.wire, WorkflowAiDispatch.RunnerRefusal.InvalidPolicy.wire, "runtime-api-route-not-selected", "bounded-runner-unavailable", "typed-dispatch-runner-unavailable", "independent-disposition-unavailable",
    "complete-review-package-unavailable", "dependency-review-context-unavailable", "included-allowance-declined", "provider-budget-blocked",
    "no-verified-candidate", "known-exhausted", "followup-not-configured", "followup-not-required", "followup-evidence-unavailable",
    "followup-first-usage-unavailable", "followup-cumulative-budget-unavailable", "followup-input-limit-exceeded",
    "grouped-first-not-completed", "core-review-not-started", "core-review-work-order-over-limit",
    "core-review-work-order-not-encoded", "core-review-work-order-runner-unavailable",
    "core-review-large-work-order-runner-unavailable", "core-review-state-owner-unavailable", "core-review-file-scope-unavailable",
    "core-review-work-order-refused-before-send")
  private val _unknown = Set("provider-result-unconfirmed", "provider-result-unbound", _result_not_admitted)
  private val _usage = Vector("input_tokens", "output_tokens", "total_tokens", "cached_input_tokens", "reasoning_tokens")
    .flatMap(key => Vector("ai.usage." + key, "ai.usage." + key + "_source")).toSet
  private val _facts = Set("ai.execution.provider", "ai.execution.model", "ai.execution.profile", "ai.execution.reasoning_effort", "openai.response_id",
    "openai.finish_reason", "ai.usage.allowance_admission", "ai.usage.reservation_basis", "ai.usage.model_group",
    "ai.usage.allocation_provenance", "ai.usage.external_provenance", "ai.usage.external_tokens_bound",
    "ai.usage.pre_dispatch_exhaustions", "ai.task.contract", "ai.task.id", "ai.task.kind", "ai.task.continuation",
    "ai.task.input-reference", "ai.task.allowance-mode", "providerCategory", "providerStatus", "taxonomyCategory", "taxonomySymptom", "causeKind") ++ _usage

  private def _project(value: Json): Json = Json.obj(value.asObject.toVector.flatMap(_.toVector).flatMap {
    case ("conclusionCauses", causes) if causes.asArray.exists(_.forall { item =>
      item.asObject.exists(_.keys.toSet == Set("code")) && item.hcursor.get[String]("code").toOption.exists(
        WorkflowAiDispatch._conclusion_codes)
    }) => Some("conclusionCauses" -> causes)
    case ("providerHttp", http) => Some("providerHttp" -> Json.obj(http.asObject.toVector.flatMap(_.toVector)
      .filter(pair => Set("status", "requestId")(pair._1))*))
    case (key, fact) if key == _rejection_stage && fact.asString.exists(stage => ResultRejection.values.exists(_.wire == stage)) =>
      Some(key -> fact)
    case (key, fact) if key == _rejection_reason && fact.asString.exists(reason =>
        CanonicalRejection.values.exists(_.wire == reason) || ConversionRejection.values.exists(_.wire == reason) ||
        GoalPhaseApiReview.PublicRejection.values.exists(_.wire == reason)) =>
      Some(key -> fact)
    case (key, fact) if key == WorkflowRejectedProviderRecord.referenceKey && fact.asString.exists(CommonEvidence.validIdentity) =>
      Some(key -> fact)
    case (key, fact) if key == WorkflowRejectedProviderRecord.unavailableKey && fact.asString.contains("confirmed-storage-unavailable") =>
      Some(key -> fact)
    case ("ai.usage.allowance_refusal", fact) if fact.asString.exists(Set("no-verified-candidate", "known-exhausted")) =>
      Some("ai.usage.allowance_refusal" -> fact)
    case ("ai.usage.settlement_status", fact) if fact.asString.exists(Set("settled", "pending")) =>
      Some("ai.usage.settlement_status" -> fact)
    case ("ai.task.routing_policy", fact) if fact.asString.exists(Set("verified-free-v1", "default-v1")) =>
      Some("ai.task.routing_policy" -> fact)
    case (key, fact) if _facts(key) => Some(key -> fact)
    case _ => None
  }*)

  private def _valid_binding(binding: Binding): Boolean =
    binding.sourceRevision > 0 && binding.followupSlotsVersion != null && binding.claudeProgram != null &&
      binding.groupedVerifiedFree != null && binding.groupedVerifiedFree.forall(identity) &&
      binding.verifiedFreePolicy != null && binding.verifiedFreePolicy.forall(identity) &&
      binding.prepaidRouting != null && binding.prepaidRouting.forall(identity) &&
      binding.selectedEvidence != null && binding.selectedEvidence.forall(identity) &&
      binding.coreRouting != null && binding.coreRouting.forall(identity) &&
      binding.workOrderRouting != null && binding.workOrderRouting.forall(identity) &&
      (!binding.usesWorkOrderRouting || binding.usesCoreRouting) &&
      (!binding.usesCoreRouting || (binding.reviewRouting.nonEmpty && binding.claudeProgram.isEmpty &&
        binding.dailyOnly.isEmpty && (binding.verifiedFree || (binding.usesWorkOrderRouting && binding.usesPrepaidRouting)))) &&
      binding.reviewRouting != null && binding.reviewRouting.forall(value => value.valid &&
        value.purpose == (if (binding.kind == "ReviewPhase") WorkflowAiThinkingPolicy.ReviewPurpose.Integration
          else WorkflowAiThinkingPolicy.ReviewPurpose.Implementation)) &&
      (!binding.usesPrepaidRouting || (binding.groupedVerifiedFree.isEmpty && binding.verifiedFreePolicy.isEmpty &&
        binding.dailyOnly.isEmpty)) &&
      binding.claudeProgram.forall(_.matches("[a-z][a-z0-9-]{0,63}")) &&
      binding.followupSlotsVersion.forall(_ == 2) && binding.dailyOnly.forall(identity) &&
      binding.sourceRevision <= Long.MaxValue - (if (binding.followupSlotsVersion.contains(2)) 5 else 3) &&
      Set("ReviewStep", "ReviewPhase")(binding.kind) && (binding.kind == "ReviewStep") == binding.step.nonEmpty &&
      binding.generation > 0 && binding.revision == binding.sourceRevision +
        (if (binding.followupSlotsVersion.contains(2)) 5 else 3) &&
      Vector(binding.session, binding.plan.identity, binding.plan.revision, binding.phase, binding.repository,
        binding.candidate.head, binding.candidate.tree, binding.checksReceipt).forall(_text) &&
      binding.step.forall(_text) && binding.origin.forall(_text) && binding.profile.forall(GoalPhaseOperatingProfiles.captureValid) &&
      binding.intervening != null && binding.intervening.forall(value => GoalPhaseNativeReview.interveningValid(value) &&
        value.currentCandidate == binding.candidate && value.currentChecks == binding.checksReceipt) &&
      binding.attempt == _attempt(binding.session, binding.sourceRevision) &&
      binding.continuation == binding.session + ":ordered-review:" + (binding.revision - 1)

  private[admission] def validOutcome(binding: Binding, outcome: Outcome): Boolean = _valid_outcome(binding, outcome)

  private def _valid_outcome(issued: Binding, observed: Outcome): Boolean = observed != null && _sends_valid(observed) &&
    _valid_answer(answering(issued, observed), observed.copy(answered = None, earlier = None))

  private def _valid_answer(binding: Binding, outcome: Outcome): Boolean = {
    val packagesize = _package_size(outcome).nonEmpty
    val valid = packagesize || _configuration(outcome).nonEmpty || _route_preflight(binding, outcome).nonEmpty ||
      outcome.receipt.forall(value => value.provider.forall(_identifier) && value.model.forall(_identifier) &&
      (_project(value.facts) == value.facts || _generic_receipt(binding, value) || _core_wire_receipt(binding, value)))
    valid && outcome.missingEvidence != null && outcome.missingSource != null && outcome.missingItems != null &&
      (outcome.status == "context-request" ||
        (outcome.missingEvidence.isEmpty && outcome.missingSource.isEmpty && outcome.missingItems.isEmpty)) && (outcome.status match {
      case "context-request" if outcome.missingItems.nonEmpty => outcome.reason == "review-evidence-requested" && outcome.result.isEmpty &&
        outcome.missingEvidence.isEmpty && outcome.missingSource.isEmpty && outcome.receipt.exists(_completed_receipt(binding, _, None)) &&
        outcome.missingItems.exists(request => request.candidate == binding.candidate.tree && request.continuation == binding.continuation &&
          request.checksReceipt == binding.checksReceipt && _text(request.criterion) && request.evidence.nonEmpty &&
          request.evidence.distinct == request.evidence && request.evidence.forall(_text))
      case "context-request" => outcome.reason == "review-evidence-requested" && outcome.result.isEmpty &&
        outcome.receipt.exists(_completed_receipt(binding, _, None)) && (outcome.missingEvidence.exists { request =>
          request.candidate == binding.candidate.tree && request.continuation == binding.continuation &&
            request.checksReceipt == binding.checksReceipt && _text(request.criterion) && _text(request.checkIdentity) &&
            Set("stdout", "stderr")(request.stream) && request.firstLine > 0 && request.lastLine >= request.firstLine &&
            request.lastLine.toLong - request.firstLine < 500
        } && outcome.missingSource.isEmpty || outcome.missingEvidence.isEmpty && outcome.missingSource.exists { request =>
          request.candidate == binding.candidate.tree && request.continuation == binding.continuation &&
            request.checksReceipt == binding.checksReceipt && _text(request.criterion) && _text(request.path) &&
            request.blob != null && (request.blob.isEmpty || request.blob.matches("[0-9a-f]{40}|[0-9a-f]{64}")) &&
            request.firstLine > 0 && request.lastLine >= request.firstLine && request.lastLine.toLong - request.firstLine < 500
        })
      case "completed" => outcome.reason == "included-provider-result" && outcome.result.exists(_valid_result) &&
        outcome.receipt.exists(_completed_receipt(binding, _, None))
      case "not-dispatched" if outcome.reason == _preparation_not_dispatched => outcome.result.isEmpty &&
        outcome.receipt.exists { receipt =>
          val codes = receipt.facts.hcursor.get[Vector[Json]]("conclusionCauses").toOption.toVector.flatten
            .flatMap(_.hcursor.get[String]("code").toOption)
          receipt.provider.isEmpty && receipt.model.isEmpty && WorkflowAiDispatch.preparationCodesNotDispatched(codes)
        }
      case "not-dispatched" => packagesize || (_no_dispatch(outcome.reason) && outcome.result.isEmpty)
      case "caller-execution" => outcome.result.isEmpty && _text(outcome.reason) && outcome.receipt.exists { receipt =>
        val cursor = receipt.facts.hcursor
        _generic_receipt(binding, receipt) && cursor.get[String]("ai.task.disposition").contains("caller-execution") &&
          cursor.get[String]("ai.task.reason").contains(outcome.reason) &&
          _retained_caller(binding, receipt.facts).nonEmpty &&
          cursor.get[Option[String]]("ai.task.api_disposition").toOption.flatten.forall(
            Set("api-declined", "api-failed", "api-uncertain"))
      }
      case "terminated-failure" => outcome.result.isEmpty && (outcome.reason == "provider-terminal-failure" ||
        (_rejection_stage_of(outcome).nonEmpty && outcome.receipt.exists(_rejected_file_receipt(binding, _))) ||
        (outcome.reason == "review-context-incomplete" && outcome.receipt.exists(_completed_receipt(binding, _, None))) ||
        (Set(_no_usable_answer, _evaluation_failed, _route_preparation_failed)(outcome.reason) && outcome.receipt.exists(receipt =>
          _generic_receipt(binding, receipt) && receipt.facts.hcursor.get[String]("ai.task.disposition").contains(outcome.reason) &&
            (outcome.reason != _no_usable_answer || WorkflowAiDispatch.refusedAnswers(receipt.facts).nonEmpty))))
      case "uncertain" => _unknown(outcome.reason) && outcome.result.isEmpty
      case "timed-out" => outcome.reason == "provider-timeout" && outcome.result.isEmpty && timeout(binding, outcome).nonEmpty
      case "configuration-error" => outcome.result.isEmpty && _configuration(outcome).nonEmpty
      case _ => false
    })
  }

  private def _retained_caller(binding: Binding, facts: Json): Option[WorkflowAiDispatch.Decision] =
    binding.profile.flatMap(_.fallbackDecision).flatMap(WorkflowAiDispatch.retainedCaller(_, facts))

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

  private def _phase_receipt(binding: Binding, receipt: Receipt): Boolean = {
    val metadata = receipt.facts.asObject.toVector.flatMap(_.toVector).flatMap { case (key, value) =>
      value.asString.map(key -> _) }.toMap
    if (binding.usesCoreRouting) _core_receipt(binding, receipt) &&
      metadata.get("ai.task.contract").contains(_core_bounded_contract(binding))
    else _generic_receipt(binding, receipt) &&
      WorkflowAiDispatch.phaseReceiptValid(metadata, binding.attempt, binding.continuation, receipt.model) &&
      receipt.provider == metadata.get("ai.execution.provider")
  }

  private def _completed_receipt(binding: Binding, receipt: Receipt, resource: Option[String]): Boolean = {
    val cursor = receipt.facts.hcursor
    def _fact_(key: String): Option[String] = cursor.get[String](key).toOption
    binding.origin.nonEmpty && (if (binding.usesCoreRouting) _core_receipt(binding, receipt)
    else (!binding.dailyOnly.contains(true) ||
      (_fact_("ai.task.allowance-mode").contains("verified-daily") && _fact_("ai.usage.reservation_basis").contains(_daily_reservation))) &&
      (_phase_receipt(binding, receipt) ||
      (receipt.provider.contains("openai") && receipt.model.exists(_identifier) &&
      binding.profile.flatMap(_.dispatchDecision).forall(d => d.transport == "api" &&
        (if (binding.dailyOnly.contains(true)) WorkflowAiDispatch.phaseRequestedModel(d).forall(receipt.model.contains)
        else receipt.model.contains(d.model))) &&
      _fact_("ai.execution.provider").contains("openai") && _fact_("ai.execution.model") == receipt.model &&
      _fact_("ai.usage.reservation_basis").exists(Set("verified-daily-reservation", "verified-promotional-credit-reservation")) &&
      (_generic_receipt(binding, receipt) || (_fact_("ai.task.contract").contains("textus-ai.bounded-included-task.v1") &&
      _fact_("ai.task.id").contains(binding.attempt) && _fact_("ai.task.kind").contains("independent-review") &&
      _fact_("ai.task.continuation").contains(binding.continuation) &&
      _fact_("ai.task.input-reference").exists(value => resource.forall(_ == value) &&
        WorkflowRetainedWork.decodeResourceC(value).toOption.exists(r => r.sessionId == binding.session &&
          r.identity == binding.continuation && r.revision == binding.revision.toString && r.owner == "GoalPhaseWorkflow" &&
          r.completionOperation == F.completionOperation.operation && r.materialType == S.inputCodec.typeIdentity)))) &&
      receipt.responseIdentity.exists(_.matches("(?:resp|req)_[A-Za-z0-9_-]{1,128}")))))
  }

  private def _rejected_file_receipt(binding: Binding, receipt: Receipt): Boolean = {
    val fields = receipt.facts.hcursor
    binding.origin.nonEmpty && fields.get[String]("ai.task.contract").contains(GoalPhaseCoreReview.fileWorkOrderCapability) &&
      fields.get[String]("ai.task.disposition").toOption.exists(Set("no-usable-answer", "evaluation-failed")) &&
      _core_receipt(binding, receipt, rejected = true)
  }

  private def _core_receipt(binding: Binding, receipt: Receipt, rejected: Boolean = false): Boolean = {
    val metadata = receipt.facts.asObject.toVector.flatMap(_.toVector).flatMap { case (key, value) =>
      value.asString.map(key -> _) }.toMap
    val owned = metadata.get("sm.workflow.review_owner_attempt").exists(_identifier) &&
      metadata.get("sm.workflow.review_owner_disposition").exists(
        if (rejected) Set("failed") else Set("completed", "needs-evidence"))
    _core_wire_receipt(binding, receipt) &&
      metadata.get("ai.execution.model") == receipt.model && receipt.model.exists(_identifier) &&
      (!binding.usesWorkOrderRouting || metadata.get("ai.execution.provider") == receipt.provider) &&
      (metadata.get("ai.task.contract") match {
        case Some(contract) if contract == _core_bounded_contract(binding) =>
          val policy = if (binding.usesWorkOrderRouting && binding.usesPrepaidRouting) "default-v1" else "verified-free-v1"
          metadata.get("ai.task.routing_policy").contains(policy) &&
            owned && _core_bounded_attempt(metadata).exists { (route, attempt) =>
              metadata.get("sm.workflow.review_owner_route").contains(route) &&
                metadata.get("sm.workflow.review_owner_attempt").contains(attempt) &&
                (!metadata.contains("sm.workflow.review_continuation_route") || route == "local-ollama")
            } && WorkflowAiDispatch.phaseReceiptValid(metadata, _core_request_identity(binding, receipt),
              binding.continuation, receipt.model, allowClaude = true,
              allowPrepaid = binding.usesWorkOrderRouting && binding.usesPrepaidRouting)
        case Some(contract) if _core_large_contracts(binding)(contract) =>
          owned && receipt.provider.contains("claude-code") &&
            (!binding.usesWorkOrderRouting || (metadata.get("ai.task.route").contains("claude-cli") &&
              metadata.get("sm.workflow.review_owner_route").contains("claude-cli"))) &&
            metadata.get("ai.task.work_identity").contains(binding.continuation) &&
            metadata.get("ai.task.candidate_identity").contains(binding.candidate.tree) &&
            metadata.get("ai.task.candidate_revision").contains(binding.revision.toString) &&
            metadata.get("ai.task.attempt_id").contains(binding.attempt) &&
            metadata.get("sm.workflow.review_owner_attempt").contains(binding.attempt)
        case _ => false
      })
  }

  private def _core_wire_receipt(binding: Binding, receipt: Receipt): Boolean = {
    val fields = receipt.facts.hcursor
    binding.usesCoreRouting && fields.get[String]("ai.task.id").contains(_core_request_identity(binding, receipt)) &&
      receipt.facts.asObject.exists(_.values.forall(_.isString)) &&
      fields.get[String]("ai.task.contract").toOption.exists(_core_large_contracts(binding) + _core_bounded_contract(binding)) &&
      (!binding.usesWorkOrderRouting || fields.get[String]("ai.task.work_identity").contains(binding.continuation))
  }

  private def _core_bounded_contract(binding: Binding): String =
    if (binding.usesWorkOrderRouting) GoalPhaseCoreReview.workOrderCapability else GoalPhaseCoreReview.boundedCapability

  private def _core_large_contracts(binding: Binding): Set[String] =
    if (binding.usesWorkOrderRouting) Set(GoalPhaseCoreReview.largeWorkOrderCapability, GoalPhaseCoreReview.fileWorkOrderCapability)
    else Set(GoalPhaseCoreReview.largeCapability)

  private def _core_request_identity(binding: Binding, receipt: Receipt): String = {
    val fields = receipt.facts.hcursor
    if (fields.get[String]("ai.task.contract").contains(GoalPhaseCoreReview.boundedCapability) &&
        fields.get[String]("sm.workflow.review_continuation_route").contains("local-ollama"))
      binding.attempt.stripSuffix(followupSend)
    else binding.attempt
  }

  private def _canonical_rejection(result: S.Result, expectedCriteria: Option[Vector[String]]): Option[CanonicalRejection] =
    if (!Set("accept", "repair", "decision-needed")(result.outcome)) Some(CanonicalRejection.InvalidOutcome)
    else if (result.callerRouteObservation.nonEmpty) Some(CanonicalRejection.CallerObservation)
    else if (!S.resultCodec.decode(S.resultCodec.encode(result)).contains(result)) Some(CanonicalRejection.Codec)
    else expectedCriteria.flatMap { expected =>
      val actual = result.acceptance.toVector.flatMap(_.conditions.map(_.identity)).toSet
      val missing = expected.exists(id => !actual(id))
      val extra = actual.exists(id => !expected.contains(id))
      (missing, extra) match {
        case (true, true) => Some(CanonicalRejection.CrossedConditions)
        case (true, false) => Some(CanonicalRejection.MissingConditions)
        case (false, true) => Some(CanonicalRejection.ExtraConditions)
        case _ => None
      }
    }

  private val _condition_statuses = Set("satisfied", "unsatisfied", "not-evaluated")

  /** Judges a new answer of every route. A retained result was admitted without the rules about repeated conditions,
    * their status and a report that nobody asked for, so they do not apply when it is read. */
  private def _answer_rejection(result: S.Result, expectedCriteria: Option[Vector[String]],
    unreported: Boolean): Option[CanonicalRejection] = {
    val conditions = result.acceptance.toVector.flatMap(_.conditions)
    if (conditions.map(_.identity).distinct.size != conditions.size) Some(CanonicalRejection.RepeatedConditions)
    else _canonical_rejection(result, expectedCriteria).orElse(
      Option.when(conditions.exists(c => !_condition_statuses(c.status)))(CanonicalRejection.ConditionStatus)).orElse(
      Option.when(unreported && result.acceptance.nonEmpty)(CanonicalRejection.UnexpectedReport))
  }

  /** An answer that the workflow would refuse later, judged by the same rules with what the package holds. The
    * answer of a part is no verdict on the whole change, so only the joining review is judged. */
  private def _inadmissible(packet: Option[String], result: S.Result): Option[CanonicalRejection] = for {
    issued <- packet.flatMap(io.circe.parser.parse(_).toOption).map(_.hcursor)
    kind <- issued.get[String]("kind").toOption.filter(Set("ReviewStep", "ReviewPhase"))
    if !issued.downField("group").focus.exists(_.isObject) && !issued.downField("split").get[String]("role").contains("group")
    contract = issued.downField("contract")
    effective <- contract.get[Option[GoalPhaseAcceptanceBoundary.Effective]]("effectiveAcceptance").toOption
    purpose <- contract.get[Option[GoalPhasePurposeRepair.Contract]]("purposeRepair").toOption
    if contract.focus.nonEmpty && !GoalPhaseAcceptanceBoundary.admitAnswerC(effective, purpose, kind, result).isSuccess
  } yield
    if (result.repairFindingSources.isEmpty) CanonicalRejection.Verdict
    else if (kind == "ReviewPhase") CanonicalRejection.PhaseSources
    else CanonicalRejection.FindingSources

  /** The package was issued without a condition. Its answer has no report, not even an empty one. */
  private def _unreported(packet: Option[String]): Boolean =
    packet.flatMap(GoalPhaseApiReview.coverageCriteria).exists(_.isEmpty)

  private def _valid_result(result: S.Result): Boolean = _canonical_rejection(result, None).isEmpty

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
