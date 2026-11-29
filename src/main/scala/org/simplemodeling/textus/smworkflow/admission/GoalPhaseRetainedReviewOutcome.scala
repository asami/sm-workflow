package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceRecord, InstanceRevision}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.record.Record
import GoalPhaseNativeReviewAttempt as A
import GoalPhaseNativeWork as S

/** Read the provider outcome attached to an authenticated historical WorkOrder.
  * @since   Nov. 30, 2026
  * @version Nov. 30, 2026
  */
private[admission] object GoalPhaseRetainedReviewOutcome {
  val view = "native-review-outcome"

  def readC(reference: WorkflowRetainedWork.Reference, persistence: GoalPhaseRuntimeParameters.Persistence,
    storage: WorkflowComponentStorage, current: InstanceRecord, work: WorkflowInteraction[S.Request, Nothing],
    core: ActionCall.Core): Consequence[Record] = for {
    input <- NativeWorkflowOperationOutput.workInputC(work)
    _ <- if (Set("ReviewStep", "ReviewPhase")(input.kind)) Consequence.unit
      else _invalid("requires an issued ReviewStep or ReviewPhase")
    body <- if (current.history.exists(entry => entry.causation.value == A.resultCause &&
        entry.revision.value.toString == input.sourceRevision)) {
      _retained_c(reference, persistence, storage, current, work, input, core)
    } else Consequence.success(_unavailable("no-retained-native-review-attempt"))
  } yield body

  private def _retained_c(reference: WorkflowRetainedWork.Reference, persistence: GoalPhaseRuntimeParameters.Persistence,
    storage: WorkflowComponentStorage, current: InstanceRecord, work: WorkflowInteraction[S.Request, Nothing],
    input: S.Request, core: ActionCall.Core): Consequence[Record] = for {
    revision <- A.sourceRevision(input).map(Consequence.success).getOrElse(_invalid("has no valid native attempt source"))
    original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(revision))
    retained <- A.retainedC(storage, current, original, core)
    order <- work.current match {
      case value: WorkflowContinuation.WorkOrder[S.Request] => Consequence.success(value)
      case _ => _invalid("has no exact issued WorkOrder")
    }
    binding = retained.value.binding
    _ <- if (binding.matches(input) && retained.record.revision.value.toString == input.sourceRevision &&
        binding.session == reference.sessionId && binding.continuation == reference.identity &&
        binding.revision.toString == reference.revision && order.request.runId.value == binding.session &&
        order.requirement.disposition.exists(disposition => disposition.placement == ExecutionPlacement.Delegated &&
          disposition.independence == ExecutionIndependence.Required && binding.origin.contains(disposition.originContextIdentity)))
      Consequence.unit else _invalid("crosses its retained candidate or independent launch owner")
    outcome <- retained.value.outcome.map(Consequence.success).getOrElse(_invalid("has no retained attempt outcome"))
    resource = WorkflowRetainedWork.resource(reference)
    body <- if (outcome == A.skipped("complete-review-package-unavailable"))
      _suspended_c(persistence, GoalPhaseSuspendedReviewRoute.Scope(resource, binding.copy(profile = input.operatingProfile)),
        input, outcome, core)
    else if (binding.profile != input.operatingProfile) Consequence.success(_unavailable("native-review-profile-unavailable"))
    else _observed_c(resource, binding.attempt, outcome)
  } yield body

  private def _suspended_c(persistence: GoalPhaseRuntimeParameters.Persistence, scope: GoalPhaseSuspendedReviewRoute.Scope,
    input: S.Request, original: A.Outcome, core: ActionCall.Core): Consequence[Record] =
    GoalPhaseSuspendedReviewRoute.storage(persistence.configuration.workflowStore.name, persistence.continuations) match {
      case None => Consequence.success(_unavailable("suspended-review-storage-unavailable"))
      case Some(policy) => GoalPhaseSuspendedReviewRoute.loadC(core, policy, scope).flatMap {
        case Some(saved) if saved.native => saved.outcome match {
          case Some(outcome) => _observed_c(scope.resource, scope.binding.attempt, outcome,
            Some(GoalPhaseSuspendedReviewRoute.resultReference(scope)),
            outcome.result.filter(_ => outcome.status == "completed").map(_scope_correction(input, _, scope)))
          case None => Consequence.success(_body("uncertain", "native-invocation-outcome-unavailable",
            Vector("attemptIdentity" -> Json.fromString(scope.binding.attempt))))
        }
        case _ => _observed_c(scope.resource, scope.binding.attempt, original)
      }
    }

  private def _observed_c(resource: String, attempt: String, outcome: A.Outcome,
    reference: Option[ContextReference] = None, correction: Option[Json] = None): Consequence[Record] = {
    val matches = outcome.receipt.forall(receipt =>
      receipt.facts.hcursor.downField("ai.task.input-reference").focus.forall(_.asString.contains(resource)))
    if (!matches) _invalid("provider receipt crosses its exact WorkOrder reference")
    else {
      val receipt = outcome.receipt.map { value =>
        "receipt" -> Json.obj((value.provider.map("provider" -> Json.fromString(_)).toVector ++
          value.model.map("model" -> Json.fromString(_)) ++
          Option.when(value.facts != Json.obj())("metadata" -> value.facts))*)
      }
      val result = outcome.result.toVector.flatMap { value =>
        Vector("resultType" -> Json.fromString(S.resultCodec.typeIdentity),
          "resultJson" -> Json.fromString(S.resultCodec.encode(value).noSpaces))
      }
      val retained = reference.map { value =>
        "resultReference" -> Json.obj("identity" -> Json.fromString(value.identity), "revision" -> Json.fromString(value.revision))
      }
      Consequence.success(_body(outcome.status, outcome.reason,
        Vector("attemptIdentity" -> Json.fromString(attempt)) ++ receipt ++ result ++ retained ++
          correction.map("scopeCorrection" -> _)))
    }
  }

  private def _scope_correction(input: S.Request, raw: S.Result, scope: GoalPhaseSuspendedReviewRoute.Scope): Json =
    GoalPhaseFixIssues.correctRetainedReviewScopeC(input, raw, GoalPhaseSuspendedReviewRoute.correctionReference(scope).identity) match {
      case Consequence.Success(Some(corrected)) =>
        val kept = corrected.issueReport.toVector.flatMap(_.dispositions).map(_.issueIdentity).toSet
        val removed = raw.issueReport.toVector.flatMap(_.dispositions).map(_.issueIdentity).filterNot(kept)
        Json.obj("status" -> Json.fromString("eligible"), "removedIssueIdentities" -> Json.fromValues(removed.map(Json.fromString)))
      case Consequence.Success(None) => Json.obj("status" -> Json.fromString("unnecessary"))
      case Consequence.Failure(_) => Json.obj("status" -> Json.fromString("unsafe"))
    }

  private def _unavailable(reason: String): Record = _body("unavailable", reason, Vector.empty)

  private def _body(status: String, reason: String, fields: Vector[(String, Json)]): Record =
    GoalPhaseNativeMetadata.record(Json.obj((Vector("view" -> Json.fromString(view),
      "status" -> Json.fromString(status), "reason" -> Json.fromString(reason)) ++ fields)*))

  private def _invalid[A](reason: String): Consequence[A] =
    Consequence.stateConflict("Retained native review outcome " + reason)
}
