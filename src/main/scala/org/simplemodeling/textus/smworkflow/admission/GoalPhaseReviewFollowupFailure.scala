package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ProcedureActionCall
import org.goldenport.protocol.operation.OperationResponse
import org.w3c.dom.{Element, Node}
import scala.util.Try
import GoalPhaseNativeRun as F
import GoalPhaseNativeValidation as V
import GoalPhaseReviewFollowup as R
import GoalPhaseSourceHistoryAutomatic.Invocation
import GoalPhaseValidationRecovery.RecoveryTarget
import RepositorySyncNativeMergeValidation.Receipt
import WorkflowSbtValidation.{Facts, Kind, Outcome}

/** An owning caller's attribution of the terminal event and report lost at result admission. */
/**
  * @since   Dec.  5, 2026
  * @version Dec.  5, 2026
  */
private[smworkflow] object GoalPhaseReviewFollowupFailure {
  given io.circe.Codec.AsObject[Invocation] = io.circe.generic.semiauto.deriveCodec

  val parameter = "reviewFollowupFailureResource"

  final case class Source(uri: String, sha256: String) derives io.circe.Codec.AsObject {
    def valid: Boolean = exact(uri) && sha256 != null && sha256.matches("[0-9a-f]{64}")
  }

  final case class Input(target: RecoveryTarget, invocation: GoalPhaseSourceHistoryAutomatic.Invocation,
    terminalLog: Source, junitReport: Source) derives io.circe.Codec.AsObject

  final case class Evidence(input: Input, terminalLog: String, junitReport: String)
  final case class Observation(input: Input, participant: String, program: String, workspace: String,
    pid: Long, exitCode: Int, elapsedMillis: Long, suite: String, cases: Int, failures: Vector[String])
    derives io.circe.Codec.AsObject

  def inputForCallC(call: org.goldenport.cncf.action.ActionCall.Core, uri: String): Consequence[Evidence] = {
    final class Reader extends ProcedureActionCall {
      val core = call
      def loadC: Consequence[Evidence] = for {
        raw <- resourceC(uri)
        json <- parse(raw).left.map(_.message).fold(F.invalid, Consequence.success)
        input <- json.as[Input].left.map(_.message).fold(F.invalid, Consequence.success)
        _ <- if (inputValid(input) && input.asJson == json) Consequence.unit
          else F.invalid("Review follow-up failure requires the exact target, owning invocation and digest-bound sources")
        log <- resourceC(input.terminalLog.uri)
        report <- resourceC(input.junitReport.uri)
        _ <- if (contentMatches(input.terminalLog, log) && contentMatches(input.junitReport, report)) Consequence.unit
          else F.invalid("Review follow-up failure source digest differs from the supplied caller observation")
      } yield Evidence(input, log, report)
      def resourceC(uri: String): Consequence[String] =
        NativeWorkflowResourceInput.referenceC(uri).flatMap(read_resource_text(_, Some(UTF_8)))
      def execute(): Consequence[OperationResponse] = F.invalid("Review TestOnly evidence reader is not an operation")
    }
    new Reader().loadC
  }

  private def exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)

  private def contentMatches(source: Source, text: String): Boolean =
    text != null && text.length <= 512 * 1024 &&
      java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8))) == source.sha256

  private def inputValid(value: Input): Boolean =
    value != null && GoalPhaseValidationRecovery.validTarget(value.target) &&
      value.target.frontierRevision == value.target.intentRevision && value.target.dependency.isEmpty &&
      value.target.knownFailedPhase.isEmpty && value.target.terminatedTimeoutPhase.isEmpty &&
      GoalPhaseSourceHistoryAutomatic.validInvocation(value.invocation) &&
      value.invocation.sessionId == value.target.sessionId &&
      Option(value.terminalLog).exists(_.valid) && Option(value.junitReport).exists(_.valid) &&
      value.terminalLog.uri != value.junitReport.uri

  private def valid(value: Observation): Boolean =
    value != null && inputValid(value.input) && Vector(value.participant, value.program, value.workspace).forall(exact) &&
      value.pid > 0 && value.exitCode > 0 && value.elapsedMillis > 0 &&
      R.suitesValid(Vector(value.suite)) && value.cases > 0 && value.failures != null && value.failures.nonEmpty &&
      value.failures.size <= value.cases && value.failures.size <= 100 &&
      value.failures.distinct == value.failures && value.failures.forall(s => exact(s) && s.length <= 512)

  def observeC(evidence: Evidence, target: RecoveryTarget, component: String, participant: String,
    program: GoalPhaseReleaseFocusedTests.Program, root: String, workspace: String): Consequence[Observation] =
    if (!inputValid(evidence.input) || evidence.input.target != target ||
        evidence.input.invocation.componentInstance != component ||
        !contentMatches(evidence.input.terminalLog, evidence.terminalLog) ||
        !contentMatches(evidence.input.junitReport, evidence.junitReport))
      F.invalid("Review follow-up failure crosses the current intent or owning caller evidence")
    else program.classes match {
      case Vector(suite) =>
        val observed = for {
          terminal <- _terminal(evidence, program.identity, workspace)
          (pid, exit, elapsed) = terminal
          report <- _report(evidence.junitReport, suite, root)
          (count, failures) = report
          value = Observation(evidence.input, participant, program.identity, workspace, pid, exit, elapsed, suite, count, failures)
          if valid(value)
        } yield value
        observed.map(Consequence.success).getOrElse(F.invalid(
          "Review follow-up failure needs one matching terminal nonzero TestOnly event and a complete failed report of the fixed suite"))
      case _ => F.invalid("Review follow-up failure collection requires one exact fixed TestOnly suite")
    }

  private def _terminal(value: Evidence, program: String, workspace: String): Option[(Long, Int, Long)] = {
    val lines = value.terminalLog.linesIterator.toVector
    val invocation = Json.obj("event" -> "goal-source-history-invocation".asJson, "invocation" -> value.input.invocation.asJson)
    val invocations = lines.zipWithIndex.flatMap { (line, i) =>
      parse(line).toOption.filter(_.hcursor.get[String]("event").contains("goal-source-history-invocation")).map(_ -> i)
    }
    val firstEvent = lines.indexWhere(_.startsWith("[cncf-sbt-event] "))
    val events = lines.filter(_.startsWith("[cncf-sbt-event] "))
      .map(line => parse(line.stripPrefix("[cncf-sbt-event] ")).toOption.map(_.hcursor))
    if (invocations.map(_._1) != Vector(invocation) || invocations.head._2 >= firstEvent ||
        events.exists(_.isEmpty)) return None
    val rows = events.flatten
    val states = rows.flatMap(_.get[String]("state").toOption)
    if (states != Vector("launching", "started", "waiting", "terminal") || !rows.forall(c =>
        c.get[String]("operation").contains("test-only") && c.get[String]("workspaceId").contains(workspace) &&
          c.get[String]("programIdentity").contains(program))) return None
    val ended = rows.last
    for {
      pid <- ended.get[Long]("pid").toOption.filter(p => p > 0 && rows.tail.forall(_.get[Long]("pid").contains(p)))
      exit <- ended.get[Int]("exitCode").toOption.filter(n => n > 0 && ended.get[String]("termination").contains(s"Exited($n)"))
      elapsed <- ended.get[Long]("elapsedMillis").toOption.filter(_ > 0)
    } yield (pid, exit, elapsed)
  }

  private def _children(parent: Node): Vector[Element] =
    (0 until parent.getChildNodes.getLength).map(parent.getChildNodes.item).collect { case element: Element => element }.toVector

  private def _report(text: String, suite: String, root: String): Option[(Int, Vector[String])] = Try {
    val report = StandaloneFixValidationRecovery.readJUnit(text).getDocumentElement
    val entries = _children(report)
    val properties = entries.filter(_.getTagName == "properties").flatMap(_children)
    val roots = properties.filter(_.getAttribute("name") == "user.dir").map(_.getAttribute("value"))
    val testCases = entries.filter(_.getTagName == "testcase")
    val names = testCases.map(_.getAttribute("name"))
    val statuses = testCases.map(test => _children(test).map(_.getTagName))
    val failures = names.zip(statuses).collect { case (name, Vector("failure")) => name }
    require(report.getTagName == "testsuite" && report.getElementsByTagName("testsuite").getLength == 0 &&
      report.getAttribute("name") == suite && roots == Vector(root) &&
      report.getElementsByTagName("testcase").getLength == testCases.size)
    require(names.nonEmpty && names.distinct == names && names.forall(exact) &&
      testCases.forall(_.getAttribute("classname") == suite) &&
      statuses.forall(s => s.isEmpty || s == Vector("failure")))
    require(report.getAttribute("tests").toInt == names.size && failures.nonEmpty &&
      report.getAttribute("failures").toInt == failures.size &&
      report.getAttribute("errors") == "0" && report.getAttribute("skipped") == "0")
    (names.size, failures)
  }.toOption

  // This is a repair diagnostic projection of a caller observation. It has no native process capture.
  def receipt(value: Observation): Receipt = Receipt(value.input.target.checkIdentity, "exited", Some(value.exitCode), "",
    s"Retained TestOnly report: ${value.suite}, ${value.failures.size} failed of ${value.cases}.\n" +
      value.failures.map(name => s"- $name").mkString("\n"),
    Some(Facts(Kind.TestOnly, Outcome.Failed, None, None)))

  def matches(payload: V.Payload, program: GoalPhaseReleaseFocusedTests.Program,
    observed: Receipt, value: Observation): Boolean = valid(value) && {
    val target = value.input.target
    target.sourceRevision == payload.sourceRevision && target.candidate == payload.candidate && target.step == payload.step &&
      target.checkIdentity == R.check(program).identity && target.checkOrdinal == program.ordinal &&
      value.program == program.identity && program.classes == Vector(value.suite) &&
      value.workspace == "sm-workflow-repository-validation-" + program.ordinal && observed == receipt(value)
  }

  def retainedIn(payload: V.Payload): Boolean =
    Option(payload.reviewFollowupFailure).exists(_.forall(value =>
      payload.qualification.flatMap(q => R.captured(q.target)).exists(_.exists(program =>
        payload.receipts.lastOption.exists(receipt => matches(payload, program, receipt, value))))))
}
