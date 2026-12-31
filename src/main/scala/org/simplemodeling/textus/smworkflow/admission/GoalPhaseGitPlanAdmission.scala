package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitSelectionId, GitSelectionParameters}
import org.goldenport.cncf.workspace.WorkspaceId
import GoalPhaseNativeCandidateBoundary as B
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import WorkflowCandidateGitSelection as S
import WorkflowManagedProcessExecution as E

/** Check the newly affected selected-Git scope before saving an authored Plan.
  * The actual admitted candidate determines the filenames used by a later effect.
  */
private[admission] object GoalPhaseGitPlanAdmission {
  def usesDynamicSelection(declaration: F.Declaration): Boolean =
    declaration.closureInstallation.exists(_.planOrdered)

  def admitC(declaration: F.Declaration, core: ActionCall.Core, previous: Option[O.Plan],
    plan: O.Plan, parent: String): Consequence[Unit] =
    if (!usesDynamicSelection(declaration)) Consequence.unit
    else {
      val priorpaths = previous.toVector.flatMap(_.phaseOwnedPaths).toSet
      val registered = (declaration.candidatePaths ++ plan.phaseOwnedPaths).distinct
      val prior = previous.toVector.flatMap(_commit_scopes(_, declaration.plannedStepCommits))
        .map(scope => (scope.identity, scope.ordinal) -> scope.owned).toMap
      val changed = _commit_scopes(plan, declaration.plannedStepCommits).flatMap { scope =>
        val covered = prior.getOrElse((scope.identity, scope.ordinal), Vector.empty)
        scope.owned.filterNot(path => covered.exists(B.covers(_, path))).map(path => scope -> path)
      }
      for {
        _ <- plan.phaseOwnedPaths.filterNot(priorpaths).foldLeft(Consequence.unit) { (checked, path) =>
          checked.flatMap(_ => _stage_c(core, registered.indexOf(path) + 1, path))
        }
        _ <- if (changed.isEmpty) Consequence.unit else for {
          workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
          _ <- S.preflightTreeChangesC(core, workspace, parent)
          _ <- changed.foldLeft(Consequence.unit) { case (checked, (scope, path)) =>
            checked.flatMap(_ => _commit_c(core, workspace, parent, scope, path))
          }
        } yield ()
      } yield ()
    }

  private final case class Scope(identity: String, ordinal: Int, owned: Vector[String], message: String)

  private def _commit_scopes(plan: O.Plan, stepcommits: Boolean): Vector[Scope] =
    StandardWorkflowRuntime.stepClosurePolicy(plan).programs.flatMap { program =>
      if (program.step == GoalPhaseNativeReleaseClosure.programIdentity)
        Some(Scope(program.step, program.ordinal, plan.phaseOwnedPaths, "Release " + plan.phase))
      else Option.when(stepcommits)(plan.steps.find(_.identity == program.step)).flatten.map { step =>
        Scope(step.identity, program.ordinal, step.ownedPaths, plan.phase + ": " + step.purpose.take(200))
      }
    }

  private def _stage_c(core: ActionCall.Core, ordinal: Int, path: String): Consequence[Unit] =
    E.preflightGoalCandidateStageC(core, ordinal, path) match {
      case Consequence.Failure(cause) =>
        val diagnostic = Consequence.configurationInvalid[Unit](
          s"GoalPhase Plan needs stage-selected-all (goal-path-$ordinal) for [$path]")
        Consequence.Failure(diagnostic.conclusion.copy(previous = Some(cause)))
      case passed => passed
    }

  private def _commit_c(core: ActionCall.Core, workspace: WorkspaceId, parent: String,
    scope: Scope, path: String): Consequence[Unit] = for {
    identity <- GitSelectionId.parseC("goal-step-" + scope.ordinal)
    selected <- S.literalPathsC(Vector(path), scope.owned)
    prepared = S.Prepared(workspace, GitSelectionParameters(identity, selected, Some(scope.message)))
    _ <- S.preflightC(core, prepared, parent)
  } yield ()
}
