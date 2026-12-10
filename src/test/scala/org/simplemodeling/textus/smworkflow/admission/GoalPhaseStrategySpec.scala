package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiRunner, AiRunnerSocketSet, AiGenerateRequest, AiGenerateResponse, AiRecordRequest, AiRecordResponse, AiChatRequest, AiChatResponse}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRecord}
import org.goldenport.cncf.workflow.WorkflowExecutionProfileParameters
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take
import io.circe.Json
import io.circe.syntax.*
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseOrderedProgression as O
import GoalPhaseWorkClassification as W
import GoalPhaseStrategy.*

/** Controlled pure and managed-native fixtures; designer and caller tool returns
  * are specification-owned observations. Ordinary storage, configured receipt
  * reading and issued-work continuation run without contacting a provider.
  * @since   Dec. 11, 2026
  * @version Dec. 10, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseStrategySpec extends AnyWordSpec with Matchers with ThreeWorkflowManagedRepositoryFixture {
  private val _plan = O.Plan("phase-plan", "1", "phase", "repository",
    Vector(O.Step("one", "Create a boundary", Vector("src/shared.scala"), Vector.empty, Vector("compile")),
      O.Step("two", "Integrate the boundary", Vector("src/shared.scala"), Vector("one"), Vector("compile", "test-admission"))),
    Vector("compile", "test"), acceptance = Some(GoalPhaseAcceptanceBoundary.Adoption("Use the boundary",
      Vector(GoalPhaseAcceptanceBoundary.Condition("coverage", "phase", true, "Cover the complete boundary"),
        GoalPhaseAcceptanceBoundary.Condition("optional", "step", false, "Retain optional guidance")))))
  private val _binding = Binding("fixture-session", _plan, O.Snapshot("a" * 40, "b" * 40))
  private val _design = Design(_plan.steps.map(step => Step(step.identity, Vector("Concrete output"),
    step.ownedPaths, step.dependencies, criteria(_plan), Vector("Preserve existing boundary"), step.checks,
    Vector("Cross-Step integration"))), criteria(_plan), Vector("Review interactions after both Steps"), _plan.phaseChecks)
  private val _intent = intent(_binding, "2")

  private def _same_instance(actual: InstanceRecord, expected: InstanceRecord): Unit = {
    (actual.definition.workflowIdentity, actual.definition.workflowRevision, actual.definition.sourceCorrelation,
      actual.definition.producerAbiIdentity, actual.definition.workflowAbiIdentity, actual.definition.bootstrapAbiIdentity,
      actual.definition.producerRevision) shouldBe
      (expected.definition.workflowIdentity, expected.definition.workflowRevision, expected.definition.sourceCorrelation,
        expected.definition.producerAbiIdentity, expected.definition.workflowAbiIdentity, expected.definition.bootstrapAbiIdentity,
        expected.definition.producerRevision)
    actual.copy(definition = expected.definition) shouldBe expected
  }

  private def _receipt(model: String): Map[String, String] = {
    val metadata = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> model,
      "ai.usage.reservation_basis" -> "verified-daily-reservation")
    metadata.updated("ai.task.route_attempts", Json.obj(
      "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
      "request_id" -> Json.fromString(_intent.request), "work_identity" -> Json.fromString(_intent.work),
      "active_attempt_id" -> Json.fromString("fixture-attempt"),
      "attempts" -> Json.arr(Json.obj("attempt_id" -> Json.fromString("fixture-attempt"),
        "route" -> Json.fromString("openai-daily"), "disposition" -> Json.fromString("completed"),
        "receipt" -> metadata.asJson))).noSpaces)
  }

  "An adopted Phase design" should {
    "cover every Step and required or optional criterion with exact scope, dependencies and checks" in {
      validateC(_binding, _design).isSuccess shouldBe true
      validateC(_binding, _design.copy(steps = _design.steps.take(1))).isSuccess shouldBe false
      validateC(_binding, _design.copy(criteria = Vector("coverage"))).isSuccess shouldBe false
      validateC(_binding, _design.copy(closureChecks = Vector("compile"))).isSuccess shouldBe false
      val changed = _design.steps.head.copy(ownedPaths = Vector("src/other.scala"))
      validateC(_binding, _design.copy(steps = changed +: _design.steps.tail)).isSuccess shouldBe false
      val unchecked = _design.steps.last.copy(validation = Vector("compile"))
      validateC(_binding, _design.copy(steps = _design.steps.init :+ unchecked)).isSuccess shouldBe false
    }

    "reject missing dependencies, cycles and unordered writers before provider dispatch" in {
      val missing = _plan.copy(steps = _plan.steps.updated(1, _plan.steps.last.copy(dependencies = Vector("missing"))))
      validateBindingC(_binding.copy(plan = missing)).isSuccess shouldBe false
      val cycle = _plan.copy(steps = _plan.steps.updated(0, _plan.steps.head.copy(dependencies = Vector("two"))))
      validateBindingC(_binding.copy(plan = cycle)).isSuccess shouldBe false
      val conflict = _plan.copy(steps = _plan.steps.updated(1, _plan.steps.last.copy(dependencies = Vector.empty)))
      validateBindingC(_binding.copy(plan = conflict)).isSuccess shouldBe false
    }

    "validate dense dependency coverage at the supported 64 Step limit" in {
      val steps = (0 until 64).map(index => O.Step("step-" + index, "Ordered shared writer",
        Vector("src/shared.scala"), (0 until index).map("step-" + _).toVector, Vector("compile"))).toVector
      validateBindingC(_binding.copy(plan = _plan.copy(steps = steps))).isSuccess shouldBe true
      val conflict = steps.updated(63, steps.last.copy(dependencies = Vector.empty))
      validateBindingC(_binding.copy(plan = _plan.copy(steps = conflict))).isSuccess shouldBe false
    }

    "accept the existing SHA-1 and SHA-256 snapshot contract and reject malformed IDs" in {
      Vector(40, 64).foreach { length =>
        validateBindingC(_binding.copy(base = O.Snapshot("a" * length, "b" * length))).isSuccess shouldBe true
      }
      Vector("", "a" * 39, "a" * 41, "a" * 63, "a" * 65, "g" * 40, "A" * 64).foreach { bad =>
        validateBindingC(_binding.copy(base = O.Snapshot(bad, "b" * 40))).isSuccess shouldBe false
        validateBindingC(_binding.copy(base = O.Snapshot("a" * 40, bad))).isSuccess shouldBe false
      }
    }

    "keep the requested designer distinct from an attributable returned designer" in {
      val metadata = _receipt("fixture-observed-designer")
      val completed = _intent.copy(disposition = "adopted", design = Some(_design),
        observedDesigner = Some(Observation("openai", "fixture-observed-designer", metadata)))
      completed.requestedDesigner shouldBe "gpt-6-astra"
      completed.observedDesigner.map(_.model) shouldBe Some("fixture-observed-designer")
      adopted(completed, _binding) shouldBe true
      adopted(completed.copy(observedDesigner = None), _binding) shouldBe false
      adopted(completed.copy(observedDesigner = Some(Observation("openai", "fabricated", metadata))), _binding) shouldBe false
      adopted(completed.copy(observedDesigner = Some(Observation("invented-provider", "fixture-observed-designer", metadata))), _binding) shouldBe false
      adopted(completed, _binding.copy(session = "other-session")) shouldBe false
      adopted(completed, _binding.copy(plan = _plan.copy(revision = "2"))) shouldBe false
      adopted(completed, _binding.copy(base = O.Snapshot("c" * 40, "b" * 40))) shouldBe false
    }

    "recognize only proven native no-send refusals without relaxing uncertain history" in {
      val unavailable = _intent.copy(disposition = "unavailable", reason = Some("typed-dispatch-runner-unavailable"))
      conclusivelyUnsent(unavailable) shouldBe true
      conclusivelyUnsent(unavailable.copy(evidence = Map("send_state" -> "not-sent"))) shouldBe true
      conclusivelyUnsent(unavailable.copy(reason = Some("provider-timeout"))) shouldBe false
      conclusivelyUnsent(unavailable.copy(evidence = Map("unknown" -> "external-attempt"))) shouldBe false
      conclusivelyUnsent(_intent) shouldBe false
      conclusivelyUnsent(unavailable.copy(disposition = "uncertain")) shouldBe false
      follows(unavailable, _intent) shouldBe false
      follows(_intent.copy(disposition = "uncertain"), _intent) shouldBe false
    }

    "round-trip durable design facts without turning an intent or unavailable observation into adoption" in {
      _intent.asJson.as[Attempt].toOption shouldBe Some(_intent)
      _design.asJson.as[Design].toOption shouldBe Some(_design)
      adopted(_intent, _binding) shouldBe false
      adopted(_intent.copy(disposition = "unavailable", reason = Some("No attributable runner")), _binding) shouldBe false
      adopted(_intent.copy(disposition = "uncertain"), _binding) shouldBe false
    }
  }

  // SQL storage and ordinary native operations; all runner outputs and caller
  // receipts are controlled fixture evidence. No provider is contacted.
  private val _nativeInput = V.GoalPhaseStartInput("phase-strategy-fixture", "sm-workflow")
  private val _native_classification = W.Assignment(
    W.Classification(W.Kind.CODING, W.Complexity.SIMPLE, W.Domain.PROGRAMMING, W.Footprint.SMALL),
    W.Classification(W.Kind.CODING, W.Complexity.COMPLEX, W.Domain.PROGRAMMING, W.Footprint.LARGE),
    W.Classification(W.Kind.REVIEW, W.Complexity.STANDARD, W.Domain.ENGINEERING, W.Footprint.SMALL))
  private val _nativePlan = _plan.copy(phase = _nativeInput.phaseIdentity, repository = _nativeInput.repositoryIdentity,
    steps = _plan.steps.map(_.copy(checks = Vector("test"), workClassification = Some(_native_classification))),
    phaseChecks = Vector("test"))
  override protected def goal_selected_paths(goal: ThreeWorkflowRuntimeParameters.Goal): Vector[Vector[String]] =
    _nativePlan.steps.map(_.ownedPaths)

  private def _nativeDesign: Design = _design.copy(steps = _design.steps.zip(_nativePlan.steps).map { (design, step) =>
    design.copy(validation = step.checks)
  }, closureChecks = _nativePlan.phaseChecks)
  private def _nativeStepDesign: GoalPhaseStepStrategy.Design = GoalPhaseStepStrategy.Design(
    _nativePlan.steps.head.ownedPaths, Vector("Preserve the boundary"), Vector("Distinctive Step guidance"),
    Vector("Implement the declared output"), Vector("Use accepted predecessor receipts"),
    _nativePlan.steps.head.checks, Vector("Check boundary interactions"), "Repair within the same owned paths")
  private final class Interrupted extends scala.util.control.ControlThrowable

  private def _nativeEpisode(mode: String)(task: (String, () => V.GoalPhaseAdvanceResult,
      () => InstanceRecord, Boolean => Unit, (String, Any) => org.goldenport.protocol.operation.OperationResponse,
      Path) => Unit): Unit = {
    val selectedPlan = if (mode == "step-difficult") _nativePlan.copy(steps = _nativePlan.steps.updated(0,
      _nativePlan.steps.head.copy(workClassification = Some(_native_classification.copy(
        implementation = _native_classification.implementation.copy(complexity = W.Complexity.COMPLEX)))))) else _nativePlan
    val workroot = Files.createDirectories(Path.of("target/sm-workflow/work/phase-strategy").toAbsolutePath).toRealPath()
    val root = Files.createTempDirectory(workroot, "phase-strategy-native-").toRealPath()
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val host = original.copy(goal = original.goal.copy(input = _nativeInput,
      candidatePaths = selectedPlan.steps.flatMap(_.ownedPaths).distinct,
      closure = original.goal.closure.copy(programs = selectedPlan.steps.zipWithIndex.map { (step, index) =>
        GoalPhaseNativeClosure.StepProgram(step.identity, index + 1)
      })))
    val profile = Json.obj("identity" -> Json.fromString("fixture-profile"), "provider" -> Json.fromString("codex"),
      "model" -> Json.fromString("gpt-6.1-sol"), "controls" -> Json.obj("effort" -> Json.fromString("xhigh")))
    val profiles = Json.obj("schemaVersion" -> Json.fromString(WorkflowExecutionProfileParameters.schemaVersion),
      "identity" -> Json.fromString("fixture-strategy-mapping"), "revision" -> Json.fromString("1"),
      "profiles" -> Json.arr(profile),
      "classes" -> Json.fromValues(Vector("CodingProgrammingRoutine", "CodingProgrammingDeep").map(name => Json.obj(
        "reasoningClass" -> Json.fromString(name), "profile" -> Json.fromString("fixture-profile")))),
      "fallbacks" -> Json.arr())
    val origin = Json.obj("schemaVersion" -> Json.fromString(GoalPhaseNativeExecution.schemaVersion),
      "current" -> Json.obj("contextIdentity" -> Json.fromString("fixture-caller"), "profile" -> profile),
      "preference" -> Json.obj("forceInline" -> Json.False, "isolateContext" -> Json.False))
    val caller = mode.startsWith("caller") || mode == "legacy" || mode == "step-no-route-caller"
    val parameters = Map("textus.resource.url.file.roots" -> root.resolve("repository").toString) ++
      (if (caller) Map(GoalPhaseNativeExecution.declaration.name -> origin.noSpaces,
        WorkflowExecutionProfileParameters.declaration.name -> profiles.noSpaces) else Map.empty[String, String])
    try _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) =>
      component.port.entries.count(_.isInstanceOf[NormalCallerReceiptSource]) shouldBe 1
      if (mode == "caller-nosource") component.withPort(Component.Port.input(
        component.port.entries.filterNot(_.isInstanceOf[CallerReceiptSource])*))
      val calls = new java.util.concurrent.atomic.AtomicInteger(0)
      val release = new java.util.concurrent.CountDownLatch(1)
      var interrupted = false
      val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.get
      val runner = new AiRunner {
        def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("Fixture forbids generate")
        def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("Fixture forbids chat")
        def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
          val id = wire.get[String]("id").toOption.get
          val work = wire.get[String]("workIdentity").toOption.get
          val thinking = wire.get[String]("thinkingModel").toOption.get
          if (wire.get[String]("contextAccess").toOption.contains("caller-local"))
            return Consequence.success(AiRecordResponse(Record.empty, None, Map(
              "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
              "ai.task.disposition" -> "caller-execution", "ai.task.thinking_model" -> thinking,
              "ai.task.caller_model" -> "gpt-6.1-sol", "ai.task.caller_effort" -> "xhigh")))
          val isStep = request.schema.toJsonStringC.toOption.exists(_.contains("sourceAnchors"))
          val expectedThinking = if (isStep && mode != "step-difficult") "standard-thinking" else "strategic-design"
          thinking shouldBe expectedThinking
          // This declared fixture resolver maps the logical model to Sol/Astra.
          // Ordinary installations retain their configured mappings, including
          // the Codex-only standard default; legacy requestedModel is absent.
          wire.get[String]("requestedModel").toOption shouldBe None
          val actualModel = if (isStep && mode == "step-fallback") "gpt-6.1-terra"
            else if (isStep && mode != "step-difficult") "gpt-6-sol" else "gpt-6-astra"
          val supplier = request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
            .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
          val prompt = take(supplier.get())
          if (isStep) prompt should include ("accepted predecessor outputs")
          calls.incrementAndGet()
          if (isStep && mode == "step-concurrent") release.await(10, java.util.concurrent.TimeUnit.SECONDS) shouldBe true
          if (isStep && mode == "step-pending") throw new Interrupted
          if (isStep && mode == "step-uncertain") return Consequence.operationInvalid("Step fixture transport uncertain")
          if (isStep && Set("step-no-route", "step-no-route-caller")(mode)) {
            val emptyRoutes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
              "request_id" -> Json.fromString(id), "work_identity" -> Json.fromString(work),
              "active_attempt_id" -> Json.Null, "attempts" -> Json.arr())
            return Consequence.success(AiRecordResponse(Record.empty, None, Map(
              "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
              "ai.task.disposition" -> "unavailable", "ai.task.thinking_model" -> thinking,
              "ai.task.reason" -> "no-eligible-route", "ai.task.route_attempts" -> emptyRoutes.noSpaces) ++
              wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)))
          }
          if (mode == "pending" && !interrupted) { interrupted = true; throw new Interrupted }
          if (mode == "uncertain") return Consequence.operationInvalid("Fixture uncertain transport")
          val metadata = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> actualModel,
            "ai.usage.reservation_basis" -> "verified-daily-reservation")
          val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
            "request_id" -> Json.fromString(id), "work_identity" -> Json.fromString(work),
            "active_attempt_id" -> Json.fromString("fixture-completed"), "attempts" -> Json.arr(Json.obj(
              "attempt_id" -> Json.fromString("fixture-completed"), "route" -> Json.fromString("openai-daily"),
              "disposition" -> Json.fromString("completed"), "receipt" -> metadata.asJson)))
          val facts = metadata ++ Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
            "ai.task.disposition" -> "api-completed", "ai.task.thinking_model" -> thinking,
            "ai.task.route_attempts" -> routes.noSpaces) ++ wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)
          Consequence.success(AiRecordResponse(GoalPhaseNativeMetadata.record(
            if (isStep) _nativeStepDesign.asJson else _nativeDesign.asJson), Some(actualModel), facts))
        }
      }
      def install(phase: Boolean): Unit = {
        if (mode == "step-concurrent" && calls.get() > 0) release.countDown()
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", "fixture-phase-designer", ComponentInstanceId.default(
          ComponentId("org.example.PhaseStrategyFixture")),
          capabilities = Set("textus-ai.generic-dispatch.v1") ++ Option.when(phase)("textus-ai.phase-25.4-routing.v1"),
          isDefault = true))))
      }
      if ((!caller && mode != "corrected") || mode == "step-no-route-caller") install(true)
      if (mode == "legacy") install(false)
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(_nativeInput, "phase-strategy-selection", "phase-strategy-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(_nativeInput),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField -> take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
            selection.participantIdentity, selectedPlan)))))
      } yield ())
      def operation(name: String, properties: List[Property]) = take(owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "GoalPhaseService", operation = name, properties = properties), actor))
      val start = read_value[V.GoalPhaseStartResult](operation("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_nativeInput)))
      def current(): InstanceRecord = {
        var found = Option.empty[InstanceRecord]
        prepare(call => call.goalCurrentC(InstanceIdentity(start.sessionId)).map(value => { found = Some(value); () }))
        found.get
      }
      def advance(): V.GoalPhaseAdvanceResult = read_value[V.GoalPhaseAdvanceResult](operation("advanceGoalPhase",
        NativeWorkflowOperationInputFixture.advance(start.sessionId)))
      task(start.sessionId, () => advance(), () => current(), phase => install(phase),
        (name, input) => {
          if (name == "rejected-report") {
            val result = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = "reportGoalPhaseStrategicObservation",
              properties = List(Property("input", input, None))), actor)
            result.isSuccess shouldBe false
            org.goldenport.protocol.operation.OperationResponse.Scalar("Expected source rejection")
          } else operation(name, List(Property("input", input, None)))
        }, root.resolve("repository"))
      if (Set("success", "corrected", "step-corrected", "step-pending", "step-uncertain", "step-no-route", "step-concurrent", "step-difficult", "step-fallback", "step-no-route-caller")(mode)) calls.get() shouldBe 2
      if (Set("uncertain", "pending")(mode)) calls.get() shouldBe 1
      if (caller && mode != "step-no-route-caller") calls.get() shouldBe 0 // legacy has no Phase routing and must never receive a Phase inference
    } finally {
      import scala.jdk.CollectionConverters.*
      if (Files.exists(root)) { val paths = Files.walk(root); try paths.iterator().asScala.toVector.reverse.foreach(Files.delete) finally paths.close() }
    }
  }

  "The ordinary native Phase strategy gate" should {
    "persist intent and result, reload the adopted design and issue implementation without redispatch" in {
      _nativeEpisode("success") { (session, advance, current, _, _, _) =>
        advance().kind shouldBe "Wait"
        val designed = current()
        designed.history.map(_.causation.value).takeRight(2) shouldBe Vector(intentCause, resultCause)
        advance().kind shouldBe "Wait"
        current().history.map(_.causation.value).takeRight(2) shouldBe Vector(intentCause, resultCause)
        val issued = advance()
        issued.work.map(_.kind) shouldBe Some("ImplementStep")
        issued.message should include ("Distinctive Step guidance")
        current().history.take(designed.history.size) shouldBe designed.history
        advance().work.map(_.kind) shouldBe Some("ImplementStep")
      }
    }
    "retain unavailable no-send history and continue the same Plan after corrected routing" in {
      _nativeEpisode("corrected") { (_, advance, current, install, _, _) =>
        val stopped = advance()
        stopped.work shouldBe None
        val unavailable = current()
        install(true)
        advance().kind shouldBe "Wait"
        current().history.take(unavailable.history.size) shouldBe unavailable.history
        current().history.map(_.causation.value).count(_ == intentCause) shouldBe 2
        advance().kind shouldBe "Wait" // real Step design is a separate native boundary
        advance().work.map(_.kind) shouldBe Some("ImplementStep")
      }
    }
    "hold an uncertain result through native reload without another dispatch or implementation" in {
      _nativeEpisode("uncertain") { (_, advance, current, _, _, _) =>
        advance().work shouldBe None
        val held = current()
        advance().work shouldBe None
        _same_instance(current(), held)
      }
    }
    "hold a persisted intent if the dispatcher is interrupted before returning its result" in {
      _nativeEpisode("pending") { (_, advance, current, _, _, _) =>
        intercept[Interrupted](advance())
        val pending = current()
        pending.history.last.causation.value shouldBe intentCause
        advance().work shouldBe None
        _same_instance(current(), pending)
      }
    }
    "observe configured routine and difficult routes separately from the preferred designer and absent usage" in {
      Vector("step-difficult", "step-fallback").foreach { mode =>
        _nativeEpisode(mode) { (_, advance, _, _, _, _) =>
          advance().kind shouldBe "Wait"
          val retained = advance()
          val state = retained.controlSummary.get
          state.getString("requestedDesigner") shouldBe Some(if (mode == "step-difficult") "gpt-6-astra" else "gpt-6-sol")
          state.getString("observedModel") shouldBe Some(if (mode == "step-difficult") "gpt-6-astra" else "gpt-6.1-terra")
          state.getString("inputTokens") shouldBe Some("unknown")
          state.getString("outputTokens") shouldBe Some("unknown")
          advance().work.map(_.kind) shouldBe Some("ImplementStep")
        }
      }
    }
    "offer the authorized caller only after an explicit bound no-route observation" in {
      _nativeEpisode("step-no-route-caller") { (_, advance, current, _, _, _) =>
        advance().kind shouldBe "Wait"
        val handoff = advance()
        handoff.controlSummary.flatMap(_.getString("disposition")) shouldBe Some("caller-ready")
        val held = current()
        advance().work shouldBe None
        _same_instance(current(), held)
      }
    }
    "hold interrupted, unknown and no-route Step attempts without duplicate dispatch" in {
      Vector("step-pending", "step-uncertain", "step-no-route").foreach { mode =>
        _nativeEpisode(mode) { (_, advance, current, _, _, _) =>
          advance().kind shouldBe "Wait" // adopted Phase
          if (mode == "step-pending") intercept[Interrupted](advance()) else advance().work shouldBe None
          val stopped = current()
          advance().work shouldBe None
          _same_instance(current(), stopped)
        }
      }
    }
    "recover only a conclusively unsent Step selection after restoring eligible routing" in {
      _nativeEpisode("step-corrected") { (_, advance, current, install, _, _) =>
        advance().kind shouldBe "Wait"
        install(false)
        advance().work shouldBe None
        val unsent = current()
        advance().work shouldBe None
        _same_instance(current(), unsent)
        install(true)
        advance().kind shouldBe "Wait"
        advance().work.map(_.kind) shouldBe Some("ImplementStep")
        current().history.take(unsent.history.size) shouldBe unsent.history
      }
    }
    "retain the intent before concurrent Advance and adopt only one Step result" in {
      _nativeEpisode("step-concurrent") { (_, advance, current, install, _, _) =>
        advance().kind shouldBe "Wait"
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
          val pending = executor.submit(new java.util.concurrent.Callable[V.GoalPhaseAdvanceResult] {
            def call(): V.GoalPhaseAdvanceResult = advance()
          })
          val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
          while (current().history.map(_.causation.value).count(_ == intentCause) < 2 && System.nanoTime() < deadline)
            Thread.`yield`()
          current().history.map(_.causation.value).count(_ == intentCause) shouldBe 2
          advance().work shouldBe None
          install(true) // release the one controlled in-flight inference
          pending.get(10, java.util.concurrent.TimeUnit.SECONDS).kind shouldBe "Wait"
          current().history.map(_.causation.value).count(_ == resultCause) shouldBe 2
          advance().work.map(_.kind) shouldBe Some("ImplementStep")
        } finally executor.shutdownNow()
      }
    }
    "use normal configured receipt wiring with actual controlled project-adapter captures" in {
      Vector("caller", "legacy", "caller-nosource", "caller-model-unavailable", "caller-unknown").foreach { mode =>
        _nativeEpisode(mode) { (session, advance, current, _, invoke, repository) =>
          val rounds = if (Set("caller", "legacy")(mode)) Vector("phase", "step") else Vector("phase")
          rounds.foreach { round =>
          val stopped = advance()
          stopped.work shouldBe None
          val status = stopped.controlSummary.get
          def text(name: String): String = status.getString(name).get
          text("disposition") shouldBe "caller-ready"
          val pending = current()
          pending.suspension shouldBe None
          val input = V.GoalPhaseStrategicClaimInput(session, text("strategyReference"), text("sourceRevision"),
            text("pendingRevision"), text("attemptIdentity"), "fixture-caller")
          val ack = read_value[V.GoalPhaseStrategicClaimResult](invoke("claimGoalPhaseStrategicAttempt", input))
          ack.schemaVersion shouldBe "sm-workflow.phase-design-claim-ack.v1"
          val claimRecord = current()
          claimRecord.suspension shouldBe None
          ack.claimRevision shouldBe claimRecord.revision.value.toString
          claimRecord.history.take(pending.history.size) shouldBe pending.history
          val claimed = advance()
          claimed.work shouldBe None
          claimed.controlSummary.flatMap(_.getString("disposition")) shouldBe Some("caller-claimed")
          _same_instance(current(), claimRecord)
          val directory = Files.createDirectories(repository.resolve("target/phase-caller-evidence/" + round))
          var sequence = 0
          def adapter(operation: String, arguments: Json, success: Boolean = true): Option[Json] = {
            sequence += 1
            val file = directory.resolve("adapter-input-" + sequence + ".json")
            Files.writeString(file, arguments.noSpaces)
            val process = new ProcessBuilder("uv", "run", "--no-cache", "--managed-python", "--no-python-downloads", "python",
              Path.of("scripts/goal-phase-dispatch.py").toAbsolutePath.toString,
              operation, file.toString).redirectErrorStream(true).start()
            val output = new String(process.getInputStream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
            val exit = process.waitFor()
            if (success) {
              withClue(output) { exit shouldBe 0 }
              Some(io.circe.parser.parse(output).toOption.get)
            } else { exit should not be 0; None }
          }
          val ackJson = Json.obj("schemaVersion" -> Json.fromString(ack.schemaVersion), "status" -> Json.fromString(ack.status),
            "sessionId" -> Json.fromString(ack.sessionId), "strategyReference" -> Json.fromString(ack.strategyReference),
            "attemptIdentity" -> Json.fromString(ack.attemptIdentity), "sourceRevision" -> Json.fromString(ack.sourceRevision),
            "pendingRevision" -> Json.fromString(ack.pendingRevision), "claimRevision" -> Json.fromString(ack.claimRevision),
            "callerIdentity" -> Json.fromString(ack.callerIdentity), "participantIdentity" -> Json.fromString(ack.participantIdentity),
            "designInput" -> Json.fromString(ack.designInput))
          val launch = Json.obj("task_name" -> Json.fromString("fixture-worker"), "model" -> Json.fromString("gpt-6.1-sol"),
            "reasoning_effort" -> Json.fromString("xhigh"), "message" -> Json.fromString(ack.designInput))
          val preparation = Json.obj("ack" -> ackJson,
            "current" -> io.circe.parser.parse(claimed.controlSummary.get.toJsonStringC.toOption.get).toOption.get,
            "launch" -> launch, "evidence_directory" -> Json.fromString(directory.toString))
          // Wrong effort cannot consume the claim. The valid preparation then
          // consumes it exclusively, and a repeat cannot expose a second launch.
          adapter("phase_design_prepare", preparation.mapObject(_.add("launch",
            launch.mapObject(_.add("reasoning_effort", Json.fromString("medium"))))), success = false)
          val prepared = adapter("phase_design_prepare", preparation).get
          adapter("phase_design_prepare", preparation, success = false)
          val started = adapter("phase_design_launched", Json.obj("state" -> prepared.hcursor.downField("state").focus.get,
            "arguments" -> launch, "result" -> Json.obj("agent_id" -> Json.fromString("fixture-worker")))).get
          val terminal = Json.obj("status" -> Json.fromString(if (mode == "caller-unknown") "unknown" else "completed"),
            "executorIdentity" -> Json.fromString("fixture-worker"), "resultBytes" -> Json.fromString((if (round == "step") _nativeStepDesign.asJson else _nativeDesign.asJson).noSpaces))
          val observed = if (mode == "caller-model-unavailable") Json.obj("executorIdentity" -> Json.fromString("fixture-worker"))
            else Json.obj("executorIdentity" -> Json.fromString("fixture-worker"), "model" -> Json.fromString("gpt-6.1-sol"),
              "entitlement" -> Json.fromString("codex-subscription"), "source" -> Json.fromString("fixture-caller-tool-observation"))
          val captureArgs = Json.obj("state" -> started, "terminal" -> terminal, "observed" -> observed,
            "evidence_directory" -> Json.fromString(directory.toString))
          val pointer = adapter("phase_design_capture", captureArgs).get
          adapter("phase_design_capture", captureArgs, success = false)
          def report(value: Json) = V.GoalPhaseStrategicObservationInput(session, ack.strategyReference, ack.sourceRevision,
            ack.claimRevision, ack.attemptIdentity, value.noSpaces)
          if (mode == "caller") {
            val artifact = Path.of(java.net.URI.create(pointer.hcursor.get[String]("resource").toOption.get))
            val originalBytes = Files.readString(artifact)
            invoke("rejected-report", report(pointer.mapObject(_.add("sha256", Json.fromString("0" * 64)))))
            _same_instance(current(), claimRecord)
            invoke("rejected-report", report(pointer.mapObject(_.add("resource",
              Json.fromString(directory.resolve("missing.json").toUri.toString)))))
            _same_instance(current(), claimRecord)
            val outside = Files.createTempFile(repository.getParent, "phase-caller-outside-roots-", ".json")
            try {
              Files.writeString(outside, originalBytes)
              invoke("rejected-report", report(pointer.mapObject(_.add("resource", Json.fromString(outside.toUri.toString)))))
              _same_instance(current(), claimRecord)
            } finally Files.delete(outside)
            val document = io.circe.parser.parse(originalBytes).toOption.get
            def rejectArtifact(changed: Json): Unit = {
              Files.writeString(artifact, changed.noSpaces)
              invoke("rejected-report", report(pointer.mapObject(_.add("sha256", Json.fromString(sha256(changed.noSpaces))))))
              _same_instance(current(), claimRecord)
              Files.writeString(artifact, originalBytes)
            }
            rejectArtifact(document.mapObject(_.add("state", document.hcursor.downField("state").focus.get.mapObject(
              _.add("claimRevision", Json.fromString("0"))))))
            rejectArtifact(document.mapObject(_.add("claimIdentity", document.hcursor.downField("claimIdentity").focus.get.mapObject(
              _.add("attemptIdentity", Json.fromString("crossed-attempt"))))))
          }
          val retained = read_value[V.GoalPhaseAdvanceResult](invoke("reportGoalPhaseStrategicObservation", report(pointer)))
          retained.work shouldBe None
          val outcome = retained.controlSummary.get.getString("disposition").get
          if (Set("caller", "legacy")(mode)) {
            outcome shouldBe "adopted"
            if (round == "step") {
              val issued = advance()
              issued.work.map(_.kind) shouldBe Some("ImplementStep")
              issued.message should include ("Distinctive Step guidance")
            }
          } else {
            outcome shouldBe (if (mode == "caller-model-unavailable") "unavailable" else "uncertain")
            val held = current()
            advance().work shouldBe None
            _same_instance(current(), held)
          }
          }
        }
      }
    }

  }

}
