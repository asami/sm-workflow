package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{ProcessExecutionTermination,
  SbtTestReassessment, SbtTestSelectionFailure, SbtTestSelectionResult}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeValidation as V
import GoalPhaseRuntimeRepairControl as R
import GoalPhaseDependencySourceRevision as D
import WorkflowSbtValidation as S
import RepositorySyncNativeMergeValidation as M

/** Append-only ordinary repair for a genuinely ended selected Step test check
  * whose complete native report was unverified. Historical validation
  * remains failed and unverified. No old process is replayed or reclassified.
  * @since   Oct. 26, 2026
  *  version Oct. 27, 2026
  *  version Nov.  9, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseStepTestReportRepair {
  val schema = "sm-workflow.step-test-report-repair.v1"
  val causation = "ordered-step-test-report-repair:admitted"
  val budgetCausation = "ordered-step-test-report-repair:budget"
  val correctionContract = "sm-workflow.metadata-selected-single-sbt-run.v1"
  private val _namespace = ":ordered-step-test-report-repair:"

  def validReference(value: ContextReference): Boolean = value != null && value.revision == "1" &&
    _text(value.identity) && !value.identity.exists(_.isControl) && {
      val parts = value.identity.split(java.util.regex.Pattern.quote(_namespace), -1)
      parts.length == 2 && parts(0).nonEmpty && _revision(parts(1))
    }

  private[admission] final class Source private[GoalPhaseStepTestReportRepair](
    val from: InstanceRecord, val controller: O.State,
    val candidate: GoalPhaseNativeCandidate.Saved, val validation: V.Saved,
    val reportReason: String, val directive: O.RepairDirective, val nativeSource: Json) {
    def exhausted: Boolean = controller.repairs == controller.effectiveRepairLimit
    def causationValue: String = if (exhausted) budgetCausation else causation
    def targetStage: String = if (exhausted) "Decision" else "Repair"
    def reference: WorkflowMechanicalTransition.Reference =
      WorkflowMechanicalTransition.Reference(from.identity.value + _namespace + from.revision.value, "1")
  }

  /** Only the continuation owner's native Cursor supplies these values. Ordinary
    * ineligibility selects no admission; contradictory claimed native facts fail.
    */
  private[admission] def selectC(from: InstanceRecord, controller: O.State,
    candidate: Option[GoalPhaseNativeCandidate.Saved], validation: Option[V.Saved],
    requiredchecks: Vector[V.Check],
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None): Consequence[Option[Source]] = for {
    _ <- _check(from != null && controller != null && candidate != null && validation != null &&
      requiredchecks != null && requiredchecks.forall(_ != null) && dependencyChain != null && dependencyChain.forall(_ != null) &&
      candidate.forall(c => c != null && c.record != null && c.payload != null) &&
      validation.forall(v => v != null && v.record != null && v.payload != null),
      "source contains null native material")
    selected <- if (controller.stage != O.Stage.Decision ||
        !controller.decisionSource.contains(O.Stage.Validation) || controller.documentDecision ||
        !controller.repairControl.exists(_.policy == R.version) || controller.pendingRepair.nonEmpty ||
        controller.closureIntent.nonEmpty || controller.reviewEvidence.nonEmpty ||
        controller.phaseReviewedCandidate.nonEmpty || controller.releaseCommit.nonEmpty ||
        controller.repositoryReceipt.nonEmpty || controller.cursor >= controller.plan.steps.size ||
        controller.completed.map(_.step) != controller.plan.steps.take(controller.cursor).map(_.identity) ||
        !controller.completed.forall(O.validStepAcceptance) || controller.generation == Long.MaxValue ||
        controller.effectiveRepairLimit <= 0 || controller.repairs > controller.effectiveRepairLimit)
      Consequence.success(Option.empty[Source])
    else if (!validation.exists(v => reportRepairFailureValid(v.payload))) Consequence.success(Option.empty[Source])
    else for {
      _ <- from.validateC
      _ <- _check(from.lifecycle == Lifecycle.Active && from.suspension.isEmpty &&
        from.currentProgression.contains(ProgressionReference("phase.Decision")) &&
        candidate.nonEmpty && validation.nonEmpty && controller.candidate.nonEmpty,
        "source has no exact unsuspended native Step Decision candidate and validation")
      actualcandidate = candidate.get
      actualvalidation = validation.get
      reason <- _report_reason(actualvalidation.payload).map(Consequence.success)
        .getOrElse(F.invalid("Step test report repair source has no supported terminal report failure"))
      _ <- _check(_candidate_valid(actualcandidate.payload) && _roundtrip_candidate(actualcandidate.payload) &&
        _revision(actualvalidation.payload.sourceRevision) && _roundtrip_validation(actualvalidation.payload),
        "source has no complete codec-proven candidate and validation")
      candidateprefix <- GoalPhaseNativeHistory.prefixC(from, actualcandidate.record.revision)
      validationprefix <- GoalPhaseNativeHistory.prefixC(from, actualvalidation.record.revision)
      candidatesource <- GoalPhaseNativeHistory.prefixC(from, InstanceRevision(actualcandidate.payload.sourceRevision.toLong))
      validationsource <- GoalPhaseNativeHistory.prefixC(from, InstanceRevision(actualvalidation.payload.sourceRevision.toLong))
      _ <- _check(candidateprefix == actualcandidate.record && validationprefix == actualvalidation.record &&
        validationprefix == from && candidatesource.currentProgression.contains(ProgressionReference("phase.InspectCandidate")) &&
        candidateprefix.currentProgression.contains(ProgressionReference("phase.Validation")) &&
        validationsource.currentProgression.contains(ProgressionReference("phase.Validation")) &&
        candidatesource.revision.value < candidateprefix.revision.value &&
        candidateprefix.revision.value <= validationsource.revision.value &&
        validationsource.revision.value < validationprefix.revision.value,
        "candidate or validation is not the exact current same-Session historical prefix")
      _ <- _check(actualcandidate.payload.step == controller.plan.steps(controller.cursor).identity &&
        actualvalidation.payload.step == actualcandidate.payload.step &&
        actualcandidate.payload.candidate == controller.candidate &&
        actualcandidate.payload.candidate.contains(actualvalidation.payload.candidate) &&
        controller.decision.contains("Selected native checks failed: " + _checks_reference(actualvalidation)),
        "Decision changes its original candidate, Step or failed receipt identity")
      _ <- _check(_managed_report_reference(actualvalidation.payload).forall(_.intent.ownerContext.session == from.identity),
        "managed test report completion crosses its original Session")
      _ <- _dependency_source_c(from, controller, actualcandidate.payload, actualvalidation.payload, requiredchecks, dependencyChain)
      _ <- _coverage_c(controller.stepValidationChecks, requiredchecks, actualvalidation.payload)
      directive = _directive(actualvalidation.payload, reason)
      _ <- controller.continueStepTestReportRepairC(_checks_reference(actualvalidation), directive)
      encoded <- WorkflowInstanceRecordJsonV1.encodeC(from)
      native <- io.circe.parser.parse(encoded).fold(e => F.invalid(e.getMessage), Consequence.success)
    } yield Some(new Source(from, controller, actualcandidate, actualvalidation, reason.toString, directive, native))
  } yield selected

  final case class FrozenDependencyBranch(contract: String, binding: ContextReference,
    captureSourceRevision: String, selected: Vector[V.Check])
  object FrozenDependencyBranch {
    given Encoder[FrozenDependencyBranch] = deriveEncoder
    private val _decoder: Decoder[FrozenDependencyBranch] = deriveDecoder
    given Decoder[FrozenDependencyBranch] = Decoder.instance(cursor => _decoder(cursor).flatMap(value =>
      if (value.contract == "primary-invalid-report-before-frozen-dependency.v1" &&
          value.binding != null && _text(value.binding.identity) && _revision(value.binding.revision) &&
          _revision(value.captureSourceRevision) && value.selected != null && value.selected.nonEmpty &&
          cursor.value == value.asJson) Right(value)
      else Left(DecodingFailure("Frozen dependency branch requires its exact closed contract", cursor.history))))
  }

  final case class Payload(sourceRevision: String, plan: ContextReference,
    candidateSourceRevision: String, candidateReference: ContextReference, candidate: O.Snapshot,
    validationSourceRevision: String, validationReference: ContextReference,
    policy: String, selectedLimit: Int, effectiveLimit: Int,
    generation: Long, automaticCount: Int, ordinaryCount: Int, directive: O.RepairDirective, step: String, correctionContract: String,
    nativeSource: Json, originalCandidate: Json, originalValidation: Json,
    frozenDependencyBranch: Option[FrozenDependencyBranch] = None)
  object Payload {
    given Encoder[Payload] = deriveEncoder[Payload].mapJson(_.mapObject(_.filter {
      case ("frozenDependencyBranch", value) => !value.isNull
      case _ => true
    }))
    private val _decoder: Decoder[Payload] = deriveDecoder
    given Decoder[Payload] = Decoder.instance { cursor =>
      _decoder.tryDecode(cursor).flatMap { value =>
        if (_payload_valid(value) && cursor.value == value.asJson) Right(value)
        else Left(DecodingFailure("Step test report repair requires exact closed non-null payload fields", cursor.history))
      }
    }
  }
  private[admission] val codec = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "GoalPhaseStepTestReportRepairReceipt"
    def encode(value: Payload): Json = Json.obj("schemaVersion" -> Json.fromString(schema), "payload" -> value.asJson)
    def decode(value: Json): Either[String, Payload] = for {
      wire <- Option(value).toRight("Step test report repair is absent")
      _ <- Either.cond(wire.asObject.exists(_.keys.toSet == Set("schemaVersion", "payload")), (),
        "Step test report repair envelope fields differ")
      version <- wire.hcursor.get[String]("schemaVersion").left.map(_.message)
      _ <- Either.cond(version == schema, (), "Step test report repair schema differs")
      payload <- wire.hcursor.get[Payload]("payload").left.map(_.message)
    } yield payload
  }
  private[admission] final case class Saved(record: InstanceRecord, payload: Payload, controller: O.State) {
    def reference: ContextReference = ContextReference(record.identity.value + _namespace + payload.sourceRevision, "1")
  }

  private[admission] def payload(source: Source): Payload = Payload(source.from.revision.value.toString,
    ContextReference(source.controller.plan.identity, source.controller.plan.revision),
    source.candidate.payload.sourceRevision,
    ContextReference(source.from.identity.value + ":ordered-candidate:" + source.candidate.payload.sourceRevision + ":candidate", "1"),
    source.validation.payload.candidate, source.validation.payload.sourceRevision,
    ContextReference(_checks_reference(source.validation), "1"), source.controller.repairControl.get.policy,
    source.controller.selectedRepairLimit, source.controller.effectiveRepairLimit,
    source.controller.generation, source.controller.repairs, source.controller.ordinaryRepairs, source.directive, source.validation.payload.step, correctionContract,
    source.nativeSource, GoalPhaseNativeCandidate.codec.encode(source.candidate.payload), V.codec.encode(source.validation.payload),
    _frozen_branch(source.validation.payload))

  private[admission] def admittedStateC(source: Source, value: Payload): Consequence[O.State] = for {
    _ <- _check(source != null && _payload_valid(value) && value == payload(source),
      "admission changes its actual failed source, policy, counters or directive")
    state <- source.controller.continueStepTestReportRepairC(value.validationReference.identity, value.directive)
  } yield state

  private[admission] def successorC(from: InstanceRecord, saved: InstanceRecord,
    exhausted: Boolean = false): Consequence[Unit] = for {
    _ <- _check(from != null && saved != null && from.lifecycle == Lifecycle.Active && from.suspension.isEmpty &&
      from.currentProgression.contains(ProgressionReference("phase.Decision")), "admission has no actual Decision predecessor")
    _ <- from.validateC
    _ <- saved.validateC
    stage = if (exhausted) "Decision" else "Repair"
    _ <- _relation_c(exhausted, stage)
    expected <- from.appendC(from.revision, F.history(from, "phase." + stage,
      if (exhausted) budgetCausation else causation))
    _ <- _check(expected == saved, "admission is not the canonical adjacent Step report repair successor")
  } yield ()

  private[admission] def retainedC(session: F.Session, core: ActionCall.Core, source: Source): Consequence[Option[Saved]] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    saved <- _retained_c(session, core, source, adapter)
  } yield saved

  private def _retained_c(session: F.Session, core: ActionCall.Core, source: Source,
    adapter: WorkflowManagedMechanicalTransition[Payload]): Consequence[Option[Saved]] = for {
    retained <- adapter.loadRetainedC(source.reference)(using core.executionContext)
    saved <- retained match {
      case None => Consequence.success(Option.empty[Saved])
      case Some(value) => for {
        sourceprefix <- GoalPhaseNativeHistory.prefixC(session.current, source.from.revision)
        prefix <- GoalPhaseNativeHistory.prefixC(session.current, value.receipt.next.revision)
        _ <- _check(sourceprefix == source.from && prefix == value.receipt.next,
          "retained admission changes its actual full native source or result prefix")
        _ <- successorC(source.from, prefix, source.exhausted)
        state <- admittedStateC(source, value.receipt.payload.value)
      } yield Some(Saved(prefix, value.receipt.payload.value, state))
    }
  } yield saved

  private[admission] def advanceC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    source: Source): Consequence[Saved] = for {
    _ <- _check(session.current == source.from, "fresh admission omits later actual native history")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    retained <- _retained_c(session, core, source, adapter)
    saved <- retained match {
      case Some(value) => Consequence.success(value)
      case None => for {
        _ <- _verify_managed_report_c(core, source.validation.payload)
        value <- Consequence.success(payload(source))
        state <- admittedStateC(source, value)
        _ <- _relation_c(source.exhausted, source.targetStage)
        actual <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, source.reference,
          source.from, source.from.revision, F.history(source.from, "phase." + source.targetStage, source.causationValue),
          TypedValue(codec.typeIdentity, value)),
          ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
        _ <- successorC(source.from, actual.receipt.next, source.exhausted)
        _ <- _check(actual.receipt.payload.value == value, "fresh admission changes its exact generated payload")
      } yield Saved(actual.receipt.next, value, state)
    }
  } yield saved

  /** Native typed facts only. This does not parse console text, verify tests,
    * grant execution, or make absence of a claim into nonexecution evidence.
    */
  private[admission] def terminalFailureValid(value: V.Payload): Boolean =
    _terminated_report_valid(value) && value.dependency.isEmpty && value.dependencySource.isEmpty &&
      value.sourceConsumption.isEmpty && value.selected.forall(_.dependency.isEmpty)

  /** Distinct retained-source branch only: the failed primary report precedes
    * every selected dependency check. A capture is historical context, never
    * evidence that dependency work passed or that external effects did not run.
    */
  private[admission] def frozenDependencyFailureValid(value: V.Payload): Boolean =
    _terminated_report_valid(value) && value.dependencySource.isEmpty && value.sourceConsumption.isEmpty && value.dependency.exists { capture =>
      val primary = value.selected.takeWhile(_.dependency.isEmpty)
      val dependent = capture.admission.binding.checks.map(_.copy(dependency = Some(capture.admission.binding.identity)))
      GoalPhaseDependencyValidation.captureValid(capture) && primary.nonEmpty &&
        value.receipts.size <= primary.size && value.selected == primary ++ dependent
    }

  private[admission] def reportRepairFailureValid(value: V.Payload): Boolean =
    terminalFailureValid(value) || frozenDependencyFailureValid(value) || sourceConsumptionFailureValid(value)

  /** Shape only. Actual route authority must come from the continuation's
    * private-constructor chain, never from these decodable source fields. */
  private[admission] def sourceConsumptionFailureValid(value: V.Payload): Boolean =
    _terminated_report_valid(value) && value.sourceConsumption.nonEmpty &&
      value.dependencySource.forall(D.captureValid) &&
      value.receipts.size <= value.selected.takeWhile(_.dependency.isEmpty).size

  private def _terminated_report_valid(value: V.Payload): Boolean =
    _roundtrip_validation(value) && value.outcome.contains("failed") &&
      value.stopped.isEmpty && value.admissionFailures.isEmpty && value.uncertainties.isEmpty &&
      value.newAttempts.isEmpty && value.dependencyExecutions.isEmpty && value.assessment.isEmpty && value.receipts.nonEmpty &&
      value.receipts.size <= value.selected.size &&
      V.successful(value.receipts.dropRight(1), value.selected) &&
      value.receipts.dropRight(1).forall(receipt => receipt.sbt.forall(facts =>
        receipt.managedSbt.exists(ref => ref.stdoutComplete && ref.stderrComplete) ||
          _complete_inline_report(receipt, facts))) && _report_reason(value).nonEmpty

  private def _complete_inline_report(receipt: M.Receipt, facts: S.Facts): Boolean =
    receipt.processObservation.exists(process => WorkflowSbtCapture.valid(process, facts) &&
      WorkflowSbtCapture.text(process.stdout).textStatus == "complete" &&
      WorkflowSbtCapture.text(process.stderr).textStatus == "complete")

  private def _last_report(value: V.Payload): Option[(V.Check, M.Receipt, S.Facts)] = for {
    check <- value.selected.lift(value.receipts.size - 1).filter(_.dependency.isEmpty)
    receipt <- value.receipts.lastOption.filter(r => r.identity == check.identity &&
      r.termination == "exited" && r.exitCode.contains(0))
    facts <- receipt.sbt.filter(f => f.kind == check.kind && f.valid && f.outcome == S.Outcome.Unverified)
  } yield (check, receipt, facts)

  private def _legacy_complete_report(receipt: M.Receipt, facts: S.Facts): Boolean =
    receipt.managedSbt.exists(ref => ref.stdoutComplete && ref.stderrComplete &&
      (facts.outcome == S.Outcome.Succeeded || ref.diagnosis.exists(_.sources.forall(_.textStatus == "complete")))) ||
      _complete_inline_report(receipt, facts)

  /** Preserve the original v1 proof even when an old managed archive is no longer readable. */
  private def _legacy_report_reason(value: V.Payload): Option[SbtTestSelectionFailure] = for {
    report <- _last_report(value)
    (check, receipt, facts) = report
    if check.kind == S.Kind.TestOnly
    reason <- Vector(SbtTestSelectionFailure.InvalidReport, SbtTestSelectionFailure.SuiteMismatch,
      SbtTestSelectionFailure.ZeroTests).find(reason => facts.reason.contains(reason.toString))
    if _legacy_complete_report(receipt, facts) &&
      value.receipts.dropRight(1).forall(r => r.sbt.exists(_legacy_complete_report(r, _)))
    if reason != SbtTestSelectionFailure.ZeroTests ||
      ordinaryZeroTestReference(value).nonEmpty || _zero_test_program(value).nonEmpty
  } yield reason

  private def _report_reason(value: V.Payload): Option[SbtTestSelectionFailure] =
    _legacy_report_reason(value).orElse(_last_report(value).flatMap { case (check, receipt, facts) =>
      S.testReportFailure(facts).filter(_ => _new_managed_report_reference(value, check, receipt).nonEmpty)
    })

  private def _managed_report_reference(value: V.Payload): Option[WorkflowSbtCompletion.Reference] =
    _legacy_report_reason(value) match {
      case Some(SbtTestSelectionFailure.ZeroTests) => ordinaryZeroTestReference(value)
      case Some(_) => None
      case None => _last_report(value).flatMap { case (check, receipt, facts) =>
        S.testReportFailure(facts).flatMap(_ => _new_managed_report_reference(value, check, receipt))
      }
    }

  /** The owning native validation replay already binds the selected position and the actual attempt ordinal. */
  private def _new_managed_report_reference(value: V.Payload, check: V.Check, receipt: M.Receipt):
      Option[WorkflowSbtCompletion.Reference] =
    if (check.native.isEmpty && !check.carLint && value.dependency.isEmpty && value.dependencySource.isEmpty &&
        value.sourceConsumption.isEmpty && value.reviewFollowupFailure.isEmpty && value.sbtIntent.isEmpty &&
        value.admissionReuse.isEmpty && value.fixCheckResumption.isEmpty && value.qualification.forall(q =>
          !GoalPhaseReviewFollowup.applies(q.target) && !GoalPhaseReviewTestReselection.applies(q.target) &&
            q.target.required.contains(check)))
      _bound_report_reference(value, check, receipt)
    else None

  private def _bound_report_reference(value: V.Payload, check: V.Check, receipt: M.Receipt):
      Option[WorkflowSbtCompletion.Reference] = for {
    ref <- receipt.managedSbt.filter(r => r.valid && _text(r.program) && !r.program.exists(_.isControl) &&
      r.termination == "exited" && r.exitCode.contains(0) && r.stdoutComplete && r.stderrComplete)
    intent = ref.intent
    target = intent.target
    context = intent.ownerContext
    if intent.operation == WorkflowManagedProcessExecution.validationOperation(check.kind) &&
      target.workspace.value == check.workspaceIdentity && target.testScope == check.effectiveTestScope &&
      target.testOnlySuites == check.testOnlySuites && !target.discovery && target.batch.isEmpty &&
      context.attempt >= 0 && context.step.contains(value.step) &&
      context.sourceRevision.value.toString == value.sourceRevision &&
      context.candidateHead.value == value.candidate.head && context.candidateTree.value == value.candidate.tree &&
      context.check == check.identity
  } yield ref

  /** Select the compact receipt without loading process evidence during replay. */
  private[admission] def ordinaryZeroTestReference(value: V.Payload): Option[WorkflowSbtCompletion.Reference] = for {
    payload <- Option(value).filter(v => v.qualification.isEmpty && v.dependency.isEmpty &&
      v.dependencySource.isEmpty && v.sourceConsumption.isEmpty && v.reviewFollowupFailure.isEmpty &&
      v.outcome.contains("failed") && v.sbtIntent.isEmpty && v.newAttempts.isEmpty && v.stopped.isEmpty &&
      v.admissionFailures.isEmpty && v.uncertainties.isEmpty)
    report <- _last_report(payload)
    (check, receipt, facts) = report
    if facts.reason.contains(SbtTestSelectionFailure.ZeroTests.toString) && check.kind == S.Kind.TestOnly &&
      check.metadata.isEmpty && check.operation.isEmpty && check.native.isEmpty && check.hostIdentity.isEmpty &&
      !check.carLint && check.testOnlySuites.isEmpty
    ref <- _bound_report_reference(payload, check, receipt)
    target = ref.intent.target
    if ref.intent.ownerContext.attempt == 0 && target.scenario.isEmpty && target.estimate.isEmpty &&
      target.validationMode.isEmpty && target.validationProvider.isEmpty
  } yield ref

  /** The authorized reader already checks the retained intent and execution context. */
  private[admission] def ordinaryZeroTestEvidenceValid(ref: WorkflowSbtCompletion.Reference,
    observed: WorkflowSbtCompletion.Observed): Boolean =
    _complete_report_evidence(ref, observed) && S.verifiedLegacyZeroTestReport(observed.evidence)

  private def _complete_report_evidence(ref: WorkflowSbtCompletion.Reference, observed: WorkflowSbtCompletion.Observed): Boolean = {
    val completion = observed.completion
    completion.provenance.programIdentity == ref.program && completion.termination == ProcessExecutionTermination.Exited(0) &&
      completion.stdout.complete && completion.stdout.retainedBytes == ref.stdoutBytes &&
      completion.stderr.complete && completion.stderr.retainedBytes == ref.stderrBytes
  }

  private def _verify_managed_report_c(core: ActionCall.Core, value: V.Payload): Consequence[Unit] =
    _managed_report_reference(value).fold(Consequence.unit) { ref =>
      val legacyzero = _legacy_report_reason(value).contains(SbtTestSelectionFailure.ZeroTests)
      WorkflowManagedProcessExecution.readSbtCompletionC(core, ref.intent).flatMap {
        case None => F.invalid("Step test report repair: original managed test completion is absent or unfinished")
        case Some(observed) =>
          val valid = if (legacyzero) ordinaryZeroTestEvidenceValid(ref, observed)
            else _complete_report_evidence(ref, observed) && observed.completion.elapsedMillis == ref.elapsedMillis &&
              value.receipts.last.sbt.exists(S.verifiedTestReportFailure(_, observed.evidence, ref.intent.target.testOnlySuites))
          _check(valid, "original managed completion differs from its retained program, complete streams or typed test report")
      }
    }

  private def _zero_test_program(value: V.Payload): Option[GoalPhaseReleaseFocusedTests.Program] = for {
    selection <- value.qualification.map(_.target).filter(target =>
      !target.scope.startsWith("phase:") && target.required.nonEmpty &&
        value.selected == GoalPhaseQualification.orderedChecks(target) && value.receipts.size == value.selected.size)
    check <- value.selected.lastOption
    program <- GoalPhaseReviewFollowup.captured(selection).flatMap(_.find(GoalPhaseReviewFollowup.check(_) == check))
    process <- value.receipts.lastOption.flatMap(_.processObservation).filter(actual =>
      actual.termination == ProcessExecutionTermination.Exited(0) && actual.safeProgramIdentity == program.identity)
    report = SbtTestReassessment.assess(program.classes, process)
    observation = report.observation
    if report.selection == SbtTestSelectionResult.Rejected(SbtTestSelectionFailure.ZeroTests) &&
      observation.captureComplete && observation.suiteNames.isEmpty && observation.testsRun.contains(0L) &&
      observation.completedSuites.contains(0L) && observation.abortedSuites.contains(0L) && observation.failed.contains(0L)
  } yield program

  private def _dependency_source_c(from: InstanceRecord, controller: O.State,
    candidate: GoalPhaseNativeCandidate.Payload, validation: V.Payload, required: Vector[V.Check],
    chain: Option[GoalPhaseNativeWorkContinuation.DependencyChain]): Consequence[Unit] =
    if (validation.sourceConsumption.nonEmpty) _source_consumption_c(from, controller, candidate, validation, required, chain)
    else for {
    _ <- _check(candidate.dependency == validation.dependency && candidate.dependencySourceCapture.isEmpty &&
      candidate.dependencySourceDirection.isEmpty && candidate.dependencySourceGuard.isEmpty && candidate.dependencySourceStages.isEmpty &&
      validation.dependencySource.isEmpty && validation.sourceConsumption.isEmpty,
      "failed report changes its original frozen dependency capture or source-consumption route")
    _ <- validation.dependency.fold(_check(candidate.dependencyAdmission.isEmpty,
      "failed report has an uncaptured dependency admission")) { capture => for {
      _ <- _check(frozenDependencyFailureValid(validation) && candidate.dependencyAdmission.contains(capture.admission) &&
        capture.session == from.identity.value && capture.plan == ContextReference(controller.plan.identity, controller.plan.revision) &&
        capture.step == candidate.step && capture.primaryBase == controller.base &&
        capture.admission.binding.requester.repository == controller.plan.repository && _revision(capture.sourceRevision) &&
        capture.generation <= controller.generation && BigInt(capture.sourceRevision) <= BigInt(candidate.sourceRevision),
        "frozen dependency crosses the original Session, Plan, Step, base, generation or candidate source")
      prefix <- GoalPhaseNativeHistory.prefixC(from, InstanceRevision(capture.sourceRevision.toLong))
      _ <- _check(prefix.currentProgression.contains(ProgressionReference("phase.InspectCandidate")),
        "frozen dependency has no actual original native inspection source")
    } yield () }
  } yield ()

  private def _source_consumption_c(from: InstanceRecord, controller: O.State,
    candidate: GoalPhaseNativeCandidate.Payload, validation: V.Payload, required: Vector[V.Check],
    chain: Option[GoalPhaseNativeWorkContinuation.DependencyChain]): Consequence[Unit] = for {
    _ <- _check(sourceConsumptionFailureValid(validation) && chain.nonEmpty &&
      candidate.dependency == validation.dependency && candidate.dependencySourceCapture == validation.dependencySource &&
      GoalPhaseNativeCandidate.sourceCaptureValid(candidate),
      "source report lacks its actual native chain or exact candidate source metadata")
    actual = chain.get
    _ <- candidate.dependency.fold(Consequence.unit)(actual.captureC)
    _ <- _check(candidate.dependency.forall(capture =>
      candidate.dependencyAdmission.contains(capture.admission) && capture.session == from.identity.value &&
        capture.plan == ContextReference(controller.plan.identity, controller.plan.revision) &&
        capture.primaryBase == controller.base && capture.step == candidate.step &&
        capture.admission.binding.requester.repository == controller.plan.repository &&
        capture.generation <= controller.generation && _revision(capture.sourceRevision) &&
        BigInt(capture.sourceRevision) <= BigInt(candidate.sourceRevision)),
      "source report crosses its original dependency capture metadata")
    _ <- candidate.dependencySourceCapture.fold(Consequence.unit) { capture => for {
      _ <- actual.sourceCaptureC(capture)
      _ <- _check(capture.sessionId == from.identity.value &&
        capture.plan == ContextReference(controller.plan.identity, controller.plan.revision) &&
        capture.primaryBase == controller.base && capture.step == candidate.step &&
        ((capture.generation == controller.generation && capture.sourceRevision == candidate.sourceRevision) ||
          candidate.primaryPublicationRepair.exists(reuse => capture.generation <= reuse.generation &&
            capture.sourceRevision == reuse.sourceRevision && reuse.generation < controller.generation)),
        "source capture crosses the original Session, Plan, base, Step or authenticated candidate generation")
      prefix <- GoalPhaseNativeHistory.prefixC(from, InstanceRevision(capture.sourceRevision.toLong))
      _ <- _check(prefix.currentProgression.contains(ProgressionReference("phase.InspectCandidate")),
        "source capture has no actual original native inspection prefix")
    } yield () }
    _ <- actual.acceptedSources.foldLeft(Consequence.unit) { (prior, entry) => prior.flatMap { _ => for {
      _ <- actual.sourceCaptureC(entry.capture)
      _ <- _check(entry.capture.sessionId == from.identity.value &&
        entry.capture.plan == ContextReference(controller.plan.identity, controller.plan.revision) &&
        entry.capture.primaryBase == controller.base && _revision(entry.closureRevision) &&
        BigInt(entry.closureRevision) < BigInt(candidate.sourceRevision),
        "accepted source crosses its same-Session Plan, base or preceding native closure")
      _ <- GoalPhaseNativeHistory.prefixC(from, InstanceRevision(entry.closureRevision.toLong)).map(_ => ())
    } yield () } }
    consumption <- V.admittedSourceConsumptionC(candidate.dependencySourceCapture, chain)
    _ <- _check(consumption.nonEmpty, "source report has no actual accepted consumption base")
    basis <- V.canonicalBasisC(consumption, candidate.dependencySourceCapture, chain)
    resolved <- GoalPhaseCanonicalCheckConsumption.resolveC(consumption, basis, controller.plan, required,
      candidate.dependencySourceCapture.nonEmpty, Some(validation.sourceConsumption), Vector.empty, None)
    _ <- _check(resolved == validation.sourceConsumption, "source report changes its retained canonical routing")
  } yield ()

  private def _coverage_c(stepChecks: Vector[String], required: Vector[V.Check], value: V.Payload): Consequence[Unit] = for {
    _ <- _check(required.map(_.identity) == stepChecks && required.forall(_.dependency.isEmpty),
      "validation does not cover the unchanged selected Step check metadata")
    combined <- value.qualification match {
      case None => GoalPhaseNativeDependencyValidation.checksC(required, value.dependency, value.dependencySource)
      case Some(selection) => for {
        _ <- _check(GoalPhaseQualification.payloadValid(value) && selection.target.required == required,
          "validation crosses its retained Step qualification")
        ordered = GoalPhaseQualification.orderedChecks(selection.target)
        prefix = ordered.takeWhile(_.metadata.isEmpty)
      } yield if (value.selected == prefix) prefix else ordered
    }
    _ <- GoalPhaseNativeMetadata.validateRetainedC(combined, value.selected, value.metadata)
  } yield ()

  /** The old candidate is failure context, not a new candidate admission.
    * Allow owned correction bytes before issuing this distinct repair, while
    * retaining the actual root, branch, accepted tip and nonconflicting scope.
    * Fresh candidate/index/check preconditions remain mandatory after Submit.
    */
  private[admission] def beforeIssueC(d: F.Declaration, core: ActionCall.Core, controller: O.State): Consequence[Unit] = for {
    _ <- _check(controller.stage == O.Stage.Repair && controller.cursor < controller.plan.steps.size,
      "repair issuance has no selected Step")
    root <- RepositorySyncManagedGitObservation.rootC(core)
    actual <- RepositorySyncManagedGitObservation.observeC(core)
    parent = controller.tipSnapshot
    owned = controller.plan.steps(controller.cursor).ownedPaths
    _ <- _check(root == d.target.root.toString && actual.branch == d.target.localBranch &&
      actual.head == parent.head && actual.tree == parent.tree &&
      GoalPhaseNativeCandidateBoundary.scopedDirty(actual.dirty, owned, false),
      "repair issuance changes its native root, branch, accepted tip or nonconflicting ownership")
    oid <- org.goldenport.cncf.processexecution.GitObjectId.parseC(parent.head)
    pending <- WorkflowManagedProcessExecution.executeGitC(core,
      org.goldenport.cncf.processexecution.GitOperation.PendingPaths(oid)).flatMap(_.valueC)
    _ <- _check(GoalPhaseNativeCandidateBoundary.pathsOwned(pending.map(_.value), owned),
      "repair issuance includes an unrelated index delta")
    after <- RepositorySyncManagedGitObservation.observeC(core)
    afterroot <- RepositorySyncManagedGitObservation.rootC(core)
    _ <- _check(afterroot == root && after == actual, "repair source drifted during read-only observation")
  } yield ()

  private def _directive(value: V.Payload, reason: SbtTestSelectionFailure): O.RepairDirective = {
    val failed = value.selected(value.receipts.size - 1)
    val legacy = _legacy_report_reason(value).contains(reason)
    val selection = if (legacy && reason == SbtTestSelectionFailure.ZeroTests) _zero_test_program(value).map { program =>
      " Make the fixed selection execute all intended tests in " + program.classes.mkString(", ") +
        " and verify that the new result covers those suites."
    }.orElse(ordinaryZeroTestReference(value).map { ref =>
      " Repair discovery for the intended fixed selection of program " + ref.program + " in workspace " +
        ref.intent.target.workspace.value + " (check " + failed.identity + "). Use normal TestOnly selection for fresh validation."
    }).getOrElse("") else ""
    if (legacy)
      O.RepairDirective("Correct selected Step TestOnly report for " + failed.identity + " after terminated unverified " + reason,
        Vector("Retain the original failed/unverified receipt for " + value.step + "; repair the selected test orchestration " +
          "within the same adopted Step scope. Submit fresh semantic work before new candidate checks and applicable independent review. " +
          "The old exit zero does not verify selected tests. Runtime contract: " + correctionContract + selection))
    else
      O.RepairDirective("Correct selected Step test validation for " + failed.identity + " after terminated unverified " + reason,
        Vector("Retain the original failed/unverified receipt for " + value.step + ". Resolve the observed test failure or " +
          "the unverified report and selection within the adopted Step scope. Use existing authority for any selection correction. " +
          "Submit fresh semantic work before all applicable checks and independent review. Runtime contract: " + correctionContract))
  }
  private def _relation_c(exhausted: Boolean, stage: String): Consequence[Unit] =
    _check(domain.statemachine.GoalPhaseRunLifecycle.permits("Decision",
      if (exhausted) "step-test-report-repair-budget" else "step-test-report-repair-admitted", stage),
      "Step test report repair edge is absent from CML")
  private def _payload_valid(value: Payload): Boolean = value != null && _revision(value.sourceRevision) &&
    value.plan != null && _text(value.plan.identity) && _text(value.plan.revision) &&
    _revision(value.candidateSourceRevision) && _context(value.candidateReference) &&
    value.candidate != null && Vector(value.candidate.head, value.candidate.tree).forall(_oid) &&
    _revision(value.validationSourceRevision) && _context(value.validationReference) &&
    BigInt(value.candidateSourceRevision) < BigInt(value.validationSourceRevision) &&
    BigInt(value.validationSourceRevision) < BigInt(value.sourceRevision) && value.policy == R.version &&
    value.selectedLimit >= 1 && value.selectedLimit <= 64 && value.effectiveLimit == math.min(value.selectedLimit, R.ceiling) &&
    value.generation > 0 && value.generation < Long.MaxValue && value.automaticCount >= 0 && value.automaticCount <= value.effectiveLimit && value.ordinaryCount >= 0 &&
    value.ordinaryCount < Int.MaxValue && _text(value.step) && value.correctionContract == correctionContract &&
    value.nativeSource != null && value.nativeSource.isObject && value.originalCandidate != null &&
    GoalPhaseNativeCandidate.codec.decode(value.originalCandidate).isRight && value.originalValidation != null &&
    value.frozenDependencyBranch != null && V.codec.decode(value.originalValidation).exists(validation =>
      if (value.frozenDependencyBranch.isEmpty) terminalFailureValid(validation) ||
        sourceConsumptionFailureValid(validation) && _source_payload_valid(value, validation)
      else frozenDependencyFailureValid(validation) && value.frozenDependencyBranch == _frozen_branch(validation) &&
        GoalPhaseNativeCandidate.codec.decode(value.originalCandidate).exists(candidate =>
          candidate.dependency == validation.dependency && candidate.sourceRevision == value.candidateSourceRevision &&
          candidate.step == value.step && candidate.candidate.contains(value.candidate) &&
          validation.sourceRevision == value.validationSourceRevision && validation.candidate == value.candidate &&
          validation.dependency.exists(capture => candidate.dependencyAdmission.contains(capture.admission) &&
            capture.plan == value.plan && capture.step == value.step && capture.generation <= value.generation &&
            _revision(capture.sourceRevision) && BigInt(capture.sourceRevision) <= BigInt(value.candidateSourceRevision)))) &&
    value.directive != null && _text(value.directive.reason) && value.directive.findings != null &&
    value.directive.findings.nonEmpty && value.directive.findings.size <= 128 && value.directive.findings.forall(_text)
  private def _source_payload_valid(value: Payload, validation: V.Payload): Boolean =
    GoalPhaseNativeCandidate.codec.decode(value.originalCandidate).exists { candidate =>
      _candidate_valid(candidate) && candidate.sourceRevision == value.candidateSourceRevision && candidate.step == value.step &&
        candidate.candidate.contains(value.candidate) && validation.sourceRevision == value.validationSourceRevision &&
        validation.step == value.step && validation.candidate == value.candidate &&
        candidate.dependency == validation.dependency && candidate.dependencySourceCapture == validation.dependencySource &&
        GoalPhaseNativeCandidate.sourceCaptureValid(candidate) &&
        _report_reason(validation).exists(reason => value.directive == _directive(validation, reason)) &&
        GoalPhaseRuntimeCatalog.loadC().flatMap(catalog => WorkflowInstanceRecordJsonV1.catalogC(Vector(catalog.definition)))
          .flatMap(definitions => WorkflowInstanceRecordJsonV1.decodeC(value.nativeSource.noSpaces, definitions)).toOption.exists { native =>
          native.revision.value.toString == value.sourceRevision && native.lifecycle == Lifecycle.Active &&
            native.suspension.isEmpty && native.currentProgression.contains(ProgressionReference("phase.Decision")) &&
            value.candidateReference == ContextReference(native.identity.value + ":ordered-candidate:" +
              value.candidateSourceRevision + ":candidate", "1") &&
            value.validationReference == ContextReference(native.identity.value + ":ordered-validation:" +
              value.validationSourceRevision + ":validation", "1") &&
            candidate.dependencySourceCapture.forall(capture => capture.sessionId == native.identity.value &&
              capture.plan == value.plan && capture.step == value.step && capture.generation <= value.generation &&
              _revision(capture.sourceRevision) && BigInt(capture.sourceRevision) <= BigInt(value.candidateSourceRevision)) &&
            candidate.dependency.forall(capture => capture.session == native.identity.value &&
              capture.plan == value.plan && capture.step == value.step && capture.generation <= value.generation &&
              _revision(capture.sourceRevision) && BigInt(capture.sourceRevision) <= BigInt(value.candidateSourceRevision))
        }
    }
  private def _candidate_valid(value: GoalPhaseNativeCandidate.Payload): Boolean = value != null &&
    _revision(value.sourceRevision) && _text(value.step) && value.selectedPaths != null &&
    value.selectedPaths.distinct == value.selectedPaths && value.selectedPaths.forall(_text) &&
    value.stagedPaths != null && value.stagedPaths == value.selectedPaths && value.changedPaths != null &&
    value.changedPaths.nonEmpty && value.changedPaths.forall(_text) && value.diff != null && value.diff.exists(_diff_text) &&
    value.candidate != null && value.candidate.exists(c => c != null && Vector(c.head, c.tree).forall(_oid))
  private def _frozen_branch(value: V.Payload): Option[FrozenDependencyBranch] =
    value.dependency.filter(_ => value.sourceConsumption.isEmpty).map { capture =>
    FrozenDependencyBranch("primary-invalid-report-before-frozen-dependency.v1",
      ContextReference(capture.admission.binding.identity, capture.admission.binding.revision.toString),
      capture.sourceRevision, value.selected)
  }
  private def _roundtrip_candidate(value: GoalPhaseNativeCandidate.Payload): Boolean =
    value != null && scala.util.Try(GoalPhaseNativeCandidate.codec.decode(GoalPhaseNativeCandidate.codec.encode(value)))
      .toOption.contains(Right(value))
  private def _roundtrip_validation(value: V.Payload): Boolean =
    value != null && scala.util.Try(V.codec.decode(V.codec.encode(value))).toOption.contains(Right(value))
  private def _checks_reference(value: V.Saved): String = value.record.identity.value + ":ordered-validation:" +
    value.payload.sourceRevision + ":validation"
  private def _context(value: ContextReference): Boolean = value != null && _text(value.identity) && _revision(value.revision)
  private def _revision(value: String): Boolean = value != null && value.toLongOption.exists(n => n > 0 && n.toString == value)
  private def _oid(value: String): Boolean = value != null && value.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")
  private def _diff_text(value: String): Boolean = value != null && value.trim.nonEmpty && !value.contains('\u0000') &&
    UTF_8.newEncoder().canEncode(value)
  private def _text(value: String): Boolean = value != null && value.trim.nonEmpty && !value.contains('\u0000') &&
    UTF_8.newEncoder().canEncode(value)
  private def _check(valid: Boolean, reason: String): Consequence[Unit] =
    if (valid) Consequence.unit else F.invalid("Step test report repair: " + reason)
}
