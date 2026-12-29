package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.resource.ResourceReference
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.preparation.*
import org.simplemodeling.textus.smworkflow.caller.*
import org.simplemodeling.textus.smworkflow.value as V

/** Passive normal Operations borrow only the current executing call's resource context.
  * @since   Oct. 15, 2026
  *  version Oct. 27, 2026
  *  version Nov. 18, 2026
  *  version Nov. 21, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object NativeWorkflowPreparationServiceAssembly {
  private val _declared = SmWorkflowComponent.NativeWorkflowPreparationServiceService
  private type Reader = String => Consequence[String]

  def bind: spec.ServiceDefinition = _bind(None)

  def bindWithDelegatePreparation(prepare: (V.DelegateTaskInput, ActionCall.Core) => Consequence[Unit]): spec.ServiceDefinition =
    _bind(Some(prepare))

  private def _bind(delegateprepare: Option[(V.DelegateTaskInput, ActionCall.Core) => Consequence[Unit]]): spec.ServiceDefinition =
    NativeWorkflowDescriptionMetadata.service(_declared,
    spec.OperationDefinitionGroup(NonEmptyVector.of(
      SemanticResultProjectionOperation,
      ReadPreparedOperation,
      new BoundOperation[V.WorkflowGoalStartPreparationInput](_declared.PrepareGoalStartOperation,
        (input, reader) => NativeGoalStartInput.prepareC(Map(
          "input" -> input.input,
          "plan" -> input.plan,
          "selection-id" -> input.selectionId,
          "participant" -> input.participant,
          "origin" -> input.origin,
          "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection,
          "plan-collection" -> input.planCollection), reader)),
      new BoundOperation[V.WorkflowStandaloneFixStartPreparationInput](_declared.PrepareStandaloneFixStartOperation,
        (input, reader) => NativeStandaloneFixStartInput.prepareC(Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowStandaloneReviewFixStartPreparationInput](_declared.PrepareStandaloneReviewFixStartOperation,
        (input, reader) => NativeStandaloneReviewFixStartInput.prepareC(Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowCommitExistingStartPreparationInput](_declared.PrepareReviewedCommitStartOperation,
        (input, reader) => NativeCommitStartInput.prepareC(CommitExisting.reviewRoute, Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowCommitExistingStartPreparationInput](_declared.PrepareDirectCommitStartOperation,
        (input, reader) => NativeCommitStartInput.prepareC(CommitExisting.directRoute, Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowDelegateTaskStartPreparationInput](_declared.PrepareDelegateTaskStartOperation,
        (input, reader) => NativeDelegateTaskStartInput.prepareC(Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader, input.existingChanges),
        ready = (input, reader, core) => delegateprepare.fold(Consequence.unit) { prepare =>
          NativeDelegateTaskStartInput.inputC(input.input, reader).flatMap(prepare(_, core))
        }),
      new BoundOperation[V.WorkflowGoalTaskScopeCorrectionPreparationInput](_declared.PrepareGoalTaskScopeCorrectionOperation,
        (input, reader) => NativeGoalTaskScopeCorrectionInput.prepareC(Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowDelegateTaskScopeCorrectionPreparationInput](_declared.PrepareDelegateTaskScopeCorrectionOperation,
        (input, reader) => NativeDelegateTaskScopeCorrectionInput.prepareC(Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowDelegateTaskCandidateContinuationPreparationInput](_declared.PrepareDelegateTaskCandidateContinuationOperation,
        (input, reader) => NativeDelegateTaskScopeCorrectionInput.prepareCandidateC(Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowGoalTaskStartPreparationInput](_declared.PrepareGoalTaskStartOperation,
        (input, reader) => NativeGoalTaskStartInput.prepareC(Map(
          "input" -> input.input, "selection-id" -> input.selectionId, "participant" -> input.participant,
          "origin" -> input.origin, "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowRepositoryStartPreparationInput](_declared.PrepareRepositoryStartOperation,
        (input, reader) => NativeRepositoryStartInput.prepareC(Map(
          "input" -> input.input,
          "selection-id" -> input.selectionId,
          "participant" -> input.participant,
          "origin" -> input.origin,
          "idempotency-key" -> input.idempotencyKey,
          "selection-collection" -> input.selectionCollection), reader)),
      new BoundOperation[V.WorkflowSplitStartPreparationInput](_declared.PrepareSplitStartOperation,
        (input, reader) => NativeSplitStartInput.prepareC(Map(
          "component-instance" -> input.componentInstance,
          "allocation-reference" -> input.allocationReference,
          "allocation" -> input.allocation,
          "source" -> input.source,
          "reference" -> input.reference,
          "participant" -> input.participant,
          "issuer" -> input.issuer,
          "occurred-at" -> input.occurredAt,
          "collection" -> input.collection), reader)),
      new BoundOperation[V.WorkflowTaskFixDeliveryPreparationInput](_declared.PrepareTaskFixDeliveryOperation,
        (input, reader) => NativeTaskFixDelivery.prepareC(input, reader).map(_.toRecord())),
      new BoundOperation[V.WorkflowTaskFixAdoptionPreparationInput](_declared.PrepareTaskFixAdoptionOperation,
        (input, reader) => NativeTaskFixDelivery.adoptC(input, reader).map(_.toRecord())),
      new BoundOperation[V.WorkflowRepositoryEffectPreparationInput](_declared.PrepareRepositoryEffectOperation,
        (input, reader) => NativeRepositoryEffectInput.prepareC(Map(
          "component-instance" -> input.componentInstance,
          "selection" -> input.selection,
          "target" -> input.target,
          "effect" -> input.effect,
          "reference" -> input.reference,
          "participant" -> input.participant,
          "issuer" -> input.issuer,
          "occurred-at" -> input.occurredAt,
          "collection" -> input.collection), reader)),
      new BoundOperation[V.WorkflowAuthorityPreparationInput](_declared.PrepareAuthorityOperation,
        (input, reader) => NativeAuthorityInput.prepareC(Map(
          "request" -> input.request,
          "reference" -> input.reference,
          "participant" -> input.participant,
          "issuer" -> input.issuer,
          "occurred-at" -> input.occurredAt,
          "collection" -> input.collection), reader)),
      new BoundOperation[V.WorkflowEvidencePreparationInput](_declared.PrepareEvidenceOperation,
        (input, reader) => NativeExternalEvidenceInput.prepareC(Map(
          "family" -> input.family,
          "kind" -> input.kind,
          "request" -> input.request,
          "result" -> input.result,
          "reference" -> input.reference,
          "execution-evidence" -> input.executionEvidence,
          "issuer" -> input.issuer,
          "occurred-at" -> input.occurredAt,
          "collection" -> input.collection) ++ input.participant.map(value => "participant" -> value), reader),
        _admit_evidence_preparation_c),
      new BoundOperation[V.WorkflowCallerExecutionPrepareInput](_declared.PrepareExecutionOperation,
        (input, reader) => NativeCallerExecutionInput.prepareC(input, reader).map(_.toRecord())),
      new BoundOperation[V.WorkflowCallerExecutionRecordInput](_declared.RecordExecutionOperation,
        (input, reader) => NativeCallerExecutionInput.recordC(input, reader).map(_.toRecord())),
      new BoundOperation[V.WorkflowCallerInformationPrepareInput](_declared.PrepareCallerInformationOperation,
        (input, _) => NativeCallerInformation.prepareC(input).map(_.toRecord())),
      new BoundOperation[V.WorkflowCallerInformationRecordInput](_declared.RecordCallerInformationOperation,
        (input, reader) => NativeCallerInformation.recordC(input, reader).map(_.toRecord()))
    )))

  private def _admit_evidence_preparation_c(input: V.WorkflowEvidencePreparationInput, core: ActionCall.Core): Consequence[Unit] =
    if (input.family != "DelegateTask" || input.kind != "adoption") Consequence.unit
    else for {
      host <- core.component.flatMap(_.subsystem).map(Consequence.success)
        .getOrElse(Consequence.configurationInvalid("DelegateTask adoption requires the issuing Subsystem"))
      declared <- NativeExternalEvidence.declaredIssuerC(host.configuration)
      _ <- if (host.name != declared)
        Consequence.securityPermissionDenied(s"DelegateTask adoption issuer mismatch: issuing Subsystem '${host.name}', deployment declares '$declared'")
      else if (input.issuer != host.name)
        Consequence.securityPermissionDenied(s"DelegateTask adoption issuer mismatch: presented issuer '${input.issuer}', issuing Subsystem '${host.name}'")
      else Consequence.unit
    } yield ()

  private final class BoundOperation[A: ValueReader](original: spec.OperationDefinition,
    prepare: (A, Reader) => Consequence[Record],
    admit: (A, ActionCall.Core) => Consequence[Unit] = (_: A, _: ActionCall.Core) => Consequence.unit,
    ready: (A, Reader, ActionCall.Core) => Consequence[Unit] = (_: A, _: Reader, _: ActionCall.Core) => Consequence.unit)
      extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(original)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains(_declared.name) || request.operation != original.name)
        Consequence.stateConflict("Workflow preparation requires its exact owning service and Operation")
      else for {
        record <- NativeWorkflowOperationInput.recordC(request, "input")
        input <- summon[ValueReader[A]].readC(record)
        format <- NativeWorkflowOperationInput.optionalTextC(request, "preparationFormat")
        _ <- if (format.forall(Set("compact", "legacy-full"))) Consequence.unit
          else Consequence.stateConflict("Preparation preparationFormat requires compact or explicit legacy-full")
      } yield BoundAction(request, input, record, original.name, format.contains("legacy-full"), prepare, admit, ready)
  }

  private object SemanticResultProjectionOperation extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(_declared.ProjectSemanticWorkResultOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains(_declared.name) || request.operation != specification.name)
        Consequence.stateConflict("Semantic projection requires its owning public Operation")
      else NativeWorkflowOperationInput.valueC[V.WorkflowSemanticResultProjectionInput](request, "input").map { input =>
        val incoming = request
        new CommandAction {
          val request = incoming
          override def commandExecutionMode = CommandExecutionMode.Sync
          def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
            val core = c
            def execute(): Consequence[OperationResponse] = NativeSemanticResultProjection.projectC(
              input.workResource, input.resultResource, input.format,
              value => WorkflowRetainedWork.readResourceC(value, core),
              value => NativeWorkflowResourceInput.referenceC(value).flatMap {
                case reference: ResourceReference.Url if reference.scheme == "file" =>
                  WorkflowArtifactBudget.readTextC(core, reference, Some(UTF_8))
                case _ => Consequence.stateConflict("Semantic result requires a local file Resource")
              }).map(OperationResponse.Json(_))
          }
        }
      }
  }

  private object ReadPreparedOperation extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(_declared.ReadPreparedImportOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains(_declared.name) || request.operation != specification.name)
        Consequence.stateConflict("Prepared import detail requires its owning public Operation")
      else NativeWorkflowOperationInput.valueC[V.WorkflowPreparedImportReference](request, "input").map { input =>
        val incoming = request
        new CommandAction {
          val request = incoming
          override def commandExecutionMode = CommandExecutionMode.Sync
          def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
            val core = c
            def execute(): Consequence[OperationResponse] = WorkflowPreparedImport.readC(core, input).flatMap { record =>
              record.toJsonStringC.flatMap(text => io.circe.parser.parse(text)
                .fold(error => Consequence.stateConflict(error.message), json => Consequence.success(OperationResponse.Json(json))))
            }
          }
        }
      }
  }

  private final case class BoundAction[A](request: Request, input: A, inputRecord: Record,
    operation: String, legacyFull: Boolean, prepare: (A, Reader) => Consequence[Record],
    admit: (A, ActionCall.Core) => Consequence[Unit],
    ready: (A, Reader, ActionCall.Core) => Consequence[Unit]) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(core: ActionCall.Core): ActionCall = BoundCall(core, input, inputRecord, operation, legacyFull, prepare, admit, ready)
  }

  private final case class BoundCall[A](core: ActionCall.Core, input: A, inputRecord: Record,
    operation: String, legacyFull: Boolean, prepare: (A, Reader) => Consequence[Record],
    admit: (A, ActionCall.Core) => Consequence[Unit],
    ready: (A, Reader, ActionCall.Core) => Consequence[Unit]) extends ProcedureActionCall {
    private var reads = Map.empty[String, String]
    def execute(): Consequence[OperationResponse] = for {
      _ <- admit(input, core)
      prepared <- prepare(input, _read_c)
      _ <- ready(input, _read_c, core)
      selected <- if (!legacyFull && prepared.getAny("datastore").nonEmpty)
        WorkflowPreparedImport.retainC(core, operation, inputRecord, prepared, reads)
        else Consequence.success(prepared)
      text <- selected.toJsonStringC
      json <- io.circe.parser.parse(text).fold(error => Consequence.stateConflict(error.message), Consequence.success)
    } yield OperationResponse.Json(json)

    private def _read_c(value: String): Consequence[String] = reads.get(value) match {
      case Some(text) => Consequence.success(text)
      case None => _acquire_c(value).map { text => reads += value -> text; text }
    }
    private def _acquire_c(value: String): Consequence[String] =
      if (!NativePreparationInput.exact(value))
        Consequence.stateConflict("Workflow preparation requires an exact nonempty resource reference")
      else if (value.startsWith(WorkflowRetainedWork.resourcePrefix)) WorkflowRetainedWork.readResourceC(value, core)
      else ResourceReference.parseC(value).flatMap {
        case reference: ResourceReference.Url if reference.scheme == "file" =>
          WorkflowArtifactBudget.readTextC(core, reference, Some(UTF_8))
        case _ => Consequence.stateConflict("Workflow preparation requires an absolute local file: URI reference")
      }
  }
}
