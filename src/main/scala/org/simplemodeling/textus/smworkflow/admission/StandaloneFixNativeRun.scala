package org.simplemodeling.textus.smworkflow.admission

import org.simplemodeling.textus.smworkflow.admission.StandaloneFixExecution.given
import org.simplemodeling.textus.smworkflow.admission.WorkflowValidation.given

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.datastore.DataStore
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitSelectionId, GitExecutionOutcome, SbtDurableExecutionAttempt, SbtExecutionAttempt, SbtOperation, SbtExecutionOutcome, ValidationCheckId, ValidationCheckTarget, ValidationCheckExecutionAttempt}
import org.goldenport.cncf.processexecution.{ScalaToolApplyTarget, ScalaToolExecutionAttempt, ScalaToolOperation, ScalaToolDisposition, ProcessExecutionTermination}
import org.goldenport.cncf.workspace.*
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as NativeIdentity, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import StandaloneFixExecution as S
import GoalPhaseNativeCandidateBoundary as B
import RepositorySyncManagedGitObservation as G
import WorkflowCandidateGitSelection as GS
import WorkflowManagedProcessExecution as E
import WorkflowObligationReconstruction as WR
import WorkflowStructuralJsonCodecs.contextReferenceCodec

/** Shared retained runtime data. Existing standalone identity and schema stay unchanged. */
private[smworkflow] object BoundedWorkRuntime {
  /** Retain observed preimages even when the application is partial. */
  private[admission] def _format_result(target: ScalaToolApplyTarget, hash: String,
    attempt: ScalaToolExecutionAttempt): (String, Vector[FormattingEffect]) = {
    val path = target.authorizedPaths.head.value
    def encoded(bytes: Vector[Byte]): String = java.util.Base64.getEncoder.encodeToString(bytes.toArray)
    val configuration = target.tool match {
      case selected: org.goldenport.cncf.processexecution.ScalafmtEffectivePreviewTarget => Some(selected.configuration.sha256)
      case _ => None
    }
    def effects(receipt: org.goldenport.cncf.processexecution.ScalaToolEffectReceipt, status: String,
      diagnostic: Option[String], processes: Vector[String]): Vector[FormattingEffect] = {
      val changed = receipt.changes.map(c => FormattingEffect(c.path.value, status, c.originalBytes.map(encoded),
        c.originalSha256, c.postSha256, Some(c.appliedDiff), diagnostic, configuration, processes))
      val missing = receipt.unobservedFiles.map(c => FormattingEffect(c.path.value, "unobserved", Some(encoded(c.originalBytes)),
        Some(c.originalSha256), None, None, diagnostic, configuration, processes))
      if (changed.isEmpty && missing.isEmpty) Vector(FormattingEffect(path, status, None, Some(hash), None, None, diagnostic, configuration, processes))
      else changed ++ missing
    }
    attempt match {
      case ScalaToolExecutionAttempt.Observed(result) =>
        val o = result.observation
        val receipt = result.effectReceipt
        val terminal = result.processReceipts.nonEmpty && result.processReceipts.forall(_.termination match {
          case ProcessExecutionTermination.Exited(_) => true
          case _ => false
        })
        val successful = terminal && result.processReceipts.forall(_.termination == ProcessExecutionTermination.Exited(0))
        val processes = result.processReceipts.map(p => p.safeProgramIdentity + ":" + p.termination.toString)
        val bound = result.target == target && result.operation == ScalaToolOperation.ScalafmtApply &&
          result.protocolFailure.isEmpty && terminal && configuration.nonEmpty && o.configurationSha256 == configuration &&
          receipt.exists(r => r.target == target && r.operation == ScalaToolOperation.ScalafmtApply && r.complete && r.unobservedFiles.isEmpty)
        val file = o.files.find(_.path.value == path)
        val unchanged = bound && successful && o.files.size == 1 && file.exists(f => f.sourceSha256 == hash &&
          Set("unchanged", "excluded")(f.disposition)) && o.disposition == ScalaToolDisposition.Empty && receipt.exists(_.changes.isEmpty)
        val parse = bound && o.reason == "formatter-parse-error" && o.disposition == ScalaToolDisposition.Failed &&
          o.files.size == 1 && file.exists(f => f.sourceSha256 == hash && f.disposition == "parse-error") && receipt.exists(_.changes.isEmpty)
        val changed = bound && successful && o.disposition == ScalaToolDisposition.Proposed && o.files.size == 1 &&
          file.exists(f => f.sourceSha256 == hash && f.disposition == "changed" && f.proposedText.nonEmpty) &&
          receipt.exists(r => r.changes.size == 1 && r.changes.head.path.value == path &&
            r.changes.head.originalSha256.contains(hash) && r.changes.head.originalBytes.exists(bytes =>
              GoalPhaseNativeScalaCleanup.hashBytes(bytes.toArray) == hash) &&
            r.changes.head.postSha256 == file.flatMap(_.proposedText).map(GoalPhaseNativeScalaCleanup.hashText) &&
            r.changes.head.appliedDiff.nonEmpty)
        val status = if (changed) "changed" else if (unchanged) file.get.disposition else if (parse) "parse-error" else "uncertain"
        (status, receipt.map(effects(_, status, Some(o.reason), processes)).getOrElse(Vector(FormattingEffect(path, status, None, Some(hash), None, None, Some(o.reason), configuration, processes))))
      case ScalaToolExecutionAttempt.UncertainEffects(_, _, reason, receipt, processes) =>
        ("uncertain", effects(receipt, "uncertain", Some(reason.show), processes.map(p => p.safeProgramIdentity + ":" + p.termination.toString)))
      case _ => ("uncertain", Vector(FormattingEffect(path, "uncertain", None, Some(hash), None, None, Some("Formatter did not return an attributable result"), configuration)))
    }
  }


  private[admission] def formattingPaths(previousTree: Option[String], index: String,
    dirty: Vector[G.DirtyPath], owns: String => Boolean): Vector[String] = {
    val changed = previousTree.forall(_ != index) || dirty.exists(d => owns(d.path) && d.worktree != ' ')
    if (!changed) Vector.empty else dirty.filter(d => owns(d.path) && d.index != 'D' && d.worktree != 'D' &&
      GoalPhaseNativeScalaCleanup.boundedFormatterPath(d.path)).map(_.path).distinct
  }
  final case class FormattingEffect(path: String, disposition: String, original: Option[String],
    before: Option[String], after: Option[String], diff: Option[String], diagnostic: Option[String],
    configuration: Option[String] = None, processes: Vector[String] = Vector.empty)
  final case class FormattingProgress(index: String, workspace: String, paths: Vector[String],
    next: Int, effects: Vector[FormattingEffect], pendingPath: Option[String] = None,
    pendingHash: Option[String] = None, configurationHash: Option[String] = None)
  given Encoder[FormattingEffect] = deriveEncoder
  given Decoder[FormattingEffect] = deriveDecoder
  given Encoder[FormattingProgress] = deriveEncoder
  given Decoder[FormattingProgress] = deriveDecoder
  final case class ValidationCaptureReservation(association: WorkflowSbtCapture.Association,
    workspace: String, path: String, artifactBytes: Int)
  private given Encoder[ValidationCaptureReservation] = deriveEncoder
  private given Decoder[ValidationCaptureReservation] = deriveDecoder
  final case class Host(configuration: Configuration, instances: DataStore.CollectionId,
    continuations: DataStore.CollectionId, repository: String, root: String, branch: String,
    paths: Vector[String], checks: Vector[GoalPhaseNativeValidation.Check],
    profiles: Option[WorkflowExecutionProfileMapping], origin: Option[GoalPhaseNativeExecution.Origin],
    review: Option[GoalPhaseNativeReview.EvidencePort],
    evidence: Option[CommonEvidence.Policy], journal: Option[DevelopmentJournal.Policy],
    publication: Option[LocalPublicationRuntime.Policy] = None, hygieneMode: String = CommitHygiene.autoFix,
    completionRecords: Option[CompletionRecords.Policy] = None,
    operatingContext: Option[GoalPhaseOperatingProfiles.Context] = None,
    managedDevelopment: Option[ManagedDevelopmentRuntime.Policy] = None,
    repositorySyncMainIntegration: Option[String] = None)
  def host(d: GoalPhaseNativeRun.Declaration): Host = Host(d.configuration, d.instances, d.continuations,
    d.input.repositoryIdentity, d.target.root.toString, d.target.localBranch, d.candidatePaths,
    d.validationPolicy.toVector.flatMap(_.checks).filterNot(_.carLint), d.executionProfiles, d.executionOrigin, d.reviewInstallation.map(_.evidence), d.evidencePolicy, d.journalPolicy, d.localPublication, d.commitHygieneMode, d.completionRecords,
    Some(GoalPhaseOperatingProfiles.context(d)), d.managedDevelopment)
  final case class Payload(state: S.State, root: String, branch: String, baseHead: String,
    implementationWorker: Option[String] = None, unrelated: Option[Vector[G.DirtyPath]] = None, implementationWorkers: Option[Vector[String]] = None,
    supersededWork: Option[String] = None, hygiene: Option[CommitHygiene.Record] = None,
    records: Option[CompletionRecords.Plan] = None,
    validationCompilations: Option[Vector[EstimatedValidationExecution.Compilation]] = None,
    candidateContinuation: Option[DelegateTaskCandidateContinuation.Checkpoint] = None,
    repairContinuation: Option[GoalTaskRepairContinuation.Direction] = None,
    delegateRepairContinuation: Option[DelegateTaskRepairContinuation.Direction] = None,
    delegateSemanticContinuation: Option[DelegateTaskSemanticContinuation.Direction] = None,
    delegateReviewContinuation: Option[DelegateTaskReviewContinuation.Direction] = None,
    validationContinuation: Option[GoalTaskValidationContinuation.Direction] = None,
    validationRecovery: Option[DelegateTaskValidationRecovery.Direction] = None,
    validationCaptureReservation: Option[ValidationCaptureReservation] = None,
    managedDependency: Option[GoalPhaseDependencyValidation.ManagedCapture] = None,
    requestReconstruction: Option[DelegateTaskRequestReconstruction.Checkpoint] = None,
    dependencyDelivery: Option[DependencyDevelopmentDelivery.Binding] = None,
    queueActivated: Option[String] = None,
    supplementalOwnedPaths: Option[Vector[String]] = None,
    deliveryContinuations: Option[Vector[DelegateTaskDeliveryContinuation.Admission]] = None,
    includedAi: Option[BoundedWorkIncludedAi.Attempt] = None,
    phaseWorktreeStart: Option[String] = None,
    formatting: Option[FormattingProgress] = None,
    validationSbtIntent: Option[WorkflowSbtCompletion.Intent] = None,
    commitCandidate: Option[RepositorySyncPurpose.Candidate] = None,
    recoveries: Option[Vector[BoundedWorkReconstruction.Recovery]] = None,
    existingChanges: Option[DelegateTask.ExistingChanges] = None,
    terminalValidationResume: Option[StandaloneFixTerminalValidationResume.Direction] = None,
    candidateDerivedCommit: Boolean = false)
  private given Encoder[DelegateTaskCandidateContinuation.Checkpoint] = deriveEncoder
  private given Decoder[DelegateTaskCandidateContinuation.Checkpoint] = deriveDecoder
  private given Encoder[EstimatedValidationExecution.Compilation] = deriveEncoder[EstimatedValidationExecution.Compilation]
    .mapJson(_.mapObject(_.filter { case (key, value) => !Set("workspace", "managed", "observation")(key) || !value.isNull }))
  private given Decoder[EstimatedValidationExecution.Compilation] = Decoder.instance(cursor => for {
    ordinal <- cursor.get[Int]("ordinal")
    tree <- cursor.get[String]("sourceTree")
    observation <- cursor.get[Option[Json]]("observation")
    workspace <- GoalPhaseNativeMetadata.optional[String](cursor, "workspace")
    managed <- cursor.get[Option[WorkflowSbtCompletion.Reference]]("managed")
    _ <- Either.cond(observation.nonEmpty != managed.nonEmpty, (),
      io.circe.DecodingFailure("TestCompile checkpoint requires exactly one observation", cursor.history))
  } yield EstimatedValidationExecution.Compilation(ordinal, tree, observation.getOrElse(Json.Null), workspace, managed))
  private given Encoder[G.DirtyPath] = deriveEncoder
  private given Decoder[G.DirtyPath] = deriveDecoder
  given Encoder[Payload] = Encoder.instance { payload =>
    val fields = Vector(
      "state" -> payload.state.asJson,
      "root" -> payload.root.asJson,
      "branch" -> payload.branch.asJson,
      "baseHead" -> payload.baseHead.asJson,
      "implementationWorker" -> payload.implementationWorker.asJson,
      "unrelated" -> payload.unrelated.asJson,
      "implementationWorkers" -> payload.implementationWorkers.asJson,
      "supersededWork" -> payload.supersededWork.asJson,
      "hygiene" -> payload.hygiene.asJson,
      "records" -> payload.records.asJson,
      "validationCompilations" -> payload.validationCompilations.asJson,
      "candidateContinuation" -> payload.candidateContinuation.asJson,
      "repairContinuation" -> payload.repairContinuation.asJson,
      "delegateRepairContinuation" -> payload.delegateRepairContinuation.asJson,
      "delegateSemanticContinuation" -> payload.delegateSemanticContinuation.asJson,
      "delegateReviewContinuation" -> payload.delegateReviewContinuation.asJson,
      "validationContinuation" -> payload.validationContinuation.asJson,
      "validationRecovery" -> payload.validationRecovery.asJson,
      "validationCaptureReservation" -> payload.validationCaptureReservation.asJson,
      "managedDependency" -> payload.managedDependency.asJson,
      "requestReconstruction" -> payload.requestReconstruction.asJson,
      "dependencyDelivery" -> payload.dependencyDelivery.asJson,
      "queueActivated" -> payload.queueActivated.asJson,
      "supplementalOwnedPaths" -> payload.supplementalOwnedPaths.asJson,
      "deliveryContinuations" -> payload.deliveryContinuations.asJson,
      "includedAi" -> payload.includedAi.asJson,
      "phaseWorktreeStart" -> payload.phaseWorktreeStart.asJson,
      "formatting" -> payload.formatting.asJson,
      "validationSbtIntent" -> payload.validationSbtIntent.asJson,
      "commitCandidate" -> payload.commitCandidate.asJson,
      "recoveries" -> payload.recoveries.asJson,
      "existingChanges" -> payload.existingChanges.asJson,
      "terminalValidationResume" -> payload.terminalValidationResume.asJson,
      "candidateDerivedCommit" -> Option.when(payload.candidateDerivedCommit)(true).asJson)
    Json.fromFields(fields.filterNot { case (key, value) =>
      value.isNull && key != "implementationWorker"
    })
  }
  given Decoder[Payload] = Decoder.instance { cursor =>
    for {
      state <- cursor.get[S.State]("state")
      root <- cursor.get[String]("root")
      branch <- cursor.get[String]("branch")
      baseHead <- cursor.get[String]("baseHead")
      implementationWorker <- cursor.get[Option[String]]("implementationWorker")
      unrelated <- cursor.get[Option[Vector[G.DirtyPath]]]("unrelated")
      implementationWorkers <- cursor.get[Option[Vector[String]]]("implementationWorkers")
      supersededWork <- cursor.get[Option[String]]("supersededWork")
      hygiene <- cursor.get[Option[CommitHygiene.Record]]("hygiene")
      records <- cursor.get[Option[CompletionRecords.Plan]]("records")
      validationCompilations <- cursor.get[Option[Vector[EstimatedValidationExecution.Compilation]]]("validationCompilations")
      candidateContinuation <- cursor.get[Option[DelegateTaskCandidateContinuation.Checkpoint]]("candidateContinuation")
      repairContinuation <- cursor.get[Option[GoalTaskRepairContinuation.Direction]]("repairContinuation")
      delegateRepairContinuation <- cursor.get[Option[DelegateTaskRepairContinuation.Direction]]("delegateRepairContinuation")
      delegateSemanticContinuation <- cursor.get[Option[DelegateTaskSemanticContinuation.Direction]]("delegateSemanticContinuation")
      delegateReviewContinuation <- cursor.get[Option[DelegateTaskReviewContinuation.Direction]]("delegateReviewContinuation")
      validationContinuation <- cursor.get[Option[GoalTaskValidationContinuation.Direction]]("validationContinuation")
      validationRecovery <- cursor.get[Option[DelegateTaskValidationRecovery.Direction]]("validationRecovery")
      validationCaptureReservation <- cursor.get[Option[ValidationCaptureReservation]]("validationCaptureReservation")
      managedDependency <- cursor.get[Option[GoalPhaseDependencyValidation.ManagedCapture]]("managedDependency")
      requestReconstruction <- cursor.get[Option[DelegateTaskRequestReconstruction.Checkpoint]]("requestReconstruction")
      dependencyDelivery <- cursor.get[Option[DependencyDevelopmentDelivery.Binding]]("dependencyDelivery")
      queueActivated <- cursor.get[Option[String]]("queueActivated")
      supplementalOwnedPaths <- cursor.get[Option[Vector[String]]]("supplementalOwnedPaths")
      deliveryContinuations <- cursor.get[Option[Vector[DelegateTaskDeliveryContinuation.Admission]]]("deliveryContinuations")
      includedAi <- cursor.get[Option[BoundedWorkIncludedAi.Attempt]]("includedAi")
      phaseWorktreeStart <- cursor.get[Option[String]]("phaseWorktreeStart")
      formatting <- cursor.get[Option[FormattingProgress]]("formatting")
      validationSbtIntent <- cursor.get[Option[WorkflowSbtCompletion.Intent]]("validationSbtIntent")
      commitCandidate <- cursor.get[Option[RepositorySyncPurpose.Candidate]]("commitCandidate")
      recoveries <- cursor.get[Option[Vector[BoundedWorkReconstruction.Recovery]]]("recoveries")
      existingChanges <- cursor.get[Option[DelegateTask.ExistingChanges]]("existingChanges")
      terminalvalidationresume <- GoalPhaseNativeMetadata.optional[StandaloneFixTerminalValidationResume.Direction](cursor, "terminalValidationResume")
      candidateselection <- GoalPhaseNativeMetadata.optional[Boolean](cursor, "candidateDerivedCommit")
      _ <- Either.cond(candidateselection.isEmpty || (candidateselection.contains(true) &&
        state.input.commitSelection.isEmpty && state.candidate.exists(c => c.paths.nonEmpty &&
          GS.literalPathsC(c.paths, state.input.ownedPaths).isSuccess)), (),
        io.circe.DecodingFailure("Candidate-derived commit requires an ordinary accepted finite path selection", cursor.history))
    } yield Payload(
      state, root, branch,
      baseHead, implementationWorker, unrelated,
      implementationWorkers, supersededWork, hygiene,
      records, validationCompilations, candidateContinuation,
      repairContinuation, delegateRepairContinuation, delegateSemanticContinuation,
      delegateReviewContinuation, validationContinuation, validationRecovery,
      validationCaptureReservation, managedDependency, requestReconstruction,
      dependencyDelivery, queueActivated, supplementalOwnedPaths,
      deliveryContinuations, includedAi, phaseWorktreeStart,
      formatting, validationSbtIntent, commitCandidate, recoveries, existingChanges, terminalvalidationresume,
      candidateselection.contains(true))
  }


  def afterCompletedRepair(payload: Payload, completed: S.State): S.State = {
    val current = payload.state
    // Keep the original window in the already-admitted checkpoint until the
    // Repair completes. This also covers checkpoints saved by older versions.
    if (completed.automaticCount <= current.automaticCount || current.repairControl.stop.isEmpty) completed
    else {
      val target = payload.delegateRepairContinuation.filter(_.choice == "ContinueRepair").map(_.target)
        .orElse(payload.repairContinuation.filter(_.choice == "ContinueRepair").map(_.target))
      val acknowledged = target.exists { value =>
        val state = value.hcursor.downField("business").downField("state")
        state.get[Long]("generation").contains(current.generation) &&
          state.get[Int]("automaticCount").contains(current.automaticCount) &&
          state.get[GoalPhaseRuntimeRepairControl.Context]("repairControl").contains(current.repairControl)
      }
      if (acknowledged) completed.copy(repairControl = completed.repairControl.renewed) else completed
    }
  }

  def managedInventoryAllows(payload: Payload, path: String): Boolean =
    payload.supplementalOwnedPaths.forall { paths =>
      paths.contains(path) || !paths.exists(owner => path.startsWith(owner + "/")) ||
        S.owned(path, payload.state.input.ownedPaths.filterNot(paths.contains))
    }
}

/** Decides whether a bounded Session can continue from its last readable
  * checkpoint. GoalTask, DelegateTask and both Standalone Fix entries keep the
  * same checkpoints, so one classification covers them.
  */
private[smworkflow] object BoundedWorkReconstruction {
  private given Encoder[WR.Effort] = deriveEncoder
  private given Decoder[WR.Effort] = deriveDecoder
  /** One recovery. saved is the revision that continues from verified. */
  final case class Recovery(verified: Long, damaged: Vector[Long], saved: Long, scope: String, response: String,
    effort: WR.Effort)
  object Recovery {
    given Encoder[Recovery] = deriveEncoder
    given Decoder[Recovery] = deriveDecoder
  }
  /** What the lost checkpoint can hold. Transition: a result that the owner computes, collects or observes
    * again from the readable checkpoint. Capture: a candidate that is staged again. Completion: the
    * application of a retained semantic result. Commit: a commit that Git may prove. */
  enum Loss { case Transition, Capture, Completion, Commit, Uncertain, Unsupported }

  val stateCause = "standalone-state:"
  val issuedCause = "standalone-issued:"
  val completedCause = "standalone-completed:"
  /** An owner saves an intent before each effect. These stages therefore end in a
    * checkpoint that starts nothing by itself. */
  private val _transition_stages = Set("Assess", "Inspect", "AdmissionBlocked", "Wait", "Human", "AwaitResult",
    "ResultReceived", "ReturnReady", "PublicationWait", "Completed", "DependencyChangeRequired")
  private val _capture_stages = Set("FormattingComplete", "CandidateIntent", "SelectedValidationCandidateIntent",
    "CandidateContinuationIntent")
  private val _commit_stages = Set("CommitReady", "CommitIntent", "CommitUnknown", "CommitFailed")

  /** The checkpoint that the current entry needs. Other causes have their own owners. */
  def needed(current: InstanceRecord): Option[Long] = {
    val cause = current.causation.value
    if (cause.startsWith(stateCause)) Some(current.revision.value)
    else if (cause.startsWith(completedCause)) cause.stripPrefix(completedCause).takeWhile(_ != ':').toLongOption
    else None
  }
  /** The revision at which the owner first saved this unchanged checkpoint. */
  def original(payload: BoundedWorkRuntime.Payload, revision: Long): Long =
    payload.recoveries.toVector.flatten.reverseIterator.foldLeft(revision)((at, value) =>
      if (value.saved == at) value.verified else at)

  /** later holds every entry after the readable checkpoint, in order. */
  def loss(payload: BoundedWorkRuntime.Payload, verified: Long, later: Vector[HistoryEntry]): Loss = {
    val causes = later.map(_.causation.value)
    causes match {
      case Vector(state) if state.startsWith(stateCause) => _stage_loss(payload)
      case Vector(issued, completed, state) if issued.startsWith(issuedCause) &&
          completed.startsWith(completedCause + verified + ":") && state.startsWith(stateCause) => Loss.Completion
      case _ if causes.count(_.startsWith(stateCause)) > 1 => Loss.Uncertain
      case _ => Loss.Unsupported
    }
  }
  private def _stage_loss(payload: BoundedWorkRuntime.Payload): Loss = {
    val stage = payload.state.stage
    if (_transition_stages(stage) || Set("ValidationIntent", "ValidationPreparationIntent")(stage) &&
        payload.validationSbtIntent.nonEmpty) Loss.Transition
    else if (_capture_stages(stage)) Loss.Capture
    else if (_commit_stages(stage)) Loss.Commit
    else Loss.Uncertain
  }

  /** The checkpoint to continue from. A candidate that was already formatted is
    * captured from its completed formatting, and a proven commit is only observed. */
  def resumed(payload: BoundedWorkRuntime.Payload, loss: Loss): BoundedWorkRuntime.Payload = {
    def _staged_(stage: String): BoundedWorkRuntime.Payload = payload.copy(state = payload.state.copy(stage = stage))
    loss match {
      case Loss.Capture if payload.state.stage == "CandidateIntent" && payload.formatting.nonEmpty => _staged_("FormattingComplete")
      case Loss.Commit if payload.state.stage == "CommitReady" => _staged_("CommitIntent")
      case _ => payload
    }
  }

  /** The current unit, or the whole request after the last unit. */
  def scope(state: S.State): String =
    TaskComposition.active(state).fold(_whole(state))(unit => _unit(unit.identity))
  private def _unit(identity: String): String = "unit " + identity
  private def _whole(state: S.State): String = "request " + state.input.requestIdentity

  /** Every unit needs its checks. The whole request also keeps its integrated
    * checks, review and commit, or the return of a requester. */
  def assess(session: String, payload: BoundedWorkRuntime.Payload, lost: Long, loss: Loss): WR.Assessment = {
    val state = payload.state
    val units = TaskComposition.ordered(state.input)
    val finished = state.finishedUnits.getOrElse(Vector.empty)
    val requester = state.input.delegation.exists(_.role == "requester")
    val whole = if (requester) Vector(WR.Proof.Closure) else Vector(WR.Proof.Check) ++
      Option.when(_reviewed(state))(WR.Proof.Review) ++
      Option.when(state.input.task.nonEmpty || state.input.commitSelection.nonEmpty)(WR.Proof.Commit)
    val obligations = units.map(unit => WR.Obligation(_unit(unit.identity), _unit(unit.identity),
      unit.dependencies.map(_unit), Vector(WR.Proof.Check), Some(finished.exists(_.identity == unit.identity)))) :+
      WR.Obligation(_whole(state), _whole(state), units.map(unit => _unit(unit.identity)), whole, None)
    val current = scope(state)
    val reference = ContextReference(session + ":" + stateCause + lost, "1")
    val proof = if (requester) WR.Proof.Closure
      else if (current != _whole(state)) WR.Proof.Check
      else if (_commit_stages(state.stage)) WR.Proof.Commit
      else if (state.stage == "Review" && _reviewed(state)) WR.Proof.Review
      else WR.Proof.Check
    val fact = loss match {
      case Loss.Uncertain => Some(WR.FactState.Uncertain)
      case Loss.Transition | Loss.Completion => None
      case _ => Some(WR.FactState.Lost)
    }
    WR.assess(obligations, finished.map(value => WR.Fact(_unit(value.identity), WR.Proof.Check, WR.FactState.Verified,
      value.result)) ++ fact.map(WR.Fact(current, proof, _, reference)),
      Option.when(state.findings.nonEmpty)("Findings to keep: " + state.findings.size).toVector,
      works = Map(current -> WR.Work.Candidate))
  }
  private def _reviewed(state: S.State): Boolean = state.input.reviewRequired || state.input.task.nonEmpty

  /** Only a new candidate runs checks again. A recovery whose saved checkpoint is
    * still the last readable one made no progress. */
  def conditions(payload: BoundedWorkRuntime.Payload, verified: Long, damaged: Vector[Long], loss: Loss,
    committed: Boolean): WR.Conditions = {
    val state = payload.state
    val current = scope(state)
    val former = payload.recoveries.getOrElse(Vector.empty)
    WR.Conditions(current, WR.Effort(0, if (loss == Loss.Capture) state.selected.size else 0, 0),
      WR.Effort(1, state.selected.size, if (_reviewed(state)) 1 else 0),
      damaged.map(revision => "record " + revision + " (" + stateCause.stripSuffix(":") + ")"),
      former.filter(_.scope == current).map(_.effort), repeated = former.lastOption.exists(_.saved == verified),
      proven = Set(Loss.Transition, Loss.Completion)(loss) || loss == Loss.Commit && committed,
      supported = loss != Loss.Unsupported)
  }
}

