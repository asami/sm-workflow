package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.GitObjectId
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceRecord, Lifecycle, ProgressionReference}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import GoalPhaseNativeReviewAttempt as A
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as W
import GoalPhaseOrderedProgression as O

/** Retire a provider-owned ReviewStep after its conclusive but unusable reply.
  * @since Dec. 29, 2026
  * @version Dec. 30, 2026
  */
private[admission] object GoalPhaseConsumedReviewRecovery {
  val cause = "ordered-consumed-review-action:"
  private val _review = "phase.Review"

  final case class Source(session: F.Session, pending: InstanceRecord,
    work: WorkflowInteraction[W.Request, Nothing], input: W.Request, review: A.Retained, used: Set[String])

  final case class Replacement(binding: A.Binding, reason: String)

  private final case class Selection(attempt: String, candidate: O.Snapshot, checksReceipt: String, action: String,
    coverageRefusal: Option[String])
  private object Selection {
    given io.circe.Codec.AsObject[Selection] = io.circe.generic.semiauto.deriveCodec[Selection]
  }

  private val _codec = new WorkflowResultJsonV1.PayloadCodec[Selection] {
    val typeIdentity = "GoalPhaseConsumedReviewRecovery"
    def encode(value: Selection): Json = value.asJson.mapObject(fields =>
      if (value.coverageRefusal.isEmpty) fields.remove("coverageRefusal") else fields)
    def decode(value: Json): Either[String, Selection] =
      value.as[Selection].left.map(_.message).flatMap(selection => Either.cond(
        encode(selection) == value && _exact(selection.attempt) && _exact(selection.checksReceipt) &&
          selection.candidate != null &&
          GitObjectId.parseC(selection.candidate.head).isSuccess && GitObjectId.parseC(selection.candidate.tree).isSuccess &&
          (selection.action match {
            case "review-coverage" => selection.coverageRefusal.exists(_exact)
            case "review-scope" | "test-only" => selection.coverageRefusal.isEmpty
            case _ => false
          }),
        selection, "Consumed review action receipt is invalid"))
  }

  def replacement(source: Source): Option[Replacement] =
    _selection(source).map((_, selection) => _replacement(source, selection))

  def supersedeC(source: Source, core: ActionCall.Core,
    issuedMatchesC: WorkflowInteraction[W.Request, Nothing] => Consequence[Boolean]): Consequence[InstanceRecord] = for {
    selected <- _selected_c(source)
    (continuation, payload) = selected
    _ <- if (source.session.current == source.pending) Consequence.unit
      else F.invalid("Consumed review action requires its current work")
    _ <- GoalPhaseParticipantAdmission.admitC(source.session.participantIdentity, core.executionContext)
    adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, W.inputCodec, _codec)
    pending <- adapter.inspectC(continuation, source.pending.identity)(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Consumed review action has no current issued review")))
    _ <- if (pending.current == source.pending &&
        pending.continuation.status == ContinuationRuntimePersistence.Status.Available &&
        pending.continuation.claimId.isEmpty) Consequence.unit
      else F.invalid("Consumed review action cannot replace claimed, completed or changed work")
    matches <- issuedMatchesC(pending.issued)
    _ <- if (matches) Consequence.unit else F.invalid("Consumed review action crosses its retained WorkOrder")
    entry = F.history(source.pending, _review, cause + continuation.value)
    saved <- adapter.executeC(continuation, source.pending.revision, pending.entityRevision, source.pending,
      entry, TypedValue(_codec.typeIdentity, payload))(using core.executionContext)
  } yield saved.current

  def retainedC(source: Source, core: ActionCall.Core): Consequence[(InstanceRecord, Replacement)] = for {
    selected <- _selected_c(source)
    (continuation, payload) = selected
    adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, W.inputCodec, _codec)
    saved <- adapter.loadRetainedC(continuation, source.pending.identity)(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Consumed review action has no retained supersession")))
    retained = saved.receipt.payload
    // The action is rederived from the authenticated reply. Keep the original explanation for presentation.
    _ <- if (saved.receipt.identity == continuation && saved.receipt.sourceRevision == source.pending.revision &&
        retained.attempt == payload.attempt && retained.candidate == payload.candidate &&
        retained.checksReceipt == payload.checksReceipt && retained.action == payload.action) Consequence.unit
      else F.invalid("Consumed review action history crosses its original reply or WorkOrder")
    next <- GoalPhaseNativeHistory.prefixC(source.session.current, saved.receipt.nextRevision)
    actual <- GoalPhaseSourceHistoryRecovery._adjacent_c(source.session.current, source.pending, next, cause + continuation.value)
  } yield actual -> _replacement(source, retained)

  private def _replacement(source: Source, selected: Selection): Replacement = {
    val reason = selected.coverageRefusal.fold(
      "The returned provider review requested a follow-up already used for this candidate. Review the complete retained scope independently. Do not request the exhausted action again."
    )(refusal => "The returned provider review failed issue coverage admission. " + refusal +
      " Review the complete retained scope independently and explicitly account for the issued REVIEW issues. Allowed dispositions: " +
      GoalPhaseFixIssues.reviewDispositions.mkString(", ") + ".")
    Replacement(source.review.value.binding, reason)
  }

  private def _selected_c(source: Source): Consequence[(ContinuationIdentity, Selection)] =
    _selection(source).map(Consequence.success)
      .getOrElse(F.invalid("Review supersession requires an attributable completed refusal and an independent Codex route"))

  private def _selection(source: Source): Option[(ContinuationIdentity, Selection)] = {
    val binding = source.review.value.binding
    val returned = source.review.record
    val pending = source.pending
    for {
      order <- source.work.current match {
        case value: WorkflowContinuation.WorkOrder[W.Request] => Some(value)
        case _ => None
      }
      boundary <- pending.suspension
      result <- A.conclusiveCompletedResult(source.review)
      profile <- binding.profile if source.input.operatingProfile.contains(profile)
      fallback <- profile.fallbackDecision if fallback.transport == "codex" &&
        profile.dispatch.exists(WorkflowAiDispatch.fallbackDecisionValid(_, fallback))
      disposition <- order.requirement.disposition if disposition.placement == ExecutionPlacement.Delegated &&
        disposition.independence == ExecutionIndependence.Required && binding.origin.contains(disposition.originContextIdentity)
      continuation = order.request.continuationId
      if source.review.route == A.Route.Native && !binding.dailyOnly.contains(true) && binding.matches(source.input) &&
        binding.continuation == continuation.value && binding.revision == pending.revision.value &&
        source.work.handle.instanceIdentity == pending.identity && source.session.current.identity == pending.identity &&
        order.request.expectedRevision.value == pending.revision.value.toString &&
        order.request.completionOperation == F.completionOperation &&
        boundary.continuationIdentity.value == continuation.value && pending.lifecycle == Lifecycle.Active &&
        pending.currentProgression.contains(ProgressionReference(_review)) &&
        returned.revision.value < Long.MaxValue && returned.revision.next == pending.revision &&
        GoalPhaseNativeHistory.prefixC(pending, returned.revision).toOption.contains(returned)
      attempt <- source.review.value.outcome.map(outcome => A.answering(A.admittedResultBinding(source.review), outcome).attempt)
      selected <- GoalPhaseReviewFollowup.consumedAction(source.input, result, source.used)
        .map(action => Selection(attempt, binding.candidate, binding.checksReceipt, action, None))
        .orElse(GoalPhaseFixIssues.reviewCoverageRefusal(source.input, result).filter(_exact)
          .map(refusal => Selection(attempt, binding.candidate, binding.checksReceipt, "review-coverage", Some(refusal))))
    } yield continuation -> selected
  }

  private def _exact(value: String): Boolean = value != null && value.nonEmpty && value == value.trim &&
    !value.exists(_.isControl)
}
