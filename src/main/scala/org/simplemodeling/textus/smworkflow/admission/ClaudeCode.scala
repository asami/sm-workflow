/**
 * @since   Dec. 10, 2026
 * @version Dec. 29, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.{Conclusion, Consequence}
import org.goldenport.configuration.ConfigurationValue
import org.goldenport.cncf.action.{ActionCall, ProcedureActionCall}
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.spi.{ComponentSelector, SpiContract}
import org.goldenport.cncf.spi.ai.runner.{AiRecordRequest, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.datastore.{ComponentRecordStorage, DataStore}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.record.Record
import java.security.MessageDigest
import java.util.Base64
import GoalPhaseNativeReviewAttempt as A
import GoalPhaseNativeWork as W

/** Classification of a *terminated* Claude Code print-mode response.
  * This is deliberately separate from process admission and workflow admission:
  * a parsed response is not proof of launch, authority, or a valid work result.
  */
private[admission] object ClaudeCode {
  /** The host must register a fixed no-tools print-mode recipe under this
    * capability. A prompt or schema is data on stdin, never an executable,
    * option, environment variable, working directory or path. */
  val capability = "sm-workflow-claude-code-no-tools-v1"
  val assignedEditCapability = "sm-workflow-claude-code-assigned-edit-v1"
  val structuredContract = "textus-ai.claude-structured.v1"
  final class StructuredSocket extends AiRunnerSocketSet {
    override def spiContract: SpiContract[AiRunner] = SpiContract(structuredContract, classOf[AiRunner])
  }
  /** The no-tools recipe for a review above the limit of the free route. Only a host that registers this
    * capability offers it. One recorded review of 674,302 bytes finished in 43 seconds. */
  val largeReviewCapability = "sm-workflow-claude-code-large-review-v1"
  private val inputLimit = 524288
  val reviewRoute = WorkflowAiDispatch.RouteProperties("claude-code", 3, inputLimit, Some(180000L), false,
    WorkflowAiDispatch.RouteBilling.Subscription)
  /** How long the large review may run. `None` is a value that cannot be used. */
  val largeReviewTimeout: ComponentParameterKey[Option[Long]] = ComponentParameterKey.optional(
    "sm-workflow.claude-code.large-review-timeout-seconds", ComponentParameterDecoder {
      case ConfigurationValue.NumberValue(n) if n.isWhole && n >= 1 && n <= _maximum_timeout_seconds => Consequence.success(Some(n.toLong))
      case ConfigurationValue.StringValue(s) if Option(s).exists(_.matches("[1-9][0-9]{0,4}")) && s.toLong <= _maximum_timeout_seconds =>
        Consequence.success(Some(s.toLong))
      case _ => Consequence.success(None)
    })
  private val _maximum_timeout_seconds = 86400L
  val largeReviewRoute = reviewRoute.copy(identity = "claude-code-large", order = 4, inputBytes = 1048576,
    deadlineMillis = Some(600000L))
  private val outputLimit = 1048576
  private val limits = ProcessExecutionLimits(
    launchTimeoutMillis = Some(10000), executionTimeoutMillis = Some(180000), terminationGraceMillis = Some(1000),
    stdinBytes = Some(inputLimit.toLong), stdoutBytes = Some(outputLimit.toLong), stderrBytes = Some(65536),
    argumentCount = Some(1), argumentBytes = Some(1), artifactCount = Some(1), artifactBytes = Some(1),
    workAreaBytes = Some(4194304))
  private val _review_recipes = Vector(reviewRoute -> capability, largeReviewRoute -> largeReviewCapability)
  /** The route of a review. One that the free route refused for its size takes the first route above that limit.
    * It follows from the recorded reason alone, so a resumed review selects the same one. */
  def routeOfReview(oversized: Boolean): WorkflowAiDispatch.RouteProperties =
    if (oversized) WorkflowAiDispatch.firstFit(_review_recipes.map(_._1), reviewRoute.inputBytes + 1L).getOrElse(reviewRoute)
    else reviewRoute
  private[admission] val reviewCeiling: Int = _review_recipes.map(_._1.inputBytes).max
  private def _route_of(recipe: String): WorkflowAiDispatch.RouteProperties =
    _review_recipes.collectFirst { case (route, known) if known == recipe => route }.getOrElse(reviewRoute)
  private def _input_limit(recipe: String): Int = _route_of(recipe).inputBytes
  private def _limits(recipe: String, deadline: Option[Long] = None): ProcessExecutionLimits = {
    val route = _route_of(recipe)
    limits.copy(executionTimeoutMillis = deadline.orElse(route.deadlineMillis), stdinBytes = Some(route.inputBytes.toLong))
  }
  /** Only the large review has a configured deadline. The other recipes keep their own one. */
  private def _admitted_limits(recipe: String, requested: ProcessExecutionLimits): Boolean =
    if (recipe != largeReviewCapability) requested == _limits(recipe)
    else requested.executionTimeoutMillis.exists(value => value >= 1000L && value <= _maximum_timeout_seconds * 1000L) &&
      requested == _limits(recipe, requested.executionTimeoutMillis)

  private[admission] def largeReviewTimeoutMillisOfC(parameters: ComponentInitializationParameters): Consequence[Option[Long]] =
    parameters.resolve(largeReviewTimeout).flatMap(_.value match {
      case Some(Some(seconds)) => Consequence.success(Some(seconds * 1000L))
      case None => Consequence.success(largeReviewRoute.deadlineMillis)
      case Some(None) => Consequence.configurationInvalid(largeReviewTimeout.name + " must be 1 to " + _maximum_timeout_seconds + " seconds")
    })

  enum Execution {
    case NotStarted(reason: Conclusion)
    case Observed(result: ProcessExecutionResult)
    case Shared(observation: Json)
    case Uncertain(reason: Conclusion)
  }

  def requestC(prompt: String, schema: Json): Consequence[ProcessExecutionRequest] =
    _request_c(capability, prompt, schema, Vector.empty)

  /** The request of a review with the deadline that the component configures. */
  def reviewRequestC(core: ActionCall.Core, prompt: String, schema: Json,
    route: WorkflowAiDispatch.RouteProperties): Consequence[ProcessExecutionRequest] = for {
    request <- reviewRequestC(prompt, schema, route)
    deadline <- if (request.capability.value != largeReviewCapability) Consequence.success(None)
      else core.component.map(_.initializationParameters).filterNot(_.isEmpty).map(largeReviewTimeoutMillisOfC)
        .getOrElse(Consequence.success(None))
  } yield deadline.fold(request)(value => request.copy(requestedLimits = _limits(request.capability.value, Some(value))))

  def reviewRequestC(prompt: String, schema: Json, route: WorkflowAiDispatch.RouteProperties): Consequence[ProcessExecutionRequest] =
    _review_recipes.collectFirst { case (known, recipe) if known == route => recipe }
      .map(_request_c(_, prompt, schema, Vector.empty))
      .getOrElse(Consequence.argumentInvalid("the Claude review route has no recipe"))

  def assignedEditRequestC(prompt: String, schema: Json, files: Vector[Json]): Consequence[ProcessExecutionRequest] =
    if (files.isEmpty || files.size > 128) Consequence.stateConflict("Claude Code requires a bounded file inventory")
    else _request_c(assignedEditCapability, prompt, schema, Vector("files" -> Json.fromValues(files)))

  private def _request_c(recipe: String, prompt: String, schema: Json,
    additional: Vector[(String, Json)]): Consequence[ProcessExecutionRequest] = for {
    _ <- if (Option(prompt).exists(_.nonEmpty) && Option(schema).exists(_.isObject)) Consequence.unit
      else Consequence.stateConflict("Claude Code requires a prompt and object schema")
    data = Json.obj((Vector("prompt" -> Json.fromString(prompt), "schema" -> schema) ++ additional)*).noSpaces.getBytes(UTF_8).toVector
    _ <- if (data.size <= _input_limit(recipe)) Consequence.unit else Consequence.stateConflict("Claude Code input exceeds bound")
    id <- ProcessCapabilityId.parseC(recipe)
  } yield ProcessExecutionRequest(id, input = ProcessExecutionInput.Bytes(data), requestedLimits = _limits(recipe))

  private def _valid_request(request: ProcessExecutionRequest): Boolean = Option(request).exists { r =>
    (r.capability.value == assignedEditCapability || _review_recipes.exists(_._2 == r.capability.value)) && r.arguments.isEmpty &&
    r.workingDirectory.isEmpty && r.inputFiles.isEmpty && r.resourceTrees.isEmpty && r.outputs.isEmpty &&
    _admitted_limits(r.capability.value, r.requestedLimits) && (r.input match {
      case ProcessExecutionInput.Bytes(data) => data.nonEmpty && data.size <= _input_limit(r.capability.value)
      case _ => false
    })
  }

  def executeC(core: ActionCall.Core, request: ProcessExecutionRequest,
      expectedProgram: Option[String] = None): Consequence[Execution] = {
    if (!_valid_request(request))
      Consequence.stateConflict("Claude Code request crosses its fixed process recipe")
    else if (request.capability.value == capability) {
      _structured_runner_c(core).flatMap { runner =>
        _shared_observation_c(core, runner, request, "execute", expectedProgram)
          .map(Execution.Shared(_)).recoverWith(reason => Consequence.success(Execution.Uncertain(reason)))
      }.recoverWith(reason => Consequence.success(Execution.NotStarted(reason)))
    } else ProcessExecutionAdmission.resolveC(core.executionContext.scope, request) match {
      case Consequence.Failure(reason) => Consequence.success(Execution.NotStarted(reason))
      case Consequence.Success(execution) => new Runner(core).runC(execution) match {
        case Consequence.Success(result) => Consequence.success(Execution.Observed(result))
        case Consequence.Failure(reason) => Consequence.success(Execution.Uncertain(reason))
      }
    }
  }

  /** Resolve the admitted program before recording a workflow execution claim. */
  def registeredProgramC(core: ActionCall.Core, request: ProcessExecutionRequest): Consequence[String] = {
    if (core == null || !_valid_request(request))
      Consequence.stateConflict("Claude Code request crosses its fixed process recipe")
    else if (request.capability.value == capability) for {
      runner <- _structured_runner_c(core)
      observation <- _shared_observation_c(core, runner, request, "preflight")
      identity <- observation.hcursor.get[String]("program").toOption
        .filter(_ => observation.hcursor.get[String]("disposition").contains("ready"))
        .map(Consequence.success).getOrElse(Consequence.configurationInvalid("Claude Code structured program is not admitted"))
    } yield identity
    else ProcessExecutionAdmission.resolveC(core.executionContext.scope, request).map(_.definition.safeProgramIdentity)
  }

  private def _structured_runner_c(core: ActionCall.Core): Consequence[AiRunner] =
    core.component.flatMap(_.port.get[StructuredSocket])
      .map(_.aiRunner(ComponentSelector())(using core.executionContext))
      .getOrElse(Consequence.configurationInvalid("Textus AI Claude Code structured capability is unavailable"))

  private def _shared_observation_c(core: ActionCall.Core, runner: AiRunner, request: ProcessExecutionRequest,
      operation: String, expectedProgram: Option[String] = None): Consequence[Json] = for {
    payload <- request.input match {
      case ProcessExecutionInput.Bytes(bytes) => io.circe.jawn.JawnParser(allowDuplicateKeys = false)
        .parse(new String(bytes.toArray, UTF_8)).fold(_ => Consequence.valueInvalid[Json](
          "Invalid Claude Code structured payload"), Consequence.success)
      case _ => Consequence.valueInvalid[Json]("Claude Code requires a structured payload")
    }
    prompt <- payload.hcursor.get[String]("prompt").toOption.map(Consequence.success)
      .getOrElse(Consequence.valueInvalid("Claude Code prompt is missing"))
    schema <- payload.hcursor.get[Json]("schema").toOption.filter(_.isObject).map(Consequence.success)
      .getOrElse(Consequence.valueInvalid("Claude Code schema is missing"))
    metadata = Map("ai.task.contract" -> structuredContract, "ai.task.operation" -> operation) ++
      expectedProgram.map("ai.task.expected_program" -> _)
    response <- runner.generateRecord(AiRecordRequest(prompt, Record.data("schemaJson" -> schema.noSpaces),
      metadata = metadata))(using core.executionContext)
    observation <- response.record.getString("observationJson")
      .filter(_ => response.metadata.get("ai.task.contract").contains(structuredContract))
      .flatMap(io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(_).toOption)
      .filter(_valid_shared(_, operation)).map(Consequence.success)
      .getOrElse(Consequence.valueInvalid("Invalid Textus AI Claude Code observation"))
  } yield observation

  private def _valid_shared(observation: Json, operation: String): Boolean = {
    val cursor = observation.hcursor
    val program = cursor.get[String]("program").toOption.exists(_.matches("[a-z][a-z0-9-]{0,63}"))
    val elapsed = cursor.get[Long]("elapsedMillis").toOption.exists(_ >= 0)
    val code = cursor.get[Int]("exitCode").toOption
    val output = cursor.get[Json]("output").toOption
    cursor.get[String]("provider").contains("claude-code") && (cursor.get[String]("disposition").toOption match {
      case Some("ready") => operation == "preflight" && program && output.contains(Json.Null)
      case Some("completed") => operation == "execute" && program && elapsed && code.contains(0) && output.exists(_.isObject)
      case Some("refused") => operation == "execute" && program && elapsed && code.nonEmpty && output.contains(Json.Null)
      case Some("timed-out") => operation == "execute" && program && elapsed && code.isEmpty && output.contains(Json.Null)
      case Some("not-started" | "uncertain") => code.isEmpty && output.contains(Json.Null)
      case _ => false
    })
  }

  def wasLaunched(execution: Execution): Boolean = execution match {
    case Execution.Observed(process) =>
      !Set(ProcessExecutionTermination.NotStarted, ProcessExecutionTermination.LaunchFailed,
        ProcessExecutionTermination.TerminationUnconfirmed).contains(process.termination)
    case Execution.Shared(observation) =>
      observation.hcursor.get[String]("disposition").toOption.exists(Set("completed", "refused", "timed-out"))
    case _ => false
  }

  private final class Runner(val core: ActionCall.Core) extends ProcedureActionCall {
    def runC(execution: ResolvedProcessExecution): Consequence[ProcessExecutionResult] =
      executeProgram(process_exec(execution))
    def execute(): Consequence[org.goldenport.protocol.operation.OperationResponse] =
      Consequence.stateConflict("Claude Code execution is not a public operation")
  }
  enum Result {
    case Completed(record: Json)
    case NotStarted(reason: String)
    case Refused(reason: String)
    case Uncertain(reason: String)
  }

  def observe(execution: Execution, assignedEdit: Boolean = false): Result = execution match {
    case Execution.NotStarted(_) => Result.NotStarted("Claude Code capability was not admitted")
    case Execution.Uncertain(_) => Result.Uncertain("Claude Code process outcome is unconfirmed")
    case Execution.Shared(observation) =>
      val cursor = observation.hcursor
      cursor.get[String]("disposition").toOption match {
        case Some("completed") => Result.Completed(cursor.downField("output").focus.getOrElse(Json.Null))
        case Some("refused" | "timed-out") => Result.Refused("Claude Code structured execution did not complete")
        case Some("not-started") => Result.NotStarted("Claude Code capability was not admitted")
        case _ => Result.Uncertain("Claude Code process outcome is unconfirmed")
      }
    case Execution.Observed(result) => result.termination match {
      case ProcessExecutionTermination.NotStarted =>
        Result.NotStarted("Claude Code did not start")
      case ProcessExecutionTermination.LaunchFailed =>
        Result.Uncertain("Claude Code launch outcome is unconfirmed")
      case ProcessExecutionTermination.TerminationUnconfirmed =>
        Result.Uncertain("Claude Code process termination is unconfirmed")
      case _ if result.stdout.truncated || result.stderr.truncated =>
        Result.Uncertain("Claude Code process capture is incomplete")
      case ProcessExecutionTermination.TimedOut =>
        Result.Refused("Claude Code timed out after confirmed termination")
      case ProcessExecutionTermination.Exited(code) =>
        scala.util.Try(UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(result.stdout.content.toArray)).toString).toOption
          .fold[Result](Result.Refused("Claude Code returned invalid UTF-8"))(text => classify(Some(code), true, text, assignedEdit))
      case _ => Result.Refused("Claude Code process terminated without a result")
    }
  }

  /** Validate only the finite schema vocabulary admitted by WorkflowAiOutputSchema. */
  private[admission] def diagnosticMatches(value: Json, shape: WorkflowAiOutputSchema.Shape): Boolean = {
    import WorkflowAiOutputSchema.Shape
    shape match {
      case Shape.ObjectValue(fields, additional) => value.asObject.exists { obj =>
        val names = fields.map(_.name.value).toSet
        (additional || obj.keys.forall(names)) && fields.forall { f =>
          obj(f.name.value).fold(!f.required)(v => diagnosticMatches(v, f.shape))
        }
      }
      case Shape.ArrayValue(item) => value.asArray.exists(_.forall(diagnosticMatches(_, item)))
      case Shape.BoundedArray(item, maximum) => value.asArray.exists(v => v.size <= maximum && v.forall(diagnosticMatches(_, item)))
      case Shape.AnyOf(alternatives) => alternatives.exists(diagnosticMatches(value, _))
      case Shape.NullValue => value.isNull
      case Shape.Text(values) => value.asString.exists(v => values.isEmpty || values.exists(_.value == v))
      case Shape.Numeric(integral, minimum, maximum) => value.asNumber.flatMap(_.toBigDecimal).exists { n =>
        (!integral || n.isWhole) && minimum.forall(n >= _) && maximum.forall(n <= _)
      }
      case Shape.BooleanValue => value.asBoolean.nonEmpty
    }
  }

  private[admission] def diagnosticResult(execution: Execution, schema: Option[WorkflowAiOutputSchema], ping: Boolean): Json =
    execution match {
      case shared: Execution.Shared => _shared_diagnostic(shared, schema, ping)
      case _ => _legacy_diagnostic(execution, schema, ping)
    }

  private def _shared_diagnostic(execution: Execution.Shared, schema: Option[WorkflowAiOutputSchema], ping: Boolean): Json = {
    val observation = execution.observation
    val failure = observe(execution) match {
      case Result.Completed(record) if ping &&
          !(record.asObject.exists(_.keys.toSet == Set("reply")) && record.hcursor.get[String]("reply").contains("pong")) =>
        Some("unexpected-ping-response")
      case Result.Completed(record) if !ping && !schema.exists(s => diagnosticMatches(record, s.root)) =>
        Some("schema-mismatch")
      case _ => None
    }
    observation.mapObject { obj =>
      val reason = observation.hcursor.get[String]("reason").toOption.collect {
        case "invalid-response" | "process-failed" => "execution-or-response-error"
        case "not-started" => "capability-unavailable"
        case "unconfirmed" => "execution-unconfirmed"
        case "schema-mismatch" if ping => "unexpected-ping-response"
      }
      val projected = obj.remove("exitCode").add("attempts", Json.arr())
      val fields = reason.fold(projected)(value => projected.add("reason", Json.fromString(value)))
      failure.fold(fields)(reason => fields.add("disposition", Json.fromString("refused"))
        .add("reason", Json.fromString(reason)).add("output", Json.Null))
    }
  }

  private def _legacy_diagnostic(execution: Execution, schema: Option[WorkflowAiOutputSchema], ping: Boolean): Json = {
    val observed = execution match {
      case Execution.Observed(p) => Some(p)
      case _ => None
    }
    val complete = observed.exists(p => p.stdout != null && p.stderr != null &&
      p.stdout.content != null && p.stderr.content != null &&
      p.stdout.byteCount == p.stdout.content.size.toLong && p.stderr.byteCount == p.stderr.content.size.toLong)
    val result = if (observed.nonEmpty && !complete) Result.Uncertain("Claude Code process capture is incomplete") else observe(execution)
    val envelope = observed.filter(_ => complete).flatMap(p =>
      scala.util.Try(UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(p.stdout.content.toArray)).toString).toOption)
      .flatMap(text => io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption)
    val subtype = envelope.flatMap(_.hcursor.get[String]("subtype").toOption)
    val (status, reason, output) = result match {
      case Result.Completed(record) if ping && !(record.asObject.exists(_.keys.toSet == Set("reply")) &&
          record.hcursor.get[String]("reply").toOption.contains("pong")) =>
        ("refused", "unexpected-ping-response", Json.Null)
      case Result.Completed(record) if !ping && !schema.exists(s => diagnosticMatches(record, s.root)) =>
        ("refused", "schema-mismatch", Json.Null)
      case Result.Completed(record) => ("completed", "completed", record)
      case Result.NotStarted(_) => ("not-started", "capability-unavailable", Json.Null)
      case Result.Uncertain(_) => ("uncertain", "execution-unconfirmed", Json.Null)
      case Result.Refused(_) if observed.exists(_.termination == ProcessExecutionTermination.TimedOut) =>
        ("timed-out", "timed-out", Json.Null)
      case Result.Refused(_) if subtype.flatMap(_service_refusal).nonEmpty =>
        ("refused", subtype.flatMap(_service_refusal).getOrElse("execution-or-response-error"), Json.Null)
      case Result.Refused(_) => ("refused", "execution-or-response-error", Json.Null)
    }
    def tokens(field: String): Json = envelope.flatMap(_.hcursor.downField("usage").get[Long](field).toOption)
      .filter(_ >= 0).fold(Json.Null)(Json.fromLong)
    Json.obj("disposition" -> Json.fromString(status), "reason" -> Json.fromString(reason),
      "output" -> output, "provider" -> Json.fromString("claude-code"),
      "program" -> observed.flatMap(p => Option(p.safeProgramIdentity))
        .filter(_.matches("[a-z][a-z0-9-]{0,63}")).fold(Json.Null)(Json.fromString),
      "elapsedMillis" -> observed.fold(Json.Null)(p => Json.fromLong(p.elapsedMillis)),
      "model" -> envelope.flatMap { value =>
        val cursor = value.hcursor
        cursor.get[String]("model").toOption.orElse(cursor.downField("modelUsage").focus.flatMap(_.asObject)
          .filter(_.size == 1).flatMap(_.keys.headOption))
      }.filter(_.matches("[A-Za-z0-9._:-]{1,128}")).fold(Json.Null)(Json.fromString),
      "inputTokens" -> tokens("input_tokens"), "outputTokens" -> tokens("output_tokens"),
      "cacheReadInputTokens" -> tokens("cache_read_input_tokens"),
      "cacheCreationInputTokens" -> tokens("cache_creation_input_tokens"),
      "totalTokens" -> tokens("total_tokens"),
      "attempts" -> Json.arr())
  }

  /** Process facts for a repair proposal, never an admitted workflow result. */
  final case class RepairObservation(status: String, reason: String, program: Option[String],
    elapsedMillis: Option[Long], exitCode: Option[Int], result: Option[Json])

  private def _service_refusal(subtype: String): Option[String] = subtype match {
    case "error_authentication" | "error_auth" | "error_unauthorized" => Some("authentication")
    case "error_usage" | "error_rate_limit" | "error_max_budget_usd" => Some("usage-limit")
    case _ => None
  }

  private def _process_refusal(process: ProcessExecutionResult, code: Int): String =
    if (code == 0) "invalid-response"
    else scala.util.Try(UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(process.stdout.content.toArray)).toString).toOption
      .flatMap(text => io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption)
      .filter(value => value.hcursor.get[String]("type").contains("result") && value.hcursor.get[Boolean]("is_error").contains(true))
      .flatMap(_.hcursor.get[String]("subtype").toOption).flatMap(_service_refusal).getOrElse("process-failed")

  def repairObservationC(program: String, execution: Execution,
    assignedEdit: Boolean = false): Consequence[RepairObservation] = execution match {
    case Execution.NotStarted(_) => Consequence.success(RepairObservation("not-started", "not-started", None, None, None, None))
    case Execution.Uncertain(_) => Consequence.success(RepairObservation("uncertain", "unconfirmed", None, None, None, None))
    case Execution.Shared(observation) =>
      val cursor = observation.hcursor
      val actual = cursor.get[String]("program").toOption
      val elapsed = cursor.get[Long]("elapsedMillis").toOption
      val exit = cursor.get[Int]("exitCode").toOption
      val status = cursor.get[String]("disposition").getOrElse("uncertain")
      val reason = cursor.get[String]("reason").toOption match {
        case _ if status == "completed" => "structured-proposal"
        case Some("schema-mismatch") => "invalid-response"
        case Some("authentication" | "usage-limit") if exit.contains(0) => "invalid-response"
        case value => value.getOrElse("unconfirmed")
      }
      if (actual.exists(_ != program)) Consequence.stateConflict("Claude observation crosses its registered program")
      else Consequence.success(RepairObservation(status, reason,
        actual, elapsed, exit, cursor.get[Json]("output").toOption.filter(_.isObject)))
    case Execution.Observed(p) if p == null || p.safeProgramIdentity != program || p.elapsedMillis < 0 =>
      Consequence.stateConflict("Claude repair observation crosses its registered program")
    case Execution.Observed(p) if p.stdout == null || p.stderr == null || p.stdout.content == null ||
        p.stderr.content == null || p.stdout.byteCount != p.stdout.content.size.toLong ||
        p.stderr.byteCount != p.stderr.content.size.toLong || p.artifacts == null || p.artifacts.nonEmpty =>
      Consequence.success(RepairObservation("uncertain", "incomplete-capture", Some(program), Some(p.elapsedMillis), None, None))
    case Execution.Observed(p) =>
      val elapsed = Some(p.elapsedMillis)
      val proc = Some(program)
      val value = observe(execution, assignedEdit) match {
        case Result.Completed(record) => RepairObservation("completed",
          if (assignedEdit) "structured-assignment" else "structured-proposal", proc, elapsed, Some(0), Some(record))
        case Result.NotStarted(_) => RepairObservation("not-started", "not-started", proc, elapsed, None, None)
        case Result.Uncertain(_) => RepairObservation("uncertain", "unconfirmed", proc, elapsed, None, None)
        case Result.Refused(_) => p.termination match {
          case ProcessExecutionTermination.TimedOut => RepairObservation("timed-out", "timed-out", proc, elapsed, None, None)
          case ProcessExecutionTermination.Exited(code) =>
            RepairObservation("refused", _process_refusal(p, code), proc, elapsed, Some(code), None)
          case _ => RepairObservation("uncertain", "unconfirmed", proc, elapsed, None, None)
        }
      }
      Consequence.success(value)
  }

  /** Only complete, successful process captures are eligible for decoding. An
    * incomplete capture cannot establish whether an effect or response occurred.
    * The returned object must still pass the issued workflow result decoder.
    */
  def classify(exitCode: Option[Int], complete: Boolean, text: String, assignedEdit: Boolean = false): Result = {
    if (!complete || exitCode.isEmpty || Option(text).isEmpty)
      Result.Uncertain("Claude Code process outcome or response is incomplete")
    else if (!exitCode.contains(0))
      Result.Refused("Claude Code exited unsuccessfully")
    else io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption match {
      case None => Result.Refused("Claude Code returned malformed JSON")
      case Some(json) if assignedEdit =>
        val c = json.hcursor
        if (json.asObject.exists(_.keys.toSet == Set("type", "schema_version", "result", "changes")) &&
            c.get[String]("type").toOption.contains("assigned-edit-result") &&
            c.get[String]("schema_version").toOption.contains("sm-workflow.claude-assigned-edit.v1") &&
            c.get[Json]("result").toOption.exists(_.isObject) && c.get[Vector[Json]]("changes").isRight)
          Result.Completed(json)
        else Result.Refused("Claude Code returned an invalid assigned-edit result")
      case Some(json) =>
        val c = json.hcursor
        (c.get[String]("type").toOption, c.get[String]("subtype").toOption,
          c.get[Boolean]("is_error").toOption, c.get[Json]("structured_output").toOption) match {
          case (Some("result"), Some("success"), Some(false), Some(record)) if record.isObject =>
            Result.Completed(record)
          case (Some("result"), Some(subtype), Some(true), _) if subtype.startsWith("error_") =>
            Result.Refused("Claude Code returned a terminal error: " + subtype.take(128))
          case _ => Result.Refused("Claude Code returned an invalid structured result")
        }
    }
  }

  /** Separate immutable ownership for a Claude alternative to an already
    * issued review. A claim is not a process result or permission to retry. */
  object ReviewStore {
    private val schemaVersion = "sm-workflow.claude-review-claim.v1"
    private val field = "commonEvidencePayload"
    private val prefix = "goal-phase-claude-review:"
    private val parser = io.circe.jawn.JawnParser(allowDuplicateKeys = false)

    final case class Storage(storeName: String, collection: DataStore.CollectionId)
    final case class Group(checkpoint: A.GroupedCheckpoint, identity: String, packetDigest: String)
    final case class Scope(resource: String, prior: A.Attempt, promptDigest: String,
      schemaDigest: String, criteria: Vector[String], program: String, group: Option[Group] = None)
    final case class Terminal(status: String, reason: String, result: Option[W.Result],
      process: Option[String], elapsedMillis: Option[Long], exitCode: Option[Int])
    enum State {
      case Absent
      case Claimed(nonce: String)
      case Finished(nonce: String, terminal: Terminal)
    }

    def storage(storeName: String, continuations: DataStore.CollectionId): Option[Storage] = continuations match {
      case DataStore.CollectionId.EntityStore(collection) =>
        Some(Storage(storeName, DataStore.CollectionId.EntityStore(collection.copy(name = "common_evidence"))))
      case _ => None
    }

    private def digest(value: String): String = MessageDigest.getInstance("SHA-256")
      .digest(value.getBytes(UTF_8)).map(b => f"${b & 0xff}%02x").mkString
    private def exact(value: String): Boolean = value != null && value.nonEmpty && value == value.trim &&
      value.length <= 4096 && !value.exists(_.isControl)
    private def validProgram(value: String): Boolean = value != null && value.matches("[a-z][a-z0-9-]{0,63}")
    private def hash(value: String): Boolean = value != null && value.matches("[0-9a-f]{64}")
    private def invalid[T](message: String): Consequence[T] = Consequence.stateConflict("Claude review: " + message)
    private def requireC(ok: Boolean, message: String): Consequence[Unit] =
      if (ok) Consequence.unit else invalid(message)

    /** Only the narrowly established no-send / terminal provider outcomes may
      * reach this route. Unknown, timeout, configuration errors and a caller
      * selected after uncertain delivery are deliberately not eligible. */
    def eligible(prior: A.Attempt): Boolean = Option(prior).exists { attempt =>
      A.codec.decode(A.codec.encode(attempt)).contains(attempt) && attempt.binding.origin.nonEmpty &&
        _terminal_eligible(attempt)
    }

    private def _accepted(outcome: Option[A.Outcome]): Boolean =
      outcome.exists(o => o.status == "completed" && o.result.exists(_.outcome == "accept"))

    def groupedInitialEligible(checkpoint: A.GroupedCheckpoint): Boolean =
      A.validGroupedCheckpoint(checkpoint) && checkpoint.phase == "first-result" &&
        checkpoint.binding.origin.nonEmpty && _terminal_eligible(_group_attempt(checkpoint, 1))

    def groupedEligibleOrdinals(checkpoint: A.GroupedCheckpoint): Vector[Int] =
      if (!A.validGroupedCheckpoint(checkpoint) || checkpoint.phase != "result" || checkpoint.binding.origin.isEmpty) Vector.empty
      else {
        val first = _terminal_eligible(_group_attempt(checkpoint, 1))
        val second = _terminal_eligible(_group_attempt(checkpoint, 2))
        if (first && second) Vector(1, 2)
        else if (_accepted(checkpoint.firstOutcome) && second) Vector(2)
        else if (_accepted(checkpoint.secondOutcome) && first) Vector(1)
        else Vector.empty
      }

    def groupedEligibleOrdinal(checkpoint: A.GroupedCheckpoint): Option[Int] = groupedEligibleOrdinals(checkpoint) match {
      case Vector(one) => Some(one)
      case _ => None
    }

    def groupedEligible(checkpoint: A.GroupedCheckpoint): Boolean = groupedEligibleOrdinals(checkpoint).nonEmpty

    private def _group_attempt(value: A.GroupedCheckpoint, ordinal: Int): A.Attempt =
      if (ordinal == 1) A.Attempt(value.binding, value.firstOutcome)
      else A.Attempt(value.binding.copy(attempt = A.followupRequestId(value.binding)), value.secondOutcome)

    private def _terminal_eligible(attempt: A.Attempt): Boolean = attempt.outcome.exists { value =>
          (value.status == "not-dispatched" && Set("included-allowance-declined", "provider-budget-blocked",
            "no-verified-candidate", "known-exhausted")(value.reason)) ||
          A.packageOversizedOutcome(Some(value)) ||
          (value.status == "terminated-failure" && Set("provider-terminal-failure",
            WorkflowAiDispatch.Disposition.NoUsableAnswer.wire)(value.reason) && value.receipt.nonEmpty) ||
          A.timeout(attempt.binding, value, terminalOnly = true).nonEmpty ||
          (value.status == "caller-execution" && value.receipt.exists(_.facts.hcursor
            .get[String]("ai.task.api_disposition").contains("api-declined")))
    }

    def scopeC(resource: String, prior: A.Attempt, prompt: String, schema: Json,
      criteria: Vector[String], program: String): Consequence[Scope] =
      _scope_c(resource, prior, prompt, schema, criteria, program, eligible(prior))

    private def _scope_c(resource: String, prior: A.Attempt, prompt: String, schema: Json,
      criteria: Vector[String], program: String, eligibleSource: Boolean): Consequence[Scope] = for {
      _ <- requireC(exact(resource) && eligibleSource && prior.binding.claudeProgram.contains(program) && Option(prompt).exists(_.nonEmpty) &&
        Option(schema).exists(_.isObject) && criteria != null && criteria.size <= 256 && criteria.distinct == criteria &&
        criteria.forall(exact) && validProgram(program), "invalid review scope or preceding outcome")
      _ <- requireC(prompt.getBytes(UTF_8).length <= routeOfReview(A.packageOversizedOutcome(prior.outcome)).inputBytes && schema.noSpaces.getBytes(UTF_8).length <= inputLimit,
        "review input exceeds bound")
      reference <- WorkflowRetainedWork.decodeResourceC(resource)
      b = prior.binding
      _ <- requireC(reference.sessionId == b.session && reference.identity == b.continuation &&
        reference.revision == b.revision.toString && reference.owner == "GoalPhaseWorkflow" &&
        reference.completionOperation == GoalPhaseNativeRun.completionOperation.operation &&
        reference.materialType == W.inputCodec.typeIdentity, "work resource crosses the issued review")
    } yield Scope(resource, prior, digest(prompt), digest(schema.noSpaces), criteria, program)

    /** Bind a partial review to the exact retained pair and packet. The first
      * result remains untouched; this scope cannot complete the parent work. */
    def groupScopeC(resource: String, checkpoint: A.GroupedCheckpoint, packet: String,
      prompt: String, schema: Json, criteria: Vector[String], program: String): Consequence[Scope] = for {
      _ <- requireC(groupedEligible(checkpoint) && checkpoint.workResource == resource,
        "grouped review is not a retained completed prefix")
      ordinals = groupedEligibleOrdinals(checkpoint).filter { ordinal =>
        val selected = if (ordinal == 1) checkpoint.first else checkpoint.second
        packet != null && digest(packet) == selected.packetSha256
      }
      ordinal <- ordinals match {
        case Vector(one) => Consequence.success(one)
        case _ => invalid("no unique eligible grouped review packet")
      }
      selected = if (ordinal == 1) checkpoint.first else checkpoint.second
      prior = _group_attempt(checkpoint, ordinal)
      _ <- requireC(packet != null && digest(packet) == selected.packetSha256 &&
        GoalPhaseApiReview.coverageCriteria(packet).contains(criteria) &&
        GoalPhaseApiReview.includedReviewPrompt(packet, inputLimit).toOption.exists(_._1 == prompt),
        "group packet, prompt or criteria differ from the retained selection")
      base <- _scope_c(resource, prior, prompt, schema, criteria, program, eligibleSource = true)
      scoped = base.copy(group = Some(Group(checkpoint, selected.identity, selected.packetSha256)))
      _ <- requireC(validScope(scoped), "invalid grouped review scope")
    } yield scoped

    private def selection(scope: Scope): Json = Json.obj(
      "resource" -> Json.fromString(scope.resource), "prior" -> A.codec.encode(scope.prior),
      "promptSha256" -> Json.fromString(scope.promptDigest), "schemaSha256" -> Json.fromString(scope.schemaDigest),
      "criteria" -> Json.arr(scope.criteria.map(Json.fromString)*), "program" -> Json.fromString(scope.program))
      .mapObject(fields => scope.group.fold(fields)(group => fields.add("group", Json.obj(
        "checkpoint" -> A.groupedCodec.encode(group.checkpoint), "identity" -> Json.fromString(group.identity),
        "packetSha256" -> Json.fromString(group.packetDigest)))))

    private def validScope(scope: Scope): Boolean = scope != null && exact(scope.resource) &&
      scope.group.fold(eligible(scope.prior))(group => groupedEligible(group.checkpoint)) &&
      scope.prior.binding.claudeProgram.contains(scope.program) &&
      hash(scope.promptDigest) && hash(scope.schemaDigest) && validProgram(scope.program) && scope.criteria != null &&
      scope.criteria.size <= 256 && scope.criteria.distinct == scope.criteria && scope.criteria.forall(exact) &&
      scope.group.forall { group =>
        val checkpoint = group.checkpoint
        groupedEligibleOrdinals(checkpoint).exists { ordinal =>
          val selected = if (ordinal == 1) checkpoint.first else checkpoint.second
          checkpoint.workResource == scope.resource && scope.prior == _group_attempt(checkpoint, ordinal) &&
            group.identity == selected.identity && group.packetDigest == selected.packetSha256
        }
      } &&
      selection(scope).noSpaces.getBytes(UTF_8).length <= inputLimit &&
      WorkflowRetainedWork.decodeResourceC(scope.resource).toOption.exists { ref =>
        val b = scope.prior.binding
        ref.sessionId == b.session && ref.identity == b.continuation && ref.revision == b.revision.toString &&
          ref.owner == "GoalPhaseWorkflow" && ref.completionOperation == GoalPhaseNativeRun.completionOperation.operation &&
          ref.materialType == W.inputCodec.typeIdentity
      }

    private def key(scope: Scope, kind: String): String = prefix + Base64.getUrlEncoder.withoutPadding
      .encodeToString(Json.arr((Vector(Json.fromString(scope.prior.binding.continuation),
        Json.fromLong(scope.prior.binding.revision)) ++ scope.group.toVector.map(g => Json.fromString(g.identity)))*).noSpaces.getBytes(UTF_8)) + ":" + kind
    def resultReference(scope: Scope): ContextReference = ContextReference(key(scope, "result"), "1")
    def ownsReference(reference: ContextReference): Boolean =
      reference != null && reference.identity.startsWith(prefix)
    private def owner(scope: Scope, nonce: String): Json = Json.obj("schemaVersion" -> Json.fromString(schemaVersion),
      "kind" -> Json.fromString("claim"), "selection" -> selection(scope), "nonce" -> Json.fromString(nonce))
    private def terminalJson(scope: Scope, nonce: String, value: Terminal): Json = Json.obj(
      "schemaVersion" -> Json.fromString(schemaVersion), "kind" -> Json.fromString("terminal"),
      "selection" -> selection(scope), "nonce" -> Json.fromString(nonce), "status" -> Json.fromString(value.status),
      "reason" -> Json.fromString(value.reason), "result" -> value.result.fold(Json.Null)(W.resultCodec.encode),
      "process" -> value.process.fold(Json.Null)(Json.fromString),
      "elapsedMillis" -> value.elapsedMillis.fold(Json.Null)(Json.fromLong),
      "exitCode" -> value.exitCode.fold(Json.Null)(Json.fromInt))

    private[admission] def claimRecord(scope: Scope, nonce: String): Json = owner(scope, nonce)
    private[admission] def terminalRecord(scope: Scope, nonce: String, value: Terminal): Json =
      terminalJson(scope, nonce, value)

    private def validTerminal(scope: Scope, t: Terminal): Boolean = {
      val process = t.process.forall(_ == scope.program) && t.elapsedMillis.forall(_ >= 0)
      val result = t.result.forall { value =>
        Set("accept", "repair", "decision-needed")(value.outcome) &&
          W.resultCodec.decode(W.resultCodec.encode(value)).contains(value) &&
          value.acceptance.toVector.flatMap(_.conditions.map(_.identity)).toSet == scope.criteria.toSet &&
          value.callerRouteObservation.isEmpty
      }
      process && result && (t.status match {
        case "completed" => t.reason == "typed-review" && t.result.nonEmpty && t.process.contains(scope.program) &&
          t.elapsedMillis.nonEmpty && t.exitCode.contains(0)
        case "refused" => t.result.isEmpty && t.process.contains(scope.program) && t.elapsedMillis.nonEmpty &&
          (Set("invalid-response", "process-failed")(t.reason) && t.exitCode.nonEmpty ||
            Set("authentication", "usage-limit")(t.reason) && t.exitCode.exists(_ != 0))
        case "timed-out" => t.reason == "timed-out" && t.result.isEmpty && t.process.contains(scope.program) &&
          t.elapsedMillis.nonEmpty && t.exitCode.isEmpty
        case "not-started" => t.reason == "not-started" && t.result.isEmpty && t.exitCode.isEmpty
        case "uncertain" => t.reason == "unconfirmed" && t.result.isEmpty && t.exitCode.isEmpty
        case _ => false
      }) && terminalJson(scope, "nonce", t).noSpaces.getBytes(UTF_8).length <= outputLimit
    }

    private def decodeTerminal(scope: Scope, nonce: String, value: Json): Consequence[Terminal] = {
      val c = value.hcursor
      val decoded = for {
        status <- c.get[String]("status").toOption
        reason <- c.get[String]("reason").toOption
        raw <- c.get[Option[Json]]("result").toOption
        result <- raw match {
          case None => Some(Option.empty[W.Result])
          case Some(json) => W.resultCodec.decode(json).toOption.map(Some(_))
        }
        process <- c.get[Option[String]]("process").toOption
        elapsed <- c.get[Option[Long]]("elapsedMillis").toOption
        exit <- c.get[Option[Int]]("exitCode").toOption
        terminal = Terminal(status, reason, result, process, elapsed, exit)
        if validTerminal(scope, terminal) && value == terminalJson(scope, nonce, terminal)
      } yield terminal
      decoded.map(Consequence.success).getOrElse(invalid("terminal result crosses its claim or has invalid evidence"))
    }

    private def storeC(core: ActionCall.Core, policy: Storage, id: String): Consequence[ComponentRecordStorage] =
      ComponentRecordStorage.bindForCallC(core, policy.storeName, policy.collection, DataStore.StringEntryId(id))
    private def loadRowC(core: ActionCall.Core, policy: Storage, id: String): Consequence[Option[Json]] =
      storeC(core, policy, id).flatMap(_.loadC()).flatMap {
        case None => Consequence.success(None)
        case Some(row) => row.getString(field).flatMap(parser.parse(_).toOption)
          .map(value => Consequence.success(Some(value))).getOrElse(invalid("malformed retained record"))
      }
    private def createC(core: ActionCall.Core, policy: Storage, id: String, value: Json): Consequence[Unit] = for {
      store <- storeC(core, policy, id)
      _ <- store.createC(Record.data(field -> value.noSpaces))
      saved <- loadRowC(core, policy, id)
      _ <- requireC(saved.contains(value), "record creation has no exact readback")
    } yield ()

    private[admission] def reconcileC(scope: Scope, claim: Option[Json], result: Option[Json]): Consequence[State] = for {
      _ <- requireC(validScope(scope), "invalid review scope")
      state <- (claim, result) match {
        case (None, None) => Consequence.success(State.Absent)
        case (None, Some(_)) => invalid("orphan terminal result")
        case (Some(saved), other) => for {
          nonce <- saved.hcursor.get[String]("nonce").toOption.filter(exact).map(Consequence.success)
            .getOrElse(invalid("claim has no valid nonce"))
          _ <- requireC(saved == owner(scope, nonce), "claim crosses its exact review scope")
          state <- other match {
            case None => Consequence.success(State.Claimed(nonce))
            case Some(value) => decodeTerminal(scope, nonce, value).map(State.Finished(nonce, _))
          }
        } yield state
      }
    } yield state

    def loadC(core: ActionCall.Core, policy: Storage, scope: Scope): Consequence[State] = for {
      _ <- requireC(validScope(scope), "invalid review scope")
      claim <- loadRowC(core, policy, key(scope, "claim"))
      result <- loadRowC(core, policy, key(scope, "result"))
      state <- reconcileC(scope, claim, result)
    } yield state

    def claimC(core: ActionCall.Core, policy: Storage, scope: Scope): Consequence[String] = for {
      state <- loadC(core, policy, scope)
      _ <- requireC(state == State.Absent, "review is already claimed")
      nonce = core.executionContext.idGeneration.opaqueId("sm-workflow-claude-review")
      _ <- requireC(exact(nonce), "invalid invocation identity")
      _ <- createC(core, policy, key(scope, "claim"), owner(scope, nonce))
    } yield nonce

    /** The status and process evidence are derived here from CNCF's actual
      * observation; arbitrary shell output is never retained in this store. */
    def saveC(core: ActionCall.Core, policy: Storage, scope: Scope, nonce: String,
      execution: Execution): Consequence[Terminal] = for {
      state <- loadC(core, policy, scope)
      _ <- requireC(state == State.Claimed(nonce), "result has no matching pending claim")
      terminal <- terminalC(scope, execution)
      _ <- requireC(validTerminal(scope, terminal), "invalid typed terminal evidence")
      _ <- createC(core, policy, key(scope, "result"), terminalJson(scope, nonce, terminal))
    } yield terminal

    /** Rebuild admission exclusively from an immutable successful record and
      * its actual issued independent WorkOrder; no response-declared identity is
      * used as execution evidence. */
    def completionC(core: ActionCall.Core, policy: Storage, scope: Scope,
      work: WorkflowInteraction[W.Request, Nothing]): Consequence[ContinuationResult[W.Result]] = for {
      _ <- requireC(scope.group.isEmpty, "a grouped partial result cannot complete the parent WorkOrder")
      saved <- loadC(core, policy, scope)
      completed <- saved match {
        case State.Finished(nonce, terminal) if terminal.status == "completed" && terminal.result.nonEmpty =>
          Consequence.success((nonce, terminal))
        case _ => invalid("review has no immutable completed result")
      }
      (nonce, terminal) = completed
      order <- work.current match {
        case value: WorkflowContinuation.WorkOrder[W.Request] => Consequence.success(value)
        case _ => invalid("review has no issued WorkOrder")
      }
      input <- NativeWorkflowOperationOutput.workInputC(work)
      mode <- NativeWorkflowIssuedWorkContext.goalModeC(input.kind)
      context <- NativeWorkflowIssuedWorkContext.fromIssuedC(work, mode, W.inputCodec)
      issuedReference <- WorkflowRetainedWork.referenceC(context, core)
      binding = scope.prior.binding
      disposition <- order.requirement.disposition.filter(d => d.placement == ExecutionPlacement.Delegated &&
        d.independence == ExecutionIndependence.Required && binding.origin.contains(d.originContextIdentity))
        .map(Consequence.success).getOrElse(invalid("review has no matching independent disposition"))
      request = order.request
      _ <- requireC(WorkflowRetainedWork.resource(issuedReference) == scope.resource &&
        binding.matches(input) && work.handle.instanceIdentity.value == binding.session &&
        request.runId.value == binding.session && request.continuationId.value == binding.continuation &&
        request.expectedRevision.value == binding.revision.toString && request.evidence.requiredEvidence.isEmpty &&
        request.completion.requiredFacts.isEmpty, "result crosses the issued WorkOrder")
      result <- terminal.result.map(Consequence.success).getOrElse(invalid("typed review result is absent"))
      reference = resultReference(scope)
      worker = "claude-code:" + scope.program + ":" + nonce
      evidence = ExecutionEvidence(Vector(reference), Some(worker), None,
        execution = Some(ExecutionObservation(ExecutionPlacement.Delegated, disposition.originContextIdentity,
          worker, "native-claude-code-review")))
    } yield ContinuationResult(work.handle, request.runId, request.continuationId, request.expectedRevision,
      request.context.snapshot, TypedValue(W.resultCodec.typeIdentity, result), reference, Vector.empty, evidence)

    /** Read an authentic partial verdict with its own immutable evidence reference. */
    final case class GroupedResult(group: Group, result: W.Result, reference: ContextReference, worker: String)

    def groupedResultC(core: ActionCall.Core, policy: Storage, scope: Scope): Consequence[GroupedResult] = for {
      group <- scope.group.map(Consequence.success).getOrElse(invalid("a grouped scope is required"))
      state <- loadC(core, policy, scope)
      result <- state match {
        case State.Finished(nonce, terminal) if terminal.status == "completed" && terminal.result.nonEmpty =>
          Consequence.success(GroupedResult(group, terminal.result.get, resultReference(scope), "claude-code:" + scope.program + ":" + nonce))
        case _ => invalid("grouped review has no immutable completed result")
      }
    } yield result

    private def terminalC(scope: Scope, execution: Execution): Consequence[Terminal] = execution match {
      case Execution.NotStarted(_) => Consequence.success(Terminal("not-started", "not-started", None, None, None, None))
      case Execution.Uncertain(_) => Consequence.success(Terminal("uncertain", "unconfirmed", None, None, None, None))
      case Execution.Shared(_) => repairObservationC(scope.program, execution).map { observed =>
        val result = observed.result.flatMap(record =>
          A.claudeReviewResult(record, scope.prior.binding.attempt, scope.prior.binding.continuation, scope.criteria,
            Some(scope.prior.binding.kind)).toOption)
        val (status, reason) = if (observed.status == "completed") {
          if (result.nonEmpty) ("completed", "typed-review") else ("refused", "invalid-response")
        } else (observed.status, observed.reason)
        Terminal(status, reason, result, observed.program, observed.elapsedMillis, observed.exitCode)
      }
      case Execution.Observed(p) if p == null || p.safeProgramIdentity != scope.program || p.elapsedMillis < 0 =>
        invalid("process observation crosses its registered program")
      case Execution.Observed(p) if p.stdout == null || p.stderr == null || p.stdout.content == null ||
          p.stderr.content == null || p.stdout.byteCount != p.stdout.content.size.toLong ||
          p.stderr.byteCount != p.stderr.content.size.toLong || p.artifacts == null || p.artifacts.nonEmpty =>
        Consequence.success(Terminal("uncertain", "unconfirmed", None, Some(p.safeProgramIdentity), Some(p.elapsedMillis), None))
      case Execution.Observed(p) =>
        val process = Some(p.safeProgramIdentity)
        val elapsed = Some(p.elapsedMillis)
        observe(execution) match {
          case Result.Completed(record) =>
            A.claudeReviewResult(record, scope.prior.binding.attempt, scope.prior.binding.continuation, scope.criteria,
            Some(scope.prior.binding.kind)) match {
              case Right(value) => Consequence.success(Terminal("completed", "typed-review", Some(value), process, elapsed, Some(0)))
              case Left(_) => Consequence.success(Terminal("refused", "invalid-response", None, process, elapsed, Some(0)))
            }
          case Result.Refused(_) => p.termination match {
            case ProcessExecutionTermination.Exited(code) => Consequence.success(Terminal("refused",
              _process_refusal(p, code), None, process, elapsed, Some(code)))
            case ProcessExecutionTermination.TimedOut =>
              Consequence.success(Terminal("timed-out", "timed-out", None, process, elapsed, None))
            case _ => Consequence.success(Terminal("uncertain", "unconfirmed", None, process, elapsed, None))
          }
          case Result.NotStarted(_) => Consequence.success(Terminal("not-started", "not-started", None, process, elapsed, None))
          case Result.Uncertain(_) => Consequence.success(Terminal("uncertain", "unconfirmed", None, process, elapsed, None))
        }
    }
  }
}
