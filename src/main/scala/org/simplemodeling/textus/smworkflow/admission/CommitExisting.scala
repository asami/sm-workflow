package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workspace.{FileTarget, WorkspaceFilePath, WorkspaceId}
import org.goldenport.configuration.ConfigurationValue
import java.nio.file.{Files, LinkOption, Path}
import java.nio.file.attribute.PosixFilePermission
import scala.util.control.NonFatal
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncManagedGitObservation as G
import RepositorySyncPurpose as P
import WorkflowManagedProcessExecution as E

/** Commit of already existing selected changes. The review route and the
  * direct route are separate explicit starts; nothing here converts one into
  * the other. The selected content, not the live index, is the candidate, so
  * unrelated staged and unstaged work is outside every effect.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object CommitExisting {
  val reviewRoute = "review"
  val directRoute = "direct"
  val reviewOptional = "optional"
  val reviewRequired = "required"
  private val _hooks = Vector("pre-commit", "prepare-commit-msg", "commit-msg", "post-commit",
    "reference-transaction")

  /** skippedChecks are named by the caller and reported as not executed. */
  final case class Selection(route: String, message: String, skippedChecks: Vector[String])
  given Encoder[Selection] = deriveEncoder
  given Decoder[Selection] = deriveDecoder

  def valid(selection: Selection, checks: Vector[String]): Boolean = selection != null &&
    Set(reviewRoute, directRoute)(selection.route) && messageValid(selection.message) &&
    selection.skippedChecks != null && selection.skippedChecks.distinct == selection.skippedChecks &&
    selection.skippedChecks.forall(value => value != null && value.trim.nonEmpty && !value.exists(_.isControl)) &&
    !selection.skippedChecks.exists(checks.contains)

  def messageValid(message: String): Boolean = message != null && message.nonEmpty && message == message.trim &&
    !message.exists(c => c.isControl && c != '\n' && c != '\t')

  /** The start operation supplies the route; the public value cannot change it. */
  def fromPublicC(route: String, value: V.CommitExistingInput): Consequence[StandaloneFixExecution.Input] = {
    val input = StandaloneFixExecution.Input(value.repositoryIdentity, value.requestIdentity, value.objective,
      value.ownedPaths.toVector, value.checks.toVector, value.conditions.toVector,
      value.sourceReferences.toVector.map(r => ContextReference(r.identity, r.revision)), route == reviewRoute,
      value.kind, "off", commitSelection = Some(Selection(route, value.message, value.skippedChecks.toVector)))
    StandaloneFixExecution.inputC(input).map(_ => input)
  }

  /** Host setting. Without it both explicit routes are available. */
  val reviewPolicy: ComponentParameterKey[String] = ComponentParameterKey.optional("sm-workflow.commit.review",
    ComponentParameterDecoder[String] {
      case ConfigurationValue.StringValue(value) if Set(reviewOptional, reviewRequired)(value) => Consequence.success(value)
      case _ => Consequence.configurationInvalid("sm-workflow.commit.review requires optional or required")
    })

  def configuredPolicyC(core: ActionCall.Core): Consequence[String] =
    core.component.map(_.initializationParameters.resolve(reviewPolicy).map(_.value.getOrElse(reviewOptional)))
      .getOrElse(Consequence.success(reviewOptional))

  /** The direct route never satisfies a configured review requirement. */
  def policyC(selection: Selection, policy: String): Consequence[Unit] =
    if (!Set(reviewOptional, reviewRequired)(policy)) _refused_c("the configured commit review policy is unknown: " + policy)
    else if (selection.route == directRoute && policy == reviewRequired)
      _refused_c("the configured policy requires review; start the reviewed commit explicitly")
    else Consequence.unit

  /** Paths of the observed worktree that the selection owns. */
  def selectedPaths(observed: G.Observed, owned: Vector[String]): Vector[String] =
    observed.dirty.flatMap(d => d.path +: d.renamedFrom.toVector).distinct
      .filter(StandaloneFixExecution.owned(_, owned)).sorted

  /** The worktree no longer holds this path. Its directory can be gone as well,
    * so the observed status decides instead of a file read. */
  def absent(dirty: Vector[G.DirtyPath], path: String): Boolean = {
    val entries = dirty.filter(_.path == path)
    (entries.nonEmpty || dirty.exists(_.renamedFrom.contains(path))) &&
      entries.forall(d => d.worktree == 'D' || (d.index == 'D' && d.worktree == ' '))
  }

  enum Change { case Content, ModeOnly, Same }
  /** A staged edit that the worktree already reverted is no change. Equal
    * content that Git still reports as edited, on one side only, is a mode change. */
  def change(dirty: Vector[G.DirtyPath], path: String, base: Option[String], current: Option[String]): Change = {
    val entries = dirty.filter(_.path == path)
    val added = entries.exists(d => Set('A', 'R', 'C')(d.index))
    if (base != current || (base.isEmpty && !added)) Change.Content
    else if (entries.exists(d => (d.index == ' ' && Set('M', 'T')(d.worktree)) ||
        (d.worktree == ' ' && Set('M', 'T')(d.index)))) Change.ModeOnly
    else Change.Same
  }

  /** Selected paths whose worktree content differs from the base commit. */
  def changedPathsC(core: ActionCall.Core, observed: G.Observed, owned: Vector[String]): Consequence[Vector[String]] = {
    val paths = selectedPaths(observed, owned)
    if (paths.isEmpty) Consequence.success(paths)
    else for {
      workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
      originals <- GoalPhaseNativeReviewPackage.completeFilesC(core, observed.tree, paths).map(_.toMap)
      contents <- _contents_c(core, workspace, observed.dirty, paths)
      changes = contents.map(c => c.path -> change(observed.dirty, c.path, originals.get(c.path), c.text))
      reverted <- _reverted_modes_c(core, observed, changes.collect { case (path, Change.Same) => path })
      modes = changes.collect { case (path, Change.ModeOnly) => path } ++ reverted
      _ <- if (modes.isEmpty) Consequence.unit else _refused_c("a file mode change cannot be committed: " + modes.mkString(", "))
    } yield changes.collect { case (path, Change.Content) => path }
  }

  /** With equal content but edits on both sides, the status letters do not show
    * whether the worktree also reverted the mode. */
  private def _reverted_modes_c(core: ActionCall.Core, observed: G.Observed, paths: Vector[String]): Consequence[Vector[String]] =
    if (paths.isEmpty) Consequence.success(Vector.empty)
    else for {
      before <- GitObjectId.parseC(observed.tree)
      after <- G.indexTreeC(core).flatMap(GitObjectId.parseC)
      staged <- E.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
      root <- G.rootC(core)
      found <- staged.filter(c => c.oldBlob.nonEmpty && paths.contains(c.path.value))
        .foldLeft(Consequence.success(Vector.empty[String])) { (prior, change) => for {
          values <- prior
          executable <- _executable_c(root, change.path.value)
        } yield if (executable == (change.oldMode == "100755")) values else values :+ change.path.value }
    } yield found

  /** The typed commit runs no Git hook, so an installed one must not be skipped silently. */
  def hooksC(core: ActionCall.Core): Consequence[Unit] = for {
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    head <- _text_c(core, workspace, ".git/HEAD").recoverWith(_ => Consequence.success(None))
    _ <- if (head.nonEmpty) Consequence.unit
      else _refused_c("Git hooks cannot be examined because the Git directory is outside this checkout")
    config <- _text_c(core, workspace, ".git/config")
    _ <- if (configuresHooks(config.getOrElse(""))) _refused_c("core.hooksPath is configured and its hooks would not run")
      else Consequence.unit
    // A missing directory reads as an absent file; an existing one is refused as a file.
    directory <- _text_c(core, workspace, ".git/hooks").map(_ => false).recoverWith(_ => Consequence.success(true))
    found <- (if (directory) _hooks else Vector.empty).foldLeft(Consequence.success(Vector.empty[String])) { (prior, name) => for {
      names <- prior
      content <- _text_c(core, workspace, ".git/hooks/" + name)
    } yield if (content.nonEmpty) names :+ name else names }
    _ <- if (found.isEmpty) Consequence.unit
      else _refused_c("installed Git hooks would not run: " + found.mkString(", "))
  } yield ()

  def configuresHooks(config: String): Boolean =
    config.linesIterator.exists(_.trim.toLowerCase(java.util.Locale.ROOT).matches("(\\[core\\]\\s*)?hookspath\\s*=.*"))

  /** Creates unreferenced Git objects only; HEAD, index and files stay as they are. */
  def prepareC(core: ActionCall.Core, observed: G.Observed, paths: Vector[String],
    message: String): Consequence[P.Candidate] = for {
    _ <- if (paths.nonEmpty) Consequence.unit else _refused_c("the selection contains no change")
    index <- G.indexTreeC(core)
    parent <- GitObjectId.parseC(observed.head)
    tree <- GitObjectId.parseC(index)
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    contents <- _contents_c(core, workspace, observed.dirty, paths)
    changes <- contents.foldLeft(Consequence.success(Vector.empty[GitPurposeChange])) { (prior, content) => for {
      values <- prior
      path <- GitPath.parseC(content.path)
    } yield values :+ GitPurposeChange(path, content.text, content.text) }
    selection <- _selection_c(paths, message)
    request = GitPurposeRequest(parent, tree, changes)
    result <- E.executePurposeC(core, GitOperation.PreparePurposeCandidate(selection.identity, request), selection)
    candidate <- if (result.outcome == GitExecutionOutcome.Succeeded) result.valueC
      else _refused_c("Git did not accept the selected content: " + _git_detail(result))
    _ <- if (candidate.request == request && candidate.message == message) Consequence.unit
      else _refused_c("Git returned a candidate for a different selection")
  } yield P.Candidate(candidate.request.parent.value, candidate.request.index.value, candidate.commit.value,
    candidate.tree.value, candidate.projectedIndex.value, contents, contents, candidate.message,
    worktreeBefore = candidate.worktreeBefore.map(_.value), worktreeAfter = candidate.worktreeAfter.map(_.value))

  /** The exact delta from the base commit to the candidate tree. The live index
    * may hold unrelated work, so it is never the source of this diff. */
  def candidateC(core: ActionCall.Core, observed: G.Observed, prepared: P.Candidate): Consequence[StandaloneFixExecution.Candidate] = for {
    before <- GitObjectId.parseC(observed.tree)
    after <- GitObjectId.parseC(prepared.tree)
    changes <- E.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
    paths = changes.map(_.path.value)
    _ <- if (paths.toSet.subsetOf(prepared.changes.map(_.path).toSet)) Consequence.unit
      else _refused_c("the candidate contains a path outside the selection")
    existing = changes.filter(_.oldBlob.nonEmpty).map(_.path.value)
    // The typed read admits no empty selection, and new files have no original.
    originals <- if (existing.isEmpty) Consequence.success(Map.empty[String, String])
      else GoalPhaseNativeReviewPackage.completeFilesC(core, observed.tree, existing).map(_.toMap)
    _ <- if (existing.forall(originals.contains)) Consequence.unit
      else _refused_c("the original content of a selected file is not available as text")
    root <- G.rootC(core)
    _ <- changes.filter(_.newBlob.nonEmpty).foldLeft(Consequence.unit) { (prior, change) => for {
      _ <- prior
      executable <- _executable_c(root, change.path.value)
      _ <- if (executable == (change.newMode == "100755")) Consequence.unit
        else _refused_c("a file mode change cannot be committed: " + change.path.value)
    } yield () }
    current = prepared.changes.map(content => content.path -> content.text).toMap
    texts = changes.map { change =>
      val path = change.path.value
      unifiedDiff(path, originals.get(path), current.get(path).flatten, change.oldMode, change.newMode,
        change.oldBlob.map(_.value), change.newBlob.map(_.value))
    }
  } yield StandaloneFixExecution.Candidate(observed.head, prepared.tree, paths, texts.mkString)

  /** One hunk around the changed lines, in Git's unified format. */
  def unifiedDiff(path: String, before: Option[String], after: Option[String], oldMode: String, newMode: String,
    oldBlob: Option[String], newBlob: Option[String]): String = {
    val old = _lines(before.getOrElse(""))
    val current = _lines(after.getOrElse(""))
    val zeros = "0" * oldBlob.orElse(newBlob).fold(40)(_.length)
    val index = "index " + oldBlob.getOrElse(zeros) + ".." + newBlob.getOrElse(zeros)
    val modes = (before, after) match {
      case (None, _) => Vector("new file mode " + newMode, index)
      case (_, None) => Vector("deleted file mode " + oldMode, index)
      case _ => Vector(index + " " + newMode)
    }
    val names = Vector("--- " + before.fold("/dev/null")(_ => "a/" + path), "+++ " + after.fold("/dev/null")(_ => "b/" + path))
    val prefix = old.zip(current).takeWhile(_ == _).size
    val limit = math.min(old.size, current.size) - prefix
    val suffix = old.reverseIterator.zip(current.reverseIterator).take(limit).takeWhile(_ == _).size
    val header = ("diff --git a/" + path + " b/" + path) +: modes
    if (old == current) header.mkString("", "\n", "\n")
    else {
      val start = math.max(0, prefix - _context)
      val trailing = math.min(suffix, _context)
      val oldcount = old.size - suffix + trailing - start
      val newcount = current.size - suffix + trailing - start
      def _range_(count: Int): String = (if (count == 0) start else start + 1).toString + "," + count
      val body = old.slice(start, prefix).map(" " + _) ++ old.slice(prefix, old.size - suffix).map("-" + _) ++
        current.slice(prefix, current.size - suffix).map("+" + _) ++
        old.slice(old.size - suffix, old.size - suffix + trailing).map(" " + _)
      (header ++ names :+ s"@@ -${_range_(oldcount)} +${_range_(newcount)} @@").mkString("", "\n", "\n") +
        body.map(line => if (line.endsWith("\n")) line else line + "\n\\ No newline at end of file\n").mkString
    }
  }
  private val _context = 3
  private def _lines(text: String): Vector[String] = text.split("(?<=\n)", -1).toVector.filter(_.nonEmpty)

  /** Selected content, base and index still equal the prepared candidate. */
  def freshC(core: ActionCall.Core, candidate: P.Candidate): Consequence[Boolean] = for {
    observed <- G.observeC(core)
    index <- G.indexTreeC(core)
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    same <- candidate.expected.foldLeft(Consequence.success(true)) { (prior, content) => for {
      equal <- prior
      text <- _content_c(core, workspace, observed.dirty, content.path)
    } yield equal && text == content.text }
  } yield same && observed.head == candidate.parent && index == candidate.index

  /** The caller retains its commit intent first. Git revalidates the whole candidate. */
  def commitC(core: ActionCall.Core, candidate: P.Candidate): Consequence[GitExecutionResult[?]] = for {
    selection <- _selection_c(candidate.changes.map(_.path), candidate.message)
    selected <- P.producerC(candidate)
    result <- E.executePurposeC(core, GitOperation.CommitPurposeCandidate(selection.identity, selected), selection)
  } yield result

  enum Installed { case Committed, IndexDiffers, Absent, Different }
  /** Re-entry observes the branch instead of repeating an uncertain commit. Git
    * moves HEAD before the index, so HEAD alone does not prove completion. */
  def installedC(core: ActionCall.Core, candidate: P.Candidate): Consequence[Installed] = for {
    observed <- G.observeC(core)
    index <- G.indexTreeC(core)
  } yield installed(observed.head, index, observed.dirty, candidate)
  def installed(head: String, index: String, dirty: Vector[G.DirtyPath], candidate: P.Candidate): Installed = {
    val paths = candidate.changes.map(_.path).toSet
    val staged = dirty.exists(d => !Set(' ', '?', '!')(d.index) && (d.path +: d.renamedFrom.toVector).exists(paths))
    if (head == candidate.commit) {
      if (index == candidate.projectedIndex || !staged) Installed.Committed else Installed.IndexDiffers
    }
    else if (head == candidate.parent) Installed.Absent
    else Installed.Different
  }

  private def _selection_c(paths: Vector[String], message: String): Consequence[GitSelectionParameters] = for {
    identity <- GitSelectionId.parseC("commit-existing")
    selected <- paths.foldLeft(Consequence.success(Vector.empty[GitPath]))((prior, value) => for {
      values <- prior
      path <- GitPath.parseC(value)
    } yield values :+ path)
  } yield GitSelectionParameters(identity, selected, Some(message))

  private def _contents_c(core: ActionCall.Core, workspace: WorkspaceId, dirty: Vector[G.DirtyPath],
    paths: Vector[String]): Consequence[Vector[P.Content]] =
    paths.foldLeft(Consequence.success(Vector.empty[P.Content])) { (prior, path) => for {
      values <- prior
      text <- _content_c(core, workspace, dirty, path)
    } yield values :+ P.Content(path, text) }

  private def _content_c(core: ActionCall.Core, workspace: WorkspaceId, dirty: Vector[G.DirtyPath],
    path: String): Consequence[Option[String]] =
    if (absent(dirty, path)) Consequence.success(None) else _text_c(core, workspace, path)

  private def _executable_c(root: String, path: String): Consequence[Boolean] = try {
    Consequence.success(Files.getPosixFilePermissions(Path.of(root).resolve(path), LinkOption.NOFOLLOW_LINKS)
      .contains(PosixFilePermission.OWNER_EXECUTE))
  } catch { case NonFatal(_) => _refused_c("the file mode cannot be examined: " + path) }

  /** Git names the file and line, for example for trailing whitespace. */
  private def _git_detail(result: GitExecutionResult[?]): String = {
    val process = result.processResult
    val text = (WorkflowSbtCapture.text(process.stdout).value + "\n" + WorkflowSbtCapture.text(process.stderr).value).trim
    if (text.isEmpty) result.outcome.toString else text.take(_detail_limit)
  }
  private val _detail_limit = 1000

  private def _text_c(core: ActionCall.Core, workspace: WorkspaceId, value: String): Consequence[Option[String]] = for {
    path <- WorkspaceFilePath.parseC(value)
    file <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), path)
  } yield file.text

  private def _refused_c[A](message: String): Consequence[A] =
    Consequence.stateConflict("Commit of existing changes: " + message)
}
