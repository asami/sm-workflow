package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{ProcessExecutionTermination, SbtScenarioSelection, SbtTestReassessment, SbtTestSelectionFailure, SbtTestSelectionResult, SbtSuiteNameConfirmation}
import GoalPhaseNativeRun as F
import GoalPhaseNativeValidation as V
import GoalPhaseReleaseFocusedTests.Program

/** A new exact selection after a terminated supplemental TestOnly cancellation.
  * The rejected aggregate never becomes a successful receipt.
  */
private[admission] object GoalPhaseReviewTestReselection {
  val parameter = "reviewTestReselection"
  val causePrefix = GoalPhaseReviewFollowup.causePrefix + "reselection:"
  private val _schema = "sm-workflow.review-test-reselection.v1"

  final case class Direction(sourceRevision: Long, completedRevision: Long, head: String, tree: String,
    suite: String, excludedCase: String, reason: String)
  final case class Selection(direction: Direction, original: Program,
    remainingSuites: Vector[Program], remainingCases: Vector[String], firstCaseOrdinal: Int) {
    def caseChecks: Vector[V.Check] = remainingCases.indices.map { index =>
      val ordinal = firstCaseOrdinal + index
      V.Check("review-test-case-" + ordinal, ordinal, WorkflowSbtValidation.Kind.TestOnly)
    }.toVector
    def supplemental: Vector[V.Check] = remainingSuites.map(GoalPhaseReviewFollowup.check) ++ caseChecks
  }
  import GoalPhaseReviewFollowup.given
  private given Encoder[Direction] = deriveEncoder
  private given Decoder[Direction] = deriveDecoder
  private given Encoder[Selection] = deriveEncoder
  private given Decoder[Selection] = deriveDecoder

  def inputC(raw: String): Consequence[Direction] =
    Option(raw).filter(_.length <= 4096).flatMap(io.circe.parser.parse(_).toOption).flatMap { wire =>
      wire.as[Direction].toOption.filter(value => valid(value) && wire == value.asJson)
    }.map(Consequence.success).getOrElse(F.invalid("Review TestOnly reselection requires exact candidate, completed revision and named optional case"))

  private def valid(d: Direction): Boolean = d != null && d.sourceRevision > 0 && d.completedRevision > d.sourceRevision &&
    d.completedRevision < Long.MaxValue && Vector(d.head, d.tree).forall(x => x != null && x.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) &&
    GoalPhaseReviewFollowup.suitesValid(Vector(d.suite)) && SbtScenarioSelection(d.suite, d.excludedCase).validateC.isSuccess &&
    d.reason != null && d.reason.trim.nonEmpty && d.reason.length <= 512 && !d.reason.exists(_.isControl)

  def applies(target: GoalPhaseQualification.Target): Boolean =
    GoalPhaseReviewFollowup.applies(target) && target.policyRevision == "2"

  def capture(value: Selection): String =
    io.circe.Json.obj("schema" -> _schema.asJson, "selection" -> value.asJson).noSpaces

  def captured(target: GoalPhaseQualification.Target): Option[Selection] = if (!applies(target)) None
    else io.circe.parser.parse(target.hostPlan).toOption.flatMap(_.hcursor.get[Selection]("selection").toOption).filter { value =>
      valid(value.direction) && value.original != null && value.remainingSuites != null &&
        value.remainingCases != null && value.remainingCases.size <= 16 &&
        value.firstCaseOrdinal > 0 && value.firstCaseOrdinal <= Int.MaxValue - value.remainingCases.size &&
        value.remainingCases.distinct == value.remainingCases && !value.remainingCases.contains(value.direction.excludedCase) &&
        value.remainingCases.forall(name => SbtScenarioSelection(value.direction.suite, name).validateC.isSuccess) &&
        value.original.classes.contains(value.direction.suite) &&
        value.remainingSuites.flatMap(_.classes).sorted == value.original.classes.filterNot(_ == value.direction.suite).sorted &&
        value.supplemental == target.supplemental && target.frontierRevision == value.direction.completedRevision &&
        target.candidate.head == value.direction.head && target.candidate.tree == value.direction.tree &&
        capture(value) == target.hostPlan
    }

  def caseTarget(payload: V.Payload, check: V.Check): Option[(String, SbtScenarioSelection)] =
    payload.qualification.flatMap(q => captured(q.target).orElse(
      GoalPhaseReviewFollowup.previousReselection(q.target).flatMap(value => captured(value._1)))).flatMap { value =>
      val index = value.caseChecks.indexOf(check)
      value.remainingCases.lift(index).map(name => value.original.workspace -> SbtScenarioSelection(value.direction.suite, name))
    }

  /** The reporter narrows the selector only. Positive execution is proved by
    * new typed receipts for the remainder, never by these old display rows.
    */
  def remainingCases(direction: Direction, program: Program, receipt: RepositorySyncNativeMergeValidation.Receipt):
      Consequence[Vector[String]] = {
    val selected = for {
      process <- receipt.processObservation.filter(p => p.termination == ProcessExecutionTermination.Exited(0) &&
        p.safeProgramIdentity == program.identity && receipt.executionWorkspace.contains(program.workspace))
      facts <- receipt.sbt.filter(f => f.kind == WorkflowSbtValidation.Kind.TestOnly &&
        f.outcome == WorkflowSbtValidation.Outcome.Unverified && f.reason.contains("FailedTests") &&
        WorkflowSbtCapture.valid(process, f))
      report = SbtTestReassessment.assess(program.classes, process)
      observed = report.observation
      if report.selection == SbtTestSelectionResult.Rejected(SbtTestSelectionFailure.FailedTests) &&
        observed.captureComplete && observed.nameConfirmation == SbtSuiteNameConfirmation.Complete &&
        observed.completedSuites.contains(program.classes.size.toLong) && observed.abortedSuites.contains(0L) &&
        observed.failed.contains(0L) && observed.canceled.contains(1L) && observed.ignored.contains(0L) &&
        observed.pending.contains(0L) && observed.testsRun == observed.succeeded && observed.testsRun.exists(_ > 0)
      total <- observed.testsRun
      rows <- _case_rows(WorkflowSbtCapture.text(process.stdout).value, program.classes, direction, total)
      if rows.size <= 16
    } yield rows
    selected.map(Consequence.success).getOrElse(F.invalid(
      "Review TestOnly reselection requires the complete ended fixed report with exactly the named canceled case and no failed tests"))
  }

  private def _case_rows(stdout: String, classes: Vector[String], d: Direction, passed: Long): Option[Vector[String]] = {
    val lines = stdout.linesIterator.toVector
    val headers = classes.flatMap(name => Vector(name, name.split('.').last)).map(name => "[info] " + name + ":").toSet
    val selected = Set("[info] " + d.suite + ":", "[info] " + d.suite.split('.').last + ":")
    val index = lines.indexWhere(selected.contains)
    val marker = " !!! CANCELED !!!"
    if (index < 0 || lines.count(selected.contains) != 1 || lines.count(_.endsWith(marker)) != 1 ||
        lines.count(_.matches("""\[info\] +\- .*""")).toLong - 1 != passed) None
    else {
      val block = lines.drop(index + 1).takeWhile(line => !headers(line) && !line.startsWith("[info] Run completed"))
      val names = block.collect { case line if line.startsWith("[info] - ") => line.stripPrefix("[info] - ") }
      val scopes = block.collect { case line if line.startsWith("[info] ") &&
        !line.stripPrefix("[info] ").startsWith(" ") && !line.startsWith("[info] - ") => line.stripPrefix("[info] ") }
      val hasNestedCase = block.exists(_.matches("""\[info\]  +- .*"""))
      val full = if (scopes.size == 1) names.map(scopes.head + " " + _) else Vector.empty
      Option.when(!hasNestedCase && full.distinct == full && full.filter(_.endsWith(marker)) == Vector(d.excludedCase + marker))(
        full.filterNot(_.endsWith(marker))).filter(_.forall(name => SbtScenarioSelection(d.suite, name).validateC.isSuccess))
    }
  }

  def receiptsMatch(payload: V.Payload, target: GoalPhaseQualification.Target): Boolean = captured(target).exists { selected =>
    payload.receipts.forall { receipt =>
      val index = selected.caseChecks.indexWhere(_.identity == receipt.identity)
      if (index < 0) selected.remainingSuites.find(p => GoalPhaseReviewFollowup.check(p).identity == receipt.identity)
        .forall(p => receipt.processObservation.exists(_.safeProgramIdentity == p.identity) &&
          receipt.sbt.exists(f => f.selection.fold(f.outcome != WorkflowSbtValidation.Outcome.Succeeded)(_.testClasses == p.classes)))
      else receipt.executionWorkspace.contains(selected.original.workspace) &&
        receipt.processObservation.exists(_.safeProgramIdentity == selected.original.identity) && receipt.sbt.exists { facts =>
          facts.kind == WorkflowSbtValidation.Kind.TestOnly && (facts.outcome != WorkflowSbtValidation.Outcome.Succeeded ||
            facts.selection.exists(s => s.testClasses == Vector(selected.direction.suite) && s.testsRun == 1))
        }
    }
  }
}
