package org.simplemodeling.textus.smworkflow.preparation

import java.time.Instant
import scala.util.control.NonFatal
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.convert.ValueReader
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.admission.{GoalPhaseDependencySourceRevision as R,
  GoalPhasePrerequisitePublicationUnknownRecovery as U, GoalPhaseNativeMetadata as M}
import org.simplemodeling.textus.smworkflow.admission.{RepositorySyncPurposeTestInterruption as T,
  RepositorySyncValidationContinuation as A, RepositorySyncLegacyCommitFailure as K}
import org.simplemodeling.textus.smworkflow.admission.{GoalPhaseNativeWork, NativeExternalEvidence,
  RepositorySyncNativeMergeReview, SplitPhaseNativeHumanDirection, SplitPhaseReasoningHumanDirection,
  StandaloneFixValidationRecovery, ThreeWorkflowExternalEvidencePorts}
import org.simplemodeling.textus.smworkflow.value as V

/** Finite conversion of explicit issued output and supplied external facts to
  * standard StartupImport input. It neither writes storage nor calls Workflow.
  * @since   Oct. 14, 2026
  *  version Oct. 27, 2026
  *  version Nov. 20, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object NativeExternalEvidenceInput {
  private val _required = Set("family", "kind", "request", "result", "reference", "execution-evidence", "issuer", "occurred-at", "collection")
  private val _legacy_observation_parser = io.circe.jawn.JawnParser(allowDuplicateKeys = false)

  def prepareC(supplied: Map[String, String], readText: String => Consequence[String]): Consequence[Record] = try {
    if (supplied.get("family").contains("DelegateTask") && supplied.get("kind").contains("request-reconstruction"))
      NativeDelegateTaskRequestReconstructionPreparation.prepareSuppliedC(supplied, readText)
    else if (supplied.get("family").contains("LocalPublication") && supplied.get("kind").contains("standalone-recovery"))
      _standalone_publication_c(supplied, readText)
    else if (supplied.get("family").contains("RepositorySyncRepairScopeCorrection"))
      _repair_scope_c(supplied, readText)
    else if (supplied.get("family").contains("RepositorySync") && supplied.get("kind").contains("purpose-preparation-continuation"))
      _purpose_preparation_c(supplied, readText)
    else if (supplied.get("family").contains("RepositorySync") && supplied.get("kind").contains("repair-budget-continuation"))
      _repair_budget_c(supplied, readText)
    else if (supplied.get("family").contains("RepositorySync") && supplied.get("kind").contains("push-continuation"))
      _push_continuation_c(supplied, readText)
    else if (supplied.get("family").contains("RepositorySync") && supplied.get("kind").contains("legacy-commit-failure"))
      _legacy_commit_failure_c(supplied, readText)
    else if (supplied.get("family").contains("RepositorySync") &&
        supplied.get("kind").exists(Set(T.observationKind, T.legacyObservationKind)))
      _purpose_test_termination_c(supplied, readText)
    else if (supplied.get("kind").contains("force-closure"))
      NativeWorkflowForceClosurePreparation.prepareSuppliedC(supplied, readText)
    else if (supplied.get("kind").contains("goal-phase-prerequisite-publication-recovery"))
      _prerequisite_recovery_c(supplied, readText)
    else if (supplied.get("kind").contains("goal-phase-prerequisite-publication-observation"))
      _prerequisite_observation_c(supplied, readText)
    else {
    for {
      options <- NativePreparationInput.optionsC(supplied, _required, readText, Set("participant"))
      _ <- if (Set("DelegateTask", "GoalTask", "StandaloneFix", "GoalPhase", "RepositorySync", "SplitPhase")(options("family")) &&
          Set("review-continuation", "semantic-continuation", "selected-validation-continuation", "repair-continuation", "completion-record-closure", "adoption", "malformed-issued-work-recovery", "review", "human", "validation-continuation", "release-repair-continuation", "review-purpose-repair", "validation-recovery", "validation-repair-adoption", "source-history-recovery", "source-history-normalization", "candidate-recovery", "candidate-observation-continuation", "whole-phase-candidate-recovery", "closure-recovery", "remaining-plan-adoption", "dependency-source-revision", "failed-phase-repair-adoption", "completion-policy-adoption", "repair-policy-adoption", "standalone-fix-validation-recovery", "delegate-task-validation-recovery")(options("kind")) &&
          (options("family") != "DelegateTask" || Set("review", "adoption", "completion-record-closure", "selected-validation-continuation", "repair-continuation", "review-continuation", "semantic-continuation", "delegate-task-validation-recovery")(options("kind"))) &&
          (options("kind") != "adoption" || options("family") == "DelegateTask") &&
          (options("kind") != "selected-validation-continuation" || Set("GoalTask", "DelegateTask")(options("family"))) &&
          (options("family") != "GoalTask" || Set("selected-validation-continuation", "repair-continuation", "validation-continuation", "review", "malformed-issued-work-recovery", "completion-record-closure")(options("kind"))) &&
          (options("kind") != "malformed-issued-work-recovery" || options("family") == "GoalTask") &&
          (!Set("semantic-continuation", "review-continuation")(options("kind")) || options("family") == "DelegateTask") &&
          (options("kind") != "repair-continuation" || Set("GoalTask", "DelegateTask", "StandaloneFix")(options("family"))) &&
          (options("kind") != "standalone-fix-validation-recovery" || options("family") == "StandaloneFix") &&
          (options("kind") != "delegate-task-validation-recovery" || options("family") == "DelegateTask") &&
          (options("kind") != "validation-continuation" || Set("RepositorySync", "GoalTask")(options("family"))) &&
          !(options("family") == "SplitPhase" && options("kind") == "review") &&
          (!Set("release-repair-continuation", "review-purpose-repair", "validation-recovery", "validation-repair-adoption", "source-history-recovery", "source-history-normalization", "candidate-recovery", "candidate-observation-continuation", "whole-phase-candidate-recovery", "closure-recovery", "remaining-plan-adoption", "dependency-source-revision", "failed-phase-repair-adoption", "completion-policy-adoption", "repair-policy-adoption")(options("kind")) || options("family") == "GoalPhase") &&
          (if (Set("review-continuation", "semantic-continuation", "selected-validation-continuation", "repair-continuation", "completion-record-closure", "malformed-issued-work-recovery", "human", "validation-continuation", "release-repair-continuation", "review-purpose-repair", "validation-recovery", "validation-repair-adoption", "source-history-recovery", "source-history-normalization", "candidate-recovery", "candidate-observation-continuation", "whole-phase-candidate-recovery", "closure-recovery", "remaining-plan-adoption", "dependency-source-revision", "failed-phase-repair-adoption", "completion-policy-adoption", "repair-policy-adoption", "standalone-fix-validation-recovery", "delegate-task-validation-recovery")(options("kind"))) options.contains("participant")
            else !options.contains("participant"))) Consequence.unit
        else _invalid("unsupported family/kind or missing Human participant")
      occurred <- NativePreparationInput.instantC(options("occurred-at"))
      _ <- NativePreparationInput.collectionC(options("collection"))
      request <- if (options("family") == "RepositorySync" && options("kind") == "validation-continuation")
        readText(options("request")).flatMap { text => for {
          json <- io.circe.parser.parse(text).fold(error => _invalid(error.message), Consequence.success)
          target <- json.hcursor.get[io.circe.Json]("target").fold(error => _invalid(error.message), Consequence.success)
          _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncValidationContinuation.decodePublicAnyTarget(target)
            .fold(_invalid(_), _ => Consequence.unit)
          record <- new org.goldenport.record.io.RecordDecoder().json(text)
        } yield record }
        else if (options("family") == "GoalPhase" &&
          Set("candidate-recovery", "candidate-observation-continuation", "source-history-normalization")(options("kind")))
        readText(options("request")).flatMap { text => for {
          json <- io.circe.parser.parse(text).fold(error => _invalid(error.message), Consequence.success)
          target <- json.hcursor.get[io.circe.Json]("target").fold(error => _invalid(error.message), Consequence.success)
          _ <- (if (options("kind") == "candidate-recovery")
            org.simplemodeling.textus.smworkflow.admission.GoalPhaseCandidateRecovery.decodePublicTarget(target).map(_ => ())
          else if (options("kind") == "source-history-normalization") NativeReviewPreparation.sourceHistoryNormalizationTargetC(target)
            .map[Either[String, Unit]](_ => Right(())).fold(error => Left(error.toString), identity)
          else org.simplemodeling.textus.smworkflow.admission.GoalPhaseCandidateObservationContinuation.decodePublicTarget(target).map(_ => ()))
            .fold(_invalid(_), Consequence.success)
          record <- new org.goldenport.record.io.RecordDecoder().json(text)
        } yield record }
        else NativePreparationInput.readC(options("request"), readText)
      result <- if (options("family") == "RepositorySync" && options("kind") == "validation-continuation")
        readText(options("result")).flatMap { text => for {
          json <- io.circe.parser.parse(text).fold(error => _invalid(error.message), Consequence.success)
          rawtarget <- request.toJsonStringC.flatMap(raw => io.circe.parser.parse(raw).fold(e => _invalid(e.message), Consequence.success))
          targetjson <- rawtarget.hcursor.get[io.circe.Json]("target").fold(e => _invalid(e.message), Consequence.success)
          target <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncValidationContinuation.decodePublicAnyTarget(targetjson)
            .fold(_invalid(_), Consequence.success)
          _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncValidationContinuation.decodePublicAnyAnswer(target, json)
            .fold(_invalid(_), _ => Consequence.unit)
          record <- new org.goldenport.record.io.RecordDecoder().json(text)
        } yield record }
        else if (options("family") == "GoalPhase" && options("kind") == "review")
        readText(options("result")).flatMap { text => for {
          json <- io.circe.parser.parse(text).fold(error => _invalid(error.message), Consequence.success)
          _ <- org.simplemodeling.textus.smworkflow.admission.GoalPhasePurposeRepair.validatePublicResultJsonC(json)
          _ <- org.simplemodeling.textus.smworkflow.admission.IncrementalSbtDiagnosisRepair.validatePublicResultJsonC(json)
          record <- new org.goldenport.record.io.RecordDecoder().json(text)
        } yield record }
        else NativePreparationInput.readC(options("result"), readText)
      referenceRecord <- NativePreparationInput.readC(options("reference"), readText)
      executionRecord <- NativePreparationInput.readC(options("execution-evidence"), readText)
      reference <- summon[ValueReader[V.WorkflowArtifactReference]].readC(referenceRecord)
      execution <- summon[ValueReader[V.WorkflowExecutionEvidence]].readC(executionRecord)
      prepared <- _selected_c(options, request, result, reference, execution, occurred)
      payload <- prepared._2.getString(NativeExternalEvidence.storageField).map(Consequence.success)
        .getOrElse(_invalid("prepared row has no native payload"))
      row = Record.data("id" -> prepared._1, NativeExternalEvidence.storageField -> payload)
      bootstrap = Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))
    } yield bootstrap
    }
  } catch { case NonFatal(_) => _invalid("invalid explicit argument, file or typed input") }

  private def _purpose_test_termination_c(supplied: Map[String, String],
    readtext: String => Consequence[String]): Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readtext, Set("participant"))
    participant <- options.get("participant").map(Consequence.success)
      .getOrElse(_invalid("Purpose Test observation preparation requires the authenticated Session participant"))
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    description <- NativePreparationInput.readC(options("request"), readtext)
      .flatMap(summon[ValueReader[V.RepositorySyncValidationContinuationDescriptionResult]].readC)
    target <- A.anyTargetC(description.target).flatMap {
      case A.PurposeTestInterruptionTarget(value) if description.sessionId == value.sessionId &&
          description.componentInstance == value.componentInstance && description.choices == T.availableChoices(value) &&
          options("kind") == (if (T.isLegacy(value)) T.legacyObservationKind else T.observationKind) &&
          description.outcome == "adoption-required" && description.adoptionOperation == A.adoptionOperation =>
        Consequence.success(value)
      case _ => _invalid("Purpose Test observation requires its exact public description")
    }
    raw <- readtext(options("result"))
    observed <- (if (T.isLegacy(target)) _legacy_observation_parser.decode[T.Observation](raw)
      else io.circe.parser.decode[T.Observation](raw)).fold(error => _invalid(error.getMessage), Consequence.success)
    reference <- NativePreparationInput.readC(options("reference"), readtext).flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
    execution <- NativePreparationInput.readC(options("execution-evidence"), readtext).flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
    refs = execution.references.map(value => ContextReference(value.identity, value.revision))
    _ <- if (participant == target.context.participantIdentity && observed.target == target &&
        observed.reference == ContextReference(reference.identity, reference.revision) &&
        execution.workerIdentity.contains(observed.observer) && refs.size == observed.references.size &&
        refs.toSet == observed.references.toSet) Consequence.unit
      else _invalid("Purpose Test observation crosses its Session participant, description, observer, invocation, trace or as-run plan reference")
    _ <- (observed.hostPlanReference, observed.legacyBindingReference) match {
      case (Some(planref), None) => for {
        hosttext <- readtext(planref.identity)
        host <- io.circe.parser.decode[T.AsRunPlan](hosttext).fold(error => _invalid(error.getMessage), Consequence.success)
        _ <- if (T.matchesAsRunPlan(observed, host)) Consequence.unit
          else _invalid("Purpose Test description differs from the independently recorded as-run plan or its invocation, trace and PID")
      } yield ()
      case (None, Some(bindingref)) => for {
        bindingtext <- readtext(bindingref.identity)
        binding <- _legacy_observation_parser.decode[T.LegacyRun](bindingtext).fold(error => _invalid(error.getMessage), Consequence.success)
        _ <- if (T.matchesLegacyRun(observed, binding)) Consequence.unit
          else _invalid("Legacy Purpose Test archived invocation binding differs from its original target, trace or PID")
        trace <- readtext(observed.traceReference.identity)
        _ <- if (T.matchesLegacyTrace(observed, trace)) Consequence.unit
          else _invalid("Legacy Purpose Test trace requires exactly one matching CNCF Started and confirmed Terminal pair")
      } yield ()
      case _ => _invalid("Purpose Test observation must supply exactly its policy-specific provenance reference")
    }
    purpose = NativeExternalEvidence.purposeTestTerminationPurpose(target)
    identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
    encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
      purpose.identity, identity, reference.identity, reference.revision, options("issuer"), observed.observer,
      T.observationBinding(observed), occurred.toString))
    row = Record.data("id" -> NativeExternalEvidence.recordIdentity(purpose, identity), NativeExternalEvidence.storageField -> encoded)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  private def _legacy_commit_failure_c(supplied: Map[String, String], readtext: String => Consequence[String]): Consequence[Record] = {
    import io.circe.syntax.*
    for {
      options <- NativePreparationInput.optionsC(supplied, _required + "participant", readtext)
      occurred <- NativePreparationInput.instantC(options("occurred-at"))
      _ <- NativePreparationInput.collectionC(options("collection"))
      source <- readtext(options("request"))
      scope <- _legacy_observation_parser.decode[K.Scope](source).fold(e => _invalid(e.getMessage), Consequence.success)
      trace <- readtext(options("result"))
      observed <- K.observedC(scope, options("result"), trace)
      reference <- NativePreparationInput.readC(options("reference"), readtext)
        .flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
      execution <- NativePreparationInput.readC(options("execution-evidence"), readtext)
        .flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
      _ <- if (options("participant") == scope.participant && reference.identity == observed.trace &&
          reference.revision == "1" && execution.references.contains(reference) &&
          execution.references.exists(r => r.identity == options("request") && r.revision == "1"))
        Consequence.unit else _invalid("Legacy Git failure evidence crosses the trace, scope or participant")
      purpose = NativeExternalEvidence.Purpose.RepositoryLegacyCommitFailure
      key = K.key(scope)
      encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
        purpose.identity, key, observed.trace, "1", options("issuer"), scope.participant, observed.asJson, occurred.toString))
      row = Record.data("id" -> NativeExternalEvidence.recordIdentity(purpose, key), NativeExternalEvidence.storageField -> encoded)
    } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))
  }

  private def _standalone_publication_c(supplied: Map[String, String], readtext: String => Consequence[String]): Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readtext, Set("participant"))
    _ <- if (options.contains("participant")) Consequence.unit else _invalid("standalone recovery requires the Human participant")
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    description <- readtext(options("request")).flatMap(s => io.circe.parser.parse(s).fold(e => _invalid(e.message), Consequence.success))
    answer <- readtext(options("result")).flatMap(s => io.circe.parser.parse(s).fold(e => _invalid(e.message), Consequence.success))
    reference <- NativePreparationInput.readC(options("reference"), readtext).flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
    execution <- NativePreparationInput.readC(options("execution-evidence"), readtext).flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
    prepared <- NativeLocalPublicationRecoveryPreparation.prepareC(description, answer, reference, execution,
      options("participant"), options("issuer"), occurred)
    payload <- prepared._2.getString(NativeExternalEvidence.storageField).map(Consequence.success)
      .getOrElse(_invalid("standalone direction has no typed payload"))
    row = Record.data("id" -> prepared._1, NativeExternalEvidence.storageField -> payload)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  private def _repair_scope_c(supplied: Map[String, String], readtext: String => Consequence[String]): Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readtext, Set("participant"))
    _ <- if (options("family") == "RepositorySyncRepairScopeCorrection" && options("kind") == "adoption" &&
        options.contains("participant")) Consequence.unit else _invalid("repair scope correction requires its dedicated family, adoption kind and actual Human participant")
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    requesttext <- readtext(options("request"))
    requestjson <- io.circe.parser.parse(requesttext).fold(error => _invalid(error.message), Consequence.success)
    rawtarget <- requestjson.hcursor.get[io.circe.Json]("target").fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncRepairScopeCorrection.decodePublicTarget(rawtarget)
      .fold(_invalid(_), _ => Consequence.unit)
    request <- new org.goldenport.record.io.RecordDecoder().json(requesttext)
    resulttext <- readtext(options("result"))
    resultjson <- io.circe.parser.parse(resulttext).fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncRepairScopeCorrection.decodePublicAnswer(resultjson)
      .fold(_invalid(_), _ => Consequence.unit)
    result <- new org.goldenport.record.io.RecordDecoder().json(resulttext)
    description <- summon[ValueReader[V.RepositorySyncRepairScopeCorrectionDescriptionResult]].readC(request)
    answer <- summon[ValueReader[V.RepositorySyncRepairScopeCorrectionAnswer]].readC(result)
    reference <- NativePreparationInput.readC(options("reference"), readtext).flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
    execution <- NativePreparationInput.readC(options("execution-evidence"), readtext).flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
    prepared <- NativeRepositoryRepairScopeCorrectionPreparation.prepareC(description, answer, reference, execution,
      options("participant"), options("issuer"), occurred)
    payload <- prepared.record.getString(NativeExternalEvidence.storageField).map(Consequence.success)
      .getOrElse(_invalid("prepared repair scope row has no typed payload"))
    row = Record.data("id" -> prepared.recordIdentity, NativeExternalEvidence.storageField -> payload)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  private def _repair_budget_c(supplied: Map[String, String], readtext: String => Consequence[String]): Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readtext, Set("participant"))
    _ <- if (options("family") == "RepositorySync" && options("kind") == "repair-budget-continuation" &&
        options.contains("participant")) Consequence.unit
      else _invalid("repair budget continuation requires RepositorySync and its actual Human participant")
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    requesttext <- readtext(options("request"))
    requestjson <- io.circe.parser.parse(requesttext).fold(error => _invalid(error.message), Consequence.success)
    rawtarget <- requestjson.hcursor.get[io.circe.Json]("target").fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncRepairBudgetContinuation.decodePublicTarget(rawtarget)
      .fold(_invalid(_), _ => Consequence.unit)
    request <- new org.goldenport.record.io.RecordDecoder().json(requesttext)
    resulttext <- readtext(options("result"))
    resultjson <- io.circe.parser.parse(resulttext).fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncRepairBudgetContinuation.decodePublicAnswer(resultjson)
      .fold(_invalid(_), _ => Consequence.unit)
    result <- new org.goldenport.record.io.RecordDecoder().json(resulttext)
    description <- summon[ValueReader[V.RepositorySyncRepairBudgetContinuationDescriptionResult]].readC(request)
    answer <- summon[ValueReader[V.RepositorySyncRepairBudgetContinuationAnswer]].readC(result)
    reference <- NativePreparationInput.readC(options("reference"), readtext).flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
    execution <- NativePreparationInput.readC(options("execution-evidence"), readtext).flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
    prepared <- NativeRepositoryRepairBudgetContinuationPreparation.prepareC(description, answer, reference, execution,
      options("participant"), options("issuer"), occurred)
    payload <- prepared.record.getString(NativeExternalEvidence.storageField).map(Consequence.success)
      .getOrElse(_invalid("prepared repair budget row has no typed payload"))
    row = Record.data("id" -> prepared.recordIdentity, NativeExternalEvidence.storageField -> payload)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  private def _push_continuation_c(supplied: Map[String, String], readtext: String => Consequence[String]): Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readtext, Set("participant"))
    _ <- if (options("family") == "RepositorySync" && options("kind") == "push-continuation" &&
        options.contains("participant")) Consequence.unit
      else _invalid("push continuation requires RepositorySync and its actual Human participant")
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    requesttext <- readtext(options("request"))
    requestjson <- io.circe.parser.parse(requesttext).fold(error => _invalid(error.message), Consequence.success)
    rawtarget <- requestjson.hcursor.get[io.circe.Json]("target").fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncPushContinuation.decodePublicTarget(rawtarget)
      .fold(_invalid(_), _ => Consequence.unit)
    request <- new org.goldenport.record.io.RecordDecoder().json(requesttext)
    resulttext <- readtext(options("result"))
    resultjson <- io.circe.parser.parse(resulttext).fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncPushContinuation.decodePublicAnswer(resultjson)
      .fold(_invalid(_), _ => Consequence.unit)
    result <- new org.goldenport.record.io.RecordDecoder().json(resulttext)
    description <- summon[ValueReader[V.RepositorySyncPushContinuationDescriptionResult]].readC(request)
    answer <- summon[ValueReader[V.RepositorySyncPushContinuationAnswer]].readC(result)
    reference <- NativePreparationInput.readC(options("reference"), readtext).flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
    execution <- NativePreparationInput.readC(options("execution-evidence"), readtext).flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
    prepared <- NativeRepositoryPushContinuationPreparation.prepareC(description, answer, reference, execution,
      options("participant"), options("issuer"), occurred)
    payload <- prepared.record.getString(NativeExternalEvidence.storageField).map(Consequence.success)
      .getOrElse(_invalid("prepared push continuation row has no typed payload"))
    row = Record.data("id" -> prepared.recordIdentity, NativeExternalEvidence.storageField -> payload)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  private def _purpose_preparation_c(supplied: Map[String, String], readtext: String => Consequence[String]): Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readtext, Set("participant"))
    _ <- if (options("family") == "RepositorySync" && options("kind") == "purpose-preparation-continuation" &&
        options.contains("participant")) Consequence.unit else _invalid("preparation continuation requires its dedicated RepositorySync kind and actual Human participant")
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    requesttext <- readtext(options("request"))
    requestjson <- io.circe.parser.parse(requesttext).fold(error => _invalid(error.message), Consequence.success)
    rawtarget <- requestjson.hcursor.get[io.circe.Json]("target").fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncPurposePreparationContinuation.validatePublicTarget(rawtarget)
      .fold(_invalid(_), _ => Consequence.unit)
    request <- new org.goldenport.record.io.RecordDecoder().json(requesttext)
    resulttext <- readtext(options("result"))
    resultjson <- io.circe.parser.parse(resulttext).fold(error => _invalid(error.message), Consequence.success)
    _ <- org.simplemodeling.textus.smworkflow.admission.RepositorySyncPurposePreparationContinuation.validatePublicAnswer(rawtarget, resultjson)
      .fold(_invalid(_), _ => Consequence.unit)
    result <- new org.goldenport.record.io.RecordDecoder().json(resulttext)
    description <- summon[ValueReader[V.RepositorySyncPurposePreparationContinuationDescriptionResult]].readC(request)
    answer <- summon[ValueReader[V.RepositorySyncPurposePreparationContinuationAnswer]].readC(result)
    reference <- NativePreparationInput.readC(options("reference"), readtext).flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
    execution <- NativePreparationInput.readC(options("execution-evidence"), readtext).flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
    prepared <- NativeRepositoryPurposePreparationContinuationPreparation.prepareC(description, answer, reference, execution,
      options("participant"), options("issuer"), occurred)
    payload <- prepared.record.getString(NativeExternalEvidence.storageField).map(Consequence.success)
      .getOrElse(_invalid("prepared repair scope row has no typed payload"))
    row = Record.data("id" -> prepared.recordIdentity, NativeExternalEvidence.storageField -> payload)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  private def _prerequisite_recovery_c(supplied: Map[String, String], readText: String => Consequence[String]):
    Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readText, Set("participant"))
    _ <- if (options("family") == "GoalPhase" && options.contains("participant")) Consequence.unit
      else _invalid("prerequisite publication recovery requires GoalPhase and its independent Human participant")
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    request <- NativePreparationInput.readC(options("request"), readText)
    result <- NativePreparationInput.readC(options("result"), readText)
    referencerecord <- NativePreparationInput.readC(options("reference"), readText)
    executionrecord <- NativePreparationInput.readC(options("execution-evidence"), readText)
    description <- summon[ValueReader[V.GoalPhasePrerequisitePublicationRecoveryDescriptionResult]].readC(request)
    input <- summon[ValueReader[V.GoalPhasePrerequisitePublicationRecoveryInput]].readC(result)
    reference <- summon[ValueReader[V.WorkflowArtifactReference]].readC(referencerecord)
    execution <- summon[ValueReader[V.WorkflowExecutionEvidence]].readC(executionrecord)
    prepared <- NativePrerequisitePublicationRecoveryPreparation.prepareC(description, input, reference, execution,
      options("participant"), options("issuer"), occurred)
    payload <- prepared.record.getString(NativeExternalEvidence.storageField).map(Consequence.success)
      .getOrElse(_invalid("prepared prerequisite recovery row has no native payload"))
    row = Record.data("id" -> prepared.recordIdentity, NativeExternalEvidence.storageField -> payload)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  private def _prerequisite_observation_c(supplied: Map[String, String], readText: String => Consequence[String]):
      Consequence[Record] = for {
    options <- NativePreparationInput.optionsC(supplied, _required, readText, Set("participant"))
    _ <- if (options("family") == "GoalPhase" && options.contains("participant")) Consequence.unit
      else _invalid("publication observation requires its GoalPhase participant")
    occurred <- NativePreparationInput.instantC(options("occurred-at"))
    _ <- NativePreparationInput.collectionC(options("collection"))
    requesttext <- readText(options("request"))
    requestjson <- io.circe.parser.parse(requesttext).left.map(_.message).flatMap(M.normalizePublicJson)
      .fold(_invalid(_), Consequence.success)
    request <- new org.goldenport.record.io.RecordDecoder().json(requesttext)
    target <- _publication_observation_target_c(request, requestjson)
    raw <- readText(options("result"))
    observation <- io.circe.parser.parse(raw).left.map(_.message).flatMap(
      _.as[org.simplemodeling.textus.smworkflow.admission.GoalPhasePrerequisitePublicationUnknownRecovery.Observation].left.map(_.message))
      .fold(_invalid(_), Consequence.success)
    reference <- NativePreparationInput.readC(options("reference"), readText).flatMap(summon[ValueReader[V.WorkflowArtifactReference]].readC)
    execution <- NativePreparationInput.readC(options("execution-evidence"), readText).flatMap(summon[ValueReader[V.WorkflowExecutionEvidence]].readC)
    _ <- if (observation.scope == org.simplemodeling.textus.smworkflow.admission.GoalPhasePrerequisitePublicationUnknownRecovery.scopeOf(target) &&
        observation.scope.participant == options("participant") && reference.identity == observation.reference.identity &&
        reference.revision == observation.reference.revision && execution.workerIdentity.contains(options("participant"))) Consequence.unit
      else _invalid("publication observation crosses the actual description, source or independent observer reference")
    prepared <- NativePrerequisitePublicationRecoveryPreparation.prepareObservationC(observation, options("issuer"), occurred)
    payload <- prepared.record.getString(NativeExternalEvidence.storageField).map(Consequence.success)
      .getOrElse(_invalid("prepared publication observation has no native payload"))
    row = Record.data("id" -> prepared.recordIdentity, NativeExternalEvidence.storageField -> payload)
  } yield Record.data("datastore" -> Vector(Record.data("collection" -> options("collection"), "records" -> Vector(row))))

  /** The closed target schema selects one actual public description. A source
    * description binds the writer observation to its retained Wait origin. */
  private def _publication_observation_target_c(request: Record, raw: io.circe.Json): Consequence[U.Target] = for {
    version <- raw.hcursor.downField("target").get[String]("schemaVersion").fold(error => _invalid(error.message), Consequence.success)
    operation = if (version == U.schema) "recoveryOperation" else "adoptionOperation"
    _ <- if ((version == U.schema || version == R.waitSchema) && raw.asObject.exists(fields =>
        fields.keys.toSet == Set("sessionId", "outcome", "message", "componentInstance", "target", "choices", operation) &&
          fields.values.forall(value => !value.isNull))) Consequence.unit
      else _invalid("publication observation requires one closed prerequisite or v6 source description")
    target <- if (version == U.schema) for {
      description <- summon[ValueReader[V.GoalPhasePrerequisitePublicationRecoveryDescriptionResult]].readC(request)
      target <- U.targetC(description.target)
    } yield target else for {
      description <- summon[ValueReader[V.GoalPhaseDependencySourceRevisionDescriptionResult]].readC(request)
      source <- R.targetC(description.target)
      origin <- source.waitOrigin.map(Consequence.success).getOrElse(_invalid("v6 source description has no retained Wait origin"))
      _ <- if (source.schemaVersion == R.waitSchema && U.targetValid(origin) &&
          description.sessionId == source.sessionId && description.componentInstance == origin.componentInstance &&
          description.outcome == "direction-required" && description.choices == R.choicesFor(source) &&
          description.adoptionOperation == R.adoptionOperation) Consequence.unit
        else _invalid("publication observation crosses its complete v6 source description")
    } yield origin
  } yield target

  private def _selected_c(options: Map[String, String], request: Record, result: Record,
    reference: V.WorkflowArtifactReference, execution: V.WorkflowExecutionEvidence,
    occurred: Instant): Consequence[(String, Record)] = {
    val human = options("kind") == "human"
    val issuer = options("issuer")
    val participant = options.getOrElse("participant", "")
    def goalReview(context: V.WorkflowReviewContext): Consequence[(String, Record)] = for {
      _ <- org.simplemodeling.textus.smworkflow.admission.GoalPhasePurposeRepair.validatePublicResultC(result)
      followup <- org.simplemodeling.textus.smworkflow.admission.GoalPhaseReviewFollowup.fromResultC(result)
      advisory <- org.simplemodeling.textus.smworkflow.admission.GoalPhaseNativeWork.AdvisorySelection.fromResultC(result)
      answer <- summon[ValueReader[V.GoalPhaseWorkResult]].readC(result)
      prepared <- NativeReviewPreparation.goalC(context, answer, reference, execution, issuer, occurred, followup, advisory)
    } yield (prepared.recordIdentity, prepared.record)
    def repositoryReview(context: V.WorkflowReviewContext): Consequence[(String, Record)] = for {
      answer <- summon[ValueReader[V.RepositorySyncNativeMergeReviewResult]].readC(result)
      prepared <- NativeReviewPreparation.repositoryC(context, answer, reference, execution, issuer, occurred)
    } yield (prepared.recordIdentity, prepared.record)
    def goalHuman(context: V.WorkflowHumanDecisionContext): Consequence[(String, Record)] = for {
      answer <- summon[ValueReader[V.GoalPhaseOrderedDecisionAnswer]].readC(result)
      prepared <- NativeHumanDecisionPreparation.goalC(context, answer, reference, execution, participant, issuer, occurred)
    } yield (prepared.recordIdentity, prepared.record)
    def repositoryHuman(context: V.WorkflowHumanDecisionContext): Consequence[(String, Record)] = for {
      answer <- summon[ValueReader[V.RepositorySyncHumanConflictAnswer]].readC(result)
      prepared <- NativeHumanDecisionPreparation.repositoryC(context, answer, reference, execution, participant, issuer, occurred)
    } yield (prepared.recordIdentity, prepared.record)
    def repositoryPolicyHuman(context: V.WorkflowHumanDecisionContext): Consequence[(String, Record)] = for {
      answer <- summon[ValueReader[V.RepositorySyncPolicyDecisionAnswer]].readC(result)
      prepared <- NativeHumanDecisionPreparation.repositoryPolicyC(context, answer, reference, execution, participant, issuer, occurred)
    } yield (prepared.recordIdentity, prepared.record)
    options("family") match {
      case "GoalPhase" | "GoalTask" | "DelegateTask" if options("kind") == "completion-record-closure" => for {
        description <- summon[ValueReader[V.CompletionRecordClosureView]].readC(request)
        answer <- summon[ValueReader[V.CompletionRecordClosureInput]].readC(result)
        prepared <- NativeCompletionRecordClosurePreparation.prepareC(description, answer, reference, execution, participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "DelegateTask" if options("kind") == "adoption" => for {
        context <- summon[ValueReader[V.DelegateTaskAdoptionContext]].readC(request)
        observation <- summon[ValueReader[V.DelegateTaskObservationInput]].readC(result)
        prepared <- NativeDelegateTaskAdoptionPreparation.prepareC(context, observation, reference, execution, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "DelegateTask" if options("kind") == "review" => for {
        output <- summon[ValueReader[V.DelegateTaskView]].readC(request)
        _ <- _kind_c(output.kind, false)
        context <- _one_c(output.reviewContext.toVector)
        answer <- summon[ValueReader[V.DelegateTaskWorkResult]].readC(result)
        prepared <- NativeReviewPreparation.delegateC(context, answer, reference, execution, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalTask" if options("kind") == "review" => for {
        output <- summon[ValueReader[V.GoalTaskView]].readC(request)
        _ <- _kind_c(output.kind, false)
        context <- _one_c(output.reviewContext.toVector)
        answer <- summon[ValueReader[V.GoalTaskWorkResult]].readC(result)
        prepared <- NativeReviewPreparation.taskC(context, answer, reference, execution, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalTask" | "DelegateTask" if options("kind") == "selected-validation-continuation" => for {
        description <- summon[ValueReader[V.BoundedValidationContinuationView]].readC(request)
        answer <- summon[ValueReader[V.BoundedValidationContinuationInput]].readC(result)
        prepared <- NativeReviewPreparation.selectedValidationContinuationC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalTask" if options("kind") == "validation-continuation" => for {
        description <- summon[ValueReader[V.GoalTaskValidationContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalTaskValidationContinuationInput]].readC(result)
        prepared <- NativeReviewPreparation.taskValidationContinuationC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalTask" if options("kind") == "repair-continuation" => for {
        description <- summon[ValueReader[V.GoalTaskRepairContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalTaskRepairContinuationInput]].readC(result)
        prepared <- NativeReviewPreparation.taskRepairContinuationC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "StandaloneFix" if options("kind") == "repair-continuation" => for {
        description <- summon[ValueReader[V.GoalTaskRepairContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalTaskRepairContinuationInput]].readC(result)
        prepared <- NativeReviewPreparation.standaloneFixRepairContinuationC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "DelegateTask" if options("kind") == "semantic-continuation" => for {
        description <- summon[ValueReader[V.DelegateTaskSemanticContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.DelegateTaskSemanticContinuationInput]].readC(result)
        prepared <- NativeReviewPreparation.delegateTaskSemanticContinuationC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "DelegateTask" if options("kind") == "review-continuation" => for {
        description <- summon[ValueReader[V.DelegateTaskReviewContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.DelegateTaskReviewContinuationInput]].readC(result)
        prepared <- NativeReviewPreparation.delegateTaskReviewContinuationC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "DelegateTask" if options("kind") == "repair-continuation" => for {
        description <- summon[ValueReader[V.GoalTaskRepairContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalTaskRepairContinuationInput]].readC(result)
        prepared <- NativeReviewPreparation.delegateTaskRepairContinuationC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalTask" if options("kind") == "malformed-issued-work-recovery" => for {
        description <- summon[ValueReader[V.GoalTaskMalformedIssuedWorkRecoveryDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalTaskMalformedIssuedWorkRecoveryInput]].readC(result)
        prepared <- NativeRetainedWorkRecoveryPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "DelegateTask" if options("kind") == "delegate-task-validation-recovery" => for {
        description <- summon[ValueReader[V.DelegateTaskValidationRecoveryView]].readC(request)
        answer <- summon[ValueReader[V.DelegateTaskValidationRecoveryInput]].readC(result)
        _ <- if (description.outcome == "decision-required" && answer.reference == reference &&
          execution.workerIdentity.contains(participant) && NativePreparationInput.exact(issuer) && occurred != null)
          Consequence.unit else _invalid("Recovery preparation requires exact description, host evidence reference and participant")
        target <- org.simplemodeling.textus.smworkflow.admission.DelegateTaskValidationRecovery.targetC(description.target)
        supplied <- org.simplemodeling.textus.smworkflow.admission.DelegateTaskValidationRecovery.targetC(answer.target)
        proof <- org.simplemodeling.textus.smworkflow.admission.DelegateTaskValidationRecovery.proofC(answer.proof)
        _ <- if (target == supplied && answer.sessionId == target.sessionId && description.sessionId == target.sessionId &&
          answer.participant == participant && target.participant == participant) Consequence.unit
          else _invalid("Recovery evidence crosses its described Session or participant")
        binding <- org.simplemodeling.textus.smworkflow.admission.DelegateTaskValidationRecovery.bindingC(target, proof,
          participant, ContextReference(reference.identity, reference.revision))
        purpose = NativeExternalEvidence.Purpose.DelegateTaskValidationRecovery
        identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
        encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
          purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurred.toString))
      } yield (NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
      case "StandaloneFix" if options("kind") == "standalone-fix-validation-recovery" => for {
        description <- summon[ValueReader[V.StandaloneFixValidationRecoveryDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.StandaloneFixValidationRecoveryInput]].readC(result)
        _ <- if (description != null && answer != null && reference != null && execution != null &&
          description.status == "decision-required" && description.choices == StandaloneFixValidationRecovery.choices &&
          answer.reference == reference && execution.workerIdentity.contains(participant) &&
          NativePreparationInput.exact(issuer) && occurred != null) Consequence.unit
          else _invalid("standalone validation recovery requires its actual description, Human reference, worker, issuer and time")
        target <- StandaloneFixValidationRecovery.targetC(description.target)
        supplied <- StandaloneFixValidationRecovery.targetC(answer.target)
        _ <- if (target == supplied && description.sessionId == target.sessionId && answer.sessionId == target.sessionId &&
          participant == target.participant) Consequence.unit
          else _invalid("standalone validation recovery crosses the exact described target or Human participant")
        binding <- StandaloneFixValidationRecovery.bindingC(target.componentInstance, target, answer.choice,
          answer.rationale, participant, ContextReference(reference.identity, reference.revision))
        purpose = NativeExternalEvidence.Purpose.StandaloneValidationRecovery
        identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
        encoded <- NativeExternalEvidence.encodeStorageC(NativeExternalEvidence.Evidence(NativeExternalEvidence.schema,
          purpose.identity, identity, reference.identity, reference.revision, issuer, participant, binding, occurred.toString))
      } yield (NativeExternalEvidence.recordIdentity(purpose, identity), Record.data(NativeExternalEvidence.storageField -> encoded))
      case "StandaloneFix" if options("kind") == "review" => for {
        output <- summon[ValueReader[V.StandaloneFixView]].readC(request)
        _ <- _kind_c(output.kind, false)
        context <- _one_c(output.reviewContext.toVector)
        answer <- summon[ValueReader[V.StandaloneFixWorkResult]].readC(result)
        prepared <- NativeReviewPreparation.standaloneC(context, answer, reference, execution, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "release-repair-continuation" => for {
        description <- summon[ValueReader[V.GoalPhaseReleaseRepairContinuationDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseReleaseRepairContinuationRecoveryInput]].readC(result)
        prepared <- NativeReleaseRepairPreparation.prepareC(description, input, reference, execution, participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "review-purpose-repair" => for {
        description <- summon[ValueReader[V.GoalPhaseReviewPurposeRepairDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseReviewPurposeRepairInput]].readC(result)
        prepared <- NativeLegacyPurposeRepairPreparation.prepareC(description, input, reference, execution, participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "completion-policy-adoption" => for {
        description <- summon[ValueReader[V.GoalPhaseCompletionPolicyDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseCompletionPolicyAdoptionInput]].readC(result)
        prepared <- NativeCompletionPolicyPreparation.prepareC(description, input, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "repair-policy-adoption" => for {
        description <- summon[ValueReader[V.GoalPhaseRepairPolicyDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseRepairPolicyAdoptionInput]].readC(result)
        prepared <- NativeRepairPolicyPreparation.prepareC(description, input, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "failed-phase-repair-adoption" => for {
        description <- summon[ValueReader[V.GoalPhaseFailedPhaseRepairDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseFailedPhaseRepairAdoptionInput]].readC(result)
        prepared <- NativeFailedPhaseRepairPreparation.prepareC(description, input, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "validation-repair-adoption" => for {
        description <- summon[ValueReader[V.GoalPhaseValidationRepairDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseValidationRepairAdoptionInput]].readC(result)
        prepared <- NativeValidationRepairPreparation.prepareC(description, input, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "closure-recovery" => for {
        description <- summon[ValueReader[V.GoalPhaseClosureRecoveryDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalPhaseClosureRecoveryAnswer]].readC(result)
        prepared <- NativeClosureRecoveryPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "dependency-source-revision" => for {
        description <- summon[ValueReader[V.GoalPhaseDependencySourceRevisionDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseDependencySourceRevisionAdoptionInput]].readC(result)
        prepared <- NativeDependencySourceRevisionPreparation.prepareC(description, input, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "remaining-plan-adoption" => for {
        description <- summon[ValueReader[V.GoalPhaseRemainingPlanDescriptionResult]].readC(request)
        input <- summon[ValueReader[V.GoalPhaseRemainingPlanAdoptionInput]].readC(result)
        prepared <- NativeRemainingPlanPreparation.prepareC(description, input, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "validation-recovery" => for {
        description <- summon[ValueReader[V.GoalPhaseValidationRecoveryDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalPhaseValidationRecoveryAnswer]].readC(result)
        prepared <- NativeValidationRecoveryPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "whole-phase-candidate-recovery" => for {
        description <- summon[ValueReader[V.GoalPhaseWholePhaseCandidateRecoveryDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalPhaseWholePhaseCandidateRecoveryAnswer]].readC(result)
        prepared <- NativeWholePhaseCandidateRecoveryPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "candidate-recovery" => for {
        description <- summon[ValueReader[V.GoalPhaseCandidateRecoveryDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalPhaseCandidateRecoveryAnswer]].readC(result)
        prepared <- NativeCandidateRecoveryPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "candidate-observation-continuation" => for {
        description <- summon[ValueReader[V.GoalPhaseCandidateObservationContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalPhaseCandidateObservationContinuationAnswer]].readC(result)
        prepared <- NativeCandidateObservationContinuationPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "source-history-recovery" => for {
        description <- summon[ValueReader[V.GoalPhaseSourceHistoryRecoveryDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalPhaseSourceHistoryRecoveryAnswer]].readC(result)
        prepared <- NativeSourceHistoryRecoveryPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" if options("kind") == "source-history-normalization" => for {
        description <- summon[ValueReader[V.GoalPhaseSourceHistoryNormalizationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.GoalPhaseSourceHistoryNormalizationAnswer]].readC(result)
        prepared <- NativeSourceHistoryNormalizationPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "GoalPhase" => for {
        output <- summon[ValueReader[V.GoalPhaseAdvanceResult]].readC(request)
        _ <- _kind_c(output.kind, human)
        _ <- if ((if (human) output.human.size + output.repositoryHuman.size else output.work.toVector.flatMap(_.review).size + output.repositoryReview.size) == 1) Consequence.unit
          else _invalid("Goal assigned context is absent or ambiguous")
        prepared <- if (human) {
          val own = output.human.toVector.flatMap(_.humanDecisionContext)
          val child = output.repositoryHuman.toVector.flatMap(_.humanDecisionContext)
          _one_c(own ++ child).flatMap(context =>
            if (own.nonEmpty && output.resultType.contains("GoalPhaseOrderedDecisionAnswer")) goalHuman(context)
            else if (child.nonEmpty && output.resultType.contains("RepositorySyncHumanConflictAnswer")) repositoryHuman(context)
            else if (child.nonEmpty && output.resultType.contains("RepositorySyncPolicyDecisionAnswer")) repositoryPolicyHuman(context)
            else _invalid("Goal Human result type differs from its assigned context"))
        } else {
          val own = output.work.toVector.flatMap(_.review).flatMap(_.reviewContext)
          val child = output.repositoryReview.toVector.flatMap(_.reviewContext)
          _one_c(own ++ child).flatMap(context =>
            if (own.nonEmpty && output.work.exists(w => w.kind == "ReviewStep" || w.kind == "ReviewPhase") &&
                output.resultType.contains(GoalPhaseNativeWork.resultCodec.typeIdentity) &&
                context.completion.typeIdentity == GoalPhaseNativeWork.resultCodec.typeIdentity) goalReview(context)
            else if (child.nonEmpty && output.resultType.contains(RepositorySyncNativeMergeReview.resultCodec.typeIdentity) &&
                context.completion.typeIdentity == RepositorySyncNativeMergeReview.resultCodec.typeIdentity) repositoryReview(context)
            else _invalid("Goal review result type differs from its assigned context"))
        }
      } yield prepared
      case "RepositorySync" if options("kind") == "validation-continuation" => for {
        description <- summon[ValueReader[V.RepositorySyncValidationContinuationDescriptionResult]].readC(request)
        answer <- summon[ValueReader[V.RepositorySyncValidationContinuationAnswer]].readC(result)
        prepared <- NativeRepositoryValidationContinuationPreparation.prepareC(description, answer, reference, execution,
          participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case "RepositorySync" => for {
        output <- summon[ValueReader[V.RepositorySyncAdvanceResult]].readC(request)
        _ <- _kind_c(output.kind, human)
        prepared <- if (human && output.resultType.contains("RepositorySyncHumanConflictAnswer"))
          _one_c(output.human.toVector.flatMap(_.humanDecisionContext)).flatMap(repositoryHuman)
          else if (human && output.resultType.contains("RepositorySyncPolicyDecisionAnswer"))
            _one_c(output.human.toVector.flatMap(_.humanDecisionContext)).flatMap(repositoryPolicyHuman)
          else if (!human && output.resultType.contains(RepositorySyncNativeMergeReview.resultCodec.typeIdentity))
            _one_c(output.review.toVector.flatMap(_.reviewContext)).flatMap(repositoryReview)
          else _invalid("Repository result type differs from its assigned context")
      } yield prepared
      case "SplitPhase" => for {
        output <- summon[ValueReader[V.SplitPhaseAdvanceResult]].readC(request)
        _ <- _kind_c(output.kind, human)
        _ <- if (human && output.resultType.contains("SplitPhaseHumanDirectionAnswer")) Consequence.unit
          else _invalid("Split result type differs from its assigned Human context")
        _ <- if (output.scopeHuman.size + output.reasoningHuman.size == 1) Consequence.unit
          else _invalid("Split assigned context is absent or ambiguous")
        context <- _one_c(output.scopeHuman.toVector.flatMap(_.humanDecisionContext) ++ output.reasoningHuman.toVector.flatMap(_.humanDecisionContext))
        _ <- if ((if (output.scopeHuman.nonEmpty) NativeHumanDecisionQuestionWire.inputType(context.question).contains(SplitPhaseNativeHumanDirection.inputCodec.typeIdentity)
          else NativeHumanDecisionQuestionWire.inputType(context.question).contains(SplitPhaseReasoningHumanDirection.inputCodec.typeIdentity))) Consequence.unit
          else _invalid("Split Human source differs from its assigned kind")
        answer <- summon[ValueReader[V.SplitPhaseHumanDirectionAnswer]].readC(result)
        prepared <- NativeHumanDecisionPreparation.splitC(context, answer, reference, execution, participant, issuer, occurred)
      } yield (prepared.recordIdentity, prepared.record)
      case _ => _invalid("unsupported family")
    }
  }

  private def _one_c[A](values: Vector[A]): Consequence[A] = if (values.size == 1 && values.head != null)
    Consequence.success(values.head) else _invalid("assigned context is absent or ambiguous")
  private def _kind_c(kind: String, human: Boolean): Consequence[Unit] =
    if (kind == (if (human) "Human" else "Request")) Consequence.unit else _invalid("output is not the declared assigned kind")
  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("External evidence input " + reason)
}
