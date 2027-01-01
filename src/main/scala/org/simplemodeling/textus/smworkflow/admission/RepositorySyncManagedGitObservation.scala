package org.simplemodeling.textus.smworkflow.admission

import io.circe.generic.auto.*

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import WorkflowManagedProcessExecution as E

/** Typed current-UoW facts mapped into the existing persisted business model.
  * Separate observations are not an atomic repository snapshot. The owning
  * progression re-observes preconditions and retains uncertain effect intent.
  * @since   Oct.  6, 2026
  *  version Oct. 25, 2026
  * @version Nov. 17, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncManagedGitObservation {
  final case class DirtyPath(index: Char, worktree: Char, path: String, renamedFrom: Option[String]) {
    def unmerged: Boolean = GitPath.parseC(path).toOption.exists(p =>
      GitStatusEntry(index, worktree, p, renamedFrom.flatMap(x => GitPath.parseC(x).toOption)).unmerged)
  }
  enum Relation { case Equal, LocalAhead, RemoteAhead, Diverged }
  final case class Counts(localAhead: Long, remoteAhead: Long) {
    def relation: Relation = (localAhead > 0, remoteAhead > 0) match {
      case (false, false) => Relation.Equal
      case (true, false) => Relation.LocalAhead
      case (false, true) => Relation.RemoteAhead
      case (true, true) => Relation.Diverged
    }
  }
  final case class Observed(branch: String, head: String, tree: String, dirty: Vector[DirtyPath],
    trackingTip: Option[String], counts: Option[Counts], mergeBase: Option[String] = None)
  final case class Native(observed: Observed, mergeHead: Option[String]) derives io.circe.Codec.AsObject
  final case class Commit(identity: String, tree: String, parents: Vector[String])

  def observeC(core: ActionCall.Core): Consequence[Observed] = for {
    native <- inspectC(core)
    _ <- if (native.mergeHead.isEmpty && !native.observed.dirty.exists(_.unmerged)) Consequence.unit
      else invalid("pending merge or unmerged index requires an owning resolution")
  } yield native.observed

  def inspectC(core: ActionCall.Core): Consequence[Native] = for {
    branch <- branchC(core)
    head <- _value_c(core, GitOperation.Head)
    tree <- _value_c(core, GitOperation.Tree)
    shallow <- _value_c(core, GitOperation.Shallow)
    _ <- if (!shallow) Consequence.unit else invalid("shallow history cannot establish convergence")
    replacements <- _value_c(core, GitOperation.Replacements)
    _ <- if (replacements.isEmpty) Consequence.unit else invalid("replacement history cannot establish convergence")
    merge <- _value_c(core, GitOperation.MergeHead)
    dirty <- _value_c(core, GitOperation.Status)
    localSource = RepositorySyncLocalMain.hop(core).filter(_.cursor.phase == "local").flatMap(_.cursor.sourceTip)
    tracking <- localSource.map(value => GitObjectId.parseC(value).map(Some(_)))
      .getOrElse(_value_c(core, GitOperation.TrackingTip))
    localRelation <- localSource.map(value => RepositorySyncLocalMain.localRelationC(core, head.value, value).map(Some(_)))
      .getOrElse(Consequence.success(None))
    counts <- tracking match {
      case None => Consequence.success(Option.empty[Counts])
      case Some(_) if localRelation.nonEmpty => Consequence.success(Some(localRelation.get._1))
      case Some(_) => _value_c(core, GitOperation.Relation).map(x => Some(Counts(x.localAhead, x.remoteAhead)))
    }
    mergebase <- tracking match {
      case None => Consequence.success(Option.empty[GitObjectId])
      case Some(_) if localRelation.nonEmpty => GitObjectId.parseC(localRelation.get._2).map(Some(_))
      case Some(_) => _value_c(core, GitOperation.MergeBase)
    }
    _ <- if (tracking.isEmpty || mergebase.nonEmpty) Consequence.unit
      else invalid("selected histories have no common ancestor; automatic integration is not authorized")
  } yield Native(Observed(branch, head.value, tree.value, dirty.map(d =>
    DirtyPath(d.indexCode, d.worktreeCode, d.path.value, d.renamedFrom.map(_.value))),
    tracking.map(_.value), counts, mergebase.map(_.value)), merge.map(_.value))

  def indexTreeC(core: ActionCall.Core): Consequence[String] = _value_c(core, GitOperation.IndexTree).map(_.value)

  /** The existing observation owner, with an explicitly admitted logical target.
    * Dependency validation needs local facts, never a remote fetch or convergence.
    */
  def observeInWorkspaceC(core: ActionCall.Core, workspace: String): Consequence[Observed] = {
    def _value_c_[A](operation: GitOperation[A]): Consequence[A] =
      E.executeGitC(core, operation, workspace).flatMap(_.valueC)
    for {
      branch <- _value_c_(GitOperation.Branch)
      head <- _value_c_(GitOperation.Head)
      tree <- _value_c_(GitOperation.Tree)
      shallow <- _value_c_(GitOperation.Shallow)
      replacements <- _value_c_(GitOperation.Replacements)
      merge <- _value_c_(GitOperation.MergeHead)
      dirty <- _value_c_(GitOperation.Status)
      _ <- if (!shallow && replacements.isEmpty && merge.isEmpty && !dirty.exists(_.unmerged)) Consequence.unit
        else invalid("dependency observation requires ordinary local Git history without pending merge")
    } yield Observed(branch, head.value, tree.value, dirty.map(d =>
      DirtyPath(d.indexCode, d.worktreeCode, d.path.value, d.renamedFrom.map(_.value))), None, None)
  }

  def commitC(core: ActionCall.Core, identity: String): Consequence[Commit] = for {
    oid <- GitObjectId.parseC(identity)
    observed <- _value_c(core, GitOperation.CommitMetadata(oid))
    _ <- if (observed.commit == oid) Consequence.unit else invalid("observed commit differs from the selected object")
  } yield Commit(observed.commit.value, observed.tree.value, observed.parents.map(_.value))

  def rootC(core: ActionCall.Core): Consequence[String] = _value_c(core, GitOperation.Root)
  def branchC(core: ActionCall.Core): Consequence[String] = _value_c(core, GitOperation.Branch)
  def remoteTipC(core: ActionCall.Core, branch: String): Consequence[String] = for {
    selected <- GitBranchName.parseC(branch)
    result <- E.executeGitC(core, GitOperation.RemoteTip)
    observed <- remoteTipResultC(result)
    _ <- if (observed.branch == selected) Consequence.unit else invalid("advertised tip differs from the selected upstream branch")
  } yield observed.tip.value

  /** ls-remote --exit-code's no-match result requires its complete empty
    * captures and actual terminal status. Other remote-access/command failures
    * keep the producer's concrete safe termination/capture diagnostics.
    */
  def remoteTipResultC(result: GitExecutionResult[GitRemoteTip]): Consequence[GitRemoteTip] = {
    def _empty_(capture: ProcessExecutionCapture): Boolean =
      !capture.truncated && capture.byteCount == 0 && capture.content.isEmpty
    if (result.operation == GitOperation.RemoteTip && result.outcome == GitExecutionOutcome.Failed(2) &&
        result.processResult.termination == ProcessExecutionTermination.Exited(2) &&
        _empty_(result.processResult.stdout) && _empty_(result.processResult.stderr))
      invalid("configured remote destination has no matching advertised branch (complete ls-remote no-match result)")
    else result.valueC
  }

  private def _value_c[A](core: ActionCall.Core, operation: GitOperation[A]): Consequence[A] =
    E.executeGitC(core, operation).flatMap(_.valueC)
  private def invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("RepositorySync Git observation " + reason)
}
