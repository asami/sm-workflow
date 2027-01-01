package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Json, Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitBranchName, GitExecutionOutcome, GitObjectId, GitOperation, GitTreeChange, ProcessExecutionTermination}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as V
import RepositorySyncManagedGitObservation as G
import RepositorySyncLegacyCommitFailure as K
import WorkflowManagedProcessExecution as E
import WorkflowObligationReconstruction as WR

/** Managed effects after actual formal merge admission or paired review acceptance. Native intent is
  * recorded as normal progression. Re-entry collects retained effect intents and
  * actual repository facts. Push remains non-forcing; convergence is observed.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 17, 2026
  * @version Dec. 24, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncNativeConvergence {
  enum Effect { case CommitPending, Push, FinalFetch, PurposeCommit }
  trait AuthorityPort {
    // Trusted host reads its current human-selected scope/grants. Review text
    // and a successful Start are not grants for these additional effects.
    def admitC(core: ActionCall.Core, context: RepositorySyncManagedFetch.StartContext, target: Target, effect: Effect): Consequence[Unit]
  }
  final case class Result(instanceIdentity: String, repositoryRoot: String, localBranch: String,
    remote: String, remoteBranch: String, tip: String, tree: String)
  private given Encoder[Result] = deriveEncoder
  private given Decoder[Result] = deriveDecoder
  val resultCodec: WorkflowResultJsonV1.PayloadCodec[Result] = new WorkflowResultJsonV1.PayloadCodec[Result] {
    val typeIdentity = "RepositorySyncNativeConvergenceResult"
    def encode(value: Result): Json = value.asJson
    def decode(value: Json): Either[String, Result] =
      Option(value).toRight("Native convergence result is missing").flatMap(_.as[Result].left.map(_.message))
  }

  /** Observed facts of an explicit manual synchronization, and the obligations
    * this Session left unfinished. It is neither review acceptance nor a check result. */
  final case class ExternalReconciliation(frontierStage: String, frontierRevision: String,
    candidateCause: String, candidateRevision: String, candidateTree: String,
    observedCommit: String, observedTree: String, observedParents: Vector[String],
    basis: String, unresolved: Vector[String])
  object ExternalReconciliation {
    given Encoder[ExternalReconciliation] = deriveEncoder
    given Decoder[ExternalReconciliation] = deriveDecoder
  }
  private[admission] val externalOutcome = "externally-reconciled"
  private[admission] val externalGapCondition = "ExternalReconciliationIncomplete"
  private[admission] val externalEvent = "external-reconciliation-observed"
  private[admission] val candidateTreeBasis = "candidate-tree"
  private[admission] val includedChangesBasis = "included-changes"
  /** Only a Session held for a decision or repair can be fulfilled outside it. */
  private[admission] val externalFrontiers: Set[String] =
    Set("ReviewDecisionRequired", "ReviewRepairRequired", "RepairDecisionRequired")
  private val _external_history_bound = 1000

  private[admission] def fulfilled(kind: String, outcome: Option[String]): Boolean =
    kind == "Terminal" && outcome.exists(Set("converged", externalOutcome))

  private[admission] def validExternal(value: ExternalReconciliation): Boolean =
    externalFrontiers(value.frontierStage) && value.unresolved.nonEmpty && value.unresolved.forall(_.trim.nonEmpty) &&
      Set(candidateTreeBasis, includedChangesBasis)(value.basis) &&
      (value.basis == candidateTreeBasis) == (value.candidateTree == value.observedTree) &&
      value.candidateCause.nonEmpty && Vector(value.frontierRevision, value.candidateRevision).forall(_.matches("[1-9][0-9]*")) &&
      (Vector(value.candidateTree, value.observedCommit, value.observedTree) ++ value.observedParents)
        .forall(GitObjectId.parseC(_).isSuccess)

  /** Git facts that prevent an external closure, independent of its content. */
  private[admission] def externalStateGaps(actual: G.Native, remote: String, branch: String): Vector[String] = {
    val observed = actual.observed
    Vector(
      Option.when(observed.branch != branch)("the checkout is on branch " + observed.branch + " instead of " + branch),
      Option.when(actual.mergeHead.nonEmpty)("a merge is still pending in the checkout"),
      Option.when(observed.dirty.nonEmpty)("the checkout has uncommitted changes: " + _listed(observed.dirty.map(_.path))),
      Option.when(!observed.trackingTip.contains(observed.head))("the tracking ref is at " +
        observed.trackingTip.getOrElse("no commit") + " while the local branch is at " + observed.head),
      Option.when(remote != observed.head)("the remote branch is at " + remote + " while the local branch is at " + observed.head)
    ).flatten
  }

  /** Paths the retained candidate changed whose content differs in the observed tree. */
  private[admission] def missingChanges(requested: Vector[GitTreeChange], drift: Vector[GitTreeChange]): Vector[String] = {
    val differing = drift.map(_.path.value).toSet
    requested.map(_.path.value).filter(differing).distinct.sorted
  }

  /** Required checks that the retained candidate failed or never ran. A complete
    * validation has none. The first unsuccessful receipt ends its recorded run. */
  private[admission] def checkObligations(complete: Boolean, failure: Option[V.State]): Vector[String] =
    if (complete) Vector.empty
    else failure.flatMap { state =>
      state.receipts.indices.find(index => !V.successful(state.receipts.take(index + 1), true, state.selected)).map { index =>
        val remaining = state.selected.map(_.identity).drop(index - 1)
        ("the required check " + state.receipts(index).identity + " failed on the retained candidate") +:
          Option.when(remaining.nonEmpty)("the required checks " + _listed(remaining) +
            " did not run on the retained candidate").toVector
      }
    }.getOrElse(Vector("the required checks of the retained candidate were not completed"))

  /** What the held Session never settled. Findings are those of a review that requested a repair. */
  private[admission] def unresolvedObligations(frontier: String, basis: String, uncertainPush: Boolean,
    checks: Vector[String] = Vector.empty, requestedRepair: Option[Vector[String]] = None): Vector[String] = {
    val requested = "the independent review requested a repair that was not completed" +
      requestedRepair.filter(_.nonEmpty).fold("")(": " + _listed(_))
    (frontier match {
      case "ReviewDecisionRequired" => Vector("the independent review still needs a decision and accepted nothing")
      case "ReviewRepairRequired" => Vector(requested)
      case _ => Vector("the repair decision was never answered",
        if (requestedRepair.nonEmpty) requested else "no independent review accepted the retained candidate")
    }) ++ checks ++ Option.when(basis == includedChangesBasis)(
      "the required checks and the review did not examine the observed tree") ++
      Option.when(uncertainPush)("the outcome of an earlier push by this Session was never confirmed")
  }

  private def _listed(paths: Vector[String]): String =
    paths.take(20).mkString(", ") + (if (paths.size > 20) " and " + (paths.size - 20).toString + " more" else "")

  private[admission] def externalMessage(tip: String, value: ExternalReconciliation): String =
    "Externally reconciled: commit " + tip + " is the local, tracking and remote tip and " +
      (if (value.basis == candidateTreeBasis) "has exactly the retained candidate tree."
       else "includes every change of the retained candidate.") +
      " This Session made no commit or push for it. Unresolved: " + value.unresolved.mkString("; ") + "."

  def externalComplete(result: Result, value: ExternalReconciliation): org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult =
    NativeWorkflowOperationOutput.repositoryComplete(result.instanceIdentity, result)
      .copy(message = externalMessage(result.tip, value), outcome = Some(externalOutcome))

  /** The checks and the review recorded for the retained candidate. unread names
    * the records that nobody can decode. They count as missing. */
  private[admission] final case class RecordedHistory(complete: Boolean, checks: Vector[String],
    requestedRepair: Option[Vector[String]], unread: Vector[String])
  private[admission] val unreadChecks = "the recorded checks of the retained candidate cannot be read"
  private[admission] val unreadReview = "the recorded review of the retained candidate cannot be read"
  private val _synchronization = "synchronization"

  /** The shared decision about a result made outside the Session. Git can prove the
    * synchronization. It never proves a check or a review, so both stay unmet. */
  private[admission] def externalDecision(head: String, basis: Option[String],
    recorded: Option[RecordedHistory]): (WR.Assessment, WR.Conditions, WR.Decision) = {
    val unread = recorded.toVector.flatMap(_.unread)
    def _record_(proof: WR.Proof, state: Option[WR.FactState]): Option[WR.Fact] = state.map(value =>
      WR.Fact(proof.toString, proof, value, org.goldenport.cncf.workflow.ContextReference("retained-candidate", "1")))
    val obligations = WR.Obligation(_synchronization, _synchronization, Vector.empty, Vector(WR.Proof.Commit), None) +:
      Vector(WR.Proof.Check, WR.Proof.Review).map(proof =>
        WR.Obligation(proof.toString, proof.toString, Vector(_synchronization), Vector(proof), None))
    val facts = WR.Fact(_synchronization, WR.Proof.Commit, if (basis.nonEmpty) WR.FactState.Verified else WR.FactState.CrossedWork,
      WR.commitReference(head)) +: Vector(
        _record_(WR.Proof.Check, if (unread.contains(unreadChecks)) Some(WR.FactState.Lost)
          else recorded.filter(_.complete && basis.contains(candidateTreeBasis)).map(_ => WR.FactState.Verified)),
        _record_(WR.Proof.Review, Option.when(unread.contains(unreadReview))(WR.FactState.Lost))).flatten
    val assessment = WR.assess(obligations, facts)
    val conditions = WR.Conditions(_synchronization, WR.Effort(0, 0, 0), WR.Effort(1, 1, 1), unread,
      proven = basis.nonEmpty, outside = true)
    (assessment, conditions, WR.decide(assessment, conditions))
  }

  private def _external_wait(store: N.Store, native: G.Native, gaps: Vector[String]): org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult =
    _external_stop(store, gaps, externalDecision(native.observed.head, None, None))
  private def _external_stop(store: N.Store, gaps: Vector[String], decided: (WR.Assessment, WR.Conditions, WR.Decision)):
    org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult = {
    val (assessment, conditions, decision) = decided
    val report = decision match {
      case WR.Decision.Stop(reason) => " " + WR.summary(assessment) + ". " + WR.stopSummary(reason, conditions) + "."
      case WR.Decision.Resume(_) => ""
    }
    NativeWorkflowOperationOutput.repositoryWait(store.identity,
      "The checkout no longer holds the retained merge candidate, and its external synchronization is not established: " +
        gaps.mkString("; ") + ". The objective stays open and nothing was changed." + report, externalGapCondition)
  }

  /** Reconcile a held merge candidate with an explicit synchronization made
    * outside this Session. This route only observes Git. None keeps the ordinary route. */
  def externalC(store: N.Store, current: InstanceRecord, terminal: () => Consequence[N.Store]):
    Consequence[Option[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult]] = {
    val stage = current.currentProgression.map(_.value.stripPrefix("sync.")).getOrElse("")
    if (current.lifecycle != WorkflowInstancePersistence.Lifecycle.Active || current.suspension.nonEmpty)
      Consequence.success(None)
    else if (stage == "Converged") for {
      scoped <- terminal()
      saved <- scoped.loadC("converged")
      result <- saved.filter(value => value.record == current && value.payload.external.nonEmpty) match {
        case Some(value) => _close_external_c(scoped, value).map(Some(_))
        case None => Consequence.success(None)
      }
    } yield result
    else if (!externalFrontiers(stage) || RepositorySyncPurposeRuntime.selected(current)) Consequence.success(None)
    else for {
      candidate <- store.currentMergeCandidateC(current)
      native <- G.inspectC(store.core)
      retained = candidate.pending.payload
      result <- if (native.mergeHead == retained.mergeHead && native.observed.head == retained.before.head &&
          native.observed.branch == retained.before.branch) Consequence.success(None)
        else _external_c(store, current, stage, candidate, native, terminal).map(Some(_))
    } yield result
  }

  private def _external_c(store: N.Store, current: InstanceRecord, stage: String, candidate: N.Candidate,
    native: G.Native, terminal: () => Consequence[N.Store]):
    Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    root <- G.rootC(store.core)
    remote <- G.remoteTipC(store.core, store.declaration.target.remoteBranch)
    gaps = _external_route_gaps(store, root) ++ externalStateGaps(native, remote, store.context.localBranch)
    result <- if (gaps.nonEmpty) Consequence.success(_external_wait(store, native, gaps)) else for {
      content <- _external_content_c(store, candidate.pending.payload, native.observed)
      output <- content match {
        case Left(missing) => Consequence.success(_external_wait(store, native, missing))
        case Right((basis, parents)) => _external_history_c(store, current, candidate).flatMap { history =>
          val decided = externalDecision(native.observed.head, Some(basis), Some(history))
          if (decided._3 == WR.Decision.Resume(WR.Response.Continue))
            _save_external_c(store, current, stage, candidate, native, basis, parents, history, terminal)
          else Consequence.success(_external_stop(store, unresolvedObligations(stage, basis, false, history.checks, history.requestedRepair), decided))
        }
      }
    } yield output
  } yield result

  private def _save_external_c(store: N.Store, current: InstanceRecord, stage: String, candidate: N.Candidate,
    native: G.Native, basis: String, parents: Vector[String], history: RecordedHistory, terminal: () => Consequence[N.Store]):
    Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    scoped <- terminal()
    pending = candidate.pending
    uncertain = store.phaseHistory(current).exists(_.currentProgression.exists(_.value == "sync.NativePushUncertain"))
    evidence = ExternalReconciliation(stage, current.revision.value.toString, pending.record.causation.value,
      pending.record.revision.value.toString, pending.payload.indexTree.get, native.observed.head,
      native.observed.tree, parents, basis, unresolvedObligations(stage, basis, uncertain, history.checks, history.requestedRepair) ++
        history.unread.filterNot(history.checks.contains))
    saved <- scoped.saveC("converged", externalEvent, current, pending.payload.copy(stage = "Converged",
      indexTree = Some(native.observed.tree), after = Some(native.observed), validation = None, assessment = None,
      finalTip = Some(native.observed.head), external = Some(evidence)))
    _ <- scoped.acknowledgeC("external-reconciliation-observed")
    closed <- _close_external_c(scoped, saved)
  } yield closed

  /** Read the checks and the review recorded for exactly the retained candidate. */
  private def _external_history_c(store: N.Store, current: InstanceRecord, candidate: N.Candidate): Consequence[RecordedHistory] = {
    val later = store.phaseHistory(current).filter(_.revision.value > candidate.pending.record.revision.value)
    val repairing = later.exists(_.currentProgression.exists(_.value == "sync.ReviewRepairRequired"))
    val checked = for {
      revised <- RepositorySyncReviewInputContinuation.latestValidatedC(store, current, candidate)
      validated <- revised.fold(store.loadC(N.candidateKey(candidate.namespace, "merge-validated")))(value =>
        Consequence.success(Some(value)))
      failure <- if (validated.nonEmpty) Consequence.success(None)
        else store.loadC(N.candidateKey(candidate.namespace, "validation-repair-required"))
    } yield (validated, checkObligations(validated.nonEmpty, failure.flatMap(_.payload.validation)))
    for {
      checks <- _or_unread_c(checked, _damaged_stage_c(store, current, later))
      validated = checks.flatMap(_._1)
      review <- validated.filter(_ => repairing) match {
        case Some(value) => _or_unread_c(RepositorySyncNativeMergeReviewContinuation.savedOriginalC(store, current, value),
          _damaged_review_c(store, current, value))
        case None => Consequence.success(Option(Option.empty[RepositorySyncNativeMergeReviewContinuation.SavedReview]))
      }
    } yield RecordedHistory(validated.nonEmpty, checks.fold(Vector(unreadChecks))(_._2),
      Option.when(repairing)(review.flatten.toVector.flatMap(_.result.result.value.findings.map(_.identity))),
      Option.when(checks.isEmpty)(unreadChecks).toVector ++ Option.when(review.isEmpty || repairing && checks.isEmpty)(unreadReview))
  }

  /** None only for a record that nobody can decode. Another refusal stays. */
  private def _or_unread_c[A](actual: Consequence[A], damaged: => Consequence[Boolean]): Consequence[Option[A]] =
    if (!GoalPhaseObligationReconstruction.undecodable(actual)) actual.map(Some(_))
    else damaged.flatMap(lost => if (lost) Consequence.success(None) else actual.map(Some(_)))

  /** The largest receipt capacity separates damage from a lower host limit. */
  private def _wide_storage_c(store: N.Store, current: InstanceRecord): Consequence[WorkflowComponentStorage] =
    RepositorySyncManagedFetch.bindC(store.declaration.copy(configuration = store.declaration.configuration.copy(
      mechanicalReceiptMaxBytes = Some(WorkflowMechanicalReceiptLimits.maximumBytes))), current.definition, store.core)
  private def _raw_codec(identity: String): WorkflowResultJsonV1.PayloadCodec[Json] = new WorkflowResultJsonV1.PayloadCodec[Json] {
    val typeIdentity = identity
    def encode(value: Json): Json = value
    def decode(value: Json): Either[String, Json] = Right(value)
  }
  private def _damaged_stage_c(store: N.Store, current: InstanceRecord, later: Vector[WorkflowInstancePersistence.HistoryEntry]): Consequence[Boolean] = for {
    storage <- _wide_storage_c(store, current)
    records <- storage.bindMechanicalC(RepositorySyncManagedFetch.advanceOperation, _raw_codec(N.codec.typeIdentity))
  } yield later.exists(entry => GoalPhaseObligationReconstruction.undecodable(records.loadRetainedC(
    WorkflowMechanicalTransition.Reference(store.identity + ":native-" + entry.causation.value.stripPrefix(
      "native-repository:" + store.identity + ":"), "1"))(using store.core.executionContext)))
  private def _damaged_review_c(store: N.Store, current: InstanceRecord, validated: N.Stage): Consequence[Boolean] = {
    import RepositorySyncNativeMergeReviewContinuation as M
    for {
      storage <- _wide_storage_c(store, current)
      completions <- storage.bindCompletionC(M.completionOperation, _raw_codec(RepositorySyncNativeMergeReview.inputCodec.typeIdentity),
        _raw_codec(RepositorySyncNativeMergeReview.resultCodec.typeIdentity), M.closingType, (_, _) => Consequence.success(Vector.empty))
    } yield GoalPhaseObligationReconstruction.undecodable(completions.loadRetainedC(ContinuationIdentity(
      validated.record.identity.value + ":native-review:" + validated.record.revision.value))(using store.core.executionContext))
  }

  private def _close_external_c(store: N.Store, saved: N.Stage):
    Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    evidence <- saved.payload.external.map(Consequence.success).getOrElse(N.invalid("external closure has no saved evidence"))
    completed <- store.closeC(saved)
    _ <- store.acknowledgeC("converged")
  } yield externalComplete(Result(completed.identity.value, saved.payload.root, store.declaration.target.localBranch,
    store.declaration.target.remote, store.declaration.target.remoteBranch, evidence.observedCommit, evidence.observedTree), evidence)

  /** Obligations with their own effects cannot be discharged by an observation. */
  private def _external_route_gaps(store: N.Store, root: String): Vector[String] = Vector(
    Option.when(root != store.original.repositoryRoot)("the repository root is " + root + " instead of " + store.original.repositoryRoot),
    Option.when(store.declaration.hop.nonEmpty)("this Session integrates through a local main checkout"),
    Option.when(RepositorySyncConsumedInputs.related(store.core))("this Session validates a dependency with its consumer"),
    Option.when(store.declaration.localPublication.exists(_.targets.exists(target =>
      target.workspace == "sm-workflow-repository" && target.beforeSync)))("a local publication is required before synchronization"),
    Option.when(CompletionRecords.selected(store.declaration.completionRecords, "repository-sync",
      store.context.repositoryIdentity).nonEmpty)("completion records are required before synchronization")
  ).flatten

  private def _external_content_c(store: N.Store, retained: N.Payload, observed: G.Observed):
    Consequence[Either[Vector[String], (String, Vector[String])]] = for {
    base <- retained.before.mergeBase.map(Consequence.success).getOrElse(N.invalid("retained candidate has no merge base"))
    incoming <- retained.mergeHead.map(Consequence.success).getOrElse(N.invalid("retained candidate has no incoming commit"))
    tree <- retained.indexTree.map(Consequence.success).getOrElse(N.invalid("retained candidate has no index tree"))
    commit <- G.commitC(store.core, observed.head)
    unreached <- _unreached_c(store, observed.head, Set(retained.before.head, incoming), base)
    from <- GitObjectId.parseC(base)
    selected <- GitObjectId.parseC(tree)
    actual <- GitObjectId.parseC(observed.tree)
    requested <- E.executeGitC(store.core, GitOperation.TreeChanges(from, selected)).flatMap(_.valueC)
    drift <- E.executeGitC(store.core, GitOperation.TreeChanges(selected, actual)).flatMap(_.valueC)
    missing = missingChanges(requested, drift)
    gaps = unreached.toVector.sorted.map(id => "commit " + id + " was not found in the history of " + observed.head) ++
      Option.when(missing.nonEmpty)("the commit does not contain the retained candidate content of " + _listed(missing))
  } yield if (gaps.nonEmpty) Left(gaps)
    else Right((if (observed.tree == tree) candidateTreeBasis else includedChangesBasis) -> commit.parents)

  /** Breadth-first and bounded. A manual synchronization adds few commits above
    * the retained tips. An exhausted search is an unproved inclusion, not a refusal. */
  private def _unreached_c(store: N.Store, head: String, wanted: Set[String], base: String): Consequence[Set[String]] = {
    @annotation.tailrec
    def _visit_(frontier: Vector[String], seen: Set[String], remaining: Set[String]): Consequence[Set[String]] = {
      val left = remaining -- frontier
      val next = frontier.filterNot(id => wanted(id) || id == base)
      if (left.isEmpty || next.isEmpty || seen.size > _external_history_bound) Consequence.success(left)
      else _parents_c(store, next) match {
        case Consequence.Success(parents) =>
          val fresh = parents.distinct.filterNot(seen)
          _visit_(fresh, seen ++ fresh, left)
        case failure => failure.map(_ => left)
      }
    }
    _visit_(Vector(head), Set(head), wanted)
  }

  private def _parents_c(store: N.Store, commits: Vector[String]): Consequence[Vector[String]] =
    commits.foldLeft(Consequence.success(Vector.empty[String])) { (prior, id) =>
      prior.flatMap(values => G.commitC(store.core, id).map(commit => values ++ commit.parents))
    }

  /** Recover the merge admission that owns the current commit intent, without
    * re-entering the revised validation or its independent review frontier. */
  def retainedExaminedCommitC(store: N.Store, current: InstanceRecord, candidate: N.Candidate,
    revised: N.Stage): Consequence[N.Stage] = for {
    scoped <- RepositorySyncPushContinuation.activeStoreC(store, current)
    intent <- scoped.loadC("commit-intent").flatMap(_.map(Consequence.success)
      .getOrElse(N.invalid("current merge commit has no retained intent")))
    attempt <- _pending_commit_c(scoped, intent)
    admitted <- store.loadC(N.candidateKey(candidate.namespace, "merge-admitted")).flatMap(_.map(Consequence.success)
      .getOrElse(N.invalid("current merge commit has no retained examined-coverage admission")))
    observed <- scoped.loadC("commit-observed")
    owned = attempt.frontier.record == current || observed.exists { value =>
      value.record == current && follows(value.record, attempt.frontier.record) &&
        value.payload.finalTip.nonEmpty && value.payload.after.exists(after =>
          value.payload.finalTip.contains(after.head) && intent.payload.indexTree.contains(after.tree) && after.dirty.isEmpty) &&
        value.payload == intent.payload.copy(stage = "NativeCommitObserved", finalTip = value.payload.finalTip, after = value.payload.after)
    }
    _ <- if (owned && matchesExaminedCommit(intent.record, revised, admitted, intent)) Consequence.unit
      else N.invalid("current merge commit crosses its retained examined-coverage admission or reviewed candidate")
  } yield admitted

  private[admission] def matchesExaminedCommit(current: InstanceRecord, revised: N.Stage,
    admitted: N.Stage, intent: N.Stage): Boolean =
    intent.record == current && intent.payload.stage == "NativeCommitPreparing" &&
      admitted.payload.stage == "MergeAdmitted" && admitted.payload.assessment.exists(_.branch == "admit") &&
      revised.payload.stage == "MergeValidated" && revised.payload.reviewInputs.nonEmpty &&
      revised.payload.copy(stage = "MergeAdmitted", assessment = admitted.payload.assessment) == admitted.payload &&
      follows(admitted.record, revised.record) && follows(intent.record, admitted.record) &&
      intent.payload == admitted.payload.copy(stage = "NativeCommitPreparing")

  private def follows(next: InstanceRecord, previous: InstanceRecord): Boolean =
    next.identity == previous.identity && next.revision == previous.revision.next &&
      next.history.dropRight(1) == previous.history

  private[admission] def failedCommitCapture(value: Json): Boolean = WorkflowSbtCapture.decode(value).exists { p =>
    p.termination match {
      case ProcessExecutionTermination.Exited(code) => code != 0 && WorkflowSbtCapture.encode(p) == value
      case _ => false
    }
  }

  private[admission] def validCommitFailure(value: Json): Boolean =
    failedCommitCapture(value) || K.fromJson(value).isRight

  private final case class PendingCommit(frontier: N.Stage, firstFailure: Option[N.Stage], retry: Option[N.Stage])

  private def _pending_commit_c(store: N.Store, intent: N.Stage): Consequence[PendingCommit] = for {
    failed <- store.loadC("commit-failure")
    retry <- store.loadC("commit-retry-intent")
    retryfailure <- store.loadC("commit-retry-failure")
    _ <- failed.flatMap(_.payload.commitFailure).flatMap(K.fromJson(_).toOption) match {
      case None => Consequence.unit
      case Some(observed) => K.scopeC(store, intent).flatMap { scope =>
        if (observed.scope == scope) Consequence.unit
        else N.invalid("Retained legacy Git exit crosses the original pending merge")
      }
    }
    _ <- if (failed.forall(value => _failure_follows(value, intent)) &&
        retry.forall(value => failed.exists(parent => follows(value.record, parent.record)) && value.payload == intent.payload) &&
        retryfailure.forall(value => value.payload.commitFailure.exists(failedCommitCapture) &&
          retry.exists(parent => _failure_follows(value, parent)))) Consequence.unit
      else N.invalid("pending Git commit result crosses its actual attempt")
  } yield PendingCommit(retryfailure.orElse(retry).orElse(failed).getOrElse(intent), failed, retry)

  private def _failure_follows(failure: N.Stage, intent: N.Stage): Boolean =
    follows(failure.record, intent.record) && failure.payload.commitFailure.exists(validCommitFailure) &&
      failure.payload.copy(commitFailure = None) == intent.payload

  private def _retained_commit_attempt_c(store: N.Store, intent: N.Stage): Consequence[PendingCommit] = for {
    pending <- _pending_commit_c(store, intent)
    selected <- if (pending.firstFailure.nonEmpty || intent.payload.mergeHead.isEmpty) Consequence.success(pending)
      else for {
        scope <- K.scopeC(store, intent)
        observed <- NativeExternalEvidence.legacyCommitFailureC(store.core, scope)
        result <- observed match {
          case None => Consequence.success(pending)
          case Some(failure) => for {
            _ <- RepositorySyncNativeMergeValidation.preconditionsC(store, intent)
            saved <- store.saveC("commit-failure", "native-commit-failure-observed", intent.record,
              intent.payload.copy(commitFailure = Some(failure.asJson)))
          } yield PendingCommit(saved, Some(saved), None)
        }
      } yield result
  } yield selected

  private type ObservedMerge = (G.Native, G.Commit)

  private def _committed_merge_c(store: N.Store, accepted: N.Stage): Consequence[Option[ObservedMerge]] =
    store.loadC("commit-intent").flatMap {
      case Some(intent) if accepted.payload.mergeHead.nonEmpty && follows(intent.record, accepted.record) &&
          intent.payload == accepted.payload.copy(stage = "NativeCommitPreparing") => for {
        native <- G.inspectC(store.core)
        _ <- store.scopeC(native.observed)
        observed <- if (native.mergeHead.isEmpty && native.observed.dirty.isEmpty &&
            intent.payload.indexTree.contains(native.observed.tree)) G.commitC(store.core, native.observed.head).map { actual =>
          Option.when(actual.parents == Vector(accepted.payload.before.head, accepted.payload.mergeHead.get) &&
            intent.payload.indexTree.contains(actual.tree))(native -> actual)
        } else Consequence.success(Option.empty[ObservedMerge])
      } yield observed
      case _ => Consequence.success(None)
    }

  def advanceC(store: N.Store, accepted: N.Stage, authority: AuthorityPort,
    validation: Option[RepositorySyncNativeMergeValidation.Policy] = None): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] =
    RepositorySyncPushContinuation.convergenceStoreC(store, accepted).flatMap(actual =>
      _advance_scoped_c(actual, accepted, authority, validation))

  private def _advance_scoped_c(store: N.Store, accepted: N.Stage, authority: AuthorityPort,
    validation: Option[RepositorySyncNativeMergeValidation.Policy]): Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    _ <- if (authority != null && (accepted.payload.stage == "ReviewAccepted" ||
        accepted.payload.stage == "MergeAdmitted" ||
        (accepted.payload.stage == "IntegrationValidated" && accepted.payload.mergeHead.isEmpty &&
          accepted.payload.after.nonEmpty))) Consequence.unit
      else N.invalid("convergence requires actual paired merge acceptance or clean integration validation and host authority")
    observed <- if (accepted.payload.stage != "MergeAdmitted") Consequence.success(Option.empty[ObservedMerge]) else for {
      policy <- validation.map(Consequence.success).getOrElse(N.invalid("merge admission requires selected validation bindings"))
      candidate <- store.scoped("").currentMergeCandidateC(accepted.record)
      checked <- store.scoped("").loadC(N.candidateKey(candidate.namespace, "merge-validated")).flatMap(
        _.map(Consequence.success).getOrElse(N.invalid("merge admission has no saved native validation")))
      _ <- RepositorySyncNativeMergeValidation.completedC(checked, candidate.pending, policy, merge = true)
      actual <- _committed_merge_c(store, accepted)
      _ <- if (actual.nonEmpty) store.scoped("").loadC(N.candidateKey(candidate.namespace, "merge-admitted")).flatMap {
        case Some(saved) if saved == accepted => Consequence.unit
        case _ => N.invalid("observed commit crosses its actual saved merge admission")
      } else RepositorySyncMergeAssessment.admitC(store.scoped(""), checked, policy, candidate.namespace).flatMap { saved =>
        if (saved == accepted) Consequence.unit else N.invalid("convergence crosses its actual saved merge admission")
      }
    } yield actual
    publicationBase <- RepositorySyncPublication.retainedBaseC(store)
    committed <- if (publicationBase.nonEmpty) Consequence.success(publicationBase.get)
      else if (accepted.payload.stage == "IntegrationValidated" &&
        CompletionRecords.selected(store.declaration.completionRecords, "repository-sync", store.context.repositoryIdentity).isEmpty)
      Consequence.success(accepted.copy(payload = accepted.payload.copy(finalTip = Some(accepted.payload.after.get.head))))
      else commitC(store, accepted, authority, observed)
    publication <- if (store.declaration.hop.exists(_.cursor.phase == "local")) Consequence.success(Right(committed))
      else RepositorySyncPublication.advanceC(store, committed, authority)
    result <- publication match {
      case Left(waiting) => Consequence.success(waiting)
      case Right(value) if store.declaration.hop.exists(_.cursor.phase == "local") => RepositorySyncLocalMain.locallyIntegratedC(store, value)
      case Right(value) => finishC(store, accepted, value, authority)
    }
  } yield result

  private def finishC(store: N.Store, accepted: N.Stage, committed: N.Stage, authority: AuthorityPort):
    Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] = for {
    // Equal and fast-forward already have the advertised remote tip. Observe
    // actual convergence without creating a push or another fetch intent.
    observedOnly <- Consequence.success(store.declaration.runtimeCleanSync && accepted.payload.mergeHead.isEmpty &&
      accepted.payload.method.exists(Set("equal", "fast-forward")) &&
      committed.payload.finalTip.contains(acceptedHead(accepted)))
    pushed <- pushC(store, accepted, committed, authority)
    result <- if (pushed.payload.stage == "NativePushRefreshRequired")
      RepositorySyncPushContinuation.waitC(store, pushed.payload.stage)
      else for {
        fetched <- if (observedOnly) Consequence.success(pushed) else finalFetchC(store, accepted, pushed, authority)
        actual <- convergedC(store, fetched)
        finalstage <- store.saveC("converged", "native-convergence-observed", fetched.record,
          fetched.payload.copy(stage = "Converged", after = Some(actual)))
        _ <- store.acknowledgeC("convergence-observed")
        value = Result(store.identity, finalstage.payload.root, store.declaration.target.localBranch,
          store.declaration.target.remote, store.declaration.target.remoteBranch,
          finalstage.payload.finalTip.get, finalstage.payload.indexTree.get)
        output <- completedC(store, finalstage, value)
        _ <- store.closeC(finalstage)
        _ <- store.acknowledgeC("converged")
      } yield output
  } yield result

  private[admission] def completedC(store: N.Store, saved: N.Stage, value: Result):
    Consequence[org.simplemodeling.textus.smworkflow.value.RepositorySyncAdvanceResult] =
    WorkflowRetainedSnapshot.withConvergedRepositoryValidationC(store, saved,
      NativeWorkflowOperationOutput.repositoryComplete(value.instanceIdentity, value, saved.payload.mergeCheckContinuation))

  private def recordsC(store: N.Store, accepted: N.Stage, authority: AuthorityPort): Consequence[N.Stage] = for {
    retained <- store.loadC("completion-records-applied")
    prepared <- store.loadC("completion-records-plan")
    result <- retained match {
      case Some(value) => Consequence.success(value)
      case None => for {
        plan <- prepared match {
          case Some(value) => Consequence.success(value)
          case None => for {
            _ <- RepositorySyncNativeMergeValidation.preconditionsC(store, accepted)
            paths = CompletionRecords.selected(store.declaration.completionRecords, "repository-sync", store.context.repositoryIdentity)
            result <- if (paths.isEmpty) Consequence.success(accepted) else for {
              _ <- authorizeC(store, authority, Effect.CommitPending)
              // Keep the existing selected closure registration independent of
              // the separately narrowed record read. Refuse a missing closure
              // selection before the managed record application can write.
              selection <- org.goldenport.cncf.processexecution.GitSelectionId.parseC("repository-completion-records")
              parent <- GitObjectId.parseC(acceptedHead(accepted))
              checked <- E.executeGitC(store.core, GitOperation.CheckSelectedIndex(selection, parent)).flatMap(_.valueC)
              _ <- if (checked.findingKeys.isEmpty) Consequence.unit else N.invalid("Selected completion record hygiene is unfinished")
              projected <- CompletionRecords.captureC(store.core, store.identity, "repository-sync", store.context.repositoryIdentity,
                accepted.payload.indexTree.get, Vector(accepted.record.causation.value + "@" + accepted.record.revision.value),
                paths, store.declaration.hygieneStagingPaths, store.declaration.hygieneStagingPaths)
              saved <- store.saveC("completion-records-plan", "completion-records-prepared", accepted.record,
                accepted.payload.copy(records = Some(projected)))
            } yield saved
          } yield result
        }
        result <- plan.payload.records match {
          case None => Consequence.success(plan)
          case Some(projected) => for {
            _ <- if (projected.session == store.identity && projected.family == "repository-sync" &&
              projected.scope == store.context.repositoryIdentity && projected.acceptedTree == accepted.payload.indexTree.get &&
              projected.files.map(_.path) == CompletionRecords.selected(store.declaration.completionRecords, "repository-sync", store.context.repositoryIdentity))
              Consequence.unit else N.invalid("Pending merge completion plan crosses its accepted source or scope")
            native <- G.inspectC(store.core)
            _ <- store.scopeC(native.observed)
            _ <- if (native.mergeHead == accepted.payload.mergeHead && native.observed.head == acceptedHead(accepted))
              Consequence.unit else N.invalid("Pending merge parents changed before record application")
            _ <- CompletionRecords.applyC(store.core, projected)
            tree <- G.indexTreeC(store.core)
            changes <- CompletionRecords.deltaC(store.core, projected, tree)
            _ <- CompletionRecords.admitActualC(store.core, projected, changes)
            parent <- GitObjectId.parseC(acceptedHead(accepted))
            checked <- E.executeGitC(store.core, GitOperation.CheckPendingIndex(parent)).flatMap(_.valueC)
            _ <- if (checked.findingKeys.isEmpty) Consequence.unit else N.invalid("Completion record hygiene remains unfinished")
            saved <- store.saveC("completion-records-applied", "completion-records-applied", plan.record,
              plan.payload.copy(indexTree = Some(tree)))
          } yield saved
        }
      } yield result
    }
  } yield result

  private def commitC(store: N.Store, accepted: N.Stage, authority: AuthorityPort, alreadyCommitted: Option[ObservedMerge]): Consequence[N.Stage] = for {
    observed <- store.loadC("commit-observed")
    intent <- store.loadC("commit-intent")
    result <- observed match {
      case Some(value) => localC(store, value).map(_ => value)
      case None => for {
        records <- if (intent.nonEmpty) Consequence.success(intent.get) else recordsC(store, accepted, authority)
        result <- if (accepted.payload.mergeHead.isEmpty && records.payload.indexTree == accepted.payload.indexTree)
          Consequence.success(records.copy(payload = records.payload.copy(finalTip = Some(acceptedHead(accepted)))))
        else commitPreparedC(store, accepted, records, intent, authority, alreadyCommitted)
      } yield result
    }
  } yield result

  private def commitPreparedC(store: N.Store, accepted: N.Stage, records: N.Stage,
    retained: Option[N.Stage], authority: AuthorityPort, alreadyCommitted: Option[ObservedMerge]): Consequence[N.Stage] = for {
    prepared <- retained match {
      case Some(value) => for {
        actual <- if (alreadyCommitted.nonEmpty) _pending_commit_c(store, value) else _retained_commit_attempt_c(store, value)
        next <- if (accepted.payload.mergeHead.nonEmpty && actual.firstFailure.nonEmpty && actual.retry.isEmpty && alreadyCommitted.isEmpty) for {
          // A known failed command need not be replayed until the ordinary
          // caller advances. Bind this one successor to the exact pending merge.
          _ <- RepositorySyncNativeMergeValidation.preconditionsC(store, value)
          _ <- authorizeC(store, authority, Effect.CommitPending)
          retry <- store.saveC("commit-retry-intent", "native-commit-retried", actual.frontier.record, value.payload)
          _ <- _commit_pending_c(store, retry, "commit-retry-failure")
        } yield retry else Consequence.success(actual.frontier)
      } yield next
      case None => for {
        _ <- authorizeC(store, authority, Effect.CommitPending)
        saved <- store.saveC("commit-intent", "native-commit-prepared", records.record,
          records.payload.copy(stage = "NativeCommitPreparing"))
        _ <- if (accepted.payload.mergeHead.nonEmpty) _commit_pending_c(store, saved, "commit-failure")
          else for {
            selection <- org.goldenport.cncf.processexecution.GitSelectionId.parseC("repository-completion-records")
            parent <- GitObjectId.parseC(acceptedHead(accepted))
            changes <- E.executeGitC(store.core, GitOperation.SelectedIndexChanges(selection, parent)).flatMap(_.valueC)
            _ <- records.payload.records.map(p => CompletionRecords.admitActualC(store.core, p, changes).map(_ => ()))
              .getOrElse(N.invalid("Clean integration record commit requires its exact retained projection"))
            _ <- E.executeGitC(store.core, GitOperation.CommitSelected(selection)).flatMap(_.valueC)
          } yield ()
      } yield saved
    }
    observed <- alreadyCommitted.map(Consequence.success).getOrElse(for {
      native <- G.inspectC(store.core)
      _ <- store.scopeC(native.observed)
      actual <- G.commitC(store.core, native.observed.head)
    } yield native -> actual)
    (native, actual) = observed
    _ <- if (native.mergeHead.isEmpty && native.observed.dirty.isEmpty &&
      actual.parents == (if (accepted.payload.mergeHead.nonEmpty) Vector(accepted.payload.before.head, accepted.payload.mergeHead.get)
        else Vector(acceptedHead(accepted))) && prepared.payload.indexTree.contains(actual.tree)) Consequence.unit
      else if (prepared.payload.commitFailure.nonEmpty)
        N.invalid("Git commit failed at retained result " + prepared.record.causation.value + "@" + prepared.record.revision.value)
      else N.uncertain("No completed commit with the selected parents and index tree was observed for retained intent " +
        prepared.record.causation.value + "@" + prepared.record.revision.value + "; no commit was replayed")
    saved <- store.saveC("commit-observed", "native-commit-observed", prepared.record,
      prepared.payload.copy(stage = "NativeCommitObserved", finalTip = Some(actual.identity), after = Some(native.observed), commitFailure = None))
  } yield saved

  private def _commit_pending_c(store: N.Store, intent: N.Stage, failureKey: String): Consequence[Unit] = for {
    executed <- E.executeGitC(store.core, GitOperation.CommitPending)
    _ <- executed.outcome match {
      case GitExecutionOutcome.Failed(code) if code != 0 && executed.value.isEmpty &&
          executed.processResult.termination == ProcessExecutionTermination.Exited(code) =>
        val capture = WorkflowSbtCapture.encode(executed.processResult)
        if (failedCommitCapture(capture)) store.saveC(failureKey, "native-commit-failure-observed", intent.record,
          intent.payload.copy(commitFailure = Some(capture))).map(_ => ())
        else N.invalid("Git commit failure capture cannot be retained for " + intent.record.causation.value)
      case _ => Consequence.unit
    }
    result <- executed.valueC
  } yield result

  private def pushC(store: N.Store, accepted: N.Stage, committed: N.Stage, authority: AuthorityPort): Consequence[N.Stage] = for {
    retained <- store.loadC("push-observed")
    pending <- store.loadC("push-intent")
    outcome <- store.loadC("push-result")
    refresh <- store.loadC("push-refresh-required")
    result <- retained match {
      case Some(value) => localC(store, value).map(_ => value)
      case None if refresh.nonEmpty => Consequence.success(refresh.get)
      case None if outcome.exists(_.payload.stage != "NativePushObserved") =>
        N.uncertain("actual push outcome remains retained; use " + RepositorySyncPushContinuation.describeOperation + " for an independent finite direction")
      case None if pending.nonEmpty => for {
        remote <- G.remoteTipC(store.core, store.declaration.target.remoteBranch)
        _ <- if (committed.payload.finalTip.contains(remote)) Consequence.unit else N.uncertain("Push intent remains unresolved; observe without replay")
        saved <- store.saveC("push-observed", "native-push-observed", pending.get.record,
          committed.payload.copy(stage = "NativePushObserved"))
      } yield saved
      case None => for {
        actual <- localC(store, committed)
        remote <- G.remoteTipC(store.core, store.declaration.target.remoteBranch)
        saved <- if (committed.payload.finalTip.contains(remote))
          store.saveC("push-observed", "native-push-already-present", committed.record,
            committed.payload.copy(stage = "NativePushObserved"))
          else if (!accepted.payload.after.flatMap(_.trackingTip).orElse(accepted.payload.before.trackingTip).contains(remote))
            store.saveC("push-refresh-required", "native-push-refresh-required", committed.record,
              committed.payload.copy(stage = "NativePushRefreshRequired", after = Some(actual)))
          else for {
            _ <- authorizeC(store, authority, Effect.Push)
            intent <- store.saveC("push-intent", "native-push-prepared", committed.record,
              committed.payload.copy(stage = "NativePushPreparing"))
            tip <- GitObjectId.parseC(committed.payload.finalTip.get)
            branch <- GitBranchName.parseC(store.declaration.target.remoteBranch)
            executed <- E.executeGitC(store.core, GitOperation.Push(tip, branch))
            observed <- RepositorySyncPushContinuation.observationC(executed)
            stage = if (RepositorySyncPushContinuation.successful(observed)) "NativePushObserved"
              else if (RepositorySyncPushContinuation.failed(observed)) "NativePushFailed" else "NativePushUncertain"
            event = if (stage == "NativePushObserved") "native-push-observed"
              else if (stage == "NativePushFailed") "native-push-failed" else "native-push-uncertain"
            // Persist the actual returned outcome and capture before valueC can fail.
            result <- store.saveC(if (stage == "NativePushObserved") "push-observed" else "push-result", event, intent.record,
              committed.payload.copy(stage = stage, pushObservation = Some(observed)))
            _ <- executed.valueC
          } yield result
      } yield saved
    }
  } yield result

  private def finalFetchC(store: N.Store, accepted: N.Stage, pushed: N.Stage,
    authority: AuthorityPort): Consequence[N.Stage] = for {
    retained <- store.loadC("final-fetch-intent")
    intent <- retained match {
      case Some(value) => Consequence.success(value)
      case None => for {
        _ <- localC(store, pushed)
        _ <- authorizeC(store, authority, Effect.FinalFetch)
        prepared <- store.saveC("final-fetch-intent", "native-final-fetch-prepared", pushed.record,
          pushed.payload.copy(stage = "NativeFinalFetching"))
        _ <- E.executeGitC(store.core, GitOperation.Fetch).flatMap(_.valueC)
      } yield prepared
    }
    // A missing result cannot authorize a second fetch. The retained intent is
    // sufficient only when ordinary actual tracking/remote facts now converge.
    _ <- convergedC(store, intent)
  } yield intent

  private def acceptedHead(accepted: N.Stage): String =
    if (accepted.payload.mergeHead.nonEmpty) accepted.payload.before.head else accepted.payload.after.get.head

  private def localC(store: N.Store, stage: N.Stage): Consequence[G.Observed] = for {
    native <- G.inspectC(store.core)
    _ <- store.scopeC(native.observed)
    _ <- if (native.mergeHead.isEmpty && native.observed.dirty.isEmpty &&
        stage.payload.finalTip.contains(native.observed.head) && stage.payload.indexTree.contains(native.observed.tree)) Consequence.unit
      else N.invalid("actual selected committed repository changed before convergence")
  } yield native.observed

  private def convergedC(store: N.Store, stage: N.Stage): Consequence[G.Observed] = for {
    actual <- localC(store, stage)
    remote <- G.remoteTipC(store.core, store.declaration.target.remoteBranch)
    _ <- if (stage.payload.finalTip.contains(remote) && actual.trackingTip.contains(remote) &&
        actual.counts.contains(G.Counts(0, 0)) && actual.mergeBase.contains(remote)) Consequence.unit
      else N.uncertain("actual local/tracking/remote tips did not converge")
  } yield actual

  private def authorizeC(store: N.Store, authority: AuthorityPort, effect: Effect) =
    authority.admitC(store.core, store.context, store.declaration.target, effect)
}
