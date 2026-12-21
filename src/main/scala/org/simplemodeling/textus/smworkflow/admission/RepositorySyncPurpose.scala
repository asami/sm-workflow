package org.simplemodeling.textus.smworkflow.admission

import io.circe.{ACursor, Decoder, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.cncf.workspace.{FileTarget, WorkspaceId, WorkspaceFilePath}
import org.goldenport.cncf.workflow.*
import org.goldenport.configuration.ConfigurationValue
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncNativeProgressStore as N
import WorkflowManagedProcessExecution as E

/** Purpose proposals consume genuine work records and native content facts.
  * Neither grouping nor an old record establishes candidate acceptance.
  * @since   Oct. 28, 2026
  *  version Nov. 29, 2026
  * @version Dec.  2, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object RepositorySyncPurpose {
  final case class Source(kind: String, identity: String, revision: String, repositoryIdentity: Option[String] = None)
  final case class SourceRecord(source: Source, status: String, payload: Json)
  final case class Slot(workspace: String, checks: Vector[RepositorySyncNativeMergeValidation.Check],
    actionPolicy: GoalPhaseStepAssessment.Policy, checkWorkspaces: Map[String, String] = Map.empty,
    repositoryIdentity: Option[String] = None)
  given Encoder[Slot] = io.circe.generic.semiauto.deriveEncoder[Slot].mapJson(_.mapObject(_.filter {
    case ("repositoryIdentity", value) => !value.isNull
    case _ => true
  }))
  given Decoder[Slot] = Decoder.instance { cursor =>
    val normalized = cursor.value.mapObject(fields =>
      if (fields("checkWorkspaces").isEmpty) fields.add("checkWorkspaces", Json.obj()) else fields)
    io.circe.generic.semiauto.deriveDecoder[Slot].decodeJson(normalized)
  }
  final case class Policy(slots: Vector[Slot], sources: Vector[Source])
  /** The host selection is retained with the purpose attempt, not installed as
    * a component-wide slot.  The identity contains logical workspace names;
    * it does not itself convey permission to use them. */
  final case class SessionWorkspace(component: String, source: String, parent: String,
    alias: String, session: String, candidate: String, slot: Slot,
    materialization: Option[RepositorySyncSessionWorkspaceReceipt.Result] = None,
    materialCandidate: Option[Candidate] = None,
    root: Option[RepositorySyncSessionWorkspaceReceipt.Result] = None,
    head: Option[RepositorySyncSessionWorkspaceReceipt.Result] = None,
    observedMaterialization: Option[RepositorySyncSessionWorkspaceReceipt.Observation] = None) {
    def hasCandidateEvidence(value: Candidate): Boolean =
      (materialCandidate.contains(value) && root.nonEmpty) ||
        observedMaterialization.exists(o => o.commit == value.commit && o.tree == value.tree)
  }
  private given Encoder[SessionWorkspace] = io.circe.generic.semiauto.deriveEncoder[SessionWorkspace].mapJson(
    _.mapObject(_.filter { case (name, value) => name != "observedMaterialization" || !value.isNull }))
  private given Decoder[SessionWorkspace] = Decoder.instance { cursor =>
    if (cursor.downField("observedMaterialization").focus.exists(_.isNull))
      Left(io.circe.DecodingFailure("Purpose materialization observation cannot be explicitly null", cursor.history))
    else io.circe.generic.semiauto.deriveDecoder[SessionWorkspace].tryDecode(cursor)
  }
  private def validSessionWorkspace(value: SessionWorkspace): Boolean =
    value != null && value.slot != null && value.materialization != null && value.materialCandidate != null &&
      value.materialization.isDefined == value.materialCandidate.isDefined && value.root != null && value.head != null &&
      value.root.isEmpty == value.head.isEmpty && (value.root.isEmpty || value.materialization.nonEmpty) &&
      value.observedMaterialization != null &&
      value.observedMaterialization.forall(o => value.materialization.isEmpty && value.root.isEmpty &&
        RepositorySyncSessionWorkspaceReceipt.validObservation(o)) &&
      value.alias == value.slot.workspace &&
      org.goldenport.cncf.workspace.SessionCandidateWorkspaceReference.fromRecordC(
        org.goldenport.cncf.workspace.SessionCandidateWorkspaceRecord(value.component, value.source,
          value.parent, value.alias, value.session, value.candidate)).isSuccess &&
      validatePolicyC(Policy(Vector(value.slot), Vector.empty)).isSuccess
  final case class File(path: String, indexCode: String, worktreeCode: String,
    original: Option[String], indexed: Option[String], worktree: Option[String], unexamined: Option[String])
  final case class Request(repository: String, root: String, branch: String, parent: String, indexTree: String,
    files: Vector[File], records: Vector[SourceRecord])
  given source_encoder: Encoder[Source] = io.circe.generic.semiauto.deriveEncoder[Source].mapJson(_.mapObject(_.filter {
    case ("repositoryIdentity", value) => !value.isNull
    case _ => true
  }))
  given source_decoder: Decoder[Source] = io.circe.generic.semiauto.deriveDecoder[Source]
  given source_record_encoder: Encoder[SourceRecord] = io.circe.generic.semiauto.deriveEncoder[SourceRecord]
  given source_record_decoder: Decoder[SourceRecord] = io.circe.generic.semiauto.deriveDecoder[SourceRecord]
  given file_encoder: Encoder[File] = io.circe.generic.semiauto.deriveEncoder[File]
  given file_decoder: Decoder[File] = io.circe.generic.semiauto.deriveDecoder[File]
  given request_encoder: Encoder[Request] = io.circe.generic.semiauto.deriveEncoder[Request]
  given request_decoder: Decoder[Request] = io.circe.generic.semiauto.deriveDecoder[Request]
  final case class Content(path: String, text: Option[String])
  given content_encoder: Encoder[Content] = io.circe.generic.semiauto.deriveEncoder[Content]
  given content_decoder: Decoder[Content] = io.circe.generic.semiauto.deriveDecoder[Content]
  final case class OwnershipGroup(identity: String, content: Vector[Content])
  final case class OwnershipContinuation(groups: Vector[OwnershipGroup], rationale: String)
  object OwnershipContinuation {
    given Encoder[OwnershipContinuation] = Encoder.instance(value =>
      RepositorySyncPurposeContentContinuation.canonical(io.circe.generic.semiauto.deriveEncoder[OwnershipContinuation].apply(value)))
    private def _raw: Decoder[OwnershipContinuation] = io.circe.generic.semiauto.deriveDecoder
    given Decoder[OwnershipContinuation] = Decoder.instance(cursor => _raw(cursor).flatMap(value =>
      if (RepositorySyncPurposeOwnership.valid(value) && value.asJson == cursor.value) Right(value)
      else Left(io.circe.DecodingFailure("Purpose ownership requires exact groups, present ordinary text and causal rationale", cursor.history))))
  }
  final case class Group(identity: String, purpose: String, message: String, dependencies: Vector[String],
    content: Vector[Content], inseparable: Vector[String], rationale: String)
  final case class Result(decision: String, rationale: String, groups: Vector[Group], excludedPaths: Vector[String])
  final case class Candidate(parent: String, index: String, commit: String, tree: String, projectedIndex: String,
    changes: Vector[Content], expected: Vector[Content], message: String, baselineTree: Option[String] = None,
    worktreeBefore: Option[String] = None, worktreeAfter: Option[String] = None,
    worktreeProjection: Option[Vector[Content]] = None,
    priorCandidate: Option[Candidate] = None)
  private lazy val _candidate_encoder = io.circe.generic.semiauto.deriveEncoder[Candidate]
  private lazy val _candidate_decoder = io.circe.generic.semiauto.deriveDecoder[Candidate]
  given candidate_encoder: Encoder[Candidate] = Encoder.instance(value => _candidate_encoder(value).mapObject(_.filter {
    case ("worktreeProjection" | "priorCandidate", value) => !value.isNull
    case _ => true
  }))
  given candidate_decoder: Decoder[Candidate] = Decoder.instance(cursor =>
    if (cursor.downField("priorCandidate").focus.exists(_.isNull))
      Left(io.circe.DecodingFailure("Purpose prior candidate cannot be explicitly null", cursor.history))
    else _candidate_decoder(cursor))
  final case class BatchAdmission(check: Option[RepositorySyncNativeMergeValidation.Check] = None,
    receipt: Option[RepositorySyncNativeMergeValidation.Receipt] = None, rejection: Option[String] = None)
  object BatchAdmission {
    given Encoder[BatchAdmission] = io.circe.generic.semiauto.deriveEncoder
    given Decoder[BatchAdmission] = io.circe.generic.semiauto.deriveDecoder
  }
  final case class Progress(request: Request, plan: Option[Result] = None, cursor: Int = 0, attempt: Int = 0, slotCursor: Int = 0, baselineTree: Option[String] = None,
    candidate: Option[Candidate] = None, receipts: Vector[RepositorySyncNativeMergeValidation.Receipt] = Vector.empty,
    assessment: Option[GoalPhaseStepAssessment.Result] = None, commits: Vector[String] = Vector.empty,
    selection: Option[RepositorySyncProgramImpact.Selection] = None, review: Option[org.goldenport.cncf.workflow.ContextReference] = None, reusable: Vector[RepositorySyncNativeMergeValidation.Receipt] = Vector.empty, effects: Vector[Json] = Vector.empty,
    hostContinuation: Option[RepositorySyncFormalFailureContinuation.Direction] = None,
    ownership: Option[OwnershipContinuation] = None, projectedWorktree: Option[Vector[Content]] = None,
    preparationNamespace: Option[String] = None, sessionWorkspace: Option[SessionWorkspace] = None,
    ordinaryGroups: Map[String, RepositorySyncProgramImpact.Group] = Map.empty,
    managedWorkspace: Option[RepositorySyncPurposeWorkspace.Binding] = None,
    interruption: Option[RepositorySyncPurposeTestInterruption.Direction] = None,
    batchAdmission: Option[BatchAdmission] = None,
    sbtIntent: Option[WorkflowSbtCompletion.Intent] = None)

  /** Immutable failed progress and the original repository observation. The
    * virtual candidate tree deliberately differs from the original index. */
  final case class RepairSnapshot(progress: Progress, actual: RepositorySyncManagedGitObservation.Native, indexTree: String)
  object RepairSnapshot {
    given Encoder[RepairSnapshot] = Encoder.instance(value => Json.obj(
      "progress" -> repairProgressJson(value.progress),
      "actual" -> RepositorySyncPurposeContentContinuation.canonical(value.actual.asJson),
      "indexTree" -> value.indexTree.asJson))
    private def _raw: Decoder[RepairSnapshot] = io.circe.generic.semiauto.deriveDecoder
    given Decoder[RepairSnapshot] = Decoder.instance(c => _raw(c).flatMap(value =>
      if (value.asJson == c.value) Right(value)
      else Left(io.circe.DecodingFailure("Purpose repair snapshot requires exact canonical progress and repository facts", c.history))))
  }
  private[admission] def repairProgressJson(value: Progress): Json = {
    val wire = RepositorySyncPurposeContentContinuation.canonical(value.asJson).mapObject(
      _.add("request", RepositorySyncPurposeContentContinuation.requestJson(value.request)).add("effects", value.effects.asJson))
    value.hostContinuation.fold(wire)(direction => wire.mapObject(_.add("hostContinuation", direction.asJson)))
  }
  // Only these root Target paths carry repair progress. Keep the complete
  // progress opaque across public Record naming conversion, including payloads,
  // effects and prior host continuations.
  private val _repair_progress_paths = Vector(Vector("purpose", "progress"),
    Vector("inventory", "purpose", "snapshot", "progress"))
  private[admission] def repairPublicJson(value: Json): Json =
    _repair_progress_paths.foldLeft(value) { (current, path) =>
      val cursor = path.foldLeft(current.hcursor: ACursor)((nested, field) => nested.downField(field))
      cursor.focus.filter(_.isObject).fold(current)(progress =>
        cursor.withFocus(_ => Json.fromString(progress.noSpaces)).top.getOrElse(current))
    }
  private[admission] def restoreRepairJson(value: Json): Either[String, Json] =
    _repair_progress_paths.foldLeft[Either[String, Json]](Right(value)) { (prior, path) => prior.flatMap { current =>
      val cursor = path.foldLeft(current.hcursor: ACursor)((nested, field) => nested.downField(field))
      cursor.focus.flatMap(_.asString).fold[Either[String, Json]](Right(current)) { text => for {
        parsed <- io.circe.parser.parse(text).left.map(_.message)
        progress <- Either.cond(parsed.isObject, parsed, "Purpose repair progress text must restore an object")
      } yield cursor.withFocus(_ => progress).top.getOrElse(current) }
    } }

  private final class Codec[A: Encoder: Decoder](val typeIdentity: String) extends WorkflowResultJsonV1.PayloadCodec[A] {
    def encode(value: A): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.repository-purpose.v1"), "payload" -> value.asJson)
    def decode(value: Json): Either[String, A] = for {
      version <- value.hcursor.get[String]("schemaVersion").left.map(_.message)
      _ <- Either.cond(version == "sm-workflow.repository-purpose.v1", (), "Purpose payload schema differs")
      result <- value.hcursor.get[A]("payload").left.map(_.message)
    } yield result
  }
  val inputCodec: WorkflowResultJsonV1.PayloadCodec[Request] = new Codec("RepositorySyncPurposeRequest")
  val resultCodec: WorkflowResultJsonV1.PayloadCodec[Result] = new Codec("RepositorySyncPurposeResult")
  given Encoder[Progress] = Encoder.instance[Progress](value => Json.obj(
    "request" -> value.request.asJson,
    "plan" -> value.plan.asJson,
    "cursor" -> value.cursor.asJson,
    "attempt" -> value.attempt.asJson,
    "slotCursor" -> value.slotCursor.asJson,
    "baselineTree" -> value.baselineTree.asJson,
    "candidate" -> value.candidate.asJson,
    "receipts" -> value.receipts.asJson,
    "assessment" -> value.assessment.asJson,
    "commits" -> value.commits.asJson,
    "selection" -> value.selection.asJson,
    "review" -> value.review.asJson,
    "reusable" -> value.reusable.asJson,
    "effects" -> value.effects.asJson,
    "hostContinuation" -> value.hostContinuation.asJson,
    "ownership" -> value.ownership.asJson,
    "projectedWorktree" -> value.projectedWorktree.asJson,
    "preparationNamespace" -> value.preparationNamespace.asJson,
    "sessionWorkspace" -> value.sessionWorkspace.asJson,
    "ordinaryGroups" -> value.ordinaryGroups.asJson,
    "managedWorkspace" -> value.managedWorkspace.asJson,
    "interruption" -> value.interruption.asJson,
    "batchAdmission" -> value.batchAdmission.asJson,
    "sbtIntent" -> value.sbtIntent.asJson)).mapJson(_.mapObject(_.filter {
    case ("hostContinuation" | "ownership" | "projectedWorktree" | "preparationNamespace" | "sessionWorkspace" | "managedWorkspace" | "interruption" | "batchAdmission" | "sbtIntent", value) => !value.isNull
    case ("ordinaryGroups", value) => value != Json.obj()
    case _ => true
  }))
  private val _progress_decoder: Decoder[Progress] = Decoder.instance(cursor => for {
    request <- cursor.get[Request]("request")
    plan <- cursor.get[Option[Result]]("plan")
    position <- cursor.get[Int]("cursor")
    attempt <- cursor.get[Int]("attempt")
    slotCursor <- cursor.get[Int]("slotCursor")
    baselineTree <- cursor.get[Option[String]]("baselineTree")
    candidate <- cursor.get[Option[Candidate]]("candidate")
    receipts <- cursor.get[Vector[RepositorySyncNativeMergeValidation.Receipt]]("receipts")
    assessment <- cursor.get[Option[GoalPhaseStepAssessment.Result]]("assessment")
    commits <- cursor.get[Vector[String]]("commits")
    selection <- cursor.get[Option[RepositorySyncProgramImpact.Selection]]("selection")
    review <- cursor.get[Option[org.goldenport.cncf.workflow.ContextReference]]("review")
    reusable <- cursor.get[Vector[RepositorySyncNativeMergeValidation.Receipt]]("reusable")
    effects <- cursor.get[Vector[Json]]("effects")
    hostContinuation <- cursor.get[Option[RepositorySyncFormalFailureContinuation.Direction]]("hostContinuation")
    ownership <- cursor.get[Option[OwnershipContinuation]]("ownership")
    projectedWorktree <- cursor.get[Option[Vector[Content]]]("projectedWorktree")
    preparationNamespace <- cursor.get[Option[String]]("preparationNamespace")
    sessionWorkspace <- cursor.get[Option[SessionWorkspace]]("sessionWorkspace")
    ordinaryGroups <- cursor.get[Map[String, RepositorySyncProgramImpact.Group]]("ordinaryGroups")
    managedWorkspace <- cursor.get[Option[RepositorySyncPurposeWorkspace.Binding]]("managedWorkspace")
    interruption <- cursor.get[Option[RepositorySyncPurposeTestInterruption.Direction]]("interruption")
    batchAdmission <- cursor.get[Option[BatchAdmission]]("batchAdmission")
    sbtIntent <- cursor.get[Option[WorkflowSbtCompletion.Intent]]("sbtIntent")
  } yield Progress(request, plan, position, attempt, slotCursor, baselineTree, candidate, receipts, assessment, commits, selection, review, reusable, effects, hostContinuation, ownership, projectedWorktree, preparationNamespace, sessionWorkspace, ordinaryGroups, managedWorkspace, interruption, batchAdmission, sbtIntent))
  given Decoder[Progress] = Decoder.instance(cursor =>
    if (Vector("hostContinuation", "ownership", "projectedWorktree", "preparationNamespace", "sessionWorkspace",
        "managedWorkspace", "interruption", "batchAdmission").exists(name => cursor.downField(name).focus.exists(_.isNull)))
      Left(io.circe.DecodingFailure("Purpose optional continuation/projection cannot be explicitly null", cursor.history))
    else _progress_decoder.decodeJson(if (cursor.downField("ordinaryGroups").focus.isEmpty)
      cursor.value.mapObject(_.add("ordinaryGroups", Json.obj())) else cursor.value).flatMap(value =>
      if (RepositorySyncPurposeOwnership.validProgress(value) && value.sessionWorkspace != null &&
          value.sessionWorkspace.forall(w => validSessionWorkspace(w) && w.observedMaterialization.forall(observed =>
            value.candidate.exists(candidate => candidate.commit == observed.commit && candidate.tree == observed.tree))) &&
          value.managedWorkspace != null &&
          !(value.sessionWorkspace.nonEmpty && value.managedWorkspace.nonEmpty) && value.ordinaryGroups != null &&
          value.ordinaryGroups.forall((identity, group) => identity != null && identity.nonEmpty && group != null && group.valid) &&
          value.interruption.forall(RepositorySyncPurposeTestInterruption.matchesProgress(value, _))) Right(value)
      else Left(io.circe.DecodingFailure("Purpose ownership or expected worktree projection crosses original provenance", cursor.history))))

  val declaration: ComponentParameterKey[Policy] = ComponentParameterKey.optional("sm-workflow.repository-sync.dirty-purposes",
    ComponentParameterDecoder {
      case ConfigurationValue.StringValue(raw) => io.circe.parser.parse(raw).fold(
        _ => Consequence.configurationInvalid("Dirty purpose configuration is not JSON"), _decode_policy_c)
      case value: ConfigurationValue.ObjectValue => _decode_policy_c(_configuration_json(value))
      case _ => Consequence.configurationInvalid("Dirty purpose configuration requires an object")
    })
  def resolveC(parameters: ComponentInitializationParameters): Consequence[Option[Policy]] = parameters.resolve(declaration).map(_.value)
  private[admission] def withoutFixCheck(policy: Policy): Policy = policy.copy(slots = policy.slots.map { slot =>
    val checks = slot.checks.filterNot(_.kind == WorkflowSbtValidation.Kind.FixCheck)
    slot.copy(checks = checks, actionPolicy = slot.actionPolicy.copy(scalaLint = "off"),
      checkWorkspaces = slot.checkWorkspaces.filter((identity, _) => checks.exists(_.identity == identity)))
  })
  def slots(policy: Option[Policy], repository: String): Vector[Slot] =
    policy.toVector.flatMap(_.slots).filter(_.repositoryIdentity.forall(_ == repository))
  def slot(policy: Option[Policy], repository: String, progress: Progress): Option[Slot] =
    progress.sessionWorkspace.map(_.slot).orElse(progress.managedWorkspace.map(_.slot))
      .orElse(slots(policy, repository).lift(progress.slotCursor))
  // Historical callers continue to resolve the same retained binding. New
  // allocation is owned by the Session route, never by this compatibility name.
  def selectedSlot(policy: Option[Policy], repository: String, progress: Progress): Option[Slot] =
    slot(policy, repository, progress)
  private def _decode_policy_c(json: Json): Consequence[Policy] = json.as[Policy].fold(
    _ => Consequence.configurationInvalid("Dirty purpose policy is incomplete"), value => validatePolicyC(value).map(_ => value))
  def validatePolicyC(value: Policy): Consequence[Unit] = {
    val valid = value != null && value.slots != null && value.slots.size <= 16 && value.sources != null && value.sources.size <= 32 &&
      value.sources.distinct == value.sources && value.sources.forall(source => source != null &&
        Set("Task", "Step", "Finding", "Journal")(source.kind) && _text(source.identity) && _text(source.revision) &&
        source.repositoryIdentity != null && source.repositoryIdentity.forall(_text)) &&
      value.slots.forall(slot => slot != null && org.goldenport.cncf.workspace.WorkspaceId.parseC(slot.workspace).isSuccess &&
        slot.checks != null && slot.checks.map(_.identity).distinct.size == slot.checks.size &&
        slot.actionPolicy != null && GoalPhaseStepAssessment.validatePurposePolicyC(slot.actionPolicy).isSuccess &&
        slot.repositoryIdentity != null && slot.repositoryIdentity.forall(_text) &&
        slot.checkWorkspaces != null && slot.checkWorkspaces.keys.forall(id => slot.checks.exists(_.identity == id)) &&
        slot.checkWorkspaces.values.forall(value => WorkspaceId.parseC(value).isSuccess)) && value.slots.map(_.workspace).distinct.size == value.slots.size
    if (valid) Consequence.unit else Consequence.configurationInvalid("Dirty purpose policy has invalid sources or fixed candidate slots")
  }

  def captureC(store: N.Store, observed: RepositorySyncManagedGitObservation.Observed): Consequence[Request] = for {
    _ <- store.scopeC(observed)
    _ <- if (observed.dirty.nonEmpty && observed.dirty.size <= 256 && observed.dirty.forall(_.renamedFrom.isEmpty)) Consequence.unit
      else N.invalid("dirty purpose inventory requires finite literal non-rename paths; existing work is preserved")
    index <- RepositorySyncManagedGitObservation.indexTreeC(store.core)
    parent <- GitObjectId.parseC(observed.head)
    tree <- GitObjectId.parseC(index)
    id <- GitSelectionId.parseC("purpose-inventory")
    paths <- observed.dirty.foldLeft(Consequence.success(Vector.empty[GitPath]))((prior, entry) => for {
      current <- prior; path <- GitPath.parseC(entry.path)
    } yield current :+ path)
    selection = GitSelectionParameters(id, paths)
    originals <- E.executePurposeC(store.core, GitOperation.TreeEntries(parent, id), selection).flatMap(_.valueC)
    indexed <- E.executePurposeC(store.core, GitOperation.TreeEntries(tree, id), selection).flatMap(_.valueC)
    files <- observed.dirty.zipWithIndex.foldLeft(Consequence.success(Vector.empty[File])) { case (prior, (entry, ordinal)) => for {
      values <- prior
      original <- _blob_c(store, originals(ordinal).entry)
      staged <- _blob_c(store, indexed(ordinal).entry)
      worktree <- _worktree_c(store, entry.path)
    } yield values :+ File(entry.path, entry.index.toString, entry.worktree.toString,
      original._1, staged._1, worktree._1, original._2.orElse(staged._2).orElse(worktree._2)) }
    records <- _records_c(store)
  } yield Request(store.context.repositoryIdentity, store.original.repositoryRoot, observed.branch, observed.head, index, files, records)

  private def _worktree_c(store: N.Store, name: String): Consequence[(Option[String], Option[String])] = for {
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository"))
    path <- WorkspaceFilePath.parseC(name)
    actual <- WorkflowFileExecution.readTextC(store.core, FileTarget(workspace), path)
  } yield actual.text -> (if (actual.text.exists(text => text.contains('\u0000') || !UTF_8.newEncoder().canEncode(text)))
    Some("nonordinary worktree text remains unexamined") else None)

  private def _blob_c(store: N.Store, value: Option[GitRegularTreeEntry]): Consequence[(Option[String], Option[String])] = value match {
    case None => Consequence.success(None -> None)
    case Some(entry) => E.executeGitC(store.core, GitOperation.BlobContent(entry.blob)).flatMap(_.valueC).map { blob =>
      blob.text -> (if (blob.text.isEmpty) Some("binary or unavailable native blob remains unexamined") else None) }
  }

  def admitC(request: Request, result: Result): Consequence[Unit] = {
    val files = request.files.map(_.path).toSet
    val valid = result != null && _text(result.rationale) && result.groups != null && result.excludedPaths != null &&
      result.excludedPaths.distinct == result.excludedPaths && result.excludedPaths.forall(files) &&
      ((result.decision == "decision-needed" && result.groups.isEmpty) || (result.decision == "resolved" &&
        result.groups.nonEmpty && result.groups.size <= 16 && result.groups.map(_.identity).distinct.size == result.groups.size &&
        result.groups.forall(group => group != null && group.identity.matches("[a-z][a-z0-9-]{0,63}") &&
          _text(group.purpose) && _text(group.rationale) && _text(group.message) && group.message == group.message.trim &&
          group.dependencies != null && group.dependencies.distinct == group.dependencies &&
          group.content != null && group.content.nonEmpty && group.content.size <= 256 &&
          group.content.map(_.path).distinct == group.content.map(_.path) && group.content.forall(content => content != null &&
            files(content.path) && content.text != null &&
            content.text.forall(text => text != null && !text.contains('\u0000') && UTF_8.newEncoder().canEncode(text)) &&
            request.files.find(_.path == content.path).exists(file => file.unexamined.isEmpty ||
              (file.unexamined.contains("binary or oversized worktree text remains unexamined") &&
                file.worktree.exists(text => text != null && !text.contains('\u0000') && UTF_8.newEncoder().canEncode(text)) &&
                Vector(file.original, file.indexed).forall(_.forall(text =>
                  text != null && !text.contains('\u0000') && UTF_8.newEncoder().canEncode(text)))))) &&
          group.inseparable != null && group.inseparable.distinct == group.inseparable &&
          (group.inseparable.isEmpty || (group.inseparable.size >= 2 && group.rationale.trim.nonEmpty))) &&
        result.groups.zipWithIndex.forall { case (group, index) => group.dependencies.forall(id =>
          result.groups.take(index).exists(_.identity == id)) } &&
        (result.groups.flatMap(_.content.map(_.path)).toSet ++ result.excludedPaths.toSet) == files))
    if (valid) Consequence.unit else N.invalid("purpose grouping must cover actual inventory or explicit exclusions with ordered dependencies and supported content; no authority is supplied")
  }

  def fromPublicC(value: V.RepositorySyncPurposeResult): Consequence[Result] = for {
    groups <- value.groups.foldLeft(Consequence.success(Vector.empty[Group])) { (prior, record) => for {
      values <- prior
      text <- record.toJsonStringC
      json <- io.circe.parser.parse(text).fold(error => N.invalid(error.message), Consequence.success)
      normalized <- GoalPhasePlanRevision.normalizeJsonC(json)
      group <- normalized.as[Group].fold(error => N.invalid(error.message), Consequence.success)
    } yield values :+ group }
  } yield Result(value.decision, value.rationale, groups, value.excludedPaths)

  def requestC(request: GitPurposeRequest, priorCandidate: Option[Candidate], message: String): Consequence[GitPurposeRequest] =
    priorCandidate match {
      case None => Consequence.success(request)
      case Some(prior) => for {
        candidate <- producerC(prior)
        _ <- if (candidate.request.parent == request.parent && candidate.request.index == request.index &&
            request.baselineTree.contains(candidate.tree) && candidate.message == message &&
            candidate.worktreeBefore.nonEmpty && candidate.worktreeAfter.nonEmpty &&
            candidate.request.changes.forall(old => request.changes.exists(current =>
              current.path == old.path && current.expectedWorktree == old.expectedWorktree))) Consequence.unit
          else N.invalid("Purpose prior candidate crosses the exact source, worktree inputs or repair baseline")
      } yield GitPurposeRepairRequest(request, candidate)
    }

  def producerC(candidate: Candidate): Consequence[GitPurposeCandidate] = for {
    _ <- if (candidate.worktreeProjection != null && candidate.worktreeProjection.forall(values =>
        candidate.baselineTree.nonEmpty && values != null && values.forall(_ != null) && values.map(_.path).distinct.size == values.size &&
        values.forall(content => candidate.changes.exists(_.path == content.path) &&
          content.text != null && content.text.forall(RepositorySyncPurposeOwnership.ordinary)))) Consequence.unit
      else N.invalid("purpose candidate explicit worktree projection is absent, crossed or malformed")
    parent <- GitObjectId.parseC(candidate.parent); index <- GitObjectId.parseC(candidate.index)
    commit <- GitObjectId.parseC(candidate.commit); tree <- GitObjectId.parseC(candidate.tree)
    projected <- GitObjectId.parseC(candidate.projectedIndex)
    changes <- candidate.changes.foldLeft(Consequence.success(Vector.empty[GitPurposeChange]))((prior, content) => for {
      values <- prior; path <- GitPath.parseC(content.path)
      expected <- candidate.expected.find(_.path == content.path).map(Consequence.success).getOrElse(N.invalid("purpose candidate lacks its actual expected content"))
    } yield values :+ GitPurposeChange(path, expected.text, content.text,
      candidate.worktreeProjection.toVector.flatten.find(_.path == content.path).map(value => GitPurposeWorktreeProjection(value.text))))
    baseline <- candidate.baselineTree.fold(Consequence.success(Option.empty[GitObjectId]))(value => GitObjectId.parseC(value).map(Some(_)))
    before <- candidate.worktreeBefore.fold(Consequence.success(Option.empty[GitObjectId]))(value => GitObjectId.parseC(value).map(Some(_)))
    after <- candidate.worktreeAfter.fold(Consequence.success(Option.empty[GitObjectId]))(value => GitObjectId.parseC(value).map(Some(_)))
    request <- requestC(GitPurposeRequest(parent, index, changes, baseline), candidate.priorCandidate, candidate.message)
  } yield GitPurposeCandidate(request, commit, tree, projected, candidate.message, before, after)

  private def _records_c(store: N.Store): Consequence[Vector[SourceRecord]] =
    store.declaration.purposePolicy.toVector.flatMap(_.sources).filter(_.repositoryIdentity.forall(_ == store.context.repositoryIdentity))
      .foldLeft(Consequence.success(Vector.empty[SourceRecord])) { (prior, source) => for {
      values <- prior
      definition <- RepositorySyncDefinitionBinding.bindC
      storage <- RepositorySyncManagedFetch.bindC(store.declaration, definition, store.core)
      loaded <- source.kind match {
        case "Step" => for {
          starts <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
          actual <- starts.loadRetainedC(WorkflowMechanicalTransition.Reference(source.identity, source.revision))(using store.core.executionContext)
          record <- actual.map(Consequence.success).getOrElse(N.invalid("purpose Step source is absent"))
          payload = record.receipt.payload.value
          _ <- if (payload.root == store.original.repositoryRoot && payload.branch == store.context.localBranch &&
            payload.participantIdentity == store.context.participantIdentity) Consequence.unit else N.invalid("purpose Step source crosses repository/branch/principal")
        } yield SourceRecord(source, "observed", GoalPhaseNativeRun.codec.encode(payload))
        case "Task" => for {
          tasks <- storage.bindMechanicalC(GoalTaskNativeRun.advanceOperation, GoalTaskNativeRun.stateCodec)
          actual <- tasks.loadRetainedC(WorkflowMechanicalTransition.Reference(source.identity, source.revision))(using store.core.executionContext)
          record <- actual.map(Consequence.success).getOrElse(N.invalid("purpose Task source is absent"))
          payload = record.receipt.payload.value
          _ <- if (payload.root == store.original.repositoryRoot && payload.branch == store.context.localBranch &&
            payload.state.participant == store.context.participantIdentity) Consequence.unit else N.invalid("purpose Task source crosses repository/branch/principal")
        } yield SourceRecord(source, "observed", GoalTaskNativeRun.stateCodec.encode(payload))
        case _ => for {
          value <- DevelopmentJournal.readC(store.declaration.journalPolicy, store.core, V.JournalReadInput(source.identity, Some(source.revision)))
          _ <- if (value.entry.forall(entry => entry.repositoryIdentity == store.context.repositoryIdentity)) Consequence.unit
            else N.invalid("purpose Journal/Finding source crosses the actual repository")
          _ <- if (source.kind != "Finding" || value.entry.forall(_.finding.nonEmpty)) Consequence.unit
            else N.invalid("configured Finding source is not an actual journal Finding")
          raw <- value.toRecord().toJsonStringC
          payload <- io.circe.parser.parse(raw).fold(error => N.invalid(error.message), Consequence.success)
        } yield SourceRecord(source, value.status, payload)
      }
    } yield values :+ loaded }

  private def _text(value: String): Boolean = value != null && value.trim.nonEmpty && !value.contains('\u0000')
  private def _configuration_json(value: ConfigurationValue): Json = value match {
    case ConfigurationValue.StringValue(text) => Json.fromString(text)
    case ConfigurationValue.ObjectValue(fields) => Json.obj(fields.toVector.map((key, value) => key -> _configuration_json(value))*)
    case ConfigurationValue.ListValue(values) => Json.fromValues(values.map(_configuration_json))
    case ConfigurationValue.NumberValue(value) => Json.fromBigDecimal(value)
    case ConfigurationValue.BooleanValue(value) => Json.fromBoolean(value)
    case _ => Json.Null
  }
}
