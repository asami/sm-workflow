/**
 * @since   Dec. 10, 2026
 * @version Dec. 29, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import io.circe.parser
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.security.SecuritySubject
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import WorkflowAiDispatch as Dispatch
import WorkflowAiThinkingPolicy.WorkKind

private[admission] object AiRecordDiagnosticService {
  enum Target(val wire: String, val route: Option[String], val dailyPool: Option[String] = None) {
    case Normal extends Target("normal", None)
    case Local extends Target("local", Some("local-ollama"))
    case DailyOneMillion extends Target("api-daily-1m", Some("openai-daily"), Some("openai-daily-group-1"))
    case DailyTenMillion extends Target("api-daily-10m", Some("openai-daily"), Some("openai-daily-group-2"))
    case Prepaid extends Target("api-prepaid", Some("openai-prepaid-credit"))
    case Claude extends Target("claude-code", Some("claude-code"))

    def allows(value: String): Boolean = route.fold(Set("local-ollama", "openai-daily", "openai-prepaid-credit")(value))(_ == value)
  }

  private enum ClaudeProbe(val wire: String) {
    case Ping extends ClaudeProbe("ping")
    case Preflight extends ClaudeProbe("preflight")
  }

  private final case class Input(target: Target, workkind: WorkKind, prompt: String, schema: Record,
    followup: Option[AiRecordDiagnosticRepair.Context], probe: Option[ClaudeProbe])

  private val _declared = SmWorkflowComponent.AiRecordDiagnosticServiceService
  private val _fields = Set("target", "workKind", "prompt", "schema")

  def bind: spec.ServiceDefinition = NativeWorkflowDescriptionMetadata.service(_declared,
    spec.OperationDefinitionGroup(NonEmptyVector.of(GenerateRecordOperation)))

  private object GenerateRecordOperation extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(_declared.GenerateRecordOperation)

    def createOperationRequest(request: Request): Consequence[OperationRequest] = for {
      record <- NativeWorkflowOperationInput.recordC(request, "input")
      input <- _input_c(record)
    } yield GenerateRecordAction(request, input)
  }

  private def _input_c(record: Record): Consequence[Input] = {
    val fields = record.fields.map(_.key)
    val input = for {
      _ <- Option.when(fields.size == fields.distinct.size && Set("target", "workKind").subsetOf(fields.toSet) &&
        fields.toSet.subsetOf(_fields + "followUp"))(())
      targetname <- record.getString("target")
      target <- Target.values.find(_.wire == targetname)
      workname <- record.getString("workKind")
      probe = Option.when(target == Target.Claude)(ClaudeProbe.values.find(_.wire == workname)).flatten
      workkind <- if (probe.nonEmpty) Some(WorkKind.Classification)
        else WorkKind.fromWire(workname).toOption.filter(_.generic)
      _ <- Option.when(probe.isEmpty || fields.toSet == Set("target", "workKind"))(() )
      prompt <- if (probe.nonEmpty) Some("fixed probe") else record.getString("prompt").filter(_.trim.nonEmpty)
      schema <- if (probe.nonEmpty) Some(Record.dataAuto("type" -> "object"))
        else record.getAny("schema").collect { case value: Record => value }
    } yield (target, workkind, prompt, schema, probe)
    input.fold(Consequence.valueInvalid[Input](
      "Structured diagnostic requires a known target, generic workKind, nonempty prompt and object schema")) {
      case (target, workkind, prompt, schema, probe) =>
        record.getAny("followUp") match {
          case None => Consequence.success(Input(target, workkind, prompt, schema, None, probe))
          case Some(value: Record) if target != Target.Local && target != Target.Claude &&
              Set[WorkKind](WorkKind.ProgramRepair, WorkKind.CompilerRepair)(workkind) =>
            AiRecordDiagnosticRepair.readC(value).map(context => Input(target, workkind, prompt, schema, Some(context), None))
          case _ => Consequence.valueInvalid("Repair followUp requires a cloud or normal target and a program-repair or compiler-repair workKind")
        }
    }
  }

  private final case class GenerateRecordAction(request: Request, input: Input) extends CommandAction {
    override def commandExecutionMode: CommandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] =
        if (GenerateRecordAction.this.request.source.exists(_.isInstanceOf[Request.Source.Http]))
          Consequence.securityPermissionDenied("Structured AI diagnostics are a local command")
        else if (!SecuritySubject.from(core.executionContext.security).isAuthenticated)
          Consequence.securityAuthenticationRequired("Structured AI diagnostics require an authenticated host subject")
        else _execute_c(input, core).map(OperationResponse.Json.apply)
    }
  }

  private def _execute_c(input: Input, core: ActionCall.Core): Consequence[Json] = {
    if (input.target == Target.Claude) return _claude_c(input, core)
    if (Dispatch.selectedRuntimeProfile(core).contains("air-local-claude") &&
        input.target != Target.Local && input.target != Target.Normal)
      return Consequence.configurationInvalid("The selected Air profile disables OpenAI diagnostics")
    val logicalid = core.executionContext.idGeneration.opaqueId("sm-ai-diagnostic")
    val maxbytes = Dispatch.reviewMaximumBytes
    val scope = Dispatch.Scope(logicalid, input.workkind, "Structured provider diagnostic", None,
      Vector.empty, Vector.empty, "sm-workflow.ai-record-diagnostic.v1")
    val work = Dispatch.GenericWork(scope, logicalid, input.schema, None, "standard-work",
      Dispatch.noLatencyLimitMillis, 0L, 65536, maxbytes, requiredCapabilities = Vector("structured-record"),
      phaseRoutingCapability = Some(Dispatch.phaseRoutingCapability), workKind = Some(input.workkind))
    for {
      schema <- input.schema.toJsonStringC
      thinking <- WorkflowAiThinkingPolicy._select_c(core, work)
      _ <- Dispatch.admitConfiguredRoutingC(core)
      runner <- Dispatch.phaseRunner(core).fold(Consequence.configurationInvalid[
        org.goldenport.cncf.spi.ai.runner.AiRunner]("Structured diagnostics require an active configured provider-routing runner"))(
        Consequence.success)
      budget = maxbytes - schema.getBytes(UTF_8).length
      result <- {
        def _send_(target: Target, prompt: String): Consequence[Json] = {
          val requestid = core.executionContext.idGeneration.opaqueId("sm-ai-diagnostic-round")
          for {
            _ <- if (prompt.getBytes(UTF_8).length <= budget) Consequence.unit
              else Consequence.valueInvalid("Structured diagnostic prompt and schema exceed the UTF-8 input limit")
            intent <- Dispatch._retained_work_c(work.copy(scope = scope.copy(identity = requestid)), thinking, diagnostic = true)
            payload <- Dispatch.InputPayload.fromWireC(prompt)
            outcome <- Dispatch.diagnosticRecordC(runner, intent, payload, target)(using core.executionContext)
            json <- _result_c(requestid, target, input.workkind, outcome)
          } yield json
        }
        input.followup.fold(_send_(input.target, input.prompt))(
          context => AiRecordDiagnosticRepair.runC(input.target, input.prompt, context, budget)(_send_))
      }
    } yield result.mapObject(_.add("target", Json.fromString(input.target.wire)))
  }

  private def _claude_c(input: Input, core: ActionCall.Core): Consequence[Json] = {
    val id = core.executionContext.idGeneration.opaqueId("sm-ai-diagnostic")
    val pingSchema = Json.obj("type" -> Json.fromString("object"),
      "properties" -> Json.obj("reply" -> Json.obj("type" -> Json.fromString("string"),
        "enum" -> Json.arr(Json.fromString("pong")))),
      "required" -> Json.arr(Json.fromString("reply")), "additionalProperties" -> Json.False)
    for {
      shape <- if (input.probe.nonEmpty) Consequence.success(None) else
        WorkflowAiOutputSchema._read_c(input.schema, diagnostic = true).map(Some(_))
      raw <- if (input.probe.nonEmpty) Consequence.success(pingSchema) else input.schema.toJsonStringC.flatMap { text =>
        parser.parse(text).fold(_ => Consequence.valueInvalid[Json]("Invalid diagnostic schema"), Consequence.success)
      }
      request <- ClaudeCode.requestC(if (input.probe.nonEmpty) "Respond with the single field reply set to pong." else input.prompt, raw)
      response <- if (input.probe.contains(ClaudeProbe.Preflight))
        ClaudeCode.registeredProgramC(core, request).map(program => Json.obj(
          "disposition" -> Json.fromString("ready"), "program" -> Json.fromString(program), "attempts" -> Json.arr()))
      else ClaudeCode.executeC(core, request)
        .map(execution => ClaudeCode.diagnosticResult(execution, shape, input.probe.contains(ClaudeProbe.Ping)))
    } yield response.mapObject(_.add("requestId", Json.fromString(id)).add("target", Json.fromString("claude-code"))
      .add("workKind", Json.fromString(input.probe.fold(input.workkind.wire)(_.wire))))
  }

  private def _result_c(id: String, target: Target, workkind: WorkKind, outcome: Dispatch.GenericOutcome): Consequence[Json] = {
    val meta = outcome.metadata
    val attempts = meta.get("ai.task.route_attempts").flatMap(parser.parse(_).toOption)
      .flatMap(_.hcursor.get[Vector[Json]]("attempts").toOption).getOrElse(Vector.empty).map { value =>
        val item = value.hcursor
        val receipt = item.downField("receipt")
        Json.obj(
          "route" -> item.get[String]("route").toOption.fold(Json.Null)(Json.fromString),
          "disposition" -> item.get[String]("disposition").toOption.fold(Json.Null)(Json.fromString),
          "reason" -> item.get[String]("reason").toOption.fold(Json.Null)(value => Json.fromString(value.take(512))),
          "elapsedMillis" -> item.get[Long]("elapsed_millis").toOption.fold(Json.Null)(Json.fromLong),
          "modelGroup" -> receipt.get[String]("ai.usage.model_group").toOption.fold(Json.Null)(Json.fromString),
          "model" -> receipt.get[String]("ai.execution.model").toOption.fold(Json.Null)(Json.fromString),
          "inputLimit" -> item.downField("input_limit").focus.getOrElse(Json.Null))
      }
    val projected = if (outcome.disposition == Dispatch.Disposition.ApiCompleted)
      outcome.record.getString("diagnosticRecordJson")
        .filter(_ => outcome.record.fields.map(_.key).filterNot(_ == "diagnosticReasoningEffort") ==
          Vector("diagnosticRecordJson"))
        .flatMap(value => parser.parse(value).toOption.filter(_.isObject))
        .fold(Consequence.operationIllegal[Json]("ai.task.invalid", "Structured diagnostic did not return a JSON record"))(
          Consequence.success)
    else Consequence.success(Json.Null)
    def _metadata_(key: String): Json = meta.get(key).fold(Json.Null)(Json.fromString)
    projected.map { record =>
      Json.obj(
        "requestId" -> Json.fromString(id),
        "target" -> Json.fromString(target.wire),
        "workKind" -> Json.fromString(workkind.wire),
        "disposition" -> Json.fromString(outcome.disposition.wire),
        "reason" -> outcome.reason.fold(Json.Null)(value => Json.fromString(value.wire.take(512))),
        "output" -> record,
        "attempts" -> Json.fromValues(attempts),
        "provider" -> _metadata_("ai.execution.provider"),
        "model" -> _metadata_("ai.execution.model"),
        "reasoningEffort" -> _metadata_("ai.execution.reasoning_effort"),
        "modelGroup" -> _metadata_("ai.usage.model_group"),
        "reservationBasis" -> _metadata_("ai.usage.reservation_basis"),
        "totalTokens" -> meta.get("ai.usage.total_tokens").flatMap(_.toLongOption).fold(Json.Null)(Json.fromLong),
        "tokenSource" -> _metadata_("ai.usage.total_tokens_source"))
    }
  }
}
