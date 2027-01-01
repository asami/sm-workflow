package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.cli.RunMode
import org.goldenport.cncf.component.{ComponentCreate, ComponentDescriptor, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.path.AliasResolver
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.goldenport.record.Record
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseBoundedContext.{Budget, FirstInput, FirstRequest, Reduction, Unfit, checkRound, followupById, prepareFirst}
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Judges whether evidence is sufficient, fits it into the budget of a route and keeps the rest requestable.
  * @since   Dec. 27, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowEvidenceSelectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _candidate = Candidate("sample", "tree-1")
  private val _order = "src/main/scala/sample/Order.scala"
  private val _invoice = "src/main/scala/sample/Invoice.scala"
  private val _instructions = "Judge every condition."
  private val _open = Budget(50000000, 0, 100000000, 22000)

  private def _index(files: Vector[(String, String)]): Index = Index.of(files.map((path, text) => SourceFile(path, "blob:" + path, text)))
  private def _bytes(text: String): Int = text.getBytes(UTF_8).length

  /** An object with many members, of which `total` at line 4 has one changed line. */
  private def _order_text(members: Int): String = "package sample\n\nobject Order {\n  def total(sum: Int): Int =\n    sum - 1\n" +
    (1 to members).map(i => s"  def item$i(value: Int): Int = value + $i // " + "x" * 40 + "\n").mkString + "}\n"
  private val _diff =
    s"""diff --git a/$_order b/$_order
       |--- a/$_order
       |+++ b/$_order
       |@@ -4,2 +4,2 @@ object Order {
       |   def total(sum: Int): Int =
       |-    sum + 1
       |+    sum - 1
       |""".stripMargin
  /** The unchanged caller is wrong after the change. */
  private val _caller = "package sample\n\nobject Invoice {\n  def due(sum: Int): Int = Order.total(sum) + 1\n}\n"

  private def _review(files: Vector[(String, String)], conditions: Vector[ReviewEvidenceSelection.Condition], diff: String = _diff,
    owned: Vector[String] = Vector(_order), calls: Int = 10000): Collection =
    ReviewEvidenceSelection.select(ReviewEvidenceSelection.Input(_candidate, conditions, owned, diff,
      Vector(ReviewEvidenceSelection.Check("compile", Verdict.Passed, "receipt:compile"))),
      new Lookups[Found](_candidate, LookupLimits(calls, 100000), () => 0L), _index(files)).fold(f => fail(f.toString), _.collection)
  private def _condition(text: String, files: Vector[String] = Vector.empty): ReviewEvidenceSelection.Condition =
    ReviewEvidenceSelection.Condition("AC-01", text, Vector.empty, files)
  private def _request(collection: Collection, files: Vector[(String, String)], diff: String = _diff): FirstRequest =
    FirstRequest(collection, changes(diff).fold(fail(_), identity), _index(files), _instructions)
  private def _first(request: FirstRequest, budget: Budget = Budget.free(WorkflowAiDispatch.reviewMaximumBytes)): FirstInput =
    prepareFirst(request, budget).fold(unfit => fail(unfit.toString), identity)
  private def _state(collection: Collection): Sufficiency = assess(collection).head._2
  private def _gaps(value: Sufficiency): String = value match {
    case Sufficiency.Insufficient(gaps, _) => gaps.map(_.detail).mkString("\n")
    case Sufficiency.Sufficient => ""
  }

  // One retained input whose parts have chosen sizes.

  private def _text_item(relation: String, path: String, lines: Int, width: Int, line: Int = 1): (Item, (String, String)) = {
    val text = Vector.tabulate(lines)(i => "// " + relation + " " + i + " " + "y" * width)
    Item(relation + ":" + path + ":" + line, Vector("AC-01"), if (relation == "use") Origin.Inference else Origin.ToolFact, _candidate,
      Fact.Excerpt(Location(path, Some(Range(1, lines))), LanguageText("scala", text.mkString("\n"))),
      Some(confirmed(relation, "blob:" + path))) -> (path -> (text.mkString("\n") + "\n"))
  }
  private final case class Sized(collection: Collection, index: Index) {
    def request: FirstRequest = FirstRequest(collection, Vector.empty, index, _instructions)
    def measured: Int = prepareFirst(request, _open, collection.items).fold(u => fail(u.toString), _.bytes)
  }
  /** Decisive evidence, a complete unchanged file, a named and an unnamed fact. The whole input has exactly `bytes`. */
  private def _sized(bytes: Int, whole: Int, unnamed: Int): Sized = {
    val change = _text_item("change", "a/Change.scala", 50, 40)
    val contract = _text_item("contract", "docs/Contract.md", 40, 40)
    val named = _text_item("definition", "a/Named.scala", 10, 40)
    val other = _text_item("use", "a/Other.scala", unnamed, 40)
    val failure = Item("failure:one", Vector("AC-01"), Origin.ToolFact, _candidate,
      Fact.TestFailure("test", "ASpec", "keeps the total", None, "expected 3 but found 2", Some("3"), Some("2")))
    val diagnostic = Item("diagnostic:one", Vector("AC-01"), Origin.ToolFact, _candidate,
      Fact.Diagnostic(DiagnosticKind.Compiler, Severity.Error, Some("E007"), "Found: Int", None, Vector.empty))
    def _of_(padding: Int): Sized = {
      val text = "// file\n" * whole + "z" * padding + "\n"
      val file = Item("file:a/Whole.scala", Vector("AC-01"), Origin.ToolFact, _candidate, Fact.File("a/Whole.scala", LanguageText("scala", text)))
      val request = Request(TaskKind.Review, _candidate, Vector(Requirement("AC-01", "The rule of a/Named.scala holds", Vector.empty)))
      Sized(Collection(request, Vector(change, contract, named, other).map(_._1) ++ Vector(file, failure, diagnostic), Vector.empty),
        _index(Vector(change, contract, named, other).map(_._2) :+ ("a/Whole.scala" -> text)))
    }
    _of_(bytes - _of_(0).measured)
  }
  private val _kept = Vector("change:a/Change.scala:1", "contract:docs/Contract.md:1", "failure:one", "diagnostic:one")

  "The manifest of a first input" should {
    "account for every changed path, every condition and all evidence that is not sent" in {
      Given("a changed, a deleted, a renamed and a binary file, and two conditions")
      val diff = _diff + "diff --git a/old/Gone.scala b/old/Gone.scala\ndeleted file mode 100644\n--- a/old/Gone.scala\n+++ /dev/null\n@@ -1 +0,0 @@\n-object Gone\n" +
        "diff --git a/a.md b/b.md\nsimilarity index 100%\nrename from a.md\nrename to b.md\n" +
        "diff --git a/logo.png b/logo.png\nindex 1..2 100644\nBinary files a/logo.png and b/logo.png differ\n"
      val files = Vector(_order -> _order_text(30), _invoice -> _caller, "b.md" -> "# B\n")
      val collection = _review(files, Vector(_condition("The total is right"), ReviewEvidenceSelection.Condition("AC-02", "The stock is right")), diff)
      When("the first input is prepared")
      val first = _first(_request(collection, files, diff))
      Then("each path has its state and the evidence that shows it")
      first.manifest.changed.map((c, shown) => (c.path, c.state, shown.nonEmpty)) shouldBe Vector((_order, "modified", true),
        ("old/Gone.scala", "deleted", true), ("b.md", "modified, is renamed from a.md", false), ("logo.png", "binary, has no changed line", false))
      first.text should include("object Gone")
      And("a path without evidence is a gap in the input")
      Vector("old/Gone.scala is deleted", "b.md is renamed from a.md", "logo.png has a binary change").foreach(first.text should include(_))
      And("both conditions are judged, and every item is sent or can be requested")
      first.manifest.conditions.map(_._1) shouldBe Vector("AC-01", "AC-02")
      (first.supplied ++ first.manifest.available.flatMap(_.items) ++ first.manifest.repeated.map(_._1)).sorted shouldBe collection.items.map(_.identity).sorted
    }

    "account for all evidence at every size of the budget" in {
      Given("inputs of random size and random limits")
      val property = Prop.forAll(Gen.choose(1, 300), Gen.choose(1, 300), Gen.choose(12000, 90000)) { (whole, unnamed, limit) =>
        val sized = _sized(100000, whole, unnamed)
        prepareFirst(sized.request, Budget(limit, 0, 1000000, 22000), sized.collection.items) match {
          case Right(first) => first.bytes <= limit && _kept.forall(first.supplied.contains) &&
            (first.supplied ++ first.manifest.available.flatMap(_.items) ++ first.manifest.repeated.map(_._1)).sorted == sized.collection.items.map(_.identity).sorted
          case Left(Unfit.InputBytes(measured, room)) => measured > room
          case Left(_) => false
        }
      }
      When("they are prepared")
      val checked = Test.check(Test.Parameters.default.withMinSuccessfulTests(30), property)
      Then("nothing disappears, and the decisive evidence stays")
      withClue(checked.status.toString)(checked.passed shouldBe true)
    }
  }

  "The sufficiency of evidence" should {
    "allow a decision on excerpts of a file larger than the free-route limit" in {
      Given("a change in a source of more than 512 KiB")
      val text = _order_text(7000)
      _bytes(text) should be > 512 * 1024
      val files = Vector(_order -> text, _invoice -> _caller)
      val collection = _review(files, Vector(_condition("The total is right")))
      When("the first input is prepared for the local model")
      val first = _first(_request(collection, files), Budget.local)
      Then("the condition can be decided, although unrelated lines are not sent")
      first.manifest.conditions shouldBe Vector("AC-01" -> Sufficiency.Sufficient)
      first.bytes should be < 10000
      first.text should not include "item6000"
      And("the unchanged declarations stay available")
      first.manifest.available.map(_.relation) should contain("outline")
    }

    "refuse a decision when a gap concerns the condition" in {
      Given("a name with several definitions, and one condition that mentions it and one that uses the same common word")
      val files = Vector(_order -> _order_text(1).replace("sum - 1", "check(sum)"),
        "src/main/scala/sample/Rules.scala" -> "package sample\n\nclass Rules {\n  def check(a: Int): Int = a\n}\nclass Other {\n  def check(a: Int): Int = a\n}\n")
      val diff = _diff.replace("+    sum - 1", "+    check(sum)")
      val gap = Gap("AC-01", None, GapReason.Partial, "names with several definitions: check", Effect.Names(Vector("check")))
      def _judged_(text: String): Sufficiency = {
        val collection = _review(files, Vector(_condition(text)), diff)
        _state(collection.copy(gaps = Vector(gap)))
      }
      When("both are judged")
      Then("only the condition about the declaration is refused")
      _gaps(_judged_("The result of `check` is used")) should include("several definitions")
      _gaps(_judged_("The result of Rules.check is used")) should include("several definitions")
      _judged_("The tests check the result") shouldBe Sufficiency.Sufficient
      And("a refused lookup, a missing check and a binary change concern every condition")
      _gaps(_state(_review(files, Vector(_condition("Any")), diff, calls = 0))) should include("not searched")
      _gaps(_state(_review(files, Vector(_condition("Any")), diff + "diff --git a/logo.png b/logo.png\nBinary files a/logo.png and b/logo.png differ\n"))) should
        include("binary change")
    }

    "require complete files for a condition about them, an undivided source and an unknown impact" in {
      Given("a condition about a whole file, a changed source with unbalanced braces and an unchanged one that names the change")
      val whole = Vector(_order -> _order_text(3), _invoice -> _caller)
      val broken = Vector(_order -> _order_text(3).replace("sum - 1", "sum - 1 }}}"), _invoice -> _caller)
      val hidden = Vector(_order -> _order_text(3), _invoice -> (_caller + "}}}\n"))
      val change = _diff.replace("+    sum - 1", "+    sum - 1 }}}")
      When("the evidence is selected")
      val about = _review(whole, Vector(_condition("The file has no unused member", Vector(_order))))
      val undivided = _review(broken, Vector(_condition("The total is right")), change)
      val unknown = _review(hidden, Vector(_condition("The total is right")))
      Then("each complete file is part of the evidence, and the decision rests on it")
      Vector(about -> _order, undivided -> _order, unknown -> _invoice).foreach { (collection, path) =>
        collection.items.map(_.identity) should contain("file:" + path)
        _state(collection) shouldBe Sufficiency.Sufficient
        val without = collection.copy(items = collection.items.filterNot(_.identity.startsWith("file:")))
        _state(without) shouldBe Sufficiency.Insufficient(Vector.empty, Vector(path))
      }
      And("the first input contains the file, or the work is refused with its size")
      _first(_request(about, whole)).supplied should contain("file:" + _order)
      val large = Vector(_order -> _order_text(9000))
      val wide = _review(large, Vector(_condition("The file has no unused member", Vector(_order))))
      prepareFirst(_request(wide, large), Budget.free(524288)) match {
        case Left(Unfit.InputBytes(measured, room)) =>
          room shouldBe 524288 - 131072
          measured should be > 524288
        case other => fail(other.toString)
      }
      And("a file that the candidate lacks keeps the condition open")
      _gaps(_state(_review(whole, Vector(_condition("The file is right", Vector("absent.scala")))))) should include("absent.scala")
    }

    "supply or report an unchanged caller with a defect" in {
      Given("a caller through the owner and a caller through a value of unknown type")
      val files = Vector(_order -> _order_text(3), _invoice -> _caller,
        "src/main/scala/sample/Report.scala" -> "package sample\n\nobject Report {\n  def show(order: Any): Int = make(order).total(3)\n}\n")
      val collection = _review(files, Vector(_condition("Every caller of Order.total is right")))
      When("the first input is prepared")
      val first = _first(_request(collection, files))
      Then("the first caller is sent, because the condition names the declaration")
      first.text should include("Order.total(sum) + 1")
      And("the second one is supplied or counted in a gap")
      (first.text.contains("make(order).total(3)") || collection.gaps.exists(_.detail.contains("total ("))) shouldBe true
      And("a condition that names nothing can request the caller")
      val silent = _review(files, Vector(_condition("The behaviour is right")))
      val other = _first(_request(silent, files))
      val line = other.manifest.available.find(a => a.relation == "use" && a.source.contains(_invoice)).getOrElse(fail("no caller"))
      followupById(other, _request(silent, files), _candidate, Vector(line.id), _instructions).map(_.encoded).getOrElse("") should include("Order.total(sum) + 1")
    }
  }

  /** A review with `count` unchanged callers of the changed member, each in its own file. */
  private def _callers(count: Int): Vector[(String, String)] = Vector(_order -> _order_text(1)) ++ (1 to count).map(i =>
    s"src/main/scala/sample/Use$i.scala" -> s"package sample\n\nobject Use$i {\n  def value(sum: Int): Int = Order.total(sum) + $i\n}\n")
  /** The judgement of the only condition when a small input leaves no room for the possible uses. */
  private def _judged_without(collection: Collection, files: Vector[(String, String)], diff: String = _diff): Sufficiency = {
    val request = _request(collection, files, diff)
    prepareFirst(request, _tight(request)).fold(u => fail(u.toString), _.manifest.conditions.head._2)
  }
  private def _decidable(first: FirstInput): Boolean = first.manifest.conditions.forall(_._2 == Sufficiency.Sufficient)
  /** The room for the smallest input, whose list is brief, and enough for a follow-up. */
  private def _tight(request: FirstRequest, spare: Int = 0): Budget = prepareFirst(request, Budget(10, 0, 131072, 22000)) match {
    case Left(Unfit.InputBytes(measured, _)) => Budget(measured + spare + 100000, 100000, 131072, 22000)
    case other => fail(other.toString)
  }

  "Evidence that is not in the input" should {
    "keep a condition open that names it, until it is requested" in {
      Given("15 unchanged callers and conditions that name the member, its owner and its file")
      val files = _callers(15)
      Vector("Every caller of Order.total is right", "Every caller of Order is right", "The callers of Order.scala are right",
        "Order.totalの呼び出しは正しい").foreach { text =>
        val collection = _review(files, Vector(_condition(text)))
        val request = _request(collection, files)
        When("the room holds all of them, and when it does not: " + text)
        val whole = _first(request)
        val small = _first(request, _tight(request, 2500))
        Then("the condition can be decided only with the callers")
        _decidable(whole) shouldBe true
        whole.supplied.count(_.startsWith("use:")) shouldBe 15
        _decidable(small) shouldBe false
        And("the gap names the IDs, and the follow-up closes it")
        val ids = small.manifest.available.map(_.id).filter(id => small.manifest.withheld.exists(_.detail.contains(id)))
        small.text should include(ids.head)
        val part = followupById(small, request, _candidate, ids.tail, _instructions).map(_.encoded).getOrElse("")
        part should include("\"decidable\":false")
        followupById(small, request, _candidate, ids, _instructions).map(_.encoded).getOrElse("") should include("\"decidable\":true")
      }
    }

    "never leave a use that is only counted" in {
      Given("45 callers and 250 lines that name a member of the same name through a value of unknown type")
      val files = _callers(45) :+ ("src/main/scala/sample/Many.scala" ->
        ("package sample\n\nobject Many {\n" + (1 to 250).map(i => s"  def a$i(x: Any): Int = make(x).total($i)\n").mkString + "}\n"))
      val collection = _review(files, Vector(_condition("All callers are right")))
      When("the first input is prepared")
      val first = _first(_request(collection, files))
      Then("every line is supplied or can be requested")
      val all = first.supplied ++ first.manifest.available.flatMap(_.items)
      all.count(_.startsWith("use:")) shouldBe 45
      all.count(_.startsWith("possible:")) shouldBe 250
      And("the many possible uses take one entry for the member, unless a follow-up could not hold them")
      val parts = first.manifest.available.filter(_.relation == "possible")
      parts.size should be < 5
      parts.head.description should include("sample.Order.total in ")
      followupById(first, _request(collection, files), _candidate, Vector(parts.head.id), _instructions).map(_.encoded).getOrElse("") should include("make(x).total(")
    }

    "be found for a changed source without known declarations" in {
      Given("a caller, one that renames the import, and a condition about the callers")
      val renamed = "src/main/scala/sample/Renamed.scala"
      val crlf = "src/main/scala/sample/Crlf.scala"
      val callers = Vector(_invoice -> _caller, renamed -> "package other\n\nimport sample.Order.{total => sumOf}\n\nobject Renamed {\n  def r: Int = sumOf(1)\n}\n",
        crlf -> _caller.replace("Invoice", "Crlf").replace("\n", "\r\n"))
      val text = Vector(_condition("Every caller of Order.total is right"))
      val named = Vector(_condition("Every caller of Order is right"))
      val broken = Vector("sum - 1\u000c", "sum - 1 }}}", "sum - 1\n\tval a = 1").map(code => _order_text(3).replace("sum - 1", code))
      When("the source is unreadable for one of several reasons")
      broken.foreach { order =>
        val files = (_order -> order) +: callers
        val collection = _review(files, text, _diff.replace("+    sum - 1", "+" + order.split("\n")(4)))
        Then("every caller can be requested or is supplied")
        val first = _first(_request(collection, files))
        collection.items.map(_.identity).filter(_.startsWith("possible:")) should contain allOf (s"possible:$_order:$_invoice:4",
          s"possible:$_order:$renamed:6", s"possible:$_order:$crlf:4")
        Vector("Order.total(sum) + 1", "sumOf(1)").foreach(line => first.text should include(line))
        And("the condition is not decidable without them")
        _judged_without(collection, files) shouldBe a[Sufficiency.Insufficient]
        And("a condition that names only the type is treated alike")
        val typed = _review(files, named, _diff.replace("+    sum - 1", "+" + order.split("\n")(4)))
        _first(_request(typed, files)).text should include("sumOf(1)")
        _judged_without(typed, files) shouldBe a[Sufficiency.Insufficient]
      }
      And("a source with line ends of two characters has known declarations and the same uses")
      val files = (_order -> _order_text(3).replace("\n", "\r\n")) +: callers
      val uses = _review(files, text, _diff.linesIterator.map(l => if (l.matches("[ +-] .*")) l + "\r" else l).mkString("\n") + "\n").items.map(_.identity)
      uses.filter(_.startsWith("use:")) shouldBe Vector(s"use:$crlf:4", s"use:$_invoice:4", s"use:$renamed:6")
    }

    "be found for fields and listed names, which have no declaration of their own" in {
      Given("changes of a case class field, of a case in a list, of an enum case and of listed values")
      val use = "src/main/scala/sample/Use.scala"
      val head = "package sample\n\n"
      val cases = Vector(
        ("case class Money(amount: Int, unit: String)", "case class Money(amount: Long, unit: String)", "", "shop.money.amount + 1", "Money.amount"),
        ("case class Money(amount: Int, unit: String)", "case class Money(amount: Long, unit: String)", "", "value.copy(amount = 1)", "Money.amount"),
        ("class Money(val amount: Int)", "class Money(val sum: Int)", "", "shop.money.amount + 1", "Money.amount"),
        ("  case Red, Blue, Green", "  case Red, Green", "enum", "Color.Blue", "Color.Blue"),
        ("  case Blue", "", "enum", "Color.Blue", "Color.Blue"),
        ("  case Blue", "  def next: Int = 2", "enum", "Color.Blue", "Color.Blue"),
        ("  case Blue(depth: Int)", "  case Blue(depth: Long)", "enum", "value.depth", "Blue.depth"),
        ("  val low, high = 1", "  val low, high = 2", "object", "Color.high", "Color.high"),
        ("  val (low, high) = (1, 2)", "  val (low, high) = (1, 3)", "object", "Color.high", "Color.high"))
      When("the evidence is selected, for a source with known and with unknown declarations")
      for {
        (before, after, holder, line, name) <- cases
        broken <- Vector("", "\n}}}")
      } {
        val opening = if (holder.isEmpty) "" else holder + " Color {\n  def id: Int = 1\n"
        val closing = if (holder.isEmpty) "" else "}\n"
        val at = (head + opening).count(_ == '\n') + 1
        val changedtext = if (after.isEmpty) "" else after + "\n"
        val files = Vector(_order -> (head + opening + changedtext + closing + broken), use -> s"${head}object Use {\n  def r(shop: Shop, value: Blue) = $line\n}\n")
        val diff = s"diff --git a/$_order b/$_order\n--- a/$_order\n+++ b/$_order\n" +
          (if (after.isEmpty) s"@@ -${at - 1},2 +${at - 1},1 @@\n   def id: Int = 1\n-$before\n" else s"@@ -$at,1 +$at,1 @@\n-$before\n+$after\n")
        val collection = _review(files, Vector(_condition(s"Every use of $name is right")), diff)
        withClue(before + " | " + line + broken) {
          Then("the line that uses the name is supplied, and the condition is not decidable without it")
          val first = _first(_request(collection, files, diff))
          first.supplied.filter(i => i.startsWith("use:") || i.startsWith("possible:")).exists(_.endsWith(use + ":4")) shouldBe true
          first.text should include(line)
          _judged_without(collection, files, diff) shouldBe a[Sufficiency.Insufficient]
        }
      }
      And("a value of another stated type is no use, but one of a type parameter can be")
      val change = s"diff --git a/$_order b/$_order\n--- a/$_order\n+++ b/$_order\n@@ -3,1 +3,1 @@\n-${cases.head._1}\n+${cases.head._2}\n"
      Vector("value: Other" -> false, "value: Money" -> true, "value: Item" -> true).foreach { (parameter, found) =>
        val files = Vector(_order -> (head + cases.head._2 + "\n"), use ->
          s"${head}case class Other(amount: Int)\n\nclass Use[Item <: Money] {\n  def r($parameter) = value.amount\n}\n")
        withClue(parameter)(_review(files, Vector(_condition("Any")), change).items.map(_.identity).exists(i => i.endsWith(use + ":6")) shouldBe found)
      }
      And("an unchanged field of the same class is not searched")
      val (before, after, _, _, _) = cases.head
      val files = Vector(_order -> (head + after + "\n"), use -> s"${head}object Use {\n  def r(shop: Shop) = shop.money.unit\n}\n")
      _review(files, Vector(_condition("Any")), s"diff --git a/$_order b/$_order\n--- a/$_order\n+++ b/$_order\n@@ -3,1 +3,1 @@\n-$before\n+$after\n")
        .items.map(_.identity).filter(i => i.startsWith("use:") || i.startsWith("possible:")) shouldBe Vector.empty
    }

    "be found for every form of a name that a change removes or declares differently" in {
      Given("an old and a new text of a source, and a line that uses the name")
      val use = "src/main/scala/sample/Use.scala"
      val money = "case class Money(amount: Int)"
      val forms = Vector(
        ("case class Money(rates: Map[Int, Int])", "case class Money(rates: Map[Int, Long])", "shop.money.rates", "Money.rates"),
        ("case class Money(rates: Map[Int,\n  Int])", "case class Money(rates: Map[Int,\n  Long])", "shop.money.rates", "Money.rates"),
        ("case class Money(kind: (Int, Int) = (1, 2))", "case class Money(kind: (Int, Int) = (1, 3))", "shop.money.kind", "Money.kind"),
        ("case class Money(kind: String = \"a\")", "case class Money(kind: String = \"b\")", "shop.money.kind", "Money.kind"),
        ("trait Has { def amount: Int }\ncase class Money(amount: Int = 1) extends Has", "trait Has { def amount: Int }\ncase class Money(amount: Int = 2) extends Has", "has.amount", "Money.amount"),
        (money, "", "shop.money.amount", "Money.amount"),
        ("trait Has { def amount: Int }", "trait Has { def amount: Long }", "shop.has.amount", "Has.amount"),
        ("object Limits {\n  val max = 10; val min = 1\n}", "object Limits {\n  val max = 10; val min = 2\n}", "Limits.min", "Limits.min"),
        ("object Texts {\n  extension (s: String) def shout: Int = 1\n}", "object Texts {\n  extension (s: String) def shout: Int = 2\n}", "shop.name.shout", "Texts.shout"),
        ("extension (s: String) def shout: Int = 1", "extension (s: String) def shout: Int = 2", "shop.name.shout", "Order.shout"),
        ("extension (s: String) def shout: Int = 1", "extension (s: String) def shout: Int = 2", "shout(shop.name)", "Order.shout"),
        ("enum Color {\n  case Red,\n    Blue\n}", "enum Color {\n  case Red\n}", "Color.Blue", "Color.Blue"),
        ("object Pair {\n  val (one, (two: Int, three)) = f(1)\n}", "object Pair {\n  val (one, (two: Int, three)) = f(2)\n}", "Pair.two", "Pair.two"),
        ("object Pair {\n  val Some(two) = f(1)\n}", "object Pair {\n  val Some(two) = f(2)\n}", "Pair.two", "Pair.two"),
        ("object Pair {\n  val one :: two = f(1)\n}", "object Pair {\n  val one :: two = f(2)\n}", "Pair.two", "Pair.two"),
        ("object Pair {\n  val all @ Seq(two) = f(1)\n}", "object Pair {\n  val all @ Seq(two) = f(2)\n}", "Pair.two", "Pair.two"))
      When("the evidence is selected for a changed, an unreadable, a deleted and a test source")
      def _whole_(path: String, old: String, now: String, deleted: Boolean): String = {
        val (a, b) = (linesOf(old), if (now.isEmpty) Vector.empty else linesOf(now))
        s"diff --git a/$path b/$path\n" + (if (deleted) s"deleted file mode 100644\n--- a/$path\n+++ /dev/null\n" else s"--- a/$path\n+++ b/$path\n") +
          s"@@ -1,${a.size} +${if (b.isEmpty) 0 else 1},${b.size} @@\n" + a.map("-" + _ + "\n").mkString + b.map("+" + _ + "\n").mkString
      }
      val head = "package sample\n\nobject First\n"
      for {
        (old, now, line, name) <- forms
        (path, deleted, broken) <- Vector((_order, false, ""), (_order, false, "\n}}}\n"), (_order, true, ""), ("src/test/scala/sample/Fixture.scala", false, ""))
      } withClue(s"$old | $line | $path $deleted $broken") {
        val user = if (path == _order) use else "src/test/scala/sample/Use.scala"
        val text = head + now + "\n" + broken
        val files = (if (deleted) Vector.empty else Vector(path -> text)) :+ (user -> s"${head}object Use {\n  def r(shop: Shop, has: Has) = $line\n}\n")
        val diff = _whole_(path, head + old + "\n", if (deleted) "" else text, deleted)
        val collection = _review(files, Vector(_condition(s"Every use of $name is right")), diff)
        Then("the line is supplied, and the condition is not decidable without it")
        _first(_request(collection, files, diff)).supplied.exists(i => (i.startsWith("use:") || i.startsWith("possible:")) && i.endsWith(user + ":5")) shouldBe true
        _judged_without(collection, files, diff) shouldBe a[Sufficiency.Insufficient]
      }
      And("a new name is not searched, unless it can override an inherited member")
      val base = "src/main/scala/sample/Has.scala" -> s"${head}trait Has {\n  def size: Int\n}\n"
      val plain = "class Box {\n  def id: Int = 1\n}"
      Vector(
        (plain, "class Box {\n  def id: Int = 1\n  def size: Int = 2\n}", false),
        ("class Box {\n  def size: Int = 2\n}", "class Box extends Has {\n  def size: Int = 2\n}", true),
        ("case class Box(size: Int)", "case class Box(size: Int) extends Has", true),
        (plain, "class Box extends\n  Has {\n  def size: Int = 2\n}", true),
        (plain, "class Box extends Other {\n  def id: Int = 1\n  def size: Int = 2\n}", false),
        (plain, "class Box extends Has {\n  def id: Int = 1\n  def size: Int = 2\n}", true),
        (plain, "class Box extends Other {\n  def id: Int = 1\n  override def size: Int = 2\n}", true),
        ("", "final class Store extends Has {\n  def size: Int = 2\n}", true),
        ("", "final class Store {\n  def size: Int = 2\n}", false),
        ("", "final case class Money(size: Int) extends Has", true),
        ("", "final case class Money(size: Int)", false),
        ("case class Money(id: Int) extends Has", "case class Money(id: Int, size: Int) extends Has", true)).foreach { (old, now, found) =>
        val files = Vector(_order -> (head + now + "\n"), base, use -> s"${head}object Use {\n  def r(x: Has) = x.size\n}\n")
        withClue(now)(_review(files, Vector(_condition("Any")), _whole_(_order, head + old + "\n", head + now + "\n", false)).items
          .map(_.identity).exists(i => (i.startsWith("use:") || i.startsWith("possible:")) && i.contains(use)) shouldBe found)
      }
      And("a companion object does not hide its class, before or after it")
      val companion = "object Box {\n  def size: Int = 0\n}"
      def _with_(value: String, first: Boolean): String = if (first) companion + "\n" + value else value + "\n" + companion
      for {
        first <- Vector(true, false)
        (old, now) <- Vector(
          "class Box {\n  def size: Int = 2\n}" -> "class Box extends Has {\n  def size: Int = 2\n}",
          "class Box extends Has {\n  override def size: Int = 2\n}" -> "class Box extends Has {\n}")
      } withClue(s"$first $now") {
        val files = Vector(_order -> (head + _with_(now, first) + "\n"), base, use -> s"${head}object Use {\n  def r(x: Has) = x.size\n}\n")
        _review(files, Vector(_condition("Any")), _whole_(_order, head + _with_(old, first) + "\n", head + _with_(now, first) + "\n", false)).items
          .map(_.identity).exists(i => (i.startsWith("use:") || i.startsWith("possible:")) && i.contains(use)) shouldBe true
      }
      And("a parent can give the name on the line of its type, as a parameter or in a pattern")
      Vector("sealed trait Has { def id: Int; def size: Int }", "abstract class Has(val size: Int)", "trait Has {\n  val (id, size) = f(1)\n}").foreach { parent =>
        val now = "final case class Money(size: Int) extends Has"
        val files = Vector(_order -> (head + now + "\n"), base._1 -> (head + parent + "\n"), use -> s"${head}object Use {\n  def r(x: Has) = x.size\n}\n")
        withClue(parent)(_review(files, Vector(_condition("Any")), _whole_(_order, head, head + now + "\n", false)).items
          .map(_.identity).exists(i => (i.startsWith("use:") || i.startsWith("possible:")) && i.contains(use)) shouldBe true)
      }
      And("the members of a class that holds tests are not searched, because no other file uses them")
      val suite = "src/test/scala/sample/OrderSpec.scala"
      def _suite_(value: Int): String = s"package sample\n\nclass OrderSpec extends AnyWordSpec {\n  val limit = $value\n  \"An order\" should {\n    \"be right\" in {\n      limit shouldBe 1\n    }\n  }\n}\n"
      val files = Vector(suite -> _suite_(2), use -> s"${head}object Use {\n  def r(shop: Shop) = shop.limit\n}\n")
      _review(files, Vector(_condition("Any")), _whole_(suite, _suite_(1), _suite_(2), false)).items.map(_.identity)
        .filter(i => (i.startsWith("use:") || i.startsWith("possible:")) && i.contains(use)) shouldBe Vector.empty
    }

    "stay in a short list however much there is" in {
      Given("1,500 callers in as many files, and a condition that names none")
      val files = _callers(1500)
      val collection = _review(files, Vector(_condition("The behaviour is right")))
      When("the first input is prepared for the local model")
      val first = _first(_request(collection, files), Budget.local)
      Then("the list costs little, and every use is in it")
      first.bytes should be < 30000
      first.manifest.available.flatMap(_.items).count(_.startsWith("use:")) shouldBe 1500
      And("one entry fits into a follow-up")
      val entry = first.manifest.available.filter(_.relation == "use").head
      entry.description should include("files from src/main/scala/sample/Use")
      followupById(first, _request(collection, files), _candidate, Vector(entry.id), _instructions).isRight shouldBe true
      And("an input that is almost full gets a brief list with the same uses")
      val nearly = _callers(15)
      val request = _request(_review(nearly, Vector(_condition("The behaviour is right"))), nearly)
      val complete = _first(request)
      val brief = _first(request, Budget(complete.bytes - 1 + 11000, 11000, 131072, 22000))
      brief.supplied shouldBe complete.supplied
      brief.bytes should be < complete.bytes
      brief.manifest.available.flatMap(_.items).toSet shouldBe complete.manifest.available.flatMap(_.items).toSet
      And("few files keep their own entry with their lines")
      val few = _callers(15)
      val single = _first(_request(_review(few, Vector(_condition("The behaviour is right"))), few))
      single.manifest.available.filter(_.relation == "use").map(_.lines) shouldBe Vector.fill(15)(Vector(4 -> 4))
    }

    "be requested in several rounds that build on each other" in {
      Given("a condition about 400 callers, of which one round holds only a part")
      val files = _callers(400)
      val request = _request(_review(files, Vector(_condition("Every caller of Order.total is right"))), files)
      val first = _first(request, Budget(60000, 45000, 131072, 22000))
      val ids = first.manifest.available.filter(_.relation == "use").map(_.id)
      ids.size should be > 2
      When("the entries are requested one after the other from a provider that retains the rounds")
      val rounds = ids.foldLeft(Vector.empty[GoalPhaseBoundedContext.Followup])((saved, id) =>
        saved :+ followupById(first, request, _candidate, Vector(id), _instructions, retained = true, saved).fold(fail(_), identity))
      Then("only the last round closes the gap")
      rounds.map(_.encoded.contains("\"decidable\":true")) shouldBe Vector.fill(ids.size - 1)(false) :+ true
      And("a round that sends the earlier ones again counts their bytes, and an answered entry is not sent twice")
      followupById(first, request, _candidate, Vector(ids(1)), _instructions, earlier = rounds.take(1)).map(_.bytes) shouldBe
        Right(rounds(1).bytes + first.bytes - _bytes(_instructions) + _bytes(rounds.head.encoded))
      followupById(first, request, _candidate, Vector(ids.head), _instructions, retained = true, rounds.take(1)) shouldBe Left("duplicate-evidence")
      And("a round of another candidate or first input does not count, although its IDs are equal")
      val other = Candidate("sample", "tree-2")
      val moved = request.copy(collection = request.collection.copy(request = request.collection.request.copy(candidate = other),
        items = request.collection.items.map(_.copy(candidate = other))))
      val second = _first(moved, first.budget)
      second.manifest.available.map(_.id) shouldBe first.manifest.available.map(_.id)
      followupById(second, moved, other, ids.takeRight(1), _instructions, retained = true, rounds.init) shouldBe Left("crossed-context")
      followupById(first.copy(text = first.text + " "), request, _candidate, ids.takeRight(1), _instructions, retained = true, rounds.init) shouldBe Left("crossed-context")
    }

    "keep decided a condition whose text was sent once for two conditions" in {
      Given("a contract for one condition that contains the contract of another, and a use that is only listed")
      val (outer, source) = _text_item("contract", "docs/Contract.md", 8, 10)
      val inner = outer.copy(identity = "contract:docs/Contract.md:3", serves = Vector("AC-02"),
        fact = Fact.Excerpt(Location("docs/Contract.md", Some(Range(3, 4))),
          LanguageText("scala", source._2.linesIterator.slice(2, 4).mkString("\n"))))
      val (use, other) = _text_item("use", "a/Other.scala", 5, 10)
      val conditions = Request(TaskKind.Review, _candidate, Vector("AC-01", "AC-02").map(Requirement(_, "The rule holds", Vector.empty)))
      val request = FirstRequest(Collection(conditions, Vector(outer, inner, use), Vector.empty), Vector.empty,
        _index(Vector(source, other)), _instructions)
      val first = _first(request)
      first.supplied shouldBe Vector(outer.identity)
      _decidable(first) shouldBe true
      When("the use is requested")
      val answer = followupById(first, request, _candidate, first.manifest.available.map(_.id), _instructions).fold(fail(_), _.encoded)
      Then("both conditions stay decidable")
      GoalPhaseBoundedContext.undecided(answer) shouldBe Some(Vector.empty)
    }

    "show the removed line that explains a compiler error" in {
      Given("a deleted definition, and an error in the next line")
      val files = Vector(_order -> "package sample\n\nobject Order {\n  def total(sum: Int): Int = {\n    v + sum\n  }\n}\n")
      val diff = s"diff --git a/$_order b/$_order\n--- a/$_order\n+++ b/$_order\n@@ -4,3 +4,2 @@\n   def total(sum: Int): Int = {\n-    val v = 41\n     v + sum\n"
      val finding = Vector(CompilerCauseRepair.Finding(_order, 5, Some(5), Some("E006"), None, "Not found: v"))
      val collection = CompilerEvidence.select(CompilerEvidence.Input(_candidate, finding, diff), new Lookups[Found](_candidate, LookupLimits(100, 1000), () => 0L),
        _index(files)).fold(f => fail(f.toString), _.collection)
      When("the first input is prepared, with and without the removed line")
      val first = _first(_request(collection, files, diff))
      val without = collection.copy(items = collection.items.map(i => if (removedLines(i).isEmpty) i else i.copy(extension = None)))
      Then("the line is in the input, and an input without it is not called complete")
      first.text should include("val v = 41")
      first.manifest.changed.map(_._1.hidden) shouldBe Vector(0)
      _first(_request(without, files, diff)).manifest.changed.map((c, shown) => (c.hidden, shown)) shouldBe Vector((1, Vector.empty))
    }

    "supply the text of a deleted file and refuse a deleted binary file" in {
      Given("a deleted specification and conditions that do not name its path")
      val path = "src/test/scala/sample/GoneSpec.scala"
      val diff = _diff + s"diff --git a/$path b/$path\ndeleted file mode 100644\n--- a/$path\n+++ /dev/null\n@@ -1,2 +0,0 @@\n-class GoneSpec {\n-  limit should be(10) }\n"
      val files = Vector(_order -> _order_text(1))
      Vector("No existing test is removed or weakened", "GoneSpec.scala keeps its cases").foreach { text =>
        When("the smallest input is prepared: " + text)
        val request = _request(_review(files, Vector(_condition(text)), diff), files, diff)
        val first = _first(request, _tight(request))
        Then("it still has the removed text")
        first.text should include("limit should be(10)")
        first.manifest.changed.map((c, shown) => (c.path, shown.nonEmpty)) shouldBe Vector(_order -> true, path -> true)
      }
      And("a deleted binary file has no text, so it blocks")
      val binary = _diff + "diff --git a/logo.png b/logo.png\ndeleted file mode 100644\nBinary files a/logo.png and /dev/null differ\n"
      _gaps(_state(_review(files, Vector(_condition("Any")), binary))) should include("binary change")
    }

    "list the context that a reduction removes" in {
      Given("a changed line of a document with context on both sides")
      val path = "docs/n.md"
      val lines = (1 to 40).map(i => s"line $i " + "w" * 60).toVector
      val diff = s"diff --git a/$path b/$path\n--- a/$path\n+++ b/$path\n@@ -27,7 +27,7 @@\n" +
        lines.slice(26, 29).map(" " + _ + "\n").mkString + "-old\n+" + lines(29) + "\n" + lines.slice(30, 33).map(" " + _ + "\n").mkString
      val files = Vector(path -> (lines.mkString("\n") + "\n"))
      val request = _request(_review(files, Vector(_condition("The text is right")), diff, Vector(path)), files, diff)
      When("the room holds the changed line only")
      val first = _first(request, _tight(request))
      Then("the context has an ID and can be requested")
      first.reductions should contain(Reduction.Context)
      first.text should not include "line 27 "
      val context = first.manifest.available.find(_.relation == "context").getOrElse(fail("no context"))
      followupById(first, request, _candidate, Vector(context.id), _instructions).map(_.encoded).getOrElse("") should (include("line 27 ") and include("line 33 "))
    }

    "never remove the change on which a failed test depends" in {
      Given("a failed test that calls a changed member and creates a type with a changed header")
      val shop = "src/main/scala/sample/Shop.scala"
      val spec = "src/test/scala/sample/ShopSpec.scala"
      val files = Vector(
        shop -> ("package sample\n\nclass Shop(size: Int) {\n  def run(a: Int): Int = a - 1\n" + (1 to 60).map(i => s"  def other$i(a: Int): Int = a\n").mkString + "}\n"),
        spec -> ("package sample\n\nclass ShopSpec extends AnyWordSpec {\n  \"Shop\" should {\n    \"run\" in {\n" +
          "      val shop: Shop = new Shop(2)\n      shop.run(1) shouldBe 2\n    }\n  }\n}\n"))
      val diff = s"diff --git a/$shop b/$shop\n--- a/$shop\n+++ b/$shop\n@@ -3,2 +3,2 @@\n-class Shop {\n-  def run(a: Int): Int = a + 1\n" +
        "+class Shop(size: Int) {\n+  def run(a: Int): Int = a - 1\n"
      val failure = Vector(IncrementalSbtFailureDiagnosis.FailedTest("sample.ShopSpec", "Shop should run", "0 did not equal 2", None,
        Some(IncrementalSbtFailureDiagnosis.TestSite("ShopSpec.scala", 7, None)), Vector.empty, IncrementalSbtFailureDiagnosis.FailedTestSource.values.head))
      val collection = FailedTestEvidence.select(FailedTestEvidence.Input(_candidate, "test", "log", failure, diff, Vector.empty),
        new Lookups[Found](_candidate, LookupLimits(1000, 100000), () => 0L), _index(files)).fold(f => fail(f.toString), _.collection)
      When("nothing fits")
      val result = GoalPhaseBoundedContext.reduce(collection, GoalPhaseBoundedContext.offered(collection), _ => false)
      Then("the hunk of the member and of the header stay")
      val text = encode(collection.copy(items = result.supplied))
      text should (include("a - 1") and include("a + 1") and include("class Shop(size: Int)"))
      And("the manifest tells that the changed file is shown completely")
      val first = _first(_request(collection, files, diff))
      first.manifest.changed.map((c, shown) => (c.path, c.hidden, shown.nonEmpty)) shouldBe Vector((shop, 0, true))
      first.text should not include "\"shown\":false"
      And("a file whose change is only partly shown gives the number of the missing lines")
      val part = collection.copy(items = collection.items.filterNot(_.identity.startsWith("change:")))
      _first(_request(part, files, diff)).manifest.changed.map(_._1.hidden) shouldBe Vector(3)
      And("the work is refused with its size when they do not fit")
      prepareFirst(_request(collection, files, diff), Budget(200, 0, 131072, 22000)) shouldBe a[Left[?, ?]]
    }

    "supply a test body once that is also a helper of another failed test" in {
      Given("two failed tests, where the group of the first one holds the helper that the second one calls")
      val spec = "src/test/scala/sample/GroupSpec.scala"
      val files = Vector(spec -> ("package sample\n\nclass GroupSpec extends AnyWordSpec {\n  \"A group\" should {\n    def helper(): String = \"unique-helper-text\"\n" +
        "    \"run\" in {\n      helper() shouldBe \"a\"\n    }\n  }\n  \"A second\" should {\n    \"run\" in {\n      helper() shouldBe \"b\"\n    }\n  }\n}\n"))
      val diff = "diff --git a/" + spec + " b/" + spec + "\n--- a/" + spec + "\n+++ b/" + spec +
        "\n@@ -5,1 +5,1 @@\n-    def helper(): String = \"old\"\n+    def helper(): String = \"unique-helper-text\"\n"
      def _failed_(test: String, line: Int, calls: Int*) = IncrementalSbtFailureDiagnosis.FailedTest("sample.GroupSpec", test, "no match", None,
        Some(IncrementalSbtFailureDiagnosis.TestSite("GroupSpec.scala", line, None)),
        calls.toVector.map(IncrementalSbtFailureDiagnosis.TestSite("GroupSpec.scala", _, Some("sample.GroupSpec"))), IncrementalSbtFailureDiagnosis.FailedTestSource.values.head)
      When("the evidence is collected")
      val found = FailedTestEvidence.select(FailedTestEvidence.Input(_candidate, "test", "log",
        Vector(_failed_("A group should fail here", 5), _failed_("A second should run", 12, 5)), diff, Vector.empty),
        new Lookups[Found](_candidate, LookupLimits(1000, 100000), () => 0L), _index(files)).fold(f => fail(f.toString), _.collection)
      Then("no helper excerpt lies within a test body that is supplied")
      val ranges = found.items.flatMap(i => i.fact match {
        case Fact.Excerpt(WorkflowEvidenceForm.Location(`spec`, Some(r)), _) if Set("test", "fixture")(i.identity.takeWhile(_ != ':')) =>
          Some((i, r.firstLine, r.lastLine))
        case _ => None
      })
      ranges.combinations(2).exists { case Vector(x, y) => x._2 <= y._2 && y._3 <= x._3 || y._2 <= x._2 && x._3 <= y._3; case _ => false } shouldBe false
      And("the body serves both failures and keeps its changed line")
      val body = ranges.filter((_, a, b) => a <= 5 && 5 <= b).map(_._1)
      body.map(_.serves.toSet) shouldBe Vector(Set("failed-test-1", "failed-test-2"))
      encode(found) should include("unique-helper-text")
    }

    "follow a helper of the test file that has several implementations" in {
      Given("a failed test whose helper has an abstract member with two implementations, and other files with the same names")
      val spec = "src/test/scala/sample/EpisodeSpec.scala"
      def _failed_(implementations: Int): Collection = {
        val files = Vector(spec -> ("package sample\n\nclass EpisodeSpec extends AnyWordSpec {\n  \"An episode\" should {\n    \"end\" in {\n" +
          "      advance() shouldBe \"Terminal\"\n    }\n  }\n  private def advance(): String = answer(\"work\")\n  private trait Episode {\n" +
          "    def answer(work: String): String\n  }\n" + (1 to implementations).map(i =>
            s"  private class Episode$i extends Episode {\n    def answer(work: String): String = work + \"-$i\"\n  }\n").mkString + "}\n")) ++
          (1 to 3).map(i => s"src/main/scala/sample/Other$i.scala" -> s"package sample\n\nclass Other$i {\n  def answer(work: String): String = \"other-$i\"\n}\n")
        val failure = Vector(IncrementalSbtFailureDiagnosis.FailedTest("sample.EpisodeSpec", "An episode should end", "\"work-1\" did not equal \"Terminal\"", None,
          Some(IncrementalSbtFailureDiagnosis.TestSite("EpisodeSpec.scala", 6, None)), Vector.empty, IncrementalSbtFailureDiagnosis.FailedTestSource.values.head))
        FailedTestEvidence.select(FailedTestEvidence.Input(_candidate, "test", "log", failure, "", Vector.empty),
          new Lookups[Found](_candidate, LookupLimits(1000, 100000), () => 0L), _index(files)).fold(f => fail(f.toString), _.collection)
      }
      When("the evidence is collected")
      val found = _failed_(2)
      Then("the implementations of the same file are supplied, and those of other files are not")
      val text = encode(found)
      text should (include("-1") and include("-2") and not include "other-1")
      And("a gap still tells that the text does not decide between them")
      found.gaps.map(_.detail).mkString should include("name with several definitions: answer")
      And("a name with many implementations is only listed")
      val many = _failed_(6)
      many.items.count(_.identity.startsWith("fixture:")) shouldBe 1
      many.gaps.map(_.detail).mkString should include("name with several definitions: answer")
    }
  }

  "The reduction of an input" should {
    "follow the fixed order for the retained sizes and keep the decisive evidence" in {
      Given("inputs of 100,635 and 110,325 bytes for a limit of 100,000 bytes")
      val limit = Budget(100000, 0, 131072, 22000)
      When("they are prepared")
      val results = Vector(100635, 110325).map { size =>
        val sized = _sized(size, 1000, 200)
        sized.measured shouldBe size
        prepareFirst(sized.request, limit, sized.collection.items).fold(u => fail(u.toString), identity)
      }
      Then("the unchanged file goes first, and that is enough")
      results.foreach { first =>
        first.reductions shouldBe Vector(Reduction.UnchangedFiles)
        first.bytes should be <= 100000
        first.supplied should contain allElementsOf (_kept ++ Vector("definition:a/Named.scala:1", "use:a/Other.scala:1"))
        first.manifest.available.map(_.items) shouldBe Vector(Vector("file:a/Whole.scala"))
      }
      And("a smaller room also removes the facts that no condition mentions, and then the others")
      val sized = _sized(110325, 1000, 1000)
      def _steps_(room: Int): (Vector[Reduction], Vector[String]) =
        prepareFirst(sized.request, Budget(room, 0, 131072, 22000), sized.collection.items).fold(u => fail(u.toString), f => f.reductions -> f.supplied)
      val third = _steps_(20000)
      third._1 shouldBe Vector(Reduction.UnchangedFiles, Reduction.UnnamedFacts)
      third._2 should (contain("definition:a/Named.scala:1") and not contain "use:a/Other.scala:1")
      val least = prepareFirst(sized.request, Budget(100, 0, 131072, 22000), sized.collection.items) match {
        case Left(Unfit.InputBytes(measured, _)) => measured
        case other => fail(other.toString)
      }
      _steps_(least) shouldBe (Vector(Reduction.UnchangedFiles, Reduction.UnnamedFacts, Reduction.AddedFacts), _kept)
      And("the hunk, assertion, diagnostic, condition and contract are still in the text")
      val text = prepareFirst(sized.request, Budget(least, 0, 131072, 22000), sized.collection.items).map(_.text).getOrElse("")
      Vector("// change 49", "// contract 39", "expected 3 but found 2", "\"expected\":\"3\"", "Found: Int", "The rule of a/Named.scala holds").foreach(text should include(_))
    }

    "keep an input that fits when enrichment would push it over the limit" in {
      Given("evidence that fits, and added facts that do not")
      val sized = _sized(60000, 10, 700)
      val plain = sized.collection.copy(items = sized.collection.items.filter(i => _kept.contains(i.identity)))
      val fitting = prepareFirst(sized.request.copy(collection = plain), Budget(30000, 0, 131072, 22000)).fold(u => fail(u.toString), identity)
      When("the enriched input is prepared for the same limit")
      val enriched = prepareFirst(sized.request, Budget(30000, 0, 131072, 22000), sized.collection.items).fold(u => fail(u.toString), identity)
      Then("it fits too, and the added facts can be requested")
      fitting.bytes should be <= 30000
      enriched.bytes should be <= 30000
      enriched.supplied should contain allElementsOf _kept
      enriched.manifest.available.map(_.relation) should contain("use")
    }

    "remove repeated text and log lines first and context outside declarations last" in {
      Given("a contract inside a longer one, a repeated log line and a change outside every declaration")
      val lines = (1 to 9).map("line " + _).toVector
      val path = "notes.txt"
      def _excerpt_(relation: String, first: Int, last: Int, serves: String, more: (String, Json)*): Item = Item(relation + ":" + path + ":" + first + "-" + last,
        Vector(serves), Origin.ToolFact, _candidate, Fact.Excerpt(Location(path, Some(Range(first, last))),
          LanguageText("text", lines.slice(first - 1, last).mkString("\n"))), Some(confirmed(relation, "b", more*)))
      val log = Item("failure:one", Vector("A"), Origin.ToolFact, _candidate,
        Fact.TestFailure("test", "S", "t", None, "retry\nretry\nretry\nfailed", Some("1"), Some("2")))
      val change = _excerpt_("change", 1, 7, "A", "added" -> Json.fromString("4"))
      val request = Request(TaskKind.Review, _candidate, Vector("A", "B").map(Requirement(_, "The text is right", Vector.empty)))
      val collection = Collection(request, Vector(change, _excerpt_("contract", 2, 8, "A"), _excerpt_("contract", 3, 4, "B"), log), Vector.empty)
      When("nothing fits")
      val result = GoalPhaseBoundedContext.reduce(collection, collection.items, _ => false)
      Then("equal text is given once and serves both conditions")
      result.steps shouldBe Vector(Reduction.Duplicates, Reduction.Context)
      result.repeated shouldBe Vector("contract:notes.txt:3-4" -> "contract:notes.txt:2-8")
      result.supplied.find(_.identity == "contract:notes.txt:2-8").map(_.serves) shouldBe Some(Vector("A", "B"))
      And("the log keeps its assertion")
      result.supplied.map(_.fact).collect { case f: Fact.TestFailure => (f.message, f.expected, f.actual) } shouldBe
        Vector(("retry (3 times)\nfailed", Some("1"), Some("2")))
      And("the change keeps its changed line")
      result.supplied.find(_.identity == change.identity).map(_.fact) shouldBe
        Some(Fact.Excerpt(Location(path, Some(Range(4, 4))), LanguageText("text", "line 4")))
    }
  }

  "The codec of the evidence" should {
    val basis = Basis(Vector(SourceState("a.scala", "blob-a"), SourceState("b.scala", "blob-b")), "sample", "test", "options-1", "classpath-1",
      Vector(ToolVersion("scala", "3.3.8")))

    "return every record unchanged, with other scripts and line endings" in {
      Given("random items of every kind")
      val text = Gen.listOf(Gen.oneOf("合計", "é", "😀", "\r\n", "\n", "\t", "\"", "a b", "\\")).map(_.mkString)
      val name = Gen.oneOf("Σ合計", "total", "a/b.scala")
      val columns = Gen.option(for (first <- Gen.choose(1, 5); more <- Gen.choose(0, 5); unit <- Gen.oneOf(ColumnUnit.values.toVector)) yield
        Columns(first, first + more, unit))
      val location = for (source <- name; first <- Gen.choose(1, 9); columns <- columns) yield Location(source, Some(Range(first, first, columns)))
      val edits = location.flatMap(l => text.map(t => Vector(Edit(l, t, t + "x"))))
      val fact: Gen[Fact] = Gen.oneOf(
        Gen.oneOf(Verdict.values.toVector).map(Fact.Check("compile", _)),
        for (l <- Gen.option(location); m <- text; e <- Gen.option(text); a <- Gen.option(text)) yield Fact.TestFailure("test", "S", "t", l, m, e, a),
        for (k <- Gen.oneOf(DiagnosticKind.values.toVector); s <- Gen.oneOf(Severity.values.toVector); c <- Gen.option(name); m <- text; l <- location) yield
          Fact.Diagnostic(k, s, c, "m" + m, Some(l), Vector(Related(l, m))),
        for (n <- name; t <- text; l <- Gen.option(location)) yield Fact.Symbol(n, LanguageText("scala", t), l),
        edits.map(Fact.Action("Import it", _)), edits.map(Fact.Rewrite("rule", _)),
        for (s <- name; t <- text) yield Fact.Excerpt(Location(s, Some(Range(1, t.split("\n", -1).length))), LanguageText("scala", t)),
        for (s <- name; t <- text) yield Fact.File(s, LanguageText("scala", t)),
        for (s <- name; t <- text) yield Fact.Removed(s, LanguageText("scala", t)))
      val gap = for (r <- Gen.oneOf(GapReason.values.toVector); d <- text; role <- Gen.option(Gen.oneOf(Role.values.toVector));
        e <- Gen.oneOf(Effect.Blocks, Effect.Note, Effect.Names(Vector("合計"))); f <- Gen.oneOf(Vector.empty[String], Vector("a.scala"))) yield Gap("AC-01", role, r, d, e, f)
      val collections = for (facts <- Gen.listOf(fact); gaps <- Gen.listOf(gap); based <- Gen.oneOf(None, Some(basis)); origin <- Gen.oneOf(Origin.values.toVector)) yield
        Collection(Request(TaskKind.CompilerError, _candidate, Vector(Requirement("AC-01", "条件", Role.values.toVector, Vector("a.scala")))),
          facts.toVector.zipWithIndex.map((f, i) => Item("item-" + i, Vector("AC-01"), origin, _candidate, f, Some(Extension("own", Json.fromInt(i))), based)), gaps.toVector)
      When("they are written and read")
      val checked = Test.check(Test.Parameters.default, Prop.forAll(collections)(c => decode(encode(c)) == Right(WorkflowEvidenceForm.Record.Evidence(c))))
      Then("nothing changes")
      withClue(checked.status.toString)(checked.passed shouldBe true)
    }

    "read a legacy request through the baseline and refuse damaged evidence" in {
      Given("an issued review packet without evidence, and damaged records")
      val legacy = """{"schema":"sm-workflow.supplied-review.v2","kind":"ReviewStep","files":[]}"""
      val valid = encode(Collection(Request(TaskKind.Review, _candidate, Vector(Requirement("AC-01", "text", Vector.empty))),
        Vector(Item("file:a", Vector("AC-01"), Origin.ToolFact, _candidate, Fact.File("a", LanguageText("text", "x")))), Vector.empty))
      When("they are read")
      Then("the legacy request takes the baseline path, and the others are refused")
      decode(legacy) shouldBe Right(WorkflowEvidenceForm.Record.Baseline)
      decode(valid).isRight shouldBe true
      Vector("no json", "[]", valid.replace("evidence.v1", "evidence.v9"), valid.replace("\"ToolFact\"", "\"Truth\""), valid.replace("\"serves\":[\"AC-01\"]", "\"serves\":[\"AC-09\"]"),
        valid.replace("\"text\":\"x\"", "\"other\":1"), valid.replace("\"kind\":\"File\"", "\"kind\":\"Folder\"")).foreach(text => decode(text).isLeft shouldBe true)
    }

    "keep excerpts exact and convert columns between their units" in {
      Given("a line with characters of different width, in a source with carriage returns")
      val line = "é合😀x"
      val text = "// first\r\n" + line + "\r\nlast\r\n"
      val source = _index(Vector("a.txt" -> text)).source("a.txt").getOrElse(fail("no source"))
      When("an excerpt is taken and each column is converted")
      Then("the excerpt has the carriage return of the candidate")
      source.excerpt(2, 2).content.text shouldBe line + "\r"
      And("the column of `x` is known in each unit")
      column(line, 5, ColumnUnit.Utf16, ColumnUnit.Utf8) shouldBe Some(10)
      column(line, 10, ColumnUnit.Utf8, ColumnUnit.CodePoint) shouldBe Some(4)
      column(line, 4, ColumnUnit.CodePoint, ColumnUnit.Utf16) shouldBe Some(5)
      And("a position inside a character or beyond the line has none")
      column(line, 4, ColumnUnit.Utf16, ColumnUnit.Utf8) shouldBe None
      column(line, 2, ColumnUnit.Utf8, ColumnUnit.Utf16) shouldBe None
      column(line, 99, ColumnUnit.Utf8, ColumnUnit.Utf16) shouldBe None
    }

    "refuse stale facts and proposals after any change of the build" in {
      Given("a diagnostic and a proposed action of one build")
      val edit = Edit(Location("a.scala", Some(Range(1, 1))), "a", "b")
      val diagnostic = Item("diagnostic", Vector("d"), Origin.ToolFact, _candidate,
        Fact.Diagnostic(DiagnosticKind.Compiler, Severity.Error, None, "wrong", None, Vector.empty), None, Some(basis))
      val action = Item("action", Vector("d"), Origin.ToolSuggestion, _candidate, Fact.Action("Fix", Vector(edit)), None, Some(basis))
      val text = Item("excerpt", Vector("d"), Origin.ToolFact, _candidate, Fact.Excerpt(Location("a.scala", Some(Range(1, 1))), LanguageText("scala", "a")))
      val saved = Collection(Request(TaskKind.CompilerError, _candidate, Vector(Requirement("d", "Correct it", Vector.empty))), Vector(diagnostic, action, text), Vector.empty)
      When("one part of the build changes")
      val changes = Vector(
        "source a.scala" -> basis.copy(sources = basis.sources.updated(0, SourceState("a.scala", "blob-new"))),
        "source b.scala" -> basis.copy(sources = basis.sources.take(1)),
        "source c.scala" -> basis.copy(sources = basis.sources :+ SourceState("c.scala", "blob-c")),
        "target" -> basis.copy(target = "other"), "source set" -> basis.copy(sourceSet = "main"),
        "compiler options" -> basis.copy(compilerOptions = "options-2"), "class path" -> basis.copy(classpath = "classpath-2"),
        "tool versions" -> basis.copy(tools = Vector(ToolVersion("scala", "3.3.9"))))
      Then("the fact and the proposal become gaps that name the part")
      changes.foreach { (part, current) =>
        val result = reuse(saved, _candidate, current).fold(r => fail(r.toString), identity)
        result.items.map(_.identity) shouldBe Vector("excerpt")
        result.gaps.map(g => (g.reason, g.detail)) shouldBe Vector("diagnostic", "action").map(i => GapReason.Stale -> (i + " is not reused: " + part))
        _state(result) shouldBe a[Sufficiency.Insufficient]
      }
      And("an equal build keeps them, and a fact without a recorded build is refused")
      reuse(saved, _candidate, basis) shouldBe Right(saved)
      reuse(saved.copy(items = Vector(diagnostic.copy(basis = None))), _candidate, basis).map(_.items) shouldBe Right(Vector.empty)
      And("a verdict, a failure and a symbol of a tool are facts of the build as well")
      val build = Vector[Fact](Fact.Check("compile", Verdict.Passed), Fact.TestFailure("test", "S", "t", None, "wrong", None, None),
        Fact.Symbol("total", LanguageText("scala", "def total: Int"), None)).map(f => diagnostic.copy(fact = f))
      build.foreach { item =>
        reuse(saved.copy(items = Vector(item)), _candidate, basis).map(_.items) shouldBe Right(Vector(item))
        reuse(saved.copy(items = Vector(item)), _candidate, basis.copy(classpath = "classpath-2")).map(_state) shouldBe a[Right[?, Sufficiency.Insufficient]]
        reuse(saved.copy(items = Vector(item.copy(basis = None))), _candidate, basis).map(_.items) shouldBe Right(Vector.empty)
      }
      And("a name that was found in the text needs no build")
      val inferred = build.last.copy(origin = Origin.Inference, basis = None)
      reuse(saved.copy(items = Vector(inferred)), _candidate, basis).map(_.items) shouldBe Right(Vector(inferred))
      And("the selection passes the build of a check on")
      val order = Vector(_order -> _order_text(1))
      ReviewEvidenceSelection.select(ReviewEvidenceSelection.Input(_candidate, Vector(_condition("Any")), Vector(_order), _diff,
        Vector(ReviewEvidenceSelection.Check("compile", Verdict.Passed, "receipt", Some(basis)))),
        new Lookups[Found](_candidate, LookupLimits(100, 1000), () => 0L), _index(order)).map(_.collection.items.flatMap(_.basis)) shouldBe Right(Vector(basis))
      And("nothing is reused for another candidate")
      reuse(saved, Candidate("sample", "tree-2"), basis).isLeft shouldBe true
      reuse(saved, Candidate("other", "tree-1"), basis).isLeft shouldBe true
    }
  }

  "The budget of a round" should {
    "accept exactly the limit and refuse one byte more for every configured value" in {
      Given("the local limit, the largest free limit and lower values")
      val budgets = Budget.local +: Vector(524288, 300000, 1000).map(Budget.free)
      When("a round has exactly the limit, and one byte more")
      Then("only the first one is accepted")
      budgets.map(_.inputBytes) shouldBe Vector(100000, 524288, 300000, 1000)
      budgets.foreach { budget =>
        checkRound(budget, Vector("i" * 10, "合" * 30, "x" * (budget.inputBytes - 100))) shouldBe Right(budget.inputBytes)
        checkRound(budget, Vector("i" * 10, "合" * 30, "x" * (budget.inputBytes - 99))) shouldBe Left(Unfit.InputBytes(budget.inputBytes + 1, budget.inputBytes))
      }
      And("the first round leaves the reserve free")
      budgets.map(_.reserveBytes) shouldBe Vector(25000, 131072, 75000, 250)
      val sized = _sized(75000, 100, 100)
      prepareFirst(sized.request, Budget.local, sized.collection.items).map(f => (f.bytes, f.reductions, f.room)) shouldBe Right((75000, Vector.empty, 25000))
      val over = _sized(75001, 100, 100)
      prepareFirst(over.request, Budget.local, over.collection.items).map(_.reductions) shouldBe Right(Vector(Reduction.UnchangedFiles))
    }

    "check input tokens and the output reservation apart from the bytes" in {
      Given("a round far below its byte limit")
      val budget = Budget(100000, 0, 5000, 1000)
      When("its estimate reaches the context without the output")
      Then("the reservation decides, not the bytes")
      checkRound(budget, Vector("x" * 12000)) shouldBe Right(12000)
      checkRound(budget, Vector("x" * 12001)) shouldBe Left(Unfit.InputTokens(4001, 4000))
      checkRound(budget.copy(outputTokens = 2000), Vector("x" * 12000)) shouldBe Left(Unfit.InputTokens(4000, 3000))
      Vector(budget.copy(outputTokens = 0), budget.copy(outputTokens = 5000), budget.copy(inputBytes = 0), budget.copy(reserveBytes = 100000))
        .foreach(checkRound(_, Vector("x")) shouldBe Left(Unfit.InvalidBudget))
    }

    "count carried context in every round, but not the traffic of all rounds together" in {
      Given("a first input and a follow-up that fit alone")
      val sized = _sized(90000, 1000, 300)
      val first = prepareFirst(sized.request, Budget(100000, 60000, 131072, 22000), sized.collection.items).fold(u => fail(u.toString), identity)
      val whole = first.manifest.available.find(_.relation == "file").getOrElse(fail("the file is not available"))
      When("the follow-up carries the first input, and when the provider retains it")
      val carried = followupById(first, sized.request, _candidate, Vector(whole.id), _instructions)
      val retained = followupById(first, sized.request, _candidate, Vector(whole.id), _instructions, retained = true)
      Then("each round has its own measured size")
      carried.map(_.bytes) shouldBe retained.map(_.bytes + first.bytes - _bytes(_instructions))
      And("both rounds together may exceed the limit")
      (first.bytes + carried.map(_.bytes).getOrElse(0)) should be > 100000
      And("a round that itself exceeds it is refused")
      val narrow = first.copy(budget = first.budget.copy(inputBytes = carried.map(_.bytes).getOrElse(0) - 1, reserveBytes = 0))
      followupById(narrow, sized.request, _candidate, Vector(whole.id), _instructions) shouldBe Left("input-byte-limit-exceeded")
      followupById(narrow, sized.request, _candidate, Vector(whole.id), _instructions, retained = true).isRight shouldBe true
    }

    "supply only listed evidence of the same candidate" in {
      Given("a first input with available evidence")
      val sized = _sized(60000, 1000, 500)
      val first = prepareFirst(sized.request, Budget(45000, 25000, 131072, 22000), sized.collection.items).fold(u => fail(u.toString), identity)
      val id = first.manifest.available.head.id
      def _asked_(ids: String*): Either[String, GoalPhaseBoundedContext.Followup] = followupById(first, sized.request, _candidate, ids.toVector, _instructions)
      When("something else is requested")
      Then("every such request is refused with its reason")
      _asked_("u0000000000") shouldBe Left("unknown-evidence")
      _asked_(id, id) shouldBe Left("duplicate-evidence")
      _asked_() shouldBe Left("invalid-range")
      followupById(first, sized.request, Candidate("sample", "tree-2"), Vector(id), _instructions) shouldBe Left("crossed-context")
      And("text that the candidate does not have, or that the work may not read, is never sent")
      val changed = sized.collection.copy(items = sized.collection.items.map(i => i.fact match {
        case Fact.File(source, content) => i.copy(fact = Fact.File(source, content.copy(text = content.text + "secret")))
        case _ => i
      }))
      prepareFirst(sized.request.copy(collection = changed), _open) shouldBe Left(Unfit.Unauthorized(Vector("file:a/Whole.scala")))
      prepareFirst(sized.request.copy(index = _index(Vector.empty)), _open) shouldBe a[Left[?, ?]]
      And("the follow-up has the same check")
      val file = first.manifest.available.find(_.relation == "file").getOrElse(fail("the file is not available"))
      followupById(first, sized.request.copy(collection = changed), _candidate, Vector(file.id), _instructions) shouldBe Left("unauthorized-evidence")
      val crossed = sized.collection.copy(items = sized.collection.items.map(_.copy(candidate = Candidate("sample", "tree-2"))))
      followupById(first, sized.request.copy(collection = crossed), _candidate, Vector(file.id), _instructions) shouldBe Left("unauthorized-evidence")
      prepareFirst(sized.request.copy(collection = crossed), _open) shouldBe a[Left[?, ?]]
      And("a signature, an outline and a removed line are compared as well")
      val files = Vector(_order -> _order_text(3), _invoice -> _caller, "src/main/scala/sample/Rate.scala" -> "package sample\n\nobject Rate {\n  def of(a: Int): Int = a\n}\n")
      val diff = _diff.replace("+    sum - 1", "+    Rate.of(sum)")
      val valid = _review(files.updated(0, _order -> _order_text(3).replace("sum - 1", "Rate.of(sum)")), Vector(_condition("Any")), diff, files.map(_._1))
      val request = _request(valid, files.updated(0, _order -> _order_text(3).replace("sum - 1", "Rate.of(sum)")), diff)
      prepareFirst(request, _open).isRight shouldBe true
      Vector("outline:" + _invoice, "definition:", "change:").foreach { prefix =>
        val altered = valid.copy(items = valid.items.map(i => if (!i.identity.startsWith(prefix)) i else i.fact match {
          case f: Fact.Symbol => i.copy(fact = f.copy(signature = f.signature.copy(text = "FORGED")))
          case _ => i.copy(extension = Some(confirmed("change", "blob", "removed" -> Json.arr(Json.arr(Json.fromInt(5), Json.fromString("FORGED"))))))
        }))
        altered should not be valid
        prepareFirst(request.copy(collection = altered), _open) shouldBe a[Left[?, ?]]
      }
      val hidden = request.copy(index = _index(files.updated(0, _order -> _order_text(3).replace("sum - 1", "Rate.of(sum)")).filterNot(_._1 == _invoice)))
      prepareFirst(hidden, _open) shouldBe a[Left[?, ?]]
    }
  }

  "The free-route limit" should {
    def _core_(value: Option[ConfigurationValue]): Consequence[ActionCall.Core] = {
      val subsystem = RuntimeBindingAdmissionFixture.admit(Subsystem(name = "free-route-limit", version = None,
        configuration = ResolvedConfiguration(Configuration(value.map(GoalPhaseApiReview.maxBytes.name -> _).toMap), ConfigurationTrace.empty),
        aliasResolver = AliasResolver.empty, runMode = RunMode.Command))
      val id = SmWorkflowComponent.componentId
      val descriptor = ComponentDescriptor(name = Some(id.name), componentName = Some(id.name), version = Some("0.1.0"), schemaVersion = Some(3), componentId = Some(id))
      val factory = new SmWorkflowConfiguredComponentFactory(GoalPhaseRuntimeParameters.declarations, Vector.empty,
        (_, _, _) => Consequence.success(Vector(SmWorkflowComponent.GoalPhaseStepReviewServiceService)))
      factory.primaryFactory.createPrimaryC(ComponentCreate(subsystem, ComponentOrigin.Builtin, Vector(descriptor)))
        .map(component => ActionCall.Core(null, ExecutionContext.create(), Some(component), None))
    }
    def _limit_(value: Option[ConfigurationValue]): Consequence[Int] = _core_(value).flatMap(GoalPhaseApiReview.packageLimitC)

    "give one configured value to preparation, dispatch, follow-up and splitting" in {
      Given("three configurations that differ only in this value")
      val limits = Vector(None -> 524288, Some(ConfigurationValue.StringValue("300000")) -> 300000, Some(ConfigurationValue.NumberValue(BigDecimal(2000))) -> 2000)
      limits.foreach { (value, expected) =>
        When("the limit is read for " + expected + " bytes")
        val limit = _limit_(value).toOption.getOrElse(fail("no limit"))
        Then("every use accepts exactly this size and refuses one byte more")
        limit shouldBe expected
        And("the preparation has this limit")
        val overhead = GoalPhaseApiReview.includedReviewPrompt("", 524288).map(p => _bytes(p._1)).getOrElse(fail("no prompt"))
        if (limit > overhead) {
          GoalPhaseApiReview.includedReviewPrompt("x" * (limit - overhead), limit).isRight shouldBe true
          GoalPhaseApiReview.includedReviewPrompt("x" * (limit - overhead + 1), limit) shouldBe Left(limit + 1L)
        }
        Budget.free(limit).inputBytes shouldBe limit
        And("the dispatch has this limit")
        val scope = WorkflowAiDispatch.Scope("work:1", WorkflowAiThinkingPolicy.WorkKind.ReviewStep, "Review", Some("tree"), Vector("condition"), Vector("receipt"), "Result")
        val decision = WorkflowAiDispatch.Route("api", "model", "high")
        def _packet_(size: Int) = WorkflowAiDispatch.encode(WorkflowAiDispatch.UnitOfWork(scope, GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision,
          "ordinary", GoalPhaseDispatchPolicy.chain("ordinary"), "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges), Vector.empty, Vector("x" * size)), decision, limit, _ => true)
        val empty = _packet_(1).map(_.bytes).getOrElse(fail("no packet")) - 1
        _packet_(limit - empty).map(_.bytes) shouldBe Right(limit)
        _packet_(limit - empty + 1).isLeft shouldBe true
        And("the follow-up has this limit")
        val text = "one\ntwo\n"
        val tree = "a" * 40
        val blob = GoalPhaseBoundedContext.blobId(tree, text).getOrElse(fail("no blob"))
        def _followup_(prior: Int) = GoalPhaseBoundedContext.resolveFollowup(GoalPhaseBoundedContext.FollowupBinding("w", tree, "c", Vector("a"), "p" * prior, Vector.empty),
          GoalPhaseBoundedContext.FollowupRequest("w", tree, "c", 1, Vector(GoalPhaseBoundedContext.EvidenceRange("a", 1, 1))),
          Vector(GoalPhaseBoundedContext.EvidenceSource("a", tree, blob, text)), limit)
        val fixed = _followup_(0).map(_.bytes).getOrElse(fail("no follow-up"))
        _followup_(limit - fixed).map(_.bytes) shouldBe Right(limit)
        _followup_(limit - fixed + 1) shouldBe Left("encoded-limit-exceeded")
        And("the split has this limit")
        var asked = Vector.empty[Int]
        GoalPhaseApiReview.selectNativePackageC(limit) { (size, _) =>
          asked = asked :+ size
          Consequence.success(GoalPhaseApiReview.NativePackagePreparation.Unavailable)
        }.isSuccess shouldBe true
        asked shouldBe Vector(math.min(limit, 100000), limit)
      }
    }

    "refuse an unsupported value with its reason" in {
      Given("values outside the size that textus-ai-core accepts, and values that are no size")
      val values = Vector(ConfigurationValue.StringValue("524289"), ConfigurationValue.NumberValue(BigDecimal(786432)), ConfigurationValue.StringValue("0"),
        ConfigurationValue.StringValue("-1"), ConfigurationValue.StringValue("many"), ConfigurationValue.NumberValue(BigDecimal("1.5")), ConfigurationValue.BooleanValue(true))
      When("they are read")
      val results = values.map(v => _limit_(Some(v)))
      Then("none falls back to another size, and the reason names the limit and its owner")
      results.foreach {
        case Consequence.Failure(conclusion) => conclusion.show should (include("1 to 524288 bytes") and include("textus-ai-core"))
        case other => fail(other.toString)
      }
      And("the start of the workflow is refused for the same reason")
      _core_(Some(values.head)).flatMap(core => GoalPhaseRuntimeParameters.decodeC(core.component.get.initializationParameters)) match {
        case Consequence.Failure(conclusion) => conclusion.show should include("1 to 524288 bytes")
        case other => fail(other.toString)
      }
    }
  }

  "A first input for real work" should {
    "be small, list the remaining evidence and leave room to request it" in {
      Given("a review of this repository's own size: one changed member among many files that use it")
      val callers = (1 to 60).toVector.map(i => s"src/main/scala/sample/Use$i.scala" ->
        (s"package sample\n\nobject Use$i {\n  def value(sum: Int): Int = Order.total(sum) + $i\n" + s"  // ${"text " * 20}\n" * 100 + "}\n"))
      val files = Vector(_order -> _order_text(500)) ++ callers
      val collection = _review(files, Vector(_condition("The behaviour is right")), owned = files.map(_._1))
      When("the first input is prepared for both routes")
      val firsts = Vector(Budget.local, Budget.free(524288)).map(_first(_request(collection, files), _))
      Then("it is far smaller than all evidence and leaves the reserve")
      firsts.foreach { first =>
        first.bytes should be < encodedBytes(collection)
        first.room should be >= first.budget.reserveBytes
        first.manifest.available.flatMap(_.items).size should be > 60
      }
      And("each entry has its own ID, its files and its size, and the same input gives the same IDs")
      val lines = firsts.head.manifest.available
      lines.map(_.id).distinct.size shouldBe lines.size
      lines.forall(a => a.bytes > 0 && (a.source.nonEmpty || a.description.contains(" files from "))) shouldBe true
      lines.map(_.id) shouldBe _first(_request(collection, files), Budget.local).manifest.available.map(_.id)
      And("several lines fit into one follow-up")
      val followup = followupById(firsts.head, _request(collection, files), _candidate, lines.take(5).map(_.id), _instructions).fold(fail(_), identity)
      followup.bytes should be <= Budget.local.inputBytes
      lines.take(5).flatMap(_.items).foreach(followup.encoded should include(_))
    }
  }
}
