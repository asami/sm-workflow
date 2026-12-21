package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation, GitTreeChange}
import org.goldenport.cncf.processexecution.{ProcessExecutionResult, ProcessExecutionTermination}
import org.goldenport.cncf.processexecution.SbtTestReassessment
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseNativeRun as F
import GoalPhaseNativeValidation.Check
import GoalPhaseOrderedProgression.Snapshot
import WorkflowSbtValidation.Kind

/** Focused qualification for the actual Release repair delta.
  * @since   Dec.  1, 2026
  * @version Dec.  1, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseReleaseFocusedTests {
  val policyIdentity = "release-repair-changed-test-suites"
  private val _schema = "sm-workflow.release-focused-tests.v1"
  private val _workspace_prefix = "sm-workflow-repository-validation-"
  private val _class_name = "[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+".r

  final case class Program(ordinal: Int, identity: String, classes: Vector[String]) {
    def workspace: String = _workspace_prefix + ordinal
    def check: Check = Check("release-test-only-" + ordinal, ordinal, Kind.TestOnly)
  }
  final case class Selection(programs: Vector[Program], order: Vector[String]) {
    def capture: String = Json.obj("schema" -> _schema.asJson, "programs" -> programs.asJson).noSpaces
  }
  final case class PriorFull(sourceRevision: Long, resultRevision: Long, candidate: Snapshot,
    check: String, failedSuites: Vector[String])
  object PriorFull {
    given io.circe.Encoder[PriorFull] = io.circe.generic.semiauto.deriveEncoder
    given io.circe.Decoder[PriorFull] = io.circe.generic.semiauto.deriveDecoder
  }
  enum Resolution {
    case Ordinary
    case Missing(suites: Vector[String])
    case TooManyPrograms(count: Int)
    case Focused(selection: Selection, prior: Option[PriorFull] = None)
  }

  // Use the exact parent of this repair, not the integrated Phase diff, which
  // also contains the already accepted Steps.
  def resolveC(source: GoalPhaseQualification.Source, d: F.Declaration, core: ActionCall.Core,
    required: Vector[Check], previous: Option[GoalPhaseNativeValidation.Saved]): Consequence[Resolution] = for {
    parent <- GoalPhaseNativeCandidateBoundary.parentC(source.controller.tipSnapshot, source.candidate.payload.continuation)
    candidate <- source.candidate.payload.candidate.map(Consequence.success)
      .getOrElse(F.invalid("Release TestOnly candidate is absent"))
    previousfull = previous.flatMap(priorFull(_, required, GoalPhaseQualification.scope(source.controller)))
    before <- GitObjectId.parseC(previousfull.fold(parent.tree)(_.candidate.tree))
    after <- GitObjectId.parseC(candidate.tree)
    changes <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.TreeChanges(before, after)).flatMap(_.valueC)
    observed <- _candidate_suites_c(core, changes)
    suites = observed.map(_.identity).distinct.sorted
    possible = previousfull.filter(value => suites.nonEmpty &&
      value.failedSuites.forall(suites.contains))
    applicable <- if (possible.nonEmpty)
      _test_and_comment_changes_c(core, changes, observed) else Consequence.success(false)
    reuse = possible.filter(_ => applicable)
    result <- if (suites.isEmpty) Consequence.success(Resolution.Ordinary)
      else programsC(d, core).map { candidates =>
        val ordinary = select(suites, required, candidates)
        reuse.fold(ordinary) { basis =>
          select(suites, required.filterNot(_.identity == basis.check), candidates) match {
            case Resolution.Focused(value, _) if suites.toSet == value.programs.flatMap(_.classes).toSet =>
              Resolution.Focused(value, Some(basis))
            case _ => ordinary
          }
        }
      }
  } yield result

  // This bounded convention identifies existing or added Scala suite files.
  // Test helpers, removed suites, and nonstandard layouts retain ordinary coverage.
  private[admission] def changedSuites(changes: Vector[GitTreeChange]): Vector[String] =
    changes.flatMap { entry =>
      val parts = entry.path.value.split('/').toVector
      val marker = parts.sliding(3).zipWithIndex.collect {
        case (Vector("src", "test", "scala"), index) => index + 3
      }.toVector
      val regular = entry.newMode == "100644" &&
        (entry.status == "A" || (entry.status == "M" && entry.oldMode == entry.newMode))
      if (regular && entry.newBlob.nonEmpty && marker.size == 1 && parts.last.endsWith(".scala")) {
        val suite = parts.drop(marker.head).mkString(".").stripSuffix(".scala")
        Option.when(_class_name.matches(suite) && Set("Spec", "Test", "Suite").exists(suite.endsWith))(suite)
      } else None
    }.distinct.sorted

  private[admission] def existingScalaSource(change: GitTreeChange): Boolean =
    change.status == "M" && change.oldMode == change.newMode && change.newMode == "100644" &&
      change.path.value.endsWith(".scala") &&
      change.path.value.split('/').toVector.sliding(3).exists {
        case Vector("src", "main" | "test", "scala") => true
        case _ => false
      }

  private val _top_level = """(?:[A-Za-z]+(?:\[[^\]]+\])?\s+)*(class|object|trait|enum|type|val|var|def|given|extension)\s+.*""".r
  private val _suite_class = """(final\s+)?class\s+([A-Za-z_][A-Za-z0-9_]*)\s+extends\s+(?:org.scalatest\.[a-z]+\.)?(?:AnyWordSpec|AnyFlatSpec|AnyFunSuite|AnyFunSpec|AnyFreeSpec|AnyFeatureSpec|AnyPropSpec|AsyncWordSpec|AsyncFlatSpec|AsyncFunSuite|AsyncFunSpec|AsyncFreeSpec|AsyncFeatureSpec)\b.*""".r

  private def _suite_source(text: String, qualified: String): Boolean = {
    val split = qualified.lastIndexOf('.')
    val packageLine = "package " + qualified.take(split)
    val lines = text.linesIterator.toVector
    val declarations = lines.filter(_top_level.matches)
    val packages = lines.filter(_.startsWith("package ")).map(_.trim)
    split > 0 && packages == Vector(packageLine) && declarations.exists {
      case _suite_class(_, name) => name == qualified.drop(split + 1)
      case _ => false
    }
  }

  private[admission] def declaresSuite(text: String, qualified: String): Boolean = {
    val split = qualified.lastIndexOf('.')
    split > 0 && WorkflowSourceHistoryRule.scalaTopLevelLines(text).exists { lines =>
      val packages = lines.filter(_.matches("package\\b.*"))
      packages == Vector("package " + qualified.take(split)) && lines.exists {
        case _suite_class(_, name) => name == qualified.drop(split + 1)
        case _ => false
      }
    }
  }

  private[admission] def independentSuiteSource(text: String, qualified: String): Boolean =
    _suite_layout(text, qualified).exists(_.onlyDeclaration)

  private final case class SuiteLayout(prefix: String, body: String, onlyDeclaration: Boolean)

  private def _suite_layout(text: String, qualified: String): Option[SuiteLayout] = {
    val lines = text.linesIterator.toVector
    val declarations = lines.zipWithIndex.filter((line, _) => _top_level.matches(line))
    if (!_suite_source(text, qualified)) None
    else declarations.lastOption.collect {
      case (_suite_class(modifier, name), index) if modifier != null &&
          qualified.endsWith("." + name) && lines(index).trim.endsWith("{") && _last_suite_body(lines.drop(index + 1)) =>
        val (prefix, body) = text.linesWithSeparators.toVector.splitAt(index + 1)
        SuiteLayout(prefix.mkString, body.mkString, declarations.size == 1)
    }
  }

  private def _last_suite_body(lines: Vector[String]): Boolean = {
    val meaningful = lines.filter(_.trim.nonEmpty)
    meaningful.lastOption.contains("}") && meaningful.dropRight(1).forall(_.head.isWhitespace)
  }

  private[admission] def independentSuiteEdit(before: String, after: String, qualified: String,
    historyUpdate: (String, String) => Boolean = (_, _) => false): Boolean =
    (_suite_layout(before, qualified), _suite_layout(after, qualified)) match {
      case (Some(original), Some(current)) =>
        (original.onlyDeclaration && current.onlyDeclaration) || original.prefix == current.prefix ||
          historyUpdate(before, current.prefix + original.body)
      case _ => false
    }

  private final case class SuiteSource(path: String, identity: String, text: String)

  private def _candidate_suites_c(core: ActionCall.Core, changes: Vector[GitTreeChange]): Consequence[Vector[SuiteSource]] =
    changes.foldLeft(Consequence.success(Vector.empty[SuiteSource])) { (prior, change) => prior.flatMap { found =>
      (change.newBlob, changedSuites(Vector(change))) match {
        case (Some(blob), Vector(suite)) =>
          WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(blob)).flatMap(_.valueC).map { value =>
            found ++ value.text.filter(_suite_source(_, suite)).map(SuiteSource(change.path.value, suite, _))
          }
        case _ => Consequence.success(found)
      }
    }}

  private def _test_and_comment_changes_c(core: ActionCall.Core, changes: Vector[GitTreeChange],
    observed: Vector[SuiteSource]): Consequence[Boolean] = {
    lazy val historyRule = WorkflowSourceHistoryParameters.resolveC(core.executionContext).toOption.flatMap(_.rule)
    def read(blob: GitObjectId): Consequence[Option[String]] =
      WorkflowManagedProcessExecution.executeGitC(core, GitOperation.BlobContent(blob)).flatMap(_.valueC).map(_.text)
    changes.foldLeft(Consequence.success(true)) { (prior, change) => prior.flatMap { pass =>
      if (!pass || !existingScalaSource(change)) Consequence.success(false)
      else (change.oldBlob, change.newBlob) match {
        case (Some(old), Some(next)) =>
          val path = change.path.value
          def commentUpdate(before: String, after: String): Boolean =
            WorkflowSourceHistoryRule.commentsEquivalent(before, after) || historyRule.exists(rule =>
              WorkflowSourceHistoryRule.matchesDateUpdateC(rule, path, before, after).toOption.contains(true))
          read(old).flatMap {
            case None => Consequence.success(false)
            case Some(before) => observed.find(_.path == path) match {
              case Some(suite) => Consequence.success(
                independentSuiteEdit(before, suite.text, suite.identity, commentUpdate))
              case None => read(next).map(_.exists(commentUpdate(before, _)))
            }
          }
        case _ => Consequence.success(false)
      }
    }}
  }

  private val _total = "Total number of tests run: ([0-9]+)".r
  private val _suites = "Suites: completed ([0-9]+), aborted 0".r
  private val _tests = "Tests: succeeded ([0-9]+), failed ([0-9]+), canceled 0, ignored 0, pending 0".r
  private val _summary_prefixes = Vector("Total number of tests run:", "Suites: completed", "Tests: succeeded")
  private val _failed_task = "[error] (Test / test) sbt.TestsFailedException: Tests unsuccessful"
  private val _suite_header = """\[info\] ((?:[A-Za-z_][A-Za-z0-9_]*\.)*[A-Za-z_][A-Za-z0-9_]*):""".r

  private def _failed_markers_match(lines: Vector[String], failed: Vector[String], count: BigInt): Boolean = {
    val markers = Vector.newBuilder[String]
    val headers = Vector.newBuilder[String]
    var suite = ""
    lines.foreach {
      case _suite_header(name) =>
        suite = name
        headers += name
      case line if line.startsWith("[info] Run completed") || line.startsWith("[info] Total number of tests run:") =>
        suite = ""
      case line if line.contains("*** FAILED ***") => markers += suite
      case _ =>
    }
    val actual = markers.result()
    val observed = headers.result()
    val names = failed.map { full =>
      val short = full.split('.').last
      observed.filter(name => name == full || name == short)
    }
    BigInt(actual.size) == count && names.forall(_.size == 1) &&
      names.flatten.distinct == names.flatten && actual.toSet == names.flatten.toSet
  }

  /** A complete ordinary SBT FULL that reached its test summary and reported
    * only identified test failures can cover the unchanged suites.
    */
  private[admission] def failedSuites(process: ProcessExecutionResult): Option[Vector[String]] = for {
    result <- Option(process).filter(_.termination match {
      case ProcessExecutionTermination.Exited(code) => code != 0
      case _ => false
    })
    stdout = WorkflowSbtCapture.text(result.stdout)
    stderr = WorkflowSbtCapture.text(result.stderr)
    if stdout.textStatus == "complete" && stderr.textStatus == "complete"
    lines = stdout.value.linesIterator.toVector
    errors = lines.filter(_.startsWith("[error]")).filterNot(_.startsWith("[error] Total time:"))
    if errors.headOption.contains("[error] Failed tests:") && errors.lastOption.contains(_failed_task)
    failed = errors.drop(1).dropRight(1).map(_.stripPrefix("[error] ").trim)
    if failed.nonEmpty && failed.size <= 16 && failed.distinct == failed && failed.forall(_class_name.matches)
    summaries = lines.map(_.stripPrefix("[info] ")).filter(line => _summary_prefixes.exists(line.startsWith))
    if summaries.nonEmpty && summaries.size % 3 == 0
    counts = summaries.grouped(3).toVector
    totals = counts.collect {
      case Vector(_total(total), _suites(suites), _tests(passed, failed)) =>
        for {
          all <- total.toLongOption
          completed <- suites.toLongOption
          ok <- passed.toLongOption
          bad <- failed.toLongOption
          if all > 0 && completed > 0 && ok <= all && bad == all - ok
        } yield BigInt(bad)
    }.flatten
    if totals.size == counts.size && _failed_markers_match(lines, failed, totals.sum)
    if !(lines.iterator ++ stderr.value.linesIterator).exists(line =>
      line.contains("*** ABORTED ***") || line.contains("*** CANCELED ***"))
  } yield failed.sorted

  def priorFull(saved: GoalPhaseNativeValidation.Saved, required: Vector[Check], scope: String): Option[PriorFull] = for {
    source <- saved.payload.sourceRevision.toLongOption
    if source > 0 && saved.record.revision.value > source && saved.payload.step == scope
    full <- required.filter(check => check.kind == Kind.Test && !check.carLint) match {
      case Vector(value) => Some(value)
      case _ => None
    }
    if GoalPhaseQualification.originalPrimary(saved.payload) == required
    index = saved.payload.selected.indexOf(full)
    receipt <- saved.payload.receipts.lift(index).filter(_.identity == full.identity)
    facts <- receipt.sbt.filter(facts => facts.kind == Kind.Test && facts.effectiveTestScope ==
      org.goldenport.cncf.processexecution.SbtTestScope.Full)
    if GoalPhaseNativeValidation.successful(saved.payload.receipts.take(index), saved.payload.selected)
    failed <- facts.outcome match {
      case WorkflowSbtValidation.Outcome.Failed if index == saved.payload.receipts.size - 1 &&
          saved.payload.outcome.exists(Set("failed", "repair-required", "repair-limit-reached")) =>
        receipt.managedSbt.flatMap(_.failedSuites).orElse(receipt.processObservation.flatMap(failedSuites))
      case WorkflowSbtValidation.Outcome.Succeeded if saved.payload.outcome.contains("passed") &&
          GoalPhaseNativeValidation.successful(saved.payload.receipts, saved.payload.selected) &&
          (receipt.managedSbt.exists(_.fullPassed.contains(true)) ||
            receipt.processObservation.exists(SbtTestReassessment.assessFull(_).isRight)) => Some(Vector.empty[String])
      case _ => None
    }
  } yield PriorFull(source, saved.record.revision.value, saved.payload.candidate, full.identity, failed)

  def programsC(d: F.Declaration, core: ActionCall.Core): Consequence[Vector[Program]] =
    RepositorySyncPurposeMaterializationContinuation.hostPlanC(core).map(programs(_, d.target.root.toString))

  private[admission] def programs(plan: Json, root: String): Vector[Program] = {
    def rows(key: String): Vector[Json] = plan.hcursor.get[Vector[Json]](key).getOrElse(Vector.empty)
    val component = SmWorkflowComponent.componentId.name
    val capabilities = rows("grants").filter(_.hcursor.get[String]("componentId").contains(component))
      .flatMap(_.hcursor.get[Vector[String]]("capabilities").getOrElse(Vector.empty)).toSet
    val roots = rows("workspaces").filter(_.hcursor.get[String]("root").contains(root))
      .flatMap(_.hcursor.get[String]("identity").toOption).toSet
    val managed = rows("workspaceGrants").filter(row =>
      row.hcursor.get[String]("componentId").contains(component) && row.hcursor.get[String]("access").contains("manage"))
      .flatMap(_.hcursor.get[String]("workspaceId").toOption).toSet
    val bound = rows("sbtPrograms").filter(_.hcursor.get[String]("operation").contains("test-only"))
      .groupBy(_.hcursor.get[String]("target").toOption)
    bound.toVector.flatMap {
      case (Some(workspace), Vector(row)) if roots(workspace) && managed(workspace) && workspace.startsWith(_workspace_prefix) =>
        val c = row.hcursor
        for {
          ordinal <- workspace.stripPrefix(_workspace_prefix).toIntOption
          if ordinal > 0 && workspace == _workspace_prefix + ordinal
          identity <- c.get[String]("identity").toOption
          capability <- c.get[String]("capability").toOption
          if capabilities(capability)
          discovery <- c.get[Option[Boolean]]("discoveredTests").toOption
          if !discovery.contains(true)
          classes <- c.get[Vector[String]]("testClasses").toOption
          program = Program(ordinal, identity, classes)
          if _valid(program)
        } yield program
      case _ => None
    }.sortBy(_.ordinal)
  }

  private[admission] def select(suites: Vector[String], required: Vector[Check],
    programs: Vector[Program]): Resolution = {
    val boundary = required.indexWhere(check => check.carLint || check.kind == Kind.Test)
    val index = if (boundary < 0) required.size else boundary
    val before = required.take(index)
    val requested = suites.toSet
    val ordinals = required.map(_.ordinal).toSet
    val already = programs.filter(p => before.exists(c => c.kind == Kind.TestOnly && c.ordinal == p.ordinal &&
      c.metadata.isEmpty && c.operation.isEmpty)).flatMap(_.classes).toSet
    val remaining = requested -- already
    if (remaining.isEmpty) Resolution.Ordinary
    else {
      val available = programs.filterNot(p => ordinals(p.ordinal) || required.exists(_.identity == p.check.identity))
      val exact = available.find(_.classes.toSet == remaining).map(Vector(_))
      val singles = remaining.toVector.sorted.flatMap(name => available.find(_.classes == Vector(name)))
      exact.orElse(Option.when(singles.size == remaining.size)(singles)) match {
        case Some(selected) if selected.size > 16 => Resolution.TooManyPrograms(selected.size)
        case Some(selected) => Resolution.Focused(Selection(selected,
          before.map(_.identity) ++ selected.map(_.check.identity) ++ required.drop(index).map(_.identity)))
        case None => Resolution.Missing(remaining.toVector.sorted)
      }
    }
  }

  private def _valid(program: Program): Boolean =
    program.ordinal > 0 && program.identity != null && program.identity.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}") &&
      program.classes.nonEmpty && program.classes.size <= 16 &&
      program.classes.forall(_class_name.matches) && program.classes.distinct == program.classes &&
      program.classes.map(_.split('.').last).distinct == program.classes.map(_.split('.').last)

  def automatic(target: GoalPhaseQualification.Target): Boolean =
    target.policyIdentity == policyIdentity && target.hostPlan.startsWith("{\"schema\":\"" + _schema + "\",")

  def captured(target: GoalPhaseQualification.Target): Option[Vector[Program]] =
    if (!automatic(target)) None
    else io.circe.parser.parse(target.hostPlan).toOption.flatMap(_.hcursor.get[Vector[Program]]("programs").toOption).filter { programs =>
      programs.nonEmpty && programs.forall(_valid) &&
        programs.map(_.check) == target.supplemental && programs.flatMap(_.classes).distinct == programs.flatMap(_.classes) &&
        (select(programs.flatMap(_.classes), target.executedRequired, programs) match {
          case Resolution.Focused(selection, _) => target.executionOrder.contains(selection.order) && target.hostPlan == selection.capture
          case _ => false
        }) && target.priorReleaseFull.forall { prior =>
          prior != null && prior.candidate != null && prior.failedSuites != null &&
            Vector(prior.candidate.head, prior.candidate.tree).forall(s => s != null && s.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) &&
            prior.sourceRevision > 0 && prior.resultRevision > prior.sourceRevision &&
            prior.resultRevision < target.frontierRevision && prior.candidate != target.candidate &&
            target.required.exists(c => c.identity == prior.check && c.kind == Kind.Test && !c.carLint) &&
            prior.failedSuites == prior.failedSuites.distinct.sorted &&
            prior.failedSuites.forall(programs.flatMap(_.classes).contains)
        }
    }

  def beforeCheckC(d: F.Declaration, core: ActionCall.Core, selection: Option[GoalPhaseQualification.Selection],
    check: Check): Consequence[Unit] =
    selection.flatMap(value => captured(value.target)).flatMap(_.find(_.check == check)) match {
      case Some(expected) => programsC(d, core).flatMap { current =>
        if (current.contains(expected)) Consequence.unit
        else F.invalid("Release TestOnly registration changed before dispatch: " + expected.classes.mkString(", "))
      }
      case None => Consequence.unit
    }

  def receiptsMatch(payload: GoalPhaseNativeValidation.Payload): Boolean =
    payload.qualification.flatMap(value => captured(value.target)).forall { programs =>
      programs.forall { program =>
        payload.receipts.filter(_.identity == program.check.identity).forall { receipt =>
          receipt.sbtProgram.contains(program.identity) &&
            receipt.sbt.flatMap(_.selection).forall(_.testClasses == program.classes)
        }
      }
    }
}
