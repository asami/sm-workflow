/**
 * @since   Oct. 27, 2026
 * @version Dec. 25, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import cats.Eq
import org.goldenport.Consequence
import org.goldenport.util.TypeSafeCollections.*
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentInitializationParameters, ComponentParameterDecoder, ComponentParameterKey}
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.*
import org.goldenport.configuration.ConfigurationValue
import WorkflowManagedProcessExecution as E
import RepositorySyncManagedGitObservation as G

/** One bounded preparation pass. The caller persists Planned before applying it;
  * original Git blobs identify both the expected source and exact postcondition.
  * This owner neither admits product work nor changes any repair counter.
  */
private[smworkflow] object CommitHygiene {
  private val _path_equality: Eq[String] = Eq.fromUniversalEquals[String]
  val autoFix = "auto-fix"
  val error = "error"
  val declaration: ComponentParameterKey[String] = ComponentParameterKey.optional(
    "sm-workflow.commit.hygiene.mode", ComponentParameterDecoder {
      case ConfigurationValue.StringValue(value) => decodeC(value)
      case _ => Consequence.configurationInvalid("sm-workflow.commit.hygiene.mode requires auto-fix or error")
    })
  def decodeC(value: String): Consequence[String] = if (Set(autoFix, error)(value)) Consequence.success(value)
    else Consequence.configurationInvalid("sm-workflow.commit.hygiene.mode requires auto-fix or error")
  def resolveC(parameters: ComponentInitializationParameters): Consequence[String] =
    parameters.resolve(declaration).map(_.value.getOrElse(autoFix))

  final case class Correction(path: String, mode: String, originalBlob: String, stagingOrdinal: Int)
  object Correction {
    given Encoder[Correction] = deriveEncoder
    given Decoder[Correction] = deriveDecoder
  }
  final case class Record(mode: String, outcome: String, findings: Vector[String], corrections: Vector[Correction], diagnostic: String,
    originalIndex: String = "")
  object Record {
    given Encoder[Record] = deriveEncoder
    given Decoder[Record] = deriveDecoder
  }
  def valid(value: Record): Boolean = value != null && Set(autoFix, error)(value.mode) &&
    Set("clean", "planned", "corrected", "diagnostic", "remaining-findings")(value.outcome) &&
    value.findings != null && value.corrections != null && value.diagnostic != null && value.corrections.size <= 256 &&
    value.corrections.map(_.path).distinct.size == value.corrections.size && value.corrections.forall(c => c != null &&
      trailingSupported(c.path) && Set("100644", "100755")(c.mode) && GitObjectId.parseC(c.originalBlob).isSuccess &&
      c.stagingOrdinal > 0 && c.stagingOrdinal <= 256) &&
    (value.outcome != "planned" || (value.mode == autoFix && value.corrections.nonEmpty && GitObjectId.parseC(value.originalIndex).isSuccess))

  def supported(path: String): Boolean = path != null &&
    (path.endsWith(".cml") || (path.startsWith("docs/") && path.endsWith(".md"))) &&
    !path.split("/").exists(part => Set("test", "tests", "fixtures", "expected", "golden", "snapshots")(part.toLowerCase(java.util.Locale.ROOT))) &&
    WorkspaceFilePath.parseC(path).isSuccess
  def corrected(text: String): Option[String] = Option(text).filter(t => t.endsWith("\n\n") &&
    !t.contains('\r') && !t.contains('\u0000')).flatMap { original =>
      val body = original.reverse.dropWhile(_ == '\n').reverse
      Option.when(body.nonEmpty)(body + "\n")
    }
  /** Findings of one path. Lines count from 1 in the checked index blob. */
  final case class Flagged(path: String, trailingLines: Vector[Int], eof: Boolean)
  private val _trailing_finding = "^(.+):([1-9][0-9]{0,8}): trailing whitespace\\.$".r
  private val _eof_finding = "^(.+):[1-9][0-9]*: new blank line at EOF\\.$".r

  /** Reads the retained Git findings. None when any finding is of another kind. */
  def flagged(findings: Vector[String]): Option[Vector[Flagged]] = {
    def _path_(value: String): Option[String] = Option.when(
      !value.exists(c => c.isControl || c == '"' || c == '\\') && GitPath.parseC(value).isSuccess)(value)
    val parsed = Option(findings).toVector.flatten.map {
      case _trailing_finding(path, line) => _path_(path).map(p => (p, line.toIntOption))
      case _eof_finding(path) => _path_(path).map(p => (p, None))
      case _ => None
    }
    Option.when(parsed.nonEmpty && parsed.forall(_.nonEmpty))(parsed.flatten.groupBy(_._1).toVector.sortBy(_._1).map {
      case (path, values) => Flagged(path, values.flatMap(_._2).distinct.sorted, values.exists(_._2.isEmpty))
    })
  }

  /** Files whose trailing spaces may be removed. Expected data keeps its bytes. */
  def trailingSupported(path: String): Boolean = path != null &&
    !path.split("/").exists(part => Set("fixtures", "expected", "golden", "snapshots")(part.toLowerCase(java.util.Locale.ROOT))) &&
    WorkspaceFilePath.parseC(path).isSuccess

  /** Removes trailing spaces and tabs from the reported lines only. A blank line
    * that this leaves at the end of the file is removed too.
    */
  def correctedLines(text: String, value: Flagged): Option[String] = Option(text).filter(t =>
    !t.contains('\r') && !t.contains('\u0000')).flatMap { original =>
      val lines = original.split("\n", -1).toVector
      def _strip_(line: String): String = line.reverse.dropWhile(c => c == ' ' || c == '\t').reverse
      val valid = value.trailingLines.forall(n => n >= 1 && n <= lines.size && _strip_(lines(n - 1)) != lines(n - 1))
      val selected = value.trailingLines.toSet
      val stripped = lines.zipWithIndex.map { case (line, index) => if (selected(index + 1)) _strip_(line) else line }.mkString("\n")
      val result = if (value.eof || (stripped.endsWith("\n\n") && !original.endsWith("\n\n"))) corrected(stripped) else Some(stripped)
      if (valid) result.filter(next => next.exists(_ != '\n') && next != original) else None
    }

  /** True when `after` removes only whitespace that a retained check reported for `before`. */
  def reportedCorrection(before: String, after: String, value: Flagged): Boolean = before != null && after != null && {
    val original = before.split("\n", -1).toVector
    val current = after.split("\n", -1).toVector
    val selected = value.trailingLines.filter(n => n <= original.size && (n > current.size || original(n - 1) != current(n - 1)))
    selected.nonEmpty && Vector(value.eof, false).distinct.exists(eof =>
      correctedLines(before, value.copy(trailingLines = selected, eof = eof)).contains(after))
  }
  private def _next(record: Record, path: String, text: String): Option[String] =
    flagged(record.findings).toVector.flatten.find(_.path == path).filter(_.trailingLines.nonEmpty)
      .fold(corrected(text))(correctedLines(text, _))
  def partialDiagnostic(dirty: Vector[G.DirtyPath], paths: Vector[String]): Option[String] =
    Option.when(dirty.exists(d => paths.contains(d.path) && d.worktree != ' '))(
      "Commit hygiene preserves partial staging: the affected file's worktree differs from its index; typed Git cannot update only its index. No hygiene write or staging was performed.")

  private[admission] def stagingOrdinal(staging: Vector[String], path: String): Int = staging.typeSafe.indexOfEq(path)(using _path_equality) match {
    case -1 => staging.indexWhere(owner => path.startsWith(owner + "/")) + 1
    case index => index + 1
  }
  private def _selection_c(correction: Correction): Consequence[GitSelectionParameters] = for {
    identity <- GitSelectionId.parseC("goal-path-" + correction.stagingOrdinal)
    path <- GitPath.parseC(correction.path)
  } yield GitSelectionParameters(identity, Vector(path), None)
  private def _preflight_c(core: ActionCall.Core, correction: Correction): Consequence[Unit] = for {
    selection <- _selection_c(correction)
    workspace <- WorkspaceId.parseC("sm-workflow-repository")
    _ <- GitExecutionPreflight.validateC(core.executionContext, GitTarget(workspace, Some(selection)),
      GitOperation.StageSelectedAll(selection.identity))
  } yield ()

  def planC(core: ActionCall.Core, mode: String, check: GitIndexCheck, owned: Vector[String],
    staging: Vector[String], parentTree: String, alreadyCorrected: Boolean = false,
    trailing: Boolean = false, excluded: Vector[String] = Vector.empty): Consequence[Record] = {
    val eofpaths = Option.when(check.onlyEofBlankLines)(check.eofBlankLinePaths.toVector.map(_.value).sorted)
      .filter(paths => paths.nonEmpty && paths.forall(supported))
    val trailingpaths = Option.when(trailing && !check.onlyEofBlankLines)(flagged(check.findingKeys.toVector.sorted)).flatten
      .filter(_.forall(value => trailingSupported(value.path) && !excluded.contains(value.path) &&
        (!value.eof || supported(value.path) || value.trailingLines.nonEmpty))).map(_.map(_.path))
    val selectedpaths = eofpaths.orElse(trailingpaths).filter(_.forall(path =>
      owned.exists(owner => path == owner || path.startsWith(owner + "/")) &&
        stagingOrdinal(staging, path) > 0 && stagingOrdinal(staging, path) <= 256)).getOrElse(Vector.empty)
    def diagnostic(message: String, outcome: String = "diagnostic") = Record(mode, outcome,
      check.findingKeys.toVector.sorted, Vector.empty, message)
    for {
      _ <- decodeC(mode)
      native <- G.inspectC(core)
      record <- if (check.findingKeys.isEmpty) Consequence.success(Record(mode, "clean", Vector.empty, Vector.empty, "Selected index is clean"))
        else if (mode == error) Consequence.success(diagnostic("Commit hygiene mode=error; findings retained without edits or commit"))
        else if (alreadyCorrected) Consequence.success(diagnostic("Commit hygiene performed one pass; remaining findings require ordinary handling", "remaining-findings"))
        else if (selectedpaths.isEmpty)
          Consequence.success(diagnostic(if (trailing) "Automatic correction supports trailing whitespace on selected registered files outside completion records, fixtures, expected, golden and snapshots, and blank lines at the end of CML or docs Markdown files"
            else "Only EOF-only findings on selected registered CML or docs Markdown files support automatic correction"))
        else partialDiagnostic(native.observed.dirty, selectedpaths) match {
          case Some(message) => Consequence.success(diagnostic(message))
          case None => for {
            before <- GitObjectId.parseC(parentTree)
            index <- G.indexTreeC(core).flatMap(GitObjectId.parseC)
            changes <- E.executeGitC(core, GitOperation.TreeChanges(before, index)).flatMap(_.valueC)
            uncorrectable <- if (check.onlyEofBlankLines) Consequence.success(Vector.empty[String])
              else _uncorrectable_c(core, diagnostic(""), selectedpaths, changes)
            result <- if (uncorrectable.nonEmpty) Consequence.success(diagnostic(
              "Automatic whitespace correction requires regular UTF-8 LF text whose reported lines end in spaces or tabs: " + uncorrectable.mkString(", ")))
            else for {
              preparation <- Consequence.success(diagnostic("Bounded whitespace preparation"))
              planned <- selectedpaths.foldLeft(Consequence.success(Vector.empty[Correction])) { (prior, selected) => for {
                saved <- prior
                path <- GitPath.parseC(selected)
                change <- changes.find(c => c.path == path && Set("100644", "100755")(c.newMode) && c.newBlob.nonEmpty)
                  .map(Consequence.success).getOrElse(Consequence.stateConflict("Reported path has no complete regular index blob"))
                blobId <- change.newBlob.map(Consequence.success).getOrElse(Consequence.stateConflict("Reported path has no complete regular index blob"))
                blob <- E.executeGitC(core, GitOperation.BlobContent(blobId)).flatMap(_.valueC)
                text <- blob.text.filter(t => t.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector == blob.bytes && _next(preparation, path.value, t).nonEmpty)
                  .map(Consequence.success).getOrElse(Consequence.stateConflict("Whitespace correction requires complete UTF-8 LF text; original bytes retained"))
                correction = Correction(path.value, change.newMode, blobId.value, stagingOrdinal(staging, path.value))
                _ <- _preflight_c(core, correction)
                file <- WorkspaceFilePath.parseC(path.value)
                workspace <- WorkspaceId.parseC("sm-workflow-repository")
                actual <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), file)
                _ <- if (actual.text.contains(text)) Consequence.unit else Consequence.stateConflict("Selected worktree file differs from selected index; no hygiene write")
              } yield saved :+ correction }
            } yield Record(mode, "planned", check.findingKeys.toVector.sorted, planned, if (check.onlyEofBlankLines) "Bounded CML or docs Markdown terminal-LF preparation" else "Bounded removal of the reported trailing whitespace", index.value)
          } yield result
        }
    } yield record
  }

  /** Reported files whose complete index blob has no exact bounded correction. */
  private def _uncorrectable_c(core: ActionCall.Core, record: Record, paths: Vector[String],
    changes: Vector[GitTreeChange]): Consequence[Vector[String]] =
    paths.foldLeft(Consequence.success(Vector.empty[String])) { (prior, path) => for {
      saved <- prior
      text <- changes.find(c => c.path.value == path && Set("100644", "100755")(c.newMode)).flatMap(_.newBlob) match {
        case None => Consequence.success(Option.empty[String])
        case Some(id) => E.executeGitC(core, GitOperation.BlobContent(id)).flatMap(_.valueC).map(blob =>
          blob.text.filter(_.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector == blob.bytes))
      }
    } yield if (text.flatMap(_next(record, path, _)).nonEmpty) saved else saved :+ path }

  /** Re-entry observes either exact before or exact after. A changed third value
    * refuses; clean postconditions are staged without rewriting the file again.
    */
  def applyC(core: ActionCall.Core, record: Record): Consequence[Unit] = for {
    _ <- if (valid(record) && record.outcome == "planned") Consequence.unit
      else Consequence.stateConflict("Hygiene application has no retained bounded plan")
    _ <- record.corrections.foldLeft(Consequence.unit) { (prior, correction) =>
      prior.flatMap(_ => _preflight_c(core, correction))
    }
    indexed <- _index_corrections_c(core, record)
    prepared <- record.corrections.foldLeft(Consequence.success(Vector.empty[(Correction, WorkspaceFilePath, String, String)])) { (prior, c) => for {
      saved <- prior
      id <- GitObjectId.parseC(c.originalBlob)
      blob <- E.executeGitC(core, GitOperation.BlobContent(id)).flatMap(_.valueC)
      original <- blob.text.filter(t => t.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector == blob.bytes)
        .map(Consequence.success).getOrElse(Consequence.stateConflict("Original hygiene blob is not complete text"))
      next <- _next(record, c.path, original).map(Consequence.success).getOrElse(Consequence.stateConflict("Retained hygiene blob is not supported"))
      path <- WorkspaceFilePath.parseC(c.path)
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      actual <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), path)
      _ <- if (actual.text.contains(original) || actual.text.contains(next)) Consequence.unit
        else Consequence.stateConflict("Hygiene source changed; no overwrite or staging")
    } yield saved :+ (c, path, original, next) }
    _ <- prepared.foldLeft(Consequence.unit) { case (prior, (c, path, original, next)) => prior.flatMap { _ => for {
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      actual <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), path)
      _ <- if (actual.text.contains(next)) Consequence.unit else WorkflowFileExecution.writeTextC(core, FileTarget(workspace), path,
        next, FileWriteMode.UpdateExisting(original)).flatMap { written => if (written.outcome == FileWriteOutcome.Updated)
          Consequence.unit else Consequence.stateConflict("Hygiene replacement conflicted; no commit") }
      _ <- if (indexed.contains(c.path)) Consequence.unit else _selection_c(c).flatMap(selection =>
        E.executeSelectedGitC(core, GitOperation.StageSelectedAll(selection.identity), selection,
          "sm-workflow-repository").flatMap(_.valueC))
    } yield () } }
    after <- _index_corrections_c(core, record)
    _ <- if (after == record.corrections.map(_.path).toSet) Consequence.unit
      else Consequence.stateConflict("Hygiene staging did not establish every exact selected postcondition")
  } yield ()

  private def _index_corrections_c(core: ActionCall.Core, record: Record): Consequence[Set[String]] = for {
    original <- GitObjectId.parseC(record.originalIndex)
    current <- G.indexTreeC(core).flatMap(GitObjectId.parseC)
    changes <- E.executeGitC(core, GitOperation.TreeChanges(original, current)).flatMap(_.valueC)
    _ <- changes.foldLeft(Consequence.unit) { (prior, change) => prior.flatMap { _ => for {
      correction <- record.corrections.find(c => c.path == change.path.value && change.oldBlob.exists(_.value == c.originalBlob) &&
        change.oldMode == c.mode && change.newMode == c.mode && change.status == "M" && change.newBlob.nonEmpty)
        .map(Consequence.success).getOrElse(Consequence.stateConflict("Hygiene index changed outside its exact planned suffix corrections"))
      before <- E.executeGitC(core, GitOperation.BlobContent(change.oldBlob.get)).flatMap(_.valueC)
      after <- E.executeGitC(core, GitOperation.BlobContent(change.newBlob.get)).flatMap(_.valueC)
      _ <- if (before.text.flatMap(_next(record, change.path.value, _)).exists(text => after.bytes == text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector))
        Consequence.unit else Consequence.stateConflict("Hygiene index postcondition contains other bytes")
    } yield () } }
  } yield changes.map(_.path.value).toSet
}
