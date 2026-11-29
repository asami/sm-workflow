package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Json}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.Program
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O

/** Retains the host's Step FixCheck policy at a candidate's validation frontier.
  * @since   Nov. 29, 2026
  * @version Nov. 29, 2026
  */
private[smworkflow] object GoalPhaseStepFixCheckSuppression {
  val causationPrefix = "ordered-step-fix-check-suppressed:"

  final case class Selection(plan: String, planRevision: String, step: String, generation: Long,
    candidate: O.Snapshot, omitted: Vector[String], configurationKey: String) derives Codec.AsObject

  val codec = new WorkflowResultJsonV1.PayloadCodec[Selection] {
    val typeIdentity = "GoalPhaseStepFixCheckSuppression"
    def encode(value: Selection): Json = value.asJson
    def decode(value: Json): Either[String, Selection] =
      value.as[Selection].left.map(_.message).flatMap(selection => Either.cond(
        selection.asJson == value && _keys(selection.configurationKey), selection, "Invalid retained Step FixCheck selection"))
  }

  private val _keys = Set("sm-workflow.fix-check", "sm-workflow.goal-phase.fix-check-all", "sm-workflow.goal-phase.step.fix-check")

  def configuration(d: F.Declaration): Option[String] =
    if (!d.workflowFixCheck) Some("sm-workflow.fix-check")
    else if (!d.phaseFixCheckAll) Some("sm-workflow.goal-phase.fix-check-all")
    else Option.when(!d.stepFixCheck)("sm-workflow.goal-phase.step.fix-check")

  def omitted(ids: Vector[String], checks: Vector[GoalPhaseNativeValidation.Check]): Vector[String] =
    ids.filter(id => checks.find(_.identity == id).fold(id == "fix-check")(_.kind == WorkflowSbtValidation.Kind.FixCheck))

  def configured(d: F.Declaration, state: O.State): Option[Selection] = for {
    key <- configuration(d)
    step <- state.plan.steps.lift(state.cursor)
    candidate <- state.candidate
    removed = omitted(step.checks, d.validationPolicy.toVector.flatMap(_.checks))
    if removed.nonEmpty || step.actionPolicy.exists(_.scalaLint == "required")
  } yield Selection(state.plan.identity, state.plan.revision, step.identity, state.generation, candidate, removed, key)

  def appendC(session: F.Session, d: F.Declaration, core: ActionCall.Core, from: InstanceRecord,
    state: O.State, selected: Selection): Consequence[(InstanceRecord, O.State)] = for {
    _ <- if (from == session.current && configured(d, state).contains(selected)) Consequence.unit
      else F.invalid("Step FixCheck selection does not match its current host policy and frontier")
    next <- _state_c(from, state, selected)
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits("Validation", "step-fix-check-suppressed", "Validation"))
      Consequence.unit else F.invalid("Step FixCheck selection is not a declared GoalPhase transition")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    retained <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(from), from,
      from.revision, _history(from), TypedValue(codec.typeIdentity, selected)),
      ConsequenceT.pure[[X] =>> Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield retained.receipt.next -> next

  def retainedC(session: F.Session, core: ActionCall.Core, from: InstanceRecord,
    state: O.State): Consequence[(InstanceRecord, O.State)] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    retained <- adapter.loadRetainedC(_reference(from))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Step FixCheck history has no retained selection")))
    next <- _state_c(from, state, retained.receipt.payload.value)
    expected <- from.appendC(from.revision, _history(from))
    actual <- GoalPhaseNativeHistory.prefixC(session.current, expected.revision)
    _ <- if (actual == expected && retained.receipt.next == expected) Consequence.unit
      else F.invalid("Retained Step FixCheck selection crosses its actual predecessor")
  } yield actual -> next

  private def _state_c(from: InstanceRecord, state: O.State, selected: Selection): Consequence[O.State] =
    if (from.currentProgression.contains(ProgressionReference("phase.Validation")) && from.suspension.isEmpty &&
        selected.plan == state.plan.identity && selected.planRevision == state.plan.revision &&
        state.plan.steps.lift(state.cursor).exists(_.identity == selected.step) &&
        selected.generation == state.generation && state.candidate.contains(selected.candidate))
      state.suppressStepFixCheckC(selected.omitted)
    else F.invalid("Step FixCheck selection crosses its actual Plan, Step or candidate")

  private def _reference(from: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(from.identity.value + ":" + causationPrefix + from.revision.value, "1")

  private def _history(from: InstanceRecord): HistoryEntry =
    F.history(from, "phase.Validation", causationPrefix + from.revision.value)
}
