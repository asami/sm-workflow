package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import org.goldenport.cncf.workflow.{ContextReference, WorkflowProtocolV1, WorkflowResultJsonV1}
import RepositorySyncNativeProgressStore as N
import RepositorySyncNativeMergeValidation as V
import WorkflowManagedProcessExecution as E

/** Actual full pending-merge semantic input. No legacy digest receipt or AI
  * command/authority selection participates in this native route.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 21, 2026
  * @version Dec. 10, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncNativeMergeReview {
  final case class Policy(identity: String, revision: Int, maximumPaths: Int = 128, maximumDiffBytes: Int = 65536) {
    def validateC: Consequence[Unit] = if (id(identity) && revision > 0 && maximumPaths > 0 && maximumPaths <= 128 &&
        maximumDiffBytes > 0 && maximumDiffBytes <= 262144) Consequence.unit else invalid("host review policy is incomplete")
  }
  final case class Request(instanceIdentity: String, validatedRevision: String, localTip: String, remoteTip: String,
    indexTree: String, changedPaths: Vector[String], localDiff: String, remoteDiff: String,
    validationMode: String, validationReason: String, selectedChecks: Vector[String], checks: Vector[V.Receipt],
    judgmentMode: String = "detailed-review", uncertainties: Vector[String] = Vector.empty,
    priorReview: Option[PriorReview] = None, interruption: Option[RepositorySyncPurposeTestInterruption.Proof] = None,
    validationProof: Option[ReviewCheckEvidence.Reference] = None) {
    def referenceValidation: Request = if (checks.isEmpty) this else copy(checks = Vector.empty,
      validationProof = Some(ReviewCheckEvidence.reference(NativeWorkflowOperationOutput.repositoryReviewEvidenceOwner(instanceIdentity, this), checks)))

    def restoreValidationC(validation: N.Stage): Consequence[Request] = validationProof match {
      case None => Consequence.success(this)
      case Some(proof) =>
        val payload = validation.payload
        val observed = payload.purposes match {
          case Some(progress) if progress.candidate.exists(x => x.tree == indexTree && x.parent == localTip && x.parent == remoteTip) &&
              progress.selection.exists(s => s.checks.map(_.identity) == selectedChecks && s.depth == validationMode && s.reason == validationReason) =>
            Some(progress.receipts.drop(1))
          case None if payload.indexTree.contains(indexTree) && payload.before.head == localTip && payload.mergeHead.contains(remoteTip) =>
            payload.validation.filter(s => s.selected.map(_.identity) == selectedChecks && s.mode == validationMode && s.reason == validationReason).map(_.receipts)
          case _ => None
        }
        val owner = NativeWorkflowOperationOutput.repositoryReviewEvidenceOwner(instanceIdentity, this)
        observed.filter(receipts => validation.record.identity.value == instanceIdentity &&
          validation.record.revision.value.toString == validatedRevision && ReviewCheckEvidence.reference(owner, receipts) == proof)
          .map(receipts => Consequence.success(copy(checks = receipts, validationProof = None)))
          .getOrElse(invalid("Issued review crosses its original RepositorySync validation receipt"))
    }
  }
  final case class RepairContext(reference: ContextReference, indexTree: String, findings: Vector[Finding],
    rationale: String, affectedPaths: Vector[String])
  final case class PriorReview(context: RepairContext, repairDelta: String)
  given Encoder[ContextReference] = deriveEncoder
  given Decoder[ContextReference] = deriveDecoder
  given Encoder[RepairContext] = deriveEncoder
  given Decoder[RepairContext] = deriveDecoder
  given Encoder[PriorReview] = deriveEncoder
  given Decoder[PriorReview] = deriveDecoder
  final case class Finding(identity: String, affectedPaths: Vector[String], rationale: String)
  final case class OutstandingQuestion(identity: String, affectedPaths: Vector[String], question: String)
  final case class ExaminedScope(paths: Vector[String], parentDiffs: Vector[String],
    outstandingQuestions: Vector[OutstandingQuestion])
  /** A technical mapping proposal from the actual independently admitted review.
    * It is not acceptance; runtime recaptures inputs and checks coverage before
    * retaining validation and issuing a fresh independent detailed review.
    */
  final case class Result(decision: String, rationale: String, findings: Vector[Finding],
    inputClassification: Option[RepositorySyncDocumentInputs.Policy] = None,
    examinedScope: Option[ExaminedScope] = None)

  def fromPublicC(value: org.simplemodeling.textus.smworkflow.value.RepositorySyncNativeMergeReviewResult): Consequence[Result] = for {
    _ <- if (value != null && value.inputClassification != null &&
        value.findings != null && !value.findings.contains(null)) Consequence.unit
      else invalid("public result or optional fields are null")
    decoded <- value.inputClassification match {
      case None => Consequence.success((Option.empty[RepositorySyncDocumentInputs.Policy], Option.empty[ExaminedScope]))
      case Some(null) => invalid("input classification record is null")
      case Some(record) => record.toJsonStringC.flatMap(raw => io.circe.parser.parse(raw)
        .left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson).fold(invalid, _decodePublicInputC))
    }
  } yield Result(value.decision, value.rationale, value.findings.map(f => Finding(f.identity, f.affectedPaths, f.rationale)), decoded._1, decoded._2)

  private def _decodePublicInputC(json: Json): Consequence[(Option[RepositorySyncDocumentInputs.Policy], Option[ExaminedScope])] = {
    val cursor = json.hcursor
    if (cursor.downField("classification").succeeded || cursor.downField("examinedScope").succeeded) {
      val classification = cursor.downField("classification").focus
      val scope = cursor.downField("examinedScope").focus
      for {
        _ <- if (json.asObject.exists(_.keys.forall(Set("classification", "examinedScope"))) &&
            !classification.contains(Json.Null) && !scope.contains(Json.Null)) Consequence.unit
          else invalid("invalid public classification and examined scope record")
        policy <- classification match {
          case None => Consequence.success(Option.empty[RepositorySyncDocumentInputs.Policy])
          case Some(value) => RepositorySyncDocumentInputs.decodeC(value).map(Some(_))
        }
        examined <- scope match {
          case None => Consequence.success(Option.empty[ExaminedScope])
          case Some(value) => value.as[ExaminedScope].left.map(_.message).fold(invalid, Consequence.success).map(Some(_))
        }
      } yield (policy, examined)
    } else RepositorySyncDocumentInputs.decodeC(json).map(value => (Some(value), None))
  }
  trait EvidencePort {
    /** Resolve independently admitted actual reviewer evidence at this call.
      * AI-provided workerIdentity/decision alone is not an admission source.
      */
    def admitC(core: ActionCall.Core, input: Request, submitted: WorkflowProtocolV1.ContinuationResult[Result]): Consequence[Unit]
  }
  final case class Installation(policy: Policy, evidence: EvidencePort) {
    def validateC: Consequence[Unit] = if (policy == null || evidence == null) invalid("review installation has no independent evidence verifier")
      else policy.validateC
  }

  def captureC(store: N.Store, source: N.Stage, policy: Policy,
    requireCompleteParents: Boolean = false): Consequence[Request] = for {
    _ <- if (Set("MergeValidated", "PurposeChecked")(source.payload.stage)) Consequence.unit
      else invalid("review has no actual native selected validation")
    request <- if (source.payload.purposes.nonEmpty) capturePurposeC(store, source, policy)
      else captureCandidateC(store, source, policy, requireCompleteParents)
  } yield request

  /** The same actual candidate facts also bound check-origin repair. Capturing
    * a failed batch neither issues a review nor manufactures review findings. */
  private[admission] def captureCandidateC(store: N.Store, source: N.Stage, policy: Policy,
    requireCompleteParents: Boolean = false): Consequence[Request] = for {
    _ <- policy.validateC
    _ <- if (source.payload.validation.nonEmpty &&
        source.payload.indexTree.nonEmpty && source.payload.mergeHead.nonEmpty) Consequence.unit
      else invalid("candidate has no actual native selected validation")
    _ <- V.preconditionsC(store, source)
    state = source.payload.validation.get
    localcapture <- _capture_diff_c(store, source.payload.before.head)
    remotecapture <- _capture_diff_c(store, source.payload.mergeHead.get)
    _ <- if (requireCompleteParents && (!localcapture.complete || !remotecapture.complete))
      N.invalid("the replacement review requires complete Git captures for both candidate parents")
      else Consequence.unit
    localPaths <- pathsC(store.core, source.payload.before.head)
    remotePaths <- pathsC(store.core, source.payload.mergeHead.get)
    paths = (localPaths ++ remotePaths).distinct.sorted
    repaircapture <- source.payload.repairContext match {
      case None => Consequence.success(None)
      case Some(context) => _capture_diff_c(store, context.indexTree).map(diff => Some(context -> diff))
    }
    _ <- V.preconditionsC(store, source)
    localDiff <- _present_diff_c(store, source, source.payload.before.head, "local-diff", policy.maximumDiffBytes, localcapture)
    remoteDiff <- _present_diff_c(store, source, source.payload.mergeHead.get, "remote-diff", policy.maximumDiffBytes, remotecapture)
    prior <- repaircapture match {
      case None => Consequence.success(None)
      case Some((context, capture)) =>
        _present_diff_c(store, source, context.indexTree, "repair-delta", policy.maximumDiffBytes, capture)
        .map(delta => Some(PriorReview(context, delta.text) -> delta.uncertainties))
    }
    input = Request(store.identity, source.record.revision.value.toString, source.payload.before.head,
      source.payload.mergeHead.get, source.payload.indexTree.get, paths, localDiff.text, remoteDiff.text,
      state.mode, state.reason, state.selected.map(_.identity), state.receipts,
      uncertainties = localDiff.uncertainties ++ remoteDiff.uncertainties ++ prior.toVector.flatMap(_._2), priorReview = prior.map(_._1))
  } yield input

  def capturePurposeC(store: N.Store, source: N.Stage, policy: Policy): Consequence[Request] =
    source.payload.purposes.map(progress => RepositorySyncPurposeWorkspace.scopedStoreC(store, progress)
      .flatMap(selected => _capture_purpose_c(selected, source, policy)))
      .getOrElse(invalid("purpose review lacks its native content candidate"))
  private def _capture_purpose_c(store: N.Store, source: N.Stage, policy: Policy): Consequence[Request] = for {
    _ <- policy.validateC
    progress <- source.payload.purposes.map(Consequence.success).getOrElse(invalid("purpose review lacks its native content candidate"))
    candidate <- progress.candidate.map(Consequence.success).getOrElse(invalid("purpose review lacks its actual candidate"))
    slot <- RepositorySyncPurpose.slot(store.declaration.purposePolicy, store.context.repositoryIdentity, progress).map(Consequence.success)
      .getOrElse(invalid("purpose review lacks its fixed candidate workspace"))
    _ <- RepositorySyncPurposeRuntime.candidateWorkspaceC(store, slot, progress)
    scoped <- RepositorySyncPurposeRuntime.candidateCoreC(store, progress)
    diff <- diffC(store.withCore(scoped), source, candidate.parent, "purpose-diff", policy.maximumDiffBytes, Some(slot.workspace))
    parent <- GitObjectId.parseC(candidate.parent)
    tree <- GitObjectId.parseC(candidate.tree)
    delta <- E.executeGitC(store.core, GitOperation.TreeChanges(parent, tree)).flatMap(_.valueC)
    selection <- progress.selection.map(Consequence.success).getOrElse(invalid("purpose review lacks its actual check selection"))
    _ <- RepositorySyncPurposeRuntime.candidateWorkspaceC(store, slot, progress)
  } yield Request(store.identity, source.record.revision.value.toString, candidate.parent, candidate.parent,
    candidate.tree, delta.map(_.path.value), diff.text, diff.text, selection.depth, selection.reason,
    selection.checks.map(_.identity), progress.receipts.drop(1), uncertainties = diff.uncertainties,
    interruption = progress.interruption.map(RepositorySyncPurposeTestInterruption.proof))

  def admitC(input: Request, result: Result, policy: Policy): Consequence[Unit] = for {
    _ <- if (input.interruption.isEmpty) Consequence.unit else invalid("Purpose Test interruption has no review acceptance")
    _ <- if (result != null && result.examinedScope != null && result.examinedScope.forall(scope =>
        input.judgmentMode == "detailed-review" && result.decision == "decision-needed" &&
        validExaminedScope(input, scope)) && result.inputClassification != null && result.inputClassification.forall(p =>
        result.decision == "decision-needed" && input.judgmentMode == "detailed-review" && result.findings.isEmpty &&
          RepositorySyncDocumentInputs.validateC(p).isSuccess) && (!Set("accept", "clean")(result.decision) ||
        !input.uncertainties.exists(_.startsWith("Unexamined"))) && _ordinary_text(result.rationale) && result.rationale.trim.nonEmpty && result.findings != null &&
        result.findings.size <= 128 && result.findings.forall(f => f != null && id(f.identity) &&
          f.affectedPaths != null && f.affectedPaths.nonEmpty && f.affectedPaths.distinct == f.affectedPaths &&
          f.affectedPaths.forall(input.changedPaths.contains) && _ordinary_text(f.rationale) && f.rationale.trim.nonEmpty) &&
        result.findings.map(_.identity).distinct.size == result.findings.size &&
        (if (input.judgmentMode == "triage") Set("clean", "suspicious", "decline")(result.decision) && result.findings.isEmpty
          else input.judgmentMode == "detailed-review" && Set("accept", "repair", "decision-needed", "reject")(result.decision)) &&
        (result.decision != "accept" || result.findings.isEmpty) && (result.decision != "repair" || result.findings.nonEmpty)) Consequence.unit
      else invalid("review result has unknown decision, missing rationale or out-of-coverage findings")
  } yield ()

  private[admission] def validExaminedScope(input: Request, scope: ExaminedScope): Boolean =
    input != null && scope != null && scope.paths != null && scope.parentDiffs != null &&
      scope.outstandingQuestions != null && scope.paths.distinct == scope.paths &&
      scope.paths.forall(input.changedPaths.contains) && scope.parentDiffs.distinct == scope.parentDiffs &&
      scope.parentDiffs.forall(Set("local", "remote")) && scope.outstandingQuestions.size <= 128 &&
      scope.outstandingQuestions.forall(q => q != null && id(q.identity) && q.affectedPaths != null &&
        q.affectedPaths.nonEmpty && q.affectedPaths.distinct == q.affectedPaths &&
        q.affectedPaths.forall(input.changedPaths.contains) && _ordinary_text(q.question) && q.question.trim.nonEmpty) &&
      scope.outstandingQuestions.map(_.identity).distinct.size == scope.outstandingQuestions.size

  private[admission] def fullyExamined(input: Request, result: Result): Boolean =
    result != null && result.decision == "decision-needed" && result.findings != null && result.findings.isEmpty &&
      result.examinedScope != null &&
      result.examinedScope.exists(scope => validExaminedScope(input, scope) &&
        scope.paths.toSet == input.changedPaths.toSet && scope.parentDiffs.toSet == Set("local", "remote") &&
        scope.outstandingQuestions.isEmpty) &&
      !input.uncertainties.exists(value => value.startsWith("Unexamined") &&
        !value.startsWith("Unexamined unknown input:"))

  private final case class CapturedDiff(text: String, complete: Boolean, binary: Boolean)
  private final case class Diff(text: String, uncertainties: Vector[String])

  private def diffC(store: N.Store, source: N.Stage, parent: String,
    output: String, inlineBytes: Int, workspace: Option[String] = None): Consequence[Diff] =
    _capture_diff_c(store, parent, workspace).flatMap(_present_diff_c(store, source, parent, output, inlineBytes, _))

  private def _capture_diff_c(store: N.Store, parent: String,
    workspace: Option[String] = None): Consequence[CapturedDiff] = for {
    oid <- GitObjectId.parseC(parent)
    captured <- workspace.fold(E.executeGitC(store.core, GitOperation.PendingDiff(oid)))(value => E.executeGitC(store.core, GitOperation.PendingDiff(oid), value))
    decoded = captured.valueC.toOption
    text = decoded.map(_.text).getOrElse {
      try java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(
        java.nio.ByteBuffer.wrap(captured.processResult.stdout.content.toArray)).toString
      catch { case scala.util.control.NonFatal(_) => "Git diff text is unavailable; the managed capture is not complete UTF-8." }
    }
  } yield CapturedDiff(text, decoded.nonEmpty, decoded.exists(_.isBinary))

  /** The policy byte count bounds the inline preview. CNCF owns the actual
    * capture/resource limits. Presentation retains truncation and binary facts. */
  private def _present_diff_c(store: N.Store, source: N.Stage, parent: String,
    output: String, inlinebytes: Int, captured: CapturedDiff): Consequence[Diff] = {
    val text = captured.text
    val complete = captured.complete
    val binary = captured.binary
    val uncertainties = (if (!complete) Vector("Unexamined " + output + ": incomplete Git capture; no full coverage or semantic acceptance is claimed") else Vector.empty) ++
      (if (binary) Vector("Unexamined binary content in " + output + ": textual diff reports metadata only; appropriate binary evidence is required") else Vector.empty)
    val archived = if (text.getBytes(UTF_8).length <= inlinebytes || store.declaration.evidencePolicy.isEmpty)
      Consequence.success(None)
      else {
        val policy = store.declaration.evidencePolicy.get
        val reference = ContextReference("native-review:" + store.identity, source.record.revision.value.toString)
        val association = CommonEvidence.Source(reference, store.context.repositoryIdentity, "RepositorySync", None,
          store.identity, output + ":" + parent, if (complete) "passed" else "failed")
        CommonEvidence.archiveManagedC(CommonEvidence.storage(store.core, policy), policy, association, text,
          "identity", store.core.executionContext.clock).map {
          case (state, Some((_, observation))) if observation.status == "stored" => state.evidence
          case _ => None // Keep the captured text inline when storage is unconfirmed.
        }
      }
    archived.map {
      case None => text
      case Some(reference) =>
        val preview = text.codePoints().toArray.take(math.min(inlinebytes / 4, 4096))
        "Retained " + output + ": parent=" + parent + "; complete=" + complete + "; binary=" + binary +
          "; UTF-8 bytes=" + text.getBytes(UTF_8).length + ". Preview only; this is not full review coverage.\n" +
          "Read EvidenceService.readEvidenceRange with input {identity: \"" + reference.identity +
          "\", revision: \"1\", startCharacter: 0, characterCount: 16384}; offsets count Unicode code points.\n" +
          new String(preview, 0, preview.length)
    }.map(Diff(_, uncertainties))
  }

  private def pathsC(core: ActionCall.Core, parent: String): Consequence[Vector[String]] = for {
    oid <- GitObjectId.parseC(parent)
    paths <- E.executeGitC(core, GitOperation.PendingPaths(oid)).flatMap(_.valueC)
  } yield paths.map(_.value)

  private given Encoder[Request] = deriveEncoder[Request].mapJson(_.mapObject(fields =>
    (if (fields("judgmentMode").contains(Json.fromString("detailed-review"))) fields.remove("judgmentMode") else fields)
      .filter { case ("uncertainties", value) => !value.asArray.exists(_.isEmpty);
        case ("priorReview" | "interruption" | "validationProof", value) => !value.isNull; case _ => true }))
  private val _request_decoder: Decoder[Request] = deriveDecoder
  private given Decoder[Request] = Decoder.instance(c =>
    if (c.downField("interruption").focus.exists(_.isNull))
      Left(io.circe.DecodingFailure("Purpose Test interruption proof cannot be explicitly null", c.history))
    else _request_decoder.decodeJson(c.value.mapObject(fields => {
      val mode = if (fields("judgmentMode").isEmpty) fields.add("judgmentMode", Json.fromString("detailed-review")) else fields
      if (mode("uncertainties").isEmpty) mode.add("uncertainties", Json.arr()) else mode
    })).flatMap { value =>
      val structural = if (value.localTip == value.remoteTip) Vector.empty else Vector("index-local", "index-remote")
      Either.cond(value.validationProof.forall(proof => value.checks.isEmpty &&
        ReviewCheckEvidence.referenceValid(proof, NativeWorkflowOperationOutput.repositoryReviewEvidenceOwner(value.instanceIdentity, value),
          structural ++ value.selectedChecks)), value, io.circe.DecodingFailure("Invalid referenced repository validation proof", c.history))
    })
  private given Encoder[Finding] = deriveEncoder
  private given Decoder[Finding] = deriveDecoder
  private given Encoder[OutstandingQuestion] = deriveEncoder
  private given Decoder[OutstandingQuestion] = deriveDecoder
  private[admission] given Encoder[ExaminedScope] = deriveEncoder
  private[admission] given Decoder[ExaminedScope] = deriveDecoder
  private given Encoder[Result] = deriveEncoder[Result].mapJson(_.mapObject(fields =>
    Vector("inputClassification", "examinedScope").foldLeft(fields)((current, key) =>
      if (current(key).contains(Json.Null)) current.remove(key) else current)))
  private val _result_decoder: Decoder[Result] = deriveDecoder
  private given Decoder[Result] = Decoder.instance(c =>
    if (Vector("inputClassification", "examinedScope").exists(key => c.downField(key).focus.exists(_.isNull)))
      Left(io.circe.DecodingFailure("Present input classification or examined scope cannot be null", c.history))
    else _result_decoder(c))
  private final class Codec[A](val typeIdentity: String, schema: String)(using Encoder[A], Decoder[A])
      extends WorkflowResultJsonV1.PayloadCodec[A] {
    def encode(value: A): Json = Json.obj("schemaVersion" -> Json.fromString(schema), "payload" -> value.asJson)
    def decode(value: Json): Either[String, A] = for {
      wire <- Option(value).toRight("Native merge review is missing")
      version <- wire.hcursor.get[String]("schemaVersion").left.map(_.message)
      _ <- Either.cond(version == schema, (), "Native merge review schema differs")
      parsed <- wire.hcursor.get[A]("payload").left.map(_.message)
    } yield parsed
  }
  val inputCodec: WorkflowResultJsonV1.PayloadCodec[Request] =
    new Codec[Request]("RepositorySyncNativeMergeReviewRequest", "sm-workflow.repository-native-merge-review-request.v2")
  val resultCodec: WorkflowResultJsonV1.PayloadCodec[Result] =
    new Codec[Result]("RepositorySyncNativeMergeReviewResult", "sm-workflow.repository-native-merge-review-result.v1")
  private def _ordinary_text(value: String): Boolean = value != null && !value.contains('\u0000')
  private def id(value: String): Boolean = value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
  private def invalid[A](reason: String): Consequence[A] = N.invalid("native review " + reason)
}
