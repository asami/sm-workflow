/**
 * @since   Dec.  3, 2026
 * @version Dec.  3, 2026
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
