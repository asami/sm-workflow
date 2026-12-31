package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.WorkspaceId
import GoalPhaseNativeCandidateBoundary as B
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E

/** A candidate supplies literal changed filenames. The owning invocation supplies
  * the commit message, and CNCF owns admission of each operation and workspace.
  */
private[admission] object WorkflowCandidateGitSelection {
  final case class Prepared(workspace: WorkspaceId, parameters: GitSelectionParameters)

  def literalPathsC(paths: Vector[String], owned: Vector[String]): Consequence[Vector[GitPath]] = {
    val limit = 256
    val distinct = paths.distinct
    if (distinct.size > limit)
      Consequence.stateConflict(s"Candidate Git selection has ${distinct.size} paths, exceeding the limit of $limit")
    else distinct.foldLeft(Consequence.success(Vector.empty[GitPath])) { (prior, raw) => for {
      parsed <- prior
      path <- GitPath.parseC(raw)
      _ <- if (owned.exists(B.covers(_, path.value))) Consequence.unit
        else Consequence.stateConflict(s"Candidate Git path is outside adopted ownership: ${path.value}")
    } yield parsed :+ path }.map(_.sortBy(_.value))
  }

  def fromPathsC(core: ActionCall.Core, identity: GitSelectionId, paths: Vector[String],
    owned: Vector[String]): Consequence[Option[Prepared]] =
    RuntimeGitSelections.selected(core, GitOperation.CommitSelected(identity)) match {
      case None => Consequence.success(None)
      case Some(binding) => _prepared_c(core, binding, paths, owned).map(Some(_))
    }

  def fromTreesC(core: ActionCall.Core, identity: GitSelectionId, parentTree: String, candidateTree: String,
    additional: Vector[String], owned: Vector[String]): Consequence[Option[Prepared]] =
    RuntimeGitSelections.selected(core, GitOperation.CommitSelected(identity)) match {
      case None => Consequence.success(None)
      case Some(binding) => for {
        parent <- GitObjectId.parseC(parentTree)
        candidate <- GitObjectId.parseC(candidateTree)
        changes <- if (parent == candidate) Consequence.success(Vector.empty[GitTreeChange])
          else E.executeGitC(core, GitOperation.TreeChanges(parent, candidate)).flatMap(_.valueC)
        paths = changes.map(_.path.value) ++ additional
        prepared <- if (paths.isEmpty) Consequence.success(None)
          else _prepared_c(core, binding, paths, owned).map(Some(_))
      } yield prepared
    }

  def checkC(core: ActionCall.Core, prepared: Prepared, parent: String): Consequence[E.GoalIndexPreparation] = for {
    base <- GitObjectId.parseC(parent)
    selection = _inspection_parameters(prepared)
    operation = GitOperation.CheckSelectedIndex(selection.identity, base)
    result <- E.executeSelectedGitC(core, operation, selection, prepared.workspace.value)
    value <- result.valueC
    _ <- _actual_paths_c(selection, result)
  } yield E.GoalIndexPreparation(value, result.selectedPaths.map(_.value))

  def changesC(core: ActionCall.Core, prepared: Prepared, parent: String): Consequence[Vector[GitTreeChange]] = for {
    base <- GitObjectId.parseC(parent)
    selection = _inspection_parameters(prepared)
    operation = GitOperation.SelectedIndexChanges(selection.identity, base)
    result <- E.executeSelectedGitC(core, operation, selection, prepared.workspace.value)
    changes <- result.valueC
    _ <- _actual_paths_c(selection, result)
    _ <- if (changes.forall(change => selection.paths.contains(change.path))) Consequence.unit
      else Consequence.stateConflict("Selected index changes include a path outside the exact candidate filenames")
  } yield changes

  /** The owner retains the receipt before interpreting the actual selected paths. */
  def commitC(core: ActionCall.Core, prepared: Prepared): Consequence[GitExecutionResult[Unit]] =
    E.executeSelectedGitC(core, GitOperation.CommitSelected(prepared.parameters.identity),
      prepared.parameters, prepared.workspace.value)

  def matchesSuccessful(prepared: Prepared, result: GitExecutionResult[Unit]): Boolean =
    result.outcome == GitExecutionOutcome.Succeeded &&
      result.operation == GitOperation.CommitSelected(prepared.parameters.identity) &&
      result.target == GitTarget(prepared.workspace, Some(prepared.parameters)) &&
      _matches_paths(prepared.parameters, result.selectedPaths)

  def selectedDirty(values: Vector[G.DirtyPath], paths: Vector[String], requireStaged: Boolean): Boolean = {
    val selected = paths.toSet
    values != null && values.forall { value =>
      value != null && value.renamedFrom != null && {
        val endpoints = value.path +: value.renamedFrom.toVector
        val renamed = "RC".contains(value.index) || "RC".contains(value.worktree)
        val valid = endpoints.forall(GitPath.parseC(_).isSuccess) && endpoints.distinct == endpoints &&
          (value.renamedFrom.isDefined == renamed) && (value.index != ' ' || value.worktree != ' ')
        valid && (if (endpoints.exists(selected))
          endpoints.forall(selected) && B.scopedDirty(Vector(value), paths, requireStaged)
        else !endpoints.exists(path => paths.exists(selectedpath =>
          B.covers(selectedpath, path) || B.covers(path, selectedpath))) &&
          B.scopedDirty(Vector(value), endpoints, staged = false))
      }
    }
  }

  def preflightTreeChangesC(core: ActionCall.Core, workspace: WorkspaceId, parent: String): Consequence[Unit] =
    GitObjectId.parseC(parent).flatMap(base =>
      _preflight_c(core, GitTarget(workspace), GitOperation.TreeChanges(base, base)))

  def preflightC(core: ActionCall.Core, prepared: Prepared, parent: String): Consequence[Unit] = for {
    base <- GitObjectId.parseC(parent)
    selection = _inspection_parameters(prepared)
    inspection = GitTarget(prepared.workspace, Some(selection))
    _ <- _preflight_c(core, inspection, GitOperation.CheckSelectedIndex(selection.identity, base))
    _ <- _preflight_c(core, inspection, GitOperation.SelectedIndexChanges(selection.identity, base))
    _ <- _preflight_c(core, GitTarget(prepared.workspace, Some(prepared.parameters)),
      GitOperation.CommitSelected(selection.identity))
  } yield ()

  private def _prepared_c(core: ActionCall.Core, binding: GitSelectionParameters, paths: Vector[String],
    owned: Vector[String]): Consequence[Prepared] = for {
    selected <- literalPathsC(paths, owned)
    _ <- if (selected.nonEmpty) Consequence.unit else Consequence.stateConflict("Candidate Git selection has no changed filenames")
    _ <- if (binding.message.exists(_.trim.nonEmpty)) Consequence.unit
      else Consequence.configurationInvalid(s"Candidate Git selection ${binding.identity.value} needs its approved commit message")
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
  } yield Prepared(workspace, binding.copy(paths = selected))

  private def _inspection_parameters(prepared: Prepared): GitSelectionParameters =
    prepared.parameters.copy(message = None)

  private def _matches_paths(selection: GitSelectionParameters, actual: Vector[GitPath]): Boolean =
    actual != null && actual.size == selection.paths.size && actual.toSet == selection.paths.toSet

  private def _actual_paths_c(selection: GitSelectionParameters, result: GitExecutionResult[?]): Consequence[Unit] =
    if (_matches_paths(selection, result.selectedPaths)) Consequence.unit
    else Consequence.stateConflict(s"${result.operation.kind.wireName} reported a different selection for ${selection.identity.value}")

  private def _preflight_c(core: ActionCall.Core, target: GitTarget, operation: GitOperation[?]): Consequence[Unit] =
    GitExecutionPreflight.validateC(core.executionContext, target, operation) match {
      case Consequence.Failure(cause) =>
        val scope = target.selection.fold("")(selection => selection.paths.map(_.value).mkString(" for [", ", ", "]"))
        val diagnostic = Consequence.configurationInvalid[Unit](
          s"Candidate Git selection needs ${operation.kind.wireName} in workspace ${target.workspaceId.value}$scope")
        Consequence.Failure(diagnostic.conclusion.copy(previous = Some(cause)))
      case passed => passed
    }
}
