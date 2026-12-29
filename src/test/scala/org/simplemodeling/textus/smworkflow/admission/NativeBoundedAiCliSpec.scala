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
    val modes = Mode.values.toVector.filterNot(_reviews)
    // The standard configuration has the provider routing only.
    for (mode <- modes; prepaid <- Vector(false, true)) {
      s"ask the verified free allowance once through the routing: $mode, prepaid route $prepaid" in _run(mode, prepaid)
    }
    for (mode <- modes) {
      s"ask the verified free allowance once through the included record contract: $mode" in _run(mode, true, contract = true)
    }
  }

  "A review with a refused local verdict" should {
    for (prepaid <- Vector(false, true)) {
      s"ask the verified free allowance once, prepaid route $prepaid" in _run(Mode.ReviewRefused, prepaid)
      s"give the free allowance the evidence it asks for, prepaid route $prepaid" in _run(Mode.ReviewAsks, prepaid)
    }
    for (prepaid <- Vector(false, true)) {
      s"report the reason of the local verdict when the allowance is used up, prepaid route $prepaid" in _run(Mode.ReviewExhausted, prepaid)
    }
    "return an unusable request of the free allowance once, only to that allowance" in _run(Mode.FreeAsksBadly, true)
  }

  private def _reviews(mode: Mode): Boolean = mode == Mode.ReviewRefused || mode == Mode.ReviewAsks || mode == Mode.FreeAsksBadly || mode == Mode.ReviewExhausted

  private def _exhausted(mode: Mode): Boolean = mode == Mode.Exhausted || mode == Mode.AsksExhausted

  private def _asks_without_lines(mode: Mode): Boolean = mode == Mode.AsksWithoutLines || mode == Mode.AsksExhausted

  private def _log(root: Path): Vector[String] = {
    val file = root.resolve("repository").resolve("target/sm-workflow/logs").resolve(GoalPhaseRepairExecutionLog.FILENAME)
    if (Files.isRegularFile(file)) Files.readString(file, UTF_8).linesIterator.toVector else Vector.empty
  }

  private def _report(rationale: String): Public.GoalPhaseAcceptanceReport = Public.GoalPhaseAcceptanceReport(
    Vector(Public.GoalPhaseAcceptanceObservation("AC-01", "satisfied", rationale)), Vector.empty)

  private def _run(mode: Mode, prepaid: Boolean, contract: Boolean = false): Unit = {
    val parent = Files.createDirectories(Path.of("target/sm-workflow/work/unusable-local-answer").toAbsolutePath)
    val root = Files.createTempDirectory(parent, mode.toString.toLowerCase(java.util.Locale.ROOT) + "-").toRealPath()
    val checkout = root.resolve("repository")
    val path = "src/main/scala/Library.scala"
    // Only a review that is too large for the complete input gets selected evidence, which can be requested by its ID.
    val notes = if (mode == Mode.FreeAsksBadly) (1 to 1600).map(i => s"  // $i " + "note " * 14 + "\n").mkString else ""
    val broken = "object Library {\n  val value: Int = \"bad\"\n" + notes + "}\n"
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
      Vector(check.identity), repairLimit = 4,
      acceptance = Option.when(mode == Mode.FreeAsksBadly)(GoalPhaseAcceptanceBoundary.Adoption("Fixture usage",
        Vector(GoalPhaseAcceptanceBoundary.Condition("AC-01", "step", true, "The library value is a number")))))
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
        if (_exhausted(mode)) Consequence.operationIllegal("ai.task.declined", "The daily allowance is used up")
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
        if (_reviews(mode)) _review_(prompt, id, wire, metadata)
        // Independent review stays with its caller.
        else if (!packet.downField("failedCheck").succeeded)
          Consequence.success(AiRecordResponse(Record.empty, None, metadata ++ Map(
            "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted")))
        else if (!_served_locally_(wire)) {
          free :+= prompt
          if (contract || !_served_daily_(wire)) unexpected :+= raw
          Consequence.success(if (_exhausted(mode)) AiRecordResponse(Record.empty, None, metadata ++ Map(
            "ai.task.disposition" -> "unavailable", "ai.task.reason" -> "known-exhausted"))
            else _routed_(_answer_(packet, if (mode == Mode.BothRefused) None else Some("42")), metadata, id, wire, "openai-daily",
              Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-5.6-terra",
                "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_free_answer")))
        } else {
          local :+= prompt
          val answer = if (_asks_without_lines(mode)) Record.dataAuto("outcome" -> "insufficient-context",
            "summary" -> "The history of the defect is missing", "files" -> Vector.empty[Record], "issues" -> Vector.empty[Record])
            else _answer_(packet, None)
          Consequence.success(_routed_(answer, metadata, id, wire, "local-ollama",
            Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> "fixture-local")))
        }
      }

      /** The kinds of the local model in the standard configuration. No routing policy excludes it. */
      private def _served_locally_(wire: io.circe.HCursor): Boolean = wire.get[String]("workKind").toOption.exists(
        Set("review", "independent-review", "repair", "program-repair", "compiler-repair"))

      /** The daily route has an output limit for these kinds only. Without one it has no candidate. */
      private def _served_daily_(wire: io.circe.HCursor): Boolean = wire.get[String]("routingPolicy").contains("verified-free-v1") &&
        !_served_locally_(wire) && wire.get[String]("workKind").toOption.exists(Set("review", "independent-review", "strategic-design",
          "compiler-repair", "program-repair", "classification", "extraction", "scoped-analysis", "task-instruction-generation"))

      /** The local verdict has an outcome that does not exist, so it is refused. */
      private def _review_(prompt: String, id: String, wire: io.circe.HCursor, metadata: Map[String, String]): Consequence[AiRecordResponse] = {
        val verified = _served_daily_(wire)
        val verdict = Record.dataAuto("outcome" -> (if (local.isEmpty && mode != Mode.FreeAsksBadly) "accepted" else "accept"),
          "summary" -> "The value is a number", "findings" -> Vector.empty[String])
        if (mode == Mode.FreeAsksBadly && free.isEmpty) {
          free :+= prompt
          Consequence.success(_routed_(Record.dataAuto("outcome" -> "insufficient-context", "summary" -> "More has to be read",
            "findings" -> Vector.empty[String]), metadata, id, wire, "openai-daily", Map("ai.execution.provider" -> "openai",
              "ai.execution.model" -> "gpt-5.6-terra", "ai.usage.reservation_basis" -> "verified-daily-reservation",
              "openai.response_id" -> "resp_free_request")))
        } else if (local.isEmpty && mode != Mode.FreeAsksBadly) {
          local :+= prompt
          Consequence.success(_routed_(verdict, metadata, id, wire, "local-ollama",
            Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> "fixture-local")))
        } else {
          free :+= prompt
          if (!verified) unexpected :+= wire.value.noSpaces
          if (mode == Mode.ReviewExhausted) Consequence.success(AiRecordResponse(Record.empty, None, metadata ++ Map(
            "ai.task.disposition" -> "unavailable", "ai.task.reason" -> "known-exhausted")))
          else {
            val answer = if (mode == Mode.ReviewAsks && free.size == 1) _asks_(_packet_(prompt))
              else if (mode == Mode.FreeAsksBadly) Record.create(verdict.asMap.toVector :+ ("acceptance" -> _report("Read").toRecord()))
              else verdict
            Consequence.success(_routed_(answer, metadata, id, wire, "openai-daily", Map("ai.execution.provider" -> "openai",
              "ai.execution.model" -> "gpt-5.6-terra", "ai.usage.reservation_basis" -> "verified-daily-reservation",
              "openai.response_id" -> "resp_free_verdict")))
          }
        }
      }

      /** A valid request for the first line that the check wrote. */
      private def _asks_(packet: io.circe.HCursor): Record = {
        val tree = packet.downField("candidate").get[String]("tree").toOption.getOrElse("absent")
        def _text_(name: String): String = packet.get[String](name).toOption.getOrElse("absent")
        val group = packet.downField("coverage").downField("groups").downArray
        val criterion = group.get[Vector[String]]("criteria").toOption.flatMap(_.headOption)
          .orElse(packet.downField("contract").get[String]("stepIdentity").toOption).getOrElse("absent")
        Record.dataAuto("outcome" -> "insufficient-context", "summary" -> "The output of the check has to be read",
          "findings" -> Vector.empty[String], "missingEvidence" -> Record.dataAuto("candidate" -> tree,
            "continuation" -> _text_("continuationId"), "criterion" -> criterion, "checksReceipt" -> _text_("checksReceipt"),
            "checkIdentity" -> check.identity, "stream" -> "stdout", "firstLine" -> 1, "lastLine" -> 1))
      }

      private def _routed_(answer: Record, metadata: Map[String, String], id: String, wire: io.circe.HCursor, route: String,
        observed: Map[String, String]): AiRecordResponse = {
        val attempts = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson, "request_id" -> id.asJson,
          "work_identity" -> wire.get[String]("workIdentity").toOption.get.asJson, "active_attempt_id" -> "route-1".asJson,
          "attempts" -> Json.arr(Json.obj("attempt_id" -> "route-1".asJson, "route" -> route.asJson,
            "disposition" -> "completed".asJson, "receipt" -> observed.asJson)))
        AiRecordResponse(answer, observed.get("ai.execution.model"), metadata ++ observed ++ Map(
          "ai.task.disposition" -> "api-completed", "ai.task.route_attempts" -> attempts.noSpaces) ++
          // The daily route reports only the total of its tokens.
          (if (route == "openai-daily") Map("ai.usage.total_tokens" -> "21", "ai.usage.total_tokens_source" -> "observed")
            else Map("ai.usage.input_tokens" -> "8", "ai.usage.output_tokens" -> "13")))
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
          capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.phase-25.4-routing.v1") ++
            Option.when(contract)("textus-ai.bounded-included-task.v1"), isDefault = true))))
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
      Files.writeString(checkout.resolve(path), if (_reviews(mode)) fixed else broken, UTF_8)
      val result = Public.GoalPhaseWorkResult("completed", "Specification-owned failing value", Vector.empty,
        None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        .copy(acceptance = Option.when(mode == Mode.FreeAsksBadly)(_report("The value is a number")))
      read_value[Public.GoalPhaseWorkSubmissionResult](take(_call_("submitGoalPhaseWorkResult", List(
        Property("sessionId", session, None), Property("result", result.toRecord(), None),
        Property("resultReference", reference.toRecord(), None),
        Property("executionEvidence", Public.WorkflowExecutionEvidence(Vector(reference), Some(executor), None,
          Some(Public.WorkflowExecutionObservation(placement, origin, executor, role))), None))))).accepted shouldBe true

      if (_reviews(mode)) {
        When("ordinary Advance checks the Step and has it reviewed")
        val views = (1 to 3).toVector.map(_ => _advance_())

        if (mode == Mode.ReviewExhausted) {
          Then("the review goes to its caller, and the reason of the local verdict is reported")
          val review = views.find(_.work.exists(_.kind == "ReviewStep")).getOrElse(fail(views.map(_.message).mkString("\n")))
          (local.size, free.size) shouldBe (1, 1)
          unexpected shouldBe empty
          views.map(_.message).mkString("\n") should include ("known-exhausted")
          views.map(_.message).mkString("\n") should include ("rejection reason=invalid-public-outcome")

          And("the log has the refused send and the one that was not dispatched")
          val log = _log(root).filter(_.contains("ReviewStep"))
          log.exists(_.contains("outcome-unknown")) shouldBe true
          log.exists(line => line.contains(":free:1") && line.contains("not-dispatched")) shouldBe true
          review.work.map(_.kind) shouldBe Some("ReviewStep")
        } else {
        Then("the free allowance gives the verdict, and no caller reviews")
        withClue(views.map(v => s"${v.kind} ${v.work.map(_.kind)} ${v.message}").mkString("\n")) {
          views.flatMap(_.work).map(_.kind) should not contain "ReviewStep"
          (local.size, free.size) shouldBe (if (mode == Mode.FreeAsksBadly) 0 else 1, if (mode == Mode.ReviewRefused) 1 else 2)
        }
        unexpected shouldBe empty
        if (mode == Mode.ReviewAsks) {
          free.last should include (free.head)
          free.last should include ("Previously requested evidence follows")
        }
        if (mode == Mode.FreeAsksBadly) free.last should include ("Your request for evidence could not be used")
        else free.head should include (local.head.linesIterator.toVector.last)
        }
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
        val asked = if (_asks_without_lines(mode) && !prepaid) 2 else 1
        (local.size, free.size) shouldBe (asked, 1)
        free.head should include (local.head.linesIterator.toVector.last)
        unexpected shouldBe empty
        Files.readString(checkout.resolve(path), UTF_8) shouldBe (if (adopted) fixed else broken)

        And("another Advance sends nothing again")
        _advance_().work.map(_.kind) shouldBe Some(expected)
        (local.size, free.size) shouldBe (asked, 1)
        if (mode == Mode.Exhausted) last.message should include ("API result not admitted at repair proposal (edit-1:")
        if (mode == Mode.AsksExhausted) {
          last.message should include (if (contract) "provider-declined" else "known-exhausted")
          last.message should include ("provider-context-incomplete")
        }
      }
    }
  }
}

