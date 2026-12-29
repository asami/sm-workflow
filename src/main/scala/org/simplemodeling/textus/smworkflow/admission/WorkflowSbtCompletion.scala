/**
 * @since   Dec. 23, 2026
 * @version Dec. 24, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Decoder, DecodingFailure, Encoder, HCursor, Json, JsonObject}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.component.ComponentId
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceRelativePath}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRevision}
import org.goldenport.cncf.processexecution.*

/** The workflow owns attempt identity and the checks for adopting a saved result. */
private[smworkflow] object WorkflowSbtCompletion {
  final case class Intent(executionId: StoredProcessExecutionId, ownerContext: Context, target: Target,
    operation: SbtOperation = SbtOperation.Test) {
    def valid: Boolean = executionId != null && ownerContext != null && target != null &&
      WorkflowSbtValidation.Kind.values.exists(k => WorkflowManagedProcessExecution.validationOperation(k) == operation) &&
      (target.testScope == SbtTestScope.Full || operation == SbtOperation.Test) &&
      (target.scenario.isEmpty || operation == SbtOperation.TestOnly) &&
      target.testOnlySuites.forall(suites => suites.valid && operation == SbtOperation.TestOnly &&
        target.scenario.isEmpty && target.batch.isEmpty && !target.discovery &&
        target.validationMode.isEmpty && target.validationProvider.isEmpty) &&
      (target.lintInput.isEmpty || operation == SbtOperation.FixCheck) &&
      (!target.compilerEvidenceRequested || Set(SbtOperation.Compile, SbtOperation.TestCompile)(operation))

    def matches(completion: ProcessExecutionCompletion[Context], facts: SbtExecutionFacts): Boolean = {
      val provenance = completion.provenance
      provenance.executionId == executionId && completion.callerContext.contains(ownerContext) &&
        provenance.candidateIdentity.contains(ownerContext.candidateTree.value) &&
        facts.operation == operation && facts.target == target.identity
    }
  }

  final case class Context(session: InstanceIdentity, step: Option[String], sourceRevision: InstanceRevision,
    candidateHead: GitObjectId, candidateTree: GitObjectId, check: String, attempt: Int)

  object Context {
    private final case class Fields(session: String, step: Option[String], sourceRevision: String,
      candidateHead: String, candidateTree: String, check: String, attempt: Int)
    private given Encoder[Fields] = deriveEncoder
    private given Decoder[Fields] = deriveDecoder

    def createC(session: InstanceIdentity, step: Option[String], sourceRevision: String,
      candidate: GoalPhaseOrderedProgression.Snapshot, check: String, attempt: Int): Consequence[Context] = for {
      revision <- sourceRevision.toLongOption.filter(n => n > 0 && n.toString == sourceRevision)
        .map(n => Consequence.success(InstanceRevision(n))).getOrElse(_invalid_c[InstanceRevision]("source revision"))
      head <- GitObjectId.parseC(candidate.head)
      tree <- GitObjectId.parseC(candidate.tree)
      _ <- if (_id_text(session.value) && step.forall(_id_text) && _id_text(check) && attempt >= 0) Consequence.unit
        else _invalid_c[Unit]("caller context")
    } yield Context(session, step, revision, head, tree, check, attempt)

    private def _id_text(value: String): Boolean =
      value != null && value.nonEmpty && !value.exists(_.isControl)

    given Encoder[Context] = Encoder.instance(c => Fields(c.session.value, c.step, c.sourceRevision.value.toString,
      c.candidateHead.value, c.candidateTree.value, c.check, c.attempt).asJson)
    given Decoder[Context] = Decoder.instance(cursor => cursor.as[Fields].flatMap { f =>
      _decoded_c(cursor, createC(InstanceIdentity(f.session), f.step, f.sourceRevision,
        GoalPhaseOrderedProgression.Snapshot(f.candidateHead, f.candidateTree), f.check, f.attempt))
    })

    given ProcessCompletionContextCodec[Context] with {
      def schema: String = "sm-workflow.sbt-execution-context.v1"
      def encode(value: Context): Consequence[Json] = Consequence.success(value.asJson)
      def decode(value: Json): Consequence[Context] =
        value.as[Context].fold(e => _invalid_c(e.message), Consequence.success)
      override def decodeLegacy(value: JsonObject): Consequence[Context] = decode(Json.fromJsonObject(value))
    }
  }

  /** Retained logical inputs. The launch authority and executable stay in CNCF. */
  final case class Target(workspace: WorkspaceId, scopedInput: Option[SbtScopedInput],
    testScope: SbtTestScope = SbtTestScope.Full, scenario: Option[SbtScenarioSelection] = None,
    lintInput: Option[SbtLintInput] = None, compilerEvidenceRequested: Boolean = false,
    discovery: Boolean = false, estimate: Option[SbtValidationEstimate] = None,
    validationMode: Option[String] = None, validationProvider: Option[String] = None,
    batch: Vector[SbtValidationMode.Case] = Vector.empty,
    testOnlySuites: Option[WorkflowSbtValidation.TestOnlySuites] = None) {
    def sbt: SbtTarget = SbtTarget(workspace, scenario = scenario, scopedInput = scopedInput,
      lintInput = lintInput, testScope = testScope, compilerEvidenceRequested = compilerEvidenceRequested,
      validationDiscovery = discovery, validationEstimate = estimate, validationMode = validationMode,
      validationProvider = validationProvider, validationBatch = batch, suiteClasses = testOnlySuites.map(_.classes))
    def identity: SbtCompletionTargetIdentity = SbtCompletionTargetIdentity.from(sbt)
  }

  object Target {
    import io.circe.generic.auto.*
    import WorkflowSbtValidation.given

    private final case class Scoped(component: String, buildWorkspace: String, ownerWorkspace: String,
      scope: String, selection: String, input: String)
    private given Encoder[Scoped] = io.circe.generic.semiauto.deriveEncoder
    private given Decoder[Scoped] = io.circe.generic.semiauto.deriveDecoder

    def fromC(target: SbtTarget): Consequence[Target] = {
      val selected = Target(target.workspaceId, target.scopedInput, target.testScope, target.scenario,
        target.lintInput, target.compilerEvidenceRequested, target.validationDiscovery, target.validationEstimate,
        target.validationMode, target.validationProvider, target.validationBatch,
        target.suiteClasses.map(WorkflowSbtValidation.TestOnlySuites.apply))
      if (target.scopedInput.forall(i => i.buildWorkspace == target.workspaceId && i.publication.isEmpty) &&
          selected.identity == SbtCompletionTargetIdentity.from(target)) Consequence.success(selected)
      else _invalid_c("logical SBT target")
    }

    given Encoder[Target] = Encoder.instance { t =>
      val fields = JsonObject("workspace" -> t.workspace.value.asJson,
        "scopedInput" -> t.scopedInput.map(i => Scoped(i.component.name, i.buildWorkspace.value, i.ownerWorkspace.value,
          i.scope, i.selection, i.input.value)).asJson)
      val scope = if (t.testScope == SbtTestScope.Full) fields else fields.add("testScope", t.testScope.toString.asJson)
      val scenario = t.scenario.fold(scope)(s => scope.add("scenario", s.asJson))
      val lint = t.lintInput.fold(scenario)(i => scenario.add("lintInput", i.asJson))
      val compiler = if (t.compilerEvidenceRequested) lint.add("compilerEvidenceRequested", Json.True) else lint
      val discovery = if (t.discovery) compiler.add("validationDiscovery", Json.True) else compiler
      val estimated = t.estimate.fold(discovery)(e => discovery.add("estimate", e.asJson))
      val mode = t.validationMode.fold(estimated)(m => estimated.add("validationMode", m.asJson))
      val provider = t.validationProvider.fold(mode)(p => mode.add("validationProvider", p.asJson))
      val batch = if (t.batch.isEmpty) provider else provider.add("validationBatch", t.batch.asJson)
      Json.fromJsonObject(t.testOnlySuites.fold(batch)(s => batch.add("testClasses", s.asJson)))
    }
    given Decoder[Target] = Decoder.instance(cursor => _decode(cursor, legacy = false))

    def legacy(cursor: HCursor): Decoder.Result[Target] = _decode(cursor, legacy = true)

    private def _decode(cursor: HCursor, legacy: Boolean): Decoder.Result[Target] = for {
      workspace <- cursor.get[String]("workspace").flatMap(w => _decoded_c(cursor, WorkspaceId.parseC(w)))
      raw <- if (legacy) cursor.get[Option[Vector[Json]]]("scopedInput").flatMap {
        case None => Right(None)
        case Some(Vector(component, build, owner, scope, selection, input, publication)) if publication.isNull =>
          Vector(component, build, owner, scope, selection, input).map(_.asString) match {
            case Vector(Some(c), Some(b), Some(o), Some(s), Some(k), Some(i)) => Right(Some(Scoped(c, b, o, s, k, i)))
            case _ => Left(DecodingFailure("Invalid previous scoped SBT input", cursor.history))
          }
        case _ => Left(DecodingFailure("Invalid previous scoped SBT input", cursor.history))
      } else cursor.get[Option[Scoped]]("scopedInput")
      selected <- _decoded_c(cursor, raw.fold(Consequence.success(Option.empty[SbtScopedInput])) { s => for {
        _ <- if (s.buildWorkspace == workspace.value && s.component.nonEmpty && s.scope.nonEmpty && s.selection.nonEmpty)
          Consequence.unit else _invalid_c[Unit]("scoped SBT input")
        owner <- WorkspaceId.parseC(s.ownerWorkspace)
        path <- WorkspaceRelativePath.parseC(s.input)
        component <- ComponentId.parseC(s.component)
      } yield Some(SbtScopedInput(component, workspace, owner, s.scope, s.selection, path)) })
      _ <- if (!legacy || _legacy_full(cursor)) Right(())
        else Left(DecodingFailure("Previous durable SBT target is not ordinary FULL Test", cursor.history))
      scope <- cursor.get[Option[String]]("testScope").flatMap {
        case None | Some("Full") => Right(SbtTestScope.Full)
        case Some("Admission") => Right(SbtTestScope.Admission)
        case _ => Left(DecodingFailure("Invalid managed SBT test scope", cursor.history))
      }
      scenario <- cursor.get[Option[SbtScenarioSelection]]("scenario")
      lint <- cursor.get[Option[SbtLintInput]]("lintInput")
      compiler <- cursor.get[Option[Boolean]]("compilerEvidenceRequested")
      discovery <- cursor.get[Option[Boolean]]("validationDiscovery")
      estimate <- cursor.get[Option[SbtValidationEstimate]]("estimate")
      mode <- cursor.get[Option[String]]("validationMode")
      provider <- cursor.get[Option[String]]("validationProvider")
      batch <- cursor.get[Option[Vector[SbtValidationMode.Case]]]("validationBatch")
      suites <- GoalPhaseNativeMetadata.optional[WorkflowSbtValidation.TestOnlySuites](cursor, "testClasses")
    } yield Target(workspace, selected, scope, scenario, lint, compiler.contains(true), discovery.contains(true),
      estimate, mode, provider, batch.getOrElse(Vector.empty), suites)

    private def _legacy_full(cursor: HCursor): Boolean =
      cursor.get[String]("testScope").contains("Full") && cursor.get[Boolean]("validationDiscovery").contains(false) &&
        cursor.get[Boolean]("compilerEvidenceRequested").contains(false) &&
        cursor.get[Vector[Json]]("validationBatch").contains(Vector.empty) &&
        Vector("scenario", "validationEstimate", "validationMode", "validationProvider", "lintInput", "testClasses").forall(k =>
          cursor.get[Option[Json]](k).contains(None))
  }

  object Intent {
    given Encoder[Intent] = Encoder.instance(i => Json.obj("executionId" -> i.executionId.value.asJson,
      "ownerContext" -> i.ownerContext.asJson, "target" -> i.target.asJson, "operation" -> i.operation.toString.asJson))
    given Decoder[Intent] = Decoder.instance { cursor => for {
      id <- cursor.get[String]("executionId").flatMap(value => _decoded_c(cursor, StoredProcessExecutionId.parseC(value)))
      context <- cursor.get[Context]("ownerContext")
      operation <- cursor.get[Option[String]]("operation")
      legacy = operation.isEmpty
      _ <- Either.cond(!legacy || id.isInstanceOf[StoredProcessExecutionId.LegacyUuid], (),
        DecodingFailure("Previous intent format requires a UUID", cursor.history))
      target <- if (legacy) cursor.downField("target").success.toRight(
        DecodingFailure("Previous intent lacks a target", cursor.history)).flatMap(Target.legacy)
        else cursor.get[Target]("target")
      prior = cursor.downField("ownerContext")
      name <- operation.orElse(prior.get[String]("operation").toOption)
        .toRight(DecodingFailure("Managed SBT operation is absent", cursor.history))
      op <- SbtOperation.values.find(_.toString == name).toRight(DecodingFailure("Invalid managed SBT operation", cursor.history))
      intent = Intent(id, context, target, op)
      _ <- Either.cond(intent.valid && (!legacy || (op == SbtOperation.Test &&
        prior.get[String]("workspace").contains(target.workspace.value))), (),
        DecodingFailure("Invalid managed SBT operation and workspace", cursor.history))
    } yield intent }

    def freshC(core: ActionCall.Core, context: Context, target: SbtTarget,
      operation: SbtOperation = SbtOperation.Test): Consequence[Intent] = for {
      selected <- Target.fromC(target)
      id <- ProcessExecutionId.generateC(core.executionContext.clock.instant(), core.executionContext.idGeneration)
      intent = Intent(id, context, selected, operation)
      _ <- if (intent.valid) Consequence.unit else _invalid_c[Unit]("intent")
    } yield intent
  }

  private def _decoded_c[A](cursor: HCursor, value: Consequence[A]): Decoder.Result[A] = value match {
    case Consequence.Success(a) => Right(a)
    case Consequence.Failure(cause) => Left(DecodingFailure(cause.show, cursor.history))
  }

  private def _invalid_c[A](field: String): Consequence[A] =
    Consequence.stateConflict(s"Invalid durable SBT ${field}")

  final case class Observed(completion: ProcessExecutionCompletion[Context], evidence: SbtCompletionEvidence)

  final case class DiscoveryBuild(workspace: String, binding: SbtValidationDiscovery.Binding,
    products: Vector[String], fullClasspath: Vector[String]) {
    def buildC: Consequence[SbtValidationDiscovery.Build] = for {
      id <- WorkspaceId.parseC(workspace)
      paths <- Consequence((products ++ fullClasspath).map { value =>
        val path = java.nio.file.Path.of(value)
        require(path.isAbsolute, "Discovery path must be absolute")
        path
      })
    } yield SbtValidationDiscovery.Build(id, binding, paths.take(products.size), paths.drop(products.size))
  }

  object DiscoveryBuild {
    private given Encoder[SbtValidationDiscovery.Binding] = deriveEncoder
    private given Decoder[SbtValidationDiscovery.Binding] = deriveDecoder
    given Encoder[DiscoveryBuild] = deriveEncoder
    given Decoder[DiscoveryBuild] = deriveDecoder

    def from(build: SbtValidationDiscovery.Build): DiscoveryBuild =
      DiscoveryBuild(build.workspaceId.value, build.binding, build.products.map(_.toString), build.fullClasspath.map(_.toString))
  }

  final case class Reference(intent: Intent, program: String, stdoutBytes: Long, stderrBytes: Long,
    stdoutComplete: Boolean, stderrComplete: Boolean, elapsedMillis: Long, termination: String, exitCode: Option[Int],
    fullPassed: Option[Boolean] = None, failedSuites: Option[Vector[String]] = None,
    diagnosis: Option[IncrementalSbtFailureDiagnosis.View] = None, multipleReportsClean: Option[Boolean] = None,
    discoveryBuild: Option[DiscoveryBuild] = None,
    compilerFinding: Option[DeterministicRepair.DeterministicCompilerFinding] = None,
    reassessedAdmission: Option[Vector[WorkflowSbtValidation.AdmissionCase]] = None,
    lintFinding: Option[ScalaLintRepair.Finding] = None,
    toolchainFailure: Option[String] = None) {
    /** The original process ended, or was left, without an exit result of its own. */
    def interrupted: Boolean = exitCode.isEmpty &&
      Set("cancelled", "timed-out", "termination-unconfirmed", "output-limit-exceeded")(termination)

    def valid: Boolean = intent != null && intent.valid && program != null && program.nonEmpty &&
      stdoutBytes >= 0 && stderrBytes >= 0 && elapsedMillis >= 0 && termination != null &&
      exitCode != null && (termination == "exited") == exitCode.nonEmpty &&
      fullPassed != null && fullPassed.forall(_ => intent.operation == SbtOperation.Test && intent.target.testScope == SbtTestScope.Full) &&
      failedSuites != null && failedSuites.forall(suites => fullPassed.contains(false) && suites.nonEmpty &&
        suites.size <= 16 && suites.distinct == suites) &&
      diagnosis != null && diagnosis.forall(d => d.check == intent.ownerContext.check &&
        d.candidate.head == intent.ownerContext.candidateHead.value && d.candidate.tree == intent.ownerContext.candidateTree.value &&
        d.termination == termination && d.exitCode == exitCode) &&
      multipleReportsClean != null && multipleReportsClean.forall(_ => diagnosis.nonEmpty) &&
      compilerFinding != null && compilerFinding.forall(finding =>
        diagnosis.nonEmpty && finding.checkIdentity == intent.ownerContext.check) &&
      lintFinding != null && lintFinding.forall(finding => finding.valid && diagnosis.nonEmpty &&
        finding.checkIdentity == intent.ownerContext.check && intent.operation == SbtOperation.FixCheck &&
        exitCode.exists(_ != 0) && stdoutComplete && stderrComplete) &&
      reassessedAdmission != null && reassessedAdmission.forall(cases =>
        intent.target.testScope == SbtTestScope.Admission && exitCode.contains(0) &&
          stdoutComplete && stderrComplete && cases.nonEmpty && cases.distinct == cases) &&
      toolchainFailure != null && toolchainFailure.forall(name => diagnosis.nonEmpty &&
        GoalPhaseToolchainValidationRecovery.Failure.values.exists(_.toString == name)) &&
      discoveryBuild != null && discoveryBuild.forall(build =>
        intent.target.discovery && build.workspace == intent.target.workspace.value && build.buildC.isSuccess)
  }

  object Reference {
    import IncrementalSbtFailureDiagnosis.given
    import WorkflowSbtValidation.given
    given Encoder[Reference] = deriveEncoder[Reference].mapJson(_.mapObject(_.filter {
      case ("fullPassed" | "failedSuites" | "diagnosis" | "multipleReportsClean" | "discoveryBuild" | "compilerFinding" | "reassessedAdmission" |
        "lintFinding" | "toolchainFailure", value) => !value.isNull
      case _ => true
    }))
    given Decoder[Reference] = deriveDecoder[Reference].emap(r =>
      Either.cond(r.valid, r, "Invalid managed SBT completion reference"))
  }

  def reference(intent: Intent, completion: ProcessExecutionCompletion[Context]): Reference = {
    val (termination, exitCode) = completion.termination match {
      case ProcessExecutionTermination.Exited(code) => ("exited", Some(code))
      case ProcessExecutionTermination.TimedOut => ("timed-out", None)
      case ProcessExecutionTermination.NotStarted => ("not-started", None)
      case ProcessExecutionTermination.LaunchFailed => ("launch-failed", None)
      case ProcessExecutionTermination.Cancelled => ("cancelled", None)
      case ProcessExecutionTermination.TerminationUnconfirmed => ("termination-unconfirmed", None)
      case ProcessExecutionTermination.OutputLimitExceeded(_) => ("output-limit-exceeded", None)
      case ProcessExecutionTermination.ArtifactLimitExceeded => ("artifact-limit-exceeded", None)
    }
    Reference(intent, completion.provenance.programIdentity, completion.stdout.retainedBytes,
      completion.stderr.retainedBytes, completion.stdout.complete, completion.stderr.complete,
      completion.elapsedMillis, termination, exitCode)
  }

  private def _typed_facts_c(kind: WorkflowSbtValidation.Kind, target: Target,
    evidence: SbtCompletionEvidence): Consequence[WorkflowSbtValidation.Facts] = {
    import WorkflowSbtValidation.{Facts, Outcome, Selection}
    val selection = evidence.testSelection.collect {
      case SbtTestSelectionResult.Verified(classes, suites, tests) => Selection(classes, suites, tests)
    }
    val facts = evidence.outcome match {
      case SbtExecutionOutcome.Succeeded => Facts(kind, Outcome.Succeeded, selection, None)
      case SbtExecutionOutcome.Failed(_) => Facts(kind, Outcome.Failed, None, None)
      case SbtExecutionOutcome.NotExecuted => Facts(kind, Outcome.NotExecuted, None, None)
      case SbtExecutionOutcome.Incomplete(_) => Facts(kind, Outcome.Incomplete, None, None)
      case SbtExecutionOutcome.TestValidationFailed(reason) => Facts(kind, Outcome.Unverified, None, Some(reason.toString))
      case SbtExecutionOutcome.UnverifiedTests(reason) => Facts(kind, Outcome.Unverified, None, Some(reason.toString))
    }
    val mode = target.validationMode.map { requested => evidence.validationMode match {
      case Some(SbtValidationMode.Result.Observed(observed)) => WorkflowSbtValidation.Mode(requested,
        Some(observed.mode), Some(observed.provider), None)
      case Some(SbtValidationMode.Result.Unverified(reason)) => WorkflowSbtValidation.Mode(requested, None, None, Some(reason))
      case None => WorkflowSbtValidation.Mode(requested, None, None, Some("child observation unavailable"))
    } }
    val retained = facts.copy(lintInput = target.lintInput, batch = evidence.batch, estimate = target.estimate, mode = mode)
    if (target.testOnlySuites.forall(_.matches(retained))) retained.validateC.map(_ => retained)
    else _invalid_c("actual TestOnly completion differs from its original literal suites")
  }

  /** Facts and any reassessed legacy cases for one managed ADMISSION result.
    * Structured events are sealed only in the typed report. A console that
    * reads differently from that report cannot replace its verdict.
    */
  private[admission] def admissionFactsC(kind: WorkflowSbtValidation.Kind, target: Target, operation: SbtOperation,
    evidence: SbtCompletionEvidence, process: ProcessExecutionResult):
      Consequence[(WorkflowSbtValidation.Facts, Option[Vector[WorkflowSbtValidation.AdmissionCase]])] =
    evidence.admissionReport.filterNot(_ == SbtAdmissionTestReport.assess(process)) match {
      case Some(report) => _typed_facts_c(kind, target, evidence).flatMap { facts =>
        val rows = report.selected.map((suite, test) => WorkflowSbtValidation.AdmissionCase(suite, test))
        val retained = facts.copy(testScope = Some("admission"), admissionCases = Option.when(rows.nonEmpty)(rows))
        retained.validateC.map(_ => retained -> None)
      }
      case None => WorkflowSbtValidation.factsC(kind, SbtExecutionResult(target.sbt, operation, process)).map(facts =>
        facts -> WorkflowSbtValidation.reassessAdmission(facts, process).flatMap(_.admissionCases))
    }

  /** Open original bytes only for consumers that still require the process
    * capture, such as exact ADMISSION marker interpretation or compiler tools.
    */
  private[admission] def processResultC(core: ActionCall.Core,
    completion: ProcessExecutionCompletion[Context]): Consequence[ProcessExecutionResult] = {
    val id = completion.provenance.executionId
    def captureC(output: ProcessCompletionOutput, stream: ProcessExecutionStream): Consequence[ProcessExecutionCapture] = {
      val bytes = Vector.newBuilder[Byte]
      def read(offset: Long): Consequence[ProcessExecutionCapture] =
        if (offset == output.retainedBytes)
          Consequence.success(ProcessExecutionCapture(bytes.result(), output.byteCount, !output.complete))
        else {
          val count = (output.retainedBytes - offset).min(ProcessOutputRange.maximumBytes.toLong).toInt
          WorkflowManagedProcessExecution.readProcessOutputC(core, id, stream, offset, count).flatMap {
            case ProcessOutputRange.Bytes(chunk) if chunk.size == count =>
              bytes ++= chunk
              read(offset + count)
            case _ => Consequence.serviceUnavailable("Managed SBT output could not be read")
          }
        }
      if (output.retainedBytes >= 0 && output.retainedBytes <= WorkflowSbtCapture.maximumArtifactBytes)
        read(0L)
      else Consequence.serviceUnavailable("Managed SBT output exceeds the retained file limit")
    }
    for {
      stdout <- captureC(completion.stdout, ProcessExecutionStream.Stdout)
      stderr <- captureC(completion.stderr, ProcessExecutionStream.Stderr)
    } yield ProcessExecutionResult(completion.termination, stdout, stderr, completion.artifacts,
      completion.elapsedMillis, completion.provenance.programIdentity)
  }

  /** Largest combined output that is read again to extract or return diagnostics.
    * It equals the packaged output limit of one check.
    */
  val maximumDiagnosisBytes: Long = 16L * 1024 * 1024

  /** The same receipt with its stored output, for readers of the original lines.
    * A receipt without a managed record, or with a larger output, is unchanged.
    */
  private[admission] def withOutputC(core: ActionCall.Core,
    receipt: RepositorySyncNativeMergeValidation.Receipt): Consequence[RepositorySyncNativeMergeValidation.Receipt] =
    receipt.managedSbt.filter(ref => receipt.processObservation.isEmpty &&
      ref.stdoutBytes + ref.stderrBytes <= maximumDiagnosisBytes) match {
      case None => Consequence.success(receipt)
      case Some(ref) => WorkflowManagedProcessExecution.readSbtCompletionC(core, ref.intent).flatMap {
        case None => Consequence.success(receipt)
        case Some(observed) => processResultC(core, observed.completion).map(_with_process(receipt, _))
      }
    }

  private def _with_process(receipt: RepositorySyncNativeMergeValidation.Receipt,
    process: ProcessExecutionResult): RepositorySyncNativeMergeValidation.Receipt =
    receipt.copy(stdout = WorkflowSbtCapture.text(process.stdout).value,
      stderr = WorkflowSbtCapture.text(process.stderr).value, processObservation = Some(process))

  def receiptC(core: ActionCall.Core, kind: WorkflowSbtValidation.Kind, intent: Intent,
    observed: Observed, retainFailedSuites: Boolean = false,
    remainingTestsSelected: Boolean = false): Consequence[RepositorySyncNativeMergeValidation.Receipt] = for {
    admission <- if (intent.target.testScope == SbtTestScope.Admission)
      processResultC(core, observed.completion).map(Some(_)) else Consequence.success(Option.empty[ProcessExecutionResult])
    assessed <- admission.fold(_typed_facts_c(kind, intent.target, observed.evidence).map(
      _ -> Option.empty[Vector[WorkflowSbtValidation.AdmissionCase]]))(
      admissionFactsC(kind, intent.target, intent.operation, observed.evidence, _))
    (facts, reassessed) = assessed
    full = observed.evidence.fullReport.map(_.isRight)
    discovered = observed.evidence.discovery.collect {
      case SbtValidationDiscovery.Result.Available(build) => DiscoveryBuild.from(build)
    }
    base = reference(intent, observed.completion).copy(fullPassed = full, discoveryBuild = discovered,
      reassessedAdmission = reassessed)
    compact = RepositorySyncNativeMergeValidation.managedSbtReceipt(intent.ownerContext.check, facts, base)
    analyzed <- if (Set(WorkflowSbtValidation.Outcome.Failed, WorkflowSbtValidation.Outcome.Unverified)(facts.outcome) &&
        base.stdoutBytes + base.stderrBytes <= maximumDiagnosisBytes) for {
      process <- admission.map(Consequence.success).getOrElse(processResultC(core, observed.completion))
      detail = _with_process(compact, process)
      context = intent.ownerContext
      diagnosis = IncrementalSbtFailureDiagnosis.extract(detail, kind, context.sourceRevision.value.toString,
        GoalPhaseOrderedProgression.Snapshot(context.candidateHead.value, context.candidateTree.value), remainingTestsSelected)
      suites = if (retainFailedSuites && full.contains(false)) GoalPhaseReleaseFocusedTests.failedSuites(process) else None
    } yield compact.copy(managedSbt = Some(base.copy(diagnosis = Some(diagnosis), failedSuites = suites,
      multipleReportsClean = Option.when(facts.reason.contains("InvalidReport"))(
        TerminatedValidationContinuation.multipleReportsWithoutFailures(detail)),
      compilerFinding = DeterministicRepair.retainedCompilerFinding(detail, kind, diagnosis),
      lintFinding = ScalaLintRepair.retainedFinding(detail, kind),
      toolchainFailure = GoalPhaseToolchainValidationRecovery.observedFailure(process, kind,
        intent.target.testScope, diagnosis).map(_.toString))))
    else Consequence.success(compact)
    _ <- if (RepositorySyncNativeMergeValidation.storedProductOutputValid(analyzed)) Consequence.unit
      else _invalid_c[Unit]("result")
  } yield analyzed

  final case class OutputSlice(retainedBytes: Long, bytes: Vector[Byte])

  /** Read one completed stream of an already admitted validation receipt. */
  def readRangeC(core: ActionCall.Core, ref: Reference, stream: ProcessExecutionStream,
    offset: Long, length: Int): Consequence[OutputSlice] = {
    val retained = stream match {
      case ProcessExecutionStream.Stdout => ref.stdoutBytes
      case ProcessExecutionStream.Stderr => ref.stderrBytes
    }
    if (offset < 0L || offset > retained || length < 1 || length > ProcessOutputRange.maximumBytes)
      Consequence.argumentFormatError("outputRange", "offset at or before EOF and length from 1 to 1048576 bytes", "invalid")
    else if (!ref.stdoutComplete || !ref.stderrComplete)
      Consequence.serviceUnavailable("retained-output-partial")
    else WorkflowManagedProcessExecution.readProcessOutputC(core, ref.intent.executionId, stream, offset, length).flatMap {
      case ProcessOutputRange.Bytes(content) if content.size.toLong == math.min(length.toLong, retained - offset) =>
        Consequence.success(OutputSlice(retained, content))
      case ProcessOutputRange.Bytes(_) => Consequence.serviceUnavailable("retained-output-length-mismatch")
      case ProcessOutputRange.Unavailable(reason) => _range_unavailable_c(reason)
    }
  }

  private def _range_unavailable_c(reason: ProcessCompletionState[?]): Consequence[OutputSlice] = {
    val suffix = reason match {
      case ProcessCompletionState.Absent => "absent"
      case ProcessCompletionState.Unfinished => "unfinished"
      case ProcessCompletionState.Partial(_) => "partial"
      case ProcessCompletionState.Unconfirmed(_) => "unconfirmed"
      case ProcessCompletionState.Corrupt => "corrupt"
      case ProcessCompletionState.Mismatch => "mismatch"
      case ProcessCompletionState.Unreadable => "unreadable"
      case ProcessCompletionState.Completed(_) => "inconsistent"
    }
    Consequence.serviceUnavailable("retained-output-" + suffix)
  }

  def excerptC(core: ActionCall.Core, ref: Reference, range: ReviewCheckEvidence.Range): Consequence[Option[String]] = {
    val stdout = range.stream == "stdout"
    val stream = if (stdout) ProcessExecutionStream.Stdout else ProcessExecutionStream.Stderr
    val count = if (stdout) ref.stdoutBytes else ref.stderrBytes
    val complete = if (stdout) ref.stdoutComplete else ref.stderrComplete
    val bytes = new ByteArrayOutputStream
    val maximum = ReviewCheckEvidence.maximumExcerptBytes
    @scala.annotation.tailrec
    def at(offset: Long, first: Int, hasBytes: Boolean): Consequence[Option[String]] =
      if (first > range.lastLine || offset >= count || bytes.size() > maximum) {
        val enough = first > range.lastLine || (first == range.lastLine && hasBytes)
        Consequence.success(Option.when(enough && bytes.size() <= maximum)(bytes.toByteArray)
          .flatMap(b => scala.util.Try(UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString.replace("\r\n", "\n").stripSuffix("\n")).toOption))
      } else {
        val size = (count - offset).min(65536L).toInt
        readRangeC(core, ref, stream, offset, size) match {
          case Consequence.Success(slice) =>
            var line = first
            var currentHasBytes = hasBytes
            val iterator = slice.bytes.iterator
            while (iterator.hasNext && line <= range.lastLine && bytes.size() <= maximum) {
              val b = iterator.next()
              if (line >= range.firstLine) bytes.write(b)
              if (b == '\n'.toByte) {
                line += 1
                currentHasBytes = false
              } else currentHasBytes = true
            }
            at(offset + size, line, currentHasBytes)
          case Consequence.Failure(cause) => Consequence.Failure(cause)
        }
      }
    if (complete) at(0L, 1, false) else Consequence.success(None)
  }

  def diagnosticsC(core: ActionCall.Core, ref: Reference, maximumBytes: Int): Consequence[(String, String)] = {
    def _read_c_(stream: ProcessExecutionStream, count: Long): Consequence[String] =
      readRangeC(core, ref, stream, 0L, count.max(1L).toInt).flatMap(slice =>
        Consequence(UTF_8.newDecoder().decode(ByteBuffer.wrap(slice.bytes.toArray)).toString))
    if (ref.stdoutBytes + ref.stderrBytes > maximumBytes ||
        ref.stdoutBytes > ProcessOutputRange.maximumBytes || ref.stderrBytes > ProcessOutputRange.maximumBytes)
      Consequence.serviceUnavailable("Managed SBT diagnostics exceed the repair input limit")
    else for {
      stdout <- _read_c_(ProcessExecutionStream.Stdout, ref.stdoutBytes)
      stderr <- _read_c_(ProcessExecutionStream.Stderr, ref.stderrBytes)
    } yield stdout -> stderr
  }

  def observedC(intent: Intent, state: SbtCompletionState[Context]): Consequence[Option[Observed]] = {
    def observationC(completion: ProcessExecutionCompletion[Context]): Consequence[Option[Observed]] = state.sbt match {
      case Some(facts) if intent.matches(completion, facts) =>
        Consequence.success(Some(Observed(completion, facts.evidence)))
      case _ => Consequence.stateConflict("SBT completion crosses its original execution, candidate or check intent")
    }
    state.process match {
      case ProcessCompletionState.Completed(completion) => observationC(completion)
      case ProcessCompletionState.Partial(Some(completion)) => observationC(completion)
      case ProcessCompletionState.Absent | ProcessCompletionState.Unfinished => Consequence.success(None)
      case ProcessCompletionState.Partial(None) | ProcessCompletionState.Unconfirmed(_) =>
        Consequence.serviceUnavailable("SBT execution has no confirmed result for " + intent.executionId.value)
      case ProcessCompletionState.Corrupt | ProcessCompletionState.Mismatch | ProcessCompletionState.Unreadable =>
        Consequence.serviceUnavailable("SBT completion is " + state.process.toString.toLowerCase(java.util.Locale.ROOT) +
          " for " + intent.executionId.value)
    }
  }
}
