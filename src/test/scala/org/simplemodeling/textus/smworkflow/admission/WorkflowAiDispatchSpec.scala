/**
 * @since   Nov. 29, 2026
 *  version Nov. 30, 2026
 * @version Dec. 28, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.{Conclusion, Consequence}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.cli.RunMode
import org.goldenport.cncf.component.{ComponentCreate, ComponentDescriptor, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.path.AliasResolver
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner}
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowAiDispatchSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import WorkflowAiDispatch.*
  import WorkflowAiThinkingPolicy.{ThinkingModel, WorkKind}
  private val capture = GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, "ordinary",
    GoalPhaseDispatchPolicy.chain("ordinary"), "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges)
  private val scope = Scope("work:1", WorkKind.ReviewStep, "Review the candidate", Some("tree:1"),
    Vector("acceptance"), Vector("evidence"), "GoalPhaseWorkResult")
  private val work = UnitOfWork(scope, capture, Vector(Reference("source", "tree:1")), Vector("diff", "diff"))

  "Issued work classification" should {
    "retain the purpose and required execution class for native review and repair" in {
      import WorkflowAiThinkingPolicy.{ExecutionClass, RepairPurpose, ReviewPurpose, nativeReviewRouting, repairRouting}
      import WorkflowSbtValidation.{Facts, Kind, Outcome, Selection}
      Given("a compiler failure, a proved test failure and a suite that never ran")
      val compiler = Facts(Kind.Compile, Outcome.Failed, None, None)
      val tested = Facts(Kind.TestOnly, Outcome.Failed, Some(Selection(Vector("example.Spec"), 1, 2L)), Some("FailedTests"))
      val unconfirmed = Facts(Kind.TestOnly, Outcome.Incomplete, None, None)

      When("the workflow classifies the issued work")
      val compile = repairRouting(Some(compiler), reviewOrigin = false, issuedClass = None)
      val test = repairRouting(Some(tested), reviewOrigin = false, issuedClass = Some("deep-thinking"))
      val finding = repairRouting(None, reviewOrigin = true, issuedClass = Some("simple-work"))
      val unresolved = repairRouting(Some(unconfirmed), reviewOrigin = false, issuedClass = Some("standard-work"))

      Then("AI Core can resolve the corresponding model table rows from the explicit requirements")
      compile.purpose shouldBe RepairPurpose.CompilerDiagnostic
      compile.purpose.kind shouldBe WorkKind.CompilerRepair
      compile.executionClass shouldBe ExecutionClass.SimpleThinking
      test.purpose shouldBe RepairPurpose.TestFailure
      test.executionClass shouldBe ExecutionClass.DeepThinking
      finding.purpose shouldBe RepairPurpose.ReviewFinding
      finding.executionClass shouldBe ExecutionClass.StandardWork
      unresolved.purpose shouldBe RepairPurpose.UnexplainedFailure
      unresolved.executionClass shouldBe ExecutionClass.AdvancedThinking
      nativeReviewRouting(WorkKind.ReviewStep).purpose shouldBe ReviewPurpose.Implementation
      nativeReviewRouting(WorkKind.ReviewStep, Some("advanced-thinking")).executionClass shouldBe ExecutionClass.AdvancedThinking
      nativeReviewRouting(WorkKind.ReviewPhase).purpose shouldBe ReviewPurpose.Integration
    }
  }

  "A native evidence follow-up" should {
    import io.circe.Json
    import java.nio.charset.StandardCharsets.UTF_8
    import GoalPhaseNativeReviewAttempt.{Outcome, Receipt, measuredFollowup}

    val first = Outcome("context-request", "evidence-requested", Some(
      Receipt(Some("openai"), Some("astra"), Json.obj("ai.usage.total_tokens" -> Json.fromString("20"),
        "ai.usage.total_tokens_source" -> Json.fromString("observed")))))

    def material(evidence: Json): String = Json.obj(
      "schema" -> Json.fromString(GoalPhaseApiReview.evidenceFollowupSchema),
      "request" -> Json.obj("id" -> Json.fromString("work:1")),
      "evidence" -> evidence).noSpaces
    def bytes(text: String): Int = text.getBytes(UTF_8).length

    "measure the actual UTF-8 prompt with the exact first prompt only when it needs to be carried" in {
      val original = "x" * 330000 + "初回の修正指示"
      val evidence = material(Json.obj("text" -> Json.fromString("証拠🐈" * 30000)))
      val retained = measuredFollowup(first, Right(evidence), original, reviewMaximumBytes, true).fold(fail(_), identity)
      val exact = bytes(retained.prompt)
      retained.prompt should not include "初回の修正指示"
      measuredFollowup(first, Right(evidence), original, exact, true) shouldBe Right(retained)
      measuredFollowup(first, Right(evidence), original, exact - 1, true) shouldBe Left("followup-input-limit-exceeded")
      measuredFollowup(first, Right(evidence), original, reviewMaximumBytes, false) shouldBe Left("followup-input-limit-exceeded")

      val small = Right(material(Json.obj("text" -> Json.fromString("証拠🐈"))))
      val fresh = measuredFollowup(first, small, original, reviewMaximumBytes, false).fold(fail(_), identity)
      fresh.prompt should startWith (original + "\n")
      measuredFollowup(first, small, original, bytes(fresh.prompt), false) shouldBe Right(fresh)
      measuredFollowup(first, small, original, bytes(fresh.prompt) - 1, false) shouldBe Left("followup-input-limit-exceeded")
    }

    "fit named evidence first and keep omitted conditions open at the final prompt limit" in {
      import GoalPhaseBoundedContext.{Budget, FirstRequest, fitReviewFollowup, namedEntries, prepareFirst}
      import WorkflowEvidenceForm.*
      import WorkflowEvidenceSelection.{Index, SourceFile}
      val candidate = Candidate("sample", "tree-1")
      val required = "a/Required.scala"
      val optional = "a/Optional.scala"
      val files = Vector(required -> ("証拠" * 500), optional -> ("補足" * 200))
      val index = Index.of(files.map((path, text) => SourceFile(path, "blob:" + path, text)))
      val items = files.map((path, text) => Item("file:" + path, Vector("AC-01", "AC-02"), Origin.ToolFact,
        candidate, Fact.File(path, LanguageText("scala", text))))
      val collection = Collection(Request(TaskKind.Review, candidate, Vector(
        Requirement("AC-01", s"Inspect $required", Vector.empty),
        Requirement("AC-02", "Check the implementation notes", Vector.empty))), items, Vector.empty)
      val request = FirstRequest(collection, Vector.empty, index, "Review the source evidence.")
      val initial = prepareFirst(request, Budget.free(reviewMaximumBytes), Vector.empty).toOption.get
      val named = namedEntries(initial, request).head
      val other = initial.manifest.available.find(_.source.contains(optional)).get.id

      def fit(ids: Vector[String], limit: Int) =
        fitReviewFollowup(initial, request, ids, "AC-01") { (addition, omitted) =>
          val evidence = io.circe.parser.parse(addition.encoded).toOption.get.mapObject(_.add(
            "notSuppliedBecauseTooLarge", Json.fromValues(omitted.map(Json.fromString))))
          measuredFollowup(first, Right(material(evidence)), initial.text, limit, false)
        }

      val ids = Vector(other, named)
      val namedOnly = fit(Vector(named), reviewMaximumBytes).fold(fail(_), identity)
      val cap = bytes(namedOnly.prompt) + bytes(other) + 2
      val fitted = fit(ids, cap).fold(fail(_), identity)
      bytes(fitted.prompt) shouldBe cap
      val evidence = io.circe.parser.parse(fitted.material).toOption.get.hcursor.downField("evidence")
      evidence.get[Vector[String]]("requested") shouldBe Right(Vector(named))
      evidence.get[Vector[String]]("notSuppliedBecauseTooLarge") shouldBe Right(Vector(other))
      val less = fit(ids, cap - 1).fold(fail(_), identity)
      val reduced = io.circe.parser.parse(less.material).toOption.get.hcursor.downField("evidence")
      reduced.get[Vector[String]]("notSuppliedBecauseTooLarge") shouldBe Right(Vector(named))
      GoalPhaseBoundedContext.undecided(reduced.focus.get) shouldBe Some(Vector("AC-01"))
    }
  }

  "Split review integration evidence" should {
    "keep every use line and same-name declaration in either the prompt or its requestable manifest" in {
      import GoalPhaseBoundedContext.{Budget, FirstRequest}
      import WorkflowEvidenceForm.*
      import WorkflowEvidenceSelection.{Index, SourceFile}
      import io.circe.Json
      val declarationPath = "sample/Definitions.scala"
      val usePath = "sample/Uses.scala"
      val declarations = Vector("object Alpha {", "  def resolveValue(i: Int): Int = i + 1", "}",
        "object Beta {", "  def resolveValue(i: Int): Int = i - 1", "}")
      val invalidCall = 22
      val marker = "later line supplies an invalid argument"
      val uses = Vector("object Uses {") ++ (1 to 36).map { i =>
        val argument = if (i == invalidCall) "-1" else i.toString
        val padding = if (i == invalidCall) marker.padTo(180, 'x') else "x" * 180
        s"  def caller$i: Int = Alpha.resolveValue($argument) // $padding"
      } ++ Vector("}")
      val files = Vector(declarationPath -> declarations, usePath -> uses)
      val index = Index.of(files.map((path, lines) => SourceFile(path, "blob:" + path, lines.mkString("\n"))))
      val candidate = Candidate("fixture", "tree-1")
      val items = files.map((path, lines) => Item("change:" + path, Vector("AC-01"), Origin.ToolFact,
        candidate, index.source(path).get.excerpt(1, lines.size)))
      val collection = Collection(Request(TaskKind.Review, candidate,
        Vector(Requirement("AC-01", "Check the contract", Vector.empty))), items, Vector.empty)
      val instructions = "Review the groups together."
      val request = FirstRequest(collection, Vector.empty, index, instructions)
      val split = WorkflowEvidenceSplit.split(request, instructions, Budget(5200, 0, 1000000, 1000), 1000000L)
        .fold(refusal => fail(refusal.toString), identity)
      val results = split.groups.map(g => WorkflowEvidenceSplit.Result(g.ordinal, true, "accept", "Group complete",
        Vector.empty, Vector.empty))
      def groupLines(path: String): Vector[(Int, Int)] = split.groups.flatMap { g =>
        g.prepared.request.collection.items.filter(item => g.changes.contains(item.identity)).flatMap(_.fact match {
          case Fact.Excerpt(Location(`path`, Some(range)), _) => (range.firstLine to range.lastLine).map(g.ordinal -> _)
          case _ => Vector.empty
        })
      }.distinct
      val definitions = groupLines(declarationPath).filter((_, line) => Set(2, 5)(line))
      val useLines = groupLines(usePath).filter((_, line) => (2 to 37).contains(line))
      val expected = (for {
        (declGroup, declLine) <- definitions
        (useGroup, useLine) <- useLines
        if declGroup != useGroup
      } yield (declGroup, declLine, useGroup, useLine)).toSet
      expected.map(_._3).size should be > 1
      expected.groupBy(_._3).values.exists(_.map(_._4).size > 1) shouldBe true
      expected.map(_._2) shouldBe Set(2, 5)
      withClue(expected.toVector.sorted.mkString(", "))(expected.exists(_._4 == invalidCall + 1) shouldBe true)
      split.links.filter(_.name == "resolveValue").map(l => (l.declaration.group, l.declaration.line, l.use.group, l.use.line)).toSet shouldBe expected
      split.links.map(_.identity).distinct shouldBe split.links.map(_.identity)

      def joined(budget: Budget) = WorkflowEvidenceSplit.joining(request, split, results, instructions, budget)
        .fold(refusal => fail(refusal.toString), identity)
      def json(text: String): Json = io.circe.parser.parse(text).fold(error => fail(error.message), identity)
      def links(value: Json): Vector[Json] = value.hcursor.get[Vector[Json]]("evidence").toOption.get
        .flatMap(_.hcursor.downField("about").downField("link").focus)
        .filter(_.hcursor.get[String]("name").contains("resolveValue"))
      def sites(link: Json, lines: Vector[Int]): Vector[(Int, Int, Int, Int)] = {
        val declaration = link.hcursor.downField("declaration")
        val use = link.hcursor.downField("use")
        declaration.get[String]("path") shouldBe Right(declarationPath)
        use.get[String]("path") shouldBe Right(usePath)
        lines.map(line => (declaration.get[Int]("group").toOption.get, declaration.get[Int]("line").toOption.get,
          use.get[Int]("group").toOption.get, line))
      }
      def sent(value: Json) = links(value).flatMap(link => sites(link,
        Vector(link.hcursor.downField("use").get[Int]("line").toOption.get))).toSet

      val wide = joined(Budget(120000, 0, 1000000, 1000))
      sent(json(wide.first.text)) shouldBe expected
      wide.first.text should include (marker)
      val tight = joined(Budget(80000, 73000, 1000000, 1000))
      val packet = json(tight.first.text)
      val manifest = packet.hcursor.downField("manifest").get[Vector[Json]]("available").toOption.get
      val requestable = manifest.filter(_.hcursor.downField("links").succeeded)
      requestable should not be empty
      val omitted = requestable.flatMap(_.hcursor.get[Vector[Json]]("links").toOption.get)
        .filter(_.hcursor.get[String]("name").contains("resolveValue")).flatMap { link =>
        val lines = link.hcursor.downField("use").get[String]("lines").toOption.get.split(",").toVector.flatMap { range =>
          val ends = range.split("-").map(_.toInt)
          ends.head to ends.last
        }
        sites(link, lines)
      }.toSet
      sent(packet).intersect(omitted) shouldBe Set.empty
      sent(packet) ++ omitted shouldBe expected
      val ids = requestable.map(_.hcursor.get[String]("id").toOption.get)
      val followup = GoalPhaseBoundedContext.followupById(tight.first, tight.request, candidate, ids, instructions, retained = true)
        .fold(fail(_), identity)
      sent(json(followup.encoded)) shouldBe omitted
      followup.encoded should include (marker)
    }
  }

  "Split review result text" should {
    "send whole group results that fit and retrieve omitted details from the admitted candidate" in {
      import GoalPhaseBoundedContext.{Budget, FirstRequest}
      import GoalPhaseNativeReviewAttempt as Review
      import WorkflowEvidenceForm.*
      import ReviewEvidenceSelection.Prepared
      import WorkflowEvidenceSelection.Index
      import io.circe.Json
      import io.circe.syntax.*
      import java.nio.charset.StandardCharsets.UTF_8

      val candidate = Candidate("fixture", "tree-1")
      val conditions = Vector("AC-01", "AC-02")
      val collection = Collection(Request(TaskKind.Review, candidate,
        conditions.map(id => Requirement(id, "Inspect " + id, Vector.empty))), Vector.empty, Vector.empty)
      val input = FirstRequest(collection, Vector.empty, Index.of(Vector.empty), "Review this candidate.")
      val groupBudget = Budget(120000, 0, 1000000, 1000)
      val sample = GoalPhaseBoundedContext.prepareFirst(input, groupBudget).fold(error => fail(error.toString), identity)
      val groups = Vector(1, 2).map(n => WorkflowEvidenceSplit.Group(n, Vector.empty, Vector(s"part$n.scala"), Prepared(sample, input)))
      val split = WorkflowEvidenceSplit.Split(groups, Vector.empty, sample.bytes, WorkflowEvidenceSplit.Estimate(3, 0L, 0L, 0L))
      val findingTail = "再現条件🐈 final line triggers the failure"
      val conditionTail = "条件の根拠✅ only the other group supplies the check"
      val longFinding = "a" * 1500 + findingTail + "証" * 5100
      val longCondition = "b" * 1500 + conditionTail + "拠" * 5100
      val summary = "c" * 1500 + "要約の末尾🔎"
      val results = Vector(
        WorkflowEvidenceSplit.Result(1, true, "repair", summary, Vector("Fix the short finding.", longFinding),
          Vector(("AC-02", "unsatisfied", longCondition))),
        WorkflowEvidenceSplit.Result(2, true, "accept", "The second group is complete.", Vector.empty,
          Vector(("AC-01", "satisfied", "The first condition stays complete."))))
      val base = Json.obj("schema" -> "sm-workflow.supplied-review.v3".asJson, "kind" -> "ReviewStep".asJson,
        "candidate" -> Json.obj("tree" -> candidate.revision.asJson), "continuationId" -> "ordered-review:1".asJson,
        "checksReceipt" -> "checks:1".asJson, "contract" -> Json.obj("stepIdentity" -> "step:1".asJson),
        "coverage" -> Json.obj("groups" -> Json.arr(Json.obj("criteria" -> conditions.asJson))), "evidence" -> Json.Null)
      def joined(budget: Budget) = new GoalPhaseApiReview.SplitReview(split, base, input, budget, budget.inputBytes).joining(results)
        .fold(fail(_), identity)
      def json(value: String): Json = io.circe.parser.parse(value).fold(error => fail(error.message), identity)
      def rows(value: Json): Vector[Json] = value.hcursor.downField("evidence").get[Vector[Json]]("evidence").toOption.get
      def resultText(items: Vector[Json]): Map[String, String] = items.flatMap { item =>
        val cursor = item.hcursor
        for {
          id <- cursor.get[String]("evidence").toOption
          text <- cursor.downField("about").get[String]("text").toOption
        } yield id -> text
      }.toMap

      val (widePacket, _) = joined(groupBudget)
      val wide = json(widePacket)
      val firstGroup = rows(wide).find(_.hcursor.get[String]("evidence").contains("group:1")).get.hcursor.downField("about")
      val finding = firstGroup.get[Vector[String]]("findings").toOption.get(1)
      val condition = firstGroup.downField("conditions").downArray.get[String]("detailRef").toOption.get
      val summaryId = firstGroup.get[String]("summaryRef").toOption.get
      val originals = resultText(rows(wide))
      originals(finding) shouldBe longFinding
      originals(condition) shouldBe longCondition
      originals(summaryId) shouldBe summary
      GoalPhaseNativeReviewPackage.groupResultsSupplied(widePacket, None) shouldBe true

      val limit = 48000
      val (packet, prepared) = joined(Budget(limit, 35000, 1000000, 1000))
      val evidence = json(packet).hcursor.downField("evidence")
      val available = evidence.downField("manifest").get[Vector[Json]]("available").toOption.get
      def ref(id: String) = available.find(_.hcursor.get[String]("id").contains(id)).get.hcursor.downField("groupResult")
      ref(finding).get[Int]("group") shouldBe Right(1)
      ref(finding).get[Int]("ordinal") shouldBe Right(2)
      ref(condition).get[String]("condition") shouldBe Right("AC-02")
      ref(condition).get[String]("status") shouldBe Right("unsatisfied")
      ref(finding).get[String]("preview").toOption.get should endWith ("…")
      packet should not include (findingTail)
      packet should include ("Fix the short finding.")
      GoalPhaseNativeReviewPackage.groupResultsSupplied(packet, None) shouldBe false
      GoalPhaseNativeReviewPackage.undecidedConditions(packet) shouldBe Some(conditions)

      val ids = Vector(condition, finding)
      val asked = Review.EvidenceItemsRequest(candidate.revision, "ordered-review:1", "AC-02", "checks:1", ids)
      val receipt = Review.Receipt(Some("openai"), Some("astra"), Json.obj(
        "ai.usage.input_tokens" -> "20".asJson, "ai.usage.output_tokens" -> "4".asJson))
      val first = Review.Outcome("context-request", "review-evidence-requested", Some(receipt))
      val original = GoalPhaseApiReview.nativeReviewPrompt(packet, limit).fold(size => fail(size.toString), _._1)
      def send(maximum: Int, retainsPrevious: Boolean = true, request: Review.EvidenceItemsRequest = asked) =
        Review.measuredItemsFollowup(first, request, prepared, original, maximum, retainsPrevious)

      val full = send(limit).fold(fail(_), identity)
      val supplied = resultText(rows(json(full.material)))
      supplied shouldBe originals.filter((id, _) => ids.contains(id))
      full.prompt should include (findingTail)
      full.prompt should include (conditionTail)
      GoalPhaseNativeReviewPackage.groupResultsSupplied(packet, Some(full.material)) shouldBe true
      GoalPhaseNativeReviewPackage.undecidedConditions(packet, Some(full.material)) shouldBe Some(Vector.empty)
      send(full.prompt.getBytes(UTF_8).length) shouldBe Right(full)
      val replay = send(limit, retainsPrevious = false).fold(fail(_), identity)
      replay.prompt should startWith (original + "\n")
      resultText(rows(json(replay.material))) shouldBe supplied

      val one = send(limit, request = asked.copy(evidence = Vector(finding))).fold(fail(_), identity)
      val partialLimit = one.prompt.getBytes(UTF_8).length + 1024
      val partial = send(partialLimit).fold(fail(_), identity)
      resultText(rows(json(partial.material))) shouldBe Map(finding -> longFinding)
      json(partial.material).hcursor.downField("evidence").get[Vector[String]]("notSuppliedBecauseTooLarge") shouldBe Right(Vector(condition))
      GoalPhaseNativeReviewPackage.groupResultsSupplied(packet, Some(partial.material)) shouldBe false
      GoalPhaseNativeReviewPackage.undecidedConditions(packet, Some(partial.material)) shouldBe Some(Vector("AC-02"))
      send(2048) shouldBe Left("followup-input-limit-exceeded")

      def admitted(request: Review.EvidenceItemsRequest) = GoalPhaseApiReview.reviewMissingItems(packet, Json.obj(
        "outcome" -> "insufficient-context".asJson, "summary" -> "Read the full results.".asJson,
        "findings" -> Json.arr(), "missingEvidence" -> request.asJson), asked.continuation, candidate.revision, asked.checksReceipt)
      admitted(asked) shouldBe Some(asked)
      admitted(asked.copy(candidate = "other-tree")) shouldBe None
      admitted(asked.copy(evidence = Vector("file:///etc/passwd"))) shouldBe None
      GoalPhaseBoundedContext.followupById(prepared.first, prepared.request, candidate.copy(revision = "other-tree"),
        ids, "", retained = true) shouldBe Left("crossed-context")
    }
  }

  "The v2 assignment evidence boundary" should {
    "send the exact v2 assignment and reject crossed response evidence" in {
      given ExecutionContext = ExecutionContext.create()
      var calls = 0
      var returnedFamily = "astra"
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = fail("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = fail("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          calls += 1
          req.metadata("ai.task.contract") shouldBe assignmentResolutionCapability
          val assignment = io.circe.parser.parse(req.metadata("ai.task.assignment")).toOption.get
          assignment shouldBe io.circe.Json.obj("family" -> io.circe.Json.fromString("astra"),
            "effort" -> io.circe.Json.fromString("medium"), "availability" -> io.circe.Json.fromString("unknown"))
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> assignmentResolutionCapability, "ai.task.selection_kind" -> "explicit",
            "ai.task.caller_family" -> returnedFamily, "ai.task.caller_family_source" -> "packaged",
            "ai.task.caller_family_revision" -> "textus-ai.model-families.v1", "ai.task.caller_model" -> "gpt-6.3-astra",
            "ai.task.caller_effort" -> "medium", "ai.task.caller_model_availability" -> "unknown")))
        }
      }
      resolveAssignmentC(runner, "explicit", "astra", "medium").isSuccess shouldBe true
      returnedFamily = "sol"
      resolveAssignmentC(runner, "explicit", "astra", "medium").isSuccess shouldBe false
      resolveAssignmentC(runner, "explicit", "invalid", "medium").isSuccess shouldBe false
      calls shouldBe 2
    }

    "distinguish explicit families from role-derived choices and refuse unavailable or crossed evidence" in {
      val metadata = Map(
        "ai.task.contract" -> assignmentResolutionCapability,
        "ai.task.selection_kind" -> "explicit",
        "ai.task.caller_family" -> "astra",
        "ai.task.caller_family_source" -> "home-conf",
        "ai.task.caller_family_revision" -> "textus-ai.model-families.v1",
        "ai.task.caller_model" -> "operator-astra",
        "ai.task.caller_effort" -> "medium",
        "ai.task.caller_model_availability" -> "unknown")
      assignmentResolution(metadata, "explicit", "astra", "medium").map(_.model) shouldBe Some("operator-astra")
      assignmentResolution(metadata, "explicit", "sol", "medium") shouldBe None
      assignmentResolution(metadata.updated("ai.task.caller_model_availability", "unavailable"),
        "explicit", "astra", "medium") shouldBe None
      val role = metadata.updated("ai.task.selection_kind", "role").updated("ai.task.caller_family", "terra")
      assignmentResolution(role, "role", "difficult", "medium").map(_.family) shouldBe Some("terra")
      assignmentResolution(role, "role", "hardest", "medium") shouldBe None
      assignmentResolution(role, "role", "difficult", "high") shouldBe None
    }
  }

  "The shared AI encoding boundary" should {
    "route a compact manifest by the original file WorkOrder size" in {
      Given("a candidate with an original WorkOrder larger than the inline and bounded limits")
      import GoalPhaseReviewRouteAdmission.{FileReference, FileScope, Request, Work}
      import GoalPhaseCoreReview.{Entry, Policy}
      val scope = FileScope("candidate", 3L * 1024 * 1024,
        Vector(FileReference("src/Example.scala", "source", false), FileReference("target/evidence.txt", "evidence", false)))
      val work = Work("fixture-session", "fixture-work", "fixture-candidate", "17")
      val classification = GoalPhaseCoreReview.reviewClassification(WorkflowAiThinkingPolicy.nativeReviewRouting(WorkKind.ReviewStep))
      val shape = Record.dataAuto("type" -> "object")

      When("the issued review is encoded by reference")
      val request = Request(work, "fixture-request", fileScope = Some(scope))
      val wire = GoalPhaseCoreReview.fileWorkOrderC(request, classification, "Review the issued files.", shape,
        Policy.VerifiedFree).TAKE
      val editableReview = request.copy(fileScope = Some(scope.copy(files = Vector(scope.files.head.copy(editable = true)))))
      val boundedWork = request.copy(fileScope = Some(scope.copy(originalWorkBytes = reviewMaximumBytes.toLong)))

      Then("only the file entry accepts the original large work, and the reference cannot grant review writes")
      wire.operationBytes shouldBe 3L * 1024 * 1024
      wire.largeBytes should be < 1024
      wire.entry(reviewMaximumBytes, None) shouldBe Some(Entry.Large)
      wire.entry(reviewMaximumBytes, Some(Entry.Bounded)) shouldBe None
      wire.contract(Entry.Large) shouldBe "textus-ai.claude-file-work-order.v2"
      GoalPhaseCoreReview.fileWorkOrderC(editableReview, classification, "Review the issued files.", shape,
        Policy.VerifiedFree).isSuccess shouldBe false
      GoalPhaseCoreReview.fileWorkOrderC(boundedWork, classification, "Review the issued files.", shape,
        Policy.VerifiedFree).isSuccess shouldBe false
    }

    "use the inclusive WorkOrder boundary without bypassing a lower configured limit" in {
      Given("an issued WorkOrder with a complete output shape")
      import GoalPhaseCoreReview.{Entry, Policy, reviewClassification, workOrderC}
      import GoalPhaseReviewRouteAdmission.{Request, Work}
      val request = Request(Work("fixture-session", "fixture-work", "fixture-candidate", "17"), "fixture-request")
      val routing = reviewClassification(WorkflowAiThinkingPolicy.nativeReviewRouting(WorkKind.ReviewPhase))
      val shape = Record.dataAuto("type" -> "object")
      def _wire_(prompt: String) =
        workOrderC(request, routing, prompt, Vector("AC-01"), "checks", shape, Policy.VerifiedFree).TAKE

      When("otherwise identical payloads differ by one UTF-8 byte around the WorkOrder boundary")
      val padding = reviewMaximumBytes - _wire_("").boundedBytes
      val exact = _wire_("a" * padding)
      val larger = _wire_("a" * (padding - 2) + "証")

      Then("the exact contract follows total bytes and a lower configured limit remains binding")
      exact.boundedBytes shouldBe 524288
      larger.boundedBytes shouldBe 524289
      exact.entry(reviewMaximumBytes, None) shouldBe Some(Entry.Bounded)
      exact.entry(reviewMaximumBytes - 1, None) shouldBe None
      larger.entry(reviewMaximumBytes, None) shouldBe Some(Entry.Large)
      larger.entry(reviewMaximumBytes, Some(Entry.Bounded)) shouldBe None
      exact.contract(Entry.Bounded) shouldBe "textus-ai.work-order-routing.v1"
      larger.contract(Entry.Large) shouldBe "textus-ai.claude-large-work-order.v1"
      workOrderC(request, routing, "evidence", Vector("AC-01"), "checks", shape, Policy.Default)
        .toOption shouldBe None
    }

    "route the exact encoded WorkOrder at the inclusive byte boundaries" in {
      Given("a review WorkOrder with an output shape and issued candidate")
      val request = GoalPhaseReviewRouteAdmission.Request(
        GoalPhaseReviewRouteAdmission.Work("fixture-session", "fixture-work", "fixture-candidate", "17"), "fixture-request")
      val routing = WorkflowAiThinkingPolicy.nativeReviewRouting(WorkKind.ReviewPhase)
      val schema = Record.dataAuto("type" -> "object")
      def _work_(prompt: String) = GoalPhaseCoreReview.wireC(request, routing, prompt, Vector("AC-01"), "checks", schema)
        .toOption.get
      val cap = reviewMaximumBytes
      val exact = _work_("a" * (cap - _work_("").boundedBytes))
      val crossed = _work_("a" * (cap - _work_("").boundedBytes - 2) + "証")

      When("the encoded WorkOrder fits at the boundary or gains one UTF-8 byte")
      exact.boundedBytes shouldBe cap
      crossed.boundedBytes shouldBe cap + 1

      Then("both routes use the same WorkOrder, and their exact limits cannot authorize a route switch during follow-up")
      exact.entry(cap, None) shouldBe Some(GoalPhaseCoreReview.Entry.Bounded)
      crossed.entry(cap, None) shouldBe Some(GoalPhaseCoreReview.Entry.Large)
      crossed.entry(cap, Some(GoalPhaseCoreReview.Entry.Bounded)) shouldBe None
      exact.entry(cap, Some(GoalPhaseCoreReview.Entry.Large)) shouldBe Some(GoalPhaseCoreReview.Entry.Large)
      exact.entry(cap - 1, None) shouldBe Some(GoalPhaseCoreReview.Entry.Large)
      val escaped = _work_("\"" * cap)
      escaped.largeBytes should be > escaped.boundedBytes
      escaped.entry(cap, None) shouldBe None
      io.circe.parser.parse(exact.text).toOption.get.hcursor.get[String]("candidateIdentity") shouldBe Right("fixture-candidate")
      io.circe.parser.parse(exact.text).toOption.get.hcursor.downField("outputShape").focus shouldBe Some(exact.shape)
    }

    "admit an external review effect once and keep the exact route through its evidence round" in {
      Given("an issued review and a store with unique admission keys")
      import GoalPhaseReviewRouteAdmission.{Continuation, Request, Store, Work, callback}
      val review = Work("fixture-session", "fixture-work", "fixture-tree", "17")
      val rows = scala.collection.mutable.Map.empty[String, Json]
      val store = new Store {
        def loadC(key: String): Consequence[Option[Json]] = Consequence.success(rows.get(key))
        def createC(key: String, record: Json): Consequence[Unit] = rows.synchronized {
          if (rows.contains(key)) Consequence.stateConflict("existing reservation")
          else {
            rows(key) = record
            Consequence.unit
          }
        }
      }
      var current = true
      val initial = Request(review, "fixture-request")
      def _admit_(request: Request, route: String, attempt: String): Json = Json.obj(
        "contract" -> Json.fromString("textus-ai.review-state-owner.v1"),
        "operation" -> Json.fromString("admit"), "request_id" -> Json.fromString(request.identity),
        "work_identity" -> Json.fromString(request.work.work), "candidate_identity" -> Json.fromString(request.work.candidate),
        "candidate_revision" -> Json.fromString(request.work.revision), "route" -> Json.fromString(route),
        "model" -> Json.fromString("fixture-model"), "attempt_id" -> Json.fromString(attempt),
        "evidence_continuation" -> request.continuation.fold(Json.Null)(value => Json.fromString(value.reference)))
      def _observe_(message: Json, disposition: String): Json = message.mapObject(_.add("operation", Json.fromString("observe"))
        .add("disposition", Json.fromString(disposition)).add("receipt", Json.Null))
      def _owner_(request: Request) = callback(request, store, () => Consequence.success(current))
      val a = _admit_(initial, "openai-daily", "attempt-a")
      val b = _admit_(initial, "openai-complimentary-monthly", "attempt-b")
      val owner = _owner_(initial)

      When("the same prepaid route is offered for free-only and prepaid-authorized work")
      val prepaid = _admit_(initial, "openai-prepaid-credit", "attempt-prepaid")
      val paid = initial.copy(work = review.copy(work = "paid-work"), allowPrepaid = true)
      val paidOwner = _owner_(paid)
      val paidAttempt = _admit_(paid, "openai-prepaid-credit", "attempt-paid")

      Then("only the authorized attempt is admitted and its observed failure prevents another external send")
      owner.apply(prepaid.noSpaces) shouldBe """{"admitted":false}"""
      owner.refusal shouldBe Some("callback-route")
      paidOwner.apply(paidAttempt.noSpaces) shouldBe """{"admitted":true}"""
      paidOwner.apply(_observe_(paidAttempt, "failed").noSpaces) shouldBe """{"recorded":true}"""
      paidOwner.apply(_admit_(paid, "claude-cli", "attempt-after-paid").noSpaces) shouldBe """{"admitted":false}"""

      When("one candidate is denied before send and the next requests evidence")
      GoalPhaseReviewRouteAdmission.confirmedNotStarted(initial, store) shouldBe true
      owner.apply(a.noSpaces) shouldBe """{"admitted":true}"""
      GoalPhaseReviewRouteAdmission.confirmedNotStarted(initial, store) shouldBe false
      owner.apply(a.noSpaces) shouldBe """{"admitted":false}"""
      owner.apply(b.noSpaces) shouldBe """{"admitted":false}"""
      owner.apply(_observe_(a, "not-started").noSpaces) shouldBe """{"recorded":true}"""
      GoalPhaseReviewRouteAdmission.confirmedNotStarted(initial, store) shouldBe true
      owner.apply(_admit_(initial, "openai-complimentary-monthly", "attempt-a").noSpaces) shouldBe
        """{"admitted":false}"""
      owner.apply(b.noSpaces) shouldBe """{"admitted":true}"""
      owner.apply(_observe_(b, "needs-evidence").noSpaces) shouldBe """{"recorded":true}"""

      Then("only the issued continuation on the same route is admitted and a late receipt does not release it")
      val next = Request(review, "fixture-followup", Some(Continuation(initial.identity, "attempt-b",
        "openai-complimentary-monthly", "fixture-model", "fixture-evidence")))
      val followup = _owner_(next)
      val sameRoute = _admit_(next, "openai-complimentary-monthly", "attempt-c")
      val crossed = next.copy(continuation = next.continuation.map(_.copy(route = "claude-cli")))
      _owner_(crossed).apply(_admit_(crossed, "claude-cli", "attempt-c").noSpaces) shouldBe """{"admitted":false}"""
      followup.apply(_admit_(next, "claude-cli", "attempt-crossed").noSpaces) shouldBe """{"admitted":false}"""
      followup.apply(sameRoute.mapObject(_.add("candidate_revision", Json.fromString("18"))).noSpaces) shouldBe
        """{"admitted":false}"""
      current = false
      followup.refusal shouldBe Some("callback-candidate-revision")
      followup.apply(sameRoute.noSpaces) shouldBe """{"admitted":false}"""
      followup.refusal shouldBe Some("current-work-revision")
      current = true
      followup.apply(sameRoute.noSpaces) shouldBe """{"admitted":true}"""
      followup.apply(_observe_(sameRoute, "uncertain").noSpaces) shouldBe """{"recorded":true}"""
      current = false
      followup.apply(_observe_(sameRoute, "completed").noSpaces) shouldBe """{"recorded":true}"""
      current = true
      followup.apply(_admit_(next, "openai-complimentary-monthly", "attempt-d").noSpaces) shouldBe """{"admitted":false}"""

      val local = initial.copy(work = review.copy(work = "local-work"))
      val localAttempt = _admit_(local, "local-ollama", "local-original")
      val localOwner = _owner_(local)
      localOwner.apply(localAttempt.noSpaces) shouldBe """{"admitted":true}"""
      localOwner.apply(_observe_(localAttempt, "needs-evidence").noSpaces) shouldBe """{"recorded":true}"""
      val localNext = local.copy(continuation = Some(Continuation(local.identity, "local-original", "local-ollama",
        "fixture-model", "local-evidence")))
      GoalPhaseReviewRouteAdmission.effectC(localNext, store).TAKE shouldBe None
      val continued = _admit_(localNext, "local-ollama", "local-followup")
      _owner_(localNext).apply(continued.noSpaces) shouldBe """{"admitted":true}"""
      _owner_(localNext).apply(_observe_(continued, "failed").noSpaces) shouldBe """{"recorded":true}"""
      GoalPhaseReviewRouteAdmission.effectC(local, store).TAKE.map(_.attempt) shouldBe Some("local-original")
      GoalPhaseReviewRouteAdmission.effectC(localNext, store).TAKE.map(_.attempt) shouldBe Some("local-followup")
      localOwner.apply(_admit_(local, "openai-daily", "attempt-forbidden").noSpaces) shouldBe """{"admitted":false}"""

      val fallback = initial.copy(work = review.copy(work = "initial-local-failure"))
      val failedLocal = _admit_(fallback, "local-ollama", "attempt-local-failed")
      val fallbackOwner = _owner_(fallback)
      fallbackOwner.apply(failedLocal.noSpaces) shouldBe """{"admitted":true}"""
      fallbackOwner.apply(_observe_(failedLocal, "failed").noSpaces) shouldBe """{"recorded":true}"""
      fallbackOwner.apply(_admit_(fallback, "openai-daily", "attempt-after-local-failed").noSpaces) shouldBe """{"admitted":true}"""
    }

    "send the issued review purpose and matching class on the original request and its continuation" in {
      Given("independent Step, focused, and Phase review requests for the same candidate")
      import WorkflowAiThinkingPolicy.{ExecutionClass, ReviewPurpose, ReviewRouting, nativeReviewRouting, reviewRouting}
      given ExecutionContext = ExecutionContext.create()
      val initial = GenericWork(scope.copy(kind = WorkKind.ReviewStep, purpose = "Check the issued implementation"),
        "continuation:classified", Record.dataAuto("type" -> "object"), None, "standard-work", 1000L, 0L, 1024, 4096,
        phaseRoutingCapability = Some(phaseRoutingCapability), workKind = Some(WorkKind.IndependentReview))
      val cases = Vector(
        nativeReviewRouting(WorkKind.ReviewStep) -> ("implementation", "standard-work"),
        reviewRouting(ReviewPurpose.FocusedRereview) -> ("focused-rereview", "standard-work"),
        nativeReviewRouting(WorkKind.ReviewPhase, Some("standard-work")) -> ("integration", "advanced-thinking"),
        nativeReviewRouting(WorkKind.ReviewStep, Some("deep-thinking")) -> ("implementation", "deep-thinking"))
      var wires = Vector.empty[io.circe.HCursor]
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = fail("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = fail("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val wire = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          wires :+= wire
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> wire.get[String]("id").toOption.get,
            "ai.task.thinking_model" -> "independent-technical-review", "ai.task.disposition" -> "unavailable",
            "ai.task.reason" -> "fixture")))
        }
      }

      When("the selected runner receives the classified work and a fresh exchange of that same work")
      cases.foreach { (routing, _) =>
        val work = initial.withReviewRouting(routing, supported = true)
        Vector(work, work.again("classified:correction")).foreach { next =>
          next.scope.purpose shouldBe initial.scope.purpose
          val intent = _retained_work_c(next, Some(ThinkingModel.IndependentTechnicalReview)).toOption.get
          dispatchC(runner, intent, () => InputPayload.fromWireC("fixture")).isSuccess shouldBe true
        }
      }
      val legacy = initial.withReviewRouting(cases.head._1, supported = false)
      val legacyintent = _retained_work_c(legacy, Some(ThinkingModel.IndependentTechnicalReview)).toOption.get
      dispatchC(runner, legacyintent, () => InputPayload.fromWireC("fixture")).isSuccess shouldBe true

      Then("the wire preserves independent review and the same class twice without a Claude selection flag")
      wires.init.zip(cases.flatMap(value => Vector(value._2, value._2))).foreach { (wire, expected) =>
        wire.get[String]("workKind") shouldBe Right("independent-review")
        wire.get[String]("workPurpose") shouldBe Right(expected._1)
        wire.get[String]("executionClass") shouldBe Right(expected._2)
        wire.get[String]("reasoning") shouldBe Right(expected._2)
        wire.get[Boolean]("independenceRequired") shouldBe Right(true)
        wire.downField("claudeAllowed").focus shouldBe None
      }
      wires.last.downField("workPurpose").focus shouldBe None
      wires.last.downField("claudeAllowed").focus shouldBe None
      cases.head._1.forIntegration.executionClass shouldBe ExecutionClass.AdvancedThinking
      cases.last._1.forIntegration.executionClass shouldBe ExecutionClass.DeepThinking
      val invalid = initial.withReviewRouting(ReviewRouting(ReviewPurpose.Integration, ExecutionClass.StandardWork), supported = true)
      _retained_work_c(invalid, Some(ThinkingModel.IndependentTechnicalReview)).isSuccess shouldBe false
    }

    "bind the explicit verified-free policy to the producer response" in {
      given ExecutionContext = ExecutionContext.create()
      val request = GenericWork(scope, "continuation:free", Record.dataAuto("type" -> "object"), None,
        "standard-work", 1000L, 0L, 1024, 4096, phaseRoutingCapability = Some(phaseRoutingCapability),
        workKind = Some(WorkKind.IndependentReview), verifiedFreeOnly = true)
      _retained_work_c(request, None).isSuccess shouldBe false
      val intent = _retained_work_c(request, Some(ThinkingModel.IndependentTechnicalReview)).toOption.get
      var policy: Option[String] = Some("verified-free-v1")
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = fail("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = fail("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val wire = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          wire.get[String]("routingPolicy").toOption shouldBe Some("verified-free-v1")
          val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> scope.identity,
            "ai.task.thinking_model" -> "independent-technical-review", "ai.task.disposition" -> "unavailable",
            "ai.task.reason" -> "fixture") ++ policy.map("ai.task.routing_policy" -> _)
          Consequence.success(AiRecordResponse(Record.empty, None, metadata))
        }
      }
      dispatchC(runner, intent, () => InputPayload.fromWireC("fixture")).isSuccess shouldBe true
      policy = None
      dispatchC(runner, intent, () => InputPayload.fromWireC("fixture")).isSuccess shouldBe false
      policy = Some("default")
      dispatchC(runner, intent, () => InputPayload.fromWireC("fixture")).isSuccess shouldBe false
    }

    "pin an explicit diagnostic route without enabling a caller or rewriting the supplied prompt" in {
      Given("a structured program repair diagnostic pinned to the ten-million-token daily group")
      given ExecutionContext = ExecutionContext.create()
      val target = AiRecordDiagnosticService.Target.DailyTenMillion
      val scope = Scope("diagnostic:1", WorkKind.ProgramRepair, "Fixture", None,
        Vector.empty, Vector.empty, "sm-workflow.ai-record-diagnostic.v1")
      val nullable = Record.dataAuto("anyOf" -> Vector(Record.dataAuto("type" -> "string"), Record.dataAuto("type" -> "null")))
      val schema = Record.dataAuto("type" -> "object", "properties" -> Record.dataAuto("edit_id" -> nullable),
        "required" -> Vector("edit_id"), "additionalProperties" -> false)
      val work = GenericWork(scope, scope.identity, schema, None, "standard-work", 1000L, 0L, 1024, 4096,
        requiredCapabilities = Vector("structured-record"), phaseRoutingCapability = Some(phaseRoutingCapability),
        workKind = Some(WorkKind.ProgramRepair))
      _retained_work_c(work, Some(ThinkingModel.BoundedSourceCorrection)).isSuccess shouldBe false
      val intent = _retained_work_c(work, Some(ThinkingModel.BoundedSourceCorrection), diagnostic = true).toOption.get
      val prompt = "Use edit S1 exactly.\n診断"
      val payload = InputPayload.fromWireC(prompt).toOption.get
      var echo = true
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = fail("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = fail("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val wire = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          wire.get[String]("diagnosticTarget").toOption shouldBe Some("api-daily-10m")
          wire.get[Boolean]("callerEligible").toOption shouldBe Some(false)
          wire.get[String]("workKind").toOption shouldBe Some("program-repair")
          val supplier = req.properties.head.value.asInstanceOf[java.util.function.Supplier[?]]
          supplier.get() shouldBe Consequence.success(prompt)
          val meta = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> scope.identity,
            "ai.task.disposition" -> "unavailable", "ai.task.reason" -> "fixture unavailable",
            "ai.task.thinking_model" -> "bounded-source-correction")
          Consequence.success(AiRecordResponse(Record.empty, None,
            if (echo) meta.updated("ai.task.diagnostic_target", target.wire) else meta))
        }
      }
      When("the configured runner declines without selecting a substitute")
      val refused = diagnosticRecordC(runner, intent, payload, target)
      Then("the returned disposition is bound to the exact requested diagnostic target")
      refused.toOption.get.disposition shouldBe Disposition.Unavailable
      echo = false
      diagnosticRecordC(runner, intent, payload, target).isSuccess shouldBe false
    }

    "require a live provider-routing runner before advancing an explicitly routed workflow" in {
      import org.goldenport.cncf.action.{CommandAction, ProcedureActionCall}
      import org.goldenport.cncf.component.ComponentInstanceId
      import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
      import org.goldenport.cncf.spi.ai.runner.AiRunnerSocketSet
      import org.goldenport.protocol.Request
      import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
      import org.goldenport.protocol.spec

      val id = SmWorkflowComponent.componentId
      val descriptor = ComponentDescriptor(name = Some(id.name), componentName = Some(id.name),
        version = Some("0.1.0"), schemaVersion = Some(3), componentId = Some(id))
      def host(values: Map[String, ConfigurationValue]) =
        RuntimeBindingAdmissionFixture.admit(Subsystem(name = "configured-ai-routing", version = None,
          configuration = ResolvedConfiguration(Configuration(values + ("textus.assembly.descriptor" ->
            ConfigurationValue.StringValue("/fixture/stale-assembly.yaml"))), ConfigurationTrace.empty),
          aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
      var advanced = 0
      val declared = SmWorkflowComponent.GoalPhaseServiceService
      val advance = new spec.OperationDefinition {
        val specification = declared.AdvanceGoalPhaseOperation.specification
        def createOperationRequest(incoming: Request): Consequence[OperationRequest] =
          Consequence.success(new CommandAction {
            val request = incoming
            def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
              val core = c
              def execute(): Consequence[OperationResponse] = {
                advanced += 1
                Consequence.success(OperationResponse.RecordResponse(Record.empty))
              }
            }
          })
      }
      val service = NativeWorkflowCompactResponse.bind(NativeWorkflowDescriptionMetadata.service(declared,
        spec.OperationDefinitionGroup(cats.data.NonEmptyVector.one(advance))))
      val factory = new SmWorkflowConfiguredComponentFactory(Vector(ThreeWorkflowRuntimeParameters.aiRoutingPolicy), Vector.empty,
        (_, _, _) => Consequence.success(Vector(service)))
      def configured(values: Map[String, ConfigurationValue]) =
        factory.primaryFactory.createPrimaryC(ComponentCreate(host(values), ComponentOrigin.Builtin,
          Vector(descriptor))).toOption.get
      val component = configured(Map("textus.ai.profile" -> ConfigurationValue.StringValue("mini-full")))
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          fail("Routing admission must not invoke inference")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          fail("Routing admission must not invoke inference")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
          fail("Routing admission must not invoke inference")
      }
      val metadata = SpiMemberMetadata("ai-runner", "AiRuntime", ComponentInstanceId("org.simplemodeling.textus.AiRuntime", "fixture"),
        capabilities = Set("textus-ai.generic-dispatch.v1", phaseRoutingCapability), isDefault = true)
      val legacy = component.port.get[AiRunnerSocketSet].get
      val providerRouting = component.port.get[ProviderRoutingSocket].get
      legacy.installSpiMembers(Vector(ResolvedSpiMember(runner, metadata)))
      val request = Request.of(component = id.name, service = declared.name, operation = "advanceGoalPhase")
      val command = service.operations.operations.head.createOperationRequest(request).toOption.get.asInstanceOf[CommandAction]
      val core = ActionCall.Core(command, ExecutionContext.create(), Some(component), None)
      def execute() = command.createCall(core).asInstanceOf[ProcedureActionCall].execute()
      execute() match {
        case Consequence.Failure(conclusion) =>
          conclusion.display should include ("mini-full")
          conclusion.display should include (phaseRoutingCapability)
          conclusion.display should include ("/fixture/stale-assembly.yaml")
        case _ => fail("A capability declaration alone must not start a workflow")
      }
      advanced shouldBe 0
      providerRouting.installSpiMembers(Vector(ResolvedSpiMember(runner, metadata.copy(
        contract = phaseRoutingCapability, capabilities = Set("textus-ai.generic-dispatch.v1")))))
      execute().isSuccess shouldBe false
      advanced shouldBe 0
      providerRouting.installSpiMembers(Vector(ResolvedSpiMember(runner, metadata.copy(contract = phaseRoutingCapability))))
      selectTypedRunner(core).toOption shouldBe Some(runner -> true)
      execute().isSuccess shouldBe true
      advanced shouldBe 1
      val malformed = configured(Map("textus.ai.bounded-task" -> ConfigurationValue.ObjectValue(
        Map("provider-routing" -> ConfigurationValue.ObjectValue(Map.empty)))))
      command.createCall(core.copy(component = Some(malformed))).asInstanceOf[ProcedureActionCall].execute()
        .isSuccess shouldBe false
      advanced shouldBe 1

      // Use the production caller-selection socket, including its capability
      // filter and the assembly's declaration, rather than invoking the runner directly.
      import org.goldenport.cncf.subsystem.{GenericSubsystemComponentBinding, GenericSubsystemDescriptor}
      val caller = component.port.get[CodexCallerSelectionSocket].get
      val subsystem = component.subsystem.get
      assignmentRunnerC(core).toOption shouldBe Some(None)
      subsystem.withDescriptor(GenericSubsystemDescriptor(java.nio.file.Paths.get("/fixture/assembly.yaml"),
        "configured-ai-routing", componentBindings = Vector(GenericSubsystemComponentBinding(
          "org.simplemodeling.textus.AiRuntime", capabilities = Vector(assignmentResolutionCapability)))))
      val preference = WorkflowCodexLaunch.resolve(None, None, None, Some("high"))
      val fallback = Decision("codex", "difficult", "legacy-model", "medium", "fixture",
        codexLaunch = Some(preference))
      assignmentRunnerC(core).isSuccess shouldBe false
      resolveFreshCallerC(core, scope, fallback).isSuccess shouldBe false
      val explicit = fallback.copy(codexLaunch = Some(WorkflowCodexLaunch.resolve(
        Some("operator-model"), Some("low"), None, None)))
      resolveFreshCallerC(core, scope, explicit).toOption shouldBe Some(explicit)
      var received = Vector.empty[io.circe.Json]
      val assignmentProvider = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = fail("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = fail("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val request = io.circe.parser.parse(req.metadata("ai.task.assignment")).toOption.get
          received :+= request
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> assignmentResolutionCapability, "ai.task.selection_kind" -> "role",
            "ai.task.caller_family" -> "terra", "ai.task.caller_family_source" -> "packaged",
            "ai.task.caller_family_revision" -> "textus-ai.model-families.v1",
            "ai.task.caller_model" -> "gpt-6.1-terra", "ai.task.caller_effort" -> "high",
            "ai.task.caller_model_availability" -> "unknown")))
        }
      }
      caller.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](assignmentProvider,
        metadata.copy(contract = "textus-ai.codex-caller-selection.v1",
          capabilities = Set(assignmentResolutionCapability)))))
      val selected = resolveFreshCallerC(core, scope, fallback).toOption.get
      selected.model shouldBe "gpt-6.1-terra"
      selected.effort shouldBe "high"
      selected.familySelection.flatMap(_.selectionKind) shouldBe Some("role")
      received.size shouldBe 1
      received.head.hcursor.get[String]("role").toOption shouldBe Some("difficult")
      received.head.hcursor.get[String]("effort").toOption shouldBe Some("high")
      io.circe.Encoder[Decision].apply(selected).as[Decision].toOption shouldBe Some(selected)
      resolveFreshCallerC(core, scope, explicit).toOption shouldBe Some(explicit)
      received.size shouldBe 1
    }

    "decode and retain the existing wire name for a typed work scope" in {
      val codec = summon[io.circe.Codec.AsObject[Scope]]
      val wire = codec(scope)
      wire.hcursor.get[String]("kind") shouldBe Right("ReviewStep")
      codec.decodeJson(wire).map(_.kind) shouldBe Right(WorkKind.ReviewStep)
      codec.decodeJson(wire.mapObject(_.add("kind", io.circe.Json.fromString("UnregisteredReview")))).isLeft shouldBe true
    }

    "select the abstract model from the workflow definitions for the current kind" in {
      val key = WorkflowAiThinkingPolicy._declaration
      ThreeWorkflowRuntimeParameters.declarations should contain(key)
      val request = GenericWork(scope, "continuation:1", Record.dataAuto("type" -> "object"), None,
        "high", 60000L, 0L, 4096, reviewMaximumBytes, workKind = Some(WorkKind.IndependentReview))
      val factory = new SmWorkflowConfiguredComponentFactory(Vector(key), Vector.empty,
        (_, _, _) => Consequence.success(Vector(SmWorkflowComponent.GoalPhaseStepReviewServiceService)))
      val id = SmWorkflowComponent.componentId
      val descriptor = ComponentDescriptor(name = Some(id.name), componentName = Some(id.name),
        version = Some("0.1.0"), schemaVersion = Some(3), componentId = Some(id))
      def _select_(values: Map[String, ConfigurationValue], work: GenericWork = request) = {
        val subsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "ai-thinking-policy", version = None,
          configuration = ResolvedConfiguration(Configuration(values), ConfigurationTrace.empty),
          aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
        factory.primaryFactory.createPrimaryC(ComponentCreate(subsystem, ComponentOrigin.Builtin, Vector(descriptor)))
          .flatMap(component => WorkflowAiThinkingPolicy._select_c(
            ActionCall.Core(null, ExecutionContext.create(), Some(component), None), work))
      }
      def _binding_(specific: String) = Map(key.name -> ConfigurationValue.ObjectValue(Map(
        "ReviewStep" -> ConfigurationValue.StringValue(specific),
        "independent-review" -> ConfigurationValue.StringValue("standard-thinking"))))
      _select_(_binding_("independent-technical-review")).toOption.flatten shouldBe Some(ThinkingModel.IndependentTechnicalReview)
      _select_(_binding_("strategic-design")).toOption.flatten shouldBe Some(ThinkingModel.StrategicDesign)
      val phase = request.copy(scope = scope.copy(kind = WorkKind.ReviewPhase))
      _select_(_binding_("independent-technical-review"), phase).toOption.flatten shouldBe Some(ThinkingModel.StandardThinking)
      _select_(Map.empty).toOption.flatten shouldBe Some(ThinkingModel.IndependentTechnicalReview)
      WorkKind.values.foreach { kind =>
        _select_(Map.empty, request.copy(scope = scope.copy(kind = kind))).toOption.flatten shouldBe
          Some(WorkflowAiThinkingPolicy.standardModel(kind))
      }
      _select_(_binding_("unknown-model")).isSuccess shouldBe false
      _select_(_binding_("independent-technical-review"), phase.copy(workKind = None)).isSuccess shouldBe false

      // An explicit but incomplete mapping fails before producer or lazy input is touched.
      val subsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "ai-thinking-missing", version = None,
        configuration = ResolvedConfiguration(Configuration(Map(key.name -> ConfigurationValue.ObjectValue(Map(
          "classification" -> ConfigurationValue.StringValue("lightweight-thinking"))))), ConfigurationTrace.empty),
        aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
      val component = factory.primaryFactory.createPrimaryC(ComponentCreate(subsystem, ComponentOrigin.Builtin, Vector(descriptor))).toOption.get
      val core = ActionCall.Core(null, ExecutionContext.create(), Some(component), None)
      var invoked = false
      var encoded = false
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          invoked = true
          Consequence.operationInvalid("unexpected producer invocation")
        }
      }
      val kinds = Vector(WorkKind.ReviewStep, WorkKind.ImplementStep, WorkKind.TriageStep, WorkKind.RepairStep)
      kinds.foreach { kind =>
        val fresh = request.copy(scope = scope.copy(kind = kind))
        dispatchRetainedC(runner, fresh, () => { encoded = true; Consequence.success("body") }, core)(using core.executionContext).isSuccess shouldBe false
        val caller = Decision("codex", "ordinary", "model", "medium", "authorized")
        resolveCallerLocalC(core, fresh, caller)(_ => true).isSuccess shouldBe false
      }
      invoked shouldBe false
      encoded shouldBe false

      val standardSubsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "ai-thinking-standard", version = None,
        configuration = ResolvedConfiguration(Configuration(Map.empty), ConfigurationTrace.empty),
        aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
      val standardComponent = factory.primaryFactory.createPrimaryC(ComponentCreate(standardSubsystem, ComponentOrigin.Builtin, Vector(descriptor))).toOption.get
      val standardCore = ActionCall.Core(null, ExecutionContext.create(), Some(standardComponent), None)
      var observed = Vector.empty[String]
      var observedKinds = Vector.empty[Option[String]]
      var observedAccess = Vector.empty[Option[String]]
      val typedRunner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val fields = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          val model = fields.get[String]("thinkingModel").toOption.get
          observed :+= model
          observedKinds :+= fields.get[String]("workKind").toOption
          observedAccess :+= fields.get[String]("contextAccess").toOption
          fields.downField("requestedModel").focus shouldBe None
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> scope.identity,
            "ai.task.thinking_model" -> model, "ai.task.disposition" -> "unavailable", "ai.task.reason" -> "fixture")))
        }
      }
      kinds.foreach { kind =>
        val fresh = request.copy(scope = scope.copy(kind = kind), phaseRoutingCapability = Some(phaseRoutingCapability))
        dispatchRetainedC(typedRunner, fresh, () => { encoded = true; Consequence.success("body") }, standardCore)(using standardCore.executionContext).isSuccess shouldBe true
      }
      observed shouldBe kinds.map(WorkflowAiThinkingPolicy.standardModel(_).wire)
      encoded shouldBe false

      // The executor decision uses the issued role, independently of the
      // designer's concrete preference. Exercise the same typed selection and
      // caller-local wire as the ordinary implementation dispatch.
      val implementationScope = scope.copy(kind = WorkKind.ImplementStep)
      val difficult = capture.copy(role = "difficult", candidates = GoalPhaseDispatchPolicy.chain("difficult"))
      val executorPolicies = Vector(capture, difficult)
      val implementationRequests = executorPolicies.map { policy =>
        val thinkingScope = implementationThinkingScope(implementationScope, policy)
        val caller = standardDecision(policy).get
        GenericWork(thinkingScope, "continuation:implementation", Record.dataAuto("type" -> "object"),
          Some(Route("codex", caller.model, caller.effort)), "standard-work", 60000L, 0L, 4096,
          reviewMaximumBytes, requestedModel = Some("designer-preference"), contextAccess = "caller-local",
          phaseRoutingCapability = Some(phaseRoutingCapability), workKind = Some(WorkKind.Implementation))
      }
      val selectedModels = implementationRequests.map(work =>
        WorkflowAiThinkingPolicy._select_c(standardCore, work).toOption.flatten.get)
      selectedModels shouldBe Vector(ThinkingModel.StandardThinking, ThinkingModel.StrategicDesign)
      implementationRequests.foreach { work =>
        dispatchRetainedC(typedRunner, work, () => { encoded = true; Consequence.success("private") },
          standardCore)(using standardCore.executionContext).isSuccess shouldBe true
      }
      observed.takeRight(2) shouldBe selectedModels.map(_.wire)
      observedKinds.takeRight(2) shouldBe Vector(Some("implementation"), Some("implementation"))
      observedAccess.takeRight(2) shouldBe Vector(Some("caller-local"), Some("caller-local"))
      encoded shouldBe false
      executorPolicies.zip(implementationRequests).foreach { (policy, request) =>
        val caller = standardDecision(policy).get
        val noRunner = resolveCallerLocalC(standardCore, request, caller)(decisionValid(policy, _)).toOption.get
        noRunner.decision shouldBe caller
        noRunner.detail should include ("unavailable")
        resolveCallerLocalC(standardCore, request, caller)(_ => false).isSuccess shouldBe false
      }
    }

    "retain and validate model-family evidence without re-resolving historical choices" in {
      val facts = Map(
        "ai.task.caller_family_capability" -> "textus-ai.codex-model-family-resolution.v1",
        "ai.task.caller_family" -> "sol", "ai.task.caller_family_source" -> "home-conf",
        "ai.task.caller_family_revision" -> "textus-ai.model-families.v1",
        "ai.task.caller_model_availability" -> "available")
      val selected = familySelection(facts, "difficult").get
      familySelection(facts, "sol-medium") shouldBe Some(selected)
      familySelection(facts, "hardest") shouldBe Some(selected)
      familySelection(facts, "ordinary") shouldBe None
      familySelection(facts.updated("ai.task.caller_model_availability", "unavailable"), "difficult") shouldBe None
      familySelection(facts - "ai.task.caller_family_source", "difficult") shouldBe None
      val original = Decision("codex", "difficult", "operator-sol", "high", "retained",
        familySelection = Some(selected))
      val saved = io.circe.Encoder[Decision].apply(original)
      saved.as[Decision].toOption shouldBe Some(original)
      val v2 = FamilySelection(assignmentResolutionCapability, "terra", "packaged",
        "textus-ai.model-families.v1", "unknown", Some("role"))
      val current = original.copy(model = "gpt-6.1-terra", reason = "Textus AI resolved the issued Codex role",
        source = Some(DecisionSource.TextusAi), familySelection = Some(v2))
      val difficult = capture.copy(role = "difficult", candidates = GoalPhaseDispatchPolicy.chain("difficult"))
      decisionValid(difficult, current) shouldBe true
      val typed = current.copy(reason = "explanation changed", roleResolution = Some("resolved-role"))
      roleResolved(typed) shouldBe true
      decisionValid(difficult, typed) shouldBe true
      io.circe.Encoder[Decision].apply(typed).as[Decision].toOption shouldBe Some(typed)
      decisionValid(difficult, typed.copy(roleResolution = Some("invalid"))) shouldBe false
      val snake = io.circe.Encoder[Decision].apply(typed).mapObject(obj =>
        obj.remove("roleResolution").add("role_resolution", io.circe.Json.fromString("resolved-role")))
      snake.as[Decision].toOption shouldBe Some(typed)
      snake.mapObject(_.add("roleResolution", io.circe.Json.fromString("conflict"))).as[Decision].isLeft shouldBe true
      io.circe.Encoder[Decision].apply(current).as[Decision].toOption shouldBe Some(current)
      decisionValid(difficult, current.copy(familySelection = Some(v2.copy(family = "sol")))) shouldBe false
      decisionValid(difficult, current.copy(familySelection = Some(v2.copy(selectionKind = Some("explicit"))))) shouldBe true
      io.circe.Encoder[Decision].apply(original).hcursor.downField("familySelection").downField("selectionKind").focus shouldBe None
      val legacy = original.copy(familySelection = None)
      io.circe.Encoder[Decision].apply(legacy).as[Decision].toOption shouldBe Some(legacy)
    }

    "send the abstract model and retain the caller resolved by Textus AI" in {
      Given("an abstract independent review, issued work class, and stored legacy model values")
      given ExecutionContext = ExecutionContext.create()
      val old = GenericWork(scope, "continuation:1", Record.dataAuto("type" -> "object"),
        Some(Route("codex", "previous-release", "medium")), "simple-thinking", 60000L, 0L, 4096,
        reviewMaximumBytes, requestedModel = Some("previous-api-release"))
      val abstractModel = ThinkingModel.IndependentTechnicalReview
      val typed = _retained_work_c(old, Some(abstractModel)).toOption.get
      val oversized = old.copy(scope = scope.copy(identity = "a" * (WorkflowAiId.MAX_UTF8_BYTES + 1)))
      _retained_work_c(oversized, Some(abstractModel)).isSuccess shouldBe false
      val requestid: WorkflowAiId = typed.requestId
      requestid.value shouldBe "work:1"
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val request = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          request.get[String]("thinkingModel").toOption shouldBe Some("independent-technical-review")
          request.get[String]("reasoning").toOption shouldBe Some("simple-thinking")
          request.get[Long]("maxLatencyMillis").toOption shouldBe Some(60000L)
          request.get[Long]("budgetMicrounits").toOption shouldBe Some(0L)
          request.get[Int]("maxOutputCharacters").toOption shouldBe Some(4096)
          request.get[Int]("maxInputBytes").toOption shouldBe Some(reviewMaximumBytes)
          request.downField("requestedModel").focus shouldBe None
          request.downField("callerModel").focus shouldBe None
          request.downField("callerEffort").focus shouldBe None
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> scope.identity,
            "ai.task.thinking_model" -> "independent-technical-review", "ai.task.disposition" -> "caller-execution",
            "ai.task.reason" -> "caller-local", "ai.task.caller_model" -> "current-textus-binding",
            "ai.task.caller_effort" -> "high")))
        }
      }
      When("the existing typed runner chooses the caller for this request")
      val returned = dispatchC(runner, typed, () => fail("Caller selection does not encode API input")).toOption.get
      Then("the issued work class and the current caller are retained")
      returned.caller.map(_.model.wire) shouldBe Some("current-textus-binding")
    }

    "never materialize caller-local content even if a producer requests the encoder" in {
      given ExecutionContext = ExecutionContext.create()
      val local = GenericWork(scope.copy(kind = WorkKind.ImplementStep), "continuation:local",
        Record.dataAuto("type" -> "object"), Some(Route("codex", "current-model", "high")),
        "standard-work", 60000L, 0L, 4096, reviewMaximumBytes, contextAccess = "caller-local",
        phaseRoutingCapability = Some(phaseRoutingCapability), workKind = Some(WorkKind.Implementation))
      var encoded = false
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          val fields = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          fields.get[String]("contextAccess") shouldBe Right("caller-local")
          fields.get[String]("workKind") shouldBe Right("implementation")
          val supplier = req.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
            .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
          supplier.get().isSuccess shouldBe false
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> scope.identity,
            "ai.task.disposition" -> "caller-execution", "ai.task.reason" -> "caller-local",
            "ai.task.caller_model" -> "current-model", "ai.task.caller_effort" -> "high")))
        }
      }
      val result = dispatchRetainedC(runner, local, () => { encoded = true; Consequence.success("private") })
      result.toOption.map(_.disposition) shouldBe Some(Disposition.CallerExecution)
      encoded shouldBe false
    }

    "bind the generic ABI, retain an API uncertainty and leave encoding lazy for a caller decision" in {
      val execution = ExecutionContext.create()
      val selected = Route("codex", "gpt-6.1-sol", "high")
      val task = GenericWork(scope, "continuation:1", Record.dataAuto("type" -> "object"), Some(selected), "high",
        60000L, 0L, 4096, reviewMaximumBytes, requestedModel = Some("gpt-6-astra"))
      var encoded = 0
      var requests = Vector.empty[AiRecordRequest]
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          requests :+= req
          val fields = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          fields.get[String]("id").toOption shouldBe Some(scope.identity)
          fields.get[String]("workIdentity").toOption shouldBe Some("continuation:1")
          fields.get[String]("resultIdentity").toOption shouldBe Some(scope.resultType)
          fields.get[Long]("budgetMicrounits").toOption shouldBe Some(0L)
          req.metadata.keySet shouldBe Set("ai.task.contract", "ai.task.generic")
          req.properties.count(_.name == "textus-ai.generic-dispatch.encoder") shouldBe 1
          Consequence.success(AiRecordResponse(Record.empty, None, Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> scope.identity,
            "ai.task.disposition" -> "caller-execution", "ai.task.api_disposition" -> "api-uncertain",
            "ai.task.api_result" -> io.circe.Json.obj(
              "schema_version" -> io.circe.Json.fromString("textus-ai.api-observation.v1"),
              "request_id" -> io.circe.Json.fromString(scope.identity),
              "work_identity" -> io.circe.Json.fromString("continuation:1"),
              "result_identity" -> io.circe.Json.fromString(scope.resultType),
              "disposition" -> io.circe.Json.fromString("api-uncertain"),
              "reason" -> io.circe.Json.fromString("outcome unknown")).noSpaces,
            "ai.task.reason" -> "outcome unknown", "ai.task.caller_model" -> selected.model,
            "ai.task.caller_effort" -> selected.effort, "ai.usage.reservation_basis" -> "verified-daily-reservation",
            "ai.usage.input_tokens" -> "19")))
        }
      }
      val result = dispatchRetainedC(runner, task, () => { encoded += 1; Consequence.success("body") })(using execution).toOption.get
      encoded shouldBe 0
      requests.size shouldBe 1
      result.caller.map(value => value.model.wire -> value.effort.wire) shouldBe Some(selected.model -> selected.effort)
      result.apiDisposition shouldBe Some(WorkflowAiDispatch.ApiDisposition.Uncertain)
      result.reason.map(_.wire) shouldBe Some("outcome unknown")
      result.metadata("ai.usage.input_tokens") shouldBe "19"
      dispatchRetainedC(runner, task.copy(caller = Some(selected.copy(effort = "medium"))),
        () => Consequence.success("body"))(using execution).isSuccess shouldBe false
      requests.size shouldBe 2
    }
    "gate the optional work kind and bind retained route evidence to the issued work" in {
      val route = Route("codex", "gpt-6.1-sol", "high")
      val base = GenericWork(scope, "continuation:1", Record.dataAuto("type" -> "object"), Some(route), "high",
        60000L, 0L, 4096, reviewMaximumBytes)
      var expectedKind = Option.empty[String]
      var returnedWork = "continuation:1"
      var calls = 0
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          calls += 1
          val payload = io.circe.parser.parse(req.metadata("ai.task.generic")).toOption.get.hcursor
          payload.get[Option[String]]("workKind").toOption.flatten shouldBe expectedKind
          val attempts = io.circe.Json.obj(
            "schema_version" -> io.circe.Json.fromString("textus-ai.route-attempts.v1"),
            "request_id" -> io.circe.Json.fromString(scope.identity),
            "work_identity" -> io.circe.Json.fromString(returnedWork),
            "attempts" -> io.circe.Json.arr()).noSpaces
          val facts = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> scope.identity,
            "ai.task.disposition" -> "caller-execution", "ai.task.reason" -> "no eligible API",
            "ai.task.caller_model" -> route.model, "ai.task.caller_effort" -> route.effort) ++
            expectedKind.map(_ => "ai.task.route_attempts" -> attempts)
          Consequence.success(AiRecordResponse(Record.empty, None, facts))
        }
      }
      val execution = ExecutionContext.create()
      def run(value: GenericWork) = dispatchRetainedC(runner, value, () => Consequence.success("body"))(using execution)
      run(base).isSuccess shouldBe true
      run(base.copy(workKind = Some(WorkKind.Classification))).isSuccess shouldBe false
      calls shouldBe 1
      val opted = base.copy(phaseRoutingCapability = Some("textus-ai.phase-25.4-routing.v1"),
        workKind = Some(WorkKind.Classification))
      expectedKind = Some("classification")
      run(opted).toOption.get.metadata should contain key "ai.task.route_attempts"
      returnedWork = "other-work"
      run(opted).isSuccess shouldBe false
      run(opted.copy(workKind = Some(WorkKind.ReviewStep))).isSuccess shouldBe false
    }
    "bind a completed local or monthly result to its active producer receipt" in {
      def metadata(route: String, provider: String, model: String, basis: Option[String]): Map[String, String] = {
        val receipt = Map("ai.execution.provider" -> provider, "ai.execution.model" -> model) ++
          basis.map("ai.usage.reservation_basis" -> _)
        val entry = io.circe.Json.obj("attempt_id" -> io.circe.Json.fromString("attempt-2"),
          "route" -> io.circe.Json.fromString(route), "disposition" -> io.circe.Json.fromString("completed"),
          "receipt" -> io.circe.Json.obj(receipt.toVector.map { case (k, v) => k -> io.circe.Json.fromString(v) }*))
        receipt + ("ai.task.route_attempts" -> io.circe.Json.obj(
          "schema_version" -> io.circe.Json.fromString("textus-ai.route-attempts.v1"),
          "request_id" -> io.circe.Json.fromString(scope.identity),
          "work_identity" -> io.circe.Json.fromString("continuation:1"),
          "active_attempt_id" -> io.circe.Json.fromString("attempt-2"),
          "attempts" -> io.circe.Json.arr(entry)).noSpaces)
      }
      val local = metadata("local-ollama", "ollama", "gpt-oss:20b", None)
      phaseReceiptValid(local, scope.identity, "continuation:1", Some("gpt-oss:20b")) shouldBe true
      phaseReceiptValid(local.updated("ai.execution.model", "other"), scope.identity, "continuation:1", Some("other")) shouldBe false
      phaseReceiptValid(local, scope.identity, "other", Some("gpt-oss:20b")) shouldBe false
      val localFacts = io.circe.Json.obj(local.toVector.map { case (key, value) => key -> io.circe.Json.fromString(value) }*)
      val localOutcome = NativeIncludedWorkAttempt.Outcome("returned", "included-provider-result", Some(localFacts))
      NativeIncludedWorkAttempt.workerIdentity(localOutcome) shouldBe Some("ollama:attempt-2")
      val changedFacts = localFacts.mapObject(_.add("ai.execution.model", io.circe.Json.fromString("other")))
      NativeIncludedWorkAttempt.workerIdentity(localOutcome.copy(evidence = Some(changedFacts))) shouldBe None
      val monthly = metadata("openai-complimentary-monthly", "openai", "terra", Some("verified-promotional-credit-reservation"))
      phaseReceiptValid(monthly, scope.identity, "continuation:1", Some("terra")) shouldBe true
      phaseReceiptValid(monthly.updated("ai.usage.reservation_basis", "unverified"), scope.identity, "continuation:1", Some("terra")) shouldBe false
      val prepaid = metadata("openai-prepaid-credit", "openai", "terra", Some("provider-prepaid-balance"))
      phaseReceiptValid(prepaid, scope.identity, "continuation:1", Some("terra")) shouldBe true
      val crossed = metadata("openai-prepaid-credit", "openai", "terra", Some("verified-promotional-credit-reservation"))
      phaseReceiptValid(crossed, scope.identity, "continuation:1", Some("terra")) shouldBe false
      val task = GoalPhaseApiReview.BoundedRecordTask("strategic-design", scope.identity, "continuation:1", "input",
        "prompt", Record.dataAuto("type" -> "object"), Some("gpt-6-astra"))
      def strategicFacts(m: Map[String, String]) = m ++ Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1",
        "ai.task.id" -> scope.identity, "ai.task.disposition" -> "api-completed")
      val daily = metadata("openai-daily", "openai", "gpt-6-astra", Some("verified-daily-reservation"))
      GoalPhaseApiReview.strategicBindingValid(task, AiRecordResponse(Record.empty, Some("gpt-6-astra"), strategicFacts(daily))) shouldBe true
      GoalPhaseApiReview.strategicBindingValid(task, AiRecordResponse(Record.empty, Some("gpt-oss:20b"), strategicFacts(local))) shouldBe false
      val astraMonthly = metadata("openai-complimentary-monthly", "openai", "gpt-6-astra", Some("verified-promotional-credit-reservation"))
      GoalPhaseApiReview.strategicBindingValid(task, AiRecordResponse(Record.empty, Some("gpt-6-astra"), strategicFacts(astraMonthly))) shouldBe false
    }
    "materialize the typed supplier only on producer demand and reject a crossed response identity" in {
      val execution = ExecutionContext.create()
      val task = GenericWork(scope, "continuation:1", Record.dataAuto("type" -> "object"), None, "high",
        60000L, 0L, 4096, reviewMaximumBytes, requestedModel = Some("gpt-6-astra"))
      var count = 0
      var calls = 0
      var identity = scope.identity
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
          calls += 1
          val supplier = req.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
            .asInstanceOf[java.util.function.Supplier[Consequence[String]]]
          supplier.get().toOption shouldBe Some("bounded content")
          Consequence.success(AiRecordResponse(Record.empty, Some("gpt-6-astra"), Map(
            "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> identity,
            "ai.task.disposition" -> "api-completed", "ai.execution.provider" -> "openai",
            "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.output_tokens" -> "7")))
        }
      }
      def content() = { count += 1; Consequence.success("bounded content") }
      val result = dispatchRetainedC(runner, task, () => content())(using execution).toOption.get
      count shouldBe 1
      calls shouldBe 1
      result.disposition shouldBe WorkflowAiDispatch.Disposition.ApiCompleted
      result.metadata("ai.usage.output_tokens") shouldBe "7"
      identity = "another-work"
      dispatchRetainedC(runner, task, () => content())(using execution).isSuccess shouldBe false
      calls shouldBe 2
    }
    "append adapter context to a failed producer without exposing its message" in {
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
          Consequence.operationInvalid("unexpected generate")
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
          Consequence.operationInvalid("unexpected chat")
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
          Consequence.operationIllegal("ai.task.encoder", "private source text")
      }
      val task = GenericWork(scope, "continuation:1", Record.dataAuto("type" -> "object"), None, "high",
        60000L, 0L, 4096, reviewMaximumBytes)
      val result = dispatchRetainedC(runner, task, () => Consequence.success("body"))(using ExecutionContext.create())
      val causes = result match {
        case Consequence.Failure(conclusion) => conclusionEvidence(conclusion)
        case _ => fail("Expected the producer failure")
      }
      causes.hcursor.get[Vector[io.circe.Json]]("conclusionCauses").toOption.get
        .map(_.hcursor.get[String]("code").toOption.get) shouldBe Vector("ai.task.encoder", "ai.dispatch.adapter")
      causes.noSpaces should not include "private source text"
      unknownCause(causes) shouldBe None
      causes.asObject.get.keys.toVector shouldBe Vector("conclusionCauses")
    }
    "keep the stage, a stable code and a diagnostic reference of an unknown cause" in {
      def _failure_(message: String): Conclusion = Consequence.operationIllegal("fixture.unlisted", message) match {
        case Consequence.Failure(conclusion) => conclusion
        case _ => fail("Expected a failure")
      }
      def _reported_(message: String): Conclusion = {
        val runner = new AiRunner {
          def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("unexpected generate")
          def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("unexpected chat")
          def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
            Consequence.Failure(_failure_(message))
        }
        val task = GenericWork(scope, "continuation:1", Record.dataAuto("type" -> "object"), None, "high",
          60000L, 0L, 4096, reviewMaximumBytes)
        dispatchRetainedC(runner, task, () => Consequence.success("body"))(using ExecutionContext.create()) match {
          case Consequence.Failure(conclusion) => conclusion
          case _ => fail("Expected the producer failure")
        }
      }

      Given("a producer failure that no known code describes")
      val evidence = conclusionEvidence(_reported_("private source text"))

      When("the kept evidence is written and read again")
      val read = io.circe.parser.parse(evidence.noSpaces).toOption.get
      val cause = unknownCause(read).get

      Then("the reporting operation, the kind of failure and a reference remain, and the message does not")
      cause.stage shouldBe "ai.dispatch.adapter"
      cause.code should fullyMatch regex "[A-Za-z0-9_-]+(\\.[A-Za-z0-9_-]+){2}"
      cause.reference should fullyMatch regex "diagnostic:[0-9a-f]{16}"
      evidence.noSpaces should not include "private"
      evidence.noSpaces should not include "fixture.unlisted"

      And("readers of the ordered codes find them unchanged")
      read.hcursor.get[Vector[io.circe.Json]]("conclusionCauses").toOption.get shouldBe
        Vector("unclassified", "ai.dispatch.adapter").map(code => io.circe.Json.obj("code" -> io.circe.Json.fromString(code)))

      And("the same failure has the same reference, and another message has another one")
      unknownCause(conclusionEvidence(_reported_("private source text"))) shouldBe Some(cause)
      val other = unknownCause(conclusionEvidence(_reported_("another text"))).get
      other.code shouldBe cause.code
      other.reference should not be cause.reference

      And("a cause that nobody reported has no stage, and changed evidence is not trusted")
      unknownCause(conclusionEvidence(_failure_("alone"))).map(_.stage) shouldBe Some("unclassified")
      unknownCause(evidence.mapObject(_.add("causeKind", io.circe.Json.fromString("private stage")))) shouldBe None

      And("a retained review attempt keeps it when it is stored and read again")
      val binding = GoalPhaseNativeReviewAttempt.Binding("session", 10, "ReviewStep", Some("step"), org.goldenport.cncf.workflow.ContextReference("plan", "2"),
        "36", "repository", 1, GoalPhaseOrderedProgression.Snapshot("head", "tree"), "retained-checks",
        "session:native-review-api:10", "session:ordered-review:12", 13, Some("issuing-context"), None)
      val attempt = GoalPhaseNativeReviewAttempt.Attempt(binding,
        Some(GoalPhaseNativeReviewAttempt.dispatchFailure(_reported_("private source text"))))
      val stored = GoalPhaseNativeReviewAttempt.codec.encode(attempt)
      val retained = GoalPhaseNativeReviewAttempt.codec.decode(stored).toOption.get
      retained.outcome.flatMap(_.receipt).flatMap(receipt => unknownCause(receipt.facts)) shouldBe Some(cause)
    }
    "bind the standard role to a concrete retained decision without claiming availability" in {
      val decision = standardDecision(capture).get
      decision.role shouldBe "ordinary"
      decision.transport shouldBe "codex"
      decision.model shouldBe "gpt-6.1-terra"
      decision.effort shouldBe "high"
      decision.reason should include ("unverified")
      decisionValid(capture, decision) shouldBe true
      decisionValid(capture, decision.copy(model = "different")) shouldBe false
      val small = capture.copy(role = "small", candidates = GoalPhaseDispatchPolicy.chain("small"))
      val difficult = capture.copy(role = "hardest", candidates = GoalPhaseDispatchPolicy.chain("hardest"))
      val first = standardDecision(small).get
      val second = standardDecision(difficult).get
      first.model should not be second.model
      first.effort should not be second.effort
      decisionValid(small, first) shouldBe true
      decisionValid(difficult, second) shouldBe true
    }
    "choose executor thinking independently of the design and retain scope evidence" in {
      val issued = scope.copy(kind = WorkKind.ImplementStep)
      val ordinary = implementationThinkingScope(issued, capture)
      val difficult = implementationThinkingScope(issued, capture.copy(role = "difficult",
        candidates = GoalPhaseDispatchPolicy.chain("difficult")))
      ordinary.kind shouldBe WorkKind.Implementation
      difficult.kind shouldBe WorkKind.StrategicDesign
      ordinary.copy(kind = issued.kind) shouldBe issued
      difficult.copy(kind = issued.kind) shouldBe issued
      WorkflowAiThinkingPolicy.standardModel(ordinary.kind) shouldBe ThinkingModel.StandardThinking
      WorkflowAiThinkingPolicy.standardModel(difficult.kind) shouldBe ThinkingModel.StrategicDesign
    }
    "relax only ordinary synthetic model preferences" in {
      val ordinary = includedReviewDecision(capture, capability = true, independent = true, contextAvailable = true).get
      phaseRequestedModel(ordinary) shouldBe None
      phaseRequestedModel(ordinary.copy(executionClass = Some("advanced-thinking"))) shouldBe Some("gpt-6-astra")
      phaseRequestedModel(ordinary.copy(executionClass = Some("deep-thinking"))) shouldBe Some("gpt-6-astra")
      phaseRequestedModel(ordinary.copy(reason = "explicit requirement")) shouldBe Some("gpt-6-astra")
      phaseRequestedModel(ordinary.copy(model = "required-model")) shouldBe Some("required-model")
    }
    "select an included review only with capability, independent work and context" in {
      val api = includedReviewDecision(capture, capability = true, independent = true, contextAvailable = true).get
      api.transport shouldBe "api"
      api.model shouldBe "gpt-6-astra"
      api.effort shouldBe "runtime-configured"
      decisionValid(capture, api) shouldBe true
      includedReviewDecision(capture, capability = false, independent = true, contextAvailable = true) shouldBe None
      includedReviewDecision(capture, capability = true, independent = false, contextAvailable = true) shouldBe None
      includedReviewDecision(capture, capability = true, independent = true, contextAvailable = false) shouldBe None
    }
    "read old captures and preserve the exact new decision on round trip" in {
      import io.circe.syntax.*
      val original = GoalPhaseOperatingProfiles.Capture(
        GoalPhaseOperatingProfiles.Selection("standard", "1", "default"), None,
        Some("caller-standard"), Some(capture.revision), None, None, None, Some(capture))
      val legacy = original.asJson
      legacy.hcursor.downField("dispatchDecision").focus shouldBe None
      legacy.as[GoalPhaseOperatingProfiles.Capture].toOption.get shouldBe original
      val current = original.copy(dispatchDecision = standardDecision(capture))
      current.asJson.as[GoalPhaseOperatingProfiles.Capture].toOption.get shouldBe current
      GoalPhaseOperatingProfiles.captureValid(current) shouldBe true
      GoalPhaseOperatingProfiles.captureValid(current.copy(dispatchDecision =
        current.dispatchDecision.map(_.copy(effort = "different")))) shouldBe false
    }
    "select only a policy-admitted observed route and preserve an explicit refusal" in {
      val api = Route("api", "free-model", "medium")
      val codex = Route("codex", "subscribed-model", "high")
      val candidates = Vector(Candidate("ordinary", api, true, false, "allowance not admitted"),
        Candidate("ordinary", codex, true, true, "authorized subscription"))
      select(capture, candidates).route shouldBe Some(codex)
      select(capture, candidates.map(_.copy(admittedByPolicy = false))).route shouldBe None
    }
    "keep the same scope and deduplicate API content while preserving Codex references" in {
      val api = encode(work, Route("api", "model", "high"), reviewMaximumBytes, _ => true).toOption.get
      val codex = encode(work, Route("codex", "model", "high"), 1, _ => true).toOption.get
      api.scope shouldBe codex.scope
      api.packet.hcursor.get[Vector[String]]("content").toOption.get shouldBe Vector("diff")
      codex.packet.hcursor.downField("references").focus.get.asArray.get.size shouldBe 1
      api.bytes shouldBe api.packet.noSpaces.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
    }
    "preserve multiline business purpose and acceptance" in {
      val multiline = work.copy(scope = scope.copy(purpose = "Review line one\nline two",
        acceptance = Vector("first condition\nsecond line")))
      val encoded = encode(multiline, Route("api", "model", "medium"), reviewMaximumBytes, _ => true).toOption.get
      encoded.scope shouldBe multiline.scope
    }
    "encode the same bounded repair contract for the API and pinned Codex handoff" in {
      val repairScope = Scope("repair:1", WorkKind.Repair, "Correct the failed compile", Some("tree:repair"),
        Vector("compile succeeds", "owned paths only"), Vector("validation:1@7"), "StandaloneFixResult")
      val repair = UnitOfWork(repairScope, capture, Vector(Reference("source.scala", "tree:repair")),
        Vector("diagnostic and exact candidate source", "diagnostic and exact candidate source"))
      val api = encode(repair, Route("api", "gpt-6-astra", "runtime-configured"), reviewMaximumBytes, _ => true).toOption.get
      val codex = encode(repair, Route("codex", "gpt-6.1-terra", "high"), reviewMaximumBytes, _ => true).toOption.get
      api.scope shouldBe codex.scope
      api.packet.hcursor.get[Vector[String]]("content").toOption.get shouldBe Vector("diagnostic and exact candidate source")
      codex.packet.hcursor.downField("references").focus.get.asArray.get.size shouldBe 1
      encode(repair, Route("codex", "gpt-6.1-terra", "high"), reviewMaximumBytes, _ => false).isLeft shouldBe true
    }
    "refuse missing references and a too-large API review without rerouting" in {
      encode(work.copy(references = Vector(Reference("missing", "tree:1"))),
        Route("codex", "model", "high"), reviewMaximumBytes, _ => false).isLeft shouldBe true
      val large = work.copy(content = Vector("x" * reviewMaximumBytes))
      encode(large, Route("api", "model", "high"), reviewMaximumBytes, _ => true).isLeft shouldBe true
      encode(large, Route("codex", "model", "high"), 1, _ => true).isRight shouldBe true
    }

    "bound an API review by the configured limit" in {
      Given("an API review that is smaller than the standard limit")
      val route = Route("api", "model", "high")
      val bytes = encode(work, route, reviewMaximumBytes, _ => true).map(_.bytes).getOrElse(fail("no packet"))
      bytes should be < reviewMaximumBytes
      When("the configured limit is its size, and one byte less")
      Then("only the smaller limit refuses it")
      encode(work, route, bytes, _ => true).map(_.bytes) shouldBe Right(bytes)
      encode(work, route, bytes - 1, _ => true).isLeft shouldBe true
    }
  }
}
