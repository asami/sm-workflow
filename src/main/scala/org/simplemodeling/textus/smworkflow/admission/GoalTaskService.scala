package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.component.ComponentCreate
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as _, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}
import BoundedWorkRuntime.Host
import StandaloneFixExecution as S
import StandaloneFixExecution.given

/** Ordinary public operations around the canonical CNCF continuation engine.
  * @since   Oct. 26, 2026
  *  version Oct. 27, 2026
  *  version Nov. 23, 2026
  * @version Dec. 23, 2026
  */
private[smworkflow] object GoalTaskService {
  def bindC(creation: ComponentCreate, declaration: GoalPhaseNativeRun.Declaration): Consequence[spec.ServiceDefinition] =
    new BoundedTaskService(GoalTaskNativeRun).bindC(creation, declaration)
  def bindC(creation: ComponentCreate, h: Host, selections: ProfileStartAdmission.CallScopedSelectionPort): Consequence[spec.ServiceDefinition] =
    new BoundedTaskService(GoalTaskNativeRun).bindC(creation, h, selections)
}
private[smworkflow] object DelegateTaskService {
  def bindC(creation: ComponentCreate, declaration: GoalPhaseNativeRun.Declaration): Consequence[spec.ServiceDefinition] =
    new BoundedTaskService(DelegateTaskNativeRun).bindC(creation, declaration)
  def bindC(creation: ComponentCreate, h: Host, selections: ProfileStartAdmission.CallScopedSelectionPort): Consequence[spec.ServiceDefinition] =
    new BoundedTaskService(DelegateTaskNativeRun).bindC(creation, h, selections)
}

