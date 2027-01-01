package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Json}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.Program
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.RuntimeConfig
import org.goldenport.cncf.processexecution.{ProcessExecutionResult, SbtTestScope}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.{WorkflowMechanicalTransition, WorkflowResultJsonV1}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceRecord, InstanceRevision}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeValidation as V
import GoalPhaseNativeProgramRepair as P

/** Same-candidate continuation after the Cozy launcher failed before Scala compilation.
  * @since   Dec. 14, 2026
  * @version Dec. 22, 2026
  */
private[admission] object GoalPhaseToolchainValidationRecovery {
  val causePrefix = "ordered-toolchain-validation-retry:"
  val setting = "textus.sm-workflow.goal-phase.retry-toolchain-validation"
  private val _cozy_failure = "[sbt-cozy] cozy delegate failed ("
  private val _cozy_recovery = "publish-or-select-the-exact-project-owned-Cozy-generator-coordinate"
  private val _cozy_class = "org/simplemodeling/SimpleModeler/generator/scala/model/ScalaModel$DocumentationMode"

  val metalsCause = "ordered-metals-preparation-validation:"

  /** Setup changes the shared primary sbt build. Every prior check in this
    * bounded route must have consumed that build, or still lack a receipt.
    */
  private[admission] def metalsPreparationScope(payload: V.Payload): Boolean =
    payload.metadata.isEmpty && payload.qualification.isEmpty && payload.dependency.isEmpty &&
      payload.dependencySource.isEmpty && payload.sourceConsumption.isEmpty && payload.lintRepairs.isEmpty &&
      payload.admissionReuse.isEmpty && payload.fixCheckResumption.isEmpty &&
      payload.selected.lift(payload.receipts.size - 1).exists(V.compilerEvidenceEligible) &&
      payload.selected.take(payload.receipts.size).forall(check =>
        check.native.isEmpty && check.dependency.isEmpty && !check.carLint)

  private final case class MetalsSelection(validation: Long, candidate: Long, setup: Long, check: String)
    derives Codec.AsObject

  private val _metals_codec = new WorkflowResultJsonV1.PayloadCodec[MetalsSelection] {
    val typeIdentity = "GoalPhaseMetalsPreparationValidationRetry"
    def encode(value: MetalsSelection): Json = value.asJson
    def decode(value: Json): Either[String, MetalsSelection] = value.as[MetalsSelection].left.map(_.message)
  }

  private def _metals_selection_c(from: InstanceRecord, state: O.State, candidate: GoalPhaseNativeCandidate.Saved,
    failed: V.Saved, setup: ScalaMetalsProcess.Saved): Consequence[(MetalsSelection, O.State)] = for {
    check <- ScalaMetalsProcess.fallbackCheck(failed.payload).map(Consequence.success)
      .getOrElse(F.invalid("Metals setup has no actual failed compiler check"))
    attempt = setup.value
    _ <- if (from == setup.record && from.suspension.isEmpty && from.identity == candidate.record.identity &&
        from.identity == failed.record.identity && failed.record.revision.value < from.revision.value &&
        attempt.session == from.identity.value && attempt.step == failed.payload.step &&
        attempt.candidate == failed.payload.candidate.tree && candidate.payload.candidate.contains(failed.payload.candidate) &&
        attempt.validationReference == failed.record.revision.value.toString + ":" + check &&
        attempt.discovery.exists(d => d.validationRequest == GoalPhaseCompilePackage.validationSource(
          from.identity.value, failed.payload).identity) &&
        metalsPreparationScope(failed.payload) && ScalaMetalsProcess.preparedBuild(attempt))
      Consequence.unit else F.invalid("Metals preparation retry crosses its saved primary compiler check or candidate")
    inputs <- attempt.discovery.zip(attempt.preparation).map { (discovery, preparation) =>
      Consequence.success(O.PreparedValidationInputs(discovery.workspace, preparation.inputs, failed.payload.selected))
    }.getOrElse(F.invalid("Metals preparation has no saved primary build input observation"))
    next <- state.resumeReservedCheckValidationC(failed.payload.candidate, failed.payload.step, check, Some(inputs))
  } yield MetalsSelection(failed.record.revision.value, candidate.record.revision.value, setup.record.revision.value, check) -> next

  private def _metals_reference(from: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(from.identity.value + ":" + metalsCause + from.revision.value, "1")

  def appendMetalsC(source: F.Session, d: F.Declaration, core: ActionCall.Core, from: InstanceRecord, state: O.State,
    candidate: GoalPhaseNativeCandidate.Saved, failed: V.Saved, setup: ScalaMetalsProcess.Saved,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencies: GoalPhaseNativeWorkContinuation.DependencyChain): Consequence[InstanceRecord] = for {
    _ <- if (source.current == from) Consequence.unit else F.invalid("Metals preparation has a successor")
    _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
    resolved <- _metals_selection_c(from, state, candidate, failed, setup)
    (selection, next) = resolved
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits(state.stage.toString, "toolchain-validation-retry", "Validation"))
      Consequence.unit else F.invalid("Metals preparation crosses the original repair frontier")
    originalRevision <- failed.payload.sourceRevision.toLongOption.map(Consequence.success)
      .getOrElse(F.invalid("Metals preparation has no original validation source"))
    original <- GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(originalRevision))
    _ <- V.preconditionsC(source, d, core, candidate, next, Some(original),
      documentPolicy, recordingPaths, Some(dependencies))
    checks <- V.selectedChecksC(d, state.plan, Some(failed.payload.step), stepFixCheckSuppression = state.stepFixCheckSuppression)
    _ <- if (checks == failed.payload.selected) Consequence.unit
      else F.invalid("Metals preparation must retain its original registered check selection")
    adapter <- source.storage.bindMechanicalC(F.advanceOperation, _metals_codec)
    result <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _metals_reference(from),
      from, from.revision, F.history(from, "phase.Validation", metalsCause + from.revision.value),
      TypedValue(_metals_codec.typeIdentity, selection)),
      ConsequenceT.pure[[X] =>> Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield result.receipt.next

  def retainedMetalsC(source: F.Session, core: ActionCall.Core, from: InstanceRecord, state: O.State,
    candidate: GoalPhaseNativeCandidate.Saved, failed: V.Saved,
    setup: ScalaMetalsProcess.Saved): Consequence[(InstanceRecord, O.State)] = for {
    resolved <- _metals_selection_c(from, state, candidate, failed, setup)
    (selection, next) = resolved
    adapter <- source.storage.bindMechanicalC(F.advanceOperation, _metals_codec)
    result <- adapter.loadRetainedC(_metals_reference(from))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Retained Metals validation retry is absent")))
    _ <- if (result.receipt.current == from && result.receipt.payload.value == selection)
      Consequence.unit else F.invalid("Metals validation retry crosses the retained preparation")
    record <- GoalPhaseNativeHistory.completionC(source.current, from,
      ContextReference(metalsCause + from.revision.value, "1"), O.Stage.Validation.toString)
    _ <- if (result.receipt.next == record) Consequence.unit
      else F.invalid("Retained Metals preparation has no matching Validation successor")
  } yield record -> next

  enum Failure(val message: String) {
    case GeneratorLinkage extends Failure("Cozy failed to load a generator class before Scala compilation.")
    case MissingBuildTask extends Failure("SBT rejected the registered task before running the selected check.")
  }

  def generatorLinkageFailure(stdout: String, stderr: String): Boolean = {
    val output = stdout + "\n" + stderr
    output.contains(_cozy_failure) && output.contains(_cozy_recovery) &&
      (output.contains(_cozy_class) || output.contains("NoClassDefFoundError") ||
        output.contains("ClassNotFoundException") || output.contains("NoSuchMethodError") ||
        output.contains("NoSuchFieldError"))
  }

  private def _sbt_task(kind: WorkflowSbtValidation.Kind, scope: SbtTestScope): String = kind match {
    case WorkflowSbtValidation.Kind.Compile => "compile"
    case WorkflowSbtValidation.Kind.TestCompile => "compile"
    case WorkflowSbtValidation.Kind.Test if scope == SbtTestScope.Admission => "testAdmission"
    case WorkflowSbtValidation.Kind.Test => "test"
    case WorkflowSbtValidation.Kind.TestOnly => "testOnly"
    case WorkflowSbtValidation.Kind.FixCheck => "fixCheck"
  }

  def missingBuildTask(output: String, task: String): Boolean = {
    val lines = output.linesIterator.map(_.trim.stripPrefix("[error] ")).toVector
    def _diagnostic_(prefix: String) = lines.exists(line => line == prefix + task || line.startsWith(prefix + task + " ("))
    _diagnostic_("Not a valid command: ") && _diagnostic_("Not a valid key: ") && lines.contains(task)
  }

  def failure(payload: V.Payload): Option[Failure] = for {
    _ <- Option.when(V.repairable(payload))(())
    check <- payload.selected.lift(payload.receipts.size - 1).filter(c => c.dependency.isEmpty && !c.carLint && c.native.isEmpty)
    receipt = payload.receipts.last
    cause <- receipt.managedSbt match {
      case Some(reference) => reference.toolchainFailure.flatMap(name => Failure.values.find(_.toString == name))
      case None => receipt.processObservation.flatMap(observedFailure(_, check.kind, check.effectiveTestScope,
        IncrementalSbtFailureDiagnosis.extract(receipt, check.kind, payload.sourceRevision, payload.candidate)))
    }
  } yield cause

  /** Classify complete output once, while the original capture is available. */
  def observedFailure(process: ProcessExecutionResult, kind: WorkflowSbtValidation.Kind, scope: SbtTestScope,
    diagnosis: IncrementalSbtFailureDiagnosis.View): Option[Failure] = for {
    _ <- Option.when(diagnosis.omittedGroups == 0 && !diagnosis.groups.exists(group => group.kind == "compiler-error" || group.kind.startsWith("test-") || group.kind == "suite-abort"))(())
    stdout = WorkflowSbtCapture.text(process.stdout)
    stderr = WorkflowSbtCapture.text(process.stderr)
    if stdout.textStatus == "complete" && stderr.textStatus == "complete"
    cause <- Option.when(kind == WorkflowSbtValidation.Kind.Compile && generatorLinkageFailure(stdout.value, stderr.value))(
      Failure.GeneratorLinkage).orElse(Option.when(missingBuildTask(stdout.value + "\n" + stderr.value, _sbt_task(kind, scope)))(Failure.MissingBuildTask))
  } yield cause

  def failed(payload: V.Payload): Boolean = failure(payload).nonEmpty

  // The included provider can return only a proposal. Local edit authority belongs
  // to the separate File or Claude slots, whose histories must be absent here.
  def boundedProposalOnly(progress: P.Progress): Boolean =
    progress.attempt.binding.kind == P.kind &&
      progress.material.followupSlotsVersion.exists(Set(3, 5, 6, 7)) &&
      progress.attempt.binding.requestSuffix.isEmpty &&
      progress.attempt.outcome.exists(outcome => outcome.status == "uncertain" &&
        outcome.reason == "provider-result-unconfirmed" && outcome.result.isEmpty) &&
      progress.application.isEmpty && progress.followup.isEmpty && progress.units.isEmpty &&
      progress.providerBindings == Vector(progress.attempt.binding) && progress.pendingSlot.isEmpty &&
      progress.claude.isEmpty && progress.groupedClaude.isEmpty

  final case class Selection(failureRevision: Long, candidateRevision: Long, providerRevision: Option[Long])
    derives Codec.AsObject

  private val _codec = new WorkflowResultJsonV1.PayloadCodec[Selection] {
    val typeIdentity = "GoalPhaseToolchainValidationRetry"
    def encode(value: Selection): Json = value.asJson
    def decode(value: Json): Either[String, Selection] = value.as[Selection].left.map(_.message)
  }

  def authorization(failed: V.Saved): String =
    failed.record.identity.value + "@" + failed.record.revision.value

  def selected(core: ActionCall.Core, failed: V.Saved): Boolean =
    core.component.flatMap(_.subsystem).flatMap(subsystem =>
      RuntimeConfig.getString(subsystem.configuration, setting)).contains(authorization(failed))

  private def _selection(candidate: GoalPhaseNativeCandidate.Saved,
      failure: V.Saved, progress: Option[P.Progress]): Selection =
    Selection(failure.record.revision.value, candidate.record.revision.value,
      progress.map(_.attempt.record.revision.value))

  private def _state_c(from: InstanceRecord, state: O.State, candidate: GoalPhaseNativeCandidate.Saved,
      failure: V.Saved, progress: Option[P.Progress]): Consequence[O.State] = for {
    _ <- if (from.suspension.isEmpty && candidate.record.identity == from.identity && failure.record.identity == from.identity &&
        failed(failure.payload) && failure.payload.qualification.isEmpty && failure.payload.metadata.isEmpty &&
        failure.payload.lintRepairs.isEmpty &&
        failure.payload.dependency.isEmpty && failure.payload.dependencySource.isEmpty &&
        failure.payload.sourceConsumption.isEmpty && failure.payload.admissionReuse.isEmpty &&
        failure.payload.fixCheckResumption.isEmpty && candidate.payload.candidate.contains(failure.payload.candidate) &&
        candidate.payload.step == failure.payload.step && progress.fold(from == failure.record)(p =>
          boundedProposalOnly(p) && p.attempt.record == from &&
            p.material.candidateRevision == candidate.record.revision.value && p.material.validationRevision == failure.record.revision.value))
      Consequence.unit else F.invalid("Toolchain retry requires the original failed check and no unresolved local effect")
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits(state.stage.toString, "toolchain-validation-retry", "Validation"))
      Consequence.unit else F.invalid("Toolchain retry crosses the original validation frontier")
    next <- state.resumeToolchainValidationC(failure.payload.candidate, failure.payload.step)
  } yield next

  private def _reference(from: InstanceRecord, failure: V.Saved): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(from.identity.value + ":" + causePrefix +
      failure.record.revision.value, "1")

  private def _history(from: InstanceRecord, failure: V.Saved) =
    F.history(from, "phase.Validation", causePrefix + failure.record.revision.value)

  def appendC(source: F.Session, d: F.Declaration, core: ActionCall.Core, from: InstanceRecord, state: O.State,
      candidate: GoalPhaseNativeCandidate.Saved, failure: V.Saved, progress: Option[P.Progress],
      documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
      dependencies: GoalPhaseNativeWorkContinuation.DependencyChain): Consequence[InstanceRecord] = for {
    _ <- if (source.current == from && selected(core, failure)) Consequence.unit
      else F.invalid("Toolchain retry requires explicit selection of the current failure")
    _ <- GoalPhaseParticipantAdmission.admitC(source.participantIdentity, core.executionContext)
    next <- _state_c(from, state, candidate, failure, progress)
    _ <- progress.fold(Consequence.unit)(value => P.currentC(d, core, value.material, Vector.empty))
    revision <- failure.payload.sourceRevision.toLongOption.map(Consequence.success)
      .getOrElse(F.invalid("Toolchain retry has no original validation source"))
    original <- GoalPhaseNativeHistory.prefixC(source.current, InstanceRevision(revision))
    _ <- V.preconditionsC(source, d, core, candidate, next, Some(original),
      documentPolicy, recordingPaths, Some(dependencies))
    checks <- V.selectedChecksC(d, state.plan, Some(failure.payload.step),
      stepFixCheckSuppression = state.stepFixCheckSuppression)
    _ <- if (checks == failure.payload.selected) Consequence.unit
      else F.invalid("Toolchain retry must keep the registered Plan checks")
    adapter <- source.storage.bindMechanicalC(F.advanceOperation, _codec)
    result <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(from, failure),
      from, from.revision, _history(from, failure), TypedValue(_codec.typeIdentity, _selection(candidate, failure, progress))),
      ConsequenceT.pure[[X] =>> Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield result.receipt.next

  def retainedC(source: F.Session, core: ActionCall.Core, from: InstanceRecord, state: O.State,
      candidate: GoalPhaseNativeCandidate.Saved, failure: V.Saved,
      progress: Option[P.Progress]): Consequence[(InstanceRecord, O.State)] = for {
    next <- _state_c(from, state, candidate, failure, progress)
    adapter <- source.storage.bindMechanicalC(F.advanceOperation, _codec)
    result <- adapter.loadRetainedC(_reference(from, failure))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Toolchain retry has no retained selection")))
    _ <- if (result.receipt.current == from && result.receipt.payload.value == _selection(candidate, failure, progress))
      Consequence.unit else F.invalid("Toolchain retry crosses its retained candidate or provider result")
    actual <- GoalPhaseNativeHistory.completionC(source.current, from,
      ContextReference(_history(from, failure).causation.value, "1"), O.Stage.Validation.toString)
    _ <- if (result.receipt.next == actual) Consequence.unit
      else F.invalid("Toolchain retry has no matching Validation successor")
  } yield actual -> next
}
