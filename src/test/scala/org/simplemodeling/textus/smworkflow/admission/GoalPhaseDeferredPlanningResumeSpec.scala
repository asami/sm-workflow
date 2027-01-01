package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.Files
import org.goldenport.protocol.{Property, Request}
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.{NativeHumanDecisionPreparation, NativeRemainingPlanPreparation}
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhasePlanRevision as R
import SplitPhaseExplicitPartitionFixture.take

/** Executable specification of retained planning decisions.
  * @since   Dec. 29, 2026
  * @version Dec. 30, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseDeferredPlanningResumeSpec extends AnyWordSpec with GivenWhenThen
    with GoalPhaseValidationRecoveryOperationFixture {
  override protected def recoveryStrategyFixture: Boolean = true

  "A saved Plan decision" should {
    "remain paused after Defer and reopen as one unanswered question only on explicit same-session resumption" in {
      for (choice <- Vector("Defer", "Cancel")) {
        Given(s"an issued Plan decision with the independently admitted $choice answer")
        val root = freshRecoveryRoot("resume-plan-" + choice.toLowerCase(java.util.Locale.ROOT))
        var id = ""
        var deferred = ""
        var original = Option.empty[V.GoalPhaseAdvanceResult]
        withRecoveryEpisode(root, initialize = true) { episode =>
          id = episode.start().sessionId
          val work = episode.advance(id)
          withClue(work.message) { work.work.map(_.kind) shouldBe Some("ImplementStep") }
          _submit_decision_work(episode, id, "fixture-plan-proposal", "The current Step needs a revised purpose", Some(_proposal))
          val question = episode.advance(id)
          question.kind shouldBe "Human"
          val human = question.human.get
          human.choices shouldBe Vector("AdoptPlanRevision", "RejectPlanRevision", "Defer", "Cancel")
          original = Some(question)
          _answer_pause(episode, question, choice)
          deferred = episode.current(id).revision.value.toString
          episode.advance(id).kind shouldBe "Wait"
        }
        withRecoveryEpisode(root) { episode =>
          When("the restarted runtime advances and receives stale and noncanonical reopen targets")
          val before = episode.current(id)
          val paused = episode.advance(id)
          paused.kind shouldBe "Wait"
          val properties = NativeWorkflowOperationInputFixture.advance(id)
          def _resume_(revision: String) = properties :+ Property("resumeDeferredPlanning", revision, None)
          episode.call("advanceGoalPhase", _resume_((deferred.toLong - 1L).toString)).isSuccess shouldBe false
          episode.call("advanceGoalPhase", _resume_("0" + deferred)).isSuccess shouldBe false
          Then("the invalid targets leave the suspended history untouched")
          episode.current(id).revision shouldBe before.revision
          if (choice == "Defer") {
            paused.message should include("resumeDeferredPlanning to " + deferred)
            When("the participant explicitly reopens the exact deferred question")
            val resumed = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", _resume_(deferred))
            val old = original.get.human.get
            val fresh = resumed.human.get
            Then("one new unanswered question preserves its original work and replay leaves its revision in place")
            resumed.sessionId shouldBe id
            resumed.kind shouldBe "Human"
            resumed.repairProgress shouldBe paused.repairProgress
            fresh.choices shouldBe old.choices
            fresh.requestingResult shouldBe old.requestingResult
            fresh.work shouldBe old.work
            fresh.humanDecisionContext should not equal old.humanDecisionContext
            val issued = episode.current(id)
            issued.history.dropRight(1) shouldBe before.history
            episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", _resume_(deferred)).human shouldBe resumed.human
            episode.advance(id).human shouldBe resumed.human
            episode.current(id).revision shouldBe issued.revision
          } else {
            When("the participant attempts to reopen the exact cancelled question")
            episode.call("advanceGoalPhase", _resume_(deferred)).isSuccess shouldBe false
            Then("the cancelled revision remains current")
            episode.current(id).revision shouldBe before.revision
          }
          Files.exists(root.resolve("compile-generations.txt")) shouldBe false
        }
      }
    }

    "keep a later semantic decision distinct after separate adoption supersedes its reopened Plan question" in {
      Given("an accepted Defer and the retained reference to its original issued Plan question")
      val root = freshRecoveryRoot("resume-plan-superseded")
      val proposal = _proposal
      var id = ""
      var deferred = ""
      var original = Option.empty[(V.GoalPhaseAdvanceResult, V.WorkflowRetainedWorkReference)]
      withRecoveryEpisode(root, initialize = true) { episode =>
        id = episode.start().sessionId
        episode.advance(id).work.map(_.kind) shouldBe Some("ImplementStep")
        _submit_decision_work(episode, id, "fixture-plan-proposal", "The current Step needs a revised purpose", Some(proposal))
        val question = episode.advance(id)
        episode.prepare { call =>
          WorkflowRetainedWork.confirmedDecisionC(question.toRecord(), call.core)
            .map(reference => { original = Some(question -> reference); () })
        }
        _answer_pause(episode, question, "Defer")
        deferred = episode.current(id).revision.value.toString
      }

      When("the participant reopens the Plan question and supersedes it with an independently admitted remaining Plan adoption")
      val resume = NativeWorkflowOperationInputFixture.advance(id) :+ Property("resumeDeferredPlanning", deferred, None)
      withRecoveryEpisode(root) { episode =>
        val reopened = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", resume)
        reopened.human.get.planRevision shouldBe original.get._1.human.get.planRevision
        val public = R.publicProposal(Some(proposal)).get
        val description = episode.invoke[V.GoalPhaseRemainingPlanDescriptionResult](GoalPhaseRemainingPlanAdoption.describeOperation,
          List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(id, public).toRecord(), None)))
        val reference = V.WorkflowArtifactReference("fixture-remaining-plan-adoption", "1")
        val direction = V.GoalPhaseRemainingPlanAdoptionInput(id, description.target, public,
          "Specification-owned separate remaining Plan direction", reference)
        episode.prepare { call => for {
          prepared <- NativeRemainingPlanPreparation.prepareC(description, direction, reference,
            V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None), "participant",
            "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
          _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
        } yield () }
        val pending = episode.current(id)
        def _adopt_input_(input: V.GoalPhaseRemainingPlanAdoptionInput) = List(Property("input", input.toRecord(), None))
        episode.call(GoalPhaseRemainingPlanAdoption.adoptionOperation,
          _adopt_input_(direction.copy(rationale = "Crossed rationale"))).isSuccess shouldBe false
        episode.current(id).history shouldBe pending.history
        episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation,
          _adopt_input_(direction)).accepted shouldBe true
        val adopted = episode.current(id)
        adopted.history.dropRight(1) shouldBe pending.history
        episode.call(GoalPhaseRemainingPlanAdoption.adoptionOperation, _adopt_input_(direction)).isSuccess shouldBe false
        episode.current(id).history shouldBe adopted.history
        val work = episode.advance(id).work.get
        work.kind shouldBe "ImplementStep"
        work.selectedPlan.revision shouldBe proposal.plan.revision
        _submit_decision_work(episode, id, "fixture-later-semantic-result", "A different semantic decision is needed", None)
      }

      withRecoveryEpisode(root) { episode =>
        When("the runtime restarts after receiving a later semantic result without a Plan proposal")
        val before = episode.current(id)
        episode.call("advanceGoalPhase", resume).isSuccess shouldBe false
        val current = episode.advance(id)
        Then("ordinary Advance issues one separate decision for the later result")
        current.kind shouldBe "Human"
        current.sessionId shouldBe id
        val question = current.human.get
        question.choices shouldBe Vector("ResumeAssignedWork", "Defer", "Cancel")
        question.planRevision shouldBe None
        question.requestingResult.summary shouldBe "A different semantic decision is needed"
        question.work.selectedPlan.revision shouldBe proposal.plan.revision
        val issued = episode.current(id)
        issued.history.dropRight(1) shouldBe before.history
        episode.advance(id).human shouldBe current.human
        val (first, reference) = original.get
        val response = episode.owner.executeOperationResponseInContext(Request.of(component = episode.component.name,
          service = WorkflowRetainedWork.serviceName, operation = WorkflowRetainedWork.readOperation,
          properties = List(Property("input", reference.toRecord(), None))), episode.actor)
        Then("the original question remains readable and neither the reads nor replay issue checks or change history")
        val retained = read_value[V.WorkflowRetainedWorkReadResult](take(response))
        retained.availability shouldBe "available"
        take(V.GoalPhaseAdvanceResult.createC(retained.response)).human shouldBe first.human
        episode.current(id).history shouldBe issued.history
        compileExecutions(root) shouldBe empty
      }
    }
  }

  private def _proposal: R.Proposal = {
    val plan = _recovery_plan
    val revised = plan.copy(revision = "2", steps = plan.steps.map(_.copy(purpose = "Implement the revised fixture requirement")))
    R.Proposal("fixture-revised-plan", "1", "Preserve a separate Plan adoption decision", revised)
  }

  private def _submit_decision_work(episode: RecoveryEpisode, id: String, reference: String, summary: String,
    proposal: Option[R.Proposal]): Unit = {
    val result = V.GoalPhaseWorkResult("decision-needed", summary, Vector.empty,
      None, None, None, R.publicProposal(proposal), None, None, None, None,
      dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
    val properties = List(Property("sessionId", id, None), Property("result", result.toRecord(), None),
      Property("resultReference", V.WorkflowArtifactReference(reference, "1").toRecord(), None))
    episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", properties).accepted shouldBe true
  }

  private def _answer_pause(episode: RecoveryEpisode, question: V.GoalPhaseAdvanceResult, choice: String): Unit = {
    val answer = V.GoalPhaseOrderedDecisionAnswer(choice, "Specification-owned paused decision")
    val reference = V.WorkflowArtifactReference("fixture-initial-" + choice, "1")
    val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None)
    episode.prepare { call => for {
      prepared <- NativeHumanDecisionPreparation.goalC(question.human.get.humanDecisionContext.get, answer, reference, evidence,
        "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
      _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
    } yield () }
    episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision", List(
      Property("sessionId", question.sessionId, None), Property("answer", answer, None), Property("resultReference", reference, None),
      Property("executionEvidence", evidence, None))).accepted shouldBe true
  }
}
