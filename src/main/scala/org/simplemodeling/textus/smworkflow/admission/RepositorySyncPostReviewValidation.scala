package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.file.{Path, Paths}
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{GitExecutionOutcome, GitIgnoreDisposition, GitIgnoreObservation,
  GitOperation, GitOperationKind, GitPath, GitSelectionId, ProcessExecutionTermination, SbtExecutionAttempt, SbtOperation, SbtTarget}
import org.goldenport.cncf.workspace.WorkspaceId
import scala.util.Try
import RepositorySyncNativeMergeValidation as C
import RepositorySyncNativeProgressStore as N
import RepositorySyncProgramImpact as I

/** Definition-owned input obligations and actual observations for post-review validation.
  * @since   Nov. 20, 2026
  *  version Nov. 22, 2026
  * @version Dec. 22, 2026
  */
private[smworkflow] object RepositorySyncPostReviewValidation {
  enum Attempt[+A] {
    case Observed(value: A)
    case NotDispatched(detail: String)
    case Unavailable(value: A, detail: String)
  }

  /** One registered native check and the changed inputs its execution must cover. */
  final case class NativeObligation(checkIdentity: String, inputs: Vector[String]) {
    def valid: Boolean = GoalPhaseNativeMetadata.hostIdentityValid(checkIdentity) && inputs != null && inputs.nonEmpty &&
      inputs.distinct == inputs && inputs.forall(path => GitPath.parseC(path).isSuccess)
  }
  object NativeObligation {
    given Encoder[NativeObligation] = deriveEncoder
    private val _decoder: Decoder[NativeObligation] = deriveDecoder
    given Decoder[NativeObligation] = Decoder.instance(cursor => for {
      _ <- Either.cond(cursor.keys.exists(_.toSet == Set("checkIdentity", "inputs")), (),
        DecodingFailure("post-review native check requires exact fields", cursor.history))
      value <- _decoder(cursor)
    } yield value)
  }

  /** Lint fields are either all present or all empty. The wire form omits an
    * absent obligation, so an existing lint-only declaration keeps its bytes. */
  final case class Binding(ignoreSelection: String, ignoreFile: String, lintInputs: Vector[String], lintCheckIdentity: String,
    nativeChecks: Vector[NativeObligation] = Vector.empty) {
    def hasLint: Boolean = this.copy(nativeChecks = Vector.empty) != Binding.withoutLint
    def lintObligations: Vector[String] = if (hasLint) ignoreFile +: lintInputs else Vector.empty
    def nativeObligations: Vector[String] = nativeChecks.flatMap(_.inputs).distinct
    def obligations: Vector[String] = (lintObligations ++ nativeObligations).distinct
    def checkIdentities: Vector[String] = Option.when(hasLint)(lintCheckIdentity).toVector ++ nativeChecks.map(_.checkIdentity)

    def valid: Boolean = lintInputs != null && nativeChecks != null && nativeChecks.forall(check => check != null && check.valid) &&
      (hasLint || nativeChecks.nonEmpty) && (!hasLint || _lint_valid) &&
      checkIdentities.distinct == checkIdentities

    private def _lint_valid: Boolean =
      GitSelectionId.parseC(ignoreSelection).isSuccess && GitPath.parseC(ignoreFile).isSuccess &&
        ignoreFile.split("/", -1).last == ".gitignore" && lintInputs.nonEmpty &&
        lintInputs.distinct == lintInputs && lintInputs.forall(path => path != ignoreFile && GitPath.parseC(path).isSuccess) &&
        GoalPhaseNativeMetadata.hostIdentityValid(lintCheckIdentity)
  }
  object Binding {
    private[admission] val withoutLint: Binding = Binding("", "", Vector.empty, "")
    def native(checks: Vector[NativeObligation]): Binding = withoutLint.copy(nativeChecks = checks)

    private val _lint_fields = Set("ignoreSelection", "ignoreFile", "lintInputs", "lintCheckIdentity")
    private val _native_field = "nativeChecks"
    given Encoder[Binding] = Encoder.instance { value =>
      val lint = if (!value.hasLint) Json.obj() else Json.obj("ignoreSelection" -> value.ignoreSelection.asJson,
        "ignoreFile" -> value.ignoreFile.asJson, "lintInputs" -> value.lintInputs.asJson,
        "lintCheckIdentity" -> value.lintCheckIdentity.asJson)
      if (value.nativeChecks.isEmpty) lint else lint.mapObject(_.add(_native_field, value.nativeChecks.asJson))
    }
    given Decoder[Binding] = Decoder.instance(cursor => for {
      _ <- Either.cond(cursor.keys.map(_.toSet).exists(keys =>
        Set(_lint_fields, Set(_native_field), _lint_fields + _native_field)(keys)),
        (), DecodingFailure("post-review validation requires exact binding fields", cursor.history))
      base <- if (!cursor.keys.exists(_.exists(_lint_fields))) Right(withoutLint) else for {
        selection <- cursor.get[String]("ignoreSelection")
        ignore <- cursor.get[String]("ignoreFile")
        inputs <- cursor.get[Vector[String]]("lintInputs")
        identity <- cursor.get[String]("lintCheckIdentity")
      } yield Binding(selection, ignore, inputs, identity)
      checks <- GoalPhaseNativeMetadata.optional[Vector[NativeObligation]](cursor, _native_field)
      binding = base.copy(nativeChecks = checks.getOrElse(Vector.empty))
      _ <- Either.cond(binding.valid && binding.asJson == cursor.value, (),
        DecodingFailure("invalid post-review validation binding", cursor.history))
    } yield binding)
  }

  // Only policies whose Passed verdict requires an observed positive case count.
  private val _counted_policies = Set("unittest-complete", "unittest-selected-v1",
    "pytest-complete", "pytest-complete-v2", "pytest-selected-v1")

  private def _check_valid(binding: Binding, check: C.Check): Boolean = check != null && check.setupRequired == None &&
    check.invocation == None && WorkspaceId.parseC(check.workspaceIdentity).isSuccess &&
    C.Policy("post-review-validation", 1, "required", "Validate the added inputs", Vector(check)).validateC.isSuccess &&
    (check.native match {
      case None => binding.hasLint && check.kind == WorkflowSbtValidation.Kind.FixCheck && check.identity == binding.lintCheckIdentity
      case Some(request) => binding.nativeChecks.exists(_.checkIdentity == check.identity) &&
        request.purpose == WorkflowValidation.Purpose.Test && request.profile.isEmpty && request.fixedBinding.nonEmpty &&
        _counted_policies(request.successPolicy)
    })

  /** `valid` admits a bound check. `complete` also requires every obligation in
    * declaration order and is the condition for a retained or executable plan. */
  final case class Plan(binding: Binding, check: C.Check, additional: Vector[C.Check] = Vector.empty) {
    def checks: Vector[C.Check] = check +: additional
    def lint: Option[C.Check] = checks.find(_.native.isEmpty)
    def native: Vector[C.Check] = checks.filter(_.native.nonEmpty)
    def valid: Boolean = binding != null && binding.valid && additional != null && checks.forall(_check_valid(binding, _)) &&
      checks.map(_.identity).distinct.size == checks.size
    def complete: Boolean = valid && checks.map(_.identity) == binding.checkIdentities
  }
  object Plan {
    given Encoder[Plan] = Encoder.instance { value =>
      val base = Json.obj("binding" -> value.binding.asJson, "check" -> value.check.asJson)
      if (value.additional.isEmpty) base else base.mapObject(_.add("additional", value.additional.asJson))
    }
    given Decoder[Plan] = Decoder.instance(cursor => for {
      binding <- cursor.get[Binding]("binding")
      check <- cursor.get[C.Check]("check")
      additional <- GoalPhaseNativeMetadata.optional[Vector[C.Check]](cursor, "additional")
      plan = Plan(binding, check, additional.getOrElse(Vector.empty))
      _ <- Either.cond(plan.complete, (), DecodingFailure("invalid post-review validation plan", cursor.history))
    } yield plan)
  }

  /** The declared obligations must be exactly the newly uncovered inputs, and
    * every added check must consume the inputs assigned to it. */
  def selectC(policy: C.Policy, oldChecks: Vector[C.Check], newUncovered: Vector[String]): Consequence[Option[Plan]] = {
    val selected = for {
      impact <- policy.impact
      binding <- impact.postReviewValidation
      if binding.valid && policy.validateC.isSuccess
      added = policy.checks.takeRight(binding.checkIdentities.size)
      check <- added.headOption
      plan = Plan(binding, check, added.tail)
      if plan.complete && !added.exists(oldChecks.contains) && policy.checks == (oldChecks ++ added)
      if newUncovered.forall(binding.obligations.contains) && binding.obligations.forall(newUncovered.contains)
      if plan.lint.forall(value => _covers(impact, value, binding.lintInputs)) &&
        binding.nativeChecks.forall(obligation => plan.native.find(_.identity == obligation.checkIdentity)
          .exists(_covers(impact, _, obligation.inputs)))
    } yield plan
    Consequence.success(selected)
  }

  private def _covers(impact: I.Policy, check: C.Check, inputs: Vector[String]): Boolean = {
    val coverage = impact.coverage.filter(_.check == check)
    inputs.forall(path => coverage.exists(entry => I.covers(entry.affectedPaths, path) && I.covers(entry.inputPaths, path)))
  }

  final case class Ignore(path: String, disposition: String, source: Option[String], line: Option[Int], pattern: Option[String])
  object Ignore {
    given Encoder[Ignore] = deriveEncoder[Ignore].mapJson(_.mapObject(_.filter {
      case ("source" | "line" | "pattern", value) => !value.isNull
      case _ => true
    }))
    given Decoder[Ignore] = deriveDecoder
  }

  final case class GitReceipt(termination: String, exitCode: Option[Int], observations: Vector[Ignore]) {
    def accepted(plan: Plan): Boolean = plan.complete && plan.binding.hasLint && termination == "exited" && exitCode.contains(0) &&
      observations.map(_.path) == plan.binding.lintInputs && observations.forall { observation =>
        observation.disposition == "included-by-exception" &&
          observation.source.exists(_.stripPrefix("./") == plan.binding.ignoreFile) &&
          observation.line.exists(_ > 0) && observation.pattern.exists(pattern =>
            pattern.startsWith("!") && pattern.drop(1).trim.nonEmpty && !pattern.contains('\u0000'))
      }
  }
  object GitReceipt {
    given Encoder[GitReceipt] = deriveEncoder[GitReceipt].mapJson(_.mapObject(_.filter {
      case ("exitCode", value) => !value.isNull
      case _ => true
    }))
    given Decoder[GitReceipt] = deriveDecoder
  }

  def gitBindingMatches(process: Json, workspace: String, binding: Binding): Boolean =
    binding != null && binding.valid && WorkspaceId.parseC(workspace).isSuccess &&
      Option(process).flatMap(_.hcursor.get[Vector[Json]]("gitPrograms").toOption).exists { programs =>
        programs.map(_.hcursor).filter(cursor => cursor.get[String]("target").contains(workspace) &&
          cursor.get[String]("operation").contains(GitOperationKind.CheckIgnore.wireName) &&
          cursor.get[String]("selectionId").contains(binding.ignoreSelection)) match {
          case Vector(selected) => selected.get[Vector[String]]("selectedPaths").contains(binding.lintInputs)
          case _ => false
        }
      }

  /** The fixed request must still be one registered host row in its candidate workspace. */
  private[admission] def nativeBindingMatches(host: Json, root: Path, check: C.Check): Boolean =
    host != null && check != null && check.native.exists { request =>
      _workspace_matches(host.hcursor.get[Vector[Json]]("workspaces").getOrElse(Vector.empty), request.workspace, root) &&
        (host.hcursor.get[Vector[Json]]("validationChecks").getOrElse(Vector.empty).filter(row =>
          row.hcursor.get[String]("target").contains(request.workspace) &&
            row.hcursor.get[String]("checkIdentity").contains(request.check)) match {
          case Vector(row) => request.fixedBinding.contains(row) && row.hcursor.get[String]("identity").contains(request.binding) &&
            row.hcursor.get[String]("purpose").contains("behavior") &&
            row.hcursor.get[String]("executable").toOption.exists(WorkflowValidation.pythonExecutableValid) &&
            row.hcursor.get[Vector[String]]("fixedArguments").toOption.exists(arguments =>
              WorkflowValidation.pythonArgumentsValid(request.binding, request.selection, arguments))
          case _ => false
        })
    }

  /** Qualify the ordinary host declarations before recording an effect intent. */
  def qualifyHostC(store: N.Store, plan: Plan): Consequence[Unit] = for {
    _ <- if (plan.complete) Consequence.unit else N.invalid("invalid post-review validation plan")
    configuration <- Option(store.core.executionContext.resolvedParameters)
      .flatMap(_.get(GoalPhaseWholePhaseCandidateRecovery.processPlanKey)).map(_.value).map(Consequence.success)
      .getOrElse(N.invalid("post-review validation requires the ordinary resolved process plan"))
    host <- RepositorySyncMergeCheckContinuation.HostPlanDecoder.decode(configuration)
    _ <- plan.lint.fold(Consequence.unit)(_qualify_lint_c(store, host, plan, _))
    root = store.declaration.target.root
    _ <- plan.native.find(check => !nativeBindingMatches(host, root, check)).fold(Consequence.unit)(check =>
      N.invalid(s"post-review check ${check.identity} requires one matching fixed host binding in workspace " +
        s"${check.workspaceIdentity} at the candidate repository root"))
    _ <- plan.native.find(check => !check.native.exists(request => request.environment.isEmpty ||
        request.fixedBinding.exists(WorkflowValidation.pythonEnvironmentHostValid(request.environment, _))))
      .fold(Consequence.unit)(check => N.invalid(
        s"post-review check ${check.identity} names a Python environment that does not resolve to its registered interpreter"))
  } yield ()

  private def _qualify_lint_c(store: N.Store, host: Json, plan: Plan, check: C.Check): Consequence[Unit] = for {
    workspaces <- host.hcursor.get[Vector[Json]]("workspaces").fold(error => N.invalid(error.message), Consequence.success)
    programs <- host.hcursor.get[Vector[Json]]("sbtPrograms").fold(error => N.invalid(error.message), Consequence.success)
    identity = check.workspaceIdentity
    root = store.declaration.target.root
    _ <- if (_workspace_matches(workspaces, identity, root)) Consequence.unit
      else N.invalid("post-review lint workspace must be declared exactly once at the candidate repository root")
    _ <- if (programs.count(program => program.hcursor.get[String]("target").contains(identity) &&
          program.hcursor.get[String]("operation").contains(WorkflowSbtValidation.Kind.FixCheck.wire)) == 1) Consequence.unit
      else N.invalid("post-review lint requires one declared ordinary FixCheck at the selected workspace")
    gitworkspace = RepositorySyncDirectoryList.workspace(store.core, "sm-workflow-repository")
    _ <- if (_workspace_matches(workspaces, gitworkspace, root)) Consequence.unit
      else N.invalid("post-review Git ignore workspace must be declared exactly once at the candidate repository root")
    _ <- if (gitBindingMatches(host, gitworkspace, plan.binding)) Consequence.unit
      else N.invalid("post-review Git ignore requires one declared CheckIgnore with the exact selection and ordered lint paths")
  } yield ()

  def observeGitC(store: N.Store, plan: Plan): Consequence[GitReceipt] = for {
    _ <- if (plan.complete && plan.binding.hasLint) Consequence.unit else N.invalid("invalid post-review Git ignore plan")
    selection <- GitSelectionId.parseC(plan.binding.ignoreSelection)
    result <- WorkflowManagedProcessExecution.executeGitC(store.core, GitOperation.CheckIgnore(selection))
    process <- Option(result.processResult).filter(p => p.termination != null &&
      p.termination != ProcessExecutionTermination.TerminationUnconfirmed).map(Consequence.success)
      .getOrElse(N.uncertain("post-review Git ignore observation has no attributable termination"))
    observations <- result.outcome match {
      case GitExecutionOutcome.Succeeded => result.valueC.map(_.map(_ignore))
      case GitExecutionOutcome.Failed(_) | GitExecutionOutcome.Incomplete(_) | GitExecutionOutcome.InvalidOutput(_) =>
        Consequence.success(Vector.empty[Ignore])
      case _ => N.uncertain("post-review Git ignore observation has no attributable outcome")
    }
  } yield GitReceipt(WorkflowSbtCapture.termination(process), WorkflowSbtCapture.exitCode(process), observations)

  def observeLintC(store: N.Store, plan: Plan, lintBase: String): Consequence[Attempt[C.Receipt]] = for {
    _ <- if (plan.complete) Consequence.unit else N.invalid("invalid post-review lint plan")
    check <- plan.lint.map(Consequence.success).getOrElse(N.invalid("post-review validation declares no FixCheck"))
    workspace <- WorkspaceId.parseC(check.workspaceIdentity)
    attempt <- WorkflowManagedProcessExecution.repositoryValidationAttemptC(store.core, check.ordinal, check.kind, check.workspace,
      lintBase = Some(lintBase))
    receipt <- attempt match {
      case SbtExecutionAttempt.Observed(result) if result != null && result.target.copy(lintInput = None) == SbtTarget(workspace) &&
          result.operation == SbtOperation.FixCheck && result.processResult != null &&
          result.processResult.termination != ProcessExecutionTermination.TerminationUnconfirmed =>
        C.sbtReceiptC(check.identity, check.kind, result).map[Attempt[C.Receipt]](Attempt.Observed(_))
      case SbtExecutionAttempt.AdmissionRejected(_, _, conclusion) =>
        Consequence.success[Attempt[C.Receipt]](Attempt.NotDispatched(conclusion.show))
      case SbtExecutionAttempt.Uncertain(_, _, conclusion) =>
        N.uncertain("post-review lint outcome remains unknown: " + conclusion.show)
      case _ => N.uncertain("post-review lint has no attributable outcome for the selected FixCheck")
    }
  } yield receipt

  /** The typed observation decides the verdict. A launcher that proved its test
    * tool absent is an environment problem, not a test failure. An unattributable return leaves the intent uncertain. */
  def observeNativeC(store: N.Store, check: C.Check): Consequence[Attempt[C.Receipt]] = for {
    request <- check.native.map(Consequence.success).getOrElse(N.invalid("post-review native check has no fixed request"))
    attempt <- WorkflowManagedProcessExecution.commonValidationAttemptC(store.core, request)
    receipt <- attempt match {
      case WorkflowManagedProcessExecution.CommonValidationAttempt.Observed(actual)
          if actual.process.termination != ProcessExecutionTermination.TerminationUnconfirmed =>
        val receipt = C.nativeReceipt(check.identity, actual)
        Consequence.success[Attempt[C.Receipt]](WorkflowValidation.prerequisiteConclusion(actual)
          .fold(Attempt.Observed(receipt))(conclusion => Attempt.Unavailable(receipt, conclusion.show)))
      case WorkflowManagedProcessExecution.CommonValidationAttempt.AdmissionRejected(conclusion) =>
        Consequence.success[Attempt[C.Receipt]](Attempt.NotDispatched(conclusion.show))
      case WorkflowManagedProcessExecution.CommonValidationAttempt.Uncertain(conclusion) =>
        N.uncertain("post-review native check outcome remains unknown: " + conclusion.show)
      case _ => N.uncertain("post-review native check has no attributable termination")
    }
  } yield receipt

  private def _workspace_matches(workspaces: Vector[Json], identity: String, root: Path): Boolean =
    workspaces.filter(_.hcursor.get[String]("identity").contains(identity)) match {
      case Vector(binding) => binding.hcursor.get[String]("root").toOption
        .flatMap(path => Try(Paths.get(path).normalize()).toOption).contains(root)
      case _ => false
    }

  private def _ignore(observation: GitIgnoreObservation): Ignore = observation.disposition match {
    case GitIgnoreDisposition.NoRule => Ignore(observation.path.value, "no-rule", None, None, None)
    case GitIgnoreDisposition.IncludedByException(rule) =>
      Ignore(observation.path.value, "included-by-exception", Some(rule.source), Some(rule.line), Some(rule.pattern))
    case GitIgnoreDisposition.Excluded(rule) =>
      Ignore(observation.path.value, "excluded", Some(rule.source), Some(rule.line), Some(rule.pattern))
  }
}
