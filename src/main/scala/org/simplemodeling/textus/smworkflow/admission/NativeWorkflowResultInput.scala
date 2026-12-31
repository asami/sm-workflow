package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import java.nio.charset.StandardCharsets
import scala.reflect.ClassTag
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.component.ComponentCreate
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.resource.ResourceReference
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{Configuration, DefinitionBinding, InstanceIdentity, InstanceRecord}
import org.goldenport.cncf.datastore.DataStore
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V

/** Named business results address one execution's current assignment directly.
  * Native completion consumes the typed result and owns its state, scope,
  * participant and update boundary. Public callers supply no control envelope.
  * @since   Oct.  9, 2026
  *  version Nov. 28, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object NativeWorkflowResultInput {
  type Value = StandaloneFixExecution.Result | GoalPhaseNativeWork.Result | GoalPhaseOrderedHumanDecision.Answer | GoalPhaseFindingRecording.Result |
    SplitPhaseExplicitPartitionSemantic.Judgment | SplitPhaseScopeSemantic.Judgment |
    SplitPhaseExplicitReasoningSemantic.Judgment | SplitPhaseHumanDirectionAnswerContract.Answer |
    RepositorySyncConflictSemantic.Result | RepositorySyncNativeMergeReview.Result |
    RepositorySyncHumanConflict.Answer | RepositorySyncPolicyDecision.Answer | RepositorySyncNativeMergeRepair.Result | RepositorySyncPurpose.Result


  trait Receiver extends spec.OperationDefinition {
    final def createOperationRequest(request: Request): Consequence[OperationRequest] =
      _invalid("completion requires its resolved result input")
    def createResultOperationRequestC(request: Request,
      result: ContinuationResult[Value]): Consequence[OperationRequest]
  }

  private trait ResolvedAction extends CommandAction {
    def resolvedResult: ContinuationResult[Value]
  }
  def resolvedC(core: ActionCall.Core): Consequence[ContinuationResult[Value]] = core.action match {
    case action: ResolvedAction => Consequence.success(action.resolvedResult)
    case _ => _invalid("completion query has no resolved result input")
  }

  // The concrete completion consumes its business type without serialization
  // or a second JSON decoder. This is the private heterogeneous callback bridge.
  def typedC[A: ClassTag](result: ContinuationResult[Value], codec: WorkflowResultJsonV1.PayloadCodec[A]):
      Consequence[ContinuationResult[A]] =
    summon[ClassTag[A]].unapply(result.result.value) match {
      case Some(value) => Consequence.success(ContinuationResult(result.handle, result.runId, result.continuationId,
        result.expectedRevision, result.contextSnapshot, TypedValue(result.result.typeIdentity, value),
        result.resultReference, result.completionFacts, result.evidence))
      case None => _invalid("completion requires business value " + codec.typeIdentity)
    }

  private def _resolved_action(command: CommandAction, result: ContinuationResult[Value]): CommandAction =
    new ResolvedAction {
      val request = command.request
      val resolvedResult = result
      override def commandExecutionMode = command.commandExecutionMode
      def createCall(core: ActionCall.Core): ActionCall = command.createCall(core)
    }
  private final case class SelectedValue(resolve: (ResourceReference => Consequence[String]) => Consequence[Value])
  private final case class Submission(session: String, value: SelectedValue,
    reference: Option[ContextReference], facts: Vector[ContextReference], evidence: ExecutionEvidence,
    issuedContext: Option[Json] = None, partialWork: Option[ContextReference] = None)
  private final case class Assigned(handle: WorkflowHandle, request: ContinuationRequest[?], issuedContext: Option[Json] = None)
  private final case class Target(operation: StateMachineOperationIdentity,
    readC: Request => Consequence[SelectedValue],
    load: (WorkflowComponentStorage, ContinuationIdentity, ExecutionContext) => Consequence[Assigned])

  def standalone(service: spec.ServiceDefinition, creation: ComponentCreate,
    host: StandaloneFixNativeRun.Host, definition: DefinitionBinding): spec.ServiceDefinition =
    _service(service, creation, host.configuration, host.instances, host.continuations, definition,
      Vector(_work(StandaloneFixNativeRun.completionOperation, StandaloneFixNativeRun.inputCodec, request => for {
        value <- NativeWorkflowOperationInput.valueC[V.StandaloneFixWorkResult](request, "result")
        assessment <- GoalPhaseFixAssessment.internalReportC(value.fixAssessment)
        diagnosis <- IncrementalSbtDiagnosisRepair.fromPublicC(value.diagnosticRepair)
      } yield StandaloneFixExecution.Result(value.outcome, value.summary, value.findings,
        value.conditions.toVector.map(c => StandaloneFixExecution.Condition(c.identity, c.satisfied, c.detail)),
        value.unresolvedQuestions, diagnosis, assessment, StandaloneReviewFix.dispositions(value.reviewDispositions)))))

  def task(service: spec.ServiceDefinition, creation: ComponentCreate,
    host: BoundedWorkRuntime.Host, definition: DefinitionBinding, engine: BoundedWorkNativeRun = GoalTaskNativeRun): spec.ServiceDefinition =
    _service(service, creation, host.configuration, host.instances, host.continuations, definition,
      Vector(_work(engine.completionOperation, engine.inputCodec, request => if (engine.delegation) for {
        value <- NativeWorkflowOperationInput.valueC[V.DelegateTaskWorkResult](request, "result")
        assessment <- GoalPhaseFixAssessment.internalReportC(value.fixAssessment)
        diagnosis <- IncrementalSbtDiagnosisRepair.fromPublicC(value.diagnosticRepair)
      } yield StandaloneFixExecution.Result(value.outcome, value.summary, value.findings,
        value.conditions.toVector.map(c => StandaloneFixExecution.Condition(c.identity, c.satisfied, c.detail)),
        value.unresolvedQuestions, diagnosis, assessment) else for {
        value <- NativeWorkflowOperationInput.valueC[V.GoalTaskWorkResult](request, "result")
        assessment <- GoalPhaseFixAssessment.internalReportC(value.fixAssessment)
        diagnosis <- IncrementalSbtDiagnosisRepair.fromPublicC(value.diagnosticRepair)
      } yield StandaloneFixExecution.Result(value.outcome, value.summary, value.findings,
        value.conditions.toVector.map(c => StandaloneFixExecution.Condition(c.identity, c.satisfied, c.detail)),
        value.unresolvedQuestions, diagnosis, assessment))))

  def goal(service: spec.ServiceDefinition, creation: ComponentCreate,
    declaration: GoalPhaseNativeRun.Declaration, definition: DefinitionBinding): spec.ServiceDefinition =
    _service(service, creation, declaration.configuration, declaration.instances, declaration.continuations, definition,
      Vector(
        _work(GoalPhaseNativeRun.completionOperation, GoalPhaseNativeWork.inputCodec, goalResultC),
        _work(GoalPhaseNativeFindingRecording.completionOperation, GoalPhaseFindingRecording.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.GoalPhaseFindingRecordingResult](request, "result").map[Value](value =>
            GoalPhaseFindingRecording.Result(value.outcome, value.summary, value.items.map(item =>
              GoalPhaseFindingRecording.ItemResult(ContextReference(item.sourceReference.identity, item.sourceReference.revision),
                item.identity, item.outcome, item.records.map(r => GoalPhaseFindingRecording.SavedSection(r.file, r.section)), item.rationale))))),
        _decision(GoalPhaseOrderedHumanDecision.completionOperation, GoalPhaseOrderedHumanDecision.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.GoalPhaseOrderedDecisionAnswer](request, "answer").map[Value](value =>
            GoalPhaseOrderedHumanDecision.Answer(value.choice, value.rationale)))))

  /** Inspect the acquired complete public result before generated conversion
    * can discard enriched admission fields. The completion consumes this typed
    * value, including when the original transport contains only resultResource.
    */
  private[admission] def goalResultC(request: Request): Consequence[GoalPhaseNativeWork.Result] = for {
    record <- NativeWorkflowOperationInput.recordC(request, "result")
    _ <- if (!record.fields.exists(f => Set("callerRouteObservation", "caller_route_observation")(f.key.toString))) Consequence.unit
      else _invalid("callerRouteObservation is a named caller input, not a worker result field")
    caller <- request.toRecord.getAny("callerRouteObservation") match {
      case None => Consequence.success(Option.empty[GoalPhasePhaseMetrics.RouteFact])
      case Some(_) => for {
        raw <- NativeWorkflowOperationInput.recordC(request, "callerRouteObservation")
        jsonText <- raw.toJsonStringC
        json <- io.circe.parser.parse(jsonText).fold(e => _invalid(e.message), Consequence.success)
        _ <- if (json.noSpaces.length <= 1048576 && json.asObject.exists(_.keys.toSet == Set("schemaVersion", "source", "revision", "state")) &&
          json.hcursor.get[String]("schemaVersion").toOption.contains("sm-workflow.caller-route-observation.v1")) Consequence.unit
          else _invalid("caller route observation requires its closed bounded envelope")
        source <- json.hcursor.get[String]("source").fold(e => _invalid(e.message), Consequence.success)
        revision <- json.hcursor.get[Long]("revision").fold(e => _invalid(e.message), Consequence.success)
        state <- json.hcursor.get[Json]("state").fold(e => _invalid(e.message), Consequence.success)
        _ <- if (!record.getString("outcome").exists(Set("declined", "blocked", GoalPhasePartialWork.outcome)) ||
            (state.hcursor.get[String]("schema").contains("sm-workflow.caller-dispatch.v1") &&
              state.hcursor.get[String]("status").contains("RETURNED"))) Consequence.unit
          else _invalid("Partial, declined or blocked work requires a returned caller dispatch observation when supplied")
        _ <- if (!record.getString("outcome").contains(GoalPhasePartialWork.outcome)) Consequence.unit
          else for {
            returned <- state.hcursor.get[Json]("semanticResult").fold(e => _invalid(e.message), Consequence.success)
            supplied <- record.toJsonStringC.flatMap(text =>
              io.circe.parser.parse(text).fold(e => _invalid(e.message), Consequence.success))
            observed <- GoalPhaseNativeMetadata.normalizePublicJson(returned).fold(_invalid(_), Consequence.success)
            actual <- GoalPhaseNativeMetadata.normalizePublicJson(supplied).fold(_invalid(_), Consequence.success)
            _ <- if (observed == actual) Consequence.unit
              else _invalid("Partial result differs from the worker's retained caller return")
          } yield ()
        session <- state.hcursor.downField("request").get[String]("session_id").toOption
          .orElse(state.hcursor.downField("request").get[String]("sessionId").toOption)
          .map(Consequence.success).getOrElse(_invalid("caller route observation has no session"))
        requestState = state.hcursor.downField("request")
        issued = requestState.downField("issuedWorkContext").focus.orElse(requestState.downField("issued_work_context").focus).getOrElse(Json.Null).hcursor
        issuedRevision = issued.get[String]("expectedRevision").toOption.orElse(issued.get[String]("expected_revision").toOption)
          .flatMap(s => scala.util.Try(s.toLong).toOption)
        requirement = issued.downField("executionRequirement").focus.orElse(issued.downField("execution_requirement").focus).getOrElse(Json.Null).hcursor
        disposition = requirement.downField("disposition")
        issuedOrigin = disposition.get[String]("originContextIdentity").toOption.orElse(disposition.get[String]("origin_context_identity").toOption)
        _ <- if (issuedRevision.contains(revision) && issuedOrigin.contains(source)) Consequence.unit
          else _invalid("caller route snapshot crosses its issued revision or caller")
        route <- org.simplemodeling.textus.smworkflow.caller.NativeCallerPhaseMetrics.retainedRoute(session, source, revision, state)
          .map(Consequence.success).getOrElse(_invalid("caller route observation is not a valid issued selection"))
      } yield Some(route)
    }
    _ <- GoalPhasePurposeRepair.validatePublicResultC(record)
    _ <- GoalPhaseWorkClassification.validatePublicAssessmentC(record)
    _ <- IncrementalSbtDiagnosisRepair.validatePublicResultC(record)
    _ <- GoalPhaseDependencyValidation.validatePublicResultC(record)
    followup <- GoalPhaseReviewFollowup.fromResultC(record)
    advisory <- GoalPhaseNativeWork.AdvisorySelection.fromResultC(record)
    value <- NativeWorkflowOperationInput.valueC[V.GoalPhaseWorkResult](request, "result")
    result <- goalReviewResultC(value, followup)
    partial <- GoalPhasePartialWork.publicResultC(record, result)
  } yield partial.copy(callerRouteObservation = caller, advisorySelection = advisory)

  private[admission] def goalReviewResultC(value: V.GoalPhaseWorkResult,
    followup: Option[GoalPhaseReviewFollowup.Request]): Consequence[GoalPhaseNativeWork.Result] = for {
    report <- GoalPhaseFixAssessment.internalReportC(value.fixAssessment)
    issues <- GoalPhaseFixIssues.internalReportC(value.issueReport)
    revision <- GoalPhasePlanRevision.fromPublicProposalC(value.planRevision)
    observations <- GoalPhaseFindingRecording.internalObservationsC(value.reviewObservations)
    dependency <- GoalPhaseDependencyScope.fromPublicProposalC(value.dependencyProposal)
    conditions <- GoalPhaseNativeReviewCompletion.fromPublicConditionsC(value.completionConditions)
    sources <- GoalPhasePurposeRepair.internalSourcesC(value.repairFindingSources)
    validation <- GoalPhaseDependencyValidation.fromPublicC(value.dependencyValidation)
    diagnostic <- IncrementalSbtDiagnosisRepair.fromPublicC(value.diagnosticRepair)
    assessment <- GoalPhaseWorkClassification.assessmentFromPublicC(value.contextAssessment)
  } yield GoalPhaseNativeWork.Result(value.outcome, value.summary, value.findings,
    GoalPhaseAcceptanceBoundary.internalReport(value.acceptance), report, issues, revision, observations, dependency, conditions, sources,
    dependencyValidation = validation, diagnosticRepair = diagnostic, contextAssessment = assessment, reviewFollowup = followup)

  def repository(service: spec.ServiceDefinition, creation: ComponentCreate,
    declaration: RepositorySyncManagedFetch.Declaration, definition: DefinitionBinding): spec.ServiceDefinition =
    _service(service, creation, declaration.configuration, declaration.instances, declaration.continuations, definition,
      Vector(
        _work(RepositorySyncPurposeContinuation.completionOperation, RepositorySyncPurpose.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.RepositorySyncPurposeResult](request, "result").flatMap(value =>
            RepositorySyncPurpose.fromPublicC(value).map[Value](identity)))
          .copy(readC = request => NativeWorkflowResourceInput.selectC[V.RepositorySyncPurposeResult](request, "result", "resultResource")
            .map(source => SelectedValue(reader => NativeWorkflowResourceInput.readC(source, reader, "result").flatMap(value =>
              RepositorySyncPurpose.fromPublicC(value).map[Value](identity))))),
        _work(RepositorySyncNativeConflictContinuation.completionOperation, RepositorySyncConflictSemantic.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.RepositorySyncConflictResult](request, "result").map[Value](value =>
            RepositorySyncConflictSemantic.Result(value.decision, value.resolutions.map(_resolution), value.rationale)))
          .copy(readC = request => NativeWorkflowResourceInput.selectC[V.RepositorySyncConflictResult](request, "result", "resultResource")
            .map(source => SelectedValue(read => NativeWorkflowResourceInput.readC(source, read, "result").map[Value](value =>
              RepositorySyncConflictSemantic.Result(value.decision, value.resolutions.map(_resolution), value.rationale))))),
        _work(RepositorySyncNativeMergeReviewContinuation.completionOperation, RepositorySyncNativeMergeReview.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.RepositorySyncNativeMergeReviewResult](request, "result")
            .flatMap(value => RepositorySyncNativeMergeReview.fromPublicC(value).map[Value](identity))),
        _work(RepositorySyncNativeMergeRepairContinuation.completionOperation, RepositorySyncNativeMergeRepair.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.RepositorySyncNativeMergeRepairResult](request, "result")
            .flatMap(value => RepositorySyncNativeMergeRepair.fromPublicC(value).map[Value](identity)))
          .copy(readC = request => NativeWorkflowResourceInput.selectC[V.RepositorySyncNativeMergeRepairResult](request, "result", "resultResource")
            .map(source => SelectedValue(reader => NativeWorkflowResourceInput.readC(source, reader, "result")
              .flatMap(value => RepositorySyncNativeMergeRepair.fromPublicC(value).map[Value](identity))))),
        _decision(RepositorySyncPolicyDecision.completionOperation, RepositorySyncPolicyDecision.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.RepositorySyncPolicyDecisionAnswer](request, "answer").map[Value](value =>
            RepositorySyncPolicyDecision.Answer(value.choice, value.rationale))),
        _decision(RepositorySyncHumanConflict.completionOperation, RepositorySyncHumanConflict.inputCodec, request =>
          NativeWorkflowOperationInput.valueC[V.RepositorySyncHumanConflictAnswer](request, "answer").map[Value](value =>
            RepositorySyncHumanConflict.Answer(value.choice, value.resolutions.map(_resolution), value.rationale)))))

  def split(service: spec.ServiceDefinition, creation: ComponentCreate,
    declaration: SplitPhaseManagedStartAssembly.Declaration, definition: DefinitionBinding): spec.ServiceDefinition = {
    val human = Target(SplitPhaseNativeHumanDirection.completionOperation,
      request => _human_c(request).map(value => SelectedValue(_ => Consequence.success(value))), (storage, identity, context) =>
      if (SplitPhaseManagedReasoningHumanCompletion.isReasoning(identity))
        _decision(SplitPhaseNativeHumanDirection.completionOperation, SplitPhaseReasoningHumanDirection.inputCodec, _human_c)
          .load(storage, identity, context)
      else _decision(SplitPhaseNativeHumanDirection.completionOperation, SplitPhaseNativeHumanDirection.inputCodec, _human_c)
        .load(storage, identity, context))
    _service(service, creation, declaration.configuration, declaration.instances, declaration.continuations, definition,
      Vector(
        _work(SplitPhaseExplicitPartitionContext.completionOperation, SplitPhaseExplicitPartitionSemanticJson.requestCodec, _partition_c),
        _work(SplitPhaseTypedScopeWorkIssue.completionOperation, SplitPhaseScopeSemanticJson.requestCodec, _scope_c),
        _work(SplitPhaseTypedReasoningWorkIssue.completionOperation, SplitPhaseExplicitReasoningSemanticJson.requestCodec, _reasoning_c),
        human))
  }

  private def _work[W](operation: StateMachineOperationIdentity,
    codec: WorkflowResultJsonV1.PayloadCodec[W], read: Request => Consequence[Value]): Target =
    Target(operation, request => {
      val record = request.toRecord
      (record.getAny("result"), record.getAny("resultResource")) match {
        case (Some(_), None) => read(request).map(value => SelectedValue(_ => Consequence.success(value)))
        case (None, Some(resource: String)) => NativeWorkflowResourceInput.referenceC(resource).map(reference =>
          SelectedValue(reader => reader(reference).flatMap(GoalPhasePrerequisitePublicationRecovery.validateBusinessTextC)
            .flatMap(NativeWorkflowOperationInput.decodeValueC[Record](_, "result"))
            .flatMap(value => read(request.copy(properties = request.properties.filterNot(p =>
              Set("result", "resultResource")(p.name)) :+ Property("result", value, None))))))
        case _ => _invalid("semantic completion requires exactly one result or resultResource")
      }
    }, (storage, identity, context) =>
      storage.bindIssuedC(operation, codec).flatMap(_.loadC(identity)(using context)).flatMap {
        case Some(value) => value.current match {
          case order: WorkflowContinuation.WorkOrder[?] =>
            if (Set(GoalTaskNativeRun.completionOperation, DelegateTaskNativeRun.completionOperation)(operation)) for {
              input <- order.request.input.map(_.value).collect { case work: StandaloneFixExecution.Work => work }
                .map(Consequence.success).getOrElse(_invalid("Task result target has no Task business input"))
              context <- NativeWorkflowIssuedWorkContext.fromIssuedC(value,
                if (input.kind == "Review") NativeWorkflowIssuedWorkContext.Mode.Review else NativeWorkflowIssuedWorkContext.Mode.Implementation, codec)
              json <- _context_json_c(context.toRecord())
            } yield Assigned(value.handle, order.request, Some(json))
            else Consequence.success(Assigned(value.handle, order.request))
          case _ => _invalid("result target is not issued semantic work")
        }
        case None => _invalid("result target has no actual issued work")
      })

  private def _decision[W](operation: StateMachineOperationIdentity,
    codec: WorkflowResultJsonV1.PayloadCodec[W], read: Request => Consequence[Value]): Target =
    Target(operation, request => read(request).map(value => SelectedValue(_ => Consequence.success(value))), (storage, identity, context) =>
      storage.bindDecisionC(operation, codec).flatMap(_.loadC(identity)(using context)).flatMap {
        case Some(value) => value.current match {
          case question: WorkflowContinuation.Decision[?] => Consequence.success(Assigned(value.handle, question.request))
          case _ => _invalid("result target is not an issued Human question")
        }
        case None => _invalid("result target has no actual issued question")
      })

  private def _service(service: spec.ServiceDefinition, creation: ComponentCreate, configuration: Configuration,
    instances: DataStore.CollectionId, continuations: DataStore.CollectionId, definition: DefinitionBinding,
    targets: Vector[Target]): spec.ServiceDefinition = {
    val operations = service.operations.operations.toVector.map(operation =>
      targets.find(_.operation.operation == operation.name).fold(operation)(target =>
        new Operation(operation, creation, configuration, instances, continuations, definition, target)))
    NativeWorkflowDescriptionMetadata.service(service,
      spec.OperationDefinitionGroup(NonEmptyVector.fromVectorUnsafe(operations)))
  }

  private final class Operation(original: spec.OperationDefinition, creation: ComponentCreate, configuration: Configuration,
    instances: DataStore.CollectionId, continuations: DataStore.CollectionId, definition: DefinitionBinding,
    target: Target) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(original)
    def createOperationRequest(request: Request): Consequence[OperationRequest] = for {
      session <- NativeWorkflowOperationInput.textC(request, "sessionId")
      value <- target.readC(request)
      reference <- NativeWorkflowOperationInput.optionalValueC[V.WorkflowArtifactReference](request, "resultReference")
      facts <- NativeWorkflowOperationInput.vectorC[V.WorkflowArtifactReference](request, "completionFacts")
      evidence <- NativeWorkflowOperationInput.optionalValueC[V.WorkflowExecutionEvidence](request, "executionEvidence")
        .flatMap(_evidence_c)
      issued <- if (Set(GoalTaskNativeRun.completionOperation, DelegateTaskNativeRun.completionOperation)(target.operation))
        NativeWorkflowOperationInput.optionalValueC[V.WorkflowIssuedWorkContext](request, "issuedWorkContext").flatMap {
          case None => Consequence.success(Option.empty[Json])
          case Some(_) => NativeWorkflowOperationInput.recordC(request, "issuedWorkContext").flatMap(_context_json_c).map(Some(_))
        } else Consequence.success(Option.empty[Json])
      partialwork <- if (target.operation == GoalPhaseNativeRun.completionOperation)
        NativeWorkflowOperationInput.optionalValueC[V.WorkflowArtifactReference](request, "partialWorkReference")
          .map(_.map(_reference))
        else Consequence.success(Option.empty[ContextReference])
    } yield BoundAction(request, Submission(session, value, reference.map(_reference), facts.map(_reference), evidence, issued, partialwork),
      original, creation, configuration, instances, continuations, definition, target)
  }

  private final case class BoundAction(request: Request, submission: Submission, original: spec.OperationDefinition,
    creation: ComponentCreate, configuration: Configuration, instances: DataStore.CollectionId,
    continuations: DataStore.CollectionId, definition: DefinitionBinding, target: Target) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      private var _delegate: Option[ActionCall] = None
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(executionContext, Some(submission.session))
        storage <- WorkflowComponentStorage.bindC(creation, SmWorkflowComponent.componentId, configuration,
          Vector(definition), instances, continuations)
        binding <- storage.bindInstancesC()(using context)
        current <- binding.loadC(InstanceIdentity(submission.session))(using context).flatMap {
          case Some(value) => Consequence.success(value)
          case None => _invalid("result session has no native execution")
        }
        _ <- WorkflowForceClosure.requireOpenC(current)
        identity <- current.suspension.map(value => Consequence.success(
          ContinuationIdentity(value.continuationIdentity.value)))
          .getOrElse(_invalid("result session has no pending assignment"))
        assigned <- target.load(storage, identity, context)
        _ <- if (target.operation == GoalTaskNativeRun.completionOperation)
          _admit_task_context_c(storage, current, assigned, submission, context) else if (target.operation == DelegateTaskNativeRun.completionOperation)
          _admit_delegate_context_c(storage, current, assigned, submission, context) else Consequence.unit
        value <- submission.value.resolve(reference => WorkflowArtifactBudget.readTextC(core, reference, Some(StandardCharsets.UTF_8)))
        _ <- value match {
          case result: GoalPhaseNativeWork.Result if result.outcome == GoalPhasePartialWork.outcome =>
            val actual = ContextReference(assigned.request.continuationId.value, assigned.request.expectedRevision.value)
            if (submission.partialWork.contains(actual)) Consequence.unit
            else _invalid("Partial result requires the exact current issued WorkOrder and expected revision")
          case _ if submission.partialWork.nonEmpty => _invalid("partialWorkReference belongs only to a partial result")
          case _ => Consequence.unit
        }
        submitted <- _result_c(assigned, submission, value)
        operation <- original match {
          case receiver: Receiver => receiver.createResultOperationRequestC(BoundAction.this.request, submitted)
          case _ => _invalid("completion has no resolved result receiver")
        }
        result <- operation match {
          case command: CommandAction =>
            val action = _resolved_action(command, submitted)
            val call = action.createCall(core.copy(action = action, executionContext = context))
            _delegate = Some(call)
            call.execute()
          case _ => _invalid("result completion is not a command Operation")
        }
      } yield result
      override def afterCommitResponseC(response: OperationResponse): Consequence[OperationResponse] = {
        val selected = _delegate
        _delegate = None
        selected.map(_.afterCommitResponseC(response)).getOrElse(_invalid("result completion was not executed"))
      }
    }
  }

  private def _context_json_c(record: Record): Consequence[Json] = for {
    text <- record.toJsonStringC
    json <- io.circe.parser.parse(text).fold(e => _invalid(e.message), Consequence.success)
    normalized <- GoalPhaseNativeMetadata.normalizePublicJson(json).fold(_invalid(_), Consequence.success)
  } yield normalized

  /** Correlates a result with its issued request; it authenticates no worker.
    * Recovery history survives ordinary checkpoint and completion progression. */
  private def _admit_task_context_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    assigned: Assigned, submission: Submission, context: ExecutionContext): Consequence[Unit] = for {
    adapter <- storage.bindWorkOrderSupersessionC(GoalTaskNativeRun.completionOperation,
      GoalTaskNativeRun.inputCodec, GoalTaskMalformedIssuedWorkRecovery.checkpointCodec)
    recovered = current.history.filter(_.causation.value.startsWith(GoalTaskMalformedIssuedWorkRecovery.resumeCause))
    _ <- recovered.foldLeft(Consequence.unit) { (prior, entry) => prior.flatMap { _ =>
      val old = entry.causation.value.stripPrefix(GoalTaskMalformedIssuedWorkRecovery.resumeCause)
      adapter.loadRetainedC(ContinuationIdentity(old), current.identity)(using context).flatMap {
        case Some(saved) if saved.receipt.nextRevision == entry.revision &&
          saved.receipt.payload.direction.target.sessionId == current.identity.value => Consequence.unit
        case _ => _invalid("Task recovery history has no matching committed disposition")
      }
    } }
    scopeAdapter <- storage.bindWorkOrderSupersessionC(GoalTaskNativeRun.completionOperation,
      GoalTaskNativeRun.inputCodec, GoalTaskScopeCorrection.checkpointCodec)
    corrections = current.history.filter(_.causation.value.startsWith(GoalTaskScopeCorrection.resumeCause))
    _ <- corrections.foldLeft(Consequence.unit) { (prior, entry) => prior.flatMap { _ =>
      val old = entry.causation.value.stripPrefix(GoalTaskScopeCorrection.resumeCause)
      scopeAdapter.loadRetainedC(ContinuationIdentity(old), current.identity)(using context).flatMap {
        case Some(saved) if saved.receipt.nextRevision == entry.revision &&
            saved.receipt.payload.target.sessionId == current.identity.value &&
            saved.receipt.payload.target.oldContinuationId == old => Consequence.unit
        case _ => _invalid("Task scope-correction history has no matching committed disposition")
      }
    } }
    _ <- submission.issuedContext match {
      case Some(value) if assigned.issuedContext.contains(value) => Consequence.unit
      case Some(_) => _invalid("Task result issuedWorkContext differs from the actual current issued request")
      case None if recovered.nonEmpty || corrections.nonEmpty => _invalid("A recovered or scope-corrected Task result requires its actual issuedWorkContext")
      case None => Consequence.unit
    }
  } yield ()

  private def _admit_delegate_context_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    assigned: Assigned, submission: Submission, context: ExecutionContext): Consequence[Unit] = for {
    adapter <- storage.bindWorkOrderSupersessionC(DelegateTaskNativeRun.completionOperation,
      DelegateTaskNativeRun.inputCodec, DelegateTaskScopeCorrection.checkpointCodec)
    corrections = current.history.filter(_.causation.value.startsWith(DelegateTaskScopeCorrection.resumeCause))
    _ <- corrections.foldLeft(Consequence.unit) { (prior, entry) => prior.flatMap { _ =>
      val old = entry.causation.value.stripPrefix(DelegateTaskScopeCorrection.resumeCause)
      adapter.loadRetainedC(ContinuationIdentity(old), current.identity)(using context).flatMap {
        case Some(saved) if saved.receipt.nextRevision == entry.revision &&
            saved.receipt.payload.target.sessionId == current.identity.value &&
            saved.receipt.payload.target.oldContinuationId == old => Consequence.unit
        case _ => _invalid("Task scope-correction history has no matching committed disposition")
      }
    } }
    _ <- submission.issuedContext match {
      case Some(value) if assigned.issuedContext.contains(value) => Consequence.unit
      case Some(_) => _invalid("DelegateTask result issuedWorkContext differs from its actual current issue")
      case None if corrections.nonEmpty => _invalid("A scope-corrected DelegateTask requires its actual issuedWorkContext")
      case None => Consequence.unit
    }
  } yield ()

  private def _result_c(assigned: Assigned, submission: Submission, value: Value): Consequence[ContinuationResult[Value]] = {
    val request = assigned.request
    request.resultType.map(_.value).map { resulttype =>
      _result_reference_c(request, submission.reference).map(reference =>
        ContinuationResult(assigned.handle, request.runId, request.continuationId,
          request.expectedRevision, request.context.snapshot, TypedValue(resulttype, value),
          reference, submission.facts, submission.evidence))
    }.getOrElse(_invalid("issued result has no declared result type"))
  }

  private def _result_reference_c(request: ContinuationRequest[?],
    supplied: Option[ContextReference]): Consequence[ContextReference] = request.input.map(_.value) match {
    case Some(value: SplitPhaseExplicitPartitionSemantic.Request) =>
      Consequence.success(ContextReference(value.reply.result.identity, value.reply.result.revision))
    case Some(value: SplitPhaseScopeSemantic.Request) =>
      Consequence.success(ContextReference(value.result.identity, value.result.revision))
    case Some(value: SplitPhaseExplicitReasoningSemantic.Request) =>
      Consequence.success(ContextReference(value.result.identity, value.result.revision))
    case _ => supplied.map(Consequence.success).getOrElse(
      _invalid("completion requires its actual result or evidence reference"))
  }

  private def _reference(value: V.WorkflowArtifactReference): ContextReference =
    ContextReference(value.identity, value.revision)

  private def _evidence_c(value: Option[V.WorkflowExecutionEvidence]): Consequence[ExecutionEvidence] = value match {
    case None => Consequence.success(ExecutionEvidence(Vector.empty, None, None))
    case Some(value) =>
      val observation = value.execution match {
        case None => Consequence.success(Option.empty[ExecutionObservation])
        case Some(actual) => ExecutionPlacement.values.find(_.value == actual.placement)
          .map(placement => Consequence.success(Some(ExecutionObservation(placement,
            actual.originContextIdentity, actual.executorContextIdentity, actual.profileIdentity))))
          .getOrElse(_invalid("unsupported execution placement"))
      }
      observation.map(execution => ExecutionEvidence(value.references.map(_reference),
        value.workerIdentity, value.modelIdentity, execution = execution))
  }

  private def _resolution(value: V.RepositorySyncConflictResolution): RepositorySyncConflictSemantic.Resolution =
    RepositorySyncConflictSemantic.Resolution(value.conflictIdentity, value.text)

  private def _enum_c[A](values: Array[A], value: String): Consequence[A] =
    values.find(_.toString == value).map(Consequence.success)
      .getOrElse(_invalid("unknown business alternative " + value))

  private def _partition_c(request: Request): Consequence[Value] = {
    import SplitPhaseExplicitPartitionSemantic as S
    import SplitPhaseExplicitProposalPrecheck as P
    for {
      value <- NativeWorkflowOperationInput.valueC[V.SplitPhasePartitionSemanticResult](request, "result")
      decision <- _enum_c(S.Decision.values, value.decision)
      boundaries <- value.boundaries.foldLeft(Consequence.success(Vector.empty[S.BoundaryJudgment])) { (prior, boundary) =>
        for {
          accumulated <- prior
          disposition <- _enum_c(SplitPhasePartitionEnumeration.EdgeDisposition.values, boundary.disposition)
        } yield accumulated :+ S.BoundaryJudgment(P.WorkItemIdentity(boundary.afterItem.value), disposition, boundary.rationale)
      }
    } yield S.Judgment(decision, value.rationale, value.estimates.map(e =>
      S.NovelEstimate(P.WorkItemIdentity(e.identity.value), e.minimumMinutes, e.maximumMinutes,
        e.assumptions, e.noveltyBasis)), boundaries, value.evidence.map(e => S.EvidenceReference(e.identity, e.revision)))
  }

  private def _scope_c(request: Request): Consequence[Value] = {
    import SplitPhaseScopeSemantic as S
    import SplitPhaseExplicitProposalPrecheck as P
    for {
      value <- NativeWorkflowOperationInput.valueC[V.SplitPhaseScopeSemanticResult](request, "result")
      decision <- _enum_c(S.Decision.values, value.decision)
    } yield S.Judgment(decision, value.rationale, value.scopes.map(scope =>
      S.Scope(SplitPhaseExplicitBoundaryValidation.HandoffIdentity(scope.handoff.value),
        scope.producingItems.toVector.map(i => P.WorkItemIdentity(i.value)),
        scope.receivingItems.toVector.map(i => P.WorkItemIdentity(i.value)), scope.rationale)),
      value.evidence.toVector.map(e => SplitPhaseExplicitPartitionSemantic.EvidenceReference(e.identity, e.revision)))
  }

  private def _reasoning_c(request: Request): Consequence[Value] = {
    import SplitPhaseExplicitReasoningSemantic as S
    import SplitPhaseExplicitProposalPrecheck as P
    for {
      value <- NativeWorkflowOperationInput.valueC[V.SplitPhaseReasoningSemanticResult](request, "result")
      decision <- _enum_c(S.Decision.values, value.decision)
      assignments <- value.assignments.foldLeft(Consequence.success(Vector.empty[S.Assignment])) { (prior, item) =>
        for {
          accumulated <- prior
          classification <- _enum_c(S.Classification.values, item.classification)
        } yield accumulated :+ S.Assignment(P.WorkItemIdentity(item.identity.value), classification, item.rationale)
      }
    } yield S.Judgment(decision, value.rationale, assignments,
      value.evidence.map(e => SplitPhaseExplicitPartitionSemantic.EvidenceReference(e.identity, e.revision)))
  }

  private def _human_c(request: Request): Consequence[Value] =
    NativeWorkflowOperationInput.valueC[V.SplitPhaseHumanDirectionAnswer](request, "answer").flatMap { value =>
      import SplitPhaseHumanDirectionAnswerContract.Answer
      value.choice.value match {
        case "ProvideResolution" => value.resolution.map(reference => Consequence.success[Value](
          Answer.ProvideResolution(SplitPhaseExplicitPartitionSemantic.ContextReference(reference.identity, reference.revision))))
          .getOrElse(_invalid("Human ProvideResolution requires its resolution reference"))
        case "Defer" => Consequence.success(Answer.Defer)
        case "Cancel" => Consequence.success(Answer.Cancel)
        case _ => _invalid("Human answer is not a declared choice")
      }
    }

  private def _invalid[A](message: String): Consequence[A] = Consequence.stateConflict(message)
}
