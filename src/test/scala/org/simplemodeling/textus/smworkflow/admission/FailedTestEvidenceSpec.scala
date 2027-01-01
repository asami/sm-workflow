package org.simplemodeling.textus.smworkflow.admission

import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import IncrementalSbtFailureDiagnosis as D
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Finds the failed tests of a check and their place in the candidate. The shapes are those of retained output.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class FailedTestEvidenceSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _paths = Vector("src/main/scala/sample/order/Order.scala", "src/test/scala/sample/order/OrderSpec.scala",
    "src/test/scala/sample/order/OrderFixture.scala", "src/test/scala/sample/stock/OrderFixture.scala")

  private val _console =
    """[info] StockSpec:
      |[info] Stock
      |[info] - should count
      |[info] OrderSpec:
      |[info] An order
      |[info] - should keep its total *** FAILED ***
      |[info]   3 was not equal to 4 (OrderSpec.scala:21)
      |[info] - should be sent
      |[info]   + Given an order
      |[info] Another order
      |[info] - should name its owner *** FAILED ***
      |[info]   java.lang.IllegalStateException: no owner
      |[info]
      |[info] unindented detail
      |[info]   -  val removed = 1
      |[info]   +  val added = 1
      |[info]   at scala.Predef$.require(Predef.scala:337)
      |[info]   at sample.order.OrderFixture$.owner(OrderFixture.scala:9)
      |[info]   at sample.order.OrderSpec.$init$$$anonfun$1(OrderSpec.scala:33)
      |[info]   ...
      |[info]   + When it is read
      |[error] Failed tests:
      |[error] 	sample.order.OrderSpec
      |[error] (Test / test) sbt.TestsFailedException: Tests unsuccessful
      |""".stripMargin

  private def _report(failure: String, suite: String = "sample.order.OrderSpec"): String =
    s"""<?xml version='1.0' encoding='UTF-8'?>
       |<testsuite hostname="host" name="$suite" tests="2" errors="0" failures="1" skipped="0" time="1.0" timestamp="2026-12-25T05:05:25">
       |  <properties><property name="java.version" value="21"/></properties>
       |  <testcase classname="$suite" name="An order should be sent" time="0.1"></testcase>
       |  <testcase classname="$suite" name="An order should keep its total" time="0.1">$failure</testcase>
       |  <system-out><![CDATA[at sample.Other.run(Other.scala:1)]]></system-out>
       |</testsuite>""".stripMargin

  private val _assertion = """<failure message="3 was not equal to 4" type="org.scalatest.exceptions.TestFailedException">org.scalatest.exceptions.TestFailedException: 3 was not equal to 4
      |	at org.scalatest.matchers.MatchersHelper$.indicateFailure(MatchersHelper.scala:392)
      |	at sample.order.OrderFixture$.check(OrderFixture.scala:5)
      |	at sample.order.OrderSpec.$init$$$anonfun$1(OrderSpec.scala:21)
      |</failure>""".stripMargin

  "A failed test" when {
    "a structured report names it" should {
      "have its suite, test name, assertion and place in the candidate" in {
        Given("the report that sbt writes for a failed assertion")
        val report = D.testReport(_report(_assertion)).fold(fail(_), identity)

        When("its failure is located in the candidate")
        val failure = report.failures.head
        val located = D.locate(failure, _paths)

        Then("the assertion in the suite is found, and the sides of the comparison are kept")
        report.started shouldBe Some("2026-12-25T05:05:25")
        report.failures.size shouldBe 1
        failure.suite shouldBe "sample.order.OrderSpec"
        failure.test shouldBe "An order should keep its total"
        failure.message shouldBe "3 was not equal to 4"
        failure.assertion shouldBe Some(D.Assertion("4", "3"))
        located.map(x => x._1.line -> x._2) shouldBe
          Some(21 -> D.SourceResolution.Found("src/test/scala/sample/order/OrderSpec.scala"))
      }

      "replace the console entry of the same suite only when it is from the same run" in {
        val report = D.testReport(_report(_assertion)).fold(fail(_), identity)
        val merged = D.failedTests(_console.replaceAll("(?s)\\[info\\] Another order.*?\\[error\\]", "[error]"), Vector(report))
        merged.map(x => x.test -> x.source) shouldBe Vector("An order should keep its total" -> D.FailedTestSource.Report)

        val other = D.testReport(_report(_assertion, "sample.stock.StockSpec")).fold(fail(_), identity)
        D.failedTests(_console, Vector(other)).map(_.source).distinct shouldBe Vector(D.FailedTestSource.Console)

        val older = report.copy(failures = report.failures.map(_.copy(test = "An order should be removed")))
        D.failedTests(_console, Vector(older)).map(_.source).distinct shouldBe Vector(D.FailedTestSource.Console)
      }

      "not bring back a suite of the same simple name that this run did not fail" in {
        Given("a run that fails only one of two suites, and an earlier report of the other")
        val report = D.testReport(_report(_assertion)).fold(fail(_), identity)
        val earlier = D.testReport(_report(_assertion, "sample.stock.OrderSpec")).fold(fail(_), identity)
        val printed = _console.replaceAll("(?s)\\[info\\] Another order.*?\\[error\\]", "[error]")
        D.failedTests(printed, Vector(earlier, report)).map(x => x.suite -> x.source) shouldBe
          Vector("sample.order.OrderSpec" -> D.FailedTestSource.Report)

        When("the output ends before sbt names the suites")
        val cut = printed.substring(0, printed.indexOf("[error] Failed tests:"))

        Then("a report is used only when it is the only one with the printed name")
        D.failedTests(cut, Vector(earlier, report)).map(_.source) shouldBe Vector(D.FailedTestSource.Console)
        D.failedTests(cut, Vector(report)).map(_.source) shouldBe Vector(D.FailedTestSource.Report)
      }

      "be the only description when the check prints no failure" in {
        Given("the output of the admission check, which names only the failed suite")
        val output = "[info] *** 1 TEST FAILED ***\n[error] Failed tests:\n[error] \tsample.order.OrderSpec\n"
        D.consoleFailures(output) shouldBe Vector.empty
        D.failedSuites(output) shouldBe Vector("sample.order.OrderSpec")

        val report = D.testReport(_report(_assertion)).fold(fail(_), identity)
        D.failedTests(output, Vector(report)).map(_.test) shouldBe Vector("An order should keep its total")
      }

      "be refused when the report is broken or brings a document type" in {
        D.testReport("<testsuite name=").isLeft shouldBe true
        D.testReport("<testsuite/>").isLeft shouldBe true
        D.testReport("<!DOCTYPE testsuite [<!ENTITY x SYSTEM \"file:///etc/hosts\">]>" +
          "<testsuite name=\"A\"><testcase name=\"b\"><failure>&x;</failure></testcase></testsuite>").isLeft shouldBe true
      }
    }

    "only the console names it" should {
      "resolve an assertion that prints a file without its folder" in {
        val failures = D.consoleFailures(_console)
        failures.map(x => (x.suite, x.test)) shouldBe Vector(
          ("OrderSpec", "An order should keep its total"), ("OrderSpec", "Another order should name its owner"))
        failures.head.assertion shouldBe Some(D.Assertion("4", "3"))
        failures.head.site shouldBe Some(D.TestSite("OrderSpec.scala", 21, None))
        D.locate(failures.head, _paths).map(_._2) shouldBe
          Some(D.SourceResolution.Found("src/test/scala/sample/order/OrderSpec.scala"))
      }

      "keep the lines of an exception message and use the first call in the suite" in {
        val failure = D.consoleFailures(_console)(1)
        failure.message should include("unindented detail")
        failure.message should include("val added = 1")
        failure.assertion shouldBe None
        failure.site.map(_.line) shouldBe Some(33)
        failure.calls.map(_.file) shouldBe Vector("Predef.scala", "OrderFixture.scala", "OrderSpec.scala")
      }

      "use the nearest call of the candidate when no call of the suite is printed" in {
        val failure = D.consoleFailures(_console.replaceAll(".*OrderSpec\\.scala:33.*\n", ""))(1)
        failure.site shouldBe None
        D.locate(failure, _paths).map(x => x._1.line -> x._2) shouldBe
          Some(9 -> D.SourceResolution.Found("src/test/scala/sample/order/OrderFixture.scala"))
      }

      "pass over a library call that shares a file name with the candidate" in {
        val calls = Vector(D.TestSite("Validated.scala", 10, Some("cats.data.Validated")),
          D.TestSite("Order.scala", 7, Some("sample.order.Order")))
        val failure = D.FailedTest("sample.order.OrderSpec", "a", "b", None, None, calls, D.FailedTestSource.Report)
        val paths = _paths :+ "src/main/scala/sample/form/Validated.scala"
        D.locate(failure, paths) shouldBe
          Some(calls(1) -> D.SourceResolution.Found("src/main/scala/sample/order/Order.scala"))
        D.locate(failure.copy(calls = calls.take(1)), paths).map(_._2) shouldBe
          Some(D.SourceResolution.Unconfirmed("src/main/scala/sample/form/Validated.scala"))
      }

      "keep an unclear assertion place instead of a caller" in {
        val site = D.TestSite("OrderFixture.scala", 5, None)
        val failure = D.FailedTest("OrderSpec", "a", "b", None, Some(site),
          Vector(D.TestSite("Order.scala", 7, Some("sample.order.Order"))), D.FailedTestSource.Console)
        D.locate(failure, _paths).map(x => x._1 -> x._2.getClass) shouldBe
          Some(site -> classOf[D.SourceResolution.Ambiguous])
      }

      "leave the closing summary of the run out of the message" in {
        val text = "[info] OrderSpec:\n[info] A\n[info] - b *** FAILED ***\n[info]   no place\n" +
          "[info] Run completed in 1 second.\n[info] Total number of tests run: 1\n"
        D.consoleFailures(text).map(_.message) shouldBe Vector("no place")
      }
    }

    "a value contains the words of the matcher" should {
      "leave the two sides unknown" in {
        val text = "[info] OrderSpec:\n[info] A\n[info] - b *** FAILED ***\n" +
          "[info]   \"1 did not equal 2\" did not equal \"x\" (OrderSpec.scala:3)\n"
        D.consoleFailures(text).map(_.assertion) shouldBe Vector(None)
      }
    }
  }

  "A file name of tool output" should {
    "be ambiguous when several files have it, and its class decides between them" in {
      D.resolveSource("OrderFixture.scala", None, _paths) shouldBe D.SourceResolution.Ambiguous(Vector(
        "src/test/scala/sample/order/OrderFixture.scala", "src/test/scala/sample/stock/OrderFixture.scala"))
      D.resolveSource("OrderFixture.scala", Some("sample.stock.OrderFixture$"), _paths) shouldBe
        D.SourceResolution.Found("src/test/scala/sample/stock/OrderFixture.scala")
      D.resolveSource("OrderFixture.scala", Some("other.OrderFixture"), _paths) shouldBe a[D.SourceResolution.Ambiguous]
    }

    "stay unconfirmed when its class belongs to another package" in {
      D.resolveSource("Order.scala", Some("library.Order"), _paths) shouldBe
        D.SourceResolution.Unconfirmed("src/main/scala/sample/order/Order.scala")
      D.resolveSource("Missing.scala", None, _paths) shouldBe D.SourceResolution.Absent
    }

    "match a full path by its end" in {
      D.resolveSource("/work/a/src/main/scala/sample/order/Order.scala", None, _paths) shouldBe
        D.SourceResolution.Found("src/main/scala/sample/order/Order.scala")
      D.resolveSource("/work/other/Order.scala", None, _paths) shouldBe D.SourceResolution.Absent
    }

    "never resolve to one of several equal names" in {
      val folder = Gen.oneOf("a", "b", "c", "d")
      val property = Prop.forAll(Gen.listOf(folder), Gen.oneOf("A.scala", "B.scala")) { (folders, name) =>
        val paths = folders.toVector.distinct.map(_ + "/A.scala") :+ "z/B.scala"
        val count = paths.count(_.endsWith("/" + name))
        D.resolveSource(name, None, paths) match {
          case D.SourceResolution.Found(path) => count == 1 && path.endsWith("/" + name)
          case D.SourceResolution.Ambiguous(found) => count > 1 && found.size == count
          case D.SourceResolution.Absent => count == 0
          case D.SourceResolution.Unconfirmed(_) => false
        }
      }
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }
  }

  private val _main = "src/main/scala/sample/order/Order.scala"
  private val _spec = "src/test/scala/sample/order/OrderSpec.scala"
  private val _fixture = "src/test/scala/sample/order/OrderFixture.scala"
  private val _large = Vector.tabulate(200)(i => s"  def other$i: Int = $i").mkString("\n")
  private val _sources = Vector(
    _main -> s"package sample.order\n\nobject Order {\n  def total(values: Vector[Int]): Int = {\n    values.sum\n  }\n  def renamed: Int = 1\n$_large\n}\n",
    _fixture -> s"package sample.order\n\nobject OrderFixture {\n  val values = Vector(1, 2)\n  def total(): Int =\n    Order.total(values)\n$_large\n}\n",
    _spec -> (s"package sample.order\n\nclass OrderSpec extends AnyWordSpec {\n  private val _expected = 4\n  \"An order\" should {\n" +
      "    \"keep its total\" in {\n      OrderFixture.total() shouldBe _expected\n    }\n    \"be sent\" in {\n      Order.renamed shouldBe 1\n    }\n  }\n" +
      s"$_large\n}\n"))
  private val _change = s"diff --git a/$_main b/$_main\n--- a/$_main\n+++ b/$_main\n@@ -4,4 +4,4 @@ object Order {\n" +
    "   def total(values: Vector[Int]): Int = {\n-    values.sum + 1\n+    values.sum\n   }\n-  def named: Int = 1\n+  def renamed: Int = 1\n"
  private def _failure(test: String, line: Int): D.FailedTest = D.FailedTest("sample.order.OrderSpec", test, "3 was not equal to 4",
    Some(D.Assertion("4", "3")), Some(D.TestSite("OrderSpec.scala", line, Some("sample.order.OrderSpec"))),
    Vector(D.TestSite("OrderSpec.scala", line, Some("sample.order.OrderSpec"))), D.FailedTestSource.Report)
  private def _select(failures: Vector[D.FailedTest], sources: Vector[(String, String)] = _sources): FailedTestEvidence.Selection = {
    val candidate = Candidate("sample", "tree-1")
    val input = FailedTestEvidence.Input(candidate, "test", "receipt:test:stdout", failures, _change,
      Vector(FailedTestEvidence.EarlierFix("repair-1", "Changed the sum", Vector(_main))))
    FailedTestEvidence.select(input, new Lookups[Found](candidate, LookupLimits(100, 1000), () => 0L),
      Index.of(sources.map((path, text) => SourceFile(path, "blob", text)))).fold(failure => fail(failure.toString), identity)
  }
  private def _excerpts(selection: FailedTestEvidence.Selection, relation: String): Vector[(String, Int, Int)] =
    selection.collection.items.filter(_.identity.startsWith(relation + ":")).map(_.fact).collect {
      case Fact.Excerpt(Location(path, Some(range)), _) => (path, range.firstLine, range.lastLine) }

  "The evidence of a failed test" should {
    "hold the assertion, the test, its fixtures and the changed method without a complete file" in {
      Given("a failed test that reaches the changed method through a fixture")
      When("its evidence is selected")
      val selection = _select(Vector(_failure("An order should keep its total", 7)))
      Then("the failure has both values, its place, the log reference and the earlier repair")
      val failure = selection.collection.items.find(_.identity.startsWith("failure:")).getOrElse(fail("no failure"))
      failure.fact shouldBe Fact.TestFailure("test", "sample.order.OrderSpec", "An order should keep its total",
        Some(Location(_spec, Some(Range(7, 7)))), "3 was not equal to 4", Some("4"), Some("3"))
      failure.extension.map(_.value.noSpaces).getOrElse("") should (include("receipt:test:stdout") and include("Changed the sum"))
      And("the test body, the fixtures it names and the method under test are complete declarations")
      _excerpts(selection, "test") shouldBe Vector((_spec, 6, 8))
      _excerpts(selection, "fixture").toSet shouldBe Set((_spec, 4, 4), (_fixture, 4, 4), (_fixture, 5, 6))
      _excerpts(selection, "subject") shouldBe Vector((_main, 4, 6))
      And("no complete file is included")
      encodedBytes(selection.collection) should be < _sources.map(_._2.length).min
      And("the changed declaration that the test does not name is listed")
      selection.collection.gaps.map(_.detail) shouldBe Vector("1 changed declarations that no failed test names: Order.scala:7 renamed")
    }

    "share an excerpt between tests and count a repeated report once" in {
      Given("two failed tests, one of them reported twice")
      val first = _failure("An order should keep its total", 7)
      val second = _failure("An order should be sent", 10)
      When("their evidence is selected")
      val selection = _select(Vector(first, second, first))
      Then("each test is one requirement with its own body")
      selection.collection.request.requirements.map(_.description) shouldBe Vector(
        "Correct the failed test An order should be sent of sample.order.OrderSpec",
        "Correct the failed test An order should keep its total of sample.order.OrderSpec")
      _excerpts(selection, "test") shouldBe Vector((_spec, 6, 8), (_spec, 9, 11))
      selection.collection.items.count(_.identity.startsWith("failure:")) shouldBe 2
      selection.collection.gaps shouldBe Vector.empty
    }

    "use the failing line when several tests have the name" in {
      Given("a suite with one test title in two groups, and a second suite with the same simple name")
      val suite = "package p\n\nclass OSpec extends AnyWordSpec {\n  \"an order\" should {\n    \"be sent\" in {\n      check(1)\n    }\n  }\n" +
        "  \"a bill\" should {\n    \"be sent\" in {\n      check(2)\n    }\n  }\n}\n"
      val one = Vector("src/test/scala/p/OSpec.scala" -> suite)
      val two = one :+ ("src/test/scala/q/OSpec.scala" -> suite.replace("package p", "package q"))
      def _reported_(line: Option[Int]): D.FailedTest = D.FailedTest("OSpec", "be sent", "failed", None,
        line.map(D.TestSite("OSpec.scala", _, None)), Vector.empty, D.FailedTestSource.Console)
      def _tests_(selection: FailedTestEvidence.Selection): Vector[Item] = selection.collection.items.filter(_.identity.startsWith("test:"))
      When("the output has the line, has no line, or fits both suites")
      val located = _select(Vector(_reported_(Some(11))), one)
      val unlocated = _select(Vector(_reported_(None)), one)
      val both = _select(Vector(_reported_(Some(11))), two)
      Then("the line selects one test")
      _excerpts(located, "test") shouldBe Vector(("src/test/scala/p/OSpec.scala", 10, 12))
      _tests_(located).map(_.origin) shouldBe Vector(Origin.ToolFact)
      And("otherwise every test of the name is unconfirmed and a gap says so")
      Vector(unlocated, both).foreach { selection =>
        _tests_(selection).size should be > 1
        _tests_(selection).map(_.origin).distinct shouldBe Vector(Origin.Inference)
        selection.collection.gaps.map(_.reason) should contain(GapReason.Ambiguous)
      }
    }

    "name a changed file without an excerpt" in {
      Given("a change that adds a binary file, renames a file and changes a file mode")
      val change = _change + "diff --git a/a.png b/a.png\nnew file mode 100644\nindex 0..1\nBinary files /dev/null and b/a.png differ\n" +
        "diff --git a/x.txt b/y.txt\nsimilarity index 100%\nrename from x.txt\nrename to y.txt\n" +
        "diff --git a/run.sh b/run.sh\nold mode 100644\nnew mode 100755\n"
      When("the evidence is selected")
      val candidate = Candidate("sample", "tree-1")
      val selection = FailedTestEvidence.select(FailedTestEvidence.Input(candidate, "test", "log", Vector(_failure("An order should keep its total", 7)),
        change, Vector.empty), new Lookups[Found](candidate, LookupLimits(100, 1000), () => 0L),
        Index.of(_sources.map((path, text) => SourceFile(path, "blob", text)))).fold(failure => fail(failure.toString), identity)
      Then("one gap names the three")
      selection.collection.gaps.map(_.detail).mkString("\n") should (include("a.png has a binary change") and
        include("y.txt is renamed from x.txt") and include("run.sh has the new file mode 100755"))
    }

    "say what it cannot find" in {
      Given("a suite that cannot be divided, a place that is not in the candidate and no failed test")
      val broken = _sources.map((path, text) => path -> (if (path == _spec) text.dropRight(2) else text))
      val unknown = _failure("An order should fly", 7).copy(suite = "sample.Unknown", site = None, calls = Vector.empty)
      When("the evidence is selected")
      Then("each has its own reason")
      _select(Vector(_failure("An order should keep its total", 7)), broken).collection.gaps.map(_.reason) should contain(GapReason.Unreadable)
      _select(Vector(unknown)).collection.gaps.map(_.reason) should contain allOf (GapReason.Unknown, GapReason.Absent)
      FailedTestEvidence.select(FailedTestEvidence.Input(Candidate("sample", "tree-1"), "test", "log", Vector.empty, "", Vector.empty),
        new Lookups[Found](Candidate("sample", "tree-1"), LookupLimits(1, 1), () => 0L), Index.of(Vector.empty)) shouldBe
        Left(FailedTestEvidence.Failure.NoFailedTest)
    }
  }
}
