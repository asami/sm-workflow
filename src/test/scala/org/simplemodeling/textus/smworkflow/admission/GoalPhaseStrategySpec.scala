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
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseOrderedProgression as O
import GoalPhaseWorkClassification as W
import GoalPhaseStrategy.*

/** Controlled pure and managed-native fixtures; designer and caller tool returns
  * are specification-owned observations. Ordinary storage, configured receipt
  * reading and issued-work continuation run without contacting a provider.
  * @since   Dec. 11, 2026
  * @version Dec. 12, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseStrategySpec extends AnyWordSpec with Matchers with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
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
        observedDesigner = Some(Observation("openai", Some("fixture-observed-designer"), metadata)))
      completed.requestedDesigner shouldBe "gpt-6-astra"
      completed.observedDesigner.flatMap(_.model) shouldBe Some("fixture-observed-designer")
      adopted(completed, _binding) shouldBe true
      adopted(completed.copy(observedDesigner = None), _binding) shouldBe false
      adopted(completed.copy(observedDesigner = Some(Observation("openai", Some("fabricated"), metadata))), _binding) shouldBe false
      adopted(completed.copy(observedDesigner = Some(Observation("invented-provider", Some("fixture-observed-designer"), metadata))), _binding) shouldBe false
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

    "validate a captured caller route while retaining the historical intent contract" in {
      val route = CallerRoute(Some("fixture-caller"), "/fixture/project")
      val fresh = _intent.copy(callerRoute = Some(route))
      matchesIntent(_intent, _intent) shouldBe true
      _intent.asJson.hcursor.downField("callerRoute").focus shouldBe None
      matchesIntent(fresh, _intent) shouldBe true
      matchesIntent(fresh.copy(sourceRevision = "3"), _intent) shouldBe false
      matchesIntent(fresh.copy(callerRoute = Some(route.copy(checkout = "../elsewhere"))), _intent) shouldBe false
      matchesIntent(fresh.copy(callerRoute = Some(route.copy(context = Some("")))), _intent) shouldBe false
      val selected = fresh.copy(disposition = "caller-ready")
      follows(fresh, selected.copy(callerRoute = Some(route.copy(context = Some("different-caller"))))) shouldBe false
    }

    "replay historical caller adoption without interpreting previously unchecked effort" in {
      Given("a caller-selected designer and a terminal receipt with nonmatching effort")
      val caller = "fixture-caller"
      val participant = "fixture-participant"
      val executor = "fixture-agent"
      val decision = WorkflowAiDispatch.Decision("codex", "hardest", _intent.requestedDesigner, "xhigh", "Fixture design")
      val bytes = _design.asJson.noSpaces
      val raw = Json.obj("schema" -> "sm-workflow.phase-design-observation.v1".asJson,
        "callerIdentity" -> caller.asJson, "participantIdentity" -> participant.asJson,
        "request" -> _intent.request.asJson, "work" -> _intent.work.asJson, "outcome" -> "completed".asJson,
        "rawObservation" -> Json.obj(
          "launchReturn" -> Json.obj("task_name" -> executor.asJson),
          "terminalReturn" -> Json.obj("executorIdentity" -> executor.asJson,
            "status" -> "completed".asJson, "resultBytes" -> bytes.asJson),
          "observed" -> Json.obj("executorIdentity" -> executor.asJson, "model" -> decision.model.asJson,
            "effort" -> "high".asJson, "entitlement" -> "codex-subscription".asJson),
          "designBytes" -> bytes.asJson))
      val metadata = Map("ai.execution.provider" -> "codex", "caller" -> caller, "participant" -> participant,
        "phase_strategy_request" -> _intent.request, "phase_strategy_work" -> _intent.work,
        "execution_id" -> executor, "receipt_source" -> "project-caller-observed", "caller_observation" -> raw.noSpaces)
      val retained = _intent.copy(disposition = "adopted", design = Some(_design),
        callerChoice = Some(WorkflowAiDispatch.CallerChoice(decision, "Fixture selection")),
        callerClaim = Some(Claim(caller, participant, "3")),
        observedDesigner = Some(Observation("codex", Some(decision.model), metadata)))

      When("the runtime reads old and new strategy records")
      val legacyAdopted = adopted(retained, _binding)
      val capturedAdopted = adopted(retained.copy(callerRoute = Some(CallerRoute(Some(caller), "/fixture/project"))), _binding)

      Then("only the historical record keeps its original admission")
      legacyAdopted shouldBe true
      capturedAdopted shouldBe false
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
    steps = _plan.steps.map(step => step.copy(identity = if (step.identity == "one") "P1-08" else step.identity,
      dependencies = step.dependencies.map(_ => "P1-08"), checks = Vector("test"),
      workClassification = Some(_native_classification))),
    phaseChecks = Vector("test"))
  override protected def goal_selected_paths(goal: ThreeWorkflowRuntimeParameters.Goal): Vector[Vector[String]] =
    _nativePlan.steps.map(_.ownedPaths)

  private def _nativeDesign: Design = _design.copy(steps = _design.steps.zip(_nativePlan.steps).map { (design, step) =>
    design.copy(identity = step.identity, dependencies = step.dependencies, validation = step.checks)
  }, closureChecks = _nativePlan.phaseChecks)
  private def _nativeStepDesign: GoalPhaseStepStrategy.Design = GoalPhaseStepStrategy.Design(
    _nativePlan.steps.head.ownedPaths, Vector("Preserve the boundary"), Vector("Distinctive Step guidance"),
    Vector("Implement the declared output"), Vector("Use accepted predecessor receipts"),
    _nativePlan.steps.head.checks, Vector("Check boundary interactions"), "Repair within the same owned paths")

  private def _proposal(mode: String, round: String): Json = {
    if (round == "step")
      _nativeStepDesign.copy(testNotes = Some(Vector("Observe the relevant assertion")))
        .asJson.mapObject(_.remove("testTargets"))
    else mode match {
      case "caller-legacy-check-text" => _nativeDesign.copy(
        steps = _nativeDesign.steps.map(step => step.copy(validation = step.validation :+ "Explain the observed behavior")),
        closureChecks = _nativeDesign.closureChecks :+ "Do not add a provider-suggested command").asJson
      case "caller-invalid-design" => _nativeDesign.copy(
        steps = _nativeDesign.steps.updated(0, _nativeDesign.steps.head.copy(ownedPaths = Vector("src/other.scala")))).asJson
      case _ => _nativeDesign.copy(
        steps = _nativeDesign.steps.map(_.copy(validationNotes = Some(Vector("Describe the expected fixture behavior")))),
        closureNotes = Some(Vector("Inspect integration with both Steps"))).asJson.mapObject { fields =>
        val steps = fields("steps").get.asArray.get.map(_.mapObject(_.remove("validation")))
        fields.remove("closureChecks").add("steps", Json.fromValues(steps))
      }
    }
  }

  private def _nativeEpisode(mode: String)(task: (String, () => V.GoalPhaseAdvanceResult,
      () => InstanceRecord, (String, Any) => org.goldenport.protocol.operation.OperationResponse,
      Path) => Unit): Unit = {
    val first = _nativePlan.steps.head
    val classification = mode match {
      case "caller-difficult" => Some(_native_classification.copy(
        implementation = _native_classification.implementation.copy(complexity = W.Complexity.COMPLEX)))
      case "caller-unclassified" => None
      case _ => first.workClassification
    }
    val selectedPlan = _nativePlan.copy(steps = _nativePlan.steps.updated(0,
      first.copy(workClassification = classification)))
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
    val parameters = Map("textus.resource.url.file.roots" -> root.resolve("repository").toString) ++
      (mode match {
        case "no-caller" => Map.empty[String, String]
        case "caller-logical" | "caller-unclassified" =>
          Map(GoalPhaseNativeExecution.logicalOrigin.name -> "fixture-caller")
        case _ => Map(GoalPhaseNativeExecution.declaration.name -> origin.noSpaces,
          WorkflowExecutionProfileParameters.declaration.name -> profiles.noSpaces)
      }) ++ Option.when(mode == "caller-difficult")(WorkflowCodexLaunch.defaultEffort.name -> "xhigh")
    try _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) =>
      component.port.entries.count(_.isInstanceOf[NormalCallerReceiptSource]) shouldBe 1
      if (mode == "caller-nosource") component.withPort(Component.Port.input(
        component.port.entries.filterNot(_.isInstanceOf[CallerReceiptSource])*))
      if (mode == "caller-legacy-check-text" || mode == "caller-legacy-unknown") {
        val originalsource = new NormalCallerReceiptSource
        val legacysource = new CallerReceiptSource {
          def observeC(attempt: Attempt, raw: Json, core: org.goldenport.cncf.action.ActionCall.Core): Consequence[Option[Attempt]] =
            originalsource.observeC(attempt, raw, core).map(_.map { actual =>
              if (attempt.stepBinding.nonEmpty) actual
              else attempt.copy(disposition = "uncertain", evidence = actual.evidence,
                reason = Some("phase-design-terminal-result-or-attribution-not-admitted"))
            })
        }
        component.withPort(Component.Port.input(
          (component.port.entries.filterNot(_.isInstanceOf[CallerReceiptSource]) :+ legacysource)*))
      }
      val externalCalls = new java.util.concurrent.atomic.AtomicInteger(0)
      val selections = new java.util.concurrent.atomic.AtomicInteger(0)
      val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.get
      val runner = new AiRunner {
        def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("Fixture forbids generate")
        def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("Fixture forbids chat")
        def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
          if (!wire.get[String]("contextAccess").toOption.contains("caller-local")) {
            externalCalls.incrementAndGet()
            return Consequence.operationInvalid("Design must not request an external route")
          }
          selections.incrementAndGet()
          wire.get[String]("routingPolicy").toOption shouldBe None
          val supplier = request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
            .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
          supplier.get().isSuccess shouldBe false
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1",
            "ai.task.id" -> wire.get[String]("id").toOption.get,
            "ai.task.disposition" -> "caller-execution",
            "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.get,
            "ai.task.caller_model" -> "gpt-6.1-sol", "ai.task.caller_effort" -> "xhigh")))
        }
      }
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", "fixture-caller-designer", ComponentInstanceId.default(
          ComponentId("org.example.PhaseStrategyFixture")),
          capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.phase-25.4-routing.v1"),
          isDefault = true))))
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
      task(start.sessionId, () => advance(), () => current(),
        (name, input) => {
          if (name == "rejected-report") {
            val result = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = "reportGoalPhaseStrategicObservation",
              properties = List(Property("input", input, None))), actor)
            result.isSuccess shouldBe false
            org.goldenport.protocol.operation.OperationResponse.Scalar("Expected source rejection")
          } else operation(name, List(Property("input", input, None)))
        }, root.resolve("repository"))
      externalCalls.get() shouldBe 0
      val expected = mode match {
        case "no-caller" => 0
        case "caller" | "caller-difficult" | "caller-unclassified" | "caller-logical" |
            "caller-model-unavailable" | "caller-entitlement-unavailable" | "caller-unattributed" |
            "caller-legacy-check-text" | "caller-invalid-design" => 2
        case _ => 1
      }
      selections.get() shouldBe expected
    } finally {
      import scala.jdk.CollectionConverters.*
      if (Files.exists(root)) { val paths = Files.walk(root); try paths.iterator().asScala.toVector.reverse.foreach(Files.delete) finally paths.close() }
    }
  }

  "The ordinary native Phase strategy gate" should {
    "resolve new Codex launch fields independently and retain their sources" in {
      import WorkflowCodexLaunch.{Field, resolve}
      val hostModel = Some("gpt-6.2-sol")
      val hostEffort = Some("high")
      val inherited = Field("inherited", None)
      val model = Field("host", hostModel)
      val effort = Field("host", hostEffort)
      resolve(None, None, None, None).model shouldBe inherited
      resolve(None, None, hostModel, None).model shouldBe model
      resolve(None, None, hostModel, None).effort shouldBe inherited
      resolve(None, None, None, hostEffort).model shouldBe inherited
      resolve(None, None, None, hostEffort).effort shouldBe effort
      val captured = resolve(None, None, hostModel, hostEffort)
      captured.model shouldBe model
      captured.effort shouldBe effort
      val astra = Some("gpt-6-astra")
      resolve(astra, None, hostModel, hostEffort).model shouldBe Field("work", astra)
      resolve(astra, None, hostModel, hostEffort).effort shouldBe effort
      resolve(astra, None, hostModel, None).effort shouldBe Field("work", Some("medium"))
      resolve(astra, None, hostModel, Some("low")).effort shouldBe Field("host", Some("low"))
      resolve(None, None, astra, Some("max")).effort shouldBe Field("host", Some("max"))
      resolve(astra, None, hostModel, Some("xhigh")).effort shouldBe Field("host", Some("xhigh"))
      resolve(astra, Some("low"), hostModel, Some("xhigh")).effort shouldBe Field("work", Some("low"))
      resolve(None, Some("xhigh"), hostModel, hostEffort).effort shouldBe Field("work", Some("xhigh"))
      val changed = resolve(None, None, astra, Some("medium"))
      io.circe.parser.decode[WorkflowCodexLaunch.Selection](captured.asJson.noSpaces) shouldBe Right(captured)
      changed should not be captured
      resolve(None, None, Some("unknown"), None).valid shouldBe false
    }

    "retain a concrete no-caller refusal without sending or redispatching" in {
      _nativeEpisode("no-caller") { (_, advance, current, _, _) =>
        val first = advance()
        first.work shouldBe None
        first.controlSummary.flatMap(_.getString("disposition")) shouldBe Some("unavailable")
        first.message should include ("No authorized Codex design caller context.")
        val retained = current()
        retained.history.map(_.causation.value).takeRight(2) shouldBe Vector(intentCause, resultCause)
        advance().work shouldBe None
        _same_instance(current(), retained)
      }
    }
    "use normal configured receipt wiring with actual controlled project-adapter captures" in {
      val completed = Set("caller", "caller-difficult", "caller-unclassified", "caller-logical",
        "caller-model-unavailable", "caller-entitlement-unavailable", "caller-unattributed", "caller-legacy-check-text")
      val rejectedResults = Vector("caller-nosource", "caller-unknown", "caller-wrong-model",
        "caller-wrong-entitlement", "caller-wrong-effort", "caller-wrong-bytes", "caller-legacy-unknown",
        "caller-invalid-design")
      (completed.toVector.sorted ++ rejectedResults).foreach { mode =>
        _nativeEpisode(mode) { (session, advance, current, invoke, repository) =>
          val rounds = if (completed(mode)) Vector("phase", "step") else Vector("phase")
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
          val designInput = io.circe.parser.parse(ack.designInput).toOption.get.hcursor
          val model = if (round == "phase" || Set("caller-difficult", "caller-unclassified")(mode))
            "gpt-6-astra" else "gpt-6-sol"
          val effort = if (mode == "caller-difficult") "xhigh" else "medium"
          text("requestedDesigner") shouldBe model
          designInput.get[String]("model").toOption shouldBe Some(model)
          designInput.get[String]("reasoningEffort").toOption shouldBe Some(effort)
          designInput.get[String]("purpose").toOption.get should include ("Read only the listed paths")
          val resultfields = designInput.downField("result_schema").downField("properties")
          if (round == "step") {
            designInput.get[String]("purpose").toOption.get should include ("exact strings from binding.step.ownedPaths")
            resultfields.downField("testTargets").focus shouldBe None
            resultfields.downField("testNotes").focus.nonEmpty shouldBe true
          } else {
            resultfields.downField("closureChecks").focus shouldBe None
            resultfields.downField("closureNotes").focus.nonEmpty shouldBe true
            val stepfields = resultfields.downField("steps").downField("items").downField("properties")
            stepfields.downField("validation").focus shouldBe None
            stepfields.downField("validationNotes").focus.nonEmpty shouldBe true
          }
          val source = designInput.downField("readOnlySource")
          source.get[String]("checkout").toOption shouldBe Some(repository.toString)
          source.get[Vector[String]]("paths").toOption shouldBe Some(Vector("src/shared.scala"))
          val launch = Json.obj("task_name" -> Json.fromString("fixture-worker"), "model" -> Json.fromString(model),
            "reasoning_effort" -> Json.fromString(effort), "message" -> Json.fromString(ack.designInput))
          val preparation = Json.obj("ack" -> ackJson,
            "current" -> io.circe.parser.parse(claimed.controlSummary.get.toJsonStringC.toOption.get).toOption.get,
            "launch" -> launch, "evidence_directory" -> Json.fromString(directory.toString))
          // Wrong effort cannot consume the claim. The valid preparation then
          // consumes it exclusively, and a repeat cannot expose a second launch.
          adapter("phase_design_prepare", preparation.mapObject(_.add("launch",
            launch.mapObject(_.add("reasoning_effort", Json.fromString("low"))))), success = false)
          val prepared = adapter("phase_design_prepare", preparation).get
          adapter("phase_design_prepare", preparation, success = false)
          val started = adapter("phase_design_launched", Json.obj("state" -> prepared.hcursor.downField("state").focus.get,
            "arguments" -> launch, "result" -> Json.obj("agent_id" -> Json.fromString("fixture-worker")))).get
          val terminal = Json.obj("status" -> Json.fromString(
            if (Set("caller-unknown", "caller-legacy-unknown")(mode)) "unknown" else "completed"),
            "executorIdentity" -> Json.fromString("fixture-worker"), "resultBytes" -> Json.fromString(_proposal(mode, round).noSpaces))
          val observed = Json.obj("executorIdentity" -> Json.fromString("fixture-worker"),
            "model" -> Json.fromString(if (mode == "caller-wrong-model") "gpt-6.1-sol" else model),
            "effort" -> Json.fromString(if (mode == "caller-wrong-effort") "low" else effort),
            "entitlement" -> Json.fromString(if (mode == "caller-wrong-entitlement") "api" else "codex-subscription"),
            "source" -> Json.fromString("fixture-caller-tool-observation")).mapObject { fields =>
              mode match {
                case "caller-model-unavailable" => fields.remove("model")
                case "caller-entitlement-unavailable" => fields.remove("entitlement")
                case "caller-unattributed" => fields.remove("model").remove("effort").remove("entitlement")
                case _ => fields
              }
            }
          val captureArgs = Json.obj("state" -> started, "terminal" -> terminal, "observed" -> observed,
            "evidence_directory" -> Json.fromString(directory.toString))
          if (mode == "caller") {
            val otherExecutor = terminal.mapObject(_.add("executorIdentity", Json.fromString("other-worker")))
            adapter("phase_design_capture", captureArgs.mapObject(_.add("terminal", otherExecutor)), success = false)
            _same_instance(current(), claimRecord)
          }
          val pointer = adapter("phase_design_capture", captureArgs).get
          adapter("phase_design_capture", captureArgs, success = false)
          def report(value: Json) = V.GoalPhaseStrategicObservationInput(session, ack.strategyReference, ack.sourceRevision,
            ack.claimRevision, ack.attemptIdentity, value.noSpaces)
          if (mode == "caller") {
            invoke("rejected-report", report(pointer).copy(pendingRevision = ack.pendingRevision))
            _same_instance(current(), claimRecord)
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
          val reportPointer = if (mode == "caller-wrong-bytes") {
            val artifact = Path.of(java.net.URI.create(pointer.hcursor.get[String]("resource").toOption.get))
            val document = io.circe.parser.parse(Files.readString(artifact)).toOption.get
            val changed = document.mapObject(_.add("state", document.hcursor.downField("state").focus.get.mapObject { state =>
              state.add("observation", state("observation").get.mapObject { observation =>
                observation.add("rawObservation", observation("rawObservation").get.mapObject { raw =>
                  val bytes = raw("designBytes").get.asString.get
                  raw.add("designBytes", Json.fromString(bytes + "\n"))
                })
              })
            }))
            Files.writeString(artifact, changed.noSpaces)
            pointer.mapObject(_.add("sha256", Json.fromString(sha256(changed.noSpaces))))
          } else pointer
          val retained = read_value[V.GoalPhaseAdvanceResult](invoke("reportGoalPhaseStrategicObservation", report(reportPointer)))
          retained.work shouldBe None
          val outcome = retained.controlSummary.get.getString("disposition").get
          if (completed(mode)) {
            if (mode == "caller-legacy-check-text" && round == "phase") {
              Given("the legacy uncertain result with admitted matching completion and appended check text")
              outcome shouldBe "uncertain"
              val before = current()
              val artifact = Path.of(java.net.URI.create(reportPointer.hcursor.get[String]("resource").toOption.get))
              val originalbytes = Files.readAllBytes(artifact).toVector
              When("ordinary Advance reassesses the retained result")
              val recovered = advance()
              Then("it adopts the existing result, without a fresh claim or a change to earlier history or evidence")
              recovered.sessionId shouldBe session
              recovered.work shouldBe None
              recovered.controlSummary.get.getString("disposition") shouldBe Some("adopted")
              current().history.drop(before.history.size).map(_.causation.value) shouldBe Vector(resultCause)
              current().history.take(before.history.size) shouldBe before.history
              Files.readAllBytes(artifact).toVector shouldBe originalbytes
            } else outcome shouldBe "adopted"
            if (mode == "caller-unattributed") {
              retained.controlSummary.get.getString("observedModel") shouldBe Some("unknown")
              retained.controlSummary.get.getString("observedEffort") shouldBe Some("unknown")
              retained.controlSummary.get.getString("observedEntitlement") shouldBe Some("unknown")
            }
            val adopted = current()
            invoke("rejected-report", report(reportPointer))
            _same_instance(current(), adopted)
            if (round == "step") {
              val issued = withClue(mode + " " + round + ": ") { advance() }
              issued.work.map(_.kind) shouldBe Some("ImplementStep")
              val projected = io.circe.parser.parse(issued.issuedWorkContext.get.context.toJsonStringC.toOption.get)
                .toOption.get.hcursor
              val application = projected.downField("strategyContext").downField("application")
              application.get[String]("workKind").toOption shouldBe Some("ImplementStep")
              application.get[String]("step").toOption shouldBe Some("P1-08")
              application.get[Vector[String]]("mandatoryChecks").toOption shouldBe Some(_nativePlan.steps.head.checks)
              val instructions = application.get[Vector[Json]]("instructions").toOption.get
              instructions.exists(_.hcursor.get[String]("text").toOption.exists(_.contains("Distinctive Step guidance"))) shouldBe true
              instructions.exists(_.hcursor.get[String]("text").toOption.exists(_.contains("Do not add a provider-suggested command"))) shouldBe false
              val issuedrecord = current()
              advance()
              _same_instance(current(), issuedrecord)
            }
          } else if (mode == "caller-invalid-design") {
            outcome shouldBe "design-invalid"
            retained.controlSummary.get.getString("reason").get should startWith ("steps[P1-08].ownedPaths")
            val rejected = current()
            val replacement = advance()
            replacement.sessionId shouldBe session
            replacement.controlSummary.get.getString("disposition") shouldBe Some("caller-ready")
            replacement.controlSummary.get.getString("attemptIdentity") should not be retained.controlSummary.get.getString("attemptIdentity")
            current().history.take(rejected.history.size) shouldBe rejected.history
            val ready = current()
            advance().work shouldBe None
            _same_instance(current(), ready)
          } else {
            outcome shouldBe (if (Set("caller-wrong-model", "caller-wrong-entitlement", "caller-wrong-effort")(mode))
              "attribution-mismatch" else "uncertain")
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
