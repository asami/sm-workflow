package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import scala.util.control.NonFatal
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.datastore.{ComponentDataStore, DataStore}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.configuration.{ConfigurationValue, ResolvedConfiguration}
import org.simplemodeling.model.datatype.EntityCollectionId
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import RepositorySyncPurposeTestInterruption as T
import RepositorySyncLegacyCommitFailure as K

/** Read-only ingress for independently issued development-host evidence.
  * The owning host provisions records through normal Subsystem storage setup.
  * Completion operations cannot issue these records. Configuration selects the
  * trusted issuer/read destination; it is not evidence, consent or a grant.
  * @since   Oct.  7, 2026
  *  version Oct. 27, 2026
  *  version Nov. 20, 2026
  *  version Nov. 27, 2026
  * @version Dec. 15, 2026
  */
private[smworkflow] object NativeExternalEvidence {
  val prefix = "sm-workflow.external-evidence."
  val schema = "sm-workflow.native-external-evidence.v7"
  val storageField = "nativeExternalEvidencePayload"
  private val storagePrefix = schema + ":"
  enum Purpose(val identity: String) {
    case SplitStart extends Purpose(SplitPhaseTypedStartHumanVerification.purpose)
    case SplitAnswer extends Purpose(SplitPhaseHumanAnswerVerification.purpose)
    case CompletionRecordClosure extends Purpose(CompletionRecordContinuation.purpose)
    case WorkflowForceClosure extends Purpose(org.simplemodeling.textus.smworkflow.admission.WorkflowForceClosure.purpose)
    case DelegateAdoption extends Purpose("delegate-task-requester-artifact-adoption")
    case StandaloneReview extends Purpose("standalone-fix-independent-review")
    case StandaloneValidationRecovery extends Purpose("standalone-fix-validation-recovery")
    case StandaloneFixRepairContinuation extends Purpose("standalone-fix-repair-continuation")
    case DelegateTaskValidationRecovery extends Purpose("delegate-task-validation-recovery")
    case GoalTaskMalformedIssuedWorkRecovery extends Purpose("goal-task-malformed-issued-work-recovery")
    case GoalTaskMalformedIssuedWorkNonexecution extends Purpose("goal-task-malformed-issued-work-nonexecution")
    case GoalTaskValidationContinuation extends Purpose("goal-task-validation-continuation")
    case GoalTaskRepairContinuation extends Purpose("goal-task-repair-continuation")
    case DelegateTaskRepairContinuation extends Purpose("delegate-task-repair-continuation")
    case DelegateTaskSemanticContinuation extends Purpose("delegate-task-semantic-continuation")
    case DelegateTaskReviewContinuation extends Purpose("delegate-task-review-continuation")
    case DelegateTaskRequestReconstruction extends Purpose("delegate-task-request-reconstruction")
    case InventoryAuthority extends Purpose(GoalPhaseInventoryAuthority.purpose)
    case GoalReview extends Purpose("goal-phase-independent-review")
    case RepositoryReview extends Purpose("repository-sync-independent-review")
    case StepClosure extends Purpose("goal-phase-step-closure")
    case PhaseClosure extends Purpose("goal-phase-repository-closure")
    case RepositoryEffect extends Purpose("repository-sync-effect")
    case RepositoryHuman extends Purpose(RepositorySyncHumanConflict.purpose)
    case RepositoryPolicyHuman extends Purpose(RepositorySyncPolicyDecision.purpose)
    case GoalHuman extends Purpose(GoalPhaseOrderedHumanDecision.purpose)
    case SourceHistoryRecovery extends Purpose(GoalPhaseSourceHistoryRecovery.purpose)
    case SourceHistoryNormalization extends Purpose(GoalPhaseSourceHistoryNormalization.purpose)
    case RepositoryValidationContinuation extends Purpose(RepositorySyncValidationContinuation.purpose)
    case RepositoryPurposeTestTermination extends Purpose(T.observationPurpose)
    case RepositoryPurposeTestLegacyTermination extends Purpose(T.legacyObservationPurpose)
    case RepositoryPurposePreparationContinuation extends Purpose(RepositorySyncPurposePreparationContinuation.purpose)
    case RepositoryRepairScopeCorrection extends Purpose(RepositorySyncRepairScopeCorrection.purpose)
    case RepositoryRepairBudgetContinuation extends Purpose(RepositorySyncRepairBudgetContinuation.purpose)
    case RepositoryPushContinuation extends Purpose(RepositorySyncPushContinuation.purpose)
    case RepositoryLegacyCommitFailure extends Purpose(K.purpose)
    case CandidateRecovery extends Purpose(GoalPhaseCandidateRecovery.purpose)
    case CandidateObservationContinuation extends Purpose(GoalPhaseCandidateObservationContinuation.purpose)
    case WholePhaseCandidateRecovery extends Purpose(GoalPhaseWholePhaseCandidateRecovery.purpose)
    case ValidationRecovery extends Purpose(GoalPhaseValidationRecovery.purpose)
    case ClosureRecovery extends Purpose(GoalPhaseClosureRecovery.purpose)
    case RemainingPlanAdoption extends Purpose(GoalPhaseRemainingPlanAdoption.purpose)
    case DependencyFormalRelease extends Purpose(GoalPhaseFormalReleaseEvidence.purpose)
    case DependencySourceRevision extends Purpose(GoalPhaseDependencySourceRevision.purpose)
    case PrerequisitePublicationRecovery extends Purpose(GoalPhasePrerequisitePublicationRecovery.purpose)
    case PrerequisitePublicationObservation extends Purpose(GoalPhasePrerequisitePublicationUnknownRecovery.observationPurpose)
    case StandalonePublicationRecovery extends Purpose(LocalPublicationRecovery.purpose)
    case ReviewPurposeRepair extends Purpose(GoalPhaseLegacyPurposeRepairContinuation.purpose)
    case ReleaseRepairContinuation extends Purpose(GoalPhaseReleaseRepairContinuation.purpose)
    case FailedPhaseRepairAdoption extends Purpose(GoalPhaseFailedPhaseRepairAdoption.purpose)
    case ValidationRepairAdoption extends Purpose(GoalPhaseValidationRepairAdoption.purpose)
    case CompletionPolicyAdoption extends Purpose(GoalPhaseCompletionPolicyAdoption.purpose)
    case RepairPolicyAdoption extends Purpose(GoalPhaseRepairPolicyAdoption.purpose)
  }
  final case class Declaration(storeName: String, collection: DataStore.CollectionId, issuer: String)
  def purposeTestTerminationPurpose(target: T.Target): Purpose =
    if (T.isLegacy(target)) Purpose.RepositoryPurposeTestLegacyTermination else Purpose.RepositoryPurposeTestTermination

  final case class Evidence(schemaVersion: String, purpose: String, lookupIdentity: String,
    reference: String, revision: String, issuer: String, participant: String,
    binding: Json, occurredAt: String)
  private given Encoder[Evidence] = deriveEncoder
  private given Decoder[Evidence] = deriveDecoder
  final case class Observed(evidence: Evidence, occurredAt: Instant)

  def recordIdentity(purpose: Purpose, identity: String): String =
    purpose.identity + ":" + URLEncoder.encode(identity, UTF_8)
  def encodeStorageC(value: Evidence): Consequence[String] = for {
    _ <- validateC(value)
    purpose <- purposeC(value.purpose)
    scope <- selectedC(purpose, value.binding)
    wire = storagePrefix + value.copy(binding = scope).asJson.noSpaces
  } yield wire
  def decodeStorageC(raw: String): Consequence[Evidence] = {
    val parsed = for {
      text <- Option(raw).toRight("Native host evidence storage is absent")
      _ <- Either.cond(text.startsWith(storagePrefix), (), "Native host evidence storage version is unsupported")
      stored <- io.circe.parser.parse(text.substring(storagePrefix.length)).left.map(_.message)
      value <- stored.as[Evidence].left.map(_.message)
      _ <- Either.cond(value.schemaVersion == schema, (), "Native host evidence schema is unsupported")
      purpose <- Purpose.values.find(_.identity == value.purpose).toRight("Native host evidence purpose is unsupported")
      answer <- selectedC(purpose, value.binding).map[Either[String, Json]](Right(_)).fold(error => Left(error.toString), identity)
    } yield value.copy(binding = answer)
    parsed.fold(Consequence.stateConflict(_), Consequence.success)
  }
  private def validateC(value: Evidence): Consequence[Unit] =
    if (value == null || value.schemaVersion != schema || !Purpose.values.exists(_.identity == value.purpose) ||
        !Vector(value.lookupIdentity, value.reference, value.revision, value.issuer, value.participant).forall(exact) ||
        value.binding == null || value.binding.isNull)
      Consequence.stateConflict("Native host evidence is incomplete")
    else Consequence.unit

  def decodeDeclarationC(host: ResolvedConfiguration): Consequence[Declaration] =
    if (host == null) Consequence.configurationInvalid("Native host evidence read declaration is absent")
    else for {
      store <- stringC(host, "store-name")
      collection <- stringC(host, "record-collection")
      issuer <- declaredIssuerC(host)
      _ <- if (ComponentDataStore.Request.forComponent(SmWorkflowComponent.componentId, store).normalizedName == store)
        Consequence.unit else Consequence.configurationInvalid("Native host evidence store is not canonical")
      id <- EntityCollectionId.parse(collection)
      _ <- if (id.print == collection) Consequence.unit
        else Consequence.configurationInvalid("Native host evidence collection is not canonical")
    } yield Declaration(store, DataStore.CollectionId.EntityStore(id), issuer)

  def declaredIssuerC(host: ResolvedConfiguration): Consequence[String] =
    stringC(host, "issuer")

  def bindC(host: ResolvedConfiguration, workflow: GoalPhaseRuntimeParameters.Persistence): Consequence[Reader] = for {
    declaration <- decodeDeclarationC(host)
    _ <- if (declaration.storeName == workflow.configuration.workflowStore.name &&
        declaration.collection != workflow.instances && declaration.collection != workflow.continuations) Consequence.unit
      else Consequence.configurationInvalid("Native host evidence requires the common store and a separate input collection")
  } yield new Reader(declaration)

  def bindBoundedC(host: ResolvedConfiguration, workflow: BoundedWorkRuntime.Host): Consequence[Reader] = for {
    declaration <- decodeDeclarationC(host)
    _ <- if (declaration.storeName == workflow.configuration.workflowStore.name &&
        declaration.collection != workflow.instances && declaration.collection != workflow.continuations) Consequence.unit
      else Consequence.configurationInvalid("Task evidence requires the common store and separate input collection")
  } yield new Reader(declaration)

  def admitReadC(host: ResolvedConfiguration, store: String, collection: DataStore.CollectionId): Consequence[Unit] =
    decodeDeclarationC(host).flatMap { declared =>
      if (declared.storeName == store && declared.collection == collection) Consequence.unit
      else Consequence.stateConflict("Native host evidence read differs from the owning host declaration")
    }

  def legacyCommitFailureC(core: ActionCall.Core, scope: K.Scope): Consequence[Option[K.Observation]] = for {
    configured <- core.component.flatMap(_.subsystem).map(s => Consequence.success(s.configuration))
      .getOrElse(Consequence.configurationInvalid("Legacy commit evidence requires the owning host configuration"))
    declaration <- decodeDeclarationC(configured)
    purpose = Purpose.RepositoryLegacyCommitFailure
    key = K.key(scope)
    row <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection, recordIdentity(purpose, key))
    result <- row match {
      case None => Consequence.success(Option.empty[K.Observation])
      case Some(record) => for {
        raw <- record.getString(storageField).map(Consequence.success)
          .getOrElse(Consequence.stateConflict("Legacy commit failure evidence has no typed payload"))
        value <- decodeStorageC(raw)
        _ <- observeValidatedC(value, declaration, purpose, key, value.binding, core.executionContext.clock.instant())
        observation <- K.fromJson(value.binding).fold(Consequence.stateConflict(_), Consequence.success)
        _ <- if (observation.scope == scope && value.participant == scope.participant &&
            value.reference == observation.trace && value.revision == "1") Consequence.unit
          else Consequence.securityPermissionDenied("Legacy commit failure evidence crosses its original scope and trace")
      } yield Some(observation)
    }
  } yield result

  final class Reader private[NativeExternalEvidence] (val declaration: Declaration) {
    /** Exact request/frontier discovery inside the independently installed
      * evidence store. The native owner still checks the entire scope. */
    def prerequisitePublicationObservationC(core: ActionCall.Core,
      scope: GoalPhasePrerequisitePublicationUnknownRecovery.Scope):
        Consequence[Option[GoalPhasePrerequisitePublicationUnknownRecovery.Observation]] = for {
      purpose <- Consequence.success(Purpose.PrerequisitePublicationObservation)
      identity = GoalPhasePrerequisitePublicationUnknownRecovery.observationKey(scope)
      record <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection,
        recordIdentity(purpose, identity))
      result <- record match {
        case None => Consequence.success(Option.empty[GoalPhasePrerequisitePublicationUnknownRecovery.Observation])
        case Some(row) => for {
          raw <- row.getString(storageField).map(Consequence.success).getOrElse(Consequence.stateConflict("Publication observation has no typed payload"))
          value <- decodeStorageC(raw)
          current <- decodeDeclarationC(core.component.get.subsystem.get.configuration)
          _ <- observeValidatedC(value, current, purpose, identity, value.binding, core.executionContext.clock.instant())
          observation <- value.binding.hcursor.get[GoalPhasePrerequisitePublicationUnknownRecovery.Observation]("prerequisitePublicationObservation")
            .fold(error => Consequence.stateConflict(error.message), Consequence.success)
        } yield Option.when(observation.scope == scope)(observation)
      }
    } yield result
    /** The direction is independent host input, not a caller-created receipt.
      * The actual native terminal later points to this exact durable reference.
      */
    def forceClosureEvidenceC(core: ActionCall.Core, reference: org.goldenport.cncf.workflow.ContextReference):
      Consequence[Evidence] = for {
      record <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection,
        recordIdentity(Purpose.WorkflowForceClosure, ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)))
        .flatMap(_.map(Consequence.success).getOrElse(Consequence.securityPermissionDenied("Independent force closure Human direction is absent")))
      raw <- record.getString(storageField).map(Consequence.success)
        .getOrElse(Consequence.stateConflict("Force closure Human direction has no typed payload"))
      value <- decodeStorageC(raw)
      declared <- decodeDeclarationC(core.component.get.subsystem.get.configuration)
      observed <- observeValidatedC(value, declared, Purpose.WorkflowForceClosure,
        ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision), value.binding, core.executionContext.clock.instant())
      _ <- if (value.reference == reference.identity && value.revision == reference.revision) Consequence.unit
        else Consequence.securityPermissionDenied("Force closure Human reference differs")
    } yield observed.evidence

    /** Discover only an explicitly addressed original authority source. The
      * caller must subsequently evaluate coverage; this is no latest-row lookup.
      */
    def inventoryAuthorityC(core: ActionCall.Core, reference: org.goldenport.cncf.workflow.ContextReference):
        Consequence[Option[GoalPhaseInventoryAuthority.Boundary]] = for {
      record <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection,
        recordIdentity(Purpose.InventoryAuthority, ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)))
      boundary <- record match {
        case None => Consequence.success(Option.empty[GoalPhaseInventoryAuthority.Boundary])
        case Some(record) => for {
          raw <- record.getString(storageField).map(Consequence.success).getOrElse(
            Consequence.stateConflict("Retained authority source has no typed payload"))
          value <- decodeStorageC(raw)
          current <- decodeDeclarationC(core.component.get.subsystem.get.configuration)
          _ <- observeValidatedC(value, current, Purpose.InventoryAuthority,
            ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision), value.binding, core.executionContext.clock.instant())
          _ <- if (value.reference == reference.identity && value.revision == reference.revision) Consequence.unit
            else Consequence.securityPermissionDenied("Retained authority crosses its original source reference")
          selected <- value.binding.hcursor.downField("scope").as[GoalPhaseInventoryAuthority.Boundary]
            .fold(error => Consequence.stateConflict(error.message), Consequence.success)
        } yield Some(selected)
      }
    } yield boundary

    def formalReleaseC(core: ActionCall.Core, reference: ContextReference):
        Consequence[GoalPhaseFormalReleaseEvidence.Observation] = {
      val purpose = Purpose.DependencyFormalRelease
      val identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      for {
        record <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection,
          recordIdentity(purpose, identity))
        row <- record.map(Consequence.success).getOrElse(
          Consequence.securityPermissionDenied("Trusted formal release evidence was not provisioned at the supplied reference"))
        raw <- row.getString(storageField).map(Consequence.success)
          .getOrElse(Consequence.stateConflict("Trusted formal release evidence has no typed payload"))
        value <- decodeStorageC(raw)
        current <- decodeDeclarationC(core.component.get.subsystem.get.configuration)
        admitted <- observeValidatedC(value, current, purpose, identity, value.binding, core.executionContext.clock.instant())
        receipt <- admitted.evidence.binding.as[GoalPhaseFormalReleaseEvidence.Receipt]
          .fold(error => Consequence.stateConflict(error.message), Consequence.success)
        _ <- if (value.reference == reference.identity && value.revision == reference.revision &&
            value.participant == receipt.scope.participant) Consequence.unit
          else Consequence.securityPermissionDenied("Formal release evidence crosses its exact reference or declared participant")
      } yield GoalPhaseFormalReleaseEvidence.Observation(reference, value.issuer, admitted.occurredAt.toString, receipt)
    }

    def purposeTestTerminationC(core: ActionCall.Core, reference: org.goldenport.cncf.workflow.ContextReference,
      target: T.Target): Consequence[Option[T.Observation]] = for {
      _ <- if (T.validTarget(target)) Consequence.unit
        else Consequence.securityPermissionDenied("Purpose Test observation requires a recognized exact target")
      purpose = purposeTestTerminationPurpose(target)
      identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      record <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection,
        recordIdentity(purpose, identity))
      observation <- record match {
        case None => Consequence.success(Option.empty[T.Observation])
        case Some(row) => for {
          raw <- row.getString(storageField).map(Consequence.success)
            .getOrElse(Consequence.stateConflict("Purpose Test observation has no typed payload"))
          value <- decodeStorageC(raw)
          current <- decodeDeclarationC(core.component.get.subsystem.get.configuration)
          admitted <- observeValidatedC(value, current, purpose, identity, value.binding, core.executionContext.clock.instant())
          selected <- T.selectObservation(admitted.evidence.binding)
            .fold(Consequence.stateConflict(_), Consequence.success)
          _ <- if (selected.target == target && selected.reference == reference) Consequence.unit
            else Consequence.securityPermissionDenied("Purpose Test observation crosses its exact target or reference")
        } yield Some(selected)
      }
    } yield observation

    def loadC(core: ActionCall.Core, purpose: Purpose, identity: String,
      binding: Json, legacyReviewBinding: => Option[Json] = None): Consequence[Option[Observed]] = for {
      record <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection,
        recordIdentity(purpose, identity))
      observed <- record match {
        case None => Consequence.success(Option.empty[Observed])
        case Some(record) => for {
          raw <- record.getString(storageField).map(Consequence.success).getOrElse(
            Consequence.stateConflict("Native host evidence record has no typed payload"))
          value <- decodeStorageC(raw)
          current <- decodeDeclarationC(core.component.get.subsystem.get.configuration)
          target = if (purpose == Purpose.StandaloneReview &&
              binding.hcursor.downField("attestation").downField("target").downField("state")
                .get[Vector[Json]]("receipts").toOption.contains(Vector.empty) &&
              value.binding.hcursor.downField("attestation").downField("target").downField("state")
                .get[Vector[Json]]("receipts").toOption.exists(_.nonEmpty)) legacyReviewBinding.getOrElse(binding) else binding
          admitted <- observeValidatedC(value, current, purpose, identity, target, core.executionContext.clock.instant())
        } yield Some(admitted)
      }
    } yield observed

    /** Destination Human proof admitted by this requester's configured host.
      * The caller compares its selected business fields to the delivered revision. */
    def delegateAcceptanceEvidenceC(core: ActionCall.Core, reference: ContextReference): Consequence[Observed] = {
      val identity = ThreeWorkflowExternalEvidencePorts.key(reference.identity, reference.revision)
      val purpose = Purpose.DelegateTaskSemanticContinuation
      for {
        record <- ManagedInputRecordRead.loadNativeEvidenceC(core, declaration.storeName, declaration.collection,
          recordIdentity(purpose, identity))
        raw <- record.flatMap(_.getString(storageField)).map(Consequence.success)
          .getOrElse(Consequence.securityPermissionDenied("Requester has no independently admitted DelegateTask condition revision"))
        value <- decodeStorageC(raw)
        _ <- if (value.reference == reference.identity && value.revision == reference.revision) Consequence.unit
          else Consequence.securityPermissionDenied("Requester condition evidence crosses the required Human reference")
        current <- decodeDeclarationC(core.component.get.subsystem.get.configuration)
        admitted <- observeValidatedC(value, current, purpose, identity, value.binding, core.executionContext.clock.instant())
      } yield admitted
    }
  }

  // Actual evidence-to-call relationship, not repeated validation of a saved
  // Workflow plan or a concurrency/hash seal. Missing evidence stays missing.
  def observeC(value: Evidence, declared: Declaration, purpose: Purpose, identity: String,
    binding: Json, now: Instant): Consequence[Observed] = for {
    _ <- validateC(value)
    selected <- selectedC(purpose, value.binding)
    actual <- observeValidatedC(value.copy(binding = selected), declared, purpose, identity, binding, now)
  } yield actual

  private def observeValidatedC(value: Evidence, declared: Declaration, purpose: Purpose, identity: String,
    binding: Json, now: Instant): Consequence[Observed] = for {
    occurred <- instantC(value.occurredAt)
    target <- selectedC(purpose, binding)
    selected = value.binding
    _ <- if (purpose == Purpose.RepositoryEffect) {
      if (selected.hcursor.downField("scope").get[String]("participant").contains(value.participant)) Consequence.unit
      else Consequence.securityPermissionDenied("Host effect authority belongs to another selected participant")
    } else if (purpose == Purpose.WorkflowForceClosure) {
      val direction = selected.hcursor.downField("workflowForceClosure")
      if (direction.get[String]("participant").contains(value.participant) &&
          direction.downField("reference").get[String]("identity").contains(value.reference) &&
          direction.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Force closure direction crosses its actual Human participant or reference")
    } else if (purpose == Purpose.CompletionRecordClosure) {
      if (selected.hcursor.downField("completionRecordClosure").get[String]("participant").contains(value.participant)) Consequence.unit
      else Consequence.securityPermissionDenied("Closure authority belongs to another participant")
    } else if (purpose == Purpose.DelegateAdoption) {
      val target = selected.hcursor.downField("delegateAdoption").downField("target")
      val observation = selected.hcursor.downField("delegateAdoption").downField("observation")
      if (target.get[String]("participant").contains(value.participant) &&
        observation.downField("sourceReference").get[String]("identity").contains(value.reference) &&
        observation.downField("sourceReference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Requester adoption evidence crosses its actual participant or selection observation source")
    } else if (NativeReviewScope.supports(purpose)) {
      val result = selected.hcursor.downField("attestation").downField("result")
      if (result.get[String]("worker").contains(value.participant) &&
          result.downField("reference").get[String]("identity").contains(value.reference) &&
          result.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Independent review attestation belongs to another actual worker or result reference")
    } else if (NativeHumanDecisionScope.supports(purpose)) {
      if (selected.hcursor.downField("humanAttestation").downField("answer").get[String]("worker").contains(value.participant) &&
          selected.hcursor.downField("humanAttestation").downField("answer").downField("reference").get[String]("identity").contains(value.reference) &&
          selected.hcursor.downField("humanAttestation").downField("answer").downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Independent Human attestation belongs to another actual participant or answer reference")
    } else if (purpose == Purpose.StandalonePublicationRecovery) {
      val answer = selected.hcursor.downField("standaloneLocalPublicationRecovery").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Standalone publication direction crosses its Human reference or participant")
    } else if (purpose == Purpose.PrerequisitePublicationObservation) {
      val observation = selected.hcursor.downField("prerequisitePublicationObservation")
      if (observation.downField("scope").get[String]("participant").contains(value.participant) &&
          observation.downField("reference").get[String]("identity").contains(value.reference) &&
          observation.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Publication observation crosses its participant or actual observation reference")
    } else if (purpose == Purpose.RepositoryPurposeTestTermination || purpose == Purpose.RepositoryPurposeTestLegacyTermination) {
      val observation = selected.hcursor.downField("purposeTestTermination")
      if (observation.get[String]("observer").contains(value.participant) &&
          observation.downField("reference").get[String]("identity").contains(value.reference) &&
          observation.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Purpose Test observation crosses its independent observer or actual reference")
    } else if (purpose == Purpose.InventoryAuthority) {
      if (selected.hcursor.downField("scope").get[String]("participant").contains(value.participant)) Consequence.unit
      else Consequence.securityPermissionDenied("Inventory authority crosses its actual original participant")
    } else if (purpose == Purpose.DelegateTaskValidationRecovery) {
      val selectedRecovery = selected.hcursor.downField("delegateTaskValidationRecovery")
      if (selectedRecovery.get[String]("participant").contains(value.participant) &&
          selectedRecovery.downField("reference").get[String]("identity").contains(value.reference) &&
          selectedRecovery.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("DelegateTask recovery evidence crosses its participant or reference")
    } else if (purpose == Purpose.StandaloneValidationRecovery) {
      val answer = selected.hcursor.downField("standaloneValidationRecovery").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Standalone recovery Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.GoalTaskValidationContinuation) {
      val answer = selected.hcursor.downField("goalTaskValidationContinuation").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Task validation continuation Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.DelegateTaskSemanticContinuation) {
      val answer = selected.hcursor.downField("delegateTaskSemanticContinuation").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("DelegateTask semantic Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.DelegateTaskRequestReconstruction) {
      val answer = selected.hcursor.downField("delegateTaskRequestReconstruction").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Requester reconstruction crosses its admitted participant or reference")
    } else if (purpose == Purpose.DelegateTaskReviewContinuation) {
      val answer = selected.hcursor.downField("delegateTaskReviewContinuation").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("DelegateTask Review Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.DelegateTaskRepairContinuation) {
      val answer = selected.hcursor.downField("delegateTaskRepairContinuation").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("DelegateTask continuation Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.StandaloneFixRepairContinuation) {
      val answer = selected.hcursor.downField("standaloneFixRepairContinuation").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Standalone repair Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.GoalTaskRepairContinuation) {
      val answer = selected.hcursor.downField("goalTaskRepairContinuation").downField("answer")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Task continuation Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.GoalTaskMalformedIssuedWorkRecovery || purpose == Purpose.GoalTaskMalformedIssuedWorkNonexecution) {
      val answer = if (purpose == Purpose.GoalTaskMalformedIssuedWorkRecovery)
        selected.hcursor.downField("goalTaskMalformedIssuedWorkRecovery").downField("answer")
        else selected.hcursor.downField("goalTaskMalformedIssuedWorkNonexecution").downField("observation")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Task recovery Human evidence crosses its participant or reference")
    } else if (purpose == Purpose.RepositoryPushContinuation || purpose == Purpose.RepositoryRepairBudgetContinuation || purpose == Purpose.RepositoryPurposePreparationContinuation || purpose == Purpose.RepositoryRepairScopeCorrection || purpose == Purpose.RepositoryValidationContinuation || purpose == Purpose.ValidationRecovery || purpose == Purpose.SourceHistoryRecovery || purpose == Purpose.SourceHistoryNormalization || purpose == Purpose.CandidateRecovery ||
        purpose == Purpose.CandidateObservationContinuation || purpose == Purpose.WholePhaseCandidateRecovery ||
        purpose == Purpose.ClosureRecovery || purpose == Purpose.RemainingPlanAdoption || purpose == Purpose.FailedPhaseRepairAdoption ||
        purpose == Purpose.CompletionPolicyAdoption || purpose == Purpose.RepairPolicyAdoption || purpose == Purpose.ReviewPurposeRepair || purpose == Purpose.ValidationRepairAdoption ||
        purpose == Purpose.ReleaseRepairContinuation || purpose == Purpose.DependencySourceRevision ||
        purpose == Purpose.PrerequisitePublicationRecovery) {
      val answer = if (purpose == Purpose.PrerequisitePublicationRecovery &&
          selected.hcursor.downField("prerequisitePublicationUnknownRecovery").focus.nonEmpty)
        selected.hcursor.downField("prerequisitePublicationUnknownRecovery").downField("answer")
        else if (purpose == Purpose.ValidationRecovery) selected.hcursor.downField("validationRecovery").downField("answer")
        else if (purpose == Purpose.PrerequisitePublicationRecovery) selected.hcursor.downField("prerequisitePublicationRecovery").downField("answer")
        else if (purpose == Purpose.RepositoryValidationContinuation) selected.hcursor.downField("repositoryValidationContinuation").downField("answer")
        else if (purpose == Purpose.RepositoryPurposePreparationContinuation) selected.hcursor.downField("repositoryPurposePreparationContinuation").downField("answer")
        else if (purpose == Purpose.RepositoryRepairScopeCorrection) selected.hcursor.downField("repositoryRepairScopeCorrection").downField("answer")
        else if (purpose == Purpose.RepositoryRepairBudgetContinuation) selected.hcursor.downField("repositoryRepairBudgetContinuation").downField("answer")
        else if (purpose == Purpose.RepositoryPushContinuation) selected.hcursor.downField("repositoryPushContinuation").downField("answer")
        else if (purpose == Purpose.ValidationRepairAdoption) selected.hcursor.downField("validationRepairAdoption").downField("answer")
        else if (purpose == Purpose.SourceHistoryRecovery) selected.hcursor.downField("sourceHistoryRecovery").downField("answer")
        else if (purpose == Purpose.SourceHistoryNormalization) selected.hcursor.downField("sourceHistoryNormalization").downField("answer")
        else if (purpose == Purpose.CandidateRecovery) selected.hcursor.downField("candidateRecovery").downField("answer")
        else if (purpose == Purpose.CandidateObservationContinuation) selected.hcursor.downField("candidateObservationContinuation").downField("answer")
        else if (purpose == Purpose.WholePhaseCandidateRecovery) selected.hcursor.downField("wholePhaseCandidateRecovery").downField("answer")
        else if (purpose == Purpose.ClosureRecovery) selected.hcursor.downField("closureRecovery").downField("answer")
        else if (purpose == Purpose.FailedPhaseRepairAdoption) selected.hcursor.downField("failedPhaseRepairAdoption").downField("answer")
        else if (purpose == Purpose.CompletionPolicyAdoption) selected.hcursor.downField("completionPolicyAdoption").downField("answer")
        else if (purpose == Purpose.RepairPolicyAdoption) selected.hcursor.downField("repairPolicyAdoption").downField("answer")
        else if (purpose == Purpose.ReviewPurposeRepair) selected.hcursor.downField("reviewPurposeRepair").downField("directive")
        else if (purpose == Purpose.ReleaseRepairContinuation) selected.hcursor.downField("releaseRepairContinuation").downField("directive")
        else if (purpose == Purpose.DependencySourceRevision) selected.hcursor.downField("dependencySourceRevision").downField("directive")
        else selected.hcursor.downField("remainingPlanAdoption").downField("directive")
      if (answer.get[String]("participant").contains(value.participant) &&
          answer.downField("reference").get[String]("identity").contains(value.reference) &&
          answer.downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Independent validation recovery direction belongs to another participant or reference")
    } else if (purpose == Purpose.SplitAnswer) {
      if (selected.hcursor.downField("splitAnswerAttestation").downField("answer").downField("reference").get[String]("identity").contains(value.reference) &&
          selected.hcursor.downField("splitAnswerAttestation").downField("answer").downField("reference").get[String]("revision").contains(value.revision)) Consequence.unit
      else Consequence.securityPermissionDenied("Split Human attestation belongs to another actual answer reference")
    } else Consequence.unit
    _ <- if (value.purpose == purpose.identity && value.lookupIdentity == identity &&
        declared != null && value.issuer == declared.issuer && selected == target && now != null &&
        !occurred.isAfter(now)) Consequence.unit
      else Consequence.securityPermissionDenied("Independent host evidence has a future event time or belongs to another issuer, purpose or actual target")
  } yield Observed(value.copy(binding = selected), occurred)

  private def purposeC(value: String): Consequence[Purpose] = Purpose.values.find(_.identity == value)
    .map(Consequence.success).getOrElse(Consequence.stateConflict("Native host evidence purpose is unsupported"))
  private def selectedC(purpose: Purpose, value: Json): Consequence[Json] = {
    val selected = purpose match {
      case Purpose.GoalTaskValidationContinuation => GoalTaskValidationContinuation.selectBinding(value)
      case Purpose.GoalTaskRepairContinuation => GoalTaskRepairContinuation.selectBinding(value)
      case Purpose.StandaloneFixRepairContinuation => GoalTaskRepairContinuation.selectStandaloneBinding(value)
      case Purpose.DelegateTaskRepairContinuation => DelegateTaskRepairContinuation.selectBinding(value)
      case Purpose.DelegateTaskSemanticContinuation => DelegateTaskSemanticContinuation.selectBinding(value)
      case Purpose.DelegateTaskReviewContinuation => DelegateTaskReviewContinuation.selectBinding(value)
      case Purpose.DelegateTaskRequestReconstruction => DelegateTaskRequestReconstruction.selectBinding(value)
      case Purpose.GoalTaskMalformedIssuedWorkRecovery => GoalTaskMalformedIssuedWorkRecovery.selectBinding(value)
      case Purpose.StandaloneValidationRecovery => StandaloneFixValidationRecovery.selectBinding(value)
      case Purpose.DelegateTaskValidationRecovery => DelegateTaskValidationRecovery.selectBinding(value)
      case Purpose.GoalTaskMalformedIssuedWorkNonexecution => GoalTaskMalformedIssuedWorkRecovery.selectNonexecutionBinding(value)
      case Purpose.InventoryAuthority => GoalPhaseInventoryAuthority.select(value)
      case Purpose.RepositoryEffect | Purpose.StepClosure | Purpose.PhaseClosure => NativeAuthorityScope.select(purpose, value)
      case Purpose.CompletionRecordClosure => CompletionRecordContinuation.selectBinding(value)
      case Purpose.WorkflowForceClosure => WorkflowForceClosure.selectBinding(value)
      case Purpose.DelegateAdoption => DelegateTask.selectAdoptionBinding(value)
      case Purpose.StandaloneReview | Purpose.GoalReview | Purpose.RepositoryReview => NativeReviewScope.select(purpose, value)
      case Purpose.GoalHuman | Purpose.RepositoryHuman | Purpose.RepositoryPolicyHuman => NativeHumanDecisionScope.select(purpose, value)
      case Purpose.SplitStart => NativeSplitStartScope.select(purpose, value)
      case Purpose.SplitAnswer => NativeSplitAnswerScope.select(purpose, value)
      case Purpose.SourceHistoryRecovery => GoalPhaseSourceHistoryRecovery.selectBinding(value)
      case Purpose.SourceHistoryNormalization => GoalPhaseSourceHistoryNormalization.selectBinding(value)
      case Purpose.RepositoryValidationContinuation => RepositorySyncValidationContinuation.selectBinding(value)
      case Purpose.RepositoryPurposeTestTermination | Purpose.RepositoryPurposeTestLegacyTermination => for {
        observation <- T.selectObservation(value)
        _ <- Either.cond(purposeTestTerminationPurpose(observation.target) == purpose, (),
          "Purpose Test observation schema and target differ from the host evidence purpose")
      } yield value
      case Purpose.RepositoryPurposePreparationContinuation => RepositorySyncPurposePreparationContinuation.selectBinding(value)
      case Purpose.RepositoryRepairScopeCorrection => RepositorySyncRepairScopeCorrection.selectBinding(value)
      case Purpose.RepositoryRepairBudgetContinuation => RepositorySyncRepairBudgetContinuation.selectBinding(value)
      case Purpose.RepositoryPushContinuation => RepositorySyncPushContinuation.selectBinding(value)
      case Purpose.RepositoryLegacyCommitFailure => K.select(value)
      case Purpose.CandidateRecovery => GoalPhaseCandidateRecovery.selectBinding(value)
      case Purpose.CandidateObservationContinuation => GoalPhaseCandidateObservationContinuation.selectBinding(value)
      case Purpose.WholePhaseCandidateRecovery => GoalPhaseWholePhaseCandidateRecovery.selectBinding(value)
      case Purpose.ValidationRecovery => GoalPhaseValidationRecovery.selectBinding(value)
      case Purpose.ClosureRecovery => GoalPhaseClosureRecovery.selectBinding(value)
      case Purpose.RemainingPlanAdoption => GoalPhaseRemainingPlanAdoption.selectBinding(value)
      case Purpose.DependencyFormalRelease => GoalPhaseFormalReleaseEvidence.select(value)
      case Purpose.DependencySourceRevision => GoalPhaseDependencySourceRevision.selectBinding(value)
      case Purpose.PrerequisitePublicationRecovery => GoalPhasePrerequisitePublicationRecovery.selectBinding(value)
      case Purpose.PrerequisitePublicationObservation => GoalPhasePrerequisitePublicationUnknownRecovery.selectObservation(value)
      case Purpose.StandalonePublicationRecovery => LocalPublicationRecovery.selectBinding(value)
      case Purpose.ReviewPurposeRepair => GoalPhaseLegacyPurposeRepairContinuation.selectBinding(value)
      case Purpose.ReleaseRepairContinuation => GoalPhaseReleaseRepairContinuation.selectBinding(value)
      case Purpose.FailedPhaseRepairAdoption => GoalPhaseFailedPhaseRepairAdoption.selectBinding(value)
      case Purpose.ValidationRepairAdoption => GoalPhaseValidationRepairAdoption.selectBinding(value)
      case Purpose.CompletionPolicyAdoption => GoalPhaseCompletionPolicyAdoption.selectBinding(value)
      case Purpose.RepairPolicyAdoption => GoalPhaseRepairPolicyAdoption.selectBinding(value)
    }
    selected.fold(Consequence.stateConflict(_), Consequence.success)
  }

  private def stringC(host: ResolvedConfiguration, key: String): Consequence[String] =
    GoalPhaseInputRecordReadPolicy.storedValue(host.configuration.values, prefix + key) match {
      case Some(ConfigurationValue.StringValue(value)) if exact(value) => Consequence.success(value)
      case _ => Consequence.configurationInvalid("Native host evidence requires explicit exact owning-host configuration")
    }
  private def exact(value: String) = value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
  private def instantC(value: String): Consequence[Instant] =
    try Consequence.success(Instant.parse(value))
    catch { case NonFatal(_) => Consequence.stateConflict("Native host evidence time is invalid") }
}
