package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitBlobContent, GitObjectId, GitOperation, GitPath, GitSelectionId, GitSelectionParameters}

/** Supply a complete issued patch with text observed from its frozen candidate tree.
  * @since   Nov. 29, 2026
  * @version Nov. 29, 2026
  */
private[admission] object GoalPhaseNativeReviewPackage {
  private val _regular_modes = Set("100644", "100755")
  private val _index = "index ([0-9a-f]{4,64})\\.\\.([0-9a-f]{4,64})(?: (100644|100755))?".r
  private val _hunk = "@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@(?: .*)?".r
  private val _no_line_end = "\\ No newline at end of file\n"
  private val _context_lines = 6
  private val _modified_context_lines = 4
  private val _scala_name_part = "[\\p{L}\\p{M}\\p{Nd}_$]"
  private val _scala_name = "[\\p{L}_$]" + _scala_name_part + "*"
  private val _scala_reference = ("(?<!" + _scala_name_part + ")" + _scala_name + "(?!" + _scala_name_part + ")").r
  private val _scala_declaration = ("^\\h*(?:(?:(?:private|protected)(?:\\[" + _scala_name +
    "\\])?|abstract|case|final|implicit|inline|lazy|opaque|open|override|sealed|transparent|infix|erased)\\h+)*" +
    "(?:class|trait|object|enum|def|val|var|type)\\h+(" + _scala_name + ")(?=$|[\\h\\[(:=\\r\\n])").r
  private val _scala_header = "^\\h*(?:package|import)\\h+[\\w.]+\\h*\\r?\\n?$".r

  private enum Change {
    case Added, Modified, Deleted, ModeOnly
  }

  private final case class Range(offset: Int, count: Int) {
    def end: Int = offset + count
  }

  private final case class Hunk(before: Range, after: Range, candidate: Vector[String], removed: Vector[String])
  private final case class Patch(path: String, change: Change, mode: String, blob: Option[String], hunks: Vector[Hunk])
  private final case class File(name: String, content: String) {
    def bytes: Int = Json.obj("name" -> Json.fromString(name),
      "content" -> Json.fromString(content)).noSpaces.getBytes(UTF_8).length
  }
  private final case class Material(full: File, compact: Option[File])
  final case class MaterialObservation(files: Option[Vector[(String, String)]], minimumBytes: Option[Long])

  def deletedName(path: String): String = s"$path [deleted from candidate]"

  val addedContent: String = "[Complete candidate text for this file is in the issued diff.]"

  def addedMarkersMatch(changedPaths: Vector[String], diff: String, markerPaths: Vector[String]): Boolean =
    markerPaths.isEmpty || _patches(changedPaths, diff).exists { patches =>
      val added = patches.collect { case patch if patch.change == Change.Added => patch.path }.toSet
      markerPaths.forall(added.contains)
    }

  /** The limit is the encoded files-array budget after reserving the rest of the review packet. */
  def materialC(core: ActionCall.Core, tree: String, changedPaths: Vector[String],
    diff: String, limit: Int, requiredPaths: Vector[String] = Vector.empty): Consequence[Option[Vector[(String, String)]]] =
    measuredMaterialC(core, tree, changedPaths, diff, limit, requiredPaths).map(_.files)

  def measuredMaterialC(core: ActionCall.Core, tree: String, changedPaths: Vector[String],
    diff: String, limit: Int, requiredPaths: Vector[String]): Consequence[MaterialObservation] =
    _assemble_c(changedPaths, diff, limit, paths => _read_c(core, tree, paths), requiredPaths)

  /** A source replacement can be compared only against its complete retained blob. */
  def completeFilesC(core: ActionCall.Core, tree: String, paths: Vector[String]): Consequence[Vector[(String, String)]] = for {
    selected <- paths.foldLeft(Consequence.success(Vector.empty[GitPath]))((prior, path) =>
      prior.flatMap(found => GitPath.parseC(path).map(found :+ _)))
    observed <- _read_c(core, tree, selected)
  } yield paths.zip(observed).flatMap { (path, entry) =>
    _whole_source(path, entry).map(value => value.full.name -> value.full.content)
  }

  private[admission] def assembleC(changedPaths: Vector[String], diff: String, limit: Int,
    readC: Vector[GitPath] => Consequence[Vector[Option[(String, String, GitBlobContent)]]],
    requiredPaths: Vector[String] = Vector.empty): Consequence[Option[Vector[(String, String)]]] =
    _assemble_c(changedPaths, diff, limit, readC, requiredPaths).map(_.files)

  private def _assemble_c(changedPaths: Vector[String], diff: String, limit: Int,
    readC: Vector[GitPath] => Consequence[Vector[Option[(String, String, GitBlobContent)]]],
    requiredPaths: Vector[String]): Consequence[MaterialObservation] = {
    val unavailable = MaterialObservation(None, None)
    val prepared = for {
      patches <- _patches(changedPaths, diff)
      extra = requiredPaths.distinct.filterNot(changedPaths.contains)
      paths <- _sequence((changedPaths ++ extra).map(GitPath.parseC(_).toOption))
      if limit > 2
    } yield (patches, extra, paths)
    prepared match {
      case None => Consequence.success(unavailable)
      case Some((patches, extra, paths)) => readC(paths).map { rows =>
        if (rows.size != paths.size) unavailable
        else {
          val changed = patches.zip(rows).map((patch, row) => _source(patch, row))
          lazy val references = patches.iterator.flatMap(_.hunks).flatMap(hunk => hunk.candidate.iterator ++ hunk.removed)
            .flatMap(_scala_reference.findAllIn).toSet
          val unchanged = extra.zip(rows.drop(patches.size)).map { (path, row) =>
            _whole_source(path, row).map { material =>
              val compact = Option.when(path.endsWith(".scala"))(_anchored_excerpt(material.full.content, references))
                .flatten.map(text => File(path, text))
              material.copy(compact = compact)
            }
          }
          _sequence(changed ++ unchanged).fold(unavailable)(_fit(_, limit))
        }
      }.recoverWith(_ => Consequence.success(unavailable))
    }
  }

  private def _read_c(core: ActionCall.Core, tree: String,
    paths: Vector[GitPath]): Consequence[Vector[Option[(String, String, GitBlobContent)]]] = for {
    objectid <- GitObjectId.parseC(tree)
    identity <- GitSelectionId.parseC("review-package-files")
    selected = GitSelectionParameters(identity, paths)
    rows <- WorkflowManagedProcessExecution.executePurposeC(core, GitOperation.TreeEntries(objectid, identity), selected).flatMap(_.valueC)
    _ <- if (rows.map(_.path) == paths) Consequence.unit
      else Consequence.stateConflict("The selected candidate tree did not return its exact review paths")
    observed <- rows.foldLeft(Consequence.success(Vector.empty[Option[(String, String, GitBlobContent)]])) { (prior, row) =>
      prior.flatMap { values =>
        row.entry match {
          case None => Consequence.success(values :+ None)
          case Some(entry) => WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(entry.blob))
            .flatMap(_.valueC).map(content => values :+ Some((entry.mode, entry.blob.value, content)))
        }
      }
    }
  } yield observed

  private def _patches(paths: Vector[String], diff: String): Option[Vector[Patch]] = {
    if (paths.isEmpty || paths.distinct.size != paths.size || diff.isEmpty || !diff.endsWith("\n") ||
        diff.contains('\u0000') || paths.exists(path => path.exists(c => c.isControl || c == '"' || c == '\\'))) None
    else {
      val lines = _lines(diff)
      val byheader = paths.map(path => s"diff --git a/$path b/$path\n" -> path).toMap
      val (leading, sections) = _split_at(lines, "diff --git ")
      val parsed = _sequence(sections.map(section => byheader.get(section.head).flatMap(_patch(_, section.tail))))
      parsed.filter(values => leading.isEmpty && values.map(_.path).sorted == paths.sorted)
        .map(values => {
          val bypath = values.map(value => value.path -> value).toMap
          paths.map(bypath)
        })
    }
  }

  private def _patch(path: String, section: Vector[String]): Option[Patch] = {
    val (header, chunks) = _split_at(section, "@@ ")
    val before = s"--- a/$path"
    val after = s"+++ b/$path"
    val lines = header.map(_.stripSuffix("\n"))
    val parsed = _sequence(chunks.map(_parse_hunk))
    val shape = lines match {
      case Vector(_index(old, current, mode), from, to) if from == before && to == after &&
          _object(old) && _object(current) && Option(mode).exists(_regular_modes) =>
        Some((Change.Modified, mode, Some(current)))
      case Vector(oldmode, newmode, _index(old, current, mode), from, to) if from == before && to == after &&
          _regular_pair(oldmode, newmode) && _object(old) && _object(current) && Option(mode).isEmpty =>
        Some((Change.Modified, newmode.stripPrefix("new mode "), Some(current)))
      case Vector(oldmode, newmode) if _regular_pair(oldmode, newmode) =>
        Some((Change.ModeOnly, newmode.stripPrefix("new mode "), None))
      case Vector(newmode, _index(old, current, mode), "--- /dev/null", to) if to == after &&
          _mode(newmode, "new file mode ") && old.forall(_ == '0') && _object(current) && Option(mode).isEmpty =>
        Some((Change.Added, newmode.stripPrefix("new file mode "), Some(current)))
      case Vector(oldmode, _index(old, current, mode), from, "+++ /dev/null") if from == before &&
          _mode(oldmode, "deleted file mode ") && _object(old) && current.forall(_ == '0') && Option(mode).isEmpty =>
        Some((Change.Deleted, oldmode.stripPrefix("deleted file mode "), None))
      case _ => None
    }
    for {
      (change, mode, blob) <- shape
      hunks <- parsed
      if _valid_hunks(change, hunks)
    } yield Patch(path, change, mode, blob, hunks)
  }

  private def _mode(line: String, prefix: String): Boolean =
    line.startsWith(prefix) && _regular_modes(line.stripPrefix(prefix))

  private def _regular_pair(before: String, after: String): Boolean =
    _mode(before, "old mode ") && _mode(after, "new mode ") &&
      before.stripPrefix("old mode ") != after.stripPrefix("new mode ")

  private def _object(value: String): Boolean = value.exists(_ != '0')

  private def _parse_hunk(raw: Vector[String]): Option[Hunk] =
    raw.head.stripSuffix("\n") match {
      case _hunk(oldstart, oldcount, newstart, newcount) => for {
        before <- _range(oldstart, oldcount)
        after <- _range(newstart, newcount)
        body <- raw.tail.foldLeft(Option(Vector.empty[String])) { (prior, line) => prior.flatMap { lines =>
          if (line == _no_line_end)
            lines.lastOption.filter(_.endsWith("\n")).map(last => lines.updated(lines.size - 1, last.stripSuffix("\n")))
          else Option.when(line.nonEmpty && " +-".contains(line.head))(lines :+ line)
        } }
        if body.exists(line => !line.startsWith(" "))
        candidate = body.filterNot(_.startsWith("-")).map(_.drop(1))
        if before.count == body.count(!_.startsWith("+")) && after.count == candidate.size
      } yield Hunk(before, after, candidate, body.filter(_.startsWith("-")).map(_.drop(1)))
      case _ => None
    }

  private def _range(start: String, count: String): Option[Range] = for {
    line <- start.toIntOption
    length <- Option(count).fold(Option(1))(_.toIntOption)
    if length == 0 || line > 0
    offset = if (length == 0) line else line - 1
    if length <= Int.MaxValue - offset
  } yield Range(offset, length)

  private def _valid_hunks(change: Change, hunks: Vector[Hunk]): Boolean = change match {
    case Change.ModeOnly => hunks.isEmpty
    case Change.Added => hunks match {
      case Vector(hunk) => hunk.before == Range(0, 0) && hunk.after.offset == 0 && hunk.after.count > 0
      case _ => false
    }
    case Change.Deleted => hunks match {
      case Vector(hunk) => hunk.after == Range(0, 0) && hunk.before.offset == 0 && hunk.before.count > 0
      case _ => false
    }
    case Change.Modified => hunks.nonEmpty && hunks.foldLeft(Option((0, 0))) { (prior, hunk) =>
      prior.flatMap { (oldend, newend) =>
        val gap = hunk.before.offset - oldend
        Option.when(gap >= 0 && gap == hunk.after.offset - newend)((hunk.before.end, hunk.after.end))
      }
    }.nonEmpty
  }

  private def _source(patch: Patch, entry: Option[(String, String, GitBlobContent)]): Option[Material] =
    if (patch.change == Change.Deleted) Option.when(entry.isEmpty)(Material(File(deletedName(patch.path), ""), None))
    else for {
      (mode, objectid, blob) <- entry
      if _regular_modes(mode) && mode == patch.mode && patch.blob.forall(objectid.startsWith)
      text <- _source_text(blob).filter(_.nonEmpty)
      lines = _lines(text)
      if patch.hunks.forall(h => h.after.end <= lines.size && lines.slice(h.after.offset, h.after.end) == h.candidate)
      if patch.change != Change.Added || patch.hunks.head.after.count == lines.size
    } yield {
      val compact = Option.when(patch.change == Change.Modified)(_modified_excerpt(lines, patch.hunks))
        .flatten.map(text => File(patch.path, text))
      val content = if (patch.change == Change.Added) addedContent else text
      Material(File(patch.path, content), compact)
    }

  private def _whole_source(path: String, entry: Option[(String, String, GitBlobContent)]): Option[Material] = for {
    (mode, _, blob) <- entry
    if _regular_modes(mode)
    text <- _source_text(blob)
  } yield Material(File(path, text), None)

  private def _source_text(blob: GitBlobContent): Option[String] =
    blob.text.filter(value => !value.contains('\u0000') && value.getBytes(UTF_8).toVector == blob.bytes)

  private def _modified_excerpt(lines: Vector[String], hunks: Vector[Hunk]): Option[String] = {
    val regions = hunks.zipWithIndex.flatMap { (hunk, index) =>
      val changed = hunk.after
      val context = _with_context(changed, lines.size, _modified_context_lines)
      val previousend = hunks.lift(index - 1).fold(0)(_.after.end)
      val nextstart = hunks.lift(index + 1).fold(lines.size)(_.after.offset)
      val start = math.max(context.offset, previousend)
      val end = math.min(context.end, nextstart)
      Vector(Range(start, changed.offset - start), Range(changed.end, end - changed.end)).filter(_.count > 0)
    }
    if (regions.isEmpty) Some("[The issued diff contains the verified changed ranges. No supplementary candidate lines.]")
    else _render_excerpt(lines, regions).map { excerpt =>
      "[The issued diff contains the verified changed ranges. Supplementary candidate context follows.]\n" + excerpt
    }
  }

  private def _anchored_excerpt(text: String, references: Set[String]): Option[String] = {
    val lines = _lines(text)
    val declarations = lines.zipWithIndex.flatMap { (line, index) =>
      _scala_declaration.findFirstMatchIn(line).map(value => (index, value.group(1)))
    }
    val anchors = declarations.collect { case (index, name) if references(name) =>
      _with_context(Range(index, 1), lines.size)
    }
    Option.when(anchors.nonEmpty) {
      val headers = lines.indices.take(declarations.head._1).collect { case index
          if _scala_header.pattern.matcher(lines(index)).matches() => Range(index, 1)
      }
      _render_excerpt(lines, headers.toVector ++ anchors)
    }.flatten
  }

  private def _with_context(range: Range, size: Int, context: Int = _context_lines): Range = {
    val start = math.max(0, range.offset - context)
    val end = range.end + math.min(context, size - range.end)
    Range(start, end - start)
  }

  private def _render_excerpt(lines: Vector[String], regions: Vector[Range]): Option[String] = {
    val ranges = regions.sortBy(_.offset).foldLeft(Vector.empty[Range]) { (previous, range) =>
      previous.lastOption.filter(_.end >= range.offset).fold(previous :+ range) { last =>
        previous.updated(previous.size - 1, Range(last.offset, math.max(last.end, range.end) - last.offset))
      }
    }
    Option.when(ranges.nonEmpty && ranges.forall(_.count > 0) && ranges.map(_.count.toLong).sum < lines.size) {
      ranges.map { range =>
        s"[Candidate lines ${range.offset + 1}-${range.end}]\n" + lines.slice(range.offset, range.end).mkString
      }.mkString("\n")
    }
  }

  private def _fit(files: Vector[Material], limit: Int): MaterialObservation = {
    val sizes = files.map(_.full.bytes)
    val total = sizes.map(_.toLong).sum + files.size + 1L
    val alternatives = files.zip(sizes).zipWithIndex.flatMap { case ((file, size), index) =>
      file.compact.map(compact => (index, compact, size - compact.bytes)).filter(_._3 > 0)
    }.sortBy(value => -value._3)
    val sizeswithselection = alternatives.scanLeft((total, Map.empty[Int, File])) { case ((size, selected), (index, compact, saving)) =>
      (size - saving, selected.updated(index, compact))
    }
    val fits = sizeswithselection.find(_._1 <= limit).map { (_, selected) =>
      files.zipWithIndex.map { (file, index) =>
        val output = selected.getOrElse(index, file.full)
        output.name -> output.content
      }
    }
    MaterialObservation(fits, sizeswithselection.lastOption.map(_._1))
  }

  private def _split_at(lines: Vector[String], prefix: String): (Vector[String], Vector[Vector[String]]) = {
    val starts = lines.indices.filter(i => lines(i).startsWith(prefix)).toVector
    val chunks = starts.zip(starts.drop(1) :+ lines.size).map((start, end) => lines.slice(start, end))
    (lines.take(starts.headOption.getOrElse(lines.size)), chunks)
  }

  private def _lines(text: String): Vector[String] = {
    val parts = text.split("\n", -1).toVector
    parts.init.map(_ + "\n") ++ parts.lastOption.filter(_.nonEmpty)
  }

  private def _sequence[A](values: Vector[Option[A]]): Option[Vector[A]] =
    Option.when(values.forall(_.nonEmpty))(values.flatten)
}
