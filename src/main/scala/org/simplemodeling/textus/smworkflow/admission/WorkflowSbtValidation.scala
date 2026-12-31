package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, HCursor, Json}
import io.circe.syntax.*
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.cncf.validation.ValidationExecutionModeV1
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.*

/** Actual typed SBT facts, without command or host-selection authority.
  * @since   Oct. 15, 2026
  *  version Oct. 25, 2026
  *  version Nov. 28, 2026
  * @version Dec. 15, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowSbtValidation {
  given Encoder[SbtScenarioParameters.Value] = Encoder.instance {
    case SbtScenarioParameters.Value.Text(value) => Json.fromString(value)
    case SbtScenarioParameters.Value.BooleanValue(value) => Json.fromBoolean(value)
    case SbtScenarioParameters.Value.Integer(value) => Json.fromLong(value)
  }
  given Decoder[SbtScenarioParameters.Value] = Decoder.instance(cursor =>
    cursor.value.asString.map(SbtScenarioParameters.Value.Text.apply)
      .orElse(cursor.value.asBoolean.map(SbtScenarioParameters.Value.BooleanValue.apply))
      .orElse(cursor.value.asNumber.flatMap(_.toBigDecimal).filter(value => value.isWhole && value.isValidLong)
        .map(value => SbtScenarioParameters.Value.Integer(value.toLong)))
      .toRight(DecodingFailure("Expected exact typed scenario primitive", cursor.history)))
  given Encoder[SbtScenarioSelection] = deriveEncoder
  given Decoder[SbtScenarioSelection] = deriveDecoder
  given Encoder[SbtValidationMode.Case] = deriveEncoder
  given Decoder[SbtValidationMode.Case] = deriveDecoder
  given Encoder[ValidationExecutionModeV1.Observation] = deriveEncoder
  given Decoder[ValidationExecutionModeV1.Observation] = deriveDecoder
  given Encoder[SbtValidationMode.CaseResult] = deriveEncoder
  given Decoder[SbtValidationMode.CaseResult] = deriveDecoder
  given Encoder[SbtLintInput] = deriveEncoder
  given Decoder[SbtLintInput] = deriveDecoder
  private val lintParser = new io.circe.jawn.JawnParser(maxValueSize = None, allowDuplicateKeys = false)
  private def lintValid(input: SbtLintInput): Boolean = input != null &&
    input.identity != null && input.identity.matches("[A-Za-z0-9_.-]{1,128}") &&
    input.revision != null && input.revision.matches("[A-Za-z0-9_.-]{1,128}") &&
    input.configJson != null && java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(input.configJson) &&
    input.configJson.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 65536 &&
    lintParser.parse(input.configJson).toOption.exists(_.isObject)

  enum Kind(val wire: String) {
    case Compile extends Kind("compile")
    case TestCompile extends Kind("test-compile")
    case Test extends Kind("test")
    case TestOnly extends Kind("test-only")
    case FixCheck extends Kind("fix-check")
  }
  object Kind {
    given Encoder[Kind] = Encoder.encodeString.contramap(_.wire)
    given Decoder[Kind] = Decoder.decodeString.emap(value =>
      Kind.values.find(_.wire == value).toRight("Unknown SBT validation kind"))
  }
  private[admission] def capturesCompilerEvidence(operation: SbtOperation): Boolean = operation match {
    case SbtOperation.Compile | SbtOperation.TestCompile | SbtOperation.Test | SbtOperation.TestOnly => true
    case _ => false
  }

  private[admission] def capturesCompilerEvidence(kind: Kind): Boolean =
    kind != null && capturesCompilerEvidence(WorkflowManagedProcessExecution.validationOperation(kind))

  enum Outcome(val wire: String) {
    case Succeeded extends Outcome("succeeded")
    case AdmissionEmpty extends Outcome("admission-empty")
    case NotExecuted extends Outcome("not-executed")
    case Failed extends Outcome("failed")
    case Incomplete extends Outcome("incomplete")
    case Unverified extends Outcome("unverified-tests")
  }
  object Outcome {
    given Encoder[Outcome] = Encoder.encodeString.contramap(_.wire)
    given Decoder[Outcome] = Decoder.decodeString.emap(value =>
      Outcome.values.find(_.wire == value).toRight("Unknown SBT validation outcome"))
  }
  /** Literal suites selected by the workflow plan before CNCF admits an execution. */
  final case class TestOnlySuites(classes: Vector[String]) {
    def valid: Boolean = TestOnlySuites.validClasses(classes)
    def verifies(selection: Selection): Boolean =
      selection.valid && selection.testClasses == classes
    def matches(facts: Facts): Boolean = facts.kind == Kind.TestOnly &&
      facts.selection.forall(verifies) &&
      (facts.outcome != Outcome.Succeeded || facts.selection.nonEmpty)
  }
  object TestOnlySuites {
    val checkPrefix = "test-only."

    def fromCheckIdentity(identity: String): Option[TestOnlySuites] =
      Option(identity).filter(_.startsWith(checkPrefix)).map(id => TestOnlySuites(Vector(id.stripPrefix(checkPrefix))))
        .filter(_.valid)

    private[admission] def validClasses(testClasses: Vector[String]): Boolean =
      testClasses != null && testClasses.nonEmpty && testClasses.size <= 16 &&
      testClasses.forall(x => x != null && x.length <= 256 &&
        x.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")) &&
      testClasses.distinct.size == testClasses.size &&
      testClasses.map(_.split('.').last).distinct.size == testClasses.size

    given Encoder[TestOnlySuites] = Encoder.encodeVector[String].contramap(_.classes)
    given Decoder[TestOnlySuites] = Decoder.decodeVector[String].emap { classes =>
      val suites = TestOnlySuites(classes)
      Either.cond(suites.valid, suites, "TestOnly requires distinct fully qualified suite names")
    }
  }

  final case class Selection(testClasses: Vector[String], completedSuites: Int, testsRun: Long) {
    def valid: Boolean = TestOnlySuites.validClasses(testClasses) &&
      completedSuites == testClasses.size && testsRun > 0
  }
  object Selection {
    given Encoder[Selection] = Encoder.instance(value => Json.obj(
      "testClasses" -> value.testClasses.asJson, "completedSuites" -> value.completedSuites.asJson,
      "testsRun" -> value.testsRun.asJson))
    given Decoder[Selection] = Decoder.instance(cursor => for {
      classes <- cursor.get[Vector[String]]("testClasses")
      suites <- cursor.downField("completedSuites").focus.flatMap(_.asNumber).flatMap(_.toInt)
        .toRight(DecodingFailure("Selected suite count must be a JSON integer", cursor.downField("completedSuites").history))
      tests <- cursor.downField("testsRun").focus.flatMap(_.asNumber).flatMap(_.toLong)
        .toRight(DecodingFailure("Selected test count must be a JSON integer", cursor.downField("testsRun").history))
      value = Selection(classes, suites, tests)
      _ <- Either.cond(value.valid, (), DecodingFailure("Invalid selected SBT tests", cursor.history))
    } yield value)
  }
  final case class Mode(requested: String, actual: Option[String], provider: Option[String], reason: Option[String]) {
    def verified: Boolean = actual.contains(requested) && provider.exists(Set("fixture", "live")) && reason.isEmpty
    def valid: Boolean = requested != null && org.goldenport.cncf.config.OperationMode.from(requested).exists(_.name == requested) &&
      actual != null && provider != null && reason != null &&
      (verified || (actual.isEmpty && provider.isEmpty && reason.exists(_.nonEmpty)))
  }
  object Mode {
    given Encoder[Mode] = Encoder.instance(value => Json.obj("requested" -> value.requested.asJson,
      "actual" -> value.actual.asJson, "provider" -> value.provider.asJson, "reason" -> value.reason.asJson))
    given Decoder[Mode] = Decoder.instance(cursor => for {
      requested <- cursor.get[String]("requested")
      actual <- cursor.get[Option[String]]("actual")
      provider <- cursor.get[Option[String]]("provider")
      reason <- cursor.get[Option[String]]("reason")
      value = Mode(requested, actual, provider, reason)
      _ <- Either.cond(value.valid, (), DecodingFailure("Invalid child validation mode facts", cursor.history))
    } yield value)
  }
  /** CNCF distinguishes confirmed selection failure from unavailable observation. */
  def formalTestFailure(reason: Option[String]): Boolean = _selection_failure(reason).exists(_formal_test_failure)

  private def _selection_failure(reason: Option[String]): Option[SbtTestSelectionFailure] =
    reason.flatMap(value => SbtTestSelectionFailure.values.find(_.toString == value))

  private def _formal_test_failure(reason: SbtTestSelectionFailure): Boolean = {
    import SbtTestSelectionFailure.*
    reason match {
      case FailedTests | ZeroTests | SuiteMismatch | ScenarioMismatch | InventoryMismatch => true
      case _ => false
    }
  }

  /** A retained reason can select report repair only after the original execution is verified. */
  private[admission] def testReportFailure(facts: Facts): Option[SbtTestSelectionFailure] =
    if (facts.valid && facts.outcome == Outcome.Unverified && facts.batch.isEmpty)
      _selection_failure(facts.reason).filter { reason =>
        facts.kind match {
          case Kind.Test if facts.effectiveTestScope == SbtTestScope.Full =>
            reason == SbtTestSelectionFailure.FailedTests && facts.mode.isEmpty
          case Kind.TestOnly | Kind.Test => _formal_test_failure(reason) || reason == SbtTestSelectionFailure.InvalidReport
          case _ => false
        }
      }
    else None

  private[admission] def terminalTestProcessFailure(facts: Facts, exitCode: Option[Int]): Boolean =
    facts.valid && (facts.kind == Kind.Test || facts.kind == Kind.TestOnly) &&
      facts.outcome == Outcome.Failed && exitCode.exists(_ != 0)

  private[admission] def confirmedFullReportFailure(evidence: SbtCompletionEvidence): Boolean =
    evidence.outcome == SbtExecutionOutcome.Succeeded &&
      evidence.fullReport.contains(Left(SbtTestSelectionFailure.FailedTests))

  /** Check the producer's sealed negative interpretation. Aggregate observations do not name defective tests. */
  private[admission] def verifiedTestReportFailure(facts: Facts, evidence: SbtCompletionEvidence,
    selectedSuites: Option[TestOnlySuites] = None): Boolean =
    _verified_test_report_failure(facts, evidence, selectedSuites, legacyzero = false)

  private[admission] def verifiedLegacyZeroTestReport(evidence: SbtCompletionEvidence): Boolean =
    _verified_test_report_failure(Facts(Kind.TestOnly, Outcome.Unverified, None,
      Some(SbtTestSelectionFailure.ZeroTests.toString)), evidence, None, legacyzero = true)

  private def _verified_test_report_failure(facts: Facts, evidence: SbtCompletionEvidence,
    selectedsuites: Option[TestOnlySuites], legacyzero: Boolean): Boolean =
    testReportFailure(facts).exists { reason =>
      if (facts.kind == Kind.Test && facts.effectiveTestScope == SbtTestScope.Full)
        confirmedFullReportFailure(evidence) && selectedsuites.isEmpty && evidence.testSelection.isEmpty &&
          evidence.testObservation.isEmpty && evidence.admissionReport.isEmpty && evidence.validationMode.isEmpty &&
          evidence.discovery.isEmpty && evidence.batch.isEmpty
      else {
        val rejected = evidence.outcome == SbtExecutionOutcome.TestValidationFailed(reason) ||
          evidence.outcome == SbtExecutionOutcome.UnverifiedTests(reason)
        rejected && evidence.fullReport.isEmpty && evidence.batch.isEmpty && (if (facts.kind == Kind.TestOnly) {
          evidence.admissionReport.isEmpty && evidence.testSelection.contains(SbtTestSelectionResult.Rejected(reason)) &&
            (reason match {
              case SbtTestSelectionFailure.FailedTests => evidence.testObservation.exists { observed =>
                _failed_test_observation(observed) || _unquantified_multi_suite_failure(observed, selectedsuites)
              }
              case SbtTestSelectionFailure.ZeroTests => evidence.testObservation.exists(_zero_test_observation(_, legacyzero))
              case _ => evidence.testObservation.forall(_.captureComplete)
            })
        } else evidence.testSelection.isEmpty && evidence.admissionReport.exists { report =>
          report.disposition.contains(reason) &&
            report.selected.map((suite, test) => AdmissionCase(suite, test)) == facts.admissionCases.getOrElse(Vector.empty)
        })
      }
    }

  private def _zero_test_observation(observed: SbtTestObservation, legacy: Boolean): Boolean =
    observed.captureComplete && observed.suiteNames.isEmpty && observed.testsRun.contains(0L) &&
      observed.completedSuites.contains(0L) && observed.abortedSuites.contains(0L) && observed.failed.contains(0L) &&
      (if (legacy) observed.succeeded.forall(_ == 0L) && observed.canceled.forall(_ == 0L)
       else observed.succeeded.contains(0L) && observed.canceled.contains(0L))

  private def _failed_test_observation(observed: SbtTestObservation): Boolean = {
    val demonstrated = for {
      total <- observed.testsRun
      succeeded <- observed.succeeded
      failed <- observed.failed
      canceled <- observed.canceled
      aborted <- observed.abortedSuites
    } yield total >= 0L && succeeded >= 0L && succeeded <= total && failed == total - succeeded &&
      canceled >= 0L && aborted >= 0L && (failed > 0L || canceled > 0L || aborted > 0L)
    observed.captureComplete && demonstrated.contains(true) &&
      Vector(observed.completedSuites, observed.ignored, observed.pending).forall(_.forall(_ >= 0L))
  }

  /** Several explicit suite invocations can have a sealed verdict without one aggregate summary. */
  private def _unquantified_multi_suite_failure(observed: SbtTestObservation, selectedsuites: Option[TestOnlySuites]): Boolean =
    observed.captureComplete && selectedsuites.exists(suites => suites.valid && suites.classes.size > 1 &&
      _consistent_multi_suite_names(observed, suites)) &&
      Vector(observed.testsRun, observed.completedSuites, observed.abortedSuites, observed.succeeded, observed.failed,
        observed.canceled, observed.ignored, observed.pending).forall(_.isEmpty)

  private def _consistent_multi_suite_names(observed: SbtTestObservation, suites: TestOnlySuites): Boolean =
    observed.nameConfirmation match {
      case SbtSuiteNameConfirmation.Complete =>
        observed.suiteNames.size == suites.classes.size && suites.classes.forall { name =>
          val shortname = name.substring(name.lastIndexOf('.') + 1)
          observed.suiteNames.exists(actual => actual == name || actual == shortname)
        }
      case SbtSuiteNameConfirmation.Partial | SbtSuiteNameConfirmation.Unknown => true
      case SbtSuiteNameConfirmation.Contradictory => false
    }

  final case class AdmissionCase(suite: String, test: String)
  object AdmissionCase {
    given Encoder[AdmissionCase] = deriveEncoder
    given Decoder[AdmissionCase] = deriveDecoder
  }
  /** Same-pass Admission case inventory; partial counts are observed subtotals. */
  final case class AdmissionInventory(candidates: Int, selected: Int, coverage: String) {
    def valid: Boolean = candidates >= 0 && selected >= 0 && selected <= candidates &&
      Set("complete", "partial")(coverage)
  }
  object AdmissionInventory {
    given Encoder[AdmissionInventory] = deriveEncoder
    given Decoder[AdmissionInventory] = deriveDecoder
  }
  final case class Facts(kind: Kind, outcome: Outcome, selection: Option[Selection], reason: Option[String],
    estimate: Option[SbtValidationEstimate] = None,
    mode: Option[Mode] = None, batch: Option[Vector[SbtValidationMode.CaseResult]] = None,
    private val estimateFieldPresent: Boolean = false,
    lintInput: Option[SbtLintInput] = None, testScope: Option[String] = None,
    admissionCases: Option[Vector[AdmissionCase]] = None, admissionInventory: Option[AdmissionInventory] = None) {
    def effectiveTestScope: SbtTestScope = if (testScope.contains("admission")) SbtTestScope.Admission else SbtTestScope.Full
    override def equals(other: Any): Boolean = other match {
      case that: Facts => kind == that.kind && outcome == that.outcome && selection == that.selection &&
        reason == that.reason && estimate == that.estimate && mode == that.mode && batch == that.batch && lintInput == that.lintInput &&
        testScope == that.testScope && admissionCases == that.admissionCases && admissionInventory == that.admissionInventory
      case _ => false
    }
    override def hashCode: Int = (kind, outcome, selection, reason, estimate, mode, batch, lintInput, testScope, admissionCases, admissionInventory).hashCode
    def valid: Boolean = kind != null && outcome != null && selection != null && reason != null &&
      testScope != null && testScope.forall(s => kind == Kind.Test && s == "admission") &&
      admissionCases != null && admissionInventory != null && admissionInventory.forall(i => i != null && i.valid && effectiveTestScope == SbtTestScope.Admission &&
        i.selected == admissionCases.fold(0)(_.size)) &&
      admissionCases.forall(rows => effectiveTestScope == SbtTestScope.Admission && rows.nonEmpty &&
        rows.distinct == rows && rows.forall(row => row != null && row.suite != null && row.suite.nonEmpty && row.test != null && row.test.nonEmpty)) &&
      lintInput != null && lintInput.forall(input => kind == Kind.FixCheck && lintValid(input)) &&
      estimate != null && estimate.forall(e => e != null && kind == Kind.TestOnly && e.timeoutMillisC.isSuccess) &&
      batch != null && batch.forall(values => kind == Kind.TestOnly && values.nonEmpty && values.size <= 64 &&
        values.forall(value => value != null && value.selected != null && value.selected.validateC.isSuccess &&
          Set("passed", "failed", "unverified", "not-executed")(value.status) && value.observation != null &&
          (value.status != "passed" || value.observation.exists(observed => observed.suite == value.selected.selector.suiteClassName &&
            observed.test == value.selected.selector.testName && observed.mode == value.selected.mode &&
            Set("fixture", "live")(observed.provider) && value.selected.requiredProvider.forall(_ == observed.provider)))) &&
        (outcome != Outcome.Succeeded || values.forall(_.status == "passed"))) && mode != null && mode.forall(value => value != null && value.valid &&
        (outcome != Outcome.Succeeded || value.verified)) && (outcome match {
        case Outcome.AdmissionEmpty =>
          effectiveTestScope == SbtTestScope.Admission && selection.isEmpty && admissionCases.isEmpty &&
            reason.isEmpty && mode.isEmpty && batch.isEmpty
        case Outcome.Succeeded if effectiveTestScope == SbtTestScope.Admission =>
          selection.isEmpty && admissionCases.nonEmpty && reason.isEmpty
        case Outcome.Succeeded if kind == Kind.TestOnly =>
          ((selection.exists(x => x != null && x.valid) && batch.isEmpty) || (selection.isEmpty && batch.nonEmpty)) && reason.isEmpty
        case Outcome.Failed => selection.isEmpty &&
          (reason.isEmpty || (kind == Kind.TestOnly && formalTestFailure(reason)))
        case Outcome.Unverified => selection.isEmpty &&
          (((kind == Kind.TestOnly || kind == Kind.Test) && _selection_failure(reason).nonEmpty) ||
            (kind == Kind.TestCompile && reason.contains("DiscoveryUnavailable") && mode.isEmpty && batch.isEmpty))
        case _ => selection.isEmpty && reason.isEmpty
      })
    def validateC: Consequence[Unit] = if (valid) Consequence.unit
      else Consequence.stateConflict("Invalid typed SBT validation facts")
  }
  object Facts {
    given Encoder[Facts] = Encoder.instance { value =>
      val legacy = Json.obj("kind" -> value.kind.asJson, "outcome" -> value.outcome.asJson,
        "selection" -> value.selection.asJson, "reason" -> value.reason.asJson)
      val estimated = if (value.estimate.nonEmpty || value.estimateFieldPresent)
        legacy.mapObject(_.add("estimate", value.estimate.asJson)) else legacy
      val mode = value.mode.fold(estimated)(mode => estimated.mapObject(_.add("mode", mode.asJson)))
      val batch = value.batch.fold(mode)(batch => mode.mapObject(_.add("batch", batch.asJson)))
      val lint = value.lintInput.fold(batch)(input => batch.mapObject(_.add("lintInput", input.asJson)))
      val scope = value.testScope.fold(lint)(s => lint.mapObject(_.add("testScope", s.asJson)))
      val cases = value.admissionCases.fold(scope)(rows => scope.mapObject(_.add("admissionCases", rows.asJson)))
      value.admissionInventory.fold(cases)(inventory => cases.mapObject(_.add("admissionInventory", inventory.asJson)))
    }
    given Decoder[Facts] = Decoder.instance(cursor => for {
      kind <- cursor.get[Kind]("kind")
      outcome <- cursor.get[Outcome]("outcome")
      selection <- cursor.get[Option[Selection]]("selection")
      reason <- cursor.get[Option[String]]("reason")
      estimate <- cursor.get[Option[SbtValidationEstimate]]("estimate")
      mode <- GoalPhaseNativeMetadata.optional[Mode](cursor, "mode")
      batch <- GoalPhaseNativeMetadata.optional[Vector[SbtValidationMode.CaseResult]](cursor, "batch")
      lint <- GoalPhaseNativeMetadata.optional[SbtLintInput](cursor, "lintInput")
      scope <- GoalPhaseNativeMetadata.optional[String](cursor, "testScope")
      cases <- GoalPhaseNativeMetadata.optional[Vector[AdmissionCase]](cursor, "admissionCases")
      inventory <- GoalPhaseNativeMetadata.optional[AdmissionInventory](cursor, "admissionInventory")
      value = Facts(kind, outcome, selection, reason, estimate, mode, batch,
        cursor.keys.exists(_.exists(_ == "estimate")), lint, scope, cases, inventory)
      _ <- Either.cond(value.valid, (), DecodingFailure("Invalid typed SBT validation facts", cursor.history))
    } yield value)
  }

  /** Project retained SBT facts without changing their historical encoding or meaning. */
  def commonPurpose(kind: Kind): WorkflowValidation.Purpose = kind match {
    case Kind.Compile | Kind.TestCompile => WorkflowValidation.Purpose.Compile
    case Kind.Test | Kind.TestOnly => WorkflowValidation.Purpose.Test
    case Kind.FixCheck => WorkflowValidation.Purpose.FixCheck
  }

  /** Targets are the requested selectors, not inferred from a successful report. */
  def commonSelection(kind: Kind, scope: SbtTestScope, targets: Vector[String]): WorkflowValidation.Selection =
    if (kind == Kind.TestOnly || (kind == Kind.Test && scope == SbtTestScope.Admission))
      WorkflowValidation.Selection(WorkflowValidation.SelectionKind.Selected, targets)
    else if (kind == Kind.Test) WorkflowValidation.Selection(WorkflowValidation.SelectionKind.All, targets)
    else WorkflowValidation.Selection(WorkflowValidation.SelectionKind.NotApplicable, targets)

  def commonSelectionForTarget(kind: Kind, target: SbtTarget): WorkflowValidation.Selection = {
    val selection = commonSelection(kind, target.testScope, Vector.empty)
    val input = if (selection.kind == WorkflowValidation.SelectionKind.Selected)
      target.scopedInput.map(value => WorkflowValidation.SelectionInput(value.ownerWorkspace.value, value.input.value))
    else None
    selection.copy(input = input)
  }

  def commonProcess(termination: ProcessExecutionTermination): WorkflowValidation.Process = {
    import WorkflowValidation.{Process, ProcessState}
    termination match {
      case ProcessExecutionTermination.Exited(code) => Process(ProcessState.Exited, Some(code))
      case ProcessExecutionTermination.NotStarted => Process(ProcessState.NotStarted, None)
      case ProcessExecutionTermination.LaunchFailed => Process(ProcessState.LaunchFailed, None)
      case ProcessExecutionTermination.TimedOut => Process(ProcessState.TimedOut, None)
      case ProcessExecutionTermination.Cancelled => Process(ProcessState.Cancelled, None)
      case ProcessExecutionTermination.TerminationUnconfirmed => Process(ProcessState.Unconfirmed, None)
      case ProcessExecutionTermination.OutputLimitExceeded(_) => Process(ProcessState.OutputLimitExceeded, None)
      case ProcessExecutionTermination.ArtifactLimitExceeded => Process(ProcessState.ArtifactLimitExceeded, None)
    }
  }

  def commonVerdict(outcome: Outcome): WorkflowValidation.Verdict = outcome match {
    case Outcome.Succeeded => WorkflowValidation.Verdict.Passed
    case Outcome.Failed => WorkflowValidation.Verdict.Failed
    case Outcome.NotExecuted => WorkflowValidation.Verdict.NotExecuted
    case Outcome.Incomplete => WorkflowValidation.Verdict.Incomplete
    case Outcome.Unverified => WorkflowValidation.Verdict.Unverified
    case Outcome.AdmissionEmpty => WorkflowValidation.Verdict.Empty
  }

  /** Native facts remain authoritative, including mode, inventory and legacy scope. */
  def commonEvidence(facts: Facts): WorkflowValidation.Evidence = {
    val coverage = facts.selection.map(s => WorkflowValidation.Coverage(
      None, Some(s.testsRun), None, Some(true)))
    WorkflowValidation.Evidence(Vector.empty, Vector.empty, Vector.empty, coverage, "sbt", facts.asJson)
  }

  /** Project only an actual observation against its caller-owned request.
    * Requested targets come from that request, never from the observed report.
    * Capture and native facts remain authoritative for selection admission.
    */
  def commonAttemptC(request: WorkflowValidation.Request, kind: Kind,
    result: SbtExecutionResult): Consequence[WorkflowValidation.Attempt] = for {
    _ <- if (request != null && kind != null && request.selection != null && request.selection.targets != null &&
        request.check != null && request.check.nonEmpty && request.binding != null && request.binding.nonEmpty &&
        request.successPolicy != null && request.successPolicy.nonEmpty && result != null && result.target != null &&
        result.processResult != null && result.target.scopedInput != null &&
        request.binding == result.processResult.safeProgramIdentity &&
        Option(result.target.workspaceId.value).contains(request.workspace) &&
        request.purpose == commonPurpose(kind) &&
        request.selection.kind == commonSelection(kind, result.target.testScope, request.selection.targets).kind &&
        request.selection.input == commonSelectionForTarget(kind, result.target).input) Consequence.unit
      else Consequence.stateConflict("SBT observation does not match its common request")
    facts <- factsC(kind, result)
    _ <- if (WorkflowSbtCapture.valid(result.processResult, facts)) Consequence.unit
      else Consequence.stateConflict("SBT observation has invalid capture or contradictory facts")
  } yield WorkflowValidation.Attempt(request, commonProcess(result.processResult.termination),
    commonVerdict(facts.outcome), commonEvidence(facts))

  /** Translate only authoritative same-process compiler observations; retain
    * the original sidecar separately so absent and non-authoritative evidence
    * remain distinguishable in the owning receipt. */
  def compilerEvidenceC(candidate: WorkflowDevelopmentController.Candidate,
    result: SbtExecutionResult): Consequence[Option[WorkflowValidation.CompilerEvidenceInput]] = {
    if (result == null || result.processResult == null || result.compilerEvidenceJson == null)
      Consequence.stateConflict("SBT compiler evidence has no actual process")
    else result.compilerEvidenceJson match {
      case None => WorkflowValidation.compilerEvidenceC(candidate, None)
      case Some(raw) => SbtCompilerEvidence.decodeRetainedC(raw, result.processResult).flatMap { evidence =>
        if (evidence.disposition != SbtCompilerEvidenceDisposition.Authoritative ||
          evidence.configurations.size != 1 || evidence.diagnostics.isEmpty)
          WorkflowValidation.compilerEvidenceC(candidate, None)
        else {
          val provider = new WorkflowValidation.CompilerEvidenceProvider {
            def evidenceC(current: WorkflowDevelopmentController.Candidate) = Consequence.success(Some(
              WorkflowValidation.CompilerEvidenceInput(candidate, evidence.configurations.head.identity,
                evidence.diagnostics.map(_.message), evidence.diagnostics.map(_.source.path).distinct)))
          }
          WorkflowValidation.compilerEvidenceC(candidate, Some(provider))
        }
      }
    }
  }

  /** Independently retained fields observed on the actual SBT target. */
  final case class ObservedTarget(workspace: String, selectionInput: Option[WorkflowValidation.SelectionInput],
    validationMode: Option[String])
  given io.circe.Encoder[ObservedTarget] = io.circe.generic.semiauto.deriveEncoder
  given io.circe.Decoder[ObservedTarget] = io.circe.generic.semiauto.deriveDecoder

  def observedTarget(kind: Kind, target: SbtTarget): ObservedTarget =
    ObservedTarget(target.workspaceId.value, commonSelectionForTarget(kind, target).input, target.validationMode)

  def nativeRequest(identity: String, facts: Facts, process: ProcessExecutionResult,
    target: ObservedTarget): WorkflowValidation.Request =
    WorkflowValidation.Request(identity, commonPurpose(facts.kind),
      commonSelection(facts.kind, facts.effectiveTestScope, Vector.empty).copy(input = target.selectionInput),
      process.safeProgramIdentity, target.workspace, None, target.validationMode, None, "native-sbt")

  def commonObservationMatches(attempt: WorkflowValidation.Attempt, identity: String,
    facts: Facts, process: ProcessExecutionResult, workspace: Option[String], target: Option[ObservedTarget]): Boolean =
    workspace != null && target != null && target.exists { observed =>
      observed != null && observed.workspace != null &&
        org.goldenport.cncf.workspace.WorkspaceId.parseC(observed.workspace).isSuccess &&
        observed.selectionInput != null && observed.validationMode != null && workspace.contains(observed.workspace) &&
        facts != null && process != null && attempt != null &&
        attempt.request == nativeRequest(identity, facts, process, observed) &&
        attempt.process == commonProcess(process.termination) && attempt.verdict == commonVerdict(facts.outcome) &&
        attempt.evidence == commonEvidence(facts)
    }

  /** Only an absent Check kind has historical Test meaning. */
  def checkKind(cursor: HCursor): Decoder.Result[Kind] =
    if (cursor.keys.exists(_.exists(_ == "kind"))) cursor.get[Kind]("kind") else Right(Kind.Test)

  /** Reassess the retained native Admission report using the same CNCF reader
    * as initial selection. Historical omitted scope continues to mean Full. */
  def scopeReceiptValid(facts: Option[Facts], process: Option[ProcessExecutionResult], expected: SbtTestScope,
    allowHistoricalInvalidAdmission: Boolean = false): Boolean =
    if (expected == SbtTestScope.Full) facts.forall(_.effectiveTestScope == SbtTestScope.Full)
    else expected == SbtTestScope.Admission && facts.exists { value => value.effectiveTestScope == SbtTestScope.Admission && process.exists { observed =>
      val report = SbtAdmissionTestReport.assess(observed)
      val rows = report.selected.map((suite, test) => AdmissionCase(suite, test))
      val matching = rows == value.admissionCases.getOrElse(Vector.empty) && (value.outcome match {
        case Outcome.Succeeded => report.disposition.isEmpty
        case Outcome.AdmissionEmpty => verifiedEmptyAdmission(observed, report)
        case Outcome.Unverified => report.disposition.exists(reason => value.reason.contains(reason.toString))
        case _ => true
      })
      matching || (allowHistoricalInvalidAdmission && _reassessed_admission(value, observed, report).nonEmpty)
    } }

  /** Reassess a complete capture and retain its verified cases in the new verdict. */
  private[admission] def reassessAdmission(facts: Facts, process: ProcessExecutionResult): Option[Facts] =
    if (process == null || !WorkflowSbtCapture.valid(process, facts)) None
    else _reassessed_admission(facts, process, SbtAdmissionTestReport.assess(process))

  private def _reassessed_admission(facts: Facts, process: ProcessExecutionResult,
    report: SbtAdmissionTestReport): Option[Facts] = {
    val rows = report.selected.map((suite, test) => AdmissionCase(suite, test))
    Option.when(facts.valid && facts.effectiveTestScope == SbtTestScope.Admission &&
      facts.outcome == Outcome.Unverified && facts.reason.contains(SbtTestSelectionFailure.InvalidReport.toString) &&
      process.termination == ProcessExecutionTermination.Exited(0) &&
      !process.stdout.truncated && !process.stderr.truncated && WorkflowSbtCapture.valid(process, facts) &&
      report.disposition.isEmpty && rows.nonEmpty && facts.admissionCases.forall(_ == rows) &&
      facts.admissionInventory.forall(admissionInventory(process, report).contains))(
      facts.copy(outcome = Outcome.Succeeded, reason = None, admissionCases = Some(rows))).filter(_.valid)
  }

  private val _inventory_marker = "SM-WORKFLOW-ADMISSION-INVENTORY-V1 "
  private val _inventory_pattern = "SM-WORKFLOW-ADMISSION-INVENTORY-V1 (complete|partial) (0|[1-9][0-9]{0,8}) (0|[1-9][0-9]{0,8})".r

  /** Only a complete retained process capture can bind this supplementary marker
    * to the CNCF selection from the same process. It never changes CNCF status. */
  private[admission] def admissionInventory(process: ProcessExecutionResult,
    report: SbtAdmissionTestReport): Option[AdmissionInventory] = {
    val stdout = WorkflowSbtCapture.text(process.stdout)
    val stderr = WorkflowSbtCapture.text(process.stderr)
    if (process.admissionEvents.nonEmpty ||
      Set[ProcessExecutionTermination](ProcessExecutionTermination.NotStarted, ProcessExecutionTermination.LaunchFailed,
        ProcessExecutionTermination.TerminationUnconfirmed)(process.termination) ||
        process.stdout.truncated || process.stderr.truncated || stdout.textStatus != "complete" || stderr.textStatus != "complete" || stderr.value.contains(_inventory_marker)) None
    else {
      val lines = stdout.value.linesIterator.map(_.stripPrefix("[info] ")).filter(_.startsWith(_inventory_marker)).toVector
      lines match {
        case Vector(_inventory_pattern(coverage, candidates, selected)) =>
          val inventory = AdmissionInventory(candidates.toInt, selected.toInt, coverage)
          Option.when(inventory.valid && inventory.selected == report.selected.size &&
            (inventory.selected > 0 || verifiedEmptyAdmission(process, report)))(inventory)
        case _ => None
      }
    }
  }

  private def verifiedEmptyAdmission(process: ProcessExecutionResult, report: SbtAdmissionTestReport): Boolean =
    process.termination == ProcessExecutionTermination.Exited(0) && report.selected.isEmpty &&
      report.disposition.contains(SbtTestSelectionFailure.ZeroTests) && {
        val marker = "CNCF-ADMISSION-V1 "
        val emitted = WorkflowSbtCapture.text(process.stdout).value.linesIterator
          .filter(_.stripPrefix("[info] ").stripPrefix("[error] ").startsWith(marker))
          .map(_.stripPrefix("[info] ")).toVector
        emitted == Vector(marker + "empty") && !WorkflowSbtCapture.text(process.stderr).value.contains(marker)
      }

  def factsC(kind: Kind, result: SbtExecutionResult): Consequence[Facts] = for {
    _ <- if (kind != null && result != null && result.target != null && result.target.validationMode != null &&
        result.validationMode != null && result.processResult != null && result.lintInput != null &&
        result.target.lintInput != null && result.lintInput == result.target.lintInput && result.target.testScope != null &&
        (result.target.testScope == SbtTestScope.Full || kind == Kind.Test) &&
        result.lintInput.forall(input => kind == Kind.FixCheck && lintValid(input)) &&
        result.processResult.termination != null && result.testSelection != null &&
        ((kind == Kind.Compile && result.operation == SbtOperation.Compile) ||
          (kind == Kind.TestCompile && result.operation == SbtOperation.TestCompile) ||
          (kind == Kind.Test && result.operation == SbtOperation.Test) ||
          (kind == Kind.TestOnly && result.operation == SbtOperation.TestOnly) ||
          (kind == Kind.FixCheck && result.operation == SbtOperation.FixCheck)) &&
        result.testSelection.forall {
          case SbtTestSelectionResult.Verified(classes, suites, tests) =>
            kind == Kind.TestOnly && Selection(classes, suites, tests).valid
          case SbtTestSelectionResult.Rejected(reason) => kind == Kind.TestOnly && reason != null
          case _ => false
        }) Consequence.unit else Consequence.stateConflict("SBT result differs from selected typed operation or facts")
    report = result.admissionTestReport
    facts = result.outcome match {
      case SbtExecutionOutcome.UnverifiedTests(SbtTestSelectionFailure.ZeroTests)
          if report.exists(verifiedEmptyAdmission(result.processResult, _)) =>
        Facts(kind, Outcome.AdmissionEmpty, None, None)
      case SbtExecutionOutcome.Succeeded => Facts(kind, Outcome.Succeeded, result.testSelection.collect {
        case SbtTestSelectionResult.Verified(classes, suites, tests) => Selection(classes, suites, tests)
      }, None)
      case SbtExecutionOutcome.Failed(_) => Facts(kind, Outcome.Failed, None, None)
      // Keep the existing consumer receipt contract for zero-exit negative test
      // verification. CNCF's finer outcome does not make a raw nonzero exit.
      case SbtExecutionOutcome.TestValidationFailed(reason) => Facts(kind, Outcome.Unverified, None, Some(reason.toString))
      case SbtExecutionOutcome.NotExecuted => Facts(kind, Outcome.NotExecuted, None, None)
      case SbtExecutionOutcome.Incomplete(_) => Facts(kind, Outcome.Incomplete, None, None)
      case SbtExecutionOutcome.UnverifiedTests(reason) => Facts(kind, Outcome.Unverified, None, Some(reason.toString))
    }
    mode = result.target.validationMode.map { requested => result.validationMode match {
      case Some(SbtValidationMode.Result.Observed(observed)) => Mode(requested, Some(observed.mode), Some(observed.provider), None)
      case Some(SbtValidationMode.Result.Unverified(reason)) => Mode(requested, None, None, Some(reason))
      case None => Mode(requested, None, None, Some("child observation unavailable"))
    } }
    rows = report.toVector.flatMap(_.selected).map((suite, test) => AdmissionCase(suite, test))
    retained = facts.copy(estimate = result.target.validationEstimate, mode = mode, batch = result.batch, lintInput = result.lintInput,
      testScope = Option.when(result.target.testScope == SbtTestScope.Admission)("admission"),
      admissionCases = Option.when(rows.nonEmpty)(rows),
      admissionInventory = Option.when(result.target.testScope == SbtTestScope.Admission)(report.flatMap(
        admissionInventory(result.processResult, _))).flatten)
    _ <- retained.validateC
    _ <- if (scopeReceiptValid(Some(retained), Some(result.processResult), result.target.testScope)) Consequence.unit
      else Consequence.stateConflict("SBT Admission report differs from its retained selection or outcome")
  } yield retained
}
