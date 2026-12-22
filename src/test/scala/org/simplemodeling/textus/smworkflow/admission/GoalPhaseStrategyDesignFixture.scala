package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.scalatest.matchers.should.Matchers
import org.simplemodeling.textus.smworkflow.value as V

/** Specification-owned Phase and Step designs admitted through the native
  * strategy operations, so a scenario can begin at its implementation work.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  */
private[admission] object GoalPhaseStrategyDesignFixture extends Matchers {
  def designs(plan: GoalPhaseOrderedProgression.Plan): (GoalPhaseStrategy.Design, GoalPhaseStepStrategy.Design) = {
    val phase = GoalPhaseStrategy.Design(plan.steps.map(step => GoalPhaseStrategy.Step(step.identity,
      Vector("Compile the declared fixture sources"), step.ownedPaths, step.dependencies,
      GoalPhaseStrategy.criteria(plan), Vector("Preserve the scenario's source and routing boundary"),
      step.checks, Vector("Check interactions with retained evidence"))), GoalPhaseStrategy.criteria(plan),
      Vector("Preserve independent review and mandatory validation"), plan.phaseChecks)
    val step = GoalPhaseStepStrategy.Design(plan.steps.head.ownedPaths,
      Vector("Keep the scenario's declared invariants"), Vector("Use the adopted Phase strategy"),
      Vector("Exercise the declared scenario without replacing its provider outcomes"),
      Vector("Read retained candidate and check receipts"), plan.steps.head.checks,
      Vector("Review interactions and repair regressions"), "Repair only the declared source paths")
    phase -> step
  }

  def admit(root: Path, session: String, caller: String, kind: String, design: Json, ready: V.GoalPhaseAdvanceResult,
    claim: V.GoalPhaseStrategicClaimInput => V.GoalPhaseStrategicClaimResult,
    submit: V.GoalPhaseStrategicObservationInput => V.GoalPhaseAdvanceResult): Unit = {
    ready.kind shouldBe "Wait"
    val summary = ready.controlSummary.get
    summary.getString("disposition") shouldBe Some("caller-ready")
    summary.getString("strategyKind") shouldBe Some(kind)
    val input = V.GoalPhaseStrategicClaimInput(session, summary.getString("strategyReference").get,
      summary.getString("sourceRevision").get, summary.getString("pendingRevision").get,
      summary.getString("attemptIdentity").get, caller)
    val ack = claim(input)
    val execution = "controlled-strategy-designer"
    val bytes = design.noSpaces
    val observation = Json.obj("schema" -> "sm-workflow.phase-design-observation.v1".asJson,
      "callerIdentity" -> ack.callerIdentity.asJson, "participantIdentity" -> ack.participantIdentity.asJson,
      "request" -> ack.strategyReference.asJson, "work" -> ack.attemptIdentity.asJson, "outcome" -> "completed".asJson,
      "rawObservation" -> Json.obj("launchReturn" -> Json.obj("task_name" -> execution.asJson),
        "terminalReturn" -> Json.obj("executorIdentity" -> execution.asJson, "status" -> "completed".asJson,
          "resultBytes" -> bytes.asJson), "observed" -> Json.obj("executorIdentity" -> execution.asJson),
        "designBytes" -> bytes.asJson))
    val receipt = GoalPhaseStrategy.CallerEvidence("sm-workflow.phase-design-caller-evidence.v1",
      "project-caller-observed", "goal-phase-dispatch.phase-design.v1", ack.sessionId, ack.strategyReference,
      ack.attemptIdentity, ack.sourceRevision, ack.pendingRevision, ack.claimRevision, ack.callerIdentity,
      ack.participantIdentity, observation)
    val capture = Json.obj("schema" -> "sm-workflow.phase-design-caller-capture.v1".asJson,
      "claimIdentity" -> Json.obj("sessionId" -> ack.sessionId.asJson, "strategyReference" -> ack.strategyReference.asJson,
        "attemptIdentity" -> ack.attemptIdentity.asJson, "claimRevision" -> ack.claimRevision.asJson),
      "state" -> receipt.asJson).noSpaces
    val directory = Files.createDirectories(root.resolve("repository/target/strategy-fixture"))
    val artifact = Files.writeString(directory.resolve(kind + ".json"), capture)
    val pointer = GoalPhaseStrategy.CallerResource("sm-workflow.phase-design-caller-resource.v1",
      artifact.toUri.toString, GoalPhaseStrategy.sha256(capture))
    val report = V.GoalPhaseStrategicObservationInput(ack.sessionId, ack.strategyReference, ack.sourceRevision,
      ack.claimRevision, ack.attemptIdentity, pointer.asJson.noSpaces)
    val result = submit(report)
    result.controlSummary.flatMap(_.getString("disposition")) shouldBe Some("adopted")
    result.controlSummary.flatMap(_.getString("observedModel")) shouldBe Some("unknown")
  }
}
