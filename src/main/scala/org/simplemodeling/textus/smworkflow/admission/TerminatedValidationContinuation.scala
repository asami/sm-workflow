package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.cncf.processexecution.ProcessExecutionTermination
import StandaloneFixExecution as S
import WorkflowSbtValidation as V

/** Eligibility over the original managed observation, never a process detector.
  * Old Wait checkpoints retain the complete attempt when the active prefix moves.
  * @since   Nov.  6, 2026
  *  version Nov.  8, 2026
  *  version Nov.  9, 2026
  * @version Nov. 18, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object TerminatedValidationContinuation {
  /** A canceled ScalaTest case or ZeroTests selection is not a live process.
    * ZeroTests stays unsuccessful; only a separately admitted direction can
    * select another attempt of this known-ended check.
    * Multiple complete reports may remain InvalidReport without preventing
    * source correction. They never become a successful selected-test result.
    * Actual assertion failures and incomplete captures stay out.
    */
  def unverified(state: S.State): Boolean = state != null && state.stage == "Wait" &&
    state.pendingCheck.isEmpty && state.candidate.nonEmpty && state.receipts.nonEmpty &&
    state.receipts.size <= state.selected.size && state.semanticReference.nonEmpty &&
    state.receipts.dropRight(1).zip(state.selected).forall((receipt, check) =>
      receipt.identity == check.identity && RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.kind)) && {
      val receipt = state.receipts.last
      val check = state.selected(state.receipts.size - 1)
      receipt.identity == check.identity && check.kind == V.Kind.TestOnly &&
        RepositorySyncNativeMergeValidation.storedProductOutputValid(receipt) &&
        receipt.sbt.exists(facts => facts.kind == check.kind && facts.outcome == V.Outcome.Unverified &&
          (receipt.managedSbt.exists(ref => ref.exitCode.contains(0) && ref.stdoutComplete && ref.stderrComplete) ||
            receipt.processObservation.exists(process =>
              process.termination == ProcessExecutionTermination.Exited(0) && WorkflowSbtCapture.valid(process, facts) &&
                !process.stdout.truncated && !process.stderr.truncated))) &&
        S.diagnostics(state, "selected-validation-continuation").lastOption.exists(d =>
          (d.testExecution.failedTests.contains(0) &&
            ((d.testExecution.testsRun.exists(_ > 0) && d.testExecution.completedSuites.exists(_ > 0)) ||
              (receipt.sbt.exists(_.reason.contains("ZeroTests")) &&
                d.testExecution.testsRun.contains(0L) && d.testExecution.completedSuites.contains(0))) ||
            (receipt.sbt.exists(_.reason.contains("InvalidReport")) &&
              d.testExecution.status == "executed-tests-observed" && multipleReportsWithoutFailures(receipt))) &&
            d.groups.forall(g => !Set("test-failure", "suite-abort", "compiler-error", "compilation-failure")(g.kind)))
    }

  // Continuation eligibility only: inspect every reported failure count without
  // summing reports or claiming which report belongs to the selected suites.
  private[admission] def multipleReportsWithoutFailures(receipt: RepositorySyncNativeMergeValidation.Receipt): Boolean =
    receipt.managedSbt.flatMap(_.multipleReportsClean).getOrElse(_multiple_reports_without_failures(receipt))

  private def _multiple_reports_without_failures(receipt: RepositorySyncNativeMergeValidation.Receipt): Boolean = {
    val tests = "Tests: succeeded [0-9]+, failed ([0-9]+), canceled [0-9]+, ignored [0-9]+, pending [0-9]+".r
    val suites = "Suites: completed [0-9]+, aborted ([0-9]+)".r
    val lines = (receipt.stdout.linesIterator ++ receipt.stderr.linesIterator).map(line =>
      line.replaceAll("\u001b\\[[0-9;]*[A-Za-z]", "").replaceFirst("^\\[(?:info|error|warn|debug)\\] ?", "")).toVector
    val failures = lines.collect { case tests(n) => n.toLongOption }
    val aborted = lines.collect { case suites(n) => n.toLongOption }
    failures.size > 1 && aborted.size > 1 && failures.forall(_.contains(0L)) && aborted.forall(_.contains(0L))
  }
  def eligible(state: S.State, progressDepth: Int = 0): Boolean = {
    val prefix = state.receipts.dropRight(1)
    progressDepth == 0 && state.stage == "Wait" && state.pendingCheck.isEmpty && state.candidate.nonEmpty &&
      state.receipts.nonEmpty && state.receipts.size <= state.selected.size &&
      prefix.zip(state.selected).forall { case (receipt, check) =>
        receipt.identity == check.identity && RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.kind)
      } && {
        val receipt = state.receipts.last
        val check = state.selected(prefix.size)
        receipt.identity == check.identity && receipt.sbt.exists(facts =>
          facts.kind == check.kind && facts.outcome == V.Outcome.Incomplete &&
            (receipt.managedSbt.exists(ref => RepositorySyncNativeMergeValidation.storedProductOutputValid(receipt) &&
              Set("output-limit-exceeded", "timed-out", "cancelled", "artifact-limit-exceeded")(ref.termination)) ||
            receipt.processObservation.exists(process => WorkflowSbtCapture.valid(process, facts) &&
              receipt.termination == WorkflowSbtCapture.termination(process) &&
              receipt.exitCode == WorkflowSbtCapture.exitCode(process) &&
              receipt.stdout == WorkflowSbtCapture.text(process.stdout).value &&
              receipt.stderr == WorkflowSbtCapture.text(process.stderr).value && (process.termination match {
                case ProcessExecutionTermination.OutputLimitExceeded(_) |
                    ProcessExecutionTermination.TimedOut | ProcessExecutionTermination.Cancelled |
                    ProcessExecutionTermination.ArtifactLimitExceeded => true
                case _ => false
              }))))
      }
  }
}
