package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.processexecution.{GitBranchName, GitPath}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncManagedFetch as F
import RepositorySyncManagedGitObservation as G
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as C
import RepositorySyncReviewDiffRefresh as Refresh
import RepositorySyncPurposeTestInterruption as T
import RepositorySyncPurposeTestOnlyContinuation as AdditionalTest

/** Explicit append-only direction for an ended invocation with no check result.
  * Description observes Git; adoption only appends a native mechanical record.
  * @since   Oct. 26, 2026
  *  version Nov. 21, 2026
  * @version Dec. 22, 2026
  */
private[smworkflow] object RepositorySyncValidationContinuation {
  val purpose = "repository-sync-validation-continuation"
  val policy = "sm-workflow.repository-sync-validation-continuation.v1"
  val describeOperation = "describeRepositorySyncValidationContinuation"
  val adoptionOperation = "adoptRepositorySyncValidationContinuation"
  val choices = Vector("AuthorizeNewValidation", "AdoptCurrentFullState", "Defer")
  val message = "The selected validation intent has no successful result; a returned execution error, if any, is retained separately. The trusted host must independently verify that " +
    "the original invocation ended or never started and attest priorExecutionEnded=true. Explicit acceptance " +
    "preserves its original UNKNOWN effects. AuthorizeNewValidation reuses only the successful prefix for the " +
    "unchanged clean candidate. AdoptCurrentFullState explicitly covers every listed staged and unstaged path " +
    "under the original FULL_STATE scope, invalidates the old candidate checks and creates a new checkpoint. " +
    "The path selection authorizes current full-state contents at normal staging time, not byte-identical Human " +
    "review: same-path content may change; index, status, path, HEAD and tracking drift refuse. Adoption stores " +
    "direction only. Run separate ordinary advanceRepositorySync for unfinished work. Defer writes nothing."

  final case class Target(sessionId: String, context: F.StartContext, root: String, endpoint: String,
    frontierRevision: String, frontierCause: String, namespace: String,
    candidateReference: ContextReference, candidateRevision: String, candidateBefore: G.Observed,
    candidateAfter: G.Observed, candidateTree: String, candidateMethod: String, checkpoint: String,
    validationPolicy: C.Policy, intentReference: ContextReference, intentRevision: String,
    checkIndex: Int, check: C.Check, successfulPrefix: Vector[C.Receipt], actual: G.Observed,
    indexTree: String, continuationPolicy: String, phase: Option[String] = None,
    executionError: Option[N.ValidationExecutionError] = None, attempt: Int = 0)
  object Target {
    private def _canonical(value: Json): Json = value.mapObject(_.filter { case (_, field) => !field.isNull }
      .mapValues(_canonical)).mapArray(_.map(_canonical))
    given Encoder[Target] = Encoder.instance[Target](value => _canonical(Json.obj(
      "phase" -> value.phase.asJson,
      "executionError" -> value.executionError.asJson,
      "attempt" -> Option.when(value.attempt > 0)(value.attempt).asJson,
      "sessionId" -> value.sessionId.asJson,
      "context" -> value.context.asJson,
      "root" -> value.root.asJson,
      "endpoint" -> value.endpoint.asJson,
      "frontierRevision" -> value.frontierRevision.asJson,
      "frontierCause" -> value.frontierCause.asJson,
      "namespace" -> value.namespace.asJson,
      "candidateReference" -> value.candidateReference.asJson,
      "candidateRevision" -> value.candidateRevision.asJson,
      "candidateBefore" -> value.candidateBefore.asJson,
      "candidateAfter" -> value.candidateAfter.asJson,
      "candidateTree" -> value.candidateTree.asJson,
      "candidateMethod" -> value.candidateMethod.asJson,
      "checkpoint" -> value.checkpoint.asJson,
      "validationPolicy" -> value.validationPolicy.asJson,
      "intentReference" -> value.intentReference.asJson,
      "intentRevision" -> value.intentRevision.asJson,
      "checkIndex" -> value.checkIndex.asJson,
      "check" -> value.check.asJson,
      "successfulPrefix" -> value.successfulPrefix.asJson,
      "actual" -> value.actual.asJson,
      "indexTree" -> value.indexTree.asJson,
      "continuationPolicy" -> value.continuationPolicy.asJson)))
    private val _raw: Decoder[Target] = Decoder.instance(cursor => for {
      phase <- cursor.get[Option[String]]("phase")
      executionerror <- cursor.get[Option[N.ValidationExecutionError]]("executionError")
      attempt <- cursor.get[Option[Int]]("attempt")
      sessionid <- cursor.get[String]("sessionId")
      context <- cursor.get[F.StartContext]("context")
      root <- cursor.get[String]("root")
      endpoint <- cursor.get[String]("endpoint")
      frontierrevision <- cursor.get[String]("frontierRevision")
      frontiercause <- cursor.get[String]("frontierCause")
      namespace <- cursor.get[String]("namespace")
      candidatereference <- cursor.get[ContextReference]("candidateReference")
      candidaterevision <- cursor.get[String]("candidateRevision")
      candidatebefore <- cursor.get[G.Observed]("candidateBefore")
      candidateafter <- cursor.get[G.Observed]("candidateAfter")
      candidatetree <- cursor.get[String]("candidateTree")
      candidatemethod <- cursor.get[String]("candidateMethod")
      checkpoint <- cursor.get[String]("checkpoint")
      validationpolicy <- cursor.get[C.Policy]("validationPolicy")
      intentreference <- cursor.get[ContextReference]("intentReference")
      intentrevision <- cursor.get[String]("intentRevision")
      checkindex <- cursor.get[Int]("checkIndex")
      check <- cursor.get[C.Check]("check")
      successfulprefix <- cursor.get[Vector[C.Receipt]]("successfulPrefix")
      actual <- cursor.get[G.Observed]("actual")
      indextree <- cursor.get[String]("indexTree")
      continuationpolicy <- cursor.get[String]("continuationPolicy")
    } yield Target(sessionid, context, root, endpoint, frontierrevision, frontiercause, namespace,
      candidatereference, candidaterevision, candidatebefore, candidateafter, candidatetree,
      candidatemethod, checkpoint, validationpolicy, intentreference, intentrevision, checkindex,
      check, successfulprefix, actual, indextree, continuationpolicy, phase, executionerror, attempt.getOrElse(0)))
    given Decoder[Target] = Decoder.instance(cursor => _raw(cursor).flatMap(value =>
      if (validTarget(value) && value.asJson == cursor.value) Right(value)
      else Left(io.circe.DecodingFailure("Continuation target requires the exact complete canonical contract", cursor.history))))
  }
  final case class Direction(target: Target, choice: String, rationale: String, participant: String,
    reference: ContextReference, priorExecutionEnded: Boolean, acceptOriginalUncertainty: Boolean)
  object Direction {
    given Encoder[Direction] = deriveEncoder
    private val _raw: Decoder[Direction] = deriveDecoder
    given Decoder[Direction] = Decoder.instance(cursor => _raw(cursor).flatMap(value =>
      if (value.asJson == cursor.value && value.choice != "Defer" && bindingC("retained", value.target,
          value.choice, value.rationale, value.participant, value.reference, value.priorExecutionEnded,
          value.acceptOriginalUncertainty).isSuccess) Right(value)
      else Left(io.circe.DecodingFailure("Continuation direction is incomplete or invalid", cursor.history))))
  }
  final case class Answer(choice: String, rationale: String, priorExecutionEnded: Boolean, acceptOriginalUncertainty: Boolean)
  def decodeAnswer(value: Json): Either[String, Answer] = for {
    wire <- Option(value).toRight("Continuation answer is absent")
    answer <- wire.as[Answer].left.map(_.message)
    _ <- Either.cond(answer.asJson == wire && choices.contains(answer.choice) && _exact(answer.rationale) &&
      (answer.choice == "Defer" || (answer.priorExecutionEnded && answer.acceptOriginalUncertainty)), (),
      "Continuation answer requires exact fields and explicit terminal/uncertainty acceptance")
  } yield answer
  def decodePublicAnswer(value: Json): Either[String, Answer] =
    GoalPhaseNativeMetadata.normalizePublicJson(value).flatMap(decodeAnswer)
  final case class Saved(stage: N.Stage, direction: Direction) {
    def namespace: String = RepositorySyncValidationContinuation.namespace(direction.target)
  }
  final case class Source(session: F.Session, store: N.Store, candidate: N.Stage, intent: N.Stage, target: Target)
  trait EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: Json): Consequence[Unit]
    def purposeTestTerminationC(core: ActionCall.Core, reference: ContextReference,
      target: RepositorySyncPurposeTestInterruption.Target): Consequence[Option[RepositorySyncPurposeTestInterruption.Observation]] =
      Consequence.securityPermissionDenied("Purpose Test interruption requires an independently admitted host observation")
  }
  final case class Installation(evidence: EvidencePort) {
    def validateC: Consequence[Unit] = if (evidence != null) Consequence.unit
      else N.invalid("validation continuation requires its independent host evidence port")
  }
  private def _exact(value: String): Boolean = value != null && value.nonEmpty && value.trim == value &&
    !value.exists(_.isControl)
  private def _revision(value: String): Boolean = value != null && value.matches("[1-9][0-9]*") &&
    BigInt(value) < BigInt(Long.MaxValue) - 8
  private def _oid(value: String): Boolean = value != null && value.matches("[0-9a-f]{40}|[0-9a-f]{64}")
  private def _ref(value: ContextReference): Boolean = value != null && _exact(value.identity) && _exact(value.revision)
  private def _observed(value: G.Observed): Boolean = value != null && _exact(value.branch) &&
    GitBranchName.parseC(value.branch).isSuccess && _oid(value.head) &&
    _oid(value.tree) && value.trackingTip != null && value.trackingTip.exists(_oid) && value.counts != null &&
    value.counts.exists(c => c != null && c.localAhead >= 0 && c.remoteAhead >= 0) && value.mergeBase != null &&
    value.mergeBase.exists(_oid) && value.dirty != null && value.dirty.forall(p => p != null && _exact(p.path) &&
      GitPath.parseC(p.path).isSuccess && p.renamedFrom != null &&
      p.renamedFrom.forall(path => _exact(path) && GitPath.parseC(path).isSuccess) && !p.unmerged &&
      " MADRCU?!T".contains(p.index) && " MADRCU?!T".contains(p.worktree))
  def namespace(target: Target): String = "validation-continuation-" + target.frontierRevision
  def adoptionKey(target: Target): String = namespace(target) + "-adopted"
  def validTarget(t: Target): Boolean = t != null && N.validPhase(t.phase) && _exact(t.sessionId) && t.context != null &&
    t.context.productIterator.forall(v => v.isInstanceOf[String] && _exact(v.asInstanceOf[String])) &&
    _exact(t.root) && _exact(t.endpoint) && scala.util.Try(java.nio.file.Path.of(t.root).isAbsolute).getOrElse(false) && _revision(t.frontierRevision) &&
    _exact(t.frontierCause) && t.namespace != null && (t.namespace.isEmpty || t.namespace.matches("validation-continuation-[1-9][0-9]*")) &&
    _ref(t.candidateReference) && t.candidateReference.revision == "1" && _revision(t.candidateRevision) && _observed(t.candidateBefore) &&
    _observed(t.candidateAfter) && t.candidateAfter.dirty.isEmpty && _oid(t.candidateTree) &&
    t.candidateTree == t.candidateAfter.tree && Set("equal", "local-ahead", "fast-forward")(t.candidateMethod) &&
    t.checkpoint != null && (t.checkpoint.isEmpty || _oid(t.checkpoint)) && t.validationPolicy != null &&
    t.validationPolicy.validateC.isSuccess && _ref(t.intentReference) && t.intentReference.revision == "1" && _revision(t.intentRevision) &&
    (if (t.executionError.isEmpty) t.intentRevision == t.frontierRevision
      else BigInt(t.intentRevision) + 1 == BigInt(t.frontierRevision)) && t.checkIndex >= 0 && t.checkIndex <= t.validationPolicy.checks.size &&
    t.check != null && (Vector(C.Check("index-local", 0)) ++ t.validationPolicy.checks).lift(t.checkIndex).contains(t.check) &&
    t.successfulPrefix != null && t.successfulPrefix.size == t.checkIndex &&
    validPrefix(t.successfulPrefix, t.validationPolicy) && _observed(t.actual) && _oid(t.indexTree) &&
    t.actual.head == t.candidateAfter.head && t.actual.tree == t.candidateAfter.tree &&
    t.actual.branch == t.candidateAfter.branch && t.actual.trackingTip == t.candidateAfter.trackingTip &&
    t.continuationPolicy == policy &&
    t.candidateReference.identity == t.sessionId + ":native-" + N.phaseKey(t.phase, t.namespace, "integrated") &&
    t.attempt >= 0 && t.intentReference.identity == t.sessionId + ":native-" + N.phaseKey(t.phase, t.namespace,
      "validation-intent-" + t.checkIndex + C.retrySuffix(t.attempt)) &&
    t.executionError.forall(e => e.check == t.check.identity && e.intent == t.intentReference.identity &&
      (e.kind != "prerequisite-unavailable" || t.check.native.nonEmpty) && N.validExecutionError(e, t.check.native)) &&
    t.frontierCause == "native-repository:" + t.sessionId + ":" + N.phaseKey(t.phase, t.namespace,
      (if (t.executionError.isEmpty) "validation-intent-" else "validation-error-") + t.checkIndex + C.retrySuffix(t.attempt))
  private[admission] def validPrefix(receipts: Vector[C.Receipt], policy: C.Policy): Boolean =
    receipts != null && policy != null && receipts.size <= policy.checks.size + 1 &&
      receipts.zipWithIndex.forall { (r, i) => r != null &&
        (Vector(C.Check("index-local", 0)) ++ policy.checks).lift(i).exists(_.identity == r.identity) } &&
      C.successful(receipts, merge = false, selected = policy.checks)
  def decodeTarget(value: Json): Either[String, Target] = Option(value).toRight("Continuation target is absent")
    .flatMap(_.as[Target].left.map(_.message))
  def decodePublicTarget(value: Json): Either[String, Target] =
    GoalPhaseNativeMetadata.normalizePublicJson(value).flatMap(decodeTarget)
  sealed trait AnyTarget {
    def sessionId: String
    def choices: Vector[String]
  }
  final case class OriginalTarget(value: Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = RepositorySyncValidationContinuation.choices
  }
  final case class RequiredLintTarget(value: RepositorySyncRequiredLintContinuation.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = RepositorySyncRequiredLintContinuation.choices
  }
  final case class ReviewInputsTarget(value: RepositorySyncReviewInputContinuation.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = RepositorySyncReviewInputContinuation.availableChoices(value)
  }
  final case class RefreshReviewDiffTarget(value: Refresh.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = Refresh.choices
  }
  final case class FormalFailureTarget(value: RepositorySyncFormalFailureContinuation.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = RepositorySyncFormalFailureContinuation.availableChoices(value)
  }
  final case class MergeCheckTarget(value: RepositorySyncMergeCheckContinuation.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = RepositorySyncRevisedMergeCandidate.availableChoices(value)
  }
  final case class PurposeContentTarget(value: RepositorySyncPurposeContentContinuation.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = RepositorySyncPurposeContentContinuation.choices
  }
  final case class PurposeMaterializationTarget(value: RepositorySyncPurposeMaterializationContinuation.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = RepositorySyncPurposeMaterializationContinuation.choices
  }
  final case class PurposeTestInterruptionTarget(value: RepositorySyncPurposeTestInterruption.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = T.availableChoices(value)
  }
  final case class PurposeAdditionalTestOnlyTarget(value: AdditionalTest.Target) extends AnyTarget {
    def sessionId: String = value.sessionId
    def choices: Vector[String] = AdditionalTest.choices
  }
  /** Dispatch on the explicit discriminator, never on a failed decoder. */
  def decodeAnyTarget(value: Json): Either[String, AnyTarget] = for {
    wire <- Option(value).toRight("Continuation target is absent")
    discriminator <- wire.hcursor.get[String]("continuationPolicy").left.map(_.message)
    target <- discriminator match {
      case `policy` => decodeTarget(wire).map(OriginalTarget(_))
      case RepositorySyncRequiredLintContinuation.policy => RepositorySyncRequiredLintContinuation.decodeTarget(wire).map(RequiredLintTarget(_))
      case RepositorySyncReviewInputContinuation.policy | RepositorySyncReviewInputContinuation.supplementalPolicy |
          RepositorySyncReviewInputContinuation.ordinaryPolicy =>
        RepositorySyncReviewInputContinuation.decodeTarget(wire).map(ReviewInputsTarget(_))
      case Refresh.policy | Refresh.ordinaryPolicy => Refresh.decodeTarget(wire).map(RefreshReviewDiffTarget(_))
      case RepositorySyncFormalFailureContinuation.policy => RepositorySyncFormalFailureContinuation.decodeTarget(wire).map(FormalFailureTarget(_))
      case RepositorySyncFormalFailureContinuation.selectionPolicy => RepositorySyncFormalFailureContinuation.decodeTarget(wire).map(FormalFailureTarget(_))
      case RepositorySyncFormalFailureContinuation.reconstructionPolicy => RepositorySyncFormalFailureContinuation.decodeTarget(wire).map(FormalFailureTarget(_))
      case RepositorySyncMergeCheckContinuation.policy => RepositorySyncMergeCheckContinuation.decodeTarget(wire).map(MergeCheckTarget(_))
      case RepositorySyncPurposeContentContinuation.policy => RepositorySyncPurposeContentContinuation.decodeTarget(wire).map(PurposeContentTarget(_))
      case RepositorySyncPurposeMaterializationContinuation.policy => RepositorySyncPurposeMaterializationContinuation.decodeTarget(wire).map(PurposeMaterializationTarget(_))
      case AdditionalTest.policy => AdditionalTest.decodeTarget(wire).map(PurposeAdditionalTestOnlyTarget(_))
      case T.policy | T.legacyPolicy => T.decodeTarget(wire).map(PurposeTestInterruptionTarget(_))
      case _ => Left("Unrecognized repository validation continuation policy")
    }
  } yield target
  /** The review-input target restores literal environment names, so its owner decodes the public form.
    * An already normalized public target is accepted unchanged. */
  def decodePublicAnyTarget(value: Json): Either[String, AnyTarget] =
    if (_is_review_input_target(value)) RepositorySyncReviewInputContinuation.decodePublicTarget(value).map(ReviewInputsTarget(_))
    else GoalPhaseNativeMetadata.normalizePublicJson(value).flatMap(decodeAnyTarget)
  private val _discriminator_names = Vector("continuationPolicy", "continuation_policy", "continuation-policy")
  private def _is_review_input_target(value: Json): Boolean = value != null &&
    _discriminator_names.flatMap(value.hcursor.get[String](_).toOption).exists(Set(
      RepositorySyncReviewInputContinuation.policy, RepositorySyncReviewInputContinuation.supplementalPolicy,
      RepositorySyncReviewInputContinuation.ordinaryPolicy))
  def decodeAnyAnswer(target: AnyTarget, value: Json): Either[String, Answer] = target match {
    case OriginalTarget(_) => decodeAnswer(value)
    case RequiredLintTarget(_) => RepositorySyncRequiredLintContinuation.decodeAnswer(value)
    case ReviewInputsTarget(_) => RepositorySyncReviewInputContinuation.decodeAnswer(value)
    case RefreshReviewDiffTarget(_) => Refresh.decodeAnswer(value)
    case FormalFailureTarget(target) => RepositorySyncFormalFailureContinuation.decodeAnswer(target, value).flatMap(answer =>
      Either.cond(RepositorySyncFormalFailureContinuation.validAssertions(target, answer.choice,
        answer.priorExecutionEnded, answer.acceptOriginalUncertainty), answer,
        "Formal failure answer must attest only an actual pending old worker"))
    case PurposeContentTarget(_) => RepositorySyncPurposeContentContinuation.decodeAnswer(value)
    case PurposeMaterializationTarget(_) => RepositorySyncPurposeMaterializationContinuation.decodeAnswer(value)
    case PurposeAdditionalTestOnlyTarget(_) => AdditionalTest.decodeAnswer(value)
    case PurposeTestInterruptionTarget(target) => T.decodeAnswer(target, value)
    case MergeCheckTarget(target) => RepositorySyncMergeCheckContinuation.decodeAnswer(value).flatMap(answer =>
      Either.cond(RepositorySyncMergeCheckContinuation.admitsAnswer(target, answer.choice,
        answer.priorExecutionEnded, answer.acceptOriginalUncertainty), answer,
        "Merge check direction is unavailable for the selected candidate"))
  }
  def decodePublicAnyAnswer(target: AnyTarget, value: Json): Either[String, Answer] =
    GoalPhaseNativeMetadata.normalizePublicJson(value).flatMap(decodeAnyAnswer(target, _))
  def anyTargetC(value: Record): Consequence[AnyTarget] = if (value == null) N.invalid("continuation target is absent")
    else value.toJsonStringC.flatMap(raw => io.circe.parser.parse(raw).left.map(_.message)
      .flatMap(decodePublicAnyTarget).fold(N.invalid, Consequence.success))
  def bindingAnyC(component: String, target: AnyTarget, choice: String, rationale: String, participant: String,
    reference: ContextReference, ended: Boolean, accepted: Boolean): Consequence[Json] = target match {
    case OriginalTarget(value) => bindingC(component, value, choice, rationale, participant, reference, ended, accepted)
    case RequiredLintTarget(value) => RepositorySyncRequiredLintContinuation.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case ReviewInputsTarget(value) => RepositorySyncReviewInputContinuation.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case RefreshReviewDiffTarget(value) => Refresh.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case FormalFailureTarget(value) => RepositorySyncFormalFailureContinuation.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case PurposeContentTarget(value) => RepositorySyncPurposeContentContinuation.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case PurposeMaterializationTarget(value) => RepositorySyncPurposeMaterializationContinuation.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case PurposeAdditionalTestOnlyTarget(value) => AdditionalTest.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case PurposeTestInterruptionTarget(value) => RepositorySyncPurposeTestInterruption.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
    case MergeCheckTarget(value) => RepositorySyncMergeCheckContinuation.bindingC(component, value, choice,
      rationale, participant, reference, ended, accepted)
  }
  def targetC(value: Record): Consequence[Target] = if (value == null) N.invalid("continuation target is absent")
    else value.toJsonStringC.flatMap(raw => io.circe.parser.parse(raw).left.map(_.message)
      .flatMap(decodePublicTarget).fold(N.invalid, Consequence.success))
  def targetRecord(value: Target): Record = GoalPhaseNativeMetadata.record(value.asJson)
  def bindingC(component: String, target: Target, choice: String, rationale: String, participant: String,
    reference: ContextReference, ended: Boolean, accepted: Boolean): Consequence[Json] =
    if (!_exact(component) || !validTarget(target) || !choices.contains(choice) || !_exact(rationale) ||
        participant != target.context.participantIdentity || !_ref(reference) ||
        (choice != "Defer" && (!ended || !accepted)) ||
        (choice == "AuthorizeNewValidation" && (target.actual != target.candidateAfter ||
          target.actual.dirty.nonEmpty || target.indexTree != target.candidateTree)) ||
        (choice == "AdoptCurrentFullState" && (target.context.syncMode != "FULL_STATE" || target.actual.dirty.isEmpty)))
      N.invalid("continuation requires the exact choice, candidate scope, existing authority and independent terminal/uncertainty assertions")
    else Consequence.success(Json.obj("componentInstance" -> component.asJson,
      "repositoryValidationContinuation" -> Json.obj("target" -> target.asJson,
        "answer" -> Json.obj("choice" -> choice.asJson, "rationale" -> rationale.asJson,
          "participant" -> participant.asJson, "reference" -> reference.asJson,
          "priorExecutionEnded" -> ended.asJson, "acceptOriginalUncertainty" -> accepted.asJson))))
  def selectBinding(value: Json): Either[String, Json] = for {
    wire <- Option(value).toRight("Continuation binding is absent")
    component <- wire.hcursor.get[String]("componentInstance").left.map(_.message)
    raw <- wire.hcursor.downField("repositoryValidationContinuation").get[Json]("target").left.map(_.message)
    target <- decodeAnyTarget(raw)
    answer = wire.hcursor.downField("repositoryValidationContinuation").downField("answer")
    choice <- answer.get[String]("choice").left.map(_.message)
    rationale <- answer.get[String]("rationale").left.map(_.message)
    participant <- answer.get[String]("participant").left.map(_.message)
    reference <- answer.get[ContextReference]("reference").left.map(_.message)
    ended <- answer.get[Boolean]("priorExecutionEnded").left.map(_.message)
    accepted <- answer.get[Boolean]("acceptOriginalUncertainty").left.map(_.message)
    binding <- bindingAnyC(component, target, choice, rationale, participant, reference, ended, accepted)
      .map[Either[String, Json]](Right(_)).fold(e => Left(e.toString), identity)
    _ <- Either.cond(binding == wire, (), "Continuation binding fields differ")
  } yield binding

  private def _prefix_c(current: InstanceRecord, revision: InstanceRevision): Consequence[InstanceRecord] =
    current.history.find(_.revision == revision).map { entry => current.copy(revision = entry.revision,
      lifecycle = entry.lifecycle, currentProgression = entry.currentProgression, correlation = entry.correlation,
      causation = entry.causation, derivedCompositeOccurrence = entry.derivedCompositeOccurrence,
      committedPredecessor = entry.committedPredecessor, suspension = entry.suspension,
      history = current.history.takeWhile(_.revision.value <= revision.value)) }.map(Consequence.success)
      .getOrElse(N.invalid("continuation references an absent native history frontier"))
  def selectedC(store: N.Store, current: InstanceRecord): Consequence[Option[Saved]] =
    store.phaseHistory(current).reverse.find(_.currentProgression.contains(ProgressionReference("sync.ValidationContinuationAdmitted"))) match {
      case None => Consequence.success(None)
      case Some(entry) =>
        val pattern = (java.util.regex.Pattern.quote("native-repository:" + store.identity + ":" + store.scoped("").key("validation-continuation-")) +
          "([1-9][0-9]*)-adopted").r
        entry.causation.value match {
          case pattern(source) => for {
            saved <- store.scoped("").loadC("validation-continuation-" + source + "-adopted").flatMap(
              _.map(Consequence.success).getOrElse(N.invalid("selected continuation has no actual retained adoption")))
            direction <- saved.payload.continuation.map(Consequence.success).getOrElse(N.invalid("adoption direction is absent"))
            _ <- direction.asJson.as[Direction].fold(e => N.invalid(e.message), _ => Consequence.unit)
            _ <- if (_revision(source) && direction.target.frontierRevision == source) Consequence.unit
              else N.invalid("selected continuation source revision is malformed or crossed")
            before <- _prefix_c(current, InstanceRevision(source.toLong))
            next <- _prefix_c(current, entry.revision)
            previous <- selectedC(store.scoped(""), before)
            originalstore = previous.fold(store.scoped(""))(s => store.scoped(s.namespace, Some(s.direction)))
            candidate <- originalstore.loadC("integrated").flatMap(_.map(Consequence.success)
              .getOrElse(N.invalid("adopted direction lost its original candidate")))
            original <- C.integrationSourceC(candidate)
            actualcandidate <- _prefix_c(before, original.record.revision)
            suffix = C.retrySuffix(direction.target.attempt)
            intent <- originalstore.loadC("validation-intent-" + direction.target.checkIndex + suffix).flatMap(_.map(Consequence.success)
              .getOrElse(N.invalid("adopted direction lost its original resultless intent")))
            result <- originalstore.loadC("validation-result-" + direction.target.checkIndex + suffix)
            error <- originalstore.loadC("validation-error-" + direction.target.checkIndex + suffix)
            state <- intent.payload.validation.map(Consequence.success).getOrElse(N.invalid("adopted original intent has no check selection"))
            _ <- if (actualcandidate == original.record && direction.target.namespace == originalstore.namespace &&
                _frontier_matches(intent, error, before, direction.target.executionError) && result.isEmpty &&
                direction.target.candidateRevision == original.record.revision.value.toString &&
                direction.target.candidateBefore == original.payload.before &&
                original.payload.after.contains(direction.target.candidateAfter) &&
                original.payload.indexTree.contains(direction.target.candidateTree) &&
                original.payload.method.contains(direction.target.candidateMethod) &&
                state.sourceRevision == direction.target.candidateRevision && state.selected == direction.target.validationPolicy.checks &&
                state.mode == direction.target.validationPolicy.mode && state.reason == direction.target.validationPolicy.reason &&
                state.receipts == direction.target.successfulPrefix && original.payload.continuation == originalstore.continuation)
              Consequence.unit else N.invalid("adopted direction crosses its exact original candidate, intent or receipt selection")
            _ <- _validate_prior_attempts_c(originalstore, before, direction.target.checkIndex, direction.target.attempt, state)
            _ <- _validate_receipts_c(originalstore, original, state, direction.target.validationPolicy, before)
            _ <- if (saved.record == next && direction.target.frontierRevision == source &&
                direction.target.phase == store.phase && direction.target.sessionId == store.identity && direction.target.context == store.context &&
                direction.target.root == store.original.repositoryRoot &&
                direction.target.endpoint == store.declaration.target.endpoint &&
                store.declaration.target.root.toString == direction.target.root &&
                store.declaration.target.localBranch == store.context.localBranch &&
                store.declaration.target.remote == store.context.trackingRemote &&
                store.declaration.target.remoteBranch == store.context.trackingBranch &&
                store.declaration.input.repositoryIdentity == store.context.repositoryIdentity &&
                store.declaration.input.remoteEndpointIdentity == store.context.remoteEndpointIdentity &&
                store.declaration.input.syncMode == store.context.syncMode &&
                before.causation.value == direction.target.frontierCause && next.revision == before.revision.next &&
                next.history.dropRight(1) == before.history && before.suspension.isEmpty &&
                before.lifecycle == Lifecycle.Active && next.lifecycle == Lifecycle.Active && next.suspension.isEmpty)
              Consequence.unit else N.invalid("selected continuation crosses its actual adjacent source, scope or native receipt")
          } yield Some(Saved(saved, direction))
          case _ => N.invalid("selected continuation native causation is malformed or foreign")
        }
    }

  def sourceC(identity: String, d: F.Declaration, definition: DefinitionBinding, core: ActionCall.Core,
    policy: C.Policy, acknowledge: String => Consequence[Unit]): Consequence[Source] = for {
    session <- F.sessionC(identity, d, definition, core)
    current = session.started.current
    _ <- if (d.input.repositoryIdentity == session.context.repositoryIdentity &&
        d.input.localBranch == session.context.localBranch && d.input.trackingRemote == session.context.trackingRemote &&
        d.input.trackingBranch == session.context.trackingBranch &&
        d.input.remoteEndpointIdentity == session.context.remoteEndpointIdentity && d.input.syncMode == session.context.syncMode)
      Consequence.unit else N.invalid("current repository host scope differs from the original Start context")
    _ <- if (current.lifecycle == Lifecycle.Active && current.suspension.isEmpty &&
        current.currentProgression.contains(ProgressionReference("sync.IntegrationValidationChecking"))) Consequence.unit
      else N.invalid("continuation supports only active unsuspended nonmerge resultless validation; use the existing owner route for merge, repair, checkpoint, completed or cancelled state")
    base <- N.bindC(session, d, core, acknowledge)
    adopted <- selectedC(base, current)
    store = adopted.fold(base)(s => base.scoped(s.namespace, Some(s.direction)))
    candidate <- store.loadC("integrated").flatMap(_.map(Consequence.success).getOrElse(N.invalid("continuation has no actual integrated candidate")))
    source <- C.integrationSourceC(candidate)
    original <- _prefix_c(current, source.record.revision)
    _ <- if (original == source.record && source.payload.continuation == store.continuation &&
        source.record.causation.value == "native-repository:" + identity + ":" + store.key("integrated")) Consequence.unit
      else N.invalid("continuation candidate is not the actual selected native history source")
    _ <- policy.validateC
    prefix = "native-repository:" + identity + ":" + store.key("")
    relative = current.causation.value.stripPrefix(prefix)
    pattern = "validation-(?:intent|error)-([0-9]+)(?:-retry-([1-9][0-9]*))?".r
    selected <- relative match {
      case pattern(rawIndex, rawAttempt) if current.causation.value.startsWith(prefix) =>
        scala.util.Try((rawIndex.toInt, Option(rawAttempt).fold(0)(_.toInt))).toOption
          .filter((index, _) => index >= 0 && index <= policy.checks.size).map(Consequence.success)
          .getOrElse(N.invalid("validation frontier ordinal exceeds the selected checks"))
      case _ => N.invalid("current frontier is not a selected validation intent or returned error")
    }
    (index, attempt) = selected
    suffix = C.retrySuffix(attempt)
    intent <- store.loadC("validation-intent-" + index + suffix).flatMap(_.map(Consequence.success)
      .getOrElse(N.invalid("continuation intent is absent")))
    result <- store.loadC("validation-result-" + index + suffix)
    error <- store.loadC("validation-error-" + index + suffix)
    state <- intent.payload.validation.map(Consequence.success).getOrElse(N.invalid("continuation intent has no selected check facts"))
    _ <- if (_frontier_matches(intent, error, current, error.flatMap(_.payload.validationExecutionError)) &&
        result.isEmpty && intent.payload.stage == "IntegrationValidationChecking" &&
        state.sourceRevision == source.record.revision.value.toString && state.mode == policy.mode &&
        state.reason == policy.reason && state.selected == policy.checks && state.receipts.size == index &&
        validPrefix(state.receipts, policy) && intent.payload.continuation == store.continuation)
      Consequence.unit else N.invalid("continuation source, result absence or exact selected check policy differs")
    _ <- _validate_prior_attempts_c(store, current, index, attempt, state)
    _ <- _validate_receipts_c(store, source, state, policy, current)
    native <- G.inspectC(core)
    _ <- store.scopeC(native.observed)
    tree <- G.indexTreeC(core)
    _ <- if (native.mergeHead.isEmpty && !native.observed.dirty.exists(_.unmerged) &&
        source.payload.after.exists(old => old.head == native.observed.head && old.tree == native.observed.tree &&
          old.branch == native.observed.branch && old.trackingTip == native.observed.trackingTip &&
          old.counts == native.observed.counts && old.mergeBase == native.observed.mergeBase)) Consequence.unit
      else N.invalid("HEAD, tracking or merge scope changed; use the existing repository owner route")
    target = Target(identity, session.context, source.payload.root, d.target.endpoint, current.revision.value.toString,
      current.causation.value, store.namespace, ContextReference(store.reference("integrated").identity, "1"),
      source.record.revision.value.toString, source.payload.before, source.payload.after.get, source.payload.indexTree.get,
      source.payload.method.get, source.payload.checkpoint.getOrElse(""), policy,
      ContextReference(store.reference("validation-intent-" + index + suffix).identity, "1"), intent.record.revision.value.toString,
      index, (Vector(C.Check("index-local", 0)) ++ policy.checks)(index), state.receipts, native.observed, tree,
      RepositorySyncValidationContinuation.policy, store.phase, error.flatMap(_.payload.validationExecutionError), attempt)
    _ <- if (validTarget(target)) Consequence.unit else N.invalid("continuation target is incomplete")
  } yield Source(session, store, source, intent, target)

  private def _frontier_matches(intent: N.Stage, error: Option[N.Stage], current: InstanceRecord,
    expected: Option[N.ValidationExecutionError]): Boolean = error match {
    case None => expected.isEmpty && intent.record == current
    case Some(saved) => expected.nonEmpty && saved.record == current &&
      saved.record.revision == intent.record.revision.next && saved.record.history.dropRight(1) == intent.record.history &&
      saved.payload.validationExecutionError == expected &&
      saved.payload.copy(validationExecutionError = None) == intent.payload
  }

  private def _validate_prior_attempts_c(store: N.Store, current: InstanceRecord, index: Int,
    attempt: Int, state: C.State): Consequence[Unit] =
    (0 until attempt).foldLeft(Consequence.unit) { (prior, ordinal) => prior.flatMap { _ =>
      val suffix = C.retrySuffix(ordinal)
      val intentKey = "validation-intent-" + index + suffix
      for {
      intent <- store.loadC(intentKey).flatMap(_.map(Consequence.success)
        .getOrElse(N.invalid("prior retry intent is absent")))
      error <- store.loadC("validation-error-" + index + suffix).flatMap(_.map(Consequence.success)
        .getOrElse(N.invalid("prior retry requires an actual returned error")))
      next <- store.loadC("validation-intent-" + index + C.retrySuffix(ordinal + 1)).flatMap(_.map(Consequence.success)
        .getOrElse(N.invalid("retry successor intent is absent")))
      result <- store.loadC("validation-result-" + index + suffix)
      actual <- _prefix_c(current, error.record.revision)
      _ <- if (index > 0 && result.isEmpty && actual == error.record &&
          intent.payload.validation.contains(state) && next.payload.validation.contains(state) &&
          error.record.revision == intent.record.revision.next && error.record.history.dropRight(1) == intent.record.history &&
          next.record.revision == error.record.revision.next && next.record.history.dropRight(1) == error.record.history &&
          error.payload.copy(validationExecutionError = None) == intent.payload &&
          error.payload.validationExecutionError.exists(e => e.check == state.selected(index - 1).identity &&
            e.intent == store.reference(intentKey).identity && N.validExecutionError(e, state.selected(index - 1).native))) Consequence.unit
        else N.invalid("retry chain crosses its actual error, check or successful prefix")
    } yield () }}

  /** The retained state of one check intent. A managed SBT run stores its execution intent with the check intent,
    * and its receipt reports the same one. A reused receipt keeps the intent of its original run, so this row has none. */
  private[admission] def intentState(state: C.State, index: Int, session: InstanceIdentity): C.State =
    state.copy(receipts = state.receipts.take(index), sbtIntent = state.receipts.lift(index).flatMap(_.managedSbt).map(_.intent)
      .filter(intent => intent.ownerContext.session == session &&
        intent.ownerContext.sourceRevision.value.toString == state.sourceRevision))

  private def _validate_receipts_c(store: N.Store, source: N.Stage, state: C.State, policy: C.Policy,
    current: InstanceRecord): Consequence[Unit] = {
    val seed = source.payload.continuation.filter(_.choice == "AuthorizeNewValidation").map(_.target.successfulPrefix).getOrElse(Vector.empty)
    if (state.receipts.take(seed.size) != seed || !validPrefix(seed, policy))
      N.invalid("continuation seeded receipts differ from the actual adopted original prefix")
    else (seed.size until state.receipts.size).foldLeft(Consequence.success(source)) { (prior, index) => prior.flatMap { previous =>
      def find(previousAttempt: N.Stage, attempt: Int): Consequence[N.Stage] = {
        val suffix = C.retrySuffix(attempt)
        val intentKey = "validation-intent-" + index + suffix
        val resultKey = "validation-result-" + index + suffix
        for {
          intent <- store.loadC(intentKey).flatMap(_.map(Consequence.success)
            .getOrElse(N.invalid("successful prefix lacks its selected check intent")))
          error <- store.loadC("validation-error-" + index + suffix)
          saved <- store.loadC(resultKey)
          _ <- if (intent.record.revision == previousAttempt.record.revision.next &&
              intent.record.history.dropRight(1) == previousAttempt.record.history &&
              intent.payload.validation.contains(intentState(state, index, current.identity))) Consequence.unit
            else N.invalid("successful prefix intent crosses its prior attempt or candidate")
          result <- error match {
            case Some(e) if saved.isEmpty && index > 0 && attempt < Int.MaxValue &&
                e.record.revision == intent.record.revision.next && e.record.history.dropRight(1) == intent.record.history &&
                e.payload.copy(validationExecutionError = None) == intent.payload &&
                e.payload.validationExecutionError.exists(value => value.check == state.selected(index - 1).identity &&
                  value.intent == store.reference(intentKey).identity && N.validExecutionError(value, state.selected(index - 1).native)) => find(e, attempt + 1)
            case Some(_) => N.invalid("successful prefix contains a crossed returned error")
            case None => saved.map(Consequence.success).getOrElse(N.invalid("successful prefix lacks its actual check result"))
          }
          actual <- _prefix_c(current, result.record.revision)
          _ <- if (actual == result.record && result.payload.validation.contains(state.copy(receipts = state.receipts.take(index + 1))) &&
              result.payload.stage == "IntegrationValidationChecking") Consequence.unit
            else N.invalid("successful prefix crosses its selected result and native history")
          _ <- if (error.nonEmpty || (result.record.revision == intent.record.revision.next &&
              result.record.history.dropRight(1) == intent.record.history &&
              result.record.causation.value == "native-repository:" + store.identity + ":" + store.key(resultKey))) Consequence.unit
            else N.invalid("successful prefix result is not adjacent to its exact intent")
        } yield result
      }
      find(previous, 0)
    }}.map(_ => ())
  }

  def describeC(identity: String, d: F.Declaration, definition: DefinitionBinding, core: ActionCall.Core,
    policy: C.Policy, acknowledge: String => Consequence[Unit],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port] = None,
    purposeTestEvidencePolicy: Option[String] = None): Consequence[V.RepositorySyncValidationContinuationDescriptionResult] = for {
    selectedpolicy <- _purpose_test_policy_c(purposeTestEvidencePolicy)
    session <- F.sessionC(identity, d, definition, core)
    result <-
      if (T.descriptionFrontier(session.started.current))
        _describe_interruption_c(session, d, core, acknowledge, selectedpolicy)
      else if (selectedpolicy.nonEmpty)
        N.invalid("The requested Purpose Test evidence policy requires the exact Purpose Test interruption frontier")
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.PurposeInventory")))
        RepositorySyncPurposeContentContinuation.describeC(identity, d, definition, core, acknowledge)
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.PurposeMaterializing")))
        RepositorySyncPurposeMaterializationContinuation.describeC(identity, d, definition, core, acknowledge)
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.PurposeMaterialized")))
        AdditionalTest.describeC(session, d, core, policy, acknowledge)
      else if (session.started.current.currentProgression.exists(p =>
          Set("sync.ValidationChecking", "sync.ValidationPreparationRejected", "sync.ValidationRepairRequired")(p.value))) for {
        store <- N.bindC(session, d, core, acknowledge)
        candidate <- store.currentMergeCandidateC(session.started.current)
        failed <- C.retainedFailureC(store, candidate.pending, policy, candidate.namespace)
        result <- if (failed.exists(RepositorySyncMergeCheckContinuation.failedFixCheck) ||
            (failed.isEmpty && !session.started.current.currentProgression.contains(ProgressionReference("sync.ValidationRepairRequired"))))
          RepositorySyncMergeCheckContinuation.describeC(identity, d, definition, core, policy, acknowledge)
          else RepositorySyncFormalFailureContinuation.describeC(identity, d, definition, core, policy, acknowledge)
      } yield result
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.PurposeRepairRequired")))
        RepositorySyncFormalFailureContinuation.describeC(identity, d, definition, core, policy, acknowledge)
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.RepairDecisionRequired")))
        RepositorySyncMergeCheckContinuation.describeC(identity, d, definition, core, policy, acknowledge)
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.ReviewDecisionRequired")))
        review.map(port => RepositorySyncReviewInputContinuation.describeC(identity, d, definition, core, policy, acknowledge, port))
          .getOrElse(N.invalid("review-input description requires the installed independent review Port"))
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.ReviewInputContinuationAdmitted")))
        RepositorySyncReviewInputContinuation.describeRunningC(session, d, core, acknowledge).flatMap {
          case Some(value) => Consequence.success(value)
          case None => _describe_v1_c(identity, d, definition, core, policy, acknowledge)
        }
      else if (session.started.current.currentProgression.contains(ProgressionReference("sync.MergeValidated")))
        Refresh.describeC(session, d, core, policy, acknowledge).flatMap {
          case Some(value) => Consequence.success(value)
          case None => RepositorySyncRequiredLintContinuation.describeC(identity, d, definition, core, policy, acknowledge)
        }
      else _describe_v1_c(identity, d, definition, core, policy, acknowledge)
  } yield result

  private def _purpose_test_policy_c(selector: Option[String]): Consequence[Option[String]] = selector match {
    case None => Consequence.success(None)
    case Some(T.legacySelector) => Consequence.success(Some(T.legacyPolicy))
    case Some(_) => N.invalid("Unrecognized purposeTestEvidencePolicy")
  }

  private def _describe_interruption_c(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    acknowledge: String => Consequence[Unit], selectedpolicy: Option[String]): Consequence[V.RepositorySyncValidationContinuationDescriptionResult] = {
    val current = session.started.current
    if (current.currentProgression.contains(ProgressionReference("sync.PurposeChecking")))
      T.describeC(session, d, core, acknowledge, selectedpolicy.getOrElse(T.policy))
    else if (T.descriptionFrontier(current)) for {
      store <- N.bindC(session, d, core, acknowledge)
      stage <- store.currentPurposeC(current)
      source <- stage.filter(_.payload.purposes.exists(_.interruption.nonEmpty)).map(Consequence.success)
        .getOrElse(N.invalid("Purpose Test interruption has no retained adopted direction"))
      result <- T.describeAdoptedC(store, current, source, selectedpolicy)
    } yield result
    else N.invalid("Purpose Test interruption frontier changed; describe the current Session again")
  }
  private def _describe_v1_c(identity: String, d: F.Declaration, definition: DefinitionBinding, core: ActionCall.Core,
    policy: C.Policy, acknowledge: String => Consequence[Unit]): Consequence[V.RepositorySyncValidationContinuationDescriptionResult] =
    sourceC(identity, d, definition, core, policy, acknowledge).map(source =>
      V.RepositorySyncValidationContinuationDescriptionResult(identity, "adoption-required", message,
        core.component.get.core.instanceId.canonicalKey, targetRecord(source.target), choices, adoptionOperation))
  def adoptC(input: V.RepositorySyncValidationContinuationAdoptionInput, d: F.Declaration,
    definition: DefinitionBinding, core: ActionCall.Core, policy: C.Policy, installation: Installation,
    acknowledge: String => Consequence[Unit],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port] = None): Consequence[V.RepositorySyncValidationContinuationAdoptionResult] =
    anyTargetC(input.target).flatMap {
      case OriginalTarget(_) => _adopt_v1_c(input, d, definition, core, policy, installation, acknowledge)
      case RequiredLintTarget(_) => RepositorySyncRequiredLintContinuation.adoptC(input, d, definition, core, policy, installation, acknowledge)
      case ReviewInputsTarget(_) => review.map(port => RepositorySyncReviewInputContinuation.adoptC(input, d, definition,
        core, policy, installation, acknowledge, port)).getOrElse(N.invalid("review-input adoption requires the installed independent review Port"))
      case RefreshReviewDiffTarget(value) => Refresh.adoptC(input, value, d, definition, core, policy, installation, acknowledge)
      case FormalFailureTarget(_) => RepositorySyncFormalFailureContinuation.adoptC(input, d, definition, core,
        policy, installation, acknowledge)
      case PurposeContentTarget(_) => RepositorySyncPurposeContentContinuation.adoptC(input, d, definition, core,
        installation, acknowledge)
      case PurposeMaterializationTarget(_) => RepositorySyncPurposeMaterializationContinuation.adoptC(input, d, definition, core,
        installation, acknowledge)
      case PurposeAdditionalTestOnlyTarget(value) => AdditionalTest.adoptC(input, value, d, definition, core,
        policy, installation, acknowledge)
      case PurposeTestInterruptionTarget(value) => RepositorySyncPurposeTestInterruption.adoptC(input, value, d, definition, core,
        installation, acknowledge)
      case MergeCheckTarget(_) => RepositorySyncMergeCheckContinuation.adoptC(input, d, definition, core,
        policy, installation, acknowledge)
    }
  private def _adopt_v1_c(input: V.RepositorySyncValidationContinuationAdoptionInput, d: F.Declaration,
    definition: DefinitionBinding, core: ActionCall.Core, policy: C.Policy, installation: Installation,
    acknowledge: String => Consequence[Unit]): Consequence[V.RepositorySyncValidationContinuationAdoptionResult] = for {
    supplied <- targetC(input.target)
    source <- sourceC(input.sessionId, d, definition, core, policy, acknowledge)
    _ <- if (supplied == source.target && supplied.sessionId == input.sessionId) Consequence.unit
      else N.invalid("continuation target is stale; describe the current native frontier again")
    _ <- if (input.executionEvidence != null && input.executionEvidence.workerIdentity != null &&
        input.executionEvidence.workerIdentity.contains(source.session.context.participantIdentity))
      Consequence.unit else N.invalid("continuation execution evidence has a foreign or absent worker")
    reference = ContextReference(input.reference.identity, input.reference.revision)
    binding <- bindingC(core.component.get.core.instanceId.canonicalKey, supplied, input.choice, input.rationale,
      source.session.context.participantIdentity, reference, input.priorExecutionEnded, input.acceptOriginalUncertainty)
    _ <- installation.evidence.admitC(core, reference, binding)
    result <- if (input.choice == "Defer") Consequence.success(V.RepositorySyncValidationContinuationAdoptionResult(
      input.sessionId, false, "deferred", "No direction or effect was stored. The original resultless intent remains unchanged."))
      else for {
        // Re-observe after evidence admission, immediately before the managed CAS.
        actual <- sourceC(input.sessionId, d, definition, core, policy, acknowledge)
        _ <- if (actual.target == supplied) Consequence.unit else N.invalid("continuation target drifted before adoption")
        direction = Direction(supplied, input.choice, input.rationale, source.session.context.participantIdentity,
          reference, input.priorExecutionEnded, input.acceptOriginalUncertainty)
        _ <- source.store.scoped("").saveC(adoptionKey(supplied), "native-validation-continuation-admitted",
          source.session.started.current, source.intent.payload.copy(stage = "ValidationContinuationAdmitted", continuation = Some(direction)))
      } yield V.RepositorySyncValidationContinuationAdoptionResult(input.sessionId, true, "adopted",
        "Continuation direction stored; the original UNKNOWN and receipts remain unchanged. Run separate ordinary advanceRepositorySync. " +
          (if (input.choice == "AdoptCurrentFullState") "The changed FULL_STATE candidate invalidates the old check scope; all checks run for its fresh tree." else "The unchanged candidate retains its successful check prefix."))
  } yield result

  def advanceC(base: N.Store, selected: Saved, current: InstanceRecord, policy: C.Policy,
    convergence: Option[RepositorySyncNativeConvergence.AuthorityPort]): Consequence[V.RepositorySyncAdvanceResult] = for {
    _ <- if (current.lifecycle == Lifecycle.Active && current.suspension.isEmpty) Consequence.unit
      else N.invalid("continuation requires an active unsuspended Session; use the existing owner route")
    _ <- if (policy.matchesRetained(selected.direction.target.validationPolicy)) Consequence.unit
      else N.invalid("continuation selected validation policy changed")
    store = base.scoped(selected.namespace, Some(selected.direction))
    integrated <- store.loadC("integrated").flatMap {
      case Some(value) => Consequence.success(value)
      case None if selected.direction.choice == "AuthorizeNewValidation" => for {
        _ <- requireAdoptedScopeC(store, selected.direction.target)
        target = selected.direction.target
        saved <- store.saveC("integrated", "integration-observed", selected.stage.record,
          store.payload("Integrated", target.candidateBefore).copy(after = Some(target.actual),
            method = Some(target.candidateMethod), checkpoint = Option(target.checkpoint).filter(_.nonEmpty),
            indexTree = Some(target.candidateTree)))
      } yield saved
      case None => for {
        retained <- store.loadC("preserved")
        _ <- if (retained.exists(_.record == current) || (retained.isEmpty && current == selected.stage.record))
          Consequence.unit else N.invalid("continuation checkpoint or integration interruption requires the existing owner route; no automatic replay")
        preserved <- RepositorySyncNativePreservation.preserveC(store, selected.stage.record, selected.direction.target.actual)
        integrated <- RepositorySyncNativeIntegration.integrateC(store, preserved)
      } yield integrated
    }
    checked <- RepositorySyncNativeMergeValidation.advanceIntegratedC(store, integrated, policy)
    _ <- if (checked.payload.stage != "IntegrationValidated" || current.revision.value <= checked.record.revision.value)
      Consequence.unit else N.invalid("a later convergence effect has started; bounded validation continuation does not replay commit/push/fetch and requires the existing owner route")
    output <- if (checked.payload.stage == "IntegrationValidated" && convergence.nonEmpty)
      RepositorySyncNativeConvergence.advanceC(store, checked, convergence.get, Some(policy))
      else Consequence.success(NativeWorkflowOperationOutput.repositoryWait(store.identity,
        "Continuation validation is retained. Missing results require fresh public direction and independent terminal evidence; current effect grants remain required.", checked.payload.stage))
  } yield output
  def requireAdoptedScopeC(store: N.Store, target: Target): Consequence[Unit] = for {
    actual <- G.inspectC(store.core)
    _ <- store.scopeC(actual.observed)
    tree <- G.indexTreeC(store.core)
    _ <- if (actual.mergeHead.isEmpty && actual.observed == target.actual && tree == target.indexTree) Consequence.unit
      else N.invalid("adopted FULL_STATE path/status/index/HEAD/tracking scope drifted before its effect")
  } yield ()

  def operations(d: F.Declaration, definition: DefinitionBinding, policy: C.Policy, installation: Installation,
    acknowledge: String => Consequence[Unit],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port] = None): Vector[spec.OperationDefinition] =
    Vector(new Operation(true, d, definition, policy, installation, acknowledge, review),
      new Operation(false, d, definition, policy, installation, acknowledge, review))
  private[admission] def passiveOperation(d: F.Declaration, definition: DefinitionBinding, policy: C.Policy,
    installation: Installation, prepared: Option[V.RepositorySyncValidationContinuationAdoptionInput]): spec.OperationDefinition =
    new Operation(prepared.isEmpty, d, definition, policy, installation, _ => Consequence.unit,
      None, passive = true, prepared = prepared)
  private[admission] def adoptionSourceC(request: Request): Consequence[NativeWorkflowResourceInput.Source[Record]] = for {
    source <- GoalPhasePrerequisitePublicationRecovery.resourceInputC(request)
    _ <- source match {
      case NativeWorkflowResourceInput.Inline(record) => record.toJsonStringC.flatMap { text =>
        // Exact snapshot descriptors require current-context owner resolution.
        // The complete original target decoder runs in readAdoptionInputC.
        if (text.contains("retainedSnapshot")) Consequence.unit else adoptionInputC(record).map(_ => ())
      }
      case _: NativeWorkflowResourceInput.Resource => Consequence.unit
    }
  } yield source
  private[admission] def readAdoptionInputC(source: NativeWorkflowResourceInput.Source[Record],
    read: org.goldenport.cncf.resource.ResourceReference => Consequence[String]): Consequence[V.RepositorySyncValidationContinuationAdoptionInput] =
    NativeWorkflowResourceInput.readC(source, reference => read(reference)
      .flatMap(GoalPhasePrerequisitePublicationRecovery.validateBusinessTextC)).flatMap(adoptionInputC)
  /** Installed composition resolves routing inside the actual executing call,
    * with the same Resource owner and strict decoder as the native Operation. */
  private[admission] def routingInputC(suppliedRequest: Request, call: ActionCall.Core):
      Consequence[V.RepositorySyncValidationContinuationAdoptionInput] =
    adoptionSourceC(suppliedRequest).flatMap(source =>
      readAdoptionInputC(source, reference => WorkflowArtifactBudget.readTextC(call, reference,
        Some(java.nio.charset.StandardCharsets.UTF_8))))
  def sessionC(suppliedRequest: Request, call: ActionCall.Core): Consequence[String] =
    routingInputC(suppliedRequest, call).map(_.sessionId)
  private[admission] def adoptionInputC(record: Record): Consequence[V.RepositorySyncValidationContinuationAdoptionInput] = for {
    _ <- if (record != null && DevelopmentOperationalView.uniqueFields(record)) Consequence.unit
      else N.invalid("continuation input is absent or contains duplicate fields")
    raw <- record.toJsonStringC
    _ <- GoalPhasePrerequisitePublicationRecovery.validateBusinessTextC(raw)
    json <- io.circe.parser.parse(raw).left.map(_.message)
      .flatMap(GoalPhaseNativeMetadata.normalizePublicJson).fold(N.invalid, Consequence.success)
    _ <- if (json.asObject.exists(_.keys.toSet == Set("sessionId", "target", "choice", "rationale", "reference",
        "priorExecutionEnded", "acceptOriginalUncertainty", "executionEvidence"))) Consequence.unit
      else N.invalid("continuation adoption requires the complete exact input fields")
    _ <- if (json.hcursor.downField("reference").focus.flatMap(_.asObject).exists(_.keys.toSet == Set("identity", "revision")))
      Consequence.unit else N.invalid("continuation artifact reference requires exact identity and revision fields")
    targetjson <- json.hcursor.get[Json]("target").fold(e => N.invalid(e.message), Consequence.success)
    target <- decodePublicAnyTarget(targetjson).fold(N.invalid, Consequence.success)
    _ <- decodeAnyAnswer(target, Json.obj(Vector("choice", "rationale", "priorExecutionEnded", "acceptOriginalUncertainty")
      .map(key => key -> json.hcursor.downField(key).focus.getOrElse(Json.Null))*))
      .fold(N.invalid, _ => Consequence.unit)
    value <- NativeWorkflowOperationInput.decodeValueC[V.RepositorySyncValidationContinuationAdoptionInput](record, "input")
    _ <- if (value != null && _exact(value.sessionId) && value.reference != null && value.executionEvidence != null)
      Consequence.unit else N.invalid("continuation requires its complete typed answer, existing reference and execution evidence")
    restored <- value.toRecord().toJsonStringC.flatMap(text => io.circe.parser.parse(text).left.map(_.message)
      .flatMap(GoalPhaseNativeMetadata.normalizePublicJson).fold(N.invalid, Consequence.success))
    _ <- if (restored == json) Consequence.unit
      else N.invalid("continuation adoption requires the complete canonical DTO without discarded or coerced fields")
    _ <- anyTargetC(value.target)
  } yield value
  private final class Operation(describe: Boolean, d: F.Declaration, definition: DefinitionBinding,
    policy: C.Policy, installation: Installation, acknowledge: String => Consequence[Unit],
    review: Option[RepositorySyncNativeMergeReviewContinuation.Port], passive: Boolean = false,
    prepared: Option[V.RepositorySyncValidationContinuationAdoptionInput] = None) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (describe)
      SmWorkflowComponent.RepositorySyncServiceService.DescribeRepositorySyncValidationContinuationOperation
      else SmWorkflowComponent.RepositorySyncServiceService.AdoptRepositorySyncValidationContinuationOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains("RepositorySyncService") ||
          request.operation != (if (describe) describeOperation else adoptionOperation)) N.invalid("continuation Operation identity differs")
      else if (describe) for {
        id <- NativeWorkflowOperationInput.textC(request, "sessionId")
        selector <- NativeWorkflowOperationInput.optionalTextC(request, "purposeTestEvidencePolicy")
      } yield Action(request, Some(id), None, selector)
      else adoptionSourceC(request).map(source => Action(request, None, Some(source), None))
    private final case class Action(request: Request, identity: Option[String],
      input: Option[NativeWorkflowResourceInput.Source[Record]], selector: Option[String]) extends CommandAction {
      override def commandExecutionMode = CommandExecutionMode.Sync
      def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
        val core = c
        def execute(): Consequence[OperationResponse] = for {
          value <- input match {
            case None => Consequence.success(Option.empty[V.RepositorySyncValidationContinuationAdoptionInput])
            case Some(source) => prepared.fold(readAdoptionInputC(source, reference => WorkflowArtifactBudget.readTextC(core,
              reference, Some(java.nio.charset.StandardCharsets.UTF_8))).map(Some(_)))(value => Consequence.success(Some(value)))
          }
          session = value.map(_.sessionId).orElse(identity).get
          context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(session))
          selected = core.copy(executionContext = context)
          result <- value match {
            case None if passive => for {
              selectedpolicy <- _purpose_test_policy_c(selector)
              saved <- F.sessionC(session, d, definition, selected)
              described <- _describe_interruption_c(saved, d, selected, acknowledge, selectedpolicy)
            } yield NativeWorkflowOperationOutput.response(described)
            case Some(input) if passive => anyTargetC(input.target).flatMap {
              case PurposeTestInterruptionTarget(target) =>
                RepositorySyncPurposeTestInterruption.adoptC(input, target, d, definition, selected, installation, acknowledge)
              case _ => N.invalid("Purpose Test interruption adoption routing target differs")
            }.map(NativeWorkflowOperationOutput.response(_))
            case None => describeC(session, d, definition, selected, policy, acknowledge, review, selector)
              .map(NativeWorkflowOperationOutput.response(_))
            case Some(value) => adoptC(value, d, definition, selected, policy, installation, acknowledge, review).map(NativeWorkflowOperationOutput.response(_))
          }
        } yield result
      }
    }
  }
}
