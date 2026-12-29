package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.Files
import org.goldenport.protocol.Property
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.NativeHumanDecisionPreparation
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhasePlanRevision as R

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseDeferredPlanningResumeSpec extends AnyWordSpec with GoalPhaseValidationRecoveryOperationFixture {
  override protected def recoveryStrategyFixture: Boolean = true

  "A saved Plan decision" should {
    "remain paused after Defer and reopen as one unanswered question only on explicit same-session resumption" in {
      for (choice <- Vector("Defer", "Cancel")) {
        val root = freshRecoveryRoot("resume-plan-" + choice.toLowerCase(java.util.Locale.ROOT))
        var id = ""
        var deferred = ""
        var original = Option.empty[V.GoalPhaseAdvanceResult]
        withRecoveryEpisode(root, initialize = true) { episode =>
          id = episode.start().sessionId
          val work = episode.advance(id)
          withClue(work.message) { work.work.map(_.kind) shouldBe Some("ImplementStep") }
          val plan = _recovery_plan
          val revised = plan.copy(revision = "2", steps = plan.steps.map(_.copy(purpose = "Implement the revised fixture requirement")))
          val proposal = R.Proposal("fixture-revised-plan", "1", "Preserve a separate Plan adoption decision", revised)
          val result = V.GoalPhaseWorkResult("decision-needed", "The current Step needs a revised purpose", Vector.empty,
            None, None, None, R.publicProposal(Some(proposal)), None, None, None, None,
            dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
          val properties = List(Property("sessionId", id, None), Property("result", result.toRecord(), None),
            Property("resultReference", V.WorkflowArtifactReference("fixture-plan-proposal", "1").toRecord(), None))
          episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", properties).accepted shouldBe true
          val question = episode.advance(id)
          question.kind shouldBe "Human"
          val human = question.human.get
          human.choices shouldBe Vector("AdoptPlanRevision", "RejectPlanRevision", "Defer", "Cancel")
          original = Some(question)
          val answer = V.GoalPhaseOrderedDecisionAnswer(choice, "Specification-owned paused decision")
          val reference = V.WorkflowArtifactReference("fixture-initial-" + choice, "1")
          val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None)
          episode.prepare { call => for {
            prepared <- NativeHumanDecisionPreparation.goalC(human.humanDecisionContext.get, answer, reference, evidence,
              "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
            _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
          } yield () }
          episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision", List(
            Property("sessionId", id, None), Property("answer", answer, None), Property("resultReference", reference, None),
            Property("executionEvidence", evidence, None))).accepted shouldBe true
          deferred = episode.current(id).revision.value.toString
          episode.advance(id).kind shouldBe "Wait"
        }
        withRecoveryEpisode(root) { episode =>
          val before = episode.current(id)
          val paused = episode.advance(id)
          paused.kind shouldBe "Wait"
          val properties = NativeWorkflowOperationInputFixture.advance(id)
          def _resume(revision: String) = properties :+ Property("resumeDeferredPlanning", revision, None)
          episode.call("advanceGoalPhase", _resume((deferred.toLong - 1L).toString)).isSuccess shouldBe false
          episode.call("advanceGoalPhase", _resume("0" + deferred)).isSuccess shouldBe false
          episode.current(id).revision shouldBe before.revision
          if (choice == "Defer") {
            paused.message should include("resumeDeferredPlanning to " + deferred)
            val resumed = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", _resume(deferred))
            val old = original.get.human.get
            val fresh = resumed.human.get
            resumed.sessionId shouldBe id
            resumed.kind shouldBe "Human"
            resumed.repairProgress shouldBe paused.repairProgress
            fresh.choices shouldBe old.choices
            fresh.requestingResult shouldBe old.requestingResult
            fresh.work shouldBe old.work
            fresh.humanDecisionContext should not equal old.humanDecisionContext
            val issued = episode.current(id)
            issued.history.dropRight(1) shouldBe before.history
            episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", _resume(deferred)).human shouldBe resumed.human
            episode.advance(id).human shouldBe resumed.human
            episode.current(id).revision shouldBe issued.revision
          } else {
            episode.call("advanceGoalPhase", _resume(deferred)).isSuccess shouldBe false
            episode.current(id).revision shouldBe before.revision
          }
          Files.exists(root.resolve("compile-generations.txt")) shouldBe false
        }
      }
    }
  }
}
