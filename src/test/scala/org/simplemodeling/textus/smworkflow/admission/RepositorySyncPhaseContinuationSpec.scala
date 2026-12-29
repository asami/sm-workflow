/**
 * @since   Nov. 17, 2026
 * @version Dec.  3, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target
import RepositorySyncManagedFetch as F
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as C
import RepositorySyncValidationContinuation as VC
import RepositorySyncPushContinuation as PC
import SplitPhaseExplicitPartitionFixture.take

/** Existing native owners issue every intent/result in fresh admitted local
  * fixtures. Explicit fixture evidence is not live Human consent. The separate
  * LocalMain suite covers actual source/local/remote cursor progression.
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RepositorySyncPhaseContinuationSpec extends AnyWordSpec with GivenWhenThen with Phase69ConfiguredRepositoryFixture {
  private val checks = C.Policy("phase-structural-checks", 1, "explicit-no-product-tests",
    "Specification-owned clean structural candidate with no product checks", Vector.empty)
  private def root() = Files.createTempDirectory(Files.createDirectories(Path.of("target/phase-continuation-spec").toAbsolutePath), "case-")
  private def participant(root: Path) = RepositorySyncLocalMain.Participant("repository", "sm-workflow-repository",
    root.resolve("repository").toString, "main", "origin", "main", root.resolve("upstream.git").toString)
  private def declaration(root: Path, phase: String): F.Declaration = {
    val member = participant(root)
    val plan = RepositorySyncLocalMain.Plan(member, member, linked = true)
    val hop = RepositorySyncLocalMain.Hop(plan, RepositorySyncLocalMain.Cursor(phase, None, None))
    val input = ThreeWorkflowNormalHostFixture.definition(root).repository.input.copy(remoteEndpointIdentity = member.endpoint)
    F.Declaration(_configuration_, _collection_("instances"), _collection_("continuations"), input,
      Target(root.resolve("repository"), "main", "origin", "main", member.endpoint), runtimeCleanSync = true, hop = Some(hop))
  }
  private val evidence = VC.Installation(new VC.EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: io.circe.Json) = Consequence.unit
  })
  private val pushEvidence = PC.Installation(new PC.EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: io.circe.Json) = Consequence.unit
  })

  "Phase-scoped existing continuation owners" should {
    "read a converged terminal session when its registered checkout is unavailable" in {
      Given("a native sync that has already pushed and converged")
      val directory = root()
      _with_runtime_(directory, "LocalAhead") { (owner, component, actor, prepare) =>
        prepare(_.setupC(_setup_commands_(directory, "LocalAhead").size))
        val input = ThreeWorkflowNormalHostFixture.definition(directory).repository.input
        def invoke[A: org.goldenport.convert.ValueReader](operation: String, properties: List[Property],
          service: String = "RepositorySyncService"): A =
          read_value[A](take(owner.executeOperationResponseInContext(Request.of(component = component.name,
            service = service, operation = operation, properties = properties), actor)))
        val session = invoke[V.RepositorySyncStartResult]("startRepositorySync", List(Property("input", Record.data(
          "repositoryIdentity" -> input.repositoryIdentity, "syncMode" -> input.syncMode), None))).sessionId
        val properties = List(Property("sessionId", session, None))
        val completed = invoke[V.RepositorySyncAdvanceResult]("advanceRepositorySync", properties)
        completed.kind shouldBe "Terminal"
        val validation = completed.retainedMaterials.find(_.fieldName == "validation").get.reference
        val retainedInput = List(Property("input", validation, None))
        val material = invoke[V.WorkflowRetainedSnapshotReadResult]("readWorkflowRetainedSnapshot", retainedInput,
          "WorkflowRetainedWorkService").material
        // Retain the native instance and its history before making Git inaccessible.
        var before = Option.empty[String]
        prepare(call => call.currentC(InstanceIdentity(session)).map(value => {
          before = Some(take(WorkflowInstanceRecordJsonV1.encodeC(value)))
          ()
        }))
        val checkout = directory.resolve("repository")
        val dormant = directory.resolve("dormant-repository")
        Files.move(checkout, dormant)
        try {
          When("the ordinary terminal result is collected twice without an active checkout")
          val first = invoke[V.RepositorySyncAdvanceResult]("advanceRepositorySync", properties)
          val second = invoke[V.RepositorySyncAdvanceResult]("advanceRepositorySync", properties)
          Then("the retained convergence is readable without another Git conflict query or effect")
          first shouldBe completed
          second shouldBe completed
          invoke[V.WorkflowRetainedSnapshotReadResult]("readWorkflowRetainedSnapshot", retainedInput,
            "WorkflowRetainedWorkService").material shouldBe material
          prepare(call => call.currentC(InstanceIdentity(session)).map(value => {
            take(WorkflowInstanceRecordJsonV1.encodeC(value)) shouldBe before.get
            ()
          }))
          Files.exists(directory.resolve("sbt-executions.txt")) shouldBe false
          Files.exists(checkout) shouldBe false
        } finally Files.move(dormant, checkout)
      }
    }

    "prove remote inclusion through actual merge parents and fail closed on incomplete traversal" in {
      val tip = "a" * 40
      val mergeParent = "b" * 40
      val accepted = "c" * 40
      val unrelated = "d" * 40
      val graph = Map(tip -> Vector(mergeParent, accepted), mergeParent -> Vector(unrelated),
        accepted -> Vector.empty[String], unrelated -> Vector.empty[String])
      def parents(id: String) = graph.get(id).map(Consequence.success).getOrElse(Consequence.stateConflict("missing metadata"))
      take(ManagedDevelopmentRepositorySync.containsCommitC(tip, accepted, parents)) shouldBe true
      take(ManagedDevelopmentRepositorySync.containsCommitC(unrelated, accepted, parents)) shouldBe false
      ManagedDevelopmentRepositorySync.containsCommitC(tip, accepted, parents, 1).isSuccess shouldBe false
      ManagedDevelopmentRepositorySync.containsCommitC(tip, accepted, _ => Consequence.stateConflict("unavailable")).isSuccess shouldBe false
    }
    "retain the automatic child claim across a later manual sync and fence an uncertain retirement" in {
      import ManagedDevelopment.*
      val rows = scala.collection.mutable.Map.empty[String, io.circe.Json]
      val store = new Port {
        val participant = "fixture-owner"
        def loadC(key: String) = Consequence.success(rows.get(key))
        def createC(key: String, value: io.circe.Json): Consequence[Unit] =
          if (rows.contains(key)) Consequence.stateConflict("fixture record already exists")
          else { rows(key) = value; Consequence.unit }
        def sourceC(edge: Edge): Consequence[io.circe.Json] = Consequence.stateConflict("not used")
        def executeC(edge: Edge, input: Input, selected: Option[Publication]): Consequence[Execution] =
          Consequence.stateConflict("not used")
        def publicationC(edge: Edge, input: Input, source: io.circe.Json): Consequence[Publication] =
          Consequence.stateConflict("not used")
        def consumerReportC(edge: Edge, input: Input, selected: Publication): Consequence[io.circe.Json] =
          Consequence.stateConflict("not used")
      }
      val original = "fixture-source:selection:original-token"
      val replacement = "fixture-source:selection:replacement-token"
      take(registerWorktreeOwnerC(original, "phase-owner", store))
      take(claimWorktreeC(original, "automatic-child", store))
      take(releaseWorktreeC(original, "phase-owner", "phase-terminal:4", store))
      take(claimWorktreeC(original, "manual-child", store))
      take(releaseWorktreeC(original, "manual-child", "manual-terminal:8", store))
      beginWorktreeRetirementC(original, store).isSuccess shouldBe false
      take(worktreeFenceC(original, store)).claims.keySet shouldBe Set("automatic-child")
      take(releaseWorktreeC(original, "automatic-child", "automatic-reconciled:9", store))
      take(beginWorktreeRetirementC(original, store)).state shouldBe "retiring"
      take(finishWorktreeRetirementC(original, "uncertain", "native outcome unavailable", store))
      beginWorktreeRetirementC(original, store).isSuccess shouldBe false
      finishWorktreeRetirementC(original, "retired", "late response", store).isSuccess shouldBe false
      take(worktreeFenceC(replacement, store)).state shouldBe "unregistered"

      Given("a completed owner and a conclusively unlaunched retirement")
      val protectedBinding = "fixture-source:selection:protected-token"
      take(registerWorktreeOwnerC(protectedBinding, "phase-owner", store))
      take(releaseWorktreeC(protectedBinding, "phase-owner", "phase-terminal:4", store))
      take(beginWorktreeRetirementC(protectedBinding, store))
      val protectedFence = take(finishWorktreeRetirementC(protectedBinding, "protected", "prelaunch refusal", store))
      When("a newly admitted RepositorySync Start takes its durable claim")
      val reclaimed = take(ManagedDevelopmentRuntime.claimNewRepositorySyncStartC(protectedBinding, "repository-sync:new", store))
      Then("the claim and reopening are atomic and the previous evidence remains in history")
      reclaimed.state shouldBe "open"
      reclaimed.claims shouldBe Map("repository-sync:new" -> "active")
      reclaimed.released shouldBe protectedFence.released
      rows.values.exists(_.hcursor.get[String]("retirementEvidence").toOption.contains("prelaunch refusal")) shouldBe true
      ManagedDevelopmentRuntime.claimNewRepositorySyncStartC(protectedBinding, "repository-sync:new", store).isSuccess shouldBe false
      ManagedDevelopmentRuntime.claimNewRepositorySyncStartC(protectedBinding, "repository-sync:other", store).isSuccess shouldBe false
      take(claimWorktreeC(protectedBinding, "repository-sync:other", store)).claims.keySet shouldBe
        Set("repository-sync:new", "repository-sync:other")
      beginWorktreeRetirementC(protectedBinding, store).isSuccess shouldBe false
      ManagedDevelopmentRuntime.claimNewRepositorySyncStartC(original, "repository-sync:other", store).isSuccess shouldBe false
      take(releaseWorktreeC(protectedBinding, "repository-sync:other", "sync-terminal:2", store))
      take(releaseWorktreeC(protectedBinding, "repository-sync:new", "sync-terminal:1", store))
      ManagedDevelopmentRuntime.claimNewRepositorySyncStartC(protectedBinding, "repository-sync:new", store).isSuccess shouldBe false
      take(beginWorktreeRetirementC(protectedBinding, store))
      ManagedDevelopmentRuntime.claimNewRepositorySyncStartC(protectedBinding, "repository-sync:later", store).isSuccess shouldBe false
      take(finishWorktreeRetirementC(protectedBinding, "failed", "effect failed", store))
      ManagedDevelopmentRuntime.claimNewRepositorySyncStartC(protectedBinding, "repository-sync:later", store).isSuccess shouldBe false
    }

    "recheck the actual disposable source and remote before allowing retirement" in {
      val directory = root()
      _with_runtime_(directory, "Equal") { (_, _, _, prepare) =>
        prepare(_.setupC(_setup_commands_(directory, "Equal").size))
        prepare { setup =>
          val core = setup.core
          val repository = directory.resolve("repository").toRealPath().toString
          val endpoint = directory.resolve("upstream.git").toString
          val workspace = TypedGitHostPlanFixture.workspace
          val selection = DependencyDevelopmentDelivery.TemporarySelection(workspace, "fixture-parent",
            "disposable", "main", true)
          for {
            current <- RepositorySyncManagedGitObservation.observeC(core)
            owner = DependencyDevelopmentDelivery.TemporaryOwner("fixture-phase", "7.2", "fixture-edge",
              "fixture-provider", "fixture-repository", workspace, repository, "origin", "main", endpoint,
              current.head, selection)
            source = DependencyDevelopmentDelivery.AcceptedTemporarySource(owner, current.head, current.tree)
            member = RepositorySyncDirectoryList.Member(owner.repository, workspace, repository, "main", "origin",
              "main", endpoint, "fixture")
            sync = RepositorySyncNativeConvergence.Result("fixture-sync", repository, "main", "origin", "main",
              current.head, current.tree)
            tip <- ManagedDevelopmentRepositorySync.verifiedRetirementSourceC(core, member, source, sync)
            _ = tip shouldBe current.head
            crossed = ManagedDevelopmentRepositorySync.verifiedRetirementSourceC(core,
              member.copy(root = directory.resolve("replacement").toString), source, sync)
            _ = crossed.isSuccess shouldBe false
            _ = Files.writeString(directory.resolve("repository/p72-untracked"), "protected user content")
            dirty = ManagedDevelopmentRepositorySync.verifiedRetirementSourceC(core, member, source, sync)
            _ = dirty.isSuccess shouldBe false
            _ = Files.exists(directory.resolve("repository/p72-untracked")) shouldBe true
          } yield ()
        }
      }
    }

    for (phase <- Vector("source", "local", "remote")) {
      s"describe and adopt an actual resultless $phase validation intent without crossing phases" in {
        val directory = root()
        _with_runtime_(directory, "LocalAhead") { (owner, component, actor, prepare) =>
          prepare(_.setupC(_setup_commands_(directory, "LocalAhead").size))
          val session = read_value[V.RepositorySyncStartResult](take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "RepositorySyncService", operation = "startRepositorySync",
              properties = List(Property("input", Record.data("repositoryIdentity" -> ThreeWorkflowNormalHostFixture.definition(directory).repository.input.repositoryIdentity, "syncMode" -> "FULL_STATE"), None))), actor))).sessionId
          val prototype = declaration(directory, phase)
          prepare { setup =>
            for {
              initial <- RepositorySyncManagedGitObservation.observeC(setup.core)
              d = prototype.copy(hop = prototype.hop.map(h => h.copy(cursor = h.cursor.copy(
                sourceTip = Some(initial.head), localTip = Some(initial.head)))))
              core = RepositorySyncLocalMain.scopedCore(setup.core, d.hop)
              definition <- RepositorySyncDefinitionBinding.bindC
              selected <- F.sessionC(session, d, definition, core)
              fetched <- F.fetchC(selected, d, core, () => Consequence.unit)
              store <- N.bindC(selected, d, core, point => if (point == "merge-check-prepared:index-local")
                Consequence.stateConflict("SPECIFICATION-OWNED ended invocation before structural check") else Consequence.unit)
              preserved <- RepositorySyncNativePreservation.preserveC(store, fetched._1, fetched._2.after.get)
              integrated <- RepositorySyncNativeIntegration.integrateC(store, preserved)
              attempted = C.advanceIntegratedC(store, integrated, checks)
              _ = attempted.isSuccess shouldBe false
              description <- VC.describeC(session, d, definition, core, checks, _ => Consequence.unit)
              target <- VC.targetC(description.target)
              _ = target.phase shouldBe Some("local-main-" + phase)
              _ = target.successfulPrefix shouldBe empty
              _ = VC.decodeTarget(target.copy(phase = Some("local-main-crossed")).asJson).isLeft shouldBe true
              prior <- VC.sourceC(session, d, definition, core, checks, _ => Consequence.unit)
              reference = V.WorkflowArtifactReference("SPECIFICATION-OWNED-phase-direction", "1")
              input = V.RepositorySyncValidationContinuationAdoptionInput(session, description.target, "AuthorizeNewValidation",
                "Explicit fixture terminal and uncertainty direction", reference, true, true,
                V.WorkflowExecutionEvidence(Vector(reference), Some(target.context.participantIdentity), None, None))
              adopted <- VC.adoptC(input, d, definition, core, checks, evidence, _ => Consequence.unit)
              _ = adopted.accepted shouldBe true
              now <- F.sessionC(session, d, definition, core)
              current <- N.bindC(now, d, core, _ => Consequence.unit)
              saved <- VC.selectedC(current, now.started.current)
              _ = saved.map(_.direction.target) shouldBe Some(target)
              _ = now.started.current.history.dropRight(1) shouldBe prior.intent.record.history
              oldResult <- current.loadC("validation-result-0")
              _ = oldResult shouldBe None
              _ <- VC.advanceC(current, saved.get, now.started.current, checks, None)
              untouched <- current.loadC("validation-intent-0")
              absent <- current.loadC("validation-result-0")
            } yield {
              untouched.map(_.record) shouldBe Some(prior.intent.record)
              absent shouldBe None
              ()
            }
          }
        }
      }
    }

    for (effect <- Vector(RepositorySyncNativeConvergence.Effect.Push, RepositorySyncNativeConvergence.Effect.FinalFetch)) {
      s"describe and adopt actual remote $effect failure without replaying its completed prefix" in {
        val directory = root()
        _with_runtime_(directory, "LocalAhead") { (owner, component, actor, prepare) =>
          prepare(_.setupC(_setup_commands_(directory, "LocalAhead").size))
          val input = ThreeWorkflowNormalHostFixture.definition(directory).repository.input
          val session = read_value[V.RepositorySyncStartResult](take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "RepositorySyncService", operation = "startRepositorySync",
              properties = List(Property("input", Record.data("repositoryIdentity" -> input.repositoryIdentity, "syncMode" -> input.syncMode), None))), actor))).sessionId
          val prototype = declaration(directory, "remote")
          val remote = directory.resolve("upstream.git")
          val retained = directory.resolve("temporarily-unavailable.git")
          val authority = new RepositorySyncNativeConvergence.AuthorityPort {
            def admitC(core: ActionCall.Core, context: F.StartContext, target: Target, selected: RepositorySyncNativeConvergence.Effect) = {
              if (selected == effect) Files.move(remote, retained)
              Consequence.unit
            }
          }
          try prepare { setup =>
            for {
              initial <- RepositorySyncManagedGitObservation.observeC(setup.core)
              d = prototype.copy(hop = prototype.hop.map(h => h.copy(cursor = h.cursor.copy(
                sourceTip = Some(initial.head), localTip = Some(initial.head)))))
              core = RepositorySyncLocalMain.scopedCore(setup.core, d.hop)
              definition <- RepositorySyncDefinitionBinding.bindC
              selected <- F.sessionC(session, d, definition, core)
              fetched <- F.fetchC(selected, d, core, () => Consequence.unit)
              store <- N.bindC(selected, d, core, _ => Consequence.unit)
              preserved <- RepositorySyncNativePreservation.preserveC(store, fetched._1, fetched._2.after.get)
              integrated <- RepositorySyncNativeIntegration.integrateC(store, preserved)
              checked <- C.advanceIntegratedC(store, integrated, checks)
              beforeFailure <- RepositorySyncManagedGitObservation.observeC(core)
              attempted = RepositorySyncNativeConvergence.advanceC(store, checked, authority, Some(checks))
              _ = attempted.isSuccess shouldBe false
              // A missing remote must not remove or rewrite the disposable checkout.
              _ = Files.isDirectory(directory.resolve("repository")) shouldBe true
              afterFailure <- RepositorySyncManagedGitObservation.observeC(core)
              _ = afterFailure.head shouldBe beforeFailure.head
              _ = afterFailure.tree shouldBe beforeFailure.tree
              _ = Files.move(retained, remote)
              description <- PC.describeC(session, d, definition, core, checks, _ => Consequence.unit)
              target <- PC.targetC(description.target)
              _ = target.phase shouldBe Some("local-main-remote")
              _ = target.retainedIntent.map(_.kind) shouldBe Some(if (effect == RepositorySyncNativeConvergence.Effect.Push) "push" else "final-fetch")
              _ = PC.decodeTarget(target.copy(phase = Some("local-main-local")).asJson).isLeft shouldBe true
              before <- F.sessionC(session, d, definition, core)
              reference = V.WorkflowArtifactReference("SPECIFICATION-OWNED-remote-direction", "1")
              adoption = V.RepositorySyncPushContinuationAdoptionInput(session, description.target, "RefreshRemoteAndContinue",
                "Explicit fixture acceptance of the ended old invocation and its literal uncertainty", reference, true, true,
                V.WorkflowExecutionEvidence(Vector(reference), Some(target.context.participantIdentity), None, None))
              accepted <- PC.adoptC(adoption, d, definition, core, checks, pushEvidence, _ => Consequence.unit)
              _ = accepted.accepted shouldBe true
              now <- F.sessionC(session, d, definition, core)
              base <- N.bindC(now, d, core, _ => Consequence.unit)
              saved <- PC.selectedC(base, now.started.current)
              pushed <- base.loadC("push-observed")
            } yield {
              saved.map(_.direction.target) shouldBe Some(target)
              now.started.current.history.dropRight(1) shouldBe before.started.current.history
              now.started.current.history.count(_.currentProgression.contains(ProgressionReference("sync.NativePushPreparing"))) shouldBe 1
              pushed.nonEmpty shouldBe (effect == RepositorySyncNativeConvergence.Effect.FinalFetch)
              ()
            }
          } finally if (Files.exists(retained)) Files.move(retained, remote)
        }
      }
    }
  }
}
