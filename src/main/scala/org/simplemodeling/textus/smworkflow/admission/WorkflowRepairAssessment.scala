package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.SbtTestReassessment

/** Shared evidence gate for a bounded repair and a formal Phase Step.
  * This selects no command, grants no authority and creates no review waiver.
  * @since   Oct. 26, 2026
  *  version Nov. 29, 2026
  * @version Dec.  4, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowRepairAssessment {
  import WorkflowSbtValidation as T
  import RepositorySyncNativeMergeValidation as V

  def checksC(kind: String, scalaLint: String, selected: Vector[GoalPhaseNativeValidation.Check],
    receipts: Vector[V.Receipt]): Consequence[Unit] =
    if (selected != null && selected.exists(c => c != null && c.native.nonEmpty) && Set("code", "validation")(kind))
      purposeMixedChecksC(scalaLint, selected, receipts, requireBehavior = kind == "code")
    else _checks_c(kind, scalaLint, selected, receipts, false)

  def purposeFullChecksC(scalaLint: String, selected: Vector[GoalPhaseNativeValidation.Check],
    receipts: Vector[V.Receipt]): Consequence[Unit] =
    _checks_c("code", scalaLint, selected, receipts, true)

  def purposeCompileChecksC(scalaLint: String, selected: Vector[GoalPhaseNativeValidation.Check],
    receipts: Vector[V.Receipt]): Consequence[Unit] =
    _checks_c("code", scalaLint, selected, receipts, false, requiretest = false)

  /** Native project checks carry their own selection and evidence policy. A
    * mixed batch is accepted only against the exact selected typed requests;
    * no synthetic SBT compile or test is inferred for another tool. */
  def purposeMixedChecksC(scalaLint: String, selected: Vector[GoalPhaseNativeValidation.Check],
    receipts: Vector[V.Receipt], requireBehavior: Boolean = true, allowFullTest: Boolean = false,
    requireCompilation: Boolean = false): Consequence[Unit] = {
    val complete = selected != null && receipts != null && selected.nonEmpty &&
      selected.forall(c => c != null && c.scopeValid) && receipts.forall(_ != null) &&
      selected.map(_.identity).distinct == selected.map(_.identity) &&
      selected.map(_.identity) == receipts.map(_.identity) && selected.exists(_.native.nonEmpty) &&
      selected.zip(receipts).forall { (check, receipt) =>
        V.productSuccessful(receipt, check.repositoryCheck)
      }
    val lint = scalaLint == "off" || (scalaLint == "required" && selected != null &&
      selected.exists(_.sbtKind.contains(T.Kind.FixCheck)))
    val sbtPresent = selected != null && selected.exists(c => c != null && c.sbtKind.nonEmpty)
    val compiled = !sbtPresent || selected.exists(_.sbtKind.contains(T.Kind.Compile))
    val actualCompilation = complete && (if (sbtPresent) selected.exists(_.sbtKind.contains(T.Kind.Compile))
      else selected.exists(_.native.exists(_.purpose == WorkflowValidation.Purpose.Compile)))
    val behavioral = complete && selected.zip(receipts).exists { (check, receipt) =>
      check.native.exists(_.purpose == WorkflowValidation.Purpose.Test) && receipt.native.exists { observation =>
        observation.attempt.evidence.coverage.exists(c => c.executed.exists(n => n > 0 && c.skipped.exists(_ < n)))
      } || (check.sbtKind.contains(T.Kind.TestOnly) && receipt.sbt.flatMap(_.selection).exists(s =>
        s.completedSuites > 0 && s.testsRun > 0)) ||
        (allowFullTest && check.sbtKind.contains(T.Kind.Test) && _nonempty_full_test(receipt))
    }
    if (complete && lint && (!requireCompilation || actualCompilation) && (!requireBehavior || (compiled && behavioral))) Consequence.unit
    else Consequence.stateConflict("Purpose assessment requires exact successful selected checks, required Scala lint, and code compilation and nonempty behavioral evidence")
  }

  private def _checks_c(kind: String, scalalint: String, selected: Vector[GoalPhaseNativeValidation.Check],
    receipts: Vector[V.Receipt], allowfulltest: Boolean, requiretest: Boolean = true): Consequence[Unit] = {
    val compatibility = kind == StandaloneFixExecution.compatibilityReviewKind
    val complete = selected != null && receipts != null && selected.nonEmpty && selected.forall(_ != null) && receipts.forall(_ != null) &&
      selected.map(_.identity).distinct == selected.map(_.identity) &&
      receipts.map(_.identity) == selected.map(_.identity) &&
      selected.zip(receipts).forall((check, receipt) =>
        if (compatibility) compatibilityCheckPassed(check, receipt)
        else check.sbtKind.exists(V.productSuccessful(receipt, _)) &&
          check.testOnlySuites.forall(suites => receipt.sbt.exists(suites.matches)))
    val behavior = kind != "code" || (complete &&
      selected.exists(_.sbtKind.contains(T.Kind.Compile)) && (!requiretest || selected.zip(receipts).exists((check, receipt) =>
        (check.sbtKind.contains(T.Kind.TestOnly) && receipt.sbt.flatMap(_.selection).exists(s =>
          s.completedSuites > 0 && s.testsRun > 0)) ||
          (allowfulltest && check.sbtKind.contains(T.Kind.Test) && _nonempty_full_test(receipt)))))
    val lint = kind == "validation" || scalalint != "required" || (complete && selected.exists(_.sbtKind.contains(T.Kind.FixCheck)))
    if (!Set("code", "documentation", "validation", StandaloneFixExecution.compatibilityReviewKind)(kind) || !Set("off", "required")(scalalint))
      Consequence.stateConflict("Repair assessment requires its adopted code and lint policy")
    else if (!complete) Consequence.stateConflict("Repair assessment requires the exact complete successful typed check batch")
    else if (compatibility && !(scalalint == "off" && _compatibility_selection(selected)))
      Consequence.stateConflict("Compatibility review requires typed TestOnly with optional preceding Compile")
    else if (!behavior && !requiretest)
      Consequence.stateConflict("Purpose code assessment requires successful compilation before committing")
    else if (!behavior && allowfulltest)
      Consequence.stateConflict("Purpose code assessment requires compilation and a complete successful report for at least one executed test")
    else if (!behavior) Consequence.stateConflict("Code admission requires compilation and actually executed nonempty focused behavioral tests")
    else if (!lint) Consequence.stateConflict("Required Scala lint has no actual selected fix-check receipt")
    else Consequence.unit
  }

  private def _nonempty_full_test(receipt: V.Receipt): Boolean =
    receipt.managedSbt.exists(ref => ref.fullPassed.contains(true) && V.storedProductOutputValid(receipt)) ||
      receipt.processObservation.exists(process => SbtTestReassessment.assessFull(process).isRight)

  def standaloneSelectionC(input: StandaloneFixExecution.Input,
    selected: Vector[GoalPhaseNativeValidation.Check]): Consequence[Unit] =
    if (input.kind == StandaloneFixExecution.compatibilityReviewKind) {
      if (_compatibility_selection(selected)) Consequence.unit
      else Consequence.stateConflict("Compatibility review requires registered typed TestOnly with optional preceding Compile")
    } else if (input.kind != "code" || (selected != null && selected.forall(_ != null) && {
      val hasSbt = selected.exists(_.sbtKind.nonEmpty)
      val compiled = !hasSbt || selected.exists(_.sbtKind.contains(T.Kind.Compile))
      val behavior = selected.exists(c => c.sbtKind.contains(T.Kind.TestOnly) ||
        c.native.exists(_.purpose == WorkflowValidation.Purpose.Test))
      compiled && behavior
    })) Consequence.unit
    else Consequence.stateConflict("New standalone code requests require selected compilation for SBT and a behavioral test before execution")

  private[admission] def compatibilityCheckNames(checks: Vector[String]): Boolean =
    checks == Vector("test-only") || checks == Vector("compile", "test-only")

  private[admission] def compatibilityCheckPassed(check: GoalPhaseNativeValidation.Check, receipt: V.Receipt): Boolean =
    V.productSuccessful(receipt, check.repositoryCheck) &&
      (check.kind != T.Kind.TestOnly || receipt.sbt.flatMap(_.selection).exists(s => s.completedSuites > 0 && s.testsRun > 0))

  private def _compatibility_selection(selected: Vector[GoalPhaseNativeValidation.Check]): Boolean =
    selected != null && selected.forall(check => check != null && check.scopeValid && check.dependency.isEmpty &&
      !check.carLint && check.sbtKind.contains(if (check.identity == "compile") T.Kind.Compile else T.Kind.TestOnly)) &&
      compatibilityCheckNames(selected.map(_.identity))
}
