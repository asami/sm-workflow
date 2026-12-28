package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import IncrementalSbtFailureDiagnosis as D
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Collects what a repair needs for each failed test: the assertion, the test body, the fixtures it
  * names, the declarations under test and the related changes. Complete logs stay outside.
  * @since   Dec. 25, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object FailedTestEvidence {
  /** An earlier repair of this check that did not succeed. */
  final case class EarlierFix(identity: String, summary: String, paths: Vector[String])
  /** `log` refers to the complete output. `earlier` starts with the oldest repair. */
  final case class Input(candidate: Candidate, check: String, log: String, failures: Vector[D.FailedTest],
    diff: String, earlier: Vector[EarlierFix], basis: Option[Basis] = None)
  final case class Selection(collection: Collection, events: Vector[LookupEvent])
  enum Failure {
    case NoFailedTest
    case InvalidDiff(reason: String)
    case Refused(refusal: Refusal)
  }

  private val _fixture_depth = 2
  private val _not_searched = "definitions not searched"
  private val _definitions_per_name = 2
  /** An abstract member of a test file and its implementations there. */
  private val _definitions_in_file = 4
  /** A longer declaration under test that did not change is given by its signature. */
  private val _long_member = 120

  def select(input: Input, lookups: Names, index: Index): Either[Failure, Selection] =
    if (input.failures.isEmpty) Left(Failure.NoFailedTest)
    else changes(input.diff).left.map(Failure.InvalidDiff(_)).flatMap { changed =>
      val changedblocks = changed.filter(c => c.kind != ChangeKind.Deleted && c.kind != ChangeKind.Opaque)
        .flatMap(c => index.source(c.path).toVector.flatMap(blocks(c, _)))
      // A test that is reported twice is one requirement.
      val failures = input.failures.groupBy(f => (f.suite, f.test)).toVector.sortBy(_._1).zipWithIndex
        .map { case ((_, values), i) => ("failed-test-" + (i + 1)) -> values }
      val results = failures.map((identity, values) => _one(input, identity, values.distinct, changedblocks, lookups, index))
      val request = Request(TaskKind.FailedTest, input.candidate, failures.map((identity, values) =>
        Requirement(identity, "Correct the failed test " + values.head.test + " of " + values.head.suite, Vector(Role.Build, Role.Semantic))))
      val items = _within_tests(_join(results.flatMap(_.items)))
      val symbols = items.filter(_.fact.role.contains(Role.Semantic))
      val rest = _unnamed(changedblocks, results.flatMap(_.pieces))
      // The header of a type that a test names is a part of what failed. Its members are named on their own.
      val types = results.flatMap(_.pieces).filter(_.declaration.kind == DeclarationKind.Type)
      val headers = changedblocks.filter(b => types.exists(t => _overlaps(t, b) && _header(t, b)))
      val others = ((rest.map(_._1) ++ headers).distinct.flatMap(b => _change_item(input, failures.map(_._1), b, index, headers.contains(b))) ++
        changed.flatMap(removedFile(_, failures.map(_._1), input.candidate))).filterNot(i => items.exists(_.identity == i.identity))
      collect(request, Vector(Role.Build -> Answer.Complete(items.filter(_.fact.role.contains(Role.Build))),
        Role.Semantic -> Answer.Complete(symbols)), items.filter(_.fact.role.isEmpty) ++ others).left.map(Failure.Refused(_)).map { collection =>
          // Excerpts already show the declarations, so a missing signature is no gap by itself.
          val gaps = collection.gaps.filterNot(g => g.role.contains(Role.Semantic) && g.reason == GapReason.Absent)
          Selection(withFiles(collection.copy(gaps = gaps ++ results.flatMap(_.gaps) ++ _unnamed_gaps(rest.flatMap(_._2).distinct, failures.map(_._1)) ++
            _deleted(changed, failures.map(_._1))), index), lookups.events)
        }
    }

  /** The evidence of the failed tests of one check, or the reason for the ordinary input. Evidence that cannot
    * decide the failure is not used, because the ordinary input holds the complete files. */
  def prepare(input: Input, sources: Either[String, Index], owned: Set[String], request: String,
    limit: Int): Either[Json, GoalPhaseBoundedContext.RepairEvidence] = (for {
    index <- sources
    lookups = new Lookups[Found](input.candidate, LookupLimits(20000, 60000), () => System.nanoTime / 1000000)
    selection <- select(input, lookups, index).left.map(failure => "evidence-refused: " + failure)
    changed <- changes(input.diff)
    first = GoalPhaseBoundedContext.FirstRequest(selection.collection, changed, index, request)
    prepared <- GoalPhaseBoundedContext.prepareRepair(first, limit).left.map(_.reason)
    _ <- Either.cond(GoalPhaseBoundedContext.decidable(prepared), (), "evidence-insufficient")
    evidence = GoalPhaseBoundedContext.repairEvidence(prepared, first, owned, "failed-test")
    _ <- Either.cond(evidence.ranges.nonEmpty, (), "no-repairable-source")
  } yield evidence).left.map(GoalPhaseBoundedContext.noDecision("failed-test", _))

  private final case class Part(items: Vector[Item], gaps: Vector[Gap], pieces: Vector[Piece])
  private final case class Piece(source: Source, declaration: Declaration) {
    def key: (String, Int) = (source.file.path, declaration.firstLine)
    def names: Vector[Reference] = source.free((declaration.line to declaration.lastLine).toVector, declaration.line, declaration.lastLine)
  }

  private def _deleted(changed: Vector[FileChange], requirements: Vector[String]): Vector[Gap] = {
    val values = omissions(changed).map(_.detail)
    if (values.isEmpty) Vector.empty
    else requirements.map(Gap(_, None, GapReason.Partial, "changes without an excerpt: " + listed(values), Effect.Note))
  }

  private def _overlaps(piece: Piece, block: Block): Boolean = piece.source.file.path == block.path &&
    piece.declaration.firstLine <= block.lastLine && block.firstLine <= piece.declaration.lastLine

  /** A failed test can still depend on changes that no text connects with it. The first gap lists them. */
  private def _unnamed(changed: Vector[Block], pieces: Vector[Piece]): Vector[(Block, Vector[String])] = {
    // A type is given by its signature only, so it shows no changed line of its members.
    val shown = pieces.filter(_.declaration.kind != DeclarationKind.Type)
    changed.map { b =>
      val file = b.path.substring(b.path.lastIndexOf('/') + 1)
      val lines = (b.added ++ b.removed.map(_._1)).distinct.sorted.filterNot(n =>
        shown.exists(p => p.source.file.path == b.path && p.declaration.contains(n)))
      b -> lines.map(n => b.declarations.find(_.contains(n)).fold(file + ":" + b.firstLine)(d => file + ":" + d.line + " " + d.name)).distinct
    }.filter(_._2.nonEmpty)
  }

  /** Whether a changed line belongs to the type itself and to none of its members. */
  private def _header(piece: Piece, block: Block): Boolean = (block.added ++ block.removed.map(_._1)).exists(n => piece.declaration.contains(n) &&
    !around(piece.source.scan.all, n).exists(d => d != piece.declaration && piece.declaration.firstLine <= d.firstLine && d.lastLine <= piece.declaration.lastLine))

  /** The excerpt of such a change, so that it can be requested. A related one is always sent. */
  private def _change_item(input: Input, requirements: Vector[String], block: Block, index: Index, related: Boolean): Option[Item] = index.source(block.path)
    .filter(_.lines.size >= block.lastLine).map(source => Item("change:" + block.path + ":" + block.firstLine, requirements, Origin.ToolFact,
      input.candidate, source.excerpt(block.firstLine, block.lastLine), Some(confirmed("change", source.file.blob,
        (Vector("added" -> Json.fromString(compact(block.added)),
          "removed" -> Json.fromValues(block.removed.map((line, text) => Json.arr(Json.fromInt(line), Json.fromString(text)))),
          "declarations" -> Json.fromValues(block.declarations.map(d => Json.fromString(d.qualified)))) ++
          block.enclosing.map(d => "inside" -> Json.fromString(d.signature)) ++ Option.when(related)("related" -> Json.True))*))))

  private def _unnamed_gaps(names: Vector[String], requirements: Vector[String]): Vector[Gap] =
    if (names.isEmpty) Vector.empty
    else requirements.zipWithIndex.map((r, i) => Gap(r, None, GapReason.Partial, names.size.toString +
      " changed declarations that no failed test names" + (if (i == 0) ": " + listed(names) else ", named for " + requirements.head), Effect.Note))

  /** The same excerpt can serve several failed tests. */
  private def _join(items: Vector[Item]): Vector[Item] = items.groupBy(_.identity).toVector.sortBy(_._1)
    .map((_, same) => same.head.copy(serves = same.flatMap(_.serves).distinct))

  /** A test body of one failure can be a helper of another one. Its text and its changed lines are then supplied once. */
  private def _within_tests(items: Vector[Item]): Vector[Item] = {
    def _place_(item: Item, relation: String): Option[(String, Range)] = item.fact match {
      case Fact.Excerpt(Location(path, Some(range)), _) if item.identity.startsWith(relation + ":") => Some(path -> range)
      case _ => None
    }
    val tests = items.flatMap(i => _place_(i, "test").map(i -> _))
    val holders = items.flatMap(i => _place_(i, "fixture").flatMap((path, range) => tests.collectFirst {
      case (test, (`path`, outer)) if outer.firstLine <= range.firstLine && range.lastLine <= outer.lastLine &&
        (test.origin == Origin.ToolFact || test.origin == i.origin) => i -> test.identity
    }))
    val covered = holders.map(_._1.identity).toSet
    items.filterNot(i => covered(i.identity)).map(i =>
      i.copy(serves = (i.serves ++ holders.filter(_._2 == i.identity).flatMap(_._1.serves)).distinct))
  }

  private def _one(input: Input, identity: String, failures: Vector[D.FailedTest], changed: Vector[Block],
    lookups: Names, index: Index): Part = {
    val paths = index.sources.map(_.file.path)
    val located = failures.map(f => f -> D.locate(f, paths))
    def _gap_(reason: GapReason, detail: String, effect: Effect = Effect.Blocks): Gap = Gap(identity, None, reason, detail, effect)
    val facts = located.zipWithIndex.map { case ((failure, place), i) =>
      Item("failure:" + identity + ":" + (i + 1), Vector(identity), Origin.ToolFact, input.candidate,
        Fact.TestFailure(input.check, failure.suite, failure.test, place.collect {
          case (site, D.SourceResolution.Found(path)) => Location(path, Some(Range(site.line, site.line))) },
          if (failure.message.trim.isEmpty) "no message was reported" else failure.message,
          failure.assertion.map(_.expected), failure.assertion.map(_.actual)),
        Some(Extension("sm-workflow.selection", Json.obj("log" -> Json.fromString(input.log),
          "calls" -> Json.fromValues(failure.calls.filter(c => D.resolveSource(c.file, c.owner, paths) != D.SourceResolution.Absent)
            .map(c => Json.fromString(c.file + ":" + c.line)).distinct.take(12)),
          "earlierRepairs" -> Json.fromValues(input.earlier.map(e => Json.obj("identity" -> Json.fromString(e.identity),
            "summary" -> Json.fromString(e.summary), "paths" -> Json.fromValues(e.paths.map(Json.fromString)))))))), input.basis)
    }
    val sites = located.flatMap {
      case (_, Some((site, D.SourceResolution.Found(path)))) => index.source(path).map(_ -> site.line)
      case _ => None
    }
    val unclear = located.flatMap {
      case (_, Some((site, D.SourceResolution.Ambiguous(values)))) =>
        Some((GapReason.Ambiguous, site.file + ":" + site.line + " can be " + values.mkString(" or ")))
      case (_, Some((site, D.SourceResolution.Unconfirmed(path)))) =>
        Some((GapReason.Unknown, site.file + ":" + site.line + " may not be " + path))
      case (_, None | Some((_, D.SourceResolution.Absent))) => Some((GapReason.Unknown, "the output names no line of the candidate"))
      case _ => None
    }
    val found = _bodies(failures.head, sites, index)
    val bodies = found.pieces
    val several = Option.when(!found.sure)(_gap_(GapReason.Ambiguous, "the name of the test fits several places: " +
      listed(bodies.map(p => p.source.file.path + ":" + p.declaration.line)))).toVector
    val unparsable = (sites.map(_._1) ++ _suite(failures.head, index).map(_.source)).distinct.flatMap(s => s.scan match {
      case Scan.Unparsable(reason) => Some(undivided(s.file.path, reason).of(identity))
      case _ => None
    })
    val nobody = Option.when(bodies.isEmpty && unparsable.isEmpty)(_gap_(GapReason.Absent, "the body of the test was not found")).toVector
    val called = failures.flatMap(_.calls).flatMap(c => D.resolveSource(c.file, c.owner, paths) match {
      case D.SourceResolution.Found(path) => index.source(path).flatMap(s => _holder(s, c.line).map(Piece(s, _)))
      case _ => None
    }).filterNot(p => bodies.exists(_.key == p.key)).distinctBy(_.key)
    val reached = _reach(bodies ++ called.filter(p => isTest(p.source.file.path)), changed, index, lookups)
    val fixtures = (called.filter(p => isTest(p.source.file.path)) ++ reached.fixtures).distinctBy(_.key)
      .filterNot(p => bodies.exists(b => _covers(b, p)))
    val subjects = (called.filterNot(p => isTest(p.source.file.path)) ++ reached.subjects).distinctBy(_.key)
    val related = changed.filter(b => (bodies ++ fixtures ++ subjects).exists(_overlaps(_, b)))
    def _excerpt_(relation: String, piece: Piece, sure: Boolean): Item = {
      val d = piece.declaration
      val here = related.filter(b => b.path == piece.source.file.path)
      val added = here.flatMap(_.added).filter(d.contains)
      val removed = here.flatMap(_.removed).filter((n, _) => d.contains(n))
      val more = Vector("declaration" -> Json.fromString(d.qualified)) ++
        Option.when(added.nonEmpty)("added" -> Json.fromString(compact(added))) ++
        Option.when(removed.nonEmpty)("removed" -> Json.fromValues(removed.map((n, text) => Json.arr(Json.fromInt(n), Json.fromString(text)))))
      Item(relation + ":" + piece.source.file.path + ":" + d.firstLine, Vector(identity),
        if (sure) Origin.ToolFact else Origin.Inference, input.candidate, piece.source.excerpt(d.firstLine, d.lastLine),
        Some(if (sure) confirmed(relation, piece.source.file.blob, more*) else unconfirmed(relation, piece.source.file.blob, more*)))
    }
    val confirmedkeys = called.map(_.key).toSet
    val under = subjects.map { piece =>
      val d = piece.declaration
      val touched = related.exists(b => b.path == piece.source.file.path && (b.added ++ b.removed.map(_._1)).exists(d.contains))
      if (d.kind == DeclarationKind.Member && (touched || confirmedkeys(piece.key) ||
        reached.direct(piece.key) && d.lastLine - d.firstLine < _long_member))
        _excerpt_("subject", piece, confirmedkeys(piece.key))
      else Item("signature:" + piece.source.file.path + ":" + d.line, Vector(identity), Origin.Inference, input.candidate,
        Fact.Symbol(if (d.name.trim.isEmpty) d.keyword else d.name.trim, LanguageText("scala", d.signature),
          Some(Location(piece.source.file.path, Some(Range(d.line, d.lastLine))))),
        Some(unconfirmed("signature", piece.source.file.blob)))
    }
    Part(facts ++ bodies.map(_excerpt_("test", _, found.sure)) ++ fixtures.map(p => _excerpt_("fixture", p, confirmedkeys(p.key))) ++ under,
      // The place in the output matters only when it alone leads to the body.
      unclear.map((reason, detail) => _gap_(reason, detail, if (bodies.nonEmpty && found.sure) Effect.Note else Effect.Blocks)) ++
        unparsable ++ nobody ++ several ++ _grouped(reached.gaps).map(detail =>
          _gap_(GapReason.Partial, detail, if (detail.startsWith(_not_searched)) Effect.Blocks else Effect.Note)) ++
        unscanned("names", reached.hidden).map(_.of(identity)),
      bodies ++ fixtures ++ subjects)
  }

  /** Details with the same reason become one text. */
  private def _grouped(details: Vector[String]): Vector[String] = details.map { detail =>
    val at = detail.indexOf(": ")
    (detail.take(at), detail.drop(at + 2))
  }.groupBy(_._1).toVector.sortBy(_._1).map((reason, values) => reason + ": " + listed(values.map(_._2)))

  private def _covers(outer: Piece, inner: Piece): Boolean = outer.source.file.path == inner.source.file.path &&
    outer.declaration.firstLine <= inner.declaration.firstLine && inner.declaration.lastLine <= outer.declaration.lastLine

  /** The outermost member or the innermost test that holds a line. */
  private def _holder(source: Source, line: Int): Option[Declaration] = {
    val chain = around(source.scan.all, line)
    chain.filter(_.kind == DeclarationKind.Test).lastOption.orElse(chain.find(_.kind == DeclarationKind.Member))
  }

  private def _suite(failure: D.FailedTest, index: Index): Vector[Piece] = for {
    source <- index.sources
    if source.scala && isTest(source.file.path) && source.words(failure.suite.split('.').last)
    d <- source.scan.all
    if d.kind == DeclarationKind.Type && (d.qualified == failure.suite || !failure.suite.contains(".") && d.name == failure.suite)
  } yield Piece(source, d)

  /** The test by its name in the suite, or by the failing line when the name is computed or shared. */
  private def _bodies(failure: D.FailedTest, sites: Vector[(Source, Int)], index: Index): Bodies = {
    def _words_(text: String): String = text.replaceAll("\\s+", " ").trim
    val named = _suite(failure, index).flatMap { suite =>
      suite.source.scan.all.filter(d => d.kind == DeclarationKind.Test && suite.declaration.contains(d.line)).filter { d =>
        val path = d.owners.drop(suite.declaration.owners.size + 1) :+ d.name
        // ScalaTest joins the titles. A console entry can lack the outer ones.
        val full = _words_(path.mkString(" "))
        full == _words_(failure.test) || _words_(failure.test).nonEmpty && full.endsWith(" " + _words_(failure.test))
      }.map(Piece(suite.source, _))
    }
    val leaves = named.filterNot(p => named.exists(q => q != p && _covers(p, q)))
    val exact = leaves.filter(p => sites.exists((source, line) => source.file.path == p.source.file.path && p.declaration.contains(line)))
    if (exact.nonEmpty) Bodies(exact, exact.size == 1)
    else if (leaves.nonEmpty) Bodies(leaves, leaves.size == 1)
    else Bodies(sites.flatMap((source, line) => _holder(source, line).map(Piece(source, _))).distinctBy(_.key), true)
  }
  /** `sure` is false when the output does not decide between several tests of one name. */
  private final case class Bodies(pieces: Vector[Piece], sure: Boolean)

  /** `direct` holds the declarations that the test itself names. */
  private final case class Reached(fixtures: Vector[Piece], subjects: Vector[Piece], gaps: Vector[String],
    direct: Set[(String, Int)], hidden: Vector[String] = Vector.empty)

  /** Follows names from the test through its fixtures to the production declarations. */
  private def _reach(bodies: Vector[Piece], changed: Vector[Block], index: Index, lookups: Names): Reached = {
    // Another step would find a declaration that is not collected yet, or cannot be searched.
    def _leads_on_(piece: Piece, saved: Reached): Boolean = {
      val pieces = bodies ++ saved.fixtures ++ saved.subjects
      piece.names.iterator.map(search(piece.source, _, lookups, index)).exists {
        case Left(_) => true
        case Right(Matched.Named(values)) => values.flatMap(d => index.source(d.path).map(Piece(_, d.declaration)))
          .exists(p => !pieces.exists(q => q.key == p.key || _covers(q, p)))
        case Right(Matched.Possible(_)) => true
        case _ => false
      }
    }
    @annotation.tailrec
    def _go_(front: Vector[Piece], depth: Int, saved: Reached): Reached =
      if (front.isEmpty) saved
      else if (depth == 0)
        saved.copy(gaps = saved.gaps ++ front.filter(_leads_on_(_, saved)).map("fixture not followed further: " + _.declaration.name).distinct)
      else {
        val found = front.map(p => _named(p, changed, index, lookups))
        val seen = (bodies ++ saved.fixtures ++ saved.subjects).map(_.key).toSet
        val fresh = found.flatMap(_._1).distinctBy(_.key).filterNot(p => seen(p.key) || bodies.exists(_covers(_, p)))
        val (tests, subjects) = fresh.partition(p => isTest(p.source.file.path))
        // A type is given by the members that are named, so only members are followed.
        _go_(tests.filter(_.declaration.kind == DeclarationKind.Member), depth - 1,
          Reached(saved.fixtures ++ tests.filter(_.declaration.kind == DeclarationKind.Member),
            saved.subjects ++ subjects, (saved.gaps ++ found.flatMap(_._2)).distinct,
            if (depth == _fixture_depth) subjects.map(_.key).toSet else saved.direct, (saved.hidden ++ found.flatMap(_._3)).distinct))
      }
    _go_(bodies, _fixture_depth, Reached(Vector.empty, Vector.empty, Vector.empty, Set.empty))
  }

  private def _named(piece: Piece, changed: Vector[Block], index: Index, lookups: Names): (Vector[Piece], Vector[String], Vector[String]) = {
    val names = piece.names
    val results = names.map { reference =>
      // Of several definitions with one name, a changed one is the likely cause.
      def _touched_(d: Definition): Boolean = changed.exists(b => b.path == d.path && (b.added ++ b.removed.map(_._1)).exists(d.declaration.contains))
      // The members of the same test file are the closest ones. The gap stays, because the text does not decide.
      def _several_(values: Vector[Definition]): (Vector[Definition], Option[String]) = {
        val own = values.filter(d => d.path == piece.source.file.path && d.declaration.kind == DeclarationKind.Member)
        (if (own.size <= _definitions_in_file) own else Vector.empty) -> Some("name with several definitions: " + reference.name)
      }
      search(piece.source, reference, lookups, index) match {
        case Left(missing) => Vector.empty -> Some(_not_searched + ": " + missing.detail)
        case Right(Matched.Unconnected) => Vector.empty -> Some("name that the candidate defines, without a visible connection: " + reference.text)
        case Right(Matched.Nothing) => Vector.empty -> None
        case Right(Matched.Named(values)) => if (values.size <= _definitions_per_name) values -> None else _several_(values)
        case Right(Matched.Possible(values)) =>
          val known = if (values.size > 1 && values.exists(_touched_)) values.filter(_touched_) else values
          if (known.size == 1) known -> None else _several_(known)
      }
    }
    val reasons = results.flatMap(_._2)
    val pieces = results.flatMap(_._1).distinct
      .flatMap(d => index.source(d.path).map(Piece(_, d.declaration)))
    val refused = reasons.exists(_.startsWith(_not_searched))
    val hidden = if (refused) Vector.empty else names.flatMap(n => index.unscanned(n.name)).distinct
    (pieces, reasons.distinct, hidden)
  }
}
