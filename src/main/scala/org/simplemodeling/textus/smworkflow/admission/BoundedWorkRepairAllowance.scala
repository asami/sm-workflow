package org.simplemodeling.textus.smworkflow.admission

import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import BoundedWorkRuntime.*

/** Admits one completed native Repair beyond its original automatic limit.
  * @since   Dec.  2, 2026
  * @version Dec. 15, 2026
  */
private[smworkflow] object BoundedWorkRepairAllowance {
  final class Allowance private[BoundedWorkRepairAllowance] (original: StandaloneFixExecution.Work, limit: Int) {
    def limitForC(work: StandaloneFixExecution.Work): Consequence[Int] =
      if (work == original && work.kind == "Repair")
        Consequence.success(limit)
      else Consequence.stateConflict("Scoped repair allowance crosses its original Task work state")
  }

  final case class Basis(frontierRevision: Long, original: Payload, resumed: Payload)

  def delegateSourceC(storage: WorkflowComponentStorage, current: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[Unit] = {
    val run = DelegateTaskNativeRun
    val owner = core.component.get.core.instanceId.canonicalKey
    val session = current.identity.value
    val revision = current.revision.value
    DelegateTaskRepairContinuation.scopedBasis(payload, owner, session, revision)
      .fold(run.invalid(_), {
        case Some(basis) if revision == basis.frontierRevision + 1L && payload.asJson == basis.resumed.asJson =>
          _original_c(run, storage, session, basis, core)
        case _ => run.invalid("Scoped repair issuance requires its exact admitted checkpoint")
      })
  }

  def delegateWindowC(storage: WorkflowComponentStorage, current: InstanceRecord, payload: Payload,
    core: ActionCall.Core): Consequence[Unit] = {
    val run = DelegateTaskNativeRun
    val owner = core.component.get.core.instanceId.canonicalKey
    val session = current.identity.value
    val revision = current.revision.value
    DelegateTaskRepairContinuation.windowBasis(payload, owner, session, revision).fold(run.invalid(_), {
      case Some(basis) if revision > basis.frontierRevision && payload.state.automaticCount < payload.state.effectiveRepairLimit =>
        for {
          original <- run.loadCheckpointC(storage, session, basis.frontierRevision, core)
          adopted <- run.loadCheckpointC(storage, session, basis.frontierRevision + 1L, core)
          _ <- if (original.asJson == basis.original.asJson && adopted.asJson == basis.resumed.asJson &&
            (if (DelegateTaskRepairContinuation.startsWindow(payload))
            revision == basis.frontierRevision + 1L && payload.asJson == adopted.asJson else true)) Consequence.unit
            else run.invalid("Repair window issuance crosses its admitted checkpoint")
        } yield ()
      case _ => run.invalid("Repair issuance requires an admitted window with remaining allowance")
    })
  }

  def completionC(run: BoundedWorkNativeRun, storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core, work: StandaloneFixExecution.Work): Consequence[Option[Allowance]] = for {
    revision <- work.sourceRevision.toLongOption.map(Consequence.success)
      .getOrElse(run.invalid("Scoped repair completion has no canonical source revision"))
    instances <- storage.bindInstancesC()(using core.executionContext)
    canonical <- instances.loadC(current.identity)(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(run.invalid("Scoped repair completion has no current canonical native frontier")))
    expected <- WorkflowInstanceRecordJsonV1.encodeC(current)
    observed <- WorkflowInstanceRecordJsonV1.encodeC(canonical)
    _ <- if (observed == expected) Consequence.unit
      else run.invalid("Scoped repair completion differs from its current canonical native frontier")
    _ <- WorkflowForceClosure.requireOpenC(current)
    _ <- if (current.identity.value == work.session && current.lifecycle == Lifecycle.Active &&
      current.suspension.isEmpty && current.revision.value == revision + 2L &&
      current.causation.value.startsWith("standalone-completed:" + revision + ":")) Consequence.unit
      else run.invalid("Scoped repair allowance requires the exact native submitted completion")
    payload <- run.loadPayloadC(storage, work.session, revision, core)
    owner = core.component.get.core.instanceId.canonicalKey
    basis <- (if (run.delegation) DelegateTaskRepairContinuation.scopedBasis(payload, owner, work.session, revision)
      else GoalTaskRepairContinuation.scopedBasis(payload, owner, work.session, revision))
      .fold(run.invalid(_), Consequence.success)
    allowance <- basis match {
      case Some(value) if work.kind == "Repair" => for {
        _ <- if (work.state == payload.state &&
          ((revision == value.frontierRevision + 1L && payload.asJson == value.resumed.asJson) ||
            (!run.delegation && _goal_task_no_send(payload, value, work.session, revision)))) Consequence.unit
          else run.invalid("Scoped repair completion crosses its admitted original source, candidate or generation")
        _ <- _original_c(run, storage, work.session, value, core)
      } yield Some(new Allowance(work, work.state.automaticCount + 1))
      case _ => Consequence.success(Option.empty[Allowance])
    }
  } yield allowance

  /** A renewal is checked for each exact native semantic completion. */
  def windowCompletionC(run: BoundedWorkNativeRun, storage: WorkflowComponentStorage, current: InstanceRecord,
    core: ActionCall.Core, work: StandaloneFixExecution.Work): Consequence[Option[Allowance]] = for {
    revision <- work.sourceRevision.toLongOption.map(Consequence.success)
      .getOrElse(GoalTaskNativeRun.invalid("Window completion has no source revision"))
    instances <- storage.bindInstancesC()(using core.executionContext)
    canonical <- instances.loadC(current.identity)(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(GoalTaskNativeRun.invalid("Window completion has no native frontier")))
    expected <- WorkflowInstanceRecordJsonV1.encodeC(current)
    observed <- WorkflowInstanceRecordJsonV1.encodeC(canonical)
    _ <- if (expected == observed && current.identity.value == work.session &&
      current.lifecycle == Lifecycle.Active && current.suspension.isEmpty &&
      current.revision.value == revision + 2L &&
      current.causation.value.startsWith("standalone-completed:" + revision + ":") && work.kind == "Repair")
      Consequence.unit else GoalTaskNativeRun.invalid("Window completion crosses its exact native work frontier")
    _ <- WorkflowForceClosure.requireOpenC(current)
    payload <- run.loadPayloadC(storage, work.session, revision, core)
    _ <- if (payload.state == work.state) Consequence.unit
      else GoalTaskNativeRun.invalid("Window completion differs from its retained work")
    limit <- if (run.delegation) DelegateTaskRepairContinuation.retainedWindowLimitC(storage, current, payload,
      core.component.get.core.instanceId.canonicalKey, core)
      else GoalTaskRepairContinuation.retainedWindowLimitC(storage, current, payload,
        core.component.get.core.instanceId.canonicalKey, core, run)
    _ <- if (work.state.automaticCount < limit) Consequence.unit
      else GoalTaskNativeRun.invalid("Renewed Task repair window is exhausted")
  } yield Some(new Allowance(work, limit))

  private def _original_c(run: BoundedWorkNativeRun, storage: WorkflowComponentStorage, session: String,
    basis: Basis, core: ActionCall.Core): Consequence[Unit] =
    run.loadPayloadC(storage, session, basis.frontierRevision, core).flatMap { original =>
      if (original.asJson == basis.original.asJson) Consequence.unit
      else run.invalid("Scoped repair target differs from its canonical original checkpoint")
    }

  // GoalTask may retain a preflight no-send checkpoint before issuing Repair.
  private def _goal_task_no_send(payload: Payload, basis: Basis, session: String, revision: Long): Boolean = {
    val expectedPayload = basis.resumed
    payload.includedAi.exists { attempt =>
      val boundary = attempt.boundary
      val state = expectedPayload.state
      val size = attempt.limitBytes.map(limit => ", limit=" + limit + " bytes" +
        attempt.observedBytes.fold("")(observed => ", observed lower bound=" + observed + " bytes")).getOrElse("")
      val message = "Repair Provider not dispatched; Codex selected (" + attempt.reason.code + size + ")"
      attempt.status == BoundedWorkIncludedAi.Status.NoSend &&
        attempt.reason != BoundedWorkIncludedAi.Reason.ProviderSelected &&
        attempt.origin.isEmpty && attempt.evidence.isEmpty && attempt.reply.isEmpty && attempt.resultRevision == 0L &&
        boundary.session == session && boundary.scope == state.input && boundary.stage == "Repair" &&
        boundary.participant == state.participant && boundary.root == expectedPayload.root &&
        boundary.branch == expectedPayload.branch && boundary.head == expectedPayload.baseHead &&
        boundary.tree == state.candidate.map(_.tree) && boundary.generation == state.generation &&
        boundary.sourceRevision == basis.frontierRevision + 1L &&
        boundary.semanticReference == state.semanticReference && boundary.reviewReference == state.reviewReference &&
        boundary.checks == state.receipts.map(_.identity) && revision == boundary.sourceRevision + 1L &&
        payload.state.message == message &&
        payload.copy(state = payload.state.copy(message = state.message), includedAi = expectedPayload.includedAi) == expectedPayload
    }
  }
}
