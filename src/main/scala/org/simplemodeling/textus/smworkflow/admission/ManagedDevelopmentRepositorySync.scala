package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.Consequence

/** Narrow the existing native RepositorySync to the admitted dependency source.
  * This is a selection of existing CNCF resources, not another workspace profile,
  * synchronization workflow, source acquisition or producer build/publication.
  * @since   Nov. 12, 2026
  *  version Nov. 21, 2026
  * @version Dec.  2, 2026
  * @author ASAMI, Tomoharu
  */
private[smworkflow] object ManagedDevelopmentRepositorySync {
  val mainIntegration = RepositorySyncPolicies.mainIntegration

  /** Traverse only typed commit metadata from the freshly observed remote tip.
    * An incomplete or over-bound traversal is not evidence of inclusion. */
  private[smworkflow] def containsCommitC(tip: String, accepted: String,
    parents: String => Consequence[Vector[String]], limit: Int = 10000): Consequence[Boolean] = {
    import org.goldenport.cncf.processexecution.GitObjectId
    if (!GitObjectId.parseC(tip).isSuccess || !GitObjectId.parseC(accepted).isSuccess || limit <= 0)
      return invalid("remote ancestry inputs are invalid")
    var pending = List(tip)
    var visited = Set.empty[String]
    while (pending.nonEmpty) {
      val current = pending.head
      pending = pending.tail
      if (current == accepted) return Consequence.success(true)
      if (!visited(current)) {
        if (visited.size >= limit) return invalid("remote ancestry traversal exceeded its bound")
        visited += current
        parents(current) match {
          case Consequence.Success(values) if values != null && values.forall(v => GitObjectId.parseC(v).isSuccess) =>
            pending = values.toList ::: pending
          case Consequence.Success(_) => return invalid("remote ancestry metadata is malformed")
          case failure => return failure.map(_ => false)
        }
      }
    }
    Consequence.success(false)
  }

  private[smworkflow] def remoteContainsC(core: org.goldenport.cncf.action.ActionCall.Core,
    workspace: String, observedTip: String, accepted: String): Consequence[Boolean] =
    containsCommitC(observedTip, accepted, commit => for {
      id <- org.goldenport.cncf.processexecution.GitObjectId.parseC(commit)
      metadata <- WorkflowManagedProcessExecution.executeGitC(core,
        org.goldenport.cncf.processexecution.GitOperation.CommitMetadata(id), workspace).flatMap(_.valueC)
      _ <- if (metadata.commit == id) Consequence.unit else invalid("remote ancestry metadata crosses its requested commit")
    } yield metadata.parents.map(_.value))

  /** Re-read the remote and source; a saved successful sync alone is not a
    * current deletion admission. The caller resolves the member through the
    * trusted workspace graph before supplying it. */
  private[smworkflow] def verifiedRetirementSourceC(core: org.goldenport.cncf.action.ActionCall.Core,
    member: RepositorySyncDirectoryList.Member, source: DependencyDevelopmentDelivery.AcceptedTemporarySource,
    sync: RepositorySyncNativeConvergence.Result): Consequence[String] = for {
    owner <- Option(source).flatMap(s => Option(s.owner)).map(Consequence.success)
      .getOrElse(invalid("temporary source is absent"))
    _ <- if (member != null && sync != null && DependencyDevelopmentDelivery.temporaryOwnerValid(owner) &&
      member.workspace == owner.workspace && member.repositoryIdentity == owner.repository && member.root == owner.root &&
      member.localBranch == owner.selection.branch && member.remote == owner.remote && member.remoteBranch == owner.remoteBranch &&
      member.endpoint == owner.endpoint && sync.repositoryRoot == owner.root && sync.localBranch == owner.selection.branch &&
      sync.remote == owner.remote && sync.remoteBranch == owner.remoteBranch && sync.instanceIdentity.nonEmpty)
      Consequence.unit else invalid("verified sync crosses the retained temporary worktree or remote")
    remote <- WorkflowManagedProcessExecution.executeGitC(core,
      org.goldenport.cncf.processexecution.GitOperation.RemoteTip, owner.selection.sourceWorkspace)
      .flatMap(RepositorySyncManagedGitObservation.remoteTipResultC)
    _ <- if (remote.branch.value == owner.remoteBranch) Consequence.unit else invalid("fresh remote branch differs")
    observed <- RepositorySyncManagedGitObservation.observeInWorkspaceC(core, owner.workspace)
    _ <- if (observed.branch == owner.selection.branch && observed.dirty.isEmpty && observed.head == remote.tip.value)
      Consequence.unit else invalid("temporary worktree is dirty, moved or contains unpublished changes")
    accepted <- org.goldenport.cncf.processexecution.GitObjectId.parseC(source.head)
    metadata <- WorkflowManagedProcessExecution.executeGitC(core,
      org.goldenport.cncf.processexecution.GitOperation.CommitMetadata(accepted), owner.selection.sourceWorkspace).flatMap(_.valueC)
    _ <- if (metadata.commit == accepted && metadata.tree.value == source.tree) Consequence.unit
      else invalid("accepted source tree differs from its actual commit")
    included <- remoteContainsC(core, owner.selection.sourceWorkspace, remote.tip.value, source.head)
    _ <- if (included) Consequence.unit else invalid("accepted source is not included in the current remote branch")
  } yield remote.tip.value

  /** No edge means the ordinary resolver still owns the request. A selected edge
    * binds only its provider repository, independently of localJar/localProject.
    * Reconnect must preserve the native Start's actual source root; a changed
    * configuration never moves an existing Session to a different B checkout.
    */
  def selectC(policy: Option[ManagedDevelopmentRuntime.Policy], repository: String, plan: Json,
    retainedRoot: Option[String], mainRoute: Option[String]): Consequence[Option[RepositorySyncDirectoryList.Member]] =
    policy.flatMap(p => p.repositorySyncEdge.map(id => p -> id)) match {
      case None => Consequence.success(None)
      case Some((p, id)) => for {
        _ <- ManagedDevelopment.validateC(p.definition)
        edge <- oneC(p.definition.edges.filter(_.identity == id), "selected dependency edge is absent or ambiguous")
        selected <- if (edge.provider.repository != repository) Consequence.success(None) else for {
          workspaces <- plan.hcursor.get[Vector[Json]]("workspaces").fold(e => invalid(e.message), Consequence.success)
          workspace <- oneC(workspaces.filter(_.hcursor.get[String]("identity").contains(edge.provider.workspace)),
            "selected provider workspace is absent or ambiguous")
          root <- workspace.hcursor.get[String]("root").fold(e => invalid(e.message), Consequence.success)
          members <- RepositorySyncDirectoryList.resolveC(Vector(root), plan, "managed-dependency")
          member <- oneC(members, "selected provider has no unique native Git binding")
          _ <- if (member.workspace == edge.provider.workspace && member.repositoryIdentity == edge.provider.repository)
            Consequence.unit else invalid("dependency source differs from the configured native repository binding")
          _ <- if (retainedRoot.forall(_ == member.root)) Consequence.unit
            else invalid("selected dependency source differs from the original RepositorySync Session")
          _ <- if (member.remoteBranch != "main" || mainRoute.contains("direct")) Consequence.unit
            else invalid("managed dependency remote main requires scoped main-integration=direct")
        } yield Some(member)
      } yield selected
    }

  /** Reuse the admitted edge graph for selected consumers.
    * A batch never discovers or incorporates an unselected checkout. */
  def orderC(policy: Option[ManagedDevelopmentRuntime.Policy], members: Vector[RepositorySyncDirectoryList.Member]):
      Consequence[(Vector[RepositorySyncDirectoryList.Member], Map[String, Vector[String]])] = {
    val selected = members.map(m => m.workspace -> m).toMap
    val edges = policy.toVector.flatMap(_.definition.edges).filter(e => selected.contains(e.consumer.workspace))
    for {
      _ <- policy.fold(Consequence.unit)(p => ManagedDevelopment.validateC(p.definition))
      _ <- if (edges.forall(e => selected.contains(e.provider.workspace))) Consequence.unit
        else invalid("selected consumer requires its explicitly registered provider in the directory selection")
      _ <- if (edges.forall(e => selected(e.provider.workspace).repositoryIdentity == e.provider.repository &&
          selected(e.consumer.workspace).repositoryIdentity == e.consumer.repository)) Consequence.unit
        else invalid("selected edge endpoint differs from its native repository binding")
      dependencies = edges.groupBy(e => selected(e.consumer.workspace).sessionId).map { (consumer, incoming) =>
        consumer -> incoming.map(e => selected(e.provider.workspace).sessionId).distinct }
      ordered <- {
        @scala.annotation.tailrec
        def loop(done: Vector[RepositorySyncDirectoryList.Member], remaining: Vector[RepositorySyncDirectoryList.Member]):
            Consequence[Vector[RepositorySyncDirectoryList.Member]] = {
          val ready = remaining.filter(m => dependencies.getOrElse(m.sessionId, Vector.empty).forall(id => done.exists(_.sessionId == id)))
          if (remaining.isEmpty) Consequence.success(done)
          else if (ready.isEmpty) invalid("selected workspace dependencies contain a cycle")
          else loop(done ++ ready, remaining.filterNot(ready.contains))
        }
        loop(Vector.empty, members)
      }
    } yield ordered -> dependencies
  }

  private def oneC[A](values: Vector[A], message: String): Consequence[A] =
    if (values.size == 1) Consequence.success(values.head) else invalid(message)
  private def invalid[A](message: String): Consequence[A] =
    Consequence.configurationInvalid("Managed dependency RepositorySync " + message)
}
