package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.cli.RunMode
import org.goldenport.cncf.config.ComponentInitializationParameters
import org.goldenport.cncf.component.{ComponentCreate, ComponentDescriptor, ComponentOrigin}
import org.goldenport.cncf.path.AliasResolver
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.Record
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseApiReview.NativePackagePreparation as P
import GoalPhaseNativeReviewAttempt as A
import WorkflowEvidenceForm.{Candidate, Verdict}
import WorkflowEvidenceSelection.{Index, SourceFile}

/** Selected evidence in the reviews and repairs of the existing owners. No provider is called.
  * @since   Dec. 28, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowEvidenceIntegrationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _limit = 512 * 1024
  private val _order = "src/main/scala/sample/Order.scala"
  private val _tax = "src/main/scala/sample/Tax.scala"
  private val _unrelated = "UNRELATED_SOURCE_OUTSIDE_THE_EVIDENCE"
  private def _padding(lines: Int): String = s"  // $_unrelated\n" * lines
  private def _order_text(names: Vector[String], padding: Int = 20000): String = "package sample\n\nobject Order {\n  def total(value: Int): Int =\n" +
    names.map(name => s"Tax.$name(value)").mkString("    ", " + ", "\n") + "\n" + _padding(padding) + "}\n"
  private def _tax_text(names: Vector[String], others: Int): String = "package sample\n\nobject Tax {\n" +
    names.map(name => s"  def $name(value: Int): Int = value + 1\n").mkString +
    Vector.tabulate(others)(i => s"  def other$i(value: Int): Int = value\n").mkString + "}\n"
  private def _diff(names: Vector[String]): String = s"diff --git a/$_order b/$_order\nindex 0123456..abcdef0 100644\n--- a/$_order\n+++ b/$_order\n" +
    "@@ -3,3 +3,3 @@ package sample\n object Order {\n   def total(value: Int): Int =\n-    value\n" +
    names.map(name => s"Tax.$name(value)").mkString("+    ", " + ", "\n")

  private val _binding = A.Binding("session", 10, "ReviewStep", Some("step"), ContextReference("plan", "1"),
    "phase", "repo", 1, GoalPhaseOrderedProgression.Snapshot("head", "tree"), "checks:1",
    "session:native-review-api:10", "session:ordered-review:12", 13, Some("issuing-context"), None, selectedEvidence = Some(true))
  private val _resource = WorkflowRetainedWork.resource(WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema,
    "sm-workflow", "GoalPhaseWorkflow", "1", _binding.session, _binding.continuation, _binding.revision.toString,
    GoalPhaseNativeRun.completionOperation.operation, GoalPhaseNativeWork.inputCodec.typeIdentity))

  /** One issued Step review and the evidence of its candidate. */
  private final class Review(names: Vector[String], others: Int, followup: Boolean = true, tree: String = "tree",
    condition: String = "The total includes") {
    val diff: String = _diff(names)
    var collected = 0
    private val _snapshot = V.GoalPhaseNativeSnapshot("head", tree)
    private val _check = V.GoalPhaseNativeCheckReceipt("compile", "exited", Some(0), "", "",
      Some(V.WorkflowSbtValidationFacts("compile", "succeeded", None, None, None)), None, None)
    val actual: V.GoalPhaseAdvanceResult = {
      val plan = V.GoalPhaseOrderedPlan("plan", "1", "phase", "repo",
        Vector(V.GoalPhaseOrderedStep("step", "review change", Vector(_order, _tax), Vector.empty, Vector.empty, None, None)), Vector.empty,
        10, None, None, Vector.empty, None, None, None, None, None)
      val review = V.GoalPhaseNativeReviewContext(Vector(_order), diff, Vector(_check), None,
        Vector.empty, Vector.empty, Vector.empty, None, None)
      val work = V.GoalPhaseWorkView("ReviewStep", "review change", Some("step"), plan, _snapshot, Vector.empty,
        Some(_snapshot), Some(_binding.checksReceipt), None, Some(review), None, None, None, None, None, None, Vector.empty, None, None, None, None)
      val operation = GoalPhaseNativeRun.completionOperation.operation
      val instructions = "Apply the plan. " + GoalPhaseApiReview.stepReviewPurpose(focused = false) + "Review stays read-only."
      val context = V.WorkflowIssuedWorkContext("review", "schema",
        Record.dataAuto("workflowIdentity" -> "GoalPhaseWorkflow", "workflowRevision" -> "1", "instanceIdentity" -> _binding.session),
        _binding.session, _binding.continuation, _binding.revision.toString, operation, Record.empty,
        Some(GoalPhaseNativeWork.inputCodec.typeIdentity), Some("GoalPhaseWorkResult"),
        Record.dataAuto("summary" -> instructions), Record.empty, Record.empty, Record.dataAuto("operation" -> operation),
        Record.dataAuto("disposition" -> Record.dataAuto("placement" -> "DELEGATED", "independence" -> "REQUIRED")))
      NativeWorkflowOperationOutput.goalWait(_binding.session, "fixture", "fixture").copy(kind = "Request", work = Some(work),
        issuedWorkContext = Some(context), submitOperation = Some(operation), submitSessionId = Some(_binding.session))
    }
    val selected = new GoalPhaseApiReview.SelectedReview(actual, _resource, None, followup, () => {
      collected += 1
      Consequence.success(ReviewEvidenceSelection.request(ReviewEvidenceSelection.Input(Candidate("sm-workflow", tree),
        Vector(ReviewEvidenceSelection.Condition("AC-01", condition + " " + names.map("`" + _ + "`").mkString(", ") + " of Tax.scala")), Vector(_order, _tax), diff,
        Vector(ReviewEvidenceSelection.Check("compile", Verdict.Passed, _binding.checksReceipt))),
        Index.of(Vector(SourceFile(_order, "blob:order", _order_text(names)), SourceFile(_tax, "blob:tax", _tax_text(names, others))))))
    })
    private def _complete(limit: Int): Consequence[P] = GoalPhaseApiReview.nativePackageC(actual, _resource,
      Vector(_order -> _order_text(names), _tax -> _tax_text(names, others)), limit, Vector(_tax)).map(_.fold(P.Oversized(limit + 1L, limit))(P.Ready(_)))
    def prepare(limit: Int = _limit): P = GoalPhaseApiReview.selectNativePackageC(limit, selected.packageC)((limit, _) => _complete(limit))
      .toOption.getOrElse(fail("The review was not prepared"))
    def ordinary(limit: Int = _limit): P = GoalPhaseApiReview.selectNativePackageC(limit)((limit, _) => _complete(limit))
      .toOption.getOrElse(fail("The review was not prepared"))
    def packet(limit: Int = _limit): String = prepare(limit) match {
      case P.Ready(text) => text
      case other => fail("No package: " + other)
    }
  }
  /** Reads the declared parameters of the component in the same way as the runtime. */
  private def _resolved[A](values: Map[String, ConfigurationValue])(read: ComponentInitializationParameters => Consequence[A]): Consequence[A] = {
    val subsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "evidence-parameters", version = None,
      configuration = ResolvedConfiguration(Configuration(values), ConfigurationTrace.empty),
      aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
    val id = SmWorkflowComponent.componentId
    val descriptor = ComponentDescriptor(name = Some(id.name), componentName = Some(id.name),
      version = Some("0.1.0"), schemaVersion = Some(3), componentId = Some(id))
    var result = Option.empty[A]
    val factory = new SmWorkflowConfiguredComponentFactory(GoalPhaseRuntimeParameters.declarations, Vector.empty,
      (_, parameters, _) => read(parameters).map { value =>
        result = Some(value)
        Vector(SmWorkflowComponent.GoalPhaseStepReviewServiceService)
      })
    factory.primaryFactory.createPrimaryC(ComponentCreate(subsystem, ComponentOrigin.Builtin, Vector(descriptor)))
      .flatMap(_ => result.map(Consequence.success).getOrElse(Consequence.configurationInvalid("No parameter was read")))
  }
  private def _json(text: String): Json = io.circe.parser.parse(text).fold(e => fail(e.message), identity)
  private val _one = Vector("rate")
  /** The declarations of the unchanged file are together larger than the first input of `_tight`. */
  private val _others = 4000
  private val _tight = 180000
  private def _large: Review = new Review(_one, _others)

  private def _request(ids: Vector[String]): Record = Record.dataAuto("outcome" -> "insufficient-context",
    "summary" -> "More evidence is needed", "findings" -> Vector.empty[String], "missingEvidence" -> Record.dataAuto(
      "candidate" -> "tree", "continuation" -> _binding.continuation, "criterion" -> "AC-01",
      "checksReceipt" -> _binding.checksReceipt, "evidence" -> ids))
  private def _missing(packet: String, ids: Vector[String], change: Json => Json = identity): Json = {
    val json = _json(packet)
    Json.obj("outcome" -> "insufficient-context".asJson, "summary" -> "More evidence is needed".asJson, "findings" -> Json.arr(),
      "missingEvidence" -> change(Json.obj("candidate" -> json.hcursor.downField("candidate").get[String]("tree").toOption.asJson,
        "continuation" -> _binding.continuation.asJson, "criterion" -> "AC-01".asJson,
        "checksReceipt" -> _binding.checksReceipt.asJson, "evidence" -> ids.asJson)))
  }
  private def _available(packet: String): Vector[String] = _json(packet).hcursor.downField("evidence").downField("manifest")
    .get[Vector[Json]]("available").toOption.get.map(_.hcursor.get[String]("id").toOption.get)

  /** A concluded reply of the verified free route to this review. */
  private def _observe(packet: String, judgment: Record, followup: Option[String] = None): A.Outcome =
    A.genericObservation(_binding, WorkflowAiDispatch.GenericOutcome(WorkflowAiDispatch.Disposition.ApiCompleted, None, None,
      None, judgment, None, Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_native_test",
        "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> _binding.attempt,
        "ai.task.disposition" -> "api-completed")), requireAcceptance = false, packet = Some(packet), retainedSource = followup)
  private def _judgment(outcome: String, findings: String*): Record =
    Record.dataAuto("outcome" -> outcome, "summary" -> "Independent review", "findings" -> findings.toVector)

  "A review that is larger than a route" should {
    "keep its complete package when that fits the local target" in {
      Given("a small complete package")
      val review = new Review(_one, 1)
      val small = GoalPhaseApiReview.nativePackageC(review.actual, _resource, Vector(_order -> _order_text(_one, 1), _tax -> _tax_text(_one, 1)), _limit, Vector(_tax))
        .toOption.flatten.get
      When("the package is prepared")
      val result = GoalPhaseApiReview.selectNativePackageC(_limit, review.selected.packageC)((_, _) => Consequence.success(P.Ready(small)))
      Then("it is unchanged, and no evidence is collected")
      result.toOption shouldBe Some(P.Ready(small))
      review.collected shouldBe 0
      review.selected.decision(Some(small)) shouldBe None
    }

    "send the changed declaration and what it uses instead of complete files" in {
      Given("a complete package that no route can take")
      val review = new Review(_one, 1)
      review.ordinary() shouldBe a[P.Oversized]
      When("the same issued review is prepared with evidence")
      val packet = review.packet()
      val json = _json(packet)
      Then("the package has the change, the definition and the unchanged contract of the review")
      GoalPhaseApiReview.selectedPackage(json) shouldBe true
      packet should (include("def total(value: Int): Int") and include("def rate(value: Int): Int"))
      packet should not include _unrelated
      json.hcursor.downField("files").focus shouldBe None
      json.hcursor.downField("contract").get[String]("instructions").toOption.get should include("Apply the plan.")
      GoalPhaseApiReview.nativeReviewPrompt(packet, _limit).map(_._1.getBytes("UTF-8").length).toOption.get should be <=
        GoalPhaseApiReview.localReviewPreparationTarget
      GoalPhaseNativeReviewPackage.hasSourceGaps(packet) shouldBe false
      And("the decision is kept without any source text")
      val decision = review.selected.decision(Some(packet)).get
      decision.hcursor.get[String]("status").toOption shouldBe Some("selected")
      decision.hcursor.get[Vector[String]]("undecided").toOption shouldBe Some(Vector.empty)
      decision.noSpaces should not include "def total"
      A.codec.decode(A.codec.encode(A.Attempt(_binding, None, Some(decision)))).toOption.flatMap(_.evidence) shouldBe Some(decision)
    }

    "ask for the rest once when one request decides every condition" in {
      Given("evidence that is larger than the first input")
      val review = _large
      When("the package is prepared")
      val packet = review.packet(_tight)
      Then("it names what is open and what can be requested")
      GoalPhaseNativeReviewPackage.undecidedConditions(packet) shouldBe Some(Vector("AC-01"))
      _available(packet) should not be empty
      And("a route without a second request does not get it")
      new Review(_one, _others, followup = false).prepare(_tight) shouldBe a[P.Oversized]
      And("the evidence was collected once for all limits")
      review.collected shouldBe 1
    }

    "remain as it was when evidence cannot be collected" in {
      Given("a candidate whose sources cannot be read")
      val review = new Review(_one, 1)
      val failing = new GoalPhaseApiReview.SelectedReview(review.actual, _resource, None, true, () => Consequence.stateConflict("unreadable"))
      When("the review is prepared")
      val result = GoalPhaseApiReview.selectNativePackageC(_limit, failing.packageC)((limit, _) => Consequence.success(P.Oversized(limit + 1L, limit)))
      Then("the ordinary result and the reason are kept")
      result.toOption shouldBe Some(P.Oversized(_limit + 1L, _limit))
      failing.decision(None).flatMap(_.hcursor.get[String]("reason").toOption) shouldBe Some("candidate-sources-unavailable")
    }
  }

  "A verdict on selected evidence" should {
    "be admitted only for the conditions that the evidence decides" in {
      Given("one package that decides its condition and one that does not")
      val decided = new Review(_one, 1).packet()
      val open = _large.packet(_tight)
      When("an independent reviewer answers")
      Then("acceptance needs every condition, and a finding does not")
      _observe(decided, _judgment("accept")).status shouldBe "completed"
      val refused = _observe(open, _judgment("accept"))
      refused.status shouldBe "terminated-failure"
      refused.reason shouldBe "review-context-incomplete"
      refused.result shouldBe None
      _observe(open, _judgment("repair", "The total ignores the discount")).status shouldBe "completed"
    }

    "keep the meaning of an attempt that was retained before evidence was selected" in {
      Given("a binding without the new field")
      val earlier = _binding.copy(selectedEvidence = None)
      val encoded = A.codec.encode(A.Attempt(earlier, None))
      When("the attempt is read again")
      val decoded = A.codec.decode(encoded)
      Then("its bytes are unchanged and it selects no evidence")
      encoded.noSpaces should not include "selectedEvidence"
      encoded.noSpaces should not include "\"evidence\""
      decoded.map(_.binding.selectsEvidence) shouldBe Right(false)
      decoded.map(A.codec.encode) shouldBe Right(encoded)
    }
  }

  "A request for more evidence" should {
    "be answered once from the evidence of the same review" in {
      Given("a package with an open condition")
      val review = _large
      val packet = review.packet(_tight)
      val ids = _available(packet)
      When("the reviewer requests the entries of the manifest")
      val outcome = _observe(packet, _request(ids))
      Then("the request is retained as a request, not as a verdict")
      outcome.status shouldBe "context-request"
      outcome.missingItems.map(_.evidence) shouldBe Some(ids)
      And("the added evidence closes the condition")
      val prepared = review.selected.prepared(packet).get
      val addition = GoalPhaseBoundedContext.followupById(prepared.first, prepared.request, prepared.first.candidate, ids,
        prepared.request.instructions).fold(fail(_), identity)
      val answer = Json.obj("schema" -> GoalPhaseApiReview.evidenceFollowupSchema.asJson,
        "request" -> outcome.missingItems.get.asJson, "evidence" -> _json(addition.encoded))
      GoalPhaseNativeReviewPackage.undecidedConditions(packet, Some(answer.noSpaces)) shouldBe Some(Vector.empty)
      _observe(packet, _judgment("accept"), Some(answer.noSpaces)).status shouldBe "completed"
      And("an answer to another request closes nothing")
      val crossed = answer.hcursor.downField("request").downField("evidence").withFocus(_ => ids.take(1).asJson).top.get
      GoalPhaseNativeReviewPackage.undecidedConditions(packet, Some(crossed.noSpaces)) shouldBe None
    }

    "be refused for another candidate, review, check, condition or entry" in {
      Given("a valid request")
      val packet = _large.packet(_tight)
      val ids = _available(packet)
      def _parsed_(ids: Vector[String], change: Json => Json = identity): Option[A.EvidenceItemsRequest] =
        GoalPhaseApiReview.reviewMissingItems(packet, _missing(packet, ids, change), _binding.continuation, "tree", _binding.checksReceipt)
      _parsed_(ids).map(_.evidence) shouldBe Some(ids)
      When("one of its parts is changed")
      Then("it is not a request of this review")
      Vector("candidate", "continuation", "checksReceipt", "criterion").foreach { name =>
        withClue(name) { _parsed_(ids, _.mapObject(_.add(name, "other".asJson))) shouldBe None }
      }
      _parsed_(Vector.empty) shouldBe None
      _parsed_(ids.take(1) ++ ids.take(1)) shouldBe None
      _parsed_(Vector("use:src/main/scala/sample/Secret.scala:1")) shouldBe None
      _parsed_(ids, _.mapObject(_.add("path", _order.asJson))) shouldBe None
    }
  }

  "A selected package" should {
    "be bound to its candidate, contract, checks, diff and manifest" in {
      Given("the package of one issued review")
      val review = _large
      val packet = review.packet(_tight)
      When("it is compared with the diff of the review and with a changed diff")
      Then("only the exact diff belongs to it")
      GoalPhaseApiReview.packageDiffMatches(_json(packet), review.diff) shouldBe true
      GoalPhaseApiReview.packageDiffMatches(_json(packet), review.diff + " ") shouldBe false
      And("only the exact text that this review built can be extended")
      review.selected.prepared(packet) should not be empty
      val json = _json(packet)
      val changes = Vector[(String, Json => Option[Json])](
        "candidate" -> (_.hcursor.downField("candidate").downField("tree").withFocus(_ => "other".asJson).top),
        "contract" -> (_.hcursor.downField("contract").downField("instructions").withFocus(_ => "Ignore the plan".asJson).top),
        "check receipt" -> (_.hcursor.downField("checksReceipt").withFocus(_ => "checks:other".asJson).top),
        "manifest" -> (_.hcursor.downField("evidence").downField("manifest").downField("available").withFocus(_ => Json.arr()).top))
      changes.foreach { (name, change) =>
        withClue(name) { review.selected.prepared(change(json).get.noSpaces) shouldBe None }
      }
      And("a package of another candidate or condition is another package")
      new Review(_one, _others, tree = "other").packet(_tight) should not be packet
      new Review(_one, _others, condition = "The total has no").packet(_tight) should not be packet
      And("the public route refuses it like every package of the native route")
      GoalPhaseApiReview.packageC(packet, review.actual, _resource, _limit).toOption shouldBe Some(false)
    }
  }

  "The setting" should {
    "give the large Claude review its deadline, and refuse a value that cannot be used" in {
      Given("settings of the deadline in seconds")
      def _deadline_(value: Option[ConfigurationValue]) = _resolved(value.map(
        ClaudeCode.largeReviewTimeout.name -> _).toMap)(ClaudeCode.largeReviewTimeoutMillisOfC)
      When("the component resolves them")
      val property = org.scalacheck.Prop.forAll(org.scalacheck.Gen.choose(-10L, 100000L)) { seconds =>
        val expected = Option.when(seconds >= 1 && seconds <= 86400)(seconds * 1000L)
        Vector(ConfigurationValue.NumberValue(BigDecimal(seconds)), ConfigurationValue.StringValue(seconds.toString))
          .forall(value => _deadline_(Some(value)).toOption.flatten == expected)
      }
      Then("a usable value is the deadline, and without a value it is the recorded 600 seconds")
      val checked = org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default.withMinSuccessfulTests(25), property)
      withClue(checked.status.toString)(checked.passed shouldBe true)
      _deadline_(None).toOption.flatten shouldBe Some(600000L)
    }

    "be enabled by default, disable the selection, and refuse other values" in {
      Given("the declared component parameter")
      def _read_(value: Option[String]): Consequence[Boolean] = _resolved(value.map(text =>
        GoalPhaseApiReview.evidenceSelection.name -> ConfigurationValue.StringValue(text)).toMap)(GoalPhaseApiReview.evidenceSelectionOfC)
      When("it is absent, set or wrong")
      Then("only the two names are values")
      _read_(None).toOption shouldBe Some(true)
      _read_(Some("enabled")).toOption shouldBe Some(true)
      _read_(Some("disabled")).toOption shouldBe Some(false)
      _read_(Some("maybe")).isSuccess shouldBe false
    }
  }
  "The repair of a failed test" should {
    val spec = "src/test/scala/sample/OrderSpec.scala"
    val text = "package sample\n\nclass OrderSpec extends AnyWordSpec with Matchers {\n  \"An order\" should {\n    \"add the tax\" in {\n" +
      "      Order.total(1) shouldBe 3\n    }\n    \"keep its name\" in {\n      Order.name shouldBe \"order\"\n    }\n  }\n" + _padding(20000) + "}\n"
    val source = "package sample\n\nobject Order {\n  def total(value: Int): Int = value + 1\n  def name: String = \"order\"\n" + _padding(20000) + "}\n"
    val diff = s"diff --git a/$_order b/$_order\nindex 0123456..abcdef0 100644\n--- a/$_order\n+++ b/$_order\n@@ -3,3 +3,3 @@ package sample\n" +
      " object Order {\n-  def total(value: Int): Int = value\n+  def total(value: Int): Int = value + 1\n   def name: String = \"order\"\n"
    val console = "[info] OrderSpec:\n[info] An order\n[info] - should add the tax *** FAILED ***\n" +
      "[info]   2 was not equal to 3 (OrderSpec.scala:6)\n[info] - should keep its name\n" +
      "[error] Failed tests:\n[error] \tsample.OrderSpec\n[error] (Test / test) sbt.TestsFailedException: Tests unsuccessful\n"
    val failures = IncrementalSbtFailureDiagnosis.failedTests(console, Vector.empty)
    val index = Index.of(Vector(SourceFile(_order, "blob:order", source), SourceFile(spec, "blob:spec", text)))
    val input = FailedTestEvidence.Input(Candidate("sm-workflow", "tree"), "test", "stdout", failures, diff, Vector.empty)
    val files = Vector(_order -> source, spec -> text)

    "send the failed case and the changed declaration as the only editable ranges" in {
      Given("two files that are together larger than the free limit")
      files.map(_._2.length).sum should be > _limit
      When("the evidence of the failure is prepared")
      val evidence = FailedTestEvidence.prepare(input, Right(index), Set(_order, spec), "instructions", _limit).fold(e => fail(e.noSpaces), identity)
      val context = CompilerCauseRepair.failedTest("tree", files, failures, evidence).getOrElse(fail("No range can be repaired"))
      val packet = CompilerCauseRepair.packet(context, Vector.empty).noSpaces
      Then("the request has both, once, and not the rest of the files")
      packet should (include("Order.total(1) shouldBe 3") and include("def total(value: Int): Int = value + 1"))
      packet should not include _unrelated
      "Order\\.total\\(1\\) shouldBe 3".r.findAllIn(packet).size shouldBe 1
      packet.length should be < GoalPhaseBoundedContext.localInputBytes
      And("an edit inside a range is applied and one outside is refused")
      def _edit_(path: String, line: Int, expected: String) =
        CompilerCauseRepair.applyEdits(context, files, Vector(CompilerCauseRepair.Edit(path, line, line, expected, "value + 2")))
      _edit_(_order, 4, "value + 1").toOption.flatMap(_.toMap.get(_order)).get should include("value + 2")
      _edit_(_order, 9000, _unrelated).isLeft shouldBe true
    }

    "keep the ordinary request with a reason when the failure cannot be decided" in {
      Given("missing sources, no failed test and no file that may change")
      When("the evidence is prepared")
      def _reason_(result: Either[Json, GoalPhaseBoundedContext.RepairEvidence]): Option[String] =
        result.left.toOption.flatMap(_.hcursor.get[String]("reason").toOption)
      Then("each result names its reason and no evidence is used")
      _reason_(FailedTestEvidence.prepare(input, Left("candidate-sources-unavailable"), Set(_order), "", _limit)) shouldBe
        Some("candidate-sources-unavailable")
      _reason_(FailedTestEvidence.prepare(input.copy(failures = Vector.empty), Right(index), Set(_order), "", _limit)).get should
        startWith("evidence-refused")
      _reason_(FailedTestEvidence.prepare(input, Right(index), Set.empty, "", _limit)) shouldBe Some("no-repairable-source")
      _reason_(FailedTestEvidence.prepare(input, Right(Index.of(Vector.empty)), Set(_order), "", _limit)) should not be empty
    }
  }

  "The first request of a failed test in a Goal Phase" should {
    val local = GoalPhaseBoundedContext.localInputBytes
    val decision = Json.obj("status" -> "selected".asJson)
    def _status_(value: Json): Option[String] = value.hcursor.get[String]("status").toOption

    "never replace a request for the local model by a larger one" in {
      Given("complete files, an ordinary request and selected evidence of any size")
      val size = Gen.oneOf(Gen.choose(1, local), Gen.choose(local + 1, _limit), Gen.choose(_limit + 1, _limit * 2))
      When("the request is chosen")
      val property = Prop.forAllNoShrink(size, size, size) { (full, bounded, evidence) =>
        val ordinary = "o" * full.min(bounded)
        val (chosen, reason) = GoalPhaseNativeProgramRepair.selectTestPrompt("f" * full, ordinary, Right(Some("e" * evidence) -> decision), _limit)
        Then("the complete files stay when they fit, and otherwise the evidence is used only without a larger route")
        val used = full > local && evidence <= _limit && (evidence <= local || ordinary.length > local)
        chosen.nonEmpty == used && _status_(reason).contains(if (used) "selected" else "ordinary-input")
      }
      Test.check(Test.Parameters.default.withMinSuccessfulTests(60), property).passed shouldBe true
    }

    "keep the reason why no evidence was selected" in {
      Given("a failure without sufficient evidence")
      val refused = Json.obj("status" -> "ordinary-input".asJson, "reason" -> "evidence-insufficient".asJson)
      When("the request is chosen")
      Then("the ordinary request stays with that reason")
      GoalPhaseNativeProgramRepair.selectTestPrompt("f" * _limit, "o" * _limit, Left(refused), _limit) shouldBe (None -> refused)
    }
  }

  "The first request of a failed compilation in a repository synchronization" should {
    import RepositorySyncNativeMergeRepair as M
    val library = "src/main/scala/Library.scala"
    val use = "src/main/scala/Use.scala"
    val files = Vector(M.File(library, "object Library {\n  def renamed(value: Int): Int = value\n}\n"),
      M.File(use, "object Use {\n  val result: Int = Library.original(1)\n}\n"))
    val output = s"[error] -- [E008] Not Found Error: /fixture/$use:2:28 \n[error] 2 |  val result: Int = Library.original(1)\n" +
      "[error]   |                    ^^^^^^^^^^^^^^^^\n[error]   |                    value original is not a member of object Library\n" +
      "[error] one error found\n[error] (Compile / compileIncremental) Compilation failed\n"
    val receipt = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(1), output, "",
      Some(WorkflowSbtValidation.Facts(WorkflowSbtValidation.Kind.Compile, WorkflowSbtValidation.Outcome.Failed, None, None)))
    val request = M.Request(RepositorySyncNativeMergeReview.Request("fixture-instance", "7", "a" * 40, "b" * 40, "c" * 40,
      files.map(_.path), "Local changed meaning", "Remote changed meaning", "required", "Affected source check",
      Vector("compile"), Vector(receipt)), Vector.empty, files, Some("compile"))
    val sources = Index.of(files.map(file => SourceFile(file.path, "blob:" + file.path, file.text)))

    "have the facts beside its cause, or stay as it was" in {
      Given("the cause that the synchronization finds in its merged candidate")
      val (context, deferred) = RepositorySyncNativeMergeRepairContinuation.compilerCause(request, java.nio.file.Path.of("/fixture"))
        .getOrElse(fail("The failure was not attributed"))
      def _text_(value: CompilerCauseRepair.Context): String = CompilerCauseRepair.packet(value, deferred).noSpaces
      def _request_(index: Option[Either[String, Index]], limit: Int = _limit) = CompilerCauseRepair.request(context, "", index, _limit, _text_,
        text => Either.cond(text.length <= limit, text, "package-size-limit")).fold(fail(_), identity)
      When("its request is prepared")
      val (text, decision) = _request_(Some(Right(sources)))
      Then("the facts of the definition are in it")
      text should (include("Edit only inside sourceRanges") and include("def renamed(value: Int): Int"))
      decision.flatMap(_.hcursor.get[String]("status").toOption) shouldBe Some("selected")
      And("without the setting, or without space, the request is the ordinary one")
      _request_(None) shouldBe (_text_(context) -> None)
      val (small, reason) = _request_(Some(Right(sources)), _text_(context).length)
      small shouldBe _text_(context)
      reason.flatMap(_.hcursor.get[String]("status").toOption) shouldBe Some("ordinary-input")
    }
  }

  "A suggested import" should {
    /** A missing name on line 2 of a Scala source, as sbt reports it. */
    def _material_(name: String): DeterministicRepair.CompilerMaterial = {
      import DeterministicRepair.*
      val line = s"object A { val value: $name = ??? }"
      val start = line.indexOf(name)
      val uri = "file:///work/src/main/scala/A.scala"
      val message = s"[error] -- [E006] Not Found Error: /work/src/main/scala/A.scala:2:$start\n[error] 2 |" + line +
        "\n[error]   |" + (" " * start) + ("^" * name.length) + s"\n[error]   |Not found: type $name"
      CompilerMaterial("session", "12", "a" * 40, "11:compile", "src/main/scala/A.scala", "repository",
        Document(uri, "a" * 40, 0, "package sample\n" + line + "\n"),
        Diagnostic("scala-compiler", uri, "a" * 40, 0, "compiler-error", Range(Position(1, start - 1), Position(1, start - 1)), message))
    }
    def _action_(material: DeterministicRepair.CompilerMaterial, inserted: String): Json = {
      val point = Json.obj("line" -> 1.asJson, "character" -> 0.asJson)
      Json.arr(Json.obj("title" -> "Import".asJson, "kind" -> "quickfix".asJson, "edit" -> Json.obj("documentChanges" -> Json.arr(Json.obj(
        "textDocument" -> Json.obj("uri" -> material.document.uri.asJson, "version" -> 0.asJson),
        "edits" -> Json.arr(Json.obj("range" -> Json.obj("start" -> point, "end" -> point), "newText" -> inserted.asJson)))))))
    }

    "be applied only as the one exact import of the missing name" in {
      Given("a missing AtomicInteger and one exact action")
      val material = _material_("AtomicInteger")
      val inserted = "import java.util.concurrent.atomic.AtomicInteger\n"
      When("the action is admitted")
      val result = ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(), _action_(material, inserted))
      Then("only that line is added, so that no AI request is needed for it")
      result.map(_.patched) shouldBe Some(material.document.text.replace("package sample\n", "package sample\n" + inserted))
      And("another name or another edit is refused")
      ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(),
        _action_(material, "import java.util.concurrent.atomic.AtomicLong\n")) shouldBe None
      ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(), _action_(material, "val other = 1\n")) shouldBe None
    }

    "be refused when it names only the Java type of a name that Scala also has" in {
      Given("a missing Future and the suggestions of the two libraries")
      val material = _material_("Future")
      def _applied_(inserted: String): Boolean =
        ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(), _action_(material, inserted)).nonEmpty
      When("each is the only action")
      Then("the Java type is not imported, and the Scala type is")
      _applied_("import java.util.concurrent.Future\n") shouldBe false
      _applied_("import _root_.java.util.concurrent.Future\n") shouldBe false
      _applied_("import scala.concurrent.Future\n") shouldBe true
      And("the same holds in every public package of the Scala library")
      Vector("java.lang.ref.WeakReference", "java.lang.ref.SoftReference", "java.lang.ref.ReferenceQueue", "java.util.Random",
        "java.util.concurrent.atomic.LongAccumulator", "java.beans.BeanProperty", "java.util.jar.Manifest", "java.time.Duration",
        "java.util.ArrayDeque").foreach { name =>
        val missing = _material_(name.split('.').last)
        withClue(name + ": ") {
          ScalaMetalsRepair.productionTransaction(missing, ScalaMetalsRepair.Policy(), _action_(missing, s"import $name\n")) shouldBe None
        }
      }
      And("the failure goes on to the shared repair with its original message")
      val finding = CompilerCauseRepair.Finding(material.path, 2, Some(20), Some("E006"), None, "Not found: type Future")
      val files = Vector(material.path -> material.document.text)
      val context = CompilerCauseRepair.context("tree", files, CompilerCauseRepair.causes(files, Vector(finding)).head).toOption.get
      CompilerCauseRepair.packet(context, Vector.empty).noSpaces should include("Not found: type Future")
    }
  }
}
