package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceRecord
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.cncf.workspace.*
import GoalPhaseNativeRun as F
import DeterministicRepair.CompilerLocator

/** Takes back a compile repair that did not reduce the compiler errors, so that
  * the next means of repair starts from the source right before that edit.
  * The route is that of the edit: a fixed rule, Metals, the local model, the
  * free allowance or the caller.
  * @since   Dec. 28, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object CompileRepairRestore {
  enum Route(val wire: String) {
    case BuiltIn extends Route("built-in")
    case Metals extends Route("metals")
    case Local extends Route("local")
    case Free extends Route("free")
    case Caller extends Route("caller")
  }
  object Route {
    def fromWire(value: String): Option[Route] = values.find(_.wire == value)
  }

  /** The failure that the latest repair was made for, and who made the repair. */
  final case class Origin(step: String, route: Route, candidate: GoalPhaseNativeCandidate.Saved,
    validation: GoalPhaseNativeValidation.Saved)

  final case class Payload(step: String, route: String, originTree: String, failedTree: String,
    originValidation: String, failedValidation: String, paths: Vector[String], outcome: Option[String])
  object Payload {
    given Encoder[Payload] = deriveEncoder
    given Decoder[Payload] = deriveDecoder
  }

  final case class Saved(record: InstanceRecord, value: Payload)

  val intentCause = "ordered-compile-repair-restore:intent"
  val resultCause = "ordered-compile-repair-restore:result"
  private val _path_limit = 256

  private[admission] val codec: WorkflowResultJsonV1.PayloadCodec[Payload] = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "CompileRepairRestore"
    def encode(value: Payload): Json = Json.obj(
      "schemaVersion" -> "sm-workflow.compile-repair-restore.v1".asJson, "payload" -> value.asJson)
    def decode(value: Json): Either[String, Payload] = for {
      payload <- value.hcursor.get[Payload]("payload").left.map(_.message)
      _ <- Either.cond(encode(payload) == value && _valid(payload), (), "Invalid compile repair restore record")
    } yield payload
  }

  private def _valid(value: Payload): Boolean =
    value.step.nonEmpty && value.step.length <= 256 && Route.fromWire(value.route).nonEmpty &&
      Vector(value.originTree, value.failedTree).forall(GitObjectId.parseC(_).isSuccess) && value.originTree != value.failedTree &&
      Vector(value.originValidation, value.failedValidation).forall(_.toLongOption.exists(_ > 0)) &&
      value.originValidation.toLong < value.failedValidation.toLong &&
      value.paths.nonEmpty && value.paths.size <= _path_limit && value.paths.distinct == value.paths &&
      value.paths.forall(GoalPhasePurposeRepair.path) && value.outcome.forall(Set("restored", "conflict"))

  /** What the check after a repair says about it. `None` means that the two
    * failures cannot be compared, and then the edit stays. */
  def reduced(before: GoalPhaseNativeValidation.Payload, after: GoalPhaseNativeValidation.Payload,
    changed: Set[String]): Option[Boolean] =
    if (before.selected != after.selected) None
    else if (after.receipts.size > before.receipts.size) Some(true)
    else {
      val earlier = DeterministicRepair.compilerLocators(before)
      val remaining = DeterministicRepair.compilerLocators(after)
      if (earlier.isEmpty || remaining.isEmpty || after.receipts.size < before.receipts.size) None
      else Some(fewer(earlier, remaining, changed))
    }

  /** The compiler reports type errors only after all sources parse. Errors that
    * appear when the last syntax error goes away were there before. */
  private[admission] def fewer(earlier: Vector[CompilerLocator], remaining: Vector[CompilerLocator],
    changed: Set[String]): Boolean = {
    val left = remaining.map(ScalaMetalsProcess.diagnosticIdentity).toSet
    val gone = !earlier.exists(value => left(ScalaMetalsProcess.diagnosticIdentity(value)))
    remaining.size < earlier.size ||
      gone && (!remaining.exists(value => changed(value.path)) ||
        earlier.forall(_syntax_error) && !remaining.exists(_syntax_error))
  }

  private def _syntax_error(value: CompilerLocator): Boolean =
    value.message.linesIterator.exists(_.contains("Syntax Error"))

  private final case class Edit(path: WorkspaceFilePath, original: String, failed: String, selection: GitSelectionParameters)

  /** Whether every file still has the content that was checked. A later change of
    * a file is newer than the failure, so then nothing is taken back. */
  def unchangedC(core: ActionCall.Core, changes: Vector[GitTreeChange]): Consequence[Boolean] = for {
    workspace <- WorkspaceId.parseC("sm-workflow-repository")
    unchanged <- changes.foldLeft(Consequence.success(true)) { (prior, change) => prior.flatMap {
      case false => Consequence.success(false)
      case true => for {
        path <- WorkspaceFilePath.parseC(change.path.value)
        checked <- _blob_text_c(core, change.newBlob)
      } yield WorkflowFileExecution.readTextC(core, FileTarget(workspace), path,
          FileReadPolicy(ResourceReadLimits(math.max(1, checked.getBytes(UTF_8).length + 1)))) match {
        case Consequence.Success(current) => current.text.contains(checked)
        // A deleted or longer file is not the checked one.
        case Consequence.Failure(_) => false
      }
    }}
  } yield unchanged

  /** The modified files between the two candidates. A repair that adds, deletes
    * or changes the mode of a file is not taken back automatically. */
  private[admission] def changesC(core: ActionCall.Core, origin: Origin,
    candidate: GoalPhaseNativeCandidate.Saved): Consequence[Option[Vector[GitTreeChange]]] = for {
    before <- GitObjectId.parseC(origin.validation.payload.candidate.tree)
    after <- _tree_c(candidate)
    changes <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
  } yield Option.when(changes.nonEmpty && changes.size <= _path_limit && changes.forall(change =>
    change.oldMode == "100644" && change.newMode == "100644" && change.oldBlob.nonEmpty && change.newBlob.nonEmpty &&
      candidate.payload.stagedPaths.exists(GoalPhaseNativeCandidateBoundary.covers(_, change.path.value))))(changes.toVector)

  def restoreC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core, source: InstanceRecord,
    origin: Origin, candidate: GoalPhaseNativeCandidate.Saved, validation: GoalPhaseNativeValidation.Saved,
    changes: Vector[GitTreeChange]): Consequence[Saved] = {
    val git = WorkflowManagedProcessExecution
    val snapshot = validation.payload.candidate
    val initial = payload(origin, validation, changes.map(_.path.value))
    for {
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      before <- GitObjectId.parseC(origin.validation.payload.candidate.tree)
      after <- _tree_c(candidate)
      _ <- if (session.current == source && origin.validation.payload.candidate.head == snapshot.head) Consequence.unit
        else F.invalid("Compile repair restore crosses its Session frontier or HEAD")
      _ <- _observe_c(session, declaration, core, snapshot.head, after)
      _ <- GoalPhaseNativeCandidate.primaryRepairPreflightC(core, declaration.candidatePaths, initial.paths)
      edits <- changes.foldLeft(Consequence.success(Vector.empty[Edit])) { (prior, change) => for {
        edits <- prior
        original <- _blob_text_c(core, change.oldBlob)
        failed <- _blob_text_c(core, change.newBlob)
        path <- WorkspaceFilePath.parseC(change.path.value)
        selection <- GoalPhaseNativeCandidate.primaryRepairSelectionC(declaration.candidatePaths, path.value)
      } yield edits :+ Edit(path, original, failed, selection) }
      adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
      intended <- _save_c(adapter, declaration, core, source, source, initial, "intent")
      outcome <- _write_c(core, FileTarget(workspace), edits).flatMap {
        case false => Consequence.success("conflict")
        case true => for {
          _ <- _observe_c(session, declaration, core, snapshot.head, after)
          _ <- edits.foldLeft(Consequence.unit) { (prior, edit) => prior.flatMap(_ =>
            git.executeSelectedGitC(core, GitOperation.StageSelectedAll(edit.selection.identity), edit.selection,
              "sm-workflow-repository").flatMap(_.valueC).map(_ => ())) }
          _ <- _observe_c(session, declaration, core, snapshot.head, before)
        } yield "restored"
      }
      result = initial.copy(outcome = Some(outcome))
      saved <- _save_c(adapter, declaration, core, source, intended, result, "result")
    } yield Saved(saved, result)
  }

  private[admission] def payload(origin: Origin, validation: GoalPhaseNativeValidation.Saved, paths: Vector[String]): Payload =
    Payload(origin.step, origin.route.wire, origin.validation.payload.candidate.tree, validation.payload.candidate.tree,
      origin.validation.record.revision.value.toString, validation.record.revision.value.toString, paths, None)

  /** Reads the restore that follows `source`. An intent without a result stays unknown. */
  def retainedC(session: F.Session, core: ActionCall.Core, source: InstanceRecord, origin: Origin,
    validation: GoalPhaseNativeValidation.Saved): Consequence[Saved] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    intent <- adapter.loadRetainedC(_reference(source, "intent"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Compile repair restore has no retained intent")))
    initial = intent.receipt.payload.value
    _ <- if (initial == payload(origin, validation, initial.paths)) Consequence.unit
      else F.invalid("Compile repair restore crosses the repair or its failed check")
    intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, source, intent.receipt.next, intentCause)
    result <- adapter.loadRetainedC(_reference(source, "result"))(using core.executionContext)
    saved <- result match {
      case None => Consequence.success(Saved(intended, initial))
      case Some(found) => for {
        value <- Consequence.success(found.receipt.payload.value)
        _ <- if (value.copy(outcome = None) == initial && value.outcome.nonEmpty) Consequence.unit
          else F.invalid("Compile repair restore result crosses its intent")
        record <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, intended, found.receipt.next, resultCause)
      } yield Saved(record, value)
    }
  } yield saved

  /** The rule of the shared coding rules for every writer of Scala source. */
  private[admission] val braces = "In Scala source use explicit braces for every body and block, never indentation syntax. "

  /** Tells the next repairer what was tried. The failure capture shows the restored source. */
  def requestPurpose(purpose: String, reverted: Vector[Route]): String =
    if (reverted.isEmpty) purpose
    else purpose + " Earlier edits for this failure did not reduce the compiler errors and were taken back (" +
      reverted.map(_.wire).mkString(", ") + "). The failure capture describes the current source."

  private def _tree_c(candidate: GoalPhaseNativeCandidate.Saved): Consequence[GitObjectId] =
    candidate.payload.candidate.map(snapshot => GitObjectId.parseC(snapshot.tree))
      .getOrElse(F.invalid("Compile repair restore has no failed candidate"))

  private def _observe_c(session: F.Session, declaration: F.Declaration, core: ActionCall.Core, head: String,
    tree: GitObjectId): Consequence[Unit] = {
    val git = WorkflowManagedProcessExecution
    for {
      root <- git.executeGitC(core, GitOperation.Root).flatMap(_.valueC)
      branch <- git.executeGitC(core, GitOperation.Branch).flatMap(_.valueC)
      current <- git.executeGitC(core, GitOperation.Head).flatMap(_.valueC)
      index <- git.executeGitC(core, GitOperation.IndexTree).flatMap(_.valueC)
      _ <- if (root == session.started.receipt.payload.value.root && root == declaration.target.root.toString &&
          branch == declaration.target.localBranch && current.value == head && index == tree) Consequence.unit
        else F.invalid("Compile repair restore crosses its workspace, branch, HEAD or index")
    } yield ()
  }

  private def _blob_text_c(core: ActionCall.Core, identity: Option[GitObjectId]): Consequence[String] = for {
    blob <- identity.map(Consequence.success).getOrElse(F.invalid("Compile repair restore lost a file version"))
    content <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(blob)).flatMap(_.valueC)
    text <- scala.util.Try(UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(content.bytes.toArray)).toString)
      .fold(_ => F.invalid("Compile repair restore needs complete UTF-8 files"), Consequence.success)
  } yield text

  private def _write_c(core: ActionCall.Core, target: FileTarget, edits: Vector[Edit]): Consequence[Boolean] =
    edits.foldLeft(Consequence.success(true)) { (prior, edit) => prior.flatMap {
      case false => Consequence.success(false)
      case true => WorkflowFileExecution.writeTextC(core, target, edit.path, edit.original,
        FileWriteMode.UpdateExisting(edit.failed)).flatMap { written => written.outcome match {
        case FileWriteOutcome.Updated => Consequence.success(true)
        case FileWriteOutcome.Conflict(_) => Consequence.success(false)
        case _ => F.invalid("Compile repair restore did not confirm every file; do not replay")
      }}
    }}

  private def _reference(source: InstanceRecord, kind: String): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(source.identity.value + ":compile-repair-restore:" +
      source.revision.value + ":" + kind, "1")

  private def _save_c(adapter: WorkflowManagedMechanicalTransition[Payload], declaration: F.Declaration,
    core: ActionCall.Core, source: InstanceRecord, previous: InstanceRecord, value: Payload,
    kind: String): Consequence[InstanceRecord] =
    adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(source, kind), previous,
      previous.revision, F.history(previous, "phase.Repair", if (kind == "intent") intentCause else resultCause),
      TypedValue(codec.typeIdentity, value)),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
      .map(_.receipt.next)
}
