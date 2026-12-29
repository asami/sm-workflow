package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.Files
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId, ComponentInstanceId, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.*
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.record.Record
import org.goldenport.protocol.Property
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeReviewAttempt as A
import GoalPhaseNativeWork as W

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
      reference = ContextReference(if (repair) "profiled-fixture-repair" else "profiled-fixture-implementation", "1")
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

  private def _install_reviewer(episode: RecoveryEpisode)(respond: String => Record): Unit = {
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

  "Ordinary GoalPhase Advance" should {
    "keep a returned provider duplicate and issue one independently assigned review without repeating checks" in {
      Given("a provider that repeats its request for the complete review scope")
      val root = freshRecoveryRoot("consumed-provider-followup")
      var sends = Vector.empty[String]
      var id = ""
      var fresh = ""
      var revision = 0L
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
        val review = episode.advance(id)
        review.issuedWorkContext.map(_.continuationId) shouldBe Some(fresh)
        episode.current(id).revision.value shouldBe revision
        compileExecutions(root).size shouldBe 1
        sends.distinct.size shouldBe 2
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
  }
}