/** Standalone business ownership over canonical CNCF persistence and execution.
  * No Phase Start, Plan, Step acceptance, commit or private command driver.
  * @since   Oct. 26, 2026
  *  version Oct. 28, 2026
  *  version Nov. 30, 2026
  * @version Dec. 30, 2026
  */
private[smworkflow] object StandaloneFixNativeRun extends BoundedWorkNativeRun(false) {
  type Host = BoundedWorkRuntime.Host
  val Host = BoundedWorkRuntime.Host
  type Payload = BoundedWorkRuntime.Payload
  val Payload = BoundedWorkRuntime.Payload
  def host(d: GoalPhaseNativeRun.Declaration): Host = BoundedWorkRuntime.host(d)
}
private[smworkflow] object GoalTaskNativeRun extends BoundedWorkNativeRun(true)
private[smworkflow] object DelegateTaskNativeRun extends BoundedWorkNativeRun(true, true)

/** Bounded entries share one native owner; only executing roles use its typed executor. */
private[smworkflow] class BoundedWorkNativeRun(val task: Boolean, val delegation: Boolean = false) {
  import BoundedWorkRuntime.*
  import BoundedWorkRuntime.given
  val entry = if (delegation) "DelegateTask" else if (task) "GoalTask" else "StandaloneFix"
  val wire = if (delegation) "delegate-task" else if (task) "goal-task" else "standalone-fix"
  val startOperation = StateMachineOperationIdentity(entry + "Service", "start" + entry)
  val reviewStartOperation = StateMachineOperationIdentity("StandaloneFixService", "startStandaloneReviewFix")
  val reviewedCommitStartOperation = StateMachineOperationIdentity("StandaloneFixService", "startReviewedCommit")
  val directCommitStartOperation = StateMachineOperationIdentity("StandaloneFixService", "startDirectCommit")
  val advanceOperation = StateMachineOperationIdentity(entry + "Service", "advance" + entry)
  val completionOperation = StateMachineOperationIdentity(entry + "Service", "submit" + entry + "WorkResult")
  val closingType = StateMachineResultTypeReference(entry + "View")
  def codec[A: Encoder: Decoder](identity: String): WorkflowResultJsonV1.PayloadCodec[A] =
    new WorkflowResultJsonV1.PayloadCodec[A] {
      val typeIdentity = identity
      def encode(value: A) = Json.obj("schemaVersion" -> Json.fromString(("sm-workflow." + wire + ".v1")), "payload" -> value.asJson)
      def decode(value: Json): Either[String, A] = for {
        version <- value.hcursor.get[String]("schemaVersion").left.map(_.message)
        _ <- Either.cond(version == ("sm-workflow." + wire + ".v1"), (), "Standalone schema differs")
        payload <- value.hcursor.get[A]("payload").left.map(_.message)
      } yield payload
    }
  lazy val stateCodec = codec[Payload](entry + "NativeState")
  lazy val inputCodec = codec[S.Work](entry + "WorkRequest")
  lazy val resultCodec = codec[S.Result](entry + "WorkResult")
  private def terminal(stage: String): Boolean = if (delegation) DelegateTask.terminal(stage) else if (task) Set("Completed", "NoChange")(stage) else Set("Accepted", "NoChange", "Completed", "NotCommitted")(stage)
  private def reference(id: String, revision: Long) = WorkflowMechanicalTransition.Reference(id + ":standalone-state:" + revision, "1")
  private def empty = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
  def storageC(h: Host, definition: DefinitionBinding, core: ActionCall.Core): Consequence[WorkflowComponentStorage] =
    WorkflowComponentStorage.bindC(ComponentCreate(core.component.get.subsystem.get, ComponentOrigin.Builtin),
      SmWorkflowComponent.componentId, h.configuration, Vector(definition), h.instances, h.continuations)
  def history(from: InstanceRecord, cause: String, accepted: Boolean = false): HistoryEntry =
    HistoryEntry(HistorySequence(from.history.size.toLong + 1), from.revision.next, if (accepted) Lifecycle.Completed else Lifecycle.Active,
      if (accepted) None else Some(ProgressionReference(if (task) "task.Running" else "fix.Running")), from.correlation,
      CausationReference(cause), from.derivedCompositeOccurrence, from.committedPredecessor, None)
  private def recordPaths(h: Host, payload: Payload): Vector[String] = if (!task || payload.state.input.delegation.exists(_.role == "requester")) Vector.empty
    else CompletionRecords.selected(h.completionRecords, wire, payload.state.input.requestIdentity)
  // Attachment-only adoption does not finish managed requester integration.
  // Its existing Advance owner still observes the explicit consumer result and
  // hands the original pending A Request back to the caller.
  private def managedIntegrationPending(h: Host, payload: Payload): Boolean = delegation &&
    payload.state.stage == "Adopted" && DelegateTask.requester(payload.state.input) &&
    (payload.managedDependency.exists(_.edge.machineLocalJar.nonEmpty) || h.managedDevelopment.exists(_.dependencyWorkEdge.nonEmpty))
  private def closureComplete(h: Host, payload: Payload): Boolean = terminal(payload.state.stage) &&
    !managedIntegrationPending(h, payload) &&
    !(payload.state.stage == "NoChange" && recordPaths(h, payload).nonEmpty && payload.records.isEmpty)
  def saveC(h: Host, storage: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[InstanceRecord] = for {
    projection <- if (closureComplete(h, payload)) recordEvidenceObservedC(h, core,
      from.identity.value, from.revision.next.value,
      Json.obj("state" -> payload.state.asJson, "workflowRevision" -> Json.fromLong(from.revision.next.value)),
      "completion", if (payload.state.stage == "NotCommitted") "failed" else "passed").map(Some(_))
      else Consequence.success(None)
    selected = projection.fold(payload)(p => payload.copy(state = payload.state.copy(
      evidenceReferences = (payload.state.evidenceReferences ++ p.references).distinct, projectionWarning = p.warning)))
    mechanical <- storage.bindMechanicalC(advanceOperation, stateCodec)
    saved <- mechanical.executeC(WorkflowMechanicalTransition.Intent(h.configuration,
      reference(from.identity.value, from.revision.next.value), from, from.revision,
      history(from, "standalone-state:" + from.revision.next.value, closureComplete(h, payload)),
      TypedValue(stateCodec.typeIdentity, selected)), empty)(using core.executionContext)
    next = saved.receipt.next
    _ <- if (next.lifecycle == Lifecycle.Completed && next.suspension.isEmpty && next.currentProgression.isEmpty)
      ManagedDevelopmentRuntime.releaseRegisteredWorktreeC(core, h.managedDevelopment, payload.root,
        "standalone:" + next.identity.value, next.identity.value + "@" + next.revision.value.toString + ":" + next.causation.value)
      else Consequence.unit
  } yield next
  def loadPayloadC(storage: WorkflowComponentStorage, id: String, revision: Long,
    core: ActionCall.Core): Consequence[Payload] = for {
    payload <- loadCheckpointC(storage, id, revision, core)
    state <- hydrateStateC(payload.state, id, core, Some(payload))
  } yield payload.copy(state = state)

  /** Historical direction checks compare native wire references. Only consumers of the
    * actual selected checks need to reopen their associated capture files. */
  private[admission] def loadCheckpointC(storage: WorkflowComponentStorage, id: String, revision: Long,
    core: ActionCall.Core): Consequence[Payload] = for {
    port <- storage.bindMechanicalC(advanceOperation, stateCodec)
    saved <- port.loadRetainedC(reference(id, revision))(using core.executionContext)
    payload <- saved.map(x => Consequence.success(x.receipt.payload.value))
      .getOrElse(invalid("Current frontier has no canonical standalone checkpoint"))
  } yield payload

  /** Reopen only the owning destination's exact File references before any
    * behavioral or diagnostic use. Historic work input remains canonically
    * compact when encoded, even though its runtime view is hydrated. */
  private[admission] def hydrateStateC(state: S.State, session: String, core: ActionCall.Core,
    payload: Option[Payload] = None): Consequence[S.State] = {
    val limits = org.goldenport.cncf.resource.ResourceReadLimits(WorkflowSbtCapture.maximumArtifactBytes)
    state.receipts.foldLeft(Consequence.success(Vector.empty[RepositorySyncNativeMergeValidation.Receipt])) { (prior, receipt) => for {
      values <- prior
      hydrated <- receipt.externalCapture match {
        case None => Consequence.success(receipt)
        case Some(ref) => for {
          _ <- admitCaptureC(state, session, core, payload, receipt.identity, ref)
          result <- RepositorySyncNativeMergeValidation.hydrateExternalC(core, receipt, ref.association, limits)
        } yield result
      }
    } yield values :+ hydrated }.map(receipts => state.copy(receipts = receipts))
  }

  private[admission] def admitCaptureC(state: S.State, session: String, core: ActionCall.Core,
    payload: Option[Payload], check: String, ref: WorkflowSbtCapture.ExternalReference): Consequence[Unit] = {
    val association = ref.association
    // The retained candidate owns the bytes even after source reconstruction.
    if (delegation && ref.workspace == "sm-workflow-validation-artifacts" &&
        core.component.exists(_.core.instanceId.canonicalKey == association.component) && association.session == session &&
        association.participant == state.participant && association.check == check &&
        state.selected.exists(c => c.identity == check && c.ordinal == association.ordinal) &&
        state.candidate.exists(c => c.head == association.baseHead && c.tree == association.candidateTree) &&
        payload.forall(p => p.root == association.root && p.branch == association.branch)) Consequence.unit
    else invalid("External capture crosses its native owner, Session, check or candidate")
  }

  /** The last readable checkpoint of an active Session only selects its host.
    * Advance then recovers the Session or returns the original refusal. */
  private def _earlier_payload_c(storage: WorkflowComponentStorage, id: String,
    core: ActionCall.Core): Consequence[Option[Payload]] = for {
    context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(id))
    selected = core.copy(executionContext = context)
    instances <- storage.bindInstancesC()(using context)
    current <- instances.loadC(InstanceIdentity(id))(using context)
    payload = current.filter(value => value.lifecycle == Lifecycle.Active && value.suspension.isEmpty &&
      BoundedWorkReconstruction.needed(value).nonEmpty).flatMap(_.history.reverseIterator
      .filter(_.causation.value.startsWith(BoundedWorkReconstruction.stateCause))
      .map(entry => loadPayloadC(storage, id, entry.revision.value, selected).toOption).collectFirst { case Some(value) => value })
    _ <- payload.fold(Consequence.unit)(value => GoalPhaseParticipantAdmission.admitC(value.state.participant, context))
  } yield payload
  private def _or_earlier_c[A](actual: Consequence[A], storage: WorkflowComponentStorage, id: String,
    core: ActionCall.Core)(select: Payload => A): Consequence[A] =
    if (GoalPhaseObligationReconstruction.undecodable(actual))
      _earlier_payload_c(storage, id, core).toOption.flatten.fold(actual)(value => Consequence.success(select(value)))
    else actual

  /** Recompose a standard host from its actual native input, without selecting
    * a new Task/Phase or requiring a globally configured business request.
    */
  private[admission] def retainedInputC(storage: WorkflowComponentStorage, id: String,
    core: ActionCall.Core): Consequence[S.Input] =
    _or_earlier_c(_current_input_c(storage, id, core), storage, id, core)(_.state.input)
  private def _current_input_c(storage: WorkflowComponentStorage, id: String,
    core: ActionCall.Core): Consequence[S.Input] = for {
    context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(id))
    selected = core.copy(executionContext = context)
    instances <- storage.bindInstancesC()(using context)
    current <- instances.loadC(InstanceIdentity(id))(using context).flatMap(
      _.map(Consequence.success).getOrElse(invalid("Session has no retained bounded work")))
    _ <- WorkflowForceClosure.requireOpenC(current)
    input <- current.suspension match {
      case Some(suspension) => for {
        issued <- storage.bindIssuedC(completionOperation, inputCodec)
        work <- issued.loadC(ContinuationIdentity(suspension.continuationIdentity.value))(using context)
          .flatMap(_.map(Consequence.success).getOrElse(invalid("Retained bounded work input is absent")))
        value <- NativeWorkflowOperationOutput.workInputC(work)
      } yield value.state.input
      case None if delegation && current.causation.value.startsWith(DelegateTaskScopeCorrection.resumeCause) =>
        DelegateTaskScopeCorrection.retainedInputC(storage, current, selected)
      case None if task && !delegation && current.causation.value.startsWith(GoalTaskScopeCorrection.resumeCause) =>
        GoalTaskScopeCorrection.retainedInputC(storage, current, selected)
      case None if task && current.causation.value.startsWith(GoalTaskMalformedIssuedWorkRecovery.resumeCause) =>
        GoalTaskMalformedIssuedWorkRecovery.retainedInputC(storage, current, selected)
      case None =>
        val revision = if (current.causation.value.startsWith("standalone-completed:"))
          scala.util.Try(current.causation.value.stripPrefix("standalone-completed:").takeWhile(_ != ':').toLong).toOption
        else Some(current.revision.value)
        revision.map(value => loadPayloadC(storage, id, value, selected).map(_.state.input))
          .getOrElse(invalid("Retained bounded work revision is malformed"))
    }
  } yield input

  /** Recover the actual retained source before composing a host. Reading pending
    * WorkOrder input avoids assuming an adjacent checkpoint after supersession. */
  private[admission] def retainedPayloadC(storage: WorkflowComponentStorage, id: String,
    core: ActionCall.Core): Consequence[Payload] =
    _or_earlier_c(currentPayloadC(storage, id, core), storage, id, core)(identity)
  /** The current checkpoint without a substitute, for callers that act on it. */
  private[admission] def currentPayloadC(storage: WorkflowComponentStorage, id: String,
    core: ActionCall.Core): Consequence[Payload] = for {
    context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(id))
    selected = core.copy(executionContext = context)
    instances <- storage.bindInstancesC()(using context)
    current <- instances.loadC(InstanceIdentity(id))(using context).flatMap(
      _.map(Consequence.success).getOrElse(invalid("Session has no retained bounded source")))
    _ <- WorkflowForceClosure.requireOpenC(current)
    payload <- current.suspension match {
      case Some(suspension) => for {
        issued <- storage.bindIssuedC(completionOperation, inputCodec)
        work <- issued.loadC(ContinuationIdentity(suspension.continuationIdentity.value))(using context)
          .flatMap(_.map(Consequence.success).getOrElse(invalid("Pending bounded WorkOrder is absent")))
        input <- NativeWorkflowOperationOutput.workInputC(work)
        revision <- input.sourceRevision.toLongOption.map(Consequence.success)
          .getOrElse(invalid("Pending bounded source revision is invalid"))
        value <- loadPayloadC(storage, id, revision, selected)
      } yield value
      case None if delegation && current.causation.value.startsWith(DelegateTaskScopeCorrection.resumeCause) =>
        DelegateTaskScopeCorrection.retainedPayloadC(storage, current, selected)
      case None if task && !delegation && current.causation.value.startsWith(GoalTaskScopeCorrection.resumeCause) =>
        GoalTaskScopeCorrection.retainedPayloadC(storage, current, selected)
      case None if task && current.causation.value.startsWith(GoalTaskMalformedIssuedWorkRecovery.resumeCause) =>
        GoalTaskMalformedIssuedWorkRecovery.retainedPayloadC(storage, current, selected)
      case None =>
        val revision = if (current.causation.value.startsWith("standalone-completed:"))
          current.causation.value.stripPrefix("standalone-completed:").takeWhile(_ != ':').toLongOption
        else Some(current.revision.value)
        revision.map(r => loadPayloadC(storage, id, r, selected))
          .getOrElse(invalid("Bounded completion source revision is invalid"))
    }
    _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, context)
  } yield payload

  /** Semantic intent only; the configured runtime owns concrete profile selection. */
  private[admission] def _classification_c(input: S.Input, stage: String): Consequence[GoalPhaseWorkClassification.Classification] = {
    import GoalPhaseWorkClassification.*
    if (input == null || !(if (input.kind == S.compatibilityReviewKind) stage == "Review"
        else Set("Implement", "Repair", "Review", "DeliveryAcceptance")(stage) && Set("code", "documentation")(input.kind)))
      invalid("Fresh work has no supported semantic classification")
    else {
      val defaultkind = if (stage == "Review") Kind.REVIEW else if (input.kind == "code") Kind.CODING else Kind.DESIGN
      val fallback = Classification(defaultkind, Complexity.STANDARD, Domain.PROGRAMMING, Footprint.SMALL)
      Consequence.success(input.workClassification.fold(fallback) { work => stage match {
        case "Implement" => work.implementation
        case "Repair" => work.repair
        case "Review" => work.review
        case _ => fallback
      }})
    }
  }

  private[admission] def executionRequirementC(input: S.Input, stage: String,
    deliveryReevaluation: Boolean = false): Consequence[ExecutionRequirement] = for {
    classification <- _classification_c(input, if (deliveryReevaluation) "Review" else stage)
    required <- _required_c(stage)
    requirement <- classification.requirementC(
      ExecutionRequirement(Vector(CapabilityRequirement(required.identity.capability)), RiskLevel("SOURCE_IMPLEMENTATION"),
        ReasoningLevel.Standard, stage == "Review" || deliveryReevaluation))
  } yield requirement

  /** Executing Starts must support repair/implementation and possible independent review.
    * Requesters admit complete metadata and optional paired configuration only.
    * Resolve classes without manufacturing an issued WorkOrder or execution observation.
    */
  private[admission] def preflightExecutionC(input: S.Input, profiles: Option[WorkflowExecutionProfileMapping],
    origin: Option[GoalPhaseNativeExecution.Origin]): Consequence[Unit] = if (delegation && DelegateTask.requester(input))
    DelegateTask.requesterInputC(input).flatMap(_ => GoalPhaseNativeExecution.validatePairC(profiles, origin))
    else if (input.kind == "validation")
    S.inputC(input).flatMap(_ => GoalPhaseNativeExecution.validatePairC(profiles, origin))
    else for {
    _ <- GoalPhaseNativeExecution.validatePairC(profiles, origin)
    mapping <- profiles.map(Consequence.success).getOrElse(invalid("New Start requires execution profiles and origin"))
    current <- origin.map(Consequence.success).getOrElse(invalid("New Start requires execution profiles and origin"))
    implementation <- if (input.kind == S.compatibilityReviewKind) Consequence.success(Option.empty[ExecutionRequirement])
      else executionRequirementC(input, if (task) "Implement" else "Repair").map(Some(_))
    review <- executionRequirementC(input, "Review")
    _ <- implementation.fold(Consequence.unit)(r => mapping.resolveClassC(r.reasoningClass.get).map(_ => ()))
    _ <- mapping.resolveClassC(review.reasoningClass.get)
    _ <- implementation.fold(Consequence.unit)(r => mapping.resolveC(r, current.current, current.preference).map(_ => ()))
    _ <- mapping.resolveC(review, current.current, current.preference)
  } yield ()

  private[admission] def _operating_context_c(h: Host, core: Option[ActionCall.Core] = None):
    Consequence[GoalPhaseOperatingProfiles.Context] = for {
    _ <- if (h != null && h.operatingContext != null) Consequence.unit else invalid("Host operating context is absent")
    configured = h.operatingContext.getOrElse(GoalPhaseOperatingProfiles.Context(executionProfiles = h.profiles, executionOrigin = h.origin))
    context = core.fold(configured)(GoalPhaseOperatingProfiles.runtimeDefaults(configured, _))
    _ <- GoalPhaseOperatingProfiles.validateContextC(context)
    _ <- if (context.executionProfiles == h.profiles && context.executionOrigin == h.origin) Consequence.unit
      else invalid("Host concrete and operating execution inputs differ")
  } yield context

  private def _execution_ready_c(context: GoalPhaseOperatingProfiles.Context): Consequence[Unit] = for {
    execution <- GoalPhaseOperatingProfiles.forIssueC(context, None)
    _ <- if ((execution.selection.identity == GoalPhaseOperatingProfiles.standard && context.dispatchPolicy.nonEmpty &&
        context.logicalOrigin.orElse(context.executionOrigin.map(_.current.contextIdentity)).nonEmpty) ||
        (execution.profiles.nonEmpty && execution.origin.nonEmpty)) Consequence.unit
      else invalid("Task execution requires actual logical origin and standard dispatch policy or full concrete profiles and origin")
  } yield ()

  /** Requesters dispatch the admitted input; only destinations preflight semantic execution. */
  private[admission] def _preflight_execution_c(input: S.Input, h: Host, core: Option[ActionCall.Core] = None): Consequence[Unit] =
    if (input.kind == "validation") preflightExecutionC(input, h.profiles, h.origin)
    else for {
      _ <- S.inputC(input)
      context <- _operating_context_c(h, core)
      _ <- if (!task && context.dispatchPolicy.isEmpty) preflightExecutionC(input, h.profiles, h.origin)
      else if (input.delegation.exists(_.role == "requester")) Consequence.unit else for {
        _ <- _execution_ready_c(context)
        stages = if (input.kind == S.compatibilityReviewKind) Vector("Review")
          else if (task) Vector("Implement", "Repair", "Review", "DeliveryAcceptance") else Vector("Repair", "Review")
        _ <- stages.foldLeft(Consequence.unit) { (prior, stage) => prior.flatMap { _ => for {
          requirement <- executionRequirementC(input, stage)
          classification <- _classification_c(input, stage)
          _ <- GoalPhaseOperatingProfiles.captureFreshC(context, stage, Some(classification), requirement, None, stage == "Review")
        } yield () } }
      } yield ()
    } yield ()

  /** Called solely for a fresh executing row, retaining requirement and capture atomically. */
  private[admission] def _bind_fresh_task_c(work: WorkflowInteraction[S.Work, Nothing], h: Host, payload: Payload,
    core: Option[ActionCall.Core] = None):
    Consequence[WorkflowInteraction[S.Work, Nothing]] = for {
    order <- work.current match {
      case order: WorkflowContinuation.WorkOrder[S.Work] => Consequence.success(order)
      case _ => invalid("Fresh Task capture requires its actual WorkOrder")
    }
    input <- order.request.input.map(i => Consequence.success(i.value)).getOrElse(invalid("Fresh Task input is absent"))
    _ <- if (input.operatingProfile != null && input.operatingProfile.isEmpty && input.state.input.task.nonEmpty == task &&
        !input.state.input.delegation.exists(_.role == "requester")) Consequence.unit else invalid("Already issued or dispatch-only work cannot be selected")
    _ <- S.inputC(input.state.input)
    context <- _operating_context_c(h, core)
    _ <- _execution_ready_c(context)
    classification <- _classification_c(input.state.input, if (input.deliveryReevaluation.nonEmpty) "Review" else input.kind)
    selected <- GoalPhaseOperatingProfiles.captureFreshC(context, input.kind, Some(classification), order.requirement, None,
      input.kind == "Review" || input.deliveryReevaluation.nonEmpty)
    profile <- if (!task && selected._2.dispatchDecision.nonEmpty) core.map { current => for {
      _ <- implementationFreshC(payload, current)
      observed <- G.observeC(current)
      root <- ManagedDevelopmentRuntime.workspaceRootC(current, "sm-workflow-repository")
      _ <- if (root == payload.root) Consequence.unit else invalid("FIX File workspace crosses the admitted repository")
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      source <- ManagedDevelopmentRuntime.sourceContentsC(observed, name => for {
        path <- WorkspaceFilePath.parseC(name)
        actual <- WorkflowFileExecution.readBytesC(current, FileTarget(workspace), path, FileRepresentation.Identity)
        _ <- if (actual.target == FileTarget(workspace) && actual.path == path && actual.representation == FileRepresentation.Identity)
          Consequence.unit else invalid("FIX File observation crosses its admitted source")
      } yield actual.bytes)
      index <- G.indexTreeC(current)
      after <- G.observeC(current)
      indexAfter <- G.indexTreeC(current)
      _ <- if (after == observed && indexAfter == index) Consequence.unit else invalid("FIX source changed while capturing its bytes")
    } yield selected._2.copy(fixWorkspace = Some(GoalPhaseOperatingProfiles.FixWorkspace(payload.branch, index, source)))
    }.getOrElse(invalid("FIX capture requires its actual workspace")) else Consequence.success(selected._2)
    captured <- _task_dispatch_work_c(input.copy(operatingProfile = Some(profile)), order.request.continuationId, payload)
    resolved <- _resolve_fresh_task_caller_c(captured, core)
  } yield work.copy(current = order.copy(requirement = selected._1,
    request = order.request.copy(input = order.request.input.map(_.copy(value = resolved)))))

  private def _resolve_fresh_task_caller_c(work: S.Work, core: Option[ActionCall.Core]): Consequence[S.Work] = {
    val selection = for {
      current <- core
      profile <- work.operatingProfile
      scope <- profile.workScope
      fallback <- profile.dispatchDecision.filter(_.transport == "codex")
    } yield (current, profile, scope, fallback)
    selection.fold(Consequence.success(work)) { (current, profile, scope, fallback) =>
      WorkflowAiDispatch.resolveFreshCallerC(current, scope, fallback).map { decision =>
        work.copy(operatingProfile = Some(profile.copy(dispatchDecision = Some(decision))))
      }
    }
  }

  private def _task_dispatch_work_c(work: S.Work, continuation: ContinuationIdentity, payload: Payload): Consequence[S.Work] =
    work.operatingProfile.filter(_.dispatchDecision.nonEmpty) match {
      case None => Consequence.success(work)
      case Some(profile) => for {
        _ <- if (continuation.value.nonEmpty && work.state.input.task.nonEmpty == task && work.state.input == payload.state.input &&
            work.state.candidate == payload.state.candidate &&
            (work.kind == "Repair" || work.state.candidate.forall(_.head == payload.baseHead))) Consequence.unit
          else invalid("Task dispatch scope differs from its retained source")
        _ <- GitObjectId.parseC(payload.baseHead)
        root <- scala.util.Try(java.nio.file.Path.of(payload.root)).toOption.map(Consequence.success)
          .getOrElse(invalid("Task dispatch scope has an invalid workspace"))
        _ <- if (root.isAbsolute && root.normalize().toString == payload.root) Consequence.unit
          else invalid("Task dispatch scope requires its exact absolute workspace")
        kind <- WorkflowAiThinkingPolicy.WorkKind.readC(work.kind match {
          case "Implement" => "implementation"
          case "DeliveryAcceptance" => "independent-review"
          case value => value
        })
        input = work.state.input
        // A resumed Repair can retain an old checked candidate as evidence
        // after the owning continuation has selected a new current base.
        candidate = work.state.candidate.filter(_.head == payload.baseHead).map(_.tree)
        scope = WorkflowAiDispatch.Scope(continuation.value, kind, input.objective, candidate,
          input.conditions, input.sourceReferences.map(r => r.identity + "@" + r.revision), resultCodec.typeIdentity,
          Some(payload.baseHead), input.ownedPaths)
        _ <- if (profile.workScope.forall(_ == scope) && work.dispatchRoot.forall(_ == payload.root)) Consequence.unit
          else invalid("Task dispatch scope differs from its issued capture")
      } yield work.copy(operatingProfile = Some(profile.copy(workScope = Some(scope))), dispatchRoot = Some(payload.root))
    }

  /** Admit the stored Work and requirement only; current host selection never rebinds pending work. */
  private[admission] def _admit_operating_execution_c(order: WorkflowContinuation.WorkOrder[S.Work],
    evidence: ExecutionEvidence): Consequence[Unit] = for {
    work <- order.request.input.map(i => Consequence.success(i.value)).getOrElse(invalid("Assigned Task input is absent"))
    _ <- if (work.operatingProfile != null && work.operatingProfile.forall(GoalPhaseOperatingProfiles.captureValid)) Consequence.unit
      else invalid("Assigned Task operating capture is invalid")
    independent = work.kind == "Review" || work.deliveryReevaluation.nonEmpty
    _ <- work.operatingProfile.fold(Consequence.unit) { capture => for {
      original <- executionRequirementC(work.state.input, work.kind, work.deliveryReevaluation.nonEmpty)
      classification <- _classification_c(work.state.input, if (work.deliveryReevaluation.nonEmpty) "Review" else work.kind)
      _ <- if (order.requirement != null && order.requirement.copy(disposition = None) == original &&
          capture.reasoningClass == original.reasoningClass.map(_.value) && order.requirement.disposition.nonEmpty)
        Consequence.unit else invalid("Assigned Task capture crosses its original execution intent")
      _ <- capture.dispatch.fold(Consequence.unit) { dispatch => for {
        _ <- if (evidence != null && evidence.workerIdentity.exists(worker => worker != null && worker.nonEmpty &&
            evidence.execution.exists(_.executorContextIdentity == worker))) Consequence.unit
          else invalid("Logical Task worker identity must match its actual executor context identity")
        expected <- GoalPhaseDispatchPolicy.captureC(work.kind, Some(classification), original, independent,
          GoalPhaseDispatchPolicy.Policy(dispatch.revision, dispatch.edges))
        disposition = order.requirement.disposition.get
        _ <- if (dispatch == expected && capture.mappingIdentity.contains("caller-standard") &&
            capture.mappingRevision.contains(dispatch.revision) && capture.configured.isEmpty && capture.selected.isEmpty && capture.fallback.isEmpty &&
            disposition.placement.value == dispatch.placement &&
            disposition.independence == (if (original.reviewRequired || independent) ExecutionIndependence.Required else ExecutionIndependence.Optional))
          Consequence.unit else invalid("Assigned Task dispatch capture differs from its issued requirement")
      } yield () }
      _ <- GoalPhaseOperatingProfiles.admitExecutionC(Some(capture), evidence)
    } yield () }
  } yield ()

  def startC(input: S.Input, participant: String, key: String, selection: String,
    selections: ProfileStartAdmission.CallScopedSelectionPort, h: Host, definition: DefinitionBinding,
    core: ActionCall.Core, existingChanges: Option[DelegateTask.ExistingChanges] = None): Consequence[V.StandaloneFixView] = for {
    _ <- S.inputC(input)
    _ <- if (input.task.nonEmpty == task && input.delegation.nonEmpty == delegation) Consequence.unit else invalid("Entry completion policy differs from the adopted input")
    requester = delegation && DelegateTask.requester(input)
    _ <- if (!delegation) _preflight_execution_c(input, h, Some(core)) else Consequence.unit
    identity <- core.executionContext.security.session.flatMap(_.sessionId).map(x => Consequence.success(InstanceIdentity(x)))
      .getOrElse(invalid("Standalone Start requires its canonical session"))
    store <- storageC(h, definition, core)
    instances <- store.bindInstancesC()(using core.executionContext)
    prior <- if (delegation) instances.loadC(identity)(using core.executionContext) else Consequence.success(Option.empty[InstanceRecord])
    _ <- prior.fold(Consequence.unit)(WorkflowForceClosure.requireOpenC)
    priorPayload <- prior match {
      case Some(current) => for {
        _ <- if (current.definition == definition && current.correlation == CorrelationReference(key)) Consequence.unit
          else invalid("Delegation request identity belongs to a different native definition or original idempotency key")
        payload <- currentPayloadC(store, current.identity.value, core)
        _ <- if (payload.state.input == input && payload.state.participant == participant &&
          payload.existingChanges == existingChanges) Consequence.unit
          else invalid("Redelivery changes the existing delegation request or owners")
      } yield Some(payload)
      case None => Consequence.success(Option.empty[Payload])
    }
    _ <- if (delegation && prior.isEmpty) _preflight_execution_c(input, h, Some(core)) else Consequence.unit
    configuredpolicy = h.managedDevelopment.map(p => priorPayload.fold(p)(retained => p.copy(delivery = retained.dependencyDelivery.map(Vector(_)))))
    _ <- if (!requester && input.delegation.exists(_.providerPhase.nonEmpty)) invalid("Declared provider Phase uses its existing GoalPhase owner; no bounded destination Start or duplicate lifecycle is allowed") else Consequence.unit
    _ <- if (prior.isEmpty && requester && input.delegation.exists(_.providerPhase.nonEmpty) && h.managedDevelopment.exists(p =>
      p.definition.edges.exists(e => p.dependencyWorkEdge.contains(e.identity) && e.machineLocalJar.nonEmpty)))
      invalid("Provider Phase delivery requires its existing scoped publication interface") else Consequence.unit
    managed = delegation && !requester && h.managedDevelopment.exists(_.dependencyWorkEdge.nonEmpty)
    _ <- (if (prior.nonEmpty || requester || managed) None else input.delegation.flatMap(_.publicationTarget)).fold(Consequence.unit) { target =>
      if (h.publication.exists(p => LocalPublicationRuntime.validateC(p).isSuccess && p.targets.exists(t =>
          t.identity == target && t.component == input.delegation.get.componentIdentity && t.workspace == "sm-workflow-repository")))
        Consequence.unit else invalid("Required delegated publication target is not installed for this Component/workspace")
    }
    _ <- GoalPhaseParticipantAdmission.admitC(participant, core.executionContext)
    _ <- if (requester || (input.repositoryIdentity == h.repository && input.ownedPaths.forall(p => h.paths.contains(p)))) Consequence.unit
      else invalid("Requested repository/paths exceed the configured host bindings")
    initialState <- priorPayload.map(retained => Consequence.success(retained.state)).getOrElse {
      if (requester) DelegateTask.startRequesterC(input, participant)
      else for {
        enabled <- WorkflowFixCheckPolicy.globalEnabledC(core)
        lint = h.checks.filter(_.kind == WorkflowSbtValidation.Kind.FixCheck)
        omitted = input.checks.filter(id => id == "fix-check" || lint.exists(_.identity == id))
        suppression = Option.when(!enabled && (omitted.nonEmpty || input.scalaLint == "required"))(omitted)
        effective = S.effectiveValidationInput(input, suppression)
        configured = if (enabled) h.checks else h.checks.filterNot(_.kind == WorkflowSbtValidation.Kind.FixCheck)
        available <- StandardWorkflowRuntime.extendSuitePlanC(core, h.root, effective.checks, configured)
        selected <- if (delegation) DelegateTask.selectChecksC(effective, available)
          else Consequence.success(effective.checks.flatMap(id => available.find(_.identity == id)))
        _ <- if (task || input.commitSelection.nonEmpty || input.kind == S.compatibilityReviewKind) Consequence.unit
          else WorkflowRepairAssessment.standaloneSelectionC(effective, selected)
        state <- S.startC(input, participant, selected, suppression)
      } yield state
    }
    capture <- if (delegation && !requester && prior.isEmpty) ManagedDevelopmentBoundedWork.captureSelectedC(h, input, core)
      else Consequence.success(Option.empty[ManagedDevelopmentBoundedWork.Captured])
    requesterroute <- if (requester && prior.isEmpty) ManagedDevelopmentBoundedWork.requesterRouteC(h, input, core)
      else Consequence.success(Option.empty[ManagedDevelopmentBoundedWork.Captured])
    inherited = priorPayload.flatMap(_.phaseWorktreeStart).orElse(capture.orElse(requesterroute).flatMap(_.phaseStart))
      .filter(authority => authority == selection && authority == key)
    admissionoperation = input.commitSelection.fold(if (input.reviewOrigin.nonEmpty) reviewStartOperation else startOperation)(c =>
      if (c.route == CommitExisting.directRoute) directCommitStartOperation else reviewedCommitStartOperation)
    inputtype = if (input.commitSelection.nonEmpty) "CommitExistingInput"
      else if (input.reviewOrigin.nonEmpty) "StandaloneReviewFixInput" else entry + "Input"
    binding = ProfileStartAdmission.Binding(admissionoperation, definition.workflowIdentity, definition.workflowRevision, inputtype)
    selectedinput = DelegateTask.selectedStartInput(input, existingChanges)
    _ <- if (inherited.nonEmpty && existingChanges.isEmpty) Consequence.unit else for {
      // Check one retained selection for both metadata and complete input.
      chosen <- selections.loadForCallC(selection, core)
      actualSelection = new ProfileStartAdmission.SelectionPort {
        def loadC(id: String) = if (id == selection) Consequence.success(chosen)
          else invalid("Selection read crossed its actual managed identity")
      }
      _ <- ProfileStartAdmission.admitC(binding, TypedValue(inputtype, selectedinput), selection, participant, key, actualSelection)
      _ <- if (chosen.flatMap(_.selectedInput).exists(v => v.typeIdentity == inputtype && v.value == selectedinput))
        Consequence.unit else invalid("Actual human selection does not bind this complete standalone request")
    } yield ()
    deliverypolicy = configuredpolicy.map(p => capture.flatMap(_.route).orElse(requesterroute.flatMap(_.route))
      .fold(p)(route => p.copy(delivery = Some(Vector(route.binding)))))
    _ <- if (delegation) deliverypolicy.fold(Consequence.unit)(DependencyDevelopmentDelivery.admitC(_, input)) else Consequence.unit
    deliverybinding = deliverypolicy.flatMap(DependencyDevelopmentDelivery.binding)
    state = DependencyDevelopmentDelivery.fixedState(deliverypolicy, initialState)
    preflight <- ManagedDevelopmentRuntime.bindRegisteredWorktreeC(core, h.managedDevelopment, h.root)
    root <- G.rootC(preflight)
    observed <- G.observeC(preflight)
    _ <- if (root == h.root && observed.branch == h.branch && (requester || prior.nonEmpty || input.commitSelection.nonEmpty || observed.dirty.forall(d =>
      (S.owned(d.path, input.ownedPaths) && d.renamedFrom.forall(S.owned(_, input.ownedPaths))) ||
      (!requester && Set(' ', '?')(d.index) && !d.renamedFrom.exists(S.owned(_, input.ownedPaths)))))) Consequence.unit
      else invalid("Start preserves unrelated work by refusing a crossed repository or dirty scope")
    _ <- (if (prior.isEmpty) input.compatibilityReview else None).fold(Consequence.unit) { compatibility => for {
      _ <- if (observed.dirty.isEmpty && existingChanges.isEmpty &&
          compatibility.matchesCandidate(observed.head, observed.tree)) Consequence.unit
        else invalid("Compatibility review Start requires the exact qualified successor commit in a clean worktree")
      index <- G.indexTreeC(preflight)
      _ <- if (index == observed.tree) Consequence.unit
        else invalid("Compatibility review Start requires the index to match the successor tree")
      _ <- _compatibility_review_programs_c(preflight, root, compatibility, state.selected)
    } yield () }
    _ <- if (prior.nonEmpty) Consequence.unit else input.commitSelection.fold(Consequence.unit)(selected => for {
      policy <- CommitExisting.configuredPolicyC(core)
      _ <- CommitExisting.policyC(selected, policy)
      _ <- CommitExisting.hooksC(core)
    } yield ())
    _ <- if (requester || prior.nonEmpty || !task) Consequence.unit else {
      val ownedchanges = observed.dirty.filter(d => S.owned(d.path, input.ownedPaths))
      existingChanges match {
        case Some(selection) if ownedchanges.flatMap(d => d.path +: d.renamedFrom.toVector).toSet == selection.paths.toSet =>
          Consequence.unit
        case Some(_) => invalid("Task Start existing changes differ from the selected dirty paths")
        case None if ownedchanges.isEmpty => Consequence.unit
        case None => invalid("Task Start requires clean selected ownership so pre-existing edits cannot be silently captured")
      }
    }
    _ <- ManagedDevelopmentRuntime.claimRegisteredWorktreeC(core, h.managedDevelopment, root, "standalone:" + identity.value)
    _ <- if (preflight eq core) Consequence.unit else for {
      confirmed <- ManagedDevelopmentRuntime.rebindRegisteredWorktreeC(preflight, h.managedDevelopment, root)
      confirmedRoot <- G.rootC(confirmed)
      confirmedObserved <- G.observeC(confirmed)
      _ <- if (confirmedRoot == root && confirmedObserved == observed) Consequence.unit
        else invalid("Task Start worktree changed after the durable Session claim")
    } yield ()
    retainedStart <- prior match {
      case Some(current) => for {
        retained <- priorPayload.map(Consequence.success).getOrElse(invalid("Redelivery retained source is unavailable"))
        _ <- if (retained.root == root && retained.branch == observed.branch) Consequence.unit
          else invalid("Redelivery crosses the existing native source")
      } yield (current, retained.state, retained.dependencyDelivery)
      case None => for {
        _ <- if (requester && input.delegation.exists(_.providerPhase.nonEmpty)) ProviderPhaseDelivery.admitC(h, input, core)
          else Consequence.unit
        dependency <- if (requester && input.delegation.exists(_.providerPhase.nonEmpty))
          ManagedDevelopmentBoundedWork.captureC(h, input.copy(delegation = input.delegation.map(_.copy(role = "destination"))), core)
          else Consequence.success(capture.orElse(requesterroute.filter(selected =>
            selected.capture.edge.machineLocalJar.nonEmpty || selected.route.exists(_.mode == DependencyDevelopmentDelivery.assignedChat))).map(_.capture))
        initial <- InstanceRecord(identity, definition, initialRevision, Lifecycle.NotStarted, None,
          CorrelationReference(key), CausationReference("standalone-started"), None, None, None, Vector.empty).validateC
        _ <- instances.createC(initial)(using core.executionContext)
        active <- instances.appendC(identity, initial.revision, history(initial, "standalone-started"))(using core.executionContext)
        // Requester Git facts describe this caller only, never the destination base.
        capturedState = if (requester && input.delegation.exists(_.providerPhase.nonEmpty)) state.copy(
          delivery = state.delivery.map(_.copy(managedContinuation = dependency))) else state
        saved <- saveC(h, store, active, Payload(capturedState, root, observed.branch, observed.head,
          unrelated = if (requester) Some(observed.dirty)
            else Some(observed.dirty.filterNot(d => S.owned(d.path, input.ownedPaths))).filter(values => task || values.nonEmpty),
          managedDependency = dependency, dependencyDelivery = deliverybinding, phaseWorktreeStart = inherited,
          existingChanges = existingChanges), core)
      } yield (saved, capturedState, deliverybinding)
    }
    _ <- if (!requester && retainedStart._3.exists(_.mode == DependencyDevelopmentDelivery.assignedChat))
      AssignedDevelopmentChatQueue.enqueueC(h, definition, store, retainedStart._1, input, core).map(_ => ())
      else Consequence.unit
  } yield view(retainedStart._1, retainedStart._2, if (prior.nonEmpty) "Retained" else "Started", if (prior.nonEmpty)
    "Redelivery retains the original native Session and actual frontier; ordinary Advance collects its work/result without a new Start"
    else if (requester) "Requester request retained; normal Advance collects dispatch and delivery observations"
    else if (retainedStart._2.fixCheckSuppressedChecks.nonEmpty)
      "Request retained with FixCheck suppressed by the workflow setting; normal Advance owns the remaining selected checks"
    else if (task) "Task request retained; normal Advance owns implementation and selected checks"
    else if (input.commitSelection.nonEmpty) "Commit request retained; normal Advance prepares the selected changes and runs their checks"
    else if (input.reviewOrigin.nonEmpty) "Original review findings retained; normal Advance owns bounded repair and selected checks"
    else "Standalone request retained; normal Advance owns the selected checks")

  def advanceC(id: String, h: Host, definition: DefinitionBinding, core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    storage <- storageC(h, definition, core)
    instances <- storage.bindInstancesC()(using core.executionContext)
    current <- instances.loadC(InstanceIdentity(id))(using core.executionContext).flatMap {
      case Some(value) if value.definition == definition => Consequence.success(value)
      case _ => invalid("No standalone instance belongs to this exact definition")
    }
    _ <- WorkflowForceClosure.requireOpenC(current)
    _ <- if (current.lifecycle == Lifecycle.Completed) Consequence.unit
      else ManagedDevelopmentRuntime.claimRegisteredWorktreeC(core, h.managedDevelopment, h.root, "standalone:" + id)
    result <- if (current.lifecycle == Lifecycle.Completed)
      _advance_retained_c(id, h, definition, core, storage, current)
    else ManagedDevelopmentRuntime.useRegisteredWorktreeC(core, h.managedDevelopment, h.root, "standalone:" + id) { bound =>
      _advance_retained_c(id, h, definition, bound, storage, current)
    }(_worktree_invocation_settled)
  } yield result

  private def _worktree_invocation_settled(result: V.StandaloneFixView): Boolean =
    Set("Request", "Dispatch", "Human", "Return", "Terminal", "DependencyChangeRequired").contains(result.kind) ||
      result.kind == "Wait" && result.state.flatMap(_.getString("stage")).exists(
        Set("AdmissionBlocked", "AwaitResult", "ResultReceived", "Adopted"))

  private def _advance_retained_c(id: String, h: Host, definition: DefinitionBinding, core: ActionCall.Core,
    storage: WorkflowComponentStorage, current: InstanceRecord): Consequence[V.StandaloneFixView] = for {
    closure <- if (task) CompletionRecordContinuation.retainedC(storage, current, core) else Consequence.success(None)
    result <- closure match {
      case Some(value) => for {
        raw <- value.target.toJsonStringC.flatMap(s => io.circe.parser.parse(s).fold(e => invalid(e.message), Consequence.success))
        state <- CompletionRecordContinuation.boundedStateC(raw)
      } yield V.StandaloneFixView(id, value.kind, "Completion scope " + value.scope + " " + value.identity + "; " + value.message,
        Some(state), None, None, None, None, None, Vector.empty, None, None, None, Vector.empty)
      case None => current.suspension match {
      case Some(suspension) => for {
        issued <- storage.bindIssuedC(completionOperation, inputCodec)
        actual <- issued.loadC(ContinuationIdentity(suspension.continuationIdentity.value))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(invalid("Pending work is not retained")))
        payload <- retainedOpportunityPayloadC(storage, current, actual, core)
        response <- requestViewC(current, actual, core, payload)
      } yield response
      case None => for {
        recovered <- _recover_checkpoint_c(h, definition, storage, current, core)
        response <- _advance_unsuspended_c(id, h, definition, core, storage, recovered.fold(current)(_._1))
      } yield recovered.fold(response)((_, note) => response.copy(message = response.message + note))
    }
    }
  } yield result

  private def _advance_unsuspended_c(id: String, h: Host, definition: DefinitionBinding, core: ActionCall.Core,
    storage: WorkflowComponentStorage, current: InstanceRecord): Consequence[V.StandaloneFixView] = for {
    state <- if (current.causation.value.startsWith(BoundedWorkReconstruction.completedCause))
        _completed_payload_c(h, storage, current, core).flatMap(saveC(h, storage, current, _, core))
      else if (delegation && current.causation.value.startsWith(DelegateTaskScopeCorrection.resumeCause))
        DelegateTaskScopeCorrection.resumeC(h, storage, current, core)
      else if (task && !delegation && current.causation.value.startsWith(GoalTaskScopeCorrection.resumeCause))
        GoalTaskScopeCorrection.resumeC(h, storage, current, core)
      else if (task && current.causation.value.startsWith(GoalTaskMalformedIssuedWorkRecovery.resumeCause))
        GoalTaskMalformedIssuedWorkRecovery.resumeC(h, storage, current, core)
      else Consequence.success(current)
    resumed <- loadPayloadC(storage, id, state.revision.value, core)
    _ <- GoalPhaseParticipantAdmission.admitC(resumed.state.participant, core.executionContext)
    source <- if (delegation) DelegateTaskImplementationContinuation.advanceC(this, h, storage, state, resumed, core)
      else Consequence.success(state)
    payload <- if (source == state) Consequence.success(resumed) else loadPayloadC(storage, id, source.revision.value, core)
    _ <- if (task && !delegation) GoalTaskValidationContinuation.retainedC(storage, state, core, payload)
      else if (task) GoalTaskValidationContinuation.retainedC(payload, core.component.get.core.instanceId.canonicalKey, id, source.revision.value)
      else Consequence.unit
    response <- _progress_c(h, definition, storage, source, payload, core, 0)
  } yield response

  /** Apply the retained semantic result of the completed work to its source. */
  private def _completed_payload_c(h: Host, storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core): Consequence[Payload] = {
    val id = current.identity.value
    val parts = current.causation.value.stripPrefix(BoundedWorkReconstruction.completedCause).split(":", 2)
    for {
      revision <- parts(0).toLongOption.map(Consequence.success)
        .getOrElse(invalid("Completion source revision is malformed"))
      payload <- loadPayloadC(storage, id, revision, core)
      _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, core.executionContext)
      completions <- storage.bindCompletionC(completionOperation, inputCodec, resultCodec, closingType,
        (_, _) => Consequence.success(Vector.empty))
      done <- completions.loadRetainedC(ContinuationIdentity(parts(1)))(using core.executionContext)
        .flatMap(_.map(x => Consequence.success(x.completion.result)).getOrElse(invalid("Actual completion is missing")))
      work = S.Work(id, revision.toString, payload.state.stage, payload.state)
      scopedRepair = work.kind == "Repair" && (if (delegation)
        DelegateTaskRepairContinuation.hasScopedDirection(payload) else task &&
        GoalTaskRepairContinuation.hasScopedDirection(payload))
      windowRepair = work.kind == "Repair" && (if (delegation)
        payload.delegateRepairContinuation.exists(_.choice == DelegateTaskRepairContinuation.renewWindowChoice)
        else payload.repairContinuation.exists(_.choice == GoalTaskRepairContinuation.renewWindowChoice))
      allowance <- if (windowRepair)
        BoundedWorkRepairAllowance.windowCompletionC(this, storage, current, core, work)
        else if (scopedRepair)
        BoundedWorkRepairAllowance.completionC(this, storage, current, core, work)
        else Consequence.success(None)
      windowLimit <- _goal_task_window_limit_c(storage, current, payload, core)
      next <- S.completedC(work, done.result.value, done.resultReference, allowance, windowLimit)
      references <- recordSemanticEvidenceC(h, core, id, current.revision.value,
        payload.state.stage, done.result.value)
      accepted = if (work.kind == "Repair") BoundedWorkRuntime.afterCompletedRepair(payload, next) else next
      retained = accepted.copy(evidenceReferences = accepted.evidenceReferences ++ references)
    } yield payload.copy(state = retained, supersededWork = None,
      implementationWorker = if (Set("Repair", "Implement")(payload.state.stage)) done.evidence.workerIdentity else payload.implementationWorker,
      implementationWorkers = if ((task || payload.state.input.reviewOrigin.nonEmpty) && Set("Repair", "Implement")(payload.state.stage))
        Some((payload.implementationWorkers.getOrElse(Vector.empty) ++ done.evidence.workerIdentity.toVector).distinct)
        else payload.implementationWorkers)
  }

  /** A checkpoint that cannot be decoded gives one saved recovery, or its original
    * refusal with the shared reason. A readable checkpoint changes nothing here. */
  private def _recover_checkpoint_c(h: Host, definition: DefinitionBinding, storage: WorkflowComponentStorage,
    current: InstanceRecord, core: ActionCall.Core): Consequence[Option[(InstanceRecord, String)]] = {
    val id = current.identity.value
    BoundedWorkReconstruction.needed(current).map(revision =>
      revision -> loadCheckpointC(storage, id, revision, core)) match {
      case Some((revision, actual @ Consequence.Failure(refusal))) if GoalPhaseObligationReconstruction.undecodable(actual) =>
        val checkpoints = current.history.filter(entry => entry.revision.value <= revision &&
          entry.causation.value.startsWith(BoundedWorkReconstruction.stateCause)).map(_.revision.value).reverse
        _damaged_checkpoints_c(h, definition, storage, id, checkpoints, core).flatMap {
          case (Some((verified, payload)), damaged) if damaged.nonEmpty =>
            _resume_checkpoint_c(h, storage, current, verified, payload, damaged, refusal, core).map(Some(_))
          case _ => Consequence.success(None)
        }
      case _ => Consequence.success(None)
    }
  }

  /** The newest readable checkpoint, and the damaged ones after it. A record that
    * fails for another reason ends the search, so its own refusal stays. */
  private def _damaged_checkpoints_c(h: Host, definition: DefinitionBinding, storage: WorkflowComponentStorage, id: String,
    checkpoints: Vector[Long], core: ActionCall.Core): Consequence[(Option[(Long, Payload)], Vector[Long])] = for {
    // The largest capacity shows whether only a lower host limit refused the record.
    wide <- storageC(h.copy(configuration = h.configuration.copy(
      mechanicalReceiptMaxBytes = Some(WorkflowMechanicalReceiptLimits.maximumBytes))), definition, core)
    raw <- wide.bindMechanicalC(advanceOperation, new WorkflowResultJsonV1.PayloadCodec[Json] {
      val typeIdentity = stateCodec.typeIdentity
      def encode(value: Json): Json = value
      def decode(value: Json): Either[String, Json] = Right(value)
    })
  } yield {
    val damaged = checkpoints.takeWhile(revision => GoalPhaseObligationReconstruction.undecodable(
      raw.loadRetainedC(reference(id, revision))(using core.executionContext)))
    checkpoints.lift(damaged.size).flatMap(revision =>
      loadPayloadC(storage, id, revision, core).toOption.map(revision -> _)) -> damaged.reverse
  }

  private def _resume_checkpoint_c(h: Host, storage: WorkflowComponentStorage, current: InstanceRecord, verified: Long,
    payload: Payload, damaged: Vector[Long], refusal: org.goldenport.Conclusion,
    core: ActionCall.Core): Consequence[(InstanceRecord, String)] = {
    import BoundedWorkReconstruction.Loss
    val later = current.history.filter(_.revision.value > verified)
    val expected = if (current.lifecycle == Lifecycle.Active) BoundedWorkReconstruction.loss(payload, verified, later)
      else Loss.Unsupported
    for {
      _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, core.executionContext)
      // The retained result is applied to the history that its first application saw.
      applied = if (expected != Loss.Completion) None else RepositorySyncPurposeContentContinuation
        .prefixC(current, later(1).revision.value.toString).flatMap(_completed_payload_c(h, storage, _, core)).toOption
      loss = if (expected == Loss.Completion && applied.isEmpty) Loss.Unsupported else expected
      committed <- if (loss == Loss.Commit) _committed_c(payload, core) else Consequence.success(false)
      // A commit that Git does not show may still be running.
      selected = if (loss == Loss.Commit && !committed) Loss.Uncertain else loss
      assessment = BoundedWorkReconstruction.assess(current.identity.value, payload, damaged.head, selected)
      conditions = BoundedWorkReconstruction.conditions(payload, verified, damaged, selected, committed)
      result <- WR.decide(assessment, conditions) match {
        case WR.Decision.Stop(reason) => GoalPhaseNativeWorkContinuation.assessRefusal[Unit, (InstanceRecord, String)](
          ((), Consequence.Failure(refusal)))(_ => Consequence.success(Consequence.stateConflict[Unit](
            "Session reconstruction assessment: " + WR.summary(assessment) + ". " + WR.stopSummary(reason, conditions)).conclusion))
        case WR.Decision.Resume(response) =>
          val recovery = BoundedWorkReconstruction.Recovery(verified, damaged, current.revision.next.value,
            conditions.scope, response.toString, conditions.recovery)
          val next = BoundedWorkReconstruction.resumed(applied.getOrElse(payload), selected)
            .copy(recoveries = Some(payload.recoveries.getOrElse(Vector.empty) :+ recovery))
          for {
            // The lost capture may have staged the formatted candidate already.
            resumed <- if (selected != Loss.Capture || next.state.stage != "FormattingComplete") Consequence.success(next)
              else G.indexTreeC(core).map(index => next.copy(formatting = next.formatting.map(_.copy(index = index))))
            saved <- saveC(h, storage, current, resumed, core)
          } yield saved -> (" Recovered from revision " + verified + " with " + response + " for " + conditions.scope +
            ". Damaged records are kept.")
      }
    } yield result
  }

  /** Git shows exactly the accepted commit. Nothing is committed here. */
  private def _committed_c(payload: Payload, core: ActionCall.Core): Consequence[Boolean] = for {
    root <- G.rootC(core)
    observed <- G.observeC(core)
    located = root == payload.root && observed.branch == payload.branch
    result <- payload.commitCandidate.filter(_ => payload.state.input.commitSelection.nonEmpty) match {
      case Some(prepared) => CommitExisting.installedC(core, prepared).map(value =>
        located && value == CommitExisting.Installed.Committed)
      case None if located && observed.head != payload.baseHead && payload.state.candidate.exists(_.tree == observed.tree) &&
          observed.dirty == payload.unrelated.getOrElse(Vector.empty) =>
        G.commitC(core, observed.head).map(_.parents == Vector(payload.baseHead))
      case None => Consequence.success(false)
    }
  } yield result

  private def observeValidationC(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    record: InstanceRecord, payload: Payload, check: GoalPhaseNativeValidation.Check,
    kind: WorkflowSbtValidation.Kind, actual: SbtExecutionAttempt, core: ActionCall.Core,
    depth: Int): Consequence[V.StandaloneFixView] = actual match {
    case SbtExecutionAttempt.Observed(result) => for {
      _ <- if (result.target.workspaceId.value == check.workspaceIdentity) Consequence.unit
        else invalid("Validation result differs from its selected workspace")
      facts <- WorkflowSbtValidation.factsC(kind, result)
      p = result.processResult
      baseReceipt <- payload.validationCaptureReservation match {
        case None => Consequence.success(RepositorySyncNativeMergeValidation.Receipt(check.identity, WorkflowSbtCapture.termination(p),
          WorkflowSbtCapture.exitCode(p), WorkflowSbtCapture.text(p.stdout).value, WorkflowSbtCapture.text(p.stderr).value,
          Some(facts), Some(p)))
        case Some(reservation) => for {
          _ <- if (delegation && WorkflowSbtCapture.selectedKind(kind) && kind == check.kind && reservation.workspace == "sm-workflow-validation-artifacts" &&
            reservation.association.session == record.identity.value && reservation.association.intentRevision == record.revision.value &&
            reservation.association.check == check.identity && reservation.association.ordinal == check.ordinal &&
            reservation.association.root == payload.root && reservation.association.branch == payload.branch &&
            reservation.association.baseHead == payload.baseHead && payload.state.candidate.exists(_.tree == reservation.association.candidateTree) &&
            reservation.association.participant == payload.state.participant &&
            core.component.exists(_.core.instanceId.canonicalKey == reservation.association.component) &&
            reservation.artifactBytes > 0 && reservation.artifactBytes <= WorkflowSbtCapture.maximumArtifactBytes)
            Consequence.unit else invalid("Actual result crosses the retained selected Test/TestOnly capture reservation")
          limits <- org.goldenport.cncf.resource.ResourceReadLimits.createC(reservation.artifactBytes)
          reference <- WorkflowSbtCapture.archiveC(core, reservation.workspace, reservation.path, reservation.association, facts, p, limits)
          _ <- DelegateTaskValidationRecovery.selectedFactsC(payload, check, facts, core)
          compact <- RepositorySyncNativeMergeValidation.compactExternalC(check.identity, facts, p, reference)
        } yield compact
      }
      _ <- freshC(payload, core)
      candidate <- payload.state.candidate.map(Consequence.success).getOrElse(invalid("Validation compiler evidence has no candidate"))
      compiler <- if (kind == check.kind &&
          Set(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Kind.TestCompile)(kind)) for {
        _ <- WorkflowSbtValidation.compilerEvidenceC(WorkflowDevelopmentController.Candidate(candidate.head, candidate.tree), result)
        sidecar <- result.compilerEvidenceJson match {
          case Some(raw) => org.goldenport.cncf.processexecution.SbtCompilerEvidence.decodeRetainedC(raw, p)
            .map(_ => Some(RepositorySyncNativeMergeValidation.CompilerEvidence(candidate.head, candidate.tree, raw)))
          case None => Consequence.success(None)
        }
      } yield sidecar else Consequence.success(None)
      receipt = baseReceipt.copy(compilerEvidence = compiler)
      windowLimit <- _goal_task_window_limit_c(store, record, payload, core)
      observed <- S.observedC(payload.state.copy(stage = "ValidationIntent"), receipt, windowLimit)
      references <- recordCheckEvidenceC(h, core, record.identity.value, record.revision.value, receipt)
      next = observed.copy(evidenceReferences = observed.evidenceReferences ++ references)
      saved <- saveC(h, store, record, payload.copy(state = next,
        validationCaptureReservation = None, validationRecovery = None), core)
      retained <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
      response <- _progress_c(h, definition, store, saved, retained, core, depth + 1)
    } yield response
    case SbtExecutionAttempt.AdmissionRejected(_, _, conclusion) =>
      val blocked = payload.state.copy(stage = "AdmissionBlocked", pendingCheck = None,
        message = "Confirmed SBT nonexecution; original selection and unconsumed authority retained: " + conclusion.toString)
      saveC(h, store, record, payload.copy(state = blocked), core)
        .map(saved => view(saved, blocked, "Wait", blocked.message))
    case SbtExecutionAttempt.Uncertain(_, _, conclusion) => Consequence.success(view(record, payload.state, "Wait",
      "Managed SBT effects remain uncertain: " + conclusion.toString + "; retain intent and observe before any new attempt"))
  }

  private def managedValidationC(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    record: InstanceRecord, payload: Payload, check: GoalPhaseNativeValidation.Check,
    core: ActionCall.Core, depth: Int, launch: Boolean,
    estimate: Option[org.goldenport.cncf.processexecution.SbtValidationEstimate] = None,
    preparation: Boolean = false): Consequence[V.StandaloneFixView] = {
    val state = payload.state
    val kind = if (preparation) WorkflowSbtValidation.Kind.TestCompile else check.kind
    val step = Option.when(preparation)("preparation")
    val stage = if (preparation) "ValidationPreparationIntent" else "ValidationIntent"
    def contextC(source: Long): Consequence[WorkflowSbtCompletion.Context] = state.candidate
      .map(c => WorkflowSbtCompletion.Context.createC(record.identity, step, source.toString, S.snapshot(c), check.identity, 0))
      .getOrElse(invalid("Managed check has no retained candidate"))

    def collectC(intentRecord: InstanceRecord, executing: Payload, intent: WorkflowSbtCompletion.Intent,
      observed: Option[WorkflowSbtCompletion.Observed]): Consequence[V.StandaloneFixView] = observed match {
      case None => Consequence.success(view(intentRecord, executing.state, "Wait",
        "Managed validation has no attributable terminal result for " + intent.executionId.value))
      case Some(actual) => for {
        _ <- freshC(executing, core)
        receipt <- WorkflowSbtCompletion.receiptC(core, kind, intent, actual,
          remainingTestsSelected = preparation || executing.state.selected.drop(executing.state.receipts.size + 1).exists(c =>
            c.kind == WorkflowSbtValidation.Kind.Test || c.kind == WorkflowSbtValidation.Kind.TestOnly))
        references <- recordCheckEvidenceC(h, core, intentRecord.identity.value, intentRecord.revision.value, receipt)
        passedPreparation = preparation && RepositorySyncNativeMergeValidation.productSuccessful(receipt, kind)
        windowLimit <- _goal_task_window_limit_c(store, intentRecord, executing, core)
        next <- if (passedPreparation) Consequence.success(executing.state.copy(stage = "Validate", pendingCheck = None,
          message = "Successful TestCompile retained before inventory observation; test bodies have not started"))
          else if (preparation) S.observedPreparationFailureC(executing.state, receipt, windowLimit)
          else S.observedC(executing.state, receipt, windowLimit)
        compilations = if (!passedPreparation) executing.validationCompilations else
          Some(executing.validationCompilations.toVector.flatten :+ EstimatedValidationExecution.Compilation(
            check.ordinal, intent.ownerContext.candidateTree.value, Json.Null, check.managedWorkspace, receipt.managedSbt))
        retained = executing.copy(state = next.copy(evidenceReferences = next.evidenceReferences ++ references),
          validationSbtIntent = None, validationRecovery = None, validationCompilations = compilations)
        saved <- saveC(h, store, intentRecord, retained, core)
        value <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
        result <- _progress_c(h, definition, store, saved, value, core, depth + 1)
      } yield result
    }

    if (!launch) for {
      _ <- freshC(payload, core)
      context <- contextC(BoundedWorkReconstruction.original(payload, record.revision.value) - 1)
      intent <- payload.validationSbtIntent.map(Consequence.success).getOrElse(invalid("Managed check intent is absent"))
      _ <- if (state.stage == stage && state.pendingCheck.contains(check.identity) &&
          intent.ownerContext == context && intent.target.workspace.value == check.workspaceIdentity &&
          intent.target.testOnlySuites == (if (preparation) None else check.testOnlySuites) &&
          intent.operation == E.validationOperation(kind) && intent.target.testScope ==
            (if (!preparation && check.managedWorkspace.nonEmpty) check.effectiveTestScope else org.goldenport.cncf.processexecution.SbtTestScope.Full))
        Consequence.unit else invalid("Managed check intent differs from the selected validation")
      actual <- E.readSbtCompletionC(core, intent)
      result <- collectC(record, payload, intent, actual)
    } yield result
    else for {
      _ <- freshC(payload, core)
      context <- contextC(record.revision.value)
      base <- E.managedValidationTargetC(core, check.ordinal, kind, check.managedWorkspace,
        lintBase = Some(payload.baseHead), testScope = if (!preparation && check.managedWorkspace.nonEmpty)
          check.effectiveTestScope else org.goldenport.cncf.processexecution.SbtTestScope.Full,
        compilerEvidenceRequested = !preparation && check.managedWorkspace.nonEmpty &&
          Set(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Kind.TestCompile)(kind),
        testOnlySuites = if (preparation) None else check.testOnlySuites)
      target = base.copy(validationEstimate = estimate)
      intent <- WorkflowSbtCompletion.Intent.freshC(core, context, target, E.validationOperation(kind))
      next <- S.intentC(state)
      executing = payload.copy(state = next.copy(stage = stage), validationSbtIntent = Some(intent))
      prepared <- saveC(h, store, record, executing, core)
      expectedRoot = Option.when(state.input.kind == S.compatibilityReviewKind || check.managedWorkspace.nonEmpty)(
        java.nio.file.Paths.get(payload.root))
      actual <- E.launchSbtCompletionC(core, intent, expectedRoot)
      result <- actual match {
        case SbtDurableExecutionAttempt.PreLaunchRejected(cause) =>
          val blocked = next.copy(stage = "AdmissionBlocked", pendingCheck = None,
            message = "Confirmed SBT nonexecution; original selection and unconsumed authority retained: " + cause.toString)
          saveC(h, store, prepared, executing.copy(state = blocked, validationSbtIntent = None), core)
            .map(saved => view(saved, blocked, "Wait", blocked.message))
        case SbtDurableExecutionAttempt.Uncertain(_, cause) =>
          Consequence.success(view(prepared, next, "Wait", "Managed SBT effects remain uncertain: " + cause.show))
        case SbtDurableExecutionAttempt.Observed(actual) =>
          WorkflowSbtCompletion.observedC(intent, actual).flatMap(collectC(prepared, executing, intent, _))
      }
    } yield result
  }

  /** Preflight includes both full native transition envelopes. The result budget
    * additionally charges 24 bounded group messages twice (findings and repair
    * control), one Evidence identity of at most 8192 UTF-16 code units, and the
    * v3 reference metadata. Six bytes per code unit is the JSON escaping bound.
    * Existing input can be recopied into the observation scope/reference, stop
    * message, and artifact association: six whole-payload copies, each charged at
    * sixfold JSON escaping, conservatively cover those dynamic string copies.
    * This is a logical size bound, not a promise of future filesystem capacity.
    */
  private[admission] def recoveryCapacityBoundsC(h: Host, record: InstanceRecord, payload: Payload,
    check: GoalPhaseNativeValidation.Check, association: WorkflowSbtCapture.Association,
    target: DelegateTaskValidationRecovery.Target,
    estimate: Option[org.goldenport.cncf.processexecution.SbtValidationEstimate] = None): Consequence[(BigInt, BigInt, BigInt)] = for {
    capture <- selectedCaptureBoundsC(target.policy, check)
    process <- WorkflowSbtCapture.maximumEncodedProcessBytes(capture._1, capture._2).map(Consequence.success)
      .getOrElse(invalid("Selected output capture bound overflows"))
    finiteFacts <- if (check.kind == WorkflowSbtValidation.Kind.Test) Consequence.success(
      WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.NotExecuted, None, None).asJson)
      else for {
        selected <- _selected_program_c(target.policy, check)
        classes <- check.testOnlySuites.fold(selected.hcursor.get[Vector[String]]("testClasses")
          .fold(e => invalid(e.message), Consequence.success))(s => Consequence.success(s.classes))
        _ <- if (classes.nonEmpty) Consequence.unit else invalid("TestOnly capacity requires declared selected classes")
      } yield {
        import io.circe.generic.auto.*
        import WorkflowSbtValidation.given
        // This upper-bound JSON is metadata only, never a receipt. Include the
        // actual selection and estimate; numeric report counters use their full range.
        Json.obj("kind" -> check.kind.asJson, "outcome" -> "unverified-tests".asJson,
          "selection" -> Json.obj("testClasses" -> classes.asJson, "completedSuites" -> Int.MaxValue.asJson,
            "testsRun" -> Long.MaxValue.asJson),
          "reason" -> org.goldenport.cncf.processexecution.SbtTestSelectionFailure.values.map(_.toString).maxBy(_.length).asJson,
          "estimate" -> estimate.asJson)
      }
    artifactSkeleton = Json.obj("schemaVersion" -> WorkflowSbtCapture.externalSchema.asJson,
      "association" -> association.asJson, "facts" -> finiteFacts, "process" -> Json.Null).noSpaces
      .getBytes(java.nio.charset.StandardCharsets.UTF_8).length - 4
    artifactBound = BigInt(process) + BigInt(artifactSkeleton)
    intentRecord <- record.appendC(record.revision, history(record, "standalone-state:" + record.revision.next.value))
    resultRecord <- intentRecord.appendC(intentRecord.revision, history(intentRecord, "standalone-state:" + intentRecord.revision.next.value))
    currentJson <- WorkflowInstanceRecordJsonV1.encodeC(record).flatMap(s => io.circe.parser.parse(s).fold(e => invalid(e.message), Consequence.success))
    intentJson <- WorkflowInstanceRecordJsonV1.encodeC(intentRecord).flatMap(s => io.circe.parser.parse(s).fold(e => invalid(e.message), Consequence.success))
    resultJson <- WorkflowInstanceRecordJsonV1.encodeC(resultRecord).flatMap(s => io.circe.parser.parse(s).fold(e => invalid(e.message), Consequence.success))
    modeledPayload = stateCodec.encode(payload)
    intentEnvelope = Json.obj("schemaVersion" -> WorkflowMechanicalTransitionJsonV1.schemaVersion.asJson,
      "reference" -> Json.obj("identity" -> reference(record.identity.value, intentRecord.revision.value).identity.asJson, "revision" -> "1".asJson),
      "component" -> SmWorkflowComponent.componentId.name.asJson,
      "operation" -> Json.obj("service" -> advanceOperation.service.asJson, "operation" -> advanceOperation.operation.asJson),
      "current" -> currentJson, "next" -> intentJson,
      "payload" -> Json.obj("typeIdentity" -> stateCodec.typeIdentity.asJson, "value" -> modeledPayload))
    resultEnvelope = intentEnvelope.mapObject(_.add("reference", Json.obj(
      "identity" -> reference(record.identity.value, resultRecord.revision.value).identity.asJson, "revision" -> "1".asJson))
      .add("current", intentJson).add("next", resultJson))
    payloadBytes = stateCodec.encode(payload).noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
    checkBytes = Json.fromString(check.identity).noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
    reservation <- payload.validationCaptureReservation.map(Consequence.success).getOrElse(invalid("Capture reservation is absent from the sized intent"))
    largestReference = WorkflowSbtCapture.ExternalReference(reservation.workspace, reservation.path, association,
      WorkflowSbtCapture.maximumArtifactBytes.toLong, "f" * 64, Long.MaxValue, Long.MaxValue,
      false, false, "output-limit-exceeded", Some(Int.MinValue))
    referenceSkeleton = Json.obj("schemaVersion" -> WorkflowSbtCapture.externalReceiptSchema.asJson,
      "identity" -> check.identity.asJson, "sbt" -> finiteFacts, "externalCapture" -> largestReference.asJson)
      .noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
    groupGrowth = BigInt(24 * 2) * (BigInt(checkBytes) + BigInt(512 * 6) + BigInt(64))
    evidenceSource = CommonEvidence.Source(ContextReference(record.identity.value + ":standalone:" + check.identity + ":" +
      intentRecord.revision.value, "1"), h.repository, wire, None, record.identity.value, check.identity, "passed")
    evidenceIdentityBytes = Json.fromString(CommonEvidence.identity(evidenceSource)).noSpaces
      .getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
    evidenceGrowth = BigInt(evidenceIdentityBytes).max(BigInt(8192 * 6)) + 128
    stateCopyGrowth = BigInt(payloadBytes) * 6 * 6
    fixedStateText = BigInt(6 * 512) + 2048
    resultBound = BigInt(resultEnvelope.noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length) +
      stateCopyGrowth + groupGrowth + evidenceGrowth + referenceSkeleton + fixedStateText
    intentBound = BigInt(intentEnvelope.noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
  } yield (intentBound, resultBound, artifactBound)

  private def _selected_program_c(policy: Json, check: GoalPhaseNativeValidation.Check): Consequence[Json] = for {
    programs <- policy.hcursor.downField("processExecution").get[Vector[Json]]("sbtPrograms")
      .fold(e => invalid(e.message), Consequence.success)
    selected = programs.filter(p => p.hcursor.get[String]("target").contains(check.workspaceIdentity) &&
      p.hcursor.get[String]("operation").contains(check.kind.wire))
    result <- if (selected.size == 1) Consequence.success(selected.head)
      else invalid("Capture capacity requires the unique actual ordinal and selected-kind fixed program")
  } yield result

  private def _focused_test_program_c(core: ActionCall.Core, root: String,
    check: GoalPhaseNativeValidation.Check): Consequence[Unit] =
    if (check.testOnlySuites.isEmpty && DelegateTask.focusedTestSuite(check.identity).isEmpty) Consequence.unit
    else RepositorySyncPurposeMaterializationContinuation.hostPlanC(core).flatMap(plan =>
      DelegateTask.focusedTestProgramC(plan, root, check))

  private def _compatibility_review_programs_c(core: ActionCall.Core, root: String, compatibility: S.CompatibilityReview,
    selected: Vector[GoalPhaseNativeValidation.Check], pending: Option[String] = None): Consequence[Unit] =
    if (!compatibility.matchesChecks(selected)) invalid("Compatibility review checks differ from the selected workspace or literal suites")
    else RepositorySyncPurposeMaterializationContinuation.hostPlanC(core).flatMap { plan =>
      selected.zip(compatibility.checks).filter { (check, _) => pending.forall(_ == check.identity) }
        .foldLeft(Consequence.unit) { case (prior, (check, binding)) =>
          prior.flatMap(_ => E.preflightBoundedSbtC(plan, root, check, binding.program))
        }
    }

  /** A declared upper bound only. CNCF admission can narrow it further. Missing
    * fixed bounds retain the selected ceiling; malformed bounds cannot undercount.
    */
  private[admission] def selectedCaptureBoundsC(policy: Json,
    check: GoalPhaseNativeValidation.Check): Consequence[(Long, Long)] = {
    def _positive_(value: Json): Consequence[Long] = value.asNumber.flatMap(_.toBigDecimal)
      .filter(n => n.isWhole && n.isValidLong && n > 0).map(n => Consequence.success(n.toLong))
      .getOrElse(invalid("Selected and fixed capture bounds require positive integral numeric Long values"))
    def _bound_(program: Json, key: String, selected: Long): Consequence[Long] = program.hcursor.downField("limits").focus match {
      case None => Consequence.success(selected)
      case Some(limits) if limits.isObject => limits.hcursor.downField(key).focus match {
        case None => Consequence.success(selected)
        case Some(value) => _positive_(value).map(selected.min)
      }
      case _ => invalid("Declared fixed capture limits must be an object")
    }
    for {
      program <- _selected_program_c(policy, check)
      stdout <- policy.hcursor.get[Json]("selectedStdoutCeiling").fold(e => invalid(e.message), _positive_)
      stderr <- policy.hcursor.get[Json]("selectedStderrCeiling").fold(e => invalid(e.message), _positive_)
      out <- _bound_(program, "stdoutBytes", stdout)
      err <- _bound_(program, "stderrBytes", stderr)
    } yield (out, err)
  }

  private[admission] def recoveryCapacityC(h: Host, record: InstanceRecord, payload: Payload,
    check: GoalPhaseNativeValidation.Check, association: WorkflowSbtCapture.Association,
    target: DelegateTaskValidationRecovery.Target,
    estimate: Option[org.goldenport.cncf.processexecution.SbtValidationEstimate] = None): Consequence[Unit] = for {
    bounds <- recoveryCapacityBoundsC(h, record, payload, check, association, target, estimate)
    maximum <- h.configuration.mechanicalReceiptLimitsC
    artifact <- target.policy.hcursor.get[Long]("artifactBytes").fold(e => invalid(e.message), Consequence.success)
    _ <- if (bounds._3 <= WorkflowSbtCapture.maximumArtifactBytes && bounds._3 <= artifact &&
      bounds._1 <= maximum.maxBytes && bounds._2 <= maximum.maxBytes)
      Consequence.unit else invalid("Complete capture or current/next mechanical transition exceeds its proven finite bound")
  } yield ()

  private def _artifact_workspace_c(policy: Json): Consequence[Unit] = for {
    workspaces <- policy.hcursor.downField("processExecution").get[Vector[Json]]("workspaces")
      .fold(e => invalid(e.message), Consequence.success)
    grants <- policy.hcursor.downField("processExecution").get[Vector[Json]]("workspaceGrants")
      .fold(e => invalid(e.message), Consequence.success)
    selected = workspaces.filter(_.hcursor.get[String]("identity").contains("sm-workflow-validation-artifacts"))
    permissions = grants.filter(g => g.hcursor.get[String]("workspaceId").contains("sm-workflow-validation-artifacts") &&
      g.hcursor.get[String]("componentId").contains(SmWorkflowComponent.componentId.name))
    _ <- if (selected.size == 1 && selected.head.hcursor.get[String]("root").toOption.exists(s =>
      s != null && java.nio.file.Path.of(s).isAbsolute && s.trim == s && !s.exists(_.isControl)) &&
      permissions.size == 1 && permissions.head.hcursor.get[String]("access").contains("manage")) Consequence.unit
      else Consequence.configurationInvalid("PRE-START Test/TestOnly capture requires one configured owned artifact workspace and Manage grant")
  } yield ()

  private def _recovery_estimate_c(original: Payload, check: GoalPhaseNativeValidation.Check,
    core: ActionCall.Core): Consequence[Option[org.goldenport.cncf.processexecution.SbtValidationEstimate]] = for {
    estimated <- EstimatedValidationExecution.selectedC(core, check.ordinal, check.kind, check.managedWorkspace)
    retained = Option.when(original.state.stage == "Wait")(original.state.receipts.last).flatMap(_.sbt).flatMap(_.estimate)
    result <- if (retained.nonEmpty) Consequence.success(retained)
      else if (estimated) for {
        compilation <- original.validationCompilations.toVector.flatten.find(c => c.ordinal == check.ordinal && c.workspace == check.managedWorkspace &&
          c.sourceTree == original.state.candidate.get.tree).map(Consequence.success)
          .getOrElse(invalid("Recovery requires the already retained successful TestCompile; preparation must not replay"))
        prepared <- EstimatedValidationExecution.estimateC(core, check.ordinal, original.state.candidate.get.tree,
          "Adopted change-specific check: " + check.identity, compilation, check.managedWorkspace, check.testOnlySuites)
      } yield Some(prepared.estimate) else Consequence.success(None)
  } yield result

  /** Compute a future reservation and prove logical capacity before storing a
    * direction. This creates no File and never runs the selected check. */
  private[admission] def planRecoveryC(h: Host, current: InstanceRecord, original: Payload,
    direction: DelegateTaskValidationRecovery.Direction, core: ActionCall.Core): Consequence[Payload] =
    if (!delegation || current.revision.value >= Long.MaxValue - 2 ||
        direction.target.frontierRevision != current.revision.value ||
        direction.frontierRevision != current.revision.value || original.state.candidate.isEmpty)
      invalid("Recovery crosses the current native frontier")
    else if (_durable_recovery(original)) S.validationRecoveryReadyC(original.state).map(state =>
      _durable_recovery_ready(original, state, direction))
    else _legacy_plan_recovery_c(h, current, original, direction, core)

  private def _durable_recovery(original: Payload): Boolean =
    original.validationSbtIntent.nonEmpty || original.state.receipts.lastOption.exists(_.managedSbt.nonEmpty)

  private def _durable_recovery_ready(original: Payload, state: S.State,
    direction: DelegateTaskValidationRecovery.Direction): Payload =
    original.copy(state = state, validationRecovery = Some(direction),
      validationSbtIntent = None, validationCaptureReservation = None)

  private def _legacy_plan_recovery_c(h: Host, current: InstanceRecord, original: Payload,
    direction: DelegateTaskValidationRecovery.Direction, core: ActionCall.Core): Consequence[Payload] = for {
    _ <- _artifact_workspace_c(direction.target.policy)
    index <- S.validationRecoveryIndexC(original.state)
    check = original.state.selected(index)
    estimate <- _recovery_estimate_c(original, check, core)
    name = core.executionContext.idGeneration.opaqueId("sm-workflow-validation-capture")
    _ <- if (name != null && name.matches("[A-Za-z0-9_-]{1,200}")) Consequence.unit
      else invalid("Artifact allocation identity is not a bounded safe filename")
    readyRecord <- current.appendC(current.revision, history(current, "standalone-state:" + current.revision.next.value))
    association = WorkflowSbtCapture.Association(direction.target.componentInstance, current.identity.value,
      readyRecord.revision.next.value, original.state.participant, check.identity, check.ordinal,
      original.root, original.branch, original.baseHead, original.state.candidate.get.tree)
    _ <- if (WorkflowSbtCapture.associationValid(association)) Consequence.unit
      else invalid("Planned validation intent has an invalid artifact association")
    reservation = ValidationCaptureReservation(association, "sm-workflow-validation-artifacts",
      "validation/" + name + ".json", WorkflowSbtCapture.maximumArtifactBytes)
    state <- S.validationRecoveryReadyC(original.state)
    ready = original.copy(state = state,
      validationRecovery = Some(direction), validationCaptureReservation = Some(reservation))
    intent <- S.intentC(ready.state.copy(stage = "Validate", pendingCheck = None))
    _ <- recoveryCapacityC(h, readyRecord, ready.copy(state = intent), check, association, direction.target, estimate)
  } yield ready

  /** Size the genuine collected state with the largest possible additional
    * CommonEvidence reference before recording that projection or saving it. */
  private[admission] def collectedCapacityC(h: Host, current: InstanceRecord, payload: Payload,
    check: GoalPhaseNativeValidation.Check): Consequence[Unit] = for {
    source <- Consequence.success(CommonEvidence.Source(ContextReference(current.identity.value + ":standalone:" + check.identity + ":" +
      current.revision.value, "1"), h.repository, wire, None, current.identity.value, check.identity, "passed"))
    possible = ContextReference(CommonEvidence.identity(source), "1")
    sized = if (h.evidence.nonEmpty) payload.copy(state = payload.state.copy(
      evidenceReferences = payload.state.evidenceReferences :+ possible)) else payload
    next <- current.appendC(current.revision, history(current, "standalone-state:" + current.revision.next.value))
    limits <- h.configuration.mechanicalReceiptLimitsC
    modeled = WorkflowMechanicalTransition.Receipt(reference(current.identity.value, next.revision.value),
      SmWorkflowComponent.componentId, advanceOperation, current, next, TypedValue(stateCodec.typeIdentity, sized))
    _ <- WorkflowMechanicalTransitionJsonV1.encodeC(modeled, stateCodec, limits).map(_ => ())
  } yield ()

  private def probeRecoveryFileC(core: ActionCall.Core, name: String): Consequence[Unit] = {
    import org.goldenport.cncf.workspace.*
    val limits = org.goldenport.cncf.resource.ResourceReadLimits(WorkflowSbtCapture.maximumArtifactBytes)
    val probe = "sm-workflow-validation-capture-probe-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
    for {
      workspace <- WorkspaceId.parseC("sm-workflow-validation-artifacts")
      directory <- WorkspaceFilePath.parseC("validation")
      path <- WorkspaceFilePath.parseC("validation/" + name + ".probe")
      prepared <- WorkflowFileExecution.prepareDirectoryC(core, FileTarget(workspace), directory)
      _ <- if (Set(FilePrepareDirectoryOutcome.Created, FilePrepareDirectoryOutcome.AlreadyPresent)(prepared.outcome))
        Consequence.unit else invalid("Artifact directory is not admitted")
      written <- WorkflowFileExecution.writeBytesC(core, FileTarget(workspace), path, probe,
        FileRepresentation.Identity, FileWritePolicy(limits))
      _ <- if (written.outcome == FileWriteOutcome.Created) Consequence.unit else invalid("Artifact probe was not created")
      read <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), path, FileRepresentation.Identity, FileReadPolicy(limits))
      _ <- if (read.bytes.contains(probe)) Consequence.unit else invalid("Artifact probe did not read back")
    } yield ()
  }

  private def _progress_c(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    record: InstanceRecord, payload: Payload, core: ActionCall.Core, depth: Int): Consequence[V.StandaloneFixView] =
    BoundedWorkIncludedAi.interruption(this, record, payload).fold(
      _progress_observed_c(h, definition, store, record, payload, core, depth))(Consequence.success)

  private def _progress_observed_c(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    record: InstanceRecord, payload: Payload, core: ActionCall.Core, depth: Int): Consequence[V.StandaloneFixView] =
    if (payload.state.input.commitSelection.nonEmpty && depth == 0 && payload.commitCandidate.nonEmpty &&
        Set("Validate", "Assess", "Review", "AdmissionBlocked", "CommitReady")(payload.state.stage))
      _commit_unchanged_c(payload, core).flatMap { same =>
        if (same) _progress_current_c(h, definition, store, record, payload, core, depth)
        else _end_uncommitted_c(h, store, record, payload, core,
          "The base, index or selected content changed; earlier checks and review do not apply and nothing was committed")
      }
    else if (depth == 0 && payload.state.input.kind != S.compatibilityReviewKind &&
        Set("Validate", "Assess", "Review", "AdmissionBlocked", "CommitReady")(payload.state.stage)) for {
      source <- _implementation_source_c(h, store, record, payload, core)
      tree <- G.indexTreeC(core)
      observed <- G.observeC(core)
      current = source._2.state.candidate.exists(candidate => candidate.head == source._2.baseHead && candidate.tree == tree) &&
        observed.dirty.filter(d => S.owned(d.path, payload.state.input.ownedPaths)).forall(_.worktree == ' ')
      response <- if (current) _progress_current_c(h, definition, store, source._1, source._2, core, depth)
        else _restart_candidate_c(h, definition, store, source._1, source._2, core, depth)
    } yield response
    else _progress_current_c(h, definition, store, record, payload, core, depth)

  private def _save_validation_error_c[A](h: Host, store: WorkflowComponentStorage, intent: InstanceRecord,
    executing: Payload, check: GoalPhaseNativeValidation.Check, kind: String,
    cause: org.goldenport.Conclusion, core: ActionCall.Core,
    observation: Option[WorkflowValidation.NativeObservation] = None): Consequence[A] = {
    val saved = for {
      raw <- org.goldenport.cncf.observability.ConclusionDiagnostics.classify(cause).toRecord.toJsonStringC
      json <- io.circe.parser.parse(raw).fold(error => invalid(error.message), Consequence.success)
      _ <- if (json.isObject) Consequence.unit else invalid("Validation error has no structured conclusion")
      error = RepositorySyncNativeProgressStore.ValidationExecutionError(check.identity,
        intent.identity.value + ":standalone-state:" + intent.revision.value, kind, json, observation.map(_.asJson))
      _ <- if (RepositorySyncNativeProgressStore.validExecutionError(error, check.native)) Consequence.unit
        else invalid("Returned validation error evidence crosses its selected check")
      _ <- saveC(h, store, intent, executing.copy(state = executing.state.copy(validationExecutionError = Some(error))), core)
    } yield ()
    saved match {
      case Consequence.Success(_) => Consequence.Failure(cause)
      case Consequence.Failure(storageCause) => Consequence.Failure(storageCause ++ cause)
    }
  }

  private def _progress_current_c(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    record: InstanceRecord, payload: Payload, core: ActionCall.Core, depth: Int): Consequence[V.StandaloneFixView] = {
    val s = payload.state
    if (depth > 36) invalid("Bounded native progress exceeded its finite check batch")
    else if (delegation && !DelegateTask.requester(s.input) && payload.dependencyDelivery.exists(_.mode == DependencyDevelopmentDelivery.assignedChat)) for {
      permit <- AssignedDevelopmentChatQueue.permitC(h, definition, store, record, s, core)
      response <- if (permit && payload.queueActivated.isEmpty) for {
        _ <- if (s.stage == "Implement" && s.candidate.isEmpty && s.receipts.isEmpty && s.semanticReference.isEmpty && s.commit.isEmpty)
          Consequence.unit else invalid("Queue activation cannot replace already executed work")
        observed <- G.observeC(core)
        _ <- if (observed.branch == payload.branch && !observed.dirty.exists(d => S.owned(d.path, s.input.ownedPaths) ||
            d.renamedFrom.exists(S.owned(_, s.input.ownedPaths)))) Consequence.unit
          else invalid("Queued request waits for its selected clean ownership; no predecessor edits are captured")
        activated = payload.copy(baseHead = observed.head, unrelated = Some(observed.dirty),
          queueActivated = Some(record.identity.value + ":queue-activation:" + record.revision.next.value))
        saved <- saveC(h, store, record, activated, core)
        next <- _progress_unqueued_c(h, definition, store, saved, activated, core, depth)
      } yield next
      else if (permit) _progress_unqueued_c(h, definition, store, record, payload, core, depth)
        else Consequence.success(view(record, s, "Wait", "Assigned development chat FIFO retains this request; another request is active, or this request is explicitly held/cancelled"))
    } yield response
    else _progress_unqueued_c(h, definition, store, record, payload, core, depth)
  }

  private def _progress_unqueued_c(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    record: InstanceRecord, payload: Payload, core: ActionCall.Core, depth: Int): Consequence[V.StandaloneFixView] = {
    val s = payload.state
    s.stage match {
      case "DependencyChangeRequired" => Consequence.success(view(record, s, "DependencyChangeRequired", s.message))
      case "ResultReceived" | "Adopted" if delegation && record.lifecycle == Lifecycle.Active &&
          ManagedDevelopmentBoundedWork.chatCompletionRoute(h, payload) &&
          (payload.dependencyDelivery.nonEmpty || s.delivery.exists(_.observations.exists(_.event == "completion-received"))) &&
          !s.delivery.exists(_.observations.exists(_.event == "defer")) => for {
        continuation <- ManagedDevelopmentBoundedWork.chatContinuationC(h, payload, core)
        next = s.copy(stage = "Adopted", delivery = s.delivery.map(d =>
          d.copy(managedContinuation = continuation.map(_._1).orElse(d.managedContinuation))),
          message = "Development chat completion retained; continue the original requester work")
        updated = payload.copy(state = next)
        saved <- if (next == s) Consequence.success(record) else saveC(h, store, record, updated, core)
        result <- continuation match {
          case None => Consequence.success(view(saved, next, "Terminal", next.message))
          case Some((_, actual)) => NativeWorkflowOperationOutput.goalWorkRequestC(actual, core).map(original =>
            view(saved, next, "Request", next.message).copy(work = original.work.map(_.toRecord()),
              issuedWorkContext = original.issuedWorkContext, submitOperation = original.submitOperation,
              submitSessionId = original.submitSessionId, resultType = original.resultType))
        }
      } yield result
      case "AwaitResult" if delegation && ManagedDevelopmentBoundedWork.localReceiptRoute(h, payload) => for {
        next <- ManagedDevelopmentBoundedWork.collectC(h, store, definition, s, core)
        saved <- if (next == s) Consequence.success(record) else saveC(h, store, record, payload.copy(state = next), core)
      } yield view(saved, next, "Wait", next.message).copy(controlSummary =
        DelegateTaskDeliveryService.receiptGuidance(h, payload.copy(state = next)).map(GoalPhaseNativeMetadata.record))
      // Receipt is a confirmed transport stage, not requester adoption. Advance
      // passively exposes it until the existing explicit delivery owner acts.
      case "AwaitResult" | "ResultReceived" if delegation =>
        Consequence.success(view(record, s, "Wait", s.message).copy(controlSummary =
          DelegateTaskDeliveryService.receiptGuidance(h, payload).map(GoalPhaseNativeMetadata.record)))
      case "Adopted" if managedIntegrationPending(h, payload) => for {
        _ <- if (record.lifecycle == Lifecycle.Active) Consequence.unit else invalid(
          "Managed requester integration requires its retained active adoption frontier; a historical completed adoption cannot be reopened by Advance")
        resumed <- ManagedDevelopmentBoundedWork.continuationC(h, store, definition, s, core, payload.managedDependency)
        next = resumed._1
        saved <- if (next == s) Consequence.success(record) else saveC(h, store, record, payload.copy(state = next), core)
        retained <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
        result <- resumed._2 match {
          case None => Consequence.success(view(saved, retained.state, "Wait", retained.state.message))
          case Some(actual) => for {
            original <- NativeWorkflowOperationOutput.goalWorkRequestC(actual, core)
          } yield view(saved, retained.state, "Request", retained.state.message).copy(work = original.work.map(_.toRecord()),
            issuedWorkContext = original.issuedWorkContext, submitOperation = original.submitOperation,
            submitSessionId = original.submitSessionId, resultType = original.resultType)
        }
      } yield result
      case "ValidationRecoveryReady" if delegation && depth == 0 && payload.validationCaptureReservation.isEmpty => for {
        direction <- payload.validationRecovery.map(Consequence.success).getOrElse(invalid("Recovery direction is absent"))
        _ <- if (direction.frontierRevision > 0 && record.revision.value == direction.frontierRevision + 1)
          Consequence.unit else invalid("Recovery direction is not the immediate old frontier successor")
        port <- store.bindMechanicalC(advanceOperation, stateCodec)
        old <- port.loadRetainedC(reference(record.identity.value, direction.frontierRevision))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(invalid("Original validation intent checkpoint is absent")))
        original <- loadPayloadC(store, record.identity.value, direction.frontierRevision, core)
        ready <- S.validationRecoveryReadyC(original.state)
        _ <- if (_durable_recovery(original) && payload == _durable_recovery_ready(original, ready, direction) &&
          old.receipt.next.revision.value == direction.frontierRevision && old.receipt.next.identity == record.identity)
          Consequence.unit else invalid("Recovery successor differs from the retained managed intent and exact direction")
        target <- DelegateTaskValidationRecovery.observeC(h, old.receipt.next, original, core)
        _ <- if (target == direction.target) Consequence.unit
          else invalid("Recovery source, availability or selected policy changed; obtain a current description")
        check = s.selected(s.receipts.size)
        _ <- _focused_test_program_c(core, payload.root, check)
        estimate <- _recovery_estimate_c(original, check, core)
        response <- managedValidationC(h, definition, store, record, payload.copy(state = s.copy(stage = "Validate")),
          check, core, depth, launch = true, estimate = estimate)
      } yield response
      case "ValidationRecoveryReady" if delegation && depth == 0 => for {
        direction <- payload.validationRecovery.map(Consequence.success).getOrElse(invalid("Recovery direction is absent"))
        _ <- if (direction.frontierRevision > 0 && record.revision.value == direction.frontierRevision + 1)
          Consequence.unit else invalid("Recovery direction is not the immediate old frontier successor")
        port <- store.bindMechanicalC(advanceOperation, stateCodec)
        old <- port.loadRetainedC(reference(record.identity.value, direction.frontierRevision))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(invalid("Original validation intent checkpoint is absent")))
        original <- loadPayloadC(store, record.identity.value, direction.frontierRevision, core)
        reservation <- payload.validationCaptureReservation.map(Consequence.success)
          .getOrElse(invalid("Planned validation capture reservation is absent"))
        ready <- S.validationRecoveryReadyC(original.state)
        expected = original.copy(state = ready,
          validationRecovery = Some(direction), validationCaptureReservation = Some(reservation))
        _ <- if (payload == expected && old.receipt.next.revision.value == direction.frontierRevision &&
          old.receipt.next.identity == record.identity) Consequence.unit
          else invalid("Recovery successor differs from the retained intent and exact direction")
        target <- DelegateTaskValidationRecovery.observeC(h, old.receipt.next, original, core)
        _ <- if (target == direction.target) Consequence.unit
          else invalid("Recovery source, availability or selected policy changed; obtain a current description")
        _ <- freshC(payload, core)
        check = s.selected(s.receipts.size)
        _ <- _focused_test_program_c(core, payload.root, check)
        estimate <- _recovery_estimate_c(original, check, core)
        association = WorkflowSbtCapture.Association(target.componentInstance, record.identity.value, record.revision.next.value,
          s.participant, check.identity, check.ordinal, payload.root, payload.branch, payload.baseHead, s.candidate.get.tree)
        name = reservation.path.stripPrefix("validation/").stripSuffix(".json")
        _ <- if (WorkflowSbtCapture.associationValid(association) && reservation.association == association &&
          reservation.workspace == "sm-workflow-validation-artifacts" && reservation.artifactBytes == WorkflowSbtCapture.maximumArtifactBytes &&
          name.matches("[A-Za-z0-9_-]{1,200}") && reservation.path == "validation/" + name + ".json") Consequence.unit
          else invalid("New validation intent differs from its planned artifact association")
        intent <- S.intentC(s.copy(stage = "Validate", pendingCheck = None))
        executing = payload.copy(state = intent, validationCaptureReservation = Some(reservation))
        _ <- recoveryCapacityC(h, record, executing, check, association, target, estimate)
        _ <- probeRecoveryFileC(core, name)
        _ <- freshC(payload, core)
        savedIntent <- saveC(h, store, record, executing, core)
        actual <- E.repositoryValidationAttemptC(core, check.ordinal, check.kind, check.managedWorkspace,
          estimate = estimate, lintBase = Some(payload.baseHead), expectedWorkspaceRoot = check.managedWorkspace.map(_ => java.nio.file.Paths.get(payload.root)),
          testScope = if (check.managedWorkspace.nonEmpty) check.effectiveTestScope else org.goldenport.cncf.processexecution.SbtTestScope.Full,
          testOnlySuites = check.testOnlySuites)
        response <- observeValidationC(h, definition, store, savedIntent, executing, check, check.kind, actual, core, depth)
      } yield response
      case "Inspect" if s.input.kind == S.compatibilityReviewKind => for {
        candidate <- _compatibility_candidate_c(payload, core)
        next <- S.candidateC(s, candidate)
        updated = payload.copy(state = next)
        saved <- saveC(h, store, record, updated, core)
        result <- _progress_c(h, definition, store, saved, updated, core, depth + 1)
      } yield result
      case "Inspect" if s.input.commitSelection.nonEmpty => _prepare_commit_c(h, definition, store, record, payload, core, depth)
      case "Inspect" => for {
        source <- _implementation_source_c(h, store, record, payload, core)
        active = source._2
        observed <- G.observeC(core)
        index <- G.indexTreeC(core)
        paths = formattingPaths(active.state.candidate.map(_.tree), index, observed.dirty,
          path => S.owned(path, active.state.input.ownedPaths) && S.permitted(path, active.state.input) &&
            managedInventoryAllows(active, path))
        workspace = RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository")
        progress = FormattingProgress(index, workspace, paths, 0, Vector.empty)
        prepared <- saveC(h, store, source._1, active.copy(state = active.state.copy(stage = "FormattingReady"),
          formatting = Some(progress)), core)
        retained <- loadPayloadC(store, prepared.identity.value, prepared.revision.value, core)
        result <- _progress_c(h, definition, store, prepared, retained, core, depth + 1)
      } yield result
      case "FormattingReady" => _format_candidate_c(h, definition, store, record, payload, core, depth)
      case "FormattingIntent" => Consequence.success(view(record, s, "Wait",
        "Formatter application was issued without a retained result; observe the original effect before any retry"))
      case "FormattingComplete" => for {
        _ <- implementationFreshC(payload, core)
        progress <- payload.formatting.map(Consequence.success).getOrElse(invalid("Formatting completion has no checkpoint"))
        index <- G.indexTreeC(core)
        _ <- if (index == progress.index) Consequence.unit else invalid("Formatting completion crosses the candidate index")
        workspace <- WorkspaceId.parseC(progress.workspace)
        _ <- progress.effects.filter(e => Set("changed", "unchanged", "excluded", "parse-error")(e.disposition))
          .foldLeft(Consequence.unit) { (prior, effect) => prior.flatMap { _ => for {
            path <- WorkspaceFilePath.parseC(effect.path)
            bytes <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), path, FileRepresentation.Identity,
              FileReadPolicy(org.goldenport.cncf.resource.ResourceReadLimits(1048576)))
            expected = if (effect.disposition == "changed") effect.after else effect.before
            _ <- if (bytes.bytes.exists(value => expected.contains(GoalPhaseNativeScalaCleanup.hashBytes(value.toArray)))) Consequence.unit
              else invalid("Formatted source changed before candidate capture")
          } yield () }}
        // Persist before any staging/read effect. A loaded intent cannot replay it.
        intent <- saveC(h, store, record, payload.copy(state = s.copy(stage = "CandidateIntent")), core)
        observed <- captureC(h, payload, core)
        next <- observed match {
          case Right(candidate) => S.candidateC(s.copy(stage = "Inspect"), candidate)
          case Left(reason) => Consequence.success(s.copy(stage = "Human", message = reason))
        }
        saved <- saveC(h, store, intent, payload.copy(state = next), core)
        retained <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
        result <- _progress_c(h, definition, store, saved, retained, core, depth + 1)
      } yield result
      case "CandidateIntent" | "SelectedValidationCandidateIntent" | "CandidateContinuationIntent" =>
        _restart_candidate_c(h, definition, store, record, payload, core, depth)
      case "SelectedValidationCandidateReady" => for {
        intent <- saveC(h, store, record, payload.copy(state = s.copy(stage = "SelectedValidationCandidateIntent")), core)
        observed <- captureC(h, payload, core, remainingOnly = true)
        next <- observed match {
          case Right(candidate) if s.candidate.contains(candidate) =>
            S.continueUnverifiedValidationC(s.copy(stage = "Wait"))
          case Right(candidate) => S.candidateC(s.copy(stage = "Inspect"), candidate)
          case Left(reason) => Consequence.success(s.copy(stage = "Human", message = reason))
        }
        retained = payload.copy(state = next)
        saved <- saveC(h, store, intent, retained, core)
        persisted <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
        response <- _progress_c(h, definition, store, saved, persisted, core, depth + 1)
      } yield response
      case "CandidateContinuationReady" if delegation => for {
        _ <- DelegateTaskCandidateContinuation.currentC(h, record, payload, core)
        intent <- saveC(h, store, record, payload.copy(state = s.copy(stage = "CandidateContinuationIntent")), core)
        observed <- captureC(h, payload, core, remainingOnly = true)
        next <- observed match {
          case Right(candidate) => S.candidateC(s.copy(stage = "Inspect"), candidate)
          case Left(reason) => Consequence.success(s.copy(stage = "Human", message = reason))
        }
        retained = payload.copy(state = next)
        saved <- saveC(h, store, intent, retained, core)
        persisted <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
        result <- _progress_c(h, definition, store, saved, persisted, core, depth + 1)
      } yield result
      case "Validate" if s.selected.lift(s.receipts.size).exists(_.native.nonEmpty) => for {
        _ <- freshC(payload, core)
        check = s.selected(s.receipts.size)
        request <- check.native.map(Consequence.success).getOrElse(invalid("Native validation request is missing"))
        plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(core)
        workspaces <- plan.hcursor.get[Vector[Json]]("workspaces").fold(e => invalid(e.message), Consequence.success)
        bindings <- plan.hcursor.get[Vector[Json]](if (request.profile.nonEmpty) "flutterPrograms" else "validationChecks").fold(e => invalid(e.message), Consequence.success)
        matching = bindings.filter(row => row.hcursor.get[String]("target").contains(request.workspace) &&
          row.hcursor.get[String]("identity").contains(request.binding) &&
          (if (request.profile.nonEmpty) row.hcursor.get[String]("profile").toOption == request.profile
           else row.hcursor.get[String]("checkIdentity").contains(request.check)))
        _ <- if (check.scopeValid && request.check == check.identity && matching.size == 1 && request.fixedBinding.contains(matching.head) &&
          workspaces.count(row => row.hcursor.get[String]("identity").contains(request.workspace) &&
            row.hcursor.get[String]("root").contains(payload.root)) == 1) Consequence.unit
          else invalid("Native validation binding or workspace differs from its selected candidate")
        intent <- S.intentC(s)
        executing = payload.copy(state = intent)
        savedIntent <- saveC(h, store, record, executing, core)
        attempt <- E.commonValidationAttemptC(core, request,
          Some(reason => _save_validation_error_c(h, store, savedIntent, executing, check, "returned-error", reason, core)))
        response <- attempt match {
          case E.CommonValidationAttempt.Observed(observation) => for {
            _ <- WorkflowValidation.prerequisiteConclusion(observation) match {
              case Some(cause) => _save_validation_error_c(h, store, savedIntent, executing, check,
                "prerequisite-unavailable", cause, core, Some(observation))
              case None => Consequence.unit
            }
            receipt = RepositorySyncNativeMergeValidation.nativeReceipt(check.identity, observation)
            windowLimit <- _goal_task_window_limit_c(store, savedIntent, executing, core)
            next <- S.observedC(intent, receipt, windowLimit)
            references <- recordCheckEvidenceC(h, core, record.identity.value, savedIntent.revision.value, receipt)
            retained = executing.copy(state = next.copy(evidenceReferences = next.evidenceReferences ++ references))
            saved <- saveC(h, store, savedIntent, retained, core)
            result <- _progress_c(h, definition, store, saved, retained, core, depth + 1)
          } yield result
          case E.CommonValidationAttempt.AdmissionRejected(reason) =>
            _save_validation_error_c(h, store, savedIntent, executing, check, "admission-rejected", reason, core)
          case E.CommonValidationAttempt.Uncertain(reason) =>
            _save_validation_error_c(h, store, savedIntent, executing, check, "uncertain", reason, core)
        }
      } yield response
      case "Validate" => for {
        _ <- freshC(payload, core)
        check = s.selected(s.receipts.size)
        _ <- s.input.compatibilityReview.fold(_focused_test_program_c(core, payload.root, check))(compatibility =>
          _compatibility_review_programs_c(core, payload.root, compatibility, s.selected, Some(check.identity)))
        estimated <- EstimatedValidationExecution.selectedC(core, check.ordinal, check.kind, check.managedWorkspace)
        _ <- if (!estimated || s.input.kind != S.compatibilityReviewKind) Consequence.unit
          else invalid("Compatibility review requires a registered TestOnly that does not launch separate TestCompile preparation")
        compilation = payload.validationCompilations.toVector.flatten.find(c =>
          c.ordinal == check.ordinal && c.workspace == check.managedWorkspace && c.sourceTree == s.candidate.get.tree)
        response <- if (estimated && compilation.isEmpty)
          managedValidationC(h, definition, store, record, payload, check, core, depth, launch = true, preparation = true)
        else for {
          estimate <- if (estimated) EstimatedValidationExecution.estimateC(core, check.ordinal, s.candidate.get.tree,
            "Adopted change-specific check: " + check.identity, compilation.get, check.managedWorkspace,
            check.testOnlySuites).map(value => Some(value.estimate))
            else Consequence.success(None)
          result <- managedValidationC(h, definition, store, record, payload, check, core, depth, launch = true, estimate = estimate)
        } yield result
      } yield response
      case "Wait" if delegation && S.validationRecoveryIndexC(s).isSuccess =>
        Consequence.success(view(record, s, "Wait",
          "Recorded Incomplete and successful prefix retained. Describe DelegateTask repair continuation for RepairBeforeRetry when eligible, or validation recovery for one same-check attempt. Independent exact Human direction and separate Advance are required."))
      case "Wait" if s.input.kind == S.compatibilityReviewKind =>
        Consequence.success(view(record, s, "Wait", s.message))
      // Other standalone and distinct unverified continuation behavior remains unchanged.
      case "Wait" if depth == 0 && s.receipts.lastOption.exists(r =>
          r.managedSbt.exists(_.termination != "termination-unconfirmed") || r.processObservation.exists(process =>
            process.termination != org.goldenport.cncf.processexecution.ProcessExecutionTermination.TerminationUnconfirmed)) &&
          !(delegation && s.receipts.lastOption.flatMap(_.sbt).exists(f => WorkflowSbtCapture.selectedKind(f.kind) &&
            f.outcome == WorkflowSbtValidation.Outcome.Incomplete)) =>
        _restart_candidate_c(h, definition, store, record, payload, core, depth)
      case "Wait" if depth > 0 => Consequence.success(view(record, s, "Wait", s.message))
      case "ValidationIntent" | "ValidationPreparationIntent" if payload.validationSbtIntent.nonEmpty =>
        s.selected.lift(s.receipts.size).map(check =>
          managedValidationC(h, definition, store, record, payload, check, core, depth, launch = false,
            preparation = s.stage == "ValidationPreparationIntent"))
          .getOrElse(invalid("Managed check selection is absent"))
      case "ValidationIntent" if s.validationExecutionError.nonEmpty =>
        val failure = s.validationExecutionError.get
        for {
        _ <- if (record.revision.value > 1 && s.pendingCheck.contains(failure.check) && s.selected.lift(s.receipts.size).exists(c =>
          c.identity == failure.check && c.native.nonEmpty && RepositorySyncNativeProgressStore.validExecutionError(failure, c.native)) &&
          failure.intent == record.identity.value + ":standalone-state:" + (record.revision.value - 1) &&
          failure.conclusion.isObject) Consequence.unit else invalid("Returned validation error crosses its original intent")
        original <- loadPayloadC(store, record.identity.value, record.revision.value - 1, core)
        _ <- if (original == payload.copy(state = s.copy(validationExecutionError = None))) Consequence.unit
          else invalid("Returned validation error changed the original selected intent")
        _ <- freshC(payload, core)
        next <- S.returnedValidationRetryC(s, failure.intent)
        saved <- saveC(h, store, record, payload.copy(state = next), core)
        result <- _progress_c(h, definition, store, saved, payload.copy(state = next), core, depth + 1)
      } yield result
      case "Wait" | "ValidationIntent" | "ValidationPreparationIntent" =>
        invalid(
          "The previous validation has no confirmed terminal result. Collect the original invocation if it is running; " +
            "confirm its end before restarting checks. Source, history and repair counters remain retained.")
      case "AdmissionBlocked" if payload.validationCaptureReservation.nonEmpty || payload.validationRecovery.nonEmpty =>
        Consequence.success(view(record, s, "Wait",
          "The reserved attempt did not start; no new validation intent is authorized by this checkpoint"))
      case "AdmissionBlocked" => for {
        _ <- freshC(payload, core)
        next = s.copy(stage = "Validate", message = "Ordinary preparation continuation of confirmed unstarted selected work")
        saved <- saveC(h, store, record, payload.copy(state = next), core)
        response <- _progress_c(h, definition, store, saved, payload.copy(state = next), core, depth + 1)
      } yield response
      case "Assess" => for {
        _ <- if (s.recoveredValidation.isEmpty) freshC(payload, core) else Consequence.unit
        next <- S.assessC(s)
        saved <- saveC(h, store, record, payload.copy(state = next), core)
        retained <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
        result <- _progress_c(h, definition, store, saved, retained, core, depth + 1)
      } yield result
      case "Repair" if s.receipts.lastOption.exists(_.sbt.exists(facts =>
          facts.kind == WorkflowSbtValidation.Kind.FixCheck && facts.outcome == WorkflowSbtValidation.Outcome.Failed)) =>
        WorkflowFixCheckPolicy.globalEnabledC(core).flatMap {
          case false => Consequence.success(view(record, s, "Wait",
            "The actual FixCheck failure remains recorded. The workflow setting disabled new FixCheck repair."))
          case true => _repair_source_c(h, store, record, payload, core)
            .flatMap(source => _route_included_ai_c(h, store, source._1, source._2, core))
        }
      case "Repair" => for {
        source <- _repair_source_c(h, store, record, payload, core)
        response <- _route_included_ai_c(h, store, source._1, source._2, core)
      } yield response
      case "Implement" => for {
        source <- _implementation_source_c(h, store, record, payload, core)
        response <- _route_included_ai_c(h, store, source._1, source._2, core)
      } yield response
      case "Review" => _route_included_ai_c(h, store, record, payload, core)
      case "DeliveryAcceptance" => _route_included_ai_c(h, store, record, payload, core)
      case "RecordsReady" if task => recordsC(h, store, record, payload, core)
      case "NoChange" if task && recordPaths(h, payload).nonEmpty && payload.records.isEmpty => commitC(h, store, record, payload, core)
      case "CommitReady" if s.input.commitSelection.nonEmpty => _commit_existing_c(h, store, record, payload, core)
      case "CommitIntent" | "CommitUnknown" | "CommitFailed" if s.input.commitSelection.nonEmpty =>
        _collect_commit_c(h, store, record, payload, core)
      case "CommitReady" => commitC(h, store, record, payload, core)
      case "CommitIntent" | "CommitUnknown" => reconcileC(h, store, record, payload, core)
      // A failed process may already have committed (for example a later hook
      // failed). Observe its actual effect; a nonzero exit is no retry authority.
      case "CommitFailed" if task => reconcileC(h, store, record, payload, core)
      case "CommitFailed" => Consequence.success(view(record, s, "Incomplete", s.message))
      case "Completed" | "NoChange" if delegation => _deliver_c(h, store, record, payload, core)
      case "HygieneReady" if delegation => hygieneC(h, store, record, payload, core)
      case "PublicationWait" if delegation => _deliver_c(h, store, record, payload, core)
      case "DispatchReady" => Consequence.success(view(record, s, "Dispatch", s.message).copy(controlSummary =
        DelegateTaskDeliveryService.receiptGuidance(h, payload).map(GoalPhaseNativeMetadata.record)))
      case "ReturnReady" => Consequence.success(view(record, s, "Return", s.message))
      case "Returned" | "Adopted" if delegation => Consequence.success(view(record, s, "Terminal", s.message))
      case "Completed" | "Accepted" | "NoChange" | "NotCommitted" =>
        loadPayloadC(store, record.identity.value, record.revision.value, core)
          .map(saved => view(record, saved.state, "Terminal", saved.state.message))
      case "Human" => Consequence.success(view(record, s, "Human", s.message))
      case _ => invalid(
        "Cannot select a confirmed successful execution stage from retained state " + s.stage + ". " +
          "Original source, results and counters remain retained; resolve this state before executing effects.")
    }
  }
  private def _route_included_ai_c(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] =
    BoundedWorkIncludedAi.routeC(this, h, store, from, payload, core,
      (record, selected, exclusion) => _issue_c(h, store, record, selected, core, exclusion))

  private def _format_candidate_c(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    record: InstanceRecord, payload: Payload, core: ActionCall.Core, depth: Int): Consequence[V.StandaloneFixView] = for {
    progress <- payload.formatting.map(Consequence.success).getOrElse(invalid("Formatting checkpoint is absent"))
    _ <- if (progress.next >= 0 && progress.next <= progress.paths.size && progress.paths.distinct == progress.paths &&
      progress.pendingPath.isEmpty && progress.pendingHash.isEmpty && progress.configurationHash.isEmpty &&
      progress.paths.forall(path => GoalPhaseNativeScalaCleanup.boundedFormatterPath(path) &&
        S.owned(path, payload.state.input.ownedPaths) && S.permitted(path, payload.state.input) && managedInventoryAllows(payload, path)))
      Consequence.unit else invalid("Formatting checkpoint crosses its selected source paths")
    _ <- implementationFreshC(payload, core)
    index <- G.indexTreeC(core)
    _ <- if (index == progress.index) Consequence.unit else invalid("Formatting candidate index changed")
    configured <- if (progress.next < progress.paths.size)
      GoalPhaseNativeScalaCleanup.boundedFormatterConfiguredC(core, java.nio.file.Path.of(payload.root), progress.workspace) else Consequence.success(false)
    result <- if (progress.next == progress.paths.size || !configured) {
      val next = payload.copy(state = payload.state.copy(stage = "FormattingComplete"))
      for {
        saved <- saveC(h, store, record, next, core)
        response <- _progress_c(h, definition, store, saved, next, core, depth + 1)
      } yield response
    } else if (depth >= 28) Consequence.success(view(record, payload.state, "Wait",
      "Formatting progress retained; continue the remaining selected files"))
    else for {
      plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(core)
      workspaces <- plan.hcursor.get[Vector[Json]]("workspaces").fold(e => invalid(e.message), Consequence.success)
      _ <- if (workspaces.count(row => row.hcursor.get[String]("identity").contains(progress.workspace) &&
        row.hcursor.get[String]("root").contains(payload.root)) == 1) Consequence.unit
        else invalid("Formatting workspace does not match the admitted physical worktree")
      path = progress.paths(progress.next)
      target <- GoalPhaseNativeScalaCleanup.boundedFormatterTargetC(core, java.nio.file.Paths.get(payload.root),
        progress.workspace, record.identity.value + ":bounded-format:" + record.revision.value, path)
      response <- target match {
        case None =>
          val next = payload.copy(state = payload.state.copy(stage = "FormattingComplete"))
          for {
            saved <- saveC(h, store, record, next, core)
            response <- _progress_c(h, definition, store, saved, next, core, depth + 1)
          } yield response
        case Some(preview) => for {
          _ <- if (preview.files.size == 1 && preview.files.head.value == path &&
            preview.configuration.sources.size == 1 && preview.configuration.sources.head.path.value == path)
            Consequence.unit else invalid("Formatter target crosses the selected source")
          _ <- implementationFreshC(payload, core)
          before <- G.indexTreeC(core)
          _ <- if (before == progress.index) Consequence.unit else invalid("Formatter target became stale")
          hash = preview.configuration.sources.head.sha256
          intentProgress = progress.copy(pendingPath = Some(path), pendingHash = Some(hash),
            configurationHash = Some(preview.configuration.sha256))
          intent = payload.copy(state = payload.state.copy(stage = "FormattingIntent"), formatting = Some(intentProgress))
          savedIntent <- saveC(h, store, record, intent, core)
          application = ScalaToolApplyTarget(preview, preview.files)
          attempt <- WorkflowScalaToolProcess.scalafmtApplyC(core, application)
          outcome = BoundedWorkRuntime._format_result(application, hash, attempt)
          (status, effects) = outcome
          nextProgress = progress.copy(next = if (status == "parse-error") progress.paths.size else progress.next + 1,
            effects = progress.effects ++ effects)
          next = payload.copy(state = payload.state.copy(stage = if (status == "uncertain") "Human" else "FormattingReady",
            message = if (status == "uncertain") "Formatter result or partial effect is uncertain; inspect retained facts before continuing"
              else if (status == "parse-error") "Formatter reported a syntax error; obtain compiler diagnostics before repair"
              else payload.state.message), formatting = Some(nextProgress))
          saved <- saveC(h, store, savedIntent, next, core)
          response <- if (status == "uncertain") Consequence.success(view(saved, next.state, "Human", next.state.message))
            else _progress_c(h, definition, store, saved, next, core, depth + 1)
        } yield response
      }
    } yield response
  } yield result


  private def captureC(h: Host, payload: Payload, core: ActionCall.Core, remainingOnly: Boolean = false): Consequence[Either[String, S.Candidate]] = for {
    native <- G.inspectC(core)
    before = native.observed
    root <- G.rootC(core)
    owners = payload.state.input.ownedPaths
    outside = before.dirty.filter(d => !S.owned(d.path, owners) && d.index != ' ' && d.index != '?')
    observed <- if (root != payload.root || before.branch != payload.branch || before.head != payload.baseHead ||
      native.mergeHead.nonEmpty || before.dirty.exists(_.unmerged) || !dirtyCovers(payload, before.dirty) || outside.nonEmpty)
      Consequence.success(Left("Candidate selection requires Human: adopted paths=" + owners.mkString(", ") +
        "; observed root=" + root + "; branch=" + before.branch + "; HEAD=" + before.head +
        "; actual changes=" + before.dirty.map(d => s"${d.index}${d.worktree} ${d.path}").mkString(", ") +
        "; select which current changes belong to the original Task before staging or validation"))
      else for {
        _ <- (if (remainingOnly) DelegateTaskCandidateContinuation.remainingPaths(payload.state.input, before.dirty)
          else owners.filter(path => before.dirty.exists(d => S.owned(d.path, Vector(path)) && d.worktree != ' ')))
          .foldLeft(Consequence.unit) { (previous, path) => previous.flatMap(_ =>
            E.stageGoalCandidateC(core, h.paths.indexOf(path) + 1).flatMap(_.valueC).map(_ => ())) }
        head <- GitObjectId.parseC(payload.baseHead)
        selected <- E.executeGitC(core, GitOperation.PendingPaths(head)).flatMap(_.valueC)
        diff <- E.executeGitC(core, GitOperation.PendingDiff(head)).flatMap(_.valueC)
        tree <- G.indexTreeC(core)
        after <- G.observeC(core)
      } yield if (after.head == before.head && dirtyCovers(payload, after.dirty) &&
        after.dirty.filter(d => S.owned(d.path, owners)).forall(_.worktree == ' ') &&
        selected.forall(p => S.owned(p.value, owners) && managedInventoryAllows(payload, p.value)))
        Right(S.Candidate(before.head, tree, selected.map(_.value), diff.text))
        else Left("Candidate selection requires Human: current index/worktree no longer resolves the adopted paths=" +
          owners.mkString(", ") + "; actual index paths=" + selected.map(_.value).mkString(", ") +
          "; select the intended candidate before validation")
  } yield observed

  private def _compatibility_candidate_c(payload: Payload, core: ActionCall.Core): Consequence[S.Candidate] = for {
    root <- G.rootC(core)
    observed <- G.observeC(core)
    _ <- if (root == payload.root && observed.branch == payload.branch && observed.head == payload.baseHead &&
      payload.state.input.compatibilityReview.exists(_.matchesCandidate(observed.head, observed.tree)) &&
      observed.dirty.isEmpty) Consequence.unit
      else invalid("Compatibility review requires the exact qualified successor commit in a clean worktree")
    index <- G.indexTreeC(core)
    _ <- if (index == observed.tree) Consequence.unit
      else invalid("Compatibility review requires the index to match the committed tree")
  } yield S.Candidate(observed.head, observed.tree, Vector.empty, "")

  private[admission] def freshC(payload: Payload, core: ActionCall.Core): Consequence[Unit] =
    if (payload.state.input.kind == S.compatibilityReviewKind) _compatibility_candidate_c(payload, core).flatMap(actual =>
      if (payload.state.candidate.contains(actual)) Consequence.unit
      else invalid("Compatibility review cannot accept evidence for a different committed candidate"))
    else if (payload.state.input.commitSelection.isEmpty) _fresh_index_c(payload, core)
    else _commit_unchanged_c(payload, core).flatMap(same => if (same) Consequence.unit
      else invalid("The selected content changed; previous checks cannot be accepted for different bytes"))

  private def _fresh_index_c(payload: Payload, core: ActionCall.Core): Consequence[Unit] = for {
    root <- G.rootC(core)
    current <- G.observeC(core)
    tree <- G.indexTreeC(core)
    _ <- if (root == payload.root && current.branch == payload.branch && current.head == payload.baseHead &&
      payload.state.candidate.exists(c => c.head == current.head && c.tree == tree &&
        c.paths.forall(managedInventoryAllows(payload, _))) &&
      dirtyCovers(payload, current.dirty) && current.dirty.filter(d => S.owned(d.path, payload.state.input.ownedPaths)).forall(_.worktree == ' ')) Consequence.unit
      else invalid("Actual candidate changed; previous checks cannot be accepted for different bytes")
  } yield ()

  /** Delivery evaluation is read-only over the actual committed source. */
  private[admission] def _delivery_fresh_c(payload: Payload, core: ActionCall.Core): Consequence[Unit] =
    payload.deliveryContinuations.flatMap(_.lastOption).flatMap(_.qualification)
      .flatMap(q => q.managementCompletion.map(q -> _)) match {
      case Some((qualification, completion)) => payload.state.commit.filter(commit =>
        qualification.sourceCommit == commit.identity && qualification.sourceTree == commit.tree) match {
        case Some(commit) => DelegateTaskDeliveryContinuation.managementSourceC(completion, commit,
          payload.state.input.ownedPaths, payload.root, payload.branch, core)
        case None => invalid("Delivery management completion has no retained qualified source")
      }
      case None => for {
        root <- G.rootC(core)
        current <- G.observeC(core)
        tree <- G.indexTreeC(core)
        _ <- if (root == payload.root && current.branch == payload.branch &&
          payload.state.commit.exists(c => c.identity == current.head && c.tree == tree) &&
          (payload.managedDependency.isEmpty || current.dirty.isEmpty)) Consequence.unit
          else invalid("Delivery acceptance changed committed source")
      } yield ()
    }

  private def dirtyCovers(payload: Payload, dirty: Vector[G.DirtyPath]): Boolean = {
    val owners = payload.state.input.ownedPaths
    dirty.forall(d => managedInventoryAllows(payload, d.path) && d.renamedFrom.forall(managedInventoryAllows(payload, _))) &&
      dirty.filterNot(d => S.owned(d.path, owners)) == payload.unrelated.getOrElse(Vector.empty) &&
      dirty.filter(d => S.owned(d.path, owners)).forall(d => !d.unmerged && S.permitted(d.path, payload.state.input) &&
      d.renamedFrom.forall(S.permitted(_, payload.state.input)))
  }
  private[admission] def implementationFreshC(payload: Payload, core: ActionCall.Core): Consequence[Unit] = for {
    root <- G.rootC(core)
    actual <- G.observeC(core)
    _ <- if (root == payload.root && actual.branch == payload.branch && actual.head == payload.baseHead &&
      dirtyCovers(payload, actual.dirty)) Consequence.unit else invalid("Implementation crossed the retained target or unrelated work")
  } yield ()

  /** Read-only reconstruction facts for an unissued destination semantic stop.
    * Source movement within the logical boundary requires ordinary recapture;
    * it never turns retained qualification into evidence for the current bytes.
    */
  private[admission] def semanticSourceAssessmentC(payload: Payload,
    core: ActionCall.Core): Consequence[WorkflowManagementReconstruction.Assessment] = for {
    root <- G.rootC(core)
    native <- G.inspectC(core)
    tree <- G.indexTreeC(core)
    observed = native.observed
    owners = payload.state.input.ownedPaths
    compatible = root == payload.root && observed.branch == payload.branch && observed.dirty.forall { entry =>
      val endpoints = entry.path +: entry.renamedFrom.toVector
      val owned = endpoints.map(S.owned(_, owners))
      endpoints.forall(managedInventoryAllows(payload, _)) &&
        (!owned.contains(true) || owned.forall(identity) && endpoints.forall(S.permitted(_, payload.state.input)))
    }
    current = observed.head == payload.baseHead && payload.state.candidate.forall(candidate =>
      candidate.head == observed.head && candidate.tree == tree && candidate.paths.forall(managedInventoryAllows(payload, _))) &&
      observed.dirty.filter(d => S.owned(d.path, owners)).forall(_.worktree == ' ')
  } yield WorkflowManagementReconstruction.Assessment(
    if (compatible) Vector.empty else Vector("Current source crosses the retained root, branch or owned paths"),
    Vector.empty,
    if (native.mergeHead.nonEmpty || observed.dirty.exists(_.unmerged)) Vector("Current source has an unresolved merge")
      else Vector.empty,
    freshCapture = !current, retainEvidence = false)

  /** Unissued semantic work and fresh candidate capture consume current source.
    * Earlier bases and results remain diagnostic history, not restart gates.
    */
  private def _goal_task_window_limit_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    payload: Payload, core: ActionCall.Core): Consequence[Option[Int]] =
    if (delegation && payload.delegateRepairContinuation.exists(_.choice == DelegateTaskRepairContinuation.renewWindowChoice))
      DelegateTaskRepairContinuation.retainedWindowLimitC(storage, current, payload,
        core.component.get.core.instanceId.canonicalKey, core).map(Some(_))
    else if (!delegation && payload.repairContinuation.exists(_.choice == GoalTaskRepairContinuation.renewWindowChoice))
      GoalTaskRepairContinuation.retainedWindowLimitC(storage, current, payload,
        core.component.get.core.instanceId.canonicalKey, core, this).map(Some(_))
    else Consequence.success(None)

  private def _repair_source_c(h: Host, storage: WorkflowComponentStorage, from: InstanceRecord,
    payload: Payload, core: ActionCall.Core): Consequence[(InstanceRecord, Payload)] =
    if ((delegation && payload.delegateRepairContinuation.exists(_.choice == DelegateTaskRepairContinuation.renewWindowChoice)) ||
        (!delegation && payload.repairContinuation.exists(_.choice == GoalTaskRepairContinuation.renewWindowChoice))) for {
      limit <- _goal_task_window_limit_c(storage, from, payload, core)
      _ <- if (limit.exists(payload.state.automaticCount < _)) Consequence.unit
        else invalid("Renewed Task repair window is exhausted")
      _ <- freshC(payload, core)
    } yield (from, payload)
    else if (delegation && payload.state.repairWindowStart.nonEmpty) for {
      _ <- BoundedWorkRepairAllowance.delegateWindowC(storage, from, payload, core)
      next <- if (DelegateTaskRepairContinuation.startsWindow(payload)) freshC(payload, core).map(_ => (from, payload))
        else _implementation_source_c(h, storage, from, payload, core)
    } yield next
    else if (delegation && DelegateTaskRepairContinuation.hasScopedDirection(payload)) for {
      _ <- BoundedWorkRepairAllowance.delegateSourceC(storage, from, payload, core)
      _ <- freshC(payload, core)
    } yield (from, payload)
    else _implementation_source_c(h, storage, from, payload, core)

  private def _implementation_source_c(h: Host, storage: WorkflowComponentStorage, from: InstanceRecord,
    payload: Payload, core: ActionCall.Core): Consequence[(InstanceRecord, Payload)] = for {
    root <- G.rootC(core)
    observed <- G.observeC(core)
    owners = payload.state.input.ownedPaths
    _ <- if (root == payload.root && observed.branch == payload.branch && observed.dirty.forall { entry =>
      val endpoints = entry.path +: entry.renamedFrom.toVector
      val owned = endpoints.map(S.owned(_, owners))
      !entry.unmerged && endpoints.forall(managedInventoryAllows(payload, _)) &&
        (!owned.contains(true) || owned.forall(identity) && endpoints.forall(S.permitted(_, payload.state.input)))
    }) Consequence.unit else invalid("Current implementation source crosses the target or owned paths")
    active = payload.copy(baseHead = observed.head,
      unrelated = Some(observed.dirty.filterNot(d => S.owned(d.path, owners))))
    saved <- if (active.baseHead == payload.baseHead && active.unrelated == payload.unrelated) Consequence.success(from)
      else saveC(h, storage, from, active, core)
  } yield (saved, active)

  /** Candidate acquisition is repeatable; validation starts afresh afterwards.
    * Failed or incomplete captures stay in their original native checkpoints.
    */
  private def _restart_candidate_c(h: Host, definition: DefinitionBinding, storage: WorkflowComponentStorage,
    from: InstanceRecord, payload: Payload, core: ActionCall.Core, depth: Int): Consequence[V.StandaloneFixView] = for {
    _ <- if (payload.state.commit.isEmpty && payload.state.commitExecution.isEmpty) Consequence.unit
      else invalid("A retained commit must be collected through its ordinary commit owner")
    // The admitted original Review remains provenance for pending reevaluation,
    // never a verdict on the newly captured candidate. All checks run afresh.
    originalreview = Option.when(delegation && payload.delegateReviewContinuation.exists(d =>
      d.target.hcursor.downField("original").downField("resultReference").get[String]("identity").toOption == payload.state.reviewReference.map(_.identity) &&
      d.target.hcursor.downField("original").downField("resultReference").get[String]("revision").toOption == payload.state.reviewReference.map(_.revision)))(payload.state.reviewReference).flatten
    next = payload.copy(state = payload.state.copy(stage = "Inspect", candidate = None, receipts = Vector.empty,
      pendingCheck = None, reviewReference = originalreview, recoveredValidation = None,
      message = "Restarting candidate capture and checks from retained semantic work"),
      validationCompilations = None, candidateContinuation = None, validationCaptureReservation = None, validationRecovery = None,
      records = None, hygiene = None)
    saved <- saveC(h, storage, from, next, core)
    result <- _progress_c(h, definition, storage, saved, next, core, depth + 1)
  } yield result

  /** Unrelated files may move; the base, index and selected content may not. */
  private def _commit_unchanged_c(payload: Payload, core: ActionCall.Core): Consequence[Boolean] = for {
    root <- G.rootC(core)
    branch <- G.branchC(core)
    prepared <- payload.commitCandidate.map(Consequence.success).getOrElse(invalid("Commit has no prepared candidate"))
    same <- CommitExisting.freshC(core, prepared)
  } yield same && root == payload.root && branch == payload.branch &&
    payload.state.candidate.exists(c => c.head == prepared.parent && c.tree == prepared.tree)

  /** Checks run in the live worktree; the commit holds only the selected content. */
  private def _check_note(payload: Payload): String = {
    val skipped = payload.state.input.commitSelection.toVector.flatMap(_.skippedChecks)
    val executed = payload.state.receipts.map(_.identity)
    (if (executed.isEmpty) ". No check was executed" else ". Executed checks: " + executed.mkString(", ")) +
      (if (executed.nonEmpty && payload.unrelated.exists(_.nonEmpty)) " (the worktree also contained unrelated changes)" else "") +
      (if (skipped.isEmpty) "" else ". Not executed: " + skipped.mkString(", "))
  }

  private def _end_uncommitted_c(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core, message: String): Consequence[V.StandaloneFixView] = {
    val ended = payload.state.copy(stage = "NotCommitted", message = message)
    saveC(h, store, from, payload.copy(state = ended), core).map(view(_, ended, "Terminal", message))
  }

  private def _prepare_commit_c(h: Host, definition: DefinitionBinding, store: WorkflowComponentStorage,
    from: InstanceRecord, payload: Payload, core: ActionCall.Core, depth: Int): Consequence[V.StandaloneFixView] = for {
    selection <- payload.state.input.commitSelection.map(Consequence.success).getOrElse(invalid("Commit selection is absent"))
    root <- G.rootC(core)
    native <- G.inspectC(core)
    observed = native.observed
    _ <- if (root == payload.root && observed.branch == payload.branch && observed.head == payload.baseHead) Consequence.unit
      else invalid("The repository, branch or base commit changed after Start")
    _ <- if (native.mergeHead.isEmpty && !observed.dirty.exists(_.unmerged)) Consequence.unit
      else invalid("A merge is unfinished; resolve it before committing selected changes")
    paths <- CommitExisting.changedPathsC(core, observed, payload.state.input.ownedPaths)
    prepared <- if (paths.isEmpty) Consequence.success(None)
      else CommitExisting.prepareC(core, observed, paths, selection.message).map(Some(_))
    candidate <- prepared.fold(Consequence.success(S.Candidate(observed.head, observed.tree, Vector.empty, "")))(
      CommitExisting.candidateC(core, observed, _))
    next <- S.candidateC(payload.state, candidate)
    retained = payload.copy(state = next, commitCandidate = prepared)
    saved <- saveC(h, store, from, retained, core)
    result <- _progress_c(h, definition, store, saved, retained, core, depth + 1)
  } yield result

  private def _commit_existing_c(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    _ <- freshC(payload, core)
    selection <- payload.state.input.commitSelection.map(Consequence.success).getOrElse(invalid("Commit selection is absent"))
    policy <- CommitExisting.configuredPolicyC(core)
    _ <- CommitExisting.policyC(selection, policy)
    _ <- CommitExisting.hooksC(core)
    prepared <- payload.commitCandidate.map(Consequence.success).getOrElse(invalid("Commit has no prepared candidate"))
    next = payload.state.copy(stage = "CommitIntent", message = "Commit intent retained; observe the branch before any retry")
    intended = payload.copy(state = next)
    intent <- saveC(h, store, from, intended, core)
    actual <- CommitExisting.commitC(core, prepared)
    p = actual.processResult
    state = next.copy(stage = "CommitUnknown", commitExecution = Some(S.CommitExecution(actual.outcome.toString,
      prepared.changes.map(_.path), WorkflowSbtCapture.termination(p), WorkflowSbtCapture.exitCode(p),
      WorkflowSbtCapture.text(p.stdout).value, WorkflowSbtCapture.text(p.stderr).value)),
      message = "Actual commit result retained: " + actual.outcome.toString)
    retained = payload.copy(state = state)
    saved <- saveC(h, store, intent, retained, core)
    response <- _collect_commit_c(h, store, saved, retained, core)
  } yield response

  /** Only the exact prepared commit completes the request; nothing is committed again. */
  private def _collect_commit_c(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    prepared <- payload.commitCandidate.map(Consequence.success).getOrElse(invalid("Commit has no prepared candidate"))
    root <- G.rootC(core)
    branch <- G.branchC(core)
    _ <- if (root == payload.root && branch == payload.branch) Consequence.unit
      else invalid("Commit collection crosses its repository or branch")
    installed <- CommitExisting.installedC(core, prepared)
    response <- installed match {
      case CommitExisting.Installed.Committed => for {
        committed <- S.committedC(payload.state, S.Commit(prepared.commit, prepared.parent, prepared.tree))
        next = committed.copy(message = committed.message + _check_note(payload))
        saved <- saveC(h, store, from, payload.copy(state = next), core)
      } yield view(saved, next, "Terminal", next.message)
      case CommitExisting.Installed.IndexDiffers => Consequence.success(view(from, payload.state, "Incomplete",
        "Commit " + prepared.commit + " exists, but the index still holds other content for its files, and a later plain commit " +
          "could undo it. Correct the staged content of those files, then advance again; the commit is not repeated"))
      case CommitExisting.Installed.Absent if payload.state.commitExecution.exists(_.outcome.startsWith("Incomplete")) =>
        Consequence.success(view(from, payload.state, "Incomplete",
          "The branch still has its original base, but Git did not confirm that its commit process ended; advance again to observe it"))
      case CommitExisting.Installed.Absent => _end_uncommitted_c(h, store, from, payload, core,
        "The branch still has its original base; no commit was created and the attempt is not repeated")
      case CommitExisting.Installed.Different => Consequence.success(view(from, payload.state, "Incomplete",
        "The branch moved after the commit attempt; inspect it before another request"))
    }
  } yield response

  /** The accepted candidate narrows the granted Task commit operation. */
  private def commitC(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = {
    val paths = recordPaths(h, payload)
    if (paths.nonEmpty && payload.records.isEmpty) for {
      _ <- freshC(payload, core)
      _ <- if (paths.forall(managedInventoryAllows(payload, _))) Consequence.unit
        else invalid("Completion record paths cross the literal supplemental inventory")
      candidate <- payload.state.candidate.map(Consequence.success).getOrElse(invalid("Record preparation has no accepted candidate"))
      plan <- CompletionRecords.captureC(core, from.identity.value, wire, payload.state.input.requestIdentity, candidate.tree,
        (payload.state.receipts.map(r => "validation:" + r.identity) ++ payload.state.reviewReference.toVector.map(r => r.identity + "@" + r.revision) ++ payload.state.evidenceReferences.map(r => r.identity + "@" + r.revision)).distinct,
        paths, payload.state.input.ownedPaths, h.paths)
      retained = payload.copy(records = Some(plan), state = payload.state.copy(stage = "RecordsReady", message = "Accepted work retained; exact completion records prepared before local closure"))
      prepared <- saveC(h, store, from, retained, core)
      result <- recordsC(h, store, prepared, retained, core)
    } yield result else commitPreparedC(h, store, from, payload, core)
  }

  private def recordsC(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    plan <- payload.records.filter(p => CompletionRecords.valid(p) && p.session == from.identity.value && p.family == wire &&
      p.scope == payload.state.input.requestIdentity && p.files.map(_.path) == recordPaths(h, payload))
      .map(Consequence.success).getOrElse(invalid("Record application has no exact retained owner/selection"))
    _ <- if (plan.files.forall(file => managedInventoryAllows(payload, file.path))) Consequence.unit
      else invalid("Completion record paths cross the literal supplemental inventory")
    _ <- implementationFreshC(payload, core)
    _ <- CompletionRecords.applyC(core, plan)
    tree <- G.indexTreeC(core)
    changes <- CompletionRecords.deltaC(core, plan, tree)
    _ <- CompletionRecords.admitActualC(core, plan, changes)
    candidate <- payload.state.candidate.filter(_.tree == plan.acceptedTree).map(Consequence.success)
      .getOrElse(invalid("Record application changed the accepted candidate"))
    next = payload.state.copy(stage = "CommitReady", candidate = Some(candidate.copy(tree = tree,
      paths = (candidate.paths ++ changes.map(_.path.value)).distinct)), message = "Exact completion records applied; acceptance and successful checks reused")
    retained = payload.copy(state = next)
    saved <- saveC(h, store, from, retained, core)
    result <- if (next.candidate.exists(_.paths.isEmpty)) {
      val unchanged = next.copy(stage = "NoChange")
      saveC(h, store, saved, retained.copy(state = unchanged), core).flatMap(r =>
        if (delegation) _progress_c(h, from.definition, store, r, retained.copy(state = unchanged), core, 0)
        else Consequence.success(view(r, unchanged, "Terminal", "Existing committed records and accepted no-change work retained")))
    } else commitPreparedC(h, store, saved, retained, core)
  } yield result

  private def commitPreparedC(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    candidate <- payload.state.candidate.filter(_.paths.nonEmpty).map(Consequence.success)
      .getOrElse(invalid("Task commit needs the accepted candidate and its nonempty delta"))
    owners = payload.state.input.ownedPaths
    selection <- GitSelectionId.parseC(if (delegation) "delegate-task" else "goal-task")
    parent <- GitObjectId.parseC(payload.baseHead)
    selected <- GS.fromPathsC(core, selection, candidate.paths, owners)
    _ <- _commit_source_fresh_c(payload, candidate, core, selected)
    _ <- selected.fold(Consequence.unit)(GS.preflightC(core, _, payload.baseHead))
    checked <- selected.fold(E.executeGitC(core, GitOperation.CheckSelectedIndex(selection, parent)).flatMap(_.valueC))(
      GS.checkC(core, _, payload.baseHead).map(_.check))
    changes <- selected.fold(E.executeGitC(core, GitOperation.SelectedIndexChanges(selection, parent)).flatMap(_.valueC))(
      GS.changesC(core, _, payload.baseHead))
    plan <- if (delegation) CommitHygiene.planC(core, h.hygieneMode, checked,
      owners, h.paths, candidate.head, payload.hygiene.nonEmpty, trailing = true)
      else Consequence.success(CommitHygiene.Record(CommitHygiene.error, "clean", Vector.empty, Vector.empty, "Existing Task commit policy"))
    response <- if (delegation && checked.findingKeys.nonEmpty) for {
      prepared <- saveC(h, store, from, payload.copy(hygiene = Some(plan), state = payload.state.copy(
        stage = if (plan.outcome == "planned") "HygieneReady" else "CommitFailed", message = plan.diagnostic)), core)
      result <- if (plan.outcome == "planned") hygieneC(h, store, prepared, payload.copy(hygiene = Some(plan),
        state = payload.state.copy(stage = "HygieneReady")), core)
        else Consequence.success(view(prepared, payload.state, "Incomplete", plan.diagnostic))
    } yield result
    else for {
      _ <- if (checked.findingKeys.isEmpty && changes.map(_.path.value).toSet == candidate.paths.toSet && changes.nonEmpty)
        Consequence.unit else invalid("Task commit selection differs from the reviewed actual delta")
      _ <- _commit_source_fresh_c(payload, candidate, core, selected)
      next = payload.state.copy(stage = "CommitIntent", message = "Typed selected commit intent retained; observe before any retry")
      prepared = payload.copy(state = next, candidateDerivedCommit = selected.nonEmpty)
      intent <- saveC(h, store, from, prepared, core)
      _ <- _commit_source_fresh_c(prepared, candidate, core, selected)
      actual <- selected.fold(E.executeGitC(core, GitOperation.CommitSelected(selection)))(GS.commitC(core, _))
      p = actual.processResult
      observed = S.CommitExecution(actual.outcome.toString, actual.selectedPaths.map(_.value),
        WorkflowSbtCapture.termination(p), WorkflowSbtCapture.exitCode(p),
        WorkflowSbtCapture.text(p.stdout).value, WorkflowSbtCapture.text(p.stderr).value)
      state = next.copy(stage = actual.outcome match {
        case GitExecutionOutcome.Failed(_) => "CommitFailed"
        case _ => "CommitUnknown"
      }, commitExecution = Some(observed), message = "Actual typed commit result retained: " + actual.outcome.toString)
      completed = prepared.copy(state = state)
      saved <- saveC(h, store, intent, completed, core)
      covered = selected.fold {
        if (delegation) actual.selectedPaths.nonEmpty &&
          actual.selectedPaths.forall(p => S.owned(p.value, owners)) &&
          candidate.paths.forall(path => S.owned(path, observed.selectedPaths))
        else observed.selectedPaths.toSet == candidate.paths.toSet
      }(GS.matchesSuccessful(_, actual))
      response <- if (actual.outcome == GitExecutionOutcome.Succeeded && covered)
        reconcileC(h, store, saved, completed, core)
        else Consequence.success(view(saved, state, "Incomplete",
          if (actual.outcome == GitExecutionOutcome.Succeeded) "Actual commit receipt differs from the admitted Task selection" else state.message))
    } yield response
  } yield response

  private def _commit_source_fresh_c(payload: Payload, candidate: S.Candidate, core: ActionCall.Core,
    selected: Option[GS.Prepared]): Consequence[Unit] = selected match {
    case None => freshC(payload, core)
    case Some(value) => for {
      differences <- GS.changesC(core, value, candidate.tree)
      root <- G.rootC(core)
      current <- G.observeC(core)
      paths = value.parameters.paths.map(_.value)
      conflicts = current.dirty.filterNot(d => GS.selectedDirty(Vector(d), paths, requireStaged = true)).map(_.path)
      _ <- if (conflicts.isEmpty) Consequence.unit else invalid(
        "Task commit has overlapping or partially staged changes at " + conflicts.mkString(", "))
      _ <- if (root == payload.root && current.branch == payload.branch && current.head == payload.baseHead &&
        current.head == candidate.head && differences.isEmpty &&
        paths.forall(p => managedInventoryAllows(payload, p) && S.permitted(p, payload.state.input))) Consequence.unit
        else invalid("Task commit parent, branch or selected index differs from the accepted candidate")
    } yield ()
  }

  /** Reconcile a matching actual commit; never rerun a retained uncertain effect. */
  private def reconcileC(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    root <- G.rootC(core)
    observed <- G.observeC(core)
    selected = payload.state.candidate.toVector.flatMap(_.paths)
    exactreceipt = !payload.candidateDerivedCommit ||
      payload.state.commitExecution.filter(_.outcome == GitExecutionOutcome.Succeeded.toString).forall(e =>
        e.selectedPaths.size == selected.size && e.selectedPaths.toSet == selected.toSet)
    clean = if (payload.candidateDerivedCommit)
      GS.selectedDirty(observed.dirty, selected, requireStaged = true) && !observed.dirty.exists(B.touches(_, selected))
      else observed.dirty == payload.unrelated.getOrElse(Vector.empty)
    response <- if (!exactreceipt) Consequence.success(view(from, payload.state, "Incomplete",
      "Actual commit receipt differs from the admitted Task selection; the original commit intent is retained without replay"))
    else if (root == payload.root && observed.branch == payload.branch && observed.head != payload.baseHead &&
      payload.state.candidate.exists(_.tree == observed.tree) &&
      clean) for {
      commit <- G.commitC(core, observed.head)
      _ <- if (commit.identity == observed.head && commit.tree == observed.tree && commit.parents == Vector(payload.baseHead))
        Consequence.unit else invalid("Observed Task commit has different ancestry or contents")
      next <- S.committedC(payload.state, S.Commit(commit.identity, payload.baseHead, commit.tree))
      saved <- saveC(h, store, from, payload.copy(state = next), core)
      retained <- loadPayloadC(store, saved.identity.value, saved.revision.value, core)
      response <- if (delegation) _progress_c(h, from.definition, store, saved, retained, core, 0)
        else Consequence.success(view(saved, retained.state, "Terminal", retained.state.message))
    } yield response
    else Consequence.success(view(from, payload.state, "Incomplete",
      "Task commit remains unresolved; actual failed/UNKNOWN execution, accepted implementation, checks and review are retained without replay"))
  } yield response

  private def hygieneC(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    plan <- payload.hygiene.filter(CommitHygiene.valid).map(Consequence.success).getOrElse(invalid("Missing retained hygiene plan"))
    _ <- if (plan.corrections.forall(correction => managedInventoryAllows(payload, correction.path))) Consequence.unit
      else invalid("Commit hygiene paths cross the literal supplemental inventory")
    _ <- implementationFreshC(payload, core)
    _ <- CommitHygiene.applyC(core, plan)
    tree <- G.indexTreeC(core)
    candidate <- payload.state.candidate.map(Consequence.success).getOrElse(invalid("Hygiene has no reviewed candidate"))
    next = payload.state.copy(stage = "CommitReady", candidate = Some(candidate.copy(tree = tree)), message = "Bounded whitespace correction prepared; one recheck before commit")
    retained = payload.copy(state = next, hygiene = Some(plan.copy(outcome = "corrected")))
    saved <- saveC(h, store, from, retained, core)
    result <- commitC(h, store, saved, retained, core)
  } yield result

  private def _deliver_c(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[V.StandaloneFixView] = for {
    contract <- payload.state.input.delegation.filter(DelegateTask.valid).map(Consequence.success).getOrElse(invalid("Delivery has no admitted contract"))
    requiredPrivateRoot <- PrivateSbtPluginPublication.contractRootC(contract)
    _ <- requiredPrivateRoot.fold(Consequence.unit)(root =>
      if (payload.managedDependency.isEmpty && h.publication.toVector.flatMap(_.targets).exists(t =>
        contract.publicationTarget.contains(t.identity) && t.component == contract.componentIdentity &&
          t.privatePlugin.exists(_.repositoryRoot == root))) Consequence.unit
      else invalid("Required private plugin binding is absent or crosses the retained repository; publication has not started"))
    observed <- G.observeC(core)
    _ <- if (observed.branch == payload.branch &&
      payload.state.commit.fold(observed.head == payload.baseHead)(_.identity == observed.head)) Consequence.unit
      else invalid("Delivery source changed after accepted local closure")
    existing <- G.commitC(core, observed.head)
    commit = payload.state.commit.getOrElse(S.Commit(existing.identity, existing.parents.headOption.getOrElse(existing.identity), existing.tree))
    _ <- if (payload.state.candidate.exists(_.tree == commit.tree)) Consequence.unit else invalid("No-change source is not the checked existing commit")
    delivery = payload.state.delivery.getOrElse(DelegateTask.Delivery())
    machine = payload.managedDependency.exists(_.edge.machineLocalJar.nonEmpty)
    managed <- (if (machine || payload.managedDependency.isEmpty) None else h.managedDevelopment.filter(_.dependencyWorkEdge.nonEmpty)) match {
      case Some(policy) => for {
        input <- ManagedDevelopmentBoundedWork.publicationInputC(policy, payload.state.input)
        capture <- payload.managedDependency.map(Consequence.success).getOrElse(invalid("Managed delivery has no original A capture"))
        edge <- ManagedDevelopmentBoundedWork.edgeC(policy)
        _ <- if (capture.edge == edge) Consequence.unit else invalid("Managed delivery changed its original A/B edge")
        _ <- ManagedDevelopmentBoundedWork.requesterC(h, capture, core)
        _ <- if (observed.head == commit.identity && observed.tree == commit.tree && observed.dirty.isEmpty)
          Consequence.unit else invalid("Managed publication source is not B's clean accepted commit/tree; retain local closure without publication")
        result <- ManagedDevelopmentRuntime.runC(core, policy, "publish", input)
        publication <- if (result.status == "published") {
          import io.circe.generic.auto.*
          result.detail.hcursor.get[ManagedDevelopment.Publication]("publication")
            .fold(e => invalid(e.message), p =>
              if (ManagedDevelopmentBoundedWork.acceptedPublicationSource(p.source, commit)) Consequence.success(Some(p))
              else invalid("Scoped publication differs from B's accepted native commit"))
        }
          else Consequence.success(Option.empty[ManagedDevelopment.Publication])
      } yield Some(result -> publication)
      case None if !machine && payload.managedDependency.nonEmpty => invalid("Retained scoped delivery has no current managed dependency policy")
      case None => Consequence.success(Option.empty[(ManagedDevelopment.Result, Option[ManagedDevelopment.Publication])])
    }
    publication <- if (machine) for {
      _ <- if (observed.head == commit.identity && observed.tree == commit.tree && observed.dirty.isEmpty) Consequence.unit
        else invalid("Machine-common publication source is not B's clean accepted commit/tree")
      result <- ManagedDevelopmentBoundedWork.machinePublicationC(h, payload, commit, from.identity.value, core)
    } yield Some(result) else (if (managed.nonEmpty) None else contract.publicationTarget) match {
      case None => Consequence.success(Option.empty[LocalPublication.Result])
      case Some(target) => h.publication.map { policy => for {
        selected <- policy.targets.find(t => t.identity == target && t.component == contract.componentIdentity && t.workspace == "sm-workflow-repository")
          .map(Consequence.success).getOrElse(invalid("Publication target does not own this delegated Component/workspace"))
        _ <- selected.privatePlugin.fold(Consequence.unit)(binding => for {
          _ <- PrivateSbtPluginPublication.admissionC(binding, contract, payload.state.input, from.identity.value)
          root <- G.rootC(core)
          _ <- if (root == payload.root && payload.state.commit.contains(commit) && S.committedResultValid(payload.state) &&
            observed.head == commit.identity && observed.tree == commit.tree && observed.dirty.isEmpty) Consequence.unit
            else invalid("Private plugin publication requires the clean accepted DelegateTask commit and tree")
        } yield ())
        input = if (selected.privatePlugin.nonEmpty) DelegateTask.privatePluginPublicationInput(from.identity.value, payload.state)
          else DelegateTask.publicationInput(from.identity.value, payload.state)
        result <- LocalPublicationRuntime.ensureDeliveryC(core, policy, input,
          Option.when(selected.privatePlugin.nonEmpty)(commit))
      } yield Some(result) }.getOrElse(invalid("Required runtime-owned publication capability is not configured"))
    }
    ready = if (machine) publication.exists(_.status == "published") else managed.fold(publication.forall(_.ready))(_._2.nonEmpty)
    sync <- if (ready && contract.synchronization.nonEmpty && managed.flatMap(_._2).nonEmpty)
      DevelopmentDeliverySynchronization.ensureC(core, h.managedDevelopment.get,
        ManagedDevelopment.Input(managed.get._2.get.edge.identity, payload.state.input.requestIdentity,
          payload.state.input.requestIdentity, payload.state.input.requestIdentity, synchronization = contract.synchronization), managed.get._2.get,
          mainRoute = h.repositorySyncMainIntegration)
        .recoverWith(error => Consequence.success(GoalPhasePostCompletionSync.Synchronization("unknown", error.toString))).map(Some(_))
      else Consequence.success(delivery.synchronization)
    next = payload.state.copy(stage = if (ready && S.deliveryPending(payload.state)) "DeliveryAcceptance" else if (ready) "ReturnReady" else "PublicationWait", commit = Some(commit),
      delivery = Some(delivery.copy(publication = publication, managedPublication = managed.flatMap(_._2),
        managedContinuation = payload.managedDependency, destinationSessionId = Some(from.identity.value), synchronization = sync)), message = if (ready)
        "Accepted checks and local commit retained; actual required publication ready. Return this result to the named requester; adoption is separate"
        else "Local commit retained; publication unfinished: " + managed.map(_._1.status).getOrElse(publication.get.status + "; " + publication.get.reason))
    saved <- if (next == payload.state) Consequence.success(from) else saveC(h, store, from, payload.copy(state = next), core)
    _ <- if (next.stage == "ReturnReady" && payload.dependencyDelivery.exists(_.mode == DependencyDevelopmentDelivery.assignedChat))
      DelegateTaskRuntimeCatalog.loadC().flatMap(definition => AssignedDevelopmentChatQueue.permitC(h, definition, store, saved, next, core)).map(_ => ())
      else Consequence.unit
  } yield view(saved, next, if (next.stage == "DeliveryAcceptance") "Progress" else if (ready) "Return" else "Wait",
    if (next.stage == "DeliveryAcceptance") "Publication retained; later adopted conditions still require actual semantic acceptance through ordinary Advance" else next.message)

  private def _required_c(kind: String): Consequence[StateMachineRequiredOperation] = {
    val capability = wire + (if (kind == "Review") "-review-capability" else if (Set("Implement", "DeliveryAcceptance")(kind)) "-implementation-capability" else "-repair-capability")
    val operations = if (delegation) domain.statemachine.workflow.DelegateTaskWorkflowStateMachineWorkflow6.workflow.requiredOperations
      else if (task) domain.statemachine.workflow.GoalTaskWorkflowStateMachineWorkflow5.workflow.requiredOperations
      else domain.statemachine.workflow.StandaloneFixWorkflowStateMachineWorkflow4.workflow.requiredOperations
    val found = operations.filter(_.identity.capability == capability)
    if (found.size != 1) invalid("Standalone Required SPI is not uniquely derived")
    else {
      val spi = found.head
      Consequence.success(StateMachineRequiredOperation(StateMachineRequiredOperationIdentity(capability), spi.actionIdentity,
        StateMachineOperationIdentity(spi.operation.service, spi.operation.operation),
        spi.inputType.map(v => StateMachineInputTypeReference(v.value)), spi.resultType.map(v => StateMachineResultTypeReference(v.value)),
        StateMachineRequiredOperationMetadata(ContextContract(capability + ":context", Vector.empty, Vector.empty),
          CompletionContract(capability + ":completion", Vector.empty), EvidenceContract(capability + ":evidence", Vector.empty), Vector.empty)))
    }
  }
  private def _issue_c(h: Host, store: WorkflowComponentStorage, from: InstanceRecord, payload: Payload,
    core: ActionCall.Core, exclusion: Option[BoundedWorkIncludedAi.CallerOnly]): Consequence[V.StandaloneFixView] = for {
    _ <- if (Set("Implement", "Repair")(payload.state.stage)) {
      val kind = if (payload.state.stage == "Implement") WorkflowDevelopmentController.WorkKind.Implement
        else WorkflowDevelopmentController.WorkKind.Repair
      val candidate = payload.state.candidate.map(c => WorkflowDevelopmentController.Candidate(c.head, c.tree))
      WorkflowDevelopmentController.workEntryC(WorkflowDevelopmentController.WorkEntry(kind,
        payload.state.input.requestIdentity, payload.state.input.ownedPaths,
        payload.state.candidate.toVector.flatMap(_.paths), payload.state.selected.map(_.identity), candidate,
        payload.state.input.reviewRequired)).map(_ => ())
    } else Consequence.unit
    _ <- payload.supersededWork.fold(Consequence.unit)(old =>
      GoalTaskMalformedIssuedWorkRecovery.correctionCurrentC(h, store, old, from.identity.value, core))
    _ <- if (Set("Implement", "Repair")(payload.state.stage)) Consequence.unit
      else if (payload.state.stage == "DeliveryAcceptance") _delivery_fresh_c(payload, core) else freshC(payload, core)
    _ <- if (payload.state.stage == "DeliveryAcceptance") DelegateTask.deliveryEffectsC(payload.state)
      else Consequence.unit
    required <- _required_c(payload.state.stage)
    reviewReevaluation = delegation && payload.state.stage == "Review" && payload.delegateReviewContinuation.exists(d =>
      d.target.hcursor.downField("original").downField("resultReference").get[String]("identity").toOption == payload.state.reviewReference.map(_.identity) &&
      d.target.hcursor.downField("original").downField("resultReference").get[String]("revision").toOption == payload.state.reviewReference.map(_.revision))
    reevaluation <- if (reviewReevaluation) for {
      original <- DelegateTaskReviewContinuation.originalC(store, from, core, payload.state.reviewReference.get)
      reference = WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema,
        core.component.get.core.instanceId.canonicalKey, "DelegateTaskWorkflow", from.definition.workflowRevision.value,
        from.identity.value, original.continuationId, (original.sourceRevision + 1).toString,
        completionOperation.operation, inputCodec.typeIdentity)
    } yield Some(S.ReviewReevaluation(WorkflowRetainedWork.publicReference(reference),
      original.result, payload.delegateReviewContinuation.get))
      else Consequence.success(None)
    deliveryReevaluation <- if (payload.state.stage == "DeliveryAcceptance")
      DelegateTaskDeliveryContinuation.workC(store, payload, core) else Consequence.success(None)
    sourceWork = S.Work(from.identity.value, from.revision.value.toString, payload.state.stage, payload.state,
      reviewReevaluation = reevaluation, deliveryReevaluation = deliveryReevaluation)
    applicability <- sourceWork.findingApplicabilityC
    work = sourceWork.referenceValidation
    inventory = sourceWork.findingInventory
    inventoryreferences = payload.state.input.reviewOrigin.toVector.flatMap { origin =>
      val source = origin.originalReview
      val namespace = source.identity + "@" + source.revision
      val ids = inventory.findings.collect {
        case finding if finding.key.owner == "ReviewFix" && finding.key.namespace == namespace => finding.key.identity
      }.toSet
      if (ids.isEmpty) Vector.empty else Vector(source) ++ origin.findings.filter(f => ids(f.identity)).flatMap(_.sourceReferences)
    }.distinct
    _ <- if (payload.state.input.reviewOrigin.forall { origin =>
      val expected = StandaloneReviewFix.references(origin).toSet
      val observed = inventory.findings.map(_.key.identity).toSet
      observed == origin.findings.map(_.identity).toSet && inventoryreferences.toSet == expected
    }) Consequence.unit else invalid("ReviewFix inventory differs from its admitted findings or original references")
    semanticreferences = payload.delegateSemanticContinuation.toVector.filter { direction =>
      val reference = direction.target.hcursor.downField("original").downField("resultReference")
      payload.state.semanticReference.exists(actual => reference.get[String]("identity").contains(actual.identity) &&
        reference.get[String]("revision").contains(actual.revision))
    }.flatMap(direction => direction.reference +: direction.upstream)
    amendedConditions = Option.when(payload.state.acceptanceRevisions.nonEmpty)(
      "Use the current adopted conditions for this work. Reassess amended conditions and preserve applicable work and evidence. Earlier reviews still record their original criteria. ").getOrElse("")
    bundle = ContextBundle(RequirementAdoption.callerInstruction(payload.state.input).getOrElse("") +
      TaskComposition.instruction(payload.state).getOrElse("") + amendedConditions + (if (reviewReevaluation) "Independently reevaluate the current candidate against the original purpose and all retained evidence, including the original Review result and Human clarification. Read reviewReevaluation.originalWork through WorkflowRetainedWorkService.readWorkflowRetainedWork for the exact original work and issued context; reviewReevaluation.originalResult and clarification are resolved from native completion and admitted direction. Do not treat a prior review repair as the sole scope or accept an earlier verdict automatically. " else "") + "Return only the assigned semantic result within the adopted objective and ownership. DeliveryAcceptance evaluates retained later conditions against actual validation, publication and application evidence; it is read-only and must not repeat implementation, validation, commit or publication. Conditions not assigned to submission remain false during Implement/Repair/Review and require genuine evidence before DeliveryAcceptance accepts. Native runtime owns validation, limits and acceptance. Review is independent and read-only; never execute commands or commit." + (if (reviewReevaluation) "" else " If a prior review exists, judge only its retained findings, repair delta against priorReviewCandidate and affected meaning; preserve settled scope and applicable successful checks.") + " Review-origin input retains the original review/context/findings: repair only these findings and affected meaning, return exact reviewDispositions and never repeat the original whole-repository review.",
      (payload.state.input.sourceReferences ++ inventoryreferences ++ applicability.receipts.map(_.source) ++
        applicability.amendments.map(_.reference) ++ payload.state.evidenceReferences ++ semanticreferences).distinct,
      payload.supersededWork.toVector.map(id => ContextReference(id, "1")),
      ContextSnapshot(from.definition.workflowRevision.value, evidenceRevision = Some(work.sourceRevision)))
    continuation = Continuation(StateMachineRunIdentity(from.identity.value),
      ContinuationIdentity(from.identity.value + ":standalone:" + from.revision.next.value), StateMachineRevision(from.revision.next.value.toString), required, bundle)
    historyentry = HistoryEntry(HistorySequence(from.history.size.toLong + 1), from.revision.next, Lifecycle.Active,
      from.currentProgression, from.correlation, CausationReference("standalone-issued:" + work.kind),
      from.derivedCompositeOccurrence, from.committedPredecessor,
      Some(SuspensionBoundary(NativeIdentity(continuation.continuationId.value), from.revision.next,
        ContextSnapshotReference(bundle.snapshot.workflowRevision), CompletionReference(required.metadata.completionContract.identity),
        EvidenceReference(required.metadata.evidenceContract.identity), from.correlation)))
    handle <- WorkflowHandle.fromRecordC(SmWorkflowComponent.componentId, from)
    requirement <- executionRequirementC(payload.state.input, work.kind, work.deliveryReevaluation.nonEmpty)
    nosend = BoundedWorkIncludedAi.callerNotice(from, payload, exclusion)
    interaction = WorkflowInteraction[S.Work, Nothing](handle, WorkflowContinuation.WorkOrder(
      ContinuationRequest(continuation.runId, continuation.continuationId, continuation.expectedRevision, required.identity,
        required.operation, Some(TypedValue(inputCodec.typeIdentity, work)), required.resultType, bundle,
        required.metadata.completionContract, required.metadata.evidenceContract, completionOperation),
      requirement, MinimalPresentation(entry + " " + work.kind, payload.state.input.objective, reason = nosend)))
    operating <- if (!task && payload.state.input.kind != "validation") _operating_context_c(h, Some(core)).map(_.dispatchPolicy.nonEmpty)
      else Consequence.success(false)
    selected <- if (task || operating) _bind_fresh_task_c(interaction, h, payload, Some(core))
      else GoalPhaseNativeExecution.bindIssuedC(interaction, h.profiles, h.origin)
    issued <- store.bindIssuedC(completionOperation, inputCodec)
    _ <- issued.suspendC(WorkflowInstanceAtomicTransitionV1.SuspensionIntent(WorkflowInstanceAtomicTransitionV1.schemaVersion,
      h.configuration, from, from.revision, historyentry, ContinuationRuntimePersistence.Record(continuation, ContinuationRuntimePersistence.Status.Available)), selected)(using core.executionContext)
    pending <- from.appendC(from.revision, historyentry)
    _ = selected.current match {
      case order: WorkflowContinuation.WorkOrder[S.Work] =>
        val route = GoalPhaseRepairExecutionLog.callerRoute(order.requirement, order.request.input.flatMap(_.value.operatingProfile))
        BoundedWorkIncludedAi.callerIssued(core, this, pending, payload, continuation.continuationId.value, exclusion, route)
      case _ => ()
    }
    response <- requestViewC(pending, selected, core, Some(payload))
  } yield response

  /** Adapt only confirmed native outcomes to the existing Evidence vocabulary.
    * The immutable raw receipt/result remains the archived content. Incomplete,
    * unverified and nonexecuted checks have no passed/failed projection.
    */
  private[admission] def recordCheckEvidenceC(h: Host, core: ActionCall.Core, session: String,
    revision: Long, receipt: RepositorySyncNativeMergeValidation.Receipt): Consequence[Vector[ContextReference]] = {
    val outcome = receipt.native.flatMap { value => value.attempt.verdict match {
      case WorkflowValidation.Verdict.Passed => Some("passed")
      case WorkflowValidation.Verdict.Failed => Some("failed")
      case _ => None
    }}.orElse(receipt.sbt.flatMap { facts => facts.outcome match {
      case WorkflowSbtValidation.Outcome.Succeeded if
          RepositorySyncNativeMergeValidation.productSuccessful(receipt, facts.kind) => Some("passed")
      case WorkflowSbtValidation.Outcome.Failed if receipt.termination == "exited" && receipt.exitCode.exists(_ != 0) => Some("failed")
      case _ => None
    }})
    outcome.fold(Consequence.success(Vector.empty[ContextReference]))(value =>
      recordEvidenceC(h, core, session, revision, receipt.asJson, receipt.identity, value))
  }

  private[admission] def recordSemanticEvidenceC(h: Host, core: ActionCall.Core, session: String,
    revision: Long, kind: String, result: S.Result): Consequence[Vector[ContextReference]] = {
    val outcome = result.outcome match {
      case "completed" | "accept" => Some("passed")
      case "repair" => Some("failed")
      case _ => None // An unresolved decision does not establish success or failure.
    }
    outcome.fold(Consequence.success(Vector.empty[ContextReference]))(value =>
      recordEvidenceC(h, core, session, revision, result.asJson, "semantic-" + kind, value))
  }

  /** Allocation identity is retained independently of File availability. A
    * Journal row can faithfully record conflict/uncertainty without proving that
    * the captured content was stored. Idempotent Journal collection is success.
    */
  private[admission] def projectionWarning(storageStatus: String, journalStatus: Option[String]): Option[String] = {
    val storage = storageStatus match {
      case "stored" => None
      case "conflict" => Some("Common Evidence storage conflict; captured content is not confirmed stored")
      case "indeterminate" => Some("Common Evidence storage is indeterminate; captured content is not confirmed stored")
      case _ => Some("Common Evidence storage outcome is unrecognized; captured content is not confirmed stored")
    }
    val journal = journalStatus match {
      case Some("recorded" | "alreadyRecorded") => None
      case None => Some("Common Journal projection is not installed")
      case Some(status) => Some("Journal projection is " + status)
    }
    (storage, journal) match {
      case (None, None) => None
      case (None, Some(message)) if journalStatus.isEmpty => Some(message)
      case (None, Some(message)) => Some("Common Evidence stored; " + message)
      case (Some(message), None) => Some(message)
      case (Some(message), Some(detail)) => Some(message + "; " + detail)
    }
  }

  private final case class Projection(references: Vector[ContextReference], warning: Option[String])
  private def recordEvidenceC(h: Host, core: ActionCall.Core, session: String, revision: Long,
    facts: Json, output: String, outcome: String): Consequence[Vector[ContextReference]] =
    recordEvidenceObservedC(h, core, session, revision, facts, output, outcome).map(_.references)

  private def recordEvidenceObservedC(h: Host, core: ActionCall.Core, session: String, revision: Long,
    facts: Json, output: String, outcome: String): Consequence[Projection] = h.evidence match {
    case None => Consequence.success(Projection(Vector.empty, Some("Common Evidence projection is not installed")))
    case Some(policy) => try {
      val source = CommonEvidence.Source(ContextReference(session + ":standalone:" + output + ":" + revision, "1"),
        h.repository, wire, None, session, output, outcome)
      CommonEvidence.archiveManagedC(CommonEvidence.storage(core, policy), policy, source,
        facts.noSpaces, "identity", core.executionContext.clock).flatMap {
        case (_, Some((allocation, observation))) =>
          DevelopmentJournalEvidence.recordC(h.journal, core, allocation, observation)
            .map(journal => Projection(Vector(ContextReference(allocation.identity, "1")),
              projectionWarning(observation.status, Option.when(h.journal.nonEmpty)(journal.status))))
        case _ => Consequence.success(Projection(Vector.empty, Some("Common Evidence archive returned no allocation")))
      }.recoverWith(_ => Consequence.success(Projection(Vector.empty,
        Some("Common Evidence or Journal projection failed; actual execution and commit remain retained"))))
    } catch { case scala.util.control.NonFatal(_) => Consequence.success(Projection(Vector.empty,
      Some("Common Evidence or Journal projection failed; actual execution and commit remain retained"))) }
  }

  def retainedOpportunityPayloadC(storage: WorkflowComponentStorage, record: InstanceRecord,
    actual: WorkflowInteraction[S.Work, Nothing], core: ActionCall.Core): Consequence[Option[Payload]] = {
    val selected = for {
      work <- NativeWorkflowOperationOutput.workInputC(actual).toOption
      revision <- work.sourceRevision.toLongOption if revision > 0 && revision == record.revision.value - 1L
      if work.session == record.identity.value
    } yield (work, revision)
    selected match {
      case None => Consequence.success(None)
      case Some((work, revision)) => (for {
        _ <- GoalPhaseParticipantAdmission.admitC(work.state.participant, core.executionContext)
        port <- storage.bindMechanicalC(advanceOperation, stateCodec)
        saved <- port.loadRetainedC(reference(work.session, revision))(using core.executionContext)
      } yield saved.filter { value =>
        val retained = value.receipt.next
        val payload = value.receipt.payload.value
        val state = payload.state
        retained.identity == record.identity && retained.definition == record.definition && retained.revision.value == revision &&
          retained.history == record.history.take(retained.history.size) && state.input == work.state.input &&
          state.stage == work.kind && state.generation == work.state.generation && state.candidate == work.state.candidate &&
          state.participant == work.state.participant && scala.util.Try(java.nio.file.Path.of(payload.root)).isSuccess
      }.map(_.receipt.payload.value)).recoverWith(_ => Consequence.success(None))
    }
  }

  def requestViewC(record: InstanceRecord, actual: WorkflowInteraction[S.Work, Nothing], core: ActionCall.Core,
    opportunityPayload: Option[Payload] = None, compactReview: Boolean = true): Consequence[V.StandaloneFixView] = actual.current match {
    case order: WorkflowContinuation.WorkOrder[S.Work] => for {
      work <- order.request.input.map(v => Consequence.success(v.value)).getOrElse(invalid("Actual work input missing"))
      _ <- GoalPhaseParticipantAdmission.admitC(work.state.participant, core.executionContext)
      owner = Option.when(compactReview && delegation && Set("Review", "DeliveryAcceptance")(work.kind))(
        ReviewCheckEvidence.delegateOwner(work.session, work.sourceRevision, work.state)).flatten
      state <- if (owner.nonEmpty || work.validationProof.isEmpty) Consequence.success(work.state)
        else _review_checkpoint_c(work, opportunityPayload)
      hydrated <- if (owner.nonEmpty) Consequence.success(state) else hydrateStateC(state, work.session, core, opportunityPayload)
      context <- NativeWorkflowIssuedWorkContext.fromIssuedC(actual,
        if (work.kind == "Review") NativeWorkflowIssuedWorkContext.Mode.Review else NativeWorkflowIssuedWorkContext.Mode.Implementation, inputCodec)
      review <- NativeReviewContext.standaloneC(core, actual, compactDelegate = owner.nonEmpty,
        legacyDelegateState = Option.when(owner.isEmpty && work.validationProof.nonEmpty)(hydrated))
      scoped <- if (task && work.operatingProfile.exists(p => p.dispatchDecision.nonEmpty && p.workScope.isEmpty))
        opportunityPayload.fold(Consequence.success(work))(payload => _task_dispatch_work_c(work, order.request.continuationId, payload))
      else Consequence.success(work)
      publicstate = owner.fold(hydrated.asJson) { binding =>
        hydrated.copy(receipts = Vector.empty).asJson.mapObject(_.remove("receipts")
          .add("checkEvidence", work.validationProof.fold(hydrated.receipts.map(ReviewCheckEvidence.delegateSummary(binding, _)))(_.checks).asJson))
      }
      json = scoped.copy(state = hydrated.copy(receipts = Vector.empty), validationProof = None).asJson.mapObject(_.add("state", publicstate))
      projected = if (GoalPhaseRepairExecutionLog.callerRoute(order.requirement, work.operatingProfile) ==
          GoalPhaseRepairExecutionLog.CallerRoute.Codex) opportunityPayload.fold(json) { payload =>
          val opportunity = BoundedWorkIncludedAi.callerOpportunity(this, record, payload, context.continuationId)
          json.mapObject(_.add("aiOpportunity", opportunity.projection(context.continuationId)))
        } else json
      raw <- recordC(projected)
    } yield view(record, hydrated, "Request", (hydrated.message +: (order.presentation.reason.toVector ++
      RequirementAdoption.callerInstruction(work.state.input).map(_.trim) ++
      TaskComposition.instruction(work.state).map(_.trim))).mkString(" "), Some(publicstate)).copy(work = Some(raw), issuedWorkContext = Some(context),
      submitOperation = Some(completionOperation.operation), submitSessionId = Some(record.identity.value), resultType = Some(resultCodec.typeIdentity), reviewContext = review)
    case _ => invalid("Native pending continuation is not standalone semantic work")
  }
  private def _review_checkpoint_c(work: S.Work, checkpoint: Option[Payload]): Consequence[S.State] =
    checkpoint.map(_.state).filter(work.matchesCheckpoint).map(Consequence.success)
      .getOrElse(invalid("The original review validation checkpoint is unavailable or differs from its issued reference"))

  def reviewExcerptC(storage: WorkflowComponentStorage, record: InstanceRecord, actual: WorkflowInteraction[S.Work, Nothing],
    core: ActionCall.Core, range: ReviewCheckEvidence.Range): Consequence[org.goldenport.record.Record] = for {
    work <- NativeWorkflowOperationOutput.workInputC(actual)
    _ <- GoalPhaseParticipantAdmission.admitC(work.state.participant, core.executionContext)
    _ <- if (delegation && Set("Review", "DeliveryAcceptance")(work.kind) && work.session == record.identity.value &&
        work.sourceRevision.toLongOption.contains(record.revision.value - 1)) Consequence.unit
      else invalid("Review excerpt requires its exact destination WorkOrder")
    owner <- ReviewCheckEvidence.delegateOwner(work.session, work.sourceRevision, work.state).map(Consequence.success)
      .getOrElse(invalid("Review excerpt has no exact validation candidate"))
    checkpoint <- if (work.validationProof.isEmpty) Consequence.success(Option.empty[Payload])
      else retainedOpportunityPayloadC(storage, record, actual, core)
    state <- if (work.validationProof.isEmpty) Consequence.success(work.state) else _review_checkpoint_c(work, checkpoint)
    selected = state.receipts.filter(_.identity == range.check)
    _ <- selected.flatMap(_.externalCapture).foldLeft(Consequence.unit)((prior, capture) => prior.flatMap(_ =>
      admitCaptureC(state, work.session, core, checkpoint, range.check, capture)))
    result <- ReviewCheckEvidence.excerptC(core, owner, selected, range)
  } yield result

  def view(record: InstanceRecord, state: S.State, kind: String, message: String,
    projection: Option[Json] = None): V.StandaloneFixView =
    V.StandaloneFixView(record.identity.value, kind, message, recordC(projection.getOrElse(state.asJson)).toOption, None, None, None, None, None,
      S.diagnostics(state, record.revision.value.toString).flatMap(d => recordC(d.asJson).toOption), None, None, None, Vector.empty)
  def recordC(json: Json): Consequence[org.goldenport.record.Record] = new org.goldenport.record.io.RecordDecoder().json(json.noSpaces)
  def invalid[A](message: String): Consequence[A] = Consequence.stateConflict((if (task) "GoalTask native work: " else "Standalone native fix: ") + message)
}
