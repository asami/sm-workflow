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

  "An answer that cannot be used" should {
    for (mode <- Vector(Mode.RepairRefused, Mode.RepairAsksWithoutLines, Mode.ReviewRefused); prepaid <- Vector(false, true)) {
      s"go to the caller, because the provider owns the order of the routes: $mode, prepaid route $prepaid" in _run(mode, prepaid)
    }
  }

  "A request without a confirmed result" should {
    for (mode <- Mode.values.toVector.filter(_lost); prepaid <- Vector(false, true)) {
      s"be sent again once as if the first one had arrived: $mode, prepaid route $prepaid" in _run(mode, prepaid)
    }
  }

  "A request for evidence" should {
    for (mode <- Mode.values.toVector.filter(_asks)) {
      for (prepaid <- Vector(false, true)) {
        s"be answered on the same common route: $mode, prepaid route $prepaid" in _run(mode, prepaid)
      }
      s"be answered by the prepaid credit after the daily allowance: $mode" in _run(mode, true, credit = true)
    }
  }

  private def _reviews(mode: Mode): Boolean = Set(Mode.ReviewRefused, Mode.ReviewAsks, Mode.ReviewAsksBadly, Mode.ReviewLost,
    Mode.ReviewLostTwice)(mode)
  private def _lost(mode: Mode): Boolean = Set(Mode.ReviewLost, Mode.ReviewLostTwice, Mode.RepairLost, Mode.RepairLostTwice)(mode)
  private def _asks(mode: Mode): Boolean = Set(Mode.ReviewAsks, Mode.ReviewAsksBadly, Mode.RepairAsks)(mode)

  private def _report(rationale: String): Public.GoalPhaseAcceptanceReport = Public.GoalPhaseAcceptanceReport(
    Vector(Public.GoalPhaseAcceptanceObservation("AC-01", "satisfied", rationale)), Vector.empty)

  private def _run(mode: Mode, prepaid: Boolean, credit: Boolean = false): Unit = {
    // The daily allowance is used up when the credit answers.
    val route = if (credit) "openai-prepaid-credit" else "openai-daily"
    val basis = if (credit) "provider-prepaid-balance" else "verified-daily-reservation"
    val parent = Files.createDirectories(Path.of("target/sm-workflow/work/unusable-local-answer").toAbsolutePath)
    val root = Files.createTempDirectory(parent, mode.toString.toLowerCase(java.util.Locale.ROOT) + "-").toRealPath()
    val checkout = root.resolve("repository")
    val path = "src/main/scala/Library.scala"
    // Only a review that is too large for the complete input gets selected evidence, which can be requested by its ID.
    // A repair can only request lines that its first input did not have.
    val notes = if (mode == Mode.ReviewAsksBadly || mode == Mode.RepairAsks) (1 to 1600).map(i => s"  // $i " + "note " * 14 + "\n").mkString else ""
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
      acceptance = Option.when(mode == Mode.ReviewAsksBadly)(GoalPhaseAcceptanceBoundary.Adoption("Fixture usage",
        Vector(GoalPhaseAcceptanceBoundary.Condition("AC-01", "step", true, "The library value is a number")))))
    var sent = Vector.empty[(String, String)]
    var kinds = Vector.empty[String]
    var policies = Vector.empty[Option[String]]
    var opened = Option.empty[io.circe.HCursor]
    val runner = new AiRunner {
      def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
        Consequence.operationInvalid("Unexpected fixture generate")
      def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
        Consequence.operationInvalid("Unexpected fixture chat")
      def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
        req.metadata.get("ai.task.generic").fold(Consequence.operationInvalid("Unexpected fixture contract"))(_generic_(req, _))

      private def _generic_(req: AiRecordRequest, raw: String): Consequence[AiRecordResponse] = {
        val wire = io.circe.parser.parse(raw).fold(error => fail(error.message), identity).hcursor
        val prompt = take(req.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
          .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get())
        val packet = _packet_(prompt)
        val id = wire.get[String]("id").toOption.get
        val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id) ++
          wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _) ++
          wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
        val first = sent.isEmpty
        val later = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-5.6-terra",
          "ai.usage.reservation_basis" -> basis, "openai.response_id" -> ("resp_answer_" + sent.size))
        val local = Map("ai.execution.provider" -> "ollama", "ai.execution.model" -> "fixture-local")
        def _reply_(answer: Record) = Consequence.success(_routed_(answer, metadata, id, wire, route, later))
        def _local_reply_(answer: Record) = Consequence.success(_routed_(answer, metadata, id, wire, "local-ollama", local))
        def _judged_(outcome: String): Record = Record.dataAuto("outcome" -> outcome, "summary" -> "The value is a number",
          "findings" -> Vector.empty[String])
        // The review after an adopted repair stays with its caller. The second request for a repair holds the first one.
        if (!_reviews(mode) && !packet.downField("failedCheck").succeeded && !(mode == Mode.RepairAsks && sent.size == 1))
          Consequence.success(AiRecordResponse(Record.empty, None, metadata ++ Map(
            "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted")))
        else {
          sent :+= id -> prompt
          kinds :+= wire.get[String]("workKind").toOption.getOrElse("absent")
          policies :+= wire.get[String]("routingPolicy").toOption
          mode match {
            case Mode.ReviewLostTwice | Mode.RepairLostTwice => Consequence.operationInvalid("The connection ended before the answer")
            case Mode.ReviewLost | Mode.RepairLost if first => Consequence.operationInvalid("The connection ended before the answer")
            case Mode.ReviewLost => _reply_(_judged_("accept"))
            case Mode.RepairLost => _reply_(_answer_(packet, Some("42")))
            // This outcome does not exist, so the verdict is refused.
            case Mode.ReviewRefused => _local_reply_(_judged_("accepted"))
            case Mode.ReviewAsks => _reply_(if (first) _asks_(packet) else _judged_("accept"))
            case Mode.ReviewAsksBadly => _reply_(if (first) _judged_("insufficient-context")
              else Record.create(_judged_("accept").asMap.toVector :+ ("acceptance" -> _report("Read").toRecord())))
            case Mode.RepairRefused => _local_reply_(_answer_(packet, None))
            case Mode.RepairAsksWithoutLines => _local_reply_(Record.dataAuto("outcome" -> "insufficient-context",
              "summary" -> "The history of the defect is missing", "files" -> Vector.empty[Record], "issues" -> Vector.empty[Record]))
            case Mode.RepairAsks if first =>
              opened = Some(packet)
              _reply_(Record.dataAuto("outcome" -> "insufficient-context", "summary" -> "A note has to be read",
                "missingEvidence" -> Record.dataAuto("candidate" -> packet.get[String]("candidate").toOption.get,
                  "continuation" -> wire.get[String]("workIdentity").toOption.get, "reason" -> "A note has to be read",
                  "ranges" -> Vector(Record.dataAuto("path" -> path, "firstLine" -> 1000, "lastLine" -> 1001)))))
            case Mode.RepairAsks => _reply_(_answer_(opened.get, Some("42")))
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
          capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.phase-25.4-routing.v1"), isDefault = true))))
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
        .copy(acceptance = Option.when(mode == Mode.ReviewAsksBadly)(_report("The value is a number")))
      read_value[Public.GoalPhaseWorkSubmissionResult](take(_call_("submitGoalPhaseWorkResult", List(
        Property("sessionId", session, None), Property("result", result.toRecord(), None),
        Property("resultReference", reference.toRecord(), None),
        Property("executionEvidence", Public.WorkflowExecutionEvidence(Vector(reference), Some(executor), None,
          Some(Public.WorkflowExecutionObservation(placement, origin, executor, role))), None))))).accepted shouldBe true

      if (_lost(mode)) {
        When("ordinary Advance sends the request and its result stays unknown")
        val twice = mode == Mode.ReviewLostTwice || mode == Mode.RepairLostTwice
        val views = (1 to (if (twice) 4 else 3)).toVector.map(_ => _advance_())
        Then("the same request is sent once more with its own identity")
        withClue(views.map(v => s"${v.kind} ${v.work.map(_.kind)} ${v.message}").mkString("\n")) {
          val own = sent.filter(_._1.startsWith(sent.head._1))
          own.map(_._1) shouldBe Vector(sent.head._1, sent.head._1 + (if (_reviews(mode)) GoalPhaseNativeReviewAttempt.resendPart else NativeIncludedWorkAttempt.resendPart))
          own.map(_._2).distinct.size shouldBe 1
          if (twice) {
            And("a second unknown result stops the work and sends nothing more")
            sent.size shouldBe 2
            views.last.kind shouldBe "Wait"
            views.last.message should include ("provider-result-unconfirmed")
          } else {
            And("the second answer is adopted without a caller")
            views.flatMap(_.work).map(_.kind) should not contain (if (_reviews(mode)) "ReviewStep" else "RepairStep")
            Files.readString(checkout.resolve(path), UTF_8) shouldBe fixed
          }
        }
      } else if (_asks(mode)) {
        When("ordinary Advance sends the work and a route asks for evidence")
        val views = (1 to 3).toVector.map(_ => _advance_())
        Then("the second request has the complete input and the answer, and no caller does the work")
        withClue(views.map(v => s"${v.kind} ${v.work.map(_.kind)} ${v.message}").mkString("\n")) {
          sent.size shouldBe 2
          views.flatMap(_.work).map(_.kind) should not contain (if (_reviews(mode)) "ReviewStep" else "RepairStep")
        }
        Files.readString(checkout.resolve(path), UTF_8) shouldBe fixed
        sent.last._2 should include (mode match {
          case Mode.ReviewAsks => "Previously requested evidence follows"
          case Mode.ReviewAsksBadly => "Your request for evidence could not be used"
          case _ => "// 998 note"
        })
        if (mode == Mode.ReviewAsks) sent.last._2 should include (sent.head._2)
      } else {
        When("ordinary Advance sends the work and the answer cannot be used")
        val expected = if (_reviews(mode)) "ReviewStep" else "RepairStep"
        var last = _advance_()
        var count = 1
        while (!last.work.map(_.kind).contains(expected) && count < 8) { last = _advance_(); count += 1 }
        withClue(s"Last result: ${last.kind} ${last.message}: ")(last.work.map(_.kind) shouldBe Some(expected))
        Then("the caller gets the work, and only an unusable request was returned once before that")
        val asked = if (mode == Mode.RepairAsksWithoutLines) 2 else 1
        sent.size shouldBe asked
        Files.readString(checkout.resolve(path), UTF_8) shouldBe (if (_reviews(mode)) fixed else broken)
        And("another Advance sends nothing again")
        _advance_().work.map(_.kind) shouldBe Some(expected)
        sent.size shouldBe asked
      }
      And("every request names its real kind and the same policy")
      kinds.distinct shouldBe Vector(if (_reviews(mode)) "independent-review" else "program-repair")
      policies.distinct shouldBe Vector(Option.when(!prepaid)("verified-free-v1"))
    }
  }
}

object NativeBoundedAiCliSpec {
  enum Mode derives CanEqual {
    case RepairRefused, RepairAsksWithoutLines, RepairAsks, RepairLost, RepairLostTwice,
      ReviewRefused, ReviewAsks, ReviewAsksBadly, ReviewLost, ReviewLostTwice
  }
}

/** Fits requested evidence into the room of the next request, and reads the tokens of a send.
  * @since   Dec. 29, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class NextRequestSpec extends AnyWordSpec with Matchers with GivenWhenThen {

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
}
