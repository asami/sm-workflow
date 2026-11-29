package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import java.nio.file.{Files, Path}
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
  * @version Nov. 29, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseNativeReviewRoutingSpec extends AnyWordSpec with Matchers with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _source_path = "src/main/scala/RepairExample.scala"
  private val _support_path = "src/main/scala/RepairSupport.scala"

  private def _packet(request: AiRecordRequest): Json =
    request.prompt.linesIterator.toVector.lastOption.flatMap(parse(_).toOption)
      .getOrElse(fail("The issued provider input has no complete candidate packet"))

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("sbtPrograms absent")).mapArray(_.map(_.mapObject(
        _.add("operation", Json.fromString("compile")))))))

  "The ordinary native GoalPhase review route" should {
    "complete provider review and repair, expose a confirmed refusal to Codex, and hold uncertainty without replay" in {
      for (mode <- Vector("completed", "declined", "context-incomplete", "uncertain", "review-repair")) {
        Given("an isolated logical-dispatch Phase with a real candidate and a synthetic bounded OpenAI runner")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/native-review-attempt").toAbsolutePath)
        val root = Files.createTempDirectory(parent, mode + "-").toRealPath()
        val input = V.GoalPhaseStartInput("native-review-fixture", "sm-workflow")
        val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
        val normal = ThreeWorkflowNormalHostFixture.definition(root)
        val repairing = mode == "review-repair"
        val expected = "object RepairExample { val value: Int = 42 }\n"
        val replacements = Vector(_source_path -> expected, _support_path -> "object RepairSupport { val value: Int = 42 }\n")
        val sources = if (repairing) replacements.map((path, text) => path -> text.replace("42", "17"))
          else Vector(_source_path -> expected)
        val paths = sources.map(_._1)
        val finding = "RepairExample and RepairSupport both return 17; restore the required value 42."
        val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
          stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
          phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
        val plan = GoalPhaseOrderedProgression.Plan("fixture-native-review", "1", input.phaseIdentity,
          input.repositoryIdentity, Vector(GoalPhaseOrderedProgression.Step("step-1", "Compile the isolated sources with value 42",
            paths, Vector.empty, Vector(check.identity))), Vector(check.identity), repairLimit = 4)
        val parameters = Map(GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision,
          GoalPhaseNativeExecution.logicalOrigin.name -> "fixture-native-review-origin")
        val provider = ComponentId("org.example.NativeReviewFixture")
        var calls = Vector.empty[AiRecordRequest]
        val runner = new AiRunner {
          def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected generate")
          def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected chat")
          def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            calls :+= req
            val program = req.metadata.get("ai.task.kind").contains("program-repair")
            if (mode == "uncertain") Consequence.operationInvalid("Fixture transport cannot establish a final response")
            else if (mode == "declined" || repairing && !program && calls.size > 1) {
              val refused = Consequence.operationIllegal("ai.task.declined", "Fixture allowance exhausted").conclusion
              Consequence.Failure(refused.copy(observation = refused.observation.copy(properties =
                Map("ai.usage.allowance_refusal" -> "known-exhausted"))))
            } else {
              val responseid = if (program) "chatcmpl-NativeProgramRepairFixture"
                else "resp_native_review_fixture_" + req.metadata("ai.task.id").split(":").last
              val metadata = req.metadata ++ Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
                "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.input_tokens" -> "8",
                "ai.usage.output_tokens" -> "13", "openai.response_id" -> responseid)
              val result = if (repairing && program) {
                val issues = _packet(req).hcursor.get[Vector[Json]]("assignedIssues")
                  .fold(error => fail(error.message), identity)
                issues.map(_.hcursor.get[String]("summary").toOption) shouldBe Vector(Some(finding))
                val dispositions = issues.map { issue =>
                  val identity = issue.hcursor.get[String]("identity").fold(error => fail(error.message), value => value)
                  Record.dataAuto("issueIdentity" -> identity, "disposition" -> "FIXED", "rationale" -> "Both literals are now 42.")
                }
                val files = replacements.map((path, text) => Record.dataAuto("path" -> path, "replacement" -> text))
                Record.dataAuto("outcome" -> "completed", "summary" -> "Restored both bounded source values.",
                  "files" -> files, "issues" -> dispositions)
              } else if (repairing) Record.dataAuto("outcome" -> "repair", "summary" -> "Both values violate the required literal.",
                "findings" -> Vector(finding))
              else if (mode == "context-incomplete") Record.dataAuto("outcome" -> "insufficient-context",
                "summary" -> "Fixture needs an external interface", "findings" -> Vector.empty[String])
              else Record.dataAuto("outcome" -> "accept", "summary" -> "Fixture review accepts the actual source",
                "findings" -> Vector.empty[String])
              Consequence.success(AiRecordResponse(result, Some("gpt-6-astra"), metadata))
            }
          }
        }
        _with_runtime_(root, "Goal", Some(host), parameters) { (owner, component, actor, prepare) =>
          val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
            val created = new AiRunnerSocketSet {}
            component.withPort(Component.Port.input(created).orElse(component.port))
            created
          }
          socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
            SpiMemberMetadata("ai-runner", provider.name, ComponentInstanceId.default(provider),
              capabilities = Set("textus-ai.bounded-included-task.v1"), isDefault = true))))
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
          val executor = if (disposition.placement.value == "DELEGATED") "fixture-editor" else disposition.originContextIdentity
          val reference = ContextReference("native-review-fixture-implementation", "1")
          val execution = ExecutionEvidence(Vector(reference), Some(executor), execution = Some(ExecutionObservation(
            disposition.placement, disposition.originContextIdentity, executor, profile.role)))
          val implemented = ContinuationResult(work.handle, order.request.runId, order.request.continuationId,
            order.request.expectedRevision, order.request.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity,
              GoalPhaseNativeWork.Result("completed", "Fixture implementation", Vector.empty)), reference, Vector.empty, execution)
          val checkout = root.resolve("repository")
          sources.foreach { (path, text) =>
            val file = checkout.resolve(path)
            Files.createDirectories(file.getParent)
            Files.writeString(file, text)
          }
          _invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
            take(NativeWorkflowOperationInputFixture.submissionC(implemented))).accepted shouldBe true

          When("ordinary Advance validates this Step and is then called again on the same Session")
          val response = _advance_()
          val control = read_control_value[V.GoalPhaseAdvanceResult](response)
          val first = read_value[V.GoalPhaseAdvanceResult](response)
          val nextResponse = _advance_()
          val second = read_value[V.GoalPhaseAdvanceResult](nextResponse)
          var history = Vector.empty[HistoryEntry]
          prepare(call => call.goalCurrentC(session).map(value => { history = value.history; () }))

          Then("the direct provider attempt is bound to this Step review and its retained outcome owns continuation")
          val stepcalls = calls.filter(req => req.prompt.linesIterator.toVector.lastOption
            .flatMap(parse(_).toOption).flatMap(_.hcursor.get[String]("kind").toOption).contains("ReviewStep"))
          stepcalls.size shouldBe (if (repairing) 2 else 1)
          if (mode != "completed" && !repairing) calls.size shouldBe 1
          val request = stepcalls.head
          request.metadata("ai.task.contract") shouldBe "textus-ai.bounded-included-task.v1"
          request.metadata("ai.task.kind") shouldBe "independent-review"
          request.requirement.provider shouldBe Some("openai")
          request.prompt should include ("object RepairExample")
          val retained = take(WorkflowRetainedWork.decodeResourceC(request.metadata("ai.task.input-reference")))
          retained.sessionId shouldBe session.value
          request.metadata("ai.task.continuation") shouldBe retained.identity
          val workrevision = retained.revision.toLong
          val effects = history.filter(entry => Set(workrevision - 2, workrevision - 1)(entry.revision.value))
          effects.map(_.causation.value) shouldBe Vector(GoalPhaseNativeReviewAttempt.intentCause, GoalPhaseNativeReviewAttempt.resultCause)
          val causes = history.map(_.causation.value)
          val completion = request.metadata("ai.task.id") + ":result"
          mode match {
            case "review-repair" =>
              Then("the bounded repair applies both source replacements once and revalidates the changed candidate for fresh review")
              calls.map(_.metadata("ai.task.kind")) shouldBe Vector("independent-review", "program-repair", "independent-review")
              val repair = calls(1)
              repair.metadata("ai.task.contract") shouldBe "textus-ai.bounded-included-task.v1"
              repair.requirement.provider shouldBe Some("openai")
              val originaltree = _packet(request).hcursor.downField("candidate").get[String]("tree")
                .fold(error => fail(error.message), identity)
              _packet(repair).hcursor.get[String]("candidate").toOption shouldBe Some(originaltree)
              replacements.foreach((path, text) => Files.readString(checkout.resolve(path)) shouldBe text)
              val attempt = repair.metadata("ai.task.id")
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
              read_control_value[V.GoalPhaseAdvanceResult](nextResponse).message should include ("known-exhausted")
            case "completed" =>
              first.work.map(_.kind) should not contain "ReviewStep"
              second.work.map(_.kind) should not contain "ReviewStep"
              causes.count(_ == completion) shouldBe 1
              control.message should include ("allowance=verified-daily-reservation")
              control.message should include ("input tokens=8")
            case "declined" =>
              first.work.map(_.kind) shouldBe Some("ReviewStep")
              control.message should include ("known-exhausted")
              second.issuedWorkContext shouldBe first.issuedWorkContext
              causes should not contain completion
            case "context-incomplete" =>
              first.work.map(_.kind) shouldBe Some("ReviewStep")
              control.message should include ("review-context-incomplete")
              control.message should include ("output tokens=13")
              second.issuedWorkContext shouldBe first.issuedWorkContext
              causes should not contain completion
            case _ =>
              first.kind shouldBe "Wait"
              second.kind shouldBe "Wait"
              first.work shouldBe None
              second.work shouldBe None
              causes should not contain completion
          }
        }
      }
    }
  }
}
