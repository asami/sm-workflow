package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{HistoryEntry, InstanceIdentity}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{ContinuationResult, ExecutionEvidence, ExecutionObservation, TypedValue, WorkflowContinuation, WorkflowInteraction}
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

/** Executable specification for the actual GoalPhase Advance review route.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec.  4, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseNativeReviewRoutingSpec extends AnyWordSpec with Matchers with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _source_path = "src/main/scala/RepairExample.scala"
  private val _support_path = "src/main/scala/RepairSupport.scala"

  private val _materialized = new java.util.IdentityHashMap[AiRecordRequest, String]()

  private def _generic(request: AiRecordRequest): io.circe.HCursor =
    parse(request.metadata("ai.task.generic")).fold(error => fail(error.message), identity).hcursor

  private def _materialize(request: AiRecordRequest): Unit = {
    val supplier = request.properties.find(_.name == "textus-ai.generic-dispatch.encoder")
      .getOrElse(fail("Typed content supplier is absent")).value
      .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
    val text = supplier.get().toOption.getOrElse(fail("Typed content could not be materialized"))
    _materialized.put(request, text)
  }

  private def _packet(request: AiRecordRequest): Json =
    Option(_materialized.get(request)).flatMap(_.linesIterator.toVector.lastOption).flatMap(parse(_).toOption)
      .getOrElse(fail("The issued provider input has no complete candidate packet"))

  private def _isRepair(request: AiRecordRequest): Boolean =
    _packet(request).hcursor.downField("scope").get[String]("kind").toOption.contains("RepairStep")

  private def _id(request: AiRecordRequest): String =
    _generic(request).get[String]("id").fold(error => fail(error.message), identity)

  private def _repairPacket(request: AiRecordRequest): Json = {
    val envelope = _packet(request).hcursor
    val scope = envelope.downField("scope")
    scope.get[String]("kind").toOption shouldBe Some("RepairStep")
    scope.get[String]("resultType").toOption shouldBe Some("GoalPhaseWorkResult")
    val content = envelope.get[Vector[String]]("content").fold(error => fail(error.message), identity)
    content.size shouldBe 1
    val packet = content.head.linesIterator.toVector.lastOption.flatMap(parse(_).toOption)
      .getOrElse(fail("The repair material has no complete candidate packet"))
    scope.get[String]("purpose").toOption shouldBe packet.hcursor.get[String]("purpose").toOption
    scope.get[String]("candidate").toOption shouldBe packet.hcursor.get[String]("candidate").toOption
    packet
  }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("sbtPrograms absent")).mapArray(_.map(_.mapObject(
        _.add("operation", Json.fromString("compile")))))))

  "The ordinary native GoalPhase review route" should {
    "enable continuation only for the selected installed member" in {
      def runner: AiRunner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = Consequence.operationInvalid("unused")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = Consequence.operationInvalid("unused")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = Consequence.operationInvalid("unused")
      }
      val selected = runner
      val other = runner
      val component = ComponentId("org.example.ContinuationFixture")
      val socket = new AiRunnerSocketSet {}
      val base = SpiMemberMetadata("ai-runner", component.name, ComponentInstanceId.default(component),
        capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.provider-routing.v1"))
      socket.installSpiMembers(Vector(ResolvedSpiMember(selected, base)))
      WorkflowAiDispatch.supportsContinuation(socket, selected) shouldBe false
      socket.installSpiMembers(Vector(ResolvedSpiMember(selected, base.copy(capabilities = base.capabilities + "textus-ai.response-continuation.v1"))))
      WorkflowAiDispatch.supportsContinuation(socket, selected) shouldBe true
      WorkflowAiDispatch.supportsContinuation(socket, other) shouldBe false
      socket.installSpiMembers(Vector(ResolvedSpiMember(selected, base), ResolvedSpiMember(other,
        base.copy(capabilities = base.capabilities + "textus-ai.response-continuation.v1"))))
      WorkflowAiDispatch.supportsContinuation(socket, selected) shouldBe false
    }
    "fence an invocation-local continuation to its exact first receipt" in {
      val scope = WorkflowAiDispatch.continuationScope("work-1", "tree-1", "criteria-1", "request-1")
      val exchange = WorkflowAiDispatch.initialContinuation(scope)
      val claim = Record.dataAuto("kind" -> "claim")
      val first = exchange.apply(claim).toOption.get
      parse(first.toJsonStringC.toOption.get).toOption.get.hcursor.get[String]("kind").toOption shouldBe Some("initial")
      exchange.apply(claim).toOption shouldBe None
      val secret = "a" * 64
      val previous = Record.dataAuto("kind" -> "previous", "work" -> scope.work.value, "candidate" -> scope.candidate.value,
        "conditions" -> scope.conditions.value, "firstRequest" -> scope.firstRequest.value, "organization" -> "org-1",
        "project" -> "project-1", "model" -> "model-1", "responseId" -> "resp_1",
        "capability" -> secret, "provider" -> "openai")
      exchange.apply(previous).toOption.nonEmpty shouldBe true
      exchange.apply(previous).toOption shouldBe None
      exchange.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_other")) shouldBe None
      val next = exchange.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_1")).get
      next.toString should not include secret
      val second = parse(next.apply(claim).toOption.get.toJsonStringC.toOption.get).toOption.get.hcursor
      second.get[String]("kind").toOption shouldBe Some("follow-up")
      second.get[String]("capability").toOption shouldBe Some(secret)
      exchange.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_1")) shouldBe None
      next.apply(Record.dataAuto("kind" -> "no-result")).toOption.nonEmpty shouldBe true
      next.completedWithoutPrevious shouldBe true
      val local = WorkflowAiDispatch.initialContinuation(scope)
      local.apply(claim).toOption.nonEmpty shouldBe true
      local.apply(Record.dataAuto("kind" -> "no-result")).toOption.nonEmpty shouldBe true
      local.completedWithoutPrevious shouldBe true
      local.followup(Map.empty) shouldBe None
      val crossed = WorkflowAiDispatch.initialContinuation(scope)
      crossed.apply(claim).toOption.nonEmpty shouldBe true
      val wrong = Record.dataAuto("kind" -> "previous", "work" -> scope.work.value, "candidate" -> ("0" * 64),
        "conditions" -> scope.conditions.value, "firstRequest" -> scope.firstRequest.value, "organization" -> "org-1",
        "project" -> "project-1", "model" -> "model-1", "responseId" -> "resp_1",
        "capability" -> secret, "provider" -> "openai")
      crossed.apply(wrong).toOption shouldBe None
      crossed.followup(Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "model-1",
        "openai.response_id" -> "resp_1")) shouldBe None
    }
    Vector("completed", "grouped-completed", "missing-acceptance", "declined", "context-incomplete", "uncertain",
      "completed-http-identity", "configuration-preflight", "configuration-no-send", "daily-uncertain", "reissue-unknown", "review-repair", "generic-uncertain",
      "generic-repair-uncertain", "file-effect-uncertain",
      "legacy-only", "required-generic-only").foreach { mode =>
      s"exercise the $mode route without replay" in {
        Given("an isolated logical-dispatch Phase with a real candidate and a synthetic bounded OpenAI runner")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/native-review-attempt").toAbsolutePath)
        val root = Files.createTempDirectory(parent, mode + "-").toRealPath()
        val input = V.GoalPhaseStartInput("native-review-fixture", "sm-workflow")
        val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
        val normal = ThreeWorkflowNormalHostFixture.definition(root)
        val configuredacceptance = mode == "missing-acceptance"
        val repairing = Set("review-repair", "generic-repair-uncertain", "file-effect-uncertain")(mode)
        val expected = if (repairing)
          "object RepairExample { val value: Int = 42 + RepairSupport.value - 42 }\n"
        else "object RepairExample { val value: Int = 42 }\n"
        val replacements = Vector(_source_path -> expected, _support_path -> "object RepairSupport { val value: Int = 42 }\n")
        val sources = if (repairing) replacements.map((path, text) => path -> text.replace("42", "17"))
          else if (mode == "grouped-completed") replacements
          else Vector(_source_path -> expected)
        val paths = sources.map(_._1)
        val finding = "RepairExample and RepairSupport both return 17; restore the required value 42."
        val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
          stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
          phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
        val plan = GoalPhaseOrderedProgression.Plan("fixture-native-review", "1", input.phaseIdentity,
          input.repositoryIdentity, Vector(GoalPhaseOrderedProgression.Step("step-1", "Compile the isolated sources with value 42",
            paths, Vector.empty, Vector(check.identity))), Vector(check.identity), repairLimit = 4,
          acceptance = Option.when(configuredacceptance)(GoalPhaseAcceptanceBoundary.Adoption("Verify the source change", Vector.empty)))
        val parameters = Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision,
          GoalPhaseNativeExecution.logicalOrigin.name -> "fixture-native-review-origin") ++
          (if (mode == "required-generic-only") Map(ThreeWorkflowRuntimeParameters.aiRoutingPolicy.name -> "local-complimentary-priority") else Map.empty[String, String])
        val provider = ComponentId("org.example.NativeReviewFixture")
        var calls = Vector.empty[AiRecordRequest]
        var sentReviews = Vector.empty[AiRecordRequest]
        var dailyAttempts = Vector.empty[AiRecordRequest]
        var configurationCorrected = false
        var callerLocalWorks = Vector.empty[String]
        var liverepairintents = Map.empty[String, String]
        val runner = new AiRunner {
          def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected generate")
          def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected chat")
          def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            if (req.metadata.get("ai.task.contract").contains("textus-ai.bounded-included-task.v1")) {
              dailyAttempts :+= req
              req.metadata("ai.task.allowance-mode") shouldBe "verified-daily"
              req.requirement.provider shouldBe Some("openai")
              if (!configurationCorrected) return Consequence.configurationInvalid(
                "OpenAI daily allowance is not configured for the current UTC day")
              sentReviews :+= req
              val actualModel = "gpt-5.6-terra"
              val receipt = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> actualModel,
                "ai.usage.reservation_basis" -> "verified-daily-reservation",
                "openai.response_id" -> ("resp_daily_fixture_" + req.metadata("ai.task.id").split(":").last))
              return Consequence.success(AiRecordResponse(Record.dataAuto("outcome" -> "accept",
                "summary" -> "Daily fixture accepts the actual source", "findings" -> Vector.empty[String]),
                Some(actualModel), req.metadata ++ receipt))
            }
            val wire = _generic(req)
            val typedId = _id(req)
            val thinking = wire.get[String]("thinkingModel").fold(error => fail(error.message), identity)
            val caller = thinking match {
              case "standard-thinking" => ("gpt-6.1-terra", "high")
              case "independent-technical-review" => ("gpt-6.1-sol", "high")
              case "bounded-source-correction" => ("gpt-6.1-terra", "high")
              case other => fail(s"Unexpected fixture thinking model: $other")
            }
            wire.downField("callerModel").focus shouldBe None
            wire.downField("callerEffort").focus shouldBe None
            if (wire.get[String]("contextAccess").toOption.contains("caller-local")) {
              callerLocalWorks :+= wire.get[String]("workIdentity").fold(error => fail(error.message), identity)
              return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "caller-execution", "ai.task.reason" -> "caller-local fixture",
                "ai.task.thinking_model" -> thinking,
                "ai.task.caller_model" -> caller._1, "ai.task.caller_effort" -> caller._2)))
            }
            calls :+= req
            _materialize(req)
            val program = _isRepair(req)
            thinking shouldBe (if (program) "bounded-source-correction" else "independent-technical-review")
            if (program) {
              val checkout = root.resolve("repository").toAbsolutePath.normalize()
              val path = checkout.resolve("target/sm-workflow/logs").resolve(GoalPhaseRepairExecutionLog.FILENAME)
              val events = Files.readString(path).linesIterator.map(line =>
                parse(line).fold(error => fail(error.message), _.hcursor)).toVector
              events.map(_.get[String]("schemaVersion").toOption).distinct shouldBe
                Vector(Some("sm-workflow.ai-opportunity-event.v1"))
              events.map(_.get[String]("workflow").toOption).distinct shouldBe Vector(Some("goal-phase"))
              events.map(_.get[String]("checkout").toOption).distinct shouldBe Vector(Some(checkout.toString))
              val dispatch = events.filter(event =>
                event.get[String]("tool").contains("included-ai") && event.get[String]("attempt").contains(typedId))
              dispatch.map(_.get[String]("event").toOption) shouldBe Vector(Some("candidate"), Some("selected"), Some("dispatch"))
              dispatch.map(_.get[String]("continuation").toOption).distinct shouldBe Vector(wire.get[String]("workIdentity").toOption)
              val evidence = dispatch.map(_.get[String]("evidence").fold(error => fail(error.message), identity))
              evidence.distinct.size shouldBe 1
              liverepairintents += typedId -> evidence.head
            }
            if (Set("generic-uncertain", "generic-repair-uncertain")(mode)) {
              val generic = parse(req.metadata("ai.task.generic")).toOption.get.hcursor
              val id = generic.get[String]("id").toOption.get
              if (mode == "generic-repair-uncertain" && calls.size == 1) {
                val result = Record.dataAuto("outcome" -> "repair", "summary" -> "Both values violate the required literal.",
                  "findings" -> Vector(finding))
                return Consequence.success(AiRecordResponse(result, Some("gpt-6-astra"), Map(
                  "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
                  "ai.task.disposition" -> "api-completed", "ai.task.thinking_model" -> thinking, "ai.execution.provider" -> "openai",
                  "ai.execution.model" -> "gpt-6-astra", "openai.response_id" -> "resp_generic_fixture",
                  "ai.usage.reservation_basis" -> "verified-daily-reservation")))
              }
              return Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
                "ai.task.disposition" -> "caller-execution", "ai.task.api_disposition" -> "api-uncertain",
                "ai.task.api_result" -> Json.obj("schema_version" -> Json.fromString("textus-ai.api-observation.v1"),
                  "request_id" -> Json.fromString(id), "work_identity" -> Json.fromString(generic.get[String]("workIdentity").toOption.get),
                  "result_identity" -> Json.fromString(generic.get[String]("resultIdentity").toOption.get),
                  "disposition" -> Json.fromString("api-uncertain"), "reason" -> Json.fromString("provider outcome unknown")).noSpaces,
                "ai.task.reason" -> "provider outcome unknown", "ai.task.thinking_model" -> thinking,
                "ai.task.caller_model" -> caller._1, "ai.task.caller_effort" -> caller._2,
                "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8")))
            }
            if (mode == "daily-uncertain" && calls.size == 1) {
              sentReviews :+= req
              return Consequence.success(AiRecordResponse(Record.empty, Some("gpt-6-astra"), Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "api-uncertain", "ai.task.reason" -> "provider outcome unknown",
                "ai.task.thinking_model" -> thinking, "ai.execution.provider" -> "openai",
                "ai.usage.reservation_basis" -> "verified-daily-reservation")))
            }
            if (mode == "configuration-preflight" || (mode == "configuration-no-send" && !configurationCorrected)) {
              val preparation = Consequence.configurationInvalid(
                "Invalid textus.ai.bounded-task.openai-groups: private-fixture-detail").conclusion ++
                Consequence.operationIllegal("ai.task.generic.preparation", "Generic task preparation failed").conclusion
              val conclusion = if (mode == "configuration-no-send")
                preparation ++ Consequence.operationIllegal(WorkflowAiDispatch.preparationNoSendCode,
                  "No route dispatched this request").conclusion
              else preparation
              Consequence.Failure(conclusion)
            }
            else if (mode == "uncertain" || mode == "reissue-unknown" && calls.size == 1)
              Consequence.operationInvalid("Fixture transport cannot establish a final response")
            else if (Set("declined", "reissue-unknown")(mode) || repairing && !program && calls.size > 1) {
              Consequence.success(AiRecordResponse(Record.empty, None, Map(
                "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "caller-execution", "ai.task.api_disposition" -> "api-declined",
                "ai.task.api_result" -> Json.obj("schema_version" -> Json.fromString("textus-ai.api-observation.v1"),
                  "request_id" -> Json.fromString(typedId), "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                  "result_identity" -> Json.fromString(wire.get[String]("resultIdentity").toOption.get),
                  "disposition" -> Json.fromString("api-declined"), "reason" -> Json.fromString("known-exhausted")).noSpaces,
                "ai.task.reason" -> "known-exhausted", "ai.task.thinking_model" -> thinking,
                "ai.task.caller_model" -> caller._1, "ai.task.caller_effort" -> caller._2)))
            } else {
              sentReviews :+= req
              val responseid = if (program) "chatcmpl-NativeProgramRepairFixture"
                else "resp_native_review_fixture_" + typedId.split(":").last
              val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> typedId,
                "ai.task.disposition" -> "api-completed", "ai.task.thinking_model" -> thinking, "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
                "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8",
                "ai.usage.output_tokens" -> "13", "openai.response_id" -> responseid)
              val result = if (repairing && program) {
                val issues = _repairPacket(req).hcursor.get[Vector[Json]]("assignedIssues")
                  .fold(error => fail(error.message), identity)
                issues.map(_.hcursor.get[String]("summary").toOption) shouldBe Vector(Some(finding))
                val dispositions = issues.map { issue =>
                  val identity = issue.hcursor.get[String]("identity").fold(error => fail(error.message), value => value)
                  Record.dataAuto("issueIdentity" -> identity, "disposition" -> "FIXED", "rationale" -> "Both literals are now 42.")
                }
                val files = replacements.map((path, text) => Record.dataAuto("path" -> path, "replacement" -> text))
                if (mode == "file-effect-uncertain") {
                  val sourceDir = root.resolve("repository/src/main/scala")
                  replacements.foreach { (path, _) =>
                    Files.setPosixFilePermissions(root.resolve("repository").resolve(path), PosixFilePermissions.fromString("r--r--r--"))
                  }
                  Files.setPosixFilePermissions(sourceDir, PosixFilePermissions.fromString("r-xr-xr-x"))
                }
                Record.dataAuto("outcome" -> "completed", "summary" -> "Restored both bounded source values.",
                  "files" -> files, "issues" -> dispositions)
              } else if (repairing) Record.dataAuto("outcome" -> "repair", "summary" -> "Both values violate the required literal.",
                "findings" -> Vector(finding))
              else if (mode == "context-incomplete") Record.dataAuto("outcome" -> "insufficient-context",
                "summary" -> "Fixture needs an external interface", "findings" -> Vector.empty[String])
              else Record.dataAuto("outcome" -> "accept", "summary" -> "Fixture review accepts the actual source",
                "findings" -> Vector.empty[String])
              val facts = if (mode != "completed-http-identity") metadata else {
                val key = "ai.provider.http.request-id"
                val observed = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
                  "ai.usage.reservation_basis" -> "verified-daily-reservation", key -> "req_original_review")
                val receipt = Json.obj(observed.toVector.map((name, value) => name -> Json.fromString(value))*)
                val attempt = Json.obj("attempt_id" -> Json.fromString("completed-route"), "route" -> Json.fromString("openai-daily"),
                  "disposition" -> Json.fromString("completed"), "receipt" -> receipt)
                val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
                  "request_id" -> Json.fromString(typedId), "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
                  "active_attempt_id" -> Json.fromString("completed-route"), "attempts" -> Json.arr(attempt))
                (metadata - "openai.response_id") ++ observed + ("ai.task.route_attempts" -> routes.noSpaces)
              }
              Consequence.success(AiRecordResponse(result, Some("gpt-6-astra"), facts))
            }
          }
        }
        _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) => scala.util.boundary[Unit] {
          val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
            val created = new AiRunnerSocketSet {}
            component.withPort(Component.Port.input(created).orElse(component.port))
            created
          }
          socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
            SpiMemberMetadata("ai-runner", provider.name, ComponentInstanceId.default(provider),
              capabilities = Set(if (mode == "legacy-only") "textus-ai.bounded-included-task.v1"
                else "textus-ai.generic-dispatch.v1") ++
                Option.when(mode == "completed-http-identity")("textus-ai.phase-25.4-routing.v1") ++
                Option.when(Set("configuration-no-send", "daily-uncertain")(mode))("textus-ai.bounded-included-task.v1"),
              isDefault = true))))
          prepare(call => for {
            _ <- call.setupC(_setup_commands_(root, "Goal").size)
            selection = _goal_selection_(input, "native-review-selection", "native-review-start")
            _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
              selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
              take(ProfileSelectionJsonV1.encodeStorageC(selection))))
            _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
              take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
                selection.participantIdentity, plan)))))
          } yield ())
          def _operation_(operation: String, properties: List[Property]) = take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor))
          def _invoke_[A: ValueReader](operation: String, properties: List[Property]): A =
            read_value[A](_operation_(operation, properties))
          val started = _invoke_[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
          val session = InstanceIdentity(started.sessionId)
          def _advance_() = _operation_("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session.value))
          read_value[V.GoalPhaseAdvanceResult](_advance_()).work.map(_.kind) shouldBe Some("ImplementStep")
          var pending = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
          prepare(call => call.goalWorkC(session).map(value => { pending = Some(value); () }))
          val work = pending.getOrElse(fail("Fixture has no actual implementation assignment"))
          val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
          val profile = order.request.input.flatMap(_.value.operatingProfile).flatMap(_.dispatch).getOrElse(
            fail("Fixture has no captured logical profile"))
          val disposition = order.requirement.disposition.getOrElse(fail("Fixture has no implementation disposition"))
          if (disposition.placement.value == "DELEGATED" && !Set("legacy-only", "required-generic-only")(mode))
            callerLocalWorks should contain (order.request.continuationId.value)
          val executor = if (disposition.placement.value == "DELEGATED") "fixture-editor" else disposition.originContextIdentity
          val reference = ContextReference("native-review-fixture-implementation", "1")
          val execution = ExecutionEvidence(Vector(reference), Some(executor), execution = Some(ExecutionObservation(
            disposition.placement, disposition.originContextIdentity, executor, profile.role)))
          // The selected role is bound even when the caller cannot observe an actual model;
          // a reported foreign model must still be rejected before submission.
          val capturedProfile = order.request.input.flatMap(_.value.operatingProfile)
          GoalPhaseOperatingProfiles.admitExecutionC(capturedProfile, execution).isSuccess shouldBe true
          GoalPhaseOperatingProfiles.admitExecutionC(capturedProfile,
            execution.copy(modelIdentity = Some("foreign-model"))).isSuccess shouldBe false
          val implemented = ContinuationResult(work.handle, order.request.runId, order.request.continuationId,
            order.request.expectedRevision, order.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
              GoalPhaseNativeWork.Result("completed", "Fixture implementation", Vector.empty,
                acceptance = Option.when(configuredacceptance)(GoalPhaseAcceptanceBoundary.Report(Vector.empty, Vector.empty)))),
            reference, Vector.empty, execution)
          val checkout = root.resolve("repository")
          sources.foreach { (path, text) =>
            val file = checkout.resolve(path)
            Files.createDirectories(file.getParent)
            Files.writeString(file, text)
          }
          _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
            take(NativeWorkflowOperationInputFixture.submissionC(implemented))).accepted shouldBe true

          When("ordinary Advance validates this Step and is then called again on the same Session")
          if (Set("configuration-preflight", "configuration-no-send")(mode)) {
            def history() = {
              var entries = Vector.empty[HistoryEntry]
              prepare(call => call.goalCurrentC(session).map(value => { entries = value.history; () }))
              entries
            }
            def advanceFailure() = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = "advanceGoalPhase",
              properties = NativeWorkflowOperationInputFixture.advance(session.value)), actor) match {
              case Consequence.Failure(conclusion) => conclusion
              case _ => fail("Expected a typed provider configuration error")
            }
            val first = advanceFailure()
            val retained = history()
            val second = advanceFailure()
            Then("the configuration cause is visible without repeating the dispatch, validation or assigning a fallback")
            Vector(first, second).foreach { conclusion =>
              conclusion.causes.exists(_.observation.taxonomy.category ==
                org.goldenport.observation.Taxonomy.Category.Configuration) shouldBe true
              conclusion.causes.map(_.displayMessage).mkString(" ") should include ("textus.ai.bounded-task.openai-groups")
              conclusion.causes.map(_.displayMessage).mkString(" ") should not include ("private-fixture-detail")
            }
            val causes = retained.map(_.causation.value)
            causes.count(_ == GoalPhaseNativeReviewAttempt.resultCause) shouldBe 1
            causes should not contain GoalPhaseNativeReviewAttempt.followupIntentCause
            sentReviews shouldBe empty
            if (mode == "configuration-preflight") {
              calls.size shouldBe 1
              history() shouldBe retained
            } else {
              calls.size shouldBe 1
              dailyAttempts.size shouldBe 1
              val failed = history()
              failed.take(retained.size) shouldBe retained
              failed.drop(retained.size).map(_.causation.value) shouldBe
                Vector(GoalPhaseNativeReviewAttempt.intentCause, GoalPhaseNativeReviewAttempt.resultCause)
              configurationCorrected = true
              val resumed = read_value[V.GoalPhaseAdvanceResult](_advance_())
              _advance_()
              val stepSends = sentReviews.filter(_.metadata.get("ai.task.continuation").exists(_.contains(":ordered-review:")))
              stepSends.size shouldBe 1
              val accepted = stepSends.head
              accepted.metadata("ai.task.id") should not be _id(calls.head)
              accepted.prompt should include (_packet(calls.head).hcursor.downField("candidate").get[String]("tree").toOption.get)
              accepted.prompt should include (_packet(calls.head).hcursor.get[String]("checksReceipt").toOption.get)
              val completed = history()
              completed.take(failed.size) shouldBe failed
              val successor = completed.drop(failed.size)
              val resultCause = accepted.metadata("ai.task.id") + ":result"
              val acceptedIndex = successor.indexWhere(_.causation.value == resultCause)
              acceptedIndex should be >= 0
              successor.take(acceptedIndex).exists(_.causation.value.startsWith("ordered-validation")) shouldBe false
              successor.count(_.causation.value == resultCause) shouldBe 1
              resumed.repairProgress.foreach { progress =>
                progress.automaticCount shouldBe 0
                progress.ordinaryCount shouldBe 0
                progress.limit shouldBe 4
              }
            }
            scala.util.boundary.break(())
          }
          if (mode == "daily-uncertain") {
            read_value[V.GoalPhaseAdvanceResult](_advance_()).message should include ("UNKNOWN")
            calls.size shouldBe 1
            dailyAttempts shouldBe empty
            configurationCorrected = true
            val retried = read_value[V.GoalPhaseAdvanceResult](_advance_())
            _advance_()
            dailyAttempts.size shouldBe 1
            sentReviews.count(_.metadata.contains("ai.task.continuation")) shouldBe 1
            retried.message should include ("included-provider-result")
            scala.util.boundary.break(())
          }
          val response = _advance_()
          val control = read_control_value[V.GoalPhaseAdvanceResult](response)
          val first = read_value[V.GoalPhaseAdvanceResult](response)
          val nextResponse = _advance_()
          val nextControl = read_control_value[V.GoalPhaseAdvanceResult](nextResponse)
          val second = read_value[V.GoalPhaseAdvanceResult](nextResponse)
          if (mode == "generic-uncertain") {
            var resource = Option.empty[String]
            prepare(call => for {
              current <- call.goalWorkC(session)
              reviewmode <- NativeWorkflowIssuedWorkContext.goalModeC("ReviewStep")
              issued <- NativeWorkflowIssuedWorkContext.fromIssuedC(current, reviewmode, GoalPhaseNativeWork.inputCodec)
              reference <- WorkflowRetainedWork.referenceC(issued, call.core)
            } yield { resource = Some(WorkflowRetainedWork.resource(reference)); () })
            val publicInput = V.GoalPhaseApiReviewInput(session.value,
              resource.getOrElse(fail("Current retained review reference is absent")),
              "second-attempt", "file:///tmp/unused-review-package.json", Some(false))
            val rejected = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = "runGoalPhaseApiReview",
              properties = List(Property("input", publicInput, None))), actor)
            rejected.isSuccess shouldBe false
            rejected match {
              case Consequence.Failure(conclusion) =>
                conclusion.observation.getMessage shouldBe
                  Some("GoalPhase native run: legacy API review requires an externally issued review without native routing")
              case _ => fail("Expected the API review ownership rejection")
            }
            calls.size shouldBe 1
          }
          var history = Vector.empty[HistoryEntry]
          prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))
          Then("the dispatch seen by the repair runner refers to its persisted intent before any result event")
          liverepairintents.keySet shouldBe calls.filter(_isRepair).map(_id).toSet
          liverepairintents.foreach { case (attempt, evidence) =>
            val intent = history.find(_.causation.value == attempt + ":intent")
              .getOrElse(fail("The observed program repair dispatch has no retained intent"))
            evidence shouldBe (session.value + "@" + intent.revision.value)
          }
          var retainedReason = Option.empty[String]
          val repairDispatched = if (mode == "generic-repair-uncertain") calls.size >= 2
            else calls.exists(_isRepair)
          if (repairing && !repairDispatched) {
            if (second.work.nonEmpty) {
              prepare(call => call.goalWorkC(session).map { value =>
                retainedReason = value.current match {
                  case order: WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request] => order.presentation.reason
                  case _ => None
                }
              })
            }
            fail(s"Program repair was not dispatched; retained WorkOrder presentation.reason=$retainedReason; " +
              s"first=${first.kind}: ${first.message}, work=${first.work.map(_.kind)}, control=$control; " +
              s"second=${second.kind}: ${second.message}, work=${second.work.map(_.kind)}, control=$nextControl")
          }

          Then("the direct provider attempt is bound to this Step review and its retained outcome owns continuation")
          if (Set("legacy-only", "required-generic-only")(mode)) {
            calls shouldBe empty
            first.work.map(_.kind) shouldBe Some("ReviewStep")
            second.work.map(_.kind) shouldBe Some("ReviewStep")
            second.issuedWorkContext shouldBe first.issuedWorkContext
            val reason = if (mode == "required-generic-only") "required-ai-routing-runner-unavailable" else "typed-dispatch-runner-unavailable"
            first.message should include (reason)
            second.message should include (reason)
          } else if (Set("generic-uncertain", "generic-repair-uncertain")(mode)) {
            calls.size shouldBe (if (repairing) 2 else 1)
            val expectedKind = if (repairing) "RepairStep" else "ReviewStep"
            first.work.map(_.kind) shouldBe Some(expectedKind)
            second.work.map(_.kind) shouldBe Some(expectedKind)
            second.issuedWorkContext shouldBe first.issuedWorkContext
            first.message should include ("provider outcome unknown")
            second.message should include ("provider outcome unknown")
          } else if (mode == "file-effect-uncertain") {
            val attempt = _id(calls.find(_isRepair).getOrElse(fail("The typed repair was not dispatched")))
            first.kind shouldBe "Wait"
            second.kind shouldBe "Wait"
            first.work shouldBe None
            second.work shouldBe None
            second.message should include ("uncertain")
            calls.map(_isRepair) shouldBe Vector(false, true)
            val causes = history.map(_.causation.value)
            causes.count(_ == attempt + ":file-intent") shouldBe 1
            causes.count(_ == attempt + ":file-result") shouldBe 1
            var storedStatus = Option.empty[String]
            prepare { call =>
              given ExecutionContext = call.core.executionContext
              for {
                catalog <- GoalPhaseRuntimeCatalog.loadC()
                storage <- org.goldenport.cncf.workflow.WorkflowComponentStorage.bindC(
                  org.goldenport.cncf.component.ComponentCreate(call.core.component.get.subsystem.get,
                    org.goldenport.cncf.component.ComponentOrigin.Builtin),
                  org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId, _configuration_,
                  Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
                reader <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation,
                  GoalPhaseNativeProgramRepair.applicationCodec)
                saved <- reader.loadRetainedC(org.goldenport.cncf.workflow.WorkflowMechanicalTransition.Reference(
                  attempt + ":file-result", "1"))
              } yield { storedStatus = saved.flatMap(_.receipt.payload.value.status); () }
            }
            storedStatus shouldBe Some("uncertain")
            sources.foreach { (path, text) => Files.readString(checkout.resolve(path)) shouldBe text }
            val sourceDir = checkout.resolve("src/main/scala")
            Files.setPosixFilePermissions(sourceDir, PosixFilePermissions.fromString("rwxr-xr-x"))
            sources.foreach { (path, _) =>
              Files.setPosixFilePermissions(checkout.resolve(path), PosixFilePermissions.fromString("rw-r--r--"))
            }
          } else {
          withClue(s"mode=$mode; provider kinds=${calls.map(_.metadata.get("ai.task.kind"))}; first=${first.kind}: ${first.message}; second=${second.kind}: ${second.message}: ") {
          if (mode == "review-repair")
            calls.map(_isRepair) should contain (true)
          val stepcalls = calls.filter(req => !_isRepair(req) &&
            _packet(req).hcursor.get[String]("kind").toOption.contains("ReviewStep"))
          stepcalls.size shouldBe (if (repairing || mode == "grouped-completed") 2 else 1)
          if (mode != "completed" && mode != "grouped-completed" && !repairing) calls.size shouldBe 1
          val request = stepcalls.head
          request.metadata("ai.task.contract") shouldBe "textus-ai.generic-dispatch.v1"
          _materialized.get(request) should include ("object RepairExample")
          val continuation = _generic(request).get[String]("workIdentity").fold(error => fail(error.message), identity)
          continuation should include (session.value)
          if (mode != "grouped-completed") {
            val workrevision = history.find(_.causation.value == GoalPhaseNativeReviewAttempt.resultCause)
              .getOrElse(fail("Review result was not retained")).revision.value + 1L
            val effects = history.filter(entry => Set(workrevision - 2, workrevision - 1)(entry.revision.value))
            effects.map(_.causation.value) shouldBe Vector(GoalPhaseNativeReviewAttempt.intentCause, GoalPhaseNativeReviewAttempt.resultCause)
          }
          val causes = history.map(_.causation.value)
          val completion = _id(request) + ":result"
          mode match {
            case "grouped-completed" =>
              val packets = stepcalls.map(_packet)
              val candidates = packets.map(_.hcursor.downField("candidate").focus)
              val receipts = packets.map(_.hcursor.get[String]("checksReceipt").toOption)
              val resources = packets.map(_.hcursor.get[String]("workResource").toOption)
              candidates.distinct.size shouldBe 1
              receipts.distinct.size shouldBe 1
              resources.distinct.size shouldBe 1
              stepcalls.map(_id).distinct.size shouldBe 2
              val allocated = packets.flatMap(_.hcursor.downField("group").get[Vector[String]]("paths").toOption.get)
              allocated.toSet shouldBe paths.toSet
              allocated.distinct.size shouldBe allocated.size
              packets.foreach { packet =>
                packet.hcursor.downField("review").get[Vector[String]]("changedPaths").toOption.get.toSet shouldBe paths.toSet
                packet.hcursor.downField("review").get[String]("diff").toOption.get should include ("RepairExample")
                packet.hcursor.downField("group").get[String]("instructions").toOption.get should include ("interactions")
              }
              causes should contain (GoalPhaseNativeReviewAttempt.groupedIntentCause)
              first.work.map(_.kind) should not contain "ReviewStep"
              second.work.map(_.kind) should not contain "ReviewStep"
            case "review-repair" =>
              Then("the bounded repair applies both source replacements once and revalidates the changed candidate for fresh review")
              calls.map(_isRepair) shouldBe Vector(false, true, false)
              val repair = calls(1)
              repair.metadata("ai.task.contract") shouldBe "textus-ai.generic-dispatch.v1"
              val originaltree = _packet(request).hcursor.downField("candidate").get[String]("tree")
                .fold(error => fail(error.message), identity)
              _repairPacket(repair).hcursor.get[String]("candidate").toOption shouldBe Some(originaltree)
              replacements.foreach((path, text) => Files.readString(checkout.resolve(path)) shouldBe text)
              val attempt = _id(repair)
              val filecommit = attempt + ":file-result"
              causes.count(_ == filecommit) shouldBe 1
              causes.count(_ == completion) shouldBe 1
              val validations = causes.zipWithIndex.collect { case (cause, index) if cause == "ordered-validation:validation" => index }
              validations.size shouldBe 2
              causes.indexOf(filecommit) should be > validations.head
              causes.indexOf(filecommit) should be < validations.last
              Vector(first, second).foreach(response => response.work.map(_.kind) should not contain "RepairStep")
              val rereview = _packet(stepcalls.last)
              val newtree = rereview.hcursor.downField("candidate").get[String]("tree").fold(error => fail(error.message), identity)
              newtree should not be originaltree
              second.work.map(_.kind) shouldBe Some("ReviewStep")
              second.work.flatMap(_.candidate).map(_.tree) shouldBe Some(newtree)
              second.work.flatMap(_.review).toVector.flatMap(_.checks).map(check => check.identity -> check.exitCode) shouldBe
                Vector("compile" -> Some(0))
              var rereviewWork = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
              prepare(call => call.goalWorkC(session).map(value => { rereviewWork = Some(value); () }))
              val rereviewOrder = rereviewWork.getOrElse(fail("Fresh review was not retained")).current
                .asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              val retainedReview = rereviewOrder.request.input.map(_.value).getOrElse(fail("Fresh review request was not retained"))
              val purposeContract = retainedReview.purposeRepair.getOrElse(fail("Step purpose contract was not retained"))
              retainedReview.review.flatMap(_.intervening).nonEmpty shouldBe true
              GoalPhasePurposeRepair.validateRequestC(retainedReview).isSuccess shouldBe true
              GoalPhaseNativeWork.inputCodec.decode(GoalPhaseNativeWork.inputCodec.encode(retainedReview)).toOption shouldBe Some(retainedReview)
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(purpose = purposeContract.purpose)).isSuccess shouldBe false
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(purpose = retainedReview.purpose + " altered")).isSuccess shouldBe false
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(purposeRepair = Some(
                purposeContract.copy(ownedPaths = purposeContract.ownedPaths :+ "unowned.scala")))).isSuccess shouldBe false
              GoalPhasePurposeRepair.validateRequestC(retainedReview.copy(review = None)).isSuccess shouldBe false
              rereviewOrder.presentation.reason.getOrElse("") should include ("known-exhausted")
            case "completed" | "completed-http-identity" =>
              first.work.map(_.kind) should not contain "ReviewStep"
              second.work.map(_.kind) should not contain "ReviewStep"
              causes.count(_ == completion) shouldBe 1
              control.message should include ("allowance=verified-daily-reservation")
              control.message should include ("input tokens=8")
            case "declined" =>
              first.work.map(_.kind) shouldBe Some("ReviewStep")
              val profile = first.work.flatMap(_.operatingProfile).map(DevelopmentOperationalView.json)
                .getOrElse(fail("GoalPhase review operating profile is absent"))
              val opportunity = profile.hcursor.downField("aiOpportunity")
              opportunity.get[String]("opportunityId").toOption shouldBe Some(continuation)
              opportunity.get[String]("workflow").toOption shouldBe Some("goal-phase")
              opportunity.get[String]("checkout").toOption shouldBe Some(checkout.toAbsolutePath.normalize().toString)
              opportunity.get[String]("continuation").toOption shouldBe first.issuedWorkContext.map(_.continuationId)
              control.message should include ("known-exhausted")
              first.message should include ("known-exhausted")
              second.message should include ("known-exhausted")
              first.message.sliding("known-exhausted".length).count(_ == "known-exhausted") shouldBe 1
              second.message.sliding("known-exhausted".length).count(_ == "known-exhausted") shouldBe 1
              second.issuedWorkContext shouldBe first.issuedWorkContext
              causes should not contain completion
            case "context-incomplete" =>
              first.work.map(_.kind) shouldBe Some("ReviewStep")
              control.message should include ("review-context-incomplete")
              control.message should include ("output tokens=13")
              second.issuedWorkContext shouldBe first.issuedWorkContext
              causes should not contain completion
            case "missing-acceptance" =>
              _materialized.get(request) should include ("For a review verdict, return acceptance")
              first.kind shouldBe "Wait"
              second.kind shouldBe "Wait"
              second.message should include ("typed-result-not-admitted")
              calls.size shouldBe 1
              causes should not contain completion
            case "reissue-unknown" =>
              first.kind shouldBe "Wait"
              second.message should include ("UNKNOWN")
              calls.size shouldBe 1
              val attempt = _id(calls.head)
              def reissue(identity: String) = owner.executeOperationResponseInContext(Request.of(component = component.name,
                service = "GoalPhaseService", operation = "advanceGoalPhase",
                properties = NativeWorkflowOperationInputFixture.advance(session.value) :+
                  Property("reissueUnknownReview", identity, None)), actor)
              reissue(attempt + "-wrong").isSuccess shouldBe false
              calls.size shouldBe 1
              val fresh = read_value[V.GoalPhaseAdvanceResult](take(reissue(attempt)))
              fresh.kind shouldBe "Request"
              fresh.work.map(_.kind) shouldBe Some("ReviewStep")
              calls.size shouldBe 2
              _id(calls.last) should not be attempt
              _packet(calls.last).hcursor.downField("candidate").focus shouldBe
                _packet(calls.head).hcursor.downField("candidate").focus
              reissue(attempt).isSuccess shouldBe false
              read_value[V.GoalPhaseAdvanceResult](_advance_()).issuedWorkContext shouldBe fresh.issuedWorkContext
              calls.size shouldBe 2
              var continued = Vector.empty[HistoryEntry]
              prepare(call => call.goalCurrentC(session).map(value => { continued = value.history; () }))
              continued.take(history.size) shouldBe history
              val added = continued.drop(history.size).map(_.causation.value)
              added.count(_ == "ordered-native-review-api:reissue-unknown") shouldBe 1
              added.exists(_.startsWith("ordered-validation")) shouldBe false
              fresh.repairProgress shouldBe first.repairProgress
            case _ =>
              first.kind shouldBe "Wait"
              second.kind shouldBe "Wait"
              first.work shouldBe None
              second.work shouldBe None
              causes should not contain completion
          }
          }
          }
        }}
      }
    }
  }
}
