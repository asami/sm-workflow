package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.cncf.processexecution.*
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseNativeValidation.Check
import GoalPhaseReleaseFocusedTests as R
import SplitPhaseExplicitPartitionFixture.take
import WorkflowSbtValidation.Kind

/** @since   Dec.  1, 2026
  * @version Dec.  1, 2026
  */
final class GoalPhaseReleaseFocusedTestsSpec extends AnyWordSpec with GivenWhenThen with Matchers {
  private val _suite = "fixture.RepairedSpec"
  private val _program = R.Program(3, "release-tests", Vector(_suite))
  private val _compile = Check("compile", 1, Kind.Compile)
  private val _full = Check("phase-full", 2, Kind.Test)
  private val _passed = """[info] Total number of tests run: 4
    |[info] Suites: completed 1, aborted 0
    |[info] Tests: succeeded 4, failed 0, canceled 0, ignored 0, pending 0
    |[info] All tests passed.
    |""".stripMargin
  private val _failed = """[info] RepairedSpec:
    |[info] - the fixture fails *** FAILED ***
    |[info] Total number of tests run: 5
    |[info] Suites: completed 2, aborted 0
    |[info] Tests: succeeded 4, failed 1, canceled 0, ignored 0, pending 0
    |[info] *** 1 TEST FAILED ***
    |[error] Failed tests:
    |[error]    fixture.RepairedSpec
    |[error] (Test / test) sbt.TestsFailedException: Tests unsuccessful
    |[error] Total time: 1 s
    |""".stripMargin
  private def _process(text: String, truncated: Boolean = false): ProcessExecutionResult = {
    val bytes = text.getBytes(UTF_8).toVector
    ProcessExecutionResult(ProcessExecutionTermination.Exited(1), ProcessExecutionCapture(bytes, bytes.size, truncated),
      ProcessExecutionCapture(Vector.empty, 0, false), Vector.empty, 10, "phase-full")
  }
  private def _change(path: String): GitTreeChange = {
    val a = take(GitObjectId.parseC("a" * 40))
    val b = take(GitObjectId.parseC("b" * 40))
    GitTreeChange("100644", "100644", Some(a), Some(b), "M", take(GitPath.parseC(path)))
  }

