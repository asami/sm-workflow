package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.parser.parse
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.GitPath
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workspace.{FileReadPolicy, FileRepresentation, FileTarget, WorkspaceFilePath, WorkspaceId}
import org.goldenport.record.Record
import GoalPhaseNativeCandidateBoundary as Boundary
import GoalPhaseNativeRun as Native
import GoalPhaseNativeWork as Work
import GoalPhaseOrderedProgression as Ordered
import RepositorySyncManagedGitObservation as Git
import WorkflowStructuralJsonCodecs.contextReferenceCodec

/** A worker's bounded handoff plus the owning runtime's read-only source observation. */
private[admission] object GoalPhasePartialWork {
  val outcome = "partial"
  val guidance = " Continue within the original assignment while you can. Return completed only when assigned work is finished. " +
    "Use decision-needed for a concrete decision about requirements, authority or scope. Runtime-owned checks are not a decision. " +
    "For a safe unfinished handoff, return partial inline with empty findings and partialProgress containing done, remaining, changedPaths and reason."

  final case class Progress(done: Vector[String], remaining: Vector[String], changedPaths: Vector[String], reason: String)
  object Progress {
    given Encoder[Progress] = deriveEncoder
    private val decoder: Decoder[Progress] = deriveDecoder
    given Decoder[Progress] = Decoder.instance { cursor =>
      if (cursor.value.asObject.exists(_.keys.toSet == Set("done", "remaining", "changedPaths", "reason")))
        decoder(cursor).flatMap(value => if (valid(value)) Right(value)
          else Left(DecodingFailure("Invalid partial work progress", cursor.history)))
      else Left(DecodingFailure("Partial progress requires done, remaining, changedPaths and reason", cursor.history))
    }
  }

  final case class Resume(result: ContextReference, progress: Progress, baseline: Option[Observation] = None)
  object Resume {
    given Encoder[Resume] = deriveEncoder
    given Decoder[Resume] = deriveDecoder
  }
  final case class File(path: String, index: String, worktree: String, renamedFrom: Option[String], content: Option[String])
  object File {
    given Encoder[File] = deriveEncoder
    given Decoder[File] = deriveDecoder
  }
  final case class Observation(head: String, index: String, files: Vector[File], progressing: Boolean = false)
  object Observation {
    given Encoder[Observation] = deriveEncoder
    given Decoder[Observation] = deriveDecoder
  }

  def eligible(request: Work.Request): Boolean = request != null &&
    Set("ImplementStep", "RepairStep")(request.kind) && request.stepIdentity.nonEmpty

  private def text(value: String): Boolean = value != null && value.trim.nonEmpty &&
    value.length <= 1024 && !value.contains('\u0000')
  private def statements(values: Vector[String]): Boolean =
    values != null && values.size <= 24 && values.distinct == values && values.forall(text)

  def valid(value: Progress): Boolean = value != null && statements(value.done) &&
    statements(value.remaining) && value.remaining.nonEmpty && value.done.forall(!value.remaining.contains(_)) &&
    value.changedPaths != null && value.changedPaths.size <= 128 &&
    value.changedPaths.distinct == value.changedPaths && value.changedPaths.forall(p => text(p) && GitPath.parseC(p).isSuccess) &&
    text(value.reason)

  def validResult(result: Work.Result): Boolean = result != null && result.partialProgress != null &&
    result.partialObservation != null && (if (result.outcome != outcome)
      result.partialProgress.isEmpty && result.partialObservation.isEmpty
    else result.partialProgress.exists(valid) && text(result.summary) &&
      result == Work.Result(outcome, result.summary, Vector.empty, dependencyAdmission = result.dependencyAdmission,
        callerRouteObservation = result.callerRouteObservation, partialProgress = result.partialProgress,
        partialObservation = result.partialObservation))

  def publicResultC(record: Record, result: Work.Result): Consequence[Work.Result] = for {
    _ <- if (record.getAny("partialObservation").isEmpty && record.getAny("partial_observation").isEmpty)
      Consequence.unit else Native.invalid("Only the runtime can observe partial worktree progress")
    progress <- record.getAny("partialProgress").orElse(record.getAny("partial_progress")) match {
      case None => Consequence.success(Option.empty[Progress])
      case Some(_) => for {
        _ <- if (record.fields.map(_.key.toString).toSet.subsetOf(
          Set("outcome", "summary", "findings", "partialProgress", "partial_progress")) &&
          !(record.getAny("partialProgress").nonEmpty && record.getAny("partial_progress").nonEmpty)) Consequence.unit
          else Native.invalid("Partial work cannot change the selected Plan, findings, decisions or authority")
        data <- record.getRecord("partialProgress").orElse(record.getRecord("partial_progress"))
          .map(Consequence.success).getOrElse(Native.invalid("Invalid public partialProgress record"))
        raw <- data.toJsonStringC
        value <- parse(raw).flatMap(_.as[Progress]).fold(e => Native.invalid(e.getMessage), Consequence.success)
      } yield Some(value)
    }
    selected = result.copy(partialProgress = progress)
    _ <- if (validResult(selected)) Consequence.unit else Native.invalid("Partial work requires its bounded progress only")
  } yield selected

  def admitC(request: Work.Request, result: Work.Result): Consequence[Unit] =
    if (!eligible(request)) Native.invalid("Partial work requires an issued Step")
    else request.selectedPlan.steps.find(step => request.stepIdentity.contains(step.identity)) match {
      case Some(step) if eligible(request) && validResult(result) &&
          result.partialProgress.exists(progress => Boundary.pathsOwned(progress.changedPaths, step.ownedPaths)) =>
        Consequence.unit
      case _ => Native.invalid("Partial work must be a current ImplementStep or RepairStep within its original scope")
    }

  def observeC(d: Native.Declaration, core: ActionCall.Core, controller: Ordered.State,
    request: Work.Request): Consequence[Observation] = for {
    step <- request.selectedPlan.steps.find(step => request.stepIdentity.contains(step.identity))
      .map(Consequence.success).getOrElse(Native.invalid("Partial work lost its issued Step"))
    root <- Git.rootC(core)
    before <- Git.observeC(core)
    index <- Git.indexTreeC(core)
    scoped = before.dirty.filter(Boundary.touches(_, step.ownedPaths)).sortBy(_.path)
    _ <- Boundary.continuationC(core, controller.tipSnapshot, before)
    _ <- if (root == d.target.root.toString && before.branch == d.target.localBranch &&
        Boundary.scopedDirty(before.dirty, step.ownedPaths, staged = false) && scoped.size <= 128 &&
        scoped.forall(_.worktree != '!')) Consequence.unit
      else Native.invalid("Partial worktree crosses its original root, branch, ownership or observation bounds")
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    files <- scoped.foldLeft(Consequence.success(Vector.empty[File])) { (prior, entry) => for {
      accumulated <- prior
      path <- WorkspaceFilePath.parseC(entry.path)
      read <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), path, FileRepresentation.Identity,
        FileReadPolicy(ResourceReadLimits(262144)))
      _ <- if (read.bytes.nonEmpty || entry.worktree == 'D' || entry.index == 'D') Consequence.unit
        else Native.invalid("Selected partial worktree input is unavailable")
    } yield accumulated :+ File(entry.path, entry.index.toString, entry.worktree.toString, entry.renamedFrom,
      read.bytes.map(bytes => GoalPhaseNativeScalaCleanup.hashBytes(bytes.toArray))) }
    after <- Git.observeC(core)
    afterindex <- Git.indexTreeC(core)
    _ <- if (before == after && index == afterindex) Consequence.unit
      else Native.invalid("Partial worktree changed during the native observation")
  } yield Observation(before.head, index, files)

  def progressValid(result: Work.Result, observed: Observation): Boolean =
    result.partialProgress.exists(progress =>
      progress.changedPaths.toSet.subsetOf(observed.files.flatMap(file => file.path +: file.renamedFrom.toVector).toSet))

  private def contents(value: Observation): Vector[(String, Option[String])] =
    value.files.map(file => file.path -> file.content)

  def advanced(previous: Option[Observation], observed: Observation): Boolean =
    previous.exists(value => contents(value) != contents(observed))
}
