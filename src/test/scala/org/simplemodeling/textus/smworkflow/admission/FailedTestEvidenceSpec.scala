package org.simplemodeling.textus.smworkflow.admission

import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import IncrementalSbtFailureDiagnosis as D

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
}
