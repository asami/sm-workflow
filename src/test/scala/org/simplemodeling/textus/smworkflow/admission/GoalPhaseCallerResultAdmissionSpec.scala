package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.Files
import org.goldenport.protocol.Property
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V

/**
  * @since   Dec.  5, 2026
  * @version Dec.  5, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseCallerResultAdmissionSpec
  extends AnyWordSpec with GivenWhenThen with GoalPhaseValidationRecoveryOperationFixture {
  "An issued GoalPhase Codex result" should {
    "record a native selection and admission pair for the same opportunity" in {
      val root = freshRecoveryRoot("goal-caller-admission")
      val origin = "bounded-spec-caller"
      withRecoveryEpisode(root, initialize = true,
        additionalParameters = BoundedWorkExecutionAdmissionFixture.logicalParameters) { episode =>
        val id = episode.start().sessionId
        val issued = episode.advance(id)
        val work = issued.work.get
        work.kind shouldBe "ImplementStep"
        val context = issued.issuedWorkContext.get
        val dispatch = DevelopmentOperationalView.json(work.operatingProfile.get).hcursor.downField("dispatch")
        val role = dispatch.get[String]("role").toOption.get
        val candidates = dispatch.get[Vector[String]]("candidates").toOption.get
        val log = root.resolve("repository/target/sm-workflow/logs").resolve(GoalPhaseRepairExecutionLog.FILENAME)
        def events(): Vector[Json] = Files.readString(log).linesIterator
          .map(line => parse(line).toOption.get)
          .filter(row => row.hcursor.get[String]("continuation").contains(context.continuationId)).toVector
        val before = events()
        val selection = before.filter(row => row.hcursor.get[String]("event").contains("selected") &&
          row.hcursor.get[String]("tool").contains("codex"))
        selection.size shouldBe 1

        def route(continuation: String): Json =
          Json.obj("schemaVersion" -> "sm-workflow.caller-route-observation.v1".asJson,
            "source" -> origin.asJson, "revision" -> context.expectedRevision.toLong.asJson,
            "state" -> Json.obj("schema" -> "sm-workflow.caller-dispatch.v1".asJson, "status" -> "RETURNED".asJson,
              "routeSelection" -> Json.obj("schema" -> "sm-workflow.caller-route-selection.v1".asJson,
                "session" -> id.asJson, "continuation" -> continuation.asJson,
                "kind" -> work.kind.asJson, "route" -> "codex".asJson,
                "disposition" -> "selected".asJson, "reason" -> "candidate-available".asJson),
              "request" -> Json.obj("session_id" -> id.asJson,
                "work" -> Json.obj("kind" -> work.kind.asJson, "step_identity" -> work.stepIdentity.asJson),
                "issued_work_context" -> Json.obj("run_id" -> context.runId.asJson,
                  "continuation_id" -> context.continuationId.asJson,
                  "expected_revision" -> context.expectedRevision.asJson,
                  "execution_requirement" -> Json.obj("disposition" ->
                    Json.obj("origin_context_identity" -> origin.asJson)))),
              "policy" -> Json.obj("candidates" -> candidates.asJson), "attempts" -> Json.arr(),
              "resolved" -> Json.obj("candidate" -> role.asJson)))

        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        val worker = "fixture-goal-implementer"
        val ref = V.WorkflowArtifactReference("fixture-goal-caller-result", "1")
        val result = NativeWorkflowOperationInputFixture.goalWorkResult(
          GoalPhaseNativeWork.Result("completed", "Fixture-owned implementation", Vector.empty))
        def properties(observation: Json): List[Property] = List(
          Property("sessionId", id, None), Property("issuedWorkContext", context, None),
          Property("result", result.toRecord(), None), Property("resultReference", ref, None),
          Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(ref), Some(worker), None,
            Some(V.WorkflowExecutionObservation("DELEGATED", origin, worker, role))), None),
          Property("callerRouteObservation", GoalPhaseNativeMetadata.record(observation), None))
        val operation = "submitGoalPhaseWorkResult"
        episode.call(operation, properties(route("other-continuation"))).isSuccess shouldBe false
        events() shouldBe before
        val exact = properties(route(context.continuationId))
        episode.invoke[V.GoalPhaseWorkSubmissionResult](operation, exact).accepted shouldBe true
        val after = events()
        after.take(before.size) shouldBe before
        val added = after.drop(before.size)
        added.size shouldBe 1
        val admission = added.head.hcursor
        Vector("checkout", "workflow", "session", "opportunityId", "continuation", "tool").foreach { field =>
          admission.get[String](field) shouldBe selection.head.hcursor.get[String](field)
        }
        admission.get[String]("event").toOption shouldBe Some("result-admitted")
        admission.get[String]("evidence").toOption shouldBe Some(ref.identity)
        after.exists(_.hcursor.get[String]("event").contains("launched")) shouldBe false
        episode.call(operation, exact).isSuccess shouldBe false
        events() shouldBe after
        compileExecutions(root) shouldBe empty
      }
    }
  }
}
