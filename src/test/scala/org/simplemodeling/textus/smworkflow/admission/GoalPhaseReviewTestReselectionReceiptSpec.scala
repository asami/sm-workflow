package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseReviewTestReselection as R
import WorkflowSbtValidation.{Facts, Kind, Outcome}
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseReviewTestReselectionReceiptSpec extends AnyWordSpec with Matchers {
  "The terminal qualifier for supplemental reselection" should {
    "reject unknown termination, lost output, failures and a crossed program" in {
      val program = GoalPhaseReleaseFocusedTests.Program(7, "fixture-test-only", Vector("example.MixedSpec"))
      val direction = R.Direction(4378, 4381, "1" * 40, "2" * 40, "example.MixedSpec",
        "Mixed suite should require optional setup", "Omit only the installed reader opt-in")
      val report = """[info] MixedSpec:
        |[info] Mixed suite
        |[info] - should require optional setup !!! CANCELED !!!
        |[info] - should keep the first case
        |[info] - should keep the second case
        |[info] Run completed in 1 second.
        |[info] Total number of tests run: 2
        |[info] Suites: completed 1, aborted 0
        |[info] Tests: succeeded 2, failed 0, canceled 1, ignored 0, pending 0
        |[info] All tests passed.
        |""".stripMargin
      def capture(text: String) = {
        val bytes = text.getBytes(UTF_8).toVector
        ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      }
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), capture(report), capture(""),
        Vector.empty, 1L, program.identity)
      val receipt = RepositorySyncNativeMergeValidation.Receipt("review-test-only-7", "exited", Some(0), report, "",
        Some(Facts(Kind.TestOnly, Outcome.Unverified, None, Some("FailedTests"))), Some(process),
        executionWorkspace = Some(program.workspace))
      take(R.remainingCases(direction, program, receipt)) shouldBe
        Vector("Mixed suite should keep the first case", "Mixed suite should keep the second case")
      val failures = Vector(
        process.copy(termination = ProcessExecutionTermination.TerminationUnconfirmed),
        process.copy(stdout = process.stdout.copy(truncated = true)),
        process.copy(stdout = capture(report.replace("failed 0", "failed 1"))),
        process.copy(stdout = capture(report.replace("[info] - should keep the first case\n", ""))),
        process.copy(safeProgramIdentity = "foreign-test-only"))
      failures.foreach(value =>
        R.remainingCases(direction, program, receipt.copy(processObservation = Some(value))).isSuccess shouldBe false)
    }
  }
}
