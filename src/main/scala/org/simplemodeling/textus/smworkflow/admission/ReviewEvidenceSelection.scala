package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Collects what a review needs for each acceptance condition: the changed declarations, what they
  * use, who calls them, the contract text and the check results. It reads supplied text only.
  * @since   Dec. 25, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object ReviewEvidenceSelection {
  /** `contracts` name the sections of candidate documents that state this condition. `files` name
    * the sources that it is about as a whole. */
  final case class Condition(identity: String, description: String, contracts: Vector[Location] = Vector.empty,
    files: Vector[String] = Vector.empty)
  /** `basis` is the build that gave the verdict. Without it the verdict is not reused in another round. */
  final case class Check(identity: String, verdict: Verdict, reference: String, basis: Option[Basis] = None)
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
  private val _possible_uses = 6

  def select(input: Input, lookups: Names, index: Index): Either[Failure, Selection] =
    changes(input.diff).left.map(Failure.InvalidDiff(_)).flatMap { changed =>
      val conditions = input.conditions.map(_.identity)
      val requests = input.conditions.map(c => Requirement(c.identity, c.description, Vector(Role.Build, Role.Semantic), c.files))
      val request = Request(TaskKind.Review, input.candidate, requests)
      val material = _changed(input, changed, index)
      val definitions = _definitions(conditions, material.blocks, index, lookups)
      val uses = _uses(conditions, material.blocks, changed, index, lookups)
      val outlines = _outlines(input, changed, index)
      val contracts = _contracts(input, index)
      val checks = input.checks.map(c => Item("check:" + c.identity, conditions, Origin.ToolFact, input.candidate,
        Fact.Check(c.identity, c.verdict), Some(Extension("sm-workflow.selection", Json.obj(
          "relation" -> Json.fromString("check"), "output" -> Json.fromString(c.reference)))), c.basis))
      val build = if (checks.isEmpty) Answer.Unknown("no check result is bound to this candidate") else Answer.Complete(checks)
      val symbols = definitions.items ++ outlines
      collect(request, Vector(Role.Build -> build, Role.Semantic -> Answer.Complete(symbols)), material.items ++ uses.items ++ contracts.items)
        .left.map(Failure.Refused(_)).map { collection =>
          // Every condition can depend on these, because no fact assigns a change to one condition.
          val shared = for {
            condition <- conditions
            (lack, role) <- (material.gaps ++ uses.gaps).map(_ -> None) ++ definitions.gaps.map(_ -> Some(Role.Semantic))
          } yield lack.of(condition, role)
          val complete = withFiles(collection.copy(gaps = collection.gaps.filterNot(_absent_symbols(_, symbols)) ++ shared ++ contracts.gaps), index)
          Selection(complete, _trace(complete), lookups.events)
        }
    }

  private final case class Material(items: Vector[Item], blocks: Vector[Block], gaps: Vector[Lack])
  private final case class Named(items: Vector[Item], gaps: Vector[Lack])
  private final case class Contracts(items: Vector[Item], gaps: Vector[Gap])

  /** A change that uses no other definition of the candidate misses nothing. */
  private def _absent_symbols(gap: Gap, symbols: Vector[Item]): Boolean =
    gap.role.contains(Role.Semantic) && gap.reason == GapReason.Absent && symbols.isEmpty

  private def _changed(input: Input, changed: Vector[FileChange], index: Index): Material = {
    val conditions = input.conditions.map(_.identity)
    val results = changed.map { change =>
      index.source(change.path) match {
        case _ if change.kind == ChangeKind.Deleted => Material(removedFile(change, conditions, input.candidate).toVector, Vector.empty, Vector.empty)
        case _ if change.kind == ChangeKind.Opaque || change.hunks.isEmpty => Material(Vector.empty, Vector.empty, Vector.empty)
        case None => Material(Vector.empty, Vector.empty, Vector(Lack(GapReason.Unreadable, change.path + " has no candidate text")))
        case Some(source) =>
          val values = blocks(change, source)
          val beyond = values.filter(_.lastLine > source.lines.size)
          val gaps = (source.scan match {
            case Scan.Unparsable(reason) if source.scala => Vector(undivided(change.path, reason))
            case _ => Vector.empty
          }) ++ beyond.headOption.map(_ => Lack(GapReason.Unreadable, change.path + " is shorter than the diff says"))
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
    Named(items, _about("names with several definitions: ", ambiguous).toVector ++
      _about("names that the candidate defines, without a visible connection: ", apart) ++
      _refused(refused, "definitions") ++ unscanned("definitions", hidden))
  }

  /** A gap that concerns only the named declarations. */
  private def _about(what: String, names: Vector[String]): Option[Lack] =
    Option.when(names.nonEmpty)(Lack(GapReason.Partial, what + listed(names), Effect.Names(names.distinct)))
  private def _refused(details: Vector[String], what: String): Option[Lack] = details.headOption.map(first =>
    Lack(GapReason.Withheld, details.size.toString + " " + what + " not searched: " + first))

  private def _definition_item(conditions: Vector[String], fact: Fact, index: Index, lookups: Names): Option[Item] = fact match {
    case Fact.Symbol(name, _, Some(location)) => index.source(location.source).map(source =>
      Item("definition:" + location.source + ":" + location.range.fold(0)(_.firstLine) + ":" + name, conditions,
        Origin.Inference, lookups.candidate, fact, Some(unconfirmed("definition", source.file.blob))))
    case _ => None
  }

  /** Lines that use a changed or removed declaration by name. */
  private def _uses(conditions: Vector[String], blocks: Vector[Block], changed: Vector[FileChange], index: Index, lookups: Names): Named = {
    val old = changed.filter(_.path.endsWith(".scala")).map(c => c.path -> before(c, index.source(c.path))).toMap
    // Unchanged code cannot use a new name, unless the new member overrides an inherited one.
    def _new_(path: String, d: Declaration): Boolean = old.get(path).exists(o => o.scan.isInstanceOf[Scan.Parsed] &&
      !o.scan.all.exists(e => e.name == d.name && e.owners == d.owners) && !index.overrides(Definition(path, d)))
    val present = for {
      block <- blocks
      d <- index.source(block.path).toVector.filter(_.scala).flatMap(_.scan.all)
      if d.lastLine >= block.firstLine && d.firstLine <= block.lastLine && !d.local && d.name.nonEmpty && !_in_suite(index.source(block.path), d.owners) && !_new_(block.path, d)
      touched = (block.added ++ block.removed.map(_._1)).filter(d.contains)
      if touched.nonEmpty && (d.kind == DeclarationKind.Member && d.keyword != "extension" ||
        d.kind == DeclarationKind.Type && touched.exists(_ < _body(index, block.path, d)))
    } yield Definition(block.path, d)
    val names = present.map(d => d.path -> d.declaration.qualified).toSet
    val removed = changed.filter(_.path.endsWith(".scala")).flatMap { c =>
      val source = index.source(c.path)
      (removedDeclarations(c, source) ++ changedNames(c, source) ++ source.toVector.flatMap(s => addedNames(c, s) ++ adoptedMembers(c, s)).filter(index.overrides)).filterNot(d => _in_suite(source, d.declaration.owners) || _in_suite(old.get(c.path), d.declaration.owners))
    }.filterNot(d => names(d.path -> d.declaration.qualified))
    val declared = present ++ removed.distinctBy(d => d.path -> d.declaration.qualified)
    val results = declared.distinct.sortBy(d => (d.path, d.declaration.line, d.declaration.name)).map { target =>
      target -> lookups(LookupKey(candidateText, "uses:" + target.path + ":" + target.declaration.line + ":" + target.declaration.qualified)) {
        val (named, possible) = index.uses(target)
        def _outside_(uses: Vector[Use]): Vector[Fact] = {
          // Production code comes first, and each file once before a second line of it.
          uses.filterNot(u => _inside(blocks, u.path, u.line)).groupBy(_.path).toVector
            .sortBy((path, _) => (isTest(path), path)).flatMap((_, values) => values.zipWithIndex).sortBy(_._2).map(_._1)
            .flatMap(u => index.source(u.path).map(_.excerpt(u.line, u.line)))
        }
        val sure = _outside_(named)
        val open = _outside_(possible)
        val shown = if (sure.size + open.size <= _possible_uses) open else Vector.empty
        Right(Found(sure ++ shown, open.size - shown.size, open.drop(shown.size)))
      }
    }
    // A condition can also name the owner or the file of the member.
    def _about_(targets: Vector[Definition]): Vector[(String, Json)] = Vector(
      "names" -> Json.fromValues(targets.map(_.declaration.name).distinct.sorted.map(Json.fromString)),
      "of" -> Json.fromValues(targets.flatMap(t => t.path +: t.declaration.owners.lastOption.toVector).distinct.sorted.map(Json.fromString)))
    val items = results.collect { case (target, Right(found)) => found.facts.map(target -> _) }.flatten
      .groupBy(_._2).toVector.collect { case (fact @ Fact.Excerpt(Location(path, Some(range)), _), uses) =>
        val source = index.source(path)
        val holder = source.toVector.flatMap(s => around(s.scan.all, range.firstLine)).lastOption
        Item("use:" + path + ":" + range.firstLine, conditions, Origin.Inference, lookups.candidate, fact,
          Some(unconfirmed("use", source.fold("")(_.file.blob),
            (_about_(uses.map(_._1)) ++ holder.map(d => "inside" -> Json.fromString(d.qualified)))*)))
      }
    // Lines whose owner is not known are often numerous, so they are listed by member and not by file.
    val possible = for {
      case (target, Right(found)) <- results
      case fact @ Fact.Excerpt(Location(path, Some(range)), _) <- found.possible
    } yield Item("possible:" + target.path + ":" + target.declaration.line + ":" + target.declaration.name + ":" + path + ":" + range.firstLine,
      conditions, Origin.Inference, lookups.candidate, fact, Some(unconfirmed("possible", index.source(path).fold("")(_.file.blob), (_about_(Vector(target)) :+
        ("group" -> Json.fromString(target.declaration.qualified + " in " + target.path)))*)))
    val loose = _loose_uses(conditions, blocks, changed, index, lookups)
    val open = results.collect { case (target, Right(found)) if found.open > 0 => target.declaration.name + " (" + found.open + ")" }
    val refused = results.collect { case (_, Left(missing)) => missing.detail }
    val hidden = if (refused.nonEmpty) Vector.empty else declared.flatMap(d => index.unscanned(d.declaration.name)).distinct
    Named(items ++ possible.distinctBy(_.identity) ++ loose.items, loose.gaps ++ Option.when(open.nonEmpty)(
      Lack(GapReason.Partial, "lines that name such a member, but not its type or its module: " + listed(open), Effect.Note)).toVector ++
      unscanned("uses", hidden) ++ _refused(refused, "uses"))
  }

  /** Lines that contain a name of a changed source whose declarations are not known. No declaration tells which
    * member changed or whom a line means, so every name of the source and of its removed lines counts. */
  private def _loose_uses(conditions: Vector[String], blocks: Vector[Block], changed: Vector[FileChange], index: Index, lookups: Names): Named = {
    val results = for {
      change <- changed.filter(c => c.path.endsWith(".scala") && c.hunks.nonEmpty)
      source <- index.source(change.path).toVector
      if source.scan.isInstanceOf[Scan.Unparsable]
    } yield {
      val texts = source.readable ++ change.hunks.flatMap(_.removed.map(_._2))
      val names = namesDeclared(texts)
      val lines = index.mentions(names, change.path).filterNot((u, _) => _inside(blocks, u.path, u.line))
      (change.path -> (change.path +: typesDeclared(texts).toVector.sorted), lines.map((u, found) => (u, found.toVector.sorted)), lookups(LookupKey(candidateText, "uses:" + change.path))(
        Right(Found(Vector.empty, lines.size))))
    }
    val items = results.collect { case ((path, of), lines, Right(_)) => lines.flatMap((use, names) => index.source(use.path).map { source =>
      Item("possible:" + path + ":" + use.path + ":" + use.line, conditions, Origin.Inference, lookups.candidate, source.excerpt(use.line, use.line),
        Some(unconfirmed("possible", source.file.blob, "names" -> Json.fromValues(names.map(Json.fromString)),
          "of" -> Json.fromValues(of.map(Json.fromString)), "group" -> Json.fromString("a name of " + path))))
    }) }.flatten
    val unreadable = if (results.isEmpty) Vector.empty else index.unreadable.filterNot(p => changed.exists(_.path == p))
    Named(items, _refused(results.collect { case (_, _, Left(missing)) => missing.detail }, "uses").toVector ++
      Option.when(items.nonEmpty)(Lack(GapReason.Partial, "lines that contain a name of a changed file without known declarations: " +
        listed(results.map(_._1._1)), Effect.Note)) ++ unscanned("uses", unreadable))
  }

  /** Whether the owner is a class that holds tests. Other files do not use its members. */
  private def _in_suite(source: Option[Source], owners: Vector[String]): Boolean = source.exists(s => isTest(s.file.path) &&
    s.scan.all.exists(d => d.kind == DeclarationKind.Test && owners.nonEmpty && d.owners.startsWith(owners) && !s.namespace.startsWith(owners)))

  /** The line where the members of a type start. */
  private def _body(index: Index, path: String, value: Declaration): Int = index.source(path).toVector.flatMap(_.scan.all)
    .filter(d => d.line > value.line && d.lastLine <= value.lastLine).map(_.firstLine).minOption.getOrElse(value.lastLine + 1)

  private def _owned(paths: Vector[String], path: String): Boolean =
    paths.exists(owned => path == owned || path.startsWith(owned.stripSuffix("/") + "/"))

  /** An unchanged owned file, or what a changed file also declares, as path, blob and declarations. The line
    * numbers let a reviewer request any other text. */
  private def _outlines(input: Input, changed: Vector[FileChange], index: Index): Vector[Item] = {
    // A renamed file or a file with another mode only still has unchanged text.
    val touched = changed.filter(c => c.hunks.nonEmpty && c.kind != ChangeKind.Added).map(_.path).toSet
    val added = changed.filter(c => c.hunks.nonEmpty && c.kind == ChangeKind.Added).map(_.path).toSet
    index.sources.filter(s => (_owned(input.ownedPaths, s.file.path) || touched(s.file.path)) && !added(s.file.path)).map { source =>
      Item("outline:" + source.file.path, input.conditions.map(_.identity), Origin.Inference, input.candidate,
        Fact.Symbol(source.file.path, LanguageText(source.language, outline(source)), Some(Location(source.file.path, None))),
        Some(confirmed(if (touched(source.file.path)) "changed-file" else "unchanged-owned-file", source.file.blob, "lines" -> Json.fromInt(source.lines.size))))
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
      Gap(c.identity, None, GapReason.Unknown, "the condition names no contract text", Effect.Note))
    Contracts(items, unnamed ++ named.collect { case (condition, location, None) =>
      Gap(condition, None, GapReason.Absent, "contract text " + location.source + " is not in the candidate") })
  }

  /** The first input of one review with what a follow-up needs. */
  final case class Prepared(first: GoalPhaseBoundedContext.FirstInput, request: GoalPhaseBoundedContext.FirstRequest)

  private val _limits = LookupLimits(20000, 60000)

  /** Selects the evidence once for one candidate. Each budget then reduces the same selection. */
  def request(input: Input, index: Index): Either[String, GoalPhaseBoundedContext.FirstRequest] = for {
    changed <- changes(input.diff)
    lookups = new Lookups[Found](input.candidate, _limits, () => System.nanoTime / 1000000)
    selection <- select(input, lookups, index).left.map(_.toString)
  } yield GoalPhaseBoundedContext.FirstRequest(selection.collection, changed, index, "")

  /** `instructions` is everything else that the request sends. */
  def prepare(request: GoalPhaseBoundedContext.FirstRequest, instructions: String,
    budget: GoalPhaseBoundedContext.Budget): Either[GoalPhaseBoundedContext.Unfit, Prepared] = {
    val complete = request.copy(instructions = instructions)
    GoalPhaseBoundedContext.prepareFirst(complete, budget).map(Prepared(_, complete))
  }

  private def _relation(item: Item): String = item.identity.takeWhile(_ != ':')

  private def _trace(collection: Collection): Vector[Trace] = collection.request.requirements.map { requirement =>
    val items = collection.items.filter(_.serves.contains(requirement.identity))
    val relations = items.map(_relation).distinct
    Trace(requirement.identity, relations.map(r => r -> items.filter(_relation(_) == r).map(_.identity)),
      collection.gaps.filter(_.requirement == requirement.identity))
  }
}
