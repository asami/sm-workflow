package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitSelectionId, GitSelectionParameters}
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import RepositorySyncManagedGitObservation as G
import WorkflowCandidateGitSelection as S
import WorkflowManagedProcessExecution as E

/** Check invocation-local selection data and its use under actual typed Git grants.
  * @since Oct. 27, 2026
  * @version Oct. 27, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RuntimeGitSelectionsSpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    TypedGitHostPlanFixture.repositoryPlan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString))

  private def take[A](value: Consequence[A]): A = value match {
    case Consequence.Success(result) => result
    case other => fail(s"Runtime Git data failed: $other")
  }
  private def probe(observe: ActionCall.Core => Unit): spec.ServiceDefinition = {
    val declared = SmWorkflowComponent.GoalPhaseServiceService
    val operation = new spec.OperationDefinition {
      val specification = NativeWorkflowDescriptionMetadata.operation(declared.AdvanceGoalPhaseOperation)
      def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
        val request = incoming
        override def commandExecutionMode = CommandExecutionMode.Sync
        def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
          val core = c
          def execute(): Consequence[OperationResponse] = {
            observe(core)
            Consequence.success(OperationResponse.RecordResponse(Record.empty))
          }
        }
      })
    }
    NativeWorkflowDescriptionMetadata.service(declared, spec.OperationDefinitionGroup(NonEmptyVector.one(operation)))
  }
  private def invoke(service: spec.ServiceDefinition, context: ExecutionContext): Unit = {
    val request = Request.of(component = "SmWorkflow", service = service.name, operation = "advanceGoalPhase")
    val command = take(service.operations.operations.head.createOperationRequest(request)).asInstanceOf[CommandAction]
    val call = command.createCall(ActionCall.Core(command, context, None, None))
    take(call.execute().flatMap(call.afterCommitResponseC))
  }

  private def _invoke_selected(service: spec.ServiceDefinition, core: ActionCall.Core): Unit = {
    val request = Request.of(component = "SmWorkflow", service = service.name, operation = "advanceGoalPhase")
    val command = take(service.operations.operations.head.createOperationRequest(request)).asInstanceOf[CommandAction]
    val call = command.createCall(core.copy(action = command))
    take(call.execute().flatMap(call.afterCommitResponseC))
  }
  "Actual run Git selection data" should {
    "retain recorded staging ordinals and include only admitted inventory in the Phase release" in {
      Given("a current Plan with one closed Step, an admitted literal repair file and an unchanged registered prefix")
      val plan = GoalPhaseOrderedProgression.Plan("inventory", "2", "PHASE-fixture", "project", Vector(
        GoalPhaseOrderedProgression.Step("S1", "Original Step", Vector("src/First.scala"), Vector.empty, Vector("test"))),
        Vector("test"), phaseRepairInventory = Vector("src/Repair.scala"))
      val registered = Vector("src/First.scala", "docs/Reserved.md", "src/Repair.scala")
      var observed = Vector.empty[GitSelectionParameters]
      val target = probe { core =>
        Vector("goal-path-1", "goal-path-3", "goal-step-1", "goal-step-2").foreach { name =>
          val id = take(GitSelectionId.parseC(name))
          observed :+= RuntimeGitSelections.selected(core, GitOperation.StageSelected(id)).get
        }
      }
      When("standard composition supplies the retained finite registration to a deferred handler")
      invoke(take(RuntimeGitSelections.goalC(target, plan, registered)), ExecutionContext.create())
      Then("the suffix never renumbers old paths and the release consumes the admitted inventory without unrelated registrations")
      observed.map(_.paths.map(_.value)) shouldBe Vector(Vector("src/First.scala"), Vector("src/Repair.scala"),
        Vector("src/First.scala"), Vector("src/First.scala", "src/Repair.scala"))
    }

    "reach deferred command handlers using each actual Plan's paths and Step purpose" in {
      Given("two real Plan values and the same generated Operation contract")
      val context = ExecutionContext.create()
      val first = GoalPhaseOrderedProgression.Plan("first", "1", "PHASE-7", "project", Vector(
        GoalPhaseOrderedProgression.Step("S1", "Implement first behavior", Vector("src/First.scala"), Vector.empty, Vector("test"))), Vector("test"))
      val second = first.copy(identity = "second", phase = "PHASE-8", steps = Vector(first.steps.head.copy(
        purpose = "Implement next behavior", ownedPaths = Vector("src/Next.scala"))))
      val id = take(GitSelectionId.parseC("goal-step-1"))
      var observed = Vector.empty[GitSelectionParameters]
      val target = probe { core =>
        core.executionContext should be theSameInstanceAs context
        observed :+= RuntimeGitSelections.selected(core, GitOperation.CommitSelected(id)).get
      }
      When("the deferred runtime composes and invokes each concrete handler")
      Vector(first, second).foreach { plan =>
        val service = DeferredWorkflowServices.bind(Vector(target), (_, _) => RuntimeGitSelections.goalC(target, plan).map(Vector(_))).head
        invoke(service, context)
      }
      Then("typed path/message data follows the actual Plan without changing the actor/UoW context or sharing a prior run")
      observed.map(_.paths.map(_.value)) shouldBe Vector(Vector("src/First.scala"), Vector("src/Next.scala"))
      observed.flatMap(_.message) shouldBe Vector("PHASE-7: Implement first behavior", "PHASE-8: Implement next behavior")
    }

    "leave existing fixed-program handlers without new per-run selection data" in {
      Given("an existing handler without standard-run composition")
      val id = take(GitSelectionId.parseC("goal-step-1"))
      var observed = Option.empty[Option[GitSelectionParameters]]
      val service = probe(core => observed = Some(RuntimeGitSelections.selected(core, GitOperation.CommitSelected(id))))
      When("the fixed handler is invoked normally")
      invoke(service, ExecutionContext.create())
      Then("the ordinary fixed CNCF program lookup remains selected")
      observed shouldBe Some(None)
    }

    "commit the exact eleven accepted filenames under the same repository grant that admitted eight" in {
      Given("a real Git repository under one standard CNCF workspace grant and an eight-path Plan")
      val root = Files.createTempDirectory(Files.createDirectories(
        Path.of("target/sm-workflow/work/runtime-git-selection").toAbsolutePath), "candidate-").toRealPath()
      val repo = root.resolve("repository")
      val original = Vector.tabulate(8)(index => s"original-$index.txt")
      val extra = Vector("renamed.txt", "additional.txt", "additional with space.txt")
      val intended = original ++ extra
      val changedElsewhere = "other-staged.txt"
      val unstaged = "other-unstaged.txt"
      val untracked = "other-new.txt"
      val first = GoalPhaseOrderedProgression.Plan("expanded-scope", "1", "PHASE-fixture", "project", Vector(
        GoalPhaseOrderedProgression.Step("S1", "Qualify exact Git selection", original, Vector.empty, Vector("test"))),
        Vector("test"))
      val revised = first.copy(revision = "2", steps = Vector(first.steps.head.copy(ownedPaths = intended)))
      val identity = take(GitSelectionId.parseC("goal-step-1"))
      _with_runtime_(root, "CandidateGitSelection") { (_, _, _, prepare) =>
        prepare(_.setupC(_setup_commands_(root, "CandidateGitSelection").size))
        (original ++ Vector(changedElsewhere, unstaged)).foreach(path => Files.writeString(repo.resolve(path), s"original $path\n"))
        def _fixture_git_(args: String*): Unit = take(_run_setup_command_(Vector("-C", repo.toString) ++ args))
        _fixture_git_((Vector("add", "--") ++ original ++ Vector(changedElsewhere, unstaged))*)
        _fixture_git_("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid", "commit", "-m", "Seed exact candidate inputs")

        When("the workflow prepares a revised selection and commits the accepted candidate with other work still present")
        prepare { setup =>
          val initial = probe { core =>
            val base = take(G.observeC(core))
            val selected = take(S.fromPathsC(core, identity, original, first.steps.head.ownedPaths)).get
            take(S.preflightC(core, selected, base.head))
            take(S.fromTreesC(core, identity, base.tree, base.tree, Vector.empty, original)) shouldBe None
          }
          _invoke_selected(take(RuntimeGitSelections.goalC(initial, first)), setup.core)

          val command = probe { core =>
            val parent = take(G.observeC(core))
            Files.delete(repo.resolve(original(0)))
            Files.move(repo.resolve(original(1)), repo.resolve(extra.head))
            val executable = repo.resolve(original(2))
            executable.toFile.setExecutable(true, true) shouldBe true
            (original.drop(3) ++ extra.tail).foreach(path => Files.writeString(repo.resolve(path), s"accepted $path\n"))
            intended.zipWithIndex.foreach { (path, index) =>
              take(E.stageGoalCandidateC(core, index + 1, path).flatMap(_.valueC))
            }
            val candidate = take(G.indexTreeC(core))
            Files.writeString(repo.resolve(changedElsewhere), "separately staged\n")
            _fixture_git_("add", "--", changedElsewhere)
            Files.writeString(repo.resolve(unstaged), "separate worktree change\n")
            Files.writeString(repo.resolve(untracked), "separate untracked work\n")
            val prepared = take(S.fromTreesC(core, identity, parent.tree, candidate, Vector.empty,
              revised.steps.head.ownedPaths)).get
            take(S.preflightC(core, prepared, parent.head))
            S.fromTreesC(core, identity, parent.tree, candidate, Vector.empty, original).isSuccess shouldBe false
            val check = take(S.checkC(core, prepared, parent.head))
            val differences = take(S.changesC(core, prepared, parent.tree))
            take(S.changesC(core, prepared, candidate)) shouldBe empty
            val result = take(S.commitC(core, prepared))
            val after = take(G.observeC(core))
            val commit = take(G.commitC(core, after.head))
            val actual = take(E.executeGitC(core, GitOperation.TreeChanges(
              take(GitObjectId.parseC(parent.tree)), take(GitObjectId.parseC(commit.tree)))).flatMap(_.valueC))

            Then("all three operations target the same literal names and Git retains unrelated work")
            prepared.parameters.paths.map(_.value) shouldBe intended.sorted
            check.selectedPaths should contain theSameElementsAs intended
            check.check.findingKeys shouldBe empty
            differences.map(_.path.value) should contain theSameElementsAs intended
            S.matchesSuccessful(prepared, result) shouldBe true
            commit.parents shouldBe Vector(parent.head)
            commit.tree shouldBe candidate
            actual shouldBe differences
            actual.find(_.path.value == original(0)).map(_.status) shouldBe Some("D")
            actual.find(_.path.value == original(2)).map(_.newMode) shouldBe Some("100755")
            after.dirty.map(path => path.path -> (path.index, path.worktree)).toMap shouldBe Map(
              changedElsewhere -> ('M', ' '), unstaged -> (' ', 'M'), untracked -> ('?', '?'))
            Files.readString(repo.resolve(changedElsewhere)) shouldBe "separately staged\n"
          }
          _invoke_selected(take(RuntimeGitSelections.goalC(command, revised)), setup.core)
          Consequence.unit
        }
      }
    }
  }
}
