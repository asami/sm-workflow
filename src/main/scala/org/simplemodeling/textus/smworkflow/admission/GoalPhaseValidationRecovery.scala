package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseOrderedProgression as O
import GoalPhaseInterruptedValidationRepair as I
import GoalPhaseDependencyValidation.given

/** Explicit HumanNewAttempt direction preserves an unknown historical outcome.
  * Description and authorization neither observe nor execute a selected check.
  * @since   Oct. 20, 2026
  * @version Oct. 24, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseValidationRecovery {
  val purpose = "goal-phase-validation-recovery"
  val describeOperation = "describeGoalPhaseValidationRecovery"
  val recoveryOperation = "recoverGoalPhaseValidation"
  val choices = Vector("AuthorizeNewAttempt", "Defer")
  val timeoutChoices = Vector("AuthorizeNewAttempt", "LimitedRepair", "Defer")
  val reviewTestChoices = Vector("AuthorizeNewAttempt", GoalPhaseReviewTestDeferral.choice, "Defer")
  def choicesFor(target: RecoveryTarget): Vector[String] =
    if (target.terminatedTimeoutPhase.nonEmpty) timeoutChoices
    else if (target.reviewTests.nonEmpty) reviewTestChoices else choices
  val limitedRepairScope = "LimitedRepair authorizes bounded investigation and preparation: fix known errors; identify the test actually " +
    "executing at termination from actual start/end observations, retained output and, when needed, diagnostic stack/process evidence. " +
    "Investigate/debug a suspected hang and fix established causes. Timeout alone is not proof of a hang; the last printed test " +
    "may already have completed. Report test identity unknown or evidence missing honestly. Investigation may establish normal " +
    "slow execution or an external wait rather than deadlock. CNCF owns execution and result interpretation; no app regex parser " +
    "or fabricated current-test identity supplies evidence."
  val limitedRepairMessage = limitedRepairScope + " Perform diagnosis/planning, then call describeGoalPhaseFailedPhaseRepair " +
    "with a captured concrete proposal, followed by independently authorized adoptGoalPhaseFailedPhaseRepair. Only an adopted Plan " +
    "issues the normal corrective Step through a separate advanceGoalPhase. This selection does not adopt an unknown future Plan, " +
    "authorize a retry or establish check success. The original Decision, receipt/output, history, Plan and counters remain intact."
  val message = "HumanNewAttempt decision: the old selected check outcome remains unknown. AuthorizeNewAttempt permits a NEW attempt " +
    "of the SAME fixed selected SBT check using current host permissions; it may repeat effects of the old attempt. " +
    "Original native history, Plan, base, candidate and repair counters remain retained. Authorization only appends direction; " +
    "a later ordinary advanceGoalPhase executes the new attempt. Defer grants no execution. " +
    "This is not a provider observation, semantic Submit, check success, review acceptance or Phase closure. " +
    "For a concrete one-Step corrective Plan after all original Steps, describeGoalPhaseValidationRepair provides a distinct " +
    "output-limited or independently Human-adopted historical-association route with its complete source and unresolved-effects limitations."

  final case class KnownFailedPhase(schemaVersion: String, definitionIdentity: String, definitionRevision: String,
    participant: String, failedReceiptIdentity: String, failedReceiptRevision: String, exitCode: Int)
  object KnownFailedPhase {
    val schema = "sm-workflow.goal-phase-known-failed-validation-target.v1"
    given Encoder[KnownFailedPhase] = deriveEncoder
    given Decoder[KnownFailedPhase] = deriveDecoder
    def valid(value: KnownFailedPhase): Boolean = value != null && value.schemaVersion == schema &&
      Vector(value.definitionIdentity, value.definitionRevision, value.participant, value.failedReceiptIdentity).forall(exact) &&
      revision(value.failedReceiptRevision) && value.exitCode != 0
  }
  final case class EmptySupplemental(participant: String, resultRevision: String, suites: Vector[String],
    carriedPaths: Vector[String])
      derives io.circe.Codec.AsObject

  def messageFor(target: RecoveryTarget): String = if (target.knownFailedPhase.nonEmpty)
    "The selected whole-Phase check is KNOWN FAILED with a typed terminated nonzero exit. " +
      "AuthorizeNewAttempt admits one fresh validation round for the SAME retained candidate and single check. " +
      "The original failed receipt, native history, completed Steps, Plan, base and repair counters remain retained. " +
      "Authorization only appends independent Human direction; a later ordinary advanceGoalPhase runs the fresh trial. " +
      "Defer grants no execution. No check success, review acceptance or Phase closure is implied."
    else if (target.terminatedTimeoutPhase.nonEmpty)
      "The selected whole-Phase check has a confirmed terminated timeout with typed incomplete outcome. " +
        "Choose AuthorizeNewAttempt (deadline extension), LimitedRepair, or Defer. AuthorizeNewAttempt admits one NEW attempt of the " +
        "SAME retained candidate and single check under actual current host permissions and normal configured execution deadline. " +
        "For deadline extension, the normal host deadline must actually be adjusted before a separate advanceGoalPhase; authorization " +
        "does not change its configured value. Deadline extension alone requires no source repair or corrective Step. " +
        limitedRepairScope + " " +
        "The original timeout receipt/output, native history, Plan/revision, base, accepted Steps and repair counters remain retained. " +
        "AuthorizeNewAttempt only appends independent Human retry direction; a later separate ordinary advanceGoalPhase executes the new attempt. " +
        "LimitedRepair writes nothing and requires a concrete proposal and separate independent adoption before corrective work. " +
        "Defer writes nothing and permits deeper investigation without retry. No old outcome becomes success and no review acceptance or Phase closure is implied."
    else target.reviewTests.fold(message)(suites => message + " " + GoalPhaseReviewTestDeferral.message +
      " Suites: " + suites.mkString(", ") + ".")

  given Encoder[I.Source] = deriveEncoder[I.Source]
  given Decoder[I.Source] = deriveDecoder[I.Source]

  final case class RecoveryTarget(sessionId: String, planIdentity: String, planRevision: String,
    base: O.Snapshot, candidate: O.Snapshot, sourceRevision: String, frontierRevision: String,
    step: String, checkIdentity: String, checkOrdinal: Int, attempt: Int, intentRevision: String,
    knownFailedPhase: Option[KnownFailedPhase] = None,
    dependency: Option[GoalPhaseDependencyValidation.RecoverySubject] = None,
    terminatedTimeoutPhase: Option[I.Source] = None,
    emptySupplemental: Option[EmptySupplemental] = None,
    reviewTests: Option[Vector[String]] = None)
  object RecoveryTarget {
    given Encoder[RecoveryTarget] = deriveEncoder[RecoveryTarget].mapJson(_.mapObject(fields =>
      fields.filter { case (key, value) => !Set("knownFailedPhase", "dependency", "terminatedTimeoutPhase", "emptySupplemental", "reviewTests")(key) || !value.isNull }))
    private val _decoder: Decoder[RecoveryTarget] = deriveDecoder
    given Decoder[RecoveryTarget] = Decoder.instance(cursor => {
      val extension = cursor.downField("knownFailedPhase").focus
      val timeout = cursor.downField("terminatedTimeoutPhase").focus
      val empty = cursor.downField("emptySupplemental").focus
      val tests = cursor.downField("reviewTests").focus
      if (tests.exists(_.isNull))
        Left(io.circe.DecodingFailure("Review tests must be absent or a complete list", cursor.history))
      else if (empty.exists(value => !value.isObject))
        Left(io.circe.DecodingFailure("Empty supplemental extension must be absent or a complete object", cursor.history))
      else if (timeout.exists(value => value.isNull || !value.isObject))
        Left(io.circe.DecodingFailure("Terminated timeout extension must be absent or a complete object", cursor.history))
      else if (cursor.downField("dependency").focus.exists(_.isNull))
        Left(io.circe.DecodingFailure("Dependency recovery subject must be absent or a complete object", cursor.history))
      else if (extension.exists(value => value.isNull || !value.isObject ||
          !value.asObject.exists(_.keys.toSet == Set("schemaVersion", "definitionIdentity", "definitionRevision",
            "participant", "failedReceiptIdentity", "failedReceiptRevision", "exitCode")) ||
          !value.hcursor.downField("exitCode").focus.flatMap(_.asNumber).flatMap(_.toInt).isDefined))
        Left(io.circe.DecodingFailure("Known failed Phase extension requires a complete object and integer exit code", cursor.history))
      else _decoder(cursor).flatMap(value => if (value.knownFailedPhase.forall(KnownFailedPhase.valid) &&
          value.dependency.forall(GoalPhaseDependencyValidation.recoveryValid) &&
          ((timeout.isEmpty && empty.isEmpty && tests.isEmpty) || (validTarget(value) && value.asJson == cursor.value))) Right(value)
        else Left(io.circe.DecodingFailure("Invalid known failed Phase extension", cursor.history)))
    })
  }
  trait EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: Json): Consequence[Unit]
  }
  final case class Installation(evidence: EvidencePort) {
    def validateC: Consequence[Unit] = if (evidence != null) Consequence.unit
      else Consequence.configurationInvalid("Validation recovery requires an independent Human evidence port")
  }

  def targetRecord(value: RecoveryTarget): Record = GoalPhaseNativeMetadata.record(value.asJson)
  def targetC(value: Record): Consequence[RecoveryTarget] =
    if (value == null) _invalid("target is absent")
    else value.toJsonStringC.flatMap(text => io.circe.parser.parse(text)
      .left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson)
      .flatMap(decodeTarget).fold(_invalid(_), Consequence.success))
  def decodeTarget(value: Json): Either[String, RecoveryTarget] = for {
    supplied <- Option(value).toRight("Validation recovery target is absent")
    _ <- Either.cond(Vector("checkOrdinal", "attempt").forall(key =>
      supplied.hcursor.downField(key).focus.flatMap(_.asNumber).flatMap(_.toInt).isDefined), (),
      "Validation recovery check ordinal and attempt require JSON integers")
    target <- supplied.as[RecoveryTarget].left.map(_.message)
    _ <- Either.cond(validTarget(target), (), "Validation recovery target is incomplete")
  } yield target

  def validTarget(value: RecoveryTarget): Boolean = value != null &&
    value.dependency != null && value.dependency.forall(GoalPhaseDependencyValidation.recoveryValid) &&
    Vector(value.sessionId, value.planIdentity, value.planRevision, value.step, value.checkIdentity).forall(exact) &&
    snapshot(value.base) && snapshot(value.candidate) && value.checkOrdinal > 0 &&
    value.attempt >= 0 && value.attempt < Int.MaxValue &&
    Vector(value.sourceRevision, value.frontierRevision, value.intentRevision).forall(revision) &&
    value.sourceRevision.toLong < value.intentRevision.toLong && value.intentRevision.toLong <= value.frontierRevision.toLong &&
    value.knownFailedPhase != null && value.knownFailedPhase.forall(v => KnownFailedPhase.valid(v) &&
      value.step.startsWith("phase:") && v.failedReceiptRevision == value.frontierRevision &&
      value.intentRevision.toLong < v.failedReceiptRevision.toLong &&
      v.failedReceiptIdentity == value.sessionId + ":ordered-validation:" + value.sourceRevision + ":validation") &&
    value.terminatedTimeoutPhase != null && value.terminatedTimeoutPhase.forall(source =>
      I.validSource(source) && value.knownFailedPhase.isEmpty && value.dependency.isEmpty &&
      value.sessionId == source.sessionId && value.planIdentity == source.planIdentity && value.planRevision == source.planRevision &&
      value.base == source.base && value.candidate == source.candidate && value.sourceRevision == source.sourceRevision &&
      value.frontierRevision == source.decisionRevision && value.step == source.step &&
      value.checkIdentity == source.checkIdentity && value.checkOrdinal == source.checkOrdinal &&
      value.attempt == source.attempt && value.intentRevision == source.intent.revision) &&
    value.emptySupplemental != null && value.emptySupplemental.forall(source =>
      source != null && exact(source.participant) && revision(source.resultRevision) &&
      source.suites != null && source.suites.nonEmpty && source.suites.size <= 16 &&
      source.suites.distinct == source.suites && source.suites.forall(suite => exact(suite) && suite.length <= 256 &&
        suite.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")) &&
      source.carriedPaths != null && source.carriedPaths.size <= 255 &&
      source.carriedPaths.distinct == source.carriedPaths &&
      source.carriedPaths.forall(RepositorySyncNativeConflictInput.relative) &&
      value.step.startsWith("phase:") && value.knownFailedPhase.isEmpty && value.dependency.isEmpty &&
      value.terminatedTimeoutPhase.isEmpty && value.attempt == 0 &&
      value.intentRevision.toLong + 1 == source.resultRevision.toLong &&
      source.resultRevision.toLong + 1 == value.frontierRevision.toLong) &&
    value.reviewTests != null && value.reviewTests.forall(suites => GoalPhaseReviewFollowup.suitesValid(suites) &&
      !value.step.startsWith("phase:") && value.knownFailedPhase.isEmpty && value.dependency.isEmpty &&
      value.terminatedTimeoutPhase.isEmpty && value.emptySupplemental.isEmpty)

  def bindingC(component: String, target: RecoveryTarget, choice: String, rationale: String,
    participant: String, reference: ContextReference): Consequence[Json] =
    if (!exact(component) || !validTarget(target) || !choicesFor(target).contains(choice) || !text(rationale) ||
        !exact(participant) || target.knownFailedPhase.exists(_.participant != participant) ||
        target.terminatedTimeoutPhase.exists(_.participant != participant) ||
        target.emptySupplemental.nonEmpty ||
        reference == null || !exact(reference.identity) || !exact(reference.revision))
      _invalid("Human binding requires the exact target, declared choice, rationale, participant and actual reference")
    else Consequence.success(Json.obj("componentInstance" -> Json.fromString(component),
      "validationRecovery" -> Json.obj("target" -> target.asJson, "answer" -> Json.obj(
        "choice" -> Json.fromString(choice), "rationale" -> Json.fromString(rationale),
        "participant" -> Json.fromString(participant), "reference" -> Json.obj(
          "identity" -> Json.fromString(reference.identity), "revision" -> Json.fromString(reference.revision))))))

  /** Select only declared typed fields. An annotation never becomes authority. */
  def selectBinding(value: Json): Either[String, Json] = for {
    supplied <- Option(value).toRight("Validation recovery binding is absent")
    component <- supplied.hcursor.get[String]("componentInstance").left.map(_.message)
    targetwire <- supplied.hcursor.downField("validationRecovery").get[Json]("target").left.map(_.message)
    answer = supplied.hcursor.downField("validationRecovery").downField("answer")
    choice <- answer.get[String]("choice").left.map(_.message)
    rationale <- answer.get[String]("rationale").left.map(_.message)
    participant <- answer.get[String]("participant").left.map(_.message)
    identity <- answer.downField("reference").get[String]("identity").left.map(_.message)
    revision <- answer.downField("reference").get[String]("revision").left.map(_.message)
    selected <- if (choice == GoalPhaseFixCheckDeferral.choice) for {
      target <- GoalPhaseFixCheckDeferral.decodeTarget(targetwire)
      binding <- GoalPhaseFixCheckDeferral.bindingC(component, target, choice, rationale, participant,
        ContextReference(identity, revision)) match {
          case Consequence.Success(binding) => Right(binding)
          case Consequence.Failure(reason) => Left(reason.displayMessage)
        }
      _ <- Either.cond(binding == supplied, (), "FixCheck deferral binding fields differ")
    } yield binding else _select_attempt_binding(supplied, targetwire, component, choice, rationale, participant, identity, revision)
  } yield selected

  private def _select_attempt_binding(supplied: Json, targetwire: Json, component: String, choice: String,
    rationale: String, participant: String, identity: String, revision: String): Either[String, Json] = for {
    target <- decodeTarget(targetwire)
    _ <- Either.cond(exact(component) && choicesFor(target).contains(choice) && text(rationale) &&
      Vector(participant, identity, revision).forall(exact) &&
      target.knownFailedPhase.forall(_.participant == participant) &&
      target.terminatedTimeoutPhase.forall(_.participant == participant) &&
      target.emptySupplemental.isEmpty, (), "Validation recovery Human direction is invalid")
    selected = Json.obj("componentInstance" -> Json.fromString(component), "validationRecovery" -> Json.obj(
    "target" -> target.asJson, "answer" -> Json.obj("choice" -> Json.fromString(choice),
      "rationale" -> Json.fromString(rationale), "participant" -> Json.fromString(participant),
      "reference" -> Json.obj("identity" -> Json.fromString(identity), "revision" -> Json.fromString(revision)))))
    _ <- Either.cond(target.terminatedTimeoutPhase.isEmpty || selected == supplied, (), "Timeout recovery binding fields differ")
  } yield selected

  def admitFixCheckDeferralC(d: GoalPhaseNativeRun.Declaration, core: ActionCall.Core,
    target: GoalPhaseFixCheckDeferral.Target, input: V.GoalPhaseValidationRecoveryInput,
    reference: ContextReference): Consequence[Unit] = for {
    installation <- d.validationRecovery.map(Consequence.success).getOrElse(
      Consequence.securityPermissionDenied("Validation recovery has no installed independent Human evidence provider"))
    _ <- installation.validateC
    binding <- GoalPhaseFixCheckDeferral.bindingC(core.component.get.core.instanceId.canonicalKey,
      target, input.choice, input.rationale, target.participant, reference)
    _ <- installation.evidence.admitC(core, reference, binding)
  } yield ()

  def admitC(d: GoalPhaseNativeRun.Declaration, core: ActionCall.Core, target: RecoveryTarget,
    input: V.GoalPhaseValidationRecoveryInput, participant: String): Consequence[Unit] = for {
    installation <- d.validationRecovery.map(Consequence.success).getOrElse(
      Consequence.securityPermissionDenied("Validation recovery has no installed independent Human evidence provider"))
    _ <- installation.validateC
    reference = ContextReference(input.reference.identity, input.reference.revision)
    binding <- bindingC(core.component.get.core.instanceId.canonicalKey, target, input.choice, input.rationale, participant, reference)
    _ <- installation.evidence.admitC(core, reference, binding)
  } yield ()

  def operations(port: GoalPhaseNativeWorkContinuation.Port): Vector[spec.OperationDefinition] =
    Vector(new Operation(true, port), new Operation(false, port))
  private final class Operation(describe: Boolean, port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (describe)
      SmWorkflowComponent.GoalPhaseServiceService.DescribeGoalPhaseValidationRecoveryOperation
      else SmWorkflowComponent.GoalPhaseServiceService.RecoverGoalPhaseValidationOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains("GoalPhaseService") ||
          request.operation != (if (describe) describeOperation else recoveryOperation)) _invalid("Operation identity differs")
      else if (describe) NativeWorkflowOperationInput.textC(request, "sessionId").map(identity =>
        Action(request, identity, None, port))
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseValidationRecoveryInput](request, "input").flatMap { input =>
        if (input == null || !exact(input.sessionId) || input.reference == null ||
            !text(input.rationale) || !exact(input.reference.identity) || !exact(input.reference.revision))
          _invalid("input requires a declared Human direction and actual reference")
        else if (input.choice == GoalPhaseFixCheckDeferral.choice)
          GoalPhaseFixCheckDeferral.targetC(input.target).map(_ => Action(request, input.sessionId, Some(input), port))
        else targetC(input.target).flatMap { target =>
          if (!choicesFor(target).contains(input.choice)) _invalid("input choice is undeclared for the actual decoded target")
          else Consequence.success(Action(request, input.sessionId, Some(input), port))
        }
      }
  }
  private final case class Action(request: Request, sessionId: String, input: Option[V.GoalPhaseValidationRecoveryInput],
    port: GoalPhaseNativeWorkContinuation.Port) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(sessionId))
        selected = core.copy(executionContext = context)
        result <- input match {
          case None => port.describeValidationRecoveryC(sessionId, selected).map(NativeWorkflowOperationOutput.response(_))
          case Some(value) => port.recoverValidationC(value, selected).map(NativeWorkflowOperationOutput.response(_))
        }
      } yield result
    }
  }
  private def revision(value: String): Boolean = value != null && value.toLongOption.exists(n => n > 0 && n.toString == value)
  private def snapshot(value: O.Snapshot): Boolean = value != null && Vector(value.head, value.tree).forall(v =>
    v != null && v.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})"))
  private def exact(value: String): Boolean = value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
  private def text(value: String): Boolean = value != null && value.trim.nonEmpty && !value.contains('\u0000') &&
    java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value)
  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("Validation recovery: " + reason)
}
