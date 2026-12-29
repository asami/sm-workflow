package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId, ComponentInstanceId, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.*
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRecord}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.record.Record
import org.goldenport.protocol.{Property, Request as ProtocolRequest}
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.preparation.NativeHumanDecisionPreparation
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeReviewAttempt as A
import GoalPhaseNativeWork as W
import GoalPhaseOrderedHumanDecision as H
import SplitPhaseExplicitPartitionFixture.take

/** Executable specification of independent review replacement after provider completion.
  * @since   Dec. 29, 2026
  * @version Dec. 30, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseConsumedReviewRecoverySpec extends AnyWordSpec with GoalPhaseValidationRecoveryOperationFixture
  with GivenWhenThen {
  override protected def recoveryStrategyFixture: Boolean = true

  private val _parameters = Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision)
  private val _evidence_fixture = "retained-review-evidence"
  private val _evidence_parameters = {
    val collection = ThreeWorkflowNormalHostFixture.collection("common_evidence")
    val grant = Json.obj("componentId" -> SmWorkflowComponent.componentId.name.asJson,
      "storeName" -> "workflow".asJson, "collection" -> collection.asJson)
    val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields =>
      fields.add("records", Json.fromValues(fields("records").flatMap(_.asArray).get :+ grant)))
    val evidence = Json.obj("schemaVersion" -> CommonEvidence.schemaVersion.asJson, "storeName" -> "workflow".asJson,
      "collection" -> collection.asJson, "hostIdentity" -> "consumed-review-fixture".asJson,
      "workspaceIdentity" -> TypedGitHostPlanFixture.workspace.asJson,
      "directory" -> "target/consumed-review-evidence".asJson)
    _parameters ++ Map("textus.subsystem.storage.plan" -> storage.noSpaces, CommonEvidence.declaration.name -> evidence.noSpaces)
  }

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val product = root.resolve("repository/src/test/scala/ProductCheck.scala")
    val fresh = !Files.exists(product)
    super._prepare_sbt_build_(root, scenario)
    if (fresh && root.getFileName.toString.startsWith(_evidence_fixture + "-")) {
      val text = Files.readString(product)
      val target = "java.nio.file.Files.readString(root.resolve(\"value.txt\"))"
      val initial = target + " == \"selected semantic change\\n\""
      val expected = "Set(\"selected semantic change\\n\", \"first repair\\n\", \"second repair\\n\", " +
        "\"corrected semantic change\\n\").contains(" + target + ")"
      require(text.contains(initial), "The retained review fixture must start with the selected full Test product assertion")
      Files.writeString(product, text.replace(initial, expected))
    }
  }

  private def _submit_edit(episode: RecoveryEpisode, id: String, repair: Boolean = false): Option[String] = {
    var properties = List.empty[Property]
    var knownissue = Option.empty[String]
    episode.prepare { call => for {
      retained <- call.goalWorkC(InstanceIdentity(id))
      order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]]
      disposition = order.requirement.disposition.get
      input = order.request.input.get.value
      role = input.operatingProfile.flatMap(_.dispatch).get.role
      executor = if (disposition.placement == ExecutionPlacement.Delegated) "fixture-editor" else disposition.originContextIdentity
      reference = ContextReference(if (repair) "profiled-fixture-repair" else "profiled-fixture-implementation",
        order.request.expectedRevision.value)
      evidence = ExecutionEvidence(Vector(reference), Some(executor), execution = Some(ExecutionObservation(
        disposition.placement, disposition.originContextIdentity, executor, role)))
      issues = if (repair) GoalPhaseFixIssues.assigned(input) else Vector.empty
      report = Option.when(repair)(GoalPhaseFixIssues.Report(issues.map(issue =>
        GoalPhaseFixIssues.Disposition(issue.identity, "FIXED", "Replaced the inaccurate wording.", None))))
      submitted = ContinuationResult(retained.handle, order.request.runId, order.request.continuationId,
        order.request.expectedRevision, order.request.context.snapshot,
        TypedValue(W.resultCodec.typeIdentity, W.Result("completed", "Observed isolated fixture edit", Vector.empty,
          issueReport = report)),
        reference, Vector.empty, evidence)
      wire <- NativeWorkflowOperationInputFixture.submissionC(submitted)
    } yield { properties = wire; knownissue = issues.headOption.map(_.identity); () } }
    episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", properties).accepted shouldBe true
    knownissue
  }

  private def _submit_human_answer(episode: RecoveryEpisode, question: V.GoalPhaseAdvanceResult,
    answer: H.Answer, identity: String): H.Input = {
    var saved = Option.empty[WorkflowInteraction[H.Input, Nothing]]
    episode.prepare(call => call.goalQuestionC(InstanceIdentity(question.sessionId)).map(value => { saved = Some(value); () }))
    val actual = saved.getOrElse(fail("The ordinary Human decision is missing"))
    val order = actual.current.asInstanceOf[WorkflowContinuation.Decision[H.Input]].request
    val reference = ContextReference(identity, order.expectedRevision.value)
    val result = ContinuationResult(actual.handle, order.runId, order.continuationId, order.expectedRevision,
      order.context.snapshot, TypedValue(H.answerCodec.typeIdentity, answer), reference,
      Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-human")))
    // The isolated host owns this test-only Human proof.
    episode.prepare(call => for {
      proof <- NativeHumanDecisionPreparation.goalC(question.human.get.humanDecisionContext.get,
        V.GoalPhaseOrderedDecisionAnswer(answer.choice, answer.rationale),
        V.WorkflowArtifactReference(reference.identity, reference.revision),
        V.WorkflowExecutionEvidence(Vector.empty, Some("fixture-human"), None, None),
        "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(1))
      _ <- call.createC("host_evidence", proof.recordIdentity, proof.record)
    } yield ())
    episode.invoke[V.GoalPhaseOrderedDecisionSubmissionResult](question.submitOperation.get,
      take(NativeWorkflowOperationInputFixture.submissionC(result))).accepted shouldBe true
    order.input.get.value
  }

  private def _submit_independent_review(episode: RecoveryEpisode, id: String, result: W.Result): Unit = {
    var properties = List.empty[Property]
    episode.prepare { call => for {
      retained <- call.goalWorkC(InstanceIdentity(id))
      order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]]
      input = order.request.input.get.value
      disposition = order.requirement.disposition.get
      role = input.operatingProfile.flatMap(_.dispatch).get.role
      reference = ContextReference("fixture-independent-integration-review", "1")
      reviewer = "fixture-independent-reviewer"
      evidence = ExecutionEvidence(Vector(reference), Some(reviewer), execution = Some(ExecutionObservation(
        disposition.placement, disposition.originContextIdentity, reviewer, role)))
      completion = ContinuationResult(retained.handle, order.request.runId, order.request.continuationId,
        order.request.expectedRevision, order.request.context.snapshot, TypedValue(W.resultCodec.typeIdentity, result),
        reference, Vector.empty, evidence)
      binding <- ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, completion)
      _ <- call.evidenceC(NativeExternalEvidence.Purpose.GoalReview,
        ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision), reference, reviewer, binding)
      wire <- NativeWorkflowOperationInputFixture.submissionC(completion)
    } yield { properties = wire; () } }
    episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", properties).accepted shouldBe true
  }

  private def _install_reviewer(episode: RecoveryEpisode, capture: Option[AiRecordRequest => Unit] = None)(respond: String => Record): Unit = {
    val socket = new WorkflowAiDispatch.ProviderRoutingSocket
    val provider = ComponentId("org.example.ConsumedReviewFixture")
    val runner = new AiRunner {
      def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
        Consequence.operationInvalid("Fixture handles native review only")
      def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
        Consequence.operationInvalid("Fixture handles native review only")
      def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
        val selected = for {
          raw <- request.metadata.get("ai.task.generic")
          wire <- io.circe.parser.parse(raw).toOption.map(_.hcursor)
          id <- wire.get[String]("id").toOption.filter(_.contains(":native-review-api:"))
          work <- wire.get[String]("workIdentity").toOption
          model <- wire.get[String]("thinkingModel").toOption
        } yield (id, work, model, wire.get[String]("routingPolicy").toOption)
        selected.fold(Consequence.operationInvalid[AiRecordResponse]("Fixture handles native review only")) {
          (attempt, work, thinking, routing) =>
            capture.foreach(_(request))
            val execution = Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> "gpt-oss:20b")
            val route = attempt + ":ollama"
            val receipt = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson,
              "request_id" -> attempt.asJson, "work_identity" -> work.asJson, "active_attempt_id" -> route.asJson,
              "attempts" -> Vector(Json.obj("attempt_id" -> route.asJson, "route" -> "local-ollama".asJson,
                "disposition" -> "completed".asJson, "receipt" -> execution.asJson)).asJson)
            Consequence.success(AiRecordResponse(respond(attempt), Some("gpt-oss:20b"), execution ++ Map(
              "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> attempt,
              "ai.task.thinking_model" -> thinking, "ai.task.disposition" -> "api-completed",
              "ai.task.route_attempts" -> receipt.noSpaces) ++ routing.map("ai.task.routing_policy" -> _)))
        }
      }
    }
    socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
      SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
        capabilities = Set("textus-ai.generic-dispatch.v1", WorkflowAiDispatch.phaseRoutingCapability), isDefault = true))))
    episode.component.withPort(Component.Port.input(socket).orElse(episode.component.port))
  }

  private def _provider_attempt(episode: RecoveryEpisode, attempt: String): A.Attempt = {
    var retained = Option.empty[A.Attempt]
    episode.prepare(call => for {
      catalog <- GoalPhaseRuntimeCatalog.loadC()
      storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
        SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"),
        _collection_("continuations"))
      reader <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, A.codec)
      saved <- reader.loadRetainedC(WorkflowMechanicalTransition.Reference(attempt + ":result", "1"))(using call.executionContext)
    } yield { retained = saved.map(_.receipt.payload.value); () })
    retained.getOrElse(fail("The provider result is missing from its original receipt"))
  }

  private def _provider_prompt(request: AiRecordRequest): String = {
    val supplier = request.properties.find(_.name == "textus-ai.generic-dispatch.encoder")
      .getOrElse(fail("The typed provider content supplier is absent")).value
      .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
    take(supplier.get())
  }

  private def _provider_materials(episode: RecoveryEpisode,
    reference: V.WorkflowRetainedWorkReference, attempt: String): Record =
    read_control_value[V.WorkflowRetainedWorkReadResult](take(episode.owner.executeOperationResponseInContext(
      ProtocolRequest.of(component = episode.component.name, service = WorkflowRetainedWork.serviceName,
        operation = WorkflowRetainedWork.readOperation, properties = List(
          Property("input", reference.toRecord(), None),
          Property("view", GoalPhaseProviderMaterials.viewPrefix + attempt, None))), episode.actor))).response

  private def _provider_body(episode: RecoveryEpisode, materials: Record): V.EvidenceReadResult = {
    val reference = materials.getAny("bodyEvidence").collect { case value: Record => value }
      .getOrElse(fail("Provider materials have no public body Evidence reference"))
    val input = V.EvidenceReadInput(reference.getString("identity").get, reference.getString("revision"))
    read_control_value[V.EvidenceReadResult](take(episode.owner.executeOperationResponseInContext(
      ProtocolRequest.of(component = episode.component.name, service = "EvidenceService", operation = "readEvidence",
        properties = List(Property("input", input.toRecord(), None))), episode.actor)))
  }

  "Ordinary GoalPhase Advance" should {
    "replace repeated provider scope with independent review before and after Human resumption without repeating checks" in {
      Given("a provider that repeats its request for the complete review scope")
      val root = freshRecoveryRoot("consumed-provider-followup")
      val finding = "Add an integration test proving that the public operation persists the source update."
      val answer = H.Answer("ResumeAssignedWork", "Use the current producer and require the integration test through the public operation.")
      var sends = Vector.empty[String]
      var id = ""
      var fresh = ""
      var revision = 0L
      var resumed = Option.empty[InstanceRecord]
      var issue = ""
      withRecoveryEpisode(root, initialize = true, additionalParameters = _parameters) { episode =>
        _install_reviewer(episode) { attempt =>
          sends :+= attempt
          Record.dataAuto("outcome" -> "decision-needed", "summary" -> "Review the complete scope",
            "findings" -> Vector.empty[String], "reviewFollowup" -> Record.dataAuto("kind" -> "review-scope"))
        }
        id = episode.start().sessionId
        episode.advance(id).work.map(_.kind) shouldBe Some("ImplementStep")
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        _submit_edit(episode, id)

        When("Advance encounters the completed duplicate")
        val review = episode.advance(id)
        Then("one independent review replaces it while the successful Compile stays retained")
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        sends.distinct.size shouldBe 2
        fresh = review.issuedWorkContext.get.continuationId
        compileExecutions(root).size shouldBe 1
        val record = episode.current(id)
        revision = record.revision.value
        record.history.count(_.causation.value.startsWith(GoalPhaseConsumedReviewRecovery.cause)) shouldBe 1
        review.repairProgress.get.ordinaryCount shouldBe 0
      }
      withRecoveryEpisode(root, additionalParameters = _parameters) { episode =>
        Given("the first replacement remains pending after the runtime reopens")
        val review = episode.advance(id)
        review.issuedWorkContext.map(_.continuationId) shouldBe Some(fresh)
        episode.current(id).revision.value shouldBe revision
        compileExecutions(root).size shouldBe 1
        sends.distinct.size shouldBe 2

        When("the independent reviewer returns a substantive finding without requesting a follow-up action")
        val decision = W.Result("decision-needed", "The public operation still lacks an integration test", Vector(finding))
        _submit_independent_review(episode, id, decision)
        val question = episode.advance(id)

        Then("the ordinary Human can resume the same checked Step")
        question.kind shouldBe "Human"
        question.human.get.choices should contain ("ResumeAssignedWork")
        val input = _submit_human_answer(episode, question, answer, "fixture-resume-integration-review")
        input.result shouldBe decision
        issue = input.work.issues.toVector.flatMap(_.issues).find(_.summary == finding)
          .getOrElse(fail("The Human decision did not retain the integration-test finding")).identity
        resumed = Some(episode.current(id))
      }
      withRecoveryEpisode(root, additionalParameters = _parameters) { episode =>
        Given("the accepted Human answer and a new provider response that covers the real issue but repeats the used scope")
        _install_reviewer(episode) { attempt =>
          sends :+= attempt
          Record.dataAuto("outcome" -> "decision-needed", "summary" -> "Review the complete scope again",
            "findings" -> Vector.empty[String], "reviewFollowup" -> Record.dataAuto("kind" -> "review-scope"),
            "issueReport" -> V.GoalPhaseIssueReport(Vector(V.GoalPhaseIssueDisposition(
              issue, "NOT_REVIEWED", "The integration-test finding remains open.", None)), Vector.empty).toRecord())
        }

        When("ordinary Advance reads the retained answer in a fresh runtime")
        val review = episode.advance(id)

        Then("one independent replacement keeps the Human rationale, original candidate, passed check and consumed scope")
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        review.message should include ("already used for this candidate")
        review.issuedWorkContext.get.continuationId should not be (fresh)
        sends.distinct.size shouldBe 3
        val checked = _provider_attempt(episode, sends.head).binding
        val returned = _provider_attempt(episode, sends.last)
        returned.outcome.flatMap(_.result).flatMap(_.reviewFollowup).map(_.kind) shouldBe Some("review-scope")
        returned.binding.candidate shouldBe checked.candidate
        returned.binding.checksReceipt shouldBe checked.checksReceipt
        review.work.flatMap(_.review).toVector.flatMap(_.checks).map(check => check.identity -> check.exitCode) shouldBe
          Vector("compile" -> Some(0))
        review.repairProgress.get.ordinaryCount shouldBe 0
        review.repairProgress.get.automaticCount shouldBe 0
        episode.prepare(call => call.goalWorkC(InstanceIdentity(id)).map { retained =>
          val order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]]
          val input = order.request.input.get.value
          order.requirement.disposition.map(_.independence) shouldBe Some(ExecutionIndependence.Required)
          input.candidate shouldBe Some(checked.candidate)
          input.checksReceipt shouldBe Some(checked.checksReceipt)
          input.decisionContext.map(context => context.choice -> context.rationale) shouldBe Some(answer.choice -> answer.rationale)
          input.decisionContext.toVector.flatMap(_.requestingResult.findings) shouldBe Vector(finding)
        })
        val current = episode.current(id)
        val previous = resumed.get
        current.history.take(previous.history.size) shouldBe previous.history
        current.history.count(_.causation.value.startsWith(GoalPhaseConsumedReviewRecovery.cause)) shouldBe 2
        episode.advance(id).issuedWorkContext shouldBe review.issuedWorkContext
        episode.current(id).revision shouldBe current.revision
        sends.size shouldBe 3
        compileExecutions(root).size shouldBe 1
      }
    }

    "replace a conclusively returned review with missing and foreign issue coverage once on the checked repair candidate" in {
      Given("a valid provider finding and a repair that explicitly accounts for the issued REVIEW issue")
      val root = freshRecoveryRoot("provider-review-coverage-refusal")
      val foreign = "issue-foreign"
      var id = ""
      var sends = Vector.empty[String]
      var replacement = Option.empty[V.GoalPhaseAdvanceResult]
      var completed = Option.empty[A.Attempt]
      var revision = 0L
      withRecoveryEpisode(root, initialize = true, additionalParameters = _parameters) { episode =>
        _install_reviewer(episode) { attempt =>
          sends :+= attempt
          if (sends.size == 1)
            Record.dataAuto("outcome" -> "repair", "summary" -> "The selected wording needs a repair",
              "findings" -> Vector("Correct the inaccurate wording in value.txt"))
          else
            Record.dataAuto("outcome" -> "decision-needed", "summary" -> "Returned with foreign issue coverage",
              "findings" -> Vector.empty[String], "issueReport" -> V.GoalPhaseIssueReport(Vector(
                V.GoalPhaseIssueDisposition(foreign, "NOT_REVIEWED", "This issue was never issued.", None)), Vector.empty).toRecord())
        }
        id = episode.start().sessionId
        episode.advance(id).work.map(_.kind) shouldBe Some("ImplementStep")
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        _submit_edit(episode, id)
        val repair = episode.advance(id)
        withClue(repair.message) { repair.work.map(_.kind) shouldBe Some("RepairStep") }
        Files.writeString(root.resolve("repository/value.txt"), "corrected semantic change\n")
        val issue = _submit_edit(episode, id, repair = true).getOrElse(fail("The assigned repair has no REVIEW issue"))

        When("the next provider completes but reports another issue in place of the issued issue")
        val review = episode.advance(id)

        Then("one independent replacement names the refusal and retains the original provider result and repaired candidate")
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        review.repairProgress.get.ordinaryCount shouldBe 1
        sends.distinct.size shouldBe 2
        val actual = _provider_attempt(episode, sends.last)
        actual.outcome.map(_.status) shouldBe Some("completed")
        actual.outcome.flatMap(_.result).flatMap(_.issueReport).toVector.flatMap(_.dispositions.map(_.issueIdentity)) shouldBe Vector(foreign)
        review.work.flatMap(_.candidate).map(_.tree) shouldBe Some(actual.binding.candidate.tree)
        review.work.flatMap(_.review).toVector.flatMap(_.checks).map(check => check.identity -> check.exitCode) shouldBe
          Vector("compile" -> Some(0))
        review.message should include (issue)
        review.message should include (foreign)
        review.message should include ("RESOLVED")
        episode.prepare(call => call.goalWorkC(InstanceIdentity(id)).map { retained =>
          val order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]]
          order.requirement.disposition.map(_.independence) shouldBe Some(ExecutionIndependence.Required)
          order.request.input.flatMap(_.value.checksReceipt) shouldBe Some(actual.binding.checksReceipt)
        })
        compileExecutions(root).size shouldBe 2
        val current = episode.current(id)
        current.history.count(_.causation.value.startsWith(GoalPhaseConsumedReviewRecovery.cause)) shouldBe 1
        replacement = Some(review)
        completed = Some(actual)
        revision = current.revision.value
      }
      withRecoveryEpisode(root, additionalParameters = _parameters) { episode =>
        _install_reviewer(episode) { attempt =>
          sends :+= attempt
          fail("A completed provider attempt must not dispatch again")
        }
        When("ordinary Advance reads the replacement twice after runtime restart")
        val first = episode.advance(id)
        val second = episode.advance(id)
        Then("it reuses the same WorkOrder without additional provider attempts, validation, or a semantic admission")
        Vector(first, second).foreach { result =>
          result.issuedWorkContext shouldBe replacement.get.issuedWorkContext
          result.repairProgress shouldBe replacement.get.repairProgress
        }
        episode.current(id).revision.value shouldBe revision
        Some(_provider_attempt(episode, sends.last)) shouldBe completed
        compileExecutions(root).size shouldBe 2
        sends.size shouldBe 2
      }
    }

    "supply one independent review with retained Test and source evidence from a descendant candidate after repair renewal" in {
      import GoalPhaseReviewEvidenceRecovery.Request
      import GoalPhaseReviewMaterial.{Selection, SourceRange}
      import RepositorySyncManagedGitObservation as Git

      Given("independent reviews with a recurring evidence issue, an ordinary repair window, and actual caller repairs")
      val root = freshRecoveryRoot(_evidence_fixture)
      val repository = root.resolve("repository")
      val product = repository.resolve("value.txt")
      val planning = "planning.md"
      val executions = root.resolve("sbt-executions.txt")
      val finding = "The selected wording and its producer check need complete evidence. This is an evidence-only finding."
      var session = ""
      var issue = ""
      var sends = Vector.empty[String]
      var prompts = Vector.empty[String]
      var recovery = Option.empty[Request]
      var nextrevision = 0L
      var lastreview = Option.empty[A.Attempt]
      var priorattempt = ""
      var reviewsbefore = 0
      var checkexecutions = Vector.empty[String]
      var successor = Option.empty[V.WorkflowRetainedWorkReference]
      var initialmaterials = Option.empty[Record]
      withRecoveryEpisode(root, initialize = true, additionalParameters = _evidence_parameters, fullTest = true) { episode =>
        _install_reviewer(episode, Some(request => if (recovery.nonEmpty) prompts :+= _provider_prompt(request))) { attempt =>
          sends :+= attempt
          sends.size match {
            case 1 => Record.dataAuto("outcome" -> "repair", "summary" -> "Repair the wording",
              "findings" -> Vector(finding))
            case 2 | 3 | 4 => Record.dataAuto("outcome" -> "repair", "summary" -> "The same evidence remains incomplete",
              "findings" -> Vector(finding), "issueReport" -> V.GoalPhaseIssueReport(Vector(
                V.GoalPhaseIssueDisposition(issue, "RECURRING", "The original evidence gap recurs.", Some(1))), Vector.empty).toRecord())
            case 5 => Record.dataAuto("outcome" -> "decision-needed", "summary" -> "Review material received",
              "findings" -> Vector.empty[String], "issueReport" -> V.GoalPhaseIssueReport(Vector(
                V.GoalPhaseIssueDisposition(issue, "NOT_REVIEWED", "No verdict given; preserve the existing issue.", None)), Vector.empty).toRecord(),
              "reviewFollowup" -> Record.dataAuto("kind" -> "human-decision", "question" -> "How should this remaining issue be resolved?"))
            case _ => fail("Review evidence resubmission must issue only one successor")
          }
        }
        var starthead = ""
        episode.prepare(call => Git.observeC(call.core).map(value => { starthead = value.head; () }))
        session = episode.start().sessionId
        episode.advance(session).work.map(_.kind) shouldBe Some("ImplementStep")
        Files.writeString(product, "selected semantic change\n")
        _submit_edit(episode, session)
        val first = episode.advance(session)
        withClue(first.message) { first.work.map(_.kind) shouldBe Some("RepairStep") }
        Files.writeString(product, "first repair\n")
        issue = _submit_edit(episode, session, repair = true).getOrElse(fail("The caller repair did not receive its original issue"))
        val second = episode.advance(session)
        withClue(second.message) { second.work.map(_.kind) shouldBe Some("RepairStep") }
        Files.writeString(product, "second repair\n")
        _submit_edit(episode, session, repair = true) shouldBe Some(issue)
        val question = episode.advance(session)
        withClue(question.message) { question.kind shouldBe "Human" }
        question.human.get.choices shouldBe Vector("ContinueRepairs", "Defer", "Cancel")
        question.repairProgress.get.ordinaryCount shouldBe 2
        val exhausted = episode.current(session)
        _submit_human_answer(episode, question,
          H.Answer("ContinueRepairs", "Open the next fixture repair window"), "fixture-review-evidence-repair-window-human")
        val renewed = episode.advance(session)
        withClue(renewed.message) { renewed.work.map(_.kind) shouldBe Some("RepairStep") }
        renewed.repairProgress.get.ordinaryCount shouldBe 1
        renewed.repairProgress.get.automaticCount shouldBe 1
        Files.writeString(product, "corrected semantic change\n")
        _submit_edit(episode, session, repair = true) shouldBe Some(issue)

        And("an independent planning commit after the renewed repair return advances HEAD outside the selected Step")
        Files.writeString(repository.resolve(planning), "# Later planning record\n")
        take(_run_setup_command_(Vector("-C", repository.toString, "add", "--", planning)))
        take(_run_setup_command_(Vector("-C", repository.toString, "-c", "user.name=Fixture",
          "-c", "user.email=fixture@example.invalid", "commit", "--only", "-m", "Record fixture planning", "--", planning)))

        And("the fresh Test passes and re-review leaves the same evidence issue with an unclaimed caller repair")
        val pending = episode.advance(session)
        withClue(pending.message) { pending.work.map(_.kind) shouldBe Some("RepairStep") }
        reviewsbefore = sends.size
        reviewsbefore shouldBe 4
        priorattempt = sends.last
        val returned = _provider_attempt(episode, priorattempt)
        lastreview = Some(returned)
        returned.outcome.flatMap(_.result).flatMap(_.issueReport).toVector.flatMap(_.dispositions).map(entry =>
          entry.issueIdentity -> entry.disposition) shouldBe Vector(issue -> "RECURRING")
        val frontier = episode.current(session)
        frontier.history.take(exhausted.history.size) shouldBe exhausted.history
        val ordinal = pending.repairProgress.get.ordinaryCount
        ordinal shouldBe 2
        episode.prepare { call => for {
          actual <- Git.observeC(call.core)
          commit <- Git.commitC(call.core, actual.head)
          index <- Git.indexTreeC(call.core)
        } yield {
          actual.head should not be (starthead)
          commit.parents shouldBe Vector(starthead)
          returned.binding.candidate.head shouldBe actual.head
          returned.binding.candidate.tree shouldBe index
          ()
        } }
        val receipt = returned.binding.checksReceipt
        val source = receipt.stripPrefix(session + ":ordered-validation:").stripSuffix(":validation")
        val checked = episode.retained(session, source, "validation").getOrElse(fail("The original passed Test is not retained"))
        val check = checked.payload.receipts.find(_.identity == "test").getOrElse(fail("The retained Test receipt is absent"))
        val stdout = episode.managedOutput(check)._1
        stdout should include ("PRODUCT_CHECK_PASSED")
        checkexecutions = Files.readString(executions).linesIterator.toVector
        checkexecutions.size shouldBe 4
        episode.prepare { call => WorkflowRetainedWork.referenceC(pending.issuedWorkContext.get, call.core).map { reference =>
          recovery = Some(Request(WorkflowRetainedWork.resource(reference), returned.binding.candidate, receipt, Vector(issue),
            Selection(Vector("test"), Vector.empty, Vector(SourceRange("value.txt", 1, 1)))))
        } }
        val requested = recovery.get
        def _arguments_(request: Request): List[Property] = NativeWorkflowOperationInputFixture.advance(session) :+
          Property("reviewEvidenceRecovery", request.asJson.noSpaces, None)

        When("the participant submits changed bindings and an unavailable check before making the exact evidence selection")
        val altered = Vector(requested.copy(candidate = requested.candidate.copy(tree = "f" * 40)),
          requested.copy(checksReceipt = receipt + "-crossed"))
        altered.foreach(value => episode.call("advanceGoalPhase", _arguments_(value)).isSuccess shouldBe false)
        val unavailable = requested.copy(material = Selection(Vector.empty, Vector.empty, Vector(SourceRange("value.txt", 999, 999))))
        episode.call("advanceGoalPhase", _arguments_(unavailable)) match {
          case Consequence.Failure(conclusion) =>
            conclusion.show should include ("Review evidence resubmission has no available selected material")
          case _ => fail("Unavailable evidence must not supersede the issued repair")
        }
        val refused = episode.current(session)
        refused.revision shouldBe frontier.revision
        refused.history shouldBe frontier.history
        refused.suspension shouldBe frontier.suspension
        val retained = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", _arguments_(requested))
        val selected = episode.current(session)
        val repeated = episode.invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", _arguments_(requested))

        Then("a single selection is retained before any review or check executes")
        retained.kind shouldBe "Wait"
        repeated.kind shouldBe "Wait"
        selected.history.dropRight(1) shouldBe frontier.history
        val replayed = episode.current(session)
        replayed.revision shouldBe selected.revision
        replayed.history shouldBe selected.history
        replayed.suspension shouldBe selected.suspension
        sends.size shouldBe reviewsbefore
        Files.readString(executions).linesIterator.toVector shouldBe checkexecutions

        When("ordinary Advance sends the selected materials to the next independent provider")
        val review = episode.advance(session)

        Then("the provider's actual encoded prompt contains the exact passed output and candidate-linked source text")
        review.repairProgress.get.ordinaryCount shouldBe ordinal
        sends.distinct.size shouldBe reviewsbefore + 1
        prompts.size shouldBe 1
        val packet = io.circe.parser.parse(prompts.head.linesIterator.toVector.last).fold(error => fail(error.message), identity)
        val material = packet.hcursor.downField("reviewMaterial")
        material.get[String]("validationReceipt").toOption shouldBe Some(receipt)
        material.downField("candidate").get[String]("head").toOption shouldBe Some(requested.candidate.head)
        material.downField("candidate").get[String]("tree").toOption shouldBe Some(requested.candidate.tree)
        val output = material.downField("checks").downArray
        output.get[String]("executionId").toOption shouldBe Some(check.managedSbt.get.intent.executionId.value)
        output.get[String]("stdout").toOption shouldBe Some(stdout)
        val range = material.downField("sourceRanges").downArray
        range.get[String]("path").toOption shouldBe Some("value.txt")
        range.get[Int]("firstLine").toOption shouldBe Some(1)
        range.get[Int]("lastLine").toOption shouldBe Some(1)
        range.get[String]("text").toOption shouldBe Some("corrected semantic change")

        When("the participant reads the exact successor WorkOrder and its body through the public Evidence service")
        val resource = packet.hcursor.get[String]("workResource").toOption
          .getOrElse(fail("The selected prompt has no exact successor WorkOrder resource"))
        val reference = WorkflowRetainedWork.publicReference(take(WorkflowRetainedWork.decodeResourceC(resource)))
        successor = Some(reference)
        val materials = _provider_materials(episode, reference, sends.last)
        initialmaterials = Some(materials)
        val body = _provider_body(episode, materials)
        val crossed = _provider_materials(episode, reference, priorattempt)

        Then("the body matches the actual runner supplier and the earlier attempt cannot supply material for this work")
        materials.getString("dispatchBoundary") shouldBe Some("runner-reply-bound")
        materials.getString("transportDelivery") shouldBe Some("unobserved")
        materials.getString("checksReceipt") shouldBe Some(receipt)
        materials.getString("bodyStatus") shouldBe Some("archived")
        body.status shouldBe "found"
        body.text shouldBe Some(prompts.head)
        _provider_materials(episode, reference, sends.last) shouldBe materials
        crossed.getString("status") shouldBe Some("unavailable")
        crossed.getAny("bodyEvidence") shouldBe empty

        episode.call("advanceGoalPhase", _arguments_(requested)).isSuccess shouldBe false
        val current = episode.current(session)
        current.history.count(_.causation.value.startsWith(GoalPhaseReviewEvidenceRecovery.cause)) shouldBe 1
        _provider_attempt(episode, priorattempt) shouldBe returned
        Files.readString(executions).linesIterator.toVector shouldBe checkexecutions
        nextrevision = current.revision.value
      }
      withRecoveryEpisode(root, additionalParameters = _evidence_parameters, fullTest = true) { episode =>
        _install_reviewer(episode)(_ => fail("Reopening the successor must not invoke another reviewer"))
        When("ordinary Advance collects the successor and the participant reads its material after runtime restart")
        val first = episode.advance(session)
        val second = episode.advance(session)
        val materials = _provider_materials(episode, successor.get, sends.last)
        val body = _provider_body(episode, materials)

        Then("both Advances and the repeated read retain the original frontier and material without further effects")
        second.issuedWorkContext shouldBe first.issuedWorkContext
        second.condition shouldBe first.condition
        Some(materials) shouldBe initialmaterials
        body.text shouldBe Some(prompts.head)
        episode.current(session).revision.value shouldBe nextrevision
        Some(_provider_attempt(episode, priorattempt)) shouldBe lastreview
        Files.readString(executions).linesIterator.toVector shouldBe checkexecutions
        sends.size shouldBe reviewsbefore + 1
      }
    }
  }
}
