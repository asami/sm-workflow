package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.component.ComponentCreate
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as _, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}
import StandaloneFixNativeRun as N
import StandaloneFixExecution as S
import GoalTaskRepairContinuation.given

/** Ordinary public operations around the canonical CNCF continuation engine.
  * @since   Oct. 26, 2026
  * @version Dec. 30, 2026
  */
private[smworkflow] object StandaloneFixService {
  val diagnosticOperation = "resolveStandaloneFixDiagnosticInformation"

  def isDiagnosticRequest(request: Request): Boolean =
    request.service.contains("StandaloneFixService") && request.operation == diagnosticOperation

  def inputForCallC(incoming: Request, call: ActionCall.Core): Consequence[V.GoalPhaseDiagnosticInformationInput] = {
    final class Reader extends ProcedureActionCall {
      val core = call
      def readC: Consequence[V.GoalPhaseDiagnosticInformationInput] = for {
        source <- NativeWorkflowResourceInput.selectC[V.GoalPhaseDiagnosticInformationInput](incoming)
        input <- NativeWorkflowResourceInput.readC(source, ref => read_resource_text(ref, Some(UTF_8)))
      } yield input
      def execute(): Consequence[OperationResponse] = N.invalid("Diagnostic input reader cannot execute an operation")
    }
    new Reader().readC
  }

  def requestForCallC(incoming: Request, call: ActionCall.Core): Consequence[Request] =
    if (incoming.toRecord.getAny("inputResource").nonEmpty)
      inputForCallC(incoming, call).map(input => incoming.copy(
        properties = incoming.properties.filterNot(_.name == "inputResource") :+ Property("input", input.toRecord(), None)))
    else Consequence.success(incoming)

  def bindC(creation: ComponentCreate, declaration: GoalPhaseNativeRun.Declaration): Consequence[spec.ServiceDefinition] = for {
    readers <- GoalPhaseNativeInputReadPolicy.bindC(creation.configuration, declaration)
    service <- bindC(creation, N.host(declaration), readers.selections)
  } yield service

  /** Neutral host capability view: standalone callers supply no Phase input or Plan. */
  def bindC(creation: ComponentCreate, h: N.Host, selections: ProfileStartAdmission.CallScopedSelectionPort): Consequence[spec.ServiceDefinition] = for {
    _ <- GoalPhaseNativeExecution.validatePairC(h.profiles, h.origin)
    definition <- StandaloneFixRuntimeCatalog.loadC()
    storage <- WorkflowComponentStorage.bindC(creation, SmWorkflowComponent.componentId, h.configuration,
      Vector(definition), h.instances, h.continuations)
    completion <- completionC(h, definition, storage, None, None)
    wrapped = CallScopedOperationBinding.wrapResult(completion, (core, submitted) =>
      N.storageC(h, definition, core).flatMap(storage => completionC(h, definition, storage, Some(core), Some(submitted))))
    recovery = StandaloneFixValidationRecovery.operations(h, definition, new StandaloneFixValidationRecovery.EvidencePort {
      def admitC(core: ActionCall.Core, reference: ContextReference, binding: io.circe.Json): Consequence[Unit] =
        NativeExternalEvidence.bindBoundedC(creation.configuration, h).flatMap(reader =>
          new ThreeWorkflowExternalEvidencePorts(reader).standaloneValidationRecovery.admitC(core, reference, binding))
    })
    renewal = new GoalTaskRepairContinuation.EvidencePort {
      def admitC(core: ActionCall.Core, reference: ContextReference, binding: io.circe.Json): Consequence[Unit] =
        NativeExternalEvidence.bindBoundedC(creation.configuration, h).flatMap(reader =>
          new ThreeWorkflowExternalEvidencePorts(reader).standaloneFixRepairContinuation.admitC(core, reference, binding))
    }
    service = NativeWorkflowDescriptionMetadata.service(SmWorkflowComponent.StandaloneFixServiceService,
      spec.OperationDefinitionGroup(NonEmptyVector.of(new Operation(true, h, definition, selections),
        new Operation(false, h, definition, selections), new ReviewOriginStart(h, definition, selections),
        new CommitStart(CommitExisting.reviewRoute, h, definition, selections), new CommitStart(CommitExisting.directRoute, h, definition, selections), new InformationOperation(h, definition), wrapped)
        .concat(recovery).concat(Vector(new RepairRenewal(false, h, definition, renewal),
          new RepairRenewal(true, h, definition, renewal)))))
  } yield NativeWorkflowResultInput.standalone(service, creation, h, definition)

  private final class RepairRenewal(resume: Boolean, h: N.Host, definition: DefinitionBinding,
    evidence: GoalTaskRepairContinuation.EvidencePort) extends spec.OperationDefinition {
    private val R = GoalTaskRepairContinuation
    val specification = NativeWorkflowDescriptionMetadata.operation(if (resume)
      SmWorkflowComponent.StandaloneFixServiceService.ResumeStandaloneFixRepairOperation
      else SmWorkflowComponent.StandaloneFixServiceService.DescribeStandaloneFixRepairContinuationOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          input <- if (resume) NativeWorkflowOperationInput.valueC[V.GoalTaskRepairContinuationInput](incoming, "input")
            .map[Either[V.GoalTaskRepairContinuationInput, V.GoalTaskRepairContinuationDescriptionInput]](Left(_))
            else NativeWorkflowOperationInput.valueC[V.GoalTaskRepairContinuationDescriptionInput](incoming, "input")
              .map[Either[V.GoalTaskRepairContinuationInput, V.GoalTaskRepairContinuationDescriptionInput]](Right(_))
          session = input.fold(_.sessionId, _.sessionId)
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
          selected = core.copy(executionContext = context)
          storage <- N.storageC(h, definition, selected)
          instances <- storage.bindInstancesC()(using context)
          current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
            _.map(Consequence.success).getOrElse(N.invalid("Standalone repair Session is absent")))
          _ <- WorkflowForceClosure.requireOpenC(current)
          _ <- if (current.definition == definition && current.lifecycle == Lifecycle.Active) Consequence.unit
            else N.invalid("Standalone repair requires its exact active definition")
          source <- if (current.suspension.nonEmpty) Consequence.success(current.revision.value - 1L)
            else if (current.causation.value.startsWith("standalone-completed:"))
              current.causation.value.stripPrefix("standalone-completed:").takeWhile(_ != ':').toLongOption
                .map(Consequence.success).getOrElse(N.invalid("Standalone completion source is malformed"))
            else Consequence.success(current.revision.value)
          payload <- N.loadPayloadC(storage, session, source, selected)
          _ <- if (payload.state.input.task.isEmpty && payload.state.input.delegation.isEmpty &&
            payload.state.input.commitSelection.isEmpty && !Set("Accepted", "NoChange")(payload.state.stage)) Consequence.unit
            else N.invalid("Standalone renewal cannot reopen another owner or a terminal result")
          _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, context)
          owner = selected.component.get.core.instanceId.canonicalKey
          retained <- R.retainedC(payload, owner, session, current.revision.value).fold(N.invalid(_), Consequence.success)
          requested <- input.fold(i => R.targetC(i.target).map(Some(_)), _ => Consequence.success(None))
          previous = requested.flatMap(target => retained.find(_._2 == target))
          result <- previous match {
            case Some((direction, target)) => input match {
              case Left(answer) if R.Direction(target.asJson, answer.choice, answer.rationale, answer.participant,
                  ContextReference(answer.reference.identity, answer.reference.revision)) == direction =>
                Consequence.success(_renewal_output(target, "already-resumed", "Original standalone renewal retained"))
              case _ => N.invalid("Repeated standalone renewal differs from its original direction")
            }
            case None if input.isRight && payload.state.stage != "Human" && retained.nonEmpty =>
              Consequence.success(_renewal_output(retained.head._2, "already-resumed", "Latest standalone renewal retained"))
            case None => for {
              _ <- if (current.suspension.isEmpty && R.standaloneEligible(payload)) Consequence.unit
                else N.invalid("Standalone repair has no exact exhausted window or has pending work")
              frontier <- WorkflowInstanceRecordJsonV1.encodeC(current).flatMap(text =>
                io.circe.parser.parse(text).fold(e => N.invalid(e.message), Consequence.success))
              target = R.Target(owner, session, payload.state.participant, current.revision.value, frontier, payload)
              result <- input match {
                case Right(_) => Consequence.success(_renewal_output(target, "decision-required", "Separate exact Human direction is required"))
                case Left(answer) => for {
                  _ <- if (requested.contains(target)) Consequence.unit else N.invalid("Standalone renewal target changed")
                  reference = ContextReference(answer.reference.identity, answer.reference.revision)
                  _ <- if (!retained.exists(_._1.reference == reference)) Consequence.unit
                    else N.invalid("Standalone renewal requires a distinct Human reference")
                  binding <- R.standaloneBindingC(owner, target, answer.choice, answer.rationale, answer.participant, reference)
                  _ <- evidence.admitC(selected, reference, binding)
                  response <- if (answer.choice == "Defer") Consequence.success(_renewal_output(target, "deferred", "Human deferred; no checkpoint appended"))
                    else for {
                      _ <- if (h.root == payload.root && h.branch == payload.branch && h.repository == payload.state.input.repositoryIdentity)
                        Consequence.unit else N.invalid("Standalone renewal crosses its host root, branch or repository")
                      _ <- N.freshC(payload, selected)
                      direction = R.Direction(target.asJson, answer.choice, answer.rationale, answer.participant, reference)
                      _ <- N.saveC(h, storage, current, payload.copy(state = payload.state.copy(stage = "Repair"),
                        repairContinuation = Some(direction)), selected)
                    } yield _renewal_output(target, "resumed-awaiting-advance", "Same standalone Session retains the renewed repair window")
                } yield response
              }
            } yield result
          }
        } yield result
      }
    })
    private def _renewal_output(target: R.Target, outcome: String, message: String): OperationResponse =
      NativeWorkflowOperationOutput.response(V.GoalTaskRepairContinuationDescriptionResult(target.sessionId,
        target.componentInstance, outcome, message, target.asJson.noSpaces, R.choicesFor(target), "resumeStandaloneFixRepair"))
  }

  private final class Operation(start: Boolean, h: N.Host, definition: DefinitionBinding,
    selections: ProfileStartAdmission.CallScopedSelectionPort) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (start)
      SmWorkflowComponent.StandaloneFixServiceService.StartStandaloneFixOperation
      else SmWorkflowComponent.StandaloneFixServiceService.AdvanceStandaloneFixOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          session <- if (start) NativeWorkflowOperationInput.startSessionC(incoming, core.executionContext)
            else NativeWorkflowOperationInput.textC(incoming, "sessionId")
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
          selected = core.copy(executionContext = context)
          result <- if (start) for {
            input <- NativeWorkflowOperationInput.valueC[V.StandaloneFixInput](incoming, "input")
            selection <- NativeWorkflowOperationInput.textC(incoming, "selectionId")
            participant <- NativeWorkflowOperationInput.textC(incoming, "participant")
            key <- NativeWorkflowOperationInput.textC(incoming, "idempotencyKey")
            adopted <- S.standaloneFixInputC(input)
            result <- N.startC(adopted, participant, key, selection, selections, h, definition, selected)
          } yield result else for {
            resume <- NativeWorkflowOperationInput.optionalTextC(incoming, StandaloneFixTerminalValidationResume.parameter)
            result <- resume.fold(N.advanceC(session, h, definition, selected))(raw =>
              StandaloneFixTerminalValidationResume.readC(raw).flatMap(
                StandaloneFixTerminalValidationResume.resumeC(session, h, definition, selected, _)))
          } yield result
        } yield NativeWorkflowOperationOutput.response(result)
      }
    })
  }

  private final class ReviewOriginStart(h: N.Host, definition: DefinitionBinding,
    selections: ProfileStartAdmission.CallScopedSelectionPort) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      SmWorkflowComponent.StandaloneFixServiceService.StartStandaloneReviewFixOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          session <- NativeWorkflowOperationInput.startSessionC(incoming, core.executionContext)
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
          supplied <- NativeWorkflowOperationInput.valueC[V.StandaloneReviewFixInput](incoming, "input")
          input <- StandaloneReviewFix.fromPublicC(supplied)
          selection <- NativeWorkflowOperationInput.textC(incoming, "selectionId")
          participant <- NativeWorkflowOperationInput.textC(incoming, "participant")
          key <- NativeWorkflowOperationInput.textC(incoming, "idempotencyKey")
          result <- N.startC(input, participant, key, selection, selections, h, definition, core.copy(executionContext = context))
        } yield NativeWorkflowOperationOutput.response(result)
      }
    })
  }

  private final class CommitStart(route: String, h: N.Host, definition: DefinitionBinding,
    selections: ProfileStartAdmission.CallScopedSelectionPort) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      if (route == CommitExisting.directRoute) SmWorkflowComponent.StandaloneFixServiceService.StartDirectCommitOperation
      else SmWorkflowComponent.StandaloneFixServiceService.StartReviewedCommitOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          session <- NativeWorkflowOperationInput.startSessionC(incoming, core.executionContext)
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
          supplied <- NativeWorkflowOperationInput.valueC[V.CommitExistingInput](incoming, "input")
          input <- CommitExisting.fromPublicC(route, supplied)
          selection <- NativeWorkflowOperationInput.textC(incoming, "selectionId")
          participant <- NativeWorkflowOperationInput.textC(incoming, "participant")
          key <- NativeWorkflowOperationInput.textC(incoming, "idempotencyKey")
          result <- N.startC(input, participant, key, selection, selections, h, definition, core.copy(executionContext = context))
        } yield NativeWorkflowOperationOutput.response(result)
      }
    })
  }

  private final class InformationOperation(h: N.Host, definition: DefinitionBinding) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      SmWorkflowComponent.StandaloneFixServiceService.ResolveStandaloneFixDiagnosticInformationOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          input <- inputForCallC(incoming, core)
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.issuedWorkContext.runId))
          result <- StandaloneFixInformation.resolveC(h, definition, core.copy(executionContext = context), input)
        } yield NativeWorkflowOperationOutput.response(result)
      }
    })
  }

  private def provided: GeneratedProvidedApiAbi.Definition = {
    val p = domain.statemachine.providedapi.StandaloneFixWorkflowStateMachineProvidedApi4.workflow
    GeneratedProvidedApiAbi.Definition(p.schemaVersion, p.generator, p.identity, p.version,
      GeneratedProvidedApiAbi.WorkflowSourceCorrelation(GeneratedProvidedApiAbi.SourceIdentity(p.source.root.line),
        GeneratedProvidedApiAbi.SourceIdentity(p.source.definition.line)),
      p.providedOperations.map(o => GeneratedProvidedApiAbi.Operation(o.service, o.name, o.inputType, o.resultType,
        GeneratedProvidedApiAbi.SourceIdentity(o.source.line))))
  }
  private def completionC(h: N.Host, definition: DefinitionBinding, storage: WorkflowComponentStorage,
    core: Option[ActionCall.Core], resolved: Option[ContinuationResult[NativeWorkflowResultInput.Value]]): Consequence[spec.OperationDefinition] = for {
    native <- storage.bindCompletionC(N.completionOperation, N.inputCodec, N.resultCodec, N.closingType,
      (_, _) => Consequence.success(Vector.empty))
    operation <- provided.providedOperations.find(o => o.service == N.completionOperation.service && o.name == N.completionOperation.operation)
      .map(Consequence.success).getOrElse(N.invalid("Standalone completion is absent from its provided ABI"))
    result <- {
      val issued = new IssuedWorkOrderPersistence[S.Work] {
        def putIfAbsentC(work: WorkflowInteraction[S.Work, Nothing]) = N.invalid("Submission cannot issue work")
        def loadC(id: ContinuationIdentity) = core.map(call => storage.bindIssuedC(N.completionOperation, N.inputCodec)
          .flatMap(_.loadC(id)(using call.executionContext))).getOrElse(N.invalid("Submission lookup requires its current call"))
      }
      var decodedWork = Option.empty[S.Work]
      val codec = new WorkflowCompletionServiceOperation.Codec[S.Result] {
        val resultTypeIdentity = N.resultCodec.typeIdentity
        def decodeC(request: Request) = for {
          submitted <- resolved.map(NativeWorkflowResultInput.typedC(_, N.resultCodec))
            .getOrElse(N.invalid("Completion requires the actual resolved business result"))
          actual <- issued.loadC(submitted.continuationId).flatMap(_.map(Consequence.success)
            .getOrElse(N.invalid("Actual assigned work missing")))
          work <- NativeWorkflowOperationOutput.workInputC(actual)
          _ <- core.map(c => GoalPhaseParticipantAdmission.admitC(work.state.participant, c.executionContext))
            .getOrElse(N.invalid("Completion requires its current actor"))
          _ = decodedWork = Some(work)
        } yield submitted
        def encodeC(resume: ContinuationRuntime.Resume) = N.invalid("Completion requires a canonical committed result")
        override def encodeAfterCommitC(resume: ContinuationRuntime.Resume, submitted: ContinuationResult[S.Result],
          completed: Option[InstanceRecord]): Consequence[OperationResponse] = for {
          record <- completed.map(Consequence.success).getOrElse(N.invalid("Managed completion has no committed instance"))
          work <- decodedWork.map(Consequence.success).getOrElse(N.invalid("Completion has no actual decoded work"))
        } yield NativeWorkflowOperationOutput.response(N.view(record, work.state, "Submitted",
          "Native semantic result retained. A separate normal Advance owns fresh validation and acceptance."))
      }
      val closing = new WorkflowCompletionServiceOperation.ClosingProgram[S.Result] {
        def selectC(submitted: ContinuationResult[S.Result], current: InstanceRecord) = core.map { call => for {
          actual <- issued.loadC(submitted.continuationId).flatMap(_.map(Consequence.success).getOrElse(N.invalid("Result is not assigned")))
          _ <- WorkflowProtocolV1.admitResultC(actual, submitted)
          work <- actual.current match {
            case order: WorkflowContinuation.WorkOrder[S.Work] => N._admit_operating_execution_c(order, submitted.evidence)
              .flatMap(_ => order.request.input.map(i => Consequence.success(i.value)).getOrElse(N.invalid("Assigned input missing")))
            case _ => N.invalid("Result is not standalone WorkOrder")
          }
          revision <- scala.util.Try(work.sourceRevision.toLong).toOption.map(Consequence.success)
            .getOrElse(N.invalid("Assigned source revision is malformed"))
          payload <- N.loadPayloadC(storage, current.identity.value, revision, call)
          _ <- if (work.operatingProfile.flatMap(_.fixWorkspace).forall(boundary =>
              boundary.branch == payload.branch && work.dispatchRoot.contains(payload.root) &&
              work.operatingProfile.flatMap(_.workScope).exists(scope =>
                scope.identity == submitted.continuationId.value && scope.base.contains(payload.baseHead)))) Consequence.unit
            else N.invalid("FIX execution capture crosses its retained workspace or continuation")
          _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, call.executionContext)
          _ <- if (payload.state == work.state && work.session == current.identity.value && work.kind == payload.state.stage)
            Consequence.unit else N.invalid("Result crosses the retained standalone request")
          _ <- S.admitResultC(work, submitted.result.value)
          _ <- if (submitted.evidence.workerIdentity.exists(_.nonEmpty)) Consequence.unit
            else N.invalid("Actual semantic completion requires its worker identity, without inventing execution placement")
          observation <- RepositorySyncManagedGitObservation.observeC(call)
          root <- RepositorySyncManagedGitObservation.rootC(call)
          _ <- if (root == payload.root && observation.branch == payload.branch && observation.head == payload.baseHead &&
            (payload.state.input.commitSelection.nonEmpty || observation.dirty.forall(d =>
              payload.unrelated.exists(_.contains(d)) || S.owned(d.path, payload.state.input.ownedPaths) && d.renamedFrom.forall(S.owned(_, payload.state.input.ownedPaths)))))
            Consequence.unit else N.invalid("Semantic completion changed HEAD or exceeded ownership")
          _ <- if (work.kind == "Review") for {
            _ <- N.freshC(payload, call)
            _ <- h.review.map(_.admitStandaloneC(call, work, submitted)).getOrElse(N.invalid("Independent review evidence installation is absent"))
            _ <- if (submitted.evidence.workerIdentity.exists(w => w.nonEmpty && !payload.implementationWorker.contains(w) && !payload.implementationWorkers.getOrElse(Vector.empty).contains(w)))
              Consequence.unit else N.invalid("Review requires an actual different worker identity")
          } yield () else Consequence.unit
          next <- current.appendC(current.revision, N.history(current,
            "standalone-completed:" + work.sourceRevision + ":" + submitted.continuationId.value))
        } yield WorkflowCompletionServiceOperation.SelectedClosing(
          ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], ActionExecution](
            ActionExecution.Completed(StateMachineOperationResult(N.closingType, submitted.resultReference))), Some(next))
        }.getOrElse(N.invalid("Closing requires its actual native call"))
      }
      val instances = CallScopedWorkflowInstances.managed(h.configuration, definition, h.instances, h.continuations)
      val actual = core.fold[WorkflowInstancePersistence](instances)(CallScopedWorkflowInstances.forCall(instances, _))
      val declared = SmWorkflowComponent.StandaloneFixServiceService.SubmitStandaloneFixWorkResultOperation
      WorkflowCompletionServiceOperation.bindC(provided, operation, declared.specification.request, declared.specification.response,
        codec, ContinuationRuntime.empty, issued, actual, h.configuration,
        () => throw new IllegalStateException("Standalone completion requires canonical managed UoW"), Some(closing), Some(native),
        descriptiveAttributes = declared.specification.content.descriptiveAttributes)
    }
  } yield result
}
