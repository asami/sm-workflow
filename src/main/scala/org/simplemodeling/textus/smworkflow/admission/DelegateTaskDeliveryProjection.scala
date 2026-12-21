package org.simplemodeling.textus.smworkflow.admission

import io.circe.syntax.*
import java.net.URLEncoder
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.WorkflowContinuation
import BoundedWorkRuntime.Payload
import BoundedWorkRuntime.given
import StandaloneFixExecution as S
import S.given
import DelegateTaskNativeRun as N
import DelegateTaskScopeCorrection.{Checkpoint, given}

/** Read-only reconstruction of omitted derived references. The immutable
  * selected State and its actual successful/failed/unknown effects are never
  * rewritten. Only this distinct native projection material carries the view.
  * @since   Nov. 19, 2026
  *  version Nov. 19, 2026
  * @version Nov. 21, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object DelegateTaskDeliveryProjection {
  val materialKind = "bounded-derived-delivery"
  private def invalid[A](message: String): Consequence[A] =
    Consequence.stateConflict("DelegateTask delivery projection: " + message)

  /** Identifies the managed receipt, not a new Human authorization. The native
    * owner verifies its exact target and inventory before this is constructed. */
  private[admission] def receiptReference(checkpoint: Checkpoint, nextRevision: String): ContextReference = {
    receiptReference(checkpoint.target, nextRevision)
  }

  private[admission] def receiptReference(target: DelegateTaskScopeCorrection.Target, nextRevision: String): ContextReference = {
    val identity = Vector(target.sessionId, target.oldContinuationId)
      .map(URLEncoder.encode(_, "UTF-8")).mkString(":")
    ContextReference("sm-workflow-supersession:" + identity, nextRevision)
  }

  private[admission] def correctedC(input: S.Input, checkpoint: Checkpoint): Consequence[S.Input] =
    DelegateTaskScopeCorrection.correctedInputC(input, checkpoint.target.additionalOwnedPaths,
      checkpoint.target.submissionConditions).map(selected => _restore_(selected, _correction_references_(checkpoint)))

  private def _correction_references_(checkpoint: Checkpoint): Vector[ContextReference] =
    if (checkpoint.target.additionalOwnedPaths.isEmpty) Vector.empty
    else Vector(checkpoint.reference) ++ checkpoint.target.managedSuccessor.map(_.work)

  private def _restore_(input: S.Input, references: Vector[ContextReference]): S.Input =
    input.copy(sourceReferences = references.foldLeft(input.sourceReferences) { (prior, reference) =>
      if (prior.contains(reference)) prior else prior :+ reference
    })

  /** This pure reconciliation is called only after every checkpoint has been
    * read and authenticated through the native supersession owner below.
    */
  private[admission] def reconcileC(actual: S.Input, checkpoints: Vector[Checkpoint],
    amendments: Vector[DelegateTaskAcceptanceRevision.Amendment] = Vector.empty): Consequence[S.Input] = {
    checkpoints.headOption match {
      case None => S.inputC(actual).map(_ => actual)
      case Some(first) =>
        val initial = (first.target.business.state.input, Vector.empty[ContextReference],
          amendments.dropWhile(_.frontier < first.target.frontierRevision))
        for {
          accumulated <- checkpoints.foldLeft(Consequence.success(initial)) {
            case (prior, checkpoint) => for {
              previous <- prior
              (input, references, remaining) = previous
              (applyNow, later) = remaining.span(_.frontier < checkpoint.target.frontierRevision)
              expected <- DelegateTaskAcceptanceRevision.applyC(input, applyNow, first.target.sessionId, first.target.participant)
              _ <- if (_restore_(checkpoint.target.business.state.input, references) == expected)
                Consequence.unit else invalid("correction input does not continue the exact ordered admitted input")
              next <- correctedC(expected, checkpoint)
            } yield (next, (references ++ _correction_references_(checkpoint)).distinct, later)
          }
          (input, references, outstanding) = accumulated
          expected <- DelegateTaskAcceptanceRevision.applyC(input, outstanding, first.target.sessionId, first.target.participant)
          _ <- if (_restore_(actual, references) == expected) Consequence.unit
            else invalid("delivery differs by more than missing genuine correction references")
          _ <- S.inputC(expected)
        } yield expected
    }
  }

  /** Authenticate the actual ordered supersessions in a native history interval. */
  @SuppressWarnings(Array("scalafix:NoOptionGet"))
  private[admission] def checkpointsC(storage: WorkflowComponentStorage, current: InstanceRecord,
    source: InstanceRecord, payload: Payload, core: ActionCall.Core,
    afterRevision: Long): Consequence[Vector[(Checkpoint, String)]] = for {
    _ <- current.validateC
    _ <- source.validateC
    _ <- if (current.identity == source.identity && current.definition == source.definition &&
      source.revision.value <= current.revision.value && source.history == current.history.take(source.history.size))
      Consequence.unit else invalid("scope lineage crosses its native history prefix")
    adapter <- storage.bindWorkOrderSupersessionC(N.completionOperation, N.inputCodec, DelegateTaskScopeCorrection.checkpointCodec)
    issued <- storage.bindIssuedC(N.completionOperation, N.inputCodec)
    catalog <- WorkflowInstanceRecordJsonV1.catalogC(Vector(current.definition))
    entries = source.history.filter(entry => entry.revision.value > afterRevision &&
      entry.causation.value.startsWith(DelegateTaskScopeCorrection.resumeCause))
    retainedCheckpoints <- entries.foldLeft(Consequence.success(Vector.empty[(Checkpoint, String)])) { (prior, entry) => for {
      previous <- prior
      old = entry.causation.value.stripPrefix(DelegateTaskScopeCorrection.resumeCause)
      retained <- adapter.loadRetainedC(org.goldenport.cncf.workflow.ContinuationIdentity(old), current.identity)(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(invalid("native scope supersession is absent")))
      receipt = retained.receipt
      saved = receipt.payload
      target <- DelegateTaskScopeCorrection.targetC(saved.target.asJson.noSpaces)
      frontier <- WorkflowInstanceRecordJsonV1.decodeC(target.frontier.noSpaces, catalog)
      actual <- issued.loadC(org.goldenport.cncf.workflow.ContinuationIdentity(old))(using core.executionContext)
        .flatMap(_.map(Consequence.success).getOrElse(invalid("superseded original WorkOrder is absent")))
      wire <- WorkflowWorkOrderJsonV1.encodeC(actual, N.inputCodec).flatMap(raw =>
        io.circe.parser.parse(raw).fold(e => invalid(e.message), Consequence.success))
      work <- actual.current match {
        case order: WorkflowContinuation.WorkOrder[S.Work] if order.request.completionOperation == N.completionOperation =>
          order.request.input.map(value => Consequence.success(value.value)).getOrElse(invalid("original Work input is absent"))
        case _ => invalid("scope source is not an original DelegateTask WorkOrder")
      }
      revision <- work.sourceRevision.toLongOption.map(Consequence.success).getOrElse(invalid("invalid source revision"))
      business <- N.loadCheckpointC(storage, current.identity.value, revision, core)
      // The original checkpoint has verified its captures; the issued work and
      // supersession receipt carry their compact references.
      _ <- if (retained.current == current && receipt.identity.value == old &&
        receipt.nextRevision == entry.revision && receipt.sourceRevision == frontier.revision &&
        receipt.nextRevision == receipt.sourceRevision.next && frontier.revision.value == target.frontierRevision &&
        frontier.identity == current.identity && frontier.definition == current.definition &&
        frontier.history == source.history.take(frontier.history.size) &&
        target.componentInstance == core.component.get.core.instanceId.canonicalKey &&
        target.sessionId == current.identity.value && target.participant == payload.state.participant &&
        target.oldContinuationId == old && target.issued == wire && target.business.asJson == business.asJson &&
        work.session == target.sessionId && work.state.asJson == business.state.asJson &&
        Set("Implement", "Repair")(work.kind) && work.kind == business.state.stage &&
        business.root == payload.root && business.branch == payload.branch &&
        saved.reference.identity != null && saved.reference.identity.nonEmpty &&
        saved.reference.revision != null && saved.reference.revision.nonEmpty)
        Consequence.unit else invalid("scope receipt crosses its native owner, exact issue, source or adjacent history")
    } yield previous :+ (saved -> receipt.nextRevision.value.toString) }
  } yield retainedCheckpoints

  // REASON: the existing snapshot owner admits the actual bound Component
  // before invoking this internal projection; this is its established UoW core.
  @SuppressWarnings(Array("scalafix:NoOptionGet"))
  def stateC(storage: WorkflowComponentStorage, current: InstanceRecord, source: InstanceRecord,
    payload: Payload, core: ActionCall.Core): Consequence[S.State] = for {
    _ <- current.validateC
    _ <- source.validateC
    _ <- if (current.definition == source.definition && current.identity == source.identity &&
      source.revision.value <= current.revision.value && source.history == current.history.take(source.history.size) &&
      payload.state.input.delegation.exists(_.role == "destination") &&
      Set("ReturnReady", "Returned")(payload.state.stage)) Consequence.unit
      else invalid("requires an actual same-owner completed destination delivery source prefix")
    _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, core.executionContext)
    _ <- DelegateTaskSemanticContinuation.verifyAcceptanceHistoryC(storage, current, source, payload, core)
    retainedCheckpoints <- checkpointsC(storage, current, source, payload, core, 0L)
    checkpoints = retainedCheckpoints.map(_._1)
    input <- reconcileC(payload.state.input, checkpoints, payload.state.acceptanceRevisions.getOrElse(Vector.empty))
    // A reused Human reference cannot establish an order-preserving extension
    // at the receiver. Add a distinct address of the confirmed native receipt.
    proofs = retainedCheckpoints.filter { case (c, _) => c.target.additionalOwnedPaths.nonEmpty &&
      c.target.business.state.input.sourceReferences.contains(c.reference) }.map { case (c, revision) =>
        receiptReference(c, revision)
      }
    _ <- if (proofs.distinct == proofs && !proofs.exists(input.sourceReferences.contains)) Consequence.unit
      else invalid("native receipt reference collides with retained source references")
    projected = input.copy(sourceReferences = proofs.foldLeft(input.sourceReferences) { (refs, proof) =>
      if (refs.contains(proof)) refs else refs :+ proof
    })
    _ <- S.inputC(projected)
  } yield payload.state.copy(input = projected)
}
