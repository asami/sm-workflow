package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import scala.util.Try

/** Cause-scoped compiler repair shared by every compiler-failure entry point.
  * It reads a retained diagnosis and exact candidate text. It owns no storage,
  * provider call, authority, attempt counter, review or closure.
  * @since   Dec. 23, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object CompilerCauseRepair {
  final case class Finding(path: String, line: Int, column: Option[Int], code: Option[String],
    source: Option[String], message: String)
  final case class Definition(path: String, line: Int, name: String, removed: Boolean)
  /** Findings share a cause only when each one names the same proven definition. */
  final case class Cause(key: Vector[String], definition: Option[Definition], findings: Vector[Finding]) {
    def representative: Finding = findings.head
    def downstream: Vector[Finding] = findings.tail
  }
  final case class Selection(cause: Cause, deferred: Vector[Cause])
  /** `evidence` holds facts about the cause. It gives no permission to edit. */
  final case class Context(candidate: String, cause: Cause, ranges: Vector[GoalPhaseBoundedContext.Range],
    paths: Vector[String], evidence: Option[Json] = None)
  /** The request of one cause with the facts of `sources`, or the ordinary request when they do not fit beside it.
    * `text` writes a request for a context, and `encode` refuses a request that is too large for the route. */
  def request(context: Context, diff: String, sources: Option[Either[String, WorkflowEvidenceSelection.Index]], limit: Int,
    text: Context => String, encode: String => Either[String, String]): Either[String, (String, Option[Json])] = {
    val plain = text(context)
    val enriched = sources.map(enrich(context, diff, _, plain, limit))
    enriched.flatMap(value => encode(text(value.context)).toOption.map(_ -> Some(value.decision))).map(Right(_))
      .getOrElse(encode(plain).map(_ -> enriched.map(_ => GoalPhaseBoundedContext.noDecision("compiler-error", "package-size-limit"))))
  }

  /** `decision` records what was selected, or why the ordinary input is used. */
  final case class Enriched(context: Context, decision: Json)
  final case class Edit(path: String, firstLine: Int, lastLine: Int, expected: String, replacement: String)

  private final case class DiffState(path: Option[String], line: Int, values: Vector[(String, Int, String)])
  private enum Mention {
    case Member(name: String, owner: String, singleton: Boolean)
    case Arguments(name: String, owner: Option[String], constructor: Boolean)
    case Absent(name: String)
    def detail: Vector[String] = this match {
      case Member(name, _, _) => Vector("member", name)
      case Arguments(name, _, _) => Vector("arguments", name)
      case Absent(name) => Vector("absent", name)
    }
  }
  /** The scope is the line of the innermost enclosing type, or 0 at top level. */
  private final case class Declaration(path: String, line: Int, keyword: String, name: String, owners: Vector[String],
    scope: Int, namespace: String) {
    def qualified: String = (Vector(namespace).filter(_.nonEmpty) ++ owners :+ name).mkString(".")
  }

  private val _radius = 12
  private val _evidence_lines = 200
  private val _name = "[A-Za-z_$][A-Za-z0-9_$]*"
  private val _member = ("value (" + _name + ") is not a member of (object |class |trait |)([A-Za-z0-9_$.]+)").r.unanchored
  private val _absent = ("[Nn]ot found: (?:value |type |object )?(" + _name + ")").r.unanchored
  private val _arguments = ("(?:missing argument for parameter " + _name + " of|too many arguments for|not enough arguments for)" +
    " (method|constructor) (" + _name + ")(?:(?::.*?| )in (?:object|class|trait) (" + _name + "))?").r.unanchored
  private val _type_keywords = Set("class", "trait", "object", "enum", "type")
  private val _declares = ("^\\s*(?:(?:private|protected)(?:\\[[A-Za-z0-9_$]+\\])? |(?:final|sealed|abstract|override|implicit|inline|lazy|case|open|transparent|opaque) )*" +
    "(def|val|var|class|trait|object|enum|type|given) (" + _name + ")").r
  private val _closing = "^\\s*(?:$|[)}\\]*]|//|/\\*|end )".r
  private val _package_clause = "^package ([A-Za-z0-9_$.]+)\\s*$".r
  private val _code = "\\[(E[0-9]+)\\]".r.unanchored
  private val _echo = "^\\s*[0-9]+ *\\|(.*)$".r
  private val _hunk = "^@@ -[0-9]+(?:,[0-9]+)? \\+([0-9]+)(?:,[0-9]+)? @@.*$".r

  /** Every compiler occurrence must be complete, located and owned. A partial
    * inventory is refused, because a hidden error could belong to the cause. */
  def findings(view: IncrementalSbtFailureDiagnosis.View, root: Path,
    owned: Set[String]): Either[String, Vector[Finding]] = {
    val errors = view.groups.filter(_.kind == "compiler-error")
    if (view.omittedGroups != 0 || errors.exists(_.omittedOccurrences != 0) || view.sources.exists(source =>
        Set("truncated", "undecodable")(source.sourceLoss))) Left("diagnostic-inventory-incomplete")
    else if (errors.isEmpty) Left("no-scala-compiler-diagnostic")
    else {
      val values = errors.flatMap(_.occurrences).sortBy(o => (if (o.stream == "stdout") 0 else 1, o.firstLine))
        .map(_finding(_, root, owned))
      values.collectFirst { case Left(reason) => reason }.toLeft(values.collect { case Right(value) => value }.distinct)
    }
  }

  private def _finding(occurrence: IncrementalSbtFailureDiagnosis.Occurrence, root: Path,
    owned: Set[String]): Either[String, Finding] = for {
    _ <- Either.cond(occurrence.omittedCharacters == 0, (), "diagnostic-context-truncated")
    location <- occurrence.location.toRight("non-concrete-compiler-location")
    locator = DeterministicRepair.CompilerLocator("", location.file, location.line, location.column.getOrElse(1), "")
    path <- DeterministicRepair.compilerOwnedPath(root, locator, owned)
    lines = occurrence.context.split("\\r?\\n", -1).toVector.filter(_.startsWith("[error]")).map(_.stripPrefix("[error]").trim)
    code = lines.headOption.collect { case _code(value) => value }
    source = lines.collectFirst { case _echo(value) => value.trim }
    message = lines.filterNot(line => _echo.matches(line)).map(_.stripPrefix("|").trim)
      .filterNot(line => line.isEmpty || line.forall(_ == '^')).mkString("\n")
  } yield Finding(path, location.line, location.column, code, source, message)

  /** Attribute a finding to a unique candidate definition, or to a definition
    * that this candidate removed. Every other finding is its own cause, even if
    * another location reports the same text. */
  def causes(files: Vector[(String, String)], findings: Vector[Finding], diff: String = ""): Vector[Cause] = {
    val removed = _removed(diff)
    val attributed = findings.map { finding =>
      val target = _mention(finding.message).flatMap(mention => _definition(files, removed, finding, mention).map(_ -> mention.detail))
      target match {
        case Some((definition, detail)) =>
          Cause(Vector("definition", definition.path, definition.line.toString) ++ detail, Some(definition), Vector(finding))
        case None =>
          Cause(Vector("independent", finding.path, finding.line.toString, finding.column.fold("")(_.toString),
            finding.code.getOrElse(""), finding.message), None, Vector(finding))
      }
    }
    val order = attributed.map(_.key).distinct
    val grouped = attributed.groupBy(_.key)
    order.map { key =>
      val same = grouped(key)
      same.head.copy(findings = same.flatMap(_.findings).distinct)
    }
  }

  /** Repair one cause, then compile again. Deferred causes are never issued
    * from old diagnostics. A shared definition goes before its consequences. */
  def select(causes: Vector[Cause]): Option[Selection] = {
    val selected = causes.zipWithIndex.sortBy { case (cause, index) =>
      (if (cause.definition.nonEmpty && cause.findings.size > 1) 0 else 1, -cause.findings.size, index)
    }.headOption
    selected.map { case (cause, index) => Selection(cause, causes.patch(index, Nil, 1)) }
  }

  /** The definition and one representative use. Other uses remain locations. */
  def context(candidate: String, files: Vector[(String, String)], cause: Cause): Either[String, Context] = {
    val content = files.toMap
    // Every other use supplies its reported line only, so one coherent edit
    // can cover the cause without sending those files.
    val anchors = cause.definition.toVector.map(d => (d.path, d.line, _radius)) ++
      Vector((cause.representative.path, cause.representative.line, _radius)) ++
      cause.downstream.map(f => (f.path, f.line, 0))
    val ranges = anchors.map { (path, line, radius) =>
      content.get(path).toRight("source-unavailable").flatMap { text =>
        val size = text.split("\n", -1).length
        if (line < 1 || line > size) Left("diagnostic-out-of-range")
        else Right((path, math.max(1, line - radius), math.min(size, line + radius)))
      }
    }
    for {
      _ <- Either.cond(candidate.nonEmpty && content.size == files.size, (), "invalid-context")
      _ <- ranges.collectFirst { case Left(reason) => reason }.toLeft(())
    } yield Context(candidate, cause, _ranges(content, ranges.collect { case Right(value) => value }),
      (cause.definition.map(_.path).toVector ++ cause.findings.map(_.path)).distinct)
  }

  /** Select the one cause to repair now from a retained failed check. */
  def prepare(view: IncrementalSbtFailureDiagnosis.View, root: Path, candidate: String,
    files: Vector[(String, String)], diff: String): Either[String, (Context, Vector[Cause])] = for {
    found <- findings(view, root, files.map(_._1).toSet)
    selected <- select(causes(files, found, diff)).toRight("no-scala-compiler-diagnostic")
    material <- context(candidate, files, selected.cause)
  } yield material -> selected.deferred

  /** The one optional step between a prepared cause and its request, for every owner. It adds the facts that the
    * diagnostics of this cause lead to. The cause, its source ranges and the permission to edit stay as they are.
    * When nothing can be collected, the original diagnostics go on with the reason as an explicit gap.
    * `request` is everything else that is sent. */
  def enrich(context: Context, diff: String, sources: Either[String, WorkflowEvidenceSelection.Index],
    request: String, limit: Int): Enriched = {
    val selected = for {
      index <- sources
      candidate = WorkflowEvidenceForm.Candidate("sm-workflow", context.candidate)
      lookups = new WorkflowEvidenceSelection.Lookups[WorkflowEvidenceSelection.Found](candidate, _lookups, () => System.nanoTime / 1000000)
      selection <- CompilerEvidence.select(CompilerEvidence.Input(candidate, context.cause.findings, diff), lookups, index)
        .left.map(failure => "evidence-refused: " + failure)
      first = GoalPhaseBoundedContext.FirstRequest(selection.collection,
        WorkflowEvidenceSelection.changes(diff).getOrElse(Vector.empty), index, request)
      input <- GoalPhaseBoundedContext.prepareAddition(first, limit).left.map(_.reason)
    } yield GoalPhaseBoundedContext.repairEvidence(input, first, Set.empty, "compiler-error",
      // The cause itself has the diagnostics.
      _.startsWith("diagnostic:"))
    selected match {
      case Right(value) => Enriched(context.copy(evidence = Some(value.packet)), value.decision)
      case Left(reason) => Enriched(context.copy(evidence = Some(Json.obj("evidence" -> Json.arr(),
        "gaps" -> Json.arr(Json.obj("gap" -> "Unavailable".asJson, "detail" -> reason.asJson))))),
        GoalPhaseBoundedContext.noDecision("compiler-error", reason))
    }
  }
  private val _lookups = WorkflowEvidenceSelection.LookupLimits(200, 20000)

  /** A failed test as the one cause of a repair. The ranges are the excerpts that its evidence selected. */
  def failedTest(candidate: String, files: Vector[(String, String)], failures: Vector[IncrementalSbtFailureDiagnosis.FailedTest],
    evidence: GoalPhaseBoundedContext.RepairEvidence): Option[Context] = {
    val content = files.toMap
    val ranges = evidence.ranges.filter((path, _, _) => content.contains(path))
    ranges.headOption.map { (path, line, _) =>
      val message = failures.map(f => f.suite + ": " + f.test + ": " + f.message).mkString("\n")
      Context(candidate, Cause(Vector("failed-test"), None, Vector(Finding(path, line, None, None, None, message))),
        _ranges(content, ranges), ranges.map(_._1).distinct, Some(evidence.packet))
    }
  }

  /** Repository, provider and tool identities remain with the caller. Deferred
    * causes are counted only, because they are not part of this repair. */
  def packet(context: Context, deferred: Vector[Cause]): Json = {
    val packet = _packet(context, deferred)
    context.evidence.fold(packet)(value => packet.mapObject(_.add("evidence", value)))
  }

  private def _packet(context: Context, deferred: Vector[Cause]): Json = {
    val cause = context.cause
    Json.obj("candidate" -> context.candidate.asJson,
      "definition" -> cause.definition.map(d => Json.obj("path" -> d.path.asJson, "line" -> d.line.asJson,
        "name" -> d.name.asJson, "removed" -> d.removed.asJson)).asJson,
      "diagnostic" -> Json.obj("path" -> cause.representative.path.asJson, "line" -> cause.representative.line.asJson,
        "column" -> cause.representative.column.asJson, "code" -> cause.representative.code.asJson,
        "message" -> cause.representative.message.asJson),
      "sameCause" -> cause.downstream.map(f => Json.obj("path" -> f.path.asJson, "line" -> f.line.asJson)).asJson,
      "deferredCauses" -> deferred.size.asJson,
      "sourceRanges" -> context.ranges.map(r => Json.obj("path" -> r.path.asJson, "firstLine" -> r.firstLine.asJson,
        "lastLine" -> r.lastLine.asJson, "text" -> r.text.asJson)).asJson)
  }

  /** Add only requested lines of files that already belong to this cause. */
  def extend(context: Context, files: Vector[(String, String)],
    requested: Vector[(String, Int, Int)]): Either[String, Context] = {
    val content = files.toMap
    val present = context.ranges.map(r => (r.path, r.firstLine, r.lastLine))
    def _covered_(range: (String, Int, Int)): Boolean =
      present.exists((path, first, last) => path == range._1 && first <= range._2 && range._3 <= last)
    if (requested.isEmpty || requested.size > 10 || requested.forall(_covered_)) Left("duplicate-evidence")
    else if (requested.exists((path, first, last) => first < 1 || last < first || last - first >= _evidence_lines ||
        !content.get(path).exists(_.split("\n", -1).length >= last))) Left("invalid-range")
    else Right(context.copy(ranges = _ranges(content, present ++ requested),
      paths = (context.paths ++ requested.map(_._1)).distinct))
  }

  /** Apply edits only inside issued ranges. Each expected text must be unique
    * within its stated lines, and edits must not overlap. */
  def applyEdits(context: Context, files: Vector[(String, String)],
    edits: Vector[Edit]): Either[String, Vector[(String, String)]] = {
    val content = files.toMap
    val positions = edits.map { edit =>
      val issued = context.ranges.exists(r => r.path == edit.path && r.firstLine <= edit.firstLine && edit.lastLine <= r.lastLine)
      content.get(edit.path) match {
        case Some(text) if issued && edit.firstLine <= edit.lastLine =>
          val lines = text.split("\n", -1)
          val offset = lines.take(edit.firstLine - 1).map(_.length + 1).sum
          val selected = lines.slice(edit.firstLine - 1, edit.lastLine).mkString("\n")
          val start = if (edit.expected.isEmpty) -1 else selected.indexOf(edit.expected)
          if (edit.expected == edit.replacement || edit.replacement.contains('\u0000') ||
              !UTF_8.newEncoder().canEncode(edit.replacement)) Left("invalid-edit")
          else if (start < 0) Left("stale-edit")
          else if (selected.indexOf(edit.expected, start + 1) >= 0) Left("ambiguous-edit")
          else Right((edit, offset + start, offset + start + edit.expected.length))
        case _ => Left("edit-outside-issued-range")
      }
    }
    val accepted = positions.collect { case Right(value) => value }
    val overlap = accepted.groupBy(_._1.path).values.exists(_.sortBy(_._2).sliding(2).exists {
      case Vector(first, second) => first._3 > second._2
      case _ => false
    })
    for {
      _ <- Either.cond(edits.nonEmpty, (), "invalid-edit")
      _ <- positions.collectFirst { case Left(reason) => reason }.toLeft(())
      _ <- Either.cond(!overlap, (), "overlapping-edits")
    } yield files.flatMap { (path, original) =>
      val selected = accepted.filter(_._1.path == path).sortBy(-_._2)
      Option.when(selected.nonEmpty)(path -> selected.foldLeft(original) { case (text, (edit, start, end)) =>
        text.substring(0, start) + edit.replacement + text.substring(end)
      })
    }
  }

  private[admission] def ranges(files: Vector[(String, String)],
    values: Vector[(String, Int, Int)]): Vector[GoalPhaseBoundedContext.Range] = _ranges(files.toMap, values)

  private def _ranges(content: Map[String, String],
    values: Vector[(String, Int, Int)]): Vector[GoalPhaseBoundedContext.Range] =
    _merge(values).map { (path, first, last) =>
      GoalPhaseBoundedContext.Range(path, first, last,
        content(path).split("\n", -1).slice(first - 1, last).mkString("\n"))
    }

  private def _merge(ranges: Vector[(String, Int, Int)]): Vector[(String, Int, Int)] =
    ranges.map(_._1).distinct.flatMap { path =>
      ranges.filter(_._1 == path).sortBy(_._2).foldLeft(Vector.empty[(String, Int, Int)]) {
        case (saved :+ ((_, start, end)), (_, first, last)) if first <= end + 1 => saved :+ (path, start, math.max(end, last))
        case (saved, range) => saved :+ range
      }
    }

  private def _mention(message: String): Option[Mention] = message.replaceAll("\\s+", " ") match {
    case _member(name, kind, owner) => Some(Mention.Member(name, owner.stripSuffix(".").stripSuffix(".type").stripSuffix("$"),
      kind.startsWith("object") || owner.endsWith(".type") || owner.endsWith("$")))
    case _arguments(kind, name, owner) => Some(Mention.Arguments(name, Option(owner), kind == "constructor"))
    case _absent(name) => Some(Mention.Absent(name))
    case _ => None
  }

  private def _definition(files: Vector[(String, String)], removed: Vector[(String, Int, String)],
    finding: Finding, mention: Mention): Option[Definition] = {
    val source = files.collectFirst { case (path, text) if path == finding.path => text }.getOrElse("")
    def _unique_(values: Vector[Declaration]): Option[Definition] = values match {
      case Vector(one) => Some(Definition(one.path, one.line, one.name, false))
      case _ => None
    }
    def _types_(name: String): Vector[Declaration] = _declarations(files, name).filter(d => _type_keywords(d.keyword))
    mention match {
      case Mention.Member(_, owner, singleton) =>
        val named = _types_(owner.split('.').last).filter(d => (d.keyword == "object") == singleton)
        _unique_(if (owner.contains('.')) named.filter(_.qualified == owner) else named.filter(_visible(source, _)))
      case Mention.Arguments(name, owner, true) =>
        _unique_(_types_(owner.getOrElse(name)).filter(d => d.keyword != "object" && _visible(source, d)))
      case Mention.Arguments(name, owner, false) =>
        val methods = _declarations(files, name).filter(_.keyword == "def")
        _unique_(owner match {
          case Some(value) => methods.filter(d => d.owners.lastOption.contains(value) && _visible(source, d))
          case None => methods.filter(d => if (d.owners.isEmpty) _visible(source, d)
            else d.path == finding.path && _encloses(source, d.scope, finding.line))
        })
      case Mention.Absent(name) =>
        // A name that still has a visible definition is absent for another reason.
        if (_declarations(files, name).exists(d => d.owners.isEmpty && _visible(source, d))) None
        else removed.flatMap { (path, line, text) => files.collectFirst { case (`path`, current) => current }.flatMap(current =>
          _declaration(path, current, line, text, name)).filter(d => if (d.owners.isEmpty) _visible(source, d)
            else path == finding.path && _encloses(source, d.scope, finding.line))
        } match {
          case Vector(one) => Some(Definition(one.path, one.line, name, true))
          case _ => None
        }
    }
  }

  private def _declarations(files: Vector[(String, String)], name: String): Vector[Declaration] =
    files.flatMap { (path, text) =>
      if (!text.contains(name)) Vector.empty
      else text.split("\n", -1).toVector.zipWithIndex.flatMap((line, index) => _declaration(path, text, index + 1, line, name))
    }

  /** A declaration proves a cause only at top level or directly in types.
    * A local value is not visible to another diagnostic. */
  private def _declaration(path: String, text: String, line: Int, source: String, name: String): Option[Declaration] =
    _declares.findPrefixMatchOf(source).filter(_.group(2) == name).flatMap { found =>
      val scopes = _scopes(text, line, _indent(source))
      val owners = scopes.flatMap((_, value) => _declares.findPrefixMatchOf(value))
        .filter(m => _type_keywords(m.group(1).toString)).map(_.group(2).toString).reverse
      Option.when(owners.size == scopes.size)(Declaration(path, line, found.group(1).toString, name, owners,
        scopes.headOption.fold(0)(_._1), _package(text)))
    }

  /** The enclosing lines of a position, nearest first, read from indentation. */
  private def _scopes(text: String, line: Int, indent: Int): Vector[(Int, String)] =
    text.split("\n", -1).toVector.take(line - 1).zipWithIndex.reverse.foldLeft((indent, Vector.empty[(Int, String)])) {
      case ((limit, found), (value, index)) =>
        if (limit == 0 || _closing.findPrefixOf(value).nonEmpty || _indent(value) >= limit) (limit, found)
        else (_indent(value), found :+ (index + 1, value))
    }._2

  private def _encloses(text: String, scope: Int, line: Int): Boolean =
    text.split("\n", -1).lift(line - 1).exists(value => _scopes(text, line, _indent(value)).exists(_._1 == scope))

  private def _indent(line: String): Int = line.takeWhile(_ == ' ').length

  private def _package(text: String): String = text.linesIterator.collect { case _package_clause(value) => value }.mkString(".")

  private def _visible(source: String, declaration: Declaration): Boolean = {
    val own = _package(source)
    own == declaration.namespace || (declaration.namespace.nonEmpty && (own.startsWith(declaration.namespace + ".") ||
      source.linesIterator.exists(line => line.trim.startsWith("import ") && line.contains(declaration.namespace + "."))))
  }

  // Positions refer to the candidate side, where the removed line used to be.
  private def _removed(diff: String): Vector[(String, Int, String)] =
    diff.linesIterator.foldLeft(DiffState(None, 0, Vector.empty)) { (state, line) =>
      line match {
        case _hunk(start) => state.copy(line = Try(start.toInt).getOrElse(0))
        case value if value.startsWith("diff --git ") => DiffState(None, 0, state.values)
        case value if state.line == 0 && value.startsWith("+++ b/") => state.copy(path = Some(value.drop(6)))
        case _ if state.line == 0 => state
        case value if value.startsWith("-") =>
          state.copy(values = state.values ++ state.path.map(path => (path, math.max(1, state.line), value.drop(1))))
        case value if value.startsWith("+") || value.startsWith(" ") => state.copy(line = state.line + 1)
        case _ => state
      }
    }.values
}
