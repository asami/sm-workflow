/**
 * @since   Nov. 28, 2026
 * @version Nov. 28, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.syntax.*
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseWorkClassification.*
import GoalPhaseWorkClassification.given
import GoalPhaseOrderedProgression as O

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseContextAssessmentSpec extends AnyWordSpec with Matchers {
  "Issued context assessment" should {
    "retain unknown sufficiency and candidate provenance without inferring provider capability" in {
      val snapshot = O.Snapshot("a" * 40, "b" * 40)
      val plan = O.Plan("context-plan", "1", "25.4", "repo",
        Vector(O.Step("S1", "Implement", Vector("src"), Vector.empty, Vector("compile"))), Vector("compile"))
      val request = GoalPhaseNativeWork.Request("session", "1", "ImplementStep", Some("S1"), 1,
        "Implement", plan, snapshot, Vector.empty, None, None, None)
      val missing = NativeWorkflowIssuedWorkContext.contextAssessment(request)
      missing.sufficiency shouldBe ContextSufficiency.UNKNOWN
      missing.candidateHead shouldBe None
      missing.missingEvidence should contain("candidate-identity")
      missing.acquisitionSlots shouldBe 2
      missing.maxSelectionsPerSlot shouldBe 20
      val known = NativeWorkflowIssuedWorkContext.contextAssessment(request.copy(candidate = Some(snapshot)))
      known.candidateHead shouldBe Some(snapshot.head)
      known.candidateTree shouldBe Some(snapshot.tree)
      known.provenance shouldBe "issued-candidate"
      known.sufficiency shouldBe ContextSufficiency.UNKNOWN
      known.asJson.as[ContextAssessment] shouldBe Right(known)
      val actual = request.copy(candidate = Some(snapshot))
      val assessed = known.copy(sufficiency = ContextSufficiency.STATICALLY_RESOLVABLE,
        missingEvidence = Vector.empty)
      admitAssessmentC(actual, Some(assessed)).isSuccess shouldBe true
      admitAssessmentC(actual, Some(assessed.copy(candidateTree = Some("c" * 40)))).isSuccess shouldBe false
      admitAssessmentC(actual, Some(assessed.copy(provenance = "other"))).isSuccess shouldBe false
      admitAssessmentC(request, Some(missing.copy(missingEvidence = Vector.empty))).isSuccess shouldBe false
      admitAssessmentC(actual, None).isSuccess shouldBe true
      val result = GoalPhaseNativeWork.Result("completed", "done", Vector.empty, contextAssessment = Some(assessed))
      GoalPhaseNativeWork.resultCodec.decode(GoalPhaseNativeWork.resultCodec.encode(result)) shouldBe Right(result)
      GoalPhaseNativeWork.resultCodec.encode(result).hcursor.get[String]("schemaVersion").toOption shouldBe
        Some("sm-workflow.goal-phase-native-work-result.v5")
      val taxonomy = Taxonomy(Purpose.IMPLEMENTATION, ReasoningDifficulty.ROUTINE, ChangeScope.LOCAL,
        ContextBreadth.LOCAL, Acquisition.EXPLORATION, Continuity.STATELESS, Quality.ROUTINE,
        Verifiability.TESTABLE, FailureImpact.LOW, TaskForm.UNKNOWN)
      val implementation = Classification(Kind.CODING, Complexity.STANDARD, Domain.PROGRAMMING,
        Footprint.SMALL, taxonomy = Some(taxonomy))
      val review = implementation.copy(kind = Kind.REVIEW)
      val declared = plan.copy(steps = plan.steps.map(_.copy(workClassification =
        Some(Assignment(implementation, implementation, review)))))
      val exploration = NativeWorkflowIssuedWorkContext.contextAssessment(request.copy(selectedPlan = declared))
      exploration.sufficiency shouldBe ContextSufficiency.EXPLORATION_REQUIRED
      exploration.requirementProvenance shouldBe "selected-plan-taxonomy-declaration"
      exploration.missingEvidence should contain("context-sufficiency")
      val changedDifficulty = declared.copy(steps = declared.steps.map { step =>
        val assignment = step.workClassification.get
        step.copy(workClassification = Some(assignment.copy(implementation = implementation.copy(
          taxonomy = Some(taxonomy.copy(reasoningDifficulty = ReasoningDifficulty.DIFFICULT))))))
      })
      NativeWorkflowIssuedWorkContext.contextAssessment(request.copy(selectedPlan = changedDifficulty)) shouldBe exploration
    }
  }
}
