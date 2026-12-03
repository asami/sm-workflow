package org.simplemodeling.textus.smworkflow.admission

import io.circe.{ACursor, Json}
import io.circe.syntax.*
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.RuntimeConfig
import org.goldenport.cncf.log.LogBackend
import scala.util.control.NonFatal

/** Live correlation for bounded work and its available AI routes. Evidence references point to
  * the workflow's retained records.
  * @since   Nov. 28, 2026
  * @version Dec.  3, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseRepairExecutionLog {
  val FILENAME = "ai-opportunities.jsonl"

  private val _exit_termination = "Exited\\((-?[0-9]{1,10})\\)".r

  def processTermination(termination: String): (String, String) = termination match {
    case "NotStarted" | "LaunchFailed" => "not-started" -> termination
    case _exit_termination(code) if code.toIntOption.exists(_.toString == code) => "launched" -> termination
    case "TimedOut" | "Cancelled" | "ArtifactLimitExceeded" => "launched" -> termination
    case "OutputLimitExceeded(Stdout)" => "launched" -> "output-limit-exceeded-stdout"
    case "OutputLimitExceeded(Stderr)" => "launched" -> "output-limit-exceeded-stderr"
    case "TerminationUnconfirmed" => "launch-unconfirmed" -> termination
    case _ => "launch-unconfirmed" -> "termination-unrecognized"
  }

  final case class Details(encodedBytes: Option[Long] = None, maximumBytes: Option[Long] = None,
    minimumBytes: Option[Long] = None, elapsedMillis: Option[Long] = None, httpStatus: Option[Int] = None) {
    def json: Json = Json.obj((Vector("encodedBytes" -> encodedBytes, "maximumBytes" -> maximumBytes,
      "minimumBytes" -> minimumBytes, "elapsedMillis" -> elapsedMillis, "httpStatus" -> httpStatus.map(_.toLong))
      .flatMap { case (key, value) => value.map(n => key -> Json.fromLong(n)) })*)
  }

  def record(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, attempt: String,
    tool: String, event: String, reason: String, evidence: Option[String] = None,
    workKind: Option[String] = None, continuation: Option[String] = None,
    alternative: Option[String] = None, disposition: Option[String] = None, details: Details = Details()): Unit = try {
    val checkout = declaration.target.root.toAbsolutePath.normalize()
    val line = Json.obj(
      "schemaVersion" -> "sm-workflow.ai-opportunity-event.v1".asJson,
      "timestamp" -> core.executionContext.clock.instant().toString.asJson,
      "checkout" -> checkout.toString.asJson,
      "session" -> session.asJson,
      "step" -> step.asJson,
      "candidate" -> candidate.asJson,
      "request" -> request.asJson,
      "opportunityId" -> request.asJson,
      "attempt" -> attempt.asJson,
      "workKind" -> workKind.asJson,
      "continuation" -> continuation.asJson,
      "tool" -> tool.asJson,
      "event" -> event.asJson,
      "reason" -> reason.asJson,
      "disposition" -> disposition.asJson,
      "details" -> details.json,
      "alternative" -> alternative.asJson,
      "evidence" -> evidence.asJson).noSpaces
    val path = checkout.resolve("target/sm-workflow/logs").resolve(FILENAME)
    synchronized { LogBackend.FileLogBackend(path.toString).writeLine(line) }
  } catch {
    case NonFatal(_) => System.err.println("sm-workflow could not write an AI opportunity event")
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

  def providerDispatch(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, continuation: String, attempt: String,
    workKind: String, evidence: String, bytes: Long, maximumBytes: Option[Long]): Unit = {
    val details = Details(encodedBytes = Some(bytes), maximumBytes = maximumBytes)
    Vector("candidate" -> "included-ai-preflight-admitted", "selected" -> "included-ai-preflight-admitted",
      "dispatch" -> "generic-invocation-requested").foreach { case (event, reason) =>
      record(core, declaration, session, step, candidate, request, attempt, "included-ai", event, reason,
        Some(evidence), Some(workKind), Some(continuation), details = details)
    }
  }

  /** Project finite, attributable provider facts from the existing retained
    * provider receipt. A route disposition is not a process-start receipt. */
  def providerOutcome(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, continuation: String, attempt: String, workKind: String,
    status: String, reason: String, evidence: String, facts: Option[Json]): Unit = {
    val event = status match {
      case "not-dispatched" => "not-dispatched"
      case "uncertain" => "outcome-unknown"
      case _ => "result"
    }
    val (reasoncode, details) = providerReason(reason, facts)
    disabledProviders(core, declaration, session, step, candidate, request, attempt, workKind, Some(continuation))
    record(core, declaration, session, step, candidate, request, attempt,
      "included-ai", event, reasoncode, Some(evidence), Some(workKind), Some(continuation),
      disposition = Some(status), details = details)
    recordProviderRoutes(core, declaration, session, step, candidate, request, continuation, attempt, workKind,
      status, reason, evidence, facts)
  }

  def recordProviderRoutes(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, continuation: String, attempt: String,
    workKind: String, status: String, reason: String, evidence: String, facts: Option[Json]): Unit =
    for {
      receipt <- facts
      projected <- receipt.hcursor.downField("ai.task.route_attempts").focus match {
        case Some(envelope) => envelope.asString.toVector.flatMap(providerEvents)
        case None => legacyProviderEvents(receipt, attempt, status, reason)
      }
    } record(core, declaration, session, step, candidate, request, projected.attempt, projected.route,
      projected.event, projected.reason, Some(evidence), Some(workKind), Some(continuation),
      disposition = Some(projected.disposition), details = projected.details)

  final case class ProviderEvent(attempt: String, route: String, event: String,
    reason: String, disposition: String, details: Details)

  def providerEvents(raw: String): Vector[ProviderEvent] = {
    val entries = for {
      stream <- Option(raw).filter(_.length <= 65536)
      if stream.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 65536
      json <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(stream).toOption
      cursor = json.hcursor
      if cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1")
      attempts <- cursor.get[Vector[Json]]("attempts").toOption.filter(_.size <= 16)
    } yield attempts
    entries.toVector.flatten.flatMap { entry =>
      val item = entry.hcursor
      val events = for {
        identity <- item.get[String]("attempt_id").toOption
          .filter(value => value.matches("[A-Za-z0-9:_.+@#/-]{1,512}") && !value.toLowerCase(java.util.Locale.ROOT).contains("sk-"))
        route <- item.get[String]("route").toOption.filter(Set("local-ollama", "openai-daily", "openai-complimentary-monthly"))
        disposition <- item.get[String]("disposition").toOption.filter(Set("completed", "declined", "failed", "uncertain"))
      } yield _provider_route_events(entry, identity, route, disposition)
      events.toVector.flatten
    }
  }

  private def _provider_route_events(entry: Json, identity: String, route: String, disposition: String): Vector[ProviderEvent] = {
    val item = entry.hcursor
    val size = item.downField("input_limit")
    val inputlimit = for {
      encoded <- size.get[Long]("encoded_bytes").toOption
      maximum <- size.get[Long]("maximum_bytes").toOption
      if maximum > 0 && maximum < encoded && encoded <= Int.MaxValue
    } yield encoded -> maximum
    val receipt = item.downField("receipt")
    val status = _http_status(receipt)
    val expected = if (route == "local-ollama") "ollama" else "openai"
    val completed = disposition == "completed" && receipt.get[String]("ai.execution.provider").contains(expected)
    val launched = _valid_http_request(receipt) || status.nonEmpty || completed
    val skipped = disposition == "declined" && (receipt.focus.isEmpty || inputlimit.nonEmpty)
    val reason = if (inputlimit.nonEmpty) "provider-input-size-limit"
      else item.get[String]("reason").toOption.map(value => providerReason(value, None)._1).getOrElse(disposition)
    val details = Details(inputlimit.map(_._1), inputlimit.map(_._2),
      elapsedMillis = item.get[Long]("elapsed_millis").toOption.filter(_ >= 0), httpStatus = status)
    def _event_(event: String, reason: String) = ProviderEvent(identity, route, event, reason, disposition, details)
    val decision = if (launched) Vector(_event_("selected", "provider-receipt-confirmed"),
      _event_("launched", "provider-receipt-confirmed"))
    else if (skipped) Vector(_event_("skip", reason))
    else Vector(_event_("launch-unconfirmed", reason))
    Vector(_event_("candidate", "provider-route-observed")) ++ decision :+ _event_("route-result", reason)
  }

  def legacyProviderEvents(facts: Json, attempt: String, status: String, reason: String): Vector[ProviderEvent] = {
    val receipt = facts.hcursor
    val provider = receipt.get[String]("ai.execution.provider").toOption
    val disposition = receipt.get[String]("ai.task.api_disposition").toOption
      .orElse(receipt.get[String]("ai.task.disposition").toOption) match {
      case Some("api-completed") => "completed"
      case Some("api-failed") => "failed"
      case Some("api-declined") => "declined"
      case _ => status match {
        case "completed" | "returned" => "completed"
        case "failed" | "terminated-failure" => "failed"
        case "declined" | "not-dispatched" => "declined"
        case _ => "uncertain"
      }
    }
    val route = provider.collect {
      case "ollama" => "local-ollama"
      case "openai" => receipt.get[String]("ai.usage.reservation_basis").toOption match {
        case Some("verified-daily-reservation") => "openai-daily"
        case Some("verified-promotional-credit-reservation") => "openai-complimentary-monthly"
        case _ => "openai"
      }
    }
    val httpstatus = _http_status(receipt)
    val launched = _valid_http_request(receipt) || httpstatus.nonEmpty || disposition == "completed"
    route.filter(_ => launched).toVector.flatMap { name =>
      val details = Details(httpStatus = httpstatus)
      val reasoncode = providerReason(reason, None)._1
      Vector("candidate" -> "provider-route-observed", "selected" -> "provider-receipt-confirmed",
        "launched" -> "provider-receipt-confirmed", "route-result" -> reasoncode).map { case (event, code) =>
        ProviderEvent(attempt, name, event, code, disposition, details)
      }
    }
  }

  private def _http_status(receipt: ACursor): Option[Int] =
    receipt.get[Int]("ai.provider.http.status").toOption
      .orElse(receipt.get[String]("ai.provider.http.status").toOption.filter(_.matches("[1-5][0-9][0-9]")).map(_.toInt))
      .orElse(receipt.downField("providerHttp").get[Int]("status").toOption)
      .filter(code => code >= 100 && code <= 599)

  private def _valid_http_request(receipt: ACursor): Boolean =
    receipt.get[String]("ai.provider.http.request-id").toOption
      .orElse(receipt.downField("providerHttp").get[String]("requestId").toOption)
      .exists(_.matches("req_[A-Za-z0-9_-]{1,128}"))

  private val _preflight_sizes = Vector(
    "package-size-limit: request=([0-9]{1,10}) bytes, limit=([0-9]{1,10}) bytes".r,
    "Serialized AI packet exceeds limit: ([0-9]{1,10}) > ([0-9]{1,10}) bytes".r,
    "Common input exceeds byte limit \\(([0-9]{1,10}) UTF-8 bytes, limit ([0-9]{1,10}) bytes\\)".r)

  private val _reason_codes = Map(
    "No candidate has verified eligibility and budget" -> "no-verified-candidate",
    "verified complimentary monthly reservation is unavailable" -> "verified-complimentary-monthly-reservation-unavailable",
    "strategic design requires verified daily route" -> "strategic-design-requires-verified-daily-route",
    "Provider output failed the structured result contract" -> "provider-structured-result-contract-failed",
    "actual producer mismatch or deadline expired" -> "producer-mismatch-or-deadline-expired",
    "inconsistent result" -> "inconsistent-result",
    "Verified allowance exhausted" -> "included-allowance-exhausted",
    "incomplete-context: no attributable candidate and selected checks" -> "incomplete-context",
    "incomplete-context: retained candidate does not cover the repair files" -> "incomplete-context",
    "incomplete-context: candidate diff cannot be attributed to all replacement files" -> "incomplete-context",
    "unsupported-work-shape: nonordinary Step repair" -> "unsupported-work-shape",
    "unsupported-work-shape: provider execution cannot satisfy the assigned completion contract" -> "unsupported-work-shape",
    "unsupported-work-shape: no ordinary failed check or original review finding" -> "unsupported-work-shape")

  private val _known_reasons = Set("runtime-api-route-not-selected", "independent-disposition-unavailable",
    "dependency-review-context-unavailable", "complete-review-package-unavailable", "complete-review-package-too-large",
    "runtime-scope-unavailable", "runtime-scope-or-policy-unavailable", "included-provider-result",
    "provider-declined", "provider-budget-blocked", "provider-terminal-failure", "provider-context-incomplete",
    "unsupported-provider-result", "provider-result-unbound", "provider-result-unconfirmed", "typed-result-not-admitted",
    "review-context-incomplete", "no-verified-candidate", "known-exhausted", "included-allowance-declined",
    "no-verified-included-allowance", "included-allowance-exhausted",
    "pre-dispatch-refusal", "terminal-provider-failure", "proposal-not-admitted", "proposal-no-longer-on-its-bound-frontier",
    "unsupported-repair-shape", "compiler-diagnostic-unavailable", "compiler-material-unavailable",
    "bounded-task-unavailable", "bounded-runner-unavailable", "ai.input-budget", "ai.cost-budget",
    "scope-unavailable: ownership", "scope-unavailable: candidate-identity", "scope-unavailable: selected-worktree",
    "scope-unavailable: selected-file-authority", "scope-unavailable: selected-file-content", "scope-unavailable: current-worktree")
    ++ WorkflowAiDispatch.RunnerRefusal.values.map(_.wire)

  def providerReason(reason: String, facts: Option[Json]): (String, Details) = {
    val reviewsize = for {
      receipt <- facts if reason == "complete-review-package-too-large"
      minimum <- receipt.hcursor.get[Long]("reviewPackageMinimumBytes").toOption
      limit <- receipt.hcursor.get[Int]("reviewPackageLimitBytes").toOption
      if limit > 0 && minimum > limit
    } yield Details(maximumBytes = Some(limit.toLong), minimumBytes = Some(minimum))
    val packagesize = _preflight_sizes.iterator.flatMap { pattern => reason match {
      case pattern(encoded, maximum) =>
        val actual = encoded.toLong
        val limit = maximum.toLong
        Option.when(limit > 0 && limit < actual && actual <= Int.MaxValue)(Details(Some(actual), Some(limit)))
      case _ => None
    }}.nextOption()
    reviewsize.map(reason -> _).orElse(packagesize.map("package-size-limit" -> _))
      .getOrElse(_reason_codes.getOrElse(reason, if (_known_reasons(reason)) reason else "provider-reason-unclassified") -> Details())
  }
}
