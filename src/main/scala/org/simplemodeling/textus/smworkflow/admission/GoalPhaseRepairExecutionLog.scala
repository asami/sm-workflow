package org.simplemodeling.textus.smworkflow.admission

import io.circe.{ACursor, Json}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import java.security.MessageDigest
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.RuntimeConfig
import org.goldenport.cncf.log.LogBackend
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{ExecutionPlacement, ExecutionRequirement, WorkflowContinuation, WorkflowInteraction}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import scala.util.control.NonFatal

/** Live correlation for bounded work and its available AI routes. Evidence references point to
  * the workflow's retained records.
  * @since   Nov. 28, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseRepairExecutionLog {
  val FILENAME = "ai-opportunities.jsonl"
  private val _schema = "sm-workflow.ai-opportunity-event.v1"

  enum Workflow(val wire: String) {
    case GoalPhase extends Workflow("goal-phase")
    case DelegateTask extends Workflow("delegate-task")
    case StandaloneFix extends Workflow("standalone-fix")
    case GoalTask extends Workflow("goal-task")
  }

  enum CallerRoute(val tool: String, val reason: String, val disposition: String) {
    case Codex extends CallerRoute("codex", "caller-route-issued", "selected")
    case Inline extends CallerRoute("caller-inline", "caller-inline-issued", "inline")
    case Delegated extends CallerRoute("caller-delegated", "caller-delegated-issued", "delegated")
    case Unspecified extends CallerRoute("caller", "caller-issued", "unspecified")
  }

  def callerRoute(requirement: ExecutionRequirement, profile: Option[GoalPhaseOperatingProfiles.Capture]): CallerRoute =
    requirement.disposition.map(_.placement) match {
      case Some(ExecutionPlacement.Delegated) if profile.exists(value =>
          value.dispatch.exists(_.placement == "DELEGATED") && value.dispatchDecision.exists(_.transport == "codex")) =>
        CallerRoute.Codex
      case Some(ExecutionPlacement.Delegated) => CallerRoute.Delegated
      case Some(ExecutionPlacement.Inline) => CallerRoute.Inline
      case _ => CallerRoute.Unspecified
    }

  def isPhaseCodexCaller(work: WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]): Boolean = work.current match {
    case order: WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request] =>
      callerRoute(order.requirement, order.request.input.flatMap(_.value.operatingProfile)) == CallerRoute.Codex
    case _ => false
  }

  final case class Opportunity(checkout: Path, workflow: Workflow, session: String, step: String,
    candidate: String, opportunityId: String, workKind: String) {
    def projection(continuation: String): Json = Json.obj(
      "checkout" -> checkout.toAbsolutePath.normalize().toString.asJson,
      "workflow" -> workflow.wire.asJson,
      "session" -> session.asJson,
      "step" -> step.asJson,
      "candidate" -> candidate.asJson,
      "opportunityId" -> opportunityId.asJson,
      "workKind" -> workKind.asJson,
      "continuation" -> continuation.asJson)
  }

  def phaseOpportunity(declaration: GoalPhaseNativeRun.Declaration, session: String, step: String,
    candidate: String, request: String, workKind: String): Opportunity =
    Opportunity(declaration.target.root, Workflow.GoalPhase, session, step, candidate, request, workKind)

  def phaseCallerOpportunity(checkout: Path, work: GoalPhaseNativeWork.Request, continuation: String,
    review: Option[GoalPhaseNativeReviewAttempt.Retained]): Opportunity = {
    val session = work.instanceIdentity
    val validation = work.checkFailure.map(failure => GoalPhaseCompilePackage.validationSource(session, failure.validation).identity)
    val reviewed = review.filter { value =>
      val binding = value.value.binding
      GoalPhaseNativeReviewAttempt.route(value.value) == GoalPhaseNativeReviewAttempt.Route.Codex &&
        binding.matches(work.copy(sourceRevision = (binding.revision - 1L).toString))
    }.map(_.value.binding.continuation)
    Opportunity(checkout, Workflow.GoalPhase, session, work.stepIdentity.getOrElse(work.selectedPlan.phase),
      work.candidate.map(_.tree).getOrElse(""), validation.orElse(reviewed).getOrElse(continuation), work.kind)
  }

  def phaseCallerProjection(result: V.GoalPhaseAdvanceResult, opportunity: Opportunity,
    continuation: String): V.GoalPhaseAdvanceResult = result.copy(work = result.work.map { work =>
    work.copy(operatingProfile = work.operatingProfile.map(profile => profile ++ Record.data(
      "aiOpportunity" -> GoalPhaseNativeMetadata.record(opportunity.projection(continuation)))))
  })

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

  final case class CodexSelection(model: String, effort: String, source: String) derives io.circe.Codec.AsObject

  private def _codex_selection(decision: Option[WorkflowAiDispatch.Decision]): Option[CodexSelection] =
    decision.filter(_.transport == "codex").map(value =>
      CodexSelection(value.model, value.effort, value.source.fold("workflow-policy")(_.wire)))

  private def _record_codex_observation(core: ActionCall.Core, opportunity: Opportunity, continuation: String,
      event: String, selected: CodexSelection, launch: Option[GoalPhasePhaseMetrics.CodexLaunch]): Unit = {
    val body = Json.obj("session" -> opportunity.session.asJson, "opportunityId" -> opportunity.opportunityId.asJson,
      "continuation" -> continuation.asJson, "event" -> event.asJson,
      "selection" -> selected.asJson, "confirmedLaunch" -> launch.asJson).dropNullValues
    if (!WorkflowAiDispatch.recordCodexObservationC(core, body).isSuccess)
      _record(core, opportunity, continuation, "codex", "caller-observation-not-mirrored",
        "textus-ai-caller-observation-unavailable", None, Some(continuation), disposition = Some("not-recorded"))
  }

  /** How the workflow judged the answer of one route. The answer itself is in the retained receipt. */
  final case class Evaluation(disposition: String, reason: Option[String], elapsedMillis: Option[Long])

  final case class Details(encodedBytes: Option[Long] = None, maximumBytes: Option[Long] = None,
    minimumBytes: Option[Long] = None, elapsedMillis: Option[Long] = None, httpStatus: Option[Int] = None,
    routePreflight: Option[GoalPhaseOperatingProfiles.ProviderBlock] = None, inputSizeMeasured: Option[Boolean] = None,
    providerConfiguration: Option[WorkflowAiDispatch.ConfigurationPreflight] = None,
    codexSelection: Option[CodexSelection] = None, confirmedCodexLaunch: Option[GoalPhasePhaseMetrics.CodexLaunch] = None,
    evaluation: Option[Evaluation] = None) {
    def json: Json = {
      val numbers = Vector("encodedBytes" -> encodedBytes, "maximumBytes" -> maximumBytes,
      "minimumBytes" -> minimumBytes, "elapsedMillis" -> elapsedMillis, "httpStatus" -> httpStatus.map(_.toLong))
        .flatMap { case (key, value) => value.map(n => key -> Json.fromLong(n)) }
      val preflight = routePreflight.toVector.flatMap(block => Vector(
        "operatingProfile" -> block.selection.identity.asJson,
        "profileSource" -> block.selection.source.asJson,
        "prerequisiteSource" -> block.configurationSource.asJson) ++
        block.property.map(key => "setting" -> key.asJson))
      val configuration = providerConfiguration.toVector.flatMap(value =>
        Vector("configurationStage" -> value.stage.asJson, "dispatchEffect" -> value.dispatchEffect.asJson) ++
          value.property.map(key => "setting" -> key.asJson))
      Json.obj((numbers ++ preflight ++ configuration ++ inputSizeMeasured.map(value => "inputSizeMeasured" -> value.asJson) ++
        codexSelection.map(value => "codexSelection" -> value.asJson) ++
        confirmedCodexLaunch.map(value => "confirmedCodexLaunch" -> value.asJson) ++
        evaluation.map(value => "evaluation" -> Json.obj((Vector("disposition" -> value.disposition.asJson) ++
          value.reason.map("reason" -> _.asJson) ++ value.elapsedMillis.map("elapsedMillis" -> _.asJson))*)))*)
    }
  }

  def record(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, attempt: String,
    tool: String, event: String, reason: String, evidence: Option[String] = None,
    workKind: Option[String] = None, continuation: Option[String] = None,
    alternative: Option[String] = None, disposition: Option[String] = None, details: Details = Details()): Unit =
    _record(core, phaseOpportunity(declaration, session, step, candidate, request, workKind.getOrElse("")),
      attempt, tool, event, reason, evidence, continuation, alternative, disposition, details)

  private def _record(core: ActionCall.Core, opportunity: Opportunity, attempt: String, tool: String,
    event: String, reason: String, evidence: Option[String], continuation: Option[String],
    alternative: Option[String] = None, disposition: Option[String] = None, details: Details = Details()): Unit = try {
    val checkout = opportunity.checkout.toAbsolutePath.normalize()
    val observation = Json.obj(
      "schemaVersion" -> _schema.asJson,
      "timestamp" -> core.executionContext.clock.instant().toString.asJson,
      "checkout" -> checkout.toString.asJson,
      "workflow" -> opportunity.workflow.wire.asJson,
      "session" -> opportunity.session.asJson,
      "step" -> opportunity.step.asJson,
      "candidate" -> opportunity.candidate.asJson,
      "request" -> opportunity.opportunityId.asJson,
      "opportunityId" -> opportunity.opportunityId.asJson,
      "attempt" -> attempt.asJson,
      "workKind" -> Option(opportunity.workKind).filter(_.nonEmpty).asJson,
      "continuation" -> continuation.asJson,
      "tool" -> tool.asJson,
      "event" -> event.asJson,
      "reason" -> reason.asJson,
      "disposition" -> disposition.asJson,
      "details" -> details.json,
      "alternative" -> alternative.asJson,
      "evidence" -> evidence.asJson)
    try {
      val calltree = core.executionContext.observability.callTreeContext
      if (calltree.isEnabled)
        calltree.mark("sm-workflow:ai-opportunity", _calltree_attributes(observation))
    } catch {
      case NonFatal(_) => System.err.println("sm-workflow could not project an AI opportunity event to CallTree")
    }
    val path = checkout.resolve("target/sm-workflow/logs").resolve(FILENAME)
    synchronized { LogBackend.FileLogBackend(path.toString).writeLine(observation.noSpaces) }
  } catch {
    case NonFatal(_) => System.err.println("sm-workflow could not record an AI opportunity event")
  }

  /** Project route facts without exposing native references or host paths in debug responses. */
  private[admission] def _calltree_attributes(observation: Json): Map[String, String] = {
    val fields = observation.hcursor
    val labels = Vector("workflow", "step", "candidate", "workKind", "tool", "event", "reason",
      "disposition", "alternative").flatMap { key =>
        fields.get[String](key).toOption.filter(_.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,95}"))
          .map(value => ("ai.route." + key) -> value)
      }
    val bindings = Vector("session" -> "run", "continuation" -> "work", "opportunityId" -> "opportunity",
      "attempt" -> "attempt", "evidence" -> "evidence").flatMap { case (field, key) =>
      fields.get[String](field).toOption.filter(_.nonEmpty).map { value =>
        val digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)).map(b => f"$b%02x").mkString
        (s"ai.route.$key.sha256", digest)
      }
    }
    val details = fields.downField("details")
    val measured = Vector("encodedBytes", "maximumBytes", "minimumBytes", "elapsedMillis", "httpStatus")
      .flatMap(key => details.get[Long](key).toOption.filter(_ >= 0L).map(value =>
        ("ai.route." + key) -> value.toString))
    val timestamp = fields.get[String]("timestamp").toOption.map(value => "ai.route.timestamp" -> value)
    (labels ++ bindings ++ measured ++ timestamp).toMap ++ Map(
      "calltree_kind" -> "workflow-ai-route", "ai.route.schema" -> _schema)
  }

  /** Show the local outcome before the ordinary AI or caller repair is evaluated. */
  def reportLocalRepairFallback(step: String, outcome: String): Unit =
    System.err.println("[sm-workflow-local-repair-event] " + Json.obj(
      "step" -> step.asJson, "outcome" -> outcome.asJson).noSpaces)

  def disabledProviders(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, attempt: String, workKind: String,
    continuation: Option[String]): Unit =
    _disabled_providers(core, phaseOpportunity(declaration, session, step, candidate, request, workKind), attempt, continuation)

  private def _disabled_providers(core: ActionCall.Core, opportunity: Opportunity, attempt: String,
    continuation: Option[String]): Unit =
    for {
      subsystem <- core.component.flatMap(_.subsystem).toVector
      (provider, key) <- Vector("local-ollama" -> "textus.ai.bounded-task.local-ollama",
        "openai" -> "textus.ai.bounded-task.openai")
      if RuntimeConfig.getString(subsystem.configuration, key).contains("false")
    } _record(core, opportunity, attempt, provider, "skip", "provider-explicitly-disabled",
      Some("effective-configuration:" + key), continuation)

  def providerDispatch(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, continuation: String, attempt: String,
    workKind: String, evidence: String, bytes: Long, maximumBytes: Option[Long]): Unit =
    providerDispatch(core, phaseOpportunity(declaration, session, step, candidate, request, workKind), continuation,
      attempt, evidence, bytes, maximumBytes)

  def providerDispatch(core: ActionCall.Core, opportunity: Opportunity, continuation: String, attempt: String,
    evidence: String, bytes: Long, maximumBytes: Option[Long]): Unit = {
    val details = Details(encodedBytes = Some(bytes), maximumBytes = maximumBytes)
    Vector("candidate" -> "included-ai-preflight-admitted", "selected" -> "included-ai-preflight-admitted",
      "dispatch" -> "generic-invocation-requested").foreach { case (event, reason) =>
      _record(core, opportunity, attempt, "included-ai", event, reason, Some(evidence), Some(continuation), details = details)
    }
  }

  def withProviderDispatch[A](core: ActionCall.Core, opportunity: Opportunity, continuation: String, attempt: String,
    evidence: String, bytes: Long, maximumBytes: Option[Long])(invoke: => A): A = {
    providerDispatch(core, opportunity, continuation, attempt, evidence, bytes, maximumBytes)
    invoke
  }

  def providerPreflightRefused(core: ActionCall.Core, opportunity: Opportunity, attempt: String,
    continuation: Option[String], reason: String, evidence: Option[String], facts: Option[Json],
    sizes: Details = Details()): Unit = {
    val (reasoncode, projected) = providerReason(reason, facts)
    val details = projected.copy(encodedBytes = projected.encodedBytes.orElse(sizes.encodedBytes),
      maximumBytes = projected.maximumBytes.orElse(sizes.maximumBytes), minimumBytes = projected.minimumBytes.orElse(sizes.minimumBytes))
    _disabled_providers(core, opportunity, attempt, continuation)
    Vector("candidate", "not-dispatched", "skip").foreach { event =>
      _record(core, opportunity, attempt, "included-ai", event, reasoncode, evidence, continuation,
        disposition = Option.when(event != "candidate")("not-dispatched"), details = details)
    }
  }

  def routesNotEvaluated(core: ActionCall.Core, opportunity: Opportunity, attempt: String,
    continuation: Option[String], reason: String, evidence: Option[String],
    block: Option[GoalPhaseOperatingProfiles.ProviderBlock], facts: Option[Json] = None): Unit = {
    val (projected, details) = providerReason(reason, facts)
    val code = block.map(_.reason).getOrElse(projected)
    val preflight = details.copy(routePreflight = block,
      inputSizeMeasured = Some(details.encodedBytes.nonEmpty))
    _record(core, opportunity, attempt, "included-ai", "not-dispatched", code, evidence, continuation,
      disposition = Some("not-dispatched"), details = preflight)
    Vector("local-ollama", "openai-daily", "openai-prepaid-credit", "claude-code").foreach { route =>
      _record(core, opportunity, attempt, route, "not-evaluated", code, evidence, continuation,
        disposition = Some("not-evaluated"), details = preflight)
    }
  }

  def claudeEvaluation(core: ActionCall.Core, opportunity: Opportunity, continuation: String,
    attempt: String, event: String, reason: String, evidence: Option[String], facts: Option[Json] = None): Unit =
    _record(core, opportunity, attempt, "claude-code", event, reason, evidence, Some(continuation),
      disposition = Some(event), details = providerReason(reason, facts)._2)

  def callerIssued(core: ActionCall.Core, opportunity: Opportunity, continuation: String, route: CallerRoute,
      decision: Option[WorkflowAiDispatch.Decision] = None): Unit = {
    val evidence = Some(continuation)
    val selected = Option.when(route == CallerRoute.Codex)(_codex_selection(decision)).flatten
    if (route == CallerRoute.Codex)
      _record(core, opportunity, continuation, route.tool, "candidate", "caller-route-available", evidence, evidence)
    _record(core, opportunity, continuation, route.tool, "selected", route.reason, evidence, evidence,
      disposition = Some(route.disposition), details = Details(codexSelection = selected))
    selected.foreach(_record_codex_observation(core, opportunity, continuation, "caller-selected", _, None))
  }

  def callerResultAdmitted(core: ActionCall.Core, opportunity: Opportunity, continuation: String,
    outcome: String, evidence: String, decision: Option[WorkflowAiDispatch.Decision] = None,
    observedLaunch: Option[GoalPhasePhaseMetrics.CodexLaunch] = None, executor: Option[String] = None): Unit = {
    val selected = _codex_selection(decision)
    val launch = for {
      pair <- selected
      observed <- observedLaunch
      if observed.model == pair.model && observed.effort == pair.effort && executor.contains(observed.executor)
    } yield observed
    _record(core, opportunity, continuation, "codex", "result-admitted", outcome, Some(evidence), Some(continuation),
      disposition = Some(outcome), details = Details(codexSelection = selected, confirmedCodexLaunch = launch))
    selected.foreach(_record_codex_observation(core, opportunity, continuation, "caller-result-admitted", _, launch))
  }

  def providerResultAdmitted(core: ActionCall.Core, opportunity: Opportunity, continuation: String,
    attempt: String, outcome: String, evidence: String): Unit =
    _record(core, opportunity, attempt, "included-ai", "result-admitted", outcome, Some(evidence), Some(continuation),
      disposition = Some(outcome))

  /** Project finite, attributable provider facts from the existing retained
    * provider receipt. A route disposition is not a process-start receipt. */
  def providerOutcome(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, continuation: String, attempt: String, workKind: String,
    status: String, reason: String, evidence: String, facts: Option[Json]): Unit =
    providerOutcome(core, phaseOpportunity(declaration, session, step, candidate, request, workKind), continuation,
      attempt, status, reason, evidence, facts)

  def providerOutcome(core: ActionCall.Core, opportunity: Opportunity, continuation: String, attempt: String,
    status: String, reason: String, evidence: String, facts: Option[Json]): Unit = {
    val event = status match {
      case "not-dispatched" => "not-dispatched"
      case "uncertain" => "outcome-unknown"
      case _ => "result"
    }
    val (reasoncode, details) = providerReason(reason, facts)
    _disabled_providers(core, opportunity, attempt, Some(continuation))
    _record(core, opportunity, attempt, "included-ai", event, reasoncode, Some(evidence), Some(continuation),
      disposition = Some(status), details = details)
    _record_provider_routes(core, opportunity, continuation, attempt, status, reason, evidence, facts)
  }

  def recordProviderRoutes(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    session: String, step: String, candidate: String, request: String, continuation: String, attempt: String,
    workKind: String, status: String, reason: String, evidence: String, facts: Option[Json]): Unit =
    _record_provider_routes(core, phaseOpportunity(declaration, session, step, candidate, request, workKind),
      continuation, attempt, status, reason, evidence, facts)

  private def _record_provider_routes(core: ActionCall.Core, opportunity: Opportunity, continuation: String,
    attempt: String, status: String, reason: String, evidence: String, facts: Option[Json]): Unit =
    for {
      receipt <- facts
      projected <- receipt.hcursor.downField("ai.task.route_attempts").focus match {
        case Some(envelope) => envelope.asString.toVector.flatMap(providerEvents)
        case None => legacyProviderEvents(receipt, attempt, status, reason)
      }
    } _record(core, opportunity, projected.attempt, projected.route,
      projected.event, projected.reason, Some(evidence), Some(continuation),
      disposition = Some(projected.disposition), details = projected.details)

  final case class ProviderEvent(attempt: String, route: String, event: String,
    reason: String, disposition: String, details: Details)

  /** The attempts hold the refused answers, and one answer can have 65,536 characters. */
  private val _maximum_route_attempts_bytes = 1048576

  def providerEvents(raw: String): Vector[ProviderEvent] = {
    val entries = for {
      stream <- Option(raw).filter(_.length <= _maximum_route_attempts_bytes)
      if stream.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= _maximum_route_attempts_bytes
      json <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(stream).toOption
      cursor = json.hcursor
      if cursor.get[String]("schema_version").contains("textus-ai.route-attempts.v1")
      attempts <- cursor.get[Vector[Json]]("attempts").toOption.filter(_.size <= 16)
    } yield attempts
    entries.toVector.flatten.flatMap { entry =>
      val item = entry.hcursor
      val events = for {
        identity <- item.get[String]("attempt_id").toOption
          .filter(value => value.length <= 512 && value.replace("%3A", ":").matches("[A-Za-z0-9:_.+@#/-]{1,512}") &&
            !value.toLowerCase(java.util.Locale.ROOT).contains("sk-"))
        route <- item.get[String]("route").toOption.collect {
          case "claude-cli" => "claude-code"
          case value @ ("local-ollama" | "openai-daily" | "openai-complimentary-monthly" | "openai-prepaid-credit") => value
        }
        disposition <- item.get[String]("disposition").toOption.filter(Set("completed", "declined", "failed", "uncertain"))
      } yield _provider_route_events(entry, identity, route, disposition)
      events.toVector.flatten
    }
  }

  private def _evaluation(item: ACursor): Option[Evaluation] =
    item.get[String]("disposition").toOption
      .filter(Set("accepted", "needs-additional-context", "rejected", "failed")).map(disposition =>
        Evaluation(disposition, item.get[String]("reason_id").toOption.filter(_.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")),
          item.get[Long]("elapsed_millis").toOption.filter(_ >= 0)))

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
    val expected = route match {
      case "local-ollama" => "ollama"
      case "claude-code" => "claude-code"
      case _ => "openai"
    }
    val completed = disposition == "completed" && receipt.get[String]("ai.execution.provider").contains(expected)
    // A judged answer came from the route, so the route was launched.
    val judged = _evaluation(item.downField("evaluation"))
    val launched = _valid_http_request(receipt) || status.nonEmpty || completed || judged.nonEmpty
    val skipped = disposition == "declined" && (receipt.focus.isEmpty || inputlimit.nonEmpty)
    val reason = if (inputlimit.nonEmpty) "provider-input-size-limit"
      else if (judged.exists(_.disposition == "rejected")) "provider-answer-refused"
      else if (judged.exists(_.disposition == "failed")) "evaluation-failed"
      else item.get[String]("reason").toOption.map(value => providerReason(value, None)._1).getOrElse(disposition)
    val details = Details(inputlimit.map(_._1), inputlimit.map(_._2),
      elapsedMillis = item.get[Long]("elapsed_millis").toOption.filter(_ >= 0), httpStatus = status, evaluation = judged)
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
      case Some("api-completed" | "needs-additional-context") => "completed"
      case Some("api-failed" | "no-usable-answer" | "evaluation-failed" | "route-preparation-failed") => "failed"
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
      case "claude-code" if receipt.get[String]("ai.task.route").contains("claude-cli") => "claude-code"
      case "openai" => receipt.get[String]("ai.usage.reservation_basis").toOption match {
        case Some("verified-daily-reservation") => "openai-daily"
        case Some("verified-promotional-credit-reservation") => "openai-complimentary-monthly"
        case Some("provider-prepaid-balance") => "openai-prepaid-credit"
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

  /** What textus-ai-core says when an answer does not have the requested form. The names in it are not logged. */
  private val _form_refusal =
    """(?s)(?:.* )?missing required fields: .+|missing array field: .+|.+ must be an (?:object|array)|expected a Record value at .+, found null""".r

  private def _reason_code(reason: String): String =
    _reason_codes.getOrElse(reason,
      if (_known_reasons(reason)) reason
      else if (_form_refusal.matches(reason)) "provider-structured-result-contract-failed"
      else "provider-reason-unclassified")

  private val _known_reasons = Set("runtime-api-route-not-selected", "independent-disposition-unavailable",
    "dependency-review-context-unavailable", "complete-review-package-unavailable", "complete-review-package-too-large",
    "runtime-scope-unavailable", "runtime-scope-or-policy-unavailable", "included-provider-result",
    "provider-declined", "provider-budget-blocked", "provider-terminal-failure", "provider-context-incomplete",
    "provider-preparation-not-dispatched",
    "followup-requested-ranges-missing", "followup-requested-ranges-invalid",
    "followup-not-required", "followup-evidence-unavailable", "followup-first-usage-unavailable", "followup-range-round-exhausted",
    "provider-timeout", "provider-http-timeout", "provider-timeout-before-dispatch", "provider-timeout-after-dispatch",
    "credit_balance_exhausted", "credit_balance_exhausted: local observation unavailable",
    "prepaid-credit-exhausted-until-next-utc-day",
    "no-usable-answer", "evaluation-failed", "route-preparation-failed", "provider-answer-refused",
    "unsupported-provider-result", "provider-result-unbound", "provider-result-unconfirmed", "typed-result-not-admitted",
    "review-context-incomplete", "no-verified-candidate", "known-exhausted", "included-allowance-declined",
    "no-verified-included-allowance", "included-allowance-exhausted",
    "pre-dispatch-refusal", "terminal-provider-failure", "proposal-not-admitted", "proposal-no-longer-on-its-bound-frontier",
    "unsupported-repair-shape", "compiler-diagnostic-unavailable", "compiler-material-unavailable",
    "bounded-task-unavailable", "bounded-runner-unavailable", "ai.input-budget", "ai.cost-budget",
    "unsupported-work-kind", "native-retained-constraint",
    "scope-unavailable: ownership", "scope-unavailable: candidate-identity", "scope-unavailable: selected-worktree",
    "scope-unavailable: selected-file-authority", "scope-unavailable: selected-file-content", "scope-unavailable: current-worktree")
    ++ WorkflowAiDispatch.RunnerRefusal.values.map(_.wire) ++ BoundedWorkIncludedAi.Reason.values.map(_.code)

  def providerReason(reason: String, facts: Option[Json]): (String, Details) = {
    val configuration = Option.when(reason == "provider-preflight-configuration-error")(facts).flatten
      .flatMap(_.as[WorkflowAiDispatch.ConfigurationPreflight].toOption).filter(_.valid)
    val reviewsize = for {
      receipt <- facts if reason == "complete-review-package-too-large"
      size <- GoalPhaseNativeReviewAttempt.packageSizeFacts(receipt)
    } yield if (size.measured) Details(encodedBytes = Some(size.bytes), maximumBytes = Some(size.limit.toLong))
      else Details(maximumBytes = Some(size.limit.toLong), minimumBytes = Some(size.bytes))
    val packagesize = _preflight_sizes.iterator.flatMap { pattern => reason match {
      case pattern(encoded, maximum) =>
        val actual = encoded.toLong
        val limit = maximum.toLong
        Option.when(limit > 0 && limit < actual && actual <= Int.MaxValue)(Details(Some(actual), Some(limit)))
      case _ => None
    }}.nextOption()
    configuration.map(value => reason -> Details(providerConfiguration = Some(value)))
      .orElse(reviewsize.map(reason -> _)).orElse(packagesize.map("package-size-limit" -> _))
      .getOrElse(_reason_code(reason) -> Details())
  }
}
