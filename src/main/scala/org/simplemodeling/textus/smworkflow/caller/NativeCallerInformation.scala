package org.simplemodeling.textus.smworkflow.caller

import io.circe.Json
import java.time.Instant
import org.goldenport.Consequence
import org.goldenport.convert.ValueReader
import org.goldenport.record.Record
import org.goldenport.record.io.RecordDecoder
import org.simplemodeling.textus.smworkflow.preparation.NativePreparationInput
import org.simplemodeling.textus.smworkflow.value as V

/** Passive caller observations reuse the original issued continuation. They do
  * not complete semantic work, authenticate Human consent or execute a command.
  * @since   Oct. 23, 2026
  *  version Oct. 24, 2026
  * @version Nov. 29, 2026
  * @author ASAMI, Tomoharu
  */
private[smworkflow] object NativeCallerInformation {
  private val _kinds = Set("execution-terminal", "human-message", "optional-usage", "codex-weekly-usage")
  private val _outcomes = Set("available", "partial", "unavailable")

  def prepareC(input: V.WorkflowCallerInformationPrepareInput): Consequence[V.WorkflowCallerInformationRequest] =
    if (input == null) _invalid("requires its typed input") else for {
      _ <- NativeWorkflowCallerExecution.validateIssuedC(input.issuedWorkContext)
      _ <- if (_kinds(input.kind) && _exact(input.callerIdentity) && _valid_source(input.source)) Consequence.unit
        else _invalid("requires a supported information kind, caller identity and exact source locator")
    } yield V.WorkflowCallerInformationRequest(input.issuedWorkContext, input.kind, input.source, input.callerIdentity)

  def recordC(input: V.WorkflowCallerInformationRecordInput,
    readText: String => Consequence[String]): Consequence[V.WorkflowCallerInformationResult] =
    if (input == null || readText == null) _invalid("requires the original issued context and current resource reader")
    else for {
      requestrecord <- NativePreparationInput.readC(input.request, readText)
      request <- summon[ValueReader[V.WorkflowCallerInformationRequest]].readC(requestrecord)
      checked <- prepareC(V.WorkflowCallerInformationPrepareInput(request.issuedWorkContext, request.kind,
        request.source, request.callerIdentity))
      _ <- _same_issued_c(input.issuedWorkContext, checked.issuedWorkContext)
      observationrecord <- NativePreparationInput.readC(input.observation, readText)
      observation <- summon[ValueReader[V.WorkflowCallerInformationObservation]].readC(observationrecord)
      _ <- if (observation.request != null) Consequence.unit else _invalid("requires the retained information request")
      _ <- _same_issued_c(checked.issuedWorkContext, observation.request.issuedWorkContext)
      _ <- if (observation.request.kind == checked.kind && observation.request.source == checked.source &&
          observation.request.callerIdentity == checked.callerIdentity && _outcomes(observation.outcome) &&
          _exact(observation.detail) && scala.util.Try(Instant.parse(observation.observedAt)).isSuccess) Consequence.unit
        else _invalid("returned observation crosses the selected information request or lacks its actual outcome/time")
      terminal <- observation.outcome match {
        case "unavailable" => if (observation.rawObservation.isEmpty) Consequence.success(Option.empty[String])
          else _invalid("unavailable must not claim source bytes")
        case "available" | "partial" => observation.rawObservation.filter(s => s != null && s.trim.nonEmpty && !s.contains('\u0000')).map { raw =>
          val exchange = if (checked.kind == "codex-weekly-usage") _weekly_exchange(checked, raw, observation.observedAt) else None
          val sourceRaw = exchange.map(_._1).getOrElse(raw)
          _source_item_c(checked, sourceRaw).flatMap { item =>
            val terminal = checked.kind == "execution-terminal" &&
              Set("completed", "failed").contains(item.hcursor.get[String]("status").toOption.getOrElse("")) &&
              item.hcursor.get[Int]("exitCode").isRight &&
              !item.hcursor.get[Boolean]("truncated").toOption.contains(true) &&
              !item.hcursor.downField("output").get[Boolean]("truncated").toOption.contains(true)
            val supplied = checked.kind match {
              case "execution-terminal" => terminal
              case "human-message" => item.hcursor.get[Vector[Json]]("content").toOption.exists(_.nonEmpty)
              case "optional-usage" => item.hcursor.downField("usage").focus.exists(!_.isNull)
              // The public mcpToolCall currently exposes the invocation, not its
              // response. A successful status alone is not a usage observation.
              case "codex-weekly-usage" => exchange.exists(_._2)
            }
            if (observation.outcome == "available" && !supplied)
              _invalid("available requires the requested actual information; use partial or unavailable without inventing it")
            else Consequence.success(Option.when(terminal && observation.outcome == "available")(item.noSpaces))
          }
        }.getOrElse(_invalid("partial/available requires retained original source bytes"))
      }
      reference = V.WorkflowArtifactReference("codex:" + checked.source.threadId + ":" +
        checked.source.turnId + ":" + checked.source.itemId, "1")
    } yield V.WorkflowCallerInformationResult(checked, observation.outcome, reference, observation.observedAt,
      observation.rawObservation, terminal, observation.detail)

  /** Validate an actual caller-retained account exchange without inventing an
    * issued Work. This is attributable caller evidence, not authentication. */
  def weeklyUsageExchangeC(source: V.WorkflowCodexSourceLocator, callerIdentity: String,
      observedAt: String, raw: String, ceiling: Double, maximumAge: Long):
      Consequence[org.simplemodeling.textus.smworkflow.admission.GoalPhaseStrategicTaskDesign.CodexSubscriptionObservation] = for {
    _ <- if (_valid_source(source) && _exact(callerIdentity) && raw != null &&
      scala.util.Try(Instant.parse(observedAt)).isSuccess) Consequence.unit
      else _invalid("weekly exchange requires an exact caller, source and observation time")
    request = V.WorkflowCallerInformationRequest(null, "codex-weekly-usage", source, callerIdentity)
    exchange <- _weekly_exchange(request, raw, observedAt).filter(_._2).map(Consequence.success)
      .getOrElse(_invalid("weekly exchange lacks the matching direct reply"))
    _ <- _source_item_c(request, exchange._1)
    carrier <- io.circe.parser.parse(raw).fold(e => _invalid(e.message), Consequence.success)
    reply <- carrier.hcursor.downField("directReply").focus.map(Consequence.success)
      .getOrElse(_invalid("weekly exchange has no direct reply"))
    reference = "codex:" + source.threadId + ":" + source.turnId + ":" + source.itemId
    result <- org.simplemodeling.textus.smworkflow.admission.GoalPhaseStrategicTaskDesign.subscriptionFromCodexUsage(
      reply, Instant.parse(observedAt).getEpochSecond, ceiling, maximumAge,
      org.simplemodeling.textus.smworkflow.admission.GoalPhaseStrategicTaskDesign.UsageObservationSource(reference, true))
      .map(Consequence.success).getOrElse(_invalid("weekly exchange contains no valid weekly usage"))
  } yield result

  private def _same_issued_c(current: V.WorkflowIssuedWorkContext, retained: V.WorkflowIssuedWorkContext): Consequence[Unit] = for {
    _ <- NativeWorkflowCallerExecution.validateIssuedC(current)
    left <- current.toRecord().toJsonStringC
    right <- retained.toRecord().toJsonStringC
    _ <- if (io.circe.parser.parse(left).toOption == io.circe.parser.parse(right).toOption) Consequence.unit
      else _invalid("returned observation belongs to a different issued Session, continuation, revision or scope")
  } yield ()

  /** This is attributable public source, not an authenticated permission token.
    * The caller retains the actual tool exchange; runtime never fetches it again.
    */
  private def _source_item_c(request: V.WorkflowCallerInformationRequest, raw: String): Consequence[Json] = for {
    item <- NativeCallerInformationSource.selectC(request.source,
      if (request.kind == "human-message") "userMessage" else if (request.kind == "execution-terminal") "commandExecution"
      else if (request.kind == "codex-weekly-usage") "mcpToolCall" else "agentMessage", raw)
    _ <- if (request.kind != "codex-weekly-usage" || (
      item.hcursor.get[String]("server").toOption.contains("codex_app") &&
      item.hcursor.get[String]("tool").toOption.contains("get_usage_limits") &&
      item.hcursor.get[String]("status").toOption.contains("completed") &&
      !item.hcursor.downField("result").succeeded && !item.hcursor.downField("structuredContent").succeeded)) Consequence.unit
      else _invalid("weekly usage requires the exact completed public Codex invocation without an unsupported response carrier")
  } yield item

  /** A caller-retained exchange attributes a direct reply to the selected public
    * invocation. It is evidence from that caller, not an authorization token. */
  private def _weekly_exchange(request: V.WorkflowCallerInformationRequest, raw: String,
      observedAt: String): Option[(String, Boolean)] = {
    val parsed = io.circe.parser.parse(raw).toOption
    parsed.filter(_.hcursor.get[String]("schema").toOption.contains("codex.caller-tool-exchange.v1")).map { carrier =>
      val c = carrier.hcursor
      val locator = c.downField("invocation")
      val matches = locator.get[String]("threadId").toOption.contains(request.source.threadId) &&
        locator.get[String]("turnId").toOption.contains(request.source.turnId) &&
        locator.get[String]("itemId").toOption.contains(request.source.itemId) &&
        locator.get[String]("server").toOption.contains("codex_app") &&
        locator.get[String]("tool").toOption.contains("get_usage_limits") &&
        c.get[String]("callerIdentity").toOption.contains(request.callerIdentity) &&
        c.get[String]("observedAt").toOption.contains(observedAt)
      val page = c.downField("publicPage").focus.map(_.noSpaces).getOrElse("")
      val validReply = c.downField("directReply").focus.exists { reply =>
        val source = org.simplemodeling.textus.smworkflow.admission.GoalPhaseStrategicTaskDesign.UsageObservationSource("caller-exchange", true)
        org.simplemodeling.textus.smworkflow.admission.GoalPhaseStrategicTaskDesign.subscriptionFromCodexUsage(
          reply, Instant.parse(observedAt).getEpochSecond, 1.0, 0L, source).nonEmpty
      }
      (if (matches) page else "", validReply)
    }
  }

  private def _valid_source(value: V.WorkflowCodexSourceLocator): Boolean = value != null &&
    Vector(value.threadId, value.turnId, value.itemId).forall(s => _exact(s) && !s.contains(':'))
  private def _exact(value: String): Boolean = value != null && value.nonEmpty && value.trim == value && !value.contains('\u0000')
  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("Caller information " + reason)
}
