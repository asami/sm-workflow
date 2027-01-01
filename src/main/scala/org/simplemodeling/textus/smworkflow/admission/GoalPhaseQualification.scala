/**
 * @since   Nov. 17, 2026
 *  version Nov. 30, 2026
 * @version Dec.  1, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.config.{ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.configuration.ConfigurationValue
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.goldenport.convert.ValueReader
import java.nio.charset.StandardCharsets.UTF_8
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeValidation.Check
import GoalPhaseReleaseFocusedTests as R

/** Finite host-owned qualification inventory. Selection records no authority or
  * successful check; ordinary Advance executes the exact combined selection.
  */
private[smworkflow] object GoalPhaseQualification {
  val describeOperation = "describeGoalPhaseQualification"
  val selectOperation = "selectGoalPhaseQualification"
  val parameter = "sm-workflow.goal-phase.qualification"
  final case class Scope(identity: String, checks: Vector[Check], executionOrder: Option[Vector[String]] = None)
  final case class Policy(identity: String, revision: String, scopes: Vector[Scope])
  final case class Target(sessionId: String, workflowIdentity: String, workflowRevision: String,
    participant: String, frontierRevision: Long, planIdentity: String, planRevision: String,
    scope: String, generation: Long, candidate: O.Snapshot, candidateRevision: Long,
    policyIdentity: String, policyRevision: String, hostPlan: String, required: Vector[Check], supplemental: Vector[Check],
    executionOrder: Option[Vector[String]] = None, priorReleaseFull: Option[R.PriorFull] = None) {
    def executedRequired: Vector[Check] = required.filterNot(check => priorReleaseFull.exists(_.check == check.identity))
  }
  final case class Selection(target: Target)
  final case class Source(session: F.Session, from: InstanceRecord, controller: O.State,
    candidate: GoalPhaseNativeCandidate.Saved)
  final case class Saved(record: InstanceRecord, selection: Selection)
  final case class RetainedReview private[GoalPhaseQualification] (session: String, receipt: String,
    planRevision: String, generation: Long)

  private def omitAbsentOrder(value: Json): Json = value.mapObject(fields =>
    if (fields("executionOrder").exists(_.isNull)) fields.remove("executionOrder") else fields)
  given Encoder[Scope] = deriveEncoder[Scope].mapJson(omitAbsentOrder)
  given Decoder[Scope] = deriveDecoder
  given Encoder[Policy] = deriveEncoder
  given Decoder[Policy] = deriveDecoder
  given Encoder[Target] = deriveEncoder[Target].mapJson(value => omitAbsentOrder(value).mapObject(fields =>
    if (fields("priorReleaseFull").exists(_.isNull)) fields.remove("priorReleaseFull") else fields))
  given Decoder[Target] = deriveDecoder
  given Encoder[Selection] = deriveEncoder
  given Decoder[Selection] = deriveDecoder

  private def exact(s: String): Boolean = s != null && s.nonEmpty && s.trim == s && !s.exists(_.isControl)
  def checksValid(checks: Vector[Check]): Boolean = checks != null && checks.nonEmpty && checks.size <= 16 &&
    GoalPhaseNativeValidation.Policy("qualification", 1, checks).validateC.isSuccess &&
    GoalPhaseNativeMetadata.buildReferencesValid(checks) &&
    checks.forall(c => c.kind == WorkflowSbtValidation.Kind.TestOnly ||
      (c.kind == WorkflowSbtValidation.Kind.TestCompile && c.metadata.isEmpty &&
        checks.exists(_.metadata.exists(_.buildCheckIdentity.contains(c.identity)))))
  private def orderShapeValid(order: Option[Vector[String]]): Boolean = order != null && order.forall(ids =>
    ids != null && ids.nonEmpty && ids.forall(exact) && ids.distinct == ids)
  private def scopeOrderValid(value: Scope): Boolean = orderShapeValid(value.executionOrder) &&
    value.executionOrder.forall(ids => value.checks.forall(check => ids.contains(check.identity)))
  def policyValid(p: Policy): Boolean = p != null && exact(p.identity) && exact(p.revision) &&
    p.scopes != null && p.scopes.nonEmpty && p.scopes.size <= 16 &&
    p.scopes.forall(s => s != null && exact(s.identity) && checksValid(s.checks) && scopeOrderValid(s)) &&
    p.scopes.map(_.identity).distinct.size == p.scopes.size
  def decodePolicyC(raw: String): Consequence[Policy] =
    io.circe.parser.parse(raw).left.map(_.message).flatMap { json =>
      json.as[Policy].left.map(_.message).flatMap(p => Either.cond(policyValid(p) && p.asJson == json, p,
        "Qualification requires its complete exact finite host inventory"))
    }.fold(F.invalid, Consequence.success)
  val declaration = ComponentParameterKey.optional(parameter, ComponentParameterDecoder[Policy] {
    case ConfigurationValue.StringValue(raw) => decodePolicyC(raw)
    case _ => Consequence.configurationInvalid("Qualification inventory requires an exact JSON string")
  })
  def scope(state: O.State): String = state.plan.steps.lift(state.cursor).map(_.identity)
    .getOrElse("phase:" + state.plan.phase)
  def configured(d: F.Declaration, state: O.State): Option[Scope] =
    d.qualificationPolicy.flatMap(_.scopes.find(_.identity == scope(state)))
  def validationStage(state: O.State): String = if (state.cursor == state.plan.steps.size) "PhaseValidation" else "Validation"
  def triageCompatible(state: O.State): Boolean = state.plan.steps.lift(state.cursor).flatMap(_.actionPolicy)
    .forall(_.semanticTriage == "off")
  def noConsumption(candidate: GoalPhaseNativeCandidate.Payload): Boolean =
    candidate.dependency.isEmpty && candidate.dependencyAdmission.isEmpty && candidate.dependencyOrigin.isEmpty &&
    candidate.dependencySourceDirection.isEmpty && candidate.dependencySourceGuard.isEmpty &&
    candidate.dependencySourceStages.isEmpty && candidate.dependencySourceCapture.isEmpty && candidate.dependencySourceScope.isEmpty
  def combinedC(required: Vector[Check], supplemental: Vector[Check],
    executionOrder: Option[Vector[String]] = None, allowSupplementalOnly: Boolean = false): Consequence[Vector[Check]] = {
    val combined = Option(required).getOrElse(Vector.empty) ++ Option(supplemental).getOrElse(Vector.empty)
    val valid = required != null && (required.nonEmpty || allowSupplementalOnly) &&
      required.forall(c => c != null && c.metadata.isEmpty) &&
      checksValid(supplemental) && GoalPhaseNativeValidation.Policy("combined-qualification", 1, combined).validateC.isSuccess &&
      orderShapeValid(executionOrder)
    if (!valid) F.invalid("Qualification order crosses original check identities, ordinals or typed TestOnly bindings")
    else {
      val identities = combined.map(_.identity)
      val requiredIds = required.map(_.identity)
      val order = executionOrder.getOrElse(identities)
      if (order.size != identities.size || order.toSet != identities.toSet ||
          order.filter(requiredIds.contains) != requiredIds)
        F.invalid("Qualification execution order must contain every captured check once and preserve required-check order")
      else {
        val ordered = order.map(id => combined.find(_.identity == id).get)
        if (GoalPhaseNativeMetadata.buildReferencesValid(ordered)) Consequence.success(ordered)
        else F.invalid("Qualification execution order requires every managed build in the successful ordinary preparation prefix")
      }
    }
  }
  // All callers validating a Target use this captured sequence, including
  // historical prefixes. Current configuration never rewrites receipt order.
  def orderedChecks(t: Target): Vector[Check] = {
    val combined = t.executedRequired ++ t.supplemental
    t.executionOrder.fold(combined)(ids => ids.flatMap(id => combined.find(_.identity == id)))
  }
  def targetValid(t: Target): Boolean = t != null &&
    Vector(t.sessionId, t.workflowIdentity, t.workflowRevision, t.participant, t.planIdentity, t.planRevision,
      t.scope, t.policyIdentity, t.policyRevision).forall(exact) && t.frontierRevision > 0 &&
    t.frontierRevision < Long.MaxValue && t.generation > 0 && t.candidateRevision > 0 &&
    t.candidateRevision <= t.frontierRevision && t.candidate != null &&
    Vector(t.candidate.head, t.candidate.tree).forall(s => s != null && s.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) &&
    t.hostPlan != null && io.circe.parser.parse(t.hostPlan).toOption.exists(_.asObject.exists(_.nonEmpty)) && t.required != null &&
    (if (R.automatic(t))
      t.policyRevision == "1" && t.priorReleaseFull != null && R.captured(t).nonEmpty &&
        combinedC(t.executedRequired, t.supplemental, t.executionOrder, allowSupplementalOnly = t.priorReleaseFull.nonEmpty).isSuccess
    else t.priorReleaseFull == None && combinedC(t.required, t.supplemental, t.executionOrder).isSuccess)

  val codec: WorkflowResultJsonV1.PayloadCodec[Selection] = new WorkflowResultJsonV1.PayloadCodec[Selection] {
    val typeIdentity = "GoalPhaseQualificationSelection"
    def encode(value: Selection): Json = Json.obj("schemaVersion" -> "sm-workflow.goal-phase-qualification.v1".asJson,
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, Selection] = for {
      selected <- Option(value).toRight("Qualification selection is absent")
        .flatMap(_.hcursor.get[Selection]("payload").left.map(_.message))
      _ <- Either.cond(targetValid(selected.target) && encode(selected) == value, (), "Qualification selection is incomplete or changed")
    } yield selected
  }
  def cause(from: InstanceRecord): String = "ordered-qualification-selected:" + from.revision.value
  private def reference(from: InstanceRecord) = WorkflowMechanicalTransition.Reference(from.identity.value + ":" + cause(from), "1")
  private def targetRecord(t: Target): Record = GoalPhaseNativeMetadata.record(t.asJson)
  private def targetC(raw: Record): Consequence[Target] =
    if (raw == null) F.invalid("Qualification target is absent") else raw.toJsonStringC.flatMap(text =>
      io.circe.parser.parse(text).left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson).flatMap(json =>
        json.as[Target].left.map(_.message).flatMap(t => Either.cond(targetValid(t) && t.asJson == json, t,
          "Qualification target requires its exact complete non-null fields"))).fold(F.invalid, Consequence.success))

  /** Existing resolved host plan capture; CNCF alone interprets grants and programs. */
  private def hostC(core: ActionCall.Core): Consequence[Json] = for {
    raw <- Option(core.executionContext.resolvedParameters).flatMap(_.get(GoalPhaseWholePhaseCandidateRecovery.processPlanKey))
      .map(_.value).map(Consequence.success).getOrElse(F.invalid("Ordinary resolved process-execution plan is absent"))
    plan <- (raw match {
      case ConfigurationValue.StringValue(text) if text != null => io.circe.parser.parse(text).left.map(_.message)
      case value => GoalPhaseWholePhaseCandidateRecovery.configurationJson(value)
    }).fold(F.invalid, Consequence.success)
    _ <- if (plan.asObject.exists(_.nonEmpty)) Consequence.unit else F.invalid("Ordinary resolved process plan is malformed")
  } yield plan

  def targetC(source: Source, d: F.Declaration, core: ActionCall.Core): Consequence[Target] = for {
    _ <- if (source != null && source.from.lifecycle == Lifecycle.Active && source.from.suspension.isEmpty &&
        source.from.currentProgression.contains(ProgressionReference("phase." + validationStage(source.controller))) &&
        source.controller.stage.toString == validationStage(source.controller) &&
        noConsumption(source.candidate.payload)) Consequence.unit
      else F.invalid("Qualification requires unstarted native Validation; dependency consumption needs its separate source owner")
    policy <- d.qualificationPolicy.filter(policyValid).map(Consequence.success)
      .getOrElse(F.invalid("No independent finite qualification inventory is configured"))
    selected <- configured(d, source.controller).map(Consequence.success)
      .getOrElse(F.invalid("No qualification inventory covers this exact Step or Phase"))
    required <- _required_c(source, d)
    order = _effective_order(source.controller, selected)
    _ <- combinedC(required, selected.checks, order)
    candidate <- source.candidate.payload.candidate.map(Consequence.success).getOrElse(F.invalid("Qualification candidate is absent"))
    host <- hostC(core)
    t = Target(source.from.identity.value, source.from.definition.workflowIdentity.value,
      source.from.definition.workflowRevision.value, source.session.participantIdentity, source.from.revision.value,
      source.controller.plan.identity, source.controller.plan.revision, scope(source.controller), source.controller.generation,
      candidate, source.candidate.record.revision.value, policy.identity, policy.revision, host.noSpaces, required, selected.checks, order)
    _ <- if (targetValid(t)) Consequence.unit else F.invalid("Qualification target is invalid")
  } yield t

  def describeC(source: Source, d: F.Declaration, core: ActionCall.Core): Consequence[V.GoalPhaseQualificationDescriptionResult] = for {
    t <- targetC(source, d, core)
    _ <- GoalPhaseNativeValidation.qualificationUnstartedC(source.session, d, core, source.candidate, source.controller, source.from)
  } yield V.GoalPhaseQualificationDescriptionResult(t.sessionId, "selection-required",
    "Select the exact configured checks and captured execution order; ordinary Advance owns checks, independent review and closing.", targetRecord(t), selectOperation)

  def selectC(source: Source, d: F.Declaration, core: ActionCall.Core,
    input: V.GoalPhaseQualificationSelectionInput): Consequence[V.GoalPhaseQualificationSelectionResult] = for {
    _ <- if (source.from == source.session.current) Consequence.unit else F.invalid("Qualification frontier is stale")
    actual <- targetC(source, d, core)
    supplied <- targetC(input.target)
    _ <- if (input.sessionId == actual.sessionId && supplied == actual &&
        input.checkIdentities.toVector == actual.supplemental.map(_.identity)) Consequence.unit
      else F.invalid("Qualification selection crosses its target, inventory, order or original required checks")
    _ <- GoalPhaseNativeValidation.qualificationUnstartedC(source.session, d, core, source.candidate, source.controller, source.from)
    _ <- _append_c(source, d, core, actual)
  } yield V.GoalPhaseQualificationSelectionResult(input.sessionId, true, "selected",
    "Exact qualification inventory and execution order retained; separate ordinary Advance owns execution. No process authority was granted.")

  private def _append_c(source: Source, d: F.Declaration, core: ActionCall.Core, target: Target): Consequence[Unit] = for {
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits(validationStage(source.controller),
        "qualification-selected", validationStage(source.controller))) Consequence.unit else F.invalid("Qualification transition is absent from CML")
    adapter <- source.session.storage.bindMechanicalC(F.advanceOperation, codec)
    _ <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, reference(source.from), source.from,
      source.from.revision, F.history(source.from, "phase." + validationStage(source.controller), cause(source.from)),
      TypedValue(codec.typeIdentity, Selection(target))),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield ()

  private[admission] def automaticReleaseC(source: Source, d: F.Declaration, core: ActionCall.Core,
    previous: Option[GoalPhaseNativeValidation.Saved],
    dependencies: GoalPhaseNativeWorkContinuation.DependencyChain): Consequence[R.Resolution] = {
    val state = source.controller
    if (state.stage != O.Stage.PhaseValidation || !state.releaseRepairActive ||
        source.from != source.session.current || source.from.suspension.nonEmpty ||
        source.from.causation.value.startsWith("ordered-qualification-selected:") ||
        configured(d, state).nonEmpty || d.phaseDependencyValidation.nonEmpty || dependencies.acceptedSources.nonEmpty ||
        source.candidate.payload.stagedPaths.isEmpty ||
        !noConsumption(source.candidate.payload)) Consequence.success(R.Resolution.Ordinary)
    else for {
      required <- _required_c(source, d)
      selection <- if (required.exists(_.metadata.nonEmpty)) Consequence.success(R.Resolution.Ordinary)
        else R.resolveC(source, d, core, required, previous)
      _ <- selection match {
        case R.Resolution.Focused(focused, prior) => for {
          candidate <- source.candidate.payload.candidate.map(Consequence.success)
            .getOrElse(F.invalid("Release TestOnly candidate is absent"))
          target = Target(source.from.identity.value, source.from.definition.workflowIdentity.value,
            source.from.definition.workflowRevision.value, source.session.participantIdentity, source.from.revision.value,
            state.plan.identity, state.plan.revision, scope(state), state.generation, candidate,
            source.candidate.record.revision.value, R.policyIdentity, "1", focused.capture,
            required, focused.programs.map(_.check), Some(focused.order), prior)
          _ <- if (targetValid(target)) Consequence.unit else F.invalid("Release TestOnly selection is invalid")
          _ <- GoalPhaseNativeValidation.qualificationUnstartedC(source.session, d, core, source.candidate, state, source.from)
          _ <- _append_c(source, d, core, target)
        } yield ()
        case _ => Consequence.unit
      }
    } yield selection
  }

  private[admission] def retainedRequiredMatches(state: O.State, captured: Vector[Check]): Boolean = {
    val expected = if (state.cursor == state.plan.steps.size) state.phaseValidationChecks else state.stepValidationChecks
    captured.map(_.identity) == expected
  }

  private def _historical_target_c(source: Source, captured: Target): Consequence[Target] = for {
    _ <- if (source != null && source.from.lifecycle == Lifecycle.Active && source.from.suspension.isEmpty &&
        source.from.currentProgression.contains(ProgressionReference("phase." + validationStage(source.controller))) &&
        source.controller.stage.toString == validationStage(source.controller) &&
        noConsumption(source.candidate.payload) && triageCompatible(source.controller) && targetValid(captured)) Consequence.unit
      else F.invalid("Historical qualification requires its active unsuspended exact Validation source")
    _ <- if (retainedRequiredMatches(source.controller, captured.required)) Consequence.unit
      else F.invalid("Historical qualification changes the checks selected at its actual Validation frontier")
    candidate <- source.candidate.payload.candidate.map(Consequence.success).getOrElse(F.invalid("Historical qualification candidate is absent"))
  } yield Target(source.from.identity.value, source.from.definition.workflowIdentity.value,
    source.from.definition.workflowRevision.value, source.session.participantIdentity, source.from.revision.value,
    source.controller.plan.identity, source.controller.plan.revision, scope(source.controller), source.controller.generation,
    candidate, source.candidate.record.revision.value, captured.policyIdentity, captured.policyRevision,
    captured.hostPlan, captured.required, captured.supplemental, captured.executionOrder, captured.priorReleaseFull)

  private def _required_c(source: Source, d: F.Declaration): Consequence[Vector[Check]] =
    GoalPhaseNativeValidation.selectedChecksC(d, source.controller.plan,
      source.controller.plan.steps.lift(source.controller.cursor).map(_.identity),
      source.controller.phaseFixCheckDeferral.nonEmpty, source.controller.stepFixCheckSuppression,
      source.controller.phaseFixCheckOmitted)

  private def _effective_order(state: O.State, selected: Scope): Option[Vector[String]] = {
    val omitted = if (state.phaseFixCheckDeferral.nonEmpty) state.phaseFixCheckOmitted
      else state.stepFixCheckSuppression.getOrElse(Vector.empty)
    selected.executionOrder.map(_.filterNot(omitted.contains))
  }

  def retainedC(source: Source, d: F.Declaration, core: ActionCall.Core, historyOnly: Boolean = false): Consequence[Saved] = for {
    adapter <- source.session.storage.bindMechanicalC(F.advanceOperation, codec)
    retained <- adapter.loadRetainedC(reference(source.from))(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("Qualification history has no retained selection")))
    captured = retained.receipt.payload.value.target
    _ <- if (!R.automatic(captured) || (source.controller.releaseRepairActive &&
      source.controller.stage == O.Stage.PhaseValidation)) Consequence.unit
      else F.invalid("Automatic TestOnly selection crosses its Release repair")
    saved = retained.receipt.next
    historical = historyOnly || saved.revision.value < source.session.current.revision.value
    t <- if (historical || R.automatic(captured)) _historical_target_c(source, captured) else targetC(source, d, core)
    _ <- captured.priorReleaseFull.fold(Consequence.unit)(GoalPhaseNativeValidation.retainedReleaseFullC(
      source.session, core, source.from, captured.required, captured.scope, _))
    actual <- GoalPhaseNativeHistory.prefixC(source.session.current, saved.revision)
    expected <- source.from.appendC(source.from.revision,
      F.history(source.from, "phase." + validationStage(source.controller), cause(source.from)))
    _ <- if (actual == saved && expected == saved && retained.receipt.payload.value == Selection(t)) Consequence.unit
      else F.invalid("Qualification selection crosses its exact native predecessor or host inventory")
  } yield Saved(saved, Selection(t))

  /** Validation acquires only the exact immediately preceding native selection.
    * No caller-provided payload or declaration can replace the stored proof.
    */
  def forValidationC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, state: O.State, frontier: InstanceRecord,
    historyOnly: Boolean = false): Consequence[Option[Selection]] =
    if (!frontier.causation.value.startsWith("ordered-qualification-selected:")) Consequence.success(None)
    else for {
      predecessor <- GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(frontier.revision.value - 1))
      retained <- retainedC(Source(session, predecessor, state, candidate), d, core, historyOnly)
      _ <- if (retained.record == frontier) Consequence.unit else F.invalid("Qualification source frontier is crossed")
    } yield Some(retained.selection)

  def originalPrimary(payload: GoalPhaseNativeValidation.Payload): Vector[Check] = {
    val primary = payload.selected.filter(_.dependency.isEmpty)
    payload.qualification.fold(primary)(q => primary.filter(c => q.target.required.exists(_.identity == c.hostIdentity.getOrElse(c.identity))))
  }
  def requiredIdentities(payload: GoalPhaseNativeValidation.Payload): Vector[String] =
    payload.qualification.filter(_.target.priorReleaseFull.nonEmpty)
      .fold(GoalPhaseNativeMetadata.declaredIdentities(originalPrimary(payload)))(_.target.required.map(_.identity))
  def payloadValid(payload: GoalPhaseNativeValidation.Payload): Boolean = payload.qualification != null &&
    payload.qualification.forall { q =>
      q != null && targetValid(q.target) && payload.selected != null && {
        val t = q.target
        val declared = GoalPhaseNativeMetadata.declaredIdentities(payload.selected)
        val requested = orderedChecks(t)
        val combined = requested.map(_.identity)
        val prefix = requested.takeWhile(_.metadata.isEmpty).map(_.identity)
        payload.assessment != null && !payload.assessment.exists(_.branch == "triage") &&
          payload.candidate == t.candidate && payload.step == t.scope &&
          payload.sourceRevision == (t.frontierRevision + 1).toString &&
          payload.dependency.isEmpty && payload.dependencySource.isEmpty && payload.sourceConsumption.isEmpty &&
          (declared == combined || (declared == prefix && !payload.outcome.contains("passed")))
      }
    }

  private def _matches_current(d: F.Declaration, state: O.State, selected: Scope,
    saved: GoalPhaseNativeValidation.Saved,
    release: Option[GoalPhaseNativeReleaseClosure.Saved] = None): Boolean = {
    val p = saved.payload
    p.outcome.contains("passed") &&
      p.qualification.exists(q => q.target.supplemental == selected.checks &&
        q.target.executionOrder == _effective_order(state, selected) && q.target.scope == scope(state) &&
        (if (_after_release_commit(state)) release.exists(_matches_release(d, state, saved, q.target, _))
         else state.candidate.contains(q.target.candidate)) &&
        d.qualificationPolicy.exists(policy => policy.identity == q.target.policyIdentity && policy.revision == q.target.policyRevision)) &&
      GoalPhaseNativeValidation.successful(p.receipts, p.selected)
  }

  private def _receipt(saved: GoalPhaseNativeValidation.Saved): String =
    saved.record.identity.value + ":ordered-validation:" + saved.payload.sourceRevision + ":validation"

  private def _review_matches(d: F.Declaration, state: O.State, saved: GoalPhaseNativeValidation.Saved): Boolean =
    state.cursor == state.plan.steps.size && state.checksReceipt.contains(_receipt(saved)) &&
      payloadValid(saved.payload) && saved.payload.receipts.size == saved.payload.selected.size &&
      saved.payload.qualification.exists { selection =>
        val target = selection.target
        target.sessionId == saved.record.identity.value && target.planIdentity == state.plan.identity &&
          GoalPhaseNativeValidation.selectedChecksC(d, state.plan, None, state.phaseFixCheckDeferral.nonEmpty,
            state.stepFixCheckSuppression, state.phaseFixCheckOmitted).toOption.contains(target.required)
      }

  private def _retained_generation(state: O.State, saved: GoalPhaseNativeValidation.Saved): Boolean =
    saved.reviewQualification.contains(RetainedReview(saved.record.identity.value, _receipt(saved),
      state.plan.revision, state.generation))

  private def _retained_matches(d: F.Declaration, state: O.State, saved: GoalPhaseNativeValidation.Saved): Boolean =
    _retained_generation(state, saved) && _review_matches(d, state, saved)

  private def _step_review_matches(d: F.Declaration, state: O.State, saved: GoalPhaseNativeValidation.Saved): Boolean =
    state.plan.steps.lift(state.cursor).exists { step =>
      state.checksReceipt.contains(_receipt(saved)) && payloadValid(saved.payload) &&
        saved.payload.qualification.exists { selection =>
          val target = selection.target
          target.sessionId == saved.record.identity.value && target.planIdentity == state.plan.identity &&
            target.planRevision == state.plan.revision && target.scope == step.identity &&
            GoalPhaseNativeValidation.selectedChecksC(d, state.plan, Some(step.identity),
              stepFixCheckSuppression = state.stepFixCheckSuppression).toOption.contains(target.required)
        }
    }

  private def _after_release_commit(state: O.State): Boolean =
    state.stage == O.Stage.PhaseClosing && state.releaseCommit.nonEmpty

  private[admission] def releaseKeepsValidationCandidate(validated: O.Snapshot, current: O.Snapshot,
    receipt: GoalPhaseNativeReleaseClosure.Payload): Boolean =
    receipt.input.candidate == validated && receipt.input.reviewedCandidate.forall(_ == validated) &&
      receipt.parent.head == validated.head && receipt.commit.exists(commit =>
        commit.parent == validated.head && commit.tree == validated.tree && commit.identity != validated.head &&
          current == O.Snapshot(commit.identity, commit.tree))

  // The cursor supplies this only after replay verified the adjacent release
  // commit receipts and applied the native ReleaseCommitObserved transition.
  private def _matches_release(d: F.Declaration, state: O.State, saved: GoalPhaseNativeValidation.Saved,
    target: Target, release: GoalPhaseNativeReleaseClosure.Saved): Boolean = {
    val input = release.payload.input
    release.record.identity == saved.record.identity && release.record.revision.value > saved.record.revision.value &&
      input.instance == target.sessionId && input.plan == state.plan && input.base == state.base &&
      input.completed == state.completed && state.reviewEvidence.contains(input.review) &&
      release.payload.commit == state.releaseCommit && _review_matches(d, state, saved) &&
      state.candidate.exists(releaseKeepsValidationCandidate(target.candidate, _, release.payload))
  }

  private[admission] def retainedReviewProgramsMatch(target: Target, current: Json): Boolean = {
    val workspaces = orderedChecks(target).map(_.workspaceIdentity).toSet
    def _projection_(plan: Json, rows: String, key: String): Option[Vector[Json]] =
      plan.hcursor.get[Vector[Json]](rows).toOption.map(_.filter(row =>
        row.hcursor.get[String](key).toOption.exists(workspaces.contains))).filter(values =>
        values.flatMap(_.hcursor.get[String](key).toOption).toSet == workspaces)
    io.circe.parser.parse(target.hostPlan).toOption.exists { previous =>
      Vector("sbtPrograms" -> "target", "workspaces" -> "identity").forall { case (rows, key) =>
        _projection_(previous, rows, key).exists(value => _projection_(current, rows, key).contains(value))
      }
    }
  }

  private[admission] def retainedReleaseProgramsMatch(target: Target, current: Vector[R.Program]): Boolean =
    R.captured(target).exists(_.forall(current.contains))

  private def _automatic_validation_matches(d: F.Declaration, state: O.State,
    saved: GoalPhaseNativeValidation.Saved, target: Target): Boolean =
    R.automatic(target) && target.scope == scope(state) && _review_matches(d, state, saved) &&
      saved.payload.outcome.contains("passed") &&
      GoalPhaseNativeValidation.successful(saved.payload.receipts, saved.payload.selected)

  private def _automatic_release_matches(d: F.Declaration, state: O.State, saved: GoalPhaseNativeValidation.Saved,
    target: Target, release: Option[GoalPhaseNativeReleaseClosure.Saved], core: ActionCall.Core): Boolean =
    (target.generation == state.generation || _retained_matches(d, state, saved)) &&
      _automatic_validation_matches(d, state, saved, target) &&
      (if (_after_release_commit(state)) release.exists(_matches_release(d, state, saved, target, _))
       else state.candidate.contains(target.candidate)) &&
      R.programsC(d, core).toOption.exists(retainedReleaseProgramsMatch(target, _))

  def satisfied(d: F.Declaration, state: O.State, validation: Option[GoalPhaseNativeValidation.Saved],
    core: ActionCall.Core, release: Option[GoalPhaseNativeReleaseClosure.Saved] = None): Boolean = configured(d, state) match {
    case None if Set(O.Stage.Review, O.Stage.Closing)(state.stage) =>
      validation.forall(_.payload.qualification.forall(_.target.generation == state.generation))
    case None => !Set(O.Stage.PhaseReview, O.Stage.PhaseClosing)(state.stage) || validation.forall(saved =>
      saved.payload.qualification.forall(q =>
        (q.target.generation == state.generation && !_after_release_commit(state)) ||
          _automatic_release_matches(d, state, saved, q.target, release, core)))
    case Some(selected) => validation.exists { saved =>
      _matches_current(d, state, selected, saved, release) && saved.payload.qualification.exists { q =>
        val samegeneration = q.target.generation == state.generation
        val carried = state.stage match {
          case O.Stage.Review | O.Stage.Closing => _retained_generation(state, saved) && _step_review_matches(d, state, saved)
          case O.Stage.PhaseReview | O.Stage.PhaseClosing => _retained_matches(d, state, saved)
          case _ => false
        }
        (samegeneration || carried) && ((samegeneration && !_after_release_commit(state)) ||
          hostC(core).toOption.exists(retainedReviewProgramsMatch(q.target, _)))
      }
    }
  }

  /** The recorded Human resumption carries only the validation for this Step. */
  def retainStepReview(d: F.Declaration, before: O.State, after: O.State,
    saved: GoalPhaseNativeValidation.Saved, next: InstanceRecord, choice: String): GoalPhaseNativeValidation.Saved = {
    val continuation = choice == "ResumeAssignedWork" && before.stage == O.Stage.Decision && !before.documentDecision &&
      before.decisionSource.contains(O.Stage.Review) && after.stage == O.Stage.Review &&
      before.plan == after.plan && before.cursor == after.cursor && after.generation == before.generation + 1 &&
      before.candidate == after.candidate && before.checksReceipt == after.checksReceipt &&
      next.identity == saved.record.identity && next.revision.value > saved.record.revision.value
    if (continuation && _step_review_matches(d, before, saved) &&
        configured(d, before).exists(_matches_current(d, before, _, saved)) &&
        (saved.payload.qualification.exists(_.target.generation == before.generation) ||
          _retained_generation(before, saved)))
      saved.copy(reviewQualification = Some(RetainedReview(next.identity.value, _receipt(saved),
        after.plan.revision, after.generation)))
    else saved
  }

  /** Called only while reading the actual accepted ordered-Human completion. The
    * original typed validation record is left unchanged.
    */
  def retainPhaseReview(d: F.Declaration, before: O.State, after: O.State,
    saved: GoalPhaseNativeValidation.Saved, next: InstanceRecord, choice: String,
    phaseDeferral: Boolean): GoalPhaseNativeValidation.Saved = {
    val reviewed = saved.payload.qualification.exists { q =>
      val selection = configured(d, before) match {
        case Some(scope) => _matches_current(d, before, scope, saved)
        case None => phaseDeferral && before.candidate.contains(q.target.candidate) &&
          _automatic_validation_matches(d, before, saved, q.target)
      }
      selection && ((q.target.generation == before.generation && q.target.planRevision == before.plan.revision) ||
        _retained_matches(d, before, saved))
    }
    val continuation = if (phaseDeferral && choice == "AdoptPlanRevision")
      O.phaseAcceptanceDeferralConditionsC(before.plan, after.plan).isSuccess
      else choice == "ResumeAssignedWork" && before.plan == after.plan
    if (continuation && next.identity == saved.record.identity && saved.record.revision.value < next.revision.value &&
        before.stage == O.Stage.Decision && !before.documentDecision && before.decisionSource.contains(O.Stage.PhaseReview) &&
        after.stage == O.Stage.PhaseReview && after.generation == before.generation + 1 &&
        before.candidate == after.candidate && before.checksReceipt == after.checksReceipt &&
        reviewed && _review_matches(d, before, saved) && _review_matches(d, after, saved))
      saved.copy(reviewQualification = Some(RetainedReview(next.identity.value, _receipt(saved),
        after.plan.revision, after.generation)))
    else saved
  }

  /** Existing authorized business Resource reader; no target-sized argv is required. */
  private def inputForCallC[A: ValueReader](incoming: Request, call: ActionCall.Core,
    keys: Set[String]): Consequence[A] = {
    final class Reader extends ProcedureActionCall {
      val core = call
      def readInputC: Consequence[A] = for {
        source <- GoalPhasePrerequisitePublicationRecovery.resourceInputC(incoming)
        record <- NativeWorkflowResourceInput.readC(source, reference => read_resource_text(reference, Some(UTF_8))
          .flatMap(GoalPhasePrerequisitePublicationRecovery.validateBusinessTextC))
        value <- GoalPhasePrerequisitePublicationRecovery.businessRecordC[A](record, keys)
      } yield value
      def execute(): Consequence[OperationResponse] = F.invalid("Qualification input reader is not an Operation")
    }
    new Reader().readInputC
  }
  def descriptionForCallC(request: Request, core: ActionCall.Core): Consequence[V.GoalPhaseQualificationDescriptionInput] =
    inputForCallC[V.GoalPhaseQualificationDescriptionInput](request, core, Set("sessionId"))
  def selectionForCallC(request: Request, core: ActionCall.Core): Consequence[V.GoalPhaseQualificationSelectionInput] =
    inputForCallC[V.GoalPhaseQualificationSelectionInput](request, core, Set("sessionId", "target", "checkIdentities"))

  def operations(port: GoalPhaseNativeWorkContinuation.Port): Vector[spec.OperationDefinition] =
    Vector(new Operation(true, port), new Operation(false, port))
  private final class Operation(describe: Boolean, port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (describe)
      SmWorkflowComponent.GoalPhaseServiceService.DescribeGoalPhaseQualificationOperation
      else SmWorkflowComponent.GoalPhaseServiceService.SelectGoalPhaseQualificationOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request != null && request.service.contains("GoalPhaseService") &&
          request.operation == (if (describe) describeOperation else selectOperation))
        Consequence.success(Action(request, describe, port))
      else F.invalid("Qualification Operation identity differs")
  }
  private final case class Action(request: Request, describe: Boolean,
    port: GoalPhaseNativeWorkContinuation.Port) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = if (describe) for {
        input <- descriptionForCallC(Action.this.request, core)
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.sessionId))
        result <- port.describeQualificationC(input.sessionId, core.copy(executionContext = context))
      } yield NativeWorkflowOperationOutput.response(result)
      else for {
        input <- selectionForCallC(Action.this.request, core)
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(input.sessionId))
        result <- port.selectQualificationC(input, core.copy(executionContext = context))
      } yield NativeWorkflowOperationOutput.response(result)
    }
  }
}
