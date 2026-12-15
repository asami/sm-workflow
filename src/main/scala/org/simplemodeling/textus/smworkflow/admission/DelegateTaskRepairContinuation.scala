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

/** Human continuations of actual retained validation stops. The normal native
  * checkpoint transaction owns persistence; ordinary Advance owns all work.
  * @since   Nov.  5, 2026
  *  version Nov. 20, 2026
  * @version Dec. 15, 2026
  */
private[smworkflow] object DelegateTaskRepairContinuation {
  val purpose = "delegate-task-repair-continuation"
  val resumeOperation = "resumeDelegateTaskRepair"
  val choices = Vector("ContinueRepair", "Defer")
  private val _continue_one = "ContinueOneRepair"
  private val _continue_test_only = "ContinueOneTestOnlyRepair"
  private[admission] val renewWindowChoice = "RenewRepairWindow"
  enum Source {
    case RecordedIncomplete, ExhaustedBudget, SuccessorTestOnly, WindowExhausted
  }
  private given Encoder[Source] = Encoder.encodeString.contramap {
    case Source.RecordedIncomplete => "recorded-incomplete.v1"
    case Source.ExhaustedBudget => "exhausted-budget.v1"
    case Source.SuccessorTestOnly => "successor-test-only.v1"
    case Source.WindowExhausted => "window-exhausted.v1"
  }
  private given Decoder[Source] = Decoder.decodeString.emap {
    case "recorded-incomplete.v1" => Right(Source.RecordedIncomplete)
    case "exhausted-budget.v1" => Right(Source.ExhaustedBudget)
    case "successor-test-only.v1" => Right(Source.SuccessorTestOnly)
    case "window-exhausted.v1" => Right(Source.WindowExhausted)
    case _ => Left("Unsupported Task repair continuation source")
  }
  final case class Target(componentInstance: String, sessionId: String, participant: String,
    frontierRevision: Long, frontier: Json, business: Payload, source: Option[Source] = None)
  def choicesFor(target: Target): Vector[String] = target.source match {
    case Some(Source.RecordedIncomplete) => Vector("RepairBeforeRetry", "Defer")
    case Some(Source.ExhaustedBudget) => if (_window_stop(target.business, metadata = true))
      Vector(_continue_one, renewWindowChoice, "Defer") else Vector(_continue_one, "Defer")
    case Some(Source.SuccessorTestOnly) => if (_window_stop(target.business, metadata = true))
      Vector(_continue_test_only, renewWindowChoice, "Defer") else Vector(_continue_test_only, "Defer")
    case Some(Source.WindowExhausted) => Vector(renewWindowChoice, "Defer")
    case None => choices
  }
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
    "frontier" -> target.frontier, "business" -> target.business.asJson).mapObject(fields =>
      target.source.fold(fields)(source => fields.add("source", source.asJson))))
  given Decoder[Target] = Decoder.instance(cursor => for {
    owner <- cursor.get[String]("componentInstance")
    session <- cursor.get[String]("sessionId")
    participant <- cursor.get[String]("participant")
    revision <- cursor.get[Long]("frontierRevision")
    frontier <- cursor.get[Json]("frontier")
    business <- cursor.get[Payload]("business")
    source <- cursor.get[Option[Source]]("source")
  } yield Target(owner, session, participant, revision, frontier, business, source))
  trait EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: Json): Consequence[Unit]
  }
  private def _exact(value: String): Boolean = GoalPhaseRuntimeRepairControl.exact(value)

  def eligible(payload: Payload): Boolean =
    _eligible(payload, metadata = false) || _incomplete_eligible(payload, metadata = false) ||
      _exhausted(payload, metadata = false) || _successor_test_only(payload, metadata = false) ||
      _window_stop(payload, metadata = false)

  private def _scoped(source: Source): Boolean =
    Set(Source.ExhaustedBudget, Source.SuccessorTestOnly)(source)

  // Only the first completed scoped repair may lead to this separate direction.
  // Describe and resume keep both the first approval and the later failed check.
  private def _successor_test_only(payload: Payload, metadata: Boolean): Boolean = {
    val state = payload.state
    val limit = state.repairControl.effectiveLimit
    _formal_failure(payload, metadata) && limit > 0 &&
      state.automaticCount.toLong == limit.toLong + 1L &&
      state.message == state.repairControl.stop.getOrElse(S.exhaustedRepairMessage) &&
      state.selected(state.receipts.size - 1).kind == WorkflowSbtValidation.Kind.TestOnly &&
      state.candidate.exists(S.validCandidate) &&
      payload.delegateRepairContinuation.filter(_.choice == _continue_one).exists { direction =>
        direction.target.as[Target].toOption.exists { prior =>
          val original = prior.business.state
          prior.source.contains(Source.ExhaustedBudget) &&
            original.generation + 1L == state.generation && original.automaticCount == limit &&
            original.ordinaryCount <= state.ordinaryCount &&
            state.semanticReference.exists(ref => !original.semanticReference.contains(ref))
        }
      }
  }

  private def _exhausted(payload: Payload, metadata: Boolean): Boolean = {
    val state = payload.state
    val control = state.repairControl
    _formal_failure(payload, metadata) && control.effectiveLimit > 0 &&
      state.automaticCount == control.effectiveLimit &&
      state.message == control.stop.getOrElse(S.exhaustedRepairMessage) &&
      state.candidate.exists(S.validCandidate)
  }

  private def _incomplete_eligible(payload: Payload, metadata: Boolean): Boolean = {
    val state = payload.state
    val control = state.repairControl
    val ended = if (!metadata) S.validationRecoveryIndexC(state).isSuccess
    else state.receipts.nonEmpty && state.receipts.size <= state.selected.size &&
      state.receipts.dropRight(1).zip(state.selected).forall((receipt, check) =>
        _terminal_receipt(receipt, check, passed = true, metadata = true)) && {
        val receipt = state.receipts.last
        val check = state.selected(state.receipts.size - 1)
        receipt.identity == check.identity && Set(WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Kind.TestOnly)(check.kind) &&
          receipt.sbt.exists(facts => facts.kind == check.kind && facts.outcome == WorkflowSbtValidation.Outcome.Incomplete) &&
          (receipt.externalCapture match {
            case Some(reference) => WorkflowSbtCapture.externalReferenceValid(reference) && reference.exitCode.isEmpty &&
              Set("output-limit-exceeded", "timed-out", "cancelled", "artifact-limit-exceeded")(reference.termination)
            // The prefix was checked as metadata above. Only the final inline
            // process is projected here; no external receipt is called loaded.
            case None => S.validationRecoveryIndexC(state.copy(selected = Vector(check), receipts = Vector(receipt))).isSuccess
          })
      }
    state.input.task.nonEmpty && state.input.delegation.exists(_.role == "destination") && state.input.kind != "validation" &&
      state.stage == "Wait" && state.pendingCheck.isEmpty && state.candidate.nonEmpty && ended &&
      state.commit.isEmpty && state.commitExecution.isEmpty && state.commitReconciliation.isEmpty &&
      payload.supersededWork.isEmpty && payload.hygiene.isEmpty && payload.records.isEmpty &&
      payload.validationCaptureReservation.forall(reservation => state.receipts.lastOption.exists(receipt =>
        receipt.externalCapture.exists(reference => reference.association == reservation.association &&
          reference.workspace == reservation.workspace && reference.path == reservation.path))) &&
      control.policy == GoalPhaseRuntimeRepairControl.version && control.selectedLimit == state.input.repairLimit &&
      state.automaticCount >= 0 && state.ordinaryCount >= 0 && state.ordinaryCount < Int.MaxValue &&
      state.automaticCount < control.effectiveLimit && state.generation < Long.MaxValue
  }

  private def _capture_bound(target: Target): Boolean = target.business.state.receipts.forall(receipt =>
    receipt.externalCapture.forall { reference =>
      val association = reference.association
      association.component == target.componentInstance && association.session == target.sessionId &&
        association.participant == target.participant && association.root == target.business.root &&
        association.branch == target.business.branch && association.intentRevision <= target.frontierRevision &&
        target.business.state.selected.exists(check => check.identity == association.check &&
          check.ordinal == association.ordinal && receipt.identity == check.identity) &&
        target.business.state.candidate.exists(candidate => candidate.head == association.baseHead &&
          candidate.tree == association.candidateTree)
    })

  /** A decoded external reference describes a retained observation; the native
    * loader must reopen its actual File before executable eligibility applies.
    */
  private def _terminal_receipt(receipt: RepositorySyncNativeMergeValidation.Receipt,
    check: GoalPhaseNativeValidation.Check, passed: Boolean, metadata: Boolean): Boolean = {
    if (receipt.native.nonEmpty) return receipt.identity == check.identity && check.native.nonEmpty &&
      receipt.native.exists(observation => observation.request == check.native.get &&
        (observation.process.termination match {
          case org.goldenport.cncf.processexecution.ProcessExecutionTermination.Exited(code) => if (passed) code == 0 else code != 0
          case _ => false
        }) && observation.attempt.verdict == (if (passed) WorkflowValidation.Verdict.Passed else WorkflowValidation.Verdict.Failed))
    val terminal = if (metadata && receipt.externalCapture.nonEmpty) receipt.externalCapture.exists(reference =>
      WorkflowSbtCapture.externalReferenceValid(reference) && reference.termination == "exited" &&
        (if (passed) reference.exitCode.contains(0) else reference.exitCode.exists(_ != 0)))
      else receipt.termination == "exited" &&
        (if (passed) receipt.exitCode.contains(0) else receipt.exitCode.exists(_ != 0)) &&
        (receipt.externalCapture.isEmpty || RepositorySyncNativeMergeValidation.storedProductOutputValid(receipt))
    terminal && receipt.identity == check.identity && receipt.sbt.exists(facts => facts.kind == check.kind &&
      facts.outcome == (if (passed) WorkflowSbtValidation.Outcome.Succeeded else WorkflowSbtValidation.Outcome.Failed))
  }

  private def _eligible(payload: Payload, metadata: Boolean): Boolean =
    _formal_failure(payload, metadata) && payload.state.repairControl.stop.contains(payload.state.message) &&
      payload.state.automaticCount < payload.state.repairControl.effectiveLimit

  private def _formal_failure(payload: Payload, metadata: Boolean): Boolean = {
    val state = payload.state
    val control = state.repairControl
    state.input.task.nonEmpty && state.input.delegation.exists(_.role == "destination") && state.input.kind != "validation" &&
      state.stage == "Human" && state.pendingCheck.isEmpty && state.commit.isEmpty && state.commitExecution.isEmpty &&
      state.commitReconciliation.isEmpty && payload.supersededWork.isEmpty && payload.hygiene.isEmpty && payload.records.isEmpty &&
      control.policy == GoalPhaseRuntimeRepairControl.version && control.selectedLimit == state.input.repairLimit &&
      state.candidate.nonEmpty && state.receipts.nonEmpty &&
      state.receipts.size <= state.selected.size && state.receipts.zip(state.selected).forall((receipt, check) => receipt.identity == check.identity) &&
      state.receipts.dropRight(1).zip(state.selected).forall((receipt, check) =>
        _terminal_receipt(receipt, check, passed = true, metadata = metadata)) &&
      _terminal_receipt(state.receipts.last, state.selected(state.receipts.size - 1), passed = false, metadata = metadata) &&
      control.observations.lastOption.exists(observation => observation.scope == state.input.requestIdentity &&
        observation.reference == state.input.requestIdentity + ":generation:" + state.generation + ":" + state.receipts.last.identity) &&
      state.automaticCount >= 0 && state.ordinaryCount >= 0 && state.ordinaryCount < Int.MaxValue &&
      state.generation < Long.MaxValue
  }

  private def _review_stop(payload: Payload, metadata: Boolean): Boolean = {
    val s = payload.state
    s.input.task.nonEmpty && s.input.delegation.exists(_.role == "destination") && s.input.kind != "validation" &&
      s.stage == "Human" && s.pendingCheck.isEmpty && s.commit.isEmpty && s.commitExecution.isEmpty &&
      s.commitReconciliation.isEmpty && payload.supersededWork.isEmpty && payload.hygiene.isEmpty && payload.records.isEmpty &&
      s.repairControl.policy == GoalPhaseRuntimeRepairControl.version && s.repairControl.selectedLimit == s.input.repairLimit &&
      s.candidate.exists(S.validCandidate) && s.priorReviewCandidate == s.candidate &&
      s.reviewReference.exists(r => _exact(r.identity) && _exact(r.revision)) &&
      s.priorReview.exists(r => r.outcome == "repair" && r.findings.nonEmpty && r.findings == s.findings) &&
      s.selected.nonEmpty && s.receipts.size == s.selected.size && s.receipts.zip(s.selected).forall((receipt, check) =>
        _terminal_receipt(receipt, check, passed = true, metadata = metadata)) &&
      s.repairControl.stop.isEmpty && s.generation < Long.MaxValue
  }

  private def _window_limit(payload: Payload, depth: Int = 0): Option[Int] = {
    if (depth >= 64) None else payload.delegateRepairContinuation match {
      case Some(direction) if direction.choice == renewWindowChoice =>
        direction.target.as[Target].toOption.filter(t => t.asJson == direction.target &&
          direction.participant == t.participant && _exact(direction.rationale) &&
          _exact(direction.reference.identity) && _exact(direction.reference.revision) &&
          _window_stop(t.business, metadata = true, depth = depth + 1)).flatMap { target =>
          val s = target.business.state
          WorkflowDevelopmentController.renewedRepairLimitC(s.automaticCount, s.ordinaryCount,
            s.automaticCount, s.repairControl.effectiveLimit).toOption
        }
      case Some(direction) if Set(_continue_one, _continue_test_only)(direction.choice) =>
        direction.target.as[Target].toOption.filter(t => t.asJson == direction.target &&
          direction.participant == t.participant && _exact(direction.rationale) &&
          _exact(direction.reference.identity) && _exact(direction.reference.revision) &&
          ((direction.choice == _continue_one && t.source.contains(Source.ExhaustedBudget) && _exhausted(t.business, metadata = true)) ||
            (direction.choice == _continue_test_only && t.source.contains(Source.SuccessorTestOnly) && _successor_test_only(t.business, metadata = true))))
          .map(_.business.state.automaticCount + 1)
      case Some(direction) if Set("ContinueRepair", "RepairBeforeRetry")(direction.choice) =>
        direction.target.as[Target].toOption.filter(t => t.asJson == direction.target &&
          direction.participant == t.participant && _exact(direction.rationale) &&
          _exact(direction.reference.identity) && _exact(direction.reference.revision) &&
          (_eligible(t.business, metadata = true) || _incomplete_eligible(t.business, metadata = true)))
          .map(_ => payload.state.repairControl.effectiveLimit)
      case None => Some(payload.state.repairControl.effectiveLimit)
      case _ => None
    }
  }

  private def _window_stop(payload: Payload, metadata: Boolean, depth: Int = 0): Boolean = {
    val s = payload.state
    val failure = _formal_failure(payload, metadata) &&
      s.message == s.repairControl.stop.getOrElse(S.exhaustedRepairMessage) && s.candidate.exists(S.validCandidate)
    (failure || _review_stop(payload, metadata)) && _window_limit(payload, depth).exists(limit =>
      WorkflowDevelopmentController.renewedRepairLimitC(s.automaticCount, s.ordinaryCount,
        limit, s.repairControl.effectiveLimit).isSuccess)
  }
  private[admission] def windowLimit(payload: Payload): Option[Int] =
    payload.delegateRepairContinuation.filter(_.choice == renewWindowChoice).flatMap(_ => _window_limit(payload))

  private def _decode_target(value: Json): Either[String, Target] = for {
    target <- value.as[Target].left.map(_.message)
    _ <- Either.cond(target.asJson == value &&
      Vector(target.componentInstance, target.sessionId, target.participant).forall(_exact) &&
      target.frontierRevision > 0 && target.frontier.isObject &&
      target.participant == target.business.state.participant && (target.source match {
        case None => _eligible(target.business, metadata = true)
        case Some(Source.RecordedIncomplete) => _incomplete_eligible(target.business, metadata = true) && _capture_bound(target)
        case Some(Source.ExhaustedBudget) => _exhausted(target.business, metadata = true) && _capture_bound(target)
        case Some(Source.SuccessorTestOnly) => _successor_test_only(target.business, metadata = true) && _capture_bound(target)
        case Some(Source.WindowExhausted) => _window_stop(target.business, metadata = true) && _capture_bound(target)
      }), (), "Task continuation target is incomplete, unsupported or not an eligible retained stop")
  } yield target

  // Each exact pre-resume business already contains the previous direction.
  // Decode this native ancestry once at the boundary, with the native allowance
  // as its finite bound; no second episode store or reconstructed target is used.
  private def _ancestry(target: Target, limit: Int): Either[String, Vector[(Direction, Target)]] = {
    @scala.annotation.tailrec
    def _walk_(current: Target, remaining: Int, collected: Vector[(Direction, Target)]): Either[String, Vector[(Direction, Target)]] =
      current.business.delegateRepairContinuation match {
        case None => Right(collected)
        case Some(direction) if remaining <= 0 => Left("Task continuation ancestry exceeds its native repair limit")
        case Some(direction) => _decode_target(direction.target) match {
          case Left(error) => Left(error)
          case Right(previous) =>
            if (previous.componentInstance != target.componentInstance || previous.sessionId != target.sessionId ||
              previous.participant != target.participant || previous.business.state.input != target.business.state.input ||
              previous.frontierRevision >= current.frontierRevision || !choicesFor(previous).contains(direction.choice) || direction.choice == "Defer" ||
              (direction.choice == _continue_one && (target.source.contains(Source.ExhaustedBudget) ||
                collected.exists(_._1.choice == _continue_one))) ||
              (direction.choice == _continue_test_only && (target.source.contains(Source.SuccessorTestOnly) ||
                collected.exists(_._1.choice == _continue_test_only))) ||
              (collected.exists(pair => pair._1.reference == direction.reference &&
                (previous.source.contains(Source.SuccessorTestOnly) || pair._2.source.contains(Source.SuccessorTestOnly) ||
                  direction.choice == renewWindowChoice || pair._1.choice == renewWindowChoice))) ||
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
    extra = if (target.source.contains(Source.SuccessorTestOnly)) 1 else 0
    _ <- _ancestry(target, if (_window_stop(target.business, metadata = true)) 64
      else target.business.state.repairControl.effectiveLimit - 1 + extra)
  } yield target

  private def _retained(payload: Payload, owner: String, session: String, revision: Long): Either[String, Vector[(Direction, Target)]] = {
    // The current payload need not itself be Human. Its latest original target
    // and all older targets must still be canonical eligible stops.
    val current = Target(owner, session, payload.state.participant, revision, Json.obj(), payload)
    val limit = payload.state.repairControl.effectiveLimit
    _ancestry(current, if (payload.delegateRepairContinuation.exists(_.choice == renewWindowChoice)) 64
      else if (payload.state.automaticCount > limit) limit + 1 else limit)
  }
  def hasScopedDirection(payload: Payload): Boolean = {
    val count = payload.state.automaticCount.toLong
    val limit = payload.state.repairControl.effectiveLimit.toLong
    payload.delegateRepairContinuation.exists(direction =>
      (count == limit && direction.choice == _continue_one) ||
        (count == limit + 1L && direction.choice == _continue_test_only))
  }

  private[admission] def scopedBasis(payload: Payload, owner: String, session: String, revision: Long)
      : Either[String, Option[BoundedWorkRepairAllowance.Basis]] =
    _retained(payload, owner, session, revision).map(_.headOption.collect {
      case (direction, target) if target.source.exists(_scoped) =>
        BoundedWorkRepairAllowance.Basis(target.frontierRevision, target.business,
          _resumed(target, direction))
    })

  private def _resumed(target: Target, direction: Direction): Payload = {
    val payload = target.business
    val next = payload.copy(state = payload.state.copy(stage = "Repair"), delegateRepairContinuation = Some(direction))
    if (target.source.contains(Source.RecordedIncomplete))
      next.copy(validationRecovery = None, validationCaptureReservation = None)
    else next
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
      "delegateTaskRepairContinuation" -> Json.obj("target" -> target.asJson,
        "answer" -> Json.obj("source" -> "Human".asJson, "choice" -> choice.asJson, "rationale" -> rationale.asJson,
          "participant" -> participant.asJson, "reference" -> Json.obj("identity" -> reference.identity.asJson,
            "revision" -> reference.revision.asJson)))))

  def selectBinding(value: Json): Either[String, Json] = for {
    owner <- value.hcursor.get[String]("componentInstance").left.map(_.message)
    raw <- value.hcursor.downField("delegateTaskRepairContinuation").get[Json]("target").left.map(_.message)
    target <- decodeTarget(raw)
    answer = value.hcursor.downField("delegateTaskRepairContinuation").downField("answer")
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

  /** Authenticate every retained direction through its actual native admission
    * checkpoint before using a cumulative allowance. */
  private def _verify_window_ancestry_c(storage: WorkflowComponentStorage, current: InstanceRecord,
    payload: Payload, owner: String, core: ActionCall.Core, depth: Int): Consequence[Unit] = {
    if (depth >= 64) N.invalid("Delegate renewal ancestry exceeds its finite bound")
    else payload.delegateRepairContinuation match {
      case None => Consequence.unit
      case Some(direction) => for {
        target <- _decode_target(direction.target).fold(N.invalid(_), Consequence.success)
        _ <- if (target.componentInstance == owner && target.sessionId == current.identity.value &&
          target.participant == payload.state.participant && target.business.state.input == payload.state.input &&
          target.business.root == payload.root && target.business.branch == payload.branch &&
          target.frontierRevision < current.revision.value && choicesFor(target).contains(direction.choice) &&
          direction.choice != "Defer" && direction.participant == target.participant &&
          _exact(direction.rationale) && _exact(direction.reference.identity) && _exact(direction.reference.revision))
          Consequence.unit else N.invalid("Delegate renewal crosses its owner, Session or admitted direction")
        catalog <- WorkflowInstanceRecordJsonV1.catalogC(Vector(current.definition))
        frontier <- WorkflowInstanceRecordJsonV1.decodeC(target.frontier.noSpaces, catalog)
        _ <- if (frontier.identity == current.identity && frontier.definition == current.definition &&
          frontier.revision.value == target.frontierRevision && frontier.history == current.history.take(frontier.history.size))
          Consequence.unit else N.invalid("Delegate renewal crosses its native frontier")
        original <- N.loadPayloadC(storage, target.sessionId, target.frontierRevision, core)
        admitted <- N.loadPayloadC(storage, target.sessionId, target.frontierRevision + 1L, core)
        _ <- if (original.asJson == target.business.asJson && admitted.asJson == _resumed(target, direction).asJson)
          Consequence.unit else N.invalid("Delegate renewal has no exact native admission checkpoint")
        _ <- _verify_window_ancestry_c(storage, frontier, original, owner, core, depth + 1)
      } yield ()
    }
  }

  private[admission] def retainedWindowLimitC(storage: WorkflowComponentStorage, current: InstanceRecord,
    payload: Payload, owner: String, core: ActionCall.Core): Consequence[Int] = for {
    direction <- payload.delegateRepairContinuation.filter(_.choice == renewWindowChoice)
      .fold(N.invalid[Direction]("Delegate has no retained window renewal"))(Consequence.success)
    target <- _decode_target(direction.target).fold(N.invalid(_), Consequence.success)
    _ <- if (_window_stop(target.business, metadata = true)) Consequence.unit
      else N.invalid("Delegate renewal does not bind an exhausted window")
    _ <- _retained(payload, owner, current.identity.value, current.revision.value).fold(N.invalid(_), _ => Consequence.unit)
    _ <- _verify_window_ancestry_c(storage, current, payload, owner, core, 0)
    limit <- _window_limit(payload).fold(N.invalid[Int]("Delegate renewal has invalid window ancestry"))(Consequence.success)
    _ <- if (payload.state.automaticCount >= target.business.state.automaticCount && payload.state.automaticCount <= limit &&
      payload.state.ordinaryCount >= target.business.state.ordinaryCount && payload.state.ordinaryCount <= payload.state.automaticCount)
      Consequence.unit else N.invalid("Delegate renewal crosses its cumulative repair window")
  } yield limit

  def operations(host: Host, definition: DefinitionBinding, evidence: EvidencePort): Vector[spec.OperationDefinition] =
    Vector(new Operation(false, host, definition, evidence), new Operation(true, host, definition, evidence))

  private final class Operation(resume: Boolean, host: Host, definition: DefinitionBinding,
    evidence: EvidencePort) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (resume)
      SmWorkflowComponent.DelegateTaskServiceService.ResumeDelegateTaskRepairOperation
      else SmWorkflowComponent.DelegateTaskServiceService.DescribeDelegateTaskRepairContinuationOperation)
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
            else N.invalid("Task continuation requires its exact active DelegateTask definition")
          payload <- _payload_c(storage, current, selected)
          _ <- if (!Set("Completed", "NoChange")(payload.state.stage)) Consequence.unit
            else N.invalid("Task continuation cannot reopen a terminal Task")
          _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, context)
          retained <- _retained(payload, _owner(selected), session, current.revision.value).fold(N.invalid(_), Consequence.success)
          requested <- input.fold(i => targetC(i.target).map(Some(_)), _ => Consequence.success(None))
          previous = requested.flatMap(target => retained.find(_._2.asJson == target.asJson))
          result <- previous match {
            case Some((direction, target)) => input match {
              case Left(answer) =>
                if (Direction(target.asJson, answer.choice, answer.rationale, answer.participant,
                  ContextReference(answer.reference.identity, answer.reference.revision)) == direction)
                  Consequence.success(_output(target, "already-resumed", "Original admitted continuation retained; no work or checkpoint appended"))
                else N.invalid("Repeated Task continuation differs from its original admitted direction")
              case Right(_) => N.invalid("Task continuation collection requires its original direction")
            }
            case None if input.isRight && payload.state.stage != "Human" && retained.nonEmpty &&
                !(current.suspension.isEmpty && _incomplete_eligible(payload, metadata = false)) =>
              Consequence.success(_output(retained.head._2, "already-resumed", "Latest admitted continuation retained; no work or checkpoint appended"))
            case None => for {
              _ <- if (current.suspension.isEmpty && eligible(payload)) Consequence.unit
                else N.invalid("Task has pending work/effects, no eligible retained repair stop, or no remaining native allowance")
              source = if (payload.state.stage == "Wait") Some(Source.RecordedIncomplete)
                else if (_successor_test_only(payload, metadata = false)) Some(Source.SuccessorTestOnly)
                else if (_exhausted(payload, metadata = false)) Some(Source.ExhaustedBudget)
                else Option.when(_window_stop(payload, metadata = false))(Source.WindowExhausted)
              _ <- if (source.contains(Source.ExhaustedBudget) && retained.exists(_._2.source.contains(Source.ExhaustedBudget)))
                N.invalid("The scoped additional repair was already admitted") else Consequence.unit
              frontier <- WorkflowInstanceRecordJsonV1.encodeC(current).flatMap(s =>
                io.circe.parser.parse(s).fold(e => N.invalid(e.message), Consequence.success))
              target = Target(_owner(selected), session, payload.state.participant, current.revision.value, frontier, payload, source)
              _ <- if (source.exists(s => _scoped(s) || s == Source.WindowExhausted) && !_capture_bound(target))
                N.invalid("Task continuation capture crosses its original checkpoint") else Consequence.unit
              result <- input match {
                case Right(_) => Consequence.success(_output(target, "decision-required", "Separate exact Human admission is required"))
                case Left(answer) => for {
                  _ <- if (requested.exists(_.asJson == target.asJson)) Consequence.unit else N.invalid("Task continuation target changed; describe and admit fresh Human direction")
                  reference = ContextReference(answer.reference.identity, answer.reference.revision)
                  _ <- if (source.contains(Source.SuccessorTestOnly) && retained.exists(_._1.reference == reference))
                    N.invalid("Successor TestOnly Repair requires a separate Human answer") else Consequence.unit
                  _ <- if (answer.choice == renewWindowChoice && retained.exists(_._1.reference == reference))
                    N.invalid("Renewing a repair window requires a distinct Human answer") else Consequence.unit
                  binding <- bindingC(_owner(selected), target, answer.choice, answer.rationale, answer.participant, reference)
                  _ <- evidence.admitC(selected, reference, binding)
                  result <- if (answer.choice == "Defer") Consequence.success(_output(target, "deferred", "Human deferred; native state unchanged"))
                    else for {
                      _ <- if (host.root == payload.root && host.branch == payload.branch &&
                        host.repository == payload.state.input.repositoryIdentity) Consequence.unit
                        else N.invalid("Current host crosses the retained Task source root, branch or repository")
                      // Native read-only root/HEAD/index/status observation. This
                      // grants no source mutation, staging, work or check effect.
                      _ <- target.source match {
                        case None | Some(Source.ExhaustedBudget) | Some(Source.SuccessorTestOnly) | Some(Source.WindowExhausted) => N.freshC(payload, selected)
                        case Some(Source.RecordedIncomplete) => for {
                          source <- N.semanticSourceAssessmentC(payload, selected)
                          _ <- WorkflowManagementReconstruction.requireReconstructibleC(source)
                          selection <- WorkflowManagementReconstruction.selectedC(source, Some(reference), adoptProposed = true)
                          _ <- if (selection.adoptProposed && selection.reasons.isEmpty &&
                            Set(WorkflowManagementReconstruction.ResumePoint.FreshCapture,
                              WorkflowManagementReconstruction.ResumePoint.CurrentBoundary)(selection.resumePoint)) Consequence.unit
                            else N.invalid("Current recorded Incomplete source remains unresolved")
                        } yield ()
                      }
                      direction = Direction(target.asJson, answer.choice, answer.rationale, answer.participant, reference)
                      _ <- N.saveC(host, storage, current, _resumed(target, direction), selected)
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
  private def _output(target: Target, outcome: String, message: String): OperationResponse = {
    val state = target.business.state
    val prefix = state.receipts.dropRight(1).map(_.identity).mkString(", ")
    val detail = s"$message Retained repair batches: automatic=${state.automaticCount}, ordinary=${state.ordinaryCount}, " +
      s"limit=${state.repairControl.effectiveLimit}, generation=${state.generation}; successful check prefix=[$prefix]; " +
      s"retained receipts=${state.receipts.size}, trend observations=${state.repairControl.observations.size}. " +
      "The target contains the exact receipts and observations. Recurring check or test names are coarse trend evidence, not proof of a repeated root cause."
    NativeWorkflowOperationOutput.response(V.GoalTaskRepairContinuationDescriptionResult(target.sessionId,
      target.componentInstance, outcome, detail, target.asJson.noSpaces, choicesFor(target), resumeOperation))
  }
}
