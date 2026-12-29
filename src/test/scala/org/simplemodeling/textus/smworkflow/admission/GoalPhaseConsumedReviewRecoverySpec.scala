package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.Files
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.*
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.record.Record
import org.goldenport.protocol.Property
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeWork as W

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseConsumedReviewRecoverySpec extends AnyWordSpec with GoalPhaseValidationRecoveryOperationFixture {
  override protected def recoveryStrategyFixture: Boolean = true

  private def _submit_implementation_(episode: RecoveryEpisode, id: String): Unit = {
    var properties = List.empty[Property]
    episode.prepare { call => for {
      retained <- call.goalWorkC(InstanceIdentity(id))
      order = retained.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]]
      disposition = order.requirement.disposition.get
      role = order.request.input.get.value.operatingProfile.flatMap(_.dispatch).get.role
      executor = if (disposition.placement == ExecutionPlacement.Delegated) "fixture-editor" else disposition.originContextIdentity
      reference = ContextReference("profiled-fixture-implementation", "1")
      evidence = ExecutionEvidence(Vector(reference), Some(executor), execution = Some(ExecutionObservation(
        disposition.placement, disposition.originContextIdentity, executor, role)))
      submitted = ContinuationResult(retained.handle, order.request.runId, order.request.continuationId,
        order.request.expectedRevision, order.request.context.snapshot,
        TypedValue(W.resultCodec.typeIdentity, W.Result("completed", "Observed isolated fixture implementation", Vector.empty)),
        reference, Vector.empty, evidence)
      wire <- NativeWorkflowOperationInputFixture.submissionC(submitted)
    } yield { properties = wire; () } }
    episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", properties).accepted shouldBe true
  }

  "Ordinary GoalPhase Advance" should {
    "keep a returned provider duplicate and issue one independently assigned review without repeating checks" in {
      val root = freshRecoveryRoot("consumed-provider-followup")
      val parameters = Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision)
      var sends = Vector.empty[String]
      var id = ""
      var fresh = ""
      var revision = 0L
      withRecoveryEpisode(root, initialize = true, additionalParameters = parameters) { episode =>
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
                sends :+= attempt
                val execution = Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> "gpt-oss:20b")
                val route = attempt + ":ollama"
                val receipt = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson,
                  "request_id" -> attempt.asJson, "work_identity" -> work.asJson, "active_attempt_id" -> route.asJson,
                  "attempts" -> Vector(Json.obj("attempt_id" -> route.asJson, "route" -> "local-ollama".asJson,
                    "disposition" -> "completed".asJson, "receipt" -> execution.asJson)).asJson)
                val reply = Record.dataAuto("outcome" -> "decision-needed", "summary" -> "Review the complete scope",
                  "findings" -> Vector.empty[String], "reviewFollowup" -> Record.dataAuto("kind" -> "review-scope"))
                Consequence.success(AiRecordResponse(reply, Some("gpt-oss:20b"), execution ++ Map(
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
        id = episode.start().sessionId
        episode.advance(id).work.map(_.kind) shouldBe Some("ImplementStep")
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        _submit_implementation_(episode, id)

        val review = episode.advance(id)
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        sends.distinct.size shouldBe 2
        fresh = review.issuedWorkContext.get.continuationId
        compileExecutions(root).size shouldBe 1
        val record = episode.current(id)
        revision = record.revision.value
        record.history.count(_.causation.value.startsWith(GoalPhaseConsumedReviewRecovery.cause)) shouldBe 1
        review.repairProgress.get.ordinaryCount shouldBe 0
      }
      withRecoveryEpisode(root, additionalParameters = parameters) { episode =>
        val review = episode.advance(id)
        review.issuedWorkContext.map(_.continuationId) shouldBe Some(fresh)
        episode.current(id).revision.value shouldBe revision
        compileExecutions(root).size shouldBe 1
        sends.distinct.size shouldBe 2
      }
    }
  }
}
