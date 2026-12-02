package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.RuntimeConfig
import org.goldenport.cncf.log.{LogBackend, LogBackendHolder}
import scala.util.control.NonFatal

/** Live correlation for bounded repair activity. Evidence references point to
  * the workflow's retained records.
  * @since   Nov. 28, 2026
  * @version Dec.  3, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseRepairExecutionLog {
  def record(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, attempt: String,
    tool: String, event: String, reason: String, evidence: Option[String] = None,
    workKind: Option[String] = None, continuation: Option[String] = None,
    alternative: Option[String] = None): Unit = try {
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
      "workKind" -> workKind.asJson,
      "continuation" -> continuation.asJson,
      "tool" -> tool.asJson,
      "event" -> event.asJson,
      "reason" -> reason.asJson,
      "alternative" -> alternative.asJson,
      "evidence" -> evidence.asJson).noSpaces
    val backend = LogBackendHolder.backend.collect { case file: LogBackend.FileLogBackend => file }
      .getOrElse(LogBackend.FileLogBackend(checkout.resolve("target/sm-workflow/logs/repair-events.jsonl").toString))
    backend.writeLine(line)
  } catch {
    case NonFatal(_) => System.err.println("sm-workflow could not write a repair execution event")
  }

  /** Show the local outcome before the ordinary AI or caller repair is evaluated. */
  def reportLocalRepairFallback(step: String, outcome: String): Unit =
    System.err.println("[sm-workflow-local-repair-event] " + Json.obj(
      "step" -> step.asJson, "outcome" -> outcome.asJson).noSpaces)

  def disabledProviders(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, attempt: String, workKind: String,
    continuation: Option[String]): Unit =
    for {
      subsystem <- core.component.flatMap(_.subsystem).toVector
      (provider, key) <- Vector("local-ollama" -> "textus.ai.bounded-task.local-ollama",
        "openai" -> "textus.ai.bounded-task.openai")
      if RuntimeConfig.getString(subsystem.configuration, key).contains("false")
    } record(core, declaration, session, step, candidate, request, attempt, provider, "skip",
      "provider-explicitly-disabled", Some("effective-configuration:" + key), Some(workKind), continuation)

  /** Project finite, attributable provider facts from the existing retained
    * provider receipt. A route disposition is not a process-start receipt. */
  def providerOutcome(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, continuation: String, attempt: String, workKind: String,
    status: String, reason: String, evidence: String, facts: Option[Json]): Unit = {
    val event = status match {
      case "not-dispatched" => "not-dispatched"
      case "uncertain" => "outcome-unknown"
      case _ => "result"
    }
    disabledProviders(core, declaration, session, step, candidate, continuation, attempt, workKind, Some(continuation))
    record(core, declaration, session, step, candidate, continuation, attempt,
      "included-ai", event, reason, Some(evidence), Some(workKind), Some(continuation))
    for {
      receipt <- facts
      raw <- receipt.hcursor.get[String]("ai.task.route_attempts").toOption
      if raw.length <= 65536
      json <- io.circe.parser.parse(raw).toOption
      cursor = json.hcursor
      if cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1")
      attempts <- cursor.get[Vector[Json]]("attempts").toOption
      if attempts.size <= 16
      entry <- attempts
      item = entry.hcursor
      identity <- item.get[String]("attempt_id").toOption.filter(_.matches("[A-Za-z0-9:_.+@#/-]{1,512}"))
      route <- item.get[String]("route").toOption.filter(Set("local-ollama", "openai-daily", "openai-complimentary-monthly"))
      disposition <- item.get[String]("disposition").toOption.filter(Set("completed", "declined", "failed", "uncertain"))
    } record(core, declaration, session, step, candidate, continuation, identity, route,
      "route-result", disposition, Some(evidence), Some(workKind), Some(continuation))
  }

}
