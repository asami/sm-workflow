package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.protocol.Property
import org.simplemodeling.textus.smworkflow.preparation.NativeHumanDecisionPreparation
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeWork as W
import GoalPhaseReviewFollowup as R
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseReviewFollowupSpec extends AnyWordSpec with GivenWhenThen with GoalPhaseValidationRecoveryOperationFixture {
  private val _suite = classOf[qualificationfixture.QualificationProductSpec].getName

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val path = root.resolve("repository/build.sbt")
    if (!Files.exists(path) || !Files.readString(path).contains(_suite)) {
      super._prepare_sbt_build_(root, scenario)
      val compile = Files.readString(path)
      TypedSbtHostPlanFixture.buildMetadata(root, classOf[qualificationfixture.QualificationProductSpec])
      val test = Files.readString(path)
      Files.writeString(path, compile + "\n" + test)
    }
  }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val original = super.process_plan(root, scenario, goal)
    val additional = TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(3),
      operation = SbtOperation.TestOnly, testClasses = Vector(_suite))
    def _rows_(plan: Json, key: String): Vector[Json] = plan.hcursor.get[Vector[Json]](key).toOption.get
    val programs = _rows_(original, "sbtPrograms") ++ _rows_(additional, "sbtPrograms")
    val grants = _rows_(original, "grants").map(_.mapObject(fields => fields.add("capabilities",
      Json.fromValues((_rows_(original, "gitPrograms") ++ programs).map(_.hcursor.downField("capability").focus.get)))))
    original.mapObject(fields => fields.add("sbtPrograms", Json.fromValues(programs)).add("grants", Json.fromValues(grants))
      .add("workspaces", Json.fromValues(_rows_(original, "workspaces") ++ _rows_(additional, "workspaces")))
      .add("workspaceGrants", Json.fromValues(_rows_(original, "workspaceGrants") ++ _rows_(additional, "workspaceGrants"))))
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

  "Review follow-up through the ordinary GoalPhase owner" should {
    "run only the missing fixed suite, retain successful checks and issue a fresh review of the same candidate" in {
      Given("a retained independent Step review of a candidate with a complete successful validation prefix")
      val root = freshRecoveryRoot("review-followup")
      var id = ""
      var source = ""
      var original = Option.empty[GoalPhaseNativeValidation.Saved]
      var issued = ""
      withRecoveryEpisode(root, initialize = true, sequential = true) { episode =>
        id = episode.start().sessionId
        episode.submitImplementation(episode.advance(id)).accepted shouldBe true
        val review = episode.advance(id)
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        take(review.issuedWorkContext.get.context.toJsonStringC) should include("reviewFollowup")
        issued = review.issuedWorkContext.get.continuationId
        source = episode.current(id).history.find(_.currentProgression.exists(_.value == "phase.Validation")).get.revision.value.toString
        original = episode.retained(id, source, "validation")
        original.get.payload.receipts.map(_.identity) shouldBe Vector("compile", "compile-second")
        compileExecutions(root).size shouldBe 2
        When("the actual independent result requests the exact additional registered suite")
        _submit_(episode, id, W.Result("decision-needed", "Need the named test execution before reviewing the complete diff",
          Vector.empty, reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))), "initial-incomplete-review")
      }
      withRecoveryEpisode(root, sequential = true) { episode =>
        val review = episode.advance(id)
        Then("native Advance appends only the targeted TestOnly effect before independently issuing the full review")
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        review.issuedWorkContext.get.continuationId should not be issued
        review.repairProgress.get.ordinaryCount shouldBe 0
        review.repairProgress.get.automaticCount shouldBe 0
        Files.readAllLines(root.resolve("sbt-executions.txt")).size shouldBe 3
        val record = episode.current(id)
        val followup = record.history.find(_.causation.value.startsWith(R.causePrefix)).get
        val current = episode.retained(id, followup.revision.value.toString, "validation").get.payload
        current.candidate shouldBe original.get.payload.candidate
        current.receipts.take(2) shouldBe original.get.payload.receipts
        current.receipts.last.sbt.flatMap(_.selection).get.testClasses shouldBe Vector(_suite)
        current.outcome shouldBe Some("passed")
        episode.retained(id, source, "validation").get.payload shouldBe original.get.payload
        episode.advance(id).issuedWorkContext shouldBe review.issuedWorkContext
        episode.current(id).revision shouldBe record.revision
        Files.readAllLines(root.resolve("sbt-executions.txt")).size shouldBe 3
      }
    }

    "continue an already answered legacy question without another Human or replay" in {
      Given("an isolated checked candidate and an actual legacy decision-needed review")
      val root = freshRecoveryRoot("legacy-review-followup")
      var id = ""
      var source = ""
      withRecoveryEpisode(root, initialize = true) { episode =>
        id = episode.start().sessionId
        episode.submitImplementation(episode.advance(id)).accepted shouldBe true
        val review = episode.advance(id)
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        source = episode.current(id).history.find(_.currentProgression.exists(_.value == "phase.Validation")).get.revision.value.toString
        _submit_(episode, id, W.Result("decision-needed", "Legacy review needs evidence", Vector.empty), "legacy-review")
        val question = episode.advance(id)
        question.kind shouldBe "Human"
        val properties = NativeWorkflowOperationInputFixture.advance(id) :+ Property("reviewFollowupSuite", _suite, None)
        episode.call("advanceGoalPhase", properties).isSuccess shouldBe false
        val answer = V.GoalPhaseOrderedDecisionAnswer("ResumeAssignedWork", "Fixture Human directs review continuation")
        val reference = V.WorkflowArtifactReference("legacy-resume-assigned-work", "1")
        val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None)
        episode.prepare { call => for {
          prepared <- NativeHumanDecisionPreparation.goalC(question.human.get.humanDecisionContext.get, answer,
            reference, evidence, "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
          _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
        } yield () }
        episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision",
          List(Property("sessionId", id, None), Property("answer", answer, None), Property("resultReference", reference, None),
            Property("executionEvidence", evidence, None))).accepted shouldBe true
        When("the owner selects the suite after the accepted answer")
        val original = episode.current(id)
        Files.writeString(root.resolve("repository/value.txt"), "Drift after the accepted review\n")
        episode.call("advanceGoalPhase", properties).isSuccess shouldBe false
        episode.current(id).revision shouldBe original.revision
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        val next = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", properties)
        next.kind shouldBe "Wait"
      }
      withRecoveryEpisode(root) { episode =>
        val review = episode.advance(id)
        Then("only the new fixed TestOnly program runs and a new independent review is issued")
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        val original = episode.retained(id, source, "validation").get.payload
        val followup = episode.current(id).history.find(_.causation.value.startsWith(R.causePrefix)).get
        val tested = episode.retained(id, followup.revision.value.toString, "validation").get.payload
        tested.candidate shouldBe original.candidate
        tested.receipts.head shouldBe original.receipts.head
        tested.receipts.last.sbt.flatMap(_.selection).get.testClasses shouldBe Vector(_suite)
        Files.readAllLines(root.resolve("sbt-executions.txt")).size shouldBe 2
      }
    }

    "refuse an unregistered, broad or incompatible program selection" in {
      Given("a named suite, one granted fixed program and a completed check occupying a distinct ordinal")
      val selected = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile))
      val exact = GoalPhaseReleaseFocusedTests.Program(3, "fixture-test-only", Vector(_suite))
      When("the runtime selects the specific program from its host inventory")
      take(R.selectC(Vector(_suite), selected, Vector(exact))) shouldBe Vector(exact)
      Then("an occupied ordinal, an unrelated suite or a broader selection is insufficient")
      R.selectC(Vector(_suite), selected, Vector(exact.copy(ordinal = 1))).isSuccess shouldBe false
      R.selectC(Vector(_suite), selected, Vector(exact.copy(classes = Vector("example.OtherSuite")))).isSuccess shouldBe false
      R.selectC(Vector(_suite), selected, Vector(exact.copy(classes = Vector(_suite, "example.OtherSuite")))).isSuccess shouldBe false
      R.selectC(Vector("testOnly *"), selected, Vector(exact)).isSuccess shouldBe false
    }

    "keep concrete Human questions separate from incomplete review work and keep old reports readable" in {
      Given("the wire shapes for a scoped retry and a genuine question")
      val scope = R.Request("review-scope")
      val human = R.Request("human-decision", question = Some("Should the accepted public capability change?"))
      val plain = W.Result("decision-needed", "An earlier report", Vector.empty)
      When("the owning review contract distinguishes typed requests from old results")
      R.admitC("ReviewStep", plain.copy(reviewFollowup = Some(scope))).isSuccess shouldBe true
      R.admitC("ReviewPhase", plain.copy(reviewFollowup = Some(scope))).isSuccess shouldBe false
      R.admitC("ReviewStep", plain.copy(reviewFollowup = Some(human))).isSuccess shouldBe true
      Then("neither an acceptance verdict nor an unrelated role may use the new field")
      R.admitC("ReviewStep", plain.copy(outcome = "accept", reviewFollowup = Some(scope))).isSuccess shouldBe false
      R.admitC("ImplementStep", plain.copy(reviewFollowup = Some(human))).isSuccess shouldBe false
      W.resultCodec.decode(W.resultCodec.encode(plain)) shouldBe Right(plain)
      val typed = plain.copy(reviewFollowup = Some(scope))
      W.resultCodec.decode(W.resultCodec.encode(typed)) shouldBe Right(typed)
    }
  }
}
