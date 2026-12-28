package org.simplemodeling.textus.smworkflow.admission

/** Facts to compare bounded AI inputs with: the size of earlier inputs, the
  * paired compiler cases, and the agreement of sbt and BSP diagnostics.
  * It reads nothing, runs nothing and decides no route.
  * @since   Dec. 25, 2026
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowEvidenceBaseline {
  enum WorkKind(val wire: String) {
    case ReviewStep extends WorkKind("review-step")
    case ReviewPhase extends WorkKind("review-phase")
    case RepairStep extends WorkKind("repair-step")
  }

  /** UTF-8 bytes of the parts of one issued input. `checks` is what the input says
    * about its checks: the check facts of a review, or the retained output of a failed check. */
  final case class Size(diff: Long, changedFiles: Long, unchangedOwnedFiles: Long, contract: Long, checks: Long) {
    def total: Long = diff + changedFiles + unchangedOwnedFiles + contract + checks
    def withoutCompleteFiles: Long = diff + contract + checks
  }

  enum Material {
    case Retained(size: Size)
    case Unavailable(reason: String)
  }

  final case class FrozenCase(identity: String, kind: WorkKind, step: String, candidate: String, material: Material)

  final case class Spread(minimum: Long, median: Long, maximum: Long)
  final case class Summary(kind: WorkKind, cases: Int, unavailable: Vector[String], diff: Option[Spread],
    changedFiles: Option[Spread], unchangedOwnedFiles: Option[Spread], contract: Option[Spread],
    checks: Option[Spread])

  def bytes(text: String): Long = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong

  /** Measures one input. `fileBytes` holds the size of every file of the candidate.
    * A changed path without a size was deleted and has no complete file. */
  def measure(diff: String, changedPaths: Vector[String], ownedPaths: Vector[String],
    fileBytes: Vector[(String, Long)], contract: String, checks: String): Size = {
    val changed = changedPaths.toSet
    def _owned_(path: String): Boolean = ownedPaths.exists(owned => path == owned ||
      path.startsWith(owned.stripSuffix("/") + "/"))
    Size(bytes(diff), fileBytes.filter(x => changed(x._1)).map(_._2).sum,
      fileBytes.filter(x => !changed(x._1) && _owned_(x._1)).map(_._2).sum, bytes(contract), bytes(checks))
  }

  def summarize(cases: Vector[FrozenCase]): Vector[Summary] =
    WorkKind.values.toVector.flatMap { kind =>
      val selected = cases.filter(_.kind == kind)
      val sizes = selected.map(_.material).collect { case Material.Retained(size) => size }
      Option.when(selected.nonEmpty)(Summary(kind, selected.size,
        selected.collect { case FrozenCase(identity, _, _, _, Material.Unavailable(_)) => identity },
        _spread(sizes.map(_.diff)), _spread(sizes.map(_.changedFiles)), _spread(sizes.map(_.unchangedOwnedFiles)),
        _spread(sizes.map(_.contract)), _spread(sizes.map(_.checks))))
    }

  private def _spread(values: Vector[Long]): Option[Spread] =
    Option.when(values.nonEmpty) {
      val sorted = values.sorted
      Spread(sorted.head, sorted((sorted.size - 1) / 2), sorted.last)
    }

  // The frozen cases with selected evidence. A replay sends nothing, so it never shows an answer of a model.

  enum Route(val wire: String) {
    case Local extends Route("local")
    case Free extends Route("free")
  }

  /** A first input that was built for one limit. `followup` tells that a condition needs one more request. */
  final case class First(limit: Int, bytes: Int, followup: Boolean)

  /** One replayed case. `contract` is everything that is sent beside the evidence, and `parts` holds the evidence of each
    * part of a split alone. `gap` names why no evidence was collected. */
  final case class Replay(identity: String, cause: String, contract: Int, firsts: Vector[First], parts: Vector[Int],
    gap: Option[String])

  enum Placement {
    case Suitable(route: Route, followup: Boolean)
    /** The number of requests. Each one carries the contract. */
    case Split(requests: Int)
    case Outside(reason: String)
  }

  /** The one class of a case. The local model comes before the free route, and one request before several. */
  def place(replay: Replay, local: GoalPhaseBoundedContext.Budget, free: GoalPhaseBoundedContext.Budget): Placement = {
    def _suitable_(route: Route, budget: GoalPhaseBoundedContext.Budget): Option[Placement] =
      _fitting(replay, budget).sortBy(_.followup).headOption.map(first => Placement.Suitable(route, first.followup))
    val room = free.firstRoom - replay.contract
    replay.gap.map(Placement.Outside(_)).orElse(_suitable_(Route.Local, local)).orElse(_suitable_(Route.Free, free)).getOrElse {
      if (replay.parts.isEmpty) Placement.Outside("no-part-to-split")
      else if (replay.parts.exists(_ > room)) Placement.Outside("one-part-exceeds-the-limit")
      else Placement.Split(_requests(replay.parts, room))
    }
  }

  private def _fitting(replay: Replay, budget: GoalPhaseBoundedContext.Budget): Vector[First] =
    replay.firsts.filter(first => first.limit == budget.inputBytes && first.bytes <= budget.firstRoom)

  /** Puts each part into the first request that has room, the largest part first. */
  private def _requests(parts: Vector[Int], room: Int): Int = parts.sortBy(-_).foldLeft(Vector.empty[Int]) { (used, part) =>
    used.indexWhere(_ + part <= room) match {
      case -1 => used :+ part
      case i => used.updated(i, used(i) + part)
    }
  }.size

  /** Cases that fit a budget and no longer fit a larger one. A replay with such a case is not reliable. */
  def lost(replays: Vector[Replay], smaller: GoalPhaseBoundedContext.Budget, larger: GoalPhaseBoundedContext.Budget): Vector[String] =
    replays.filter(value => _fitting(value, smaller).nonEmpty && _fitting(value, larger).isEmpty).map(_.identity)

  /** The classes of one cause. `missing` names cases without a replay. They count in `cases`. */
  final case class Distribution(cause: String, cases: Int, missing: Vector[String], placements: Vector[(Placement, Int)])

  /** `cases` holds the identity and the cause of every frozen case. */
  def distribute(cases: Vector[(String, String)], replays: Vector[Replay], local: GoalPhaseBoundedContext.Budget,
    free: GoalPhaseBoundedContext.Budget): Vector[Distribution] = {
    val known = replays.map(value => value.identity -> value).toMap
    cases.map(_._2).distinct.map { cause =>
      val selected = cases.filter(_._2 == cause).map(_._1)
      val placed = selected.flatMap(known.get).map(place(_, local, free))
      Distribution(cause, selected.size, selected.filterNot(known.contains), placed.distinct.map(value => value -> placed.count(_ == value)))
    }
  }

  /** One request that was really sent. An unknown measurement stays empty and is never read as zero. */
  final case class Attempt(identity: String, route: Route, ordinal: Int, accepted: Boolean, tokens: Option[Long], millis: Option[Long])

  /** `tokens` and `millis` are the sums over all attempts, also failed ones, or `None` when one of them is unknown. */
  final case class Cohort(cause: String, route: Route, eligible: Int, attempted: Int, acceptedFirst: Int, accepted: Int,
    tokens: Option[Long], millis: Option[Long]) {
    def tokensPerAcceptance: Option[Long] = tokens.filter(_ => accepted > 0).map(_ / accepted)
    def millisPerAcceptance: Option[Long] = millis.filter(_ => accepted > 0).map(_ / accepted)
  }

  /** Every cause with every route, also without an attempt or an acceptance. `resolved` names the cases that a deterministic
    * tool settled. They are in no cohort. */
  def cohorts(cases: Vector[(String, String)], attempts: Vector[Attempt], resolved: Set[String]): Vector[Cohort] = {
    val eligible = cases.filterNot(value => resolved(value._1))
    def _sum_(values: Vector[Option[Long]]): Option[Long] = Option.when(values.nonEmpty && values.forall(_.nonEmpty))(values.flatten.sum)
    for {
      cause <- eligible.map(_._2).distinct
      route <- Route.values.toVector
      identities = eligible.filter(_._2 == cause).map(_._1)
      sent = attempts.filter(value => value.route == route && identities.contains(value.identity))
      accepted = sent.filter(_.accepted)
    } yield Cohort(cause, route, identities.size, sent.map(_.identity).distinct.size,
      accepted.filter(_.ordinal == 1).map(_.identity).distinct.size, accepted.map(_.identity).distinct.size,
      _sum_(sent.map(_.tokens)), _sum_(sent.map(_.millis)))
  }

  enum Decision(val wire: String) {
    /** The earlier input stays, because the evidence lowered the quality. */
    case Retain extends Decision("retain")
    case Enable extends Decision("enable")
    case Investigate extends Decision("investigate")
  }

  /** `fitting` counts the cases of the cohort whose input fits the route. `quality` is empty while it is not known
    * whether known findings stay detectable. */
  def decide(cohort: Cohort, fitting: Int, quality: Option[Boolean]): Decision = quality match {
    case Some(false) => Decision.Retain
    case Some(true) if cohort.accepted > 0 && fitting > 0 => Decision.Enable
    case _ => Decision.Investigate
  }

  /** One row of the opportunity log. `opportunity` names the decision and `continuation` the work that followed from it.
    * `attempt` names the evaluation or the call of a provider that the row belongs to. */
  final case class RouteEvent(session: String, opportunity: String, continuation: Option[String], attempt: Option[String],
    candidate: String, route: String, event: String, reason: String, at: java.time.Instant)
  /** Issued work that the Session keeps, in the order of its revisions. `tried` names the requests and attempts that its
    * text calls tried before it was issued. `reason` is the reason in the same text. */
  final case class RetainedWork(session: String, identity: String, kind: WorkKind, candidate: String, revision: Long,
    tried: Vector[String], reason: Option[String])

  /** A call of a provider. A launch is no answer, and an answer is no accepted result. */
  final case class Launch(attempt: String, route: String, answered: Boolean)
  /** One work with every decision that led to it. `reasons` are the refusals in the order of the log. */
  final case class Joined(work: RetainedWork, opportunities: Vector[String], events: Int, launches: Vector[Launch],
    reasons: Vector[String], candidates: Vector[String], first: Option[java.time.Instant], last: Option[java.time.Instant]) {
    /** The first refusal explains the work. The log can hold a general label for it that the text of the work explains. */
    def reason: Option[String] = reasons.headOption.filter(_ != unclassifiedReason).orElse(work.reason).orElse(reasons.headOption)
    def lostInLog: Boolean = work.reason.nonEmpty && reasons.headOption.contains(unclassifiedReason)
  }
  /** Works of one Session without any event that follow each other. The missing rows lie between the two times. */
  final case class Silence(session: String, after: Option[java.time.Instant], before: Option[java.time.Instant], works: Vector[String])
  /** `unmatched` are opportunities for AI without a work, and `repeated` counts equal rows that were read again. */
  final case class Reconciliation(joined: Vector[Joined], unmatched: Vector[(String, String)], repeated: Int, silences: Vector[Silence])

  val unclassifiedReason = "provider-reason-unclassified"
  private val _refusals = Set("not-dispatched", "launch-unconfirmed", "outcome-unknown", "result")
  private val _dispatch_route = "included-ai"
  private val _ai_routes = Set(_dispatch_route, "local-ollama", "openai-daily", "openai-prepaid-credit", "claude-code", "codex")
  private val _admitted_reason = "included-provider-result"

  /** Joins the log with the retained work of the same Session. A row belongs to the work that it names. Otherwise it
    * belongs to the first work that calls its request or attempt tried before. One opportunity can lead to several works.
    * A row that names no work follows the first other row of its opportunity. */
  def reconcile(events: Vector[RouteEvent], works: Vector[RetainedWork]): Reconciliation = {
    val rows = events.distinct
    val ordered = works.distinctBy(w => (w.session, w.identity)).sortBy(w => (w.session, w.revision, w.identity))
    val direct = ordered.map(w => (w.session, w.identity) -> w).toMap
    val tried = ordered.reverse.flatMap(w => w.tried.map(name => (w.session, name) -> w)).toMap
    def _owner_(row: RouteEvent): Option[RetainedWork] = {
      val names = (row.continuation.toVector ++ row.attempt :+ row.opportunity).distinct.map(row.session -> _)
      names.flatMap(direct.get).headOption.orElse(names.flatMap(tried.get).minByOption(_.revision))
    }
    val owned = rows.groupBy(e => (e.session, e.opportunity)).toVector.flatMap { (_, same) =>
      val owners = same.sortBy(_.at).map(row => row -> _owner_(row))
      val first = owners.flatMap(_._2).headOption
      owners.map((row, owner) => row -> owner.orElse(first))
    }
    val grouped = owned.collect { case (row, Some(work)) => (work.session, work.identity) -> row }.groupMap(_._1)(_._2)
    val joined = ordered.map { work =>
      val own = grouped.getOrElse((work.session, work.identity), Vector.empty).sortBy(_.at)
      val launches = own.filter(e => e.event == "launched" && e.attempt.nonEmpty).distinctBy(_.attempt).map(e =>
        Launch(e.attempt.get, e.route, own.exists(o => o.attempt == e.attempt && o.event == "route-result" && o.reason == "completed")))
      Joined(work, own.map(_.opportunity).distinct.sorted, own.size, launches,
        own.filter(e => _refusals(e.event) && e.route == _dispatch_route && e.reason != _admitted_reason).map(_.reason).distinct,
        own.map(_.candidate).distinct, own.headOption.map(_.at), own.lastOption.map(_.at))
    }
    // An opportunity that only deterministic tools examined is no case for AI.
    Reconciliation(joined, owned.collect { case (row, None) if _ai_routes(row.route) => row.session -> row.opportunity }.distinct.sorted,
      events.size - rows.size, _silences(joined))
  }

  private def _silences(joined: Vector[Joined]): Vector[Silence] =
    joined.groupBy(_.work.session).toVector.sortBy(_._1).flatMap { (session, works) =>
      val runs = works.indices.filter(i => works(i).events == 0 && (i == 0 || works(i - 1).events > 0))
      runs.map { start =>
        val run = works.drop(start).takeWhile(_.events == 0)
        Silence(session, works.lift(start - 1).flatMap(_.last), works.lift(start + run.size).flatMap(_.first), run.map(_.work.identity))
      }
    }

  /** The usage of launched attempts. `unknown` have no settlement, and `foreign` settlements belong to no attempt here.
    * The total is known only when no attempt is unknown. */
  final case class Usage(settled: Vector[String], unknown: Vector[String], foreign: Vector[String], known: Long) {
    def total: Option[Long] = Option.when(unknown.isEmpty)(known)
  }
  def usage(launches: Vector[Launch], settlements: Vector[(String, Long)]): Usage = {
    val attempts = launches.map(_.attempt).distinct
    val tokens = settlements.toMap
    val (settled, unknown) = attempts.partition(tokens.contains)
    Usage(settled, unknown, settlements.map(_._1).distinct.filterNot(attempts.contains), settled.map(tokens).sum)
  }

  enum CompilerOperation {
    case Compile, TestCompile
  }
  enum CauseScope {
    case Local, SharedDefinition
  }

  /** One recorded compiler failure. The same identity is used with and without added evidence. */
  final case class CompilerCase(identity: String, operation: CompilerOperation, cause: CauseScope,
    candidate: String, diagnostics: Vector[CompilerParity.Diagnostic])

  /** The combinations that the cases leave open. A shared definition counts only with several diagnostics. */
  def uncovered(cases: Vector[CompilerCase]): Vector[(CompilerOperation, CauseScope)] = for {
    operation <- CompilerOperation.values.toVector
    cause <- CauseScope.values.toVector
    if !cases.exists(x => x.operation == operation && x.cause == cause &&
      x.diagnostics.size >= (if (cause == CauseScope.SharedDefinition) 2 else 1))
  } yield operation -> cause

  /** BSP diagnostics as extra evidence next to the sbt verdict. The sbt verdict
    * and its diagnostics stay authoritative in every case. */
  object CompilerParity {
    enum Severity {
      case Error, Warning, Information
    }
    /** `source` is relative to the checkout and `line` is 1-based. */
    final case class Diagnostic(source: String, line: Int, severity: Severity, message: String)

    enum Verdict {
      case Succeeded
      case Failed
      case Unavailable(reason: String)
    }

    /** One compile request on one connection. A connection serves one checkout. */
    final case class Run(connection: String, request: String, candidate: String, targets: Vector[String])

    enum Event(val connection: String) {
      case Published(from: String, request: Option[String], target: String, source: String, reset: Boolean,
        diagnostics: Vector[Diagnostic]) extends Event(from)
      case Completed(from: String, request: String, succeeded: Boolean) extends Event(from)
      case TargetsChanged(from: String, targets: Vector[String]) extends Event(from)
      case TimedOut(from: String, request: String) extends Event(from)
    }

    enum Ignored {
      case OtherConnection, OtherRequest, OtherTarget, Late
    }

    final case class Collected(run: Run, verdict: Verdict, diagnostics: Vector[Diagnostic], ignored: Vector[Ignored])

    private final case class SourceReport(target: String, source: String, diagnostics: Vector[Diagnostic])
    private final case class Progress(verdict: Option[Verdict], reports: Vector[SourceReport], ignored: Vector[Ignored])

    /** Reads the notifications of one request in the order of arrival. Evidence
      * of a run that did not end normally on its own candidate is discarded. */
    def collect(run: Run, events: Vector[Event], observedCandidate: String): Collected = {
      def _ignore_(state: Progress, reason: Ignored): Progress = state.copy(ignored = state.ignored :+ reason)
      val end = events.foldLeft(Progress(None, Vector.empty, Vector.empty)) { (state, event) =>
        if (event.connection != run.connection) _ignore_(state, Ignored.OtherConnection)
        else event match {
          case Event.Published(_, request, _, _, _, _) if request.exists(_ != run.request) =>
            _ignore_(state, Ignored.OtherRequest)
          case Event.Published(_, _, target, _, _, _) if !run.targets.contains(target) =>
            _ignore_(state, Ignored.OtherTarget)
          case Event.Published(_, _, target, source, reset, diagnostics) =>
            if (state.verdict.nonEmpty) _ignore_(state, Ignored.Late)
            else {
              val kept = if (reset) state.reports.filterNot(x => x.target == target && x.source == source)
                else state.reports
              state.copy(reports = kept :+ SourceReport(target, source, diagnostics))
            }
          case Event.Completed(_, request, _) if request != run.request => _ignore_(state, Ignored.OtherRequest)
          case Event.Completed(_, _, succeeded) =>
            if (state.verdict.nonEmpty) _ignore_(state, Ignored.Late)
            else state.copy(verdict = Some(if (succeeded) Verdict.Succeeded else Verdict.Failed))
          case Event.TimedOut(_, request) if request != run.request => _ignore_(state, Ignored.OtherRequest)
          case Event.TimedOut(_, _) =>
            if (state.verdict.nonEmpty) _ignore_(state, Ignored.Late)
            else state.copy(verdict = Some(Verdict.Unavailable("timeout")))
          case Event.TargetsChanged(_, targets) =>
            if (targets.exists(run.targets.contains)) state.copy(verdict = Some(Verdict.Unavailable("targets-changed")))
            else _ignore_(state, Ignored.OtherTarget)
        }
      }
      val verdict = if (observedCandidate != run.candidate) Verdict.Unavailable("candidate-changed")
        else end.verdict.getOrElse(Verdict.Unavailable("no-result"))
      val diagnostics = verdict match {
        case Verdict.Unavailable(_) => Vector.empty
        case _ => end.reports.flatMap(_.diagnostics)
      }
      Collected(run, verdict, diagnostics, end.ignored)
    }

    final case class Moved(sbt: Diagnostic, bsp: Diagnostic)
    final case class Comparison(verdict: Verdict, matched: Vector[Diagnostic], moved: Vector[Moved],
      sbtOnly: Vector[Diagnostic], bspOnly: Vector[Diagnostic], bspVerdict: Verdict) {
      def agrees: Boolean = verdict == bspVerdict && moved.isEmpty && sbtOnly.isEmpty && bspOnly.isEmpty
    }

    /** `verdict` is the sbt verdict. BSP evidence only adds discrepancies to it. */
    def compare(verdict: Verdict, diagnostics: Vector[Diagnostic], bsp: Collected): Comparison = {
      type Pairs = (Vector[(Diagnostic, Diagnostic)], Vector[Diagnostic], Vector[Diagnostic])
      def _pair_(left: Vector[Diagnostic], right: Vector[Diagnostic],
        same: (Diagnostic, Diagnostic) => Boolean): Pairs =
        left.foldLeft((Vector.empty, Vector.empty, right): Pairs) { case ((pairs, unpaired, open), value) =>
          open.indexWhere(same(value, _)) match {
            case -1 => (pairs, unpaired :+ value, open)
            case i => (pairs :+ (value -> open(i)), unpaired, open.patch(i, Nil, 1))
          }
        }
      val (matched, unmatched, open) = _pair_(diagnostics, bsp.diagnostics, (a, b) => a.line == b.line && _same(a, b))
      val (moved, sbtonly, bsponly) = _pair_(unmatched, open, _same)
      Comparison(verdict, matched.map(_._1), moved.map(Moved(_, _)), sbtonly, bsponly, bsp.verdict)
    }

    /** One renderer can add the source line and markers to the message of the other. */
    private def _same(left: Diagnostic, right: Diagnostic): Boolean = {
      val a = normalized(left.message)
      val b = normalized(right.message)
      left.source == right.source && left.severity == right.severity && a.nonEmpty && b.nonEmpty &&
        (_contains_words(a, b) || _contains_words(b, a))
    }

    private def _contains_words(text: String, part: String): Boolean = {
      def _word_(index: Int): Boolean = text.lift(index).exists(c => c.isLetterOrDigit || c == '_')
      Iterator.iterate(text.indexOf(part))(i => text.indexOf(part, i + 1)).takeWhile(_ >= 0).exists { start =>
        val end = start + part.length
        !(_word_(start - 1) && _word_(start)) && !(_word_(end - 1) && _word_(end))
      }
    }

    def normalized(message: String): String = message.replaceAll("\u001b\\[[0-9;]*[A-Za-z]", "")
      .linesIterator.map(_.trim.stripPrefix("[error]").trim.replaceFirst("^(?:[0-9]+ *)?\\|", ""))
      .mkString(" ").trim.replaceAll("\\s+", " ")
  }
}
