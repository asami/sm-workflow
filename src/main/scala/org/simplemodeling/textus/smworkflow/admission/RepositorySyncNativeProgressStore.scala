package org.simplemodeling.textus.smworkflow.admission

import cats.syntax.all.*
import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.datastore.DataStoreConditionalTransitionFailure
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import RepositorySyncManagedGitObservation as Git
import BoundedWorkRuntime.given

/** Per-call metadata binding only. Every transition borrows canonical shared
  * storage; Git effects are not captured in the DB completion transaction.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 21, 2026
  * @version Dec. 22, 2026
  */
private[smworkflow] object RepositorySyncNativeProgressStore {
  val schema = "sm-workflow.repository-sync-native-progress.v3"
  val strictPurposeTestEvidence = "strict-as-run-plan"
  final case class Payload(stage: String, root: String,
    before: Git.Observed, indexTree: Option[String] = None, checkpoint: Option[String] = None,
    after: Option[Git.Observed] = None, method: Option[String] = None, mergeHead: Option[String] = None,
    validation: Option[RepositorySyncNativeMergeValidation.State] = None,
    finalTip: Option[String] = None, assessment: Option[RepositorySyncMergeAssessment.Result] = None,
    repairContext: Option[RepositorySyncNativeMergeReview.RepairContext] = None,
    continuation: Option[RepositorySyncValidationContinuation.Direction] = None,
    hygiene: Option[CommitHygiene.Record] = None,
    records: Option[CompletionRecords.Plan] = None,
    purposes: Option[RepositorySyncPurpose.Progress] = None,
    publication: Option[RepositorySyncPublication.State] = None,
    requiredLint: Option[RepositorySyncRequiredLintContinuation.Direction] = None,
    reviewInputs: Option[RepositorySyncReviewInputContinuation.Direction] = None,
    formalFailure: Option[RepositorySyncFormalFailureContinuation.Direction] = None,
    purposeContent: Option[RepositorySyncPurposeContentContinuation.Direction] = None,
    purposePreparation: Option[RepositorySyncPurposePreparationContinuation.Direction] = None,
    purposePreparationIntent: Option[RepositorySyncPurposePreparationIntentContinuation.Direction] = None,
    purposeMaterialization: Option[RepositorySyncPurposeMaterializationContinuation.Direction] = None,
    repairBudget: Option[RepositorySyncRepairBudgetContinuation.Direction] = None,
    pushContinuation: Option[RepositorySyncPushContinuation.Direction] = None,
    pushObservation: Option[RepositorySyncPushContinuation.GitObservation] = None,
    mergeCheckContinuation: Option[RepositorySyncMergeCheckContinuation.Direction] = None,
    validationPreparation: Option[RepositorySyncMergeCheckContinuation.PreparationRefusal] = None,
    purposeTestEvidenceRequirement: Option[String] = None,
    reviewSupplemental: Option[RepositorySyncReviewInputContinuation.SupplementalEvidence] = None,
    purposeAdditionalTestOnly: Option[RepositorySyncPurposeTestOnlyContinuation.Direction] = None,
    validationExecutionError: Option[ValidationExecutionError] = None,
    commitFailure: Option[Json] = None,
    formatting: Option[BoundedWorkRuntime.FormattingProgress] = None,
    external: Option[RepositorySyncNativeConvergence.ExternalReconciliation] = None)
  final case class ValidationExecutionError(check: String, intent: String, kind: String, conclusion: Json,
    observation: Option[Json] = None)
  object ValidationExecutionError {
    given Encoder[ValidationExecutionError] = io.circe.generic.semiauto.deriveEncoder[ValidationExecutionError]
      .mapJson(_.mapObject(_.filter { case ("observation", value) => !value.isNull; case _ => true }))
    given Decoder[ValidationExecutionError] = io.circe.generic.semiauto.deriveDecoder
  }
  private[admission] def validExecutionError(error: ValidationExecutionError,
    expected: Option[WorkflowValidation.Request] = None): Boolean = {
    import WorkflowValidation.given
    error != null && error.check != null && error.check.nonEmpty && error.intent != null && error.intent.nonEmpty &&
      error.conclusion != null && error.conclusion.isObject && error.observation != null &&
      (error.kind match {
        case "returned-error" | "uncertain" | "admission-rejected" => error.observation.isEmpty
        case "prerequisite-unavailable" => error.observation.exists(_.as[WorkflowValidation.NativeObservation].toOption.exists(o =>
          WorkflowValidation.retryablePrerequisite(o) && o.request.check == error.check && expected.forall(_ == o.request)))
        case _ => false
      })
  }
  def reviewValidationC(storage: WorkflowComponentStorage, current: InstanceRecord,
    work: RepositorySyncNativeMergeReview.Request, core: ActionCall.Core): Consequence[Stage] = for {
    source <- RepositorySyncPurposeContentContinuation.prefixC(current, work.validatedRevision)
    prefix = "native-repository:" + current.identity.value + ":"
    _ <- if (work.instanceIdentity == current.identity.value && source.causation.value.startsWith(prefix)) Consequence.unit
      else invalid("Review validation source belongs to another RepositorySync history")
    key = source.causation.value.stripPrefix(prefix)
    adapter <- storage.bindMechanicalC(RepositorySyncManagedFetch.advanceOperation, codec)
    value <- adapter.loadRetainedC(WorkflowMechanicalTransition.Reference(work.instanceIdentity + ":native-" + key, "1"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(invalid("Original RepositorySync validation receipt is unavailable")))
    _ <- if (value.receipt.next == source && Set("MergeValidated", "PurposeChecked")(value.receipt.payload.value.stage))
      Consequence.unit else invalid("Original review validation is not the exact successful RepositorySync frontier")
  } yield Stage(source, value.receipt.payload.value)

  final case class Stage(record: InstanceRecord, payload: Payload)
  final case class Candidate(namespace: String, pending: Stage)
  def candidateKey(namespace: String, key: String): String =
    if (namespace.isEmpty) key else namespace + "-" + key
  // Public continuation codecs accept both retained forms; native history is
  // still authenticated separately before either reference can be used.
  def pendingKeys(namespace: String): Vector[String] =
    Vector(candidateKey(namespace, "pending-merge")) ++
      Option.when(namespace.isEmpty || namespace.matches("(?:repair|push-continuation)-[1-9][0-9]*"))(
        candidateKey(namespace, "format-pending-merge")).toVector
  def pendingKey(namespace: String, stage: Stage): String =
    if (stage.record.causation.value.endsWith(":" + candidateKey(namespace, "format-pending-merge")))
      candidateKey(namespace, "format-pending-merge")
    else candidateKey(namespace, "pending-merge")
  // Phase and candidate namespace are independent identity coordinates. Absence
  // preserves the original unphased continuation wire contract.
  def validPhase(phase: Option[String]): Boolean = phase != null && phase.forall(
    Set("local-main-source", "local-main-local", "local-main-remote"))
  def phaseKey(phase: Option[String], namespace: String, key: String): String =
    phase.fold("")(_ + "-") + candidateKey(namespace, key)
  private given Encoder[RepositorySyncNativeMergeValidation.State] = Encoder.instance(RepositorySyncNativeMergeValidation.stateCodec.encode)
  private given Decoder[RepositorySyncNativeMergeValidation.State] = Decoder.instance(cursor =>
    RepositorySyncNativeMergeValidation.stateCodec.decode(cursor.value).left.map(reason => DecodingFailure(reason, cursor.history)))
  private given publicationEncoder: Encoder[RepositorySyncPublication.State] = RepositorySyncPublication.stateEncoder
  private given publicationDecoder: Decoder[RepositorySyncPublication.State] = RepositorySyncPublication.stateDecoder
  object Payload {
    given Encoder[Payload] = Encoder.instance[Payload](value => Json.obj(
      "stage" -> value.stage.asJson,
      "root" -> value.root.asJson,
      "before" -> value.before.asJson,
      "indexTree" -> value.indexTree.asJson,
      "checkpoint" -> value.checkpoint.asJson,
      "after" -> value.after.asJson,
      "method" -> value.method.asJson,
      "mergeHead" -> value.mergeHead.asJson,
      "validation" -> value.validation.asJson,
      "finalTip" -> value.finalTip.asJson,
      "assessment" -> value.assessment.asJson,
      "repairContext" -> value.repairContext.asJson,
      "continuation" -> value.continuation.asJson,
      "hygiene" -> value.hygiene.asJson,
      "records" -> value.records.asJson,
      "purposes" -> value.purposes.asJson,
      "publication" -> value.publication.asJson,
      "requiredLint" -> value.requiredLint.asJson,
      "reviewInputs" -> value.reviewInputs.asJson,
      "formalFailure" -> value.formalFailure.asJson,
      "purposeContent" -> value.purposeContent.asJson,
      "purposePreparation" -> value.purposePreparation.asJson,
      "purposePreparationIntent" -> value.purposePreparationIntent.asJson,
      "purposeMaterialization" -> value.purposeMaterialization.asJson,
      "repairBudget" -> value.repairBudget.asJson,
      "pushContinuation" -> value.pushContinuation.asJson,
      "pushObservation" -> value.pushObservation.asJson,
      "mergeCheckContinuation" -> value.mergeCheckContinuation.asJson,
      "validationPreparation" -> value.validationPreparation.asJson,
      "purposeTestEvidenceRequirement" -> value.purposeTestEvidenceRequirement.asJson,
      "reviewSupplemental" -> value.reviewSupplemental.asJson,
      "purposeAdditionalTestOnly" -> value.purposeAdditionalTestOnly.asJson,
      "validationExecutionError" -> value.validationExecutionError.asJson,
      "commitFailure" -> value.commitFailure.asJson,
      "formatting" -> value.formatting.asJson,
      "external" -> value.external.asJson
    )).mapJson(_.mapObject(_.filter {
      case ("assessment" | "repairContext" | "continuation" | "hygiene" | "records" | "purposes" | "requiredLint" | "reviewInputs" | "publication" | "formalFailure" | "purposeContent" | "purposePreparation" | "purposePreparationIntent" | "purposeMaterialization" | "repairBudget" | "pushContinuation" | "pushObservation" | "mergeCheckContinuation" | "validationPreparation" | "purposeTestEvidenceRequirement" | "reviewSupplemental" | "purposeAdditionalTestOnly" | "validationExecutionError" | "commitFailure" | "formatting" | "external", value) => !value.isNull
      case _ => true
    }))
    given Decoder[Payload] = Decoder.instance(cursor => for {
      stage <- cursor.get[String]("stage")
      root <- cursor.get[String]("root")
      before <- cursor.get[Git.Observed]("before")
      index <- cursor.get[Option[String]]("indexTree")
      checkpoint <- cursor.get[Option[String]]("checkpoint")
      after <- cursor.get[Option[Git.Observed]]("after")
      method <- cursor.get[Option[String]]("method")
      mergehead <- cursor.get[Option[String]]("mergeHead")
      validation <- cursor.get[Option[RepositorySyncNativeMergeValidation.State]]("validation")
      finaltip <- cursor.get[Option[String]]("finalTip")
      assessment <- cursor.get[Option[RepositorySyncMergeAssessment.Result]]("assessment")
      repaircontext <- cursor.get[Option[RepositorySyncNativeMergeReview.RepairContext]]("repairContext")
      continuation <- cursor.get[Option[RepositorySyncValidationContinuation.Direction]]("continuation")
      hygiene <- cursor.get[Option[CommitHygiene.Record]]("hygiene")
      records <- cursor.get[Option[CompletionRecords.Plan]]("records")
      purposes <- cursor.get[Option[RepositorySyncPurpose.Progress]]("purposes")
      publication <- cursor.get[Option[RepositorySyncPublication.State]]("publication")
      requiredlint <- cursor.get[Option[RepositorySyncRequiredLintContinuation.Direction]]("requiredLint")
      reviewinputs <- cursor.get[Option[RepositorySyncReviewInputContinuation.Direction]]("reviewInputs")
      formalfailure <- cursor.get[Option[RepositorySyncFormalFailureContinuation.Direction]]("formalFailure")
      purposecontent <- cursor.get[Option[RepositorySyncPurposeContentContinuation.Direction]]("purposeContent")
      purposepreparation <- cursor.get[Option[RepositorySyncPurposePreparationContinuation.Direction]]("purposePreparation")
      purposepreparationintent <- cursor.get[Option[RepositorySyncPurposePreparationIntentContinuation.Direction]]("purposePreparationIntent")
      purposematerialization <- cursor.get[Option[RepositorySyncPurposeMaterializationContinuation.Direction]]("purposeMaterialization")
      repairbudget <- cursor.get[Option[RepositorySyncRepairBudgetContinuation.Direction]]("repairBudget")
      pushcontinuation <- cursor.get[Option[RepositorySyncPushContinuation.Direction]]("pushContinuation")
      pushobservation <- cursor.get[Option[RepositorySyncPushContinuation.GitObservation]]("pushObservation")
      mergecheckcontinuation <- cursor.get[Option[RepositorySyncMergeCheckContinuation.Direction]]("mergeCheckContinuation")
      validationpreparation <- cursor.get[Option[RepositorySyncMergeCheckContinuation.PreparationRefusal]]("validationPreparation")
      evidencerequirement <- cursor.get[Option[String]]("purposeTestEvidenceRequirement")
      reviewsupplemental <- GoalPhaseNativeMetadata.optional[RepositorySyncReviewInputContinuation.SupplementalEvidence](cursor, "reviewSupplemental")
      purposeadditionaltestonly <- GoalPhaseNativeMetadata.optional[RepositorySyncPurposeTestOnlyContinuation.Direction](
        cursor, "purposeAdditionalTestOnly")
      executionerror <- GoalPhaseNativeMetadata.optional[ValidationExecutionError](cursor, "validationExecutionError")
      commitfailure <- GoalPhaseNativeMetadata.optional[Json](cursor, "commitFailure")
      _ <- Either.cond(commitfailure.forall(value => stage == "NativeCommitPreparing" &&
        RepositorySyncNativeConvergence.validCommitFailure(value)), (),
        DecodingFailure("Invalid pending Git commit failure", cursor.history))
      formatting <- GoalPhaseNativeMetadata.optional[BoundedWorkRuntime.FormattingProgress](cursor, "formatting")
      external <- GoalPhaseNativeMetadata.optional[RepositorySyncNativeConvergence.ExternalReconciliation](cursor, "external")
      _ <- Either.cond(external.forall(value => stage == "Converged" && RepositorySyncNativeConvergence.validExternal(value) &&
        finaltip.contains(value.observedCommit) && index.contains(value.observedTree)), (),
        DecodingFailure("Invalid external reconciliation evidence", cursor.history))
      _ <- Either.cond(executionerror.forall(e => validExecutionError(e) &&
        Set("IntegrationValidationChecking", "ValidationChecking", "PurposeMaterialized")(stage)), (),
        DecodingFailure("Invalid validation execution error", cursor.history))
      _ <- Either.cond(!cursor.downField("purposeTestEvidenceRequirement").focus.exists(_.isNull) &&
        evidencerequirement.forall(value => value == strictPurposeTestEvidence && stage == "PurposeChecking"), (),
        DecodingFailure("Invalid direct Purpose Test evidence requirement", cursor.history))
      _ <- Either.cond(reviewsupplemental.isEmpty || reviewinputs.exists(_.target.supplemental.nonEmpty), (),
        DecodingFailure("Supplemental review evidence requires its admitted review-input direction", cursor.history))
    } yield Payload(stage = stage, root = root, before = before, indexTree = index, checkpoint = checkpoint,
      after = after, method = method, mergeHead = mergehead, validation = validation, finalTip = finaltip,
      assessment = assessment, repairContext = repaircontext, continuation = continuation, hygiene = hygiene,
      records = records, purposes = purposes, publication = publication, requiredLint = requiredlint,
      reviewInputs = reviewinputs, formalFailure = formalfailure, purposeContent = purposecontent,
      purposePreparation = purposepreparation, purposePreparationIntent = purposepreparationintent,
      purposeMaterialization = purposematerialization, repairBudget = repairbudget, pushContinuation = pushcontinuation,
      pushObservation = pushobservation, mergeCheckContinuation = mergecheckcontinuation,
      validationPreparation = validationpreparation, purposeTestEvidenceRequirement = evidencerequirement,
      reviewSupplemental = reviewsupplemental, purposeAdditionalTestOnly = purposeadditionaltestonly,
      validationExecutionError = executionerror, commitFailure = commitfailure, formatting = formatting, external = external))
  }
  val codec: WorkflowResultJsonV1.PayloadCodec[Payload] = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "RepositorySyncNativeProgressReceipt"
    def encode(value: Payload): Json = Json.obj("schemaVersion" -> Json.fromString(schema), "payload" -> value.asJson)
    def decode(value: Json): Either[String, Payload] = for {
      wire <- Option(value).toRight("Native repository progress is missing")
      version <- wire.hcursor.get[String]("schemaVersion").left.map(_.message)
      _ <- Either.cond(version == schema, (), "Native progress schema differs")
      payload <- wire.hcursor.get[Payload]("payload").left.map(_.message)
      _ <- Either.cond(Vector("formalFailure", "purposeContent", "purposePreparation", "purposePreparationIntent", "purposeMaterialization", "repairBudget", "pushContinuation", "pushObservation", "mergeCheckContinuation", "validationPreparation").forall(name =>
        !wire.hcursor.downField("payload").downField(name).focus.exists(_.isNull)), (), "Continuation provenance cannot be explicitly null")
      _ <- Either.cond(!wire.hcursor.downField("payload").downField("hygiene").focus.exists(_.isNull) &&
        payload.hygiene != null && payload.hygiene.forall(CommitHygiene.valid), (), "Invalid commit hygiene receipt")
    } yield payload
  }

  final class Store private[RepositorySyncNativeProgressStore] (
    val declaration: RepositorySyncManagedFetch.Declaration, val core: ActionCall.Core,
    val original: RepositorySyncManagedFetch.Payload, val context: RepositorySyncManagedFetch.StartContext,
    val identity: String,
    adapter: WorkflowManagedMechanicalTransition[Payload], val storage: WorkflowComponentStorage,
    acknowledgement: String => Consequence[Unit],
    val namespace: String = "",
    val continuation: Option[RepositorySyncValidationContinuation.Direction] = None,
    val pushContinuation: Option[RepositorySyncPushContinuation.Direction] = None) {
    def withCore(selected: ActionCall.Core): Store =
      new Store(declaration, selected, original, context, identity, adapter, storage, acknowledgement,
        namespace, continuation, pushContinuation)
    def withDeclaration(selected: RepositorySyncManagedFetch.Declaration): Store =
      new Store(selected, core, original, context, identity, adapter, storage, acknowledgement,
        namespace, continuation, pushContinuation)
    def scoped(namespace: String, direction: Option[RepositorySyncValidationContinuation.Direction] = None,
      pushDirection: Option[RepositorySyncPushContinuation.Direction] = None): Store =
      new Store(declaration, core, original, context, identity, adapter, storage, acknowledgement, namespace, direction, pushDirection)
    def phase: Option[String] = declaration.hop.map(_.namespace).filter(_.nonEmpty)
    private def phasePrefix: String = phase.fold("")(_ + "-")
    def phaseHistory(current: InstanceRecord): Vector[HistoryEntry] =
      RepositorySyncLocalMain.phaseHistory(current).filter(_.causation.value.startsWith(historyPrefix))
    private def historyPrefix: String = "native-repository:" + identity + ":" + phasePrefix
    def key(key: String): String = if (phasePrefix.nonEmpty && key.startsWith(phasePrefix)) key
      else phasePrefix + candidateKey(namespace, key)
    def reference(key: String): WorkflowMechanicalTransition.Reference =
      WorkflowMechanicalTransition.Reference(identity + ":native-" + this.key(key), "1")
    /** Select the latest actual immutable inventory, including an explicitly
      * superseded inventory. Issuance history alone cannot create a snapshot. */
    def currentPurposeInventoryC(current: InstanceRecord): Consequence[Option[Stage]] = {
      val prefix = historyPrefix
      if (current.identity.value != identity) return invalid("purpose inventory history crosses its instance")
      current.history.reverse.find(entry => entry.currentProgression.contains(ProgressionReference("sync.PurposeInventory")) &&
          entry.causation.value.startsWith(prefix)) match {
        case None => Consequence.success(None)
        case Some(entry) => for {
          value <- loadC(entry.causation.value.stripPrefix(prefix)).flatMap(_.map(Consequence.success)
            .getOrElse(invalid("selected immutable purpose inventory is absent")))
          actual <- RepositorySyncPurposeContentContinuation.prefixC(current, entry.revision.value.toString)
          _ <- if (actual == value.record && value.payload.stage == "PurposeInventory" && value.payload.purposes.exists(p =>
              p.plan.isEmpty && p.candidate.isEmpty && p.commits.isEmpty)) Consequence.unit
            else invalid("selected purpose inventory crosses its native history")
          _ <- value.payload.purposeContent match {
            case None => if (entry.causation.value == prefix + "purpose-inventory") Consequence.unit
              else invalid("a replacement purpose inventory has no admitted provenance")
            case Some(direction) => RepositorySyncPurposeContentContinuation.selectedC(this, value.record).flatMap {
              case Some(saved) if saved.direction == direction && value.record.revision == saved.revision.next &&
                  entry.causation.value == prefix + RepositorySyncPurposeContentContinuation.inventoryKey(direction.target) &&
                  value.payload.purposes.exists(_.request == direction.target.current) => Consequence.unit
              case _ => invalid("fresh purpose inventory has no exact native supersession")
            }
          }
        } yield Some(value)
      }
    }
    /** The current native history selects the actual candidate receipt. A
      * reference is an ordinary progression link, not an unchanged-data seal.
      */
    def currentPurposeC(current: InstanceRecord): Consequence[Option[Stage]] = {
      if (current.identity.value != identity) return invalid("current purpose history crosses its instance")
      if (phaseHistory(current).exists(_.currentProgression.contains(ProgressionReference("sync.PushContinuationAdmitted"))))
        return RepositorySyncPushContinuation.selectedC(scoped(""), current).flatMap {
          case Some(_) => Consequence.success(None)
          case None => invalid("push continuation history has no authenticated native direction")
        }
      if (!RepositorySyncPurposeRuntime.selected(current)) return Consequence.success(None)
      val prefix = historyPrefix
      current.history.reverse.find(entry => entry.currentProgression.exists(p => Set("sync.PurposeChecked", "sync.PurposeRepairRequired", "sync.PendingMergePrepared")(p.value)) &&
        entry.causation.value.startsWith(prefix)) match {
        case None => Consequence.success(None)
        case Some(entry) if entry.currentProgression.contains(ProgressionReference("sync.PendingMergePrepared")) => Consequence.success(None)
        case Some(entry) => loadC(entry.causation.value.substring(prefix.length))
      }
    }
    def currentMergeCandidateC(current: InstanceRecord): Consequence[Candidate] = {
      if (current.identity.value != identity) return invalid("current candidate history crosses its instance")
      // A completed local hop remains in this Session's immutable history,
      // but cannot supply the next hop's candidate, even for an empty namespace.
      val selected = RepositorySyncLocalMain.phaseHistory(current).reverse.find(entry =>
        entry.currentProgression.contains(ProgressionReference("sync.PendingMergePrepared")) && entry.causation.value.startsWith(historyPrefix))
      selected match {
        case None => invalid("actual pending merge history source is absent")
        case Some(entry) =>
          val pattern = (java.util.regex.Pattern.quote(historyPrefix) +
            "((?:repair-|required-lint-|formal-failure-|push-continuation-|merge-check-continuation-)[1-9][0-9]*)-pending-merge").r
          val formatted = (java.util.regex.Pattern.quote(historyPrefix) +
            "(?:((?:repair|push-continuation)-[1-9][0-9]*)-)?format-pending-merge").r
          entry.causation.value match {
            case formatted(rawNamespace) =>
              val selectedNamespace = Option(rawNamespace).getOrElse("")
              scoped("").loadC(candidateKey(selectedNamespace, "format-pending-merge")).flatMap {
                case Some(value) if value.record.revision == entry.revision && value.payload.stage == "PendingMergePrepared" &&
                    value.payload.formatting.exists(p => p.next == p.paths.size && p.pendingPath.isEmpty && value.payload.indexTree.contains(p.index)) =>
                  scoped("").loadC(candidateKey(selectedNamespace, "format-started")).flatMap {
                    case Some(start) if start.payload.stage == "MergeFormatting" &&
                        value.record.history.take(start.record.history.size) == start.record.history &&
                        start.record.history.dropRight(1).lastOption.exists(previous =>
                          previous.currentProgression.contains(ProgressionReference("sync.PendingMergePrepared")) &&
                          previous.causation.value == historyPrefix + candidateKey(selectedNamespace, "pending-merge")) &&
                        start.payload.before == value.payload.before && start.payload.mergeHead == value.payload.mergeHead &&
                        start.payload.root == value.payload.root && start.payload.formatting.exists(p =>
                          value.payload.formatting.exists(v => p.paths == v.paths && p.workspace == v.workspace)) =>
                      currentMergeCandidateC(start.record).flatMap { original =>
                        val unchanged = start.payload.copy(stage = original.pending.payload.stage,
                          formatting = original.pending.payload.formatting) == original.pending.payload &&
                          value.payload.copy(stage = start.payload.stage, indexTree = start.payload.indexTree,
                            after = start.payload.after, validation = start.payload.validation,
                            assessment = start.payload.assessment, formatting = start.payload.formatting) == start.payload
                        if (original.namespace == selectedNamespace && unchanged &&
                            start.record.history.dropRight(1).lastOption.exists(_.revision == original.pending.record.revision))
                          Consequence.success(Candidate(selectedNamespace, value))
                        else invalid("formatted merge crosses its authenticated original candidate")
                      }
                    case _ => invalid("formatted merge candidate has no matching native formatting ancestry")
                  }
                case _ => invalid("formatted merge candidate is absent or incomplete")
              }
            case cause if cause == historyPrefix + "pending-merge" => scoped("").loadC("pending-merge").flatMap {
              case Some(value) if value.payload.stage == "PendingMergePrepared" && value.record.revision == entry.revision &&
                  value.payload.requiredLint.isEmpty => Consequence.success(Candidate("", value))
              case _ => invalid("original pending merge receipt is absent or crossed")
            }
            case pattern(namespace) => scoped("").loadC(candidateKey(namespace, "pending-merge")).flatMap {
              case Some(value) if value.payload.stage == "PendingMergePrepared" && value.record.revision == entry.revision =>
                if (namespace.startsWith("merge-check-continuation-"))
                  RepositorySyncMergeCheckContinuation.authenticateCandidateC(scoped(""), current, value, namespace)
                    .map(_ => Candidate(namespace, value))
                else if (namespace.startsWith("formal-failure-"))
                  RepositorySyncFormalFailureContinuation.authenticateCandidateC(scoped(""), current, value, namespace)
                    .map(_ => Candidate(namespace, value))
                else if (namespace.startsWith("push-continuation-") || value.payload.pushContinuation.nonEmpty)
                  RepositorySyncPushContinuation.authenticateCandidateC(scoped(""), current, value, namespace)
                    .map(_ => Candidate(namespace, value))
                else if (namespace.startsWith("required-lint-"))
                  RepositorySyncRequiredLintContinuation.authenticateCandidateC(this, current, value, namespace)
                    .map(_ => Candidate(namespace, value))
                else if (value.payload.requiredLint.isEmpty) Consequence.success(Candidate(namespace, value))
                else invalid("a changed repair candidate cannot inherit required-lint receipts")
              case _ => invalid("selected repaired candidate receipt is absent or has the wrong stage")
            }
            case _ => invalid("selected repaired candidate reference crosses its instance or is malformed")
          }
      }
    }
    def loadC(key: String): Consequence[Option[Stage]] =
      adapter.loadRetainedC(reference(key))(using core.executionContext).flatMap {
        case None => Consequence.success(None)
        case Some(value) =>
          val p = value.receipt.payload.value
          if (p.root == original.repositoryRoot &&
              (namespace.isEmpty || (p.continuation == continuation && p.pushContinuation == pushContinuation)) &&
              value.receipt.next.identity.value == identity &&
              value.receipt.next.currentProgression.exists(_.value == "sync." + p.stage))
            Consequence.success(Some(Stage(value.receipt.next, p)))
          else invalid("saved stage crosses its original selection or native progression")
      }

    /** Record normal progression through the existing managed transition API. */
    def saveC(key: String, event: String, from: InstanceRecord, payload: Payload): Consequence[Stage] = for {
      _ <- if (from.currentProgression.exists(p => domain.statemachine.RepositorySyncBoundaryLifecycle.permits(
        p.value.stripPrefix("sync."), event, payload.stage))) Consequence.unit
        else invalid("native transition is not declared by CML")
      entry = HistoryEntry(HistorySequence(from.history.size.toLong + 1), from.revision.next, Lifecycle.Active,
        Some(ProgressionReference("sync." + payload.stage)), from.correlation,
        CausationReference("native-repository:" + identity + ":" + this.key(key)),
        from.derivedCompositeOccurrence, from.committedPredecessor, None)
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, reference(key),
        from, from.revision, entry, TypedValue(codec.typeIdentity, payload.copy(
          continuation = continuation.orElse(payload.continuation),
          pushContinuation = pushContinuation.orElse(payload.pushContinuation)))),
        ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
    } yield Stage(saved.receipt.next, saved.receipt.payload.value)

    /** Mechanical preparation accepts Active entries only. Close its actual
      * saved Converged result through the authoritative native instance API.
      */
    def closeC(prepared: Stage): Consequence[InstanceRecord] = for {
      _ <- if (prepared.payload.stage == "Converged" &&
          prepared.record.currentProgression.contains(ProgressionReference("sync.Converged"))) Consequence.unit
        else invalid("native closure has no actual saved convergence")
      entry = HistoryEntry(HistorySequence(prepared.record.history.size.toLong + 1), prepared.record.revision.next,
        Lifecycle.Completed, None, prepared.record.correlation,
        CausationReference("native-repository-completed:" + identity),
        prepared.record.derivedCompositeOccurrence, prepared.record.committedPredecessor, None)
      instances <- storage.bindInstancesC()(using core.executionContext)
      completed <- instances.appendC(prepared.record.identity, prepared.record.revision, entry)(using core.executionContext)
    } yield completed

    def payload(stage: String, before: Git.Observed): Payload =
      Payload(stage, original.repositoryRoot, before, continuation = continuation, pushContinuation = pushContinuation)
    def scopeC(actual: Git.Observed): Consequence[Unit] = Git.rootC(core).flatMap(root =>
      if (root == original.repositoryRoot && actual.branch == context.localBranch) Consequence.unit
      else invalid("actual root/branch crosses the original host mapping"))
    def acknowledgeC(stage: String): Consequence[Unit] = acknowledgement(stage) match {
      case Consequence.Success(_) => Consequence.unit
      case _ => uncertain("native " + stage + " acknowledgement interrupted; observe on a later call")
    }
  }
  def bindC(session: RepositorySyncManagedFetch.Session, declaration: RepositorySyncManagedFetch.Declaration,
    core: ActionCall.Core, acknowledgement: String => Consequence[Unit]): Consequence[Store] =
    session.storage.bindMechanicalC(RepositorySyncManagedFetch.advanceOperation, codec).map(adapter =>
      new Store(declaration, core, session.started.receipt.payload.value.copy(repositoryRoot =
        declaration.hop.fold(session.started.receipt.payload.value.repositoryRoot)(_ => declaration.target.root.toString)), session.context,
        session.started.receipt.next.identity.value, adapter, session.storage, acknowledgement))
  /** Consume the actual paired committed revision in the current native record;
    * never regenerate or append a historical completion.
    */
  def completionNextC(current: InstanceRecord, revision: InstanceRevision,
    reference: ContextReference, stage: String): Consequence[InstanceRecord] =
    current.history.find(_.revision == revision) match {
      case Some(entry) if entry.currentProgression.contains(ProgressionReference("sync." + stage)) &&
          entry.causation.value == reference.identity && entry.suspension.isEmpty =>
        Consequence.success(current.copy(revision = entry.revision, lifecycle = entry.lifecycle,
          currentProgression = entry.currentProgression, correlation = entry.correlation, causation = entry.causation,
          derivedCompositeOccurrence = entry.derivedCompositeOccurrence, committedPredecessor = entry.committedPredecessor,
          suspension = entry.suspension, history = current.history.takeWhile(_.revision.value <= entry.revision.value)))
      case _ => invalid("paired completion has no actual committed native entry")
    }
  def invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("RepositorySync native progression " + reason)
  def uncertain[A](reason: String): Consequence[A] =
    DataStoreConditionalTransitionFailure.transactionIndeterminate("RepositorySync native progression " + reason)
}
