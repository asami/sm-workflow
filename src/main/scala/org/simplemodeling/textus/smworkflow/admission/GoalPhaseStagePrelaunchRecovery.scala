package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.cncf.workspace.{FileRepresentation, FileTarget, WorkspaceFilePath, WorkspaceId}
import GoalPhaseCandidateObservationContinuation as Snapshot
import GoalPhaseNativeCandidateBoundary as B
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import RepositorySyncManagedGitObservation as G
import WorkflowStructuralJsonCodecs.contextReferenceCodec

/** Authorizes the remaining primary staging after independently established
  * nonlaunch. The completed prefix and the original intent stay in history.
  * @since   Nov. 29, 2026
  * @version Nov. 30, 2026
  */
private[smworkflow] object GoalPhaseStagePrelaunchRecovery {
  val choice = "AuthorizeStageAfterPrelaunchRejection"
  val policy = "git.execution.program-definition"
  val message = "A selected primary stage has no successful result. AuthorizeStageAfterPrelaunchRejection requires an exact " +
    "native program-definition refusal or independently attested historical nonlaunch with no Git child or staging effects. " +
    "A separate ordinary Advance stages only the remaining paths on the approved source. Unknown effects are not retried."

  final case class WorktreeFile(path: String, bytes: Option[String])
  object WorktreeFile {
    private val _encoder: Encoder[WorktreeFile] = deriveEncoder
    given Encoder[WorktreeFile] = Encoder.instance(value =>
      _encoder(value).mapObject(fields => if (value.bytes.isEmpty) fields.remove("bytes") else fields))
    private val _decoder: Decoder[WorktreeFile] = deriveDecoder
    given Decoder[WorktreeFile] = Decoder.instance(cursor =>
      if (cursor.value.asObject.exists(fields => fields.contains("path") &&
          fields.keys.forall(Set("path", "bytes").contains)) && !cursor.downField("bytes").focus.exists(_.isNull))
        _decoder(cursor)
      else Left(DecodingFailure("First primary stage worktree file fields differ", cursor.history)))
  }

  final case class HistoricalObservation(invocation: ContextReference, intentIdentity: String, intentRecordRevision: String,
    selection: String, operation: String, policy: String, gitChildStarted: Boolean, stagingEffects: Boolean)
  object HistoricalObservation {
    given Encoder[HistoricalObservation] = deriveEncoder
    given Decoder[HistoricalObservation] = _closed(Set("invocation", "intentIdentity", "intentRecordRevision",
      "selection", "operation", "policy", "gitChildStarted", "stagingEffects"), deriveDecoder[HistoricalObservation])
  }

  final case class Rejection(intentIdentity: String, intentRecordRevision: String, selection: String,
    policy: String, diagnostic: String)
  object Rejection {
    given Encoder[Rejection] = deriveEncoder
    given Decoder[Rejection] = _closed(Set("intentIdentity", "intentRecordRevision", "selection", "policy", "diagnostic"),
      deriveDecoder[Rejection])
  }

  final case class Target(intentIdentity: String, intentRecordRevision: String, selection: String,
    repository: Snapshot.RepositorySnapshot, files: Vector[WorktreeFile], rejectionRecordRevision: Option[String],
    historicalObservation: Option[HistoricalObservation] = None)
  object Target {
    given Encoder[Target] = deriveEncoder[Target].mapJson(_.mapObject(_.filter {
      case ("historicalObservation" | "rejectionRecordRevision", value) => !value.isNull
      case _ => true
    }))
    private val _decoder: Decoder[Target] = deriveDecoder[Target]
    given Decoder[Target] = Decoder.instance(cursor => {
      val required = Set("intentIdentity", "intentRecordRevision", "selection", "repository", "files")
      val optional = Set("rejectionRecordRevision", "historicalObservation")
      if (cursor.value.asObject.exists(fields => required.subsetOf(fields.keys.toSet) &&
          fields.keys.forall(k => required(k) || optional(k))) &&
          !optional.exists(key => cursor.downField(key).focus.exists(_.isNull))) _decoder(cursor)
      else Left(DecodingFailure("Primary stage prelaunch target fields differ", cursor.history))
    })
  }

  def publicTarget(value: Json): Either[String, Json] = for {
    _ <- GoalPhaseCandidateRecovery.publicNonNullObject(value, "first primary stage prelaunch target")
    repository <- Snapshot.publicRepository(value.hcursor.downField("repository").focus.getOrElse(Json.Null))
  } yield value.mapObject(_.add("repository", repository.asJson))

  private val _codec = new WorkflowResultJsonV1.PayloadCodec[Rejection] {
    val typeIdentity = "GoalPhaseFirstPrimaryStagePrelaunchRejection"
    def encode(value: Rejection): Json = value.asJson
    def decode(value: Json): Either[String, Rejection] =
      value.as[Rejection].left.map(_.message).flatMap(rejection =>
        Either.cond(_exact(rejection.intentIdentity) && _revision(rejection.intentRecordRevision) &&
          _exact(rejection.selection) && rejection.policy == policy && _exact(rejection.diagnostic),
          rejection, "Malformed first primary stage refusal"))
  }

  private def _cause(index: Int): String = "ordered-candidate:stage-prelaunch-rejection-" + index
  val cause: String = _cause(0)

  def intentIdentity(source: InstanceRecord, index: Int): String =
    source.identity.value + ":ordered-candidate:" + source.revision.value + ":stage-intent-" + index

  private def _reference(source: InstanceRecord, index: Int): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(source.identity.value + ":ordered-candidate:" + source.revision.value +
      ":stage-prelaunch-rejection-" + index, "1")

  def recordC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core, source: InstanceRecord,
    intent: InstanceRecord, index: Int, selection: String, diagnostic: String): Consequence[Unit] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    refusal = Rejection(intentIdentity(source, index), intent.revision.value.toString, selection, policy, diagnostic)
    _ <- _codec.decode(_codec.encode(refusal)).fold(_invalid, _ => Consequence.unit)
    _ <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(source, index),
      intent, intent.revision, F.history(intent, "phase.InspectCandidate", _cause(index)), TypedValue(_codec.typeIdentity, refusal)),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield ()

  def retainedC(session: F.Session, core: ActionCall.Core, source: InstanceRecord, intent: InstanceRecord,
    index: Int, selection: String): Consequence[Option[InstanceRecord]] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    retained <- adapter.loadRetainedC(_reference(source, index))(using core.executionContext)
    result <- retained match {
      case None => Consequence.success(Option.empty[InstanceRecord])
      case Some(value) => for {
        refusal <- _codec.decode(_codec.encode(value.receipt.payload.value)).fold(_invalid, Consequence.success)
        _ <- if (refusal.intentIdentity == intentIdentity(source, index) && refusal.intentRecordRevision == intent.revision.value.toString &&
            refusal.selection == selection) Consequence.unit
          else _invalid("Retained first primary stage refusal crosses its intent or selection")
        next <- GoalPhaseCandidateRecovery.adjacentC(session.current, intent, value.receipt.next, _cause(index))
      } yield Some(next)
    }
  } yield result

  def authorized(target: Target): Boolean =
    target.rejectionRecordRevision.nonEmpty || target.historicalObservation.exists(_historical_matches(target, _))

  def valid(target: Target, root: String, branch: String, parent: O.Snapshot, selected: Vector[String], staged: Vector[String]): Boolean =
    target != null && _exact(target.intentIdentity) && _revision(target.intentRecordRevision) && _exact(target.selection) &&
      target.rejectionRecordRevision != null && target.rejectionRecordRevision.forall(rev =>
        _revision(rev) && BigInt(rev) == BigInt(target.intentRecordRevision) + 1) &&
      target.historicalObservation != null &&
      target.historicalObservation.forall(observed =>
        target.rejectionRecordRevision.isEmpty && _historical_matches(target, observed)) &&
      _snapshot_valid(target.repository, root, branch, parent, selected, staged) && target.files != null &&
      target.files.forall(file => file != null && file.bytes != null && file.bytes.forall(_bytes_valid)) &&
      target.files.map(_.path) == target.repository.dirty.map(_.path) &&
      target.files.zip(target.repository.dirty).forall((file, dirty) =>
        file.bytes.isEmpty == _deleted(dirty)) &&
      target.files.flatMap(_.bytes).map(_.length.toLong).sum <= _maximum_encoded_bytes

  def observeC(core: ActionCall.Core, root: String, branch: String, parent: O.Snapshot,
    selected: Vector[String], staged: Vector[String]): Consequence[(Snapshot.RepositorySnapshot, Vector[WorktreeFile])] = for {
    repository <- G.rootC(core)
    observed <- G.observeC(core)
    index <- G.indexTreeC(core)
    snapshot = _selected_snapshot(repository, observed, index, selected)
    _ <- if (B.scopedDirty(observed.dirty, selected, staged = false) &&
      _snapshot_valid(snapshot, root, branch, parent, selected, staged)) Consequence.unit
      else _invalid("Primary stage recovery requires the actual parent, completed indexed prefix and admissible unstaged remainder")
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    files <- snapshot.dirty.foldLeft(Consequence.success(Vector.empty[WorktreeFile])) { (previous, dirty) => for {
      values <- previous
      path <- WorkspaceFilePath.parseC(dirty.path)
      read <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), path, FileRepresentation.Identity)
      _ <- if (_deleted(dirty) == read.bytes.isEmpty) Consequence.unit
        else _invalid("First primary stage worktree changed during content observation")
      bytes = read.bytes.map(value => java.util.Base64.getEncoder.encodeToString(value.toArray))
      _ <- if (values.flatMap(_.bytes).map(_.length.toLong).sum + bytes.fold(0L)(_.length.toLong) <= _maximum_encoded_bytes)
        Consequence.unit else _invalid("First primary stage worktree exceeds the closed observation budget")
    } yield values :+ WorktreeFile(dirty.path, bytes) }
    after <- G.observeC(core)
    afterindex <- G.indexTreeC(core)
    _ <- if (B.scopedDirty(after.dirty, selected, staged = false) &&
      snapshot == _selected_snapshot(repository, after, afterindex, selected)) Consequence.unit
      else _invalid("First primary stage repository or index changed during observation")
  } yield (snapshot, files)

  /** Before a new source selection, the staged primary still corresponds to
    * the original independently authorized inputs. The old receipt is read
    * as evidence and no stage or worktree write is performed. */
  private[admission] def verifyCompletedSourceC(core: ActionCall.Core, target: Target,
    observed: GoalPhaseDevelopmentReconstruction.Observation): Consequence[Unit] = for {
    _ <- if (completedPathsMatch(observed.dirty, target.files)) Consequence.unit
      else _invalid("staged primary path inventory differs from the authorized inputs")
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    _ <- target.files.foldLeft(Consequence.unit) { (prior, expected) => prior.flatMap { _ => for {
      path <- WorkspaceFilePath.parseC(expected.path)
      read <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), path, FileRepresentation.Identity)
      _ <- if (read.bytes.map(value => java.util.Base64.getEncoder.encodeToString(value.toArray)) == expected.bytes)
        Consequence.unit else _invalid("staged primary input changed after the authorized staging")
    } yield () }}
  } yield ()

  private[admission] def completedPathsMatch(observed: Vector[Snapshot.Dirty], authorized: Vector[WorktreeFile]): Boolean = {
    val paths = observed.map(_.path).toSet
    observed.size == authorized.size && paths.size == observed.size &&
      observed.forall(_.renamedFrom.isEmpty) && paths == authorized.map(_.path).toSet
  }

  private def _selected_snapshot(root: String, value: G.Observed, index: String,
    selected: Vector[String]): Snapshot.RepositorySnapshot =
    Snapshot.snapshot(root, value.copy(dirty = value.dirty.filter(B.touches(_, selected))), index)

  private val _maximum_encoded_bytes = 16777216L
  private def _deleted(value: Snapshot.Dirty): Boolean = value.worktree == "D" || value.index == "D"

  private def _snapshot_valid(value: Snapshot.RepositorySnapshot, root: String, branch: String,
    parent: O.Snapshot, selected: Vector[String], staged: Vector[String]): Boolean =
    value != null && value.root == root && value.branch == branch && value.head == parent.head &&
      value.tree == parent.tree && value.indexTree != null && value.indexTree.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})") &&
      (value.indexTree == parent.tree) == staged.isEmpty && selected.startsWith(staged) && value.dirty != null &&
      value.dirty.forall(dirty => dirty != null && RepositorySyncNativeConflictInput.relative(dirty.path)) &&
      B.pathsOwned(value.dirty.map(_.path), selected) &&
      selected.forall(path => value.dirty.exists(dirty => B.covers(path, dirty.path))) &&
      value.dirty.forall(dirty => dirty.renamedFrom.isEmpty &&
        (if (staged.exists(B.covers(_, dirty.path))) dirty.worktree == " " && Set("M", "A", "D", "T")(dirty.index)
         else (dirty.index == " " && Set("M", "D", "T")(dirty.worktree)) ||
          (dirty.index == "?" && dirty.worktree == "?")))

  private def _historical_matches(target: Target, observed: HistoricalObservation): Boolean =
    observed != null && observed.invocation != null && _exact(observed.invocation.identity) &&
      _exact(observed.invocation.revision) && observed.intentIdentity == target.intentIdentity &&
      observed.intentRecordRevision == target.intentRecordRevision && observed.selection == target.selection &&
      observed.operation == "StageSelectedAll" && observed.policy == policy &&
      !observed.gitChildStarted && !observed.stagingEffects

  private def _bytes_valid(value: String): Boolean =
    value != null && value.length.toLong <= _maximum_encoded_bytes &&
      scala.util.Try(java.util.Base64.getEncoder.encodeToString(java.util.Base64.getDecoder.decode(value)))
        .toOption.contains(value)
  private def _revision(value: String): Boolean =
    value != null && value.toLongOption.exists(n => n > 0 && n.toString == value)
  private def _exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
  private def _closed[A](keys: Set[String], decoder: Decoder[A]): Decoder[A] = Decoder.instance(cursor =>
    if (cursor.value.asObject.exists(_.keys.toSet == keys)) decoder(cursor)
    else Left(DecodingFailure("First primary stage receipt fields differ", cursor.history)))
  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict(reason)
}
