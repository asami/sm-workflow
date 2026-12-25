package org.simplemodeling.textus.smworkflow.admission

/** Facts to compare bounded AI inputs with: the size of earlier inputs, the
  * paired compiler cases, and the agreement of sbt and BSP diagnostics.
  * It reads nothing, runs nothing and decides no route.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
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
