package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceRecord, ProgressionReference}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{TypedValue, WorkflowInteraction}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as W
import GoalPhaseDevelopmentReconstruction as D
import GoalPhasePlanRevision as P
import GoalPhaseOrderedProgression as O
import RepositorySyncManagedGitObservation as G

/** Applicability of historical Step acceptance to a replacement execution Plan.
  * @since   Dec. 27, 2026
  * @version Dec. 27, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseStructuralReplan {
  val schemaVersion = "sm-workflow.goal-phase-structural-replan.v1"
  val cause = "ordered-structural-replan:"

  final case class Selection(reused: Vector[O.ClosedStep], requalify: Vector[O.ClosedStep],
    firstStep: String)
  final case class EndedWork(work: ContextReference, executorIdentity: String, terminalObservation: ContextReference,
    termination: String, effect: String)
  final case class Proposal(schemaVersion: String, phasePath: String, checklistPath: String,
    revision: P.Proposal, endedWork: EndedWork)
  final case class History(proof: O.CandidateContinuation, changedPaths: Vector[String])
  final case class Target(schemaVersion: String, sessionId: String, componentInstance: String,
    participant: String, pending: ContextReference, plan: ContextReference, generation: Long,
    base: O.Snapshot, tip: O.Snapshot, completed: Vector[O.ClosedStep],
    repairProgress: GoalPhaseRepairProgress.Snapshot, history: Option[History], proposal: Proposal, captured: P.Captured,
    selection: Selection)
  object Target {
    given Encoder[Target] = Encoder.instance(value => Json.obj(
      "schemaVersion" -> value.schemaVersion.asJson, "sessionId" -> value.sessionId.asJson,
      "componentInstance" -> value.componentInstance.asJson, "participant" -> value.participant.asJson,
      "pending" -> value.pending.asJson, "plan" -> value.plan.asJson, "generation" -> value.generation.asJson,
      "base" -> value.base.asJson, "tip" -> value.tip.asJson, "completed" -> value.completed.asJson,
      "repairProgress" -> value.repairProgress.asJson, "history" -> value.history.asJson,
      "proposal" -> value.proposal.asJson, "captured" -> value.captured.asJson, "selection" -> value.selection.asJson))
    given Decoder[Target] = Decoder.instance(cursor => for {
      schema <- cursor.get[String]("schemaVersion")
      session <- cursor.get[String]("sessionId")
      component <- cursor.get[String]("componentInstance")
      participant <- cursor.get[String]("participant")
      pending <- cursor.get[ContextReference]("pending")
      plan <- cursor.get[ContextReference]("plan")
      generation <- cursor.get[Long]("generation")
      base <- cursor.get[O.Snapshot]("base")
      tip <- cursor.get[O.Snapshot]("tip")
      completed <- cursor.get[Vector[O.ClosedStep]]("completed")
      progress <- cursor.get[GoalPhaseRepairProgress.Snapshot]("repairProgress")
      history <- cursor.get[Option[History]]("history")
      proposal <- cursor.get[Proposal]("proposal")
      captured <- cursor.get[P.Captured]("captured")
      selection <- cursor.get[Selection]("selection")
    } yield Target(schema, session, component, participant, pending, plan, generation, base, tip, completed,
      progress, history, proposal, captured, selection))
  }
  final case class Payload(target: Target, directive: ContextReference, rationale: String)
  final case class Source(session: F.Session, pending: InstanceRecord, controller: O.State,
    work: WorkflowInteraction[W.Request, Nothing], input: W.Request)
  final case class Saved(record: InstanceRecord, controller: O.State, payload: Payload)

  val codec: WorkflowResultJsonV1.PayloadCodec[Payload] = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "GoalPhaseStructuralReplan"
    def encode(value: Payload): Json = value.asJson
    def decode(value: Json): Either[String, Payload] = value.as[Payload].left.map(_.message).flatMap(payload =>
      Either.cond(_valid_target(payload.target) && _reference(payload.directive) && _text(payload.rationale),
        payload, "Structural replan receipt is incomplete"))
  }

  def selects(value: Record): Boolean =
    value != null && value.toJsonStringC.toOption.flatMap(raw => io.circe.parser.parse(raw).toOption)
      .flatMap(raw => GoalPhaseNativeMetadata.normalizePublicJson(raw).toOption)
      .exists(_.hcursor.get[String]("schemaVersion").contains(schemaVersion))

  def proposalC(value: Record): Consequence[Proposal] = _decode_c[Proposal](value).flatMap { proposal =>
    if (proposal.schemaVersion == schemaVersion && _ended(proposal.endedWork))
      P.validateProposalC(proposal.revision).map(_ => proposal)
    else F.invalid("Structural replan requires the selected revision and a terminal editor observation with accounted effects")
  }

  def matchesBinding(value: Json): Boolean =
    value.hcursor.downField("remainingPlanAdoption").downField("target").get[String]("schemaVersion").contains(schemaVersion)

  def selectBinding(value: Json): Either[String, Json] = for {
    component <- value.hcursor.get[String]("componentInstance").left.map(_.message)
    binding = value.hcursor.downField("remainingPlanAdoption")
    target <- binding.get[Target]("target").left.map(_.message)
    direction = binding.downField("directive")
    participant <- direction.get[String]("participant").left.map(_.message)
    reference <- direction.get[ContextReference]("reference").left.map(_.message)
    rationale <- direction.get[String]("rationale").left.map(_.message)
    result <- bindingC(component, target, reference, participant, rationale)
      .map[Either[String, Json]](Right(_)).fold(error => Left(error.toString), identity)
  } yield result

  def preparationBindingC(description: V.GoalPhaseRemainingPlanDescriptionResult,
    input: V.GoalPhaseRemainingPlanAdoptionInput, participant: String,
    reference: ContextReference, execution: V.WorkflowExecutionEvidence): Consequence[Json] = for {
    target <- _decode_c[Target](description.target)
    supplied <- _decode_c[Target](input.target)
    proposal <- proposalC(input.proposal)
    _ <- if (target == supplied && proposal == target.proposal &&
        target.sessionId == description.sessionId && target.sessionId == input.sessionId) Consequence.unit
      else F.invalid("Structural replan directive crosses its described target or proposal")
    stop = target.proposal.endedWork.terminalObservation
    _ <- if (execution.references.contains(V.WorkflowArtifactReference(stop.identity, stop.revision)))
      Consequence.unit else F.invalid("Structural replan requires the actual terminal observation in the independently issued evidence")
    binding <- bindingC(description.componentInstance, target, reference, participant, input.rationale)
  } yield binding

  def bindingC(component: String, target: Target, reference: ContextReference, participant: String,
    rationale: String): Consequence[Json] =
    if (_valid_target(target) && target.componentInstance == component && target.participant == participant &&
        _reference(reference) && _text(rationale))
      Consequence.success(Json.obj("componentInstance" -> component.asJson,
        "remainingPlanAdoption" -> Json.obj("target" -> target.asJson, "directive" -> Json.obj(
          "rationale" -> rationale.asJson, "participant" -> participant.asJson, "reference" -> reference.asJson))))
    else F.invalid("Structural replan direction requires the actual participant, terminated assignment and selected target")

  def describeC(source: Source, declaration: F.Declaration, core: ActionCall.Core, input: Record):
    Consequence[V.GoalPhaseRemainingPlanDescriptionResult] = for {
    proposal <- proposalC(input)
    target <- _target_c(source, declaration, core, proposal)
  } yield V.GoalPhaseRemainingPlanDescriptionResult(target.sessionId, "adoption-required",
    "Adopt the revised execution order. First new work: " + target.selection.firstStep +
      ". Prior acceptance remains historical; adoption does not change Git, files or the index.",
    target.componentInstance, GoalPhaseNativeMetadata.record(target.asJson), GoalPhaseRemainingPlanAdoption.adoptionOperation)

  def adoptC(source: Source, declaration: F.Declaration, core: ActionCall.Core, target: Target,
    input: V.GoalPhaseRemainingPlanAdoptionInput): Consequence[V.GoalPhaseRemainingPlanAdoptionResult] = for {
    proposal <- proposalC(input.proposal)
    actual <- _target_c(source, declaration, core, proposal)
    _ <- if (actual == target) Consequence.unit
      else F.invalid("Structural replan target has changed; describe the current assignment and proposal")
    payload <- _authority_c(declaration, core, target, input)
    adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, W.inputCodec, codec)
    pending <- adapter.inspectC(ContinuationIdentity(target.pending.identity), source.pending.identity)(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Structural replan has no current issued implementation")))
    _ <- if (pending.current == source.pending && pending.issued == source.work &&
        pending.continuation.status == ContinuationRuntimePersistence.Status.Available && pending.continuation.claimId.isEmpty)
      Consequence.unit else F.invalid("Structural replan cannot supersede a claimed, completed or changed native WorkOrder")
    _ <- GoalPhaseGitPlanAdmission.admitC(declaration, core, Some(source.controller.plan), actual.captured.plan,
      actual.history.fold(actual.tip.head)(_.proof.parent.head))
    entry = F.history(source.pending, "phase.Implementation", cause + target.pending.identity)
    _ <- adapter.executeC(ContinuationIdentity(target.pending.identity), source.pending.revision, pending.entityRevision,
      source.pending, entry, TypedValue(codec.typeIdentity, payload))(using core.executionContext)
  } yield _result(input.sessionId, "adopted", target.selection.firstStep)

  def inputTargetC(value: Record): Consequence[Target] = _decode_c[Target](value)

  def alreadyAdoptedC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
    target: Target, input: V.GoalPhaseRemainingPlanAdoptionInput):
    Consequence[Option[V.GoalPhaseRemainingPlanAdoptionResult]] =
    if (!session.current.history.exists(_.causation.value == cause + target.pending.identity)) Consequence.success(None)
    else for {
      adapter <- session.storage.bindWorkOrderSupersessionC(F.completionOperation, W.inputCodec, codec)
      retained <- adapter.loadRetainedC(ContinuationIdentity(target.pending.identity), session.current.identity)(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Structural replan history has no retained adoption")))
      proposed <- proposalC(input.proposal)
      _ <- if (target == retained.receipt.payload.target && proposed == target.proposal &&
          input.rationale == retained.receipt.payload.rationale && input.reference != null &&
          ContextReference(input.reference.identity, input.reference.revision) == retained.receipt.payload.directive)
        Consequence.unit else F.invalid("Structural replan already has a different retained adoption for this assignment")
      _ <- _authority_c(declaration, core, target, input)
    } yield Some(_result(input.sessionId, "already-adopted", target.selection.firstStep))

  def retainedC(source: Source, core: ActionCall.Core): Consequence[Saved] = for {
    pending <- _pending_c(source)
    adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, W.inputCodec, codec)
    retained <- adapter.loadRetainedC(ContinuationIdentity(pending.identity), source.pending.identity)(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Structural replan history has no retained supersession")))
    payload = retained.receipt.payload
    target = payload.target
    _ <- if (target.pending == pending && target.sessionId == source.pending.identity.value &&
        target.componentInstance == core.component.get.core.instanceId.canonicalKey &&
        target.participant == source.session.participantIdentity && _same_source(source.controller, target) &&
        retained.receipt.sourceRevision == source.pending.revision) Consequence.unit
      else F.invalid("Structural replan history crosses the original assignment or Plan")
    selected <- selectC(source.controller.plan, target.captured.plan, source.controller.completed, target.history)
    _ <- if (selected == target.selection) Consequence.unit
      else F.invalid("Structural replan history conflicts with the accepted Step applicability")
    state <- source.controller.adoptStructuralReplanC(target.captured.plan, target.history)
    next <- GoalPhaseNativeHistory.prefixC(source.session.current, retained.receipt.nextRevision)
    _ <- if (next.revision == source.pending.revision.next && next.causation.value == cause + pending.identity &&
        next.suspension.isEmpty && next.currentProgression.contains(ProgressionReference("phase.Implementation")))
      Consequence.unit else F.invalid("Structural replan did not retain the adjacent Implementation transition")
  } yield Saved(next, state, payload)

  private def _target_c(source: Source, declaration: F.Declaration, core: ActionCall.Core,
    proposal: Proposal): Consequence[Target] = for {
    pending <- _pending_c(source)
    _ <- WorkflowForceClosure.requireOpenC(source.session.current)
    _ <- GoalPhaseParticipantAdmission.admitC(source.session.participantIdentity, core.executionContext)
    state = source.controller
    documents <- D.documentsC(V.GoalPhaseDevelopmentReconstructionInput(source.pending.identity.value,
      proposal.phasePath, proposal.checklistPath, GoalPhaseNativeMetadata.record(proposal.revision.asJson), proposal.revision.reason),
      declaration, core)
    captured = documents.captured
    _ <- if (proposal.endedWork.work == pending) Consequence.unit
      else F.invalid("Structural replan terminal observation addresses a different WorkOrder")
    _ <- captured.plan.steps.foldLeft(Consequence.unit) { (prior, step) =>
      prior.flatMap(_ => GoalPhaseNativeValidation.selectedChecksC(declaration, captured.plan, Some(step.identity)).map(_ => ()))
    }
    _ <- GoalPhaseNativeValidation.selectedChecksC(declaration, captured.plan, None)
    _ <- if (GoalPhaseGitPlanAdmission.usesDynamicSelection(declaration) ||
        captured.plan.phaseOwnedPaths.forall(path => declaration.candidatePaths.exists(owner =>
        path == owner || path.startsWith(owner + "/")))) Consequence.unit
      else F.invalid("Structural replan requires the proposed owned paths in the current host admission")
    root <- G.rootC(core)
    observed <- G.observeC(core)
    _ <- if (root == declaration.target.root.toString && observed.branch == declaration.target.localBranch)
      Consequence.unit else F.invalid("Structural replan crosses the admitted repository or branch")
    history <- _history_c(core, state.tipSnapshot, observed)
    _ <- state.adoptStructuralReplanC(captured.plan, history)
    selection <- selectC(state.plan, captured.plan, state.completed, history)
  } yield Target(schemaVersion, source.pending.identity.value, core.component.get.core.instanceId.canonicalKey,
    source.session.participantIdentity, pending, ContextReference(state.plan.identity, state.plan.revision),
    state.generation, state.base, state.tipSnapshot, state.completed, GoalPhaseRepairProgress.snapshot(state),
    history, proposal, captured, selection)

  private def _history_c(core: ActionCall.Core, anchor: O.Snapshot, observed: G.Observed):
    Consequence[Option[History]] = for {
    lineage <- GoalPhaseNativeCandidateBoundary.continuationC(core, anchor, observed)
    result <- lineage.fold(Consequence.success(Option.empty[History])) { proof => for {
      _ <- if (_linear(proof)) Consequence.unit else F.invalid("Structural replan cannot qualify a merged intervening history")
      paths <- proof.lineage.zip(proof.lineage.drop(1)).foldLeft(Consequence.success(Vector.empty[String])) {
        case (previous, (child, parent)) => for {
          retained <- previous
          before <- GitObjectId.parseC(parent.identity)
          after <- GitObjectId.parseC(child.identity)
          changes <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
          admitted <- GoalPhaseRepairPlanningContinuation.protectedSourceChangesC(changes, changes.map(_.path.value))
        } yield retained ++ admitted.map(_.path.value)
      }
    } yield Some(History(proof, paths.distinct.sorted)) }
  } yield result

  def historicalTipC(anchor: O.Snapshot, history: Option[History]): Consequence[O.Snapshot] =
    history.fold(Consequence.success(anchor)) { observed =>
      if (O.continuationValid(anchor, observed.proof) && _linear(observed.proof))
        Consequence.success(observed.proof.parent)
      else F.invalid("Structural replan history must descend linearly from the last accepted Git tip")
    }

  private def _linear(proof: O.CandidateContinuation): Boolean =
    proof.lineage.zip(proof.lineage.drop(1)).forall { case (child, parent) =>
      child.parents == Vector(parent.identity)
    }

  private def _pending_c(source: Source): Consequence[ContextReference] =
    source.pending.suspension.filter(_ => source.input.kind == "ImplementStep" &&
      source.controller.stage == O.Stage.Implementation && source.input.selectedPlan == source.controller.plan &&
      source.input.generation == source.controller.generation).map(value =>
      Consequence.success(ContextReference(value.continuationIdentity.value, source.pending.revision.value.toString)))
      .getOrElse(F.invalid("Structural replan requires the exact retained ImplementStep"))

  private def _authority_c(declaration: F.Declaration, core: ActionCall.Core, target: Target,
    input: V.GoalPhaseRemainingPlanAdoptionInput): Consequence[Payload] = for {
    _ <- if (input.sessionId == target.sessionId && input.reference != null) Consequence.unit
      else F.invalid("Structural replan direction crosses its Session")
    _ <- GoalPhaseParticipantAdmission.admitC(target.participant, core.executionContext)
    reference = ContextReference(input.reference.identity, input.reference.revision)
    binding <- bindingC(core.component.get.core.instanceId.canonicalKey, target, reference, target.participant, input.rationale)
    installation <- declaration.remainingPlanAdoption.map(Consequence.success)
      .getOrElse(Consequence.securityPermissionDenied("Structural replan requires independently admitted Human direction"))
    _ <- installation.evidence.admitC(core, reference, binding)
  } yield Payload(target, reference, input.rationale)

  private def _decode_c[A: io.circe.Decoder](value: Record): Consequence[A] =
    value.toJsonStringC.flatMap(raw => io.circe.parser.parse(raw).left.map(_.message)
      .flatMap(GoalPhaseNativeMetadata.normalizePublicJson)
      .flatMap(_.as[A].left.map(_.message)).fold(F.invalid, Consequence.success))

  private def _same_source(state: O.State, target: Target): Boolean =
    target.plan == ContextReference(state.plan.identity, state.plan.revision) && target.generation == state.generation &&
      target.base == state.base && target.tip == state.tipSnapshot && target.completed == state.completed &&
      target.repairProgress == GoalPhaseRepairProgress.snapshot(state)

  private def _valid_target(target: Target): Boolean =
    target.schemaVersion == schemaVersion && _text(target.sessionId) && _text(target.componentInstance) &&
      _text(target.participant) && _reference(target.plan) && _reference(target.pending) &&
      target.proposal.schemaVersion == schemaVersion && _ended(target.proposal.endedWork) &&
      target.proposal.endedWork.work == target.pending &&
      target.proposal.revision == target.captured.proposal && P.validateCapturedC(target.captured).isSuccess &&
      target.completed.nonEmpty && _text(target.selection.firstStep)

  private def _reference(value: ContextReference): Boolean = _text(value.identity) && _text(value.revision)
  private def _ended(value: EndedWork): Boolean =
    _reference(value.work) && _text(value.executorIdentity) && _reference(value.terminalObservation) &&
      Set("interrupted", "completed-without-submission")(value.termination) && value.effect == "retained-worktree-only"
  private def _text(value: String): Boolean = value.trim.nonEmpty
  private def _result(session: String, status: String, step: String): V.GoalPhaseRemainingPlanAdoptionResult =
    V.GoalPhaseRemainingPlanAdoptionResult(session, true, status, "Structural Plan adopted. Ordinary Advance selects " + step + ".")

  def selectC(previous: O.Plan, proposed: O.Plan,
    accepted: Vector[O.ClosedStep], history: Option[History] = None): Consequence[Selection] = for {
    _ <- O.validatePlanC(previous)
    _ <- O.validatePlanC(proposed)
    _ <- GoalPhaseAcceptanceBoundary.savedPlanC(previous)
    _ <- GoalPhaseAcceptanceBoundary.savedPlanC(proposed)
    _ <- if (accepted != null && accepted.nonEmpty && accepted.forall(O.validStepAcceptance) &&
        previous.steps.take(accepted.size).map(_.identity) == accepted.map(_.step))
      Consequence.unit else Consequence.stateConflict("Structural replan requires its actual accepted Step prefix")
    _ <- if (previous.identity == proposed.identity && previous.revision != proposed.revision &&
        previous.phase == proposed.phase && previous.repository == proposed.repository &&
        previous.repairLimit == proposed.repairLimit && previous.phaseRepairInventory == proposed.phaseRepairInventory &&
        previous.allowDependencyRepair == proposed.allowDependencyRepair &&
        previous.allowSharedCliUpdate == proposed.allowSharedCliUpdate &&
        previous.deliverySynchronization == proposed.deliverySynchronization &&
        previous.dependencyWorktreeEdge == proposed.dependencyWorktreeEdge &&
        previous.steps.map(_.identity) != proposed.steps.map(_.identity))
      Consequence.unit else Consequence.stateConflict("Structural replan requires a new ordered Plan revision for the same Phase and repository")
    changed = history.toVector.flatMap(_.changedPaths)
    retained = if (_step_acceptance(previous) == _step_acceptance(proposed))
      previous.steps.take(accepted.size).zip(proposed.steps).takeWhile { case (old, next) =>
        old == next && !old.ownedPaths.exists(owner => changed.exists(path => path == owner ||
          path.startsWith(owner + "/") || owner.startsWith(path + "/")))
      }.size
      else 0
    first <- proposed.steps.lift(retained).map(Consequence.success)
      .getOrElse(Consequence.stateConflict("Structural replan has no remaining Step to execute"))
    pending = proposed.steps.drop(retained).map(_.identity).toSet
  } yield Selection(accepted.take(retained), accepted.drop(retained).filter(step => pending(step.step)), first.identity)

  private def _step_acceptance(plan: O.Plan) = plan.effectiveAcceptance.map(value =>
    value.usage -> GoalPhaseAcceptanceBoundary.applicable(value, "ReviewStep"))
}
