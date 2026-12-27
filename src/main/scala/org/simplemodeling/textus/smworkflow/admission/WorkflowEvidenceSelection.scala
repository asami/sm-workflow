package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import scala.annotation.tailrec
import scala.collection.mutable.ArrayBuffer
import WorkflowEvidenceForm.*

/** Finds declarations and names in candidate text, and limits lookups.
  * It works on supplied text only. A match by name is never a compiler fact.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowEvidenceSelection {
  final case class SourceFile(path: String, blob: String, text: String)

  enum DeclarationKind { case Namespace, Type, Member, Test }
  /** Lines are 1-based. `firstLine` includes the comment and the annotations
    * directly above, and `line` is where the declaration itself starts. A local
    * declaration stands inside a member or a test. */
  final case class Declaration(kind: DeclarationKind, keyword: String, name: String, owners: Vector[String],
    signature: String, firstLine: Int, line: Int, lastLine: Int, local: Boolean = false) {
    def contains(value: Int): Boolean = firstLine <= value && value <= lastLine
    def qualified: String = (owners :+ name).mkString(".")
    /** Private to its class or object. A qualified `private[a]` is visible elsewhere. */
    def hidden: Boolean = signature.matches("(?:.*\\s)?private\\s.*")
  }
  enum Scan {
    case Parsed(declarations: Vector[Declaration])
    case Unparsable(reason: String)
    def all: Vector[Declaration] = this match {
      case Parsed(values) => values
      case Unparsable(_) => Vector.empty
    }
  }

  /** Lines of a text without the empty part after a final line break. */
  def linesOf(text: String): Vector[String] = {
    val lines = text.split("\n", -1).toVector
    if (lines.size > 1 && lines.last.isEmpty) lines.init else lines
  }

  private val _word = "[A-Za-z_$][A-Za-z0-9_$]*"
  private val _modifiers = "(?:(?:private|protected)(?:\\[[A-Za-z0-9_$. ]+\\])?\\s+|(?:final|sealed|abstract|override|implicit|inline|lazy|case|open|transparent|opaque|infix|erased)\\s+)*"
  private val _declares = ("^\\s*" + _modifiers + "(package object|def|val|var|class|trait|object|enum|type|given|extension(?=\\s*[(\\[])|package)\\b\\s*(.*)$").r
  private val _enum_case = ("^\\s*case\\s+(" + _word + ")(.*)$").r
  private val _named = ("^(" + _word + "(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*|[!#%&*+\\-/:<=>?@\\\\^|~]+)").r
  private val _named_given = ("^" + _word + "\\s*(?:\\[[^\\]]*\\]\\s*)?(?:\\(.*\\)\\s*)?:.*$").r
  private val _test_head = "^(?:it|they|ignore|test|property|scenario|feature|describe)\\b[ (]*(?:should|must|can)?\\s*".r
  private val _titled = "^s?\"\\s*\"\\)?\\s*(?:-|(?:should|must|can|when|which|that|in|ignore|taggedAs)\\b.*|\\(?.*\\{)\\s*.*$".r
  private val _test_block = ".*\\b(?:in|should|when|which|must|can)(?:\\s*:)?\\s*.*\\{.*$".r
  private val _package_line = "package\\s+[A-Za-z0-9_$.]+".r
  private val _opened = "(?:.*(?:=|=>|<-|:)|(?:^|.*[^A-Za-z0-9_$])(?:then|else|do|try|catch|finally|match|yield|return|with|if|while|for|throw))\\s*$".r
  private val _continued = "(?:.*[=,.(\\[{:&|+\\-*/]|(?:^|.*\\W)(?:extends|with|derives|then|else|do|try|catch|finally|match|yield|return|new|throw|if|while))\\s*$".r
  private val _continues = "^(?:[.{)\\],=&|]|(?:extends|with|derives|else|catch|finally|yield|then|do|match)\\b|end\\s+[A-Za-z_$][A-Za-z0-9_$]*\\s*$).*$".r
  private val _several = "[;}]\\s*(?:(?:private|final|sealed|abstract|case|override)\\s+)*(?:class|object|trait|enum|def)\\s".r

  private val _annotation = "\\s*@[A-Za-z_$][A-Za-z0-9_$.]*".r
  private val _after_annotation = ("^[^(\\[]*[)\\]]\\s*" + _modifiers + "(?:def|val|var|class|trait|object|enum|type|given)\\s.*$").r

  /** The text with comments and literals blanked. Line breaks and offsets stay.
    * Quotes stay, so a literal is still visible. The result is empty when a comment or a literal has no end.
    * `interpolated` keeps the code inside an interpolation, which matters for names but not for the structure. */
  def mask(text: String, interpolated: Boolean = false): Option[String] = {
    val kept = ArrayBuffer.empty[(Int, Int)]
    val out = text.toCharArray
    val size = text.length
    def _blank_(from: Int, until: Int): Unit = (from until math.min(until, size)).foreach { i =>
      if (out(i) != '\n' && out(i) != '\r') out(i) = ' ' }
    def _comment_(start: Int): Option[Int] = {
      @tailrec def _go_(i: Int, depth: Int): Option[Int] =
        if (i >= size) None
        else if (text.startsWith("/*", i)) _go_(i + 2, depth + 1)
        else if (text.startsWith("*/", i)) if (depth == 1) Some(i + 2) else _go_(i + 2, depth - 1)
        else _go_(i + 1, depth)
      _go_(start + 2, 1)
    }
    /** `start` is the opening quote. The result is the offset after the closing one. */
    def _string_(start: Int, processed: Boolean): Option[Int] = {
      val triple = text.startsWith("\"\"\"", start)
      @tailrec def _go_(i: Int): Option[Int] =
        if (i >= size) None
        else if (triple && text.startsWith("\"\"\"", i)) {
          val end = i + text.drop(i).takeWhile(_ == '"').length
          Some(end)
        }
        else if (!triple && text(i) == '"') Some(i + 1)
        else if (!triple && text(i) == '\n') None
        else if (processed && text.startsWith("$$", i)) _go_(i + 2)
        else if (processed && text.startsWith("${", i)) _code_(i + 2) match {
          case Some(end) =>
            kept += ((i + 2, end - 1))
            _go_(end)
          case None => None
        }
        else if (processed && text(i) == '$') {
          val end = i + 1 + text.drop(i + 1).takeWhile(c => c.isLetterOrDigit || c == '_').length
          kept += ((i + 1, end))
          _go_(end)
        }
        else if (!triple && text(i) == '\\') _go_(i + 2)
        else _go_(i + 1)
      _go_(start + (if (triple) 3 else 1))
    }
    /** Code inside an interpolation, until its closing brace. */
    def _code_(start: Int): Option[Int] = {
      @tailrec def _go_(i: Int, depth: Int): Option[Int] =
        if (i >= size) None
        else if (text(i) == '}') if (depth == 0) Some(i + 1) else _go_(i + 1, depth - 1)
        else if (text(i) == '{') _go_(i + 1, depth + 1)
        else _literal_(i) match {
          case Some(Some(end)) => _go_(end, depth)
          case Some(None) => None
          case None => _go_(i + 1, depth)
        }
      _go_(start, 0)
    }
    /** The end of the comment or literal that starts here. */
    def _literal_(i: Int): Option[Option[Int]] =
      if (text.startsWith("//", i)) Some(Some(text.indexOf('\n', i) match { case -1 => size; case end => end }))
      else if (text.startsWith("/*", i)) Some(_comment_(i))
      else if (text(i) == '"') Some(_string_(i, i > 0 && (text(i - 1).isLetterOrDigit || text(i - 1) == '_')))
      else if (text(i) == '`') Some(text.indexOf('`', i + 1) match { case -1 => None; case end => Some(end + 1) })
      else if (text(i) == '\'') {
        if (text.startsWith("\\u", i + 1)) Some(text.indexOf('\'', i + 2) match { case -1 => None; case end => Some(end + 1) })
        else if (i + 3 < size && text(i + 1) == '\\' && text(i + 3) == '\'') Some(Some(i + 4))
        else if (i + 2 < size && text(i + 2) == '\'' && text(i + 1) != '\\') Some(Some(i + 3))
        else None
      }
      else None
    @tailrec def _scan_(i: Int): Boolean =
      if (i >= size) true
      else _literal_(i) match {
        case None => _scan_(i + 1)
        case Some(None) => false
        case Some(Some(end)) =>
          val inside = kept.toVector
          kept.clear()
          text(i) match {
            case '`' => (i until end).foreach(k => if (!out(k).isLetterOrDigit) out(k) = '_')
            case '"' | '\'' =>
              _blank_(i + 1, end - 1)
              if (interpolated) inside.foreach((from, until) => mask(text.substring(from, until), true).foreach(code =>
                code.indices.foreach(k => out(from + k) = code(k))))
            case _ => _blank_(i, end)
          }
          _scan_(end)
      }
    Option.when(_scan_(0))(new String(out))
  }

  /** `depth` counts the open brackets at the start of the line. `nested` marks a line directly inside
    * parentheses or square brackets, and `literal` a line that starts inside a literal. */
  private final case class Line(number: Int, code: String, original: String, indent: Int, depth: Int,
    nested: Boolean, literal: Boolean) {
    def blank: Boolean = code.isBlank && !literal
    def word: String = code.trim
  }
  private final case class Start(kind: DeclarationKind, keyword: String, name: String, line: Line)

  /** Declarations that start a line. Text that is not balanced, or whose layout
    * contradicts its indentation, is reported and gives no declaration. */
  def scan(text: String): Scan =
    if (text.exists(c => c == '\r' || c == '\u000c')) Scan.Unparsable("line ends or page breaks are not supported")
    else mask(text) match {
      case None => Scan.Unparsable("a comment or a literal has no end")
      case Some(code) => _lines(text, code) match {
        case Left(reason) => Scan.Unparsable(reason)
        case Right(lines) => _declarations(lines)
      }
    }

  private def _lines(text: String, code: String): Either[String, Vector[Line]] = {
    val stack = ArrayBuffer.empty[Char]
    val values = ArrayBuffer.empty[Line]
    var failure = Option.empty[String]
    var offset = 0
    // A literal keeps its quotes, so a line inside one has an odd number of delimiters before it.
    val inside = _literal_starts(text, code)
    linesOf(text).zipWithIndex.foreach { (original, index) =>
      val line = code.substring(offset, offset + original.length)
      val space = original.takeWhile(_.isWhitespace)
      if (space.contains('\t') && !line.isBlank) failure = failure.orElse(Some("line " + (index + 1) + " is indented with tabs"))
      values += Line(index + 1, line, original, space.length, stack.size, stack.lastOption.exists(_ != '{'), inside(index))
      line.foreach {
        case c @ ('(' | '[' | '{') => stack += c
        case c @ (')' | ']' | '}') =>
          val open = if (c == ')') '(' else if (c == ']') '[' else '{'
          if (stack.lastOption.contains(open)) stack.remove(stack.size - 1)
          else failure = failure.orElse(Some("line " + (index + 1) + " closes a bracket that is not open"))
        case _ => ()
      }
      offset += original.length + 1
    }
    failure.orElse(Option.when(stack.nonEmpty)("a bracket is not closed")).toLeft(values.toVector)
  }

  /** Whether each line starts inside a string. The masked text differs from the original there. */
  private def _literal_starts(text: String, code: String): Vector[Boolean] = {
    val result = Vector.newBuilder[Boolean]
    var string = false
    var i = 0
    result += false
    while (i < code.length) {
      if (code(i) == '\n') result += string
      else if (code(i) == '"') {
        // Quotes that belong to the content were blanked, so quotes only open and close.
        string = !string
      }
      i += 1
    }
    result.result()
  }

  /** The code after annotations on the same line. */
  @tailrec private def _unannotated(code: String): String = _annotation.findPrefixOf(code) match {
    case None => code
    case Some(head) =>
      val rest = code.drop(head.length)
      if (!rest.startsWith("(")) _unannotated(rest)
      else {
        val depths = rest.scanLeft(0)((depth, c) => if (c == '(') depth + 1 else if (c == ')') depth - 1 else depth).drop(1)
        depths.indexOf(0) match {
          case -1 => code
          case end => _unannotated(rest.drop(end + 1))
        }
      }
  }

  private def _start(line: Line, inenum: Boolean): Option[Start] =
    if (line.blank || line.literal || line.nested) None
    else _unannotated(line.code) match {
      case _enum_case(name, _) if inenum => Some(Start(DeclarationKind.Member, "case", name, line))
      case _declares("package", rest) if !rest.trim.endsWith("{") && !rest.trim.endsWith(":") => None
      case _declares(keyword, rest) =>
        val name = _named.findFirstIn(rest).filterNot(_.matches("[:=]+")).getOrElse("")
        val kind = keyword match {
          case "package" => DeclarationKind.Namespace
          case "class" | "trait" | "object" | "enum" | "package object" => DeclarationKind.Type
          case _ => DeclarationKind.Member
        }
        // A pattern such as `val (a, b) = f` has no single name but is still one declaration.
        // An anonymous given is known by its type only.
        val anonymous = keyword == "extension" || name.isEmpty || keyword == "given" && !_named_given.matches(rest)
        Some(Start(kind, keyword, if (anonymous) rest.trim.take(80) else name, line))
      case _ => _test_name(line).map(Start(DeclarationKind.Test, "test", _, line))
    }

  /** ScalaTest blocks whose title is a literal at the start of the line. */
  private def _test_name(line: Line): Option[String] = {
    val head = _test_head.findFirstIn(line.word).getOrElse("")
    val rest = line.word.drop(head.length)
    val titled = (rest.startsWith("\"") || rest.startsWith("s\"")) && _titled.matches(rest) &&
      (line.word.endsWith("{") || _test_block.matches(line.word))
    Option.when(titled) {
      val start = line.original.indexOf('"')
      val end = line.code.indexOf('"', start + 1)
      val title = line.original.substring(start + 1, if (end < 0) line.original.length else end)
      (head.trim.split(" ").lastOption.filter(Set("should", "must", "can")).toVector :+ title).mkString(" ") +
        "^\"\\s*(should|must|can|when|which|that)\\b".r.findFirstMatchIn(line.code.drop(math.max(end, 0)))
          .fold("")(" " + _.group(1))
    }
  }

  private def _declarations(lines: Vector[Line]): Scan = {
    val several = lines.zip(lines.drop(1)).collectFirst { case (line, next) if !line.literal && !line.nested &&
      next.depth > line.depth && _several.findFirstIn(line.code).nonEmpty => line }
    val found = ArrayBuffer.empty[(Start, Int, Vector[Start])]
    val joined = lines.find(line => line.nested && !line.literal && _after_annotation.matches(line.code))
    var failure = several.map(line => "line " + line.number + " holds several declarations")
      .orElse(joined.map(line => "line " + line.number + " ends an annotation and starts a declaration"))
    var open = Vector.empty[(Start, Int)]
    lines.foreach { line =>
      open = open.filter(_._2 >= line.number)
      _start(line, open.lastOption.exists((s, _) => s.keyword == "enum")).foreach { start =>
        val end = _end(lines, line)
        open.lastOption.foreach { (parent, last) =>
          if (end > last) failure = failure.orElse(
            Some("line " + line.number + " leaves the declaration of line " + parent.line.number))
        }
        found += ((start, end, open.map(_._1)))
        open = open :+ (start -> end)
      }
    }
    failure match {
      case Some(reason) => Scan.Unparsable(reason)
      case None =>
        val namespace = lines.filter(l => !l.literal && l.depth == 0).map(_.code.trim).collect {
          case value if value.startsWith("package") && _package_line.matches(value) => value.drop(7).trim }
        Scan.Parsed(found.toVector.map { (start, end, owners) =>
          Declaration(start.kind, start.keyword, start.name, namespace ++ owners.map(_.name), _signature(lines, start, end),
            _above(lines, start.line), start.line.number, end, owners.exists(o => _holds_locals(o)))
        })
    }
  }

  /** An extension or a given holds members, not local declarations. */
  private def _holds_locals(start: Start): Boolean = start.kind == DeclarationKind.Test ||
    start.kind == DeclarationKind.Member && start.keyword != "extension" && start.keyword != "given"

  /** The last line of the declaration that starts at `line`. A declaration keyword cannot
    * continue an expression, so a deeper declaration that no line opens is a sibling. */
  private def _end(lines: Vector[Line], line: Line): Int = {
    @tailrec def _go_(index: Int, last: Line): Int = lines.lift(index) match {
      case None => last.number
      case Some(next) if next.blank => _go_(index + 1, last)
      case Some(next) =>
        val outside = next.depth < line.depth
        val same = next.depth == line.depth && !next.literal
        val closes = same && next.word.headOption.exists(")]}".contains(_))
        val sibling = same && next.indent > line.indent && _start(next, false).nonEmpty && !_nests(lines, line, next)
        val continued = (next.indent > line.indent && !sibling) || _continues.matches(next.word) ||
          (_continued.matches(last.code) && !_opens_block(last))
        if (outside || closes || sibling || (same && !continued)) last.number else _go_(index + 1, next)
    }
    _go_(line.number, line)
  }

  /** A line such as `class A:` starts an indented block. A member at its own level does not continue it. */
  private def _opens_block(line: Line): Boolean = line.word.endsWith(":") &&
    _unannotated(line.word).trim.matches("^" + _modifiers + "(?:class|trait|object|enum|given)\\b.*")

  /** Without brackets, a nested declaration needs a line that opens an indented block. */
  private def _nests(lines: Vector[Line], parent: Line, line: Line): Boolean = {
    val before = lines.slice(parent.number - 1, line.number - 1).filterNot(l => l.blank || l.literal)
    val declared = _start(parent, false)
    def _opened_(value: Line): Boolean = lines.lift(value.number).exists(_.depth == line.depth) && _opened.matches(value.code)
    if (declared.exists(_.keyword == "extension")) true
    else if (declared.exists(d => d.kind == DeclarationKind.Type || d.keyword == "given")) before.exists(_opened_)
    else before.filter(_.indent < line.indent).lastOption.exists(_opened_)
  }

  private def _above(lines: Vector[Line], line: Line): Int = {
    @tailrec def _go_(number: Int): Int = lines.lift(number - 2) match {
      case Some(previous) if previous.depth == line.depth && !previous.literal && !previous.original.isBlank &&
        (previous.blank || previous.word.startsWith("@") && _start(previous, false).isEmpty) => _go_(number - 1)
      case Some(previous) if previous.depth > line.depth && _annotation_start(lines, previous, line).nonEmpty =>
        _go_(_annotation_start(lines, previous, line).getOrElse(number))
      case _ => number
    }
    _go_(line.number)
  }

  /** The first line of an annotation whose arguments end just above the declaration. */
  private def _annotation_start(lines: Vector[Line], previous: Line, line: Line): Option[Int] =
    lines.take(previous.number).reverseIterator.find(_.depth <= line.depth)
      .filter(l => l.depth == line.depth && l.word.startsWith("@") && _start(l, false).isEmpty).map(_.number)

  /** The declaration without its body, as written. */
  private def _signature(lines: Vector[Line], start: Start, end: Int): String = {
    val body = lines.slice(start.line.number - 1, end).filterNot(l => l.blank || l.literal)
    val base = start.line.depth
    val header = ArrayBuffer.empty[String]
    var depth = 0
    var done = start.kind == DeclarationKind.Test
    if (done) header += start.line.original.trim
    body.iterator.takeWhile(_ => !done).foreach { line =>
      val stop = line.code.indices.find { i =>
        val c = line.code(i)
        val stops = depth == 0 && (c == '{' || (c == '=' && start.keyword != "type" && !_operator(line.code, i)))
        if ("([{".contains(c)) depth += 1 else if (")]}".contains(c)) depth -= 1
        stops
      }
      header += line.original.take(stop.getOrElse(line.original.length)).trim
      if (stop.nonEmpty || (depth == 0 && line.word.endsWith(":") && start.kind == DeclarationKind.Type)) done = true
      else if (start.kind == DeclarationKind.Type && depth == 0 &&
        !body.exists(l => l.number > line.number && l.depth == base && _continues.matches(l.word))) done = true
    }
    header.mkString(" ").replaceAll("\\s+", " ").trim
  }
  private def _operator(code: String, i: Int): Boolean = {
    def _symbol_(index: Int): Boolean = code.lift(index).exists("!#%&*+-/:<=>?@\\^|~".contains(_))
    _symbol_(i - 1) || _symbol_(i + 1)
  }

  /** The declarations around a line, from the outermost to the innermost. */
  def around(declarations: Vector[Declaration], line: Int): Vector[Declaration] =
    declarations.filter(_.contains(line)).sortBy(d => (d.firstLine, -d.lastLine))

  // Diff

  /** One hunk in lines of the candidate. `removed` holds the old lines, each with the
    * candidate line that follows it. `added` holds the candidate lines that are new. */
  final case class Hunk(firstLine: Int, lastLine: Int, added: Vector[Int], removed: Vector[(Int, String)]) {
    def touched: Vector[Int] = (added ++ removed.map(_._1)).distinct.sorted
  }
  enum ChangeKind { case Added, Modified, Deleted, Opaque }
  /** `notes` name what the hunks do not show, such as another name or file mode. */
  final case class FileChange(path: String, kind: ChangeKind, hunks: Vector[Hunk], notes: Vector[String] = Vector.empty)

  /** What the excerpts of a change cannot show, for each file. */
  def omissions(changed: Vector[FileChange]): Vector[(GapReason, String)] = changed.flatMap { change => change.kind match {
    case ChangeKind.Deleted => Vector(GapReason.Absent -> (change.path + " is deleted. Its old text is in the diff only."))
    case ChangeKind.Opaque => Vector(GapReason.Unreadable -> (change.path + " has a binary change"))
    case _ => change.notes.map(note => GapReason.Partial -> (change.path + " " + note))
  } }

  private val _hunk = "^@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@.*$".r

  /** Reads a unified diff. The counts of each hunk must match its lines. */
  def changes(diff: String): Either[String, Vector[FileChange]] = {
    val lines = linesOf(diff)
    val starts = lines.indices.filter(i => lines(i).startsWith("diff --git ")).toVector
    // A content line always starts with a space, a sign or a backslash, so the header is unambiguous.
    if (diff.trim.isEmpty) Right(Vector.empty)
    else if (starts.headOption != Some(0)) Left("the diff has no file header")
    else {
      val values = starts.zip(starts.drop(1) :+ lines.size).map((a, b) => _file_change(lines.slice(a, b)))
      values.collectFirst { case Left(reason) => reason }.toLeft(values.collect { case Right(value) => value })
    }
  }

  private def _file_change(section: Vector[String]): Either[String, FileChange] = {
    val header = section.takeWhile(!_.startsWith("@@ "))
    def _path_(prefix: String, side: String): Option[String] =
      header.find(_.startsWith(prefix)).map(_.stripPrefix(prefix)).filter(_.startsWith(side)).map(_.drop(2))
    val renamed = Vector("rename to ", "copy to ").flatMap(prefix => header.find(_.startsWith(prefix)).map(_.stripPrefix(prefix))).headOption
    val same = {
      val names = section.head.stripPrefix("diff --git ")
      Option(names.take((names.length - 1) / 2)).filter(a => a.startsWith("a/") && names.drop(a.length + 1) == "b/" + a.drop(2)).map(_.drop(2))
    }
    val deleted = header.exists(_.startsWith("deleted file mode "))
    val path = if (deleted) _path_("--- ", "a/").orElse(same) else _path_("+++ ", "b/").orElse(renamed).orElse(same)
    path.toRight("the diff names a path that cannot be read").flatMap { value =>
      val kind = if (deleted) ChangeKind.Deleted
        else if (header.exists(l => l.startsWith("Binary files ") || l == "GIT binary patch")) ChangeKind.Opaque
        else if (header.exists(_.startsWith("new file mode "))) ChangeKind.Added
        else ChangeKind.Modified
      val notes = Vector("rename from " -> "is renamed from ", "copy from " -> "is a copy of ", "new mode " -> "has the new file mode ")
        .flatMap((prefix, text) => header.find(_.startsWith(prefix)).map(text + _.stripPrefix(prefix)))
      _hunks(section.drop(header.size)).left.map(value + ": " + _).map { hunks =>
        FileChange(value, kind, hunks, if (hunks.isEmpty && notes.isEmpty)
          Vector(if (kind == ChangeKind.Added) "is a new empty file" else "has no changed line") else notes)
      }
    }
  }

  private def _hunks(lines: Vector[String]): Either[String, Vector[Hunk]] = {
    @tailrec def _go_(rest: Vector[String], saved: Vector[Hunk]): Either[String, Vector[Hunk]] = rest.headOption match {
      case None => Right(saved)
      case Some(_hunk(_, oldcount, start, newcount)) =>
        val body = rest.tail.takeWhile(!_.startsWith("@@ "))
        val content = body.filterNot(_.startsWith("\\"))
        val first = start.toInt
        val (added, removed, next) = content.foldLeft((Vector.empty[Int], Vector.empty[(Int, String)], first)) {
          case ((a, r, n), line) =>
            if (line.startsWith("+")) (a :+ n, r, n + 1)
            else if (line.startsWith("-")) (a, r :+ (n -> line.drop(1)), n)
            else (a, r, n + 1)
        }
        val before = Option(oldcount).fold(1)(_.toInt)
        val after = Option(newcount).fold(1)(_.toInt)
        if (next - first != after || content.size - added.size != before) Left("a hunk does not match its line counts")
        else if (after == 0) {
          // Only removed lines. They stood after line `first` of the candidate.
          val at = math.max(first, 1)
          _go_(rest.drop(body.size + 1), saved :+ Hunk(at, at, Vector.empty, removed.map((_, text) => (at, text))))
        }
        else _go_(rest.drop(body.size + 1), saved :+ Hunk(first, next - 1, added,
          removed.map((line, text) => (math.min(line, next - 1), text))))
      case _ => Left("text between hunks")
    }
    _go_(lines, Vector.empty)
  }

  /** One excerpt of a changed file. `declarations` are complete inside it. */
  final case class Block(path: String, firstLine: Int, lastLine: Int, declarations: Vector[Declaration],
    enclosing: Option[Declaration], added: Vector[Int], removed: Vector[(Int, String)])

  private val _small_type = 40

  /** Joins every changed line with its complete enclosing declaration. A change that stands directly in a
    * long type gives the hunk and names the type. Overlapping ranges become one block. */
  def blocks(change: FileChange, source: Source): Vector[Block] = {
    val declarations = source.scan.all
    val ranges = change.hunks.flatMap { hunk =>
      val touched = if (hunk.touched.isEmpty) Vector(hunk.firstLine) else hunk.touched
      touched.map { line =>
        val chain = around(declarations, line)
        // A local declaration is not understood without the member that holds it.
        val member = chain.find(d => d.kind == DeclarationKind.Member)
        val test = chain.filter(_.kind == DeclarationKind.Test).lastOption
        val outer = chain.lastOption.filter(d => d.lastLine - d.firstLine < _small_type || d.keyword == "section" &&
          d.lastLine - d.firstLine < 2 * _small_type)
        test.orElse(member).orElse(outer) match {
          case Some(d) => (d.firstLine, d.lastLine)
          case None =>
            // The hunk brings its context, but not beyond the neighbours of the line.
            (math.max(hunk.firstLine, line - 3), math.min(hunk.lastLine, line + 3))
        }
      }
    }.distinct.sorted
    val merged = ranges.foldLeft(Vector.empty[(Int, Int)]) { case (saved, (first, last)) => saved.lastOption match {
      case Some((a, b)) if first <= b + 1 => saved.init :+ (a, math.max(b, last))
      case _ => saved :+ (first, last)
    } }
    merged.map { (first, last) =>
      val inside = declarations.filter(d => first <= d.firstLine && d.lastLine <= last)
      val top = inside.filterNot(d => inside.exists(o => o != d && o.firstLine <= d.firstLine && d.lastLine <= o.lastLine &&
        o.lastLine - o.firstLine > d.lastLine - d.firstLine))
      Block(source.file.path, first, last, top,
        around(declarations, first).filter(d => d.firstLine < first || d.lastLine > last).lastOption,
        change.hunks.flatMap(_.added).filter(n => first <= n && n <= last),
        change.hunks.flatMap(_.removed).filter((n, _) => first <= n && n <= last))
    }
  }

  /** Declarations that a change removed or renamed, with the owner that they had in the candidate. */
  def removedDeclarations(change: FileChange, source: Option[Source]): Vector[Definition] = {
    val groups = change.hunks.flatMap(_.removed).foldLeft(Vector.empty[(Int, Vector[String])]) { case (saved, (at, text)) =>
      saved.lastOption match {
        case Some((`at`, lines)) => saved.init :+ (at -> (lines :+ text))
        case _ => saved :+ (at -> Vector(text))
      }
    }
    groups.flatMap { (at, lines) =>
      val chain = source.toVector.flatMap(s => around(s.scan.all, at)).filter(d => d.line < at)
      // A removed local value has no users outside its member.
      if (chain.exists(d => d.kind == DeclarationKind.Test || d.kind == DeclarationKind.Member && d.keyword != "extension" && d.keyword != "given"))
        Vector.empty
      else {
        val owners = chain.filter(_.kind == DeclarationKind.Type).lastOption.fold(source.fold(Vector.empty)(_.namespace))(d => d.owners :+ d.name)
        val text = lines.mkString("\n")
        val found = scan(text) match {
          case Scan.Parsed(values) => values.filterNot(_.local)
          case Scan.Unparsable(_) =>
            val heads = lines.flatMap { line =>
              val code = mask(line).getOrElse(line)
              _start(Line(0, code, line, line.takeWhile(_ == ' ').length, 0, false, false), false)
            }
            heads.filter(_.line.indent == heads.map(_.line.indent).min).map(s =>
              Declaration(s.kind, s.keyword, s.name, Vector.empty, s.line.word, 0, 0, 0))
        }
        found.filter(d => (d.kind == DeclarationKind.Member || d.kind == DeclarationKind.Type) && d.name.matches(_word)).map(d =>
          Definition(change.path, d.copy(owners = owners ++ d.owners, firstLine = 0, line = 0, lastLine = 0, local = false)))
      }
    }.distinctBy(_.declaration.qualified)
  }

  /** Lines as compact ranges, such as `3-5,9`. */
  def compact(lines: Vector[Int]): String = lines.distinct.sorted.foldLeft(Vector.empty[(Int, Int)]) { (saved, line) =>
    saved.lastOption match {
      case Some((a, b)) if line == b + 1 => saved.init :+ (a, line)
      case _ => saved :+ (line, line)
    }
  }.map((a, b) => if (a == b) a.toString else a.toString + "-" + b).mkString(",")

  // Names

  /** A name found in the candidate text. A match by name alone does not prove which definition is meant. */
  final case class Definition(path: String, declaration: Declaration)
  final case class Use(path: String, line: Int)

  private val _identifier = ("(?<![A-Za-z0-9_$])" + _word).r
  private val _keywords = Set("abstract", "case", "catch", "class", "def", "do", "else", "enum", "export", "extends", "false",
    "final", "finally", "for", "given", "if", "implicit", "import", "lazy", "match", "new", "null", "object", "override",
    "package", "private", "protected", "return", "sealed", "super", "then", "this", "throw", "trait", "true", "try", "type",
    "val", "var", "while", "with", "yield", "using", "inline", "extension", "derives", "end", "opaque", "open")

  def identifiers(code: String): Vector[String] =
    _identifier.findAllIn(code).toVector.filterNot(_keywords).distinct

  /** A name with the path before its last dot. An empty qualifier is a value that the text does not name. */
  final case class Reference(name: String, qualifier: Option[String]) {
    def text: String = qualifier.fold("")(_ + ".") + name
  }

  private def _occurrences(code: String): Vector[(Reference, Int)] = {
    val words = _identifier.findAllMatchIn(code).toVector
    @tailrec def _before_(i: Int): Int = if (i >= 0 && code(i).isWhitespace) _before_(i - 1) else i
    words.foldLeft((Vector.empty[(Reference, Int)], Option.empty[(Reference, Int)])) { case ((saved, previous), word) =>
      val dot = _before_(word.start - 1)
      val qualifier = Option.when(dot >= 0 && code(dot) == '.')(
        previous.filter(_._2 == _before_(dot - 1) + 1).fold("")((p, _) => if (p.qualifier.contains("")) "" else p.text))
      val reference = Reference(word.matched, qualifier)
      (if (_keywords(word.matched)) saved else saved :+ (reference -> word.start)) -> Some(reference -> word.end)
    }._1
  }

  def references(code: String): Vector[Reference] = _occurrences(code).map(_._1).distinct

  private val _binder = ("(?<![A-Za-z0-9_$.])(?:(val|var)\\s+)?([a-z_][A-Za-z0-9_$]*)\\s*(:(?!:)|<-|=>)?").r

  /** References of the selected lines, without names that a parameter, a local value or a pattern
    * binds at that place. A binding ends with the brackets that hold it. */
  def free(text: String, line: Int => Boolean): Vector[Reference] = {
    val parent = Array.fill(text.length)(-1)
    val close = scala.collection.mutable.HashMap.empty[Int, Int]
    val number = Array.fill(text.length)(0)
    var stack = List.empty[Int]
    var current = 0
    text.indices.foreach { i =>
      number(i) = current
      if (text(i) == '\n') current += 1
      if (")]}".contains(text(i))) stack match {
        case open :: rest =>
          close(open) = i
          stack = rest
        case Nil => ()
      }
      parent(i) = stack.headOption.getOrElse(-1)
      if ("([{".contains(text(i))) stack = i :: stack
    }
    def _until_(open: Int): Int = if (open < 0) text.length else close.getOrElse(open, text.length)
    def _outer_(open: Int): Int = if (open < 0) -1 else parent(open)
    def _after_(i: Int): String = text.substring(math.min(i, text.length), math.min(i + 12, text.length)).trim
    val single = _binder.findAllMatchIn(text).toVector.flatMap { m =>
      val at = m.start(2)
      val open = parent(at)
      val parenthesis = open >= 0 && text(open) == '('
      val scope = (Option(m.group(1)), Option(m.group(3))) match {
        case (Some(_), _) => Some((open + 1, _until_(open)))
        case (None, Some("=>")) => Some((at, _until_(open)))
        case (None, Some("<-")) => Some((at, _until_(_outer_(open))))
        case (None, Some(":")) if parenthesis => Some((open, _until_(_outer_(open))))
        case (None, Some(":")) => Some((at, _until_(open)))
        case _ => None
      }
      scope.map(m.group(2) -> _)
    }
    // `(a, b) =>` and `case Pair(a, b) =>` bind every name inside. The arguments of a call bind none.
    val several = close.toVector.filter((open, end) => text(open) == '(' && _after_(end + 1).startsWith("=>") &&
      !text.substring(0, open).reverseIterator.takeWhile(c => c.isLetterOrDigit || c == '_').toVector.lastOption.exists(_.isLower))
      .flatMap((open, end) => identifiers(text.substring(open, end)).filter(_.headOption.exists(c => c.isLower || c == '_'))
        .map(_ -> (open, _until_(_outer_(open)))))
    val scopes = (single ++ several).groupMap(_._1)(_._2)
    _occurrences(text).collect { case (reference, at) if line(number(at)) &&
      !(reference.qualifier.isEmpty && scopes.getOrElse(reference.name, Vector.empty).exists((from, until) => from <= at && at < until)) &&
      // The name of an argument, such as `f(size = 1)`.
      !(reference.qualifier.isEmpty && parent(at) >= 0 && text(parent(at)) == '(' &&
        "^=(?![=>]).*".r.matches(_after_(at + reference.name.length).takeWhile(_ != '\n'))) => reference }.distinct
  }

  /** The imports of a file. `named` gives the path of each imported name, and `open` the paths of wildcards. */
  final case class Imports(named: Map[String, Set[String]], open: Vector[String])
  private val _import = "^\\s*import\\s+(.*)$".r

  private def _imports(code: Vector[String]): Imports = {
    val clauses = code.indices.toVector.collect { case i if _import.matches(code(i)) =>
      val rest = code.drop(i).mkString("\n").replaceFirst("^\\s*import\\s+", "")
      val end = rest.indexOf('\n')
      val brace = rest.indexOf('{')
      if (brace >= 0 && (end < 0 || brace < end)) rest.take(rest.indexOf('}', brace) match { case -1 => rest.length; case n => n + 1 })
      else if (end < 0) rest else rest.take(end)
    }
    val selected = clauses.flatMap { clause =>
      val brace = clause.indexOf('{')
      if (brace < 0) clause.split(",").toVector.map(_.trim).filter(_.nonEmpty).map { value =>
        // In `a.b as c` the last dot stands before `b`.
        val dot = value.lastIndexOf('.')
        (if (dot < 0) "" else value.take(dot).trim) -> value.drop(dot + 1).trim
      }
      else clause.substring(brace + 1).takeWhile(_ != '}').split("[,\n]").toVector.map(_.trim).filter(_.nonEmpty)
        .map(clause.take(brace).trim.stripSuffix(".") -> _)
    }.map((prefix, value) => (prefix.stripPrefix("_root_.").replaceAll("\\s", ""), value.split("\\s+as\\s+|\\s*=>\\s*").toVector.map(_.trim)))
    Imports(selected.collect { case (prefix, values) if !Set("*", "_")(values.head) && !values.head.startsWith("given") && values.last != "_" =>
      values.last -> _join_path(prefix, values.head) }.groupMap(_._1)(_._2).map((name, paths) => name -> paths.toSet),
      selected.collect { case (prefix, Vector("*" | "_")) if prefix.nonEmpty => prefix }.distinct)
  }

  private def _join_path(left: String, right: String): String = if (left.isEmpty) right else if (right.isEmpty) left else left + "." + right

  /** Files of another module are not visible by name. */
  private def _module(path: String): String = path.indexOf("src/") match { case -1 => "\u0000" + path; case i => path.take(i) }

  /** One candidate file. Its scan runs at most once and only when it is needed. */
  final class Source(val file: SourceFile) {
    val scala: Boolean = file.path.endsWith(".scala")
    lazy val lines: Vector[String] = linesOf(file.text)
    lazy val scan: Scan = if (scala) WorkflowEvidenceSelection.scan(file.text)
      else if (file.path.endsWith(".md")) Scan.Parsed(_sections(lines))
      else Scan.Unparsable("no declarations are known for this kind of file")
    lazy val code: Vector[String] = if (scala) mask(file.text).fold(Vector.empty)(linesOf) else Vector.empty
    /** The code with the names inside interpolations. */
    lazy val named: Vector[String] = if (scala) mask(file.text, interpolated = true).fold(Vector.empty)(linesOf) else Vector.empty
    lazy val words: Set[String] = identifiers(named.mkString("\n")).toSet
    lazy val imports: Imports = _imports(code)
    lazy val namespace: Vector[String] = scan.all.filter(d => !d.local).sortBy(_.owners.size).headOption.fold(Vector.empty)(_.owners)
    /** The types whose members this file can use without a prefix: what its declarations extend, what they require
      * as their self type, and what an anonymous class extends. The names are simple names. */
    lazy val parents: Set[String] = (scan.all.filter(_.kind == DeclarationKind.Type).flatMap(d => supertypes(d) ++ _self_types(d)) ++
      _anonymous.findAllMatchIn(named.mkString("\n")).flatMap(m => _type_names(m.group(1))).flatMap(_actual)).toSet
    /** The types that a declaration extends, or the type that an alias means. */
    def supertypes(value: Declaration): Vector[String] = (parentsOf(value) ++ (if (value.keyword != "type") Vector.empty
      else _type_names(value.signature.dropWhile(_ != '=').drop(1)))).flatMap(_actual)
    /** The name of a type before an import renamed it. */
    private def _actual(name: String): Vector[String] =
      name +: imports.named.getOrElse(name, Set.empty).toVector.map(p => p.substring(p.lastIndexOf('.') + 1)).filter(_ != name)
    private def _self_types(value: Declaration): Vector[String] =
      _self_type.findPrefixMatchOf(code.slice(value.line - 1, value.lastLine).mkString("\n")).toVector.flatMap(m => _type_names(m.group(1))).flatMap(_actual)
    private lazy val _outside: String = named.filterNot(line => _import.matches(line) || line.trim.startsWith("package ")).mkString("\n")
    /** Whether the code of this file has a value of this name. A package stands only before a dot. */
    def holds(name: String): Boolean =
      ("(?<![A-Za-z0-9_$.])" + java.util.regex.Pattern.quote(name) + "(?![A-Za-z0-9_$]|\\s*\\.)").r.findFirstIn(_outside).nonEmpty
    /** The stated types of a value, by simple name. The answer is empty when one of its places states none. */
    def typesOf(name: String): Set[String] = {
      val quoted = "(?<![A-Za-z0-9_$.])" + java.util.regex.Pattern.quote(name)
      val untyped = ("(?:val|var|def|case)\\s+" + quoted + "\\s*[^:\\s]|" + quoted + "\\s*(?:<-|=>)|[(,]\\s*" + quoted + "\\s*[,)][^=\\n]*=").r
      if (untyped.findFirstIn(_outside).nonEmpty) Set.empty
      else (quoted + "\\s*:\\s*([A-Za-z_$][A-Za-z0-9_$.]*)").r.findAllMatchIn(_outside).flatMap(m => _type_names(m.group(1))).flatMap(_actual).toSet
    }
    lazy val module: String = _module(file.path)
    /** The packages and types whose members a name in this file can mean without a prefix. */
    private lazy val _scopes: Vector[String] = (namespace.scanLeft("")(_join_path) ++
      scan.all.filter(d => d.kind == DeclarationKind.Type && !d.local).map(_.qualified)).distinct
    private def _expanded(path: String, depth: Int): Vector[String] = {
      val head = path.takeWhile(_ != '.')
      _scopes.map(_join_path(_, path)) ++ (if (depth == 0) Vector.empty
        else imports.named.getOrElse(head, Set.empty).toVector.filter(_ != path).flatMap(p => _expanded(p, depth - 1)).map(_ + path.drop(head.length)))
    }
    private lazy val _open: Vector[String] = imports.open.flatMap(_expanded(_, 2)).distinct
    private var _paths = Map.empty[String, Set[String]]
    /** The complete paths that a name or a path in this file can mean. */
    def paths(name: String): Set[String] = _paths.getOrElse(name, {
      val answer = (_expanded(name, 2) ++ _open.map(_join_path(_, name))).toSet
      _paths += name -> answer
      answer
    })
    private lazy val _starts: Map[(Int, String), Declaration] = scan.all.map(d => (d.line, d.name) -> d).toMap
    def declaration(line: Int, name: String): Option[Declaration] = _starts.get(line -> name)
    /** The names that the selected lines take from elsewhere. Each line is read inside its own member. */
    def free(lines: Vector[Int], first: Int, last: Int): Vector[Reference] = lines.groupBy { line =>
      val chain = around(scan.all, line).filterNot(_.local)
      val holder = chain.filter(d => d.kind == DeclarationKind.Member || d.kind == DeclarationKind.Test).lastOption
      holder.fold((first, last))(d => (d.line, d.lastLine)) -> chain.filter(_.kind == DeclarationKind.Type).map(_.signature)
    }.toVector.sortBy(_._1._1).flatMap { case (((from, until), types), values) =>
      val selected = values.map(_ - from).toSet
      // Parameters of the enclosing classes.
      def _parameter_(name: String): Boolean = types.exists(signature =>
        ("(?<![A-Za-z0-9_$.])" + java.util.regex.Pattern.quote(name) + "\\s*:(?!:)").r.findFirstIn(signature).nonEmpty)
      WorkflowEvidenceSelection.free(named.slice(from - 1, until).mkString("\n"), selected)
        .filterNot(r => r.qualifier.isEmpty && r.name.headOption.exists(_.isLower) && _parameter_(r.name))
    }.distinct
    def language: String = file.path.substring(file.path.lastIndexOf('/') + 1).split('.').toVector match {
      case values if values.size > 1 && values.last.nonEmpty => values.last match {
        case "sbt" => "scala"
        case "md" => "markdown"
        case other => other
      }
      case _ => "text"
    }
    def excerpt(first: Int, last: Int): Fact.Excerpt = Fact.Excerpt(Location(file.path, Some(Range(first, last))),
      LanguageText(language, lines.slice(first - 1, last).mkString("\n")))
  }

  /** A section reaches the next heading of the same or a higher level. */
  private def _sections(lines: Vector[String]): Vector[Declaration] = {
    val fenced = lines.scanLeft(false)((inside, line) => if (line.trim.startsWith("```")) !inside else inside)
    val heads = lines.indices.toVector.filter(i => !fenced(i) && lines(i).matches("^#{1,6} .*"))
      .map(i => (i + 1, lines(i).takeWhile(_ == '#').length, lines(i).dropWhile(_ == '#').trim))
    heads.zipWithIndex.map { case ((line, level, title), index) =>
      val last = heads.drop(index + 1).find(_._2 <= level).fold(lines.size)(_._1 - 1)
      val owners = heads.take(index).foldLeft(Vector.empty[(Int, String)]) { case (open, (_, l, t)) =>
        open.takeWhile(_._1 < l) :+ (l -> t) }.takeWhile(_._1 < level).map(_._2)
      Declaration(DeclarationKind.Type, "section", title, owners, lines(line - 1), line, line, last)
    }
  }

  /** The types that a declaration extends, by simple name. */
  def parentsOf(value: Declaration): Vector[String] = "\\bextends\\s".r.findFirstMatchIn(value.signature).toVector.flatMap { m =>
    @tailrec def _flat_(text: String): String = {
      val next = text.replaceAll("\\([^()]*\\)|\\[[^\\[\\]]*\\]", "")
      if (next == text) text else _flat_(next)
    }
    _type_names(_flat_(value.signature.drop(m.end)))
  }
  private def _type_names(text: String): Vector[String] = text.split("\\bwith\\b|\\bderives\\b|[,&]").toVector
    .map(_.trim.takeWhile(c => c.isLetterOrDigit || "_$.".contains(c)).stripSuffix(".type").split('.').lastOption.getOrElse("")).filter(_.nonEmpty)
  private val _anonymous = "\\bnew\\s+([A-Za-z_$][A-Za-z0-9_$.]*(?:\\s+with\\s+[A-Za-z_$][A-Za-z0-9_$.]*)*)(?:\\[[^\\n{}]*\\])?(?:\\([^\\n{}]*\\))?\\s*(?:\\{|:[ \\t]*\\n)".r
  private val _self_type = "[^{]*?(?:\\{|:[ \\t]*\\n)\\s*[A-Za-z_$][A-Za-z0-9_$]*\\s*:\\s*([^={}]+?)\\s*=>".r

  /** All files of one candidate. */
  final class Index(val sources: Vector[Source]) {
    private val _sources = sources.map(source => source.file.path -> source).toMap
    def source(path: String): Option[Source] = _sources.get(path)
    private lazy val _defined: Map[String, Vector[Definition]] = sources.filter(_.scala).flatMap(source =>
      source.scan.all.filter(d => d.kind != DeclarationKind.Test && d.kind != DeclarationKind.Namespace && !d.local)
        .map(d => Definition(source.file.path, d))).groupBy(_.declaration.name)
    /** Files that name a word but cannot be scanned, so a definition there would be missed. */
    private lazy val _unparsable: Vector[Source] = sources.filter(s => s.scala && (s.scan match {
      case Scan.Unparsable(_) => true
      case _ => false
    }))
    private lazy val _parents: Map[String, Vector[String]] = _defined.map((name, values) =>
      name -> values.filter(d => d.declaration.kind == DeclarationKind.Type || d.declaration.keyword == "type").flatMap(d => _sources.get(d.path).toVector.flatMap(_.supertypes(d.declaration))))
    /** These types and all that they extend, by simple name. */
    private def _lineage(names: Set[String]): Set[String] = {
      @tailrec def _go_(known: Set[String], front: Set[String]): Set[String] = {
        val next = front.flatMap(n => _parents.getOrElse(n, Vector.empty)) -- known
        if (next.isEmpty) known else _go_(known ++ next, next)
      }
      _go_(names, names)
    }
    private lazy val _ancestors: scala.collection.mutable.HashMap[String, Set[String]] = scala.collection.mutable.HashMap.empty
    private lazy val _type_paths: Set[String] = _defined.values.flatten.filter(_.declaration.kind == DeclarationKind.Type).map(_.declaration.qualified).toSet
    private lazy val _member_paths: Set[String] = _defined.values.flatten.filter(_.declaration.kind == DeclarationKind.Member).map(_.declaration.qualified).toSet
    private lazy val _package_paths: Set[String] =
      sources.filter(_.scala).flatMap(s => s.namespace.mkString(".").split('.').toVector.inits.map(_.mkString("."))).toSet
    private lazy val _named_types: scala.collection.mutable.HashMap[(String, String), Set[String]] = scala.collection.mutable.HashMap.empty
    /** Whether a path names a type or an object of the candidate that has or inherits the members of this owner. */
    private def _reaches(from: Source, path: String, owner: String): Boolean = path.nonEmpty && _named_types.getOrElseUpdate((from.file.path, path),
      _lineage(from.paths(path).filter(_type_paths).map(p => p.substring(p.lastIndexOf('.') + 1))))(owner)
    /** Whether an import from a type or an object brings its own or inherited member under this name. */
    private def _from_type(from: Source, name: String, target: Definition, owner: String): Boolean = from.imports.named.get(name) match {
      case Some(paths) => paths.exists { path =>
        val dot = path.lastIndexOf('.')
        dot > 0 && path.substring(dot + 1) == target.declaration.name && _reaches(from, path.take(dot), owner)
      }
      case None => name == target.declaration.name && from.imports.open.exists(_reaches(from, _, owner))
    }
    private lazy val _values: scala.collection.mutable.HashMap[(String, String), Boolean] = scala.collection.mutable.HashMap.empty
    /** Whether the prefix of an import is a value, such as `order` in `import order.*`. */
    private def _is_value(from: Source, prefix: String): Boolean = prefix.nonEmpty && _values.getOrElseUpdate((from.file.path, prefix), {
      val parts = prefix.split('.').toVector
      val head = parts.head
      def _inherited_ = _defined.getOrElse(head, Vector.empty).exists(d => d.declaration.kind == DeclarationKind.Member &&
        d.declaration.owners.lastOption.exists(_lineage(from.parents)))
      val steps = parts.indices.toVector.map(n => from.paths(parts.take(n + 1).mkString(".")))
      !steps.last.exists(p => _type_paths(p) || _package_paths(p)) &&
        (steps.exists(_.exists(p => _type_paths(p) || _member_paths(p))) || from.holds(head) || _inherited_)
    })
    /** Whether the type of a value can have this member. A stated type of the candidate decides, and a library type has none. */
    private def _can_have(from: Source, prefix: String, target: Definition): Boolean = !_package_level(target) && {
      val types = if (prefix.contains('.')) Set.empty[String] else from.typesOf(prefix)
      def _open_(name: String): Boolean = name.length == 1 || _defined.getOrElse(name, Vector.empty).exists(_.declaration.keyword.contains("type"))
      types.isEmpty || types.exists(_open_) || target.declaration.owners.lastOption.exists(_lineage(types))
    }
    /** Whether an import from a value can bring this declaration under this name. */
    private def _from_value(from: Source, name: String, target: Definition): Boolean = from.imports.named.get(name) match {
      case Some(paths) => paths.exists { path =>
        val dot = path.lastIndexOf('.')
        dot > 0 && path.substring(dot + 1) == target.declaration.name && _is_value(from, path.take(dot)) && _can_have(from, path.take(dot), target)
      }
      case None => name == target.declaration.name && from.imports.open.exists(p => _is_value(from, p) && _can_have(from, p, target))
    }
    private def _package_level(target: Definition): Boolean = _sources.get(target.path) match {
      case Some(source) => target.declaration.owners == source.namespace
      case None => target.declaration.owners.lastOption.forall(_.split('.').last.headOption.exists(_.isLower))
    }
    /** Whether code of `from` can mean this declaration by this reference. The answer is empty
      * when the reference names a member of a value whose type is not known, or when only a part of the path agrees. */
    private def _means(from: Source, reference: Reference, target: Definition): Option[Boolean] = {
      val d = target.declaration
      val same = target.path == from.file.path
      val owner = d.owners.mkString(".")
      val simple = owner.substring(owner.lastIndexOf('.') + 1)
      val module = _module(target.path)
      val visible = same || !d.hidden && !module.startsWith("\u0000") && (module == from.module && isTest(from.file.path) || !isTest(target.path))
      def _inherited_(names: Set[String], key: String): Boolean = _ancestors.getOrElseUpdate(key, _lineage(names))(simple)
      val answer: Option[Boolean] = if (!visible) Some(false)
        else reference.qualifier match {
          case None if from.paths(reference.name)(_join_path(owner, d.name)) ||
            reference.name == d.name && (same || _inherited_(from.parents, from.file.path)) ||
            !_package_level(target) && _from_type(from, reference.name, target, simple) => Some(true)
          case None => if (_from_value(from, reference.name, target)) None else Some(false)
          case Some(_) if reference.name != d.name => Some(false)
          case Some(value) if value == "this" || value == "super" || value.endsWith(".this") || value.endsWith(".super") =>
            Some(same || _inherited_(from.parents, from.file.path))
          case Some("") => if (_package_level(target)) Some(false) else None
          case Some(value) if from.paths(value)(owner) || !_package_level(target) && _reaches(from, value, simple) => Some(true)
          case Some(value) =>
            val last = value.substring(value.lastIndexOf('.') + 1)
            val partial = owner == value || owner.endsWith("." + value)
            if (partial && same) Some(true)
            else if (partial) None
            else if (value == last && last != simple && _inherited_(Set(last), "type " + last)) Some(true)
            else if (_package_level(target)) Some(false)
            else if (from.paths(value).exists(_type_paths)) Some(false)
            // A value can have an upper-case name, such as `val Current = new Order`.
            else if (last.headOption.exists(_.isUpper) && !_defined.getOrElse(last, Vector.empty).exists(_.declaration.kind == DeclarationKind.Member)) Some(false)
            else None
        }
      // A dependency between modules is not in the text.
      if (answer.contains(true) && !same && module != from.module) None else answer
    }
    /** The definitions that a reference can mean. `Named` rests on the path in the text. */
    def definitions(from: Source, reference: Reference): Matched = {
      val imported = if (reference.qualifier.isEmpty) from.imports.named.getOrElse(reference.name, Set.empty) else Set.empty
      val known = (reference.name +: imported.toVector.map(p => p.substring(p.lastIndexOf('.') + 1))).distinct
        .flatMap(_defined.getOrElse(_, Vector.empty)).map(d => d -> _means(from, reference, d))
      val named = known.collect { case (d, Some(true)) => d }
      val local = named.filter(_.path == from.file.path)
      val open = known.collect { case (d, None) => d }
      // A type or a package member of this name exists, and no import says that another one is meant.
      def _elsewhere_ = known.exists((d, _) => !d.declaration.hidden && (d.declaration.kind == DeclarationKind.Type || _package_level(d)) &&
        (isTest(from.file.path) || !isTest(d.path))) && from.imports.named.get(reference.text.takeWhile(_ != '.')).isEmpty &&
        reference.qualifier.forall(q => q.nonEmpty && !q.endsWith("this") && !q.endsWith("super") && known.exists((d, _) =>
          d.declaration.owners.mkString(".").split('.').contains(q.split('.').last)))
      if (named.nonEmpty) Matched.Named(if (local.nonEmpty) local else named)
      else if (open.nonEmpty) Matched.Possible(open)
      else if (_elsewhere_) Matched.Unconnected
      else Matched.Nothing
    }
    /** The declarations of symbols that an earlier search found. */
    def definitionsOf(found: Found): Vector[Definition] = found.facts.flatMap {
      case Fact.Symbol(name, _, Some(Location(path, Some(range)))) => source(path).flatMap(s =>
        s.declaration(range.firstLine, name).orElse(s.scan.all.find(_.line == range.firstLine))).map(Definition(path, _))
      case _ => None
    }
    def unscanned(name: String): Vector[String] = _unparsable.filter(s => s.code.isEmpty || s.words(name)).map(_.file.path)
    /** Lines that name this declaration. The second list names a member of an unknown value. */
    def uses(target: Definition): (Vector[Use], Vector[Use]) = {
      val name = target.declaration.name
      // The name of a declaration is no use of it.
      val declares = ("\\b(?:def|val|var|class|trait|object|enum|type|given|case)\\s+" + java.util.regex.Pattern.quote(name) + "(?![A-Za-z0-9_$])").r
      val found = sources.filter(_.scala).flatMap { source =>
        val aliases = source.imports.named.collect { case (alias, paths) if alias != name && paths.exists(p => p == name || p.endsWith("." + name)) => alias }.toVector
        if (!source.words(name) && !aliases.exists(source.words)) Vector.empty
        else source.named.zipWithIndex.filter((line, i) => (name +: aliases).exists(line.contains(_)) &&
          !_import.matches(line)).flatMap { (line, i) =>
          val means = references(declares.replaceAllIn(line, " ")).filter(r => r.name == name || aliases.contains(r.name)).map(_means(source, _, target))
          if (means.contains(Some(true))) Some(Use(source.file.path, i + 1) -> true)
          else Option.when(means.contains(None))(Use(source.file.path, i + 1) -> false)
        }
      }
      (found.collect { case (u, true) => u }, found.collect { case (u, false) => u })
    }
  }

  enum Matched {
    case Named(values: Vector[Definition])
    case Possible(values: Vector[Definition])
    /** The candidate defines the name, but the text does not connect the two. */
    case Unconnected
    case Nothing
  }

  val candidateText = "candidate-text"

  /** Searches one reference within the limits. Reviews and failed tests share the result. */
  def search(from: Source, reference: Reference, lookups: Names, index: Index): Either[Missing, Matched] = {
    def _found_(values: Vector[Definition], open: Int): Either[Missing, Found] = Right(Found(values.map(symbol), open))
    lookups(LookupKey(candidateText, "definition:" + from.file.path + ":" + reference.text))(index.definitions(from, reference) match {
      case Matched.Named(values) => _found_(values, 0)
      case Matched.Possible(values) => _found_(values, values.size)
      case Matched.Unconnected => Left(Missing(GapReason.Unknown, reference.text))
      case Matched.Nothing => _found_(Vector.empty, 0)
    }) match {
      case Left(Missing(GapReason.Unknown, _)) => Right(Matched.Unconnected)
      case Left(missing) => Left(missing)
      case Right(Found(facts, _)) if facts.isEmpty => Right(Matched.Nothing)
      case Right(found) => Right(if (found.open == 0) Matched.Named(index.definitionsOf(found)) else Matched.Possible(index.definitionsOf(found)))
    }
  }

  def symbol(value: Definition): Fact.Symbol = {
    val d = value.declaration
    Fact.Symbol(if (d.name.trim.isEmpty) d.keyword else d.name.trim, LanguageText("scala", d.signature),
      Some(Location(value.path, Some(Range(d.line, d.lastLine)))))
  }

  /** At most 40 names, and the number of the others. */
  def listed(names: Vector[String]): String = {
    val values = names.distinct.sorted
    values.take(40).mkString(", ") + (if (values.size > 40) " and " + (values.size - 40) + " more" else "")
  }

  def isTest(path: String): Boolean = path.startsWith("src/test/") || path.contains("/src/test/")

  object Index {
    def of(files: Vector[SourceFile]): Index = Index(files.map(Source(_)))
  }

  // Lookups

  /** Why a fact is missing. */
  final case class Missing(reason: GapReason, detail: String)
  /** `open` counts lines that name a member of a value whose type the text does not show. */
  final case class Found(facts: Vector[Fact], open: Int = 0)
  type Names = Lookups[Found]
  final case class LookupKey(provider: String, fact: String)
  enum LookupEvent {
    case Called(key: LookupKey, found: Boolean, milliseconds: Long)
    case Reused(key: LookupKey)
    case Skipped(key: LookupKey, reason: String)
  }
  final case class LookupLimits(calls: Int, milliseconds: Long)

  /** Lookups for one candidate. The same fact is requested from a provider at most
    * once, also when it was missing. A lookup beyond a limit is refused and recorded. */
  final class Lookups[A](val candidate: Candidate, limits: LookupLimits, clock: () => Long) {
    private var _known = Map.empty[LookupKey, Either[Missing, A]]
    private var _events = Vector.empty[LookupEvent]
    private var _calls = 0
    private val _started = clock()
    def events: Vector[LookupEvent] = _events
    def calls: Int = _calls
    def skip(key: LookupKey, reason: String): Unit = _events = _events :+ LookupEvent.Skipped(key, reason)
    def apply(key: LookupKey)(read: => Either[Missing, A]): Either[Missing, A] = _known.get(key) match {
      case Some(value) =>
        _events = _events :+ LookupEvent.Reused(key)
        value
      case None =>
        val before = clock()
        val refused = if (calls >= limits.calls) Some("the limit of " + limits.calls + " lookups is reached")
          else Option.when(before - _started >= limits.milliseconds)("the limit of " + limits.milliseconds + " ms is reached")
        refused match {
          case Some(reason) =>
            skip(key, reason)
            Left(Missing(GapReason.Withheld, reason))
          case None =>
            _calls += 1
            val value = read
            _known += key -> value
            _events = _events :+ LookupEvent.Called(key, value.isRight, clock() - before)
            value
        }
    }
  }

  /** Marks a relation that rests on names only. */
  def unconfirmed(relation: String, blob: String, more: (String, Json)*): Extension = Extension("sm-workflow.selection",
    Json.obj((Vector("relation" -> Json.fromString(relation), "confirmed" -> Json.False, "blob" -> Json.fromString(blob)) ++ more)*))
  def confirmed(relation: String, blob: String, more: (String, Json)*): Extension = Extension("sm-workflow.selection",
    Json.obj((Vector("relation" -> Json.fromString(relation), "confirmed" -> Json.True, "blob" -> Json.fromString(blob)) ++ more)*))
}
