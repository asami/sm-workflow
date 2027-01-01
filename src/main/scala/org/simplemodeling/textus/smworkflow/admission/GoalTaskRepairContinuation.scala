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
  * @version Dec. 15, 2026
  */
private[smworkflow] object GoalTaskRepairContinuation {
  val purpose = "goal-task-repair-continuation"
  val resumeOperation = "resumeGoalTaskRepair"
  val choices = Vector("ContinueRepair", "Defer")
  private[admission] val renewWindowChoice = "RenewRepairWindow"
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
    state.input.delegation.isEmpty && state.input.kind != "validation" &&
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
  def eligible(payload: Payload): Boolean = payload.state.input.task.nonEmpty && _failed(payload) &&
    payload.state.repairControl.stop.contains(payload.state.message) &&
    payload.state.automaticCount < payload.state.repairControl.effectiveLimit

  private def _scoped_stop(payload: Payload): Boolean = payload.state.input.task.nonEmpty && _failed(payload) && {
    val state = payload.state
    state.message == StandaloneFixExecution.exhaustedRepairMessage && state.repairControl.stop.isEmpty &&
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

  /** A review stop has a complete matching successful check batch and the
    * actual blocking review on the same candidate. It is separate from the
    * legacy selected-check failure contract above. */
  private def _review_stop(payload: Payload): Boolean = {
    val s = payload.state
    s.input.delegation.isEmpty && s.input.kind != "validation" &&
      s.stage == "Human" && s.pendingCheck.isEmpty && s.commit.isEmpty && s.commitExecution.isEmpty &&
      s.commitReconciliation.isEmpty && payload.supersededWork.isEmpty && payload.hygiene.isEmpty && payload.records.isEmpty &&
      s.repairControl.policy == GoalPhaseRuntimeRepairControl.version &&
      s.repairControl.selectedLimit == s.input.repairLimit &&
      s.candidate.exists(StandaloneFixExecution.validCandidate) && s.priorReviewCandidate == s.candidate &&
      s.reviewReference.exists(r => _exact(r.identity) && _exact(r.revision)) &&
      s.priorReview.exists(r => r.outcome == "repair" && r.findings.nonEmpty && r.findings == s.findings) &&
      s.selected.nonEmpty && s.receipts.size == s.selected.size &&
      s.receipts.zip(s.selected).forall((receipt, check) =>
        receipt.identity == check.identity && RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.repositoryCheck)) &&
      s.repairControl.stop.isEmpty && s.automaticCount >= 0 && s.ordinaryCount >= 0 &&
      s.ordinaryCount <= s.automaticCount && s.generation < Long.MaxValue
  }

  // The last retained renewal supplies the next cumulative limit. Legacy
  // one-batch admission remains a separate direction and is never upgraded.
  private def _window_limit(payload: Payload, depth: Int = 0): Option[Int] = {
    if (depth >= 64) None
    else payload.repairContinuation match {
      case Some(direction) if direction.choice == renewWindowChoice =>
        direction.target.as[Target].toOption.filter(t => t.asJson == direction.target &&
          direction.participant == t.participant && _exact(direction.rationale) &&
          _exact(direction.reference.identity) && _exact(direction.reference.revision) &&
          _window_stop(t.business, depth + 1)).flatMap { target =>
          val s = target.business.state
          WorkflowDevelopmentController.renewedRepairLimitC(s.automaticCount, s.ordinaryCount,
            s.automaticCount, s.repairControl.effectiveLimit).toOption
        }
      case Some(direction) if direction.choice == choices.head =>
        direction.target.as[Target].toOption.filter(t => t.asJson == direction.target &&
          direction.participant == t.participant && _exact(direction.rationale) &&
          _exact(direction.reference.identity) && _exact(direction.reference.revision)).flatMap { target =>
          if (eligibleScoped(target.business)) Some(target.business.state.automaticCount + 1)
          else if (eligible(target.business)) Some(payload.state.repairControl.effectiveLimit)
          else None
        }
      case _ => Some(payload.state.repairControl.effectiveLimit)
    }
  }

  private def _window_stop(payload: Payload, depth: Int = 0): Boolean = {
    val state = payload.state
    val failure = (_failed(payload) && state.message == StandaloneFixExecution.exhaustedRepairMessage &&
      state.repairControl.stop.isEmpty && state.candidate.exists(StandaloneFixExecution.validCandidate)) || _review_stop(payload)
    failure && _window_limit(payload, depth).exists(limit =>
      WorkflowDevelopmentController.renewedRepairLimitC(state.automaticCount, state.ordinaryCount,
        limit, state.repairControl.effectiveLimit).isSuccess)
  }
  private[admission] def standaloneEligible(payload: Payload): Boolean = payload != null &&
    payload.state.input.task.isEmpty && payload.state.input.delegation.isEmpty && _window_stop(payload)

  def choicesFor(target: Target): Vector[String] =
    if (target.business.state.input.task.isEmpty && _window_stop(target.business)) Vector(renewWindowChoice, "Defer")
    else if (target.business.state.input.task.isEmpty) Vector.empty
    else if (_window_stop(target.business) && eligibleScoped(target.business)) Vector("ContinueRepair", renewWindowChoice, "Defer")
    else if (_window_stop(target.business)) Vector(renewWindowChoice, "Defer")
    else if (eligible(target.business) || eligibleScoped(target.business)) choices else Vector.empty

  // Route selection only. Canonical source/current/direction validation below
  // is still required before the native completion owner can obtain allowance.
  def hasScopedDirection(payload: Payload): Boolean = payload.repairContinuation.exists(direction =>
    (direction.choice == choices.head && decodeTarget(direction.target).exists(target => eligibleScoped(target.business))) ||
      (direction.choice == renewWindowChoice && _window_limit(payload).exists(payload.state.automaticCount < _)))

  private def _decode_target(value: Json): Either[String, Target] = for {
    target <- value.as[Target].left.map(_.message)
    _ <- Either.cond(target.asJson == value &&
      Vector(target.componentInstance, target.sessionId, target.participant).forall(_exact) &&
      target.frontierRevision > 0 && target.frontier.isObject &&
      target.participant == target.business.state.participant &&
      (eligible(target.business) || _scoped_stop(target.business) || _window_stop(target.business)),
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
              !((direction.choice == choices.head && (eligible(previous.business) || _scoped_stop(previous.business))) ||
                (direction.choice == renewWindowChoice && _window_stop(previous.business))) ||
              (direction.choice == choices.head && _scoped_stop(previous.business) && (collected.exists(entry => entry._1.choice == choices.head && _scoped_stop(entry._2.business)) ||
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
    _ <- _ancestry(target, if (_window_stop(target.business)) 64 else target.business.state.repairControl.effectiveLimit - 1)
  } yield target

  private def _retained(payload: Payload, owner: String, session: String, revision: Long): Either[String, Vector[(Direction, Target)]] = {
    // The current payload need not itself be Human. Its latest original target
    // and all older targets must still be canonical eligible stops.
    val current = Target(owner, session, payload.state.participant, revision, Json.obj(), payload)
    _ancestry(current, if (payload.repairContinuation.exists(_.choice == renewWindowChoice)) 64
      else payload.state.repairControl.effectiveLimit, scopedTarget = false)
  }
  private[admission] def retainedC(payload: Payload, owner: String, session: String, revision: Long)
      : Either[String, Vector[(Direction, Target)]] = _retained(payload, owner, session, revision)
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

  private[smworkflow] def standaloneBindingC(owner: String, target: Target, choice: String,
    rationale: String, participant: String, reference: ContextReference): Consequence[Json] = for {
    _ <- if (standaloneEligible(target.business) && Set(renewWindowChoice, "Defer")(choice)) Consequence.unit
      else N.invalid("Standalone renewal requires its exact exhausted finite window")
    base <- bindingC(owner, target, choice, rationale, participant, reference)
    binding <- base.hcursor.get[Json]("goalTaskRepairContinuation").fold(e => N.invalid(e.message), Consequence.success)
  } yield Json.obj("componentInstance" -> owner.asJson, "standaloneFixRepairContinuation" -> binding)

  private[smworkflow] def selectStandaloneBinding(value: Json): Either[String, Json] = for {
    owner <- value.hcursor.get[String]("componentInstance").left.map(_.message)
    raw <- value.hcursor.downField("standaloneFixRepairContinuation").get[Json]("target").left.map(_.message)
    target <- decodeTarget(raw)
    answer = value.hcursor.downField("standaloneFixRepairContinuation").downField("answer")
    choice <- answer.get[String]("choice").left.map(_.message)
    rationale <- answer.get[String]("rationale").left.map(_.message)
    participant <- answer.get[String]("participant").left.map(_.message)
    identity <- answer.downField("reference").get[String]("identity").left.map(_.message)
    revision <- answer.downField("reference").get[String]("revision").left.map(_.message)
    selected <- standaloneBindingC(owner, target, choice, rationale, participant, ContextReference(identity, revision))
      .toOption.toRight("Invalid standalone repair renewal")
    _ <- Either.cond(selected == value, (), "Standalone renewal evidence has unsupported fields or a foreign source")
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

  private[admission] def scopedBasis(payload: Payload, owner: String, session: String, revision: Long)
      : Either[String, Option[BoundedWorkRepairAllowance.Basis]] =
    _retained(payload, owner, session, revision).map(_.headOption.collect {
      case (direction, target) if direction.choice == choices.head && eligibleScoped(target.business) =>
        BoundedWorkRepairAllowance.Basis(target.frontierRevision, target.business,
          target.business.copy(state = target.business.state.copy(stage = "Repair"), repairContinuation = Some(direction)))
    })

  /** Verify the retained native admission for a window before using its limit.
    * This is not a Human evidence admission and does not issue or save work.
    * The caller must also authenticate the current work/checkpoint separately.
    */
  private[admission] def retainedWindowLimitC(storage: WorkflowComponentStorage, current: InstanceRecord,
    payload: Payload, owner: String, core: ActionCall.Core,
    run: BoundedWorkNativeRun = GoalTaskNativeRun): Consequence[Int] = for {
    direction <- payload.repairContinuation.filter(_.choice == renewWindowChoice)
      .fold(N.invalid[Direction]("Task has no retained window renewal"))(Consequence.success)
    target <- _decode_target(direction.target).fold(N.invalid(_), Consequence.success)
    _ <- if (_window_stop(target.business) && target.componentInstance == owner &&
      target.sessionId == current.identity.value && direction.participant == target.participant &&
      _exact(direction.rationale) && _exact(direction.reference.identity) && _exact(direction.reference.revision) &&
      payload.state.participant == target.participant && payload.state.input == target.business.state.input &&
      payload.root == target.business.root && payload.branch == target.business.branch &&
      target.frontierRevision < current.revision.value) Consequence.unit
      else N.invalid("Task renewal crosses its owner, Session, request or original stop")
    catalog <- WorkflowInstanceRecordJsonV1.catalogC(Vector(current.definition))
    frontier <- WorkflowInstanceRecordJsonV1.decodeC(target.frontier.noSpaces, catalog)
    _ <- if (frontier.identity == current.identity && frontier.definition == current.definition &&
      frontier.revision.value == target.frontierRevision &&
      frontier.history == current.history.take(frontier.history.size)) Consequence.unit
      else N.invalid("Task renewal crosses its retained native frontier")
    original <- run.loadPayloadC(storage, target.sessionId, target.frontierRevision, core)
    admitted <- run.loadPayloadC(storage, target.sessionId, target.frontierRevision + 1L, core)
    expected = original.copy(state = original.state.copy(stage = "Repair"), repairContinuation = Some(direction))
    _ <- if (original.asJson == target.business.asJson && admitted.asJson == expected.asJson)
      Consequence.unit else N.invalid("Task renewal has no exact native admission checkpoint")
    _ <- if (original.repairContinuation.exists(_.choice == renewWindowChoice))
      retainedWindowLimitC(storage, frontier, original, owner, core, run).map(_ => ())
      else Consequence.unit
    previousLimit <- _window_limit(original).fold(N.invalid[Int]("Task renewal has invalid window ancestry"))(Consequence.success)
    limit <- WorkflowDevelopmentController.renewedRepairLimitC(original.state.automaticCount,
      original.state.ordinaryCount, previousLimit,
      original.state.repairControl.effectiveLimit)
    _ <- if (payload.state.automaticCount >= original.state.automaticCount &&
      payload.state.automaticCount <= limit && payload.state.ordinaryCount >= original.state.ordinaryCount &&
      payload.state.ordinaryCount <= payload.state.automaticCount) Consequence.unit
      else N.invalid("Task renewal crosses its cumulative repair window")
  } yield limit

  def completionAllowanceC(storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core, work: StandaloneFixExecution.Work): Consequence[Option[BoundedWorkRepairAllowance.Allowance]] =
    BoundedWorkRepairAllowance.completionC(N, storage, current, core, work)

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
          _ <- if (payload.state.input.task.nonEmpty && payload.state.input.delegation.isEmpty) Consequence.unit
            else N.invalid("GoalTask continuation requires its own Task")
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
              _ <- if (current.suspension.isEmpty && (eligible(payload) || eligibleScoped(payload) || _window_stop(payload))) Consequence.unit
                else N.invalid("Task has pending work/effects, no retained repair-trend stop, or no remaining native allowance")
              frontier <- WorkflowInstanceRecordJsonV1.encodeC(current).flatMap(s =>
                io.circe.parser.parse(s).fold(e => N.invalid(e.message), Consequence.success))
              target = Target(_owner(selected), session, payload.state.participant, current.revision.value, frontier, payload)
              result <- input match {
                case Right(_) => Consequence.success(_output(target, "decision-required",
                  if (_window_stop(payload)) "Separate exact Human admission is required to renew the finite repair window; original history and counts are retained"
                  else if (eligibleScoped(payload)) "Separate exact Human admission is required for one scoped additional repair batch; original ten-batch policy and counts are retained"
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
      target.componentInstance, outcome, message, target.asJson.noSpaces, choicesFor(target), resumeOperation))
}
