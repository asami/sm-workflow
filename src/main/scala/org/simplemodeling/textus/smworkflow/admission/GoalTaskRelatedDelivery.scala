package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as _, *}
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}
import BoundedWorkRuntime.Host
import StandaloneFixExecution as S

/** Read-only report of one Task and the deliveries of its related repositories.
  * Each DelegateTask Session keeps the ownership of its checks, commit,
  * publication and synchronization. The report runs, adopts and retains nothing.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalTaskRelatedDelivery {
  val delivered = "delivered"
  val committed = "committed"
  val nochange = "no-change"
  val stopped = "stopped"
  val inprogress = "in-progress"
  val unconfirmed = "unconfirmed"
  val notobserved = "not-observed"
  private val _unsettled = Set("CommitIntent", "CommitUnknown")
  private val _stops = Set("Human", "CommitFailed", "DependencyChangeRequired", "AdmissionBlocked")

  final case class Outcome(status: String, detail: String, commit: Option[String] = None, publication: Option[String] = None,
    synchronization: Option[String] = None)

  /** The outcome of the Task in its own repository. */
  def task(state: S.State): Outcome = state.stage match {
    case "Completed" if S.committedResultValid(state) => Outcome(committed, state.message, state.commit.map(_.identity))
    case "Completed" => Outcome(unconfirmed, "The retained commit facts do not match the reviewed candidate")
    case "NoChange" => Outcome(nochange, state.message)
    case stage if _stops(stage) => Outcome(stopped, state.message)
    case stage if _unsettled(stage) => Outcome(unconfirmed, state.message)
    case _ => Outcome(inprogress, state.message)
  }

  /** The outcome that a destination Session retains for its own repository. */
  def related(state: S.State): Outcome = {
    val commit = state.commit.filter(_ => S.committedResultValid(state)).map(_.identity)
    val publication = state.delivery.flatMap(delivery => delivery.publication.map(_.status)
      .orElse(delivery.managedPublication.map(_ => "published")))
    val synchronization = state.delivery.flatMap(_.synchronization).map(_.state)
    val (status, detail) =
      if (state.commit.nonEmpty && commit.isEmpty) unconfirmed -> "The retained commit facts do not match the accepted candidate"
      else if (Set("ReturnReady", "Returned")(state.stage)) DelegateTask.deliveryEffectsC(state) match {
        case Consequence.Success(_) => delivered -> state.message
        case Consequence.Failure(conclusion) => unconfirmed -> conclusion.displayMessage
      }
      else if (_stops(state.stage)) stopped -> state.message
      else if (_unsettled(state.stage)) unconfirmed -> state.message
      else if (commit.nonEmpty) committed -> state.message
      else inprogress -> state.message
    Outcome(status, detail, commit, publication, synchronization)
  }

  /** complete needs every named repository. Nothing here implies one common commit. */
  def overall(own: Outcome, others: Vector[Outcome]): String =
    if (Set(committed, nochange)(own.status) && others.forall(_.status == delivered)) "complete"
    else if ((own +: others).exists(outcome => outcome.commit.nonEmpty || outcome.status == delivered)) "partial"
    else "open"

  def operations(host: Host, definition: DefinitionBinding): Vector[spec.OperationDefinition] =
    Vector(new Operation(host, definition))

  private final class Operation(host: Host, definition: DefinitionBinding) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(
      SmWorkflowComponent.GoalTaskServiceService.DescribeGoalTaskRelatedDeliveryOperation)
    def createOperationRequest(incoming: Request): Consequence[OperationRequest] = Consequence.success(new CommandAction {
      val request = incoming
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          input <- NativeWorkflowOperationInput.valueC[V.GoalTaskRelatedDeliveryInput](incoming, "input")
          result <- _report_c(host, definition, input, core)
        } yield NativeWorkflowOperationOutput.response(result)
      }
    })
  }

  private def _report_c(host: Host, definition: DefinitionBinding, input: V.GoalTaskRelatedDeliveryInput,
    core: ActionCall.Core): Consequence[V.GoalTaskRelatedDeliveryReport] = for {
    session <- _load_c(GoalTaskNativeRun, host, definition, input.sessionId, core)
      .flatMap(_.map(Consequence.success).getOrElse(_refuse_c("the Task Session is absent")))
    state = session._2
    named = state.input.composition.toVector.flatMap(_.relatedRepositories)
    observed = input.deliveries.toVector
    _ <- if (named.nonEmpty) Consequence.unit else _refuse_c("the Task names no related repository")
    _ <- if (observed.map(_.requestIdentity).distinct.size == observed.size && observed.forall(delivery =>
        named.count(_.requestIdentity == delivery.requestIdentity) == 1)) Consequence.unit
      else _refuse_c("a delivery Session must belong to exactly one related repository that the Task names")
    delegates <- DelegateTaskRuntimeCatalog.loadC()
    others <- named.foldLeft(Consequence.success(Vector.empty[(Outcome, V.GoalTaskRepositoryOutcome)])) { (prior, related) => for {
      all <- prior
      next <- _related_c(host, delegates, related, observed.find(_.requestIdentity == related.requestIdentity).map(_.sessionId), core)
    } yield all :+ next }
    own = if (session._3) Outcome(stopped, _closed, state.commit.map(_.identity)) else task(state)
    outcome = overall(own, others.map(_._1))
  } yield V.GoalTaskRelatedDeliveryReport(input.sessionId, outcome, _message(outcome),
    _public(state.input.repositoryIdentity, state.input.requestIdentity, Some(input.sessionId), Some(session._1), own), others.map(_._2))

  private def _related_c(host: Host, definition: DefinitionBinding, related: TaskComposition.Related, session: Option[String],
    core: ActionCall.Core): Consequence[(Outcome, V.GoalTaskRepositoryOutcome)] = for {
    loaded <- session.fold(Consequence.success(Option.empty[(String, S.State, Boolean)]))(
      _load_c(DelegateTaskNativeRun, host, definition, _, core))
    _ <- if (loaded.forall((_, state, _) => state.input.repositoryIdentity == related.repositoryIdentity &&
        state.input.requestIdentity == related.requestIdentity && state.input.delegation.exists(_.role == "destination"))) Consequence.unit
      else _refuse_c("the delivery Session belongs to another repository, request or role")
    outcome = loaded.fold(Outcome(notobserved, "No delivery Session of this repository was found")) { (_, state, closed) =>
      if (closed) this.related(state).copy(status = stopped, detail = _closed) else this.related(state)
    }
  } yield outcome -> _public(related.repositoryIdentity, related.requestIdentity, loaded.flatMap(_ => session), loaded.map(_._1), outcome)

  /** The latest retained business state: its checkpoint, the state and whether a person closed the Session. */
  private def _load_c(native: BoundedWorkNativeRun, host: Host, definition: DefinitionBinding, session: String,
    core: ActionCall.Core): Consequence[Option[(String, S.State, Boolean)]] = for {
    context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
    selected = core.copy(executionContext = context)
    storage <- native.storageC(host, definition, selected)
    instances <- storage.bindInstancesC()(using context)
    current <- instances.loadC(InstanceIdentity(session))(using context)
    result <- current match {
      case None => Consequence.success(None)
      case Some(record) => for {
        _ <- if (record.definition == definition) Consequence.unit else _refuse_c("the Session belongs to another workflow")
        closed = WorkflowForceClosure.isClosed(record)
        payload <- if (closed) _before_closure_c(native, storage, record, selected)
          else native.retainedPayloadC(storage, session, selected)
        _ <- GoalPhaseParticipantAdmission.admitC(payload.state.participant, context)
      } yield Some((session + "@" + record.revision.value, payload.state, closed))
    }
  } yield result

  /** A closure keeps the checkpoint of the last ordinary transition. */
  private def _before_closure_c(native: BoundedWorkNativeRun, storage: WorkflowComponentStorage, record: InstanceRecord,
    core: ActionCall.Core): Consequence[BoundedWorkRuntime.Payload] =
    (record.revision.value to 1L by -1L).iterator.map(revision =>
      native.loadPayloadC(storage, record.identity.value, revision, core)).find(_.isSuccess)
      .getOrElse(_refuse_c("the closed Session has no retained state"))

  private def _public(repository: String, request: String, session: Option[String], checkpoint: Option[String],
    outcome: Outcome): V.GoalTaskRepositoryOutcome = V.GoalTaskRepositoryOutcome(repository, request, session, checkpoint,
    outcome.status, outcome.detail, outcome.commit, outcome.publication, outcome.synchronization)
  private val _closed = "A person closed this Session before it finished"
  private def _message(outcome: String): String = (outcome match {
    case "complete" => "Every named repository finished its own delivery."
    case "partial" => "Some repositories finished and others did not. Finished commits stay in place."
    case _ => "No repository has a confirmed commit or delivery yet."
  }) + " Each repository has its own commit; there is no common commit across repositories."
  private def _refuse_c[A](message: String): Consequence[A] = Consequence.stateConflict("Related delivery: " + message)
}
