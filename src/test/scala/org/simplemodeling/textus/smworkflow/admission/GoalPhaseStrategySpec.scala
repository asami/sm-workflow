package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiRunner, AiRunnerSocketSet, AiGenerateRequest, AiGenerateResponse, AiRecordRequest, AiRecordResponse, AiChatRequest, AiChatResponse}
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRecord}
import org.goldenport.cncf.workflow.WorkflowExecutionProfileParameters
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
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
  * @version Dec. 23, 2026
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
      val changed = _design.steps.headOption.getOrElse(fail("Expected the first item in the Phase strategy fixture")).copy(ownedPaths = Vector("src/other.scala"))
      validateC(_binding, _design.copy(steps = changed +: _design.steps.drop(1))).isSuccess shouldBe false
      val unchecked = _design.steps.lastOption.getOrElse(fail("Expected the final item in the Phase strategy fixture")).copy(validation = Vector("compile"))
      validateC(_binding, _design.copy(steps = _design.steps.dropRight(1) :+ unchecked)).isSuccess shouldBe false
    }

    "reject missing dependencies, cycles and unordered writers before provider dispatch" in {
      val missing = _plan.copy(steps = _plan.steps.updated(1, _plan.steps.lastOption.getOrElse(fail("Expected the final item in the Phase strategy fixture")).copy(dependencies = Vector("missing"))))
      validateBindingC(_binding.copy(plan = missing)).isSuccess shouldBe false
      val cycle = _plan.copy(steps = _plan.steps.updated(0, _plan.steps.headOption.getOrElse(fail("Expected the first item in the Phase strategy fixture")).copy(dependencies = Vector("two"))))
      validateBindingC(_binding.copy(plan = cycle)).isSuccess shouldBe false
      val conflict = _plan.copy(steps = _plan.steps.updated(1, _plan.steps.lastOption.getOrElse(fail("Expected the final item in the Phase strategy fixture")).copy(dependencies = Vector.empty)))
      validateBindingC(_binding.copy(plan = conflict)).isSuccess shouldBe false
    }

    "validate dense dependency coverage at the supported 64 Step limit" in {
      val steps = (0 until 64).map(index => O.Step("step-" + index, "Ordered shared writer",
        Vector("src/shared.scala"), (0 until index).map("step-" + _).toVector, Vector("compile"))).toVector
      validateBindingC(_binding.copy(plan = _plan.copy(steps = steps))).isSuccess shouldBe true
      val conflict = steps.updated(63, steps.lastOption.getOrElse(fail("Expected the final item in the Phase strategy fixture")).copy(dependencies = Vector.empty))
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
    steps = _plan.steps.map(step => step.copy(identity = if ("one".equals(step.identity)) "P1-08" else step.identity,
      dependencies = step.dependencies.map(_ => "P1-08"), checks = Vector("test"),
      workClassification = Some(_native_classification))),
    phaseChecks = Vector("test"))
  override protected def goal_selected_paths(goal: ThreeWorkflowRuntimeParameters.Goal): Vector[Vector[String]] =
    _nativePlan.steps.map(_.ownedPaths)

  private def _nativeDesign: Design = _design.copy(steps = _design.steps.zip(_nativePlan.steps).map { (design, step) =>
    design.copy(identity = step.identity, dependencies = step.dependencies, validation = step.checks)
  }, closureChecks = _nativePlan.phaseChecks)
  private def _nativeStepDesign: GoalPhaseStepStrategy.Design = GoalPhaseStepStrategy.Design(
    _nativePlan.steps.headOption.getOrElse(fail("Expected the first item in the Phase strategy fixture")).ownedPaths, Vector("Preserve the boundary"), Vector("Distinctive Step guidance"),
    Vector("Implement the declared output"), Vector("Use accepted predecessor receipts"),
    _nativePlan.steps.headOption.getOrElse(fail("Expected the first item in the Phase strategy fixture")).checks, Vector("Check boundary interactions"), "Repair within the same owned paths")

  private def _proposal(mode: String, round: String): Json = {
    if (round == "step")
      _nativeStepDesign.copy(testNotes = Some(Vector("Observe the relevant assertion")))
        .asJson.mapObject(_.remove("testTargets"))
    else mode match {
      case "caller-legacy-check-text" => _nativeDesign.copy(
        steps = _nativeDesign.steps.map(step => step.copy(validation = step.validation :+ "Explain the observed behavior")),
        closureChecks = _nativeDesign.closureChecks :+ "Do not add a provider-suggested command").asJson
      case "caller-invalid-design" => _nativeDesign.copy(
        steps = _nativeDesign.steps.updated(0, _nativeDesign.steps.headOption.getOrElse(fail("Expected the first item in the Phase strategy fixture")).copy(ownedPaths = Vector("src/other.scala")))).asJson
      case _ => _nativeDesign.copy(
        steps = _nativeDesign.steps.map(_.copy(validationNotes = Some(Vector("Describe the expected fixture behavior")))),
        closureNotes = Some(Vector("Inspect integration with both Steps"))).asJson.mapObject { fields =>
        val steps = fields("steps").getOrElse(fail("Expected a populated Phase strategy fixture value")).asArray.getOrElse(fail("Expected a populated Phase strategy fixture value")).map(_.mapObject(_.remove("validation")))
        fields.remove("closureChecks").add("steps", Json.fromValues(steps))
      }
    }
  }

  private def _nativeEpisode(mode: String)(task: (String, () => V.GoalPhaseAdvanceResult,
      () => InstanceRecord, (String, Any) => org.goldenport.protocol.operation.OperationResponse,
      Path) => Unit): Unit = {
    val first = _nativePlan.steps.headOption.getOrElse(fail("Expected the first item in the Phase strategy fixture"))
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
      candidatePaths = {
          val paths: Vector[String] = selectedPlan.steps.flatMap(_.ownedPaths)
          paths.distinct
        },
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
    val resource = Map("textus.resource.url.file.roots" -> root.resolve("repository").toString)
    val parameters = resource ++
      (mode match {
        case "no-caller" => Map.empty[String, String]
        case "caller-profile" => Map("textus.ai.profile" -> "mini-full")
        case "caller-logical" | "caller-unclassified" | "caller-family-override" | "caller-family-invalid" =>
          Map(GoalPhaseNativeExecution.logicalOrigin.name -> "fixture-caller")
        case _ => Map(GoalPhaseNativeExecution.declaration.name -> origin.noSpaces,
          WorkflowExecutionProfileParameters.declaration.name -> profiles.noSpaces)
      }) ++ Option.when(mode == "caller-difficult")(WorkflowCodexLaunch.defaultEffort.name -> "xhigh") ++
      (mode match {
        case "caller-family-override" => Map("textus.ai.model-families.astra" -> "gpt-6.4-astra",
          "textus.ai.model-families.terra" -> "gpt-6.2-terra")
        case "caller-family-invalid" => Map("textus.ai.model-families.astra" -> "gpt-6-astra")
        case _ => Map.empty[String, String]
      })
    def _operation_(owner: Subsystem, component: Component, actor: ExecutionContext)
        (name: String, properties: List[Property]): OperationResponse = take(owner.executeOperationResponseInContext(
      Request.of(component = component.name, service = "GoalPhaseService", operation = name, properties = properties), actor))
    def _start_(prepare: (Setup => Consequence[Unit]) => Unit,
        operation: (String, List[Property]) => OperationResponse): String = {
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(_nativeInput, "phase-strategy-selection", "phase-strategy-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(_nativeInput),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField -> take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
            selection.participantIdentity, selectedPlan)))))
      } yield ())
      read_value[V.GoalPhaseStartResult](operation("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_nativeInput))).sessionId
    }
    def _current_(prepare: (Setup => Consequence[Unit]) => Unit, session: String): InstanceRecord = {
      var found = Option.empty[InstanceRecord]
      prepare(call => call.goalCurrentC(InstanceIdentity(session)).map(value => { found = Some(value); () }))
      found.getOrElse(fail("Expected the current Phase strategy instance"))
    }
    def _advance_(operation: (String, List[Property]) => OperationResponse, session: String): V.GoalPhaseAdvanceResult =
      read_value[V.GoalPhaseAdvanceResult](operation("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)))

    def _run_(refusal: Option[(String, InstanceRecord)]): Unit = {
      _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) => {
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
      val socket = if (mode == "caller-profile")
        component.port.get[WorkflowAiDispatch.ProviderRoutingSocket].getOrElse(fail("Expected the profile routing socket"))
      else component.port.entries.collectFirst {
        case value: AiRunnerSocketSet if "ai-runner".equals(value.spiContract.name) => value
      }.getOrElse(fail("Expected the AI runner socket"))
      val runner = new AiRunner {
        def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("Fixture forbids generate")
        def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("Fixture forbids chat")
        def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")).hcursor
          if (!wire.get[String]("contextAccess").toOption.contains("caller-local")) {
            externalCalls.incrementAndGet()
            return Consequence.operationInvalid("Design must not request an external route")
          }
          selections.incrementAndGet()
          wire.get[String]("routingPolicy").toOption shouldBe None
          val supplier = request.properties.find(property => "textus-ai.generic-dispatch.encoder".equals(property.name)).getOrElse(fail("Expected a populated Phase strategy fixture value")).value
            .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
          supplier.get().isSuccess shouldBe false
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1",
            "ai.task.id" -> wire.get[String]("id").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")),
            "ai.task.disposition" -> "caller-execution",
            "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")),
            "ai.task.caller_model" -> wire.get[String]("callerModel").fold(error => fail(error.message), identity),
            "ai.task.caller_effort" -> wire.get[String]("callerEffort").fold(error => fail(error.message), identity))))
        }
      }
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata(socket.spiContract.name, "fixture-caller-designer", ComponentInstanceId.default(
          ComponentId("org.example.PhaseStrategyFixture")),
          capabilities = Set("textus-ai.generic-dispatch.v1", if (mode == "caller-profile")
            WorkflowAiDispatch.phaseRoutingCapability else "textus-ai.phase-25.4-routing.v1"),
          isDefault = true))))
      val operation = _operation_(owner, component, actor)
      val session = refusal.fold(_start_(prepare, operation))(_._1)
      task(session, () => _advance_(operation, session), () => _current_(prepare, session),
        (name, input) => {
          if (name == "rejected-report" || name == "rejected-claim") {
            val method = if (name == "rejected-claim") "claimGoalPhaseStrategicAttempt" else "reportGoalPhaseStrategicObservation"
            val result = owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = "GoalPhaseService", operation = method,
              properties = List(Property("input", input, None))), actor)
            result.isSuccess shouldBe false
            OperationResponse.Scalar("Expected admission rejection")
          } else operation(name, List(Property("input", input, None)))
        }, root.resolve("repository"))
      refusal.foreach { case (_, prior) =>
        Then("the original refusal remains in history and one fresh Phase and Step selection are attributable")
        _current_(prepare, session).history.take(prior.history.size) shouldBe prior.history
      }
      externalCalls.get() shouldBe 0
      val expected = mode match {
        case "no-caller" | "caller-family-invalid" => 0
        case "caller" | "caller-difficult" | "caller-unclassified" | "caller-logical" | "caller-profile" |
            "caller-family-override" | "caller-model-unavailable" | "caller-entitlement-unavailable" |
            "caller-unattributed" | "caller-legacy-check-text" | "caller-invalid-design" | "caller-structural-correction" |
            "caller-entitlement-correction" | "caller-step-entitlement-conflict" | "caller-step-entitlement-incomplete" => 2
        case _ => 1
      }
      selections.get() shouldBe expected
    }}}
    try {
      var refusal = Option.empty[(String, InstanceRecord)]
      if (mode == "caller-profile") {
        Given("an existing Session that retained a no-caller refusal without a selected runtime profile")
        _with_runtime_(root, "Goal", Some(host), resource) { (owner, component, actor, prepare) =>
          val operation = _operation_(owner, component, actor)
          val session = _start_(prepare, operation)
          val unavailable = _advance_(operation, session)
          unavailable.controlSummary.flatMap(_.getString("disposition")) shouldBe Some("unavailable")
          unavailable.message should include ("No authorized Codex design caller context.")
          refusal = Some(session -> _current_(prepare, session))
        }
        When("ordinary Advance reopens that Session under mini-full with no explicit origin")
      }
      _run_(refusal)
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
        first.controlSummary.flatMap(_.getString("callerIdentity")).filter(_.nonEmpty) shouldBe None
        first.message should include ("No authorized Codex design caller context.")
        val retained = current()
        retained.history.map(_.causation.value).takeRight(2) shouldBe Vector(intentCause, resultCause)
        advance().work shouldBe None
        _same_instance(current(), retained)
      }
    }
    "refuse an unversioned family override before caller selection" in {
      Given("an explicit caller and an unversioned Astra model override")
      _nativeEpisode("caller-family-invalid") { (_, advance, current, _, _) =>
        val prior = current()
        When("ordinary Advance needs a Phase strategy")
        val failure = intercept[AssertionError](advance())
        Then("the configuration error identifies the invalid property and no strategy intent is appended")
        failure.getMessage should include ("textus.ai.model-families.astra requires a versioned Codex astra model")
        val retained = current()
        retained.history.drop(prior.history.size).exists(entry => isCause(entry.causation.value)) shouldBe false
        intercept[AssertionError](advance()).getMessage should include ("textus.ai.model-families.astra")
        _same_instance(current(), retained)
      }
    }
    "admit versioned strategy claims and correct proven design results through normal receipt wiring" in {
      val completed = Set("caller", "caller-difficult", "caller-unclassified", "caller-logical",
        "caller-profile", "caller-family-override", "caller-model-unavailable", "caller-entitlement-unavailable",
        "caller-unattributed", "caller-legacy-check-text", "caller-structural-correction", "caller-entitlement-correction")
      val blockedStepCorrections = Set("caller-step-entitlement-conflict", "caller-step-entitlement-incomplete")
      val rejectedResults = Vector("caller-nosource", "caller-unknown", "caller-wrong-model",
        "caller-wrong-entitlement", "caller-wrong-effort", "caller-wrong-bytes", "caller-legacy-unknown",
        "caller-invalid-design") ++ blockedStepCorrections.toVector.sorted
      (completed.toVector.sorted ++ rejectedResults).foreach { mode =>
        _nativeEpisode(mode) { (session, advance, current, invoke, repository) =>
          val rounds = if (completed(mode) || blockedStepCorrections(mode)) Vector("phase", "step") else Vector("phase")
          rounds.foreach { round =>
          val stopped = advance()
          stopped.work shouldBe None
          val status = stopped.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value"))
          def text(name: String): String = status.getString(name).getOrElse(fail("Expected a populated Phase strategy fixture value"))
          text("disposition") shouldBe "caller-ready"
          val pending = current()
          pending.suspension shouldBe None
          val caller = text("callerIdentity")
          if (mode == "caller-profile") {
            caller should fullyMatch regex "(?:sm-workflow:principal:[0-9a-f]{64}|[0-9a-fA-F-]{36})"
            advance().controlSummary.flatMap(_.getString("attemptIdentity")) shouldBe Some(text("attemptIdentity"))
            _same_instance(current(), pending)
          } else caller shouldBe "fixture-caller"
          val input = V.GoalPhaseStrategicClaimInput(session, text("strategyReference"), text("sourceRevision"),
            text("pendingRevision"), text("attemptIdentity"), caller)
          if (mode == "caller-profile") {
            invoke("rejected-claim", input.copy(callerIdentity = "crossed-caller"))
            _same_instance(current(), pending)
          }
          val ack = read_value[V.GoalPhaseStrategicClaimResult](invoke("claimGoalPhaseStrategicAttempt", input))
          ack.schemaVersion shouldBe "sm-workflow.phase-design-claim-ack.v1"
          val claimRecord = current()
          claimRecord.suspension shouldBe None
          ack.claimRevision shouldBe claimRecord.revision.value.toString
          ack.callerIdentity shouldBe caller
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
              Some(io.circe.parser.parse(output).toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")))
            } else { exit should not be 0; None }
          }
          val ackJson = Json.obj("schemaVersion" -> Json.fromString(ack.schemaVersion), "status" -> Json.fromString(ack.status),
            "sessionId" -> Json.fromString(ack.sessionId), "strategyReference" -> Json.fromString(ack.strategyReference),
            "attemptIdentity" -> Json.fromString(ack.attemptIdentity), "sourceRevision" -> Json.fromString(ack.sourceRevision),
            "pendingRevision" -> Json.fromString(ack.pendingRevision), "claimRevision" -> Json.fromString(ack.claimRevision),
            "callerIdentity" -> Json.fromString(ack.callerIdentity), "participantIdentity" -> Json.fromString(ack.participantIdentity),
            "designInput" -> Json.fromString(ack.designInput))
          val designInput = io.circe.parser.parse(ack.designInput).toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")).hcursor
          val astra = round == "phase" || Set("caller-difficult", "caller-unclassified")(mode)
          val model = if (mode == "caller-family-override") {
            if (astra) "gpt-6.4-astra" else "gpt-6.2-terra"
          } else if (astra) "gpt-6.3-astra" else "gpt-6.1-terra"
          val effort = if (mode == "caller-difficult") "xhigh" else "medium"
          text("requestedDesigner") shouldBe model
          designInput.get[String]("model").toOption shouldBe Some(model)
          designInput.get[String]("reasoningEffort").toOption shouldBe Some(effort)
          designInput.get[String]("purpose").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")) should include ("Read only the listed paths")
          val resultfields = designInput.downField("result_schema").downField("properties")
          if (round == "step") {
            designInput.get[String]("purpose").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")) should include ("exact strings from binding.step.ownedPaths")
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
            "current" -> io.circe.parser.parse(claimed.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).toJsonStringC.toOption.getOrElse(fail("Expected a populated Phase strategy fixture value"))).toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")),
            "launch" -> launch, "evidence_directory" -> Json.fromString(directory.toString))
          // Wrong effort cannot consume the claim. The valid preparation then
          // consumes it exclusively, and a repeat cannot expose a second launch.
          adapter("phase_design_prepare", preparation.mapObject(_.add("launch",
            launch.mapObject(_.add("reasoning_effort", Json.fromString("low"))))), success = false)
          When("the caller prepares the claimed design on disk")
          val prepared = adapter("phase_design_prepare", preparation).getOrElse(fail("Expected a populated Phase strategy fixture value"))
          adapter("phase_design_prepare", preparation, success = false)
          Then("the tool receives a short exact reference and the original instructions remain complete")
          val shortlaunch = prepared.hcursor.get[Json]("launch").fold(error => fail(error.message), identity)
          val shortmessage = shortlaunch.hcursor.get[String]("message").fold(error => fail(error.message), identity)
          val claimdigest = prepared.hcursor.get[String]("claimDigest").fold(error => fail(error.message), identity)
          val handoff = directory.resolve(s"phase-design-handoff-$claimdigest.txt")
          shortmessage.getBytes(java.nio.charset.StandardCharsets.UTF_8).length should be < 1024
          shortmessage should include (handoff.getFileName.toString)
          shortlaunch.mapObject(_.remove("message")) shouldBe launch.mapObject(_.remove("message"))
          Files.readString(handoff) shouldBe ack.designInput
          val started = adapter("phase_design_launched", Json.obj("state" -> prepared.hcursor.downField("state").focus.getOrElse(fail("Expected a populated Phase strategy fixture value")),
            "arguments" -> shortlaunch, "result" -> Json.obj("agent_id" -> Json.fromString("fixture-worker"))))
            .getOrElse(fail("Expected the launched attempt"))
          started.hcursor.downField("actualLaunch").focus shouldBe Some(shortlaunch)
          val reportsCorrection = round == "phase" && Set("caller-structural-correction", "caller-unknown", "caller-wrong-model")(mode)
          val entitlementCorrection = round == "step" && (mode == "caller-entitlement-correction" || blockedStepCorrections(mode))
          val incomplete = entitlementCorrection && mode == "caller-step-entitlement-incomplete"
          val returnedDesign = if (reportsCorrection)
            _nativeDesign.copy(steps = _nativeDesign.steps.updated(0, _nativeDesign.steps.head.copy(ownedPaths = Vector.empty))).asJson
            else _proposal(mode, round)
          val terminal = Json.obj("status" -> Json.fromString(
            if (incomplete || Set("caller-unknown", "caller-legacy-unknown")(mode)) "unknown" else "completed"),
            "executorIdentity" -> Json.fromString("fixture-worker"), "resultBytes" -> Json.fromString(returnedDesign.noSpaces))
          val observed = Json.obj("executorIdentity" -> Json.fromString("fixture-worker"),
            "model" -> Json.fromString(if (mode == "caller-wrong-model") "gpt-6.1-sol" else model),
            "effort" -> Json.fromString(if (mode == "caller-wrong-effort") "low" else effort),
            "entitlement" -> Json.fromString(
              if (mode == "caller-wrong-entitlement" || entitlementCorrection && mode == "caller-step-entitlement-conflict") "api"
              else if (entitlementCorrection) "unknown"
              else "codex-subscription"),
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
          val pointer = adapter("phase_design_capture", captureArgs).getOrElse(fail("Expected a populated Phase strategy fixture value"))
          adapter("phase_design_capture", captureArgs, success = false)
          def report(value: Json) = V.GoalPhaseStrategicObservationInput(session, ack.strategyReference, ack.sourceRevision,
            ack.claimRevision, ack.attemptIdentity, value.noSpaces)
          if (mode == "caller") {
            invoke("rejected-report", report(pointer).copy(pendingRevision = ack.pendingRevision))
            _same_instance(current(), claimRecord)
            val artifact = Path.of(java.net.URI.create(pointer.hcursor.get[String]("resource").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value"))))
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
            val document = io.circe.parser.parse(originalBytes).toOption.getOrElse(fail("Expected a populated Phase strategy fixture value"))
            def rejectArtifact(changed: Json): Unit = {
              Files.writeString(artifact, changed.noSpaces)
              invoke("rejected-report", report(pointer.mapObject(_.add("sha256", Json.fromString(sha256(changed.noSpaces))))))
              _same_instance(current(), claimRecord)
              Files.writeString(artifact, originalBytes)
            }
            rejectArtifact(document.mapObject(_.add("state", document.hcursor.downField("state").focus.getOrElse(fail("Expected a populated Phase strategy fixture value")).mapObject(
              _.add("claimRevision", Json.fromString("0"))))))
            rejectArtifact(document.mapObject(_.add("claimIdentity", document.hcursor.downField("claimIdentity").focus.getOrElse(fail("Expected a populated Phase strategy fixture value")).mapObject(
              _.add("attemptIdentity", Json.fromString("crossed-attempt"))))))
          }
          val reportPointer = if (mode == "caller-wrong-bytes") {
            val artifact = Path.of(java.net.URI.create(pointer.hcursor.get[String]("resource").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value"))))
            val document = io.circe.parser.parse(Files.readString(artifact)).toOption.getOrElse(fail("Expected a populated Phase strategy fixture value"))
            val changed = document.mapObject(_.add("state", document.hcursor.downField("state").focus.getOrElse(fail("Expected a populated Phase strategy fixture value")).mapObject { state =>
              state.add("observation", state("observation").getOrElse(fail("Expected a populated Phase strategy fixture value")).mapObject { observation =>
                observation.add("rawObservation", observation("rawObservation").getOrElse(fail("Expected a populated Phase strategy fixture value")).mapObject { raw =>
                  val bytes = raw("designBytes").getOrElse(fail("Expected a populated Phase strategy fixture value")).asString.getOrElse(fail("Expected a populated Phase strategy fixture value"))
                  raw.add("designBytes", Json.fromString(bytes + "\n"))
                })
              })
            }))
            Files.writeString(artifact, changed.noSpaces)
            pointer.mapObject(_.add("sha256", Json.fromString(sha256(changed.noSpaces))))
          } else pointer
          val originalReport = report(reportPointer)
          val initial = read_value[V.GoalPhaseAdvanceResult](invoke("reportGoalPhaseStrategicObservation", originalReport))
          val (retained, admittedReport) = if (entitlementCorrection) {
            val held = current()
            initial.controlSummary.flatMap(_.getString("disposition")) shouldBe
              Some(if (incomplete) "uncertain" else "attribution-mismatch")
            advance().work shouldBe None
            _same_instance(current(), held)
            val originalArtifact = Path.of(java.net.URI.create(pointer.hcursor.get[String]("resource").toOption.get))
            val originalBytes = Files.readString(originalArtifact)
            val correctedObservation = observed.mapObject(_.remove("entitlement"))
            def capture(name: String, facts: Json, result: Json): V.GoalPhaseStrategicObservationInput = {
              val target = Files.createDirectory(directory.resolve(name))
              val args = captureArgs.mapObject(_.add("evidence_directory", target.toString.asJson)
                .add("observed", facts).add("terminal", result))
              report(adapter("phase_design_capture", args).get).copy(pendingRevision = held.revision.value.toString)
            }
            def refuse(value: V.GoalPhaseStrategicObservationInput): Unit = {
              invoke("rejected-report", value)
              _same_instance(current(), held)
            }
            val correction = capture("entitlement-correction", correctedObservation,
              terminal.mapObject(_.add("status", "completed".asJson)))
            if (blockedStepCorrections(mode)) {
              refuse(correction)
              Files.readString(originalArtifact) shouldBe originalBytes
              (initial, originalReport)
            } else {
              initial.controlSummary.flatMap(_.getString("reason")) shouldBe Some("phase-design-attribution-mismatch: entitlement")
              refuse(correction.copy(pendingRevision = ack.claimRevision))
              refuse(correction.copy(attemptIdentity = "crossed-attempt"))
              refuse(correction.copy(sourceRevision = "0"))
              refuse(capture("changed-bytes", correctedObservation,
                terminal.mapObject(_.add("resultBytes", (returnedDesign.noSpaces + "\n").asJson))))
              refuse(capture("changed-model", correctedObservation.mapObject(_.remove("model")), terminal))
              refuse(capture("changed-effort", correctedObservation.mapObject(_.remove("effort")), terminal))
              refuse(capture("claimed-entitlement",
                correctedObservation.mapObject(_.add("entitlement", "codex-subscription".asJson)), terminal))
              invoke("rejected-claim", input)
              _same_instance(current(), held)
              val corrected = read_value[V.GoalPhaseAdvanceResult](invoke("reportGoalPhaseStrategicObservation", correction))
              corrected.controlSummary.flatMap(_.getString("observedModel")) shouldBe Some(model)
              corrected.controlSummary.flatMap(_.getString("observedEffort")) shouldBe Some(effort)
              corrected.controlSummary.flatMap(_.getString("observedEntitlement")) shouldBe Some("unknown")
              val adopted = current()
              adopted.history.take(held.history.size) shouldBe held.history
              adopted.history.drop(held.history.size).map(_.causation.value) shouldBe Vector(resultCause)
              Files.readString(originalArtifact) shouldBe originalBytes
              (corrected, correction)
            }
          } else if (reportsCorrection) {
            Then("the original observation is retained without issuing new work")
            initial.work shouldBe None
            val disposition = mode match {
              case "caller-structural-correction" => "design-invalid"
              case "caller-wrong-model" => "attribution-mismatch"
              case _ => "uncertain"
            }
            initial.controlSummary.get.getString("disposition") shouldBe Some(disposition)
            val held = current()
            held.history.take(claimRecord.history.size) shouldBe claimRecord.history
            held.history.drop(claimRecord.history.size).map(_.causation.value) shouldBe Vector(resultCause)
            if (mode != "caller-structural-correction") advance().work shouldBe None
            invoke("rejected-claim", input)
            _same_instance(current(), held)

            Given("another terminal result from the same original worker, captured separately")
            val correctedTerminal = terminal.mapObject(_.add("status", "completed".asJson)
              .add("resultBytes", _nativeDesign.asJson.noSpaces.asJson))
            val correctedObservation = observed.mapObject(_.add("model", model.asJson))
            val correctedDirectory = Files.createDirectory(directory.resolve("corrected"))
            val correctedCapture = captureArgs.mapObject(fields => fields.add("evidence_directory", correctedDirectory.toString.asJson)
              .add("terminal", correctedTerminal)
              .add("observed", correctedObservation))
            val correctionPointer = adapter("phase_design_capture", correctedCapture).get
            val correction = report(correctionPointer).copy(pendingRevision = held.revision.value.toString)
            def rejectCorrection(input: V.GoalPhaseStrategicObservationInput): Unit = {
              invoke("rejected-report", input)
              _same_instance(current(), held)
            }

            if (mode == "caller-structural-correction") {
              rejectCorrection(report(correctionPointer))
              rejectCorrection(correction.copy(sourceRevision = "0"))
              rejectCorrection(correction.copy(attemptIdentity = "crossed-attempt"))
              rejectCorrection(originalReport.copy(pendingRevision = correction.pendingRevision))
              val originalArtifact = Path.of(java.net.URI.create(reportPointer.hcursor.get[String]("resource").toOption.get))
              val correctedArtifact = Path.of(java.net.URI.create(correctionPointer.hcursor.get[String]("resource").toOption.get))
              val initialBytes = Files.readString(originalArtifact)
              val correctedBytes = Files.readString(correctedArtifact)
              val crossedWorker = "crossed-worker".asJson
              val crossedState = started.mapObject(_.add("launchReturn", Json.obj("agent_id" -> crossedWorker))
                .add("executorIdentity", crossedWorker))
              val crossedDirectory = Files.createDirectory(directory.resolve("crossed-worker"))
              val crossedCapture = correctedCapture.mapObject(fields => fields.add("evidence_directory", crossedDirectory.toString.asJson)
                .add("state", crossedState)
                .add("terminal", correctedTerminal.mapObject(_.add("executorIdentity", crossedWorker)))
                .add("observed", correctedObservation.mapObject(_.add("executorIdentity", crossedWorker))))
              val crossedPointer = adapter("phase_design_capture", crossedCapture).get
              rejectCorrection(correction.copy(observation = crossedPointer.noSpaces))
              val document = io.circe.parser.parse(correctedBytes).toOption.get
              val crossedClaim = document.hcursor.downField("state").focus.get
                .mapObject(_.add("callerIdentity", "crossed-caller".asJson))
              val crossedBytes = document.mapObject(_.add("state", crossedClaim)).noSpaces
              val crossedArtifact = Files.writeString(correctedDirectory.resolve("crossed-claim.json"), crossedBytes)
              val crossedClaimPointer = correctionPointer.mapObject(_.add("resource", crossedArtifact.toUri.toString.asJson)
                .add("sha256", sha256(crossedBytes).asJson))
              rejectCorrection(correction.copy(observation = crossedClaimPointer.noSpaces))

              When("the caller reports the valid correction against the current refused revision")
              val corrected = read_value[V.GoalPhaseAdvanceResult](invoke("reportGoalPhaseStrategicObservation", correction))
              Then("adoption adds one result after the original refusal and both resources remain readable")
              val adopted = current()
              adopted.history.take(held.history.size) shouldBe held.history
              adopted.history.drop(held.history.size).map(_.causation.value) shouldBe Vector(resultCause)
              Files.readString(originalArtifact) shouldBe initialBytes
              Files.readString(correctedArtifact) shouldBe correctedBytes
              (corrected, correction)
            } else {
              When("the correction is reported after incomplete execution or mismatched model attribution")
              rejectCorrection(correction)
              (initial, originalReport)
            }
          } else (initial, originalReport)
          retained.work shouldBe None
          val outcome = retained.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("disposition").getOrElse(fail("Expected a populated Phase strategy fixture value"))
          if (completed(mode) || blockedStepCorrections(mode) && round == "phase") {
            if (mode == "caller-legacy-check-text" && round == "phase") {
              Given("the legacy uncertain result with admitted matching completion and appended check text")
              outcome shouldBe "uncertain"
              val before = current()
              val artifact = Path.of(java.net.URI.create(reportPointer.hcursor.get[String]("resource").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value"))))
              val originalbytes = Files.readAllBytes(artifact).toVector
              When("ordinary Advance reassesses the retained result")
              val recovered = advance()
              Then("it adopts the existing result, without a fresh claim or a change to earlier history or evidence")
              recovered.sessionId shouldBe session
              recovered.work shouldBe None
              recovered.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("disposition") shouldBe Some("adopted")
              current().history.drop(before.history.size).map(_.causation.value) shouldBe Vector(resultCause)
              current().history.take(before.history.size) shouldBe before.history
              Files.readAllBytes(artifact).toVector shouldBe originalbytes
            } else outcome shouldBe "adopted"
            if (mode == "caller-unattributed") {
              retained.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("observedModel") shouldBe Some("unknown")
              retained.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("observedEffort") shouldBe Some("unknown")
              retained.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("observedEntitlement") shouldBe Some("unknown")
            }
            val adopted = current()
            invoke("rejected-report", admittedReport)
            _same_instance(current(), adopted)
            if (round == "step") {
              val issued = withClue(mode + " " + round + ": ") { advance() }
              issued.work.map(_.kind) shouldBe Some("ImplementStep")
              val projected = io.circe.parser.parse(issued.issuedWorkContext.getOrElse(fail("Expected a populated Phase strategy fixture value")).context.toJsonStringC.toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")))
                .toOption.getOrElse(fail("Expected a populated Phase strategy fixture value")).hcursor
              val application = projected.downField("strategyContext").downField("application")
              application.get[String]("workKind").toOption shouldBe Some("ImplementStep")
              application.get[String]("step").toOption shouldBe Some("P1-08")
              application.get[Vector[String]]("mandatoryChecks").toOption shouldBe Some(_nativePlan.steps.headOption.getOrElse(fail("Expected the first item in the Phase strategy fixture")).checks)
              val instructions = application.get[Vector[Json]]("instructions").toOption.getOrElse(fail("Expected a populated Phase strategy fixture value"))
              instructions.exists(_.hcursor.get[String]("text").toOption.exists(_.contains("Distinctive Step guidance"))) shouldBe true
              instructions.exists(_.hcursor.get[String]("text").toOption.exists(_.contains("Do not add a provider-suggested command"))) shouldBe false
              val issuedrecord = current()
              advance().issuedWorkContext shouldBe issued.issuedWorkContext
              _same_instance(current(), issuedrecord)
            }
          } else if (mode == "caller-invalid-design") {
            outcome shouldBe "design-invalid"
            retained.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("reason").getOrElse(fail("Expected a populated Phase strategy fixture value")) should startWith ("steps[P1-08].ownedPaths")
            val rejected = current()
            val replacement = advance()
            replacement.sessionId shouldBe session
            replacement.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("disposition") shouldBe Some("caller-ready")
            replacement.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("attemptIdentity") should not be retained.controlSummary.getOrElse(fail("Expected a populated Phase strategy fixture value")).getString("attemptIdentity")
            current().history.take(rejected.history.size) shouldBe rejected.history
            val ready = current()
            advance().work shouldBe None
            _same_instance(current(), ready)
          } else {
            outcome shouldBe (if (Set("caller-wrong-model", "caller-wrong-entitlement", "caller-wrong-effort",
              "caller-step-entitlement-conflict")(mode))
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
