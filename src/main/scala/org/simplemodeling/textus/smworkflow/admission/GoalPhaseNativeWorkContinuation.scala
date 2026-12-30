package org.simplemodeling.textus.smworkflow.admission

import cats.syntax.functor.*
import io.circe.generic.auto.*
import io.circe.syntax.*
import scala.util.control.NonFatal
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction}
import org.goldenport.cncf.component.ComponentCreate
import org.goldenport.cncf.event.ManagedEventHistory
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, SbtAdmissionTestReport, SbtTestScope}
import org.goldenport.cncf.unitofwork.{ExecUowM, UnitOfWorkOp}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as NativeIdentity, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.observation.Descriptor
import org.goldenport.protocol.{Argument, Request as ProtocolRequest}
import GoalPhaseNativeReviewAttempt as NativeReviewAttempt
import GoalPhaseNativeProgramRepair as ProgramRepair
import CompileRepairRestore as Restore
import NativeIncludedWorkAttempt as IncludedAttempt
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as S
import GoalPhaseOrderedProgression as O
import GoalPhaseDocumentSource as D
import GoalPhaseDocumentProgress as P
import GoalPhaseOrderedHumanDecision as H
import GoalPhaseNativeFindingRecording as N
import GoalPhaseNativeRecordingCandidate as C
import GoalPhaseNativeReviewCompletion as Q
import GoalPhaseInitialPhaseCheckRepair as J
import GoalPhaseDependencyInventoryContinuation as I
import GoalPhaseStepTestReportRepair as U
import GoalPhaseRepairInventoryContinuation as K
import GoalPhaseReleaseDependencyValidation as R
import GoalPhasePrerequisitePublicationUnknownRecovery as W
import GoalPhasePrerequisitePublicationRecovery as B
import GoalPhasePrerequisitePrimaryRepair as A
import GoalPhasePrerequisitePublicationHostRecovery as HostPublication
import GoalPhasePublishedDependencySourceAdoption as PublishedDependency
import GoalPhaseCurrentSourceArtifactAdoption as Z
import GoalPhaseDependencyPublicationSourceAlignment as Alignment
import GoalPhaseCurrentInventoryContinuation as L
import GoalPhaseDevelopmentReconstruction as X
import GoalPhaseObligationReconstruction as OR
import WorkflowObligationReconstruction as WR
import GoalPhaseSourceHistoryAutomatic as T
import GoalPhaseDependencyApprovalLineage as AL
import GoalPhaseCanonicalDependencySourceSuccession as CanonicalSource
import GoalPhasePhaseMetrics as Metrics
import GoalPhaseWorkComparison as Comparison
import GoalPhaseStructuralReplan as Replan
import GoalPhaseProtectedHistoryReview as HistoryReview
import GoalPhaseNativeScalaCleanup.ByteChange
import RepositorySyncManagedGitObservation as G

/** Ordered implementation, repair and review work and their provided result are installed
  * together. Canonical atomic suspension/completion owns all writes. No result
  * runs Git/SBT or turns implementation completion into Step/Phase acceptance.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Oct. 31, 2026
  *  version Oct. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseNativeWorkContinuation {
  /** Bind every trend observation to its own admitted review and occurrence identities. */
  private[admission] def advisoryReviewObservationBound(p: GoalPhaseNativeReview.Prior,
    observation: GoalPhaseRuntimeRepairControl.Observation, evidence: Vector[O.OwnerFindingEvidence],
    issues: Vector[GoalPhaseFixIssues.Issue], session: String, plan: O.Plan, step: O.Step, scope: String): Boolean = {
    val matching = evidence.collect { case value: O.ReviewFindingEvidence
      if value.reference == p.resultIdentity && value.instanceIdentity.contains(session) &&
        value.key.plan == plan.identity && value.key.revision == plan.revision &&
        value.key.phase == plan.phase && value.key.repository == plan.repository && value.key.step.contains(step.identity) &&
        value.key.kind == O.WorkKind.ReviewStep && value.key.generation == p.generation &&
        value.snapshot == p.candidate && value.checksReceipt == p.checksReceipt &&
        value.resultOutcome == "repair" => value }
    p.kind == "ReviewStep" && p.step.contains(step.identity) && p.result.outcome == "repair" &&
      p.result.findings.nonEmpty && p.result.findings.toSet == observation.findings &&
      observation.reference == p.resultIdentity && observation.scope == scope && matching.size == 1 && matching.head.occurrences.exists { occurrences =>
        occurrences.size == p.result.findings.size &&
          occurrences.map(_.ordinal).toSet == (1 to p.result.findings.size).toSet &&
          occurrences.forall(o => o.issueIdentity.exists(id => issues.exists(i =>
            i.identity == id && i.repository == plan.repository && i.step == step.identity && i.source == "REVIEW"))) &&
          occurrences.flatMap(_.issueIdentity).distinct.size == occurrences.size
      }
  }

  /** Resolve selection ordinals through the admitted formal review and its issue identities.
    * Display text never establishes an occurrence, including on a recurring finding. */
  private[admission] def selectedReviewOccurrences(input: S.Request, review: S.Request,
      prior: GoalPhaseNativeReview.Prior, issues: GoalPhaseFixIssues.State,
      evidence: Vector[O.OwnerFindingEvidence], candidate: O.Snapshot, receipt: String): Option[Set[WorkflowDevelopmentController.OccurrenceKey]] = {
    import WorkflowDevelopmentController as C
    for {
      in <- Option(input)
      r <- Option(review)
      p <- Option(prior)
      state <- Option(issues)
      records <- Option(evidence)
      c <- Option(candidate)
      selected <- p.result.advisorySelection
      step <- in.stepIdentity
      if in.kind == "RepairStep" && r.kind == "ReviewStep" && r.instanceIdentity == in.instanceIdentity &&
        r.selectedPlan == in.selectedPlan && r.stepIdentity == in.stepIdentity && r.generation == p.generation &&
        r.candidate.contains(c) && r.checksReceipt.contains(receipt) && p.candidate == c &&
        p.checksReceipt == receipt && p.kind == "ReviewStep" && p.step.contains(step) &&
        p.result.outcome == "repair" && S.AdvisorySelection.valid(selected, p.result.findings.size)
      matches = records.collect { case e: O.ReviewFindingEvidence if e.reference == p.resultIdentity &&
        e.instanceIdentity.contains(in.instanceIdentity) && e.key.plan == in.selectedPlan.identity &&
        e.key.revision == in.selectedPlan.revision && e.key.phase == in.selectedPlan.phase &&
        e.key.repository == in.selectedPlan.repository && e.key.step.contains(step) &&
        e.key.kind == O.WorkKind.ReviewStep && e.key.generation == p.generation &&
        e.snapshot == c && e.checksReceipt == receipt && e.resultOutcome == "repair" => e }
      if matches.size == 1
      e = matches.head
      revision <- e.issuedRevision.filter(GoalPhaseRuntimeRepairControl.exact)
      occurrences <- e.occurrences
      if occurrences.size == p.result.findings.size && occurrences.map(_.ordinal).toSet ==
        (1 to p.result.findings.size).toSet && occurrences.flatMap(_.issueIdentity).distinct.size == occurrences.size
      chosen = occurrences.filter(o => selected.findingOrdinals.contains(o.ordinal))
      if chosen.size == selected.findingOrdinals.size && chosen.forall { o =>
        o.issueIdentity.exists(id => state.issues.count(i => i.identity == id && i.repository == in.selectedPlan.repository &&
          i.step == step && i.source == "REVIEW" && GoalPhaseFixIssues.unresolved(i) &&
          i.evidenceReference == p.resultIdentity) == 1)
      }
      if selected.evidenceReferences.forall(ref => ref == p.resultIdentity || ref == "this-review" || ref == receipt ||
        ref == in.instanceIdentity + "@" + revision)
    } yield chosen.map(o => C.OccurrenceKey(p.resultIdentity, revision, "findings[" + o.ordinal + "]", None, None)).toSet
  }

  /** The review report may identify competing approaches; only original changed,
    * owned paths and the exact admitted review/check references qualify. */
  private[admission] def selectedReviewApproaches(input: S.Request, review: S.Request,
      prior: GoalPhaseNativeReview.Prior, issues: GoalPhaseFixIssues.State,
      evidence: Vector[O.OwnerFindingEvidence], candidate: O.Snapshot, receipt: String): Option[Vector[S.AdvisoryApproach]] = for {
    active <- selectedReviewOccurrences(input, review, prior, issues, evidence, candidate, receipt)
    selection <- prior.result.advisorySelection
    approaches <- selection.competingApproaches
    context <- review.review
    step <- input.selectedPlan.steps.find(s => input.stepIdentity.contains(s.identity))
    if (selection.evidenceReferences.contains(prior.resultIdentity) || selection.evidenceReferences.contains("this-review")) && selection.evidenceReferences.contains(receipt) &&
      approaches.items.nonEmpty && approaches.items.map(_.findingOrdinal).toSet == selection.findingOrdinals.toSet &&
      approaches.items.forall(a => active.exists(_.findingRef == "findings[" + a.findingOrdinal + "]") &&
        (a.reviewReference == prior.resultIdentity || a.reviewReference == "this-review") && a.checksReference == receipt &&
        a.affectedPaths.forall(p => step.ownedPaths.contains(p) && context.changedPaths.contains(p))) &&
      approaches.items.groupBy(_.findingOrdinal).values.forall(rows => rows.size >= 2 &&
        rows.map(_.action).distinct.size == rows.size && rows.map(_.kind).distinct.size == rows.size)
  } yield approaches.items.map(a => if (a.reviewReference == "this-review") a.copy(reviewReference = prior.resultIdentity) else a)

  private[admission] enum SelectedReviewDecision { case Legacy, Deterministic, Ambiguous, DecisionNeeded }

  /** Classify only an owner-admitted repair, using its exact inventory and receipts. */
  private[admission] def selectedReviewDecision(input: S.Request, review: S.Request,
      prior: GoalPhaseNativeReview.Prior, issues: GoalPhaseFixIssues.State,
      evidence: Vector[O.OwnerFindingEvidence], inventory: WorkflowDevelopmentController.FindingInventory,
      candidate: O.Snapshot, receipt: String, checks: Vector[GoalPhaseRuntimeRepairControl.RequiredCheckEvidence],
      verifiedReview: Boolean): SelectedReviewDecision = {
    import WorkflowDevelopmentController as C
    import SelectedReviewDecision as D
    if (prior == null || prior.result == null || prior.result.advisorySelection == null) D.DecisionNeeded
    else if (prior.result.advisorySelection.isEmpty) D.Legacy
    else {
      val resolved = for {
        active <- selectedReviewOccurrences(input, review, prior, issues, evidence, candidate, receipt)
        pending <- input.repairDirective
        if verifiedReview && inventory != null && checks != null && checks.nonEmpty &&
          checks.forall(c => c != null && c.status == "satisfied" && c.candidate == C.Candidate(candidate.head, candidate.tree) &&
            c.planRevision == input.selectedPlan.revision && c.reference == receipt) &&
          pending.findings == prior.result.findings && active.nonEmpty
        originalEntries = inventory.findings.flatMap(_.occurrences.filter(o => active(o.key)))
        if originalEntries.size == active.size && originalEntries.forall(o =>
          o.conflictingIdentities.isEmpty && o.variants.size == 1)
        // This projection records the formal owner's closure-blocking repair verdict,
        // not a numerical severity. The saved inventory remains untouched.
        projected = C.findingInventory((inventory.findings.flatMap(_.occurrences) ++ inventory.unidentified)
          .flatMap(_.variants).map { value =>
            if (active(value.occurrence) && value.severity.isEmpty)
              value.copy(severity = Some("owner-review-repair-required")) else value
          })
        entries = projected.findings.flatMap(f => f.occurrences.filter(o => active(o.key)).map(f.key -> _))
        if entries.size == active.size && entries.map(_._2.key).toSet == active &&
          entries.forall { case (_, o) => !o.incomplete && o.conflictingIdentities.isEmpty &&
            o.variants.nonEmpty && o.variants.forall(v => v.sourceRefs.contains(prior.resultIdentity)) }
        binding = C.Candidate(candidate.head, candidate.tree)
        grounds = entries.map { case (key, occurrence) => C.Ground(key, occurrence.key, binding,
          input.selectedPlan.revision, prior.resultIdentity, C.GroundKind.RequiredFailure) }
        acceptance = prior.result.acceptance.map(report => GoalPhaseRuntimeRepairControl.AcceptanceEvidence(
          binding, input.selectedPlan.revision, prior.resultIdentity, report))
        assessment <- GoalPhaseRuntimeRepairControl.assessFindingsC(input.selectedPlan, input.kind, projected,
          binding, active, grounds, acceptance, checks).toOption
      } yield assessment
      resolved match {
        case Some(a) if !a.evidenceIncomplete && a.decisionReasons.isEmpty && a.proposals.nonEmpty &&
            a.proposals.forall(_.disposition == C.Disposition.CURRENT) =>
          if (prior.result.advisorySelection.exists(_.competingApproaches.nonEmpty)) {
            if (selectedReviewApproaches(input, review, prior, issues, evidence, candidate, receipt).nonEmpty) D.Ambiguous
            else D.DecisionNeeded
          } else D.Deterministic
        case Some(a) if !a.evidenceIncomplete && a.unidentified.isEmpty && a.missingActiveOccurrences.isEmpty &&
            a.missingEdges.isEmpty && a.disputedEdges.isEmpty &&
            a.requiredChecks.forall(_.status == "satisfied") &&
            a.proposals.exists(_.disposition == C.Disposition.UNDECIDED) => D.Ambiguous
        case _ => D.DecisionNeeded
      }
    }
  }

  /** Only a declared classification judgment and an admitted same-candidate
    * Review assessment can select the finding-advisory purpose. */
  private[admission] def routineJudgmentDeclared(input: S.Request): Boolean = {
    import GoalPhaseWorkClassification as C
    Option(input).flatMap(w => C.selectedClassification(w.kind, w.stepIdentity, w.selectedPlan))
      .flatMap(_.taxonomy).exists(t => t.purpose == C.Purpose.JUDGMENT && t.taskForm == C.TaskForm.CLASSIFICATION_JUDGMENT)
  }
  private[admission] def routineJudgmentScope(input: S.Request, reviewInput: S.Request,
      prior: GoalPhaseNativeReview.Prior, candidate: O.Snapshot, receipt: String): Boolean = {
    import GoalPhaseWorkClassification as C
    val assessment = Option(prior).flatMap(p => Option(p.result).flatMap(r => Option(r.contextAssessment).flatten))
    routineJudgmentDeclared(input) && input != null && reviewInput != null && prior != null && reviewInput.kind == "ReviewStep" &&
      reviewInput.instanceIdentity == input.instanceIdentity && reviewInput.selectedPlan == input.selectedPlan &&
      reviewInput.stepIdentity == input.stepIdentity && candidate != null &&
      reviewInput.candidate.contains(candidate) && reviewInput.checksReceipt.contains(receipt) &&
      prior.candidate == candidate && prior.checksReceipt == receipt &&
      C.admitAssessmentC(reviewInput, assessment).isSuccess && assessment.exists(a =>
        a.missingEvidence.isEmpty && Set(C.ContextSufficiency.SELF_CONTAINED,
          C.ContextSufficiency.STATICALLY_RESOLVABLE)(a.sufficiency))
  }

  /** The owner already assigned these review findings to this repair. Classify
    * them as CURRENT without asking another strategy or changing authority. */
  private[admission] def routineAssignedReview(input: S.Request, prior: GoalPhaseNativeReview.Prior,
      pending: O.RepairDirective, issues: GoalPhaseFixIssues.State,
      evidence: Vector[O.OwnerFindingEvidence], candidate: O.Snapshot, receipt: String): Boolean = {
    if (input == null || prior == null || pending == null || issues == null || evidence == null ||
        input.kind != "RepairStep" || input.strategyContext.exists(c =>
          c.taskSpecification.nonEmpty || c.takeOverReason.nonEmpty) || input.stepIdentity.isEmpty || candidate == null ||
        input.candidate.nonEmpty || input.checksReceipt.nonEmpty || input.review.isEmpty || input.repairDirective != Some(pending) || !input.issues.contains(issues)) false
    else {
      val step = input.selectedPlan.steps.find(_.identity == input.stepIdentity.get)
      val active = issues.issues.filter(i => i.repository == input.selectedPlan.repository &&
        i.step == input.stepIdentity.get && GoalPhaseFixIssues.unresolved(i))
      val occurrenceIds = evidence.collect { case value: O.ReviewFindingEvidence
        if value.reference == prior.resultIdentity => value.occurrences.toVector.flatten.flatMap(_.issueIdentity) }.flatten
      step.exists { selected =>
        prior.candidate == candidate && prior.checksReceipt == receipt &&
          active.nonEmpty && active.forall(i => i.source == "REVIEW" && i.evidenceReference == prior.resultIdentity) &&
          active.map(_.identity).distinct.size == active.size &&
          active.map(_.summary).toSet == pending.findings.toSet && prior.result.findings.toSet == pending.findings.toSet &&
          occurrenceIds.toSet == active.map(_.identity).toSet &&
          advisoryReviewObservationBound(prior, GoalPhaseRuntimeRepairControl.Observation("routine", prior.resultIdentity,
            prior.result.findings.toSet), evidence, issues.issues, input.instanceIdentity, input.selectedPlan, selected, "routine")
      }
    }
  }

  private[admission] def diagnosticToolProgress(tool: Option[String], before: GoalPhaseNativeValidation.Payload,
    after: GoalPhaseNativeValidation.Payload): Boolean =
    tool.exists(Set("metals", "scalafix")) && ScalaMetalsProcess.fewerCompilerErrors(before, after)

  /** Reconstruct the captured strategic input at its own wire-version boundary.
    * This is read-only; a match neither resolves an attempt nor issues work. */
  private[admission] def retainedStrategicRequestC(raw: io.circe.Json,
    rebuild: Boolean => Consequence[S.Request]): Consequence[S.Request] = for {
    saved <- S.inputCodec.decode(raw).fold(F.invalid, Consequence.success)
    expected <- rebuild(raw.hcursor.get[String]("schemaVersion")
      .contains("sm-workflow.goal-phase-native-work-request.v8"))
    compatible = if (saved.repairToolEvidence.isEmpty) expected.copy(repairToolEvidence = None) else expected
    _ <- if (saved.copy(operatingProfile = None) == compatible) Consequence.unit
      else F.invalid("strategic attempt crosses its actual semantic frontier")
  } yield saved

  private[admission] def walkC[S, A](start: S)(visit: S => Consequence[Either[S, A]]): Consequence[A] = {
    @scala.annotation.tailrec
    def _loop_(state: S): Consequence[A] = visit(state) match {
      case Consequence.Success(Left(next)) => _loop_(next)
      case Consequence.Success(Right(result)) => Consequence.success(result)
      case Consequence.Failure(conclusion) => Consequence.Failure(conclusion)
    }
    _loop_(start)
  }
  /** As walkC, and keeps the last state that was reached before a failure. */
  private[admission] def walkFrontier[S, A](start: S)(visit: S => Consequence[Either[S, A]]): (S, Consequence[A]) = {
    @scala.annotation.tailrec
    def _loop_(state: S): (S, Consequence[A]) = visit(state) match {
      case Consequence.Success(Left(next)) => _loop_(next)
      case Consequence.Success(Right(result)) => state -> Consequence.success(result)
      case Consequence.Failure(conclusion) => state -> Consequence.Failure(conclusion)
    }
    _loop_(start)
  }
  /** Only a refused replay asks for an assessment, and its refusal stays first.
    * A command prints one cause only, so the refusal also carries the text of the
    * assessment as a property. Its message and classification are unchanged. */
  private[admission] def assessRefusal[S, A](outcome: (S, Consequence[A]))(
    assess: S => Consequence[org.goldenport.Conclusion]): Consequence[A] = outcome match {
    case (last, Consequence.Failure(refusal)) => Consequence.Failure(assess(last).toOption.fold(refusal) { value =>
      val observation = refusal.observation
      refusal.copy(observation = observation.copy(cause = observation.cause.addFacet(
        Descriptor.Facet.Properties(Map("sessionReconstruction" -> value.displayMessage)))),
        previous = Some(value.copy(previous = refusal.previous)))
    })
    case (_, result) => result
  }
  val closingType = StateMachineResultTypeReference("GoalPhaseWorkSubmissionResult")
  /** Project selected checks from the typed retained capture, preserving nonstarts. */
  private[admission] def validationObservations(payload: GoalPhaseNativeValidation.Payload,
    reference: String): Vector[Metrics.ValidationObservation] = {
    payload.selected.filterNot(_.carLint).flatMap { check =>
        val kind = check.kind match {
          case WorkflowSbtValidation.Kind.Compile => Some("compile")
          case WorkflowSbtValidation.Kind.Test if check.testScope.contains("admission") => Some("admission")
          case WorkflowSbtValidation.Kind.Test => Some("full")
          case WorkflowSbtValidation.Kind.TestOnly => Some("test-only")
          case WorkflowSbtValidation.Kind.FixCheck => Some("fix-check")
          case _ => None
        }
        kind.map { name =>
          val attempts = (payload.stopped ++ payload.receipts).filter(_.identity == check.identity)
          val terminal = payload.receipts.find(_.identity == check.identity)
          val stopped = payload.stopped.reverseIterator.find(r => r.identity == check.identity &&
            r.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.NotExecuted))
          val result = terminal.orElse(stopped)
          val started = if (attempts.flatMap(_validation_process).exists(value =>
            !Set("not-started", "launch-failed", "termination-unconfirmed")(value._1))) Some(true)
            else if (attempts.exists(_.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.NotExecuted))) Some(false) else None
          val outcome = result.flatMap(_.sbt).map(_.outcome) match {
            case Some(WorkflowSbtValidation.Outcome.Succeeded | WorkflowSbtValidation.Outcome.AdmissionEmpty) => "succeeded"
            case Some(WorkflowSbtValidation.Outcome.Failed) => "failed"
            case Some(WorkflowSbtValidation.Outcome.Unverified) if terminal.flatMap(_.sbt).exists(f => WorkflowSbtValidation.formalTestFailure(f.reason)) => "failed"
            case Some(WorkflowSbtValidation.Outcome.NotExecuted) => "not-executed"
            case _ => "unknown"
          }
          val inventory = terminal.flatMap { receipt => for {
            retained <- receipt.sbt.flatMap(_.admissionInventory)
            if receipt.managedSbt.exists(ref => ref.intent.target.testScope == SbtTestScope.Admission &&
              ref.stdoutComplete && ref.stderrComplete && RepositorySyncNativeMergeValidation.storedProductOutputValid(receipt)) ||
              receipt.processObservation.exists(process =>
                WorkflowSbtValidation.admissionInventory(process, SbtAdmissionTestReport.assess(process)).contains(retained))
          } yield retained }
          Metrics.ValidationObservation(reference + ":" + check.identity, name, started, outcome,
            result.flatMap(_.sbt).flatMap(_.reason).orElse(Option.when(terminal.isEmpty)(stopped).flatten.map(_.termination)), inventory.map(_.candidates), inventory.map(_.selected), inventory.map(_.coverage))
        }
      }
  }

  private def _validation_process(receipt: RepositorySyncNativeMergeValidation.Receipt): Option[(String, Long)] =
    receipt.managedSbt.map(ref => ref.termination -> ref.elapsedMillis).orElse(
      receipt.processObservation.orElse(receipt.carLint.map(_.process)).map(process =>
        WorkflowSbtCapture.termination(process) -> process.elapsedMillis))

  /** Hashes prove only the final write to each path, not survival of earlier
    * intermediate edits. Returning to any prior state is not a retained write. */
  private[admission] def retainedRepairApplications(applications: Vector[Vector[ByteChange]],
    acceptedHashes: Map[String, String]): Set[Int] = {
    val indexed = applications.zipWithIndex.flatMap { case (changes, application) =>
      changes.zipWithIndex.map { case (change, index) => (application, index, change) }
    }
    val proven = indexed.groupBy(_._3.path).values.flatMap { entries =>
      val edits = entries.map(_._3)
      val last = entries.last
      Option.when(edits.forall(_.valid) &&
        edits.zip(edits.drop(1)).forall { case (earlier, later) => earlier.after == later.before } &&
        acceptedHashes.get(last._3.path).contains(last._3.after) &&
        !edits.map(_.before).contains(last._3.after))(last._1 -> last._2)
    }.toSet
    applications.indices.filter { application =>
      applications(application).nonEmpty && applications(application).indices.forall(index =>
        proven.contains(application -> index))
    }.toSet
  }
  /** The direction is authenticated by native cursor walking. A retained
    * failure supplies repair context only, never validation of its successor. */
  private[admission] def sourceCheckFailureMatches(direction: GoalPhaseDependencySourceRevision.Direction,
    failure: S.CheckFailureContext): Boolean =
    S.admitCheckFailureContextC(failure).isSuccess && failure.validation.step == direction.target.step &&
      (failure.validation.dependency.exists(capture => capture.admission == direction.target.predecessor &&
        capture.session == direction.target.sessionId && (capture.plan == ContextReference(direction.target.plan.identity,
          direction.target.plan.revision) || direction.target.canonicalOrigin.exists(o =>
          o.originalDirection.exists(d => capture.plan == ContextReference(d.target.plan.identity, d.target.plan.revision)) ||
            direction.target.predecessor.acceptedPrefix.exists(_.plan == capture.plan))) && capture.primaryBase == direction.target.primaryBase) ||
        failure.validation.dependencySource.exists(capture => GoalPhaseDependencySourceRevision.captureValid(capture) &&
          (capture.direction == direction || direction.target.canonicalOrigin.exists(o =>
            o.previousDirection.orElse(o.originalDirection).contains(capture.direction))) &&
          capture.sessionId == direction.target.sessionId &&
          (capture.plan == ContextReference(direction.target.plan.identity, direction.target.plan.revision) ||
            direction.target.canonicalOrigin.exists(o => o.previousDirection.orElse(o.originalDirection).exists(d =>
              capture.plan == ContextReference(d.target.plan.identity, d.target.plan.revision))) ||
            capture.planSelection.nonEmpty) &&
          capture.primaryBase == direction.target.primaryBase && capture.step == direction.target.step))

  /** Constructed only while walking genuine accepted native closures. Decoding
    * an Admission never creates this ephemeral authority. */
  final case class AcceptedDependency private[GoalPhaseNativeWorkContinuation](
    capture: GoalPhaseDependencyValidation.Capture, closureRevision: String)
  final case class AcceptedSourceDependency private[GoalPhaseNativeWorkContinuation](
    capture: GoalPhaseDependencySourceRevision.Capture, closureRevision: String)
  final case class AcceptedDevelopmentSelection private[GoalPhaseNativeWorkContinuation](
    reference: ContextReference, session: String, plan: O.Plan, base: O.Snapshot,
    step: String, generation: Long, recordRevision: Long)
  final case class HistoricalPhaseDependency private[GoalPhaseNativeWorkContinuation](
    source: R.Payload, validation: GoalPhaseNativeValidation.Saved, review: S.Request,
    returned: ContinuationResult[S.Result], completion: InstanceRecord, repairGeneration: Long) {
    def capture: GoalPhaseDependencyValidation.Capture = source.capture.get
  }
  private[GoalPhaseNativeWorkContinuation] final case class LegacyAdmission(session: String, plan: ContextReference, step: String,
    generation: Long, primaryBase: O.Snapshot, completionRevision: Long,
    admission: GoalPhaseDependencyValidation.Admission)
  final class DependencyChain private[GoalPhaseNativeWorkContinuation](val accepted: Vector[AcceptedDependency],
    private[GoalPhaseNativeWorkContinuation] val _legacy: Vector[LegacyAdmission],
    val acceptedSources: Vector[AcceptedSourceDependency] = Vector.empty,
    val activePhaseCapture: Option[GoalPhaseDependencyValidation.Capture] = None,
    val activePhaseSource: Option[R.Payload] = None,
    val historicalPhase: Vector[HistoricalPhaseDependency] = Vector.empty,
    val developmentSelections: Vector[AcceptedDevelopmentSelection] = Vector.empty) {
    import GoalPhaseDependencyValidation as V
    private def _same(a: V.Binding, b: V.Binding): Boolean =
      a.requester == b.requester && a.dependency == b.dependency && a.root == b.root &&
        a.branch == b.branch && a.base == b.base
    private def _prior(binding: V.Binding): Vector[AcceptedDependency] =
      accepted.takeWhile(_.capture.step != binding.step).filter(a =>
        a.capture.admission.binding.dependency.identity == binding.dependency.identity ||
          a.capture.admission.binding.dependency.repository == binding.dependency.repository ||
          a.capture.admission.binding.dependency.workspace == binding.dependency.workspace ||
          a.capture.admission.binding.root == binding.root)
    def anchorC(binding: V.Binding): Consequence[Option[V.AcceptedPrefix]] = {
      val previous = _prior(binding)
      if (!V.bindingValid(binding) || previous.exists(a => !_same(a.capture.admission.binding, binding)))
        V.invalid("accepted dependency prefix crosses its Component, repository, workspace, root, branch or original base")
      else Consequence.success(previous.lastOption.map { last =>
        V.AcceptedPrefix(V.acceptedPrefixSchema, last.capture.session, last.capture.plan, last.capture.step,
          last.closureRevision, last.capture.candidate, previous.flatMap(_.capture.changedPaths).distinct)
      })
    }
    def resolveC(admission: V.Admission): Consequence[Unit] = for {
      anchor <- anchorC(admission.binding)
      _ <- if (V.admissionValid(admission) && (admission.acceptedPrefix == anchor ||
          (admission.acceptedPrefix.isEmpty && _legacy.exists(_.admission == admission))) &&
          accepted.find(_.capture.step == admission.binding.step).forall(_.capture.admission == admission)) Consequence.unit
        else V.invalid("admission has a missing, forged, skipped or crossed accepted native prefix")
    } yield ()
    private def _capture_generation_admitted(legacy: LegacyAdmission, capture: V.Capture): Boolean =
      legacy.generation == capture.generation || developmentSelections.exists(selection =>
        selection.session == legacy.session && ContextReference(selection.plan.identity, selection.plan.revision) == legacy.plan &&
          selection.base == legacy.primaryBase && selection.step == legacy.step &&
          selection.generation > legacy.generation && selection.generation <= capture.generation &&
          selection.recordRevision > legacy.completionRevision && BigInt(capture.sourceRevision) >= selection.recordRevision)
    def captureC(capture: V.Capture): Consequence[Unit] = for {
      _ <- resolveC(capture.admission)
      _ <- if (V.captureValid(capture) && accepted.find(_.capture.step == capture.step).forall(_.capture == capture) &&
          (!capture.step.startsWith("phase:") || (activePhaseCapture.contains(capture) &&
            activePhaseSource.exists(p => R.payloadValid(p) && p.capture.contains(capture))) ||
            historicalPhase.exists(p => _historical_valid(p) && p.source.capture.contains(capture))) &&
          (capture.admission.acceptedPrefix.nonEmpty || _legacy.exists(e => e.admission == capture.admission &&
            e.session == capture.session && e.plan == capture.plan && e.step == capture.step &&
            _capture_generation_admitted(e, capture) && e.primaryBase == capture.primaryBase &&
            BigInt(capture.sourceRevision) >= e.completionRevision)) &&
          _prior(capture.admission.binding).forall(a => a.capture.session == capture.session &&
            a.capture.plan == capture.plan && a.capture.primaryBase == capture.primaryBase) &&
          (capture.admission.acceptedPrefix.nonEmpty || _prior(capture.admission.binding).forall(a =>
            a.capture.admission.acceptedPrefix.isEmpty && a.capture.admission.binding.base == capture.admission.binding.base &&
              a.capture.candidate == capture.candidate && a.capture.changedPaths == capture.changedPaths &&
              a.capture.diff == capture.diff))) Consequence.unit
        else V.invalid("dependency capture crosses its accepted Session, Plan, primary base or native candidate")
    } yield ()
    private def _historical_valid(proof: HistoricalPhaseDependency): Boolean =
      R.payloadValid(proof.source) && proof.source.capture.nonEmpty &&
        proof.validation.payload.dependency == proof.source.capture &&
        proof.validation.payload.outcome.contains("passed") &&
        GoalPhaseNativeValidation.successful(proof.validation.payload.receipts, proof.validation.payload.selected) &&
        proof.validation.payload.candidate == proof.source.primary &&
        proof.review.kind == "ReviewPhase" && proof.review.stepIdentity.isEmpty &&
        proof.review.instanceIdentity == proof.source.session &&
        ContextReference(proof.review.selectedPlan.identity, proof.review.selectedPlan.revision) == proof.source.plan &&
        proof.review.originalBase == proof.source.base && proof.review.generation == proof.source.generation &&
        proof.review.candidate.contains(proof.source.primary) &&
        proof.returned.result.value.outcome == "repair" && proof.returned.result.value.findings.nonEmpty &&
        proof.completion.identity.value == proof.source.session &&
        proof.completion.revision.value > proof.validation.record.revision.value &&
        proof.completion.currentProgression.contains(ProgressionReference("phase.Repair")) &&
        proof.repairGeneration > proof.source.generation
    /** Only the retained native review-completion branch can construct this proof.
      * The current primary receives no old primary checks or success claim. */
    def historicalPhaseC(binding: Option[V.Binding], session: String, plan: O.Plan, base: O.Snapshot,
      generation: Long, candidate: GoalPhaseNativeCandidate.Saved): Consequence[Unit] = for {
      _ <- if (historicalPhase.nonEmpty && historicalPhase.forall(p => _historical_valid(p) &&
          binding.contains(p.capture.admission.binding) && p.capture.session == session &&
          p.capture.plan == ContextReference(plan.identity, plan.revision) && p.capture.primaryBase == base &&
          generation >= p.repairGeneration && generation > p.capture.generation &&
          BigInt(candidate.payload.sourceRevision) >= p.completion.revision.value &&
          candidate.record.revision.value > p.completion.revision.value &&
          candidate.payload.step == p.capture.step && candidate.payload.dependency.isEmpty &&
          candidate.payload.dependencySourceCapture.isEmpty)) Consequence.unit
        else V.invalid("historical phase validation crosses its exact binding or actual later repair/candidate lineage")
      _ <- historicalPhase.foldLeft(Consequence.unit)((prior, p) => prior.flatMap(_ => captureC(p.capture)))
    } yield ()
    def sourceC(direction: GoalPhaseDependencySourceRevision.Direction): Consequence[Unit] = {
      if (!GoalPhaseDependencySourceRevision.directionValid(direction)) V.invalid("invalid dependency source direction")
      else if (direction.target.canonicalOrigin.nonEmpty) {
        val target = direction.target
        val original = target.canonicalOrigin.get.originalDirection
        val earlier = target.canonicalOrigin.get.acceptedSourcePrefix
        original.map(d => if (earlier.isEmpty) sourceC(d) else _source_prefix(d.target.sourceRevision).sourceC(d))
          .getOrElse(resolveC(target.predecessor)).flatMap { _ =>
          if (target.ancestors == accepted.map(a => GoalPhaseDependencySourceRevision.Ancestor(a.capture, a.closureRevision)) &&
              original.forall(d => d.target.predecessor == target.predecessor &&
                (if (earlier.nonEmpty) target.ancestors.startsWith(d.target.ancestors) else d.target.ancestors == target.ancestors)) &&
              earlier.forall(prefix => acceptedSources.exists(a => _accepted_source_prefix(a) == prefix &&
                original.contains(a.capture.direction) && a.capture.primaryBase == target.primaryBase)))
            Consequence.unit
          else V.invalid("canonical source crosses its retained original dependency lineage")
        }
      }
      else {
        val target = direction.target
        resolveC(target.predecessor).flatMap { _ =>
      if (
          target.ancestors == accepted.map(a => GoalPhaseDependencySourceRevision.Ancestor(a.capture, a.closureRevision)) &&
          (target.predecessor.acceptedPrefix.nonEmpty || _legacy.exists(e => e.admission == target.predecessor && e.session == target.sessionId &&
            e.plan == ContextReference(target.plan.identity, target.plan.revision) && e.step == target.step &&
            e.primaryBase == target.primaryBase && e.completionRevision <= target.sourceRevision.toLong)) &&
          acceptedSources.filter(previous => BigInt(previous.closureRevision) <= BigInt(target.sourceRevision))
            .forall(previous => previous.capture.direction == direction ||
            target.publishedOrigin.exists(_.historical.candidate.dependencySourceCapture.exists(old =>
              previous.capture.direction == old.direction)))) Consequence.unit
      else V.invalid("revised dependency has no actual retained predecessor and accepted native lineage")
        }
      }
    }
    private def _source_prefix(revision: String): DependencyChain = new DependencyChain(
      accepted.filter(a => BigInt(a.closureRevision) <= BigInt(revision)),
      _legacy.filter(value => BigInt(value.completionRevision) <= BigInt(revision)),
      acceptedSources.filter(a => BigInt(a.closureRevision) <= BigInt(revision)),
      developmentSelections = developmentSelections.filter(value => BigInt(value.recordRevision) <= BigInt(revision)))
    private def _accepted_source_prefix(value: AcceptedSourceDependency): CanonicalSource.AcceptedSourcePrefix =
      CanonicalSource.AcceptedSourcePrefix(ContextReference(value.capture.sessionId, value.capture.sourceRevision),
        ContextReference(value.capture.sessionId, value.closureRevision), value.capture.step,
        value.capture.direction.directive, value.capture.scope.flatMap(_.consumptionDirection).map(_.directive))
    /** Authentication comes from actual accepted closures in this private chain. */
    def acceptedSourcePrefixC(original: Option[GoalPhaseDependencySourceRevision.Direction],
      previous: Option[GoalPhaseDependencySourceRevision.Direction], session: String, controller: O.State,
      frontier: String): Consequence[Option[CanonicalSource.AcceptedSourcePrefix]] = original match {
      case None => Consequence.success(None)
      case Some(direction) if controller.plan.steps.lift(controller.cursor).exists(_.identity == direction.target.step) =>
        Consequence.success(None)
      case Some(direction) =>
        val matches = acceptedSources.filter(a => a.capture.direction == direction &&
          a.capture.scope.flatMap(_.consumptionDirection) == previous && a.capture.sessionId == session &&
          a.capture.primaryBase == controller.base && controller.completed.exists(_.step == a.capture.step) &&
          BigInt(a.closureRevision) <= BigInt(frontier))
        matches match {
          case Vector(value) => _source_prefix(value.capture.sourceRevision).sourceCaptureC(value.capture)
            .map(_ => Some(_accepted_source_prefix(value)))
          case _ => V.invalid("earlier source direction has no unique authenticated accepted native closure")
        }
    }
    def sourceCaptureC(capture: GoalPhaseDependencySourceRevision.Capture): Consequence[Unit] =
      _source_prefix(capture.direction.target.sourceRevision).sourceC(capture.direction).flatMap { _ =>
        val selected = GoalPhaseDependencySourceRevision.captureValid(capture) && capture.planSelection.forall(reference => developmentSelections.exists(value =>
          value.reference == reference && value.session == capture.sessionId &&
            ContextReference(value.plan.identity, value.plan.revision) == capture.plan && value.base == capture.primaryBase &&
            value.step == capture.step && value.generation <= capture.generation &&
            value.recordRevision <= capture.sourceRevision.toLong &&
            value.recordRevision > capture.direction.target.pendingRevision.toLong))
        if (GoalPhaseDependencySourceRevision.captureValid(capture) && selected &&
            acceptedSources.find(_.capture.step == capture.step).forall(_.capture == capture)) Consequence.unit
        else V.invalid("source capture differs from its accepted native closure")
      }
    /** Lookup is authority only because the private-constructor chain is built
      * while traversing an actual admitted managed reconstruction receipt. */
    def developmentSelectionC(plan: O.Plan, session: String, base: O.Snapshot, step: String,
      generation: Long, sourceRevision: String): Consequence[ContextReference] =
      developmentSelections.findLast(value => value.plan == plan && value.session == session && value.base == base &&
        value.step == step && value.generation <= generation && sourceRevision.toLongOption.exists(_ >= value.recordRevision))
        .map(value => Consequence.success(value.reference))
        .getOrElse(V.invalid("source capture has no matching actual common Plan selection"))
  }
  private type ReviewPacket =
    Either[NativeReviewAttempt.Outcome, (org.simplemodeling.textus.smworkflow.value.GoalPhaseApiReviewInput, String, Int)]
  /** `selected` is the evidence of a package that was made from it. `decision` is kept with the attempt. */
  private final case class ReviewInput(packet: ReviewPacket, selected: Option[ReviewEvidenceSelection.Prepared] = None,
    decision: Option[io.circe.Json] = None, evidence: Option[GoalPhaseApiReview.SelectedReview] = None,
    request: Option[org.simplemodeling.textus.smworkflow.value.GoalPhaseApiReviewInput] = None)
  private val _empty_dependency_chain = new DependencyChain(Vector.empty, Vector.empty)
  private final case class Prepared(source: F.Session, input: S.Request,
    intent: Option[WorkflowInstanceAtomicTransitionV1.SuspensionIntent], pending: InstanceRecord,
    work: WorkflowInteraction[S.Request, Nothing], controller: O.State,
    candidate: Option[GoalPhaseNativeCandidate.Saved], documentpolicy: Option[P.Policy] = None,
    findings: N.State = N.State(),
    dependencyApprovals: Vector[GoalPhaseDependencyValidation.Approval] = Vector.empty,
    dependencyAdmission: Option[GoalPhaseDependencyValidation.Admission] = None,
    dependencyBinding: Option[GoalPhaseDependencyValidation.Binding] = None,
    dependencyChain: DependencyChain = _empty_dependency_chain,
    dependencySourceDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    validation: Option[GoalPhaseNativeValidation.Saved] = None,
    reviewContext: Option[GoalPhaseNativeReview.Context] = None,
    stepReviewReason: Option[String] = None,
    consumptionDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    sourcehistoryfailedrepair: Option[T.Observed] = None,
    projectedpaths: Option[Vector[String]] = None,
    adoptedDeferral: Vector[GoalPhaseFixIssues.AdoptedDeferral] = Vector.empty,
    metricRepairCandidate: Option[RepairCandidate] = None,
    metricRetainedRepairs: Vector[RepairCandidate] = Vector.empty,
    operations: Comparison.NativeOperations = Comparison.NativeOperations(),
    nativeReview: Option[GoalPhaseNativeReviewAttempt.Retained] = None,
    nativeProgramRepair: Option[ProgramRepair.Progress] = None,
    compilerNoSendReason: Option[String] = None,
    repairPlanning: Option[(GoalPhaseRepairPlanningContinuation.Proof, Vector[String])] = None,
    suspendedReviewResult: Option[ContextReference] = None, usedReviewFollowups: Set[String] = Set.empty,
    lastSemanticResult: Option[(S.Request, ContinuationResult[S.Result])] = None,
    reviewMaterial: Option[GoalPhaseReviewMaterial.Selection] = None,
    revieworigincandidate: Option[GoalPhaseNativeCandidate.Saved] = None)
  private final case class AppliedRepair(identity: String, tool: Option[String], origin: String,
    changes: Vector[ByteChange], sources: Vector[String])
  private final case class RepairCandidate(snapshot: O.Snapshot, step: String, applications: Vector[AppliedRepair],
    validation: Option[String] = None, commit: Option[String] = None,
    zeroBatches: Vector[GoalPhaseNativeScalaCleanup.ZeroBatchObservation] = Vector.empty)
  private final case class AdvisoryOrigin(step: Int, scope: String, sequence: String, trigger: String)
  private final case class AdvisoryRepair(request: S.Request, result: S.Result, resultReference: String)
  private final case class ReservedAlternative(attempt: GoalPhaseStrategicTaskDesign.AdvisoryAttempt,
    original: O.RepairDirective, selected: O.RepairDirective, generation: Long,
    repairs: Int, ordinaryRepairs: Int, step: String, checks: Vector[GoalPhaseNativeValidation.Check],
    baselineIssues: Vector[String], existingIssues: Vector[String])

  private final case class Cursor(from: InstanceRecord, controller: O.State,
    documents: Option[D.Bound], candidate: Option[GoalPhaseNativeCandidate.Saved],
    validation: Option[GoalPhaseNativeValidation.Saved],
    lastresult: Option[(S.Request, ContinuationResult[S.Result])],
    decisioncontext: Option[S.DecisionContext], progress: Option[P.Projection] = None,
    documentpolicy: Option[P.Policy] = None, issues: Option[GoalPhaseFixIssues.State] = None,
    lastReleaseFull: Option[GoalPhaseNativeValidation.Saved] = None,
    releasecommitreceipt: Option[GoalPhaseNativeReleaseClosure.Saved] = None,
    findings: N.State = N.State(), recordingCandidate: Option[C.Saved] = None,
    adoptedDeferral: Vector[GoalPhaseFixIssues.AdoptedDeferral] = Vector.empty,
    stepEvidenceDeferrals: Vector[(ContextReference, String, Vector[GoalPhaseFixIssues.Disposition])] = Vector.empty,
    priorReviews: Vector[GoalPhaseNativeReview.Prior] = Vector.empty,
    advisoryReviewWindow: Vector[GoalPhaseNativeReview.Prior] = Vector.empty,
    reviewFollowupActions: Set[(String, O.Snapshot, String)] = Set.empty,
    reviewEvidence: Option[(String, GoalPhaseReviewEvidenceRecovery.Request)] = None,
    reviewTestOrigin: Option[GoalPhaseNativeValidation.Saved] = None,
    deferredReviewTestGeneration: Option[Long] = None,
    interveningReview: Option[GoalPhaseNativeReview.InterveningEvidence] = None,
    completedCandidates: Vector[GoalPhaseNativeCandidate.Payload] = Vector.empty,
    adoptedDocumentRevisions: Vector[GoalPhaseRepairPlanningContinuation.AdoptedDocumentRevision] = Vector.empty,
    protectedHistoryReviews: Vector[HistoryReview.Qualification] = Vector.empty,
    documentInventoryRevision: Option[GoalPhaseNativeDocumentPlan.InventoryRevision] = None,
    inspectionSource: Option[InstanceRecord] = None,
    sourceHistoryRecoveryConsumed: Boolean = false,
    consumedhistorysubjects: Set[ContextReference] = Set.empty,
    sourceHistoryRecovery: Option[GoalPhaseSourceHistoryRecovery.RecoveryTarget] = None,
    sourceHistoryContinuation: Option[GoalPhaseSourceHistoryRecovery.RecoveryTarget] = None,
    sourceHistoryNormalization: Option[GoalPhaseSourceHistoryNormalization.Saved] = None,
    sourceHistoryAutomatic: Option[T.Saved] = None,
    sourcehistoryfailedrepair: Option[T.Observed] = None,
    sourceHistoryNormalizationContinuation: Option[GoalPhaseSourceHistoryNormalization.Target] = None,
    closureSource: Option[InstanceRecord] = None,
    candidateObservation: Option[GoalPhaseCandidateRecovery.RecoveryTarget] = None,
    candidateObservationContinuation: Option[GoalPhaseCandidateObservationContinuation.Target] = None,
    initialSourceLineage: Option[GoalPhaseDependencySourceRevision.InitialLineage] = None,
    wholePhaseCandidateRecovery: Option[GoalPhaseWholePhaseCandidateRecovery.Target] = None,
    completionDirection: Option[GoalPhaseCompletionPolicyAdoption.Direction] = None,
    legacyClosure: Option[GoalPhaseNativeRepositoryClosure.Payload] = None,
    repositoryFrontier: Option[InstanceRecord] = None,
    dependencyApprovals: Vector[GoalPhaseDependencyValidation.Approval] = Vector.empty,
    dependencyDecisions: Vector[S.DecisionContext] = Vector.empty,
    dependencyLineage: AL.State = AL.State(),
    dependencyAdmission: Option[GoalPhaseDependencyValidation.Admission] = None,
    completedDependencies: Vector[GoalPhaseNativeValidation.Payload] = Vector.empty,
    validationRepair: Option[(GoalPhaseValidationRepairAdoption.Source, GoalPhaseValidationRepairAdoption.Direction)] = None,
    emptySupplementalRepair: Option[GoalPhaseFailedPhaseRepairAdoption.Target] = None,
    initialPhaseRepair: Option[J.Saved] = None,
    stepTestReportRepair: Option[U.Saved] = None,
    dependencyChain: DependencyChain = _empty_dependency_chain,
    dependencySourceDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    repairWindow: Option[GoalPhaseRepairProgress.WindowContinuation] = None,
    diagnoses: Vector[IncrementalSbtDiagnosisRepair.Prior] = Vector.empty,
    consumptionDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    phaseInventory: Option[K.Saved] = None, deferredHuman: Option[K.Deferred] = None,
    reopenedPlanning: Option[H.Input] = None,
    stepReviewRequest: Option[GoalPhaseStepReviewRequest.Requested] = None,
    issuedStepReviews: Set[(String, Long)] = Set.empty,
    metricProfiles: Vector[GoalPhaseOperatingProfiles.Capture] = Vector.empty,
    metricRequests: Vector[GoalPhaseWorkComparison.NativeWork] = Vector.empty,
    dependencyWorks: Vector[ManagedDevelopmentRuntime.CompletedDependencyWork] = Vector.empty,
    providerFailures: Vector[GoalPhaseProviderTakeover.Failure] = Vector.empty,
    releaseDependency: Option[R.Progress] = None,
    prerequisiteRecovery: Option[GoalPhasePrerequisitePublicationRecovery.Progress] = None,
    prerequisiteUnknownDirection: Option[W.Saved] = None,
    prerequisiteWaitSource: Option[W.SourceProgress] = None,
    primaryPublicationDirections: Vector[B.PrimarySaved] = Vector.empty,
    primaryRepair: Option[A.Saved] = None,
    primaryPublicationAuthority: Vector[A.Directed] = Vector.empty,
    reissuedUnknownReview: Option[NativeReviewAttempt.Retained] = None,
    dailyReviewRetry: Option[NativeReviewAttempt.Retained] = None,
    consumedProviderReview: Option[GoalPhaseConsumedReviewRecovery.Replacement] = None,
    currentArtifactDirections: Vector[Z.Saved] = Vector.empty,
    hostPublicationDirections: Vector[HostPublication.Saved] = Vector.empty,
    publishedDependencyArtifacts: Vector[PublishedDependency.Saved] = Vector.empty,
    dependencypublicationalignments: Vector[Alignment.Saved] = Vector.empty,
    developmentReconstruction: Option[X.Saved] = None,
    developmentReconstructionAnswer: Option[(String, ContextReference)] = None,
    reconstructedValidationSource: Option[GoalPhaseNativeValidation.Saved] = None,
    reconstructionPrefixReuse: Option[X.PrefixReuse] = None,
    projectedpaths: Option[Vector[String]] = None,
    deterministicRepairs: Map[String, DeterministicRepair.TransactionObservation] = Map.empty,
    deterministicRestored: Set[String] = Set.empty,
    diagnosticApplications: Map[String, String] = Map.empty,
    diagnosticTool: Option[ScalaMetalsProcess.Saved] = None,
    diagnosticAttempts: Vector[ScalaMetalsProcess.Saved] = Vector.empty,
    diagnosticFallback: Option[ScalaMetalsProcess.SavedFallback] = None,
    diagnosticApplicationAttempts: Map[String, ScalaMetalsProcess.Saved] = Map.empty,
    restoredDiagnosticValidation: Option[(String, String)] = None,
    metricDiagnostic: Option[(String, AppliedRepair)] = None,
    metricRepairCandidate: Option[RepairCandidate] = None,
    metricRetainedRepairs: Vector[RepairCandidate] = Vector.empty,
    operations: Comparison.NativeOperations = Comparison.NativeOperations(),
    compilerOriginals: Map[String, (GoalPhaseNativeCandidate.Saved, GoalPhaseNativeValidation.Saved)] = Map.empty,
    compilerAttempts: Map[(String, String), BoundedCompilerSupport.CompilerAttemptObservation] = Map.empty,
    strategicAttempt: Option[StrategicAttemptSupport.Retained] = None,
    advisoryAttempts: Map[GoalPhaseStrategicTaskDesign.AdvisoryOpportunity, AdvisoryAttemptSupport.Retained] = Map.empty,
    reservedAlternative: Option[ReservedAlternative] = None,
    advisoryOrigin: Option[AdvisoryOrigin] = None,
    advisoryOriginBlockedStep: Option[Int] = None,
    advisoryRepairs: Vector[AdvisoryRepair] = Vector.empty,
    findingReviewResource: Option[String] = None,
    strategicSource: Option[InstanceRecord] = None,
    weeklyFact: Option[GoalPhaseStrategicTaskDesign.WeeklyFact] = None,
    strategicPriorAstra: Option[GoalPhaseStrategicTaskDesign.RouteOutcome] = None,
    phaseStrategy: Option[GoalPhaseStrategy.Saved] = None,
    adoptedRepair: Option[O.State] = None,
    stepStrategy: Option[GoalPhaseStrategy.Saved] = None,
    adoptedStepStrategies: Map[String, GoalPhaseStrategy.Attempt] = Map.empty,
    strategyLegacySteps: Option[Set[String]] = None,
    nativeReview: Option[GoalPhaseNativeReviewAttempt.Retained] = None,
    nativeProgramRepair: Option[ProgramRepair.Progress] = None,
    programRepairSource: Option[(GoalPhaseNativeCandidate.Saved, GoalPhaseNativeValidation.Saved)] = None,
    compileRepairOrigin: Option[Restore.Origin] = None,
    compileRepairsReverted: Map[String, Vector[Restore.Route]] = Map.empty,
    recoveries: Vector[OR.Recovery] = Vector.empty)
  private sealed trait WalkStep
  private final case class ResumeWalk(port: Port, cursor: Cursor) extends WalkStep
  private sealed trait Located extends WalkStep
  private final case class Frontier(cursor: Cursor) extends Located
  private final case class Work(prepared: Prepared) extends Located
  private final case class Human(source: H.Source, findings: N.State, cursor: Cursor) extends Located
  private final case class LocatedRecording(source: N.Source, projectedpaths: Option[Vector[String]] = None) extends Located
  private final case class Paused(cursor: Cursor, reason: String, repository: Boolean = false) extends Located

  final class Port private[GoalPhaseNativeWorkContinuation](d: F.Declaration, definition: DefinitionBinding,
    acknowledgement: String => Consequence[Unit], private val _projection_mode: Boolean = false) {
    def reconstructDevelopmentC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseDevelopmentReconstructionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      _ <- X.proposalC(input)
      source <- F.retainedSessionC(input.sessionId, d, definition, core)
      _ <- WorkflowForceClosure.requireOpenC(source.current)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      result <- located match {
        case Work(prepared) => _work_output_c(prepared, core).map(_.copy(invocationMetrics = None))
        case Human(human, findings, cursor) =>
          _try_prefix_reconstruction_c(source, cursor.copy(from = source.current), input, core, Some(human)).flatMap {
            case Some(result) => Consequence.success(result)
            case None => _human_output_c(human, findings, core)
          }
        case LocatedRecording(recording, _) => _recording_port.issuedC(recording, core)
          .flatMap(NativeWorkflowOperationOutput.goalRecordingRequestC(_, recording.findings))
        case Frontier(cursor) if cursor.controller.awaitingHeldPhaseDeferral =>
          _wait_cursor_c(cursor, O.repairWindowHeldMessage)
        case Frontier(cursor) if cursor.controller.pendingRepair.nonEmpty || cursor.controller.policyRepairPending ||
            cursor.controller.repairControl.flatMap(_.stop).nonEmpty =>
          if (cursor.controller.stage == O.Stage.Decision) _human_source_c(source, cursor)
            .flatMap(human => _human_output_c(human, cursor.findings, core))
          else _wait_cursor_c(cursor, "The current repair reservation/stop remains its existing boundary; collect or resume it through ordinary Advance.")
        case Frontier(cursor) => _reconstruct_development_c(source, _development_frontier(source, cursor), input, core, Vector.empty)
        case Paused(cursor, reason, _) if cursor.nativeProgramRepair.nonEmpty => _wait_cursor_c(cursor, reason)
        case Paused(cursor, reason, _) =>
          if (cursor.candidateObservation.exists(_.stagePrelaunch.nonEmpty))
            _reconstruct_development_c(source, cursor, input, core, Vector.empty, completedStaging = true)
          else _try_prefix_reconstruction_c(source, cursor, input, core).flatMap {
            case Some(result) => Consequence.success(result)
            case None => _reconstruct_development_c(source, cursor, input, core,
              Vector("Remaining native action is unresolved: " + reason +
                " Retain the original UNKNOWN; observe or reconcile through its existing owner before any replay."))
          }
      }
    } yield result

    /** Reconstruction alone may use an authenticated completed validation prefix;
      * ordinary validation keeps its original check-source binding.
      */
    private def _development_frontier(source: F.Session, cursor: Cursor): Cursor =
      if (source.current.suspension.isEmpty && cursor.validation.exists(saved =>
          saved.record == source.current && GoalPhaseNativeValidation.completedDevelopmentReconstructionPrefix(saved)))
        cursor.copy(from = source.current)
      else cursor

    /** The termination of a timed-out Step check that still holds the current
      * Decision. A later selection of changed source needs a new candidate.
      */
    private def _terminated_step_check(cursor: Cursor): Option[String] = {
      val controller = cursor.controller
      cursor.validation.filter(saved => controller.stage == O.Stage.Decision && !controller.documentDecision &&
        controller.decisionSource.contains(O.Stage.Validation) && controller.reviewEvidence.isEmpty &&
        controller.closureIntent.isEmpty && controller.stepAdmission.isEmpty &&
        controller.plan.steps.lift(controller.cursor).exists(_.identity == saved.payload.step) &&
        controller.candidate.contains(saved.payload.candidate) &&
        GoalPhaseNativeValidation.terminalOutcome(saved.payload)
          .contains(GoalPhaseNativeValidation.TerminalOutcome.TerminatedTimeout))
        .map(_ => X.terminatedTimeout)
    }

    private def _reconstruct_development_c(source: F.Session, cursor: Cursor,
      input: org.simplemodeling.textus.smworkflow.value.GoalPhaseDevelopmentReconstructionInput,
      core: ActionCall.Core, uncertainty: Vector[String], completedStaging: Boolean = false):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      _ <- if (cursor.from == source.current && cursor.from.suspension.isEmpty) Consequence.unit
        else F.invalid("Collect the actual pending work or Human decision before development reconstruction")
      documents <- X.documentsC(input, d, core, Some(cursor.controller.plan))
      returnedPrefix = _returned_validation_prefix(cursor)
      _ <- if (!returnedPrefix || documents.captured.plan == cursor.controller.plan) Consequence.unit
        else F.invalid("Reconstruction from a returned validation prefix requires the same admitted Plan")
      unchanged = cursor.developmentReconstruction.exists(saved =>
        saved.payload.documents.captured.plan == documents.captured.plan &&
          saved.payload.documents.phasePath == documents.phasePath &&
          saved.payload.documents.checklistPath == documents.checklistPath &&
          saved.payload.documents.phaseText == documents.phaseText &&
          saved.payload.documents.checklistText == documents.checklistText)
      unstarted = cursor.developmentReconstruction.exists(_.record == cursor.from) && cursor.candidate.isEmpty &&
        cursor.validation.isEmpty && cursor.controller.closureIntent.isEmpty &&
        Set(O.Stage.InspectCandidate, O.Stage.PhaseInspection)(cursor.controller.stage)
      result <- if (cursor.developmentReconstructionAnswer.exists(answer =>
          Set("AdoptDevelopmentReconstruction", "KeepCurrentRequirements")(answer._1))) _wait_cursor_c(cursor,
        "The actual Human document choice is retained. Separate ordinary Advance appends its common selection before further reconstruction.")
      else if (unchanged && unstarted && uncertainty.isEmpty) for {
        _ <- cursor.reconstructionPrefixReuse.fold(Consequence.unit)(reuse =>
          GoalPhaseNativeSourceHistory.verifySelectedPrefixC(core, reuse.target,
            GoalPhaseNativeSourceHistory.PrefixApplicability(reuse.selection.reusable, reuse.selection.fresh)).map(_ => ()))
        result <- _wait_cursor_c(cursor,
          "The selected current document projection already has an unstarted native capture. " +
            "Its generation is retained; ordinary Advance will observe the then-current worktree. No byte-identity claim is made.")
      } yield result
      else for {
        observed <- X.observeC(d, core)
        staged <- if (completedStaging) _staged_reconstruction_c(source, cursor, observed, core,
          observeInputs = true).map(Some(_))
        else if (_legacy_validation_prefix(cursor) && observed.dirty.nonEmpty)
          _validated_staging_c(cursor, observed).map(Some(_))
        else Consequence.success(Option.empty[X.StagedPrimary])
        _ <- if (staged.isEmpty || documents.captured.plan == cursor.controller.plan) Consequence.unit
          else F.invalid("completed staging reconstruction requires the same admitted Plan")
        target = cursor.dependencySourceDirection.filter(_.target.initialOrigin.nonEmpty).map(_.target.generation)
        originalassessment = X.assess(cursor.controller, documents.captured.plan, d.candidatePaths,
          d.validationPolicy.toVector.flatMap(_.checks.map(_.identity)),
          d.phaseValidationPolicy.toVector.flatMap(_.checks.map(_.identity)), observed,
          cursor.controller.candidate, unstarted, target, uncertainty ++
            cursor.controller.closureIntent.toVector.map(identity => "Unresolved native closure intent " + identity +
              "; a requirements choice cannot authorize commit, publication or push replay."))
        assessment = if (staged.nonEmpty) originalassessment.copy(freshCapture = true, retainEvidence = false) else originalassessment
        _ <- X.requireReconstructibleC(assessment)
        prelaunch = cursor.validation.filter(saved => saved.record == cursor.from &&
          GoalPhaseNativeValidation.completedPrelaunchRejectionPrefix(saved))
        _ <- prelaunch.fold(Consequence.unit)(saved =>
          _prelaunch_reconstruction_c(core, cursor, saved.payload.candidate, documents.captured.plan, observed, assessment))
        reuse = assessment.retainEvidence && uncertainty.isEmpty &&
          (returnedPrefix || unchanged && cursor.developmentReconstruction.nonEmpty)
        result <- if (reuse) _wait_cursor_c(cursor,
          "The current HEAD/index and clean selected worktree retain the applicable native candidate/check/review evidence. No new generation or effects.")
        else for {
          payload <- Consequence.success(X.Payload(source.current.identity.value, cursor.from.revision.value.toString,
            source.participantIdentity, core.component.get.core.instanceId.canonicalKey,
            ContextReference(cursor.from.definition.workflowIdentity.value, cursor.from.definition.workflowRevision.value),
            documents, observed, assessment, input.rationale, target,
            cursor.lastresult.map(_._2.resultReference), cursor.candidate.map(saved =>
              ContextReference(saved.record.identity.value, saved.record.revision.value.toString)),
            cursor.validation.map(saved => ContextReference(saved.record.identity.value, saved.record.revision.value.toString)),
            d.candidatePaths,
            cursor.developmentReconstruction.map(X.contextReference), stagedPrimary = staged,
            terminatedCheck = Option.when(assessment.reasons.isEmpty && assessment.freshCapture && staged.isEmpty)(cursor)
              .flatMap(_terminated_step_check)))
          _ <- if (assessment.reasons.isEmpty || cursor.lastresult.nonEmpty) Consequence.unit
            else F.invalid("Reconstruction uncertainty has no genuine retained semantic result for its ordered Human context")
          saved <- X.saveC(source, cursor.from, cursor.controller, d, core, payload)
          selected <- _development_cursor_c(cursor, saved)
          output <- if (assessment.reasons.nonEmpty) {
            val current = source.copy(current = saved.record)
            _human_source_c(current, selected).flatMap(human => _human_output_c(human, selected.findings, core))
          } else if (staged.nonEmpty) _wait_cursor_c(selected,
            "Completed primary staging is retained. Adopt the current committed dependency through the existing canonical dependency source operation, then Advance.")
          else _wait_cursor_c(selected,
            "Current development selection retained in this Session. Use a separate ordinary Advance for remaining native work, checks, independent review and closure.")
        } yield output
      } yield result
    } yield result

    private def _returned_validation_prefix(cursor: Cursor): Boolean =
      cursor.validation.exists(saved => saved.record == cursor.from &&
        GoalPhaseNativeValidation.completedSuccessfulStepPrefix(saved))

    private def _legacy_validation_prefix(cursor: Cursor): Boolean =
      cursor.controller.stage == O.Stage.Validation && cursor.controller.checksReceipt.isEmpty &&
        _returned_validation_prefix(cursor) && cursor.validation.exists(saved =>
          cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == saved.payload.step) &&
          cursor.controller.candidate.contains(saved.payload.candidate) &&
          saved.payload.dependencySource.exists(capture =>
            GoalPhaseDependencySourceRevision.consumptionOf(capture).isInstanceOf[GoalPhaseDependencySourceRevision.LegacyConsumption] &&
            cursor.candidate.exists(candidate => candidate.payload.candidate.contains(saved.payload.candidate) &&
              candidate.payload.dependencySourceCapture.contains(capture))))

    private def _validated_staging_c(cursor: Cursor, observed: X.Observation): Consequence[X.StagedPrimary] = {
      val paths = cursor.controller.plan.steps.lift(cursor.controller.cursor).toVector.flatMap(_.ownedPaths).filter(path =>
        observed.dirty.exists(dirty => GoalPhaseNativeCandidateBoundary.covers(path, dirty.path) ||
          dirty.renamedFrom.exists(GoalPhaseNativeCandidateBoundary.covers(path, _))))
      val staged = X.StagedPrimary(paths)
      if (_legacy_validation_prefix(cursor) && X.validStagedPrimary(staged, observed, d.candidatePaths))
        Consequence.success(staged)
      else F.invalid("A returned validation prefix requires the current staged index within the exact Step ownership")
    }

    private def _staged_reconstruction_c(source: F.Session, cursor: Cursor, observed: X.Observation,
      core: ActionCall.Core, observeInputs: Boolean = false): Consequence[X.StagedPrimary] = for {
      target <- cursor.candidateObservation.filter(_.stagePrelaunch.nonEmpty).map(Consequence.success)
        .getOrElse(F.invalid("completed staging reconstruction has no admitted recovery"))
      _ <- if (cursor.controller.stage == O.Stage.InspectCandidate &&
          cursor.candidate.isEmpty && cursor.validation.isEmpty &&
          cursor.dependencyAdmission == target.inspection.dependencyAdmission &&
          cursor.dependencySourceDirection.isEmpty && target.candidatePaths == d.candidatePaths &&
          target.controller == GoalPhaseCandidateRecovery.controllerSnapshot(cursor.controller)) Consequence.unit
        else F.invalid("completed staging reconstruction crosses the Step, ownership or dependency")
      last <- GoalPhaseCandidateRecovery.completedStageSuccessorC(source, core, cursor.from, target)
      parent <- GoalPhaseNativeCandidateBoundary.parentC(cursor.controller.tipSnapshot, last.continuation)
      primary = X.StagedPrimary(last.stagedPaths)
      _ <- if (target.root == observed.root && target.branch == observed.branch &&
          parent == O.Snapshot(observed.head, observed.tree) &&
          X.validStagedPrimary(primary, observed, d.candidatePaths)) Consequence.unit
        else F.invalid("observed primary index has unsupported or out-of-scope changes")
      _ <- if (observeInputs) target.stagePrelaunch.map(prelaunch =>
        GoalPhaseStagePrelaunchRecovery.verifyCompletedSourceC(core, prelaunch, observed).flatMap(_ =>
          X.observeC(d, core).flatMap(current => if (current == observed) Consequence.unit
            else F.invalid("primary index changed while observing its staged inputs"))))
        .getOrElse(F.invalid("completed staging lost its authorized input evidence")) else Consequence.unit
    } yield primary

    private def _prelaunch_reconstruction_c(core: ActionCall.Core, cursor: Cursor, candidate: O.Snapshot,
      proposed: O.Plan, observed: X.Observation, assessment: X.Assessment): Consequence[Unit] = {
      val state = cursor.controller
      if (proposed != state.plan || assessment.reasons.nonEmpty || candidate.head != observed.head ||
          !state.candidate.contains(candidate) || !cursor.candidate.exists(_.payload.candidate.contains(candidate)))
        F.invalid("Validation reconstruction requires the same Plan, retained candidate and observed HEAD")
      else if (!assessment.freshCapture)
        F.invalid("Matching source bytes cannot establish the checkout used by retained validation receipts. " +
          "Validation reconstruction requires an owned source change for fresh capture")
      else {
        val owned = state.plan.steps.lift(state.cursor).fold(state.plan.phaseOwnedPaths)(_.ownedPaths)
        def _owned_(path: String): Boolean = owned.exists(GoalPhaseNativeCandidateBoundary.covers(_, path))
        val worktree = observed.dirty.exists(path => Set("M", "A", "D", "R", "C", "T", "?")(path.worktree) &&
          (_owned_(path.path) || path.renamedFrom.exists(_owned_)))
        val changed = if (worktree || candidate.tree == observed.indexTree) Consequence.success(worktree)
          else for {
            before <- GitObjectId.parseC(candidate.tree)
            after <- GitObjectId.parseC(observed.indexTree)
            changes <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
          } yield changes.exists(change => _owned_(change.path.value))
        changed.flatMap(value => if (value) Consequence.unit
          else F.invalid("Validation reconstruction has no changed source in the selected ownership"))
      }
    }

    /** Eligibility comes only from a retained formal normalization failure and
      * its exact native source. No diagnostic string supplies authority.
      */
    private def _prefix_origin_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      human: Option[H.Source]): Consequence[Option[(GoalPhaseSourceHistoryNormalization.Saved,
        GoalPhaseSourceHistoryNormalization.Observed)]] = {
      val state = cursor.controller
      val eligible = cursor.sourceHistoryNormalization.nonEmpty && state.cursor < state.plan.steps.size &&
        (state.stage == O.Stage.InspectCandidate || (human.nonEmpty && state.stage == O.Stage.Decision &&
          state.decisionSource.contains(O.Stage.InspectCandidate))) &&
        cursor.candidate.isEmpty && cursor.validation.isEmpty && cursor.recordingCandidate.isEmpty &&
        state.candidate.isEmpty && state.checksReceipt.isEmpty && state.reviewEvidence.isEmpty &&
        state.closureIntent.isEmpty && state.repositoryReceipt.isEmpty && state.releaseCommit.isEmpty &&
        state.pendingRepair.isEmpty && !state.policyRepairPending && state.repairControl.flatMap(_.stop).isEmpty &&
        cursor.candidateObservation.isEmpty && cursor.candidateObservationContinuation.isEmpty &&
        cursor.wholePhaseCandidateRecovery.isEmpty && cursor.closureSource.isEmpty && cursor.repositoryFrontier.isEmpty &&
        cursor.validationRepair.isEmpty && cursor.prerequisiteRecovery.forall(_.complete) &&
        cursor.prerequisiteUnknownDirection.isEmpty && cursor.developmentReconstructionAnswer.isEmpty
      if (!eligible) Consequence.success(None) else {
        val saved = cursor.sourceHistoryNormalization.get
        val target = saved.direction.target.recovery
        val owned = state.plan.steps(state.cursor).ownedPaths
        val bound = saved.direction.priorExecutionEnded && target.sessionId == source.current.identity.value &&
          target.participant == source.participantIdentity && target.definitionIdentity == cursor.from.definition.workflowIdentity.value &&
          target.definitionRevision == cursor.from.definition.workflowRevision.value && target.planIdentity == state.plan.identity &&
          target.planRevision == state.plan.revision && target.step == state.plan.steps(state.cursor).identity &&
          target.base == state.base && target.controllerTip == state.tipSnapshot && target.ownedPaths == owned &&
          target.candidatePaths == d.candidatePaths
        if (!bound) Consequence.success(None) else for {
          observed <- GoalPhaseSourceHistoryNormalization.failedObservationC(source, core, saved)
          result <- observed match {
            case None => Consequence.success(None)
            case Some(value) => human match {
              case None => Consequence.success(Option.when(value.record == cursor.from && cursor.from.suspension.isEmpty)(saved -> value))
              case Some(question) => _technical_question_c(source, cursor, question, value, core)
                .map(eligible => Option.when(eligible)(saved -> value))
            }
          }
        } yield result
      }
    }

    private def _technical_question_c(source: F.Session, cursor: Cursor, human: H.Source,
      failed: GoalPhaseSourceHistoryNormalization.Observed, core: ActionCall.Core): Consequence[Boolean] = {
      val previous = cursor.developmentReconstruction
      val eligible = previous.exists(saved => human.from == saved.record &&
        human.developmentReconstruction.contains(saved.payload) && saved.payload.prefixSelection.isEmpty &&
        saved.payload.humanAnswer.isEmpty && saved.payload.fromRevision == failed.record.revision.value.toString &&
        saved.record.revision == failed.record.revision.next && saved.payload.assessment.incompatible.isEmpty &&
        saved.payload.assessment.questions.isEmpty && saved.payload.assessment.uncertainEffects.size == 1) &&
        cursor.from.revision == human.from.revision.next && cursor.from.suspension.exists(boundary =>
          boundary.continuationIdentity.value == H.identity(human).value &&
            boundary.completion.value == "goal-phase-ordered-human-completion-v1") &&
        human.sourceHistoryRecovery.isEmpty && human.dependencyInventoryReason.isEmpty
      if (!eligible) Consequence.success(false) else for {
        pending <- GoalPhaseNativeHistory.prefixC(source.current, cursor.from.revision)
        _ <- if (pending == cursor.from && pending.history.dropRight(1) == human.from.history &&
            pending.causation.value == H.identity(human).value + ":issued") Consequence.unit
          else F.invalid("technical reconstruction question is not its exact native pending predecessor")
        adapter <- source.storage.bindDecisionC(H.completionOperation, H.inputCodec)
        question <- adapter.loadC(H.identity(human))(using core.executionContext).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("technical reconstruction has no genuinely saved question")))
        input <- NativeWorkflowOperationOutput.decisionInputC(question)
        _ <- if (input.developmentReconstruction == previous.map(_.payload) && input.work == human.input &&
            input.requestingResult == human.result.resultReference && input.result == human.result.result.value &&
            input.sourceHistoryRecovery.isEmpty && input.planRevision.isEmpty) Consequence.unit
          else F.invalid("technical reconstruction crosses its genuinely saved question context or semantic result")
      } yield true
    }

    private def _try_prefix_reconstruction_c(source: F.Session, cursor: Cursor,
      input: org.simplemodeling.textus.smworkflow.value.GoalPhaseDevelopmentReconstructionInput,
      core: ActionCall.Core, human: Option[H.Source] = None):
      Consequence[Option[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]] = for {
      origin <- _prefix_origin_c(source, cursor, core, human)
      result <- origin match {
        case None => Consequence.success(None)
        case Some((direction, failed)) => for {
          partition <- GoalPhaseNativeSourceHistory.assessCompletedPrefixC(core, direction.direction.target.recovery)
          documents <- X.documentsC(input, d, core, Some(cursor.controller.plan))
          observed <- X.observeC(d, core)
          target = cursor.dependencySourceDirection.filter(_.target.initialOrigin.nonEmpty).map(_.target.generation)
          assessment = X.assess(cursor.controller, documents.captured.plan, d.candidatePaths,
            d.validationPolicy.toVector.flatMap(_.checks.map(_.identity)),
            d.phaseValidationPolicy.toVector.flatMap(_.checks.map(_.identity)), observed,
            cursor.controller.candidate, false, target)
          _ <- X.requireReconstructibleC(assessment)
          compatible = documents.captured.plan.steps.lift(cursor.controller.cursor).exists(step =>
            step.identity == direction.direction.target.recovery.step && step.ownedPaths == direction.direction.target.recovery.ownedPaths)
          output <- if (partition.fresh.isEmpty || assessment.reasons.nonEmpty || !compatible) Consequence.success(None)
            else for {
              proof <- Consequence.success(X.PrefixSelection(X.prefixVersion,
                ContextReference(GoalPhaseSourceHistoryNormalization.reference(direction.direction.target).identity, "1"),
                GoalPhaseSourceHistoryNormalization.resultReference(direction), partition.reusable, partition.fresh,
                cursor.controller.generation, cursor.controller.generation + 1,
                human.map(question => GoalPhaseSourceHistoryNormalization.Question(H.identity(question).value,
                  cursor.from.revision.value.toString))))
              _ <- if (X.validPrefixSource(proof, direction.direction, failed.observation,
                  cursor.controller.generation, proof.supersededQuestion)) Consequence.unit
                else F.invalid("current prefix selection differs from its authenticated normalization owner facts")
              payload = X.Payload(source.current.identity.value, cursor.from.revision.value.toString,
                source.participantIdentity, core.component.get.core.instanceId.canonicalKey,
                ContextReference(cursor.from.definition.workflowIdentity.value, cursor.from.definition.workflowRevision.value),
                documents, observed, assessment.copy(freshCapture = true, retainEvidence = false), input.rationale, target,
                cursor.lastresult.map(_._2.resultReference), None, None, d.candidatePaths,
                cursor.developmentReconstruction.map(X.contextReference), prefixSelection = Some(proof))
              saved <- X.saveC(source, cursor.from, cursor.controller, d, core, payload, superseded = human)
              selected <- _development_cursor_c(cursor, saved)
              output <- _wait_cursor_c(selected,
                "Current source selected under the retained common policy. Original UNKNOWN and failed normalization remain unchanged; " +
                  "the technical question, if present, is superseded unanswered. Separate ordinary Advance owns fresh candidate, checks and independent review.")
            } yield Some(output)
        } yield output
      }
    } yield result

    private def _development_cursor_c(cursor: Cursor, saved: X.Saved): Consequence[Cursor] = for {
      selectedplan <- Consequence.success(saved.controller.plan == saved.payload.documents.captured.plan &&
        (saved.payload.humanAnswer.isEmpty || cursor.developmentReconstructionAnswer.exists(_._1 == "AdoptDevelopmentReconstruction")))
      documents <- Consequence.success(if (selectedplan)
        saved.payload.documents.captured.documents else cursor.documents)
      policy <- if (!selectedplan) Consequence.success(cursor.documentpolicy)
        else documents.fold(Consequence.success(Option.empty[P.Policy]))(value =>
          P.selectedPolicyC(saved.controller.plan, value, saved.payload.candidatePaths,
            saved.payload.documents.checklistText, cursor.progress.nonEmpty))
    } yield {
      val fresh = saved.controller.generation > cursor.controller.generation && saved.controller.candidate.isEmpty &&
        Set(O.Stage.InspectCandidate, O.Stage.PhaseInspection)(saved.controller.stage)
      val source = if (fresh && selectedplan && saved.controller.stage == O.Stage.InspectCandidate &&
          saved.controller.plan.repository == cursor.controller.plan.repository &&
          saved.controller.plan.phase == cursor.controller.plan.phase &&
          saved.controller.completed == cursor.controller.completed) cursor.validation.filter { value =>
        saved.controller.plan.steps.lift(saved.controller.cursor).exists(_.identity == value.payload.step) &&
          cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == value.payload.step) &&
          cursor.candidate.exists(_.payload.candidate.contains(value.payload.candidate)) &&
          GoalPhaseNativeValidation.reconstructionSource(value)
      } else None
      cursor.copy(from = saved.record, controller = saved.controller,
        documents = documents,
        candidate = if (fresh) None else cursor.candidate, validation = if (fresh) None else cursor.validation,
        reconstructedValidationSource = source,
        recordingCandidate = if (fresh) None else cursor.recordingCandidate,
        inspectionSource = if (fresh) None else cursor.inspectionSource,
        sourceHistoryRecovery = if (fresh) None else cursor.sourceHistoryRecovery,
        sourceHistoryContinuation = if (fresh) None else cursor.sourceHistoryContinuation,
        sourceHistoryNormalization = if (fresh) None else cursor.sourceHistoryNormalization,
        sourceHistoryAutomatic = if (fresh) None else cursor.sourceHistoryAutomatic,
        sourcehistoryfailedrepair = if (fresh) None else cursor.sourcehistoryfailedrepair,
        sourceHistoryNormalizationContinuation = if (fresh) None else cursor.sourceHistoryNormalizationContinuation,
        reconstructionPrefixReuse = saved.payload.prefixSelection.map(proof => X.PrefixReuse(
          cursor.sourceHistoryNormalization.get.direction.target.recovery, proof, saved.controller.plan,
          saved.controller.generation, saved.controller.base)).orElse(if (fresh) None else cursor.reconstructionPrefixReuse),
        candidateObservation = if (fresh) None else cursor.candidateObservation,
        candidateObservationContinuation = if (fresh) None else cursor.candidateObservationContinuation,
        wholePhaseCandidateRecovery = if (fresh) None else cursor.wholePhaseCandidateRecovery,
        sourceHistoryRecoveryConsumed = if (fresh && saved.payload.prefixSelection.isEmpty) false
          else cursor.sourceHistoryRecoveryConsumed,
        documentpolicy = policy,
        dependencyChain = if (selectedplan &&
            saved.payload.assessment.incompatible.isEmpty && saved.payload.assessment.uncertainEffects.isEmpty &&
            (saved.payload.assessment.questions.isEmpty || saved.payload.humanAnswer.nonEmpty)) {
          new DependencyChain(cursor.dependencyChain.accepted, cursor.dependencyChain._legacy,
            cursor.dependencyChain.acceptedSources, cursor.dependencyChain.activePhaseCapture,
            cursor.dependencyChain.activePhaseSource, cursor.dependencyChain.historicalPhase,
            cursor.dependencyChain.developmentSelections :+ AcceptedDevelopmentSelection(X.contextReference(saved),
              saved.record.identity.value, saved.controller.plan, saved.controller.base,
              saved.controller.plan.steps.lift(saved.controller.cursor).map(_.identity).getOrElse("phase:" + saved.controller.plan.phase),
              saved.controller.generation, saved.record.revision.value))
        } else cursor.dependencyChain,
        developmentReconstruction = Some(saved), developmentReconstructionAnswer = None)
    }

    private def _select_development_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      previous <- cursor.developmentReconstruction.map(Consequence.success)
        .getOrElse(F.invalid("development answer has no actual common selection"))
      answer <- cursor.developmentReconstructionAnswer.map(Consequence.success)
        .getOrElse(F.invalid("development selection has no actual ordered Human answer"))
      _ <- if (Set("AdoptDevelopmentReconstruction", "KeepCurrentRequirements")(answer._1)) Consequence.unit
        else F.invalid("only the actual admitted development choice selects requirements")
      payload = previous.payload.copy(fromRevision = cursor.from.revision.value.toString,
        previousSelection = Some(X.contextReference(previous)), humanAnswer = Some(answer._2))
      saved <- X.saveC(source, cursor.from, cursor.controller, d, core, payload, Some(answer))
      next <- _development_cursor_c(cursor, saved)
      output <- if (saved.payload.assessment.uncertainEffects.nonEmpty)
        _wait_cursor_c(next, "The Human document choice is retained. Remaining uncertainty: " +
          saved.payload.assessment.uncertainEffects.mkString("; ") +
          ". No uncertain effect is replayed and no repair allowance is refunded.")
      else _wait_cursor_c(next, "The actual Human development selection is retained. Separate ordinary Advance owns all further work and effects.")
    } yield output

    /** Invocation-local standard composition reads history, never advances it.
      * Fixed host declarations do not use this projection or gain new paths.
      * With earlierState, a refused replay gives the last state that it reached, so
      * that the selected handler decides about the unreadable later record.
      */
    private[admission] def runtimeBindingC(identity: String, core: ActionCall.Core,
      proposal: Option[GoalPhasePlanRevision.Proposal], reviewInventory: Boolean,
      registration: Option[GoalPhaseRemainingPlanAdoption.InventoryRegistration],
      earlierState: Boolean = false): Consequence[(O.Plan, Vector[String])] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      paths <- K.runtimeCandidatePathsC(source, d.candidatePaths, core)
      selected <- new Port(d.copy(candidatePaths = paths), definition, acknowledgement, _projection_mode = true)
        ._runtime_binding_c(source, core, proposal, reviewInventory, registration, earlierState)
    } yield selected

    private def _runtime_binding_c(source: F.Session, core: ActionCall.Core,
      proposal: Option[GoalPhasePlanRevision.Proposal], reviewinventory: Boolean,
      registration: Option[GoalPhaseRemainingPlanAdoption.InventoryRegistration],
      earlierstate: Boolean): Consequence[(O.Plan, Vector[String])] =
      _initial_cursor_c(source).flatMap(initial => _walk_traced(source, initial, core) match {
        case (last, Consequence.Failure(_)) if earlierstate => Consequence.success((last.cursor.controller.plan,
          (last.cursor.projectedpaths.getOrElse(d.candidatePaths) ++ last.cursor.controller.plan.phaseOwnedPaths).distinct))
        case (_, replayed) => replayed.flatMap(_located_binding_c(source, _, core, proposal, reviewinventory, registration))
      })

    private def _located_binding_c(source: F.Session, located: Located, core: ActionCall.Core,
      proposal: Option[GoalPhasePlanRevision.Proposal], reviewinventory: Boolean,
      registration: Option[GoalPhaseRemainingPlanAdoption.InventoryRegistration]): Consequence[(O.Plan, Vector[String])] = for {
      controller <- Consequence.success(located match {
        case Frontier(value) => value.controller
        case Work(value) => value.controller
        case Human(value, _, _) => value.controller
        case LocatedRecording(value, _) => value.controller
        case Paused(value, _, _) => value.controller
      })
      restoredpaths = located match {
        case Frontier(value) => value.projectedpaths
        case Work(value) => value.projectedpaths
        case Human(_, _, value) => value.projectedpaths
        case LocatedRecording(_, paths) => paths
        case Paused(value, _, _) => value.projectedpaths
      }
      candidatepaths = restoredpaths.getOrElse(d.candidatePaths)
      inventory <- located match {
        case Frontier(cursor) => K.selectC(source, cursor.from, cursor.controller, cursor.lastresult)
        case Human(human, _, cursor) if proposal.exists(_.plan.phaseRepairInventory != controller.plan.phaseRepairInventory) =>
          _phase_inventory_human_source_c(source, cursor, human, None).map(Some(_))
        case Paused(cursor, _, false) if cursor.deferredHuman.nonEmpty &&
            proposal.exists(_.plan.phaseRepairInventory != controller.plan.phaseRepairInventory) =>
          _phase_inventory_human_source_c(source, cursor, cursor.deferredHuman.get.human, cursor.deferredHuman).map(Some(_))
        case _ => Consequence.success(Option.empty[K.Source])
      }
      paths <- inventory match {
        case None => Consequence.success((candidatepaths ++ controller.plan.phaseOwnedPaths).distinct)
        case Some(value) => for {
          selected <- proposal.orElse(value.result.result.value.planRevision).map(Consequence.success)
            .getOrElse(F.invalid("runtime inventory lost its actual proposal"))
          captured <- GoalPhasePlanRevision.phaseRepairInventoryPlanC(controller.plan, selected.plan)
          appended <- O.phaseRepairInventoryPathsC(controller.plan, captured)
          paths = (candidatepaths ++ controller.plan.phaseOwnedPaths ++ appended).distinct
          _ <- K.targetForC(value, d.copy(candidatePaths = paths), core, selected)
        } yield paths
      }
      currentinventory <- located match {
        case Frontier(cursor) => _current_inventory_source_c(source, cursor)
        case Human(human, _, cursor) => _current_inventory_source_c(source, cursor, Some(human))
        case _ => Consequence.success(Option.empty[L.Source])
      }
      extended <- currentinventory match {
        case None => Consequence.success(paths)
        case Some(value) => for {
          added <- L.inventoryPathsC(value)
          selected = (paths ++ added).distinct
          _ <- L.targetForC(value, d.copy(candidatePaths = selected), core)
        } yield selected
      }
      reviewpaths <- located match {
        case Human(human, _, _) if reviewinventory && controller.decisionSource.contains(O.Stage.Review) &&
            proposal.exists(_.plan.steps.map(_.ownedPaths) != controller.plan.steps.map(_.ownedPaths)) =>
          GoalPhaseRemainingPlanAdoption.projectReviewInventoryC(human, proposal.get.plan)
        case _ => Consequence.success(Vector.empty[String])
      }
      registeredpaths <- (located, registration, proposal) match {
        case (Human(_, _, _), Some(value), Some(proposed)) if controller.cursor < controller.plan.steps.size &&
            controller.decisionSource.exists(Set(O.Stage.Implementation, O.Stage.Repair)) &&
            proposed.plan.steps.map(_.ownedPaths) != controller.plan.steps.map(_.ownedPaths) =>
          value.selectC(source.current.identity.value, controller.step.identity, controller.plan, proposed.plan)
        case _ => Consequence.success(Vector.empty[String])
      }
    } yield (controller.plan, (extended ++ reviewpaths ++ registeredpaths).distinct)

    def apiReviewWorkC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseApiReviewInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      source <- F.retainedSessionC(input.sessionId, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      prepared <- located match {
        case Work(value) if _is_review(value.input) && value.nativeReview.isEmpty => Consequence.success(value)
        case _ => F.invalid("legacy API review requires an externally issued review without native routing")
      }
      _ <- if (prepared.nativeReview.isEmpty) Consequence.unit
        else F.invalid("API review cannot replace an already owned native review attempt")
      mode <- NativeWorkflowIssuedWorkContext.goalModeC(prepared.input.kind)
      actual <- NativeWorkflowIssuedWorkContext.fromIssuedC(prepared.work, mode, S.inputCodec)
      reference <- WorkflowRetainedWork.referenceC(actual, core)
      _ <- if (WorkflowRetainedWork.resource(reference) == input.workResource &&
        source.current.suspension.exists(s => s.continuationIdentity.value == reference.identity &&
          s.expectedRevision.value.toString == reference.revision)) Consequence.unit
        else F.invalid("API review differs from the current native suspension")
      result <- NativeWorkflowOperationOutput.goalWorkRequestC(prepared.work, core)
    } yield result

    private def _weekly_request_c(source: F.Session, cursor: Cursor): Consequence[S.Request] = for {
      semantic <- cursor.controller.next match {
        case value: O.Semantic if Set("RepairStep", "ReviewStep")(value.key.kind.toString) => Consequence.success(value)
        case _ => F.invalid("Weekly usage requires a ready ReviewStep or RepairStep frontier")
      }
      review <- _review_context_c(cursor, semantic.key.kind.toString)
      failure <- _check_failure_context_c(cursor, semantic.key.kind.toString)
      publication <- _publication_failure_context_c(cursor, semantic.key.kind.toString)
      request <- _request(source, cursor, semantic, review, failure, publication)
    } yield request

    def recordWeeklyUsageC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseWeeklyUsageInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      source <- F.retainedSessionC(input.sessionId, d, definition, core)
      _ <- WorkflowForceClosure.requireOpenC(source.current)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.from == source.current && source.current.suspension.isEmpty => Consequence.success(value)
        case _ => F.invalid("Weekly usage requires the current unsuspended ready frontier")
      }
      origin <- GoalPhaseOperatingProfiles.currentOrigin(_current_operating_context(core)).map(Consequence.success)
        .getOrElse(F.invalid("Weekly usage requires the actual caller origin"))
      _ <- if (input.callerIdentity == origin && input.sourceRevision == source.current.revision.value.toString)
        Consequence.unit else F.invalid("Weekly usage crosses the caller origin or current revision")
      request <- _weekly_request_c(source, cursor)
      captured <- GoalPhaseStrategicTaskDesign.captureIssued(request).map(Consequence.success)
        .getOrElse(F.invalid("Weekly usage requires the current bounded request"))
      candidate <- captured.candidate.map(Consequence.success).getOrElse(F.invalid("Weekly usage requires the current candidate"))
      step <- request.stepIdentity.map(Consequence.success).getOrElse(F.invalid("Weekly usage requires the current Step"))
      _ <- if (candidate.head == input.candidateHead && candidate.tree == input.candidateTree) Consequence.unit
        else F.invalid("Weekly usage crosses the current candidate")
      observed <- org.simplemodeling.textus.smworkflow.caller.NativeCallerInformation.weeklyUsageExchangeC(
        input.source, input.callerIdentity, input.observedAt, input.rawExchange, 1.0, 0L)
      now = core.executionContext.clock.instant().getEpochSecond
      _ <- if (observed.subscription.observedAt <= now) Consequence.unit else F.invalid("Weekly observation is in the future")
      fact = GoalPhaseStrategicTaskDesign.WeeklyFact(input.sessionId, input.sourceRevision, source.participantIdentity,
        origin, input.source.threadId, input.source.turnId, input.source.itemId, input.observedAt, input.rawExchange,
        request.kind, step, request.generation, candidate)
      saved <- WeeklyUsageSupport.saveC(source, d, core, cursor.from, fact)
      result <- F.waitC(saved, "Weekly caller observation retained",
        "Attributed usage was retained for the exact ready candidate; no provider or executor was started. Source: " + observed.source.reference)
    } yield result

    /** Retain one claim; the operation itself launches nothing. */
    def claimStrategicAttemptC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicClaimInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicClaimResult] = for {
      source <- F.retainedSessionC(input.sessionId, d, definition, core)
      _ <- WorkflowForceClosure.requireOpenC(source.current)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Paused(value, _, false) => Consequence.success(value)
        case Frontier(value) if value.from == source.current && source.current.suspension.isEmpty &&
            _strategy_frontier(value) && Vector(value.phaseStrategy, value.stepStrategy).flatten.exists(pending =>
              pending.record == source.current && pending.value.request == input.strategyReference &&
              pending.value.disposition == "caller-ready" && pending.value.binding == GoalPhaseStrategy.Binding(
                source.current.identity.value, value.controller.plan, value.controller.base)) => Consequence.success(value)
        case _ => F.invalid("Strategic claim requires the pending intent")
      }
      result <- Vector(cursor.phaseStrategy, cursor.stepStrategy).flatten.find(_.value.request == input.strategyReference) match {
        case Some(pending) => _reconstructed_strategy_current_c(source, cursor, core)
          .flatMap(_ => GoalPhaseStrategy.claimC(source, d, core, pending, input))
        case None => for {
      original <- cursor.strategicSource.map(Consequence.success).getOrElse(F.invalid("Strategic source is absent"))
      pending <- cursor.strategicAttempt.map(Consequence.success).getOrElse(F.invalid("Strategic intent is absent"))
      _ <- if (source.current == pending.record && input.sessionId == pending.value.intent.session &&
        input.strategyReference == pending.value.intent.inputReference && input.attemptIdentity == pending.value.intent.attempt &&
        input.sourceRevision == original.revision.value.toString && input.pendingRevision == pending.record.revision.value.toString &&
        GoalPhaseOperatingProfiles.currentOrigin(_current_operating_context(core)).contains(input.callerIdentity) &&
        cursor.weeklyFact.forall(_.caller == input.callerIdentity) && pending.value.result.isEmpty && pending.claim.isEmpty) Consequence.unit
        else F.invalid("Strategic claim crosses its pending intent or is already claimed")
      sources = _strategic_sources(core)
      _ <- if (sources.size == 1) Consequence.unit else F.invalid("Strategic claim requires its unique host source")
      request <- S.inputCodec.decode(pending.value.intent.issuedInput).fold(F.invalid, Consequence.success)
      assessed <- sources.head.assessmentWithWeekly(request, cursor.weeklyFact, core.executionContext.clock.instant().getEpochSecond)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Current strategic assessment is unavailable")))
      assessment = cursor.strategicPriorAstra.fold(assessed)(outcome =>
        assessed.copy(outcomes = assessed.outcomes.copy(astra = outcome)))
      designInput <- GoalPhaseStrategicTaskDesign.subscriptionDesignInput(pending.value.intent, assessment)
        .fold(F.invalid, Consequence.success)
      claim = GoalPhaseStrategicTaskDesign.SubscriptionClaim(input.sessionId, input.strategyReference, input.attemptIdentity,
        input.sourceRevision, input.pendingRevision, source.participantIdentity, input.callerIdentity)
      saved <- StrategicAttemptSupport.claimC(source, d, core, original, pending, claim)
        } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicClaimResult(
      "sm-workflow.strategic-claim-ack.v1", "claimed", input.sessionId, input.strategyReference,
      input.attemptIdentity, input.sourceRevision, input.pendingRevision, saved.revision.value.toString,
      input.callerIdentity, source.participantIdentity, designInput)
      }
    } yield result

    /** Record a caller-attributed observation only. This does not confirm a launch,
      * model, entitlement or directive and grants no further effect. */
    def reportStrategicObservationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseStrategicObservationInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      source <- F.retainedSessionC(input.sessionId, d, definition, core)
      _ <- WorkflowForceClosure.requireOpenC(source.current)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Paused(value, _, false) => Consequence.success(value)
        case Frontier(value) if value.from == source.current && source.current.suspension.isEmpty &&
            _strategy_frontier(value) && Vector(value.phaseStrategy, value.stepStrategy).flatten.exists(pending =>
              pending.record == source.current && pending.value.request == input.strategyReference &&
              (pending.value.disposition == "caller-claimed" || GoalPhaseStrategy.correctionEligible(pending.value)) &&
              pending.value.binding == GoalPhaseStrategy.Binding(
                source.current.identity.value, value.controller.plan, value.controller.base)) => Consequence.success(value)
        case _ => F.invalid("Strategic observation requires the current pending intent")
      }
      result <- Vector(cursor.phaseStrategy, cursor.stepStrategy).flatten.find(_.value.request == input.strategyReference) match {
        case Some(pending) => _reconstructed_strategy_current_c(source, cursor, core)
          .flatMap(_ => GoalPhaseStrategy.reportC(source, d, core, pending, input))
        case None => for {
      original <- cursor.strategicSource.map(Consequence.success).getOrElse(F.invalid("Strategic source is absent"))
      pending <- cursor.strategicAttempt.map(Consequence.success).getOrElse(F.invalid("Strategic intent is absent"))
      intent = pending.value.intent
      _ <- if (pending.value.result.isEmpty && intent.allowance == "codex-subscription" &&
        source.current == pending.record && input.sessionId == intent.session &&
        input.strategyReference == intent.inputReference && input.attemptIdentity == intent.attempt &&
        input.sourceRevision == original.revision.value.toString &&
        input.pendingRevision == pending.record.revision.value.toString) Consequence.unit
        else F.invalid("Strategic observation crosses its pending intent or source")
      raw <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(input.observation)
        .fold(e => F.invalid(e.message), Consequence.success)
      claim <- pending.claim.map(Consequence.success).getOrElse(F.invalid("Strategic observation requires its retained claim"))
      _ <- if (claim.participant == source.participantIdentity &&
        raw.hcursor.get[String]("callerIdentity").toOption.contains(claim.callerIdentity)) Consequence.unit
        else F.invalid("Strategic observation crosses the claimed caller")
      sources = core.component.toVector.flatMap(_.port.entries.collect {
        case value: GoalPhaseStrategicTaskDesign.SubscriptionReceiptSource => value
      })
      _ <- if (sources.size <= 1) Consequence.unit else F.invalid("Strategic receipt sources are ambiguous")
      verified <- sources.headOption.fold(Consequence.success(Option.empty[(GoalPhaseStrategicTaskDesign.IssuedAssessment,
        GoalPhaseStrategicTaskDesign.SubscriptionDesignReceipt)]))(_.observeWithWeekly(intent, raw, cursor.weeklyFact,
          core.executionContext.clock.instant().getEpochSecond))
      observed <- verified match {
        case Some((assessment, receipt)) =>
          GoalPhaseStrategicTaskDesign.retainTrustedSubscriptionResult(pending.value, raw, assessment, receipt)
            .orElse(GoalPhaseStrategicTaskDesign.retainSubscriptionObservation(pending.value, raw))
            .fold(F.invalid, Consequence.success)
        case None => GoalPhaseStrategicTaskDesign.retainSubscriptionObservation(pending.value, raw)
          .fold(F.invalid, Consequence.success)
      }
      saved <- StrategicAttemptSupport.saveC(source, d, core, original, pending.record, observed)
      response <- F.waitC(saved, "Strategic caller observation retained",
        if (observed.result.exists(_.disposition == "completed"))
          "A host-attributed directive is retained; a separate ordinary Advance owns the executor Work."
        else if (observed.result.exists(r => Set("invalid", "no-dispatch")(r.disposition)))
          "A host-attributed non-success outcome is retained; a separate ordinary Advance owns fallback."
        else "Caller-attributed evidence is unverified by the workflow; outcome remains unknown and no dispatch is authorized.")
        } yield response
      }
    } yield result

    def diagnosticInformationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseDiagnosticInformationInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseDiagnosticInformationResult] = for {
      _ <- IncrementalSbtDiagnosisInformation.validateC(input)
      source <- F.retainedSessionC(input.issuedWorkContext.runId, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      prepared <- located match {
        case Work(value) if value.input.finiteContextAcquisition.contains(true) &&
            Set("ImplementStep", "ReviewStep", "RepairStep")(value.input.kind) => Consequence.success(value)
        case Work(value) if value.input.finiteContextAcquisition.isEmpty &&
            value.input.kind == "RepairStep" && value.input.checkFailure.nonEmpty => Consequence.success(value)
        case _ => F.invalid("Diagnostic information requires the current uncompleted RepairStep with retained check failure")
      }
      mode <- NativeWorkflowIssuedWorkContext.goalModeC(prepared.input.kind)
      actual <- NativeWorkflowIssuedWorkContext.fromIssuedC(prepared.work, mode, S.inputCodec)
      _ <- IncrementalSbtDiagnosisInformation.sameWorkC(actual, input.issuedWorkContext,
        requireAssessment = prepared.input.finiteContextAcquisition.contains(true))
      _ <- IncrementalSbtDiagnosisInformation.admitModeC(prepared.input, input)
      result <- IncrementalSbtDiagnosisInformation.resolveC(d, core, prepared.input, input)
    } yield result

    def advanceC(identity: String, core: ActionCall.Core, releasedReview: Option[String] = None,
      reissuedReview: Option[String] = None, legacySuite: Option[String] = None,
      reviewFailure: Option[String] = None, reviewReselection: Option[String] = None,
      deferredPlanning: Option[String] = None, reviewEvidenceRecovery: Option[String] = None):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      retained <- _selected_session_c(identity, core)
      _ <- WorkflowForceClosure.requireOpenC(retained.current)
      _ <- if (retained.current.lifecycle == Lifecycle.Completed) Consequence.unit
        else ManagedDevelopmentRuntime.claimRegisteredWorktreeC(core, d.managedDevelopment,
          retained.started.receipt.payload.value.root, "phase:" + identity)
      permitted <- if (retained.current.lifecycle == Lifecycle.Completed) Consequence.success(true)
        else AssignedDevelopmentChatQueue.permitPhaseC(ProviderPhaseDelivery.Storage(d.configuration, d.instances, d.continuations), retained, core)
      result <- if (!permitted || retained.current.lifecycle == Lifecycle.Completed)
        _advance_dispatch_c(identity, retained, core, releasedReview, reissuedReview, legacySuite,
          reviewFailure, reviewReselection, deferredPlanning, reviewEvidenceRecovery, permitted)
      else ManagedDevelopmentRuntime.useRegisteredWorktreeC(core, d.managedDevelopment,
        retained.started.receipt.payload.value.root, "phase:" + identity) { bound =>
        _advance_dispatch_c(identity, retained, bound, releasedReview, reissuedReview, legacySuite,
          reviewFailure, reviewReselection, deferredPlanning, reviewEvidenceRecovery, permitted)
      }(_worktree_invocation_settled)
    } yield result.copy(invocationMetrics = result.invocationMetrics.orElse(Some(Metrics.unknownInvocation(identity, "advance"))))

    /** A Session whose record does not exist keeps its refusal and adds what the
      * documents and Git still show. Every other refusal is returned as it is. */
    private def _selected_session_c(identity: String, core: ActionCall.Core): Consequence[F.Session] =
      GoalPhaseNativeWorkContinuation.assessRefusal[Unit, F.Session](
        ((), F.retainedSessionC(identity, d, definition, core)))(_ => for {
        storage <- F.bindC(d, definition, core)
        instances <- storage.bindInstancesC()(using core.executionContext)
        current <- instances.loadC(InstanceIdentity(identity))(using core.executionContext)
        _ <- if (current.isEmpty) Consequence.unit else F.invalid("the Session record exists")
        root <- G.rootC(core)
        branch <- G.branchC(core)
        _ <- if (root == d.target.root.toString && branch == d.target.localBranch) Consequence.unit
          else F.invalid("the checkout differs from the host's target")
        phase = d.input.phaseIdentity
        documents = GoalPhaseDocumentSource.Source("docs/phase/" + phase + ".md", "docs/phase/" + phase + "-checklist.md")
        assessment <- OR.absentC(core, phase, documents.phasePath, documents.checklistPath)
      } yield Consequence.stateConflict[Unit](OR.absentSummary(identity, phase, assessment)).conclusion)

    private def _advance_dispatch_c(identity: String, retained: F.Session, core: ActionCall.Core,
      releasedReview: Option[String], reissuedReview: Option[String], legacySuite: Option[String],
      reviewFailure: Option[String], reviewReselection: Option[String], deferredPlanning: Option[String],
      evidencerecovery: Option[String], permitted: Boolean): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      if (!permitted) F.waitC(retained.current, "Assigned development chat waiting",
        "Another admitted request owns the active FIFO place; original Phase, work, history and repair counts are retained")
      else if (deferredPlanning.nonEmpty) _resume_deferred_planning_c(identity, deferredPlanning.get, core)
      else if (evidencerecovery.nonEmpty) _resume_review_evidence_c(retained, evidencerecovery.get, core)
      else if (reviewReselection.nonEmpty) _reselect_review_tests_c(identity, reviewReselection.get, core)
      else if (reviewFailure.nonEmpty) _observe_review_followup_failure_c(identity, reviewFailure.get, core)
      else if (legacySuite.nonEmpty) _select_review_followup_c(identity, legacySuite.get, core)
      else if (reissuedReview.nonEmpty) _reissue_unknown_review_c(identity, reissuedReview.get, core)
      else releasedReview match {
        case None => _advance_permitted_c(identity, retained, core)
        case Some(resource) => for {
          reference <- WorkflowRetainedWork.decodeResourceC(resource)
          _ <- if (reference.sessionId == identity && retained.current.suspension.exists(current =>
              current.continuationIdentity.value == reference.identity && current.expectedRevision.value.toString == reference.revision))
            Consequence.unit else F.invalid("The released review is no longer the current WorkOrder")
          active <- F.sessionC(identity, d, definition, core)
          plan <- _locate_assigned_c(active, ContinuationIdentity(reference.identity), core)
          result <- _suspended_review_advance_c(plan, Some(resource), core)
        } yield result
      }

    private def _resume_review_evidence_c(source: F.Session, raw: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      request <- GoalPhaseReviewEvidenceRecovery.parseC(raw)
      _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      record <- located match {
        case Work(prepared) if prepared.pending == source.current => for {
          original <- _review_evidence_source_c(prepared)
          _ <- _unused_review_evidence_c(prepared.usedReviewFollowups)
          saved <- GoalPhaseReviewEvidenceRecovery.supersedeC(original, request, core,
            _issued_work_matches_c(prepared, _), () => _verify_review_material_c(prepared, original.validation, request, core)
              .flatMap(_ => _unchanged_decline_candidate_c(prepared, core)))
        } yield saved.record
        case Frontier(cursor) if cursor.from == source.current && cursor.controller.stage == O.Stage.Review &&
            cursor.from.causation.value.startsWith(GoalPhaseReviewEvidenceRecovery.cause) &&
            cursor.reviewEvidence.exists(_._2 == request) => Consequence.success(cursor.from)
        case _ => F.invalid("Review evidence resubmission requires the current issued Step repair or its retained replacement")
      }
      result <- F.waitC(record, "Review evidence resubmission retained",
        "Ordinary Advance continues independent review with the original checks and selected evidence.")
    } yield result

    private def _review_evidence_source_c(prepared: Prepared): Consequence[GoalPhaseReviewEvidenceRecovery.Source] = for {
      order <- _work_order_c(prepared)
      _ <- if (prepared.input.kind == "RepairStep" && prepared.nativeReview.isEmpty &&
          !programRepairSelected(prepared.work) &&
          order.requirement.disposition.exists(_.placement == ExecutionPlacement.Delegated) &&
          prepared.nativeProgramRepair.forall(progress => _review_repair_finished(progress, prepared.input)))
        Consequence.unit else F.invalid("Review evidence resubmission requires issued caller work with all provider and File effects accounted for")
      validation <- prepared.validation.map(Consequence.success)
        .getOrElse(F.invalid("Review evidence resubmission has no original passed validation"))
      reviewed <- prepared.lastSemanticResult.map(Consequence.success)
        .getOrElse(F.invalid("Review evidence resubmission has no actual prior review result"))
      candidate <- prepared.revieworigincandidate.map(Consequence.success)
        .getOrElse(F.invalid("Review evidence resubmission has no original retained Step candidate"))
    } yield GoalPhaseReviewEvidenceRecovery.Source(prepared.source, prepared.pending, prepared.work, prepared.input,
      prepared.controller, validation, reviewed, candidate)

    private def _review_repair_finished(progress: ProgramRepair.Progress, input: S.Request): Boolean = {
      val terminal = Set("returned-unusable", "not-dispatched")
      val claude = Set("not-started", "refused", "skipped")
      progress.application.isEmpty && progress.pendingSlot.isEmpty &&
        progress.attempt.outcome.exists(value => terminal(value.status)) &&
        progress.followup.forall(value => value.phase == "result" && value.result.exists(result => terminal(result.status))) &&
        progress.units.forall(_.outcome.exists(value => terminal(value.status))) &&
        (progress.claude.toVector ++ progress.groupedClaude.values).forall(_.value.outcome.exists(value => claude(value.status))) &&
        ProgramRepair.proposal(progress, input, d.target.root).isEmpty
    }

    private def _unused_review_evidence_c(actions: Set[String]): Consequence[Unit] =
      if (!actions("evidence-materials")) Consequence.unit
      else F.invalid("This checked Step candidate already used review evidence resubmission")

    private def _verify_review_material_c(prepared: Prepared, validation: GoalPhaseNativeValidation.Saved,
      request: GoalPhaseReviewEvidenceRecovery.Request, core: ActionCall.Core): Consequence[Unit] = for {
      step <- prepared.input.selectedPlan.steps.find(value => prepared.input.stepIdentity.contains(value.identity))
        .map(Consequence.success).getOrElse(F.invalid("Review evidence resubmission has no selected Step"))
      context <- prepared.input.review.map(Consequence.success)
        .getOrElse(F.invalid("Review evidence resubmission has no issued review source context"))
      input = prepared.input.copy(candidate = Some(request.candidate), checksReceipt = Some(request.checksReceipt))
      selection = Some(request.material)
      index <- _review_material_index_c(core, input, request.candidate, step.ownedPaths, context, selection)
      limit <- GoalPhaseApiReview.packageLimitC(core)
      selected <- GoalPhaseReviewMaterial.selectC(core, input, validation, index, limit, selection)
      _ <- _admit_review_material_c(selected)
    } yield ()

    private def _admit_review_material_c(selected: io.circe.Json): Consequence[Unit] = {
      val sections = Vector("checks" -> "stdout", "readOnlyDefinitions" -> "text", "sourceRanges" -> "text")
      val rows = sections.flatMap { (section, field) =>
        selected.hcursor.downField(section).focus.flatMap(_.asArray).toVector.flatten.map(_ -> field)
      }
      val refusals = Set("source-outside-issued-review-scope", "definition-outside-issued-review-scope",
        "build-component-not-referenced", "build-component-declaration-unavailable",
        "candidate-build-reference-unavailable", "candidate-build-reference-limit")
      val unavailable = (selected +: rows.map(_._1)).flatMap(_.hcursor.get[String]("unavailable").toOption).distinct
      unavailable.find(refusals) match {
        case Some(reason) => F.invalid("Review evidence resubmission cannot authorize selected material: " + reason)
        case None if rows.exists((row, field) => row.hcursor.get[String](field).toOption.exists(_.trim.nonEmpty)) =>
          Consequence.unit
        case None => F.invalid("Review evidence resubmission has no available selected material" +
          Option.when(unavailable.nonEmpty)(unavailable.mkString(" (", ", ", ")")).getOrElse(""))
      }
    }

    private def _resume_deferred_planning_c(identity: String, revision: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      expected <- revision.toLongOption.filter(value => value > 0 && value < Long.MaxValue && value.toString == revision)
        .map(value => Consequence.success(InstanceRevision(value)))
        .getOrElse(F.invalid("Deferred planning resumption requires its exact positive native revision"))
      source <- F.sessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      result <- located match {
        case Paused(cursor, _, false) if cursor.reopenedPlanning.nonEmpty && cursor.from == source.current &&
            cursor.from.revision == expected && cursor.from.lifecycle == Lifecycle.Active && cursor.from.suspension.isEmpty => for {
          _ <- _deferred_planning_candidate_c(cursor, core)
          question <- _human_source_c(source, cursor)
          output <- _human_output_c(question, cursor.findings, core)
        } yield output
        case Human(question, findings, _) if question.reopenedPlanning.nonEmpty && question.from.revision == expected &&
            source.current.revision == expected.next && source.current.suspension.exists(boundary =>
              boundary.continuationIdentity.value == H.identity(question).value && boundary.expectedRevision == source.current.revision) =>
          _human_output_c(question, findings, core)
        case _ => F.invalid("Deferred planning resumption requires the current accepted Defer for its exact captured Plan question")
      }
    } yield result

    private def _deferred_planning_candidate_c(cursor: Cursor, core: ActionCall.Core): Consequence[Unit] =
      cursor.controller.candidate.fold(Consequence.unit) { expected => for {
        saved <- cursor.candidate.filter(_.payload.candidate.contains(expected)).map(Consequence.success)
          .getOrElse(F.invalid("Deferred planning has no original retained candidate"))
        actual <- G.observeC(core)
        tree <- G.indexTreeC(core)
        _ <- if (actual.head == expected.head && tree == expected.tree &&
            GoalPhaseNativeCandidateBoundary.scopedDirty(actual.dirty, saved.payload.stagedPaths, staged = true))
          Consequence.unit else F.invalid("Deferred planning candidate changed since the accepted Defer")
      } yield () }

    private def _reselect_review_tests_c(identity: String, raw: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      direction <- GoalPhaseReviewTestReselection.inputC(raw)
      pair <- _validation_recovery_location_c(identity, core)
      (source, located) = pair
      _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
      cursor <- located match {
        case Frontier(value) if value.from == source.current && value.controller.stage == O.Stage.Decision =>
          Consequence.success(value)
        case _ => F.invalid("Review TestOnly reselection requires the current completed Step Decision")
      }
      saved <- _continue_review_test_reselection_c(source, cursor, core, Some(direction), None)
      result <- F.waitC(saved.validation.record, "Review TestOnly reselection retained",
        "Ordinary Advance validates the admitted replacement and keeps the original completed checks.")
    } yield result

    private def _continue_review_test_reselection_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      input: Option[GoalPhaseReviewTestReselection.Direction], replay: Option[InstanceRecord]):
        Consequence[GoalPhaseNativeValidation.AdmissionResume] = for {
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Review TestOnly reselection has no exact candidate"))
      validation <- cursor.validation.map(Consequence.success).getOrElse(F.invalid("Review TestOnly reselection has no completed check"))
      saved <- GoalPhaseNativeValidation.reselectReviewTestsC(source, d, core, candidate, cursor.controller,
        cursor.from, validation, cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.dependencyChain,
        input, replay)
    } yield saved

    private def _observe_review_followup_failure_c(identity: String, resource: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      source <- F.sessionC(identity, d, definition, core)
      _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- _validation_recovery_source_c(source, located)
      (_, cursor, frontier) = selected
      _ <- if (cursor.controller.stage == O.Stage.Validation && cursor.from == source.current) Consequence.unit
        else F.invalid("Retained review TestOnly failure requires its current Step Validation frontier")
      evidence <- GoalPhaseReviewFollowupFailure.inputForCallC(core, resource)
      saved <- GoalPhaseNativeValidation.observeReviewFollowupFailureC(source, d, core, cursor.candidate.get,
        cursor.controller, frontier, cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.dependencyChain, evidence)
      result <- F.waitC(saved.record, "Review TestOnly failure observed",
        "The original process result remains unrecorded. Ordinary Advance handles the observed failure without replay.")
    } yield result

    private def _review_followup_input(cursor: Cursor): Option[(S.Request, ContinuationResult[S.Result])] =
      cursor.lastresult.filter { case (work, submitted) =>
        cursor.controller.stage == O.Stage.Review && work.kind == "ReviewStep" &&
          !cursor.deferredReviewTestGeneration.contains(cursor.controller.generation) &&
          work.generation < Long.MaxValue && cursor.controller.generation == work.generation + 1 &&
          work.selectedPlan == cursor.controller.plan && work.candidate == cursor.controller.candidate &&
          work.checksReceipt == cursor.controller.checksReceipt && submitted.result.value.outcome == "decision-needed"
      }

    private def _legacy_review_followup(cursor: Cursor, result: S.Result): Boolean =
      result.reviewFollowup.isEmpty && result.planRevision.isEmpty && result.dependencyProposal.isEmpty &&
        result.findings.isEmpty && cursor.decisioncontext.exists(direction =>
          direction.choice == "ResumeAssignedWork" && direction.decisionReference.nonEmpty &&
            direction.requestingResult == result && cursor.from.causation.value == direction.decisionReference.get.identity)

    private def _used_review_followups(cursor: Cursor, step: Option[String], candidate: Option[O.Snapshot]): Set[String] =
      cursor.reviewFollowupActions.collect { case (identity, snapshot, action)
          if step.contains(identity) && candidate.contains(snapshot) => action }

    private def _selected_review_material(cursor: Cursor, input: S.Request): Option[GoalPhaseReviewMaterial.Selection] =
      cursor.reviewEvidence.collect { case (step, request)
          if input.kind == "ReviewStep" && input.stepIdentity.contains(step) &&
            input.candidate.contains(request.candidate) && input.checksReceipt.contains(request.checksReceipt) =>
        request.material
      }

    private def _review_scope_evidence_gap(cursor: Cursor): Boolean =
      cursor.controller.stage == O.Stage.Decision && cursor.controller.decisionSource.contains(O.Stage.Review) &&
        cursor.lastresult.exists { case (work, submitted) =>
          work.kind == "ReviewStep" && work.generation == cursor.controller.generation &&
            work.selectedPlan == cursor.controller.plan && work.candidate == cursor.controller.candidate &&
            work.checksReceipt == cursor.controller.checksReceipt && cursor.validation.exists(_.payload.outcome.contains("passed")) &&
            work.review.exists(_.priorReviews.exists(prior => prior.kind == "ReviewStep" &&
              prior.step == work.stepIdentity && work.candidate.contains(prior.candidate) &&
              work.checksReceipt.contains(prior.checksReceipt) && prior.result.reviewFollowup.exists(_.kind == "review-scope"))) &&
            GoalPhaseReviewFollowup.scopeEvidenceGap(submitted.result.value,
              _used_review_followups(cursor, work.stepIdentity, work.candidate))
        }

    private def _review_followup_validation_c(source: F.Session, cursor: Cursor, suites: Vector[String],
      core: ActionCall.Core, replay: Option[InstanceRecord] = None,
      pending: Option[(H.Source, InstanceRecord)] = None): Consequence[GoalPhaseNativeValidation.AdmissionResume] = for {
      original <- cursor.validation.map(Consequence.success).getOrElse(F.invalid("Review follow-up has no passed native validation"))
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Review follow-up has no retained candidate"))
      _ <- if (!_used_review_followups(cursor, Some(original.payload.step), Some(original.payload.candidate))("test-only") ||
          _review_followup_input(cursor).exists(_._2.result.value.reviewFollowup.exists(_.kind == "test-only")) ||
          // A successful reselection still permits one participant-selected new suite.
          original.payload.qualification.exists(q => GoalPhaseReviewTestReselection.captured(q.target).nonEmpty)) Consequence.unit
        else F.invalid("This Step candidate already used its TestOnly follow-up")
      saved <- GoalPhaseNativeValidation.reviewFollowupC(source, d, core, candidate, cursor.controller, pending.fold(cursor.from)(_._2),
        original, suites, replay, evidenceGap = _review_scope_evidence_gap(cursor), pendingDecision = pending.map(_._1))
    } yield saved

    private def _review_followup_cursor(cursor: Cursor, saved: GoalPhaseNativeValidation.AdmissionResume): Cursor =
      cursor.copy(from = saved.validation.record, controller = saved.controller, validation = Some(saved.validation),
        reviewFollowupActions = cursor.reviewFollowupActions + ((saved.validation.payload.step,
          saved.validation.payload.candidate, "test-only")), nativeReview = None, reissuedUnknownReview = None,
        reviewTestOrigin = cursor.validation)

    private def _review_test_deferral_cursor(cursor: Cursor, saved: GoalPhaseReviewTestDeferral.Saved): Cursor =
      cursor.copy(from = saved.record, controller = saved.controller, validation = Some(saved.validation),
        issues = Some(saved.issues), nativeReview = None, reissuedUnknownReview = None, reviewTestOrigin = None,
        // The answered test request stays in history and must not select its tests again.
        deferredReviewTestGeneration = Some(saved.controller.generation))

    private def _missing_suite_frontier(cursor: Cursor): Boolean =
      cursor.controller.stage == O.Stage.Review && cursor.dailyReviewRetry.isEmpty &&
        (cursor.nativeReview.exists(NativeReviewAttempt.returnedUnconfirmed) ||
          (cursor.reissuedUnknownReview.isEmpty && cursor.nativeReview.forall(review =>
            review.value.outcome.exists(_.status == "not-dispatched") && review.grouped.isEmpty &&
            review.followup.forall(round =>
              round.value.second.contains(NativeReviewAttempt.skippedFollowup(round.value.first))))))

    private def _missing_candidate_suite(cursor: Cursor, suite: String): Boolean =
      _missing_suite_frontier(cursor) && cursor.candidate.exists(candidate =>
        cursor.validation.exists(validation => GoalPhaseReviewFollowup.missingCandidateSuite(suite,
          candidate.payload.changedPaths, validation.payload.receipts)))

    private def _select_review_followup_c(identity: String, suite: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      source <- F.sessionC(identity, d, definition, core)
      _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core)
      cursor <- located match {
        case Frontier(value) if value.from == source.current && (_missing_candidate_suite(value, suite) ||
            _review_scope_evidence_gap(value) || _review_followup_input(value).exists(pair => _legacy_review_followup(value, pair._2.result.value))) =>
          Consequence.success(value)
        case Human(question, _, value) if _review_scope_evidence_gap(value) && source.current.suspension.exists(boundary =>
            source.current.revision == question.from.revision.next &&
              boundary.continuationIdentity.value == H.identity(question).value) =>
          Consequence.success(value)
        case Paused(value, _, false) if value.nativeReview.exists(review =>
            review.record == source.current && NativeReviewAttempt.returnedUnconfirmed(review)) &&
            _missing_candidate_suite(value, suite) =>
          Consequence.success(value.copy(from = source.current))
        case _ => F.invalid("The requested suite is not missing from an available Step Review or an admitted legacy follow-up")
      }
      pending = located match {
        case Human(question, _, _) => Some(question -> source.current)
        case _ => None
      }
      saved <- _review_followup_validation_c(source, cursor, Vector(suite), core, pending = pending)
      result <- F.waitC(saved.validation.record, "Missing review validation selected",
        "The exact retained candidate and successful checks are preserved. Ordinary Advance runs only the selected TestOnly check, then independent review.")
    } yield result

    private def _reissue_unknown_review_c(identity: String, attempt: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      source <- F.sessionC(identity, d, definition, core)
      _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Paused(value, _, false) if value.reissuedUnknownReview.isEmpty => Consequence.success(value)
        case _ => F.invalid("The review reissue requires a current UNKNOWN review with unused continuation")
      }
      old <- cursor.nativeReview.filter(value => value.value.binding.attempt == attempt &&
          value.record == source.current && NativeReviewAttempt.reissuable(value))
        .map(Consequence.success).getOrElse(F.invalid("The selected review is not the current returned UNKNOWN attempt"))
      result <- _reissue_review_c(source, cursor, old, core, automatic = false)
    } yield result

    private def _reissue_review_c(source: F.Session, cursor: Cursor, old: NativeReviewAttempt.Retained,
      core: ActionCall.Core, automatic: Boolean):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      semantic <- cursor.controller.next match {
        case value: O.Semantic if _is_review_kind(value.key.kind.toString) => Consequence.success(value)
        case _ => F.invalid("The selected UNKNOWN attempt has no current independent review")
      }
      plan <- _semantic_draft_c(source, cursor.copy(nativeReview = None), semantic)
      _ <- d.reviewInstallation.map(_.validateC).getOrElse(F.invalid("Independent review installation is unavailable"))
      _ <- _preissue_c(plan, core)
      _ <- if (NativeReviewAttempt.returnedResultRejection(old)) for {
        captured <- _capture_assigned_c(plan, Vector.empty, core)
        order <- _work_order_c(captured)
        _ <- if (order.requirement.disposition.exists(value => value.placement == ExecutionPlacement.Delegated &&
            value.independence == ExecutionIndependence.Required && old.value.binding.origin.contains(value.originContextIdentity)))
          Consequence.unit else F.invalid("The review reissue crosses its retained independent authority")
      } yield () else Consequence.unit
      _ <- if (GoalPhaseQualification.satisfied(d, plan.controller, plan.validation, core)) Consequence.unit
        else F.invalid("The current candidate does not meet the retained review qualification")
      saved <- NativeReviewAttempt.reissueC(source, d.configuration, core, old, automatic)
      wait <- F.waitC(saved, "Review reissue authorized", "Original provider outcome remains UNKNOWN")
      result <- _after_native_c(source, cursor.copy(from = old.record), wait, core)
    } yield result

    private def _worktree_invocation_settled(result: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult): Boolean =
      Set("Request", "Human").contains(result.kind) || ManagedDevelopmentRuntime.settledValidationWait(result) ||
        (result.kind == "Terminal" && result.completion.exists(c => c.synchronization.state == "succeeded" ||
          (c.synchronization.state == "deferred" && c.synchronization.childSessionId.isEmpty)))

    private def _advance_permitted_c(identity: String, retained: F.Session, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      closure <- CompletionRecordContinuation.retainedC(retained.storage, retained.current, core)
      completed <- closure match {
        case Some(value) => Consequence.success(Some(NativeWorkflowOperationOutput.goalWait(identity,
          "Completion scope " + value.scope + " " + value.identity + "; original terminal " + value.terminalRevision +
            "; record commit " + value.recordCommit.getOrElse("unfinished") + ". " + value.message,
          "completion-record-closure").copy(kind = value.kind, outcome = Some(if (value.kind == "Terminal") "completed" else "incomplete"))))
        case None => GoalPhasePostCompletionSync.retainedC(retained, d, core, acknowledgement)
      }
      result <- completed match {
        case Some(value) => Consequence.success(value)
        case None => _advance_retained_c(identity, retained, core)
      }
    } yield result

    private def _advance_retained_c(identity: String, retained: F.Session, core: ActionCall.Core, recovered: Boolean = false):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      _initial_cursor_c(retained).flatMap(initial => _walk_traced(retained, initial, core) match {
        case (_, Consequence.Success(located)) => _advance_located_c(identity, retained, located, core)
        case (last, Consequence.Failure(refusal)) => last.port._recover_c(identity, retained, last.cursor, refusal, core, recovered)
      })

    private def _advance_located_c(identity: String, retained: F.Session, selected: Located, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      located <- Consequence.success(selected)
      result <- located match {
        case Human(human, _, cursor) if human.sourceHistoryRecovery.nonEmpty && d.sourceHistoryObservation.nonEmpty => for {
          original <- GoalPhaseNativeHistory.prefixC(retained.current,
            InstanceRevision(human.sourceHistoryRecovery.get.sourceRevision.toLong))
          result <- _automatic_history_c(retained, cursor, GoalPhaseSourceHistoryNormalization.Source(
            retained, original, human.controller, human.sourceHistoryRecovery.get, Some(human),
            primaryRepair = _active_primary_repair(cursor)), core)
        } yield result
        case Paused(cursor, _, false) if cursor.sourceHistoryRecovery.nonEmpty && cursor.inspectionSource.nonEmpty =>
          _automatic_history_c(retained, cursor, GoalPhaseSourceHistoryNormalization.Source(retained,
            cursor.inspectionSource.get, cursor.controller, cursor.sourceHistoryRecovery.get,
            primaryRepair = _active_primary_repair(cursor)), core)
        case _ if d.sourceHistoryObservation.nonEmpty =>
          F.invalid("Source-history observation has no exact current unresolved source-history frontier; no other work or question may be superseded")
        // Start with the retained Step Decision before resolving the live Git workspace.
        case Frontier(cursor) if cursor.controller.stage == O.Stage.Decision &&
            cursor.controller.decisionSource.contains(O.Stage.Validation) =>
          _step_test_report_source_c(cursor).flatMap {
            case Some(selected) => _admit_step_test_report_c(retained, cursor, selected, core)
            case None if _admission_reassessment_ready(cursor) => _advance_admission_reassessment_c(retained, cursor, core)
            case None if _admission_reassessment_ready(cursor, structuredRerun = true) &&
                GoalPhaseNativeValidation.requireStructuredAdmissionProducerC(core).isSuccess =>
              _advance_admission_reassessment_c(retained, cursor, core, structuredRerun = true)
            case None => F.sessionC(identity, d, definition, core).flatMap(_advance_session_c(_, core))
          }
        case Frontier(cursor) if cursor.controller.stage == O.Stage.PhaseClosing &&
            GoalPhasePostCompletionSync.usesLocalPolicy(retained, cursor.completionDirection) =>
          _frontier_c(retained, cursor, core)
        // Admission and intent persistence must precede even the normal entry's Git observations.
        case Frontier(cursor) if cursor.sourceHistoryAutomatic.nonEmpty || cursor.sourceHistoryNormalization.nonEmpty || cursor.candidateObservation.nonEmpty || cursor.wholePhaseCandidateRecovery.nonEmpty =>
          _dispatch_c(retained, cursor, core)
        case Frontier(cursor) if cursor.controller.stage == O.Stage.Implementation &&
            cursor.controller.repairDirective.exists(_.reason.startsWith("Human-requested reconciliation: ")) =>
          _dispatch_c(retained, cursor, core)
        case Paused(cursor, reason, false) if cursor.controller.stage == O.Stage.InspectCandidate &&
            cursor.inspectionSource.nonEmpty && cursor.candidateObservation.isEmpty &&
            GoalPhaseNativeCandidate.isCurrentStagingFrontier(retained.current) =>
          GoalPhaseNativeCandidate.resumeCurrentStagingC(retained, d, core, cursor.inspectionSource.get,
            cursor.controller, acknowledgement, cursor.documentpolicy, N.managementPaths(cursor.findings),
            cursor.completedCandidates).flatMap {
            case Some(saved) => F.waitC(saved.record, "Current selected staging retained", "Continue ordinary validation")
              .flatMap(_after_native_c(retained, cursor, _, core))
            case None => _wait_cursor_c(cursor, reason)
          }
        case Work(plan) if plan.input.kind == "ImplementStep" &&
            plan.input.repairDirective.exists(_.reason.startsWith("Human-requested reconciliation: ")) =>
          _work_output_c(plan, core)
            .map(NativeWorkflowOperationOutput.withFindingRecording(_, plan.findings))
        case Paused(cursor, reason, false) if cursor.sourceHistoryAutomatic.nonEmpty || cursor.sourceHistoryNormalization.nonEmpty || cursor.candidateObservation.nonEmpty || cursor.wholePhaseCandidateRecovery.nonEmpty =>
          _wait_cursor_c(cursor, reason)
        case _ => F.sessionC(identity, d, definition, core).flatMap(
          _advance_session_c(_, core, retryProviderAt = Some(retained.current.revision)))
      }
    } yield result

    private def _automatic_history_c(session: F.Session, cursor: Cursor,
      source: GoalPhaseSourceHistoryNormalization.Source, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      target <- GoalPhaseSourceHistoryNormalization.currentTargetC(source, core)
      _ <- GoalPhaseSourceHistoryNormalization.requireQuestionC(session, core, target, source.human)
      result <- d.sourceHistoryObservation match {
        case Some(observation) => for {
          saved <- T.selectC(source, d, core, observation)
          result <- F.waitC(saved.record, "Automatic source-history selection retained",
            "Exact caller terminal observation and existing native authority retained; the original File intent remains UNKNOWN. Separate ordinary Advance reconciles current text.")
        } yield result
        case None => for {
          observed <- T.currentObservationC(core, target)
          result <- F.waitC(session.current, "Source-history invocation observation required", observed +
            (if (target.recovery.intent.invocation.isEmpty)
              " Legacy UNKNOWN has no retained invocation association; automatic termination proof is unavailable. Existing explicit recovery/adoption remains available."
            else " Supply the finite actual caller observation through sourceHistoryObservationResource on ordinary Advance. No new technical Human question is issued."))
        } yield result
      }
    } yield result

    def describeRepairPolicyC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseRepairPolicyDescriptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseRepairPolicyDescriptionResult] =
      _repair_policy_source_c(input.sessionId, core).flatMap(GoalPhaseRepairPolicyAdoption.describeC(_, input.restoration, core))

    def adoptRepairPolicyC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseRepairPolicyAdoptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseRepairPolicyAdoptionResult] =
      _repair_policy_source_c(input.sessionId, core).flatMap(GoalPhaseRepairPolicyAdoption.adoptC(_, d, core, input))

    private def _repair_policy_source_c(identity: String, core: ActionCall.Core): Consequence[GoalPhaseRepairPolicyAdoption.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- located match {
        case Frontier(cursor) if cursor.from == source.current && cursor.controller.closureIntent.isEmpty =>
          Consequence.success(GoalPhaseRepairPolicyAdoption.Source(source, cursor.from, cursor.controller,
            lastResult = cursor.lastresult))
        case Human(human, _, _) => for {
          next <- GoalPhaseNativeHistory.nextC(source.current, human.from)
          _ <- if (next.exists(entry => entry.revision == source.current.revision && entry.suspension.nonEmpty))
            Consequence.unit else F.invalid("Repair policy adoption requires the exact unanswered Human question")
        } yield GoalPhaseRepairPolicyAdoption.Source(source, source.current, human.controller, Some(human),
          Some(human.input -> human.result))
        case _ => F.invalid("Collect issued work and reconcile unknown native effects before repair policy adoption")
      }
    } yield selected

    def describeQualificationC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseQualificationDescriptionResult] =
      _qualification_source_c(identity, core).flatMap(GoalPhaseQualification.describeC(_, d, core))

    def selectQualificationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseQualificationSelectionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseQualificationSelectionResult] =
      _qualification_source_c(input.sessionId, core).flatMap(GoalPhaseQualification.selectC(_, d, core, input))

    private def _qualification_source_c(identity: String, core: ActionCall.Core): Consequence[GoalPhaseQualification.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.from == source.current && value.validation.isEmpty &&
            Set(O.Stage.Validation, O.Stage.PhaseValidation)(value.controller.stage) &&
            !value.from.causation.value.startsWith("ordered-qualification-selected:") => Consequence.success(value)
        case _ => F.invalid("Qualification needs current unstarted Validation; issued review and unknown or completed checks cannot be rebound")
      }
      _ <- if (cursor.controller.stage == O.Stage.Validation &&
          cursor.controller.stepFixCheckSuppression.isEmpty &&
          GoalPhaseStepFixCheckSuppression.configured(d, cursor.controller).nonEmpty ||
          cursor.controller.stage == O.Stage.PhaseValidation && cursor.controller.phaseFixCheckDeferral.isEmpty &&
            GoalPhaseFixCheckDeferral.configuration(d).nonEmpty &&
            GoalPhaseFixCheckDeferral.configuredOmitted(d, cursor.controller).nonEmpty)
        F.invalid("Advance must retain the current FixCheck exclusion before issuing a qualification selection")
      else Consequence.unit
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Qualification needs the actual native candidate"))
      _ <- if (_reconstructed_validation_strategy(cursor) && !_validation_strategy_c(source, cursor, candidate).isSuccess)
        F.invalid("Advance must adopt the current reconstructed Phase and Step strategies before selecting qualification")
      else Consequence.unit
    } yield GoalPhaseQualification.Source(source, cursor.from, cursor.controller, candidate)

    def describeStepReviewC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseStepReviewDescriptionResult] =
      _current_step_review_source_c(identity, core).flatMap(GoalPhaseStepReviewRequest.describeC(_, core))

    def requestStepReviewC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseStepReviewRequestInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseStepReviewRequestResult] =
      _current_step_review_source_c(input.sessionId, core).flatMap(GoalPhaseStepReviewRequest.requestC(_, d, core, input))

    def describeProtectedHistoryReviewC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseProtectedHistoryReviewDescriptionResult] =
      _protected_history_target_c(identity, core).map(result => HistoryReview.describe(result._2))

    def adoptProtectedHistoryReviewC(identity: String, reviewSession: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      selected <- _protected_history_target_c(identity, core)
      (source, target) = selected
      review <- HistoryReview.evidenceC(d, target, reviewSession, core)
      saved <- HistoryReview.saveC(source, d, review, core)
      result <- F.waitC(saved, "Protected history review adopted",
        "Ordinary Advance can dispatch the adopted Step on the same qualified history.")
    } yield result

    private def _protected_history_target_c(identity: String, core: ActionCall.Core):
      Consequence[(F.Session, HistoryReview.Target)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      _ <- WorkflowForceClosure.requireOpenC(source.current)
      _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.from == source.current && value.from.lifecycle == Lifecycle.Active &&
            value.from.suspension.isEmpty && value.controller.stage == O.Stage.Implementation =>
          Consequence.success(value)
        case _ => F.invalid("Protected history review requires the active unissued Implementation frontier")
      }
      selection <- _step_binding_c(cursor)
      (binding, predecessors) = selection
      _ <- if (cursor.stepStrategy.exists(saved => GoalPhaseStepStrategy.adopted(saved.value, binding))) Consequence.unit
        else F.invalid("Protected history review requires the adopted advisory Step design")
      _ <- _protected_history_base_c(binding.base, core)
      effects <- _outstanding_history_c(cursor, predecessors, core)
      _ <- if (effects.nonEmpty) Consequence.unit else F.invalid("No unqualified protected predecessor effects remain")
      paths = effects.flatMap(_.files.map(_.path.value)).distinct.sorted
    } yield source -> HistoryReview.Target(identity, cursor.from.revision.value, source.participantIdentity,
      d.target.root.toString, d.target.localBranch, cursor.controller.plan, binding.step.identity, binding.base,
      paths, effects.map(HistoryReview.effect))

    private def _step_review_source_c(source: F.Session, cursor: Cursor): Consequence[GoalPhaseStepReviewRequest.Source] = for {
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Step review has no retained candidate"))
      validation <- cursor.validation.map(Consequence.success).getOrElse(F.invalid("Step review has no retained checks"))
      _ <- if (!cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(step =>
          cursor.issuedStepReviews(step.identity -> cursor.controller.generation))) Consequence.unit
        else F.invalid("A ReviewStep was already issued for this generation")
    } yield GoalPhaseStepReviewRequest.Source(source, cursor.from, cursor.controller, candidate, validation)

    private def _current_step_review_source_c(identity: String, core: ActionCall.Core):
      Consequence[GoalPhaseStepReviewRequest.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.from == source.current && value.controller.stage == O.Stage.Closing &&
            value.stepReviewRequest.isEmpty => Consequence.success(value)
        case _ => F.invalid("Step review requires the current conditional Closing frontier before any closure attempt")
      }
      selected <- _step_review_source_c(source, cursor)
      _ <- GoalPhaseStepReviewRequest.targetC(selected)
      frontier <- GoalPhaseNativeHistory.prefixC(source.current,
        InstanceRevision(selected.validation.payload.sourceRevision.toLong))
      _ <- GoalPhaseNativeValidation.preconditionsC(source, d, core, selected.candidate, cursor.controller,
        Some(frontier), cursor.documentpolicy, N.managementPaths(cursor.findings), Some(cursor.dependencyChain))
      _ <- _dependency_freshness_c(cursor, core)
    } yield selected

    def describeCompletionPolicyC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseCompletionPolicyDescriptionResult] =
      _completion_policy_source_c(identity, core).flatMap(GoalPhaseCompletionPolicyAdoption.describeC(_, core))

    def adoptCompletionPolicyC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseCompletionPolicyAdoptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseCompletionPolicyAdoptionResult] =
      _completion_policy_source_c(input.sessionId, core).flatMap(GoalPhaseCompletionPolicyAdoption.adoptC(_, d, core, input))

    private def _completion_policy_source_c(identity: String, core: ActionCall.Core):
      Consequence[GoalPhaseCompletionPolicyAdoption.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.controller.stage == O.Stage.PhaseClosing && value.completionDirection.isEmpty =>
          Consequence.success(value)
        case Paused(value, _, true) if value.controller.stage == O.Stage.PhaseClosing && value.completionDirection.isEmpty =>
          Consequence.success(value)
        case _ => F.invalid("Completion policy adoption requires its original unsuspended PhaseClosing frontier")
      }
      _ <- if (cursor.from == source.current) Consequence.unit else F.invalid("Completion policy frontier is not current")
    } yield GoalPhaseCompletionPolicyAdoption.Source(source, cursor.from, cursor.controller, cursor.legacyClosure)

    def describeRemainingPlanC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseRemainingPlanDescriptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseRemainingPlanDescriptionResult] =
      if (Replan.selects(input.proposal)) for {
        source <- F.retainedSessionC(input.sessionId, d, definition, core)
        pending <- _structural_replan_source_c(source, core)
        description <- Replan.describeC(pending, d, core, input.proposal)
      } yield description
      else K.selectsProposalC(input.proposal).flatMap(inventory => _remaining_plan_direction_c(input.sessionId, core, inventory)(
        GoalPhaseRemainingPlanAdoption.describeC(_, d, core, input.proposal), K.describeC(_, d, core, input.proposal)))

    def adoptRemainingPlanC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseRemainingPlanAdoptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseRemainingPlanAdoptionResult] =
      if (Replan.selects(input.target)) for {
        target <- Replan.inputTargetC(input.target)
        source <- F.retainedSessionC(input.sessionId, d, definition, core)
        retained <- Replan.alreadyAdoptedC(source, d, core, target, input)
        adopted <- retained.fold(_structural_replan_source_c(source, core).flatMap(
          Replan.adoptC(_, d, core, target, input)))(Consequence.success)
      } yield adopted
      else _remaining_plan_direction_c(input.sessionId, core, K.selectsTarget(input.target))(
        GoalPhaseRemainingPlanAdoption.adoptC(_, d, core, input), K.adoptC(_, d, core, input))

    private def _structural_replan_source_c(source: F.Session, core: ActionCall.Core): Consequence[Replan.Source] = for {
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- located match {
        case Work(prepared) if prepared.pending == source.current && prepared.input.kind == "ImplementStep" =>
          Consequence.success(Replan.Source(source, prepared.pending, prepared.controller, prepared.work, prepared.input))
        case _ => F.invalid("Structural replan requires the original current Implementation assignment")
      }
    } yield selected

    def describeReviewPurposeRepairC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseReviewPurposeRepairDescriptionResult] =
      _purpose_repair_source_c(identity, core).flatMap(GoalPhaseLegacyPurposeRepairContinuation.describeC(_, core))

    def admitReviewPurposeRepairC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseReviewPurposeRepairInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseReviewPurposeRepairResult] =
      _purpose_repair_source_c(input.sessionId, core).flatMap(GoalPhaseLegacyPurposeRepairContinuation.admitC(_, d, core, input))

    private def _purpose_repair_source_c(identity: String, core: ActionCall.Core): Consequence[H.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- located match {
        case Human(value, _, _) => Consequence.success(value)
        case _ => F.invalid("purpose repair requires its current unanswered legacy Review Human frontier")
      }
    } yield selected

    def describeReleaseRepairContinuationC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseReleaseRepairContinuationDescriptionResult] =
      _purpose_repair_source_c(identity, core).flatMap(GoalPhaseReleaseRepairContinuation.describeC(_, d, core))

    def recoverReleaseRepairContinuationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseReleaseRepairContinuationRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseReleaseRepairContinuationRecoveryResult] =
      _purpose_repair_source_c(input.sessionId, core).flatMap(GoalPhaseReleaseRepairContinuation.recoverC(_, d, core, input))

    def describeFailedPhaseRepairC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseFailedPhaseRepairDescriptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseFailedPhaseRepairDescriptionResult] =
      _failed_phase_repair_source_c(input.sessionId, core)
        .flatMap(GoalPhaseFailedPhaseRepairAdoption.describeC(_, d, core, input.proposal))

    def describeValidationRepairC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRepairDescriptionInput,
      core: ActionCall.Core, readText: String => Consequence[String]):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRepairDescriptionResult] =
      _validation_repair_source_c(input.sessionId, core).flatMap(GoalPhaseValidationRepairAdoption.describeC(_, d, core, input, readText))

    def adoptValidationRepairC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRepairAdoptionInput,
      core: ActionCall.Core, readText: String => Consequence[String]):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRepairAdoptionResult] =
      _validation_repair_source_c(input.sessionId, core).flatMap(GoalPhaseValidationRepairAdoption.adoptC(_, d, core, input, readText))

    private def _validation_repair_source_c(identity: String, core: ActionCall.Core): Consequence[GoalPhaseValidationRepairAdoption.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.controller.stage == O.Stage.Decision && value.validation.nonEmpty && value.candidate.nonEmpty => Consequence.success(value)
        case Paused(value, _, false) if value.controller.stage == O.Stage.PhaseValidation && value.validation.nonEmpty && value.candidate.nonEmpty => Consequence.success(value)
        case _ => F.invalid("Validation repair requires its original current whole-Phase incomplete Decision or latest pending intent")
      }
      _ <- if (cursor.from == source.current) Consequence.unit else F.invalid("Validation repair frontier is not current")
    } yield _validation_repair_source(source, cursor)

    private def _validation_repair_source(source: F.Session, cursor: Cursor): GoalPhaseValidationRepairAdoption.Source =
      GoalPhaseValidationRepairAdoption.Source(source, cursor.from, cursor.controller, cursor.candidate.get,
        cursor.validation.get, cursor.documents.nonEmpty, cursor.documentpolicy, N.managementPaths(cursor.findings),
        Some(cursor.dependencyChain))

    private def _resume_validation_repair_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[WalkStep] = {
      val original = _validation_repair_source(source, cursor)
      for {
        retained <- GoalPhaseValidationRepairAdoption.retainedC(original, d, core)
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          candidate = None, validation = None, decisioncontext = None, recordingCandidate = None,
          inspectionSource = None, lastresult = None, candidateObservation = None, candidateObservationContinuation = None,
          wholePhaseCandidateRecovery = None, sourceHistoryRecovery = None, sourceHistoryContinuation = None,
          validationRepair = Some(original -> retained.direction)))
      } yield result
    }

    def adoptFailedPhaseRepairC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseFailedPhaseRepairAdoptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseFailedPhaseRepairAdoptionResult] =
      _failed_phase_repair_source_c(input.sessionId, core)
        .flatMap(GoalPhaseFailedPhaseRepairAdoption.adoptC(_, d, core, input))

    private def _failed_phase_repair_source_c(identity: String, core: ActionCall.Core):
      Consequence[GoalPhaseFailedPhaseRepairAdoption.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- located match {
        case Frontier(cursor) if cursor.controller.stage == O.Stage.Decision &&
            cursor.controller.decisionSource.contains(O.Stage.PhaseValidation) &&
            cursor.candidate.nonEmpty && cursor.validation.nonEmpty => Consequence.success(
          GoalPhaseFailedPhaseRepairAdoption.Source(source, cursor.from, cursor.controller,
            cursor.candidate.get, cursor.validation.get, cursor.documents.nonEmpty, Some(cursor.dependencyChain)))
        case _ => F.invalid("Phase repair adoption requires the exact original terminal Failed or confirmed timeout Phase Decision")
      }
    } yield selected

    private def _remaining_plan_direction_c[A](identity: String, core: ActionCall.Core, inventory: Boolean)(
      remaining: H.Source => Consequence[A], phaseInventory: K.Source => Consequence[A]): Consequence[A] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = inventory)
      result <- located match {
        case Frontier(cursor) if cursor.controller.awaitingHeldPhaseDeferral && cursor.from == source.current =>
          _held_phase_deferral_source_c(source, cursor).flatMap(remaining)
        case Human(human, _, cursor) if inventory =>
          _phase_inventory_human_source_c(source, cursor, human, None).flatMap(phaseInventory)
        case Paused(cursor, _, false) if inventory && cursor.deferredHuman.nonEmpty =>
          _phase_inventory_human_source_c(source, cursor, cursor.deferredHuman.get.human, cursor.deferredHuman).flatMap(phaseInventory)
        case Human(human, _, _) => remaining(human)
        case _ => F.invalid("remaining Plan adoption requires its actual unanswered Human or held Phase repair frontier")
      }
    } yield result

    private def _held_phase_deferral_source_c(source: F.Session, cursor: Cursor): Consequence[H.Source] = for {
      _ <- if (cursor.controller.awaitingHeldPhaseDeferral &&
          cursor.candidate.exists(saved => saved.payload.candidate == cursor.controller.candidate) &&
          cursor.validation.exists(saved => saved.payload.outcome.contains("passed") &&
            cursor.controller.candidate.contains(saved.payload.candidate))) Consequence.unit
        else F.invalid("held Phase deferral has no exact retained checked candidate")
      selected <- _human_source_c(source, cursor)
    } yield selected

    private def _phase_inventory_human_source_c(source: F.Session, cursor: Cursor, human: H.Source,
      deferred: Option[K.Deferred]): Consequence[K.Source] = cursor.lastresult match {
      case Some((input, result)) => K.sourceC(source, human.from, human.controller, input, result, Some(human), deferred)
        .flatMap(value => if (value.frontier == source.current) Consequence.success(value) else F.invalid("Phase inventory frontier is stale"))
      case None => F.invalid("Phase inventory lost its actual semantic request and result")
    }

    private def _phase_inventory_cursor(cursor: Cursor, saved: K.Saved): Cursor =
      cursor.copy(from = saved.record, controller = saved.controller, phaseInventory = Some(saved), deferredHuman = None,
        candidate = None, validation = None, decisioncontext = None, recordingCandidate = None,
        inspectionSource = None, candidateObservation = None, candidateObservationContinuation = None,
        wholePhaseCandidateRecovery = None)

    private def _current_inventory_source_c(source: F.Session, cursor: Cursor,
      human: Option[H.Source] = None): Consequence[Option[L.Source]] =
      if (cursor.dependencyAdmission.nonEmpty || cursor.dependencySourceDirection.nonEmpty ||
          cursor.sourceHistoryRecovery.nonEmpty || cursor.prerequisiteRecovery.exists(!_.complete) ||
          cursor.candidateObservation.nonEmpty || cursor.wholePhaseCandidateRecovery.nonEmpty)
        Consequence.success(None)
      else L.selectC(source, human.map(_.from).getOrElse(cursor.from), cursor.controller, cursor.lastresult, human)

    private def _current_inventory_cursor(cursor: Cursor, saved: L.Saved): Cursor =
      cursor.copy(from = saved.record, controller = saved.controller, candidate = None, validation = None,
        decisioncontext = None, recordingCandidate = None,
        documentInventoryRevision = cursor.documents.map(_ =>
          GoalPhaseNativeDocumentPlan.inventoryRevision(cursor.documentInventoryRevision, saved)))

    private def _current_inventory_covered(source: L.Source): Boolean =
      L.inventoryPathsC(source).toOption.exists(_.forall(d.candidatePaths.contains))

    private def _dependency_source_revision_source_c(identity: String, core: ActionCall.Core):
      Consequence[GoalPhaseDependencySourceRevision.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- located match {
        case Human(value, _, cursor) if cursor.dependencySourceDirection.isEmpty => for {
          predecessor <- cursor.dependencyAdmission.map(Consequence.success)
            .getOrElse(F.invalid("source revision requires an actual standing dependency admission"))
          _ <- cursor.dependencyChain.resolveC(predecessor)
        } yield GoalPhaseDependencySourceRevision.Source(value, predecessor,
          cursor.dependencyChain.accepted.map(a => GoalPhaseDependencySourceRevision.Ancestor(a.capture, a.closureRevision)),
          initialLineage = cursor.initialSourceLineage)
        case Human(value, _, cursor) if cursor.dependencySourceDirection.nonEmpty => for {
          original <- Consequence.success(cursor.dependencySourceDirection.get)
          _ <- if (value.input.stepIdentity.contains(original.target.step)) Consequence.unit
            else F.invalid("consumption succession requires the original source Step")
          _ <- cursor.dependencyChain.sourceC(original)
        } yield GoalPhaseDependencySourceRevision.Source(value, original.target.predecessor,
          original.target.ancestors, Some(original), cursor.dependencyApprovals, cursor.consumptionDirection)
        case _ => F.invalid("source revision requires the actual unanswered dependency Decision")
      }
    } yield selected

    def describeDependencySourceRevisionC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseDependencySourceRevisionDescriptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseDependencySourceRevisionDescriptionResult] =
      if (CanonicalSource.isProposal(input.proposal)) _canonical_source_c(input.sessionId, core)
        .flatMap(CanonicalSource.describeC(_, d, core, input.proposal))
      else _source_revision_dispatch_c(input.sessionId, core)(
        _dependency_source_revision_source_c(input.sessionId, core).flatMap(
          GoalPhaseDependencySourceRevision.describeC(_, d, core, input.proposal)),
        source => W.describeSourceC(source, d, core, input.proposal))

    def adoptDependencySourceRevisionC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseDependencySourceRevisionAdoptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseDependencySourceRevisionAdoptionResult] = for {
      _ <- if (input != null && input.reference != null) Consequence.unit
        else F.invalid("Source revision adoption requires its exact supplied Human reference")
      supplied <- GoalPhaseDependencySourceRevision.targetC(input.target)
      retained <- if (supplied.initialOrigin.isEmpty && supplied.canonicalOrigin.isEmpty) Consequence.success(Option.empty[GoalPhaseDependencySourceRevision.Direction])
        else for {
          source <- F.retainedSessionC(input.sessionId, d, definition, core)
          initial <- _initial_cursor_c(source)
          located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
          direction = located match {
            case Human(_, _, value) => value.dependencySourceDirection
            case Frontier(value) => value.dependencySourceDirection
            case Paused(value, _, _) => value.dependencySourceDirection
            case Work(value) => value.dependencySourceDirection
            case _ => None
          }
        } yield direction.filter(direction => direction.target == supplied &&
          (direction.directive == ContextReference(input.reference.identity, input.reference.revision) ||
            CanonicalSource.isAuthorityContinuation(direction)) &&
          direction.participant == source.participantIdentity && direction.rationale == input.rationale &&
          direction.choice.contains(input.choice))
      result <- retained match {
        case Some(direction) => (if (direction.target.canonicalOrigin.nonEmpty) CanonicalSource.currentC(direction, d, core)
          else Consequence.unit).map(_ => org.simplemodeling.textus.smworkflow.value.GoalPhaseDependencySourceRevisionAdoptionResult(
          input.sessionId, true, "dependency-source-revision-adopted", GoalPhaseDependencySourceRevision.messageFor(direction.target)))
        case None if supplied.canonicalOrigin.nonEmpty => _canonical_source_c(input.sessionId, core)
          .flatMap(CanonicalSource.adoptC(_, d, core, input))
        case None => _source_revision_dispatch_c(input.sessionId, core)(
        _dependency_source_revision_source_c(input.sessionId, core).flatMap(
          GoalPhaseDependencySourceRevision.adoptC(_, d, core, input)),
        source => W.adoptSourceC(source, d, core, input))
      }
    } yield result

    /** Only actual native traversal constructs a source for this variant. A
      * pending original issue remains historical after guarded supersession. */
    private def _canonical_native_source_c(source: F.Session, cursor: Cursor, from: InstanceRecord,
      controller: O.State, pending: Option[CanonicalSource.Pending], core: ActionCall.Core): Consequence[CanonicalSource.Source] = for {
      _ <- if (cursor.recordingCandidate.isEmpty &&
          cursor.repositoryFrontier.isEmpty && cursor.legacyClosure.isEmpty) Consequence.unit
        else F.invalid("canonical source requires no active recording or repository closure")
      _ <- controller.adoptCanonicalDependencySourceC(ContextReference("canonical-native-eligibility", "1"))
      inspection <- if (controller.stage != O.Stage.InspectCandidate)
        Consequence.success(Option.empty[CanonicalSource.InspectionFrontier])
      else cursor.developmentReconstruction match {
        case Some(saved) if saved.record == from && saved.controller == controller && pending.isEmpty &&
            cursor.candidate.isEmpty && cursor.validation.isEmpty && cursor.candidateObservation.isEmpty &&
            cursor.candidateObservationContinuation.isEmpty && cursor.inspectionSource.isEmpty &&
            cursor.sourceHistoryAutomatic.isEmpty && cursor.sourceHistoryNormalization.isEmpty &&
            saved.payload.assessment.reasons.isEmpty &&
            saved.payload.sessionId == from.identity.value &&
            saved.payload.participant == source.participantIdentity &&
            saved.payload.componentInstance == core.component.get.core.instanceId.canonicalKey &&
            saved.payload.definition == ContextReference(from.definition.workflowIdentity.value, from.definition.workflowRevision.value) &&
            saved.payload.documents.captured.plan == controller.plan &&
            saved.payload.semanticResult == cursor.lastresult.map(_._2.resultReference) =>
          val frontier = CanonicalSource.InspectionFrontier(
            ContextReference(from.identity.value, from.revision.value.toString), saved.payload)
          if (CanonicalSource.inspectionFrontierValid(frontier)) Consequence.success(Some(frontier))
          else F.invalid("canonical inspection source requires its clean native reconstruction checkpoint")
        case _ => F.invalid("canonical inspection source requires its exact unstarted authenticated reconstruction frontier")
      }
      publication <- (if (controller.stage == O.Stage.Repair)
        _current_primary_repair_cause(cursor.copy(controller = controller)) else None) match {
        case None => Consequence.success(Option.empty[CanonicalSource.HistoricalPublicationFailure])
        case Some(saved) => for {
          actual <- GoalPhaseNativeHistory.prefixC(source.current, saved.record.revision)
          candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("primary failure lost its actual candidate"))
          policy <- d.localPublication.map(Consequence.success).getOrElse(F.invalid("primary failure lost its publication owner"))
          _ <- if (actual == saved.record && saved.record.identity == from.identity &&
              saved.record.revision.value <= from.revision.value && A.factValid(saved.fact) &&
              candidate.payload == saved.fact.failure.candidate &&
              candidate.record.revision.value.toString == saved.fact.failure.candidateRecordRevision &&
              cursor.validation.isEmpty && controller.checksReceipt.isEmpty &&
              saved.fact.failure.requestingResult == cursor.lastresult.map(_._2.resultReference).orNull &&
              saved.fact.successorController == io.circe.Printer.noSpaces.copy(sortKeys = true).print(B.controller(controller)) &&
              pending.forall(p => p.request.checkFailure.isEmpty && p.request.publicationFailure.contains(
                CanonicalSource.publicationContext(CanonicalSource.HistoricalPublicationFailure(saved.reference, saved.fact)))))
            Consequence.unit else F.invalid("canonical source crosses the actual pre-check primary failure reservation")
          _ <- LocalPublicationRuntime.retainedFailureC(core, policy, saved.fact.failure.failed)
        } yield Some(CanonicalSource.HistoricalPublicationFailure(saved.reference, saved.fact))
      }
      failure <- if (publication.nonEmpty || cursor.candidate.isEmpty && cursor.validation.isEmpty)
        Consequence.success(Option.empty[CanonicalSource.HistoricalFailure])
        else if (controller.stage != O.Stage.Repair) F.invalid("canonical source refuses an active candidate or validation projection")
        else for {
          context <- _check_failure_context_c(cursor.copy(controller = controller), "RepairStep")
            .flatMap(_.map(Consequence.success).getOrElse(F.invalid("canonical Repair has no admitted historical check failure")))
          _ <- S.admitCheckFailureContextC(context)
          candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("historical Repair candidate is absent"))
          validation <- cursor.validation.map(Consequence.success).getOrElse(F.invalid("historical Repair validation is absent"))
          _ <- if (context.validation == validation.payload && candidate.payload.candidate.contains(validation.payload.candidate) &&
              context.changedPaths == GoalPhaseNativeCandidate.workPaths(candidate.payload) && GoalPhaseNativeCandidate.workDiff(candidate.payload).contains(context.diff) &&
              validation.payload.outcome.exists(Set("repair-required", "repair-limit-reached")) &&
              validation.payload.sourceRevision.toLongOption.exists(_ < from.revision.value) &&
              candidate.record.identity == from.identity && validation.record.identity == from.identity &&
              candidate.record.revision.value < validation.record.revision.value && validation.record.revision.value <= from.revision.value &&
              (pending.isEmpty || validation.record.revision.value < from.revision.value) &&
              pending.forall(_.request.checkFailure.contains(context))) Consequence.unit
            else F.invalid("canonical Repair historical failure is incomplete, unmatched, current or crossed")
        } yield Some(CanonicalSource.HistoricalFailure(
          ContextReference(from.identity.value, candidate.record.revision.value.toString),
          ContextReference(from.identity.value, validation.record.revision.value.toString), context))
      predecessor <- cursor.dependencySourceDirection.map(_.target.predecessor).orElse(cursor.dependencyAdmission)
        .map(Consequence.success).getOrElse(F.invalid("canonical source has no actual standing dependency admission"))
      prefix <- cursor.dependencyChain.acceptedSourcePrefixC(cursor.dependencySourceDirection, cursor.consumptionDirection,
        from.identity.value, controller, from.revision.value.toString)
      _ <- if (prefix.nonEmpty) Consequence.unit else cursor.dependencySourceDirection.map(cursor.dependencyChain.sourceC)
        .getOrElse(cursor.dependencyChain.resolveC(predecessor))
      requesting <- cursor.lastresult.map(_._2.resultReference).map(Consequence.success)
        .getOrElse(F.invalid("canonical source has no actual requesting semantic result"))
    } yield CanonicalSource.Source(source, from, controller, predecessor,
      cursor.dependencyChain.accepted.map(a => GoalPhaseDependencySourceRevision.Ancestor(a.capture, a.closureRevision)),
      cursor.dependencyApprovals, cursor.dependencySourceDirection, cursor.consumptionDirection, requesting, pending, failure,
      publication, prefix, inspection)

    private def _canonical_pending_source_c(source: F.Session, cursor: Cursor, prepared: Prepared,
      core: ActionCall.Core, historical: Option[CanonicalSource.Pending] = None): Consequence[CanonicalSource.Source] = for {
      _ <- if (Set("ImplementStep", "RepairStep")(prepared.input.kind)) Consequence.unit
        else F.invalid("canonical source never supersedes Review or another semantic stage")
      identity <- prepared.pending.suspension.map(s => Consequence.success(ContinuationIdentity(s.continuationIdentity.value)))
        .getOrElse(F.invalid("canonical pending source has no actual suspension"))
      pending <- historical match {
        case Some(value) => if (value.request == prepared.input &&
            value.continuation == ContextReference(identity.value, prepared.pending.revision.value.toString))
          Consequence.success(value) else F.invalid("canonical historical pending request crossed its actual native issue")
        case None => for {
          adapter <- source.storage.bindWorkOrderSupersessionC(F.completionOperation, S.inputCodec, CanonicalSource.codec)
          observed <- adapter.inspectC(identity, source.current.identity)(using core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(F.invalid("canonical pending source is absent")))
          _ <- if (observed.current == prepared.pending && observed.current == source.current &&
              observed.issued == prepared.work && observed.continuation.status == ContinuationRuntimePersistence.Status.Available &&
              observed.continuation.claimId.isEmpty) Consequence.unit
            else F.invalid("canonical source refuses live, claimed, changed or crossed pending work")
        } yield CanonicalSource.Pending(ContextReference(identity.value, prepared.pending.revision.value.toString),
          observed.entityRevision.value.toString, prepared.input)
      }
      selected <- _canonical_native_source_c(source, cursor, prepared.pending, prepared.controller, Some(pending), core)
    } yield selected

    private def _canonical_source_c(identity: String, core: ActionCall.Core): Consequence[CanonicalSource.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- located match {
        case Frontier(cursor) if cursor.from == source.current =>
          _canonical_native_source_c(source, cursor, cursor.from, cursor.controller, None, core)
        case Work(prepared) => for {
          before <- GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(prepared.input.sourceRevision.toLong))
          replay <- _walk_c(source.copy(current = before), initial, None, None, None, core, historyonly = true)
          cursor <- replay match {
            case Frontier(value) => Consequence.success(value)
            case _ => F.invalid("canonical pending source has no actual unissued predecessor")
          }
          selected <- _canonical_pending_source_c(source, cursor, prepared, core)
        } yield selected
        case _ => F.invalid("canonical source requires actual current Implementation, Repair or reconstructed InspectCandidate; Human remains with its owning operation")
      }
    } yield selected

    private def _source_revision_dispatch_c[A](identity: String, core: ActionCall.Core)(human: => Consequence[A],
      wait: W.Source => Consequence[A]): Consequence[A] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      result <- located match {
        case _: Human => human
        case Frontier(cursor) if _prerequisite_frontier(source, cursor) =>
          for {
            selected <- _unknown_prerequisite_source_c(source, cursor)
            primary <- if (cursor.prerequisiteUnknownDirection.nonEmpty) _primary_prerequisite_source_c(source, cursor)
              .flatMap(B.primarySourceForC(_, d, core)).map(Some(_)) else Consequence.success(Option.empty[B.PrimaryTarget])
            host <- _host_publication_source_c(source, cursor)
            result <- wait(selected.copy(primaryOrigin = primary, hostSource = Some(host)))
          } yield result
        case _ => F.invalid("Source revision requires its actual Human Decision or native prerequisite Validation Wait")
      }
    } yield result

    def describeWholePhaseCandidateRecoveryC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseWholePhaseCandidateRecoveryDescriptionResult] = for {
      located <- _whole_phase_candidate_recovery_source_c(identity, core)
      (source, cursor, from) = located
      description <- if (source.current == from) for {
        target <- GoalPhaseNativeCandidate.describeUnstartedWholePhaseC(source, d, core, from, cursor.controller,
          cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates)
      } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseWholePhaseCandidateRecoveryDescriptionResult(identity,
        "ready", "Accepted release repair has no candidate preparation or unresolved effect. " +
          "The actual repository/index and bounded descendant ancestry were checked. Use ordinary advanceGoalPhase " +
          "to prepare the candidate, run fresh Phase checks and independent review, and close normally. " +
          "This description grants no effect and changes no Step, base, history or repair count.",
        core.component.get.core.instanceId.canonicalKey, target, Vector.empty, "advanceGoalPhase")
      else for {
      policy <- GoalPhaseWholePhaseCandidateRecovery.resolvePolicyC(d, core)
      // A history-only scaffold is never returned or admitted as a repository observation.
      tip = cursor.controller.tipSnapshot
      scaffold = GoalPhaseCandidateObservationContinuation.RepositorySnapshot(d.target.root.toString,
        d.target.localBranch, tip.head, tip.tree, Vector.empty, tip.tree)
      prefix <- GoalPhaseWholePhaseCandidateRecovery.historicalTargetC(source, d, core, from, cursor.controller,
        cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, scaffold, policy)
      _ <- GoalPhaseWholePhaseCandidateRecovery.requireFrontierC(source, prefix)
      snapshot <- GoalPhaseWholePhaseCandidateRecovery.observeRepositoryC(core, prefix)
      target = prefix.copy(repository = snapshot)
      _ <- GoalPhaseWholePhaseCandidateRecovery.requirePolicyC(d, core, target)
      _ <- GoalPhaseWholePhaseCandidateRecovery.requireCleanReleaseC(core, target)
      } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseWholePhaseCandidateRecoveryDescriptionResult(identity,
      "decision-required", GoalPhaseWholePhaseCandidateRecovery.message, core.component.get.core.instanceId.canonicalKey,
      GoalPhaseWholePhaseCandidateRecovery.targetRecord(target), GoalPhaseWholePhaseCandidateRecovery.choices,
      GoalPhaseWholePhaseCandidateRecovery.recoveryOperation)
    } yield description

    def recoverWholePhaseCandidateC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseWholePhaseCandidateRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseWholePhaseCandidateRecoveryResult] = for {
      supplied <- GoalPhaseWholePhaseCandidateRecovery.targetC(input.target)
      located <- _whole_phase_candidate_recovery_source_c(input.sessionId, core)
      (source, cursor, from) = located
      _ <- if (source.current != from) Consequence.unit
        else F.invalid("whole-Phase candidate preparation has not started; use ordinary advanceGoalPhase, not recovery")
      policy <- GoalPhaseWholePhaseCandidateRecovery.resolvePolicyC(d, core)
      actual <- GoalPhaseWholePhaseCandidateRecovery.historicalTargetC(source, d, core, from, cursor.controller,
        cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, supplied.repository, policy)
      _ <- GoalPhaseWholePhaseCandidateRecovery.requireFrontierC(source, actual)
      _ <- if (actual == supplied) Consequence.unit else F.invalid("whole-Phase candidate recovery target or resolved host policy changed")
      _ <- GoalPhaseWholePhaseCandidateRecovery.requirePolicyC(d, core, actual)
      _ <- if (actual.releasePreparation.isEmpty) Consequence.unit else
        GoalPhaseWholePhaseCandidateRecovery.observeRepositoryC(core, actual).flatMap { snapshot =>
          if (snapshot == actual.repository) Consequence.unit
          else F.invalid("whole-Phase candidate recovery repository/index changed")
        }
      _ <- GoalPhaseWholePhaseCandidateRecovery.requireCleanReleaseC(core, actual)
      _ <- GoalPhaseWholePhaseCandidateRecovery.admitC(d, core, actual, input, source.participantIdentity)
      _ <- if (input.choice == "Defer") Consequence.unit else if (input.choice == "AuthorizeNewObservation")
        GoalPhaseWholePhaseCandidateRecovery.appendC(source, d, core, from, actual,
          ContextReference(input.reference.identity, input.reference.revision), input.rationale, input.priorExecutionEnded)
        else F.invalid("whole-Phase candidate recovery choice is undeclared")
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseWholePhaseCandidateRecoveryResult(input.sessionId, true,
      if (input.choice == "Defer") "deferred" else "new-observation-authorized",
      if (input.choice == "Defer") "Independent Human deferred. The original UNKNOWN history remains; no effect or transition is granted."
      else "Independent Human and prior-invocation-ended attestation admitted. Direction only was appended; a separate ordinary Advance may persist one fresh remaining observation intent. Original UNKNOWN history and all completed Steps remain retained.")

    private def _whole_phase_candidate_recovery_source_c(identity: String, core: ActionCall.Core):
      Consequence[(F.Session, Cursor, InstanceRecord)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.controller.stage == O.Stage.PhaseInspection && value.controller.releaseRepairActive &&
            value.controller.cursor == value.controller.plan.steps.size && value.controller.completed.size == value.controller.cursor &&
            value.wholePhaseCandidateRecovery.isEmpty && value.candidate.isEmpty && value.validation.isEmpty &&
            source.current == value.from => Consequence.success(value)
        case Paused(value, _, false) if value.controller.stage == O.Stage.PhaseInspection &&
            value.controller.cursor == value.controller.plan.steps.size && value.inspectionSource.nonEmpty &&
            value.wholePhaseCandidateRecovery.isEmpty && value.candidate.isEmpty && value.validation.isEmpty => Consequence.success(value)
        case _ => F.invalid("whole-Phase recovery requires the original paused all-closed whole-Phase inspection frontier")
      }
    } yield (source, cursor, cursor.inspectionSource.getOrElse(cursor.from))

    def describeCandidateRecoveryC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateRecoveryDescriptionResult] = for {
      located <- _candidate_recovery_source_c(identity, core)
      (source, cursor, from) = located
      target <- GoalPhaseCandidateRecovery.currentTargetC(source, d, core, from, cursor.controller,
        cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates)
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateRecoveryDescriptionResult(identity,
      "decision-required", if (target.stagePrelaunch.nonEmpty) GoalPhaseStagePrelaunchRecovery.message else GoalPhaseCandidateRecovery.message,
      core.component.get.core.instanceId.canonicalKey,
      GoalPhaseCandidateRecovery.targetRecord(target), GoalPhaseCandidateRecovery.choicesFor(target), GoalPhaseCandidateRecovery.recoveryOperation)

    def recoverCandidateC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateRecoveryResult] = for {
      supplied <- GoalPhaseCandidateRecovery.targetC(input.target)
      located <- _candidate_recovery_source_c(input.sessionId, core)
      (source, cursor, from) = located
      actual <- GoalPhaseCandidateRecovery.currentTargetC(source, d, core, from, cursor.controller,
        cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates)
      observed = supplied.copy(stagePrelaunch = supplied.stagePrelaunch.map(_.copy(historicalObservation = None)))
      _ <- if (observed == actual) Consequence.unit else F.invalid("candidate recovery crosses its exact current target")
      _ <- GoalPhaseCandidateRecovery.admitC(d, core, supplied, input, source.participantIdentity)
      _ <- if (input.choice == "Defer") Consequence.unit else if (GoalPhaseCandidateRecovery.choicesFor(supplied).contains(input.choice))
        GoalPhaseCandidateRecovery.appendC(source, d, core, from, supplied,
          ContextReference(input.reference.identity, input.reference.revision), input.rationale, cursor.controller, input.choice)
        else F.invalid("candidate recovery choice is undeclared")
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateRecoveryResult(input.sessionId, true,
      if (input.choice == "Defer") "deferred" else if (input.choice == "ReviseWork") "revision-work-authorized"
      else if (input.choice == GoalPhaseStagePrelaunchRecovery.choice) "new-primary-stage-authorized" else "new-observation-authorized",
      if (input.choice == GoalPhaseStagePrelaunchRecovery.choice)
        "Independent direction was appended. A separate Advance can resume the verified unexecuted primary stage and remaining preparation."
      else if (input.choice == "Defer" && supplied.stagePrelaunch.nonEmpty)
        "Human deferred primary staging recovery. Its original intent remains retained."
      else if (input.choice == "Defer") "Human deferred candidate recovery. The old observation remains unknown; no new observation is granted."
      else if (input.choice == "ReviseWork") "Independent same-Step revision direction was appended; all unknown effects and counters remain retained."
      else "Independent Human direction was appended. The old observation remains UNKNOWN with termination unconfirmed; one later ordinary Advance may perform only a new remaining candidate observation.")

    private def _candidate_recovery_source_c(identity: String, core: ActionCall.Core):
      Consequence[(F.Session, Cursor, InstanceRecord)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Paused(value, _, false) if value.controller.stage == O.Stage.InspectCandidate &&
            value.inspectionSource.nonEmpty && value.candidateObservation.isEmpty &&
            !X.sourceHistoryConsumed(value.sourceHistoryRecoveryConsumed, value.consumedhistorysubjects,
              ContextReference(value.inspectionSource.get.identity.value, value.inspectionSource.get.revision.value.toString)) => Consequence.success(value)
        case _ => F.invalid("candidate recovery requires the original paused selected-Step complete staging frontier")
      }
    } yield (source, cursor, cursor.inspectionSource.get)

    def describeCandidateObservationContinuationC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateObservationContinuationDescriptionResult] = for {
      located <- _candidate_observation_continuation_source_c(identity, core)
      (source, cursor) = located
      budget <- org.goldenport.cncf.processexecution.GitDiffParameters.resolveC(core.executionContext)
      snapshot <- GoalPhaseCandidateObservationContinuation.observeRepositoryC(core, cursor.candidateObservation.get)
      dependency <- GoalPhaseCandidateRecovery.preparedPayload(cursor.candidateObservation.get).dependencyAdmission match {
        case None => Consequence.success(Option.empty[GoalPhaseCandidateObservationContinuation.RepositorySnapshot])
        case Some(value) => GoalPhaseNativeDependencyValidation.snapshotC(core, value, Some(cursor.dependencyChain)).map(Some(_))
      }
      target <- GoalPhaseCandidateObservationContinuation.currentTargetC(source, d, core, cursor.from, cursor.controller,
        cursor.candidateObservation.get, cursor.candidateObservationContinuation, budget, snapshot, dependency)
      _ <- GoalPhaseCandidateObservationContinuation.requireFrontierC(source, target)
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateObservationContinuationDescriptionResult(identity,
      "decision-required", GoalPhaseCandidateObservationContinuation.message, core.component.get.core.instanceId.canonicalKey,
      GoalPhaseCandidateObservationContinuation.targetRecord(target), GoalPhaseCandidateObservationContinuation.choicesFor(target),
      GoalPhaseCandidateObservationContinuation.continuationOperation)

    def continueCandidateObservationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateObservationContinuationInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateObservationContinuationResult] = for {
      supplied <- GoalPhaseCandidateObservationContinuation.targetC(input.target)
      located <- _candidate_observation_continuation_source_c(input.sessionId, core)
      (source, cursor) = located
      budget <- org.goldenport.cncf.processexecution.GitDiffParameters.resolveC(core.executionContext)
      _ <- GoalPhaseCandidateRecovery.preparedPayload(cursor.candidateObservation.get).dependencyAdmission
        .fold(Consequence.unit)(cursor.dependencyChain.resolveC)
      actual <- GoalPhaseCandidateObservationContinuation.currentTargetC(source, d, core, cursor.from, cursor.controller,
        cursor.candidateObservation.get, cursor.candidateObservationContinuation, budget, supplied.repository, supplied.dependencyRepository)
      _ <- GoalPhaseCandidateObservationContinuation.requireFrontierC(source, actual)
      _ <- if (supplied == actual) Consequence.unit else F.invalid("candidate observation continuation crosses its exact current target or selected budget")
      _ <- GoalPhaseCandidateObservationContinuation.admitC(d, core, actual, input, source.participantIdentity)
      _ <- if (input.choice == "Defer") Consequence.unit else if (
          GoalPhaseCandidateObservationContinuation.choicesFor(actual).contains(input.choice))
        GoalPhaseCandidateObservationContinuation.appendC(source, d, core, cursor.from, actual,
          ContextReference(input.reference.identity, input.reference.revision), input.rationale, cursor.controller, input.choice)
        else F.invalid("candidate observation continuation choice is undeclared")
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseCandidateObservationContinuationResult(input.sessionId, true,
      if (input.choice == "Defer") "deferred" else if (input.choice == "ReviseWork") "revision-work-authorized" else "new-observation-authorized",
      if (input.choice == "Defer") "Fresh independent Human deferred. Every prior observation remains UNKNOWN with termination-unconfirmed; no observation is granted."
      else if (input.choice == "ReviseWork") "Fresh independent Human revision-work direction was appended without Git/File/SBT effects. Every prior observation remains UNKNOWN with termination-unconfirmed. A separate ordinary Advance may issue new semantic reconciliation work for the same Step; changed requirements require the existing decision-needed planRevision flow."
      else "Fresh independent Human direction was appended without Git/File/SBT effects. Every prior observation remains UNKNOWN with termination-unconfirmed. One later ordinary Advance may observe only the approved repository/index snapshot under the bound CNCF diff policy.")

    private def _candidate_observation_continuation_source_c(identity: String, core: ActionCall.Core):
      Consequence[(F.Session, Cursor)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Paused(value, _, false) if value.controller.stage == O.Stage.InspectCandidate &&
            value.candidateObservation.exists(_.stagePrelaunch.isEmpty) && value.candidate.isEmpty &&
            value.validation.isEmpty => Consequence.success(value)
        case _ => F.invalid("candidate observation continuation requires an independently authorized observation with its final unresolved intent")
      }
      directionRevision = cursor.candidateObservationContinuation.map(_.frontierRevision)
        .getOrElse(cursor.candidateObservation.get.frontierRevision).toLong + 1
      direction <- GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(directionRevision))
      adapter <- source.storage.bindMechanicalC(F.advanceOperation, GoalPhaseNativeCandidate.codec)
      intent <- adapter.loadRetainedC(WorkflowMechanicalTransition.Reference(direction.identity.value +
        ":ordered-candidate:" + direction.revision.value + ":observation-intent", "1"))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("continuation has no retained observation intent")))
      record <- GoalPhaseCandidateRecovery.adjacentC(source.current, direction, intent.receipt.next,
        "ordered-candidate:observation-intent")
      dependency <- GoalPhaseCandidateRecovery.dependencyPrefixC(source, core, direction, record)
      _ <- if (dependency._1 == source.current) Consequence.unit
        else F.invalid("continuation requires the exact retained observation frontier")
    } yield (source, cursor.copy(from = direction))

    def describeSourceHistoryRecoveryC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryRecoveryDescriptionResult] = for {
      located <- _source_history_recovery_source_c(identity, core)
      (source, cursor, from) = located
      target <- GoalPhaseSourceHistoryRecovery.currentTargetC(source, d, core, from, cursor.controller,
        cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, _active_primary_repair(cursor))
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryRecoveryDescriptionResult(identity,
      "decision-required", GoalPhaseSourceHistoryRecovery.message, core.component.get.core.instanceId.canonicalKey,
      GoalPhaseSourceHistoryRecovery.targetRecord(target), GoalPhaseSourceHistoryRecovery.choices,
      GoalPhaseSourceHistoryRecovery.recoveryOperation)

    def describeSourceHistoryNormalizationC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryNormalizationDescriptionResult] =
      _source_history_normalization_source_c(identity, core).flatMap(GoalPhaseSourceHistoryNormalization.describeC(_, core))

    def adoptSourceHistoryNormalizationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryNormalizationAdoptionInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryNormalizationAdoptionResult] =
      _source_history_normalization_source_c(input.sessionId, core).flatMap(GoalPhaseSourceHistoryNormalization.adoptC(_, d, core, input))

    private def _source_history_normalization_source_c(identity: String, core: ActionCall.Core):
      Consequence[GoalPhaseSourceHistoryNormalization.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      selected <- located match {
        case Human(human, _, cursor) if human.sourceHistoryRecovery.nonEmpty => for {
          original <- GoalPhaseNativeHistory.prefixC(source.current,
            InstanceRevision(human.sourceHistoryRecovery.get.sourceRevision.toLong))
        } yield GoalPhaseSourceHistoryNormalization.Source(source, original, human.controller,
          human.sourceHistoryRecovery.get, Some(human), primaryRepair = _active_primary_repair(cursor))
        case Paused(cursor, _, false) if cursor.controller.stage == O.Stage.InspectCandidate &&
            cursor.sourceHistoryNormalization.nonEmpty => for {
          saved <- Consequence.success(cursor.sourceHistoryNormalization.get)
          observed <- GoalPhaseSourceHistoryNormalization.retainedObservationC(source, core, saved)
            .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Normalization has no actual preceding reconciliation")))
          _ <- if (observed.record == source.current && observed.record == cursor.from && !observed.succeeded)
            Consequence.unit else F.invalid("Normalization resume requires its latest failed or unresolved frontier")
          original <- GoalPhaseNativeHistory.prefixC(source.current,
            InstanceRevision(saved.direction.target.recovery.sourceRevision.toLong))
        } yield GoalPhaseSourceHistoryNormalization.Source(source, original, cursor.controller,
          saved.direction.target.recovery, resume = Some(saved), primaryRepair = _active_primary_repair(cursor))
        case Paused(cursor, _, false) if (cursor.controller.stage == O.Stage.InspectCandidate ||
            GoalPhaseSourceHistoryRecovery.releaseInspection(cursor.controller)) &&
            cursor.inspectionSource.nonEmpty && !X.sourceHistoryConsumed(cursor.sourceHistoryRecoveryConsumed,
              cursor.consumedhistorysubjects, ContextReference(cursor.inspectionSource.get.identity.value,
                cursor.inspectionSource.get.revision.value.toString)) => for {
          actual <- GoalPhaseSourceHistoryRecovery.currentTargetC(source, d, core, cursor.inspectionSource.get,
            cursor.controller, cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates,
            _active_primary_repair(cursor))
        } yield GoalPhaseSourceHistoryNormalization.Source(source, cursor.inspectionSource.get, cursor.controller, actual,
          primaryRepair = _active_primary_repair(cursor))
        case _ => F.invalid("Normalization requires the original unknown source-history intent or its unanswered Human; other effects or completed decisions refuse")
      }
    } yield selected

    def recoverSourceHistoryC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryRecoveryResult] = for {
      supplied <- GoalPhaseSourceHistoryRecovery.targetC(input.target)
      located <- _source_history_recovery_source_c(input.sessionId, core)
      (source, cursor, from) = located
      actual <- GoalPhaseSourceHistoryRecovery.currentTargetC(source, d, core, from, cursor.controller,
        cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, _active_primary_repair(cursor))
      _ <- if (supplied == actual) Consequence.unit else F.invalid("source history recovery crosses its exact current target")
      _ <- GoalPhaseSourceHistoryRecovery.admitC(d, core, actual, input, source.participantIdentity)
      _ <- if (input.choice == "Defer") Consequence.unit else if (input.choice == "AuthorizeNewAttempt")
        GoalPhaseSourceHistoryRecovery.appendC(source, d, core, from, actual,
          ContextReference(input.reference.identity, input.reference.revision), input.rationale)
        else F.invalid("source history recovery choice is undeclared")
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseSourceHistoryRecoveryResult(input.sessionId, true,
      if (input.choice == "Defer") "deferred" else "new-attempt-authorized",
      if (input.choice == "Defer") "Human deferred source history recovery. The old unknown effect remains; no retry is granted."
      else "Independent Human direction was appended. The old effect remains unknown; a later ordinary Advance starts a new candidate attempt and may repeat source normalization.")

    private def _source_history_recovery_source_c(identity: String, core: ActionCall.Core):
      Consequence[(F.Session, Cursor, InstanceRecord)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Paused(value, _, false) if value.controller.stage == O.Stage.InspectCandidate &&
            value.inspectionSource.nonEmpty && !X.sourceHistoryConsumed(value.sourceHistoryRecoveryConsumed,
              value.consumedhistorysubjects, ContextReference(value.inspectionSource.get.identity.value,
                value.inspectionSource.get.revision.value.toString)) => Consequence.success(value)
        case _ => F.invalid("source history recovery requires the actual paused selected-Step unresolved history intent")
      }
    } yield (source, cursor, cursor.inspectionSource.get)

    def describeClosureRecoveryC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseClosureRecoveryDescriptionResult] = for {
      located <- _closure_recovery_source_c(identity, core)
      (source, cursor, from) = located
      target <- GoalPhaseClosureRecovery.currentTargetC(source, d, core, from, cursor.controller)
      granted <- d.closureInstallation.map(_.authority.isGrantedC(core, target.input))
        .getOrElse(Consequence.success(false))
      ready = granted && GoalPhaseClosureRecovery.continuationAction(target).nonEmpty
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseClosureRecoveryDescriptionResult(identity,
      if (ready) "continuation-ready" else "decision-required",
      if (ready) GoalPhaseClosureRecovery.continuationMessage else GoalPhaseClosureRecovery.message,
      core.component.get.core.instanceId.canonicalKey, GoalPhaseClosureRecovery.targetRecord(target),
      if (ready) Vector.empty else GoalPhaseClosureRecovery.choicesFor(target),
      if (ready) "advanceGoalPhase" else GoalPhaseClosureRecovery.recoveryOperation)

    def recoverClosureC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseClosureRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseClosureRecoveryResult] = for {
      supplied <- GoalPhaseClosureRecovery.targetC(input.target)
      located <- _closure_recovery_source_c(input.sessionId, core)
      (source, cursor, from) = located
      actual <- GoalPhaseClosureRecovery.currentTargetC(source, d, core, from, cursor.controller)
      _ <- if (supplied == actual) Consequence.unit else F.invalid("closure recovery crosses its exact current target or selection")
      _ <- GoalPhaseClosureRecovery.admitC(d, core, actual, input, source.participantIdentity)
      _ <- if (input.choice == "Defer") Consequence.unit else GoalPhaseClosureRecovery.appendC(source, d, core, actual, input)
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseClosureRecoveryResult(input.sessionId, true,
      if (input.choice == "Defer") "deferred" else if (input.choice == "ReconcileCommit") "reconciliation-authorized"
        else if (input.choice == "CompletePartialCommit") "partial-completion-authorized"
        else "new-attempt-authorized",
      if (input.choice == "Defer") "Human deferred closure recovery. Native history and the original unknown intent remain unchanged."
      else if (input.choice == "CompletePartialCommit")
        "Independent Human direction was appended for the exact known successful partial commit. A separate ordinary Advance may append one completion commit and retains the actual original-parent -> partial -> completion chain; old results, accepted work and counters remain."
      else "Independent Human direction was appended with prior execution ended attestation. A separate ordinary Advance rechecks the exact observation and selection before continuing closure; old facts, accepted checks/review and counters remain retained.")

    private def _closure_recovery_source_c(identity: String, core: ActionCall.Core):
      Consequence[(F.Session, Cursor, InstanceRecord)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Paused(value, _, false) if value.controller.stage == O.Stage.Closing && value.closureSource.nonEmpty =>
          Consequence.success(value)
        case _ => F.invalid("closure recovery requires the actual paused selected-Step unresolved commit intent")
      }
    } yield (source, cursor, cursor.closureSource.get)

    def describeValidationRecoveryC(identity: String, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryDescriptionResult] = for {
      pair <- _validation_recovery_location_c(identity, core)
      (source, located) = pair
      result <- located match {
        case Frontier(cursor) if cursor.controller.stage == O.Stage.PhaseValidation && cursor.validation.isEmpty =>
          _fix_check_deferral_target_c(source, cursor, core).map(target =>
            org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryDescriptionResult(identity,
              "decision-required", GoalPhaseFixCheckDeferral.message, target.componentInstance,
              GoalPhaseFixCheckDeferral.targetRecord(target), Vector(GoalPhaseFixCheckDeferral.choice),
              GoalPhaseValidationRecovery.recoveryOperation))
        case _ => for {
          selected <- _validation_recovery_source_c(source, located)
          (_, cursor, frontier) = selected
          target <- _validation_recovery_target_c(source, cursor, frontier, core)
        } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryDescriptionResult(identity,
          "decision-required", GoalPhaseValidationRecovery.messageFor(target), core.component.get.core.instanceId.canonicalKey,
          GoalPhaseValidationRecovery.targetRecord(target), GoalPhaseValidationRecovery.choicesFor(target), GoalPhaseValidationRecovery.recoveryOperation)
      }
    } yield result

    private def _fix_check_deferral_target_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
        Consequence[GoalPhaseFixCheckDeferral.Target] = for {
      _ <- if (cursor.from == source.current && cursor.validation.isEmpty &&
          GoalPhaseQualification.configured(d, cursor.controller).isEmpty) Consequence.unit
        else F.invalid("FixCheck deferral requires the latest unissued ordinary PhaseValidation")
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("FixCheck deferral has no retained candidate"))
      target <- GoalPhaseFixCheckDeferral.targetC(source, cursor.from, cursor.controller, candidate, core)
      _ <- GoalPhaseFixCheckDeferral.availableC(d, cursor.controller)
    } yield target

    def recoverValidationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryResult] =
      if (input.choice == GoalPhaseFixCheckDeferral.choice) _defer_phase_fix_check_c(input, core)
      else _recover_validation_attempt_c(input, core)

    private def _defer_phase_fix_check_c(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryResult] = for {
      supplied <- GoalPhaseFixCheckDeferral.targetC(input.target)
      pair <- _validation_recovery_location_c(input.sessionId, core)
      (source, located) = pair
      cursor <- located match {
        case Frontier(value) => Consequence.success(value)
        case _ => F.invalid("FixCheck deferral cannot replace an issued validation or a stopped effect")
      }
      actual <- _fix_check_deferral_target_c(source, cursor, core)
      _ <- if (supplied == actual && input.sessionId == actual.sessionId) Consequence.unit
        else F.invalid("FixCheck deferral crosses its exact current target")
      ref = ContextReference(input.reference.identity, input.reference.revision)
      _ <- GoalPhaseValidationRecovery.admitFixCheckDeferralC(d, core, actual, input, ref)
      active <- F.sessionC(input.sessionId, d, definition, core)
      _ <- _append_phase_fix_check_deferral_c(active, cursor, core,
        GoalPhaseFixCheckDeferral.Direction(actual, ref, input.rationale))
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryResult(input.sessionId, true,
      "phase-fix-check-deferred", GoalPhaseFixCheckDeferral.message)

    private def _append_phase_fix_check_deferral_c(source: F.Session, cursor: Cursor,
      core: ActionCall.Core, direction: GoalPhaseFixCheckDeferral.Direction): Consequence[Unit] = for {
      _ <- if (source.current == cursor.from) Consequence.unit else F.invalid("FixCheck deferral frontier changed")
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("FixCheck deferral has no retained candidate"))
      deferred <- cursor.controller.deferPhaseFixCheckC(direction.reference, direction.omittedChecks)
      _ <- GoalPhaseNativeValidation.preconditionsC(source, d, core, candidate, deferred,
        Some(cursor.from), cursor.documentpolicy, N.managementPaths(cursor.findings), Some(cursor.dependencyChain))
      _ <- GoalPhaseFixCheckDeferral.appendC(source, d, cursor.from, core, direction)
    } yield ()

    private def _recover_validation_attempt_c(input: org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryResult] = for {
      supplied <- GoalPhaseValidationRecovery.targetC(input.target)
      pair <- _validation_recovery_location_c(input.sessionId, core)
      located <- _validation_recovery_source_c(pair._1, pair._2)
      (source, cursor, frontier) = located
      actual <- _validation_recovery_target_c(source, cursor, frontier, core)
      _ <- if (supplied == actual) Consequence.unit else F.invalid("Human new-attempt input crosses its exact current recovery target")
      _ <- if (GoalPhaseValidationRecovery.choicesFor(actual).contains(input.choice)) Consequence.unit
        else F.invalid("validation recovery choice is undeclared for the actual target")
      _ <- GoalPhaseValidationRecovery.admitC(d, core, actual, input, source.participantIdentity)
      _ <- if (input.choice == "Defer") Consequence.unit
      else if (input.choice == GoalPhaseReviewTestDeferral.choice) for {
        pending <- GoalPhaseNativeValidation.deferrableReviewTestsC(source, d, core, cursor.candidate.get, cursor.controller,
          frontier, cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.dependencyChain, actual)
        _ <- GoalPhaseReviewTestDeferral.appendC(source, d, core, cursor.controller, cursor.reviewTestOrigin, pending, cursor.issues,
          GoalPhaseReviewTestDeferral.Direction(actual, source.participantIdentity, input.rationale,
            ContextReference(input.reference.identity, input.reference.revision)))
      } yield ()
      else if (input.choice == "LimitedRepair" && actual.terminatedTimeoutPhase.nonEmpty) Consequence.unit
      else if (input.choice == "AuthorizeNewAttempt" && actual.terminatedTimeoutPhase.nonEmpty)
        GoalPhaseTerminatedTimeoutValidationRecovery.appendC(source, d, core, cursor.from, cursor.controller,
          cursor.candidate.get, cursor.validation.get, cursor.documents.nonEmpty, actual,
          ContextReference(input.reference.identity, input.reference.revision), input.rationale, Some(cursor.dependencyChain))
      else if (input.choice == "AuthorizeNewAttempt" && actual.knownFailedPhase.nonEmpty)
        GoalPhaseKnownFailedValidationRecovery.appendC(source, d, core, cursor.from, cursor.controller,
          cursor.candidate.get, cursor.validation.get, actual,
          ContextReference(input.reference.identity, input.reference.revision), input.rationale, Some(cursor.dependencyChain))
      else if (input.choice == "AuthorizeNewAttempt") {
        val authorization = GoalPhaseNativeValidation.NewAttempt(actual.checkIdentity, actual.attempt, actual.intentRevision,
          input.reference.identity, input.reference.revision, source.participantIdentity, input.rationale)
        GoalPhaseNativeValidation.appendRecoveryC(source, d, core, cursor.candidate.get, cursor.controller, frontier,
          cursor.documentpolicy, N.managementPaths(cursor.findings), actual, authorization, Some(cursor.dependencyChain)).map(_ => ())
      } else F.invalid("validation recovery choice is undeclared")
    } yield org.simplemodeling.textus.smworkflow.value.GoalPhaseValidationRecoveryResult(input.sessionId, true,
      if (input.choice == "Defer") "deferred"
      else if (input.choice == GoalPhaseReviewTestDeferral.choice) "review-tests-deferred"
      else if (input.choice == "LimitedRepair") "limited-repair-preparation-required" else "new-attempt-authorized",
      if (input.choice == "LimitedRepair") GoalPhaseValidationRecovery.limitedRepairMessage
      else if (input.choice == GoalPhaseReviewTestDeferral.choice) GoalPhaseReviewTestDeferral.message +
        " A separate ordinary advanceGoalPhase issues that review."
      else if (actual.terminatedTimeoutPhase.nonEmpty && input.choice == "Defer")
        "Independent Human deferred the confirmed terminated timeout, permitting deeper investigation without retry. The original incomplete receipt/output remains unchanged; no new attempt is granted."
      else if (actual.terminatedTimeoutPhase.nonEmpty)
        GoalPhaseValidationRecovery.messageFor(actual)
      else if (actual.knownFailedPhase.nonEmpty && input.choice == "Defer")
        "Independent Human deferred the KNOWN FAILED whole-Phase check. Its terminated nonzero receipt remains; no fresh trial is granted."
      else if (actual.knownFailedPhase.nonEmpty)
        "Independent Human direction for the KNOWN FAILED whole-Phase check was appended. The terminated failed receipt remains intact. A later ordinary advanceGoalPhase runs one fresh trial on the same retained candidate; all completed Steps and repair counters remain."
      else if (input.choice == "Defer") "Independent Human deferred validation recovery. The old unknown outcome and intent remain; no retry is granted."
      else "Independent HumanNewAttempt authorization was appended. The old outcome remains unknown and every prior fact, Plan and repair count remains. Call ordinary advanceGoalPhase to attempt the same selected check under current host permissions.")

    def describePrerequisitePublicationRecoveryC(identity: String, core: ActionCall.Core,
      publication: Option[PublishedDependency.PublicationObservation] = None):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhasePrerequisitePublicationRecoveryDescriptionResult] =
      _prerequisite_cursor_c(identity, core).flatMap { (source, cursor) =>
      _unresolved_publication_mismatches_c(source, cursor, core).flatMap { mismatches =>
      if (mismatches.nonEmpty) for {
        native <- _prerequisite_recovery_source(source, cursor)
        target <- Alignment.targetForC(native, d, core, publication)
      } yield Alignment.description(target)
      else if (publication.nonEmpty) F.invalid("publicationObservation is only applicable to a dependency publisher/source mismatch")
      else if (_published_artifact_needed(cursor)) _prerequisite_recovery_source(source, cursor)
        .flatMap(PublishedDependency.artifactTargetC(_, d, core)).map(PublishedDependency.artifactDescription)
      else for {
        host <- _current_primary_failure_c(source, cursor, core).map[Option[LocalPublication.Result]](Some(_)).recover(_ => None).flatMap {
          case Some(failed) => _host_publication_source_c(source, cursor).flatMap { selected =>
            B.processPolicyC(d, core).flatMap { process =>
              if (HostPublication.hostFailure(failed, failed.request.target, source.current.identity.value,
                  source.participantIdentity, failed.request.source, process) ||
                  GoalPhaseCanonicalPublicationProgramCorrection.derive(selected.native.candidate.payload, failed.request.target).exists(c =>
                    (process == c.oldProcessPolicy || process == c.correctedProcessPolicy) &&
                    GoalPhaseCanonicalPublicationProgramCorrection.failure(failed, failed.request.target,
                      source.current.identity.value, source.participantIdentity, selected.native.candidate.payload, c)))
                HostPublication.targetForC(selected, failed, d, core).map(t => Some(HostPublication.description(t)))
              else Consequence.success(Option.empty[org.simplemodeling.textus.smworkflow.value.GoalPhasePrerequisitePublicationRecoveryDescriptionResult])
            }
          }
          case None if _host_publication_active(cursor) => F.invalid("The host Direction awaits ordinary Advance; no second authorization is available")
          case None => Consequence.success(Option.empty[org.simplemodeling.textus.smworkflow.value.GoalPhasePrerequisitePublicationRecoveryDescriptionResult])
        }
        repair <- if (host.nonEmpty) Consequence.success(host) else if (_current_artifact_needed(cursor)) for {
            native <- _prerequisite_recovery_source(source, cursor)
            target <- Z.targetC(native, _active_primary_repair(cursor).get, d, core)
          } yield Some(Z.description(target))
          else if (_active_primary_repair(cursor).nonEmpty) _primary_repair_target_c(source, cursor, core).map(t => Some(A.description(t)))
          else _current_primary_failure_c(source, cursor, core).map[Option[LocalPublication.Result]](Some(_)).recover(_ => None).flatMap {
              case None => Consequence.success(Option.empty[org.simplemodeling.textus.smworkflow.value.GoalPhasePrerequisitePublicationRecoveryDescriptionResult])
              case Some(failed) => _primary_repair_source_c(source, cursor).flatMap(native => A.eligibleC(native, d, core, failed).flatMap {
                case false if failed.status != "published" && cursor.prerequisiteUnknownDirection.isEmpty => F.invalid(
                  "Unsupported primary publication failure: retained result has no supported terminated Compile or generation classification")
                case false => Consequence.success(None)
                case true => A.collectFailureC(native, d, core, failed).flatMap(failure =>
                  A.publicationTargetC(native.native, failure, None, d, core).map(t => Some(A.description(t))))
              })
            }
        result <- repair.map(Consequence.success).getOrElse(
          if (cursor.prerequisiteUnknownDirection.nonEmpty) _primary_prerequisite_source_c(source, cursor).flatMap(B.describePrimaryC(_, d, core))
          else for {
            selected <- _unknown_prerequisite_source_c(source, cursor)
            _ <- if (selected.native.candidate.payload.dependencyAdmission.nonEmpty ||
                selected.native.candidate.payload.dependencySourceCapture.nonEmpty) Consequence.unit
              else F.invalid("Unsupported primary publication failure: no supported terminated Compile or generation classification; dependency UNKNOWN recovery requires its own authenticated binding")
            unknown <- W.isUnknownC(selected, d, core)
            result <- if (unknown) W.describeC(selected, d, core)
              else _prerequisite_recovery_source_c(identity, core).flatMap(GoalPhasePrerequisitePublicationRecovery.describeC(_, d, core))
          } yield result)
      } yield result }}

    def recoverPrerequisitePublicationC(input: org.simplemodeling.textus.smworkflow.value.GoalPhasePrerequisitePublicationRecoveryInput,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhasePrerequisitePublicationRecoveryResult] =
      Alignment.isTargetC(input.target).flatMap { alignment => if (alignment)
        _prerequisite_cursor_c(input.sessionId, core).flatMap { (source, cursor) => for {
          _ <- if (!cursor.dependencypublicationalignments.exists(Alignment.applicable(_, cursor.candidate.get))) Consequence.unit
            else F.invalid("The exact source artifact alignment was already directed")
          native <- _prerequisite_recovery_source(source, cursor)
          result <- Alignment.recoverC(native, d, core, input)
        } yield result }
      else HostPublication.isTargetC(input.target).flatMap { host => if (host) _prerequisite_cursor_c(input.sessionId, core).flatMap { (source, cursor) => for {
        selected <- _host_publication_source_c(source, cursor)
        failed <- _current_primary_failure_c(source, cursor, core)
        target <- HostPublication.targetForC(selected, failed, d, core)
        result <- HostPublication.recoverC(selected, target, d, core, input)
      } yield result } else if (input.hostCorrection == null || input.hostCorrection.nonEmpty)
        F.invalid("Host correction cannot be supplied to a legacy recovery target")
      else PublishedDependency.isArtifactTargetC(input.target).flatMap { published => if (published)
        _prerequisite_cursor_c(input.sessionId, core).flatMap { (source, cursor) => for {
          _ <- if (_published_artifact_needed(cursor)) Consequence.unit else F.invalid("Published artifact adoption is no longer pending")
          native <- _prerequisite_recovery_source(source, cursor)
          result <- PublishedDependency.recoverArtifactC(native, d, core, input)
        } yield result }
      else Z.isTargetC(input.target).flatMap { artifact => if (artifact) _prerequisite_cursor_c(input.sessionId, core).flatMap { (source, cursor) => for {
        _ <- if (_current_artifact_needed(cursor)) Consequence.unit
          else F.invalid("Current artifact decision is no longer pending at this actual candidate")
        native <- _prerequisite_recovery_source(source, cursor)
        result <- Z.recoverC(native, _active_primary_repair(cursor).get, d, core, input)
      } yield result } else A.isTargetC(input.target).flatMap { repair => if (repair) _prerequisite_cursor_c(input.sessionId, core).flatMap { (source, cursor) => for {
        native <- _prerequisite_recovery_source(source, cursor)
        target <- _primary_repair_target_c(source, cursor, core)
        result <- A.recoverC(native, target, d, core, input)
      } yield result } else B.isPrimaryTargetC(input.target).flatMap { primary => if (primary) _prerequisite_cursor_c(input.sessionId, core)
        .flatMap((source, cursor) => _primary_prerequisite_source_c(source, cursor).flatMap(B.recoverPrimaryC(_, d, core, input)))
      else W.isUnknownTargetC(input.target).flatMap { unknown =>
        if (unknown) _prerequisite_cursor_c(input.sessionId, core).flatMap((source, cursor) =>
          _unknown_prerequisite_source_c(source, cursor).flatMap(W.recoverC(_, d, core, input)))
        else _prerequisite_recovery_source_c(input.sessionId, core).flatMap(GoalPhasePrerequisitePublicationRecovery.recoverC(_, d, core, input))
      }}}}}}}

    private def _source_alignment_permit(cursor: Cursor): Option[Alignment.Permit] =
      cursor.candidate.flatMap(candidate => cursor.dependencypublicationalignments.reverseIterator
        .flatMap(Alignment.permit(_, candidate)).nextOption())

    private def _source_alignment_rebinding(cursor: Cursor): Option[Alignment.Saved] =
      if (_source_alignment_permit(cursor).nonEmpty || cursor.controller.stage != O.Stage.Validation || cursor.validation.nonEmpty) None
      else cursor.candidate.flatMap(candidate => cursor.dependencypublicationalignments.reverseIterator.find(saved =>
        Alignment.candidateRebinding(saved.target, candidate, cursor.controller, cursor.from.revision.value.toString).nonEmpty))

    private def _unresolved_publication_mismatches_c(source: F.Session, cursor: Cursor,
      core: ActionCall.Core): Consequence[Vector[Alignment.TargetRoot]] = {
      val candidate = cursor.candidate.get
      val dependency = candidate.payload.dependencyAdmission.map(_.binding.identity)
        .orElse(candidate.payload.dependencySourceCapture.map(_.direction.target.binding.identity))
      val targets = d.localPublication.toVector.flatMap(_.targets)
        .filter(t => t.beforeChecks && t.dependency.forall(dependency.contains))
      val permit = _source_alignment_permit(cursor)
      for {
        _ <- permit.fold(Consequence.unit)(value => Alignment.currentC(value, candidate,
          source.current.identity.value, source.participantIdentity, d, core))
        mismatches <- Alignment.mismatchesC(candidate.payload, targets, Alignment.rootC(core, _))
      } yield mismatches.filterNot(m => permit.exists(_.skips(m.target)))
    }

    private def _unknown_prerequisite_source_c(source: F.Session, cursor: Cursor): Consequence[W.Source] = for {
      native <- _prerequisite_recovery_source(source, cursor)
      reference <- cursor.lastresult.map(_._2.resultReference).map(Consequence.success)
        .getOrElse(F.invalid("Prerequisite Wait lost its actual accepted semantic result"))
    } yield W.Source(native, reference, cursor.prerequisiteRecovery, cursor.dependencyApprovals)

    private def _prerequisite_frontier(source: F.Session, cursor: Cursor): Boolean =
      cursor.controller.stage == O.Stage.Validation && cursor.validation.isEmpty &&
        cursor.prerequisiteRecovery.forall(_.complete) && cursor.prerequisiteWaitSource.forall(_.complete) &&
        cursor.from == source.current && cursor.candidate.exists(candidate => candidate.record == cursor.from ||
          _active_primary_repair(cursor).exists(saved => candidate.payload.primaryPublicationRepair.contains(saved.reuse)) ||
          cursor.primaryPublicationAuthority.lastOption.exists(_.record == cursor.from) ||
          cursor.currentArtifactDirections.lastOption.exists(_.record == cursor.from) ||
          cursor.hostPublicationDirections.lastOption.exists(_.record == cursor.from) ||
          cursor.publishedDependencyArtifacts.lastOption.exists(_.record == cursor.from) ||
          cursor.dependencypublicationalignments.lastOption.exists(_.record == cursor.from) ||
          cursor.prerequisiteWaitSource.filter(_.direction.direction.target.publishedOrigin.nonEmpty).exists(_.saved.contains(candidate)) ||
          cursor.prerequisiteUnknownDirection.exists(original =>
            cursor.prerequisiteWaitSource.filter(_.direction.direction.target.primaryFailureOrigin.nonEmpty)
              .exists(_.saved.contains(candidate)) || original.direction.target.candidate == candidate.payload &&
              original.direction.target.candidateRecordRevision == candidate.record.revision.value.toString))

    private def _primary_prerequisite_source_c(source: F.Session, cursor: Cursor): Consequence[B.PrimarySource] = for {
      native <- _prerequisite_recovery_source(source, cursor)
      original <- cursor.prerequisiteUnknownDirection.map(Consequence.success).getOrElse(F.invalid("Primary continuation has no admitted original artifact Direction"))
      reference <- cursor.lastresult.map(_._2.resultReference).map(Consequence.success).getOrElse(F.invalid("Primary continuation lost its original semantic result"))
    } yield B.PrimarySource(native, original, reference, cursor.dependencyApprovals,
      cursor.prerequisiteWaitSource.filter(_.direction.direction.target.primaryFailureOrigin.nonEmpty), cursor.primaryPublicationDirections)

    private def _active_primary_repair(cursor: Cursor): Option[A.Saved] = cursor.primaryRepair.filter(A.reusableAt(_, cursor.controller))
    private def _current_artifact_needed(cursor: Cursor): Boolean =
      _active_primary_repair(cursor).exists(repair => cursor.candidate.exists(candidate =>
        Z.needed(repair, candidate, cursor.currentArtifactDirections, Some(cursor.controller.generation))))
    private def _current_artifact_direction(cursor: Cursor): Option[Z.Saved] = for {
      repair <- _active_primary_repair(cursor)
      candidate <- cursor.candidate
      direction <- cursor.currentArtifactDirections.findLast(d => Z.applicable(d.direction, repair, candidate))
    } yield direction
    private def _current_primary_repair_cause(cursor: Cursor): Option[A.Saved] =
      _active_primary_repair(cursor).filter(saved => A.currentCauseAt(saved.fact, cursor.controller) ||
        A.canonicalCauseAt(saved, cursor.dependencySourceDirection, cursor.controller))
    private def _host_publication_active(cursor: Cursor): Boolean = cursor.hostPublicationDirections.lastOption.exists { saved =>
      val target = saved.direction.target
      cursor.candidate.exists(c => c.payload == target.candidate && c.record.revision.value.toString == target.candidateRecordRevision) &&
        target.controller == io.circe.Printer.noSpaces.copy(sortKeys = true).print(B.controller(cursor.controller)) &&
        cursor.lastresult.exists(_._2.resultReference == target.requestingResult)
    }
    private def _host_publication_source_c(source: F.Session, cursor: Cursor): Consequence[HostPublication.Source] = for {
      native <- _prerequisite_recovery_source(source, cursor)
      reference <- cursor.lastresult.map(_._2.resultReference).map(Consequence.success)
        .getOrElse(F.invalid("Host recovery lost its original accepted semantic result"))
    } yield HostPublication.Source(native, reference, cursor.hostPublicationDirections, HostPublication.Lineage(
      cursor.prerequisiteUnknownDirection.map(_.direction), cursor.primaryPublicationDirections.map(_.fact),
      _active_primary_repair(cursor).map(_.fact), cursor.primaryPublicationAuthority.map(_.direction),
      cursor.currentArtifactDirections.map(_.direction)), cursor.publishedDependencyArtifacts)
    private def _published_source(cursor: Cursor): Option[W.SourceProgress] =
      cursor.prerequisiteWaitSource.filter(_.direction.direction.target.publishedOrigin.nonEmpty)
    private def _published_artifact_needed(cursor: Cursor): Boolean =
      _published_source(cursor).exists(_.complete) && cursor.publishedDependencyArtifacts.isEmpty
    private def _primary_repair_source_c(source: F.Session, cursor: Cursor): Consequence[A.Source] = for {
      native <- _prerequisite_recovery_source(source, cursor)
      reference <- cursor.lastresult.map(_._2.resultReference).map(Consequence.success)
        .getOrElse(F.invalid("Primary repair lost its actual accepted semantic result"))
      adoption = _current_artifact_direction(cursor).map(_.adoption)
        .orElse(_active_primary_repair(cursor).flatMap(_.fact.failure.artifactAdoption)).orElse(
        cursor.primaryPublicationDirections.find(_.fact.choice == "AcceptExistingArtifactsWithUnknownEffects").map(B.primaryArtifact))
        .orElse(cursor.prerequisiteUnknownDirection.flatMap(W.existingArtifactAdoption))
      exclusions = _active_primary_repair(cursor).map(_.fact.failure.excludedDirty).orElse(
        cursor.primaryPublicationAuthority.findLast(direction => direction.direction.target.scope.plan == cursor.controller.plan &&
          direction.direction.target.scope.base == cursor.controller.base && direction.direction.target.scope.completed == cursor.controller.completed &&
          cursor.controller.plan.steps.lift(cursor.controller.cursor).contains(direction.direction.target.scope.step))
          .map(_.direction.target.failure.excludedDirty))
      directions = if (cursor.primaryPublicationDirections.nonEmpty) cursor.primaryPublicationDirections.map(_.fact)
        else _active_primary_repair(cursor).map(_.fact.failure.primaryDirections).getOrElse(Vector.empty)
      currentdirections = if (_current_artifact_direction(cursor).nonEmpty)
        directions.filter(_.target.sourceCapture == native.candidate.payload.dependencySourceCapture) else directions
    } yield A.Source(native, reference, adoption, currentdirections, exclusions)

    private def _current_primary_failure_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[LocalPublication.Result] = for {
      policy <- d.localPublication.map(Consequence.success).getOrElse(F.invalid("Primary publication policy is absent"))
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Primary publication has no native candidate"))
      target <- policy.targets.filter(t => t.beforeChecks && t.dependency.isEmpty) match {
        case Vector(value) => Consequence.success(value)
        case _ => F.invalid("Primary repair requires one current primary prerequisite")
      }
      hostsource <- _host_publication_source_c(source, cursor)
      host = cursor.hostPublicationDirections.lastOption.filter(HostPublication.applicable(_, hostsource))
      result <- if (host.nonEmpty) HostPublication.collectC(host.get.permit, LocalPublicationRuntime._port(core, policy))
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid(
          "The host Direction has no executed successor; ordinary Advance is required before another authorization")))
      else if (_published_source(cursor).nonEmpty) {
        val failed = _published_source(cursor).get.direction.direction.target.publishedOrigin.get.historical.failed
        LocalPublicationRuntime.retainedFailureC(core, policy, failed).map(_ => failed)
      } else cursor.primaryPublicationDirections.lastOption.filter(_.fact.choice == "AuthorizePrimaryPublicationOnce") match {
        case Some(saved) => LocalPublication.collectConfirmedFailureSuccessorC(LocalPublicationRuntime.confirmedFailureInput(
          source.current.identity.value, candidate.payload, target, B.primaryPermit(saved)), target, source.participantIdentity,
          B.primaryPermit(saved), LocalPublicationRuntime._port(core, policy)).flatMap(_.map(Consequence.success)
            .getOrElse(F.invalid("Primary continuation has no actual publication result")))
        case None if _active_primary_repair(cursor).nonEmpty && candidate.payload.primaryPublicationRepair.nonEmpty => for {
          native <- _prerequisite_recovery_source(source, cursor)
          admission <- A.permitC(_active_primary_repair(cursor).get, native, cursor.primaryPublicationAuthority, d, core)
          collected <- admission.successor match {
            case Some(permit) => LocalPublicationRuntime.collectPrimaryRepairC(source.current.identity.value,
              source.participantIdentity, candidate.payload, permit, core, policy)
            case None => LocalPublication.collectPrerequisiteC(LocalPublicationRuntime.prerequisiteInput(source.current.identity.value,
              candidate.payload, target), target, source.participantIdentity, LocalPublicationRuntime._port(core, policy))
          }
          result <- collected.map(Consequence.success).getOrElse(F.invalid("Primary repair has no actual publication result"))
        } yield result
        case None => LocalPublication.collectPrerequisiteC(LocalPublicationRuntime.prerequisiteInput(source.current.identity.value,
          candidate.payload, target), target, source.participantIdentity, LocalPublicationRuntime._port(core, policy))
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Primary prerequisite has no actual result")))
      }
    } yield result

    private def _primary_repair_target_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[A.Target] = for {
      native <- _primary_repair_source_c(source, cursor)
      repair = _active_primary_repair(cursor)
      failure <- repair.map(saved => Consequence.success(saved.fact.failure)).getOrElse(
        _current_primary_failure_c(source, cursor, core).flatMap(A.collectFailureC(native, d, core, _)))
      target <- A.publicationTargetC(native.native, failure, repair, d, core)
    } yield target

    private def _prerequisite_cursor_c(identity: String, core: ActionCall.Core): Consequence[(F.Session, Cursor)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if _prerequisite_frontier(source, value) => Consequence.success(value)
        case _ => F.invalid("Prerequisite recovery requires the latest unstarted ordinary Validation candidate")
      }
    } yield source -> cursor

    private def _prerequisite_recovery_source(source: F.Session, cursor: Cursor):
      Consequence[GoalPhasePrerequisitePublicationRecovery.Source] = cursor.candidate
        .map(candidate => Consequence.success(GoalPhasePrerequisitePublicationRecovery.Source(source, cursor.from,
          cursor.controller, candidate, cursor.dependencyChain, cursor.documentpolicy, N.managementPaths(cursor.findings))))
        .getOrElse(F.invalid("Prerequisite recovery has no actual native candidate"))

    private def _prerequisite_recovery_source_c(identity: String, core: ActionCall.Core):
      Consequence[GoalPhasePrerequisitePublicationRecovery.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
      cursor <- located match {
        case Frontier(value) if value.controller.stage == O.Stage.Validation && value.validation.isEmpty &&
            value.dependencySourceDirection.isEmpty && value.prerequisiteRecovery.forall(_.complete) &&
            value.from == source.current && value.candidate.exists(_.record == value.from) => Consequence.success(value)
        case _ => F.invalid("Prerequisite recovery requires the latest unstarted ordinary Step Validation candidate")
      }
      selected <- _prerequisite_recovery_source(source, cursor)
    } yield selected

    private def _validation_recovery_location_c(identity: String, core: ActionCall.Core):
      Consequence[(F.Session, Located)] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, None, core, historyonly = true)
    } yield source -> located

    private def _validation_recovery_source_c(source: F.Session, located: Located):
      Consequence[(F.Session, Cursor, InstanceRecord)] = for {
      cursor <- located match {
        case Paused(value, _, false) if Set(O.Stage.Validation, O.Stage.PhaseValidation)(value.controller.stage) &&
            value.validation.nonEmpty && value.candidate.nonEmpty => Consequence.success(value)
        case Frontier(value) if value.controller.stage == O.Stage.Decision &&
            value.controller.decisionSource.contains(O.Stage.PhaseValidation) && value.validation.nonEmpty &&
            value.candidate.nonEmpty => Consequence.success(value)
        case _ => F.invalid("validation recovery requires an unresolved Validation check or an actual terminal Failed/confirmed timeout whole-Phase Decision")
      }
      revision <- cursor.validation.get.payload.sourceRevision.toLongOption
        .filter(n => n > 0 && n.toString == cursor.validation.get.payload.sourceRevision)
        .map(n => Consequence.success(InstanceRevision(n))).getOrElse(F.invalid("validation recovery source revision is invalid"))
      // Paused.from is the current native record. The original Validation source
      // remains the payload's admitted history prefix, including selected metadata.
      frontier <- GoalPhaseNativeHistory.prefixC(source.current, revision)
    } yield (source, cursor, frontier)

    private def _validation_recovery_target_c(source: F.Session, cursor: Cursor, frontier: InstanceRecord,
      core: ActionCall.Core): Consequence[GoalPhaseValidationRecovery.RecoveryTarget] =
      if (cursor.controller.stage == O.Stage.Decision) GoalPhaseNativeValidation.terminalOutcome(cursor.validation.get.payload) match {
        case Some(GoalPhaseNativeValidation.TerminalOutcome.TerminatedTimeout) =>
          GoalPhaseTerminatedTimeoutValidationRecovery.currentTargetC(source, d, core, cursor.from,
            cursor.controller, cursor.candidate.get, cursor.validation.get, cursor.documents.nonEmpty, Some(cursor.dependencyChain))
        case Some(GoalPhaseNativeValidation.TerminalOutcome.Failed) =>
          GoalPhaseKnownFailedValidationRecovery.currentTargetC(source, d, core, cursor.from,
            cursor.controller, cursor.candidate.get, cursor.validation.get, Some(cursor.dependencyChain))
        case None => F.invalid("Final Phase recovery requires a genuine terminal Failed or confirmed timeout source")
      }
      else GoalPhaseNativeValidation.recoveryTargetC(source, d, core, cursor.candidate.get,
        cursor.controller, frontier, cursor.documentpolicy, N.managementPaths(cursor.findings), Some(cursor.dependencyChain))

    private def _initial_cursor_c(source: F.Session): Consequence[Cursor] = for {
      from <- GoalPhaseNativeHistory.prefixC(source.current, source.started.receipt.next.revision)
      controller <- O.startC(source.started.receipt.payload.value.plan, source.started.receipt.payload.value.base,
        source.started.receipt.payload.value.repairPolicy)
    } yield Cursor(from, controller, source.started.receipt.payload.value.documents, None, None, None, None)

    private def _metric_candidate(source: F.Session, cursor: Cursor, value: GoalPhaseNativeCandidate.Saved,
      core: ActionCall.Core): Option[RepairCandidate] = value.payload.candidate.flatMap { snapshot =>
      val revision = cursor.from.revision.value.toString
      val diagnostic = cursor.metricDiagnostic.collect { case (`revision`, application) => application }
      val cleanup = try {
        if (GoalPhaseNativeScalaCleanup.recordedAfter(cursor.from, value.record))
          GoalPhaseNativeScalaCleanup.appliedToolsC(source, core, cursor.from, value.record, value.payload.step).toOption
        else Some(Vector.empty)
      } catch { case NonFatal(_) => None }
      val zeroBatches = try {
        if (GoalPhaseNativeScalaCleanup.recordedAfter(cursor.from, value.record))
          GoalPhaseNativeScalaCleanup.zeroBatchesC(source, core, cursor.from, value.record, value.payload.step).toOption
        else Some(Vector.empty)
      } catch { case NonFatal(_) => None }
      // A missing cleanup receipt must never discard a separately authenticated
      // diagnostic application or prevent ordinary native progress. Coverage is
      // always partial unless a producer explicitly establishes it.
      Some(cleanup.getOrElse(Vector.empty)).map { tools =>
        val applications = diagnostic.toVector ++ tools.map { effect =>
          val tool = if (effect.tool == "scalafix-imports") "scalafix" else effect.tool
          AppliedRepair(effect.identity, Some(tool), effect.tool, effect.changes, effect.references)
        }
        RepairCandidate(snapshot, value.payload.step, applications, zeroBatches = zeroBatches.getOrElse(Vector.empty))
      }.filter(candidate => candidate.applications.nonEmpty || candidate.zeroBatches.nonEmpty)
    }

    /** Immutable staged bytes are read only at projection time, never while
      * replaying or advancing the workflow. A failed read leaves coverage open. */
    private def _metric_rows(candidate: RepairCandidate, acceptedTree: String, core: ActionCall.Core): Vector[Metrics.RepairApplication] = {
      val changes = candidate.applications.map(_.changes)
      val paths = changes.flatten.map(_.path).toSet
      val acceptedHashes = if (candidate.commit.isEmpty || candidate.validation.isEmpty) Map.empty[String, String]
        else (for {
          head <- GitObjectId.parseC(candidate.snapshot.head)
          tree <- GitObjectId.parseC(acceptedTree)
          delta <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(head, tree)).flatMap(_.valueC)
        } yield delta.iterator.flatMap { entry =>
          val path = entry.path.value
          for {
            blob <- entry.newBlob.filter(_ => paths.contains(path))
            bytes <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(blob)).flatMap(_.valueC).toOption
          } yield path -> GoalPhaseNativeScalaCleanup.hashBytes(bytes.bytes.toArray)
        }.toMap).toOption.getOrElse(Map.empty[String, String])
      val proven = retainedRepairApplications(changes, acceptedHashes)
      candidate.applications.zipWithIndex.map { case (application, index) =>
        val retained = Option.when(proven.contains(index))(true)
        Metrics.RepairApplication(application.identity, application.tool, application.origin, Some(true),
          candidate.validation.map(_ => true), retained, retained.map(_ => false),
          Some(candidate.snapshot.tree), candidate.validation, application.sources ++ candidate.commit)
      }
    }

    private def _repair_metrics(candidates: Vector[RepairCandidate], tree: String, core: ActionCall.Core): Metrics.Repairs = {
      val base = Metrics.repairs(candidates.flatMap(_metric_rows(_, tree, core)), Set.empty)
      val passes = candidates.flatMap { candidate =>
        for {
          validation <- candidate.validation.toVector
          commit <- candidate.commit.toVector
          pass <- candidate.zeroBatches
        } yield Metrics.RepairZeroPass(pass.identity, pass.tool, pass.step, pass.sourceRevision, pass.index,
          pass.paths, candidate.snapshot.tree, validation, commit)
      }
      base.copy(zeroPasses = Option.when(passes.nonEmpty)(passes))
    }

    private def _accepted_metric_tree(state: O.State): String =
      state.releaseCommit.map(_.tree).orElse(state.completed.lastOption.map(_.commit.tree)).getOrElse(state.base.tree)

    private[admission] def deterministicRepairMetricsC(retained: F.Session, core: ActionCall.Core): Consequence[Metrics.Repairs] = for {
      result <- completionOperationalEvidenceC(retained, core, includeApprovalSpans = false)
    } yield result._1

    /** Read the controller reconstructed from authenticated native history. */
    private[admission] def reconstructedControllerC(retained: F.Session, core: ActionCall.Core): Consequence[O.State] = for {
      initial <- _initial_cursor_c(retained)
      located <- _walk_c(retained, initial, None, None, None, core, historyonly = true)
      controller <- located match {
        case Frontier(cursor) => Consequence.success(cursor.controller)
        case Paused(cursor, _, _) => Consequence.success(cursor.controller)
        case Human(_, _, cursor) => Consequence.success(cursor.controller)
        case Work(prepared) => Consequence.success(prepared.controller)
        case LocatedRecording(source, _) => Consequence.success(source.controller)
        case _ => F.invalid("Native history has no reconstructable ordered controller")
      }
    } yield controller

    private[admission] def completionOperationalEvidenceC(retained: F.Session, core: ActionCall.Core,
      includeApprovalSpans: Boolean = true): Consequence[(Metrics.Repairs, Comparison.NativeOperations)] = for {
      initial <- _initial_cursor_c(retained)
      located <- _walk_c(retained, initial, None, None, None, core, historyonly = true)
    } yield {
      val (repairs, operations) = located match {
        case Frontier(cursor) => _deterministic_repair_metrics(cursor, core) -> cursor.operations
        case Paused(cursor, _, _) => _deterministic_repair_metrics(cursor, core) -> cursor.operations
        case Human(_, _, cursor) => _deterministic_repair_metrics(cursor, core) -> cursor.operations
        case Work(prepared) => _repair_metrics(prepared.metricRetainedRepairs ++ prepared.metricRepairCandidate,
          _accepted_metric_tree(prepared.controller), core) -> prepared.operations
        case _ => Metrics.repairs(Vector.empty, Set.empty) -> Comparison.NativeOperations()
      }
      val enriched = if (includeApprovalSpans) operations.copy(spans = operations.spans ++
        _approval_spans(retained, core, operations.approvals)) else operations
      repairs -> enriched
    }

    private def _approval_spans(session: F.Session, core: ActionCall.Core,
      approvals: Vector[Comparison.Approval]): Vector[Metrics.ObservedSpan] = {
      val events = if (approvals.isEmpty) Vector.empty else try {
        (for {
          configured <- d.developmentObservation.filter(c => c.subject.sessionId == session.current.identity.value &&
            GoalPhaseDevelopmentEvents.bound(c.subject, core))
          key <- DevelopmentEventCorrelation.keyC(configured.subject).toOption
          reader <- ManagedEventHistory.bindForCallC(core).toOption
          snapshot <- reader.readC(ManagedEventHistory.Query(DevelopmentEventCorrelation.namespace, key,
            GoalPhaseDevelopmentEvents.names, 100)).toOption
          rows <- GoalPhaseDevelopmentEvents.decodeC(configured.subject, snapshot.events).toOption
        } yield rows.flatMap { row =>
          val wire = row.hcursor
          for {
            kind <- wire.get[String]("eventType").toOption
            revision <- wire.get[String]("nativeRevision").toOption
            at <- wire.get[String]("occurredAt").toOption
          } yield (kind, revision, at)
        }).getOrElse(Vector.empty)
      } catch { case NonFatal(_) => Vector.empty }
      approvals.map { approval =>
        val start = (approval.started.toVector ++ events.collect {
          case ("ApprovalRequested", revision, at) if revision == approval.issuedRevision => at
        }).distinct match {
          case Vector(at) => Some(at)
          case _ => None
        }
        val end = events.collect {
          case (event, revision, at) if Set("ApprovalAccepted", "ApprovalRejected")(event) &&
            approval.answeredRevision.contains(revision) => at
        }.distinct match {
          case Vector(at) => Some(at)
          case _ => None
        }
        Metrics.ObservedSpan(approval.identity, "human-wait", start, end, Some("judgment"),
          approval.identity + "@" + approval.issuedRevision)
      }
    }

    private def _validation_stage(check: GoalPhaseNativeValidation.Check): String =
      if (check.carLint || check.kind == WorkflowSbtValidation.Kind.FixCheck) "lint"
      else if (Set(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Kind.TestCompile)(check.kind)) "compile"
      else "test"

    private def _validation_operations(cursor: Cursor, value: GoalPhaseNativeValidation.Saved,
      reference: String): Comparison.NativeOperations = {
      val payload = value.payload
      val scope = payload.step
      val checks = payload.selected.map(check => check.identity -> check).toMap
      val seed = cursor.validation.filter(saved => saved.record == cursor.from &&
        GoalPhaseNativeValidation.isCarriedPrefix(saved.record.causation.value) &&
        saved.payload.sourceRevision == payload.sourceRevision)
      val carried = seed.fold(0)(_.payload.receipts.size)
      val original = seed.map(saved => saved.record.identity.value + ":ordered-validation:" +
        saved.payload.fixCheckResumption.map(_.validationSourceRevision)
          .orElse(saved.payload.admissionReuse.map(_.originalRevision)).getOrElse(saved.record.causation.value
            .stripPrefix(GoalPhaseNativeValidation.admissionReassessmentCause).stripPrefix(GoalPhaseNativeValidation.admissionRerunCause)) +
        ":validation")
      val suffix = payload.selected.drop(carried)
      val originalsuffix = original.toVector.flatMap(ref => suffix.map(c => ref + ":" + c.identity)).toSet
      val currentsuffix = suffix.map(c => reference + ":" + c.identity).toSet
      val actual = payload.stopped.zipWithIndex.map { case (receipt, index) => (receipt, "stopped-" + index) } ++
        payload.receipts.drop(carried).map(receipt => (receipt, "receipt"))
      val selection = validationObservations(payload, reference).filter(observation => currentsuffix(observation.identity))
      val builtIn = Option.when(seed.isEmpty)(DeterministicRepair.compilerPatternDisposition(payload)).flatten.map { applies =>
        Metrics.DiagnosticObservation(reference + ":built-in-compiler-pattern", "built-in",
          Option.when(!applies)("compiler-pattern-no-match"), Option.when(!applies)(false), None)
      }
      val observed = actual.foldLeft(cursor.operations.copy(validation =
        cursor.operations.validation.filterNot(observation => originalsuffix(observation.identity)) ++ selection,
        toolDiagnostics = cursor.operations.toolDiagnostics ++ builtIn)) { case (facts, (receipt, receiptKind)) =>
        checks.get(receipt.identity).fold(facts) { check =>
          val process = _validation_process(receipt).filterNot(value => Set("not-started", "launch-failed")(value._1))
          val stage = _validation_stage(check)
          val identity = reference + ":" + check.identity + ":" + receiptKind
          val withStage = if (process.nonEmpty) facts.stage(identity, scope, payload.sourceRevision, stage) else facts
          val timed = process.filter(_._1 != "termination-unconfirmed").map(_._2)
          if (process.isEmpty) withStage
          else withStage.copy(spans = withStage.spans :+ Metrics.ObservedSpan(identity, "build-test", None, None,
            Some(stage), reference, timed))
        }
      }
      if (payload.outcome.contains("passed")) observed.succeeded(scope, "validation", payload.receipts.map(_.identity).toSet, reference)
      else if (GoalPhaseNativeValidation.repairable(payload)) payload.receipts.lastOption.fold(observed)(receipt =>
        observed.failure(reference, scope, "validation", receipt.identity))
      else observed
    }

    private def _semantic_operations(facts: Comparison.NativeOperations, prepared: Prepared,
      record: InstanceRecord, outcome: String): Comparison.NativeOperations = {
      val input = prepared.input
      val scope = input.stepIdentity.getOrElse("phase:" + input.selectedPlan.phase)
      val reference = record.identity.value + ":semantic-result:" + record.revision.value
      val routed = input.operatingProfile.flatMap(_.providerTakeover).fold(facts) { route =>
        val id = route.departedContinuation + ":" + route.validation + ":" + route.toProfile
        facts.copy(routes = facts.routes :+ Comparison.RouteSwitch(id, input.kind, route.fromProfile,
          route.toProfile, route.trend.map(_.reason)))
      }
      // Semantic completion alone does not establish that an AI executor ran.
      if (input.kind == "RepairStep") routed.ai(scope, None)
      else if (_is_review(input) && Set("accept", "repair", "decision-needed")(outcome)) {
        val review = routed.stage(reference, scope, record.revision.value.toString, "review")
        outcome match {
          case "repair" => review.failure(reference, scope, "review", input.kind)
          case "accept" => review.succeeded(scope, "review", Set(input.kind), reference)
          case _ => review
        }
      } else routed
    }

    private def _deterministic_repair_metrics(cursor: Cursor, core: ActionCall.Core): Metrics.Repairs =
      _repair_metrics(cursor.metricRetainedRepairs ++ cursor.metricRepairCandidate, _accepted_metric_tree(cursor.controller), core)

    /** The sole read-only traversal follows only contiguous actual predecessors. */
    private def _walk_c(source: F.Session, cursor: Cursor, soughtwork: Option[ContinuationIdentity],
      soughthuman: Option[ContinuationIdentity], soughtrecording: Option[ContinuationIdentity], core: ActionCall.Core,
      historyonly: Boolean = false): Consequence[Located] =
      GoalPhaseNativeWorkContinuation.walkC[ResumeWalk, Located](ResumeWalk(this, cursor)) { step =>
        step.port._walk_step_c(source, step.cursor, soughtwork, soughthuman, soughtrecording, core, historyonly).map {
          case next: ResumeWalk => Left(next)
          case located: Located => Right(located)
        }
      }

    /** The ordinary replay, with the last state that it reached. */
    private def _walk_traced(source: F.Session, cursor: Cursor, core: ActionCall.Core): (ResumeWalk, Consequence[Located]) =
      GoalPhaseNativeWorkContinuation.walkFrontier[ResumeWalk, Located](
        ResumeWalk(this, cursor)) { step => step.port._walk_step_c(source, step.cursor, None, None, None, core, historyonly = true).map {
          case next: ResumeWalk => Left(next)
          case located: Located => Right(located)
        }
      }

    /** An unreadable later record either gives one saved recovery that this Advance
      * continues, or keeps its original refusal with the assessment and the reason. */
    private def _recover_c(identity: String, source: F.Session, cursor: Cursor, refusal: org.goldenport.Conclusion,
      core: ActionCall.Core, recovered: Boolean):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      def _refused_(assessment: Consequence[org.goldenport.Conclusion]) =
        GoalPhaseNativeWorkContinuation.assessRefusal[Unit, org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult](
          ((), Consequence.Failure(refusal)))(_ => assessment)
      if (cursor.from.revision.value >= source.current.revision.value)
        _refused_(F.invalid("the replay reached the current revision"))
      else _obligations_c(source, cursor, core).flatMap((retained, assessment) =>
        OR.damagedC(source, d, definition, core, cursor.from, cursor.controller.stage).map(damaged => (retained, assessment, damaged))) match {
        case Consequence.Failure(conclusion) => _refused_(Consequence.Failure(conclusion))
        case Consequence.Success((retained, assessment, damaged)) =>
          val commit = if (OR.closureEntries(source.current, cursor.from).size == retained.followed.size)
            _proven_commit_c(cursor, core).toOption else None
          val conditions = OR.conditions(retained, damaged, cursor.recoveries, commit, _recovery_edits(cursor, core),
            source.current.suspension.nonEmpty, recovered || OR.recoveryEntry(source.current, cursor.from).nonEmpty,
            d.sourceHistoryObservation.isEmpty && _recovery_supported(cursor))
          WR.decide(assessment, conditions) match {
            case WR.Decision.Stop(reason) => _refused_(Consequence.success(Consequence.stateConflict[Unit](
              "Session reconstruction assessment: " + WR.summary(assessment) + ". " +
                WR.stopSummary(reason, conditions)).conclusion))
            case WR.Decision.Resume(response) => for {
              _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
              recovery <- OR.recoveryC(retained, response, commit, conditions)
              _ <- acknowledgement("goal-recovery-prepared")
              saved = OR.saveRecoveryC(source, d, core, cursor.controller, recovery)
              current <- F.sessionC(identity, d, definition, core)
              // Another Advance may have saved the same recovery first.
              _ <- if (OR.recoveryEntry(current.current, cursor.from).nonEmpty) Consequence.unit else saved.map(_ => ())
              _ <- acknowledgement("goal-recovery-saved")
              result <- _advance_retained_c(identity, current, core, recovered = true)
            } yield result.copy(message = result.message + " Recovered from revision " + recovery.verified.revision +
              " with " + recovery.response + " for " + recovery.scope + ". Damaged records are kept." + (if (response == WR.Response.ReviewOnly)
                " The lost review led to " + retained.followed.last.progression + "." else ""))
          }
      }
    }

    /** Checks and reviews are repeated only while nothing but their receipt can be lost. */
    private def _recovery_supported(cursor: Cursor): Boolean = cursor.candidate.exists { candidate =>
      val controller = cursor.controller
      def _ordinary_checks_ : Boolean = GoalPhaseNativeValidation.reconstructionScopeAvailable(d, candidate, controller, cursor.from) &&
        GoalPhaseNativeValidation.selectedChecksC(d, controller.plan, controller.plan.steps.lift(controller.cursor).map(_.identity),
          controller.phaseFixCheckDeferral.nonEmpty, controller.stepFixCheckSuppression, controller.phaseFixCheckOmitted)
          .toOption.exists(_.forall(check => check.metadata.isEmpty && check.operation.isEmpty &&
            check.hostIdentity.isEmpty && check.dependency.isEmpty))
      controller.stage match {
        case O.Stage.Review | O.Stage.PhaseReview => cursor.validation.exists(_.payload.outcome.contains("passed"))
        case O.Stage.Validation => _ordinary_checks_
        case O.Stage.PhaseValidation => d.phaseDependencyValidation.isEmpty && _ordinary_checks_
        case O.Stage.Closing => _ordinary_candidate(candidate)
        case _ => false
      }
    }

    private def _ordinary_candidate(candidate: GoalPhaseNativeCandidate.Saved): Boolean =
      candidate.payload.committedWork.isEmpty && GoalPhaseQualification.noConsumption(candidate.payload)

    /** Paths whose current content is no longer the checked candidate. */
    private def _recovery_edits(cursor: Cursor, core: ActionCall.Core): Vector[String] = cursor.candidate.toVector.flatMap { candidate =>
      (for {
        actual <- G.observeC(core)
        index <- G.indexTreeC(core)
      } yield {
        val changed = actual.dirty.filterNot(path => GoalPhaseNativeCandidateBoundary.scopedDirty(Vector(path),
          candidate.payload.selectedPaths, true)).map(_.path)
        if (changed.nonEmpty || candidate.payload.candidate.exists(_.tree == index)) changed
        else Vector("a changed staged selection")
      }).toOption.getOrElse(Vector("source that Git cannot observe"))
    }

    /** The commit of exactly the accepted candidate on its accepted parent. */
    private def _proven_commit_c(cursor: Cursor, core: ActionCall.Core): Consequence[O.Commit] =
      if (cursor.controller.stage != O.Stage.Closing || !cursor.candidate.exists(_ordinary_candidate))
        F.invalid("only an ordinary accepted Step can be closed by its later commit")
      else OR.nextCommitC(core, cursor.controller.candidateBase.head).flatMap(commit =>
        if (cursor.controller.candidate.exists(_.tree == commit.tree)) Consequence.success(commit)
        else F.invalid("the later commit differs from the accepted candidate"))

    /** Whether Start or the host granted the closure of exactly this accepted Step, by
      * the same rules as ordinary closure. */
    private def _closure_granted_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[Boolean] =
      d.closureInstallation.fold(Consequence.success(false))(installation => for {
        _ <- installation.validateC
        input <- GoalPhaseNativeClosure.inputC(cursor.from, cursor.controller, cursor.candidate)
        granted <- if (source.started.receipt.next.identity == cursor.from.identity && GoalPhaseNativeClosure.plannedAuthority(
            source.started.receipt.payload.value, cursor.controller, installation.policy, d.plannedStepCommits, input)) Consequence.success(true)
          else installation.authority.isGrantedC(core, input)
      } yield granted)

    /** The proven commit is HEAD of the selected branch without edits of the Step, and
      * its closure is granted. Otherwise ordinary closure decides and reports. */
    private def _unrecorded_commit_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[O.Commit] = for {
      commit <- _proven_commit_c(cursor, core)
      actual <- G.observeC(core)
      _ <- if (actual.head == commit.identity && actual.branch == d.target.localBranch && _recovery_edits(cursor, core).isEmpty)
        Consequence.unit else F.invalid("the later commit is not the clean head of the selected branch")
      _ <- if (CompletionRecords.selected(d.completionRecords, "step",
        cursor.controller.plan.steps(cursor.controller.cursor).identity).isEmpty) Consequence.unit
        else F.invalid("the Step still requires its completion records")
      granted <- _closure_granted_c(source, cursor, core)
      _ <- if (granted) Consequence.unit else F.invalid("the Step closure is not granted")
    } yield commit

    /** Readable history that ends at the accepted review, as in an older store copy,
      * does not know its commit. Git proves it, so no commit, check or review is repeated. */
    private def _adopt_unrecorded_commit_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
      _ <- _dependency_freshness_c(cursor, core)
      commit <- _unrecorded_commit_c(source, cursor, core)
      obligations <- _obligations_c(source, cursor, core)
      retained = obligations._1
      conditions = OR.conditions(retained, Vector.empty, cursor.recoveries, Some(commit), Vector.empty,
        assigned = false, repeated = false, supported = true)
      recovery <- OR.recoveryC(retained, WR.Response.Continue, Some(commit), conditions)
      _ <- acknowledgement("goal-recovery-prepared")
      _ <- OR.saveRecoveryC(source, d, core, cursor.controller, recovery)
      _ <- acknowledgement("goal-recovery-saved")
      fallback <- _wait_cursor_c(cursor, "The commit of the accepted Step is retained.")
      result <- _after_native_c(source, cursor, fallback, core)
    } yield result

    /** Later work was issued only after this closure. The work and its worker keep
      * their identity, so the proven commit replaces the unreadable receipt on replay. */
    private def _followed_closure_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[Cursor] = {
      val closures = OR.closureEntries(source.current, cursor.from)
      if (closures.isEmpty || closures.last.revision == source.current.revision)
        F.invalid("no later work follows the Step closure")
      else for {
        damaged <- OR.damagedC(source, d, definition, core, cursor.from, cursor.controller.stage)
        _ <- if (damaged.nonEmpty) Consequence.unit else F.invalid("the Step closure records are readable")
        commit <- _proven_commit_c(cursor, core)
        state <- OR.closedStateC(cursor.controller, commit, cursor.from.revision.value.toString)
        last <- GoalPhaseNativeHistory.prefixC(source.current, closures.last.revision)
        record <- _native_record_c(source, cursor.from, last, "ordered-step-closure:", state.stage)
        closed <- _closed_cursor_c(cursor, record, state, Some(commit))
      } yield closed
    }

    private def _obligations_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[(OR.Retained, WR.Assessment)] = for {
      frontier <- GoalPhaseNativeHistory.frontierC(source.current, cursor.from)
      phase = cursor.controller.plan.phase
      selected = cursor.documents.map(_.source).getOrElse(
        GoalPhaseDocumentSource.Source("docs/phase/" + phase + ".md", "docs/phase/" + phase + "-checklist.md"))
      retained = OR.Retained(source.current.identity.value, cursor.controller, frontier, cursor.issues.toVector.flatMap(_.issues),
        source.current.history.filter(_.revision.value > cursor.from.revision.value).map(entry =>
          OR.Later(entry.currentProgression.fold("")(_.value), entry.causation.value)))
      assessment <- OR.retainedC(core, retained, selected.phasePath, selected.checklistPath)
    } yield retained -> assessment

    private def _next_cursor_c(cursor: Cursor): Consequence[ResumeWalk] = {
      val previous = cursor.advisoryOrigin.filter(_.step == cursor.controller.cursor)
      val observations = cursor.controller.repairControl.toVector.flatMap(_.observations)
      val blocked = cursor.advisoryOriginBlockedStep.contains(cursor.controller.cursor)
      val origin = previous.orElse(Option.when(!blocked && observations.size == 1) {
        val first = observations.head
        AdvisoryOrigin(cursor.controller.cursor, first.scope, cursor.from.revision.value.toString, first.reference)
      })
      Consequence.success(ResumeWalk(this, cursor.copy(advisoryOrigin = origin,
        advisoryOriginBlockedStep = cursor.advisoryOriginBlockedStep.filter(_ == cursor.controller.cursor)
          .orElse(Option.when(previous.isEmpty && observations.size > 1)(cursor.controller.cursor)))))
    }

    private def _walk_step_c(source: F.Session, cursor: Cursor, soughtwork: Option[ContinuationIdentity],
      soughthuman: Option[ContinuationIdentity], soughtrecording: Option[ContinuationIdentity], core: ActionCall.Core,
      historyonly: Boolean): Consequence[WalkStep] =
      if (OR.recoveryEntry(source.current, cursor.from).nonEmpty) _recovered_step_c(source, cursor, core)
      else _walk_ordinary_step_c(source, cursor, soughtwork, soughthuman, soughtrecording, core, historyonly)

    /** A saved recovery replaces the unreadable interval after its verified revision. */
    private def _recovered_step_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[WalkStep] = for {
      saved <- OR.retainedRecoveryC(source, core, cursor.from, cursor.controller)
      next <- if (saved.recovery.commit.nonEmpty) _closed_cursor_c(cursor, saved.record, saved.controller, saved.recovery.commit)
        else Consequence.success(cursor.copy(from = saved.record,
          validation = if (saved.recovery.response == WR.Response.RunChecks.toString) None else cursor.validation,
          nativeReview = None, dailyReviewRetry = None, reissuedUnknownReview = None))
      result <- _next_cursor_c(next.copy(recoveries = cursor.recoveries :+ saved.recovery,
        advisoryOrigin = None, advisoryOriginBlockedStep = Some(next.controller.cursor)))
    } yield result

    private def _walk_ordinary_step_c(source: F.Session, cursor: Cursor, soughtwork: Option[ContinuationIdentity],
      soughthuman: Option[ContinuationIdentity], soughtrecording: Option[ContinuationIdentity], core: ActionCall.Core,
      historyonly: Boolean): Consequence[WalkStep] =
      source.current.history.find(entry => entry.revision.value > cursor.from.revision.value &&
        entry.causation.value == X.causation) match {
        case None => _walk_history_c(source, cursor, soughtwork, soughthuman, soughtrecording, core, historyonly)
        case Some(entry) => for {
          predecessor <- GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(entry.revision.value - 1))
          pendinghuman = predecessor.suspension.filter(_.completion.value == "goal-phase-ordered-human-completion-v1")
            .map(boundary => ContinuationIdentity(boundary.continuationIdentity.value))
          located <- _walk_c(source.copy(current = predecessor), cursor, None, pendinghuman, None, core, historyonly = true)
          superseded = located match {
            case Human(human, _, _) => Some(human)
            case _ => None
          }
          prior <- located match {
            case Frontier(value) =>
              val normalized = _development_frontier(source.copy(current = predecessor), value)
              if (normalized.from == predecessor) Consequence.success(normalized)
              else F.invalid("development reconstruction crossed pending actual work, Human or recording")
            case Paused(value, _, _) if value.from == predecessor => Consequence.success(value)
            case Human(human, _, value) if human.from.revision.next == predecessor.revision =>
              Consequence.success(value.copy(from = predecessor))
            case _ => F.invalid("development reconstruction crossed pending actual work, Human or recording")
          }
          nextport = if (_projection_mode && historyonly) prior.projectedpaths.map(paths =>
            new Port(d.copy(candidatePaths = paths), definition, acknowledgement, _projection_mode = true)).getOrElse(this)
            else this
          actualanswer = prior.developmentReconstructionAnswer.filter(answer =>
            Set("AdoptDevelopmentReconstruction", "KeepCurrentRequirements")(answer._1))
          saved <- X.retainedC(source, predecessor, prior.controller, core, actualanswer, superseded)
          _ <- if (!_returned_validation_prefix(prior) || saved.payload.documents.captured.plan == prior.controller.plan &&
              saved.payload.assessment.freshCapture && !saved.payload.assessment.retainEvidence) Consequence.unit
            else F.invalid("Retained reconstruction crosses the admitted Plan or unchanged validation source")
          _ <- saved.payload.stagedPrimary.fold(Consequence.unit) { primary =>
            val staged = if (saved.payload.validationReference.nonEmpty)
              nextport._validated_staging_c(prior, saved.payload.observation)
            else nextport._staged_reconstruction_c(source, prior, saved.payload.observation, core)
            staged.flatMap(actual =>
              if (actual == primary) Consequence.unit else F.invalid("completed staging reconstruction changed the retained paths"))
          }
          _ <- if (saved.payload.terminatedCheck.isEmpty ||
              saved.payload.terminatedCheck == _terminated_step_check(prior)) Consequence.unit
            else F.invalid("development reconstruction changed its terminated Step check")
          _ <- saved.payload.prefixSelection match {
            case None => if (superseded.isEmpty) Consequence.unit
              else F.invalid("legacy common reconstruction cannot supersede an unanswered Human")
            case Some(proof) => for {
              origin <- nextport._prefix_origin_c(source, prior, core, superseded).flatMap(_.map(Consequence.success)
                .getOrElse(F.invalid("prefix reconstruction has no authenticated formal failed normalization source")))
              (direction, failed) = origin
              reference = GoalPhaseSourceHistoryNormalization.reference(direction.direction.target)
              target = direction.direction.target.recovery
              _ <- if (X.validPrefixSource(proof, direction.direction, failed.observation,
                  prior.controller.generation, superseded.map(human => GoalPhaseSourceHistoryNormalization.Question(
                    H.identity(human).value, predecessor.revision.value.toString))) &&
                  proof.direction == ContextReference(reference.identity, reference.revision) &&
                  proof.failedResult == GoalPhaseSourceHistoryNormalization.resultReference(direction) &&
                  GoalPhaseNativeSourceHistory.validPartition(target,
                    GoalPhaseNativeSourceHistory.PrefixApplicability(proof.reusable, proof.fresh)) &&
                  proof.oldGeneration == prior.controller.generation && proof.newGeneration == saved.controller.generation &&
                  (if (superseded.nonEmpty) proof.supersededQuestion.contains(GoalPhaseSourceHistoryNormalization.Question(
                    H.identity(superseded.get).value, predecessor.revision.value.toString))
                  else proof.supersededQuestion.isEmpty && failed.record == predecessor) &&
                  saved.controller.plan.steps.lift(saved.controller.cursor).exists(step =>
                    step.identity == target.step && step.ownedPaths == target.ownedPaths)) Consequence.unit
                else F.invalid("prefix reconstruction crosses its full ordered prefix, native result, generation or question")
            } yield ()
          }
          _ <- if (saved.payload.semanticResult == prior.lastresult.map(_._2.resultReference)) Consequence.unit
            else F.invalid("development reconstruction changed its genuine retained semantic result")
          _ <- if (saved.payload.candidateReference == prior.candidate.map(value =>
              ContextReference(value.record.identity.value, value.record.revision.value.toString)) &&
              saved.payload.validationReference == prior.validation.map(value =>
                ContextReference(value.record.identity.value, value.record.revision.value.toString))) Consequence.unit
            else F.invalid("development reconstruction changed its retained candidate/check references")
          _ <- if (saved.payload.previousSelection == prior.developmentReconstruction.map(X.contextReference) &&
              saved.payload.humanAnswer == actualanswer.map(_._2) &&
              saved.payload.humanAnswer.forall(_ => prior.developmentReconstruction.exists(previous =>
                previous.payload.documents == saved.payload.documents && previous.payload.observation == saved.payload.observation &&
                  previous.payload.assessment == saved.payload.assessment))) Consequence.unit
            else F.invalid("development reconstruction crosses its actual selected projection or ordered Human answer")
          selected <- nextport._development_cursor_c(prior, saved)
        } yield ResumeWalk(nextport, selected)
      }

    private def _walk_history_c(source: F.Session, cursor: Cursor, soughtwork: Option[ContinuationIdentity],
      soughthuman: Option[ContinuationIdentity], soughtrecording: Option[ContinuationIdentity], core: ActionCall.Core,
      historyonly: Boolean = false): Consequence[WalkStep] = for {
      _ <- if (cursor.dependencyChain.historicalPhase.forall(p => d.phaseDependencyValidation.contains(p.capture.admission.binding)))
        Consequence.unit else F.invalid("historical phase dependency binding was removed or changed")
      following <- GoalPhaseNativeHistory.nextC(source.current, cursor.from)
      located <- following match {
        case Some(entry) if HistoryReview.cause == entry.causation.value => for {
          retained <- HistoryReview.retainedC(source, cursor.from, core)
          (next, review) = retained
        } yield ResumeWalk(this, cursor.copy(from = next, protectedHistoryReviews = cursor.protectedHistoryReviews :+ review))
        case Some(entry) if GoalPhaseStrategy.isCause(entry.causation.value) => for {
          retained <- GoalPhaseStrategy.retainC(source.storage, source.current, cursor.from,
            GoalPhaseStrategy.resultCause.equals(entry.causation.value), core)
          binding = GoalPhaseStrategy.Binding(source.current.identity.value, cursor.controller.plan, cursor.controller.base)
          step <- if (retained.value.stepBinding.isEmpty) Consequence.success(Option.empty[GoalPhaseStepStrategy.Binding])
            else _step_binding_c(cursor).map(value => Some(value._1))
          prior = if (step.nonEmpty) cursor.stepStrategy else cursor.phaseStrategy
          expected = step.fold(GoalPhaseStrategy.intent(binding, cursor.from.revision.value.toString))(
            selected => GoalPhaseStrategy.stepIntent(binding, selected, cursor.from.revision.value.toString))
          _ <- if (_strategy_frontier(cursor) && retained.value.binding == binding &&
              retained.record.currentProgression == cursor.from.currentProgression &&
              retained.value.stepBinding == step &&
              (if (GoalPhaseStrategy.intentCause.equals(entry.causation.value))
                GoalPhaseStrategy.matchesIntent(retained.value, expected) && prior.forall(previous =>
                  (if (step.nonEmpty) previous.value.stepBinding != step && previous.value.disposition == "adopted"
                   else previous.value.binding != binding &&
                     (cursor.controller.stage == O.Stage.Implementation || previous.value.disposition == "adopted")) ||
                    GoalPhaseStrategy.conclusivelyUnsent(previous.value) ||
                    step.exists(GoalPhaseStrategy.obsoleteUnclaimedStep(previous.value, binding, _)) ||
                    (previous.value.binding == binding && previous.value.stepBinding == step &&
                      GoalPhaseStrategy.canRedesign(previous.value)))
              else prior.exists(previous => GoalPhaseStrategy.follows(previous.value, retained.value))) &&
              (retained.value.disposition != "adopted" || step.fold(GoalPhaseStrategy.adopted(retained.value, binding))(
                GoalPhaseStepStrategy.adopted(retained.value, _))))
            Consequence.unit else F.invalid("Retained strategy crosses its adopted Plan, Step inputs or native intent")
        } yield ResumeWalk(this, step.fold {
          val completed: Vector[String] = cursor.controller.completed.map(_.step)
          cursor.copy(from = retained.record, phaseStrategy = Some(retained),
            strategyLegacySteps = cursor.strategyLegacySteps.orElse(Some(completed.toSet)))
        } { binding =>
          cursor.copy(from = retained.record, stepStrategy = Some(retained),
            adoptedStepStrategies = if (retained.value.disposition == "adopted")
              cursor.adoptedStepStrategies.updated(binding.step.identity, retained.value) else cursor.adoptedStepStrategies)
        })
        case Some(entry) if WeeklyUsageSupport.cause.equals(entry.causation.value) => for {
          retained <- WeeklyUsageSupport.retainedC(source.storage, source.current, cursor.from, core)
          (next, fact) = retained
          request <- _weekly_request_c(source, cursor)
          _ <- if (fact.participant == source.participantIdentity &&
            GoalPhaseOperatingProfiles.currentOrigin(_current_operating_context(core)).contains(fact.caller) &&
            GoalPhaseStrategicTaskDesign.weeklyMatches(fact, request)) Consequence.unit
            else F.invalid("Retained weekly usage crosses its source or candidate")
          _ <- org.simplemodeling.textus.smworkflow.caller.NativeCallerInformation.weeklyUsageExchangeC(
            org.simplemodeling.textus.smworkflow.value.WorkflowCodexSourceLocator(fact.thread, fact.turn, fact.item),
            fact.caller, fact.observedAt, fact.rawExchange, 1.0, 0L)
          located <- _next_cursor_c(cursor.copy(from = next, weeklyFact = Some(fact)))
        } yield located
        case Some(entry) if AdvisoryAttemptSupport.intentCause.equals(entry.causation.value) => for {
          retained <- AdvisoryAttemptSupport.retainedC(source.storage, source.current, cursor.from, core)
          intent = retained.value.intent
          binding = intent.binding
          _ <- if (!cursor.advisoryAttempts.contains(binding.opportunity) &&
            intent.participant == source.participantIdentity && intent.sourceRevision == cursor.from.revision.value.toString &&
            (if (binding.candidates.nonEmpty) cursor.controller.stage == O.Stage.Repair &&
              binding.opportunity.owner == "GoalPhaseWorkflow" &&
              binding.opportunity.sequence == cursor.from.revision.value.toString &&
              cursor.lastresult.exists { case (request, result) => request.kind == "ReviewStep" &&
                binding.opportunity.trigger == "review-approaches:" + result.resultReference.identity }
            else cursor.controller.stage == O.Stage.Decision &&
              cursor.advisoryOrigin.exists(origin => binding.opportunity.owner == "GoalPhaseWorkflow" &&
                binding.opportunity.sequence == origin.sequence && binding.opportunity.trigger == origin.trigger &&
                cursor.controller.repairControl.exists(_.observations.forall(_.scope == origin.scope)))) &&
            binding.opportunity.session == source.current.identity.value &&
            binding.planIdentity == cursor.controller.plan.identity && binding.planRevision == cursor.controller.plan.revision &&
            (if (binding.candidates.nonEmpty) cursor.lastresult.exists { case (request, result) =>
              request.kind == "ReviewStep" && request.candidate.exists(candidate =>
                candidate.head == binding.candidate.head && candidate.tree == binding.candidate.tree) &&
                cursor.priorReviews.exists(p => p.resultIdentity == result.resultReference.identity &&
                  p.result == result.result.value && request.candidate.contains(p.candidate) && request.checksReceipt.contains(p.checksReceipt))
            } else cursor.controller.candidate.exists(candidate =>
              candidate.head == binding.candidate.head && candidate.tree == binding.candidate.tree)) &&
            cursor.candidate.exists(_.payload.candidate.exists(candidate => candidate.head == binding.candidate.head && candidate.tree == binding.candidate.tree)))
            Consequence.unit else F.invalid("Advisory history crosses its Decision, participant, plan or candidate")
          repairInput <- if (binding.candidates.nonEmpty) for {
            semantic <- cursor.controller.next match {
              case value: O.Semantic if value.key.kind == O.WorkKind.RepairStep => Consequence.success(value)
              case _ => F.invalid("Advisory has no original Repair frontier")
            }
            context <- _review_context_c(cursor, "RepairStep")
            failure <- _check_failure_context_c(cursor, "RepairStep")
            publication <- _publication_failure_context_c(cursor, "RepairStep")
            request <- _request(source, cursor, semantic, context, failure, publication)
          } yield Some(request) else Consequence.success(Option.empty[S.Request])
          rebuilt <- repairInput.fold(_prepare_decision_advisory(source, cursor, core, intent.inputLimit))(
            _prepare_repair_advisory(source, cursor, _, core, intent.inputLimit)).map(Consequence.success)
            .getOrElse(F.invalid("Retained advisory input cannot be reconstructed from its original frontier"))
          schema <- rebuilt.task.schema.toJsonStringC
          _ <- if (rebuilt.binding == binding && rebuilt.context.state.exists(_.digest == intent.contextDigest) &&
            rebuilt.task.prompt == intent.prompt && rebuilt.task.attempt == intent.attempt &&
            rebuilt.task.continuation == intent.continuation && rebuilt.task.inputReference == intent.inputReference &&
            intent.requestReference == rebuilt.task.inputReference && GoalPhaseApiReview.diffDigest(schema) == intent.schemaDigest &&
            rebuilt.outputBytes == intent.outputBytes && rebuilt.outputTokens == intent.outputTokens) Consequence.unit
            else F.invalid("Retained advisory crosses its frozen context or request")
          _ <- retained.value.outcome match {
            case Some(outcome) if outcome.disposition == "completed" =>
              val recovered = for {
                evidence <- outcome.evidence
                metadata <- evidence.hcursor.get[Map[String, String]]("metadata").toOption
                raw <- evidence.hcursor.get[String]("record").toOption
                record <- new org.goldenport.record.io.RecordDecoder().json(raw).toOption
                response = org.goldenport.cncf.spi.ai.runner.AiRecordResponse(record, metadata.get("ai.execution.model"), metadata)
                proposal <- GoalPhaseApiReview.advisoryResponse(rebuilt.task, rebuilt.context, binding,
                  rebuilt.outputBytes, rebuilt.outputTokens, rebuilt.limit, response).toOption
                if outcome.proposal.contains(proposal)
              } yield proposal
              if (recovered.nonEmpty) Consequence.unit else F.invalid("Retained advisory receipt or proposal is not attributable")
            case _ => Consequence.unit
          }
          result <- retained.value.outcome match {
            case None => _paused_c(source, cursor.copy(advisoryAttempts = cursor.advisoryAttempts.updated(binding.opportunity, retained)),
              "Advisory intent remains pending; no redispatch or repair is authorized.")
            case Some(outcome) if outcome.disposition == "unknown" =>
              _paused_c(source, cursor.copy(advisoryAttempts = cursor.advisoryAttempts.updated(binding.opportunity, retained)),
                "Advisory outcome remains UNKNOWN; no redispatch or repair is authorized.")
            case Some(outcome) if binding.candidates.nonEmpty && outcome.disposition == "completed" => for {
              admission <- _reserved_alternative_c(cursor, retained.value)
              following <- GoalPhaseNativeHistory.nextC(source.current, retained.record)
              result <- following match {
                case Some(entry) if entry.causation.value == ReservedAlternativeSupport.cause => for {
                  saved <- ReservedAlternativeSupport.retainedC(source, retained.record, admission, core)
                  state <- cursor.controller._admit_reserved_alternative_c(admission.original, admission.selected)
                  next <- _next_cursor_c(cursor.copy(from = saved, controller = state,
                    advisoryAttempts = cursor.advisoryAttempts.updated(binding.opportunity, retained),
                    reservedAlternative = Some(admission)))
                } yield next
                case Some(_) => F.invalid("Selected alternative crosses its adjacent admission")
                case None => _paused_c(source, cursor.copy(from = retained.record,
                  advisoryAttempts = cursor.advisoryAttempts.updated(binding.opportunity, retained)),
                  "Verified selected alternative awaits its reserved owner admission.")
              }
            } yield result
            case Some(outcome) if binding.candidates.nonEmpty =>
              val detail = if (outcome.disposition == "completed") outcome.proposal.map { proposal =>
                "The verified advisory selection is retained; the original repair remains unadmitted pending owner decision. " +
                  proposal.presentation.choice + "\nOriginal action: " + proposal.instructions +
                  "\nOriginal rationale: " + proposal.rationale +
                  "\nEvidence: " + proposal.evidenceReferences.mkString(", ") +
                  "\nRequired checks: " + proposal.checks.mkString(", ")
              }.getOrElse("The advisory selection is unavailable; no repair is authorized.")
              else "The advisory did not produce a usable selection; no alternate route or repair is authorized."
              _paused_c(source, cursor.copy(from = retained.record,
                advisoryAttempts = cursor.advisoryAttempts.updated(binding.opportunity, retained)), detail)
            case Some(_) => _next_cursor_c(cursor.copy(from = retained.record,
              advisoryAttempts = cursor.advisoryAttempts.updated(binding.opportunity, retained)))
          }
        } yield result
        case Some(entry) if StrategicAttemptSupport.intentCause.equals(entry.causation.value) => for {
          retained <- StrategicAttemptSupport.retainedC(source.storage, source.current, cursor.from, core)
          _ <- if (retained.claim.forall(_.participant == source.participantIdentity)) Consequence.unit
            else F.invalid("Strategic claim crosses its Session participant")
          anticipated <- StrategicAttemptSupport.anticipatedC(cursor.from,
            retained.value.intent.allowance == "codex-subscription")
          semantic <- cursor.controller.next match {
            case value: O.Semantic if Set("RepairStep", "ReviewStep")(value.key.kind.toString) => Consequence.success(value)
            case _ => F.invalid("strategic attempt has no receipt-backed semantic frontier")
          }
          future = cursor.copy(from = anticipated)
          review <- _review_context_c(future, semantic.key.kind.toString)
          failure <- _check_failure_context_c(future, semantic.key.kind.toString)
          publication <- _publication_failure_context_c(future, semantic.key.kind.toString)
          saved <- retainedStrategicRequestC(retained.value.intent.issuedInput, legacy =>
            _request(source, future, semantic, review, failure, publication, legacystrategicinput = legacy))
          assignment: String = _assigned_id(source, saved).value
          _ <- if (cursor.strategicAttempt.forall(prior =>
              GoalPhaseStrategicTaskDesign.canFollowAstra(prior.value, retained.value)) &&
            assignment.equals(retained.value.intent.continuation) &&
            retained.value.intent.expectedRevision == (anticipated.revision.value + 1).toString) Consequence.unit
            else F.invalid("strategic attempt crosses its actual semantic frontier")
          result <- retained.value.result match {
            case None | Some(GoalPhaseStrategicTaskDesign.StrategicAttemptResult("unknown", _, _)) =>
              val intent = retained.value.intent
              val detail = if (intent.allowance == "codex-subscription")
                (if (retained.value.result.nonEmpty) "Subscription strategic outcome remains unknown; no redispatch. Intent: "
                 else if (retained.claim.nonEmpty) "Subscription claim is already retained; no new claim is granted. Intent: "
                 else "Subscription strategic intent remains pending; no dispatch. Intent: ") + intent.inputReference +
                  "; attempt: " + intent.attempt + "; source: " + cursor.from.identity.value + "@" + cursor.from.revision.value +
                  "; retained revision: " + retained.record.revision.value
              else "Strategic design outcome remains UNKNOWN; no redispatch. Attempt: " + intent.attempt
              val prior = cursor.strategicAttempt.flatMap(_.value.result).map { value =>
                if (value.disposition == "no-dispatch") GoalPhaseStrategicTaskDesign.RouteOutcome.Unavailable
                else GoalPhaseStrategicTaskDesign.RouteOutcome.Invalid
              }
              _paused_c(source, cursor.copy(strategicAttempt = Some(retained), strategicSource = Some(cursor.from),
                strategicPriorAstra = prior), detail)
            case Some(_) => _next_cursor_c(cursor.copy(from = retained.record, strategicAttempt = Some(retained)))
          }
        } yield result
        case Some(entry) if ProgramRepair.isIntent(entry.causation.value) =>
          _program_repair_history_c(source, cursor, core)
        case Some(entry) if GoalPhaseNativeReviewAttempt.groupedIntentCause.equals(entry.causation.value) => for {
          grouped <- GoalPhaseNativeReviewAttempt.retainedGroupedStartC(source.storage, source.current, cursor.from, core)
          binding = grouped.value.binding
          anticipated <- GoalPhaseNativeReviewAttempt.anticipatedGroupedC(cursor.from)
          bound = cursor.copy(from = anticipated, interveningReview = binding.intervening)
          semantic <- cursor.controller.next match {
            case value: O.Semantic if _is_review_kind(value.key.kind.toString) => Consequence.success(value)
            case _ => F.invalid("grouped review has no preceding independent review frontier")
          }
          context <- _review_context_c(bound, semantic.key.kind.toString)
          expected <- _request(source, bound, semantic, context, None, None)
          _ <- if (cursor.nativeReview.isEmpty && binding.matches(expected) &&
              binding.intervening.forall(e => context.exists(_.priorReviews.exists(prior =>
                prior.candidate == e.priorCandidate && prior.resultIdentity == e.priorResult && prior.checksReceipt == e.priorChecks))) &&
              cursor.candidate.exists(_.payload.candidate == expected.candidate) &&
              cursor.validation.exists(_.payload.outcome.contains("passed"))) Consequence.unit
            else F.invalid("grouped review crosses its candidate, check receipt or semantic frontier")
          criterionids: Vector[String] = expected.selectedPlan.effectiveAcceptance.toVector.flatMap(
            GoalPhaseAcceptanceBoundary.applicable(_, expected.kind)).map(_.identity)
          criteria = criterionids.toSet
          executionError = NativeReviewAttempt.configurationDiagnostic(binding, grouped.value.firstOutcome)
            .orElse(NativeReviewAttempt.configurationDiagnostic(
              binding.copy(attempt = NativeReviewAttempt.followupRequestId(binding)), grouped.value.secondOutcome))
          result <- executionError.fold {
            GoalPhaseNativeReviewAttempt.reconcileGrouped(grouped.value, grouped.value.workResource, criteria) match {
            case Left(reason) if grouped.value.phase == "result" &&
                grouped.value.firstOutcome.exists(outcome => outcome.status != "uncertain" ||
                  NativeReviewAttempt.returnedResultRejection(NativeReviewAttempt.Attempt(binding, Some(outcome)))) &&
                grouped.value.secondOutcome.exists(outcome => outcome.status != "uncertain" ||
                  NativeReviewAttempt.returnedResultRejection(NativeReviewAttempt.Attempt(
                    binding.copy(attempt = NativeReviewAttempt.followupRequestId(binding)), Some(outcome)))) &&
                binding.profile.flatMap(_.fallbackDecision).exists(_.transport == "codex") =>
              val attempt = GoalPhaseNativeReviewAttempt.Attempt(binding,
                Some(GoalPhaseNativeReviewAttempt.skipped("grouped-review-not-reconciled: " +
                  (if (Vector(grouped.value.firstOutcome, grouped.value.secondOutcome).flatten.exists(_.status == "timed-out"))
                    "provider-timeout" else reason))))
              _next_cursor_c(cursor.copy(from = grouped.record,
                nativeReview = Some(GoalPhaseNativeReviewAttempt.Retained(grouped.record, attempt, grouped = Some(grouped)))))
            case Left(reason) =>
              val results = grouped.value.firstOutcome.map(outcome =>
                NativeReviewAttempt.summary(NativeReviewAttempt.Attempt(binding, Some(outcome)))).toVector ++
                grouped.value.secondOutcome.map(outcome => NativeReviewAttempt.summary(NativeReviewAttempt.Attempt(
                  binding.copy(attempt = NativeReviewAttempt.followupRequestId(binding)), Some(outcome))))
              _paused_c(source, cursor, ("Grouped review remains retained: " + reason + ". " + results.mkString(" ")).trim)
            case Right(value) =>
              grouped.value.firstOutcome.map { original =>
                val attempt = GoalPhaseNativeReviewAttempt.Attempt(binding, Some(original.copy(result = Some(value))))
                _next_cursor_c(cursor.copy(from = grouped.record,
                  nativeReview = Some(GoalPhaseNativeReviewAttempt.Retained(grouped.record, attempt, grouped = Some(grouped)))))
              }.getOrElse(F.invalid("Reconciled grouped review has no retained first outcome"))
            }
          }(error => if (historyonly) _paused_c(source, cursor, error.display) else Consequence.Failure(error))
        } yield result
        case Some(entry) if GoalPhaseNativeReviewAttempt.intentCause.equals(entry.causation.value) => for {
          retained <- GoalPhaseNativeReviewAttempt.retainedC(source.storage, source.current, cursor.from, core)
          anticipated <- GoalPhaseNativeReviewAttempt.anticipatedC(cursor.from, retained.value.binding.followupSlotsVersion)
          bound = cursor.copy(from = anticipated, interveningReview = retained.value.binding.intervening)
          semantic <- cursor.controller.next match {
            case value: O.Semantic if _is_review_kind(value.key.kind.toString) => Consequence.success(value)
            case _ => F.invalid("native review dispatch has no preceding independent review frontier")
          }
          context <- _review_context_c(bound, semantic.key.kind.toString)
          expected <- _request(source, bound, semantic, context, None, None)
          _ <- if (cursor.nativeReview.isEmpty && retained.value.binding.matches(expected) &&
              cursor.reissuedUnknownReview.forall(prior => NativeReviewAttempt.reissueSuccessorMatches(prior, retained.value.binding)) &&
              (cursor.reissuedUnknownReview.isEmpty && cursor.dailyReviewRetry.isEmpty ||
                retained.value.binding.prepaidRouting == _review_retry_prepaid(cursor, retained.value.binding.dailyOnly)) &&
              (!NativeReviewAttempt.automaticReissue(cursor.from) ||
                NativeReviewAttempt.automaticReissueBinding(retained.value.binding)) &&
              cursor.dailyReviewRetry.forall(prior => (retained.value.binding.dailyOnly.isEmpty ||
                retained.value.binding.dailyOnly == _retained_retry_daily(prior)) &&
                prior.value.binding.sameReview(retained.value.binding)) &&
              retained.value.binding.intervening.forall(e => context.exists(_.priorReviews.exists(prior =>
                prior.candidate == e.priorCandidate && prior.resultIdentity == e.priorResult && prior.checksReceipt == e.priorChecks))) &&
              cursor.candidate.exists(_.payload.candidate == expected.candidate) &&
              cursor.validation.exists(_.payload.outcome.contains("passed"))) Consequence.unit
            else F.invalid("native review dispatch crosses its candidate, check receipt or semantic frontier")
          binding = retained.value.binding
          reissue <- GoalPhaseNativeReviewAttempt.retainedReissueC(source, core, retained)
          rejectedfallback = cursor.reissuedUnknownReview.flatMap(prior => NativeReviewAttempt.rejectedResultReissueFallback(prior, retained))
            .orElse(NativeReviewAttempt.refusedWithoutCorrection(retained))
          // An earlier release sent a review with an unknown result again. Only its retained history continues that way.
          retried <- if (!retained.value.outcome.exists(NativeReviewAttempt.unconfirmed)) Consequence.success(true)
            else GoalPhaseNativeHistory.nextC(source.current, retained.record)
              .map(_.exists(entry => GoalPhaseNativeReviewAttempt.intentCause.equals(entry.causation.value)))
          errorBinding = retained.followup.filter(_.value.first.status == "context-request")
            .fold(binding)(round => binding.copy(attempt = round.value.requestId))
          result <- reissue match {
            case Some(record) if cursor.reissuedUnknownReview.isEmpty => for {
              next <- GoalPhaseNativeHistory.nextC(source.current, record)
              continued = cursor.copy(from = record, reissuedUnknownReview = Some(retained))
              result <- if (NativeReviewAttempt.canResumeRetainedReissue(retained, next.map(_.causation.value)))
                _next_cursor_c(continued)
              else _paused_c(source, continued,
                "The retained review reissue has no recorded successor and a provider route remains unresolved.")
            } yield result
            case Some(_) => F.invalid("Independent review already consumed its one-time reissue")
            case None if rejectedfallback.nonEmpty =>
              _next_cursor_c(cursor.copy(from = retained.record,
                nativeReview = Some(retained.copy(rejectedResultFallbackFrom = rejectedfallback)), dailyReviewRetry = None))
            case None if !NativeReviewAttempt.automaticReissue(cursor.from) && NativeReviewAttempt.dailyRetryable(retained) && retried => for {
              successor <- GoalPhaseNativeHistory.nextC(source.current, retained.record)
              next <- successor match {
                case Some(entry) if GoalPhaseNativeReviewAttempt.intentCause.equals(entry.causation.value) =>
                  _next_cursor_c(cursor.copy(from = retained.record, dailyReviewRetry = Some(retained)))
                case _ if retained.value.outcome.exists(_.status == "timed-out") =>
                  val next = cursor.copy(from = retained.record, nativeReview = Some(retained), dailyReviewRetry = None)
                  NativeReviewAttempt.route(retained.value) match {
                    case NativeReviewAttempt.Route.Codex => _next_cursor_c(next)
                    case _ => _paused_c(source, next, NativeReviewAttempt.summary(retained.value))
                  }
                case Some(_) => F.invalid("Daily review retry crosses an unrelated successor")
                case None => Consequence.success(Frontier(cursor.copy(from = retained.record, dailyReviewRetry = Some(retained))))
              }
            } yield next
            case None => NativeReviewAttempt.configurationDiagnostic(errorBinding, retained.value.outcome).fold {
              GoalPhaseNativeReviewAttempt.route(retained.value) match {
              case GoalPhaseNativeReviewAttempt.Route.Wait =>
                val summary = GoalPhaseNativeReviewAttempt.retainedSummary(retained)
                val selection = if (NativeReviewAttempt.reissuable(retained) && cursor.reissuedUnknownReview.isEmpty &&
                    !NativeReviewAttempt.automaticReturnedDailyReissue(retained))
                  s" The current attempt for an explicit review reissue is ${binding.attempt}." else ""
                val continued = cursor.copy(nativeReview = Some(retained))
                if (!NativeReviewAttempt.returnedUnconfirmed(retained)) _paused_c(source, continued, summary + selection)
                else GoalPhaseNativeHistory.nextC(source.current, retained.record).flatMap {
                  case Some(next) if next.causation.value.startsWith(GoalPhaseReviewFollowup.causePrefix) =>
                    _next_cursor_c(continued.copy(from = retained.record))
                  case _ => _paused_c(source, continued, summary + selection)
                }
              case _ => _next_cursor_c(cursor.copy(from = retained.record, nativeReview = Some(retained), dailyReviewRetry = None))
              }
            }(error => if (historyonly) _paused_c(source, cursor, error.display) else Consequence.Failure(error))
          }
        } yield result
        case Some(entry) if (entry.causation.value: String) == (ScalaMetalsProcess.intentCause: String) => for {
          context <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation).map(Consequence.success)
            .getOrElse(F.invalid("Metals attempt has no failed Step"))
          (step, candidate, validation) = context
          saved <- ScalaMetalsProcess.retainedC(source, core, cursor.from)
          value = saved.value
          locators = DeterministicRepair.compilerLocators(validation.payload)
          previous <- ScalaMetalsProcess.attemptsSinceC(source, core, cursor.from, validation.record,
            step.identity, value.candidate, value.validationReference)
          _ <- if ((cursor.controller.stage: O.Stage) == (O.Stage.Repair: O.Stage) &&
              value.step == step.identity && candidate.payload.candidate.exists(_.tree == value.candidate) &&
              locators.exists { finding =>
                val expectedReference: String = validation.record.revision.value.toString + ":" + finding.checkIdentity
                expectedReference.equals(value.validationReference)
              } &&
              value.diagnosticOrdinal.forall(ordinal => locators.lift(ordinal - 1).exists { finding =>
                val reference: String = validation.record.revision.value.toString + ":" + finding.checkIdentity
                reference.equals(value.validationReference) &&
                  value.proposal.forall(proposal => ScalaLintRepair.handwrittenPath(d.target.root, finding.path).contains(proposal.path))
              }) &&
              ScalaMetalsProcess.permitsAttempt(previous, value) &&
              (_compile_tools_open(cursor, step.identity) || _remaining_compiler_diagnostic_progress(cursor)) &&
              saved.value.proposal.forall(proposal => DeterministicRepair.matchesCompilerSource(source, cursor.from,
                candidate, validation, proposal, step.ownedPaths.toSet, Some(value)))) Consequence.unit
            else F.invalid("Metals attempt crosses failed candidate or allowlisted source")
          outcome = ScalaMetalsProcess.progressOutcome(value)
          tool = if (value.tool.nonEmpty) "scalafix" else "metals"
          diagnostic = Metrics.DiagnosticObservation(source.current.identity.value + ":scala-metals:" + value.sourceRevision,
            tool, outcome,
            if (value.process.nonEmpty || value.application.exists(_.processes.nonEmpty) ||
                outcome.exists(Set("completed", "no-action", "timed-out", "incompatible", "ambiguous", "advisory", "failed"))) Some(true)
              else if (outcome.contains("disabled") || (value.tool.isEmpty && outcome.contains("unavailable"))) Some(false)
              else None,
            value.process.flatMap(p => if (p.termination.startsWith("Exited(") || Set("TimedOut", "Cancelled")(p.termination)) Some(true)
              else if (Set("NotStarted", "LaunchFailed")(p.termination)) Some(false) else None))
          recorded = cursor.copy(operations = cursor.operations.copy(toolDiagnostics = cursor.operations.toolDiagnostics :+ diagnostic))
          readOnlyDiscovery <- if (ScalaMetalsProcess.readOnlyDiscoveryReference(value, validation).nonEmpty)
            GoalPhaseNativeHistory.nextC(source.current, saved.record)
              .map(_.forall(_.causation.value == ScalaMetalsProcess.fallbackCause))
            else Consequence.success(false)
          result <- outcome match {
            case None => _paused_c(source, recorded, _diagnostic_wait_summary(value, tool))
            case Some("unknown") if !readOnlyDiscovery => _paused_c(source, recorded, _diagnostic_wait_summary(value, tool))
            case Some(_) => _next_cursor_c(recorded.copy(from = saved.record, diagnosticTool = Some(saved),
              diagnosticAttempts = (cursor.diagnosticAttempts :+ saved).takeRight(34)))
          }
        } yield result
        case Some(entry) if entry.causation.value.equals(ScalaMetalsProcess.fallbackCause) => for {
          context <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
            .map(Consequence.success).getOrElse(F.invalid("Scala diagnostic fallback has no failed Step"))
          (step, _, validation) = context
          saved <- ScalaMetalsProcess.retainedFallbackC(source, core, cursor.from)
          value = saved.value
          _ <- if (cursor.controller.stage == O.Stage.Repair && value.step == step.identity &&
              value.candidate == validation.payload.candidate.tree &&
              value.validationRevision == validation.record.revision.value.toString &&
              ScalaMetalsProcess.fallbackCheck(validation.payload).contains(value.check) && _diagnostic_fallback(cursor).isEmpty)
            Consequence.unit else F.invalid("Scala diagnostic fallback crosses its failed Step or repeats an exhausted route")
          _ <- if (value.planning.forall(proof =>
              cursor.diagnosticTool.exists(tool => tool.record == cursor.from && ScalaMetalsProcess.legacySnapshotNonStart(tool.value)) &&
              GoalPhaseRepairPlanningContinuation.valid(proof, validation.payload.candidate) &&
              proof.paths.forall(path => !step.ownedPaths.exists(GoalPhaseNativeCandidateBoundary.covers(_, path)) &&
                !_protected_repair_planning_paths(cursor).contains(path)))) Consequence.unit
            else F.invalid("Retained planning continuation crosses its stopped compiler diagnostic or protected inputs")
          discovery = cursor.diagnosticTool.filter(_.record == cursor.from)
            .flatMap(tool => ScalaMetalsProcess.readOnlyDiscoveryReference(tool.value, validation))
          _ <- if (value.readOnlyDiscovery == discovery) Consequence.unit
            else F.invalid("Retained Scala diagnostic fallback crosses its read-only BSP discovery")
          result <- _next_cursor_c(cursor.copy(from = saved.record, diagnosticFallback = Some(saved)))
        } yield result
        case Some(entry) if (entry.causation.value: String) == (BoundedCompilerSupport._compiler_intent_cause: String) => for {
          context <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation).map(Consequence.success)
            .getOrElse(F.invalid("bounded compiler attempt has no failed Step"))
          (step, candidate, validation) = context
          retained <- BoundedCompilerSupport._compiler_retained_c(source, core, cursor.from)
          actual = retained.value
          original = cursor.compilerOriginals.get(step.identity).filter(_ => cursor.deterministicRestored.contains(step.identity))
            .getOrElse((candidate, validation))
          locator = DeterministicRepair.compilerLocator(original._2.payload)
          reference = GoalPhaseCompilePackage.validationSource(source.current.identity.value, original._2.payload).identity
          expectedAttempt: String = source.current.identity.value + ":bounded-compiler:" + cursor.from.revision.value + ":" + step.identity
          expectedContinuation: String = source.current.identity.value + ":bounded-compiler-continuation:" + cursor.from.revision.value + ":" + step.identity
          expectedValidationReference: String = original._2.record.revision.value.toString + ":" + actual.check
          attemptKey: (String, String) = (step.identity, actual.candidate)
          _ <- if ((cursor.controller.stage: O.Stage) == (O.Stage.Repair: O.Stage) && (actual.step: String) == (step.identity: String) &&
              original._1.payload.candidate.exists(value => (value.tree: String) == (actual.candidate: String)) && locator.exists(value => (value.checkIdentity: String) == (actual.check: String)) &&
              (actual.inputReference: String) == (reference: String) &&
              (actual.attempt: String) == expectedAttempt &&
              (actual.continuation: String) == expectedContinuation &&
              actual.proposal.forall(proposal =>
                step.ownedPaths.contains(proposal.path) &&
                (proposal.validationReference: String) == expectedValidationReference) &&
              !cursor.compilerAttempts.contains(attemptKey))
            Consequence.unit else F.invalid("bounded compiler attempt crosses failed candidate or check")
          fact = BoundedCompilerSupport.callFact(cursor.from, retained)
          operations = if (fact.execution == "confirmed")
            cursor.operations.attempted(step.identity, fact.invocation, None).ai(step.identity, Some(true))
          else cursor.operations.ai(step.identity, None)
          recorded = operations.copy(calls = operations.calls :+ fact)
          result <- actual.outcome match {
            case None | Some("unknown") => _paused_c(source, cursor.copy(operations = recorded),
              "Bounded compiler attempt remains UNKNOWN; no redispatch.")
            case Some(_) => _next_cursor_c(cursor.copy(from = retained.record,
              compilerAttempts = cursor.compilerAttempts.updated(attemptKey, retained),
              operations = recorded))
          }
        } yield result
        case Some(entry) if (entry.causation.value: String) == (DeterministicRepair.applyIntentCause: String) => for {
          context <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation).map(Consequence.success)
            .getOrElse(F.invalid("deterministic repair has no original failed Step validation"))
          (step, candidate, validation) = context
          retained <- DeterministicRepair.retainedTransactionC(source, core, cursor.from)
            .flatMap(_.map(Consequence.success).getOrElse(F.invalid("deterministic repair lost its intent")))
          providerKey: (String, String) = (step.identity, retained.value.transaction.candidate)
          provider = cursor.compilerAttempts.get(providerKey)
          validprovider = provider.exists(observed => observed.value.outcome.contains("completed") &&
            java.util.Objects.equals(observed.record, cursor.from) && observed.value.proposal.exists(proposal =>
              java.util.Objects.equals(proposal.copy(sourceRevision = cursor.from.revision.value.toString), retained.value.transaction)))
          diagnosticTool = cursor.diagnosticTool.filter { saved =>
            val revision: InstanceRevision = saved.record.revision
            revision.equals(cursor.from.revision) && saved.value.proposal.exists(proposal =>
              java.util.Objects.equals(proposal.copy(sourceRevision = cursor.from.revision.value.toString), retained.value.transaction))
          }
          compilerMatch = DeterministicRepair.matchesCompilerSource(source, cursor.from, candidate, validation,
            retained.value.transaction, step.ownedPaths.toSet, diagnosticTool.map(_.value))
          builtIn = ScalaLintRepair.matches(source, cursor.from, candidate, validation, retained.value.transaction, step.ownedPaths.toSet) ||
            ScalaLintRepair.matchesTerminal(cursor.from, cursor.controller, candidate, validation, retained.value.transaction,
              cursor.lastresult, cursor.issues)
          _ <- if (java.util.Objects.equals(cursor.controller.stage, O.Stage.Repair) &&
              ((_compile_tools_open(cursor, step.identity) && (compilerMatch || builtIn)) ||
                diagnosticTool.nonEmpty && compilerMatch && _remaining_compiler_diagnostic_progress(cursor) ||
                validprovider)) Consequence.unit
            else F.invalid("deterministic repair differs from its original validated Step and ownership")
          transaction = retained.value.transaction
          applicationId = _repair_apply_reference(transaction)
          result <- retained.value.outcome match {
            case None => _paused_c(source, cursor, "The deterministic edit has no retained result and remains UNKNOWN.")
            case Some("conflict") => _next_cursor_c(cursor.copy(from = retained.record,
              deterministicRepairs = cursor.deterministicRepairs.updated(step.identity, retained),
              operations = if (validprovider) cursor.operations else cursor.operations.attempted(step.identity, applicationId, None)))
            case Some("updated") => cursor.controller.next match {
              case semantic: O.Semantic if semantic.key.kind == O.WorkKind.RepairStep => for {
                state <- cursor.controller.acceptC(O.SemanticCompleted(semantic.key,
                  "Retained programmatic Scala diagnostic correction; normal validation is required", false))
                localCompiler = compilerMatch && (DeterministicRepair.deterministicCompilerFinding(validation.payload).nonEmpty ||
                  diagnosticTool.isEmpty && DeterministicRepair.matchesFixedRule(source, validation, transaction, step.ownedPaths.toSet))
                tool = diagnosticTool.map(_.value.tool.fold("metals")(_ => "scalafix"))
                  .orElse(Option.when(builtIn || localCompiler)("built-in"))
                metric = Option.when(!validprovider) {
                  retained.record.revision.value.toString -> AppliedRepair(applicationId, tool,
                    tool.getOrElse("unattributed"), Vector(ByteChange(transaction.path,
                      GoalPhaseNativeScalaCleanup.hashText(transaction.expected),
                      GoalPhaseNativeScalaCleanup.hashText(transaction.patched))),
                    Vector(applicationId) ++ diagnosticTool.map(saved => saved.record.identity.value + ":scala-metals:" + saved.value.sourceRevision + ":result"))
                }
                found <- _next_cursor_c(cursor.copy(from = retained.record, controller = state,
                  candidate = None, validation = None,
                  operations = metric.fold(cursor.operations)(_ => cursor.operations.attempted(step.identity, applicationId, Some(applicationId))),
                  metricDiagnostic = metric, metricRepairCandidate = None,
                  deterministicRepairs = cursor.deterministicRepairs.updated(step.identity, retained),
                  diagnosticApplications = diagnosticTool.fold(cursor.diagnosticApplications)(saved =>
                    cursor.diagnosticApplications.updated(applicationId, saved.value.tool.fold("metals")(_ => "scalafix"))),
                  diagnosticApplicationAttempts = diagnosticTool.fold(cursor.diagnosticApplicationAttempts - step.identity)(saved =>
                    cursor.diagnosticApplicationAttempts.updated(step.identity, saved)),
                  deterministicRestored = cursor.deterministicRestored - step.identity,
                  compileRepairOrigin = _compile_repair_origin(step.identity, candidate, validation,
                    if (validprovider) Restore.Route.Free
                    else if (diagnosticTool.nonEmpty) Restore.Route.Metals else Restore.Route.BuiltIn),
                  compilerOriginals = if (validprovider) cursor.compilerOriginals else
                    cursor.compilerOriginals.updated(step.identity, (candidate, validation))))
              } yield found
              case _ => F.invalid("deterministic repair has no corresponding native RepairStep transition")
            }
            case _ => F.invalid("unknown deterministic repair outcome")
          }
        } yield result
        case Some(entry) if entry.causation.value.equals(Restore.intentCause) => for {
          context <- _failed_compile_repair(cursor).map(Consequence.success)
            .getOrElse(F.invalid("compile repair restore has no failed repair"))
          (origin, candidate, validation) = context
          retained <- Restore.retainedC(source, core, cursor.from, origin, validation)
          _ <- if (_compile_repair_ineffective(origin, validation, retained.value.paths)) Consequence.unit
            else F.invalid("compile repair restore crosses an edit that reduced the compiler errors")
          reference = origin.validation.record.revision.value.toString
          result <- retained.value.outcome match {
            case Some("restored") => _next_cursor_c(cursor.copy(from = retained.record,
              candidate = Some(origin.candidate), validation = Some(origin.validation), compileRepairOrigin = None,
              compileRepairsReverted = cursor.compileRepairsReverted.updated(reference,
                cursor.compileRepairsReverted.getOrElse(reference, Vector.empty) :+ origin.route),
              deterministicRepairs = cursor.deterministicRepairs - origin.step,
              deterministicRestored = cursor.deterministicRestored - origin.step,
              metricDiagnostic = None, metricRepairCandidate = None, nativeProgramRepair = None, programRepairSource = None))
            // A source changed during the restore. That change is newer, so the repair goes on from the current source.
            // The edit no longer counts as applied, so the rollback for other failures leaves it alone too.
            case Some(_) => _next_cursor_c(cursor.copy(from = retained.record, compileRepairOrigin = None,
              deterministicRepairs = cursor.deterministicRepairs - origin.step,
              deterministicRestored = cursor.deterministicRestored - origin.step))
            case None => _paused_c(source, cursor, "Taking back a compile repair has no retained result and remains UNKNOWN.")
          }
        } yield result
        case Some(entry) if (entry.causation.value: String) == (DeterministicRepair.rollbackIntentCause: String) => for {
          context <- DeterministicRepair.rollbackContext(cursor.controller, cursor.from, cursor.candidate, cursor.validation,
            cursor.deterministicRepairs, cursor.deterministicRestored).map(Consequence.success)
            .getOrElse(F.invalid("deterministic rollback has no actual failed revalidation"))
          (step, applied, candidate, validation) = context
          retained <- DeterministicRepair.retainedTransactionC(source, core, cursor.from, "rollback")
            .flatMap(_.map(Consequence.success).getOrElse(F.invalid("deterministic rollback lost its intent")))
          _ <- if (retained.value.transaction == applied.value.transaction &&
              (retained.value.rollback: Option[DeterministicRepair.Rollback]) == (DeterministicRepair.failedRevalidation(applied, cursor.from, candidate, validation): Option[DeterministicRepair.Rollback]))
            Consequence.unit else F.invalid("deterministic rollback crosses its applied edit or revalidation")
          applicationId = _repair_apply_reference(applied.value.transaction)
          result <- retained.value.outcome match {
            case Some("updated") => _next_cursor_c(cursor.copy(from = retained.record,
              deterministicRestored = cursor.deterministicRestored + step,
              metricDiagnostic = None, metricRepairCandidate = None,
              restoredDiagnosticValidation = Option.when(cursor.diagnosticApplicationAttempts.contains(step) &&
                _diagnostic_candidate_applied(cursor, applicationId, validation.payload))(
                applicationId -> validation.record.revision.value.toString)))
            case Some("conflict") => _paused_c(source, cursor,
              "The deterministic rollback encountered changed source. The conflicting change is retained.")
            case _ => _paused_c(source, cursor, "The deterministic rollback has no retained result and remains UNKNOWN.")
          }
        } yield result
        case Some(entry) if entry.causation.value.startsWith("ordered-qualification-selected:") => for {
          candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Qualification history has no native candidate"))
          retained <- GoalPhaseQualification.retainedC(GoalPhaseQualification.Source(source, cursor.from, cursor.controller, candidate), d, core,
            historyOnly = true)
          result <- _next_cursor_c(cursor.copy(from = retained.record))
        } yield result
        case Some(entry) if Set("ordered-journal-findings-intent", "ordered-journal-findings-result")(entry.causation.value) => for {
          retained <- GoalPhaseNativeJournalFinding.retainedC(_recording_source(source, cursor), d, core)
            .flatMap(_.map(Consequence.success).getOrElse(F.invalid("actual Journal Finding history has no retained intent")))
          result <- if (!retained.policyMatches) _paused_c(source, cursor,
            "Journal Finding policy conflicts with the retained intent. No automatic replay or destination change.")
          else retained.payload.outcomes match {
            case None => _paused_c(source, cursor,
              "Journal Finding intent has an unknown recording outcome. No automatic append replay or further work.")
            case Some(_) => _next_cursor_c(cursor.copy(from = retained.record,
              findings = N.journaled(cursor.findings, GoalPhaseNativeJournalFinding.completed(retained))))
          }
        } yield result
        case Some(entry) if Set("ordered-document-progress-intent", "ordered-document-progress-result")(entry.causation.value) =>
          cursor.documents match {
            case None => F.invalid("document progress has no actual selected source")
            case Some(documents) => for {
              retained <- GoalPhaseNativeDocumentProgress.retainedC(source, d, core, cursor.from,
                cursor.controller, documents, cursor.progress).flatMap(_.map(Consequence.success)
                  .getOrElse(F.invalid("actual progress history has no retained intent")))
              result <- retained.payload.outcome match {
                case Some("updated") => for {
                  policy <- P.policyC(cursor.controller.plan, documents, d.candidatePaths)
                  result <- _next_cursor_c(cursor.copy(from = retained.record, progress = Some(retained.payload.desired),
                    documentpolicy = Some(policy)))
                } yield result
                case Some(conflict) => Consequence.success[Located](Paused(cursor.copy(from = retained.record),
                  "Document progress File conflict recorded: " + conflict + ". No automatic retry or rewrite."))
                case None => _paused_c(source, cursor,
                  "Document progress intent has an unknown File effect. No automatic replay or further work.")
              }
            } yield result
          }
        case Some(entry) if Set("ordered-document-plan-selected", "ordered-document-plan-conflicted")(entry.causation.value) =>
          cursor.documents match {
            case None => F.invalid("document selection has no original selected source")
            case Some(previous) => for {
              selected <- GoalPhaseNativeDocumentPlan.retainedC(source, core, cursor.from, cursor.controller, previous)
                .flatMap(_.map(Consequence.success).getOrElse(F.invalid("actual document transition has no retained business selection")))
              result <- _next_cursor_c(_selected_cursor(cursor, selected))
            } yield result
          }
        case Some(entry) if entry.suspension.nonEmpty => for {
          pending <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
          boundary <- entry.suspension.map(Consequence.success)
            .getOrElse(F.invalid("suspended history entry has no suspension boundary"))
          recording <- N.requiredC
          human <- H.requiredC
          result <- if ((boundary.completion.value: String) == (recording.metadata.completionContract.identity: String)) {
            val recordingsource = _recording_source(source, cursor)
            if (soughtrecording.contains(N.identity(recordingsource)))
              _recording_port.issuedC(recordingsource, core).map(_ => LocatedRecording(recordingsource, cursor.projectedpaths): Located)
            else _recording_port.retainedC(recordingsource, core).flatMap {
              case None => Consequence.success[Located](LocatedRecording(recordingsource, cursor.projectedpaths))
              case Some(value) => _next_cursor_c(cursor.copy(from = value.record,
                findings = N.consumed(cursor.findings, value.completed)))
            }
          } else if ((boundary.completion.value: String) == (human.metadata.completionContract.identity: String)) for {
            decision <- _human_source_c(source, cursor)
            _ <- if ((boundary.continuationIdentity.value: String) == (H.identity(decision).value: String)) Consequence.unit
              else F.invalid("actual Human suspension differs from its Decision source")
            port <- _human_port_c
            policyfollowing <- GoalPhaseNativeHistory.nextC(source.current, pending)
            reviewvalidation <- if (policyfollowing.exists(_.causation.value.startsWith(GoalPhaseReviewFollowup.causePrefix))) for {
              _ <- if (_review_scope_evidence_gap(cursor)) Consequence.unit
                else F.invalid("Retained review validation cannot supersede a business Decision")
              next <- GoalPhaseNativeHistory.prefixC(source.current, policyfollowing.get.revision)
              saved <- _review_followup_validation_c(source, cursor, Vector.empty, core, Some(next), Some(decision -> pending))
            } yield Some(saved) else Consequence.success(Option.empty[GoalPhaseNativeValidation.AdmissionResume])
            automatic <- if (policyfollowing.exists(_.causation.value.startsWith(T.causePrefix)) &&
                decision.sourceHistoryRecovery.nonEmpty) for {
              recovery <- decision.sourceHistoryRecovery.map(Consequence.success)
                .getOrElse(F.invalid("automatic supersession has no source history recovery"))
              original <- GoalPhaseNativeHistory.prefixC(source.current,
                InstanceRevision(recovery.sourceRevision.toLong))
              saved <- T.retainedC(source, d, core, original, cursor.controller,
                cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, Some(decision),
                _active_primary_repair(cursor))
                .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Automatic supersession has no exact retained selection")))
            } yield Some(saved) else Consequence.success(Option.empty[T.Saved])
            normalization <- if (policyfollowing.exists(_.causation.value.startsWith("ordered-source-history-normalization:")) &&
                decision.sourceHistoryRecovery.nonEmpty) for {
              recovery <- decision.sourceHistoryRecovery.map(Consequence.success)
                .getOrElse(F.invalid("source history normalization has no recovery"))
              original <- GoalPhaseNativeHistory.prefixC(source.current,
                InstanceRevision(recovery.sourceRevision.toLong))
              saved <- GoalPhaseSourceHistoryNormalization.retainedC(source, d, core, original, cursor.controller,
                cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, Some(decision),
                _active_primary_repair(cursor))
            } yield saved else Consequence.success(Option.empty[GoalPhaseSourceHistoryNormalization.Saved])
            policy <- if (policyfollowing.exists(_.causation.value.startsWith("ordered-repair-policy-adoption:")))
              GoalPhaseRepairPolicyAdoption.retainedC(GoalPhaseRepairPolicyAdoption.Source(source, pending,
                cursor.controller, Some(decision), Some(decision.input -> decision.result)), core).map(Some(_))
              else Consequence.success(Option.empty[GoalPhaseRepairPolicyAdoption.Resumed])
            inventory <- if (policy.isEmpty && cursor.controller.releaseRepairActive &&
                cursor.controller.decisionSource.contains(O.Stage.Repair) && policyfollowing.exists(entry =>
                  entry.causation.value.startsWith(K.humanCausationPrefix) &&
                    entry.currentProgression.contains(ProgressionReference("phase.Repair"))))
              _phase_inventory_human_source_c(source, cursor, decision, None).flatMap(K.retainedC(_, d, core))
              else Consequence.success(Option.empty[K.Saved])
            currentinventory <- if (policyfollowing.exists(entry => (entry.causation.value: String) == (L.humanCausation: String))) for {
              selected <- _current_inventory_source_c(source, cursor, Some(decision)).flatMap(_.map(Consequence.success)
                .getOrElse(F.invalid("current inventory supersession has no exact actual semantic source")))
              saved <- L.retainedC(selected, d, core).flatMap(_.map(Consequence.success)
                .getOrElse(F.invalid("current inventory supersession has no retained receipt")))
            } yield Some(saved) else Consequence.success(Option.empty[L.Saved])
            adopted <- if (reviewvalidation.nonEmpty || policy.nonEmpty || inventory.nonEmpty || currentinventory.nonEmpty ||
                decision.sourceHistoryRecovery.nonEmpty || decision.developmentReconstruction.nonEmpty)
              Consequence.success(Option.empty[GoalPhaseRemainingPlanAdoption.Selected])
              else GoalPhaseRemainingPlanAdoption.retainedC(decision, core, Some(d))
            superseded = cursor.copy(reopenedPlanning = None)
            result <- if (reviewvalidation.nonEmpty) _next_cursor_c(_review_followup_cursor(superseded, reviewvalidation.get))
            else if (automatic.nonEmpty) {
              val selected = automatic.map(Consequence.success).getOrElse(F.invalid("automatic supersession selection is absent"))
              selected.flatMap { saved =>
                _next_cursor_c(superseded.copy(from = saved.record, sourceHistoryRecovery = None, inspectionSource = None,
                  sourceHistoryRecoveryConsumed = true, consumedhistorysubjects = cursor.consumedhistorysubjects +
                    ContextReference(saved.selection.target.recovery.sessionId, saved.selection.target.recovery.sourceRevision),
                  sourceHistoryAutomatic = Some(saved)))
              }
            } else if (normalization.nonEmpty) {
              val selected = normalization.map(Consequence.success).getOrElse(F.invalid("source history normalization selection is absent"))
              selected.flatMap { saved =>
                _next_cursor_c(superseded.copy(from = saved.record, sourceHistoryRecovery = None, inspectionSource = None,
                  sourceHistoryRecoveryConsumed = true, consumedhistorysubjects = cursor.consumedhistorysubjects +
                    ContextReference(saved.direction.target.recovery.sessionId, saved.direction.target.recovery.sourceRevision),
                  sourceHistoryNormalization = Some(saved)))
              }
            } else if (policy.nonEmpty) {
              val selected = policy.map(Consequence.success).getOrElse(F.invalid("repair policy selection is absent"))
              selected.flatMap { resumed =>
                _next_cursor_c(superseded.copy(from = resumed.record, controller = resumed.controller))
              }
            } else if (currentinventory.nonEmpty)
              currentinventory.fold[Consequence[WalkStep]](F.invalid("current inventory selection is absent"))(selected =>
                _next_cursor_c(_current_inventory_cursor(superseded, selected)))
            else if (inventory.nonEmpty)
              inventory.fold[Consequence[WalkStep]](F.invalid("phase inventory selection is absent"))(selected =>
                _next_cursor_c(_phase_inventory_cursor(superseded, selected)))
            else adopted match {
              case Some(value) => for {
                projected <- value.currentinventory match {
                  case Some(inventory) if (_projection_mode && historyonly) || inventory.review.nonEmpty => for {
                    component <- core.component.map(Consequence.success)
                      .getOrElse(F.invalid("retained current inventory has no Component"))
                    paths <- GoalPhaseRemainingPlanAdoption.currentInventoryPathsC(inventory, d.candidatePaths,
                      component.core.instanceId.canonicalKey)
                    projection <- if (_projection_mode && historyonly) Consequence.success(Some(paths))
                      else if (paths == d.candidatePaths) Consequence.success(Option.empty[Vector[String]])
                      else F.invalid("Current Review inventory is no longer registered at its adopted staging ordinals")
                  } yield projection
                  case _ => Consequence.success(Option.empty[Vector[String]])
                }
                selectedpaths = projected.getOrElse(d.candidatePaths)
                _ <- value.dependencySourceDirection.fold(Consequence.unit) { direction =>
                  if (GoalPhaseDependencySourceRevision.isSuccessor(direction.target)) cursor.dependencySourceDirection match {
                    case Some(original) if GoalPhaseDependencySourceRevision.successorValid(original, direction, cursor.dependencyApprovals) &&
                        (if (direction.target.sourceSuccession.nonEmpty)
                          GoalPhaseDependencySourceRevision.sourcePreviousValid(original, direction.target, cursor.consumptionDirection)
                        else cursor.consumptionDirection.isEmpty) =>
                      cursor.dependencyChain.sourceC(original)
                    case _ => F.invalid("consumption direction crosses the original source or actual native approvals")
                  } else if (direction.target.initialOrigin.exists(origin =>
                      !cursor.initialSourceLineage.contains(origin.lineage))) F.invalid("initial source Direction crosses its genuine retained ReviseWork lineage")
                  else if (cursor.dependencySourceDirection.isEmpty && cursor.dependencyAdmission.contains(direction.target.predecessor) &&
                      direction.target.ancestors == cursor.dependencyChain.accepted.map(a =>
                        GoalPhaseDependencySourceRevision.Ancestor(a.capture, a.closureRevision)))
                    cursor.dependencyChain.resolveC(direction.target.predecessor)
                  else F.invalid("source direction crosses the actual reconstructed dependency lineage")
                }
                policy <- P.retainedPolicyC(cursor.documentpolicy, value.controller.plan, selectedpaths)
                nextport = if (projected.nonEmpty) new Port(d.copy(candidatePaths = selectedpaths), definition,
                  acknowledgement, _projection_mode = true) else this
                documentrevision = GoalPhaseRepairPlanningContinuation.retainedDocumentRevision(cursor.controller.plan,
                  value.controller.plan, cursor.documents, value.documents, value.record.revision.value)
                result <- nextport._next_cursor_c(superseded.copy(from = value.record, controller = value.controller,
                  adoptedDocumentRevisions = cursor.adoptedDocumentRevisions ++ documentrevision,
                  adoptedRepair = Option.when(value.controller.stage == O.Stage.Repair)(value.controller),
                  projectedpaths = projected.orElse(cursor.projectedpaths),
                  documents = value.documents, documentpolicy = policy, candidate = None, validation = None,
                  decisioncontext = value.decisionContext, recordingCandidate = None,
                  dependencySourceDirection = value.dependencySourceDirection.filterNot(value => GoalPhaseDependencySourceRevision.isSuccessor(value.target)).orElse(cursor.dependencySourceDirection),
                  consumptionDirection = value.dependencySourceDirection.filter(value => GoalPhaseDependencySourceRevision.isSuccessor(value.target)).orElse(cursor.consumptionDirection)))
              } yield result
              case None => if (soughthuman.contains(H.identity(decision))) Consequence.success[Located](Human(decision, cursor.findings, cursor))
              else port.retainedC(decision, core).flatMap {
                case None => Consequence.success[Located](Human(decision, cursor.findings, cursor))
                case Some((state, next, answer, input)) => for {
                  window <- if (answer.result.value.choice == "ContinueRepairs")
                    cursor.dependencySourceDirection.fold(Consequence.success(Option.empty[GoalPhaseRepairProgress.WindowContinuation]))(
                      direction => GoalPhaseRepairProgress.retainedWindowC(direction, cursor.controller, state,
                        cursor.from, next, answer.resultReference.identity, cursor.repairWindow))
                    else Consequence.success(cursor.repairWindow)
                  deferred <- if (answer.result.value.choice == "Defer" && cursor.controller.releaseRepairActive &&
                      cursor.controller.decisionSource.contains(O.Stage.Repair) && decision.sourceHistoryRecovery.isEmpty &&
                      decision.result.result.value.dependencyProposal.isEmpty)
                    K.deferredC(decision, next, answer).map(Some(_)) else Consequence.success(Option.empty[K.Deferred])
                  documents <- if (answer.result.value.choice == "AdoptPlanRevision")
                    input.planRevision.map(value => Consequence.success(value.documents))
                      .getOrElse(F.invalid("retained adoption has no saved captured proposal"))
                    else Consequence.success(cursor.documents)
                  _ <- if (answer.result.value.choice == "AdoptPlanRevision")
                    cursor.documentpolicy.fold(Consequence.unit)(_.validateC(state.plan, d.candidatePaths))
                    else Consequence.unit
                  phasedeferral = answer.result.value.choice == "AdoptPlanRevision" &&
                    input.planRevision.exists(_.revisionScope.contains(GoalPhasePlanRevision.phaseAcceptanceDeferralScope))
                  adopteddeferral <- if (!phasedeferral) Consequence.success(cursor.adoptedDeferral)
                    else cursor.lastresult match {
                      // The Human question displays the ledger after the review.
                      // Only the originally issued review knows which issues were already open.
                      case Some((review, submitted)) if (review.copy(issues = cursor.issues): S.Request) == (input.work: S.Request) &&
                          (submitted.resultReference: org.goldenport.cncf.workflow.ContextReference) == (input.requestingResult: org.goldenport.cncf.workflow.ContextReference) && (submitted.result.value: S.Result) == (input.result: S.Result) =>
                        GoalPhaseFixIssues.adoptedDeferralC(review, submitted.result.value, submitted.resultReference,
                          cursor.controller, state, cursor.issues).map(cursor.adoptedDeferral :+ _)
                      case _ => F.invalid("Phase issue deferral has no exact original review and Human decision source")
                    }
                  answercontext = S.DecisionContext(decision.result.result.value, answer.result.value.choice,
                    answer.result.value.rationale, Some(answer.resultReference),
                    deliveryRoute = input.dependencyDelivery.flatMap(_.route(answer.result.value.choice)))
                  lineage <- if (DependencyDevelopmentDelivery.humanScopeApproval(answer.result.value.choice)) for {
                    proposal <- decision.result.result.value.dependencyProposal.map(Consequence.success)
                      .getOrElse(F.invalid("dependency scope approval has no proposal"))
                    lineage <- {
                    val step = cursor.controller.plan.steps.lift(cursor.controller.cursor).map(_.identity)
                      .getOrElse("phase:" + cursor.controller.plan.phase)
                    val approval = GoalPhaseDependencyValidation.Approval(step,
                      proposal, answer.resultReference)
                    AL.appendC(cursor.dependencyLineage, AL.Key(next.identity.value,
                      ContextReference(cursor.controller.plan.identity, cursor.controller.plan.revision), step,
                      answer.continuationId.value, next.revision.value), approval, answercontext, input.work.decisionContext)
                    }
                  } yield lineage else Consequence.success(cursor.dependencyLineage)
                  choice = answer.result.value.choice
                  approval = Option.when(input.developmentReconstruction.nonEmpty || input.planRevision.nonEmpty ||
                    input.result.dependencyProposal.nonEmpty ||
                    Set("AdoptPlanRevision", "RejectPlanRevision", "RejectDependencyScope")(choice) ||
                    DependencyDevelopmentDelivery.humanScopeApproval(choice))(
                    Comparison.Approval(answer.continuationId.value, pending.revision.value.toString,
                      Some(next.revision.value.toString), input.developmentOccurredAt))
                  documentrevision = Option.when(choice == "AdoptPlanRevision")(
                    GoalPhaseRepairPlanningContinuation.retainedDocumentRevision(cursor.controller.plan, state.plan,
                      cursor.documents, documents, next.revision.value)).flatten
                  planning = Option.when(choice == "Defer" && input.planRevision.nonEmpty &&
                    input.result.dependencyProposal.isEmpty && input.sourceHistoryRecovery.isEmpty &&
                    input.developmentReconstruction.isEmpty)(input)
                  alternative <- if (choice != H.authorizeSelectedRepairChoice)
                    Consequence.success(cursor.reservedAlternative)
                  else for {
                    offer <- input.selectedRepairOffer.filter(decision.selectedRepairOffer.contains).map(Consequence.success)
                      .getOrElse(F.invalid("selected repair answer has no exact retained offer"))
                    original <- cursor.controller.pendingRepair.map(Consequence.success)
                      .getOrElse(F.invalid("selected repair answer lost its original repair"))
                    selected <- H.selectedDirective(offer.attempt, original).map(Consequence.success)
                      .getOrElse(F.invalid("selected repair answer lost its proposal"))
                    validation <- cursor.validation.map(Consequence.success)
                      .getOrElse(F.invalid("selected repair answer lost its original checks"))
                    issues <- cursor.issues.map(Consequence.success)
                      .getOrElse(F.invalid("selected repair answer lost its original findings"))
                    open = issues.issues.filter(i => i.repository == state.plan.repository && i.step == offer.step &&
                      GoalPhaseFixIssues.unresolved(i)).map(_.identity)
                    baseline = offer.attempt.intent.binding.findings
                    _ <- if (state.stage == O.Stage.Repair && state.repairDirective.contains(selected) &&
                      state.generation == offer.generation + 1 && state.repairs == offer.progress.automaticCount + 1 &&
                      state.ordinaryRepairs == offer.progress.ordinaryCount + 1 && baseline == open &&
                      answer.resultReference.identity.nonEmpty) Consequence.unit
                      else F.invalid("selected repair admission differs from its owner answer or counts")
                  } yield Some(ReservedAlternative(offer.attempt, original, selected, state.generation,
                    state.repairs, state.ordinaryRepairs, offer.step, validation.payload.selected, baseline, open))
                  resumed = cursor.copy(from = next, controller = state, documents = documents, deferredHuman = deferred,
                    reservedAlternative = alternative,
                    advisoryOrigin = if (choice == "ContinueRepairs") None else cursor.advisoryOrigin,
                    advisoryOriginBlockedStep = if (choice == "ContinueRepairs") None else cursor.advisoryOriginBlockedStep,
                    reopenedPlanning = planning,
                    adoptedDocumentRevisions = cursor.adoptedDocumentRevisions ++ documentrevision,
                    operations = cursor.operations.copy(approvals = cursor.operations.approvals ++ approval),
                    metricRequests = cursor.metricRequests :+ Comparison.NativeWork(input.work.stepIdentity,
                      "HumanDecision", None, Some(answer.continuationId.value), Some("completed"),
                      Some(Metrics.RouteFact(next.identity.value, answer.continuationId.value, "decision",
                        next.revision.value, answer.resultReference.identity, "HumanDecision", "human",
                        "selected", choice, input.work.stepIdentity)), semantic = false),
                    adoptedDeferral = adopteddeferral,
                    stepEvidenceDeferrals = if (choice == H.deferStepEvidenceChoice)
                      cursor.stepEvidenceDeferrals :+ ((answer.resultReference, answer.result.value.rationale, decision.stepEvidenceGaps))
                      else cursor.stepEvidenceDeferrals,
                    repairWindow = window,
                    developmentReconstructionAnswer = if (input.developmentReconstruction.nonEmpty)
                      Some(answer.result.value.choice -> answer.resultReference) else cursor.developmentReconstructionAnswer,
                    dependencyLineage = lineage, dependencyApprovals = lineage.approvals,
                    dependencyDecisions = lineage.decisions,
                    inspectionSource = if (input.sourceHistoryRecovery.nonEmpty) None else cursor.inspectionSource,
                    sourceHistoryRecovery = None,
                    sourceHistoryContinuation = input.sourceHistoryRecovery.orElse(cursor.sourceHistoryContinuation),
                    sourceHistoryRecoveryConsumed = cursor.sourceHistoryRecoveryConsumed || input.sourceHistoryRecovery.nonEmpty,
                    consumedhistorysubjects = cursor.consumedhistorysubjects ++ input.sourceHistoryRecovery.map(target =>
                      ContextReference(target.sessionId, target.sourceRevision)),
                    candidate = if (answer.result.value.choice == "AdoptPlanRevision" && !phasedeferral) None else cursor.candidate,
                    validation = if (choice == "AdoptPlanRevision" && !phasedeferral) None else cursor.validation.map(
                      GoalPhaseQualification.retainPhaseReview(d, cursor.controller, state, _, next, choice, phasedeferral)),
                    decisioncontext = if (cursor.controller.documentDecision || input.sourceHistoryRecovery.nonEmpty) cursor.decisioncontext
                      else Some(answercontext))
                  following <- GoalPhaseNativeHistory.nextC(source.current, next)
                  reopenedidentity = H.identity(decision.copy(from = next)).value
                  reopened = planning.nonEmpty && following.exists(entry =>
                    entry.revision == next.revision.next &&
                    entry.causation.value == reopenedidentity + ":issued" &&
                    entry.suspension.exists(boundary => boundary.continuationIdentity.value == reopenedidentity &&
                      boundary.expectedRevision == entry.revision))
                  result <- if (H.continues(answer.result.value.choice) ||
                      reopened ||
                      (deferred.nonEmpty && following.exists(entry => (entry.causation.value: String) == (K.causation: String))))
                    _next_cursor_c(resumed)
                  else Consequence.success[Located](Paused(resumed, if (answer.result.value.choice == "Defer")
                    "Human deferred this decision. No automatic question, work, command or closure follows." +
                      planning.fold("")(_ => " Set resumeDeferredPlanning to " + next.revision.value +
                        " to reopen the saved Plan question explicitly.")
                    else "Human cancelled this decision path. Repository state and history remain; the Phase is not completed."))
                } yield result
              }
            }
          } yield result else for {
            issuecursor <- if (cursor.controller.policyRepairPending) cursor.controller.dispatchPolicyRepairC
              .map(state => cursor.copy(controller = state)) else Consequence.success(cursor)
            prepared <- _retained_work_c(source, issuecursor, pending, core)
            identity = ContinuationIdentity(boundary.continuationIdentity.value)
            following <- GoalPhaseNativeHistory.nextC(source.current, pending)
            structural = following.exists(_.causation.value == Replan.cause + identity.value)
            consumed = following.exists(_.causation.value == GoalPhaseConsumedReviewRecovery.cause + identity.value)
            evidence = following.exists(_.causation.value == GoalPhaseReviewEvidenceRecovery.cause + identity.value)
            canonical <- if (structural || consumed || evidence) Consequence.success(None) else for {
              adapter <- source.storage.bindWorkOrderSupersessionC(F.completionOperation, S.inputCodec, CanonicalSource.codec)
              selected <- adapter.loadRetainedC(identity, source.current.identity)(using core.executionContext)
            } yield selected
            result <- if (evidence) for {
              original <- _review_evidence_source_c(prepared)
              _ <- _unused_review_evidence_c(prepared.usedReviewFollowups)
              saved <- GoalPhaseReviewEvidenceRecovery.retainedC(original, core)
              step <- prepared.input.stepIdentity.map(Consequence.success)
                .getOrElse(F.invalid("Review evidence supersession has no Step"))
              _ <- if (cursor.candidate.exists(_.payload.candidate.contains(saved.request.candidate))) Consequence.unit
                else F.invalid("Review evidence supersession lost its retained candidate")
              result <- _next_cursor_c(cursor.copy(from = saved.record, controller = saved.state,
                nativeReview = None, nativeProgramRepair = None, programRepairSource = None,
                reissuedUnknownReview = None, dailyReviewRetry = None, consumedProviderReview = None,
                reviewFollowupActions = cursor.reviewFollowupActions + ((step, saved.request.candidate, "evidence-materials")),
                reviewEvidence = Some(step -> saved.request)))
            } yield result
            else if (consumed) for {
              original <- _consumed_review_source(prepared).map(Consequence.success)
                .getOrElse(F.invalid("Consumed review action has no original native review"))
              _ <- if (cursor.consumedProviderReview.isEmpty) Consequence.unit
                else F.invalid("The candidate already has an independent replacement for its consumed review action")
              retained <- GoalPhaseConsumedReviewRecovery.retainedC(original, core)
              (next, replacement) = retained
              result <- _next_cursor_c(cursor.copy(from = next, nativeReview = None,
                consumedProviderReview = Some(replacement),
                reissuedUnknownReview = None, dailyReviewRetry = None))
            } yield result
            else if (structural) for {
              selected <- Replan.retainedC(Replan.Source(source, pending, prepared.controller, prepared.work, prepared.input), core)
              documents = selected.payload.target.captured.documents
              policy <- P.retainedPolicyC(cursor.documentpolicy.filter(_ => documents.nonEmpty),
                selected.controller.plan, d.candidatePaths)
              result <- _next_cursor_c(cursor.copy(from = selected.record, controller = selected.controller,
                documents = documents, documentpolicy = policy,
                progress = cursor.progress.filter(_ => documents.nonEmpty),
                completedCandidates = cursor.completedCandidates.take(selected.controller.cursor),
                phaseStrategy = None, stepStrategy = None, candidate = None, validation = None,
                lastresult = None, decisioncontext = None))
            } yield result
            else if (canonical.nonEmpty) for {
              selectedCanonical <- canonical.map(Consequence.success)
                .getOrElse(F.invalid("canonical pending receipt is absent"))
              old <- selectedCanonical.receipt.payload.direction.target.canonicalOrigin.flatMap(_.pending)
                .map(Consequence.success).getOrElse(F.invalid("canonical pending receipt lost its original native request"))
              selected <- _canonical_pending_source_c(source, issuecursor, prepared, core, Some(old))
              retained <- CanonicalSource.retainedC(selected, d, core)
                .flatMap(_.map(Consequence.success).getOrElse(F.invalid("canonical pending succession receipt is absent")))
              result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.state,
                dependencySourceDirection = Some(retained.direction), consumptionDirection = None,
                dependencyAdmission = None, candidate = None, validation = None))
            } yield result
            else if (soughtwork.contains(identity)) Consequence.success[Located](Work(prepared))
              else for {
                native <- _native_c(source.storage)
                retained <- native.loadRetainedC(identity)(using core.executionContext)
                result <- retained match {
                  case None => Consequence.success[Located](Work(prepared))
                  case Some(value) => for {
                    _ <- if ((value.completion.instanceRevision: InstanceRevision) == (pending.revision.next: InstanceRevision)) Consequence.unit
                      else F.invalid("retained semantic completion crosses its actual native boundary")
                    _ <- _retained_native_result_c(prepared, value.completion.result, core)
                    _ <- if (ClaudeCode.ReviewStore.ownsReference(value.completion.result.resultReference))
                      _retained_claude_result_c(prepared, value.completion.result, core)
                    else _claude_external_admission_c(prepared, core)
                    _ <- if (_owned_program_repair(prepared).nonEmpty) _bound_program_repair_c(prepared, value.completion.result).map(_ => ())
                      else if (programRepairSelected(prepared.work)) F.invalid("Provider repair has no retained File result") else Consequence.unit
                    // Only this real native-result branch can create provisional legacy authority.
                    // It reaches the next cursor only after contiguous completion verification below.
                    authenticated = value.completion.result.result.value.dependencyAdmission.filter(_.acceptedPrefix.isEmpty)
                      .filter(_ => !_is_review(prepared.input) && prepared.input.kind != "TriageStep").fold(prepared.dependencyChain) { admission =>
                        new DependencyChain(prepared.dependencyChain.accepted, prepared.dependencyChain._legacy :+
                          LegacyAdmission(prepared.input.instanceIdentity,
                            ContextReference(prepared.input.selectedPlan.identity, prepared.input.selectedPlan.revision),
                            prepared.input.stepIdentity.getOrElse(""), prepared.input.generation, prepared.input.originalBase,
                            pending.revision.next.value, admission), prepared.dependencyChain.acceptedSources,
                          prepared.dependencyChain.activePhaseCapture, prepared.dependencyChain.activePhaseSource,
                          prepared.dependencyChain.historicalPhase, prepared.dependencyChain.developmentSelections)
                      }
                    transition <- _completed_transition_c(prepared.copy(dependencyChain = authenticated), value.completion.result)
                    state = transition.state
                    findings = transition.findings
                    issues = transition.issues
                    priorreviews <- GoalPhaseNativeReview.retainPriorC(cursor.priorReviews, _semantic_admission_request(prepared),
                      value.completion.result, prepared.sourcehistoryfailedrepair.map(_ -> prepared.controller))
                    next <- GoalPhaseNativeHistory.completionC(source.current, pending,
                      value.completion.result.resultReference, state.stage.toString)
                    promote = prepared.input.kind == "ReviewPhase" &&
                      value.completion.result.result.value.outcome == "repair" && state.stage == O.Stage.Repair &&
                      authenticated.activePhaseCapture.nonEmpty
                    chain <- if (!promote) Consequence.success(authenticated) else for {
                      original <- authenticated.activePhaseSource.map(Consequence.success)
                        .getOrElse(F.invalid("Phase repair lost its active dependency source"))
                      validation <- prepared.validation.map(Consequence.success)
                        .getOrElse(F.invalid("Phase repair lost its passed native validation"))
                      capture <- authenticated.activePhaseCapture.map(Consequence.success)
                        .getOrElse(F.invalid("Phase repair lost its active dependency capture"))
                      _ <- authenticated.captureC(capture)
                      _ <- if (validation.payload.dependency.contains(capture) &&
                          validation.payload.outcome.contains("passed") &&
                          GoalPhaseNativeValidation.successful(validation.payload.receipts, validation.payload.selected) &&
                          prepared.candidate.exists(c => c.record.revision.value.toString == original.primaryRecordRevision &&
                            c.payload.sourceRevision == original.primarySourceRevision && c.payload.candidate.contains(original.primary)) &&
                          validation.payload.candidate == original.primary && validation.record.revision.value < pending.revision.value &&
                          authenticated.historicalPhase.isEmpty) Consequence.unit
                        else F.invalid("historical dependency requires its actual passed validation and independent review repair completion")
                      proof = HistoricalPhaseDependency(original, validation, prepared.input,
                        value.completion.result, next, state.generation)
                    } yield new DependencyChain(authenticated.accepted, authenticated._legacy, authenticated.acceptedSources,
                      None, None, authenticated.historicalPhase :+ proof, authenticated.developmentSelections)
                    providerStop = Set("declined", "blocked")(value.completion.result.result.value.outcome)
                    keepterminal = prepared.input.kind == "ReviewStep" && state.stage == O.Stage.Repair &&
                      cursor.candidate.exists(candidate => cursor.validation.exists(validation =>
                        ScalaLintRepair.terminalPath(prepared.input, value.completion.result.result.value, candidate, validation).nonEmpty))
                    // Retain the reviewed pair only as repair source evidence. The repair
                    // completion still clears it before a new candidate and validation.
                    keepreviewsource = prepared.input.kind == "ReviewStep" &&
                      value.completion.result.result.value.outcome == "repair" && state.stage == O.Stage.Repair &&
                      prepared.input.selectedPlan == cursor.controller.plan &&
                      state.plan == cursor.controller.plan && state.cursor == cursor.controller.cursor &&
                      cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(step =>
                        prepared.input.stepIdentity.contains(step.identity) &&
                        cursor.candidate.exists(candidate => cursor.validation.exists { validation =>
                          val identity: InstanceIdentity = pending.identity
                          candidate.payload.step == step.identity && validation.payload.step == step.identity &&
                          identity.equals(candidate.record.identity) && identity.equals(validation.record.identity) &&
                          candidate.record.revision.value < validation.record.revision.value &&
                          validation.record.revision.value < pending.revision.value &&
                          prepared.input.candidate == candidate.payload.candidate &&
                          candidate.payload.candidate.contains(validation.payload.candidate) &&
                          prepared.input.checksReceipt.contains(_provider_validation_reference(validation)) &&
                          validation.payload.outcome.contains("passed") &&
                          GoalPhaseNativeValidation.successful(validation.payload.receipts, validation.payload.selected) &&
                          {
                            val checks = validation.payload.receipts.filter(r =>
                              validation.payload.selected.exists(c => c.identity == r.identity && c.dependency.isEmpty))
                            GoalPhaseNativeReview.restoreChecksC(prepared.input, checks).toOption.flatMap(_.review).exists { context =>
                              val paths: Vector[String] = GoalPhaseNativeCandidate.workPaths(candidate.payload)
                              paths.equals(context.changedPaths) &&
                              GoalPhaseNativeCandidate.workDiff(candidate.payload).contains(context.diff) &&
                              context.checks == checks
                            }
                          }
                        }))
                    clear = !keepterminal && !keepreviewsource && !providerStop && (state.stage == O.Stage.InspectCandidate || state.stage == O.Stage.Repair ||
                      (prepared.input.kind == "RepairStep" && state.stage == O.Stage.PhaseInspection))
                    _ <- if (prepared.input.kind == "ReviewStep" && prepared.input.stepIdentity.isEmpty)
                      F.invalid("issued Step review has no Step identity") else Consequence.unit
                    findingReviewResource = if (prepared.input.kind == "ReviewStep") {
                      (for {
                        mode <- NativeWorkflowIssuedWorkContext.goalModeC(prepared.input.kind)
                        context <- NativeWorkflowIssuedWorkContext.fromIssuedC(prepared.work, mode, S.inputCodec)
                        retained <- WorkflowRetainedWork.confirmedC(context, core)
                      } yield retained.resource).toOption
                    } else cursor.findingReviewResource
                    result <- _next_cursor_c(cursor.copy(from = next, controller = state,
                      findingReviewResource = findingReviewResource,
                      advisoryRepairs = (cursor.advisoryRepairs ++ Option.when(prepared.input.kind == "RepairStep" &&
                        value.completion.result.result.value.outcome == "completed")(
                          AdvisoryRepair(prepared.input, value.completion.result.result.value,
                            value.completion.result.resultReference.identity))).takeRight(32),
                      documents = prepared.input.documents,
                      dependencyWorks = cursor.dependencyWorks ++ prepared.input.stepIdentity.toVector.map(step =>
                        ManagedDevelopmentRuntime.CompletedDependencyWork(step, prepared.input.kind,
                          value.completion.result.result.value.outcome,
                          ContextReference(value.completion.result.continuationId.value, value.completion.result.expectedRevision.value.toString))),
                      operations = _semantic_operations(cursor.operations, prepared, next, value.completion.result.result.value.outcome),
                      metricProfiles = ((cursor.metricProfiles ++ prepared.input.operatingProfile): Vector[GoalPhaseOperatingProfiles.Capture]).distinct,
                      metricRequests = cursor.metricRequests :+ GoalPhaseWorkComparison.NativeWork(
                        prepared.input.stepIdentity, prepared.input.kind, prepared.input.operatingProfile,
                        Some(value.completion.result.continuationId.value), Some(value.completion.result.result.value.outcome),
                        value.completion.result.result.value.callerRouteObservation,
                        ManagedDevelopmentBoundedWork.retainedMetricEffects(d, prepared.input,
                          ContextReference(value.completion.result.continuationId.value, value.completion.result.expectedRevision.value),
                          source.participantIdentity, value.completion.result.evidence.references, core)),
                      candidate = if (clear) None else cursor.candidate,
                      validation = if (clear) None else cursor.validation,
                      sourcehistoryfailedrepair = if (prepared.input.kind == "RepairStep" &&
                        value.completion.result.result.value.outcome == "completed") None else cursor.sourcehistoryfailedrepair,
                      initialPhaseRepair = if (prepared.input.kind == "ReviewPhase") None else cursor.initialPhaseRepair,
                      phaseInventory = if (!providerStop && prepared.input.kind == "RepairStep" && state.stage != O.Stage.Decision) None else cursor.phaseInventory,
                      lastresult = Some(prepared.input -> value.completion.result),
                      strategicAttempt = None,
                      decisioncontext = if (providerStop) cursor.decisioncontext else None,
                      validationRepair = if (!providerStop && prepared.input.kind == "ImplementStep") None else cursor.validationRepair,
                      issues = issues, findings = findings, priorReviews = priorreviews,
                      advisoryReviewWindow = if (prepared.input.kind == "ReviewStep" &&
                          value.completion.result.result.value.outcome == "repair") {
                        val current = priorreviews.find(_.resultIdentity == value.completion.result.resultReference.identity)
                        current.fold(cursor.advisoryReviewWindow) { prior =>
                          (cursor.advisoryReviewWindow.filter(p => p.step == prior.step &&
                            p.resultIdentity != prior.resultIdentity) :+ prior)
                            .takeRight(GoalPhaseRuntimeRepairControl.window)
                        }
                      } else cursor.advisoryReviewWindow,
                      reviewFollowupActions = cursor.reviewFollowupActions ++ (for {
                        action <- Option.when(prepared.input.kind == "ReviewStep")(
                          value.completion.result.result.value.reviewFollowup.filter(_.actionable)).flatten
                        step <- prepared.input.stepIdentity
                        candidate <- prepared.input.candidate
                      } yield (step, candidate, action.kind)),
                      nativeReview = None,
                      reissuedUnknownReview = None, dailyReviewRetry = None, nativeProgramRepair = None,
                      consumedProviderReview = None,
                      compileRepairOrigin = Option.when(prepared.input.kind == "RepairStep" &&
                        value.completion.result.result.value.outcome == "completed" && state.stage == O.Stage.InspectCandidate)(
                          DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)).flatten
                        .flatMap { case (step, candidate, validation) =>
                          _compile_repair_origin(step.identity, candidate, validation, _repair_route(_owned_program_repair(prepared)))
                        },
                      programRepairSource = if (prepared.input.kind == "ReviewStep" && state.stage == O.Stage.Repair)
                        prepared.candidate.zip(cursor.validation) else None,
                      diagnoses = IncrementalSbtDiagnosisRepair.append(cursor.diagnoses, prepared.input,
                        value.completion.result.result.value, value.completion.result.resultReference),
                      dependencyChain = chain,
                      completedDependencies = if (promote) cursor.completedDependencies ++ prepared.validation.map(_.payload)
                        else cursor.completedDependencies,
                      releaseDependency = if (promote) None else cursor.releaseDependency,
                      dependencyAdmission = value.completion.result.result.value.dependencyAdmission.orElse(cursor.dependencyAdmission),
                      issuedStepReviews = if (prepared.input.kind == "ReviewStep")
                        prepared.input.stepIdentity.fold(cursor.issuedStepReviews)(identity =>
                          cursor.issuedStepReviews + (identity -> prepared.input.generation))
                      else cursor.issuedStepReviews))
                  } yield result
                }
              } yield result
          } yield result
        } yield result
        case None => Consequence.success[Located](Frontier(cursor))
        case Some(entry) => _native_next_c(source, cursor, entry, soughtwork, soughthuman, soughtrecording, core, historyonly)
      }
    } yield located

    private def _native_next_c(source: F.Session, cursor: Cursor, entry: HistoryEntry,
      soughtwork: Option[ContinuationIdentity], soughthuman: Option[ContinuationIdentity],
      soughtrecording: Option[ContinuationIdentity],
      core: ActionCall.Core, historyonly: Boolean): Consequence[WalkStep] = cursor.controller.stage match {
      case O.Stage.Decision if entry.causation.value.startsWith(GoalPhaseRemainingPlanAdoption.heldPhaseDeferralCause) => for {
        original <- _held_phase_deferral_source_c(source, cursor)
        selected <- GoalPhaseRemainingPlanAdoption.retainedHeldC(original, core)
        review <- cursor.lastresult.map(Consequence.success)
          .getOrElse(F.invalid("held Phase deferral has no original independent review"))
        deferral <- GoalPhaseFixIssues.adoptedDeferralC(review._1, review._2.result.value, review._2.resultReference,
          cursor.controller, selected.controller, cursor.issues)
        next <- _next_cursor_c(cursor.copy(from = selected.record, controller = selected.controller,
          adoptedDeferral = cursor.adoptedDeferral :+ deferral, decisioncontext = None))
      } yield next
      case O.Stage.Implementation | O.Stage.Repair | O.Stage.InspectCandidate if entry.causation.value.startsWith(CanonicalSource.causation) => for {
        selected <- _canonical_native_source_c(source, cursor, cursor.from, cursor.controller, None, core)
        retained <- CanonicalSource.retainedC(selected, d, core)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("canonical source transition has no retained native Direction")))
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.state,
          dependencySourceDirection = Some(retained.direction), consumptionDirection = None,
          dependencyAdmission = None, candidate = None, validation = None))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(PublishedDependency.sourceCausationPrefix) => for {
        selected <- _unknown_prerequisite_source_c(source, cursor)
        host <- _host_publication_source_c(source, cursor)
        retained <- W.retainedSourceC(selected.copy(hostSource = Some(host)), d, core, published = true)
        controller <- cursor.controller.adoptPrerequisiteSourceRevisionC(retained.direction.direction.directive)
        next = cursor.copy(from = retained.record, controller = controller, prerequisiteWaitSource = Some(retained),
          candidate = retained.saved.filter(_ => retained.complete).orElse(cursor.candidate),
          dependencySourceDirection = Some(retained.direction.direction), dependencyAdmission = None, validation = None)
        result <- if (retained.unknown) _paused_c(source, next, "Published dependency source capture has an incomplete or UNKNOWN intent; no replay.")
          else if (!retained.complete) Consequence.success[Located](Frontier(next))
          else _next_cursor_c(next)
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(Alignment.applicabilityCausationPrefix) => for {
        native <- _prerequisite_recovery_source(source, cursor)
        saved <- Alignment.retainedRebindingC(native, cursor.dependencypublicationalignments, d, core)
        result <- _next_cursor_c(cursor.copy(from = saved.record,
          dependencypublicationalignments = cursor.dependencypublicationalignments :+ saved))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(Alignment.causationPrefix) => for {
        _ <- if (!cursor.dependencypublicationalignments.exists(saved => cursor.candidate.exists(Alignment.applicable(saved, _))))
          Consequence.unit else F.invalid("Alignment history duplicates the exact candidate artifact choice")
        native <- _prerequisite_recovery_source(source, cursor)
        saved <- Alignment.retainedC(native, d, core)
        result <- _next_cursor_c(cursor.copy(from = saved.record,
          dependencypublicationalignments = cursor.dependencypublicationalignments :+ saved))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(PublishedDependency.artifactCausationPrefix) => for {
        _ <- if (_published_artifact_needed(cursor)) Consequence.unit else F.invalid("Published artifact history duplicates or crosses source capture")
        native <- _prerequisite_recovery_source(source, cursor)
        saved <- PublishedDependency.retainedArtifactC(native, d, core)
        result <- _next_cursor_c(cursor.copy(from = saved.record, publishedDependencyArtifacts = cursor.publishedDependencyArtifacts :+ saved))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(HostPublication.causationPrefix) => for {
        selected <- _host_publication_source_c(source, cursor)
        retained <- HostPublication.retainedC(selected, d, core)
        result <- _next_cursor_c(cursor.copy(from = retained.record,
          hostPublicationDirections = cursor.hostPublicationDirections :+ retained))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(A.causationPrefix) => for {
        selected <- _primary_repair_source_c(source, cursor)
        retained <- A.retainedC(selected, d, core)
        saved = retained._1
        state = retained._2
        result <- _next_cursor_c(cursor.copy(from = saved.record, controller = state,
          primaryRepair = Some(saved), validation = None, decisioncontext = None,
          recordingCandidate = None, inspectionSource = None))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(A.directionPrefix) => for {
        selected <- _primary_repair_source_c(source, cursor)
        retained <- A.retainedDirectionC(selected, _active_primary_repair(cursor), d, core)
        result <- _next_cursor_c(cursor.copy(from = retained.record,
          primaryPublicationAuthority = cursor.primaryPublicationAuthority :+ retained))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(Z.causationPrefix) => for {
        selected <- _prerequisite_recovery_source(source, cursor)
        repair <- _active_primary_repair(cursor).map(Consequence.success)
          .getOrElse(F.invalid("Current artifact history has no authenticated active primary repair"))
        _ <- if (_current_artifact_needed(cursor)) Consequence.unit
          else F.invalid("Current artifact history duplicates or crosses the selected current candidate")
        retained <- Z.retainedC(selected, repair, d, core)
        result <- _next_cursor_c(cursor.copy(from = retained.record,
          currentArtifactDirections = cursor.currentArtifactDirections :+ retained))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(B.primaryCausationPrefix) => for {
        selected <- _primary_prerequisite_source_c(source, cursor)
        saved <- B.retainedPrimaryC(selected, d, core)
        result <- _next_cursor_c(cursor.copy(from = saved.record,
          primaryPublicationDirections = cursor.primaryPublicationDirections :+ saved))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(W.primarySourceCausationPrefix) => for {
        selected <- _unknown_prerequisite_source_c(source, cursor)
        primary <- _primary_prerequisite_source_c(source, cursor)
        retained <- W.retainedSourceC(selected, d, core, Some(primary))
        controller <- cursor.controller.adoptPrerequisiteSourceRevisionC(retained.direction.direction.directive)
        next = cursor.copy(from = retained.record, controller = controller, prerequisiteWaitSource = Some(retained),
          candidate = retained.saved.filter(_ => retained.complete).orElse(cursor.candidate),
          dependencySourceDirection = Some(retained.direction.direction), dependencyAdmission = None, validation = None)
        result <- if (retained.unknown) _paused_c(source, next, "Primary source capture has an incomplete or UNKNOWN prefix; no stage replay.")
          else if (!retained.complete) Consequence.success[Located](Frontier(next))
          else _next_cursor_c(next)
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(W.causationPrefix) => for {
        selected <- _unknown_prerequisite_source_c(source, cursor)
        direction <- W.retainedDirectionC(selected, d, core)
        result <- _next_cursor_c(cursor.copy(from = direction.record,
          prerequisiteUnknownDirection = Some(direction)))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(W.sourceCausationPrefix) => for {
        selected <- _unknown_prerequisite_source_c(source, cursor)
        retained <- W.retainedSourceC(selected, d, core)
        controller <- cursor.controller.adoptPrerequisiteSourceRevisionC(retained.direction.direction.directive)
        next = cursor.copy(from = retained.record, controller = controller, prerequisiteWaitSource = Some(retained),
          candidate = retained.saved.filter(_ => retained.complete).orElse(cursor.candidate),
          dependencySourceDirection = Some(retained.direction.direction), dependencyAdmission = None, validation = None)
        result <- if (retained.unknown) _paused_c(source, next,
          "Prerequisite source capture has an incomplete or UNKNOWN prefix; no stage replay.")
          else if (!retained.complete) Consequence.success[Located](Frontier(next))
          else _next_cursor_c(next)
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(GoalPhasePrerequisitePublicationRecovery.causationPrefix) => for {
        selected <- _prerequisite_recovery_source(source, cursor)
        retained <- GoalPhasePrerequisitePublicationRecovery.retainedC(selected, d, core)
        result <- if (retained.unknown) _paused_c(source, cursor.copy(from = retained.saved.record,
          prerequisiteRecovery = Some(retained)), "Prerequisite correction intent has no actual result; no stage or publication replay.")
        else if (!retained.complete) Consequence.success[Located](Frontier(cursor.copy(from = retained.saved.record,
          prerequisiteRecovery = Some(retained))))
        else for {
          candidate <- retained.candidate.map(Consequence.success).getOrElse(F.invalid("Corrected native candidate is absent"))
          _ <- cursor.dependencyChain.captureC(candidate.payload.dependency.get)
          result <- _next_cursor_c(cursor.copy(from = retained.saved.record, candidate = Some(candidate),
            dependencyAdmission = candidate.payload.dependencyAdmission, validation = None, prerequisiteRecovery = Some(retained)))
        } yield result
      } yield result
      case O.Stage.PhaseValidation if entry.causation.value.startsWith(GoalPhaseFixCheckDeferral.causationPrefix) => for {
        candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Retained FixCheck deferral has no candidate"))
        saved <- GoalPhaseFixCheckDeferral.retainedC(source, cursor.from, cursor.controller, candidate, core,
          _completed_release_dependency(cursor))
        next <- _next_cursor_c(cursor.copy(from = saved._1, controller = saved._2))
      } yield next
      case O.Stage.PhaseValidation if entry.causation.value.startsWith(R.causationPrefix) => for {
        selected <- _release_dependency_source_c(source, cursor)
        retained <- R.retainedC(selected, core)
        result <- if (retained.unknown) _paused_c(source, cursor.copy(from = retained.saved.record,
          releaseDependency = Some(retained)), "Release dependency effect has an UNKNOWN result; no automatic staging or observation replay.")
        else if (!retained.complete) Consequence.success[Located](Frontier(cursor.copy(from = retained.saved.record,
          releaseDependency = Some(retained))))
        else for {
          capture <- retained.saved.payload.capture.map(Consequence.success).getOrElse(F.invalid("Release capture disappeared"))
          chain = new DependencyChain(cursor.dependencyChain.accepted, cursor.dependencyChain._legacy,
            cursor.dependencyChain.acceptedSources, Some(capture), Some(retained.saved.payload), cursor.dependencyChain.historicalPhase,
            cursor.dependencyChain.developmentSelections)
          _ <- chain.captureC(capture)
          result <- _next_cursor_c(cursor.copy(from = retained.saved.record, dependencyChain = chain,
            releaseDependency = Some(retained)))
        } yield result
      } yield result
      case O.Stage.InspectCandidate | O.Stage.PhaseInspection if cursor.sourceHistoryAutomatic.nonEmpty => for {
        observed <- T.retainedObservationC(source, core, cursor.sourceHistoryAutomatic.get)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Automatic source-history history has no retained reconciliation intent")))
        result <- if (observed.succeeded) _next_cursor_c(cursor.copy(from = observed.record,
          sourceHistoryAutomatic = None, sourceHistoryContinuation = Some(observed.reconciliation.selection.target.recovery),
          sourceHistoryNormalizationContinuation = Some(observed.reconciliation.selection.target)))
        else if (observed.failed && cursor.controller.stage == O.Stage.PhaseInspection)
          _paused_c(source, cursor.copy(from = observed.record),
            observed.reconciliation.diagnostic.getOrElse("Release source-history reconciliation failed.") +
              " The original missing effect remains unknown. No automatic retry, staging or validation follows.")
        else if (observed.failed) for {
          state <- T.failedRepairStateC(cursor.sourceHistoryAutomatic.get, observed, cursor.controller)
          decision <- if (state.stage == O.Stage.Decision) T.retainedFailureDecisionC(source, core, observed)
            else Consequence.success(Option.empty[InstanceRecord])
          next <- _next_cursor_c(cursor.copy(from = decision.getOrElse(observed.record), controller = state,
            sourceHistoryAutomatic = None, sourceHistoryRecovery = None, candidate = None, validation = None,
            sourcehistoryfailedrepair = Some(observed),
            inspectionSource = None, sourceHistoryContinuation = Some(observed.reconciliation.selection.target.recovery),
            sourceHistoryNormalizationContinuation = None))
        } yield next
        else _paused_c(source, cursor.copy(from = observed.record), observed.reconciliation.diagnostic.getOrElse(
          "Automatic reconciliation writer has an unresolved intent; no automatic retry, staging or new Human follows."))
      } yield result
      case O.Stage.InspectCandidate if cursor.sourceHistoryNormalization.nonEmpty => for {
        observed <- GoalPhaseSourceHistoryNormalization.retainedObservationC(source, core, cursor.sourceHistoryNormalization.get)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Normalization history has no retained reconciliation intent")))
        result <- if (observed.succeeded) _next_cursor_c(cursor.copy(from = observed.record,
          sourceHistoryNormalization = None, sourceHistoryContinuation = Some(observed.observation.target.recovery),
          sourceHistoryNormalizationContinuation = Some(observed.observation.target)))
        else for {
          resumed <- GoalPhaseSourceHistoryNormalization.retainedResumeC(source, core, cursor.sourceHistoryNormalization.get, observed)
          next <- resumed match {
            case Some(saved) => _next_cursor_c(cursor.copy(from = saved.record, sourceHistoryNormalization = Some(saved)))
            case None => _paused_c(source, cursor.copy(from = observed.record), observed.observation.diagnostic.getOrElse(
              "Normalization reconciliation has an unresolved writer. Actual terminal lifecycle evidence is required; no automatic retry or new Human follows."))
          }
        } yield next
      } yield result
      case _ if entry.causation.value.startsWith("ordered-repair-policy-adoption:") => for {
        retained <- GoalPhaseRepairPolicyAdoption.retainedC(GoalPhaseRepairPolicyAdoption.Source(
          source, cursor.from, cursor.controller, lastResult = cursor.lastresult), core)
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller))
      } yield result
      case O.Stage.Decision if entry.causation.value.startsWith("ordered-validation-repair-adoption:") &&
          cursor.candidate.nonEmpty && cursor.validation.nonEmpty =>
        _resume_validation_repair_c(source, cursor, core)
      case O.Stage.Decision if entry.causation.value == GoalPhasePolicyDependencyContinuation.causation => for {
        retained <- GoalPhasePolicyDependencyContinuation.retainedC(source, cursor.from, cursor.controller, cursor.lastresult, core)
        lineage <- AL.policyC(cursor.dependencyLineage, retained)
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          decisioncontext = Some(retained.context), dependencyLineage = lineage,
          dependencyApprovals = lineage.approvals, dependencyDecisions = lineage.decisions))
      } yield result
      case O.Stage.Decision if entry.causation.value == I.causation => for {
        selected <- _inventory_source_c(cursor).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("retained inventory receipt has no eligible actual dependency Decision")))
        retained <- I.retainedC(source, core, selected).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("inventory history has no exact retained native receipt")))
        updated <- _inventory_cursor_c(cursor, retained)
        result <- _next_cursor_c(updated)
      } yield result
      case O.Stage.Decision if entry.causation.value == K.causation => for {
        selected <- cursor.deferredHuman match {
          case Some(deferred) => _phase_inventory_human_source_c(source, cursor, deferred.human, Some(deferred))
          case None => K.selectC(source, cursor.from, cursor.controller, cursor.lastresult).flatMap(
            _.map(Consequence.success).getOrElse(F.invalid("Phase inventory history has no actual typed repair proposal")))
        }
        retained <- K.retainedC(selected, d, core).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("Phase inventory history has no exact retained native receipt")))
        result <- _next_cursor_c(_phase_inventory_cursor(cursor, retained))
      } yield result
      case O.Stage.Decision if entry.causation.value == L.causation => for {
        selected <- _current_inventory_source_c(source, cursor).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("current inventory history has no actual typed semantic proposal")))
        retained <- L.retainedC(selected, d, core).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("current inventory history has no exact retained native receipt")))
        result <- _next_cursor_c(_current_inventory_cursor(cursor, retained))
      } yield result
      case O.Stage.Decision if entry.causation.value == J.causation => for {
        selected <- _initial_phase_repair_source_c(cursor).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("retained initial Phase check repair has no eligible actual failed Decision")))
        retained <- J.retainedC(source, core, selected).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("initial Phase check repair history has no exact retained admission")))
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          initialPhaseRepair = Some(retained)))
      } yield result
      case O.Stage.Decision if Set(U.causation, U.budgetCausation)(entry.causation.value) => for {
        selected <- _step_test_report_source_c(cursor).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("retained Step test report repair has no exact eligible native Decision")))
        retained <- U.retainedC(source, core, selected).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("Step test report repair history has no exact retained receipt")))
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          stepTestReportRepair = Some(retained)))
      } yield result
      case O.Stage.Repair | O.Stage.Decision if entry.causation.value.startsWith(GoalPhaseNativeValidation.fixCheckResumeCause) => for {
        original <- _fix_check_resumption(cursor).map(Consequence.success)
          .getOrElse(F.invalid("Retained Step FixCheck resumption has no exact completed failure or ended repair"))
        record <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        issues <- _fix_check_issues_c(cursor, original._2)
        (candidate, failed) = original
        saved <- GoalPhaseNativeValidation.resumeSuppressedFixCheckC(source, d, core, candidate,
          cursor.controller, cursor.from, failed, Some(record))
        result <- _next_cursor_c(cursor.copy(from = record, controller = saved.controller,
          candidate = Some(saved.candidate), validation = Some(saved.validation), issues = Some(issues), decisioncontext = None))
      } yield result
      case O.Stage.Repair | O.Stage.Decision if entry.causation.value.startsWith(GoalPhaseToolchainValidationRecovery.causePrefix) =>
        _retained_toolchain_retry_c(source, cursor, core)
      case O.Stage.Decision if entry.causation.value.startsWith(GoalPhaseReviewTestReselection.causePrefix) => for {
        next <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        saved <- _continue_review_test_reselection_c(source, cursor, core, None, Some(next))
        result <- _next_cursor_c(cursor.copy(from = saved.validation.record, controller = saved.controller,
          validation = Some(saved.validation), decisioncontext = None))
      } yield result
      case O.Stage.Decision if entry.causation.value.startsWith(GoalPhaseNativeValidation.admissionReassessmentCause) ||
          entry.causation.value.startsWith(GoalPhaseNativeValidation.admissionRerunCause) => for {
        next <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        retained <- _continue_admission_reassessment_c(source, cursor, core, Some(next),
          structuredRerun = entry.causation.value.startsWith(GoalPhaseNativeValidation.admissionRerunCause))
        (saved, state) = retained
        result <- _next_cursor_c(cursor.copy(from = saved.record, controller = state, validation = Some(saved),
          decisioncontext = None))
      } yield result
      case O.Stage.PhaseClosing if entry.causation.value.startsWith("ordered-completion-policy-adoption:") => for {
        retained <- GoalPhaseCompletionPolicyAdoption.retainedC(GoalPhaseCompletionPolicyAdoption.Source(
          source, cursor.from, cursor.controller, cursor.legacyClosure), core)
        result <- _next_cursor_c(cursor.copy(from = retained.record, completionDirection = Some(retained.direction)))
      } yield result
      case O.Stage.Decision if entry.causation.value.startsWith("ordered-failed-phase-repair-adoption:") &&
          cursor.candidate.nonEmpty && cursor.validation.nonEmpty => for {
        // The repair owner dispatches by the actual typed terminal source and
        // checks its v1/v2 Direction against this historical Decision prefix.
        retained <- GoalPhaseFailedPhaseRepairAdoption.retainedC(GoalPhaseFailedPhaseRepairAdoption.Source(
          source, cursor.from, cursor.controller, cursor.candidate.get, cursor.validation.get, cursor.documents.nonEmpty,
          Some(cursor.dependencyChain)), d, core)
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          candidate = None, validation = None, decisioncontext = None, recordingCandidate = None,
          emptySupplementalRepair = retained.emptySupplemental,
          inspectionSource = None, sourceHistoryRecovery = None, sourceHistoryContinuation = None,
          sourceHistoryRecoveryConsumed = false, candidateObservation = None, candidateObservationContinuation = None,
          wholePhaseCandidateRecovery = None, lastresult = None))
      } yield result
      case O.Stage.Decision if entry.causation.value.startsWith("ordered-terminated-timeout-validation-recovery:") &&
          cursor.candidate.nonEmpty && cursor.validation.nonEmpty => for {
        retained <- GoalPhaseTerminatedTimeoutValidationRecovery.retainedC(source, d, core, cursor.from,
          cursor.controller, cursor.candidate.get, cursor.validation.get, cursor.documents.nonEmpty, Some(cursor.dependencyChain))
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          validation = None, decisioncontext = None, recordingCandidate = None))
      } yield result
      case O.Stage.Decision if entry.causation.value.startsWith("ordered-known-failed-phase-validation-recovery:") &&
          cursor.candidate.nonEmpty && cursor.validation.nonEmpty => for {
        retained <- GoalPhaseKnownFailedValidationRecovery.retainedC(source, d, core, cursor.from,
          cursor.controller, cursor.candidate.get, cursor.validation.get, Some(cursor.dependencyChain))
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          validation = None, decisioncontext = None, recordingCandidate = None))
      } yield result
      case O.Stage.InspectCandidate | O.Stage.PhaseInspection => for {
        retained <- GoalPhaseNativeCandidate.retainedOptionC(source, d, core, cursor.from, cursor.controller,
          cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, retainedOnly = historyonly,
          primaryRepair = _active_primary_repair(cursor), repairWindow = cursor.repairWindow)
        result <- retained match {
          case None if GoalPhaseNativeScalaCleanup.stoppedInside(cursor.from, source.current) =>
            _paused_c(source, cursor.copy(inspectionSource = Some(cursor.from)),
              "The candidate inspection retained Scala cleanup effects without a finished candidate. Its effects are not replayed.")
          case None if cursor.wholePhaseCandidateRecovery.nonEmpty => _paused_c(source, cursor,
            "The authorized whole-Phase observation has an unresolved intent. Original and fresh outcomes remain UNKNOWN; no automatic retry or further authorization is granted.")
          case None if cursor.controller.stage == O.Stage.PhaseInspection => for {
            recovery <- GoalPhaseWholePhaseCandidateRecovery.retainedC(source, d, core, cursor.from, cursor.controller,
              cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates)
            next <- recovery match {
              case Some(value) => _next_cursor_c(cursor.copy(from = value.record, inspectionSource = None,
                wholePhaseCandidateRecovery = Some(value.target)))
              case None if cursor.sourceHistoryNormalizationContinuation.nonEmpty =>
                _paused_c(source, cursor.copy(inspectionSource = Some(cursor.from)),
                  "Release candidate preparation stopped after reconciliation. The retained prefix and any unconfirmed effects are preserved without replay.")
              case None if GoalPhaseSourceHistoryRecovery.releaseInspection(cursor.controller) => for {
                automatic <- T.retainedC(source, d, core, cursor.from, cursor.controller,
                  cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates)
                selected <- automatic match {
                  case Some(saved) => _next_cursor_c(cursor.copy(from = saved.record, inspectionSource = None,
                    sourceHistoryRecoveryConsumed = true, consumedhistorysubjects = cursor.consumedhistorysubjects +
                      ContextReference(saved.selection.target.recovery.sessionId, saved.selection.target.recovery.sourceRevision),
                    sourceHistoryAutomatic = Some(saved)))
                  case None => _source_history_human_c(source, cursor, soughtwork, soughthuman, soughtrecording, core, historyonly)
                }
              } yield selected
              case None => _paused_c(source, cursor.copy(inspectionSource = Some(cursor.from)), _whole_phase_recovery_wait)
            }
          } yield next
          case None if cursor.candidateObservation.exists(_.stagePrelaunch.nonEmpty) =>
            _paused_c(source, cursor, "The separately authorized primary staging successor is unresolved. Its intent is never replayed.")
          case None if cursor.candidateObservation.nonEmpty => for {
            continuation <- GoalPhaseCandidateObservationContinuation.retainedC(source, d, core, cursor.from,
              cursor.controller, cursor.candidateObservation.get, cursor.candidateObservationContinuation)
            next <- continuation match {
              case Some(value) if value.choice == "ReviseWork" => _next_cursor_c(cursor.copy(from = value.record,
                controller = value.controller, candidate = None, validation = None, inspectionSource = None,
                sourceHistoryContinuation = None, candidateObservation = None, candidateObservationContinuation = None,
                initialSourceLineage = Option.when(cursor.dependencySourceDirection.isEmpty)(GoalPhaseDependencySourceRevision.InitialLineage(
                  value.target.original, Some(value.target), value.directionReference,
                  ContextReference(value.record.identity.value, value.record.revision.value.toString)))
                  .filter(GoalPhaseDependencySourceRevision.initialLineageValid)))
              case Some(value) => _next_cursor_c(cursor.copy(from = value.record,
                controller = value.controller, candidateObservationContinuation = Some(value.target)))
              case None => _paused_c(source, cursor,
                "The separately authorized candidate observation has an unresolved intent; no automatic retry is granted. ALL prior observations remain UNKNOWN with termination-unconfirmed.")
            }
          } yield next
          case None => for {
            candidateRecovery <- GoalPhaseCandidateRecovery.retainedC(source, d, core, cursor.from, cursor.controller,
              cursor.documentpolicy, N.managementPaths(cursor.findings))
            next <- candidateRecovery match {
              case Some(value) if value.choice == "ReviseWork" => _next_cursor_c(cursor.copy(from = value.record,
                controller = value.controller, candidate = None, validation = None, inspectionSource = None,
                sourceHistoryContinuation = None, candidateObservation = None, candidateObservationContinuation = None,
                initialSourceLineage = Option.when(cursor.dependencySourceDirection.isEmpty)(GoalPhaseDependencySourceRevision.InitialLineage(
                  value.target, None, value.directionReference,
                  ContextReference(value.record.identity.value, value.record.revision.value.toString)))
                  .filter(GoalPhaseDependencySourceRevision.initialLineageValid)))
              case Some(value) => _next_cursor_c(cursor.copy(from = value.record, controller = value.controller, inspectionSource = None,
                candidateObservation = Some(value.target)))
              case None => for {
                recovery <- GoalPhaseSourceHistoryRecovery.retainedC(source, d, core, cursor.from, cursor.controller,
                  cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, _active_primary_repair(cursor))
                next <- recovery match {
                  case Some(value) => _next_cursor_c(cursor.copy(from = value.record, inspectionSource = None,
                    sourceHistoryRecoveryConsumed = true, consumedhistorysubjects = cursor.consumedhistorysubjects +
                      ContextReference(value.target.sessionId, value.target.sourceRevision), sourceHistoryContinuation = Some(value.target)))
                  case None => for {
                    automatic <- T.retainedC(source, d, core, cursor.from, cursor.controller,
                      cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates,
                      primaryRepair = _active_primary_repair(cursor))
                    normalization <- if (automatic.isEmpty) GoalPhaseSourceHistoryNormalization.retainedC(source, d, core, cursor.from, cursor.controller,
                      cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates,
                      primaryRepair = _active_primary_repair(cursor))
                      else Consequence.success(Option.empty[GoalPhaseSourceHistoryNormalization.Saved])
                    next <- automatic match {
                      case Some(saved) => _next_cursor_c(cursor.copy(from = saved.record, inspectionSource = None,
                        sourceHistoryRecoveryConsumed = true, consumedhistorysubjects = cursor.consumedhistorysubjects +
                          ContextReference(saved.selection.target.recovery.sessionId, saved.selection.target.recovery.sourceRevision),
                        sourceHistoryAutomatic = Some(saved)))
                      case None => normalization match {
                      case Some(saved) => _next_cursor_c(cursor.copy(from = saved.record, inspectionSource = None,
                        sourceHistoryRecoveryConsumed = true, consumedhistorysubjects = cursor.consumedhistorysubjects +
                          ContextReference(saved.direction.target.recovery.sessionId, saved.direction.target.recovery.sourceRevision),
                        sourceHistoryNormalization = Some(saved)))
                      case None => _source_history_human_c(source, cursor, soughtwork, soughthuman, soughtrecording, core, historyonly)
                      }
                    }
                  } yield next
                }
              } yield next
            }
          } yield next
          case Some(value) => for {
            sourceDirection <- Consequence.success(cursor.dependencySourceDirection.filter(direction =>
              cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == direction.target.step)))
            _ <- if (value.payload.dependencySourceDirection == sourceDirection &&
                value.payload.dependencyAdmission == (if (sourceDirection.nonEmpty) None else cursor.dependencyAdmission.filter(a =>
                cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == a.binding.step)))) Consequence.unit
              else F.invalid("candidate omitted or replaced its adopted dependency obligation")
            _ <- if (sourceDirection.forall(direction => GoalPhaseDependencySourceRevision.scopeAuthenticated(
                direction, value.payload.dependencySourceScope, cursor.dependencyApprovals, cursor.consumptionDirection))) Consequence.unit
              else F.invalid("source scope differs from actual native dependency approvals")
            _ <- value.payload.dependencySourceCapture.fold(Consequence.unit) { capture =>
              if (capture.sessionId == source.current.identity.value && capture.primaryBase == cursor.controller.base &&
                  capture.plan == ContextReference(cursor.controller.plan.identity, cursor.controller.plan.revision) &&
                  capture.step == value.payload.step && ((capture.generation == cursor.controller.generation &&
                  capture.sourceRevision == value.payload.sourceRevision) || _active_primary_repair(cursor).exists(saved =>
                    value.payload.primaryPublicationRepair.contains(saved.reuse) &&
                      saved.fact.failure.candidate.dependencySourceCapture.contains(capture)))) cursor.dependencyChain.sourceCaptureC(capture)
              else F.invalid("revised source capture crosses its actual candidate frontier")
            }
            _ <- if (value.payload.primaryPublicationRepair.nonEmpty) _active_primary_repair(cursor)
              .map(saved => A.reusedCandidateC(saved, value.payload, cursor.controller, cursor.from, cursor.repairWindow))
              .getOrElse(F.invalid("Candidate dependency reuse lacks its actual primary repair fact"))
              else value.payload.dependency.fold(Consequence.unit)(capture =>
              GoalPhaseDependencyValidation.capturedForC(capture, source.current.identity.value,
                cursor.controller.plan, value.payload.step, cursor.controller.generation,
                value.payload.dependencyOrigin.map(_.observationSourceRevision).getOrElse(value.payload.sourceRevision),
                cursor.controller.base, capture.admission))
            _ <- value.payload.dependency.fold(Consequence.unit)(cursor.dependencyChain.captureC)
            state <- GoalPhaseNativeCandidate.observedStateC(cursor.controller, value.payload, cursor.documentpolicy, N.managementPaths(cursor.findings))
            record <- _native_record_c(source, cursor.from, value.record, "ordered-candidate:", state.stage)
            metric = _metric_candidate(source, cursor, value, core)
            previews = try {
              if (GoalPhaseNativeScalaCleanup.recordedAfter(cursor.from, value.record))
                GoalPhaseNativeScalaCleanup.previewObservationsC(source, core, cursor.from, value.record, value.payload.step).toOption.getOrElse(Vector.empty)
              else Vector.empty
            } catch { case NonFatal(_) => Vector.empty }
            result <- _next_cursor_c(cursor.copy(from = record, controller = state,
              operations = cursor.operations.copy(toolPreviews = cursor.operations.toolPreviews ++ previews),
              candidate = Some(value.copy(record = record)), validation = None, prerequisiteRecovery = None,
              metricDiagnostic = None, metricRepairCandidate = metric,
              prerequisiteUnknownDirection = None, prerequisiteWaitSource = None, primaryPublicationDirections = Vector.empty,
              sourceHistoryContinuation = None, candidateObservation = None, candidateObservationContinuation = None,
              sourceHistoryNormalizationContinuation = None, initialSourceLineage = None,
              reconstructionPrefixReuse = None,
              wholePhaseCandidateRecovery = None))
          } yield result
        }
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(GoalPhaseStepFixCheckSuppression.causationPrefix) => for {
        saved <- GoalPhaseStepFixCheckSuppression.retainedC(source, core, cursor.from, cursor.controller)
        (record, state) = saved
        result <- _next_cursor_c(cursor.copy(from = record, controller = state))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(GoalPhaseNativeValidation.resumeCause) => for {
        next <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        original <- cursor.candidate.map(Consequence.success)
          .getOrElse(F.invalid("retained Admission candidate continuation has no original Step candidate"))
        reassessed <- cursor.validation.map(Consequence.success)
          .getOrElse(F.invalid("retained Admission candidate continuation has no original reassessment"))
        retained <- GoalPhaseNativeValidation.associateAdmissionC(source, d, core, original, cursor.controller,
          cursor.from, reassessed, None, Some(next))
        result <- _next_cursor_c(cursor.copy(from = retained.validation.record, controller = retained.controller,
          candidate = Some(retained.candidate), validation = Some(retained.validation)))
      } yield result
      case O.Stage.Validation if entry.causation.value.startsWith(GoalPhaseNativeValidation.reconstructionReuseCause) => for {
        next <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        candidate <- cursor.candidate.map(Consequence.success)
          .getOrElse(F.invalid("Retained reconstructed validation has no current candidate"))
        original <- _reconstructed_validation_source(cursor).map(Consequence.success)
          .getOrElse(F.invalid("Retained reconstructed validation has no applicable original checks"))
        saved <- GoalPhaseNativeValidation.associateReconstructionC(source, d, core, candidate, cursor.controller,
          cursor.from, original, cursor.documentpolicy, N.managementPaths(cursor.findings),
          cursor.dependencyChain, Some(next)).flatMap(_.map(Consequence.success)
            .getOrElse(F.invalid("Retained reconstructed validation association is absent")))
        result <- _next_cursor_c(cursor.copy(from = saved.record, validation = Some(saved)))
      } yield result
      case O.Stage.Validation if entry.causation.value == "ordered-candidate:committed-work" => for {
        original <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("committed work has no original candidate cursor"))
        retained <- GoalPhaseCommittedStepWork.retainedC(source, core, original, cursor.controller)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("committed work history has no actual managed supplement")))
        state <- cursor.controller.requireCommittedWorkReviewC
        record <- _native_record_c(source, cursor.from, retained.record, "ordered-candidate:committed-work", O.Stage.Validation)
        result <- _next_cursor_c(cursor.copy(from = record, controller = state,
          candidate = Some(retained.copy(record = record))))
      } yield result
      case O.Stage.Validation | O.Stage.PhaseValidation => cursor.candidate match {
        case None => F.invalid("actual Validation has no current native candidate")
        case Some(candidate) => for {
          retained <- if (cursor.controller.stage == O.Stage.PhaseValidation && cursor.controller.releaseRepairActive &&
              d.phaseDependencyValidation.nonEmpty && cursor.dependencyChain.activePhaseCapture.isEmpty &&
              cursor.dependencyChain.historicalPhase.isEmpty)
            GoalPhaseNativeValidation.historicalReleaseTerminalC(source, d, core, candidate, cursor.controller, cursor.from,
              cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.dependencyChain).map(Some(_))
          else GoalPhaseNativeValidation.retainedC(source, d, core, candidate, cursor.controller, Some(cursor.from),
            cursor.documentpolicy, N.managementPaths(cursor.findings), allowRepairDirection = true,
            dependencyChain = Some(cursor.dependencyChain), historyOnly = historyonly)
          result <- retained match {
            case None => _paused_c(source, cursor, "Native checks have an actual partial or unknown result; no automatic replay.")
            case Some(value) if value.payload.outcome.isEmpty &&
                GoalPhaseReviewTestDeferral.followed(source.current, value.record) =>
              GoalPhaseReviewTestDeferral.retainedC(source, core, cursor.controller, cursor.reviewTestOrigin, value, cursor.issues)
                .flatMap(saved => _next_cursor_c(_review_test_deferral_cursor(cursor, saved)))
            case Some(value) if GoalPhaseNativeValidation.continuable(value) ||
                (!historyonly && value.payload.sbtIntent.nonEmpty) =>
              Consequence.success[Located](Frontier(cursor.copy(validation = Some(value))))
            case Some(value) if cursor.controller.stage == O.Stage.PhaseValidation && cursor.controller.releaseRepairActive &&
                GoalPhaseNativeValidation.completedFailurePending(value) =>
              Consequence.success[Located](Frontier(cursor.copy(validation = Some(value))))
            case Some(value) if value.payload.outcome.isEmpty => for {
              following <- GoalPhaseNativeHistory.nextC(source.current, value.record)
              result <- if (following.exists(_.causation.value == "ordered-validation-repair-adoption:" + value.record.revision.value))
                _resume_validation_repair_c(source, cursor.copy(from = value.record, validation = Some(value)), core)
              else _paused_c(source, cursor.copy(validation = Some(value)),
                "Actual metadata selection and completed check prefix are retained. Any unresolved check intent remains non-replayable.")
            } yield result
            case Some(value) =>
              val reference = _provider_validation_reference(value)
              for {
                state <- GoalPhaseNativeValidation.observedStateC(cursor.controller, value.payload,
                  reference, GoalPhaseNativeCandidate.workPaths(candidate.payload))
                record <- _native_record_c(source, cursor.from, value.record, "ordered-validation:", state.stage)
                issues <- GoalPhaseFixIssues.validationC(source.current.identity.value, cursor.controller.plan.repository,
                  cursor.issues, value.payload, reference)
                failure = if (state.stage == O.Stage.Repair)
                  GoalPhaseProviderTakeover.observe(cursor.controller, cursor.lastresult, value.payload, reference) else None
                failures = failure.map(current => (cursor.providerFailures.filter(_.scope == current.scope) :+ current)
                    .takeRight(GoalPhaseRuntimeRepairControl.window))
                  .getOrElse(Vector.empty)
                metric = cursor.metricRepairCandidate.map { observation =>
                  val passed = observation.snapshot == value.payload.candidate && observation.step == value.payload.step &&
                    value.payload.outcome.contains("passed") &&
                    GoalPhaseNativeValidation.successful(value.payload.receipts, value.payload.selected)
                  observation.copy(validation = Option.when(passed)(reference))
                }
                full = Option.when(cursor.controller.stage == O.Stage.PhaseValidation &&
                  value.payload.receipts.zip(value.payload.selected).exists { (receipt, check) =>
                    !check.carLint && check.kind == WorkflowSbtValidation.Kind.Test &&
                      receipt.sbt.exists(_.effectiveTestScope ==
                        org.goldenport.cncf.processexecution.SbtTestScope.Full)
                  })(value.copy(record = record)).orElse(cursor.lastReleaseFull)
                result <- _next_cursor_c(cursor.copy(from = record, controller = state, lastReleaseFull = full,
                  validation = Some(value.copy(record = record)), issues = issues, providerFailures = failures,
                  operations = _validation_operations(cursor, value, reference), metricRepairCandidate = metric))
              } yield result
          }
        } yield result
      }
      case O.Stage.Decision if entry.causation.value.startsWith(GoalPhaseReviewFollowup.causePrefix) &&
          _review_scope_evidence_gap(cursor) => for {
        record <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        saved <- _review_followup_validation_c(source, cursor, Vector.empty, core, Some(record))
        next <- _next_cursor_c(_review_followup_cursor(cursor, saved))
      } yield next
      case O.Stage.Review if entry.causation.value.startsWith(GoalPhaseReviewFollowup.causePrefix) => for {
        suites <- {
          val review = _review_followup_input(cursor).map(_._2.result.value)
          review.flatMap(_.reviewFollowup) match {
            case Some(request) if request.kind == "test-only" => Consequence.success(request.suites.get)
            case None if review.exists(_legacy_review_followup(cursor, _)) || _missing_suite_frontier(cursor) =>
              Consequence.success(Vector.empty[String])
            case _ => F.invalid("Retained TestOnly selection has no eligible Step Review frontier")
          }
        }
        record <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        retained <- _review_followup_validation_c(source, cursor, suites, core, Some(record))
        _ <- if (cursor.nativeReview.exists(NativeReviewAttempt.returnedUnconfirmed))
          retained.validation.payload.qualification.flatMap(q => GoalPhaseReviewFollowup.captured(q.target))
            .map(_.flatMap(_.classes)) match {
              case Some(Vector(suite)) if _missing_candidate_suite(cursor, suite) => Consequence.unit
              case _ => F.invalid("Returned review can only be followed by a missing candidate suite")
            }
        else Consequence.unit
        next <- _next_cursor_c(_review_followup_cursor(cursor, retained))
      } yield next
      case O.Stage.Review if entry.causation.value.startsWith("ordered-review-completion:") => for {
        selected <- _review_completion_source_c(cursor).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("retained covered completion has no eligible actual repair and original review")))
        retained <- Q.retainedC(source, core, selected)
        result <- retained match {
          case None => _paused_c(source, cursor,
            "Covered review completion has native history without its known saved result; no automatic semantic request or effect follows.")
          case Some(value) => _next_cursor_c(cursor.copy(from = value.record, controller = value.controller,
            issues = value.issues))
        }
      } yield result
      case O.Stage.Closing if entry.causation.value == GoalPhaseCommittedStepWork.closingCause => for {
        original <- cursor.candidate.map(Consequence.success)
          .getOrElse(F.invalid("committed work has no original Closing candidate"))
        retained <- GoalPhaseCommittedStepWork.retainedClosingC(source, core, original, cursor.from, cursor.controller)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("committed work history has no actual managed supplement")))
        state <- cursor.controller.requalifyCommittedWorkC
        record <- _native_record_c(source, cursor.from, retained.record, GoalPhaseCommittedStepWork.closingCause, O.Stage.Validation)
        result <- _next_cursor_c(cursor.copy(from = record, controller = state,
          candidate = Some(retained.copy(record = record)), validation = None, stepReviewRequest = None))
      } yield result
      case O.Stage.Closing if entry.causation.value.startsWith("ordered-step-review-request:") => for {
        selected <- _step_review_source_c(source, cursor)
        retained <- GoalPhaseStepReviewRequest.retainedC(selected, core)
        result <- _next_cursor_c(cursor.copy(from = retained.record, controller = retained.controller,
          stepReviewRequest = Some(retained.request)))
      } yield result
      case O.Stage.Closing => for {
        closuredeclaration <- Consequence.success(d.copy(closureInstallation = StandardWorkflowRuntime.stepClosureForHistory(
          d.closureInstallation, cursor.controller.plan)))
        retained = if (soughtrecording.nonEmpty || historyonly)
          GoalPhaseNativeClosure.retainedRecordingHistoryOptionC(source, closuredeclaration, core, cursor.from, cursor.controller, cursor.candidate)
        else GoalPhaseNativeClosure.retainedOptionC(source, closuredeclaration, core, cursor.from, cursor.controller, cursor.candidate)
        result <- retained match {
          case Consequence.Failure(refusal) => _followed_closure_c(source, cursor, core) match {
            case Consequence.Success(closed) => _next_cursor_c(closed)
            case Consequence.Failure(_) => Consequence.Failure[WalkStep](refusal)
          }
          case Consequence.Success(None) => for {
            message <- GoalPhaseNativeClosure.waitMessageC(source, closuredeclaration, core, cursor.from, cursor.controller)
            stopped <- _paused_c(source, cursor.copy(closureSource = Some(cursor.from)), message)
          } yield stopped
          case Consequence.Success(Some(value)) if value.payload.commit.isEmpty =>
            Consequence.success[Located](Frontier(cursor.copy(closureSource = Some(cursor.from))))
          case Consequence.Success(Some(value)) => for {
            record <- _native_record_c(source, cursor.from, value.record, "ordered-step-closure:", value.controller.stage)
            closed <- _closed_cursor_c(cursor, record, value.controller, value.payload.commit)
            result <- _next_cursor_c(closed)
          } yield result
        }
      } yield result
      case O.Stage.PhaseClosing if entry.causation.value.startsWith("ordered-release-closure:") => for {
        retained <- GoalPhaseNativeReleaseClosure.retainedC(source, d, core, cursor.from, cursor.controller)
        located <- retained match {
          case None => _paused_c(source, cursor.copy(repositoryFrontier = Some(cursor.from)),
            "Final Release commit has an unresolved intent or uncollected actual result; no automatic replay.")
          case Some(value) => _next_cursor_c(cursor.copy(from = value.record, controller = value.controller,
            releasecommitreceipt = Some(value)))
        }
      } yield located
      case O.Stage.PhaseClosing if entry.causation.value.startsWith("ordered-recording-candidate:") => for {
        retained <- C.retainedC(source, d, core, cursor.from, cursor.controller, cursor.findings)
        result <- retained match {
          case Some(value) if value.payload.finalCandidate.nonEmpty => for {
            state <- C.observedC(cursor.controller, value.payload)
            record <- _native_record_c(source, cursor.from, value.record, "ordered-recording-candidate:", state.stage)
            next <- _next_cursor_c(cursor.copy(from = record, controller = state,
              recordingCandidate = Some(value.copy(record = record))))
          } yield next
          case Some(value) => _paused_c(source, cursor.copy(recordingCandidate = Some(value), repositoryFrontier = Some(cursor.from)),
            "Phase recording staging has a retained partial or unknown intent. No automatic replay or closure follows.")
          case None => F.invalid("recording candidate history has no retained actual inspection")
        }
      } yield result
      case O.Stage.PhaseClosing if entry.causation.value.startsWith("ordered-repository-intent:") => for {
        input <- GoalPhaseNativeRepositoryClosure.inputC(cursor.from, cursor.controller)
        adapter <- source.storage.bindMechanicalC(F.advanceOperation, GoalPhaseNativeRepositoryClosure.codec)
        retained <- adapter.loadRetainedC(WorkflowMechanicalTransition.Reference(input.instance +
          ":ordered-repository-closure:" + input.sourceRevision + ":intent", "1"))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Repository intent history has no retained child")))
        actual <- GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
        _ <- if (retained.receipt.next == actual && retained.receipt.payload.value.input == input &&
            retained.receipt.payload.value.result.isEmpty) Consequence.unit else F.invalid("Repository intent crosses its original frontier")
        result <- _next_cursor_c(cursor.copy(from = actual, legacyClosure = Some(retained.receipt.payload.value),
          repositoryFrontier = Some(cursor.from)))
      } yield result
      case O.Stage.PhaseClosing if entry.causation.value.startsWith("ordered-repository-closed:") =>
        Consequence.success[Located](Paused(cursor, "The existing child repository closure owns its retained input and effects.", repository = true))
      case _ => _paused_c(source, cursor, "Unrecognized advanced native predecessor: " + entry.causation.value + ". No automatic replay.")
    }

    private def _paused_c(source: F.Session, cursor: Cursor, reason: String): Consequence[Located] =
      Consequence.success(Paused(cursor.copy(from = source.current), reason))

    private val _whole_phase_recovery_wait =
      "Original whole-Phase inspection has a partial or UNKNOWN result; a separate independent Human whole-Phase recovery direction is required."

    /** Retain the unknown inspection/intent before recognizing its normal Human
      * branch. Eligibility failures preserve the original fail-closed stop.
      */
    private def _source_history_human_c(source: F.Session, cursor: Cursor,
      soughtwork: Option[ContinuationIdentity], soughthuman: Option[ContinuationIdentity],
      soughtrecording: Option[ContinuationIdentity], core: ActionCall.Core, historyonly: Boolean): Consequence[WalkStep] = {
      val stopped = cursor.copy(inspectionSource = Some(cursor.from))
      def _pause_ = _paused_c(source, stopped, if (cursor.controller.stage == O.Stage.PhaseInspection) _whole_phase_recovery_wait
        else "Candidate inspection has an actual partial or unknown result; no automatic replay.")
      if (X.sourceHistoryConsumed(cursor.sourceHistoryRecoveryConsumed, cursor.consumedhistorysubjects,
          ContextReference(cursor.from.identity.value, cursor.from.revision.value.toString))) _pause_
      else {
        val exact = GoalPhaseSourceHistoryRecovery._target_c(source, d, core, cursor.from, cursor.controller,
          cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, _active_primary_repair(cursor))
        val selected = exact.flatMap { target => for {
          frontier <- GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(target.frontierRevision.toLong))
          pending <- GoalPhaseNativeHistory.nextC(source.current, frontier)
          next <- pending.map(entry => GoalPhaseNativeHistory.prefixC(source.current, entry.revision)
            .flatMap(record => GoalPhaseNativeHistory.nextC(source.current, record)))
            .getOrElse(Consequence.success(None))
          result <- if (target.intent.invocation.nonEmpty || next.exists(_.causation.value.startsWith("ordered-source-history-normalization:"))) Consequence.success(target)
            else GoalPhaseSourceHistoryRecovery.historicalTargetC(source, d, core, cursor.from, cursor.controller,
              cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, _active_primary_repair(cursor))
        } yield result }
        selected.toOption match {
        case None => _pause_
        case Some(target) => for {
          frontier <- GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(target.frontierRevision.toLong))
          following <- GoalPhaseNativeHistory.nextC(source.current, frontier)
          retained = stopped.copy(from = frontier, sourceHistoryRecovery = Some(target))
          result <- following match {
            case Some(entry) if cursor.controller.stage == O.Stage.InspectCandidate && entry.suspension.exists(boundary =>
                boundary.continuationIdentity.value == frontier.identity.value + ":ordered-human:" + frontier.revision.value &&
                boundary.completion.value == "goal-phase-ordered-human-completion-v1") =>
              _next_cursor_c(retained)
            case None if target.intent.invocation.nonEmpty => Consequence.success[Located](Paused(retained,
              "Source-history UNKNOWN awaits its exact finite caller invocation observation; current text does not prove termination."))
            case None if cursor.controller.stage == O.Stage.InspectCandidate && !historyonly && d.humanDecision.nonEmpty => for {
              _ <- GoalPhaseSourceHistoryRecovery.currentTargetC(source, d, core, cursor.from, cursor.controller,
                cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.completedCandidates, _active_primary_repair(cursor))
              decision <- _human_source_c(source, retained)
            } yield Human(decision, cursor.findings, cursor): Located
            case _ => _pause_
          }
        } yield result
        }
      }
    }

    /** The next Step starts without the candidate, checks and review of the closed one. */
    private def _closed_cursor_c(cursor: Cursor, record: InstanceRecord, controller: O.State,
      commit: Option[O.Commit]): Consequence[Cursor] = _accepted_dependency_c(cursor, record, controller).map { chain =>
      val metric = cursor.metricRepairCandidate.filter { observation =>
        cursor.candidate.flatMap(_.payload.candidate).contains(observation.snapshot) &&
          controller.completed.lastOption.exists(step => step.step == observation.step &&
            commit.contains(step.commit) && step.commit.tree == observation.snapshot.tree)
      }.map(observation => observation.copy(commit = commit.map(_.identity)))
      val advanced = controller.cursor > cursor.controller.cursor
      cursor.copy(from = record, controller = controller, candidate = None, validation = None,
        metricRepairCandidate = None, metricRetainedRepairs = cursor.metricRetainedRepairs ++ metric,
        sourceHistoryRecoveryConsumed = if (advanced) false else cursor.sourceHistoryRecoveryConsumed,
        sourceHistoryContinuation = if (advanced) None else cursor.sourceHistoryContinuation,
        sourcehistoryfailedrepair = if (advanced) None else cursor.sourcehistoryfailedrepair,
        completedCandidates = cursor.completedCandidates ++ cursor.candidate.map(_.payload),
        completedDependencies = cursor.completedDependencies ++ cursor.validation.map(_.payload)
          .filter(p => p.dependency.nonEmpty || p.dependencySource.nonEmpty),
        dependencyChain = chain, stepReviewRequest = None)
    }

    private def _native_record_c(source: F.Session, from: InstanceRecord, saved: InstanceRecord,
      cause: String, stage: O.Stage): Consequence[InstanceRecord] = for {
      record <- GoalPhaseNativeHistory.prefixC(source.current, saved.revision)
      entries = record.history.drop(from.history.size)
      _ <- if (saved.identity == from.identity &&
          saved.definition.workflowIdentity == from.definition.workflowIdentity &&
          saved.definition.workflowRevision == from.definition.workflowRevision && entries.nonEmpty &&
          entries.forall(value => value.suspension.isEmpty && value.causation.value.startsWith(cause)) &&
          record.currentProgression.contains(ProgressionReference("phase." + stage.toString))) Consequence.unit
        else F.invalid("retained native result has no corresponding contiguous actual history")
    } yield record

    private def _selected_cursor(cursor: Cursor, selected: GoalPhaseNativeDocumentPlan.Selected): Cursor = {
      val clear = selected.controller.candidate.isEmpty && cursor.controller.candidate.nonEmpty
      cursor.copy(from = selected.record, controller = selected.controller, documents = Some(selected.documents),
        candidate = if (clear) None else cursor.candidate, validation = if (clear) None else cursor.validation)
    }

    private def _retained_work_c(source: F.Session, cursor: Cursor, pending: InstanceRecord,
      core: ActionCall.Core): Consequence[Prepared] = for {
      reader <- source.storage.bindIssuedC(F.completionOperation, S.inputCodec)
      boundary <- pending.suspension.map(Consequence.success).getOrElse(F.invalid("actual work suspension is absent"))
      actual <- reader.loadC(ContinuationIdentity(boundary.continuationIdentity.value))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("actual semantic suspension has no saved issue")))
      order <- actual.current match {
        case value: WorkflowContinuation.WorkOrder[S.Request] => Consequence.success(value)
        case _ => F.invalid("actual semantic issue is not a WorkOrder")
      }
      raw <- order.request.input.map(value => Consequence.success(value.value)).getOrElse(F.invalid("actual issue has no business input"))
      input <- GoalPhaseNativeReview.restoreChecksC(raw, cursor.validation.toVector.flatMap(value => value.payload.receipts.filter(r =>
        value.payload.selected.exists(c => c.identity == r.identity && c.dependency.isEmpty))))
      _ <- GoalPhaseAcceptanceBoundary.savedPlanC(input.selectedPlan)
      _ <- GoalPhasePurposeRepair.validateRequestC(input)
      _ <- if (S.releaseRepairContractValid(input)) Consequence.unit
        else F.invalid("retained work has an invalid captured Release repair contract")
      controller <- (cursor.documents, input.documents) match {
        case (None, None) => cursor.controller.refreshedC(input.selectedPlan, false).flatMap {
          case Right(value) => Consequence.success(value)
          case Left(labels) => F.invalid("actual issued Plan contradicts its predecessor: " + labels.mkString(", "))
        }
        case (Some(previous), Some(documents)) => GoalPhaseDocumentRefresh.evaluateC(cursor.controller, previous,
          input.selectedPlan, documents, false).flatMap {
          case Right(value) => Consequence.success(value.controller)
          case Left(labels) => F.invalid("actual issued documents contradict their predecessor: " + labels.mkString(", "))
        }
        case _ => F.invalid("actual issued document source option differs from its predecessor")
      }
      _ <- GoalPhaseRepairProgress.retainedC(input.repairProgress, controller)
      semantic <- controller.next match {
        case value: O.Semantic => Consequence.success(value)
        case _ => F.invalid("actual issue has no semantic controller frontier")
      }
      required <- S.requiredC(input.kind)
      context <- _review_context_c(cursor.copy(controller = controller), input.kind)
      checkfailure <- _check_failure_context_c(cursor.copy(controller = controller), input.kind)
      publicationfailure <- _publication_failure_context_c(cursor.copy(controller = controller), input.kind)
      _ <- if (input.operatingProfile.forall(GoalPhaseProviderTakeover.retained(_, _provider_failures(cursor, input.kind))))
        Consequence.unit else F.invalid("Retained provider takeover differs from the native validation and completion history")
      _ <- cursor.nativeReview.fold(Consequence.unit) { retained =>
        val binding = retained.value.binding
        val continuation: String = boundary.continuationIdentity.value
        if (binding.matches(input) && continuation.equals(binding.continuation) &&
            binding.revision == pending.revision.value && (retained.route match {
              case GoalPhaseNativeReviewAttempt.Route.Native => input.operatingProfile == binding.profile &&
                order.requirement.disposition.exists { disposition =>
                  (disposition.placement, disposition.independence) match {
                    case (ExecutionPlacement.Delegated, ExecutionIndependence.Required) =>
                      binding.origin.contains(disposition.originContextIdentity)
                    case _ => false
                  }
                }
              case GoalPhaseNativeReviewAttempt.Route.Codex => retained.rejectedResultFallbackFrom.isEmpty ||
                NativeReviewAttempt.rejectedResultFallbackWorkMatches(retained, input, order)
              case GoalPhaseNativeReviewAttempt.Route.Wait => false
            })) Consequence.unit else F.invalid("native review continuation crosses its retained provider routing")
      }
      _ <- cursor.consumedProviderReview.fold(Consequence.unit) { replacement =>
        val binding = replacement.binding
        if (binding.matchesSubject(input) && _consumed_review_assignment(binding, input, order)) Consequence.unit
        else F.invalid("Replacement review crosses its original checked candidate or independent caller")
      }
      _ <- cursor.nativeProgramRepair.filter(_.complete) match {
        case Some(progress) => for {
          captured <- ProgramRepair.workC(progress.material)
          _ <- if (programRepairSelected(actual) && _clear_program_repair_reason(actual) == captured) Consequence.unit
            else F.invalid("issued program repair differs from its retained provider assignment")
        } yield ()
        case None if programRepairSelected(actual) => F.invalid("provider-owned program repair has no retained File result")
        case None => Consequence.unit
      }
      _ <- if (input.providerDecline == _provider_decline(cursor, semantic))
        Consequence.unit else F.invalid("Retained provider decline differs from the prior actual returned assignment")
      // v2-v8 issued work keeps its original boundary. A captured v9
      // application must reconstruct exactly from the contiguous predecessor.
      _ <- input.strategyContext.flatMap(_.application).fold(Consequence.unit) { captured =>
        _application_c(cursor, input).flatMap { expected =>
          if (expected.contains(captured)) Consequence.unit
          else F.invalid("Issued strategy application differs from its adopted native predecessor")
        }
      }
      _ <- cursor.strategicAttempt.fold(Consequence.unit) { retained => retained.value.result match {
        case Some(result) if result.disposition == "completed" =>
          result.boundInput.flatMap(raw => S.inputCodec.decode(raw).toOption).filter(_.equals(input))
            .map(_ => Consequence.unit).getOrElse(F.invalid("Issued Work differs from its retained strategic result"))
        case Some(result) if Set("no-dispatch", "invalid")(result.disposition) &&
            input.strategyContext.exists(value => value.taskSpecification.nonEmpty || value.takeOverReason.nonEmpty) => Consequence.unit
        case _ => F.invalid("Issued Work crosses an unresolved strategic attempt")
      } }
      _ <- if (java.util.Objects.equals(input.instanceIdentity, source.current.identity.value) && input.sourceRevision == cursor.from.revision.value.toString &&
          input.kind == semantic.key.kind.toString && input.stepIdentity == semantic.key.step && input.generation == semantic.key.generation &&
          input.originalBase == semantic.originalBase && input.completed == semantic.completed &&
          _issued_purpose_matches(input, cursor, semantic, checkfailure, context) &&
          input.candidate == _issued_candidate(cursor, semantic) && input.checksReceipt == semantic.checksReceipt &&
          input.repairDirective == semantic.repairDirective && GoalPhaseNativeReview.sameIssuedContext(input.review, context) && input.checkFailure == checkfailure &&
          input.publicationFailure == publicationfailure &&
          input.repairToolEvidence.forall(evidence => _repair_tool_evidence(cursor, input.kind, input.stepIdentity,
            checkfailure).contains(evidence)) &&
          input.decisionContext == cursor.decisioncontext && input.issues == cursor.issues &&
          java.util.Objects.equals(input.diagnosticHistory, IncrementalSbtDiagnosisRepair.selected(cursor.diagnoses, input.stepIdentity)) &&
          input.triage == _triage_context(cursor, input.kind) &&
          java.util.Objects.equals(actual.handle.instanceIdentity.value, source.current.identity.value) && java.util.Objects.equals(order.request.runId.value, source.current.identity.value) &&
          java.util.Objects.equals(order.request.continuationId.value, boundary.continuationIdentity.value) &&
          java.util.Objects.equals(_assigned_id(source, input).value, boundary.continuationIdentity.value) &&
          java.util.Objects.equals(pending.currentProgression, cursor.from.currentProgression) &&
          java.util.Objects.equals(order.request.expectedRevision.value, pending.revision.value.toString) && java.util.Objects.equals(order.request.completionOperation, F.completionOperation) &&
          java.util.Objects.equals(boundary.completion.value, required.metadata.completionContract.identity) &&
          java.util.Objects.equals(order.request.requiredOperation, required.identity)) Consequence.unit
        else F.invalid("actual issued business input differs from its contiguous native predecessor")
    } yield Prepared(source, input, None, pending, actual, controller,
      if (_is_review(input) || input.kind == "TriageStep") cursor.candidate else None, cursor.documentpolicy, cursor.findings,
      cursor.dependencyApprovals, cursor.dependencyAdmission, d.dependencyValidation, cursor.dependencyChain,
      cursor.dependencySourceDirection, validation = cursor.validation, reviewContext = context,
      stepReviewReason = cursor.stepReviewRequest.map(_.reason), consumptionDirection = cursor.consumptionDirection,
      sourcehistoryfailedrepair = _source_history_failure_provenance(cursor.copy(controller = controller)),
      projectedpaths = cursor.projectedpaths.orElse(if (_projection_mode) Some(d.candidatePaths) else None),
      adoptedDeferral = cursor.adoptedDeferral, metricRepairCandidate = cursor.metricRepairCandidate,
      metricRetainedRepairs = cursor.metricRetainedRepairs, operations = cursor.operations, nativeReview = cursor.nativeReview,
      nativeProgramRepair = cursor.nativeProgramRepair, compilerNoSendReason = _compiler_no_send_reason(cursor),
      repairPlanning = _repair_planning(cursor, input.kind),
      usedReviewFollowups = _used_review_followups(cursor, input.stepIdentity,
        input.candidate.orElse(cursor.validation.map(_.payload.candidate))),
      lastSemanticResult = cursor.lastresult, reviewMaterial = _selected_review_material(cursor, input),
      revieworigincandidate = if (input.kind == "RepairStep") cursor.candidate else None)

    /** Only the walker installs this fact after the retained native owner and
      * pure controller have authenticated the exact formal-failure edge. */
    private def _source_history_failure_provenance(cursor: Cursor): Option[T.Observed] =
      cursor.sourcehistoryfailedrepair.filter { observed =>
        val target = observed.reconciliation.selection.target.recovery
        val controller = cursor.controller
        observed.failed && T.reconciliationCodec.decode(T.reconciliationCodec.encode(observed.reconciliation))
          .toOption.contains(observed.reconciliation) &&
          cursor.sourceHistoryContinuation.contains(target) &&
          observed.record.identity.value == target.sessionId && cursor.from.identity == observed.record.identity &&
          cursor.from.revision.value >= observed.record.revision.value &&
          controller.stage == O.Stage.Repair && controller.cursor == controller.completed.size &&
          controller.plan.steps.lift(controller.cursor).exists(_.identity == target.step) &&
          controller.plan.identity == target.planIdentity && controller.plan.revision == target.planRevision &&
          controller.base == target.base && controller.tipSnapshot == target.controllerTip &&
          controller.candidate.isEmpty && controller.checksReceipt.isEmpty && controller.reviewEvidence.isEmpty &&
          controller.closureIntent.isEmpty && controller.decision.isEmpty && controller.decisionSource.isEmpty &&
          controller.pendingRepair.isEmpty && controller.phaseReviewedCandidate.isEmpty &&
          controller.phaseRecordingPaths.isEmpty && controller.repositoryReceipt.isEmpty &&
          controller.releaseCommit.isEmpty && cursor.candidate.isEmpty && cursor.validation.isEmpty
      }

    private def _review_context_c(cursor: Cursor, kind: String): Consequence[Option[GoalPhaseNativeReview.Context]] = kind match {
      case "ReviewStep" | "ReviewPhase" => (cursor.candidate, cursor.validation) match {
        case (Some(candidate), Some(validation)) if validation.payload.outcome.contains("passed") && GoalPhaseNativeCandidate.workDiff(candidate.payload).nonEmpty =>
          GoalPhaseNativeReview.priorReviewsForC(cursor.priorReviews, kind,
            if (kind == "ReviewPhase") None else Some(cursor.controller.plan.steps(cursor.controller.cursor).identity))
            .map(priorreviews => Some(GoalPhaseNativeReview.Context(GoalPhaseNativeCandidate.workPaths(candidate.payload),
              GoalPhaseNativeCandidate.workDiff(candidate.payload).get, validation.payload.receipts.filter(r =>
                validation.payload.selected.exists(c => c.identity == r.identity && c.dependency.isEmpty)),
              validation.payload.metadata, priorreviews, qualification = validation.payload.qualification,
              dependencyValidations = cursor.completedDependencies ++ Vector(validation.payload)
                .filter(p => p.dependency.nonEmpty || p.dependencySource.nonEmpty),
              intervening = cursor.interveningReview.orElse(cursor.nativeReview.flatMap(_.value.binding.intervening)),
              triageJudgment = cursor.lastresult.flatMap { case (input, result) =>
                if (input.candidate != cursor.controller.candidate || input.checksReceipt != cursor.controller.checksReceipt) None
                else if (input.kind == "TriageStep") Some(GoalPhaseStepTriage.Judgment(result.resultReference,
                  result.result.value.outcome, result.result.value.summary, result.result.value.findings))
                else input.review.flatMap(_.triageJudgment)
              })))

        case _ => F.invalid("review has no actual current candidate and passed native checks")
      }
      case "RepairStep" if cursor.phaseInventory.nonEmpty =>
        Consequence.success(cursor.phaseInventory.flatMap(_.actualRequest.review))
      case "RepairStep" if _current_primary_repair_cause(cursor).nonEmpty => Consequence.success(None)
      case "RepairStep" if _source_history_failure_provenance(cursor).nonEmpty => Consequence.success(None)
      case "RepairStep" if _step_test_report_provenance(cursor).nonEmpty => Consequence.success(None)
      case "RepairStep" if _initial_phase_provenance(cursor).nonEmpty => Consequence.success(None)
      case "RepairStep" if cursor.validation.exists(_.payload.outcome.exists(
          Set("repair-required", "repair-limit-reached"))) && !cursor.controller.releaseRepairActive => Consequence.success(None)
      case "RepairStep" if _source_check_failure(cursor).nonEmpty => Consequence.success(None)
      case "RepairStep" => cursor.lastresult match {
        case Some((input, submitted)) => input.review.map(context =>
          GoalPhaseNativeReview.retainPriorC(context.priorReviews, input, submitted)
            .flatMap { priorreviews =>
              if (cursor.controller.releaseRepairActive && cursor.validation.exists(_.payload.outcome.exists(
                  Set("repair-required", "repair-limit-reached"))) &&
                  !priorreviews.findLast(_.kind == "ReviewPhase").exists(_.result.outcome == "repair"))
                F.invalid("Release check repair has no retained actual integrated repair review")
              else Consequence.success(Some(context.copy(priorReviews = priorreviews)))
            })
          .getOrElse(F.invalid("repair has no retained independent review context"))
        case None => F.invalid("repair has no retained independent review context")
      }
      case _ => Consequence.success(None)
    }

    private def _check_failure_context_c(cursor: Cursor, kind: String): Consequence[Option[S.CheckFailureContext]] =
      if (kind == "RepairStep" && cursor.phaseInventory.nonEmpty)
        cursor.phaseInventory.get.actualRequest.checkFailure.map(value => Consequence.success(Some(value)))
          .getOrElse(F.invalid("Phase inventory receipt lost its genuine checked failure context"))
      else if (kind == "RepairStep" && _step_test_report_provenance(cursor).nonEmpty)
        (cursor.candidate, cursor.validation) match {
          case (Some(candidate), Some(validation)) if GoalPhaseNativeCandidate.workDiff(candidate.payload).nonEmpty =>
            S.checkFailureContextC(GoalPhaseNativeCandidate.workPaths(candidate.payload), GoalPhaseNativeCandidate.workDiff(candidate.payload).get, validation.payload,
              stepTestReportRepair = _step_test_report_provenance(cursor).map(_.reference)).map(Some(_))
          case _ => F.invalid("Step test report repair lost its exact retained candidate and validation")
        }
      else if (kind == "RepairStep" && _source_check_failure(cursor).nonEmpty)
        Consequence.success(_source_check_failure(cursor))
      else if (kind != "RepairStep" || !cursor.validation.exists(_.payload.outcome.exists(
          Set("repair-required", "repair-limit-reached"))) && _initial_phase_provenance(cursor).isEmpty)
        Consequence.success(None)
      else (cursor.candidate, cursor.validation) match {
        case (Some(candidate), Some(validation)) if candidate.payload.candidate.contains(validation.payload.candidate) &&
            GoalPhaseNativeCandidate.workDiff(candidate.payload).nonEmpty =>
          S.checkFailureContextC(GoalPhaseNativeCandidate.workPaths(candidate.payload), GoalPhaseNativeCandidate.workDiff(candidate.payload).get, validation.payload,
            _initial_phase_provenance(cursor).map(_.reference)).map(Some(_))
        case _ => F.invalid("repair has no matching actual retained failed candidate and validation")
      }

    private def _publication_failure_context_c(cursor: Cursor, kind: String): Consequence[Option[S.PublicationFailureContext]] =
      _active_primary_repair(cursor).fold(Consequence.success(Option.empty[S.PublicationFailureContext]))(saved =>
        if (A.canonicalCauseAt(saved, cursor.dependencySourceDirection, cursor.controller))
          A.canonicalWorkContextC(saved, cursor.dependencySourceDirection, cursor.controller, kind)
        else A.workContextC(saved.fact, saved.reference, cursor.controller, kind))

    /** Source adoption clears current checks. Preserve the predecessor failure
      * only as the next repair's context; it cannot qualify the replacement
      * source or supply a current candidate. Explicit ReviseWork instead issues
      * ordinary implementation work through the existing candidate owner.
      */
    private def _source_check_failure(cursor: Cursor): Option[S.CheckFailureContext] = {
      val canonical = cursor.dependencySourceDirection.flatMap(direction => direction.target.canonicalOrigin
        .flatMap(o => o.historicalFailure.map(_.context).orElse(o.pending.filter(_.request.kind == "RepairStep").flatMap(_.request.checkFailure)))
        .filter(failure => cursor.candidate.isEmpty && cursor.validation.isEmpty &&
          cursor.controller.stage == O.Stage.Repair && sourceCheckFailureMatches(direction, failure)))
      canonical.orElse(for {
      direction <- cursor.dependencySourceDirection
      if cursor.candidate.isEmpty && cursor.validation.isEmpty && !cursor.controller.releaseRepairActive &&
        (cursor.controller.plan == direction.target.plan || cursor.dependencyChain.developmentSelectionC(
          cursor.controller.plan, direction.target.sessionId, cursor.controller.base, direction.target.step,
          cursor.controller.generation, cursor.from.revision.value.toString).isSuccess) &&
        cursor.controller.base == direction.target.primaryBase &&
        cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == direction.target.step)
      prior <- cursor.lastresult
      input = prior._1
      if input.kind == "RepairStep" && input.review.isEmpty && input.instanceIdentity == direction.target.sessionId &&
        (input.selectedPlan == direction.target.plan || input.selectedPlan == cursor.controller.plan) &&
        input.originalBase == direction.target.primaryBase &&
        input.stepIdentity.contains(direction.target.step)
      failure <- input.checkFailure
      if sourceCheckFailureMatches(direction, failure)
    } yield failure)
    }

    private def _initial_phase_provenance(cursor: Cursor): Option[J.Saved] =
      cursor.initialPhaseRepair.filter(_ => !cursor.priorReviews.exists(_.kind == "ReviewPhase"))

    private def _advance_session_c(source: F.Session, core: ActionCall.Core,
      retryProviderAt: Option[InstanceRevision] = None):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      if (source.current.lifecycle == Lifecycle.Completed) _advance_session_guarded_c(source, core, retryProviderAt)
      else ManagedDevelopmentRuntime.useRegisteredWorktreeC(core, d.managedDevelopment,
        source.started.receipt.payload.value.root, "phase:" + source.current.identity.value) { bound =>
        _advance_session_guarded_c(source, bound, retryProviderAt)
      }(_worktree_invocation_settled)

    private def _advance_session_guarded_c(source: F.Session, core: ActionCall.Core,
      retryProviderAt: Option[InstanceRevision]):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
        _ <- if (source.current.lifecycle == Lifecycle.Completed) Consequence.unit
          else ManagedDevelopmentRuntime.claimRegisteredWorktreeC(core, d.managedDevelopment,
            source.started.receipt.payload.value.root, "phase:" + source.current.identity.value)
        initial <- _initial_cursor_c(source)
        located <- _walk_c(source, initial, None, None, None, core)
        wire <- located match {
          case Work(plan) if _owned_native_review(plan).nonEmpty => _complete_native_review_c(plan, core)
          case Work(plan) if _suspended_review_eligible(plan) && _suspended_review_policy.nonEmpty =>
            _suspended_review_advance_c(plan, None, core)
          case Work(plan) if _claude_review_eligible(plan) =>
            _claude_review_advance_c(plan, core).flatMap {
              case Some(result) => Consequence.success(result)
              case None => _work_output_c(plan, core)
            }
          case Work(plan) if _owned_program_repair(plan).nonEmpty => _complete_program_repair_c(plan, core)
          case Work(plan) if plan.input.kind == "RepairStep" && plan.input.stepIdentity.nonEmpty &&
              GoalPhaseStepFixCheckSuppression.configuration(d).nonEmpty &&
              plan.validation.exists(saved => GoalPhaseNativeValidation.failedOnlyFixCheck(saved.payload)) =>
            F.waitC(plan.pending, "Step FixCheck repair remains issued",
              "Collect the existing worker's actual result and reconcile any partial source edits. The disabled check does not authorize another repair.")
              .map(_.copy(repairProgress = plan.input.repairProgress.map(GoalPhaseRepairProgress.publicSnapshot)))
          case Work(plan) => _work_output_c(plan, core)
            .map(_.copy(validation = plan.validation.map(saved => NativeWorkflowOperationOutput.goalValidation(saved.payload))))
            .map(NativeWorkflowOperationOutput.withFindingRecording(_, plan.findings))
          case Human(decision, findings, cursor) => _current_inventory_source_c(source, cursor, Some(decision)).flatMap {
            case Some(selected) if _current_inventory_covered(selected) => L.advanceC(selected, d, core).flatMap(saved =>
              F.waitC(saved.record, "Current Step inventory continued", L.message).flatMap(_after_native_c(source, cursor, _, core)))
            case _ => _human_output_c(decision, findings, core)
              .map(_.copy(validation = cursor.validation.map(saved => NativeWorkflowOperationOutput.goalValidation(saved.payload))))
          }
          case LocatedRecording(recording, _) => _recording_port.issuedC(recording, core)
            .flatMap(NativeWorkflowOperationOutput.goalRecordingRequestC(_, recording.findings))
          case Paused(cursor, _, true) => GoalPhaseNativeRepositoryClosure.advanceC(source, d, core,
            cursor.repositoryFrontier.getOrElse(cursor.from), cursor.controller, acknowledgement, cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.metricProfiles, cursor.metricRequests, cursor.recordingCandidate.flatMap(_.payload.metrics), cursor.dependencyWorks)
            .map(NativeWorkflowOperationOutput.withFindingRecording(_, cursor.findings))
          case Paused(cursor, reason, false) if cursor.recordingCandidate.exists(saved =>
              C.resumable(saved, CompletionRecords.selected(d.completionRecords, "phase", cursor.controller.plan.phase))) =>
            C.advanceC(source, d, core, cursor.repositoryFrontier.getOrElse(cursor.from), cursor.controller, cursor.findings,
              acknowledgement, cursor.metricProfiles, cursor.metricRequests).flatMap { saved =>
              if (saved.record.revision.value <= source.current.revision.value) _wait_cursor_c(cursor, reason)
              else F.waitC(saved.record, "Phase records retained", "Continue missing local closure without replay")
                .flatMap(_after_native_c(source, cursor, _, core))
            }
          case Paused(cursor, _, false) if cursor.repositoryFrontier.nonEmpty && cursor.controller.stage == O.Stage.PhaseClosing &&
              source.current.causation.value.startsWith("ordered-release-closure:") =>
            GoalPhaseNativeReleaseClosure.advanceC(source, d, core, cursor.repositoryFrontier.get, cursor.controller, acknowledgement)
              .flatMap(_after_native_c(source, cursor, _, core))
          case Paused(cursor, _, false) if cursor.controller.stage == O.Stage.Repair &&
              cursor.advisoryAttempts.values.exists(value => value.record == source.current &&
                value.value.intent.binding.candidates.nonEmpty &&
                value.value.outcome.exists(_.disposition == "completed")) => for {
            retained <- cursor.advisoryAttempts.values.find(_.record == source.current)
              .map(Consequence.success).getOrElse(F.invalid("Selected advisory is missing"))
            admission <- _reserved_alternative_c(cursor, retained.value)
            _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
            saved <- ReservedAlternativeSupport.saveC(source, d, core, retained.record, admission)
            wait <- F.waitC(saved, "Selected repair admitted", "Continue the existing reserved repair.")
            result <- _after_native_c(source, cursor, wait, core)
          } yield result
          case Paused(cursor, reason, false) if _toolchain_failure(cursor).nonEmpty =>
            _toolchain_retry_c(source, cursor.copy(from = source.current), core)
          case Paused(cursor, reason, false) =>
            cursor.nativeReview.filter(review => cursor.reissuedUnknownReview.isEmpty &&
              review.record == source.current && NativeReviewAttempt.automaticReturnedDailyReissue(review)).fold(
              _wait_cursor_c(cursor, reason)) { review =>
              GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
                .flatMap(_ => _reissue_review_c(source, cursor, review, core, automatic = true))
            }
          case Frontier(cursor) if cursor.nativeReview.exists(review => review.record == source.current &&
              review.grouped.isEmpty && review.followup.isEmpty && review.value.binding.followupSlotsVersion.contains(2) &&
              review.value.outcome.exists(_.status == "timed-out")) =>
            val review = cursor.nativeReview.get
            for {
              intent <- NativeReviewAttempt.followupIntent(review.value).fold(F.invalid, Consequence.success)
              saved <- NativeReviewAttempt.saveFollowupC(source, d.configuration, core, review, review.record, intent)
              result <- NativeReviewAttempt.followupResult(intent, NativeReviewAttempt.skippedFollowup(review.value.outcome.get))
                .fold(F.invalid, Consequence.success)
              complete <- NativeReviewAttempt.saveFollowupC(source, d.configuration, core, review, saved, result)
              wait <- F.waitC(complete, "Review provider declined after timeout", NativeReviewAttempt.summary(review.value))
              advanced <- _after_native_c(source, cursor, wait, core)
            } yield advanced
          case Frontier(cursor) if _toolchain_failure(cursor).nonEmpty =>
            _toolchain_retry_c(source, cursor, core)
          case Frontier(cursor) if cursor.nativeProgramRepair.exists(progress =>
              progress.attempt.outcome.exists(IncludedAttempt.interrupted) &&
                !IncludedAttempt.repairPreparationNotDispatched(progress.attempt)) =>
            _wait_cursor_c(cursor, IncludedAttempt.summary(cursor.nativeProgramRepair.get.attempt))
          case Frontier(cursor) if cursor.dailyReviewRetry.exists(prior => retryProviderAt.contains(prior.record.revision)) =>
            _semantic_frontier_c(source, cursor, core)
          case Frontier(cursor) if cursor.dailyReviewRetry.nonEmpty =>
            val prior = cursor.dailyReviewRetry.get.value
            NativeReviewAttempt.configurationStopC(prior.binding, prior.outcome).flatMap(_ =>
              _wait_cursor_c(cursor, NativeReviewAttempt.summary(prior)))
          case Frontier(cursor) =>
            _review_followup_input(cursor).flatMap(_._2.result.value.reviewFollowup)
              .flatMap(_.suites) match {
              case None => _frontier_c(source, cursor, core)
              case Some(suites) => for {
                saved <- _review_followup_validation_c(source, cursor, suites, core)
                result <- F.waitC(saved.validation.record, "Missing review validation selected",
                  "Ordinary Advance runs the registered missing TestOnly check and then requires independent review of the complete issued scope.")
                  .flatMap(_after_native_c(source, cursor, _, core))
              } yield result
            }
        }
      } yield wire

    private def _human_output_c(source: H.Source, findings: N.State, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      val extendedOffer = (source.controller.canHoldPhaseRepair || source.stepEvidenceGaps.nonEmpty) && source.session.current.suspension.exists(
        _.continuationIdentity.value == H.identity(source).value)
      val result = if (source.session.current.suspension.nonEmpty && !extendedOffer) for {
        reader <- source.session.storage.bindDecisionC(H.completionOperation, H.inputCodec)
        question <- reader.loadC(H.identity(source))(using core.executionContext).flatMap(
          _.map(Consequence.success).getOrElse(F.invalid("pending ordered Human question is absent")))
        output <- NativeWorkflowOperationOutput.goalHumanC(question, core)
      } yield output else _human_port_c.flatMap(_.advanceC(source, core))
      result.map(NativeWorkflowOperationOutput.withFindingRecording(_, findings))
    }

    private def _compile_repair_origin(step: String, candidate: GoalPhaseNativeCandidate.Saved,
      validation: GoalPhaseNativeValidation.Saved, route: Restore.Route): Option[Restore.Origin] =
      Option.when(DeterministicRepair.compilerLocators(validation.payload).nonEmpty)(
        Restore.Origin(step, route, candidate, validation))

    /** A repair without a provider record was made by the caller. */
    private def _repair_route(progress: Option[ProgramRepair.Progress]): Restore.Route =
      progress.filter(_.completedClaude.isEmpty).fold[Restore.Route](Restore.Route.Caller) { value =>
        // Parts of one repair can come from both. The free allowance then has seen the failure as well.
        val providers = (value.attempt +: value.units).flatMap(_.outcome.flatMap(_.evidence))
          .flatMap(_.hcursor.get[String]("ai.execution.provider").toOption)
        if (providers.nonEmpty && providers.forall(_ == "ollama")) Restore.Route.Local else Restore.Route.Free
      }

    /** The latest repair of a compile failure, while its failed check is the frontier. */
    private def _failed_compile_repair(cursor: Cursor):
      Option[(Restore.Origin, GoalPhaseNativeCandidate.Saved, GoalPhaseNativeValidation.Saved)] = for {
      origin <- cursor.compileRepairOrigin
      (step, candidate, validation) <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
      if cursor.controller.stage == O.Stage.Repair && cursor.from == validation.record && step.identity == origin.step &&
        origin.validation.record.revision.value < candidate.record.revision.value &&
        origin.validation.payload.candidate.head == validation.payload.candidate.head &&
        origin.validation.payload.candidate.tree != validation.payload.candidate.tree &&
        GoalPhaseNativeValidation.repairable(validation.payload) &&
        ScalaLintRepair.ordinary(origin.candidate, origin.validation, candidate.record) &&
        ScalaLintRepair.ordinary(candidate, validation, cursor.from)
    } yield (origin, candidate, validation)

    private def _compile_repair_ineffective(origin: Restore.Origin, validation: GoalPhaseNativeValidation.Saved,
      paths: Vector[String]): Boolean =
      Restore.reduced(origin.validation.payload, validation.payload,
        paths.map(path => d.target.root.resolve(path).toString).toSet).contains(false)

    private def _compile_repairs_reverted(cursor: Cursor): Vector[Restore.Route] =
      cursor.validation.flatMap(saved => cursor.compileRepairsReverted.get(saved.record.revision.value.toString))
        .getOrElse(Vector.empty)

    /** Every compile failure passes through the local tools once. An edit that an
      * older version took back leaves the check of the edited source, so there it does not. */
    private def _compile_tools_open(cursor: Cursor, step: String): Boolean =
      !cursor.deterministicRepairs.contains(step) || !cursor.deterministicRestored.contains(step) &&
        cursor.validation.exists(saved => DeterministicRepair.compilerLocators(saved.payload).nonEmpty)

    private def _remaining_compiler_diagnostic_progress(cursor: Cursor): Boolean = {
      val eligible = for {
        (step, candidate, validation) <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
        if cursor.controller.stage == O.Stage.Repair && !cursor.deterministicRestored.contains(step.identity)
        applied <- cursor.deterministicRepairs.get(step.identity)
        tool = cursor.diagnosticApplications.get(_repair_apply_reference(applied.value.transaction))
        (_, previous) <- cursor.compilerOriginals.get(step.identity)
        _ <- DeterministicRepair.failedRevalidation(applied, cursor.from, candidate, validation)
        if diagnosticToolProgress(tool, previous.payload, validation.payload)
      } yield ()
      eligible.nonEmpty
    }

    private def _frontier_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      val selected = cursor.decisioncontext.flatMap(_.deliveryRoute)
        .orElse(source.started.receipt.payload.value.managedDependencyRoute).filter(_.temporary.nonEmpty)
      selected.filter(_ => Set(O.Stage.Implementation, O.Stage.Repair)(cursor.controller.stage)) match {
        case None => _prepared_frontier_c(source, cursor, core)
        case Some(route) => for {
          policy <- d.managedDevelopment.map(Consequence.success).getOrElse(F.invalid("temporary dependency owner is absent"))
          previouslyready <- ManagedDevelopmentRuntime.temporaryReadyC(core, policy, source.current.identity.value, route.edge.identity)
          prepared <- DependencyDevelopmentDelivery.prepareRouteC(route, policy, source.current.identity.value,
            cursor.controller.plan.phase, core)
          // Commit preparation before issuing any later work that could fail.
          result <- if (prepared.temporaryOwner.nonEmpty && previouslyready) _prepared_frontier_c(source, cursor, core)
            else if (prepared.temporaryOwner.nonEmpty) F.waitC(cursor.from, "Temporary dependency prepared",
              "The exact owned worktree and retire-after-sync intent are retained. Continue ordinary Advance; no semantic work has been issued yet.")
            else ManagedDevelopmentRuntime.temporaryWaitReasonC(core, policy, source.current.identity.value, route.edge.identity)
              .flatMap(reason => F.waitC(cursor.from, "Temporary dependency preparation is unresolved", reason))
        } yield result
      }
    }

    private def _prepared_frontier_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      if (_alternative_stop(cursor).nonEmpty) _wait_cursor_c(cursor, _alternative_stop(cursor).get)
      else if (cursor.controller.awaitingHeldPhaseDeferral) _wait_cursor_c(cursor, O.repairWindowHeldMessage)
      else _failed_compile_repair(cursor) match {
        case None => _evaluated_frontier_c(source, cursor, core)
        case Some((origin, candidate, validation)) => Restore.changesC(core, origin, candidate).flatMap {
          case Some(changes) if _compile_repair_ineffective(origin, validation, changes.map(_.path.value)) =>
            Restore.unchangedC(core, changes).flatMap {
              case false => _evaluated_frontier_c(source, cursor, core)
              case true => Restore.restoreC(source, d, core, cursor.from, origin, candidate, validation, changes).flatMap { saved =>
                F.waitC(saved.record, "Ineffective compile repair taken back",
                  "The edit (" + origin.route.wire + ") did not reduce the compiler errors. Its check remains in history.")
                  .flatMap(_after_native_c(source, cursor, _, core))
              }
            }
          case _ => _evaluated_frontier_c(source, cursor, core)
        }
      }
    }

    private def _active_reserved_alternative(cursor: Cursor): Option[ReservedAlternative] =
      cursor.reservedAlternative.filter(value => cursor.controller.plan.steps.lift(cursor.controller.cursor)
        .exists(_.identity == value.step))

    /** Do not infer progress from a completed worker or from a changed status. */
    private def _alternative_stop(cursor: Cursor): Option[String] = _active_reserved_alternative(cursor).flatMap { value =>
      val state = cursor.controller
      val binding = value.attempt.intent.binding
      val proposal = value.attempt.outcome.flatMap(_.proposal)
      val candidate = cursor.candidate.flatMap(_.payload.candidate)
      val changed = candidate.exists(_.tree != binding.candidate.tree)
      val freshchecks = cursor.validation.exists(saved => candidate.contains(saved.payload.candidate) && changed &&
        value.attempt.intent.sourceRevision.toLongOption.exists(saved.record.revision.value > _) &&
        saved.payload.selected == value.checks && saved.payload.outcome.contains("passed") &&
        saved.payload.receipts.size == value.checks.size && saved.payload.admissionFailures.isEmpty &&
        saved.payload.stopped.isEmpty && saved.payload.uncertainties.isEmpty &&
        GoalPhaseNativeValidation.successful(saved.payload.receipts, saved.payload.selected))
      if (state.stage == O.Stage.Repair && state.generation != value.generation)
        Some("The selected repair did not establish progress; another automatic repair is not authorized.")
      else if (state.stage == O.Stage.Validation && candidate.nonEmpty && !changed)
        Some("The selected repair produced no changed candidate; the original findings remain open.")
      else if (Set(O.Stage.Review, O.Stage.Closing)(state.stage) && !freshchecks)
        Some("The selected repair requires fresh complete original checks on its changed candidate.")
      else if (state.stage == O.Stage.Closing) {
        val reviewed = cursor.lastresult.exists { case (request, result) =>
          request.kind == "ReviewStep" && request.candidate == candidate &&
            cursor.validation.exists(saved => request.checksReceipt.contains(_provider_validation_reference(saved))) &&
            result.result.value.outcome == "accept"
        }
        val open = cursor.issues.toVector.flatMap(_.issues).filter(i => i.step == value.step &&
          i.repository == state.plan.repository && GoalPhaseFixIssues.unresolved(i)).map(_.identity)
        val measured = cursor.issues.nonEmpty && proposal.exists(p => open.forall(value.existingIssues.contains) &&
          open.count(value.baselineIssues.contains).toLong <= p.progress.target)
        Option.when(!reviewed || !measured)("Fresh independent review has not established the selected repair's promised progress.")
      } else None
    }

    private def _evaluated_frontier_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      val recording = _recording_source(source, cursor)
      // A tool edit that repaired its compile failure stays when a later check fails.
      DeterministicRepair.rollbackContext(cursor.controller, cursor.from, cursor.candidate, cursor.validation,
            cursor.deterministicRepairs, cursor.deterministicRestored).filter { case (_, applied, candidate, _) =>
              candidate.payload.sourceRevision == applied.record.revision.value.toString &&
                cursor.compileRepairOrigin.isEmpty && !_remaining_compiler_diagnostic_progress(cursor)
            } match {
      case Some((_, applied, candidate, validation)) =>
        DeterministicRepair.rollbackC(source, d, core, cursor.from, applied, candidate, validation).flatMap { saved =>
          F.waitC(saved.record, "Deterministic rollback recorded", "The revalidation outcome remains in history.")
            .flatMap(_after_native_c(source, cursor, _, core))
        }
      case None => if (Set(O.Stage.Review, O.Stage.PhaseReview, O.Stage.Closing, O.Stage.PhaseClosing)(cursor.controller.stage) &&
          !GoalPhaseQualification.satisfied(d, cursor.controller, cursor.validation, core, cursor.releasecommitreceipt))
        _wait_cursor_c(cursor, "Required qualification is not bound to these checks. Existing review/check history is preserved; reconcile through the existing freshness/continuation owner before selecting a new candidate. No old review is rebound or accepted as qualification.")
      else if (cursor.developmentReconstructionAnswer.exists(answer =>
          Set("AdoptDevelopmentReconstruction", "KeepCurrentRequirements")(answer._1)))
        _select_development_c(source, cursor, core)
      else if (cursor.developmentReconstruction.exists(saved => saved.payload.humanAnswer.nonEmpty &&
          saved.payload.assessment.uncertainEffects.nonEmpty))
        cursor.developmentReconstruction match {
          case Some(saved) => _wait_cursor_c(cursor, "The development requirements choice is retained; unresolved native effects remain: " +
            saved.payload.assessment.uncertainEffects.mkString("; "))
          case None => F.invalid("development reconstruction disappeared from the selected frontier")
        }
      else if (cursor.controller.stage == O.Stage.Validation && (cursor.prerequisiteRecovery.nonEmpty ||
          cursor.prerequisiteWaitSource.nonEmpty || cursor.prerequisiteUnknownDirection.nonEmpty) ||
          cursor.sourceHistoryAutomatic.nonEmpty || cursor.sourceHistoryNormalization.nonEmpty || cursor.sourceHistoryNormalizationContinuation.nonEmpty ||
          cursor.candidateObservation.nonEmpty || cursor.wholePhaseCandidateRecovery.nonEmpty) _dispatch_c(source, cursor, core)
      else if (N.eligible(recording) && d.journalPolicy.nonEmpty) {
        if (cursor.findings.pending.size > 256) _wait_cursor_c(cursor,
          "The accumulated recording batch exceeds the bounded 256-item input. All pending observations are retained; no subset is recorded.")
        else GoalPhaseNativeJournalFinding.advanceC(recording, d, core, acknowledgement).flatMap(value =>
          F.waitC(value.record, "Automatic Finding recording", "Actual Journal Finding intent/result is retained.")
            .flatMap(_after_native_c(source, cursor, _, core)))
      }
      else if (N.eligible(recording)) N.selectC(recording, d).flatMap {
        case Left(reason) => _wait_cursor_c(cursor, reason)
        case Right(request) => _recording_port.advanceC(recording, request, core)
      }
      else if (cursor.findings.pending.nonEmpty && !N.awaitsPhaseAcceptance(recording) && !N.awaitsCurrentStepAcceptance(recording) && Set(O.Stage.Implementation, O.Stage.PhaseInspection,
          O.Stage.PhaseClosing)(cursor.controller.stage)) F.invalid("pending observations cross the completed Step or Phase recording frontier")
      else if (cursor.controller.stage == O.Stage.Closing && cursor.closureSource.contains(cursor.from) &&
          cursor.from.revision.value < source.current.revision.value)
        _dispatch_c(source, cursor, core)
      else _document_frontier_c(source, cursor, core)
      }
    }

    private def _document_frontier_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      selected <- cursor.documents match {
        case Some(documents) if cursor.controller.stage != O.Stage.Decision && cursor.controller.stage != O.Stage.Closed =>
          GoalPhaseNativeDocumentPlan.advanceC(source, d, core, cursor.from, cursor.controller, documents,
            cursor.lastresult.nonEmpty, cursor.documentInventoryRevision)
        case _ => Consequence.success(Option.empty[GoalPhaseNativeDocumentPlan.Selected])
      }
      result <- selected match {
        case Some(_) => F.sessionC(source.current.identity.value, d, definition, core).flatMap(_advance_session_c(_, core))
        case None => _progress_c(source, cursor, core)
      }
    } yield result

    private def _progress_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = cursor.documents match {
      case Some(documents) if cursor.controller.stage != O.Stage.Decision && cursor.controller.stage != O.Stage.Closed => for {
        saved <- GoalPhaseNativeDocumentProgress.advanceC(source, d, core, cursor.from, cursor.controller,
          documents, cursor.progress, acknowledgement)
        result <- saved match {
          case None => _dispatch_c(source, cursor, core)
          case Some(value) => F.waitC(value.record, "Selected document progress",
            "Actual File intent/result is retained; the owning Port reconstructs its outcome before dispatch.")
            .flatMap(_after_native_c(source, cursor, _, core))
        }
      } yield result
      case _ => _dispatch_c(source, cursor, core)
    }

    private def _dispatch_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      (if (cursor.dependencyChain.historicalPhase.nonEmpty ||
          Set(O.Stage.Review, O.Stage.PhaseReview, O.Stage.Closing, O.Stage.PhaseClosing)(cursor.controller.stage))
        _dependency_freshness_c(cursor, core) else Consequence.unit).flatMap { _ =>
        if (_strategy_frontier(cursor)) _advance_strategy_c(source, cursor, core)
        else _dispatch_ready_c(source, cursor, core)
      }

    private def _dispatch_ready_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = cursor.controller.stage match {
      case O.Stage.Validation if _source_alignment_rebinding(cursor).nonEmpty => for {
        native <- _prerequisite_recovery_source(source, cursor)
        alignment <- _source_alignment_rebinding(cursor).map(Consequence.success)
          .getOrElse(F.invalid("source alignment rebinding is absent at validation"))
        saved <- Alignment.rebindC(native, alignment, d, core)
        result <- F.waitC(saved.record, "Current dependency artifact applicability retained",
          "The applicable prior artifact or authenticated current-runtime source continuation covers this consumer candidate. Original adoption history is preserved; fresh affected checks and independent review remain required.")
      } yield result
      case O.Stage.Validation if _host_publication_active(cursor) => for {
        selected <- _host_publication_source_c(source, cursor)
        saved <- cursor.hostPublicationDirections.lastOption.map(Consequence.success)
          .getOrElse(F.invalid("active host publication has no selected direction"))
        permit <- HostPublication.permitC(saved, selected, d, core)
        candidate <- cursor.candidate.map(Consequence.success)
          .getOrElse(F.invalid("host publication validation has no candidate"))
        result <- GoalPhaseNativeValidation.advanceC(source, d, core, candidate,
              cursor.controller, acknowledgement, Some(cursor.from), cursor.documentpolicy, N.managementPaths(cursor.findings),
              dependencyChain = Some(cursor.dependencyChain), hostRecovery = Some(permit),
              sourceAlignment = _source_alignment_permit(cursor))
              .flatMap(raw => _after_validation_c(source, cursor, raw, core).map(_invocation_validation(_, raw)))
      } yield result
      case O.Stage.Validation if cursor.prerequisiteWaitSource.exists(p => !p.complete) =>
        cursor.prerequisiteWaitSource.map(Consequence.success)
          .getOrElse(F.invalid("prerequisite wait source is absent at validation"))
          .flatMap(waitSource => W.advanceSourceC(waitSource, d, core, cursor.controller, acknowledgement)
          .flatMap(saved => F.waitC(saved.record, "Revised dependency source captured",
            "The accepted primary candidate is retained; its separate artifact/publication decision still gates checks."))
          .flatMap(result => if (waitSource.direction.direction.target.primaryFailureOrigin.nonEmpty ||
              waitSource.direction.direction.target.publishedOrigin.nonEmpty)
            Consequence.success(result) else _after_native_c(source, cursor, result, core)))
      case O.Stage.Validation if _published_source(cursor).nonEmpty =>
        if (_published_artifact_needed(cursor)) _prerequisite_recovery_source(source, cursor)
          .flatMap(PublishedDependency.artifactTargetC(_, d, core)).flatMap(t => _wait_cursor_c(cursor, PublishedDependency.artifactDescription(t).message))
        else for {
          selected <- _host_publication_source_c(source, cursor)
          failed <- _current_primary_failure_c(source, cursor, core)
          target <- HostPublication.targetForC(selected, failed, d, core)
          result <- _wait_cursor_c(cursor, HostPublication.description(target).message)
        } yield result
      case O.Stage.Validation if cursor.prerequisiteWaitSource.exists(_.direction.direction.target.primaryFailureOrigin.nonEmpty) &&
          _active_primary_repair(cursor).isEmpty &&
          cursor.primaryPublicationDirections.lastOption.forall(_.fact.choice != "AuthorizePrimaryPublicationOnce") => for {
        selected <- _primary_prerequisite_source_c(source, cursor)
        inherited <- B.inheritedPendingC(selected, d, core)
        result <- if (inherited) B.advanceInheritedC(selected, d, core).flatMap(saved =>
          F.waitC(saved.record, "Ordered primary continuation operation retained",
            "The separate operation inherited the authenticated combined source Direction. A later ordinary Advance owns the next operation."))
          else B.describePrimaryC(selected, d, core).flatMap(description => _wait_cursor_c(cursor, description.message))
      } yield result
      case O.Stage.Validation if cursor.prerequisiteRecovery.exists(p => !p.complete) =>
        cursor.prerequisiteRecovery.map(Consequence.success)
          .getOrElse(F.invalid("prerequisite recovery is absent at validation"))
          .flatMap(GoalPhasePrerequisitePublicationRecovery.advanceC(_, d, core, acknowledgement))
          .flatMap(saved => F.waitC(saved.record, "Corrected prerequisite source captured",
            "The approved dependency correction is retained; ordinary validation owns its prerequisite publication."))
          .flatMap(_after_native_c(source, cursor, _, core))
      case O.Stage.Validation if _active_primary_repair(cursor).nonEmpty && cursor.candidate.exists(candidate =>
          candidate.payload.primaryPublicationRepair.nonEmpty && GoalPhaseCommittedStepWork.eligible(cursor.controller, candidate)) =>
        cursor.candidate.map(Consequence.success).getOrElse(F.invalid("committed Step validation has no candidate"))
          .flatMap(GoalPhaseCommittedStepWork.advanceC(source, d, core, cursor.from, cursor.controller, _))
          .flatMap(_ => _wait_cursor_c(cursor, "Actual committed Step work is retained; current checks and independent review remain required."))
          .flatMap(_after_native_c(source, cursor, _, core))
      case O.Stage.Validation if _active_primary_repair(cursor).nonEmpty && cursor.candidate.exists(_.payload.primaryPublicationRepair.nonEmpty) =>
        if (_current_artifact_needed(cursor)) for {
          native <- _prerequisite_recovery_source(source, cursor)
          repair <- _active_primary_repair(cursor).map(Consequence.success)
            .getOrElse(F.invalid("active primary repair is absent at artifact selection"))
          target <- Z.targetC(native, repair, d, core)
          result <- _wait_cursor_c(cursor, Z.description(target).message)
        } yield result
        else if (d.validationPolicy.isEmpty) _wait_cursor_c(cursor, "Selected native check policy is unavailable for the repaired primary candidate.")
        else for {
          native <- _prerequisite_recovery_source(source, cursor)
          saved <- _active_primary_repair(cursor).map(Consequence.success)
            .getOrElse(F.invalid("active primary repair is absent at publication"))
          adoption = _current_artifact_direction(cursor)
          _ <- adoption.fold(Consequence.unit)(direction => Z.currentC(direction.direction.target, core, d))
          mismatches <- _unresolved_publication_mismatches_c(source, cursor, core)
          result <- if (mismatches.nonEmpty) {
            val binding = Alignment.canonicalCapture(native.candidate.payload).map(c => GoalPhaseDependencySourceRevision.bindingOf(c))
            _wait_cursor_c(cursor, Alignment.message + " Binding " + binding.map(_.identity).getOrElse("") +
              " selects " + binding.map(_.root).getOrElse("") + "; configured targets: " + mismatches.map(m =>
                m.target.identity + "@" + m.target.workspace + "=" + m.actualRoot).mkString(", "))
              .map(_.copy(condition = Some("dependency-publication-source-mismatch")))
          } else for {
            permit <- A.permitC(saved, native, cursor.primaryPublicationAuthority, d, core)
            result <- permit.route match {
              case A.PublicationRoute.MissingAuthority => A.publicationTargetC(native, saved.fact.failure, Some(saved), d, core)
                .flatMap(target => _wait_cursor_c(cursor, A.description(target).message))
              case A.PublicationRoute.FirstFailureSuccessor | A.PublicationRoute.OrdinaryPrerequisite =>
                cursor.candidate.map(Consequence.success).getOrElse(F.invalid("primary repair validation has no candidate"))
                  .flatMap(candidate => GoalPhaseNativeValidation.advanceC(source, d, core, candidate,
                    cursor.controller, acknowledgement, Some(cursor.from), cursor.documentpolicy, N.managementPaths(cursor.findings),
                    dependencyChain = Some(cursor.dependencyChain), existingArtifactAdoption = adoption.map(_.adoption).orElse(saved.fact.failure.artifactAdoption),
                    primaryRepairPublication = permit.successor, sourceAlignment = _source_alignment_permit(cursor)))
                  .flatMap(raw => _after_validation_c(source, cursor, raw, core).map(_invocation_validation(_, raw)))
            }
          } yield result
        } yield result
      case O.Stage.Review => for {
        selected <- _review_completion_source_c(cursor)
        saved <- selected.fold(Consequence.success(Option.empty[Q.Saved]))(Q.advanceC(source, d, core, _))
        wire <- saved match {
          case None => _semantic_frontier_c(source, cursor, core)
          case Some(value) => F.waitC(value.record, "Original independent review conditions completed", Q.message(value.payload))
            .flatMap(_after_native_c(source, cursor, _, core))
            .map(result => result.copy(message = Q.message(value.payload) + " " + result.message))
        }
      } yield wire
      case O.Stage.Repair | O.Stage.Decision if _toolchain_failure(cursor).nonEmpty =>
        _toolchain_retry_c(source, cursor, core)
      case O.Stage.Repair | O.Stage.Decision if GoalPhaseStepFixCheckSuppression.configuration(d).nonEmpty &&
          _fix_check_resumption(cursor).nonEmpty =>
        _resume_suppressed_fix_check_c(source, cursor, core)
      case O.Stage.Repair if (if (cursor.controller.releaseRepairActive) GoalPhaseFixCheckDeferral.configuration(d)
          else GoalPhaseStepFixCheckSuppression.configuration(d)).nonEmpty &&
          cursor.validation.exists(saved => GoalPhaseNativeValidation.failedOnlyFixCheck(saved.payload)) =>
        _wait_cursor_c(cursor, "The retained FixCheck failure remains recorded. FixCheck is disabled; no new repair is issued for that check.")
      case O.Stage.Repair if cursor.nativeProgramRepair.nonEmpty =>
        _general_repair_c(source, cursor, core, reason => _semantic_frontier_c(source, cursor, core, reason))
      case O.Stage.Repair if cursor.strategicAttempt.nonEmpty =>
        _semantic_frontier_c(source, cursor, core)
      case O.Stage.Repair if _active_reserved_alternative(cursor).exists(_.generation == cursor.controller.generation) =>
        _semantic_frontier_c(source, cursor, core)
      case O.Stage.Repair if _has_provider_decline(cursor) =>
        _semantic_frontier_c(source, cursor, core)
      case O.Stage.Repair if cursor.stepTestReportRepair.nonEmpty =>
        _general_repair_c(source, cursor, core, reason => _semantic_frontier_c(source, cursor, core, reason))
      case O.Stage.Repair if _repair_planning(cursor, "RepairStep").nonEmpty =>
        _semantic_frontier_c(source, cursor, core, _diagnostic_fallback(cursor).map(_.value.summary))
      case O.Stage.Repair if cursor.lastresult.exists { case (review, returned) =>
          review.kind == "ReviewStep" && returned.result.value.advisorySelection.nonEmpty
        } =>
        _semantic_frontier_c(source, cursor, core)
      case O.Stage.Repair =>
        def _local_tools_(fallback: => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]) =
          _diagnostic_fallback(cursor) match {
            case Some(saved) => fallback.map(value =>
              value.copy(message = "Scala diagnostic repair (" + saved.value.summary + "). " + value.message))
            case None => ScalaMetalsProcess.repairC(source, cursor.from, cursor.controller, cursor.candidate, cursor.validation,
              cursor.deterministicRepairs.keySet.filterNot(_compile_tools_open(cursor, _)), core, d, fallback, _after_native_c(source, cursor, _, core),
              remainingAfterMetals = _remaining_compiler_diagnostic_progress(cursor),
              protectedPlanningPaths = _protected_repair_planning_paths(cursor))
          }
        def _deterministic_(fallback: => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]) =
          _prepared_compiler_rule_c(source, cursor, core).flatMap {
          case Some((step, transaction)) => for {
            semantic <- cursor.controller.next match {
              case value: O.Semantic => Consequence.success(value)
              case _ => F.invalid("compiler correction has no current RepairStep")
            }
            review <- _review_context_c(cursor, semantic.key.kind.toString)
            failure <- _check_failure_context_c(cursor, semantic.key.kind.toString)
            publication <- _publication_failure_context_c(cursor, semantic.key.kind.toString)
            input <- _request(source, cursor, semantic, review, failure, publication)
            saved <- cursor.validation.map(Consequence.success).getOrElse(F.invalid("Compiler correction lost its retained validation"))
            _ <- if (failure.exists(_.validation == saved.payload)) Consequence.unit
              else F.invalid("Compiler correction crosses its retained validation")
            decision <- GoalPhaseStrategicTaskDesign.selectPreparedCompiler(input, transaction, saved.record.revision.value.toString)
              .fold(F.invalid, Consequence.success)
            result <- _apply_compiler_rule_c(source, cursor, core, step, transaction, decision)
          } yield result
            case None => ScalaLintRepair.attemptC(source, d, core, cursor.from, cursor.controller,
              cursor.candidate, cursor.validation, cursor.deterministicRepairs, cursor.lastresult, cursor.issues).flatMap {
              case Some(saved) =>
                _record_diagnostic_bypass(source, cursor, core, saved)
                F.waitC(saved.record, "Deterministic source correction observed", "Continue using the retained file update outcome.")
                  .flatMap(_after_native_c(source, cursor, _, core))
              case None => fallback
            }
          }
        def _semantic_(reason: Option[String]) = _semantic_frontier_c(source, cursor, core, reason)
        def _general_(reason: Option[String]) = _general_repair_c(source, cursor, core, fallback => _semantic_(fallback.orElse(reason)))
        def _legacy_compiler_runner_ = WorkflowAiDispatch.selectTypedRunner(core).toOption.exists(selection => !selection._2) &&
          !WorkflowAiDispatch.goalRoutingRequired(core)
        def _bounded_or_general_ =
          if (BoundedCompilerSupport.hasRetainedAttempt(cursor) ||
              (BoundedCompilerSupport.preferred(cursor) && _legacy_compiler_runner_))
            BoundedCompilerSupport.executeC(source, cursor, core, d, _semantic_, _after_native_c(source, cursor, _, core))
          else _general_(None)
        val compiler = cursor.validation.exists(saved => DeterministicRepair.compilerLocators(saved.payload).nonEmpty)
        val retaineddiagnostic = cursor.diagnosticTool.exists(saved => java.util.Objects.equals(saved.record, cursor.from))
        if (retaineddiagnostic || _remaining_compiler_diagnostic_progress(cursor) ||
            compiler && _diagnostic_fallback(cursor).nonEmpty) _local_tools_(_bounded_or_general_)
        else if (BoundedCompilerSupport.hasRetainedAttempt(cursor))
          _bounded_or_general_
        else if (compiler) _deterministic_(_local_tools_(_bounded_or_general_))
        else _local_tools_(_general_repair_c(source, cursor, core, reason => _deterministic_(_semantic_(reason))))
      case O.Stage.Implementation => _semantic_frontier_c(source, cursor, core)
      case O.Stage.Triage | O.Stage.PhaseReview => _semantic_frontier_c(source, cursor, core)
      case O.Stage.InspectCandidate | O.Stage.PhaseInspection =>
        if (cursor.developmentReconstruction.exists(saved => saved.record == cursor.from && saved.payload.stagedPrimary.nonEmpty))
          _wait_cursor_c(cursor, "Use the existing canonical dependency source adoption before continuing validation from the staged index.")
        else if (cursor.sourceHistoryAutomatic.nonEmpty) for {
          selected <- cursor.sourceHistoryAutomatic.map(Consequence.success)
            .getOrElse(F.invalid("automatic source history selection is absent"))
          observed <- T.reconcileC(source, d, core, selected, cursor.controller, acknowledgement)
          result <- if (observed.succeeded) observed.reconciliation.outcome.map(Consequence.success)
            .getOrElse(F.invalid("successful automatic reconciliation has no outcome"))
            .flatMap(outcome => F.waitC(observed.record, "Automatic source-history reconciliation",
              "Actual " + outcome + " retained separately; the original UNKNOWN remains unchanged."))
            .flatMap(_after_native_c(source, cursor, _, core))
          else if (observed.failed) for {
            diagnostic <- observed.reconciliation.diagnostic.map(Consequence.success)
              .getOrElse(F.invalid("failed automatic reconciliation has no diagnostic"))
            result <- F.waitC(observed.record, "Automatic source-history reconciliation failed",
              diagnostic).flatMap(_after_native_c(source, cursor, _, core))
          } yield result
          else F.waitC(observed.record, "Automatic source-history reconciliation stopped", observed.reconciliation.diagnostic.getOrElse(
            "Reconciliation writer termination is unconfirmed; no automatic retry or new question follows."))
        } yield result
        else if (cursor.sourceHistoryNormalization.nonEmpty) for {
          selected <- cursor.sourceHistoryNormalization.map(Consequence.success)
            .getOrElse(F.invalid("source history normalization selection is absent"))
          observed <- GoalPhaseSourceHistoryNormalization.reconcileC(source, d, core, selected, acknowledgement)
          result <- if (observed.succeeded) observed.observation.outcome.map(Consequence.success)
            .getOrElse(F.invalid("successful source history normalization has no outcome"))
            .flatMap(outcome => F.waitC(observed.record, "Same-authority source-history normalization",
            "Actual " + outcome + " retained separately from the original UNKNOWN."))
            .flatMap(_after_native_c(source, cursor, _, core))
            else F.waitC(observed.record, "Source-history normalization stopped", observed.observation.diagnostic.getOrElse(
              "Reconciliation writer termination is unconfirmed; no automatic retry or new question follows."))
        } yield result
        else if (cursor.controller.stage == O.Stage.InspectCandidate && d.candidatePaths.isEmpty ||
            cursor.controller.stage == O.Stage.PhaseInspection && d.phaseValidationPolicy.isEmpty && cursor.wholePhaseCandidateRecovery.isEmpty)
          _wait_cursor_c(cursor, "Native candidate inspection is not installed; selected work and Phase remain open.")
        else cursor.dependencySourceDirection.filter(direction =>
          cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == direction.target.step))
          .fold(Consequence.success(Option.empty[GoalPhaseDependencySourceRevision.ScopeSuccessor]))(direction =>
            GoalPhaseDependencySourceRevision.scopeC(direction, cursor.dependencyApprovals, d, cursor.consumptionDirection))
          .flatMap { scope =>
            val step = cursor.controller.plan.steps.lift(cursor.controller.cursor).map(_.identity)
            val binding = cursor.dependencySourceDirection.filter(direction => step.contains(direction.target.step))
              .map(direction => GoalPhaseDependencySourceRevision.bindingOf(direction, scope))
              .orElse(cursor.dependencyAdmission.filter(a => step.contains(a.binding.step)).map(_.binding))
            val suppression = GoalPhaseStepFixCheckSuppression.configuration(d).flatMap(_ =>
              cursor.controller.plan.steps.lift(cursor.controller.cursor).map(selected =>
                GoalPhaseStepFixCheckSuppression.omitted(selected.checks, d.validationPolicy.toVector.flatMap(_.checks))))
            val preflight = binding.fold(Consequence.unit) { value => for {
              primary <- GoalPhaseNativeValidation.selectedChecksC(d, cursor.controller.plan, step,
                stepFixCheckSuppression = suppression)
              _ <- GoalPhaseNativeDependencyValidation.bindingChecksC(primary, value)
            } yield () }
            preflight.flatMap(_ => GoalPhaseNativeCandidate.advanceC(source, d, core, cursor.from, cursor.controller, acknowledgement,
          runValidation = false, documentPolicy = cursor.documentpolicy,
          recordingPaths = N.managementPaths(cursor.findings), completedCandidates = cursor.completedCandidates,
          sourceHistoryRecovery = cursor.sourceHistoryContinuation, candidateObservation = cursor.candidateObservation,
          sourceHistoryNormalization = cursor.sourceHistoryNormalizationContinuation,
          reconstructionPrefixReuse = cursor.reconstructionPrefixReuse,
          candidateObservationContinuation = cursor.candidateObservationContinuation,
          wholePhaseCandidateRecovery = cursor.wholePhaseCandidateRecovery,
          dependencyAdmission = if (cursor.dependencySourceDirection.exists(direction =>
            cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == direction.target.step))) None else cursor.dependencyAdmission.filter(a =>
            cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == a.binding.step)),
          dependencyChain = Some(cursor.dependencyChain), dependencySourceDirection = cursor.dependencySourceDirection.filter(direction =>
            cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(_.identity == direction.target.step)),
          dependencySourceScope = scope, primaryRepair = _active_primary_repair(cursor), repairWindow = cursor.repairWindow))
          }
          .flatMap(_after_native_c(source, cursor, _, core))
      case O.Stage.PhaseValidation if GoalPhaseFixCheckDeferral.configuration(d).nonEmpty && cursor.validation.isEmpty &&
          cursor.controller.phaseFixCheckDeferral.isEmpty &&
          GoalPhaseFixCheckDeferral.configuredOmitted(d, cursor.controller).nonEmpty && cursor.candidate.exists(value =>
            value.record == cursor.from || _completed_release_dependency(cursor).contains(cursor.from)) &&
          (d.phaseDependencyValidation.isEmpty || cursor.dependencyChain.activePhaseCapture.nonEmpty ||
            cursor.dependencyChain.historicalPhase.nonEmpty) => for {
        omitted <- Consequence.success(GoalPhaseFixCheckDeferral.configuredOmitted(d, cursor.controller))
        candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Phase FixCheck deferral has no candidate"))
        configuration <- GoalPhaseFixCheckDeferral.configuration(d).map(Consequence.success)
          .getOrElse(F.invalid("Phase FixCheck deferral has no host policy"))
        target <- GoalPhaseFixCheckDeferral.targetC(source, cursor.from, cursor.controller, candidate, core,
          configured = true, completedReleaseDependency = _completed_release_dependency(cursor), omitted = omitted)
        _ <- GoalPhaseFixCheckDeferral.remainingChecksC(d, cursor.controller, omitted)
        _ <- _append_phase_fix_check_deferral_c(source, cursor, core, GoalPhaseFixCheckDeferral.configuredDirection(
          target, configuration, omitted))
        fallback <- _wait_cursor_c(cursor, "Whole-Phase FixCheck was deferred by the Phase host setting.")
        result <- _after_native_c(source, cursor, fallback, core)
      } yield result
      case O.Stage.Validation if cursor.validation.isEmpty && cursor.controller.stepFixCheckSuppression.isEmpty &&
          !cursor.from.causation.value.startsWith("ordered-qualification-selected:") &&
          GoalPhaseStepFixCheckSuppression.configured(d, cursor.controller).nonEmpty => for {
        selected <- GoalPhaseStepFixCheckSuppression.configured(d, cursor.controller).map(Consequence.success)
          .getOrElse(F.invalid("Step FixCheck selection is absent"))
        candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Step FixCheck selection has no candidate"))
        _ <- GoalPhaseNativeValidation.stepFixCheckUnstartedC(source, core, cursor.from, cursor.controller.stepValidationChecks.size)
        state <- cursor.controller.suppressStepFixCheckC(selected.omitted)
        _ <- GoalPhaseNativeValidation.selectedChecksC(d, cursor.controller.plan, Some(selected.step),
          stepFixCheckSuppression = state.stepFixCheckSuppression).flatMap(checks =>
          if (checks.nonEmpty) Consequence.unit else F.invalid("Step FixCheck is disabled and no other check was selected"))
        _ <- GoalPhaseNativeValidation.preconditionsC(source, d, core, candidate, state, Some(cursor.from),
          cursor.documentpolicy, N.managementPaths(cursor.findings), Some(cursor.dependencyChain))
        saved <- GoalPhaseStepFixCheckSuppression.appendC(source, d, core, cursor.from, cursor.controller, selected)
        waiting <- F.waitC(saved._1, "Step FixCheck deferred", "The host disabled FixCheck; the remaining selected checks stay required.")
        result <- _after_native_c(source, cursor, waiting, core)
      } yield result
      case O.Stage.Validation if cursor.from.causation.value.startsWith(GoalPhaseReviewFollowup.causePrefix) =>
        cursor.candidate.map(candidate => _run_validation_c(source, cursor, core, candidate))
          .getOrElse(F.invalid("Review follow-up has no retained candidate"))
      case O.Stage.Validation | O.Stage.PhaseValidation =>
        if (GoalPhaseQualification.configured(d, cursor.controller).nonEmpty &&
            !cursor.from.causation.value.startsWith("ordered-qualification-selected:") && cursor.validation.isEmpty)
          _wait_cursor_c(cursor, "Finite qualification selection required before any check intent. Use describeGoalPhaseQualification and selectGoalPhaseQualification for this exact current candidate. No check, review or closure has been accepted.")
        else if (cursor.candidate.exists(candidate => GoalPhaseCommittedStepWork.eligible(cursor.controller, candidate)))
          cursor.candidate.map(Consequence.success).getOrElse(F.invalid("committed Step work has no candidate"))
            .flatMap(GoalPhaseCommittedStepWork.advanceC(source, d, core, cursor.from, cursor.controller, _))
            .flatMap(_ => _wait_cursor_c(cursor, "Actual committed Step work is retained; current checks and independent review remain required."))
            .flatMap(_after_native_c(source, cursor, _, core))
        else if ((if (cursor.controller.stage == O.Stage.PhaseValidation) d.phaseValidationPolicy else d.validationPolicy).isEmpty)
          _wait_cursor_c(cursor, "Actual candidate is retained; selected native check policy remains unavailable.")
        else if (cursor.controller.stage == O.Stage.PhaseValidation && d.phaseDependencyValidation.nonEmpty &&
            cursor.dependencyChain.activePhaseCapture.isEmpty && cursor.dependencyChain.historicalPhase.isEmpty) for {
          selected <- cursor.releaseDependency.map(p => Consequence.success(p.source))
            .getOrElse(_release_dependency_source_c(source, cursor))
          result <- R.advanceC(selected, d, core, acknowledgement).flatMap(_after_native_c(source, cursor, _, core))
        } yield result
        else cursor.candidate.map(candidate => _advance_validation_c(source, cursor, core, candidate))
          .getOrElse(F.invalid("selected checks have no actual current candidate"))
      case O.Stage.Closing if CompletionRecords.selected(d.completionRecords, "step",
          cursor.controller.plan.steps(cursor.controller.cursor).identity).isEmpty &&
          cursor.candidate.exists(GoalPhaseCommittedStepWork.closingEligible(cursor.controller, _)) => for {
        original <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("committed Step work has no candidate"))
        saved <- GoalPhaseCommittedStepWork.advanceClosingC(source, d, core, cursor.from, cursor.controller, original)
        resolved = saved.payload.committedWork.flatMap(_.upstream).toVector.flatMap(_.resolved)
        waiting <- _wait_cursor_c(cursor, "Accepted checks and review contained no Step change. The actual committed Step work is retained; " +
          "current checks and independent review of its complete diff remain required." +
          (if (resolved.isEmpty) "" else " The merge also changed " + resolved.size +
            " paths outside Step ownership relative to both parents; Step review does not cover them."))
        result <- _after_native_c(source, cursor, waiting, core)
      } yield result
      case O.Stage.Closing if source.current.revision == cursor.from.revision && _unrecorded_commit_c(source, cursor, core).isSuccess =>
        _adopt_unrecorded_commit_c(source, cursor, core)
      case O.Stage.Closing => if (d.closureInstallation.isEmpty)
        _wait_cursor_c(cursor, "Selected checks and review are retained; Step closure remains unavailable.")
        else for {
          closed <- GoalPhaseNativeClosure.advanceC(source, d, core, cursor.from, cursor.controller, acknowledgement,
            () => _dependency_freshness_c(cursor, core), cursor.candidate,
            beforeNewCommit = cursor.validation.flatMap(_.payload.admissionReuse).map { reuse =>
              (index: String, paths: Vector[String]) => cursor.candidate.map(Consequence.success)
                .getOrElse(F.invalid("retained Admission check reuse has no current Step candidate for closure"))
                .flatMap(candidate => GoalPhaseAdmissionResumeCandidate.closureC(d, core, candidate,
                  cursor.controller, reuse.proof, index, paths))
            })
          wire <- closed match {
            case None => for {
              input <- GoalPhaseNativeClosure.inputC(cursor.from, cursor.controller, cursor.candidate)
              context <- NativeAuthorityContext.stepC(core, input)
              waiting <- _wait_cursor_c(cursor, "Actual Step commit authority is unavailable; the selected Step and Phase remain open.")
            } yield waiting.copy(authorityContext = Some(context))
            case Some(value) if value.payload.commit.isEmpty => for {
              message <- value.payload.check match {
                case Some(check) if check.findings.nonEmpty => Consequence.success(
                "Paths: " + check.eofPaths.mkString(", ") + ". " + check.findings.mkString("; ") +
                  ". " + value.payload.hygiene.map(h => "mode=" + h.mode + "; " + h.diagnostic + ". ").getOrElse("") +
                  "Correct selected staged content before the next ordinary Advance.")
                case _ => GoalPhaseNativeClosure.waitMessageC(source, d, core, cursor.from, cursor.controller)
              }
              waiting <- F.waitC(value.record, if (value.payload.check.exists(_.findings.nonEmpty))
                "Selected Step index check failed" else "Selected Step commit remains open", message)
            } yield NativeWorkflowOperationOutput.withFindingRecording(waiting, cursor.findings)
            case Some(value) => _wait_cursor_c(cursor, "Actual ordered Step commit is retained; whole-Phase closure remains unfinished.")
              .flatMap(_after_native_c(source, cursor, _, core)).map(result => result.copy(message = result.message +
                value.payload.hygiene.map(h => " Commit hygiene mode=" + h.mode + "; " + h.outcome + ": " + h.diagnostic + ".").getOrElse("")))
          }
        } yield wire
      case O.Stage.PhaseClosing if (N.phasePaths(cursor.findings).nonEmpty || CompletionRecords.selected(d.completionRecords, "phase", cursor.controller.plan.phase).nonEmpty) && cursor.recordingCandidate.isEmpty => for {
        saved <- C.advanceC(source, d, core, cursor.from, cursor.controller, cursor.findings, acknowledgement, cursor.metricProfiles, cursor.metricRequests)
        fallback <- _wait_cursor_c(cursor, if (saved.payload.finalCandidate.nonEmpty)
          "Actual Phase recording candidate is retained; repository closure remains unfinished."
          else "Phase recording has an unknown staging intent; it is not automatically replayed.")
        output <- _after_native_c(source, cursor, fallback, core)
      } yield output
      case O.Stage.PhaseClosing if GoalPhaseNativeReleaseClosure.needed(cursor.controller) =>
        if (!d.closureInstallation.exists(_.policy.programs.exists(_.step == GoalPhaseNativeReleaseClosure.programIdentity)))
          _wait_cursor_c(cursor, "Final Release commit requires an explicit host-fixed phase-release program; accepted checks/review remain retained.")
        else GoalPhaseNativeReleaseClosure.advanceC(source, d, core, cursor.from, cursor.controller, acknowledgement)
          .map(value => value.copy(repairProgress = Some(GoalPhaseRepairProgress.publicSnapshot(
            GoalPhaseRepairProgress.snapshot(cursor.controller)))))
          .flatMap(_after_native_c(source, cursor, _, core))
      case O.Stage.PhaseClosing if GoalPhasePostCompletionSync.usesLocalPolicy(source, cursor.completionDirection) =>
        GoalPhasePostCompletionSync.advanceC(source, d, core, cursor.from, cursor.controller,
          cursor.completionDirection, cursor.legacyClosure, cursor.findings, acknowledgement, cursor.metricProfiles, cursor.metricRequests, cursor.recordingCandidate.flatMap(_.payload.metrics), cursor.dependencyWorks)
          .map(NativeWorkflowOperationOutput.withFindingRecording(_, cursor.findings))
      case O.Stage.PhaseClosing => if (d.repositoryClosure.nonEmpty)
        GoalPhaseNativeRepositoryClosure.advanceC(source, d, core, cursor.repositoryFrontier.getOrElse(cursor.from), cursor.controller, acknowledgement,
          cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.metricProfiles, cursor.metricRequests, cursor.recordingCandidate.flatMap(_.payload.metrics), cursor.dependencyWorks)
          .map(NativeWorkflowOperationOutput.withFindingRecording(_, cursor.findings))
        else _wait_cursor_c(cursor, "Whole-Phase checks and review are retained; repository closure remains unavailable.")
      case O.Stage.Decision if cursor.controller.decisionSource.contains(O.Stage.InspectCandidate) &&
          cursor.sourcehistoryfailedrepair.exists(_.record == cursor.from) => for {
        failed <- cursor.sourcehistoryfailedrepair.map(Consequence.success)
          .getOrElse(F.invalid("source history repair decision has no failed repair"))
        recorded <- T.failureDecisionC(source, d, core, failed)
        result <- F.waitC(recorded, "Source-history repair Decision retained",
          "The actual failed result and original UNKNOWN remain unchanged; ordinary Human direction owns any continuation.")
          .flatMap(_after_native_c(source, cursor, _, core))
      } yield result
      case O.Stage.Decision if _admission_reassessment_ready(cursor) =>
        _advance_admission_reassessment_c(source, cursor, core)
      case O.Stage.Decision if _review_scope_evidence_gap(cursor) =>
        _wait_cursor_c(cursor, "Independent Step review still needs evidence. Select the exact registered missing suite with " +
          "advanceGoalPhase --reviewFollowupSuite for this Session, then use ordinary Advance.")
      case O.Stage.Decision if cursor.controller.decisionSource.contains(O.Stage.PhaseValidation) &&
          GoalPhaseFixCheckDeferral.configuration(d).nonEmpty &&
          cursor.validation.exists(saved => GoalPhaseNativeValidation.failedOnlyFixCheck(saved.payload)) =>
        _wait_cursor_c(cursor, "The retained whole-Phase FixCheck failure remains recorded. FixCheck is disabled; no new repair is issued for that check.")
      case O.Stage.Decision => for {
        initial <- _initial_phase_repair_source_c(cursor)
        inventory <- K.selectC(source, cursor.from, cursor.controller, cursor.lastresult)
        currentinventory <- _current_inventory_source_c(source, cursor)
        policyDependency <- GoalPhasePolicyDependencyContinuation.selectC(cursor.from, cursor.controller,
          cursor.lastresult, d.managedDevelopment, source.started.receipt.payload.value.managedDependencyRoute, d.localPublication, core)
        wire <- if (policyDependency.nonEmpty) policyDependency.map(Consequence.success)
          .getOrElse(F.invalid("phase dependency policy selection is absent"))
          .flatMap(GoalPhasePolicyDependencyContinuation.advanceC(source, d, _, core)).flatMap { saved =>
          F.waitC(saved.record, "Phase dependency policy admitted", "The actual Phase policy covers necessary local work; configured owners and concrete effect admission remain in force")
            .flatMap(_after_native_c(source, cursor, _, core))
        } else if (currentinventory.exists(_current_inventory_covered)) currentinventory.map(Consequence.success)
          .getOrElse(F.invalid("covered current inventory selection is absent"))
          .flatMap(L.advanceC(_, d, core)).flatMap { saved =>
          F.waitC(saved.record, "Current Step inventory continued", L.message)
            .flatMap(_after_native_c(source, cursor, _, core))
        } else if (inventory.nonEmpty) inventory.map(Consequence.success)
          .getOrElse(F.invalid("phase inventory selection is absent"))
          .flatMap(K.advanceC(_, d, core)).flatMap { saved =>
          F.waitC(saved.record, "Phase repair inventory continued", K.message)
            .flatMap(_after_native_c(source, cursor, _, core))
        } else initial match {
          case Some(selected) => J.advanceC(source, d, core, selected).flatMap { saved =>
            F.waitC(saved.record, "First whole-Phase check repair admitted",
              "Original failed checks remain retained; one ordinary Release repair batch is reserved. Fresh checks and independent Phase review remain required.")
              .flatMap(_after_native_c(source, cursor, _, core))
          }
          case None if cursor.controller.decisionSource.contains(O.Stage.Validation) &&
              cursor.controller.pendingRepair.isEmpty &&
              cursor.validation.exists(value => U.reportRepairFailureValid(value.payload)) =>
            _step_test_report_source_c(cursor).flatMap {
              case Some(selected) => _admit_step_test_report_c(source, cursor, selected, core)
              case None => _wait_cursor_c(cursor, cursor.controller.decision.getOrElse("Native Decision remains open."))
            }
          case None if cursor.controller.policyRepairPending && _active_reserved_alternative(cursor).isEmpty => cursor.controller.dispatchPolicyRepairC.flatMap(state =>
            _semantic_frontier_c(source, cursor.copy(controller = state), core))
          case None => _inventory_source_c(cursor).flatMap {
            case Some(selected) => I.advanceC(source, d, core, selected).flatMap { saved =>
              F.waitC(saved.record, "Dependency implementation inventory continued",
                "The original dependency admission remains recorded. The current inventory has its own native receipt.")
                .flatMap(_after_native_c(source, cursor, _, core))
            }
            case None => (if (_active_reserved_alternative(cursor).nonEmpty)
              Consequence.success(None) else _decision_advisory_c(source, cursor, core)).flatMap {
            case Some(advisory) => Consequence.success(advisory)
            case None if d.humanDecision.nonEmpty && (cursor.controller.pendingRepair.nonEmpty || cursor.controller.documentDecision ||
                (cursor.sourcehistoryfailedrepair.nonEmpty && cursor.controller.decisionSource.contains(O.Stage.InspectCandidate)) ||
                cursor.controller.decisionSource.exists(Set(O.Stage.Implementation, O.Stage.Repair, O.Stage.Review, O.Stage.PhaseReview))) => for {
              decision <- _human_source_c(source, cursor)
              port <- _human_port_c
              result <- port.advanceC(decision, core)
              settledAdvisory = cursor.advisoryOrigin.exists { origin =>
                val opportunity = GoalPhaseStrategicTaskDesign.AdvisoryOpportunity("GoalPhaseWorkflow",
                  source.current.identity.value, origin.sequence, origin.trigger)
                cursor.advisoryAttempts.get(opportunity).exists(_.value.outcome.nonEmpty)
              }
              retainedReport = if (settledAdvisory && _advisory_validation_evidence(source, cursor).nonEmpty)
                cursor.validation
              else _step_test_report_provenance(cursor).flatMap(_ => cursor.validation)
              displayed = retainedReport.fold(result)(saved =>
                result.copy(validation = Some(NativeWorkflowOperationOutput.goalValidation(saved.payload))))
            } yield _with_advisory_presentation(source, cursor,
              NativeWorkflowOperationOutput.withFindingRecording(displayed, cursor.findings))
            case None => _wait_cursor_c(cursor, cursor.controller.decision.getOrElse("Native Decision remains open."))
              .map(_with_advisory_presentation(source, cursor, _))
            }
          }
        }
      } yield wire
      case O.Stage.Closed => _wait_cursor_c(cursor, "Actual native Phase closure is retained.")
    }

    /** An adopted reconstruction can re-enter at Validation with a new candidate
      * and an old design. Use the normal design protocol on that native frontier
      * before checks, without moving back to Implementation or restaging source.
      */
    private def _reconstructed_validation_strategy(cursor: Cursor): Boolean = {
      val state = cursor.controller
      state.stage == O.Stage.Validation && cursor.phaseStrategy.nonEmpty && cursor.validation.isEmpty &&
        state.checksReceipt.isEmpty && cursor.developmentReconstruction.exists { saved =>
          saved.controller.stage == O.Stage.InspectCandidate && saved.controller.plan == state.plan &&
            saved.controller.generation == state.generation && saved.controller.completed == state.completed &&
            cursor.candidate.exists { candidate =>
              candidate.record.revision.value > saved.record.revision.value &&
                candidate.payload.candidate.nonEmpty && candidate.payload.candidate == state.candidate &&
                cursor.dependencyChain.developmentSelectionC(state.plan, cursor.from.identity.value, state.base,
                  candidate.payload.step, state.generation, candidate.record.revision.value.toString)
                  .toOption.contains(X.contextReference(saved))
            }
        }
    }

    /** A remaining Plan adopted at Repair changes the Plan that the old design
      * covers. Its unissued repair takes the current design first. Any later
      * semantic result changes the controller and ends this frontier.
      */
    private def _adopted_repair_strategy(cursor: Cursor): Boolean =
      cursor.controller.stage == O.Stage.Repair && cursor.phaseStrategy.nonEmpty &&
        cursor.controller.cursor < cursor.controller.plan.steps.size && cursor.adoptedRepair.contains(cursor.controller)

    private def _strategy_frontier(cursor: Cursor): Boolean =
      cursor.controller.stage == O.Stage.Implementation || _reconstructed_validation_strategy(cursor) ||
        _adopted_repair_strategy(cursor)

    private def _reconstructed_validation_source(cursor: Cursor): Option[GoalPhaseNativeValidation.Saved] =
      cursor.reconstructedValidationSource.filter(saved => _reconstructed_validation_strategy(cursor) &&
        cursor.controller.candidate.contains(saved.payload.candidate))

    private def _reconstructed_strategy_current_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[Unit] =
      if (cursor.controller.stage == O.Stage.Implementation || _adopted_repair_strategy(cursor)) Consequence.unit
      else if (!_reconstructed_validation_strategy(cursor) ||
          GoalPhaseNativeValidation.isCarriedPrefix(cursor.from.causation.value) ||
          cursor.from.causation.value.startsWith("ordered-qualification-selected:"))
        F.invalid("Reconstructed strategy requires the unstarted validation of its current candidate")
      else cursor.candidate.fold(F.invalid[Unit]("Reconstructed strategy requires its actual validation candidate")) { candidate =>
        val dependency = candidate.payload.dependencyAdmission.map(_.binding.identity)
          .orElse(candidate.payload.dependencySourceCapture.map(_.direction.target.binding.identity))
        for {
          _ <- if (d.localPublication.exists(_.targets.exists(target =>
              target.beforeChecks && target.dependency.forall(dependency.contains))))
            F.invalid("Reconstructed strategy cannot move the source of prerequisite publication before checks")
          else Consequence.unit
          _ <- Vector(candidate.record, cursor.from).distinct.foldLeft(Consequence.unit) { (result, frontier) =>
            result.flatMap(_ => GoalPhaseNativeValidation.stepFixCheckUnstartedC(source, core, frontier,
              cursor.controller.stepValidationChecks.size))
          }
          _ <- GoalPhaseNativeValidation.preconditionsC(source, d, core, candidate, cursor.controller, Some(cursor.from),
            cursor.documentpolicy, N.managementPaths(cursor.findings), Some(cursor.dependencyChain))
        } yield ()
      }

    private def _protected_history_paths(cursor: Cursor): Vector[String] =
      cursor.documents.toVector.flatMap(value => Vector(value.source.phasePath, value.source.checklistPath)) ++
        cursor.documentpolicy.toVector.flatMap(_.paths) ++ N.managementPaths(cursor.findings)

    private def _outstanding_history_c(cursor: Cursor,
      predecessors: Vector[GoalPhaseRepairPlanningContinuation.AcceptedPredecessor], core: ActionCall.Core):
      Consequence[Vector[GoalPhaseRepairPlanningContinuation.ProtectedSourceChange]] =
      GoalPhaseRepairPlanningContinuation.assessAcceptedPredecessorsC(core, predecessors,
        _protected_history_paths(cursor), cursor.adoptedDocumentRevisions).map(
        HistoryReview.outstanding(_, cursor.controller.plan, cursor.protectedHistoryReviews))

    private def _protected_history_base_c(base: O.Snapshot, core: ActionCall.Core): Consequence[Unit] = for {
      root <- G.rootC(core)
      observed <- G.observeC(core)
      index <- G.indexTreeC(core)
      _ <- if (root == d.target.root.toString && observed.branch == d.target.localBranch &&
          O.Snapshot(observed.head, observed.tree) == base && index == base.tree && observed.dirty.isEmpty)
        Consequence.unit else F.invalid("Protected history review requires its exact clean committed base")
    } yield ()

    private def _advance_strategy_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      val state = cursor.controller
      val phase = GoalPhaseStrategy.Binding(source.current.identity.value, state.plan, state.base)
      if (!cursor.phaseStrategy.exists(saved => GoalPhaseStrategy.adopted(saved.value, phase))) {
        if (state.stage != O.Stage.Implementation && cursor.phaseStrategy.exists(saved => saved.value.binding != phase &&
            saved.value.disposition != "adopted" && !GoalPhaseStrategy.conclusivelyUnsent(saved.value)))
          _wait_cursor_c(cursor, "Prior Phase strategy requires reconciliation before a new design can be issued.")
        else _reconstructed_strategy_current_c(source, cursor, core).flatMap(_ => GoalPhaseStrategy.advanceC(source, d, cursor.from, phase,
          cursor.phaseStrategy, core))
      } else for {
        selection <- _step_binding_c(cursor)
        (binding, predecessors) = selection
        result <- if (cursor.stepStrategy.exists(saved => GoalPhaseStepStrategy.adopted(saved.value, binding)))
          _outstanding_history_c(cursor, predecessors, core).flatMap(GoalPhaseRepairPlanningContinuation.requireQualifiedC)
            .flatMap(_ => _dispatch_ready_c(source, cursor, core))
        else for {
          _ <- _reconstructed_strategy_current_c(source, cursor, core)
          effects <- if (cursor.stepStrategy.exists(_.value.stepBinding.contains(binding)))
            Consequence.success(Vector.empty[GoalPhaseRepairPlanningContinuation.ProtectedSourceChange])
          else _outstanding_history_c(cursor, predecessors, core)
          _ <- if (effects.isEmpty) Consequence.unit
            else if (state.stage == O.Stage.Implementation) _protected_history_base_c(binding.base, core)
            else GoalPhaseRepairPlanningContinuation.requireQualifiedC(effects)
          output <- GoalPhaseStrategy.advanceC(source, d, cursor.from, phase, cursor.stepStrategy, core, Some(binding))
        } yield if (effects.isEmpty) output else output.copy(message = output.message +
          " This design is advisory. Protected predecessor changes still require qualification before implementation.")
      } yield result
    }

    private def _completed_release_dependency(cursor: Cursor): Option[InstanceRecord] =
      cursor.releaseDependency.filter(_.complete).map(_.saved.record)

    private def _release_dependency_source_c(source: F.Session, cursor: Cursor): Consequence[R.Source] = for {
      binding <- d.phaseDependencyValidation.map(Consequence.success)
        .getOrElse(F.invalid("retained Release dependency history requires its unchanged explicit phase binding"))
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Release dependency has no original primary candidate"))
      selected <- R.sourceC(source, cursor.from, cursor.controller, candidate, binding, cursor.dependencyApprovals,
        cursor.dependencyChain, cursor.lastresult)
    } yield selected

    private def _accepted_dependency_c(cursor: Cursor, record: InstanceRecord, next: O.State): Consequence[DependencyChain] =
      if (next.cursor != cursor.controller.cursor && cursor.candidate.flatMap(_.payload.dependencySourceCapture).nonEmpty) for {
        capture <- Consequence.success(cursor.candidate.flatMap(_.payload.dependencySourceCapture).get)
        _ <- cursor.dependencyChain.sourceCaptureC(capture)
        _ <- if (next.cursor == cursor.controller.cursor + 1 && cursor.dependencyChain.acceptedSources.size < 64 &&
            cursor.validation.exists(v => v.payload.dependencySource.contains(capture) && v.payload.outcome.contains("passed") &&
              GoalPhaseNativeValidation.successful(v.payload.receipts, v.payload.selected)) &&
            next.completed.lastOption.exists(_.step == capture.step)) Consequence.unit
          else F.invalid("source successor requires genuine fresh checks, independent review and native Step closure")
      } yield new DependencyChain(cursor.dependencyChain.accepted, cursor.dependencyChain._legacy,
        cursor.dependencyChain.acceptedSources :+ AcceptedSourceDependency(capture, record.revision.value.toString),
        cursor.dependencyChain.activePhaseCapture, cursor.dependencyChain.activePhaseSource, cursor.dependencyChain.historicalPhase,
        cursor.dependencyChain.developmentSelections)
      else if (next.cursor == cursor.controller.cursor || cursor.candidate.flatMap(_.payload.dependency).isEmpty)
        Consequence.success(cursor.dependencyChain)
      else for {
        capture <- cursor.candidate.flatMap(_.payload.dependency).map(Consequence.success)
          .getOrElse(F.invalid("accepted Step lost its dependency candidate"))
        _ <- cursor.dependencyChain.captureC(capture)
        _ <- if (next.cursor == cursor.controller.cursor + 1 && cursor.dependencyChain.accepted.size < 64 &&
            cursor.validation.exists(v => v.payload.dependency.contains(capture) && v.payload.outcome.contains("passed") &&
              GoalPhaseNativeValidation.successful(v.payload.receipts, v.payload.selected)) &&
            next.completed.lastOption.exists(_.step == capture.step)) Consequence.unit
          else F.invalid("accepted dependency anchor requires genuine successful checks, review and Step closure")
      } yield new DependencyChain(cursor.dependencyChain.accepted :+ AcceptedDependency(capture, record.revision.value.toString),
        cursor.dependencyChain._legacy, cursor.dependencyChain.acceptedSources, cursor.dependencyChain.activePhaseCapture,
        cursor.dependencyChain.activePhaseSource, cursor.dependencyChain.historicalPhase, cursor.dependencyChain.developmentSelections)

    private def _advance_validation_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      candidate: GoalPhaseNativeCandidate.Saved): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      associated <- cursor.validation match {
        case Some(reassessed) if cursor.controller.stage == O.Stage.Validation &&
            cursor.from.causation.value.startsWith(GoalPhaseNativeValidation.admissionReassessmentCause) &&
            reassessed.record == cursor.from && reassessed.payload.sourceRevision == cursor.from.revision.value.toString =>
          GoalPhaseAdmissionResumeCandidate.captureC(d, core, candidate, cursor.controller, cursor.documents).flatMap {
            case Some(proof) => GoalPhaseNativeValidation.associateAdmissionC(source, d, core, candidate, cursor.controller,
              cursor.from, reassessed, Some(proof)).map(Option(_))
            case None => Consequence.success(None)
          }
        case _ => Consequence.success(None)
      }
      result <- associated match {
        case Some(saved) => _run_validation_c(source.copy(current = saved.validation.record),
          cursor.copy(from = saved.validation.record, controller = saved.controller, candidate = Some(saved.candidate),
            validation = Some(saved.validation)), core, saved.candidate)
        case None if _reconstructed_validation_source(cursor).nonEmpty &&
            GoalPhaseNativeValidation.reconstructionScopeAvailable(d, candidate, cursor.controller, cursor.from) => for {
          _ <- _validation_strategy_c(source, cursor, candidate)
          saved <- GoalPhaseNativeValidation.associateReconstructionC(source, d, core, candidate, cursor.controller,
            cursor.from, _reconstructed_validation_source(cursor).get, cursor.documentpolicy,
            N.managementPaths(cursor.findings), cursor.dependencyChain)
          result <- saved match {
            case Some(value) => acknowledgement("goal-checks-carried").flatMap(_ =>
              _run_validation_c(source.copy(current = value.record),
                cursor.copy(from = value.record, validation = Some(value)), core, candidate))
            case None => _run_validation_c(source, cursor, core, candidate)
          }
        } yield result
        case None if cursor.validation.isEmpty =>
          GoalPhaseQualification.automaticReleaseC(GoalPhaseQualification.Source(source, cursor.from,
            cursor.controller, candidate), d, core, cursor.lastReleaseFull, cursor.dependencyChain).flatMap {
            case GoalPhaseReleaseFocusedTests.Resolution.Ordinary => _run_validation_c(source, cursor, core, candidate)
            case GoalPhaseReleaseFocusedTests.Resolution.Missing(suites) =>
              _wait_cursor_c(cursor, "Release TestOnly needs a fixed program for the changed suites: " + suites.mkString(", "))
            case GoalPhaseReleaseFocusedTests.Resolution.TooManyPrograms(count) =>
              _wait_cursor_c(cursor, s"Release TestOnly needs $count separate programs, above the 16-program limit. Split the repair or use an authorized qualification selection.")
            case GoalPhaseReleaseFocusedTests.Resolution.Focused(_, prior) =>
              _wait_cursor_c(cursor, if (prior.nonEmpty)
                "Release TestOnly selected using the stored FULL coverage for unaffected suites."
              else "Release TestOnly selected before the remaining Phase checks.")
                .flatMap(_after_native_c(source, cursor, _, core))
          }
        case None => _run_validation_c(source, cursor, core, candidate)
      }
    } yield result

    private def _run_validation_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      candidate: GoalPhaseNativeCandidate.Saved): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      _validation_strategy_c(source, cursor, candidate).flatMap(_ =>
        _empty_supplemental_correction_c(core, cursor, candidate)).flatMap(_ =>
        GoalPhaseNativeValidation.advanceC(source, d, core, candidate, cursor.controller, acknowledgement,
        Some(cursor.from), cursor.documentpolicy, N.managementPaths(cursor.findings),
        dependencyChain = Some(cursor.dependencyChain),
        prerequisiteRecovery = cursor.prerequisiteRecovery.exists(p => p.complete && p.candidate.contains(candidate)),
        qualifiedSuccessor = cursor.prerequisiteUnknownDirection.filter(s => s.direction.target.candidate == candidate.payload &&
          s.direction.target.generation == cursor.controller.generation).flatMap(W.permit),
        prerequisiteWait = cursor.prerequisiteWaitSource.filter(p => p.saved.contains(candidate)).flatMap(_.direction.direction.target.waitOrigin.map(_.unknown)),
        existingArtifactAdoption = cursor.primaryPublicationDirections.find(_.fact.choice == "AcceptExistingArtifactsWithUnknownEffects")
          .map(B.primaryArtifact).orElse(cursor.prerequisiteUnknownDirection.filter(s => s.direction.target.candidate == candidate.payload &&
            s.direction.target.generation == cursor.controller.generation).flatMap(W.existingArtifactAdoption)),
        confirmedFailureSuccessor = cursor.primaryPublicationDirections.lastOption.filter(_.fact.choice == "AuthorizePrimaryPublicationOnce").map(B.primaryPermit),
        sourceAlignment = _source_alignment_permit(cursor)))
        .flatMap(raw => _after_validation_c(source, cursor, raw, core).map(_invocation_validation(_, raw)))

    private def _validation_strategy_c(source: F.Session, cursor: Cursor,
      candidate: GoalPhaseNativeCandidate.Saved): Consequence[Unit] = {
      val state = cursor.controller
      val step = Option.when(state.cursor != state.plan.steps.size)(state.plan.steps.lift(state.cursor).map(_.identity)).flatten
      val request = S.Request(source.current.identity.value, cursor.from.revision.value.toString,
        if (step.nonEmpty) "ReviewStep" else "ReviewPhase", step, state.generation,
        "Validate the actual candidate using mandatory registered checks", state.plan, state.base,
        state.completed, candidate.payload.candidate, None, None)
      _application_c(cursor, request).map(_ => ())
    }

    private def _empty_supplemental_correction_c(core: ActionCall.Core, cursor: Cursor,
      candidate: GoalPhaseNativeCandidate.Saved): Consequence[Unit] =
      cursor.emptySupplementalRepair.filter(target =>
        cursor.controller.plan.steps.lift(cursor.controller.cursor).contains(target.captured.plan.steps.last)).fold(Consequence.unit) { target =>
        val carried = target.recovery.emptySupplemental.get.carriedPaths
        val test = target.captured.plan.steps.last.ownedPaths.filterNot(carried.contains).head
        GoalPhaseEmptySupplementalRepair.candidateC(core, target.recovery, test, target.suiteSource, candidate.payload)
      }

    private def _dependency_freshness_c(cursor: Cursor, core: ActionCall.Core): Consequence[Unit] = for {
      _ <- if (cursor.dependencyChain.historicalPhase.forall(p => d.phaseDependencyValidation.contains(p.capture.admission.binding)))
        Consequence.unit else F.invalid("historical phase dependency binding was removed or changed")
      _ <- GoalPhaseDependencySourceRevision.chainFreshnessC(core, Some(cursor.dependencyChain),
        cursor.completedDependencies.flatMap(_.dependency) ++ cursor.candidate.toVector.flatMap(_.payload.dependency),
        cursor.completedDependencies.flatMap(_.dependencySource) ++ cursor.candidate.toVector.flatMap(_.payload.dependencySourceCapture))
      _ <- _source_alignment_permit(cursor).fold(Consequence.unit)(permit => Alignment.currentC(permit,
        cursor.candidate.get, cursor.from.identity.value,
        org.goldenport.cncf.security.SecuritySubject.from(core.executionContext.security).subjectId, d, core))
    } yield ()

    private def _admission_current_c(controller: O.State, candidate: Option[GoalPhaseNativeCandidate.Saved],
      validation: Option[GoalPhaseNativeValidation.Saved], core: ActionCall.Core): Consequence[Unit] =
      validation.filter(_.payload.admissionReuse.nonEmpty).fold(Consequence.unit)(saved =>
        candidate.map(Consequence.success)
          .getOrElse(F.invalid("retained Admission check reuse has no current Step candidate"))
          .flatMap(actual => GoalPhaseNativeValidation.admissionReuseCurrentC(d, core, actual, controller, saved)))

    private def _review_completion_source_c(cursor: Cursor): Consequence[Option[Q.Source]] =
      // Qualified final-use checks require a fresh independent ReviewStep;
      // earlier primary-only completion conditions do not cover qualification.
      if (cursor.controller.stepReviewRequired || cursor.validation.exists(_.payload.qualification.nonEmpty))
        Consequence.success(None) else for {
      primary <- GoalPhaseNativeValidation.selectedChecksC(d, cursor.controller.plan,
        Some(cursor.controller.plan.steps(cursor.controller.cursor).identity),
        stepFixCheckSuppression = cursor.controller.stepFixCheckSuppression)
      checks <- GoalPhaseNativeDependencyValidation.checksC(primary, cursor.candidate.flatMap(_.payload.dependency),
        cursor.candidate.flatMap(_.payload.dependencySourceCapture))
      selected <- Q.selectC(cursor.from, cursor.controller, cursor.candidate, cursor.validation,
        cursor.lastresult, cursor.issues, cursor.priorReviews, checks)
    } yield selected

    private def _step_test_report_source_c(cursor: Cursor): Consequence[Option[U.Source]] =
      if (cursor.controller.stage != O.Stage.Decision ||
          !cursor.controller.decisionSource.contains(O.Stage.Validation) || d.validationPolicy.isEmpty)
        Consequence.success(None)
      else for {
        checks <- cursor.validation.flatMap(_.payload.qualification) match {
          case Some(selection) => Consequence.success(selection.target.required)
          case None => GoalPhaseNativeValidation.selectedChecksC(d, cursor.controller.plan,
            cursor.controller.plan.steps.lift(cursor.controller.cursor).map(_.identity),
            stepFixCheckSuppression = cursor.controller.stepFixCheckSuppression)
        }
        selected <- U.selectC(cursor.from, cursor.controller, cursor.candidate, cursor.validation, checks, Some(cursor.dependencyChain))
      } yield selected

    private def _fix_check_resumption(cursor: Cursor):
        Option[(GoalPhaseNativeCandidate.Saved, GoalPhaseNativeValidation.Saved)] = for {
      candidate <- cursor.candidate
      failed <- cursor.validation.filter(saved => GoalPhaseNativeValidation.failedOnlyFixCheck(saved.payload))
      step <- cursor.controller.plan.steps.lift(cursor.controller.cursor).filter(_.identity == failed.payload.step)
      if cursor.from.suspension.isEmpty && candidate.payload.candidate.contains(failed.payload.candidate)
      if (cursor.from == failed.record && Set(O.Stage.Repair, O.Stage.Decision)(cursor.controller.stage)) ||
        (cursor.controller.stage == O.Stage.Decision && cursor.controller.decisionSource.contains(O.Stage.Repair) &&
          cursor.lastresult.exists { case (request, retained) =>
            val result = retained.result.value
            val failure = failed.payload
            val check = failure.selected(failure.receipts.size - 1)
            val issue = GoalPhaseFixIssues.assigned(request).filter(i =>
              i.source == "TEST" && i.sourceIdentity.contains("fix-check:" + check.identity) &&
                i.step == step.identity && i.evidenceReference == _provider_validation_reference(failed))
            val acceptanceComplete = request.selectedPlan.effectiveAcceptance match {
              case None => result.acceptance.isEmpty
              case Some(boundary) => result.acceptance.exists { report =>
                GoalPhaseAcceptanceBoundary.applicable(boundary, request.kind).filter(_.required).forall { condition =>
                  report.conditions.exists(o => o.identity == condition.identity && o.status == "satisfied")
                }
              }
            }
            request.kind == "RepairStep" && request.stepIdentity.contains(step.identity) &&
              request.checkFailure.exists(_.validation == failure) && result.outcome == "decision-needed" &&
              result.dependencyProposal.isEmpty && result.planRevision.isEmpty && result.findings.isEmpty &&
              acceptanceComplete && result.fixAssessment.isEmpty && result.reviewObservations.isEmpty &&
              result.completionConditions.isEmpty && result.repairFindingSources.isEmpty && result.dependencyValidation.isEmpty &&
              result.dependencyAdmission.isEmpty && result.diagnosticRepair.isEmpty && issue.size == 1 &&
              result.issueReport.exists(report =>
                report.dispositions.map(_.issueIdentity) == issue.map(_.identity) &&
                  report.dispositions.forall(entry => Set("BLOCKED", "UNRESOLVED")(entry.disposition)))
          })
    } yield candidate -> failed

    private def _fix_check_issues_c(cursor: Cursor, failed: GoalPhaseNativeValidation.Saved): Consequence[GoalPhaseFixIssues.State] =
      GoalPhaseFixIssues.deferFixCheckC(cursor.issues, cursor.controller.plan.repository, failed.payload.step,
        failed.payload.selected(failed.payload.receipts.size - 1).identity, _provider_validation_reference(failed),
        cursor.from.identity.value + ":ordered-validation:" + cursor.from.revision.next.value + ":fix-check-resumption")

    private def _resume_suppressed_fix_check_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
        Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      original <- _fix_check_resumption(cursor).map(Consequence.success)
        .getOrElse(F.invalid("Step FixCheck resumption requires the exact finished predecessor"))
      (candidate, failed) = original
      _ <- _fix_check_issues_c(cursor, failed)
      saved <- GoalPhaseNativeValidation.resumeSuppressedFixCheckC(source, d, core, candidate, cursor.controller,
        cursor.from, failed)
      waiting <- F.waitC(saved.validation.record, "Step FixCheck failure deferred",
        "The actual failure and completed work remain in history. Continue the remaining checks and independent review.")
      result <- _after_native_c(source, cursor, waiting, core)
    } yield result

    private def _admission_reassessment_ready(cursor: Cursor, structuredRerun: Boolean = false): Boolean =
      cursor.controller.stage == O.Stage.Decision && cursor.controller.decisionSource.contains(O.Stage.Validation) &&
        GoalPhaseQualification.configured(d, cursor.controller).isEmpty && cursor.from.revision.value < Long.MaxValue &&
        cursor.validation.exists(v => GoalPhaseNativeValidation.reassessedAdmissionPrefix(
          v.payload, cursor.from.revision.next.value.toString, structuredRerun).nonEmpty)

    private def _advance_admission_reassessment_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      structuredRerun: Boolean = false):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      retained <- _continue_admission_reassessment_c(source, cursor, core, structuredRerun = structuredRerun)
      (saved, _) = retained
      waiting <- if (structuredRerun) F.waitC(saved.record, "Structured Step Admission rerun selected",
        "The original unverified report and successful checks remain in history. The next ordinary Advance runs the selected Admission check with structured results.")
        else F.waitC(saved.record, "Retained Step Admission report reassessed",
          "The original unverified report and successful checks remain in history. The next ordinary Advance continues validation from the retained checks.")
    } yield NativeWorkflowOperationOutput.withFindingRecording(waiting.copy(validation =
      Some(NativeWorkflowOperationOutput.goalValidation(saved.payload))), cursor.findings)

    private def _continue_admission_reassessment_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      retained: Option[InstanceRecord] = None, structuredRerun: Boolean = false):
        Consequence[(GoalPhaseNativeValidation.Saved, O.State)] = for {
      candidate <- cursor.candidate.map(Consequence.success).getOrElse(F.invalid("Admission reassessment has no exact Step candidate"))
      failed <- cursor.validation.map(Consequence.success).getOrElse(F.invalid("Admission reassessment has no exact failed Step validation"))
      continued <- GoalPhaseNativeValidation.continueAdmissionReassessmentC(source, d, core, candidate, cursor.controller,
        cursor.from, failed, cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.dependencyChain, retained, structuredRerun)
    } yield continued

    private def _step_test_report_provenance(cursor: Cursor): Option[U.Saved] =
      cursor.stepTestReportRepair.filter(saved => cursor.validation.exists(validation =>
        GoalPhaseNativeValidation.codec.encode(validation.payload) == saved.payload.originalValidation))

    private def _admit_step_test_report_c(source: F.Session, cursor: Cursor, selected: U.Source, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      _dependency_freshness_c(cursor, core).flatMap(_ => U.advanceC(source, d, core, selected)).flatMap { saved =>
        val retained = "The old failed/unverified " + selected.reportReason + " remains retained. "
        val (condition, message) = if (selected.exhausted)
          ("Step test report repair window exhausted", retained + "ContinueRepairs can open a new repair window.")
        else ("Terminated selected Step test report repair admitted", retained + "One ordinary repair batch is reserved. " +
          "Fresh semantic Submit, candidate checks and applicable independent review remain required.")
        F.waitC(saved.record, condition, message)
          .flatMap(_after_native_c(source, cursor, _, core))
      }

    private def _initial_phase_repair_source_c(cursor: Cursor): Consequence[Option[J.Source]] =
      if (cursor.controller.stage != O.Stage.Decision ||
          !cursor.controller.decisionSource.contains(O.Stage.PhaseValidation) ||
          cursor.controller.repairControl.isEmpty || d.phaseValidationPolicy.isEmpty)
        Consequence.success(None)
      else for {
        checks <- GoalPhaseNativeValidation.selectedChecksC(d, cursor.controller.plan, None,
          phaseFixCheckDeferred = cursor.controller.phaseFixCheckDeferral.nonEmpty,
          phaseFixCheckOmitted = cursor.controller.phaseFixCheckOmitted)
        selected <- J.selectC(cursor.from, cursor.controller, cursor.candidate, cursor.validation, checks)
      } yield selected

    private def _inventory_source_c(cursor: Cursor): Consequence[Option[I.Source]] =
      I.selectC(cursor.from, cursor.controller, cursor.lastresult, cursor.dependencyApprovals, cursor.dependencyDecisions)

    private def _inventory_cursor_c(cursor: Cursor, saved: I.Saved): Consequence[Cursor] =
      AL.inventoryC(cursor.dependencyLineage, saved).map { lineage =>
        cursor.copy(from = saved.record, controller = saved.controller, decisioncontext = Some(saved.context),
          dependencyLineage = lineage, dependencyApprovals = lineage.approvals,
          dependencyDecisions = lineage.decisions)
      }

    private def _program_repair_source(cursor: Cursor): Option[(GoalPhaseNativeCandidate.Saved, GoalPhaseNativeValidation.Saved)] =
      cursor.candidate.zip(cursor.validation).orElse(cursor.programRepairSource)

    private def _toolchain_failure(cursor: Cursor): Option[(GoalPhaseNativeCandidate.Saved, GoalPhaseNativeValidation.Saved)] =
      _program_repair_source(cursor).filter { case (_, failed) =>
        (cursor.controller.stage == O.Stage.Repair ||
          cursor.controller.stage == O.Stage.Decision && cursor.controller.decisionSource.contains(O.Stage.Validation)) &&
          !cursor.nativeProgramRepair.exists(_.attempt.outcome.exists(value => value.status == "returned" && value.result.nonEmpty)) &&
          GoalPhaseToolchainValidationRecovery.failed(failed.payload)
      }

    private def _toolchain_retry_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
        Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      pair <- _toolchain_failure(cursor).map(Consequence.success)
        .getOrElse(F.invalid("Toolchain retry has no retained generation failure"))
      (candidate, failed) = pair
      recovery = GoalPhaseToolchainValidationRecovery
      diagnosis <- recovery.failure(failed.payload).map(Consequence.success)
        .getOrElse(F.invalid("The actual failed check has no retained toolchain diagnostic"))
      eligible = cursor.nativeProgramRepair.fold(cursor.from == failed.record)(
        progress => recovery.boundedProposalOnly(progress) && cursor.from == progress.attempt.record)
      result <- if (!eligible)
        _wait_cursor_c(cursor, diagnosis.message + " Reconcile the retained execution before retrying validation.")
      else if (!recovery.selected(core, failed))
        _wait_cursor_c(cursor, diagnosis.message + " Correct the registered build environment, then select " +
          recovery.setting + "=" + recovery.authorization(failed) + " on Advance to admit fresh validation.")
      else recovery.appendC(source, d, core, cursor.from, cursor.controller, candidate, failed, cursor.nativeProgramRepair,
        cursor.documentpolicy, N.managementPaths(cursor.findings), cursor.dependencyChain).flatMap(record =>
        F.waitC(record, "Toolchain validation retry selected",
          "Original failure and provider evidence are retained. Select a changed candidate through ordinary development reconstruction, or Advance to retry this candidate."))
    } yield result

    private def _retained_toolchain_retry_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[WalkStep] = for {
      pair <- _toolchain_failure(cursor).map(Consequence.success)
        .getOrElse(F.invalid("Toolchain retry history has no original validation failure"))
      (candidate, failed) = pair
      next <- GoalPhaseToolchainValidationRecovery.retainedC(source, core, cursor.from,
        cursor.controller, candidate, failed, cursor.nativeProgramRepair)
      result <- _next_cursor_c(cursor.copy(from = next._1, controller = next._2, candidate = Some(candidate),
        validation = None, nativeProgramRepair = None, programRepairSource = None, decisioncontext = None,
        diagnosticTool = None, strategicAttempt = None))
    } yield result

    private def _failed_validation_log_request(session: String, validation: GoalPhaseNativeValidation.Payload): Option[String] =
      Option.when(validation.outcome.exists(Set("repair-required", "repair-limit-reached")))(
        GoalPhaseCompilePackage.validationSource(session, validation).identity)

    private def _claude_program_repair_request_c(binding: IncludedAttempt.Binding, prompt: String) = for {
      text <- ProgramRepair.task(binding, "").schema.toJsonStringC
      schema <- io.circe.parser.parse(text).fold(_ => F.invalid("Claude repair schema is invalid"), Consequence.success)
      _ <- if (schema.isObject) Consequence.unit else F.invalid("Claude repair schema is not an object")
      request <- ClaudeCode.requestC(prompt, schema)
    } yield request

    private def _retained_claude_repair_request_c(binding: IncludedAttempt.Binding, material: ProgramRepair.Material) =
      if (material.followupSlotsVersion.contains(6)) ProgramRepair.claudeAssignedRequestC(material)
      else material.issuedPrompt.map(_claude_program_repair_request_c(binding, _))
        .getOrElse(F.invalid("Claude repair has no retained bounded prompt"))

    private def _grouped_repair_request_c(binding: IncludedAttempt.Binding, material: ProgramRepair.Material,
      unit: ProgramRepair.UnitInput) =
      ProgramRepair.unitPrompt(unit, material, binding.continuation).map(_claude_program_repair_request_c(binding, _))
        .getOrElse(F.invalid("Claude grouped repair has no retained unit prompt"))

    private def _claude_repair_event(core: ActionCall.Core, binding: IncludedAttempt.Binding, step: String,
      request: String, event: String, reason: String, evidence: Option[String]): Unit =
      GoalPhaseRepairExecutionLog.record(core, d, binding.session, step, binding.candidate, request,
        IncludedAttempt.identity(binding), "claude-code", event, reason, evidence, Some("RepairStep"), Some(binding.continuation))

    private def _legacy_preparation_no_send(attempt: IncludedAttempt.Retained): Boolean =
      attempt.outcome.exists(_.status == "uncertain") && IncludedAttempt.repairPreparationNotDispatched(attempt)

    private def _program_repair_history_c(source: F.Session, cursor: Cursor, core: ActionCall.Core): Consequence[WalkStep] = for {
      _ <- if (cursor.controller.stage == O.Stage.Repair && !cursor.controller.releaseRepairActive &&
          cursor.nativeProgramRepair.forall(progress =>
            progress.attempt.record == cursor.from && _legacy_preparation_no_send(progress.attempt)))
        Consequence.unit else F.invalid("Retained program repair crosses its ordinary RepairStep")
      semantic <- _ordinary_repair_work_c(cursor)
      pair <- _program_repair_source(cursor).map(Consequence.success)
        .getOrElse(F.invalid("Retained program repair has no original candidate or selected validation"))
      (candidate, validation) = pair
      continuations = ProgramRepair.retainedVersions.map(version => ProgramRepair.continuation(cursor.from, version)).distinct
      attempts <- continuations.foldLeft(
        Consequence.success(Vector.empty[IncludedAttempt.Retained])) { (prior, continuation) => for {
          existing <- prior
          saved <- IncludedAttempt.retainedC(source.storage, F.advanceOperation, core, source.current,
            ProgramRepair.kind, continuation)
        } yield existing ++ saved.filter(_.binding.sourceRevision == cursor.from.revision.value) }
      firstAttempt <- attempts match {
        case Vector(one) => Consequence.success(one)
        case _ => F.invalid("Retained program repair needs one exact intent")
      }
      _ <- if (cursor.nativeProgramRepair.forall(progress =>
          _legacy_preparation_no_send(firstAttempt) && firstAttempt.binding.candidate == progress.attempt.binding.candidate))
        Consequence.unit else F.invalid("Retained program repair retry has no bound preparation non-dispatch")
      _ <- IncludedAttempt.configurationStopC(firstAttempt)
      material <- ProgramRepair.materialC(firstAttempt)
      _ <- if (firstAttempt.binding.continuation == ProgramRepair.continuation(cursor.from, material.followupSlotsVersion))
        Consequence.unit else F.invalid("Retained repair slot version crosses its continuation")
      _ <- if (material.candidateRevision == candidate.record.revision.value && material.validationRevision == validation.record.revision.value &&
          validation.payload.candidate == O.Snapshot(material.head, material.tree) && candidate.payload.candidate.contains(validation.payload.candidate) &&
          material.files.map(_.path) == GoalPhaseNativeCandidate.workPaths(candidate.payload)) Consequence.unit
        else F.invalid("Retained program repair crosses the original candidate, check or owned files")
      progress = ProgramRepair.Progress(firstAttempt, material, providerBindings = Vector(firstAttempt.binding))
      retry = cursor.copy(from = firstAttempt.record, nativeProgramRepair = Some(progress))
      result <- if (cursor.nativeProgramRepair.isEmpty && GoalPhaseToolchainValidationRecovery.boundedProposalOnly(progress) &&
          _toolchain_failure(retry).nonEmpty) {
        GoalPhaseNativeHistory.nextC(source.current, firstAttempt.record).flatMap {
          case None => Consequence.success(Frontier(retry))
          case Some(entry) if entry.causation.value.startsWith(GoalPhaseToolchainValidationRecovery.causePrefix) =>
            _retained_toolchain_retry_c(source, retry, core)
          case Some(_) => _program_repair_after_first_c(source, cursor, core, semantic, firstAttempt, material)
        }
      } else _program_repair_after_first_c(source, cursor, core, semantic, firstAttempt, material)
    } yield result

    private def _program_repair_after_first_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      semantic: O.Semantic, firstAttempt: IncludedAttempt.Retained, material: ProgramRepair.Material): Consequence[WalkStep] =
      if (IncludedAttempt.repairPreparationNotDispatched(firstAttempt)) for {
        captured <- ProgramRepair.workC(material)
        anticipated <- ProgramRepair.anticipatedC(cursor.from, material.followupSlotsVersion)
        draft <- _semantic_draft_c(source, cursor.copy(from = anticipated), semantic)
        _ <- _program_repair_work_matches_c(draft, captured)
        progress = ProgramRepair.Progress(firstAttempt, material, providerBindings = Vector(firstAttempt.binding))
        next <- _next_cursor_c(cursor.copy(from = firstAttempt.record, nativeProgramRepair = Some(progress)))
      } yield next
      else _program_repair_after_provider_c(source, cursor, core, semantic, firstAttempt, material)

    private def _program_repair_after_provider_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      semantic: O.Semantic, firstAttempt: IncludedAttempt.Retained, material: ProgramRepair.Material): Consequence[WalkStep] = for {
      legacyRetry <- if (material.followupSlotsVersion.exists(Set(3, 7)) &&
          firstAttempt.outcome.exists(_.status == "timed-out"))
        GoalPhaseNativeHistory.nextC(source.current, firstAttempt.record).map(_.exists(entry => ProgramRepair.isIntent(entry.causation.value)))
        else Consequence.success(false)
      followup <- if (!legacyRetry && ((material.followupSlotsVersion.contains(2) && firstAttempt.outcome.nonEmpty) ||
          (material.followupSlotsVersion.exists(Set(3, 5, 6, 7)) && firstAttempt.outcome.exists(result => !IncludedAttempt.interrupted(result)))))
        IncludedAttempt.retainedRepairFollowupC(source.storage, F.advanceOperation, core, source.current, firstAttempt)
      else Consequence.success(None)
      initial = if (legacyRetry || !material.followupSlotsVersion.exists(Set(2, 3, 5, 6, 7)) ||
          firstAttempt.outcome.forall(IncludedAttempt.interrupted)) firstAttempt
        else followup match {
          // The refusal of the local answer stays the result when the free allowance could not be used.
          case Some(value) if value.value.phase == "result" && value.value.firstOutcome.status == "returned" &&
              value.value.result.exists(_.status == "not-dispatched") =>
            firstAttempt.copy(record = value.record)
          case Some(value) if value.value.phase == "result" && (value.value.verifiedDailyTerra.contains(true) ||
              value.value.firstOutcome.reason == "provider-context-incomplete") =>
            IncludedAttempt.Retained(value.record, value.value.second, value.value.result)
          case Some(value) if value.value.phase == "result" && value.value.result.exists(result =>
              result.status == "not-dispatched" && result.reason == "followup-not-required") =>
            firstAttempt.copy(record = value.record)
          case Some(value) => firstAttempt.copy(record = value.record, outcome = None)
          case None => firstAttempt.copy(outcome = None)
        }
      _ <- IncludedAttempt.configurationStopC(initial)
      grouped = ProgramRepair.groupCount(material.followupSlotsVersion)
      captured <- ProgramRepair.workC(material)
      input <- NativeWorkflowOperationOutput.workInputC(captured)
      additional <- if (!legacyRetry && material.followupSlotsVersion.exists(Set(3, 5, 6, 7)) && initial.outcome.exists(result => !IncludedAttempt.interrupted(result)))
        _retained_repair_slot_c(source, core, initial, firstAttempt.binding, "repair-daily-1", daily = true)
        else Consequence.success(None)
      retainedGroup <- grouped match {
        case Some(count) => _retained_repair_group_c(source, core, firstAttempt, count, material, input)
        case None => Consequence.success(RetainedRepairGroup(Vector.empty, Vector.empty, None))
      }
      attempt = grouped match {
        case Some(_) => retainedGroup.units.last
        case None if !legacyRetry && material.followupSlotsVersion.exists(Set(3, 5, 6, 7)) && initial.outcome.exists(result => !IncludedAttempt.interrupted(result)) =>
          _repair_slot_outcome(initial, additional)
        case None => initial
      }
      anticipated <- ProgramRepair.anticipatedC(cursor.from, material.followupSlotsVersion)
      draft <- _semantic_draft_c(source, cursor.copy(from = anticipated), semantic)
      _ <- _program_repair_work_matches_c(draft, captured)
      _ <- if (grouped.forall(count => ProgramRepair.independentUnits(input, material, d.target.root).size == count))
        Consequence.unit else F.invalid("Retained repair units differ from the original candidate and evidence")
      pending = if (legacyRetry) None else retainedGroup.pending.orElse(Option.when(material.followupSlotsVersion.exists(Set(3, 5, 6, 7)) &&
        followup.isEmpty && firstAttempt.outcome.exists(result => !IncludedAttempt.interrupted(result)))(ProgramRepair.ProviderSlot.OrdinaryFollowup))
        .orElse(Option.when(material.followupSlotsVersion.exists(Set(3, 5, 6, 7)) &&
          additional.isEmpty && initial.outcome.exists(result => !IncludedAttempt.interrupted(result)))(ProgramRepair.ProviderSlot.OrdinaryDaily))
      claudeRequest <- if (ProgramRepair.hasClaudeSlot(material.followupSlotsVersion) && pending.isEmpty &&
          attempt.outcome.exists(outcome => !IncludedAttempt.interrupted(outcome))) {
        _retained_claude_repair_request_c(firstAttempt.binding, material).map(Some(_))
      } else Consequence.success(None)
      claudeBinding = firstAttempt.binding.copy(sourceRevision = attempt.record.revision.value,
        requestSuffix = Some("repair-claude-1"), decision = None)
      claude <- claudeRequest match {
        case Some(request) => IncludedAttempt.retainedClaudeC(source.storage, F.advanceOperation, core,
          source.current, claudeBinding, request)
        case None => Consequence.success(None)
      }
      finalPending = pending.orElse(Option.when(claudeRequest.nonEmpty && claude.isEmpty)(ProgramRepair.ProviderSlot.OrdinaryClaude))
      currentAttempt = finalPending match {
        case Some(ProgramRepair.ProviderSlot.OrdinaryFollowup) => firstAttempt
        case Some(ProgramRepair.ProviderSlot.OrdinaryDaily) => initial
        case _ => attempt
      }
      progress = ProgramRepair.Progress(currentAttempt, material, followup = followup.map(_.value), units = retainedGroup.units,
        providerBindings = Vector(firstAttempt.binding) ++ followup.filter(_.value.result.nonEmpty).map(_.value.second) ++
          additional.filter(_.outcome.nonEmpty).map(_.binding) ++ retainedGroup.bindings, pendingSlot = finalPending,
          claude = claude, groupedClaude = retainedGroup.claude)
      application <- ProgramRepair.retainedApplicationC(source, core, progress,
        Option.when(finalPending.isEmpty)(ProgramRepair.proposal(progress, input, d.target.root)).flatten)
      tracked = progress.copy(application = application)
      result <- if (retainedGroup.claude.values.exists(_.value.outcome.forall(_.status == "uncertain")))
        _paused_c(source, cursor.copy(from = progress.attempt.record, nativeProgramRepair = Some(tracked)),
          "Claude group execution is unconfirmed; no alternate effect was started.")
        else if (claude.exists(_.value.outcome.forall(value => !Set("completed", "skipped")(value.status) && !_claude_repair_fallback(value.status))))
        _paused_c(source, cursor.copy(from = claude.get.record, nativeProgramRepair = Some(tracked)),
          "Claude repair attempt has no admitted completed proposal; no alternate effect was started.")
        else if (finalPending.nonEmpty)
        _next_cursor_c(cursor.copy(from = progress.attempt.record, nativeProgramRepair = Some(tracked)))
        else if (material.followupSlotsVersion.exists(Set(3, 7)) &&
          attempt == firstAttempt && application.isEmpty &&
          (legacyRetry || firstAttempt.outcome.exists(IncludedAttempt.interrupted))) for {
          successor <- GoalPhaseNativeHistory.nextC(source.current, firstAttempt.record)
          retry = cursor.copy(from = firstAttempt.record, nativeProgramRepair = Some(tracked))
          next <- successor match {
            case None => Consequence.success(Frontier(retry))
            case Some(entry) if ProgramRepair.isIntent(entry.causation.value) =>
              if (legacyRetry) _next_cursor_c(retry.copy(nativeProgramRepair = None))
              else _next_cursor_c(retry)
            case Some(_) => F.invalid("Program repair retry crosses an unrelated successor")
          }
        } yield next
        else if (attempt.outcome.forall(IncludedAttempt.interrupted))
          _paused_c(source, cursor.copy(nativeProgramRepair = Some(tracked)), IncludedAttempt.summary(attempt))
        else if (application.exists(saved => !saved.value.status.contains("applied")))
          _paused_c(source, cursor.copy(nativeProgramRepair = Some(tracked)), "The retained program repair File application has an uncertain outcome. No overwrite or alternate assignment is authorized.")
        else _next_cursor_c(cursor.copy(from = application.fold(claude.fold(attempt.record)(_.record))(_.record), nativeProgramRepair = Some(tracked)))
    } yield result

    private final case class RetainedRepairGroup(units: Vector[IncludedAttempt.Retained],
      bindings: Vector[IncludedAttempt.Binding], pending: Option[ProgramRepair.ProviderSlot],
      claude: Map[Int, IncludedAttempt.RetainedClaude] = Map.empty)

    private def _retained_repair_group_c(source: F.Session, core: ActionCall.Core,
      first: IncludedAttempt.Retained, count: Int, material: ProgramRepair.Material,
      input: S.Request): Consequence[RetainedRepairGroup] = {
      import ProgramRepair.ProviderSlot
      val usesClaude = ProgramRepair.hasGroupedClaude(material.followupSlotsVersion)
      val scopes = if (usesClaude) ProgramRepair.independentUnits(input, material, d.target.root) else Vector.empty
      def _advance_unit_(effective: IncludedAttempt.Retained, ordinal: Int, results: RetainedRepairGroup,
        complete: Boolean): Consequence[RetainedRepairGroup] =
        if (ordinal == count || !complete) Consequence.success(results)
        else _retained_repair_slot_c(source, core, effective, first.binding, s"repair-unit-${ordinal + 1}", daily = false)
          .flatMap {
            case Some(next) =>
              val configured = IncludedAttempt.configurationStopC(next)
              configured.flatMap(_ => _loop_(next, ordinal + 1, results.copy(bindings = results.bindings :+ next.binding)))
            case None => Consequence.success(results.copy(pending = Some(ProviderSlot.GroupLocal(ordinal + 1))))
          }

      def _loop_(local: IncludedAttempt.Retained, ordinal: Int, prior: RetainedRepairGroup): Consequence[RetainedRepairGroup] =
        if (local.outcome.forall(IncludedAttempt.interrupted)) Consequence.success(prior.copy(units = prior.units :+ local))
        else _retained_repair_slot_c(source, core, local, first.binding, s"repair-daily-$ordinal", daily = true).flatMap {
          case None => Consequence.success(prior.copy(units = prior.units :+ local, pending = Some(ProviderSlot.GroupDaily(ordinal))))
          case daily @ Some(saved) =>
            val effective = _repair_slot_outcome(local, daily)
            val completed = prior.copy(units = prior.units :+ effective,
              bindings = prior.bindings ++ Option.when(saved.outcome.nonEmpty)(saved.binding))
            if (!usesClaude) _advance_unit_(effective, ordinal, completed, effective.outcome.exists(_.status == "returned"))
            else if (effective.outcome.forall(IncludedAttempt.interrupted)) Consequence.success(completed)
            else for {
              unit <- scopes.lift(ordinal - 1).map(Consequence.success).getOrElse(F.invalid("Grouped repair needs its exact unit"))
              recipe <- _grouped_repair_request_c(first.binding, material, unit)
              binding = _repair_slot_binding(first.binding, effective, s"repair-claude-group-$ordinal", daily = true)
              claude <- IncludedAttempt.retainedClaudeC(source.storage, F.advanceOperation, core, source.current, binding, recipe)
              next <- claude match {
                case None => Consequence.success(completed.copy(pending = Some(ProviderSlot.GroupClaude(ordinal))))
                case Some(value) =>
                  val reached = effective.copy(record = value.record)
                  val results = completed.copy(units = prior.units :+ reached, claude = prior.claude.updated(ordinal, value))
                  val hasProposal = ProgramRepair.groupedUnitProposal(material, unit, reached, Some(value)).nonEmpty
                  val terminalRefusal = value.value.outcome.exists(outcome => _claude_repair_fallback(outcome.status))
                  _advance_unit_(reached, ordinal, results, hasProposal || terminalRefusal)
              }
            } yield next
        }
      _loop_(first, 1, RetainedRepairGroup(Vector.empty, Vector.empty, None))
    }

    private def _repair_slot_binding(original: IncludedAttempt.Binding, previous: IncludedAttempt.Retained,
      suffix: String, daily: Boolean): IncludedAttempt.Binding =
      original.copy(sourceRevision = previous.record.revision.value, requestSuffix = Some(suffix),
        decision = if (daily) None else original.decision)

    private def _retain_rejected_repair(source: F.Session, step: String, core: ActionCall.Core): IncludedAttempt.RejectionCapture =
      (binding, reason, record) => {
        val plan = source.started.receipt.payload.value.plan
        val qualification = binding.input.hcursor.get[Long]("validationRevision").toOption.map(_.toString)
        val evidence = WorkflowRejectedProviderRecord.Binding(binding.session, plan.repository, plan.phase,
          Some(step), IncludedAttempt.identity(binding), binding.continuation, binding.sourceRevision,
          binding.candidate, qualification, Vector.empty)
        WorkflowRejectedProviderRecord.retain(d.evidencePolicy, core, evidence, reason, record)
      }

    private def _retained_repair_slot_c(source: F.Session, core: ActionCall.Core, previous: IncludedAttempt.Retained,
      original: IncludedAttempt.Binding, suffix: String, daily: Boolean): Consequence[Option[IncludedAttempt.Retained]] =
      IncludedAttempt.retainedC(source.storage, F.advanceOperation, core, source.current,
        original.kind, original.continuation, Some(suffix)).flatMap {
        case Some(value) if value.binding == _repair_slot_binding(original, previous, suffix, daily) && (!daily ||
            IncludedAttempt.localRepairNeedsContext(previous) || value.outcome.fold(
              ProgramRepair.usesPrepaidRouting(original.input))(result =>
              result.status == "not-dispatched" && result.reason == "followup-not-required")) =>
          Consequence.success(Some(value))
        case None if source.current == previous.record => Consequence.success(None)
        case _ => F.invalid("Retained program repair provider slot crosses the preceding result")
      }

    private def _repair_slot_outcome(previous: IncludedAttempt.Retained,
      next: Option[IncludedAttempt.Retained]): IncludedAttempt.Retained = next match {
      case Some(saved) if saved.outcome.exists(value =>
          value.status == "not-dispatched" && value.reason == "followup-not-required") =>
        previous.copy(record = saved.record)
      case Some(saved) => saved
      case None => previous.copy(outcome = None)
    }

    /** The work of a repair slot. All slots of one repair have the same routes and the same limits. */
    private def _repair_work(binding: IncludedAttempt.Binding, scope: WorkflowAiDispatch.Scope, decision: WorkflowAiDispatch.Decision,
      caller: Option[WorkflowAiDispatch.Decision], usingphase: Boolean, limit: Int): WorkflowAiDispatch.GenericWork = {
      val prepaid = ProgramRepair.usesPrepaidRouting(binding.input)
      val verifiedfree = !prepaid &&
        ProgramRepair.verifiedFree(binding.input.hcursor.get[Option[Int]]("followupSlotsVersion").toOption.flatten)
      WorkflowAiDispatch.GenericWork(scope.copy(identity = IncludedAttempt.identity(binding), candidate = Some(binding.candidate)),
        binding.continuation, ProgramRepair.task(binding, "").schema,
        caller.filter(d => !verifiedfree && !prepaid && d.transport == "codex").flatMap(_.codexRoute),
        decision.executionClass.getOrElse("standard-work"), WorkflowAiDispatch.noLatencyLimitMillis, 0L, 65536, math.min(limit, WorkflowAiDispatch.reviewMaximumBytes),
        if (usingphase) WorkflowAiDispatch.phaseRequestedModel(decision) else Some(decision.model),
        phaseRoutingCapability = Option.when(usingphase)(WorkflowAiDispatch.phaseRoutingCapability),
        workKind = Option.when(usingphase)(WorkflowAiThinkingPolicy.WorkKind.ProgramRepair), verifiedFreeOnly = verifiedfree)
    }

    /** Closes the slot that earlier versions used for a request after the local model. textus-ai-core owns the order of
      * the routes, so nothing is sent here, and the preceding result stays the result. */
    private def _daily_repair_slot_c(source: F.Session, core: ActionCall.Core, initial: IncludedAttempt.Binding,
      previous: IncludedAttempt.Retained, suffix: String): Consequence[IncludedAttempt.Retained] =
      IncludedAttempt.startC(source.storage, F.advanceOperation, d.configuration, core, previous.record,
        _repair_slot_binding(initial, previous, suffix, daily = true), Left("followup-not-required"))

    /** The text of the requested read-only lines. `None` refuses the request. */
    private def _read_only_evidence(binding: IncludedAttempt.Binding, outcome: IncludedAttempt.Outcome,
      core: ActionCall.Core): Option[String] = {
      val ranges = ProgramRepair.readOnlyRequest(binding, outcome)
      if (ranges.isEmpty) Some("")
      else GoalPhaseNativeReviewPackage.candidateIndexC(core, binding.candidate, ranges.map(_.path).distinct).toOption
        .flatMap(ProgramRepair.readOnlyText(_, ranges))
    }

    private def _log_repair_outcome(core: ActionCall.Core, saved: IncludedAttempt.Retained,
      step: String, request: String): Unit = saved.outcome.foreach { outcome =>
      val binding = saved.binding
      GoalPhaseRepairExecutionLog.providerOutcome(core, d, binding.session, step, binding.candidate, request,
        binding.continuation, IncludedAttempt.identity(binding), "RepairStep",
        outcome.status, outcome.reason, IncludedAttempt.resultReference(binding).identity, outcome.evidence)
      if (outcome.status == "configuration-error") {
        val opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, binding.session, step, binding.candidate,
          request, "RepairStep")
        GoalPhaseRepairExecutionLog.claudeEvaluation(core, opportunity, binding.continuation,
          IncludedAttempt.identity(binding), "not-evaluated", outcome.reason,
          Some(IncludedAttempt.resultReference(binding).identity), outcome.evidence)
      }
    }

    private def _ordinary_repair_work_c(cursor: Cursor): Consequence[O.Semantic] = cursor.controller.next match {
      case work: O.Semantic if work.key.kind == O.WorkKind.RepairStep && work.key.step.nonEmpty => Consequence.success(work)
      case _ => F.invalid("Ordinary RepairStep has no actual semantic assignment")
    }

    private def _current_operating_context(core: ActionCall.Core): GoalPhaseOperatingProfiles.Context =
      GoalPhaseOperatingProfiles.runtimeDefaults(GoalPhaseOperatingProfiles.context(d), core)

    private def _provider_configuration_c(source: F.Session, core: ActionCall.Core):
      Consequence[Option[GoalPhaseOperatingProfiles.ProviderBlock]] = {
      val context = _current_operating_context(core)
      GoalPhaseOperatingProfiles.forIssueC(context, source.started.receipt.payload.value.operatingProfile).map(execution =>
        GoalPhaseOperatingProfiles.providerConfigurationBlock(context, execution.selection,
          WorkflowAiDispatch.goalRoutingRequired(core)))
    }

    private def _provider_policy_source(core: ActionCall.Core): Option[String] =
      core.component.flatMap(_.initializationParameters.resolve(GoalPhaseDispatchPolicy.declaration).toOption)
        .map(_.provenance.token).map {
          case "absent" if _current_operating_context(core).dispatchPolicy.nonEmpty => "packaged-default"
          case source => source
        }

    private def _provider_runner_stop(reason: String): Boolean =
      Set(WorkflowAiDispatch.RunnerRefusal.InvalidPolicy.wire,
        WorkflowAiDispatch.RunnerRefusal.RequiredUnavailable.wire)(reason)

    private def _general_repair_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      fallback: Option[String] => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      val step = cursor.controller.plan.steps.lift(cursor.controller.cursor).map(_.identity)
        .getOrElse(cursor.controller.plan.phase)
      def _skip_(reason: String, block: Option[GoalPhaseOperatingProfiles.ProviderBlock] = None) = {
        val session = source.current.identity.value
        val work = session + ":ordered-repair:" + cursor.from.revision.value
        val pair = _program_repair_source(cursor)
        val candidate = pair.flatMap(_._1.payload.candidate).map(_.tree).getOrElse("")
        val validation = pair.flatMap(p => _failed_validation_log_request(session, p._2.payload))
        val request = validation.getOrElse(work)
        val opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, session, step, candidate, request, "RepairStep")
        GoalPhaseRepairExecutionLog.routesNotEvaluated(core, opportunity, work, Some(work), reason, validation, block)
        val detail = block.map(_.detail).getOrElse(reason)
        val message = s"Phase Repair $step: provider routing stopped at preflight ($detail)."
        if (block.exists(_.fatal) || _provider_runner_stop(reason)) Consequence.configurationInvalid(message)
        else fallback(Some(message)).map(result => if (result.kind == "Wait") result.copy(message = message + " " + result.message) else result)
      }
      cursor.nativeProgramRepair match {
        case Some(progress) if IncludedAttempt.repairPreparationNotDispatched(progress.attempt) => for {
          captured <- ProgramRepair.workC(progress.material)
          input <- NativeWorkflowOperationOutput.workInputC(captured)
          result <- if (input.operatingProfile.flatMap(_.fallbackDecision).exists(_.transport == "codex"))
            ProgramRepair.currentC(d, core, progress.material, Vector.empty).flatMap(_ =>
              fallback(Some("Repair provider preparation ended before dispatch. Continue with the retained Codex assignment.")))
          else _wait_cursor_c(cursor, "Repair provider preparation ended before dispatch; no retained Codex assignment is available.")
        } yield result
        case Some(progress) if progress.pendingSlot.nonEmpty =>
          _resume_program_repair_slot_c(source, cursor, core, progress, step)
        case Some(progress) if progress.complete =>
          _semantic_frontier_c(source, cursor, core)
        case Some(progress) if ProgramRepair.hasGroupedClaude(progress.material.followupSlotsVersion) ||
            progress.claude.exists(_.value.outcome.exists(_.status == "completed")) => for {
          captured <- ProgramRepair.workC(progress.material)
          input <- NativeWorkflowOperationOutput.workInputC(captured)
          result <- ProgramRepair.proposal(progress, input, d.target.root) match {
            case None if _grouped_caller_context(progress).nonEmpty && input.operatingProfile.flatMap(_.fallbackDecision).exists(_.transport == "codex") =>
              ProgramRepair.currentC(d, core, progress.material, Vector.empty).flatMap(_ =>
                fallback(Some("Claude ended without a proposal for an unresolved repair unit; retained proposals are included in the Codex assignment.")))
            case None => _wait_cursor_c(cursor, "A retained repair unit has no admitted proposal. No partial File effect was started.")
            case Some(proposed) => ProgramRepair.currentC(d, core, progress.material, Vector.empty) match {
              case Consequence.Failure(_) =>
                _wait_cursor_c(cursor, "The candidate changed after Claude returned. No File effect or alternate repair was started.")
              case Consequence.Success(_) => for {
                saved <- ProgramRepair.applyC(source, d, core, progress, proposed)
                wait <- F.waitC(saved.record, "Native Claude program repair File result retained", "The candidate-bound proposal was applied.")
                resumed <- _after_native_c(source, cursor, wait, core)
              } yield resumed
            }
          }
        } yield result
        case Some(progress) if progress.claude.exists(_.value.outcome.exists(value => _claude_repair_fallback(value.status))) => for {
          _ <- ProgramRepair.currentC(d, core, progress.material, Vector.empty)
          captured <- ProgramRepair.workC(progress.material)
          input <- NativeWorkflowOperationOutput.workInputC(captured)
          result <- if (input.operatingProfile.flatMap(_.fallbackDecision).exists(_.transport == "codex"))
            fallback(Some("Claude repair ended without an admitted proposal; continue with the issued Codex assignment."))
          else _wait_cursor_c(cursor, "Claude repair ended without an admitted proposal and no Codex assignment is available.")
        } yield result
        case Some(progress) if progress.attempt.outcome.exists(_.status == "returned") => for {
          captured <- ProgramRepair.workC(progress.material)
          input <- NativeWorkflowOperationOutput.workInputC(captured)
          result <- ProgramRepair.proposal(progress, input, d.target.root) match {
            case None => fallback(Some(progress.notice(step, Some(input))))
            case Some(proposed) => ProgramRepair.currentC(d, core, progress.material, Vector.empty) match {
              case Consequence.Failure(_) =>
                _wait_cursor_c(cursor, "The candidate changed after the provider returned. No File effect or alternate repair was started.")
              case Consequence.Success(_) => for {
                saved <- ProgramRepair.applyC(source, d, core, progress, proposed)
                wait <- F.waitC(saved.record, "Native program repair File result retained", IncludedAttempt.summary(progress.attempt))
                resumed <- _after_native_c(source, cursor, wait, core)
              } yield resumed
            }
          }
        } yield result
        case Some(progress) if IncludedAttempt.timeout(progress.attempt).nonEmpty => for {
          captured <- ProgramRepair.workC(progress.material)
          input <- NativeWorkflowOperationOutput.workInputC(captured)
          result <- if (input.operatingProfile.flatMap(_.fallbackDecision).exists(_.transport == "codex"))
            ProgramRepair.currentC(d, core, progress.material, Vector.empty).flatMap(_ => fallback(Some(progress.notice(step))))
          else _wait_cursor_c(cursor, IncludedAttempt.summary(progress.attempt))
        } yield result
        case Some(progress) if progress.attempt.outcome.exists(value => Set("not-dispatched", "returned-unusable",
            "caller-execution")(value.status)) =>
          fallback(Some(progress.notice(step)))
        case Some(progress) => _wait_cursor_c(cursor, IncludedAttempt.summary(progress.attempt))
        case None if cursor.controller.releaseRepairActive || cursor.controller.policyRepairPending || cursor.phaseInventory.nonEmpty ||
            cursor.dependencyAdmission.nonEmpty || cursor.dependencySourceDirection.nonEmpty || cursor.initialPhaseRepair.nonEmpty ||
            cursor.stepTestReportRepair.nonEmpty || _current_primary_repair_cause(cursor).nonEmpty ||
            _source_history_failure_provenance(cursor).nonEmpty => _skip_("unsupported-work-shape: nonordinary Step repair")
        // A new request starts at the first route again, and that route would repeat the edit.
        case None if _compile_repairs_reverted(cursor).exists(Set(Restore.Route.Local, Restore.Route.Free, Restore.Route.Caller)) =>
          _skip_("earlier-provider-edit-taken-back")
        case None => _provider_configuration_c(source, core).flatMap {
          case Some(block) => _skip_(block.reason, Some(block))
          case None => (_program_repair_source(cursor), WorkflowAiDispatch.selectTypedRunner(core)) match {
          case (_, Left(reason)) if _provider_runner_stop(reason.wire) => _skip_(reason.wire)
          case (None, _) => _skip_("incomplete-context: no attributable candidate and selected checks")
          case (_, Left(reason)) => _skip_(reason.wire)
          case (Some((candidate, validation)), Right((runner, usingPhaseRunner))) => for {
            semantic <- _ordinary_repair_work_c(cursor)
            selected <- {
              val prepaid = usingPhaseRunner && WorkflowAiDispatch.ordinaryPhasePrepaid(core)
              def _prepare_(version: Int): Consequence[Either[String, (Prepared, IncludedAttempt.Binding, String,
                WorkflowAiDispatch.Decision, GoalPhaseOperatingProfiles.Capture)]] = for {
                anticipated <- ProgramRepair.anticipatedC(cursor.from, Some(version))
                draft <- _semantic_draft_c(source, cursor.copy(from = anticipated), semantic)
                _ <- _preissue_c(draft, core)
                raw <- _capture_assigned_c(draft, _provider_failures(cursor, draft.input.kind), core)
                rawOrder <- _work_order_c(raw)
                result <- raw.input.operatingProfile match {
                  case Some(profile) if GoalPhaseOperatingProfiles.providerAssignmentBlock(profile).isEmpty &&
                      profile.workScope.nonEmpty =>
                    profile.dispatch.flatMap(policy =>
                      WorkflowAiDispatch.includedReviewDecision(policy, capability = true, independent = true, contextAvailable = true)) match {
                      case Some(decision) =>
                        val input = raw.input.copy(operatingProfile = Some(profile.copy(
                          dispatchDecision = Some(decision), fallbackDecision = profile.dispatchDecision)))
                        val order = rawOrder.copy(request = rawOrder.request.copy(input = rawOrder.request.input.map(_.copy(value = input))))
                        val captured = raw.copy(input = input, work = raw.work.copy(current = order))
                        if (!ProgramRepair.contractSupported(captured.work, input))
                          Consequence.success(Left("unsupported-work-shape: provider execution cannot satisfy the assigned completion contract"))
                        else ProgramRepair.preflightC(source, d, core, cursor.from, cursor.controller,
                          candidate, validation, captured.work, version, discoverGroups = version == 7 && usingPhaseRunner,
                          prepaidRouting = prepaid).flatMap {
                          case Right(ProgramRepair.Preflight.Ready(binding, prompt)) if version == 7 && usingPhaseRunner =>
                            ProgramRepair.materialC(IncludedAttempt.Retained(cursor.from, binding, None)).flatMap { material =>
                              val eligible = ProgramRepair.claudeSingleCompilerScope(input, material, d.target.root) &&
                                _claude_program_repair_request_c(binding, prompt).toOption.exists(request =>
                                  ClaudeCode.registeredProgramC(core, request).isSuccess)
                              val assignedEdit = !eligible && ProgramRepair.claudeAssignedRequestC(material).toOption.exists(request =>
                                ClaudeCode.registeredProgramC(core, request).isSuccess)
                              if (eligible) _prepare_(5)
                              else if (assignedEdit) _prepare_(6)
                              else Consequence.success(Right((captured, binding.copy(decision = Some(decision)), prompt, decision, profile)))
                            }
                          case Right(ProgramRepair.Preflight.Ready(binding, prompt))
                              if usingPhaseRunner && !ProgramRepair.hasGroupedClaude(Some(version)) &&
                                ProgramRepair.groupCount(Some(version)).nonEmpty =>
                            ProgramRepair.materialC(IncludedAttempt.Retained(cursor.from, binding, None)).flatMap { material =>
                              val units = ProgramRepair.independentUnits(input, material, d.target.root)
                              val supported = ProgramRepair.groupCount(Some(version)).contains(units.size) && units.forall { unit =>
                                _grouped_repair_request_c(binding, material, unit).toOption.exists(request =>
                                  ClaudeCode.registeredProgramC(core, request).isSuccess)
                              }
                              ProgramRepair.groupedClaudeVersion(units.size).filter(_ => supported) match {
                                case Some(next) => _prepare_(next)
                                case None => Consequence.success(Right((captured, binding.copy(decision = Some(decision)), prompt, decision, profile)))
                              }
                            }
                          case Right(ProgramRepair.Preflight.Ready(binding, prompt)) =>
                            Consequence.success(Right((captured, binding.copy(decision = Some(decision)), prompt, decision, profile)))
                          case Right(ProgramRepair.Preflight.Grouped(nextVersion)) => _prepare_(nextVersion)
                          case Left(reason) => Consequence.success(Left(reason))
                        }
                      case None => Consequence.success(Left(GoalPhaseOperatingProfiles.providerPolicyExcluded))
                    }
                  case Some(profile) => Consequence.success(Left(GoalPhaseOperatingProfiles.providerAssignmentBlock(profile)
                    .map(_.reason).getOrElse(GoalPhaseOperatingProfiles.providerScopeMissing)))
                  case None => Consequence.success(Left(GoalPhaseOperatingProfiles.providerScopeMissing))
                }
              } yield result
              _prepare_(if (usingPhaseRunner) 7 else 3)
            }
            result <- selected match {
              case Left(reason) if Set(GoalPhaseOperatingProfiles.providerPolicyExcluded,
                  GoalPhaseOperatingProfiles.providerScopeMissing)(reason) =>
                GoalPhaseOperatingProfiles.forIssueC(_current_operating_context(core), source.started.receipt.payload.value.operatingProfile)
                  .flatMap(execution => _skip_(reason, Some(GoalPhaseOperatingProfiles.ProviderBlock(reason,
                    execution.selection, fatal = reason == GoalPhaseOperatingProfiles.providerScopeMissing,
                    resolvedSource = Option.when(reason == GoalPhaseOperatingProfiles.providerPolicyExcluded)(
                      _provider_policy_source(core)).flatten))))
              case Left(reason) => _skip_(reason)
              case Right((captured, bound, prompt, decision, profile)) => for {
                order <- _work_order_c(captured)
                _ <- if (bound.continuation == order.request.continuationId.value) Consequence.unit
                  else F.invalid("Program repair binding differs from its anticipated assignment")
                limit <- GoalPhaseApiReview.packageLimitC(core)
                scope = captured.input.operatingProfile.flatMap(_.workScope).map(_.copy(
                  identity = IncludedAttempt.identity(bound), candidate = Some(bound.candidate)))
                encoded = scope.toRight("runtime-scope-unavailable")
                  .flatMap(value => WorkflowAiDispatch.encodeMaterialized(value, decision, Vector(prompt), limit))
                resumed <- encoded match {
                  case Left(reason) => _skip_(reason)
                  case Right(value) =>
                    val request = _failed_validation_log_request(bound.session, validation.payload).getOrElse(bound.continuation)
                    val attemptidentity = IncludedAttempt.identity(bound)
                    val exchange = WorkflowAiDispatch.initialContinuation(WorkflowAiDispatch.continuationScope(
                      bound.continuation, bound.candidate, bound.input.noSpaces, attemptidentity))
                    val continuationEnabled = usingPhaseRunner && WorkflowAiDispatch.selectedSupportsContinuation(core, runner)
                    val generic = _repair_work(bound, scope.get, decision, profile.dispatchDecision, usingPhaseRunner, limit)
                      .copy(continuationExchange = Option.when(continuationEnabled)(exchange))
                    for {
                    issuedmaterial <- ProgramRepair.materialC(IncludedAttempt.Retained(cursor.from, bound, None))
                    dispatched = (intended: InstanceRecord) =>
                      GoalPhaseRepairExecutionLog.providerDispatch(core, d, bound.session, step, bound.candidate,
                        request, bound.continuation, attemptidentity, "RepairStep", intended.identity.value + "@" + intended.revision.value,
                        value.bytes.toLong, Some(generic.maxInputBytes.toLong))
                    attempt <- IncludedAttempt.startC(source.storage, F.advanceOperation, d.configuration, core, cursor.from, bound,
                      Right(IncludedAttempt.Send(runner, generic, value.packet.noSpaces,
                        ProgramRepair.admission(issuedmaterial, captured.input, d.target.root),
                        GoalPhaseProviderMaterials.contextForWork(bound.continuation, captured.input))), onDispatch = dispatched,
                      retainRejected = _retain_rejected_repair(source, step, core))
                    repairMaterial <- ProgramRepair.materialC(attempt)
                    _ = _log_repair_outcome(core, attempt, step, request)
                    _ <- IncludedAttempt.configurationStopC(attempt)
                    _ = if (!ProgramRepair.hasClaudeSlot(repairMaterial.followupSlotsVersion) &&
                        ProgramRepair.groupCount(repairMaterial.followupSlotsVersion).isEmpty) {
                      val admitted = ProgramRepair.proposal(ProgramRepair.Progress(attempt, repairMaterial),
                        captured.input, d.target.root).nonEmpty
                      val outcome = if (admitted) "not-evaluated" -> "prior-route-satisfied"
                      else if (!usingPhaseRunner) "not-evaluated" -> "claude-repair-requires-phase-provider-runner"
                      else if (!IncludedAttempt.claudeRepairEligible(attempt))
                        "not-evaluated" -> "prior-repair-outcome-ineligible"
                      else if (ProgramRepair.claudeSingleCompilerScope(captured.input, repairMaterial, d.target.root))
                        "prelaunch-refused" -> "claude-compiler-repair-program-not-admitted"
                      else "not-evaluated" -> "claude-repair-has-no-admitted-bounded-recipe"
                      val opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, bound.session, step,
                        bound.candidate, request, "RepairStep")
                      GoalPhaseRepairExecutionLog.claudeEvaluation(core, opportunity, bound.continuation, attemptidentity,
                        outcome._1, outcome._2, Some(attempt.record.causation.value))
                    }
                    output <- if (IncludedAttempt.repairPreparationNotDispatched(attempt))
                      F.waitC(attempt.record, "Repair provider preparation ended before dispatch", IncludedAttempt.summary(attempt))
                        .flatMap(_after_native_c(source, cursor, _, core))
                    else if (attempt.outcome.forall(IncludedAttempt.interrupted))
                      _wait_cursor_c(cursor.copy(from = attempt.record), IncludedAttempt.summary(attempt))
                    else if (ProgramRepair.groupCount(repairMaterial.followupSlotsVersion).nonEmpty)
                      _dispatch_independent_repair_c(source, cursor, core, runner, generic, step, request,
                        captured.input, bound, attempt, repairMaterial, ProgramRepair.ProviderSlot.GroupDaily(1), limit)
                    else _finish_ordinary_program_repair_c(source, cursor, core, Some(runner), generic,
                      Option.when(continuationEnabled)(exchange), step, request, attempt, repairMaterial,
                      Some(value.packet.noSpaces), limit)
                  } yield output
                }
              } yield resumed
            }
          } yield result
          }
        }
      }
    }

    private def _finish_ordinary_program_repair_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      runner: Option[org.goldenport.cncf.spi.ai.runner.AiRunner], generic: WorkflowAiDispatch.GenericWork,
      exchange: Option[WorkflowAiDispatch.ContinuationExchange], step: String, request: String,
      first: IncludedAttempt.Retained, material: ProgramRepair.Material, originalPacket: Option[String], limit: Int):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      decision <- first.binding.decision.map(Consequence.success).getOrElse(F.invalid("Native repair lost its provider decision"))
      extra = ProgramRepair.retainedRepairFollowup(ProgramRepair.Progress(first, material), limit, includePrior = false).toOption
      evidenceHash = extra.map(value => ProgramRepair.followupEvidenceHash(value.encoded))
      issued <- ProgramRepair.workC(material).flatMap(NativeWorkflowOperationOutput.workInputC)
      followup <- IncludedAttempt.repairFollowupIntent(first, evidenceHash).fold(F.invalid, Consequence.success)
      intent <- IncludedAttempt.saveRepairFollowupC(source.storage, F.advanceOperation, d.configuration,
        core, first, first.record, followup)
      outcome = {
        val binding = first.binding
        val opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, binding.session, step, binding.candidate, request, "RepairStep")
        def _record_[A](size: Long)(dispatch: => A): A =
          GoalPhaseRepairExecutionLog.withProviderDispatch(core, opportunity, binding.continuation,
            IncludedAttempt.identity(followup.second), intent.identity.value + "@" + intent.revision.value,
            size, Some(limit.toLong))(dispatch)
        if (!first.outcome.exists(_.reason == "provider-context-incomplete"))
          IncludedAttempt.Outcome("not-dispatched", "followup-not-required")
        else if (!ProgramRepair.currentC(d, core, material, Vector.empty).isSuccess)
          IncludedAttempt.Outcome("not-dispatched", "scope-unavailable")
        else if (extra.isEmpty)
          IncludedAttempt.Outcome("not-dispatched",
            first.outcome.flatMap(IncludedAttempt.repairRangeRefusal).getOrElse("followup-evidence-unavailable"))
        else if (!IncludedAttempt.repairFirstUsageKnown(followup))
          IncludedAttempt.Outcome("not-dispatched", "followup-first-usage-unavailable")
        else {
          val metadata = first.outcome.flatMap(_.evidence).flatMap(_.asObject).toVector.flatMap(_.toVector)
            .flatMap((key, value) => value.asString.map(key -> _)).toMap
          val previous = exchange.flatMap(_.followup(metadata))
          val complete = previous.isEmpty && (first.outcome.exists(_.answered.nonEmpty) || exchange.forall(_.completedWithoutPrevious))
          val context = for {
            ranges <- extra
            other <- first.outcome.flatMap(_read_only_evidence(first.binding, _, core))
            // The provider keeps the first request only. A corrected request was a complete new one.
            prior <- if (complete) originalPacket.map(_ + "\n") else Option.when(previous.nonEmpty)("")
          } yield prior + "Additional ranges are admitted candidate edit ranges. " +
            "Propose edits only within the original diagnostic ranges or these additional ranges. No further evidence round is available.\n" + ranges.encoded + other
          (context, runner) match {
            case (Some(content), Some(selected)) =>
              val scope = generic.scope.copy(identity = IncludedAttempt.identity(followup.second))
              WorkflowAiDispatch.encodeMaterialized(scope, decision, Vector(content), limit) match {
                case Left(_) => IncludedAttempt.Outcome("not-dispatched", "followup-input-limit-exceeded")
                case Right(value) => _record_(value.bytes.toLong) {
                  IncludedAttempt.sendRepairFollowup(core, followup, IncludedAttempt.Send(selected,
                    generic.copy(scope = scope, continuationExchange = previous), value.packet.noSpaces,
                    ProgramRepair.followupAdmission(material, issued, first, followup),
                    GoalPhaseProviderMaterials.contextForWork(followup.second.continuation, issued)),
                    _retain_rejected_repair(source, step, core))
                }
              }
            case _ => IncludedAttempt.Outcome("not-dispatched", "followup-evidence-unavailable")
          }
        }
      }
      qualified = if (outcome.status != "not-dispatched" || outcome.reason == "followup-not-required") outcome else {
        first.outcome.flatMap(_.result).fold(outcome) { raw =>
          val reference = _retain_rejected_repair(source, step, core)(first.binding, outcome.reason, raw)
          outcome.copy(evidence = Some(outcome.evidence.getOrElse(io.circe.Json.obj())
            .mapObject(WorkflowRejectedProviderRecord.mark(_, reference))))
        }
      }
      completed <- IncludedAttempt.repairFollowupResult(followup, qualified).fold(F.invalid, Consequence.success)
      record <- IncludedAttempt.saveRepairFollowupC(source.storage, F.advanceOperation, d.configuration,
        core, first, intent, completed)
      current = IncludedAttempt.Retained(record, followup.second, Some(qualified))
      _ = _log_repair_outcome(core, current, step, request)
      _ <- IncludedAttempt.configurationStopC(current)
      terminal <- if (IncludedAttempt.interrupted(outcome)) Consequence.success(current)
        else _daily_repair_slot_c(source, core, first.binding, current, "repair-daily-1")
      detail = IncludedAttempt.summary(first) + IncludedAttempt.repairCombinedUsage(completed)
        .map((in, out) => s" Combined input tokens=$in, output tokens=$out.")
        .orElse(IncludedAttempt.repairCombinedTokens(completed).map(total => s" Combined total tokens=$total.")).getOrElse("")
      wait <- F.waitC(terminal.record, "Native program repair provider outcome retained", detail)
      result <- _after_native_c(source, cursor, wait, core)
    } yield result

    private def _resume_program_repair_slot_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      progress: ProgramRepair.Progress, step: String):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      slot <- progress.pendingSlot.map(Consequence.success).getOrElse(F.invalid("Native repair has no unstarted provider slot"))
      binding <- progress.providerBindings.headOption.map(Consequence.success).getOrElse(F.invalid("Native repair lost its initial intent"))
      decision <- binding.decision.map(Consequence.success).getOrElse(F.invalid("Native repair lost its provider decision"))
      captured <- ProgramRepair.workC(progress.material)
      input <- NativeWorkflowOperationOutput.workInputC(captured)
      profile <- input.operatingProfile.map(Consequence.success).getOrElse(F.invalid("Native repair lost its issued profile"))
      scope <- profile.workScope.map(value => Consequence.success(value.copy(candidate = Some(binding.candidate))))
        .getOrElse(F.invalid("Native repair lost its issued scope"))
      packageLimit <- GoalPhaseApiReview.packageLimitC(core)
      limit = math.min(packageLimit, progress.material.maximumBytes)
      request = _program_repair_source(cursor).flatMap(pair => _failed_validation_log_request(binding.session, pair._2.payload))
        .getOrElse(binding.continuation)
      result <- slot match {
        case ProgramRepair.ProviderSlot.OrdinaryClaude =>
          val prior = progress.copy(claude = None, pendingSlot = None)
          val proposal = ProgramRepair.proposal(prior, input, d.target.root)
          val eligible = IncludedAttempt.claudeRepairEligible(progress.attempt)
          // A finished outcome without an admitted proposal belongs to the caller's
          // ordinary repair. Only an unfinished or timed-out one keeps waiting.
          val finished = IncludedAttempt.repairFinishedWithoutClaude(progress.attempt)
          if (!eligible && !finished && proposal.isEmpty)
            _wait_cursor_c(cursor, "The preceding provider outcome cannot authorize Claude or an alternate repair.")
          else for {
            recipe <- _retained_claude_repair_request_c(binding, progress.material)
            program <- ClaudeCode.registeredProgramC(core, recipe)
            _ <- ProgramRepair.currentC(d, core, progress.material, Vector.empty)
            claudeBinding = binding.copy(sourceRevision = progress.attempt.record.revision.value,
              requestSuffix = Some("repair-claude-1"), decision = None)
            saved <- if (proposal.nonEmpty || !eligible)
              IncludedAttempt.skipClaudeC(source.storage, F.advanceOperation, d.configuration, core,
                progress.attempt.record, claudeBinding, program, recipe,
                if (proposal.nonEmpty) "prior-proposal-admissible" else "prior-not-eligible")
            else IncludedAttempt.startClaudeC(source.storage, F.advanceOperation, d.configuration, core,
              progress.attempt.record, claudeBinding, program, recipe,
              intended => Vector("candidate", "selected").foreach(event =>
                _claude_repair_event(core, claudeBinding, step, request, event, "registered-repair-claim",
                  Some(intended.causation.value))),
              {
                case observed if ClaudeCode.wasLaunched(observed) =>
                  _claude_repair_event(core, claudeBinding, step, request, "launched", "process-observed", None)
                case _ => ()
              })
            _ = saved.value.outcome.foreach(observed => _claude_repair_event(core, claudeBinding, step,
              request, _claude_terminal_event(observed.status), observed.reason,
              Some(saved.record.causation.value)))
            wait <- F.waitC(saved.record, "Claude repair slot retained", "Continue the same candidate-bound repair.")
            continued <- _after_native_c(source, cursor, wait, core)
          } yield continued
        case ProgramRepair.ProviderSlot.GroupClaude(ordinal) => for {
          unit <- ProgramRepair.independentUnits(input, progress.material, d.target.root).lift(ordinal - 1)
            .map(Consequence.success).getOrElse(F.invalid("Claude grouped repair lost its exact unit"))
          recipe <- _grouped_repair_request_c(binding, progress.material, unit)
          program <- ClaudeCode.registeredProgramC(core, recipe)
          _ <- ProgramRepair.currentC(d, core, progress.material, Vector.empty)
          claudeBinding = _repair_slot_binding(binding, progress.attempt, s"repair-claude-group-$ordinal", daily = true)
          accepted = ProgramRepair.groupedUnitProposal(progress.material, unit, progress.attempt, None).nonEmpty
          saved <- if (accepted || !IncludedAttempt.claudeRepairEligible(progress.attempt))
            IncludedAttempt.skipClaudeC(source.storage, F.advanceOperation, d.configuration, core,
              progress.attempt.record, claudeBinding, program, recipe,
              if (accepted) "prior-proposal-admissible" else "prior-not-eligible")
          else IncludedAttempt.startClaudeC(source.storage, F.advanceOperation, d.configuration, core,
            progress.attempt.record, claudeBinding, program, recipe,
            intended => Vector("candidate", "selected").foreach(event =>
              _claude_repair_event(core, claudeBinding, step, request, event, "registered-repair-claim",
                Some(intended.causation.value))),
            {
              case observed if ClaudeCode.wasLaunched(observed) =>
                _claude_repair_event(core, claudeBinding, step, request, "launched", "process-observed", None)
              case _ => ()
            })
          _ = saved.value.outcome.foreach(observed => _claude_repair_event(core, claudeBinding, step,
            request, _claude_terminal_event(observed.status), observed.reason,
            Some(saved.record.causation.value)))
          wait <- F.waitC(saved.record, "Claude repair group retained", "Continue the same candidate-bound repair.")
          continued <- _after_native_c(source, cursor, wait, core)
        } yield continued
        case ProgramRepair.ProviderSlot.OrdinaryFollowup =>
          val selected = WorkflowAiDispatch.selectTypedRunner(core).toOption
          val phase = selected.exists(_._2)
          val generic = _repair_work(binding, scope, decision,
            profile.fallbackDecision.filterNot(_ => ProgramRepair.hasClaudeSlot(progress.material.followupSlotsVersion)), phase, limit)
          val original = progress.material.issuedPrompt.flatMap(prompt =>
            WorkflowAiDispatch.encodeMaterialized(generic.scope, decision, Vector(prompt), limit).toOption.map(_.packet.noSpaces))
          if (progress.material.usesPrepaidRouting && !phase)
            _wait_cursor_c(cursor, "The next repair provider slot has not started. Its required routing capability is unavailable.")
          else _finish_ordinary_program_repair_c(source, cursor, core, selected.map(_._1), generic, None, step, request,
            progress.attempt, progress.material, original, limit)
        case ProgramRepair.ProviderSlot.OrdinaryDaily =>
          for {
            daily <- _daily_repair_slot_c(source, core, binding, progress.attempt, "repair-daily-1")
            wait <- F.waitC(daily.record, "Native program repair provider outcome retained", IncludedAttempt.summary(daily))
            continued <- _after_native_c(source, cursor, wait, core)
          } yield continued
        case _ => WorkflowAiDispatch.selectTypedRunner(core) match {
          case Right((runner, true)) =>
            val generic = _repair_work(binding, scope, decision, profile.fallbackDecision, usingphase = true, limit)
            _dispatch_independent_repair_c(source, cursor, core, runner, generic, step, request, input,
              binding, progress.attempt, progress.material, slot, limit)
          case _ => _wait_cursor_c(cursor, "The next repair provider slot has not started. Its required routing capability is unavailable.")
        }
      }
    } yield result

    private def _dispatch_independent_repair_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      runner: org.goldenport.cncf.spi.ai.runner.AiRunner, generic: WorkflowAiDispatch.GenericWork, step: String, request: String,
      input: S.Request, original: IncludedAttempt.Binding, previous: IncludedAttempt.Retained, material: ProgramRepair.Material,
      start: ProgramRepair.ProviderSlot, limit: Int): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      import ProgramRepair.ProviderSlot
      val units = ProgramRepair.independentUnits(input, material, d.target.root)
      def _encode_(binding: IncludedAttempt.Binding, ordinal: Int): Either[String, WorkflowAiDispatch.Encoded] = for {
        decision <- original.decision.toRight("runtime-scope-unavailable")
        unit <- units.lift(ordinal - 1).toRight("incomplete-context")
        prompt <- ProgramRepair.unitPrompt(unit, material, original.continuation).toRight("package-size-limit")
        scope = generic.scope.copy(identity = IncludedAttempt.identity(binding))
        packet <- WorkflowAiDispatch.encodeMaterialized(scope, decision, Vector(prompt), limit)
      } yield packet

      def _daily_(local: IncludedAttempt.Retained, ordinal: Int): Consequence[IncludedAttempt.Retained] =
        if (local.outcome.forall(IncludedAttempt.interrupted)) Consequence.success(local)
        else for {
          daily <- _daily_repair_slot_c(source, core, original, local, s"repair-daily-$ordinal")
          effective = _repair_slot_outcome(local, Some(daily))
          result <- if (ProgramRepair.hasGroupedClaude(material.followupSlotsVersion) ||
              ordinal == units.size || !effective.outcome.exists(_.status == "returned"))
            Consequence.success(effective) else _local_(effective, ordinal + 1)
        } yield result

      def _local_(preceding: IncludedAttempt.Retained, ordinal: Int): Consequence[IncludedAttempt.Retained] = {
        val next = _repair_slot_binding(original, preceding, s"repair-unit-$ordinal", daily = false)
        val encoded = _encode_(next, ordinal)
        val launched = encoded match {
          case Left(_) => IncludedAttempt.startC(source.storage, F.advanceOperation, d.configuration,
            core, preceding.record, next, Left("package-size-limit"))
          case Right(_) if !ProgramRepair.currentC(d, core, material, Vector.empty).isSuccess =>
            IncludedAttempt.startC(source.storage, F.advanceOperation, d.configuration,
              core, preceding.record, next, Left("scope-unavailable"))
          case Right(value) => IncludedAttempt.startC(source.storage, F.advanceOperation, d.configuration,
            core, preceding.record, next, Right(IncludedAttempt.Send(runner,
              generic.copy(scope = value.scope, continuationExchange = None), value.packet.noSpaces,
              ProgramRepair.admission(material, input, d.target.root, ordinal),
              GoalPhaseProviderMaterials.contextForWork(next.continuation, input))), intended =>
              GoalPhaseRepairExecutionLog.providerDispatch(core, d, next.session, step, next.candidate, request,
                next.continuation, IncludedAttempt.identity(next), "RepairStep",
                intended.identity.value + "@" + intended.revision.value, value.bytes.toLong, Some(generic.maxInputBytes.toLong)),
            retainRejected = _retain_rejected_repair(source, step, core))
        }
        launched.flatMap { saved =>
          _log_repair_outcome(core, saved, step, request)
          val configured = IncludedAttempt.configurationStopC(saved)
          configured.flatMap(_ => _daily_(saved, ordinal))
        }
      }

      for {
        _ <- if (ProgramRepair.groupCount(material.followupSlotsVersion).contains(units.size)) Consequence.unit
          else F.invalid("Native repair lost its independently attributable input")
        last <- start match {
          case ProviderSlot.GroupLocal(ordinal) => _local_(previous, ordinal)
          case ProviderSlot.GroupDaily(ordinal) => _daily_(previous, ordinal)
          case _ => F.invalid("Native grouped repair has no attributable provider slot")
        }
        wait <- F.waitC(last.record, "Native program repair provider outcome retained", IncludedAttempt.summary(last))
        result <- _after_native_c(source, cursor, wait, core)
      } yield result
    }

    private def _retained_program_repair_context(saved: ContextBundle, current: ContextBundle): ContextBundle =
      saved.copy(summary = GoalPhaseAcceptanceBoundary.retainedRepairSummary(saved.summary, current.summary))

    private def _program_repair_work_matches_c(plan: Prepared,
      captured: WorkflowInteraction[S.Request, Nothing]): Consequence[Unit] = for {
      input <- NativeWorkflowOperationOutput.workInputC(captured)
      current <- _work_order_c(plan)
      saved <- _work_order_c(plan.copy(work = captured))
      savedcontext = _retained_program_repair_context(saved.request.context, current.request.context)
      comparable = if (input.repairToolEvidence.isEmpty) plan.input.copy(repairToolEvidence = None) else plan.input
      _ <- if (captured.handle == plan.work.handle && input.copy(operatingProfile = None) == comparable.copy(operatingProfile = None) &&
          saved.request.copy(input = None, context = savedcontext) == current.request.copy(input = None) &&
          saved.presentation == current.presentation) Consequence.unit
        else F.invalid("Retained program repair crosses its WorkOrder intent or generation")
    } yield ()

    private def _restore_program_repair_c(plan: Prepared, progress: ProgramRepair.Progress): Consequence[Prepared] = for {
      work <- ProgramRepair.workC(progress.material)
      _ <- _program_repair_work_matches_c(plan, work)
      input <- NativeWorkflowOperationOutput.workInputC(work)
    } yield plan.copy(work = work, input = input)

    // A caller handoff follows the two provider records without a File effect.
    // The retained provider assignment anticipated two further File records;
    // project only those revision-bound fields onto the actual caller frontier.
    private def _claude_repair_fallback(status: String): Boolean =
      Set("not-started", "refused", "timed-out")(status)

    private def _grouped_caller_context(progress: ProgramRepair.Progress): Option[String] =
      ProgramRepair.workC(progress.material).flatMap(NativeWorkflowOperationOutput.workInputC).toOption
        .flatMap(ProgramRepair.groupedCallerContext(progress, _, d.target.root))

    private def _restore_program_repair_caller_c(plan: Prepared, progress: ProgramRepair.Progress): Consequence[Prepared] = for {
      captured <- ProgramRepair.workC(progress.material)
      savedInput <- NativeWorkflowOperationOutput.workInputC(captured)
      saved <- _work_order_c(plan.copy(work = captured))
      current <- _work_order_c(plan)
      binding = progress.providerBindings.headOption.getOrElse(progress.attempt.binding)
      grouped = ProgramRepair.groupedCallerContext(progress, savedInput, d.target.root)
      actual = progress.claude.filter(_.value.outcome.exists(value => _claude_repair_fallback(value.status)))
        .fold(progress.attempt.record.revision.value)(_.record.revision.value)
      comparable = if (savedInput.repairToolEvidence.isEmpty) plan.input.copy(repairToolEvidence = None) else plan.input
      providerSlots = ProgramRepair.providerSlots(progress.material.followupSlotsVersion)
      nosend = IncludedAttempt.repairPreparationNotDispatched(progress.attempt)
      actualslots = if (nosend) 2 else providerSlots
      savedcontext = _retained_program_repair_context(saved.request.context, current.request.context)
      expected = binding.sourceRevision + providerSlots + 2
      _ <- if ((nosend || grouped.nonEmpty || progress.attempt.outcome.exists(_.status == "caller-execution") ||
          progress.claude.exists(_.value.outcome.exists(value => _claude_repair_fallback(value.status)))) && progress.application.isEmpty &&
          actual == binding.sourceRevision + actualslots && plan.input.sourceRevision == actual.toString &&
          savedInput.sourceRevision == expected.toString && binding.session == plan.input.instanceIdentity &&
          progress.attempt.record.identity.value == binding.session &&
          binding.continuation == saved.request.continuationId.value &&
          saved.request.continuationId.value == binding.session + ":ordered-repair:" + expected &&
          current.request.continuationId.value == binding.session + ":ordered-repair:" + actual &&
          saved.request.expectedRevision.value == (expected + 1).toString &&
          current.request.expectedRevision.value == (actual + 1).toString &&
          plan.pending.revision.value == actual + 1 &&
          savedInput.strategyContext.forall(_.sourceRevision == expected.toString) &&
          savedInput.copy(sourceRevision = plan.input.sourceRevision, operatingProfile = None,
            strategyContext = savedInput.strategyContext.map(_.copy(sourceRevision = actual.toString))) == comparable.copy(operatingProfile = None) &&
          captured.handle == plan.work.handle && saved.presentation == current.presentation &&
          saved.request.copy(continuationId = current.request.continuationId,
            expectedRevision = current.request.expectedRevision, input = None,
            context = savedcontext.copy(snapshot = savedcontext.snapshot.copy(
              evidenceRevision = current.request.context.snapshot.evidenceRevision))) == current.request.copy(input = None) &&
          saved.request.context.snapshot.evidenceRevision.contains(expected.toString) &&
          current.request.context.snapshot.evidenceRevision.contains(actual.toString)) Consequence.unit
        else F.invalid("Caller program repair crosses its retained WorkOrder or provider-only frontier")
      profile <- savedInput.operatingProfile.map(Consequence.success)
        .getOrElse(F.invalid("Generic caller repair has no retained operating profile"))
      scope = profile.workScope.map(value => value.copy(identity = current.request.continuationId.value,
        evidence = value.evidence.map(x => if (x == binding.session + "@" + expected) binding.session + "@" + actual else x)))
      input = plan.input.copy(operatingProfile = Some(profile.copy(workScope = scope)))
      context = grouped.fold(current.request.context) { detail =>
        current.request.context.copy(summary = current.request.context.summary + "\n\n" + detail)
      }
      order = current.copy(requirement = saved.requirement,
        request = current.request.copy(input = current.request.input.map(_.copy(value = input)), context = context))
    } yield plan.copy(input = input, work = plan.work.copy(current = order))

    private def _semantic_frontier_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      fallbackreason: Option[String] = None):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      for {
        _ <- cursor.dependencySourceDirection.filter(_.target.canonicalOrigin.nonEmpty)
          .fold(Consequence.unit) { direction =>
            cursor.hostPublicationDirections.reverse.find(saved =>
              HostPublication.isCanonicalTargetSchema(saved.direction.target.schemaVersion) &&
                saved.direction.target.candidate.dependencySourceCapture.exists(_.direction == direction)) match {
              case Some(saved) => CanonicalSource.currentC(direction, d, core, saved)
              case None => CanonicalSource.currentC(direction, d, core)
            }
          }
        semantic <- cursor.controller.next match {
          case value: O.Semantic => Consequence.success(value)
          case _ => F.invalid("current frontier has no assigned semantic work")
        }
        _ <- if (cursor.controller.stage == O.Stage.Implementation) cursor.validationRepair.fold(Consequence.unit) {
          case (original, direction) => GoalPhaseValidationRepairAdoption.beforeFirstWorkC(original, direction, d, core)
        } else Consequence.unit
        _ <- if (_is_review_kind(semantic.key.kind.toString))
          GoalPhaseNativeReview.requireInstallationC(d.reviewInstallation).map(_ => ()) else Consequence.unit
        wire <- if (_is_review_kind(semantic.key.kind.toString) && cursor.nativeReview.isEmpty && cursor.consumedProviderReview.isEmpty)
          _start_native_review_c(source, cursor, semantic, core)
        else for {
        context <- _review_context_c(cursor, semantic.key.kind.toString)
        checkfailure <- _check_failure_context_c(cursor, semantic.key.kind.toString)
        publicationfailure <- _publication_failure_context_c(cursor, semantic.key.kind.toString)
        initial <- _request(source, cursor, semantic, context, checkfailure, publicationfailure)
        route <- if ((initial.kind == "RepairStep" && _active_reserved_alternative(cursor).exists(_.generation == semantic.key.generation)) ||
            _repair_planning(cursor, initial.kind).nonEmpty ||
            cursor.nativeReview.nonEmpty || cursor.consumedProviderReview.nonEmpty || cursor.nativeProgramRepair.exists(_.complete) ||
            cursor.nativeProgramRepair.exists(progress => IncludedAttempt.repairPreparationNotDispatched(progress.attempt)) ||
            (initial.providerDecline.nonEmpty && cursor.strategicAttempt.isEmpty)) Consequence.success(Right(initial))
          else _strategic_route_c(source, cursor, semantic, initial, core)
        wire <- route match {
          case Left(wait) => Consequence.success(wait)
          case Right(input) => for {
            draft <- _prepare_semantic_c(source, cursor, input)
            plan <- _issue_assigned_c(draft.copy(validation = cursor.validation, nativeReview = cursor.nativeReview,
              nativeProgramRepair = cursor.nativeProgramRepair, compilerNoSendReason = _compiler_no_send_reason(cursor)), _provider_failures(cursor, input.kind), core,
              if (cursor.nativeProgramRepair.exists(_.complete)) None else cursor.strategicAttempt, fallbackreason,
              cursor.consumedProviderReview)
            _ = if (_owned_native_review(plan).isEmpty && _owned_program_repair(plan).isEmpty && !_claude_review_eligible(plan)) {
              val session = source.current.identity.value
              val assignment = _assigned_id(plan.source, plan.input).value
              val kind = plan.input.kind
              val origin = plan.input.checkFailure.map(failure =>
                GoalPhaseCompilePackage.validationSource(session, failure.validation).identity).getOrElse(assignment)
              val step = plan.input.stepIdentity.getOrElse(cursor.controller.plan.phase)
              val tree = plan.input.candidate.map(_.tree).getOrElse("")
              val tool = if (kind == "RepairStep") "semantic-repair" else "semantic-work"
              val reason = if (plan.input.checkFailure.nonEmpty) "retained-check-failure" else "ordinary-assignment"
              GoalPhaseRepairExecutionLog.record(core, d, session, step, tree, origin, assignment,
                tool, "issued", reason, Some(assignment), Some(kind), Some(assignment))
            }
            value <- if (_owned_native_review(plan).nonEmpty) _complete_native_review_c(plan, core)
              else if (_owned_program_repair(plan).nonEmpty) _complete_program_repair_c(plan, core)
              else if (_claude_review_eligible(plan)) _claude_review_advance_c(plan, core).flatMap {
                case Some(result) => Consequence.success(result)
                case None => _work_output_c(plan, core)
              }
              else _work_output_c(plan, core)
          } yield value
        }
        } yield wire
      } yield {
        val result = wire.copy(validation = wire.validation.orElse(cursor.validation.map(saved =>
          NativeWorkflowOperationOutput.goalValidation(saved.payload))))
        if (result.findingRecording.nonEmpty) result
        else NativeWorkflowOperationOutput.withFindingRecording(result, cursor.findings)
      }

    private def _semantic_draft_c(source: F.Session, cursor: Cursor, semantic: O.Semantic): Consequence[Prepared] =
      for {
        context <- _review_context_c(cursor, semantic.key.kind.toString)
        checkfailure <- _check_failure_context_c(cursor, semantic.key.kind.toString)
        publicationfailure <- _publication_failure_context_c(cursor, semantic.key.kind.toString)
        input <- _request(source, cursor, semantic, context, checkfailure, publicationfailure)
        prepared <- _prepare_semantic_c(source, cursor, input)
      } yield prepared

    private def _prepare_semantic_c(source: F.Session, cursor: Cursor, input: S.Request): Consequence[Prepared] = {
      val phasefixcheckdeferred = cursor.controller.phaseFixCheckDeferral.nonEmpty ||
        _initial_phase_provenance(cursor).exists(admission => admission.phaseFixCheckDeferred &&
          input.checkFailure.exists(_.validation.sourceRevision == admission.payload.validationSourceRevision))
      _prepare_assigned_c(source, input, cursor.from, cursor.controller,
        if (_is_review(input) || input.kind == "TriageStep") cursor.candidate else None, cursor.documentpolicy, cursor.findings,
        cursor.dependencyApprovals, cursor.dependencyAdmission, cursor.dependencyChain, cursor.dependencySourceDirection,
        cursor.consumptionDirection, cursor.stepReviewRequest.map(_.reason), _source_history_failure_provenance(cursor),
        phasefixcheckdeferred, _admission_reuse_summary(input.kind, cursor.validation),
        _step_evidence_notice(cursor, input.kind))
        .map(_.copy(validation = cursor.validation, nativeReview = cursor.nativeReview,
          nativeProgramRepair = cursor.nativeProgramRepair, compilerNoSendReason = _compiler_no_send_reason(cursor),
          repairPlanning = _repair_planning(cursor, input.kind),
          usedReviewFollowups = _used_review_followups(cursor, input.stepIdentity,
            input.candidate.orElse(cursor.validation.map(_.payload.candidate))),
          lastSemanticResult = cursor.lastresult, reviewMaterial = _selected_review_material(cursor, input)))
    }

    private def _start_native_review_c(source: F.Session, cursor: Cursor, semantic: O.Semantic,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      _provider_configuration_c(source, core).flatMap { block =>
        val codexonly = cursor.reissuedUnknownReview.isEmpty && cursor.dailyReviewRetry.isEmpty &&
          !NativeReviewAttempt.automaticReissue(cursor.from) && WorkflowAiDispatch.selectsCodexOnlyReview(core)
        if (block.nonEmpty || codexonly || cursor.reissuedUnknownReview.nonEmpty || cursor.dailyReviewRetry.nonEmpty ||
            _core_review_runner(core).nonEmpty ||
            !_is_review_kind(semantic.key.kind.toString))
          _start_single_native_review_c(source, cursor, semantic, core, block, codexonly)
        else _start_grouped_review_c(source, cursor, semantic, core).flatMap {
          case Some(value) => Consequence.success(value)
          case None => _start_single_native_review_c(source, cursor, semantic, core, None)
        }
      }

    private def _core_review_runner(core: ActionCall.Core): Option[org.goldenport.cncf.spi.ai.runner.AiRunner] =
      WorkflowAiDispatch.selectTypedRunner(core).toOption.map(_._1).filter(GoalPhaseCoreReview.available(core, _))

    private def _claude_review_program(core: ActionCall.Core, prompt: String, packet: String,
      route: WorkflowAiDispatch.RouteProperties = ClaudeCode.reviewRoute): Either[String, String] = for {
      _ <- Either.cond(_suspended_review_policy.nonEmpty, (), "claude-review-evidence-storage-unavailable")
      _ <- Either.cond(!GoalPhaseNativeReviewPackage.hasSourceGaps(packet), (), "claude-review-package-source-gaps")
      text <- GoalPhaseApiReview.includedReviewSchema.toJsonStringC.toOption.toRight("claude-review-schema-unavailable")
      schema <- io.circe.parser.parse(text).left.map(_ => "claude-review-schema-unavailable")
      request <- ClaudeCode.reviewRequestC(core, prompt, schema, route).toOption.toRight("claude-review-recipe-unavailable")
      program <- ClaudeCode.registeredProgramC(core, request).toOption.toRight("claude-program-not-admitted")
    } yield program

    private def _claude_preparation_event(reason: String): String =
      if (reason == "retained-review-route-excludes-claude") "skip"
      else if (reason == "claude-program-not-admitted") "prelaunch-refused"
      else "not-evaluated"

    private def _claude_terminal_event(status: String): String = status match {
      case "skipped" => "skip"
      case "not-started" => "prelaunch-refused"
      case "uncertain" => "outcome-unknown"
      case _ => "route-result"
    }

    private def _review_provider_outcome(core: ActionCall.Core, opportunity: GoalPhaseRepairExecutionLog.Opportunity,
      binding: NativeReviewAttempt.Binding, outcome: NativeReviewAttempt.Outcome, evidence: String): Unit = {
      val facts = outcome.receipt.map(_.facts)
      if (NativeReviewAttempt.packageNonstart(outcome))
        GoalPhaseRepairExecutionLog.routesNotEvaluated(core, opportunity, binding.attempt, Some(binding.continuation),
          outcome.reason, Some(evidence), None, facts)
      else
        // A review that asks for evidence has the same reason in the log as a repair that does.
        GoalPhaseRepairExecutionLog.providerOutcome(core, opportunity, binding.continuation, binding.attempt,
          outcome.status, if (outcome.status == "context-request") "provider-context-incomplete" else outcome.reason, evidence, facts)
      if (outcome.status == "configuration-error")
        GoalPhaseRepairExecutionLog.claudeEvaluation(core, opportunity, binding.continuation, binding.attempt,
          "not-evaluated", outcome.reason, Some(evidence), outcome.receipt.map(_.facts))
    }

    /** The size excludes the API routes only. Claude Code records its own reason, or its own claim follows. */
    private def _oversized_review_events(core: ActionCall.Core, opportunity: GoalPhaseRepairExecutionLog.Opportunity,
      binding: NativeReviewAttempt.Binding, outcome: NativeReviewAttempt.Outcome, evidence: String,
      claude: Either[String, String]): Unit = {
      val (code, sizes) = GoalPhaseRepairExecutionLog.providerReason(outcome.reason, outcome.receipt.map(_.facts))
      val details = sizes.copy(inputSizeMeasured = Some(sizes.encodedBytes.nonEmpty))
      (("included-ai" -> "not-dispatched") +: Vector("local-ollama", "openai-daily", "openai-prepaid-credit")
        .map(_ -> "not-evaluated")).foreach { (tool, event) =>
        GoalPhaseRepairExecutionLog.record(core, d, binding.session, binding.step.getOrElse(binding.phase),
          binding.candidate.tree, binding.continuation, binding.attempt, tool, event, code, Some(evidence),
          Some(binding.kind), Some(binding.continuation), disposition = Some(event), details = details)
      }
      claude.left.foreach(reason => GoalPhaseRepairExecutionLog.claudeEvaluation(core, opportunity, binding.continuation,
        binding.attempt, _claude_preparation_event(reason), reason, Some(evidence)))
    }

    private def _start_grouped_review_c(source: F.Session, cursor: Cursor, semantic: O.Semantic,
      core: ActionCall.Core): Consequence[Option[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]] = for {
      anticipated <- NativeReviewAttempt.anticipatedGroupedC(cursor.from)
      current <- cursor.candidate.flatMap(_.payload.candidate).map(Consequence.success)
        .getOrElse(F.invalid("grouped review candidate is missing"))
      prior = cursor.priorReviews.findLast(value => value.kind == semantic.key.kind.toString &&
        (value.kind == "ReviewPhase" || cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(step => value.step.contains(step.identity))))
      checks <- cursor.controller.checksReceipt.map(Consequence.success)
        .getOrElse(F.invalid("grouped review checks are missing"))
      intervening <- prior.filter(_.candidate != current).map(value =>
        GoalPhaseNativeReviewPackage.interveningC(core, value, current, checks).map(Some(_)))
        .getOrElse(Consequence.success(None))
      draft <- _semantic_draft_c(source, cursor.copy(from = anticipated, interveningReview = intervening), semantic)
      _ <- _preissue_c(draft, core)
      _ <- if (GoalPhaseQualification.satisfied(d, draft.controller, draft.validation, core)) Consequence.unit
        else F.invalid("grouped review cannot dispatch before required qualification")
      captured <- _capture_assigned_c(draft, Vector.empty, core, resolveCaller = false)
      capturedOrder <- _work_order_c(captured)
      independent = capturedOrder.requirement.disposition.exists(d => d.placement == ExecutionPlacement.Delegated &&
        d.independence == ExecutionIndependence.Required)
      selection = WorkflowAiDispatch.selectTypedRunner(core)
      choice = captured.input.operatingProfile.flatMap(_.dispatch).flatMap(policy =>
        WorkflowAiDispatch.includedReviewDecision(policy, selection.isRight, independent,
          captured.input.review.exists(_.dependencyValidations.isEmpty)))
      chosenProfile = captured.input.operatingProfile.map(profile => profile.copy(dispatchDecision = choice.orElse(profile.dispatchDecision),
        fallbackDecision = choice.flatMap(_ => profile.dispatchDecision)))
      chosenInput = captured.input.copy(operatingProfile = chosenProfile)
      chosenOrder = capturedOrder.copy(request = capturedOrder.request.copy(input =
        capturedOrder.request.input.map(_.copy(value = chosenInput))))
      prepared = captured.copy(input = chosenInput, work = captured.work.copy(current = chosenOrder))
      order <- _work_order_c(prepared)
      originalBinding <- NativeReviewAttempt.bindingC(cursor.from, prepared.input, order)
      prepaid = selection.toOption.exists(_._2) && WorkflowAiDispatch.ordinaryPhasePrepaid(core)
      binding = originalBinding.copy(groupedVerifiedFree = Option.when(!prepaid)(true),
        prepaidRouting = Option.when(prepaid)(true))
      actual <- NativeWorkflowOperationOutput.goalWorkRequestC(prepared.work, core)
      resource <- _native_review_resource_c(prepared, core)
      limit <- GoalPhaseApiReview.packageLimitC(core)
      eligible = selection.toOption.exists(_._2) && binding.origin.nonEmpty &&
        binding.profile.flatMap(_.dispatchDecision).exists(_.transport == "api") &&
        prepared.input.review.exists(_.dependencyValidations.isEmpty)
      issueScope = Option.when(prepared.input.kind == "ReviewStep")(prepared.input.issues.toVector.flatMap(_.issues)
        .filter(GoalPhaseFixIssues.relevant(prepared.input, _)).map(_.identity).toSet)
      // Grouped replies cannot carry issue dispositions. Step re-review
      // also needs the single review's retained finding-specific context and follow-up route.
      coverage = GoalPhaseFixIssues.reviewCoverage(prepared.input)
      groupeligible = eligible && prepared.reviewMaterial.isEmpty &&
        coverage.requiredIdentities.isEmpty && !coverage.issues.exists(GoalPhaseFixIssues.unresolved) &&
        (prepared.input.kind != "ReviewStep" || (prior.isEmpty && issueScope.forall(_.isEmpty)))
      packets <- if (groupeligible) GoalPhaseApiReview.groupedNativePackagesC(actual, resource, limit, core, issueScope)
        else Consequence.success(None)
      ready = packets.flatMap { values =>
        val finalized = values.map { packet => for {
          json <- io.circe.parser.parse(packet.text).toOption
          kind <- WorkflowAiThinkingPolicy.WorkKind.fromWire(prepared.input.kind).toOption
          contract = json.hcursor.downField("contract").focus.map(_.noSpaces).toVector
          scope = WorkflowAiDispatch.Scope(binding.continuation, kind, prepared.input.purpose,
            Some(binding.candidate.tree), contract, prepared.input.checksReceipt.toVector, "GoalPhaseWorkResult")
          encoded <- WorkflowAiDispatch.finalizeNativeReview(scope, packet.text, limit).toOption
          text = encoded.packet.noSpaces
          if text == packet.text
          prompt <- GoalPhaseApiReview.nativeReviewPrompt(text, limit).toOption
          criteria <- GoalPhaseApiReview.coverageCriteria(text)
        } yield (packet, prompt, criteria) }
        Option.when(finalized.size == 2 && finalized.forall(_.nonEmpty))(finalized.flatten)
      }
      result <- ready match {
        case None => Consequence.success(None)
        case Some(pair) =>
          val selections = pair.map { case (packet, (prompt, _), _) =>
            _claude_review_program(core, prompt, packet.text)
          }
          val program = selections match {
            case Vector(Right(first), Right(second)) if first == second => Right(first)
            case _ => Left(selections.collectFirst { case Left(reason) => reason }
              .getOrElse("claude-grouped-program-mismatch"))
          }
          val opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, binding.session, binding.step.getOrElse(binding.phase),
            binding.candidate.tree, binding.continuation, binding.kind)
          def _log_claude_(attempt: NativeReviewAttempt.Binding, outcome: NativeReviewAttempt.Outcome,
            eligible: Boolean, evidence: String): Unit = {
            val reason = if (outcome.status == "completed") Some("not-evaluated" -> "prior-route-satisfied")
              else if (outcome.status == "configuration-error" || NativeReviewAttempt.packageNonstart(outcome)) None
              else if (!eligible) Some("not-evaluated" ->
                (if (outcome.reason == "grouped-first-not-completed") outcome.reason else "prior-review-outcome-ineligible"))
              else program.left.toOption.map(code => _claude_preparation_event(code) -> code)
            reason.foreach { case (event, code) =>
              GoalPhaseRepairExecutionLog.claudeEvaluation(core, opportunity, attempt.continuation, attempt.attempt,
                event, code, Some(evidence))
            }
          }
          def digest(text: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)).map(b => f"${b & 0xff}%02x").mkString
          def _invoke_(index: Int, attempt: NativeReviewAttempt.Binding, retained: InstanceRecord): NativeReviewAttempt.Outcome = {
            val (packet, (prompt, requires), criteria) = pair(index)
            if (digest(packet.text) != packet.scope.packetSha256)
              NativeReviewAttempt.skipped("grouped-packet-digest-mismatch")
            else GoalPhaseRepairExecutionLog.withProviderDispatch(core, opportunity, attempt.continuation, attempt.attempt,
              retained.identity.value + "@" + retained.revision.value,
              prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong, Some(limit.toLong)) {
              _invoke_native_review(attempt, prompt, requires, criteria, packet.text, core, selection)
            }
          }
          val caller = for {
            profile <- binding.profile
            scope <- profile.workScope
            fallback <- profile.fallbackDecision
          } yield (profile, scope, fallback)
          for {
            profile <- caller.fold(Consequence.success(binding.profile)) { (profile, scope, fallback) =>
              WorkflowAiDispatch.resolveFreshCallerC(core, scope, fallback).map(decision =>
                Some(profile.copy(fallbackDecision = Some(decision))))
            }
            groupedBinding = binding.copy(profile = profile, claudeProgram = program.toOption)
            initial = NativeReviewAttempt.GroupedCheckpoint(groupedBinding, resource, pair(0)._1.scope, pair(1)._1.scope,
              "intent", None, None)
            intended <- NativeReviewAttempt.saveGroupedC(source, d.configuration, core, cursor.from, initial)
            first = _invoke_(0, groupedBinding, intended)
            firstValue = initial.copy(phase = "first-result", firstOutcome = Some(first))
            firstSaved <- NativeReviewAttempt.saveGroupedC(source, d.configuration, core, intended, firstValue)
            firstref = firstSaved.identity.value + "@" + firstSaved.revision.value
            _ = _review_provider_outcome(core, opportunity, groupedBinding, first, firstref)
            _ = _log_claude_(groupedBinding, first, ClaudeCode.ReviewStore.groupedInitialEligible(firstValue), firstref)
            _ <- NativeReviewAttempt.configurationStopC(groupedBinding, Some(first))
            next <- if (first.status == "uncertain" &&
                !NativeReviewAttempt.returnedResultRejection(NativeReviewAttempt.Attempt(groupedBinding, Some(first))))
              F.waitC(firstSaved, "Grouped review retained", first.reason).flatMap(_after_native_c(source, cursor, _, core))
            else {
              val secondIntent = firstValue.copy(phase = "second-intent")
              for {
              secondSaved <- NativeReviewAttempt.saveGroupedC(source, d.configuration, core, firstSaved, secondIntent)
              secondBinding = groupedBinding.copy(attempt = NativeReviewAttempt.followupRequestId(groupedBinding))
              second = if (first.status == "completed" || groupedBinding.claudeProgram.nonEmpty &&
                  ClaudeCode.ReviewStore.groupedInitialEligible(firstValue)) _invoke_(1, secondBinding, secondSaved)
                else NativeReviewAttempt.skipped("grouped-first-not-completed")
              finalValue = secondIntent.copy(phase = "result", secondOutcome = Some(second))
              finalSaved <- NativeReviewAttempt.saveGroupedC(source, d.configuration, core, secondSaved, finalValue)
              secondref = finalSaved.identity.value + "@" + finalSaved.revision.value
              _ = _review_provider_outcome(core, opportunity, secondBinding, second, secondref)
              _ = _log_claude_(secondBinding, second, ClaudeCode.ReviewStore.groupedEligibleOrdinals(finalValue).contains(2), secondref)
              _ <- NativeReviewAttempt.configurationStopC(secondBinding, Some(second))
              advanced <- F.waitC(finalSaved, "Grouped review retained", second.reason).flatMap(_after_native_c(source, cursor, _, core))
              } yield advanced
            }
          } yield Some(next)
      }
    } yield result

    /** Earlier releases sent a retry by a separate daily-only call. Their records stay readable. */
    private def _retained_retry_daily(prior: NativeReviewAttempt.Retained): Option[Boolean] =
      if (prior.value.outcome.exists(outcome => NativeReviewAttempt.timeout(prior.value.binding, outcome).nonEmpty))
        prior.value.binding.dailyOnly else Some(true)

    private def _review_retry_prepaid(cursor: Cursor, dailyonly: Option[Boolean]): Option[Boolean] =
      if (dailyonly.contains(true)) None
      else cursor.dailyReviewRetry.orElse(cursor.reissuedUnknownReview).flatMap(_.value.binding.prepaidRouting)

    private def _start_single_native_review_c(source: F.Session, cursor: Cursor, semantic: O.Semantic,
      core: ActionCall.Core, configurationblock: Option[GoalPhaseOperatingProfiles.ProviderBlock],
      codexonly: Boolean = false): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      anticipated <- NativeReviewAttempt.anticipatedC(cursor.from, Some(2))
      current <- cursor.candidate.flatMap(_.payload.candidate).map(Consequence.success)
        .getOrElse(F.invalid("native re-review candidate is missing"))
      prior = cursor.priorReviews.findLast(value => value.kind == semantic.key.kind.toString &&
        (value.kind == "ReviewPhase" || cursor.controller.plan.steps.lift(cursor.controller.cursor).exists(step => value.step.contains(step.identity))))
      checks <- cursor.controller.checksReceipt.map(Consequence.success)
        .getOrElse(F.invalid("native re-review checks are missing"))
      intervening <- prior.filter(_.candidate != current).map(value =>
        GoalPhaseNativeReviewPackage.interveningC(core, value, current, checks).map(Some(_)))
        .getOrElse(Consequence.success(None))
      draft <- _semantic_draft_c(source, cursor.copy(from = anticipated, interveningReview = intervening), semantic)
      _ <- _preissue_c(draft, core)
      _ <- if (GoalPhaseQualification.satisfied(d, draft.controller, draft.validation, core)) Consequence.unit
        else F.invalid("native review cannot dispatch before required qualification")
      prospective = _assigned_id(source, draft.input).value
      preflight = GoalPhaseRepairExecutionLog.phaseOpportunity(d, source.current.identity.value,
        draft.input.stepIdentity.getOrElse(cursor.controller.plan.phase), current.tree, prospective, draft.input.kind)
      _ <- configurationblock.filter(_.fatal).fold(Consequence.unit) { block =>
        GoalPhaseRepairExecutionLog.routesNotEvaluated(core, preflight, prospective, Some(prospective),
          block.reason, None, Some(block))
        Consequence.configurationInvalid("GoalPhase review provider preflight: " + block.detail)
      }
      captured <- _capture_assigned_c(draft, Vector.empty, core)
      capturedOrder <- _work_order_c(captured)
      independent = capturedOrder.requirement.disposition.exists(d => d.placement == ExecutionPlacement.Delegated &&
        d.independence == ExecutionIndependence.Required)
      selection = WorkflowAiDispatch.selectTypedRunner(core)
      block = configurationblock.orElse(captured.input.operatingProfile.flatMap(GoalPhaseOperatingProfiles.providerAssignmentBlock)
        .map(value => if (value.reason == GoalPhaseOperatingProfiles.providerPolicyExcluded)
          value.copy(resolvedSource = _provider_policy_source(core)) else value))
      refusal = selection.left.toOption.filter(value => _provider_runner_stop(value.wire)).map(_.wire)
      _ <- block.filter(_.fatal).map(_.reason).orElse(refusal.filter(_ => block.isEmpty)).fold(Consequence.unit) { reason =>
        GoalPhaseRepairExecutionLog.routesNotEvaluated(core, preflight, prospective, Some(prospective), reason, None, block)
        Consequence.configurationInvalid("GoalPhase review provider preflight: " + block.map(_.detail).getOrElse(reason))
      }
      choice = captured.input.operatingProfile.flatMap(_.dispatch).flatMap(policy =>
        WorkflowAiDispatch.includedReviewDecision(policy, !codexonly && selection.isRight,
          independent, captured.input.review.exists(r => r.dependencyValidations.isEmpty)))
      // An approved reissue preserves the original fallback rather than resolving
      // another launch under changed host defaults.
      chosenProfile = captured.input.operatingProfile.map(profile => profile.copy(dispatchDecision = choice.orElse(profile.dispatchDecision),
        fallbackDecision = choice.flatMap { _ =>
          cursor.reissuedUnknownReview match {
            case Some(prior) => prior.value.binding.profile.flatMap(_.fallbackDecision).filter(decision =>
              profile.dispatch.exists(WorkflowAiDispatch.fallbackDecisionValid(_, decision)))
            case None => profile.dispatchDecision
          }
        }))
      chosenInput = captured.input.copy(operatingProfile = chosenProfile)
      chosenOrder = capturedOrder.copy(request = capturedOrder.request.copy(input =
        capturedOrder.request.input.map(_.copy(value = chosenInput))))
      prepared = captured.copy(input = chosenInput, work = captured.work.copy(current = chosenOrder))
      order <- _work_order_c(prepared)
      initialBinding <- NativeReviewAttempt.bindingC(cursor.from, prepared.input, order)
      coreRoute = choice.nonEmpty && block.isEmpty && cursor.reissuedUnknownReview.isEmpty && cursor.dailyReviewRetry.isEmpty &&
        !NativeReviewAttempt.automaticReissue(cursor.from) && _core_review_runner(core).nonEmpty
      prepaid = if (cursor.reissuedUnknownReview.nonEmpty || cursor.dailyReviewRetry.nonEmpty)
        _review_retry_prepaid(cursor, None)
        else Option.when(!coreRoute && !codexonly && selection.toOption.exists(_._2) && WorkflowAiDispatch.ordinaryPhasePrepaid(core))(true)
      evidenceenabled <- GoalPhaseApiReview.evidenceSelectionC(core)
      originalreview = cursor.reissuedUnknownReview.orElse(cursor.dailyReviewRetry)
      unselectedBinding = initialBinding.copy(prepaidRouting = prepaid,
        reviewRouting = originalreview.fold(initialBinding.reviewRouting)(_.value.binding.reviewRouting),
        selectedEvidence = Option.when(evidenceenabled)(true), coreRouting = Option.when(coreRoute)(true))
      _ <- if (unselectedBinding.usesPrepaidRouting && !selection.toOption.exists(_._2))
        Consequence.configurationInvalid("Retained prepaid native review requires the typed phase provider runner")
      else Consequence.unit
      _ <- if (cursor.reissuedUnknownReview.forall(prior => NativeReviewAttempt.reissueSuccessorMatches(prior, unselectedBinding)))
        Consequence.unit else F.invalid("Review reissue crosses its retained candidate, checks or independent authority")
      _ <- if (cursor.dailyReviewRetry.forall(_.value.binding.sameReview(unselectedBinding))) Consequence.unit
        else F.invalid("Daily review successor crosses its retained candidate, checks or independent authority")
      continuationEnabled = selection.toOption.exists { case (runner, phase) => phase &&
        WorkflowAiDispatch.selectedSupportsContinuation(core, runner) }
      exchange = (attempt: String) => Option.when(continuationEnabled)(WorkflowAiDispatch.initialContinuation(
        WorkflowAiDispatch.continuationScope(unselectedBinding.continuation, unselectedBinding.candidate.tree,
          prepared.input.selectedPlan.effectiveAcceptance.asJson.noSpaces + "\n" + unselectedBinding.checksReceipt, attempt)))
      reviewinput <- block match {
        case Some(value) => Consequence.success(ReviewInput(Left(NativeReviewAttempt.routePreflight(value))))
        case None if codexonly => Consequence.success(ReviewInput(Left(NativeReviewAttempt.skipped("runtime-api-route-not-selected"))))
        case None => _prepared_review_input_c(prepared, unselectedBinding, core, selection)
      }
      packet = reviewinput.packet
      correction = cursor.reissuedUnknownReview.flatMap(NativeReviewAttempt.rejectedResultRetryCorrection)
      input = packet.flatMap { case (_, text, limit) =>
        GoalPhaseApiReview.nativeReviewPrompt(text, limit, correction).left.map(bytes =>
          NativeReviewAttempt.measuredPackageOversized(bytes, limit))
          .flatMap { (prompt, acceptance) => GoalPhaseApiReview.coverageCriteria(text)
            .map(criteria => (prompt, acceptance, criteria, text))
            .toRight(NativeReviewAttempt.skipped("complete-review-package-unavailable")) }
      }
      oversized = input.left.exists(value => NativeReviewAttempt.packageOversizedOutcome(Some(value)))
      claudeRoute = ClaudeCode.routeOfReview(oversized)
      coreLimit = GoalPhaseCoreReview.largeLimit
      coreLarge = WorkflowAiDispatch.RouteProperties(GoalPhaseCoreReview.largeCapability, 0, coreLimit,
        None, true, WorkflowAiDispatch.RouteBilling.Subscription)
      coreLargeInput <- if (coreRoute && oversized)
        _prepared_review_input_c(prepared, unselectedBinding, core, selection, claude = true, large = Some(coreLarge)).map(Some(_))
        else Consequence.success(None)
      largePacket <- if (!coreRoute && oversized && correction.isEmpty && independent && selection.toOption.exists(_._2) &&
          cursor.reissuedUnknownReview.isEmpty && cursor.dailyReviewRetry.isEmpty)
        _prepared_review_input_c(prepared, unselectedBinding, core, selection, claude = true, large = Some(claudeRoute)).map(_.packet)
        else Consequence.success(packet)
      claude = if (coreRoute || cursor.reissuedUnknownReview.nonEmpty || cursor.dailyReviewRetry.nonEmpty)
        Left("retained-review-route-excludes-claude")
      else if (!independent) Left("independent-disposition-unavailable")
      else if (!selection.toOption.exists(_._2)) Left("claude-review-requires-phase-provider-runner")
      else for {
        text <- if (oversized) largePacket.map(_._2).left.map(NativeReviewAttempt.noSendDetail)
          else input.map(_._4).left.map(NativeReviewAttempt.noSendDetail)
        prompt <- if (oversized) GoalPhaseApiReview.includedReviewPrompt(text, claudeRoute.inputBytes,
            ceiling = claudeRoute.inputBytes).map(_._1).left.map(bytes =>
            s"claude-review-package-too-large: request=$bytes bytes, limit=${claudeRoute.inputBytes} bytes")
          else input.map(_._1).left.map(NativeReviewAttempt.noSendDetail)
        program <- _claude_review_program(core, prompt, text, claudeRoute)
      } yield program
      binding = unselectedBinding.copy(claudeProgram = claude.toOption,
        verifiedFreePolicy = Option.when(coreRoute ||
          (!codexonly && !unselectedBinding.usesPrepaidRouting && selection.toOption.exists(_._2)))(true))
      _ <- if (NativeReviewAttempt.automaticReissue(cursor.from) &&
          (choice.isEmpty || !NativeReviewAttempt.automaticReissueBinding(binding)))
        Consequence.configurationInvalid("Automatic daily review reissue requires the typed phase provider runner and an eligible API review selection")
      else Consequence.unit
      _ <- if (cursor.dailyReviewRetry.nonEmpty) input.fold(skipped => Consequence.configurationInvalid(
          "Cannot resume the native review: " + NativeReviewAttempt.noSendDetail(skipped)), _ => Consequence.unit)
        else Consequence.unit
      limit <- GoalPhaseApiReview.packageLimitC(core)
      // The complete plan of a divided review is known and kept before its first send.
      divided <- reviewinput.evidence.filter(_ => !coreRoute && oversized && selection.exists(_._2)) match {
        case None => Consequence.success(None)
        case Some(evidence) => GoalPhaseApiReview.splitTokensC(core).flatMap(tokens => if (tokens == 0) Consequence.success(None)
          else if (!ClaudeCode.ReviewStore.storage(d.configuration.workflowStore.name, d.continuations).exists(WorkflowEvidenceSplit.Store.available(core, _)))
            Consequence.success(Some(Left("group-result-storage-unavailable")))
          else evidence.splitC(limit, tokens).map(Some(_)))
      }
      planned = divided.map(_.fold(reason => io.circe.Json.obj("refused" -> io.circe.Json.fromString(reason)), value => WorkflowEvidenceSplit.record(value.split)))
      initial = NativeReviewAttempt.Attempt(binding, None, planned.map(WorkflowEvidenceSplit.recorded(reviewinput.decision, _))
        .orElse(coreLargeInput.flatMap(_.decision)).orElse(reviewinput.decision))
      intended <- NativeReviewAttempt.saveC(source, d.configuration, core, cursor.from, initial)
      evidence = intended.identity.value + "@" + intended.revision.value
      opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, binding.session, binding.step.getOrElse(binding.phase),
        binding.candidate.tree, binding.continuation, binding.kind)
      rounds <- divided.flatMap(_.toOption).flatMap(value => reviewinput.request.map(value -> _)) match {
        case None => Consequence.success(None)
        case Some((value, request)) => _review_groups_c(prepared, binding, value, request.workResource, limit, core, selection, exchange,
          opportunity, evidence).map(Some(_))
      }
      joining = rounds.flatMap(_.joining).map(_.copy(correction = correction))
      send = joining.orElse(input.toOption.map((_, requireacceptance, criteria, text) =>
        ReviewSend(text, limit, requireacceptance, criteria, reviewinput.selected, correction)))
      coreSend = coreLargeInput match {
        case None => send
        case Some(large) => large.packet.toOption.flatMap { case (_, text, _) => for {
          (_, required) <- GoalPhaseApiReview.nativeReviewPrompt(text, coreLimit, ceiling = coreLimit).toOption
          criteria <- GoalPhaseApiReview.coverageCriteria(text)
        } yield ReviewSend(text, coreLimit, required, criteria, large.selected) }
      }
      coreFirst <- if (coreRoute) (coreSend, _core_review_runner(core)) match {
        case (Some(value), Some(runner)) => _core_first_review_c(source, intended, binding, value, limit, core, runner).map(Some(_))
        case _ => Consequence.success(Some(CoreReviewRound(NativeReviewAttempt.skipped("core-review-not-started"))))
      } else Consequence.success(None)
      observed = coreFirst.map(value => (value.outcome, None, None)).orElse(
        rounds.flatMap(_.stop).map(value => (value, None, None))).orElse(send.map { value =>
        GoalPhaseRepairExecutionLog.withProviderDispatch(core, opportunity, binding.continuation, binding.attempt, evidence,
          value.prompt().fold(0L)(_.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong), Some(limit.toLong)) {
          _first_review_round(binding, value, core, selection, exchange)
        }
      }).getOrElse((input.left.toOption.get, None, None))
      (answered, continuation, firstPrompt) = observed
      grouped = rounds.map(value => WorkflowEvidenceSplit.recorded(reviewinput.decision, value.record))
      // Without a joined verdict the review is still too large for this route, and the next route takes it.
      kept = joining.isEmpty || Set("context-request", "uncertain", "configuration-error")(answered.status) ||
        (answered.status == "completed" && WorkflowEvidenceSplit.admits(grouped, answered.result.map(_.outcome)))
      outcome = if (kept) answered else input.left.toOption.get
      firstValue = initial.copy(outcome = Some(outcome), evidence = (if (kept) grouped else rounds.map(value =>
        WorkflowEvidenceSplit.recorded(reviewinput.decision, value.record.mapObject(_.add("joiningOutcome", io.circe.Json.obj(
          "status" -> io.circe.Json.fromString(answered.status), "reason" -> io.circe.Json.fromString(answered.reason),
          "tokens" -> NativeReviewAttempt.usedTokens(answered).fold(io.circe.Json.Null)(io.circe.Json.fromLong))))))).orElse(initial.evidence))
      saved <- NativeReviewAttempt.saveC(source, d.configuration, core, intended, firstValue)
      resultref = saved.identity.value + "@" + saved.revision.value
      _ = if (!kept) _review_provider_outcome(core, opportunity, NativeReviewAttempt.answering(binding, answered), answered, resultref)
      _ = if (NativeReviewAttempt.packageOversizedOutcome(Some(outcome)))
        _oversized_review_events(core, opportunity, binding, outcome, resultref, claude)
      else if (!coreRoute && input.isLeft && rounds.isEmpty)
        GoalPhaseRepairExecutionLog.routesNotEvaluated(core, opportunity, binding.attempt, Some(binding.continuation),
          outcome.reason, Some(resultref), block, outcome.receipt.map(_.facts))
      else _review_provider_outcome(core, opportunity, NativeReviewAttempt.answering(binding, outcome), outcome, resultref)
      _ <- NativeReviewAttempt.configurationStopC(binding, Some(outcome))
      first = NativeReviewAttempt.Retained(saved, firstValue)
      followup <- NativeReviewAttempt.followupIntent(firstValue).fold(F.invalid, Consequence.success)
      followupSaved <- NativeReviewAttempt.saveFollowupC(source, d.configuration, core, first, saved, followup)
      followupOutcome <- if (outcome.status != "context-request") Consequence.success(NativeReviewAttempt.skippedFollowup(outcome))
        else if (coreRoute) (coreFirst, coreSend, reviewinput.request, _core_review_runner(core)) match {
          case (Some(previous), Some(value), Some(request), Some(runner)) =>
            _core_evidence_review_c(source, followupSaved, binding, prepared.input, request.workResource,
              value, previous, limit, core, runner)
          case _ => Consequence.success(NativeReviewAttempt.skipped("followup-evidence-unavailable"))
        }
        else (send, reviewinput.request, selection) match {
          case (Some(value), Some(request), Right(_)) =>
            _evidence_review_round(binding, prepared.input, request.workResource, value, outcome, core, selection,
              continuation, firstPrompt).map { second =>
              if (second.status == "completed" && !WorkflowEvidenceSplit.admits(grouped, second.result.map(_.outcome)))
                NativeReviewAttempt.Outcome("terminated-failure", "review-context-incomplete", second.receipt) else second
            }
          case (_, _, Left(reason)) => Consequence.success(NativeReviewAttempt.skipped(reason.wire))
          case _ => Consequence.success(NativeReviewAttempt.skipped("followup-evidence-unavailable"))
        }
      completedFollowup <- NativeReviewAttempt.followupResult(followup, followupOutcome).fold(F.invalid, Consequence.success)
      finalSaved <- NativeReviewAttempt.saveFollowupC(source, d.configuration, core, first, followupSaved, completedFollowup)
      _ = if (outcome.status == "context-request" && followupOutcome.status != "not-dispatched")
        _review_provider_outcome(core, opportunity, binding.copy(attempt = followup.requestId), followupOutcome,
          finalSaved.identity.value + "@" + finalSaved.revision.value)
      _ <- NativeReviewAttempt.configurationStopC(binding.copy(attempt = followup.requestId), Some(followupOutcome))
      combined = NativeReviewAttempt.combinedFollowupUsage(completedFollowup)
      _ = if (send.nonEmpty && !NativeReviewAttempt.packageOversizedOutcome(Some(outcome))) {
        val reason = if (outcome.status == "completed" || followupOutcome.status == "completed")
          Some("not-evaluated" -> "prior-route-satisfied")
        else if (outcome.status == "context-request") Some("not-evaluated" -> "retained-review-followup-owns-route")
        else if (!ClaudeCode.ReviewStore.eligible(firstValue))
          Some("not-evaluated" -> "prior-review-outcome-ineligible")
        else claude.left.toOption.map(code => _claude_preparation_event(code) -> code)
        reason.foreach { case (event, code) =>
          GoalPhaseRepairExecutionLog.claudeEvaluation(core, opportunity, binding.continuation, binding.attempt,
            event, code, Some(resultref))
        }
      }
      detail = followupOutcome.reason + combined.map((in, out) => s"; combined input tokens=$in, output tokens=$out")
        .orElse(NativeReviewAttempt.combinedFollowupTokens(completedFollowup).map(total => s"; combined total tokens=$total")).getOrElse("")
      result <- F.waitC(finalSaved, "Native review route retained", detail).flatMap(_after_native_c(source, cursor, _, core))
    } yield result

    private def _native_review_input_c(plan: Prepared, binding: NativeReviewAttempt.Binding, core: ActionCall.Core,
      selection: Either[WorkflowAiDispatch.RunnerRefusal, (org.goldenport.cncf.spi.ai.runner.AiRunner, Boolean)], released: Boolean = false,
      claude: Boolean = false, large: Option[WorkflowAiDispatch.RouteProperties] = None): Consequence[ReviewPacket] =
      _prepared_review_input_c(plan, binding, core, selection, released, claude, large).map(_.packet)

    /** The evidence of this review. The reader opens the frozen candidate only. */
    private def _selected_review(plan: Prepared, binding: NativeReviewAttempt.Binding, core: ActionCall.Core,
      actual: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult, resource: String, owned: Vector[String],
      context: GoalPhaseNativeReview.Context, issuescope: Option[Set[String]], followup: Boolean,
      material: Option[io.circe.Json], sharedindex: Option[Either[String, WorkflowEvidenceSelection.Index]]):
        GoalPhaseApiReview.SelectedReview =
      new GoalPhaseApiReview.SelectedReview(actual, resource, issuescope, followup, () => {
        val indexed = sharedindex.fold(
          GoalPhaseNativeReviewPackage.candidateIndexC(core, binding.candidate.tree, (context.changedPaths ++ owned).distinct)
            .map(value => Right(value): Either[String, WorkflowEvidenceSelection.Index]))(Consequence.success)
        indexed.map(_.flatMap { index =>
          val applicable = plan.input.selectedPlan.effectiveAcceptance.toVector.flatMap(GoalPhaseAcceptanceBoundary.applicable(_, plan.input.kind))
          val conditions = applicable.map(c => ReviewEvidenceSelection.Condition(c.identity, c.description))
          val checks = context.checks.map(receipt => ReviewEvidenceSelection.Check(receipt.identity,
            if (receipt.exitCode.contains(0)) WorkflowEvidenceForm.Verdict.Passed else WorkflowEvidenceForm.Verdict.Failed,
            binding.checksReceipt))
          ReviewEvidenceSelection.request(ReviewEvidenceSelection.Input(
            WorkflowEvidenceForm.Candidate("sm-workflow", binding.candidate.tree),
            if (conditions.nonEmpty) conditions else Vector(ReviewEvidenceSelection.Condition(
              plan.input.stepIdentity.getOrElse(plan.input.selectedPlan.phase) + "-purpose", plan.input.purpose)),
            owned, context.diff, checks), index)
        })
      }, material, requireSinglePackage = plan.reviewMaterial.nonEmpty)

    private def _review_material_needed(plan: Prepared, context: GoalPhaseNativeReview.Context): Boolean =
      plan.input.kind == "ReviewStep" && (plan.reviewMaterial.nonEmpty ||
        context.priorReviews.exists(prior => prior.kind == "ReviewStep" && prior.step == plan.input.stepIdentity &&
          prior.result.findings.nonEmpty))

    private def _review_material_index_c(core: ActionCall.Core, input: S.Request, candidate: O.Snapshot,
      required: Vector[String], context: GoalPhaseNativeReview.Context, selection: Option[GoalPhaseReviewMaterial.Selection]):
        Consequence[Either[String, WorkflowEvidenceSelection.Index]] = {
      val named = (context.changedPaths ++ required ++ selection.toVector.flatMap(value =>
        "build.sbt" +: GoalPhaseReviewMaterial.explicitSourcePaths(input, value))).distinct
      GoalPhaseNativeReviewPackage.candidateIndexC(core, candidate.tree, named)
        .map(value => Right(value): Either[String, WorkflowEvidenceSelection.Index])
        .recoverWith(_ => Consequence.success(Left("candidate-sources-unavailable")))
    }

    private def _review_material_c(plan: Prepared, core: ActionCall.Core, limit: Int,
      index: Option[Either[String, WorkflowEvidenceSelection.Index]]): Consequence[Option[io.circe.Json]] =
      index match {
        case None => Consequence.success(None)
        case Some(selected) =>
          val unavailable = io.circe.Json.obj("unavailable" -> "review-validation-receipt-unavailable".asJson)
          plan.validation.fold(Consequence.success(Option(unavailable))) { validation =>
            GoalPhaseReviewMaterial.selectC(core, plan.input, validation, selected, limit, plan.reviewMaterial)
              .map(value => Option.unless(value.isNull)(value))
          }
      }

    private def _prepared_review_input_c(plan: Prepared, binding: NativeReviewAttempt.Binding, core: ActionCall.Core,
      selection: Either[WorkflowAiDispatch.RunnerRefusal, (org.goldenport.cncf.spi.ai.runner.AiRunner, Boolean)], released: Boolean = false,
      claude: Boolean = false, large: Option[WorkflowAiDispatch.RouteProperties] = None): Consequence[ReviewInput] = {
      import GoalPhaseApiReview.NativePackagePreparation
      def _skip_(reason: String) = Left(NativeReviewAttempt.skipped(reason))
      if (selection.isLeft && !claude) Consequence.success(ReviewInput(_skip_(selection.left.toOption.map(_.wire).getOrElse(WorkflowAiDispatch.RunnerRefusal.Unavailable.wire))))
      else if (binding.origin.isEmpty) Consequence.success(ReviewInput(_skip_("independent-disposition-unavailable")))
      else if (plan.input.review.exists(_.dependencyValidations.nonEmpty))
        Consequence.success(ReviewInput(_skip_("dependency-review-context-unavailable")))
      else if (!released && !binding.profile.flatMap(_.dispatchDecision).exists(_.transport == "api"))
        Consequence.success(ReviewInput(_skip_("independent-disposition-unavailable")))
      else for {
        required <- (if (plan.input.kind == "ReviewPhase") Consequence.success(plan.input.selectedPlan.steps.flatMap(_.ownedPaths).distinct)
          else plan.input.selectedPlan.steps.find(step => plan.input.stepIdentity.contains(step.identity)).map(_.ownedPaths)
            .map(Consequence.success).getOrElse(F.invalid("native review has no selected Step source inventory")))
        limit <- large.map(route => Consequence.success(route.inputBytes)).getOrElse(GoalPhaseApiReview.packageLimitC(core))
        actual <- NativeWorkflowOperationOutput.goalWorkRequestC(plan.work, core)
        resource <- _native_review_resource_c(plan, core)
        context <- plan.input.review.map(Consequence.success).getOrElse(F.invalid("native review has no issued source and checks"))
        index <- if (!_review_material_needed(plan, context))
          Consequence.success(Option.empty[Either[String, WorkflowEvidenceSelection.Index]])
        else _review_material_index_c(core, plan.input, binding.candidate, required, context, plan.reviewMaterial).map(Some(_))
        material <- _review_material_c(plan, core, limit, index)
        issuescope = Some(GoalPhaseFixIssues.reviewCoverage(plan.input).knownIdentities.toSet)
        selected = Option.when(binding.selectsEvidence)(_selected_review(plan, binding, core, actual, resource, required, context,
          issuescope, followup = !released && !binding.dailyOnly.contains(true) && large.forall(_.followup),
          material = material, sharedindex = index))
        prepare = (preparationLimit: Int, bounded: Boolean) =>
          GoalPhaseApiReview.measuredNativePackageC(actual, resource, preparationLimit, required, issuescope, material) { bytes =>
            GoalPhaseNativeReviewPackage.measuredMaterialC(core, binding.candidate.tree, context.changedPaths,
              context.diff, bytes, required, allowBounded = bounded)
          }
        packet <- selected.fold(GoalPhaseApiReview.selectNativePackageC(limit)(prepare))(evidence =>
          GoalPhaseApiReview.selectNativePackageC(limit, evidence.packageC)(prepare))
        used = packet match {
          case NativePackagePreparation.Ready(text) => Some(text)
          case _ => None
        }
        request = org.simplemodeling.textus.smworkflow.value.GoalPhaseApiReviewInput(binding.session, resource,
          binding.attempt, "native-runtime-package", Some(true))
      } yield ReviewInput(packet match {
        case NativePackagePreparation.Oversized(minimum, maximum) => Left(NativeReviewAttempt.packageOversized(minimum, maximum))
        case NativePackagePreparation.Unavailable => _skip_("complete-review-package-unavailable")
        case NativePackagePreparation.Ready(text) if released && !claude => Right((request, text, limit))
        case NativePackagePreparation.Ready(text) =>
          _finalized_review_packet(plan, binding, text, limit, if (large.nonEmpty) limit else WorkflowAiDispatch.reviewMaximumBytes)
            .map(value => Right((request, value, limit))).getOrElse(_skip_("complete-review-package-unavailable"))
      }, selected.flatMap(evidence => used.flatMap(evidence.prepared)), selected.flatMap(_.decision(used)), selected, Some(request))
    }

    private def _finalized_review_packet(plan: Prepared, binding: NativeReviewAttempt.Binding, text: String, limit: Int,
      ceiling: Int): Option[String] = for {
      json <- io.circe.parser.parse(text).toOption
      kind <- WorkflowAiThinkingPolicy.WorkKind.fromWire(plan.input.kind).toOption
      contract = json.hcursor.downField("contract").focus.map(_.noSpaces).toVector
      scope = WorkflowAiDispatch.Scope(binding.continuation, kind, plan.input.purpose,
        Some(binding.candidate.tree), contract, plan.input.checksReceipt.toVector, "GoalPhaseWorkResult")
      encoded <- WorkflowAiDispatch.finalizeNativeReview(scope, text, limit, ceiling).toOption
    } yield encoded.packet.noSpaces

    /** One review package with all that its rounds need. */
    private final case class ReviewSend(packet: String, limit: Int, requireAcceptance: Boolean, criteria: Vector[String],
      prepared: Option[ReviewEvidenceSelection.Prepared], correction: Option[String] = None, integration: Boolean = false) {
      def prompt(change: Option[String] = None): Option[String] =
        GoalPhaseApiReview.nativeReviewPrompt(packet, limit, change.orElse(correction)).toOption.map(_._1)
      def resolvable(id: String): Boolean = prepared.exists(value => GoalPhaseBoundedContext.resolvable(value.request, id))
    }
    private type ReviewSelection = Either[WorkflowAiDispatch.RunnerRefusal, (org.goldenport.cncf.spi.ai.runner.AiRunner, Boolean)]
    private type NewExchange = String => Option[WorkflowAiDispatch.ContinuationExchange]

    private final case class CoreReviewRound(outcome: NativeReviewAttempt.Outcome,
      sent: Option[(String, GoalPhaseCoreReview.Entry, GoalPhaseReviewRouteAdmission.Effect)] = None)

    private def _core_first_review_c(source: F.Session, checkpoint: InstanceRecord, binding: NativeReviewAttempt.Binding,
      send: ReviewSend, limit: Int, core: ActionCall.Core, runner: org.goldenport.cncf.spi.ai.runner.AiRunner): Consequence[CoreReviewRound] =
      GoalPhaseApiReview.nativeReviewPrompt(send.packet, send.limit, ceiling = send.limit).toOption match {
        case Some((prompt, _)) => _core_send_review_c(source, checkpoint, binding, send, prompt, limit, core, runner)
        case None => Consequence.success(CoreReviewRound(NativeReviewAttempt.skipped("core-review-not-started")))
      }

    private def _core_send_review_c(source: F.Session, checkpoint: InstanceRecord, binding: NativeReviewAttempt.Binding,
      send: ReviewSend, prompt: String, limit: Int, core: ActionCall.Core, runner: org.goldenport.cncf.spi.ai.runner.AiRunner,
      continuation: Option[GoalPhaseReviewRouteAdmission.Continuation] = None, prior: Option[GoalPhaseCoreReview.Entry] = None,
      retainedSource: Option[String] = None): Consequence[CoreReviewRound] = {
      val noSend = CoreReviewRound(NativeReviewAttempt.skipped("core-review-not-started"))
      val route = for { storage <- _suspended_review_policy; routing <- binding.reviewRouting } yield (storage, routing)
      route.fold(Consequence.success(noSend)) { (storage, routing) =>
        val localContinuation = continuation.filter(_.route == "local-ollama")
        val request = GoalPhaseReviewRouteAdmission.Request(GoalPhaseReviewRouteAdmission.Work(
          binding.session, binding.continuation, binding.candidate.tree, binding.revision.toString),
          localContinuation.fold(binding.attempt)(_.request), continuation)
        val expected = NativeReviewAttempt.Expected(send.requireAcceptance, Some(send.criteria),
          Some(send.packet), retainedSource, send.resolvable)
        val schema = GoalPhaseApiReview.packageReviewSchema(send.packet)
        GoalPhaseCoreReview.wireC(request, routing, prompt, send.criteria, binding.checksReceipt, schema)
          .map(Some(_)).recoverWith(_ => Consequence.success(None)).flatMap {
          case None => Consequence.success(noSend)
          case Some(wire) =>
            wire.entry(limit, prior).filter(entry => entry != GoalPhaseCoreReview.Entry.Large ||
              WorkflowAiDispatch.selectedSupportsCapability(core, runner, GoalPhaseCoreReview.largeCapability)) match {
              case None => Consequence.success(noSend)
              case Some(entry) =>
                val store = GoalPhaseReviewRouteAdmission.managed(core, storage)
                val current = () => F.sessionC(source.current.identity.value, d, definition, core)
                  .map(_.current.revision == checkpoint.revision)
                val judge = NativeReviewAttempt.judge(binding, expected, lastRound = prior.nonEmpty)
                val result = try GoalPhaseCoreReview.executeC(runner, wire, entry, limit, store, current, judge)(using core.executionContext)
                  catch { case NonFatal(_) => F.invalid("AI Core review result is unconfirmed") }
                result match {
                  case Consequence.Success((response, effect)) =>
                    val verified = NativeReviewAttempt.coreObservation(binding, response, effect, expected, localContinuation.nonEmpty)
                    val outcome = if (prior.nonEmpty && verified.status == "context-request")
                      NativeReviewAttempt.Outcome("terminated-failure", "provider-terminal-failure", verified.receipt)
                      else verified
                    Consequence.success(CoreReviewRound(outcome, effect.map(value => (prompt, entry, value))))
                  case Consequence.Failure(_) =>
                    Consequence.success(CoreReviewRound(NativeReviewAttempt.Outcome("uncertain", "provider-result-unconfirmed")))
                }
              }
        }
      }
    }

    private def _core_evidence_review_c(source: F.Session, checkpoint: InstanceRecord, binding: NativeReviewAttempt.Binding,
      input: S.Request, resource: String, send: ReviewSend, first: CoreReviewRound, limit: Int, core: ActionCall.Core,
      runner: org.goldenport.cncf.spi.ai.runner.AiRunner): Consequence[NativeReviewAttempt.Outcome] =
      first.sent.filter(_._3.disposition == "needs-evidence").fold(
        Consequence.success(NativeReviewAttempt.skipped("followup-evidence-unavailable"))) { (original, entry, effect) =>
        val request = NativeReviewAttempt.followupRequestId(binding)
        val continuation = GoalPhaseReviewRouteAdmission.Continuation(binding.attempt, effect.attempt, effect.route,
          effect.model, request)
        val ceiling = if (entry == GoalPhaseCoreReview.Entry.Large) GoalPhaseCoreReview.largeLimit else limit
        val outcome = first.outcome
        def _measure_(material: Either[String, String]): Either[String, NativeReviewAttempt.FollowupSend] =
          NativeReviewAttempt.measuredFollowup(outcome, material, original, ceiling, retainedByProvider = false,
            ceiling = ceiling)
        val exact = if (outcome.missingSource.nonEmpty)
          NativeReviewAttempt.prepareSourceFollowupC(core, binding, input, outcome, resource, send.packet, ceiling).map(_measure_)
        else if (outcome.missingItems.nonEmpty)
          Consequence.success(NativeReviewAttempt.prepareItemsFollowup(binding, input, outcome, resource, send.packet,
            send.prepared, original, ceiling, retainedByProvider = false, ceiling = ceiling))
        else Consequence.success(_measure_(NativeReviewAttempt.prepareCheckFollowup(binding, input, outcome, resource,
          send.packet, Vector.empty, ceiling, Some(core))))
        exact.flatMap {
          case Left(reason) => Consequence.success(NativeReviewAttempt.skipped(reason))
          case Right(value) => _core_send_review_c(source, checkpoint, binding.copy(attempt = request),
            send, value.prompt, limit, core, runner, Some(continuation), Some(entry), Some(value.material)).map(_.outcome)
        }
      }

    /** The first round. An unusable request for evidence goes back once with the reason. */
    private def _first_review_round(binding: NativeReviewAttempt.Binding, send: ReviewSend, core: ActionCall.Core,
      selection: ReviewSelection, exchange: NewExchange):
      (NativeReviewAttempt.Outcome, Option[WorkflowAiDispatch.ContinuationExchange], Option[String]) = {
      type Sent = (String, NativeReviewAttempt.Outcome, Option[WorkflowAiDispatch.ContinuationExchange], Option[String], Option[String])
      def _sent_(suffix: String, change: Option[String]): Sent = {
        var returned = Option.empty[io.circe.Json]
        val attempt = binding.attempt + suffix
        val continuation = exchange(attempt)
        val prompt = send.prompt(change)
        val outcome = prompt.fold(NativeReviewAttempt.skipped("followup-input-limit-exceeded"))(
          _invoke_native_review(binding.copy(attempt = attempt), _, send.requireAcceptance, send.criteria, send.packet, core, selection,
            continuation, resolvable = send.resolvable, observe = record => returned = Some(record), integration = send.integration))
        val correction = returned.filter(record => outcome.status == "terminated-failure" &&
          GoalPhaseApiReview.unusableRequest(send.packet, record)).map(GoalPhaseApiReview.requestCorrection(send.packet, _, send.resolvable))
        (suffix, outcome, continuation, correction, prompt)
      }
      val first = _sent_("", None)
      // A correction that does not fit is not sent.
      val sends = Vector(first) ++ first._4.filter(change => send.prompt(Some(change)).nonEmpty)
        .map(change => _sent_(NativeReviewAttempt.correctionSend, Some(change)))
      val (suffix, outcome, continuation, _, prompt) = sends.last
      (NativeReviewAttempt.answeredBy(suffix, sends.init.map(s => s._1 -> s._2), outcome), continuation, prompt)
    }

    /** Resolve provider context before choosing evidence, then send the exact prompt that fit. */
    private def _evidence_review_round(binding: NativeReviewAttempt.Binding, input: S.Request, resource: String,
      send: ReviewSend, first: NativeReviewAttempt.Outcome, core: ActionCall.Core, selection: ReviewSelection,
      exchange: Option[WorkflowAiDispatch.ContinuationExchange], firstPrompt: Option[String]): Consequence[NativeReviewAttempt.Outcome] = {
      val metadata = first.receipt.flatMap(_.facts.asObject).toVector.flatMap(_.toVector)
        .flatMap((key, value) => value.asString.map(key -> _)).toMap
      val previous = exchange.flatMap(_.followup(metadata))
      val canResend = exchange.forall(_.completedWithoutPrevious) &&
        selection.exists(_._2) && binding.profile.flatMap(_.dispatchDecision).nonEmpty
      firstPrompt.filter(_ => previous.nonEmpty || canResend) match {
        case None => Consequence.success(NativeReviewAttempt.skipped("followup-evidence-unavailable"))
        case Some(original) =>
          val retained = previous.nonEmpty
          val limit = if (!retained && first.receipt.exists(_.provider.contains("ollama")))
            math.min(send.limit, GoalPhaseBoundedContext.localInputBytes) else send.limit
          def measure(material: Either[String, String]): Either[String, NativeReviewAttempt.FollowupSend] =
            NativeReviewAttempt.measuredFollowup(first, material, original, limit, retained)
          val material = if (first.missingSource.nonEmpty)
            NativeReviewAttempt.prepareSourceFollowupC(core, binding, input, first, resource, send.packet, limit).map(measure)
          else if (first.missingItems.nonEmpty)
            Consequence.success(NativeReviewAttempt.prepareItemsFollowup(binding, input, first, resource, send.packet,
              send.prepared, original, limit, retained))
          else Consequence.success(measure(NativeReviewAttempt.prepareCheckFollowup(binding, input, first, resource,
            send.packet, Vector.empty, limit, Some(core))))
          material.map {
            case Left(reason) => NativeReviewAttempt.skipped(reason)
            case Right(exact) =>
              val observed = _invoke_native_review(binding.copy(attempt = binding.attempt + NativeReviewAttempt.followupSend),
                exact.prompt, send.requireAcceptance, send.criteria, send.packet, core, selection, previous, Some(exact.material),
                resolvable = send.resolvable, lastround = true, integration = send.integration)
              if (observed.status == "context-request") NativeReviewAttempt.Outcome("terminated-failure",
                "review-context-incomplete", observed.receipt) else observed
          }
      }
    }

    /** What the groups gave. `stop` ends the attempt, because a send may still have an unknown result. `joining` is the
      * package of the review that decides. Without both the review stays too large for its route. */
    private final case class GroupedRounds(record: io.circe.Json, stop: Option[NativeReviewAttempt.Outcome] = None,
      joining: Option[ReviewSend] = None)

    /** Reviews the groups one after the other. A group that is already stored is not sent. The first group without a
      * result ends the division, so no tokens are used for a verdict that cannot be reached. */
    private def _review_groups_c(plan: Prepared, binding: NativeReviewAttempt.Binding, review: GoalPhaseApiReview.SplitReview,
      resource: String, limit: Int, core: ActionCall.Core, selection: ReviewSelection, exchange: NewExchange,
      opportunity: GoalPhaseRepairExecutionLog.Opportunity, evidence: String): Consequence[GroupedRounds] = {
      type Rounds = (Vector[WorkflowEvidenceSplit.Result], Vector[io.circe.Json], Option[NativeReviewAttempt.Outcome], Boolean)
      val policy = ClaudeCode.ReviewStore.storage(d.configuration.workflowStore.name, d.continuations)
      def _send_(text: String, prepared: ReviewEvidenceSelection.Prepared): Option[ReviewSend] = for {
        packet <- _finalized_review_packet(plan, binding, text, limit, WorkflowAiDispatch.reviewMaximumBytes)
        (_, requireacceptance) <- GoalPhaseApiReview.nativeReviewPrompt(packet, limit).toOption
        criteria <- GoalPhaseApiReview.coverageCriteria(packet)
      } yield ReviewSend(packet, limit, requireacceptance, criteria, Some(prepared))
      def _result_(ordinal: Int, outcome: NativeReviewAttempt.Outcome): Option[WorkflowEvidenceSplit.Result] =
        outcome.result.filter(_ => outcome.status == "completed").map(value => WorkflowEvidenceSplit.Result(ordinal, true, value.outcome,
          value.summary, value.findings, value.acceptance.toVector.flatMap(_.conditions.map(c => (c.identity, c.status, c.detail)))))
      def _dispatch_(group: NativeReviewAttempt.Binding, send: ReviewSend): Consequence[NativeReviewAttempt.Outcome] = {
        val (first, continuation, firstPrompt) = GoalPhaseRepairExecutionLog.withProviderDispatch(core, opportunity,
          binding.continuation, group.attempt, evidence,
          send.prompt().fold(0L)(_.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong), Some(limit.toLong)) {
          _first_review_round(group, send, core, selection, exchange)
        }
        if (first.status != "context-request") Consequence.success(first)
        else _evidence_review_round(group, plan.input, resource, send, first, core, selection, continuation, firstPrompt).map { second =>
          val sends = first.earlier.toVector.flatten.map(s => s.suffix -> NativeReviewAttempt.Outcome(s.status, s.reason, s.receipt)) :+
            (first.answered.getOrElse("") -> first)
          NativeReviewAttempt.answeredBy(NativeReviewAttempt.followupSend, sends, second)
        }
      }
      val rounds = review.split.groups.foldLeft(Consequence.success((Vector.empty, Vector.empty, None, true): Rounds)) { (prior, group) =>
        prior.flatMap {
          case state @ (_, _, _, false) => Consequence.success(state)
          case (results, records, _, _) =>
            val own = binding.copy(attempt = binding.attempt + ":group:" + group.ordinal)
            val prepared = for {
              text <- review.group(group)
              send <- _send_(text, group.prepared)
              content <- WorkflowEvidenceSplit.Store.content(binding, send.packet)
            } yield (send, content)
            prepared match {
              case None => Consequence.success((results, records, None, false))
              case Some((send, content)) => for {
                stored <- policy.fold(Consequence.success(Option.empty[(NativeReviewAttempt.Binding, NativeReviewAttempt.Outcome)]))(
                  WorkflowEvidenceSplit.Store.loadC(core, _, own, content))
                pair <- stored match {
                  case Some(value) => Consequence.success(value)
                  case None => _dispatch_(own, send).map(own -> _)
                }
                (sender, outcome) = pair
                _ = if (stored.isEmpty) _review_provider_outcome(core, opportunity, NativeReviewAttempt.answering(own, outcome), outcome, evidence)
                _ <- if (stored.isEmpty && outcome.status == "completed")
                  policy.fold(Consequence.unit)(WorkflowEvidenceSplit.Store.saveC(core, _, own, content, outcome)) else Consequence.unit
              } yield {
                val result = _result_(group.ordinal, outcome)
                val record = WorkflowEvidenceSplit.groupRecord(group.ordinal, sender.attempt, outcome.status, outcome.reason, content, stored.nonEmpty,
                  result, NativeReviewAttempt.usedTokens(outcome))
                (results ++ result, records :+ record, WorkflowEvidenceSplit.stopping(own, outcome), result.nonEmpty)
              }
            }
        }
      }
      rounds.map { (results, records, stop, complete) =>
        val base = WorkflowEvidenceSplit.record(review.split).mapObject(_.add("results", io.circe.Json.fromValues(records)))
        if (!complete) GroupedRounds(base, stop)
        else review.joining(results).flatMap((text, prepared) => _send_(text, prepared).toRight("complete-review-package-unavailable")) match {
          case Left(reason) => GroupedRounds(base.mapObject(_.add("refused", io.circe.Json.fromString(reason))))
          case Right(send) => GroupedRounds(base.mapObject(_.add("joiningBytes",
            io.circe.Json.fromInt(send.prompt().fold(0)(_.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)))),
            joining = Some(send.copy(integration = true)))
        }
      }
    }

    /** Every request of every native review goes to a provider here, and only here. A request with an unknown result is
      * not sent again. */
    private def _invoke_native_review(binding: NativeReviewAttempt.Binding, prompt: String, requireacceptance: Boolean,
      criteria: Vector[String], packet: String, core: ActionCall.Core, selection: Either[WorkflowAiDispatch.RunnerRefusal, (org.goldenport.cncf.spi.ai.runner.AiRunner, Boolean)],
      exchange: Option[WorkflowAiDispatch.ContinuationExchange] = None,
      retainedSource: Option[String] = None, resolvable: String => Boolean = _ => false,
      observe: io.circe.Json => Unit = _ => (), lastround: Boolean = false, integration: Boolean = false): NativeReviewAttempt.Outcome =
      try selection match {
        case Right((runner, usingPhaseRunner)) =>
          val result = GoalPhaseApiReview.packageLimitC(core).flatMap(limit => WorkflowAiThinkingPolicy.WorkKind.readC(binding.kind).map(_ -> limit)).flatMap { (kind, limit) =>
            val fallback = binding.profile.flatMap(_.fallbackDecision).filter(d => !binding.managesProviderOrder && d.transport == "codex")
            val routing = binding.reviewRouting.map(value => if (integration) value.forIntegration else value)
            val supported = usingPhaseRunner && WorkflowAiDispatch.selectedSupportsReviewRouting(core, runner)
            val purpose = io.circe.parser.parse(packet).toOption.flatMap(_.hcursor.get[String]("purpose").toOption)
              .getOrElse("Independent review")
            val scope = WorkflowAiDispatch.Scope(binding.attempt, kind, purpose, Some(binding.candidate.tree),
              Vector.empty, Vector(binding.checksReceipt), "GoalPhaseWorkResult")
            val generic = WorkflowAiDispatch.GenericWork(scope, binding.continuation, GoalPhaseApiReview.packageReviewSchema(packet),
              fallback.flatMap(_.codexRoute),
              binding.profile.flatMap(_.dispatchDecision).flatMap(_.executionClass).getOrElse("standard-work"),
              WorkflowAiDispatch.noLatencyLimitMillis, 0L, 65536, limit,
              binding.profile.flatMap(_.dispatchDecision).flatMap(decision =>
                if (usingPhaseRunner) WorkflowAiDispatch.phaseRequestedModel(decision, supported && routing.nonEmpty)
                else Some(decision.model)),
              phaseRoutingCapability = Option.when(usingPhaseRunner)(WorkflowAiDispatch.phaseRoutingCapability),
              workKind = Option.when(usingPhaseRunner)(WorkflowAiThinkingPolicy.WorkKind.IndependentReview), continuationExchange = exchange,
              verifiedFreeOnly = binding.verifiedFree)
            val work = routing.fold(generic)(generic.withReviewRouting(_, supported))
            val judge = NativeReviewAttempt.judge(binding, NativeReviewAttempt.Expected(requireacceptance, Some(criteria),
              Some(packet), retainedSource, resolvable), lastround)
            val context = GoalPhaseProviderMaterials.Context(binding.session, binding.continuation, binding.kind,
              binding.candidate, binding.checksReceipt, repository = Some(binding.repository), phase = Some(binding.phase))
            GoalPhaseProviderMaterials.observeC(core, context, binding.attempt, prompt) { supply =>
              WorkflowAiDispatch.dispatchRetainedC(runner, work, supply, core, Some(judge))(using core.executionContext)
            }
          }
          result match {
            case Consequence.Success(value) =>
              WorkflowAiDispatch.refusedAnswers(value).lastOption
                .filter(_ => value.disposition == WorkflowAiDispatch.Disposition.NoUsableAnswer).map(_.answer)
                .orElse(WorkflowRejectedProviderRecord.snapshot(value.record)).foreach(observe)
              NativeReviewAttempt.genericObservation(binding, value, requireAcceptance = requireacceptance,
                expectedCriteria = Some(criteria), packet = Some(packet), retainedSource = retainedSource,
                retainRejected = _retain_rejected_review(binding, criteria, core), resolvable = resolvable)
            case Consequence.Failure(conclusion) =>
              NativeReviewAttempt.dispatchFailure(conclusion, WorkflowAiDispatch.dailyConfigurationProperty(core))
          }
        case Left(reason) => NativeReviewAttempt.skipped(reason.wire)
      }
      catch { case NonFatal(_) => NativeReviewAttempt.Outcome("uncertain", "provider-result-unconfirmed") }

    private def _suspended_review_policy: Option[GoalPhaseSuspendedReviewRoute.Storage] =
      GoalPhaseSuspendedReviewRoute.storage(d.configuration.workflowStore.name, d.continuations)

    private def _claude_review_eligible(plan: Prepared): Boolean = plan.nativeReview.exists { retained =>
      retained.rejectedResultFallbackFrom.isEmpty && retained.value.binding.claudeProgram.nonEmpty &&
        retained.grouped.fold(ClaudeCode.ReviewStore.eligible(retained.value) &&
          retained.followup.forall(_.value.first.status != "context-request"))(grouped =>
          ClaudeCode.ReviewStore.groupedEligibleOrdinals(grouped.value).nonEmpty)
    }

    private def _claude_grouped_packets_c(plan: Prepared, grouped: NativeReviewAttempt.RetainedGrouped, resource: String,
      core: ActionCall.Core): Consequence[Vector[(String, Int)]] = for {
      actual <- NativeWorkflowOperationOutput.goalWorkRequestC(plan.work, core)
      limit <- GoalPhaseApiReview.packageLimitC(core)
      issueScope = Option.when(plan.input.kind == "ReviewStep")(plan.input.issues.toVector.flatMap(_.issues)
        .filter(GoalPhaseFixIssues.relevant(plan.input, _)).map(_.identity).toSet)
      ordinals = ClaudeCode.ReviewStore.groupedEligibleOrdinals(grouped.value)
      packets <- GoalPhaseApiReview.groupedNativePackagesC(actual, resource, limit, core, issueScope)
      selected <- packets.filter(_.map(_.scope) == Vector(grouped.value.first, grouped.value.second))
        .map(Consequence.success).getOrElse(F.invalid("Claude grouped review cannot reproduce its retained packets"))
    } yield ordinals.map(ordinal => selected(ordinal - 1).text -> limit)

    private type ClaudeReviewScope = ClaudeCode.ReviewStore.Scope
    private type ClaudeReviewRequest = org.goldenport.cncf.processexecution.ProcessExecutionRequest

    /** Reconstruct exactly the originally captured packet; no provider is
      * invoked while restoring its scope or checking an existing claim. */
    private def _claude_review_scopes_c(plan: Prepared, core: ActionCall.Core):
      Consequence[(ClaudeCode.ReviewStore.Storage, Vector[(ClaudeReviewScope, ClaudeReviewRequest)])] = for {
      retained <- plan.nativeReview.filter(_ => _claude_review_eligible(plan)).map(Consequence.success)
        .getOrElse(F.invalid("Claude review has no eligible retained provider outcome"))
      binding = retained.value.binding
      oversized = retained.grouped.isEmpty && NativeReviewAttempt.packageOversizedOutcome(retained.value.outcome)
      route = ClaudeCode.routeOfReview(oversized)
      program <- binding.claudeProgram.map(Consequence.success).getOrElse(F.invalid("Claude selection is missing"))
      policy <- ClaudeCode.ReviewStore.storage(d.configuration.workflowStore.name, d.continuations)
        .map(Consequence.success).getOrElse(F.invalid("Claude review needs the retained evidence store"))
      order <- _work_order_c(plan)
      _ <- if (binding.matches(plan.input) && binding.revision == plan.pending.revision.value &&
          binding.continuation == order.request.continuationId.value &&
          order.requirement.disposition.exists(value => value.placement == ExecutionPlacement.Delegated &&
            value.independence == ExecutionIndependence.Required && binding.origin.contains(value.originContextIdentity)))
        Consequence.unit else F.invalid("Claude selection crosses its issued independent review")
      _ <- if (GoalPhaseQualification.satisfied(d, plan.controller, plan.validation, core)) Consequence.unit
        else F.invalid("Claude review does not meet the retained check qualification")
      resource <- _native_review_resource_c(plan, core)
      data <- retained.grouped match {
        case Some(grouped) => _claude_grouped_packets_c(plan, grouped, resource, core)
        case None => _native_review_input_c(plan, binding, core, WorkflowAiDispatch.selectTypedRunner(core),
          released = true, claude = true, large = Option.when(oversized)(route)).flatMap(_.fold(
            value => F.invalid("Claude review packet unavailable: " + NativeReviewAttempt.noSendDetail(value)),
            value => Consequence.success(Vector(value._2 -> value._3))))
      }
      schemaText <- GoalPhaseApiReview.includedReviewSchema.toJsonStringC
      schema <- io.circe.parser.parse(schemaText).fold(_ => F.invalid("Claude review schema is invalid"), Consequence.success)
      scopes <- data.foldLeft(Consequence.success(Vector.empty[(ClaudeReviewScope, ClaudeReviewRequest)])) { (prior, packet) => for {
        result <- prior
        (text, limit) = packet
        _ <- if (!GoalPhaseNativeReviewPackage.hasSourceGaps(text)) Consequence.unit
          else F.invalid("Claude review packet has unresolved source gaps")
        prompt <- GoalPhaseApiReview.includedReviewPrompt(text, limit,
            ceiling = if (oversized) limit else WorkflowAiDispatch.reviewMaximumBytes).fold(
          _ => F.invalid("Claude review prompt exceeds its bound"), value => Consequence.success(value._1))
        criteria <- GoalPhaseApiReview.coverageCriteria(text).map(Consequence.success)
          .getOrElse(F.invalid("Claude review criteria are unavailable"))
        request <- ClaudeCode.reviewRequestC(core, prompt, schema, route)
        scope <- retained.grouped match {
          case Some(grouped) => ClaudeCode.ReviewStore.groupScopeC(resource, grouped.value, text, prompt, schema, criteria, program)
          case None => ClaudeCode.ReviewStore.scopeC(resource, retained.value, prompt, schema, criteria, program)
        }
      } yield result :+ (scope -> request)
      }
    } yield (policy, scopes)

    private def _claude_review_states_c(policy: ClaudeCode.ReviewStore.Storage, scopes: Vector[ClaudeReviewScope],
      core: ActionCall.Core): Consequence[Vector[ClaudeCode.ReviewStore.State]] =
      scopes.foldLeft(Consequence.success(Vector.empty[ClaudeCode.ReviewStore.State])) { (prior, scope) => for {
        saved <- prior
        observed <- ClaudeCode.ReviewStore.loadC(core, policy, scope)
      } yield saved :+ observed }

    private def _claude_external_admission_c(plan: Prepared, core: ActionCall.Core): Consequence[Unit] =
      if (!_claude_review_eligible(plan)) Consequence.unit else for {
        tuple <- _claude_review_scopes_c(plan, core)
        (policy, scopes) = tuple
        states <- _claude_review_states_c(policy, scopes.map(_._1), core)
        unresolved <- if (states.forall(_claude_review_terminal) && !states.exists(_claude_review_refused) && plan.nativeReview.exists(_.grouped.nonEmpty))
          _claude_review_completion_c(plan, policy, scopes.map(_._1), core).map(_.isEmpty)
          else Consequence.success(false)
        _ <- if (states.forall(_claude_review_terminal) && (states.exists(_claude_review_refused) || unresolved))
          Consequence.unit else F.invalid("Claude review owns or may own this WorkOrder; external completion is unavailable")
      } yield ()

    private def _retained_claude_result_c(plan: Prepared, submitted: ContinuationResult[S.Result],
      core: ActionCall.Core): Consequence[Unit] = for {
      tuple <- _claude_review_scopes_c(plan, core)
      (policy, scopes) = tuple
      actual <- _claude_review_completion_c(plan, policy, scopes.map(_._1), core)
      _ <- if (actual.exists(java.util.Objects.equals(_, submitted))) Consequence.unit
        else F.invalid("Claude completion differs from its exact retained process result")
    } yield ()

    private def _claude_review_completion_c(plan: Prepared, policy: ClaudeCode.ReviewStore.Storage,
      scopes: Vector[ClaudeReviewScope], core: ActionCall.Core): Consequence[Option[ContinuationResult[S.Result]]] =
      plan.nativeReview.flatMap(_.grouped) match {
        case Some(grouped) => scopes.foldLeft(Consequence.success(Vector.empty[ClaudeCode.ReviewStore.GroupedResult])) { (prior, scope) => for {
          saved <- prior
          verdict <- ClaudeCode.ReviewStore.groupedResultC(core, policy, scope)
        } yield saved :+ verdict }.flatMap(NativeReviewAttempt.groupedClaudeResultC(
          plan.work, grouped, grouped.value.workResource, _))
        case None => scopes match {
          case Vector(scope) => ClaudeCode.ReviewStore.completionC(core, policy, scope, plan.work).map(Some(_))
          case _ => F.invalid("Claude review requires one exact retained scope")
        }
      }

    private def _claude_event(plan: Prepared, binding: NativeReviewAttempt.Binding, nonce: String,
      event: String, reason: String, evidence: Option[String], core: ActionCall.Core): Unit =
      GoalPhaseRepairExecutionLog.record(core, d, binding.session, binding.step.getOrElse(binding.phase),
        binding.candidate.tree, binding.continuation, nonce, "claude-code", event, reason, evidence,
        Some(binding.kind), Some(binding.continuation))

    private def _complete_claude_review_c(plan: Prepared, policy: ClaudeCode.ReviewStore.Storage,
      scopes: Vector[ClaudeReviewScope], core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      submittedOption <- _claude_review_completion_c(plan, policy, scopes, core)
      submitted <- submittedOption.map(Consequence.success).getOrElse(F.invalid("grouped-review-verdict-not-reconciled"))
      internal = ContinuationResult[NativeWorkflowResultInput.Value](submitted.handle, submitted.runId,
        submitted.continuationId, submitted.expectedRevision, submitted.contextSnapshot,
        TypedValue(submitted.result.typeIdentity, submitted.result.value), submitted.resultReference,
        submitted.completionFacts, submitted.evidence)
      native <- _native_c(plan.source.storage)
      operation <- operationC(Some(core), native, Some(internal), claudeReview = true)
      request = ProtocolRequest(None, Some(F.completionOperation.service), F.completionOperation.operation, Nil, Nil, Nil)
      selected <- operation.createOperationRequest(request)
      command <- selected match {
        case value: CommandAction => Consequence.success(value)
        case _ => F.invalid("Claude review completion is not the bound canonical command")
      }
      call = command.createCall(core.copy(action = command))
      response <- call.execute()
      _ <- call.afterCommitResponseC(response)
      retained <- _claude_review_states_c(policy, scopes, core)
      _ = scopes.zip(retained).foreach {
        case (scope, ClaudeCode.ReviewStore.State.Finished(nonce, _)) =>
          _claude_event(plan, scope.prior.binding, nonce, "result-admitted", submitted.result.value.outcome,
            Some(ClaudeCode.ReviewStore.resultReference(scope).identity), core)
        case _ => ()
      }
      current <- F.sessionC(plan.pending.identity.value, d, definition, core)
      result <- _advance_session_c(current, core)
    } yield result

    /** None is permitted only after a retained, terminal refusal/nonstart. */
    private def _claude_review_advance_c(plan: Prepared, core: ActionCall.Core):
      Consequence[Option[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]] =
      if (!_claude_review_eligible(plan)) Consequence.success(None) else for {
        tuple <- _claude_review_scopes_c(plan, core)
        (policy, selected) = tuple
        result <- _advance_claude_review_scopes_c(plan, policy, selected, core, fresh = false)
      } yield result

    private def _claude_review_refused(state: ClaudeCode.ReviewStore.State): Boolean = state match {
      case ClaudeCode.ReviewStore.State.Finished(_, result) => Set("not-started", "refused", "timed-out")(result.status)
      case _ => false
    }

    private def _claude_review_terminal(state: ClaudeCode.ReviewStore.State): Boolean = state match {
      case ClaudeCode.ReviewStore.State.Finished(_, result) => result.status == "completed" || _claude_review_refused(state)
      case _ => false
    }

    private def _advance_claude_review_scopes_c(plan: Prepared, policy: ClaudeCode.ReviewStore.Storage,
      selected: Vector[(ClaudeReviewScope, ClaudeReviewRequest)], core: ActionCall.Core, fresh: Boolean):
      Consequence[Option[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]] = for {
        states <- _claude_review_states_c(policy, selected.map(_._1), core)
        result <- if (states.exists(s => s != ClaudeCode.ReviewStore.State.Absent && !_claude_review_terminal(s)))
          F.waitC(plan.pending, "Claude review retained", "Claude execution is unconfirmed; no redispatch or alternate completion.").map(Some(_))
        else selected.zip(states).collectFirst { case (entry, ClaudeCode.ReviewStore.State.Absent) => entry } match {
          case Some((scope, request)) => for {
            _ <- _historical_freshness_c(plan, core)
            _ <- _preissue_c(plan, core)
            inspected <- plan.source.storage.bindWorkOrderSupersessionC(F.completionOperation, S.inputCodec,
              NativeReviewAttempt.codec)
            pending <- inspected.inspectC(ContinuationIdentity(scope.prior.binding.continuation), plan.pending.identity)(using core.executionContext)
            matches <- pending.fold(Consequence.success(false))(value => _issued_work_matches_c(plan, value.issued))
            _ <- if (matches && pending.exists { value =>
                val available = value.continuation.status match {
                  case ContinuationRuntimePersistence.Status.Available => true
                  case _ => false
                }
                value.current.equals(plan.pending) && available && value.continuation.claimId.isEmpty
              })
              Consequence.unit else F.invalid("Claude review WorkOrder is no longer available")
            nonce <- ClaudeCode.ReviewStore.claimC(core, policy, scope)
            _ = Vector("candidate", "selected").foreach(event => _claude_event(plan, scope.prior.binding, nonce,
              event, "registered-review-claim", None, core))
            execution <- ClaudeCode.executeC(core, request, Some(scope.program))
            _ = if (ClaudeCode.wasLaunched(execution))
              _claude_event(plan, scope.prior.binding, nonce, "launched", "process-observed", None, core)
            terminal <- ClaudeCode.ReviewStore.saveC(core, policy, scope, nonce, execution)
            _ = _claude_event(plan, scope.prior.binding, nonce, _claude_terminal_event(terminal.status), terminal.reason,
              Some(ClaudeCode.ReviewStore.resultReference(scope).identity), core)
            next <- _advance_claude_review_scopes_c(plan, policy, selected, core, fresh = true)
          } yield next
          case None if states.exists(_claude_review_refused) =>
            if (fresh && GoalPhaseRepairExecutionLog.isPhaseCodexCaller(plan.work)) selected.map(_._1).zip(states).collectFirst {
              case (scope, failed @ ClaudeCode.ReviewStore.State.Finished(_, terminal))
                  if _claude_review_refused(failed) => scope -> terminal.status
            }.foreach { (scope, status) =>
              val b = scope.prior.binding
              Vector("candidate", "selected").foreach(event => GoalPhaseRepairExecutionLog.record(core, d,
                b.session, b.step.getOrElse(b.phase), b.candidate.tree, b.continuation, b.continuation,
                "codex", event, "claude-terminal-" + status,
                Some(ClaudeCode.ReviewStore.resultReference(scope).identity), Some(b.kind), Some(b.continuation)))
            }
            Consequence.success(None)
          case None if plan.nativeReview.exists(_.grouped.nonEmpty) =>
            _claude_review_completion_c(plan, policy, selected.map(_._1), core).flatMap {
              case None =>
                if (fresh && GoalPhaseRepairExecutionLog.isPhaseCodexCaller(plan.work)) {
                  selected.headOption.foreach { case (scope, _) =>
                    val binding = scope.prior.binding
                    Vector("candidate", "selected").foreach(event => GoalPhaseRepairExecutionLog.record(core, d,
                      binding.session, binding.step.getOrElse(binding.phase), binding.candidate.tree, binding.continuation,
                      binding.continuation, "codex", event, "grouped-review-verdict-not-reconciled",
                      Some(ClaudeCode.ReviewStore.resultReference(scope).identity), Some(binding.kind), Some(binding.continuation)))
                  }
                }
                _work_output_c(plan, core).map(result => Some(result.copy(message = result.message +
                  " Grouped independent review results could not be reconciled; an independent Codex review is required.")))
              case Some(_) => _complete_claude_review_c(plan, policy, selected.map(_._1), core).map(Some(_))
            }
          case None => _complete_claude_review_c(plan, policy, selected.map(_._1), core).map(Some(_))
        }
      } yield result

    private def _suspended_review_eligible(plan: Prepared): Boolean =
      plan.nativeReview.exists(value => !value.value.binding.usesCoreRouting && value.value.outcome.exists(NativeReviewAttempt.packageNonstart))

    private def _suspended_review_scope_c(plan: Prepared, core: ActionCall.Core):
      Consequence[GoalPhaseSuspendedReviewRoute.Scope] = for {
      original <- plan.nativeReview.filter(_ => _suspended_review_eligible(plan)).map(_.value.binding)
        .map(Consequence.success).getOrElse(F.invalid("The issued review has no retained package-only nonstart"))
      order <- _work_order_c(plan)
      _ <- if (original.matches(plan.input) && original.revision == plan.pending.revision.value &&
          original.continuation == order.request.continuationId.value &&
          order.requirement.disposition.exists(disposition => disposition.placement == ExecutionPlacement.Delegated &&
            disposition.independence == ExecutionIndependence.Required &&
            original.origin.contains(disposition.originContextIdentity))) Consequence.unit
        else F.invalid("The pending review crosses its retained candidate or independent launch owner")
      resource <- _native_review_resource_c(plan, core)
    } yield GoalPhaseSuspendedReviewRoute.scope(resource, original, plan.input)

    private def _suspended_review_advance_c(plan: Prepared, released: Option[String], core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      policy <- _suspended_review_policy.map(Consequence.success)
        .getOrElse(F.invalid("Review release requires the existing same-store managed evidence collection"))
      scope <- _suspended_review_scope_c(plan, core)
      _ <- released.fold(Consequence.unit) { resource =>
        val origin = GoalPhaseOperatingProfiles.currentOrigin(_current_operating_context(core))
        if (resource == scope.resource && origin.nonEmpty && origin == scope.binding.origin) Consequence.unit
        else F.invalid("The unstarted review release does not belong to the current captured launch owner and WorkOrder")
      }
      saved <- GoalPhaseSuspendedReviewRoute.loadC(core, policy, scope)
      result <- saved match {
        case Some(value) if value.native => _finish_suspended_review_c(plan, policy, scope, value.outcome, core)
        case Some(_) => F.invalid("The issued review already belongs to ordinary completion")
        case None if released.nonEmpty => _start_suspended_review_c(plan, policy, scope, core)
        case None => _work_output_c(plan, core)
          .map(_.copy(validation = plan.validation.map(saved => NativeWorkflowOperationOutput.goalValidation(saved.payload))))
          .map(NativeWorkflowOperationOutput.withFindingRecording(_, plan.findings))
      }
    } yield result

    private def _start_suspended_review_c(plan: Prepared, policy: GoalPhaseSuspendedReviewRoute.Storage,
      scope: GoalPhaseSuspendedReviewRoute.Scope, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      _ <- _preissue_c(plan, core)
      _ <- if (GoalPhaseQualification.satisfied(d, plan.controller, plan.validation, core)) Consequence.unit
        else F.invalid("The pending review does not meet its required qualification")
      input <- _native_review_input_c(plan, scope.binding, core, WorkflowAiDispatch.selectTypedRunner(core), released = true)
      result <- input match {
        case Left(skipped) => F.invalid("Review release was not accepted: " + NativeReviewAttempt.noSendDetail(skipped))
        case Right((request, packet, limit)) => for {
          inspected <- plan.source.storage.bindWorkOrderSupersessionC(F.completionOperation, S.inputCodec,
            NativeReviewAttempt.codec)
          pending <- inspected.inspectC(ContinuationIdentity(scope.binding.continuation), plan.pending.identity)(using core.executionContext)
          matches <- pending.fold(Consequence.success(false))(value => _issued_work_matches_c(plan, value.issued))
          _ <- if (matches && pending.exists(value => value.current == plan.pending &&
              value.continuation.status == ContinuationRuntimePersistence.Status.Available && value.continuation.claimId.isEmpty))
            Consequence.unit else F.invalid("The issued review is no longer available for a release")
          nonce <- GoalPhaseSuspendedReviewRoute.claimC(core, policy, scope)
          binding = scope.binding
          attempt = binding.attempt + ":released"
          opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, binding.session, binding.step.getOrElse(binding.phase),
            binding.candidate.tree, binding.continuation, binding.kind)
          outcome = GoalPhaseRepairExecutionLog.withProviderDispatch(core, opportunity, binding.continuation, attempt,
            plan.pending.identity.value + "@" + plan.pending.revision.value,
            packet.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong, Some(limit.toLong)) {
            _released_review(binding, packet, limit, core)
          }
          _ <- GoalPhaseSuspendedReviewRoute.saveC(core, policy, scope, outcome, nonce)
          _ = GoalPhaseRepairExecutionLog.providerOutcome(core, opportunity, binding.continuation, attempt, outcome.status,
            outcome.reason, GoalPhaseSuspendedReviewRoute.resultReference(scope).identity, outcome.receipt.map { receipt =>
              receipt.provider.fold(receipt.facts)(provider =>
                receipt.facts.mapObject(_.add("ai.execution.provider", io.circe.Json.fromString(provider))))
            })
          continued <- _finish_suspended_review_c(plan, policy, scope, Some(outcome), core)
        } yield continued
      }
    } yield result

    private def _released_review(binding: NativeReviewAttempt.Binding, packet: String, limit: Int, core: ActionCall.Core): NativeReviewAttempt.Outcome =
      (for {
        (prompt, requireacceptance) <- GoalPhaseApiReview.nativeReviewPrompt(packet, limit).toOption
        criteria <- GoalPhaseApiReview.coverageCriteria(packet)
      } yield _invoke_native_review(binding, prompt, requireacceptance, criteria, packet, core, WorkflowAiDispatch.selectTypedRunner(core)))
        .getOrElse(NativeReviewAttempt.skipped("complete-review-package-unavailable"))

    private def _retain_rejected_review(binding: NativeReviewAttempt.Binding, criteria: Vector[String],
      core: ActionCall.Core): (String, io.circe.Json) => Option[String] = {
      val evidence = WorkflowRejectedProviderRecord.Binding(binding.session, binding.repository, binding.phase,
        binding.step, binding.attempt, binding.continuation, binding.revision, binding.candidate.tree,
        Some(binding.checksReceipt), criteria)
      (reason, record) => WorkflowRejectedProviderRecord.retain(d.evidencePolicy, core, evidence, reason, record)
    }

    private def _suspended_review_result_c(plan: Prepared, policy: GoalPhaseSuspendedReviewRoute.Storage,
      scope: GoalPhaseSuspendedReviewRoute.Scope, outcome: NativeReviewAttempt.Outcome,
      createCorrection: Boolean, core: ActionCall.Core): Consequence[Prepared] = for {
      raw <- outcome.result.map(Consequence.success).getOrElse(F.invalid("The released review has no typed provider result"))
      projected <- GoalPhaseFixIssues.correctRetainedReviewScopeC(plan.input, raw,
        GoalPhaseSuspendedReviewRoute.correctionReference(scope).identity)
      reference <- projected match {
        case Some(result) => GoalPhaseSuspendedReviewRoute.correctionC(core, policy, scope, outcome, result, createCorrection)
        case None => Consequence.success(GoalPhaseSuspendedReviewRoute.resultReference(scope))
      }
      attributed = outcome.copy(result = Some(projected.getOrElse(raw)))
    } yield plan.copy(nativeReview = Some(NativeReviewAttempt.Retained(plan.pending,
      NativeReviewAttempt.Attempt(scope.binding, Some(attributed)))), suspendedReviewResult = Some(reference))

    private def _finish_suspended_review_c(plan: Prepared, policy: GoalPhaseSuspendedReviewRoute.Storage,
      scope: GoalPhaseSuspendedReviewRoute.Scope,
      outcome: Option[NativeReviewAttempt.Outcome], core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      outcome.filter(_.status == "completed") match {
        case Some(value) => _suspended_review_result_c(plan, policy, scope, value, createCorrection = true, core)
          .flatMap(_complete_native_review_c(_, core))
        case None => F.waitC(plan.pending, "Review launch relinquished to the runtime",
          NativeReviewAttempt.summary(NativeReviewAttempt.Attempt(scope.binding, outcome)))
      }

    private def _admit_suspended_review_c(plan: Prepared, native: Boolean, core: ActionCall.Core): Consequence[Prepared] =
      _suspended_review_policy.filter(_ => _suspended_review_eligible(plan)).fold(Consequence.success(plan)) { policy =>
        for {
          scope <- _suspended_review_scope_c(plan, core)
          retained <- GoalPhaseSuspendedReviewRoute.loadC(core, policy, scope)
          admitted <- retained match {
            case None if !native => Consequence.success(plan)
            case Some(value) if value.native && native => value.outcome.filter(_.status == "completed")
              .map(outcome => _suspended_review_result_c(plan, policy, scope, outcome, createCorrection = false, core))
              .getOrElse(F.invalid("The released review has no verified provider result"))
            case _ => F.invalid("The current review completion does not own the retained execution route")
          }
        } yield admitted
      }

    private def _stage_external_review_c(plan: Prepared, native: Boolean, core: ActionCall.Core): Consequence[ExecUowM[Unit]] =
      _suspended_review_policy.filter(_ => !native && _suspended_review_eligible(plan)).fold(
        Consequence.success(ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))) { policy =>
        _suspended_review_scope_c(plan, core).flatMap(GoalPhaseSuspendedReviewRoute.stageExternalC(core, policy, _))
      }

    private def _retained_native_result_c(plan: Prepared, submitted: ContinuationResult[S.Result],
      core: ActionCall.Core): Consequence[Unit] =
      if (GoalPhaseSuspendedReviewRoute.ownsReference(submitted.resultReference) && plan.suspendedReviewResult.isEmpty)
        _admit_suspended_review_c(plan, native = true, core).flatMap { selected =>
          if (selected.suspendedReviewResult.nonEmpty) _retained_native_result_c(selected, submitted, core)
          else F.invalid("Retained review receipt has no managed suspended execution outcome")
        }
      else _owned_native_review(plan).fold(Consequence.unit) { retained => for {
        resource <- _native_review_resource_c(plan, core)
        actual <- NativeReviewAttempt.resultC(plan.work, retained, resource, plan.suspendedReviewResult)
        _ <- if (java.util.Objects.equals(actual, submitted)) Consequence.unit
          else F.invalid("review completion differs from its owned retained provider result")
      } yield () }

    private def _consumed_review_source(plan: Prepared): Option[GoalPhaseConsumedReviewRecovery.Source] =
      _owned_native_review(plan).map(retained => GoalPhaseConsumedReviewRecovery.Source(plan.source,
        plan.pending, plan.work, plan.input, retained, plan.usedReviewFollowups))

    private def _complete_native_review_c(plan: Prepared, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      _consumed_review_source(plan).flatMap(original =>
        GoalPhaseConsumedReviewRecovery.replacement(original).map(original -> _)) match {
        case Some((original, replacement)) => for {
          _ <- _preissue_c(plan, core)
          _ <- if (GoalPhaseQualification.satisfied(d, plan.controller, plan.validation, core)) Consequence.unit
            else F.invalid("Replacement review does not meet its original check qualification")
          _ <- _consumed_review_caller_c(plan, replacement)
          issued <- F.sessionC(plan.pending.identity.value, d, definition, core)
          _ <- GoalPhaseConsumedReviewRecovery.supersedeC(original.copy(session = issued), core, _issued_work_matches_c(plan, _))
          current <- F.sessionC(plan.pending.identity.value, d, definition, core)
          result <- _advance_session_c(current, core)
        } yield result
        case None => _admit_native_review_c(plan, core)
      }

    private def _admit_native_review_c(plan: Prepared, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      retained <- _owned_native_review(plan).map(Consequence.success).getOrElse(F.invalid("native review is not the selected route"))
      resource <- _native_review_resource_c(plan, core)
      submitted <- NativeReviewAttempt.resultC(plan.work, retained, resource, plan.suspendedReviewResult)
      internal = ContinuationResult[NativeWorkflowResultInput.Value](submitted.handle, submitted.runId,
        submitted.continuationId, submitted.expectedRevision, submitted.contextSnapshot,
        TypedValue(submitted.result.typeIdentity, submitted.result.value), submitted.resultReference,
        submitted.completionFacts, submitted.evidence)
      native <- _native_c(plan.source.storage)
      operation <- operationC(Some(core), native, Some(internal), nativeReview = true)
      request = ProtocolRequest(None, Some(F.completionOperation.service), F.completionOperation.operation, Nil, Nil, Nil)
      selected <- operation.createOperationRequest(request)
      command <- selected match {
        case value: CommandAction => Consequence.success(value)
        case _ => F.invalid("native review completion is not the bound canonical command")
      }
      call = command.createCall(core.copy(action = command))
      response <- call.execute()
      _ <- call.afterCommitResponseC(response)
      current <- F.sessionC(plan.pending.identity.value, d, definition, core)
      result <- _advance_session_c(current, core)
    } yield result.copy(message = result.message + " " + NativeReviewAttempt.summary(retained.value))

    private def _restore_native_review_c(plan: Prepared, retained: NativeReviewAttempt.Retained): Consequence[Prepared] = for {
      order <- _work_order_c(plan)
      binding = retained.value.binding
      origin <- binding.origin.map(Consequence.success).getOrElse(F.invalid("retained native review has no independent origin"))
      _ <- if (binding.matches(plan.input) && binding.continuation == order.request.continuationId.value &&
          binding.revision.toString == order.request.expectedRevision.value) Consequence.unit
        else F.invalid("native review draft differs from the bound provider attempt")
      input = plan.input.copy(operatingProfile = binding.profile)
      restored = order.copy(requirement = order.requirement.copy(disposition = Some(
        ExecutionDisposition(ExecutionPlacement.Delegated, ExecutionIndependence.Required, origin))),
        request = order.request.copy(input = order.request.input.map(_.copy(value = input))))
    } yield plan.copy(input = input, work = plan.work.copy(current = restored))

    private def _complete_program_repair_c(plan: Prepared, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      progress <- _owned_program_repair(plan).map(Consequence.success).getOrElse(F.invalid("Native repair has no applied File result"))
      submitted <- _program_repair_completion_c(plan, progress)
      native <- _native_c(plan.source.storage)
      operation <- operationC(Some(core), native, programResult = Some(submitted))
      request = ProtocolRequest(None, Some(F.completionOperation.service), F.completionOperation.operation, Nil, Nil, Nil)
      selected <- operation.createOperationRequest(request)
      command <- selected match {
        case value: CommandAction => Consequence.success(value)
        case _ => F.invalid("Native repair completion has no canonical command")
      }
      call = command.createCall(core.copy(action = command))
      response <- call.execute()
      _ <- call.afterCommitResponseC(response)
      _ = progress.completedClaude.foreach { saved =>
        val binding = saved.value.binding
        val request = plan.input.checkFailure.flatMap(failure => _failed_validation_log_request(binding.session, failure.validation))
          .getOrElse(binding.continuation)
        plan.input.stepIdentity.foreach(step => _claude_repair_event(core, binding, step, request, "result-admitted",
          submitted.result.value.outcome, Some(submitted.resultReference.identity)))
      }
      current <- F.sessionC(plan.pending.identity.value, d, definition, core)
      result <- _advance_session_c(current, core)
    } yield result.copy(message = progress.completedClaude.lastOption
      .fold(IncludedAttempt.summary(progress.attempt)) { saved =>
      "Claude Code program repair " + IncludedAttempt.identity(saved.value.binding) + " retained and applied."
    } + " " + result.message)

    private def _program_repair_completion_c(plan: Prepared, progress: ProgramRepair.Progress):
      Consequence[ContinuationResult[S.Result]] = for {
      order <- _work_order_c(plan)
      application <- progress.application.filter(_.value.status.contains("applied")).map(Consequence.success)
        .getOrElse(F.invalid("Native repair has no applied File result"))
      proposal <- ProgramRepair.proposal(progress, plan.input, d.target.root).map(Consequence.success)
        .getOrElse(F.invalid("Native repair result no longer matches its admitted RepairStep"))
      execution <- progress.completedClaude.lastOption match {
        case Some(saved) => for {
          outcome <- saved.value.outcome.filter(_.status == "completed").map(Consequence.success)
            .getOrElse(F.invalid("Claude repair has no completed process observation"))
          program <- outcome.program.filter(_ == saved.value.program).map(Consequence.success)
            .getOrElse(F.invalid("Claude repair has no matching process identity"))
          _ <- if (outcome.exitCode.contains(0) && outcome.result.nonEmpty && outcome.elapsedMillis.nonEmpty)
            Consequence.unit else F.invalid("Claude repair has incomplete process evidence")
          worker = "claude-code:" + program + ":" + IncludedAttempt.identity(saved.value.binding)
        } yield (worker, Option.empty[String], IncludedAttempt.resultReference(saved.value.binding), "claude-code")
        case None => for {
          outcome <- progress.attempt.outcome.filter(_.status == "returned").map(Consequence.success)
            .getOrElse(F.invalid("Native repair has no completed provider invocation"))
          worker <- IncludedAttempt.workerIdentity(outcome).map(Consequence.success)
            .getOrElse(F.invalid("Native repair has no authenticated provider response identity"))
          model <- outcome.evidence.flatMap(_.hcursor.get[String]("ai.execution.model").toOption).map(Consequence.success)
            .getOrElse(F.invalid("Native repair has no authenticated provider model"))
        } yield (worker, Some(model), IncludedAttempt.resultReference(progress.attempt.binding), worker.takeWhile(_ != ':'))
      }
      (worker, model, reference, provider) = execution
      request = order.request
      _ <- if (programRepairSelected(plan.work) && progress.attempt.binding.continuation == request.continuationId.value &&
          application.value.request.files == proposal.files && ProgramRepair.contractSupported(plan.work, plan.input, Some(worker)))
        Consequence.unit else F.invalid("Native repair response crosses its exact assignment, File effect or execution contract")
      firstReference = IncludedAttempt.resultReference(progress.attempt.binding.copy(requestSuffix = None))
      fileresult = ContextReference(application.record.causation.value, "1")
      providerReferences = if (progress.providerBindings.isEmpty) Vector(firstReference, reference)
        else progress.providerBindings.map(IncludedAttempt.resultReference) :+ reference
      references = providerReferences ++ progress.completedClaude.map(value => IncludedAttempt.resultReference(value.value.binding))
      evidence = ExecutionEvidence((references :+ fileresult).distinct, Some(worker), model, execution = order.requirement.disposition.map(d =>
        ExecutionObservation(ExecutionPlacement.Delegated, d.originContextIdentity, worker, s"native-$provider-included-program-repair")))
    } yield ContinuationResult(plan.work.handle, request.runId, request.continuationId, request.expectedRevision,
      request.context.snapshot, TypedValue(S.resultCodec.typeIdentity, proposal.result), reference, Vector.empty, evidence)

    private def _bound_program_repair_c(plan: Prepared, submitted: ContinuationResult[S.Result]) = for {
      progress <- _owned_program_repair(plan).map(Consequence.success).getOrElse(F.invalid("Native completion has no retained program repair"))
      expected <- _program_repair_completion_c(plan, progress)
      answers = progress.completedClaude.flatMap(_.value.outcome.flatMap(_.result)) ++
        (progress.attempt +: progress.units).flatMap(_.outcome.flatMap(_.result))
      recorded = ProgramRepair.recordedForms(expected.result.value, answers)
      _ <- if (recorded.exists(value => java.util.Objects.equals(
          expected.copy(result = expected.result.copy(value = value)), submitted))) Consequence.unit
        else F.invalid("Program repair completion differs from the retained provider result and File effect")
      applied <- progress.application.map(Consequence.success).getOrElse(F.invalid("Native program repair File application is absent"))
    } yield (progress, applied)

    private def _admit_program_repair_c(plan: Prepared, submitted: ContinuationResult[S.Result], core: ActionCall.Core): Consequence[Unit] = for {
      bound <- _bound_program_repair_c(plan, submitted)
      (progress, applied) = bound
      _ <- ProgramRepair.currentC(d, core, progress.material, applied.value.request.files)
    } yield ()

    private def _after_native_c(source: F.Session, cursor: Cursor,
      fallback: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      F.sessionC(source.current.identity.value, d, definition, core).flatMap { current =>
        val advanced = if (current.current.revision.value > cursor.from.revision.value) _advance_session_c(current, core).map { result =>
          fallback.validation.filter(v => v.evidenceRecording.nonEmpty || v.assessment.nonEmpty).fold(result) { original =>
            result.validation match {
              case Some(projected) if projected.sourceRevision == original.sourceRevision && projected.scopeIdentity == original.scopeIdentity =>
                result.copy(validation = Some(projected.copy(evidenceRecording = original.evidenceRecording,
                  assessment = original.assessment, assessmentJournal = original.assessmentJournal)))
              case Some(_) => result
              case None => result.copy(validation = Some(original))
            }
          }
        }
        else Consequence.success(NativeWorkflowOperationOutput.withFindingRecording(fallback, cursor.findings))
        advanced.map { result =>
          _project_validation_delta(source, current, result, fallback)
        }
      }

    private def _project_validation_delta(source: F.Session, current: F.Session,
      result: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult,
      validationOutput: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult):
      org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult = {
      val original = source.current
      val latest = current.current
      validationOutput.validation.fold(result) { validation =>
        result.copy(invocationMetrics = Metrics.withInvocationValidationDelta(result.sessionId,
          result.invocationMetrics, validation, latest.identity == original.identity,
          original.revision.value, latest.revision.value, original.history.toVector, latest.history.toVector,
          entry => entry.revision.value -> entry.causation.value))
      }
    }

    private def _invocation_validation(output: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult,
      validationOutput: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult):
      org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult =
      validationOutput.validation.fold(output)(validation => output.copy(invocationMetrics = Some(
        Metrics.withInvocationValidation(output.sessionId, output.invocationMetrics, validation))))

    private def _record_diagnostic_bypass(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      saved: DeterministicRepair.TransactionObservation): Unit =
      for {
        (_, candidate, validation) <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
        transaction = saved.value.transaction
        if saved.value.outcome.contains("updated") && saved.value.operation == "apply" &&
          java.util.Objects.equals(source.current, cursor.from) &&
          transaction.sourceRevision == cursor.from.revision.value.toString &&
          candidate.payload.candidate.exists(_.tree == transaction.candidate)
      } {
        val reference = GoalPhaseCompilePackage.validationSource(transaction.session, validation.payload).identity
        val application = _repair_apply_reference(transaction)
        Vector("metals", "scalafix").foreach { tool =>
          GoalPhaseRepairExecutionLog.record(core, d, transaction.session, validation.payload.step, transaction.candidate,
            reference, application, tool, "deferred", "deterministic-edit-awaits-revalidation", Some(application), Some("RepairStep"))
        }
      }

    private def _record_diagnostic_revalidation(source: F.Session, cursor: Cursor,
      result: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult, core: ActionCall.Core): Unit =
      for {
        validation <- result.validation
        outcome <- validation.outcome
        candidate <- cursor.candidate
        snapshot <- candidate.payload.candidate
        step = candidate.payload.step
        application <- cursor.deterministicRepairs.get(step)
        transaction = application.value.transaction
        if cursor.controller.stage == O.Stage.Validation && !cursor.deterministicRestored.contains(step) &&
          application.value.operation == "apply" && application.value.outcome.contains("updated") &&
          candidate.payload.sourceRevision == application.record.revision.value.toString &&
          DeterministicRepair.retainedPrefix(application.record, candidate.record) &&
          snapshot.tree != transaction.candidate && validation.candidate.tree == snapshot.tree &&
          validation.scopeIdentity == step && validation.sourceRevision == cursor.from.revision.value.toString &&
          !source.current.history.drop(cursor.from.history.size).exists(_.causation.value == "ordered-validation:validation")
        route <- _diagnostic_revalidation_route(cursor, step, transaction)
      } {
        val (tool, request, attempt, continuation) = route
        val evidence = transaction.session + ":ordered-validation:" + validation.sourceRevision + ":validation"
        GoalPhaseRepairExecutionLog.record(core, d, transaction.session, step, snapshot.tree, request,
          attempt, tool, "revalidation", outcome, Some(evidence), Some("RepairStep"), continuation)
        if (outcome == "passed" && (tool == "metals" || tool == "scalafix")) {
          val remaining = Vector("local-ollama", "openai", "codex") ++ Option.when(tool == "metals")("scalafix")
          remaining.foreach(route => GoalPhaseRepairExecutionLog.record(core, d, transaction.session,
            step, snapshot.tree, request, attempt, route, "skip", "compiler-correction-revalidated", Some(evidence), Some("RepairStep")))
        }
      }

    private def _diagnostic_revalidation_route(cursor: Cursor, step: String,
      transaction: DeterministicRepair.Transaction): Option[(String, String, String, Option[String])] = {
      val compiler = cursor.compilerAttempts.get((step, transaction.candidate)).filter(saved =>
        saved.value.outcome.contains("completed") && saved.record.revision.value.toString == transaction.sourceRevision &&
          saved.value.proposal.exists(proposal =>
            java.util.Objects.equals(proposal.copy(sourceRevision = transaction.sourceRevision), transaction)))
      compiler.map(saved => ("included-ai", saved.value.inputReference, saved.value.attempt, Some(saved.value.continuation))).orElse(for {
        saved <- cursor.diagnosticTool
        (_, original) <- cursor.compilerOriginals.get(step)
        if saved.value.outcome.contains("completed") && saved.value.step == step &&
          saved.record.revision.value.toString == transaction.sourceRevision &&
          saved.value.proposal.exists(proposal =>
            java.util.Objects.equals(proposal.copy(sourceRevision = transaction.sourceRevision), transaction))
        if original.payload.candidate.tree == transaction.candidate &&
          DeterministicRepair.compilerLocators(original.payload).exists(finding =>
            saved.value.validationReference == original.record.revision.value.toString + ":" + finding.checkIdentity)
      } yield (saved.value.tool.fold("metals")(_ => "scalafix"),
        GoalPhaseCompilePackage.validationSource(transaction.session, original.payload).identity,
        transaction.session + ":scala-metals:" + saved.value.sourceRevision, None))
    }

    private def _after_validation_c(source: F.Session, cursor: Cursor,
      result: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult,
      core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      _record_diagnostic_revalidation(source, cursor, result, core)
      if (result.validation.exists(validation => validation.outcome.isEmpty ||
          validation.outcome.contains("failed") && validation.checks.lastOption.exists(check =>
            Set("cancelled", "timed-out", "termination-unconfirmed")(check.termination) &&
              check.exitCode.isEmpty && check.sbt.exists(_.outcome == "incomplete"))))
        {
          val fallback = NativeWorkflowOperationOutput.withFindingRecording(result.copy(repairProgress =
            Some(GoalPhaseRepairProgress.publicSnapshot(GoalPhaseRepairProgress.snapshot(cursor.controller)))), cursor.findings)
          // Metrics are passive: an unavailable read must not change this early control result.
          val projected = try {
            F.retainedSessionC(source.current.identity.value, d, definition, core).toOption
              .map(current => _project_validation_delta(source, current, fallback, result)).getOrElse(fallback)
          } catch { case NonFatal(_) => fallback }
          Consequence.success(projected)
        }
      else for {
        repaired <- if (cursor.controller.stage != O.Stage.Validation || cursor.validation.nonEmpty || result.localPublication.isEmpty)
          Consequence.success(result -> false)
        else for {
          raw <- W.jsonC(result.localPublication.get)
          failed <- raw.as[LocalPublication.Result].left.map(_.message).fold(F.invalid, Consequence.success)
          native <- _primary_repair_source_c(source, cursor)
          eligible <- A.eligibleC(native, d, core, failed)
          next <- if (!eligible) Consequence.success(result -> false) else A.appendC(native, d, core, failed).flatMap(saved =>
            A.stateC(cursor.controller, saved.fact.failure).map(state => result.copy(
              message = result.message + (if (A.failureKind(saved.fact.failure).contains(A.FailureKind.Generation))
                " Actual generation diagnostics are retained; tests were not executed. "
                else " Actual compiler diagnostics are retained; tests were not executed. ") +
                "The next ordinary Advance continues the retained repair reservation through RepairStep or the existing repair-limit Decision.",
              repairProgress = Some(GoalPhaseRepairProgress.publicSnapshot(GoalPhaseRepairProgress.snapshot(state)))) -> true))
        } yield next
        output <- if (repaired._2) Consequence.success(repaired._1) else _after_native_c(source, cursor, repaired._1, core)
      } yield output
    }

    private def _reserved_alternative_c(cursor: Cursor,
        attempt: GoalPhaseStrategicTaskDesign.AdvisoryAttempt): Consequence[ReservedAlternative] = {
      val prepared = for {
        proposal <- GoalPhaseStrategicTaskDesign.advisoryReplay(attempt).toOption.flatten
        binding = attempt.intent.binding
        original <- cursor.controller.repairDirective
        last <- cursor.lastresult
        validation <- cursor.validation
        step <- cursor.controller.plan.steps.lift(cursor.controller.cursor)
        issues <- cursor.issues
        existingissues = issues.issues.filter(i => i.step == step.identity &&
          i.repository == cursor.controller.plan.repository && GoalPhaseFixIssues.unresolved(i)).map(_.identity)
        selection <- last._2.result.value.advisorySelection
        owner <- cursor.controller.ownerFindingEvidence.collectFirst { case e: O.ReviewFindingEvidence
          if e.reference == last._2.resultReference.identity && e.key.step.contains(step.identity) => e }
        occurrences <- owner.occurrences
        baselineissues = occurrences.filter(o => selection.findingOrdinals.contains(o.ordinal)).flatMap(_.issueIdentity)
        if cursor.controller.stage == O.Stage.Repair && cursor.from.suspension.isEmpty &&
          binding.candidates.nonEmpty && last._1.kind == "ReviewStep" && last._2.result.value.outcome == "repair" &&
          original.findings == last._2.result.value.findings &&
          binding.opportunity.trigger == "review-approaches:" + last._2.resultReference.identity &&
          last._1.candidate.exists(c => c.head == binding.candidate.head && c.tree == binding.candidate.tree) &&
          last._1.checksReceipt.exists(binding.evidenceReferences.contains) &&
          binding.planIdentity == cursor.controller.plan.identity && binding.planRevision == cursor.controller.plan.revision &&
          baselineissues.distinct == baselineissues && baselineissues.size.toLong == proposal.progress.baseline &&
          baselineissues.forall(existingissues.contains)
        selected <- H.selectedDirective(attempt, original)
        if cursor.controller._admit_reserved_alternative_c(original, selected).toOption.nonEmpty
      } yield ReservedAlternative(attempt, original, selected, cursor.controller.generation,
        cursor.controller.repairs, cursor.controller.ordinaryRepairs, step.identity, validation.payload.selected,
        baselineissues, existingissues)
      prepared.map(Consequence.success).getOrElse(F.invalid("Selected alternative does not match the reserved owner repair"))
    }

    private def _request(source: F.Session, cursor: Cursor, semantic: O.Semantic,
      context: Option[GoalPhaseNativeReview.Context], checkfailure: Option[S.CheckFailureContext],
      publicationfailure: Option[S.PublicationFailureContext], legacystrategicinput: Boolean = false): Consequence[S.Request] = {
      val request = S.Request(source.current.identity.value, cursor.from.revision.value.toString, semantic.key.kind.toString,
        semantic.key.step, semantic.key.generation,
        _reverted_purpose(cursor, semantic, _issued_purpose(cursor, semantic, checkfailure, context, legacy = legacystrategicinput)),
        semantic.selectedPlan,
        semantic.originalBase, semantic.completed, _issued_candidate(cursor, semantic), semantic.checksReceipt,
        semantic.repairDirective, context, cursor.decisioncontext, cursor.documents, checkfailure, cursor.issues,
        Some(GoalPhaseRepairProgress.snapshot(cursor.controller)),
        GoalPhasePurposeRepair.capture(semantic.key.kind.toString, semantic.key.step, semantic.selectedPlan),
        releaseRepairContract = Option.when(semantic.key.kind == O.WorkKind.ReviewPhase)(S.RELEASE_REPAIR_CONTRACT),
        triage = _triage_context(cursor, semantic.key.kind.toString),
        diagnosticHistory = IncrementalSbtDiagnosisRepair.selected(cursor.diagnoses, semantic.key.step),
        publicationFailure = publicationfailure, providerDecline = _provider_decline(cursor, semantic),
        finiteContextAcquisition = Option.when(Set("ImplementStep", "ReviewStep", "RepairStep")(semantic.key.kind.toString))(true),
        repairToolEvidence = _repair_tool_evidence(cursor, semantic.key.kind.toString, semantic.key.step, checkfailure))
      for {
        // Only canonical retained v8 strategic input predates application capture.
        // Rebuild every original field, without imposing a newly issued v9 fact.
        application <- if (legacystrategicinput) Consequence.success(None) else _application_c(cursor, request)
        captured <- GoalPhaseStrategicTaskDesign.captureIssued(request).map(Consequence.success)
          .getOrElse(F.invalid("New work cannot capture its typed strategy context"))
        bound = request.copy(strategyContext = Some(captured.copy(application = application)))
        _ <- if (GoalPhaseStrategicTaskDesign.issuedMatches(bound)) Consequence.unit
          else F.invalid("New work lost its applicable adopted strategy")
      } yield bound
    }

    private def _reverted_purpose(cursor: Cursor, semantic: O.Semantic, purpose: String): String =
      if (semantic.key.kind != O.WorkKind.RepairStep) purpose
      else Restore.requestPurpose(ScalaLintRepair.requestPurpose(purpose, semantic.key.step.exists(cursor.deterministicRestored)),
        _compile_repairs_reverted(cursor))

    private def _application_c(cursor: Cursor, request: S.Request): Consequence[Option[GoalPhaseStepStrategy.Application]] =
      if ((request.kind == "RepairStep" && _active_reserved_alternative(cursor).exists(_.generation == request.generation)) ||
          !Set("ImplementStep", "RepairStep", "ReviewStep", "ReviewPhase")(request.kind))
        Consequence.success(None)
      else cursor.phaseStrategy match {
        // Historical Sessions which have never entered a strategy gate keep
        // their issued work and checks. Implementation itself has the gate.
        case None => Consequence.success(None)
        case Some(phase) =>
          val inventory = cursor.developmentReconstruction.exists { saved =>
            saved.controller.plan == request.selectedPlan &&
              saved.controller.plan.steps.lift(saved.controller.cursor).exists(step => request.stepIdentity.contains(step.identity)) &&
              saved.record.history.exists(entry => entry.revision.value.toString == saved.payload.fromRevision &&
                entry.causation.value.startsWith(GoalPhaseToolchainValidationRecovery.causePrefix))
          }
          GoalPhaseStepStrategy.applicationC(request, phase.value, cursor.adoptedStepStrategies,
            cursor.strategyLegacySteps.getOrElse(Set.empty), toolchainInventoryExtension = inventory).map(Some(_))
      }

    /** The caller supplies the native cursor reached by history reconstruction;
      * partial, crossed or unobservable validation never becomes advice input. */
    private def _advisory_validation_evidence(source: F.Session, cursor: Cursor): Option[Vector[GoalPhaseRuntimeRepairControl.RequiredCheckEvidence]] = {
      val state = cursor.controller
      for {
        validation <- cursor.validation
        reviewBinding = cursor.lastresult.flatMap { case (request, result) =>
          cursor.priorReviews.findLast(p => request.kind == "ReviewStep" && p.resultIdentity == result.resultReference.identity &&
            p.result == result.result.value && request.candidate.contains(p.candidate) && request.checksReceipt.contains(p.checksReceipt))
        }
        candidate <- if (state.stage == O.Stage.Repair) reviewBinding.map(_.candidate) else state.candidate
        nativeCandidate <- cursor.candidate
        if Set(O.Stage.Decision, O.Stage.Repair)(state.stage) && validation.record.identity == source.current.identity &&
          validation.record.revision.value <= cursor.from.revision.value &&
          nativeCandidate.record.identity == source.current.identity &&
          nativeCandidate.record.revision.value <= validation.record.revision.value &&
          nativeCandidate.payload.candidate.contains(candidate) && validation.payload.candidate == candidate &&
          state.cursor < state.plan.steps.size && validation.payload.step == state.plan.steps(state.cursor).identity &&
          GoalPhaseNativeValidation.codec.decode(GoalPhaseNativeValidation.codec.encode(validation.payload)).isRight &&
          validation.payload.outcome.exists(Set("passed", "failed", "repair-required", "repair-limit-reached")) &&
          validation.payload.uncertainties.isEmpty && validation.payload.stopped.isEmpty &&
          validation.payload.selected.nonEmpty && validation.payload.selected.size == validation.payload.receipts.size &&
          validation.payload.selected.map(_.identity).distinct.size == validation.payload.selected.size
        pairs = validation.payload.selected.zip(validation.payload.receipts)
        if pairs.forall { case (check, receipt) => receipt != null && receipt.identity == check.identity &&
          RepositorySyncNativeMergeValidation.receiptMatches(receipt, check.repositoryCheck) &&
          receipt.termination == "exited" && receipt.exitCode.nonEmpty &&
          (receipt.processObservation.nonEmpty || receipt.managedSbt.nonEmpty || receipt.native.nonEmpty) }
        if validation.payload.outcome.contains("passed") ==
          GoalPhaseNativeValidation.successful(validation.payload.receipts, validation.payload.selected)
        anchors = state.ownerFindingEvidence.collect { case value: O.ValidationFindingEvidence
          if value.candidate == candidate && value.planRevision == state.plan.revision &&
            value.sourceRevision == validation.payload.sourceRevision &&
            value.reference == _provider_validation_reference(validation) &&
            value.selected == validation.payload.selected.map(_.identity) &&
            pairs.exists { case (check, receipt) => check.identity == value.failedCheck && receipt.exitCode.exists(_ != 0) } => value.reference
        }.distinct
        reference <- if (validation.payload.outcome.contains("passed"))
          (if (state.stage == O.Stage.Repair) reviewBinding.map(_.checksReceipt) else state.checksReceipt)
            .filter(_ == _provider_validation_reference(validation))
        else anchors match { case Vector(value) if GoalPhaseRuntimeRepairControl.exact(value) => Some(value); case _ => None }
      } yield pairs.map { case (check, receipt) =>
        GoalPhaseRuntimeRepairControl.RequiredCheckEvidence(
          WorkflowDevelopmentController.Candidate(candidate.head, candidate.tree), state.plan.revision,
          check.identity, if (receipt.exitCode.contains(0)) "satisfied" else "unsatisfied",
          reference)
      }
    }

    private final case class PreparedDecisionAdvisory(context: WorkflowDevelopmentController.ContextResult,
      binding: GoalPhaseStrategicTaskDesign.AdvisoryBinding, task: GoalPhaseApiReview.BoundedRecordTask,
      outputBytes: Long, outputTokens: Long, limit: Int)

    /** Select through the owner's retained receipt and read both complete
      * streams. An unknown source is distinct from a known over-limit one. */
    private def _advisory_output(source: F.Session, validation: GoalPhaseNativeValidation.Saved,
      check: GoalPhaseNativeValidation.Check, receipt: RepositorySyncNativeMergeValidation.Receipt,
      core: ActionCall.Core, limit: Int): Either[String, (String, String)] = {
      import WorkflowValidationOutput as Output
      import org.goldenport.cncf.processexecution.ProcessExecutionStream
      val candidate = validation.payload.candidate
      val subject = Output.Subject(source.current.identity.value, candidate.tree, Some(candidate.head),
        Output.Scope.Snapshot(Some(validation.payload.step), validation.record.revision.value))
      val selected = Output.selectC(subject, Vector(receipt), Output.Selector(check.identity)).toOption
        .toRight("retained-output-unavailable-or-crossed")
      selected.flatMap { value =>
        if (value match { case Output.Selected.External(ref, _) => ref.encodedBytes > limit; case _ => false })
          Left("retained-output-oversize")
        else {
        val sizes: Option[(Long, Long)] = value match {
          case Output.Selected.Managed(ref) if ref.valid && ref.stdoutComplete && ref.stderrComplete =>
            Some(ref.stdoutBytes -> ref.stderrBytes)
          case Output.Selected.External(ref, _) if core.component.exists(_.core.instanceId.canonicalKey == ref.association.component) &&
              ref.association.session == source.current.identity.value && ref.association.participant == source.participantIdentity &&
              ref.association.check == check.identity && ref.association.ordinal == check.ordinal &&
              ref.association.intentRevision < validation.record.revision.value && ref.association.candidateTree == candidate.tree &&
              !ref.stdoutTruncated && !ref.stderrTruncated =>
            Some(ref.stdoutBytes -> ref.stderrBytes)
          case Output.Selected.Inline(process) if !process.stdout.truncated && !process.stderr.truncated =>
            Some(process.stdout.byteCount -> process.stderr.byteCount)
          case _ => None
        }
        sizes.toRight("retained-output-unknown-or-incomplete").flatMap { case (out, err) =>
          if (out < 0 || err < 0 || BigInt(out) + err > limit ||
              out > org.goldenport.cncf.processexecution.ProcessOutputRange.maximumBytes ||
              err > org.goldenport.cncf.processexecution.ProcessOutputRange.maximumBytes)
            Left("retained-output-oversize")
          else {
            def read(stream: ProcessExecutionStream, size: Long): Either[String, String] =
              Output.rangeC(core, value, stream, 0L, size.max(1L).toInt).toOption
                .toRight("retained-output-unavailable-or-incomplete").flatMap(slice =>
                  scala.util.Try(java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(
                    java.nio.ByteBuffer.wrap(slice.bytes.toArray)).toString).toEither.left.map(_ => "retained-output-invalid-utf8"))
            for { stdout <- read(ProcessExecutionStream.Stdout, out); stderr <- read(ProcessExecutionStream.Stderr, err) }
              yield stdout -> stderr
          }
        }
        }
      }
    }

    private def _with_advisory_presentation(source: F.Session, cursor: Cursor,
      result: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult):
        org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult = {
      val proposal = cursor.advisoryOrigin.flatMap { origin =>
        val opportunity = GoalPhaseStrategicTaskDesign.AdvisoryOpportunity("GoalPhaseWorkflow",
          source.current.identity.value, origin.sequence, origin.trigger)
        cursor.advisoryAttempts.get(opportunity).flatMap(_.value.outcome).flatMap(_.proposal)
      }
      proposal.fold(result) { value =>
        val p = value.presentation
        result.copy(message = result.message + "\n原因: " + p.cause + "\n選択: " + p.choice +
          "\n影響: " + p.consequences + "\n未解決: " + p.uncertainty + "\n次の検証: " + p.nextVerification +
          "\nOriginal instructions: " + value.instructions + "\nOriginal rationale: " + value.rationale +
          "\nEvidence: " + value.evidenceReferences.mkString(", "))
      }
    }

    /** A narrow retained Step-review branch. Unknown occurrence identities,
      * incomplete output or missing prior repair evidence leave Decision intact. */
    private def _prepare_decision_advisory(source: F.Session, cursor: Cursor, core: ActionCall.Core,
      limit: Int): Option[PreparedDecisionAdvisory] = {
      import GoalPhaseStrategicTaskDesign as Strategy
      import WorkflowDevelopmentController as Controller
      val state = cursor.controller
      for {
        origin <- cursor.advisoryOrigin
        control <- state.repairControl
        trend <- control.trend
        checks <- _advisory_validation_evidence(source, cursor)
        validation <- cursor.validation
        nativeCandidate <- cursor.candidate
        diff <- GoalPhaseNativeCandidate.workDiff(nativeCandidate.payload)
        candidate <- state.candidate
        component <- core.component.map(_.core.instanceId.canonicalKey)
        step <- state.plan.steps.lift(state.cursor)
        acceptance <- state.plan.effectiveAcceptance
        issues <- cursor.issues
        pending <- state.pendingRepair
        if cursor.from.suspension.isEmpty && !state.documentDecision && !state.policyRepairPending &&
          state.repairs < state.effectiveRepairLimit &&
          cursor.nativeProgramRepair.isEmpty && cursor.diagnosticTool.isEmpty &&
          trend.observations.forall(_.scope == origin.scope) &&
          validation.payload.outcome.contains("passed") && checks.forall(_.status == "satisfied")
        opportunity = Strategy.AdvisoryOpportunity("GoalPhaseWorkflow", source.current.identity.value,
          origin.sequence, origin.trigger)
        if !cursor.advisoryAttempts.contains(opportunity)
        prior = trend.observations.flatMap(o => cursor.advisoryReviewWindow.filter(p =>
          p.resultIdentity == o.reference))
        active = issues.issues.filter(i => i.repository == state.plan.repository && i.step == step.identity &&
          GoalPhaseFixIssues.unresolved(i))
        if prior.size == trend.observations.size && prior.map(_.resultIdentity).distinct.size == prior.size &&
          prior.last.candidate == candidate && prior.last.checksReceipt == _provider_validation_reference(validation) &&
          active.nonEmpty && active.forall(i => i.source == "REVIEW" && Set("OPEN", "REOPENED")(i.status)) &&
          active.map(_.identity).distinct.size == active.size &&
          active.map(_.summary).toSet == pending.findings.toSet &&
          active.forall(_.evidenceReference == prior.last.resultIdentity) &&
          prior.zip(trend.observations).forall { case (p, observation) =>
            advisoryReviewObservationBound(p, observation, state.ownerFindingEvidence, issues.issues,
              source.current.identity.value, state.plan, step, origin.scope)
          }
        repairWindows = prior.sliding(2).toVector.map { pair => cursor.advisoryRepairs.filter(r =>
          r.request.stepIdentity.contains(step.identity) && r.request.selectedPlan.identity == state.plan.identity &&
          r.request.selectedPlan.revision == state.plan.revision && r.request.generation > pair.head.generation &&
          r.request.generation <= pair.last.generation && GoalPhaseRuntimeRepairControl.exact(r.resultReference) &&
          GoalPhaseRuntimeRepairControl.exact(r.request.purpose)) }
        if repairWindows.forall(_.size == 1)
        repairs = repairWindows.flatten
        readOutputs = validation.payload.selected.zip(validation.payload.receipts).map { case (check, receipt) =>
          _advisory_output(source, validation, check, receipt, core, limit) }
        if readOutputs.forall(_.isRight)
        outputs = readOutputs.flatMap(_.toOption).flatMap { case (stdout, stderr) => Vector(stdout, stderr).filter(_.nonEmpty) }
        required = acceptance.conditions.filter(_.required)
        if required.nonEmpty && step.ownedPaths.nonEmpty && checks.nonEmpty
        evidence = (checks.map(_.reference) ++ prior.map(_.resultIdentity) ++ repairs.map(_.resultReference)).distinct
        originals = Vector(diff).filter(_.nonEmpty) ++ outputs ++ repairs.map(r => S.inputCodec.encode(r.request).noSpaces)
        if originals.nonEmpty && evidence.distinct == evidence
        binding = Strategy.AdvisoryBinding(Strategy.Candidate(candidate.head, candidate.tree), state.plan.identity,
          state.plan.revision, opportunity, active.map(_.identity), evidence, originals, checks.map(_.identity), step.ownedPaths,
          Vector.empty, repairs.map(_.resultReference), repairs.map(_.request.purpose).distinct,
          Some(Strategy.AdvisoryProgressBaseline(prior.last.resultIdentity, active.map(_.identity), checks.head.identity,
            checks.map(_.identity))))
        reference = _provider_validation_reference(validation)
        continuation = source.current.identity.value + ":strategic-advisory:" + origin.sequence
        attempt = continuation + ":" + cursor.from.revision.value.toString
        contextBinding = Controller.ContextBinding(Controller.Candidate(candidate.head, candidate.tree), component,
          opportunity.owner, opportunity.session, state.plan.revision, step.identity, reference, continuation,
          attempt, opportunity.sequence, opportunity.trigger, origin.scope, validation.record.revision.value.toString,
          reference, checks.map(_.identity))
        criteria = io.circe.Json.fromValues(required.map(c => io.circe.Json.obj(
          "id" -> io.circe.Json.fromString(c.identity), "description" -> io.circe.Json.fromString(c.description)))).noSpaces
        history = io.circe.Json.fromValues(prior.map(p => S.resultCodec.encode(p.result))).noSpaces
        observations = io.circe.Json.fromValues(trend.observations.map(o => io.circe.Json.obj(
          "reference" -> io.circe.Json.fromString(o.reference),
          "findings" -> io.circe.Json.fromValues(o.findings.toVector.sorted.map(io.circe.Json.fromString))))).noSpaces
        checkFacts = io.circe.Json.fromValues(validation.payload.receipts.map(r => io.circe.Json.obj(
          "id" -> io.circe.Json.fromString(r.identity), "termination" -> io.circe.Json.fromString(r.termination),
          "exitCode" -> r.exitCode.fold(io.circe.Json.Null)(io.circe.Json.fromInt),
          "reference" -> io.circe.Json.fromString(reference)))).noSpaces
        bodies = Vector("criteria" -> criteria, "prior-results" -> history, "trend" -> observations, "checks" -> checkFacts) ++
          originals.zipWithIndex.map { case (value, index) => ("original-" + index.toString) -> value }
        items = bodies.map { case (id, text) => Controller.ContextItem(id, id, reference,
          GoalPhaseApiReview.diffDigest(text), true, Controller.ContextAvailability.Supplied, Some(text)) }
        outputBytes = 8192L
        outputTokens = 2048L
        limits = Controller.ContextLimits(limit.toLong, outputBytes, limit.toLong, outputTokens, 1,
          limit.toLong, limit.toLong, 0)
        context = Controller.prepareContext(contextBinding, items, limits)
        task <- GoalPhaseApiReview.advisoryTask(context, binding, attempt, continuation, reference,
          outputBytes, outputTokens, limit)
      } yield PreparedDecisionAdvisory(context, binding, task, outputBytes, outputTokens, limit)
    }

    /** Rebuild the exact offered alternatives from the retained Review and its checked candidate. */
    private def _prepare_repair_advisory(source: F.Session, cursor: Cursor, input: S.Request,
      core: ActionCall.Core, limit: Int): Option[PreparedDecisionAdvisory] = {
      import GoalPhaseStrategicTaskDesign as Strategy
      import WorkflowDevelopmentController as Controller
      val state = cursor.controller
      for {
        last <- cursor.lastresult
        // Repair is already reserved at this frontier.  The last admitted batch
        // remains usable for its own assessment without reserving another one.
        if state.stage == O.Stage.Repair && cursor.from.suspension.isEmpty &&
          state.generation > 0 && state.repairs > 0 && state.repairs <= state.effectiveRepairLimit &&
          state.repairDirective.nonEmpty
        prior <- cursor.priorReviews.findLast(_.resultIdentity == last._2.resultReference.identity)
        if prior.result == last._2.result.value
        candidate <- last._1.candidate
        receipt <- last._1.checksReceipt
        issues <- cursor.issues
        validation <- cursor.validation
        checks <- _advisory_validation_evidence(source, cursor)
        nativeCandidate <- cursor.candidate
        diff <- GoalPhaseNativeCandidate.workDiff(nativeCandidate.payload)
        originalChecks = validation.payload.receipts.filter(r =>
          validation.payload.selected.exists(c => c.identity == r.identity && c.dependency.isEmpty))
        restored <- GoalPhaseNativeReview.restoreChecksC(last._1, originalChecks).toOption
        context <- restored.review
        if context.checks == originalChecks && context.validationProof.isEmpty &&
          selectedReviewDecision(input, restored, prior, issues, state.ownerFindingEvidence, state.findingInventory,
            candidate, receipt, checks, verifiedReview = true) == SelectedReviewDecision.Ambiguous
        alternatives <- selectedReviewApproaches(input, restored, prior, issues, state.ownerFindingEvidence, candidate, receipt)
        selected <- selectedReviewOccurrences(input, restored, prior, issues, state.ownerFindingEvidence, candidate, receipt)
        findings = state.findingInventory.findings.filter(_.occurrences.exists(o => selected(o.key))).map(_.key.identity)
        if findings.nonEmpty && findings.distinct == findings && checks.nonEmpty
        component <- core.component.map(_.core.instanceId.canonicalKey)
        step <- state.plan.steps.lift(state.cursor)
        if input.stepIdentity.contains(step.identity)
        opportunity = Strategy.AdvisoryOpportunity("GoalPhaseWorkflow", source.current.identity.value,
          cursor.from.revision.value.toString, "review-approaches:" + prior.resultIdentity)
        if !cursor.advisoryAttempts.contains(opportunity)
        outputs = validation.payload.selected.zip(validation.payload.receipts).map { case (check, value) =>
          _advisory_output(source, validation, check, value, core, limit) }
        if outputs.forall(_.isRight)
        originals = Vector(S.resultCodec.encode(prior.result).noSpaces, diff) ++
          outputs.flatMap(_.toOption).flatMap { case (out, err) => Vector(out, err).filter(_.nonEmpty) }
        attempted = cursor.advisoryRepairs.filter(r => r.request.stepIdentity.contains(step.identity) &&
          r.request.selectedPlan.identity == state.plan.identity && r.request.selectedPlan.revision == state.plan.revision &&
          r.request.generation <= prior.generation && GoalPhaseRuntimeRepairControl.exact(r.resultReference) &&
          GoalPhaseRuntimeRepairControl.exact(r.request.purpose))
        refs = (Vector(prior.resultIdentity, receipt) ++ attempted.map(_.resultReference)).distinct
        binding = Strategy.AdvisoryBinding(Strategy.Candidate(candidate.head, candidate.tree), state.plan.identity,
          state.plan.revision, opportunity, findings, refs, originals ++ attempted.map(r => S.inputCodec.encode(r.request).noSpaces), checks.map(_.identity),
          alternatives.flatMap(_.affectedPaths).distinct, Vector.empty, attempted.map(_.resultReference).distinct,
          attempted.map(_.request.purpose).distinct,
          Some(Strategy.AdvisoryProgressBaseline(prior.resultIdentity, findings, checks.head.identity, checks.map(_.identity))),
          candidates = Some(alternatives))
        continuation = source.current.identity.value + ":strategic-advisory:" + opportunity.sequence
        attempt = continuation + ":" + cursor.from.revision.value.toString
        contextBinding = Controller.ContextBinding(Controller.Candidate(candidate.head, candidate.tree), component,
          opportunity.owner, opportunity.session, state.plan.revision, step.identity, receipt, continuation,
          attempt, opportunity.sequence, opportunity.trigger, "review-approaches", validation.record.revision.value.toString,
          receipt, checks.map(_.identity))
        items = originals.zipWithIndex.map { case (body, index) => Controller.ContextItem("original-" + index,
          "original-" + index, receipt, GoalPhaseApiReview.diffDigest(body), true,
          Controller.ContextAvailability.Supplied, Some(body)) }
        outputBytes = 8192L
        outputTokens = 2048L
        limits = Controller.ContextLimits(limit.toLong, outputBytes, limit.toLong, outputTokens, 1,
          limit.toLong, limit.toLong, 0)
        prepared = Controller.prepareContext(contextBinding, items, limits)
        task <- GoalPhaseApiReview.advisoryTask(prepared, binding, attempt, continuation, receipt,
          outputBytes, outputTokens, limit)
      } yield PreparedDecisionAdvisory(prepared, binding, task, outputBytes, outputTokens, limit)
    }

    private def _decision_advisory_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
        repairInput: Option[S.Request] = None):
        Consequence[Option[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]] = {
      import GoalPhaseStrategicTaskDesign as Strategy
      import WorkflowAiDispatch as Dispatch
      given org.goldenport.cncf.context.ExecutionContext = core.executionContext
      val prepared = for {
        limit <- GoalPhaseApiReview.packageLimitC(core).toOption
        selected <- Dispatch.selectTypedRunner(core).toOption.filter(_._2)
        input <- repairInput match {
          case Some(work) => _prepare_repair_advisory(source, cursor, work, core, limit)
          case None => _prepare_decision_advisory(source, cursor, core, limit)
        }
        // Reconstructing a retained attempt must remain independent of this
        // dispatch guard.  Only a new divergence invocation consumes the
        // shared controller's eligibility decision.
        if repairInput.nonEmpty || cursor.controller.repairControl.exists { control =>
          val binding = input.binding
          val opportunity = WorkflowDevelopmentController.DivergenceOpportunity(
            binding.opportunity.owner, binding.opportunity.session,
            binding.opportunity.sequence, binding.opportunity.trigger)
          val takeover = cursor.lastresult.exists(_._1.strategyContext.exists(_.takeOverReason.nonEmpty))
          val authority = WorkflowDevelopmentController.DivergenceAuthority(
            terminal = cursor.controller.stage == O.Stage.Closed,
            competingTakeOver = takeover,
            unresolvedEffect = cursor.from.suspension.nonEmpty || cursor.strategicAttempt.nonEmpty ||
              cursor.nativeProgramRepair.nonEmpty || cursor.diagnosticTool.nonEmpty,
            remainingRepairs = cursor.controller.effectiveRepairLimit - cursor.controller.repairs,
            scopeApproved = cursor.controller.stage == O.Stage.Decision &&
              cursor.controller.pendingRepair.nonEmpty && !cursor.controller.documentDecision,
            alreadyAssessed = cursor.advisoryAttempts.contains(binding.opportunity))
          WorkflowDevelopmentController.divergenceEligible(opportunity, control, authority).isRight
        }
        schema <- input.task.schema.toJsonStringC.toOption
        scope = Dispatch.Scope(input.task.attempt, WorkflowAiThinkingPolicy.WorkKind.StrategicDesign,
          (if (repairInput.nonEmpty) "Assess the retained repair alternatives without authorizing work"
           else "Assess the retained repair divergence without authorizing work"), Some(input.binding.candidate.tree),
          input.binding.mandatoryChecks, Vector(input.task.inputReference), "AdvisoryProposal")
        work = Dispatch.GenericWork(scope, input.task.continuation, input.task.schema, None, "deep-thinking",
          Dispatch.noLatencyLimitMillis, 0L, input.outputBytes.toInt, input.limit,
          requestedModel = input.task.requestedModel, phaseRoutingCapability = Some(Dispatch.phaseRoutingCapability),
          workKind = Some(WorkflowAiThinkingPolicy.WorkKind.StrategicDesign), verifiedFreeOnly = true,
          strategicAdvisory = true)
        // This is a registered route to the producer's verified-daily admission;
        // it is not an assertion that a quota reservation has succeeded.
        free = Strategy.FreeAllowance(eligible = true, includedOnly = true, verified = true)
        _ <- Dispatch.advisoryPreflight(work, input.task, input.binding, free, runnerAvailable = true).toOption
        state <- input.context.state
        intent = Strategy.AdvisoryIntent(source.participantIdentity, cursor.from.revision.value.toString,
          input.task.inputReference, input.binding, state.digest, input.task.attempt, input.task.continuation,
          input.task.inputReference, input.task.prompt, GoalPhaseApiReview.diffDigest(schema), input.outputBytes, input.outputTokens, input.limit)
      } yield (selected._1, input, work, Strategy.AdvisoryAttempt(intent, None))
      prepared match {
        case None => Consequence.success(None)
        case Some((runner, input, work, intent)) => for {
          saved <- AdvisoryAttemptSupport.saveC(source, d, core, cursor.from, cursor.from, intent)
          observed = try {
            Dispatch.dispatchRetainedC(runner, work, () => Consequence.success(input.task.prompt), core) match {
              case Consequence.Success(result) if result.disposition == Dispatch.Disposition.ApiCompleted =>
                val response = org.goldenport.cncf.spi.ai.runner.AiRecordResponse(result.record, result.model.map(_.wire), result.metadata)
                val observation = GoalPhaseApiReview.boundedRecordEvidence(response).getOrElse(io.circe.Json.obj())
                val metadata = io.circe.Json.obj(result.metadata.toVector.map { case (key, value) =>
                  key -> io.circe.Json.fromString(value) }*)
                val boundedMetadata = metadata.noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= input.limit
                val evidence = io.circe.Json.obj("observation" -> observation,
                  "routeAttempts" -> result.metadata.get("ai.task.route_attempts").fold(io.circe.Json.Null)(io.circe.Json.fromString),
                  "metadata" -> (if (boundedMetadata) metadata else io.circe.Json.Null),
                  "record" -> result.record.toJsonStringC.toOption.fold(io.circe.Json.Null)(io.circe.Json.fromString))
                (if (!boundedMetadata) Left("metadata exceeds retained bound") else GoalPhaseApiReview.advisoryResponse(input.task, input.context, input.binding,
                  input.outputBytes, input.outputTokens, input.limit, response)) match {
                  case Right(proposal) => Strategy.AdvisoryOutcome("completed", Some(proposal), Some(evidence))
                  case Left(_) => Strategy.AdvisoryOutcome(
                    if (boundedMetadata && GoalPhaseApiReview.advisoryReceiptSettled(input.task, input.context,
                      input.binding, input.outputBytes, input.outputTokens, input.limit, response)) "invalid" else "unknown",
                    None, Some(evidence))
                }
              case Consequence.Success(result) =>
                val metadata = io.circe.Json.obj(result.metadata.toVector.map { case (key, value) =>
                  key -> io.circe.Json.fromString(value) }*)
                val boundedMetadata = metadata.noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= input.limit
                val evidence = io.circe.Json.obj("disposition" -> io.circe.Json.fromString(result.disposition.wire),
                  "reason" -> result.reason.fold(io.circe.Json.Null)(r => io.circe.Json.fromString(r.wire)),
                  "metadata" -> (if (boundedMetadata) metadata else io.circe.Json.Null))
                Strategy.AdvisoryOutcome(if (boundedMetadata) Dispatch.advisoryTerminalDisposition(result.disposition,
                  result.metadata, input.task.attempt, input.task.continuation) else "unknown", None, Some(evidence))
              case Consequence.Failure(conclusion) => Strategy.AdvisoryOutcome(
                if (Dispatch.preparationNotDispatched(conclusion)) "no-dispatch" else "unknown", None,
                Some(io.circe.Json.obj("conclusion" -> Dispatch.conclusionEvidence(conclusion))))
            }
          } catch { case NonFatal(_) => Strategy.AdvisoryOutcome("unknown", None,
            Some(io.circe.Json.obj("effect" -> io.circe.Json.fromString("unknown")))) }
          completed <- AdvisoryAttemptSupport.saveC(source, d, core, cursor.from, saved, intent.copy(outcome = Some(observed)))
          wire <- F.waitC(completed, "Strategic advisory retained", "The original frontier remains open; no repair was admitted.")
            .flatMap(_after_native_c(source, cursor, _, core))
        } yield Some(wire)
      }
    }

    private def _strategic_sources(core: ActionCall.Core): Vector[GoalPhaseStrategicTaskDesign.IssuedAssessmentSource] =
      core.component.toVector.flatMap(_.port.entries.collect {
        case value: GoalPhaseStrategicTaskDesign.IssuedAssessmentSource => value
      })

    private def _strategic_assessment_c(source: F.Session, owner: GoalPhaseStrategicTaskDesign.IssuedAssessmentSource,
        input: S.Request, cursor: Cursor, core: ActionCall.Core): Consequence[Option[GoalPhaseStrategicTaskDesign.IssuedAssessment]] = {
      import GoalPhaseStrategicTaskDesign as Strategy
      val bounded = WorkflowAiDispatch.typedRunner(core).nonEmpty
      owner.assessmentWithWeekly(input, cursor.weeklyFact, core.executionContext.clock.instant().getEpochSecond).map(_.map { value =>
        val routed = Strategy.withBoundedDailyRoute(value, bounded)
        val recovered = for {
          finding <- Option(routed).flatMap(r => Option(r.findingStrategy).flatten)
          if finding.selection != null && finding.selection.isEmpty && finding.binding != null && finding.inventory != null &&
            finding.active != null && finding.grounds != null && finding.required != null && finding.authenticatedChecks != null &&
            finding.originalManifest != null && finding.ambiguityJustification != null &&
            finding.inventory == cursor.controller.findingInventory && input.kind == "RepairStep" &&
            input.selectedPlan == cursor.controller.plan
          last <- cursor.lastresult
          prior <- cursor.priorReviews.findLast(_.resultIdentity == last._2.resultReference.identity)
          if prior.result == last._2.result.value
          candidate <- last._1.candidate
          receipt <- last._1.checksReceipt
          issues <- cursor.issues
          active <- selectedReviewOccurrences(input, last._1, prior, issues, cursor.controller.ownerFindingEvidence,
            candidate, receipt)
          resource <- cursor.findingReviewResource
          budget <- Option(finding.budget).flatten
          limits <- Option(finding.originalLimits).flatten
          authenticated <- _advisory_validation_evidence(source, cursor)
          if finding.authenticatedChecks == authenticated
          selection <- GoalPhaseApiReview.captureAssessmentSelectionC(resource,
            "Assess the retained finding dispositions without changing their obligations.", core).toOption
          if selection.candidate == WorkflowDevelopmentController.Candidate(candidate.head, candidate.tree) &&
            receipt == selection.checksReceipt && input.stepIdentity.contains(selection.step) &&
            input.selectedPlan.revision == selection.plan
          original = finding.binding
          binding = original.copy(candidate = selection.candidate, component = selection.component, owner = selection.owner,
            session = selection.session, plan = selection.plan, step = selection.step, request = selection.continuation,
            continuation = selection.continuation, evidenceRevision = selection.revision,
            checksReceipt = selection.checksReceipt, allowedChecks = selection.allowedChecks)
          assessment = WorkflowDevelopmentController.assessFindings(finding.inventory, binding.candidate, binding.plan,
            active, finding.grounds, finding.required)
          context = GoalPhaseApiReview.prepareAssessmentContext(selection, binding, selection.candidate,
            selection.selectionCandidate, selection.request, selection.instructions, budget, finding.originalManifest,
            limits, finding.inventory, assessment, active, Some(authenticated))
        } yield finding.copy(active = active, binding = binding, context = context, selection = Some(selection))
        recovered.fold(routed)(finding => routed.copy(findingStrategy = Some(finding)))
      })
    }

    private def _prepared_compiler_rule_c(source: F.Session, cursor: Cursor, core: ActionCall.Core):
        Consequence[Option[(O.Step, DeterministicRepair.Transaction)]] =
      DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
        .filter((step, _, _) => _compile_tools_open(cursor, step.identity) &&
          !_compile_repairs_reverted(cursor).contains(Restore.Route.BuiltIn)) match {
        case Some((step, candidate, validation)) if cursor.controller.stage == O.Stage.Repair =>
          DeterministicRepair.prepareCompilerC(source, d, core, cursor.from, candidate, validation, step.ownedPaths.toSet)
            .map(_.map(step -> _))
        case _ => Consequence.success(None)
      }

    private def _apply_compiler_rule_c(source: F.Session, cursor: Cursor, core: ActionCall.Core,
        step: O.Step, transaction: DeterministicRepair.Transaction, decision: GoalPhaseStrategicTaskDesign.Decision.Deterministic):
        Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      _ <- if (GoalPhaseStrategicTaskDesign.admitsCompilerRule(decision, transaction)) Consequence.unit
        else F.invalid("The strategic rule differs from the qualified compiler transaction")
      _ = GoalPhaseRepairExecutionLog.record(core, d, transaction.session, step.identity, transaction.candidate,
        transaction.validationReference, _repair_apply_reference(transaction), "built-in", "selected", "deterministic-compiler-rule",
        Some(transaction.validationReference), Some("RepairStep"))
      saved <- DeterministicRepair.applyC(source, d, core, cursor.from, transaction, step.ownedPaths.toSet)
      _ = GoalPhaseRepairExecutionLog.record(core, d, transaction.session, step.identity, transaction.candidate,
        transaction.validationReference, _repair_apply_reference(transaction), "built-in", "adoption",
        saved.value.outcome.getOrElse("unknown"), Some(_repair_apply_reference(transaction)), Some("RepairStep"))
      _ = _record_diagnostic_bypass(source, cursor, core, saved)
      result <- F.waitC(saved.record, "Deterministic correction observed", "Continue using the retained file update outcome.")
        .flatMap(_after_native_c(source, cursor, _, core))
    } yield result

    private def _continue_strategic_rule_c(source: F.Session, cursor: Cursor, input: S.Request,
        decision: GoalPhaseStrategicTaskDesign.Decision.Deterministic, core: ActionCall.Core):
        Consequence[Either[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult, S.Request]] =
      if (!GoalPhaseStrategicTaskDesign.supportsCompilerRule(decision))
        GoalPhaseStrategicTaskDesign.attachTakeOver(input, "The selected deterministic rule has no matching owned effect")
          .fold(F.invalid, value => Consequence.success(Right(value)))
      else _prepared_compiler_rule_c(source, cursor, core).flatMap {
        case Some((step, transaction)) if GoalPhaseStrategicTaskDesign.admitsCompilerRule(decision, transaction) =>
          _apply_compiler_rule_c(source, cursor, core, step, transaction, decision).map(Left(_))
        case _ => GoalPhaseStrategicTaskDesign.attachTakeOver(input, "The selected deterministic rule has no matching owned effect")
          .fold(F.invalid, value => Consequence.success(Right(value)))
      }

    private def _strategic_route_c(source: F.Session, cursor: Cursor, semantic: O.Semantic, input: S.Request,
        core: ActionCall.Core): Consequence[Either[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult, S.Request]] = {
      import GoalPhaseStrategicTaskDesign as Strategy
      val sources = _strategic_sources(core)
      cursor.strategicAttempt match {
        case Some(retained) if retained.value.result.exists(_.disposition == "completed") => for {
          raw <- retained.value.result.flatMap(_.boundInput).map(Consequence.success)
            .getOrElse(F.invalid("completed strategic attempt lost its bound Work"))
          bound <- S.inputCodec.decode(raw).fold(F.invalid, Consequence.success)
          _ <- if (bound.copy(strategyContext = input.strategyContext, operatingProfile = None) == input) Consequence.unit
            else F.invalid("strategic result crosses current Work")
        } yield Right(bound.copy(operatingProfile = None))
        case Some(retained) if retained.value.result.exists(r => Set("no-dispatch", "invalid")(r.disposition)) =>
          if (sources.size != 1) Strategy.attachTakeOver(input, "Strategic fallback owner assessment is unavailable")
            .fold(F.invalid, value => Consequence.success(Right(value)))
          else _strategic_assessment_c(source, sources.head, input, cursor, core).flatMap {
            case None => Strategy.attachTakeOver(input, "Strategic fallback owner assessment is unavailable")
              .fold(F.invalid, value => Consequence.success(Right(value)))
            case Some(assessment) =>
              val outcome = if (retained.value.result.exists(_.disposition == "no-dispatch")) Strategy.RouteOutcome.Unavailable
                else Strategy.RouteOutcome.Invalid
              val updated = if (retained.value.intent.allowance == "codex-subscription")
                assessment.outcomes.copy(astra = Strategy.RouteOutcome.Unavailable, sol = outcome)
              else assessment.outcomes.copy(astra = outcome)
              Strategy.selectIssued(input, assessment.copy(outcomes = updated)) match {
                case Right(Strategy.IssuedResolution.Bound(bound)) => Consequence.success(Right(bound))
                case Right(Strategy.IssuedResolution.Pending(rule: Strategy.Decision.Deterministic)) =>
                  _continue_strategic_rule_c(source, cursor, input, rule, core)
                case Right(Strategy.IssuedResolution.Pending(Strategy.Decision.Design(_, "codex-subscription")))
                    if retained.value.intent.allowance == "verified-daily" =>
                  _start_strategic_c(source, cursor, semantic, sources.head, core, subscription = true,
                    priorAstra = Some(outcome)).map(Left(_))
                case Right(Strategy.IssuedResolution.Pending(Strategy.Decision.TakeOver(reason))) =>
                  Strategy.attachTakeOver(input, reason).fold(F.invalid, value => Consequence.success(Right(value)))
                case Right(Strategy.IssuedResolution.Pending(_)) =>
                  Strategy.attachTakeOver(input, "No eligible prepared strategic directive")
                    .fold(F.invalid, value => Consequence.success(Right(value)))
                case Right(Strategy.IssuedResolution.NeedsDecision(reason)) =>
                  _wait_cursor_c(cursor, "Finding assessment decision needed: " + reason).map(Left(_))
                case Left(reason) => F.invalid(reason)
              }
          }
        case Some(_) => F.invalid("unresolved strategic attempt cannot issue Work")
        case None if cursor.lastresult.exists { case (review, returned) =>
            review.kind == "ReviewStep" && returned.result.value.advisorySelection.nonEmpty
          } =>
          val decision = (for {
            last <- cursor.lastresult
            prior <- cursor.priorReviews.findLast(_.resultIdentity == last._2.resultReference.identity)
            if prior.result == last._2.result.value
            candidate <- last._1.candidate
            receipt <- last._1.checksReceipt
            issues <- cursor.issues
            validation <- cursor.validation
            checks <- _advisory_validation_evidence(source, cursor)
            originalChecks = validation.payload.receipts.filter(r =>
              validation.payload.selected.exists(c => c.identity == r.identity && c.dependency.isEmpty))
            restored <- GoalPhaseNativeReview.restoreChecksC(last._1, originalChecks).toOption
            context <- restored.review
            if context.checks == originalChecks && context.validationProof.isEmpty
          } yield selectedReviewDecision(input, restored, prior, issues, cursor.controller.ownerFindingEvidence,
            cursor.controller.findingInventory, candidate, receipt, checks, verifiedReview = true))
            .getOrElse(SelectedReviewDecision.DecisionNeeded)
          decision match {
            case SelectedReviewDecision.Deterministic => Consequence.success(Right(input))
            case SelectedReviewDecision.Ambiguous =>
              _decision_advisory_c(source, cursor, core, Some(input)).flatMap {
                case Some(wire) => Consequence.success(Left(wire))
                case None => _wait_cursor_c(cursor, "Bounded advisory is unavailable; no alternate route or repair is authorized.").map(Left(_))
              }
            case _ => _wait_cursor_c(cursor, "Selected review findings have incomplete or crossed owner evidence.").map(Left(_))
          }
        case None if (for {
          last <- cursor.lastresult
          prior <- input.review.toVector.flatMap(_.priorReviews).findLast(_.resultIdentity == last._2.resultReference.identity)
          directive <- cursor.controller.repairDirective
          issues <- cursor.issues
          candidate <- last._1.candidate
          receipt <- last._1.checksReceipt
          original <- last._1.review
          current <- input.review
        } yield last._2.result.value == prior.result &&
          current.changedPaths == original.changedPaths && current.diff == original.diff && current.checks == original.checks &&
          routineJudgmentScope(input, last._1, prior, candidate, receipt) &&
          routineAssignedReview(input, prior, directive, issues, cursor.controller.ownerFindingEvidence,
            candidate, receipt)).contains(true) =>
          Consequence.success(Right(input))
        case None if routineJudgmentDeclared(input) =>
          _wait_cursor_c(cursor, "Finding judgment requires complete owner-bound classification evidence.").map(Left(_))
        case None if !Set("RepairStep", "ReviewStep")(input.kind) || cursor.validation.isEmpty ||
            !Strategy.hasIssuedCandidate(input) || sources.isEmpty => Consequence.success(Right(input))
        case None if sources.size != 1 => F.invalid("Issued strategy assessment source is ambiguous")
        case None => _strategic_assessment_c(source, sources.head, input, cursor, core).flatMap {
          case None => Consequence.success(Right(input))
          case Some(assessment) => Strategy.selectIssued(input, assessment) match {
            case Right(Strategy.IssuedResolution.Bound(bound)) => Consequence.success(Right(bound))
            case Right(Strategy.IssuedResolution.Pending(rule: Strategy.Decision.Deterministic)) =>
              _continue_strategic_rule_c(source, cursor, input, rule, core)
            case Right(Strategy.IssuedResolution.Pending(Strategy.Decision.Design("gpt-6-astra", "verified-free"))) =>
              _start_strategic_c(source, cursor, semantic, sources.head, core).map(Left(_))
            case Right(Strategy.IssuedResolution.Pending(Strategy.Decision.Design(_, "codex-subscription"))) =>
              _start_strategic_c(source, cursor, semantic, sources.head, core, subscription = true).map(Left(_))
            case Right(Strategy.IssuedResolution.Pending(Strategy.Decision.TakeOver(reason))) =>
              Strategy.attachTakeOver(input, reason).fold(F.invalid, value => Consequence.success(Right(value)))
            case Right(Strategy.IssuedResolution.Pending(_)) =>
              Strategy.attachTakeOver(input, "No eligible prepared strategic directive")
                .fold(F.invalid, value => Consequence.success(Right(value)))
            case Right(Strategy.IssuedResolution.NeedsDecision(reason)) =>
              _wait_cursor_c(cursor, "Finding assessment decision needed: " + reason).map(Left(_))
            case Left(reason) => F.invalid(reason)
          }
        }
      }
    }

    private def _start_strategic_c(source: F.Session, cursor: Cursor, semantic: O.Semantic,
        owner: GoalPhaseStrategicTaskDesign.IssuedAssessmentSource, core: ActionCall.Core, subscription: Boolean = false,
        priorAstra: Option[GoalPhaseStrategicTaskDesign.RouteOutcome] = None):
        Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      import GoalPhaseStrategicTaskDesign as Strategy
      given org.goldenport.cncf.context.ExecutionContext = core.executionContext
      for {
        anticipated <- StrategicAttemptSupport.anticipatedC(cursor.from, subscription)
        future = cursor.copy(from = anticipated)
        review <- _review_context_c(future, semantic.key.kind.toString)
        failure <- _check_failure_context_c(future, semantic.key.kind.toString)
        publication <- _publication_failure_context_c(future, semantic.key.kind.toString)
        initial <- _request(source, future, semantic, review, failure, publication)
        assessed <- _strategic_assessment_c(source, owner, initial, cursor, core).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("anticipated Work assessment is unavailable")))
        assessment = priorAstra.fold(assessed)(outcome => assessed.copy(outcomes = assessed.outcomes.copy(astra = outcome)))
        deferred = cursor.controller.phaseFixCheckDeferral.nonEmpty ||
          _initial_phase_provenance(cursor).exists(admission => admission.phaseFixCheckDeferred &&
            failure.exists(_.validation.sourceRevision == admission.payload.validationSourceRevision))
        draft <- _prepare_assigned_c(source, initial, anticipated, cursor.controller,
          if (_is_review(initial)) cursor.candidate else None, cursor.documentpolicy, cursor.findings,
          cursor.dependencyApprovals, cursor.dependencyAdmission, cursor.dependencyChain, cursor.dependencySourceDirection,
          cursor.consumptionDirection, cursor.stepReviewRequest.map(_.reason), _source_history_failure_provenance(cursor), deferred)
        plan = draft.copy(validation = cursor.validation)
        _ <- GoalPhaseReleaseRepairContinuation.beforeWorkC(d, core, plan.input)
        _ <- plan.input.providerDecline.fold(Consequence.unit)(_ => _unchanged_decline_candidate_c(plan, core))
        issued <- source.storage.bindIssuedC(F.completionOperation, S.inputCodec)
        existing <- issued.loadC(_assigned_id(source, plan.input))(using core.executionContext)
        _ <- if (existing.isEmpty) Consequence.unit else F.invalid("strategic attempt cannot replace an issued Work")
        _ <- _preissue_c(plan, core)
        captured <- _capture_assigned_c(plan, _provider_failures(cursor, initial.kind), core)
        order <- _work_order_c(captured)
        mode <- NativeWorkflowIssuedWorkContext.goalModeC(captured.input.kind)
        context <- NativeWorkflowIssuedWorkContext.fromIssuedC(captured.work, mode, S.inputCodec)
        reference <- WorkflowRetainedWork.referenceC(context, core)
        resource = WorkflowRetainedWork.resource(reference)
        draftIntent <- Strategy.strategicIntent(captured.work, assessment, resource, subscription).fold(F.invalid, Consequence.success)
        _ <- if (priorAstra.isEmpty || (subscription && cursor.strategicAttempt.exists(previous =>
          Strategy.canFollowAstra(previous.value, draftIntent)))) Consequence.unit
          else F.invalid("Subscription attempt crosses its actual Astra outcome")
        _ <- if (order.request.continuationId.value == draftIntent.intent.continuation &&
          order.request.expectedRevision.value == draftIntent.intent.expectedRevision) Consequence.unit
          else F.invalid("strategic attempt differs from anticipated Work")
        intent <- if (subscription) {
          import WorkflowAiDispatch as Dispatch
          import WorkflowAiThinkingPolicy.WorkKind
          val binding = draftIntent.intent
          val scope = Dispatch.Scope(binding.attempt, WorkKind.StrategicDesign, captured.input.purpose,
            Some(binding.candidate.tree), Vector("Derive a directive for this issued strategic request"),
            Vector(resource), "TaskSpecification")
          val work = Dispatch.GenericWork(scope, binding.continuation,
            org.goldenport.record.Record.dataAuto("type" -> "object"), None,
            "deep-thinking", 60000L, 0L, 65536, Dispatch.reviewMaximumBytes,
            workKind = Some(WorkKind.StrategicDesign))
          val authorized = Dispatch.Decision("codex", "hardest", binding.model, "xhigh",
            "Verified subscription strategy", Some("deep-thinking"))
          Dispatch.resolveCallerLocalC(core, work, authorized)(value =>
            value.transport == "codex" && value.model == binding.model).map(choice =>
            draftIntent.copy(intent = binding.copy(callerChoice = Some(choice))))
        } else Consequence.success(draftIntent)
        limit <- GoalPhaseApiReview.packageLimitC(core)
        task = GoalPhaseApiReview.strategicTask(captured.input, assessment, intent.intent.attempt,
          intent.intent.continuation, resource, limit)
        selection = WorkflowAiDispatch.selectTypedRunner(core)
        runner = selection.toOption
        saved <- StrategicAttemptSupport.saveC(source, d, core, cursor.from, cursor.from, intent)
        wire <- if (subscription) F.waitC(saved, "Subscription strategic intent retained",
          intent.intent.callerChoice.fold("")(_.detail + ". ") +
            "Await a one-time claim; no execution was dispatched. Intent: " + intent.intent.inputReference +
            "; attempt: " + intent.intent.attempt + "; source: " + cursor.from.identity.value + "@" + cursor.from.revision.value +
            "; retained revision: " + saved.revision.value)
        else {
        var strategicRouteEvidence = Option.empty[io.circe.Json]
        val output = try (task, runner) match {
          case (Some(value), Some((typedRunner, usingPhaseRunner))) =>
            val scope = WorkflowAiDispatch.Scope(value.attempt, WorkflowAiThinkingPolicy.WorkKind.StrategicDesign, captured.input.purpose,
              captured.input.candidate.map(_.tree), Vector("Preserve the issued strategic contract"),
              Vector(resource), "TaskSpecification")
            val work = WorkflowAiDispatch.GenericWork(scope, value.continuation, value.schema, None,
              "deep-thinking", WorkflowAiDispatch.noLatencyLimitMillis, 0L, 65536, math.min(limit, WorkflowAiDispatch.reviewMaximumBytes),
              requestedModel = value.requestedModel, phaseRoutingCapability = Option.when(usingPhaseRunner)(WorkflowAiDispatch.phaseRoutingCapability),
              workKind = Option.when(usingPhaseRunner)(WorkflowAiThinkingPolicy.WorkKind.StrategicDesign))
            WorkflowAiDispatch.dispatchRetainedC(typedRunner, work,
              () => Consequence.success(value.prompt), core) match {
              case Consequence.Success(result) if result.disposition == WorkflowAiDispatch.Disposition.ApiCompleted =>
                GoalPhaseApiReview.BoundedRecordResult.Completed(
                  org.goldenport.cncf.spi.ai.runner.AiRecordResponse(result.record, result.model.map(_.wire), result.metadata))
              case Consequence.Success(result) =>
                strategicRouteEvidence = Some(io.circe.Json.obj(result.metadata.toVector.map { case (key, value) =>
                  key -> io.circe.Json.fromString(value) }*))
                if (Set(WorkflowAiDispatch.Disposition.Unavailable, WorkflowAiDispatch.Disposition.ApiDeclined)(result.disposition))
                  GoalPhaseApiReview.BoundedRecordResult.Declined
                else GoalPhaseApiReview.BoundedRecordResult.Unbound(None, None, None)
              case Consequence.Failure(conclusion) =>
                strategicRouteEvidence = Some(WorkflowAiDispatch.conclusionEvidence(conclusion))
                GoalPhaseApiReview.BoundedRecordResult.Unbound(None, None, None)
            }
          case (None, _) => GoalPhaseApiReview.BoundedRecordResult.Blocked("ai.input-budget")
          case (Some(_), None) =>
            strategicRouteEvidence = Some(io.circe.Json.obj("reason" -> io.circe.Json.fromString(selection.left.toOption.map(_.wire).getOrElse(WorkflowAiDispatch.RunnerRefusal.Unavailable.wire))))
            GoalPhaseApiReview.BoundedRecordResult.Declined
        } catch { case NonFatal(_) => GoalPhaseApiReview.BoundedRecordResult.Unbound(None, None, None) }
        for {
          observed <- Strategy.strategicAttemptResult(intent, assessment, output, strategicRouteEvidence).fold(F.invalid, Consequence.success)
          result <- StrategicAttemptSupport.saveC(source, d, core, cursor.from, saved, observed)
          response <- F.waitC(result, "Strategic design attempt retained", "Continue from its retained outcome.")
            .flatMap(_after_native_c(source, cursor, _, core))
        } yield response
        }
      } yield wire
    }

    private def _has_provider_decline(cursor: Cursor): Boolean = cursor.controller.next match {
      case semantic: O.Semantic => _provider_decline(cursor, semantic).nonEmpty
      case _ => false
    }

    private def _provider_decline(cursor: Cursor, semantic: O.Semantic): Option[GoalPhaseProviderTakeover.Decline] =
      cursor.lastresult.flatMap { case (prior, returned) =>
        Option.when(returned.result.value.outcome == "declined" &&
            prior.kind == semantic.key.kind.toString && prior.stepIdentity == semantic.key.step &&
            prior.generation == semantic.key.generation && prior.selectedPlan == semantic.selectedPlan)(prior)
          .flatMap(input => GoalPhaseProviderTakeover.declineC(input, returned).toOption.flatten)
      }

    private def _step_binding_c(cursor: Cursor):
      Consequence[(GoalPhaseStepStrategy.Binding, Vector[GoalPhaseRepairPlanningContinuation.AcceptedPredecessor])] =
      cursor.phaseStrategy.map(saved => GoalPhaseStepStrategy.bindingWithPlanningC(cursor.controller, saved.value,
        cursor.completedCandidates, reconstructedValidation = _reconstructed_validation_strategy(cursor),
        adoptedRepair = _adopted_repair_strategy(cursor)))
        .getOrElse(F.invalid("Step strategy requires its adopted Phase design"))

    private def _issued_purpose(cursor: Cursor, semantic: O.Semantic, failure: Option[S.CheckFailureContext],
      review: Option[GoalPhaseNativeReview.Context], legacy: Boolean = false): String = {
      // New work carries complete guidance in its typed Application, separately
      // from the compact semantic purpose used by strategy capture and matching.
      val guidance = if (!legacy || semantic.key.kind != O.WorkKind.ImplementStep) None else for {
        saved <- cursor.stepStrategy
        phase <- cursor.phaseStrategy
        binding <- GoalPhaseStepStrategy.bindingC(cursor.controller, phase.value).toOption
        text <- GoalPhaseStepStrategy.guidance(saved.value, binding)
      } yield text
      val selected = Option.when(semantic.key.kind == O.WorkKind.RepairStep)(
        _active_reserved_alternative(cursor).filter(_.generation == semantic.key.generation)).flatten
      selected.map(_.selected.reason).getOrElse(_purpose(semantic, failure, review) + guidance.getOrElse(""))
    }

    private def _step_evidence_notice(cursor: Cursor, kind: String): String = {
      val evidence = if (kind == "ReviewPhase") {
        val pending = cursor.issues.toVector.flatMap(_.issues).filter(GoalPhaseFixIssues.unresolved).map(_.identity).toSet
        cursor.stepEvidenceDeferrals.flatMap { case (reference, rationale, gaps) =>
          gaps.filter(gap => pending(gap.issueIdentity)).map(gap =>
            gap.issueIdentity + " — " + gap.rationale + " (Human direction " + reference.identity +
              "@" + reference.revision + ": " + rationale + ")")
        }
      } else Vector.empty
      if (evidence.isEmpty) "" else evidence.mkString(
        "\nEvaluate unverified evidence carried from accepted Steps. Each issue remains open until evaluated or separately deferred by the Phase acceptance policy:\n", "\n", "\n")
    }

    private def _issued_purpose_matches(input: S.Request, cursor: Cursor, semantic: O.Semantic,
      failure: Option[S.CheckFailureContext], review: Option[GoalPhaseNativeReview.Context]): Boolean = {
      val purpose = _reverted_purpose(cursor, semantic, _issued_purpose(cursor, semantic, failure, review))
      java.util.Objects.equals(input.purpose, purpose) ||
        (input.strategyContext.flatMap(_.application).isEmpty && java.util.Objects.equals(input.purpose,
          _reverted_purpose(cursor, semantic, _issued_purpose(cursor, semantic, failure, review, legacy = true))))
    }

    private def _purpose(semantic: O.Semantic, failure: Option[S.CheckFailureContext],
      review: Option[GoalPhaseNativeReview.Context]): String =
      if (semantic.key.kind == O.WorkKind.RepairStep && failure.exists(_.initialPhaseRepair.nonEmpty))
        "Repair the first failed whole-Phase check chain within the unchanged Plan scope; preserve closed Steps. No prior Phase review exists; fresh checks and independent Phase review remain required."
      else GoalPhaseNativeReview.requestPurpose(semantic, review)

    private def _step_review_motivation(kind: String, reason: Option[String]): String =
      if (kind == "ReviewStep") reason.fold("")(value =>
        " Native precommit review requested. Motivating observation (not an accepted review verdict or authority): " + value)
      else ""

    private def _admission_reuse_summary(kind: String, validation: Option[GoalPhaseNativeValidation.Saved]): String =
      if (kind == "ReviewStep") validation.flatMap(saved => NativeWorkflowOperationOutput.goalAdmissionReuseSummary(saved.payload))
        .fold("")(summary => " " + summary)
      else ""

    private def _work_output_c(plan: Prepared, core: ActionCall.Core):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      if (_owned_native_review(plan).nonEmpty)
        F.waitC(plan.pending, "Native review result retained", "Continue ordinary native review admission.")
      else if (_owned_program_repair(plan).nonEmpty)
        F.waitC(plan.pending, "Native repair result retained", "Continue ordinary native repair admission.")
      else for {
        _ <- _historical_freshness_c(plan, core)
        output <- NativeWorkflowOperationOutput.goalWorkRequestC(plan.work, core).map { result =>
        val motivation = _step_review_motivation(plan.input.kind, plan.stepReviewReason) +
          _admission_reuse_summary(plan.input.kind, plan.validation)
        val takeOver = plan.input.strategyContext.flatMap(_.takeOverReason).fold("")(reason =>
          " Strategic Take Over: " + reason + ".")
        val compilerNotice = if (plan.input.kind == "RepairStep") plan.compilerNoSendReason.fold("")(reason =>
          " Bounded compiler repair was not dispatched (" + reason + ").") else ""
        val projected = result.issuedWorkContext.filter(_ => GoalPhaseRepairExecutionLog.isPhaseCodexCaller(plan.work)).fold(result) { context =>
          GoalPhaseRepairExecutionLog.phaseCallerProjection(result, _caller_opportunity(plan, context.continuationId),
            context.continuationId)
        }
        val described = projected.copy(message = result.message + motivation + takeOver + compilerNotice,
          invocationMetrics = result.issuedWorkContext.map(context => Metrics.invocationWork(result.sessionId,
            "advance", context.continuationId, plan.input.kind, plan.input.stepIdentity,
            Some(plan.input.selectedPlan.repository), None)))
        plan.validation.filter(saved => plan.input.checkFailure.forall(_.validation == saved.payload))
          .fold(described)(WorkflowRetainedSnapshot.withGoalValidation(_, core, described))
      }
    } yield output

    private def _caller_opportunity(plan: Prepared, continuation: String): GoalPhaseRepairExecutionLog.Opportunity =
      GoalPhaseRepairExecutionLog.phaseCallerOpportunity(d.target.root, plan.input, continuation, plan.nativeReview)

    private def _compiler_no_send_reason(cursor: Cursor): Option[String] = for {
      step <- cursor.controller.plan.steps.lift(cursor.controller.cursor).map(_.identity)
      tree <- cursor.candidate.flatMap(_.payload.candidate).map(_.tree)
      attempt <- cursor.compilerAttempts.get((step, tree)).map(_.value)
      if attempt.outcome.contains("blocked")
      reason <- attempt.evidence.flatMap(_.hcursor.get[String]("reason").toOption)
      if Set(WorkflowAiDispatch.RunnerRefusal.RequiredUnavailable.wire,
        WorkflowAiDispatch.RunnerRefusal.InvalidPolicy.wire, WorkflowAiDispatch.RunnerRefusal.Unavailable.wire)(reason)
    } yield reason

    private def _historical_freshness_c(plan: Prepared, core: ActionCall.Core): Consequence[Unit] = for {
      _ <- _repair_planning_current_c(plan, core, beforeIssue = false)
      _ <- if (plan.dependencyChain.historicalPhase.isEmpty) Consequence.unit
        else GoalPhaseDependencySourceRevision.chainFreshnessC(core, Some(plan.dependencyChain), Vector.empty, Vector.empty)
    } yield ()

    private def _repair_planning_current_c(plan: Prepared, core: ActionCall.Core, beforeIssue: Boolean): Consequence[Unit] =
      plan.repairPlanning.fold(Consequence.unit) { case (proof, staged) =>
        if (!plan.input.candidate.contains(proof.candidate)) F.invalid("Repair WorkOrder crosses the retained planning continuation")
        else GoalPhaseRepairPlanningContinuation.currentC(d, core, proof, staged, plan.controller.step.ownedPaths, beforeIssue)
      }

    private def _triage_context(cursor: Cursor, kind: String): Option[GoalPhaseStepTriage.Context] =
      if (kind != "TriageStep") None else for {
        candidate <- cursor.candidate
        diff <- GoalPhaseNativeCandidate.workDiff(candidate.payload)
        validation <- cursor.validation
        assessment <- validation.payload.assessment
        if assessment.branch == "triage" && validation.payload.outcome.contains("passed") &&
          candidate.payload.candidate.contains(assessment.candidate) &&
          validation.payload.receipts.size == validation.payload.selected.size &&
          GoalPhaseNativeValidation.successful(validation.payload.receipts, validation.payload.selected)
        selected = validation.payload.selected.filter(_.dependency.isEmpty)
        checks = validation.payload.receipts.filter(r => selected.exists(_.identity == r.identity))
        if GoalPhaseNativeMetadata.declaredIdentities(selected) == assessment.checks &&
          checks.map(_.identity) == selected.map(_.identity)
      } yield GoalPhaseStepTriage.Context(GoalPhaseNativeCandidate.workPaths(candidate.payload), diff, checks, assessment)

    private def _provider_validation_reference(value: GoalPhaseNativeValidation.Saved): String =
      value.record.identity.value + ":ordered-validation:" + value.payload.sourceRevision + ":validation"

    private def _provider_failures(cursor: Cursor, kind: String): Vector[GoalPhaseProviderTakeover.Failure] =
      if (kind == "RepairStep" && cursor.validation.exists(value => cursor.providerFailures.lastOption.exists(last =>
        last.validation == _provider_validation_reference(value)))) cursor.providerFailures
      else Vector.empty

    private def _unchanged_decline_candidate_c(plan: Prepared, core: ActionCall.Core): Consequence[Unit] = for {
      step <- plan.input.selectedPlan.steps.find(s => plan.input.stepIdentity.contains(s.identity))
        .map(Consequence.success).getOrElse(F.invalid("Decline has no selected Step"))
      expected = plan.validation.map(_.payload.candidate).getOrElse(plan.controller.candidateBase)
      root <- G.rootC(core)
      observed <- G.observeC(core)
      index <- G.indexTreeC(core)
      _ <- if (root == d.target.root.toString && observed.branch == d.target.localBranch &&
          observed.head == expected.head && index == expected.tree &&
          observed.dirty.forall(change => change.worktree == ' ' || !step.ownedPaths.exists(owner =>
            change.path == owner || change.path.startsWith(owner + "/"))))
        Consequence.unit else F.invalid("Provider decline cannot transfer a changed candidate or partial edits")
    } yield ()

    private def _issue_assigned_c(plan: Prepared, failureHistory: Vector[GoalPhaseProviderTakeover.Failure],
      core: ActionCall.Core, strategic: Option[StrategicAttemptSupport.Retained] = None,
      fallbackreason: Option[String] = None,
      consumedreview: Option[GoalPhaseConsumedReviewRecovery.Replacement] = None): Consequence[Prepared] = for {
      _ <- GoalPhaseReleaseRepairContinuation.beforeWorkC(d, core, plan.input)
      _ <- plan.input.providerDecline.fold(Consequence.unit)(_ => _unchanged_decline_candidate_c(plan, core))
      intent <- plan.intent.map(Consequence.success).getOrElse(F.invalid("retained work cannot be resuspended"))
      issued <- plan.source.storage.bindIssuedC(F.completionOperation, S.inputCodec)
      existing <- issued.loadC(_assigned_id(plan.source, plan.input))(using core.executionContext)
      _ <- if (existing.isEmpty) Consequence.unit else F.invalid("saved issue has no corresponding actual pending frontier")
      _ <- _preissue_c(plan, core)
      captured <- if (consumedreview.nonEmpty) Consequence.success(plan)
        else plan.nativeProgramRepair.filter(progress => IncludedAttempt.repairPreparationNotDispatched(progress.attempt) ||
        _grouped_caller_context(progress).nonEmpty ||
        ProgramRepair.groupCount(progress.material.followupSlotsVersion).isEmpty &&
        (progress.attempt.outcome.exists(_.status == "caller-execution") ||
          progress.claude.exists(_.value.outcome.exists(value => _claude_repair_fallback(value.status))))) match {
        case Some(progress) => for {
          restored <- _restore_program_repair_caller_c(plan, progress)
          order <- _work_order_c(restored)
          profile <- restored.input.operatingProfile.map(Consequence.success)
            .getOrElse(F.invalid("Generic caller repair has no retained operating profile"))
          fallback <- profile.fallbackDecision.filter(_.transport == "codex").map(Consequence.success)
            .getOrElse(F.invalid("Generic caller repair has no retained Codex decision"))
          selected <- (if (IncludedAttempt.repairPreparationNotDispatched(progress.attempt) || _grouped_caller_context(progress).nonEmpty ||
              progress.claude.exists(_.value.outcome.exists(value => _claude_repair_fallback(value.status))))
              Some(fallback) else progress.attempt.outcome.flatMap(_.evidence).flatMap(WorkflowAiDispatch.retainedCaller(fallback, _)))
            .filter(selected => profile.dispatch.exists(WorkflowAiDispatch.decisionValid(_, selected)))
            .map(Consequence.success).getOrElse(F.invalid("Generic caller repair crosses its issued Codex assignment"))
          input = restored.input.copy(operatingProfile = Some(profile.copy(dispatchDecision = Some(selected), fallbackDecision = None)))
          updated = order.copy(request = order.request.copy(input = order.request.input.map(_.copy(value = input))),
            presentation = order.presentation.copy(reason = Some(progress.summary)))
        } yield restored.copy(input = input, work = restored.work.copy(current = updated))
        case None => _owned_program_repair(plan) match {
        case Some(progress) => _restore_program_repair_c(plan, progress).flatMap { restored => for {
          order <- _work_order_c(restored)
          marked = order.copy(presentation = order.presentation.copy(reason = Some(ProgramRepair.privateReason)))
        } yield restored.copy(work = restored.work.copy(current = marked)) }
        case None => _owned_native_review(plan) match {
        case Some(retained) => _restore_native_review_c(plan, retained)
        case None => _capture_assigned_c(plan, failureHistory, core,
          resolveCaller = plan.nativeReview.isEmpty).flatMap { captured =>
          plan.nativeReview.filter(_.route == NativeReviewAttempt.Route.Codex)
            .flatMap(_.value.binding.profile).flatMap(profile => profile.fallbackDecision.orElse(
              profile.dispatchDecision.filter(WorkflowAiDispatch.roleResolved))) match {
            case None => Consequence.success(captured)
            case Some(fallback) => for {
              order <- _work_order_c(captured)
              profile <- captured.input.operatingProfile.map(Consequence.success)
                .getOrElse(F.invalid("Retained fallback has no issued operating profile"))
              _ <- if (profile.dispatch.exists(policy => WorkflowAiDispatch.fallbackDecisionValid(policy, fallback)))
                Consequence.unit else F.invalid("Retained Codex fallback differs from the issued logical policy")
              selected <- plan.nativeReview.flatMap(_.value.outcome).filter(_.status == "caller-execution")
                .flatMap(_.receipt) match {
                  case Some(receipt) => WorkflowAiDispatch.retainedCaller(fallback, receipt.facts)
                    .filter(selected => profile.dispatch.exists(WorkflowAiDispatch.decisionValid(_, selected)))
                    .map(Consequence.success).getOrElse(F.invalid("Retained review caller assignment is invalid"))
                  case None => Consequence.success(fallback)
                }
              input = captured.input.copy(operatingProfile = Some(profile.copy(dispatchDecision = Some(selected), fallbackDecision = None)))
              restored = order.copy(request = order.request.copy(input = order.request.input.map(_.copy(value = input))))
            } yield captured.copy(input = input, work = captured.work.copy(current = restored))
          }
        }
        }
      }}
      presented <- plan.nativeReview.filter(_.route == NativeReviewAttempt.Route.Codex) match {
        case None => Consequence.success(captured)
        case Some(retained) => for {
          order <- _work_order_c(captured)
          binding = retained.value.binding
          input = captured.input
          _ <- if (retained.rejectedResultFallbackFrom.isEmpty || NativeReviewAttempt.rejectedResultFallbackWorkMatches(retained, input, order))
            Consequence.unit else F.invalid("Returned review fallback crosses its retained independent Codex assignment")
          sameScope = input.instanceIdentity == binding.session && input.kind == binding.kind &&
            input.stepIdentity == binding.step && input.generation == binding.generation &&
            input.selectedPlan.identity == binding.plan.identity && input.selectedPlan.revision == binding.plan.revision &&
            input.selectedPlan.phase == binding.phase && input.selectedPlan.repository == binding.repository &&
            input.candidate.contains(binding.candidate) && input.checksReceipt.contains(binding.checksReceipt)
          sameOrder = order.request.continuationId.value == binding.continuation &&
            order.request.expectedRevision.value.toLong == binding.revision
          summary = retained.rejectedResultFallbackFrom.fold(NativeReviewAttempt.summary(retained.value)) { original =>
            (if (original == binding.attempt) s"Native provider review $original returned an unusable result. "
              else s"Native provider reviews $original and ${binding.attempt} returned unusable results. ") +
              NativeReviewAttempt.retainedSummary(retained) + " " +
              "Continuing with the retained independent Codex assignment."
          }
          reason = order.presentation.reason.filter(_.nonEmpty).fold(summary) { existing =>
            if (existing.contains(summary)) existing else existing + " " + summary
          }
          marked = order.copy(presentation = order.presentation.copy(reason = Some(reason)))
        } yield if (sameScope && sameOrder) captured.copy(work = captured.work.copy(current = marked)) else captured
      }
      _ <- strategic.fold(Consequence.unit) { retained => for {
        initial <- S.inputCodec.decode(retained.value.intent.issuedInput).fold(F.invalid, Consequence.success)
        order <- _work_order_c(captured)
        _ <- if (captured.input.copy(strategyContext = initial.strategyContext) == initial &&
          order.request.continuationId.value == retained.value.intent.continuation &&
          order.request.expectedRevision.value == retained.value.intent.expectedRevision) Consequence.unit
          else F.invalid("strategic Work differs from its retained anticipated input")
      } yield () }
      caller <- consumedreview.fold(Consequence.success(presented))(_consumed_review_caller_c(presented, _))
      withfallback <- fallbackreason.filter(_ => _owned_program_repair(caller).isEmpty &&
        _owned_native_review(caller).isEmpty).fold(Consequence.success(caller)) { reason =>
        _work_order_c(caller).map { order =>
          val text = order.presentation.reason.filter(_.nonEmpty).fold(reason)(existing =>
            if (existing.contains(reason)) existing else reason + " " + existing)
          caller.copy(work = caller.work.copy(current = order.copy(presentation =
            order.presentation.copy(reason = Some(text)))))
        }
      }
      observed <- if (strategic.isEmpty && plan.nativeReview.isEmpty && plan.nativeProgramRepair.isEmpty &&
          Set("ImplementStep", "RepairStep", "TriageStep")(withfallback.input.kind) &&
          withfallback.input.operatingProfile.flatMap(_.dispatch).exists(_.placement == "DELEGATED") &&
          !withfallback.input.operatingProfile.flatMap(_.dispatchDecision).exists(WorkflowAiDispatch.roleResolved))
        _caller_local_decision_c(withfallback, core)
      else Consequence.success(withfallback)
      durable <- _durable_work_c(observed)
      _ <- issued.suspendC(intent, durable)(using core.executionContext)
      _ = observed.work.current match {
        case order: WorkflowContinuation.WorkOrder[S.Request]
            if _owned_native_review(observed).isEmpty && _owned_program_repair(observed).isEmpty &&
              !_claude_review_eligible(observed) &&
              GoalPhaseRepairExecutionLog.isPhaseCodexCaller(observed.work) =>
          val continuation = order.request.continuationId.value
          GoalPhaseRepairExecutionLog.callerIssued(core, _caller_opportunity(observed, continuation), continuation,
            GoalPhaseRepairExecutionLog.CallerRoute.Codex, observed.input.operatingProfile.flatMap(_.dispatchDecision))
        case _ => ()
      }
    } yield observed

    private def _consumed_review_assignment(binding: NativeReviewAttempt.Binding, input: S.Request,
      order: WorkflowContinuation.WorkOrder[S.Request]): Boolean = {
      val saved = binding.profile.flatMap(_.fallbackDecision)
      saved.exists(decision => decision.transport == "codex" && input.operatingProfile.exists(profile =>
        profile.dispatchDecision.contains(decision) && profile.fallbackDecision.isEmpty &&
          profile.dispatch == binding.profile.flatMap(_.dispatch) &&
          profile.dispatch.exists(WorkflowAiDispatch.fallbackDecisionValid(_, decision)) &&
          GoalPhaseOperatingProfiles.workScopeC(order.request.continuationId, input).toOption == profile.workScope)) &&
        order.requirement.disposition.exists(value => value.placement == ExecutionPlacement.Delegated &&
          value.independence == ExecutionIndependence.Required && binding.origin.contains(value.originContextIdentity))
    }

    private def _consumed_review_caller_c(plan: Prepared,
      replacement: GoalPhaseConsumedReviewRecovery.Replacement): Consequence[Prepared] = for {
      order <- _work_order_c(plan)
      binding = replacement.binding
      profile <- binding.profile.map(Consequence.success)
        .getOrElse(F.invalid("Replacement review has no retained operating profile"))
      fallback <- profile.fallbackDecision.map(Consequence.success)
        .getOrElse(F.invalid("Replacement review has no authorized independent caller"))
      origin <- binding.origin.map(Consequence.success).getOrElse(F.invalid("Replacement review has no retained independent origin"))
      scope <- GoalPhaseOperatingProfiles.workScopeC(order.request.continuationId, plan.input)
      input = plan.input.copy(operatingProfile = Some(profile.copy(dispatchDecision = Some(fallback),
        fallbackDecision = None, workScope = Some(scope))))
      reason = replacement.reason
      updated = order.copy(requirement = order.requirement.copy(disposition = Some(
        ExecutionDisposition(ExecutionPlacement.Delegated, ExecutionIndependence.Required, origin))),
        request = order.request.copy(input = order.request.input.map(_.copy(value = input))),
        presentation = order.presentation.copy(reason = Some(order.presentation.reason.fold(reason)(_ + " " + reason))))
      _ <- if (binding.matchesSubject(input) && _consumed_review_assignment(binding, input, updated)) Consequence.unit
        else F.invalid("Replacement review crosses its original checked candidate or independent caller")
    } yield plan.copy(input = input, work = plan.work.copy(current = updated))

    /** Fresh caller-owned work goes through the same typed selection boundary.
      * No source material is available to an API at this boundary. The resulting
      * caller choice and the no-send reason are retained in the issued Work. */
    private def _caller_local_decision_c(plan: Prepared, core: ActionCall.Core): Consequence[Prepared] = {
      import WorkflowAiDispatch as Dispatch
      import WorkflowAiThinkingPolicy.WorkKind
      for {
        order <- _work_order_c(plan)
        profile <- plan.input.operatingProfile.map(Consequence.success)
          .getOrElse(F.invalid("Caller-local work has no operating profile"))
        policy <- profile.dispatch.map(Consequence.success)
          .getOrElse(F.invalid("Caller-local work has no dispatch policy"))
        candidate <- profile.dispatchDecision.filter(value => value.transport == "codex" &&
          Dispatch.decisionValid(policy, value)).orElse(Dispatch.standardDecision(policy))
          .map(Consequence.success).getOrElse(F.invalid("No authorized caller exists for the issued dispatch policy"))
        scope <- profile.workScope.map(Consequence.success).getOrElse(
          GoalPhaseOperatingProfiles.workScopeC(order.request.continuationId, plan.input))
        kind = plan.input.kind match {
          case "ImplementStep" => WorkKind.Implementation
          case "TriageStep" => WorkKind.ScopedAnalysis
          case _ => WorkKind.ProgramRepair
        }
        thinkingScope = if (plan.input.kind == "ImplementStep") Dispatch.implementationThinkingScope(scope, policy) else scope
        work = Dispatch.GenericWork(thinkingScope, order.request.continuationId.value,
          org.goldenport.record.Record.dataAuto("type" -> "object"), None,
          "standard-work", 60000L, 0L, 4096, Dispatch.reviewMaximumBytes, workKind = Some(kind))
        selected <- Dispatch.resolveCallerLocalC(core, work, candidate)(Dispatch.decisionValid(policy, _))
        input = plan.input.copy(operatingProfile = Some(profile.copy(dispatchDecision = Some(selected.decision),
          fallbackDecision = None, workScope = Some(scope))))
        detail = selected.detail
        reason = order.presentation.reason.filter(_.nonEmpty).fold(detail)(existing =>
          if (existing.contains(detail)) existing else existing + " " + detail)
        marked = order.copy(request = order.request.copy(input = order.request.input.map(_.copy(value = input))),
          presentation = order.presentation.copy(reason = Some(reason)))
      } yield plan.copy(input = input, work = plan.work.copy(current = marked))
    }

    /** Checks that a recovery ran again belong to its entry, not to the damaged one. */
    private def _recovered_checks_c(source: F.Session, plan: Prepared): Consequence[Option[InstanceRecord]] =
      plan.validation.flatMap(_.payload.sourceRevision.toLongOption).fold(Consequence.success(Option.empty[InstanceRecord])) {
        revision => GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(revision))
          .map(record => Option(record).filter(OR.isRecovery))
      }

    private def _preissue_c(plan: Prepared, core: ActionCall.Core): Consequence[Unit] = for {
      _ <- _repair_planning_current_c(plan, core, beforeIssue = true)
      _ <- if (Set("ImplementStep", "RepairStep")(plan.input.kind))
        plan.input.stepIdentity.flatMap(id => plan.input.selectedPlan.steps.find(_.identity == id)).fold(Consequence.unit) { step =>
          val kind = if (plan.input.kind == "ImplementStep") WorkflowDevelopmentController.WorkKind.Implement
            else WorkflowDevelopmentController.WorkKind.Repair
          WorkflowDevelopmentController.workEntryC(WorkflowDevelopmentController.WorkEntry(kind, step.identity,
            step.ownedPaths, plan.candidate.toVector.flatMap(_.payload.selectedPaths), step.checks,
            plan.input.candidate.map(c => WorkflowDevelopmentController.Candidate(c.head, c.tree)),
            plan.controller.stepReviewRequired)).map(_ => ())
        } else Consequence.unit
      _ <- if (plan.input.checkFailure.exists(_.stepTestReportRepair.nonEmpty)) for {
        _ <- U.beforeIssueC(d, core, plan.controller)
        _ <- GoalPhaseDependencySourceRevision.chainFreshnessC(core, Some(plan.dependencyChain),
          plan.candidate.toVector.flatMap(_.payload.dependency),
          plan.candidate.toVector.flatMap(_.payload.dependencySourceCapture))
      } yield ()
        else plan.candidate.map(candidate => _recovered_checks_c(plan.source, plan).flatMap(GoalPhaseNativeValidation.preconditionsC(
          plan.source, d, core, candidate, plan.controller, _, documentPolicy = plan.documentpolicy, recordingPaths = N.managementPaths(plan.findings),
          dependencyChain = Some(plan.dependencyChain),
          retainedReview = plan.validation.filter(_ => plan.input.kind == "ReviewStep")))).getOrElse(Consequence.unit)
      _ <- if (_is_review(plan.input)) GoalPhaseDependencySourceRevision.chainFreshnessC(core, Some(plan.dependencyChain),
        plan.input.review.toVector.flatMap(_.dependencyValidations).flatMap(_.dependency),
        plan.input.review.toVector.flatMap(_.dependencyValidations).flatMap(_.dependencySource))
        else Consequence.unit
      _ <- if (plan.input.kind == "ReviewStep") _admission_current_c(plan.controller, plan.candidate, plan.validation, core)
        else Consequence.unit
    } yield ()

    private def _capture_assigned_c(plan: Prepared, history: Vector[GoalPhaseProviderTakeover.Failure],
      core: ActionCall.Core, resolveCaller: Boolean = true): Consequence[Prepared] = {
      val context = _current_operating_context(core)
      for {
        work <- GoalPhaseOperatingProfiles.bindFreshC(plan.work,
          d.copy(dispatchPolicy = context.dispatchPolicy, logicalOrigin = context.logicalOrigin),
          plan.source.started.receipt.payload.value.operatingProfile,
          isolateContext = plan.input.kind == "TriageStep", failureHistory = history,
          optimizationProfile = plan.source.started.receipt.payload.value.optimizationProfile, codexCore = Some(core))
        captured <- NativeWorkflowOperationOutput.workInputC(work)
        prepared = plan.copy(work = work, input = captured)
        selected <- if (resolveCaller) _resolve_fresh_caller_c(prepared, core) else Consequence.success(prepared)
      } yield selected
    }

    private def _resolve_fresh_caller_c(plan: Prepared, core: ActionCall.Core): Consequence[Prepared] = {
      val selection = for {
        profile <- plan.input.operatingProfile
        scope <- profile.workScope
        fallback <- profile.dispatchDecision.filter(_.transport == "codex")
      } yield (profile, scope, fallback)
      selection.fold(Consequence.success(plan)) { (profile, scope, fallback) => for {
        decision <- WorkflowAiDispatch.resolveFreshCallerC(core, scope, fallback)
        order <- _work_order_c(plan)
        input = plan.input.copy(operatingProfile = Some(profile.copy(dispatchDecision = Some(decision))))
        work = order.copy(request = order.request.copy(input = order.request.input.map(_.copy(value = input))))
      } yield plan.copy(work = plan.work.copy(current = work), input = input) }
    }

    /** The issued review retains a reference to the validation receipts it was issued with. */
    private def _durable_work_c(plan: Prepared): Consequence[WorkflowInteraction[S.Request, Nothing]] =
      _work_order_c(plan).map { order =>
        val retained = if (plan.validation.exists(value => plan.input.checksReceipt.contains(_provider_validation_reference(value))))
          GoalPhaseNativeReview.validationReference(plan.input) else plan.input
        plan.work.copy(current = order.copy(request = order.request.copy(input = order.request.input.map(_.copy(value = retained)))))
      }

    /** Saved work matches in its retained form, or inline when it was issued before receipt references. */
    private def _issued_work_matches_c(plan: Prepared, saved: WorkflowInteraction[S.Request, Nothing]): Consequence[Boolean] =
      if (saved.equals(plan.work)) Consequence.success(true)
      else _durable_work_c(plan).map(saved.equals(_))

    private def _work_order_c(plan: Prepared): Consequence[WorkflowContinuation.WorkOrder[S.Request]] =
      plan.work.current match {
        case value: WorkflowContinuation.WorkOrder[S.Request] => Consequence.success(value)
        case _ => F.invalid("semantic work is not a WorkOrder")
      }

    private def _human_source_c(source: F.Session, cursor: Cursor): Consequence[H.Source] =
      if (cursor.developmentReconstruction.exists(saved => saved.payload.assessment.reasons.nonEmpty &&
          saved.payload.humanAnswer.isEmpty)) cursor.lastresult.map { case (input, result) =>
        Consequence.success(H.Source(source, input, cursor.controller, cursor.from, result, cursor.candidate,
          cursor.documents, developmentReconstruction = cursor.developmentReconstruction.map(_.payload)))
      }.getOrElse(F.invalid("development reconstruction Human has no genuine preceding semantic result"))
      else cursor.lastresult.map { case (input, result) => for {
        reason <- result.result.value.dependencyProposal.filter(_.scopeUpdate.nonEmpty) match {
          case None => Consequence.success(Option.empty[String])
          case Some(proposed) => I.assessAssignmentC(input, proposed, cursor.dependencyApprovals, cursor.dependencyDecisions).flatMap {
            case I.NeedsHuman(reason) => Consequence.success(Some(reason))
            case I.WithinBoundary(_) => F.invalid("same-boundary inventory requires its native continuation before Human")
          }
        }
        human <- if (cursor.controller.stage == O.Stage.Decision ||
            (cursor.controller.stage == O.Stage.InspectCandidate && cursor.sourceHistoryRecovery.nonEmpty)) Consequence.success(
          H.Source(source, if (cursor.sourceHistoryRecovery.nonEmpty) input else input.copy(issues = cursor.issues), cursor.controller, cursor.from,
            result, cursor.candidate, cursor.documents, cursor.sourceHistoryRecovery, reason,
            cursor.developmentReconstruction.filter(saved => saved.payload.assessment.reasons.nonEmpty &&
              saved.payload.humanAnswer.isEmpty).map(_.payload), cursor.completedCandidates, N.managementPaths(cursor.findings),
            cursor.validation, cursor.documentpolicy, Some(cursor.dependencyChain), cursor.reopenedPlanning,
            selectedRepairOffer = _selected_repair_offer(source, cursor, input, result)))
        else F.invalid("Human question has no actual Decision predecessor")
      } yield human }.getOrElse(F.invalid("Human question has no genuine preceding semantic result"))

    /** Reconstructed only from the already authenticated advisory history.
      * It is deliberately absent while another effect, owner or candidate is
      * unresolved.  No offer itself authorizes a repair. */
    private def _selected_repair_offer(source: F.Session, cursor: Cursor, input: S.Request,
        result: ContinuationResult[S.Result]): Option[H.SelectedRepairOffer] = {
      val state = cursor.controller
      for {
        origin <- cursor.advisoryOrigin
        control <- state.repairControl
        stop <- control.stop
        pending <- state.pendingRepair
        step <- state.plan.steps.lift(state.cursor)
        candidate <- state.candidate
        validation <- cursor.validation
        issues <- cursor.issues
        opportunity = GoalPhaseStrategicTaskDesign.AdvisoryOpportunity("GoalPhaseWorkflow",
          source.current.identity.value, origin.sequence, origin.trigger)
        saved <- cursor.advisoryAttempts.get(opportunity)
        attempt = saved.value
        proposal <- GoalPhaseStrategicTaskDesign.advisoryReplay(attempt).toOption.flatten
        binding = attempt.intent.binding
        active = issues.issues.filter(i => i.repository == state.plan.repository && i.step == step.identity &&
          GoalPhaseFixIssues.unresolved(i))
        if state.stage == O.Stage.Decision && state.decisionSource.contains(O.Stage.Review) &&
          !state.documentDecision && !state.policyRepairPending && state.repairs < state.effectiveRepairLimit &&
          state.generation < Long.MaxValue && cursor.from.suspension.isEmpty && cursor.nativeProgramRepair.isEmpty &&
          cursor.diagnosticTool.isEmpty && cursor.strategicAttempt.isEmpty && cursor.reservedAlternative.isEmpty &&
          input.kind == "ReviewStep" && input.stepIdentity.contains(step.identity) &&
          input.candidate.contains(candidate) && input.checksReceipt.contains(_provider_validation_reference(validation)) &&
          validation.payload.candidate == candidate && validation.payload.outcome.contains("passed") &&
          control.observations.forall(_.scope == origin.scope) && state.decision.contains(stop) &&
          attempt.intent.participant == source.participantIdentity && binding.opportunity == opportunity &&
          binding.planIdentity == state.plan.identity && binding.planRevision == state.plan.revision &&
          binding.candidate.head == candidate.head && binding.candidate.tree == candidate.tree &&
          binding.allowedPaths == step.ownedPaths && binding.mandatoryChecks == validation.payload.selected.map(_.identity) &&
          binding.evidenceReferences.contains(result.resultReference.identity) &&
          active.nonEmpty && active.map(_.identity).distinct.size == active.size &&
          active.map(_.identity) == binding.findings && active.map(_.summary).toSet == pending.findings.toSet &&
          active.forall(_.evidenceReference == result.resultReference.identity) &&
          proposal.progress.baseline == active.size.toLong && H.selectedDirective(attempt, pending).nonEmpty
      } yield H.SelectedRepairOffer(attempt, source.participantIdentity, step.identity, stop,
        result.resultReference.identity, result.resultReference.revision, state.generation,
        GoalPhaseRepairProgress.snapshot(state))
    }

    private def _human_port_c: Consequence[H.Port] =
      d.humanDecision.map(installation => Consequence.success(new H.Port(
        d, definition, installation, _locate_decision_c, _resume_decision_c, acknowledgement)))
        .getOrElse(F.invalid("ordered Human handling is not installed"))

    def bindHumanCompletionC(params: ComponentCreate): Consequence[spec.OperationDefinition] =
      _human_port_c.flatMap(_.bindCompletionC(params))

    private def _recording_source(source: F.Session, cursor: Cursor): N.Source =
      N.Source(source, cursor.from, cursor.controller, cursor.findings, cursor.issues)
    private def _recording_port: N.Port = new N.Port(d, definition, _locate_recording_c,
      (source, core) => F.sessionC(source.from.identity.value, d, definition, core).flatMap(_advance_session_c(_, core)), acknowledgement)
    def bindRecordingCompletionC(params: ComponentCreate): Consequence[spec.OperationDefinition] =
      _recording_port.bindCompletionC(params)
    private def _locate_recording_c(identity: String, selected: ContinuationIdentity,
      core: ActionCall.Core): Consequence[N.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, None, Some(selected), core)
      recording <- located match {
        case LocatedRecording(value, _) if N.identity(value) == selected => Consequence.success(value)
        case _ => F.invalid("submitted recording is unreachable through actual contiguous native history")
      }
    } yield recording

    private def _resume_decision_c(source: H.Source, state: O.State, from: InstanceRecord,
      answer: H.Answer, core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      F.sessionC(source.session.current.identity.value, d, definition, core).flatMap(_advance_session_c(_, core))

    private def _locate_decision_c(identity: String, selected: ContinuationIdentity,
      core: ActionCall.Core): Consequence[H.Source] = for {
      source <- F.retainedSessionC(identity, d, definition, core)
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, None, Some(selected), None, core, historyonly = true)
      decision <- located match {
        case Human(value, _, _) if H.identity(value) == selected => Consequence.success(value)
        case _ => F.invalid("submitted Human answer is unreachable through actual contiguous native history")
      }
    } yield decision

    private def _locate_assigned_c(source: F.Session, selected: ContinuationIdentity,
      core: ActionCall.Core): Consequence[Prepared] = for {
      initial <- _initial_cursor_c(source)
      located <- _walk_c(source, initial, Some(selected), None, None, core)
      prepared <- located match {
        case Work(value) if value.pending.suspension.exists(_.continuationIdentity.value == selected.value) => Consequence.success(value)
        case _ => F.invalid("submitted work is unreachable through actual contiguous native history")
      }
    } yield prepared

    private def _wait_cursor_c(cursor: Cursor, reason: String):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      F.waitC(cursor.from, "Ordered GoalPhase remains open", reason).map(value => value.copy(
        validation = cursor.validation.map(saved => NativeWorkflowOperationOutput.goalValidation(saved.payload)),
        repairProgress = Some(GoalPhaseRepairProgress.publicSnapshot(GoalPhaseRepairProgress.snapshot(cursor.controller))),
        findingRecording = NativeWorkflowOperationOutput.goalFindingRecording(cursor.findings)))

    private def _prepare_assigned_c(source: F.Session, input: S.Request, from: InstanceRecord,
      controller: O.State, candidate: Option[GoalPhaseNativeCandidate.Saved] = None,
      documentpolicy: Option[P.Policy] = None, findings: N.State = N.State(),
      dependencyapprovals: Vector[GoalPhaseDependencyValidation.Approval] = Vector.empty,
      dependencyadmission: Option[GoalPhaseDependencyValidation.Admission] = None,
      dependencychain: DependencyChain = _empty_dependency_chain,
      dependencysourcedirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
      consumptiondirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
      stepreviewreason: Option[String] = None,
      sourcehistoryfailedrepair: Option[T.Observed] = None,
      phasefixcheckdeferred: Boolean = false,
      admissionreusesummary: String = "",
      stepevidencenotice: String = ""): Consequence[Prepared] = for {
      _ <- GoalPhaseRepairProgress.validateOptionC(input.repairProgress)
      _ <- GoalPhaseAcceptanceBoundary.savedPlanC(input.selectedPlan)
      required <- S.requiredC(input.kind)
      independent = _is_review(input)
      _ <- if (independent) GoalPhaseNativeReview.checkedCandidate(input.candidate, input.checksReceipt)
        .fold(F.invalid, _ => Consequence.unit) else Consequence.unit
      requirement <- _requirement_c(input, required, independent)
      documents <- GoalPhaseDocumentSource.instructionsC(input.documents, input.stepIdentity)
      sources <- GoalPhaseNativeValidation.sourceInstructionsC(d, input.selectedPlan, input.stepIdentity, phasefixcheckdeferred,
        controller.stepFixCheckSuppression, controller.phaseFixCheckOmitted)
      sourcescope <- (if (consumptiondirection.nonEmpty) dependencysourcedirection.map(direction =>
        GoalPhaseDependencySourceRevision.scopeC(direction, dependencyapprovals, d, consumptiondirection))
        .getOrElse(Consequence.success(Option.empty[GoalPhaseDependencySourceRevision.ScopeSuccessor]))
        else Consequence.success(candidate.flatMap(_.payload.dependencySourceScope)))
      inventorybinding <- if (input.decisionContext.flatMap(_.inventoryContinuation).nonEmpty)
        I.bindingC(input, d.dependencyValidation,
          dependencyadmission.filter(admission => input.stepIdentity.contains(admission.binding.step)))
        else Consequence.success(dependencyadmission.map(_.binding).orElse(d.dependencyValidation))
      bundle = ContextBundle((if (input.kind == "TriageStep")
        "Assess only the selected immediate semantic uncertainty in a context separate from implementation. Use the actual candidate diff, passed check results, exact assessment triggers and applicable prior decisions. Return outcome clean, suspicious or decline with a concrete summary; findings are attributable suspected observations, never confirmed blockers. clean requires empty observations. suspicious requires nonempty observations and scope for detailed review. decline is a genuine semantic inability to judge; transport/tool failure is not a business result and leaves this work open. Never edit, execute commands, waive required checks or manufacture independent review. No Plan or dependency proposal, acceptance, fix/issue report or review observations are permitted. Runtime routes clean to formal Step admission and suspicious/decline to one detailed review."
        else if (independent) "Independently review the actual candidate and selected native check outcomes"
        else if (input.kind == "RepairStep" && input.checkFailure.exists(_.initialPhaseRepair.nonEmpty))
          "Repair the ordinary whole-Phase check failure in the initial pre-review chain using its current actual failed diagnostics and original native admission reference. Preserve the original Plan, base and every closed Step. No prior integrated Phase review exists. Runtime owns fresh candidate observation, selected checks, independent Phase review and Final; this is no replacement Step or Plan amendment."
        else if (input.kind == "RepairStep" && input.stepIdentity.isEmpty)
          "Repair only the assigned Release delta within original Plan ownership. Preserve closed Step commits, prior integrated review and applicable checks. Runtime owns fresh validation, independent scoped review and Final; this is no replacement Step or Plan amendment."
        else if (input.kind == "RepairStep" && input.checkFailure.nonEmpty)
          "Correct semantic source only within the selected Step to fix its selected failed checks using the retained actual typed diagnostics. Runtime owns commands, fresh candidate observation and revalidation before independent review."
        else if (input.kind == "RepairStep" && input.publicationFailure.nonEmpty)
          "Correct the primary source Compile failure within this selected Step using publicationFailure's actual compiler output. Tests were not executed. Preserve the captured dependency lineage and originally unselected dirty paths. Runtime owns a new candidate, scope evaluation, necessary publication, checks and independent review."
        else if (input.kind == "RepairStep" && sourcehistoryfailedrepair.nonEmpty)
          "Repair the selected source-history failure within this Step using the actual failed diagnostic. No prior independent review exists. Preserve the selected Plan, base, closed Steps and retained failed and UNKNOWN facts. Runtime requires a fresh candidate, selected native checks and independent review afterwards."
        else if (input.kind == "RepairStep") "Repair only the assigned Step findings from the retained independent review"
        else "Implement only the current Step of the complete selected ordered Phase plan") +
        _step_review_motivation(input.kind, stepreviewreason) +
        admissionreusesummary +
        stepevidencenotice +
        (if (input.kind == "ImplementStep" && input.repairDirective.exists(_.reason.startsWith("Human-requested reconciliation: ")))
          " This is explicit human-requested reconciliation of current scoped development changes, not an independent reviewer finding. Preserve the index and every completed old stage/history effect; old unresolved observations remain UNKNOWN and termination-unconfirmed. First assess whether the current changes require different adopted requirements: if so, return decision-needed with the existing complete bounded planRevision Proposal before implementation. Otherwise reconcile within the saved Plan, checks, ownership and limits. Never execute old intent or repeat old staging/history. Ordinary follow-on candidate staging belongs only to this newly issued generation after its semantic result."
          else "") +
        (if (input.kind == "TriageStep") documents + sources else GoalPhaseAcceptanceBoundary.instructions(input.selectedPlan) + GoalPhaseDevelopmentPermissions.instructions(input.selectedPlan) + documents + sources) +
        (if (input.kind == "RepairStep" && input.checkFailure.exists(failure =>
          input.candidate.exists(_.head != failure.validation.candidate.head)))
          " Repair the issued current candidate at its stated HEAD and index tree. The retained diagnostics refer to the original staging of the same Step changes. Preserve the intervening planning commits." else "") +
        (if (input.kind == "TriageStep") "" else dependencysourcedirection.filter(direction =>
            input.stepIdentity.contains(direction.target.step)).map { direction =>
          val binding = GoalPhaseDependencySourceRevision.bindingOf(direction, sourcescope)
          " Native source direction " + direction.directive.identity + "@" + direction.directive.revision +
            " selects dependency binding " + binding.identity + "@" + binding.revision + " at " + binding.root +
            " branch " + binding.branch + ", effective source HEAD " + binding.base.head + ", mode " +
            GoalPhaseDependencySourceRevision.modeOf(direction, sourcescope) + ", paths " + binding.paths.mkString(", ") +
            ". Preserve excluded paths " + GoalPhaseDependencySourceRevision.exclusionsOf(direction, sourcescope).mkString(", ") +
            ". This original direction remains immutable. Later actual native dependency approvals require an independently declared inventory and mode successor before fresh candidate effects; the new candidate and capture retain its exact approval coverage. " +
            "This is pending qualification, not a new approval or accepted Step. Existing native capture, fresh selected checks, independent review and closure remain required. " +
            (if (GoalPhaseDependencySourceRevision.qualificationOf(direction, sourcescope).target.committedBaseSuccession.nonEmpty)
              "The exact committed dependency base and complete selected modes, blobs and bytes must remain unchanged. " +
              "Baseline-only changed paths confer no edit or stage ownership. No source staging or empty source commit is required; " +
              "ordinary primary closure still requires new primary work, checks, independent review and a genuine primary commit. "
              else "") +
            "Do not select the historical source binding, forge dependencyAdmission or transfer old check results to these bytes. Omit dependencyValidation to retain this native direction."
        }.getOrElse(
          GoalPhaseDependencyValidation.instructions(inventorybinding,
            dependencyapprovals, input.stepIdentity, input.kind))) +
        (if (independent) GoalPhaseDependencyValidation.reviewInstructions(
          input.review.toVector.flatMap(_.dependencyValidations).flatMap(_.dependency)) else "") +
        (if (input.kind == "TriageStep") "" else
        " A dependencyProposal is an untrusted request, never direction: ImplementStep may report PLANNING or IMPLEMENTATION, RepairStep REPAIR, and independent Review REVIEW including discovered edits, only as decision-needed. Review never edits dependencies, adopts a Plan or approves itself." +
        " An ApproveDependencyScope, DevelopmentSubtree or AssignedChat context retains the original actual Human answer, rationale, requesting result and decisionReference. AdmitPhaseDependencyPolicy retains the actual Phase-policy admission. A selected deliveryRoute binds the existing managed owner and still requires ordinary destination Start authority. An explicit authorizationBoundary fixes Component, purpose, Usage Contract, acceptance, dependentWork, permittedOperations and literal restrictions. Supply the current file inventory in paths; exactPaths is an explicit authorization limit. A necessary implementation or repair inventory change uses scopeUpdate with the retained decisionReference and rationale; runtime admits unchanged boundaries through a distinct native inventory receipt. inventoryContinuation supplies the current proposal and receipt while the original decision remains unchanged. Legacy approvals without an explicit boundary require ordinary attributable boundary adoption; never infer or silently upgrade them. Current concrete host registration, exact paths, checks and effect authorities still apply. RejectDependencyScope remains rejection; Review is read-only and cannot claim inventory continuation.") +
        (if (input.decisionContext.exists(DependencyDevelopmentDelivery.plannedWorktreeApproval(input, _)))
          " This local worktree was selected in the admitted Phase Plan. For managed DelegateTask Start, cite the issued WorkOrder and its admission. Use decisionReference.identity with colons replaced by hyphens for requestIdentity, selectionId and idempotencyKey. Use the consumer Component identity for requesterIdentity and returnDestination. Use the original requestingResult.dependencyProposal.reason as objective, with the approved conditions, in-scope paths, independent review and selected local publication. Start derives authority from the Phase admission."
          else "") +
        (if (input.kind == "ReviewStep") " " + GoalPhaseApiReview.stepReviewPurpose(input.review.exists(_.priorReviews.nonEmpty)) + GoalPhaseReviewFollowup.instructions + " Report design or requirement gaps as findings for later repair; ReviewStep never proposes or adopts Plan revisions. Optional completionConditions may appear only on an original repair verdict after every semantic judgment is settled and its only remaining ordered findings are extra terminal LF corrections, exactly one finding per explicit current Step owned path. Use kind terminal-lf with 1..16 distinct relative paths in finding order. Omit this option whenever any semantic question remains; supplying it is never required. Review stays read-only. Runtime must observe the actual repair delta and fresh complete selected Compile and Test receipts before ordinary Closing admission; this original repair report never becomes a new PASS."
          else if (input.kind == "ReviewPhase") " " + GoalPhaseApiReview.phaseReviewPurpose + " An actual integrated blocker may request decision-needed with a genuine nonempty finding and one raw complete planRevision Proposal appending exactly one corrective Step. Preserve every old Step exactly, the Plan identity/Phase/repository/repair limit/Phase checks/review classification and raw/effective acceptance; use a fresh revision, depend on all old Step identities exactly, and keep nonempty owned paths within original owned-path scopes and nonempty checks within the predeclared host policy. The old Plan must have fewer than 64 Steps. Alternatively, a genuine decision-needed review with nonempty findings and an actual unsatisfied or not-evaluated adopted Phase condition may optionally propose a raw complete planRevision with the same Step count whose only business delta is changing those Phase conditions from required true to false. Use a fresh revision and preserve identical Usage, descriptions, every Step, scopes, checks, policies and default selection. Never fabricate satisfaction or verification. Actual independent Human adoption is required, followed by fresh independent Phase review with the original candidate and check receipts. No dependencyProposal may accompany either alternative. Document-backed Phase amendment is unsupported. Review remains read-only: never edit or adopt; actual Human adoption and existing execution, validation, review and closure authority remain required."
          else if (input.kind == "TriageStep") ""
          else " If concrete necessary files are missing from the current Step inventory, return decision-needed with an actual raw complete bounded planRevision Proposal appending only those literal ownedPaths and a causal reason. Preserve every purpose, Usage, acceptance condition, Step identity, dependency, check, operation and policy. Runtime evaluates that exact same-Component inventory automatically under the retained original purpose, without a fresh per-file Human grant. Genuine requirement, acceptance, ownership, operation or lifecycle concerns remain decision-needed for Human direction. Never adopt a Plan yourself; actual file and effect capabilities remain required.") +
        (if (Set("ImplementStep", "RepairStep")(input.kind) && input.stepIdentity.nonEmpty)
          " A delegated provider that cannot perform this Step may return declined with a concrete summary and empty findings before editing. Use blocked with a concrete summary and empty findings when authority, resources or another prerequisite prevent progress. Transport uncertainty is not a semantic return."
          else "") +
        (if (independent && input.review.exists(_.priorReviews.nonEmpty))
          " For affected re-review, use the actual prior reports and findings, current combined diff and check outcomes, and adopted requirements. Reuse unrelated still-applicable judgment and assess outstanding integration findings and regressions. Do not require a reviewer for each edit, skip approval, or automatically rerun all Step semantics."
          else ""),
        Vector(ContextReference(input.selectedPlan.identity, input.selectedPlan.revision)), Vector.empty,
        ContextSnapshot(from.definition.workflowRevision.value, evidenceRevision = Some(input.sourceRevision)))
      continuation = Continuation(StateMachineRunIdentity(from.identity.value), _assigned_id(source, input),
        StateMachineRevision(from.revision.next.value.toString), required, bundle)
      entry = HistoryEntry(HistorySequence(from.history.size.toLong + 1), from.revision.next, Lifecycle.Active,
        from.currentProgression, from.correlation, CausationReference(
          (if (input.kind == "ImplementStep") "ordered-implementation-issued:"
            else if (input.kind == "RepairStep") "ordered-repair-issued:"
            else if (input.kind == "TriageStep") "ordered-triage-issued:" else "ordered-review-issued:") + from.identity.value),
        from.derivedCompositeOccurrence, from.committedPredecessor,
        Some(SuspensionBoundary(NativeIdentity(continuation.continuationId.value), from.revision.next,
          ContextSnapshotReference(bundle.snapshot.workflowRevision), CompletionReference(required.metadata.completionContract.identity),
          EvidenceReference(required.metadata.evidenceContract.identity), from.correlation)))
      intent = WorkflowInstanceAtomicTransitionV1.SuspensionIntent(WorkflowInstanceAtomicTransitionV1.schemaVersion,
        d.configuration, from, from.revision, entry,
        ContinuationRuntimePersistence.Record(continuation, ContinuationRuntimePersistence.Status.Available))
      pending <- from.appendC(from.revision, entry)
      handle <- WorkflowHandle.fromRecordC(SmWorkflowComponent.componentId, from)
      work = WorkflowInteraction[S.Request, Nothing](handle, WorkflowContinuation.WorkOrder(
        ContinuationRequest(continuation.runId, continuation.continuationId, continuation.expectedRevision,
          required.identity, required.operation, Some(TypedValue(S.inputCodec.typeIdentity, input)), required.resultType,
          bundle, required.metadata.completionContract, required.metadata.evidenceContract, F.completionOperation),
        requirement, MinimalPresentation(if (input.kind == "ReviewPhase") "Independent whole-Phase review"
            else if (independent) "Independent selected Step review"
            else if (input.kind == "TriageStep") "Assess selected Step semantic uncertainty"
            else if (input.kind == "RepairStep" && input.stepIdentity.isEmpty) "Repair selected Release delta"
            else if (input.kind == "RepairStep") "Repair selected Phase Step" else "Implement selected Phase Step",
          "Return only the assigned semantic result. Workflow owns commands, validation, Step and Phase closure.")))
    } yield Prepared(source, input, Some(intent), pending, work, controller, candidate, documentpolicy, findings,
      dependencyapprovals, dependencyadmission, d.dependencyValidation, dependencychain, dependencysourcedirection,
      reviewContext = input.review, stepReviewReason = stepreviewreason, consumptionDirection = consumptiondirection,
      sourcehistoryfailedrepair = sourcehistoryfailedrepair,
      projectedpaths = if (_projection_mode) Some(d.candidatePaths) else None)

    private def _requirement_c(input: S.Request, required: StateMachineRequiredOperation,
      independent: Boolean): Consequence[ExecutionRequirement] = {
      val base = ExecutionRequirement(Vector(CapabilityRequirement(required.identity.capability)),
        RiskLevel("SOURCE_IMPLEMENTATION"), ReasoningLevel.Standard, independent)
      // The retained Plan owns semantic classification. Concrete mapping still
      // belongs only to fresh issuance after the absent issued-row lookup.
      GoalPhaseWorkClassification.requirementC(input.kind, input.stepIdentity, input.selectedPlan, base)
    }

    private[GoalPhaseNativeWorkContinuation] def operationC(core: Option[ActionCall.Core], native: WorkflowManagedCompletion[S.Result],
      result: Option[ContinuationResult[NativeWorkflowResultInput.Value]] = None,
      nativeReview: Boolean = false, programResult: Option[ContinuationResult[S.Result]] = None,
      claudeReview: Boolean = false): Consequence[spec.OperationDefinition] = {
      val provided = S.providedDefinition
      val service: String = F.completionOperation.service
      val name: String = F.completionOperation.operation
      val op = provided.providedOperations.find(operation => service.equals(operation.service) && name.equals(operation.name))
      if (op.isEmpty) return F.invalid("ordered completion is absent from generated ABI")
      val instances = CallScopedWorkflowInstances.managed(d.configuration, definition, d.instances, d.continuations)
      val issued = new IssuedWorkOrderPersistence[S.Request] {
        def putIfAbsentC(work: WorkflowInteraction[S.Request, Nothing]) = F.invalid("result submission cannot issue work")
        def loadC(id: ContinuationIdentity) = core match {
          case None => F.invalid("issue lookup requires its current completion call")
          case Some(call) => F.bindC(d, definition, call).flatMap(_.bindIssuedC(F.completionOperation, S.inputCodec))
            .flatMap(_.loadC(id)(using call.executionContext))
        }
      }
      var admittedTriage = Option.empty[S.Request]
      var admittedMetricsWork = Option.empty[(S.Request, String)]
      var admittedopportunity = Option.empty[GoalPhaseRepairExecutionLog.Opportunity]
      var admittedNativeReview = Option.empty[NativeReviewAttempt.Binding]
      val codec = new WorkflowCompletionServiceOperation.Codec[S.Result] {
        val resultTypeIdentity = S.resultCodec.typeIdentity
        def decodeC(request: ProtocolRequest) = for {
          submitted <- programResult.map(Consequence.success).orElse(result.map(NativeWorkflowResultInput.typedC(_, S.resultCodec)))
            .getOrElse(F.invalid("ordered completion has no resolved semantic result"))
          call <- core.map(Consequence.success).getOrElse(F.invalid("completion requires its actual owning call"))
          source <- F.retainedSessionC(submitted.handle.instanceIdentity.value, d, definition, call)
          draft <- _locate_assigned_c(source, submitted.continuationId, call)
          plan <- _admit_suspended_review_c(draft, nativeReview, call)
          _ <- _historical_freshness_c(plan, call)
          _ <- _caller_route_binding_c(plan, submitted)
          _ <- _correction_c(plan, submitted, call)
          _ <- plan.nativeProgramRepair.filter(_grouped_caller_context(_).nonEmpty).fold(Consequence.unit) { progress =>
            if (submitted.result.value.outcome == "completed") ProgramRepair.workC(progress.material)
              .flatMap(NativeWorkflowOperationOutput.workInputC).flatMap(ProgramRepair.groupedCallerResultC(d, call, progress, _))
            else ProgramRepair.currentC(d, call, progress.material, Vector.empty)
          }
          _ <- if (claudeReview) _retained_claude_result_c(plan, submitted, call)
            else _claude_external_admission_c(plan, call)
          _ <- if (nativeReview || !GoalPhaseSuspendedReviewRoute.ownsReference(submitted.resultReference))
            Consequence.unit else F.invalid("The suspended review receipt is reserved for its runtime execution")
          _ <- if (programResult.nonEmpty) _admit_program_repair_c(plan, submitted, call)
            else if (_owned_program_repair(plan).nonEmpty || programRepairSelected(plan.work)) F.invalid("Provider-owned repair cannot be submitted by an external caller")
            else if (claudeReview) Consequence.unit
            else if (nativeReview && _owned_native_review(plan).isEmpty) F.invalid("Native review has no retained provider owner")
            else if (nativeReview) _retained_native_result_c(plan, submitted, call)
            else if (_owned_native_review(plan).nonEmpty) F.invalid("Provider-owned review cannot be submitted by an external caller")
            else GoalPhaseOperatingProfiles.admitExecutionC(plan.input.operatingProfile, submitted.evidence)
          _ <- if (plan.input.providerDecline.forall(prior => submitted.evidence.execution.exists(o =>
              !java.util.Objects.equals(o.executorContextIdentity, prior.executor)) && !submitted.evidence.references.exists(r =>
              java.util.Objects.equals(r.identity, prior.resultIdentity) && java.util.Objects.equals(r.revision, prior.resultRevision))))
            Consequence.unit else F.invalid("Declined provider cannot complete the replacement assignment")
          admission <- _dependency_admission_c(plan, submitted.result.value)
          _ <- if (submitted.result.value.outcome == "completed") admission.fold(Consequence.unit) { selected =>
            GoalPhaseNativeValidation.selectedChecksC(d, plan.input.selectedPlan, plan.input.stepIdentity)
              .flatMap(GoalPhaseNativeDependencyValidation.bindingChecksC(_, selected.binding))
          } else Consequence.unit
          _ <- if (submitted.result.value.outcome == "completed" && plan.dependencySourceDirection.exists(direction =>
              plan.input.stepIdentity.contains(direction.target.step))) for {
            direction <- plan.dependencySourceDirection.map(Consequence.success).getOrElse(F.invalid("missing source direction"))
            scope <- GoalPhaseDependencySourceRevision.scopeC(direction, plan.dependencyApprovals, d, plan.consumptionDirection)
            primary <- GoalPhaseNativeValidation.selectedChecksC(d, plan.input.selectedPlan, plan.input.stepIdentity)
            _ <- GoalPhaseNativeDependencyValidation.bindingChecksC(primary, GoalPhaseDependencySourceRevision.bindingOf(direction, scope))
          } yield () else Consequence.unit
          mode <- NativeWorkflowIssuedWorkContext.goalModeC(plan.input.kind)
          context <- NativeWorkflowIssuedWorkContext.fromIssuedC(plan.work, mode, S.inputCodec)
          _ <- IncrementalSbtDiagnosisRepair.admitInformationC(d, call, context, plan.input, submitted.result.value.diagnosticRepair)
        } yield {
          admittedMetricsWork = Some(plan.input -> source.participantIdentity)
          admittedNativeReview = Option.when(nativeReview)(_owned_native_review(plan)).flatten
            .map(NativeReviewAttempt.admittedResultBinding)
          admittedopportunity = Option.when(GoalPhaseRepairExecutionLog.isPhaseCodexCaller(plan.work))(
            _caller_opportunity(plan, submitted.continuationId.value))
          submitted.copy(result = TypedValue(S.resultCodec.typeIdentity,
            submitted.result.value.copy(dependencyAdmission = admission)))
        }
        def encodeC(resume: ContinuationRuntime.Resume) = F.invalid("result acknowledgement requires native committed completion")
        override def encodeAfterCommitC(resume: ContinuationRuntime.Resume, submitted: ContinuationResult[S.Result],
          completed: Option[InstanceRecord]): Consequence[OperationResponse] =
          completed.map { record => for {
            journal <- (admittedTriage, core) match {
              case (Some(request), Some(call)) => DevelopmentJournalAssessment.recordTriageC(d, call, request,
                submitted.result.value, submitted.resultReference)
              case _ => Consequence.success(None)
            }
            _ = for {
              call <- core
              opportunity <- admittedopportunity
              route <- submitted.result.value.callerRouteObservation
              if route.owner == "dispatch" && route.route == "codex" && route.disposition == "selected"
              execution <- submitted.evidence.execution
            } GoalPhaseRepairExecutionLog.callerResultAdmitted(call, opportunity, submitted.continuationId.value,
              submitted.result.value.outcome, submitted.resultReference.identity,
              admittedMetricsWork.flatMap(_._1.operatingProfile).flatMap(_.dispatchDecision),
              route.codexLaunch, Some(execution.executorContextIdentity))
            _ = for {
              call <- core
              binding <- admittedNativeReview
              if java.util.Objects.equals(binding.continuation, submitted.continuationId.value)
            } {
              val opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, binding.session, binding.step.getOrElse(binding.phase),
                binding.candidate.tree, binding.continuation, binding.kind)
              GoalPhaseRepairExecutionLog.providerResultAdmitted(call, opportunity, binding.continuation,
                binding.attempt, submitted.result.value.outcome, record.identity.value + "@" + record.revision.value)
            }
            accepted = NativeWorkflowOperationOutput.accepted(submitted, record, journal)
            projected = accepted match {
              case value: org.simplemodeling.textus.smworkflow.value.GoalPhaseWorkSubmissionResult =>
                value.copy(invocationMetrics = admittedMetricsWork.map { case (work, participant) =>
                  val original = ContextReference(submitted.continuationId.value, submitted.expectedRevision.value)
                  val effects = core.toVector.flatMap(call => ManagedDevelopmentBoundedWork.retainedMetricEffects(
                    d, work, original, participant, submitted.evidence.references, call))
                  Metrics.invocationWork(record.identity.value, "submit", submitted.continuationId.value,
                    work.kind, work.stepIdentity, Some(work.selectedPlan.repository), Some(submitted.result.value.outcome),
                    submitted.result.value.callerRouteObservation, effects)
                })
              case other => other
            }
          } yield NativeWorkflowOperationOutput.response(projected) }
            .getOrElse(_uncertain("ordered result has no native committed state"))
      }
      val closing = new WorkflowCompletionServiceOperation.ClosingProgram[S.Result] {
        def selectC(submitted: ContinuationResult[S.Result], current: InstanceRecord) = core match {
          case None => F.invalid("ordered closing requires the current owning call")
          case Some(call) => for {
            actual <- issued.loadC(submitted.continuationId).flatMap {
              case Some(value) => Consequence.success(value)
              case None => F.invalid("result has no actual assigned work")
            }
            source <- F.sessionC(actual.handle.instanceIdentity.value, d, definition, call)
            permitted <- AssignedDevelopmentChatQueue.permitPhaseC(ProviderPhaseDelivery.Storage(d.configuration, d.instances, d.continuations), source, call, requireActive = true)
            _ <- if (permitted) Consequence.unit else F.invalid("Assigned development chat has no active provider Phase execution permit")
            draft <- _locate_assigned_c(source, submitted.continuationId, call)
            plan <- _admit_suspended_review_c(draft, nativeReview, call)
            _ <- if (claudeReview) _retained_claude_result_c(plan, submitted, call)
              else _claude_external_admission_c(plan, call)
            _ <- if (programResult.nonEmpty) _admit_program_repair_c(plan, submitted, call)
              else if (_owned_program_repair(plan).nonEmpty || programRepairSelected(plan.work)) F.invalid("Provider-owned repair has no native completion")
              else Consequence.unit
            _ <- _historical_freshness_c(plan, call)
            // A negative review authenticates findings about its original issued
            // candidate/checks; it does not accept the current HEAD or index.
            // Positive acceptance and all other completions retain live checks.
            negative = submitted.result.value.outcome match {
              case "repair" | "decision-needed" => true
              case _ => false
            }
            _ <- if (_is_review(plan.input) && !nativeReview && negative) Consequence.unit
              else for {
                _ <- plan.candidate.map(candidate => _recovered_checks_c(source, plan).flatMap(GoalPhaseNativeValidation.preconditionsC(
                  source, d, call, candidate, plan.controller, _, documentPolicy = plan.documentpolicy, recordingPaths = N.managementPaths(plan.findings),
                  dependencyChain = Some(plan.dependencyChain),
                  retainedReview = plan.validation.filter(_ => plan.input.kind == "ReviewStep")))).getOrElse(Consequence.unit)
                _ <- if (plan.input.kind == "ReviewStep") _admission_current_c(plan.controller, plan.candidate, plan.validation, call)
                  else Consequence.unit
              } yield ()
            _ <- if (plan.input.kind == "RepairStep") GoalPhaseNativeCandidate.ownershipC(source, d, call, plan.controller)
              else Consequence.unit
            _ <- if (submitted.result.value.outcome == "declined") for {
              _ <- GoalPhaseProviderTakeover.declineC(plan.input, submitted)
              _ <- _unchanged_decline_candidate_c(plan, call)
            } yield () else Consequence.unit
            _ <- if (!_is_review(plan.input) || GoalPhaseQualification.satisfied(d, plan.controller, plan.validation, call))
              Consequence.unit else F.invalid("Issued review predates required qualification; its checks cannot be rebound to a new suffix")
            _ <- if (nativeReview || claudeReview) for {
              _ <- if (claudeReview) _retained_claude_result_c(plan, submitted, call)
                else _retained_native_result_c(plan, submitted, call)
              _ <- ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call, plan.input, submitted)
            } yield ()
              else if (_is_review(plan.input)) GoalPhaseNativeReview.requireInstallationC(d.reviewInstallation)
                .flatMap(_.evidence.admitC(call, plan.input, submitted))
              else Consequence.unit
            _ <- if (_is_review(plan.input)) GoalPhaseDependencySourceRevision.chainFreshnessC(call, Some(plan.dependencyChain),
              plan.input.review.toVector.flatMap(_.dependencyValidations).flatMap(_.dependency),
              plan.input.review.toVector.flatMap(_.dependencyValidations).flatMap(_.dependencySource))
              else Consequence.unit
            _ <- GoalPhaseNativeReview.retainPriorC(Vector.empty, _semantic_admission_request(plan), submitted,
              plan.sourcehistoryfailedrepair.map(_ -> plan.controller))
            transition <- _completed_transition_c(plan, submitted)
            next <- _completed_c(plan, submitted, transition.state)
            ownership <- _stage_external_review_c(draft, nativeReview, call)
            _ = if (plan.input.kind == "TriageStep") admittedTriage = Some(plan.input)
          } yield {
            val program = ownership.map[ActionExecution](_ =>
              ActionExecution.Completed(StateMachineOperationResult(closingType, submitted.resultReference)))
            WorkflowCompletionServiceOperation.SelectedClosing(program, Some(next))
          }
        }
      }
      val actualInstances = core.fold[WorkflowInstancePersistence](instances)(CallScopedWorkflowInstances.forCall(instances, _))
      op.map(operation => WorkflowCompletionServiceOperation.bindC(provided, operation,
        SmWorkflowComponent.GoalPhaseServiceService.SubmitGoalPhaseWorkResultOperation.specification.request,
        SmWorkflowComponent.GoalPhaseServiceService.SubmitGoalPhaseWorkResultOperation.specification.response,
        codec, ContinuationRuntime.empty, issued, actualInstances, d.configuration,
        () => throw new IllegalStateException("Ordered completion requires canonical managed UoW"), Some(closing), Some(native),
        descriptiveAttributes = SmWorkflowComponent.GoalPhaseServiceService.SubmitGoalPhaseWorkResultOperation.specification.content.descriptiveAttributes))
        .getOrElse(F.invalid("ordered completion is absent from generated ABI"))
    }
  }

  def bindC(d: F.Declaration, definition: DefinitionBinding,
    acknowledgement: String => Consequence[Unit] = _ => Consequence.unit): Consequence[Port] = F.validateC(d).flatMap(_ =>
    if (definition == null || acknowledgement == null) F.invalid("ordered definition or acknowledgement is missing")
    else Consequence.success(new Port(d, definition, acknowledgement)))
  def bindCompletionC(params: ComponentCreate, d: F.Declaration, definition: DefinitionBinding): Consequence[spec.OperationDefinition] = for {
    port <- bindC(d, definition)
    storage <- WorkflowComponentStorage.bindC(params, SmWorkflowComponent.componentId, d.configuration,
      Vector(definition), d.instances, d.continuations)
    native <- _native_c(storage)
    declared <- port.operationC(None, native)
  } yield CallScopedOperationBinding.wrapResult(declared, (core, result) => F.bindC(d, definition, core)
    .flatMap(_native_c).flatMap(n => port.operationC(Some(core), n, Some(result))))

  private def _owned_native_review(plan: Prepared): Option[NativeReviewAttempt.Retained] =
    plan.nativeReview.filter(value => NativeReviewAttempt.route(value.value) == NativeReviewAttempt.Route.Native)

  def programRepairSelected(work: WorkflowInteraction[S.Request, Nothing]): Boolean = work.current match {
    case order: WorkflowContinuation.WorkOrder[S.Request] => order.presentation.reason.contains(ProgramRepair.privateReason)
    case _ => false
  }

  private def _clear_program_repair_reason(work: WorkflowInteraction[S.Request, Nothing]): WorkflowInteraction[S.Request, Nothing] =
    work.current match {
      case order: WorkflowContinuation.WorkOrder[S.Request] =>
        work.copy(current = order.copy(presentation = order.presentation.copy(reason = None)))
      case _ => work
    }

  private def _owned_program_repair(plan: Prepared): Option[ProgramRepair.Progress] =
    plan.nativeProgramRepair.filter(_.complete)

  /** A corrected submission replaces a refused one that never changed the Session. */
  private def _correction_c(plan: Prepared, submitted: ContinuationResult[S.Result],
    core: ActionCall.Core): Consequence[Unit] = {
    val references = submitted.evidence.references.filter(_.identity.startsWith(NativeSemanticResultProjection.rejectedPrefix))
    if (references.isEmpty) Consequence.unit
    else for {
      resource <- _native_review_resource_c(plan, core)
      _ <- NativeSemanticResultProjection.correctionC(resource, references, submitted.result.value, value =>
        NativeWorkflowResourceInput.referenceC(value).flatMap(WorkflowArtifactBudget.readTextC(core, _)))
    } yield ()
  }

  private def _native_review_resource_c(plan: Prepared, core: ActionCall.Core): Consequence[String] = for {
    mode <- NativeWorkflowIssuedWorkContext.goalModeC(plan.input.kind)
    context <- NativeWorkflowIssuedWorkContext.fromIssuedC(plan.work, mode, S.inputCodec)
    reference <- WorkflowRetainedWork.referenceC(context, core)
  } yield WorkflowRetainedWork.resource(reference)

  private def _caller_route_binding_c(plan: Prepared, submitted: ContinuationResult[S.Result]): Consequence[Unit] =
    submitted.result.value.callerRouteObservation match {
      case None => Consequence.unit
      case Some(route) =>
        val origin = submitted.evidence.execution.map(_.originContextIdentity)
        val revision = scala.util.Try(submitted.expectedRevision.value.toLong).toOption
        val bounded = GoalPhaseRetainedObservations.Retained(GoalPhaseRetainedObservations.schema,
          submitted.runId.value, route.source, Vector.empty, Vector.empty, Vector.empty, Some(Vector(route)))
        if (GoalPhaseRetainedObservations.valid(bounded) && route.phaseSession == submitted.runId.value &&
            route.continuation == submitted.continuationId.value && revision.contains(route.revision) &&
            route.role == plan.input.kind && route.stepIdentity == plan.input.stepIdentity &&
            origin.contains(route.source)) Consequence.unit
        else F.invalid("caller route observation crosses its issued Session, continuation, revision, work or caller")
    }

  private final case class CompletionTransition(state: O.State, issues: Option[GoalPhaseFixIssues.State],
    findings: N.State)

  private def _completed_transition_c(plan: Prepared, submitted: ContinuationResult[S.Result]): Consequence[CompletionTransition] = for {
    _ <- _caller_route_binding_c(plan, submitted)
    _ <- GoalPhaseReviewFollowup.admitC(plan.input.kind, submitted.result.value)
    _ <- GoalPhaseWorkClassification.admitAssessmentC(plan.input, submitted.result.value.contextAssessment)
    _ <- IncrementalSbtDiagnosisRepair.admitC(plan.input, submitted.result.value)
    dependency <- _dependency_admission_c(plan, submitted.result.value, retained = true)
    _ <- if (dependency == submitted.result.value.dependencyAdmission) Consequence.unit
      else F.invalid("retained completion changed its adopted dependency validation obligation")
    issues <- GoalPhaseFixIssues.completedAccumulatedC(plan.input, submitted.result.value,
      submitted.resultReference.identity, plan.adoptedDeferral)
    findings <- N.accumulateC(plan.findings, plan.input, submitted)
    next <- if (plan.input.kind == "TriageStep")
      GoalPhaseStepTriage.completedC(plan.input, submitted.result.value, submitted.resultReference, plan.controller)
    else if (_is_review(plan.input))
      GoalPhaseNativeReview.completedRequestC(plan.input, submitted.result.value, submitted.resultReference.identity,
        plan.controller, plan.reviewContext, plan.usedReviewFollowups, issues)
    else if (Set("declined", "blocked")(submitted.result.value.outcome)) for {
      _ <- S.admitProviderStopC(plan.input, submitted.result.value)
      state <- if (submitted.result.value.outcome == "blocked")
        plan.controller.acceptC(O.NativeFailure(submitted.result.value.summary))
      else GoalPhaseProviderTakeover.declineC(plan.input, submitted).flatMap {
        case Some(_) => Consequence.success(plan.controller)
        case None => plan.controller.acceptC(O.NativeFailure("Admitted provider chain exhausted: " + submitted.result.value.summary))
      }
    } yield state
    else for {
      exempt <- GoalPhaseFixAssessment.ordinaryCountExemptC(_semantic_admission_request(plan), submitted.result.value,
        plan.sourcehistoryfailedrepair.map(_ -> plan.controller))
      stage <- if (submitted.result.value.outcome == "completed") plan.controller.next match {
        case value: O.Semantic if value.key.kind.toString == plan.input.kind &&
            value.key.plan == plan.input.selectedPlan.identity && value.key.revision == plan.input.selectedPlan.revision &&
            value.key.phase == plan.input.selectedPlan.phase && value.key.repository == plan.input.selectedPlan.repository &&
            value.key.step == plan.input.stepIdentity && value.key.generation == plan.input.generation =>
          plan.controller.acceptC(O.SemanticCompleted(value.key, submitted.result.value.summary, exempt))
        case _ => F.invalid("work has no controller-assigned semantic frontier")
      } else plan.controller.acceptC(O.NativeFailure(submitted.result.value.summary))
    } yield stage
  } yield CompletionTransition(next, issues, findings)

  // The issued snapshot pins the workspace. The repaired candidate is still
  // unobserved until the native InspectCandidate stage after semantic admission.
  private def _semantic_admission_request(plan: Prepared): S.Request =
    if (plan.repairPlanning.exists { case (proof, _) => plan.input.candidate.contains(proof.candidate) })
      plan.input.copy(candidate = None)
    else plan.input

  /** Public input has references only. Only this native owner enriches the saved
    * semantic completion with the actual admitted binding and Human history.
    */
  private def _dependency_admission_c(plan: Prepared, result: S.Result, retained: Boolean = false):
    Consequence[Option[GoalPhaseDependencyValidation.Admission]] = {
    val standing = plan.dependencyAdmission.filter(a => plan.input.stepIdentity.contains(a.binding.step))
    if (!retained && result.dependencyAdmission.nonEmpty)
      F.invalid("public completion cannot supply an admitted dependency snapshot")
    else if (_is_review(plan.input) || plan.input.kind == "TriageStep") {
      if (result.dependencyValidation.isEmpty && result.dependencyAdmission.isEmpty) Consequence.success(None)
      else F.invalid("independent review or triage cannot select or adopt dependency validation")
    } else if (plan.dependencySourceDirection.exists(d => plan.input.stepIdentity.contains(d.target.step))) {
      val direction = plan.dependencySourceDirection.get
      val reference = ContextReference(direction.target.binding.identity, direction.target.binding.revision.toString)
      val approvals = (direction.target.predecessor.approvals ++ direction.target.ancestors.flatMap(_.capture.admission.approvals))
        .map(a => GoalPhaseDependencyValidation.ApprovalReference(ContextReference(a.proposal.identity, a.proposal.revision), a.decision)).distinct
      if (result.dependencyAdmission.isEmpty && result.dependencyValidation.forall(s =>
          s.binding == reference && s.approvals.toSet == approvals.toSet && s.approvals.size == approvals.size))
        Consequence.success(None)
      else F.invalid("revised source completion may select only its native adopted binding reference")
    } else result.dependencyValidation match {
      case None if plan.input.decisionContext.flatMap(_.inventoryContinuation).nonEmpty && result.outcome == "completed" &&
          (plan.dependencyBinding.nonEmpty || !plan.input.decisionContext.exists(_.deliveryRoute.nonEmpty)) =>
        F.invalid("current inventory completion requires its exact registered dependency validation selection")
      case None => if (retained && result.dependencyAdmission != standing)
        F.invalid("completion omitted or replaced its standing dependency validation")
        else Consequence.success(standing)
      case Some(selection) => for {
        currentbinding <- I.bindingC(plan.input, plan.dependencyBinding, standing)
        binding <- (if (retained) result.dependencyAdmission.map(_.binding)
          else currentbinding).map(Consequence.success)
          .getOrElse(F.invalid("dependency validation has no explicitly selected host binding"))
        plain <- GoalPhaseDependencyValidation.admitC(selection, binding, plan.dependencyApprovals, plan.input)
        anchor <- plan.dependencyChain.anchorC(binding)
        _ <- if (anchor.forall(p => p.sessionId == plan.input.instanceIdentity &&
            p.plan == ContextReference(plan.input.selectedPlan.identity, plan.input.selectedPlan.revision) &&
            BigInt(p.closureRevision) <= BigInt(plan.input.sourceRevision))) Consequence.unit
          else F.invalid("dependency prefix crosses the current Session, Plan or semantic source")
        legacy = (if (retained) result.dependencyAdmission else standing).filter(a => a.acceptedPrefix.isEmpty &&
          a == plain && plan.dependencyChain._legacy.exists(e => e.admission == a &&
            e.session == plan.input.instanceIdentity &&
            e.plan == ContextReference(plan.input.selectedPlan.identity, plan.input.selectedPlan.revision) &&
            plan.input.stepIdentity.contains(e.step) && e.primaryBase == plan.input.originalBase))
        admitted = legacy.getOrElse(plain.copy(acceptedPrefix = anchor))
        _ <- plan.dependencyChain.resolveC(admitted)
        inventory <- if (plan.input.decisionContext.flatMap(_.inventoryContinuation).nonEmpty)
          I.bindingC(plan.input, Some(admitted.binding), standing).map(_.contains(admitted.binding))
          else Consequence.success(false)
        _ <- if ((standing.forall(_ == admitted) || inventory) && (!retained || result.dependencyAdmission.contains(admitted))) Consequence.unit
          else F.invalid("captured dependency binding or exact approval union changed")
      } yield Some(admitted)
    }
  }

  private def _completed_c(plan: Prepared, submitted: ContinuationResult[S.Result], state: O.State): Consequence[InstanceRecord] =
    plan.pending.appendC(plan.pending.revision,
      F.history(plan.pending, "phase." + state.stage.toString, submitted.resultReference.identity))
  private def _continuation_id(source: F.Session) = ContinuationIdentity(source.current.identity.value +
    ":ordered-implementation:" + source.started.receipt.next.revision.value)
  private def _assigned_id(source: F.Session, input: S.Request) =
    if (input.kind == "ImplementStep" && input.generation == 1 && input.providerDecline.isEmpty) _continuation_id(source)
    else ContinuationIdentity(source.current.identity.value +
      (if (input.kind == "RepairStep") ":ordered-repair:"
        else if (input.kind == "ImplementStep") ":ordered-implementation:"
        else if (input.kind == "TriageStep") ":ordered-triage:" else ":ordered-review:") + input.sourceRevision)
  private def _native_c(storage: WorkflowComponentStorage) = storage.bindCompletionC(F.completionOperation,
    S.inputCodec, S.resultCodec, closingType, (_, _) => Consequence.success(Vector.empty))
  private def _uncertain[A](reason: String): Consequence[A] =
    org.goldenport.cncf.datastore.DataStoreConditionalTransitionFailure.transactionIndeterminate(reason)
  private def _is_review_kind(kind: String): Boolean = kind == "ReviewStep" || kind == "ReviewPhase"
  private def _is_review(input: S.Request): Boolean = _is_review_kind(input.kind)
  private def _diagnostic_fallback(cursor: Cursor): Option[ScalaMetalsProcess.SavedFallback] = for {
    (step, _, validation) <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
    saved <- cursor.diagnosticFallback
    if saved.value.step == step.identity && saved.value.candidate == validation.payload.candidate.tree &&
      saved.value.validationRevision == validation.record.revision.value.toString
  } yield saved

  private def _protected_repair_planning_paths(cursor: Cursor): Vector[String] =
    cursor.documents.toVector.flatMap(value => Vector(value.source.phasePath, value.source.checklistPath))

  private def _repair_planning(cursor: Cursor,
    kind: String): Option[(GoalPhaseRepairPlanningContinuation.Proof, Vector[String])] = for {
    fallback <- _diagnostic_fallback(cursor) if kind == "RepairStep"
    proof <- fallback.value.planning
    candidate <- cursor.candidate
  } yield proof -> candidate.payload.changedPaths

  private def _issued_candidate(cursor: Cursor, semantic: O.Semantic): Option[O.Snapshot] =
    _repair_planning(cursor, semantic.key.kind.toString).map(_._1.candidate).orElse(semantic.candidate)

  private def _repair_tool_evidence(cursor: Cursor, kind: String, step: Option[String],
    failure: Option[S.CheckFailureContext]): Option[S.RepairToolEvidence] =
    failure.flatMap(value => _diagnostic_evidence(cursor, kind, step, value.validation))

  private def _diagnostic_candidate_applied(cursor: Cursor, application: String,
    validation: GoalPhaseNativeValidation.Payload): Boolean =
    cursor.metricRepairCandidate.exists(candidate => candidate.step == validation.step &&
      candidate.snapshot == validation.candidate && candidate.applications.exists(_.identity == application))

  private def _diagnostic_evidence(cursor: Cursor, kind: String, step: Option[String],
    payload: GoalPhaseNativeValidation.Payload): Option[S.RepairToolEvidence] = for {
    stepId <- step if kind == "RepairStep" && stepId == payload.step
    checked <- cursor.validation.filter(_.payload == payload)
    snapshot <- cursor.candidate.filter(_.payload.candidate.contains(payload.candidate))
    selected = payload.selected.map(_.identity).toSet
    revision = checked.record.revision.value.toString
    current = cursor.diagnosticAttempts.flatMap { saved =>
      _diagnostic_observation(saved, stepId, checked).filter(o => selected(o.check)).map(saved -> _)
    }
    revalidated = (for {
      applied <- cursor.deterministicRepairs.get(stepId)
      attempt <- cursor.diagnosticApplicationAttempts.get(stepId)
      (_, previous) <- cursor.compilerOriginals.get(stepId)
      applicationId = _repair_apply_reference(applied.value.transaction)
      restored = cursor.restoredDiagnosticValidation.contains(applicationId -> revision)
      if restored || _diagnostic_candidate_applied(cursor, applicationId, payload)
      progress <- DeterministicRepair.failedRevalidation(applied, cursor.from, snapshot, checked)
      observation <- _diagnostic_observation(attempt, stepId, previous) if selected(observation.check)
      receipt <- payload.receipts.lastOption
    } yield {
      val message = DeterministicRepair.compilerLocators(payload).find(_.checkIdentity == receipt.identity)
        .flatMap(value => ScalaMetalsProcess.boundedObservation(value.message, 2048))
      observation.copy(revalidation = Some(S.RepairToolRevalidation(progress.failedCandidate,
        progress.validationReference, receipt.exitCode, message, restored)))
    }).toVector
    fallback = _diagnostic_fallback(cursor).filter(saved => saved.value.validationRevision == revision &&
      saved.value.step == stepId && selected(saved.value.check))
    recordedSkips = current.flatMap { case (saved, observation) =>
      _diagnostic_skips(observation.reference, observation.check, saved.value.priorSkips.toVector.flatten)
    }
    endingSkips = fallback.toVector.flatMap(saved => _diagnostic_skips(
      saved.record.identity.value + ":scala-diagnostic:" + (saved.record.revision.value - 1) + ":fallback",
      saved.value.check, saved.value.skips))
    skipped = (recordedSkips ++ endingSkips).distinctBy(o => (o.tool, o.check, o.reason))
    observations = (revalidated ++ current.map(_._2) ++ skipped).distinctBy(_.reference)
      .filter(o => o.reference.length <= 1024 && o.check.length <= 1024)
    if observations.nonEmpty
    // Keep the failed recompile and executed tool results ahead of the list of skipped rules.
    retained = observations.take(32)
  } yield S.RepairToolEvidence(payload.candidate.tree, payload.sourceRevision, retained,
    observations.size - retained.size + fallback.fold(0)(_.value.omitted))

  private def _diagnostic_skips(reference: String, check: String,
    skips: Vector[ScalaMetalsProcess.ToolSkip]): Vector[S.RepairToolObservation] =
    skips.zipWithIndex.map { case (skip, index) =>
      S.RepairToolObservation(reference + "#skip-" + (index + 1), skip.tool, check, "skipped", None,
        Some(skip.reason), Vector.empty, None, None)
    }

  private def _diagnostic_wait_summary(value: ScalaMetalsProcess.Attempt, tool: String): String = {
    val label = if (tool == "metals") "Metals" else "Scalafix"
    if (value.outcome.isEmpty) s"$label attempt from revision ${value.sourceRevision} has no retained result. No redispatch."
    else {
      val stage = if (value.application.nonEmpty || value.scalafix.nonEmpty || value.discovery.exists(_.bound)) "application"
        else if (value.discovery.nonEmpty || value.diagnostic.exists(text =>
          text.startsWith("BSP discovery") || text.startsWith("bsp-discovery-"))) "BSP discovery"
        else "execution"
      val cause = value.application.map(a => a.protocolFailure.getOrElse(a.reason))
        .orElse(value.scalafix.map(a => a.protocolFailure.getOrElse(a.reason)))
        .orElse(value.diagnostic).orElse(value.discovery.map(_.reason)).orElse(value.process.map(_.termination))
        .flatMap(ScalaMetalsProcess.boundedObservation(_, 512))
        .fold("")(text => " (" + text.linesIterator.mkString(" ").replace('\t', ' ') + ")")
      s"$label $stage outcome from revision ${value.sourceRevision} remains UNKNOWN$cause. No redispatch."
    }
  }

  private def _diagnostic_observation(saved: ScalaMetalsProcess.Saved, step: String,
    checked: GoalPhaseNativeValidation.Saved): Option[S.RepairToolObservation] = for {
    outcome <- ScalaMetalsProcess.progressOutcome(saved.value)
    value = saved.value
    if value.step == step && value.candidate == checked.payload.candidate.tree
    prefix = checked.record.revision.value.toString + ":"
    if value.validationReference.startsWith(prefix)
    check = value.validationReference.drop(prefix.length)
    if checked.payload.selected.exists(_.identity == check)
    locators = DeterministicRepair.compilerLocators(checked.payload)
    locator = value.diagnosticOrdinal.flatMap(ordinal => locators.lift(ordinal - 1)).filter(_.checkIdentity == check)
      .orElse(locators.find(_.checkIdentity == check))
    diagnostic = value.application.map(_.diagnostic.message).orElse(value.scalafix.map(_.diagnostic.message))
      .orElse(locator.map(_.message)).flatMap(ScalaMetalsProcess.boundedObservation(_, 2048))
    reason = value.application.map(_.reason).orElse(value.scalafix.map(_.reason)).orElse(value.diagnostic)
      .orElse(value.discovery.map(_.reason)).orElse(Option.when(outcome == "disabled")("project-policy-disabled"))
      .flatMap(ScalaMetalsProcess.boundedObservation(_, 1024))
    rawsuggestions: Vector[String] = ScalaMetalsProcess.actionTitles(value) ++ value.scalafix.map(_.rule)
    suggestedsummaries: Vector[String] = rawsuggestions.flatMap(ScalaMetalsProcess.boundedObservation(_, 512))
    suggestions = suggestedsummaries.distinct.take(8)
    file = value.proposal.map(_.path).filter(path => path.length <= 1024 && !path.exists(_.isControl) &&
      !path.contains('\\') && !path.contains(':') && path.split("/", -1).forall(p => p.nonEmpty && p != "." && p != ".."))
  } yield S.RepairToolObservation(value.session + ":scala-metals:" + value.sourceRevision + ":result",
    if (value.tool.isEmpty) "metals" else "scalafix", check, outcome, diagnostic, reason, suggestions, file, None)

  private def _repair_apply_reference(transaction: DeterministicRepair.Transaction): String =
    transaction.session + ":deterministic-repair:" + transaction.sourceRevision + ":apply:result"

  private object WeeklyUsageSupport {
    import GoalPhaseStrategicTaskDesign as Strategy
    val cause = "ordered-strategic-weekly-usage:observation"
    private def reference(source: InstanceRecord): WorkflowMechanicalTransition.Reference =
      WorkflowMechanicalTransition.Reference(source.identity.value + ":strategic-weekly-usage:" + source.revision.value, "1")
    def saveC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core, source: InstanceRecord,
        fact: Strategy.WeeklyFact): Consequence[InstanceRecord] = for {
      _ <- Strategy.weeklyFactCodec.decode(Strategy.weeklyFactCodec.encode(fact)).fold(F.invalid, _ => Consequence.unit)
      _ <- if (session.current == source && source.suspension.isEmpty && fact.session == source.identity.value &&
        fact.sourceRevision == source.revision.value.toString && fact.participant == session.participantIdentity)
        Consequence.unit else F.invalid("Weekly observation crosses the current frontier")
      progression <- source.currentProgression.filter(p => Set("phase.Repair", "phase.Review")(p.value))
        .map(Consequence.success).getOrElse(F.invalid("Weekly observation has no ready semantic frontier"))
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, Strategy.weeklyFactCodec)
      existing <- adapter.loadRetainedC(reference(source))(using core.executionContext)
      _ <- if (existing.isEmpty) Consequence.unit else F.invalid("Weekly observation already retained")
      pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, reference(source), source,
        source.revision, F.history(source, progression.value, cause), TypedValue(Strategy.weeklyFactCodec.typeIdentity, fact)), pure)(using core.executionContext)
    } yield saved.receipt.next
    def retainedC(storage: WorkflowComponentStorage, current: InstanceRecord, source: InstanceRecord,
        core: ActionCall.Core): Consequence[(InstanceRecord, Strategy.WeeklyFact)] = for {
      adapter <- storage.bindMechanicalC(F.advanceOperation, Strategy.weeklyFactCodec)
      saved <- adapter.loadRetainedC(reference(source))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Weekly observation is missing")))
      fact <- Strategy.weeklyFactCodec.decode(Strategy.weeklyFactCodec.encode(saved.receipt.payload.value)).fold(F.invalid, Consequence.success)
      _ <- if (fact.session == source.identity.value && fact.sourceRevision == source.revision.value.toString)
        Consequence.unit else F.invalid("Retained weekly observation crosses source")
      next <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, source, saved.receipt.next, cause)
    } yield (next, fact)
  }

  /** The owner records the selected guidance adjacent to the advisory result. */
  private object ReservedAlternativeSupport {
    import GoalPhaseStrategicTaskDesign.given
    val cause = "ordered-reserved-alternative:admitted"
    private val _codec: WorkflowResultJsonV1.PayloadCodec[ReservedAlternative] =
      new WorkflowResultJsonV1.PayloadCodec[ReservedAlternative] {
        val typeIdentity = "GoalPhaseReservedAlternativeAdmission"
        def encode(value: ReservedAlternative): io.circe.Json = io.circe.Json.obj(
          "schemaVersion" -> io.circe.Json.fromString("sm-workflow.goal-phase-reserved-alternative.v1"),
          "payload" -> value.asJson)
        def decode(value: io.circe.Json): Either[String, ReservedAlternative] = for {
          admission <- value.hcursor.get[ReservedAlternative]("payload").left.map(_.message)
          _ <- GoalPhaseStrategicTaskDesign.advisoryAttemptCodec.decode(
            GoalPhaseStrategicTaskDesign.advisoryAttemptCodec.encode(admission.attempt))
          _ <- Either.cond(admission.generation > 0 && admission.repairs > 0 &&
            admission.ordinaryRepairs >= 0 && encode(admission) == value, (), "Invalid reserved alternative admission")
        } yield admission
      }
    private def _reference(source: InstanceRecord): WorkflowMechanicalTransition.Reference =
      WorkflowMechanicalTransition.Reference(source.identity.value + ":reserved-alternative:" + source.revision.value, "1")
    def saveC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
        previous: InstanceRecord, value: ReservedAlternative): Consequence[InstanceRecord] = for {
      _ <- _codec.decode(_codec.encode(value)).fold(F.invalid, _ => Consequence.unit)
      _ <- if (previous == session.current && previous.suspension.isEmpty &&
        previous.currentProgression.exists(_.value == "phase.Repair") &&
        previous.causation.value == AdvisoryAttemptSupport.resultCause &&
        value.attempt.intent.participant == session.participantIdentity &&
        value.attempt.intent.binding.opportunity.session == previous.identity.value) Consequence.unit
        else F.invalid("Reserved alternative crosses the owner or advisory result")
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
      existing <- adapter.loadRetainedC(_reference(previous))(using core.executionContext)
      _ <- if (existing.isEmpty) Consequence.unit else F.invalid("Reserved alternative is already admitted")
      pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(previous),
        previous, previous.revision, F.history(previous, "phase.Repair", cause),
        TypedValue(_codec.typeIdentity, value)), pure)(using core.executionContext)
    } yield saved.receipt.next
    def retainedC(session: F.Session, previous: InstanceRecord, expected: ReservedAlternative,
        core: ActionCall.Core): Consequence[InstanceRecord] = for {
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
      saved <- adapter.loadRetainedC(_reference(previous))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Reserved alternative admission is missing")))
      value <- _codec.decode(_codec.encode(saved.receipt.payload.value)).fold(F.invalid, Consequence.success)
      _ <- if (value == expected && value.attempt.intent.participant == session.participantIdentity)
        Consequence.unit else F.invalid("Reserved alternative admission crosses its owner or selection")
      next <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, previous, saved.receipt.next, cause)
    } yield next
  }

  /** Decision-stage history is separate from executable strategy Work. */
  private object AdvisoryAttemptSupport {
    import GoalPhaseStrategicTaskDesign as Strategy
    val intentCause = "ordered-strategic-advisory:intent"
    val resultCause = "ordered-strategic-advisory:result"
    final case class Retained(record: InstanceRecord, value: Strategy.AdvisoryAttempt)

    private def reference(source: InstanceRecord, kind: String): WorkflowMechanicalTransition.Reference =
      WorkflowMechanicalTransition.Reference(source.identity.value + ":strategic-advisory:" + source.revision.value + ":" + kind, "1")
    private def entryC(previous: InstanceRecord, cause: String, repair: Boolean): Consequence[HistoryEntry] =
      previous.currentProgression.filter(_.value == (if (repair) "phase.Repair" else "phase.Decision"))
        .filter(_ => previous.suspension.isEmpty && previous.revision.value < Long.MaxValue)
        .map(value => Consequence.success(F.history(previous, value.value, cause)))
        .getOrElse(F.invalid("advisory requires an unsuspended Decision frontier"))

    def saveC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
        original: InstanceRecord, previous: InstanceRecord, value: Strategy.AdvisoryAttempt): Consequence[InstanceRecord] = for {
      _ <- Strategy.advisoryAttemptCodec.decode(Strategy.advisoryAttemptCodec.encode(value)).fold(F.invalid, _ => Consequence.unit)
      kind = if (value.outcome.isEmpty) "intent" else "result"
      cause = if (value.outcome.isEmpty) intentCause else resultCause
      _ <- if (value.intent.participant == session.participantIdentity &&
        value.intent.binding.opportunity.session == original.identity.value &&
        value.intent.sourceRevision == original.revision.value.toString && previous.identity == original.identity &&
        original.revision.value < Long.MaxValue - 1 &&
        previous.revision.value == original.revision.value + (if (kind == "intent") 0L else 1L) &&
        (kind == "intent" || previous.causation.value == intentCause)) Consequence.unit
        else F.invalid("advisory write crosses its original Decision")
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, Strategy.advisoryAttemptCodec)
      initial <- if (kind == "result") adapter.loadRetainedC(reference(original, "intent"))(using core.executionContext)
        else Consequence.success(None)
      _ <- if (kind == "intent" || initial.exists(saved => saved.receipt.payload.value.outcome.isEmpty &&
        saved.receipt.payload.value.intent == value.intent && saved.receipt.next == previous)) Consequence.unit
        else F.invalid("advisory result crosses its retained intent")
      existing <- adapter.loadRetainedC(reference(original, kind))(using core.executionContext)
      _ <- if (existing.isEmpty) Consequence.unit else F.invalid("advisory record already exists; no repeated effect")
      entry <- entryC(previous, cause, value.intent.binding.candidates.nonEmpty)
      pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, reference(original, kind),
        previous, previous.revision, entry, TypedValue(Strategy.advisoryAttemptCodec.typeIdentity, value)), pure)(using core.executionContext)
    } yield saved.receipt.next

    def retainedC(storage: WorkflowComponentStorage, current: InstanceRecord, original: InstanceRecord,
        core: ActionCall.Core): Consequence[Retained] = for {
      adapter <- storage.bindMechanicalC(F.advanceOperation, Strategy.advisoryAttemptCodec)
      found <- adapter.loadRetainedC(reference(original, "intent"))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("advisory intent is missing")))
      initial <- Strategy.advisoryAttemptCodec.decode(Strategy.advisoryAttemptCodec.encode(found.receipt.payload.value))
        .fold(F.invalid, Consequence.success)
      _ <- if (initial.outcome.isEmpty && initial.intent.sourceRevision == original.revision.value.toString &&
        initial.intent.binding.opportunity.session == original.identity.value) Consequence.unit
        else F.invalid("advisory intent crosses its source")
      intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, original, found.receipt.next, intentCause)
      following <- GoalPhaseNativeHistory.nextC(current, intended)
      result <- adapter.loadRetainedC(reference(original, "result"))(using core.executionContext)
      retained <- result match {
        case None if following.isEmpty => Consequence.success(Retained(intended, initial))
        case None => F.invalid("advisory history crosses an incomplete intent")
        case Some(saved) => for {
          value <- Strategy.advisoryAttemptCodec.decode(Strategy.advisoryAttemptCodec.encode(saved.receipt.payload.value))
            .fold(F.invalid, Consequence.success)
          _ <- if (value.intent == initial.intent && value.outcome.nonEmpty) Consequence.unit
            else F.invalid("advisory result crosses its original intent")
          next <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, saved.receipt.next, resultCause)
        } yield Retained(next, value)
      }
    } yield retained
  }

  /** Native history boundary for one anticipated strategic-design attempt. */
  private object StrategicAttemptSupport {
    import GoalPhaseStrategicTaskDesign as Strategy
    val intentCause = "ordered-strategic-design:intent"
    val claimCause = "ordered-strategic-design:claim"
    val resultCause = "ordered-strategic-design:result"
    final case class Retained(record: InstanceRecord, value: Strategy.StrategicAttempt,
      claim: Option[Strategy.SubscriptionClaim] = None)

    private def _reference(source: InstanceRecord, kind: String): WorkflowMechanicalTransition.Reference =
      WorkflowMechanicalTransition.Reference(source.identity.value + ":strategic-design:" + source.revision.value + ":" + kind, "1")
    private def _entry_c(previous: InstanceRecord, cause: String): Consequence[HistoryEntry] =
      previous.currentProgression.filter(value => Set("phase.Repair", "phase.Review")(value.value))
        .filter(_ => previous.suspension.isEmpty && previous.revision.value < Long.MaxValue)
        .map(value => Consequence.success(F.history(previous, value.value, cause)))
        .getOrElse(F.invalid("strategic attempt requires an unsuspended repair or review frontier"))
    def anticipatedC(source: InstanceRecord, subscription: Boolean = false): Consequence[InstanceRecord] = for {
      first <- _entry_c(source, intentCause).flatMap(source.appendC(source.revision, _))
      claimed <- if (subscription) _entry_c(first, claimCause).flatMap(first.appendC(first.revision, _))
        else Consequence.success(first)
      next <- _entry_c(claimed, resultCause).flatMap(claimed.appendC(claimed.revision, _))
    } yield next
    def saveC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
        original: InstanceRecord, previous: InstanceRecord, value: Strategy.StrategicAttempt): Consequence[InstanceRecord] = for {
      _ <- Strategy.strategicAttemptCodec.decode(Strategy.strategicAttemptCodec.encode(value)).fold(F.invalid, _ => Consequence.unit)
      kind = if (value.result.isEmpty) "intent" else "result"
      cause = if (value.result.isEmpty) intentCause else resultCause
      subscription = value.intent.allowance == "codex-subscription"
      offset = if (subscription) 3L else 2L
      priorOffset = if (kind == "intent") 0L else if (subscription) 2L else 1L
      _ <- if (value.intent.session == original.identity.value && original.revision.value <= Long.MaxValue - offset - 1 &&
        value.intent.sourceRevision == (original.revision.value + offset).toString &&
        value.intent.expectedRevision == (original.revision.value + offset + 1).toString &&
        previous.identity == original.identity && previous.revision.value == original.revision.value + priorOffset &&
        (kind == "intent" || previous.causation.value == (if (subscription) claimCause else intentCause))) Consequence.unit
        else F.invalid("strategic attempt write crosses its anticipated Work")
      entry <- _entry_c(previous, cause)
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, Strategy.strategicAttemptCodec)
      existing <- adapter.loadRetainedC(_reference(original, kind))(using core.executionContext)
      _ <- if (existing.isEmpty) Consequence.unit else F.invalid("strategic attempt record already exists; no effect may be repeated")
      pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(original, kind),
        previous, previous.revision, entry, TypedValue(Strategy.strategicAttemptCodec.typeIdentity, value)), pure)(using core.executionContext)
    } yield saved.receipt.next
    def claimC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
        original: InstanceRecord, pending: Retained, claim: Strategy.SubscriptionClaim): Consequence[InstanceRecord] = for {
      _ <- Strategy.subscriptionClaimCodec.decode(Strategy.subscriptionClaimCodec.encode(claim)).fold(F.invalid, _ => Consequence.unit)
      intent = pending.value.intent
      _ <- if (pending.value.result.isEmpty && pending.claim.isEmpty && intent.allowance == "codex-subscription" &&
        pending.record.identity == original.identity && pending.record.revision.value == original.revision.value + 1 &&
        pending.record.causation.value == intentCause && Strategy.subscriptionClaimMatches(claim, intent,
          original.revision.value.toString, pending.record.revision.value.toString, session.participantIdentity)) Consequence.unit else F.invalid("Subscription claim crosses its pending intent")
      entry <- _entry_c(pending.record, claimCause)
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, Strategy.subscriptionClaimCodec)
      existing <- adapter.loadRetainedC(_reference(original, "claim"))(using core.executionContext)
      _ <- if (existing.isEmpty) Consequence.unit else F.invalid("Subscription claim already exists; no new authorization")
      pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(original, "claim"),
        pending.record, pending.record.revision, entry, TypedValue(Strategy.subscriptionClaimCodec.typeIdentity, claim)), pure)(using core.executionContext)
    } yield saved.receipt.next
    def retainedC(storage: WorkflowComponentStorage, current: InstanceRecord, original: InstanceRecord,
        core: ActionCall.Core): Consequence[Retained] = for {
      adapter <- storage.bindMechanicalC(F.advanceOperation, Strategy.strategicAttemptCodec)
      found <- adapter.loadRetainedC(_reference(original, "intent"))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("strategic intent is missing")))
      initial <- Strategy.strategicAttemptCodec.decode(Strategy.strategicAttemptCodec.encode(found.receipt.payload.value)).fold(F.invalid, Consequence.success)
      offset = if (initial.intent.allowance == "codex-subscription") 3L else 2L
      _ <- if (initial.result.isEmpty && initial.intent.session == original.identity.value &&
        initial.intent.sourceRevision == (original.revision.value + offset).toString &&
        initial.intent.expectedRevision == (original.revision.value + offset + 1).toString) Consequence.unit
        else F.invalid("strategic intent crosses its source")
      intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, original, found.receipt.next, intentCause)
      claimAdapter <- storage.bindMechanicalC(F.advanceOperation, Strategy.subscriptionClaimCodec)
      savedClaim <- if (offset == 3L) claimAdapter.loadRetainedC(_reference(original, "claim"))(using core.executionContext)
        else Consequence.success(None)
      base <- savedClaim match {
        case None => Consequence.success(Retained(intended, initial))
        case Some(foundClaim) => for {
          claim <- Strategy.subscriptionClaimCodec.decode(Strategy.subscriptionClaimCodec.encode(foundClaim.receipt.payload.value)).fold(F.invalid, Consequence.success)
          _ <- if (claim.session == initial.intent.session && claim.strategyReference == initial.intent.inputReference &&
            claim.attempt == initial.intent.attempt && claim.sourceRevision == original.revision.value.toString &&
            claim.pendingRevision == intended.revision.value.toString) Consequence.unit else F.invalid("Retained claim crosses intent")
          next <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, foundClaim.receipt.next, claimCause)
        } yield Retained(next, initial, Some(claim))
      }
      following <- GoalPhaseNativeHistory.nextC(current, base.record)
      saved <- adapter.loadRetainedC(_reference(original, "result"))(using core.executionContext)
      result <- saved match {
        case None if following.isEmpty => Consequence.success(base)
        case None => F.invalid("strategic history crosses an incomplete intent")
        case Some(value) => for {
          _ <- if (offset != 3L || base.claim.nonEmpty) Consequence.unit else F.invalid("Subscription result has no claim")
          actual <- Strategy.strategicAttemptCodec.decode(Strategy.strategicAttemptCodec.encode(value.receipt.payload.value)).fold(F.invalid, Consequence.success)
          _ <- if (actual.intent == initial.intent && actual.result.nonEmpty) Consequence.unit
            else F.invalid("strategic result crosses its original intent")
          next <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, base.record, value.receipt.next, resultCause)
        } yield Retained(next, actual, base.claim)
      }
    } yield result
  }

  private object BoundedCompilerSupport {
    def hasRetainedAttempt(cursor: Cursor): Boolean =
      DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation).exists { case (step, candidate, validation) =>
        _original_compiler_source(cursor, step.identity, candidate, validation)._1.payload.candidate.exists(snapshot =>
          cursor.compilerAttempts.contains(step.identity -> snapshot.tree))
      }

    def preferred(cursor: Cursor): Boolean = DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
      .exists { case (step, candidate, validation) =>
        val original = _original_compiler_source(cursor, step.identity, candidate, validation)
        DeterministicRepair.compilerLocator(original._2.payload).nonEmpty ||
          original._1.payload.candidate.exists(snapshot => cursor.compilerAttempts.contains(step.identity -> snapshot.tree))
      }

    def executeC(source: F.Session, cursor: Cursor, core: ActionCall.Core, d: F.Declaration,
      fallback: Option[String] => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult],
      after: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult]):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
      import io.circe.Json
      val context = Option.when(source.current.suspension.isEmpty)(
        DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)).flatten
      given org.goldenport.cncf.context.ExecutionContext = core.executionContext
      val selection = WorkflowAiDispatch.selectTypedRunner(core)
      val runner = selection.toOption.map(_._1)
      val usingPhaseRunner = selection.toOption.exists(_._2)
      val session = source.current.identity.value
      val repair = session + ":ordered-repair:" + cursor.from.revision.value
      def _ordinary_(step: String, candidate: String, request: String, attempt: String, disposition: String, reason: String,
        limit: Option[Int] = None, evidence: Option[String] = None, continuation: Option[String] = None):
        Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
        val (reasoncode, details) = GoalPhaseRepairExecutionLog.providerReason(reason, None)
        val sizes = details.copy(maximumBytes = details.maximumBytes.orElse(limit.filter(_ > 0).map(_.toLong)))
        if (disposition == "not-dispatched" && continuation.isEmpty) {
          val opportunity = GoalPhaseRepairExecutionLog.phaseOpportunity(d, session, step, candidate, request, "RepairStep")
          GoalPhaseRepairExecutionLog.providerPreflightRefused(core, opportunity, attempt, continuation, reason, evidence, None, sizes)
        } else GoalPhaseRepairExecutionLog.record(core, d, session, step, candidate, request, attempt, "included-ai",
          disposition, reasoncode, evidence, Some("RepairStep"), continuation, disposition = Some(disposition), details = sizes)
        val message = _fallback_message(step, disposition, reason, limit)
        fallback(Some(message)).map { result =>
          if (result.kind == "Wait") result.copy(message = message + " " + result.message) else result
        }
      }
      context match {
        case None if source.current.suspension.nonEmpty => fallback(None)
        case None =>
          val step = cursor.controller.plan.steps.lift(cursor.controller.cursor).map(_.identity).getOrElse(cursor.controller.plan.phase)
          val candidate = cursor.candidate.flatMap(_.payload.candidate).map(_.tree).getOrElse("")
          _ordinary_(step, candidate, repair, repair, "not-dispatched", "unsupported-repair-shape")
        case Some((step, candidate, validation)) =>
          val original = _original_compiler_source(cursor, step.identity, candidate, validation)
          val originalcandidate = original._2.payload.candidate.tree
          val reference = GoalPhaseCompilePackage.validationSource(session, original._2.payload).identity
          val attempt = session + ":bounded-compiler:" + cursor.from.revision.value + ":" + step.identity
          val key = original._1.payload.candidate.map(value => (step.identity, value.tree))
          def _skip_(reason: String, limit: Option[Int] = None) =
            _ordinary_(step.identity, originalcandidate, reference, attempt, "not-dispatched", reason, limit)
          key.flatMap(cursor.compilerAttempts.get) match {
            case Some(observed) if observed.value.outcome.contains("completed") && java.util.Objects.equals(observed.record, cursor.from) => for {
              material <- DeterministicRepair.compilerMaterialC(source, d, core, cursor.from, original._1, original._2,
                step.ownedPaths.toSet)
              proposal <- observed.value.proposal.map(Consequence.success).getOrElse(F.invalid("compiler proposal absent"))
              current <- material.map(Consequence.success).getOrElse(F.invalid("compiler source is no longer current"))
              _ <- if (proposal.session == current.session && proposal.candidate == current.candidate &&
                proposal.validationReference == current.validationReference && proposal.path == current.path &&
                proposal.workspace == current.workspace && proposal.expected == current.document.text) Consequence.unit
                else F.invalid("compiler proposal source no longer matches retained candidate")
              saved <- DeterministicRepair.applyC(source, d, core, cursor.from,
                proposal.copy(sourceRevision = cursor.from.revision.value.toString), step.ownedPaths.toSet)
              _ = saved.value.outcome.foreach(outcome =>
                GoalPhaseRepairExecutionLog.record(core, d, session, step.identity, observed.value.candidate,
                  observed.value.inputReference, observed.value.attempt, "included-ai", "adoption", outcome,
                  Some(_repair_apply_reference(saved.value.transaction)), Some("RepairStep"), Some(observed.value.continuation)))
              result <- F.waitC(saved.record, "Bounded compiler correction observed", "Continue with normal candidate validation.")
                .flatMap(after)
            } yield result
            case Some(observed) => _fallback_reason(observed.value) match {
              case Some((disposition, reason)) =>
                val value = observed.value
                val evidence = _compiler_reference(value.session, value.sourceRevision, "result").identity
                _ordinary_(step.identity, originalcandidate, reference, value.attempt + ":ordinary-fallback",
                  disposition, reason, evidence = Some(evidence), continuation = Some(value.continuation))
              case None => F.waitC(cursor.from, "Bounded compiler repair remains unresolved", "No alternative execution is authorized.")
            }
            case None if DeterministicRepair.compilerLocator(original._2.payload).isEmpty =>
              _skip_("compiler-diagnostic-unavailable")
            case None if runner.isEmpty => _skip_(selection.left.toOption.map(_.wire).getOrElse(WorkflowAiDispatch.RunnerRefusal.Unavailable.wire))
            case None => for {
              material <- DeterministicRepair.compilerMaterialC(source, d, core, cursor.from, original._1, original._2,
                step.ownedPaths.toSet)
              limit <- material.fold(Consequence.success(0))(_ => GoalPhaseApiReview.packageLimitC(core))
              continuation = session + ":bounded-compiler-continuation:" + cursor.from.revision.value + ":" + step.identity
              application <- cursor.phaseStrategy.fold(Consequence.success(Option.empty[GoalPhaseStepStrategy.Application])) { phase =>
                val request = S.Request(session, cursor.from.revision.value.toString, "RepairStep", Some(step.identity),
                  cursor.controller.generation, "Correct the retained compiler diagnostic", cursor.controller.plan,
                  cursor.controller.base, cursor.controller.completed, Some(original._2.payload.candidate), None, None)
                GoalPhaseStepStrategy.applicationC(request, phase.value, cursor.adoptedStepStrategies,
                  cursor.strategyLegacySteps.getOrElse(Set.empty)).map(Some(_))
              }
              diagnosticEvidence = _diagnostic_evidence(cursor, "RepairStep", Some(step.identity), validation.payload)
              task = material.flatMap(value =>
                GoalPhaseApiReview.compilerTask(value, attempt, continuation, reference, limit, application, diagnosticEvidence))
              result <- (material, task, runner) match {
                case (Some(value), Some(selected), Some(provider)) => for {
                  finding <- DeterministicRepair.compilerLocator(original._2.payload).map(Consequence.success)
                    .getOrElse(F.invalid("compiler finding disappeared"))
                  initial = BoundedCompilerSupport.CompilerAttempt(source.current.identity.value, cursor.from.revision.value.toString,
                    step.identity, value.candidate, finding.checkIdentity, reference, attempt, continuation, None, None, None)
                  adapter <- source.storage.bindMechanicalC(F.advanceOperation, BoundedCompilerSupport._compiler_attempt_codec)
                  intended <- BoundedCompilerSupport._compiler_save_c(adapter, d, core, cursor.from, cursor.from, initial, "intent")
                  scope = WorkflowAiDispatch.Scope(attempt, WorkflowAiThinkingPolicy.WorkKind.CompilerRepair, "Correct the retained compiler diagnostic",
                      Some(value.candidate), Vector("Repair only the owned source"), Vector(reference), "CompilerRepairResult")
                  // No independent Codex WorkOrder exists at this earlier deterministic boundary.
                  generic = WorkflowAiDispatch.GenericWork(scope, continuation, selected.schema, None,
                      "standard-work", WorkflowAiDispatch.noLatencyLimitMillis, 0L, 65536, math.min(limit, WorkflowAiDispatch.reviewMaximumBytes),
                      selected.requestedModel,
                      phaseRoutingCapability = Option.when(usingPhaseRunner)(WorkflowAiDispatch.phaseRoutingCapability),
                      workKind = Option.when(usingPhaseRunner)(WorkflowAiThinkingPolicy.WorkKind.CompilerRepair))
                  intentreference = _compiler_reference(cursor.from, "intent").identity
                  _ = GoalPhaseRepairExecutionLog.providerDispatch(core, d, session, step.identity, value.candidate,
                    reference, continuation, attempt, "RepairStep", intentreference,
                    selected.prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong, Some(generic.maxInputBytes.toLong))
                  output = WorkflowAiDispatch.dispatchRetainedC(provider, generic, () => Consequence.success(selected.prompt), core,
                    Some(DeterministicRepair.compilerJudge(value)))
                  recorded = output match {
                    case Consequence.Success(generic) =>
                      val response = org.goldenport.cncf.spi.ai.runner.AiRecordResponse(generic.record,
                        generic.model.map(_.wire), generic.metadata)
                      val observation = GoalPhaseApiReview.boundedRecordEvidence(response).getOrElse(Json.obj())
                      val route = Json.obj(Vector("ai.task.api_result", "ai.task.route_attempts").flatMap(key =>
                        generic.metadata.get(key).map(value => key -> Json.fromString(value)))*)
                      val evidence = observation.deepMerge(Json.obj(
                        "model" -> generic.model.fold(Json.Null)(id => Json.fromString(id.wire)),
                        "provider" -> generic.metadata.get("ai.execution.provider").fold(Json.Null)(Json.fromString),
                        "observation" -> observation.deepMerge(route)))
                      generic.disposition match {
                        case WorkflowAiDispatch.Disposition.ApiCompleted => DeterministicRepair.compilerReplyC(value, generic.record) match {
                          case Consequence.Success(proposal) => initial.copy(outcome = Some("completed"),
                            proposal = Some(proposal), evidence = Some(evidence))
                          case Consequence.Failure(_) => initial.copy(outcome = Some("rejected"),
                            evidence = Some(evidence.mapObject(_.add("reason", Json.fromString("proposal-not-admitted")))))
                        }
                        case WorkflowAiDispatch.Disposition.Unavailable | WorkflowAiDispatch.Disposition.ApiDeclined =>
                          initial.copy(outcome = Some("declined"), evidence = Some(evidence))
                        case WorkflowAiDispatch.Disposition.NoUsableAnswer => initial.copy(outcome = Some("rejected"),
                          evidence = Some(evidence.mapObject(_.add("reason", Json.fromString("proposal-not-admitted")))))
                        case WorkflowAiDispatch.Disposition.ApiFailed | WorkflowAiDispatch.Disposition.EvaluationFailed |
                            WorkflowAiDispatch.Disposition.RoutePreparationFailed =>
                          initial.copy(outcome = Some("failed"), evidence = Some(evidence))
                        case _ => initial.copy(outcome = Some("unknown"), evidence = Some(evidence))
                      }
                    case Consequence.Failure(conclusion) =>
                      val evidence = WorkflowAiDispatch.conclusionEvidence(conclusion)
                      val codes = evidence.hcursor.get[Vector[Json]]("conclusionCauses").toOption.toVector.flatten
                        .flatMap(_.hcursor.get[String]("code").toOption)
                      val budgets = conclusion.causes.iterator.flatMap(GoalPhaseApiReview.blockedReason).toVector.distinct
                      val providerEvidence = conclusion.causes.exists(_.observation.properties.keys.exists(key =>
                        key.startsWith("ai.provider.") || key.startsWith("openai.") || key.startsWith("gemma.") ||
                          key == "ai.execution.provider" || key == "ai.task.api_result" || key == "ai.task.route_attempts"))
                      val reason = budgets.headOption.filter(_ => budgets.size == 1 && !providerEvidence &&
                        codes.nonEmpty && codes.forall(code => code == budgets.head || code == "ai.dispatch.adapter"))
                      val retainedEvidence = reason.fold(evidence)(value => evidence.mapObject(_.add("reason", Json.fromString(value))))
                      initial.copy(outcome = Some(if (reason.nonEmpty) "blocked" else "unknown"),
                        evidence = Some(retainedEvidence))
                  }
                  next <- BoundedCompilerSupport._compiler_save_c(adapter, d, core, cursor.from, intended, recorded, "result")
                  resultreference = _compiler_reference(cursor.from, "result").identity
                  _ = recorded.outcome.foreach { outcome =>
                    GoalPhaseRepairExecutionLog.record(core, d, session, step.identity, value.candidate, reference,
                      attempt, "included-ai", "result", outcome, Some(resultreference), Some("RepairStep"), Some(continuation),
                      disposition = Some(outcome))
                    val facts = output match {
                      case Consequence.Success(received) =>
                        recorded.evidence.flatMap(_.hcursor.get[Json]("observation").toOption).map(_.mapObject(
                          _.add("ai.task.disposition", Json.fromString(received.disposition.wire))))
                      case Consequence.Failure(conclusion) => GoalPhaseApiReview.boundedFailureEvidence(conclusion)
                    }
                    GoalPhaseRepairExecutionLog.recordProviderRoutes(core, d, session, step.identity, value.candidate,
                      reference, continuation, attempt, "RepairStep", outcome, outcome, resultreference, facts)
                  }
                  wire <- F.waitC(next, "Bounded compiler attempt retained", "Continue using its retained result.")
                    .flatMap(after)
                } yield wire
                case (None, _, _) => _skip_("compiler-material-unavailable")
                case (_, None, _) => _skip_("bounded-task-unavailable", Some(limit))
                case _ => _skip_("bounded-runner-unavailable")
              }
            } yield result
          }
      }
    }

    import io.circe.Json
    import io.circe.syntax.*
    final case class CompilerAttempt(session: String, sourceRevision: String, step: String,
      candidate: String, check: String, inputReference: String, attempt: String, continuation: String,
      outcome: Option[String], proposal: Option[DeterministicRepair.Transaction], evidence: Option[Json])
    final case class CompilerAttemptObservation(record: InstanceRecord, value: CompilerAttempt)

    def retainedFallbackReason(cursor: Cursor): Option[String] = for {
      context <- DeterministicRepair.stepContext(cursor.controller, cursor.candidate, cursor.validation)
      (step, candidate, validation) = context
      original = _original_compiler_source(cursor, step.identity, candidate, validation)
      snapshot <- original._1.payload.candidate
      saved <- cursor.compilerAttempts.get((step.identity, snapshot.tree))
      if DeterministicRepair.retainedPrefix(saved.record, cursor.from) &&
        saved.value.inputReference == GoalPhaseCompilePackage.validationSource(cursor.from.identity.value, original._2.payload).identity
      (disposition, reason) <- _fallback_reason(saved.value)
    } yield _fallback_message(step.identity, disposition, reason, None)

    private def _original_compiler_source(cursor: Cursor, step: String, candidate: GoalPhaseNativeCandidate.Saved,
      validation: GoalPhaseNativeValidation.Saved): (GoalPhaseNativeCandidate.Saved, GoalPhaseNativeValidation.Saved) =
      cursor.compilerOriginals.get(step).filter(_ => cursor.deterministicRestored.contains(step))
        .getOrElse((candidate, validation))

    private def _fallback_message(step: String, disposition: String, reason: String, limit: Option[Int]): String = {
      val bound = limit.fold("")(value => s", package limit $value bytes")
      s"Phase Repair $step: API $disposition ($reason$bound)."
    }

    private def _fallback_reason(value: CompilerAttempt): Option[(String, String)] = {
      val evidence = value.evidence.map(_.hcursor)
      value.outcome match {
        case Some("declined") =>
          val reason = evidence.flatMap(_.get[String]("ai.usage.allowance_refusal").toOption).collect {
            case "no-verified-candidate" => "no-verified-included-allowance"
            case "known-exhausted" => "included-allowance-exhausted"
          }.getOrElse("pre-dispatch-refusal")
          Some("not-dispatched" -> reason)
        case Some("blocked") =>
          val reason = evidence.flatMap(_.get[String]("reason").toOption)
            .filter(value => value.nonEmpty && value.length <= 256 && !value.exists(_.isControl))
            .getOrElse("provider-budget-blocked")
          Some("not-dispatched" -> reason)
        case Some("failed") => Some("returned" -> "terminal-provider-failure")
        case Some("rejected") => Some("returned" -> "proposal-not-admitted")
        case Some("completed") => Some("returned" -> "proposal-no-longer-on-its-bound-frontier")
        case _ => None
      }
    }

    def callFact(source: InstanceRecord, retained: CompilerAttemptObservation): Metrics.CallFact = {
      val value = retained.value
      val evidence = value.evidence.map(_.hcursor)
      val observation = evidence.flatMap(_.get[Json]("observation").toOption).map(_.hcursor)
      val completed = value.outcome.exists(Set("completed", "rejected"))
      def _started_(facts: io.circe.HCursor): Boolean = {
        val http = facts.downField("providerHttp")
        http.get[Int]("status").toOption.exists(code => code >= 100 && code <= 599) ||
          http.get[String]("requestId").toOption.exists(_.nonEmpty) ||
          Vector("openai.response_id", "gemma.response_id").exists(key =>
            facts.get[String](key).toOption.exists(_.nonEmpty))
      }
      val failed = evidence.filter(facts => value.outcome.contains("failed") && _started_(facts))
      val outcome = if (completed) Some("completed") else failed.map(_ => "failed")
      val started = evidence.exists(_started_) || observation.exists(_started_)
      val nonstart = if (started) None else value.outcome.collect {
        case "blocked" => "budget-refused"
        case "declined" => "declined"
      }
      val execution = if (outcome.nonEmpty) "confirmed" else if (nonstart.nonEmpty) "not-run" else "unknown"
      def _usage_(name: String): (Option[Long], Option[String]) = {
        val key = "ai.usage." + name
        val actual = observation.filter(_ => completed)
        val amount = actual.flatMap(_.get[String](key).toOption).flatMap(_.toLongOption).filter(_ >= 0)
        val provenance = amount.flatMap(_ => actual.flatMap(_.get[String](key + "_source").toOption).filter(_.nonEmpty))
        amount -> provenance
      }
      def _identity_(key: String): Option[String] =
        evidence.filter(_ => completed).flatMap(_.get[String](key).toOption)
          .orElse(failed.flatMap(_.get[String]("ai.execution." + key).toOption))
          .filter(text => text.nonEmpty && text.length <= 256 && !text.exists(_.isControl))
      val (input, inputsource) = _usage_("input_tokens")
      val (output, outputsource) = _usage_("output_tokens")
      val (total, totalsource) = _usage_("total_tokens")
      val kind = if (value.outcome.isDefined) "result" else "intent"
      Metrics.CallFact(value.attempt, retained.record.revision.value, _compiler_reference(source, kind).identity,
        execution, engine = None, route = None, mode = Some("compiler-repair"), level = None, retry = None, fallback = None,
        input = input, output = output, total = total, inputSource = inputsource, outputSource = outputsource, totalSource = totalsource,
        provider = _identity_("provider"), phaseSession = Some(value.session),
        model = _identity_("model"), outcome = outcome,
        continuation = Some(value.continuation), nonstartReason = nonstart)
    }

    val _compiler_attempt_codec = new WorkflowResultJsonV1.PayloadCodec[CompilerAttempt] {
      val typeIdentity = "GoalPhaseBoundedCompilerAttempt"
      def encode(value: CompilerAttempt): Json = Json.obj(
        "schemaVersion" -> Json.fromString("sm-workflow.bounded-compiler-attempt.v1"), "payload" -> value.asJson)
      def decode(value: Json): Either[String, CompilerAttempt] = for {
        wire <- Option(value).toRight("compiler attempt absent")
        result <- wire.hcursor.get[CompilerAttempt]("payload").left.map(_.message)
        _ <- Either.cond((encode(result): Json) == (wire: Json) && Vector(result.session, result.sourceRevision, result.step,
          result.candidate, result.check, result.inputReference, result.attempt, result.continuation).forall(x =>
            Option(x).exists(text => text.nonEmpty && text.length <= 4096 && !text.exists(_.isControl))) &&
          result.sourceRevision.toLongOption.exists(_ > 0) && Option(result.outcome).isDefined && Option(result.proposal).isDefined &&
          Option(result.evidence).isDefined && result.outcome.forall(Set("completed", "blocked", "declined", "rejected", "failed", "unknown")) &&
          (result.outcome.contains("completed") == result.proposal.nonEmpty) &&
          result.proposal.forall(value => DeterministicRepair.validTransaction(value) &&
            value.session == result.session && value.sourceRevision == result.sourceRevision &&
            value.candidate == result.candidate && value.validationReference.endsWith(":" + result.check)) &&
          (result.outcome.nonEmpty || result.evidence.isEmpty) &&
          (!result.outcome.contains("blocked") || result.evidence.exists(_.hcursor.get[String]("reason").toOption
            .exists(Set("ai.input-budget", "ai.cost-budget", WorkflowAiDispatch.RunnerRefusal.RequiredUnavailable.wire,
              WorkflowAiDispatch.RunnerRefusal.InvalidPolicy.wire, WorkflowAiDispatch.RunnerRefusal.Unavailable.wire)))) &&
          (!Set("completed", "rejected").exists(result.outcome.contains) || result.evidence.exists(e =>
            e.hcursor.get[String]("model").toOption.exists(_.nonEmpty) &&
            e.hcursor.get[String]("provider").toOption.exists(_.nonEmpty))) &&
          (!result.outcome.contains("rejected") || result.evidence.exists(e =>
            e.hcursor.get[String]("reason").toOption.contains("proposal-not-admitted"))), (), "invalid compiler attempt")
      } yield result
    }
    val _compiler_intent_cause = "ordered-bounded-compiler:intent"
    val _compiler_result_cause = "ordered-bounded-compiler:result"
    def _compiler_reference(source: InstanceRecord, kind: String): WorkflowMechanicalTransition.Reference =
      _compiler_reference(source.identity.value, source.revision.value.toString, kind)
    private def _compiler_reference(session: String, revision: String, kind: String): WorkflowMechanicalTransition.Reference =
      WorkflowMechanicalTransition.Reference(session + ":bounded-compiler:" + revision + ":" + kind, "1")
    def _compiler_save_c(adapter: WorkflowManagedMechanicalTransition[CompilerAttempt],
      declaration: F.Declaration, core: ActionCall.Core, source: InstanceRecord, previous: InstanceRecord,
      payload: CompilerAttempt, kind: String): Consequence[InstanceRecord] = {
      val pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
      adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _compiler_reference(source, kind),
        previous, previous.revision, F.history(previous, "phase.Repair",
          if (kind == "intent") _compiler_intent_cause else _compiler_result_cause),
        TypedValue(_compiler_attempt_codec.typeIdentity, payload)), pure)(using core.executionContext).map(_.receipt.next)
    }
    def _compiler_retained_c(session: F.Session, core: ActionCall.Core, source: InstanceRecord):
      Consequence[CompilerAttemptObservation] = for {
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, _compiler_attempt_codec)
      found <- adapter.loadRetainedC(_compiler_reference(source, "intent"))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("bounded compiler intent absent")))
      initial <- _compiler_attempt_codec.decode(_compiler_attempt_codec.encode(found.receipt.payload.value))
        .fold(F.invalid, Consequence.success)
      _ <- if ((initial.session: String) == (source.identity.value: String) &&
        (initial.sourceRevision: String) == (source.revision.value.toString: String) &&
        initial.outcome.isEmpty) Consequence.unit else F.invalid("bounded compiler intent crosses source")
      intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, source, found.receipt.next, _compiler_intent_cause)
      result <- adapter.loadRetainedC(_compiler_reference(source, "result"))(using core.executionContext)
      observed <- result match {
        case None => Consequence.success(CompilerAttemptObservation(intended, initial))
        case Some(saved) => for {
          value <- _compiler_attempt_codec.decode(_compiler_attempt_codec.encode(saved.receipt.payload.value))
            .fold(F.invalid, Consequence.success)
          _ <- if (java.util.Objects.equals(value.copy(outcome = None, proposal = None, evidence = None), initial) && value.outcome.nonEmpty)
            Consequence.unit else F.invalid("bounded compiler result crosses intent")
          next <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, intended, saved.receipt.next, _compiler_result_cause)
        } yield CompilerAttemptObservation(next, value)
      }
    } yield observed

  }
}
