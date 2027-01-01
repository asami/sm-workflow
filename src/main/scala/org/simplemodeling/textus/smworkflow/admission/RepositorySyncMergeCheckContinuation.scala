package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, ProcedureActionCall}
import org.goldenport.cncf.config.{ComponentConfigurationDecoder, ComponentConfigurationKey}
import org.goldenport.cncf.processexecution.{SbtExecutionAttempt, SbtOperation, SbtTarget}
import org.goldenport.cncf.processexecution.ProcessExecutionTermination
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.configuration.ConfigurationValue
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncManagedFetch as F
import RepositorySyncManagedGitObservation as G
import RepositorySyncNativeMergeValidation as C
import RepositorySyncNativeProgressStore as N
import RepositorySyncPushContinuation as P
import RepositorySyncPurposeContentContinuation.{canonical, exact, ordinary, revision, prefixC}

/** Explicit direction for one ended pending-merge check invocation. Historical
  * missing results remain UNKNOWN; typed preparation refusals remain refusals.
  * No adoption or source preparation performs a Git mutation or executes SBT.
  * @since   Nov.  4, 2026
  *  version Nov. 21, 2026
  *  version Dec.  4, 2026
  * @version Dec. 16, 2026
  */
private[smworkflow] object RepositorySyncMergeCheckContinuation {
  val policy = "sm-workflow.repository-sync-merge-check-continuation.v1"
  val choices = Vector("AuthorizeNewMergeValidation", "Defer")
  val deferFailedFixCheck = "DeferFailedFixCheck"
  def preparationMessage(refusal: Option[PreparationRefusal]): String = {
    val reason = refusal.fold("")(value => " Cause: " + value.diagnostic)
    "The selected check did not launch. Its preparation refusal remains in history." + reason +
      " Correct the reported preparation problem, then use describeRepositorySyncValidationContinuation and genuine Human direction for a new attempt."
  }
  val message = "The selected pending-merge check has no process result. Historical resultless effects remain UNKNOWN; " +
    "an actual typed preparation refusal proves only its recorded admission rejection. An independent Human must " +
    "attest priorExecutionEnded=true and acceptOriginalUncertainty=true for this exact target. Adoption records " +
    "direction only. Separate ordinary Advance prepares the same candidate and executes unfinished checks, then " +
    "normal independent review and convergence under the original push allowance. Defer writes nothing."
  private val _timeout_message = "The selected check ended at its execution deadline. The original timeout and successful prefix remain in history. " +
    "Authorize one new attempt of the timed-out check through ordinary Advance. Defer writes nothing."

  final case class PreparationRefusal(workspaceId: String, kind: WorkflowSbtValidation.Kind, diagnostic: String)
  object PreparationRefusal {
    given Encoder[PreparationRefusal] = deriveEncoder
    private val _raw: Decoder[PreparationRefusal] = deriveDecoder
    given Decoder[PreparationRefusal] = Decoder.instance(c => _raw(c).flatMap(value =>
      if (validPreparation(value) && value.asJson.equals(c.value)) Right(value)
      else Left(DecodingFailure("Merge check preparation refusal requires its exact typed facts", c.history))))
  }
  def validPreparation(value: PreparationRefusal): Boolean = Option(value).exists { refusal =>
    Option(refusal.workspaceId).exists(org.goldenport.cncf.workspace.WorkspaceId.parseC(_).isSuccess) &&
      Option(refusal.kind).nonEmpty && ordinary(refusal.diagnostic)
  }
  /** Historical unscoped callers and the native loop use the same exact typed
    * target gate; the loop supplies its already admitted consumed-input target.
    */
  private[admission] def preparationRefusalC(check: C.Check, attempt: SbtExecutionAttempt): Consequence[PreparationRefusal] =
    C.productTargetC(check).flatMap(preparationRefusalC(check, attempt, _))

  private[admission] def preparationRefusalC(check: C.Check, attempt: SbtExecutionAttempt,
    target: SbtTarget): Consequence[PreparationRefusal] = for {
    _ <- WorkflowManagedProcessExecution.attemptTargetC(attempt, target, WorkflowManagedProcessExecution.validationOperation(check.kind))
    value <- attempt match {
      case SbtExecutionAttempt.AdmissionRejected(_, _, conclusion) =>
        val value = PreparationRefusal(target.workspaceId.value, check.kind, conclusion.show)
        if (validPreparation(value)) Consequence.success(value) else N.invalid("typed preparation refusal diagnostic is incomplete")
      case _ => N.invalid("preparation refusal requires the exact actual AdmissionRejected target and operation")
    }
  } yield value

  final case class Target(componentInstance: String, sessionId: String, context: F.StartContext,
    root: String, endpoint: String, frontierRevision: String, frontierCause: String,
    sourceNamespace: String, candidateKey: String, candidateRevision: String, candidateReference: ContextReference,
    candidatePayload: Json, intentKey: String, intentRevision: String, intentReference: ContextReference,
    intentPayload: Json, checkIndex: Int, check: C.Check, selectedChecks: Vector[C.Check],
    successfulPrefix: Vector[C.Receipt], validationPolicy: C.Policy, actual: G.Native, indexTree: String,
    processPlan: Json, pushDirection: Option[P.Direction], preparationRefusal: Option[PreparationRefusal], continuationPolicy: String,
    timedOut: Boolean = false, phase: Option[String] = None, revised: Option[RepositorySyncRevisedMergeCandidate.RevisedCandidate] = None,
    repairStopped: Boolean = false, failureFrontier: Option[String] = None) {
    def canDeferFixCheck: Boolean = revised.isEmpty && (repairStopped || failureFrontier.nonEmpty)
  }
  object Target {
    given Encoder[Target] = Encoder.instance(value => canonical(Json.obj(
      "componentInstance" -> value.componentInstance.asJson, "sessionId" -> value.sessionId.asJson,
      "context" -> value.context.asJson, "root" -> value.root.asJson, "endpoint" -> value.endpoint.asJson,
      "frontierRevision" -> value.frontierRevision.asJson, "frontierCause" -> value.frontierCause.asJson,
      "sourceNamespace" -> value.sourceNamespace.asJson, "candidateKey" -> value.candidateKey.asJson,
      "candidateRevision" -> value.candidateRevision.asJson, "candidateReference" -> value.candidateReference.asJson,
      "candidatePayload" -> value.candidatePayload, "intentKey" -> value.intentKey.asJson,
      "intentRevision" -> value.intentRevision.asJson, "intentReference" -> value.intentReference.asJson,
      "intentPayload" -> value.intentPayload, "checkIndex" -> value.checkIndex.asJson, "check" -> value.check.asJson,
      "selectedChecks" -> value.selectedChecks.asJson, "successfulPrefix" -> value.successfulPrefix.asJson,
      "validationPolicy" -> value.validationPolicy.asJson, "actual" -> value.actual.asJson,
      "indexTree" -> value.indexTree.asJson, "processPlan" -> value.processPlan,
      "pushDirection" -> value.pushDirection.asJson, "preparationRefusal" -> value.preparationRefusal.asJson,
      "continuationPolicy" -> value.continuationPolicy.asJson,
      "timedOut" -> Option.when(value.timedOut)(true).asJson, "phase" -> value.phase.asJson,
      "revised" -> value.revised.asJson, "repairStopped" -> Option.when(value.repairStopped)(true).asJson,
      "failureFrontier" -> value.failureFrontier.asJson)).mapObject(_.add("candidatePayload", value.candidatePayload)
        .add("intentPayload", value.intentPayload).add("processPlan", value.processPlan)))
    private val _raw: Decoder[Target] = Decoder.instance(c => for {
      componentinstance <- c.get[String]("componentInstance")
      sessionid <- c.get[String]("sessionId")
      context <- c.get[F.StartContext]("context")
      root <- c.get[String]("root")
      endpoint <- c.get[String]("endpoint")
      frontierrevision <- c.get[String]("frontierRevision")
      frontiercause <- c.get[String]("frontierCause")
      sourcenamespace <- c.get[String]("sourceNamespace")
      candidatekey <- c.get[String]("candidateKey")
      candidaterevision <- c.get[String]("candidateRevision")
      candidatereference <- c.get[ContextReference]("candidateReference")
      candidatepayload <- c.get[Json]("candidatePayload")
      intentkey <- c.get[String]("intentKey")
      intentrevision <- c.get[String]("intentRevision")
      intentreference <- c.get[ContextReference]("intentReference")
      intentpayload <- c.get[Json]("intentPayload")
      checkindex <- c.get[Int]("checkIndex")
      check <- c.get[C.Check]("check")
      selectedchecks <- c.get[Vector[C.Check]]("selectedChecks")
      successfulprefix <- c.get[Vector[C.Receipt]]("successfulPrefix")
      validationpolicy <- c.get[C.Policy]("validationPolicy")
      actual <- c.get[G.Native]("actual")
      indextree <- c.get[String]("indexTree")
      processplan <- c.get[Json]("processPlan")
      pushdirection <- c.get[Option[P.Direction]]("pushDirection")
      preparationrefusal <- c.get[Option[PreparationRefusal]]("preparationRefusal")
      continuationpolicy <- c.get[String]("continuationPolicy")
      timedout <- c.getOrElse[Boolean]("timedOut")(false)
      phase <- c.get[Option[String]]("phase")
      revised <- c.get[Option[RepositorySyncRevisedMergeCandidate.RevisedCandidate]]("revised")
      repairstopped <- c.getOrElse[Boolean]("repairStopped")(false)
      failurefrontier <- c.get[Option[String]]("failureFrontier")
    } yield Target(componentinstance, sessionid, context, root, endpoint, frontierrevision, frontiercause,
      sourcenamespace, candidatekey, candidaterevision, candidatereference, candidatepayload,
      intentkey, intentrevision, intentreference, intentpayload, checkindex, check, selectedchecks,
      successfulprefix, validationpolicy, actual, indextree, processplan, pushdirection, preparationrefusal, continuationpolicy,
      timedout, phase, revised, repairstopped, failurefrontier))
    given Decoder[Target] = Decoder.instance(c => for {
      restored <- _restore(c.value).left.map(DecodingFailure(_, c.history))
      value <- _raw.decodeJson(restored)
      result <- if (validTarget(value) && value.asJson.equals(restored)) Right(value)
        else Left(DecodingFailure("Merge check target requires the exact complete canonical contract", c.history))
    } yield result)
  }
  // These complete host/native objects have opaque keys and historical nulls.
  // Preserve their bytes as JSON values through the public Record projection.
  private val _opaque_fields = Set("processPlan", "candidatePayload", "intentPayload")
  private def _public(value: Json): Json = value.arrayOrObject(value,
    values => Json.fromValues(values.map(_public)), fields => Json.fromFields(fields.toVector.map { (key, nested) =>
      key -> (if (_opaque_fields(key) && nested.isObject) Json.fromString(nested.noSpaces) else _public(nested))
    }))
  private def _restore(value: Json): Either[String, Json] = value.arrayOrObject[Either[String, Json]](Right(value),
    values => values.foldLeft[Either[String, Vector[Json]]](Right(Vector.empty)) { (prior, nested) => for {
      all <- prior; restored <- _restore(nested)
    } yield all :+ restored }.map(Json.fromValues),
    fields => fields.toVector.foldLeft[Either[String, Vector[(String, Json)]]](Right(Vector.empty)) {
      case (prior, (key, nested)) => for {
        all <- prior
        restored <- if (_opaque_fields(key)) {
          if (nested.isObject) Right(nested) else nested.asString.toRight("Opaque merge target fact is missing")
            .flatMap(text => io.circe.parser.parse(text).left.map(_.message))
            .flatMap(json => Either.cond(json.isObject, json, "Opaque merge target fact must be a complete JSON object"))
        } else _restore(nested)
      } yield all :+ (key -> restored)
    }.map(Json.fromFields))
  def targetRecord(value: Target): Record = GoalPhaseNativeMetadata.record(_public(value.asJson))
  def decodeTarget(value: Json): Either[String, Target] = Option(value).toRight("Merge check target is absent")
    .flatMap(_.as[Target].left.map(_.message))
  def targetC(value: Record): Consequence[Target] = Option(value).map(_.toJsonStringC.flatMap(raw =>
    io.circe.parser.parse(raw).left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson)
      .flatMap(decodeTarget).fold(N.invalid, Consequence.success)))
    .getOrElse(N.invalid("merge check target is absent"))
  private def _reference(identity: String, key: String): ContextReference = ContextReference(identity + ":native-" + key, "1")
  private def _namespace(value: String): Boolean = Option(value).exists(text => text.isEmpty ||
    text.matches("(?:repair-|required-lint-|formal-failure-|push-continuation-|merge-check-continuation-)[1-9][0-9]*"))
  private def _oid(value: String): Boolean = Option(value).exists(_.matches("[0-9a-f]{40}|[0-9a-f]{64}"))
  private def _observed(value: G.Observed, resolved: Boolean): Boolean = Option(value).exists { observed =>
    exact(observed.branch) && org.goldenport.cncf.processexecution.GitBranchName.parseC(observed.branch).isSuccess &&
      _oid(observed.head) && _oid(observed.tree) && Option(observed.trackingTip).exists(_.exists(_oid)) &&
      Option(observed.counts).exists(_.exists(counts => Option(counts).exists(c => c.localAhead >= 0 && c.remoteAhead >= 0))) &&
      Option(observed.mergeBase).exists(_.exists(_oid)) &&
      Option(observed.dirty).exists(_.forall(row => Option(row).exists { path =>
        exact(path.path) && org.goldenport.cncf.processexecution.GitPath.parseC(path.path).isSuccess &&
          Option(path.renamedFrom).exists(_.forall(name => exact(name) &&
            org.goldenport.cncf.processexecution.GitPath.parseC(name).isSuccess)) &&
          " MADRCU?!T".contains(path.index) && " MADRCU?!T".contains(path.worktree) &&
          (!resolved || (!path.unmerged && path.worktree == ' ' && path.index != '?' && path.index != '!'))
      }))
  }
  def namespace(target: Target): String = "merge-check-continuation-" + target.frontierRevision
  def adoptionKey(target: Target): String = namespace(target) + "-adopted"
  private def _retry_suffix(target: Target): String = target.intentKey.stripPrefix(
    N.candidateKey(target.sourceNamespace, "validation-intent-" + target.checkIndex))
  private def _frontier_key(target: Target): String = if (target.repairStopped)
    "repair-" + (target.frontierRevision.toLong - 1L) + "-deterministic-lint-blocked"
  else N.candidateKey(target.sourceNamespace,
    if (target.preparationRefusal.nonEmpty) "validation-preparation-rejected-" + target.checkIndex
    else if (target.failureFrontier.contains("ValidationRepairRequired")) "validation-repair-required"
    else if (target.timedOut || target.failureFrontier.nonEmpty) "validation-result-" + target.checkIndex
    else "validation-intent-" + target.checkIndex + _retry_suffix(target))
  private def _phase_key(phase: Option[String], key: String): String = phase.fold(key)(_ + "-" + key)
  private[admission] def recordedTimeout(check: C.Check, receipt: C.Receipt): Boolean =
    receipt.identity == check.identity && receipt.termination == "timed-out" && receipt.exitCode.isEmpty &&
      receipt.sbt.exists(facts => facts.kind == check.kind && facts.outcome == WorkflowSbtValidation.Outcome.Incomplete &&
        receipt.processObservation.exists { process =>
          process.termination match {
            case ProcessExecutionTermination.TimedOut => WorkflowSbtCapture.valid(process, facts)
            case _ => false
          }
        })
  private[admission] def recordedRepairFailure(check: C.Check, receipt: C.Receipt): Boolean =
    check.lintPaths.exists(_.nonEmpty) && recordedFixCheckFailure(check, receipt)

  private[admission] def recordedFixCheckFailure(check: C.Check, receipt: C.Receipt): Boolean =
    check.kind == WorkflowSbtValidation.Kind.FixCheck && receipt.processObservation.nonEmpty &&
      receipt.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.Failed) &&
      RepositorySyncFormalFailureContinuation.completeFailure(receipt, check)

  private[admission] def failedFixCheck(stage: N.Stage): Boolean =
    stage.payload.validation.exists(state => state.receipts.lastOption.exists(receipt =>
      state.selected.lift(state.receipts.size - 3).exists(recordedFixCheckFailure(_, receipt))))
  def validPrefix(receipts: Vector[C.Receipt], checks: Vector[C.Check]): Boolean = Option(receipts).exists { saved =>
    Option(checks).exists { selected =>
      val vectorspresent = saved.forall(Option(_).nonEmpty) && selected.forall(Option(_).nonEmpty)
      vectorspresent && saved.size <= selected.size + 2 &&
        saved.map(_.identity).equals((Vector("index-local", "index-remote") ++ selected.map(_.identity)).take(saved.size)) &&
        C.successful(saved, merge = true, selected = selected)
    }
  }
  private def _candidate_checkout(captured: G.Observed, current: G.Observed): Boolean =
    captured.head == current.head && captured.tree == current.tree &&
      captured.branch == current.branch && captured.trackingTip == current.trackingTip

  def validTarget(value: Target): Boolean = Option(value).exists { t =>
    exact(t.componentInstance) && exact(t.sessionId) && Option(t.context).nonEmpty &&
    t.context.productIterator.forall(v => v.isInstanceOf[String] && exact(v.asInstanceOf[String])) &&
    exact(t.root) && scala.util.Try(java.nio.file.Path.of(t.root).isAbsolute).getOrElse(false) && exact(t.endpoint) &&
    Vector(t.frontierRevision, t.candidateRevision, t.intentRevision).forall(revision) && _namespace(t.sourceNamespace) &&
    t.candidateRevision.toLong < t.intentRevision.toLong && t.intentRevision.toLong <= t.frontierRevision.toLong &&
    N.pendingKeys(t.sourceNamespace).contains(t.candidateKey) &&
    Option(t.intentKey).exists(_.startsWith(N.candidateKey(t.sourceNamespace, "validation-intent-" + t.checkIndex))) &&
    (_retry_suffix(t).isEmpty || (_retry_suffix(t).matches("-retry-[1-9][0-9]*") &&
      Option(t.check).exists(check => Option(check.native).exists(_.nonEmpty)) && !t.timedOut && !t.repairStopped &&
      Option(t.failureFrontier).exists(_.isEmpty) &&
      Option(t.preparationRefusal).exists(_.isEmpty))) &&
    Option(t.phase).exists(_.forall(Set("local-main-local", "local-main-remote"))) &&
    t.candidateReference == _reference(t.sessionId, _phase_key(t.phase, t.candidateKey)) &&
    t.intentReference == _reference(t.sessionId, _phase_key(t.phase, t.intentKey)) &&
    ("native-repository:" + t.sessionId + ":" + _phase_key(t.phase, _frontier_key(t))).equals(t.frontierCause) &&
    Option(t.selectedChecks).nonEmpty && t.checkIndex >= 0 &&
    (Vector(C.Check("index-local", 0), C.Check("index-remote", 0)) ++ t.selectedChecks).lift(t.checkIndex).contains(t.check) &&
    Option(t.successfulPrefix).exists(_.size == t.checkIndex) && validPrefix(t.successfulPrefix, t.selectedChecks) &&
    Option(t.validationPolicy).exists(_.validateC.isSuccess) &&
    Option(t.actual).exists(actual => _observed(actual.observed, !Option(t.revised).exists(_.nonEmpty))) &&
    t.actual.observed.branch.equals(t.context.localBranch) && Option(t.actual.mergeHead).exists(_.exists(_oid)) &&
    t.actual.mergeHead == t.actual.observed.trackingTip &&
    _oid(t.indexTree) &&
    Option(t.processPlan).exists(_.asObject.exists(_.nonEmpty)) && Option(t.pushDirection).nonEmpty &&
    t.pushDirection.forall(d => Option(d).nonEmpty && d.target.sessionId == t.sessionId && d.target.context == t.context &&
      d.target.root == t.root && d.target.endpoint == t.endpoint && d.target.validationPolicy == t.validationPolicy &&
      d.asJson.as[P.Direction].isRight) && Option(t.preparationRefusal).nonEmpty &&
    t.preparationRefusal.forall(p => validPreparation(p) && t.checkIndex >= 2 && p.kind == t.check.kind &&
      p.workspaceId == t.check.workspaceIdentity) &&
    (!t.timedOut || (t.preparationRefusal.isEmpty && t.checkIndex >= 2)) &&
    (!t.repairStopped || (!t.timedOut && t.preparationRefusal.isEmpty && t.checkIndex >= 2 &&
      t.check.kind == WorkflowSbtValidation.Kind.FixCheck && t.check.lintPaths.exists(_.nonEmpty))) &&
    Option(t.failureFrontier).exists(_.forall(stage => Set("ValidationChecking", "ValidationRepairRequired")(stage) &&
      !t.repairStopped && !t.timedOut && t.preparationRefusal.isEmpty && t.revised.isEmpty &&
      t.checkIndex >= 2 && t.check.kind == WorkflowSbtValidation.Kind.FixCheck)) &&
    RepositorySyncRevisedMergeCandidate.valid(t, _observed(_, true)) &&
    t.frontierRevision.toLong == t.intentRevision.toLong +
      (if (t.repairStopped) 3 else if (t.failureFrontier.contains("ValidationRepairRequired")) 2
       else if (t.preparationRefusal.nonEmpty || t.timedOut || t.failureFrontier.nonEmpty) 1 else 0) &&
    t.continuationPolicy == policy && (for {
      candidate <- N.codec.decode(t.candidatePayload)
      intent <- N.codec.decode(t.intentPayload)
      state <- intent.validation.toRight("Missing exact intent state")
    } yield N.codec.encode(candidate).equals(t.candidatePayload) && N.codec.encode(intent).equals(t.intentPayload) &&
      candidate.stage == "PendingMergePrepared" && candidate.validation.isEmpty && candidate.root == t.root &&
      _observed(candidate.before, false) && candidate.before.head == t.actual.observed.head &&
      candidate.mergeHead == t.actual.mergeHead &&
      candidate.after.exists(_candidate_checkout(_, t.actual.observed)) && candidate.indexTree.contains(t.indexTree) &&
      candidate.pushContinuation == t.pushDirection && candidate.validationPreparation.isEmpty &&
      intent.equals(candidate.copy(stage = "ValidationChecking", validation = Some(state))) &&
      state.sourceRevision == t.candidateRevision && state.selected == t.selectedChecks && state.receipts == t.successfulPrefix &&
      C.applies(state, t.validationPolicy)).getOrElse(false)
  }

  final case class Direction(target: Target, choice: String, rationale: String, participant: String,
    reference: ContextReference, priorExecutionEnded: Boolean, acceptOriginalUncertainty: Boolean)
  object Direction {
    given Encoder[Direction] = deriveEncoder
    private val _raw: Decoder[Direction] = deriveDecoder
    given Decoder[Direction] = Decoder.instance(c => _raw(c).flatMap { value =>
      val encoded: Json = value.asJson
      val supplied: Json = c.value
      if (encoded == supplied && RepositorySyncRevisedMergeCandidate.availableChoices(value.target).headOption.contains(value.choice) && bindingC(value.target.componentInstance,
          value.target, value.choice, value.rationale, value.participant, value.reference,
          value.priorExecutionEnded, value.acceptOriginalUncertainty).isSuccess) Right(value)
      else Left(DecodingFailure("Merge check direction requires exact Human assertions and scope", c.history))
    })
  }
  def decodeAnswer(value: Json): Either[String, RepositorySyncValidationContinuation.Answer] = for {
    wire <- Option(value).toRight("Merge check answer is absent")
    answer <- wire.as[RepositorySyncValidationContinuation.Answer].left.map(_.message)
    encoded: Json = answer.asJson
    _ <- Either.cond(encoded == wire && RepositorySyncRevisedMergeCandidate.knownChoice(answer.choice) && ordinary(answer.rationale), (),
      "Merge check answer requires exact fields")
  } yield answer
  private[admission] def admitsAnswer(target: Target, choice: String, ended: Boolean, accepted: Boolean): Boolean = {
    val choices: Vector[String] = RepositorySyncRevisedMergeCandidate.availableChoices(target)
    choices.exists(_.equals(choice)) &&
      (choice == "Defer" || (ended && accepted != (target.repairStopped || target.failureFrontier.nonEmpty ||
        (target.revised.nonEmpty && target.preparationRefusal.nonEmpty))))
  }

  def bindingC(component: String, target: Target, choice: String, rationale: String, participant: String,
    reference: ContextReference, ended: Boolean, accepted: Boolean): Consequence[Json] =
    if (!validTarget(target) || component != target.componentInstance || participant != target.context.participantIdentity ||
        !admitsAnswer(target, choice, ended, accepted) || !ordinary(rationale) ||
        !Option(reference).exists(value => exact(value.identity) && exact(value.revision)))
      N.invalid("merge check direction requires exact original authority and explicit Human assertions")
    else Consequence.success(Json.obj("componentInstance" -> component.asJson,
      "repositoryValidationContinuation" -> Json.obj("target" -> target.asJson,
        "answer" -> Json.obj("choice" -> choice.asJson, "rationale" -> rationale.asJson,
          "participant" -> participant.asJson, "reference" -> reference.asJson,
          "priorExecutionEnded" -> ended.asJson, "acceptOriginalUncertainty" -> accepted.asJson))))
  private[admission] def executionEvidenceValid(input: V.RepositorySyncValidationContinuationAdoptionInput, target: Target): Boolean =
    Option(input).exists { command => Option(target).exists { selected =>
      selected.sessionId.equals(command.sessionId) && Option(command.reference).exists { reference =>
        exact(reference.identity) && exact(reference.revision) && Option(command.executionEvidence).exists { evidence =>
          Option(evidence.workerIdentity).exists(_.exists(selected.context.participantIdentity.equals)) &&
            Option(evidence.references).exists { references =>
              references.forall(item => Option(item).exists(r => exact(r.identity) && exact(r.revision))) &&
                references.exists(r => reference.identity.equals(r.identity) && reference.revision.equals(r.revision))
            }
        }
      }
    }}

  final case class Saved(stage: N.Stage, direction: Direction)
  final case class Source(session: F.Session, store: N.Store, candidate: N.Stage, intent: N.Stage, frontier: N.Stage, target: Target)
  private def _load_c(store: N.Store, key: String): Consequence[N.Stage] = store.scoped("").loadC(key)
    .flatMap(_.map(Consequence.success).getOrElse(N.invalid("merge check source is absent: " + key)))
  private[admission] object HostPlanDecoder extends ComponentConfigurationDecoder[Json] {
    def decode(value: ConfigurationValue): Consequence[Json] = for {
      plan <- (value match {
        case ConfigurationValue.StringValue(text) if Option(text).nonEmpty => io.circe.parser.parse(text).left.map(_.message)
        case other => GoalPhaseWholePhaseCandidateRecovery.configurationJson(other)
      }).fold(N.invalid, Consequence.success)
      _ <- if (plan.asObject.exists(_.nonEmpty)) Consequence.unit else N.invalid("ordinary resolved process plan is malformed")
    } yield plan
  }
  private val _host_plan_key: ComponentConfigurationKey[Json] = ComponentConfigurationKey.required(
    GoalPhaseWholePhaseCandidateRecovery.processPlanKey, HostPlanDecoder)
  private final class HostPlanRead(call: ActionCall.Core) extends ProcedureActionCall {
    val core = call
    def readC: Consequence[Json] = component_configuration(_host_plan_key).flatMap(_.value
      .map(Consequence.success).getOrElse(N.invalid("ordinary resolved process plan is absent")))
    def execute(): Consequence[OperationResponse] = N.invalid("merge check host configuration reader is not an Operation")
  }
  private[admission] def hostPlanC(core: ActionCall.Core): Consequence[Json] = new HostPlanRead(core).readC
  private def _history_c(current: InstanceRecord, stage: N.Stage): Consequence[Unit] =
    prefixC(current, stage.record.revision.value.toString).flatMap(actual =>
      if (actual == stage.record) Consequence.unit else N.invalid("merge check source crosses native history"))

  private def _adjacent(prior: N.Stage, next: N.Stage): Boolean = {
    val priorrevision: InstanceRevision = prior.record.revision.next
    val nextrevision: InstanceRevision = next.record.revision
    val priorhistory: Vector[HistoryEntry] = prior.record.history
    val nexthistory: Vector[HistoryEntry] = next.record.history.dropRight(1)
    nextrevision.equals(priorrevision) && nexthistory.equals(priorhistory)
  }

  private def _active(record: InstanceRecord): Boolean = record.lifecycle match {
    case Lifecycle.Active => true
    case _ => false
  }

  private def _failed_fix_check_c(store: N.Store, target: Target, intent: N.Stage, result: N.Stage,
    frontier: N.Stage): Consequence[Unit] = for {
    state <- result.payload.validation.map(Consequence.success).getOrElse(N.invalid("FixCheck has no retained failure"))
    failure <- state.receipts.lastOption.filter(recordedFixCheckFailure(target.check, _)).map(Consequence.success)
      .getOrElse(N.invalid("FixCheck deferral requires a complete typed failure"))
    expected = intent.payload.copy(validation = intent.payload.validation.map(_.copy(receipts = target.successfulPrefix :+ failure)))
    _ <- if (_adjacent(intent, result) && result.payload == expected) Consequence.unit
      else N.invalid("FixCheck failure crosses its exact intent or successful prefix")
    _ <- if (target.failureFrontier.contains("ValidationChecking") && result == frontier) Consequence.unit
      else for {
        required <- _load_c(store, N.candidateKey(target.sourceNamespace, "validation-repair-required"))
        _ <- if (_adjacent(result, required) && required.payload == result.payload.copy(stage = "ValidationRepairRequired") &&
            (if (target.repairStopped)
              _adjacent(required, frontier) && frontier.payload == result.payload.copy(stage = "RepairDecisionRequired")
             else required == frontier)) Consequence.unit
          else N.invalid("FixCheck failure crosses its native repair history")
      } yield ()
  } yield ()
  private def _inherited_c(store: N.Store, candidate: N.Stage, namespace: String, validation: C.Policy,
    checks: Vector[C.Check]): Consequence[Vector[C.Receipt]] =
    if (candidate.payload.mergeCheckContinuation.exists(direction => namespace == RepositorySyncMergeCheckContinuation.namespace(direction.target)))
      retainedSeedC(store, candidate, namespace, validation, checks)
    else if (candidate.payload.formalFailure.nonEmpty)
      RepositorySyncFormalFailureContinuation.retainedSeedC(store, candidate, namespace, validation, checks)
    else RepositorySyncRequiredLintContinuation.seedC(store, candidate, namespace, validation, checks)
  private def _authenticate_c(store: N.Store, current: InstanceRecord, target: Target): Consequence[(N.Stage, N.Stage, N.Stage)] = for {
    _ <- if (validTarget(target) && store.core.component.exists(component => target.componentInstance.equals(component.core.instanceId.canonicalKey)) &&
        target.sessionId == store.identity && target.context == store.context && target.root == store.original.repositoryRoot &&
        target.phase == store.phase &&
        target.endpoint == store.declaration.target.endpoint && store.declaration.input.repositoryIdentity == store.context.repositoryIdentity &&
        store.declaration.input.localBranch == store.context.localBranch && store.declaration.input.trackingRemote == store.context.trackingRemote &&
        store.declaration.input.trackingBranch == store.context.trackingBranch && store.declaration.input.remoteEndpointIdentity == store.context.remoteEndpointIdentity &&
        store.declaration.input.syncMode == store.context.syncMode && store.declaration.target.root.toString == target.root &&
        store.declaration.target.localBranch == store.context.localBranch && store.declaration.target.remote == store.context.trackingRemote &&
        store.declaration.target.remoteBranch == store.context.trackingBranch) Consequence.unit
      else N.invalid("merge check direction crosses its original Component, principal or Start scope")
    before <- prefixC(current, target.frontierRevision)
    candidate <- _load_c(store, target.candidateKey)
    intent <- _load_c(store, target.intentKey)
    frontier <- _load_c(store, _frontier_key(target))
    result <- store.scoped("").loadC(N.candidateKey(target.sourceNamespace, "validation-result-" + target.checkIndex + _retry_suffix(target)))
    _ <- _history_c(before, candidate)
    _ <- _history_c(before, intent)
    _ <- if (frontier.record.equals(before) && _active(before) && before.suspension.isEmpty &&
        target.frontierCause.equals(before.causation.value) && target.candidateRevision.equals(candidate.record.revision.value.toString) &&
        target.intentRevision.equals(intent.record.revision.value.toString) && N.codec.encode(candidate.payload).equals(target.candidatePayload) &&
        N.codec.encode(intent.payload).equals(target.intentPayload) &&
        (if (target.repairStopped || target.failureFrontier.nonEmpty) result.nonEmpty
        else if (target.timedOut) result.contains(frontier) && _adjacent(intent, frontier) && frontier.payload.validation.exists { state =>
            state.receipts.lastOption.exists(receipt => recordedTimeout(target.check, receipt)) &&
              frontier.payload.equals(intent.payload.copy(validation = intent.payload.validation.map(_.copy(
                receipts = target.successfulPrefix ++ state.receipts.lastOption.toVector))))
          }
        else result.isEmpty && (target.preparationRefusal match {
          case None => frontier == intent
          case Some(refusal) =>
            val expected: N.Payload = intent.payload.copy(stage = "ValidationPreparationRejected", validationPreparation = Some(refusal))
            _adjacent(intent, frontier) && frontier.payload.equals(expected)
        }))) Consequence.unit else N.invalid("merge check source, original result or typed refusal is crossed")
    _ <- if (target.repairStopped || target.failureFrontier.nonEmpty)
      result.map(_failed_fix_check_c(store, target, intent, _, frontier))
        .getOrElse(N.invalid("FixCheck repair stop has no actual result"))
    else Consequence.unit
    selected <- store.scoped("").currentMergeCandidateC(before)
    _ <- if (selected.pending == candidate && selected.namespace == target.sourceNamespace) Consequence.unit
      else N.invalid("merge check source is not the actual historical candidate")
    push <- P.selectedC(store.scoped(""), before)
    _ <- if (push.map(_.direction) == target.pushDirection) Consequence.unit else N.invalid("merge check source lost its original finite push direction")
    state <- intent.payload.validation.map(Consequence.success).getOrElse(N.invalid("Merge check intent has no validation selection"))
    seed <- _inherited_c(store, candidate, target.sourceNamespace, target.validationPolicy, target.selectedChecks)
    _ <- if (target.successfulPrefix.take(seed.size) == seed) Consequence.unit else N.invalid("merge check prefix lost its authenticated inherited receipts")
    _ <- (seed.size until target.successfulPrefix.size).foldLeft(Consequence.unit) { (prior, index) => prior.flatMap { _ => for {
      pair <- C.retainedCheckResultC(store.scoped(""), target.sourceNamespace, index).flatMap(_.map(Consequence.success)
        .getOrElse(N.invalid("merge check prefix lacks an actual result")))
      (prepared, saved) = pair
      _ <- _history_c(before, prepared)
      _ <- _history_c(before, saved)
      expectedprepared: N.Payload = candidate.payload.copy(stage = "ValidationChecking",
        validation = Some(RepositorySyncValidationContinuation.intentState(state, index, before.identity)))
      expectedsaved: N.Payload = candidate.payload.copy(stage = "ValidationChecking",
        validation = Some(state.copy(receipts = target.successfulPrefix.take(index + 1))))
      _ <- if (_adjacent(prepared, saved) && prepared.payload.equals(expectedprepared) && saved.payload.equals(expectedsaved))
        Consequence.unit else N.invalid("merge check prefix lacks actual adjacent selected intent/result receipts")
    } yield () }}
    _ <- if (_retry_suffix(target).isEmpty) Consequence.unit else for {
      previous <- if (target.checkIndex == seed.size) Consequence.success(candidate)
        else C.retainedCheckResultC(store.scoped(""), target.sourceNamespace, target.checkIndex - 1)
          .flatMap(_.map(pair => Consequence.success(pair._2)).getOrElse(N.invalid("retry has no preceding successful prefix")))
      resolved <- C.returnedErrorRetryC(store.scoped(""), target.sourceNamespace, previous, state,
        target.check, target.checkIndex, merge = true)
      previousintent = resolved._1
      expected: N.Payload = previousintent.payload.copy(validationExecutionError = None)
      _ <- if (_retry_suffix(target).equals(C.retrySuffix(resolved._2)) &&
          _adjacent(previousintent, intent) && intent.payload.equals(expected)) Consequence.unit
        else N.invalid("merge retry frontier crosses its returned-error chain")
    } yield ()
  } yield (candidate, intent, frontier)

  def sourceC(identity: String, d: F.Declaration, definition: DefinitionBinding, core: ActionCall.Core,
    validation: C.Policy, acknowledge: String => Consequence[Unit]): Consequence[Source] = for {
    session <- F.sessionC(identity, d, definition, core)
    current = session.started.current
    _ <- if (_active(current) && current.suspension.isEmpty && current.currentProgression.exists(p =>
        Set("sync.ValidationChecking", "sync.ValidationPreparationRejected", "sync.ValidationRepairRequired",
          "sync.RepairDecisionRequired")(p.value))) Consequence.unit
      else N.invalid("merge check continuation requires an active unsuspended check interruption or scoped FixCheck repair stop")
    store <- N.bindC(session, d, core, acknowledge)
    candidate <- store.currentMergeCandidateC(current)
    prefix = "native-repository:" + identity + ":"
    frontier <- _load_c(store, current.causation.value.stripPrefix(prefix))
    state <- frontier.payload.validation.map(Consequence.success).getOrElse(N.invalid("merge check frontier has no actual selected state"))
    timedout = state.selected.lift(state.receipts.size - 3).exists(check =>
      state.receipts.lastOption.exists(receipt => recordedTimeout(check, receipt)))
    repairstopped = frontier.payload.stage == "RepairDecisionRequired"
    failurefrontier = Option.when(Set("ValidationChecking", "ValidationRepairRequired")(frontier.payload.stage) &&
      failedFixCheck(frontier))(frontier.payload.stage)
    _ <- if (frontier.payload.stage != "ValidationRepairRequired" || failurefrontier.nonEmpty) Consequence.unit
      else N.invalid("Merge check repair requires an attributable FixCheck failure")
    succeeded = if (timedout || repairstopped || failurefrontier.nonEmpty) state.receipts.dropRight(1) else state.receipts
    index = succeeded.size
    check <- (Vector(C.Check("index-local", 0), C.Check("index-remote", 0)) ++ state.selected).lift(index)
      .map(Consequence.success).getOrElse(N.invalid("merge check frontier has no missing selected check"))
    basekey = N.candidateKey(candidate.namespace, "validation-intent-" + index)
    physical = current.causation.value.stripPrefix("native-repository:" + identity + ":")
    basephysical = store.key(basekey)
    suffix = if (physical.startsWith(basephysical)) physical.stripPrefix(basephysical) else ""
    _ <- if (suffix.isEmpty || (check.native.nonEmpty && suffix.matches("-retry-[1-9][0-9]*") &&
        !timedout && frontier.payload.validationPreparation.isEmpty)) Consequence.unit
      else N.invalid("merge check frontier has an invalid retry ordinal")
    intentkey = basekey + suffix
    intent <- _load_c(store, intentkey)
    actual <- G.inspectC(core)
    _ <- store.scopeC(actual.observed)
    tree <- G.indexTreeC(core)
    original <- candidate.pending.payload.after.map(observed => Consequence.success(G.Native(observed, candidate.pending.payload.mergeHead)))
      .getOrElse(N.invalid("merge check original candidate has no observation"))
    originaltree <- candidate.pending.payload.indexTree.map(Consequence.success)
      .getOrElse(N.invalid("merge check original candidate has no index tree"))
    _ <- if (!repairstopped || state.receipts.lastOption.exists(recordedRepairFailure(check, _))) Consequence.unit
      else N.invalid("this repair stop requires a complete scoped FixCheck failure")
    revised <- RepositorySyncRevisedMergeCandidate.observeC(store, candidate.pending, original, originaltree, actual, tree,
      timedout || repairstopped || frontier.payload.validationPreparation.nonEmpty, check, _observed(_, true))
    plan <- hostPlanC(core)
    component <- core.component.map(Consequence.success).getOrElse(N.invalid("Merge check continuation Component is absent"))
    candidatekey = N.pendingKey(candidate.namespace, candidate.pending)
    target = Target(component.core.instanceId.canonicalKey, identity, session.context, store.original.repositoryRoot,
      d.target.endpoint, current.revision.value.toString, current.causation.value, candidate.namespace, candidatekey,
      candidate.pending.record.revision.value.toString, _reference(identity, store.key(candidatekey)), N.codec.encode(candidate.pending.payload),
      intentkey, intent.record.revision.value.toString, _reference(identity, store.key(intentkey)), N.codec.encode(intent.payload), index, check,
      state.selected, succeeded, validation, if (revised.isEmpty) actual else original, originaltree, plan,
      candidate.pending.payload.pushContinuation, frontier.payload.validationPreparation, policy, timedout, store.phase, revised,
      repairstopped, failurefrontier)
    authenticated <- _authenticate_c(store, current, target)
  } yield Source(session, store, authenticated._1, authenticated._2, authenticated._3, target)
  def selectedC(store: N.Store, current: InstanceRecord): Consequence[Option[Saved]] =
    current.history.reverse.find(_.currentProgression.contains(ProgressionReference("sync.MergeCheckContinuationAdmitted"))) match {
      case None => Consequence.success(None)
      case Some(entry) => for {
        prefix <- prefixC(current, entry.revision.value.toString)
        key = entry.causation.value.stripPrefix("native-repository:" + store.identity + ":")
        saved <- _load_c(store, key)
        direction <- saved.payload.mergeCheckContinuation.map(Consequence.success).getOrElse(N.invalid("merge check adoption direction is absent"))
        _ <- direction.asJson.as[Direction].fold(e => N.invalid(e.message), _ => Consequence.unit)
        source <- _authenticate_c(store, current, direction.target)
        _ <- if (key.equals(store.key(adoptionKey(direction.target))) && saved.record.equals(prefix) &&
            _adjacent(source._3, saved) && _active(prefix) && prefix.suspension.isEmpty &&
            saved.payload.equals(source._3.payload.copy(stage = "MergeCheckContinuationAdmitted", mergeCheckContinuation = Some(direction))))
          Consequence.unit else N.invalid("merge check adoption is not its exact adjacent native direction")
      } yield Some(Saved(saved, direction))
    }
  def describeC(identity: String, d: F.Declaration, definition: DefinitionBinding, core: ActionCall.Core,
    validation: C.Policy, acknowledge: String => Consequence[Unit]): Consequence[V.RepositorySyncValidationContinuationDescriptionResult] =
    sourceC(identity, d, definition, core, validation, acknowledge).map(source =>
      V.RepositorySyncValidationContinuationDescriptionResult(identity, "adoption-required", RepositorySyncRevisedMergeCandidate.message(source.target, _timeout_message),
        source.target.componentInstance, targetRecord(source.target), RepositorySyncRevisedMergeCandidate.availableChoices(source.target), RepositorySyncValidationContinuation.adoptionOperation))
  def adoptC(input: V.RepositorySyncValidationContinuationAdoptionInput, d: F.Declaration, definition: DefinitionBinding,
    core: ActionCall.Core, validation: C.Policy, installation: RepositorySyncValidationContinuation.Installation,
    acknowledge: String => Consequence[Unit]): Consequence[V.RepositorySyncValidationContinuationAdoptionResult] = for {
    target <- targetC(input.target)
    _ <- if (executionEvidenceValid(input, target)) Consequence.unit else N.invalid("merge check evidence must contain its exact reference and original worker")
    reference = ContextReference(input.reference.identity, input.reference.revision)
    component <- core.component.map(Consequence.success).getOrElse(N.invalid("Merge check adoption Component is absent"))
    binding <- bindingC(component.core.instanceId.canonicalKey, target, input.choice, input.rationale,
      target.context.participantIdentity, reference, input.priorExecutionEnded, input.acceptOriginalUncertainty)
    _ <- installation.evidence.admitC(core, reference, binding)
    session <- F.sessionC(input.sessionId, d, definition, core)
    store <- N.bindC(session, d, core, acknowledge)
    retained <- store.loadC(adoptionKey(target))
    direction = Direction(target, input.choice, input.rationale, target.context.participantIdentity, reference,
      input.priorExecutionEnded, input.acceptOriginalUncertainty)
    outcome <- retained match {
      case Some(saved) if saved.payload.mergeCheckContinuation.contains(direction) => for {
        historical <- prefixC(session.started.current, saved.record.revision.value.toString)
        authenticated <- selectedC(store, historical)
        _ <- if (historical == saved.record && authenticated.exists(_.direction == direction)) Consequence.unit
          else N.invalid("replayed merge check direction has no actual adoption")
      } yield "already-adopted"
      case Some(_) => N.invalid("merge check direction conflicts with its existing admission")
      case None => for {
        actual <- sourceC(input.sessionId, d, definition, core, validation, acknowledge)
        _ <- if (actual.target == target) Consequence.unit else N.invalid("merge check target drifted; describe again")
        result <- if (input.choice == "Defer") Consequence.success("deferred") else
          store.saveC(adoptionKey(target), "native-merge-check-continuation-admitted", actual.frontier.record,
            actual.frontier.payload.copy(stage = "MergeCheckContinuationAdmitted", mergeCheckContinuation = Some(direction))).map(_ => "adopted")
      } yield result
    }
  } yield V.RepositorySyncValidationContinuationAdoptionResult(input.sessionId, outcome != "deferred",
    if (outcome == "adopted" && input.choice == deferFailedFixCheck) "fix-check-deferred" else outcome,
    if (input.choice == deferFailedFixCheck) "FixCheck deferred for this candidate. Advance will run the remaining checks."
    else RepositorySyncRevisedMergeCandidate.message(target, _timeout_message))

  private[admission] def deferredCheck(direction: Option[Direction]): Option[C.Check] =
    direction.filter(_.choice == deferFailedFixCheck).map(_.target.check)

  private[admission] def remainingChecks(direction: Direction): Vector[C.Check] =
    direction.target.selectedChecks.filterNot(deferredCheck(Some(direction)).contains)

  private[admission] def deferredMessage(direction: Option[Direction]): String =
    deferredCheck(direction).fold("")(check => " FixCheck deferred (" + check.identity + ").")

  def requireCurrentContextC(store: N.Store, target: Target, validation: C.Policy): Consequence[Unit] = for {
    actual <- G.inspectC(store.core)
    _ <- store.scopeC(actual.observed)
    tree <- G.indexTreeC(store.core)
    host <- hostPlanC(store.core)
    _ <- if (actual == target.revised.fold(target.actual)(_.actual) &&
        tree == target.revised.fold(target.indexTree)(_.indexTree) && host == target.processPlan &&
        validation.matchesRetained(target.validationPolicy))
      Consequence.unit else N.invalid("merge check current candidate, index, host program plan or selected policy changed")
  } yield ()
  def authenticateCandidateC(store: N.Store, current: InstanceRecord, candidate: N.Stage, selected: String): Consequence[Unit] = for {
    historical <- prefixC(current, candidate.record.revision.value.toString)
    saved <- selectedC(store, historical).flatMap(_.map(Consequence.success).getOrElse(N.invalid("merge check candidate has no native admission")))
    source <- _authenticate_c(store, historical, saved.direction.target)
    expected: N.Payload = RepositorySyncRevisedMergeCandidate.successorPayload(source._1.payload, saved.direction)
    actual: N.Payload = candidate.payload
    _ <- if (selected == namespace(saved.direction.target) && candidate.record == historical &&
        _adjacent(saved.stage, candidate) &&
        ("native-repository:" + store.identity + ":" + store.scoped(selected).key("pending-merge")).equals(candidate.record.causation.value) &&
        actual == expected)
      Consequence.unit else N.invalid("merge check candidate crosses its exact original payload, direction or push allowance")
  } yield ()
  def retainedSeedC(store: N.Store, candidate: N.Stage, selected: String, validation: C.Policy,
    checks: Vector[C.Check]): Consequence[Vector[C.Receipt]] = candidate.payload.mergeCheckContinuation match {
    case None => Consequence.success(Vector.empty)
    case Some(direction) => for {
      _ <- authenticateCandidateC(store, candidate.record, candidate, selected)
      _ <- if (validation.matchesRetained(direction.target.validationPolicy) &&
          (direction.target.revised.nonEmpty || checks == remainingChecks(direction))) Consequence.unit
        else N.invalid("merge check attempt changed its selected check identities, kinds or policy")
    } yield RepositorySyncRevisedMergeCandidate.successfulSeed(direction.target)
  }
  def seedC(store: N.Store, candidate: N.Stage, selected: String, validation: C.Policy,
    checks: Vector[C.Check]): Consequence[Vector[C.Receipt]] = for {
    seed <- retainedSeedC(store, candidate, selected, validation, checks)
    _ <- candidate.payload.mergeCheckContinuation.fold(Consequence.unit)(direction => requireCurrentContextC(store, direction.target, validation))
  } yield seed
  def advanceC(store: N.Store, current: InstanceRecord, validation: C.Policy): Consequence[N.Stage] = for {
    saved <- selectedC(store, current).flatMap(_.map(Consequence.success).getOrElse(N.invalid("merge check direction is absent")))
    _ <- if (current == saved.stage.record && current.suspension.isEmpty) Consequence.unit
      else N.invalid("merge check admission has already advanced or changed")
    source <- _authenticate_c(store, current, saved.direction.target)
    _ <- requireCurrentContextC(store, saved.direction.target, validation)
    payload = RepositorySyncRevisedMergeCandidate.successorPayload(source._1.payload, saved.direction)
    _ <- C.preconditionsC(store, source._1.copy(payload = payload))
    next <- store.saveC(N.candidateKey(namespace(saved.direction.target), "pending-merge"), "native-merge-check-source-prepared", current, payload)
  } yield next
}
