package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.Record
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseBoundedContext.{Budget, FirstRequest}
import GoalPhaseNativeReviewAttempt as A
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*
import WorkflowEvidenceSplit.{Refusal, Result, Split, blocking, divide, estimate, joinable, joining, split, uncovered}

/** Divides a review that is too large for its route, and joins the results of the groups into one verdict.
  * @since   Dec. 28, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowEvidenceSplitSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _candidate = Candidate("sm-workflow", "tree")
  private val _instructions = "Judge every condition."
  private val _tokens = 100000000L
  private def _bytes(text: String): Int = text.getBytes(UTF_8).length

  // A change of several files. Each file has one new method for each part, and calls a method of the next file.

  private def _path(file: Int): String = s"src/main/scala/sample/Part$file.scala"
  private def _source(file: Int, files: Int, parts: Int, width: Int, mark: String): String = s"package sample\n\nobject Part$file {\n" +
    s"  def entrance$file(value: Int): Int = value\n" +
    (1 to parts).map(i => s"  def step${file}x$i(value: Int): Int = Part${file % files + 1}.entrance${file % files + 1}(value + $i) // " + mark * width + "\n").mkString + "}\n"
  /** All lines after the third one are added, and one line is removed before them. */
  private def _change(path: String, text: String): String = {
    val lines = text.stripSuffix("\n").split("\n", -1).toVector
    s"diff --git a/$path b/$path\nindex 0123456..abcdef0 100644\n--- a/$path\n+++ b/$path\n@@ -3,3 +3,${lines.size - 2} @@ package sample\n ${lines(2)}\n" +
      s"-  def gone(value: Int): Int = value\n" + lines.slice(3, lines.size - 1).map("+" + _ + "\n").mkString + " }\n"
  }
  private final case class Change(files: Vector[(String, String)], diff: String, conditions: Vector[String]) {
    val index: Index = Index.of(files.map((path, text) => SourceFile(path, "blob:" + path, text)))
    val input: ReviewEvidenceSelection.Input = ReviewEvidenceSelection.Input(_candidate,
      conditions.zipWithIndex.map((text, i) => ReviewEvidenceSelection.Condition(f"AC-${i + 1}%02d", text)), files.map(_._1), diff,
      Vector(ReviewEvidenceSelection.Check("compile", Verdict.Passed, "checks:1")))
    val changed: Vector[FileChange] = changes(diff).fold(fail(_), identity)
    def request: FirstRequest = ReviewEvidenceSelection.select(input, new Lookups[Found](_candidate, LookupLimits(20000, 100000), () => 0L), index)
      .fold(f => fail(f.toString), found => FirstRequest(found.collection, changed, index, _instructions))
  }
  private def _sample(files: Int = 3, parts: Int = 60, width: Int = 80, mark: String = "x",
    conditions: Vector[String] = Vector("The total is right", "The state is kept")): Change = {
    val sources = (1 to files).toVector.map(i => _path(i) -> _source(i, files, parts, width, mark))
    Change(sources, sources.map(_change(_, _)).mkString, conditions)
  }
  private def _budget(bytes: Int): Budget = Budget(bytes, 0, 1000000, 22000)
  private def _split(change: Change, budget: Budget, tokens: Long = _tokens): Split =
    split(change.request, _instructions, budget, tokens).fold(refusal => fail(refusal.toString), identity)
  /** The smallest limit that the undivided input fits, after all that a reduction can remove. */
  private def _whole(change: Change): Int = {
    val request = change.request
    @annotation.tailrec def _go_(refused: Int, fitting: Int): Int =
      if (fitting - refused == 1) fitting
      else {
        val middle = (refused + fitting) / 2
        if (split(request, _instructions, _budget(middle), _tokens) == Left(Refusal.Fits)) _go_(refused, middle) else _go_(middle, fitting)
      }
    _go_(1000, GoalPhaseBoundedContext.prepareFirst(request, _budget(50000000)).fold(u => fail(u.toString), _.bytes))
  }
  private def _shown(value: Split): Vector[Item] = value.groups.flatMap { g =>
    val supplied = g.prepared.first.supplied.toSet
    g.prepared.request.collection.items.filter(i => supplied(i.identity) && i.identity.startsWith("change:"))
  }
  private def _results(value: Split, findings: Map[Int, Vector[String]] = Map.empty): Vector[Result] = value.groups.map { g =>
    val found = findings.getOrElse(g.ordinal, Vector.empty)
    Result(g.ordinal, true, if (found.isEmpty) "accept" else "repair", "Group " + g.ordinal + " is judged", found,
      Vector(("AC-01", "satisfied", "The other part keeps the contract")))
  }

  "The division of a change" should {
    "cover every changed line and every condition in smaller inputs that fit" in {
      Given("changes of random size, with a random limit")
      var divided = 0
      val property = Prop.forAll(Gen.choose(2, 4), Gen.choose(20, 70), Gen.oneOf("x", "あ", "😀"), Gen.choose(20000, 40000)) { (files, parts, mark, limit) =>
        val change = _sample(files, parts, 40, mark)
        split(change.request, _instructions, _budget(limit), _tokens) match {
          case Right(value) =>
            divided += 1
            uncovered(change.changed, _shown(value)).isEmpty && value.groups.size > 1 &&
              value.groups.forall(g => g.prepared.first.bytes <= limit && g.prepared.first.bytes < value.wholeBytes &&
                _bytes(g.prepared.first.text) + _bytes(_instructions) == g.prepared.first.bytes &&
                g.prepared.first.manifest.conditions.map(_._1) == Vector("AC-01", "AC-02"))
          case Left(Refusal.Fits) => GoalPhaseBoundedContext.prepareFirst(change.request, _budget(limit)).exists(_.bytes <= limit)
          case Left(_) => false
        }
      }
      When("they are divided")
      val checked = Test.check(Test.Parameters.default.withMinSuccessfulTests(20), property)
      Then("nothing is lost, and each input fits")
      withClue(checked.status.toString)(checked.passed shouldBe true)
      And("the random sizes reached a division at least once")
      divided should be > 0
    }

    "show each changed line in one group only" in {
      Given("a change that needs several groups")
      val change = _sample()
      val value = _split(change, _budget(25000))
      When("the shown lines are counted")
      val added = _shown(value).flatMap(i => i.extension.get.value.hcursor.get[String]("added").toOption.get.split(",").filter(_.nonEmpty).toVector.flatMap { part =>
        val ends = part.split("-").map(_.toInt)
        (ends.head to ends.last).map(line => i.identity.split(":")(1) -> line)
      })
      val removed = _shown(value).flatMap(removedLines)
      Then("every added and every removed line occurs once")
      value.groups.size should be > 1
      added.distinct.size shouldBe added.size
      added.size shouldBe change.changed.flatMap(_.hunks.flatMap(_.added)).size
      removed.size shouldBe 3
    }

    "accept exactly the size of the input, and divide it for one byte less" in {
      Vector("x", "あ").foreach { mark =>
        Given("an input with the letter " + mark)
        val change = _sample(2, 40, 60, mark)
        val whole = _whole(change)
        When("the limit is its size, and one byte less")
        Then("only the smaller limit divides it")
        split(change.request, _instructions, _budget(whole), _tokens) shouldBe Left(Refusal.Fits)
        GoalPhaseBoundedContext.prepareFirst(change.request, _budget(whole)).map(first => _bytes(first.text) + _bytes(_instructions)) shouldBe Right(whole)
        split(change.request, _instructions, _budget(whole - 1), _tokens).map(_.groups.size) shouldBe Right(2)
        And("the reserve for a second round counts as used")
        split(change.request, _instructions, Budget(whole + 99, 100, 1000000, 22000), _tokens).map(_.groups.size) shouldBe Right(2)
        split(change.request, _instructions, Budget(whole + 100, 100, 1000000, 22000), _tokens) shouldBe Left(Refusal.Fits)
      }
    }

    "refuse a change that it cannot divide, that needs too many groups, or that has no room" in {
      Given("one long line, one change for a small route and one small limit")
      val line = Vector(_path(1) -> ("package sample\n\nobject Part1 {\n  val text = \"" + "z" * 60000 + "\"\n}\n"))
      val long = Change(line, line.map(_change(_, _)).mkString, Vector("The total is right"))
      val large = _sample(4, 400, 80)
      When("they are divided")
      Then("each refusal has its own reason, and nothing is shortened")
      split(long.request, _instructions, _budget(30000), _tokens).left.map(_.getClass.getSimpleName) shouldBe Left("Undivided")
      split(large.request, _instructions, _budget(20000), _tokens) should matchPattern { case Left(Refusal.TooManyGroups(_)) => }
      split(_sample().request, _instructions * 1000, _budget(20000), _tokens) should matchPattern { case Left(Refusal.NoRoom(_, 20000)) => }
    }

    "divide a deleted file without losing a line" in {
      Given("a large deleted source")
      val path = _path(9)
      val lines = Vector.tabulate(400)(i => s"// removed line $i " + "r" * 60)
      val diff = s"diff --git a/$path b/$path\ndeleted file mode 100644\n--- a/$path\n+++ /dev/null\n@@ -1,400 +0,0 @@\n" + lines.map("-" + _ + "\n").mkString
      val sample = _sample(1, 5, 10)
      val change = sample.copy(diff = sample.diff + diff)
      When("it is divided")
      val value = _split(change, _budget(20000))
      Then("the groups together have all of its lines")
      uncovered(change.changed, _shown(value)) shouldBe empty
      _shown(value).map(_.fact).collect { case Fact.Removed(`path`, content) => content.text.split("\n").toVector }.flatten.sorted shouldBe lines.sorted
      And("a group without one part is reported")
      val part = _shown(value).filterNot(_.identity.contains(path)).toVector ++ _shown(value).filter(_.identity.contains(path)).drop(1)
      uncovered(change.changed, part).map(_.takeWhile(_ != ':')) shouldBe Vector(path)
    }
  }

  "Interacting changes" should {
    "be named in both groups, and again for the review that joins them" in {
      Given("files that call each other, in different groups")
      val change = _sample()
      val value = _split(change, _budget(25000))
      When("the links between the groups are read")
      Then("a used declaration is known where it is used, although another group judges it")
      value.links should not be empty
      value.links.foreach { link =>
        link.declared should not be link.used
        val user = value.groups(link.used - 1).prepared.first
        withClue(link.toString)(user.text should include("def " + link.name))
      }
      And("each group is told what the others judge")
      value.groups.foreach(g => (1 to value.groups.size).filterNot(_ == g.ordinal).foreach(other =>
        g.prepared.first.text should include("changes that other reviews judge, group " + other)))
      And("the joining review has each link with its place")
      val joined = joining(change.request, value, _results(value), _instructions, _budget(60000)).fold(r => fail(r.toString), identity)
      value.links.foreach(link => joined.request.collection.items.map(_.identity) should contain("link:" + link.name + ":" + link.declaredIn + ":" + link.usedIn))
    }

    "be requestable in the review that joins the groups" in {
      Given("a joining review with room for one part of the change")
      val change = _sample()
      val value = _split(change, _budget(25000))
      val prepared = joining(change.request, value, _results(value), _instructions, Budget(80000, 40000, 1000000, 22000)).fold(r => fail(r.toString), identity)
      val part = value.groups.head.changes.head
      When("the reviewer requests a changed part by its id")
      prepared.first.text should not include "def step1x1("
      val answer = GoalPhaseBoundedContext.followupById(prepared.first, prepared.request, prepared.first.candidate,
        Vector(prepared.first.manifest.available.find(_.items.contains(part)).get.id), prepared.request.instructions).fold(fail(_), identity)
      Then("the exact text of the same candidate is supplied")
      answer.encoded should include("def step1x1(")
    }
  }

  "The review that joins the groups" should {
    val change = _sample()
    val value = _split(change, _budget(25000))
    val results = _results(value)

    "start only with one admitted result of every group" in {
      Given("a missing, a refused and a repeated result")
      val missing = results.tail
      val refused = results.head.copy(complete = false) +: results.tail
      val repeated = results :+ results.head
      When("the results are joined")
      Then("the review cannot be built, so no verdict can be reached")
      Vector(missing, refused, repeated).foreach { given_ =>
        joinable(value, given_) shouldBe false
        blocking(value, given_) should have size 1
        joining(change.request, value, given_, _instructions, _budget(60000)) should matchPattern { case Left(Refusal.Unfit(_)) => }
      }
      joinable(value, results) shouldBe true
      blocking(value, results) shouldBe empty
    }

    "show the finding of a group and keep it from being accepted" in {
      Given("one group that reports a finding while the others accept")
      val found = _results(value, Map(2 -> Vector("entrance2 ignores a negative value")))
      When("the results are joined")
      val prepared = joining(change.request, value, found, _instructions, _budget(60000)).fold(r => fail(r.toString), identity)
      Then("the finding and the verdicts of all groups are in the input")
      prepared.first.text should include("entrance2 ignores a negative value")
      results.foreach(r => prepared.first.supplied should contain("group:" + r.ordinal))
      blocking(value, found) shouldBe Vector("group 2 returned repair")
    }

    "not be accepted when a group accepts and leaves a condition open" in {
      Vector("unsatisfied", "not-evaluated").foreach { status =>
        Given(s"a group that accepts without a finding and reports a condition as $status")
        val open = results.map(r => if (r.ordinal == 2) r.copy(conditions = Vector(("AC-01", status, "not shown"))) else r)
        def _verdict_(outcome: String): Boolean = {
          val sent = open.map(r => WorkflowEvidenceSplit.groupRecord(r.ordinal, "attempt:group:" + r.ordinal, "completed", "reason", "content", false,
            Some(r), Some(10L)))
          WorkflowEvidenceSplit.admits(Some(WorkflowEvidenceSplit.recorded(None, WorkflowEvidenceSplit.record(value).deepMerge(
            Json.obj("results" -> sent.asJson, "joiningBytes" -> 100.asJson)))), Some(outcome))
        }
        When("the results are joined")
        val prepared = joining(change.request, value, open, _instructions, _budget(60000)).fold(r => fail(r.toString), identity)
        Then("the joining review sees the group as failed, and only a repair is admitted")
        prepared.request.collection.items.filter(_.identity == "group:2").map(_.fact) should matchPattern {
          case Vector(Fact.Check(_, Verdict.Failed)) => }
        blocking(value, open) shouldBe Vector("group 2 leaves open AC-01")
        _verdict_("accept") shouldBe false
        _verdict_("repair") shouldBe true
      }
    }

    "be bound to the results in the retained attempt" in {
      Given("the record of a divided review")
      def _record_(outcomes: Vector[(Int, String, String, Int)], joiningbytes: Boolean = true): Json = {
        val plan = WorkflowEvidenceSplit.record(value).deepMerge(Json.obj("results" -> outcomes.map((n, status, outcome, findings) =>
          WorkflowEvidenceSplit.groupRecord(n, "attempt:group:" + n, status, "reason", "content", false,
            Some(Result(n, true, outcome, "", Vector.fill(findings)("a finding"), Vector.empty)), Some(10L))).asJson))
        WorkflowEvidenceSplit.recorded(None, if (joiningbytes) plan.deepMerge(Json.obj("joiningBytes" -> 100.asJson)) else plan)
      }
      val all = value.groups.map(g => (g.ordinal, "completed", "accept", 0))
      def _admits_(record: Json, verdict: String): Boolean = WorkflowEvidenceSplit.admits(Some(record), Some(verdict))
      When("a verdict is compared with it")
      Then("acceptance needs every group and the joining review")
      _admits_(_record_(all), "accept") shouldBe true
      _admits_(_record_(all, joiningbytes = false), "accept") shouldBe false
      _admits_(_record_(all.tail), "accept") shouldBe false
      _admits_(_record_(all.head.copy(_2 = "uncertain") +: all.tail), "repair") shouldBe false
      And("a finding of a group allows a repair only")
      val adverse = _record_(all.head.copy(_3 = "repair", _4 = 1) +: all.tail)
      _admits_(adverse, "accept") shouldBe false
      _admits_(adverse, "repair") shouldBe true
      And("an undivided review keeps its meaning")
      WorkflowEvidenceSplit.admits(None, Some("accept")) shouldBe true
      WorkflowEvidenceSplit.admits(Some(Json.obj("status" -> "selected".asJson)), Some("accept")) shouldBe true
    }
  }

  "The tokens of a divided review" should {
    "be estimated for all rounds before the first one" in {
      Given("a divided review")
      val change = _sample()
      val budget = Budget(33000, 8000, 1000000, 22000)
      val value = _split(change, budget)
      val tokens = value.estimate
      When("its rounds are counted again")
      val sent = value.groups.map(g => GoalPhaseBoundedContext.estimatedTokens(g.prepared.first.bytes).toLong + budget.outputTokens).sum
      Then("the plan has every group and the joining review, and the maximum has a correction and a second round for each")
      tokens.rounds shouldBe value.groups.size + 1
      tokens.planned should be > sent
      tokens.maximum shouldBe tokens.planned + tokens.rounds * (GoalPhaseBoundedContext.estimatedTokens(33000).toLong + 22000 +
        GoalPhaseBoundedContext.estimatedTokens(25000).toLong + 22000)
      And("the undivided input is the baseline")
      tokens.single shouldBe GoalPhaseBoundedContext.estimatedTokens(value.wholeBytes).toLong + 22000
      estimate(Vector(3000, 3000), 9000, 1000, budget).planned shouldBe 2 * 1000 + 3 * 22000 + GoalPhaseBoundedContext.estimatedTokens(25000)
    }

    "refuse the division when the budget is one token too small" in {
      Given("the maximum of a divided review")
      val change = _sample()
      val maximum = _split(change, _budget(25000)).estimate.maximum
      When("the budget is that number, and one less")
      Then("only the smaller budget refuses, and it tells the estimate")
      _split(change, _budget(25000), maximum).estimate.maximum shouldBe maximum
      split(change.request, _instructions, _budget(25000), maximum - 1) should matchPattern {
        case Left(Refusal.OverBudget(WorkflowEvidenceSplit.Estimate(_, _, `maximum`, _), _)) => }
    }
  }

  // The same through the packages, the replies and the retained form of an issued review

  private val _limit = 60000
  private val _binding = A.Binding("session", 10, "ReviewStep", Some("step"), ContextReference("plan", "1"),
    "phase", "repo", 1, GoalPhaseOrderedProgression.Snapshot("head", "tree"), "checks:1",
    "session:native-review-api:10", "session:ordered-review:12", 13, Some("issuing-context"), None, selectedEvidence = Some(true))
  private val _resource = WorkflowRetainedWork.resource(WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema,
    "sm-workflow", "GoalPhaseWorkflow", "1", _binding.session, _binding.continuation, _binding.revision.toString,
    GoalPhaseNativeRun.completionOperation.operation, GoalPhaseNativeWork.inputCodec.typeIdentity))
  private def _issued(change: Change): V.GoalPhaseAdvanceResult = {
    val plan = V.GoalPhaseOrderedPlan("plan", "1", "phase", "repo",
      Vector(V.GoalPhaseOrderedStep("step", "review change", change.files.map(_._1), Vector.empty, Vector.empty, None, None)), Vector.empty,
      10, None, None, Vector.empty, None, None, None, None, None)
    val check = V.GoalPhaseNativeCheckReceipt("compile", "exited", Some(0), "", "",
      Some(V.WorkflowSbtValidationFacts("compile", "succeeded", None, None, None)), None, None)
    val review = V.GoalPhaseNativeReviewContext(change.files.map(_._1), change.diff, Vector(check), None, Vector.empty, Vector.empty, Vector.empty, None, None)
    val snapshot = V.GoalPhaseNativeSnapshot("head", "tree")
    val work = V.GoalPhaseWorkView("ReviewStep", "review change", Some("step"), plan, snapshot, Vector.empty,
      Some(snapshot), Some(_binding.checksReceipt), None, Some(review), None, None, None, None, None, None, Vector.empty, None, None, None)
    val operation = GoalPhaseNativeRun.completionOperation.operation
    val context = V.WorkflowIssuedWorkContext("review", "schema",
      Record.dataAuto("workflowIdentity" -> "GoalPhaseWorkflow", "workflowRevision" -> "1", "instanceIdentity" -> _binding.session),
      _binding.session, _binding.continuation, _binding.revision.toString, operation, Record.empty,
      Some(GoalPhaseNativeWork.inputCodec.typeIdentity), Some("GoalPhaseWorkResult"),
      Record.dataAuto("summary" -> ("Apply the plan. " + GoalPhaseApiReview.stepReviewPurpose(focused = false) + "Review stays read-only.")),
      Record.empty, Record.empty, Record.dataAuto("operation" -> operation),
      Record.dataAuto("disposition" -> Record.dataAuto("placement" -> "DELEGATED", "independence" -> "REQUIRED")))
    NativeWorkflowOperationOutput.goalWait(_binding.session, "fixture", "fixture").copy(kind = "Request", work = Some(work),
      issuedWorkContext = Some(context), submitOperation = Some(operation), submitSessionId = Some(_binding.session))
  }
  private def _selected(change: Change): GoalPhaseApiReview.SelectedReview = new GoalPhaseApiReview.SelectedReview(_issued(change), _resource, None, true, () =>
    Consequence.success(ReviewEvidenceSelection.request(change.input, change.index)))
  private def _divided(change: Change, tokens: Long = _tokens, limit: Int = _limit): Either[String, GoalPhaseApiReview.SplitReview] =
    _selected(change).splitC(limit, tokens).toOption.getOrElse(fail("The review was not divided"))
  private def _json(text: String): Json = io.circe.parser.parse(text).fold(e => fail(e.message), identity)
  private def _judgment(outcome: String, findings: Vector[String] = Vector.empty): Record =
    Record.dataAuto("outcome" -> outcome, "summary" -> "Independent review", "findings" -> findings)
  /** The admitted reply of the verified free route to one send of this review. */
  private def _observe(packet: String, reply: Record, suffix: String = ""): A.Outcome = {
    val binding = _binding.copy(attempt = _binding.attempt + suffix)
    A.genericObservation(binding, WorkflowAiDispatch.GenericOutcome(WorkflowAiDispatch.Disposition.ApiCompleted, None, None,
      None, reply, None, Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> ("resp_split" + suffix.replace(':', '_')),
        "ai.usage.input_tokens" -> "100", "ai.usage.output_tokens" -> "10",
        "ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> binding.attempt,
        "ai.task.disposition" -> "api-completed")), requireAcceptance = false, packet = Some(packet))
  }
  private val _change = _sample(parts = 90)

  "An issued review that is too large for its route" should {
    "find a defect that no group can see, and refuse a verdict while a group is withheld" in {
      Given("a review in groups. One part changes the meaning of a value that another part uses")
      val review = _divided(_change).fold(fail(_), identity)
      review.split.groups.size should be > 2
      val link = review.split.links.find(_.name.startsWith("entrance")).get
      When("each group is judged from its own package")
      val packets = review.split.groups.map(g => review.group(g).getOrElse(fail("The package of a group does not fit")))
      val outcomes = review.split.groups.zip(packets).map((g, packet) => _observe(packet, _judgment("accept"), ":group:" + g.ordinal))
      Then("each package fits, says which part it is, and has every condition")
      packets.zipWithIndex.foreach { (packet, i) =>
        GoalPhaseApiReview.nativeReviewPrompt(packet, _limit).map(_._1.getBytes(UTF_8).length).toOption.get should be <= _limit
        _json(packet).hcursor.downField("split").focus shouldBe Some(Json.obj("role" -> "group".asJson, "ordinal" -> (i + 1).asJson,
          "groups" -> packets.size.asJson))
        GoalPhaseNativeReviewPackage.undecidedConditions(packet) shouldBe Some(Vector.empty)
      }
      outcomes.map(_.status).distinct shouldBe Vector("completed")
      And("the group that uses the value does not have the text that changed it")
      packets(link.used - 1) should not include (_change.index.source(link.declaredIn).get.lines(5))
      And("the joining review names the declaration and its use, so the defect can be reported there")
      val results = review.split.groups.map(g => Result(g.ordinal, true, "accept", "The part is right if " + link.name + " keeps its result", Vector.empty, Vector.empty))
      val (joined, _) = review.joining(results).fold(fail(_), identity)
      joined should (include("link:" + link.name + ":" + link.declaredIn + ":" + link.usedIn) and include("keeps its result"))
      val verdict = _observe(joined, _judgment("repair", Vector(link.name + " no longer accepts zero, but its caller passes zero")))
      verdict.status shouldBe "completed"
      verdict.result.map(_.outcome) shouldBe Some("repair")
      And("without one group there is no joining review at all")
      review.joining(results.init).isLeft shouldBe true
      review.joining(results.init :+ results.last.copy(complete = false)).isLeft shouldBe true
    }

    "send nothing over its token budget" in {
      Given("a budget below the estimate")
      When("the review is divided")
      Then("the reason is kept, and there is no package")
      _divided(_change, tokens = 1000).left.toOption shouldBe Some("the-estimate-exceeds-the-token-budget")
      _divided(_change, limit = 10000000).left.toOption shouldBe Some("the-input-fits-without-a-split")
    }

    "keep the verdict of a group for the same review only" in {
      Given("the completed result of one group")
      val review = _divided(_change).fold(fail(_), identity)
      val packet = review.group(review.split.groups.head).get
      val binding = _binding.copy(attempt = _binding.attempt + ":group:1")
      val outcome = _observe(packet, _judgment("accept"), ":group:1")
      val content = WorkflowEvidenceSplit.Store.content(binding, packet).get
      val stored = WorkflowEvidenceSplit.Store.encode(binding, content, outcome)
      When("the same review is prepared again after an interruption")
      val again = _binding.copy(sourceRevision = 20, attempt = "session:native-review-api:20:group:1", continuation = "session:ordered-review:22", revision = 23)
      val resumed = _divided(_change).fold(fail(_), identity)
      Then("the same input has the same identity, and the result is read instead of sent")
      WorkflowEvidenceSplit.Store.content(again, resumed.group(resumed.split.groups.head).get) shouldBe Some(content)
      WorkflowEvidenceSplit.Store.decode(again, content, stored) shouldBe Some(binding -> outcome)
      And("another group, candidate or set of checks has another identity")
      val other = _binding.copy(candidate = GoalPhaseOrderedProgression.Snapshot("head", "other"))
      Vector(WorkflowEvidenceSplit.Store.content(binding, review.group(review.split.groups(1)).get),
        WorkflowEvidenceSplit.Store.content(other, packet), WorkflowEvidenceSplit.Store.content(binding.copy(checksReceipt = "checks:2"), packet))
        .foreach(_ should not be Some(content))
      WorkflowEvidenceSplit.Store.decode(other, content, stored) shouldBe None
      And("a result that is not complete or was changed does not count")
      val open = A.Outcome("uncertain", "provider-result-unconfirmed")
      WorkflowEvidenceSplit.Store.decode(binding, content, WorkflowEvidenceSplit.Store.encode(binding, content, open)) shouldBe None
      WorkflowEvidenceSplit.Store.decode(binding, content, stored.mapObject(_.add("content", "0".asJson))) shouldBe None
    }
  }

  "An unusable request for evidence" should {
    val packet = _divided(_change).toOption.flatMap(review => review.joining(_results(review.split)).toOption).map(_._1)
    def _asked_(value: Json => Json): Json = Json.obj("outcome" -> "insufficient-context".asJson, "summary" -> "More is needed".asJson, "findings" -> Json.arr(),
      "missingEvidence" -> value(Json.obj("candidate" -> "tree".asJson, "continuation" -> _binding.continuation.asJson, "criterion" -> "AC-01".asJson,
        "checksReceipt" -> _binding.checksReceipt.asJson, "evidence" -> Vector("change:unknown:1").asJson)))

    "tell exactly what is wrong, without new evidence" in {
      Given("a package with evidence that can be requested, and wrong requests")
      val text = packet.get
      val offered = _json(text).hcursor.downField("evidence").downField("manifest").get[Vector[Json]]("available").toOption.get.map(_.hcursor.get[String]("id").toOption.get)
      offered should not be empty
      def _correction_(change: Json => Json): String = {
        val value = _asked_(change)
        GoalPhaseApiReview.reviewMissingItems(text, value, _binding.continuation, "tree", _binding.checksReceipt) shouldBe None
        GoalPhaseApiReview.unusableRequest(text, value) shouldBe true
        GoalPhaseApiReview.requestCorrection(text, value, _ => false)
      }
      When("the correction of each one is built")
      Then("it names the wrong part")
      _correction_(identity) should include("These ids do not exist: [\"change:unknown:1\"]")
      _correction_(_.mapObject(_.add("candidate", "other".asJson))) should include("\"candidate\":\"tree\"")
      _correction_(_.mapObject(_.add("criterion", "AC-77".asJson))) should include("criterion must be one of [\"AC-01\",\"AC-02\"]")
      _correction_(_.mapObject(_.add("evidence", (offered.take(1) ++ offered.take(1)).asJson))) should include("names an id twice")
      _correction_(_ => Json.Null) should include("missingEvidence is absent")
      _correction_(identity).length should be < 600
    }

    "keep every send of the review, its usage and its order" in {
      Given("an unusable request, its unusable correction, and a verdict of the free route")
      val text = packet.get
      val wrong = Record.dataAuto("outcome" -> "insufficient-context", "summary" -> "More is needed", "findings" -> Vector.empty[String],
        "missingEvidence" -> Record.dataAuto("candidate" -> "tree", "evidence" -> Vector("change:unknown:1")))
      val first = _observe(text, wrong)
      val second = _observe(text, wrong, A.correctionSend)
      val third = _observe(text, _judgment("repair", Vector("A defect")), A.freeSend)
      first.reason shouldBe "review-context-incomplete"
      When("they become one outcome")
      val outcome = A.answeredBy(A.freeSend, Vector("" -> first, A.correctionSend -> second), third)
      Then("the verdict is bound to the send that gave it, and all tokens count")
      A.validOutcome(_binding, outcome) shouldBe true
      A.answering(_binding, outcome).attempt shouldBe _binding.attempt + A.freeSend
      A.usedTokens(outcome) shouldBe Some(330L)
      A.usedTokens(A.answeredBy(A.freeSend, Vector("" -> first.copy(receipt = None)), third)) shouldBe None
      A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(outcome)))).map(_.outcome) shouldBe Right(Some(outcome))
      And("sends in another order, repeated or unknown sends are refused")
      A.validOutcome(_binding, A.answeredBy(A.correctionSend, Vector("" -> first, A.freeSend -> third), second)) shouldBe false
      A.validOutcome(_binding, A.answeredBy(A.freeSend, Vector("" -> first, A.freeSend -> second), third)) shouldBe false
      A.validOutcome(_binding, outcome.copy(answered = Some(":other:1"))) shouldBe false
      And("an outcome of one send is written as before")
      A.codec.encode(A.Attempt(_binding, Some(third.copy(receipt = None, status = "uncertain", reason = "provider-result-unconfirmed", result = None))))
        .noSpaces should not include "answered"
    }
  }

  "One changed excerpt" should {
    "be divided into exact excerpts of the candidate" in {
      Given("a new source that is larger than the room of a group")
      val change = _sample(1, 60, 80)
      val item = change.request.collection.items.find(_.identity.startsWith("change:")).get
      When("it is divided")
      val parts = divide(item, 8000, change.index).get
      Then("each piece is a real excerpt of the candidate")
      parts.size should be > 1
      parts.foreach(_.fact match {
        case Fact.Excerpt(Location(path, Some(range)), content) =>
          content.text shouldBe change.index.source(path).get.lines.slice(range.firstLine - 1, range.lastLine).mkString("\n")
        case other => fail(other.toString)
      })
    }
  }
}

