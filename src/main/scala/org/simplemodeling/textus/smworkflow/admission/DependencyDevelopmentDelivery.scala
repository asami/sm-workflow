package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.syntax.*
import org.goldenport.cncf.processexecution.{GitBranchName, GitObjectId}
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceRelativePath}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import java.nio.file.Path
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseDependencyScope as D
import GoalPhaseNativeWork as W

/** Configured ownership, separate from transport and from execution authority.
  * The existing bounded Workflow owns execution, commit and local publication.
  * @since   Nov. 12, 2026
  *  version Nov. 27, 2026
  * @version Dec.  2, 2026
  */
private[smworkflow] object DependencyDevelopmentDelivery {
  val fixed = "Fixed"
  val assignedChat = "AssignedChat"
  val subtree = "DevelopmentSubtree"
  val routeChoices = Vector(subtree, assignedChat)
  final case class TemporarySelection(sourceWorkspace: String, destinationWorkspace: String,
    relativePath: String, branch: String, retireAfterSync: Boolean)
  object TemporarySelection {
    given Encoder[TemporarySelection] = deriveEncoder
    given Decoder[TemporarySelection] = deriveDecoder
  }
  /** The original creation identity and selected remote tip survive later provider edits. */
  final case class TemporaryOwner(session: String, phase: String, edge: String, provider: String,
    repository: String, workspace: String, root: String, remote: String, remoteBranch: String,
    endpoint: String, initialHead: String, selection: TemporarySelection)
  object TemporaryOwner {
    given Encoder[TemporaryOwner] = deriveEncoder
    given Decoder[TemporaryOwner] = deriveDecoder
  }
  final case class AcceptedTemporarySource(owner: TemporaryOwner, head: String, tree: String)
  object AcceptedTemporarySource {
    given Encoder[AcceptedTemporarySource] = deriveEncoder
    given Decoder[AcceptedTemporarySource] = deriveDecoder
  }
  final case class Binding(edge: String, mode: String, chat: Option[String] = None,
    temporary: Option[TemporarySelection] = None)
  object Binding {
    given Encoder[Binding] = deriveEncoder[Binding].mapJson(_.mapObject(_.filter {
      case ("temporary", value) => !value.isNull
      case _ => true
    }))
    given Decoder[Binding] = deriveDecoder
  }

  final case class Route(edge: ManagedDevelopment.Edge, scope: String, mode: String, destinationIdentity: String,
    sourceRoot: String, sourceBranch: String, artifactWorkspace: String, artifactRoot: String,
    artifactRepository: String, artifactStaging: String, machinePrograms: Option[ManagedDevelopmentRuntime.MachinePrograms] = None,
    temporary: Option[TemporarySelection] = None, temporaryOwner: Option[TemporaryOwner] = None) {
    def binding: Binding = Binding(edge.identity, mode, Option.when(mode == assignedChat)(destinationIdentity), temporary)
  }
  object Route {
    given Encoder[Route] = deriveEncoder[Route].mapJson(_.mapObject(_.filter {
      case ("machinePrograms" | "temporary" | "temporaryOwner", value) => !value.isNull
      case _ => true
    }))
    given Decoder[Route] = deriveDecoder
  }
  final case class Alternative(choice: String, label: String, available: Boolean,
    reason: Option[String], route: Option[Route])
  object Alternative {
    given Encoder[Alternative] = deriveEncoder[Alternative].mapJson(_.dropNullValues)
    given Decoder[Alternative] = deriveDecoder
  }
  final case class Offer(alternatives: Vector[Alternative], defaultChoice: Option[String]) {
    def choices: Vector[String] = alternatives.collect { case value if value.available => value.choice }
    def route(choice: String): Option[Route] = alternatives.find(_.choice == choice).flatMap(_.route)
  }
  object Offer {
    given Encoder[Offer] = deriveEncoder[Offer].mapJson(_.dropNullValues)
    given Decoder[Offer] = deriveDecoder
  }

  def humanScopeApproval(choice: String): Boolean =
    choice == "ApproveDependencyScope" || routeChoices.contains(choice)

  def inventoryApproval(choice: String): Boolean =
    humanScopeApproval(choice) || choice == GoalPhasePolicyDependencyContinuation.choice

  def plannedWorktreeApproval(work: W.Request, context: W.DecisionContext): Boolean =
    context.choice == GoalPhasePolicyDependencyContinuation.choice &&
      context.deliveryRoute.exists(route => route.mode == subtree &&
        work.selectedPlan.dependencyWorktreeEdge.contains(route.edge.identity))

  def plannedRequestIdentity(approvalIdentity: String): String =
    approvalIdentity.replace(':', '-')

  def routeValid(route: Route, choice: String, proposal: D.Proposal): Boolean =
    _route_valid(route, if (choice == GoalPhasePolicyDependencyContinuation.choice) subtree else choice) &&
      route.edge.consumer == proposal.requester && route.edge.provider == proposal.dependency

  private def _route_valid(route: Route, choice: String): Boolean =
    route != null && route.edge != null && routeChoices.contains(choice) && route.mode == choice &&
      route.artifactWorkspace == route.edge.localRepository &&
      ManagedDevelopment.validateC(ManagedDevelopment.Definition(route.scope, route.artifactWorkspace,
        route.artifactRepository, route.artifactStaging, Vector(route.edge))).isSuccess &&
      Vector(route.destinationIdentity, route.sourceRoot, route.sourceBranch, route.artifactRoot).forall(_exact) &&
      Path.of(route.sourceRoot).isAbsolute && Path.of(route.artifactRoot).isAbsolute &&
      (if (route.edge.localJar) route.machinePrograms == None
       else ManagedDevelopment.machineJarValid(route.edge) &&
         route.artifactRoot == Path.of(route.edge.machineLocalJar.get.consumerJar).getParent.toString &&
         Option(route.machinePrograms).flatten.exists(p => p != null && _exact(p.publication) && _exact(p.consumer) &&
           _exact(p.jarWorkspace) && p.discovery != null && p.discovery.componentIdentity == route.edge.consumer.identity &&
           p.discovery.validateC.isSuccess)) &&
      (choice != subtree || route.destinationIdentity == subtreeDestination(route.edge)) &&
      route.temporary != null && route.temporaryOwner != null && route.temporary.forall(t =>
        choice == subtree && temporarySelectionValid(t) && t.branch == route.sourceBranch) &&
      route.temporaryOwner.forall(owner => temporaryOwnerValid(owner) && route.temporary.contains(owner.selection) &&
        owner.edge == route.edge.identity && owner.provider == route.edge.provider.identity &&
        owner.repository == route.edge.provider.repository && owner.workspace == route.edge.provider.workspace && owner.root == route.sourceRoot)

  def offerValid(offer: Offer, work: W.Request, result: W.Result): Boolean =
    offer != null && offer.alternatives.map(_.choice) == routeChoices &&
      _fresh_proposal(work, result).exists(proposal => offer.alternatives.forall(option =>
        option.label == _label(option.choice) && option.available == option.route.nonEmpty &&
          (if (option.available) option.reason.isEmpty else option.reason.exists(_exact)) &&
          option.route.forall(routeValid(_, option.choice, proposal)))) &&
      offer.defaultChoice == Option.when(offer.choices.contains(subtree))(subtree)

  def requiresDirection(work: W.Request, result: W.Result,
    @scala.annotation.unused configured: Option[ManagedDevelopmentRuntime.Policy]): Boolean =
    _fresh_proposal(work, result).nonEmpty

  def offer(work: W.Request, result: W.Result, configured: Option[ManagedDevelopmentRuntime.Policy],
    core: ActionCall.Core, publication: Option[LocalPublicationRuntime.Policy] = None): Option[Offer] =
    _fresh_proposal(work, result).map(p => _offer(p.dependency, p.requester, configured, core, publication))

  def startRoute(repository: String, configured: Option[ManagedDevelopmentRuntime.Policy],
    core: ActionCall.Core): Option[Route] = for {
    policy <- configured
    identity <- policy.dependencyWorkEdge
    edge <- policy.definition.edges.find(e =>
      e.identity == identity && e.consumer.repository == repository && e.localJar)
    if binding(policy).forall(_.mode == subtree)
    route <- _offer(edge.provider, edge.consumer, configured, core, None).route(subtree)
  } yield route

  def startRouteC(plan: GoalPhaseOrderedProgression.Plan, configured: Option[ManagedDevelopmentRuntime.Policy],
    session: String, core: ActionCall.Core): Consequence[Option[Route]] = {
    val temporary = configured.flatMap(binding).flatMap(_.temporary)
    val selected = startRoute(plan.repository, configured, core)
    if (temporary.isEmpty) Consequence.success(selected)
    else for {
      route <- selected.map(Consequence.success).getOrElse(_invalid("explicit temporary Start selection has no valid workspace mapping"))
      _ <- if (plan.dependencyWorktreeEdge.contains(route.edge.identity) && _exact(session)) Consequence.unit
        else _invalid("temporary dependency preparation requires its explicit selected Plan edge and Session")
    } yield Some(route)
  }

  def startRouteValid(route: Route, repository: String): Boolean =
    _route_valid(route, subtree) && route.edge.localJar && route.edge.consumer.repository == repository

  def plannedWorktree(edge: String, proposal: D.Proposal, configured: Option[ManagedDevelopmentRuntime.Policy],
    core: ActionCall.Core, publication: Option[LocalPublicationRuntime.Policy]): Option[Route] =
    configured.filter(_.dependencyWorkEdge.contains(edge)).flatMap { policy =>
      _offer(proposal.dependency, proposal.requester, Some(policy), core, publication).route(subtree)
    }

  def readmittedC(saved: Route, proposal: D.Proposal, policy: ManagedDevelopmentRuntime.Policy,
    core: ActionCall.Core, publication: Option[LocalPublicationRuntime.Policy] = None): Consequence[Unit] = {
    val current = _offer(proposal.dependency, proposal.requester, Some(policy), core, publication)
    if (current.route(saved.mode).contains(saved.copy(temporaryOwner = None))) Consequence.unit
    else _invalid(current.alternatives.find(_.choice == saved.mode).flatMap(_.reason)
      .getOrElse("selected dependency route crosses its registered source, scope, artifact owner or destination"))
  }

  private def _fresh_proposal(work: W.Request, result: W.Result): Option[D.Proposal] =
    result.dependencyProposal.filter(proposal =>
      Set("ImplementStep", "RepairStep")(work.kind) && result.outcome == "decision-needed" &&
        proposal.scopeUpdate.isEmpty && proposal.requester.repository == work.selectedPlan.repository &&
        proposal.authorizationBoundary.exists(boundary =>
          Set("edit-source", "publish-local").subsetOf(boundary.permittedOperations.toSet)) &&
        !work.decisionContext.exists(context =>
          (humanScopeApproval(context.choice) || context.choice == GoalPhasePolicyDependencyContinuation.choice) &&
            context.inventoryContinuation.map(_.proposal).orElse(context.requestingResult.dependencyProposal).contains(proposal)))

  private def _label(choice: String): String =
    if (choice == subtree) "Local worktree" else "Assigned development chat"

  private[admission] def subtreeDestination(edge: ManagedDevelopment.Edge): String = "managed-worktree:" + edge.provider.workspace

  private def _offer(provider: D.Component, consumer: D.Component,
    configured: Option[ManagedDevelopmentRuntime.Policy], core: ActionCall.Core,
    publication: Option[LocalPublicationRuntime.Policy]): Offer = {
    val edges = configured.toVector.flatMap(_.definition.edges.filter(e => e.provider == provider && e.consumer == consumer))
    val active = edges match {
      case Vector(edge) if configured.exists(_.dependencyWorkEdge.contains(edge.identity)) => Some(edge)
      case _ => None
    }
    val chat = active.flatMap(_ => configured.flatMap(binding)).filter(_.mode == assignedChat).flatMap(_.chat)
    val common = for {
      policy <- configured.map(Consequence.success)
        .getOrElse(_invalid("no managed repository is registered for the proposed provider and consumer"))
      _ <- validateC(policy.definition, policy.delivery)
      edge <- (active, edges.isEmpty) match {
        case (Some(value), _) => Consequence.success(value)
        case (_, true) => _invalid("no managed repository is registered for the proposed provider and consumer")
        case _ => _invalid("no unique active managed repository edge matches the proposed provider and consumer")
      }
      current = binding(policy)
      _ <- if (current.exists(_.mode == fixed)) _invalid("Fixed dependency does not allow development delivery")
        else Consequence.unit
      _ <- if (edge.localJar || ManagedDevelopment.machineJarValid(edge)) Consequence.unit
        else _invalid("provider has no supported local JAR publication route")
      plan <- ManagedDevelopmentRuntime.executionPlanC(core)
      member <- ManagedDevelopmentBoundedWork.selectC(Some(policy), edge.provider.repository, plan, None)
        .recoverWith(failure => _invalid("provider Git workspace: " + failure.displayMessage))
        .flatMap(_.map(Consequence.success).getOrElse(_invalid("provider has no registered managed repository/worktree")))
      _ <- binding(policy).flatMap(_.temporary).fold(Consequence.unit)(selection =>
        temporaryMappingC(edge, member, selection, plan).map(_ => ()))
      artifact <- edge.machineLocalJar match {
        case None => _scoped_root_c(core, plan, policy.definition, edge, member.root)
          .map(_ -> Option.empty[ManagedDevelopmentRuntime.MachinePrograms])
        case Some(jar) => for {
          _ <- ManagedDevelopmentRuntime.machineTargetC(edge, publication)
          programs <- ManagedDevelopmentRuntime.machineProgramsC(edge, plan)
        } yield Path.of(jar.consumerJar).getParent.toString -> Some(programs)
      }
    } yield (policy.definition, edge, member, artifact)
    val alternatives = routeChoices.map { choice =>
      val selected = common.flatMap { case (definition, edge, member, (owner, programs)) =>
        val destination = if (choice == subtree) Some(subtreeDestination(edge))
          else chat
        destination.map(identity => Consequence.success(Route(edge, definition.scope, choice, identity,
          member.root, member.localBranch, definition.ownerWorkspace, owner, definition.repository, definition.staging, programs,
          Option.when(choice == subtree)(configured.flatMap(binding).flatMap(_.temporary)).flatten)))
          .getOrElse(_invalid("no assigned development chat is registered for this edge"))
      }
      selected.map(route => Alternative(choice, _label(choice), true, None, Some(route))).fold(failure => {
        val message = "no assigned development chat is registered for this edge"
        val reason = if (choice == assignedChat && chat.isEmpty && !failure.displayMessage.contains(message))
          failure.displayMessage + ". " + message
          else failure.displayMessage
        Alternative(choice, _label(choice), false, Some(reason), None)
      }, identity)
    }
    Offer(alternatives, Option.when(alternatives.head.available)(subtree))
  }

  private def _scoped_root_c(core: ActionCall.Core, plan: io.circe.Json, definition: ManagedDevelopment.Definition,
    edge: ManagedDevelopment.Edge, sourceroot: String): Consequence[String] = for {
    owner <- ManagedDevelopmentRuntime.workspaceRootC(core, definition.ownerWorkspace)
    _ <- if (!Path.of(owner).normalize.startsWith(Path.of(sourceroot)) &&
        !Path.of(sourceroot).startsWith(Path.of(owner).normalize)) Consequence.unit
      else _invalid("scope-private artifact workspace crosses the provider source root")
    programs <- plan.hcursor.get[Vector[io.circe.Json]]("sbtPrograms").fold(_ => _invalid("scoped publication is unregistered"), Consequence.success)
    selected = programs.filter(program => program.hcursor.get[String]("target").contains(edge.provider.workspace) &&
      program.hcursor.get[String]("operation").contains("scoped-publish"))
    _ <- if (selected.size == 1) Consequence.unit
      else _invalid("provider does not declare one scoped-publish program")
    capability <- selected.head.hcursor.get[String]("capability").fold(
      _ => _invalid("scoped publication has no capability"), Consequence.success)
    _ <- if (plan.hcursor.get[Vector[io.circe.Json]]("grants").toOption.toVector.flatten.exists(grant =>
        grant.hcursor.get[String]("componentId").contains(SmWorkflowComponent.componentId.name) &&
        grant.hcursor.get[Vector[String]]("capabilities").toOption.exists(_.contains(capability))))
      Consequence.unit else _invalid("provider scoped-publish capability has no Component grant")
    _ <- if (plan.hcursor.get[Vector[io.circe.Json]]("workspaceGrants").toOption.toVector.flatten.exists(grant =>
        grant.hcursor.get[String]("componentId").contains(SmWorkflowComponent.componentId.name) &&
          grant.hcursor.get[String]("workspaceId").contains(definition.ownerWorkspace) &&
          grant.hcursor.get[String]("access").contains("manage"))) Consequence.unit
      else _invalid("scope-private artifact workspace has no managed grant")
  } yield owner
  def temporarySelectionValid(selection: TemporarySelection): Boolean =
    selection != null && selection.retireAfterSync &&
      WorkspaceId.parseC(selection.sourceWorkspace).isSuccess && WorkspaceId.parseC(selection.destinationWorkspace).isSuccess &&
      selection.sourceWorkspace != selection.destinationWorkspace && WorkspaceRelativePath.parseC(selection.relativePath).isSuccess &&
      !selection.relativePath.split('/').contains(".git") && GitBranchName.parseC(selection.branch).isSuccess

  def temporaryOwnerValid(owner: TemporaryOwner): Boolean = owner != null &&
    Vector(owner.session, owner.phase, owner.edge, owner.provider, owner.repository, owner.workspace,
      owner.root, owner.remote, owner.endpoint).forall(_exact) && owner.remoteBranch == "main" &&
    Path.of(owner.root).isAbsolute && temporarySelectionValid(owner.selection) && GitObjectId.parseC(owner.initialHead).isSuccess

  /** Resolve physical placement through the existing workspace graph. No checkout
    * directory name is chosen by RepositorySync or inferred from a repository. */
  def temporaryMappingC(edge: ManagedDevelopment.Edge, member: RepositorySyncDirectoryList.Member,
    selection: TemporarySelection, plan: Json): Consequence[RepositorySyncDirectoryList.Member] = for {
    _ <- if (temporarySelectionValid(selection)) Consequence.unit else _invalid("temporary selection is invalid")
    workspaces <- plan.hcursor.get[Vector[Json]]("workspaces").fold(e => _invalid(e.message), Consequence.success)
    source <- workspaces.filter(_.hcursor.get[String]("identity").contains(selection.sourceWorkspace)) match {
      case Vector(value) => value.hcursor.get[String]("root").fold(e => _invalid(e.message), Consequence.success)
      case _ => _invalid("temporary source workspace is missing or ambiguous")
    }
    parent <- workspaces.filter(_.hcursor.get[String]("identity").contains(selection.destinationWorkspace)) match {
      case Vector(value) => value.hcursor.get[String]("root").fold(e => _invalid(e.message), Consequence.success)
      case _ => _invalid("temporary destination parent workspace is missing or ambiguous")
    }
    consumer <- workspaces.filter(_.hcursor.get[String]("identity").contains(edge.consumer.workspace)) match {
      case Vector(value) => value.hcursor.get[String]("root").fold(e => _invalid(e.message), Consequence.success)
      case _ => _invalid("temporary consumer workspace is missing or ambiguous")
    }
    origins <- RepositorySyncDirectoryList.resolveC(Vector(source), plan, "temporary-source", Set(selection.sourceWorkspace))
    origin <- origins match {
      case Vector(value) if value.workspace == selection.sourceWorkspace => Consequence.success(value)
      case _ => _invalid("temporary source repository is not uniquely bound")
    }
    registrations <- plan.hcursor.get[Vector[Json]]("sessionCandidateWorkspaces").fold(e => _invalid(e.message), Consequence.success)
    registration = registrations.filter(_.hcursor.get[String]("alias").contains(edge.provider.workspace))
    _ <- registration match {
      case Vector(value) if value.hcursor.get[String]("componentId").contains(SmWorkflowComponent.componentId.name) &&
        value.hcursor.get[String]("managedSource").contains(selection.sourceWorkspace) &&
        value.hcursor.get[String]("parent").contains(selection.destinationWorkspace) => Consequence.unit
      case _ => _invalid("temporary provider alias has no unique matching managed workspace registration")
    }
    expected = Path.of(parent).resolve(selection.relativePath).normalize
    _ <- if (Path.of(parent).isAbsolute && expected.startsWith(Path.of(parent)) &&
      expected != Path.of(parent) && expected != Path.of(consumer).normalize && expected.toString == member.root && member.workspace == edge.provider.workspace &&
      member.repositoryIdentity == edge.provider.repository && member.localBranch == selection.branch &&
      origin.root != member.root && origin.localBranch != member.localBranch &&
      origin.remote == member.remote && origin.remoteBranch == "main" && member.remoteBranch == "main" &&
      origin.endpoint == member.endpoint && _github_endpoint(origin.endpoint)) Consequence.unit
      else _invalid("temporary worktree mapping crosses its source, parent, provider, branch or GitHub main destination")
  } yield origin

  private def _github_endpoint(endpoint: String): Boolean =
    endpoint.startsWith("https://github.com/") || endpoint.startsWith("ssh://git@github.com/") || endpoint.startsWith("git@github.com:")

  enum TemporaryStatus { case Succeeded, Rejected, Unknown }
  object TemporaryStatus {
    given Encoder[TemporaryStatus] = Encoder.encodeString.contramap {
      case TemporaryStatus.Succeeded => "succeeded"
      case TemporaryStatus.Rejected => "rejected"
      case TemporaryStatus.Unknown => "unknown"
    }
    given Decoder[TemporaryStatus] = Decoder.decodeString.emap {
      case "succeeded" => Right(TemporaryStatus.Succeeded)
      case "rejected" => Right(TemporaryStatus.Rejected)
      case "unknown" => Right(TemporaryStatus.Unknown)
      case _ => Left("Unsupported temporary worktree outcome")
    }
  }
  final case class TemporaryAttempt(status: TemporaryStatus, evidence: Json)
  object TemporaryAttempt {
    given Encoder[TemporaryAttempt] = deriveEncoder
    given Decoder[TemporaryAttempt] = deriveDecoder
  }

  /** Only an attributable identified-create receipt may authorize a future
    * retirement. Legacy receipts and observations do not invent an identity. */
  private[smworkflow] def identifiedCreationToken(owner: TemporaryOwner, attempt: TemporaryAttempt): Option[String] = {
    if (!temporaryOwnerValid(owner) || attempt == null || attempt.status != TemporaryStatus.Succeeded) None
    else {
      val cursor = attempt.evidence.hcursor.downField("instance")
      val execution = attempt.evidence.hcursor.downField("execution")
      val selection = owner.selection
      for {
        _ <- execution.get[String]("operation").toOption.filter(_ == "CreateManagedWorktree")
        _ <- execution.get[String]("workspace").toOption.filter(_ == selection.sourceWorkspace)
        _ <- execution.get[String]("outcome").toOption.filter(_ == "Succeeded")
        _ <- cursor.get[String]("source").toOption.filter(_ == selection.sourceWorkspace)
        _ <- cursor.get[String]("destination").toOption.filter(_ == selection.destinationWorkspace)
        _ <- cursor.get[String]("relativePath").toOption.filter(_ == selection.relativePath)
        _ <- cursor.get[String]("branch").toOption.filter(_ == selection.branch)
        token <- cursor.get[String]("token").toOption.filter(t => t.nonEmpty && t == t.trim)
      } yield token
    }
  }
  trait TemporaryPort {
    def remote: String
    def endpoint: String
    def loadC(key: String): Consequence[Option[Json]]
    def createC(key: String, value: Json): Consequence[Unit]
    def admitC(owner: TemporaryOwner): Consequence[Unit]
    def remoteHeadC: Consequence[String]
    def fetchC: Consequence[TemporaryAttempt]
    def trackingHeadC: Consequence[String]
    def createWorktreeC(owner: TemporaryOwner): Consequence[TemporaryAttempt]
    def observeWorktreeC(owner: TemporaryOwner): Consequence[TemporaryAttempt]
    def validateReadyC(owner: TemporaryOwner): Consequence[Unit]
  }

  /** An intent precedes each mutation. Reconnection observes interrupted effects
    * instead of repeating worktree creation or silently accepting an existing clone. */
  def prepareTemporaryC(route: Route, session: String, phase: String, port: TemporaryPort): Consequence[Route] = for {
    selection <- route.temporary.map(Consequence.success).getOrElse(_invalid("temporary route is absent"))
    _ <- if (_route_valid(route.copy(temporaryOwner = None), subtree) && _exact(session) && _exact(phase)) Consequence.unit
      else _invalid("temporary route or Phase identity is invalid")
    key = "temporary-worktree:" + session + ":" + route.edge.identity
    original <- port.loadC(key + ":owner")
    owner <- original match {
      case Some(raw) => raw.as[TemporaryOwner].fold(e => _invalid(e.message), Consequence.success)
      case None => for {
        tip <- port.remoteHeadC
        bound = TemporaryOwner(session, phase, route.edge.identity, route.edge.provider.identity,
          route.edge.provider.repository, route.edge.provider.workspace, route.sourceRoot,
          port.remote, "main", port.endpoint, tip, selection)
        _ <- if (temporaryOwnerValid(bound)) Consequence.unit else _invalid("temporary remote selection is invalid")
        _ <- port.admitC(bound)
        _ <- port.createC(key + ":owner", bound.asJson)
      } yield bound
    }
    _ <- if (temporaryOwnerValid(owner) && owner.session == session && owner.phase == phase &&
      owner.edge == route.edge.identity && owner.provider == route.edge.provider.identity &&
      owner.repository == route.edge.provider.repository && owner.workspace == route.edge.provider.workspace &&
      owner.root == route.sourceRoot && owner.selection == selection && owner.remote == port.remote &&
      owner.endpoint == port.endpoint && route.temporaryOwner.forall(_ == owner)) Consequence.unit
      else _invalid("temporary worktree belongs to a different Phase or binding")
    _ <- port.admitC(owner)
    ready <- port.loadC(key + ":ready")
    result <- ready match {
      case Some(raw) if raw == owner.asJson => for {
        receipt <- _temporary_attempt_c(port, key + ":create-result")
        result <- if (receipt.status == TemporaryStatus.Succeeded)
          port.validateReadyC(owner).map(_ => route.copy(temporaryOwner = Some(owner)))
        else _temporary_pending_c(route, port, key, "Ready binding lacks an attributable successful creation receipt")
      } yield result
      case Some(_) => _invalid("temporary worktree preparation changed its owner")
      case None => for {
        fetchintent <- port.loadC(key + ":fetch-intent")
        fetched <- fetchintent match {
          case None => for {
            _ <- port.createC(key + ":fetch-intent", owner.asJson)
            value <- port.fetchC.recoverWith(error => Consequence.success(TemporaryAttempt(TemporaryStatus.Unknown, error.show.asJson)))
            _ <- port.createC(key + ":fetch-result", value.asJson)
          } yield value
          case Some(raw) if raw == owner.asJson => _temporary_attempt_c(port, key + ":fetch-result")
          case _ => _invalid("temporary fetch intent differs")
        }
        tracking <- port.trackingHeadC.transform(value => Consequence.success(Right(value): Either[String, String]),
          error => Consequence.success(Left(error.show)))
        result <- if (!Set(TemporaryStatus.Succeeded, TemporaryStatus.Unknown)(fetched.status))
          _temporary_pending_c(route, port, key, "Fetch was not successful: " + fetched.evidence.noSpaces)
        else if (!tracking.contains(owner.initialHead))
          _temporary_pending_c(route, port, key, "Fetched main does not confirm the selected advertised tip: " + tracking.toString)
        else for {
          intent <- port.loadC(key + ":create-intent")
          attempt <- intent match {
            case None => for {
              _ <- port.createC(key + ":create-intent", owner.asJson)
              value <- port.createWorktreeC(owner).recoverWith(error => Consequence.success(TemporaryAttempt(TemporaryStatus.Unknown, error.show.asJson)))
              _ <- port.createC(key + ":create-result", value.asJson)
            } yield value
            case Some(raw) if raw == owner.asJson => _temporary_attempt_c(port, key + ":create-result")
            case _ => _invalid("temporary creation intent differs")
          }
          prior <- port.loadC(key + ":observation")
          observed <- prior match {
            case _ if attempt.status == TemporaryStatus.Unknown => for {
              diagnostic <- prior match {
                case Some(raw) => Consequence.success(raw)
                case None => port.observeWorktreeC(owner).recoverWith(error => Consequence.success(
                  TemporaryAttempt(TemporaryStatus.Unknown, error.show.asJson))).flatMap(value =>
                    _save_temporary_fact_c(port, key + ":observation", value.asJson).map(_ => value.asJson))
              }
            } yield TemporaryAttempt(TemporaryStatus.Unknown, Json.obj(
              "reason" -> "Creation has no attributable successful receipt; observation cannot establish ownership".asJson,
              "observation" -> diagnostic))
            case Some(raw) if attempt.status == TemporaryStatus.Succeeded =>
              raw.as[TemporaryAttempt].fold(e => _invalid(e.message), Consequence.success)
            case _ => Consequence.success(attempt)
          }
          prepared <- if (observed.status != TemporaryStatus.Succeeded)
            _temporary_pending_c(route, port, key, "Worktree creation remains " + observed.status.toString + ": " + observed.evidence.noSpaces)
          else for {
            _ <- _save_temporary_fact_c(port, key + ":observation", observed.asJson)
            identity <- port.validateReadyC(owner).transform(_ => Consequence.success(Option.empty[String]),
              error => Consequence.success(Some(error.show)))
            result <- identity match {
              case None => _save_temporary_fact_c(port, key + ":ready", owner.asJson)
                .map(_ => route.copy(temporaryOwner = Some(owner)))
              case Some(reason) => _temporary_pending_c(route, port, key, "Worktree identity is not confirmed: " + reason)
            }
          } yield result
        } yield prepared
      } yield result
    }
  } yield result

  private def _temporary_attempt_c(port: TemporaryPort, key: String): Consequence[TemporaryAttempt] =
    port.loadC(key).flatMap(_.map(_.as[TemporaryAttempt].fold(e => _invalid(e.message), Consequence.success))
      .getOrElse(Consequence.success(TemporaryAttempt(TemporaryStatus.Unknown, "Mutation has no retained receipt".asJson))))

  private def _save_temporary_fact_c(port: TemporaryPort, key: String, value: Json): Consequence[Unit] = port.loadC(key).flatMap {
    case None => port.createC(key, value)
    case Some(prior) if prior == value => Consequence.unit
    case _ => _invalid("temporary preparation fact crosses its original identity")
  }

  private def _temporary_pending_c(route: Route, port: TemporaryPort, key: String, reason: String): Consequence[Route] =
    port.loadC(key + ":stop").flatMap {
      case None => port.createC(key + ":stop", Json.obj("reason" -> reason.asJson))
      case Some(_) => Consequence.unit
    }.map(_ => route.copy(temporaryOwner = None))

  def prepareRouteC(route: Route, policy: ManagedDevelopmentRuntime.Policy, session: String,
    phase: String, core: ActionCall.Core): Consequence[Route] = route.temporary match {
    case None => Consequence.success(route)
    case Some(_) => ManagedDevelopmentRuntime.prepareTemporaryC(core, policy, route, session, phase)
  }

  def acceptedTemporarySources(routes: Vector[Route], session: String, phase: String,
    repository: String, root: String, branch: String, candidate: GoalPhaseOrderedProgression.Snapshot): Vector[AcceptedTemporarySource] =
    routes.flatMap(_.temporaryOwner).filter(owner => owner.session == session && owner.phase == phase &&
      owner.repository == repository && owner.root == root && owner.selection.branch == branch)
      .distinct.map(owner => AcceptedTemporarySource(owner, candidate.head, candidate.tree))

  def validateC(definition: ManagedDevelopment.Definition, bindings: Option[Vector[Binding]]): Consequence[Unit] =
    if (bindings != null && bindings.forall(rows => rows != null && rows.forall(_ != null) && rows.map(_.edge).distinct == rows.map(_.edge) &&
      rows.forall(row => row != null && definition.edges.exists(_.identity == row.edge) &&
        Set(fixed, assignedChat, subtree)(row.mode) && row.chat != null &&
        (if (row.mode == assignedChat) row.chat.exists(_exact) else row.chat.isEmpty) &&
        row.temporary != null && row.temporary.forall(t => row.mode == subtree && temporarySelectionValid(t))))) Consequence.unit
    else _invalid("invalid dependency mode, declared edge or assigned chat")

  /** Historical graph declarations retain their existing subtree route. Explicit
    * Fixed is never converted to a managed/repair mode by Phase permission.
    */
  def binding(policy: ManagedDevelopmentRuntime.Policy): Option[Binding] =
    policy.dependencyWorkEdge.flatMap(edge => policy.delivery.toVector.flatten.find(_.edge == edge))

  def admitC(policy: ManagedDevelopmentRuntime.Policy, input: StandaloneFixExecution.Input): Consequence[Unit] = for {
    _ <- validateC(policy.definition, policy.delivery)
    _ <- binding(policy).fold(Consequence.unit) { selected =>
      val contract = input.delegation
      if (selected.mode == fixed && contract.exists(_.role == "destination"))
        _invalid("dependency-change-required: Fixed dependency cannot execute; retain the consumer Session and await user direction")
      else if (selected.mode == assignedChat && !contract.exists(c => selected.chat.contains(c.destinationIdentity)))
        _invalid("destination differs from the configured development chat")
      else Consequence.unit
    }
  } yield ()

  def fixedState(policy: Option[ManagedDevelopmentRuntime.Policy], state: StandaloneFixExecution.State): StandaloneFixExecution.State =
    if (policy.flatMap(binding).exists(_.mode == fixed) && DelegateTask.requester(state.input))
      state.copy(stage = "DependencyChangeRequired", message =
        "dependency-change-required: " + state.input.delegation.get.componentIdentity +
          " is Fixed; " + state.input.objective + ". Affected consumer work waits for user direction; no dispatch or dependency effects are admitted")
    else state

  def queued(policy: Option[ManagedDevelopmentRuntime.Policy], input: StandaloneFixExecution.Input): Boolean =
    !DelegateTask.requester(input) && input.delegation.nonEmpty && policy.flatMap(binding).exists(_.mode == assignedChat)

  private def _exact(value: String): Boolean = value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("Dependency delivery: " + reason)
}
