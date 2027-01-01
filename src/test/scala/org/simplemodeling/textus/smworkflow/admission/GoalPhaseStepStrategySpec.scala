/**
 * @since   Dec. 10, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitPath, GitTreeChange, ProcessExecutionCapture,
  ProcessExecutionResult, ProcessExecutionStream, ProcessExecutionTermination}
import org.scalacheck.{Gen, Prop, Test}
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.{ContextReference, WorkflowInstancePersistence}
import org.goldenport.cncf.workflow.{WorkflowComponentStorage, WorkflowMechanicalTransition, WorkflowResultJsonV1}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.protocol.Property
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import SplitPhaseExplicitPartitionFixture.take
import GoalPhaseOrderedProgression as O
import GoalPhaseWorkClassification as W
import GoalPhaseStepStrategy.*
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V

/** Pure scope/lineage evidence. Provider observations are explicitly controlled
  * fixture data; native storage and caller captures live in GoalPhaseStrategySpec.
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseStepStrategySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val routine = W.Classification(W.Kind.CODING, W.Complexity.SIMPLE, W.Domain.PROGRAMMING, W.Footprint.SMALL)
  private val assignment = W.Assignment(routine, routine,
    W.Classification(W.Kind.REVIEW, W.Complexity.STANDARD, W.Domain.ENGINEERING, W.Footprint.SMALL))
  private val plan = O.Plan("strategy-plan", "1", "phase", "repository", Vector(
    O.Step("one", "Create boundary", Vector("src/one.scala"), Vector.empty, Vector("compile"), Some(assignment)),
    O.Step("two", "Use accepted boundary", Vector("src/two.scala"), Vector("one"), Vector("compile"), Some(assignment)),
    O.Step("three", "Later work", Vector("src/three.scala"), Vector("two"), Vector("compile"), Some(assignment))), Vector("compile"))
  private val base = O.Snapshot("a" * 40, "b" * 40)

  private def receipt(request: String, work: String, model: String): Map[String, String] = {
    val observed = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> model,
      "ai.usage.reservation_basis" -> "verified-daily-reservation")
    observed.updated("ai.task.route_attempts", Json.obj(
      "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
      "request_id" -> Json.fromString(request), "work_identity" -> Json.fromString(work),
      "active_attempt_id" -> Json.fromString("controlled-attempt"), "attempts" -> Json.arr(Json.obj(
        "attempt_id" -> Json.fromString("controlled-attempt"), "route" -> Json.fromString("openai-daily"),
        "disposition" -> Json.fromString("completed"), "receipt" -> observed.asJson))).noSpaces)
  }
  private def phase(selected: O.Plan = plan): GoalPhaseStrategy.Attempt = {
    val binding = GoalPhaseStrategy.Binding("fixture-session", selected, base)
    val design = GoalPhaseStrategy.Design(selected.steps.map(s => GoalPhaseStrategy.Step(s.identity,
      Vector("Output " + s.identity), s.ownedPaths, s.dependencies, GoalPhaseStrategy.criteria(selected),
      Vector("Preserve the boundary"), s.checks, Vector("Check integration"))), GoalPhaseStrategy.criteria(selected),
      Vector("Check accepted interactions"), selected.phaseChecks)
    val pending = GoalPhaseStrategy.intent(binding, "2")
    val facts = receipt(pending.request, pending.work, "gpt-6-astra")
    pending.copy(disposition = "adopted", design = Some(design),
      observedDesigner = Some(GoalPhaseStrategy.Observation("openai", Some("gpt-6-astra"), facts)), evidence = facts)
  }
  private def design(binding: Binding): Design = Design(binding.step.ownedPaths, Vector("Keep existing invariants"),
    Vector("Use predecessor outputs"), Vector("Implement declared behavior"), Vector("Read accepted review receipts"),
    binding.step.checks, Vector("Inspect cross-Step interactions"), "Repair within the declared scope")
  private def adopted(binding: Binding): GoalPhaseStrategy.Attempt = {
    val pending = GoalPhaseStrategy.stepIntent(phase().binding, binding, "8")
    val facts = receipt(pending.request, pending.work, "gpt-6-sol")
    pending.copy(disposition = "adopted", stepDesign = Some(design(binding)),
      observedDesigner = Some(GoalPhaseStrategy.Observation("openai", Some("gpt-6-sol"), facts)), evidence = facts)
  }
  private def closeFirst(selected: O.Plan = plan, review: String = "accepted-review"): O.State = {
    def work(s: O.State) = s.next.asInstanceOf[O.Semantic].key
    val initial = take(O.startC(selected, base))
    val ready = take(initial.acceptC(O.SemanticCompleted(work(initial), "Implementation complete")))
    val snapshot = O.Snapshot(base.head, "c" * 40)
    val inspected = take(ready.acceptC(O.CandidateObserved(snapshot)))
    val checked = take(inspected.acceptC(O.ChecksObserved(snapshot, Vector("compile"), "accepted-check", true)))
    val reviewed = take(checked.acceptC(O.ReviewAdmitted(work(checked), snapshot, "accepted-check", review, O.ReviewOutcome.Accept)))
    val pending = take(reviewed.acceptC(O.ClosureIntentSaved(snapshot, "commit-intent")))
    take(pending.acceptC(O.StepCommitObserved("commit-intent", O.Commit("d" * 40, base.head, snapshot.tree))))
  }
  private val _conditions = Vector("first", "second", "third").map(id =>
    GoalPhaseAcceptanceBoundary.Condition(id, "phase", true, "Condition " + id)) :+
    GoalPhaseAcceptanceBoundary.Condition("step-rule", "step", true, "Step condition")
  private val _designed_plan: O.Plan = take(GoalPhaseAcceptanceBoundary.captureC(None, plan.copy(steps = plan.steps.take(1),
    acceptance = Some(GoalPhaseAcceptanceBoundary.Adoption("Usage", _conditions)))))
  private def _defer_conditions(source: O.Plan, revision: String, identities: Set[String]): O.Plan = source.copy(
    revision = revision, acceptance = source.acceptance.map(a => a.copy(conditions = a.conditions.map(c =>
      if (identities(c.identity)) c.copy(required = false) else c))),
    effectiveAcceptance = source.effectiveAcceptance.map(e => e.copy(conditions = e.conditions.map(c =>
      if (identities(c.identity)) c.copy(required = false) else c))))
  private def _phase_request(selected: O.Plan, kind: String): GoalPhaseNativeWork.Request =
    GoalPhaseNativeWork.Request("fixture-session", "9", kind, None, 3, "Review the Phase", selected, base,
      closeFirst(_designed_plan).completed, Some(O.Snapshot("d" * 40, "c" * 40)), Some("phase-checks"), None)
  private def _application_c(selected: O.Plan, kind: String = "ReviewPhase") =
    applicationC(_phase_request(selected, kind), phase(_designed_plan), Map.empty, Set("one"))

  "An adopted Phase strategy" should {
    "remain applicable after any Phase conditions become optional, with or without appended repair paths" in {
      Given("a completed Phase whose adopted design covers the original Plan")
      val inventories = Vector(_designed_plan, _designed_plan.copy(phaseRepairInventory = Vector("src/repair.scala")))
      val selections = Set("first", "second", "third").subsets().filter(_.nonEmpty).toVector
      for (inventory <- inventories; identities <- selections; kind <- Vector("ReviewPhase", "RepairStep")) {
        When(s"$kind is issued with ${identities.mkString(", ")} optional and ${inventory.phaseRepairInventory.size} appended paths")
        val application = take(_application_c(_defer_conditions(inventory, "deferred", identities), kind))
        Then("the same design applies and the work names the current Plan")
        application.phaseReference shouldBe phase(_designed_plan).request
        application.planRevision shouldBe "deferred"
        application.mandatoryChecks shouldBe _designed_plan.phaseChecks
      }
    }
    "require a new design when anything beyond optional Phase conditions or appended paths changes" in {
      Given("Plans that also change a purpose, check, description, Step condition, usage or saved selection")
      val current = _defer_conditions(_designed_plan, "deferred", Set("first"))
      val changed = Vector(
        current.copy(steps = current.steps.map(_.copy(purpose = "Different work"))),
        current.copy(phaseChecks = Vector("other-check")),
        current.copy(repairLimit = current.repairLimit + 1),
        current.copy(revision = _designed_plan.revision),
        current.copy(effectiveAcceptance = _designed_plan.effectiveAcceptance),
        current.copy(acceptance = current.acceptance.map(_.copy(usage = "Different usage"))),
        current.copy(acceptance = current.acceptance.map(a => a.copy(conditions = a.conditions.map(_.copy(description = "Changed"))))),
        _defer_conditions(_designed_plan, "deferred", Set("step-rule")))
      _application_c(current).isSuccess shouldBe true
      When("Phase work is issued under each of them")
      val results = changed.map(_application_c(_))
      Then("the previous design is refused every time")
      results.foreach(_.isSuccess shouldBe false)
    }
  }

  "A typed Step strategy" should {
    "prefer routine Terra and difficult or unclassified Astra without claiming a selected model executed" in {
      val binding = take(bindingC(take(O.startC(plan, base)), phase()))
      requestedFamily(binding) shouldBe "terra"
      requestedDesigner(binding) shouldBe "gpt-6-terra"
      val difficult = binding.copy(step = binding.step.copy(workClassification = Some(assignment.copy(
        implementation = routine.copy(complexity = W.Complexity.COMPLEX)))))
      requestedFamily(difficult) shouldBe "astra"
      requestedDesigner(difficult) shouldBe "gpt-6-astra"
      val unknown = binding.copy(step = binding.step.copy(workClassification = None))
      requestedDesigner(unknown) shouldBe "gpt-6-astra"
      val intent = GoalPhaseStrategy.stepIntent(phase().binding, binding, "8")
      GoalPhaseStrategy.workKind(intent) shouldBe WorkflowAiThinkingPolicy.WorkKind.TaskInstructionGeneration
      GoalPhaseStrategy.workKind(GoalPhaseStrategy.stepIntent(phase().binding, difficult, "8")) shouldBe
        WorkflowAiThinkingPolicy.WorkKind.StrategicDesign
      GoalPhaseStrategy.workKind(GoalPhaseStrategy.stepIntent(phase().binding, unknown, "8")) shouldBe
        WorkflowAiThinkingPolicy.WorkKind.StrategicDesign
      GoalPhaseStrategy.workKind(GoalPhaseStrategy.intent(phase().binding, "8")) shouldBe
        WorkflowAiThinkingPolicy.WorkKind.StrategicDesign
      intent.observedDesigner shouldBe None
      GoalPhaseStepStrategy.adopted(intent, binding) shouldBe false
    }
    "consume actual accepted predecessor commits and reviews at the durable repository tip" in {
      val state = closeFirst()
      val binding = take(bindingC(state, phase()))
      binding.base shouldBe O.Snapshot("d" * 40, "c" * 40)
      binding.predecessors shouldBe state.completed
      val text = guidance(adopted(binding), binding).get
      text should include ("accepted-review")
      text should include ("d" * 40)
      val changed = take(bindingC(closeFirst(review = "different-accepted-review"), phase()))
      changed should not be binding
      guidance(adopted(binding), changed) shouldBe None
    }
    "reuse only an unaffected projection after Plan revision and invalidate changed scope, purpose or base" in {
      val binding = take(bindingC(closeFirst(), phase()))
      val revised = plan.copy(revision = "2", steps = plan.steps.updated(2, plan.steps(2).copy(purpose = "Changed future work")))
      take(bindingC(closeFirst(revised), phase(revised))) shouldBe binding
      val selected = adopted(binding)
      Vector(binding.copy(base = base), binding.copy(step = binding.step.copy(purpose = "Changed current work")),
        binding.copy(step = binding.step.copy(ownedPaths = Vector("src/other.scala")))).foreach { changed =>
        GoalPhaseStepStrategy.adopted(selected, changed) shouldBe false
      }
    }
    "replace only the unattended Step design superseded by an adopted Plan" in {
      val previous = phase()
      val oldstep = take(bindingC(closeFirst(), previous))
      val intent = GoalPhaseStrategy.stepIntent(previous.binding, oldstep, "8")
      val decision = WorkflowAiDispatch.Decision("codex", "ordinary", intent.requestedDesigner, "medium", "Fixture design")
      val ready = intent.copy(disposition = "caller-ready",
        callerRoute = Some(GoalPhaseStrategy.CallerRoute(Some("fixture-caller"), "/fixture/project")),
        callerChoice = Some(WorkflowAiDispatch.CallerChoice(decision, "Fixture selection")),
        evidence = Map("strategy.requested.designer" -> decision.model,
          "strategy.selection.reason" -> selectionReason(oldstep)))
      val inserted = plan.steps(1).copy(identity = "display", purpose = "Discover a Display provider",
        ownedPaths = Vector("src/display.scala"))
      val revised = plan.copy(revision = "2", steps = plan.steps.patch(1, Vector(inserted), 0))
      val selected = phase(revised)
      val nextstep = take(bindingC(closeFirst(revised), selected))

      GoalPhaseStrategy.obsoleteUnclaimedStep(ready, selected.binding, nextstep) shouldBe true
      GoalPhaseStrategy.obsoleteUnclaimedStep(ready, previous.binding, oldstep) shouldBe false
      GoalPhaseStrategy.obsoleteUnclaimedStep(ready, selected.binding, oldstep) shouldBe false
      GoalPhaseStrategy.obsoleteUnclaimedStep(ready, selected.binding.copy(session = "foreign"), nextstep) shouldBe false
      GoalPhaseStrategy.obsoleteUnclaimedStep(ready, selected.binding.copy(base = base.copy(tree = "c" * 40)), nextstep) shouldBe false
      val claim = GoalPhaseStrategy.Claim("fixture-caller", "participant", "9")
      val started = ready.copy(disposition = "caller-claimed", callerClaim = Some(claim))
      Vector(started, started.copy(disposition = "uncertain"), ready.copy(callerClaim = Some(claim)),
        ready.copy(evidence = ready.evidence.updated("execution_id", "already-started"))).foreach { observed =>
        GoalPhaseStrategy.obsoleteUnclaimedStep(observed, selected.binding, nextstep) shouldBe false
      }
    }
    "reject missing anchors, altered checks, attribution and cross-attempt receipts while retaining unknown usage" in {
      val binding = take(bindingC(closeFirst(), phase()))
      val selected = adopted(binding)
      validateC(binding, design(binding)).isSuccess shouldBe true
      validateC(binding, design(binding).copy(sourceAnchors = Vector("src/unowned.scala"))).isSuccess shouldBe false
      validateC(binding, design(binding).copy(testTargets = Vector("different-check"))).isSuccess shouldBe false
      GoalPhaseStepStrategy.adopted(selected.copy(observedDesigner = None), binding) shouldBe false
      GoalPhaseStepStrategy.adopted(selected.copy(request = "other-request"), binding) shouldBe false
      guidance(selected, binding).get should include ("usage unknown")
      selected.evidence.keys.exists(_.startsWith("ai.usage.input")) shouldBe false
      selected.asJson.as[GoalPhaseStrategy.Attempt].toOption shouldBe Some(selected)
    }
    "preserve old Phase envelope decoding and distinguish result contracts" in {
      val old = phase().asJson.mapObject(_.remove("stepBinding").remove("stepDesign"))
      old.as[GoalPhaseStrategy.Attempt].toOption shouldBe Some(phase())
      val binding = take(bindingC(take(O.startC(plan, base)), phase()))
      GoalPhaseStrategy.adopted(adopted(binding), phase().binding) shouldBe false
      GoalPhaseStepStrategy.adopted(phase(), binding) shouldBe false
      bindingC(closeFirst(), phase(plan.copy(revision = "changed"))).isSuccess shouldBe false
    }
  }

}

/** Caller observations are fixture-owned. Git and Compile use the ordinary host. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseStepPlanningContinuationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "The ordinary next-Step design and implementation" should {
    "claim and report the new Phase and Step designs at retained reconstructed Validation before checking once" in {
      reconstructedValidation(previousChecks = false)
    }
    "reuse the original successful Step checks after both reconstructed strategies are adopted" in {
      reconstructedValidation(previousChecks = true)
    }
    "run only the check whose program changed after the original checks succeeded" in {
      reconstructedValidation(previousChecks = true, changedProgram = true)
    }
  }

  private def reconstructedValidation(previousChecks: Boolean, changedProgram: Boolean = false): Unit = {
      new GoalPhaseStepReviewRequestFixture {
        private val admission = GoalPhaseNativeValidation.Check("test-admission", 2, testScope = Some("admission"))
        private val admissionSource = "src/test/scala/ReconstructedValidationAdmissionSpec.scala"
        private var replacedProgram = false
        private var replacedCompile = false

        override protected def recoveryStrategyFixture: Boolean = true
        override protected def _recovery_plan: O.Plan = {
          val selected = super._recovery_plan
          selected.copy(steps = selected.steps.take(2).zipWithIndex.map { case (step, index) =>
            step.copy(actionPolicy = None, checks = step.checks ++
              Option.when(previousChecks && index == 1)(admission.identity))
          })
        }
        override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
          val host = super.recoveryHost(root)
          if (!previousChecks) host
          else host.copy(goal = host.goal.copy(stepValidation = host.goal.stepValidation.copy(
            checks = host.goal.stepValidation.checks :+ admission)))
        }
        override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
          val plan = super.process_plan(root, scenario, goal)
          if (!previousChecks) plan else plan.mapObject(_.add("sbtPrograms", Json.fromValues(
            plan.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get.map { row =>
              if (row.hcursor.get[String]("target").contains(admission.workspaceIdentity))
                row.mapObject(fields => fields.add("operation", "test".asJson).add("identity",
                  (if (replacedProgram) "substitute-admission-program" else "fixture-admission-program").asJson))
              else if (replacedCompile && row.hcursor.get[String]("operation").contains("compile"))
                row.mapObject(_.add("identity", "substitute-compile-program".asJson))
              else row
            })))
        }
        override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
          super._prepare_sbt_build_(root, scenario)
          if (previousChecks) {
            val repository = root.resolve("repository")
            TypedSbtHostPlanFixture.buildMetadata(root)
            val build = repository.resolve("build.sbt")
            Files.writeString(build, Files.readString(build).replace(
              "org.simplemodeling.textus.smworkflow.admission.metafixture.SelectedMetadataFixtureSpec",
              "org.simplemodeling.textus.smworkflow.fixture.ReconstructedValidationAdmissionSpec"))
            TypedSbtHostPlanFixture.appendAdmissionTask(repository)
            Files.writeString(repository.resolve("src/main/scala/CompileConsumer.scala"),
              "object CompileConsumer { val value: Int = 42 }\n")
            Files.createDirectories(repository.resolve(admissionSource).getParent)
            Files.writeString(repository.resolve(admissionSource), """package org.simplemodeling.textus.smworkflow.fixture
              |final class ReconstructedValidationAdmissionDeclaration extends org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration
              |@org.goldenport.cncf.validation.annotation.ValidationSpecification(declaration = classOf[ReconstructedValidationAdmissionDeclaration])
              |final class ReconstructedValidationAdmissionSpec extends org.scalatest.wordspec.AnyWordSpec with org.scalatest.GivenWhenThen {
              |  "The candidate" should {
              |    "retain the selected content" in {
              |      Given("the staged implementation")
              |      When("the admitted suite reads its output")
              |      val actual = java.nio.file.Files.readString(java.nio.file.Path.of("value.txt"))
              |      Then("the output matches the implemented value")
              |      assert(actual == "Current staged value\n")
              |    }
              |  }
              |}
              |""".stripMargin)
          }
        }
        override protected def review_executions(root: Path): Vector[Long] = {
          val log = root.resolve("sbt-executions.txt")
          if (!previousChecks) super.review_executions(root)
          else if (Files.exists(log)) Files.readString(log).linesIterator.map(_.toLong).toVector
          else Vector.empty
        }
        val root = new_review_root(if (changedProgram) "strategy-reconstructed-changed-program"
          else if (previousChecks) "strategy-reconstructed-retained-checks" else "strategy-reconstructed-validation")
        val repository = root.resolve("repository")
        val phase = "docs/phase/phase.md"
        val checklist = "docs/phase/phase-checklist.md"
        val git = Vector("-C", repository.toString)
        var session = ""
        var previous = Option.empty[org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord]
        var candidate = Option.empty[RepositorySyncManagedGitObservation.Observed]
        var candidateTree = Option.empty[String]
        var earlierExecutions = Vector.empty[Long]
        Given("an existing Phase strategy and an independently accepted predecessor")
        review_episode(root, initialize = true) { episode =>
          Files.createDirectories(repository.resolve(phase).getParent)
          Files.writeString(repository.resolve(phase), "# Fixture requirements\n")
          Files.writeString(repository.resolve(checklist), "- [ ] requirement: Preserve the fixture output\n")
          val additions = Vector(phase, checklist) ++
            (if (previousChecks) Vector("project/LabelledTests.scala", admissionSource) else Vector.empty)
          take(_run_setup_command_(git ++ Vector("add", "--") ++ additions))
          take(_run_setup_command_(git ++ Vector("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
            "commit", "--only", "-m", "Add fixture requirements", "--") ++ additions))
          session = episode.start()
          episode.complete(episode.advance(session), "First accepted value\n", "strategy-reconstruction-first")
          val firstReview = episode.advance(session)
          val accepted = episode.review(firstReview, "accept", "strategy-reconstruction-first-review")
          episode.authorizeReviewed(firstReview, accepted, "strategy-reconstruction-first-authority")
          val work = episode.advance(session)
          work.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
          episode.complete(work, "Current staged value\n", "strategy-reconstruction-second")
          if (previousChecks) {
            val oldReview = episode.advance(session)
            oldReview.work.map(_.kind) shouldBe Some("ReviewStep")
            val record = episode.current(session)
            val oldSource = record.history.filter(_.causation.value == "ordered-validation:check-intent-0").last.revision.value - 1
            val original = episode.native.retained(session, oldSource.toString, "validation").get
            original.payload.selected.map(_.identity) shouldBe Vector("compile", admission.identity)
            original.payload.receipts.last.sbt.get.admissionCases.get should not be empty
            val pending = GoalPhaseNativeValidation.Check("later-compile", 3, WorkflowSbtValidation.Kind.Compile)
            val initial = original.payload.copy(sourceRevision = (record.revision.value + 10).toString,
              selected = original.payload.selected :+ pending, receipts = Vector.empty, outcome = None,
              compilerEvidence = Vector.empty)
            val carried = take(GoalPhaseNativeValidation.reconstructionPrefixC(original, initial))
            carried.receipts shouldBe original.payload.receipts
            GoalPhaseNativeValidation.mayRunCheck(carried.receipts, carried.selected, 2) shouldBe true
            take(GoalPhaseNativeValidation.reconstructionPrefixC(original, initial.copy(
              selected = initial.selected.updated(1, admission.copy(testScope = Some("full")))))).receipts shouldBe
              original.payload.receipts.take(1)
            episode.review(oldReview, "accept", "strategy-reconstruction-second-review")
          }
          earlierExecutions = review_executions(root)
          val changed = _recovery_plan.copy(revision = "current-requirements",
            steps = _recovery_plan.steps.updated(1, _recovery_plan.steps(1).copy(purpose = "Retain the revised output boundary")))
          val proposal = GoalPhasePlanRevision.Proposal("strategy-reconstruction", "1", "Clarify the current Step output", changed)
          val input = V.GoalPhaseDevelopmentReconstructionInput(session, phase, checklist,
            GoalPhaseNativeMetadata.record(proposal.asJson), "Use the actual current fixture requirements")
          episode.native.invoke[V.GoalPhaseAdvanceResult](GoalPhaseDevelopmentReconstruction.operation,
            List(org.goldenport.protocol.Property("input", input.toRecord(), None))).condition shouldBe Some("phase.InspectCandidate")
        }
        When("the candidate is retained before the invocation is interrupted and the same Session resumes")
        review_episode(root, acknowledgement = Some(point =>
          if (point == "goal-candidate-observed") org.goldenport.Consequence.stateConflict("Fixture interruption after candidate capture")
          else org.goldenport.Consequence.unit)) { episode =>
          val interrupted = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
          interrupted.isSuccess shouldBe false
          interrupted.toString should include ("retained intent is not replayed: goal-candidate-observed")
          previous = Some(episode.current(session))
          previous.get.currentProgression.map(_.value) shouldBe Some("phase.Validation")
          candidate = Some(episode.observation())
          episode.native.prepare(call => RepositorySyncManagedGitObservation.indexTreeC(call.core)
            .map(tree => { candidateTree = Some(tree); () }))
          review_executions(root) shouldBe earlierExecutions
        }
        Then("the normal public operations retain the candidate and use fresh designs before one validation and review")
        review_episode(root) { episode =>
          def advance() = episode.native.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
            NativeWorkflowOperationInputFixture.advance(session))
          def revision = episode.current(session).revision
          val phaseReady = advance()
          val pendingPhase = revision
          advance().controlSummary shouldBe phaseReady.controlSummary
          revision shouldBe pendingPhase
          val input = phaseReady.controlSummary.get
          val claim = V.GoalPhaseStrategicClaimInput(session, input.getString("strategyReference").get,
            input.getString("sourceRevision").get, input.getString("pendingRevision").get,
            input.getString("attemptIdentity").get, "strategy-fixture-caller")
          Files.writeString(repository.resolve("value.txt"), "Changed after candidate capture\n")
          val refused = episode.native.call("claimGoalPhaseStrategicAttempt",
            List(org.goldenport.protocol.Property("input", claim, None)))
          refused.isSuccess shouldBe false
          revision shouldBe pendingPhase
          Files.writeString(repository.resolve("value.txt"), "Current staged value\n")
          GoalPhaseStrategyCallerFixture.adopt(root, "phase", phaseReady)(episode.native.call)
          val stepReady = advance()
          stepReady.controlSummary.flatMap(_.getString("stepIdentity")) shouldBe Some("step-2")
          review_executions(root) shouldBe earlierExecutions
          episode.observation() shouldBe candidate.get
          GoalPhaseStrategyCallerFixture.adopt(root, "step", stepReady)(episode.native.call)
        }
        // A changed program invalidates only its own check, so the compile success is still carried.
        if (changedProgram) {
          replacedProgram = true
          // The carried compile result is saved, and the remaining check has not started.
          review_episode(root, acknowledgement = Some(point =>
            if (point == "goal-checks-carried") Consequence.stateConflict("Fixture interruption after the checks were carried")
            else Consequence.unit)) { episode =>
            episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)).isSuccess shouldBe false
            episode.current(session).history.last.causation.value should startWith (GoalPhaseNativeValidation.reconstructionReuseCause)
          }
          replacedCompile = true
          review_episode(root) { episode =>
            val before = episode.current(session)
            val refused = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
            refused.isSuccess shouldBe false
            refused.toString should include ("Reconstructed validation program changed or is unavailable for compile")
            episode.current(session).history shouldBe before.history
            review_executions(root) shouldBe earlierExecutions
          }
          // Only the original program lets the remaining check start.
          replacedCompile = false
        }
        review_episode(root) { episode =>
          def advance() = episode.native.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
            NativeWorkflowOperationInputFixture.advance(session))
          val review = advance()
          review.work.map(_.kind) shouldBe Some("ReviewStep")
          review.work.flatMap(_.candidate).map(_.head) shouldBe Some(candidate.get.head)
          review.work.flatMap(_.candidate).map(_.tree) shouldBe candidateTree
          review.work.get.completed.size shouldBe 1
          episode.current(session).history.take(previous.get.history.size) shouldBe previous.get.history
          val expectedExecutions = earlierExecutions.size + (if (previousChecks && !changedProgram) 0 else 1)
          review_executions(root).size shouldBe expectedExecutions
          val associations = episode.current(session).history.count(
            _.causation.value.startsWith(GoalPhaseNativeValidation.reconstructionReuseCause))
          associations shouldBe (if (previousChecks) 1 else 0)
          advance().issuedWorkContext shouldBe review.issuedWorkContext
          review_executions(root).size shouldBe expectedExecutions
        }
      }
    }

  "The ordinary next-Step design and implementation" should {
    "require disjoint planning changes before admitting new dated journal entries" in {
      val blob = Some(take(GitObjectId.parseC("a" * 40)))
      def add(path: String): GitTreeChange =
        GitTreeChange("000000", "100644", None, blob, "A", take(GitPath.parseC(path)))
      val planning = add("docs/phase/phase-future.md")
      val journal = add("docs/journal/2026/12/2026-12-15-session-reconstruction.md")
      def allowed(changes: Vector[GitTreeChange], protectedPaths: Vector[String] = Vector.empty,
        acceptedPredecessor: Boolean = true): Boolean =
        GoalPhaseRepairPlanningContinuation.planningChangesAllowed(changes, protectedPaths, acceptedPredecessor)

      allowed(Vector(planning, journal)) shouldBe true
      allowed(Vector(journal)) shouldBe false
      allowed(Vector(planning, journal), acceptedPredecessor = false) shouldBe false
      allowed(Vector(planning, journal), Vector("docs/journal/2026")) shouldBe false
      allowed(Vector(planning, journal), Vector(planning.path.value)) shouldBe false
      Vector(
        journal.copy(status = "M", oldMode = "100644", oldBlob = blob),
        journal.copy(newMode = "120000"),
        journal.copy(newMode = "100755"),
        add("docs/journal/2026/11/2026-12-15-session-reconstruction.md"),
        add("docs/journal/2026/12/notes.md"),
        add("docs/unrelated.md"),
        add("src/Other.scala"),
        add("project/build.properties")
      ).foreach(change => allowed(Vector(planning, journal, change)) shouldBe false)
    }

    "admit verified regular source changes outside protected paths and refuse unclassified changes" in {
      Given("an ordinary code edit, an addition, and a deletion between accepted Steps")
      val oldblob = Some(take(GitObjectId.parseC("a" * 40)))
      val newblob = Some(take(GitObjectId.parseC("b" * 40)))
      val path = take(GitPath.parseC("src/other/runtime.scala"))
      val modified = GitTreeChange("100644", "100644", oldblob, newblob, "M", path)
      val added = modified.copy(oldMode = "000000", oldBlob = None, status = "A")
      val deleted = modified.copy(newMode = "000000", newBlob = None, status = "D")
      When("the verifier checks the actual delta against earlier ownership and selected documents")
      val protectedpaths = Vector("src/accepted", "docs/phase/current.md")
      val allowed = Vector(modified, added, deleted).map(change =>
        take(GoalPhaseRepairPlanningContinuation.protectedSourceChangesC(Vector(change), protectedpaths)))
      val protectedchanges = Vector(
        modified.copy(path = take(GitPath.parseC("src/accepted/runtime.scala"))),
        modified.copy(path = take(GitPath.parseC("docs/phase/current.md"))),
        modified.copy(path = take(GitPath.parseC("src/accepted"))))
      val refused = Vector(
        modified.copy(newMode = "120000"),
        modified.copy(newMode = "160000"),
        modified.copy(newBlob = oldblob),
        modified.copy(status = "R100"))
      Then("only complete disjoint regular-file changes can be carried to the next design")
      allowed shouldBe Vector.fill(3)(Vector.empty)
      take(GoalPhaseRepairPlanningContinuation.protectedSourceChangesC(protectedchanges, protectedpaths)) shouldBe protectedchanges
      refused.foreach(change =>
        GoalPhaseRepairPlanningContinuation.protectedSourceChangesC(Vector(change), protectedpaths).isSuccess shouldBe false)
    }

    "admit only disjoint same-mode gitlink and executable modifications in accepted predecessor history" in {
      Given("gitlink and executable modifications with distinct retained Git object IDs")
      val oldobject = Some(take(GitObjectId.parseC("a" * 40)))
      val newobject = Some(take(GitObjectId.parseC("b" * 40)))
      val gitlink = GitTreeChange("160000", "160000", oldobject, newobject, "M",
        take(GitPath.parseC("references/guide")))
      val executable = GitTreeChange("100755", "100755", oldobject, newobject, "M",
        take(GitPath.parseC("tools/check.sh")))
      val protectedpaths = Vector("src/accepted", "docs/phase/current.md")
      val document = GitTreeChange("100644", "100644", oldobject, newobject, "M",
        take(GitPath.parseC("docs/phase/current.md")))

      When("the accepted predecessor verifier classifies the rows alongside a protected document edit")
      val classified = GoalPhaseRepairPlanningContinuation.protectedPredecessorChangesC(
        Vector(gitlink, executable, document), protectedpaths)

      Then("the protected document still requires assessment")
      take(classified) shouldBe Vector(document)

      When("a path overlaps protected inputs or a Git entry lacks proof of a same-mode modification")
      val refused = Vector(
        gitlink -> Vector("references"),
        gitlink -> Vector("references/guide"),
        executable -> Vector("tools/check.sh/detail"),
        gitlink.copy(oldMode = "000000", oldBlob = None, status = "A") -> protectedpaths,
        gitlink.copy(newMode = "000000", newBlob = None, status = "D") -> protectedpaths,
        executable.copy(newMode = "100644") -> protectedpaths,
        gitlink.copy(newMode = "120000", status = "T") -> protectedpaths,
        gitlink.copy(oldMode = "120000", newMode = "120000") -> protectedpaths,
        executable.copy(newBlob = None) -> protectedpaths,
        gitlink.copy(newBlob = oldobject) -> protectedpaths)

      Then("the strict verifier reports those entries as unsupported")
      refused.foreach { (change, paths) =>
        val result = GoalPhaseRepairPlanningContinuation.protectedPredecessorChangesC(Vector(change), paths)
        result.isSuccess shouldBe false
        result.toString should include ("Intervening commit has an unsupported source change: " + change.path.value)
      }
      GoalPhaseRepairPlanningContinuation.protectedSourceChangesC(Vector(gitlink), protectedpaths).isSuccess shouldBe false
      GoalPhaseRepairPlanningContinuation.protectedSourceChangesC(Vector(executable), protectedpaths).isSuccess shouldBe false
    }

    "admit only the retained document Plan revision across an accepted Step's Git gap" in {
      Given("a Phase document committed after adoption to record the next Plan revision")
      val plan = O.Plan("fixture-plan", "1", "fixture-phase", "fixture-repository", Vector(
        O.Step("first", "Record prior work", Vector("src/one.scala"), Vector.empty, Vector("compile")),
        O.Step("second", "Complete current work", Vector("src/two.scala"), Vector("first"), Vector("compile")),
        O.Step("third", "Design the next work", Vector("src/three.scala"), Vector("second"), Vector("compile"))
      ), Vector("compile"))
      val source = GoalPhaseDocumentSource.Source("plans/current.md", "plans/checklist.md")
      val bindings = plan.steps.map(step => GoalPhaseDocumentPlan.Binding(step.identity, Vector(step.identity)))
      val documents = GoalPhaseDocumentSource.Bound(source, bindings,
        plan.steps.map(step => GoalPhaseDocumentPlan.Item(step.identity, step.purpose, false)))
      val revised = plan.copy(revision = "2", steps = plan.steps.updated(1,
        plan.steps(1).copy(ownedPaths = plan.steps(1).ownedPaths :+ "build.sbt")))
      val adoption = GoalPhaseRepairPlanningContinuation.retainedDocumentRevision(plan, revised,
        Some(documents), Some(documents), 20L).get
      def _document_(selected: O.Plan, items: Vector[GoalPhaseDocumentPlan.Binding] = bindings): String =
        "# Phase\n\n```sm-workflow-plan\n" + Json.obj(
          "schemaVersion" -> Json.fromString("sm-workflow.phase-plan.v1"),
          "plan" -> selected.asJson,
          "bindings" -> Json.fromValues(items.map(row => Json.obj(
            "step" -> Json.fromString(row.step), "items" -> row.items.asJson)))).spaces2 + "\n```\n"
      val change = GitTreeChange("100644", "100644", Some(take(GitObjectId.parseC("a" * 40))),
        Some(take(GitObjectId.parseC("b" * 40))), "M", take(GitPath.parseC(source.phasePath)))
      val before = _document_(plan)
      val after = _document_(revised)
      val protectedpaths = Vector(source.phasePath, source.checklistPath, "src/two.scala")
      def _observed_(files: Vector[GitTreeChange], oldtext: String, newtext: String,
        retained: Vector[GoalPhaseRepairPlanningContinuation.AdoptedDocumentRevision] = Vector(adoption)) =
        take(GoalPhaseRepairPlanningContinuation.adoptedDocumentChangeC(files, retained, oldtext, newtext))

      When("the Git change is compared with the same Session's recorded transition")
      val accepted = _observed_(Vector(change), before, after)

      Then("only the exact Plan materialization is admitted at the protected boundary")
      accepted shouldBe Some(20L)
      take(GoalPhaseRepairPlanningContinuation.protectedSourceChangesC(Vector(change), protectedpaths)) shouldBe Vector(change)
      _observed_(Vector(change), before, after, Vector.empty) shouldBe None
      _observed_(Vector(change), before, after, Vector(adoption, adoption.copy(adoptedAt = 21L))) shouldBe None
      _observed_(Vector(change), _document_(plan.copy(revision = "0")), after) shouldBe None
      _observed_(Vector(change), before, _document_(revised.copy(repairLimit = 9), bindings)) shouldBe None
      _observed_(Vector(change), before, _document_(revised, bindings.reverse)) shouldBe None
      _observed_(Vector(change), before, after + "Unadopted prose\n") shouldBe None
      _observed_(Vector(change.copy(newMode = "100755")), before, after) shouldBe None
      Vector(source.checklistPath, "src/two.scala").foreach { path =>
        val extra = change.copy(path = take(GitPath.parseC(path)))
        _observed_(Vector(change, extra), before, after) shouldBe None
        _observed_(Vector(extra), before, after) shouldBe None
      }
      GoalPhaseRepairPlanningContinuation.retainedDocumentRevision(plan, revised, Some(documents),
        Some(documents.copy(items = Vector.empty)), 20L) shouldBe None
    }

    "admit a prose edit of a Phase document that an accepted Step owns and keep its Plan and checklist protected" in {
      Given("a Phase document with prose around an optional Plan block")
      val change = GitTreeChange("100644", "100644", Some(take(GitObjectId.parseC("a" * 40))),
        Some(take(GitObjectId.parseC("b" * 40))), "M", take(GitPath.parseC("docs/phase/phase-36.md")))
      val block = "```sm-workflow-plan\n{\"plan\": 1}\n```\n"
      def _admitted_(files: Vector[GitTreeChange], before: String, after: String): Boolean =
        GoalPhaseRepairPlanningContinuation.phaseNarrativeChange(files, before, after)
      When("prose is edited before or after the block")
      val prose = Prop.forAll(Gen.alphaNumStr, Gen.alphaNumStr, Gen.oneOf("", block)) { (head, tail, plan) =>
        _admitted_(Vector(change), "# Phase\n" + plan + "End\n",
          "# Phase\n" + head + "\n" + plan + "End\n" + tail + "\n")
      }
      Then("the edit is admitted with the block present or absent")
      Test.check(Test.Parameters.default, prose).passed shouldBe true
      And("a changed, added, removed, repeated or unclosed block is refused")
      Vector(
        block -> block.replace("1", "2"),
        "" -> block,
        block -> "",
        block -> (block + block),
        (block + block) -> (block + block),
        block -> "```sm-workflow-plan\n{\"plan\": 1}\n"
      ).foreach { (before, after) =>
        _admitted_(Vector(change), "# Phase\n" + before, "# Phase\n" + after) shouldBe false
      }
      And("the checklist, other files, file modes, additions and mixed commits are refused")
      Vector("docs/phase/phase-36-checklist.md", "docs/phase/README.md", "docs/spec/current.md", "src/one.scala").foreach { path =>
        val other = change.copy(path = take(GitPath.parseC(path)))
        _admitted_(Vector(other), "Before\n", "After\n") shouldBe false
        _admitted_(Vector(change, other), "Before\n", "After\n") shouldBe false
      }
      _admitted_(Vector(change.copy(newMode = "100755")), "Before\n", "After\n") shouldBe false
      _admitted_(Vector(change.copy(oldMode = "000000", oldBlob = None, status = "A")), "", "After\n") shouldBe false
    }

    "admit disjoint and narrative changes and qualify protected predecessor history without replaying prior work" in {
      Vector("compatibility", "compatibility-checkpoint", "planning", "code", "protected", "narrative", "checklist").foreach { scenario => new GoalPhaseStepReviewRequestFixture {
        override protected def recoveryStrategyFixture: Boolean = true
        private val _compatibility = scenario == "compatibility" || scenario == "compatibility-checkpoint"
        private val _checkpoint_only_path = "docs/checkpoint-only.md"
        private val _checkpoint_paths = if (scenario == "compatibility-checkpoint") Vector(_checkpoint_only_path) else Vector.empty
        private val _closing_ordinal = if (scenario == "code") 3 else 1
        private def _documents: Vector[String] =
          if (Set("narrative", "checklist")(scenario))
            Vector("docs/phase/phase-current.md", "docs/phase/phase-current-checklist.md")
          else Vector.empty
        override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
          val host = super.recoveryHost(root)
          host.copy(goal = host.goal.copy(candidatePaths = host.goal.candidatePaths ++ _documents ++ _checkpoint_paths))
        }
        override protected def _recovery_plan: O.Plan = {
          val selected = super._recovery_plan
          val steps = if (scenario == "code")
            selected.steps :+ selected.steps.last.copy(identity = "step-4", dependencies = selected.steps.map(_.identity))
          else selected.steps.take(2)
          val documented = steps.updated(0, steps.head.copy(ownedPaths = steps.head.ownedPaths ++ _documents))
          selected.copy(steps = documented.map(step =>
            step.copy(actionPolicy = None, ownedPaths = step.ownedPaths ++ _checkpoint_paths)))
        }
        Given("a native Phase with an already adopted design and typed Git and Compile")
        val root = new_review_root("strategy-history-" + scenario)
        val repository = root.resolve("repository")
        val git = Vector("-C", repository.toString)
        val gitlink = "references/guide"
        val executable = "tools/check.sh"
        var session = ""
        var reviewed = Option.empty[V.GoalPhaseAdvanceResult]
        var frontier = Option.empty[org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord]
        var acceptedref = ""
        var parent = Option.empty[O.Snapshot]
        var firstimpact = Option.empty[String]
        var earlier = Vector.empty[(String, String)]
        var closedhead = Option.empty[String]
        def _commit_input_(inputs: (String, String)*): Unit = {
          inputs.foreach { (path, content) =>
            val file = repository.resolve(path)
            Files.createDirectories(file.getParent)
            Files.writeString(file, content)
          }
          val paths = inputs.map(_._1).toVector
          take(_run_setup_command_(Vector("-C", repository.toString, "add", "--") ++ paths))
          take(_run_setup_command_(Vector("-C", repository.toString, "-c", "user.name=Fixture",
            "-c", "user.email=fixture@example.invalid", "commit", "--only", "-m", "Commit independent input", "--") ++ paths))
        }
        def _merge_input_(branch: String, input: (String, String)): Unit = {
          val git = Vector("-C", repository.toString)
          take(_run_setup_command_(git ++ Vector("switch", "-c", "independent-input")))
          _commit_input_(input)
          take(_run_setup_command_(git ++ Vector("switch", branch)))
          _commit_input_("docs/unrelated-first-parent.md" -> "First parent\n")
          _commit_input_("docs/unrelated-first-parent.md" -> "First parent advanced\n")
          // The imported parent has the shorter ancestry path. The design
          // must still check the delta applied to the actual first parent.
          take(_run_setup_command_(git ++ Vector("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
            "merge", "--no-ff", "-m", "Integrate independent input", "independent-input")))
        }
        def _qualify_successor_(episode: ReviewEpisode, historical: V.GoalPhaseProtectedHistoryReviewDescriptionResult,
          ready: V.GoalPhaseAdvanceResult): V.GoalPhaseAdvanceResult = {
          import GoalPhaseProtectedHistoryReview as History
          import StandaloneFixExecution as Fix
          import StandaloneFixExecution.given
          import WorkflowInstancePersistence.*
          import WorkflowSbtValidation as Sbt

          val target = io.circe.parser.decode[History.Target](take(historical.target.toJsonStringC)).toOption.get
          val original = io.circe.parser.decode[Fix.Input](historical.reviewInput).toOption.get
          val compile = GoalPhaseNativeValidation.Check("compile", 1, Sbt.Kind.Compile)
          val suite = Sbt.TestOnlySuites(Vector("fixture.ImpactSpec"))
          val focused = GoalPhaseNativeValidation.Check("test-only", 2, Sbt.Kind.TestOnly, testOnlySuites = Some(suite))
          def _candidate_(snapshot: O.Snapshot) = Fix.Candidate(snapshot.head, snapshot.tree, Vector.empty, "")
          def _receipt_(check: GoalPhaseNativeValidation.Check, exit: Int) = {
            val output = if (exit == 0) "" else "[error] The fixture could not start on the original source\n"
            def _capture_(value: String) = {
              val bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
              ProcessExecutionCapture(bytes, bytes.size.toLong, false)
            }
            val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(exit), _capture_(output), _capture_(""),
              Vector.empty, 7L, "fixture-protected-test")
            val selection = Option.when(exit == 0 && check.kind == Sbt.Kind.TestOnly)(
              Sbt.Selection(check.testOnlySuites.get.classes, 1, 1L))
            RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(exit), output, "",
              Some(Sbt.Facts(check.kind, if (exit == 0) Sbt.Outcome.Succeeded else Sbt.Outcome.Failed, selection, None)),
              processObservation = Some(process))
          }
          def _storage_c_(id: String, core: org.goldenport.cncf.action.ActionCall.Core) = for {
            definition <- StandaloneFixRuntimeCatalog.loadC()
            context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(id))
            storage <- WorkflowComponentStorage.bindC(ComponentCreate(core.component.get.subsystem.get, ComponentOrigin.Builtin),
              SmWorkflowComponent.componentId, _configuration_, Vector(definition), _collection_("instances"), _collection_("continuations"))
          } yield (definition, context, storage)
          def _seed_(id: String, state: Fix.State, basehead: String, completed: Boolean): InstanceRecord = {
            val native = StandaloneFixNativeRun
            val payload = BoundedWorkRuntime.Payload(state, target.root, target.branch, basehead)
            var record = Option.empty[InstanceRecord]
            episode.native.prepare(call => for {
              selected <- _storage_c_(id, call.core)
              (definition, context, storage) = selected
              instances <- storage.bindInstancesC()(using context)
              initial <- InstanceRecord(InstanceIdentity(id), definition, initialRevision, Lifecycle.NotStarted, None,
                CorrelationReference("protected-history-fixture"), CausationReference("fixture-start"), None, None, None, Vector.empty).validateC
              _ <- instances.createC(initial)(using context)
              active <- instances.appendC(initial.identity, initial.revision, native.history(initial, "fixture-seed"))(using context)
              writer <- storage.bindMechanicalC(native.advanceOperation, native.stateCodec)
              revision = active.revision.next.value
              key = WorkflowMechanicalTransition.Reference(s"$id:standalone-state:$revision", "1")
              saved <- writer.executeC(WorkflowMechanicalTransition.Intent(_configuration_, key, active, active.revision,
                native.history(active, s"standalone-state:$revision", completed), TypedValue(native.stateCodec.typeIdentity, payload)),
                ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using context)
            } yield { record = Some(saved.receipt.next); () })
            record.get
          }

          Given("the original clean protected candidate has a stopped native review with Compile success and TestOnly failure")
          val initial = take(Fix.candidateC(take(Fix.startC(original, target.participant, Vector(compile, focused))), _candidate_(target.candidate)))
          val compiled = take(Fix.observedC(take(Fix.intentC(initial)), _receipt_(compile, 0)))
          val failed = take(Fix.observedC(take(Fix.intentC(compiled)), _receipt_(focused, 1)))
          val originalreview = "fixture-protected-failed-review"
          val human = take(Fix.completedC(Fix.Work(originalreview, "1", "Repair", failed),
            Fix.Result("decision-needed", "Fixture prerequisite needs separate authorization", Vector.empty,
              original.conditions.map(Fix.Condition(_, false, "Original TestOnly failed")), Vector("Review the test compatibility prerequisite")),
            ContextReference("fixture-protected-repair-diagnosis", "1")))
          human.stage shouldBe "Human"
          val prior = _seed_(originalreview, human, target.candidate.head, false)

          When("one clean direct child commit changes only the approved test compatibility fixture")
          val fixturepath = "src/test/scala/CompatibilityFixture.scala"
          _commit_input_(fixturepath -> "object CompatibilityFixture\n")
          val current = episode.observation()
          val successor = O.Snapshot(current.head, current.tree)
          val requested = V.GoalPhaseProtectedHistoryCompatibilityInput(originalreview, prior.revision.value.toString,
            successor.head, successor.tree, NonEmptyVector.one(fixturepath))
          val request = V.GoalPhaseProtectedHistoryReviewDescriptionInput(session, Some(requested))
          val before = episode.current(session)

          When("the prior review has an incomplete result or no retained exact TestOnly suite")
          val failedreceipt = human.receipts.last
          val process = failedreceipt.processObservation.get
          val truncated = failedreceipt.copy(termination = "output-limit-exceeded", exitCode = None,
            sbt = failedreceipt.sbt.map(_.copy(outcome = Sbt.Outcome.Incomplete)),
            processObservation = Some(process.copy(
              termination = ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout),
              stdout = process.stdout.copy(truncated = true))))
          val incomplete = failedreceipt.copy(termination = "timed-out", exitCode = None,
            sbt = failedreceipt.sbt.map(_.copy(outcome = Sbt.Outcome.Incomplete)),
            processObservation = Some(process.copy(termination = ProcessExecutionTermination.TimedOut)))
          val invalidreviews = Vector(
            "truncated" -> human.copy(receipts = compiled.receipts :+ truncated),
            "incomplete" -> human.copy(receipts = compiled.receipts :+ incomplete),
            "missing-suite" -> human.copy(selected = Vector(compile, focused.copy(testOnlySuites = None))))
          invalidreviews.foreach { (label, state) =>
            val id = s"fixture-protected-$label-review"
            val invalid = _seed_(id, state, target.candidate.head, false)
            val choice = requested.copy(priorReviewSessionId = id, priorReviewRevision = invalid.revision.value.toString)
            episode.call(History.describeOperation, request.copy(compatibility = Some(choice)).toRecord()).isSuccess shouldBe false
          }

          Then("only an exact successor description can use the actual terminal failure")
          episode.current(session).history shouldBe before.history
          episode.call(History.describeOperation, request.copy(compatibility = None).toRecord()).isSuccess shouldBe false
          Vector(requested.copy(priorReviewRevision = prior.revision.next.value.toString),
            requested.copy(priorReviewSessionId = "absent-protected-review"),
            requested.copy(successorTree = "f" * 40),
            requested.copy(paths = NonEmptyVector.one("src/test/scala/Unrelated.scala"))).foreach { incompatible =>
            episode.call(History.describeOperation, request.copy(compatibility = Some(incompatible)).toRecord()).isSuccess shouldBe false
          }
          val described = episode.native.invoke[V.GoalPhaseProtectedHistoryReviewDescriptionResult](History.describeOperation,
            List(Property("input", request.toRecord(), None)))
          val revised = io.circe.parser.decode[History.Target](take(described.target.toJsonStringC)).toOption.get
          val reviewinput = io.circe.parser.decode[Fix.Input](described.reviewInput).toOption.get

          Then("the new review input retains the original history and pins the exact successor and required suite")
          revised.copy(compatibility = None) shouldBe target
          revised.reviewCandidate shouldBe successor
          revised.reviewPaths.toSet shouldBe (target.paths :+ fixturepath).toSet
          revised.successorReference should not be empty
          reviewinput.ownedPaths.toSet shouldBe revised.reviewPaths.toSet
          reviewinput.sourceReferences.toSet shouldBe (Vector(target.reference) ++ revised.successorReference).toSet
          reviewinput.checks shouldBe Vector(focused.identity)
          reviewinput.kind shouldBe Fix.compatibilityReviewKind
          reviewinput.conditions.take(original.conditions.size) shouldBe original.conditions
          reviewinput.reviewRequired shouldBe true
          val binding = Fix.CompatibilityReview(successor.head, successor.tree,
            Vector(Fix.CompatibilityCheck(focused.identity, focused.workspaceIdentity, Some("fixture-protected-test"), suite.classes)))
          reviewinput.compatibilityReview shouldBe Some(binding)

          val started = take(Fix.candidateC(take(Fix.startC(reviewinput, target.participant, Vector(focused))), _candidate_(successor)))
          val checked = take(Fix.observedC(take(Fix.intentC(started)), _receipt_(focused, 0)))
          val review = take(Fix.assessC(checked))
          val reviewresult = Fix.Result("accept", "Assess retained protected history and successor compatibility", Vector.empty,
            reviewinput.conditions.map(Fix.Condition(_, true, "Checked against the exact selected successor")), Vector.empty)
          val reviewid = "fixture-protected-successor-review"
          val accepted = take(Fix.completedC(Fix.Work(reviewid, "1", "Review", review), reviewresult,
            ContextReference("fixture-protected-successor-result", "1")))
          _seed_(reviewid, accepted, successor.head, true)
          val wrong = "fixture-protected-crossed-review"
          _seed_(wrong, accepted.copy(priorReviewCandidate = Some(_candidate_(target.candidate))), successor.head, true)
          val wrongsuite = "fixture-protected-changed-suite-review"
          val other = focused.copy(testOnlySuites = Some(Sbt.TestOnlySuites(Vector("fixture.OtherSpec"))))
          val otherbinding = binding.copy(checks = Vector(Fix.CompatibilityCheck(other.identity,
            other.workspaceIdentity, Some("fixture-protected-test"), other.testOnlySuites.get.classes)))
          val otherinput = reviewinput.copy(compatibilityReview = Some(otherbinding))
          val otherstarted = take(Fix.candidateC(take(Fix.startC(otherinput, target.participant, Vector(other))),
            _candidate_(successor)))
          val otherchecked = take(Fix.observedC(take(Fix.intentC(otherstarted)), _receipt_(other, 0)))
          val otherreview = take(Fix.assessC(otherchecked))
          val otheraccepted = take(Fix.completedC(Fix.Work(wrongsuite, "1", "Review", otherreview), reviewresult,
            ContextReference("fixture-protected-crossed-suite-result", "1")))
          _seed_(wrongsuite, otheraccepted,
            successor.head, true)

          When("public Adopt is submitted against the original Human, crossed reviews, and the exact successor review")
          val adoption = V.GoalPhaseProtectedHistoryReviewAdoptionInput(session, reviewid, Some(requested))
          Vector(originalreview, wrong, wrongsuite).foreach { id =>
            episode.call(History.adoptionOperation, adoption.copy(reviewSessionId = id).toRecord()).isSuccess shouldBe false
            episode.current(session).history shouldBe before.history
          }
          take(episode.call(History.adoptionOperation, adoption.toRecord()))
          val saved = episode.current(session)
          saved.history.take(before.history.size) shouldBe before.history
          saved.history.size shouldBe (before.history.size + 1)
          episode.call(History.adoptionOperation, adoption.toRecord())
          episode.current(session).history shouldBe saved.history
          episode.native.prepare(call => for {
            stored <- _storage_c_(originalreview, call.core)
            (_, context, storage) = stored
            instances <- storage.bindInstancesC()(using context)
            retained <- instances.loadC(prior.identity)(using context)
            payload <- StandaloneFixNativeRun.loadPayloadC(storage, originalreview, prior.revision.value,
              call.core.copy(executionContext = context))
          } yield {
            val actual = retained.get
            actual.identity shouldBe prior.identity
            actual.definition.workflowIdentity shouldBe prior.definition.workflowIdentity
            actual.definition.workflowRevision shouldBe prior.definition.workflowRevision
            actual.history shouldBe prior.history
            payload.state shouldBe human
            ()
          })

          Then("ordinary Advance renews the advisory design at the successor and allows one ImplementStep")
          val refreshed = episode.native.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
          refreshed.controlSummary.flatMap(_.getString("stepIdentity")) shouldBe Some("step-2")
          refreshed.controlSummary should not be (ready.controlSummary)
          refreshed.work shouldBe None
          GoalPhaseStrategyCallerFixture.adopt(root, "step", refreshed)(episode.native.call)
          val next = episode.advance(session)
          next.sessionId shouldBe session
          next.work.map(_.kind) shouldBe Some("ImplementStep")
          next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
          next.work.map(_.originalBase) shouldBe reviewed.flatMap(_.work).map(_.originalBase)
          next.work.map(_.selectedPlan) shouldBe reviewed.flatMap(_.work).map(_.selectedPlan)
          next.work.get.completed.last.review shouldBe Some(acceptedref)
          next.work.get.completed.last.commit.identity shouldBe target.candidate.head
          next.work.flatMap(_.candidate).map(value => O.Snapshot(value.head, value.tree)) shouldBe Some(successor)
          next.repairProgress.map(progress => progress.automaticCount -> progress.ordinaryCount) shouldBe Some(0 -> 0)
          episode.observation().head shouldBe successor.head
          val issued = next.issuedWorkContext.get
          var retainedwork = Option.empty[V.WorkflowRetainedWorkReference]
          episode.native.prepare { call =>
            retainedwork = WorkflowRetainedWork.confirmedC(issued, call.core).toOption
            Consequence.unit
          }
          val summary = Json.obj("root" -> root.toString.asJson, "sessionId" -> session.asJson,
            "componentInstance" -> episode.native.component.core.instanceId.canonicalKey.asJson,
            "continuationId" -> issued.continuationId.asJson, "expectedRevision" -> issued.expectedRevision.asJson,
            "retainedWork" -> retainedwork.map(reference => io.circe.parser.parse(take(reference.toRecord().toJsonStringC)).toOption.get).asJson,
            "successorHead" -> successor.head.asJson, "successorTree" -> successor.tree.asJson,
            "childCheckReceiptsAreFixtureModeled" -> true.asJson, "phaseCompileExecutions" -> review_executions(root).asJson,
            "priorChecks" -> compiled.receipts.map(_.identity).asJson, "successorChecks" -> checked.receipts.map(_.identity).asJson)
          Files.writeString(root.resolve("qualified-compatibility-episode.json"), summary.spaces2)
          next
        }
        review_episode(root, initialize = true) { episode =>
          if (Set("narrative", "checklist")(scenario))
            _commit_input_("docs/phase/phase-current.md" -> "# Current Phase\n",
              "docs/phase/phase-current-checklist.md" -> "- [ ] item: Pending work\n")
          if (scenario == "code") {
            val initial = episode.observation().head
            Files.createDirectories(repository.resolve(gitlink))
            val script = repository.resolve(executable)
            Files.createDirectories(script.getParent)
            Files.writeString(script, "#!/bin/sh\n# Initial fixture script\n")
            script.toFile.setExecutable(true, false) shouldBe true
            take(_run_setup_command_(git ++ Vector("update-index", "--add", "--cacheinfo", s"160000,$initial,$gitlink")))
            take(_run_setup_command_(git ++ Vector("add", "--chmod=+x", "--", executable)))
            take(_run_setup_command_(git ++ Vector("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
              "commit", "-m", "Establish independent Git entries")))
          }
          session = episode.start()
          (1 until _closing_ordinal).foreach { ordinal =>
            val issued = episode.advance(session)
            issued.work.flatMap(_.stepIdentity) shouldBe Some("step-" + ordinal)
            episode.complete(issued, s"Accepted Step $ordinal output\n", s"strategy-history-implementation-$ordinal")
            val review = episode.advance(session)
            val reference = episode.review(review, "accept", s"strategy-history-review-$ordinal")
            episode.authorizeReviewed(review, reference, s"strategy-history-authority-$ordinal")
          }
          val work = episode.advance(session)
          work.work.flatMap(_.stepIdentity) shouldBe Some("step-" + _closing_ordinal)
          earlier = work.work.get.completed.map(step => step.step -> step.commit.identity)
          earlier.size shouldBe (_closing_ordinal - 1)
          if (scenario == "planning") {
            _commit_input_("docs/phase/README.md" -> "# Roadmap\n",
              "docs/journal/2026/12/2026-12-15-delegate-task-runtime-orchestration.md" -> "# Runtime orchestration\n",
              "docs/journal/2026/12/2026-12-15-session-reconstruction.md" -> "# Session reconstruction\n")
            _commit_input_("docs/phase/phase-future.md" -> "# Future Phase\n")
          } else if (scenario == "code") {
            When("an intervening commit updates the independent gitlink and executable after the accepted prefix")
            val before = episode.observation()
            Files.writeString(repository.resolve(executable), "#!/bin/sh\n# Updated fixture script\n")
            take(_run_setup_command_(git ++ Vector("update-index", "--cacheinfo", s"160000,${before.head},$gitlink")))
            take(_run_setup_command_(git ++ Vector("add", "--chmod=+x", "--", executable)))
            take(_run_setup_command_(git ++ Vector("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
              "commit", "-m", "Update independent Git entries")))
            val after = episode.observation()

            Then("the typed tree delta records both as same-mode modifications with distinct object IDs")
            episode.native.prepare(call => for {
              oldtree <- GitObjectId.parseC(before.tree)
              newtree <- GitObjectId.parseC(after.tree)
              delta <- WorkflowManagedProcessExecution.executeGitC(call.core, GitOperation.TreeChanges(oldtree, newtree)).flatMap(_.valueC)
            } yield {
              delta.map(change => (change.path.value, change.status, change.oldMode, change.newMode)).toSet shouldBe
                Set((gitlink, "M", "160000", "160000"), (executable, "M", "100755", "100755"))
              delta.forall(change => change.oldBlob.nonEmpty && change.newBlob.nonEmpty && change.oldBlob != change.newBlob) shouldBe true
              ()
            })
            val source = "src/main/scala/CompileConsumer.scala"
            _merge_input_(episode.observation().branch,
              source -> (Files.readString(repository.resolve(source)) + "\n// Separate code change\n"))
          } else if (scenario == "narrative") {
            _commit_input_("docs/phase/phase-current.md" -> "# Current Phase\n\nWork added later.\n")
          } else if (scenario == "checklist") {
            _commit_input_("docs/phase/phase-current-checklist.md" -> "- [x] item: Pending work\n")
          } else {
            _commit_input_("value.txt" -> "First intervening committed change in the selected Step\n")
            firstimpact = Some(episode.observation().head)
            _merge_input_(episode.observation().branch, "value.txt" -> "Intervening committed change in the selected Step\n")
          }
          val intervening = episode.observation()
          parent = Some(O.Snapshot(intervening.head, intervening.tree))
          episode.complete(work, "Reviewed Step output\n", "strategy-planning-implementation")
          val review = episode.advance(session)
          review.work.map(_.kind) shouldBe Some("ReviewStep")
          review.work.flatMap(_.candidate).map(_.head) shouldBe Some(intervening.head)
          val reference = episode.review(review, "accept", "strategy-planning-independent-review")
          acceptedref = reference.identity
          episode.authorizeReviewed(review, reference, "strategy-planning-step-authority", parent)
          reviewed = Some(review)
          frontier = Some(episode.current(session))
        }
        val executions = review_executions(root)
        When("a new runtime closes the reviewed Step and advances the existing Session")
        var implementation = Option.empty[V.GoalPhaseAdvanceResult]
        if (scenario == "code") review_episode(root, acknowledgement = Some(point =>
          if (point == "goal-step-commit-recorded:step-3")
            org.goldenport.Consequence.stateConflict("Fixture interruption after the closed Step was saved")
          else org.goldenport.Consequence.unit)) { episode =>
          val stopped = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
          stopped.isSuccess shouldBe false
          stopped.toString should include ("goal-step-commit-recorded:step-3")
          val closed = episode.observation()
          closedhead = Some(closed.head)
          val retained = episode.current(session)
          val git = Vector("-C", repository.toString)
          take(_run_setup_command_(git ++ Vector("replace", parent.get.head, earlier.last._2)))
          try {
            val mismatch = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
            mismatch.isSuccess shouldBe false
            mismatch.toString should include ("Git replacements")
            episode.current(session).history shouldBe retained.history
          } finally take(_run_setup_command_(git ++ Vector("replace", "-d", parent.get.head)))
          episode.observation().head shouldBe closed.head
        }
        review_episode(root) { episode =>
          if (!_compatibility && !Set("protected", "checklist")(scenario)) {
            val ready = episode.native.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
              NativeWorkflowOperationInputFixture.advance(session))
            val nextstep = "step-" + (_closing_ordinal + 1)
            ready.controlSummary.flatMap(_.getString("stepIdentity")) shouldBe Some(nextstep)
            val issued = episode.current(session)
            val repeated = episode.native.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
              NativeWorkflowOperationInputFixture.advance(session))
            repeated.controlSummary shouldBe ready.controlSummary
            episode.current(session).history shouldBe issued.history
            if (scenario == "planning") {
              val git = Vector("-C", repository.toString)
              val original = reviewed.get.work.get.originalBase.head
              take(_run_setup_command_(git ++ Vector("replace", parent.get.head, original)))
              try GoalPhaseStrategyCallerFixture.adopt(root, "step", ready)(episode.native.call)
              finally take(_run_setup_command_(git ++ Vector("replace", "-d", parent.get.head)))
            } else GoalPhaseStrategyCallerFixture.adopt(root, "step", ready)(episode.native.call)
            val next = episode.advance(session)
            next.work.map(_.kind) shouldBe Some("ImplementStep")
            next.work.flatMap(_.stepIdentity) shouldBe Some(nextstep)
            val completed = next.work.get.completed
            completed.dropRight(1).map(step => step.step -> step.commit.identity) shouldBe earlier
            completed.size shouldBe _closing_ordinal
            completed.last.commit.parent shouldBe parent.get.head
            completed.last.commit.tree shouldBe reviewed.get.work.flatMap(_.candidate).get.tree
            completed.last.review shouldBe Some(acceptedref)
            episode.observation().head shouldBe completed.last.commit.identity
            closedhead.foreach(identity => completed.last.commit.identity shouldBe identity)
            implementation = Some(next)
          } else {
            val ready = episode.native.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
              NativeWorkflowOperationInputFixture.advance(session))
            ready.controlSummary.flatMap(_.getString("stepIdentity")) shouldBe Some("step-2")
            ready.message should include ("Protected predecessor changes still require qualification before implementation")
            ready.work shouldBe None
            GoalPhaseStrategyCallerFixture.adopt(root, "step", ready)(episode.native.call)
            val admitted = episode.current(session)
            val head = episode.observation().head
            val rejected = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
            rejected.isSuccess shouldBe false
            rejected.toString should include ("Intervening commit changes a protected Step or document path: " +
              (if (scenario == "checklist") "docs/phase/phase-current-checklist.md" else "value.txt"))
            episode.current(session).history shouldBe admitted.history
            episode.observation().head shouldBe head
            val protectedreview = Option.when(_compatibility || scenario == "protected") {
              rejected.toString should include ("Found 1 affected paths across 2 intervening commits")
              rejected.toString should include (s"first affected commit ${firstimpact.get}")

              val describeinput = V.GoalPhaseProtectedHistoryReviewDescriptionInput(session, None).toRecord()
              val original = episode.native.invoke[V.GoalPhaseProtectedHistoryReviewDescriptionResult](
                GoalPhaseProtectedHistoryReview.describeOperation, List(Property("input", describeinput, None)))
              val described = if (scenario == "protected") {
                val originaltarget = io.circe.parser.decode[GoalPhaseProtectedHistoryReview.Target](
                  take(original.target.toJsonStringC)).toOption.get
                originaltarget.candidate.head shouldBe head
                _commit_input_("build.sbt" -> "version := \"0.5.12-SNAPSHOT\"\n")
                val descendant = episode.observation()
                val untracked = repository.resolve("temporary-note.txt")
                Files.createFile(untracked)
                try {
                  val dirty = episode.call(GoalPhaseProtectedHistoryReview.describeOperation, describeinput)
                  dirty.isSuccess shouldBe false
                  dirty.toString should include ("requires a clean committed checkout")
                } finally Files.delete(untracked)
                val selected = episode.native.invoke[V.GoalPhaseProtectedHistoryReviewDescriptionResult](
                  GoalPhaseProtectedHistoryReview.describeOperation, List(Property("input", describeinput, None)))
                val target = io.circe.parser.decode[GoalPhaseProtectedHistoryReview.Target](
                  take(selected.target.toJsonStringC)).toOption.get
                target.candidate shouldBe O.Snapshot(descendant.head, descendant.tree)
                target.effects shouldBe originaltarget.effects
                target.reference shouldBe originaltarget.reference
                target.reviewRequestIdentity should not be originaltarget.reviewRequestIdentity
                val acceptedcontent = Files.readString(repository.resolve("value.txt"))
                _commit_input_("value.txt" -> "Protected history changes again\n")
                _commit_input_("value.txt" -> acceptedcontent)
                try {
                  val changed = episode.call(GoalPhaseProtectedHistoryReview.describeOperation, describeinput)
                  changed.isSuccess shouldBe false
                  changed.toString should include ("continuation changes a protected path: value.txt")
                } finally take(_run_setup_command_(Vector("-C", repository.toString, "reset", "--hard", descendant.head)))
                selected
              } else original
              val review = io.circe.parser.parse(described.reviewInput).toOption.get.hcursor
              review.get[Vector[String]]("ownedPaths").toOption shouldBe Some(Vector("value.txt"))
              review.get[Boolean]("reviewRequired").toOption shouldBe Some(true)
              val unrelated = V.GoalPhaseProtectedHistoryReviewAdoptionInput(session, session, None)
              val refused = episode.call(GoalPhaseProtectedHistoryReview.adoptionOperation, unrelated.toRecord())
              refused.isSuccess shouldBe false
              refused.toString should include ("requires a distinct native StandaloneFix Session")
              episode.current(session).history shouldBe admitted.history
              described
            }

            if (_compatibility) implementation = Some(_qualify_successor_(episode, protectedreview.get, ready))
            if (scenario == "protected") {
              val described = protectedreview.get
              val review = io.circe.parser.parse(described.reviewInput).toOption.get.hcursor
              import StandaloneFixExecution as Fix
              import WorkflowSbtValidation as Sbt
              val target = io.circe.parser.decode[GoalPhaseProtectedHistoryReview.Target](
                take(described.target.toJsonStringC)).toOption.get
              review.get[String]("requestIdentity").toOption shouldBe Some(target.reviewRequestIdentity)
              review.downField("sourceReferences").focus.flatMap(_.asArray).map(_.size) shouldBe Some(1)
              val conditions = review.get[Vector[String]]("conditions").toOption.get
              val input = Fix.Input(target.plan.repository, target.reviewRequestIdentity,
                target.objective, target.paths, Vector("compile", "test-only"), conditions, Vector(target.reference),
                reviewRequired = true, scalaLint = "off", repairLimit = 1)
              val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, Sbt.Kind.Compile),
                GoalPhaseNativeValidation.Check("test-only", 2, Sbt.Kind.TestOnly))
              val candidate = Fix.Candidate(target.candidate.head, target.candidate.tree, Vector.empty, "")
              val initial = take(Fix.candidateC(take(Fix.startC(input, target.participant, checks)), candidate))
              val observed = checks.foldLeft(initial) { (state, check) =>
                val selection = Option.when(check.kind == Sbt.Kind.TestOnly)(Sbt.Selection(Vector("fixture.ImpactSpec"), 1, 1L))
                val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(0), "", "",
                  Some(Sbt.Facts(check.kind, Sbt.Outcome.Succeeded, selection, None)))
                take(Fix.observedC(take(Fix.intentC(state)), receipt))
              }
              val reviewstate = take(Fix.assessC(observed))
              val result = Fix.Result("accept", "Assess the protected history on the same candidate", Vector.empty,
                conditions.map(Fix.Condition(_, true, "Checked against the actual selected candidate")), Vector.empty)
              val reference = org.goldenport.cncf.workflow.ContextReference("fixture-review-result", "1")
              val accepted = take(Fix.completedC(Fix.Work("fixture-independent-review", "1", "Review", reviewstate),
                result, reference))
              val payload = BoundedWorkRuntime.Payload(accepted, target.root, target.branch, candidate.head)
              val qualified = take(GoalPhaseProtectedHistoryReview.qualifyC(target, "fixture-independent-review", 2, payload))
              qualified.resultIdentity shouldBe reference.identity
              val stepindex = target.plan.steps.indexWhere(_.identity == target.step)
              val planstep = target.plan.steps(stepindex)
              val inventory = target.plan.copy(revision = target.plan.revision + "-inventory",
                steps = target.plan.steps.updated(stepindex, planstep.copy(ownedPaths = planstep.ownedPaths :+ "extra.txt")))
              GoalPhaseProtectedHistoryReview.appliesToPlan(qualified.target, inventory) shouldBe true
              GoalPhaseProtectedHistoryReview.appliesToPlan(qualified.target, inventory.copy(
                steps = inventory.steps.updated(stepindex, inventory.steps(stepindex).copy(purpose = "Changed purpose")))) shouldBe false
              GoalPhaseProtectedHistoryReview.qualifyC(target.copy(revision = target.revision + 1),
                "fixture-independent-review", 2, payload).isSuccess shouldBe false
              GoalPhaseProtectedHistoryReview.qualifyC(target, "fixture-independent-review", 2,
                payload.copy(state = accepted.copy(reviewReference = None))).isSuccess shouldBe false
              val legacyinput = input.copy(requestIdentity = "protected-history-" + ("a" * 64),
                sourceReferences = input.sourceReferences :+ reference.copy(identity = "sha256:" + ("a" * 64)))
              take(GoalPhaseProtectedHistoryReview.qualifyC(target, "fixture-independent-review", 2,
                payload.copy(state = accepted.copy(input = legacyinput)))) shouldBe qualified
              GoalPhaseProtectedHistoryReview.qualifyC(target, "fixture-independent-review", 2,
                payload.copy(state = accepted.copy(priorReviewCandidate = Some(candidate.copy(tree = "f" * 40))))).isSuccess shouldBe false

              When("ordinary Advance opens a qualification persisted by the legacy writer")
              import GoalPhaseProtectedHistoryReview as History
              val legacywriter = new WorkflowResultJsonV1.PayloadCodec[History.Qualification] {
                val typeIdentity = History.codec.typeIdentity
                def encode(value: History.Qualification): Json =
                  History.codec.encode(value).mapObject(_.add("resultDigest", Json.fromString("a" * 64)))
                def decode(value: Json): Either[String, History.Qualification] = History.codec.decode(value)
              }
              History.codec.encode(qualified).hcursor.downField("resultDigest").succeeded shouldBe false
              episode.native.prepare(call => for {
                storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
                  SmWorkflowComponent.componentId, _configuration_, Vector(admitted.definition), _collection_("instances"), _collection_("continuations"))
                writer <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, legacywriter)
                key = WorkflowMechanicalTransition.Reference(s"$session:${History.cause}:${admitted.revision.value}", "1")
                _ <- writer.executeC(WorkflowMechanicalTransition.Intent(_configuration_, key, admitted, admitted.revision,
                  GoalPhaseNativeRun.history(admitted, "phase.Implementation", History.cause), TypedValue(legacywriter.typeIdentity, qualified)),
                  ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using call.executionContext)
              } yield ())
              val next = episode.advance(session)
              Then("the same Session retains its earlier acceptance and issues the adopted Step")
              next.sessionId shouldBe session
              next.work.map(_.kind) shouldBe Some("ImplementStep")
              next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
              next.work.get.completed.last.review shouldBe Some(acceptedref)
              implementation = Some(next)
            }
          }
          episode.current(session).history.take(frontier.get.history.size) shouldBe frontier.get.history
          review_executions(root) shouldBe executions
        }
        Then("re-entry returns the same work, with the same accepted predecessor and no additional checks")
        implementation.foreach { issued =>
          val fixturepath = "src/test/scala/CompatibilityFixture.scala"
          val fixture = repository.resolve(fixturepath)
          var dirtyaftercapture = false
          var dirtyafterclosure = false
          review_episode(root, acknowledgement = Some(point => {
            if (dirtyaftercapture && point == "goal-candidate-observed")
              Files.writeString(fixture, "object ChangedAfterCandidateCapture\n")
            if (dirtyafterclosure && point == "goal-step-commit-recorded:step-2")
              Files.writeString(fixture, "object ChangedAfterStepClosure\n")
            Consequence.unit
          })) { episode =>
            episode.advance(session) shouldBe issued
            review_executions(root) shouldBe executions

            if (_compatibility) {
              Given("the issued implementation and another clean descendant of its qualified compatibility successor")
              val successorhead = issued.work.flatMap(_.candidate).get.head
              val originalhead = issued.work.get.completed.last.commit.identity
              _commit_input_("docs/another-implementation-base.md" -> "# Independent fixture change\n")
              val alternatehead = episode.observation().head
              val issuance = episode.current(session)
              val result = V.GoalPhaseWorkResult("completed", "Specification-owned compatible successor implementation", Vector.empty,
                None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
              val reference = V.WorkflowArtifactReference("fixture-protected-implementation-completion", "1")
              val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("fixture-worker"), None, None)
              val submit = List(Property("sessionId", issued.submitSessionId.get, None),
                Property("result", result.toRecord(), None), Property("resultReference", reference.toRecord(), None),
                Property("executionEvidence", evidence.toRecord(), None))
              def _switch_(identity: String): Unit = {
                take(_run_setup_command_(git ++ Vector("switch", "-C", "main", identity)))
                episode.observation().head shouldBe identity
              }

              When("the implementation is submitted with either the original HEAD or a clean checkpoint")
              Vector(originalhead -> "accepted Step tip", alternatehead -> "pending Step work").foreach { (head, reason) =>
                _switch_(head)
                val refused = episode.native.call(issued.submitOperation.get, submit)
                refused.isSuccess shouldBe false
                refused.toString should include (reason)
                episode.current(session).history shouldBe issuance.history
              }

              Given("the retained compatible fixture and an overlapping implementation edit")
              _switch_(successorhead)
              val fixturebytes = Files.readString(fixture)
              val valuefile = repository.resolve("value.txt")
              val originaltext = Files.readString(valuefile).trim
              val implementationtext = "Compatibility-qualified Step implementation"
              Files.writeString(valuefile, implementationtext + "\n")
              Files.writeString(fixture, "object DirtyCompatibilityFixture\n")
              val dirty = episode.native.call(issued.submitOperation.get, submit)
              dirty.isSuccess shouldBe false
              dirty.toString should include ("unchanged fixture paths")
              episode.current(session).history shouldBe issuance.history
              Files.writeString(fixture, fixturebytes)
              episode.native.invoke[V.GoalPhaseWorkSubmissionResult](issued.submitOperation.get, submit).accepted shouldBe true
              val submitted = episode.current(session)
              submitted.history.take(issuance.history.size) shouldBe issuance.history
              submitted.currentProgression.map(_.value) shouldBe Some("phase.InspectCandidate")

              When("ordinary Advance sees unauthorized committed changes after the accepted submission")
              _switch_(alternatehead)
              val workspace = episode.observation()
              val refused = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
              Then("it refuses the unowned checkpoint before staging or checking")
              refused.isSuccess shouldBe false
              refused.toString should include ("unowned or qualified fixture changes")
              episode.current(session).history shouldBe submitted.history
              episode.observation() shouldBe workspace
              review_executions(root) shouldBe executions

              _switch_(successorhead)
              if (scenario == "compatibility-checkpoint") {
                When("a linear checkpoint history changes and then restores the qualified fixture")
                _commit_input_(fixturepath -> "object ChangedCompatibilityFixture\n")
                _commit_input_(fixturepath -> fixturebytes)
                val reverted = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
                Then("the original fixture bytes at HEAD do not excuse the intervening fixture changes")
                reverted.isSuccess shouldBe false
                reverted.toString should include ("unowned or qualified fixture changes")
                episode.current(session).history shouldBe submitted.history
                review_executions(root) shouldBe executions

                _switch_(successorhead)
                _commit_input_("value.txt" -> "Intermediate text on the overlapping Step path\n",
                  _checkpoint_only_path -> "# Checkpoint-only Step contribution\n")
                Files.writeString(valuefile, implementationtext + "\n")
              }

              When("ordinary Advance validates the same accepted implementation on its eligible source")
              val observed = episode.observation()
              val actualparent = O.Snapshot(observed.head, observed.tree)
              if (scenario == "compatibility-checkpoint") {
                Given("the qualified fixture changes immediately after the candidate receipt is saved")
                dirtyaftercapture = true
                try {
                  val rejected = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
                  Then("the captured candidate remains recorded and no selected check uses the dirty fixture")
                  rejected.isSuccess shouldBe false
                  rejected.toString should include ("unchanged qualified fixture paths")
                  episode.current(session).currentProgression.map(_.value) shouldBe Some("phase.Validation")
                  review_executions(root) shouldBe executions
                } finally {
                  dirtyaftercapture = false
                  Files.writeString(fixture, fixturebytes)
                }
              }
              val review = episode.advance(session)
              Then("independent review receives the net Step change with the actual commit parent")
              review.sessionId shouldBe session
              review.work.map(_.kind) shouldBe Some("ReviewStep")
              review.work.get.candidate.get.head shouldBe actualparent.head
              review.work.get.completed shouldBe issued.work.get.completed
              review.work.get.review.get.changedPaths shouldBe (_checkpoint_paths :+ "value.txt")
              val diff = review.work.get.review.get.diff
              diff should include ("-" + originaltext)
              diff should include ("+" + implementationtext)
              diff should not include "Intermediate text on the overlapping Step path"
              diff should not include fixturepath
              review_executions(root).size shouldBe executions.size + 1
              val reviewing = episode.current(session)
              val replayedreview = episode.advance(session)
              replayedreview.sessionId shouldBe review.sessionId
              replayedreview.issuedWorkContext shouldBe review.issuedWorkContext
              replayedreview.work shouldBe review.work
              episode.current(session).history shouldBe reviewing.history
              review_executions(root).size shouldBe executions.size + 1

              if (scenario == "compatibility-checkpoint") {
                review.work.get.review.get.diff should include ("Checkpoint-only Step contribution")
                episode.observation().dirty.map(_.path).filter(path =>
                  path == "value.txt" || path == _checkpoint_only_path) shouldBe Vector("value.txt")
                When("ordinary closure accepts that checked Step and requests Phase review")
                val accepted = episode.review(review, "accept", "fixture-protected-checkpoint-review")
                episode.authorizeReviewed(review, accepted, "fixture-protected-checkpoint-close", Some(actualparent))
                Given("the qualified fixture changes just after the mixed Step commit is recorded")
                dirtyafterclosure = true
                val closedhead = try {
                  val rejected = episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
                  Then("the Step commit is retained and the dirty fixture blocks the first Phase check")
                  rejected.isSuccess shouldBe false
                  rejected.toString should include ("unchanged qualified fixture paths")
                  episode.current(session).currentProgression.map(_.value) shouldBe Some("phase.PhaseInspection")
                  review_executions(root).size shouldBe executions.size + 1
                  episode.observation().head
                } finally {
                  dirtyafterclosure = false
                  Files.writeString(fixture, fixturebytes)
                }
                When("ordinary Advance continues after the fixture bytes are restored")
                val phase = episode.advance(session)
                Then("the actual Step commit retains the checkpoint parent and Phase review excludes the qualified fixture")
                episode.observation().head shouldBe closedhead
                phase.work.map(_.kind) shouldBe Some("ReviewPhase")
                phase.work.get.completed.take(1) shouldBe issued.work.get.completed
                phase.work.get.completed.last.commit.parent shouldBe actualparent.head
                phase.work.get.review.get.diff should include (implementationtext)
                phase.work.get.review.get.diff should include ("Checkpoint-only Step contribution")
                phase.work.get.review.get.diff should not include "Intermediate text on the overlapping Step path"
                phase.work.get.review.get.diff should not include fixturepath
                val phaserecord = episode.current(session)
                val replayedphase = episode.advance(session)
                replayedphase.sessionId shouldBe phase.sessionId
                replayedphase.issuedWorkContext shouldBe phase.issuedWorkContext
                replayedphase.work shouldBe phase.work
                episode.current(session).history shouldBe phaserecord.history
                review_executions(root).size shouldBe executions.size + 2
              }
            }
          }
        }
      }}
    }
  }
}
