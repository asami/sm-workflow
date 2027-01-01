/**
 * @since   Oct. 26, 2026
 *  version Oct. 27, 2026
 *  version Nov. 30, 2026
 * @version Dec. 23, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import cats.data.NonEmptyVector
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.cncf.action.{Action, ActionCall, CommandAction}
import org.goldenport.cncf.processexecution.{GitOperation, GitSelectionId}
import org.goldenport.protocol.operation.OperationRequest
import org.goldenport.protocol.spec as spec
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import org.simplemodeling.textus.smworkflow.preparation.NativeGoalTaskStartInput
import org.simplemodeling.textus.smworkflow.caller.NativeWorkflowCallerExecution
import StandaloneFixExecution as S
import StandaloneFixExecution.given

/** Typed host configuration only; these descriptors are specification data,
  * not observations of a provider or execution authority.
  */
private[admission] object BoundedWorkExecutionAdmissionFixture {
  val profile = WorkflowConcreteExecutionProfile("bounded-spec-profile", "spec-provider", "spec-model", Map.empty)
  val origin = GoalPhaseNativeExecution.Origin(WorkflowExecutorDescriptor("bounded-spec-origin", profile), WorkflowExecutionPreference())
  val classes = Vector("CodingProgrammingStandard", "DesignStandard", "ReviewStandard")
  def mappingC(supportedClasses: Vector[String] = classes): Consequence[WorkflowExecutionProfileMapping] =
    WorkflowExecutionProfileMapping.createC("bounded-spec-mapping", "1", Vector(profile),
      supportedClasses.map(name => WorkflowExecutionProfileMapping.ClassBinding(name, profile.identity)))
  private val _profile = Json.obj("identity" -> Json.fromString(profile.identity), "provider" -> Json.fromString(profile.provider),
    "model" -> Json.fromString(profile.model), "controls" -> Json.obj())
  val parameters: Map[String, String] = Map(
    WorkflowExecutionProfileParameters.declaration.name -> Json.obj(
      "schemaVersion" -> Json.fromString(WorkflowExecutionProfileParameters.schemaVersion),
      "identity" -> Json.fromString("bounded-spec-mapping"), "revision" -> Json.fromString("1"),
      "profiles" -> Json.arr(_profile), "classes" -> Json.fromValues(classes.map(name => Json.obj(
        "reasoningClass" -> Json.fromString(name), "profile" -> Json.fromString(profile.identity))))).noSpaces,
    GoalPhaseNativeExecution.declaration.name -> Json.obj("schemaVersion" -> Json.fromString(GoalPhaseNativeExecution.schemaVersion),
      "current" -> Json.obj("contextIdentity" -> Json.fromString(origin.current.contextIdentity), "profile" -> _profile),
      "preference" -> Json.obj("forceInline" -> Json.False, "isolateContext" -> Json.False)).noSpaces)
  val logicalParameters: Map[String, String] = Map(
    GoalPhaseNativeExecution.logicalOrigin.name -> "bounded-spec-caller",
    GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision)
  val logicalContext = GoalPhaseOperatingProfiles.Context(logicalOrigin = Some("bounded-spec-caller"),
    dispatchPolicy = Some(GoalPhaseDispatchPolicy.defaultPolicy))
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class BoundedWorkExecutionAdmissionSpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  import BoundedWorkExecutionAdmissionFixture.*
  override protected def standard_runtime: Boolean = true
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    NativeCommonDelegateTaskFixture.processPlan(root, focused = false)
  private def _take[A](result: Consequence[A]): A = result match {
    case Consequence.Success(value) => value
    case other => fail("Bounded execution specification admission failed: " + other)
  }
  private def _input(kind: String, task: Boolean): S.Input = S.Input("sm-workflow", "bounded-request", "Adopted bounded objective",
    Vector("src"), Vector("focused"), Vector("behavior"), Vector(ContextReference("adopted", "1")), false,
    kind = kind, scalaLint = "off", task = if (task) Some(S.Task("direct-instruction", Vector.empty)) else None)
  private def _host(profiles: Option[WorkflowExecutionProfileMapping], origin: Option[GoalPhaseNativeExecution.Origin]) =
    BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
      "sm-workflow", "unused-before-preflight", "main", Vector("src"), Vector.empty, profiles, origin, None, None, None)

  private def _assert_same_instance(actual: WorkflowInstancePersistence.InstanceRecord,
    expected: WorkflowInstancePersistence.InstanceRecord): Unit = {
    actual.definition.workflowIdentity shouldBe expected.definition.workflowIdentity
    actual.definition.workflowRevision shouldBe expected.definition.workflowRevision
    actual.definition.sourceCorrelation shouldBe expected.definition.sourceCorrelation
    actual.definition.producerAbiIdentity shouldBe expected.definition.producerAbiIdentity
    actual.definition.workflowAbiIdentity shouldBe expected.definition.workflowAbiIdentity
    actual.definition.bootstrapAbiIdentity shouldBe expected.definition.bootstrapAbiIdentity
    actual.definition.producerRevision shouldBe expected.definition.producerRevision
    actual.copy(definition = expected.definition) shouldBe expected
  }

  private def _assert_bounded_selections(core: ActionCall.Core): Unit = {
    val operation = new spec.OperationDefinition {
      val specification = spec.OperationDefinition.Specification(name = "selectionProbe",
        request = spec.RequestDefinition.empty, response = spec.ResponseDefinition.void)
      def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
        val request = incoming
        def createCall(call: ActionCall.Core): ActionCall = fail("Selection data probe must never execute")
      })
    }
    val service = spec.ServiceDefinition("SelectionProbe", spec.OperationDefinitionGroup(NonEmptyVector.one(operation)))
    val paths = Vector("docs/phase.md")
    Vector("goal-task", "delegate-task").foreach { identity =>
      val bound = _take(if (identity == "goal-task") RuntimeGitSelections.boundedC(service, paths, "request", "Objective")
        else RuntimeGitSelections.boundedC(service, paths, "request", "Objective", identity))
      val action = _take(bound.operations.operations.head.createOperationRequest(Request.of(component = org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name, service = "SelectionProbe",
        operation = "selectionProbe"))).asInstanceOf[Action]
      val selection = _take(GitSelectionId.parseC(identity))
      val selected = RuntimeGitSelections.selected(core.copy(action = action), GitOperation.CommitSelected(selection)).get
      selected.identity shouldBe selection
      selected.paths.map(_.value) shouldBe paths
      selected.message shouldBe Some("request: Objective")
      val other = _take(GitSelectionId.parseC(if (identity == "goal-task") "delegate-task" else "goal-task"))
      RuntimeGitSelections.selected(core.copy(action = action), GitOperation.CommitSelected(other)) shouldBe None
    }
    RuntimeGitSelections.boundedC(service, paths, "request", "Objective", " bad selection ").isSuccess shouldBe false
  }

  "Fresh bounded work execution admission" should {
    "allow the Claude slot only after a bound, conclusive provider decline" in {
      val identity = "session:attempt"
      def evidence(disposition: String, active: Json, request: String = identity) = Some(Json.obj(
        "ai.task.contract" -> Json.fromString("textus-ai.generic-dispatch.v1"),
        "ai.task.id" -> Json.fromString(identity),
        "ai.task.disposition" -> Json.fromString("api-declined"),
        "ai.task.route_attempts" -> Json.fromString(Json.obj(
          "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
          "request_id" -> Json.fromString(request),
          "work_identity" -> Json.fromString(identity + ":continuation"),
          "active_attempt_id" -> active,
          "attempts" -> Json.arr(Json.obj("disposition" -> Json.fromString(disposition)))
        ).noSpaces)))
      BoundedWorkIncludedAi.claudeAfterDecline(evidence("declined", Json.Null), identity) shouldBe true
      BoundedWorkIncludedAi.claudeAfterDecline(evidence("uncertain", Json.Null), identity) shouldBe false
      BoundedWorkIncludedAi.claudeAfterDecline(evidence("declined", Json.fromString("active")), identity) shouldBe false
      BoundedWorkIncludedAi.claudeAfterDecline(evidence("declined", Json.Null, "other"), identity) shouldBe false
      BoundedWorkIncludedAi.claudeAfterDecline(None, identity) shouldBe false
    }
    "bind Claude completion to the admitted process and complete captured result" in {
      import org.goldenport.cncf.processexecution.*
      val text = """{"type":"result","subtype":"success","is_error":false,"structured_output":{"outcome":"accept","summary":"qualified","findings":[],"conditions":[],"unresolvedQuestions":[]}}"""
      val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      val output = ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      val empty = ProcessExecutionCapture(Vector.empty, 0L, false)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), output, empty, Vector.empty, 42L, "claude-code")
      val observed = BoundedWorkIncludedAi.claudeObservation("claude-code", ClaudeCode.Execution.Observed(process))
      observed.map(_.status) shouldBe Some("completed")
      observed.flatMap(_.program) shouldBe Some("claude-code")
      observed.flatMap(_.result).flatMap(_.hcursor.get[String]("outcome").toOption) shouldBe Some("accept")
      BoundedWorkIncludedAi.claudeObservation("other", ClaudeCode.Execution.Observed(process)) shouldBe None
      val incomplete = process.copy(stdout = output.copy(byteCount = output.byteCount + 1))
      BoundedWorkIncludedAi.claudeObservation("claude-code", ClaudeCode.Execution.Observed(incomplete)).map(_.status) shouldBe Some("uncertain")
    }
    "resolve only the closed standard check IDs with their actual typed ordinal bindings" in {
      Given("standard check IDs without request-supplied classes or command arguments")
      val ids = Vector("compile", "test-only", "test", "fix-check")
      When("normal deferred composition resolves those IDs")
      val checks = _take(StandardWorkflowRuntime.standardChecksC(ids))
      Then("focused execution keeps TestOnly and each declared host ordinal")
      checks.map(_.identity) shouldBe ids
      checks.map(_.ordinal) shouldBe Vector(1, 2, 3, 4)
      checks.map(_.kind) shouldBe Vector(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Kind.TestOnly,
        WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Kind.FixCheck)
      StandardWorkflowRuntime.standardChecksC(Vector("arbitrary-suite")).isSuccess shouldBe false
    }

    "retain the original Task request while suppressing only its selected FixCheck" in {
      Given("a Task that requests mandatory lint and a focused test at its original host ordinal")
      val ids = Vector("compile", "fix-check", "test-only")
      val input = _input("code", true).copy(checks = ids, scalaLint = "required")
      val available = _take(StandardWorkflowRuntime.standardChecksC(ids))
      val remaining = available.filterNot(_.kind == WorkflowSbtValidation.Kind.FixCheck)
      When("the Task admits either the ordinary installed selection or the host's captured suppression")
      val ordinary = _take(S.startC(input, "participant", available))
      val suppressed = _take(S.startC(input, "participant", remaining, Some(Vector("fix-check"))))
      Then("the retained request and other typed bindings are unchanged, while acceptance uses the effective lint policy")
      suppressed.input shouldBe input
      suppressed.selected.map(c => c.identity -> c.ordinal) shouldBe Vector("compile" -> 1, "test-only" -> 3)
      suppressed.effectiveScalaLint shouldBe "off"
      suppressed.asJson.as[S.State] shouldBe Right(suppressed)
      ordinary.effectiveScalaLint shouldBe "required"
      ordinary.asJson.hcursor.downField("fixCheckSuppressedChecks").succeeded shouldBe false
      ordinary.asJson.as[S.State] shouldBe Right(ordinary)
      S.startC(input, "participant", remaining).isSuccess shouldBe false
    }

    "keep the broad DelegateTask Full check when mandatory lint was suppressed" in {
      Given("a destination with required implicit lint, focused tests and broad behavioral coverage")
      val contract = DelegateTask.Contract("requester", "destination", "requester", "org.example.Component",
        "destination", "broad", Vector("dispatch", "implement", "validate", "commit", "return", "adopt", "review"),
        Vector.empty, Vector(ContextReference("adopted", "1")), None, Vector.empty, "Continue with the delivered sources")
      val input = _input("code", true).copy(checks = Vector("compile", "test-only"), scalaLint = "required",
        delegation = Some(contract))
      val available = _take(StandardWorkflowRuntime.standardChecksC(Vector("compile", "test-only", "fix-check", "test")))
      When("the host selects checks with and without the workflow-wide FixCheck setting")
      val ordinary = _take(DelegateTask.selectChecksC(input, available))
      val effective = S.effectiveValidationInput(input, Some(Vector.empty))
      val suppressed = _take(DelegateTask.selectChecksC(effective, available.filterNot(_.kind == WorkflowSbtValidation.Kind.FixCheck)))
      val state = _take(S.startC(input, "destination", suppressed, Some(Vector.empty)))
      Then("both choices retain Compile and the focused and full tests, including the original Full ordinal")
      ordinary.map(_.identity) shouldBe Vector("compile", "test-only", "fix-check", "test")
      state.selected.map(c => c.identity -> c.ordinal) shouldBe Vector("compile" -> 1, "test-only" -> 2, "test" -> 4)
      state.input shouldBe input
      state.effectiveScalaLint shouldBe "off"
    }

    "refuse to treat a suppressed standalone lint-only qualification as a passing check" in {
      Given("a validation-only request that selected no other checks")
      val input = _input("validation", false).copy(checks = Vector("fix-check"), scalaLint = "required")
      When("the global setting suppresses the sole selected check")
      val result = S.startC(input, "participant", Vector.empty, Some(Vector("fix-check")))
      Then("the fresh request refuses before any validation or success record")
      result.isSuccess shouldBe false
    }

    "admit logical Task and standalone FIX without invented models while retaining validation-only behavior" in {
      Given("the real logical context and standard policy, with no concrete execution pair")
      val logical = _host(None, None).copy(operatingContext = Some(logicalContext))
      Vector("code", "documentation").foreach { kind =>
        When("a new Task destination preflights all prospective implementation repair and review intent")
        GoalTaskNativeRun._preflight_execution_c(_input(kind, true), logical).isSuccess shouldBe true
        Then("missing origin or policy and contradictory concrete context still refuse")
        Vector(logicalContext.copy(logicalOrigin = None), logicalContext.copy(dispatchPolicy = None),
          logicalContext.copy(logicalOrigin = Some(" ")), logicalContext.copy(logicalOrigin = null)).foreach { context =>
          GoalTaskNativeRun._preflight_execution_c(_input(kind, true), logical.copy(operatingContext = Some(context))).isSuccess shouldBe false
        }
        StandaloneFixNativeRun._preflight_execution_c(_input(kind, false), logical).isSuccess shouldBe true
        val unbound = logical.copy(operatingContext = Some(logicalContext.copy(logicalOrigin = None)))
        StandaloneFixNativeRun._preflight_execution_c(_input(kind, false), unbound).isSuccess shouldBe false
      }
      val concrete = _take(mappingC())
      GoalTaskNativeRun._preflight_execution_c(_input("code", true), _host(Some(concrete), Some(origin))
        .copy(operatingContext = Some(logicalContext.copy(executionProfiles = Some(concrete), executionOrigin = Some(origin))))).isSuccess shouldBe false
      val validation = _input("validation", false)
      StandaloneFixNativeRun._preflight_execution_c(validation, logical).isSuccess shouldBe true
      GoalPhaseNativeExecution.validatePairC(Some(concrete), None).isSuccess shouldBe false
    }

    "resolve a fresh Review from its current class after implementation, while a new Start still needs all stage classes" in {
      Given("a retained Task at Review and a current host mapping only its review class")
      import GoalPhaseWorkClassification.*
      val runtime = GoalTaskNativeRun
      val implementation = Classification(Kind.CODING, Complexity.SIMPLE, Domain.PROGRAMMING, Footprint.SMALL)
      val review = Classification(Kind.REVIEW, Complexity.STANDARD, Domain.ENGINEERING, Footprint.LARGE)
      val input = _input("code", true).copy(workClassification = Some(Assignment(implementation, implementation, review)))
      val state = _take(S.startC(input, "participant", Vector(GoalPhaseNativeValidation.Check("focused", 1)))).copy(stage = "Review")
      val work = S.Work("instance", "7", "Review", state)
      val fixture = NativePreparationFixture.work("GoalTaskWorkflow", work, runtime.inputCodec.typeIdentity,
        "GoalTaskWorkResult", runtime.completionOperation)
      val template = fixture.current.asInstanceOf[WorkflowContinuation.WorkOrder[S.Work]]
      val requirement = _take(runtime.executionRequirementC(input, "Review"))
      val pending = fixture.copy(current = template.copy(requirement = requirement))
      val host = _host(Some(_take(mappingC(Vector("ReviewCritical")))), Some(origin))
      When("new Start and the existing Task's fresh Review are evaluated against that same host")
      val start = runtime._preflight_execution_c(input, host)
      val payload = BoundedWorkRuntime.Payload(state, Path.of(".").toAbsolutePath.normalize().toString,
        "main", "0123456789abcdef0123456789abcdef01234567")
      val bound = _take(runtime._bind_fresh_task_c(pending, host, payload)).current.asInstanceOf[WorkflowContinuation.WorkOrder[S.Work]]
      Then("Start refuses the incomplete stage mapping and Review captures only its current independent assignment")
      start.isSuccess shouldBe false
      bound.request.input.get.value.operatingProfile.flatMap(_.reasoningClass) shouldBe Some("ReviewCritical")
      bound.requirement.copy(disposition = None) shouldBe requirement
      bound.requirement.disposition.map(_.independence) shouldBe Some(ExecutionIndependence.Required)
    }

    "retain code documentation and independent review captures in the owning bounded Work codec and preserve historical omission" in {
      Given("fresh bounded semantic intent and a shared logical operating context")
      Vector("code", "documentation").foreach { kind =>
        Vector("Implement", "Repair", "Review", "DeliveryAcceptance").foreach { stage =>
          val input = _input(kind, true)
          val requirement = _take(GoalTaskNativeRun.executionRequirementC(input, stage))
          val classification = _take(GoalTaskNativeRun._classification_c(input, stage))
          When("the owning fresh capture and existing Work codec retain the assignment together")
          val (resolved, capture) = _take(GoalPhaseOperatingProfiles.captureFreshC(logicalContext, stage,
            Some(classification), requirement, None, stage == "Review"))
          val state = _take(S.startC(input, "participant", Vector(GoalPhaseNativeValidation.Check("focused", 1)))).copy(stage = stage)
          val legacy = S.Work("bounded-codec", "2", stage, state)
          val current = legacy.copy(operatingProfile = Some(capture))
          val codec = GoalTaskNativeRun.inputCodec
          Then("capture and original semantic class survive, with delegated independent Review and no provider facts")
          codec.decode(codec.encode(current)) shouldBe Right(current)
          capture.reasoningClass shouldBe requirement.reasoningClass.map(_.value)
          capture.dispatch.get.candidates shouldBe Vector("ordinary", "difficult", "hardest")
          capture.configured shouldBe None
          capture.selected shouldBe None
          resolved.disposition.get.placement shouldBe ExecutionPlacement.Delegated
          resolved.disposition.get.independence shouldBe (if (stage == "Review") ExecutionIndependence.Required else ExecutionIndependence.Optional)
          val old = codec.encode(legacy)
          old.hcursor.downField("payload").downField("operatingProfile").focus shouldBe None
          old.hcursor.downField("payload").downField("state").downField("input").downField("workClassification").focus shouldBe None
          codec.decode(old) shouldBe Right(legacy)
          codec.encode(codec.decode(old).toOption.get) shouldBe old
          Vector(Json.Null, Json.obj(), Json.fromString("not-a-capture"),
            current.copy(operatingProfile = Some(capture.copy(reasoningClass = Some(" invalid")))).asJson.hcursor.get[Json]("operatingProfile").toOption.get)
            .foreach { malformed =>
              codec.decode(old.mapObject(_.add("payload", legacy.asJson.mapObject(_.add("operatingProfile", malformed))))).isLeft shouldBe true
            }
        }
      }
    }

    "admit complete public Task assignments and reject stage crossings before semantic issuance" in {
      Given("a direct code Task with explicitly distinct implementation, repair and independent review classifications")
      val implementation = V.WorkflowSemanticWorkClassification("CODING", "SIMPLE", "ENGINEERING", "SMALL", None, None)
      val repair = implementation.copy(complexity = "COMPLEX", nature = Some("hardest"))
      val review = implementation.copy(kind = "REVIEW", complexity = "STANDARD")
      val assignment = V.WorkflowTaskWorkClassification(implementation, repair, review)
      val public = V.GoalTaskInput("sm-workflow", "typed-task-intent", "Admit only complete stage intent",
        NonEmptyVector.of("src"), NonEmptyVector.of("focused"), NonEmptyVector.of("behavior"),
        NonEmptyVector.of(V.WorkflowArtifactReference("spec-adopted-direction", "1")), true,
        "code", "off", 10, "direct-instruction", Vector.empty, Some(assignment), None, None)
      val legacy = _take(V.GoalTaskInput.createC(public.toRecord().removeKeys(Set("workClassification"))))
      val invalid = Vector(
        assignment.copy(implementation = review),
        assignment.copy(repair = implementation.copy(kind = "DESIGN")),
        assignment.copy(review = implementation),
        assignment.copy(repair = repair.copy(domain = "unregistered")),
        assignment.copy(review = review.copy(nature = Some("mechanical"))),
        assignment.copy(implementation = implementation.copy(nature = Some("deterministic"))))
      When("the same typed parser used by preparation and Start receives exact, absent, incomplete and crossed stage intent")
      val admitted = _take(S.goalTaskInputC(public))
      val absent = _take(S.goalTaskInputC(legacy))
      val refused = invalid.map(value => S.goalTaskInputC(public.copy(workClassification = Some(value))))
      val incomplete = V.WorkflowTaskWorkClassification.createC(assignment.toRecord().removeKeys(Set("repair")))
      Then("only admitted Task stages select explicit intent, and read-only delivery and absent work keep their previous meaning")
      _take(GoalTaskNativeRun.executionRequirementC(admitted, "Implement")).reasoningClass.map(_.value) shouldBe Some("CodingEngineeringRoutine")
      _take(GoalTaskNativeRun.executionRequirementC(admitted, "Repair")).reasoningClass.map(_.value) shouldBe Some("CodingEngineeringDeep")
      _take(GoalTaskNativeRun.executionRequirementC(admitted, "Review")).reviewRequired shouldBe true
      _take(DelegateTaskNativeRun.executionRequirementC(admitted, "DeliveryAcceptance")) shouldBe
        _take(DelegateTaskNativeRun.executionRequirementC(absent, "DeliveryAcceptance"))
      val reevaluation = _take(DelegateTaskNativeRun.executionRequirementC(admitted, "DeliveryAcceptance",
        deliveryReevaluation = true))
      reevaluation.reviewRequired shouldBe true
      reevaluation.reasoningClass shouldBe _take(DelegateTaskNativeRun.executionRequirementC(admitted, "Review")).reasoningClass
      reevaluation.capabilities shouldBe _take(DelegateTaskNativeRun.executionRequirementC(admitted, "DeliveryAcceptance")).capabilities
      absent.workClassification shouldBe None
      absent.asJson.hcursor.downField("workClassification").focus shouldBe None
      admitted.asJson.as[S.Input] shouldBe Right(admitted)
      refused.foreach(_.isSuccess shouldBe false)
      incomplete.isSuccess shouldBe false
      S.inputC(admitted.copy(task = None)).isSuccess shouldBe false
      S.goalTaskInputC(public.copy(kind = "validation")).isSuccess shouldBe false
    }

    "start a managed logical GoalTask and recollect its immutable pending work after host settings change" in {
      Given("an actual managed SQLite host and a passively prepared documentation Task with explicit stage intent")
      val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/bounded-logical").toAbsolutePath), "episode-").toRealPath()
      val design = V.WorkflowSemanticWorkClassification("DESIGN", "COMPLEX", "ENGINEERING", "MEDIUM", None, None)
      val review = V.WorkflowSemanticWorkClassification("REVIEW", "STANDARD", "ENGINEERING", "SMALL", None, None)
      val classification = V.WorkflowTaskWorkClassification(design, design.copy(complexity = "STANDARD"), review)
      val input = V.GoalTaskInput("sm-workflow", "logical-task", "Retain the adopted documentation meaning",
        NonEmptyVector.of("docs/phase.md"), NonEmptyVector.of("test"), NonEmptyVector.of("behavior"),
        NonEmptyVector.of(V.WorkflowArtifactReference("explicit-documentation-direction", "1")), false,
        "documentation", "off", 10, "direct-instruction", Vector.empty, Some(classification), None, None)
      val prepared = _take(NativeGoalTaskStartInput.prepareC(Map("input" -> "selected.json", "selection-id" -> "logical-selection",
        "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> "logical-start",
        "selection-collection" -> "entity:smworkflow.cli.goal_selection"), _ => input.toRecord().toJsonStringC))
      var pending = Option.empty[V.GoalTaskView]
      _with_runtime_(root, "LogicalTask", hostParameters = logicalParameters) { (owner, component, actor, prepare) =>
        io.circe.parser.parse(Files.readString(root.resolve(".textus/config.json"))).toOption.get.hcursor
          .get[String](ThreeWorkflowRuntimeParameters.definition.name).toOption shouldBe None
        prepare(call => call.setupC(_setup_commands_(root, "LogicalTask").size).flatMap { _ =>
          _assert_bounded_selections(call.core)
          val row = prepared.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
          call.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
        })
        def _invoke_(operation: String, properties: List[Property]) = read_value[V.GoalTaskView](_take(owner.executeOperationResponseInContext(
          Request.of(component = component.name, service = "GoalTaskService", operation = operation, properties = properties), actor)))
        When("normal Start and Advance issue the initial Implement assignment")
        val start = _invoke_("startGoalTask", List(Property("input", input, None), Property("selectionId", "logical-selection", None),
          Property("participant", "participant", None), Property("idempotencyKey", "logical-start", None)))
        val issued = _invoke_("advanceGoalTask", List(Property("sessionId", start.sessionId, None)))
        pending = Some(issued)
        Then("the actual public Request retains its capture and native requirement")
        issued.kind shouldBe "Request"
        val work = io.circe.parser.parse(_take(issued.work.get.toJsonStringC)).toOption.get
        val contextjson = io.circe.parser.parse(_take(issued.issuedWorkContext.get.context.toJsonStringC)).toOption.get
        val publicclue = "SPECIFICATION-OWNED logical GoalTask capture: actualPublicWorkJSON=" + work.noSpaces +
          "; issuedContextJSON=" + contextjson.noSpaces
        val normalizedjson = GoalPhaseNativeMetadata.normalizePublicJson(work).fold(
          reason => fail(publicclue + "; normalizationFailure=" + reason), identity)
        val decodeclue = publicclue + "; normalizedJSON=" + normalizedjson.noSpaces
        val normalized = normalizedjson.as[S.Work].fold(
          failure => fail(decodeclue + "; decodingFailure=" + failure.message), identity)
        val captureclue = decodeclue + "; existingCapture=" + normalized.operatingProfile
        normalized.kind shouldBe "Implement"
        withClue(captureclue) { normalized.operatingProfile should not be empty }
        val capture = normalized.operatingProfile.get
        withClue(captureclue + "; actualCapture=" + capture) { capture.dispatch should not be empty }
        normalized.state.input.workClassification shouldBe _take(GoalPhaseWorkClassification.taskInputC(Some(classification)))
        capture.reasoningClass shouldBe Some("DesignDeep")
        capture.dispatch.get.candidates shouldBe Vector("difficult", "hardest")
        val publiccapture = GoalPhaseNativeMetadata.normalizePublicJson(contextjson).toOption.get.hcursor
          .get[GoalPhaseOperatingProfiles.Capture]("operatingProfile").toOption.get
        publiccapture shouldBe normalized.operatingProfile.get
        issued.issuedWorkContext.get.executionRequirement.getRecord("disposition").get.getString("originContextIdentity") shouldBe Some("bounded-spec-caller")
        val dispatchDecision = capture.dispatchDecision.getOrElse(fail(captureclue + "; missing typed dispatch decision"))
        capture.dispatchDecision shouldBe WorkflowAiDispatch.standardDecision(capture.dispatch.get)
        dispatchDecision.transport shouldBe "codex"
        dispatchDecision.role shouldBe "difficult"
        profile.provider should not be dispatchDecision.transport
        When("the caller is given this actual public Request and a deliberately mismatched concrete mapping")
        val refused = NativeWorkflowCallerExecution.prepareC(issued.issuedWorkContext.get, _take(mappingC(classes :+ "DesignDeep")),
          origin.current.copy(contextIdentity = "bounded-spec-caller"))
        Then("the retained runtime decision rejects the mismatched caller session")
        refused.isSuccess shouldBe false
        refused.toString should include("Caller execution session differs from the retained runtime dispatch decision")
      }
      val changed = logicalParameters ++ Map(GoalPhaseNativeExecution.logicalOrigin.name -> "later-caller",
        GoalPhaseDispatchPolicy.declaration.name -> Json.obj("revision" -> GoalPhaseDispatchPolicy.revision.asJson, "edges" -> Json.obj()).noSpaces)
      _with_runtime_(root, "LogicalTask", hostParameters = changed) { (owner, component, actor, _) =>
        val issued = pending.get
        val checkout = root.resolve("repository").toRealPath()
        val log = checkout.resolve("target/sm-workflow/logs").resolve(GoalPhaseRepairExecutionLog.FILENAME)
        def _events_(): Vector[Json] = Files.readString(log).linesIterator
          .map(line => io.circe.parser.parse(line).fold(error => fail(error.message), identity))
          .filter(_.hcursor.get[String]("session").contains(issued.sessionId)).toVector
        When("the same managed Session is reopened under changed fresh-work settings")
        val recollected = read_value[V.GoalTaskView](_take(owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = "GoalTaskService", operation = "advanceGoalTask", properties = List(Property("sessionId", issued.sessionId, None))), actor)))
        Then("both pending Work and actual issued context remain exactly the stored assignment")
        recollected.work shouldBe issued.work
        recollected.issuedWorkContext shouldBe issued.issuedWorkContext
        val retainedWorkJson = io.circe.parser.parse(_take(issued.work.get.toJsonStringC)).toOption.get
        val retainedWork = GoalPhaseNativeMetadata.normalizePublicJson(retainedWorkJson).flatMap(_.as[S.Work].left.map(_.message))
          .fold(reason => fail("Cannot recover retained work decision: " + reason), identity)
        val decision = retainedWork.operatingProfile.flatMap(_.dispatchDecision)
          .getOrElse(fail("Missing retained dispatch decision in " + retainedWorkJson.noSpaces))
        decision.role shouldBe "difficult"
        val before = _events_()
        val codex = before.filter(_.hcursor.get[String]("tool").contains("codex"))
        codex.map(_.hcursor.get[String]("event").toOption) shouldBe Vector(Some("candidate"), Some("selected"))
        val selection = codex.last.hcursor
        selection.get[String]("checkout").toOption shouldBe Some(checkout.toString)
        selection.get[String]("workflow").toOption shouldBe Some("goal-task")
        selection.get[String]("continuation").toOption shouldBe Some(issued.issuedWorkContext.get.continuationId)
        val reference = V.WorkflowArtifactReference("logical-task-result", "1")
        val result = V.GoalTaskWorkResult("completed", "Specification-owned adopted documentation result", Vector.empty,
          NonEmptyVector.of(V.GoalTaskCondition("behavior", true, "Adopted condition retained")), Vector.empty, None, None)
        def _submit_(profile: String, context: V.WorkflowIssuedWorkContext = issued.issuedWorkContext.get) = owner.executeOperationResponseInContext(
          Request.of(component = component.name, service = "GoalTaskService", operation = "submitGoalTaskWorkResult", properties = List(
            Property("sessionId", issued.sessionId, None), Property("issuedWorkContext", context, None), Property("result", result, None),
            Property("resultReference", reference, None), Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(reference),
              Some("spec-logical-implementer"), None, Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", "spec-logical-implementer", profile))), None))), actor)
        When("actual Submit checks a crossed context and an execution outside the captured chain")
        val crossed = _submit_("difficult", issued.issuedWorkContext.get.copy(expectedRevision = "999"))
        val outside = _submit_("ordinary")
        val nonselected = _submit_("hardest")
        Then("the crossed revision, outside-chain and nonselected within-chain executions refuse")
        crossed.isSuccess shouldBe false
        outside.isSuccess shouldBe false
        withClue("Nonselected role result: " + nonselected) { nonselected.isSuccess shouldBe false }
        _events_() shouldBe before
        When("the retained candidate submits with its original captured route")
        val accepted = _submit_(decision.role)
        Then("the native submission admits one result for the original Codex selection despite changed live settings")
        read_value[V.GoalTaskView](_take(accepted)).kind shouldBe "Submitted"
        val after = _events_()
        after.take(before.size) shouldBe before
        val added = after.drop(before.size)
        added.size shouldBe 1
        val admission = added.head.hcursor
        Vector("checkout", "workflow", "session", "opportunityId", "continuation", "tool").foreach { field =>
          admission.get[String](field) shouldBe selection.get[String](field)
        }
        admission.get[String]("event").toOption shouldBe Some("result-admitted")
        admission.get[String]("disposition").toOption shouldBe Some(result.outcome)
        admission.get[String]("evidence").toOption shouldBe Some(reference.identity)
        _submit_(decision.role).isSuccess shouldBe false
        _events_() shouldBe after
      }
    }
    "apply the packaged defaults to the first unissued work after a logical override is removed" in {
      Vector(GoalPhaseNativeExecution.logicalOrigin.name, GoalPhaseDispatchPolicy.declaration.name).foreach { removed =>
        Given("a real logical Start whose first semantic WorkOrder has not been issued")
        val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/bounded-fresh-preflight").toAbsolutePath), "episode-").toRealPath()
        val input = V.GoalTaskInput("sm-workflow", "fresh-preflight-task", "Retain the adopted documentation meaning",
          NonEmptyVector.of("docs/phase.md"), NonEmptyVector.of("test"), NonEmptyVector.of("behavior"),
          NonEmptyVector.of(V.WorkflowArtifactReference("explicit-documentation-direction", "1")), false,
          "documentation", "off", 10, "direct-instruction", Vector.empty, None, None, None)
        val prepared = _take(NativeGoalTaskStartInput.prepareC(Map("input" -> "selected.json", "selection-id" -> "fresh-selection",
          "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> "fresh-start",
          "selection-collection" -> "entity:smworkflow.cli.goal_selection"), _ => input.toRecord().toJsonStringC))
        var started = Option.empty[V.GoalTaskView]
        var before = Option.empty[WorkflowInstancePersistence.InstanceRecord]
        _with_runtime_(root, "FreshTask", hostParameters = logicalParameters) { (owner, component, actor, prepare) =>
          prepare(call => call.setupC(_setup_commands_(root, "FreshTask").size).flatMap { _ =>
            val row = prepared.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
            call.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
          })
          started = Some(read_value[V.GoalTaskView](_take(owner.executeOperationResponseInContext(Request.of(
            component = component.name, service = "GoalTaskService", operation = "startGoalTask", properties = List(
              Property("input", input, None), Property("selectionId", "fresh-selection", None),
              Property("participant", "participant", None), Property("idempotencyKey", "fresh-start", None))), actor))))
          prepare(call => for {
            storage <- call.taskStorageC()
            instances <- storage.bindInstancesC()(using call.executionContext)
            current <- instances.loadC(WorkflowInstancePersistence.InstanceIdentity(started.get.sessionId))(using call.executionContext)
            _ = before = current
          } yield ())
          before.get.suspension shouldBe None
        }
        val configured = (logicalParameters - removed).updated("textus.ai.profile", "codex-cli")
        _with_runtime_(root, "FreshTask", hostParameters = configured) { (owner, component, actor, prepare) =>
          When("the first Advance uses its actual host after " + removed + " is removed")
          def _advance_() = read_value[V.GoalTaskView](_take(owner.executeOperationResponseInContext(Request.of(
            component = component.name, service = "GoalTaskService", operation = "advanceGoalTask",
            properties = List(Property("sessionId", started.get.sessionId, None))), actor)))
          val selected = _advance_()
          val repeated = _advance_()
          Then("only one WorkOrder is issued using the actual default for the absent property and retaining the other override")
          selected.kind shouldBe "Request"
          repeated.issuedWorkContext shouldBe selected.issuedWorkContext
          prepare(call => for {
            storage <- call.taskStorageC()
            instances <- storage.bindInstancesC()(using call.executionContext)
            current <- instances.loadC(WorkflowInstancePersistence.InstanceIdentity(started.get.sessionId))(using call.executionContext)
            issued <- storage.bindIssuedC(GoalTaskNativeRun.completionOperation, GoalTaskNativeRun.inputCodec)
            retained <- issued.loadC(ContinuationIdentity(selected.issuedWorkContext.get.continuationId))(using call.executionContext)
          } yield {
            current.get.history.take(before.get.history.size) shouldBe before.get.history
            current.get.history.drop(before.get.history.size).count(_.causation.value == "standalone-issued:Implement") shouldBe 1
            val order = retained.get.current.asInstanceOf[WorkflowContinuation.WorkOrder[S.Work]]
            val expected = configured.get(GoalPhaseNativeExecution.logicalOrigin.name)
              .orElse(GoalPhaseNativeExecution.defaultOrigin(actor, sys.env.get("CODEX_THREAD_ID")))
            order.requirement.disposition.map(_.originContextIdentity) shouldBe expected
            val dispatch = order.request.input.flatMap(_.value.operatingProfile).flatMap(_.dispatch).get
            dispatch.revision shouldBe GoalPhaseDispatchPolicy.defaultPolicy.revision
          })
        }
      }
    }

    "project retained concrete Task capture through the actual public context and keep the original caller selection check" in {
      Given("a managed Task with a valid specification-owned concrete mapping and its matching genuine fixture origin")
      val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/bounded-concrete-context").toAbsolutePath), "episode-").toRealPath()
      val input = V.GoalTaskInput("sm-workflow", "concrete-context-task", "Retain the adopted documentation meaning",
        NonEmptyVector.of("docs/phase.md"), NonEmptyVector.of("test"), NonEmptyVector.of("behavior"),
        NonEmptyVector.of(V.WorkflowArtifactReference("explicit-documentation-direction", "1")), false,
        "documentation", "off", 10, "direct-instruction", Vector.empty, None, None, None)
      val prepared = _take(NativeGoalTaskStartInput.prepareC(Map("input" -> "selected.json", "selection-id" -> "concrete-selection",
        "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> "concrete-start",
        "selection-collection" -> "entity:smworkflow.cli.goal_selection"), _ => input.toRecord().toJsonStringC))
      _with_runtime_(root, "ConcreteTask", hostParameters = parameters) { (owner, component, actor, prepare) =>
        prepare(call => call.setupC(_setup_commands_(root, "ConcreteTask").size).flatMap { _ =>
          val row = prepared.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
          call.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
        })
        def _invoke_(operation: String, properties: List[Property]) = read_value[V.GoalTaskView](_take(owner.executeOperationResponseInContext(
          Request.of(component = component.name, service = "GoalTaskService", operation = operation, properties = properties), actor)))
        When("normal Start and Advance return the actual concrete Request and the existing caller prepares it")
        val started = _invoke_("startGoalTask", List(Property("input", input, None), Property("selectionId", "concrete-selection", None),
          Property("participant", "participant", None), Property("idempotencyKey", "concrete-start", None)))
        val issued = _invoke_("advanceGoalTask", List(Property("sessionId", started.sessionId, None)))
        val normalized = GoalPhaseNativeMetadata.normalizePublicJson(io.circe.parser.parse(_take(issued.work.get.toJsonStringC)).toOption.get)
          .toOption.get.as[S.Work].toOption.get
        val publiccapture = GoalPhaseNativeMetadata.normalizePublicJson(io.circe.parser.parse(_take(issued.issuedWorkContext.get.context.toJsonStringC)).toOption.get)
          .toOption.get.hcursor.get[GoalPhaseOperatingProfiles.Capture]("operatingProfile").toOption.get
        val caller = _take(NativeWorkflowCallerExecution.prepareC(issued.issuedWorkContext.get, _take(mappingC()), origin.current))
        Then("the exact retained concrete capture reaches the original selection check without an invented model")
        publiccapture shouldBe normalized.operatingProfile.get
        caller.session.primary shouldBe profile
        caller.session.mappingIdentity shouldBe publiccapture.mappingIdentity.get
        val crossedcapture = publiccapture.copy(selected = publiccapture.selected.map(_.copy(model = "contradictory-spec-model")))
        val crossedcontext = issued.issuedWorkContext.get.copy(context = issued.issuedWorkContext.get.context.removeKeys(Set("operatingProfile")) ++
          Record.data("operatingProfile" -> GoalPhaseNativeMetadata.record(crossedcapture.asJson)))
        When("the public concrete selection contradicts the retained configured mapping")
        val refused = NativeWorkflowCallerExecution.prepareC(crossedcontext, _take(mappingC()), origin.current)
        Then("the existing retained-selection check refuses the contradiction")
        refused.isSuccess shouldBe false
        refused.toString should include("caller execution session differs from the retained profile capture")
      }
    }

    "derive code, documentation and independent review intent while retaining each entry's exact logical capability" in {
      Given("the Task and standalone Required SPI and adopted code or documentation kind")
      Vector(false, true).foreach { task =>
        val runtime = if (task) GoalTaskNativeRun else StandaloneFixNativeRun
        val wire = if (task) "goal-task" else "standalone-fix"
        Vector("code", "documentation").foreach { kind =>
          Vector("Repair", "Review").concat(if (task) Vector("Implement") else Vector.empty).foreach { stage =>
            When("the native owner derives a fresh " + stage + " requirement")
            val requirement = _take(runtime.executionRequirementC(_input(kind, task), stage))
            Then("semantic classification preserves the Required SPI and review boundary")
            val operation = if (stage == "Review") "review" else if (stage == "Implement") "implementation" else "repair"
            requirement.capabilities shouldBe Vector(CapabilityRequirement(wire + "-" + operation + "-capability"))
            requirement.reasoningClass shouldBe Some(ReasoningClassReference(
              if (stage == "Review") "ReviewStandard" else if (kind == "code") "CodingProgrammingStandard" else "DesignStandard"))
            requirement.reasoning shouldBe ReasoningLevel.Standard
            requirement.risk shouldBe RiskLevel("SOURCE_IMPLEMENTATION")
            requirement.reviewRequired shouldBe (stage == "Review")
            requirement.disposition shouldBe None
          }
        }
      }
    }

    "require the adopted implementation or repair class and possible review class before a new Start" in {
      Given("a complete typed origin and mappings with different supported semantic classes")
      Vector(false, true).foreach { task =>
        val runtime = if (task) GoalTaskNativeRun else StandaloneFixNativeRun
        Vector("code", "documentation").foreach { kind =>
          val input = _input(kind, task)
          val requiredclass = if (kind == "code") "CodingProgrammingStandard" else "DesignStandard"
          val exact = _take(mappingC(Vector(requiredclass, "ReviewStandard")))
          When("new Start preflights only the classes needed by its adopted kind")
          runtime.preflightExecutionC(input, Some(exact), Some(origin)).isSuccess shouldBe true
          Then("neither a missing implementation class nor missing possible scoped review is usable")
          Vector(Vector(requiredclass), Vector("ReviewStandard")).foreach { supported =>
            runtime.preflightExecutionC(input, Some(_take(mappingC(supported))), Some(origin)).isSuccess shouldBe false
          }
        }
      }
    }

    "reject absent, partial, invalid-origin, incompatible placement and inadequate host configuration before native creation or managed effects" in {
      Given("new Task, standalone test-fix and review-origin requests with no execution core or effect ports")
      val complete = _take(mappingC())
      val bad: Vector[(Option[WorkflowExecutionProfileMapping], Option[GoalPhaseNativeExecution.Origin])] = Vector((None, None), (Some(complete), None), (None, Some(origin)),
        (Some(complete), Some(origin.copy(current = null))), (Some(complete), Some(origin.copy(preference = null))),
        (Some(complete), Some(origin.copy(current = origin.current.copy(profile = null)))),
        (Some(complete), Some(origin.copy(current = origin.current.copy(contextIdentity = "")))),
        (Some(complete), Some(origin.copy(preference = WorkflowExecutionPreference(forceInline = true)))),
        (Some(complete), Some(origin.copy(preference = WorkflowExecutionPreference(forceInline = true, isolateContext = true)))),
        (Some(_take(mappingC(Vector("ReviewStandard")))), Some(origin)),
        (Some(_take(mappingC(Vector("CodingProgrammingStandard", "DesignStandard")))), Some(origin)))
      val revieworigin = StandaloneReviewFix.Origin(ContextReference("original-review", "1"), "Adopted original review context",
        Vector(StandaloneReviewFix.Finding("finding-1", "Repair adopted finding", Vector("src/Behavior.scala"), Vector.empty)))
      val inputs = Vector(_input("code", true), _input("documentation", true), _input("code", false),
        _input("documentation", false).copy(reviewOrigin = Some(revieworigin)))
      inputs.foreach { input =>
        val runtime = if (input.task.nonEmpty) GoalTaskNativeRun else StandaloneFixNativeRun
        _take(S.inputC(input))
        bad.foreach { (profiles, from) =>
          When("Start is asked to create new work with unusable execution configuration")
          // Null ports are deliberate sentinels: touching selection, core, Git,
          // persistence or process execution before rejection would fail this spec.
          val result = runtime.startC(input, "participant", "start-key", "selected", null,
            _host(profiles, from), null, null)
          Then("configuration rejection returns before any native or managed effect boundary is reached")
          result.isSuccess shouldBe false
        }
      }
    }
  }
}
