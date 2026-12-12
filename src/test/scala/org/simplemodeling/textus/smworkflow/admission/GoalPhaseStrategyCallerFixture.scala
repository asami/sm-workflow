package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Json}
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.Property
import org.goldenport.protocol.operation.OperationResponse
import org.scalatest.matchers.should.Matchers
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseOrderedProgression as O
import SplitPhaseExplicitPartitionFixture.take

/** Test-owned design results use the same caller claim and resource report as ordinary work.
  * @since   Dec. 11, 2026
  * @version Dec. 12, 2026
  */
private[admission] object GoalPhaseStrategyCallerFixture extends Matchers {
  private val _caller = "strategy-fixture-caller"

  def parameters(root: Path, caller: String = _caller): Map[String, String] = Map(
    GoalPhaseNativeExecution.logicalOrigin.name -> caller,
    "textus.resource.url.file.roots" -> root.toAbsolutePath.normalize.toString)

  type Operation = (String, List[Property]) => Consequence[OperationResponse]

  def adopt(root: Path, kind: String, ready: V.GoalPhaseAdvanceResult, caller: String = _caller)(run: Operation): V.GoalPhaseAdvanceResult = {
    val summary = ready.controlSummary.getOrElse(fail(s"Expected $kind design control data: ${ready.message}"))
    withClue(s"Expected a new $kind design: $summary\n") {
      ready.kind shouldBe "Wait"
      summary.getString("strategyKind") shouldBe Some(kind)
      summary.getString("disposition") shouldBe Some("caller-ready")
    }
    val claim = V.GoalPhaseStrategicClaimInput(ready.sessionId, summary.getString("strategyReference").get,
      summary.getString("sourceRevision").get, summary.getString("pendingRevision").get,
      summary.getString("attemptIdentity").get, caller)
    val ack = _result[V.GoalPhaseStrategicClaimResult](run("claimGoalPhaseStrategicAttempt", List(Property("input", claim, None))))
    val input = parse(ack.designInput).fold(error => fail(error.message), identity).hcursor.downField("binding")
    val bytes = (kind match {
      case "phase" => _phase_design(_decode(input.downField("plan").as[O.Plan]))
      case "step" => _step_design(_decode(input.downField("step").as[O.Step]))
      case other => fail(s"Unknown test design kind $other")
    }).noSpaces
    val executor = s"strategy-fixture-designer-$kind"
    val observation = Json.obj("schema" -> "sm-workflow.phase-design-observation.v1".asJson,
      "callerIdentity" -> ack.callerIdentity.asJson, "participantIdentity" -> ack.participantIdentity.asJson,
      "request" -> ack.strategyReference.asJson, "work" -> ack.attemptIdentity.asJson, "outcome" -> "completed".asJson,
      "rawObservation" -> Json.obj("launchReturn" -> Json.obj("task_name" -> executor.asJson),
        "terminalReturn" -> Json.obj("executorIdentity" -> executor.asJson, "status" -> "completed".asJson,
          "resultBytes" -> bytes.asJson), "observed" -> Json.obj("executorIdentity" -> executor.asJson),
        "designBytes" -> bytes.asJson))
    val evidence = GoalPhaseStrategy.CallerEvidence("sm-workflow.phase-design-caller-evidence.v1",
      "project-caller-observed", "goal-phase-dispatch.phase-design.v1", ack.sessionId, ack.strategyReference,
      ack.attemptIdentity, ack.sourceRevision, ack.pendingRevision, ack.claimRevision, ack.callerIdentity,
      ack.participantIdentity, observation)
    val capture = Json.obj("schema" -> "sm-workflow.phase-design-caller-capture.v1".asJson,
      "claimIdentity" -> Json.obj("sessionId" -> ack.sessionId.asJson, "strategyReference" -> ack.strategyReference.asJson,
        "attemptIdentity" -> ack.attemptIdentity.asJson, "claimRevision" -> ack.claimRevision.asJson),
      "state" -> evidence.asJson).noSpaces
    val directory = Files.createDirectories(root.resolve("target/strategy-fixture"))
    val artifact = Files.writeString(Files.createTempFile(directory, kind + "-", ".json"), capture)
    val pointer = GoalPhaseStrategy.CallerResource("sm-workflow.phase-design-caller-resource.v1",
      artifact.toUri.toString, GoalPhaseStrategy.sha256(capture))
    val report = V.GoalPhaseStrategicObservationInput(ack.sessionId, ack.strategyReference, ack.sourceRevision,
      ack.claimRevision, ack.attemptIdentity, pointer.asJson.noSpaces)
    val adopted = _result[V.GoalPhaseAdvanceResult](run("reportGoalPhaseStrategicObservation", List(Property("input", report, None))))
    withClue(s"Expected an adopted $kind design at ${ack.strategyReference}: ${adopted.message}\n") {
      adopted.controlSummary.flatMap(_.getString("disposition")) shouldBe Some("adopted")
    }
    adopted
  }

  private def _phase_design(plan: O.Plan): Json = {
    val criteria = GoalPhaseStrategy.criteria(plan)
    val steps = plan.steps.map(step => GoalPhaseStrategy.Step(step.identity, Vector(step.purpose), step.ownedPaths,
      step.dependencies, criteria, Vector("Preserve the declared source scope"), step.checks,
      Vector("Keep the selected checks and independent review attached to the actual candidate")))
    GoalPhaseStrategy.Design(steps, criteria, Vector("Preserve Step order and required acceptance"), plan.phaseChecks).asJson
  }

  private def _step_design(step: O.Step): Json = GoalPhaseStepStrategy.Design(step.ownedPaths,
    Vector("Preserve the declared source scope"), Vector(step.purpose), Vector("Meet the issued acceptance conditions"),
    Vector("Retain evidence from the declared checks and review"), step.checks,
    Vector("Verify the candidate against the selected purpose"), "Repair only within the selected Step scope").asJson

  private def _decode[A](result: Decoder.Result[A]): A = result.fold(error => fail(error.message), identity)

  private def _result[A: ValueReader](result: Consequence[OperationResponse]): A = take(result) match {
    case OperationResponse.RecordResponse(record) => take(summon[ValueReader[A]].readC(record))
    case other => fail(s"Expected a public strategy operation result: $other")
  }
}
