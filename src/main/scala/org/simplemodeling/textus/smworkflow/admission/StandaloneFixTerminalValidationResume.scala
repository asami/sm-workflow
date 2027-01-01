package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitObjectId, ProcessExecutionTermination}
import org.goldenport.cncf.workflow.WorkflowComponentStorage
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.simplemodeling.textus.smworkflow.value.StandaloneFixView
import scala.language.strictEquality
import StandaloneFixNativeRun as N
import StandaloneFixExecution as S
import RepositorySyncNativeMergeValidation as V

/** Select a new attempt of a validation-only check after its retained failure.
  * @since   Dec. 29, 2026
  * @version Dec. 29, 2026
  */
private[admission] object StandaloneFixTerminalValidationResume {
  val parameter = "resumeFailedValidation"
  private val _parser = io.circe.jawn.JawnParser(allowDuplicateKeys = false)
  private val _selected_message = "Retry selected. The previous failure and successful checks are retained; ordinary Advance runs the failed check and any remaining selected checks."
  private val _repeated_message = "This exact validation retry was already selected; no check was launched by this call."

  final case class Direction(sourceRevision: String, check: String, head: String, tree: String, rationale: String)
    derives CanEqual {
    def revision: Long = sourceRevision.toLong
  }
  object Direction {
    private val _fields = Set("sourceRevision", "check", "head", "tree", "rationale")
    private val _decoder: Decoder[Direction] = deriveDecoder
    given Encoder[Direction] = deriveEncoder
    given Decoder[Direction] = Decoder.instance { cursor => for {
      _ <- Either.cond(cursor.keys.exists(_.toSet == _fields), (),
        DecodingFailure("Expected sourceRevision, check, head, tree and rationale", cursor.history))
      value <- _decoder(cursor)
      _ <- Either.cond(_valid(value), (), DecodingFailure("Invalid validation retry selection", cursor.history))
    } yield value }
  }

  def readC(raw: String): Consequence[Direction] =
    if (raw == null || raw.length > 16384) N.invalid("Validation retry selection is missing or too large")
    else _parser.parse(raw).flatMap(_.as[Direction]).fold(error => N.invalid(error.getMessage), Consequence.success)

  private def _valid(value: Direction): Boolean = value != null &&
    Option(value.sourceRevision).flatMap(_.toLongOption).exists(i => i > 0 && i < Long.MaxValue && i.toString == value.sourceRevision) &&
    Option(value.check).exists(_.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")) &&
    Option(value.head).exists(GitObjectId.parseC(_).isSuccess) && Option(value.tree).exists(GitObjectId.parseC(_).isSuccess) &&
    Option(value.rationale).exists(s => s.nonEmpty && s.length <= 4096 && s == s.trim && !s.exists(_.isControl))

  def selectC(sessionId: String, sourceRevision: Long, payload: BoundedWorkRuntime.Payload,
    direction: Direction): Consequence[BoundedWorkRuntime.Payload] = for {
    _ <- if (_valid(direction) && direction.revision == sourceRevision) Consequence.unit
      else N.invalid("Validation retry requires the exact stopped source revision")
    state = payload.state
    input = state.input
    _ <- S.inputC(input)
    _ <- if (input.kind == "validation" && input.task.isEmpty && input.delegation.isEmpty &&
        input.commitSelection.isEmpty && input.reviewOrigin.isEmpty && state.stage == "Human" && state.pendingCheck.isEmpty &&
        payload.validationSbtIntent.isEmpty && payload.validationCaptureReservation.isEmpty && state.validationExecutionError.isEmpty &&
        state.selected.map(_.identity) == S.effectiveValidationInput(input, state.fixCheckSuppressedChecks).checks)
      Consequence.unit else N.invalid("Validation retry requires a stopped validation-only checkpoint without a pending effect")
    _ <- if (state.candidate.exists(c => S.validCandidate(c) && c.head == direction.head && c.tree == direction.tree))
      Consequence.unit else N.invalid("Validation retry crosses the retained candidate")
    failed <- state.receipts.lastOption.map(Consequence.success)
      .getOrElse(N.invalid("Validation retry requires a retained failed check"))
    index = state.receipts.size - 1
    check <- state.selected.lift(index).filter(_.identity == direction.check).map(Consequence.success)
      .getOrElse(N.invalid("Validation retry does not select the original failed check"))
    _ <- if (_terminal_failure(failed, check, direction, sessionId)) Consequence.unit
      else N.invalid("Validation retry requires the selected check's conclusive nonzero SBT exit")
    prefix = state.receipts.take(index)
    _ <- if (prefix.zip(state.selected).forall { (receipt, selected) =>
        receipt.identity == selected.identity && V.productSuccessful(receipt, selected.repositoryCheck) &&
          _managed_binding(receipt, selected, direction, sessionId)
      }) Consequence.unit else N.invalid("Validation retry crosses an incomplete or inapplicable successful check prefix")
  } yield payload.copy(state = state.copy(stage = "Validate", receipts = prefix, message = _selected_message),
    terminalValidationResume = Some(direction))

  private def _terminal_failure(receipt: V.Receipt, check: GoalPhaseNativeValidation.Check,
    direction: Direction, session: String): Boolean =
    receipt.identity == check.identity && check.sbtKind.nonEmpty && receipt.termination == "exited" && receipt.exitCode.exists(_ != 0) &&
      receipt.sbt.exists(facts => java.util.Objects.equals(facts.outcome, WorkflowSbtValidation.Outcome.Failed)) &&
      V.receiptMatches(receipt, check.repositoryCheck) && V.storedProductOutputValid(receipt) &&
      _managed_binding(receipt, check, direction, session) &&
      (receipt.managedSbt.nonEmpty || receipt.processObservation.exists(_.termination match {
        case ProcessExecutionTermination.Exited(code) => receipt.exitCode.contains(code)
        case _ => false
      }))

  private def _managed_binding(receipt: V.Receipt, check: GoalPhaseNativeValidation.Check, direction: Direction,
    session: String): Boolean = receipt.managedSbt.forall { reference =>
    val intent = reference.intent
    val owner = intent.ownerContext
    owner.session.value == session && owner.step.isEmpty && owner.sourceRevision.value < direction.revision &&
      owner.candidateHead.value == direction.head && owner.candidateTree.value == direction.tree &&
      owner.check == check.identity && intent.target.workspace.value == check.workspaceIdentity &&
      java.util.Objects.equals(intent.target.testOnlySuites, check.testOnlySuites)
  }

  def resumeC(sessionId: String, host: N.Host, definition: DefinitionBinding, core: ActionCall.Core,
    direction: Direction): Consequence[StandaloneFixView] = for {
    storage <- N.storageC(host, definition, core)
    instances <- storage.bindInstancesC()(using core.executionContext)
    current <- instances.loadC(InstanceIdentity(sessionId))(using core.executionContext).flatMap(
      _.filter(r => java.util.Objects.equals(r.definition, definition)).map(Consequence.success)
        .getOrElse(N.invalid("Validation retry requires the owning StandaloneFix Session")))
    source <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(direction.revision))
    _ <- if (java.util.Objects.equals(source.lifecycle, Lifecycle.Active) && source.suspension.isEmpty &&
        source.causation.value == "standalone-state:" + direction.sourceRevision) Consequence.unit
      else N.invalid("Validation retry requires an active, unsuspended standalone validation checkpoint")
    payload <- N.loadCheckpointC(storage, sessionId, source.revision.value, core)
    _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, core.executionContext)
    result <- if (source.revision.value == current.revision.value)
      _append_c(storage, source, payload, direction, host, core)
    else _retained_c(storage, current, source, direction, core)
  } yield result

  private def _append_c(storage: WorkflowComponentStorage, source: InstanceRecord, payload: BoundedWorkRuntime.Payload,
    direction: Direction, host: N.Host, core: ActionCall.Core): Consequence[StandaloneFixView] = for {
    next <- selectC(source.identity.value, source.revision.value, payload, direction)
    _ <- if (host.root == payload.root && host.branch == payload.branch && host.repository == payload.state.input.repositoryIdentity)
      Consequence.unit else N.invalid("Validation retry crosses its host root, branch or repository")
    bound <- ManagedDevelopmentRuntime.bindRegisteredWorktreeC(core, host.managedDevelopment, payload.root)
    _ <- N.freshC(payload, bound)
    checks <- StandardWorkflowRuntime.extendSuitePlanC(bound, payload.root, next.state.selected.map(_.identity), host.checks)
    _ <- if (next.state.selected.forall(check => checks.find(_.identity == check.identity).exists(check.sameExecutionAs)))
      Consequence.unit else N.invalid("Validation retry check bindings differ from the original selected batch")
    suffix = next.state.selected.drop(next.state.receipts.size)
    plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(bound)
    _ <- suffix.foldLeft(Consequence.unit)((prior, check) => prior.flatMap(_ =>
      WorkflowManagedProcessExecution.preflightBoundedSbtC(plan, payload.root, check)))
    saved <- N.saveC(host, storage, source, next, bound)
  } yield N.view(saved, next.state, "Wait", _selected_message)

  private def _retained_c(storage: WorkflowComponentStorage, current: InstanceRecord, source: InstanceRecord,
    direction: Direction, core: ActionCall.Core): Consequence[StandaloneFixView] = for {
    following <- GoalPhaseNativeHistory.nextC(current, source)
    next <- following.filter(entry => entry.revision.value == source.revision.value + 1 && entry.suspension.isEmpty &&
        entry.causation.value == "standalone-state:" + entry.revision.value.toString).map(Consequence.success)
      .getOrElse(N.invalid("Validation retry selection is stale or its adjacent checkpoint is missing"))
    saved <- GoalPhaseNativeHistory.prefixC(current, next.revision)
    payload <- N.loadCheckpointC(storage, source.identity.value, next.revision.value, core)
    _ <- if (payload.terminalValidationResume.contains(direction) && payload.state.stage == "Validate") Consequence.unit
      else N.invalid("Validation retry selection is stale or differs from its retained direction")
  } yield N.view(saved, payload.state, "Wait", _repeated_message).copy(state = None)
}
