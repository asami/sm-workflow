package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Json, parser}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.datastore.{ComponentRecordStorage, DataStore}
import org.goldenport.record.Record
import GoalPhaseBoundedContext.{Budget, FirstInput, FirstRequest}
import ReviewEvidenceSelection.Prepared
import WorkflowEvidenceForm.*
import WorkflowEvidenceSelection.*

/** Divides one review that is larger than its route into groups, and builds the one review that joins their
  * results. It decides what is sent and what the results allow, and keeps the result of each group. It sends nothing.
  * @since   Dec. 28, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowEvidenceSplit {
  /** More groups than this cost more than the review is worth. */
  val maximumGroups = 12
  /** Room in the joining review for the result of one group. */
  val resultBytes = 12000

  final case class Site(group: Int, path: String, line: Int) {
    def json: Json = Json.obj("group" -> group.asJson, "path" -> path.asJson, "line" -> line.asJson)
  }

  /** One possible connection between two groups at the given source lines. */
  final case class Link(name: String, qualifiedName: String, declaration: Site, use: Site) {
    def json: Json = Json.obj("name" -> name.asJson, "qualifiedName" -> qualifiedName.asJson,
      "declaration" -> declaration.json, "use" -> use.json)
    def identity: String = "link:" + GoalPhaseApiReview.diffDigest(json.noSpaces)
  }

  /** The unsent connection locations are kept even when several excerpts share a manifest entry. */
  def linkLocations(items: Vector[Item]): Vector[Json] = {
    val found = for {
      item <- items
      link <- item.extension.flatMap(_.value.hcursor.downField("link").focus)
      site <- link.hcursor.downField("use").focus
      line <- site.hcursor.get[Int]("line").toOption
    } yield (link.mapObject(_.remove("use")), site.mapObject(_.remove("line"))) -> line
    found.groupMap(_._1)(_._2).toVector.sortBy { case ((link, site), _) => (link.noSpaces, site.noSpaces) }
      .map { case ((link, site), lines) =>
        link.mapObject(_.add("use", site.mapObject(_.add("lines", compact(lines).asJson))))
      }
  }
  /** `changes` are the parts of the diff that only this group shows. */
  final case class Group(ordinal: Int, changes: Vector[String], paths: Vector[String], prepared: Prepared)
  /** Tokens of all rounds. `planned` counts every first round and the joining review. `maximum` also counts one
    * follow-up and one correction for each of them. `single` is what the undivided input would need. */
  final case class Estimate(rounds: Int, planned: Long, maximum: Long, single: Long)
  final case class Split(groups: Vector[Group], links: Vector[Link], wholeBytes: Int, estimate: Estimate)

  enum Refusal(val reason: String) {
    case Fits extends Refusal("the-input-fits-without-a-split")
    case Undivided(part: String) extends Refusal("a-part-of-the-change-cannot-be-divided")
    case NoRoom(bytes: Int, room: Int) extends Refusal("the-shared-part-leaves-no-room")
    case TooManyGroups(groups: Int) extends Refusal("the-split-needs-too-many-groups")
    case Undecidable(group: Int, conditions: Vector[String]) extends Refusal("a-group-cannot-decide-a-condition")
    /** Some changed lines are in no group. */
    case Uncovered(paths: Vector[String]) extends Refusal("the-groups-do-not-cover-the-change")
    case OverBudget(estimate: Estimate, limit: Long) extends Refusal("the-estimate-exceeds-the-token-budget")
    case Unfit(cause: String) extends Refusal("a-group-input-cannot-be-built")
  }

  /** What a group review returned. `complete` tells that it was admitted for this candidate and this input. */
  final case class Result(ordinal: Int, complete: Boolean, outcome: String, summary: String, findings: Vector[String],
    conditions: Vector[(String, String, String)]) {
    /** The conditions that this group does not call satisfied, whatever its verdict is. */
    def open: Vector[String] = conditions.collect { case (identity, status, _) if status != "satisfied" => identity }
    /** Only such a result allows an accepting verdict of the joining review. */
    def accepts: Boolean = complete && outcome == "accept" && findings.isEmpty && open.isEmpty
  }

  // Parts of the change

  private final case class Part(item: Item, path: String, bytes: Int, declared: Vector[Definition], uses: Map[String, Vector[Int]])

  private def _is_change(item: Item): Boolean = item.identity.startsWith("change:")
  private def _is_file(item: Item): Boolean = item.identity.startsWith("file:")
  private def _bytes(text: String): Int = text.getBytes(UTF_8).length
  private def _item_bytes(item: Item): Int = _bytes(Json.obj("evidence" -> Json.fromString(item.identity), "origin" -> Json.fromString(item.origin.toString),
    "fact" -> WorkflowEvidenceForm.factJson(item.fact), "about" -> item.extension.fold(Json.Null)(_.value)).noSpaces)
  private def _path(item: Item): String = item.fact match {
    case Fact.Excerpt(location, _) => location.source
    case Fact.File(source, _) => source
    case Fact.Removed(source, _) => source
    case _ => item.identity
  }

  /** One changed excerpt or one deleted file in pieces of at most `room` bytes. A piece ends with a declaration
    * where possible. `None` means that one line is already larger. */
  def divide(item: Item, room: Int, index: Index): Option[Vector[Item]] =
    if (_item_bytes(item) <= room) Some(Vector(item))
    else item.fact match {
      case Fact.Excerpt(Location(path, Some(range)), _) if _is_change(item) => index.source(path).flatMap(_divide_excerpt(item, range, _, room))
      case Fact.Removed(path, content) =>
        val lines = content.text.split("\n", -1).toVector
        val fixed = _item_bytes(item.copy(identity = item.identity + ":99999", fact = Fact.Removed(path, content.copy(text = ""))))
        _runs(lines.map(line => _bytes(Json.fromString(line).noSpaces)), room - fixed, _ => false).map(_.zipWithIndex.map { case ((from, until), i) =>
          item.copy(identity = item.identity + ":" + (i + 1), fact = Fact.Removed(path, content.copy(text = lines.slice(from, until).mkString("\n")))) })
      case _ => None
    }

  /** Consecutive runs whose costs stay within `room`. A run ends at the last `boundary` in its second half. */
  private def _runs(costs: Vector[Int], room: Int, boundary: Int => Boolean): Option[Vector[(Int, Int)]] = {
    @annotation.tailrec def _go_(from: Int, saved: Vector[(Int, Int)]): Option[Vector[(Int, Int)]] =
      if (from >= costs.size) Some(saved)
      else {
        val sums = costs.drop(from).scanLeft(0L)(_ + _).tail
        val size = sums.takeWhile(_ <= room).size
        if (size == 0) None
        else {
          val end = from + size
          val until = if (end >= costs.size) end else (end - 1).to(from + size / 2, -1).find(boundary).fold(end)(_ + 1)
          _go_(until, saved :+ (from -> until))
        }
      }
    _go_(0, Vector.empty)
  }

  private def _divide_excerpt(item: Item, range: Range, source: Source, room: Int): Option[Vector[Item]] = {
    val cursor = item.extension.map(_.value.hcursor)
    val added = cursor.flatMap(_.get[String]("added").toOption).toVector.flatMap(_.split(",")).filter(_.nonEmpty).flatMap { part =>
      val ends = part.split("-").map(_.toInt)
      ends.head to ends.last
    }.toSet
    val removed = removedLines(item)
    val more = cursor.toVector.flatMap(c => c.downField("namedBy").focus.map("namedBy" -> _))
    val all = source.scan.all
    // A line with many removed lines stands in several rows.
    val rows = (range.firstLine to range.lastLine).toVector.flatMap { line =>
      val texts = removed.filter(_._1 == line)
      val cost = _bytes(Json.fromString(source.lines(line - 1)).noSpaces) + 8
      val old = texts.map(t => t -> (_bytes(Json.fromString(t._2).noSpaces) + 24))
      if (old.isEmpty) Vector((line, Vector.empty[(Int, String)], cost))
      else old.foldLeft(Vector((line, Vector.empty[(Int, String)], cost))) { case (saved, (text, size)) =>
        val (at, held, sum) = saved.last
        if (held.nonEmpty && sum + size > room / 4) saved :+ (at, Vector(text), cost + size) else saved.init :+ (at, held :+ text, sum + size)
      }
    }
    def _piece_(from: Int, until: Int, ordinal: Int): Item = {
      val lines = rows.slice(from, until)
      val (first, last) = (lines.head._1, lines.last._1)
      // The added lines of a repeated row are counted in its first piece only.
      val fresh = (first to last).filter(n => added(n) && (from == 0 || rows(from - 1)._1 != n)).toVector
      val inside = all.filter(d => first <= d.line && d.line <= last && !d.local)
      val holder = around(all, first).filter(d => d.firstLine < first).lastOption
      item.copy(identity = "change:" + source.file.path + ":" + first + ":part" + ordinal, fact = source.excerpt(first, last),
        extension = Some(confirmed("change", source.file.blob, (Vector("added" -> Json.fromString(compact(fresh)),
          "removed" -> Json.fromValues(lines.flatMap(_._2).map((n, t) => Json.arr(Json.fromInt(n), Json.fromString(t)))),
          "declarations" -> Json.fromValues(inside.map(d => Json.fromString(d.qualified))),
          "partOf" -> Json.fromString(range.firstLine.toString + "-" + range.lastLine)) ++
          holder.map(d => "inside" -> Json.fromString(d.signature)) ++ more)*)))
    }
    val ends = all.map(_.lastLine).toSet
    def _boundary_(row: Int): Boolean = ends(rows(row)._1) && (row + 1 >= rows.size || rows(row + 1)._1 != rows(row)._1)
    // The facts about a piece are only known afterwards, so a piece that is too large gets less room.
    LazyList.iterate(room - 600)(_ * 4 / 5).takeWhile(_ > 200).flatMap(size => _runs(rows.map(_._3), size, _boundary_).toVector
      .map(_.zipWithIndex.map { case ((from, until), i) => _piece_(from, until, i + 1) })).find(_.forall(_item_bytes(_) <= room))
  }

  private def _part(item: Item, index: Index): Part = {
    val path = _path(item)
    val range = item.fact match {
      case Fact.Excerpt(Location(_, Some(r)), _) => (r.firstLine, r.lastLine)
      case _ => (0, Int.MaxValue)
    }
    val source = index.source(path)
    val declared = if (_is_file(item)) Vector.empty else source.toVector.filter(_.scala).flatMap(_.scan.all).filter(d => !d.local && d.name.length > 3 &&
      (d.kind == DeclarationKind.Member || d.kind == DeclarationKind.Type) && range._1 <= d.line && d.line <= range._2)
    val uses = item.fact match {
      case Fact.Excerpt(_, _) => source.toVector.flatMap { s =>
        val first = math.max(1, range._1)
        (first to math.min(range._2, s.named.size)).flatMap { line =>
          identifiers(s.named(line - 1)).map(_ -> line)
        }
      }.groupMap(_._1)(_._2)
      case _ => Map.empty[String, Vector[Int]]
    }
    Part(item, path, _item_bytes(item), declared.map(Definition(path, _)), uses)
  }

  // Groups

  /** Adds the part with the most names in common, then one of the same file, then the next one. */
  private def _pack(parts: Vector[Part], capacity: Int): Vector[Vector[Part]] = {
    val common = parts.flatMap(_.declared.map(_.declaration.name).distinct).groupBy(identity).collect { case (name, uses) if uses.size > 3 => name }.toSet
    val names = parts.map(p => p -> (p.declared.map(_.declaration.name).toSet -- common)).toMap
    def _affinity_(a: Part, b: Part): Int = names(a).count(b.uses.contains) + names(b).count(a.uses.contains)
    @annotation.tailrec def _fill_(group: Vector[Part], rest: Vector[Part], sum: Int): (Vector[Part], Vector[Part]) = {
      val fitting = rest.filter(p => sum + p.bytes <= capacity)
      if (fitting.isEmpty) (group, rest)
      else {
        val next = fitting.zipWithIndex.minBy((p, i) => (-group.map(_affinity_(_, p)).sum, !group.exists(_.path == p.path), i))._1
        _fill_(group :+ next, rest.filterNot(_ eq next), sum + next.bytes)
      }
    }
    @annotation.tailrec def _go_(rest: Vector[Part], saved: Vector[Vector[Part]]): Vector[Vector[Part]] =
      if (rest.isEmpty) saved
      else {
        val (group, left) = _fill_(Vector(rest.head), rest.tail, rest.head.bytes)
        _go_(left, saved :+ group)
      }
    _go_(parts, Vector.empty)
  }

  private def _links(groups: Vector[Vector[Part]]): Vector[Link] = (for {
    (group, i) <- groups.zipWithIndex
    part <- group
    definition <- part.declared
    (other, j) <- groups.zipWithIndex
    if i != j
    user <- other
    line <- user.uses.getOrElse(definition.declaration.name, Vector.empty)
  } yield Link(definition.declaration.name, definition.declaration.qualified,
    Site(i + 1, definition.path, definition.declaration.line), Site(j + 1, user.path, line))).distinct

  /** The evidence of one group. The other parts are named, and their changed lines stay counted as not shown. */
  private def _group_request(request: FirstRequest, parts: Vector[Part], others: Vector[(Int, Vector[Part])], links: Vector[Link],
    ordinal: Int): (FirstRequest, Vector[Item]) = {
    val collection = request.collection
    val files = parts.filter(p => _is_file(p.item)).map(_.path).toSet
    val shared = collection.items.filterNot(i => _is_change(i) || _is_file(i))
    val conditions = collection.request.requirements.map(_.identity)
    // The declaration of a used name comes with its signature when another group shows the text.
    val declared = others.flatMap { (group, parts) =>
      parts.flatMap(_.declared).map(d => (Site(group, d.path, d.declaration.line), d.declaration.qualified) -> d)
    }.toMap
    val definitions = links.filter(_.use.group == ordinal).flatMap(link =>
      declared.get(link.declaration -> link.qualifiedName)).distinct.map { d =>
      val fact = symbol(d)
      Item("definition:" + d.path + ":" + d.declaration.line + ":" + fact.name, conditions, Origin.Inference, collection.request.candidate, fact,
        Some(unconfirmed("definition", request.index.source(d.path).fold("")(_.file.blob), "changedInOtherGroup" -> Json.True)))
    }.distinctBy(_.identity).filterNot(d => shared.exists(_.identity == d.identity))
    val elsewhere = others.map { (number, values) =>
      "group " + number + ": " + values.groupBy(_.path).toVector.sortBy(_._1).map { (path, found) =>
        val names = found.flatMap(_.declared.map(_.declaration.qualified)).distinct
        path + (if (names.isEmpty) "" else " (" + names.take(6).mkString(", ") + (if (names.size > 6) " and " + (names.size - 6) + " more" else "") + ")")
      }.mkString("; ")
    }
    val gaps = collection.gaps.flatMap(g => if (g.files.isEmpty || g.files.forall(files)) Some(g)
      else Some(g.copy(detail = g.detail + " (another group has the complete file)", effect = Effect.Note, files = Vector.empty))) ++
      conditions.flatMap(c => elsewhere.map(text => Gap(c, None, GapReason.Withheld, "changes that other reviews judge, " + text, Effect.Note)))
    val items = (shared ++ definitions ++ parts.map(_.item)).sortBy(_.identity)
    val requirements = collection.request.requirements.map(r => r.copy(files = r.files.filter(files)))
    val group = request.copy(collection = collection.copy(request = collection.request.copy(requirements = requirements), items = items, gaps = gaps))
    group -> (GoalPhaseBoundedContext.offered(group.collection) ++ definitions).distinctBy(_.identity)
  }

  /** The changed lines that no group shows. */
  def uncovered(changed: Vector[FileChange], shown: Vector[Item]): Vector[String] = changed.flatMap { change =>
    val own = shown.filter(i => _path(i) == change.path)
    val whole = own.exists(i => i.fact.isInstanceOf[Fact.File])
    val added = change.hunks.flatMap(_.added).distinct.filterNot(line => whole || own.exists(_.fact match {
      case Fact.Excerpt(Location(_, Some(r)), _) => r.firstLine <= line && line <= r.lastLine
      case _ => false
    }))
    val texts = own.flatMap(i => i.fact match {
      case Fact.Removed(_, content) => content.text.split("\n", -1).toVector
      case _ => removedLines(i).map(_._2)
    })
    val removed = change.hunks.flatMap(_.removed.map(_._2)).diff(texts)
    Option.when(added.nonEmpty || removed.nonEmpty)(change.path + ": " + added.size + " added and " + removed.size + " removed lines")
  }

  /** `instructions` is everything else that each round sends. Every group keeps all conditions, because no fact
    * assigns a change to one condition. */
  def split(request: FirstRequest, instructions: String, budget: Budget, tokens: Long): Either[Refusal, Split] = {
    val complete = request.copy(instructions = instructions)
    val whole = GoalPhaseBoundedContext.prepareFirst(complete, budget)
    val loose = complete.collection.items.filter(i => _is_change(i) || _is_file(i))
    whole match {
      case Right(first) if GoalPhaseBoundedContext.closable(first, complete, instructions) => Left(Refusal.Fits)
      case _ =>
        val open = GoalPhaseBoundedContext.prepareFirst(complete, budget.copy(inputBytes = Int.MaxValue, reserveBytes = 0, contextTokens = Int.MaxValue))
        open.left.map(u => Refusal.Unfit(u.reason)).flatMap { all =>
          val (bare, items) = _group_request(complete, Vector.empty, Vector.empty, Vector.empty, 0)
          val base = GoalPhaseBoundedContext.prepareFirst(bare, budget, items)
          base.left.map {
            case GoalPhaseBoundedContext.Unfit.InputBytes(measured, room) => Refusal.NoRoom(measured, room)
            case other => Refusal.Unfit(other.reason)
          }.flatMap { shared =>
            _attempt(complete, loose, all.bytes, shared.bytes, budget, tokens, budget.firstRoom - shared.bytes, 6)
          }
        }
    }
  }

  @annotation.tailrec private def _attempt(request: FirstRequest, loose: Vector[Item], whole: Int, base: Int, budget: Budget, tokens: Long,
    capacity: Int, tries: Int): Either[Refusal, Split] = {
    val divided = loose.map(i => i -> divide(i, capacity, request.index))
    divided.collectFirst { case (item, None) => item } match {
      case Some(item) => Left(Refusal.Undivided(item.identity))
      case None if capacity < 1000 => Left(Refusal.NoRoom(base, budget.firstRoom))
      case None =>
        val parts = divided.flatMap(_._2.toVector.flatten).map(_part(_, request.index))
        val packed = _pack(parts, capacity)
        if (packed.size > maximumGroups) Left(Refusal.TooManyGroups(packed.size))
        else {
          val links = _links(packed)
          val built = packed.zipWithIndex.map { (group, i) =>
            val (own, items) = _group_request(request, group, packed.zipWithIndex.collect { case (g, j) if j != i => (j + 1, g) }, links, i + 1)
            GoalPhaseBoundedContext.prepareFirst(own, budget, items).map(first => Group(i + 1, group.map(_.item.identity), group.map(_.path).distinct, Prepared(first, own)))
          }
          val over = built.collect { case Left(u: GoalPhaseBoundedContext.Unfit.InputBytes) => u.measured - u.limit }
          built.collectFirst { case Left(u) if !u.isInstanceOf[GoalPhaseBoundedContext.Unfit.InputBytes] => u } match {
            case Some(unfit) => Left(Refusal.Unfit(unfit.reason))
            case None if over.nonEmpty && tries == 0 => Left(Refusal.Unfit("input-byte-limit-exceeded"))
            case None if over.nonEmpty => _attempt(request, loose, whole, base, budget, tokens, capacity - over.max - capacity / 50, tries - 1)
            case None => _checked(request, built.collect { case Right(g) => g }, links, whole, base, budget, tokens)
          }
        }
    }
  }

  private def _checked(request: FirstRequest, groups: Vector[Group], links: Vector[Link], whole: Int, base: Int, budget: Budget,
    tokens: Long): Either[Refusal, Split] = {
    val shown = groups.flatMap { g =>
      val supplied = g.prepared.first.supplied.toSet
      g.prepared.request.collection.items.filter(i => supplied(i.identity) && (_is_change(i) || _is_file(i)))
    }
    val missing = uncovered(request.changed, shown)
    val undecidable = groups.collectFirst { case g if !GoalPhaseBoundedContext.closable(g.prepared.first, g.prepared.request, request.instructions) =>
      Refusal.Undecidable(g.ordinal, g.prepared.first.manifest.conditions.filterNot(_._2 == Sufficiency.Sufficient).map(_._1)) }
    val planned = estimate(groups.map(_.prepared.first.bytes), whole, base, budget)
    if (missing.nonEmpty) Left(Refusal.Uncovered(missing))
    else if (undecidable.nonEmpty) Left(undecidable.get)
    else if (groups.exists(_.prepared.first.bytes >= whole)) Left(Refusal.Unfit("a-group-is-not-smaller-than-the-whole-input"))
    else if (planned.maximum > tokens) Left(Refusal.OverBudget(planned, tokens))
    else Right(Split(groups, links, whole, planned))
  }

  /** Counts each round with its reserved output. A follow-up or a correction can fill the complete input. */
  def estimate(groups: Vector[Int], whole: Int, base: Int, budget: Budget): Estimate = {
    def _round_(bytes: Int): Long = GoalPhaseBoundedContext.estimatedTokens(bytes).toLong + budget.outputTokens
    val joining = math.min(budget.firstRoom, base + groups.size * resultBytes)
    val planned = groups.map(_round_).sum + _round_(joining)
    val again = groups.size + 1
    Estimate(again, planned, planned + again * (_round_(budget.inputBytes) + _round_(budget.firstRoom)), _round_(whole))
  }

  // The joining review

  private[admission] final val groupDetailRelation = "group-detail"

  private def _detail_identity(candidate: Candidate, position: Json, text: String): String =
    groupDetailRelation + ":" + GoalPhaseApiReview.diffDigest(Json.arr(
      candidate.workspace.asJson, candidate.revision.asJson, position, text.asJson).noSpaces)

  private def _detail(item: Item): Option[(Json, String)] = for {
    extension <- item.extension.filter(_.owner == "sm-workflow.selection")
    position <- extension.value.hcursor.downField("groupResult").focus
    text <- extension.value.hcursor.get[String]("text").toOption
  } yield position -> text

  private[admission] def validGroupDetail(item: Item): Boolean =
    _detail(item).exists((position, text) => item.identity == _detail_identity(item.candidate, position, text))

  private[admission] def groupDetailReference(item: Item): Option[Json] = _detail(item).map { (position, text) =>
    val points = text.codePoints().limit(120).toArray
    val preview = new String(points, 0, points.length)
    position.mapObject(_.add("preview", (if (preview.length < text.length) preview + "…" else preview).asJson))
  }

  private[admission] def groupDetailPriority(position: Json): Int =
    position.hcursor.get[String]("field").toOption match {
      case Some("finding") => 0
      case Some("condition") if !position.hcursor.get[String]("status").contains("satisfied") => 1
      case Some("condition") => 2
      case _ => 3
    }

  private def _group_result(group: Group, result: Result, candidate: Candidate, conditions: Vector[String]): (Item, Vector[Item]) = {
    val check = Fact.Check("review-group-" + group.ordinal, if (result.accepts) Verdict.Passed else Verdict.Failed)
    def detail(field: String, ordinal: Int, text: String, condition: Option[(String, String)] = None): Item = {
      val position = Json.obj((Vector("group" -> group.ordinal.asJson, "field" -> field.asJson, "ordinal" -> ordinal.asJson) ++
        condition.toVector.flatMap((id, status) => Vector("condition" -> id.asJson, "status" -> status.asJson)))*)
      val serves = condition.fold(conditions)((id, _) => conditions.filter(_ == id))
      Item(_detail_identity(candidate, position, text), serves, Origin.ToolFact, candidate, check,
        Some(Extension("sm-workflow.selection", Json.obj("relation" -> groupDetailRelation.asJson,
          "groupResult" -> position, "text" -> text.asJson))))
    }

    val summary = detail("summary", 1, result.summary)
    val findings = result.findings.zipWithIndex.map((text, n) => detail("finding", n + 1, text))
    val details = result.conditions.zipWithIndex.map { case ((id, status, text), n) =>
      detail("condition", n + 1, text, Some(id -> status))
    }
    val verdict = Item("group:" + group.ordinal, conditions, Origin.ToolFact, candidate, check,
      Some(Extension("sm-workflow.selection", Json.obj("relation" -> "group".asJson, "outcome" -> result.outcome.asJson,
        "summaryRef" -> summary.identity.asJson, "findings" -> findings.map(_.identity).asJson,
        "conditions" -> result.conditions.zip(details).map { case ((id, status, _), item) =>
          Json.obj("id" -> id.asJson, "status" -> status.asJson, "detailRef" -> item.identity.asJson)
        }.asJson, "paths" -> group.paths.asJson))))
    verdict -> (findings ++ details :+ summary)
  }

  private def _fit_joining(request: FirstRequest, budget: Budget, offered: Vector[Item], details: Vector[Item]):
    Either[GoalPhaseBoundedContext.Unfit, FirstInput] = {
    def prepare(items: Vector[Item]) = GoalPhaseBoundedContext.prepareFirst(request, budget, items)
    prepare(offered ++ details) match {
      case Left(_: GoalPhaseBoundedContext.Unfit.InputBytes) | Left(_: GoalPhaseBoundedContext.Unfit.InputTokens) =>
        prepare(offered).map { first =>
          val order = details.sortBy(item => _detail(item).fold(3)((position, _) => groupDetailPriority(position)))
          order.foldLeft((offered, first)) { case ((items, current), item) =>
            prepare(items :+ item).fold(_ => (items, current), next => (items :+ item, next))
          }._2
        }
      case answer => answer
    }
  }

  /** The results that keep the joining review from accepting. An empty list allows any verdict. */
  def blocking(split: Split, results: Vector[Result]): Vector[String] = split.groups.flatMap { group =>
    results.filter(_.ordinal == group.ordinal) match {
      case Vector(result) if !result.complete => Some("group " + group.ordinal + " has no admitted result")
      case Vector(result) if result.outcome != "accept" || result.findings.nonEmpty => Some("group " + group.ordinal + " returned " + result.outcome)
      case Vector(result) if result.open.nonEmpty => Some("group " + group.ordinal + " leaves open " + result.open.mkString(", "))
      case Vector(_) => None
      case Vector() => Some("group " + group.ordinal + " has no result")
      case _ => Some("group " + group.ordinal + " has several results")
    }
  }

  /** The joining review starts only when every group has one admitted result. */
  def joinable(split: Split, results: Vector[Result]): Boolean =
    results.size == split.groups.size && split.groups.forall(g => results.count(r => r.ordinal == g.ordinal && r.complete) == 1)

  /** The input of the review that joins the groups: their results, the links between them and the shared facts.
    * The changed text itself can be requested. */
  def joining(request: FirstRequest, split: Split, results: Vector[Result], instructions: String, budget: Budget): Either[Refusal, Prepared] =
    if (!joinable(split, results)) Left(Refusal.Unfit("a-group-has-no-admitted-result"))
    else {
      val collection = request.collection
      val conditions = collection.request.requirements.map(_.identity)
      val candidate = collection.request.candidate
      val (verdicts, groupDetails) = split.groups.map { group =>
        _group_result(group, results.find(_.ordinal == group.ordinal).get, candidate, conditions)
      }.unzip
      val details = groupDetails.flatten
      val linked = split.links.distinct.flatMap { link =>
        request.index.source(link.use.path).filter(s => link.use.line >= 1 && link.use.line <= s.lines.size).map(source =>
          Item(link.identity, conditions, Origin.Inference, candidate, source.excerpt(link.use.line, link.use.line),
            Some(unconfirmed("link", source.file.blob, "names" -> Json.arr(link.name.asJson), "of" -> Json.arr(link.declaration.path.asJson),
              "link" -> link.json))))
      }
      val parts = split.groups.flatMap(g => g.prepared.request.collection.items.filter(i => _is_change(i) || _is_file(i))).distinctBy(_.identity)
      val declarations = split.groups.flatMap(_.prepared.request.collection.items.filter(_.extension.exists(_.value.hcursor.get[Boolean]("changedInOtherGroup").contains(true))))
        .distinctBy(_.identity)
      val shared = collection.items.filterNot(i => _is_change(i) || _is_file(i))
      // A group had these facts. The joining review can request them, but does not pay for them again.
      val seen = split.groups.flatMap(_.prepared.first.supplied).toSet
      val used = shared.filter(i => seen(i.identity) && !GoalPhaseBoundedContext.decisive(TaskKind.Review, i))
      val items = (shared ++ declarations.filterNot(d => shared.exists(_.identity == d.identity)) ++ parts ++ verdicts ++ details ++ linked).sortBy(_.identity)
      val requirements = collection.request.requirements.map(_.copy(files = Vector.empty))
      val gaps = collection.gaps.map(g => if (g.files.isEmpty) g else g.copy(detail = g.detail + " (a group judged the complete file)", effect = Effect.Note, files = Vector.empty))
      val joined = request.copy(collection = collection.copy(request = collection.request.copy(requirements = requirements), items = items, gaps = gaps),
        instructions = instructions, judged = (parts ++ used).map(_.identity).toSet)
      val detailIds = details.map(_.identity).toSet
      val offered = GoalPhaseBoundedContext.offered(joined.collection).filterNot(i => detailIds(i.identity) || joined.judged(i.identity)) ++
        linked ++ declarations
      _fit_joining(joined, budget, offered.distinctBy(_.identity), details).left.map {
        case GoalPhaseBoundedContext.Unfit.InputBytes(measured, room) => Refusal.NoRoom(measured, room)
        case other => Refusal.Unfit(other.reason)
      }.flatMap { first =>
        val deferred = first.manifest.available.exists(_.groupResult.nonEmpty)
        if (deferred || GoalPhaseBoundedContext.closable(first, joined, instructions)) Right(Prepared(first, joined))
        else Left(Refusal.Undecidable(0, first.manifest.conditions.filterNot(_._2 == Sufficiency.Sufficient).map(_._1)))
      }
    }

  /** What is kept about a split. It holds no source text. */
  def record(split: Split): Json = Json.obj("wholeBytes" -> Json.fromInt(split.wholeBytes), "links" -> Json.fromInt(split.links.size),
    "plannedTokens" -> Json.fromLong(split.estimate.planned), "maximumTokens" -> Json.fromLong(split.estimate.maximum),
    "singleTokens" -> Json.fromLong(split.estimate.single), "groups" -> Json.fromValues(split.groups.map(g => Json.obj("ordinal" -> Json.fromInt(g.ordinal),
      "inputBytes" -> Json.fromInt(g.prepared.first.bytes), "changes" -> Json.fromInt(g.changes.size), "paths" -> Json.fromInt(g.paths.size)))))

  // What is kept

  private val _split_field = "split"

  /** Adds the groups and the joining review to the record of the attempt. It holds no source text. */
  def recorded(decision: Option[Json], split: Json): Json =
    decision.filter(_.isObject).getOrElse(Json.obj()).mapObject(_.add(_split_field, split))

  def groupRecord(ordinal: Int, attempt: String, status: String, reason: String, content: String, reused: Boolean, result: Option[Result],
    tokens: Option[Long]): Json = Json.obj("ordinal" -> Json.fromInt(ordinal), "attempt" -> Json.fromString(attempt),
      "status" -> Json.fromString(status), "reason" -> Json.fromString(reason), "content" -> Json.fromString(content), "reused" -> Json.fromBoolean(reused),
      "outcome" -> result.fold(Json.Null)(r => Json.fromString(r.outcome)), "findings" -> Json.fromInt(result.fold(0)(_.findings.size)),
      "openConditions" -> Json.fromValues(result.toVector.flatMap(_.open).map(Json.fromString)),
      "tokens" -> tokens.fold(Json.Null)(Json.fromLong))

  /** The outcome that ends the complete attempt after this answer of a group. An answer that may be lost, or a
    * wrong configuration, does. An answer that arrived but was not admitted is known: nothing is sent again, and
    * the next route takes the undivided review. */
  def stopping(binding: GoalPhaseNativeReviewAttempt.Binding,
    outcome: GoalPhaseNativeReviewAttempt.Outcome): Option[GoalPhaseNativeReviewAttempt.Outcome] = outcome.status match {
    case "configuration-error" => Some(outcome)
    case "uncertain" if !GoalPhaseNativeReviewAttempt.returnedResultRejection(GoalPhaseNativeReviewAttempt.Attempt(binding, Some(outcome))) =>
      Some(GoalPhaseNativeReviewAttempt.Outcome("uncertain", "provider-result-unconfirmed"))
    case _ => None
  }

  /** A verdict of a divided review needs an admitted result of every group. An accepting verdict needs that all of
    * them accept without a finding and without an open condition. A review that was not divided is not affected. */
  def admits(evidence: Option[Json], verdict: Option[String]): Boolean =
    evidence.flatMap(_.hcursor.downField(_split_field).focus).forall { value =>
      val cursor = value.hcursor
      val sent = cursor.get[Vector[Json]]("results").toOption.getOrElse(Vector.empty).map(_.hcursor)
      val planned = cursor.get[Vector[Json]]("groups").toOption.getOrElse(Vector.empty).flatMap(_.hcursor.get[Int]("ordinal").toOption)
      cursor.get[Int]("joiningBytes").isRight && planned.nonEmpty && sent.flatMap(_.get[Int]("ordinal").toOption).sorted == planned.sorted &&
        sent.forall(_.get[String]("status").contains("completed")) && (!verdict.contains("accept") ||
          sent.forall(r => r.get[String]("outcome").contains("accept") && r.get[Int]("findings").contains(0) &&
            r.get[Vector[String]]("openConditions").contains(Vector.empty)))
    }

  /** Keeps the completed result of a group. A resumed or repeated review of the same candidate, checks and input
    * reads it instead of sending the group again. A stored result is never changed. */
  object Store {
    import GoalPhaseNativeReviewAttempt.{Binding, Outcome}
    private val _schema = "sm-workflow.review-split-result.v1"
    private val _field = "commonEvidencePayload"

    /** The identity of what the group judged. It holds no identity of one attempt. */
    def content(binding: Binding, packet: String): Option[String] = parser.parse(packet).toOption.map { value =>
      val cursor = value.hcursor
      def _part_(name: String): Json = cursor.downField(name).focus.getOrElse(Json.Null)
      // The fields that make two bindings the same review.
      val review = binding.copy(sourceRevision = 0, attempt = "", continuation = "", revision = 0, profile = None, followupSlotsVersion = None,
        dailyOnly = None, claudeProgram = None, groupedVerifiedFree = None, verifiedFreePolicy = None, prepaidRouting = None, selectedEvidence = None)
      GoalPhaseApiReview.diffDigest(Json.arr(review.asJson, _part_("contract"), _part_("split"), _part_("evidence")).noSpaces)
    }
    private def _key(content: String): String = "sm-workflow-review-split:v1:" + content

    private def _row_c(core: ActionCall.Core, policy: ClaudeCode.ReviewStore.Storage, content: String): Consequence[ComponentRecordStorage] =
      ComponentRecordStorage.bindForCallC(core, policy.storeName, policy.collection, DataStore.StringEntryId(_key(content)))

    /** A host that does not declare this storage keeps the undivided review. */
    def available(core: ActionCall.Core, policy: ClaudeCode.ReviewStore.Storage): Boolean = _row_c(core, policy, "").toOption.nonEmpty

    private[admission] def encode(binding: Binding, content: String, outcome: Outcome): Json = Json.obj("schemaVersion" -> Json.fromString(_schema),
      "content" -> Json.fromString(content), "binding" -> binding.asJson, "outcome" -> outcome.asJson)

    /** Only a completed result of the same review counts. */
    private[admission] def decode(current: Binding, content: String, value: Json): Option[(Binding, Outcome)] = for {
      binding <- value.hcursor.get[Binding]("binding").toOption
      outcome <- value.hcursor.get[Outcome]("outcome").toOption
      if value == encode(binding, content, outcome) && binding.sameReview(current) && outcome.status == "completed" &&
        GoalPhaseNativeReviewAttempt.validOutcome(binding, outcome)
    } yield (binding, outcome)

    def loadC(core: ActionCall.Core, policy: ClaudeCode.ReviewStore.Storage, current: Binding,
      content: String): Consequence[Option[(Binding, Outcome)]] = _row_c(core, policy, content).flatMap(_.loadC()).flatMap {
        case None => Consequence.success(None)
        case Some(row) => row.getString(_field).flatMap(parser.parse(_).toOption).flatMap(decode(current, content, _))
          .map(value => Consequence.success(Some(value))).getOrElse(Consequence.stateConflict("The stored result of a review group does not match this review"))
      }

    def saveC(core: ActionCall.Core, policy: ClaudeCode.ReviewStore.Storage, binding: Binding, content: String, outcome: Outcome): Consequence[Unit] = for {
      row <- _row_c(core, policy, content)
      _ <- row.createC(Record.data(_field -> encode(binding, content, outcome).noSpaces))
      saved <- loadC(core, policy, binding, content)
      _ <- if (saved.contains(binding -> outcome)) Consequence.unit
        else Consequence.stateConflict("The result of a review group was not stored")
    } yield ()
  }
}
