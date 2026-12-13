/**
 * @since   Dec. 10, 2026
 * @version Dec. 13, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import SplitPhaseExplicitPartitionFixture.take
import GoalPhaseOrderedProgression as O
import GoalPhaseWorkClassification as W
import GoalPhaseStepStrategy.*

/** Pure scope/lineage evidence. Provider observations are explicitly controlled
  * fixture data; native storage and caller captures live in GoalPhaseStrategySpec.
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseStepStrategySpec extends AnyWordSpec with Matchers {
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
      Vector("Output " + s.identity), s.ownedPaths, s.dependencies, Vector.empty,
      Vector("Preserve the boundary"), s.checks, Vector("Check integration"))), Vector.empty,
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
