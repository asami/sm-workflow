package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.generic.auto.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitDiff, GitObjectId, GitOperation, GitPath}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import GoalPhaseNativeCandidate as C
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeCandidateBoundary as B
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E

/** Supplemental committed work for an already observed clean checkpoint.
  * Capture is read-only Git plus one managed append; replay never observes Git.
  * @since   Nov.  9, 2026
  *  version Nov.  9, 2026
  * @version Dec. 22, 2026
  */
private[smworkflow] object GoalPhaseCommittedStepWork {
  /** Second parent of a merge checkpoint. `adopted` names Step paths whose content
    * is the upstream's; `imported` and `resolved` lie outside Step ownership, with
    * content equal to and different from the upstream respectively.
    */
  final case class Upstream(parent: O.Snapshot, adopted: Vector[String], imported: Vector[String],
    resolved: Vector[String])
  object Upstream {
    given Encoder[Upstream] = deriveEncoder
    given Decoder[Upstream] = deriveDecoder
  }
  final case class Work(originalCandidate: ContextReference, acceptedTip: O.Snapshot,
    continuation: O.CandidateContinuation, paths: Vector[String], diff: String,
    upstream: Option[Upstream] = None)
  object Work {
    private val _fields = Set("originalCandidate", "acceptedTip", "continuation", "paths", "diff")
    given Encoder[Work] = deriveEncoder[Work].mapJson(_.mapObject(_.filter {
      case ("upstream", value) => !value.isNull
      case _ => true
    }))
    private val _decoder: Decoder[Work] = deriveDecoder
    given Decoder[Work] = Decoder.instance(cursor => _decoder(cursor).flatMap(value =>
      if (cursor.value.asObject.exists(_.keys.toSet == _fields ++ value.upstream.map(_ => "upstream")) &&
          valid(value)) Right(value)
      else Left(DecodingFailure("Invalid committed Step work", cursor.history))))
  }
  def valid(value: Work): Boolean = value != null && value.originalCandidate != null &&
    value.originalCandidate.identity != null && value.originalCandidate.identity.nonEmpty &&
    value.originalCandidate.revision != null && value.originalCandidate.revision.toLongOption.exists(n =>
      n > 0 && n.toString == value.originalCandidate.revision) &&
    value.continuation != null && value.continuation.lineage != null &&
    value.continuation.lineage.headOption.exists(c => c != null && c.parents != null && c.parents.nonEmpty &&
      O.qualifiedCheckpointValid(value.acceptedTip, value.continuation,
        O.Commit(c.identity, c.parents.head, c.tree))) &&
    _valid_paths(value.paths) && value.paths.nonEmpty && _valid_upstream(value) &&
    value.diff != null && value.diff.trim.nonEmpty && !value.diff.contains('\u0000')

  private def _valid_paths(values: Vector[String]): Boolean = values != null &&
    values.distinct == values && values.forall(p => p != null && GitPath.parseC(p).isSuccess)

  private def _valid_upstream(value: Work): Boolean = value.upstream != null &&
    value.upstream.map(_.parent.head).toVector == value.continuation.lineage.head.parents.drop(1) &&
    value.upstream.forall(u => GitObjectId.parseC(u.parent.tree).isSuccess && _valid_paths(u.adopted) &&
      u.adopted.forall(value.paths.contains) && u.imported != null && u.resolved != null &&
      _valid_paths(value.paths ++ u.imported ++ u.resolved))

  private def _owned(work: Work, ownedpaths: Vector[String]): Boolean = B.pathsOwned(work.paths, ownedpaths) &&
    work.upstream.forall(u => !(u.imported ++ u.resolved).exists(p => B.pathsOwned(Vector(p), ownedpaths)))

  def bound(payload: C.Payload, work: Work): Boolean = payload != null && valid(work) &&
    payload.continuation.contains(work.continuation) && payload.candidate.contains(work.continuation.parent) &&
    payload.changedPaths == Vector.empty && payload.diff.contains("") && payload.stepEvidence.isEmpty &&
    payload.selectedPaths == payload.stagedPaths && payload.sourceRevision != null &&
    payload.sourceRevision.toLongOption.exists(n => n > 0 && n < work.originalCandidate.revision.toLong)

  private def _subject(controller: O.State, candidate: C.Saved): Boolean = controller != null && candidate != null &&
    candidate.payload != null && candidate.payload.committedWork.isEmpty &&
    controller.cursor < controller.plan.steps.size && controller.candidate.nonEmpty &&
    controller.closureIntent.isEmpty && candidate.payload.step == controller.plan.steps(controller.cursor).identity &&
    candidate.payload.candidate == controller.candidate && candidate.payload.continuation.exists(p =>
      p.parent == controller.candidateBase && p.parent.tree == controller.candidate.get.tree &&
      O.continuationValid(controller.tipSnapshot, p) && O.checkpointAncestryValid(p)) &&
    candidate.payload.changedPaths.isEmpty && candidate.payload.diff.contains("") &&
    candidate.payload.selectedPaths == candidate.payload.stagedPaths && candidate.payload.stepEvidence.isEmpty

  def eligible(controller: O.State, candidate: C.Saved): Boolean = _subject(controller, candidate) &&
    controller.stage == O.Stage.Validation && controller.checksReceipt.isEmpty &&
    controller.reviewEvidence.isEmpty && controller.stepAdmission.isEmpty

  /** An empty accepted candidate can never commit. Its checks and review saw no
    * Step change, so they remain history and cannot close the committed work.
    */
  def closingEligible(controller: O.State, candidate: C.Saved): Boolean = _subject(controller, candidate) &&
    controller.requalifyCommittedWorkC.isSuccess

  private val _validation_cause = "ordered-candidate:committed-work"
  private[admission] val closingCause = "ordered-candidate:committed-work-closing"

  private def _reference(record: InstanceRecord, cause: String) = WorkflowMechanicalTransition.Reference(
    record.identity.value + ":ordered-candidate:" + record.revision.value + ":" +
      cause.stripPrefix("ordered-candidate:"), "1")

  /** Structural relation only. Storage readers separately authenticate both records. */
  private[admission] def relationC(original: C.Saved, supplement: C.Saved,
    controller: O.State): Consequence[Unit] =
    if (eligible(controller, original)) _relation_c(original, original.record, supplement, controller, _validation_cause)
    else F.invalid("committed work relation has no eligible original candidate")

  /** The original candidate precedes its checks and review; the supplement follows Closing. */
  private[admission] def closingRelationC(original: C.Saved, frontier: InstanceRecord, supplement: C.Saved,
    controller: O.State): Consequence[Unit] =
    if (closingEligible(controller, original) && frontier != null && frontier.identity == original.record.identity &&
        frontier.revision.value > original.record.revision.value &&
        frontier.currentProgression.contains(ProgressionReference("phase.Closing")))
      _relation_c(original, frontier, supplement, controller, closingCause)
    else F.invalid("committed work relation has no eligible Closing candidate")

  private def _relation_c(original: C.Saved, frontier: InstanceRecord, supplement: C.Saved,
    controller: O.State, cause: String): Consequence[Unit] = for {
    _ <- if (supplement != null && supplement.payload != null) Consequence.unit
      else F.invalid("committed work relation has no supplement")
    _ <- supplement.payload.committedWork.filter(w => bound(supplement.payload, w) &&
      w.originalCandidate == ContextReference(original.record.identity.value, original.record.revision.value.toString) &&
      w.acceptedTip == controller.tipSnapshot && _owned(w, controller.plan.steps(controller.cursor).ownedPaths))
      .map(Consequence.success).getOrElse(F.invalid("committed work relation crosses its exact original record, Step or ownership"))
    _ <- if (supplement.payload.copy(committedWork = None) == original.payload) Consequence.unit
      else F.invalid("committed work relation changes original candidate facts")
    expected <- frontier.appendC(frontier.revision, F.history(frontier, "phase.Validation", cause))
    _ <- if (expected == supplement.record) Consequence.unit
      else F.invalid("committed work relation is not the exact adjacent native history")
  } yield ()

  private def _original_c(session: F.Session, core: ActionCall.Core, candidate: C.Saved): Consequence[Unit] = for {
    _ <- if (candidate.record != null && candidate.payload.committedWork.isEmpty &&
        candidate.record.currentProgression.contains(ProgressionReference("phase.Validation")) &&
        candidate.record.causation.value == "ordered-candidate:candidate") Consequence.unit
      else F.invalid("committed work has no original native candidate")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, C.codec)
    original <- adapter.loadRetainedC(WorkflowMechanicalTransition.Reference(candidate.record.identity.value +
      ":ordered-candidate:" + candidate.payload.sourceRevision + ":candidate", "1"))(using core.executionContext)
    _ <- if (original.exists(v => v.receipt.next == candidate.record && v.receipt.payload.value == candidate.payload))
      Consequence.unit else F.invalid("committed work rewrites its original actual managed candidate")
    instances <- session.storage.bindInstancesC()(using core.executionContext)
    actual <- instances.loadC(candidate.record.identity)(using core.executionContext).flatMap(_.map(Consequence.success)
      .getOrElse(F.invalid("committed work instance is absent")))
    prefix <- GoalPhaseNativeHistory.prefixC(actual, candidate.record.revision)
    _ <- if (prefix == candidate.record) Consequence.unit else F.invalid("committed work original is not actual native history")
  } yield ()

  /** Only load the exact adjacent supplement. Never append from retained code. */
  def retainedC(session: F.Session, core: ActionCall.Core, original: C.Saved,
    controller: O.State): Consequence[Option[C.Saved]] =
    _retained_c(session, core, original, original.record, _validation_cause, relationC(original, _, controller))

  /** Closing-side counterpart. The frontier is the exact unattempted Closing record. */
  def retainedClosingC(session: F.Session, core: ActionCall.Core, original: C.Saved, frontier: InstanceRecord,
    controller: O.State): Consequence[Option[C.Saved]] =
    _retained_c(session, core, original, frontier, closingCause, closingRelationC(original, frontier, _, controller))

  private def _retained_c(session: F.Session, core: ActionCall.Core, original: C.Saved, frontier: InstanceRecord,
    cause: String, relationc: C.Saved => Consequence[Unit]): Consequence[Option[C.Saved]] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, C.codec)
    value <- adapter.loadRetainedC(_reference(frontier, cause))(using core.executionContext)
    saved <- value match {
      case None => Consequence.success(Option.empty[C.Saved])
      case Some(value) => for {
        _ <- _original_c(session, core, original)
        payload = value.receipt.payload.value
        _ <- relationc(C.Saved(value.receipt.next, payload))
        expected = value.receipt.next
        instances <- session.storage.bindInstancesC()(using core.executionContext)
        current <- instances.loadC(original.record.identity)(using core.executionContext).flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("committed work instance is absent")))
        prefix <- GoalPhaseNativeHistory.prefixC(current, expected.revision)
        _ <- if (prefix == expected) Consequence.unit else F.invalid("committed work supplement is outside actual native history")
      } yield Some(C.Saved(expected, payload))
    }
  } yield saved

  def authenticateC(session: F.Session, core: ActionCall.Core, candidate: C.Saved,
    controller: O.State): Consequence[Unit] = for {
    work <- candidate.payload.committedWork.map(Consequence.success).getOrElse(F.invalid("committed work is absent"))
    instances <- session.storage.bindInstancesC()(using core.executionContext)
    current <- instances.loadC(candidate.record.identity)(using core.executionContext).flatMap(_.map(Consequence.success)
      .getOrElse(F.invalid("committed work instance is absent")))
    revision <- if (valid(work)) Consequence.success(InstanceRevision(work.originalCandidate.revision.toLong))
      else F.invalid("committed work has no valid original revision")
    original <- GoalPhaseNativeHistory.prefixC(current, revision)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, C.codec)
    cause = if (candidate.record.causation.value == closingCause) closingCause else _validation_cause
    frontier <- if (cause == closingCause)
        GoalPhaseNativeHistory.prefixC(current, InstanceRevision(candidate.record.revision.value - 1))
      else Consequence.success(original)
    retained <- adapter.loadRetainedC(_reference(frontier, cause))(using core.executionContext)
    _ <- _original_c(session, core, C.Saved(original, candidate.payload.copy(committedWork = None)))
    expected <- frontier.appendC(frontier.revision, F.history(frontier, "phase.Validation", cause))
    _ <- if (work.originalCandidate.identity == original.identity.value && bound(candidate.payload, work) &&
        expected == candidate.record && retained.exists(v => v.receipt.next == expected && v.receipt.payload.value == candidate.payload) &&
        work.acceptedTip == controller.tipSnapshot && candidate.payload.step == controller.plan.steps(controller.cursor).identity &&
        _owned(work, controller.plan.steps(controller.cursor).ownedPaths)) Consequence.unit
      else F.invalid("committed work does not bind its exact retained candidate and current Step")
  } yield ()

  /** Retained live replay checks immutable Git facts without pinning later HEAD/index. */
  def verifyCommittedFactsC(core: ActionCall.Core, work: Work): Consequence[Unit] = for {
    _ <- if (valid(work)) Consequence.unit else F.invalid("committed work proof is malformed")
    _ <- work.continuation.lineage.foldLeft(Consequence.unit) { (prior, saved) => for {
      _ <- prior
      actual <- G.commitC(core, saved.identity)
      _ <- if (actual.identity == saved.identity && actual.tree == saved.tree && actual.parents == saved.parents) Consequence.unit
        else F.invalid("committed work ancestry differs from actual native metadata")
    } yield () }
    changes <- _tree_paths_c(core, work.acceptedTip.tree, work.continuation.parent.tree)
    _ <- work.upstream match {
      case None => if (changes.toSet == work.paths.toSet) Consequence.unit
        else F.invalid("committed work paths differ from immutable accepted-tip-to-checkpoint trees")
      case Some(upstream) => for {
        parent <- G.commitC(core, upstream.parent.head)
        distinct <- _tree_paths_c(core, upstream.parent.tree, work.continuation.parent.tree)
        _ <- if (parent.tree == upstream.parent.tree && work.paths.forall(changes.contains) &&
            attribute(changes, distinct, work.paths, upstream.parent) == upstream) Consequence.unit
          else F.invalid("committed merge work differs from its immutable accepted tip, checkpoint or upstream trees")
      } yield ()
    }
  } yield ()

  private def _tree_paths_c(core: ActionCall.Core, before: String, after: String): Consequence[Vector[String]] = for {
    basetree <- GitObjectId.parseC(before)
    endtree <- GitObjectId.parseC(after)
    changes <- E.executeGitC(core, GitOperation.TreeChanges(basetree, endtree)).flatMap(_.valueC)
  } yield changes.map(_.path.value)

  /** Attribute every path changed since the accepted tip. A path absent from
    * `distinct` has the upstream's exact content, including its deletion.
    */
  private[admission] def attribute(changed: Vector[String], distinct: Vector[String], owned: Vector[String],
    parent: O.Snapshot): Upstream = {
    val (stepowned, foreign) = changed.partition(owned.toSet.contains)
    val differs = distinct.toSet
    val (resolved, imported) = foreign.partition(differs.contains)
    Upstream(parent, stepowned.filterNot(differs.contains), imported, resolved)
  }

  private def _upstream_c(core: ActionCall.Core, anchor: O.Snapshot, proof: O.CandidateContinuation,
    owned: Vector[String]): Consequence[Option[Upstream]] = proof.lineage.head.parents.lift(1) match {
    case None => Consequence.success(None)
    case Some(identity) => for {
      parent <- G.commitC(core, identity)
      changed <- _tree_paths_c(core, anchor.tree, proof.parent.tree)
      distinct <- _tree_paths_c(core, parent.tree, proof.parent.tree)
    } yield Some(attribute(changed, distinct, owned, O.Snapshot(parent.identity, parent.tree)))
  }

  /** Exact owned file sections of one complete Git diff. Missing or ambiguous
    * sections refuse; content lines never start with the section header.
    */
  private[admission] def ownedDiffC(diff: String, paths: Vector[String]): Consequence[String] = {
    val sections = diff.split("(?md)^(?=diff --git )").toVector.filter(_.nonEmpty)
    val selected = paths.map(path => sections.filter(_.linesIterator.nextOption()
      .contains("diff --git a/" + path + " b/" + path)))
    if (selected.nonEmpty && selected.forall(_.size == 1)) Consequence.success(selected.flatten.mkString)
    else F.invalid("committed merge work has no exact diff for every Step path")
  }

  private def _work_diff_c(diff: GitDiff, paths: Vector[String], upstream: Option[Upstream]): Consequence[String] =
    for {
      text <- if (upstream.isEmpty) Consequence.success(diff.text) else ownedDiffC(diff.text, paths)
      binary = if (upstream.isEmpty) diff.isBinary
        else text.linesIterator.exists(line => line.startsWith("Binary files ") || line == "GIT binary patch")
      _ <- if (!binary) Consequence.unit else F.invalid("committed work contains a binary Step change")
    } yield text

  /** Typed Git observations pin HEAD/tree/index before and after the full diff. */
  def observeC(d: F.Declaration, core: ActionCall.Core, work: Work): Consequence[Unit] = for {
    _ <- if (valid(work)) Consequence.unit else F.invalid("committed work proof is malformed")
    root <- G.rootC(core)
    before <- G.inspectC(core)
    index <- G.indexTreeC(core)
    _ <- if (root == d.target.root.toString && before.observed.branch == d.target.localBranch &&
        before.mergeHead.isEmpty && before.observed.dirty.isEmpty &&
        O.Snapshot(before.observed.head, before.observed.tree) == work.continuation.parent && index == work.continuation.parent.tree)
      Consequence.unit else F.invalid("committed work checkpoint root, branch, clean state or index drifted")
    _ <- verifyCommittedFactsC(core, work)
    anchor <- GitObjectId.parseC(work.acceptedTip.head)
    paths <- E.executeGitC(core, GitOperation.PendingPaths(anchor)).flatMap(_.valueC)
    diff <- E.executeGitC(core, GitOperation.PendingDiff(anchor)).flatMap(_.valueC)
    foreign = work.upstream.toVector.flatMap(u => u.imported ++ u.resolved).toSet
    text <- _work_diff_c(diff, work.paths, work.upstream)
    _ <- if (paths.map(_.value).filterNot(foreign.contains) == work.paths && text == work.diff) Consequence.unit
      else F.invalid("committed work paths or diff differ from the complete accepted-tip-to-checkpoint work")
    after <- G.inspectC(core)
    afterindex <- G.indexTreeC(core)
    afterroot <- G.rootC(core)
    _ <- if (before == after && index == afterindex && root == afterroot) Consequence.unit
      else F.invalid("committed work checkpoint drifted during observation")
  } yield ()

  def advanceC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, original: C.Saved): Consequence[C.Saved] =
    if (from == original.record && eligible(controller, original))
      _advance_c(session, d, core, from, controller, original, _validation_cause)
    else F.invalid("committed work requires its exact unchecked original Validation frontier")

  /** One append from an unattempted Closing back to Validation. No Git effect,
    * result rewrite or repair charge follows.
    */
  def advanceClosingC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, original: C.Saved): Consequence[C.Saved] = for {
    _ <- if (closingEligible(controller, original) &&
        from.currentProgression.contains(ProgressionReference("phase.Closing"))) Consequence.unit
      else F.invalid("committed work requires its exact accepted empty Closing frontier")
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits("Closing", "committed-work-requalified", "Validation"))
      Consequence.unit else F.invalid("committed work requalification is absent from CML")
    saved <- _advance_c(session, d, core, from, controller, original, closingCause)
  } yield saved

  private def _advance_c(session: F.Session, d: F.Declaration, core: ActionCall.Core, from: InstanceRecord,
    controller: O.State, original: C.Saved, cause: String): Consequence[C.Saved] = for {
    _ <- _original_c(session, core, original)
    proof = original.payload.continuation.get
    ownership = controller.plan.steps(controller.cursor).ownedPaths
    anchor <- GitObjectId.parseC(controller.tipSnapshot.head)
    pending <- E.executeGitC(core, GitOperation.PendingPaths(anchor)).flatMap(_.valueC)
    diff <- E.executeGitC(core, GitOperation.PendingDiff(anchor)).flatMap(_.valueC)
    changed = pending.map(_.value)
    owned = if (proof.lineage.head.parents.size == 1) changed
      else changed.filter(path => B.pathsOwned(Vector(path), ownership))
    _ <- if (owned.nonEmpty) Consequence.unit
      else F.invalid("committed work has no change to an owned Step path since its accepted tip")
    upstream <- _upstream_c(core, controller.tipSnapshot, proof, owned)
    text <- _work_diff_c(diff, owned, upstream)
    work = Work(ContextReference(original.record.identity.value, original.record.revision.value.toString),
      controller.tipSnapshot, proof, owned, text, upstream)
    _ <- if (bound(original.payload, work) && _owned(work, ownership)) Consequence.unit
      else F.invalid("committed work is empty, binary or outside current Step ownership")
    _ <- observeC(d, core, work)
    instances <- session.storage.bindInstancesC()(using core.executionContext)
    current <- instances.loadC(from.identity)(using core.executionContext)
    _ <- if (current.contains(from)) Consequence.unit else F.invalid("committed work cannot omit later native history")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, C.codec)
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(from, cause), from, from.revision,
      F.history(from, "phase.Validation", cause),
      TypedValue(C.codec.typeIdentity, original.payload.copy(committedWork = Some(work)))),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield C.Saved(saved.receipt.next, saved.receipt.payload.value)
}
