package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRecord}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{ContinuationResult, ExecutionEvidence, ExecutionObservation,
  TypedValue, WorkflowContinuation, WorkflowInteraction}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

/** Reopens the actual pending GoalPhase review and exercises the ordinary public owner path.
  * @since   Nov. 30, 2026
  *  version Nov. 30, 2026
  * @version Dec. 23, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseSuspendedReviewRouteSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  private val _source_path = "src/main/scala/SuspendedReviewExample.scala"
  private val _origin = "fixture-suspended-review-owner"
  private val _provider = ComponentId("org.example.SuspendedReviewFixture")
  private val _unknown_issue = "issue-999"

  private enum ProviderResult {
    case Accepted, Uncertain, UnknownIssue
  }

  private final case class Issued(
    session: InstanceIdentity,
    target: WorkflowRetainedWork.Reference,
    before: InstanceRecord
  )

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("sbtPrograms absent")).mapArray(_.map(_.mapObject(
        _.add("operation", Json.fromString("compile")))))))

  private def _parameters: Map[String, String] = {
    val collection = ThreeWorkflowNormalHostFixture.collection("common_evidence")
    val grant = Json.obj("componentId" -> Json.fromString(SmWorkflowComponent.componentId.name),
      "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection))
    val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields => fields.add("records",
      Json.fromValues(fields("records").flatMap(_.asArray).getOrElse(fail("record grants absent")) :+ grant)))
    val evidence = Json.obj("schemaVersion" -> Json.fromString(CommonEvidence.schemaVersion),
      "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection),
      "hostIdentity" -> Json.fromString("suspended-review-host"),
      "workspaceIdentity" -> Json.fromString("sm-workflow-repository"), "directory" -> Json.fromString("review-evidence"))
    Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision,
      GoalPhaseNativeExecution.logicalOrigin.name -> _origin,
      "textus.subsystem.storage.plan" -> storage.noSpaces,
      CommonEvidence.declaration.name -> evidence.noSpaces)
  }

  private def _install_runner(component: Component, runner: AiRunner): Unit = {
    val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
      val created = new AiRunnerSocketSet {}
      component.withPort(Component.Port.input(created).orElse(component.port))
      created
    }
    socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
      SpiMemberMetadata("ai-runner", _provider.name, ComponentInstanceId.default(_provider),
        capabilities = Set("textus-ai.bounded-included-task.v1", "textus-ai.generic-dispatch.v1"), isDefault = true))))
  }

  private def _call_c(owner: Subsystem, component: Component, actor: ExecutionContext, operation: String,
    properties: List[Property]): Consequence[OperationResponse] =
    owner.executeOperationResponseInContext(
      Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)

  private def _advance_c(owner: Subsystem, component: Component, actor: ExecutionContext, session: InstanceIdentity,
    release: Option[String] = None): Consequence[OperationResponse] =
    _call_c(owner, component, actor, "advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session.value) ++
      release.map(value => Property("releaseUnstartedReview", value, None)))

  private def _read_outcome_c(owner: Subsystem, component: Component, actor: ExecutionContext,
    reference: V.WorkflowRetainedWorkReference): Consequence[OperationResponse] =
    owner.executeOperationResponseInContext(Request.of(component = component.name,
      service = WorkflowRetainedWork.serviceName, operation = WorkflowRetainedWork.readOperation,
      properties = List(Property("input", reference, None), Property("view", "native-review-outcome", None))), actor)

  private def _submit_implementation_c(owner: Subsystem, component: Component, actor: ExecutionContext,
    work: WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]): Consequence[OperationResponse] = {
    val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
    val profile = order.request.input.flatMap(_.value.operatingProfile).flatMap(_.dispatch).getOrElse(
      fail("Fixture has no captured logical profile"))
    val disposition = order.requirement.disposition.getOrElse(fail("Fixture has no implementation disposition"))
    val executor = if (disposition.placement.value == "DELEGATED") "fixture-editor" else disposition.originContextIdentity
    val reference = ContextReference("suspended-review-fixture-implementation", "1")
    val evidence = ExecutionEvidence(Vector(reference), Some(executor), execution = Some(ExecutionObservation(
      disposition.placement, disposition.originContextIdentity, executor, profile.role)))
    val result = ContinuationResult(work.handle, order.request.runId, order.request.continuationId,
      order.request.expectedRevision, order.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
        GoalPhaseNativeWork.Result("completed", "Fixture implementation", Vector.empty)), reference, Vector.empty, evidence)
    NativeWorkflowOperationInputFixture.submissionC(result).flatMap(
      _call_c(owner, component, actor, "submitGoalPhaseWorkResult", _))
  }

  private def _target(response: OperationResponse, component: Component): WorkflowRetainedWork.Reference = {
    val control = read_control_value[V.GoalPhaseAdvanceResult](response)
    control.retainedWork.map(value => take(WorkflowRetainedWork.fromPublicC(value))).getOrElse {
      val value = read_value[V.GoalPhaseAdvanceResult](response)
      val context = value.issuedWorkContext.getOrElse(fail("Fixture has no issued review context"))
      WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema, component.core.instanceId.canonicalKey,
        context.handle.getString("workflowIdentity").getOrElse(fail("Workflow identity absent")),
        context.handle.getString("workflowRevision").getOrElse(fail("Workflow revision absent")),
        context.runId, context.continuationId, context.expectedRevision,
        context.completionOperation.getString("operation").getOrElse(fail("Work completion operation absent")),
        context.inputType.getOrElse(fail("Review input type absent")))
    }
  }

  private def _issue(root: Path, host: ThreeWorkflowRuntimeParameters.Definition,
    plan: GoalPhaseOrderedProgression.Plan, runner: AiRunner): Issued = {
    var issued = Option.empty[Issued]
    val input = host.goal.input
    val parameters = _parameters ++ Map(GoalPhaseApiReview.maxBytes.name -> "1",
      "textus.resource.url.file.roots" -> root.resolve("repository").toString)
    _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) =>
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(input, "suspended-review-selection", "suspended-review-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
          take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
            selection.participantIdentity, plan)))))
      } yield ())
      val started = read_value[V.GoalPhaseStartResult](take(_call_c(owner, component, actor, "startGoalPhase",
        NativeWorkflowOperationInputFixture.goal(input))))
      val session = InstanceIdentity(started.sessionId)
      val (phasedesign, stepdesign) = GoalPhaseStrategyDesignFixture.designs(plan)
      Vector("phase" -> phasedesign.asJson, "step" -> stepdesign.asJson).foreach { case (kind, design) =>
        GoalPhaseStrategyDesignFixture.admit(root, session.value, _origin, kind, design,
          read_value[V.GoalPhaseAdvanceResult](take(_advance_c(owner, component, actor, session))),
          input => read_value[V.GoalPhaseStrategicClaimResult](take(_call_c(owner, component, actor,
            "claimGoalPhaseStrategicAttempt", List(Property("input", input, None))))),
          report => read_value[V.GoalPhaseAdvanceResult](take(_call_c(owner, component, actor,
            "reportGoalPhaseStrategicObservation", List(Property("input", report, None))))))
      }
      _install_runner(component, runner)
      val implementation = read_value[V.GoalPhaseAdvanceResult](take(_advance_c(owner, component, actor, session)))
      implementation.work.map(_.kind) shouldBe Some("ImplementStep")
      val file = root.resolve("repository").resolve(_source_path)
      Files.createDirectories(file.getParent)
      Files.writeString(file, "object SuspendedReviewExample { val value: Int = 42 }\n")
      var implementation_work = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
      prepare(call => call.goalWorkC(session).map { work => implementation_work = Some(work) })
      val work = implementation_work.getOrElse(fail("Fixture lost its issued implementation"))
      val submitted = take(_submit_implementation_c(owner, component, actor, work))
      read_value[V.GoalPhaseWorkSubmissionResult](submitted).accepted shouldBe true
      val response = take(_advance_c(owner, component, actor, session))
      read_control_value[V.GoalPhaseAdvanceResult](response).message should include("complete-review-package-too-large")
      read_value[V.GoalPhaseAdvanceResult](response).work.map(_.kind) shouldBe Some("ReviewStep")
      val target = _target(response, component)
      prepare(call => call.goalCurrentC(session).map(before => issued = Some(Issued(session, target, before))))
    }
    issued.getOrElse(fail("Expected an actual retained review"))
  }

  private def _wire(request: AiRecordRequest): io.circe.HCursor =
    parse(request.metadata("ai.task.generic")).fold(error => fail(error.message), identity).hcursor

  private def _review_kind(request: AiRecordRequest): Option[String] =
    request.prompt.linesIterator.toVector.lastOption.flatMap(parse(_).toOption)
      .flatMap(_.hcursor.get[String]("kind").toOption)

  "The suspended native GoalPhase review route" should {
    "retain the original WorkOrder and expose each observed provider outcome without replay" in {
      for (mode <- ProviderResult.values) {
        Given("one retained Step review whose first ordinary Advance stopped before sending its package")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/suspended-review-route").toAbsolutePath)
        val root = Files.createTempDirectory(parent, "isolated-").toRealPath()
        val input = V.GoalPhaseStartInput("suspended-review-fixture", "sm-workflow")
        val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
        val normal = ThreeWorkflowNormalHostFixture.definition(root)
        val owned = Vector(_source_path)
        val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = owned,
          stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
          phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
        val plan = GoalPhaseOrderedProgression.Plan("fixture-suspended-review", "1", input.phaseIdentity,
          input.repositoryIdentity, Vector(GoalPhaseOrderedProgression.Step("step-1", "Compile the isolated source",
            owned, Vector.empty, Vector(check.identity))), Vector(check.identity), repairLimit = 4)
        var calls = Vector.empty[AiRecordRequest]
        val runner = new AiRunner {
          def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected generate")
          def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected chat")
          def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            val wire = _wire(req)
            calls :+= req.copy(prompt = take(req.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
              .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get()))
            val id = wire.get[String]("id").toOption.get
            if (mode == ProviderResult.Uncertain) Consequence.operationInvalid("Fixture cannot establish the final provider response")
            else {
              val response = "resp_fixture_" + id.split(":").last
              val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id,
                "ai.task.disposition" -> "api-completed", "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
                "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8",
                "ai.usage.output_tokens" -> "13", "openai.response_id" -> response) ++
                wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _) ++
                wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
              val result = Record.dataAuto("outcome" -> "accept", "summary" -> "Fixture review accepts the candidate",
                "findings" -> Vector.empty[String])
              val report = Record.dataAuto("dispositions" -> Vector(Record.dataAuto("issueIdentity" -> _unknown_issue,
                "disposition" -> "RESOLVED", "rationale" -> "Fixture claims a resolution for an unknown issue")))
              val observed = if (mode == ProviderResult.UnknownIssue) result ++ Record.dataAuto("issueReport" -> report)
                else result
              Consequence.success(AiRecordResponse(observed, Some("gpt-6-astra"), metadata))
            }
          }
        }
        val issued = _issue(root, host, plan, runner)
        calls shouldBe empty
        val target = issued.target
        val session = issued.session
        val resource = WorkflowRetainedWork.resource(target)
        val public_target = WorkflowRetainedWork.publicReference(target)
        val wrong_target = target.copy(revision = (target.revision.toLong + 1L).toString)
        val wrong = WorkflowRetainedWork.resource(wrong_target)
        issued.before.suspension.map(_.expectedRevision.value.toString) shouldBe Some(target.revision)

        When("the same host and Session reopen with enough package space and the original owner relinquishes the alternate route")
        _with_runtime_(root, "Goal", Some(host), _parameters) { (owner, component, actor, prepare) =>
          _install_runner(component, runner)
          _advance_c(owner, component, actor, session, Some(wrong)).isSuccess shouldBe false
          _read_outcome_c(owner, component, actor, WorkflowRetainedWork.publicReference(wrong_target)).isSuccess shouldBe false
          _target(take(_advance_c(owner, component, actor, session)), component) shouldBe target
          def read_outcome() = {
            val selected = read_control_value[V.WorkflowRetainedWorkReadResult](
              take(_read_outcome_c(owner, component, actor, public_target)))
            selected.availability shouldBe "available"
            selected.reference shouldBe public_target
            selected.response.getString("view") shouldBe Some("native-review-outcome")
            selected.response
          }
          val original = read_outcome()
          original.getString("status") shouldBe Some("not-dispatched")
          original.getString("reason") shouldBe Some("complete-review-package-too-large")
          original.getString("resultJson") shouldBe None
          calls shouldBe empty
          val continued = _advance_c(owner, component, actor, session, Some(resource))

          Then("the provider receives the exact original independent request, once more when its result is unknown, and the old native history stays intact")
          val review_calls = calls.filter(request => _review_kind(request).contains("ReviewStep"))
          val sends = if (mode == ProviderResult.Uncertain) 2 else 1
          review_calls.size shouldBe sends
          review_calls.map(_.prompt).distinct.size shouldBe 1
          review_calls.flatMap(_wire(_).get[String]("id").toOption).distinct.size shouldBe sends
          review_calls.head.prompt should include (resource)
          _wire(review_calls.head).get[String]("workIdentity") shouldBe Right(target.identity)
          review_calls.head.metadata("ai.task.contract") shouldBe "textus-ai.generic-dispatch.v1"
          val observed = read_outcome()
          observed.getString("attemptIdentity") shouldBe _wire(review_calls.head).get[String]("id").toOption
          observed.getRecord("resultReference").flatMap(_.getString("revision")) shouldBe Some("1")
          if (mode == ProviderResult.Uncertain) {
            observed.getString("status") shouldBe Some("uncertain")
            observed.getString("reason") shouldBe Some("provider-result-unconfirmed")
            observed.getString("resultJson") shouldBe None
            observed.getRecord("scopeCorrection") shouldBe None
          } else {
            observed.getString("status") shouldBe Some("completed")
            observed.getString("reason") shouldBe Some("included-provider-result")
            observed.getString("resultType") shouldBe Some("GoalPhaseWorkResult")
            observed.getRecord("receipt").flatMap(_.getString("provider")) shouldBe Some("openai")
            val raw = observed.getString("resultJson").getOrElse(fail("Expected the observed typed provider result"))
            val result = parse(raw).left.map(_.message).flatMap(GoalPhaseNativeWork.resultCodec.decode)
              .fold(message => fail(message), identity)
            result.outcome shouldBe "accept"
            result.summary shouldBe "Fixture review accepts the candidate"
            val correction = if (mode == ProviderResult.UnknownIssue) "unsafe" else "unnecessary"
            observed.getRecord("scopeCorrection").flatMap(_.getString("status")) shouldBe Some(correction)
            result.issueReport.map(_.dispositions.map(_.issueIdentity)) shouldBe
              Option.when(mode == ProviderResult.UnknownIssue)(Vector(_unknown_issue))
          }
          var current = Option.empty[InstanceRecord]
          prepare(call => call.goalCurrentC(session).map(value => current = Some(value)))
          val after = current.getOrElse(fail("Fixture lost its existing Session"))
          after.history.take(issued.before.history.size) shouldBe issued.before.history
          val original_validation = issued.before.history.filter(_.causation.value == "ordered-validation:validation")
          original_validation should not be empty
          after.history.filter(entry => entry.revision.value <= issued.before.revision.value &&
            entry.causation.value == "ordered-validation:validation") shouldBe original_validation
          val repeated = _advance_c(owner, component, actor, session, Some(resource))
          if (mode == ProviderResult.Accepted) {
            read_control_value[V.GoalPhaseAdvanceResult](take(continued)).sessionId shouldBe session.value
            val completion = after.history.drop(issued.before.history.size).headOption.getOrElse(
              fail("Fixture did not admit its retained review result"))
            completion.revision.value shouldBe issued.before.revision.value + 1L
            completion.suspension shouldBe None
          } else {
            after.revision shouldBe issued.before.revision
            after.suspension shouldBe issued.before.suspension
            after.history shouldBe issued.before.history
            if (mode == ProviderResult.Uncertain) {
              val actual = read_control_value[V.GoalPhaseAdvanceResult](take(continued))
              actual.sessionId shouldBe session.value
              actual.kind shouldBe "Wait"
              actual.work shouldBe None
              read_control_value[V.GoalPhaseAdvanceResult](take(repeated)).kind shouldBe "Wait"
              val ordinary = read_control_value[V.GoalPhaseAdvanceResult](take(_advance_c(owner, component, actor, session)))
              ordinary.kind shouldBe "Wait"
              ordinary.work shouldBe None
            } else {
              continued.isSuccess shouldBe false
              repeated.isSuccess shouldBe false
              _advance_c(owner, component, actor, session).isSuccess shouldBe false
            }
          }
          take(read_outcome().toJsonStringC) shouldBe take(observed.toJsonStringC)
          calls.count(request => _review_kind(request).contains("ReviewStep")) shouldBe sends
        }
      }
    }
  }
}
