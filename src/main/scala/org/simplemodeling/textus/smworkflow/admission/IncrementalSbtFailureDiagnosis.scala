package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*

/** Read-only extraction from the actual retained check, never a command or a
  * causal classifier. Line locators address the original, unmodified capture.
  * @since   Oct. 25, 2026
  *  version Oct. 26, 2026
  *  version Nov. 21, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object IncrementalSbtFailureDiagnosis {
  final case class Location(file: String, line: Int, column: Option[Int])
  final case class Assertion(expected: String, actual: String)
  final case class Occurrence(stream: String, firstLine: Int, lastLine: Int,
    contextFirstLine: Int, contextLastLine: Int, context: String, omittedCharacters: Int,
    precedingSuiteHeader: Option[String], test: Option[String], compilerProject: Option[String], compilerConfiguration: Option[String],
    location: Option[Location], assertion: Option[Assertion], causes: Vector[String], stack: Vector[String])
  final case class Group(kind: String, message: String, occurrences: Vector[Occurrence],
    occurrenceCount: Int, omittedOccurrences: Int, grouping: String = "exact-text-not-causal")
  final case class Source(stream: String, textStatus: String, retainedLines: Int,
    fullDetail: String, sourceLoss: String)
  final case class BlockedSelection(project: Option[String], configuration: String,
    disposition: String = "not-executed-because-compilation-failed")
  final case class Execution(status: String, scope: String, testsRun: Option[Long],
    failedTests: Option[Long], completedSuites: Option[Int], compilationBlocked: Vector[BlockedSelection])
  final case class View(check: String, operation: String, sourceRevision: String,
    candidate: GoalPhaseOrderedProgression.Snapshot, termination: String, exitCode: Option[Int],
    extractionSource: String, coverage: String, sources: Vector[Source],
    groups: Vector[Group], omittedGroups: Int, testExecution: Execution)
  given Encoder[Location] = deriveEncoder
  given Decoder[Location] = deriveDecoder
  given Encoder[Assertion] = deriveEncoder
  given Decoder[Assertion] = deriveDecoder
  given Encoder[Occurrence] = deriveEncoder
  given Decoder[Occurrence] = deriveDecoder
  given Encoder[Group] = deriveEncoder
  given Decoder[Group] = deriveDecoder
  given Encoder[Source] = deriveEncoder
  given Decoder[Source] = deriveDecoder
  given Encoder[BlockedSelection] = deriveEncoder
  given Decoder[BlockedSelection] = deriveDecoder
  given Encoder[Execution] = deriveEncoder
  given Decoder[Execution] = deriveDecoder
  given Encoder[View] = deriveEncoder
  given Decoder[View] = deriveDecoder

  // Display policy only. The original captures and line references remain
  // available; omitted display content never becomes lost source or PASS.
  private val _groups = 24
  private val _occurrences = 8
  private val _context = 4096
  /** One compiler message can quote a long expression. A cut message would stop the repair. */
  private val _compiler_context = 16384
  private val _ansi = "\u001b\\[[0-9;]*[A-Za-z]".r
  private val _scala3 = "^--.*?: (.+\\.scala):(\\d+):(\\d+).*$".r
  private val _scala2 = "^(.+\\.scala):(\\d+):(?:(\\d+):)?\\s*(.*)$".r
  private val _frame = "^(?:at |.*\\bat )[^ ]+.*\\([^)]*:[0-9]+\\).*$".r
  private val _task = "^\\((?:(.+?) / )?(Compile|Test) / (?:compile|compileIncremental)\\) Compilation failed.*$".r
  private val _total = "^Total number of tests run: ([0-9]+).*$".r
  private val _counts = "^Tests: succeeded ([0-9]+), failed ([0-9]+),.*$".r
  private val _suites = "^Suites: completed ([0-9]+), aborted ([0-9]+).*$".r
  private val _expected = "(?is).*expected:\\s*(.*?)\\s*(?:\\n|;)\\s*actual:\\s*(.*)".r
  private val _assertion_site = "^.+ \\(([A-Za-z_][A-Za-z0-9_$]*\\.scala):([0-9]+)\\)\\s*$".r
  private val _compiler_code = "^-- \\[(E[0-9]+)\\].*$".r

  def trendFindings(view: View): Vector[String] = {
    if (view.omittedGroups != 0 || view.sources.exists(_.sourceLoss != "none-observed")) Vector.empty
    else {
      val groups = view.groups.filterNot(_.kind == "compilation-failure")
      val findings = groups.flatMap(group => group.occurrences.map(_trend_finding(view.check, group, _)))
      if (groups.exists(_.omittedOccurrences != 0) || findings.exists(_.isEmpty)) Vector.empty
      else findings.flatten.distinct
    }
  }

  private def _trend_finding(check: String, group: Group, occurrence: Occurrence): Option[String] = {
    val detail = if (occurrence.omittedCharacters != 0) None else group.kind match {
      case "test-failure" => for {
        suite <- occurrence.precedingSuiteHeader
        test <- occurrence.test.filter(_.nonEmpty)
        line <- _lines(occurrence.context).lift(occurrence.firstLine - occurrence.contextFirstLine + 1)
        site <- _plain(line).trim match {
          case _assertion_site(file, n) if suite.split("\\.").last + ".scala" == file => _number(n)
          case _ => None
        }
      } yield Vector(suite, test, site.toString)
      case "compiler-error" => for {
        location <- occurrence.location
        code <- group.message match {
          case _compiler_code(value) => Some(value)
          case _ => None
        }
        offset = location.file.lastIndexOf("/src/")
        source <- Option.when(offset >= 0)(location.file.drop(offset + 1))
      } yield Vector(code, source, location.line.toString, location.column.fold("")(_.toString))
      case _ => None
    }
    detail.map(parts => "validation-diagnostic:" + Json.arr((Vector(check, group.kind) ++ parts).map(Json.fromString)*).noSpaces)
  }

  private def _plain(value: String): String =
    _ansi.replaceAllIn(value, "").replaceFirst("^\\[(?:info|error|warn|debug)\\] ?", "")
  private def _lines(value: String): Vector[String] =
    if (value.isEmpty) Vector.empty else value.split("\\r?\\n", -1).toVector
  private def _number(value: String): Option[Int] = value.toIntOption.filter(_ > 0)
  private def _location(value: String): Option[Location] = value match {
    case _scala3(file, line, column) => _number(line).map(Location(file, _, _number(column)))
    case _scala2(file, line, column, _) => _number(line).map(Location(file, _, Option(column).flatMap(_number)))
    case _ => None
  }
  private def _kind(value: String, original: String, lintcheck: Boolean): Option[String] =
    if (original.startsWith("[warn]")) None
    else if (original.startsWith("[error]") && _location(value).nonEmpty) Some("compiler-error")
    else if (value.contains("*** FAILED ***")) Some("test-failure")
    else if (value.contains("*** ABORTED ***")) Some("suite-abort")
    else if (value.contains("*** CANCELED ***")) Some("test-cancellation")
    else if (_task.matches(value)) Some("compilation-failure")
    // Test output can quote lint text, so only a lint check reports lint diagnostics.
    else if (!lintcheck) None
    else if (value.contains("disposition=AFFECTED_BLOCKER") && value.contains(" rule=")) Some("lint-violation")
    // Scalafix prints the proposed change as a diff that starts with the absolute source path.
    else if (value.startsWith("--- /") && value.endsWith(".scala")) Some("lint-rewrite")
    else None

  private def _extract(stream: String, raw: Vector[String],
    lintcheck: Boolean): Vector[(String, String, Occurrence)] = {
    val lines = raw.map(_plain)
    val anchors = lines.indices.flatMap(i => _kind(lines(i), raw(i), lintcheck).map(i -> _)).toVector
    anchors.zipWithIndex.map { case ((start, kind), ordinal) =>
      val next = anchors.lift(ordinal + 1).map(_._1).getOrElse(lines.size)
      // Warnings that stand between or after the lines of an error are not a part of it.
      val end = if (kind != "compiler-error") next
        else (next - 1 to start by -1).find(raw(_).startsWith("[error]")).fold(next)(_ + 1)
      val block = lines.slice(start, end)
      // Compiler evidence sidecars can occupy a preceding physical line.
      // The diagnostic must fit before its bounded context can be used for edits.
      val before = if (kind == "compiler-error") start else math.max(0, start - 2)
      // Other lines between them stay as empty lines, so the line numbers still fit the context.
      val context = raw.slice(before, end).map(line => if (kind != "compiler-error" || line.startsWith("[error]")) line else "").mkString("\n")
      // Suite attribution is deliberately absent unless a rendered ScalaTest
      // suite header is available. Parallel/unscoped output remains ambiguous.
      val suite = lines.lift(lines.lastIndexWhere(x => (x.endsWith("Spec:") || x.endsWith("Suite:")) &&
        x.matches("[A-Za-z_][A-Za-z0-9_.$]*(?:Spec|Suite):"), start - 1))
      val configuration = block.collectFirst { case _task(_, c) => c }
      val project = block.collectFirst { case _task(p, _) if p != null => p }
      val assertion = block.mkString("\n") match {
        case _expected(expected, actual) => Some(Assertion(expected.trim.take(_context), actual.trim.take(_context)))
        case _ => None
      }
      val limit = if (kind == "compiler-error") _compiler_context else _context
      val occurrence = Occurrence(stream, start + 1, end, before + 1, end,
        context.take(limit), math.max(0, context.length - limit), suite.map(_.dropRight(1)),
        Option.when(kind.startsWith("test-"))(lines(start).replaceAll("\\*\\*\\*.*", "").stripPrefix("- ").trim),
        project, configuration, _location(lines(start)), assertion,
        block.filter(x => x.startsWith("Caused by:") || x.startsWith("Cause:")).take(8).map(_.take(512)),
        block.filter(x => _frame.matches(x.trim)).take(8).map(_.take(512)))
      (kind, block.mkString("\n"), occurrence)
    }
  }

  def selected(payload: GoalPhaseNativeValidation.Payload): Vector[View] =
    payload.receipts.flatMap { receipt =>
      payload.selected.find(_.identity == receipt.identity).filter(check =>
        !check.carLint && !RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.kind))
        .map(check => extract(receipt, check.kind, payload.sourceRevision, payload.candidate))
    }

  def extract(receipt: RepositorySyncNativeMergeValidation.Receipt, kind: WorkflowSbtValidation.Kind,
    revision: String, candidate: GoalPhaseOrderedProgression.Snapshot,
    remainingTestsSelected: Boolean = false): View = {
    val retained = receipt.managedSbt.flatMap(_.diagnosis)
    if (retained.nonEmpty && receipt.processObservation.isEmpty)
      return retained.get.copy(sourceRevision = revision)
    val captures = Vector("stdout" -> receipt.stdout, "stderr" -> receipt.stderr)
    val sources = captures.map { case (stream, text) =>
      val raw = receipt.processObservation.map(p => if (stream == "stdout") p.stdout else p.stderr)
      val status = raw.map(WorkflowSbtCapture.text(_).textStatus).getOrElse("legacy-completeness-unknown")
      Source(stream, status, _lines(text).size, "retained-check-capture",
        if (raw.exists(_.truncated)) "truncated" else if (status == "unavailable") "undecodable"
        else if (raw.nonEmpty) "none-observed" else "unknown")
    }
    val observations = captures.flatMap { case (stream, text) => _extract(stream, _lines(text), kind == WorkflowSbtValidation.Kind.FixCheck) }
    // Group only byte-identical rendered blocks within the same stream. Never
    // infer common causation or merge an unattributed report with console text.
    val grouped = observations.groupBy { case (kind, text, occurrence) => (kind, text, occurrence.stream) }
    val ordered = grouped.toVector.sortBy { case ((_, _, stream), values) =>
      (if (stream == "stdout") 0 else 1, values.head._3.firstLine)
    }
    val groups = ordered.take(_groups).map { case ((kind, text, _), values) =>
      Group(kind, text.linesIterator.nextOption().getOrElse("").take(512),
        values.take(_occurrences).map(_._3), values.size, math.max(0, values.size - _occurrences))
    }
    val plain = captures.flatMap(x => _lines(x._2).map(_plain))
    val totals = plain.collect { case _total(n) => n.toLongOption }.flatten
    val failed = plain.collect { case _counts(_, n) => n.toLongOption }.flatten
    val suites = plain.collect { case _suites(n, _) => n.toIntOption }.flatten
    val verified = receipt.sbt.flatMap(_.selection)
    // Multiple aggregate summaries cannot be summed without an attributable
    // project/run identity. Retain the raw lines; counts then remain unknown.
    def unique[A](values: Vector[A]): Option[A] = Option.when(values.size == 1)(values.head)
    val commonCoverage = receipt.common.flatMap(a => Option(a.evidence).flatMap(_.coverage))
    val testsRun = commonCoverage.flatMap(_.executed).orElse(verified.map(_.testsRun)).orElse(unique(totals))
    // A batch owner may know that this Compile precedes selected test checks.
    // Raw Compile callers retain tests-not-selected; actual execution evidence
    // still takes precedence over compilation blocking in a mixed run.
    val requestedTests = remainingTestsSelected || kind == WorkflowSbtValidation.Kind.Test || kind == WorkflowSbtValidation.Kind.TestOnly
    val blocked = if (requestedTests) plain.collect { case _task(project, configuration) =>
      BlockedSelection(Option(project), configuration)
    }.distinct else Vector.empty
    val execution = if (!requestedTests) "tests-not-selected"
      else if (testsRun.exists(_ > 0) || totals.exists(_ > 0) ||
          observations.exists(x => x._1 == "test-failure" || x._1 == "test-cancellation")) "executed-tests-observed"
      else if (blocked.nonEmpty) "not-executed-because-compilation-failed"
      else "unknown"
    View(receipt.identity, kind.wire, revision, candidate, receipt.termination, receipt.exitCode,
      "retained-console-capture", if (observations.isEmpty) "no-recognized-diagnostic" else "recognized-patterns-only",
      sources, groups, math.max(0, ordered.size - _groups),
      Execution(execution, if (blocked.nonEmpty) "failed-compilation-task-only; other-project-execution-unknown" else "reported-summary-only",
        testsRun, unique(failed), verified.map(_.completedSuites).orElse(unique(suites)), blocked))
  }

  /** One failed test, from a structured report or from the console. `site` is
    * the failing assertion, or the first call in the suite for an exception.
    * `calls` are the printed stack frames, nearest first. */
  final case class FailedTest(suite: String, test: String, message: String, assertion: Option[Assertion],
    site: Option[TestSite], calls: Vector[TestSite], source: FailedTestSource)
  /** `owner` is the class of the stack frame. Console assertions do not name one. */
  final case class TestSite(file: String, line: Int, owner: Option[String])
  enum FailedTestSource {
    case Report, Console
  }
  /** `started` is the time at which sbt began the suite. */
  final case class TestReport(suite: String, started: Option[String], failures: Vector[FailedTest])

  /** Where a file name of tool output is in the candidate. */
  enum SourceResolution {
    case Found(path: String)
    /** One file has this name, but the class belongs to another package. */
    case Unconfirmed(path: String)
    case Ambiguous(paths: Vector[String])
    case Absent
  }

  private val _message_limit = 8192
  private val _named_site = "^(?:.* )?\\(([A-Za-z_][A-Za-z0-9_$]*\\.scala):([0-9]+)\\)\\s*$".r
  private val _stack_site = "^\\s*at ([A-Za-z_][A-Za-z0-9_.$]*)\\.[^.(]+\\(([A-Za-z_][A-Za-z0-9_$]*\\.scala):([0-9]+)\\)\\s*$".r
  // A message can span lines without indentation and can contain a diff.
  private val _console_test = "^\\s*- \\S.*".r
  private val _console_note = "^\\s+\\+ [A-Z].*".r
  private val _console_suite = "^[A-Za-z_][A-Za-z0-9_.$]*(?:Spec|Suite|Test):$".r
  private val _console_end = "^(?:Run completed in [0-9].*|Failed tests:)$".r
  private val _not_equal = Vector(" did not equal ", " was not equal to ")

  /** Suites that sbt names after a failed test run. Some checks print nothing else. */
  def failedSuites(output: String): Vector[String] = {
    val lines = _lines(output).map(_plain)
    lines.indices.filter(i => Set("Failed tests:", "Error during tests:")(lines(i).trim)).toVector
      .flatMap(i => lines.drop(i + 1).takeWhile(_.startsWith("\t")).map(_.trim))
      .filter(_.matches("[A-Za-z_][A-Za-z0-9_$]*(?:\\.[A-Za-z_][A-Za-z0-9_$]*)*")).distinct
  }

  /** Reads one JUnit XML report of sbt. A document type is refused. */
  def testReport(xml: String): Either[String, TestReport] = {
    import javax.xml.stream.{XMLInputFactory, XMLStreamConstants}
    val factory = XMLInputFactory.newInstance()
    factory.setProperty(XMLInputFactory.SUPPORT_DTD, false)
    factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    try {
      val reader = factory.createXMLStreamReader(new java.io.StringReader(xml))
      try {
        def _attribute_(name: String): Option[String] = Option(reader.getAttributeValue(null, name)).filter(_.nonEmpty)
        var suite = Option.empty[String]
        var started = Option.empty[String]
        var testname = Option.empty[(String, String)]
        val failures = Vector.newBuilder[FailedTest]
        while (reader.hasNext) reader.next() match {
          case XMLStreamConstants.DTD => throw new IllegalArgumentException("a document type is not admitted")
          case XMLStreamConstants.START_ELEMENT => reader.getLocalName match {
            case "testsuite" if suite.isEmpty =>
              suite = _attribute_("name")
              started = _attribute_("timestamp")
            case "testcase" => testname = for {
                owner <- _attribute_("classname").orElse(suite)
                name <- _attribute_("name")
              } yield owner -> name
            case "failure" | "error" =>
              val summary = _attribute_("message").getOrElse("")
              val detail = reader.getElementText
              testname.foreach { case (owner, name) => failures += _reported_failure(owner, name, summary, detail) }
            case _ => ()
          }
          case _ => ()
        }
        suite.map(TestReport(_, started, failures.result())).toRight("The report names no suite")
      } finally reader.close()
    } catch {
      case scala.util.control.NonFatal(e) => Left("The test report is unreadable: " + e.getClass.getSimpleName)
    }
  }

  private def _reported_failure(suite: String, test: String, summary: String, detail: String): FailedTest = {
    // The attribute loses its line breaks, so the message comes from the stack text.
    val lines = _lines(detail)
    val head = lines.takeWhile(x => !_stack_site.matches(x) && !x.trim.startsWith("at ")).mkString("\n")
    val message = "^[A-Za-z_][A-Za-z0-9_.$]*(?:Exception|Error)(?:: ?|$)".r.replaceFirstIn(head, "")
    _failed_test(suite, test, if (message.trim.isEmpty) summary else message, _stack_sites(lines), None, FailedTestSource.Report)
  }

  private def _stack_sites(lines: Vector[String]): Vector[TestSite] = lines.collect {
    case _stack_site(owner, file, line) => _number(line).map(TestSite(file, _, Some(owner)))
  }.flatten

  private def _failed_test(suite: String, test: String, message: String, stack: Vector[TestSite],
    named: Option[TestSite], source: FailedTestSource): FailedTest = {
    def _suite_frame_(site: TestSite): Boolean = site.owner.exists(owner => owner == suite || owner.startsWith(suite + "$") ||
      owner.endsWith("." + suite) || owner.contains("." + suite + "$"))
    FailedTest(suite, test, message.trim.take(_message_limit), _test_assertion(message),
      named.orElse(stack.find(_suite_frame_)), stack, source)
  }

  private def _test_assertion(message: String): Option[Assertion] = message match {
    case _expected(expected, actual) => Some(Assertion(expected.trim.take(_context), actual.trim.take(_context)))
    case _ => _not_equal.filter(message.contains(_)) match {
      // A value can contain the words of the matcher. Then the two sides are unknown.
      case Vector(words) if message.indexOf(words) == message.lastIndexOf(words) =>
        val (actual, expected) = message.splitAt(message.indexOf(words))
        Some(Assertion(expected.stripPrefix(words).replaceFirst("\\s*\\([A-Za-z0-9_$]+\\.scala:[0-9]+\\)\\s*$", "").trim.take(_context),
          actual.trim.take(_context)))
      case _ => None
    }
  }

  /** Failed tests of the ScalaTest console output, with a site when the console prints one. */
  def consoleFailures(output: String): Vector[FailedTest] = {
    val lines = _lines(output).map(_plain)
    lines.indices.filter(i => lines(i).contains("*** FAILED ***") && _console_test.matches(lines(i))).toVector.map { i =>
      val before = lines.take(i).reverseIterator.takeWhile(!_console_suite.matches(_)).toVector
      val suite = lines.lift(i - before.size - 1).fold("")(_.dropRight(1))
      val scope = before.find(x => x.nonEmpty && !x.head.isWhitespace && !_console_test.matches(x)).getOrElse("")
      val name = lines(i).replaceAll("\\*\\*\\*.*", "").trim.stripPrefix("- ").trim
      val block = lines.drop(i + 1).takeWhile(x => !_console_test.matches(x) && !_console_note.matches(x) &&
        !_console_suite.matches(x) && !_console_end.matches(x))
      val message = block.takeWhile(x => !_stack_site.matches(x) && x.trim != "...")
      val end = message.indexWhere(_named_site.matches(_))
      val text = if (end < 0) message else message.take(end + 1)
      val named = text.lastOption.collect { case _named_site(file, line) => _number(line).map(TestSite(file, _, None)) }.flatten
      _failed_test(suite, (scope + " " + name).trim, text.map(_.trim).mkString("\n"), _stack_sites(block), named,
        FailedTestSource.Console)
    }
  }

  /** Reports win for the suites they cover, so that one failure is not counted twice.
    * sbt overwrites reports in each run. A report is used only when this run names
    * its suite as failed and it holds the failures that the console shows for it.
    * sbt names full suites. Without those names, the console entry must belong to one report only. */
  def failedTests(output: String, reports: Vector[TestReport]): Vector[FailedTest] = {
    val console = consoleFailures(output)
    val named = failedSuites(output)
    def _same_name_(left: String, right: String, separator: String): Boolean = left.nonEmpty && right.nonEmpty &&
      (left == right || left.endsWith(separator + right) || right.endsWith(separator + left))
    def _printed_(report: TestReport): Vector[FailedTest] = console.filter(x => _same_name_(x.suite, report.suite, "."))
    def _failed_(report: TestReport): Boolean =
      if (named.nonEmpty) named.contains(report.suite)
      else _printed_(report).exists(x => reports.map(_.suite).distinct.count(_same_name_(x.suite, _, ".")) == 1)
    val current = reports.filter { report =>
      val printed = _printed_(report)
      report.failures.nonEmpty && _failed_(report) &&
        printed.forall(x => report.failures.exists(y => _same_name_(x.test, y.test, " ")))
    }
    val covered = current.flatMap(_printed_)
    current.flatMap(_.failures) ++ console.filterNot(covered.contains(_))
  }

  /** Matches a file of tool output to the paths of the candidate. Full paths match
    * by their end. A bare name needs one file, and its class decides between several. */
  def resolveSource(file: String, owner: Option[String], paths: Vector[String]): SourceResolution =
    _source_candidates(file, owner, paths) match {
      case (_, Vector(path)) => SourceResolution.Found(path)
      case (Vector(), _) => SourceResolution.Absent
      case (Vector(path), _) => SourceResolution.Unconfirmed(path)
      case (candidates, Vector()) => SourceResolution.Ambiguous(candidates)
      case (_, several) => SourceResolution.Ambiguous(several)
    }

  /** The files with this name, and those of them that fit the package of the class. */
  private def _source_candidates(file: String, owner: Option[String],
    paths: Vector[String]): (Vector[String], Vector[String]) = {
    val normalized = file.replace('\\', '/')
    val candidates = (if (normalized.contains("/")) paths.filter(path => normalized == path || normalized.endsWith("/" + path))
      else paths.filter(path => path.substring(path.lastIndexOf('/') + 1) == normalized)).distinct.sorted
    val folder = owner.filter(_ => !normalized.contains("/")).map { name =>
      val parts = name.split("[.$]").toVector.takeWhile(x => x.nonEmpty && !x.head.isUpper)
      parts.mkString("/")
    }.filter(_.nonEmpty)
    val confirmed = folder.fold(candidates)(name => candidates.filter { path =>
      val directory = path.substring(0, math.max(0, path.lastIndexOf('/')))
      directory == name || directory.endsWith("/" + name)
    })
    candidates -> confirmed
  }

  /** The assertion site when the candidate has a file of its name, else the nearest
    * call whose class fits the candidate. An unclear assertion site is reported as
    * such. A library call can share a file name with the candidate, so a call of
    * another package is used only when no other call fits. */
  def locate(failure: FailedTest, paths: Vector[String]): Option[(TestSite, SourceResolution)] = {
    def _resolved_(site: TestSite): (TestSite, SourceResolution) = site -> resolveSource(site.file, site.owner, paths)
    failure.site.map(_resolved_).filter(_._2 != SourceResolution.Absent)
      .orElse(failure.calls.find(x => _source_candidates(x.file, x.owner, paths)._2.nonEmpty).map(_resolved_))
      .orElse(failure.calls.map(_resolved_).find(_._2 != SourceResolution.Absent))
  }
}
