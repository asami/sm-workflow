package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.WorkflowProtocolV1.ContinuationResult
import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as S
import GoalPhaseOrderedProgression as O

/** Actual selected semantic review context and independent host admission.
  * A worker's identity/accept string alone never establishes independence.
  * @since   Oct.  6, 2026
  *  version Oct. 26, 2026
  *  version Nov. 18, 2026
  * @version Dec. 31, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseNativeReview {
  /** Actual admitted business report, retaining its original review target.
    * This value establishes neither independence nor authority for later work.
    */
  final case class Prior(kind: String, step: Option[String], generation: Long,
    candidate: O.Snapshot, checksReceipt: String, resultIdentity: String,
    resultRevision: String, result: S.Result)
  object Prior {
    given Encoder[Prior] = deriveEncoder
    private val _decoder: Decoder[Prior] = deriveDecoder
    given Decoder[Prior] = Decoder.instance { cursor =>
      _decoder.tryDecode(cursor).flatMap(value => if (_prior_valid(value)) Right(value)
        else Left(DecodingFailure("Invalid retained prior review report", cursor.history)))
    }
  }
  /** Immutable evidence for the delta between a previous review and the
    * current candidate. Unavailable observations are explicitly distinct from
    * an observed empty delta and require a wider review. */
  final case class ChangedBlob(path: String, oldMode: String, newMode: String,
    oldBlob: Option[String], newBlob: Option[String], status: String)
  object ChangedBlob {
    given Encoder[ChangedBlob] = deriveEncoder
    given Decoder[ChangedBlob] = deriveDecoder
  }
  final case class InterveningEvidence(priorCandidate: O.Snapshot, currentCandidate: O.Snapshot,
    priorResult: String, priorChecks: String, currentChecks: String,
    changes: Option[Vector[ChangedBlob]], unavailableReason: Option[String])
  object InterveningEvidence {
    given Encoder[InterveningEvidence] = deriveEncoder
    given Decoder[InterveningEvidence] = deriveDecoder
  }

  private[admission] def interveningValid(value: InterveningEvidence): Boolean =
    value != null && value.priorCandidate != null && value.currentCandidate != null &&
      Vector(value.priorCandidate.head, value.priorCandidate.tree, value.currentCandidate.head,
        value.currentCandidate.tree).forall(_oid) &&
      Vector(value.priorResult, value.priorChecks, value.currentChecks).forall(_reference) &&
      value.changes != null && value.unavailableReason != null &&
      (value.changes.isDefined != value.unavailableReason.isDefined) &&
      value.unavailableReason.forall(_reference) && value.changes.forall { changes =>
        changes != null && changes.size <= 16384 && changes.forall { change =>
          change != null && _reference(change.path) && _reference(change.oldMode) && _reference(change.newMode) &&
            _reference(change.status) && change.oldBlob != null && change.newBlob != null &&
            (change.oldBlob.nonEmpty || change.newBlob.nonEmpty) &&
            change.oldBlob.forall(_oid) && change.newBlob.forall(_oid)
        } && changes.map(_.path).distinct.size == changes.size
      }

  final case class Context(changedPaths: Vector[String],
    diff: String, checks: Vector[RepositorySyncNativeMergeValidation.Receipt],
    metadata: Vector[GoalPhaseNativeMetadata.Batch] = Vector.empty,
    priorReviews: Vector[Prior] = Vector.empty,
    dependencyValidations: Vector[GoalPhaseNativeValidation.Payload] = Vector.empty,
    triageJudgment: Option[GoalPhaseStepTriage.Judgment] = None,
    qualification: Option[GoalPhaseQualification.Selection] = None,
    intervening: Option[InterveningEvidence] = None,
    validationProof: Option[ReviewCheckEvidence.Reference] = None)
  object Context {
    given Encoder[Context] = deriveEncoder[Context].mapJson(value => value.mapObject(fields =>
      Vector("metadata", "priorReviews", "dependencyValidations").foldLeft(fields)((retained, key) =>
        if (retained(key).exists(_.asArray.exists(_.isEmpty))) retained.remove(key) else retained).filter { case (key, value) => !Set("triageJudgment", "qualification", "intervening", "validationProof")(key) || !value.isNull }))
    private val _decoder: Decoder[Context] = deriveDecoder
    given Decoder[Context] = Decoder.instance { cursor =>
      val normalized = Vector("metadata", "priorReviews", "dependencyValidations").foldLeft(cursor.value)((retained, key) =>
        if (cursor.downField(key).focus.isEmpty) retained.mapObject(_.add(key, Json.arr())) else retained)
      _decoder.decodeJson(normalized).flatMap(value => if (value.metadata != null &&
          value.metadata.forall(batch => GoalPhaseNativeMetadata.bindC(batch).isSuccess) &&
          _priors_valid(value.priorReviews) && value.dependencyValidations != null && value.dependencyValidations.size <= 64 &&
          value.dependencyValidations.forall(p => p != null &&
            GoalPhaseDependencySourceRevision.binding(p.dependency, p.dependencySource).nonEmpty &&
            p.outcome.contains("passed") && GoalPhaseNativeValidation.codec.decode(GoalPhaseNativeValidation.codec.encode(p)).contains(p)) &&
          value.intervening != null && value.intervening.forall(interveningValid) &&
          value.validationProof.forall(proof => proof != null && value.checks.isEmpty && value.dependencyValidations.isEmpty) &&
          value.triageJudgment != null && value.triageJudgment.forall(GoalPhaseStepTriage.valid) &&
          value.qualification != null && value.qualification.forall(q => q != null && GoalPhaseQualification.targetValid(q.target))) Right(value)
        else Left(DecodingFailure("Invalid retained review metadata or prior reports", cursor.history)))
    }
  }

  def validationReference(work: S.Request): S.Request = {
    if (!Set("ReviewStep", "ReviewPhase")(work.kind)) work
    else (work.review, NativeWorkflowOperationOutput.goalReviewEvidenceOwner(work.instanceIdentity, work)) match {
      case (Some(context), Some(owner)) if context.checks.nonEmpty && context.dependencyValidations.isEmpty =>
        work.copy(review = Some(context.copy(checks = Vector.empty,
          validationProof = Some(ReviewCheckEvidence.reference(owner, context.checks)))))
      case _ => work
    }
  }

  def restoreChecksC(work: S.Request, checks: Vector[RepositorySyncNativeMergeValidation.Receipt]): Consequence[S.Request] =
    work.review.flatMap(_.validationProof) match {
      case None => Consequence.success(work)
      case Some(proof) => NativeWorkflowOperationOutput.goalReviewEvidenceOwner(work.instanceIdentity, work) match {
        case Some(owner) if ReviewCheckEvidence.reference(owner, checks) == proof =>
          Consequence.success(work.copy(review = work.review.map(_.copy(checks = checks, validationProof = None))))
        case _ => F.invalid("Issued review validation reference differs from its original typed receipts")
      }
    }

  private[admission] def requestPurpose(semantic: O.Semantic, review: Option[Context]): String =
    requestPurpose(if (semantic.key.kind == O.WorkKind.ReviewPhase && semantic.repairDirective.nonEmpty && review.exists(_.priorReviews.isEmpty))
      "Independently review the whole selected Phase and first-check repair delta; no prior Phase review exists."
    else semantic.purpose, review.flatMap(_.intervening))

  private[admission] def requestPurpose(base: String, intervening: Option[InterveningEvidence]): String =
    base + intervening.fold("") { evidence =>
      val gap = evidence.unavailableReason.fold("")(reason => " Immutable tree-change observation is unavailable: " + reason + ".")
      " Reassess the complete issued review scope, every applicable criterion and every relevant finding against the current candidate and the retained intervening evidence. Treat changed paths outside the original finding as potentially interacting; do not infer independence from path names." + gap +
        " Report missing evidence and do not accept if the required scope cannot be checked."
    }

  /** Called only after the native completion owner has admitted the real reply. */
  private[admission] def retainPriorC(existing: Vector[Prior], request: S.Request,
    submitted: ContinuationResult[S.Result],
    sourceHistoryFailure: Option[(GoalPhaseSourceHistoryAutomatic.Observed, O.State)] = None): Consequence[Vector[Prior]] = for {
    _ <- _check(_priors_valid(existing), "retained prior reviews are malformed or duplicated")
    _ <- _check(request != null && submitted != null && submitted.result != null &&
      submitted.result.typeIdentity == S.resultCodec.typeIdentity && submitted.result.value != null &&
      submitted.resultReference != null && _reference(submitted.resultReference.identity) &&
      _reference(submitted.resultReference.revision), "actual completion input or result reference is invalid")
    _ <- _check(sourceHistoryFailure != null && sourceHistoryFailure.forall(value => value != null && request.kind == "RepairStep"),
      "source-history failure provenance belongs only to its actual RepairStep")
    retained <- request.kind match {
      case "ReviewStep" | "ReviewPhase" => for {
        _ <- _check(request.candidate != null && request.candidate.nonEmpty &&
          request.checksReceipt != null && request.checksReceipt.nonEmpty,
          "actual review has no original candidate or checks reference")
        prior = Prior(request.kind, request.stepIdentity, request.generation, request.candidate.get,
          request.checksReceipt.get, submitted.resultReference.identity, submitted.resultReference.revision,
          submitted.result.value)
        _ <- _check(_prior_valid(prior), "actual review report or original target is invalid")
        next = existing.filterNot(value => value.kind == prior.kind && value.step == prior.step) :+ prior
        _ <- _check(_priors_valid(next), "prior review history exceeds the bounded Step and Phase reports")
      } yield next
      case "TriageStep" => GoalPhaseStepTriage.admitC(request, submitted.result.value).map(_ => existing)
      case "RepairStep" if sourceHistoryFailure.nonEmpty =>
        val (observed, controller) = sourceHistoryFailure.get
        S.admitSourceHistoryRepairResultC(request, submitted.result.value, observed, controller).map(_ => existing)
      case "ImplementStep" | "RepairStep" => S.admitSemanticResultC(request, submitted.result.value).map(_ => existing)
      case _ => F.invalid("completion has no assigned implementation, repair or review kind")
    }
  } yield retained

  /** Current Step material includes its previous report and the latest Phase report;
    * integration receives every latest actual report in completion order.
    */
  private[admission] def priorReviewsForC(existing: Vector[Prior], kind: String,
    step: Option[String]): Consequence[Vector[Prior]] = for {
    _ <- _check(_priors_valid(existing) && step != null &&
      ((kind == "ReviewPhase" && step.isEmpty) || (kind == "ReviewStep" && step.exists(_stable_step))),
      "prior review projection has no valid review scope")
  } yield if (kind == "ReviewPhase") existing
    else existing.filter(value => value.kind == "ReviewPhase" || value.step == step)

  /** Issued work keeps its original optional business context. Only a genuinely
    * empty old prior vector may omit reports subsequently reconstructed from history.
    */
  private[admission] def sameIssuedContext(issued: Option[Context], expected: Option[Context]): Boolean =
    issued != null && expected != null && ((issued, expected) match {
      case (None, None) => true
      case (Some(actual), Some(required)) => actual != null && required != null &&
        _priors_valid(actual.priorReviews) && _priors_valid(required.priorReviews) &&
        (actual.priorReviews.isEmpty || actual.priorReviews == required.priorReviews) &&
        actual.copy(priorReviews = required.priorReviews) == required
      case _ => false
    })

  private def _check(valid: Boolean, reason: String): Consequence[Unit] =
    if (valid) Consequence.unit else F.invalid(reason)
  private def _reference(value: String): Boolean = _bounded(value) &&
    value.trim.nonEmpty && !value.exists(_.isControl)
  private def _stable_step(value: String): Boolean = _reference(value)
  private def _revision(value: String): Boolean = value != null && value.matches("[1-9][0-9]*") &&
    value.toLongOption.exists(_ > 0)
  private def _oid(value: String): Boolean = value != null && value.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")
  private def _prior_valid(value: Prior): Boolean = value != null && value.step != null &&
    ((value.kind == "ReviewStep" && value.step.exists(_stable_step)) ||
      (value.kind == "ReviewPhase" && value.step.isEmpty)) && value.generation > 0 &&
    value.candidate != null && _oid(value.candidate.head) && _oid(value.candidate.tree) &&
    _reference(value.checksReceipt) && _reference(value.resultIdentity) && _revision(value.resultRevision) &&
    _review_result_valid(value.kind, value.result)
  private def _priors_valid(values: Vector[Prior]): Boolean = values != null && values.size <= 65 &&
    values.forall(_prior_valid) && values.count(_.kind == "ReviewStep") <= 64 &&
    values.map(value => value.kind -> value.step).distinct.size == values.size
  private def _review_result_valid(kind: String, value: S.Result): Boolean = value != null &&
    GoalPhaseReviewFollowup.admitC(kind, value).isSuccess &&
    admitPlanRevisionC(kind, value).isSuccess && value.acceptance != null &&
    value.acceptance.forall(report => GoalPhaseAcceptanceBoundary.validateReportC(report).isSuccess) &&
    _bounded(value.summary) && value.summary.trim.nonEmpty && value.findings != null &&
    value.findings.size <= 128 && value.findings.forall(finding => _bounded(finding) && finding.trim.nonEmpty) &&
    Set("accept", "repair", "decision-needed")(value.outcome) &&
    (value.outcome != "accept" || value.findings.isEmpty) && (value.outcome != "repair" || value.findings.nonEmpty) &&
    value.advisorySelection != null && value.advisorySelection.forall(s => kind == "ReviewStep" &&
      value.outcome == "repair" && S.AdvisorySelection.valid(s, value.findings.size)) &&
    GoalPhaseFixAssessment.admitC(kind, value.outcome, value.fixAssessment).isSuccess &&
    GoalPhaseFixIssues.validateReportOptionC(value.issueReport).isSuccess &&
    GoalPhaseFindingRecording.admitObservationsC(kind, value.reviewObservations).isSuccess &&
    GoalPhaseDependencyScope.admitResultC(kind, value.outcome, value.dependencyProposal).isSuccess &&
    GoalPhaseNativeReviewCompletion.admitResultC(kind, value, None).isSuccess &&
    S.resultCodec.decode(S.resultCodec.encode(value)).contains(value)

  /** Proposal meaning belongs to this actual independent Phase decision result;
    * only the later Human question owner captures Plan adoption eligibility. */
  private[admission] def admitPlanRevisionC(kind: String, result: S.Result): Consequence[Unit] = for {
    _ <- _check(result != null, "review result is absent")
    _ <- GoalPhasePlanRevision.validateOptionC(result.planRevision)
    _ <- GoalPhaseDependencyScope.validateOptionC(result.dependencyProposal)
    _ <- _check(result.planRevision.isEmpty || result.dependencyProposal.isEmpty,
      "only one proposal kind may request a review decision")
    _ <- _check(result.planRevision.isEmpty || (kind == "ReviewPhase" && result.outcome == "decision-needed" &&
      result.findings != null && result.findings.nonEmpty &&
      result.findings.forall(finding => _bounded(finding) && finding.trim.nonEmpty)),
      "only a whole-Phase decision-needed review with an actual finding may propose a corrective Step")
  } yield ()
  final case class Policy(identity: String, revision: Int) {
    def validateC: Consequence[Unit] = if (identity != null &&
        identity.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}") && revision > 0) Consequence.unit
      else F.invalid("native independent review policy is incomplete")
  }
  trait EvidencePort {
    def admitStandaloneC(core: ActionCall.Core, input: StandaloneFixExecution.Work,
      submitted: ContinuationResult[StandaloneFixExecution.Result]): Consequence[Unit] =
      Consequence.securityPermissionDenied("Host has no standalone independent review evidence binding")
    def admitC(core: ActionCall.Core, input: S.Request, submitted: ContinuationResult[S.Result]): Consequence[Unit]
  }
  final case class Installation(policy: Policy, evidence: EvidencePort) {
    def validateC = if (policy == null || evidence == null) F.invalid("independent review verifier is missing")
      else policy.validateC
  }

  def requireInstallationC(installation: Option[Installation]): Consequence[Installation] =
    Option(installation).flatten.flatMap(Option(_)).map(value => value.validateC.map(_ => value)).getOrElse(
      Consequence.configurationInvalid("GoalPhase independent review installation is missing"))

  final case class CheckedCandidate(candidate: O.Snapshot, checksReceipt: String)

  def checkedCandidate(candidate: Option[O.Snapshot], checksReceipt: Option[String]): Either[String, CheckedCandidate] = for {
    actual <- Option(candidate).flatten.filter(_ != null).toRight("GoalPhase review candidate is missing [field=candidate]")
    receipt <- Option(checksReceipt).flatten.filter(ref => ref != null && ref.nonEmpty)
      .toRight("GoalPhase review checks receipt is missing [field=checksReceipt]")
  } yield CheckedCandidate(actual, receipt)

  /** The owning adapter reconciles the actual issued issue context/report
    * before this controller transition, including its unresolved accept guard.
    * It reconstructs from actual completions, never from a submitted stage.
    */
  def completedStateC(result: S.Result, evidence: String,
    controller: O.State): Consequence[O.State] = _completed_state_c(result, evidence, controller, None, None, Set.empty, None)

  def completedRequestC(request: S.Request, result: S.Result, evidence: String,
    controller: O.State, reviewContext: Option[Context], usedFollowups: Set[String] = Set.empty,
    issues: Option[GoalPhaseFixIssues.State] = None): Consequence[O.State] =
    _completed_state_c(result, evidence, controller, Some(request), reviewContext, usedFollowups, issues)

  private def _completed_state_c(result: S.Result, evidence: String,
    controller: O.State, request: Option[S.Request], reviewcontext: Option[Context], usedfollowups: Set[String],
    issues: Option[GoalPhaseFixIssues.State]): Consequence[O.State] = for {
    _ <- if (result != null &&
        _bounded(result.summary) && result.summary.trim.nonEmpty &&
        result.findings != null && result.findings.size <= 128 && result.findings.forall(f => _bounded(f) && f.trim.nonEmpty) &&
        Set("accept", "repair", "decision-needed")(result.outcome) &&
        (result.outcome != "accept" || result.findings.isEmpty) &&
        (result.outcome != "repair" || result.findings.nonEmpty)) Consequence.unit
      else F.invalid("review result must contain an assigned semantic disposition, rationale and required findings")
    work <- controller.next match {
      case value: O.Semantic if value.key.kind == O.WorkKind.ReviewStep ||
          value.key.kind == O.WorkKind.ReviewPhase => Consequence.success(value)
      case _ => F.invalid("review result has no assigned semantic frontier")
    }
    checked <- checkedCandidate(work.candidate, work.checksReceipt).fold(F.invalid, Consequence.success)
    _ <- GoalPhaseReviewFollowup.admitC(work.key.kind.toString, result)
    _ <- GoalPhaseReviewFollowup.firstRequestC(request, result, usedfollowups)
    _ <- admitPlanRevisionC(work.key.kind.toString, result)
    _ <- GoalPhaseNativeReviewCompletion.admitResultC(work.key.kind.toString, result,
      work.key.step.flatMap(identity => controller.plan.steps.find(_.identity == identity)).map(_.ownedPaths))
    _ <- GoalPhaseFixAssessment.admitC(work.key.kind.toString, result.outcome, result.fixAssessment)
    _ <- GoalPhaseFindingRecording.admitObservationsC(work.key.kind.toString, result.reviewObservations)
    _ <- _check(result.advisorySelection != null && result.advisorySelection.forall(s =>
      work.key.kind == O.WorkKind.ReviewStep && work.key.step.nonEmpty && result.outcome == "repair" &&
      S.AdvisorySelection.valid(s, result.findings.size)), "Advisory selection requires the assigned Step repair report")
    _ <- GoalPhaseDependencyScope.admitResultC(work.key.kind.toString, result.outcome, result.dependencyProposal)
    _ <- request match {
      case Some(actual) => for {
        _ <- _check(S.releaseRepairContractValid(actual), "review admission has an invalid captured Release repair contract")
        _ <- _check(actual != null && actual.kind == work.key.kind.toString && actual.stepIdentity == work.key.step &&
          actual.selectedPlan == controller.plan && actual.originalBase == controller.base &&
          actual.completed == controller.completed && actual.generation == controller.generation &&
          sameIssuedContext(actual.review, reviewcontext) && actual.purpose == requestPurpose(work, reviewcontext) &&
          actual.candidate == work.candidate && actual.checksReceipt == work.checksReceipt,
          "review admission crosses its actual issued request")
        _ <- GoalPhaseAcceptanceBoundary.admitRequestC(actual, result)
      } yield ()
      case None => GoalPhaseAcceptanceBoundary.admitC(controller.plan, work.key.kind.toString, result)
    }
    outcome = result.outcome match {
      case "accept" => O.ReviewOutcome.Accept
      case "repair" => O.ReviewOutcome.Repair
      case _ if result.reviewFollowup.exists(_.actionable) => O.ReviewOutcome.Followup
      case _ => O.ReviewOutcome.Human
    }
    directive = if (result.outcome == "repair") Some(O.RepairDirective(result.summary, result.findings)) else None
    prior = request.flatMap(_.issues)
    priorIds = prior.toVector.flatMap(_.issues.map(_.identity)).toSet
    prefixMatches = request.nonEmpty && issues.exists(owner =>
      prior.forall(previous => owner.history.take(previous.history.size) == previous.history &&
        previous.issues.forall(i => owner.issues.exists(_.identity == i.identity))))
    recurring = result.issueReport.toVector.flatMap(_.dispositions).filter(d => prefixMatches &&
      d.disposition == "RECURRING" && priorIds(d.issueIdentity) &&
      issues.exists(_.issues.exists(i => i.identity == d.issueIdentity && i.evidenceReference == evidence)))
      .flatMap(d => d.findingOrdinal.map(_ -> d.issueIdentity)).toMap
    priorHistorySize = prior.fold(0)(_.history.size)
    fresh = issues.toVector.flatMap(_.history.drop(priorHistorySize)).filter(t => t.previousStatus.isEmpty &&
      t.evidenceReference == evidence && !priorIds(t.issueIdentity)).map(_.issueIdentity)
    unclaimed = result.findings.indices.filterNot(i => recurring.contains(i + 1)).toVector
    assigned = if (prefixMatches && unclaimed.size == fresh.size && fresh.distinct == fresh) unclaimed.zip(fresh).toMap
      else Map.empty[Int, String]
    occurrences = result.findings.indices.toVector.map(i => O.ReviewFindingOccurrence(i + 1,
      recurring.get(i + 1).orElse(assigned.get(i))))
    next <- controller.acceptC(O.ReviewAdmitted(work.key, checked.candidate, checked.checksReceipt,
      evidence, outcome, directive, allowPhaseRepair = request.exists(_.releaseRepairContract.contains(S.RELEASE_REPAIR_CONTRACT)),
      decisionQuestion = result.reviewFollowup.flatMap(_.question),
      findingEvidence = Some(O.ReviewFindingEvidence(evidence, request.map(_.instanceIdentity),
        request.map(_.sourceRevision), result.reviewObservations.map(_.items.map(_.identity)), result.outcome,
        work.key, checked.candidate, checked.checksReceipt, Some(occurrences))),
      acceptanceBinding = request.map(actual => O.ReviewAcceptanceBinding(actual.instanceIdentity,
        actual.sourceRevision, actual.selectedPlan.effectiveAcceptance, result.acceptance))))
  } yield next
  private def _bounded(value: String) = value != null && !value.contains('\u0000')
}
