package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.cncf.processexecution.{GitOperationKind, GitPath}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target

/** Public strict host JSON, decoded and bound only by ordinary CNCF bootstrap.
  * No producer-private declaration, codec, binding or admission is constructed.
  * @since   Oct. 15, 2026
  *  version Oct. 28, 2026
  *  version Nov. 21, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
private[admission] object TypedGitHostPlanFixture {
  val workspace = "sm-workflow-repository"
  val observations: Vector[GitOperationKind] = Vector(GitOperationKind.Branch, GitOperationKind.Root,
    GitOperationKind.Head, GitOperationKind.Tree, GitOperationKind.Status, GitOperationKind.Shallow,
    GitOperationKind.Replacements, GitOperationKind.MergeHead, GitOperationKind.TrackingTip,
    GitOperationKind.Relation, GitOperationKind.MergeBase)
  val integration: Vector[GitOperationKind] = observations ++ Vector(GitOperationKind.RemoteTip,
    GitOperationKind.Fetch, GitOperationKind.FastForward, GitOperationKind.IndexTree, GitOperationKind.CheckPendingIndex)
  // Managed worktree programs require an explicit destination and branch.
  val ordinary: Vector[GitOperationKind] = GitOperationKind.values.toVector.filterNot(kind =>
    Set(GitOperationKind.StageSelected, GitOperationKind.StageSelectedAll, GitOperationKind.CommitSelected,
      GitOperationKind.CheckSelectedIndex, GitOperationKind.SelectedIndexChanges, GitOperationKind.TreeEntries,
      GitOperationKind.CheckIgnore, GitOperationKind.PreparePurposeCandidate, GitOperationKind.MaterializePurposeCandidate,
      GitOperationKind.CommitPurposeCandidate, GitOperationKind.CreateManagedWorktree,
      GitOperationKind.ObserveManagedWorktree, GitOperationKind.RetireManagedWorktree,
      GitOperationKind.ReconnectManagedWorktree)(kind))
  val limits: Json = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 30000L,
    "terminationGraceMillis" -> 1000L, "stdinBytes" -> 2097152L, "stdoutBytes" -> 131072L,
    "stderrBytes" -> 16384L, "argumentCount" -> 512L, "argumentBytes" -> 131072L,
    "artifactCount" -> 1L, "artifactBytes" -> 131072L, "workAreaBytes" -> 4194304L)
    .map { case (name, value) => name -> Json.fromLong(value) }*)

  def capability(kind: GitOperationKind, selection: Option[String] = None): String =
    "sm-workflow-git-" + kind.wireName + selection.fold("")(value => "-" + value)

  /** One repository capability, as in a normal host. It admits selections that
    * are chosen at run time, which individually registered programs cannot. */
  def repositoryPlan(target: Target): Json = {
    val identity = "sm-workflow-git"
    val declaration = Json.obj("target" -> Json.fromString(workspace), "capability" -> Json.fromString(identity),
      "identity" -> Json.fromString(identity), "gitExecutable" -> Json.fromString("/usr/bin/git"),
      "localBranch" -> Json.fromString(target.localBranch), "remote" -> Json.fromString(target.remote),
      "remoteBranch" -> Json.fromString(target.remoteBranch), "endpoint" -> Json.fromString(target.endpoint),
      "commitIdentity" -> Json.obj("name" -> Json.fromString("Workflow Fixture"),
        "email" -> Json.fromString("workflow@example.invalid")), "limits" -> limits,
      "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin")))
    plan(target).mapObject(_.add("schema", Json.fromString("cncf.runtime-process-execution.v5"))
      .add("gitPrograms", Json.arr()).add("gitRepositories", Json.arr(declaration))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(SmWorkflowComponent.componentId.name),
        "capabilities" -> Json.arr(Json.fromString(identity))))))
  }

  def plan(target: Target, kinds: Vector[GitOperationKind] = ordinary,
    conflictPaths: Set[String] = Set.empty, goalPaths: Vector[String] = Vector.empty,
    goalMessages: Vector[String] = Vector.empty, programs: Vector[Json] = Vector.empty,
    denied: Set[String] = Set.empty, commitIdentity: Boolean = true,
    goalSelections: Vector[Vector[String]] = Vector.empty, completionReadPaths: Vector[String] = Vector.empty): Json = {
    require(goalMessages != null && goalSelections != null && goalMessages.size == goalSelections.size &&
      goalMessages.size <= 64 && goalSelections.forall(paths => paths != null && paths.nonEmpty && paths.size <= 256 &&
        paths.distinct == paths && paths.forall(path => path != null && GitPath.parseC(path).isSuccess)),
      "Every actual Goal message requires its explicit nonempty unique valid selectedPaths")
    require(completionReadPaths.distinct == completionReadPaths && completionReadPaths.forall(goalPaths.contains),
      "Completion reads require exact existing registered staging paths")
    val identitykinds = Set(GitOperationKind.PendingMerge, GitOperationKind.CommitPending,
      GitOperationKind.CreateCheckpoint, GitOperationKind.CommitSelected)
    def declaration(kind: GitOperationKind, selection: Option[String] = None,
      path: Option[String] = None, message: Option[String] = None, paths: Vector[String] = Vector.empty): Json = {
      val id = capability(kind, selection)
      val fields = Vector("target" -> Json.fromString(workspace), "operation" -> Json.fromString(kind.wireName),
        "capability" -> Json.fromString(id), "identity" -> Json.fromString(id),
        "gitExecutable" -> Json.fromString("/usr/bin/git"), "localBranch" -> Json.fromString(target.localBranch),
        "remote" -> Json.fromString(target.remote), "remoteBranch" -> Json.fromString(target.remoteBranch),
        "endpoint" -> Json.fromString(target.endpoint),
        "commitIdentity" -> (if (identitykinds(kind)) Json.obj("name" -> Json.fromString("Workflow Fixture"),
          "email" -> Json.fromString("workflow@example.invalid")) else Json.Null),
        "selectionId" -> selection.fold(Json.Null)(Json.fromString),
        "selectedPath" -> path.fold(Json.Null)(Json.fromString),
        "commitMessage" -> message.fold(Json.Null)(Json.fromString), "limits" -> limits,
        "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin")))
      Json.obj((fields ++ (if (paths.isEmpty) Vector.empty else
        Vector("selectedPaths" -> Json.fromValues(paths.map(Json.fromString)))))*)
    }
    // CheckIgnore also requires explicit selectedPaths; never emit it as a generic registration.
    val selectedkinds = Set(GitOperationKind.StageSelected, GitOperationKind.StageSelectedAll,
      GitOperationKind.CommitSelected, GitOperationKind.CheckSelectedIndex, GitOperationKind.SelectedIndexChanges,
      GitOperationKind.TreeEntries, GitOperationKind.CheckIgnore)
    val readkinds = if (goalMessages.isEmpty) Vector.empty else Vector(GitOperationKind.BlobContent, GitOperationKind.TreeChanges)
    val git = (kinds ++ readkinds).distinct.filterNot(selectedkinds)
      .filter(kind => commitIdentity || !identitykinds(kind)).map(kind => declaration(kind)) ++
      conflictPaths.toVector.sorted.zipWithIndex.map { case (path, index) =>
        declaration(GitOperationKind.StageSelected, Some("conflict-" + (index + 1)), Some(path))
      } ++ goalPaths.zipWithIndex.map { case (path, index) =>
        declaration(GitOperationKind.StageSelectedAll, Some("goal-path-" + (index + 1)), Some(path))
      } ++ completionReadPaths.map { path =>
        declaration(GitOperationKind.TreeEntries, Some("goal-path-" + (goalPaths.indexOf(path) + 1)), paths = Vector(path))
      } ++ goalMessages.zip(goalSelections).zipWithIndex.flatMap { case ((message, paths), index) =>
        val selection = Some("goal-step-" + (index + 1))
        Vector(declaration(GitOperationKind.CheckSelectedIndex, selection, paths = paths),
          declaration(GitOperationKind.SelectedIndexChanges, selection, paths = paths),
          declaration(GitOperationKind.TreeEntries, selection, paths = paths)) ++
          (if (!commitIdentity) Vector.empty else Vector(declaration(GitOperationKind.CommitSelected,
            selection, message = Some(message), paths = paths)))
      }
    val owner = Json.fromString(SmWorkflowComponent.componentId.name)
    val capabilities = (programs ++ git).map(_.hcursor.get[String]("capability").toOption.get).filterNot(denied)
    Json.obj("schema" -> Json.fromString("cncf.runtime-process-execution.v3"),
      "programs" -> Json.fromValues(programs), "grants" -> Json.arr(Json.obj("componentId" -> owner,
        "capabilities" -> Json.fromValues(capabilities.map(Json.fromString)))),
      "workspaces" -> Json.arr(Json.obj("identity" -> Json.fromString(workspace),
        "root" -> Json.fromString(target.root.toRealPath().toString))),
      "workspaceGrants" -> Json.arr(Json.obj("componentId" -> owner, "workspaceId" -> Json.fromString(workspace),
        "access" -> Json.fromString("manage"))), "sbtPrograms" -> Json.arr(), "gitPrograms" -> Json.fromValues(git))
  }
}
