package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.protocol.Property
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.preparation.NativeHumanDecisionPreparation
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId, ComponentInstanceId, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import scala.jdk.CollectionConverters.*
import GoalPhaseNativeWork as W
import GoalPhaseReviewFollowup as R
import GoalPhaseReviewFollowupFailure.given
import GoalPhaseOrderedHumanDecision as H
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeRun as F
import SplitPhaseExplicitPartitionFixture.take

/**
  * @since   Dec.  5, 2026
  * @version Dec. 28, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseReviewFollowupSpec extends AnyWordSpec with GivenWhenThen with GoalPhaseValidationRecoveryOperationFixture {
  override protected def recoveryStrategyFixture: Boolean = true

  private var _fail_followup = false
  private var _empty_followup = false
  private var _candidate_suite_scope = Option.empty[String]
  private val _suite = classOf[qualificationfixture.QualificationProductSpec].getName
  private val _suite_path = "src/test/scala/" + _suite.replace('.', '/') + ".scala"
  private val _suite_directory = _suite_path.substring(0, _suite_path.lastIndexOf('/'))

  private def _sbt_process_count(root: Path): Int =
    Files.readAllLines(root.resolve("sbt-executions.txt")).asScala.distinct.size

  override protected def _recovery_plan: GoalPhaseOrderedProgression.Plan = {
    val plan = super._recovery_plan
    _candidate_suite_scope.fold(plan)(scope =>
      plan.copy(steps = plan.steps.map(step => step.copy(ownedPaths = step.ownedPaths :+ scope))))
  }

  override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val host = super.recoveryHost(root)
    _candidate_suite_scope.fold(host)(scope =>
      host.copy(goal = host.goal.copy(candidatePaths = host.goal.candidatePaths :+ scope)))
  }

  private def _write_candidate_suite(root: Path): Unit = {
    val file = root.resolve("repository").resolve(_suite_path)
    Files.createDirectories(file.getParent)
    Files.copy(Path.of(_suite_path), file)
    ()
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
    val executable = if (!_empty_followup) TypedSbtHostPlanFixture.normalExecutable else {
      val script = root.resolve("empty-test-only-fixture.sh")
      val marker = "'" + root.resolve("sbt-executions.txt").toString.replace("'", "'\\''") + "'"
      Files.writeString(script, "#!/bin/sh\nprintf '%s\\n' \"$$\" >> " + marker + "\ncat <<'REPORT'\n" +
        "[info] Run completed in 3 milliseconds.\n[info] Total number of tests run: 0\n" +
        "[info] Suites: completed 0, aborted 0\n[info] Tests: succeeded 0, failed 0, canceled 0, ignored 0, pending 0\n" +
        "[info] No tests were executed.\nREPORT\n")
      Files.setPosixFilePermissions(script, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
      script
    }
    val additional = TypedSbtHostPlanFixture.plan(root, executable, Vector(3),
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

  private def _submit_(episode: RecoveryEpisode, id: String, result: W.Result, identity: String,
    accepted: Boolean = true): (W.Request, ContinuationResult[W.Result]) = {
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
    val properties = List(
      Property("sessionId", id, None), Property("result", GoalPhaseNativeMetadata.record(raw), None),
      Property("resultReference", V.WorkflowArtifactReference(identity, "1"), None),
      Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(identity, "1")),
        Some(reviewer), None, None), None))
    if (accepted) episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", properties).accepted shouldBe true
    else episode.call("submitGoalPhaseWorkResult", properties).isSuccess shouldBe false
    order.input.get.value -> completion
  }

  private def _issue_legacy_scope_question_(episode: RecoveryEpisode, id: String,
    earlier: (W.Request, ContinuationResult[W.Result]), resumed: String,
    scope: (W.Request, ContinuationResult[W.Result]), incomplete: (W.Request, ContinuationResult[W.Result])): Unit =
    episode.prepare { call => for {
      catalog <- GoalPhaseRuntimeCatalog.loadC()
      host = recoveryHost(episode.root)
      target = host.target
      installation = H.Installation(new H.EvidencePort {
        def admitC(core: org.goldenport.cncf.action.ActionCall.Core,
          question: WorkflowInteraction[H.Input, Nothing], result: ContinuationResult[H.Answer],
          participant: String): Consequence[Unit] =
          Consequence.securityPermissionDenied("This fixture registers no Human answer")
      })
      declaration = F.Declaration(_configuration_, _collection_("instances"), _collection_("continuations"),
        host.goal.input, org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms.Target(
          Path.of(target.root), target.localBranch, target.remote, target.remoteBranch, target.endpoint),
        host.goal.candidatePaths, humanDecision = Some(installation))
      storage <- WorkflowComponentStorage.bindC(
        ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
        SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition),
        _collection_("instances"), _collection_("continuations"))
      starts <- storage.bindMechanicalC(F.startOperation, F.codec)
      started <- starts.loadRetainedC(F.reference(id))(using call.executionContext).flatMap(
        _.fold(Consequence.stateConflict[WorkflowManagedMechanicalTransition.Retained[F.Payload]](
          "The fixture has no saved Start"))(Consequence.success))
      session = F.Session(storage, started, started.receipt.payload.value.participantIdentity, started.current)
      original = earlier._1
      snapshot = original.candidate.get
      initial <- O.startC(original.selectedPlan, original.originalBase, session.started.receipt.payload.value.repairPolicy)
      inspect <- initial.acceptC(O.SemanticCompleted(initial.next.asInstanceOf[O.Semantic].key, "Fixture implementation"))
      validation <- inspect.acceptC(O.CandidateObserved(snapshot))
      reviewed <- validation.acceptC(O.ChecksObserved(snapshot, original.selectedPlan.steps.head.checks,
        original.checksReceipt.get, true))
      stopped <- reviewed.acceptC(O.ReviewAdmitted(reviewed.next.asInstanceOf[O.Semantic].key,
        snapshot, original.checksReceipt.get, earlier._2.resultReference.identity, O.ReviewOutcome.Human))
      reassigned <- stopped.acceptC(O.DecisionResumptionAdmitted(resumed))
      corrected <- reassigned.acceptC(O.ReviewAdmitted(reassigned.next.asInstanceOf[O.Semantic].key,
        snapshot, original.checksReceipt.get, scope._2.resultReference.identity, O.ReviewOutcome.Followup))
      legacy <- corrected.acceptC(O.ReviewAdmitted(corrected.next.asInstanceOf[O.Semantic].key,
        snapshot, original.checksReceipt.get, incomplete._2.resultReference.identity, O.ReviewOutcome.Human))
      port = new H.Port(declaration, catalog.definition, installation,
        (_, _, _) => Consequence.stateConflict("This fixture only issues the old question"),
        (_, _, _, _, _) => Consequence.stateConflict("This fixture only issues the old question"), _ => Consequence.unit)
      issues <- GoalPhaseFixIssues.completedAccumulatedC(incomplete._1, incomplete._2.result.value,
        incomplete._2.resultReference.identity, Vector.empty)
      answer <- port.advanceC(H.Source(session, incomplete._1.copy(issues = issues), legacy, session.current, incomplete._2, None), call.core)
    } yield { answer.kind shouldBe "Human"; () } }

  private def _submit_profiled_(episode: RecoveryEpisode, id: String, outcome: String, identity: String): Unit = {
    var properties = List.empty[Property]
    episode.prepare { call => for {
      retained <- call.goalWorkC(InstanceIdentity(id))
      order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]]
      input = order.request.input.get.value
      disposition = order.requirement.disposition.get
      role = input.operatingProfile.flatMap(_.dispatch).get.role
      reviewing = outcome == "accept"
      executor = if (disposition.placement.value == "DELEGATED") {
        if (reviewing) "fixture-independent-reviewer" else "fixture-editor"
      } else disposition.originContextIdentity
      reference = ContextReference(identity, "1")
      evidence = ExecutionEvidence(Vector(reference), Some(executor), execution = Some(ExecutionObservation(
        disposition.placement, disposition.originContextIdentity, executor, role)))
      submitted = ContinuationResult(retained.handle, order.request.runId, order.request.continuationId,
        order.request.expectedRevision, order.request.context.snapshot,
        TypedValue(W.resultCodec.typeIdentity, W.Result(outcome, "Observed isolated fixture work", Vector.empty)),
        reference, Vector.empty, evidence)
      _ <- if (reviewing) ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, submitted)
        .flatMap(binding => call.evidenceC(NativeExternalEvidence.Purpose.GoalReview,
          ThreeWorkflowExternalEvidencePorts.key(identity, "1"), reference, executor, binding))
      else Consequence.unit
      wire <- NativeWorkflowOperationInputFixture.submissionC(submitted)
    } yield { properties = wire; () } }
    episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", properties).accepted shouldBe true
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

    "recognize only a passing nonempty receipt for the requested changed suite" in {
      import WorkflowSbtValidation.{Facts, Kind, Outcome, Selection}
      import RepositorySyncNativeMergeValidation.Receipt
      Given("a changed suite source and a retained targeted test receipt")
      val receipt = Receipt("test-only", "exited", Some(0), "", "")
      def _observed_(suite: String, count: Long, outcome: Outcome): Vector[Receipt] =
        Vector(receipt.copy(sbt = Some(Facts(Kind.TestOnly, outcome, Some(Selection(Vector(suite), 1, count)), None))))

      When("checking coverage against the exact requested suite")
      val candidate = Vector(_suite_path)
      Then("another suite or zero reported tests leaves the selection missing")
      R.missingCandidateSuite(_suite, candidate, _observed_("other.PriorSpec", 4L, Outcome.Succeeded)) shouldBe true
      R.missingCandidateSuite(_suite, candidate, _observed_(_suite, 0L, Outcome.Unverified)) shouldBe true
      R.missingCandidateSuite(_suite, candidate, _observed_(_suite, 1L, Outcome.Succeeded)) shouldBe false
      R.missingCandidateSuite(_suite, Vector("outside.scala"), Vector.empty) shouldBe false
    }

    Vector(false, true).foreach { refused =>
    val title = if (refused) "divide a review that is too large, and leave it to the next route after an unusable answer of a group"
      else "divide a review that is too large, keep each group result and decide only in the joining review"
    title in {
      Given("a candidate that is larger than the free input limit, and a provider that " +
        (if (refused) "gives one group an unknown verdict" else "first loses one answer"))
      val root = freshRecoveryRoot(if (refused) "divided-review-refused" else "divided-review")
      val path = "src/main/scala/example/Large.scala"
      _candidate_suite_scope = Some(path)
      var sends = Vector.empty[(String, Int)]
      var lost = false
      def _answer_(attempt: String, wire: io.circe.HCursor, packet: String): Consequence[AiRecordResponse] = {
        val outcome = if (refused && sends.size == 2) "perhaps" else "accept"
        val result = Record.dataAuto("outcome" -> outcome, "summary" -> "The supplied part is correct", "findings" -> Vector.empty[String])
        val receipt = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
          "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8", "ai.usage.output_tokens" -> "13",
          "openai.response_id" -> s"resp_divided_${sends.size}")
        val routes = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson, "request_id" -> attempt.asJson,
          "work_identity" -> wire.get[String]("workIdentity").toOption.asJson, "active_attempt_id" -> (attempt + ":daily").asJson,
          "attempts" -> Vector(Json.obj("attempt_id" -> (attempt + ":daily").asJson, "route" -> "openai-daily".asJson,
            "disposition" -> "completed".asJson, "receipt" -> receipt.asJson)).asJson)
        Consequence.success(AiRecordResponse(result, Some("gpt-6-astra"), Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1",
          "ai.task.id" -> attempt, "ai.task.disposition" -> "api-completed", "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.get,
          "ai.task.route_attempts" -> routes.noSpaces) ++ receipt ++
          wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)))
      }
      def _install_runner_(episode: RecoveryEpisode): Unit = {
        val socket = new WorkflowAiDispatch.ProviderRoutingSocket
        val provider = ComponentId("org.example.DividedReviewFixture")
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("This fixture only handles generic review")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("This fixture only handles generic review")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            val wire = request.metadata.get("ai.task.generic").flatMap(value => io.circe.parser.parse(value).toOption).map(_.hcursor)
            wire.flatMap(_.get[String]("id").toOption).filter(_.contains(":native-review-api:")).fold(
              Consequence.operationInvalid[AiRecordResponse]("This fixture only handles native review attempts")) { attempt =>
              request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
                .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get().flatMap { text =>
                  sends :+= attempt -> text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                  if (sends.size == 2 && !refused) {
                    lost = true
                    Consequence.operationInvalid("The result of the second group is unconfirmed")
                  } else _answer_(attempt, wire.get, text.linesIterator.toVector.last)
                }
            }
          }
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.generic-dispatch.v1", WorkflowAiDispatch.phaseRoutingCapability), isDefault = true))))
        episode.component.withPort(Component.Port.input(socket).orElse(episode.component.port))
      }
      val limit = 60000
      val grant = Json.obj("componentId" -> SmWorkflowComponent.componentId.name.asJson, "storeName" -> "workflow".asJson,
        "collection" -> ThreeWorkflowNormalHostFixture.collection("common_evidence").asJson)
      val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields =>
        fields.add("records", Json.fromValues(fields("records").flatMap(_.asArray).get :+ grant)))
      val parameters = Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision,
        GoalPhaseApiReview.maxBytes.name -> limit.toString, "textus.subsystem.storage.plan" -> storage.noSpaces)
      try withRecoveryEpisode(root, initialize = true, additionalParameters = parameters) { episode =>
        _install_runner_(episode)
        val id = episode.start().sessionId
        episode.advance(id).work.map(_.kind) shouldBe Some("ImplementStep")
        val file = root.resolve("repository").resolve(path)
        Files.createDirectories(file.getParent)
        Files.writeString(file, "package example\n\nobject Large {\n" + (1 to 1500).map(n =>
          s"  def total$n(value: Int): Int = value * $n + ${n % 7} // the total of line $n\n").mkString + "}\n")
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        _submit_profiled_(episode, id, "completed", "profiled-fixture-implementation")

        val part = ".*:group:(\\d+)$".r
        def _group_(attempt: String): Option[Int] = part.findFirstMatchIn(attempt).map(_.group(1).toInt)
        if (refused) {
        When("the second group returns a verdict that does not exist")
        val passed = episode.advance(id)
        Then("the review is issued to the next route, and nothing is sent again")
        passed.message should include ("complete-review-package-too-large")
        passed.work.map(_.kind) shouldBe Some("ReviewStep")
        sends.map(send => _group_(send._1)) shouldBe Vector(Some(1), Some(2))
        episode.advance(id)
        sends should have size 2
        } else {
        When("the first Advance loses the answer of the second group")
        val stopped = episode.advance(id)
        lost shouldBe true
        stopped.message should include ("provider-result-unconfirmed")
        val before = sends
        episode.advance(id)
        Then("a repeated Advance sends nothing again")
        sends shouldBe before

        When("the caller reissues the unknown review")
        val attempt = before.head._1.replaceAll(":group:.*$", "")
        val finished = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(id) :+
          Property("reissueUnknownReview", attempt, None))
        Then("the stored group is not sent again, every input fits, and the joining review comes last")
        before.map(send => _group_(send._1)) shouldBe Vector(Some(1), Some(2))
        val rest = sends.drop(before.size)
        val groups = rest.init.flatMap(send => _group_(send._1))
        groups shouldBe (2 to groups.last).toVector
        groups.size should be > 2
        _group_(rest.last._1) shouldBe None
        sends.foreach(send => send._2 should be <= limit)
        finished.message should include ("included-provider-result")
        }
      } finally _candidate_suite_scope = None
    }
    }

    Vector(false, true).foreach { returned =>
    val frontier = if (returned) "after a returned unknown review" else "before issuing the first review"
    s"qualify the missing candidate suite $frontier" in {
      Given("a checked Step whose staged source includes one registered suite and whose successful prefix has no suite result")
      val root = freshRecoveryRoot("missing-candidate-suite")
      _candidate_suite_scope = Some(_suite_path)
      var id = ""
      var source = ""
      var attempts = Vector.empty[String]
      val parameters = if (returned) Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision)
        else Map.empty[String, String]
      def _install_runner_(episode: RecoveryEpisode): Unit = if (returned) {
        val socket = new AiRunnerSocketSet {}
        val provider = ComponentId("org.example.CozyReviewFixture")
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("This fixture only handles generic review")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("This fixture only handles generic review")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            val attempt = request.metadata.get("ai.task.generic").flatMap(value => io.circe.parser.parse(value).toOption)
              .flatMap(_.hcursor.get[String]("id").toOption).filter(_.contains(":native-review-api:"))
            attempt match {
              case None => Consequence.operationInvalid("This fixture only handles native review attempts")
              case Some(identity) =>
                attempts :+= identity
                if (attempts.size <= 2) Consequence.operationInvalid("The original review result is unconfirmed")
                else Consequence.operationIllegal[AiRecordResponse]("ai.task.generic.preparation", "Fixture route preparation failed")
                  .leftMap(_ ++ Consequence.operationIllegal[Unit](WorkflowAiDispatch.preparationNoSendCode,
                    "Fixture confirms the new review was not dispatched").conclusion)
            }
          }
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.generic-dispatch.v1"), isDefault = true))))
        episode.component.withPort(Component.Port.input(socket).orElse(episode.component.port))
      }
      val stop: String => Consequence[Unit] = point =>
        if (point == "goal-checks-admitted")
          Consequence.stateConflict("Fixture stops after the original result is persisted and before review")
        else Consequence.unit
      try {
        withRecoveryEpisode(root, initialize = true, acknowledgement = Option.unless(returned)(stop),
          additionalParameters = parameters) { episode =>
          _install_runner_(episode)
          id = episode.start().sessionId
          val work = episode.advance(id)
          withClue(work.message) { work.work.map(_.kind) shouldBe Some("ImplementStep") }
          _write_candidate_suite(root)
          if (returned) {
            Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
            _submit_profiled_(episode, id, "completed", "profiled-fixture-implementation")
          } else episode.submitImplementation(work).accepted shouldBe true
          if (returned) {
            episode.advance(id).message should include ("provider-result-unconfirmed")
            episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(id) :+
              Property("reissueUnknownReview", attempts.head, None)).message should include ("provider-result-unconfirmed")
            episode.advance(id).message should include ("provider-result-unconfirmed")
            attempts.distinct.size shouldBe 2
          } else episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(id)).isSuccess shouldBe false
          source = episode.current(id).history.find(_.currentProgression.exists(_.value == "phase.Validation"))
            .get.revision.value.toString
          episode.retained(id, source, "validation").get.payload.outcome shouldBe Some("passed")
        }
        withRecoveryEpisode(root, additionalParameters = parameters) { episode =>
          _install_runner_(episode)
          When("the participant selects the missing suite and then advances the same Session")
          val properties = NativeWorkflowOperationInputFixture.advance(id)
          episode.call("advanceGoalPhase", properties :+ Property("reviewFollowupSuite", "outside.ScopeSpec", None))
            .isSuccess shouldBe false
          episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
            properties :+ Property("reviewFollowupSuite", _suite, None)).kind shouldBe "Wait"
          val review = episode.advance(id)
          Then("the same candidate has the original receipt and a nonempty result for the exact suite")
          review.work.map(_.kind) shouldBe Some("ReviewStep")
          val original = episode.retained(id, source, "validation").get.payload
          val selected = episode.current(id).history.find(_.causation.value.startsWith(R.causePrefix)).get
          val tested = episode.retained(id, selected.revision.value.toString, "validation").get.payload
          tested.candidate shouldBe original.candidate
          tested.receipts.init shouldBe original.receipts
          val selection = tested.receipts.last.sbt.flatMap(_.selection).get
          selection.testClasses shouldBe Vector(_suite)
          selection.testsRun should be > 0L
          episode.advance(id).issuedWorkContext shouldBe review.issuedWorkContext
          _sbt_process_count(root) shouldBe 2
          if (returned) {
            attempts.distinct.size shouldBe 3
            Files.readString(root.resolve("repository/target/sm-workflow/logs/ai-opportunities.jsonl")) should
              include ("provider-preparation-not-dispatched")
            _submit_profiled_(episode, id, "accept", "profiled-fixture-independent-review")
            episode.current(id).identity.value shouldBe id
          }
        }
      } finally _candidate_suite_scope = None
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
        val first = review.issuedWorkContext.get.continuationId
        source = episode.current(id).history.find(_.currentProgression.exists(_.value == "phase.Validation")).get.revision.value.toString
        original = episode.retained(id, source, "validation")
        original.get.payload.receipts.map(_.identity) shouldBe Vector("compile", "compile-second")
        compileExecutions(root).size shouldBe 2
        When("the independent reviewer first requests a scope correction, then requests a specific registered suite")
        _submit_(episode, id, W.Result("decision-needed", "Review the complete issued scope",
          Vector.empty, reviewFollowup = Some(R.Request("review-scope"))), "initial-review-scope")
        val corrected = episode.advance(id)
        issued = corrected.issuedWorkContext.get.continuationId
        issued should not be first
        _sbt_process_count(root) shouldBe 2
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
        _sbt_process_count(root) shouldBe 3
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
        _sbt_process_count(root) shouldBe 3
        _submit_(episode, id, W.Result("decision-needed", "Repeat review scope",
          Vector.empty, reviewFollowup = Some(R.Request("review-scope"))), "duplicate-scope", accepted = false)
        _submit_(episode, id, W.Result("decision-needed", "Repeat test",
          Vector.empty, reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))), "duplicate-suite", accepted = false)
        episode.current(id).revision shouldBe record.revision
      }
    }

    "select an explicit suite after scope correction with or without the legacy pending question" in {
      import GoalPhaseFixIssues as I
      for (pending <- Vector(false, true)) {
        Given("the same checked Step after review scope correction, with a second evidence-only review")
        val root = freshRecoveryRoot(if (pending) "legacy-scope-question" else "review-evidence-wait")
        var id = ""
        var original = Option.empty[GoalPhaseNativeValidation.Saved]
        withRecoveryEpisode(root, initialize = true) { episode =>
          id = episode.start().sessionId
          episode.submitImplementation(episode.advance(id)).accepted shouldBe true
          episode.advance(id).work.map(_.kind) shouldBe Some("ReviewStep")
          val validation = episode.current(id).history.find(_.currentProgression.exists(_.value == "phase.Validation")).get
          original = episode.retained(id, validation.revision.value.toString, "validation")
          val earlier = _submit_(episode, id, W.Result("decision-needed", "The earlier review requires a decision",
            Vector("An earlier concern needs independent reassessment")), "fixture-earlier-independent-review")
          val question = episode.advance(id)
          question.kind shouldBe "Human"
          val resumed = V.WorkflowArtifactReference("fixture-resume-before-scope", "1")
          val answer = V.GoalPhaseOrderedDecisionAnswer("ResumeAssignedWork", "Fixture authorizes ordinary re-review")
          val evidence = V.WorkflowExecutionEvidence(Vector(resumed), Some("participant"), None, None)
          episode.prepare { call => for {
            prepared <- NativeHumanDecisionPreparation.goalC(question.human.get.humanDecisionContext.get,
              answer, resumed, evidence, "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
            _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
          } yield () }
          episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision",
            List(Property("sessionId", id, None), Property("answer", answer, None),
              Property("resultReference", resumed, None), Property("executionEvidence", evidence, None))).accepted shouldBe true
          episode.advance(id).work.map(_.kind) shouldBe Some("ReviewStep")
          val scope = _submit_(episode, id, W.Result("decision-needed", "Review the complete issued scope",
            Vector.empty, issueReport = Some(I.Report(Vector(I.Disposition("issue-1", "NOT_REVIEWED",
              "The issued scope was only partly reviewed", None)))),
            reviewFollowup = Some(R.Request("review-scope"))), "fixture-scope-correction")
          episode.advance(id).work.map(_.kind) shouldBe Some("ReviewStep")
          val stopped = _submit_(episode, id, W.Result("decision-needed", "Validation evidence remains missing", Vector.empty,
            issueReport = Some(I.Report(Vector(I.Disposition("issue-1", "RESOLVED",
              "Retained evidence resolves the earlier independent finding", None))))),
            "fixture-evidence-only-review")
          if (pending) _issue_legacy_scope_question_(episode, id, earlier, resumed.identity, scope, stopped)
          else {
            val before = episode.current(id)
            val waiting = episode.advance(id)
            waiting.kind shouldBe "Wait"
            waiting.message should include("reviewFollowupSuite")
            episode.current(id).history shouldBe before.history
          }
        }
        withRecoveryEpisode(root) { episode =>
          When("the authenticated participant explicitly selects one missing fixed suite")
          val before = episode.current(id)
          def _select_(suite: String) = NativeWorkflowOperationInputFixture.advance(id) :+ Property("reviewFollowupSuite", suite, None)
          episode.call("advanceGoalPhase", _select_("example.UnregisteredSpec")).isSuccess shouldBe false
          episode.current(id).history shouldBe before.history
          episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", _select_(_suite)).kind shouldBe "Wait"
          val selected = episode.current(id)
          selected.history.dropRight(1) shouldBe before.history
          selected.suspension shouldBe None
          _sbt_process_count(root) shouldBe 1
        }
        withRecoveryEpisode(root) { episode =>
          Then("ordinary Advance runs only the supplemental suite and issues independent review on the same candidate")
          val review = episode.advance(id)
          withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
          val current = episode.current(id)
          val selection = current.history.find(_.causation.value.startsWith(R.causePrefix)).get
          val checked = episode.retained(id, selection.revision.value.toString, "validation").get.payload
          checked.candidate shouldBe original.get.payload.candidate
          checked.receipts.dropRight(1) shouldBe original.get.payload.receipts
          checked.receipts.last.sbt.flatMap(_.selection).get.testClasses shouldBe Vector(_suite)
          review.repairProgress.get.ordinaryCount shouldBe 0
          review.repairProgress.get.automaticCount shouldBe 0
          episode.advance(id).issuedWorkContext shouldBe review.issuedWorkContext
          episode.current(id).history shouldBe current.history
          _sbt_process_count(root) shouldBe 2
          _submit_(episode, id, W.Result("decision-needed", "There is a real interface decision",
            Vector.empty, issueReport = Some(I.Report(Vector(I.Disposition("issue-1", "RESOLVED",
              "The prior concern remains resolved", None)))), reviewFollowup = Some(R.Request("human-decision",
              question = Some("Should the existing public interface be extended?")))), "fixture-real-human-question")
          val question = episode.advance(id)
          question.kind shouldBe "Human"
          question.human.get.rationale should include("Should the existing public interface be extended?")
        }
      }
    }

    "carry the successful Step check into TestOnly when staging selected a directory" in {
      Given("a Step selecting the suite's directory and a successful initial compile")
      val root = freshRecoveryRoot("review-followup-directory")
      _candidate_suite_scope = Some(_suite_directory)
      var id = ""
      var original = Option.empty[GoalPhaseNativeValidation.Payload]
      try {
        withRecoveryEpisode(root, initialize = true) { episode =>
          id = episode.start().sessionId
          val work = episode.advance(id)
          _write_candidate_suite(root)
          episode.submitImplementation(work).accepted shouldBe true
          val review = episode.advance(id)
          review.work.map(_.kind) shouldBe Some("ReviewStep")
          val validation = episode.current(id).history
            .find(_.currentProgression.exists(_.value == "phase.Validation")).get
          original = episode.retained(id, validation.revision.value.toString, "validation").map(_.payload)
          original.get.outcome shouldBe Some("passed")
          original.get.receipts.map(_.identity) shouldBe Vector("compile")
          _submit_(episode, id, W.Result("decision-needed", "Need execution evidence for the selected suite",
            Vector.empty, reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))),
            "directory-incomplete-review")
        }
        withRecoveryEpisode(root) { episode =>
          When("ordinary Advance executes the reviewer-requested suite on the retained candidate")
          val review = episode.advance(id)
          Then("the same candidate and compile receipt survive and the fixed TestOnly result is appended")
          withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
          val followup = episode.current(id).history.find(_.causation.value.startsWith(R.causePrefix)).get
          val tested = episode.retained(id, followup.revision.value.toString, "validation").get.payload
          tested.candidate shouldBe original.get.candidate
          tested.receipts.init shouldBe original.get.receipts
          val selection = tested.receipts.last.sbt.flatMap(_.selection).get
          selection.testClasses shouldBe Vector(_suite)
          selection.testsRun should be > 0L
          tested.outcome shouldBe Some("passed")
          _sbt_process_count(root) shouldBe 2
        }
      } finally _candidate_suite_scope = None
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
        _sbt_process_count(root) shouldBe 2
      }
    }

    "resume the saved ZeroTests Decision with one same-Step repair and no repeated execution" in {
      Given("a fixed review follow-up with successful Compile and an exited-zero process that reports zero executed suites")
      val root = freshRecoveryRoot("empty-review-followup")
      var session = ""
      var decision = Option.empty[org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord]
      _empty_followup = true
      try {
        withRecoveryEpisode(root, initialize = true, acknowledgement = Some(point =>
          if (point == "goal-checks-admitted" && _sbt_process_count(root) == 2)
            Consequence.stateConflict("Fixture stops after the complete ZeroTests receipt")
          else Consequence.unit)) { episode =>
          session = episode.start().sessionId
          episode.submitImplementation(episode.advance(session)).accepted shouldBe true
          episode.advance(session).work.map(_.kind) shouldBe Some("ReviewStep")
          _submit_(episode, session, W.Result("decision-needed", "Need the named test", Vector.empty,
            reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))), "review-awaits-empty-test")
          episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)).isSuccess shouldBe false
          decision = Some(episode.current(session))
          decision.get.currentProgression.map(_.value) shouldBe Some("phase.Decision")
          _sbt_process_count(root) shouldBe 2
        }
        withRecoveryEpisode(root) { episode =>
          When("ordinary Advance reopens the same Decision")
          val repair = episode.advance(session)
          Then("it issues one counted RepairStep and repeated Advance reads that work without running tests")
          repair.sessionId shouldBe session
          withClue(repair.message) { repair.work.map(_.kind) shouldBe Some("RepairStep") }
          val failure = repair.work.get.checkFailure.get.validation
          failure.outcome shouldBe Some("failed")
          failure.checks.last.sbt.get.reason shouldBe Some("ZeroTests")
          repair.repairProgress.get.automaticCount shouldBe 1
          episode.current(session).history.take(decision.get.history.size) shouldBe decision.get.history
          episode.advance(session).issuedWorkContext shouldBe repair.issuedWorkContext
          episode.current(session).history.count(_.causation.value == GoalPhaseStepTestReportRepair.causation) shouldBe 1
          _sbt_process_count(root) shouldBe 2
        }
      } finally _empty_followup = false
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
        _sbt_process_count(root) shouldBe 2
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
          episode.describe(id).choices shouldBe Vector("AuthorizeNewAttempt", "DeferReviewTests", "Defer")
          _sbt_process_count(root) shouldBe 2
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
          _sbt_process_count(root) shouldBe 2
        }
      } finally _fail_followup = false
    }

    "return the original checks to review when a Human defers its unresolved tests" in {
      Given("a checked candidate whose requested TestOnly run lost its result")
      val root = freshRecoveryRoot("defer-review-followup")
      var id = ""
      val interrupted: String => Consequence[Unit] = point =>
        if (point == "goal-check-executed:review-test-only-3") Consequence.stateConflict("Fixture loses the result of the actual check")
        else Consequence.unit
      withRecoveryEpisode(root, initialize = true, acknowledgement = Some(interrupted)) { episode =>
        id = episode.start().sessionId
        episode.submitImplementation(episode.advance(id)).accepted shouldBe true
        episode.advance(id).work.map(_.kind) shouldBe Some("ReviewStep")
        _submit_(episode, id, W.Result("decision-needed", "Need the named test", Vector.empty,
          reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))), "review-awaits-deferred-test")
        episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(id)).isSuccess shouldBe false
      }
      var refused = Option.empty[V.GoalPhaseValidationRecoveryInput]
      withRecoveryEpisode(root) { episode =>
        val description = episode.describe(id)
        description.choices shouldBe Vector("AuthorizeNewAttempt", "DeferReviewTests", "Defer")
        val target = take(GoalPhaseValidationRecovery.targetC(description.target))
        target.reviewTests shouldBe Some(Vector(_suite))
        val pending = episode.retained(id, target.sourceRevision, "check-intent-1").get
        val reference = V.WorkflowArtifactReference("human-defers-review-tests", "1")
        val direction = episode.proof(description, "DeferReviewTests", "Fixture Human moves this suite to stabilization", reference)

        When("the Human answer is absent, crosses the target or addresses a changed candidate")
        def refuse(input: V.GoalPhaseValidationRecoveryInput) =
          episode.call("recoverGoalPhaseValidation", List(Property("input", input, None))).isSuccess shouldBe false
        refuse(direction.copy(reference = V.WorkflowArtifactReference("unrecorded-answer", "1")))
        refuse(direction.copy(target = GoalPhaseValidationRecovery.targetRecord(target.copy(reviewTests = Some(Vector("example.OtherSpec"))))))
        refuse(direction.copy(target = GoalPhaseValidationRecovery.targetRecord(target.copy(reviewTests = None))))
        Files.writeString(root.resolve("repository/value.txt"), "Drift after the interrupted test\n")
        refuse(direction)
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        Then("nothing is recorded")
        episode.current(id).revision shouldBe pending.record.revision

        When("the exact Human direction is recorded")
        episode.recover(direction).outcome shouldBe "review-tests-deferred"
        refused = Some(direction)
      }
      withRecoveryEpisode(root) { episode =>
        episode.call("recoverGoalPhaseValidation", List(Property("input", refused.get, None))).isSuccess shouldBe false
        val review = episode.advance(id)
        Then("the same candidate returns to independent review without another execution or a successful test")
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        _sbt_process_count(root) shouldBe 2
        val record = episode.current(id)
        val selected = record.history.find(_.causation.value.startsWith(R.causePrefix)).get.revision.value.toString
        episode.retained(id, selected, "validation") shouldBe None
        episode.retained(id, selected, "check-result-1") shouldBe None
        val (request, _) = _submit_(episode, id, W.Result("decision-needed", "Ask for the same test again", Vector.empty,
          reviewFollowup = Some(R.Request("test-only", Some(Vector(_suite))))), "review-repeats-deferred-test", accepted = false)
        val issues = request.issues.get.issues.filter(_.source == "TEST")
        issues.map(_.status) shouldBe Vector("DEFERRED")
        issues.head.summary should include(_suite)
        issues.head.summary should include("Fixture Human moves this suite to stabilization")
        GoalPhaseFixIssues.assigned(request) shouldBe empty
        request.candidate.map(_.tree) shouldBe Some(take(GoalPhaseValidationRecovery.targetC(refused.get.target)).candidate.tree)

        When("the independent reviewer accepts the disclosed candidate")
        episode.acceptReview(episode.advance(id), "review-accepts-disclosed-deferral")
        Then("the Step proceeds to its ordinary closure without running the deferred test")
        episode.current(id).currentProgression.map(_.value) shouldBe Some("phase.Closing")
      }
      withRecoveryEpisode(root) { episode =>
        episode.advance(id).kind shouldBe "Wait"
        _sbt_process_count(root) shouldBe 2
      }
    }

    "bind deferred review tests to a complete Step target" in {
      Given("a recovery target of an unresolved supplemental Step review test")
      val base = O.Snapshot("1" * 40, "2" * 40)
      val target = GoalPhaseValidationRecovery.RecoveryTarget("session", "plan", "1", base, base.copy(tree = "3" * 40),
        "5", "6", "step-one", "review-test-only-3", 3, 0, "6", reviewTests = Some(Vector(_suite)))
      When("the target is encoded, or its suites or scope are changed")
      Then("only the complete Step form offers the deferral")
      GoalPhaseValidationRecovery.decodeTarget(target.asJson) shouldBe Right(target)
      GoalPhaseValidationRecovery.choicesFor(target) should contain("DeferReviewTests")
      GoalPhaseValidationRecovery.choicesFor(target.copy(reviewTests = None)) shouldBe Vector("AuthorizeNewAttempt", "Defer")
      target.copy(reviewTests = None).asJson.hcursor.downField("reviewTests").focus shouldBe None
      GoalPhaseValidationRecovery.decodeTarget(target.asJson.mapObject(_.add("reviewTests", Json.Null))).isLeft shouldBe true
      GoalPhaseValidationRecovery.decodeTarget(target.copy(reviewTests = Some(Vector.empty)).asJson).isLeft shouldBe true
      GoalPhaseValidationRecovery.decodeTarget(target.copy(step = "phase:phase-2").asJson).isLeft shouldBe true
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

    "identify only an already used typed follow-up on the same checked Step candidate" in {
      Given("a Step review with a returned scope request already used for its exact candidate")
      val step = _recovery_plan.steps.head.identity
      val base = O.Snapshot("1" * 40, "2" * 40)
      val candidate = base.copy(tree = "3" * 40)
      val scope = W.Result("decision-needed", "Review the issued scope", Vector.empty,
        reviewFollowup = Some(R.Request("review-scope")))
      val prior = GoalPhaseNativeReview.Prior("ReviewStep", Some(step), 1L, candidate, "checks:1", "result:1", "1", scope)
      val review = GoalPhaseNativeReview.Context(Vector.empty, "", Vector.empty, priorReviews = Vector(prior))
      val work = W.Request("fixture-phase", "10", "ReviewStep", Some(step), 2L, "Review the Step",
        _recovery_plan, base, Vector.empty, Some(candidate), Some("checks:1"), None, review = Some(review))
      When("the saved result requests the same action and the runtime compares the actual review history")
      R.consumedAction(work, scope, Set.empty) shouldBe Some("review-scope")
      R.firstRequestC(Some(work), scope).isSuccess shouldBe false
      val test = scope.copy(reviewFollowup = Some(R.Request("test-only", suites = Some(Vector(_suite)))))
      Then("a fresh action may proceed, but a used action cannot run a second time")
      R.consumedAction(work, test, Set.empty) shouldBe None
      R.firstRequestC(Some(work), test).isSuccess shouldBe true
      R.consumedAction(work, test, Set("test-only")) shouldBe Some("test-only")
      And("a different candidate, malformed request or genuine Human question is not that repeat")
      R.consumedAction(work.copy(candidate = Some(base)), scope, Set.empty) shouldBe None
      R.consumedAction(work.copy(kind = "ReviewPhase"), scope, Set("review-scope")) shouldBe None
      R.consumedAction(work, test.copy(reviewFollowup = Some(R.Request("test-only"))), Set("test-only")) shouldBe None
      val question = scope.copy(reviewFollowup = Some(R.Request("human-decision", question = Some("Choose the outcome"))))
      R.consumedAction(work, question, Set("human-decision")) shouldBe None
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
      R.scopeEvidenceGap(plain, Set("review-scope")) shouldBe false
    }
  }
}
