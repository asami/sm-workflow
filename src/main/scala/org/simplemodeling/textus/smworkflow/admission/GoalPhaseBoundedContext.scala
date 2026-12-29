/**
 * @since   Dec.  3, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import WorkflowEvidenceSelection.{ChangeKind, FileChange, Index}

/** Checks scoped, literal edits against the exact retained candidate bytes. */
private[admission] object GoalPhaseBoundedContext {
  /** `lines` are the lines that the edit names. They select one of several equal texts. */
  final case class Edit(path: String, expected: String, replacement: String, lines: Option[(Int, Int)] = None)
  final case class Range(path: String, firstLine: Int, lastLine: Int, text: String)

  private[admission] val stepStrategySchema = "sm-workflow.strategy-application.step.v1"

  /** The strategy that a bounded request of one Step needs. The designs of the other Steps are left out and
    * named. The digest identifies the complete strategy in the retained WorkOrder. Work of the whole Phase,
    * and a strategy whose own Step cannot be found, keep the complete form. */
  private[admission] def stepStrategy(application: GoalPhaseStepStrategy.Application): Json = {
    val phase = "phase:" + application.phaseReference
    val reduced = for {
      step <- application.step
      instruction <- Some(application.instructions.filter(_.identity == phase)).filter(_.size == 1).map(_.head)
      design <- io.circe.parser.parse(instruction.text).toOption
      (own, others) <- _own_step(design, step)
      if others.nonEmpty
    } yield {
      val text = design.mapObject(_.add("steps", Json.arr(own))).noSpaces
      val instructions = application.instructions.map(value => if (value.identity == phase) value.copy(text = text) else value)
      application.copy(schema = stepStrategySchema, instructions = instructions).asJson.mapObject(_.remove("digest")
        .add("completeDigest", application.digest.asJson).add("omittedStepDesigns", others.flatMap(_identity).asJson))
    }
    reduced.getOrElse(application.asJson)
  }

  /** The review contract of one Step: its own strategy, its own entry of the plan and one acceptance contract.
    * Every other field, all conditions and all issues stay complete. */
  private[admission] def stepContract(contract: Json): Json = {
    val cursor = contract.hcursor
    val reduced = for {
      step <- cursor.get[String]("stepIdentity").toOption
      plan <- cursor.downField("selectedPlan").focus
      (own, others) <- _own_step(plan, step)
    } yield {
      val repeated = _same_conditions(cursor.downField("acceptance").focus, cursor.downField("effectiveAcceptance").focus)
      val shortened = plan.mapObject { fields =>
        val listed = fields.add("steps", Json.arr(own)).add("otherSteps", others.map(value => Json.obj(
          "identity" -> value.hcursor.downField("identity").focus.asJson,
          "purpose" -> value.hcursor.downField("purpose").focus.asJson)).asJson)
        if (repeated) listed.remove("acceptance") else listed
      }
      contract.mapObject { fields =>
        val base = fields.add("selectedPlan", shortened)
        val single = if (repeated) base.remove("acceptance") else base
        fields("strategyApplication").flatMap(_.as[GoalPhaseStepStrategy.Application].toOption)
          .fold(single)(value => single.add("strategyApplication", stepStrategy(value)))
      }
    }
    reduced.getOrElse(contract)
  }

  private def _identity(step: Json): Option[String] = step.hcursor.get[String]("identity").toOption

  private def _own_step(value: Json, step: String): Option[(Json, Vector[Json])] =
    value.hcursor.downField("steps").focus.flatMap(_.asArray).flatMap { steps =>
      val (own, others) = steps.partition(_identity(_).contains(step))
      Option.when(own.size == 1 && others.forall(_identity(_).nonEmpty))(own.head -> others)
    }

  /** The effective contract repeats every condition of the written one, so one of them is enough. */
  private def _same_conditions(written: Option[Json], effective: Option[Json]): Boolean = {
    val names = Vector("identity", "scope", "required", "description")
    def _conditions_(value: Option[Json]): Option[Vector[Vector[Option[Json]]]] =
      value.flatMap(_.hcursor.downField("conditions").focus).flatMap(_.asArray)
        .map(_.map(condition => names.map(name => condition.hcursor.downField(name).focus)))
    val known = Set("conditions", "usage")
    val usage = Vector(written, effective).map(_.flatMap(_.hcursor.downField("usage").focus))
    written.flatMap(_.asObject).exists(_.keys.forall(known)) && usage.distinct.size == 1 && (for {
      first <- _conditions_(written)
      second <- _conditions_(effective)
    } yield first.forall(second.contains)).contains(true)
  }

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

  /** The output without the lines of warnings, which locate no failure. */
  private[admission] def withoutWarnings(output: String): String =
    output.linesIterator.filterNot(_.trim.startsWith("[warn]")).mkString("\n")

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
  private val _located_source = """(?<![\w./-])((?:[\w.-]+/)*[\w-]+\.\w+):(\d+)""".r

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
    // A finding often names a source by the end of its path. One file must match, or the place stays open.
    def _named_ranges_(finding: String): Option[Vector[Range]] = {
      val places = _located_source.findAllMatchIn(finding).toVector.map(m => m.group(1) -> m.group(2)).distinct
        .map((name, line) => files.map(_._1).filter(path => path == name || path.endsWith("/" + name)) -> line)
      Option.when(places.forall(_._1.size <= 1))(places.collect { case (Vector(path), line) => path + ":" + line })
        .filter(_.nonEmpty).flatMap(found => diagnosticRanges(files, found.mkString("\n"), radius).toOption)
    }
    if (findings.isEmpty || findings.exists(f => f == null || f.trim.isEmpty)) None
    else findings.foldLeft(Option(Vector.empty[Range])) { (prior, finding) =>
      val located = diagnosticRanges(files, finding, radius) match {
        case Right(ranges) => Some(ranges)
        case Left("diagnostic-location-unavailable") => _declared_ranges_(finding).orElse(_named_ranges_(finding))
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
          if (bytes > limit) Left("encoded-limit-exceeded") else Right(FollowupPacket(packet, bytes))
      }
    }
  }

  // The first input of a decision, its manifest and one follow-up

  import WorkflowEvidenceForm.{Candidate, Collection, Fact, Gap, GapReason, Item, Location, Requirement, Sufficiency, TaskKind, mentions}

  /** The largest input of one round for the local model. */
  val localInputBytes = 100000
  /** Room for one follow-up at the start. The records of each round tune these values. */
  private val _local_reserve = 25000

  /** Bytes, input tokens and output are separate limits. One of them never stands for another.
    * `inputBytes` counts the complete input of one round. `reserveBytes` stays free in the first round. */
  final case class Budget(inputBytes: Int, reserveBytes: Int, contextTokens: Int, outputTokens: Int) {
    def firstRoom: Int = inputBytes - reserveBytes
  }
  object Budget {
    private val _output_tokens = 22000
    val local: Budget = Budget(localInputBytes, _local_reserve, 131072, _output_tokens)
    /** `configured` is the value of `GoalPhaseApiReview.packageLimitC`. */
    def free(configured: Int): Budget = Budget(configured, configured / 4, 1050000, _output_tokens)
  }

  /** A cautious estimate. Source text measured about 3.5 bytes for one token. */
  def estimatedTokens(bytes: Int): Int = (bytes + 2) / 3

  enum Unfit(val reason: String) {
    /** These items hold text that the candidate does not have, or that the work may not read. */
    case Unauthorized(items: Vector[String]) extends Unfit("unauthorized-evidence")
    case InvalidBudget extends Unfit("invalid-budget")
    case InputBytes(measured: Int, limit: Int) extends Unfit("input-byte-limit-exceeded")
    case InputTokens(estimated: Int, limit: Int) extends Unfit("input-token-limit-exceeded")
  }

  /** Checks one round. `parts` is everything that the round sends: instructions, carried
    * context and new evidence. Earlier rounds count only as far as they are sent again. */
  def checkRound(budget: Budget, parts: Vector[String]): Either[Unfit, Int] = _check(budget, budget.inputBytes, parts)

  private def _check(budget: Budget, room: Int, parts: Vector[String]): Either[Unfit, Int] = {
    val bytes = parts.map(_.getBytes(UTF_8).length).sum
    val tokens = budget.contextTokens - budget.outputTokens
    if (budget.inputBytes <= 0 || budget.reserveBytes < 0 || budget.firstRoom <= 0 || budget.outputTokens <= 0 || tokens <= 0)
      Left(Unfit.InvalidBudget)
    else if (bytes > room) Left(Unfit.InputBytes(bytes, room))
    else if (estimatedTokens(bytes) > tokens) Left(Unfit.InputTokens(estimatedTokens(bytes), tokens))
    else Right(bytes)
  }

  /** The reductions in their fixed order. */
  enum Reduction { case Duplicates, UnchangedFiles, UnnamedFacts, Context, AddedFacts }

  /** Evidence that is not sent, as one line. `items` are the identities that a request for `id` supplies. */
  final case class Available(id: String, relation: String, source: Option[String], lines: Vector[(Int, Int)],
    description: String, bytes: Int, serves: Vector[String], items: Vector[String],
    links: Vector[io.circe.Json] = Vector.empty, groupResult: Option[io.circe.Json] = None)
  /** `state` tells how the file changed. `hidden` counts the added and removed lines that no supplied text shows. */
  final case class ChangedSource(path: String, state: String, hidden: Int = 0)
  /** `changed` names the evidence that shows each changed file. A file without any is also a gap. `withheld` tells
    * which conditions name evidence that is only available. They cannot be decided before it is requested. */
  final case class Manifest(changed: Vector[(ChangedSource, Vector[String])], conditions: Vector[(String, Sufficiency)],
    available: Vector[Available], repeated: Vector[(String, String)], withheld: Vector[Gap] = Vector.empty)
  final case class FirstInput(candidate: Candidate, text: String, bytes: Int, budget: Budget, supplied: Vector[String],
    manifest: Manifest, reductions: Vector[Reduction], evidence: Vector[Item]) {
    def room: Int = budget.inputBytes - bytes
  }
  /** `index` holds the files that this work may read. `judged` names evidence that an admitted earlier review of the
    * same candidate has judged. A condition stays decidable while such evidence is only available. */
  final case class FirstRequest(collection: Collection, changed: Vector[FileChange], index: Index, instructions: String,
    judged: Set[String] = Set.empty)

  private def _changed_source(change: FileChange): ChangedSource = ChangedSource(change.path,
    ((if (change.kind == ChangeKind.Opaque) "binary" else change.kind.toString.toLowerCase(java.util.Locale.ROOT)) +: change.notes).mkString(", "))

  private val _decisive = Set("change", "contract", "check", "file", "failure", "test", "diagnostic", "enclosing", "group", WorkflowEvidenceSplit.groupDetailRelation)
  /** Added facts in the order in which they leave an input that is too large. */
  private val _added = Vector("possible", "signature", "outline", "definition", "link", "use", "imports", "action", "fixture", "subject")

  private def _relation(item: Item): String = item.identity.takeWhile(_ != ':')
  /** The hunks, failures, conditions and contract text of the task. No reduction removes them. */
  def decisive(task: TaskKind, item: Item): Boolean =
    if (task != TaskKind.FailedTest) _decisive(_relation(item))
    else if (_relation(item) == "change") _has(item, "related") // A failed test starts with the changes that it depends on.
    else _decisive(_relation(item)) || _has(item, "added") || _has(item, "removed")
  private def _has(item: Item, name: String): Boolean = item.extension.exists(_.value.hcursor.downField(name).succeeded)

  private def _source(item: Item): Option[(String, Option[(Int, Int)])] = item.fact match {
    case Fact.Excerpt(location, _) => Some(location.source -> location.range.map(r => (r.firstLine, r.lastLine)))
    case Fact.File(source, _) => Some(source -> None)
    case Fact.Removed(source, _) => Some(source -> None)
    case Fact.Symbol(_, _, definition) => definition.map(d => d.source -> d.range.map(r => (r.firstLine, r.lastLine)))
    case _ => None
  }

  /** Whether a requirement mentions what the fact is about. */
  private def _named_by(requirements: Vector[Requirement], item: Item): Boolean = {
    val names = _source(item).map(_._1).toVector ++ (item.fact match {
      case Fact.Symbol(name, _, _) => Vector(name)
      case Fact.Excerpt(_, _) => item.extension.toVector.flatMap(e => e.value.hcursor.get[Vector[String]]("names").toOption.toVector.flatten ++
        e.value.hcursor.get[Vector[String]]("of").toOption.toVector.flatten ++ e.value.hcursor.get[String]("declaration").toOption)
      case _ => Vector.empty
    })
    val groupDetail = _relation(item) == WorkflowEvidenceSplit.groupDetailRelation
    requirements.exists(r => item.serves.contains(r.identity) && (groupDetail || names.exists(mentions(r.description, _))))
  }

  /** `available` is what the input leaves to a request. `repeated` names the item that already holds the same text. */
  final case class Reduced(supplied: Vector[Item], available: Vector[Item], repeated: Vector[(String, String)], steps: Vector[Reduction])

  /** Applies the reductions in their order until `fits` accepts the rest. Decisive evidence always stays. */
  def reduce(collection: Collection, offered: Vector[Item], fits: Reduced => Boolean): Reduced = {
    val task = collection.request.task
    val requirements = collection.request.requirements
    val start = Reduced(offered, collection.items.filterNot(i => offered.exists(_.identity == i.identity)), Vector.empty, Vector.empty)
    val required = requirements.flatMap(_.files).toSet ++ collection.gaps.flatMap(_.files)
    def _leave_(state: Reduced, step: Reduction)(selected: Item => Boolean): Reduced = {
      val (left, kept) = state.supplied.partition(i => !decisive(task, i) && selected(i))
      if (left.isEmpty) state else state.copy(supplied = kept, available = state.available ++ left, steps = (state.steps :+ step).distinct)
    }
    // Equal text costs nothing to leave out, so this step always applies.
    // Only text that no later step removes can stand for a repetition.
    val first = _without_repetition(start, i => decisive(task, i) && WorkflowEvidenceSelection.narrowed(i).isEmpty && (i.fact match {
      case Fact.File(source, _) => required(source)
      case _ => true
    }))
    if (fits(first)) first
    else {
      val changed = first.supplied.filter(i => _relation(i) == "change").flatMap(_source(_).map(_._1)).toSet
      val (files, others) = first.supplied.partition(i => i.fact match {
        case Fact.File(source, _) => !required(source) && !changed(source)
        case _ => false
      })
      val second = if (files.isEmpty) first else first.copy(supplied = others, available = first.available ++ files,
        steps = first.steps :+ Reduction.UnchangedFiles)
      if (fits(second)) second
      else {
        // One kind after the other, so that nothing leaves the input without need.
        def _by_kind_(from: Reduced, step: Reduction)(selected: Item => Boolean): Reduced = _added.foldLeft(from)((state, relation) =>
          if (fits(state)) state else _leave_(state, step)(i => selected(i) && (_relation(i) == relation || !_added.contains(_relation(i)))))
        val third = _by_kind_(second, Reduction.UnnamedFacts)(i => !_named_by(requirements, i))
        if (fits(third)) third
        else {
          val narrowed = third.supplied.map(i => WorkflowEvidenceSelection.narrowed(i).getOrElse(i))
          val fourth = if (narrowed == third.supplied) third else third.copy(supplied = narrowed,
            available = third.available ++ third.supplied.flatMap(WorkflowEvidenceSelection.contextOf), steps = third.steps :+ Reduction.Context)
          // Added facts never cost a fitting input its place.
          _by_kind_(fourth, Reduction.AddedFacts)(_ => true)
        }
      }
    }
  }

  private def _without_repetition(state: Reduced, stays: Item => Boolean): Reduced = {
    def _covers_(outer: Item, inner: Item): Boolean = outer.identity != inner.identity && ((outer.fact, inner.fact) match {
      case (Fact.File(a, _), Fact.Excerpt(location, _)) => a == location.source
      case (Fact.Excerpt(a, _), Fact.Excerpt(b, _)) => a.source == b.source && (a.range, b.range).match {
        case (Some(x), Some(y)) => x.firstLine <= y.firstLine && y.lastLine <= x.lastLine &&
          ((x.firstLine, x.lastLine) != (y.firstLine, y.lastLine) || outer.identity < inner.identity)
        case _ => false
      }
      case _ => false
    })
    // Changed line numbers and the kind of an excerpt are facts of their own, so only plain text is joined.
    val plain = Set("contract", "use", "imports", "enclosing", "fixture", "subject", "test")
    val covered = state.supplied.filter(i => plain(_relation(i))).flatMap(i =>
      state.supplied.filter(o => stays(o) && _covers_(o, i)).sortBy(o => (!o.fact.isInstanceOf[Fact.File], o.identity)).headOption.map(o => i -> o))
      .filterNot((inner, outer) => inner.extension.exists(e => e.value.hcursor.downField("added").succeeded || e.value.hcursor.downField("removed").succeeded))
    val names = covered.map((inner, outer) => inner.identity -> outer.identity).toMap
    // An item that itself repeats another one leads to the text that stays.
    @annotation.tailrec def _last_(identity: String): String = names.get(identity) match {
      case Some(next) => _last_(next)
      case None => identity
    }
    val serves = covered.groupBy((inner, _) => _last_(inner.identity)).map((identity, pairs) => identity -> pairs.flatMap(_._1.serves))
    val kept = state.supplied.filterNot(i => names.contains(i.identity)).map { i =>
      val item = i.copy(serves = (i.serves ++ serves.getOrElse(i.identity, Vector.empty)).distinct)
      item.fact match {
        case f: Fact.TestFailure => item.copy(fact = f.copy(message = joinedLines(f.message)))
        case f: Fact.Diagnostic => item.copy(fact = f.copy(message = joinedLines(f.message)))
        case _ => item
      }
    }
    val changed = names.nonEmpty || kept.map(_.fact) != state.supplied.filterNot(i => names.contains(i.identity)).map(_.fact)
    if (!changed) state else state.copy(supplied = kept, repeated = names.keys.toVector.sorted.map(i => i -> _last_(i)),
      steps = state.steps :+ Reduction.Duplicates)
  }

  /** Equal successive lines of a log as one line with their number. */
  def joinedLines(text: String): String = text.split("\n", -1).toVector.foldLeft(Vector.empty[(String, Int)]) { (saved, line) =>
    saved.lastOption match {
      case Some((`line`, count)) if line.trim.nonEmpty => saved.init :+ (line -> (count + 1))
      case _ => saved :+ (line -> 1)
    }
  }.map((line, count) => if (count == 1) line else line + " (" + count + " times)").mkString("\n")

  private def _digest(value: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8))
    .take(5).map(b => f"${b & 0xff}%02x").mkString

  /** More sources of one kind share their lines, so that the list itself stays short. */
  private val _listed_sources = 20
  /** The list of one kind has about this number of entries at most, however much evidence there is. */
  private val _listed_parts = 50

  /** One entry for the facts of one kind in one source, or in several sources when there are many. An entry fits
    * into a follow-up where possible. The ID depends on the items only. A `brief` list joins the sources of one kind
    * and leaves out their lines, for an input that is almost full. */
  private def _available(items: Vector[Item], budget: Budget, brief: Boolean): Vector[Available] = {
    val target = math.max(budget.reserveBytes, budget.inputBytes / 4) / 2
    items.groupBy(_relation).toVector.flatMap { (relation, all) =>
      val sized = all.map(i => i -> _evidence_bytes(i))
      if (relation == WorkflowEvidenceSplit.groupDetailRelation) sized.map { value =>
        val (item, bytes) = value
        Available(item.identity, relation, None, Vector.empty, "", bytes, item.serves, Vector(item.identity),
          groupResult = WorkflowEvidenceSplit.groupDetailReference(item))
      }
      else {
        val limit = math.max(target, sized.map(_._2).sum / _listed_parts)
        val sources = sized.groupBy((i, _) => _group(i).orElse(_source(i).map(_._1)).getOrElse(i.identity)).toVector.sortBy(_._1)
          .map((_, same) => same.sortBy((i, _) => (_source(i).fold("")(_._1), _source(i).flatMap(_._2).fold(0)(_._1), i.identity)))
        val entries = if (brief || sources.size > _listed_sources) _packed(sources.flatten, limit) else sources.flatMap(_packed(_, limit))
        entries.map(_entry(relation, _, brief))
      }
    }.sortBy(a => (a.relation, a.source.getOrElse(""), a.id))
  }

  private def _evidence_bytes(item: Item): Int = _evidence_json(item, Vector.empty).noSpaces.getBytes(UTF_8).length

  private def _packed(items: Vector[(Item, Int)], limit: Int): Vector[Vector[(Item, Int)]] =
    items.foldLeft(Vector.empty[(Vector[(Item, Int)], Int)]) { case (saved, value @ (_, bytes)) => saved.lastOption match {
      case Some((values, sum)) if sum + bytes <= limit => saved.init :+ (values :+ value, sum + bytes)
      case _ => saved :+ (Vector(value), bytes)
    } }.map(_._1)

  private def _entry(relation: String, sized: Vector[(Item, Int)], brief: Boolean): Available = {
    val sorted = sized.map(_._1)
    val sources = sorted.flatMap(_source(_).map(_._1)).distinct
    val source = Option.when(sources.size == 1)(sources.head)
    val groups = sorted.flatMap(_group).distinct
    val names = sorted.flatMap(i => i.fact match {
      case Fact.Symbol(name, _, _) => Vector(name).filterNot(source.contains)
      case Fact.Excerpt(_, content) => i.extension.toVector.flatMap(e => e.value.hcursor.get[Vector[String]]("names").toOption.toVector.flatten ++
        e.value.hcursor.get[String]("declaration").toOption ++ e.value.hcursor.get[Vector[String]]("declarations").toOption.toVector.flatten)
      case Fact.Action(title, _) => Vector(title)
      case _ => Vector.empty
    }).distinct
    val shown = if (groups.nonEmpty) groups else names
    val named = if (brief) 1 else 4
    val about = if (shown.size <= named) shown.mkString(", ") else shown.take(named).mkString(", ") + " and " + (shown.size - named) + " more"
    Available(relation.take(1) + _digest(sorted.map(_.identity).mkString("\u0000")), relation, source,
      if (brief || source.isEmpty) Vector.empty else sorted.flatMap(_source(_).flatMap(_._2)).distinct,
      if (sources.size <= 1) about else sorted.size.toString + " facts in " + sources.size + " files from " + sources.head + " to " + sources.last +
        (if (about.isEmpty) "" else ": " + about),
      sized.map(_._2).sum, sorted.flatMap(_.serves).distinct.sorted, sorted.map(_.identity),
      if (relation == "link") WorkflowEvidenceSplit.linkLocations(sorted) else Vector.empty)
  }

  /** Facts of many sources that are requested together. */
  private def _group(item: Item): Option[String] = item.extension.flatMap(_.value.hcursor.get[String]("group").toOption)

  private def _text(value: String): io.circe.Json = io.circe.Json.fromString(value)
  /** The conditions are left out when they are all of the input. */
  private def _serves_json(values: Vector[String], all: Vector[String]): Vector[(String, io.circe.Json)] =
    Option.when(all.nonEmpty && values.toSet != all.toSet)("for" -> io.circe.Json.fromValues(values.map(_text))).toVector
  private def _evidence_json(item: Item, all: Vector[String]): io.circe.Json = io.circe.Json.obj((Vector("evidence" -> _text(item.identity)) ++
    _serves_json(item.serves, all) ++ Vector("origin" -> _text(item.origin.toString), "fact" -> WorkflowEvidenceForm.factJson(item.fact)) ++
    item.extension.map(e => "about" -> e.value))*)

  /** The supplied items that show changed lines of a file, and the number of changed lines without one. */
  private def _shown(change: FileChange, supplied: Vector[Item]): (ChangedSource, Vector[String]) = {
    // The candidate has the added lines. A removed line is shown only by an item that carries its text.
    val added = change.hunks.flatMap(_.added).distinct
    val removed = change.hunks.flatMap(_.removed).distinct
    def _holds_(item: Item, line: Int): Boolean = item.fact match {
      case Fact.Excerpt(location, _) => location.range.exists(r => r.firstLine <= line && line <= r.lastLine)
      case _: Fact.File => true
      case _ => false
    }
    val items = supplied.filter(i => _source(i).exists(_._1 == change.path)).map(i => i -> WorkflowEvidenceSelection.removedLines(i).toSet)
    def _carries_(item: Item, texts: Set[(Int, String)], line: (Int, String)): Boolean = texts(line) || (item.fact match {
      case Fact.Removed(_, content) => ("\n" + content.text + "\n").contains("\n" + line._2 + "\n")
      case _ => false
    })
    val shown = items.filter((i, texts) => added.exists(_holds_(i, _)) || removed.exists(_carries_(i, texts, _)))
    _changed_source(change).copy(hidden = added.count(line => !shown.exists((i, _) => _holds_(i, line))) +
      removed.count(line => !shown.exists((i, texts) => _carries_(i, texts, line)))) -> shown.map(_._1.identity)
  }

  private def _manifest(request: FirstRequest, state: Reduced, budget: Budget, brief: Boolean): Manifest = {
    val available = _available(state.available, budget, brief)
    val gaps = _withheld(request.collection.request.requirements, available, state.available.filterNot(i => request.judged(i.identity)))
    Manifest(request.changed.map(_shown(_, state.supplied)), _judged(request.collection, state.supplied, gaps), available, state.repeated, gaps)
  }

  private def _judged(collection: Collection, supplied: Vector[Item], withheld: Vector[Gap]): Vector[(String, Sufficiency)] =
    WorkflowEvidenceForm.assess(collection.copy(items = supplied, gaps = collection.gaps ++ withheld))

  /** A condition that names evidence cannot be decided while the evidence is only available. */
  private def _withheld(requirements: Vector[Requirement], lines: Vector[Available], items: Vector[Item]): Vector[Gap] = {
    val known = items.map(i => i.identity -> i).toMap
    requirements.flatMap { requirement =>
      val ids = lines.filter(_.items.flatMap(known.get).exists(_named_by(Vector(requirement), _))).map(_.id)
      Option.when(ids.nonEmpty)(Gap(requirement.identity, None, GapReason.Withheld,
        "the condition names evidence that must be requested: " + ids.mkString(", ")))
    }
  }

  /** Every item that a manifest can name. */
  private def _known(collection: Collection): Map[String, Item] =
    (collection.items ++ collection.items.flatMap(WorkflowEvidenceSelection.contextOf)).map(i => i.identity -> i).toMap

  private def _render(request: FirstRequest, manifest: Manifest, state: Reduced): String = {
    import io.circe.Json
    val collection = request.collection
    val all = collection.request.requirements.map(_.identity)
    val states = manifest.conditions.toMap
    // A gap that several conditions share is written once.
    val open = collection.gaps ++ manifest.withheld
    val gaps = open.map(g => (g.reason, g.detail, g.effect, g.files)).distinct.map { case key @ (reason, detail, effect, files) =>
      val serves = open.filter(g => (g.reason, g.detail, g.effect, g.files) == key).map(_.requirement).distinct
      Json.obj((Vector("gap" -> _text(reason.toString), "detail" -> _text(detail)) ++ _serves_json(serves, all))*)
    }
    Json.obj("task" -> _text(collection.request.task.toString), "candidate" -> _text(collection.request.candidate.revision),
      "conditions" -> Json.fromValues(collection.request.requirements.map(r => Json.obj("id" -> _text(r.identity), "text" -> _text(r.description),
        "decidable" -> Json.fromBoolean(states.get(r.identity).contains(Sufficiency.Sufficient))))),
      "evidence" -> Json.fromValues(state.supplied.map(_evidence_json(_, all))), "gaps" -> Json.fromValues(gaps),
      "manifest" -> Json.obj("changed" -> Json.fromValues(manifest.changed.map((c, shown) => Json.obj(("path" -> _text(c.path)) +:
          ("state" -> _text(c.state)) +: (Option.when(shown.isEmpty)("shown" -> Json.False) ++
            Option.when(shown.nonEmpty && c.hidden > 0)("changedLinesNotShown" -> Json.fromInt(c.hidden))).toVector*))),
        "available" -> Json.fromValues(manifest.available.map(a => Json.obj((Vector("id" -> _text(a.id), "kind" -> _text(a.relation)) ++
          a.source.map(s => "source" -> _text(s)) ++ Option.when(a.lines.nonEmpty)("lines" -> _text(a.lines.take(_listed_sources).map((x, y) =>
            if (x == y) x.toString else x.toString + "-" + y).mkString(",") +
            (if (a.lines.size > _listed_sources) " and " + (a.lines.size - _listed_sources) + " more" else ""))) ++ Option.when(a.description.nonEmpty)("about" -> _text(a.description)) ++
          Vector("bytes" -> Json.fromInt(a.bytes)) ++
          Option.when(a.links.nonEmpty)("links" -> Json.fromValues(a.links)) ++
          a.groupResult.map("groupResult" -> _) ++ _serves_json(a.serves, all))*))),
        "repeated" -> Json.fromValues(manifest.repeated.map((a, b) => Json.obj("evidence" -> _text(a), "within" -> _text(b)))))).noSpaces
  }

  /** The facts of the first round: what decides, and what a requirement mentions. A repair also starts with
    * the declarations that its failure leads to. */
  def offered(collection: Collection): Vector[Item] = {
    val task = collection.request.task
    collection.items.filter(i => decisive(task, i) || _named_by(collection.request.requirements, i) ||
      task != TaskKind.Review && _relation(i) != "change" && _relation(i) != "outline")
  }

  /** Builds the first input within the budget and leaves room for a follow-up. An input that stays too large
    * is refused with its measured size, so that the work can be split. */
  def prepareFirst(request: FirstRequest, budget: Budget): Either[Unfit, FirstInput] =
    prepareFirst(request, budget, offered(request.collection))

  def prepareFirst(request: FirstRequest, budget: Budget, items: Vector[Item]): Either[Unfit, FirstInput] = {
    // The list of what is not included must not push out an input that fits with a brief one.
    def _built_(state: Reduced): (Manifest, String) = {
      val full = _built_as_(state, false)
      if (_measured_(full._2).isRight) full else {
        val brief = _built_as_(state, true)
        if (brief._2.length < full._2.length) brief else full
      }
    }
    def _built_as_(state: Reduced, brief: Boolean): (Manifest, String) = {
      val manifest = _manifest(request, state, budget, brief)
      manifest -> _render(request, manifest, state)
    }
    def _measured_(text: String): Either[Unfit, Int] = _check(budget, budget.firstRoom, Vector(request.instructions, text))
    val denied = WorkflowEvidenceSelection.unauthorized(request.collection.items, request.collection.request.candidate, request.index, request.changed)
    if (denied.nonEmpty) Left(Unfit.Unauthorized(denied))
    else {
      val state = reduce(request.collection, items, s => _measured_(_built_(s)._2).isRight)
      val (manifest, text) = _built_(state)
      _measured_(text).map(bytes => FirstInput(request.collection.request.candidate, text, bytes, budget, state.supplied.map(_.identity),
        manifest, state.steps, state.supplied))
    }
  }

  /** One answered request. `ids` are the entries of the manifest that it supplies. It belongs to one candidate and
    * one first input, because equal evidence of two candidates has equal IDs. */
  final case class Followup(encoded: String, bytes: Int, ids: Vector[String], candidate: Candidate, first: String)

  /** Resolves one request for entries of the manifest on the same candidate. `earlier` holds the answered requests
    * of the same work. They count for the judgement and are carried like the first input. `retained` tells that the
    * provider still has the earlier rounds, so they are not sent again. */
  def followupById(first: FirstInput, request: FirstRequest, candidate: Candidate, ids: Vector[String],
    instructions: String, retained: Boolean = false, earlier: Vector[Followup] = Vector.empty): Either[String, Followup] =
    _followup_content(first, request, candidate, ids, earlier).flatMap { followup =>
      val carried = if (retained) Vector.empty else first.text +: earlier.map(_.encoded)
      checkRound(first.budget, instructions +: carried :+ followup.encoded).left.map(_.reason)
        .map(bytes => followup.copy(bytes = bytes))
    }

  private def _followup_content(first: FirstInput, request: FirstRequest, candidate: Candidate, ids: Vector[String],
    earlier: Vector[Followup], withheld: Set[String] = Set.empty): Either[String, Followup] = {
    val collection = request.collection
    val lines = first.manifest.available.map(a => a.id -> a).toMap
    val origin = _digest(first.text)
    if (candidate != first.candidate || collection.request.candidate != candidate || earlier.exists(e => e.candidate != candidate || e.first != origin))
      Left("crossed-context")
    else if (ids.isEmpty) Left("invalid-range")
    else if (ids.distinct != ids || ids.exists(id => earlier.exists(_.ids.contains(id)))) Left("duplicate-evidence")
    else {
      val (listed, named) = ids.partition(lines.contains)
      val wanted = listed.flatMap(id => lines(id).items)
      val known = _known(collection)
      val selected = wanted.flatMap(known.get)
      if (wanted.exists(!known.contains(_))) Left("source-unavailable")
      else for {
        nameditems <- named.foldLeft(Right(Vector.empty[Item]): Either[String, Vector[Item]]) { (prior, id) =>
          prior.flatMap(rows => _resolved(request, id).map(rows :+ _))
        }
        bodies <- selected.foldLeft(Right(Vector.empty[Item]): Either[String, Vector[Item]]) { (prior, item) =>
          prior.flatMap(rows => _listed_evidence(request, candidate, item).map(rows :+ _))
        }
        items = (bodies ++ nameditems).distinctBy(_.identity)
        _ <- Either.cond(items.forall(i =>
          _relation(i) != WorkflowEvidenceSplit.groupDetailRelation || WorkflowEvidenceSplit.validGroupDetail(i)),
          (), "source-unavailable")
        _ <- Either.cond(WorkflowEvidenceSelection.unauthorized(items, candidate, request.index, request.changed).isEmpty,
          (), "unauthorized-evidence")
        _ <- Either.cond(!_repeated_definitions(first, items, earlier), (), "duplicate-evidence")
        result = {
          val answered = earlier.flatMap(_.ids) ++ ids
          val rest = first.manifest.available.filterNot(a => answered.contains(a.id))
          val gaps = _withheld(collection.request.requirements, rest, rest.flatMap(_.items).flatMap(known.get).filterNot(i => request.judged(i.identity)))
          // The first input counts as sent, including facts that stand for repeated ones.
          val requested = answered.flatMap(lines.get).flatMap(_.items).distinct.filterNot(first.supplied.contains)
          val judged = _judged(collection, first.evidence ++ requested.flatMap(known.get), gaps)
          val all = collection.request.requirements.map(_.identity)
          val packet = io.circe.Json.obj("candidate" -> _text(candidate.revision), "requested" -> io.circe.Json.fromValues(ids.map(_text)),
            "conditions" -> io.circe.Json.fromValues(judged.map((id, state) => io.circe.Json.obj("id" -> _text(id),
              "decidable" -> io.circe.Json.fromBoolean(state == Sufficiency.Sufficient && !withheld(id))))),
            "evidence" -> io.circe.Json.fromValues(items.map(_evidence_json(_, all)))).noSpaces
          Followup(packet, packet.getBytes(UTF_8).length, ids, candidate, origin)
        }
      } yield result
    }
  }

  private val _too_large = Set("declaration-line-limit", "input-byte-limit-exceeded", "input-token-limit-exceeded")

  /** Like `followupById`, but a request that is too large as a whole gets the entries that fit, in the requested order.
    * The second value names the others. Their conditions stay open. */
  def followupFitting(first: FirstInput, request: FirstRequest, candidate: Candidate, ids: Vector[String],
    instructions: String): Either[String, (Followup, Vector[String])] = {
    def _supply_(chosen: Vector[String]) = followupById(first, request, candidate, chosen, instructions)
    _supply_(ids) match {
      case Left(reason) if _too_large(reason) =>
        val chosen = ids.foldLeft(Vector.empty[String])((kept, id) => if (_supply_(kept :+ id).isRight) kept :+ id else kept)
        if (chosen.isEmpty) Left(reason) else _supply_(chosen).map(_ -> ids.filterNot(chosen.contains))
      case answer => answer.map(_ -> Vector.empty)
    }
  }

  /** Fit the actual second send, including its omitted-ID list and any carried first prompt.
    * Named acceptance evidence is offered first. Size is checked by the caller's final renderer. */
  private[admission] def fitReviewFollowup[A](first: FirstInput, request: FirstRequest, ids: Vector[String], criterion: String)(
    render: (Followup, Vector[String]) => Either[String, A]): Either[String, A] = {
    val listed = first.manifest.available.map(_.id).toSet
    val named = namedEntries(first, request).toSet
    val groupDetails = first.manifest.available.flatMap(a => a.groupResult.map(a.id -> _)).toMap
    val priorities = ids.filter(id => named(id) || !listed(id) || groupDetails.contains(id)).toSet
    def _build_(selected: Vector[String]): Either[String, A] = {
      val omitted = ids.filterNot(selected.contains)
      // The manifest accounts for missing listed evidence. A missing direct source request also leaves its criterion open.
      val withheld = if (omitted.exists(id => !listed(id))) Set(criterion) else Set.empty[String]
      _followup_content(first, request, first.candidate, selected, Vector.empty, withheld)
        .flatMap(render(_, omitted))
    }
    _build_(ids) match {
      case Left("followup-input-limit-exceeded") =>
        val ordered = ids.filter(priorities).sortBy(id => groupDetails.get(id).fold(2)(WorkflowEvidenceSplit.groupDetailPriority)) ++
          ids.filterNot(priorities)
        val kept = ordered.foldLeft(Vector.empty[String]) { (selected, id) =>
          val next = ids.filter(candidateId => selected.contains(candidateId) || candidateId == id)
          if (_build_(next).isRight) next else selected
        }
        if (kept.isEmpty) Left("followup-input-limit-exceeded") else _build_(kept)
      case answer => answer
    }
  }

  private val _named_source = "(?:[a-z]+:)?([^:]+):([0-9]{1,7})(?:-([0-9]{1,7}))?".r
  private val _named_symbol = "(?:definition:)?([A-Za-z_][A-Za-z0-9_.]*)".r
  private val _resolved_lines = 400
  private val _definition_body = "definition-body"

  def resolvedLineLimit: Int = _resolved_lines

  private def _definition_source(index: Index, definition: WorkflowEvidenceSelection.Definition):
    Either[String, (WorkflowEvidenceSelection.Source, Fact.Excerpt)] = {
    val declaration = definition.declaration
    for {
      source <- index.source(definition.path).toRight("source-unavailable")
      _ <- Either.cond(declaration.firstLine >= 1 && declaration.lastLine >= declaration.firstLine &&
        declaration.lastLine <= source.lines.size, (), "range-unavailable")
      _ <- Either.cond(declaration.lastLine - declaration.firstLine < _resolved_lines, (), "declaration-line-limit")
    } yield source -> source.excerpt(declaration.firstLine, declaration.lastLine)
  }

  private def _listed_evidence(request: FirstRequest, candidate: Candidate, item: Item): Either[String, Item] = item.fact match {
    case Fact.Symbol(name, signature, Some(Location(path, Some(range)))) =>
      for {
        _ <- Either.cond(item.candidate == candidate, (), "unauthorized-evidence")
        source <- request.index.source(path).toRight("source-unavailable")
        _ <- Either.cond(item.extension.flatMap(_.value.hcursor.get[String]("blob").toOption).forall(_ == source.file.blob),
          (), "unauthorized-evidence")
        declaration <- source.declaration(range.firstLine, name)
          .filter(d => d.lastLine == range.lastLine && d.signature == signature.text).toRight("range-unavailable")
        full <- _definition_source(request.index, WorkflowEvidenceSelection.Definition(path, declaration))
      } yield item.copy(fact = full._2, extension = Some(WorkflowEvidenceSelection.confirmed(_definition_body, source.file.blob)))
    case _ => Right(item)
  }

  private def _repeated_definitions(first: FirstInput, items: Vector[Item], earlier: Vector[Followup]): Boolean = {
    def _body_(item: Item): Boolean = item.extension.exists(_.value.hcursor.get[String]("relation").contains(_definition_body))
    def _facts_(followup: Followup): Vector[(Json, Boolean)] = io.circe.parser.parse(followup.encoded).toOption.toVector
      .flatMap(_.hcursor.get[Vector[Json]]("evidence").toOption.toVector.flatten)
      .flatMap(row => row.hcursor.downField("fact").focus.map(_ ->
        row.hcursor.downField("about").get[String]("relation").contains(_definition_body)))
    val prior = earlier.flatMap(_facts_)
    items.indices.exists { index =>
      val item = items(index)
      item.fact match {
        case Fact.Excerpt(location, content) =>
          val fact = WorkflowEvidenceForm.factJson(item.fact)
          val body = _body_(item)
          prior.exists((saved, definition) => (body || definition) && fact == saved) ||
            items.take(index).exists(other => (body || _body_(other)) && other.fact == item.fact) ||
            (body && first.evidence.exists(_.fact match {
              case Fact.File(path, whole) => path == location.source && location.range.exists(range =>
                WorkflowEvidenceSelection.linesOf(whole.text).slice(range.firstLine - 1, range.lastLine).mkString("\n") == content.text)
              case other => other == item.fact
            }))
        case _ => false
      }
    }
  }

  private def _named_definition(index: Index, name: String): Option[WorkflowEvidenceSelection.Definition] = {
    val found = index.named(name.split('.').last).filter(d => d.declaration.name == name || d.declaration.qualified == name ||
      d.declaration.qualified.endsWith("." + name))
    found match {
      case Vector(value) => Some(value)
      case _ => None
    }
  }

  /** Independent findings can name additional definitions without making their lines editable. */
  private[admission] def reviewFindingDefinitions(findings: Vector[String], sources: Either[String, Index],
    maximumBytes: Int): Vector[Json] = {
    val names = findings.flatMap(finding => _qualified_finding_reference.findAllIn(finding).toVector).distinct
    reviewNamedDefinitions(names, sources, maximumBytes)
  }

  def reviewNamedDefinitions(names: Vector[String], sources: Either[String, Index], maximumBytes: Int): Vector[Json] = {
    val (rows, _) = names.take(10).foldLeft((Vector.empty[Json], maximumBytes)) { case ((kept, room), name) =>
      val material = for {
        index <- sources
        definition <- _named_definition(index, name).toRight("declaration-unavailable-or-ambiguous")
        source <- index.source(definition.path).toRight("source-unavailable")
        declaration = definition.declaration
        _ <- Either.cond(declaration.lastLine - declaration.firstLine < _resolved_lines, (), "declaration-line-limit")
        body <- reviewSourceRange(source, declaration.firstLine, declaration.lastLine, room)
        row = Json.obj("name" -> _text(name), "path" -> _text(definition.path), "blob" -> _text(source.file.blob),
          "firstLine" -> Json.fromInt(declaration.firstLine), "lastLine" -> Json.fromInt(declaration.lastLine), "text" -> _text(body))
        bytes = row.noSpaces.getBytes(UTF_8).length
        _ <- Either.cond(bytes <= room, (), "diagnostic-limit-exceeded")
      } yield row -> bytes
      material match {
        case Right((row, bytes)) => (kept :+ row, room - bytes)
        case Left(reason) =>
          val unavailable = Json.obj("name" -> _text(name), "unavailable" -> _text(reason))
          (kept :+ unavailable, (room - unavailable.noSpaces.getBytes(UTF_8).length).max(0))
      }
    }
    rows ++ Option.when(names.size > 10)(Json.obj("unavailable" -> _text("declaration-count-limit"))).toVector
  }

  def reviewSourceRange(source: WorkflowEvidenceSelection.Source, firstLine: Int, lastLine: Int,
    maximumBytes: Int): Either[String, String] = for {
    _ <- Either.cond(firstLine >= 1 && lastLine >= firstLine && lastLine - firstLine < _resolved_lines,
      (), "invalid-source-range")
    _ <- Either.cond(lastLine <= source.lines.size, (), "source-range-unavailable")
    lines = source.lines.slice(firstLine - 1, lastLine)
    _ <- Either.cond(lines.foldLeft(0L)((size, line) => size + line.length + 1) <= maximumBytes.toLong + 1,
      (), "diagnostic-limit-exceeded")
    text = source.excerpt(firstLine, lastLine).content.text
    _ <- Either.cond(text.getBytes(UTF_8).length <= maximumBytes, (), "diagnostic-limit-exceeded")
    _ <- Either.cond(GoalPhaseReviewMaterial.maySupply(text), (), "sensitive-content-omitted")
  } yield text

  /** A name that the manifest does not list, but that means one place in the files that this work may read. */
  def resolvable(request: FirstRequest, id: String): Boolean = id match {
    case _named_source(path, first, last) => _source_location(request.index, path, first, last).nonEmpty
    case _named_symbol(name) => _named_definition(request.index, name).nonEmpty
    case _ => false
  }

  private def _source_location(index: Index, path: String, first: String, last: String):
    Option[(WorkflowEvidenceSelection.Source, Int, Int)] = {
    val from = first.toInt
    val until = Option(last).fold(from)(_.toInt)
    index.source(path).filter(s => from >= 1 && from <= until && until <= s.lines.size && until - from < _resolved_lines)
      .map(source => (source, from, until))
  }

  private def _resolved(request: FirstRequest, id: String): Either[String, Item] = {
    val collection = request.collection
    def _item_(fact: Fact, source: WorkflowEvidenceSelection.Source): Item = Item(id, collection.request.requirements.map(_.identity),
      WorkflowEvidenceForm.Origin.ToolFact, collection.request.candidate, fact, Some(WorkflowEvidenceSelection.confirmed("requested", source.file.blob)))
    id match {
      case _named_source(path, first, last) =>
        _source_location(request.index, path, first, last).toRight("unknown-evidence")
          .map((source, from, until) => _item_(source.excerpt(from, until), source))
      case _named_symbol(name) =>
        _named_definition(request.index, name).toRight("unknown-evidence").flatMap(_definition_source(request.index, _))
          .map((source, fact) => _item_(fact, source).copy(extension =
            Some(WorkflowEvidenceSelection.confirmed(_definition_body, source.file.blob))))
      case _ => Left("unknown-evidence")
    }
  }

  /** The entries of the manifest that a condition names. */
  def namedEntries(first: FirstInput, request: FirstRequest): Vector[String] = {
    val known = _known(request.collection)
    first.manifest.available.filter(_.items.filterNot(request.judged).flatMap(known.get).exists(_named_by(request.collection.request.requirements, _))).map(_.id)
  }

  /** Every condition can be decided from the first input, or after one request for the entries that they name. */
  def decidable(first: FirstInput): Boolean = first.manifest.conditions.forall(_._2 == Sufficiency.Sufficient)
  def closable(first: FirstInput, request: FirstRequest, instructions: String): Boolean = decidable(first) || {
    val ids = namedEntries(first, request)
    followupById(first, request, first.candidate, ids, instructions).exists(followup => undecided(followup.encoded).exists(_.isEmpty))
  }

  /** Selected evidence beside the source ranges of a repair. Only the ranges may be edited. */
  final case class RepairEvidence(ranges: Vector[(String, Int, Int)], packet: io.circe.Json, decision: io.circe.Json)

  private val _repair_use = "Facts of the candidate for context. Edit only inside sourceRanges. Request other lines of the candidate files by their line numbers, " +
    "or evidence of the list available by its ids."
  /** The list of a repair is small, because the reserve of the first round also carries the answer. */
  private val _repair_available_bytes = 4000

  /** Evidence that a repair can request by id. Each entry names its place, so an answer needs no other record. */
  private def _repair_available(first: FirstInput): Vector[io.circe.Json] = first.manifest.available
    .filter(entry => entry.source.nonEmpty && entry.lines.nonEmpty).map(entry => io.circe.Json.obj("id" -> _text(entry.id), "path" -> _text(entry.source.get),
      "lines" -> io.circe.Json.fromValues(entry.lines.map((start, end) => io.circe.Json.arr(io.circe.Json.fromInt(start), io.circe.Json.fromInt(end))))))
    .foldLeft((Vector.empty[io.circe.Json], 0)) { case ((kept, size), entry) =>
      val next = size + entry.noSpaces.getBytes(UTF_8).length + 1
      if (next > _repair_available_bytes) (kept, size) else (kept :+ entry, next)
    }._1

  /** `owned` are the files whose excerpts become source ranges, so that their text is sent once. `stated` tells
    * which evidence the rest of the request already states. */
  def repairEvidence(first: FirstInput, request: FirstRequest, owned: Set[String], cause: String,
    stated: String => Boolean = _ => false): RepairEvidence = {
    val known = _known(request.collection)
    val ranges = first.supplied.flatMap(known.get).flatMap(item => item.fact match {
      case Fact.Excerpt(WorkflowEvidenceForm.Location(path, Some(range)), _) if owned(path) => Some(item.identity -> (path, range.firstLine, range.lastLine))
      case _ => None
    }).toMap
    val source = io.circe.parser.parse(first.text).toOption.map(_.hcursor)
    def _rows_(name: String): Vector[io.circe.Json] = source.flatMap(_.get[Vector[io.circe.Json]](name).toOption).getOrElse(Vector.empty)
    val evidence = _rows_("evidence").filterNot(_.hcursor.get[String]("evidence").exists(stated)).map { row =>
      row.hcursor.get[String]("evidence").toOption.flatMap(ranges.get).fold(row)((path, start, end) =>
        row.mapObject(_.remove("fact").add("sourceRange", _text(path + ":" + start + "-" + end))))
    }
    RepairEvidence(first.supplied.flatMap(ranges.get), io.circe.Json.obj("use" -> _text(_repair_use), "conditions" -> io.circe.Json.fromValues(_rows_("conditions")),
      "evidence" -> io.circe.Json.fromValues(evidence), "gaps" -> io.circe.Json.fromValues(_rows_("gaps")),
      "available" -> io.circe.Json.fromValues(_repair_available(first))), decision(first, cause))
  }

  /** Facts beside a request never move it from the local model to a larger route. */
  def prepareAddition(request: FirstRequest, limit: Int): Either[Unfit, FirstInput] =
    prepareFirst(request, if (request.instructions.getBytes(UTF_8).length > localInputBytes) Budget.free(limit)
      else Budget.local.copy(inputBytes = math.min(limit, localInputBytes)))

  /** The smaller budget is tried first, so that the local model can take the input. An input that decides every
    * condition needs no follow-up, so it may use the reserve when it does not fit otherwise. */
  def prepareRepair(request: FirstRequest, limit: Int): Either[Unfit, FirstInput] = {
    val local = Budget.local.copy(inputBytes = math.min(limit, localInputBytes))
    val free = Budget.free(limit)
    prepareFirst(request, local).orElse(prepareFirst(request, free)).left.flatMap { unfit =>
      prepareFirst(request, free.copy(reserveBytes = 0)).toOption.filter(decidable).toRight(unfit)
    }
  }

  /** What was decided about the evidence of one input. It is kept with the attempt and holds no source text. */
  def decision(first: FirstInput, cause: String): io.circe.Json = io.circe.Json.obj("status" -> _text("selected"),
    "cause" -> _text(cause), "candidate" -> _text(first.candidate.revision), "limitBytes" -> io.circe.Json.fromInt(first.budget.inputBytes),
    "inputBytes" -> io.circe.Json.fromInt(first.bytes), "supplied" -> io.circe.Json.fromInt(first.supplied.size),
    "available" -> io.circe.Json.fromInt(first.manifest.available.size),
    "reductions" -> io.circe.Json.fromValues(first.reductions.map(r => _text(r.toString))),
    "undecided" -> io.circe.Json.fromValues(first.manifest.conditions.filterNot(_._2 == Sufficiency.Sufficient).map(c => _text(c._1))))
  /** Ordinary input is used, because no evidence could be selected. */
  def noDecision(cause: String, reason: String): io.circe.Json =
    io.circe.Json.obj("status" -> _text("ordinary-input"), "cause" -> _text(cause), "reason" -> _text(reason))

  /** The conditions that an encoded first input or follow-up marks as not decidable. */
  def undecided(encoded: String): Option[Vector[String]] = io.circe.parser.parse(encoded).toOption.flatMap(undecided)
  def undecided(encoded: io.circe.Json): Option[Vector[String]] = for {
    rows <- encoded.hcursor.get[Vector[io.circe.Json]]("conditions").toOption
    states = rows.flatMap(row => for {
      id <- row.hcursor.get[String]("id").toOption
      state <- row.hcursor.get[Boolean]("decidable").toOption
    } yield id -> state)
    if states.size == rows.size
  } yield states.filterNot(_._2).map(_._1)

  /** The start of `expected` when it is complete and unique in these lines. */
  private def _only_within(text: String, expected: String, first: Int, last: Int): Option[Int] = {
    val lines = text.split("\n", -1)
    val offset = lines.take(first - 1).map(_.length + 1).sum
    val part = lines.slice(first - 1, last).mkString("\n")
    val start = part.indexOf(expected)
    Option.when(start >= 0 && part.indexOf(expected, start + 1) < 0)(offset + start)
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
            else if (text.indexOf(edit.expected, start + 1) < 0) Right((edit, start, start + edit.expected.length))
            else edit.lines.flatMap((first, last) => _only_within(text, edit.expected, first, last)).toRight("ambiguous-edit")
              .map(found => (edit, found, found + edit.expected.length))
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
