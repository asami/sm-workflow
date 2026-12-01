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
import GoalTaskNativeRun as N

/** Human continuations of actual retained trend stops. The normal native
  * checkpoint transaction owns persistence; ordinary Advance owns all work.
  * @since   Nov.  5, 2026
  *  version Nov. 30, 2026
  * @version Dec.  1, 2026
  */
private[smworkflow] object GoalTaskRepairContinuation {
  val purpose = "goal-task-repair-continuation"
  val resumeOperation = "resumeGoalTaskRepair"
  val choices = Vector("ContinueRepair", "Defer")
  private val exhaustedMessage = "The existing automatic repair limit is exhausted"
  final case class Target(componentInstance: String, sessionId: String, participant: String,
    frontierRevision: Long, frontier: Json, business: Payload)
  // The opaque original target avoids recursive Payload encoders and preserves
  // the exact stop, including its message and all original native history.
  final case class Direction(target: Json, choice: String, rationale: String,
    participant: String, reference: ContextReference)
  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder
  given Encoder[Direction] = deriveEncoder
  given Decoder[Direction] = deriveDecoder
  given Encoder[Target] = Encoder.instance(target => Json.obj(
    "componentInstance" -> target.componentInstance.asJson, "sessionId" -> target.sessionId.asJson,
    "participant" -> target.participant.asJson, "frontierRevision" -> target.frontierRevision.asJson,
    "frontier" -> target.frontier, "business" -> target.business.asJson))
  given Decoder[Target] = Decoder.instance(cursor => for {
    owner <- cursor.get[String]("componentInstance")
    session <- cursor.get[String]("sessionId")
    participant <- cursor.get[String]("participant")
    revision <- cursor.get[Long]("frontierRevision")
    frontier <- cursor.get[Json]("frontier")
    business <- cursor.get[Payload]("business")
  } yield Target(owner, session, participant, revision, frontier, business))
  trait EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: Json): Consequence[Unit]
  }
  private def _exact(value: String): Boolean = GoalPhaseRuntimeRepairControl.exact(value)

  /** Shared terminal selected-failure facts. Neither these facts nor a
    * description grant repair authority; exact separate Human admission does.
    */
  private def _failed(payload: Payload): Boolean = {
    val state = payload.state
    val control = state.repairControl
    state.input.task.nonEmpty && state.input.delegation.isEmpty && state.input.kind != "validation" &&
      state.stage == "Human" && state.pendingCheck.isEmpty && state.commit.isEmpty && state.commitExecution.isEmpty &&
      state.commitReconciliation.isEmpty && payload.supersededWork.isEmpty && payload.hygiene.isEmpty && payload.records.isEmpty &&
      control.policy == GoalPhaseRuntimeRepairControl.version && control.selectedLimit == state.input.repairLimit &&
      state.candidate.nonEmpty && state.receipts.nonEmpty &&
      state.receipts.size <= state.selected.size && state.receipts.zip(state.selected).forall((receipt, check) => receipt.identity == check.identity) &&
      state.receipts.last.termination == "exited" && state.receipts.last.exitCode.exists(_ != 0) &&
      state.receipts.last.sbt.exists(facts => facts.outcome == WorkflowSbtValidation.Outcome.Failed &&
        facts.kind == state.selected(state.receipts.size - 1).kind) &&
      control.observations.lastOption.exists(observation => observation.scope == state.input.requestIdentity &&
        observation.reference == state.input.requestIdentity + ":generation:" + state.generation + ":" + state.receipts.last.identity) &&
      state.automaticCount >= 0 && state.ordinaryCount >= 0 && state.ordinaryCount < Int.MaxValue &&
      state.generation < Long.MaxValue
  }

  /** Ordinary trend continuation retains its original native allowance. */
  def eligible(payload: Payload): Boolean = _failed(payload) &&
    payload.state.repairControl.stop.contains(payload.state.message) &&
    payload.state.automaticCount < payload.state.repairControl.effectiveLimit

  private def _scoped_stop(payload: Payload): Boolean = _failed(payload) && {
    val state = payload.state
    state.message == exhaustedMessage && state.repairControl.stop.isEmpty &&
      state.candidate.exists(StandaloneFixExecution.validCandidate) &&
      state.input.repairLimit == GoalPhaseRuntimeRepairControl.ceiling &&
      state.repairControl.effectiveLimit == GoalPhaseRuntimeRepairControl.ceiling &&
      state.automaticCount == GoalPhaseRuntimeRepairControl.ceiling
  }

  /** An exact exhausted target requires its own separately admitted Human
    * direction. An earlier trend direction cannot authorize this exception.
    */
  def eligibleScoped(payload: Payload): Boolean = _scoped_stop(payload) &&
    payload.repairContinuation.fold(true) { direction =>
      _decode_target(direction.target).flatMap { previous =>
        _ancestry(previous.copy(frontierRevision = Long.MaxValue, business = payload),
          payload.state.repairControl.effectiveLimit)
      }.exists(entries => !entries.exists(entry => _scoped_stop(entry._2.business)))
    }

  def choicesFor(target: Target): Vector[String] =
    if (eligible(target.business) || eligibleScoped(target.business)) choices else Vector.empty

  // Route selection only. Canonical source/current/direction validation below
  // is still required before the native completion owner can obtain allowance.
  def hasScopedDirection(payload: Payload): Boolean = payload.repairContinuation.exists(direction =>
    direction.choice == choices.head && decodeTarget(direction.target).exists(target => eligibleScoped(target.business)))

  private def _decode_target(value: Json): Either[String, Target] = for {
    target <- value.as[Target].left.map(_.message)
    _ <- Either.cond(target.asJson == value &&
      Vector(target.componentInstance, target.sessionId, target.participant).forall(_exact) &&
      target.frontierRevision > 0 && target.frontier.isObject &&
      target.participant == target.business.state.participant &&
      (eligible(target.business) || _scoped_stop(target.business)),
      (), "Task continuation target is incomplete, unsupported or not an eligible trend stop")
  } yield target

  // Each exact pre-resume business already contains the previous direction.
  // Decode this native ancestry once at the boundary, with the native allowance
  // as its finite bound; no second episode store or reconstructed target is used.
  private def _ancestry(target: Target, limit: Int,
    scopedTarget: Boolean = true): Either[String, Vector[(Direction, Target)]] = {
    @scala.annotation.tailrec
    def _walk_(current: Target, remaining: Int, collected: Vector[(Direction, Target)]): Either[String, Vector[(Direction, Target)]] =
      current.business.repairContinuation match {
        case None => Right(collected)
        case Some(direction) if remaining <= 0 => Left("Task continuation ancestry exceeds its native repair limit")
        case Some(direction) => _decode_target(direction.target) match {
          case Left(error) => Left(error)
          case Right(previous) =>
            if (previous.componentInstance != target.componentInstance || previous.sessionId != target.sessionId ||
              previous.participant != target.participant || previous.business.state.input != target.business.state.input ||
              previous.frontierRevision >= current.frontierRevision ||
              !(direction.choice == choices.head && (eligible(previous.business) || _scoped_stop(previous.business))) ||
              (_scoped_stop(previous.business) && (collected.exists(entry => _scoped_stop(entry._2.business)) ||
                (scopedTarget && _scoped_stop(target.business)))) ||
              direction.participant != target.participant || !_exact(direction.rationale) ||
              !_exact(direction.reference.identity) || !_exact(direction.reference.revision))
              Left("Task continuation ancestry crosses its owner, request, revision or admitted direction")
            else _walk_(previous, remaining - 1, collected :+ (direction -> previous))
        }
      }
    _walk_(target, limit, Vector.empty)
  }

  def decodeTarget(value: Json): Either[String, Target] = for {
    target <- _decode_target(value)
    _ <- _ancestry(target, target.business.state.repairControl.effectiveLimit - 1)
  } yield target

  private def _retained(payload: Payload, owner: String, session: String, revision: Long): Either[String, Vector[(Direction, Target)]] = {
    // The current payload need not itself be Human. Its latest original target
    // and all older targets must still be canonical eligible stops.
    val current = Target(owner, session, payload.state.participant, revision, Json.obj(), payload)
    _ancestry(current, payload.state.repairControl.effectiveLimit, scopedTarget = false)
  }
  def targetC(text: String): Consequence[Target] =
    if (text == null) N.invalid("Task continuation target is absent")
    else io.circe.parser.parse(text).left.map(_.message).flatMap(decodeTarget).fold(N.invalid(_), Consequence.success)

  def bindingC(componentInstance: String, target: Target, choice: String, rationale: String,
    participant: String, reference: ContextReference): Consequence[Json] =
    if (componentInstance != target.componentInstance || participant != target.participant || !choicesFor(target).contains(choice) ||
      !_exact(rationale) || reference == null || !_exact(reference.identity) || !_exact(reference.revision))
      N.invalid("Task continuation requires exact owner, participant, direction, rationale and Human reference")
    else Consequence.success(Json.obj("componentInstance" -> componentInstance.asJson,
      "goalTaskRepairContinuation" -> Json.obj("target" -> target.asJson,
        "answer" -> Json.obj("source" -> "Human".asJson, "choice" -> choice.asJson, "rationale" -> rationale.asJson,
          "participant" -> participant.asJson, "reference" -> Json.obj("identity" -> reference.identity.asJson,
            "revision" -> reference.revision.asJson)))))

  def selectBinding(value: Json): Either[String, Json] = for {
    owner <- value.hcursor.get[String]("componentInstance").left.map(_.message)
    raw <- value.hcursor.downField("goalTaskRepairContinuation").get[Json]("target").left.map(_.message)
    target <- decodeTarget(raw)
    answer = value.hcursor.downField("goalTaskRepairContinuation").downField("answer")
    choice <- answer.get[String]("choice").left.map(_.message)
    rationale <- answer.get[String]("rationale").left.map(_.message)
    participant <- answer.get[String]("participant").left.map(_.message)
    identity <- answer.downField("reference").get[String]("identity").left.map(_.message)
    revision <- answer.downField("reference").get[String]("revision").left.map(_.message)
    selected <- bindingC(owner, target, choice, rationale, participant, ContextReference(identity, revision)).toOption
      .toRight("Invalid Task continuation Human direction")
    _ <- Either.cond(selected == value, (), "Task continuation evidence has unsupported fields or a foreign Human source")
  } yield selected

  private def _owner(core: ActionCall.Core): String = core.component.get.core.instanceId.canonicalKey
  private def _payload_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core): Consequence[Payload] = {
    // These are native checkpoint addresses, never an application-side ledger.
    val source = if (current.suspension.nonEmpty) Some(current.revision.value - 1L)
      else if (current.causation.value.startsWith("standalone-completed:"))
        current.causation.value.stripPrefix("standalone-completed:").takeWhile(_ != ':').toLongOption
      else Some(current.revision.value)
    source.map(N.loadPayloadC(storage, current.identity.value, _, core))
      .getOrElse(N.invalid("Task continuation has no canonical source checkpoint"))
  }

  /** Not serializable or caller-constructible. Only the retained continuation
    * owner can mint this capability, and only for one exact original Work.
    */
  final class ScopedRepairAllowance private[GoalTaskRepairContinuation] (
    private val original: StandaloneFixExecution.Work) {
    def limitForC(work: StandaloneFixExecution.Work): Consequence[Int] =
      if (work == original && work.kind == "Repair")
        Consequence.success(GoalPhaseRuntimeRepairControl.ceiling + 1)
      else N.invalid("Scoped repair allowance crosses its original Task work state")
  }

  /** Called only during native collection of an actually submitted completion.
    * Read canonical checkpoints again; neither a worker result nor a caller's
    * supplied business/Direction can mint this capability.
    */
  def completionAllowanceC(storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core, work: StandaloneFixExecution.Work): Consequence[Option[ScopedRepairAllowance]] = for {
    revision <- work.sourceRevision.toLongOption.map(Consequence.success)
      .getOrElse(N.invalid("Scoped repair completion has no canonical source revision"))
    instances <- storage.bindInstancesC()(using core.executionContext)
    canonical <- instances.loadC(current.identity)(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(N.invalid("Scoped repair completion has no current canonical native frontier")))
    // DefinitionBinding is an admitted runtime object, not a value. Rebinding
    // the same persisted definition creates another object, so compare every
    // validated persisted frontier/history field through the native wire owner.
    expected <- WorkflowInstanceRecordJsonV1.encodeC(current)
    observed <- WorkflowInstanceRecordJsonV1.encodeC(canonical)
    _ <- if (observed == expected) Consequence.unit
      else N.invalid("Scoped repair completion differs from its current canonical native frontier")
    _ <- WorkflowForceClosure.requireOpenC(current)
    _ <- if (current.identity.value == work.session && current.lifecycle == Lifecycle.Active &&
      current.suspension.isEmpty && current.revision.value == revision + 2L &&
      current.causation.value.startsWith("standalone-completed:" + revision + ":")) Consequence.unit
      else N.invalid("Scoped repair allowance requires the exact native submitted completion")
    payload <- N.loadPayloadC(storage, work.session, revision, core)
    retained <- _retained(payload, _owner(core), work.session, revision).fold(N.invalid(_), Consequence.success)
    allowance <- retained.headOption match {
      case Some((direction, target)) if direction.choice == choices.head && _scoped_stop(target.business) && work.kind == "Repair" &&
        payload.state.automaticCount == GoalPhaseRuntimeRepairControl.ceiling =>
        val expectedPayload = target.business.copy(state = target.business.state.copy(stage = "Repair"),
          repairContinuation = Some(direction))
        // A preflight no-send is checkpointed before the same Repair is issued.
        // Permit only that exact bound, effect-free decoration, retaining every
        // other field and the original canonical continuation checkpoint.
        val noSend = payload.includedAi.exists { attempt =>
          val boundary = attempt.boundary
          val state = expectedPayload.state
          val size = attempt.limitBytes.map(limit => ", limit=" + limit + " bytes" +
            attempt.observedBytes.fold("")(observed => ", observed lower bound=" + observed + " bytes")).getOrElse("")
          val message = "Repair Provider not dispatched; Codex selected (" + attempt.reason.code + size + ")"
          attempt.status == BoundedWorkIncludedAi.Status.NoSend &&
            attempt.reason != BoundedWorkIncludedAi.Reason.ProviderSelected &&
            attempt.origin.isEmpty && attempt.evidence.isEmpty && attempt.reply.isEmpty && attempt.resultRevision == 0L &&
            boundary.session == work.session && boundary.scope == state.input && boundary.stage == "Repair" &&
            boundary.participant == state.participant && boundary.root == expectedPayload.root &&
            boundary.branch == expectedPayload.branch && boundary.head == expectedPayload.baseHead &&
            boundary.tree == state.candidate.map(_.tree) && boundary.generation == state.generation &&
            boundary.sourceRevision == target.frontierRevision + 1L &&
            boundary.semanticReference == state.semanticReference && boundary.reviewReference == state.reviewReference &&
            boundary.checks == state.receipts.map(_.identity) && revision == boundary.sourceRevision + 1L &&
            payload.state.message == message &&
            payload.copy(state = payload.state.copy(message = state.message), includedAi = expectedPayload.includedAi) == expectedPayload
        }
        for {
        _ <- if (work.state == payload.state && eligibleScoped(target.business) &&
          ((revision == target.frontierRevision + 1L && payload == expectedPayload) || noSend)) Consequence.unit
          else N.invalid("Scoped repair completion crosses its admitted original source, candidate or generation")
        original <- N.loadPayloadC(storage, work.session, target.frontierRevision, core)
        _ <- if (original == target.business) Consequence.unit
          else N.invalid("Scoped repair target differs from its canonical original checkpoint")
      } yield Option(new ScopedRepairAllowance(work))
      case _ => Consequence.success(Option.empty[ScopedRepairAllowance])
    }
  } yield allowance

  def operations(host: Host, definition: DefinitionBinding, evidence: EvidencePort): Vector[spec.OperationDefinition] =
    Vector(new Operation(false, host, definition, evidence), new Operation(true, host, definition, evidence))

  private final class Operation(resume: Boolean, host: Host, definition: DefinitionBinding,
    evidence: EvidencePort) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (resume)
      SmWorkflowComponent.GoalTaskServiceService.ResumeGoalTaskRepairOperation
      else SmWorkflowComponent.GoalTaskServiceService.DescribeGoalTaskRepairContinuationOperation)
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
          storage <- N.storageC(host, definition, selected)
          instances <- storage.bindInstancesC()(using context)
          current <- instances.loadC(InstanceIdentity(session))(using context).flatMap(
            _.map(Consequence.success).getOrElse(N.invalid("Task continuation Session is absent")))
          _ <- WorkflowForceClosure.requireOpenC(current)
          _ <- if (current.definition == definition && current.lifecycle == Lifecycle.Active) Consequence.unit
            else N.invalid("Task continuation requires its exact active GoalTask definition")
          payload <- _payload_c(storage, current, selected)
          _ <- if (!Set("Completed", "NoChange")(payload.state.stage)) Consequence.unit
            else N.invalid("Task continuation cannot reopen a terminal Task")
          _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, context)
          retained <- _retained(payload, _owner(selected), session, current.revision.value).fold(N.invalid(_), Consequence.success)
          requested <- input.fold(i => targetC(i.target).map(Some(_)), _ => Consequence.success(None))
          previous = requested.flatMap(target => retained.find(_._2 == target))
          result <- previous match {
            case Some((direction, target)) => input match {
              case Left(answer) =>
                if (Direction(target.asJson, answer.choice, answer.rationale, answer.participant,
                  ContextReference(answer.reference.identity, answer.reference.revision)) == direction)
                  Consequence.success(_output(target, "already-resumed", "Original admitted continuation retained; no work or checkpoint appended"))
                else N.invalid("Repeated Task continuation differs from its original admitted direction")
              case Right(_) => N.invalid("Task continuation collection requires its original direction")
            }
            case None if input.isRight && payload.state.stage != "Human" && retained.nonEmpty =>
              Consequence.success(_output(retained.head._2, "already-resumed", "Latest admitted continuation retained; no work or checkpoint appended"))
            case None => for {
              _ <- if (current.suspension.isEmpty && (eligible(payload) || eligibleScoped(payload))) Consequence.unit
                else N.invalid("Task has pending work/effects, no retained repair-trend stop, or no remaining native allowance")
              frontier <- WorkflowInstanceRecordJsonV1.encodeC(current).flatMap(s =>
                io.circe.parser.parse(s).fold(e => N.invalid(e.message), Consequence.success))
              target = Target(_owner(selected), session, payload.state.participant, current.revision.value, frontier, payload)
              result <- input match {
                case Right(_) => Consequence.success(_output(target, "decision-required",
                  if (eligibleScoped(payload)) "Separate exact Human admission is required for one scoped additional repair batch; original ten-batch policy and counts are retained"
                  else "Separate exact Human admission is required"))
                case Left(answer) => for {
                  _ <- if (requested.contains(target)) Consequence.unit else N.invalid("Task continuation target changed; describe and admit fresh Human direction")
                  reference = ContextReference(answer.reference.identity, answer.reference.revision)
                  binding <- bindingC(_owner(selected), target, answer.choice, answer.rationale, answer.participant, reference)
                  _ <- evidence.admitC(selected, reference, binding)
                  result <- if (answer.choice == "Defer") Consequence.success(_output(target, "deferred", "Human deferred; native state unchanged"))
                    else for {
                      _ <- if (host.root == payload.root && host.branch == payload.branch &&
                        host.repository == payload.state.input.repositoryIdentity) Consequence.unit
                        else N.invalid("Current host crosses the retained Task source root, branch or repository")
                      // Native read-only root/HEAD/index/status observation. This
                      // grants no source mutation, staging, work or check effect.
                      _ <- N.freshC(payload, selected)
                      direction = Direction(target.asJson, answer.choice, answer.rationale, answer.participant, reference)
                      next = payload.copy(state = payload.state.copy(stage = "Repair"), repairContinuation = Some(direction))
                      _ <- N.saveC(host, storage, current, next, selected)
                    } yield _output(target, "resumed-awaiting-advance",
                      "Same Task Repair checkpoint retained; separate ordinary Advance owns the next Repair")
                } yield result
              }
            } yield result
          }
        } yield result
      }
    })
  }
  private def _output(target: Target, outcome: String, message: String): OperationResponse =
    NativeWorkflowOperationOutput.response(V.GoalTaskRepairContinuationDescriptionResult(target.sessionId,
      target.componentInstance, outcome, message, target.asJson.noSpaces, choices, resumeOperation))
}
