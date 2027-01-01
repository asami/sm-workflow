package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import CompilerEvidence.*
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Collects the facts that a compiler error leaves open. The messages are those of Scala 2.12.20 and 3.3.8.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class CompilerEvidenceSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _order = "src/main/scala/sample/Order.scala"
  private val _bad = "src/main/scala/sample/Bad.scala"
  // This is the exact source of `_scala3_document`.
  private val _order_text =
    """package sample
      |
      |final case class Order(id: Int, total: Int) {
      |  def discounted(rate: Int): Order = copy(total = total - rate)
      |}
      |object Order {
      |  implicit val ordering: Ordering[Order] = Ordering.by(_.total)
      |}
      |""".stripMargin
  private val _bad_text =
    """package sample
      |
      |import sample.missing.Thing
      |import scala.collection.mutable.{
      |  ArrayBuffer
      |}
      |
      |object Bad {
      |  val mismatch: String = Order(1, 2).total
      |  val member = Order(1, 2).discount(3)
      |  val library = "a".missing
      |  val absent = unknown(1)
      |  val overload = send(true)
      |  val none = print("a")
      |  val both = print(1)
      |  val again = Order(3, 4).discount(5)
      |}
      |""".stripMargin
  private val _candidate = Candidate("sample", "tree-1")
  private def _index(files: (String, String)*): Index = Index.of((if (files.isEmpty) Vector(_order -> _order_text, _bad -> _bad_text)
    else files.toVector).map((path, text) => SourceFile(path, "blob-" + path.length, text)))
  private def _lookups(calls: Int = 100, milliseconds: Long = 1000, clock: () => Long = () => 0L): Names =
    new Lookups[Found](_candidate, LookupLimits(calls, milliseconds), clock)

  /** The console text of sbt for one Scala 3 error. */
  private def _scala3(line: Int, column: Int, code: String, title: String, message: String*): String = {
    val source = _bad_text.linesIterator.toVector(line - 1)
    (Vector(s"-- [$code] $title: /fixture/$_bad:$line:$column ", s"$line |$source", s"   |${" " * column}^^^^") ++
      message.map("   |" + " " * column + _)).map("[error] " + _).mkString("\n")
  }
  private def _scala2(line: Int, column: Int, message: String*): String = {
    val source = _bad_text.linesIterator.toVector(line - 1)
    (Vector(s"/fixture/$_bad:$line:$column: ${message.head}") ++ message.tail ++ Vector(source, " " * column + "^"))
      .map("[error] " + _).mkString("\n")
  }
  /** Reads the text in the same way as a retained check. */
  private def _findings(output: String*): Vector[CompilerCauseRepair.Finding] = {
    val text = (output.toVector ++ Vector("[error] two errors found", "[error] (Compile / compileIncremental) Compilation failed")).mkString("\n") + "\n"
    val bytes = text.getBytes(UTF_8).toVector
    val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1), ProcessExecutionCapture(bytes, bytes.size.toLong, false),
      ProcessExecutionCapture(Vector.empty, 0L, false), Vector.empty, 1L, "fixture-compile")
    val kind = WorkflowSbtValidation.Kind.Compile
    val receipt = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(1), text, "",
      Some(WorkflowSbtValidation.Facts(kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
    val view = IncrementalSbtFailureDiagnosis.extract(receipt, kind, "1", GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40))
    CompilerCauseRepair.findings(view, Path.of("/fixture"), Set(_order, _bad)).fold(reason => fail(reason), identity)
  }
  private def _stated(output: String): Stated = classify(_findings(output).head).getOrElse(fail("no family"))
  private def _select(input: Input, lookups: Names = _lookups(), index: Index = _index()): Selection =
    CompilerEvidence.select(input, lookups, index).fold(failure => fail(failure.toString), identity)

  private val _mismatch3 = _scala3(9, 37, "E007", "Type Mismatch Error", "Found:    (sample.Order#total : Int)", "Required: String", "",
    "longer explanation available when compiling with `-explain`")
  private val _member3 = _scala3(10, 27, "E008", "Not Found Error",
    "value discount is not a member of sample.Order - did you mean Order.discounted?")
  private val _again3 = _scala3(16, 26, "E008", "Not Found Error",
    "value discount is not a member of sample.Order - did you mean Order.discounted?")
  private val _library3 = _scala3(11, 20, "E008", "Not Found Error", "value missing is not a member of String")
  private val _absent3 = _scala3(12, 15, "E006", "Not Found Error", "Not found: unknown", "",
    "longer explanation available when compiling with `-explain`")
  private val _overload3 = _scala3(13, 17, "E134", "Type Error",
    "None of the overloaded alternatives of method send in object Values with types", " (value: Int): Unit", " (value: String): Unit",
    "match arguments ((true : Boolean))")
  private val _none3 = _scala3(14, 23, "E172", "Type Error",
    "No given instance of type sample.Show[String] was found for parameter s of method print in object Values")
  private val _both3 = _scala3(15, 21, "E172", "Type Error", "Ambiguous given instances: both value first in object Values and " +
    "value second in object Values match type sample.Show[Int] of parameter s of method print in object Values")

  "A compiler message" should {
    "state the same facts for each family in Scala 2.12 and Scala 3" in {
      Given("the messages of both compilers for the same errors")
      val pairs = Vector(
        (_scala2(9, 38, "type mismatch;", " found   : Int", " required: String"), _mismatch3, Family.TypeMismatch),
        (_scala2(10, 28, "value discount is not a member of sample.Order"), _member3, Family.MissingMember),
        (_scala2(12, 16, "not found: value unknown"), _absent3, Family.UnresolvedSymbol),
        (_scala2(13, 18, "overloaded method value send with alternatives:", "  (value: Int)Unit <and>", "  (value: String)Unit",
          " cannot be applied to (Boolean)"), _overload3, Family.Overload),
        (_scala2(14, 19, "could not find implicit value for parameter s: sample.Show[String]"), _none3, Family.Implicit),
        (_scala2(15, 19, "ambiguous implicit values:", " both value first in object Values of type => sample.Show[Int]",
          " and value second in object Values of type => sample.Show[Int]", " match expected type sample.Show[Int]"), _both3, Family.Implicit))
      When("each message is read from the console text")
      val read = pairs.map((two, three, family) => (_stated(two), _stated(three), family))
      Then("the family is the same and the dialect is known")
      read.foreach { (two, three, family) =>
        two.family shouldBe family
        three.family shouldBe family
        two.dialect shouldBe Dialect.Scala2
        three.dialect shouldBe Dialect.Scala3
        two.name shouldBe three.name
        two.receiver shouldBe three.receiver
      }
      And("types, receivers, arguments and alternatives are those of the message")
      read(0)._1.actual -> read(0)._1.expected shouldBe Some("Int") -> Some("String")
      read(0)._2.actual -> read(0)._2.expected shouldBe Some("(sample.Order#total : Int)") -> Some("String")
      read(1)._2.name -> read(1)._2.receiver shouldBe Some("discount") -> Some("sample.Order")
      read(3)._1.candidates shouldBe Vector("(value: Int)Unit", "(value: String)Unit")
      read(3)._2.candidates shouldBe Vector("(value: Int): Unit", "(value: String): Unit")
      read(3)._1.arguments -> read(3)._2.arguments shouldBe Some("Boolean") -> Some("(true : Boolean)")
      read(4)._1.expected -> read(4)._2.expected shouldBe Some("sample.Show[String]") -> Some("sample.Show[String]")
      read(5)._1.candidates.size -> read(5)._2.candidates shouldBe 2 -> Vector("value first in object Values", "value second in object Values")
    }

    "treat an import of an unknown name as an unresolved symbol in both versions" in {
      Given("the two messages for one import")
      val two = _scala2(3, 15, "object missing is not a member of package sample")
      val three = _scala3(3, 14, "E008", "Not Found Error", "value missing is not a member of sample")
      When("they are read")
      Then("neither is a missing member")
      Vector(two, three).map(_stated).foreach(s => (s.family, s.name) shouldBe (Family.UnresolvedSymbol, Some("missing")))
    }

    "have complete types when the compiler breaks their lines" in {
      Given("a receiver and a required type on several lines, and warnings after the error")
      val member = _scala3(10, 27, "E008", "Not Found Error", "value withFilter is not a member of Either[String, (", "  sample.",
        "    Order", "  , Int)]")
      val types = _scala3(9, 37, "E007", "Type Mismatch Error", "Found:    (value :", "  sample.Order", ")", "Required: sample.Order#", "  Total") +
        "\n" + Vector.fill(500)("[warn] an unrelated long warning that follows the error").mkString("\n")
      When("they are read")
      Then("each type is one line")
      _stated(member).receiver shouldBe Some("Either[String, ( sample.Order , Int)]")
      _stated(types).actual -> _stated(types).expected shouldBe Some("(value : sample.Order )") -> Some("sample.Order# Total")
      And("a message that quotes a long expression is complete")
      val quoted = Vector("Found:    Int", "Required: String", "Note that the conversion failed") ++ Vector.fill(200)("a part of a long expression")
      _findings(_scala3(9, 37, "E007", "Type Mismatch Error", quoted*)).head.message.linesIterator.count(_ == "a part of a long expression") shouldBe 200
    }

    "keep its line numbers when a warning stands before the error count" in {
      Given("an error, a warning and the final count")
      val text = _scala3(9, 37, "E007", "Type Mismatch Error", "Found:    Int", "Required: String") + "\n[warn] a warning\n[error] one error found"
      When("the console output is read")
      val receipt = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(1), text, "", None, None)
      val occurrence = IncrementalSbtFailureDiagnosis.extract(receipt, WorkflowSbtValidation.Kind.Compile, "1",
        GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)).groups.filter(_.kind == "compiler-error").flatMap(_.occurrences).head
      Then("the context holds every line of its range, and the warning is empty")
      val lines = occurrence.context.split("\n", -1).toVector
      lines.size shouldBe occurrence.lastLine - occurrence.contextFirstLine + 1
      lines.takeRight(2) shouldBe Vector("", "[error] one error found")
      And("the message has no part of the warning")
      _findings(text).head.message should not include "warning"
    }

    "treat a member of a package as an unresolved symbol" in {
      Given("a type that an installed library no longer has")
      When("the message is read")
      Then("the package is its scope")
      val stated = _stated(_scala3(10, 27, "E008", "Not Found Error", "value Continuation is not a member of org.goldenport.cncf.workflow"))
      (stated.family, stated.name, stated.receiver) shouldBe (Family.UnresolvedSymbol, Some("Continuation"), Some("org.goldenport.cncf.workflow"))
    }

    "end a type before the advice that follows it" in {
      Given("messages of both compilers with advice after the receiver")
      val three = _scala3(10, 27, "E008", "Not Found Error", "value zip2 is not a member of sample.Order.",
        "An extension method was tried, but could not be fully constructed:", "", "    sample.zip2[sample.Order](sample.Order.apply(1))(",
        "      /* missing */summon[java.util.Comparator[sample.Order]])")
      val two = _scala2(10, 28, "value zip2 is not a member of sample.Order", "possible cause: maybe a semicolon is missing before `value zip2'?")
      When("they are read")
      Then("both name the same receiver")
      Vector(three, two).map(_stated).foreach(s => (s.family, s.name, s.receiver) shouldBe (Family.MissingMember, Some("zip2"), Some("sample.Order")))
      And("the candidate answers with the type and its members")
      val selection = _select(Input(_candidate, _findings(three), ""))
      selection.collection.items.map(_.fact).collect { case Fact.Symbol(name, _, _) => name } should contain allOf ("Order", "discounted")
      selection.collection.gaps shouldBe Vector.empty
    }

    "know an overload that no expected type selects, and a missing ordering" in {
      Given("further messages of both compilers")
      val three = _stated(_scala3(13, 17, "E134", "Type Error", "None of the overloaded alternatives of method send in object Values with types",
        " (value: String): Int", " (value: Int): Int", "match expected type Boolean => Int"))
      val two = _stated(_scala2(13, 18, "ambiguous reference to overloaded definition,", "both method send in object Values of type (value: String)Int",
        "and  method send in object Values of type (value: Int)Int", "match expected type ?"))
      val ordering = _stated(_scala2(14, 19, "No implicit Ordering defined for sample.Order."))
      val typed = _stated(_scala3(13, 17, "E134", "Type Error", "None of the overloaded alternatives of method send in object Values with types",
        " [A](value: String): Int", " [A](value: Int): Int", "match type arguments [Int] and arguments (Boolean) and expected result type String"))
      When("they are read")
      Then("the expected type and the alternatives are known")
      (typed.family, typed.arguments, typed.expected) shouldBe (Family.Overload, Some("Boolean"), Some("String"))
      (three.family, three.expected, three.candidates) shouldBe (Family.Overload, Some("Boolean => Int"), Vector("(value: String): Int", "(value: Int): Int"))
      (two.family, two.expected, two.candidates.size) shouldBe (Family.Overload, Some("?"), 2)
      (ordering.family, ordering.expected) shouldBe (Family.Implicit, Some("Ordering[sample.Order]"))
    }

    "keep its text when it belongs to no family" in {
      Given("a syntax error")
      val finding = _findings(_scala3(12, 3, "E040", "Syntax Error", "')' expected, but '}' found"))
      When("its evidence is collected")
      val selection = _select(Input(_candidate, finding, ""))
      Then("the diagnostic is unchanged and the gap says what is not known")
      classify(finding.head) shouldBe None
      selection.collection.items.map(_.fact).collectFirst { case d: Fact.Diagnostic => d.message }.getOrElse("") should include("')' expected, but '}' found")
      selection.collection.gaps.map(_.reason) shouldBe Vector(GapReason.Unknown)
    }
  }

  "Compiler evidence" should {
    "ask nothing when the message already states what is needed" in {
      Given("a type mismatch, an overload and ambiguous givens, and a tool that must not be used")
      var asked = 0
      val tool = Tool("metals", None, _ => { asked += 1; Left(Missing(GapReason.Unknown, "asked")) })
      When("the evidence is collected")
      val selection = _select(Input(_candidate, _findings(_mismatch3, _overload3, _both3), "", tool = Some(tool)))
      Then("the tool is not called, and each skip has its reason")
      asked shouldBe 0
      selection.events.collect { case LookupEvent.Skipped(LookupKey("metals", _), reason) => reason } shouldBe Vector(
        "the message states both types", "the message states the arguments or the expected type, and the alternatives", "the message states the candidates")
      selection.collection.gaps shouldBe Vector.empty
      And("each error has its complete enclosing declaration")
      selection.collection.items.map(_.identity).filter(_.startsWith("enclosing:")) shouldBe
        Vector(9, 13, 15).map(n => s"enclosing:$_bad:$n-$n").sorted
    }

    "give the members of a receiver with exact signatures, the closest name first" in {
      Given("a missing member of a class of the candidate")
      When("the evidence is collected without SemanticDB")
      val selection = _select(Input(_candidate, _findings(_member3), ""))
      val definitions = selection.collection.items.filter(_.identity.startsWith("definition:"))
      Then("the signature is the text of the candidate at its line")
      definitions.map(_.fact) should contain(Fact.Symbol("discounted", LanguageText("scala", "def discounted(rate: Int): Order"),
        Some(Location(_order, Some(Range(4, 4))))))
      And("a match by name is marked as unconfirmed")
      definitions.foreach { item =>
        item.origin shouldBe Origin.Inference
        item.extension.flatMap(_.value.hcursor.get[Boolean]("confirmed").toOption) shouldBe Some(false)
      }
    }

    "list a limited number of members and count the others" in {
      Given("a class with generated members")
      When("a member is missing")
      Then("at most 40 are listed, the closest name is one of them, and the others are a gap")
      Test.check(Test.Parameters.default.withMinSuccessfulTests(20), Prop.forAll(Gen.choose(1, 90)) { size =>
        val text = "package sample\n\nfinal class Order {\n" + (1 to size).map(i => s"  def other$i: Int = $i\n").mkString + "  def discounts: Int = 0\n}\n"
        val selection = _select(Input(_candidate, _findings(_member3), ""), index = _index(_order -> text, _bad -> _bad_text))
        val names = selection.collection.items.map(_.fact).collect { case Fact.Symbol(name, _, _) if name != "Order" => name }
        names.contains("discounts") && names.size == math.min(size + 1, 40) &&
          selection.collection.gaps.map(_.detail) == Option.when(size + 1 > 40)((size - 39).toString + " more members of sample.Order").toVector
      }).passed shouldBe true
    }

    "compare the complete receiver and never a simple name" in {
      Given("two classes of one name in the candidate, and one in a library")
      val index = _index(_bad -> _bad_text, _order -> _order_text,
        "src/main/scala/other/Order.scala" -> "package other\n\nclass Base { def inherited: Int = 1 }\nfinal class Order extends Base {\n  def foreign: Int = 1\n}\n")
      def _message_(receiver: String): String = _scala3(10, 27, "E008", "Not Found Error", s"value discount is not a member of $receiver")
      def _names_(selection: Selection): Vector[String] = selection.collection.items.map(_.fact).collect { case Fact.Symbol(name, _, _) => name }.sorted
      val roots = Vector(_root(_meta, _file -> _scala3_document))
      When("the message names each of them")
      val library = _select(Input(_candidate, _findings(_message_("lib.Order")), "", roots = roots), index = index)
      val first = _select(Input(_candidate, _findings(_message_("sample.Order")), "", roots = roots), index = index)
      val second = _select(Input(_candidate, _findings(_message_("other.Order")), ""), index = index)
      val companion = _select(Input(_candidate, _findings(_message_("object sample.Order")), ""), index = index)
      Then("the library type has no members from the candidate, and a tool is needed")
      _names_(library) shouldBe Vector.empty
      library.collection.gaps.map(_.reason) shouldBe Vector(GapReason.Unsupported)
      And("each class and each object has only its own members")
      _names_(first) shouldBe Vector("Order", "discounted")
      _names_(second) shouldBe Vector("Order", "foreign")
      _names_(companion) shouldBe Vector("Order", "ordering")
      And("inherited members are named as missing")
      second.collection.gaps.map(_.detail) shouldBe Vector("inherited members of other.Order are not listed: Base")
    }

    "not confirm a definition that only has the name" in {
      Given("an unresolved name that another package defines, and its current SemanticDB file")
      val unresolved = _scala3(12, 15, "E006", "Not Found Error", "Not found: Order")
      When("the evidence is collected")
      val selection = _select(Input(_candidate, _findings(unresolved), "", roots = Vector(_root(_meta, _file -> _scala3_document))))
      Then("the definition has its symbol but stays an inference")
      val items = selection.collection.items.filter(_.identity.startsWith("definition:"))
      items should not be empty
      items.map(_.origin).distinct shouldBe Vector(Origin.Inference)
    }

    "limit the facts of a tool" in {
      Given("a tool that returns 500 symbols")
      val tool = Tool("metals", None, _ => Right(Found((1 to 500).toVector.map(i => Fact.Symbol("m" + i, LanguageText("scala", "def m" + i), None)))))
      When("it is asked")
      val selection = _select(Input(_candidate, _findings(_library3), "", tool = Some(tool)))
      Then("40 are listed and the others are counted")
      selection.collection.items.count(_.identity.startsWith("metals:")) shouldBe 40
      selection.collection.gaps.map(_.detail) shouldBe Vector("460 more facts of metals")
    }

    "search a shared fact once for several errors" in {
      Given("two errors that miss the same member")
      val findings = _findings(_member3, _again3)
      val lookups = _lookups()
      When("the evidence is collected twice for one candidate")
      val first = _select(Input(_candidate, findings, ""), lookups)
      val calls = lookups.calls
      val second = _select(Input(_candidate, findings, ""), lookups)
      Then("the members are searched once, and the repeated request is recorded as reused")
      calls shouldBe 1
      lookups.calls shouldBe 1
      lookups.events.count { case LookupEvent.Reused(_) => true; case _ => false } should be >= 1
      encode(first.collection) shouldBe encode(second.collection)
    }

    "ask a tool once for a library type and name the gap when it cannot be asked" in {
      Given("two errors on one library type")
      val again = _library3.replace(s"$_bad:11:20", s"$_bad:11:21")
      val findings = _findings(_library3, again)
      var asked = Vector.empty[Question]
      val signature = Fact.Symbol("length", LanguageText("scala", "def length(): Int"), None)
      val tool = Tool("metals", None, question => { asked = asked :+ question; Right(Found(Vector(signature))) })
      When("a tool is available, disabled or absent")
      val available = _select(Input(_candidate, findings, "", tool = Some(tool)))
      val disabled = _select(Input(_candidate, findings, "", tool = Some(tool.copy(disabled = Some("not provisioned")))))
      val absent = _select(Input(_candidate, findings, ""))
      Then("only the available tool is asked, and only once")
      asked shouldBe Vector(Question.Members("String", "missing"))
      available.collection.items.filter(_.fact == signature).map(_.origin).distinct shouldBe Vector(Origin.ToolFact)
      available.collection.gaps shouldBe Vector.empty
      And("the other two leave an explicit gap")
      disabled.collection.gaps.map(_.reason).distinct shouldBe Vector(GapReason.Unsupported)
      disabled.collection.gaps.head.detail should include("not provisioned")
      absent.collection.gaps.map(_.reason).distinct shouldBe Vector(GapReason.Unsupported)
      disabled.events.collect { case LookupEvent.Skipped(LookupKey("metals", _), reason) => reason }.distinct shouldBe Vector("not provisioned")
    }

    "give the scope of an unresolved name and of a missing given" in {
      Given("a name that another file defines, and a given that the candidate has")
      val index = _index(_bad -> _bad_text, _order -> _order_text,
        "src/main/scala/other/Tools.scala" -> "package other\n\nobject Tools {\n  def unknown(value: Int): Int = value\n}\n")
      val ordering = _none3.replace("sample.Show[String]", "Ordering[sample.Order]")
      When("the evidence is collected")
      val selection = _select(Input(_candidate, _findings(_absent3, ordering), ""), index = index)
      val names = selection.collection.items.map(_.fact).collect { case Fact.Symbol(name, _, _) => name }
      Then("the definitions and the complete import clauses are given")
      names should contain allOf ("unknown", "ordering")
      selection.collection.items.map(_.fact).collect { case Fact.Excerpt(Location(_, Some(range)), text) if text.text.startsWith("import") =>
        range -> text.text } shouldBe Vector(Range(3, 6) -> _bad_text.linesIterator.slice(2, 6).mkString("\n"))
    }

    "keep proposed actions apart from facts" in {
      Given("an action that an earlier tool run proposed for the file")
      val action: Fact.Action = new Fact.Action("Import other.Tools.unknown", Vector(Edit(Location(_bad, Some(Range(3, 3))), "import sample.missing.Thing", "import other.Tools.unknown")))
      When("the evidence is collected")
      val selection = _select(Input(_candidate, _findings(_absent3), "", actions = Vector(action)))
      Then("it is a suggestion")
      selection.collection.items.filter(_.fact == action).map(_.origin) shouldBe Vector(Origin.ToolSuggestion)
    }

    "never pass its limits" in {
      Given("limits on the number of lookups and on the time")
      When("many facts are requested")
      Then("no call passes a limit, and each refusal is recorded")
      Test.check(Test.Parameters.default.withMinSuccessfulTests(50), Prop.forAll(Gen.choose(0, 8), Gen.choose(1, 30)) { (calls, requests) =>
        var time = 0L
        val limited = new Lookups[Int](_candidate, LookupLimits(calls, 10), () => { time += 1; time })
        val results = (1 to requests).toVector.map(i => limited(LookupKey("p", i.toString))(Right(i)))
        val refused = results.count(_.isLeft)
        limited.calls <= calls && limited.calls <= 10 && limited.calls + refused == requests &&
          limited.events.count { case LookupEvent.Skipped(_, _) => true; case _ => false } == refused
      }).passed shouldBe true
      val selection = _select(Input(_candidate, _findings(_member3), ""), _lookups(calls = 0))
      selection.collection.gaps.map(_.reason) shouldBe Vector(GapReason.Withheld)
    }

    "report a diagnostic that does not fit the candidate" in {
      Given("a candidate whose file is shorter than the line of the error")
      When("the evidence is collected")
      val selection = _select(Input(_candidate, _findings(_mismatch3), ""), index = _index(_bad -> "package sample\n"))
      Then("the line is reported as stale")
      selection.collection.gaps.map(_.reason) should contain(GapReason.Stale)
    }
  }

  /** Written by Scala 3.3.8 for `_order_text`, compressed. */
  private val _scala3_document: Array[Byte] = {
    val text = """H4sICPoqLmsCA09yZGVyLnNjYWxhLnNlbWFudGljZGIAtVZBT+NGFK6dBKwRy5oHIU7YUuNAIUbYxYGQbKvsbgqpVt1dkFrtoZdlYrus2eBEwW
        |m37SXHVVWp0h56rvonWvWv9NR/0vE4hNjx2Fx6iez3vu/NN5/fmwz6rShkYeN6YOpX2HH1axN3sX6Nr/pdWz8dWPZAoyG1jsTpaNmxNCkjjwSV
        |d6wRx/3MgSKiRVgAFJR46nrl9xz/8AO1iZZDTK/n4e6YnKMvyfwWkkN8y7k2e0PXs62dirYzwJ5dkQQ16z+wCqkuKrFrSBkV3QZojQYcgZK+bm
        |kJ7sO9ECrQXEdSKGr2+j/4LMfytSZYRtxai2VSo3xysmXq92gljk/2mPUfKe8FPIMjtsJEBcwt/8Kh9RnepmV/i4ddb3M/0LAYDlI1p8pz9OXl
        |U/RF6yS6m1IV7YMOe0EEuy6R4Dk9Vx+65mvbfGNbt08v8cDBrmnfSY4RJ8f4H+V8iiCk5tXYEP5VYMKqsoLgkjEBM2Tjhmykkx+hByHy+WeO63
        |jN80k7pgyxeoI+Yha46cr0WVbfcZGOm6oj5eXRY3UuCNAKL+FrSFGeKovZqv/yKByW7snvODVHX+jyf/PoTx7ysAxLl/g7rHexe6Gfdi5t0ysD
        |gAiLwc7OBj1r6MeKUIA8hTo9/SubfPuu8yPudO1yjArlH272NI09JdmWJR1o8UdA2nimzUtcB8c1ZuBxAxVD/yK43+/e8QiMfPdb6l3PwJ9QPr
        |YAGZkcfabMM3gBSSqTVTCb63GEN3QnzLeb+776zNvxyZdXltFsGdVCBUYFsoH58RstcAhVWE9ej6kTo9UQr+f/Ou6F/8/8u6AKN+90IV3ZQ7tQ
        |gZXA5SvsvQ5oBFBmLvEXF54zTUKyMD1m7zn0K8cYsxL8wUXKakonPBDa9EDEf3Oml6ztU+mGhASBF9ckXl6fbi2JM9ZppkAyRZi9EvFj5jbJqx
        |HmBs3IJLMFsVeigJwhxTNyKULWaGaJZPKQfh/ijTWK/5Dglci3GSvJiAZJHsUr4QyZQuoE0gC4VXK+d76zW61oE0UPCaJ5B0WcoVD8FsH7fRR3
        |R+GMCsWoBKND4j2IM3YodI5ARUi63PHGx9T3VeL7KrD/ggLLeGKxj4tYxhtbJDknFqU5eQMKgR99bL7BF7Y2GQSiao3CFALbnrU9qLFLklVWDd
        |+EbQo7ILAaFGMGTuuM3dqgwAYBNlmfcZNC7hNIAVjzHuw8J85LOXkhMnEkuYSyoiAvwvw4IfFn3Dfy8eeHx7X6ca3d2K+ftFuHtSeNWvuodvCk
        |2mrXDtqtTnOy2UdgoE/QgoGmIg9KJTLKMXsjTaZJo1H2PzhwZluZDAAA""".stripMargin
    val input = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(java.util.Base64.getMimeDecoder.decode(text)))
    try input.readAllBytes() finally input.close()
  }

  private def _varint(value: Int): Vector[Byte] = if (value < 128) Vector(value.toByte)
    else ((value & 127) | 128).toByte +: _varint(value >>> 7)
  private def _bytes(tag: Int, value: Vector[Byte]): Vector[Byte] = _varint(tag << 3 | 2) ++ _varint(value.size) ++ value
  private def _string(tag: Int, value: String): Vector[Byte] = _bytes(tag, value.getBytes(UTF_8).toVector)
  private def _number(tag: Int, value: Int): Vector[Byte] = _varint(tag << 3) ++ _varint(value)
  /** A document in the layout of the Scala 2.12 compiler plugin, which writes below `classes`. */
  private def _scala2_document(text: String): Array[Byte] = {
    val symbol = "sample/Order#discounted()."
    val information = _string(1, symbol) ++ _number(3, 3) ++ _string(5, "discounted") ++ _number(16, 1)
    val range = _number(1, 3) ++ _number(2, 6) ++ _number(3, 3) ++ _number(4, 16)
    val occurrence = _bytes(1, range) ++ _string(2, symbol) ++ _number(3, 2)
    _bytes(1, _number(1, 4) ++ _string(2, _order) ++ _bytes(5, information) ++ _bytes(6, occurrence) ++ _number(10, 1) ++
      _string(11, Semanticdb.digest(text))).toArray
  }
  private def _root(location: String, files: (String, Array[Byte])*): SemanticRoot =
    SemanticRoot(location, files.toMap.get)
  private val _file = "META-INF/semanticdb/" + _order + ".semanticdb"
  private val _meta = "target/scala-3.3.8/meta"
  private val _classes = "target/scala-2.12/classes"
  private def _discounted(selection: Selection): Item = selection.collection.items.find(_.fact match {
    case Fact.Symbol("discounted", _, _) => true
    case _ => false
  }).getOrElse(fail("no definition"))

  "SemanticDB files" should {
    "confirm a definition from the directory that the compiler reported" in {
      Given("a Scala 3 file below meta and a Scala 2.12 file below classes")
      val three = Vector(_root(_meta, _file -> _scala3_document))
      val two = Vector(_root(_classes, _file -> _scala2_document(_order_text)))
      When("another source does not compile")
      val results = Vector(three, two).map(roots => _select(Input(_candidate, _findings(_member3), "", roots = roots)))
      Then("the unchanged source is confirmed as a tool fact with its symbol")
      results.map(_discounted).foreach { item =>
        item.origin shouldBe Origin.ToolFact
        item.extension.flatMap(_.value.hcursor.get[String]("symbol").toOption) shouldBe Some("sample/Order#discounted().")
      }
      And("one file is read once for all its definitions")
      results.foreach(_.events.count { case LookupEvent.Called(LookupKey("semanticdb", _), _, _) => true; case _ => false } shouldBe 1)
    }

    "be sought where the compiler of the check wrote" in {
      Given("the console text of a main and a test compilation")
      val console = "[info] compiling 48 Scala sources to /work/target/scala-3.3.8/classes ...\n" +
        "[info] compiling 1 Scala source to /work/target/scala-3.3.8/test-classes ...\n[info] compiling 2 Scala sources to /work/out ...\n"
      When("the locations are read")
      Then("the reported directory and its metadata sibling are the only ones")
      Semanticdb.locations(console) shouldBe Vector("/work/target/scala-3.3.8/classes", "/work/target/scala-3.3.8/meta",
        "/work/target/scala-3.3.8/test-classes", "/work/target/scala-3.3.8/test-meta", "/work/out")
      Semanticdb.locations("[error] no output") shouldBe Vector.empty
    }

    "never confirm from another text, an absent file or a damaged file" in {
      Given("a changed source, no file and a cut file")
      val changed = _order_text.replace("rate: Int", "rate: Long")
      val cases = Vector(
        (changed, Vector(_root(_meta, _file -> _scala3_document)), GapReason.Stale),
        (_order_text, Vector(_root(_classes), _root(_meta)), GapReason.Absent),
        (_order_text, Vector(_root(_meta, _file -> _scala3_document.dropRight(5))), GapReason.Unreadable))
      When("the evidence is collected")
      Then("the definition stays unconfirmed and the gap has its reason")
      cases.foreach { (text, roots, reason) =>
        val selection = _select(Input(_candidate, _findings(_member3), "", roots = roots), index = _index(_order -> text, _bad -> _bad_text))
        _discounted(selection).origin shouldBe Origin.Inference
        selection.collection.gaps.map(_.reason) shouldBe Vector(reason)
      }
    }

    "read any cut of a file without an exception" in {
      Given("a real file")
      When("it is cut at any byte")
      Then("it is a document or nothing")
      Test.check(Test.Parameters.default.withMinSuccessfulTests(200), Prop.forAll(Gen.choose(0, _scala3_document.length)) { size =>
        Semanticdb.documents(_scala3_document.take(size)).forall(_.size <= 1)
      }).passed shouldBe true
    }
  }
}
