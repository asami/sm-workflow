package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as _, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}
import BoundedWorkRuntime.*
import BoundedWorkRuntime.given
import DelegateTaskNativeRun as N
import StandaloneFixExecution as S
import StandaloneFixExecution.given

/** Read the original semantic stop from native issued and completion records.
  * The description and admission operations must never infer it from a summary.
  * @since   Nov. 12, 2026
  *  version Nov. 20, 2026
  * @version Dec. 15, 2026
  */
private[smworkflow] object DelegateTaskSemanticContinuation {
  final case class Original(continuationId: String, sourceRevision: Long,
    work: S.Work, result: S.Result, resultReference: ContextReference)
  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder
  given Encoder[Original] = deriveEncoder
  given Decoder[Original] = deriveDecoder

  final case class Target(componentInstance: String, sessionId: String, participant: String,
    frontierRevision: Long, frontier: Json, business: Payload, original: Original)
  given Encoder[Target] = deriveEncoder
  given Decoder[Target] = deriveDecoder

  final case class Direction(target: Json, choice: String, rationale: String,
    participant: String, reference: ContextReference, upstream: Vector[ContextReference],
    revisedConditions: Option[Vector[String]] = None)
  given Encoder[Direction] = deriveEncoder[Direction].mapJson(_.mapObject(_.filter {
    case ("revisedConditions", value) => !value.isNull
    case _ => true
  }))
  given Decoder[Direction] = deriveDecoder

  private val _prefix = "standalone-completed:"
  val purpose = "delegate-task-semantic-continuation"
  val resumeOperation = "resumeDelegateTaskSemanticContinuation"
  val choices = Vector("ContinueAfterDependencyResolution", "Defer")
  private[smworkflow] def choicesFor(target: Target): Vector[String] =
    if (target.original.work.kind == "Repair" && target.business.state.priorReview.nonEmpty &&
        target.business.state.candidate.nonEmpty) choices :+ DelegateTaskAcceptanceRevision.choice
    else choices

  private[smworkflow] def directionFor(target: Target, answer: V.DelegateTaskSemanticContinuationInput): Direction =
    Direction(target.asJson, answer.choice, answer.rationale, answer.participant,
      ContextReference(answer.reference.identity, answer.reference.revision),
      answer.upstream.map(r => ContextReference(r.identity, r.revision)),
      Option.when(answer.revisedConditions.nonEmpty)(answer.revisedConditions))

  private def _successor_c(before: Payload, target: Target, direction: Direction): Consequence[Payload] =
    direction.revisedConditions.fold(Consequence.success(before.state))(revised =>
      DelegateTaskAcceptanceRevision.stateC(before.state, target.sessionId, target.frontierRevision, direction.reference, revised))
      .map(state => before.copy(state = state.copy(stage = target.original.work.kind),
        delegateSemanticContinuation = Some(direction)))
  trait EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: Json): Consequence[Unit]
  }
  private def _exact(s: String) = s != null && s.nonEmpty && s.trim == s
  private def _valid_reference(r: ContextReference) = r != null && _exact(r.identity) && _exact(r.revision)

  private def _covered_trend(payload: Payload, metadata: Boolean): Option[DelegateTaskRepairContinuation.Target] =
    payload.delegateRepairContinuation.flatMap { direction =>
      direction.target.as[DelegateTaskRepairContinuation.Target].toOption.filter { target =>
        val before = target.business.state
        val current = payload.state
        val covered = target.source match {
          case None => before.stage == "Human" && before.repairControl.stop.contains(before.message) &&
            direction.choice == "ContinueRepair" &&
            before.receipts.zip(before.selected).forall((receipt, check) => _receipt_metadata(receipt, check))
          case Some(DelegateTaskRepairContinuation.Source.RecordedIncomplete) =>
            DelegateTaskRepairContinuation.decodeTarget(direction.target).isRight &&
              direction.choice == DelegateTaskRepairContinuation.choicesFor(target).head &&
              before.selected == current.selected && (metadata ||
                DelegateTaskRepairContinuation.eligible(payload.copy(state = current.copy(stage = "Wait"))))
          case Some(_) if direction.choice == DelegateTaskRepairContinuation.renewWindowChoice =>
            DelegateTaskRepairContinuation.decodeTarget(direction.target).isRight &&
              DelegateTaskRepairContinuation.windowLimit(payload).exists(current.automaticCount < _)
          case _ => false
        }
        target.asJson == direction.target &&
          Vector(target.componentInstance, target.sessionId, target.participant).forall(_exact) &&
          target.frontierRevision > 0 && target.frontier.isObject && covered && direction.participant == current.participant &&
          _exact(direction.rationale) && _valid_reference(direction.reference) &&
          target.participant == before.participant && target.participant == current.participant &&
          before.repairControl == current.repairControl && before.generation == current.generation &&
          before.automaticCount == current.automaticCount && before.ordinaryCount == current.ordinaryCount &&
          before.candidate == current.candidate && before.receipts.asJson == current.receipts.asJson &&
          before.receipts.size <= before.selected.size && before.receipts.nonEmpty && before.candidate.nonEmpty
      }
    }

  /** Historical qualification is covered only by its actual prior admitted
    * repair checkpoint, before the current issued Repair source.
    */
  private def _historical_trend_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    payload: Payload, original: Original, core: ActionCall.Core): Consequence[Unit] =
    if (payload.state.repairControl.stop.isEmpty && !payload.delegateRepairContinuation.exists(
        _.choice == DelegateTaskRepairContinuation.renewWindowChoice) && !_covered_trend(payload, metadata = false)
        .exists(_.source.contains(DelegateTaskRepairContinuation.Source.RecordedIncomplete))) Consequence.unit else for {
      target <- _covered_trend(payload, metadata = false).map(Consequence.success)
        .getOrElse(N.invalid("Current repair policy stop has no covering historical direction"))
      _ <- if (original.work.kind == "Repair" && target.sessionId == current.identity.value &&
        target.componentInstance == core.component.get.core.instanceId.canonicalKey &&
        target.frontierRevision + 1 <= original.sourceRevision) Consequence.unit
        else N.invalid("Historical repair direction does not precede this actual semantic Repair")
      before <- N.loadPayloadC(storage, current.identity.value, target.frontierRevision, core)
      admitted <- N.loadPayloadC(storage, current.identity.value, target.frontierRevision + 1, core)
      source <- N.loadPayloadC(storage, current.identity.value, original.sourceRevision, core)
      expected = before.copy(state = before.state.copy(stage = "Repair"),
        delegateRepairContinuation = payload.delegateRepairContinuation,
        validationRecovery = if (target.source.contains(DelegateTaskRepairContinuation.Source.RecordedIncomplete)) None else before.validationRecovery,
        validationCaptureReservation = if (target.source.contains(DelegateTaskRepairContinuation.Source.RecordedIncomplete)) None else before.validationCaptureReservation)
      _ <- if (DelegateTaskRepairContinuation.eligible(before) && before.asJson == target.business.asJson &&
        admitted.asJson == expected.asJson &&
        source.delegateRepairContinuation == payload.delegateRepairContinuation &&
        source.state.repairControl == before.state.repairControl &&
        source.state.generation == before.state.generation && source.state.automaticCount == before.state.automaticCount &&
        source.state.ordinaryCount == before.state.ordinaryCount && (target.source.isEmpty ||
          (source.state.selected == before.state.selected &&
            source.state.candidate == before.state.candidate && source.state.receipts.asJson == before.state.receipts.asJson))) Consequence.unit
        else N.invalid("Historical repair policy direction lacks its exact persisted native association")
      sourcePrefix <- RepositorySyncPurposeContentContinuation.prefixC(current, original.sourceRevision.toString)
      _ <- _scope_proof_c(storage, current, sourcePrefix, before, source, core, target.frontierRevision)
      _ <- _scope_proof_c(storage, current, current, before, payload, core, target.frontierRevision)
    } yield ()

  private def _decode_target(json: Json): Either[String, Target] = for {
    target <- json.as[Target].left.map(_.message)
    _ <- Either.cond(target.asJson == json && Vector(target.componentInstance, target.sessionId, target.participant).forall(_exact) &&
      target.frontierRevision > 0 && target.frontier.isObject && target.participant == target.business.state.participant &&
      _eligible(target.business, metadata = true) && target.original.work.session == target.sessionId &&
      target.original.sourceRevision > 0 && target.original.sourceRevision < target.frontierRevision &&
      target.original.work.sourceRevision == target.original.sourceRevision.toString &&
      target.original.work.state.stage == target.original.work.kind &&
      target.business.state.semanticReference.contains(target.original.resultReference) &&
      Set("Implement", "Repair")(target.original.work.kind) && target.original.result.outcome == "decision-needed" &&
      target.original.result.unresolvedQuestions.nonEmpty && _valid_reference(target.original.resultReference), (),
      "Semantic continuation target is incomplete or unsupported")
  } yield target

  private def _ancestry(payload: Payload, owner: String, session: String,
    revision: Long): Either[String, Vector[(Direction, Target)]] = {
    @scala.annotation.tailrec
    def _walk_(business: Payload, frontier: Long,
      collected: Vector[(Direction, Target)]): Either[String, Vector[(Direction, Target)]] =
      business.delegateSemanticContinuation match {
        case None => Right(collected)
        case Some(direction) => _decode_target(direction.target) match {
          case Left(error) => Left(error)
          case Right(previous) =>
            if (previous.componentInstance != owner || previous.sessionId != session ||
              previous.participant != payload.state.participant ||
              previous.frontierRevision >= frontier || direction.choice == "Defer" ||
              !bindingC(owner, previous, direction).isSuccess)
              Left("Semantic continuation ancestry crosses its owner, request, revision or admitted direction")
            else _walk_(previous.business, previous.frontierRevision, collected :+ (direction -> previous))
        }
      }
    _walk_(payload, revision, Vector.empty)
  }

  /** Replay only authenticated, ordered native scope supersessions within the interval. */
  private def _scope_proof_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    interval: InstanceRecord, before: Payload, later: Payload, core: ActionCall.Core,
    afterRevision: Long): Consequence[Unit] = for {
    checkpoints <- DelegateTaskDeliveryProjection.checkpointsC(storage, current, interval, later, core, afterRevision)
    priorAmendments = before.state.acceptanceRevisions.getOrElse(Vector.empty)
    laterAmendments = later.state.acceptanceRevisions.getOrElse(Vector.empty)
    additions = laterAmendments.drop(priorAmendments.size)
    _ <- if (laterAmendments.startsWith(priorAmendments) &&
        additions.forall(a => a.frontier >= afterRevision && a.frontier < interval.revision.value))
      Consequence.unit else N.invalid("Condition revision crosses its native history interval")
    combined <- checkpoints.foldLeft(Consequence.success(before.state.input -> additions)) { (priorInput, saved) => for {
      expected <- priorInput
      (correction, _) = saved
      (input, remaining) = expected
      (applyNow, later) = remaining.span(_.frontier < correction.target.frontierRevision)
      scoped <- DelegateTaskAcceptanceRevision.applyC(input, applyNow, current.identity.value, before.state.participant)
      _ <- if (correction.target.submissionConditions.isEmpty && correction.target.additionalOwnedPaths.nonEmpty &&
        correction.target.business.state.input == scoped) Consequence.unit
        else N.invalid("Semantic scope lineage differs from its preceding input or changes condition timing")
      next <- DelegateTaskDeliveryProjection.correctedC(scoped, correction)
    } yield next -> later }
    effective <- DelegateTaskAcceptanceRevision.applyC(combined._1, combined._2, current.identity.value, before.state.participant)
    _ <- if (effective == later.state.input) Consequence.unit
      else N.invalid("Semantic scope differs from its native supersession lineage")
  } yield ()

  /** Scope changes are authorized only by retained native supersessions between
    * the original admission and the later semantic frontier. */
  private def _ancestry_proof_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    payload: Payload, ancestry: Vector[(Direction, Target)], core: ActionCall.Core,
    source: Option[InstanceRecord] = None): Consequence[Unit] = {
    ancestry.foldLeft(Consequence.success(payload -> source.getOrElse(current))) { case (prior, (direction, target)) => for {
      later <- prior
      (business, interval) = later
      catalog <- WorkflowInstanceRecordJsonV1.catalogC(Vector(current.definition))
      frontier <- WorkflowInstanceRecordJsonV1.decodeC(target.frontier.noSpaces, catalog)
      _ <- if (frontier.identity == current.identity && frontier.definition == current.definition &&
        frontier.revision.value == target.frontierRevision && frontier.history == current.history.take(frontier.history.size) &&
        target.frontierRevision < interval.revision.value) Consequence.unit
        else N.invalid("Semantic ancestry crosses its native frontier")
      before <- N.loadCheckpointC(storage, current.identity.value, target.frontierRevision, core)
      admitted <- N.loadCheckpointC(storage, current.identity.value, target.frontierRevision + 1, core)
      expected <- _successor_c(before, target, direction)
      _ <- if (before.asJson == target.business.asJson && admitted.asJson == expected.asJson)
        Consequence.unit else N.invalid("Semantic ancestry lacks its exact native Human admission")
      _ <- _scope_proof_c(storage, current, interval, admitted, business, core,
        target.frontierRevision + 1L)
    } yield target.business -> frontier }.map(_ => ())
  }

  def targetC(text: String): Consequence[Target] = (for {
    json <- io.circe.parser.parse(Option(text).getOrElse("")).left.map(_.message)
    target <- _decode_target(json)
    _ <- _ancestry(target.business, target.componentInstance, target.sessionId, target.frontierRevision)
  } yield target).fold(N.invalid(_), Consequence.success)

  private def _receipt_metadata(receipt: RepositorySyncNativeMergeValidation.Receipt,
    check: GoalPhaseNativeValidation.Check): Boolean =
    receipt.identity == check.identity && (receipt.externalCapture match {
      case Some(reference) => WorkflowSbtCapture.externalReferenceValid(reference) && reference.termination == "exited" &&
        receipt.sbt.exists(facts => facts.valid && facts.kind == check.kind &&
          ((reference.exitCode.contains(0) && facts.outcome == WorkflowSbtValidation.Outcome.Succeeded) ||
            (reference.exitCode.exists(_ != 0) && facts.outcome == WorkflowSbtValidation.Outcome.Failed)))
      case None => _receipt_hydrated(receipt, check)
    })

  private def _receipt_hydrated(receipt: RepositorySyncNativeMergeValidation.Receipt,
    check: GoalPhaseNativeValidation.Check): Boolean =
    receipt.identity == check.identity && RepositorySyncNativeMergeValidation.storedProductOutputValid(receipt) &&
      receipt.termination == "exited" && receipt.sbt.exists(facts =>
        facts.kind == check.kind && ((receipt.exitCode.contains(0) && facts.outcome == WorkflowSbtValidation.Outcome.Succeeded) ||
          (receipt.exitCode.exists(_ != 0) && facts.outcome == WorkflowSbtValidation.Outcome.Failed)))

  /** Public targets retain validated reference metadata. Only native hydrated
    * loading can establish the actual capture and executable stop eligibility.
    */
  def eligible(p: Payload): Boolean = _eligible(p, metadata = false)

  private def _eligible(p: Payload, metadata: Boolean): Boolean = {
    val s = p.state
    val covered = _covered_trend(p, metadata)
    val incomplete = covered.exists(_.source.contains(DelegateTaskRepairContinuation.Source.RecordedIncomplete))
    s.input.task.nonEmpty && s.input.delegation.exists(_.role == "destination") && s.input.kind != "validation" &&
      s.stage == "Human" && s.generation > 0 && s.generation < Long.MaxValue &&
      s.automaticCount >= 0 && s.ordinaryCount >= 0 && s.ordinaryCount <= s.automaticCount &&
      s.automaticCount < DelegateTaskRepairContinuation.windowLimit(p).getOrElse(s.effectiveRepairLimit) &&
      s.repairControl.policy == GoalPhaseRuntimeRepairControl.version && s.repairControl.selectedLimit == s.input.repairLimit &&
      s.repairControl.effectiveLimit > 0 && (s.repairControl.stop.isEmpty || covered.nonEmpty) &&
      s.repairControl.observations.forall(o => o.scope == s.input.requestIdentity && _exact(o.reference)) &&
      s.receipts.size <= s.selected.size && (s.receipts.isEmpty || s.candidate.nonEmpty) &&
      (incomplete || s.receipts.zip(s.selected).forall { (receipt, check) =>
        if (metadata) _receipt_metadata(receipt, check) else _receipt_hydrated(receipt, check)
      }) && s.pendingCheck.isEmpty && s.commit.isEmpty &&
      s.commitExecution.isEmpty && s.commitReconciliation.isEmpty &&
      s.semanticReference.nonEmpty && p.supersededWork.isEmpty && p.hygiene.isEmpty && p.records.isEmpty &&
      s.recoveredValidation.isEmpty && p.validationRecovery.isEmpty && p.validationCaptureReservation.isEmpty
  }

  def bindingC(owner: String, target: Target, direction: Direction): Consequence[Json] =
    if (owner != target.componentInstance || direction.target != target.asJson ||
      direction.participant != target.participant || !choicesFor(target).contains(direction.choice) || !_exact(direction.rationale) ||
      direction.revisedConditions.nonEmpty != (direction.choice == DelegateTaskAcceptanceRevision.choice) ||
      !_valid_reference(direction.reference) || direction.upstream == null || direction.upstream.isEmpty ||
      !direction.upstream.forall(_valid_reference) || direction.upstream.distinct != direction.upstream)
      N.invalid("Semantic continuation requires the exact target, covering Human direction and upstream references")
    else _successor_c(target.business, target, direction).map { _ =>
      val answer = Json.obj("source" -> "Human".asJson, "choice" -> direction.choice.asJson,
          "rationale" -> direction.rationale.asJson, "participant" -> direction.participant.asJson,
          "reference" -> direction.reference.asJson, "upstream" -> direction.upstream.asJson)
      Json.obj("componentInstance" -> owner.asJson, "delegateTaskSemanticContinuation" -> Json.obj(
        "target" -> target.asJson, "answer" -> direction.revisedConditions.fold(answer)(conditions =>
          answer.mapObject(_.add("revisedConditions", conditions.asJson)))))
    }

  def selectBinding(value: Json): Either[String, Json] = for {
    owner <- value.hcursor.get[String]("componentInstance").left.map(_.message)
    entry = value.hcursor.downField("delegateTaskSemanticContinuation")
    raw <- entry.get[Json]("target").left.map(_.message)
    selected <- if (DelegateTaskDeliveryContinuation.recognizes(raw))
      DelegateTaskDeliveryContinuation.selectBinding(value)
    else _select_implementation_binding(value, owner, raw)
  } yield selected

  private def _select_implementation_binding(value: Json, owner: String, raw: Json): Either[String, Json] = for {
    target <- targetC(raw.noSpaces).toOption.toRight("Invalid semantic continuation target")
    entry = value.hcursor.downField("delegateTaskSemanticContinuation")
    answer = entry.downField("answer")
    choice <- answer.get[String]("choice").left.map(_.message)
    rationale <- answer.get[String]("rationale").left.map(_.message)
    participant <- answer.get[String]("participant").left.map(_.message)
    reference <- answer.get[ContextReference]("reference").left.map(_.message)
    upstream <- answer.get[Vector[ContextReference]]("upstream").left.map(_.message)
    revised <- answer.get[Option[Vector[String]]]("revisedConditions").left.map(_.message)
    selected <- bindingC(owner, target, Direction(raw, choice, rationale, participant, reference, upstream, revised)).toOption
      .toRight("Invalid semantic continuation direction")
    _ <- Either.cond(selected == value, (), "Semantic continuation evidence contains unsupported fields or source")
  } yield selected

  /** The current semantic reference selects one actual native completion.
    * Earlier Implement, Repair and Review completions remain immutable history.
    */
  def originalC(storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core): Consequence[Original] = for {
    payload <- N.loadPayloadC(storage, current.identity.value, current.revision.value, core)
    reference <- payload.state.semanticReference.map(Consequence.success)
      .getOrElse(N.invalid("Current Human has no semantic result reference"))
    completions <- storage.bindCompletionC(N.completionOperation, N.inputCodec, N.resultCodec, N.closingType,
      (_, _) => Consequence.success(Vector.empty))
    issued <- storage.bindIssuedC(N.completionOperation, N.inputCodec)
    causes = current.history.map(_.causation.value).filter(_.startsWith(_prefix)).distinct
    originals <- causes.foldLeft(Consequence.success(Vector.empty[Original])) { (prior, cause) => for {
      found <- prior
      parts = cause.stripPrefix(_prefix).split(":", 2)
      revision <- if (parts.length == 2) parts(0).toLongOption.filter(_ > 0)
        .map(Consequence.success).getOrElse(N.invalid("Original completion revision is malformed"))
        else N.invalid("Original completion causation is malformed")
      identity = ContinuationIdentity(parts(1))
      retained <- completions.loadRetainedC(identity)(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(N.invalid("Native completion is absent")))
      completion = retained.completion.result
      matching <- if (completion.resultReference != reference) Consequence.success(Vector.empty[Original]) else for {
        interaction <- issued.loadC(identity)(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(N.invalid("Original issued work is absent")))
        raw <- NativeWorkflowOperationOutput.workInputC(interaction)
        source <- N.loadPayloadC(storage, current.identity.value, revision, core)
        hydrated <- N.hydrateStateC(raw.state, current.identity.value, core, Some(source))
        work = raw.copy(state = hydrated)
        _ <- if (work.session == current.identity.value && work.sourceRevision == revision.toString &&
          Set("Implement", "Repair")(work.kind) && work.state == source.state && work.state.stage == work.kind &&
          completion.result.value.outcome == "decision-needed" && completion.result.value.unresolvedQuestions.nonEmpty)
          Consequence.unit else N.invalid("Original semantic result crosses its issued Implement/Repair source")
        _ <- S.completedC(work, completion.result.value, completion.resultReference)
      } yield Vector(Original(parts(1), revision, work, completion.result.value, completion.resultReference))
    } yield found ++ matching }
    original <- if (originals.size == 1) Consequence.success(originals.head)
      else N.invalid("Current semantic reference must identify exactly one native Implement/Repair completion")
  } yield original

  def operations(host: Host, definition: DefinitionBinding, evidence: EvidencePort): Vector[spec.OperationDefinition] =
    Vector(new Operation(false, host, definition, evidence), new Operation(true, host, definition, evidence))

  private final class Operation(resume: Boolean, host: Host, definition: DefinitionBinding,
    evidence: EvidencePort) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (resume)
      SmWorkflowComponent.DelegateTaskServiceService.ResumeDelegateTaskSemanticContinuationOperation
      else SmWorkflowComponent.DelegateTaskServiceService.DescribeDelegateTaskSemanticContinuationOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] =
      NativeWorkflowResourceInput.selectC[org.goldenport.record.Record](incoming).map { source => new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          record <- NativeWorkflowResourceInput.readC(source,
            reference => read_resource_text(reference, Some(java.nio.charset.StandardCharsets.UTF_8)))
          input <- if (resume) summon[org.goldenport.convert.ValueReader[V.DelegateTaskSemanticContinuationInput]].readC(record)
            .map[Either[V.DelegateTaskSemanticContinuationInput, V.DelegateTaskSemanticContinuationDescriptionInput]](Left(_))
            else summon[org.goldenport.convert.ValueReader[V.DelegateTaskSemanticContinuationDescriptionInput]].readC(record)
              .map[Either[V.DelegateTaskSemanticContinuationInput, V.DelegateTaskSemanticContinuationDescriptionInput]](Right(_))
          session = input.fold(_.sessionId, _.sessionId)
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
          selected = core.copy(executionContext = context)
          storage <- N.storageC(host, definition, selected)
          instances <- storage.bindInstancesC()(using context)
          current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
            _.map(Consequence.success).getOrElse(N.invalid("Semantic continuation Session is absent")))
          _ <- WorkflowForceClosure.requireOpenC(current)
          _ <- if (current.definition == definition && current.lifecycle == Lifecycle.Active) Consequence.unit
            else N.invalid("Semantic continuation requires its active DelegateTask definition")
          sourcerevision <- if (current.suspension.nonEmpty) Consequence.success(current.revision.value - 1)
            else if (current.causation.value.startsWith(_prefix)) current.causation.value.stripPrefix(_prefix).takeWhile(_ != ':').toLongOption
              .map(Consequence.success).getOrElse(N.invalid("Completion source revision is malformed"))
            else Consequence.success(current.revision.value)
          payload <- N.loadPayloadC(storage, session, sourcerevision, selected)
          _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, context)
          owner = selected.component.get.core.instanceId.canonicalKey
          deliveryTarget <- input match {
            case Left(answer) => DelegateTaskDeliveryContinuation.fromText(answer.target) match {
              case Some(raw) if answer.revisedConditions.isEmpty => DelegateTaskDeliveryContinuation.targetC(raw).map(Some(_))
              case Some(_) => N.invalid("Condition revision requires a stopped semantic Repair")
              case None if answer.deliveryQualification.isEmpty => Consequence.success(None)
              case None => N.invalid("Supplemental qualification requires a DeliveryAcceptance target")
            }
            case Right(_) => DelegateTaskDeliveryContinuation.observeC(storage, current, payload, owner, selected)
          }
          result <- deliveryTarget match {
            case Some(target) => input match {
              case Right(_) => Consequence.success(DelegateTaskDeliveryContinuation.output(target, "decision-required",
                "Independently admit supplemental evidence for the unresolved delivery conditions"))
              case Left(answer) => _resume_delivery_c(host, storage, current, payload, owner, selected, evidence, target, answer)
            }
            case None => _resume_implementation_c(input, session, storage, current, payload, owner, selected)
          }
        } yield result

        private def _resume_implementation_c(
          input: Either[V.DelegateTaskSemanticContinuationInput, V.DelegateTaskSemanticContinuationDescriptionInput],
          session: String, storage: WorkflowComponentStorage, current: InstanceRecord, payload: Payload,
          owner: String, selected: ActionCall.Core): Consequence[OperationResponse] = for {
          requested <- input.fold(i => targetC(i.target).map(Some(_)), _ => Consequence.success(None))
          retained <- _ancestry(payload, owner, session, current.revision.value).fold(N.invalid(_), Consequence.success)
          _ <- _ancestry_proof_c(storage, current, payload, retained, selected)
          previous = requested.flatMap(target => retained.find(_._2.asJson == target.asJson))
          result <- previous match {
            case Some((direction, target)) => input match {
              case Left(answer) if direction == directionFor(target, answer) =>
                Consequence.success(_output(target, "already-resumed", "The original admission is retained; no work was issued"))
              case Left(_) => N.invalid("Repeated semantic continuation differs from its original admission")
              case Right(_) => N.invalid("Semantic continuation already admitted; collect with its exact direction")
            }
            case None => for {
              _ <- if (current.suspension.isEmpty) Consequence.unit else N.invalid("Pending work cannot be continued")
              _ <- if (!current.causation.value.startsWith(_prefix)) Consequence.unit
                else N.invalid("Ordinary Advance must first materialize the original Human completion")
              original <- originalC(storage, current, selected)
              _ <- _historical_trend_c(storage, current, payload, original, selected)
              stopped <- S.completedC(original.work, original.result, original.resultReference)
              business = payload
              _ <- if (eligible(business) && business.state.semanticReference.contains(original.resultReference) &&
                business.state.copy(evidenceReferences = stopped.evidenceReferences) == stopped) Consequence.unit
                else N.invalid("Current Human does not match its actual semantic completion")
              _ <- if (!retained.exists(_._2.original.resultReference == original.resultReference)) Consequence.unit
                else N.invalid("This semantic stop already has an admitted direction")
              frontier <- WorkflowInstanceRecordJsonV1.encodeC(current).flatMap(s =>
                io.circe.parser.parse(s).fold(e => N.invalid(e.message), Consequence.success))
              target = Target(owner, session, business.state.participant, current.revision.value, frontier, business, original)
              response <- input match {
                case Right(_) => Consequence.success(_output(target, "decision-required", "Independent Human admission is required"))
                case Left(answer) => for {
                  _ <- if (requested.exists(_.asJson == target.asJson)) Consequence.unit else N.invalid("Semantic target changed; describe it again")
                  direction = directionFor(target, answer)
                  binding <- bindingC(owner, target, direction)
                  _ <- evidence.admitC(selected, direction.reference, binding)
                  response <- if (answer.choice == "Defer") Consequence.success(_output(target, "deferred", "Human deferred; state unchanged"))
                    else for {
                      _ <- if (host.root == business.root && host.branch == business.branch &&
                        host.repository == business.state.input.repositoryIdentity) Consequence.unit
                        else N.invalid("Current host crosses the original source boundary")
                      _ <- if (direction.revisedConditions.nonEmpty) N.freshC(business, selected)
                        else _semantic_source_c(business, original, direction, selected)
                      next <- _successor_c(business, target, direction)
                      _ <- N.saveC(host, storage, current, next, selected)
                    } yield _output(target, "resumed-awaiting-advance", "Separate ordinary Advance owns the successor " + original.work.kind)
                } yield response
              }
            } yield response
          }
        } yield result
      }
    } }
  }
  def verifyAcceptanceHistoryC(storage: WorkflowComponentStorage, current: InstanceRecord,
    source: InstanceRecord, business: Payload, core: ActionCall.Core): Consequence[Unit] =
    if (business.state.acceptanceRevisions.isEmpty) Consequence.unit else for {
      ancestry <- _ancestry(business, core.component.get.core.instanceId.canonicalKey,
        source.identity.value, source.revision.value).fold(N.invalid(_), Consequence.success)
      _ <- _ancestry_proof_c(storage, current, business, ancestry, core, Some(source))
      actual = ancestry.reverse.flatMap { case (direction, target) => direction.revisedConditions.map { revised =>
        DelegateTaskAcceptanceRevision.Amendment(target.sessionId, target.frontierRevision, target.participant,
          direction.reference, target.business.state.input.conditions, revised)
      }
      }
      _ <- if (source.identity == current.identity && source.history == current.history.take(source.history.size) &&
        business.state.acceptanceRevisions.contains(actual) && actual.nonEmpty) Consequence.unit
        else N.invalid("Returned acceptance revision differs from the authenticated native history")
    } yield ()

  private def _output(target: Target, outcome: String, message: String): OperationResponse =
    NativeWorkflowOperationOutput.response(V.DelegateTaskSemanticContinuationDescriptionResult(target.sessionId,
      target.componentInstance, outcome, message, target.asJson.noSpaces, choicesFor(target), resumeOperation))

  private def _semantic_source_c(business: Payload, original: Original, direction: Direction,
    core: ActionCall.Core): Consequence[Unit] = for {
    source <- N.semanticSourceAssessmentC(business, core)
    assessment = source.copy(questions = original.result.unresolvedQuestions)
    _ <- WorkflowManagementReconstruction.requireReconstructibleC(assessment)
    selection <- WorkflowManagementReconstruction.selectedC(assessment, Some(direction.reference), adoptProposed = true)
    _ <- if (selection.adoptProposed && selection.reasons.isEmpty && Set(
      WorkflowManagementReconstruction.ResumePoint.FreshCapture, WorkflowManagementReconstruction.ResumePoint.CurrentBoundary
    )(selection.resumePoint)) Consequence.unit else N.invalid("Current semantic source remains unresolved")
  } yield ()

  private def _resume_delivery_c(host: Host, storage: WorkflowComponentStorage, current: InstanceRecord, payload: Payload,
    owner: String, core: ActionCall.Core, evidence: EvidencePort, target: DelegateTaskDeliveryContinuation.Target,
    answer: V.DelegateTaskSemanticContinuationInput): Consequence[OperationResponse] = {
    import DelegateTaskDeliveryContinuation as D
    for {
      _ <- if (target.componentInstance == owner && target.sessionId == current.identity.value &&
        target.participant == payload.state.participant) Consequence.unit else N.invalid("Crossed delivery continuation owner")
      input <- D.inputC(target, answer)
      (admission, binding) = input
      prior = payload.deliveryContinuations.getOrElse(Vector.empty)
      response <- if (prior.contains(admission)) Consequence.success(D.output(target, "already-resumed",
        "Original supplemental admission is retained"))
      else for {
        observed <- D.observeC(storage, current, payload, owner, core)
        _ <- if (observed.contains(target) && !prior.exists(p => p.target == target ||
          p.reference == admission.reference || p.upstream.exists(admission.upstream.contains)) &&
          !admission.upstream.exists(reference => payload.state.evidenceReferences.contains(reference) ||
            payload.state.input.sourceReferences.contains(reference)))
          Consequence.unit else N.invalid("Delivery continuation target is stale or the supplemental evidence was already retained")
        _ <- evidence.admitC(core, admission.reference, binding)
        response <- if (admission.choice == "Defer") Consequence.success(D.output(target, "deferred", "Human deferred; state unchanged"))
          else for {
            _ <- if (host.root == payload.root && host.branch == payload.branch &&
              host.repository == payload.state.input.repositoryIdentity) Consequence.unit
              else N.invalid("Delivery continuation crosses the original source boundary")
            _ <- N._delivery_fresh_c(payload, core)
            references = Vector(target.resultReference, admission.reference) ++ admission.upstream
            next = payload.copy(state = payload.state.copy(stage = "DeliveryAcceptance",
              evidenceReferences = (payload.state.evidenceReferences ++ references).distinct),
              deliveryContinuations = Some(prior :+ admission))
            _ <- N.saveC(host, storage, current, next, core)
          } yield D.output(target, "resumed-awaiting-advance", "Ordinary Advance issues a fresh read-only DeliveryAcceptance")
      } yield response
    } yield response
  }
}
