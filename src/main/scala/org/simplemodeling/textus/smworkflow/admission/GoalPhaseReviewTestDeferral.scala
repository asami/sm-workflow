package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Json}
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.Program
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import GoalPhaseNativeRun as F
import GoalPhaseNativeValidation as N
import GoalPhaseOrderedProgression as O
import GoalPhaseReviewFollowup as R
import GoalPhaseValidationRecovery.RecoveryTarget

/** Human direction to leave unresolved supplemental review tests to later work.
  * The unresolved check keeps its unknown outcome and never becomes a success.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  */
private[smworkflow] object GoalPhaseReviewTestDeferral {
  val choice = "DeferReviewTests"
  val causePrefix = "ordered-review-test-deferred:"
  val message = "DeferReviewTests leaves the listed supplemental review tests to later work. Their outcome stays unknown and is " +
    "never a success. The successful required checks return to an independent review of the same candidate, which receives the " +
    "deferral as a DEFERRED issue. Confirm that the earlier execution has ended before choosing it."

  final case class Direction(target: RecoveryTarget, participant: String, rationale: String,
    reference: ContextReference) derives Codec.AsObject
  final case class Saved(record: InstanceRecord, controller: O.State, validation: N.Saved, issues: GoalPhaseFixIssues.State)

  /** Only a wholly unresolved original supplemental selection is deferrable. */
  def suites(payload: N.Payload): Option[Vector[String]] = for {
    target <- payload.qualification.map(_.target)
    if payload.outcome.isEmpty && payload.dependency.isEmpty && target.supplemental.nonEmpty &&
      payload.receipts.size == target.required.size && payload.selected == target.required ++ target.supplemental
    programs <- R.captured(target).filter(_ => target.policyRevision == "1")
    names = programs.flatMap(_.classes)
    if R.suitesValid(names)
  } yield names

  def followed(current: InstanceRecord, pending: InstanceRecord): Boolean = current.history.exists(entry =>
    entry.revision.value == pending.revision.value + 1 && entry.causation.value == _cause(pending))

  def appendC(session: F.Session, d: F.Declaration, core: ActionCall.Core, controller: O.State,
    origin: Option[N.Saved], pending: N.Saved, issues: Option[GoalPhaseFixIssues.State],
    direction: Direction): Consequence[Saved] = for {
    _ <- if (session.current == pending.record) Consequence.unit else F.invalid("Review test deferral frontier is stale")
    saved <- _successor_c(session, controller, origin, pending, issues, direction)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    actual <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(pending.record), pending.record,
      pending.record.revision, _history(pending.record), TypedValue(_codec.typeIdentity, direction)),
      ConsequenceT.pure[[X] =>> Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
    _ <- if (actual.receipt.next == saved.record && actual.receipt.payload.value == direction) Consequence.unit
      else F.invalid("Review test deferral changed before it was retained")
  } yield saved

  def retainedC(session: F.Session, core: ActionCall.Core, controller: O.State, origin: Option[N.Saved],
    pending: N.Saved, issues: Option[GoalPhaseFixIssues.State]): Consequence[Saved] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    retained <- adapter.loadRetainedC(_reference(pending.record))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Review test deferral history has no retained direction")))
    saved <- _successor_c(session, controller, origin, pending, issues, retained.receipt.payload.value)
    actual <- GoalPhaseNativeHistory.prefixC(session.current, saved.record.revision)
    _ <- if (actual == saved.record && retained.receipt.next == saved.record) Consequence.unit
      else F.invalid("Retained review test deferral crosses its actual native predecessor")
  } yield saved

  private def _successor_c(session: F.Session, controller: O.State, origin: Option[N.Saved], pending: N.Saved,
    issues: Option[GoalPhaseFixIssues.State], direction: Direction): Consequence[Saved] = for {
    original <- origin.map(Consequence.success).getOrElse(F.invalid("Review test deferral has no original reviewed checks"))
    names <- suites(pending.payload).map(Consequence.success)
      .getOrElse(F.invalid("Review test deferral requires an unresolved original supplemental TestOnly selection"))
    source <- pending.payload.sourceRevision.toLongOption.map(value =>
      GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(value)))
      .getOrElse(F.invalid("Review test deferral has no original selection revision"))
    _ <- if (source.causation.value == R.causePrefix + original.record.revision.value &&
        original.payload.outcome.contains("passed") && original.payload.candidate == pending.payload.candidate &&
        original.payload.step == pending.payload.step && original.payload.receipts == pending.payload.receipts &&
        N.successful(original.payload.receipts, original.payload.selected)) Consequence.unit
      else F.invalid("Review test deferral crosses its original successful required checks")
    target = direction.target
    check = pending.payload.selected(pending.payload.receipts.size)
    _ <- if (GoalPhaseValidationRecovery.validTarget(target) && target.reviewTests.contains(names) &&
        target.sessionId == pending.record.identity.value && target.planIdentity == controller.plan.identity &&
        target.planRevision == controller.plan.revision && target.step == pending.payload.step &&
        target.candidate == pending.payload.candidate && target.sourceRevision == pending.payload.sourceRevision &&
        target.frontierRevision == pending.record.revision.value.toString && target.checkIdentity == check.identity &&
        target.checkOrdinal == check.ordinal && direction.participant == session.participantIdentity) Consequence.unit
      else F.invalid("Review test deferral crosses its exact described target")
    record <- pending.record.appendC(pending.record.revision, _history(pending.record))
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits(controller.stage.toString, "review-tests-deferred", "Review"))
      Consequence.unit else F.invalid("Review test deferral is not a declared GoalPhase transition")
    state <- controller.deferReviewTestsC(pending.payload.candidate,
      original.record.identity.value + ":ordered-validation:" + original.payload.sourceRevision + ":validation")
    deferred <- GoalPhaseFixIssues.deferReviewTestsC(issues, controller.plan.repository, pending.payload.step,
      R.captured(pending.payload.qualification.get.target).get.map(program => R.check(program) -> program.classes),
      direction.rationale, _reference(pending.record).identity)
  } yield Saved(record, state, original, deferred)

  private val _codec: WorkflowResultJsonV1.PayloadCodec[Direction] = new WorkflowResultJsonV1.PayloadCodec[Direction] {
    val typeIdentity = "GoalPhaseReviewTestDeferred"
    def encode(value: Direction): Json = value.asJson
    def decode(value: Json): Either[String, Direction] = value.as[Direction].left.map(_.message).flatMap(direction =>
      Either.cond(encode(direction) == value, direction, "Invalid retained review test deferral"))
  }
  private def _cause(from: InstanceRecord): String = causePrefix + from.revision.value
  private def _reference(from: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(from.identity.value + ":" + _cause(from), "1")
  private def _history(from: InstanceRecord): HistoryEntry = F.history(from, "phase.Review", _cause(from))
}
