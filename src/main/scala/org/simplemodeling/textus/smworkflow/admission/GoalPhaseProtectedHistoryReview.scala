package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Json, Codec}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import StandaloneFixExecution.given

/** Qualification of an immutable protected history gap by an independent native
  * review of the actual committed source. Earlier Step receipts remain unchanged.
  * @since   Dec. 27, 2026
  * @version Dec. 30, 2026
  */
private[smworkflow] object GoalPhaseProtectedHistoryReview {
  val describeOperation = "describeGoalPhaseProtectedHistoryReview"
  val adoptionOperation = "adoptGoalPhaseProtectedHistoryReview"
  val cause = "protected-history-review-adopted"
  private val _checks = Vector("compile", "test-only")
  private val _conditions = Vector(
    "Review the exact protected first-parent effects against the previously accepted Step contracts and retained results.",
    "Check the selected Phase documents for changes in obligations and distinguish progress text from accepted requirements.",
    "Verify the reviewed paths and checks belong to the exact committed candidate. Report missing evidence or concrete integration regressions.")

  final case class Target(session: String, revision: Long, participant: String, root: String, branch: String,
    plan: O.Plan, step: String, candidate: O.Snapshot, paths: Vector[String], effects: Vector[Json])
    derives Codec.AsObject {
    def reference: ContextReference = ContextReference(s"$session:protected-history:$revision", "1")

    def objective: String =
      s"Independently review protected Git history for GoalPhase $session, Step $step, on immutable source ${candidate.head}."
    def input: Json = Json.obj(
      "repositoryIdentity" -> plan.repository.asJson,
      "requestIdentity" -> s"${reference.identity}:${candidate.head}".asJson,
      "objective" -> objective.asJson,
      "ownedPaths" -> paths.asJson,
      "checks" -> _checks.asJson,
      "conditions" -> _conditions.asJson,
      "sourceReferences" -> Vector(Json.obj(
        "identity" -> reference.identity.asJson, "revision" -> reference.revision.asJson)).asJson,
      "reviewRequired" -> true.asJson,
      "kind" -> "code".asJson,
      "scalaLint" -> "off".asJson,
      "repairLimit" -> 1.asJson)
  }

  final case class Qualification(target: Target, reviewSession: String, reviewRevision: Long,
    resultIdentity: String, resultRevision: String) derives Codec.AsObject

  private[admission] val codec = new WorkflowResultJsonV1.PayloadCodec[Qualification] {
    val typeIdentity = "GoalPhaseProtectedHistoryReviewQualification"
    def encode(value: Qualification): Json = value.asJson
    def decode(value: Json): Either[String, Qualification] =
      value.as[Qualification].left.map(_.message).flatMap { decoded =>
        // A legacy resultDigest is an unused field. Read the admitted native references.
        Either.cond(decoded.target.effects.nonEmpty && decoded.target.paths.nonEmpty &&
          _text(decoded.reviewSession) && decoded.reviewRevision > 0 && _text(decoded.resultIdentity) &&
          _text(decoded.resultRevision), decoded,
          "Invalid protected history review qualification")
      }
  }

  private def _text(value: String): Boolean =
    value != null && value.nonEmpty && value == value.trim && !value.exists(_.isControl)

  def effect(value: GoalPhaseRepairPlanningContinuation.ProtectedSourceChange): Json = Json.obj(
    "closing" -> value.closing.asJson, "parent" -> value.parent.asJson,
    "commit" -> Json.obj("identity" -> value.commit.identity.asJson, "tree" -> value.commit.tree.asJson,
      "parents" -> value.commit.parents.asJson),
    "files" -> value.files.sortBy(_.path.value).map(file => Json.obj("path" -> file.path.value.asJson,
      "status" -> file.status.asJson, "oldMode" -> file.oldMode.asJson, "newMode" -> file.newMode.asJson,
      "oldBlob" -> file.oldBlob.map(_.value).asJson, "newBlob" -> file.newBlob.map(_.value).asJson)).asJson)

  def outstanding(effects: Vector[GoalPhaseRepairPlanningContinuation.ProtectedSourceChange], plan: O.Plan,
    qualifications: Vector[Qualification]): Vector[GoalPhaseRepairPlanningContinuation.ProtectedSourceChange] = {
    val reviewed = qualifications.filter(proof => appliesToPlan(proof.target, plan)).flatMap(_.target.effects).toSet
    effects.filterNot(change => reviewed(effect(change)))
  }

  private[admission] def appliesToPlan(target: Target, plan: O.Plan): Boolean =
    target.plan == plan || O.currentInventoryPathsC(target.plan, plan, target.step).isSuccess

  def describe(target: Target): V.GoalPhaseProtectedHistoryReviewDescriptionResult =
    V.GoalPhaseProtectedHistoryReviewDescriptionResult(target.session,
      GoalPhaseNativeMetadata.record(target.asJson), target.input.noSpaces)

  /** Load the actual completed StandaloneFix result from the component's
    * native storage. A caller-supplied result, exit code, or report is insufficient.
    */
  def evidenceC(d: F.Declaration, target: Target, reviewSession: String,
    core: ActionCall.Core): Consequence[Qualification] = for {
    _ <- if (_text(reviewSession) && reviewSession != target.session) Consequence.unit
      else F.invalid("Protected history review requires a distinct native StandaloneFix Session")
    definition <- StandaloneFixRuntimeCatalog.loadC()
    context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(reviewSession))
    selected = core.copy(executionContext = context)
    native = StandaloneFixNativeRun
    storage <- native.storageC(native.host(d), definition, selected)
    instances <- storage.bindInstancesC()(using context)
    record <- instances.loadC(InstanceIdentity(reviewSession))(using context).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("Protected history review Session does not exist")))
    _ <- if (record.definition == definition && record.lifecycle == Lifecycle.Completed &&
        record.currentProgression.isEmpty && record.suspension.isEmpty &&
        record.causation.value == s"standalone-state:${record.revision.value}") Consequence.unit
      else F.invalid("Protected history review must be the actual completed native review")
    payload <- native.loadPayloadC(storage, reviewSession, record.revision.value, selected)
    result <- qualifyC(target, reviewSession, record.revision.value, payload)
  } yield result

  private[admission] def qualifyC(target: Target, reviewSession: String, reviewRevision: Long,
    payload: BoundedWorkRuntime.Payload): Consequence[Qualification] = {
    val state = payload.state
    val selected = state.input
    for {
      _ <- if (payload.root == target.root && payload.branch == target.branch &&
          state.participant == target.participant && state.stage == "Accepted" &&
          selected.repositoryIdentity == target.plan.repository && selected.ownedPaths.toSet == target.paths.toSet &&
          selected.sourceReferences.contains(target.reference) && state.selected.map(_.identity).toSet == _checks.toSet)
        Consequence.unit
      else F.invalid("Standalone review does not bind the protected history scope, checks and participant")
      _ <- if (state.priorReviewCandidate.exists(candidate => candidate.head == target.candidate.head &&
          candidate.tree == target.candidate.tree) && state.priorReview.exists(review =>
          review.outcome == "accept" && review.findings.isEmpty && review.unresolvedQuestions.isEmpty &&
          _conditions.toSet.subsetOf(review.conditions.filter(_.satisfied).map(_.identity).toSet))) Consequence.unit
        else F.invalid("Protected history review must accept the required conditions on the selected committed candidate")
      _ <- WorkflowRepairAssessment.checksC("code", state.effectiveScalaLint, state.selected, state.receipts)
      reference <- state.reviewReference.map(Consequence.success)
        .getOrElse(F.invalid("Protected history review has no admitted semantic result reference"))
    } yield Qualification(target, reviewSession, reviewRevision, reference.identity, reference.revision)
  }

  def saveC(session: F.Session, d: F.Declaration, value: Qualification, core: ActionCall.Core): Consequence[InstanceRecord] = for {
    from <- Consequence.success(session.current)
    _ <- if (from.revision.value == value.target.revision && from.currentProgression.contains(ProgressionReference("phase.Implementation")) &&
        domain.statemachine.GoalPhaseRunLifecycle.permits("Implementation", cause, "Implementation")) Consequence.unit
      else F.invalid("Protected history review crosses the active implementation frontier")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(from), from,
      from.revision, F.history(from, "phase.Implementation", cause), TypedValue(codec.typeIdentity, value)),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield saved.receipt.next

  def retainedC(session: F.Session, from: InstanceRecord,
    core: ActionCall.Core): Consequence[(InstanceRecord, Qualification)] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    saved <- adapter.loadRetainedC(_reference(from))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Protected history review is absent from native history")))
    next = saved.receipt.next
    value = saved.receipt.payload.value
    actual <- GoalPhaseNativeHistory.prefixC(session.current, next.revision)
    _ <- if (actual == next && saved.receipt.current == from && value.target.session == from.identity.value &&
        value.target.revision == from.revision.value &&
        value.target.participant == session.participantIdentity) Consequence.unit
      else F.invalid("Retained protected history review crosses its native frontier")
  } yield (next, value)

  private def _reference(from: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(s"${from.identity.value}:$cause:${from.revision.value}", "1")

  def operations(port: GoalPhaseNativeWorkContinuation.Port): Vector[spec.OperationDefinition] =
    Vector(new Operation(false, port), new Operation(true, port))

  private final class Operation(adopt: Boolean, port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (adopt)
      SmWorkflowComponent.GoalPhaseServiceService.AdoptGoalPhaseProtectedHistoryReviewOperation
      else SmWorkflowComponent.GoalPhaseServiceService.DescribeGoalPhaseProtectedHistoryReviewOperation)

    def createOperationRequest(incoming: Request): Consequence[OperationRequest] =
      if (adopt) NativeWorkflowOperationInput.valueC[V.GoalPhaseProtectedHistoryReviewAdoptionInput](incoming, "input")
        .map(input => Action(incoming, port, input.sessionId, Some(input.reviewSessionId)))
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseProtectedHistoryReviewDescriptionInput](incoming, "input")
        .map(input => Action(incoming, port, input.sessionId, None))
  }

  private final case class Action(request: Request, port: GoalPhaseNativeWorkContinuation.Port,
    session: String, review: Option[String]) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
        selected = core.copy(executionContext = context)
        result <- review match {
          case None => port.describeProtectedHistoryReviewC(session, selected)
            .map(NativeWorkflowOperationOutput.response(_))
          case Some(reviewSession) => port.adoptProtectedHistoryReviewC(session, reviewSession, selected)
            .map(NativeWorkflowOperationOutput.response(_))
        }
      } yield result
    }
  }
}
