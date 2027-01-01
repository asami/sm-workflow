package org.simplemodeling.textus.smworkflow.preparation

import org.simplemodeling.textus.smworkflow.admission.StandaloneFixExecution.given

import io.circe.Json
import java.time.Instant
import org.goldenport.Consequence
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.admission.{GoalPhaseAcceptanceBoundary, GoalPhaseDependencyScope, GoalPhaseFindingRecording, GoalPhaseFixAssessment, GoalPhaseFixIssues, GoalPhaseNativeMetadata, GoalPhaseNativeReviewCompletion, GoalPhaseNativeWork, GoalPhasePlanRevision, GoalPhasePurposeRepair, GoalPhaseRepairProgress, GoalPhaseReviewFollowup, NativeExternalEvidence, StandaloneFixExecution, StandaloneFixNativeRun,
  RepositorySyncNativeMergeReview, ThreeWorkflowExternalEvidencePorts, WorkflowSbtValidation}
import io.circe.syntax.*
import org.simplemodeling.textus.smworkflow.value as V

/** Passive preparation of managed review input using the existing v7 codec.
  * The independent reviewer owns the review and provisioning of the returned row.
  * @since   Oct. 14, 2026
  *  version Oct. 27, 2026
  *  version Nov. 20, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
object NativeReviewPreparation {
  final case class Prepared(recordIdentity: String, record: Record)

  /** Encode actual independently observed Human direction, never grant it. */
  private[smworkflow] def selectedValidationContinuationC(description: V.BoundedValidationContinuationView,
    answer: V.BoundedValidationContinuationInput, reference: V.WorkflowArtifactReference,
    execution: V.WorkflowExecutionEvidence, participant: String, issuer: String,
    occurredAt: Instant): Consequence[Prepared] = {
    import org.simplemodeling.textus.smworkflow.admission.BoundedSelectedValidationContinuation as R
    for {
      target <- io.circe.parser.parse(description.target).fold(e => Consequence.stateConflict(e.message), R.targetC)
      n = if (target.family == "DelegateTask") org.simplemodeling.textus.smworkflow.admission.DelegateTaskNativeRun
        else org.simplemodeling.textus.smworkflow.admission.GoalTaskNativeRun
      _ <- if (description.outcome == "decision-required" && description.choices == R.choices(target) &&
        description.resumeOperation == R.adoptName(n) && answer.target == description.target &&
        answer.sessionId == target.sessionId && description.sessionId == target.sessionId &&
        description.componentInstance == target.componentInstance && reference == answer.reference &&
        participant == target.participant && participant == answer.participant &&
        execution.workerIdentity.contains(participant) && issuer != null && issuer.trim.nonEmpty && occurredAt != null)
        Consequence.unit else Consequence.stateConflict("Selected continuation preparation crosses its actual description or Human provenance")
      binding <- R.bindingC(target, answer.choice, answer.rationale, participant,
        org.goldenport.cncf.workflow.ContextReference(reference.identity, reference.revision))
      purpose = NativeExternalEvidence.Purpose.GoalTaskValidationContinuation
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurredAt.toString))
    } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
  }

  /** Passive serialization: only the independently observing host may provision
    * this row. A prepared row itself supplies no Human authority. */
  private[smworkflow] def taskValidationContinuationC(description: V.GoalTaskValidationContinuationDescriptionResult,
    answer: V.GoalTaskValidationContinuationInput, reference: V.WorkflowArtifactReference,
    execution: V.WorkflowExecutionEvidence, participant: String, issuer: String,
    occurredAt: Instant): Consequence[Prepared] = {
    import org.simplemodeling.textus.smworkflow.admission.GoalTaskValidationContinuation as R
    for {
      _ <- if (description != null && answer != null && reference != null && execution != null &&
        description.outcome == "decision-required" && description.choices == R.choices &&
        description.resumeOperation == R.resumeOperation && answer.reference == reference &&
        execution.workerIdentity.contains(participant) && participant == answer.participant &&
        org.simplemodeling.textus.smworkflow.admission.GoalPhaseRuntimeRepairControl.exact(issuer) && occurredAt != null)
        Consequence.unit else Consequence.stateConflict("Task continuation preparation requires its actual description, Human reference, participant, worker, issuer and time")
      target <- R.targetC(description.target)
      supplied <- R.targetC(answer.target)
      _ <- if (target == supplied && description.sessionId == target.sessionId && answer.sessionId == target.sessionId &&
        description.componentInstance == target.componentInstance) Consequence.unit
        else Consequence.stateConflict("Task continuation preparation crosses the exact opaque target")
      binding <- R.bindingC(target.componentInstance, target, answer.choice, answer.rationale, participant,
        org.goldenport.cncf.workflow.ContextReference(reference.identity, reference.revision))
      purpose = NativeExternalEvidence.Purpose.GoalTaskValidationContinuation
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurredAt.toString))
    } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
  }

  private[smworkflow] def taskRepairContinuationC(description: V.GoalTaskRepairContinuationDescriptionResult,
    answer: V.GoalTaskRepairContinuationInput, reference: V.WorkflowArtifactReference,
    execution: V.WorkflowExecutionEvidence, participant: String, issuer: String,
    occurredAt: Instant): Consequence[Prepared] = {
    import org.simplemodeling.textus.smworkflow.admission.GoalTaskRepairContinuation as R
    for {
      _ <- if (description != null && answer != null && reference != null && execution != null &&
        description.outcome == "decision-required" &&
        description.resumeOperation == R.resumeOperation && answer.reference == reference &&
        execution.workerIdentity.contains(participant) && participant == answer.participant &&
        org.simplemodeling.textus.smworkflow.admission.GoalPhaseRuntimeRepairControl.exact(issuer) && occurredAt != null)
        Consequence.unit else Consequence.stateConflict("Task continuation preparation requires its actual description, Human reference, participant, worker, issuer and time")
      target <- R.targetC(description.target)
      supplied <- R.targetC(answer.target)
      _ <- if (target == supplied && description.choices == R.choicesFor(target) && description.sessionId == target.sessionId && answer.sessionId == target.sessionId &&
        description.componentInstance == target.componentInstance) Consequence.unit
        else Consequence.stateConflict("Task continuation preparation crosses the exact opaque target")
      binding <- R.bindingC(target.componentInstance, target, answer.choice, answer.rationale, participant,
        org.goldenport.cncf.workflow.ContextReference(reference.identity, reference.revision))
      purpose = NativeExternalEvidence.Purpose.GoalTaskRepairContinuation
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurredAt.toString))
    } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
  }

  private[smworkflow] def standaloneFixRepairContinuationC(description: V.GoalTaskRepairContinuationDescriptionResult,
    answer: V.GoalTaskRepairContinuationInput, reference: V.WorkflowArtifactReference,
    execution: V.WorkflowExecutionEvidence, participant: String, issuer: String,
    occurredAt: Instant): Consequence[Prepared] = {
    import org.simplemodeling.textus.smworkflow.admission.GoalTaskRepairContinuation as R
    for {
      _ <- if (description != null && answer != null && reference != null && execution != null &&
        description.outcome == "decision-required" && description.resumeOperation == "resumeStandaloneFixRepair" &&
        answer.reference == reference && execution.workerIdentity.contains(participant) && participant == answer.participant &&
        org.simplemodeling.textus.smworkflow.admission.GoalPhaseRuntimeRepairControl.exact(issuer) && occurredAt != null)
        Consequence.unit else Consequence.stateConflict("Standalone repair preparation requires its exact Human evidence")
      target <- R.targetC(description.target)
      supplied <- R.targetC(answer.target)
      _ <- if (target == supplied && description.choices == R.choicesFor(target) &&
        description.sessionId == target.sessionId && answer.sessionId == target.sessionId &&
        description.componentInstance == target.componentInstance) Consequence.unit
        else Consequence.stateConflict("Standalone repair preparation crosses its exact target")
      binding <- R.standaloneBindingC(target.componentInstance, target, answer.choice, answer.rationale, participant,
        org.goldenport.cncf.workflow.ContextReference(reference.identity, reference.revision))
      purpose = NativeExternalEvidence.Purpose.StandaloneFixRepairContinuation
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurredAt.toString))
    } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
  }

  private[smworkflow] def delegateTaskSemanticContinuationC(description: V.DelegateTaskSemanticContinuationDescriptionResult,
    answer: V.DelegateTaskSemanticContinuationInput, reference: V.WorkflowArtifactReference,
    execution: V.WorkflowExecutionEvidence, participant: String, issuer: String,
    occurredAt: Instant): Consequence[Prepared] = {
    import org.simplemodeling.textus.smworkflow.admission.DelegateTaskSemanticContinuation as R
    import org.simplemodeling.textus.smworkflow.admission.DelegateTaskDeliveryContinuation as D
    for {
      _ <- if (description != null && answer != null && reference != null && execution != null &&
        description.outcome == "decision-required" &&
        description.resumeOperation == R.resumeOperation && answer.reference == reference &&
        execution.workerIdentity.contains(participant) && participant == answer.participant &&
        org.simplemodeling.textus.smworkflow.admission.GoalPhaseRuntimeRepairControl.exact(issuer) && occurredAt != null)
        Consequence.unit else Consequence.stateConflict("Semantic continuation preparation requires its exact description and Human evidence")
      binding <- D.fromText(description.target) match {
        case Some(raw) => for {
          target <- D.targetC(raw)
          _ <- if (description.choices == D.choices && answer.revisedConditions.isEmpty && description.sessionId == target.sessionId &&
            description.componentInstance == target.componentInstance) Consequence.unit
            else Consequence.stateConflict("Delivery continuation preparation crosses its target")
          admitted <- D.inputC(target, answer)
        } yield admitted._2
        case None => for {
          target <- R.targetC(description.target)
          supplied <- R.targetC(answer.target)
          _ <- if ((description.choices == R.choicesFor(target) ||
              (description.choices == R.choices && answer.revisedConditions.isEmpty)) &&
            answer.deliveryQualification.isEmpty && target == supplied &&
            description.sessionId == target.sessionId && answer.sessionId == target.sessionId &&
            description.componentInstance == target.componentInstance) Consequence.unit
            else Consequence.stateConflict("Semantic continuation preparation crosses its target")
          direction = R.directionFor(target, answer)
          selected <- R.bindingC(target.componentInstance, target, direction)
        } yield selected
      }
      purpose = NativeExternalEvidence.Purpose.DelegateTaskSemanticContinuation
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurredAt.toString))
    } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
  }

  private[smworkflow] def delegateTaskReviewContinuationC(description: V.DelegateTaskReviewContinuationDescriptionResult,
    answer: V.DelegateTaskReviewContinuationInput, reference: V.WorkflowArtifactReference,
    execution: V.WorkflowExecutionEvidence, participant: String, issuer: String,
    occurredAt: Instant): Consequence[Prepared] = {
    import org.simplemodeling.textus.smworkflow.admission.DelegateTaskReviewContinuation as R
    import org.goldenport.cncf.workflow.ContextReference
    for {
      _ <- if (description != null && answer != null && reference != null && execution != null &&
        description.outcome == "decision-required" && description.choices == R.choices &&
        description.resumeOperation == R.resumeOperation && answer.reference == reference &&
        execution.workerIdentity.contains(participant) && participant == answer.participant &&
        org.simplemodeling.textus.smworkflow.admission.GoalPhaseRuntimeRepairControl.exact(issuer) && occurredAt != null)
        Consequence.unit else Consequence.stateConflict("Review continuation preparation requires its exact description and Human evidence")
      targetWire <- R.wireC(description.target)
      target = targetWire._1
      suppliedWire <- R.wireC(answer.target)
      supplied = suppliedWire._1
      _ <- if (target == supplied && targetWire._2 == suppliedWire._2 && description.sessionId == target.sessionId && answer.sessionId == target.sessionId &&
        description.componentInstance == target.componentInstance) Consequence.unit
        else Consequence.stateConflict("Review continuation preparation crosses its target")
      direction = R.Direction(targetWire._2, answer.choice, answer.rationale, participant,
        ContextReference(reference.identity, reference.revision), answer.upstream.map(r => ContextReference(r.identity, r.revision)))
      binding <- R.bindingC(target.componentInstance, target, direction)
      purpose = NativeExternalEvidence.Purpose.DelegateTaskReviewContinuation
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurredAt.toString))
    } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
  }

  private[smworkflow] def delegateTaskRepairContinuationC(description: V.GoalTaskRepairContinuationDescriptionResult,
    answer: V.GoalTaskRepairContinuationInput, reference: V.WorkflowArtifactReference,
    execution: V.WorkflowExecutionEvidence, participant: String, issuer: String,
    occurredAt: Instant): Consequence[Prepared] = {
    import org.simplemodeling.textus.smworkflow.admission.DelegateTaskRepairContinuation as R
    for {
      _ <- if (description != null && answer != null && reference != null && execution != null &&
        description.outcome == "decision-required" &&
        description.resumeOperation == R.resumeOperation && answer.reference == reference &&
        execution.workerIdentity.contains(participant) && participant == answer.participant &&
        org.simplemodeling.textus.smworkflow.admission.GoalPhaseRuntimeRepairControl.exact(issuer) && occurredAt != null)
        Consequence.unit else Consequence.stateConflict("Task continuation preparation requires its actual description, Human reference, participant, worker, issuer and time")
      target <- R.targetC(description.target)
      supplied <- R.targetC(answer.target)
      _ <- if (description.choices == R.choicesFor(target) && target == supplied && description.sessionId == target.sessionId && answer.sessionId == target.sessionId &&
        description.componentInstance == target.componentInstance) Consequence.unit
        else Consequence.stateConflict("Task continuation preparation crosses the exact opaque target")
      binding <- R.bindingC(target.componentInstance, target, answer.choice, answer.rationale, participant,
        org.goldenport.cncf.workflow.ContextReference(reference.identity, reference.revision))
      purpose = NativeExternalEvidence.Purpose.DelegateTaskRepairContinuation
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurredAt.toString))
    } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
  }

  /** Preserve the complete opaque target before Record projection can erase
    * malformed fields or colliding public property names. */
  private[smworkflow] def sourceHistoryNormalizationTargetC(value: Json): Consequence[Unit] =
    org.simplemodeling.textus.smworkflow.admission.GoalPhaseSourceHistoryNormalization.decodePublicTarget(value)
      .fold(Consequence.stateConflict(_), _ => Consequence.unit)

  private val _handle_names = Vector("componentIdentity" -> "component_identity",
    "workflowIdentity" -> "workflow_identity", "workflowRevision" -> "workflow_revision",
    "instanceIdentity" -> "instance_identity", "protocolVersion" -> "protocol_version")
  private val _goal_names = Vector("sourceRevision" -> "source_revision", "workKind" -> "work_kind",
    "checksReceipt" -> "checks_receipt", "changedPaths" -> "changed_paths",
    "effectiveAcceptance" -> "effective_acceptance", "validationMetadata" -> "validation_metadata", "purposeRepair" -> "purpose_repair")
  private val _repository_names = Vector("validatedRevision" -> "validated_revision", "localTip" -> "local_tip",
    "remoteTip" -> "remote_tip", "indexTree" -> "index_tree", "validationMode" -> "validation_mode",
    "changedPaths" -> "changed_paths", "selectedChecks" -> "selected_checks", "judgmentMode" -> "judgment_mode")
  private val _check_names = Vector("exitCode" -> "exit_code")
  private val _selection_names = Vector("testClasses" -> "test_classes", "completedSuites" -> "completed_suites",
    "testsRun" -> "tests_run")

  def goalC(context: V.WorkflowReviewContext, result: V.GoalPhaseWorkResult,
    resultReference: V.WorkflowArtifactReference, executionEvidence: V.WorkflowExecutionEvidence,
    issuer: String, occurredAt: Instant,
    followup: Option[GoalPhaseReviewFollowup.Request] = None,
    advisorySelection: Option[GoalPhaseNativeWork.AdvisorySelection] = None): Consequence[Prepared] =
    if (result == null || result.outcome == null || result.findings == null ||
        result.findings.exists(_ == null) || (result.outcome == "repair" && result.summary == null))
      Consequence.stateConflict("Goal review preparation has no selected semantic result")
    else if (result.acceptance == null) Consequence.stateConflict("Goal review preparation has no report option")
    else {
      val report = GoalPhaseAcceptanceBoundary.internalReport(result.acceptance)
      for {
        _ <- report.fold(Consequence.unit)(GoalPhaseAcceptanceBoundary.validateReportC)
        assessment <- GoalPhaseFixAssessment.internalReportC(result.fixAssessment)
        issues <- GoalPhaseFixIssues.internalReportC(result.issueReport)
        revision <- GoalPhasePlanRevision.fromPublicProposalC(result.planRevision)
        observations <- GoalPhaseFindingRecording.internalObservationsC(result.reviewObservations)
        dependency <- GoalPhaseDependencyScope.fromPublicProposalC(result.dependencyProposal)
        conditions <- GoalPhaseNativeReviewCompletion.fromPublicConditionsC(result.completionConditions)
        sources <- GoalPhasePurposeRepair.internalSourcesC(result.repairFindingSources)
        prepared <- _prepare_c(context, NativeExternalEvidence.Purpose.GoalReview, GoalPhaseNativeWork.resultCodec.typeIdentity,
          resultReference, executionEvidence, issuer, occurredAt, ThreeWorkflowExternalEvidencePorts.goalReviewVerdict(
            GoalPhaseNativeWork.Result(result.outcome, result.summary, result.findings, report, assessment, issues, revision, observations, dependency, conditions, sources,
              reviewFollowup = followup, advisorySelection = advisorySelection)))
      } yield prepared
    }

  def repositoryC(context: V.WorkflowReviewContext, result: V.RepositorySyncNativeMergeReviewResult,
    resultReference: V.WorkflowArtifactReference, executionEvidence: V.WorkflowExecutionEvidence,
    issuer: String, occurredAt: Instant): Consequence[Prepared] =
    if (result == null || result.decision == null || result.findings == null || result.findings.exists(f =>
        f == null || f.identity == null || f.affectedPaths == null || f.affectedPaths.exists(_ == null) ||
          (result.decision == "repair" && f.rationale == null)))
      Consequence.stateConflict("Repository review preparation has no selected semantic result")
    else RepositorySyncNativeMergeReview.fromPublicC(result).flatMap(selected =>
      _prepare_c(context, NativeExternalEvidence.Purpose.RepositoryReview, RepositorySyncNativeMergeReview.resultCodec.typeIdentity,
        resultReference, executionEvidence, issuer, occurredAt, ThreeWorkflowExternalEvidencePorts.repositoryReviewVerdict(selected)))

  private[smworkflow] def standaloneC(context: V.WorkflowReviewContext, result: V.StandaloneFixWorkResult,
    reference: V.WorkflowArtifactReference, execution: V.WorkflowExecutionEvidence,
    issuer: String, occurredAt: Instant): Consequence[Prepared] =
    boundedC(context, result, reference, execution, issuer, occurredAt, false)

  /** Task shares the independent review port, but retains its own completion type. */
  private[smworkflow] def taskC(context: V.WorkflowReviewContext, result: V.GoalTaskWorkResult,
    reference: V.WorkflowArtifactReference, execution: V.WorkflowExecutionEvidence,
    issuer: String, occurredAt: Instant): Consequence[Prepared] =
    boundedC(context, V.StandaloneFixWorkResult(result.outcome, result.summary, result.findings,
      result.conditions.map(c => V.StandaloneFixCondition(c.identity, c.satisfied, c.detail)),
      result.unresolvedQuestions, result.diagnosticRepair, result.fixAssessment, Vector.empty), reference, execution, issuer, occurredAt, true)

  private[smworkflow] def delegateC(context: V.WorkflowReviewContext, result: V.DelegateTaskWorkResult,
    reference: V.WorkflowArtifactReference, execution: V.WorkflowExecutionEvidence,
    issuer: String, occurredAt: Instant): Consequence[Prepared] =
    boundedC(context, V.StandaloneFixWorkResult(result.outcome, result.summary, result.findings,
      result.conditions.map(c => V.StandaloneFixCondition(c.identity, c.satisfied, c.detail)),
      result.unresolvedQuestions, result.diagnosticRepair, result.fixAssessment, Vector.empty), reference, execution, issuer, occurredAt, true)

  private def boundedC(context: V.WorkflowReviewContext, result: V.StandaloneFixWorkResult,
    reference: V.WorkflowArtifactReference, execution: V.WorkflowExecutionEvidence,
    issuer: String, occurredAt: Instant, task: Boolean): Consequence[Prepared] = for {
    assessment <- GoalPhaseFixAssessment.internalReportC(result.fixAssessment)
    diagnosis <- org.simplemodeling.textus.smworkflow.admission.IncrementalSbtDiagnosisRepair.fromPublicC(result.diagnosticRepair)
    value = StandaloneFixExecution.Result(result.outcome, result.summary, result.findings,
      result.conditions.toVector.map(c => StandaloneFixExecution.Condition(c.identity, c.satisfied, c.detail)),
      result.unresolvedQuestions, diagnosis, assessment)
    rawWork <- _json_c(context.target)
    workJson <- GoalPhaseNativeMetadata.normalizePublicJson(rawWork).fold(Consequence.stateConflict(_), Consequence.success)
    work <- workJson.as[StandaloneFixExecution.Work].fold(e => Consequence.stateConflict(e.message), Consequence.success)
    _ <- if (work.state.input.task.nonEmpty == task) Consequence.unit
      else Consequence.stateConflict("Review family differs from the actual retained business request")
    _ <- StandaloneFixExecution.admitResultC(work, value)
    prepared <- _prepare_c(context, NativeExternalEvidence.Purpose.StandaloneReview,
      if (work.state.input.delegation.nonEmpty) "DelegateTaskWorkResult" else if (task) "GoalTaskWorkResult" else StandaloneFixNativeRun.resultCodec.typeIdentity,
      reference, execution, issuer, occurredAt, value.asJson)
  } yield prepared

  private def _prepare_c(context: V.WorkflowReviewContext, purpose: NativeExternalEvidence.Purpose,
    typeIdentity: String, reference: V.WorkflowArtifactReference, execution: V.WorkflowExecutionEvidence,
    issuer: String, occurredAt: Instant, verdict: Json): Consequence[Prepared] = for {
    _ <- if (context != null && context.purpose == purpose.identity && _exact(context.componentInstance) &&
        context.target != null && context.completion != null && context.completion.handle != null &&
        context.completion.typeIdentity == typeIdentity && _exact(context.completion.runId) &&
        _exact(context.completion.continuationId) && reference != null && _exact(reference.identity) &&
        _exact(reference.revision) && execution != null && execution.workerIdentity != null &&
        execution.workerIdentity.exists(_exact) && _exact(issuer) && occurredAt != null) Consequence.unit
      else Consequence.stateConflict("Review preparation requires its actual purpose, owner, completion, result reference, worker, issuer and time")
    targetJson <- _json_c(context.target)
    target <- _target_c(targetJson, purpose)
    handleJson <- _json_c(context.completion.handle)
    handle <- _project_c(handleJson, _handle_names)
    _ <- if (handle.asObject.exists(o => Vector("componentIdentity", "workflowIdentity", "workflowRevision",
        "instanceIdentity", "protocolVersion").forall(k => o(k).flatMap(_.asString).exists(_exact)))) Consequence.unit
      else Consequence.stateConflict("Review preparation has an incomplete actual handle")
    completion = Json.obj("handle" -> handle, "runId" -> Json.fromString(context.completion.runId),
      "continuationId" -> Json.fromString(context.completion.continuationId),
      "typeIdentity" -> Json.fromString(context.completion.typeIdentity))
    binding = ThreeWorkflowExternalEvidencePorts.reviewBinding(context.componentInstance,
      if (purpose == NativeExternalEvidence.Purpose.StandaloneReview) "standalone-review" else if (purpose == NativeExternalEvidence.Purpose.GoalReview) "goal-review" else "repository-review", target, completion,
      Json.obj("identity" -> Json.fromString(reference.identity), "revision" -> Json.fromString(reference.revision)),
      Json.fromString(execution.workerIdentity.get), verdict)
    identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
    evidence = NativeExternalEvidence.Evidence(NativeExternalEvidence.schema, purpose.identity, identity,
      reference.identity, reference.revision, issuer, execution.workerIdentity.get, binding, occurredAt.toString)
    encoded <- NativeExternalEvidence.encodeStorageC(evidence)
  } yield Prepared(NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))

  private def _project_c(value: Json, names: Vector[(String, String)]): Consequence[Json] =
    value.asObject.map { fields =>
      names.foldLeft(Consequence.success(fields)) { case (prior, (declaration, wire)) => prior.flatMap { selected =>
        (selected(declaration), selected(wire)) match {
          case (Some(left), Some(right)) if left != right =>
            Consequence.stateConflict("Review preparation has contradictory names for " + declaration)
          case (_, Some(right)) => Consequence.success(selected.remove(wire).add(declaration, right))
          case _ => Consequence.success(selected)
        }
      }}.map(Json.fromJsonObject)
    }.getOrElse(Consequence.stateConflict("Review preparation requires a structured object"))

  private def _target_c(value: Json, purpose: NativeExternalEvidence.Purpose): Consequence[Json] =
    if (purpose == NativeExternalEvidence.Purpose.StandaloneReview)
      GoalPhaseNativeMetadata.normalizePublicJson(value).fold(Consequence.stateConflict(_), normalized =>
        normalized.as[StandaloneFixExecution.Work].fold(e => Consequence.stateConflict(e.message), work => Consequence.success(work.asJson)))
    else if (purpose == NativeExternalEvidence.Purpose.GoalReview) for {
      selected <- _project_c(value, _goal_names)
      contract <- selected.hcursor.downField("purposeRepair").focus match {
        case None => Consequence.success(Option.empty[Json])
        case Some(value) => for {
          normalized <- GoalPhaseNativeMetadata.normalizePublicJson(value).fold(Consequence.stateConflict(_), Consequence.success)
          parsed <- normalized.as[GoalPhasePurposeRepair.Contract].fold(error => Consequence.stateConflict(error.message), Consequence.success)
        } yield Some(parsed.asJson)
      }
      metadata <- selected.hcursor.downField("validationMetadata").focus match {
        case None => Consequence.success(Option.empty[Json])
        case Some(value) => GoalPhaseNativeMetadata.normalizeBatches(value).fold(
          Consequence.stateConflict(_), normalized => Consequence.success(Some(normalized)))
      }
      declaration <- selected.hcursor.downField("testChecks").focus match {
        case None => Consequence.success(Option.empty[Json])
        case Some(value) => _checks_c(value).map(Some(_))
      }
      wire <- selected.hcursor.downField("test_checks").focus match {
        case None => Consequence.success(Option.empty[Json])
        case Some(value) => _checks_c(value).map(Some(_))
      }
      _ <- if (declaration.nonEmpty && wire.nonEmpty && declaration != wire)
        Consequence.stateConflict("Review preparation has contradictory names for testChecks") else Consequence.unit
      progressdeclaration <- selected.hcursor.downField("repairProgress").focus match {
        case None => Consequence.success(Option.empty[Json])
        case Some(value) => _progress_c(value).map(Some(_))
      }
      progresswire <- selected.hcursor.downField("repair_progress").focus match {
        case None => Consequence.success(Option.empty[Json])
        case Some(value) => _progress_c(value).map(Some(_))
      }
      _ <- if (progressdeclaration.nonEmpty && progresswire.nonEmpty && progressdeclaration != progresswire)
        Consequence.stateConflict("Review preparation has contradictory names for repairProgress") else Consequence.unit
      issues <- selected.hcursor.downField("issues").focus match {
        case None => Consequence.success(Option.empty[Json])
        case Some(value) => _issues_c(value).map(Some(_))
      }
    } yield selected.mapObject { fields =>
      val purposefields = contract.fold(fields)(value => fields.add("purposeRepair", value))
      val canonical = metadata.fold(purposefields.remove("test_checks"))(
        value => purposefields.remove("test_checks").add("validationMetadata", value))
      val checks = declaration.orElse(wire).fold(canonical)(checks => canonical.add("testChecks", checks))
      val withissues = issues.fold(checks)(value => checks.add("issues", value))
      progressdeclaration.orElse(progresswire).fold(withissues.remove("repair_progress"))(
        value => withissues.remove("repair_progress").add("repairProgress", value))
    }
    else for {
      selected <- _project_c(value, _repository_names)
      checks <- selected.hcursor.downField("checks").focus.map(Consequence.success)
        .getOrElse(Consequence.stateConflict("Review preparation requires a checks array"))
      projected <- _checks_c(checks)
    } yield selected.mapObject(_.add("checks", projected))

  private def _progress_c(value: Json): Consequence[Json] = for {
    normalized <- _project_c(value, Vector("automaticCount" -> "automatic_count", "ordinaryCount" -> "ordinary_count",
      "runtimePolicy" -> "runtime_policy", "selectedLimit" -> "selected_limit", "effectiveLimit" -> "effective_limit"))
    snapshot <- normalized.as[GoalPhaseRepairProgress.Snapshot].fold(
      error => Consequence.stateConflict(error.message), Consequence.success)
  } yield snapshot.asJson

  private def _checks_c(value: Json): Consequence[Json] = for {
    checks <- value.asArray.map(Consequence.success)
      .getOrElse(Consequence.stateConflict("Review preparation requires a checks array"))
    projected <- checks.foldLeft(Consequence.success(Vector.empty[Json])) { (prior, check) => for {
        values <- prior
        receipt <- _project_c(check, _check_names)
        sbt <- receipt.hcursor.downField("sbt").focus match {
          case None => Consequence.success(Option.empty[Json])
          case Some(facts) => _sbt_c(facts).map(Some(_))
        }
        selected = receipt.mapObject(fields => io.circe.JsonObject.fromIterable(fields.toVector.filter {
          case (key, _) => Set("identity", "termination", "exitCode")(key)
        }))
      } yield values :+ sbt.fold(selected)(facts => selected.mapObject(_.add("sbt", facts))) }
  } yield Json.fromValues(projected)

  // Opaque Record projection may use declaration or wire names. Normalize
  // only those names, then apply the same strict business-state decoder.
  private def _issues_c(value: Json): Consequence[Json] = for {
    fields <- value.asObject.map(Consequence.success)
      .getOrElse(Consequence.stateConflict("Review preparation requires structured issues"))
    issues <- _issue_array_c(fields("issues"), Vector("sourceIdentity" -> "source_identity",
      "evidenceReference" -> "evidence_reference", "latestDisposition" -> "latest_disposition"))
    history <- _issue_array_c(fields("history"), Vector("issueIdentity" -> "issue_identity",
      "previousStatus" -> "previous_status", "evidenceReference" -> "evidence_reference"))
    movement <- fields("movement") match {
      case None => Consequence.success(Option.empty[Json])
      case Some(value) => _project_c(value, Vector("evidenceReference" -> "evidence_reference",
        "openIssues" -> "open_issues", "resolvedIssues" -> "resolved_issues", "newIssues" -> "new_issues",
        "reopenedIssues" -> "reopened_issues", "correspondenceKnown" -> "correspondence_known")).map(Some(_))
    }
    normalized = Json.fromJsonObject(movement.fold(fields.add("issues", issues).add("history", history))(
      m => fields.add("issues", issues).add("history", history).add("movement", m)))
    state <- normalized.as[GoalPhaseFixIssues.State].fold(error => Consequence.stateConflict(error.message), Consequence.success)
  } yield state.asJson

  private def _issue_array_c(value: Option[Json], names: Vector[(String, String)]): Consequence[Json] =
    value.flatMap(_.asArray).map { array =>
      array.foldLeft(Consequence.success(Vector.empty[Json])) { (prior, entry) => for {
        entries <- prior
        projected <- _project_c(entry, names)
      } yield entries :+ projected }.map(Json.fromValues)
    }.getOrElse(Consequence.stateConflict("Review preparation requires issue arrays"))

  private def _sbt_c(value: Json): Consequence[Json] = for {
    fields <- value.asObject.map(Consequence.success)
      .getOrElse(Consequence.stateConflict("Review preparation requires structured sbt facts"))
    selection <- fields("selection") match {
      case Some(value) if !value.isNull => _project_c(value, _selection_names).map(Some(_))
      case value => Consequence.success(value)
    }
    normalized = Json.fromJsonObject(selection.fold(fields)(value => fields.add("selection", value)))
    facts <- normalized.as[WorkflowSbtValidation.Facts].fold(error => Consequence.stateConflict(error.message), Consequence.success)
  } yield facts.asJson

  private def _json_c(record: Record): Consequence[Json] = record.toJsonStringC.flatMap(text =>
    io.circe.parser.parse(text).fold(error => Consequence.stateConflict(error.message), Consequence.success))
  private def _exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
}
