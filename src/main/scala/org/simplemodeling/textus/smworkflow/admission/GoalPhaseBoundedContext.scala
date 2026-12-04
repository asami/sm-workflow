/**
 * @since   Dec.  3, 2026
 * @version Dec.  5, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8

/** Checks scoped, literal edits against the exact retained candidate bytes. */
private[admission] object GoalPhaseBoundedContext {
  final case class Edit(path: String, expected: String, replacement: String)
  final case class Range(path: String, firstLine: Int, lastLine: Int, text: String)

  def blobId(candidate: String, text: String): Option[String] = {
    val algorithm = candidate.length match {
      case 40 => Some("SHA-1")
      case 64 => Some("SHA-256")
      case _ => None
    }
    algorithm.map { name =>
      val bytes = text.getBytes(UTF_8)
      val digest = java.security.MessageDigest.getInstance(name)
      digest.update(s"blob ${bytes.length}\u0000".getBytes(UTF_8))
      digest.digest(bytes).map(b => f"${b & 0xff}%02x").mkString
    }
  }

  /** Select only attributable diagnostics against the retained candidate. An
    * absent, ambiguous, or out-of-range position is not sufficient context.
    */
  def diagnosticRanges(files: Vector[(String, String)], diagnostic: String,
    radius: Int): Either[String, Vector[Range]] = {
    if (radius < 0 || diagnostic == null || files.isEmpty || files.map(_._1).distinct.size != files.size)
      Left("invalid-context")
    else {
      val lines = diagnostic.linesIterator.toVector
      val found = files.flatMap { (path, source) =>
        val pattern = ("(?:^|[\\s/])" + java.util.regex.Pattern.quote(path) + ":(\\d+)(?::\\d+)?(?:[^0-9]|$)").r
        val positions = lines.flatMap(line => pattern.findAllMatchIn(line).flatMap(m => m.group(1).toIntOption))
        val content = source.split("\\n", -1).toVector
        positions.distinct.map { line =>
          if (line < 1 || line > content.size) Left("diagnostic-out-of-range")
          else {
            val first = math.max(1, line - radius)
            val last = math.min(content.size, line + radius)
            Right(Range(path, first, last, content.slice(first - 1, last).mkString("\n")))
          }
        }
      }
      found.collectFirst { case Left(reason) => reason } match {
        case Some(reason) => Left(reason)
        case None =>
          val ranges = found.collect { case Right(range) => range }
          if (ranges.isEmpty) Left("diagnostic-location-unavailable") else Right(ranges)
      }
    }
  }

  private val _qualified_finding_reference = "\\b([A-Z][A-Za-z0-9_]*)\\.([a-zA-Z_][A-Za-z0-9_]*)(?:\\b)".r

  /** Resolve references against the candidate's owned files. The finding
    * remains the authority for the repair, including the original issue ID. */
  private[admission] def reviewFindingRanges(files: Vector[(String, String)], findings: Vector[String],
    radius: Int): Option[Vector[Range]] = {
    def _declared_ranges_(finding: String): Option[Vector[Range]] = {
      val references = _qualified_finding_reference.findAllMatchIn(finding)
        .map(m => m.group(1) -> m.group(2)).toVector.distinct
      val anchors = references.flatMap { (owner, symbol) =>
        val candidates = files.filter((path, _) => path.split('/').last == owner + ".scala")
        Option.when(candidates.nonEmpty)((owner, symbol, candidates))
      }
      if (anchors.isEmpty) return None
      anchors.foldLeft(Option(Vector.empty[Range])) { case (prior, (owner, symbol, candidates)) =>
        val name = java.util.regex.Pattern.quote(symbol)
        val declaration = ("\\b(?:def|val|var|type|class|object|enum)\\s+" + name + "\\b").r
        val use = ("\\b" + name + "\\b").r
        val definitions = candidates.flatMap { (path, source) =>
          source.split("\\n", -1).toVector.zipWithIndex.collect {
            case (text, index) if declaration.findFirstIn(text).nonEmpty => path + ":" + (index + 1)
          }
        }
        val tests = files.filter((path, _) => path.startsWith("src/test/") &&
          Set(owner + "Spec.scala", owner + "Test.scala", owner + "Suite.scala")(path.split('/').last))
        val related = tests.flatMap { (path, source) =>
          source.split("\\n", -1).toVector.zipWithIndex.collect {
            case (text, index) if use.findFirstIn(text).nonEmpty => path + ":" + (index + 1)
          }
        }
        for {
          existing <- prior
          _ <- Option.when(candidates.size == 1 && definitions.size == 1)(())
          resolved <- diagnosticRanges(files, (definitions ++ related).mkString("\n"), radius).toOption
        } yield existing ++ resolved
      }
    }
    if (findings.isEmpty || findings.exists(f => f == null || f.trim.isEmpty)) None
    else findings.foldLeft(Option(Vector.empty[Range])) { (prior, finding) =>
      val located = diagnosticRanges(files, finding, radius) match {
        case Right(ranges) => Some(ranges)
        case Left("diagnostic-location-unavailable") => _declared_ranges_(finding)
        case Left(_) => None
      }
      for {
        previous <- prior
        ranges <- located
      } yield (previous ++ ranges).distinct
    }
  }

  /** One bounded evidence expansion. The caller supplies observations obtained
    * from the immutable candidate tree; no filesystem or provider is consulted. */
  final case class EvidenceRange(path: String, firstLine: Int, lastLine: Int)
  final case class EvidenceSource(path: String, candidate: String, blob: String, text: String)
  final case class FollowupBinding(work: String, candidate: String, criterion: String,
    allowedPaths: Vector[String], prior: String, priorRanges: Vector[EvidenceRange])
  final case class FollowupRequest(work: String, candidate: String, criterion: String,
    round: Int, ranges: Vector[EvidenceRange])
  final case class FollowupPacket(encoded: String, bytes: Int)

  def resolveFollowup(binding: FollowupBinding, request: FollowupRequest,
    sources: Vector[EvidenceSource], limit: Int, includePrior: Boolean = true): Either[String, FollowupPacket] = {
    def present(value: String) = value != null && value.nonEmpty
    def validRange(value: EvidenceRange) = value != null && present(value.path) &&
      value.firstLine >= 1 && value.lastLine >= value.firstLine
    def overlaps(a: EvidenceRange, b: EvidenceRange) = a.path == b.path &&
      a.firstLine <= b.lastLine && b.firstLine <= a.lastLine
    if (binding == null || request == null || sources == null || binding.allowedPaths == null ||
        binding.priorRanges == null || request.ranges == null || !present(binding.work) ||
        !present(binding.candidate) || !present(binding.criterion) || binding.prior == null || limit <= 0)
      Left("invalid-context")
    else if (request.work != binding.work || request.candidate != binding.candidate ||
        request.criterion != binding.criterion) Left("crossed-context")
    else if (request.round != 1) Left("unsupported-round")
    else if (binding.allowedPaths.exists(path => !present(path)) ||
        binding.allowedPaths.distinct != binding.allowedPaths ||
        binding.priorRanges.exists(range => !validRange(range) || !binding.allowedPaths.contains(range.path)) ||
        sources.exists(source => source == null || !present(source.path) || !present(source.candidate) || !present(source.blob) || source.text == null) ||
        sources.map(_.path).distinct.size != sources.size) Left("invalid-context")
    else if (request.ranges.isEmpty || request.ranges.size > 20 || request.ranges.exists(range => !validRange(range)) ||
        request.ranges.exists(range => !binding.allowedPaths.contains(range.path))) Left("invalid-range")
    else if (request.ranges.indices.exists(i => request.ranges.drop(i + 1).exists(overlaps(request.ranges(i), _))) ||
        request.ranges.exists(range => binding.priorRanges.exists(overlaps(range, _)))) Left("duplicate-evidence")
    else {
      val selected = request.ranges.map { range =>
        sources.find(_.path == range.path) match {
          case None => Left("source-unavailable")
          case Some(source) if source.candidate != binding.candidate => Left("crossed-source")
          case Some(source) if !blobId(source.blob, source.text).contains(source.blob) => Left("source-identity-mismatch")
          case Some(source) =>
            val lines = source.text.split("\n", -1).toVector
            if (range.lastLine > lines.size) Left("range-unavailable")
            else Right(io.circe.Json.obj("path" -> io.circe.Json.fromString(range.path),
              "blob" -> io.circe.Json.fromString(source.blob),
              "firstLine" -> io.circe.Json.fromInt(range.firstLine),
              "lastLine" -> io.circe.Json.fromInt(range.lastLine),
              "text" -> io.circe.Json.fromString(lines.slice(range.firstLine - 1, range.lastLine).mkString("\n") +
                (if (range.lastLine < lines.size) "\n" else ""))))
        }
      }
      selected.collectFirst { case Left(reason) => reason } match {
        case Some(reason) => Left(reason)
        case None =>
          val packet = io.circe.Json.obj((Vector("work" -> io.circe.Json.fromString(binding.work),
            "candidate" -> io.circe.Json.fromString(binding.candidate),
            "criterion" -> io.circe.Json.fromString(binding.criterion), "round" -> io.circe.Json.fromInt(1),
            "ranges" -> io.circe.Json.fromValues(selected.collect { case Right(value) => value })) ++
            Option.when(includePrior)("prior" -> io.circe.Json.fromString(binding.prior)))*).noSpaces
          val bytes = packet.getBytes(UTF_8).length
          if (bytes > math.min(limit, 524288)) Left("encoded-limit-exceeded") else Right(FollowupPacket(packet, bytes))
      }
    }
  }

  def applyEdits(candidate: String, actual: String, files: Vector[(String, String)],
    edits: Vector[Edit]): Either[String, Vector[(String, String)]] = {
    if (candidate == null || candidate.isEmpty || candidate != actual)
      Left("stale-candidate")
    else if (files.map(_._1).distinct.size != files.size || edits.isEmpty)
      Left("invalid-scope")
    else if (edits.exists(e => e.path == null || e.expected == null || e.replacement == null ||
      e.expected.isEmpty || e.expected == e.replacement || e.replacement.contains('\u0000') ||
      !UTF_8.newEncoder().canEncode(e.replacement)))
      Left("invalid-edit")
    else {
      val source = files.toMap
      val positions = edits.map { edit =>
        source.get(edit.path) match {
          case None => Left("unowned-path")
          case Some(text) =>
            val start = text.indexOf(edit.expected)
            if (start < 0) Left("stale-edit")
            else if (text.indexOf(edit.expected, start + 1) >= 0) Left("ambiguous-edit")
            else Right((edit, start, start + edit.expected.length))
        }
      }
      positions.collectFirst { case Left(reason) => reason } match {
        case Some(reason) => Left(reason)
        case None =>
          val accepted = positions.collect { case Right(value) => value }
          val overlap = accepted.groupBy(_._1.path).values.exists { group =>
            group.sortBy(_._2).sliding(2).exists(pair => pair.size == 2 && pair(0)._3 > pair(1)._2)
          }
          if (overlap) Left("overlapping-edits")
          else Right(files.flatMap { (path, original) =>
            val selected = accepted.filter(_._1.path == path).sortBy(-_._2)
            Option.when(selected.nonEmpty)(path -> selected.foldLeft(original) { case (text, (edit, start, end)) =>
              text.substring(0, start) + edit.replacement + text.substring(end)
            })
          })
      }
    }
  }
}