/** The evidence that a repair requests by its ids or line numbers, and the sends of one repair route. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class RepairEvidenceRequestSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import GoalPhaseNativeProgramRepair.given
  import NativeIncludedWorkAttempt as N

  private val _tree = "a" * 40
  private val _order = "src/main/scala/sample/Order.scala"
  private val _tax = "src/main/scala/sample/Tax.scala"
  private val _spec = "src/test/scala/sample/OrderSpec.scala"
  private val _order_text = "package sample\n\nobject Order {\n  def total(value: Int): Int = value + Tax.rate(value) + 1\n  def name: String = \"order\"\n" +
    "  // other line\n" * 60 + "}\n"
  private val _tax_text = "package sample\n\nobject Tax {\n  def rate(value: Int): Int = value * 2\n" + "  // tax line\n" * 60 + "}\n"
  private val _index = Index.of(Vector(SourceFile(_order, "blob:order", _order_text), SourceFile(_tax, "blob:tax", _tax_text)))
  private val _blob = GoalPhaseBoundedContext.blobId(_tree, _order_text).get
  private def _available(id: String, path: String, first: Int, last: Int): Json =
    Json.obj("id" -> id.asJson, "path" -> path.asJson, "lines" -> Vector((first, last)).asJson)
  private val _own_id = "definition:" + _order + ":5"
  private val _tax_id = "definition:" + _tax + ":4"
  /** The repair owns `Order.scala` only, and its first input shows lines 1 to 4. */
  private val _material = {
    val packet = Json.obj("candidate" -> _tree.asJson, "continuation" -> "work".asJson,
      "failedCheck" -> Json.obj("identity" -> "test".asJson, "testEvidence" -> Json.obj("available" -> Json.arr(
        _available(_own_id, _order, 3, 6), _available(_tax_id, _tax, 3, 4)))),
      "candidatePaths" -> Vector(_order).asJson,
      "sourceRanges" -> Json.arr(Json.obj("path" -> _order.asJson, "blob" -> _blob.asJson, "firstLine" -> 1.asJson, "lastLine" -> 4.asJson,
        "text" -> _order_text.split("\n", -1).take(4).mkString("\n").asJson)))
    GoalPhaseNativeProgramRepair.Material("head", _tree, 1, 2, Vector.empty, Vector(GoalPhaseNativeProgramRepair.SourceFile(_order, _order_text)),
      "retained-work", 100000, Some("bounded"), Some("instructions\n" + packet.noSpaces), followupSlotsVersion = Some(7))
  }
  private val _binding = N.Binding("session", 1, "phase-repair", "work", _tree, _material.asJson)
  private def _request(ids: Vector[String], ranges: Vector[(String, Int, Int)] = Vector.empty, change: Json => Json = identity): Json =
    Json.obj("outcome" -> "insufficient-context".asJson, "missingEvidence" -> change(Json.obj("candidate" -> _tree.asJson, "continuation" -> "work".asJson,
      "reason" -> "need the definition".asJson, "evidence" -> ids.asJson, "ranges" -> ranges.map((path, first, last) =>
        Json.obj("path" -> path.asJson, "firstLine" -> first.asJson, "lastLine" -> last.asJson)).asJson)))
  private def _asked(result: Json): Option[N.MissingEvidence] = N.missingEvidence(_binding, result)

  "A repair" should {
    "request several ids at once, and get edit permission only for its own files" in {
      Given("one offered declaration of an owned file, and one of an unowned file")
      val request = _request(Vector(_own_id, _tax_id), Vector((_order, 20, 22)))
      When("the request is read")
      val missing = _asked(request).getOrElse(fail("The request was refused"))
      Then("lines of the owned file are ranges, and the others are only for reading")
      missing.ranges.map(r => (r.path, r.firstLine, r.lastLine)) shouldBe Vector((_order, 3, 6), (_order, 20, 22))
      missing.readOnly.map(r => (r.path, r.firstLine, r.lastLine)) shouldBe Vector((_tax, 3, 4))
      And("lines of the first input are not sent again")
      val packet = GoalPhaseNativeProgramRepair.prepareRepairFollowup(_binding, _material, request, 100000, includePrior = false).fold(fail(_), identity)
      val rows = io.circe.parser.parse(packet.encoded).toOption.get.hcursor.get[Vector[Json]]("ranges").toOption.get
      rows.map(r => r.hcursor.get[Int]("firstLine").toOption.get -> r.hcursor.get[Int]("lastLine").toOption.get) shouldBe Vector(5 -> 6, 20 -> 22)
      And("the text of the unowned file is exact, and says that it cannot be edited")
      val text = GoalPhaseNativeProgramRepair.readOnlyText(_index, missing.readOnly).get
      text should (include("Do not edit these files") and include("def rate(value: Int): Int = value * 2") and include("\"blob\":\"blob:tax\""))
    }

    "request only evidence of another file" in {
      Given("a request without any line range")
      val request = _request(Vector(_tax_id))
      When("the addition is prepared")
      val packet = GoalPhaseNativeProgramRepair.prepareRepairFollowup(_binding, _material, request, 100000).fold(fail(_), identity)
      Then("it gives no line that can be edited")
      io.circe.parser.parse(packet.encoded).toOption.get.hcursor.get[Vector[Json]]("ranges").toOption shouldBe Some(Vector.empty)
      GoalPhaseNativeProgramRepair.readOnlyRequest(_binding, N.Outcome("returned-unusable", "provider-context-incomplete", None, Some(request)))
        .map(_.path) shouldBe Vector(_tax)
      And("lines that the candidate does not have refuse the request")
      GoalPhaseNativeProgramRepair.readOnlyText(_index, Vector(N.MissingRange(_tax, 60, 900))) shouldBe None
      GoalPhaseNativeProgramRepair.readOnlyText(_index, Vector(N.MissingRange("other.scala", 1, 2))) shouldBe None
    }

    "not get unknown, repeated or crossed evidence" in {
      Given("requests that differ in one part from a valid one")
      _asked(_request(Vector(_tax_id))) should not be empty
      When("they are read")
      Then("each one is refused as a whole")
      _asked(_request(Vector(_tax_id, "definition:unknown:1"))) shouldBe None
      _asked(_request(Vector(_tax_id, _tax_id))) shouldBe None
      _asked(_request(Vector.empty)) shouldBe None
      _asked(_request(Vector(_tax_id), Vector((_tax, 1, 2)))) shouldBe None
      _asked(_request(Vector(_tax_id), change = _.mapObject(_.add("candidate", "other".asJson)))) shouldBe None
      _asked(_request(Vector(_tax_id), change = _.mapObject(_.add("extra", "x".asJson)))) shouldBe None
      And("a request of the earlier form keeps its meaning")
      _asked(_request(Vector.empty, Vector((_order, 20, 22)), _.mapObject(_.remove("evidence")))).map(_.ranges.size) shouldBe Some(1)
    }
  }

  "A result of a repair" should {
    import GoalPhaseFixIssues.{Disposition, Issue}
    def _schema_(material: GoalPhaseNativeProgramRepair.Material): Json =
      io.circe.parser.parse(GoalPhaseNativeProgramRepair.task(_binding.copy(input = material.asJson), "").schema.toJsonStringC.toOption.get).toOption.get
    def _required_(schema: Json): Vector[String] = schema.hcursor.get[Vector[String]]("required").toOption.get
    def _edit_(schema: Json): Vector[String] =
      schema.hcursor.downField("properties").downField("files").downField("items").get[Vector[String]]("required").toOption.get
    def _reported_(conditions: Int): GoalPhaseNativeProgramRepair.Material = {
      val packet = io.circe.parser.parse(_material.issuedPrompt.get.linesIterator.toVector.last).toOption.get.mapObject(_.add("acceptance",
        Json.obj("conditions" -> Vector.fill(conditions)(Json.obj("identity" -> "condition".asJson)).asJson)))
      _material.copy(issuedPrompt = Some("instructions\n" + packet.noSpaces))
    }

    "need every field that its admission reads" in {
      Given("a request with selected lines, and one with complete files")
      When("their schemas are read")
      Then("an edit of selected lines names its lines and its original text")
      _edit_(_schema_(_material)) shouldBe Vector("path", "blob", "firstLine", "lastLine", "expected", "replacement")
      _edit_(_schema_(_material.copy(promptForm = Some("full")))) shouldBe Vector("path", "replacement")
      And("a report is needed exactly when a condition applies to the repair")
      _required_(_schema_(_reported_(2))) should contain ("acceptance")
      _required_(_schema_(_reported_(0))) should not contain "acceptance"
      _schema_(_reported_(0)).hcursor.downField("properties").downField("acceptance").focus shouldBe None
    }

    "keep the report of an earlier repair only while nothing has judged it since" in {
      Given("assigned issues in every state")
      val states = Gen.zip(Gen.oneOf("OPEN", "REOPENED"), Gen.option(Gen.oneOf("FIXED", "UNRESOLVED", "NOT_REVIEWED", "RECURRING")), Gen.oneOf(true, false))
      When("a result names some of them")
      val outcome = Test.check(Test.Parameters.default.withMinSuccessfulTests(200), Prop.forAll(Gen.listOfN(5, states)) { rows =>
        val issues = rows.toVector.zipWithIndex.map { case ((status, latest, _), index) =>
          Issue(s"issue-$index", "repository", "step", "REVIEW", None, "summary", "evidence", status, latest) }
        val named = rows.toVector.zipWithIndex.collect { case ((_, _, true), index) => Disposition(s"issue-$index", "FIXED", "corrected", None) }
        val result = GoalPhaseNativeProgramRepair.withEarlierFixes(issues, named)
        val kept = result.drop(named.size)
        val submitted = GoalPhaseNativeWork.Result("completed", "summary", Vector.empty, issueReport = Some(GoalPhaseFixIssues.Report(result)))
        val report = GoalPhaseAcceptanceBoundary.Report(Vector.empty, Vector("not used"))
        val answer = Json.obj("acceptance" -> report.asJson)
        val older = submitted.copy(acceptance = Some(report), issueReport = Some(GoalPhaseFixIssues.Report(named)))
        val forms = GoalPhaseNativeProgramRepair.recordedForms(submitted, Vector(Json.obj(), answer))
        forms.head == submitted && forms.contains(older) && !forms.contains(older.copy(summary = "another")) &&
        !GoalPhaseNativeProgramRepair.recordedForms(submitted, Vector(Json.obj())).exists(_.acceptance.nonEmpty) &&
        result.take(named.size) == named && kept.map(_.issueIdentity) == (if (named.isEmpty) Vector.empty else issues.filter(issue =>
          issue.status == "OPEN" && issue.latestDisposition.contains("FIXED") && !named.exists(_.issueIdentity == issue.identity)).map(_.identity)) &&
          kept.forall(_.rationale.contains("did not judge"))
      })
      Then("exactly the open issues that were reported FIXED are added, and a record from before this rule stays recognizable")
      outcome.passed shouldBe true
    }

    "ignore only the empty form of a request" in {
      Given("the request fields of a completed result")
      val empty = Json.obj("candidate" -> _tree.asJson, "continuation" -> "work".asJson, "reason" -> "nothing".asJson, "ranges" -> Json.arr())
      When("they ask for nothing, or for evidence")
      Then("a real request still refuses the completed result")
      GoalPhaseNativeProgramRepair.requestsNothing(empty) shouldBe true
      GoalPhaseNativeProgramRepair.requestsNothing(empty.mapObject(_.add("evidence", Json.arr()))) shouldBe true
      GoalPhaseNativeProgramRepair.requestsNothing(empty.mapObject(_.add("evidence", Vector(_tax_id).asJson))) shouldBe false
      GoalPhaseNativeProgramRepair.requestsNothing(empty.mapObject(_.add("ranges", Json.arr(Json.obj("path" -> _order.asJson))))) shouldBe false
      GoalPhaseNativeProgramRepair.requestsNothing("text".asJson) shouldBe false
    }
  }

  "The repair of a compiler error" should {
    val use = "src/main/scala/sample/Use.scala"
    val text = "package sample\n\nimport sample.first.*\nimport sample.second.*\n\nobject Use {\n" + "  // unrelated\n" * 60 +
      "  val result: Item = Item(1)\n}\n"
    val line = 67
    val files = Vector(use -> text, "src/main/scala/sample/First.scala" -> "package sample.first\n\nfinal case class Item(value: Int)\n",
      "src/main/scala/sample/Second.scala" -> "package sample.second\n\nfinal case class Item(value: Int)\n")
    val index = Index.of(files.map((path, content) => SourceFile(path, "blob:" + path, content)))
    def _context_(code: String, message: String): CompilerCauseRepair.Context = {
      val found = CompilerCauseRepair.causes(files, Vector(CompilerCauseRepair.Finding(use, line, Some(15), Some(code), Some("Item"), message)))
      val context = CompilerCauseRepair.context(_tree, files, found.head).fold(reason => fail(reason), identity)
      CompilerCauseRepair.enrich(context, "", Right(index), "request", 100000).context
    }
    val ambiguous = "Reference to Item is ambiguous. It is both imported by import sample.first.*\nand imported subsequently by import sample.second.*"
    def _imports_(context: CompilerCauseRepair.Context): Vector[(Int, Int)] =
      GoalPhaseNativeProgramRepair.withImports(context, files, _ => true).ranges.filter(_.path == use).map(r => r.firstLine -> r.lastLine)
        .filter(_._2 < 10)

    "let the imports be corrected, where such an error often starts" in {
      Given("an ambiguous name, a missing name, a missing member and a type mismatch far below the imports")
      When("the request is prepared")
      Then("the imports of the file can be edited, but not for an unrelated error")
      _imports_(_context_("E049", ambiguous)) shouldBe Vector(3 -> 4)
      _imports_(_context_("E006", "Not found: Item")) shouldBe Vector(3 -> 4)
      _imports_(_context_("E008", "value half is not a member of Int")) shouldBe Vector(3 -> 4)
      _imports_(_context_("E007", "Found:    (1 : Int)\nRequired: String")) shouldBe Vector.empty
    }

    "keep its request when the imports do not fit" in {
      Given("a request that has no room for more lines")
      val context = _context_("E049", ambiguous)
      When("the imports are added")
      Then("the request stays as it was")
      GoalPhaseNativeProgramRepair.withImports(context, files, _ => false) shouldBe context
    }
  }

  "The sends of one repair route" should {
    def _facts_(id: String): Option[Json] = Some(Json.obj("openai.response_id" -> ("resp_" + id).asJson, "ai.usage.input_tokens" -> "100".asJson,
      "ai.usage.output_tokens" -> "10".asJson))
    val wrong = Json.obj("outcome" -> "insufficient-context".asJson, "missingEvidence" -> Json.obj("ranges" -> Json.arr()))
    val returned = N.Outcome("returned", "included-provider-result", _facts_("done"), Some(Json.obj("outcome" -> "completed".asJson)))
    /** Answers each send with the next result, and keeps what was sent. */
    def _route_(replies: Vector[N.Outcome], binding: N.Binding = _binding): (N.Outcome, Vector[(String, String)]) = {
      var sent = Vector.empty[(String, String)]
      val outcome = N.sendRounds(binding) { (suffix, text) =>
        sent :+= suffix -> text
        replies(sent.size - 1)
      }
      outcome -> sent
    }
    def _refused_(id: String): N.Outcome = N.contextIncomplete(_binding, wrong, _facts_(id))
    def _valid_(id: String): N.Outcome = N.contextIncomplete(_binding, _request(Vector(_tax_id)), _facts_(id))

    "end after one correction" in {
      Given("an unusable request and then a usable one")
      When("the route answers")
      val (outcome, sent) = _route_(Vector(_refused_("a"), _valid_("b")))
      Then("the correction has no evidence, and the usable request is left to the follow-up slot")
      sent.map(_._1) shouldBe Vector("", N.correctionSend)
      sent(1)._2 should (include("could not be used") and include(_tax_id))
      sent(1)._2 should not include "def rate"
      outcome.result should not be empty
      And("every send stays in the outcome with its order")
      outcome.answered shouldBe Some(N.correctionSend)
      outcome.earlier.map(_.map(_.suffix)) shouldBe Some(Vector(""))
      N.answeringIdentity(_binding, outcome) shouldBe N.identity(_binding) + N.correctionSend
      outcome.asJson.as[N.Outcome] shouldBe Right(outcome)
    }

    "not get a second correction" in {
      Given("two unusable requests")
      When("the route answers")
      val (outcome, sent) = _route_(Vector(_refused_("a"), _refused_("b")))
      Then("the route ends without evidence")
      sent.map(_._1) shouldBe Vector("", N.correctionSend)
      outcome.result shouldBe None
      outcome.reason shouldBe "provider-context-incomplete"
    }

    "stay one send for a result and for a valid request" in {
      Given("a result, and a valid request")
      When("they answer")
      Then("nothing is sent twice")
      _route_(Vector(returned)) shouldBe (returned -> Vector("" -> ""))
      _route_(Vector(_valid_("a")))._2.size shouldBe 1
      val prepaid = _binding.copy(input = _material.copy(prepaidRouting = Some(true)).asJson)
      And("a prepaid route gets the same correction as any other route")
      _route_(Vector(_refused_("a"), _refused_("b")), binding = prepaid)._2.map(_._1) shouldBe Vector("", N.correctionSend)
      And("an outcome of one send is written as before")
      returned.asJson.asObject.get.keys.toSet shouldBe Set("status", "reason", "evidence", "result")
    }

    "give the lines of its own request for editing, also in an attempt of an earlier version" in {
      Given("a retained repair whose attempt has its own evidence send")
      val request = _request(Vector(_own_id, _tax_id))
      val first = N.contextIncomplete(_binding, request, _facts_("a"))
      val outcome = returned.copy(answered = Some(N.evidenceSend),
        earlier = Some(Vector(N.EarlierSend("", first.status, first.reason, first.evidence, first.result))))
      val daily = _binding.copy(requestSuffix = Some("repair-daily-1"))
      When("its editable lines are read")
      val ranges = GoalPhaseNativeProgramRepair.followupEditRanges(GoalPhaseNativeProgramRepair.Progress(N.Retained(null, daily, Some(outcome)), _material))
      Then("they are of the owned file only")
      ranges.map(r => (r.path, r.firstLine, r.lastLine)) shouldBe Vector((_order, 3, 6))
    }
  }
}
