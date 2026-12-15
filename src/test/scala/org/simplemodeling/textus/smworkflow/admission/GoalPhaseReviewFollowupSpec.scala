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
import GoalPhaseReviewFollowupFailure.given
import SplitPhaseExplicitPartitionFixture.take

/**
  * @since   Dec.  5, 2026
  * @version Dec.  5, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseReviewFollowupSpec extends AnyWordSpec with GivenWhenThen with GoalPhaseValidationRecoveryOperationFixture {
  override protected def recoveryStrategyFixture: Boolean = true

  private var _fail_followup = false
  private val _suite = classOf[qualificationfixture.QualificationProductSpec].getName
  private def _sbt_launches(root: Path): Int = {
    // The real Compile may evaluate the marker more than once in one SBT process.
    Files.readString(root.resolve("sbt-executions.txt")).linesIterator.toVector.distinct.size
  }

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
      operation = SbtOperation.TestOnly, testClasses = Vector(_suite)).mapObject { plan =>
      if (!_fail_followup) plan
      else plan.add("sbtPrograms", Json.fromValues(plan("sbtPrograms").get.asArray.get.map(_.mapObject { program =>
        program.add("environment", program("environment").get.mapObject(
          _.add("SM_WORKFLOW_QUALIFICATION_EXPECTED", "intentionally unmet fixture".asJson)))
      })))
    }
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
    "carry unverified Step evidence into Phase review without repeating the checked Step" in {
      import GoalPhaseFixIssues as I
      val root = freshRecoveryRoot("step-evidence-deferral")
      var id = ""
      var finalReview = Option.empty[W.Request]
      val firstCheckCount = 1

      def answerProperties(episode: RecoveryEpisode, question: V.GoalPhaseAdvanceResult,
          choice: String, rationale: String, register: Boolean): List[Property] = {
        val answer = V.GoalPhaseOrderedDecisionAnswer(choice, rationale)
        val reference = V.WorkflowArtifactReference("fixture-" + choice, "1")
        val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None)
        if (register) episode.prepare { call => for {
          prepared <- NativeHumanDecisionPreparation.goalC(question.human.get.humanDecisionContext.get,
            answer, reference, evidence, "participant", "normal-development-host",
            call.executionContext.clock.instant().minusSeconds(60))
          _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
        } yield () }
        List(Property("sessionId", question.sessionId, None), Property("answer", answer, None),
          Property("resultReference", reference, None), Property("executionEvidence", evidence, None))
      }

      withRecoveryEpisode(root, initialize = true) { episode =>
        id = episode.start().sessionId
        episode.submitImplementation(episode.advance(id)).accepted shouldBe true
        val firstReview = episode.advance(id)
        firstReview.work.map(_.kind) shouldBe Some("ReviewStep")
        _submit_(episode, id, W.Result("decision-needed", "Two qualification questions remain",
          Vector("Missing routing evidence", "Missing usage evidence")), "fixture-earlier-step-review")
        val earlier = episode.advance(id)
        earlier.human.get.choices should not contain GoalPhaseOrderedHumanDecision.deferStepEvidenceChoice
        episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision",
          answerProperties(episode, earlier, "ResumeAssignedWork", "Collect the independent decision", register = true)).accepted shouldBe true
        val review = episode.advance(id)
        episode.prepare(call => call.goalWorkC(InstanceIdentity(id)).map { work =>
          finalReview = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]].request.input.map(_.value)
        })
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        review.validation.get.outcome shouldBe Some("passed")
        val report = I.Report(Vector(
          I.Disposition("issue-1", "NOT_REVIEWED", "Routing comparison was not observed", None),
          I.Disposition("issue-2", "NOT_REVIEWED", "Usage was not observed", None)))
        _submit_(episode, id, W.Result("decision-needed", "No confirmed blocker; evidence remains unverified",
          Vector.empty, issueReport = Some(report)), "fixture-final-step-review")
        episode.advance(id).kind shouldBe "Human"
      }

      withRecoveryEpisode(root) { episode =>
        val question = episode.advance(id)
        val held = episode.current(id)
        val choice = GoalPhaseOrderedHumanDecision.deferStepEvidenceChoice
        val rationale = "Both listed items are evidence gaps for Phase evaluation"
        question.human.get.choices should contain (choice)
        question.human.get.rationale should include ("issue-1 — Routing comparison was not observed")
        episode.prepare(call => call.goalQuestionC(InstanceIdentity(id)).map { offered =>
          import GoalPhaseOrderedHumanDecision as H
          val issued = offered.current.asInstanceOf[WorkflowContinuation.Decision[H.Input]]
          val oldChoices = Vector("ResumeAssignedWork", "Defer", "Cancel")
          val original = offered.copy(current = issued.copy(presentation = MinimalPresentation(
            "Ordered GoalPhase needs Human direction", Json.obj("choices" -> oldChoices.asJson).noSpaces)))
          val projected = take(H.projectExtendedQuestionC(original, offered, oldChoices))
          projected.handle shouldBe original.handle
          projected.current.asInstanceOf[WorkflowContinuation.Decision[H.Input]].request shouldBe issued.request
          take(H.issuedChoicesC(original)) shouldBe oldChoices
          take(H.issuedChoicesC(projected)) shouldBe question.human.get.choices
          ()
        })
        val missing = answerProperties(episode, question, choice, rationale, register = false)
        episode.call("submitGoalPhaseOrderedDecision", missing).isSuccess shouldBe false
        val allowed = answerProperties(episode, question, choice, rationale, register = true)
        val changedAnswer = V.GoalPhaseOrderedDecisionAnswer(choice, "Changed after independent admission")
        episode.call("submitGoalPhaseOrderedDecision", allowed.map { property =>
          if (property.name == "answer") Property("answer", changedAnswer, None) else property
        }).isSuccess shouldBe false
        val text = root.resolve("repository/value.txt")
        Files.writeString(text, "candidate drift\n")
        episode.call("submitGoalPhaseOrderedDecision", allowed).isSuccess shouldBe false
        episode.current(id).history shouldBe held.history
        Files.writeString(text, "selected semantic change\n")
        episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision", allowed).accepted shouldBe true
        val closing = episode.current(id)
        closing.currentProgression.map(_.value) shouldBe Some("phase.Closing")
        episode.call("submitGoalPhaseOrderedDecision", allowed)
        episode.current(id).history shouldBe closing.history
        compileExecutions(root).size shouldBe firstCheckCount
      }

      withRecoveryEpisode(root) { episode =>
        val waiting = episode.advance(id)
        waiting.authorityContext.nonEmpty shouldBe true
        waiting.work shouldBe None
        compileExecutions(root).size shouldBe firstCheckCount
        val review = finalReview.get
        val closure = GoalPhaseNativeClosure.Input(id, episode.current(id).revision.value.toString,
          review.selectedPlan.identity, review.selectedPlan.revision, review.stepIdentity.get, review.generation,
          review.originalBase, review.candidate.get, "fixture-final-step-review")
        episode.prepare(call => ThreeWorkflowExternalEvidencePorts.stepClosureBindingC(call.core, closure).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.StepClosure, ThreeWorkflowExternalEvidencePorts.key(id, closure.sourceRevision),
            ContextReference("fixture-deferral-step-commit", "1"), "participant", binding)))
        val phase = episode.advance(id)
        withClue(phase.message) { phase.work.map(_.kind) shouldBe Some("ReviewPhase") }
        phase.work.get.issues.get.issues.map(issue => issue.identity -> issue.status) shouldBe
          Vector("issue-1" -> "OPEN", "issue-2" -> "OPEN")
        take(phase.issuedWorkContext.get.context.toJsonStringC) should include ("Routing comparison was not observed")
        take(phase.issuedWorkContext.get.context.toJsonStringC) should include ("Both listed items are evidence gaps for Phase evaluation")
        compileExecutions(root).size shouldBe firstCheckCount + 1
        val issued = episode.current(id)
        episode.advance(id).issuedWorkContext shouldBe phase.issuedWorkContext
        episode.current(id).history shouldBe issued.history
      }
    }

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
        _sbt_launches(root) shouldBe 3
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
        _sbt_launches(root) shouldBe 3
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
        _sbt_launches(root) shouldBe 2
      }
    }

    "retain a naturally failed fixed TestOnly result and issue an ordinary RepairStep" in {
      val root = freshRecoveryRoot("failed-review-followup")
      _fail_followup = true
      try withRecoveryEpisode(root, initialize = true) { episode =>
        val id = episode.start().sessionId
        episode.submitImplementation(episode.advance(id)).accepted shouldBe true
        episode.advance(id).work.map(_.kind) shouldBe Some("ReviewStep")
        _submit_(episode, id, W.Result("decision-needed", "Need the named test", Vector.empty,
          reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))), "review-awaits-failing-test")
        val repair = episode.advance(id)
        withClue(repair.message) { repair.work.map(_.kind) shouldBe Some("RepairStep") }
        val record = episode.current(id)
        val selected = record.history.find(_.causation.value.startsWith(R.causePrefix)).get.revision.value.toString
        val failure = episode.retained(id, selected, "validation").get.payload
        failure.outcome shouldBe Some("repair-required")
        failure.receipts.last.exitCode shouldBe Some(1)
        failure.receipts.last.processObservation.nonEmpty shouldBe true
        failure.reviewFollowupFailure shouldBe None
        episode.advance(id).issuedWorkContext shouldBe repair.issuedWorkContext
        repair.human shouldBe None
        _sbt_launches(root) shouldBe 2
      } finally _fail_followup = false
    }

    "adopt one caller-observed failure on the existing intent and never re-execute its test" in {
      val root = freshRecoveryRoot("observe-failed-review-followup")
      var id = ""
      _fail_followup = true
      val log = new java.io.ByteArrayOutputStream()
      val interrupted: String => org.goldenport.Consequence[Unit] =
        point => if (point == "goal-check-executed:review-test-only-3")
          org.goldenport.Consequence.stateConflict("Fixture intercepts the lost result after the actual check")
        else org.goldenport.Consequence.unit
      try {
        withRecoveryEpisode(root, initialize = true, acknowledgement = Some(interrupted)) { episode =>
          id = episode.start().sessionId
          episode.submitImplementation(episode.advance(id)).accepted shouldBe true
          episode.advance(id).work.map(_.kind) shouldBe Some("ReviewStep")
          _submit_(episode, id, W.Result("decision-needed", "Need the named test", Vector.empty,
            reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))), "review-awaits-observed-test")
          val previous = System.err
          val stream = new java.io.PrintStream(log, true, java.nio.charset.StandardCharsets.UTF_8)
          try {
            System.setErr(stream)
            episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(id)).isSuccess shouldBe false
          } finally {
            System.setErr(previous)
            stream.close()
          }
          episode.describe(id).choices shouldBe Vector("AuthorizeNewAttempt", "Defer")
          _sbt_launches(root) shouldBe 2
        }
        withRecoveryEpisode(root) { episode =>
          val terminal = log.toString(java.nio.charset.StandardCharsets.UTF_8)
          val invocation = terminal.linesIterator.flatMap(line => io.circe.parser.parse(line).toOption)
            .find(_.hcursor.get[String]("event").contains("goal-source-history-invocation")).get.hcursor
            .get[GoalPhaseSourceHistoryAutomatic.Invocation]("invocation").toOption.get
          val report = scala.util.Using.resource(Files.walk(root.resolve("repository/target"))) { files =>
            val it = files.filter(_.getFileName.toString == s"TEST-${_suite}.xml").iterator()
            val file = it.next()
            it.hasNext shouldBe false
            Files.readString(file)
          }
          val source = GoalPhaseReviewFollowupFailure
          def ref(name: String, content: String): source.Source = {
            val path = Files.writeString(root.resolve(name), content)
            val hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
              .digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            source.Source(path.toUri.toString, hash)
          }
          val target = take(GoalPhaseValidationRecovery.targetC(episode.describe(id).target))
          val original = episode.retained(id, target.sourceRevision, "check-intent-1").get
          episode.retained(id, target.sourceRevision, "check-result-1") shouldBe None
          val input = source.Input(target, invocation, ref("lost-test.stderr", terminal), ref("lost-test.xml", report))
          def properties(evidence: source.Input): List[Property] = {
            val path = Files.writeString(root.resolve("failure-observation.json"), evidence.asJson.noSpaces)
            NativeWorkflowOperationInputFixture.advance(id) :+ Property(source.parameter, path.toUri.toString, None)
          }
          val wrongRootReport = report.replace(root.resolve("repository").toString, root.resolve("another-repository").toString)
          episode.call("advanceGoalPhase", properties(input.copy(junitReport = ref("unrelated.xml", wrongRootReport)))).isSuccess shouldBe false
          val extraSuite = report.replace("</testsuite>", "<testsuite name=\"example.Extra\"/></testsuite>")
          episode.call("advanceGoalPhase", properties(input.copy(junitReport = ref("extra-suite.xml", extraSuite)))).isSuccess shouldBe false
          episode.call("advanceGoalPhase", properties(input.copy(invocation = invocation.copy(identity =
            "0" * invocation.identity.length)))).isSuccess shouldBe false
          episode.call("advanceGoalPhase", properties(input.copy(target = target.copy(candidate =
            target.candidate.copy(tree = "1" * 40))))).isSuccess shouldBe false
          episode.current(id).revision shouldBe original.record.revision
          val resolved = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", properties(input))
          resolved.kind shouldBe "Wait"
          episode.call("advanceGoalPhase", properties(input)).isSuccess shouldBe false
          val repair = episode.advance(id)
          withClue(repair.message) { repair.work.map(_.kind) shouldBe Some("RepairStep") }
          val observed = episode.retained(id, target.sourceRevision, "check-failure-observation-1").get
          val completed = episode.retained(id, target.sourceRevision, "validation").get
          completed.payload.reviewFollowupFailure shouldBe observed.payload.reviewFollowupFailure
          completed.payload.receipts.take(1) shouldBe original.payload.receipts
          completed.payload.receipts.last.processObservation shouldBe None
          episode.retained(id, target.sourceRevision, "check-result-1") shouldBe None
          episode.advance(id).issuedWorkContext shouldBe repair.issuedWorkContext
          _sbt_launches(root) shouldBe 2
        }
      } finally _fail_followup = false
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
