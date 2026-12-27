package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Collects what a review needs for each acceptance condition: the changed declarations, what they
  * use, who calls them, the contract text and the check results. It reads supplied text only.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object ReviewEvidenceSelection {
  /** `contracts` name the sections of candidate documents that state this condition. */
  final case class Condition(identity: String, description: String, contracts: Vector[Location] = Vector.empty)
  final case class Check(identity: String, verdict: Verdict, reference: String)
  final case class Input(candidate: Candidate, conditions: Vector[Condition], ownedPaths: Vector[String],
    diff: String, checks: Vector[Check])

  enum Failure {
    case InvalidDiff(reason: String)
    case Refused(refusal: Refusal)
  }
  /** `trace` lists for each condition its items by relation. */
  final case class Selection(collection: Collection, trace: Vector[Trace], events: Vector[LookupEvent])
  final case class Trace(condition: String, items: Vector[(String, Vector[String])], gaps: Vector[Gap])

  private val _definitions_per_name = 2
  private val _uses_per_name = 6

  def select(input: Input, lookups: Names, index: Index): Either[Failure, Selection] =
    changes(input.diff).left.map(Failure.InvalidDiff(_)).flatMap { changed =>
      val conditions = input.conditions.map(_.identity)
      val requests = input.conditions.map(c => Requirement(c.identity, c.description, Vector(Role.Build, Role.Semantic)))
      val request = Request(TaskKind.Review, input.candidate, requests)
      val material = _changed(input, changed, index)
      val definitions = _definitions(conditions, material.blocks, index, lookups)
      val uses = _uses(conditions, material.blocks, changed, index, lookups)
      val outlines = _outlines(input, changed, index)
      val contracts = _contracts(input, index)
      val checks = input.checks.map(c => Item("check:" + c.identity, conditions, Origin.ToolFact, input.candidate,
        Fact.Check(c.identity, c.verdict), Some(Extension("sm-workflow.selection", Json.obj(
          "relation" -> Json.fromString("check"), "output" -> Json.fromString(c.reference))))))
      val build = if (checks.isEmpty) Answer.Unknown("no check result is bound to this candidate") else Answer.Complete(checks)
      val symbols = definitions.items ++ outlines
      val semantic = if (definitions.gaps.isEmpty) Answer.Complete(symbols) else Answer.Partial(symbols, definitions.gaps.mkString("; "))
      collect(request, Vector(Role.Build -> build, Role.Semantic -> semantic), material.items ++ uses.items ++ contracts.items)
        .left.map(Failure.Refused(_)).map { collection =>
          // Every condition can depend on these, because no fact assigns a change to one condition.
          val shared = for {
            condition <- conditions
            (reason, detail) <- material.gaps ++ uses.gaps.map(GapReason.Partial -> _)
          } yield Gap(condition, None, reason, detail)
          val complete = collection.copy(gaps = collection.gaps.filterNot(_absent_symbols(_, symbols)) ++ shared ++ contracts.gaps)
          Selection(complete, _trace(complete), lookups.events)
        }
    }

  private final case class Material(items: Vector[Item], blocks: Vector[Block], gaps: Vector[(GapReason, String)])
  private final case class Named(items: Vector[Item], gaps: Vector[String])
  private final case class Contracts(items: Vector[Item], gaps: Vector[Gap])

  /** A change that uses no other definition of the candidate misses nothing. */
  private def _absent_symbols(gap: Gap, symbols: Vector[Item]): Boolean =
    gap.role.contains(Role.Semantic) && gap.reason == GapReason.Absent && symbols.isEmpty

  private def _changed(input: Input, changed: Vector[FileChange], index: Index): Material = {
    val conditions = input.conditions.map(_.identity)
    val results = changed.map { change =>
      index.source(change.path) match {
        case _ if change.kind == ChangeKind.Deleted || change.kind == ChangeKind.Opaque || change.hunks.isEmpty =>
          Material(Vector.empty, Vector.empty, Vector.empty)
        case None => Material(Vector.empty, Vector.empty, Vector(GapReason.Unreadable -> (change.path + " has no candidate text")))
        case Some(source) =>
          val values = blocks(change, source)
          val beyond = values.filter(_.lastLine > source.lines.size)
          val gaps = (source.scan match {
            case Scan.Unparsable(reason) if source.scala => Vector(GapReason.Unreadable ->
              (change.path + " cannot be divided into declarations: " + reason))
            case _ => Vector.empty
          }) ++ beyond.headOption.map(_ => GapReason.Unreadable -> (change.path + " is shorter than the diff says"))
          val present = values.diff(beyond)
          Material(present.map(b => _block_item(input, conditions, source, b)), present, gaps)
      }
    }
    Material(results.flatMap(_.items), results.flatMap(_.blocks), omissions(changed) ++ results.flatMap(_.gaps))
  }

  private def _block_item(input: Input, conditions: Vector[String], source: Source, block: Block): Item = {
    val names = block.declarations.map(_.name).filter(_.length > 3)
    // A condition that names the change is marked. The others keep the item, so nothing is hidden from them.
    val naming = input.conditions.filter(c => c.description.contains(block.path) ||
      identifiers(c.description).exists(names.contains)).map(_.identity)
    Item("change:" + block.path + ":" + block.firstLine, conditions, Origin.ToolFact, input.candidate,
      source.excerpt(block.firstLine, block.lastLine), Some(confirmed("change", source.file.blob,
        (Vector("added" -> Json.fromString(compact(block.added)),
          "removed" -> Json.fromValues(block.removed.map((line, text) => Json.arr(Json.fromInt(line), Json.fromString(text)))),
          "declarations" -> Json.fromValues(block.declarations.map(d => Json.fromString(d.qualified)))) ++
          block.enclosing.map(d => "inside" -> Json.fromString(d.signature)) ++
          Option.when(naming.nonEmpty)("namedBy" -> Json.fromValues(naming.map(Json.fromString))))*)))
  }

  private def _inside(blocks: Vector[Block], path: String, line: Int): Boolean =
    blocks.exists(b => b.path == path && b.firstLine <= line && line <= b.lastLine)

  /** Definitions of the names on changed lines, unless the changed blocks already show them. */
  private def _definitions(conditions: Vector[String], blocks: Vector[Block], index: Index, lookups: Names): Named = {
    val names = (for {
      block <- blocks
      source <- index.source(block.path).toVector.filter(_.scala)
      reference <- source.free(block.added, block.firstLine, block.lastLine)
    } yield (reference, source)).distinctBy((reference, source) => (reference, source.file.path))
    val results = names.map((reference, source) => (reference, search(source, reference, lookups, index)))
    def _outside_(values: Vector[Definition]): Vector[Definition] =
      if (values.exists(d => _inside(blocks, d.path, d.declaration.line))) Vector.empty else values
    val found = results.collect {
      case (reference, Right(Matched.Named(values))) => (reference, _outside_(values), _definitions_per_name)
      case (reference, Right(Matched.Possible(values))) => (reference, _outside_(values), 1)
    }
    val items = found.collect { case (_, values, limit) if values.size <= limit => values.map(symbol) }.flatten.distinct
      .flatMap(_definition_item(conditions, _, index, lookups))
    val ambiguous = found.collect { case (reference, values, limit) if values.size > limit => reference.name }
    val apart = results.collect { case (reference, Right(Matched.Unconnected)) => reference.text }
    val refused = results.collect { case (_, Left(missing)) => missing.detail }
    val hidden = if (refused.nonEmpty) Vector.empty else results.flatMap((reference, _) => index.unscanned(reference.name)).distinct
    Named(items, Option.when(ambiguous.nonEmpty)("names with several definitions: " + listed(ambiguous)).toVector ++
      Option.when(apart.nonEmpty)("names that the candidate defines, without a visible connection: " + listed(apart)) ++
      Option.when(refused.nonEmpty)(refused.size.toString + " definitions not searched: " + refused.head) ++
      Option.when(hidden.nonEmpty)("definitions may be missed in files that cannot be scanned: " + listed(hidden)))
  }

  private def _definition_item(conditions: Vector[String], fact: Fact, index: Index, lookups: Names): Option[Item] = fact match {
    case Fact.Symbol(name, _, Some(location)) => index.source(location.source).map(source =>
      Item("definition:" + location.source + ":" + location.range.fold(0)(_.firstLine) + ":" + name, conditions,
        Origin.Inference, lookups.candidate, fact, Some(unconfirmed("definition", source.file.blob))))
    case _ => None
  }

  /** Lines that use a changed or removed declaration by name. */
  private def _uses(conditions: Vector[String], blocks: Vector[Block], changed: Vector[FileChange], index: Index, lookups: Names): Named = {
    val present = for {
      block <- blocks
      d <- index.source(block.path).toVector.filter(_.scala).flatMap(_.scan.all)
      if d.lastLine >= block.firstLine && d.firstLine <= block.lastLine && !d.local && d.name.nonEmpty && !isTest(block.path)
      touched = (block.added ++ block.removed.map(_._1)).filter(d.contains)
      if touched.nonEmpty && (d.kind == DeclarationKind.Member && d.keyword != "extension" ||
        d.kind == DeclarationKind.Type && touched.exists(_ < _body(index, block.path, d)))
    } yield Definition(block.path, d)
    val names = present.map(d => d.path -> d.declaration.qualified).toSet
    val removed = changed.filter(c => c.path.endsWith(".scala") && !isTest(c.path)).flatMap(c => removedDeclarations(c, index.source(c.path)))
      .filterNot(d => names(d.path -> d.declaration.qualified))
    val declared = present ++ removed
    val results = declared.distinct.sortBy(d => (d.path, d.declaration.line, d.declaration.name)).map { target =>
      target.declaration.name -> lookups(LookupKey(candidateText, "uses:" + target.path + ":" + target.declaration.line + ":" + target.declaration.qualified)) {
        val (named, possible) = index.uses(target)
        def _outside_(uses: Vector[Use]): Vector[Fact] = {
          // Production code comes first, and each file once before a second line of it.
          uses.filterNot(u => _inside(blocks, u.path, u.line)).groupBy(_.path).toVector
            .sortBy((path, _) => (isTest(path), path)).flatMap((_, values) => values.zipWithIndex).sortBy(_._2).map(_._1)
            .flatMap(u => index.source(u.path).map(_.excerpt(u.line, u.line)))
        }
        val sure = _outside_(named)
        val open = _outside_(possible)
        val shown = if (sure.size + open.size <= _uses_per_name) open else Vector.empty
        Right(Found(sure ++ shown, open.size - shown.size))
      }
    }
    val items = results.collect { case (name, Right(found)) => found.facts.take(_uses_per_name).map(name -> _) }.flatten
      .groupBy(_._2).toVector.collect { case (fact @ Fact.Excerpt(Location(path, Some(range)), _), uses) =>
        val source = index.source(path)
        val holder = source.toVector.flatMap(s => around(s.scan.all, range.firstLine)).lastOption
        Item("use:" + path + ":" + range.firstLine, conditions, Origin.Inference, lookups.candidate, fact,
          Some(unconfirmed("use", source.fold("")(_.file.blob),
            (Vector("names" -> Json.fromValues(uses.map(_._1).distinct.sorted.map(Json.fromString))) ++
              holder.map(d => "inside" -> Json.fromString(d.qualified)))*)))
      }
    val more = results.collect { case (name, Right(found)) if found.facts.size > _uses_per_name =>
      name + " (" + (found.facts.size - _uses_per_name) + " more)" }
    val open = results.collect { case (name, Right(found)) if found.open > 0 => name + " (" + found.open + ")" }
    val refused = results.collect { case (_, Left(missing)) => missing.detail }
    val hidden = if (refused.nonEmpty) Vector.empty else declared.flatMap(d => index.unscanned(d.declaration.name)).distinct
    Named(items, Option.when(more.nonEmpty)("uses found by name and not listed: " + listed(more)).toVector ++
      Option.when(open.nonEmpty)("lines that name such a member, but not its type or its module: " + listed(open)) ++
      Option.when(hidden.nonEmpty)("uses may be missed in files that cannot be scanned: " + listed(hidden)) ++
      Option.when(refused.nonEmpty)(refused.size.toString + " uses not searched: " + refused.head))
  }

  /** The line where the members of a type start. */
  private def _body(index: Index, path: String, value: Declaration): Int = index.source(path).toVector.flatMap(_.scan.all)
    .filter(d => d.line > value.line && d.lastLine <= value.lastLine).map(_.firstLine).minOption.getOrElse(value.lastLine + 1)

  private def _owned(paths: Vector[String], path: String): Boolean =
    paths.exists(owned => path == owned || path.startsWith(owned.stripSuffix("/") + "/"))

  /** An unchanged owned file as path, blob and declarations. */
  private def _outlines(input: Input, changed: Vector[FileChange], index: Index): Vector[Item] = {
    // A renamed file or a file with another mode only still has unchanged text.
    val touched = changed.filter(_.hunks.nonEmpty).map(_.path).toSet
    index.sources.filter(s => _owned(input.ownedPaths, s.file.path) && !touched(s.file.path)).map { source =>
      Item("outline:" + source.file.path, input.conditions.map(_.identity), Origin.ToolFact, input.candidate,
        Fact.Symbol(source.file.path, LanguageText(source.language, outline(source)), Some(Location(source.file.path, None))),
        Some(confirmed("unchanged-owned-file", source.file.blob, "lines" -> Json.fromInt(source.lines.size))))
    }
  }

  /** One line for each declaration that is not local to another member. */
  def outline(source: Source): String = source.scan match {
    case Scan.Unparsable(reason) => "(" + reason + ")"
    case Scan.Parsed(declarations) =>
      val holders = declarations.filter(d => d.kind == DeclarationKind.Member || d.kind == DeclarationKind.Test && d.lastLine > d.line)
      val visible = declarations.filterNot(d => holders.exists(h => h != d && h.line < d.line && d.lastLine <= h.lastLine &&
        !(h.kind == DeclarationKind.Test && d.kind == DeclarationKind.Test)))
      visible.map(d => d.line.toString + " " + (if (d.kind == DeclarationKind.Test) d.name else d.signature)).mkString("\n")
  }

  private def _contracts(input: Input, index: Index): Contracts = {
    val named = for {
      condition <- input.conditions
      location <- condition.contracts
    } yield (condition.identity, location, index.source(location.source).filter(s =>
      location.range.forall(r => r.firstLine >= 1 && r.lastLine <= s.lines.size)))
    val items = named.collect { case (condition, location, Some(source)) => (condition, location, source) }
      .groupBy(_._2).toVector.map { (location, values) =>
        val source = values.head._3
        val range = location.range.getOrElse(Range(1, source.lines.size))
        Item("contract:" + location.source + ":" + range.firstLine + "-" + range.lastLine, values.map(_._1).distinct, Origin.ToolFact,
          input.candidate, source.excerpt(range.firstLine, range.lastLine), Some(confirmed("contract", source.file.blob)))
      }
    val unnamed = input.conditions.filter(_.contracts.isEmpty).map(c =>
      Gap(c.identity, None, GapReason.Unknown, "the condition names no contract text"))
    Contracts(items, unnamed ++ named.collect { case (condition, location, None) =>
      Gap(condition, None, GapReason.Absent, "contract text " + location.source + " is not in the candidate") })
  }

  private def _relation(item: Item): String = item.identity.takeWhile(_ != ':')

  private def _trace(collection: Collection): Vector[Trace] = collection.request.requirements.map { requirement =>
    val items = collection.items.filter(_.serves.contains(requirement.identity))
    val relations = items.map(_relation).distinct
    Trace(requirement.identity, relations.map(r => r -> items.filter(_relation(_) == r).map(_.identity)),
      collection.gaps.filter(_.requirement == requirement.identity))
  }
}
