package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.log.{LogBackend, LogBackendHolder}
import scala.util.control.NonFatal

/** Live correlation for bounded repair activity. Evidence references point to
  * the workflow's retained records.
  * @since   Nov. 28, 2026
  * @version Nov. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseRepairExecutionLog {
  def record(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, attempt: String,
    tool: String, event: String, reason: String, evidence: Option[String] = None): Unit = try {
    val checkout = declaration.target.root.toAbsolutePath.normalize()
    val line = Json.obj(
      "schemaVersion" -> "sm-workflow.repair-execution-event.v1".asJson,
      "timestamp" -> core.executionContext.clock.instant().toString.asJson,
      "checkout" -> checkout.toString.asJson,
      "session" -> session.asJson,
      "step" -> step.asJson,
      "candidate" -> candidate.asJson,
      "request" -> request.asJson,
      "attempt" -> attempt.asJson,
      "tool" -> tool.asJson,
      "event" -> event.asJson,
      "reason" -> reason.asJson,
      "evidence" -> evidence.asJson).noSpaces
    val backend = LogBackendHolder.backend.collect { case file: LogBackend.FileLogBackend => file }
      .getOrElse(LogBackend.FileLogBackend(checkout.resolve("target/sm-workflow/logs/repair-events.jsonl").toString))
    backend.writeLine(line)
  } catch {
    case NonFatal(_) => System.err.println("sm-workflow could not write a repair execution event")
  }
}
