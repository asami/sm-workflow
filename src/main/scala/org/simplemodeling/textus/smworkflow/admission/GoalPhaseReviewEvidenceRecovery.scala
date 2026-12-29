package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.GitObjectId
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceRecord, Lifecycle, ProgressionReference}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as W
import GoalPhaseOrderedProgression as O

/** Returns the exact checked Step to independent review after an unclaimed repair.
  * The caller owns current Git observation and the terminal provider effect check.
  * @since   Dec. 30, 2026
  * @version Dec. 30, 2026
  */
private[admission] object GoalPhaseReviewEvidenceRecovery {
  val cause = "ordered-review-evidence-superseded:"

  final case class Request(workResource: String, candidate: O.Snapshot, checksReceipt: String,
    issueIdentities: Vector[String], material: GoalPhaseReviewMaterial.Selection)
  object Request {
    given Encoder[Request] = deriveEncoder
    private val _decoder: Decoder[Request] = deriveDecoder
    given Decoder[Request] = Decoder.instance { cursor =>
      _decoder(cursor).flatMap(value => Either.cond(_valid_request(value) && value.asJson == cursor.value, value,
        io.circe.DecodingFailure("Invalid bounded review evidence resubmission", cursor.history)))
    }
  }

  final case class Source(session: F.Session, pending: InstanceRecord,
    work: WorkflowInteraction[W.Request, Nothing], input: W.Request, controller: O.State,
    validation: GoalPhaseNativeValidation.Saved, reviewed: (W.Request, ContinuationResult[W.Result]),
    candidate: GoalPhaseNativeCandidate.Saved)
  final case class Saved(record: InstanceRecord, state: O.State, request: Request)

  private val _review = "phase.Review"
  private val _repair = "phase.Repair"
  private val _evidence_finding =
    """(?i)(?:^|[.!?]\s+)(?:This is an evidence-only finding\.(?=\s|$)|This is an unresolved evidence finding, not a claim\b)""".r
  private val _codec = new WorkflowResultJsonV1.PayloadCodec[Request] {
    val typeIdentity = "GoalPhaseReviewEvidenceRecovery"
    def encode(value: Request): Json = value.asJson
    def decode(value: Json): Either[String, Request] = value.as[Request].left.map(_.message)
  }

  def parseC(raw: String): Consequence[Request] =
    Option(raw).toRight("Missing review evidence resubmission")
      .flatMap(value => io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(value).left.map(_.message))
      .flatMap(_codec.decode).fold(F.invalid, Consequence.success)

  def supersedeC(source: Source, request: Request, core: ActionCall.Core,
    issuedMatchesC: WorkflowInteraction[W.Request, Nothing] => Consequence[Boolean],
    verifyMaterialC: () => Consequence[Unit]): Consequence[Saved] = for {
    continuation <- _boundary_c(source)
    state <- _resubmission_c(source, request, core)
    _ <- if (source.session.current == source.pending) Consequence.unit
      else F.invalid("Review evidence resubmission requires its current issued repair")
    _ <- WorkflowForceClosure.requireOpenC(source.session.current)
    _ <- GoalPhaseParticipantAdmission.admitC(source.session.participantIdentity, core.executionContext)
    adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, W.inputCodec, _codec)
    pending <- adapter.inspectC(continuation, source.pending.identity)(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Review evidence resubmission has no issued repair")))
    _ <- if (pending.current == source.pending &&
        pending.continuation.status == ContinuationRuntimePersistence.Status.Available && pending.continuation.claimId.isEmpty)
      Consequence.unit else F.invalid("Review evidence resubmission requires available, unclaimed repair work")
    matches <- issuedMatchesC(pending.issued)
    _ <- if (matches) Consequence.unit else F.invalid("Review evidence resubmission crosses the retained repair WorkOrder")
    _ <- verifyMaterialC()
    entry = F.history(source.pending, _review, cause + continuation.value)
    saved <- adapter.executeC(continuation, source.pending.revision, pending.entityRevision, source.pending,
      entry, TypedValue(_codec.typeIdentity, request))(using core.executionContext)
  } yield Saved(saved.current, state, request)

  def retainedC(source: Source, core: ActionCall.Core): Consequence[Saved] = for {
    continuation <- _boundary_c(source)
    adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, W.inputCodec, _codec)
    saved <- adapter.loadRetainedC(continuation, source.pending.identity)(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Review evidence history has no retained supersession")))
    _ <- if (saved.receipt.identity == continuation && saved.receipt.sourceRevision == source.pending.revision &&
        saved.receipt.nextRevision == source.pending.revision.next) Consequence.unit
      else F.invalid("Review evidence supersession crosses its original native boundary")
    request = saved.receipt.payload
    state <- _resubmission_c(source, request, core)
    next <- GoalPhaseNativeHistory.prefixC(source.session.current, saved.receipt.nextRevision)
    _ <- if (next.history.dropRight(1) == source.pending.history && next.causation.value == cause + continuation.value &&
        next.lifecycle == Lifecycle.Active && next.suspension.isEmpty &&
        next.currentProgression.contains(ProgressionReference(_review))) Consequence.unit
      else F.invalid("Review evidence supersession has no adjacent native Review transition")
  } yield Saved(next, state, request)

  private def _boundary_c(source: Source): Consequence[ContinuationIdentity] = {
    val pending = source.pending
    source.work.current match {
      case order: WorkflowContinuation.WorkOrder[W.Request]
          if pending.lifecycle == Lifecycle.Active && pending.revision.value < Long.MaxValue &&
            pending.currentProgression.contains(ProgressionReference(_repair)) &&
            pending.causation.value == "ordered-repair-issued:" + pending.identity.value &&
            pending.suspension.exists(boundary => boundary.continuationIdentity.value == order.request.continuationId.value &&
              boundary.expectedRevision == pending.revision) &&
            source.work.handle.instanceIdentity == pending.identity && source.session.current.identity == pending.identity &&
            order.request.expectedRevision.value == pending.revision.value.toString &&
            order.request.completionOperation == F.completionOperation =>
        Consequence.success(order.request.continuationId)
      case _ => F.invalid("Review evidence resubmission requires its actual native RepairStep suspension")
    }
  }

  private def _resubmission_c(source: Source, request: Request, core: ActionCall.Core): Consequence[O.State] = for {
    _ <- if (_valid_request(request)) Consequence.unit else F.invalid("Invalid bounded review evidence resubmission")
    mode <- NativeWorkflowIssuedWorkContext.goalModeC(source.input.kind)
    context <- NativeWorkflowIssuedWorkContext.fromIssuedC(source.work, mode, W.inputCodec)
    reference <- WorkflowRetainedWork.referenceC(context, core)
    requested <- WorkflowRetainedWork.decodeResourceC(request.workResource)
    _ <- if (requested == reference && reference.owner == "GoalPhaseWorkflow") Consequence.unit
      else F.invalid("Review evidence resubmission crosses the issued RepairStep resource")
    (review, completion) = source.reviewed
    prior <- _prior_review_c(source, request, review, completion)
    _ <- _issue_selection_c(source.input, review, prior, request.issueIdentities)
    state <- source.controller.reviewEvidenceResubmissionC(request.candidate, request.checksReceipt, prior.generation,
      source.candidate.payload.continuation)
  } yield state

  private def _prior_review_c(source: Source, request: Request, review: W.Request,
    completion: ContinuationResult[W.Result]): Consequence[GoalPhaseNativeReview.Prior] = {
    val state = source.controller
    val input = source.input
    val validation = source.validation
    val candidate = source.candidate
    val payload = validation.payload
    val session = source.pending.identity.value
    for {
      _ <- if (input.kind == "RepairStep" && review.kind == "ReviewStep" &&
          input.instanceIdentity == session && review.instanceIdentity == session &&
          state.plan.steps.lift(state.cursor).exists(step => input.stepIdentity.contains(step.identity)) &&
          input.stepIdentity == review.stepIdentity && input.generation == state.generation &&
          input.selectedPlan == state.plan && review.selectedPlan == state.plan &&
          input.originalBase == state.base && review.originalBase == state.base &&
          input.completed == state.completed && review.completed == state.completed &&
          input.checkFailure.isEmpty && input.publicationFailure.isEmpty && input.releaseRepairContract.isEmpty &&
          input.candidate.forall(_ == request.candidate) && input.checksReceipt.forall(_ == request.checksReceipt) &&
          review.candidate.contains(request.candidate) && review.checksReceipt.contains(request.checksReceipt))
        Consequence.unit else F.invalid("Review evidence resubmission crosses the Step, candidate or repair origin")
      _ <- if (candidate.record.identity == source.pending.identity &&
          candidate.record.revision.value <= validation.record.revision.value &&
          input.stepIdentity.contains(candidate.payload.step) && candidate.payload.candidate.contains(request.candidate))
        Consequence.unit else F.invalid("Review evidence resubmission requires its original retained Step candidate")
      _ <- if (validation.record.identity == source.pending.identity &&
          validation.record.revision.value < source.pending.revision.value &&
          payload.candidate == request.candidate && payload.outcome.contains("passed") &&
          payload.receipts.size == payload.selected.size &&
          GoalPhaseNativeValidation.successful(payload.receipts, payload.selected) &&
          request.material.checks.forall(check => payload.selected.exists(_.identity == check))) Consequence.unit
        else F.invalid("Review evidence resubmission requires its exact passed validation and matching checks")
      actual <- GoalPhaseNativeReview.retainPriorC(Vector.empty, review, completion)
      retained <- GoalPhaseReviewMaterial.reviewEvidenceSource(session, validation.record.identity.value,
        validation.record.revision.value, input.stepIdentity, payload, input.review.toVector.flatMap(_.priorReviews))
        .map(value => Consequence.success(value._2))
        .getOrElse(F.invalid("Issued repair has no matching prior review and validation"))
      _ <- if (actual == Vector(retained) && retained.checksReceipt == request.checksReceipt &&
          input.repairDirective.contains(O.RepairDirective(retained.result.summary, retained.result.findings)) &&
          input.repairDirective == state.repairDirective) Consequence.unit
        else F.invalid("Issued repair is not from the retained independent review")
    } yield retained
  }

  private def _issue_selection_c(repair: W.Request, review: W.Request, prior: GoalPhaseNativeReview.Prior,
    selected: Vector[String]): Consequence[Unit] = {
    val result = prior.result
    val entries = result.issueReport.toVector.flatMap(_.dispositions)
    val recurring = entries.filter(_.disposition == "RECURRING")
    val active = GoalPhaseFixIssues.assigned(repair)
    val selectedids = selected.toSet
    if (result.outcome == "repair" && result.findings.nonEmpty &&
        result.findings.forall(finding => _evidence_finding.findFirstIn(finding).nonEmpty) && result.completionConditions.isEmpty &&
        result.reviewFollowup.isEmpty && result.planRevision.isEmpty && result.dependencyProposal.isEmpty &&
        GoalPhaseFixIssues.reviewCoverageRefusal(review, result).isEmpty &&
        entries.forall(entry => entry.disposition == "RECURRING" || entry.disposition == "RESOLVED") &&
        recurring.flatMap(_.findingOrdinal).sorted == (1 to result.findings.size).toVector &&
        recurring.map(_.issueIdentity).toSet == selectedids && active.map(_.identity).toSet == selectedids &&
        active.forall(issue => issue.source == "REVIEW" && issue.repository == repair.selectedPlan.repository &&
          issue.evidenceReference == prior.resultIdentity && issue.latestDisposition.contains("RECURRING")))
      Consequence.unit
    else F.invalid("Select all recurring findings explicitly reported as evidence-only. Other repair findings retain their ordinary route")
  }

  private def _valid_request(value: Request): Boolean =
    value != null && _exact(value.workResource) && _exact(value.checksReceipt) && value.candidate != null &&
      GitObjectId.parseC(value.candidate.head).isSuccess && GitObjectId.parseC(value.candidate.tree).isSuccess &&
      value.issueIdentities != null && value.issueIdentities.nonEmpty && value.issueIdentities.size <= 128 &&
      value.issueIdentities.distinct == value.issueIdentities && value.issueIdentities.forall(_exact) &&
      GoalPhaseReviewMaterial.Selection.valid(value.material)

  private def _exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
}
