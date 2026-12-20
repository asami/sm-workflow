package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.protocol.Property
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.NativeHumanDecisionPreparation
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeWork as W
import GoalPhaseReviewFollowup as R
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseReviewTestReselectionSpec extends AnyWordSpec with GivenWhenThen with GoalPhaseValidationRecoveryOperationFixture {
  override protected def recoveryStrategyFixture: Boolean = true
  private val suite = classOf[ReselectionMixedSpec].getName
  private val other = classOf[ReselectionOtherSpec].getName
  private val _missing = classOf[ReselectionMissingSpec].getName
  private val ignored = "Mixed suite should require an optional installed reader"
  private def launches(root: Path): Int =
    Files.readString(root.resolve("sbt-executions.txt")).linesIterator.toSet.size

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val path = root.resolve("repository/build.sbt")
    if (!Files.exists(path) || !Files.readString(path).contains(suite)) {
      super._prepare_sbt_build_(root, scenario)
      val compile = Files.readString(path)
      TypedSbtHostPlanFixture.buildMetadata(root, classOf[ReselectionMixedSpec])
      val test = Files.readString(path)
      Files.writeString(path, compile + "\n" + test + s"""
        |Test / definedTests ++= (Test / definedTests).value.flatMap(test =>
        |  Seq("$other", "${_missing}").map(name =>
        |    new TestDefinition(name, test.fingerprint, true, Array(new sbt.testing.SuiteSelector))))
        |""".stripMargin)
    }
  }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val original = super.process_plan(root, scenario, goal)
    val additional = Vector(
      TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(3),
        operation = SbtOperation.TestOnly, testClasses = Vector(suite, other)),
      TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(4),
        operation = SbtOperation.TestOnly, testClasses = Vector(other)),
      TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(8),
        operation = SbtOperation.TestOnly, testClasses = Vector(_missing)))
    def rows(plan: Json, key: String) = plan.hcursor.get[Vector[Json]](key).toOption.get
    val programs = rows(original, "sbtPrograms") ++ additional.flatMap(rows(_, "sbtPrograms"))
    val grants = rows(original, "grants").map(_.mapObject(_.add("capabilities",
      Json.fromValues((rows(original, "gitPrograms") ++ programs).flatMap(_.hcursor.get[Json]("capability").toOption)))))
    original.mapObject(fields => fields.add("sbtPrograms", Json.fromValues(programs)).add("grants", Json.fromValues(grants))
      .add("workspaces", Json.fromValues(rows(original, "workspaces") ++ additional.flatMap(rows(_, "workspaces"))))
      .add("workspaceGrants", Json.fromValues(rows(original, "workspaceGrants") ++ additional.flatMap(rows(_, "workspaceGrants")))))
  }

  private def _submit_(episode: RecoveryEpisode, id: String, result: W.Result, identity: String): Unit = {
    var retained = Option.empty[WorkflowInteraction[W.Request, Nothing]]
    episode.prepare(call => call.goalWorkC(InstanceIdentity(id)).map(value => { retained = Some(value); () }))
    val work = retained.get
    val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]].request
    val reference = ContextReference(identity, "1")
    val reviewer = "fixture-independent-reviewer"
    val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
      order.context.snapshot, TypedValue(W.resultCodec.typeIdentity, result), reference, Vector.empty,
      ExecutionEvidence(Vector(reference), Some(reviewer)))
    episode.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, order.input.get.value, completion)
      .flatMap(binding => call.evidenceC(NativeExternalEvidence.Purpose.GoalReview,
        ThreeWorkflowExternalEvidencePorts.key(identity, "1"), reference, reviewer, binding)))
    val wire = io.circe.parser.parse(take(NativeWorkflowOperationInputFixture.goalWorkResult(result).toRecord().toJsonStringC)).toOption.get
    val raw = result.reviewFollowup.fold(wire)(value => wire.mapObject(_.add("reviewFollowup", value.asJson)))
    episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
      Property("sessionId", id, None), Property("result", GoalPhaseNativeMetadata.record(raw), None),
      Property("resultReference", V.WorkflowArtifactReference(identity, "1"), None),
      Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(identity, "1")),
        Some(reviewer), None, None), None))).accepted shouldBe true
  }

  "An authenticated Step TestOnly reselection" should {
    "replace only the named canceled case and reuse the required validation after restart" in {
      val root = freshRecoveryRoot("review-test-reselection")
      var id = ""
      var original = Option.empty[GoalPhaseNativeValidation.Saved]
      withRecoveryEpisode(root, initialize = true) { episode =>
        id = episode.start().sessionId
        episode.submitImplementation(episode.advance(id)).accepted shouldBe true
        episode.advance(id).work.map(_.kind) shouldBe Some("ReviewStep")
        _submit_(episode, id, W.Result("decision-needed", "Need supplementary tests", Vector.empty,
          reviewFollowup = Some(R.Request("test-only", Some(Vector(suite, other))))), "review-awaits-optional-test")
        val stopped = episode.advance(id)
        stopped.kind shouldBe "Wait"
        val decision = episode.current(id)
        val source = decision.history.find(_.causation.value.startsWith(R.causePrefix)).get.revision.value.toString
        val failed = episode.retained(id, source, "validation").get
        original = Some(failed)
        failed.payload.outcome shouldBe Some("failed")
        failed.payload.receipts.last.sbt.flatMap(_.reason) shouldBe Some("FailedTests")
        failed.payload.receipts.last.exitCode shouldBe Some(0)
        launches(root) shouldBe 2

        def properties(name: String, tree: String) = NativeWorkflowOperationInputFixture.advance(id) :+
          Property("reviewTestReselection", Json.obj("sourceRevision" -> source.toLong.asJson,
            "completedRevision" -> decision.revision.value.asJson, "suite" -> suite.asJson,
            "head" -> failed.payload.candidate.head.asJson, "tree" -> tree.asJson,
            "excludedCase" -> name.asJson, "reason" -> "Explicitly exclude the unrelated installed reader opt-in".asJson).noSpaces, None)
        episode.call("advanceGoalPhase", properties("Mixed suite should keep the first case", failed.payload.candidate.tree)).isSuccess shouldBe false
        episode.call("advanceGoalPhase", properties(ignored, "0" * 40)).isSuccess shouldBe false
        episode.current(id).history shouldBe decision.history
        val input = properties(ignored, failed.payload.candidate.tree)
        episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", input).kind shouldBe "Wait"
        episode.call("advanceGoalPhase", input).isSuccess shouldBe false
        launches(root) shouldBe 2
      }

      withRecoveryEpisode(root) { episode =>
        val next = episode.advance(id)
        withClue(next.message) { next.work.map(_.kind) shouldBe Some("ReviewStep") }
        val source = episode.current(id).history.find(_.causation.value.startsWith(GoalPhaseReviewTestReselection.causePrefix)).get
        val fresh = episode.retained(id, source.revision.value.toString, "validation").get.payload
        val failed = original.get
        fresh.outcome shouldBe Some("passed")
        fresh.candidate shouldBe failed.payload.candidate
        fresh.receipts.take(failed.payload.receipts.size - 1) shouldBe failed.payload.receipts.dropRight(1)
        fresh.receipts.drop(1).flatMap(_.sbt.flatMap(_.selection).map(_.testClasses)) shouldBe
          Vector(Vector(other), Vector(suite), Vector(suite))
        fresh.receipts.takeRight(2).flatMap(_.sbt.flatMap(_.selection).map(_.testsRun)) shouldBe Vector(1L, 1L)
        val unchanged = episode.retained(id, failed.payload.sourceRevision, "validation").get
        unchanged.record.history shouldBe failed.record.history
        unchanged.payload shouldBe failed.payload
        launches(root) shouldBe 5
        episode.advance(id).issuedWorkContext shouldBe next.issuedWorkContext
        launches(root) shouldBe 5

        Given("the independent re-review has an incomplete verdict and the successful reselection remains current")
        _submit_(episode, id, W.Result("decision-needed", "Need a registered cross-workflow qualification", Vector.empty),
          "reselected-review-needs-more-evidence")
        val question = episode.advance(id)
        question.kind shouldBe "Human"
        def select(name: String) = NativeWorkflowOperationInputFixture.advance(id) :+
          Property("reviewFollowupSuite", name, None)
        episode.call("advanceGoalPhase", select(_missing)).isSuccess shouldBe false
        val answer = V.GoalPhaseOrderedDecisionAnswer("ResumeAssignedWork", "Run the missing qualification for this candidate")
        val reference = V.WorkflowArtifactReference("reselected-review-resumed", "1")
        val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None)
        episode.prepare { call => for {
          prepared <- NativeHumanDecisionPreparation.goalC(question.human.get.humanDecisionContext.get, answer,
            reference, evidence, "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
          _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
        } yield () }
        episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision",
          List(Property("sessionId", id, None), Property("answer", answer, None), Property("resultReference", reference, None),
            Property("executionEvidence", evidence, None))).accepted shouldBe true
        When("the participant selects one new registered suite before assigning another reviewer")
        episode.call("advanceGoalPhase", select(other)).isSuccess shouldBe false
        episode.call("advanceGoalPhase", select("example.UnregisteredSpec")).isSuccess shouldBe false
        val revision = episode.current(id).revision
        Files.writeString(root.resolve("repository/value.txt"), "Changed after review\n")
        episode.call("advanceGoalPhase", select(_missing)).isSuccess shouldBe false
        episode.current(id).revision shouldBe revision
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        val selected = episode.call("advanceGoalPhase", select(_missing))
        withClue(selected.toString) { selected.isSuccess shouldBe true }
        episode.call("advanceGoalPhase", select(_missing)).isSuccess shouldBe false
        launches(root) shouldBe 5
      }

      withRecoveryEpisode(root) { episode =>
        Then("only the new suite runs and ordinary Advance issues one independent review after restart")
        val review = episode.advance(id)
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        val history = episode.current(id).history.filter(_.causation.value.startsWith(R.causePrefix))
        val prior = episode.retained(id, history(1).revision.value.toString, "validation").get.payload
        val current = episode.retained(id, history.last.revision.value.toString, "validation").get.payload
        current.candidate shouldBe prior.candidate
        current.outcome shouldBe Some("passed")
        current.receipts.dropRight(1) shouldBe prior.receipts
        current.receipts.last.sbt.flatMap(_.selection).get.testClasses shouldBe Vector(_missing)
        episode.retained(id, original.get.payload.sourceRevision, "validation").get.payload shouldBe original.get.payload
        episode.prepare(call => call.goalWorkC(InstanceIdentity(id)).flatMap { work => for {
          input <- NativeWorkflowOperationOutput.workInputC(work)
          encoded <- WorkflowWorkOrderJsonV1.encodeC(work, W.inputCodec)
          checks = input.review.get
          _ <- if (checks.checks.isEmpty && checks.validationProof.exists(_.checks.size == current.receipts.size) &&
              !encoded.contains("contentBase64") && GoalPhaseNativeReview.restoreChecksC(input, current.receipts).isSuccess)
            org.goldenport.Consequence.unit else GoalPhaseNativeRun.invalid("SPEC review copied the checked streams")
        } yield () })
        episode.advance(id).issuedWorkContext shouldBe review.issuedWorkContext
        launches(root) shouldBe 6
      }
    }
  }
}

@org.scalatest.DoNotDiscover
final class ReselectionMixedSpec extends AnyWordSpec {
  "Mixed suite" should {
    "require an optional installed reader" in { cancel("A separately qualified installed reader was not selected") }
    "keep the first case" in { assert(true) }
    "keep the second case" in { assert(true) }
  }
}

@org.scalatest.DoNotDiscover
final class ReselectionOtherSpec extends AnyWordSpec {
  "Other suite" should {
    "run its registered test" in { assert(true) }
  }
}

@org.scalatest.DoNotDiscover
final class ReselectionMissingSpec extends AnyWordSpec {
  "Missing qualification" should {
    "run the independently selected test" in { succeed }
  }
}