  "Release focused validation" should afterWord(
    "in spec:goal-phase-repair-continuation, example:E-RELEASE-FOCUS, rules:R-RELEASE-FOCUS") {
    "identify changed suites while preserving the required check order and membership" in {
      Given("a modified fixture suite, a product source and an exact host TestOnly program")
      val suite = _change("src/test/scala/fixture/RepairedSpec.scala")
      val product = _change("src/main/scala/fixture/Product.scala")
      val helper = _change("src/test/scala/fixture/TestData.scala")
      When("the exact repair delta and the required Phase schedule are evaluated")
      R.changedSuites(Vector(suite, product, helper)) shouldBe Vector(_suite)
      Vector(suite, product, helper).forall(R.existingScalaSource) shouldBe true
      R.existingScalaSource(_change("project/BuildInputs.scala")) shouldBe false
      Then("the focused suite precedes FULL, and plans with no FULL acquire only the focused check")
      R.select(Vector(_suite), Vector(_compile, _full), Vector(_program)) shouldBe
        R.Resolution.Focused(R.Selection(Vector(_program), Vector("compile", _program.check.identity, "phase-full")))
      R.select(Vector(_suite), Vector(_compile), Vector(_program)) shouldBe
        R.Resolution.Focused(R.Selection(Vector(_program), Vector("compile", _program.check.identity)))
      R.select(Vector(_suite), Vector(_compile, _full), Vector.empty) shouldBe R.Resolution.Missing(Vector(_suite))
    }

    "attribute only a complete failed FULL and an independent Scala suite source" in {
      Given("a multi-project capture with one genuine short list of fully qualified failed suites")
      When("actual complete and incomplete reports are assessed")
      R.failedSuites(_process(_passed + _failed)) shouldBe Some(Vector(_suite))
      R.failedSuites(_process(_passed + _failed, truncated = true)) shouldBe None
      R.failedSuites(_process(_passed + _failed.replace("canceled 0", "canceled 1"))) shouldBe None
      R.failedSuites(_process(_passed + _failed.replace("fixture.RepairedSpec", "Unknown"))) shouldBe None
      R.failedSuites(_process(_passed + _failed.replace("failed 1", "failed 2"))) shouldBe None
      R.failedSuites(_process(_passed + _failed.replace("[info] RepairedSpec:", "[info] ForeignSpec:"))) shouldBe None
      R.failedSuites(_process(_passed + _failed.replace("[info] - the fixture fails",
        "[info] SomeOtherCheck:\n[info] - the fixture fails"))) shouldBe None
      R.failedSuites(_process(_passed + "[error] project compilation failed\n" + _failed)) shouldBe None
      Then("a distinct shared top-level declaration prevents narrow reuse")
      val single = "package fixture\nfinal class RepairedSpec extends AnyWordSpec {\n  val ready = true\n}\n"
      R.independentSuiteSource(single, _suite) shouldBe true
      R.independentSuiteSource(single.replace("final class", "class"), _suite) shouldBe false
      R.independentSuiteSource(single + "object SharedTestData\n", _suite) shouldBe false
      R.independentSuiteSource(single + "@targetName(\"other\") def other = {\n  true\n}\n", _suite) shouldBe false
      R.independentSuiteSource(single.replace("package fixture", "package foreign"), _suite) shouldBe false
      val shared = "package fixture\nprivate[fixture] object Shared { val value = 1 }\n" +
        "final class RepairedSpec extends AnyWordSpec {\n  val ready = false\n}\n"
      val repaired = shared.replace("ready = false", "ready = true")
      R.independentSuiteEdit(shared, repaired, _suite) shouldBe true
      R.independentSuiteEdit(shared, repaired.replace("value = 1", "value = 2"), _suite) shouldBe false
    }

    "distinguish ordinary Scala comments from changes to code, literals and directives" in {
      val original = "/** Old documentation. */\nobject Product {\n" +
        "  val value = s\"value // literal: ${42}\" // Old explanation\n}\n"
      val documented = original.replace("Old documentation.", "Updated documentation.\n  * Another line.")
        .replace("Old explanation", "Updated explanation")
      val commentOnly = WorkflowSourceHistoryRule.commentsEquivalent
      commentOnly(original, documented) shouldBe true
      commentOnly(original, documented.replace("${42}", "${43}")) shouldBe false
      commentOnly(original, documented.replace("// literal", "// changed literal")) shouldBe false
      commentOnly(original, documented.replace("// Updated explanation", "//> using dep example")) shouldBe false
      commentOnly("val n = a/* separates */b\n", "val n = ab\n") shouldBe false
      commentOnly("val n = 1 // Explanation\n", "val n = 1\n") shouldBe true
      val leadingBlock = "object Product:\n  /* declaration */ val x = 1\n  val y = 2\n"
      commentOnly(leadingBlock, leadingBlock.replace("/* declaration */ ", "  ")) shouldBe false
      val standalone = original.replace("  val value", "  // Explains the value\n  val value")
      commentOnly(original, standalone) shouldBe true
      commentOnly(standalone, original) shouldBe true
      val leadingOperator = "val n = 1\n  // Before a leading operator\n  + 2\n"
      commentOnly(leadingOperator, "val n = 1\n  + 2\n") shouldBe false
      commentOnly(leadingOperator, "val n = 1\n\n  + 2\n") shouldBe false
      val multilineBeforeOperator = "val n = 1\n/*\n  Explanation\n*/\n  + 2\n"
      commentOnly(multilineBeforeOperator, multilineBeforeOperator.replace("Explanation", " ")) shouldBe false
      commentOnly(multilineBeforeOperator, multilineBeforeOperator.replace("Explanation", 0x3000.toChar.toString)) shouldBe true
    }
  }
}