/** One binding/completion implementation for independently declared entries. */
private[admission] final class BoundedTaskService(N: BoundedWorkNativeRun) {
  private val declaredService: spec.ServiceDefinition = if (N.delegation) SmWorkflowComponent.DelegateTaskServiceService
    else SmWorkflowComponent.GoalTaskServiceService
  private def declared(name: String): spec.OperationDefinition = declaredService.operations.operations.find(_.name == name).get
  def bindC(creation: ComponentCreate, declaration: GoalPhaseNativeRun.Declaration): Consequence[spec.ServiceDefinition] = for {
    readers <- GoalPhaseNativeInputReadPolicy.bindC(creation.configuration, declaration)
    service <- bindC(creation, BoundedWorkRuntime.host(declaration), readers.selections)
  } yield service

  def bindC(creation: ComponentCreate, h: Host, selections: ProfileStartAdmission.CallScopedSelectionPort): Consequence[spec.ServiceDefinition] = for {
    _ <- N._operating_context_c(h)
    definition <- if (N.delegation) DelegateTaskRuntimeCatalog.loadC() else GoalTaskRuntimeCatalog.loadC()
    storage <- WorkflowComponentStorage.bindC(creation, SmWorkflowComponent.componentId, h.configuration,
      Vector(definition), h.instances, h.continuations)
    reader <- NativeExternalEvidence.bindBoundedC(creation.configuration, h)
    recovery = if (N.delegation) (DelegateTaskRequestReconstruction.operations(h, definition,
      new ThreeWorkflowExternalEvidencePorts(reader).delegateTaskRequestReconstruction) ++ DelegateTaskScopeCorrection.operations(h, definition, selections) ++ DelegateTaskCandidateContinuation.operations(h, definition, selections) ++ DelegateTaskValidationRecovery.operations(h, definition, new ThreeWorkflowExternalEvidencePorts(reader).delegateTaskValidationRecovery)) else GoalTaskMalformedIssuedWorkRecovery.operations(h, definition,
      new ThreeWorkflowExternalEvidencePorts(reader).goalTaskMalformedIssuedWorkRecovery) ++ GoalTaskScopeCorrection.operations(h, definition, selections)
    continuation = (if (N.delegation) DelegateTaskSemanticContinuation.operations(h, definition,
      new ThreeWorkflowExternalEvidencePorts(reader).delegateTaskSemanticContinuation) ++ DelegateTaskReviewContinuation.operations(h, definition,
      new ThreeWorkflowExternalEvidencePorts(reader).delegateTaskReviewContinuation) ++ DelegateTaskRepairContinuation.operations(h, definition,
      new ThreeWorkflowExternalEvidencePorts(reader).delegateTaskRepairContinuation) else GoalTaskRepairContinuation.operations(h, definition,
      new ThreeWorkflowExternalEvidencePorts(reader).goalTaskRepairContinuation) ++ GoalTaskValidationContinuation.operations(h, definition,
      new ThreeWorkflowExternalEvidencePorts(reader).goalTaskValidationContinuation) ++ GoalTaskRelatedDelivery.operations(h, definition)) ++
      BoundedSelectedValidationContinuation.operations(h, definition,
        new ThreeWorkflowExternalEvidencePorts(reader).goalTaskValidationContinuation, N)
    completion <- _completion_c(h, definition, storage, None, None)
    wrapped = CallScopedOperationBinding.wrapResult(completion, (core, submitted) =>
      N.storageC(h, definition, core).flatMap(storage => _completion_c(h, definition, storage, Some(core), Some(submitted))))
    service = NativeWorkflowDescriptionMetadata.service(declaredService,
      spec.OperationDefinitionGroup(NonEmptyVector.of(new Operation(true, h, definition, selections),
        new Operation(false, h, definition, selections), new InformationOperation(h, definition), wrapped).concat(recovery ++ continuation)))
  } yield NativeWorkflowResultInput.task(service, creation, h, definition, N)

  private final class Operation(start: Boolean, h: Host, definition: DefinitionBinding,
    selections: ProfileStartAdmission.CallScopedSelectionPort) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(declared(if (start) N.startOperation.operation else N.advanceOperation.operation))
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          session <- if (start && N.delegation) NativeWorkflowOperationInput.valueC[V.DelegateTaskInput](incoming, "input")
            .flatMap(DelegateTask.inputC).flatMap { input =>
              val identity = DelegateTask.sessionIdentity(input)
              NativeWorkflowOperationInput.optionalTextC(incoming, "sessionId").flatMap { supplied =>
                if (supplied.forall(_ == identity)) Consequence.success(identity)
                else N.invalid("Delegation Session is runtime-selected from this admitted request and owner role")
              }
            }
            else if (start) NativeWorkflowOperationInput.startSessionC(incoming, core.executionContext)
            else NativeWorkflowOperationInput.textC(incoming, "sessionId")
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
          selected = core.copy(executionContext = context)
          result <- if (start) for {
            input <- if (N.delegation) NativeWorkflowOperationInput.valueC[V.DelegateTaskInput](incoming, "input").flatMap(DelegateTask.inputC)
              else NativeWorkflowOperationInput.valueC[V.GoalTaskInput](incoming, "input").flatMap(S.goalTaskInputC)
            selection <- NativeWorkflowOperationInput.textC(incoming, "selectionId")
            participant <- NativeWorkflowOperationInput.textC(incoming, "participant")
            key <- NativeWorkflowOperationInput.textC(incoming, "idempotencyKey")
            existing <- if (N.delegation) NativeWorkflowOperationInput.optionalValueC[V.DelegateTaskExistingChanges](incoming, "existingChanges")
              else Consequence.success(Option.empty[V.DelegateTaskExistingChanges])
            changes <- existing.fold(Consequence.success(Option.empty[DelegateTask.ExistingChanges]))(
              value => DelegateTask.existingChangesC(value, input).map(Some(_)))
            intent <- if (!N.delegation) NativeWorkflowOperationInput.optionalValueC[V.GoalTaskStartIntent](incoming, "intent")
              else Consequence.success(Option.empty[V.GoalTaskStartIntent])
            _ <- intent.fold(Consequence.unit)(value => for {
              record <- NativeWorkflowOperationInput.recordC(incoming, "input")
              _ <- GoalPhaseStartPreparation.prepareTaskC(selected, record, selection, participant, key, value)
            } yield ())
            result <- N.startC(input, participant, key, selection, selections, h, definition, selected, changes)
          } yield result else N.advanceC(session, h, definition, selected)
          response <- if (N.delegation) for {
            dispatch <- if (result.kind == "Dispatch") N.storageC(h, definition, selected)
              .flatMap(storage => N.retainedInputC(storage, session, selected))
              .flatMap(DelegateTask.destinationInputC).map(Some(_))
              else Consequence.success(Option.empty[V.DelegateTaskInput])
          } yield NativeWorkflowOperationOutput.response(V.DelegateTaskView(result.sessionId, result.kind, result.message,
            result.state, result.work, result.issuedWorkContext, result.submitOperation, result.submitSessionId,
            result.resultType, result.diagnostics, result.reviewContext, result.retainedWork,
            result.controlSummary, result.retainedMaterials, dispatch))
            else Consequence.success(NativeWorkflowOperationOutput.response(result))
        } yield response
      }
    })
  }

  private final class InformationOperation(h: Host, definition: DefinitionBinding) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      declared("resolve" + N.entry + "DiagnosticInformation"))
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = for {
      input <- NativeWorkflowOperationInput.valueC[V.GoalPhaseDiagnosticInformationInput](incoming, "input")
    } yield new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.issuedWorkContext.runId))
          result <- StandaloneFixInformation.resolveC(h, definition, core.copy(executionContext = context), input, N)
        } yield NativeWorkflowOperationOutput.response(result)
      }
    }
  }

  private def provided: GeneratedProvidedApiAbi.Definition = {
    val p = if (N.delegation) domain.statemachine.providedapi.DelegateTaskWorkflowStateMachineProvidedApi6.workflow
      else domain.statemachine.providedapi.GoalTaskWorkflowStateMachineProvidedApi5.workflow
    GeneratedProvidedApiAbi.Definition(p.schemaVersion, p.generator, p.identity, p.version,
      GeneratedProvidedApiAbi.WorkflowSourceCorrelation(GeneratedProvidedApiAbi.SourceIdentity(p.source.root.line),
        GeneratedProvidedApiAbi.SourceIdentity(p.source.definition.line)),
      p.providedOperations.map(o => GeneratedProvidedApiAbi.Operation(o.service, o.name, o.inputType, o.resultType,
        GeneratedProvidedApiAbi.SourceIdentity(o.source.line))))
  }
  private def _completion_c(h: Host, definition: DefinitionBinding, storage: WorkflowComponentStorage,
    core: Option[ActionCall.Core], resolved: Option[ContinuationResult[NativeWorkflowResultInput.Value]]): Consequence[spec.OperationDefinition] = for {
    native <- storage.bindCompletionC(N.completionOperation, N.inputCodec, N.resultCodec, N.closingType,
      (_, _) => Consequence.success(Vector.empty))
    operation <- provided.providedOperations.find(o => o.service == N.completionOperation.service && o.name == N.completionOperation.operation)
      .map(Consequence.success).getOrElse(N.invalid("Task completion is absent from its provided ABI"))
    result <- {
      val issued = new IssuedWorkOrderPersistence[S.Work] {
        def putIfAbsentC(work: WorkflowInteraction[S.Work, Nothing]) = N.invalid("Submission cannot issue work")
        def loadC(id: ContinuationIdentity) = core.map(call => storage.bindIssuedC(N.completionOperation, N.inputCodec)
          .flatMap(_.loadC(id)(using call.executionContext))).getOrElse(N.invalid("Submission lookup requires its current call"))
      }
      var decodedWork = Option.empty[S.Work]
      var admittedopportunity = Option.empty[GoalPhaseRepairExecutionLog.Opportunity]
      val codec = new WorkflowCompletionServiceOperation.Codec[S.Result] {
        val resultTypeIdentity = N.resultCodec.typeIdentity
        def decodeC(request: Request) = for {
          submitted <- resolved.map(NativeWorkflowResultInput.typedC(_, N.resultCodec))
            .getOrElse(N.invalid("Completion requires the actual resolved business result"))
          actual <- issued.loadC(submitted.continuationId).flatMap(_.map(Consequence.success)
            .getOrElse(N.invalid("Actual assigned work missing")))
          work <- NativeWorkflowOperationOutput.workInputC(actual)
          _ <- if (work.operatingProfile.nonEmpty) for {
            expected <- NativeWorkflowIssuedWorkContext.fromIssuedC(actual,
              if (work.kind == "Review") NativeWorkflowIssuedWorkContext.Mode.Review else NativeWorkflowIssuedWorkContext.Mode.Implementation, N.inputCodec)
            supplied <- NativeWorkflowOperationInput.recordC(request, "issuedWorkContext")
            expectedjson <- expected.toRecord().toJsonStringC.flatMap(s => io.circe.parser.parse(s).fold(e => N.invalid(e.message), Consequence.success))
              .flatMap(j => GoalPhaseNativeMetadata.normalizePublicJson(j).fold(N.invalid(_), Consequence.success))
            suppliedjson <- supplied.toJsonStringC.flatMap(s => io.circe.parser.parse(s).fold(e => N.invalid(e.message), Consequence.success))
              .flatMap(j => GoalPhaseNativeMetadata.normalizePublicJson(j).fold(N.invalid(_), Consequence.success))
            _ <- if (suppliedjson == expectedjson) Consequence.unit else N.invalid("Task result issuedWorkContext differs from its actual captured request")
          } yield () else Consequence.unit
          _ <- core.map(c => GoalPhaseParticipantAdmission.admitC(work.state.participant, c.executionContext))
            .getOrElse(N.invalid("Completion requires its current actor"))
          _ = decodedWork = Some(work)
        } yield submitted
        def encodeC(resume: ContinuationRuntime.Resume) = N.invalid("Completion requires a canonical committed result")
        override def encodeAfterCommitC(resume: ContinuationRuntime.Resume, submitted: ContinuationResult[S.Result],
          completed: Option[InstanceRecord]): Consequence[OperationResponse] = for {
          record <- completed.map(Consequence.success).getOrElse(N.invalid("Managed completion has no committed instance"))
          work <- decodedWork.map(Consequence.success).getOrElse(N.invalid("Completion has no actual decoded work"))
          _ = for {
            call <- core
            opportunity <- admittedopportunity
          } GoalPhaseRepairExecutionLog.callerResultAdmitted(call, opportunity, submitted.continuationId.value,
            submitted.result.value.outcome, submitted.resultReference.identity)
          state <- core.map(call => N.hydrateStateC(work.state, work.session, call))
            .getOrElse(N.invalid("Completion response requires its actual call"))
        } yield NativeWorkflowOperationOutput.response(N.view(record, state, "Submitted",
          "Native semantic result retained. A separate normal Advance owns fresh validation and acceptance."))
      }
      val closing = new WorkflowCompletionServiceOperation.ClosingProgram[S.Result] {
        def selectC(submitted: ContinuationResult[S.Result], current: InstanceRecord) = core.map { call => for {
          actual <- issued.loadC(submitted.continuationId).flatMap(_.map(Consequence.success).getOrElse(N.invalid("Result is not assigned")))
          _ <- WorkflowProtocolV1.admitResultC(actual, submitted)
          work <- actual.current match {
            case order: WorkflowContinuation.WorkOrder[S.Work] => N._admit_operating_execution_c(order, submitted.evidence)
              .flatMap(_ => order.request.input.map(i => Consequence.success(i.value)).getOrElse(N.invalid("Assigned input missing")))
            case _ => N.invalid("Result is not a Task WorkOrder")
          }
          revision <- scala.util.Try(work.sourceRevision.toLong).toOption.map(Consequence.success)
            .getOrElse(N.invalid("Assigned source revision is malformed"))
          payload <- N.loadPayloadC(storage, current.identity.value, revision, call)
          _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, call.executionContext)
          _ <- if (work.matchesCheckpoint(payload.state) && work.session == current.identity.value && work.kind == payload.state.stage && payload.state.input.task.nonEmpty)
            Consequence.unit else N.invalid("Result crosses the retained Task request")
          _ <- if (payload.supplementalOwnedPaths.isEmpty || !payload.state.semanticReference.contains(submitted.resultReference))
            Consequence.unit else N.invalid("A retained semantic result cannot complete the new WorkOrder")
          _ <- if (work.deliveryReevaluation.forall { review =>
            val admitted = review.admissions
            work.kind == "DeliveryAcceptance" && payload.deliveryContinuations.contains(admitted) &&
              submitted.evidence.workerIdentity.exists(worker =>
                !payload.implementationWorkers.getOrElse(Vector.empty).contains(worker) &&
                !payload.implementationWorker.contains(worker) && !admitted.exists(_.target.originalWorkerIdentity == worker)) &&
              !payload.state.evidenceReferences.contains(submitted.resultReference) &&
              !admitted.exists(a => a.target.resultReference == submitted.resultReference ||
                a.reference == submitted.resultReference || a.upstream.contains(submitted.resultReference))
          }) Consequence.unit else N.invalid("Delivery reevaluation requires a fresh result and an independent judgment worker")
          hydratedWork = work.copy(state = payload.state, validationProof = None)
          _ <- S.admitResultC(hydratedWork, submitted.result.value)
          _ <- if (submitted.evidence.workerIdentity.exists(_.nonEmpty)) Consequence.unit
            else N.invalid("Actual semantic completion requires its worker identity, without inventing execution placement")
          selected <- ManagedDevelopmentRuntime.bindRegisteredWorktreeC(call, h.managedDevelopment, payload.root)
          _ <- if (work.kind == "DeliveryAcceptance") N._delivery_fresh_c(payload, selected)
            else N.implementationFreshC(payload, selected)
          _ <- if (work.kind == "Review") for {
            _ <- N.freshC(payload, selected)
            _ <- h.review.map(_.admitStandaloneC(selected, hydratedWork, submitted)).getOrElse(N.invalid("Independent review evidence installation is absent"))
            _ <- if (submitted.evidence.workerIdentity.exists(w => w.nonEmpty && !payload.implementationWorker.contains(w) && !payload.implementationWorkers.getOrElse(Vector.empty).contains(w)))
              Consequence.unit else N.invalid("Review requires an actual different worker identity")
          } yield () else Consequence.unit
          next <- current.appendC(current.revision, N.history(current,
            "standalone-completed:" + work.sourceRevision + ":" + submitted.continuationId.value))
          _ = admittedopportunity = scala.util.Try {
            actual.current match {
              case order: WorkflowContinuation.WorkOrder[S.Work] if
                  GoalPhaseRepairExecutionLog.callerRoute(order.requirement, work.operatingProfile) ==
                    GoalPhaseRepairExecutionLog.CallerRoute.Codex =>
                (for {
                  prefix <- RepositorySyncPurposeContentContinuation.prefixC(current, submitted.expectedRevision.value)
                  retained <- N.retainedOpportunityPayloadC(storage, prefix, actual, call)
                } yield retained.map(payload => BoundedWorkIncludedAi.callerOpportunity(N, prefix, payload,
                  submitted.continuationId.value))).toOption.flatten
              case _ => None
            }
          }.toOption.flatten
        } yield WorkflowCompletionServiceOperation.SelectedClosing(
          ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], ActionExecution](
            ActionExecution.Completed(StateMachineOperationResult(N.closingType, submitted.resultReference))), Some(next))
        }.getOrElse(N.invalid("Closing requires its actual native call"))
      }
      val instances = CallScopedWorkflowInstances.managed(h.configuration, definition, h.instances, h.continuations)
      val actual = core.fold[WorkflowInstancePersistence](instances)(CallScopedWorkflowInstances.forCall(instances, _))
      val declared = this.declared(N.completionOperation.operation)
      WorkflowCompletionServiceOperation.bindC(provided, operation, declared.specification.request, declared.specification.response,
        codec, ContinuationRuntime.empty, issued, actual, h.configuration,
        () => throw new IllegalStateException("Task completion requires canonical managed UoW"), Some(closing), Some(native),
        descriptiveAttributes = declared.specification.content.descriptiveAttributes)
    }
  } yield result
}
