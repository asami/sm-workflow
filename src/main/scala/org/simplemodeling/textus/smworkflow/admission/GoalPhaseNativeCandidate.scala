package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitExecutionPreflight, GitObjectId, GitOperation, GitPath, GitSelectionId, GitSelectionParameters, GitTarget}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workspace.{FileRepresentation, FileTarget, WorkspaceFilePath, WorkspaceId}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E
import GoalPhaseNativeCandidateBoundary as B
import GoalPhaseProtectedHistoryReview as H
import GoalPhaseDependencyValidation.given

/** Native selected-Step or whole-Phase inspection. Mechanical effect intents keep the logical
  * InspectCandidate phase unchanged; only actual candidate observation takes
  * the CML candidate-observed edge. Git staging cannot roll back with storage.
  * An intent without its actual recorded result is retained, never replayed.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 30, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseNativeCandidate {
  final case class Payload(sourceRevision: String, step: String,
    selectedPaths: Vector[String], stagedPaths: Vector[String], candidate: Option[O.Snapshot],
    changedPaths: Vector[String], diff: Option[String], continuation: Option[O.CandidateContinuation] = None,
    stepEvidence: Option[Vector[StepEvidence]] = None,
    dependencyAdmission: Option[GoalPhaseDependencyValidation.Admission] = None,
    dependencyStaged: Vector[String] = Vector.empty,
    dependency: Option[GoalPhaseDependencyValidation.Capture] = None,
    dependencyOrigin: Option[GoalPhaseDependencyValidation.CandidateOrigin] = None,
    dependencySourceDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    dependencySourceGuard: Option[GoalPhaseDependencySourceRevision.Guard] = None,
    dependencySourceStages: Vector[GoalPhaseDependencySourceRevision.StageFact] = Vector.empty,
    dependencySourceCapture: Option[GoalPhaseDependencySourceRevision.Capture] = None,
    dependencySourceScope: Option[GoalPhaseDependencySourceRevision.ScopeSuccessor] = None,
    hygiene: Option[CommitHygiene.Record] = None,
    primaryPublicationRepair: Option[GoalPhasePrerequisitePrimaryRepair.CaptureReuse] = None,
    initialSourceEffects: Option[ContextReference] = None,
    committedWork: Option[GoalPhaseCommittedStepWork.Work] = None,
    qualifiedStepBase: Option[H.QualifiedStepBase] = None)
  final case class StepEvidence(step: String, candidate: O.Snapshot, changedPaths: Vector[String], diff: String,
    commit: O.Commit, eofCorrections: Vector[String], partialCompletion: Option[O.StepCommitChain] = None,
    qualifiedCheckpoint: Option[O.CandidateContinuation] = None,
    qualifiedStepBase: Option[H.QualifiedStepBase] = None)
  object StepEvidence {
    given Encoder[StepEvidence] = deriveEncoder[StepEvidence].mapJson(_.mapObject(_.filter {
      case ("partialCompletion" | "qualifiedCheckpoint" | "qualifiedStepBase", value) => !value.isNull
      case _ => true
    }))
    private val _decoder: Decoder[StepEvidence] = deriveDecoder
    given Decoder[StepEvidence] = Decoder.instance(cursor => _decoder(cursor).flatMap(value =>
      if (!Vector("partialCompletion", "qualifiedCheckpoint", "qualifiedStepBase").exists(name =>
            cursor.downField(name).focus.exists(_.isNull)) &&
          value.partialCompletion.forall(c => O.validStepCommitChain(c) && c.completion == value.commit) &&
          value.qualifiedCheckpoint.forall(p => value.partialCompletion.isEmpty && p.lineage != null &&
            p.lineage.lastOption.exists(a => O.qualifiedCheckpointValid(O.Snapshot(a.identity, a.tree), p, value.commit))) &&
          value.qualifiedStepBase.forall(base => base.valid && value.qualifiedCheckpoint.isEmpty &&
            O.validSnapshot(value.candidate) && value.candidate.head != base.snapshot.head &&
            value.candidate.tree != base.snapshot.tree && value.changedPaths.nonEmpty && value.diff.trim.nonEmpty)) Right(value)
      else Left(DecodingFailure("Step evidence closure chain or qualified base is malformed or crossed", cursor.history))))
  }
  object Payload {
    given Encoder[Payload] = deriveEncoder[Payload].mapJson(_.mapObject(_.filter {
      case ("continuation" | "stepEvidence" | "dependencyAdmission" | "dependency" | "dependencyOrigin" |
          "dependencySourceDirection" | "dependencySourceGuard" | "dependencySourceCapture" | "dependencySourceScope" | "hygiene" | "primaryPublicationRepair" | "initialSourceEffects" | "committedWork" | "qualifiedStepBase", value) => !value.isNull
      case ("dependencyStaged" | "dependencySourceStages", value) => !value.asArray.exists(_.isEmpty)
      case _ => true
    }))
    private val _decoder: Decoder[Payload] = deriveDecoder
    given Decoder[Payload] = Decoder.instance(cursor => {
      val legacy = if (cursor.downField("dependencyStaged").focus.isEmpty)
        cursor.value.mapObject(_.add("dependencyStaged", Json.arr())) else cursor.value
      val normalized = if (cursor.downField("dependencySourceStages").focus.isEmpty)
        legacy.mapObject(_.add("dependencySourceStages", Json.arr())) else legacy
      _decoder(normalized.hcursor).flatMap(value => {
      val valid = cursor.value.asObject.exists(_.keys.forall(Set("sourceRevision", "step", "selectedPaths",
        "stagedPaths", "candidate", "changedPaths", "diff", "continuation", "stepEvidence", "dependencyAdmission",
        "dependencyStaged", "dependency", "dependencyOrigin", "dependencySourceDirection", "dependencySourceGuard",
        "dependencySourceStages", "dependencySourceCapture", "dependencySourceScope", "hygiene", "primaryPublicationRepair", "initialSourceEffects", "committedWork", "qualifiedStepBase"))) && !Vector("continuation", "stepEvidence", "dependencyAdmission", "dependency", "dependencyOrigin",
          "dependencySourceDirection", "dependencySourceGuard", "dependencySourceCapture", "dependencySourceScope", "hygiene", "primaryPublicationRepair", "initialSourceEffects", "committedWork", "qualifiedStepBase").exists(name => cursor.downField(name).focus.exists(_.isNull)) &&
        value.committedWork != null && value.committedWork.forall(GoalPhaseCommittedStepWork.bound(value, _)) &&
        _protected_step_shape_valid(value) &&
        value.hygiene != null && value.hygiene.forall(CommitHygiene.valid) &&
        cursor.downField("hygiene").focus.forall(_candidate_hygiene_valid) &&
        sourceCaptureValid(value) &&
        value.dependencyAdmission != null && value.dependencyAdmission.forall(GoalPhaseDependencyValidation.admissionValid) &&
        value.dependencyStaged != null && value.dependencyStaged.distinct == value.dependencyStaged &&
        value.dependencyStaged == value.dependencyAdmission.toVector.flatMap(_.binding.paths).take(value.dependencyStaged.size) &&
        value.dependencyOrigin != null && value.dependencyOrigin.forall(o =>
          GoalPhaseDependencyValidation.originValid(o) && value.dependency != null && value.dependency.exists(c =>
            c != null && c.sourceRevision == o.observationSourceRevision) && value.sourceRevision != null &&
          value.sourceRevision.toLongOption.exists(n => n > 0 && n.toString == value.sourceRevision) &&
          BigInt(o.observationSourceRevision) <= BigInt(value.sourceRevision)) &&
        value.dependency != null && value.dependency.forall(c => GoalPhaseDependencyValidation.captureValid(c) &&
          value.dependencyAdmission.contains(c.admission) && value.dependencyStaged == c.admission.binding.paths) &&
        value.continuation.forall(c => c != null && c.parent != null && c.lineage != null &&
        c.lineage.lastOption.exists(last => last != null && O.continuationValid(O.Snapshot(last.identity, last.tree), c))) &&
        value.stepEvidence.forall(es => es.nonEmpty && es.size <= 64 && es.map(_.step).distinct.size == es.size &&
          es.forall(e => e != null && e.step != null && e.step.nonEmpty && e.candidate != null && e.commit != null &&
            Vector(e.candidate.head, e.candidate.tree, e.commit.identity, e.commit.parent, e.commit.tree).forall(value =>
              value != null && value.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) && e.changedPaths != null &&
            e.changedPaths.distinct == e.changedPaths && e.diff != null && e.eofCorrections != null &&
            e.eofCorrections.distinct == e.eofCorrections && e.partialCompletion != null &&
            e.partialCompletion.forall(chain => O.validStepCommitChain(chain) && chain.completion == e.commit) &&
            e.qualifiedCheckpoint != null && e.qualifiedCheckpoint.forall(p => e.partialCompletion.isEmpty &&
              p.lineage != null && p.lineage.lastOption.exists(a => O.qualifiedCheckpointValid(O.Snapshot(a.identity, a.tree), p, e.commit)))))
      if (valid) Right(value) else Left(DecodingFailure("Invalid native candidate extension", cursor.history))
      })
    })
  }
  def workPaths(payload: Payload): Vector[String] = payload.committedWork.fold(payload.changedPaths)(_.paths)
  def workDiff(payload: Payload): Option[String] = payload.committedWork.fold(payload.diff)(work => Some(work.diff))

  /** Structural resolution for receipts already bound to their native owner. */
  private[admission] def parentC(anchor: O.Snapshot, payload: Payload): Consequence[O.Snapshot] =
    payload.qualifiedStepBase match {
      case None => B.parentC(anchor, payload.continuation)
      case Some(_) if _protected_step_shape_valid(payload) => Consequence.success(payload.continuation.get.parent)
      case Some(_) => F.invalid("Candidate crosses its protected Step checkpoint proof")
    }

  private def _protected_step_shape_valid(payload: Payload): Boolean =
    payload.qualifiedStepBase.forall(base => base.valid && payload.committedWork.isEmpty && payload.stepEvidence.isEmpty &&
      payload.selectedPaths.nonEmpty && payload.continuation.exists(proof =>
        O.protectedStepContinuationValid(base.snapshot, proof) &&
        payload.candidate.forall(snapshot => O.validSnapshot(snapshot) && snapshot.head == proof.parent.head &&
          snapshot.tree != proof.parent.tree && snapshot.tree != base.snapshot.tree && payload.changedPaths.nonEmpty &&
          payload.diff.exists(_.trim.nonEmpty))))

  private[admission] def requireQualifiedFixturesC(payload: Payload, dirty: Vector[G.DirtyPath]): Consequence[Unit] =
    _require_qualified_fixtures_c(payload.qualifiedStepBase.toVector ++
      payload.stepEvidence.toVector.flatten.flatMap(_.qualifiedStepBase), dirty)

  private def _require_qualified_fixtures_c(bases: Vector[H.QualifiedStepBase],
    dirty: Vector[G.DirtyPath]): Consequence[Unit] =
    if (bases.forall(_.fixturesUnchanged(dirty))) Consequence.unit
    else F.invalid("Protected Step requires unchanged qualified fixture paths")
  /** Public nesting delegates to the Direction owner; persisted Payload decoding
    * remains the unchanged strict domain reader. */
  private[admission] def decodePublicPayload(value: Json): Either[String, Payload] = for {
    supplied <- Option(value).toRight("Public candidate payload is absent")
    wire <- GoalPhaseNativeMetadata.normalizePublicJson(supplied)
    _ <- GoalPhaseCandidateRecovery.publicNonNullObject(wire, "candidate payload")
    canonical <- wire.hcursor.downField("dependencySourceDirection").focus match {
      case None => Right(wire)
      case Some(direction) => GoalPhaseDependencySourceRevision.decodePublicDirection(direction)
        .map(decoded => wire.mapObject(_.add("dependencySourceDirection", decoded.asJson)))
    }
    payload <- canonical.as[Payload].left.map(_.message)
    _ <- GoalPhaseCandidateRecovery.exactPublicFragment(wire, payload.asJson)
  } yield payload

  /** Structural capture shape only; the Store separately checks the owning
    * controller generation, Saved relation and actual native record history. */
  private[admission] def sourceCaptureValid(value: Payload): Boolean = value != null &&
    value.primaryPublicationRepair != null && (value.primaryPublicationRepair match {
      case None => GoalPhaseDependencySourceRevision.candidateValid(value)
      case Some(reuse) => GoalPhasePrerequisitePrimaryRepair.reuseValid(reuse) &&
        value.sourceRevision.toLongOption.exists(_ > reuse.repair.revision.toLong) &&
        (GoalPhasePrerequisitePrimaryRepair.inspectionSourceCaptureValid(value) ||
          value.dependencySourceDirection.exists(direction => GoalPhasePrerequisitePrimaryRepair.canonicalPublicationFailure(direction)
          .exists(h => GoalPhasePrerequisitePrimaryRepair.canonicalSourceSuccessorValid(h.fact.failure.candidate, value,
            value.dependencySourceCapture.map(_.generation)))) ||
          value.dependencySourceScope.exists(_.consumptionDirection.exists(_.target.sourceSuccession.nonEmpty)) &&
          GoalPhaseDependencySourceRevision.candidateValid(value) ||
          value.dependencySourceDirection.flatMap(_.target.canonicalOrigin).forall(_.controller.stage != "InspectCandidate") &&
          GoalPhaseDependencySourceRevision.candidateValid(_historical_source_view(value, reuse)))
    })

  private[admission] def primaryRepairSelectionC(candidatePaths: Vector[String], path: String):
    Consequence[GitSelectionParameters] = for {
    _ <- if (candidatePaths != null && candidatePaths.forall(GitPath.parseC(_).isSuccess)) Consequence.unit
      else F.invalid("Primary repair staging requires the current registered path policy")
    selected <- GitPath.parseC(path)
    ordinal <- Consequence.success(candidatePaths.indexOf(path) match {
      case -1 => candidatePaths.indexWhere(B.covers(_, path)) + 1
      case index => index + 1
    })
    _ <- if (ordinal >= 1 && ordinal <= 256) Consequence.unit
      else F.invalid("Primary repair path has no registered covering staging ordinal")
    identity <- GitSelectionId.parseC("goal-path-" + ordinal)
  } yield GitSelectionParameters(identity, Vector(selected), None)

  /** Admission keeps the covering fixed selected program and its existing grant.
    * Every primary repair target is checked before source-history or staging intents. */
  private[admission] def primaryRepairPreflightC(core: ActionCall.Core, candidatePaths: Vector[String],
    paths: Vector[String]): Consequence[Unit] =
    paths.foldLeft(Consequence.unit) { case (prior, path) => prior.flatMap { _ => for {
      selected <- primaryRepairSelectionC(candidatePaths, path)
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      _ <- GitExecutionPreflight.validateC(core.executionContext, GitTarget(workspace, Some(selected)),
        GitOperation.StageSelectedAll(selected.identity))
    } yield () } }

  private[admission] def primaryRepairDirtyValid(dirty: Vector[G.DirtyPath], ownedPaths: Vector[String],
    excluded: Vector[G.DirtyPath], staged: Boolean): Boolean =
    GoalPhasePrerequisitePrimaryRepair.excludedUnchanged(dirty, excluded) &&
      B.scopedDirty(dirty.filterNot(excluded.contains), ownedPaths, staged)
  /** Validate the retained dependency sub-contract through its original primary
    * view. This projection is never persisted or used as the new candidate;
    * reusedCandidateC authenticates the separate current candidate relation. */
  private def _historical_source_view(value: Payload,
    reuse: GoalPhasePrerequisitePrimaryRepair.CaptureReuse): Payload = {
    val sourceview = value.dependencySourceDirection.flatMap(_.target.primaryFailureOrigin).fold(value) { origin =>
      val original = origin.candidate
      value.copy(selectedPaths = original.selectedPaths, stagedPaths = original.stagedPaths,
        candidate = original.candidate, changedPaths = original.changedPaths, diff = original.diff,
        continuation = original.continuation, stepEvidence = original.stepEvidence, hygiene = original.hygiene)
    }
    sourceview.copy(sourceRevision = reuse.sourceRevision, primaryPublicationRepair = None)
  }
  /** Terminal legacy receipts retain their closed contract. Active preparation
    * records are progress; application still requires the owning retained plan
    * and actual index observation in CommitHygiene.applyC.
    */
  private def _candidate_hygiene_valid(value: Json): Boolean =
    _historical_hygiene_valid(value) || value.as[CommitHygiene.Record].toOption.exists { record =>
      value.asObject.exists(_.keys.toSet == Set("mode", "outcome", "findings", "corrections", "diagnostic", "originalIndex")) &&
        CommitHygiene.valid(record) && record.findings.nonEmpty &&
        value.hcursor.get[Vector[Json]]("corrections").toOption.exists(_.forall(_historical_hygiene_correction_valid)) &&
        (record.outcome match {
          case "planned" => true
          case "diagnostic" => record.corrections.isEmpty && record.originalIndex.isEmpty
          case "remaining-findings" => (record.originalIndex.isEmpty && record.corrections.isEmpty) ||
            (record.mode == CommitHygiene.autoFix && record.corrections.nonEmpty && GitObjectId.parseC(record.originalIndex).isSuccess)
          case _ => false
        })
    }

  /** Completed historical metadata is retained verbatim; it grants no effect authority. */
  private def _historical_hygiene_valid(value: Json): Boolean = {
    val cursor = value.hcursor
    val decoded = for {
      fields <- value.asObject
      mode <- cursor.get[String]("mode").toOption
      outcome <- cursor.get[String]("outcome").toOption
      findings <- cursor.get[Vector[String]]("findings").toOption
      corrections <- cursor.get[Vector[Json]]("corrections").toOption
      diagnostic <- cursor.get[String]("diagnostic").toOption
      originalindex <- cursor.get[String]("originalIndex").toOption
    } yield fields.keys.toSet == Set("mode", "outcome", "findings", "corrections", "diagnostic", "originalIndex") &&
      Set("auto-fix", "error")(mode) && findings.isEmpty &&
      (originalindex.isEmpty || GitObjectId.parseC(originalindex).isSuccess) &&
      corrections.size <= 256 && corrections.forall(_historical_hygiene_correction_valid) &&
      corrections.flatMap(_.hcursor.get[String]("path").toOption).distinct.size == corrections.size &&
      (outcome match {
        case "clean" => corrections.isEmpty
        case "corrected" => mode == "auto-fix" && corrections.nonEmpty && originalindex.nonEmpty
        case _ => false
      })
    decoded.contains(true)
  }

  private def _historical_hygiene_correction_valid(value: Json): Boolean = {
    val cursor = value.hcursor
    val decoded = for {
      fields <- value.asObject
      path <- cursor.get[String]("path").toOption
      mode <- cursor.get[String]("mode").toOption
      originalblob <- cursor.get[String]("originalBlob").toOption
      ordinal <- cursor.downField("stagingOrdinal").focus.flatMap(_.asNumber).flatMap(_.toInt)
    } yield fields.keys.toSet == Set("path", "mode", "originalBlob", "stagingOrdinal") &&
      WorkspaceFilePath.parseC(path).toOption.exists(_.value == path) && path.endsWith(".cml") &&
      !path.split('/').exists(segment => Set("test", "tests", "fixtures", "expected", "golden", "snapshots")(
        segment.toLowerCase(java.util.Locale.ROOT))) &&
      Set("100644", "100755")(mode) && GitObjectId.parseC(originalblob).isSuccess && ordinal >= 1 && ordinal <= 256
    decoded.contains(true)
  }

  private[admission] val codec = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "GoalPhaseNativeCandidateReceipt"
    private def _qualified(value: Payload): Boolean = value.committedWork.nonEmpty || value.qualifiedStepBase.nonEmpty ||
      value.stepEvidence.exists(_.exists(step => step.qualifiedCheckpoint.nonEmpty || step.qualifiedStepBase.nonEmpty))
    def encode(value: Payload): Json = Json.obj("schemaVersion" -> Json.fromString(
      if (_qualified(value)) "sm-workflow.goal-phase-native-candidate.v6"
      else if (value.initialSourceEffects.nonEmpty) "sm-workflow.goal-phase-native-candidate.v5"
      else if (value.primaryPublicationRepair.nonEmpty) "sm-workflow.goal-phase-native-candidate.v4"
      else if (value.dependencySourceScope.nonEmpty) "sm-workflow.goal-phase-native-candidate.v3" else "sm-workflow.goal-phase-native-candidate.v2"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, Payload] = for {
      wire <- Option(value).toRight("ordered candidate is missing")
      schema <- wire.hcursor.get[String]("schemaVersion").left.map(_.message)
      _ <- Either.cond(Set("sm-workflow.goal-phase-native-candidate.v2", "sm-workflow.goal-phase-native-candidate.v3", "sm-workflow.goal-phase-native-candidate.v4", "sm-workflow.goal-phase-native-candidate.v5", "sm-workflow.goal-phase-native-candidate.v6")(schema), (), "ordered candidate schema differs")
      _ <- Either.cond(schema != "sm-workflow.goal-phase-native-candidate.v3" ||
        wire.asObject.exists(_.keys.toSet == Set("schemaVersion", "payload")), (), "ordered candidate scope envelope has unknown fields")
      payload <- wire.hcursor.get[Payload]("payload").left.map(_.message)
      _ <- Either.cond((schema == "sm-workflow.goal-phase-native-candidate.v6") == _qualified(payload) &&
        (schema == "sm-workflow.goal-phase-native-candidate.v6" || ((schema == "sm-workflow.goal-phase-native-candidate.v5") == payload.initialSourceEffects.nonEmpty &&
        (schema == "sm-workflow.goal-phase-native-candidate.v4") == payload.primaryPublicationRepair.nonEmpty &&
        (Set("sm-workflow.goal-phase-native-candidate.v4", "sm-workflow.goal-phase-native-candidate.v5")(schema) ||
          (schema == "sm-workflow.goal-phase-native-candidate.v3") == payload.dependencySourceScope.nonEmpty))),
        (), "ordered candidate scope version differs")
      _ <- Either.cond(!Set("sm-workflow.goal-phase-native-candidate.v4", "sm-workflow.goal-phase-native-candidate.v5", "sm-workflow.goal-phase-native-candidate.v6")(schema) || encode(payload) == wire,
        (), "Primary repair candidate envelope is noncanonical")
      _ <- if (schema.endsWith(".v6")) decode(encode(payload.copy(committedWork = None, qualifiedStepBase = None,
        stepEvidence = payload.stepEvidence.map(_.map(_.copy(qualifiedCheckpoint = None, qualifiedStepBase = None))))))
        .map(_ => ()) else Right(())
    } yield payload
  }
  final case class Saved(record: InstanceRecord, payload: Payload)

  /** Current typed status proves staging has no remaining selected worktree
    * content to add. A staged deletion is already indexed as well.
    */
  private[admission] def alreadyIndexed(path: String, dirty: Vector[G.DirtyPath]): Boolean =
    path != null && dirty != null && dirty.filter(entry => _covers(path, entry.path) ||
      entry.renamedFrom.exists(_covers(path, _))).forall(entry =>
      entry.worktree == ' ' && entry.index != '?' && !entry.unmerged)

  /** A retained stage frontier identifies the selected work, without establishing an old effect outcome. */
  private def _stage_prefix_size(frontier: InstanceRecord): Option[Int] = {
    val native = "ordered-candidate:"
    val cause = frontier.causation.value.stripPrefix(native)
    val stage = if (cause.startsWith(_current_staging_key))
      cause.stripPrefix(_current_staging_key).dropWhile(_.isDigit).stripPrefix("-") else cause
    Vector("stage-intent-" -> 0, "stage-prelaunch-rejection-" -> 0, "stage-result-" -> 1, "indexed-" -> 0).flatMap {
      (key, offset) =>
        Option.when(frontier.causation.value.startsWith(native) && stage.startsWith(key))(stage.stripPrefix(key))
          .flatMap(_.toIntOption)
          .filter(n => n >= 0 && n < Int.MaxValue).map(_ + offset)
    }.headOption
  }

  private val _current_staging_key = "current-staging-"

  def isCurrentStagingFrontier(record: InstanceRecord): Boolean = _stage_prefix_size(record).nonEmpty

  def resumeCurrentStagingC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, acknowledgement: String => Consequence[Unit],
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    completedCandidates: Vector[Payload], protectedStep: Option[H.StepSource] = None): Consequence[Option[Saved]] =
    _stage_prefix_size(session.current) match {
      case Some(prefix) if controller.stage == O.Stage.InspectCandidate && !controller.releaseRepairActive &&
          session.current.suspension.isEmpty => for {
        adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
        store = new Store(adapter, session, from, controller, d, core, acknowledgement, documentPolicy,
          recordingPaths, completedCandidates, protectedStep = protectedStep)
        inspected <- store.loadC("inspection")
        saved <- inspected match {
          case Some(value) if value.payload.selectedPaths.nonEmpty &&
              (prefix < value.payload.selectedPaths.size || prefix == value.payload.selectedPaths.size &&
                session.current.causation.value.startsWith("ordered-candidate:" + _current_staging_key)) &&
              value.payload.dependencyAdmission.isEmpty &&
              value.payload.dependencySourceDirection.isEmpty && value.payload.primaryPublicationRepair.isEmpty =>
            _resume_current_staging_c(store, value, prefix).map(Some(_))
          case _ => Consequence.success(None)
        }
      } yield saved
      case _ => Consequence.success(None)
    }

  private def _resume_current_staging_c(store: Store, inspected: Saved, prefix: Int): Consequence[Saved] = for {
    parent <- store.candidateParentC(inspected.payload)
    paths = inspected.payload.selectedPaths
    observed <- store.inspectPinnedC(parent)
    indexed <- _current_indexed_c(observed.dirty, paths, prefix)
    tree <- G.indexTreeC(store.core)
    _ <- verifyIndexedBytesC(store.core, parent, tree, indexed)
    _ <- _preflight_staging_c(store, paths.filterNot(indexed.contains))
    after <- store.inspectPinnedC(parent)
    aftertree <- G.indexTreeC(store.core)
    _ <- if (after == observed && aftertree == tree) Consequence.unit
      else F.invalid("Selected source or index changed during current staging admission")
    // The original intent/result keys stay untouched. Only a winner for this exact frontier can run effects.
    observedprefix = paths.takeWhile(indexed.contains)
    namespace = _current_staging_key + store.session.current.revision.value + "-"
    saved <- store.saveC(namespace + "indexed-" + observedprefix.size,
      store.session.current, inspected.payload.copy(stagedPaths = observedprefix))
    staged <- _stage_primary_c(store, saved, parent, namespace, indexed.toSet)
    candidate <- _capture_after_staging_c(store, staged, parent, false)
  } yield candidate

  private def _current_indexed_c(dirty: Vector[G.DirtyPath], paths: Vector[String], prefix: Int): Consequence[Vector[String]] = {
    val selected = dirty.filter(B.touches(_, paths))
    val indexed = selected.filter(p => "MADT".contains(p.index) && p.worktree == ' ').map(_.path)
    def _unstaged_(path: G.DirtyPath): Boolean =
      (path.index == ' ' && "MDT".contains(path.worktree)) || (path.index == '?' && path.worktree == '?')
    if (B.scopedDirty(dirty, paths, false) && selected.map(_.path).sorted == paths.sorted &&
        selected.forall(p => p.renamedFrom.isEmpty && (indexed.contains(p.path) || _unstaged_(p))) &&
        paths.take(prefix).forall(indexed.contains)) Consequence.success(indexed)
    else F.invalid("Current staging requires the selected paths, indexed prefix, and an unmixed worktree and index")
  }

  private def _preflight_staging_c(store: Store, paths: Vector[String]): Consequence[Unit] =
    paths.foldLeft(Consequence.unit)((prior, path) => prior.flatMap(_ =>
      E.preflightGoalCandidateStageC(store.core, store.d.candidatePaths.indexOf(path) + 1, path)))

  private[admission] def verifyIndexedBytesC(core: ActionCall.Core, parent: O.Snapshot, tree: String,
    paths: Vector[String]): Consequence[Unit] = if (paths.isEmpty) Consequence.unit else for {
    base <- GitObjectId.parseC(parent.head)
    index <- GitObjectId.parseC(tree)
    changes <- E.executeGitC(core, GitOperation.TreeChanges(base, index)).flatMap(_.valueC)
    bypath = changes.groupBy(_.path.value)
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    _ <- paths.foldLeft(Consequence.unit) { (previous, path) => previous.flatMap { _ => for {
      file <- WorkspaceFilePath.parseC(path)
      actual <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), file, FileRepresentation.Identity)
      _ <- bypath.getOrElse(path, Vector.empty) match {
        case Vector(change) if Set("100644", "100755")(change.newMode) && change.newBlob.nonEmpty =>
          E.executeGitC(core, GitOperation.BlobContent(change.newBlob.get)).flatMap(_.valueC).flatMap(blob =>
            if (actual.bytes.contains(blob.bytes)) Consequence.unit
            else F.invalid("Indexed bytes differ from the current selected file: " + path))
        case Vector(change) if change.newMode == "000000" && change.newBlob.isEmpty && actual.bytes.isEmpty =>
          Consequence.unit
        case _ => F.invalid("Cannot establish current indexed file bytes or deletion: " + path)
      }
    } yield () }}
  } yield ()

  /** A dirty worktree whose index already differs from the retained candidate
    * can still contain the old bytes. Require the actual comparison in that
    * mixed case; status alone is not evidence of a new source edit. */
  private[admission] def repairFormatChanged(indexChanged: Boolean, worktreeChanged: Boolean,
    currentEqualsPrevious: Option[Boolean]): Boolean =
    if (!worktreeChanged) indexChanged
    else if (!indexChanged) true
    else !currentEqualsPrevious.contains(true)

  private def _fresh_format_paths_c(store: Store, parent: O.Snapshot, observed: G.Observed,
    paths: Vector[String], previous: Option[O.Snapshot]): Consequence[Vector[String]] = {
    if (paths.isEmpty) Consequence.success(Vector.empty)
    else previous match {
      case None => Consequence.success(paths)
      case Some(snapshot) => for {
        index <- G.indexTreeC(store.core)
        before <- GitObjectId.parseC(snapshot.tree)
        after <- GitObjectId.parseC(index)
        changes <- if (snapshot.tree == index) Consequence.success(Vector.empty[org.goldenport.cncf.processexecution.GitTreeChange])
          else E.executeGitC(store.core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
        _ <- if (changes.map(_.path.value).distinct.size == changes.size) Consequence.unit
          else F.invalid("Formatting baseline has ambiguous indexed source changes")
        bypath = changes.map(c => c.path.value -> c).toMap
        dirty = observed.dirty.map(d => d.path -> d).toMap
        workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository"))
        selected <- paths.foldLeft(Consequence.success(Vector.empty[String])) { (prior, path) => for {
          values <- prior
          status <- dirty.get(path).map(Consequence.success).getOrElse(F.invalid("Formatting source is not in the actual dirty inventory"))
          change = bypath.get(path)
          worktree = status.worktree != ' '
          same <- if (!worktree || change.isEmpty) Consequence.success(None)
            else change.get.oldBlob match {
              case None => Consequence.success(Some(false))
              case Some(blob) if Set("100644", "100755")(change.get.oldMode) => for {
                priorBytes <- E.executeGitC(store.core, GitOperation.BlobContent(blob)).flatMap(_.valueC)
                file <- WorkspaceFilePath.parseC(path)
                actual <- WorkflowFileExecution.readBytesC(store.core, FileTarget(workspace), file, FileRepresentation.Identity)
                currentBytes <- actual.bytes.map(Consequence.success).getOrElse(F.invalid("Current repair source bytes are unavailable"))
              } yield Some(currentBytes == priorBytes.bytes)
              case _ => F.invalid("Formatting baseline is not a regular retained source file")
            }
        } yield if (repairFormatChanged(change.nonEmpty, worktree, same)) values :+ path else values }
        current <- store.inspectPinnedC(parent)
        finalIndex <- G.indexTreeC(store.core)
        _ <- if (current == observed && finalIndex == index) Consequence.unit
          else F.invalid("Formatting source changed while comparing its retained candidate")
      } yield selected
    }
  }

  /** Old source-history rows that contain an actual post-write hash can prove
    * later edits without reinterpreting their successful normalization. */
  private def _changed_reused_paths_c(core: ActionCall.Core, paths: Vector[String],
    entries: Vector[GoalPhaseSourceHistoryRecovery.CompletedPrefix]): Consequence[Vector[String]] = for {
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    selected <- paths.foldLeft(Consequence.success(Vector.empty[String])) { (prior, path) => for {
      values <- prior
      hashes = entries.filter(_.result.path == path).flatMap(_.result.change.map(_.after)).distinct
      _ <- if (hashes.size <= 1) Consequence.unit else F.invalid("Reused source has conflicting retained post-write hashes")
      changed <- hashes.headOption match {
        case None => Consequence.success(false)
        case Some(expected) => for {
          file <- WorkspaceFilePath.parseC(path)
          bytes <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), file, FileRepresentation.Identity)
          actual <- bytes.bytes.map(Consequence.success).getOrElse(F.invalid("Reused source bytes are unavailable"))
        } yield GoalPhaseNativeScalaCleanup.hashBytes(actual.toArray) != expected
      }
    } yield if (changed) values :+ path else values }
  } yield selected

  def ownershipC(session: F.Session, d: F.Declaration, core: ActionCall.Core, controller: O.State): Consequence[Unit] = for {
    actual <- G.observeC(core)
    owned = if (controller.releaseRepairActive) controller.plan.phaseOwnedPaths
      else controller.plan.steps(controller.cursor).ownedPaths
    root <- G.rootC(core)
    _ <- B.continuationC(core, controller.tipSnapshot, actual)
    parent <- GitObjectId.parseC(actual.head)
    pending <- E.executeGitC(core, GitOperation.PendingPaths(parent)).flatMap(_.valueC)
    after <- G.observeC(core)
    afterroot <- G.rootC(core)
    _ <- if (root == d.target.root.toString && afterroot == root && actual.branch == d.target.localBranch &&
        after.branch == actual.branch && after.head == actual.head && after.tree == actual.tree &&
        (if (controller.releaseRepairActive) controller.plan.phasePathsOwned(pending.map(_.value))
          else B.pathsOwned(pending.map(_.value), owned)) && B.scopedDirty(after.dirty, owned, false) &&
        (!controller.releaseRepairActive || _phase_dirty_owned(controller.plan, after.dirty))) Consequence.unit
      else F.invalid("actual repair crosses its original base, branch or selected Step ownership")
  } yield ()

  def retainedC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    recordingPaths: Vector[String] = Vector.empty,
    completedCandidates: Vector[Payload] = Vector.empty): Consequence[Saved] =
    retainedOptionC(session, d, core, from, controller, documentPolicy, recordingPaths, completedCandidates).flatMap(_.map(Consequence.success).getOrElse(
      F.invalid("review has no actual saved native candidate")))

  def retainedOptionC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    recordingPaths: Vector[String] = Vector.empty,
    completedCandidates: Vector[Payload] = Vector.empty,
    retainedOnly: Boolean = false,
    primaryRepair: Option[GoalPhasePrerequisitePrimaryRepair.Saved] = None,
    repairWindow: Option[GoalPhaseRepairProgress.WindowContinuation] = None,
    protectedStep: Option[H.StepSource] = None): Consequence[Option[Saved]] = for {
    _ <- documentPolicy.fold(Consequence.unit)(_.validateC(controller.plan, d.candidatePaths))
    _ <- GoalPhaseNativeFindingRecording.validatePathsC(recordingPaths, controller.plan, d.candidatePaths)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    store = new Store(adapter, session, from, controller, d, core, _ => Consequence.unit, documentPolicy, recordingPaths, completedCandidates,
      retainedOnly = retainedOnly, primaryRepair = primaryRepair, repairWindow = repairWindow, protectedStep = protectedStep)
    saved <- store.loadC("candidate").flatMap(_.fold(Consequence.success(Option.empty[Saved]))(
      value => store.completedC(value).map(Some(_))))
  } yield saved

  /** Describe an exact accepted repair frontier before candidate preparation.
    * No direction or UNKNOWN result is manufactured; Advance owns the effects.
    */
  def describeUnstartedWholePhaseC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, documentPolicy: Option[GoalPhaseDocumentProgress.Policy],
    recordingPaths: Vector[String], completedCandidates: Vector[Payload]): Consequence[org.goldenport.record.Record] = for {
    _ <- GoalPhaseWholePhaseCandidateRecovery.originalSourceC(controller, from)
    _ <- if (session.current == from && controller.releaseRepairActive && controller.candidate.isEmpty &&
        controller.checksReceipt.isEmpty && controller.reviewEvidence.isEmpty && controller.closureIntent.isEmpty &&
        controller.completed.size == controller.plan.steps.size) Consequence.unit
      else F.invalid("unstarted whole-Phase description requires the exact accepted release repair frontier")
    _ <- documentPolicy.fold(Consequence.unit)(_.validateC(controller.plan, d.candidatePaths))
    _ <- GoalPhaseNativeFindingRecording.validatePathsC(recordingPaths, controller.plan, d.candidatePaths)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    _ <- Vector("inspection", "stage-intent-0", "observation-intent", "candidate").foldLeft(Consequence.unit) {
      (prior, key) => prior.flatMap(_ => adapter.loadRetainedC(WorkflowMechanicalTransition.Reference(
        from.identity.value + ":ordered-candidate:" + from.revision.value + ":" + key, "1"))(
        using core.executionContext).flatMap(value => if (value.isEmpty) Consequence.unit
          else F.invalid("whole-Phase candidate preparation already exists; ordinary readiness cannot bypass it")))
    }
    store = new Store(adapter, session, from, controller, d, core, _ => Consequence.unit,
      documentPolicy, recordingPaths, completedCandidates)
    before <- store.inspectC
    continuation <- B.continuationC(core, store.base, before)
    parent <- B.parentC(store.base, continuation)
    _ <- store.inspectPinnedC(parent)
    index <- G.indexTreeC(core)
    evidence <- store.phaseEvidenceC(true)
    after <- store.inspectPinnedC(parent)
    afterindex <- G.indexTreeC(core)
    _ <- if (before == after && index == afterindex) Consequence.unit
      else F.invalid("whole-Phase readiness repository/index changed during observation")
  } yield GoalPhaseNativeMetadata.record(Json.obj(
    "schemaVersion" -> "sm-workflow.goal-phase-whole-phase-ready.v1".asJson,
    "sessionId" -> from.identity.value.asJson, "sourceRevision" -> from.revision.value.toString.asJson,
    "controller" -> GoalPhaseCandidateRecovery.controllerSnapshot(controller).asJson,
    "repository" -> GoalPhaseCandidateObservationContinuation.snapshot(d.target.root.toString, before, index).asJson,
    "continuation" -> continuation.asJson, "stepEvidence" -> evidence.asJson).deepDropNullValues)

  /** Load the original inspection through the same path/ownership admission as candidates. */
  def recoveryInspectionC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, documentPolicy: Option[GoalPhaseDocumentProgress.Policy],
    recordingPaths: Vector[String], completedCandidates: Vector[Payload],
    primaryRepair: Option[GoalPhasePrerequisitePrimaryRepair.Saved] = None,
    protectedStep: Option[H.StepSource] = None): Consequence[Saved] = for {
    _ <- if ((GoalPhaseSourceHistoryRecovery.releaseInspection(controller) && primaryRepair.isEmpty) ||
        (controller.stage == O.Stage.InspectCandidate && controller.cursor < controller.plan.steps.size &&
        controller.plan.steps(controller.cursor).ownedPaths.forall(path =>
          if (primaryRepair.nonEmpty) d.candidatePaths.exists(B.covers(_, path)) else d.candidatePaths.contains(path)) &&
        primaryRepair.forall(GoalPhasePrerequisitePrimaryRepair.reusableAt(_, controller)))) Consequence.unit
      else F.invalid("source history recovery requires its original inspection and unchanged path policy")
    _ <- documentPolicy.fold(Consequence.unit)(_.validateC(controller.plan, d.candidatePaths))
    _ <- GoalPhaseNativeFindingRecording.validatePathsC(recordingPaths, controller.plan, d.candidatePaths)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    store = new Store(adapter, session, from, controller, d, core, _ => Consequence.unit,
      documentPolicy, recordingPaths, completedCandidates, primaryRepair = primaryRepair, protectedStep = protectedStep)
    inspection <- store.loadC("inspection").flatMap(_.map(Consequence.success)
      .getOrElse(F.invalid("source history recovery has no exact saved original inspection")))
    candidate <- store.loadC("candidate")
    stageintent <- store.loadC("stage-intent-0")
    stageresult <- store.loadC("stage-result-0")
    _ <- if (candidate.isEmpty && stageintent.isEmpty && stageresult.isEmpty &&
        inspection.payload.stagedPaths.isEmpty && inspection.payload.candidate.isEmpty &&
        inspection.payload.changedPaths.isEmpty && inspection.payload.diff.isEmpty &&
        inspection.payload.stepEvidence.isEmpty &&
        inspection.payload.primaryPublicationRepair == primaryRepair.map(_.reuse)) Consequence.unit
      else F.invalid("source history recovery cannot cross any candidate or staging fact")
  } yield inspection

  private[admission] def verifyReleaseHistoryWorkspaceC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, target: GoalPhaseSourceHistoryRecovery.RecoveryTarget): Consequence[Unit] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    store = new Store(adapter, session, from, controller, d, core, _ => Consequence.unit,
      None, target.managementPaths, Vector.empty)
    actual <- store.inspectC
    _ <- store.verifyReleaseHistoryWorkspaceC(target, actual)
  } yield ()

  def advanceC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    from: InstanceRecord, controller: O.State, acknowledgement: String => Consequence[Unit],
    runValidation: Boolean = true,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    recordingPaths: Vector[String] = Vector.empty,
    completedCandidates: Vector[Payload] = Vector.empty,
    sourceHistoryRecovery: Option[GoalPhaseSourceHistoryRecovery.RecoveryTarget] = None,
    candidateObservation: Option[GoalPhaseCandidateRecovery.RecoveryTarget] = None,
    candidateObservationContinuation: Option[GoalPhaseCandidateObservationContinuation.Target] = None,
    wholePhaseCandidateRecovery: Option[GoalPhaseWholePhaseCandidateRecovery.Target] = None,
    dependencyAdmission: Option[GoalPhaseDependencyValidation.Admission] = None,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None,
    sourceHistoryNormalization: Option[GoalPhaseSourceHistoryNormalization.Target] = None,
    dependencySourceDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    dependencySourceScope: Option[GoalPhaseDependencySourceRevision.ScopeSuccessor] = None,
    primaryRepair: Option[GoalPhasePrerequisitePrimaryRepair.Saved] = None,
    reconstructionPrefixReuse: Option[GoalPhaseDevelopmentReconstruction.PrefixReuse] = None,
    repairWindow: Option[GoalPhaseRepairProgress.WindowContinuation] = None,
    protectedStep: Option[H.StepSource] = None): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
    whole <- Consequence.success(controller.cursor == controller.plan.steps.size)
    inspection = if (whole) "PhaseInspection" else "InspectCandidate"
    _ <- if (controller.stage.toString == inspection &&
        from.currentProgression.contains(ProgressionReference("phase." + inspection)))
      Consequence.unit else F.invalid("candidate has no actual admitted implementation successor")
    _ <- if (whole || controller.plan.steps(controller.cursor).ownedPaths.forall(path =>
        if (primaryRepair.nonEmpty) d.candidatePaths.exists(B.covers(_, path)) else d.candidatePaths.contains(path))) Consequence.unit
      else F.invalid("host has no fixed staging program for the selected Step coverage")
    _ <- documentPolicy.fold(Consequence.unit)(_.validateC(controller.plan, d.candidatePaths))
    _ <- GoalPhaseNativeFindingRecording.validatePathsC(recordingPaths, controller.plan, d.candidatePaths)
    _ <- dependencyAdmission.fold(Consequence.unit)(GoalPhaseNativeDependencyValidation.resolvedC(_, dependencyChain))
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    store = new Store(adapter, session, from, controller, d, core, acknowledgement, documentPolicy, recordingPaths, completedCandidates,
      sourceHistoryRecovery, dependencyAdmission = dependencyAdmission, dependencyChain = dependencyChain,
      sourceHistoryNormalization = sourceHistoryNormalization, dependencySourceDirection = dependencySourceDirection,
      dependencySourceScope = dependencySourceScope, primaryRepair = primaryRepair,
      reconstructionPrefixReuse = reconstructionPrefixReuse, repairWindow = repairWindow, protectedStep = protectedStep)
    complete <- store.loadC("candidate")
    reconstructed = _reconstructed_staging(store.dependencySourceDirection, store.from)
    selected <- complete match {
      case Some(value) => store.completedC(value)
      case None if candidateObservation.exists(_.stagePrelaunch.nonEmpty) =>
        _recover_primary_stage_c(store, candidateObservation.get)
      case None if wholePhaseCandidateRecovery.nonEmpty => _recover_whole_observation_c(store, wholePhaseCandidateRecovery.get)
      case None if store.initialSourceOrigin.nonEmpty => _initial_source_candidate_c(store)
      case None if reconstructed.nonEmpty =>
        reconstructed.map(_reconstructed_staged_candidate_c(store, _))
          .getOrElse(F.invalid("reconstructed staging is missing"))
      case None => candidateObservation match {
        case Some(target) => _recover_observation_c(store, target, candidateObservationContinuation)
        case None => _inspect_c(store)
      }
    }
    policy = if (whole) d.phaseValidationPolicy else d.validationPolicy
    wire <- if (runValidation && selected.payload.candidate.nonEmpty && policy.nonEmpty)
      GoalPhaseNativeValidation.advanceC(session, d, core, selected, controller, acknowledgement,
        documentPolicy = documentPolicy, recordingPaths = recordingPaths, dependencyChain = dependencyChain)
    else if (runValidation && selected.payload.candidate.nonEmpty &&
        session.current.revision.value > selected.record.revision.value)
      F.invalid("advanced validation has lost its actual host policy")
    else F.waitC(selected.record, if (whole) "Whole-Phase candidate inspection" else "Ordered Step candidate inspection",
      if (selected.payload.candidate.nonEmpty)
        "Actual selected candidate tree and diff are saved. Native checks, independent review and Step/Phase closure remain unfinished."
      else selected.payload.hygiene.map(h => "Commit hygiene mode=" + h.mode + ": " + h.diagnostic).getOrElse(
        "A native candidate effect has no recorded completed candidate. Its uncertainty is retained; no automatic replay is granted."))
  } yield wire

  private def _reconstructed_staging(direction: Option[GoalPhaseDependencySourceRevision.Direction],
    from: InstanceRecord): Option[GoalPhaseDevelopmentReconstruction.Payload] =
    direction.filter(value => value.target.generation < Long.MaxValue &&
      value.target.sourceRevision.toLongOption.contains(from.revision.value - 1))
      .flatMap(_.target.canonicalOrigin.flatMap(_.inspectionFrontier))
      .map(_.reconstruction).filter(_.stagedPrimary.nonEmpty)

  private def _reconstructed_staged_candidate_c(store: Store,
    reconstruction: GoalPhaseDevelopmentReconstruction.Payload): Consequence[Saved] = for {
    direction <- store.dependencySourceDirection.map(Consequence.success)
      .getOrElse(F.invalid("completed staging requires the current canonical dependency Direction"))
    primary <- reconstruction.stagedPrimary.map(Consequence.success)
      .getOrElse(F.invalid("completed staging reconstruction is absent"))
    _ <- if (!store.whole && store.dependencyAdmission.isEmpty && store.primaryRepair.isEmpty &&
        direction.target.proposal.mode == "committed" && store.controller.generation == direction.target.generation + 1 &&
        store.controller.plan == direction.target.plan && store.d.candidatePaths == reconstruction.candidatePaths &&
        primary.paths.forall(store.ownedPaths.contains)) Consequence.unit
      else F.invalid("current staged candidate crosses the selected Plan, paths or committed dependency")
    existing <- store.loadC("reconstructed-primary-staging")
    _ <- if (existing.isEmpty) Consequence.unit
      else F.invalid("reconstructed candidate has retained progress without a complete observation")
    observed <- GoalPhaseDevelopmentReconstruction.observeC(store.d, store.core)
    _ <- if (observed == reconstruction.observation) Consequence.unit
      else F.invalid("primary source changed after completed staging reconstruction")
    actual <- store.inspectC
    source <- store.continuationC(actual)
    (qualifiedbase, continuation) = source
    previous = Payload(store.from.revision.value.toString, store.scopeIdentity,
      primary.paths, primary.paths, None, Vector.empty, None, continuation,
      dependencySourceDirection = Some(direction), dependencySourceScope = store.dependencySourceScope,
      qualifiedStepBase = qualifiedbase)
    parent <- store.candidateParentC(previous)
    _ <- if (parent == O.Snapshot(observed.head, observed.tree)) Consequence.unit
      else F.invalid("reconstructed primary candidate changed its observed parent")
    _ <- GoalPhaseDependencySourceRevision.beforeInspectionC(store.core, direction,
      store.controller.generation, store.dependencySourceScope)
    linked <- store.saveC("reconstructed-primary-staging", store.from, previous)
    captured <- GoalPhaseDependencySourceRevision.captureC(store.core, store.controller, linked,
      store.loadC, store.saveC, store.acknowledgeC, store.dependencyChain)
    result <- _observe_c(store, captured, parent, Some(observed.indexTree), Some(
      GoalPhaseCandidateObservationContinuation.RepositorySnapshot(observed.root, observed.branch,
        observed.head, observed.tree, observed.dirty, observed.indexTree)))
  } yield result

  /** An exact new Human target selects the current index. This records a
    * provenance relation, not new successes for old normalization/staging. */
  private def _initial_source_candidate_c(store: Store): Consequence[Saved] = for {
    direction <- store.dependencySourceDirection.map(Consequence.success).getOrElse(F.invalid("missing initial source direction"))
    origin <- store.initialSourceOrigin.map(Consequence.success).getOrElse(F.invalid("initial source effects are no longer reusable"))
    _ <- if (!store.whole && store.dependencyAdmission.isEmpty && store.dependencySourceScope.isEmpty &&
        store.primaryRepair.isEmpty && store.controller.plan == direction.target.plan &&
        store.controller.base == direction.target.primaryBase && store.controller.completed == direction.target.completed &&
        GoalPhaseRepairProgress.snapshot(store.controller) == direction.target.repairProgress &&
        store.scopeIdentity == direction.target.step && store.session.participantIdentity == direction.participant &&
        store.from.revision.value > direction.target.pendingRevision.toLong) Consequence.unit
      else F.invalid("initial source effects cross their exact first candidate generation or native context")
    _ <- GoalPhaseDependencySourceRevision.initialApplicableC(store.core, store.d, direction)
    _ <- GoalPhaseDependencySourceRevision.preflightC(store.core, direction, None)
    existing <- store.loadC("initial-source-primary-effects")
    _ <- if (existing.isEmpty) Consequence.unit else F.invalid("initial source candidate has retained progress; unknown effects are never replayed")
    old = origin.lineage.recovery
    last = old.stagingPrefix.last
    payload = last.result.copy(sourceRevision = store.from.revision.value.toString,
      dependencyAdmission = None, dependencyStaged = Vector.empty, dependency = None, dependencyOrigin = None,
      dependencySourceDirection = Some(direction), dependencySourceGuard = None, dependencySourceStages = Vector.empty,
      dependencySourceCapture = None, dependencySourceScope = None,
      initialSourceEffects = Some(ContextReference(last.resultIdentity, last.resultRevision)))
    _ <- if (GoalPhaseDependencySourceRevision.candidateValid(payload)) Consequence.unit
      else F.invalid("initial source effect provenance differs from its authenticated original prefix")
    linked <- store.saveC("initial-source-primary-effects", store.from, payload)
    captured <- GoalPhaseDependencySourceRevision.captureC(store.core, store.controller, linked,
      store.loadC, store.saveC, store.acknowledgeC)
    actual <- GoalPhaseDependencySourceRevision.currentPrimaryC(store.core, store.d, origin.lineage)
    _ <- if (actual == origin.currentPrimary) Consequence.unit
      else F.invalid("current primary drifted after initial source capture")
    parent <- store.candidateParentC(payload)
    result <- _observe_c(store, captured, parent, Some(origin.currentPrimary.repository.indexTree),
      Some(origin.currentPrimary.repository))
  } yield result

  private def _inspect_c(store: Store): Consequence[Saved] = for {
    historical <- store.primaryRepair.fold(Consequence.success(false)) { saved =>
      val previous = saved.fact.failure.candidate
      if (store.dependencySourceDirection == previous.dependencySourceDirection &&
          store.dependencySourceScope == previous.dependencySourceScope) Consequence.success(true)
      else if (previous.dependencySourceCapture.exists(GoalPhasePrerequisitePrimaryRepair.sourceSuccessorValid(_,
          store.dependencySourceDirection, store.dependencySourceScope))) Consequence.success(false)
      else if (GoalPhasePrerequisitePrimaryRepair.canonicalSelectionValid(saved, store.dependencySourceDirection,
          store.dependencySourceScope, store.controller, store.repairWindow, Some(store.from))) Consequence.success(false)
      else F.invalid("Primary repair source selection has no authenticated historical or successor relation")
    }
    _ <- if (historical) store.primaryRepair.get.fact.failure.candidate.dependencySourceCapture
      .fold(Consequence.unit)(GoalPhaseDependencySourceRevision.freshnessC(store.core, _))
      else store.dependencySourceDirection match {
        case Some(direction) => GoalPhaseDependencySourceRevision.beforeInspectionC(store.core, direction,
          store.controller.generation, store.dependencySourceScope)
        case None if store.dependencySourceScope.nonEmpty => F.invalid("source scope has no exact adopted direction")
        case None => Consequence.unit
      }
    actual <- store.inspectC
    _ <- if (store.whole) store.sourceHistoryNormalization.fold(Consequence.unit)(selected =>
      store.verifyReleaseHistoryWorkspaceC(selected.recovery, actual))
      else Consequence.unit
    paths <- if (store.primaryRepair.nonEmpty) GoalPhasePrerequisitePrimaryRepair.repairSelectionC(store.d.candidatePaths,
      store.ownedPaths, actual.dirty, store.primaryRepair.get.fact.failure.excludedDirty)
      else Consequence.success(store.dirtySelection(actual))
    _ <- if (store.primaryRepair.nonEmpty) primaryRepairPreflightC(store.core, store.d.candidatePaths, paths)
      else if (!store.whole) _preflight_staging_c(store, paths)
      else Consequence.unit
    reused <- store.reusePrefixC
    source <- store.continuationC(actual)
    (qualifiedbase, continuation) = source
    historypaths = if (store.whole && !store.controller.releaseRepairActive) Vector.empty[String] else actual.dirty.filter(p =>
      p.index != 'D' && p.worktree != 'D' && paths.exists(_covers(_, p.path)) &&
        store.pathsOwned(Vector(p.path))).map(_.path).distinct
    fresh = Payload(store.from.revision.value.toString, store.scopeIdentity,
      paths, Vector.empty, None, Vector.empty, None, continuation,
      dependencyAdmission = store.dependencyAdmission, dependencySourceDirection = store.dependencySourceDirection,
      dependencySourceScope = store.dependencySourceScope, qualifiedStepBase = qualifiedbase)
    parent <- store.candidateParentC(fresh)
    _ <- store.inspectPinnedC(parent)
    history <- GoalPhaseNativeSourceHistory.prepareC(store.core, historypaths.filterNot(reused.contains))
    initial = store.primaryRepair.fold(fresh) { saved =>
      val previous = saved.fact.failure.candidate
      if (!historical) fresh.copy(primaryPublicationRepair = Some(saved.reuse))
      else fresh.copy(dependencyAdmission = previous.dependencyAdmission, dependencyStaged = previous.dependencyStaged,
        dependency = previous.dependency, dependencyOrigin = previous.dependencyOrigin,
        dependencySourceDirection = previous.dependencySourceDirection, dependencySourceGuard = previous.dependencySourceGuard,
        dependencySourceStages = previous.dependencySourceStages, dependencySourceCapture = previous.dependencySourceCapture,
        dependencySourceScope = previous.dependencySourceScope, primaryPublicationRepair = Some(saved.reuse))
    }
    _ <- store.reusedCaptureC(initial)
    toolcleanup = !store.whole && store.primaryRepair.isEmpty && reused.isEmpty
    _ <- if (toolcleanup) GoalPhaseNativeScalaCleanup.readyC(store.core, store.d.target.root,
        store.from.identity.value + ":ordered-candidate:" + store.from.revision.value, historypaths)
      else Consequence.unit
    selected <- store.saveC("inspection", store.from, initial)
    _ <- if (store.whole) store.acknowledgeC("goal-whole-phase-candidate-inspected") else Consequence.unit
    trackcleanup = toolcleanup && store.from.causation.value == DeterministicRepair.applyResultCause &&
      GoalPhaseNativeScalaCleanup.configured(store.core)
    preflight = () => store.inspectPinnedC(parent).map(_ => ())
    cleaned <- if (toolcleanup) GoalPhaseNativeScalaCleanup.cleanupC(store.session, store.d, store.core, store.from,
      selected.record, store.scopeIdentity, historypaths, preflight) else Consequence.success(selected.record)
    organized <- if (toolcleanup && store.dependencySourceDirection.isEmpty && store.dependencyAdmission.isEmpty)
      GoalPhaseNativeScalaCleanup.organizeImportsC(store.session, store.d, store.core, store.from,
        cleaned, store.plan, store.scopeIdentity, historypaths, () => store.inspectPinnedC(parent))
      else Consequence.success(cleaned)
    normalized <- GoalPhaseNativeSourceHistory.advanceC(store.session, store.d, store.core, store.from,
      organized, store.controller, store.scopeIdentity, store.inspectionStage, history, store.acknowledgeC, trackcleanup)
    formattingPaths <- if (store.whole) Consequence.success(Vector.empty[String])
      else if (store.primaryRepair.isEmpty && reused.isEmpty) Consequence.success(historypaths)
      else for {
        current <- store.inspectPinnedC(parent)
        previous = store.primaryRepair.flatMap(_.fact.failure.candidate.candidate).orElse(store.controller.candidate)
        fresh = current.dirty.filter(p => p.index != 'D' && p.worktree != 'D' &&
          paths.exists(_covers(_, p.path)) && store.pathsOwned(Vector(p.path)) &&
          (!reused.contains(p.path) || previous.nonEmpty) &&
          GoalPhaseNativeScalaCleanup.boundedFormatterPath(p.path)).map(_.path).distinct
        changed <- _fresh_format_paths_c(store, parent, current, fresh, previous)
        reusedEntries = store.reconstructionPrefixReuse.toVector.flatMap(_.target.completedPrefix) ++
          store.sourceHistoryRecovery.toVector.flatMap(_.completedPrefix)
        changedReused <- if (previous.nonEmpty) Consequence.success(Vector.empty[String])
          else _changed_reused_paths_c(store.core, current.dirty.filter(d => d.index != 'D' && d.worktree != 'D')
            .map(_.path).filter(reused.contains), reusedEntries)
        stable <- store.inspectPinnedC(parent)
        _ <- if (stable == current) Consequence.unit else F.invalid("Reused source changed while comparing retained history")
      } yield (changed ++ changedReused.filter(path => paths.exists(_covers(_, path)) &&
        store.pathsOwned(Vector(path)) && GoalPhaseNativeScalaCleanup.boundedFormatterPath(path))).distinct
    formatHistory <- if (reused.nonEmpty && formattingPaths.exists(reused.contains))
      GoalPhaseNativeSourceHistory.prepareC(store.core, formattingPaths) else Consequence.success(history)
    formatted <- if (formattingPaths.nonEmpty) GoalPhaseNativeScalaCleanup.formatC(store.session, store.d, store.core, store.from,
      normalized, store.scopeIdentity, formattingPaths, preflight, formatHistory) else Consequence.success(normalized)
    staged <- _stage_primary_c(store, selected.copy(record = formatted), parent)
    candidate <- _capture_after_staging_c(store, staged, parent, historical)
  } yield candidate

  private def _recover_primary_stage_c(store: Store,
    target: GoalPhaseCandidateRecovery.RecoveryTarget): Consequence[Saved] = for {
    prelaunch <- target.stagePrelaunch.map(Consequence.success)
      .getOrElse(F.invalid("First primary stage recovery has no admitted target"))
    _ <- if (GoalPhaseCandidateRecovery.validTarget(target) && GoalPhaseStagePrelaunchRecovery.authorized(prelaunch) &&
        !store.whole && store.primaryRepair.isEmpty && store.session.current == store.from &&
        store.scopeIdentity == target.inspection.step && store.d.candidatePaths == target.candidatePaths &&
        GoalPhaseCandidateRecovery.controllerSnapshot(store.controller) == target.controller &&
        store.from.identity.value == target.sessionId && store.session.participantIdentity == target.participant &&
        store.from.definition.workflowIdentity.value == target.definitionIdentity &&
        store.from.definition.workflowRevision.value == target.definitionRevision &&
        store.from.revision.value == target.frontierRevision.toLong + 1 &&
        store.from.causation.value == "ordered-candidate-recovery:" + target.sourceRevision &&
        store.dependencyAdmission == target.inspection.dependencyAdmission &&
        store.dependencySourceDirection == target.inspection.dependencySourceDirection &&
        store.dependencySourceScope == target.inspection.dependencySourceScope) Consequence.unit
      else F.invalid("First primary stage recovery crosses its admitted native inspection or ownership")
    parent <- store.candidateParentC(target.inspection)
    prepared = GoalPhaseCandidateRecovery.preparedPayload(target)
    actual <- GoalPhaseStagePrelaunchRecovery.observeC(store.core, target.root, target.branch, parent,
      prepared.selectedPaths, prepared.stagedPaths)
    _ <- if (actual == (prelaunch.repository -> prelaunch.files)) Consequence.unit
      else F.invalid("First primary stage recovery source changed after independent admission")
    payload = prepared.copy(sourceRevision = store.from.revision.value.toString)
    selected <- store.saveC("inspection", store.from, payload)
    staged <- _stage_primary_c(store, selected, parent)
    result <- _capture_after_staging_c(store, staged, parent, false)
  } yield result

  private def _stage_primary_c(store: Store, selected: Saved, parent: O.Snapshot, namespace: String = "",
    indexed: Set[String] = Set.empty): Consequence[Saved] =
    selected.payload.selectedPaths.zipWithIndex.foldLeft(Consequence.success(selected)) {
      case (prior, (path, index)) => prior.flatMap { current =>
        if (current.payload.stagedPaths.size != index) Consequence.success(current)
        else for {
          observed <- store.inspectPinnedC(parent)
          _ <- if (namespace.isEmpty) Consequence.unit
            else _current_indexed_c(observed.dirty, current.payload.selectedPaths, index).flatMap { actual =>
              if (actual.toSet == (indexed ++ current.payload.stagedPaths)) Consequence.unit
              else F.invalid("Selected index changed during current staging")
            }
          prepared <- store.saveC(namespace + "stage-intent-" + index, current.record, current.payload)
          _ <- store.acknowledgeC("goal-candidate-prepared:" + path)
          _ <- if (alreadyIndexed(path, observed.dirty) || store.primaryRepair.exists(saved => GoalPhasePrerequisitePrimaryRepair.stagedRemovalObserved(
            store.d.candidatePaths, store.ownedPaths, current.payload.selectedPaths, observed.dirty,
            saved.fact.failure.excludedDirty, path))) store.acknowledgeC("goal-candidate-observed:" + path)
            else for {
              ordinal <- Consequence.success(store.d.candidatePaths.indexOf(path) + 1)
              actual <- if (ordinal > 0) {
                E.stageGoalCandidateC(store.core, ordinal, path) match {
                  case failed @ Consequence.Failure(reason) if namespace.isEmpty && !store.whole &&
                      store.primaryRepair.isEmpty && E.firstStageProgramUnavailable(reason) =>
                    GoalPhaseStagePrelaunchRecovery.recordC(store.session, store.d, store.core, store.from,
                      prepared.record, index, "goal-path-" + ordinal, reason.displayMessage).flatMap(_ => failed)
                  case result => result
                }
              } else if (store.primaryRepair.nonEmpty) primaryRepairSelectionC(store.d.candidatePaths, path).flatMap(selection =>
                  E.executeSelectedGitC(store.core, GitOperation.StageSelectedAll(selection.identity), selection, "sm-workflow-repository"))
                else F.invalid("Candidate refined staging requires its actual retained primary repair")
              _ <- store.acknowledgeC("goal-candidate-executed:" + path)
              _ <- actual.valueC
            } yield ()
          recorded <- store.saveC(namespace + "stage-result-" + index, prepared.record,
            current.payload.copy(stagedPaths = current.payload.stagedPaths :+ path))
          _ <- store.acknowledgeC("goal-candidate-recorded:" + path)
        } yield recorded
      }
    }

  private def _capture_after_staging_c(store: Store, staged: Saved, parent: O.Snapshot,
    historical: Boolean): Consequence[Saved] = for {
    legacy <- if (store.primaryRepair.nonEmpty) Consequence.success(staged)
      else GoalPhaseNativeDependencyValidation.captureC(store.core, store.controller, staged,
        store.loadC, store.saveC, store.acknowledgeC, store.dependencyChain)
    dependency <- if (historical) Consequence.success(legacy)
      else GoalPhaseDependencySourceRevision.captureC(store.core, store.controller, legacy,
        store.loadC, store.saveC, store.acknowledgeC, store.dependencyChain)
    prepared <- if (store.whole && store.controller.releaseRepairActive) _release_hygiene_c(store, dependency, parent)
      else Consequence.success(dependency)
    candidate <- if (prepared.payload.hygiene.exists(h => Set("diagnostic", "remaining-findings")(h.outcome)))
      Consequence.success(prepared)
      else if (prepared.payload.stagedPaths == prepared.payload.selectedPaths) _observe_c(store, prepared, parent)
      else Consequence.success(staged)
  } yield candidate

  /** Release preparation precedes capture/checks/review, keeping the accepted
    * release candidate exact. Its original suffix plan is retained before writes.
    */
  private def _release_hygiene_c(store: Store, staged: Saved, parent: O.Snapshot): Consequence[Saved] = for {
    finished <- store.loadC("commit-hygiene-result")
    previous <- store.loadC("commit-hygiene-plan")
    prepared <- finished.orElse(previous) match {
      case Some(value) => Consequence.success(value)
      case None => for {
        id <- GitObjectId.parseC(parent.head)
        check <- E.executeGitC(store.core, GitOperation.CheckPendingIndex(id)).flatMap(_.valueC)
        plan <- CommitHygiene.planC(store.core, store.d.commitHygieneMode, check,
          store.ownedPaths, store.d.candidatePaths, parent.tree)
        saved <- store.saveC("commit-hygiene-plan", staged.record, staged.payload.copy(hygiene = Some(plan)))
      } yield saved
    }
    result <- prepared.payload.hygiene match {
      case Some(plan) if plan.outcome == "planned" => for {
        _ <- store.inspectPinnedC(parent)
        _ <- CommitHygiene.applyC(store.core, plan)
        id <- GitObjectId.parseC(parent.head)
        check <- E.executeGitC(store.core, GitOperation.CheckPendingIndex(id)).flatMap(_.valueC)
        saved <- store.saveC("commit-hygiene-result", prepared.record, prepared.payload.copy(hygiene = Some(plan.copy(
          outcome = if (check.findingKeys.isEmpty) "corrected" else "remaining-findings",
          findings = check.findingKeys.toVector.sorted,
          diagnostic = if (check.findingKeys.isEmpty) "Release CML preparation rechecked cleanly before candidate capture"
            else "One release CML preparation pass completed; remaining findings prevent commit"))))
      } yield saved
      case _ => Consequence.success(prepared)
    }
  } yield result

  /** Whole-Phase recovery never repeats preparation, source normalization or staging. */
  private def _recover_whole_observation_c(store: Store,
    target: GoalPhaseWholePhaseCandidateRecovery.Target): Consequence[Saved] = for {
    _ <- if (store.whole && GoalPhaseWholePhaseCandidateRecovery.validTarget(target) &&
        target.controller == GoalPhaseCandidateRecovery.controllerSnapshot(store.controller) &&
        target.sessionId == store.from.identity.value && target.participant == store.session.participantIdentity &&
        target.definitionIdentity == store.from.definition.workflowIdentity.value &&
        target.definitionRevision == store.from.definition.workflowRevision.value &&
        target.root == store.d.target.root.toString && target.branch == store.d.target.localBranch &&
        target.candidatePaths == store.d.candidatePaths && target.managementPaths == store.managementPaths &&
        target.documentPolicy == store.documentPolicy && target.recordingPaths == store.recordingPaths &&
        target.completedCandidates == store.completedCandidates &&
        store.from.revision.value == target.frontierRevision.toLong + 1 &&
        store.from.causation.value == "ordered-whole-phase-candidate-recovery:" + target.sourceRevision &&
        store.session.current == store.from) Consequence.unit
      else F.invalid("whole-Phase remaining observation crosses its exact independent direction or controller")
    prefix <- acceptedCandidatesC(store.controller, target.completedCandidates)
    _ <- if (target.acceptedStepBases == GoalPhaseWholePhaseCandidateRecovery.recoveryStepBases(store.controller, prefix))
      Consequence.unit else F.invalid("whole-Phase remaining observation crosses its admitted Step bases")
    existing <- store.loadC("observation-intent")
    saved <- existing match {
      case Some(value) => Consequence.success(value)
      case None => for {
        payload <- Consequence.success(target.stagingPrefix.lastOption.map(_.result).getOrElse(target.inspection)
          .copy(sourceRevision = store.from.revision.value.toString))
        intent <- store.saveC("observation-intent", store.from, payload)
        _ <- store.acknowledgeC("goal-whole-phase-candidate-observation-prepared")
        _ <- GoalPhaseWholePhaseCandidateRecovery.requirePolicyC(store.d, store.core, target)
        actual <- GoalPhaseWholePhaseCandidateRecovery.observeRepositoryC(store.core, target)
        _ <- if (actual == target.repository) Consequence.unit
          else F.invalid("whole-Phase approved repository/index snapshot changed")
        prepared <- target.releasePreparation match {
          case None => Consequence.success(intent)
          case Some(preparation) => for {
            parent <- GitObjectId.parseC(store.base.head)
            check <- E.executeGitC(store.core, GitOperation.CheckPendingIndex(parent)).flatMap(_.valueC)
            _ <- if (check.findingKeys.isEmpty) Consequence.unit
              else F.invalid("release remaining observation requires a clean index without hygiene corrections")
            hygiene = CommitHygiene.Record(preparation.hygieneMode, "clean", Vector.empty, Vector.empty,
              "Release pending index checked cleanly before the independently authorized candidate observation")
            saved <- store.saveC("commit-hygiene-plan", intent.record, intent.payload.copy(hygiene = Some(hygiene)))
            _ <- store.inspectPinnedC(store.base)
            recheck <- E.executeGitC(store.core, GitOperation.CheckPendingIndex(parent)).flatMap(_.valueC)
            _ <- if (recheck.findingKeys.isEmpty && hygiene.corrections.isEmpty) Consequence.unit
              else F.invalid("release pending index no longer clean; fresh observation intent remains unresolved")
          } yield saved
        }
        result <- _observe_c(store, prepared, store.base, Some(actual.indexTree), Some(actual))
      } yield result
    }
  } yield saved

  /** Persist before the first File/Git observation; an unresolved fresh intent is never replayed. */
  private def _recover_observation_c(store: Store, target: GoalPhaseCandidateRecovery.RecoveryTarget,
    continuation: Option[GoalPhaseCandidateObservationContinuation.Target]): Consequence[Saved] = for {
    _ <- if (!store.whole && GoalPhaseCandidateRecovery.validTarget(target) && GoalPhaseCandidateRecovery.observationAllowed(target) &&
        target.inspection.dependencyAdmission == store.dependencyAdmission &&
        target.controller == GoalPhaseCandidateRecovery.controllerSnapshot(store.controller) &&
        target.sessionId == store.from.identity.value && target.participant == store.session.participantIdentity &&
        target.definitionIdentity == store.from.definition.workflowIdentity.value &&
        target.definitionRevision == store.from.definition.workflowRevision.value &&
        target.root == store.d.target.root.toString && target.branch == store.d.target.localBranch &&
        target.candidatePaths == store.d.candidatePaths && target.managementPaths == store.managementPaths &&
        (continuation match {
          case None => store.from.revision.value == target.frontierRevision.toLong + 1 &&
            store.from.causation.value == "ordered-candidate-recovery:" + target.sourceRevision
          case Some(value) => GoalPhaseCandidateObservationContinuation.validTarget(value) && value.original == target &&
            store.from.revision.value == value.frontierRevision.toLong + 1 &&
            store.from.causation.value == "ordered-candidate-observation-continuation:" + value.directionSourceRevision
        }) &&
        store.session.current == store.from) Consequence.unit
      else F.invalid("candidate observation crosses its exact admitted direction or controller")
    existing <- store.loadC("observation-intent")
    result <- existing match {
      case Some(value) => Consequence.success(value)
      case None => for {
        parent <- store.candidateParentC(target.inspection)
        payload = continuation.map(GoalPhaseCandidateObservationContinuation.preparedPayload)
          .getOrElse(GoalPhaseCandidateRecovery.preparedPayload(target)).copy(sourceRevision = store.from.revision.value.toString)
        intent <- store.saveC("observation-intent", store.from, payload)
        _ <- store.acknowledgeC("goal-candidate-observation-prepared")
        budget <- org.goldenport.cncf.processexecution.GitDiffParameters.resolveC(store.core.executionContext)
        _ <- if (continuation.forall(_.maximumDiffBytes == budget)) Consequence.unit
          else F.invalid("candidate observation continuation selected CNCF diff budget changed")
        snapshot <- continuation match {
          case None => Consequence.success(Option.empty[GoalPhaseCandidateObservationContinuation.RepositorySnapshot])
          case Some(value) => GoalPhaseCandidateObservationContinuation.observeRepositoryC(store.core, target).flatMap { actual =>
            if (actual == value.repository) Consequence.success(Some(actual))
            else F.invalid("candidate observation continuation approved repository/index snapshot changed")
          }
        }
        _ <- continuation.flatMap(_.dependencyRepository).fold(Consequence.unit) { captured =>
          payload.dependencyAdmission.map(a => GoalPhaseNativeDependencyValidation.snapshotC(store.core, a, store.dependencyChain).flatMap { actual =>
            if (actual == captured) Consequence.unit else F.invalid("authorized dependency repository/index snapshot changed")
          }).getOrElse(F.invalid("dependency snapshot has no admitted subject"))
        }
        dependency <- if (payload.dependency.nonEmpty) payload.dependency.fold(Consequence.success(intent))(capture =>
          GoalPhaseNativeDependencyValidation.freshnessC(store.core, capture, store.dependencyChain).map(_ => intent))
          else if (payload.dependencyAdmission.nonEmpty) GoalPhaseNativeDependencyValidation.observeC(
            store.core, store.controller, intent, target.sourceRevision, store.saveC, store.acknowledgeC, store.dependencyChain)
          else Consequence.success(intent)
        before <- store.inspectPinnedC(parent)
        _ <- if (B.scopedDirty(before.dirty, payload.selectedPaths, true)) Consequence.unit
          else F.invalid("recovered candidate has changed selected worktree or index ownership")
        tree <- G.indexTreeC(store.core)
        _ <- GoalPhaseNativeSourceHistory.verifyCandidatePrefixC(store.core, target)
        after <- store.inspectPinnedC(parent)
        aftertree <- G.indexTreeC(store.core)
        _ <- if (after == before && tree == aftertree) Consequence.unit
          else F.invalid("candidate repository or index changed while checking saved history")
        saved <- _observe_c(store, dependency, parent, Some(tree), snapshot)
      } yield saved
    }
  } yield result

  /** Shared remaining post-staging observation. Recovery never enters the setup/staging loop. */
  private def _observe_c(store: Store, staged: Saved, parent: O.Snapshot,
    expectedIndex: Option[String] = None,
    expectedSnapshot: Option[GoalPhaseCandidateObservationContinuation.RepositorySnapshot] = None): Consequence[Saved] = for {
      _ <- staged.payload.dependency.fold(Consequence.unit)(GoalPhaseNativeDependencyValidation.freshnessC(store.core, _, store.dependencyChain))
      _ <- staged.payload.dependencySourceCapture.fold(Consequence.unit)(GoalPhaseDependencySourceRevision.freshnessC(store.core, _))
      actual <- store.inspectPinnedC(parent)
      _ <- if (store.scopedDirty(actual.dirty, true)) Consequence.unit
        else F.invalid("candidate has unstaged or unsupported native changes")
      tree <- G.indexTreeC(store.core)
      _ <- if (expectedIndex.forall(_ == tree)) Consequence.unit
        else F.invalid("candidate index changed before remaining observation")
      _ <- if (expectedSnapshot.forall(_ == GoalPhaseCandidateObservationContinuation.snapshot(
          store.d.target.root.toString, actual, tree))) Consequence.unit
        else F.invalid("candidate approved repository/index snapshot changed before remaining observation")
      management <- if (store.whole && !store.controller.releaseRepairActive && store.managementPaths.nonEmpty) for {
        tip <- GitObjectId.parseC(parent.head)
        pending <- E.executeGitC(store.core, GitOperation.PendingPaths(tip)).flatMap(_.valueC)
        paths = pending.map(_.value)
        _ <- if (paths.distinct == paths && paths.forall(store.managementPaths.contains) &&
            paths.forall(staged.payload.stagedPaths.contains)) Consequence.unit
          else F.invalid("whole-Phase management delta crosses actual selected source staging")
      } yield paths else Consequence.success(Vector.empty[String])
      actualparent <- GitObjectId.parseC(parent.head)
      global <- E.executeGitC(store.core, GitOperation.PendingPaths(actualparent)).flatMap(_.valueC)
      _ <- if (store.indexPathsOwned(global.map(_.value))) Consequence.unit
        else F.invalid("candidate index crosses actual selected ownership")
      diffbase <- GitObjectId.parseC(staged.payload.qualifiedStepBase.map(_.snapshot.head).getOrElse(
        if (store.whole && !store.scopedPhase && staged.payload.continuation.isEmpty)
          store.controller.base.head else parent.head))
      nativepaths <- E.executeGitC(store.core, GitOperation.PendingPaths(diffbase)).flatMap(_.valueC)
      pendingpaths = nativepaths.map(_.value)
      _ <- if (store.pathsOwned(pendingpaths)) Consequence.unit
        else F.invalid("candidate diff crosses selected Step ownership")
      _ <- if (staged.payload.qualifiedStepBase.forall(_ => global.nonEmpty && pendingpaths.nonEmpty))
        Consequence.unit else F.invalid("Protected Step checkpoint requires both a pending index delta and a combined Step diff")
      nativediff <- E.executeGitC(store.core, GitOperation.PendingDiff(diffbase)).flatMap(_.valueC)
      evidence <- store.phaseEvidenceC(staged.payload.continuation.nonEmpty)
      paths = (evidence.toVector.flatten.flatMap(e => e.changedPaths ++ e.eofCorrections) ++ pendingpaths).distinct
      diff = (evidence.toVector.flatten.map(e => e.diff + (if (e.eofCorrections.isEmpty) "" else
        "\nNative Step commit " + e.commit.identity + " includes permitted EOF corrections after review: " + e.eofCorrections.mkString(", ") + "\n")) :+ nativediff.text).mkString("\n")
      _ <- if (!nativediff.isBinary) Consequence.unit
        else F.invalid("candidate diff is binary")
      after <- store.inspectPinnedC(parent)
      aftertree <- G.indexTreeC(store.core)
      _ <- if (after == actual && aftertree == tree && store.scopedDirty(after.dirty, true)) Consequence.unit
        else F.invalid("candidate branch, root, parent, ownership or index changed during observation")
      _ <- staged.payload.dependency.fold(Consequence.unit)(GoalPhaseNativeDependencyValidation.freshnessC(store.core, _, store.dependencyChain))
      _ <- staged.payload.dependencySourceCapture.fold(Consequence.unit)(GoalPhaseDependencySourceRevision.freshnessC(store.core, _))
      snapshot = O.Snapshot(actual.head, tree)
      payload = staged.payload.copy(candidate = Some(snapshot), changedPaths = paths, diff = Some(diff), stepEvidence = evidence)
      _ <- if (!store.whole || (if (store.controller.releaseRepairActive)
        global.isEmpty == (snapshot.tree == parent.tree)
        else management.isEmpty == (snapshot.tree == parent.tree))) Consequence.unit
        else F.invalid("whole-Phase management paths contradict the actual index tree")
      inspected <- observedStateC(store.controller, payload, store.documentPolicy, store.recordingPaths)
      _ <- if (inspected.stage.toString == store.validationStage &&
          domain.statemachine.GoalPhaseRunLifecycle.permits(store.inspectionStage,
            if (store.whole) "phase-candidate-observed" else "candidate-observed", store.validationStage)) Consequence.unit
        else F.invalid("native candidate successor differs from CML/controller")
      saved <- store.saveC("candidate", staged.record, payload)
      _ <- store.acknowledgeC("goal-candidate-observed")
  } yield saved

  private[admission] def observedStateC(controller: O.State, payload: Payload,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String] = Vector.empty): Consequence[O.State] = {
    val whole = controller.cursor == controller.plan.steps.size
    val management = (documentPolicy.toVector.flatMap(_.paths) ++ recordingPaths).distinct
    if (payload.dependencyAdmission.nonEmpty && !payload.dependency.exists(c =>
        GoalPhaseDependencyValidation.captureValid(c) && payload.dependencyAdmission.contains(c.admission)))
      return F.invalid("candidate lost its required captured dependency")
    if (!sourceCaptureValid(payload) ||
        payload.dependencySourceDirection.nonEmpty && payload.dependencySourceCapture.isEmpty)
      return F.invalid("candidate lost its required actual source-revision capture")
    if (!whole && payload.stepEvidence.nonEmpty)
      return F.invalid("candidate extension crosses its selected Step or whole-Phase scope")
    if (!_protected_step_shape_valid(payload) || whole && payload.qualifiedStepBase.nonEmpty)
      return F.invalid("candidate extension crosses its protected Step scope")
    if (whole && payload.continuation.nonEmpty && payload.stepEvidence.isEmpty)
      return F.invalid("whole-Phase descendant requires its retained actual Step evidence")
    payload.candidate match {
      case Some(snapshot) if whole && controller.releaseRepairActive => for {
        _ <- if (payload.selectedPaths == payload.stagedPaths &&
          controller.plan.phasePathsOwned(payload.selectedPaths) &&
          controller.plan.phasePathsOwned(payload.changedPaths)) Consequence.unit
          else F.invalid("release repair candidate crosses the unchanged accepted Plan scope")
        state <- payload.continuation match {
          case Some(proof) => controller.acceptC(O.CandidateContinuationObserved(snapshot, proof))
          case None => controller.acceptC(O.CandidateObserved(snapshot))
        }
      } yield state
      case Some(snapshot) if whole && payload.continuation.nonEmpty => for {
        parent <- B.parentC(controller.tipSnapshot, payload.continuation)
        _ <- if (payload.selectedPaths == payload.stagedPaths && payload.selectedPaths.forall(management.contains) &&
            (payload.selectedPaths.nonEmpty || snapshot.tree == parent.tree)) Consequence.unit
          else F.invalid("whole-Phase descendant changes its captured parent without selected management paths")
        state <- controller.acceptC(O.CandidateContinuationObserved(snapshot, payload.continuation.get))
      } yield state
      case Some(snapshot) if whole && snapshot.tree != controller.tipSnapshot.tree => for {
        _ <- if (payload.selectedPaths.nonEmpty && payload.selectedPaths == payload.stagedPaths &&
          payload.selectedPaths.distinct == payload.selectedPaths && payload.selectedPaths.forall(management.contains)) Consequence.unit
          else F.invalid("management candidate differs from its actually selected and staged source paths")
        state <- controller.acceptC(O.PhaseManagementCandidateObserved(snapshot, payload.selectedPaths))
      } yield state
      case Some(snapshot) if payload.qualifiedStepBase.nonEmpty =>
        controller.protectedCandidateObservedC(snapshot, payload.qualifiedStepBase.get.snapshot, payload.continuation.get)
      case Some(snapshot) if !whole && payload.continuation.nonEmpty =>
        controller.acceptC(O.CandidateContinuationObserved(snapshot, payload.continuation.get))
      case Some(snapshot) if payload.continuation.isEmpty => controller.acceptC(O.CandidateObserved(snapshot))
      case Some(_) => F.invalid("whole-Phase candidate cannot introduce a continuation")
      case None => F.invalid("candidate observation has no actual snapshot")
    }
  }

  /** A proof confined to the exact controller reconstructed by the native owner. */
  final class DeferralPredecessors private[GoalPhaseNativeCandidate] (controller: O.State) {
    def matches(value: O.State): Boolean = value eq controller
  }

  private[admission] def deferralPredecessorsC(controller: O.State, work: GoalPhaseNativeWork.Request,
    candidate: Option[Payload], completedCandidates: Vector[Payload],
    managementPaths: Vector[String]): Consequence[Option[DeferralPredecessors]] =
    if (O.acceptedPredecessorsValid(controller)) Consequence.success(None)
    else for {
      _ <- if (work.kind == "ReviewPhase" && work.selectedPlan == controller.plan &&
          work.originalBase == controller.base && work.completed == controller.completed &&
          controller.completed.map(_.step) == controller.plan.steps.map(_.identity) &&
          work.candidate == controller.candidate && work.checksReceipt == controller.checksReceipt)
        Consequence.unit else F.invalid("Phase acceptance deferral crosses its retained checked review")
      payload <- candidate.filter(p => p.step == "phase:" + controller.plan.phase &&
          p.candidate.nonEmpty && p.candidate == work.candidate && p.stepEvidence.nonEmpty &&
          work.review.exists(r => r.changedPaths == workPaths(p) && workDiff(p).contains(r.diff)))
        .map(Consequence.success).getOrElse(F.invalid("Phase acceptance deferral has no exact retained whole-Phase Step evidence"))
      _ <- retainedEvidenceC(payload, controller, completedCandidates, managementPaths)
    } yield Some(new DeferralPredecessors(controller))

  private def _closed_candidate_valid(payload: Payload, closed: O.ClosedStep, legacyintermediate: Boolean): Boolean =
    payload.step == closed.step && (closed.qualifiedCheckpoint match {
        case None =>
          val parent = closed.partialCompletion.fold(closed.commit.parent)(_.originalParent.head)
          payload.committedWork.isEmpty && payload.candidate.exists(value =>
            (value.head == parent || (legacyintermediate && value.head == closed.commit.parent)) &&
            value.tree != null && value.tree.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})"))
        case Some(proof) =>
          payload.candidate.contains(proof.parent) &&
            payload.committedWork.exists(work => GoalPhaseCommittedStepWork.bound(payload, work) && work.continuation == proof &&
              O.qualifiedCheckpointValid(work.acceptedTip, proof, closed.commit))
      })

  /** Historical partial targets may name the intermediate commit in their candidate.
    * Native reconstruction separately binds the original checked candidate.
    */
  private[admission] def acceptedCandidateShapeValid(payload: Payload, closed: O.ClosedStep,
    ownedPaths: Vector[String], legacyPartialParent: Boolean): Boolean =
    _closed_candidate_valid(payload, closed, legacyPartialParent) && payload.selectedPaths == payload.stagedPaths &&
      payload.stepEvidence.isEmpty && payload.changedPaths.distinct == payload.changedPaths &&
      payload.diff.nonEmpty &&
      (closed.qualifiedCheckpoint.isEmpty || (workPaths(payload).nonEmpty && workDiff(payload).exists(_.trim.nonEmpty))) &&
      B.pathsOwned((payload.selectedPaths ++ workPaths(payload)).distinct, ownedPaths)

  private[admission] def acceptedCandidateParentValid(payload: Payload, accepted: O.AcceptedStep): Boolean =
    payload.qualifiedStepBase.forall(_.snapshot == accepted.effectiveAnchor) &&
      parentC(accepted.effectiveAnchor, payload).toOption.contains(accepted.admittedParent) &&
      payload.committedWork.forall(_.acceptedTip == accepted.effectiveAnchor)

  private[admission] def acceptedCandidateValid(payload: Payload, accepted: O.AcceptedStep): Boolean =
    _closed_candidate_valid(payload, accepted.closed, false) && acceptedCandidateParentValid(payload, accepted) &&
      accepted.checkedTree.exists(tree => payload.candidate.exists(_.tree == tree))

  private[admission] def acceptedCandidatesC(controller: O.State, candidates: Vector[Payload]): Consequence[Vector[O.AcceptedStep]] =
    for {
      prefix <- O.acceptedPrefixC(controller)
      _ <- if (candidates.size == prefix.size &&
          prefix.map(_.closed.step) == controller.plan.steps.take(prefix.size).map(_.identity) &&
          candidates.zip(prefix).forall { (candidate, accepted) =>
            acceptedCandidateValid(candidate, accepted)
          }) Consequence.unit
        else F.invalid("whole-Phase evidence lacks the exact ordered accepted Step candidates and closure bases")
    } yield prefix

  private[admission] def scopedPhaseEvidence(controller: O.State, completedCandidates: Vector[Payload]): Boolean =
    controller.cursor == controller.plan.steps.size &&
      (controller.releaseRepairActive || controller.acceptedStepBases.nonEmpty ||
        completedCandidates.exists(_.continuation.nonEmpty) || controller.completed.exists(_.partialCompletion.nonEmpty))

  /** Retained receipt structure is checked independently of current Git authority. */
  private[admission] def retainedEvidenceC(payload: Payload, controller: O.State,
    completedCandidates: Vector[Payload], managementPaths: Vector[String]): Consequence[Unit] = payload.stepEvidence match {
    case None if controller.cursor == controller.plan.steps.size && payload.candidate.nonEmpty &&
        (payload.continuation.nonEmpty || controller.completed.exists(_.partialCompletion.nonEmpty) ||
          completedCandidates.exists(_.qualifiedStepBase.nonEmpty)) =>
      F.invalid("whole-Phase continuation requires its retained Step evidence")
    case None => Consequence.unit // Legacy ordinary receipts retain their original full-diff interpretation.
    case Some(values) if controller.cursor == controller.plan.steps.size &&
        (payload.continuation.nonEmpty || scopedPhaseEvidence(controller, completedCandidates)) &&
        values.size == controller.completed.size => for {
      prefix <- acceptedCandidatesC(controller, completedCandidates)
      _ <- if (values.zipWithIndex.forall { (value, index) =>
            val actual = completedCandidates(index)
            val closed = prefix(index).closed
            value.step == closed.step && value.commit == closed.commit && value.partialCompletion == closed.partialCompletion &&
              value.qualifiedCheckpoint == closed.qualifiedCheckpoint &&
              value.qualifiedStepBase == actual.qualifiedStepBase &&
              actual.candidate.contains(value.candidate) && workPaths(actual) == value.changedPaths && workDiff(actual).contains(value.diff) &&
              B.pathsOwned(value.eofCorrections, controller.plan.steps(index).ownedPaths) &&
              (value.eofCorrections.isEmpty == (value.candidate.tree == closed.commit.tree))
          }) Consequence.unit
        else F.invalid("whole-Phase retained Step evidence differs from actual successful replay")
      accepted = values.flatMap(value => value.changedPaths ++ value.eofCorrections).distinct
      _ <- if (payload.changedPaths.take(accepted.size) == accepted &&
          payload.changedPaths.drop(accepted.size).forall(path =>
            (if (controller.releaseRepairActive) controller.plan.phasePathsOwned(Vector(path))
              else managementPaths.contains(path)) && payload.stagedPaths.exists(_covers(_, path))) &&
          values.forall(value => payload.diff.exists(_.contains(value.diff)))) Consequence.unit
        else F.invalid("whole-Phase evidence changes exact successful Step facts or includes imported work")
    } yield ()
    case _ => F.invalid("whole-Phase retained Step evidence differs from actual successful replay")
  }

  private final class Store(val adapter: WorkflowManagedMechanicalTransition[Payload], val session: F.Session,
    val from: InstanceRecord, val controller: O.State, val d: F.Declaration, val core: ActionCall.Core,
    acknowledgement: String => Consequence[Unit], val documentPolicy: Option[GoalPhaseDocumentProgress.Policy],
    val recordingPaths: Vector[String], val completedCandidates: Vector[Payload],
    val sourceHistoryRecovery: Option[GoalPhaseSourceHistoryRecovery.RecoveryTarget] = None,
    val retainedOnly: Boolean = false,
    val dependencyAdmission: Option[GoalPhaseDependencyValidation.Admission] = None,
    val dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None,
    val sourceHistoryNormalization: Option[GoalPhaseSourceHistoryNormalization.Target] = None,
    val dependencySourceDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    val dependencySourceScope: Option[GoalPhaseDependencySourceRevision.ScopeSuccessor] = None,
    val primaryRepair: Option[GoalPhasePrerequisitePrimaryRepair.Saved] = None,
    val reconstructionPrefixReuse: Option[GoalPhaseDevelopmentReconstruction.PrefixReuse] = None,
    val repairWindow: Option[GoalPhaseRepairProgress.WindowContinuation] = None,
    protectedStep: Option[H.StepSource] = None) {
    val plan = controller.plan
    val whole = controller.cursor == plan.steps.size
    val scopeIdentity = if (whole) "phase:" + plan.phase else plan.steps(controller.cursor).identity
    val ownedPaths = if (whole) plan.phaseOwnedPaths else plan.steps(controller.cursor).ownedPaths
    val inspectionStage = if (whole) "PhaseInspection" else "InspectCandidate"
    val validationStage = if (whole) "PhaseValidation" else "Validation"
    val base = controller.tipSnapshot
    private val _qualified_bases = if (whole) completedCandidates.flatMap(_.qualifiedStepBase)
      else protectedStep.toVector.map(_.qualified)
    val managementPaths = (documentPolicy.toVector.flatMap(_.paths) ++ recordingPaths).distinct
    val stagingPaths = if (whole && !controller.releaseRepairActive) managementPaths else ownedPaths
    val initialSourceOrigin = dependencySourceDirection.filter(direction => !whole &&
      controller.generation == direction.target.generation + 1).flatMap(_.target.initialOrigin)
    def scopedDirty(dirty: Vector[G.DirtyPath], staged: Boolean): Boolean = initialSourceOrigin match {
      case Some(origin) => dirty.map(p => GoalPhaseCandidateObservationContinuation.Dirty(
        p.index.toString, p.worktree.toString, p.path, p.renamedFrom)) == origin.currentPrimary.repository.dirty
      case None => primaryRepair.fold(B.scopedDirty(dirty, stagingPaths, staged))(saved =>
        primaryRepairDirtyValid(dirty, stagingPaths, saved.fact.failure.excludedDirty, staged))
    }
    def indexPathsOwned(paths: Vector[String]): Boolean = B.pathsOwned(paths, stagingPaths) && pathsOwned(paths) &&
      primaryRepair.forall(saved => GoalPhasePrerequisitePrimaryRepair.repairPathsValid(d.candidatePaths,
        ownedPaths, paths, saved.fact.failure.excludedDirty))
    def reusedCaptureC(payload: Payload): Consequence[Unit] = (primaryRepair, payload.primaryPublicationRepair) match {
      case (None, None) => Consequence.unit
      case (Some(saved), Some(reuse)) => GoalPhasePrerequisitePrimaryRepair.reusedCandidateC(saved, payload,
        controller, from, repairWindow)
      case _ => F.invalid("Candidate capture reuse lacks its actual retained primary repair fact")
    }
    def pathsOwned(paths: Vector[String]): Boolean =
      if (whole) plan.phasePathsOwned(paths) else B.pathsOwned(paths, ownedPaths)
    def selectionCovers(owner: String, path: String): Boolean =
      if (whole && plan.phaseRepairInventory.contains(owner)) owner == path else _covers(owner, path)
    def dirtySelection(actual: G.Observed): Vector[String] =
      if (whole && !controller.releaseRepairActive) managementPaths.filter(p =>
        actual.dirty.exists(x => x.path == p || x.renamedFrom.contains(p)))
      else d.candidatePaths.filter(p => ownedPaths.contains(p) &&
        actual.dirty.exists(x => selectionCovers(p, x.path) || x.renamedFrom.exists(selectionCovers(p, _))))
    def verifyReleaseHistoryWorkspaceC(target: GoalPhaseSourceHistoryRecovery.RecoveryTarget,
      actual: G.Observed): Consequence[Unit] = for {
      _ <- if (GoalPhaseSourceHistoryRecovery.releaseInspection(controller) &&
          target.controllerTip == base && target.candidatePaths == d.candidatePaths &&
          target.step == scopeIdentity && target.ownedPaths == ownedPaths) Consequence.unit
        else F.invalid("Release source history crosses its current inspection or ownership")
      parent <- B.parentC(base, target.inspection.continuation)
      index <- G.indexTreeC(core)
      _ <- if (actual.head == parent.head && actual.tree == parent.tree && index == parent.tree &&
          dirtySelection(actual) == target.inspection.selectedPaths &&
          actual.dirty.exists(path => path.path == target.intent.path && path.renamedFrom.isEmpty &&
            path.index != 'D' && path.worktree != 'D')) Consequence.unit
        else F.invalid("Release source history crosses the original unstaged candidate or affected file")
    } yield ()
    val scopedPhase = scopedPhaseEvidence(controller, completedCandidates)
    def reusePrefixC: Consequence[Vector[String]] = for {
      prefix <- _reuse_prefix_c
      affected <- sourceHistoryNormalization match {
        case None => Consequence.success(Vector.empty[String])
        case Some(target) if sourceHistoryRecovery.contains(target.recovery) && target.recovery.planRevision == plan.revision =>
          GoalPhaseSourceHistoryNormalization.verifyAffectedC(core, target).map(Vector(_))
        case _ => F.invalid("normalization continuation has no matching admitted original source")
      }
    } yield (prefix ++ affected).distinct
    private def _reuse_prefix_c: Consequence[Vector[String]] = reconstructionPrefixReuse match {
      case Some(reuse) =>
        val target = reuse.target
        if (!whole && reuse.plan == plan && reuse.generation == controller.generation && reuse.base == controller.base &&
            reuse.selection.newGeneration == controller.generation && GoalPhaseDevelopmentReconstruction.validPrefixSelection(reuse.selection) &&
            target.sessionId == from.identity.value && target.definitionIdentity == from.definition.workflowIdentity.value &&
            target.definitionRevision == from.definition.workflowRevision.value && target.participant == session.participantIdentity &&
            target.planIdentity == plan.identity && target.step == scopeIdentity && target.controllerTip == base &&
            target.base == session.started.receipt.payload.value.base && target.candidatePaths == d.candidatePaths &&
            target.ownedPaths == ownedPaths &&
            from.revision.value > target.frontierRevision.toLong)
          for {
            original <- GoalPhaseNativeSourceHistory.verifySelectedPrefixC(core, target,
              GoalPhaseNativeSourceHistory.PrefixApplicability(reuse.selection.reusable, reuse.selection.fresh))
            _ <- if (sourceHistoryRecovery.forall(current => current != null &&
                current.sourceRevision.toLongOption.exists(_ > target.frontierRevision.toLong))) Consequence.unit
              else F.invalid("current source-history recovery is not a later native inspection than the original prefix")
            current <- _recovery_prefix_c
            _ <- if (original.intersect(current).isEmpty) Consequence.unit
              else F.invalid("original reusable and current successful source-history prefixes claim the same path")
          } yield original ++ current
        else F.invalid("current-source prefix reuse crosses its exact new generation, Step, base or ownership")
      case None => _recovery_prefix_c
    }
    private def _recovery_prefix_c: Consequence[Vector[String]] = sourceHistoryRecovery match {
      case None => Consequence.success(Vector.empty)
      case Some(target) if (!whole || (GoalPhaseSourceHistoryRecovery.releaseInspection(controller) &&
          sourceHistoryNormalization.exists(_.recovery == target))) && GoalPhaseSourceHistoryRecovery.validTarget(target) &&
          target.sessionId == from.identity.value && target.definitionIdentity == from.definition.workflowIdentity.value &&
          target.definitionRevision == from.definition.workflowRevision.value && target.participant == session.participantIdentity &&
          target.planIdentity == plan.identity && target.step == scopeIdentity && target.controllerTip == base &&
          target.base == session.started.receipt.payload.value.base && target.candidatePaths == d.candidatePaths &&
          target.ownedPaths == ownedPaths && target.managementPaths == managementPaths &&
          from.revision.value > target.frontierRevision.toLong =>
        GoalPhaseNativeSourceHistory.verifyCompletedPrefixC(core, target)
      case _ => F.invalid("source history reuse crosses its admitted inspection continuation")
    }
    def phaseEvidenceC(descendant: Boolean = false): Consequence[Option[Vector[StepEvidence]]] =
      if (!whole || (!scopedPhase && !descendant)) Consequence.success(None)
      else for {
        prefix <- acceptedCandidatesC(controller, completedCandidates)
        evidence <- completedCandidates.zip(prefix).foldLeft(Consequence.success(Vector.empty[StepEvidence])) {
          case (prior, (payload, accepted)) => for {
            values <- prior
            closed = accepted.closed
            snapshot <- payload.candidate.map(Consequence.success).getOrElse(F.invalid("successful Step lost its actual candidate"))
            before <- GitObjectId.parseC(snapshot.tree)
            after <- GitObjectId.parseC(closed.commit.tree)
            changes <- E.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
            corrections = changes.map(_.path.value)
            _ <- if (B.pathsOwned(corrections, plan.steps(values.size).ownedPaths) && workDiff(payload).nonEmpty)
              Consequence.unit else F.invalid("successful Step correction crosses retained ownership")
          } yield values :+ StepEvidence(closed.step, snapshot, workPaths(payload), workDiff(payload).get, closed.commit, corrections,
            closed.partialCompletion, closed.qualifiedCheckpoint, payload.qualifiedStepBase)
        }
      } yield Some(evidence)
    private def _evidence_c(payload: Payload): Consequence[Unit] =
      retainedEvidenceC(payload, controller, completedCandidates, managementPaths).flatMap { _ =>
        payload.stepEvidence match {
          case None => Consequence.unit
          case Some(_) if retainedOnly => Consequence.unit
          case Some(values) => phaseEvidenceC(payload.continuation.nonEmpty).flatMap { actual =>
            if (actual.contains(values)) Consequence.unit
            else F.invalid("whole-Phase evidence changes exact successful Step facts or includes imported work")
          }
        }
      }
    private def _reference(key: String) = WorkflowMechanicalTransition.Reference(from.identity.value +
      ":ordered-candidate:" + from.revision.value + ":" + key, "1")
    def candidateParentC(payload: Payload): Consequence[O.Snapshot] =
      parentC(base, payload).flatMap { parent =>
        val bound = payload.qualifiedStepBase match {
          case Some(qualified) => protectedStep.exists(scope =>
            scope.qualified == qualified && scope.pathsAllowed(payload.changedPaths))
          case None => protectedStep.forall(_.qualified.snapshot == parent)
        }
        if (bound)
          Consequence.success(parent)
        else F.invalid("Candidate parent or checkpoint base differs from the retained protected history compatibility successor")
      }

    def continuationC(actual: G.Observed): Consequence[(Option[H.QualifiedStepBase], Option[O.CandidateContinuation])] =
      protectedStep match {
        case Some(scope) => scope.continuationC(core, actual).flatMap {
          case Some(proof) => Consequence.success(Some(scope.qualified) -> Some(proof))
          case None => B.continuationC(core, base, actual).map(None -> _)
        }
        case None => B.continuationC(core, base, actual).map(None -> _)
      }

    def loadSourceC(source: String, key: String): Consequence[Option[Saved]] =
      adapter.loadRetainedC(WorkflowMechanicalTransition.Reference(from.identity.value +
        ":ordered-candidate:" + source + ":" + key, "1"))(using core.executionContext).flatMap {
        case None => Consequence.success(None)
        case Some(value) =>
          val payload = value.receipt.payload.value
          val binding = if (payload.qualifiedStepBase.nonEmpty) candidateParentC(payload).map(_ => ()) else Consequence.unit
          binding.map(_ => Some(Saved(value.receipt.next, payload)))
      }
    def loadC(key: String): Consequence[Option[Saved]] = adapter.loadRetainedC(_reference(key))(using core.executionContext).flatMap {
      case None => Consequence.success(None)
      case Some(value) =>
        val p = value.receipt.payload.value
        if (p.sourceRevision == from.revision.value.toString && p.step == scopeIdentity &&
            p.selectedPaths.distinct == p.selectedPaths && (if (whole && !controller.releaseRepairActive) p.selectedPaths.isEmpty ||
              p.selectedPaths.forall(managementPaths.contains) else
              (if (primaryRepair.nonEmpty) p.primaryPublicationRepair.contains(primaryRepair.get.reuse) &&
                GoalPhasePrerequisitePrimaryRepair.repairPathsValid(d.candidatePaths, ownedPaths, p.selectedPaths,
                  primaryRepair.get.fact.failure.excludedDirty)
              else p.selectedPaths.forall(x => ownedPaths.contains(x) && d.candidatePaths.contains(x)))) &&
            p.stagedPaths == p.selectedPaths.take(p.stagedPaths.size) && p.stagedPaths.size <= p.selectedPaths.size &&
            p.changedPaths.distinct == p.changedPaths &&
            (!whole || !controller.releaseRepairActive || pathsOwned(p.selectedPaths)) && pathsOwned(p.changedPaths))
          candidateParentC(p).flatMap(_ =>
            if (primaryRepair.nonEmpty) reusedCaptureC(p) else Consequence.unit)
            .flatMap(_ => _evidence_c(p)).map(_ => Some(Saved(value.receipt.next, p)))
        else F.invalid("retained candidate crosses the actual source, Step or host path policy")
    }
    def saveC(key: String, current: InstanceRecord, payload: Payload): Consequence[Saved] = for {
      _ <- if (current.currentProgression.contains(ProgressionReference("phase." + inspectionStage))) Consequence.unit
        else F.invalid("candidate preparation has no native unsuspended inspection frontier")
      _ <- if (protectedStep.isEmpty && payload.qualifiedStepBase.isEmpty) Consequence.unit
        else candidateParentC(payload).map(_ => ())
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(key), current, current.revision,
        F.history(current, "phase." + (if (payload.candidate.nonEmpty) validationStage else inspectionStage),
          "ordered-candidate:" + key), TypedValue(codec.typeIdentity, payload)),
        ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
    } yield Saved(saved.receipt.next, saved.receipt.payload.value)
    def completedC(value: Saved): Consequence[Saved] =
      if (value.record.currentProgression.contains(ProgressionReference("phase." + validationStage)) &&
          value.payload.candidate.exists(snapshot => candidateParentC(value.payload).toOption.exists(_.head == snapshot.head)) && value.payload.diff.nonEmpty &&
          value.payload.stagedPaths == value.payload.selectedPaths && pathsOwned(value.payload.changedPaths))
        _retained_reconstructed_staging_c(value).flatMap(_ => _retained_initial_effects_c(value)).flatMap(_ =>
        (if (value.payload.primaryPublicationRepair.nonEmpty) reusedCaptureC(value.payload).flatMap { _ =>
          if (primaryRepair.exists(saved => GoalPhasePrerequisitePrimaryRepair.currentSourceSuccessorValid(
              saved.fact.failure.candidate, value.payload, Some(controller.generation))))
            GoalPhaseDependencySourceRevision.retainedCaptureC(value, loadC)
          else Consequence.unit
        }
          else GoalPhaseNativeDependencyValidation.retainedC(value, loadC, Some(loadSourceC)).flatMap(_ =>
            GoalPhaseDependencySourceRevision.retainedCaptureC(value, loadC))).flatMap(_ =>
          observedStateC(controller, value.payload, documentPolicy, recordingPaths)).map(_ => value))
      else F.invalid("retained candidate is not its actual native Validation successor")
    private def _retained_reconstructed_staging_c(value: Saved): Consequence[Unit] =
      _reconstructed_staging(value.payload.dependencySourceDirection, from).fold(Consequence.unit) { reconstruction => for {
        linked <- loadC("reconstructed-primary-staging").flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("reconstructed candidate lost its completed staging relation")))
        first <- loadC("dependency-source-inspection").flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("reconstructed candidate lost its dependency inspection")))
        observed = reconstruction.observation
        _ <- if (linked.record.revision == from.revision.next && linked.record.history.dropRight(1) == from.history &&
            linked.record.causation.value == "ordered-candidate:reconstructed-primary-staging" &&
            first.record.revision == linked.record.revision.next && first.record.history.dropRight(1) == linked.record.history &&
            first.payload.copy(dependencySourceGuard = None) == linked.payload &&
            reconstruction.stagedPrimary.exists(_.paths == value.payload.selectedPaths) &&
            linked.payload.selectedPaths == value.payload.selectedPaths && linked.payload.stagedPaths == value.payload.stagedPaths &&
            value.payload.candidate.contains(O.Snapshot(observed.head, observed.indexTree))) Consequence.unit
          else F.invalid("reconstructed staging relation crosses the retained primary index or native history")
      } yield () }
    private def _retained_initial_effects_c(value: Saved): Consequence[Unit] = value.payload.initialSourceEffects match {
      case None => Consequence.unit
      case Some(reference) => for {
        linked <- loadC("initial-source-primary-effects").flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("initial source candidate lost its actual effect-provenance relation")))
        inspected <- loadC("dependency-source-inspection").flatMap(_.map(Consequence.success)
          .getOrElse(F.invalid("initial source candidate lost its distinct fresh dependency inspection")))
        _ <- if (linked.payload.initialSourceEffects.contains(reference) &&
            linked.payload.dependencySourceDirection == value.payload.dependencySourceDirection &&
            linked.payload.candidate.isEmpty && linked.payload.dependencySourceCapture.isEmpty &&
            linked.record.revision == from.revision.next && linked.record.history.dropRight(1) == from.history &&
            inspected.record.revision == linked.record.revision.next &&
            inspected.record.history.dropRight(1) == linked.record.history &&
            GoalPhaseDependencySourceRevision.candidateValid(value.payload)) Consequence.unit
          else F.invalid("initial source candidate effect provenance crosses its native append-only lineage")
      } yield ()
    }
    def inspectC: Consequence[G.Observed] = for {
      root <- G.rootC(core)
      actual <- G.observeC(core)
      _ <- if (whole) B.continuationC(core, base, actual).map(_ => ()) else Consequence.unit
      _ <- if (root == d.target.root.toString && actual.branch == d.target.localBranch &&
          scopedDirty(actual.dirty, false) && (!whole || _phase_dirty_owned(plan, actual.dirty))) Consequence.unit
        else F.invalid("actual candidate crosses its original base, branch or selected Step ownership")
      _ <- _require_qualified_fixtures_c(_qualified_bases, actual.dirty)
      _ <- primaryRepair.fold(Consequence.unit) { saved =>
        val excluded = saved.fact.failure.excludedDirty
        if (GoalPhasePrerequisitePrimaryRepair.excludedUnchanged(actual.dirty, excluded))
          Consequence.unit else F.invalid("Primary repair's originally unselected dirty paths changed index/status")
      }
    } yield actual
    def inspectPinnedC(parent: O.Snapshot): Consequence[G.Observed] = for {
      actual <- inspectC
      _ <- if (actual.head == parent.head && actual.tree == parent.tree) Consequence.unit
        else F.invalid("candidate actual parent changed after inspection")
      identity <- GitObjectId.parseC(parent.head)
      pending <- E.executeGitC(core, GitOperation.PendingPaths(identity)).flatMap(_.valueC)
      _ <- if (indexPathsOwned(pending.map(_.value))) Consequence.unit
        else F.invalid("candidate global index crosses selected ownership before staging")
    } yield actual
    def acknowledgeC(stage: String): Consequence[Unit] = acknowledgement(stage) match {
      case Consequence.Success(_) => Consequence.unit
      case _ => org.goldenport.cncf.datastore.DataStoreConditionalTransitionFailure.transactionIndeterminate(
        "GoalPhase candidate acknowledgement interrupted; retained intent is not replayed: " + stage)
    }
  }
  private def _phase_dirty_owned(plan: O.Plan, dirty: Vector[G.DirtyPath]): Boolean =
    dirty.filter(B.touches(_, plan.phaseRepairInventory)).forall(path =>
      plan.phasePathsOwned((Vector(path.path) ++ path.renamedFrom.toVector).distinct))
  private def _covers(owner: String, path: String): Boolean = path == owner || path.startsWith(owner + "/")
}
