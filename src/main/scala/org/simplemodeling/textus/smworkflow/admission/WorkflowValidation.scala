/**
 * @since   Dec.  4, 2026
 * @version Dec. 15, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.syntax.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{ProcessExecutionResult, ProcessExecutionTermination,
  ValidationCheckExecutionResult, ValidationCheckOperation, ValidationCheckPurpose}

/** Tool-neutral vocabulary and retained evidence; execution remains tool-specific. */
private[smworkflow] object WorkflowValidation {
  enum Purpose { case Compile, Analyze, Test, Build, FixCheck }
  enum SelectionKind { case All, Selected, NotApplicable }
  enum ProcessState { case NotStarted, LaunchFailed, Exited, TimedOut, Cancelled, Unconfirmed, OutputLimitExceeded, ArtifactLimitExceeded }
  enum Verdict { case Passed, Failed, NotExecuted, Incomplete, Unverified, Empty }

  private def enumEncoder[A](name: A => String): Encoder[A] = Encoder.encodeString.contramap(name)
  private def enumDecoder[A](values: Array[A]): Decoder[A] = Decoder.decodeString.emap(s =>
    values.find(_.toString == s).toRight("Unknown validation value: " + s))
  given Encoder[Purpose] = enumEncoder(_.toString)
  given Decoder[Purpose] = enumDecoder(Purpose.values)
  given Encoder[SelectionKind] = enumEncoder(_.toString)
  given Decoder[SelectionKind] = enumDecoder(SelectionKind.values)
  given Encoder[ProcessState] = enumEncoder(_.toString)
  given Decoder[ProcessState] = enumDecoder(ProcessState.values)
  given Encoder[Verdict] = enumEncoder(_.toString)
  given Decoder[Verdict] = enumDecoder(Verdict.values)

  final case class SelectionInput(workspace: String, relativePath: String)
  final case class Selection(kind: SelectionKind, targets: Vector[String], input: Option[SelectionInput] = None)
  final case class Request(check: String, purpose: Purpose, selection: Selection,
    binding: String, workspace: String, environment: Option[String], profile: Option[String],
    target: Option[String], successPolicy: String, fixedBinding: Option[Json] = None)
  final case class Process(state: ProcessState, exitCode: Option[Int])
  final case class Coverage(discovered: Option[Long], executed: Option[Long], skipped: Option[Long],
    selectionVerified: Option[Boolean])
  final case class Evidence(diagnostics: Vector[String], artifacts: Vector[String], logs: Vector[String],
    coverage: Option[Coverage], tool: String, toolFacts: Json)
  final case class Attempt(request: Request, process: Process, verdict: Verdict, evidence: Evidence)

  /** Optional compiler facts are supplied by the owning validation provider.
    * This boundary carries exact references only; it neither enriches a
    * diagnostic nor turns absent provider data into a successful observation. */
  final case class CompilerEvidenceInput(candidate: WorkflowDevelopmentController.Candidate,
    buildTarget: String, diagnostics: Vector[String], sourceReferences: Vector[String])
  trait CompilerEvidenceProvider {
    def evidenceC(candidate: WorkflowDevelopmentController.Candidate): Consequence[Option[CompilerEvidenceInput]]
  }
  def compilerEvidenceC(candidate: WorkflowDevelopmentController.Candidate,
    provider: Option[CompilerEvidenceProvider]): Consequence[Option[CompilerEvidenceInput]] = {
    def text(value: String): Boolean = value != null && value.nonEmpty && value == value.trim &&
      !value.exists(c => c == '\u0000' || c == '\r' || c == '\n')
    if (candidate == null || !text(candidate.head) || !text(candidate.tree) || provider == null)
      Consequence.stateConflict("Compiler evidence requires an exact candidate and optional provider")
    else provider match {
      case None => Consequence.success(None)
      case Some(null) => Consequence.stateConflict("Compiler evidence provider is invalid")
      case Some(source) => source.evidenceC(candidate).flatMap {
        case None => Consequence.success(None)
        case null => Consequence.stateConflict("Compiler evidence provider returned an invalid optional result")
        case Some(value) if value != null && value.candidate == candidate && text(value.buildTarget) &&
          value.diagnostics != null && value.diagnostics.nonEmpty &&
          value.diagnostics.forall(d => d != null && d.nonEmpty && !d.contains('\u0000')) &&
          value.sourceReferences != null && value.sourceReferences.forall(text) => Consequence.success(Some(value))
        case _ => Consequence.stateConflict("Compiler evidence crosses its candidate or lacks exact facts")
      }
    }
  }

  /** Declarations refer to registered bindings; they do not authorize arbitrary commands. */
  final case class Declaration(check: String, applicableInputs: Vector[String], binding: String,
    workspace: String, environment: Option[String], targets: Vector[String], successPolicy: String,
    purpose: Option[Purpose] = None, selection: Option[SelectionKind] = None,
    profile: Option[String] = None, target: Option[String] = None)

  /** Native fixed-program observations are distinct from SBT receipts. The raw
    * process is retained so readback can rederive, rather than trust, verdicts. */
  final case class NativeObservation(request: Request, process: ProcessExecutionResult, attempt: Attempt,
    flutter: Option[WorkflowFlutterValidation.Receipt] = None)

  /** Only a proved launcher-level unavailable prerequisite permits the same
    * check to be attempted again after its returned process was retained. */
  private[admission] def retryablePrerequisite(observation: NativeObservation): Boolean =
    observation != null && observation.attempt != null && observation.attempt.verdict == Verdict.NotExecuted &&
      observation.attempt.evidence != null && observation.attempt.evidence.toolFacts.hcursor
        .get[String]("unavailablePrerequisite").contains("pytest-module")

  private[admission] def prerequisiteConclusion(observation: NativeObservation): Option[org.goldenport.Conclusion] =
    if (!retryablePrerequisite(observation)) None
    else Consequence.configurationInvalid[Unit]("Python validation prerequisite unavailable: pytest module") match {
      case Consequence.Failure(cause) => Some(cause)
      case _ => None
    }

  private[admission] def pythonExecutableValid(path: String): Boolean = scala.util.Try {
    val executable = java.nio.file.Paths.get(path)
    executable.isAbsolute && executable.getFileName.toString.matches("python(3(\\.[0-9]+)?)?")
  }.getOrElse(false)

  /** A project label is meaningful only when the registered process explicitly
    * selects that label and venv; names alone never choose an interpreter. */
  private[admission] def pythonEnvironmentValid(name: Option[String], fixed: Json): Boolean = name != null && name.forall { requested =>
    requested != null && requested.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}") && fixed != null &&
      fixed.hcursor.downField("environment").get[String]("SM_WORKFLOW_PYTHON_ENVIRONMENT").contains(requested) &&
      (for {
        rootText <- fixed.hcursor.downField("environment").get[String]("VIRTUAL_ENV").toOption
        executableText <- fixed.hcursor.get[String]("executable").toOption
        accepted <- scala.util.Try {
          val env = java.nio.file.Paths.get(rootText)
          val exe = java.nio.file.Paths.get(executableText)
          env.isAbsolute && env == env.normalize && exe.isAbsolute && exe == exe.normalize &&
            pythonExecutableValid(executableText) && exe.getParent == env.resolve("bin")
        }.toOption
      } yield accepted).contains(true)
  }

  /** Live preflight: CNCF resolves the executable to its real path before
    * execution. Do not retrospectively consult the filesystem when decoding a
    * historical receipt. */
  private[admission] def pythonEnvironmentHostValid(name: Option[String], fixed: Json): Boolean =
    pythonEnvironmentValid(name, fixed) && name.forall { _ =>
      (for {
        envText <- fixed.hcursor.downField("environment").get[String]("VIRTUAL_ENV").toOption
        exeText <- fixed.hcursor.get[String]("executable").toOption
        matches <- scala.util.Try {
          val env = java.nio.file.Paths.get(envText).toRealPath()
          val configured = java.nio.file.Paths.get(exeText)
          val executable = configured.toRealPath()
          java.nio.file.Files.isRegularFile(executable) && java.nio.file.Files.isExecutable(executable) &&
            executable == configured && executable.getParent == env.resolve("bin").toRealPath()
        }.toOption
      } yield matches).contains(true)
    }

  /** The selected case identities must be literal arguments of one registered
    * process; neither a discovery pattern nor a path prefix proves case coverage. */
  private[admission] def pythonArgumentsValid(binding: String, selection: Selection, args: Vector[String]): Boolean = {
    def literal(s: String): Boolean = s != null && s.nonEmpty && !s.startsWith("-") &&
      !s.startsWith("/") && !s.exists(c => c.isControl || c.isWhitespace) &&
      !s.split("/").exists(part => part == ".." || part == ".git")
    def discovery(rest: Vector[String]): Boolean = rest.size % 2 == 0 &&
      rest.grouped(2).forall(pair => Set("-s", "-p", "-t")(pair.head) && literal(pair(1)) &&
        (pair.head != "-p" || !pair(1).contains("/"))) &&
      rest.grouped(2).map(_.head).toVector.distinct.size == rest.size / 2
    if (selection == null || selection.targets == null || args == null || selection.input == null || selection.input.nonEmpty ||
        selection.targets.distinct != selection.targets) false
    else (binding, selection.kind) match {
      case ("python-unittest", SelectionKind.All) => selection.targets.isEmpty &&
        args.startsWith(Vector("-m", "unittest", "discover")) && discovery(args.drop(3))
      case ("python-unittest", SelectionKind.Selected) => selection.targets.nonEmpty &&
        selection.targets.forall(_.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+\\.test_[A-Za-z0-9_]+")) &&
        args == Vector("-m", "unittest", "-v") ++ selection.targets
      case ("python-pytest", SelectionKind.All) => selection.targets.isEmpty &&
        args.startsWith(Vector("-m", "pytest")) && args.drop(2).forall(s => literal(s) && !s.contains("::"))
      case ("python-pytest", SelectionKind.Selected) => selection.targets.nonEmpty &&
        selection.targets.forall(s => literal(s) && s.matches("[^:]+\\.py(?:::[A-Za-z_][A-Za-z0-9_]*)*::test_[A-Za-z0-9_]+(?:\\[[A-Za-z0-9_.+-]+\\])?")) &&
        args == Vector("-m", "pytest", "-v") ++ selection.targets
      case _ => false
    }
  }

  /** Count and identities come from complete verbose runner output, never
    * from the declaration or argument list. */
  private[admission] def selectedPythonCoverage(binding: String, output: String,
    selection: Selection): Option[(Coverage, Vector[String])] = {
    val summary = if (binding == "python-unittest") unittestCoverage(output, selection)
      else if (binding == "python-pytest") pytestCoverage(output, selection) else None
    val unittest = "([A-Za-z_][A-Za-z0-9_]*) \\(([A-Za-z_][A-Za-z0-9_.]*)\\) \\.\\.\\. ok".r
    val pytest = "([^\\s]+\\.py(?:::[A-Za-z_][A-Za-z0-9_]*)+(?:\\[[A-Za-z0-9_.+-]+\\])?) PASSED(?:\\s+\\[[ 0-9]+%\\])?".r
    val rows = Option(output).toVector.flatMap(_.linesIterator.map(_.trim).flatMap {
      case unittest(method, owner) if binding == "python-unittest" && owner.endsWith("." + method) => Some(owner)
      case unittest(method, owner) if binding == "python-unittest" && !owner.split("\\.").last.startsWith("test_") =>
        Some(owner + "." + method)
      case pytest(id) if binding == "python-pytest" => Some(id)
      case _ => None
    })
    summary.map { counts =>
      val verified = selection.kind == SelectionKind.Selected && selection.targets.nonEmpty &&
        counts.executed.contains(rows.size.toLong) && counts.skipped.contains(0L) &&
        rows.nonEmpty && rows.distinct.size == rows.size && rows.toSet == selection.targets.toSet
      (counts.copy(selectionVerified = Some(verified)), rows)
    }
  }

  def nativeObservationC(request: Request, result: ValidationCheckExecutionResult): Consequence[NativeObservation] = {
    val expectedPurpose = Option(request).map(_.purpose).flatMap {
      case Purpose.Compile => Some(ValidationCheckPurpose.Compilation)
      case Purpose.Test => Some(ValidationCheckPurpose.Behavior)
      case Purpose.FixCheck | Purpose.Analyze => Some(ValidationCheckPurpose.Lint)
      case Purpose.Build => None
    }
    if (request == null || request.selection == null || request.selection.kind == null ||
        request.selection.targets == null || request.binding == null || request.successPolicy == null || request.environment == null ||
        result == null || result.target == null || result.processResult == null ||
        result.operation != ValidationCheckOperation.Run || !expectedPurpose.contains(result.purpose) ||
        result.target.workspaceId.value != request.workspace || result.target.checkIdentity.value != request.check ||
        result.processResult.safeProgramIdentity != request.binding ||
        WorkflowSbtCapture.decode(WorkflowSbtCapture.encode(result.processResult)).isLeft)
      Consequence.stateConflict("Native validation observation differs from the selected fixed check")
    else {
      val raw = result.processResult
      val process = WorkflowSbtValidation.commonProcess(raw.termination)
      val complete = WorkflowSbtCapture.text(raw.stdout).textStatus == "complete" &&
        WorkflowSbtCapture.text(raw.stderr).textStatus == "complete"
      val pythonArgs = request.fixedBinding.flatMap(_.hcursor.get[Vector[String]]("fixedArguments").toOption)
      val pythonPolicy = (request.binding == "python-unittest" && request.successPolicy == "unittest-complete") ||
        (request.binding == "python-pytest" && Set("pytest-complete", "pytest-complete-v2")(request.successPolicy))
      val selectedPolicy = (request.binding == "python-unittest" && request.successPolicy == "unittest-selected-v1") ||
        (request.binding == "python-pytest" && request.successPolicy == "pytest-selected-v1")
      val selectedBinding = request.fixedBinding.exists { fixed =>
        val cursor = fixed.hcursor
        cursor.get[String]("target").contains(request.workspace) &&
          cursor.get[String]("checkIdentity").contains(request.check) &&
          cursor.get[String]("identity").contains(request.binding) &&
          cursor.get[String]("purpose").contains("behavior") &&
          cursor.get[String]("executable").toOption.exists(pythonExecutableValid) &&
          pythonEnvironmentValid(request.environment, fixed)
      }
      val environmentMatches = request.environment.isEmpty || request.fixedBinding.exists(
        fixed => pythonEnvironmentValid(request.environment, fixed))
      val selectedEvidence = Option.when(request.purpose == Purpose.Test && complete &&
        selectedPolicy && selectedBinding && request.selection.kind == SelectionKind.Selected &&
        pythonArgs.exists(pythonArgumentsValid(request.binding, request.selection, _))) {
          val output = if (request.binding == "python-unittest") WorkflowSbtCapture.text(raw.stderr).value
            else WorkflowSbtCapture.text(raw.stdout).value
          selectedPythonCoverage(request.binding, output, request.selection)
        }.flatten
      val coverage = if (selectedEvidence.nonEmpty) selectedEvidence.map(_._1)
      else if (request.purpose == Purpose.Test && complete) request.successPolicy match {
        case "unittest-complete" if request.binding == "python-unittest" => unittestCoverage(WorkflowSbtCapture.text(raw.stderr).value, request.selection)
        case "pytest-complete" | "pytest-complete-v2" if request.binding == "python-pytest" => pytestCoverage(WorkflowSbtCapture.text(raw.stdout).value, request.selection)
        case _ => None
      } else None
      val pytestStartupError = request.binding == "python-pytest" &&
        Set("pytest-complete-v2", "pytest-selected-v1")(request.successPolicy) && selectedBinding && complete &&
        process == Process(ProcessState.Exited, Some(1)) && WorkflowSbtCapture.text(raw.stdout).value.trim.isEmpty &&
        pythonArgs.exists(pythonArgumentsValid(request.binding, request.selection, _)) && {
          val lines = WorkflowSbtCapture.text(raw.stderr).value.linesIterator.map(_.trim).filter(_.nonEmpty).toVector
          lines.size == 1 && lines.head.endsWith(": No module named pytest")
        }
      val missingPytest = pytestStartupError && request.fixedBinding.exists { fixed =>
          val executable = fixed.hcursor.get[String]("executable").toOption.getOrElse("")
          WorkflowSbtCapture.text(raw.stderr).value.linesIterator.map(_.trim).filter(_.nonEmpty).toVector ==
            Vector(executable + ": No module named pytest")
        }
      val verdict = if (missingPytest) Verdict.NotExecuted
      else if (pytestStartupError) Verdict.Unverified
      else if (request.purpose == Purpose.Test && pythonPolicy && environmentMatches && request.selection.kind == SelectionKind.All &&
          (request.fixedBinding.isEmpty || pythonArgs.exists(pythonArgumentsValid(request.binding, request.selection, _))) &&
          request.selection.targets.isEmpty && process == Process(ProcessState.Exited, Some(0)) && complete &&
          coverage.exists(c => c.executed.exists(n => n > 0 && c.skipped.exists(_ < n)))) Verdict.Passed
      else if (request.purpose == Purpose.Test && request.selection.kind == SelectionKind.Selected &&
          selectedPolicy &&
          process == Process(ProcessState.Exited, Some(0)) && complete &&
          selectedEvidence.exists((counts, _) => counts.selectionVerified.contains(true) &&
            counts.executed.exists(_ > 0) && counts.skipped.contains(0L))) Verdict.Passed
      else if (request.purpose == Purpose.Test)
        testVerdict(process, complete, request.selection, coverage, acceptEmpty = request.successPolicy == "accept-empty")
      else process match {
        case Process(ProcessState.Exited, Some(0)) if complete && request.successPolicy == "exit-zero" => Verdict.Passed
        case Process(ProcessState.Exited, Some(0)) if complete => Verdict.Unverified
        case Process(ProcessState.Exited, Some(code)) if code != 0 => Verdict.Failed
        case Process(ProcessState.NotStarted | ProcessState.LaunchFailed, _) => Verdict.NotExecuted
        case _ => Verdict.Incomplete
      }
      val facts = Json.obj("nativePurpose" -> Json.fromString(result.purpose.wireName))
      val selectedFacts = selectedEvidence.fold(facts) { case (_, cases) => facts.mapObject(_.add("observedSelectedCases",
        Json.fromValues(cases.map(Json.fromString)))) }
      val evidence = Evidence(Vector.empty, Vector.empty, Vector.empty, coverage, request.binding,
        if (missingPytest) selectedFacts.mapObject(_.add("unavailablePrerequisite", Json.fromString("pytest-module")))
        else if (pytestStartupError) selectedFacts.mapObject(_.add("unavailablePrerequisite", Json.fromString("pytest-module-unverified")))
        else selectedFacts)
      Consequence.success(NativeObservation(request, raw, Attempt(request, process, verdict, evidence)))
    }
  }

  /** Parse only the complete terminal summary emitted by unittest's text
    * runner. It reports run count, not discovery count or selected identities.
    * Therefore selected requests remain unverified and discovery is unknown. */
  def unittestCoverage(stderr: String, selection: Selection): Option[Coverage] = {
    if (stderr == null || selection == null || stderr.contains('\u0000')) None
    else {
      val lines = stderr.linesIterator.map(_.trim).filter(_.nonEmpty).toVector
      val ran = "Ran ([0-9]+) tests? in [0-9.]+s".r
      val ok = "OK(?: \\(skipped=([0-9]+)\\))?".r
      val summaries = lines.collect { case ran(count) => count.toLongOption }.flatten
      val terminal = lines.lastOption.flatMap {
        case ok(null) => Some(0L)
        case ok(count) => count.toLongOption
        case _ => None
      }
      for {
        count <- Option.when(summaries.size == 1)(summaries.head)
        skipped <- terminal.filter(_ <= count)
      } yield Coverage(
        None, Some(count), Some(skipped),
        Option.when(selection.kind == SelectionKind.Selected)(false))
    }
  }

  /** Only an unambiguous ordinary all-tests pytest terminal summary is
    * recognized; all other report variants remain unverified. */
  def pytestCoverage(stdout: String, selection: Selection): Option[Coverage] = {
    if (stdout == null || selection == null || stdout.contains('\u0000')) None
    else {
      val summary = "=+ ([0-9]+) passed(?:, ([0-9]+) skipped)? in [0-9.]+s(?: \\([^)]*\\))? =+".r
      val rows = stdout.linesIterator.map(_.trim).collect {
        case summary(passed, skipped) => for {
          p <- passed.toLongOption
          s <- Option(skipped).fold(Option(0L))(_.toLongOption)
          total <- scala.util.Try(Math.addExact(p, s)).toOption
        } yield Coverage(None, Some(total), Some(s), Option.when(selection.kind == SelectionKind.Selected)(false))
      }.flatten.toVector
      Option.when(rows.size == 1)(rows.head)
    }
  }

  /** Assess only observed test facts. Missing or contradictory counts and
    * selection evidence never become successful observations. This policy is
    * for new checks; it does not reinterpret historical SBT receipts. */
  def testVerdict(process: Process, completeCapture: Boolean, selection: Selection,
    coverage: Option[Coverage], acceptEmpty: Boolean): Verdict = process match {
    case Process(ProcessState.NotStarted | ProcessState.LaunchFailed, _) => Verdict.NotExecuted
    case Process(ProcessState.Exited, Some(code)) if code != 0 => Verdict.Failed
    case Process(ProcessState.Exited, Some(0)) if !completeCapture => Verdict.Incomplete
    case Process(ProcessState.Exited, Some(0)) => coverage match {
      case Some(Coverage(Some(discovered), Some(executed), Some(skipped), verified))
          if discovered >= 0 && executed >= 0 && skipped >= 0 &&
            skipped <= executed && executed <= discovered =>
        if (selection.kind == SelectionKind.NotApplicable ||
            (selection.kind == SelectionKind.Selected &&
              (selection.targets.isEmpty || !verified.contains(true)))) Verdict.Unverified
        else if (executed == 0 || executed == skipped) {
          if (acceptEmpty) Verdict.Passed else Verdict.Empty
        } else Verdict.Passed
      case _ => Verdict.Unverified
    }
    case _ => Verdict.Incomplete
  }

  given Encoder[SelectionInput] = deriveEncoder
  given Decoder[SelectionInput] = Decoder.instance(cursor => for {
    _ <- Either.cond(cursor.keys.exists(_.toSet == Set("workspace", "relativePath")), (),
      DecodingFailure("Invalid selection input reference", cursor.history))
    workspace <- cursor.get[String]("workspace")
    path <- cursor.get[String]("relativePath")
    _ <- Either.cond(org.goldenport.cncf.workspace.WorkspaceId.parseC(workspace).isSuccess &&
      org.goldenport.cncf.workspace.WorkspaceRelativePath.parseC(path).isSuccess, (),
      DecodingFailure("Invalid selection input workspace or path", cursor.history))
  } yield SelectionInput(workspace, path))
  given Encoder[Selection] = Encoder.instance { value =>
    val base = Json.obj("kind" -> value.kind.asJson, "targets" -> value.targets.asJson)
    value.input.fold(base)(ref => base.mapObject(_.add("input", ref.asJson)))
  }
  given Decoder[Selection] = Decoder.instance(cursor => for {
    _ <- Either.cond(cursor.keys.exists(keys => Set(Set("kind", "targets"), Set("kind", "targets", "input"))(keys.toSet)), (),
      DecodingFailure("Invalid selection fields", cursor.history))
    kind <- cursor.get[SelectionKind]("kind")
    targets <- cursor.get[Vector[String]]("targets")
    input <- if (cursor.keys.exists(_.exists(_ == "input"))) cursor.get[SelectionInput]("input").map(Some(_)) else Right(None)
    _ <- Either.cond(input.isEmpty || kind == SelectionKind.Selected, (),
      DecodingFailure("Selection input requires selected mode", cursor.history))
  } yield Selection(kind, targets, input))
  given Encoder[Request] = deriveEncoder[Request].mapJson(_.mapObject(_.filter {
    case ("fixedBinding", value) => !value.isNull
    case _ => true
  }))
  given Decoder[Request] = deriveDecoder
  given Encoder[Process] = deriveEncoder
  given Decoder[Process] = deriveDecoder
  given Encoder[Coverage] = deriveEncoder
  given Decoder[Coverage] = deriveDecoder
  given Encoder[Evidence] = deriveEncoder
  given Decoder[Evidence] = deriveDecoder
  given Encoder[Attempt] = deriveEncoder
  given Decoder[Attempt] = deriveDecoder
  given Encoder[Declaration] = deriveEncoder[Declaration].mapJson(_.mapObject(_.filter {
    case ("purpose" | "selection" | "profile" | "target", value) => !value.isNull
    case _ => true
  }))
  given Decoder[Declaration] = deriveDecoder
  // Older native receipts collapsed these three confirmed terminations into
  // Unconfirmed. Accept only that exact historical derivation on readback.
  private def _legacyNativeAttempt(actual: NativeObservation): Option[Attempt] = actual.process.termination match {
    case ProcessExecutionTermination.LaunchFailed | ProcessExecutionTermination.OutputLimitExceeded(_) |
        ProcessExecutionTermination.ArtifactLimitExceeded =>
      Some(actual.attempt.copy(process = Process(ProcessState.Unconfirmed, None), verdict = Verdict.Incomplete))
    case _ => None
  }
  given Encoder[NativeObservation] = Encoder.instance(value => Json.obj(
    "request" -> value.request.asJson, "process" -> WorkflowSbtCapture.encode(value.process),
    "attempt" -> value.attempt.asJson).mapObject(fields => value.flutter.fold(fields)(receipt =>
      fields.add("flutter", WorkflowFlutterValidation.encode(receipt)))))
  given Decoder[NativeObservation] = Decoder.instance(cursor => for {
    _ <- Either.cond(cursor.keys.exists(keys => Set(Set("request", "process", "attempt"),
      Set("request", "process", "attempt", "flutter"))(keys.toSet)), (),
      DecodingFailure("Malformed native validation observation", cursor.history))
    request <- cursor.get[Request]("request")
    raw <- cursor.get[Json]("process")
    process <- WorkflowSbtCapture.decode(raw).left.map(DecodingFailure(_, cursor.history))
    attempt <- cursor.get[Attempt]("attempt")
    flutter <- cursor.downField("flutter").focus match {
      case None => Right(None)
      case Some(value) => WorkflowFlutterValidation.decode(value).map(Some(_)).left.map(DecodingFailure(_, cursor.history))
    }
    actual <- flutter match {
      case Some(receipt) => WorkflowFlutterValidation.observationC(request, process, receipt).toOption
        .toRight(DecodingFailure("Invalid Flutter validation result", cursor.history))
      case None => _decode_native_c(cursor, request, process)
    }
    _ <- Either.cond(actual.attempt == attempt || (flutter.isEmpty && _legacyNativeAttempt(actual).contains(attempt)), (),
      DecodingFailure("Native verdict or evidence differs from capture", cursor.history))
  } yield actual.copy(attempt = attempt))

  private def _decode_native_c(cursor: io.circe.HCursor, request: Request,
    process: ProcessExecutionResult): Decoder.Result[NativeObservation] = for {
    workspace <- org.goldenport.cncf.workspace.WorkspaceId.parseC(request.workspace).toOption
      .toRight(DecodingFailure("Invalid native workspace", cursor.history))
    check <- org.goldenport.cncf.processexecution.ValidationCheckId.parseC(request.check).toOption
      .toRight(DecodingFailure("Invalid native check identity", cursor.history))
    purpose <- request.purpose match {
      case Purpose.Compile => Right(ValidationCheckPurpose.Compilation)
      case Purpose.Test => Right(ValidationCheckPurpose.Behavior)
      case Purpose.FixCheck | Purpose.Analyze => Right(ValidationCheckPurpose.Lint)
      case _ => Left(DecodingFailure("Unsupported native check purpose", cursor.history))
    }
    result = ValidationCheckExecutionResult(org.goldenport.cncf.processexecution.ValidationCheckTarget(workspace, check),
      ValidationCheckOperation.Run, process, purpose)
    actual <- nativeObservationC(request, result).toOption
      .toRight(DecodingFailure("Invalid native validation result", cursor.history))
  } yield actual
}
