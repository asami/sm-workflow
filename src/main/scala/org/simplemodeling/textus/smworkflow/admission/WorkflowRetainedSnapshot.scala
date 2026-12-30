package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import scala.util.Try
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.processexecution.{ProcessExecutionStream, StoredProcessExecutionId}
import org.goldenport.cncf.resource.ResourceReference
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}
import RepositorySyncNativeProgressStore as N

/** Selected immutable native snapshot material, never a second archive.
  * Reference expansion happens inside the owning runtime before unchanged
  * target codecs/admission. It neither authenticates Human consent nor changes
  * any historical target, accepted result, uncertainty or execution counter.
  * @since   Nov.  8, 2026
  *  version Nov. 21, 2026
  * @version Dec. 30, 2026
  */
private[smworkflow] object WorkflowRetainedSnapshot {
  val schema = "sm-workflow.retained-snapshot-reference.v1"
  val resourcePrefix = "sm-workflow-snapshot:"
  val readOperation = "readWorkflowRetainedSnapshot"
  final case class Reference(schemaVersion: String, componentInstance: String, owner: String,
    workflowRevision: String, sessionId: String, identity: String, revision: String,
    instanceRevision: String, materialKind: String, representation: String)
  private final case class CaptureRange(selection: WorkflowValidationOutput.Selector, stream: ProcessExecutionStream,
    offset: Long, length: Int)
  private val _bounded_owners = Set("GoalTaskWorkflow", "DelegateTaskWorkflow", "StandaloneFixWorkflow")
  private val _repository_materials = Set("native-payload", "purpose-progress", "purpose-repair-progress")
  given Encoder[Reference] = deriveEncoder
  given Decoder[Reference] = deriveDecoder
  private def exact(s: String): Boolean = s != null && s.nonEmpty && s.trim == s && !s.exists(_.isControl)
  def valid(r: Reference): Boolean = r != null && r.schemaVersion == schema &&
    Set("RepositorySyncWorkflow", "GoalPhaseWorkflow", "GoalTaskWorkflow", "DelegateTaskWorkflow", "StandaloneFixWorkflow", "SplitPhaseWorkflow")(r.owner) &&
    Vector(r.componentInstance, r.workflowRevision, r.sessionId, r.identity, r.revision).forall(exact) &&
    r.instanceRevision != null && r.instanceRevision.matches("[1-9][0-9]*") && Try(r.instanceRevision.toLong).isSuccess &&
    Set("native-payload", "purpose-progress", "purpose-repair-progress", "bounded-state", "bounded-local-closure-state", "goal-validation",
      "goal-local-completion", "goal-repository-completion", "split-selected-preview", "split-selected-apply",
      DelegateTaskDeliveryProjection.materialKind)(r.materialKind) &&
    Set("json", "serialized-json")(r.representation)
  def resource(r: Reference): String = resourcePrefix + Base64.getUrlEncoder.withoutPadding.encodeToString(r.asJson.noSpaces.getBytes(UTF_8))
  def publicReference(r: Reference): V.WorkflowRetainedSnapshotReference =
    V.WorkflowRetainedSnapshotReference(r.schemaVersion, r.componentInstance, r.owner, r.workflowRevision,
      r.sessionId, r.identity, r.revision, r.instanceRevision, r.materialKind, r.representation,
      WorkflowRetainedWork.serviceName + "." + readOperation, resource(r))
  def decodeResourceC(text: String): Consequence[Reference] = for {
    raw <- Option(text).filter(_.startsWith(resourcePrefix)).flatMap(value =>
      Try(new String(Base64.getUrlDecoder.decode(value.stripPrefix(resourcePrefix)), UTF_8)).toOption)
      .map(Consequence.success).getOrElse(invalid("invalid resource"))
    reference <- io.circe.parser.parse(raw).left.map(_.message).flatMap(_.as[Reference].left.map(_.message))
      .fold(invalid, Consequence.success)
    _ <- if (valid(reference) && resource(reference) == text) Consequence.unit else invalid("noncanonical resource")
  } yield reference
  def fromPublicC(value: V.WorkflowRetainedSnapshotReference): Consequence[Reference] =
    if (value == null) invalid("reference is absent") else for {
      reference <- decodeResourceC(value.resource)
      _ <- if (publicReference(reference) == value) Consequence.unit else invalid("reference fields differ")
    } yield reference
  def reference(store: N.Store, stage: N.Stage, key: String, kind: String,
    representation: String = "serialized-json"): Reference = {
    val selected = store.scoped("").reference(key)
    Reference(schema, store.core.component.get.core.instanceId.canonicalKey, "RepositorySyncWorkflow",
      stage.record.definition.workflowRevision.value, store.identity, selected.identity, selected.revision,
      stage.record.revision.value.toString, kind, representation)
  }

  private[admission] def withRepositoryValidation(store: N.Store, stage: N.Stage,
    result: V.RepositorySyncAdvanceResult): V.RepositorySyncAdvanceResult =
    _repository_validation_kind(stage.payload)
      .fold(result)(k => _with_repository_reference(stage.record, stage.record.history.last, k, store.core, result))

  private def _repository_validation_kind(payload: N.Payload): Option[String] =
    if (payload.validation.exists(s => s.receipts.nonEmpty || s.groups.nonEmpty)) Some("native-payload")
    else Option.when(payload.purposes.exists(s =>
      s.receipts.nonEmpty || s.ordinaryGroups.nonEmpty || s.batchAdmission.exists(_.receipt.nonEmpty)))("purpose-progress")

  /** Resolve the admitted validation from the saved convergence's own active hop.
    * Commit, push and convergence receipts inherit validation without owning it.
    */
  private[admission] def withConvergedRepositoryValidationC(store: N.Store, completed: N.Stage,
    result: V.RepositorySyncAdvanceResult): Consequence[V.RepositorySyncAdvanceResult] = {
    val stages = _repository_validation_kind(completed.payload) match {
      case Some("native-payload") => Set("sync.IntegrationValidated", "sync.MergeValidated", "sync.MergeAdmitted")
      case Some("purpose-progress") => Set("sync.PurposeChecked")
      case _ => Set.empty[String]
    }
    val prefix = "native-repository:" + store.identity + ":"
    store.phaseHistory(completed.record).reverseIterator.find(_.currentProgression.exists(p => stages(p.value))) match {
      case None => Consequence.success(result)
      case Some(entry) => for {
        source <- store.scoped("").loadC(entry.causation.value.stripPrefix(prefix))
        expected <- RepositorySyncPurposeContentContinuation.prefixC(completed.record, entry.revision.value.toString)
        out <- source match {
          case Some(stage) if stage.record == expected && stage.payload.before == completed.payload.before &&
              stage.payload.mergeHead == completed.payload.mergeHead &&
              stage.payload.validation == completed.payload.validation &&
              stage.payload.purposes == completed.payload.purposes =>
            Consequence.success(withRepositoryValidation(store, stage, result))
          case _ => invalid("saved convergence crosses its admitted validation")
        }
      } yield out
    }
  }

  private[admission] def withIssuedRepositoryValidation(current: InstanceRecord,
    review: RepositorySyncNativeMergeReview.Request, core: ActionCall.Core,
    result: V.RepositorySyncAdvanceResult): V.RepositorySyncAdvanceResult = {
    val saved = Option.when(review.instanceIdentity == current.identity.value &&
      (review.validationProof.nonEmpty || review.checks.nonEmpty))(
      current.history.find(_.revision.value.toString == review.validatedRevision)).flatten
    saved.fold(result) { entry =>
      val kind = if (entry.currentProgression.exists(_.value.startsWith("sync.Purpose"))) "purpose-progress" else "native-payload"
      _with_repository_reference(current, entry, kind, core, result)
    }
  }

  private def _with_repository_reference(record: InstanceRecord,
    entry: org.goldenport.cncf.workflow.WorkflowInstancePersistence.HistoryEntry, kind: String,
    core: ActionCall.Core, result: V.RepositorySyncAdvanceResult): V.RepositorySyncAdvanceResult = {
    val id = record.identity.value
    val prefix = "native-repository:" + id + ":"
    val cause = entry.causation.value
    if (!cause.startsWith(prefix) || result.retainedMaterials.exists(_.fieldName == "validation")) result
    else {
      val selected = publicReference(Reference(schema, core.component.get.core.instanceId.canonicalKey,
        "RepositorySyncWorkflow", record.definition.workflowRevision.value, id,
        id + ":native-" + cause.stripPrefix(prefix), "1", entry.revision.value.toString, kind, "json"))
      result.copy(retainedMaterials = result.retainedMaterials :+ V.WorkflowRetainedFieldReference("validation", selected))
    }
  }

  private[admission] def withGoalValidation(saved: GoalPhaseNativeValidation.Saved, core: ActionCall.Core,
    result: V.GoalPhaseAdvanceResult): V.GoalPhaseAdvanceResult = {
    val record = saved.record
    val cause = record.causation.value
    val prefix = "ordered-validation:"
    val key = Option.when(cause.startsWith(prefix))(cause.stripPrefix(prefix)).orElse {
      import GoalPhaseNativeValidation.*
      if (cause.startsWith(fixCheckResumeCause)) Some(fixCheckResumeKey)
      else if (cause.startsWith(resumeCause)) Some(resumeKey)
      else if (cause.startsWith(admissionReassessmentCause) || cause.startsWith(admissionRerunCause))
        Some(admissionReassessmentKey)
      else None
    }
    key.filter(_ => saved.payload.receipts.nonEmpty || saved.payload.stopped.nonEmpty).fold(result) { selected =>
      val id = record.identity.value
      val source = saved.payload.sourceRevision
      val reference = publicReference(Reference(schema, core.component.get.core.instanceId.canonicalKey,
        "GoalPhaseWorkflow", record.definition.workflowRevision.value, id, s"$id:ordered-validation:$source:$selected",
        "1", record.revision.value.toString, "goal-validation", "json"))
      result.copy(retainedMaterials = result.retainedMaterials :+ V.WorkflowRetainedFieldReference("validation", reference))
    }
  }

  def readC(r: Reference, call: ActionCall.Core): Consequence[Json] = _read_c(r, call, None)

  /** S04 accepts only an exact GoalPhase validation receipt; no latest-state substitution. */
  final case class AssessmentValidationBinding(reference: Reference, candidateHead: String, candidateTree: String,
    step: String, sourceRevision: String, check: String)
  private[admission] def readAssessmentValidationC(resourceText: String, expected: AssessmentValidationBinding,
    call: ActionCall.Core): Consequence[Json] = for {
    reference <- decodeResourceC(resourceText)
    _ <- if (expected != null && reference == expected.reference && reference.owner == "GoalPhaseWorkflow" &&
      reference.materialKind == "goal-validation" && Vector(expected.candidateHead, expected.candidateTree,
        expected.step, expected.sourceRevision, expected.check).forall(exact)) Consequence.unit
      else invalid("assessment validation reference or binding differs")
    result <- readOtherC(reference, call, None, Some(expected))
  } yield result

  /** Bounded range from the same immutable validation and selected receipt. */
  private[admission] def readAssessmentRangeC(resourceText: String, expected: AssessmentValidationBinding,
    range: V.WorkflowRetainedCaptureRange, maximumBytes: Int, call: ActionCall.Core): Consequence[Json] = for {
    reference <- decodeResourceC(resourceText)
    _ <- if (expected != null && reference == expected.reference && reference.owner == "GoalPhaseWorkflow" &&
      reference.materialKind == "goal-validation" && Vector(expected.candidateHead, expected.candidateTree,
        expected.step, expected.sourceRevision, expected.check).forall(exact)) Consequence.unit
      else invalid("assessment range reference or binding differs")
    _ <- if (range != null && range.check == expected.check && maximumBytes > 0 && range.offset >= 0 &&
      range.length > 0 && range.length <= maximumBytes && range.offset <= Long.MaxValue - range.length)
      Consequence.unit else invalid("assessment range exceeds its bound or selected check")
    selected <- _capture_range_c(range)
    result <- readOtherC(reference, call, Some(selected), Some(expected))
  } yield result

  private def _read_c(r: Reference, call: ActionCall.Core, capture: Option[CaptureRange]): Consequence[Json] =
    if (r != null && r.owner != "RepositorySyncWorkflow") readOtherC(r, call, capture)
    else readRepositoryC(r, call, capture)

  private def readRepositoryC(r: Reference, call: ActionCall.Core, capture: Option[CaptureRange]): Consequence[Json] = for {
    _ <- if (valid(r) && call.component.exists(_.core.instanceId.canonicalKey == r.componentInstance))
      Consequence.unit else invalid("foreign Component or malformed reference")
    context <- NativeWorkflowSessionInput.contextC(call.executionContext, Some(r.sessionId))
    core = call.copy(executionContext = context)
    component = core.component.get
    p <- GoalPhaseRuntimeParameters.decodeC(component.initializationParameters)
    definition <- RepositorySyncDefinitionBinding.bindC
    _ <- if (definition.workflowRevision.value == r.workflowRevision) Consequence.unit
      else invalid("historical Workflow revision is unsupported; no latest revision was substituted")
    storage <- WorkflowComponentStorage.bindC(ComponentCreate(component.subsystem.get, ComponentOrigin.Builtin),
      SmWorkflowComponent.componentId, p.configuration, Vector(definition), p.instances, p.continuations)
    starts <- storage.bindMechanicalC(RepositorySyncManagedFetch.startOperation, RepositorySyncManagedFetch.codec(true))
    start <- starts.loadRetainedC(RepositorySyncManagedFetch.reference(r.sessionId, "start"))(using context)
      .flatMap(_.map(Consequence.success).getOrElse(invalid("owning Start is unavailable")))
    participant <- start.receipt.payload.value.context.map(_.participantIdentity).map(Consequence.success)
      .getOrElse(invalid("owning participant is unavailable"))
    _ <- GoalPhaseParticipantAdmission.admitC(participant, context)
    instances <- storage.bindInstancesC()(using context)
    current <- instances.loadC(InstanceIdentity(r.sessionId))(using context).flatMap(_.map(Consequence.success)
      .getOrElse(invalid("owning Session is unavailable")))
    owner <- storage.bindMechanicalC(RepositorySyncManagedFetch.advanceOperation, N.codec)
    saved <- owner.loadRetainedC(WorkflowMechanicalTransition.Reference(r.identity, r.revision))(using context)
      .flatMap(_.map(Consequence.success).getOrElse(invalid("selected native revision is unavailable")))
    actual = saved.receipt.next
    prefix <- RepositorySyncPurposeContentContinuation.prefixC(current, r.instanceRevision)
    _ <- if (actual.identity.value == r.sessionId && actual == prefix && actual.definition == definition &&
        r.identity.startsWith(r.sessionId + ":native-") &&
        actual.causation.value == "native-repository:" + r.sessionId + ":" + r.identity.stripPrefix(r.sessionId + ":native-"))
      Consequence.unit else invalid("native receipt crosses its Session, exact revision or immutable history")
    material <- capture match {
      case Some(range) => _read_repository_capture_c(r, saved.receipt.payload.value, range, core)
      case None => r.materialKind match {
      case "native-payload" => Consequence.success(N.codec.encode(saved.receipt.payload.value))
      case kind => saved.receipt.payload.value.purposes.map(value => Consequence.success(
        if (kind == "purpose-repair-progress") RepositorySyncPurpose.repairProgressJson(value)
        else { import RepositorySyncPurpose.given; value.asJson }))
        .getOrElse(invalid("selected receipt has no Purpose progress"))
      }
    }
  } yield material

  private def readOtherC(r: Reference, call: ActionCall.Core, capture: Option[CaptureRange] = None,
    assessment: Option[AssessmentValidationBinding] = None): Consequence[Json] = for {
    _ <- if (valid(r) && call.component.exists(_.core.instanceId.canonicalKey == r.componentInstance))
      Consequence.unit else invalid("foreign Component or malformed reference")
    selected <- sessionC(r.owner, r.sessionId, call)
    (storage, current, core) = selected
    _ <- if (current.definition.workflowRevision.value == r.workflowRevision) Consequence.unit
      else invalid("historical Workflow revision is unsupported; no latest revision was substituted")
    result <- {
      def load[A](operation: StateMachineOperationIdentity, codec: WorkflowResultJsonV1.PayloadCodec[A])(
        project: A => Consequence[Json]): Consequence[Json] = for {
        owner <- storage.bindMechanicalC(operation, codec)
        saved <- owner.loadRetainedC(WorkflowMechanicalTransition.Reference(r.identity, r.revision))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(invalid("selected native material is unavailable")))
        prefix <- RepositorySyncPurposeContentContinuation.prefixC(current, r.instanceRevision)
        _ <- if (saved.receipt.next == prefix && saved.receipt.next.identity.value == r.sessionId &&
            saved.receipt.next.definition == current.definition) Consequence.unit
          else invalid("selected native material crosses its exact immutable history")
        result <- project(saved.receipt.payload.value)
      } yield result
      r.materialKind match {
        case DelegateTaskDeliveryProjection.materialKind if r.owner == "DelegateTaskWorkflow" =>
          val engine = DelegateTaskNativeRun
          for {
            owner <- storage.bindMechanicalC(engine.advanceOperation, engine.stateCodec)
            saved <- owner.loadRetainedC(WorkflowMechanicalTransition.Reference(r.identity, r.revision))(using core.executionContext)
              .flatMap(_.map(Consequence.success).getOrElse(invalid("selected delivery source is unavailable")))
            prefix <- RepositorySyncPurposeContentContinuation.prefixC(current, r.instanceRevision)
            _ <- if (saved.receipt.next == prefix && prefix.identity.value == r.sessionId &&
              prefix.definition == current.definition) Consequence.unit
              else invalid("derived delivery source crosses its exact immutable native history")
            state <- DelegateTaskDeliveryProjection.stateC(storage, current, prefix, saved.receipt.payload.value, core)
            publicState <- { import StandaloneFixExecution.given; engine.recordC(state.asJson) }
          } yield DevelopmentOperationalView.json(publicState)
        case "bounded-local-closure-state" if Set("GoalTaskWorkflow", "DelegateTaskWorkflow")(r.owner) =>
          load(CompletionRecordContinuation.operation, CompletionRecordContinuation.codec) { payload => for {
            _ <- if (payload.source.family == (if (r.owner == "GoalTaskWorkflow") "goal-task" else "delegate-task"))
              Consequence.unit else invalid("bounded closure state crosses its owning family")
            _ <- GoalPhaseParticipantAdmission.admitC(payload.source.participant, core.executionContext)
            publicState <- CompletionRecordContinuation.boundedStateC(CompletionRecordContinuation.codec.encode(payload))
          } yield DevelopmentOperationalView.json(publicState) }
        case "bounded-state" if _bounded_owners(r.owner) =>
          val engine = if (r.owner == "GoalTaskWorkflow") GoalTaskNativeRun else if (r.owner == "DelegateTaskWorkflow") DelegateTaskNativeRun else StandaloneFixNativeRun
          load(engine.advanceOperation, engine.stateCodec) { payload =>
            import StandaloneFixExecution.given
            for {
              _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, core.executionContext)
              material <- capture match {
                case Some(range) => _read_bounded_capture_c(r, engine, payload, range, core)
                // Keep the bounded owner's canonical public Record projection.
                case None => engine.recordC(payload.state.asJson).map(DevelopmentOperationalView.json)
              }
            } yield material
          }
        case "goal-validation" if r.owner == "GoalPhaseWorkflow" =>
          load(GoalPhaseNativeRun.advanceOperation, GoalPhaseNativeValidation.codec) { payload =>
            val matches = assessment.forall(a => payload.candidate.head == a.candidateHead &&
              payload.candidate.tree == a.candidateTree && payload.step == a.step &&
              payload.sourceRevision == a.sourceRevision && payload.selected.exists(c => c.identity == a.check && c.dependency.isEmpty) &&
              (payload.receipts ++ payload.stopped).exists(_.identity == a.check))
            if (!matches) invalid("assessment validation crosses its candidate, step, revision or receipt")
            else capture match {
              case Some(range) => _read_goal_capture_c(r, current, payload, range, core)
              case None => Consequence.success(DevelopmentOperationalView.json(NativeWorkflowOperationOutput.goalValidation(payload).toRecord()))
            }
          }
        case "goal-local-completion" if r.owner == "GoalPhaseWorkflow" =>
          load(GoalPhaseNativeRun.advanceOperation, GoalPhasePostCompletionSync.codec) { payload =>
            val input = payload.input
            val result = GoalPhasePhaseMetrics.withMetrics(NativeWorkflowOperationOutput.goalLocallyComplete(r.sessionId,
              input.plan, input.base, input.completed, input.reviewedCandidate.getOrElse(input.candidate),
              payload.synchronization, None), payload.metrics)
            Consequence.success(DevelopmentOperationalView.json(result.completion.get.toRecord()))
          }
        case "goal-repository-completion" if r.owner == "GoalPhaseWorkflow" =>
          load(GoalPhaseNativeRun.advanceOperation, GoalPhaseNativeRepositoryClosure.codec) { payload =>
            payload.result.map { convergence =>
              val input = payload.input
              val result = GoalPhasePhaseMetrics.withMetrics(NativeWorkflowOperationOutput.goalComplete(r.sessionId,
                input.plan, input.base, input.completed, input.reviewedCandidate.getOrElse(input.candidate), convergence), payload.metrics)
              Consequence.success(DevelopmentOperationalView.json(result.completion.get.toRecord()))
            }.getOrElse(invalid("selected repository closure has no actual convergence result"))
          }
        case "split-selected-preview" | "split-selected-apply" if r.owner == "SplitPhaseWorkflow" =>
          load(SplitPhasePlanningCheckpointPreparation.advanceOperation, SplitPhasePlanningSnapshotJsonV1.payloadCodec) { snapshot => for {
            documents <- SplitPhaseSelectedDocuments.projectC(snapshot)
            result <- NativeWorkflowOperationOutput.splitSelectedC(snapshot, documents,
              if (r.materialKind == "split-selected-preview") "PREVIEW" else "APPLY", None)
          } yield DevelopmentOperationalView.json(result.toRecord()) }
        case _ => invalid("material kind is unsupported by its selected native owner")
      }
    }
  } yield result

  private def _capture_range_c(value: V.WorkflowRetainedCaptureRange): Consequence[CaptureRange] = for {
    _ <- if (exact(value.check)) Consequence.unit
      else Consequence.argumentFormatError("outputRange.check", "exact retained check identity", "invalid")
    stream <- WorkflowProcessOutput.streamC(value.stream)
    execution <- value.executionId.fold(Consequence.success(Option.empty[StoredProcessExecutionId]))(
      id => StoredProcessExecutionId.parseC(id).map(Some(_)))
  } yield CaptureRange(WorkflowValidationOutput.Selector(value.check, execution), stream, value.offset, value.length)

  private def _read_bounded_capture_c(r: Reference, engine: BoundedWorkNativeRun,
    payload: StandaloneFixNativeRun.Payload, range: CaptureRange, core: ActionCall.Core): Consequence[Json] = for {
    candidate <- payload.state.candidate.map(Consequence.success).getOrElse(invalid("snapshot has no validation candidate"))
    subject = _subject(r, candidate.head, candidate.tree, None)
    selected <- WorkflowValidationOutput.selectC(subject, payload.state.receipts, range.selection)
    _ <- selected match {
      case WorkflowValidationOutput.Selected.External(reference, _) =>
        engine.admitCaptureC(payload.state, r.sessionId, core, Some(payload), range.selection.check, reference)
      case _ => Consequence.unit
    }
    material <- _project_capture_c(selected, range, core, externalAdmitted = true)
  } yield material

  private def _read_goal_capture_c(r: Reference, current: InstanceRecord, payload: GoalPhaseNativeValidation.Payload,
    range: CaptureRange, core: ActionCall.Core): Consequence[Json] = for {
    source <- current.history.find(_.revision.value.toString == payload.sourceRevision).map(Consequence.success)
      .getOrElse(invalid("GoalPhase validation has no original scope revision"))
    step <- source.currentProgression.map(_.value) match {
      case Some("phase.PhaseValidation") => Consequence.success(None)
      case Some("phase.Validation") => Consequence.success(Some(payload.step))
      case _ => invalid("GoalPhase validation crosses its original Step or Phase")
    }
    check <- payload.selected.find(_.identity == range.selection.check).map(Consequence.success)
      .getOrElse(invalid("GoalPhase validation has no selected check"))
    candidate <- check.dependency match {
      case None => Consequence.success(payload.candidate)
      case Some(identity) =>
        val staged = payload.dependency.filter(_.admission.binding.identity == identity).map(_.candidate)
        val source = payload.dependencySource.filter(_.direction.target.binding.identity == identity)
          .map(_.postStageGuard).map(guard => GoalPhaseOrderedProgression.Snapshot(guard.head, guard.indexTree))
        staged.orElse(source).map(Consequence.success).getOrElse(invalid("GoalPhase validation has no selected dependency candidate"))
    }
    selected <- WorkflowValidationOutput.selectC(_subject(r, candidate.head, candidate.tree, step),
      payload.receipts ++ payload.stopped, range.selection)
    material <- _project_capture_c(selected, range, core)
  } yield material

  private def _read_repository_capture_c(r: Reference, payload: N.Payload,
    range: CaptureRange, core: ActionCall.Core): Consequence[Json] = {
    val subject = if (r.materialKind == "native-payload" && payload.validation.nonEmpty) for {
      validation <- payload.validation
      tree <- payload.indexTree
      candidate <- payload.after
    } yield (candidate.head, tree, _with_groups(validation.receipts, validation.groups))
    else payload.purposes.flatMap { progress =>
      if (payload.stage == "PurposeAdmissionChecked")
        progress.batchAdmission.flatMap(_.receipt).map(receipt => (payload.before.head, payload.before.tree, Vector(receipt)))
      else progress.candidate.map(candidate =>
        (candidate.commit, candidate.tree, _with_groups(progress.receipts, progress.ordinaryGroups)))
    }
    for {
      binding <- subject.map(Consequence.success).getOrElse(invalid("RepositorySync snapshot has no validation candidate"))
      (head, tree, checks) = binding
      selected <- WorkflowValidationOutput.selectC(_subject(r, head, tree, None), checks, range.selection)
      material <- _project_capture_c(selected, range, core)
    } yield material
  }

  private def _with_groups(receipts: Vector[RepositorySyncNativeMergeValidation.Receipt],
    groups: Map[String, RepositorySyncProgramImpact.Group]): Vector[RepositorySyncNativeMergeValidation.Receipt] =
    receipts ++ groups.toVector.collect {
      case (check, group) if !receipts.exists(receipt => receipt.identity == check && receipt.group.contains(group)) =>
        RepositorySyncProgramImpact.groupReceipt(check, group)
    }

  private def _subject(r: Reference, head: String, tree: String, step: Option[String]): WorkflowValidationOutput.Subject =
    WorkflowValidationOutput.Subject(r.sessionId, tree, Some(head),
      WorkflowValidationOutput.Scope.Snapshot(step, r.instanceRevision.toLong))

  private def _project_capture_c(selected: WorkflowValidationOutput.Selected, range: CaptureRange,
    core: ActionCall.Core, externalAdmitted: Boolean = false): Consequence[Json] = {
    val allowed = selected match {
      case WorkflowValidationOutput.Selected.External(_, _) => externalAdmitted
      case _ => true
    }
    if (!allowed) invalid("external capture has no binding in the selected validation owner")
    else WorkflowValidationOutput.rangeC(core, selected, range.stream, range.offset, range.length).map { result =>
      val fields = Json.obj("check" -> range.selection.check.asJson,
        "stream" -> WorkflowProcessOutput.streamName(range.stream).asJson, "offset" -> range.offset.asJson,
        "returnedBytes" -> result.bytes.size.asJson, "retainedBytes" -> result.retainedBytes.asJson,
        "contentBase64" -> Base64.getEncoder.encodeToString(result.bytes.toArray).asJson)
      // Old calls without the new selector retain their original response shape.
      range.selection.executionId.fold(fields)(id => fields.mapObject(_.add("executionId", id.value.asJson)))
    }
  }

  private def _supports_capture(r: Reference): Boolean = r.owner match {
    case "RepositorySyncWorkflow" => _repository_materials(r.materialKind)
    case "GoalPhaseWorkflow" => r.materialKind == "goal-validation"
    case owner => _bounded_owners(owner) && r.materialKind == "bounded-state"
  }

  private[admission] def sessionC(owner: String, identity: String, call: ActionCall.Core):
      Consequence[(WorkflowComponentStorage, InstanceRecord, ActionCall.Core)] = for {
    context <- NativeWorkflowSessionInput.contextC(call.executionContext, Some(identity))
    core = call.copy(executionContext = context)
    component <- core.component.map(Consequence.success).getOrElse(invalid("Component is unavailable"))
    p <- GoalPhaseRuntimeParameters.decodeC(component.initializationParameters)
    definition <- WorkflowRetainedWork.definitionC(owner)
    storage <- WorkflowComponentStorage.bindC(ComponentCreate(component.subsystem.get, ComponentOrigin.Builtin),
      SmWorkflowComponent.componentId, p.configuration, Vector(definition), p.instances, p.continuations)
    instances <- storage.bindInstancesC()(using context)
    current <- instances.loadC(InstanceIdentity(identity))(using context).flatMap(_.map(Consequence.success)
      .getOrElse(invalid("owning Session is unavailable")))
    _ <- if (current.definition == definition) Consequence.unit else invalid("Session crosses its selected Workflow definition")
    _ <- WorkflowRetainedWork.participantC(owner, identity, storage, core)
  } yield (storage, current, core)
  def readResourceC(value: String, core: ActionCall.Core): Consequence[String] =
    decodeResourceC(value).flatMap(readC(_, core)).map(_.noSpaces)

  /** Confirm that the selected source is already retained and is exactly the
    * field being replaced. Observations not owned by that source stay inline.
    */
  def compactC(target: Record, fields: Vector[(String, Reference)], core: ActionCall.Core): Consequence[Record] = for {
    raw <- target.toJsonStringC.flatMap(text => io.circe.parser.parse(text).fold(e => invalid(e.message), Consequence.success))
    result <- fields.foldLeft(Consequence.success(raw)) { case (prior, (name, reference)) => for {
      json <- prior
      material <- readC(reference, core)
      expected = if (reference.representation == "serialized-json") Json.fromString(material.noSpaces) else material
      _ <- if (json.hcursor.downField(name).focus.contains(expected)) Consequence.unit
        else invalid("selected retained material differs from described field " + name)
    } yield json.mapObject(_.add(name, Json.obj("retainedSnapshot" ->
      DevelopmentOperationalView.json(publicReference(reference).toRecord())))) }
  } yield GoalPhaseNativeMetadata.record(result)

  def expandTextC(text: String, read: ResourceReference => Consequence[String]): Consequence[String] =
    if (text == null || !(text.contains("retainedSnapshot") || text.contains("retained_snapshot"))) Consequence.success(text)
    else io.circe.parser.parse(text).fold(_ => Consequence.success(text), json => expandC(json, read).map(_.noSpaces))
  private def expandC(json: Json, read: ResourceReference => Consequence[String]): Consequence[Json] = json.asObject match {
    case Some(fields) if fields.size == 1 && (fields.contains("retainedSnapshot") || fields.contains("retained_snapshot")) => for {
      public <- NativeWorkflowOperationInput.decodeValueC[V.WorkflowRetainedSnapshotReference](fields.toVector.head._2, "retainedSnapshot")
      reference <- fromPublicC(public)
      uri <- ResourceReference.parseC(public.resource)
      material <- read(uri)
      parsed <- io.circe.parser.parse(material).fold(e => invalid(e.message), Consequence.success)
    } yield if (reference.representation == "serialized-json") Json.fromString(parsed.noSpaces) else parsed
    case Some(fields) => fields.toVector.foldLeft(Consequence.success(Vector.empty[(String, Json)])) { case (prior, (name, nested)) => for {
      result <- prior
      expanded <- expandC(nested, read)
    } yield result :+ (name -> expanded) }.map(Json.fromFields)
    case None => json.asArray match {
      case Some(values) => values.foldLeft(Consequence.success(Vector.empty[Json])) { (prior, nested) => for {
        result <- prior; expanded <- expandC(nested, read)
      } yield result :+ expanded }.map(Json.fromValues)
      case None => Consequence.success(json)
    }
  }

  def operation: spec.OperationDefinition = new spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      SmWorkflowComponent.WorkflowRetainedWorkServiceService.ReadWorkflowRetainedSnapshotOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = for {
      _ <- if (incoming != null && incoming.service.contains(WorkflowRetainedWork.serviceName) && incoming.operation == readOperation)
        Consequence.unit else invalid("read differs from its owning public operation")
      input <- NativeWorkflowOperationInput.valueC[V.WorkflowRetainedSnapshotReference](incoming, "input")
      reference <- fromPublicC(input)
      selected <- NativeWorkflowOperationInput.optionalValueC[V.WorkflowRetainedCaptureRange](incoming, "outputRange")
      range <- selected.fold(Consequence.success(Option.empty[CaptureRange]))(_capture_range_c(_).map(Some(_)))
      _ <- if (range.isEmpty || _supports_capture(reference)) Consequence.unit
        else invalid("output range requires a native validation snapshot")
    } yield new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = _read_c(reference, core, range).map(value => NativeWorkflowOperationOutput.response(
            V.WorkflowRetainedSnapshotReadResult("available", input, GoalPhaseNativeMetadata.record(value))))
      }
    }
  }
  private def invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("Retained Workflow snapshot " + reason)
}
