package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.*
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as Public
import GoalPhaseNativeValidation as N
import GoalPhaseOrderedProgression as O
import WorkflowSbtValidation as T

/** A repair whose local answer cannot be used, from the failed check to the next issued work. The provider belongs to
  * this specification. Real providers are recorded in docs/spec/bounded-ai-evidence.md.
  *
  * @since   Dec. 29, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeBoundedAiCliSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  import scala.language.strictEquality
  import NativeBoundedAiCliSpec.Mode
  import NativeCallerExecutionFixture.take

  override protected def process_plan(root: Path, scenario: String,
    goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("SBT program entries absent")).mapArray(_.map(_.mapObject(
        _.add("operation", Json.fromString("compile")))))))

  "A repair with an unusable local answer" should {
    for (mode <- Mode.values.toVector.filterNot(_ == Mode.ReviewRefused); prepaid <- Vector(false, true)) {
      s"ask the verified free allowance once: $mode, prepaid route $prepaid" in _run(mode, prepaid)
    }
  }

  "A review with a refused local verdict" should {
    for (prepaid <- Vector(false, true)) {
      s"ask the verified free allowance once, prepaid route $prepaid" in _run(Mode.ReviewRefused, prepaid)
    }
  }

  private def _run(mode: Mode, prepaid: Boolean): Unit = {
    val parent = Files.createDirectories(Path.of("target/sm-workflow/work/unusable-local-answer").toAbsolutePath)
    val root = Files.createTempDirectory(parent, mode.toString.toLowerCase(java.util.Locale.ROOT) + "-").toRealPath()
    val checkout = root.resolve("repository")
    val path = "src/main/scala/Library.scala"
    val broken = "object Library {\n  val value: Int = \"bad\"\n}\n"
    val fixed = broken.replace("\"bad\"", "42")
    val paths = Vector(path)
    val input = Public.GoalPhaseStartInput("unusable-local-answer-repair", "sm-workflow")
    val check = N.Check("compile", 1, T.Kind.Compile)
    val normal = ThreeWorkflowNormalHostFixture.definition(root)
    val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = paths,
      stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
      phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
    val plan = O.Plan(input.phaseIdentity, "1", input.phaseIdentity, input.repositoryIdentity,
      Vector(O.Step("step-1", "Give the library value its number", paths, Vector.empty, Vector(check.identity))),
      Vector(check.identity), repairLimit = 4)
    var local = Vector.empty[String]
    var free = Vector.empty[String]
    var unexpected = Vector.empty[String]
    val runner = new AiRunner {
      def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
        Consequence.operationInvalid("Unexpected fixture generate")
      def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
        Consequence.operationInvalid("Unexpected fixture chat")
      def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
        req.metadata.get("ai.task.generic").fold(_free_(req))(_generic_(req, _))

      /** The request that only the verified free allowance may serve. */
      private def _free_(req: AiRecordRequest): Consequence[AiRecordResponse] = {
        free :+= req.prompt
        if (!req.metadata.get("ai.task.allowance-mode").contains("verified-daily")) unexpected :+= req.metadata.toString
        if (mode == Mode.Exhausted) Consequence.operationIllegal("ai.task.declined", "The daily allowance is used up")
        else {
          val replacement = if (mode == Mode.BothRefused) None else Some("42")
          Consequence.success(AiRecordResponse(_answer_(_packet_(req.prompt), replacement), Some("gpt-5.6-terra"),
            req.metadata ++ Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-5.6-terra",
              "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_free_answer")))
        }
      }

      private def _generic_(req: AiRecordRequest, raw: String): Consequence[AiRecordResponse] = {
        val wire = io.circe.parser.parse(raw).fold(error => fail(error.message), identity).hcursor
        val prompt = take(req.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
          .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get())
        val packet = _packet_(prompt)
        val id = wire.get[String]("id").toOption.get
        val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id) ++
          wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _) ++
          wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
        if (mode == Mode.ReviewRefused) _review_(prompt, id, wire, metadata)
        // Independent review stays with its caller.
        else if (!packet.downField("failedCheck").succeeded)
          Consequence.success(AiRecordResponse(Record.empty, None, metadata ++ Map(
            "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted")))
        else {
          local :+= prompt
          val answer = if (mode == Mode.AsksWithoutLines) Record.dataAuto("outcome" -> "insufficient-context",
            "summary" -> "The history of the defect is missing", "files" -> Vector.empty[Record], "issues" -> Vector.empty[Record])
            else _answer_(packet, None)
          Consequence.success(_routed_(answer, metadata, id, wire, "local-ollama",
            Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> "fixture-local")))
        }
      }

      /** The local verdict has an outcome that does not exist, so it is refused. */
      private def _review_(prompt: String, id: String, wire: io.circe.HCursor, metadata: Map[String, String]): Consequence[AiRecordResponse] = {
        val verified = wire.get[String]("routingPolicy").contains("verified-free-v1")
        val verdict = Record.dataAuto("outcome" -> (if (local.isEmpty) "accepted" else "accept"),
          "summary" -> "The value is a number", "findings" -> Vector.empty[String])
        if (local.isEmpty) {
          local :+= prompt
          Consequence.success(_routed_(verdict, metadata, id, wire, "local-ollama",
            Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> "fixture-local")))
        } else {
          free :+= prompt
          if (!verified) unexpected :+= wire.value.noSpaces
          Consequence.success(_routed_(verdict, metadata, id, wire, "openai-daily", Map("ai.execution.provider" -> "openai",
            "ai.execution.model" -> "gpt-5.6-terra", "ai.usage.reservation_basis" -> "verified-daily-reservation",
            "openai.response_id" -> "resp_free_verdict")))
        }
      }

      private def _routed_(answer: Record, metadata: Map[String, String], id: String, wire: io.circe.HCursor, route: String,
        observed: Map[String, String]): AiRecordResponse = {
        val attempts = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson, "request_id" -> id.asJson,
          "work_identity" -> wire.get[String]("workIdentity").toOption.get.asJson, "active_attempt_id" -> "route-1".asJson,
          "attempts" -> Json.arr(Json.obj("attempt_id" -> "route-1".asJson, "route" -> route.asJson,
            "disposition" -> "completed".asJson, "receipt" -> observed.asJson)))
        AiRecordResponse(answer, observed.get("ai.execution.model"), metadata ++ observed ++ Map(
          "ai.task.disposition" -> "api-completed", "ai.task.route_attempts" -> attempts.noSpaces,
          "ai.usage.input_tokens" -> "8", "ai.usage.output_tokens" -> "13"))
      }

      private def _packet_(prompt: String): io.circe.HCursor = {
        def _json_(text: String): Json =
          text.linesIterator.toVector.reverseIterator.flatMap(line => io.circe.parser.parse(line).toOption).nextOption().getOrElse(Json.Null)
        val outer = _json_(prompt)
        outer.hcursor.get[Vector[String]]("content").toOption.flatMap(_.lastOption).fold(outer)(_json_).hcursor
      }

      /** Without a replacement the answer names text that is not in the lines, so it is refused. */
      private def _answer_(packet: io.circe.HCursor, replacement: Option[String]): Record = {
        val files = packet.get[Vector[Json]]("sourceRanges").getOrElse(Vector.empty).map(_.hcursor)
          .filter(_.get[String]("text").exists(_.contains("bad"))).map { range =>
            val text = range.get[String]("text").toOption.get
            Record.dataAuto("path" -> range.get[String]("path").toOption.get, "blob" -> range.get[String]("blob").toOption.get,
              "firstLine" -> range.get[Int]("firstLine").toOption.get, "lastLine" -> range.get[Int]("lastLine").toOption.get,
              "expected" -> replacement.fold("val absent: Int = 0")(_ => text),
              "replacement" -> replacement.fold("val absent: Int = 1")(text.replace("\"bad\"", _)))
          }
        val issues = packet.get[Vector[Json]]("assignedIssues").getOrElse(Vector.empty)
          .flatMap(_.hcursor.get[String]("identity").toOption).map(identity => Record.dataAuto("issueIdentity" -> identity,
            "disposition" -> "FIXED", "rationale" -> "The value is a number"))
        Record.dataAuto("outcome" -> "completed", "summary" -> "Corrected the value", "files" -> files, "issues" -> issues)
      }
    }
    Given(s"a Step, a local answer that cannot be used ($mode), and a prepaid route that is ${if (prepaid) "configured" else "absent"}")
    _with_runtime_(root, "Goal", Some(host), GoalPhaseStrategyCallerFixture.parameters(root) +
        (GoalPhaseDispatchPolicy.declaration.name -> GoalPhaseDispatchPolicy.revision) ++
        Option.when(prepaid)("textus.ai.bounded-task.openai-credit-mode" -> "prepaid-no-auto-recharge")) { (owner, component, actor, prepare) =>
      val provider = ComponentId("org.example.UnusableLocalAnswerFixture")
      val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
        val created = new AiRunnerSocketSet {}
        component.withPort(Component.Port.input(created).orElse(component.port))
        created
      }
      socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
        SpiMemberMetadata("ai-runner", provider.name, ComponentInstanceId.default(provider),
          capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.bounded-included-task.v1", "textus-ai.phase-25.4-routing.v1"), isDefault = true))))
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(input, "unusable-local-answer-selection", "unusable-local-answer-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
          take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
            selection.participantIdentity, plan)))))
      } yield ())
      def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
      val session = read_value[Public.GoalPhaseStartResult](take(_call_("startGoalPhase",
        NativeWorkflowOperationInputFixture.goal(input)))).sessionId
      def _advance_(): Public.GoalPhaseAdvanceResult = read_value[Public.GoalPhaseAdvanceResult](take(
        _call_("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))))
      GoalPhaseStrategyCallerFixture.adopt(root, "phase", _advance_())(_call_)
      GoalPhaseStrategyCallerFixture.adopt(root, "step", _advance_())(_call_)
      val issued = _advance_()
      issued.work.map(_.kind) shouldBe Some("ImplementStep")
      // The captured dispatch policy admits only its own implementation role.
      val role = DevelopmentOperationalView.json(issued.work.get.operatingProfile.get).hcursor
        .downField("dispatch").get[String]("role").fold(error => fail(error.message), identity)
      val disposition = issued.issuedWorkContext.get.executionRequirement.getRecord("disposition").get
      val origin = disposition.getString("originContextIdentity").get
      val placement = disposition.getString("placement").get
      val executor = if (placement == "DELEGATED") "unusable-local-answer-implementer" else origin
      val reference = Public.WorkflowArtifactReference("unusable-local-answer-implementation", "1")
      Files.createDirectories(checkout.resolve(path).getParent)
      Files.writeString(checkout.resolve(path), if (mode == Mode.ReviewRefused) fixed else broken, UTF_8)
      val result = Public.GoalPhaseWorkResult("completed", "Specification-owned failing value", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      read_value[Public.GoalPhaseWorkSubmissionResult](take(_call_("submitGoalPhaseWorkResult", List(
        Property("sessionId", session, None), Property("result", result.toRecord(), None),
        Property("resultReference", reference.toRecord(), None),
        Property("executionEvidence", Public.WorkflowExecutionEvidence(Vector(reference), Some(executor), None,
          Some(Public.WorkflowExecutionObservation(placement, origin, executor, role))), None))))).accepted shouldBe true

      if (mode == Mode.ReviewRefused) {
        When("ordinary Advance checks the Step and has it reviewed")
        val views = (1 to 3).toVector.map(_ => _advance_())

        Then("the free allowance gives the verdict, and no caller reviews")
        withClue(views.map(v => s"${v.kind} ${v.work.map(_.kind)} ${v.message}").mkString("\n")) {
          views.flatMap(_.work).map(_.kind) should not contain "ReviewStep"
          (local.size, free.size) shouldBe (1, 1)
        }
        unexpected shouldBe empty
        free.head should include (local.head.linesIterator.toVector.last)
      } else {
        When("ordinary Advance compiles the Step and asks for the repair")
        val adopted = mode == Mode.RefusedThenAdopted || mode == Mode.AsksWithoutLines
        val expected = if (adopted) "ReviewStep" else "RepairStep"
        var last = _advance_()
        var count = 1
        while (!last.work.map(_.kind).contains(expected) && count < 8) { last = _advance_(); count += 1 }
        withClue(s"Last result: ${last.kind} ${last.message}: ")(last.work.map(_.kind) shouldBe Some(expected))

        Then("the free allowance gets the same input once, and no other route is asked")
        // Without a prepaid route an unusable request is returned to the local model once before that.
        val asked = if (mode == Mode.AsksWithoutLines && !prepaid) 2 else 1
        (local.size, free.size) shouldBe (asked, 1)
        free.head should include (local.head.linesIterator.toVector.last)
        unexpected shouldBe empty
        Files.readString(checkout.resolve(path), UTF_8) shouldBe (if (adopted) fixed else broken)

        And("another Advance sends nothing again")
        _advance_().work.map(_.kind) shouldBe Some(expected)
        (local.size, free.size) shouldBe (asked, 1)
        if (mode == Mode.Exhausted) last.message should include ("API result not admitted at repair proposal (edit-1:")
      }
    }
  }
}

object NativeBoundedAiCliSpec {
  enum Mode derives CanEqual {
    case RefusedThenAdopted, AsksWithoutLines, Exhausted, BothRefused, ReviewRefused
  }
}
