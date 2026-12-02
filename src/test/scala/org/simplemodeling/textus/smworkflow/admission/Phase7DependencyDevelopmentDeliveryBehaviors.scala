package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import StandaloneFixExecution as S
import S.given
import AssignedDevelopmentChatQueue as Q
import DependencyDevelopmentDelivery as D
import GoalPhaseOrderedProgression as O
import GoalPhaseDevelopmentPermissions as P
import SplitPhaseExplicitPartitionFixture.take

/** Executable business specifications; fixture observations are not delivery
  * acceptance, native Human consent or an external-chat dispatch receipt.
  * @since   Nov. 12, 2026
  *  version Nov. 18, 2026
  * @version Dec.  2, 2026
  */
private[admission] trait Phase7DependencyDevelopmentDeliveryBehaviors {
  self: AnyWordSpec with Matchers with GivenWhenThen =>
  private val input = take(DelegateTask.inputC(DelegateTaskRequesterRoutingFixture.input("first")))
  private def destination(name: String) = input.copy(requestIdentity = name,
    delegation = input.delegation.map(_.copy(role = "destination", destinationIdentity = "development-chat")))
  private val edge = ManagedDevelopment.Edge("dependency", GoalPhaseDependencyScope.Component("org.example.Provider", "provider", "provider-code"),
    GoalPhaseDependencyScope.Component("org.example.Consumer", "consumer", "consumer-code"), "artifact-owner", true, None,
    ManagedDevelopment.Coordinate("org.example", "provider_3", "1-SNAPSHOT"))
  private val definition = ManagedDevelopment.Definition("delivery", "artifact-owner", "artifacts/ivy", "staging", Vector(edge))
  private def policy(mode: String, chat: Option[String] = None) = ManagedDevelopmentRuntime.Policy("workflow", "smworkflow.delivery",
    definition, dependencyWorkEdge = Some(edge.identity), delivery = Some(Vector(D.Binding(edge.identity, mode, chat))))
  private val plan = NativeHumanEvidenceFixture.plan
  private def proposal(selected: O.Plan, operations: Vector[String] = Vector("edit-source", "validate", "independent-review", "publish-local")) =
    GoalPhaseDependencyScope.Proposal("necessary-dependency", "1", "IMPLEMENTATION", edge.consumer, edge.provider,
      ContextReference("selected-usage", "1"), "Necessary provider change for the selected Phase purpose", Vector("src/Provider.scala"),
      Vector("Preserve existing API and satisfy selected consumer"), Vector(ContextReference("consumer-work", "1")), Vector.empty,
      Some(GoalPhaseDependencyScope.AuthorizationBoundary(GoalPhaseDependencyScope.authorizationSchema,
        ContextReference(selected.identity, selected.revision), operations, Vector.empty)))

  "Assigned development chat ownership" should {
    "keep transport distinct from FIFO admission and retain waiting work until explicit hold and recorded requeue" in {
      Given("two admitted requests for one configured owner and another independent owner")
      val first = destination("first")
      val second = destination("second")
      val empty = Q.State("development-chat", Vector.empty, Vector.empty, Vector.empty)
      val one = take(Q.enqueueC(empty, "session-first", first, "native-first", 3))
      val two = take(Q.enqueueC(one, "session-second", second, "native-second", 3))
      When("the first request claims its queue place and waits for a decision")
      val active = take(Q.transitionC(two, "session-first", "claim", "native-first", 4))
      Q.transitionC(active, "session-second", "claim", "native-second", 4).isSuccess shouldBe false
      take(Q.enqueueC(active, "session-first", first, "native-reconnect", 9)) shouldBe active
      Q.enqueueC(active, "session-first", first.copy(objective = "different"), "native-reconnect", 9).isSuccess shouldBe false
      Q.enqueueC(active, "other-session", first, "native-redelivery", 9).isSuccess shouldBe false
      val other = destination("other").copy(delegation = first.delegation.map(_.copy(destinationIdentity = "other-chat")))
      val independent = take(Q.enqueueC(Q.State("other-chat", Vector.empty, Vector.empty, Vector.empty), "other-session", other, "other-native", 3))
      take(Q.transitionC(independent, "other-session", "claim", "other-native", 4)).entries.head.status shouldBe "active"
      Then("only an explicit hold releases the first place and resume appends it behind the second")
      val held = take(Q.transitionC(active, "session-first", "hold", "original-control-grant", 5))
      val resumed = take(Q.transitionC(held, "session-first", "resume", "original-control-grant", 6))
      resumed.order shouldBe Vector("session-second", "session-first")
      val secondActive = take(Q.transitionC(resumed, "session-second", "claim", "native-second", 7))
      val delivered = take(Q.transitionC(secondActive, "session-second", "deliver", "accepted-publication", 8))
      take(Q.transitionC(delivered, "session-first", "claim", "native-first", 10)).entries.count(_.status == "active") shouldBe 1
      delivered.events.map(_.action) shouldBe Vector("enqueue", "enqueue", "claim", "hold", "resume", "claim", "deliver")
    }

    "retain each queue command independently of its reusable grant and ignore replay after later direction" in {
      Given("two queued requests and an original authorization grant usable by distinct control commands")
      val first = destination("first")
      val one = take(Q.enqueueC(Q.State("development-chat", Vector.empty, Vector.empty, Vector.empty), "one", first, "native", 3))
      val two = take(Q.enqueueC(one, "two", destination("second"), "native-second", 3))
      val active = take(Q.transitionC(two, "one", "claim", "native", 4))
      def command(event: String, identity: String) = DelegateTask.Observation(event, ContextReference("original-grant", "1"),
        Some("one"), None, None, "SPECIFICATION-OWNED explicit queue direction", Some(identity))
      val hold = command("queue-hold", "hold-1")
      val resume = command("queue-resume", "resume-1")
      When("hold H1 is followed by resume R1 and then H1 is redelivered")
      val held = take(Q.controlC(active, "one", hold, 5))
      val resumed = take(Q.controlC(held, "one", resume, 5))
      Then("both original outcomes remain retained and neither replay changes current order or history")
      resumed.order shouldBe Vector("two", "one")
      take(Q.controlC(resumed, "one", hold, 5)) shouldBe resumed
      take(Q.controlC(resumed, "one", resume, 5)) shouldBe resumed
      resumed.controls.get.map(c => c.identity -> c.status) shouldBe Vector("hold-1" -> "held", "resume-1" -> "queued")
      val newHold = take(Q.controlC(resumed, "one", hold.copy(commandIdentity = Some("hold-2")), 5))
      newHold.entries.head.status shouldBe "held"
      newHold.controls.get.size shouldBe 3
      take(Q.controlC(newHold, "one", resume, 5)) shouldBe newHold
      Q.controlC(resumed, "one", hold.copy(event = "queue-cancel"), 5).isSuccess shouldBe false
      Q.controlC(resumed, "one", hold.copy(sourceReference = ContextReference("changed-grant", "1")), 5).isSuccess shouldBe false
      Q.controlC(resumed, "two", hold.copy(destinationSessionId = Some("two")), 5).isSuccess shouldBe false
      Q.controlC(resumed, "one", hold.copy(commandIdentity = None), 5).isSuccess shouldBe false
      // Historical queues/observations remain readable without made-up commands.
      active.asJson.mapObject(_.remove("controls")).as[Q.State].toOption.get.controls shouldBe None
      hold.asJson.mapObject(_.remove("commandIdentity")).as[DelegateTask.Observation].toOption.get.commandIdentity shouldBe None
    }

    "place real provider Starts and bounded requests in the same FIFO without a bounded Phase surrogate" in {
      Given("a native provider Start captured under the assigned-chat policy")
      val start = GoalPhaseNativeRun.Payload("participant", "/fixture/provider", "main", plan, NativeHumanEvidenceFixture.snapshot,
        dependencyDelivery = Some(D.Binding(edge.identity, D.assignedChat, Some("development-chat"))))
      val empty = Q.State("development-chat", Vector.empty, Vector.empty, Vector.empty)
      val phaseFirst = take(Q.enqueuePhaseC(empty, "phase-one", "3", start))
      val mixed = take(Q.enqueueC(phaseFirst, "bounded", destination("bounded"), "native-bounded", 3))
      val active = take(Q.transitionC(mixed, "phase-one", "claim", "phase-one", 3))
      Q.transitionC(active, "bounded", "claim", "bounded", 4).isSuccess shouldBe false
      val twoPhases = take(Q.enqueuePhaseC(active, "phase-two", "3", start))
      Q.transitionC(twoPhases, "phase-two", "claim", "phase-two", 3).isSuccess shouldBe false
      When("the real provider's accepted publication releases its place")
      val delivered = take(Q.transitionC(twoPhases, "phase-one", "deliver", "actual-publication", 40))
      Then("the bounded predecessor goes next and the second Phase stays behind it")
      delivered.order shouldBe Vector("bounded", "phase-two")
      take(Q.transitionC(delivered, "bounded", "claim", "bounded", 4)).entries.count(_.status == "active") shouldBe 1
      take(Q.enqueuePhaseC(twoPhases, "phase-one", "3", start)) shouldBe twoPhases
      Q.enqueuePhaseC(twoPhases, "phase-one", "4", start).isSuccess shouldBe false
      Q.enqueuePhaseC(twoPhases, "phase-one", "3", start.copy(base = start.base.copy(head = "different"))).isSuccess shouldBe false
    }

    "retain cancellation and refuse prerequisites queued behind their own unfinished parent" in {
      val first = destination("first")
      val queued = take(Q.enqueueC(Q.State("development-chat", Vector.empty, Vector.empty, Vector.empty), "one", first, "native", 3))
      val active = take(Q.transitionC(queued, "one", "claim", "native", 4))
      val prerequisite = destination("prerequisite").copy(delegation = first.delegation.map(_.copy(prerequisiteFor = Some("first"))))
      Q.enqueueC(active, "prerequisite", prerequisite, "native-prerequisite", 3).isSuccess shouldBe false
      val cancelled = take(Q.transitionC(active, "one", "cancel", "original-cancel-grant", 5))
      cancelled.entries.head.status shouldBe "cancelled"
      cancelled.order shouldBe empty
      take(Q.enqueueC(cancelled, "one", first, "reconnect", 9)) shouldBe cancelled
      Q.transitionC(cancelled, "one", "resume", "grant", 10).isSuccess shouldBe false
    }

    "project Fixed as an affected-consumer wait while refusing execution and mismatched assigned owners" in {
      val requester = take(DelegateTask.startRequesterC(input, "participant"))
      val fixed = policy(D.fixed)
      val waiting = D.fixedState(Some(fixed), requester)
      waiting.stage shouldBe "DependencyChangeRequired"
      waiting.input shouldBe input
      waiting.automaticCount shouldBe requester.automaticCount
      waiting.receipts shouldBe requester.receipts
      waiting.delivery shouldBe requester.delivery
      D.admitC(fixed, destination("first")).isSuccess shouldBe false
      D.admitC(policy(D.assignedChat, Some("development-chat")), destination("first")).isSuccess shouldBe true
      D.admitC(policy(D.assignedChat, Some("foreign-chat")), destination("first")).isSuccess shouldBe false
      D.admitC(policy(D.subtree), destination("first")).isSuccess shouldBe true
      D.validateC(definition, Some(Vector(D.Binding(edge.identity, D.fixed, Some("chat"))))).isSuccess shouldBe false
    }
  }

  "Independent Phase development permissions" should {
    "default historical omissions to false and keep all four combinations independent for managed and external producers" in {
      val historical = plan.asJson.mapObject(_.remove("allowDependencyRepair").remove("allowSharedCliUpdate"))
      val decoded = historical.as[O.Plan].toOption.get
      decoded.allowDependencyRepair shouldBe None
      decoded.allowSharedCliUpdate shouldBe None
      for (repair <- Vector(false, true); cli <- Vector(false, true)) {
        val selected = plan.copy(allowDependencyRepair = Some(repair), allowSharedCliUpdate = Some(cli))
        val jar = proposal(selected)
        val install = proposal(selected, Vector("edit-source", "install-runtime"))
        def assess(p: GoalPhaseDependencyScope.Proposal, managed: Boolean) = take(P.assessC(selected, p,
          P.capture(selected, p, Option.when(managed)(policy(D.subtree))))).status
        assess(jar, managed = true) shouldBe "admitted"
        assess(jar, managed = false) shouldBe (if (repair) "admitted" else "human-dependency-repair")
        assess(install, managed = true) shouldBe (if (cli) "admitted" else "human-shared-cli-update")
        assess(install, managed = false) shouldBe (if (!cli) "human-shared-cli-update" else if (!repair) "human-dependency-repair" else "admitted")
        assess(proposal(selected, Vector("install-runtime")), managed = false) shouldBe
          (if (cli) "admitted" else "human-shared-cli-update")
        selected.asJson.as[O.Plan] shouldBe Right(selected)
        val public = NativeWorkflowOperationOutput.goalWork(NativeHumanEvidenceFixture.work.copy(selectedPlan = selected))
        public.selectedPlan.allowDependencyRepair shouldBe Some(repair)
        public.selectedPlan.allowSharedCliUpdate shouldBe Some(cli)
      }
      historical.mapObject(_.add("allowDependencyRepair", Json.Null)).as[O.Plan].isLeft shouldBe true
      historical.mapObject(_.add("allowSharedCliUpdate", Json.fromString("true"))).as[O.Plan].isLeft shouldBe true
    }

    "preserve explicit Fixed and purpose restrictions despite enabled policy and refuse remote effects" in {
      val selected = plan.copy(allowDependencyRepair = Some(true), allowSharedCliUpdate = Some(true))
      val jar = proposal(selected)
      take(P.assessC(selected, jar, P.capture(selected, jar, Some(policy(D.fixed))))).status shouldBe "dependency-change-required"
      val remote = proposal(selected, Vector("edit-source", "publish-remote", "push"))
      take(P.assessC(selected, remote, P.capture(selected, remote, None))).status shouldBe "decision-needed"
      val crossed = jar.copy(authorizationBoundary = jar.authorizationBoundary.map(_.copy(purpose = ContextReference("unrelated-purpose", "1"))))
      take(P.assessC(selected, crossed, P.capture(selected, crossed, None))).status shouldBe "decision-needed"
      val excluded = jar.copy(authorizationBoundary = jar.authorizationBoundary.map(_.copy(excludedPaths = jar.paths)))
      GoalPhaseDependencyScope.validateProposalC(excluded).isSuccess shouldBe false
      val managed = P.capture(selected, jar, Some(policy(D.subtree)))
      P.assessC(plan, proposal(plan), managed).isSuccess shouldBe false
    }
  }
  "Existing provider Phase delivery composition" should {
    "retain typed original Phase locators and independent sync selection without manufacturing a bounded result" in {
      val phase = ProviderPhaseDelivery.Locator("actual-provider-phase", "3", "phase-publication", "provider-selection")
      val sync = DevelopmentDeliverySynchronization.Selection("provider", "work/provider", "origin", "work/provider", "registered-provider", "FULL_STATE")
      val requested = input.copy(delegation = input.delegation.map(_.copy(providerPhase = Some(phase), synchronization = Some(sync),
        permittedOperations = input.delegation.get.permittedOperations :+ "repository-sync")))
      DelegateTask.valid(requested.delegation.get) shouldBe true
      requested.asJson.as[S.Input] shouldBe Right(requested)
      requested.asJson.hcursor.downField("delegation").downField("providerPhase").get[String]("sessionId") shouldBe Right(phase.sessionId)
      ProviderPhaseDelivery.valid(phase.copy(startRevision = "0")) shouldBe false
      val original = take(DelegateTask.startRequesterC(requested, "participant"))
      original.stage shouldBe "DispatchReady"
      original.receipts shouldBe empty
      original.commit shouldBe None
      original.delivery.flatMap(_.returned) shouldBe None
      val crossed = DelegateTask.Observation("dispatch-observed", ContextReference("actual-transport", "1"),
        Some("another-phase"), None, None, "SPECIFICATION-OWNED actual transport projection")
      DelegateTask.observeC(original, crossed).isSuccess shouldBe false
      val observed = take(DelegateTask.observeC(original, crossed.copy(destinationSessionId = Some(phase.sessionId))))
      observed.stage shouldBe "AwaitResult"
      observed.delivery.flatMap(_.phaseDelivery) shouldBe None
      val prior = GoalPhasePostCompletionSync.Synchronization("unknown", "SPECIFICATION-OWNED already reserved native child", Some("actual-child"), Some("advanceRepositorySync"))
      // Existing child wins before any storage, source, transport or execution
      // access. This is a specification value, not actual Phase acceptance.
      take(DevelopmentDeliverySynchronization.ensureC(null, null, null, null, Some(prior))) shouldBe prior
    }

    "keep post-publication synchronization an explicit original Phase choice across ordinary permission revisions" in {
      val selected = plan.copy(deliverySynchronization = Some("after-scoped-publication"))
      selected.asJson.as[O.Plan] shouldBe Right(selected)
      val state = take(O.startC(selected, NativeHumanEvidenceFixture.snapshot))
      val work = state.next.asInstanceOf[O.Semantic]
      val paused = take(state.acceptC(O.SemanticCompleted(work.key, "SPECIFICATION-OWNED semantic completion")))
      paused.plan.deliverySynchronization shouldBe Some("after-scoped-publication")
      val invalid = selected.asJson.mapObject(_.add("deliverySynchronization", Json.fromString("automatic-retry")))
      invalid.as[O.Plan].isLeft shouldBe true
      val legacy = plan.asJson
      legacy.hcursor.downField("deliverySynchronization").focus shouldBe None
    }
  }

  private val _temporary_selection = D.TemporarySelection("provider-main", "checkout-parent", "provider-p72", "work/phase-72", true)
  private val _temporary_route = D.Route(edge, definition.scope, D.subtree, D.subtreeDestination(edge),
    "/fixture/.codex-workflow/checkouts/provider-p72", _temporary_selection.branch, definition.ownerWorkspace,
    "/fixture/artifacts", definition.repository, definition.staging, temporary = Some(_temporary_selection))
  private val _temporary_tip = "a" * 40

  private class TemporaryFixture extends D.TemporaryPort {
    val remote = "origin"
    val endpoint = "https://github.com/example/provider.git"
    var records = Map.empty[String, Json]
    var events = Vector.empty[String]
    var tracking = _temporary_tip
    var creation = D.TemporaryStatus.Succeeded
    var observation = D.TemporaryStatus.Succeeded
    var readyvalid = true
    def loadC(key: String) = Consequence.success(records.get(key))
    def createC(key: String, value: Json): Consequence[Unit] =
      if (records.contains(key)) Consequence.stateConflict("SPECIFICATION-OWNED immutable record exists")
      else { records = records.updated(key, value); Consequence.unit }
    def admitC(owner: D.TemporaryOwner) = Consequence.unit
    def remoteHeadC = { events :+= "remote-tip"; Consequence.success(_temporary_tip) }
    def fetchC = { events :+= "fetch"; Consequence.success(D.TemporaryAttempt(D.TemporaryStatus.Succeeded, "SPECIFICATION-OWNED fetch receipt".asJson)) }
    def trackingHeadC = { events :+= "tracking-tip"; Consequence.success(tracking) }
    def createWorktreeC(owner: D.TemporaryOwner) = {
      records("temporary-worktree:phase-session:dependency:create-intent") shouldBe owner.asJson
      events :+= "create"
      Consequence.success(D.TemporaryAttempt(creation, "SPECIFICATION-OWNED create outcome".asJson))
    }
    def validateReadyC(owner: D.TemporaryOwner): Consequence[Unit] =
      if (readyvalid) Consequence.unit else Consequence.stateConflict("SPECIFICATION-OWNED replacement checkout")
    def observeWorktreeC(owner: D.TemporaryOwner) = {
      events :+= "observe"
      Consequence.success(D.TemporaryAttempt(observation, "SPECIFICATION-OWNED exact linked worktree observation".asJson))
    }
  }

  "Explicit temporary dependency worktree preparation" should {
    "recognize only the identified creation receipt for its original selection" in {
      val owner = D.TemporaryOwner("phase-session", "phase-72", edge.identity, edge.provider.identity,
        edge.provider.repository, edge.provider.workspace, _temporary_route.sourceRoot, "origin", "main",
        "https://github.com/example/provider.git", _temporary_tip, _temporary_selection)
      val instance = Json.obj("source" -> _temporary_selection.sourceWorkspace.asJson,
        "destination" -> _temporary_selection.destinationWorkspace.asJson,
        "relativePath" -> _temporary_selection.relativePath.asJson, "branch" -> _temporary_selection.branch.asJson,
        "token" -> "creation-token".asJson)
      val execution = Json.obj("operation" -> "CreateManagedWorktree".asJson,
        "workspace" -> _temporary_selection.sourceWorkspace.asJson, "outcome" -> "Succeeded".asJson)
      val receipt = D.TemporaryAttempt(D.TemporaryStatus.Succeeded, Json.obj("instance" -> instance, "execution" -> execution))
      D.identifiedCreationToken(owner, receipt) shouldBe Some("creation-token")
      D.identifiedCreationToken(owner.copy(selection = _temporary_selection.copy(branch = "other")), receipt) shouldBe None
      D.identifiedCreationToken(owner, receipt.copy(status = D.TemporaryStatus.Unknown)) shouldBe None
      D.identifiedCreationToken(owner, receipt.copy(evidence = "legacy observation".asJson)) shouldBe None
      D.identifiedCreationToken(owner, receipt.copy(evidence = Json.obj("instance" -> instance.mapObject(_.remove("token")), "execution" -> execution))) shouldBe None
    }

    "distinguish exact manual synchronization targets in the retirement locator" in {
      def key(root: String, branch: String, remote: String, ref: String, endpoint: String) =
        ManagedDevelopmentRuntime.retirementLocatorKey("provider", "provider-code", root, branch, remote, ref, endpoint)
      val original = key("/fixture/worktree", "work/phase-72", "origin", "main", "https://github.com/example/provider.git")
      key("/fixture/replacement", "work/phase-72", "origin", "main", "https://github.com/example/provider.git") should not be original
      key("/fixture/worktree", "another", "origin", "main", "https://github.com/example/provider.git") should not be original
      key("/fixture/worktree", "work/phase-72", "origin", "other", "https://github.com/example/provider.git") should not be original
      key("/fixture/worktree", "work/phase-72", "origin", "main", "https://github.com/example/other.git") should not be original
    }

    "keep permanent and assigned-chat delivery unchanged and require explicit retirement intent" in {
      Given("a historical binding without temporary selection")
      val historical = D.Binding(edge.identity, D.subtree)
      historical.asJson.hcursor.downField("temporary").focus shouldBe None
      historical.asJson.as[D.Binding] shouldBe Right(historical)
      When("the caller explicitly selects a temporary dependency binding")
      val selected = historical.copy(temporary = Some(_temporary_selection))
      Then("only the local route with a valid exact selection and retire-after-sync intent is eligible")
      D.validateC(definition, Some(Vector(selected))).isSuccess shouldBe true
      selected.asJson.as[D.Binding] shouldBe Right(selected)
      D.validateC(definition, Some(Vector(selected.copy(mode = D.fixed)))).isSuccess shouldBe false
      D.validateC(definition, Some(Vector(selected.copy(mode = D.assignedChat, chat = Some("owner"))))).isSuccess shouldBe false
      D.temporarySelectionValid(_temporary_selection.copy(retireAfterSync = false)) shouldBe false
      D.temporarySelectionValid(_temporary_selection.copy(relativePath = "../other")) shouldBe false
    }

    "resolve the checkout placement and GitHub main target through the existing workspace graph" in {
      Given("separate source, checkout-parent and provider workspace registrations")
      val member = RepositorySyncDirectoryList.Member("provider", edge.provider.workspace, _temporary_route.sourceRoot,
        _temporary_selection.branch, "origin", "main", "https://github.com/example/provider.git", "fixture")
      def _repository_(identity: String, workspace: String, branch: String, endpoint: String) = Json.obj(
        "identity" -> identity.asJson, "target" -> workspace.asJson, "localBranch" -> branch.asJson,
        "remote" -> "origin".asJson, "remoteBranch" -> "main".asJson, "endpoint" -> endpoint.asJson)
      val registration = Json.obj("alias" -> edge.provider.workspace.asJson,
        "componentId" -> SmWorkflowComponent.componentId.name.asJson,
        "managedSource" -> _temporary_selection.sourceWorkspace.asJson,
        "parent" -> _temporary_selection.destinationWorkspace.asJson)
      val graph = Json.obj("sessionCandidateWorkspaces" -> Vector(registration).asJson, "workspaces" -> Vector(
        Json.obj("identity" -> "provider-main".asJson, "root" -> "/fixture/provider".asJson),
        Json.obj("identity" -> "checkout-parent".asJson, "root" -> "/fixture/.codex-workflow/checkouts".asJson),
        Json.obj("identity" -> edge.consumer.workspace.asJson, "root" -> "/fixture/consumer".asJson),
        Json.obj("identity" -> edge.provider.workspace.asJson, "root" -> member.root.asJson)).asJson,
        "gitRepositories" -> Vector(_repository_("provider-origin", "provider-main", "main", member.endpoint),
          _repository_("provider", edge.provider.workspace, member.localBranch, member.endpoint)).asJson)
      When("the explicit relative path is resolved")
      val origin = take(D.temporaryMappingC(edge, member, _temporary_selection, graph))
      Then("creation starts from the canonical source workspace without selecting its local main as the destination")
      origin.workspace shouldBe "provider-main"
      origin.localBranch shouldBe "main"
      origin.remoteBranch shouldBe "main"
      def withRegistrations(rows: Vector[Json]) = graph.mapObject(_.add("sessionCandidateWorkspaces", rows.asJson))
      D.temporaryMappingC(edge, member, _temporary_selection, withRegistrations(Vector.empty)).isSuccess shouldBe false
      D.temporaryMappingC(edge, member, _temporary_selection, withRegistrations(Vector(registration, registration))).isSuccess shouldBe false
      Vector("componentId", "managedSource", "parent").foreach { key =>
        val wrong = registration.mapObject(_.add(key, "wrong".asJson))
        D.temporaryMappingC(edge, member, _temporary_selection, withRegistrations(Vector(wrong))).isSuccess shouldBe false
        D.temporaryMappingC(edge, member, _temporary_selection, withRegistrations(Vector(registration, wrong))).isSuccess shouldBe false
      }
      D.temporaryMappingC(edge, member.copy(root = "/fixture/unrelated"), _temporary_selection, graph).isSuccess shouldBe false
      D.temporaryMappingC(edge, member.copy(remoteBranch = "release"), _temporary_selection, graph).isSuccess shouldBe false
      D.temporaryMappingC(edge, member.copy(endpoint = "https://github.com/other/provider.git"), _temporary_selection, graph).isSuccess shouldBe false
      D.temporaryMappingC(edge, member.copy(localBranch = "main"), _temporary_selection, graph).isSuccess shouldBe false
      val aliased = graph.mapObject(_.add("workspaces", Json.fromValues(graph.hcursor.get[Vector[Json]]("workspaces").toOption.get.map { workspace =>
        if (workspace.hcursor.get[String]("identity").contains(edge.consumer.workspace))
          workspace.mapObject(_.add("root", member.root.asJson)) else workspace
      })))
      D.temporaryMappingC(edge, member, _temporary_selection, aliased).isSuccess shouldBe false
    }

    "persist the selected Phase, provider, exact worktree and advertised main before creation and reuse it on reconnect" in {
      Given("an explicitly temporary local route with a verified remote tip")
      val fixture = new TemporaryFixture
      When("the owning Phase prepares the dependency and later reconnects")
      val prepared = take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture))
      val firstevents = fixture.events
      val replayed = take(D.prepareTemporaryC(prepared, "phase-session", "7.2", fixture))
      Then("the same durable binding is returned without another fetch or create")
      replayed shouldBe prepared
      fixture.events shouldBe firstevents
      firstevents shouldBe Vector("remote-tip", "fetch", "tracking-tip", "create")
      val owner = prepared.temporaryOwner.get
      owner.session shouldBe "phase-session"
      owner.phase shouldBe "7.2"
      owner.provider shouldBe edge.provider.identity
      owner.repository shouldBe edge.provider.repository
      owner.root shouldBe _temporary_route.sourceRoot
      owner.remoteBranch shouldBe "main"
      owner.initialHead shouldBe _temporary_tip
      owner.selection.retireAfterSync shouldBe true
      D.prepareTemporaryC(prepared, "phase-session", "other-phase", fixture).isSuccess shouldBe false
      D.prepareTemporaryC(prepared.copy(sourceRoot = "/fixture/replacement"), "phase-session", "7.2", fixture).isSuccess shouldBe false
      fixture.events shouldBe firstevents
    }

    "retain an unknown creation without claiming ownership from an observation" in {
      Given("creation may have completed but its attributable outcome is unknown")
      val fixture = new TemporaryFixture
      fixture.creation = D.TemporaryStatus.Unknown
      fixture.observation = D.TemporaryStatus.Unknown
      take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture)).temporaryOwner shouldBe None
      val original = fixture.records("temporary-worktree:phase-session:dependency:create-result")
      When("the same exact linked worktree becomes observable after reconnect")
      fixture.observation = D.TemporaryStatus.Succeeded
      val recovered = take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture))
      Then("the unknown receipt and observation remain and no create or observation establishes ownership")
      recovered.temporaryOwner shouldBe None
      fixture.records("temporary-worktree:phase-session:dependency:create-result") shouldBe original
      original.hcursor.get[String]("status") shouldBe Right("unknown")
      fixture.events.count(_ == "create") shouldBe 1
      fixture.events.count(_ == "fetch") shouldBe 1
      fixture.events.count(_ == "observe") shouldBe 1
    }

    "retain an interrupted creation intent and reject a failed or mismatched selection without claiming success" in {
      Given("a complete creation rejection, or a fetched main different from the selected remote tip")
      val rejected = new TemporaryFixture
      rejected.creation = D.TemporaryStatus.Rejected
      take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", rejected)).temporaryOwner shouldBe None
      take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", rejected)).temporaryOwner shouldBe None
      rejected.events.count(_ == "create") shouldBe 1
      rejected.events.contains("observe") shouldBe false
      val mismatch = new TemporaryFixture
      mismatch.tracking = "b" * 40
      When("the preparation is attempted")
      take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", mismatch)).temporaryOwner shouldBe None
      Then("no ready binding or unverified creation is admitted")
      mismatch.events.contains("create") shouldBe false
      rejected.records.contains("temporary-worktree:phase-session:dependency:ready") shouldBe false
      mismatch.records.contains("temporary-worktree:phase-session:dependency:ready") shouldBe false
    }

    "reuse a durable observation after interruption before ready and reject a replacement checkout" in {
      Given("the original creation and exact observation are retained before readiness is published")
      val fixture = new TemporaryFixture
      val prepared = take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture))
      val observationkey = "temporary-worktree:phase-session:dependency:observation"
      val original = fixture.records(observationkey)
      fixture.records -= "temporary-worktree:phase-session:dependency:ready"
      When("the same preparation resumes")
      take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture)) shouldBe prepared
      Then("it carries the saved observation without a second immutable create or Git mutation")
      fixture.records(observationkey) shouldBe original
      fixture.events.count(_ == "create") shouldBe 1
      fixture.events.count(_ == "fetch") shouldBe 1
      fixture.readyvalid = false
      D.prepareTemporaryC(prepared, "phase-session", "7.2", fixture).isSuccess shouldBe false
      fixture.events.count(_ == "create") shouldBe 1
    }

    "retain an interrupted creation with no receipt without claiming an existing checkout" in {
      Given("the persisted create intent outlived a process that did not return a receipt")
      val fixture = new TemporaryFixture
      fixture.creation = D.TemporaryStatus.Unknown
      fixture.observation = D.TemporaryStatus.Unknown
      take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture)).temporaryOwner shouldBe None
      fixture.records -= "temporary-worktree:phase-session:dependency:create-result"
      val intent = fixture.records("temporary-worktree:phase-session:dependency:create-intent")
      When("the exact original linked worktree would be observable")
      fixture.observation = D.TemporaryStatus.Succeeded
      take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture)).temporaryOwner shouldBe None
      Then("no create is retried and the missing original receipt remains missing")
      fixture.events.count(_ == "create") shouldBe 1
      fixture.records("temporary-worktree:phase-session:dependency:create-intent") shouldBe intent
      fixture.records.contains("temporary-worktree:phase-session:dependency:create-result") shouldBe false
    }

    "capture an accepted temporary source only for its exact Phase and worktree while keeping ordinary worktrees permanent" in {
      Given("a prepared temporary binding and an accepted local closure candidate")
      val fixture = new TemporaryFixture
      val route = take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture))
      val candidate = O.Snapshot("b" * 40, "c" * 40)
      When("local closure records the accepted source")
      val accepted = D.acceptedTemporarySources(Vector(route), "phase-session", "7.2", edge.provider.repository,
        route.sourceRoot, route.sourceBranch, candidate)
      Then("retirement intent is retained independently of any remote outcome")
      accepted shouldBe Vector(D.AcceptedTemporarySource(route.temporaryOwner.get, candidate.head, candidate.tree))
      D.acceptedTemporarySources(Vector(route), "another-session", "7.2", edge.provider.repository,
        route.sourceRoot, route.sourceBranch, candidate) shouldBe empty
      D.acceptedTemporarySources(Vector(route.copy(temporary = None, temporaryOwner = None)), "phase-session", "7.2",
        edge.provider.repository, route.sourceRoot, route.sourceBranch, candidate) shouldBe empty
    }

    "select the last attributable delivery in Work order and fence ambiguity" in {
      val fixture = new TemporaryFixture
      val owner = take(D.prepareTemporaryC(_temporary_route, "phase-session", "7.2", fixture)).temporaryOwner.get
      val ref = org.goldenport.cncf.workflow.ContextReference("work-a", "11")
      val capture = GoalPhaseDependencyValidation.ManagedCapture("component", "participant", "phase-session",
        org.goldenport.cncf.workflow.ContextReference("phase-7.2", "3"), "P72-01", 1L, ref, edge)
      val fact = ManagedDevelopmentRuntime.AcceptedDependencySource(owner, capture, "b" * 40, "c" * 40)
      ManagedDevelopmentRuntime.acceptedTemporaryMatch(fact, owner, capture, "b" * 40, "c" * 40, true) shouldBe true
      ManagedDevelopmentRuntime.acceptedTemporaryMatch(fact, owner, capture, "d" * 40, "e" * 40, true) shouldBe false
      ManagedDevelopmentRuntime.acceptedTemporaryMatch(fact, owner, capture, "b" * 40, "c" * 40, false) shouldBe false
      val workA = ManagedDevelopmentRuntime.CompletedDependencyWork("P72-01", "ImplementStep", "completed", ref)
      val workB = ManagedDevelopmentRuntime.CompletedDependencyWork("P72-01", "RepairStep", "completed",
        org.goldenport.cncf.workflow.ContextReference("work-b", "12"))
      val other = ManagedDevelopmentRuntime.CompletedDependencyWork("P72-02", "ImplementStep", "completed",
        org.goldenport.cncf.workflow.ContextReference("work-c", "13"))
      val review = ManagedDevelopmentRuntime.CompletedDependencyWork("P72-01", "ReviewStep", "completed",
        org.goldenport.cncf.workflow.ContextReference("review", "14"))
      val selected = ManagedDevelopmentRuntime.completedDependencyWorks(Vector(workA, workB, other, review), Set("P72-01", "P72-02"))
      selected shouldBe Vector(workA, workB, other)
      ManagedDevelopmentRuntime.completedDependencyWorks(Vector(workA, workB.copy(outcome = "declined")), Set("P72-01")) shouldBe Vector(workA)
      ManagedDevelopmentRuntime.completedDependencyWorks(Vector(other), Set("P72-01")) shouldBe empty
      import ManagedDevelopmentRuntime.DependencyEvidence as Evidence
      val later = fact.copy(capture = capture.copy(work = workB.reference), head = "d" * 40, tree = "e" * 40)
      val withUnrelatedRepair = ManagedDevelopmentRuntime.finalDependencySource(Vector(Evidence.Proven(fact), Evidence.Absent))
      withUnrelatedRepair shouldBe Some(fact)
      val withNewDelivery = ManagedDevelopmentRuntime.finalDependencySource(Vector(Evidence.Proven(fact), Evidence.Proven(later)))
      withNewDelivery shouldBe Some(later)
      ManagedDevelopmentRuntime.acceptedTemporaryMatch(withNewDelivery.get, owner, withNewDelivery.get.capture,
        "b" * 40, "c" * 40, true) shouldBe false
      ManagedDevelopmentRuntime.finalDependencySource(Vector(Evidence.Proven(fact), Evidence.Ambiguous, Evidence.Absent)) shouldBe None
      ManagedDevelopmentRuntime.finalDependencySource(Vector(Evidence.Proven(fact), Evidence.Ambiguous, Evidence.Proven(later))) shouldBe Some(later)
    }

  }

}