object NativeBoundedAiCliSpec {
  enum Mode derives CanEqual {
    case RefusedThenAdopted, AsksWithoutLines, Exhausted, AsksExhausted, BothRefused, ReviewRefused, ReviewAsks, FreeAsksBadly, ReviewExhausted
  }
}

/** Decides which answers of the local model lead to the verified free allowance, and what that send may use.
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class LocalAnswerRouteSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import GoalPhaseNativeReviewAttempt as A

  private val _binding = A.Binding("session", 10, "ReviewStep", Some("step"), org.goldenport.cncf.workflow.ContextReference("plan", "2"),
    "36", "repository", 1, GoalPhaseOrderedProgression.Snapshot("head", "tree"), "retained-checks",
    "session:native-review-api:10", "session:ordered-review:12", 13, Some("issuing-context"), None)

  private def _judge(provider: String, outcome: String): A.Outcome = {
    val execution = Map("ai.execution.provider" -> provider, "ai.execution.model" -> "model") ++
      Option.when(provider == "openai")("ai.usage.reservation_basis" -> "verified-daily-reservation")
    val route = if (provider == "openai") "openai-daily" else "local-ollama"
    val routes = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson, "request_id" -> _binding.attempt.asJson,
      "work_identity" -> _binding.continuation.asJson, "active_attempt_id" -> "route-1".asJson,
      "attempts" -> Json.arr(Json.obj("route" -> route.asJson, "attempt_id" -> "route-1".asJson,
        "disposition" -> "completed".asJson, "receipt" -> execution.asJson))).noSpaces
    val facts = execution ++ Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> _binding.attempt,
      "ai.task.disposition" -> "api-completed", "ai.task.route_attempts" -> routes) ++
      Option.when(provider == "openai")("openai.response_id" -> "resp_native_test")
    val record = Json.obj("outcome" -> outcome.asJson, "summary" -> "Reviewed".asJson, "findings" -> Json.arr())
    A.genericObservation(_binding, WorkflowAiDispatch.GenericOutcome(WorkflowAiDispatch.Disposition.ApiCompleted, None, None, None,
      GoalPhaseNativeMetadata.record(record), None, facts), requireAcceptance = false, expectedCriteria = None, packet = None,
      retainRejected = (_, _) => None)
  }

  "A review answer" should {
    "lead to the free allowance only when the local model gave it and it was refused" in {
      Given("a verdict that exists and a verdict that does not, from the local model and from the free allowance")
      val cases = for (provider <- Vector("ollama", "openai"); outcome <- Vector("accept", "accepted")) yield provider -> outcome
      When("the answers are judged")
      val led = cases.filter((provider, outcome) => A.refusedLocalAnswer(_judge(provider, outcome)))
      Then("only the refused local answer leads there")
      led shouldBe Vector("ollama" -> "accepted")
    }
  }

  "A request for more evidence than fits" should {
    "get the entries that fit in the requested order, and the names of the others" in {
      import GoalPhaseBoundedContext as B
      Given("a review whose callers are only offered, with requests in any order and any room for the answer")
      val sources = (1 to 6).toVector.map { i =>
        s"src/main/scala/sample/Use$i.scala" -> (s"package sample\n\nobject Use$i {\n  def value$i(x: Int): Int = {\n" +
          (1 to i * 2).map(n => s"    // step $n " + "y" * 60 + "\n").mkString + "    Sum.total(x)\n  }\n}\n")
      }
      val path = "src/main/scala/sample/Sum.scala"
      val line = "  def total(x: Int): Int = x + 1"
      val changed = path -> s"package sample\n\nobject Sum {\n$line\n}\n"
      val diff = s"diff --git a/$path b/$path\nindex 0123456..abcdef0 100644\n--- a/$path\n+++ b/$path\n@@ -3,3 +3,3 @@ package sample\n object Sum {\n-  def total(x: Int): Int = x\n+$line\n }\n"
      val files = changed +: sources
      val index = WorkflowEvidenceSelection.Index.of(files.map((name, text) => WorkflowEvidenceSelection.SourceFile(name, "blob:" + name, text)))
      val candidate = WorkflowEvidenceForm.Candidate("sm-workflow", "tree")
      val collection = ReviewEvidenceSelection.select(ReviewEvidenceSelection.Input(candidate,
        Vector(ReviewEvidenceSelection.Condition("AC-01", "The sum is right")), Vector(path), diff,
        Vector(ReviewEvidenceSelection.Check("compile", WorkflowEvidenceForm.Verdict.Passed, "checks:1"))),
        new WorkflowEvidenceSelection.Lookups[WorkflowEvidenceSelection.Found](candidate,
          WorkflowEvidenceSelection.LookupLimits(20000, 100000), () => 0L), index).fold(f => fail(f.toString), _.collection)
      val request = B.FirstRequest(collection, WorkflowEvidenceSelection.changes(diff).fold(fail(_), identity), index, "Judge it.")
      def _budget_(bytes: Int) = B.Budget(bytes, 0, 1000000, 22000)
      val least = B.prepareFirst(request, _budget_(10)) match {
        case Left(B.Unfit.InputBytes(measured, _)) => measured
        case other => fail(other.toString)
      }
      val first = B.prepareFirst(request, _budget_(least)).fold(u => fail(u.toString), identity)
      val offered = first.manifest.available.map(_.id)
      offered.size should be > 3
      var parts = 0
      val property = org.scalacheck.Prop.forAll(org.scalacheck.Gen.long, org.scalacheck.Gen.choose(0, 6000)) { (seed, room) =>
        val ids = new scala.util.Random(seed).shuffle(offered)
        val tight = first.copy(budget = _budget_(first.bytes + room))
        def _fits_(chosen: Vector[String]) = B.followupById(tight, request, candidate, chosen, "Judge it.").isRight
        B.followupFitting(tight, request, candidate, ids, "Judge it.") match {
          case Right((answer, others)) =>
            if (others.nonEmpty) parts += 1
            answer.bytes <= first.bytes + room && answer.ids == ids.filterNot(others.contains) && others.forall(ids.contains) &&
              others.forall(id => !_fits_(ids.filter(x => answer.ids.contains(x) || x == id))) && (others.isEmpty == _fits_(ids))
          case Left(reason) => reason == "input-byte-limit-exceeded" && ids.forall(id => !_fits_(Vector(id)))
        }
      }
      When("the answers are built")
      val checked = org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default.withMinSuccessfulTests(100), property)
      Then("no entry is left out that would still fit")
      withClue(checked.status.toString)(checked.passed shouldBe true)
      And("some requests got a part")
      parts should be > 0
    }
  }

  "The tokens of a send" should {
    "be known from both parts or from an observed total, and never from a contradiction" in {
      Given("receipts with any combination of the parts, the total and its source")
      val counts = org.scalacheck.Gen.option(org.scalacheck.Gen.choose(0L, 5L))
      val sources = org.scalacheck.Gen.oneOf("observed", "estimated")
      val property = org.scalacheck.Prop.forAll(counts, counts, counts, sources) { (in, out, total, source) =>
        val facts = Json.fromFields(Vector("input_tokens" -> in, "output_tokens" -> out, "total_tokens" -> total)
          .collect { case (name, Some(value)) => ("ai.usage." + name) -> value.toString.asJson } :+
          ("ai.usage.total_tokens_source" -> source.asJson))
        val expected = (in, out) match {
          case (Some(a), Some(b)) => Option.when(total.forall(_ == a + b))(a + b)
          case (None, None) => total.filter(_ => source == "observed")
          case _ => None
        }
        WorkflowAiDispatch.reportedTokens(facts) == expected
      }
      When("the tokens are read")
      val checked = org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default.withMinSuccessfulTests(500), property)
      Then("only a consistent observation counts")
      withClue(checked.status.toString)(checked.passed shouldBe true)
    }
  }

  "The send to the free allowance" should {
    "never keep a paid route, and change nothing in work that is already bound to the free routes" in {
      Given("bindings with every combination of the prepaid route and the free policy")
      val flags = org.scalacheck.Gen.oneOf(Option.empty[Boolean], Some(true), Some(false))
      val property = org.scalacheck.Prop.forAll(flags, flags) { (prepaid, policy) =>
        val binding = _binding.copy(prepaidRouting = prepaid, verifiedFreePolicy = policy)
        val free = A.freeBinding(binding)
        free.verifiedFree && (if (binding.verifiedFree) free == binding else free.prepaidRouting.isEmpty) &&
          free.copy(prepaidRouting = prepaid, verifiedFreePolicy = policy) == binding && A.freeBinding(free) == free
      }
      When("the bindings are used for the send")
      val checked = org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default, property)
      Then("each one is bound to the verified free allowance")
      withClue(checked.status.toString)(checked.passed shouldBe true)
    }
  }
}
