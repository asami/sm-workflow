package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Decoder, Json}
import io.circe.generic.semiauto.deriveCodec
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.Program
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.datastore.{ComponentRecordStorage, DataStore}
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.{ContextReference, ContinuationIdentity, ContinuationRuntimePersistence,
  WorkflowMechanicalTransition, WorkflowResultJsonV1}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceRecord, ProgressionReference}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{TypedValue, WorkflowInteraction}
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhasePlanRevision as P
import GoalPhaseStepDisposition as D
import RepositorySyncManagedGitObservation as G

/** Retains Human scope decisions separately from effects that install the next Plan. */
private[smworkflow] object GoalPhaseStepDeferral {
  val schemaVersion = "sm-workflow.goal-phase-step-deferral.v1"
  val activationCause = "ordered-step-deferral-activated:"
  private val _field = "commonEvidencePayload"
  private val _parser = io.circe.jawn.JawnParser(allowDuplicateKeys = false)
  private given Codec.AsObject[ContextReference] = deriveCodec
  private given Decoder[P.Proposal] = P.stepDeferralProposalDecoder
  private given Decoder[P.Captured] = P.stepDeferralCaptureDecoder

  final case class WriterObservation(work: ContextReference, executor: String, observation: ContextReference,
    termination: String) derives Codec.AsObject
  final case class Proposal(schemaVersion: String, revision: P.Proposal,
    phasePath: Option[String], checklistPath: Option[String], transfers: Vector[D.Transfer],
    writerObservation: Option[WriterObservation] = None) derives Codec.AsObject
  final case class Accepted(candidate: O.Snapshot, conditions: Vector[D.Acceptance],
    changedPaths: Vector[String], diff: String)
  final case class Source(session: F.Session, controller: O.State, documents: Option[GoalPhaseDocumentSource.Bound],
    accepted: Map[String, Accepted]) {
    def acceptedConditions(step: String): Vector[D.Acceptance] = accepted.get(step).toVector.flatMap(_.conditions)
  }
  final case class Target(schemaVersion: String, componentInstance: String, participant: String, sessionId: String,
    sourceRevision: String, originalPlan: ContextReference, completed: Vector[O.ClosedStep],
    proposal: Proposal, captured: P.Captured) derives Codec.AsObject
  final case class Saved(target: Target, directive: ContextReference, rationale: String, dispositions: Vector[D.Recorded])
    derives Codec.AsObject
  final case class WriterRelease(target: Target, directive: ContextReference, rationale: String) derives Codec.AsObject
  final case class Activation(saved: Saved, anchor: O.Snapshot, writerRelease: Option[WriterRelease] = None) derives Codec.AsObject
  final case class Applied(record: InstanceRecord, controller: O.State, saved: Saved)
  sealed trait Boundary
  case object Settled extends Boundary
  final case class Question(identity: ContinuationIdentity) extends Boundary
  final case class WorkOrder(identity: ContinuationIdentity, issued: WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing],
    release: WriterRelease) extends Boundary

  private val _activation_codec = new WorkflowResultJsonV1.PayloadCodec[Activation] {
    val typeIdentity = "GoalPhaseStepDeferralActivation"
    def encode(value: Activation): Json = value.asJson
    def decode(value: Json): Either[String, Activation] = value.as[Activation].left.map(_.message).flatMap(result =>
      Either.cond(_valid_target(result.saved.target) && O.validSnapshot(result.anchor) &&
        result.saved.dispositions.map(_.transfer) == result.saved.target.proposal.transfers &&
        result.saved.dispositions.forall(_.directive == result.saved.directive), result, "Invalid Step deferral activation"))
  }

  private def _json_c(input: Record): Consequence[Json] =
    Option(input).fold(F.invalid[Json]("Step deferral input is absent"))(_.toJsonStringC.flatMap(raw =>
      _parser.parse(raw).left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson)
        .fold(F.invalid, Consequence.success)))

  def selects(input: Record): Boolean =
    _json_c(input).toOption.exists(_.hcursor.get[String]("schemaVersion").contains(schemaVersion))

  def matchesBinding(value: Json): Boolean =
    value.hcursor.downField("remainingPlanAdoption").downField("target").get[String]("schemaVersion").contains(schemaVersion)

  private def _decode_c[A: Decoder](value: Record): Consequence[A] =
    _json_c(value).flatMap(_.as[A].left.map(_.message).fold(F.invalid, Consequence.success))

  private def _binding_c(component: String, target: Target, participant: String,
    reference: ContextReference, rationale: String): Consequence[Json] =
    if (_valid_target(target) && target.componentInstance == component && target.participant == participant &&
        _exact(reference.identity) && _exact(reference.revision) && _exact(rationale))
      Consequence.success(Json.obj("componentInstance" -> component.asJson, "remainingPlanAdoption" -> Json.obj(
        "target" -> target.asJson, "directive" -> Json.obj("participant" -> participant.asJson,
          "reference" -> reference.asJson, "rationale" -> rationale.asJson))))
    else F.invalid("Step deferral direction crosses its actual Component, participant or target")

  def selectBinding(value: Json): Either[String, Json] = for {
    component <- value.hcursor.get[String]("componentInstance").left.map(_.message)
    binding = value.hcursor.downField("remainingPlanAdoption")
    target <- binding.get[Target]("target").left.map(_.message)
    directive = binding.downField("directive")
    participant <- directive.get[String]("participant").left.map(_.message)
    reference <- directive.get[ContextReference]("reference").left.map(_.message)
    rationale <- directive.get[String]("rationale").left.map(_.message)
    accepted <- _binding_c(component, target, participant, reference, rationale)
      .map[Either[String, Json]](Right(_)).fold(error => Left(error.toString), identity)
  } yield accepted

  def preparationBindingC(description: V.GoalPhaseRemainingPlanDescriptionResult,
    input: V.GoalPhaseRemainingPlanAdoptionInput, participant: String, reference: ContextReference,
    execution: V.WorkflowExecutionEvidence): Consequence[Json] = for {
    described <- _decode_c[Target](description.target)
    supplied <- _decode_c[Target](input.target)
    proposal <- _decode_c[Proposal](input.proposal)
    evidence = proposal.transfers.flatMap(transfer => transfer.preserved ++ transfer.accepted.map(_.evidence)) ++
      proposal.writerObservation.toVector.map(_.observation)
    _ <- if (supplied == described && proposal == described.proposal &&
        input.sessionId == described.sessionId && description.sessionId == described.sessionId &&
        execution.references != null && evidence.forall(value =>
          execution.references.contains(V.WorkflowArtifactReference(value.identity, value.revision))))
      Consequence.unit else F.invalid("Step deferral directive crosses the described revision, scope or preserved evidence")
    result <- _binding_c(description.componentInstance, described, participant, reference, input.rationale)
  } yield result

  def describeC(source: Source, declaration: F.Declaration, core: ActionCall.Core,
    value: Record): Consequence[V.GoalPhaseRemainingPlanDescriptionResult] = for {
    proposal <- _decode_c[Proposal](value)
    target <- _target_c(source, declaration, core, proposal)
  } yield V.GoalPhaseRemainingPlanDescriptionResult(target.sessionId, "adoption-required",
    "Record the revised Step scope. Existing execution and candidate effects remain with their original owners.",
    target.componentInstance, GoalPhaseNativeMetadata.record(target.asJson), GoalPhaseRemainingPlanAdoption.adoptionOperation)

  def adoptC(source: Source, declaration: F.Declaration, core: ActionCall.Core,
    input: V.GoalPhaseRemainingPlanAdoptionInput): Consequence[V.GoalPhaseRemainingPlanAdoptionResult] = for {
    target <- _decode_c[Target](input.target)
    proposal <- _decode_c[Proposal](input.proposal)
    _ <- if (target.sessionId == input.sessionId && target.proposal == proposal && input.reference != null)
      Consequence.unit else F.invalid("Step deferral must use the actual description and directive")
    reference = ContextReference(input.reference.identity, input.reference.revision)
    binding <- _binding_c(core.component.get.core.instanceId.canonicalKey, target,
      source.session.participantIdentity, reference, input.rationale)
    _ <- _admit_c(declaration, core, reference, binding)
    existing <- retainedC(declaration, core, target.sessionId, target.originalPlan)
    outcome <- existing match {
      case Some(saved) if saved.target == target && saved.directive == reference && saved.rationale == input.rationale =>
        Consequence.success("already-recorded")
      case Some(saved) if _same_transfer(saved.target, target) && target.proposal.writerObservation.nonEmpty => for {
        actual <- _target_c(source, declaration, core, proposal)
        _ <- if (actual == target) Consequence.unit else F.invalid("Step deferral writer description is stale")
        _ <- _record_writer_c(declaration, core, WriterRelease(actual, reference, input.rationale))
      } yield "writer-observation-recorded"
      case Some(_) => F.invalid("The original Plan already has a different recorded Step deferral")
      case None => for {
        actual <- _target_c(source, declaration, core, proposal)
        _ <- if (actual == target) Consequence.unit
          else F.invalid("Step deferral description is stale; describe the actual current Plan revision")
        dispositions <- _dispositions_c(source, actual.captured.plan, proposal, reference)
        _ <- GoalPhaseGitPlanAdmission.admitC(declaration, core, Some(source.controller.plan), actual.captured.plan,
          source.controller.tipSnapshot.head)
        _ <- _record_c(declaration, core, Saved(target, reference, input.rationale, dispositions))
      } yield "recorded-awaiting-continuation"
    }
  } yield V.GoalPhaseRemainingPlanAdoptionResult(target.sessionId, true, outcome,
    "The Step dispositions are recorded. Starting later work requires native source and candidate admission.")

  private def _target_c(source: Source, declaration: F.Declaration, core: ActionCall.Core,
    proposal: Proposal): Consequence[Target] = for {
    _ <- WorkflowForceClosure.requireOpenC(source.session.current)
    _ <- GoalPhaseParticipantAdmission.admitC(source.session.participantIdentity, core.executionContext)
    old = source.controller.plan
    _ <- if (proposal.schemaVersion == schemaVersion && proposal.transfers.nonEmpty &&
        proposal.transfers.map(_.scope.step).distinct.size == proposal.transfers.size)
      Consequence.unit else F.invalid("Step deferral requires a unique scope for every selected Step")
    _ <- if (proposal.writerObservation.forall(value => _valid_observation(value) &&
        _current_subject(source.session.current).contains(value.work))) Consequence.unit
      else F.invalid("Writer observation must identify the exact current native continuation and its ended execution")
    revised <- _captured_c(declaration, core, source.session.current.identity.value, proposal)
    _ <- _revised_plan_c(source, proposal, revised)
    _ <- proposal.transfers.foldLeft(Consequence.unit) { (prior, transfer) =>
      prior.flatMap(_ => _scope_c(source, revised.plan, transfer).flatMap(scope =>
        D.validateC(scope, transfer, source.acceptedConditions(scope.step))))
    }
    _ <- revised.plan.steps.foldLeft(Consequence.unit) { (prior, step) =>
      prior.flatMap(_ => GoalPhaseNativeValidation.selectedChecksC(declaration, revised.plan, Some(step.identity)).map(_ => ()))
    }
    _ <- GoalPhaseNativeValidation.selectedChecksC(declaration, revised.plan, None)
  } yield Target(schemaVersion, core.component.get.core.instanceId.canonicalKey, source.session.participantIdentity,
    source.session.current.identity.value, source.session.current.revision.value.toString,
    ContextReference(old.identity, old.revision), source.controller.completed, proposal, revised)

  private def _captured_c(declaration: F.Declaration, core: ActionCall.Core, session: String,
    proposal: Proposal): Consequence[P.Captured] = (proposal.phasePath, proposal.checklistPath) match {
    case (Some(phase), Some(checklist)) =>
      GoalPhaseDevelopmentReconstruction.documentsC(V.GoalPhaseDevelopmentReconstructionInput(session, phase, checklist,
        GoalPhaseNativeMetadata.record(proposal.revision.asJson), proposal.revision.reason), declaration, core,
        allowEmptySteps = true).map(_.captured)
    case (None, None) => for {
      _ <- P.validateProposalC(proposal.revision, allowEmptySteps = true)
      plan <- GoalPhaseAcceptanceBoundary.captureC(declaration.projectAcceptance, proposal.revision.plan)
      captured = P.Captured(proposal.revision, plan)
      _ <- P.validateCapturedC(captured, allowEmptySteps = true)
    } yield captured
    case _ => F.invalid("Step deferral requires both selected planning documents or neither")
  }

  private def _revised_plan_c(source: Source, proposal: Proposal, revised: P.Captured): Consequence[Unit] = for {
    _ <- O.validatePlanC(revised.plan, allowEmptySteps = true)
    old = source.controller.plan
    before = old.steps.drop(source.controller.completed.size)
    after = revised.plan
    transfers = proposal.transfers.map(value => value.scope.step -> value).toMap
    acceptedPaths = after.phaseRepairInventory.drop(old.phaseRepairInventory.size)
    _ <- if (after.revision != old.revision &&
        after.copy(revision = old.revision, steps = old.steps, acceptance = old.acceptance,
          effectiveAcceptance = old.effectiveAcceptance, phaseRepairInventory = old.phaseRepairInventory) == old &&
        after.phaseRepairInventory.startsWith(old.phaseRepairInventory) &&
        acceptedPaths.forall(path => before.count(step =>
          transfers.get(step.identity).exists(_.accepted.nonEmpty) &&
            step.ownedPaths.exists(owned => path == owned || path.startsWith(owned + "/"))) == 1) &&
        after.steps.take(source.controller.completed.size) == old.steps.take(source.controller.completed.size) &&
        source.documents.map(_.source) == revised.documents.map(_.source) &&
        _phase_acceptance_covers_transfer(old, after, proposal.transfers) &&
        transfers.keySet.subsetOf(before.map(_.identity).toSet) &&
        before.forall(step => after.steps.exists(_.identity == step.identity) || transfers.contains(step.identity)) &&
        before.forall(step => transfers.get(step.identity).forall(transfer =>
          _revised_step_accounts_for_open(source.documents, revised.documents, after, step, transfer))))
      Consequence.unit else F.invalid("Step deferral must preserve the accepted prefix and account for every removed or still-open Step")
  } yield ()

  private def _revised_step_accounts_for_open(original: Option[GoalPhaseDocumentSource.Bound],
    revised: Option[GoalPhaseDocumentSource.Bound], plan: O.Plan, step: O.Step, transfer: D.Transfer): Boolean = {
    val remaining = plan.steps.find(_.identity == step.identity)
    def items(documents: Option[GoalPhaseDocumentSource.Bound]): Vector[String] =
      documents.toVector.flatMap(_.bindings.filter(_.step == step.identity).flatMap(_.items))
    def accounts(before: Vector[String], after: Vector[String]): Boolean =
      transfer.open.filter(before.contains).forall(after.contains) &&
        !transfer.deferred.exists(id => before.contains(id) && after.contains(id))
    val required = plan.effectiveAcceptance.toVector.flatMap(GoalPhaseAcceptanceBoundary.applicable(_, "ReviewStep"))
      .filter(_.required).map(_.identity)
    remaining.nonEmpty == transfer.open.nonEmpty &&
      remaining.forall(next =>
        (!transfer.deferred.contains("step-purpose") || next.purpose != step.purpose) &&
          !transfer.deferred.exists(required.contains)) &&
      accounts(step.checks, remaining.toVector.flatMap(_.checks)) &&
      accounts(items(original), items(revised))
  }

  private def _dispositions_c(source: Source, plan: O.Plan, proposal: Proposal,
    reference: ContextReference): Consequence[Vector[D.Recorded]] =
    proposal.transfers.foldLeft(Consequence.success(Vector.empty[D.Recorded])) { (prior, transfer) => for {
      retained <- prior
      scope <- _scope_c(source, plan, transfer)
      record <- D.recordC(scope, transfer, reference, source.acceptedConditions(scope.step))
    } yield retained :+ record }

  private def _scope_c(source: Source, revised: O.Plan, transfer: D.Transfer): Consequence[D.Scope] = {
    val plan = source.controller.plan
    plan.steps.find(_.identity == transfer.scope.step).map { step =>
      val items = source.documents.toVector.flatMap(_.bindings.filter(_.step == step.identity).flatMap(_.items))
      val conditions = plan.effectiveAcceptance.toVector.flatMap(GoalPhaseAcceptanceBoundary.applicable(_, "ReviewStep"))
        .filter(_.required).map(_.identity)
      val phase = _transferred_phase_conditions(plan, revised).filter(transfer.deferred.contains)
      Consequence.success(D.Scope(ContextReference(plan.identity, plan.revision), step.identity,
        (Vector("step-purpose") ++ items ++ conditions ++ phase ++ step.checks).distinct))
    }.getOrElse(F.invalid("Step deferral has no corresponding Step in the original Plan"))
  }

  private def _transferred_phase_conditions(before: O.Plan, after: O.Plan): Vector[String] =
    before.effectiveAcceptance.toVector.flatMap(_.conditions).collect {
      case old if old.scope == "phase" && old.required &&
          after.effectiveAcceptance.exists(_.conditions.contains(old.copy(required = false))) => old.identity
    }

  private def _phase_acceptance_covers_transfer(before: O.Plan, after: O.Plan, transfers: Vector[D.Transfer]): Boolean = {
    val phase = _transferred_phase_conditions(before, after)
    val expected = before.effectiveAcceptance.map(value => value.copy(conditions = value.conditions.map(condition =>
      if (phase.contains(condition.identity)) condition.copy(required = false) else condition)))
    after.effectiveAcceptance == expected && phase.forall(id => transfers.count(_.deferred.contains(id)) == 1)
  }

  private def _activation_reference(current: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(current.identity.value + ":" + activationCause + current.revision.value, "1")

  def activateC(source: Source, d: F.Declaration, core: ActionCall.Core, saved: Saved,
    boundary: Boundary): Consequence[Applied] = {
    val from = source.session.current
    val pending = boundary match {
      case Settled => None
      case Question(id) => Some(id)
      case WorkOrder(id, _, _) => Some(id)
    }
    val writer = boundary match {
      case WorkOrder(_, _, release) => Some(release)
      case _ => None
    }
    for {
      _ <- GoalPhaseParticipantAdmission.admitC(source.session.participantIdentity, core.executionContext)
      _ <- if (from.suspension.map(_.continuationIdentity.value) == pending.map(_.value) &&
          from.identity.value == saved.target.sessionId &&
          source.session.participantIdentity == saved.target.participant &&
          saved.target.sourceRevision.toLongOption.exists(_ <= from.revision.value)) Consequence.unit
        else F.invalid("Step deferral may start revised work only at its original authenticated frontier")
      dispositions <- _dispositions_c(source, saved.target.captured.plan, saved.target.proposal, saved.directive)
      _ <- if (dispositions == saved.dispositions) Consequence.unit
        else F.invalid("Step deferral must retain the exact admitted obligations and applicable acceptance")
      root <- G.rootC(core)
      observed <- G.observeC(core)
      index <- G.indexTreeC(core)
      old = source.controller.plan
      owned = old.steps.filter(step => saved.dispositions.exists(_.transfer.scope.step == step.identity)).flatMap(_.ownedPaths)
      nextPlan = saved.target.captured.plan
      currentPaths = old.steps.lift(source.controller.cursor).toVector.flatMap(_.ownedPaths)
      selectedPaths = nextPlan.phaseOwnedPaths ++
        saved.target.captured.documents.toVector.flatMap(bound => Vector(bound.source.phasePath, bound.source.checklistPath))
      _ <- if (root == d.target.root.toString && observed.branch == d.target.localBranch && observed.tree == index &&
          observed.dirty.forall(value => (value.path +: value.renamedFrom.toVector).forall(path =>
            !_covered(owned, path) || (!_covered(currentPaths, path) && !_covered(selectedPaths, path)))))
        Consequence.unit else F.invalid("Preserve and isolate the deferred source changes before activating the revised Plan")
      tip = source.controller.tipSnapshot
      _ <- GoalPhaseNativeCandidateBoundary.continuationC(core, tip, observed)
      base <- GitObjectId.parseC(tip.head)
      head <- GitObjectId.parseC(observed.head)
      changed <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(base, head)).flatMap(_.valueC)
      anchor = O.Snapshot(observed.head, observed.tree)
      _ <- GoalPhaseGitPlanAdmission.admitC(d, core, Some(old), nextPlan, anchor.head)
      _ <- if (dispositions.forall(record => record.transfer.accepted.isEmpty ||
          source.accepted.get(record.transfer.scope.step).exists(_.candidate.tree == anchor.tree)))
        Consequence.unit
      else F.invalid("The revised candidate does not contain the tree supporting the recorded partial acceptance")
      acceptedPaths = nextPlan.phaseRepairInventory.drop(old.phaseRepairInventory.size)
      _ <- if (acceptedPaths.forall(path => changed.exists(_.path.value == path)) && dispositions.forall { record =>
          val transfer = record.transfer
          val before = old.steps.find(_.identity == transfer.scope.step).toVector.flatMap(_.ownedPaths)
          val retained = saved.target.captured.plan.steps.find(_.identity == transfer.scope.step).toVector.flatMap(_.ownedPaths)
          changed.forall(change => !_covered(before, change.path.value) ||
            (transfer.accepted.nonEmpty && (retained.contains(change.path.value) || acceptedPaths.contains(change.path.value))))
        }) Consequence.unit
        else F.invalid("The revised candidate contains committed changes from the deferred scope after the accepted prefix")
      state <- _activated_state_c(source.controller, saved, anchor)
      _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits(source.controller.stage.toString,
          if (state.stage == O.Stage.Implementation) "step-deferral-implementation" else "step-deferral-phase-inspection",
          state.stage.toString)) Consequence.unit
        else F.invalid("The native progression does not admit the revised Plan from this frontier")
      history = F.history(from, "phase." + state.stage.toString, activationCause + from.revision.value)
      payload = TypedValue(_activation_codec.typeIdentity, Activation(saved, anchor, writer))
      record <- boundary match {
        case Question(id) => for {
          adapter <- source.session.storage.bindDecisionSupersessionC(GoalPhaseOrderedHumanDecision.completionOperation,
            GoalPhaseOrderedHumanDecision.inputCodec, _activation_codec)
          result <- adapter.executeC(id, from.revision, from, history, payload)(using core.executionContext)
        } yield result.current
        case WorkOrder(id, issued, release) => for {
          _ <- _check_writer_c(saved, from, release, d, core)
          adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation,
            GoalPhaseNativeWork.inputCodec, _activation_codec)
          work <- adapter.inspectC(id, from.identity)(using core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(F.invalid("The original WorkOrder is no longer pending")))
          _ <- if (work.current == from && work.issued == issued &&
              work.continuation.status == ContinuationRuntimePersistence.Status.Available &&
              work.continuation.claimId.isEmpty) Consequence.unit
            else F.invalid("The old WorkOrder still has a native claim or changed before supersession")
          result <- adapter.executeC(id, from.revision, work.entityRevision, from, history, payload)(using core.executionContext)
        } yield result.current
        case Settled => for {
          adapter <- source.session.storage.bindMechanicalC(F.advanceOperation, _activation_codec)
          result <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _activation_reference(from),
            from, from.revision, history, payload),
            ConsequenceT.pure[[X] =>> Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
        } yield result.receipt.next
      }
    } yield Applied(record, state, saved)
  }

  def replayC(session: F.Session, predecessor: InstanceRecord, state: O.State, d: F.Declaration,
    core: ActionCall.Core, question: Option[ContinuationIdentity],
    work: Option[ContinuationIdentity]): Consequence[Applied] = for {
    next <- GoalPhaseNativeHistory.prefixC(session.current, predecessor.revision.next)
    payload <- (question, work) match {
      case (Some(id), None) => for {
        adapter <- session.storage.bindDecisionSupersessionC(GoalPhaseOrderedHumanDecision.completionOperation,
          GoalPhaseOrderedHumanDecision.inputCodec, _activation_codec)
        result <- adapter.loadRetainedC(id, predecessor.identity)(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Step deferral has no retained supersession of the Human question")))
        _ <- if (result.receipt.sourceRevision == predecessor.revision && result.receipt.nextRevision == next.revision)
          Consequence.unit else F.invalid("The superseded question crosses its original Step deferral frontier")
      } yield result.receipt.payload
      case (None, Some(id)) => for {
        adapter <- session.storage.bindWorkOrderSupersessionC(F.completionOperation,
          GoalPhaseNativeWork.inputCodec, _activation_codec)
        result <- adapter.loadRetainedC(id, predecessor.identity)(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Step deferral has no retained WorkOrder supersession")))
        _ <- if (result.receipt.sourceRevision == predecessor.revision && result.receipt.nextRevision == next.revision)
          Consequence.unit else F.invalid("The superseded WorkOrder crosses its original Step deferral frontier")
        release <- result.receipt.payload.writerRelease.map(Consequence.success)
          .getOrElse(F.invalid("Superseded WorkOrder has no retained writer observation"))
        _ <- _check_writer_c(result.receipt.payload.saved, predecessor, release, d, core)
      } yield result.receipt.payload
      case (None, None) => for {
        adapter <- session.storage.bindMechanicalC(F.advanceOperation, _activation_codec)
        result <- adapter.loadRetainedC(_activation_reference(predecessor))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Step deferral activation has no retained native receipt")))
        _ <- if (result.receipt.current == predecessor && result.receipt.next == next) Consequence.unit
          else F.invalid("Step deferral activation crosses its actual native predecessor")
      } yield result.receipt.payload.value
      case _ => F.invalid("Step deferral cannot supersede a question and a WorkOrder together")
    }
    retained <- retainedC(d, core, predecessor.identity.value, ContextReference(state.plan.identity, state.plan.revision))
    _ <- if (retained.contains(payload.saved)) Consequence.unit
      else F.invalid("Step deferral activation crosses its existing record")
    controller <- _activated_state_c(state, payload.saved, payload.anchor)
    _ <- if (next.causation.value == activationCause + predecessor.revision.value &&
        next.currentProgression.contains(ProgressionReference("phase." + controller.stage.toString)) && next.suspension.isEmpty)
      Consequence.unit else F.invalid("Step deferral activation crosses its actual successor")
  } yield Applied(next, controller, payload.saved)

  private def _activated_state_c(state: O.State, saved: Saved, anchor: O.Snapshot): Consequence[O.State] =
    if (saved.target.originalPlan != ContextReference(state.plan.identity, state.plan.revision) ||
        !state.completed.startsWith(saved.target.completed))
      F.invalid("Step deferral must preserve the original Plan and its accepted prefix at activation")
    else state.activateStepDeferralC(saved.target.captured.plan, anchor)

  def preservesCurrentStep(source: Source, saved: Saved): Boolean = {
    val cursor = source.controller.cursor
    val revised = saved.target.captured
    def items(documents: Option[GoalPhaseDocumentSource.Bound], step: String): Vector[GoalPhaseDocumentPlan.Item] =
      documents.toVector.flatMap { bound =>
        val ids = bound.bindings.filter(_.step == step).flatMap(_.items)
        ids.flatMap(id => bound.items.find(_.identity == id))
      }
    source.controller.plan.steps.lift(cursor).exists(step =>
      revised.plan.steps.lift(cursor).contains(step) &&
        !saved.dispositions.exists(_.transfer.scope.step == step.identity) &&
        items(source.documents, step.identity) == items(revised.documents, step.identity))
  }

  private def _covered(owned: Vector[String], path: String): Boolean =
    owned.exists(value => value == path || path.startsWith(value + "/") || value.startsWith(path + "/"))

  def writerReleaseC(saved: Saved, current: InstanceRecord, d: F.Declaration,
    core: ActionCall.Core): Consequence[Option[WriterRelease]] = {
    val initial = saved.target.proposal.writerObservation.filter(value => _current_subject(current).contains(value.work))
    initial match {
      case Some(_) =>
        val release = WriterRelease(saved.target, saved.directive, saved.rationale)
        _check_writer_c(saved, current, release, d, core).map(_ => Some(release))
      case None => _current_subject(current) match {
        case Some(subject) => for {
          binding <- _storage_c(d, core, _writer_key(saved.target.sessionId, saved.target.originalPlan, subject))
          (storage, field) = binding
          row <- storage.loadC()
          release <- row match {
            case None => Consequence.success(Option.empty[WriterRelease])
            case Some(value) => value.getString(field).flatMap(raw => _parser.parse(raw).toOption.flatMap(_.as[WriterRelease].toOption)) match {
              case Some(actual) => _check_writer_c(saved, current, actual, d, core).map(_ => Some(actual))
              case None => F.invalid("Malformed retained Step deferral writer observation")
            }
          }
        } yield release
        case None => Consequence.success(None)
      }
    }
  }

  private def _record_writer_c(d: F.Declaration, core: ActionCall.Core, release: WriterRelease): Consequence[Unit] = for {
    observation <- release.target.proposal.writerObservation.map(Consequence.success)
      .getOrElse(F.invalid("A writer release requires an independently observed ended execution"))
    binding <- _storage_c(d, core, _writer_key(release.target.sessionId, release.target.originalPlan, observation.work))
    (storage, field) = binding
    value = release.asJson.noSpaces
    prior <- storage.loadC()
    _ <- prior match {
      case Some(row) if row.getString(field).contains(value) => Consequence.unit
      case Some(_) => F.invalid("This WorkOrder already has a different retained writer observation")
      case None => storage.createC(Record.data(field -> value)).recoverWith(error =>
        storage.loadC().flatMap(row => if (row.flatMap(_.getString(field)).contains(value))
          Consequence.unit else Consequence.Failure(error)))
    }
    checked <- storage.loadC()
    _ <- if (checked.flatMap(_.getString(field)).contains(value)) Consequence.unit
      else F.invalid("The WorkOrder writer observation has no matching committed readback")
  } yield ()

  private def _check_writer_c(saved: Saved, current: InstanceRecord, release: WriterRelease, d: F.Declaration,
    core: ActionCall.Core): Consequence[Unit] = for {
    _ <- if (_same_transfer(saved.target, release.target) &&
        release.target.sourceRevision == current.revision.value.toString && current.identity.value == release.target.sessionId &&
        release.target.proposal.writerObservation.exists(value => _valid_observation(value) &&
          _current_subject(current).contains(value.work))) Consequence.unit
      else F.invalid("Writer observation crossed the original Step deferral, WorkOrder, or native revision")
    binding <- _binding_c(core.component.get.core.instanceId.canonicalKey, release.target,
      saved.target.participant, release.directive, release.rationale)
    _ <- _admit_c(d, core, release.directive, binding)
  } yield ()

  private def _same_transfer(original: Target, updated: Target): Boolean =
    original.copy(sourceRevision = updated.sourceRevision,
      proposal = original.proposal.copy(writerObservation = updated.proposal.writerObservation)) == updated

  private def _current_subject(current: InstanceRecord): Option[ContextReference] =
    if (current.suspension.isEmpty) Some(ContextReference(current.identity.value, current.revision.value.toString))
    else current.suspension.map(value => ContextReference(value.continuationIdentity.value, value.expectedRevision.value.toString))

  private def _valid_observation(value: WriterObservation): Boolean =
    _exact(value.work.identity) && _exact(value.work.revision) && _exact(value.executor) &&
      _exact(value.observation.identity) && _exact(value.observation.revision) &&
      Set("not-started", "ended")(value.termination)

  private def _writer_key(session: String, plan: ContextReference, work: ContextReference): String =
    _key(session, Some(plan)) + ":writer:" + Base64.getUrlEncoder.withoutPadding().encodeToString(work.asJson.noSpaces.getBytes(UTF_8))

  private def _key(session: String, plan: Option[ContextReference]): String =
    "goal-phase-step-deferral:" + Base64.getUrlEncoder.withoutPadding().encodeToString(
      Json.arr(session.asJson, plan.asJson).noSpaces.getBytes(UTF_8))

  private def _storage(d: F.Declaration): Option[(String, DataStore.CollectionId, String)] =
    d.remainingPlanAdoption.flatMap(_.evidence.deferralRecordStorage).map { (store, collection) =>
      (store, collection, NativeExternalEvidence.storageField)
    }.orElse(d.evidencePolicy.map(policy => (policy.storeName, policy.collection, _field)))

  private def _storage_c(d: F.Declaration, core: ActionCall.Core, key: String): Consequence[(ComponentRecordStorage, String)] =
    _storage(d).map { (store, collection, field) =>
      ComponentRecordStorage.bindForCallC(core, store, collection, DataStore.StringEntryId(key)).map(_ -> field)
    }.getOrElse(F.invalid("Step deferral needs an admitted record collection"))

  private def _admit_c(d: F.Declaration, core: ActionCall.Core, reference: ContextReference, binding: Json): Consequence[Unit] =
    d.remainingPlanAdoption.map(_.evidence.admitC(core, reference, binding))
      .getOrElse(Consequence.securityPermissionDenied("Step deferral requires independently admitted Human direction"))

  def hasRecordsC(d: F.Declaration, core: ActionCall.Core, session: String): Consequence[Boolean] =
    if (_storage(d).isEmpty) Consequence.success(false)
    else _storage_c(d, core, _key(session, None)).flatMap(_._1.loadC()).map(_.nonEmpty)

  def retainedC(d: F.Declaration, core: ActionCall.Core, session: String, plan: ContextReference): Consequence[Option[Saved]] =
    _storage_c(d, core, _key(session, Some(plan))).flatMap { (storage, field) =>
      storage.loadC().flatMap {
        case None => Consequence.success(None)
        case Some(row) => row.getString(field).flatMap(raw => _parser.parse(raw).toOption.flatMap(_.as[Saved].toOption)) match {
          case Some(saved) if _valid_target(saved.target) && saved.target.sessionId == session &&
              saved.target.originalPlan == plan && _exact(saved.rationale) &&
              saved.dispositions.map(_.transfer) == saved.target.proposal.transfers &&
              saved.dispositions.forall(_.directive == saved.directive) => for {
            binding <- _binding_c(core.component.get.core.instanceId.canonicalKey, saved.target,
              saved.target.participant, saved.directive, saved.rationale)
            _ <- _admit_c(d, core, saved.directive, binding)
          } yield Some(saved)
          case _ => F.invalid("Step deferral record crosses its original Plan or authority")
        }
      }
    }

  private def _record_c(d: F.Declaration, core: ActionCall.Core, saved: Saved): Consequence[Unit] = for {
    markerBinding <- _storage_c(d, core, _key(saved.target.sessionId, None))
    (marker, markerField) = markerBinding
    existing <- marker.loadC()
    _ <- if (existing.nonEmpty) Consequence.unit else marker.createC(Record.data(markerField -> schemaVersion))
      .recoverWith(error => marker.loadC().flatMap(row => if (row.nonEmpty) Consequence.unit else Consequence.Failure(error)))
    binding <- _storage_c(d, core, _key(saved.target.sessionId, Some(saved.target.originalPlan)))
    (storage, field) = binding
    _ <- storage.createC(Record.data(field -> saved.asJson.noSpaces)).recoverWith(error =>
      retainedC(d, core, saved.target.sessionId, saved.target.originalPlan).flatMap(existing =>
        if (existing.contains(saved)) Consequence.unit else Consequence.Failure(error)))
    readback <- retainedC(d, core, saved.target.sessionId, saved.target.originalPlan)
    _ <- if (readback.contains(saved)) Consequence.unit else F.invalid("Step deferral has no matching committed readback")
  } yield ()

  private def _valid_target(value: Target): Boolean = value.schemaVersion == schemaVersion &&
    _exact(value.componentInstance) && _exact(value.participant) && _exact(value.sessionId) &&
    value.sourceRevision.toLongOption.exists(_ >= 1L) && _exact(value.originalPlan.identity) &&
    _exact(value.originalPlan.revision) && value.proposal.schemaVersion == schemaVersion &&
    value.proposal.writerObservation.forall(_valid_observation) &&
    value.captured.proposal == value.proposal.revision && P.validateCapturedC(value.captured, allowEmptySteps = true).isSuccess &&
    value.completed.forall(O.validStepAcceptance)

  private def _exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
}
