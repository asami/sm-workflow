package org.simplemodeling.scalalint

import com.typesafe.config.{Config, ConfigValueFactory, ConfigValueType}
import scala.collection.JavaConverters._

/** Finite exact ranges extracted from an already captured native Git diff.
  * This parser neither obtains source nor executes Git.
  * @since   Nov. 19, 2026
  * @version Nov. 19, 2026
  * @author  ASAMI, Tomoharu
  */
object ScalaLintDelta {
  final case class File(path: String, lines: Vector[Int], sourceWide: Boolean = false,
    addedTriviaLines: Vector[Int] = Vector.empty)
  private val hunk = "^@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@.*$".r
  def pathValid(path: String): Boolean = path != null && path.nonEmpty && !path.startsWith("/") &&
    !path.contains('\\') && !path.exists(_.isControl) && !path.split('/').exists(part => part.isEmpty || part == "." || part == "..")

  def fromDiff(text: String): Vector[File] = {
    require(Option(text).nonEmpty, "Captured native lint delta is absent")
    val files = scala.collection.mutable.LinkedHashMap.empty[String, Vector[Int]]
    val sourcewide = scala.collection.mutable.Set.empty[String]
    val trivia = scala.collection.mutable.Map.empty[String, Vector[Int]]
    var selected = Option.empty[String]
    var newLine = 0
    var inHunk = false
    var removed = 0
    var added = 0
    var deleted = false
    var trivialines = Vector.empty[Int]
    var blanklines = Vector.empty[Int]
    def _finish_edits_(): Unit = {
      // An unmatched meaningful removal has no trustworthy surviving tree
      // context. Added whitespace cannot stand in for the removed statement.
      if (removed > added) selected.foreach(sourcewide.add)
      if (!deleted && trivialines.nonEmpty)
        selected.foreach(path => trivia.update(path, trivia.getOrElse(path, Vector.empty) ++ trivialines))
      else if (added > 0 && removed <= added && blanklines.nonEmpty)
        selected.foreach(path => trivia.update(path, trivia.getOrElse(path, Vector.empty) ++ blanklines))
      removed = 0
      added = 0
      deleted = false
      trivialines = Vector.empty
      blanklines = Vector.empty
    }
    text.linesIterator.foreach { line =>
      if (line.startsWith("diff --git ")) { _finish_edits_(); selected = None; inHunk = false }
      else if (line.startsWith("+++ ")) {
        _finish_edits_()
        val raw = line.substring(4)
        require(!raw.startsWith("\""), "Quoted Git paths require a qualified lint delta decoder")
        selected = if (raw == "/dev/null") None else {
          require(raw.startsWith("b/"), "Unqualified native lint diff path")
          val path = raw.substring(2)
          require(pathValid(path), "Invalid native lint delta path")
          Option(path).filter(_.endsWith(".scala"))
        }
        selected.foreach(path => files.getOrElseUpdate(path, Vector.empty))
      } else line match {
        case hunk(_, _, start, _) => _finish_edits_(); newLine = start.toInt; inHunk = true
        case _ if inHunk && line.startsWith("+") =>
          selected.foreach(path => files.update(path, files(path) :+ math.max(1, newLine)))
          val text = line.substring(1).trim
          if (text.nonEmpty) added += 1
          if (text.isEmpty || text.startsWith("//")) trivialines :+= math.max(1, newLine)
          if (text.isEmpty) blanklines :+= math.max(1, newLine)
          newLine += 1
        case _ if inHunk && line.startsWith("-") =>
          selected.foreach(path => files.update(path, files(path) :+ math.max(1, newLine)))
          val prior = line.substring(1).trim
          deleted = true
          if (prior.nonEmpty) removed += 1
          // Import and comment effects can extend beyond their replacement or
          // the next surviving declaration. Retain only the conservative bit,
          // never removed source text, in the captured typed input.
          if (prior.matches("import(?:\\s.*)?") || prior.contains("//") ||
            prior.contains("/*") || prior.contains("*/") || prior.startsWith("*"))
            selected.foreach(sourcewide.add)
        case _ if inHunk && line.startsWith(" ") => _finish_edits_(); newLine += 1
        case _ if line.startsWith("Binary files ") || line.startsWith("GIT binary patch") =>
          throw new IllegalArgumentException("Binary native delta cannot establish Scala lint attribution")
        case _ => ()
      }
    }
    _finish_edits_()
    require(files.size <= 256, "Native Scala lint delta has too many paths")
    files.toVector.map { case (path, lines) =>
      val selected = lines.distinct.sorted
      require(selected.nonEmpty, "A changed Scala path without textual hunks needs explicit affected-scope support")
      require(selected.size <= 8192, "Native Scala lint delta exceeds finite range bounds")
      File(path, selected, sourcewide(path), trivia.getOrElse(path, Vector.empty).distinct.sorted)
    }
  }

  def add(config: Config, files: Vector[File]): Config = {
    val values = files.map { file =>
      val fields = Map[String, AnyRef]("path" -> file.path,
        "lines" -> file.lines.map(Int.box).asJava, "sourceWide" -> Boolean.box(file.sourceWide))
      (if (file.addedTriviaLines.isEmpty) fields
       else fields.updated("addedTriviaLines", file.addedTriviaLines.map(Int.box).asJava)).asJava
    }
    config.withValue(ScalaLintInput.contextKey + ".delta", ConfigValueFactory.fromIterable(values.asJava))
  }
  def read(config: Config): Vector[File] = {
    val values = config.getConfigList(ScalaLintInput.contextKey + ".delta").asScala.toVector.map { value =>
      val names: Vector[String] = value.root.keySet.asScala.toVector
      val keys = names.toSet
      val legacy = keys == Set("path", "lines")
      val current = Set("path", "lines", "sourceWide")
      require(legacy || ((keys == current || keys == current + "addedTriviaLines") &&
        value.getValue("sourceWide").valueType == ConfigValueType.BOOLEAN), "Malformed captured lint delta provenance")
      // Historical captures lack deletion provenance. Read them unchanged,
      // conservatively within their selected file; do not rewrite old input.
      val file = File(value.getString("path"), value.getIntList("lines").asScala.map(_.intValue).toVector,
        legacy || value.getBoolean("sourceWide"),
        if (keys("addedTriviaLines")) value.getIntList("addedTriviaLines").asScala.map(_.intValue).toVector else Vector.empty)
      require(pathValid(file.path) &&
        file.path.endsWith(".scala") && file.lines.nonEmpty && file.lines.size <= 8192 &&
        file.lines.forall(_ > 0) && file.lines == file.lines.distinct.sorted &&
        file.addedTriviaLines.forall(file.lines.contains) &&
        file.addedTriviaLines == file.addedTriviaLines.distinct.sorted, "Malformed captured lint delta")
      file
    }
    val paths: Vector[String] = values.map(_.path)
    require(values.size <= 256 && paths.distinct.size == values.size, "Malformed captured lint paths")
    values
  }
}
