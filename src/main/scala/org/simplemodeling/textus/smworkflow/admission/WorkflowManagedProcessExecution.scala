package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.Path
import io.circe.Json
import org.goldenport.{Conclusion, Consequence}
import org.goldenport.ConsequenceT
import cats.free.Free
import org.goldenport.cncf.action.{ActionCall, ProcedureActionCall}
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.{WorkspaceId, SessionCandidateWorkspaceSelection}
import org.goldenport.cncf.unitofwork.{ExecUowM, UnitOfWorkOp}
import org.goldenport.cncf.validation.ValidationOperationBindingV1 as B
import org.goldenport.observation.Descriptor
import org.goldenport.protocol.operation.OperationResponse
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent

/** Typed Git/SBT intents. Runtime scope owns executable, fixed target,
  * environment, limits, driver and WorkArea; the component owns none of them.
  * Typed external intents do not make effects rollbackable or grant
  * workflow progression. The owning workflow must persist intent and observe
  * uncertain effects before considering a later invocation.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 30, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowManagedProcessExecution {
  def prepareSessionCandidateC(core: ActionCall.Core, source: WorkspaceId, parent: WorkspaceId,
    alias: WorkspaceId, session: String, candidate: String): Consequence[SessionCandidateWorkspaceSelection] = {
    val execution = new Execution(core)
    execution.prepareSessionCandidateC(source, parent, alias, session, candidate)
  }
  /** Logical Git intent interpreted in the owning call's current UnitOfWork. */
  def executeGitC[A](core: ActionCall.Core, operation: GitOperation[A],
    workspaceIdentity: String = "sm-workflow-repository"): Consequence[GitExecutionResult[A]] = for {
    _ <- if (core != null && core.executionContext != null && operation != null) Consequence.unit
      else Consequence.stateConflict("Workflow typed Git owning call or intent is absent")
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, workspaceIdentity))
    target = GitTarget(workspace, if (workspaceIdentity == "sm-workflow-repository")
      RuntimeGitSelections.selected(core, operation) else None)
    execution = new Execution(core)
    result <- execution.runGitC(execution.prepareGit(target, operation))
    _ <- if (result != null && result.target == target && result.operation == operation) Consequence.unit
      else Consequence.stateConflict("Workflow Git result differs from its selected target or operation")
  } yield result

  /** Exact typed selected data; CNCF admits and narrows an explicitly granted base program. */
  def executeSelectedGitC[A](core: ActionCall.Core, operation: GitOperation[A],
    selection: GitSelectionParameters, workspaceIdentity: String): Consequence[GitExecutionResult[A]] = for {
    _ <- if (core != null && core.executionContext != null && operation != null && selection != null &&
        (operation match {
          case GitOperation.StageSelectedAll(id) => id == selection.identity
          case GitOperation.CheckSelectedIndex(id, _) => id == selection.identity
          case GitOperation.SelectedIndexChanges(id, _) => id == selection.identity
          case GitOperation.CommitSelected(id) => id == selection.identity
          case _ => false
        })) Consequence.unit
      else Consequence.stateConflict("Workflow selected Git target or operation is absent or crossed")
    workspace <- WorkspaceId.parseC(workspaceIdentity)
    target = GitTarget(workspace, Some(selection))
    execution = new Execution(core)
    result <- execution.runGitC(execution.prepareGit(target, operation))
    _ <- if (result != null && result.target == target && result.operation == operation) Consequence.unit
      else Consequence.stateConflict("Workflow selected Git result differs from its exact target or operation")
  } yield result

  /** Data narrowed from the owning native purpose request, never a process grant. */
  def executePurposeC[A](core: ActionCall.Core, operation: GitOperation[A],
    selection: GitSelectionParameters): Consequence[GitExecutionResult[A]] = for {
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    target = GitTarget(workspace, Some(selection))
    execution = new Execution(core)
    result <- execution.runGitC(execution.prepareGit(target, operation))
    _ <- if (result.target == target && result.operation == operation) Consequence.unit
      else Consequence.stateConflict("Purpose Git result crosses its admitted input")
  } yield result

  /** Ordinals select host-bound paths and never carry filenames. */
  def stageConflictC(core: ActionCall.Core, ordinal: Int): Consequence[GitExecutionResult[Unit]] = for {
    _ <- if (ordinal > 0) Consequence.unit else Consequence.stateConflict("Workflow Git semantic selection requires a positive ordinal")
    selection <- GitSelectionId.parseC("conflict-" + ordinal)
    result <- executeGitC(core, GitOperation.StageSelected(selection))
  } yield result

  def stageGoalCandidateC(core: ActionCall.Core, ordinal: Int): Consequence[GitExecutionResult[Unit]] = for {
    _ <- if (ordinal > 0) Consequence.unit else Consequence.stateConflict("Workflow Git semantic selection requires a positive ordinal")
    selection <- GitSelectionId.parseC("goal-path-" + ordinal)
    result <- executeGitC(core, GitOperation.StageSelectedAll(selection))
  } yield result

  /** Pass the already admitted literal candidate path for both runtime compositions. */
  def stageGoalCandidateC(core: ActionCall.Core, ordinal: Int, path: String): Consequence[GitExecutionResult[Unit]] =
    _goal_stage_c(core, ordinal, path).flatMap { (target, operation) =>
      executeSelectedGitC(core, operation, target.selection.get, target.workspaceId.value)
    }

  def preflightGoalCandidateStageC(core: ActionCall.Core, ordinal: Int, path: String): Consequence[Unit] =
    _goal_stage_c(core, ordinal, path).flatMap((target, operation) =>
      GitExecutionPreflight.validateC(core.executionContext, target, operation))

  /** The synthetic Start action carries the same exact bounded selection as normal continuation. */
  def preflightDelegateCommitC(core: ActionCall.Core): Consequence[Unit] = for {
    identity <- GitSelectionId.parseC("delegate-task")
    operation = GitOperation.CommitSelected(identity)
    selection <- RuntimeGitSelections.selected(core, operation).map(Consequence.success).getOrElse(
      Consequence.configurationInvalid("DelegateTask destination is missing its commit-selected binding"))
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
    _ <- GitExecutionPreflight.validateC(core.executionContext, GitTarget(workspace, Some(selection)), operation) match {
      case Consequence.Failure(cause) => Consequence.Failure(Consequence.configurationInvalid[Unit](
        "DelegateTask destination cannot use commit-selected (delegate-task)").conclusion.copy(previous = Some(cause)))
      case result => result
    }
  } yield ()

  /** Check the selected SBT declaration before preparation returns an importer. */
  def preflightBoundedSbtC(plan: Json, root: String, check: GoalPhaseNativeValidation.Check,
    expectedProgram: Option[String] = None): Consequence[Unit] =
    check.sbtKind.fold(Consequence.unit) { kind =>
      _preflight_sbt_program_c(plan, root, check.workspaceIdentity, kind.wire, kind == WorkflowSbtValidation.Kind.TestOnly,
        s"Workflow check '${check.identity}'", check.testOnlySuites, expectedProgram)
    }

  /** Select a registration by its operation and actual repository workspace.
    * Multiple applicable grants need the caller's existing explicit workspace. */
  private[admission] def planWorkspaceC(plan: Json, root: String, check: GoalPhaseNativeValidation.Check,
    workspace: Option[String]): Consequence[String] = {
    val alias = workspace.orElse(check.managedWorkspace)
    val candidates = plan.hcursor.get[Vector[Json]]("sbtPrograms").getOrElse(Vector.empty).flatMap { program =>
      program.hcursor.get[String]("target").toOption.filter(id => alias.forall(_ == id) &&
        program.hcursor.get[String]("operation").contains(check.kind.wire))
    }.distinct
    candidates.filter { id =>
      preflightBoundedSbtC(plan, root, check.copy(managedWorkspace = Some(id))).isSuccess
    } match {
      case Vector(selected) => Consequence.success(selected)
      case _ => Consequence.configurationInvalid(
        s"Check '${check.identity}' needs one granted ${check.kind.wire} workspace and an applicable program at the selected repository root")
    }
  }

  private[admission] def preflightFixedSbtC(plan: Json, root: String, workspace: String,
    kind: WorkflowSbtValidation.Kind, subject: String): Consequence[Unit] =
    _preflight_sbt_program_c(plan, root, workspace, kind.wire, kind == WorkflowSbtValidation.Kind.TestOnly, subject)

  /** Check the existing publish-local declaration before preparation returns an importer. */
  def preflightPublishLocalC(plan: Json, root: String, workspace: String, subject: String): Consequence[Unit] =
    _preflight_sbt_program_c(plan, root, workspace, "publish-local", testonly = false, subject)

  private def _preflight_sbt_program_c(plan: Json, root: String, workspace: String, operation: String,
    testonly: Boolean, subject: String, suites: Option[WorkflowSbtValidation.TestOnlySuites] = None,
    expectedprogram: Option[String] = None): Consequence[Unit] = {
    val diagnostic = s"$subject ($operation, $workspace)"
    val owner = SmWorkflowComponent.componentId.name
    val roots = plan.hcursor.get[Vector[Json]]("workspaces").getOrElse(Vector.empty)
      .filter(_.hcursor.get[String]("identity").contains(workspace))
    val programs = plan.hcursor.get[Vector[Json]]("sbtPrograms").getOrElse(Vector.empty).filter { row =>
      row.hcursor.get[String]("target").contains(workspace) && row.hcursor.get[String]("operation").contains(operation)
    }
    for {
      _ <- if (roots.size == 1 && roots.head.hcursor.get[String]("root").contains(root)) Consequence.unit
        else Consequence.configurationInvalid(diagnostic + " needs one workspace at the selected repository root")
      program <- if (programs.size == 1) Consequence.success(programs.head)
        else Consequence.configurationInvalid(diagnostic + " needs one fixed SBT program")
      _ <- if (expectedprogram.forall(program.hcursor.get[String]("identity").contains)) Consequence.unit
        else Consequence.configurationInvalid(diagnostic + " differs from the retained SBT program identity")
      _ <- if (!testonly || testOnlyProgramAccepts(program, suites)) Consequence.unit
        else Consequence.configurationInvalid(diagnostic + " needs an allowed literal TestOnly suite selection")
      capability <- program.hcursor.get[String]("capability").toOption.filter(_.nonEmpty).map(Consequence.success)
        .getOrElse(Consequence.configurationInvalid(diagnostic + " needs a declared process capability"))
      granted = plan.hcursor.get[Vector[Json]]("grants").getOrElse(Vector.empty).exists { row =>
        row.hcursor.get[String]("componentId").contains(owner) &&
          row.hcursor.get[Vector[String]]("capabilities").toOption.exists(_.contains(capability))
      }
      managed = plan.hcursor.get[Vector[Json]]("workspaceGrants").getOrElse(Vector.empty).exists { row =>
        row.hcursor.get[String]("componentId").contains(owner) && row.hcursor.get[String]("workspaceId").contains(workspace) &&
          row.hcursor.get[String]("access").contains("manage")
      }
      _ <- if (granted) Consequence.unit else Consequence.configurationInvalid(diagnostic + " needs Component capability " + capability)
      _ <- if (managed) Consequence.unit else Consequence.configurationInvalid(diagnostic + " needs Component workspace manage access")
    } yield ()
  }

  /** This is a host declaration check only. CNCF still admits the typed target
    * and determines the actual executable, arguments, limits and result. */
  private[admission] def testOnlyProgramAccepts(program: Json,
    suites: Option[WorkflowSbtValidation.TestOnlySuites]): Boolean = {
    val cursor = program.hcursor
    val classes = cursor.get[Vector[String]]("testClasses").getOrElse(Vector.empty)
    val discovered = cursor.get[Boolean]("discoveredTests").contains(true)
    suites match {
      case None => !discovered && classes.nonEmpty && classes.forall(_.nonEmpty)
      case Some(selected) => selected.valid && (cursor.get[String]("suitePackage").toOption match {
        case Some(prefix) => classes.isEmpty && prefix.nonEmpty && selected.classes.forall(_.startsWith(prefix + "."))
        case None => !discovered && selected.classes.forall(classes.contains)
      })
    }
  }

  private def _goal_stage_c(core: ActionCall.Core, ordinal: Int, path: String): Consequence[(GitTarget, GitOperation[Unit])] = for {
    _ <- if (ordinal > 0) Consequence.unit else Consequence.stateConflict("Workflow Git semantic selection requires a positive ordinal")
    identity <- GitSelectionId.parseC("goal-path-" + ordinal)
    selected <- GitPath.parseC(path)
    workspace <- WorkspaceId.parseC(RepositorySyncDirectoryList.workspace(core, "sm-workflow-repository"))
  } yield (GitTarget(workspace, Some(GitSelectionParameters(identity, Vector(selected), None))),
    GitOperation.StageSelectedAll(identity))

  /** Only CNCF's exact program-definition policy failure proves this stage never launched. */
  def firstStageProgramUnavailable(conclusion: Conclusion): Boolean = {
    val expected = Consequence.argumentPolicyViolation[Unit]("git", GoalPhaseStagePrelaunchRecovery.policy,
      "one definition for the same admitted binding, operation and selection", "unavailable").conclusion
    def _facets_(value: Conclusion) = value.observation.cause.descriptor.facets.filterNot {
      case _: Descriptor.Facet.SrcPos => true
      case _ => false
    }
    conclusion.previous.isEmpty && conclusion.observation.taxonomy == expected.observation.taxonomy &&
      conclusion.observation.cause.kind == expected.observation.cause.kind && _facets_(conclusion) == _facets_(expected)
  }

  private def _ordinal_c(ordinal: Int, maximum: Int): Consequence[Unit] =
    if (ordinal > 0 && ordinal <= maximum) Consequence.unit
    else Consequence.stateConflict("Workflow Git semantic selection exceeds its host ordinal bounds")

  /** The host binds the logical selected check to typed Compile/Test/TestOnly authority.
    * No executable or command vector can be supplied by a semantic result.
    */
  def repositoryValidationC(core: ActionCall.Core, ordinal: Int,
    kind: WorkflowSbtValidation.Kind = WorkflowSbtValidation.Kind.Test,
    lintBase: Option[String] = None, workspaceIdentity: Option[String] = None,
    testOnlySuites: Option[WorkflowSbtValidation.TestOnlySuites] = None): Consequence[SbtExecutionResult] = for {
    _ <- if (core != null && core.executionContext != null && kind != null && ordinal > 0) Consequence.unit
      else Consequence.stateConflict("Workflow repository validation selection is incomplete")
    workspace <- WorkspaceId.parseC(workspaceIdentity.getOrElse("sm-workflow-repository-validation-" + ordinal))
    lint <- _fix_check_lint_c(core, kind, workspace, lintBase, None)
    target <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(workspace, lintInput = lint,
      suiteClasses = testOnlySuites.map(_.classes)))
    operation = kind match {
      case WorkflowSbtValidation.Kind.Compile => SbtOperation.Compile
      case WorkflowSbtValidation.Kind.TestCompile => SbtOperation.TestCompile
      case WorkflowSbtValidation.Kind.Test => SbtOperation.Test
      case WorkflowSbtValidation.Kind.TestOnly => SbtOperation.TestOnly
      case WorkflowSbtValidation.Kind.FixCheck => SbtOperation.FixCheck
    }
    execution = new Execution(core)
    result <- execution.runSbtC(execution.prepareSbt(target, kind))
    _ <- if (result != null && result.target == target && result.operation == operation) Consequence.unit
      else Consequence.stateConflict("Workflow repository validation result differs from its selected target or operation")
  } yield result

  /** Execute the producer's exact TestOnly intent in this call's owning UoW. */
  def validationOperationC(core: ActionCall.Core, bound: B.BoundOperation): Consequence[SbtExecutionResult] = for {
    _ <- if (core != null && core.executionContext != null && bound != null && bound.operation != null &&
        bound.operation.selector != null && bound.intent != null && bound.intent.target != null &&
        bound.intent.target.workspaceId != null.asInstanceOf[WorkspaceId] && bound.intent.target.scenario != null &&
        bound.intent.operation == SbtOperation.TestOnly && bound.intent.target.scenario.exists(s => s != null &&
          s.suiteClassName == bound.operation.selector.suiteClassName && s.testName == bound.operation.selector.testName))
      Consequence.unit else Consequence.stateConflict("Workflow metadata validation requires its exact bound TestOnly selector")
    _ <- WorkspaceId.parseC(bound.intent.target.workspaceId.value)
    target <- RepositorySyncConsumedInputs.targetC(core, bound.intent.target)
    execution = new Execution(core)
    result <- execution.runSbtC(execution.prepareSbt(target, WorkflowSbtValidation.Kind.TestOnly))
    _ <- if (result != null && result.operation == bound.intent.operation && result.target == target)
      Consequence.unit else Consequence.stateConflict("Workflow metadata validation result differs from its exact selected target or operation")
  } yield result

  def discoveryBuildAttemptC(core: ActionCall.Core, workspaceIdentity: String,
    expectedWorkspaceRoot: Option[Path] = None, compilerEvidenceRequested: Boolean = false): Consequence[SbtExecutionAttempt] = for {
    workspace <- WorkspaceId.parseC(workspaceIdentity)
    target <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(workspace, validationDiscovery = true,
      compilerEvidenceRequested = compilerEvidenceRequested))
    execution = new Execution(core)
    result <- _validation_attempt_c(core, target, SbtOperation.TestCompile, expectedWorkspaceRoot)(
      execution.runSbtAttemptC(execution.prepareDiscovery(target)))
  } yield result

  def validationBatchAttemptC(core: ActionCall.Core, workspaceIdentity: String,
    cases: Vector[SbtValidationMode.Case]): Consequence[SbtExecutionAttempt] = for {
    workspace <- WorkspaceId.parseC(workspaceIdentity)
    target <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(workspace, validationBatch = cases))
    execution = new Execution(core)
    result <- execution.runSbtAttemptC(execution.prepareSbtAttempt(target, WorkflowSbtValidation.Kind.TestOnly))
    _ <- attemptTargetC(result, target, SbtOperation.TestOnly)
  } yield result

  private[admission] def reviewTestCaseAttemptC(core: ActionCall.Core, workspace: String,
    scenario: org.goldenport.cncf.processexecution.SbtScenarioSelection,
    root: Path, compilerEvidenceRequested: Boolean = false): Consequence[SbtExecutionAttempt] = for {
    _ <- scenario.validateC
    id <- WorkspaceId.parseC(workspace)
    target <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(id, scenario = Some(scenario),
      compilerEvidenceRequested = compilerEvidenceRequested))
    execution = new Execution(core)
    result <- _validation_attempt_c(core, target, SbtOperation.TestOnly, Some(root))(
      execution.runSbtAttemptC(execution.prepareSbtAttempt(target, WorkflowSbtValidation.Kind.TestOnly)))
  } yield result

  /** Admission and uncertain execution remain distinct from observed process facts. */
  def repositoryValidationAttemptC(core: ActionCall.Core, ordinal: Int,
    kind: WorkflowSbtValidation.Kind = WorkflowSbtValidation.Kind.Test,
    workspaceIdentity: Option[String] = None,
    estimate: Option[SbtValidationEstimate] = None,
    lintBase: Option[String] = None,
    lintCandidateWorkspace: Option[String] = None,
    expectedWorkspaceRoot: Option[Path] = None,
    testScope: SbtTestScope = SbtTestScope.Full, compilerEvidenceRequested: Boolean = false,
    testOnlySuites: Option[WorkflowSbtValidation.TestOnlySuites] = None): Consequence[SbtExecutionAttempt] =
    repositoryValidationTargetedAttemptC(core, ordinal, kind, workspaceIdentity, estimate, lintBase,
      lintCandidateWorkspace, expectedWorkspaceRoot, testScope, compilerEvidenceRequested = compilerEvidenceRequested,
      testOnlySuites = testOnlySuites)
      .map(_._2)

  private[admission] def repositoryValidationTargetedAttemptC(core: ActionCall.Core, ordinal: Int,
    kind: WorkflowSbtValidation.Kind, workspaceIdentity: Option[String],
    estimate: Option[SbtValidationEstimate] = None, lintBase: Option[String] = None,
    lintCandidateWorkspace: Option[String] = None,
    expectedWorkspaceRoot: Option[Path] = None,
    testScope: SbtTestScope = SbtTestScope.Full, lintPaths: Option[Vector[String]] = None,
    compilerEvidenceRequested: Boolean = false,
    testOnlySuites: Option[WorkflowSbtValidation.TestOnlySuites] = None): Consequence[(SbtTarget, SbtExecutionAttempt)] = for {
    _ <- if (core != null && core.executionContext != null && kind != null && ordinal > 0) Consequence.unit
      else Consequence.stateConflict("Workflow repository validation selection is incomplete")
    _ <- if (testScope != null && (testScope == SbtTestScope.Full || kind == WorkflowSbtValidation.Kind.Test)) Consequence.unit
      else Consequence.stateConflict("Admission scope requires the typed Test operation")
    workspace <- WorkspaceId.parseC(workspaceIdentity.getOrElse("sm-workflow-repository-validation-" + ordinal))
    basetarget <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(workspace, validationEstimate = estimate, testScope = testScope,
      compilerEvidenceRequested = compilerEvidenceRequested, suiteClasses = testOnlySuites.map(_.classes)))
    lint = _fix_check_lint_c(core, kind, workspace, lintBase, lintCandidateWorkspace, lintPaths)
    operation = validationOperation(kind)
    result <- lint match {
      case Consequence.Failure(reason) =>
        // Preparation failed before any SBT dispatch. Retain the existing
        // admission-rejection alternative, never a process receipt or UNKNOWN
        // SBT effect inferred from a configuration/parser failure.
        Consequence.success((basetarget, SbtExecutionAttempt.AdmissionRejected(basetarget, operation, reason)))
      case Consequence.Success(input) =>
        val target = basetarget.copy(lintInput = input)
        val execution = new Execution(core)
        _validation_attempt_c(core, target, operation, expectedWorkspaceRoot)(
          execution.runSbtAttemptC(execution.prepareSbtAttempt(target, kind))).map(result => target -> result)
    }
  } yield result

  private[admission] def managedValidationOperationTargetC(core: ActionCall.Core,
    bound: B.BoundOperation): Consequence[SbtTarget] = for {
    _ <- if (bound != null && bound.operation != null && bound.operation.selector != null &&
        bound.intent != null && bound.intent.operation == SbtOperation.TestOnly &&
        bound.intent.target.scenario.exists(s => s != null && s.suiteClassName == bound.operation.selector.suiteClassName &&
          s.testName == bound.operation.selector.testName)) Consequence.unit
      else Consequence.stateConflict("Workflow metadata validation requires its exact bound TestOnly selector")
    target <- RepositorySyncConsumedInputs.targetC(core, bound.intent.target)
  } yield target

  /** Prepare the same ordinary target without dispatching an effect. */
  private[admission] def managedValidationTargetC(core: ActionCall.Core, ordinal: Int,
    kind: WorkflowSbtValidation.Kind, workspaceIdentity: Option[String],
    lintBase: Option[String] = None, testScope: SbtTestScope = SbtTestScope.Full,
    lintPaths: Option[Vector[String]] = None, compilerEvidenceRequested: Boolean = false,
    lintCandidateWorkspace: Option[String] = None,
    testOnlySuites: Option[WorkflowSbtValidation.TestOnlySuites] = None): Consequence[SbtTarget] = for {
    workspace <- WorkspaceId.parseC(workspaceIdentity.getOrElse("sm-workflow-repository-validation-" + ordinal))
    lint <- _fix_check_lint_c(core, kind, workspace, lintBase, lintCandidateWorkspace, lintPaths)
    target <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(workspace, lintInput = lint, testScope = testScope,
      compilerEvidenceRequested = compilerEvidenceRequested, suiteClasses = testOnlySuites.map(_.classes)))
  } yield target

  private[admission] def launchSbtCompletionC(core: ActionCall.Core, intent: WorkflowSbtCompletion.Intent,
    expectedWorkspaceRoot: Option[Path]): Consequence[SbtDurableExecutionAttempt[WorkflowSbtCompletion.Context]] =
    checkValidationWorkspaceC(core, intent.target.workspace, expectedWorkspaceRoot) match {
      case Consequence.Failure(reason) => Consequence.success(SbtDurableExecutionAttempt.PreLaunchRejected(reason))
      case Consequence.Success(_) => runSbtCompletionC(core, intent.target.sbt, intent.operation, intent)
    }

  private def _fix_check_lint_c(core: ActionCall.Core, kind: WorkflowSbtValidation.Kind,
    workspace: WorkspaceId, base: Option[String], candidateworkspace: Option[String],
    lintPaths: Option[Vector[String]] = None): Consequence[Option[SbtLintInput]] =
    if (kind != WorkflowSbtValidation.Kind.FixCheck) Consequence.success(None)
    else WorkflowFixCheckPolicy.globalEnabledC(core).flatMap {
      case true =>
        WorkflowScalaLintAction.prepareC(core, workspace.value, base, candidateworkspace, lintPaths)
      case _ => Consequence.configurationInvalid("FixCheck is disabled by the sm-workflow host")
    }

  def validationOperationAttemptC(core: ActionCall.Core, bound: B.BoundOperation,
    expectedWorkspaceRoot: Option[Path] = None, compilerEvidenceRequested: Boolean = false): Consequence[SbtExecutionAttempt] = for {
    _ <- if (core != null && core.executionContext != null && bound != null && bound.operation != null &&
        bound.operation.selector != null && bound.intent != null && bound.intent.target != null &&
        bound.intent.target.workspaceId != null.asInstanceOf[WorkspaceId] && bound.intent.target.scenario != null &&
        bound.intent.operation == SbtOperation.TestOnly && bound.intent.target.scenario.exists(s => s != null &&
          s.suiteClassName == bound.operation.selector.suiteClassName && s.testName == bound.operation.selector.testName))
      Consequence.unit else Consequence.stateConflict("Workflow metadata validation requires its exact bound TestOnly selector")
    _ <- WorkspaceId.parseC(bound.intent.target.workspaceId.value)
    requested = if (compilerEvidenceRequested) bound.intent.target.copy(compilerEvidenceRequested = true) else bound.intent.target
    target <- RepositorySyncConsumedInputs.targetC(core, requested)
    execution = new Execution(core)
    result <- _validation_attempt_c(core, target, bound.intent.operation, expectedWorkspaceRoot)(
      execution.runSbtAttemptC(execution.prepareSbtAttempt(target, WorkflowSbtValidation.Kind.TestOnly)))
  } yield result

  private[admission] def validationWorkspaceRootC(expected: Path, actual: String): Consequence[Unit] =
    if (expected != null && expected.isAbsolute && expected == expected.normalize && actual == expected.toString)
      Consequence.unit
    else Consequence.stateConflict("Workflow validation workspace does not match the selected candidate checkout")

  private[admission] def runSbtCompletionC(core: ActionCall.Core, target: SbtTarget, operation: SbtOperation,
    intent: WorkflowSbtCompletion.Intent): Consequence[SbtDurableExecutionAttempt[WorkflowSbtCompletion.Context]] = for {
    _ <- if (intent.valid && intent.operation == operation &&
        intent.target.identity == SbtCompletionTargetIdentity.from(target)) Consequence.unit
      else Consequence.stateConflict("SBT launch differs from its saved execution intent")
    id <- intent.executionId match {
      case value: ProcessExecutionId => Consequence.success(value)
      case _: StoredProcessExecutionId.LegacyUuid =>
        Consequence.stateConflict("Launching a saved legacy SBT UUID requires its original runtime pair")
    }
    attempt <- new Execution(core).runDurableSbtC(target, operation, id, intent.ownerContext)
    _ <- attempt match {
      case SbtDurableExecutionAttempt.Uncertain(actual, _) if actual != id =>
        Consequence.stateConflict("Uncertain SBT execution differs from its saved ID")
      case _ => Consequence.unit
    }
  } yield attempt

  private[admission] def readSbtCompletionC(core: ActionCall.Core,
    intent: WorkflowSbtCompletion.Intent): Consequence[Option[WorkflowSbtCompletion.Observed]] =
    new Execution(core).readCompletionC(intent.executionId).flatMap(WorkflowSbtCompletion.observedC(intent, _))

  private[admission] def readProcessOutputC(core: ActionCall.Core, executionId: StoredProcessExecutionId, stream: ProcessExecutionStream,
    offset: Long, length: Int): Consequence[ProcessOutputRange] =
    new Execution(core).readOutputC(executionId, stream, offset, length)

  private[admission] def checkValidationWorkspaceC(core: ActionCall.Core, workspace: WorkspaceId,
    expected: Option[Path]): Consequence[Unit] = expected.fold(Consequence.unit) { root =>
      for {
        plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(core)
        rows <- plan.hcursor.get[Vector[Json]]("workspaces").fold(e => Consequence.stateConflict(e.message), Consequence.success)
        actual <- rows.filter(_.hcursor.get[String]("identity").contains(workspace.value)) match {
          case Vector(row) => row.hcursor.get[String]("root").fold(e => Consequence.stateConflict(e.message), Consequence.success)
          case _ => Consequence.stateConflict("Workflow validation requires one fixed workspace binding for " + workspace.value)
        }
        _ <- validationWorkspaceRootC(root, actual)
      } yield ()
    }

  private def _validation_attempt_c(core: ActionCall.Core, target: SbtTarget, operation: SbtOperation,
    expected: Option[Path])(run: => Consequence[SbtExecutionAttempt]): Consequence[SbtExecutionAttempt] = {
    val binding = checkValidationWorkspaceC(core, target.workspaceId, expected)
    val attempt = binding match {
      case Consequence.Success(_) => run
      case Consequence.Failure(reason) => Consequence.success(SbtExecutionAttempt.AdmissionRejected(target, operation, reason))
    }
    attempt.flatMap(result => attemptTargetC(result, target, operation).map(_ => result))
  }

  private[admission] def validationOperation(kind: WorkflowSbtValidation.Kind): SbtOperation = kind match {
    case WorkflowSbtValidation.Kind.Compile => SbtOperation.Compile
    case WorkflowSbtValidation.Kind.TestCompile => SbtOperation.TestCompile
    case WorkflowSbtValidation.Kind.Test => SbtOperation.Test
    case WorkflowSbtValidation.Kind.TestOnly => SbtOperation.TestOnly
    case WorkflowSbtValidation.Kind.FixCheck => SbtOperation.FixCheck
  }

  private[admission] def attemptTargetC(value: SbtExecutionAttempt, target: SbtTarget, operation: SbtOperation): Consequence[Unit] = {
    val matches = value match {
      case SbtExecutionAttempt.Observed(result) => result != null && result.target == target && result.operation == operation
      case SbtExecutionAttempt.AdmissionRejected(actual, selected, conclusion) => actual == target && selected == operation && conclusion != null
      case SbtExecutionAttempt.Uncertain(actual, selected, conclusion) => actual == target && selected == operation && conclusion != null
      case _ => false
    }
    if (matches) Consequence.unit
    else Consequence.stateConflict("Workflow validation attempt differs from its exact selected target or operation")
  }

  def validationCheckAttemptC(core: ActionCall.Core,
    target: ValidationCheckTarget,
    returnedError: Option[org.goldenport.Conclusion => Consequence[ValidationCheckExecutionAttempt]] = None): Consequence[ValidationCheckExecutionAttempt] = for {
    _ <- if (core != null && core.executionContext != null && target != null) Consequence.unit
      else Consequence.stateConflict("Workflow native validation check has no owning call or target")
    result <- new Execution(core).runValidationCheckAttemptC(target) match {
      case Consequence.Failure(reason) => returnedError.fold[Consequence[ValidationCheckExecutionAttempt]](
        Consequence.Failure(reason))(_(reason))
      case other => other
    }
    matched = result match {
      case ValidationCheckExecutionAttempt.Observed(value) =>
        value != null && value.target == target && value.operation == ValidationCheckOperation.Run
      case ValidationCheckExecutionAttempt.AdmissionRejected(actual, operation, conclusion) =>
        actual == target && operation == ValidationCheckOperation.Run && conclusion != null
      case ValidationCheckExecutionAttempt.Uncertain(actual, operation, conclusion) =>
        actual == target && operation == ValidationCheckOperation.Run && conclusion != null
      case _ => false
    }
    _ <- if (matched) Consequence.unit else Consequence.stateConflict("Workflow native validation result differs from its selected intent")
  } yield result

  enum CommonValidationAttempt {
    case Observed(value: WorkflowValidation.NativeObservation)
    case AdmissionRejected(cause: Conclusion)
    case Uncertain(cause: Conclusion)
  }

  def commonValidationAttemptC(core: ActionCall.Core, request: WorkflowValidation.Request,
    returnedError: Option[Conclusion => Consequence[CommonValidationAttempt]] = None): Consequence[CommonValidationAttempt] = {
    def _returned_(result: Consequence[CommonValidationAttempt]): Consequence[CommonValidationAttempt] = result match {
      case Consequence.Failure(reason) => returnedError.fold[Consequence[CommonValidationAttempt]](Consequence.Failure(reason))(_(reason))
      case other => other
    }
    val flutter = request.fixedBinding.exists(_.hcursor.get[String]("operation").toOption.exists(Set("analyze", "test", "build")))
    if (flutter) _returned_(for {
      _ <- if (WorkflowFlutterValidation.bindingValid(request)) Consequence.unit
        else Consequence.configurationInvalid("Flutter request differs from its fixed host binding")
      plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(core)
      programs = plan.hcursor.get[Vector[Json]]("flutterPrograms").getOrElse(Vector.empty)
      _ <- if (request.fixedBinding.exists(binding => programs.count(_ == binding) == 1)) Consequence.unit
        else Consequence.configurationInvalid("Flutter fixed host binding is absent or changed")
      target <- WorkflowFlutterValidation.targetC(request)
      result <- new Execution(core).runFlutterAttemptC(target)
      actual <- result match {
        case FlutterExecutionAttempt.Observed(value) => WorkflowFlutterValidation.observedC(request, value).map(CommonValidationAttempt.Observed.apply)
        case FlutterExecutionAttempt.AdmissionRejected(selected, operation, cause) if selected == target &&
            operation == _flutter_operation(target) && cause != null => Consequence.success(CommonValidationAttempt.AdmissionRejected(cause))
        case FlutterExecutionAttempt.Uncertain(selected, operation, cause) if selected == target &&
            operation == _flutter_operation(target) && cause != null => Consequence.success(CommonValidationAttempt.Uncertain(cause))
        case _ => Consequence.stateConflict("Flutter attempt differs from its selected intent")
      }
    } yield actual)
    else _returned_(for {
      workspace <- WorkspaceId.parseC(request.workspace)
      identity <- ValidationCheckId.parseC(request.check)
      result <- validationCheckAttemptC(core, ValidationCheckTarget(workspace, identity))
      actual <- result match {
        case ValidationCheckExecutionAttempt.Observed(value) => WorkflowValidation.nativeObservationC(request, value).map(CommonValidationAttempt.Observed.apply)
        case ValidationCheckExecutionAttempt.AdmissionRejected(_, _, cause) => Consequence.success(CommonValidationAttempt.AdmissionRejected(cause))
        case ValidationCheckExecutionAttempt.Uncertain(_, _, cause) => Consequence.success(CommonValidationAttempt.Uncertain(cause))
      }
    } yield actual)
  }

  private def _flutter_operation(target: FlutterTarget): FlutterOperation = target match {
    case _: FlutterAnalyzeTarget => FlutterOperation.Analyze
    case _: FlutterTestTarget => FlutterOperation.Test
    case _: FlutterBuildTarget => FlutterOperation.Build
  }

  /** Preserve the originating command failure, including its complete cause chain. */
  private[admission] def validationExecutionError[A](cause: org.goldenport.Conclusion): Consequence[A] =
    Consequence.Failure(cause)

  /** A host-bound local publication runs through this call's existing UoW.
    * Publication necessity and retained intent belong to LocalPublication.
    */
  def publishLocalAttemptC(core: ActionCall.Core, workspaceIdentity: String): Consequence[SbtExecutionAttempt] = for {
    workspace <- WorkspaceId.parseC(workspaceIdentity)
    target = SbtTarget(workspace)
    execution = new Execution(core)
    result <- execution.runSbtAttemptC(execution.preparePublication(target))
    _ <- attemptTargetC(result, target, SbtOperation.PublishLocal)
  } yield result

  /** The host fixes the selected Step's message and commit identity. */
  def commitGoalStepC(core: ActionCall.Core, ordinal: Int): Consequence[GitExecutionResult[Unit]] = for {
    _ <- _ordinal_c(ordinal, 65)
    selection <- GitSelectionId.parseC("goal-step-" + ordinal)
    result <- executeGitC(core, GitOperation.CommitSelected(selection))
  } yield result

  private[admission] final case class GoalIndexPreparation(check: GitIndexCheck, selectedPaths: Vector[String])

  def checkGoalIndexC(core: ActionCall.Core, ordinal: Int, parent: String): Consequence[GitIndexCheck] =
    checkGoalIndexPreparationC(core, ordinal, parent).map(_.check)

  private[admission] def checkGoalIndexPreparationC(core: ActionCall.Core, ordinal: Int,
    parent: String): Consequence[GoalIndexPreparation] = for {
    _ <- _ordinal_c(ordinal, 65)
    selection <- GitSelectionId.parseC("goal-step-" + ordinal)
    selected <- GitObjectId.parseC(parent)
    result <- executeGitC(core, GitOperation.CheckSelectedIndex(selection, selected))
    value <- result.valueC
    _ <- if (result.selectedPaths != null && result.selectedPaths.forall(_ != null)) Consequence.unit
      else Consequence.stateConflict("Selected Step index preparation has no actual physical selection")
  } yield GoalIndexPreparation(value, result.selectedPaths.map(_.value))

  def goalIndexChangesC(core: ActionCall.Core, ordinal: Int, parent: String): Consequence[Vector[GitTreeChange]] = for {
    _ <- _ordinal_c(ordinal, 65)
    selection <- GitSelectionId.parseC("goal-step-" + ordinal)
    selected <- GitObjectId.parseC(parent)
    result <- executeGitC(core, GitOperation.SelectedIndexChanges(selection, selected))
    value <- result.valueC
  } yield value

  private final class Execution(val core: ActionCall.Core) extends ProcedureActionCall {
    def prepareSessionCandidateC(source: WorkspaceId, parent: WorkspaceId, alias: WorkspaceId,
      session: String, candidate: String): Consequence[SessionCandidateWorkspaceSelection] =
      executeProgram(ConsequenceT.liftF(Free.liftF(UnitOfWorkOp.SessionCandidatePrepare(source, parent, alias, session, candidate))))
    def prepareDiscovery(target: SbtTarget): ExecUowM[SbtExecutionAttempt] = sbt_test_compile_attempt(target)
    def preparePublication(target: SbtTarget): ExecUowM[SbtExecutionAttempt] = sbt_publish_local_attempt(target)
    // Typed constructors and executeProgram borrow the actual owning UoW.
    // CNCF interprets its current authority and owns the managed lifecycle.
    def prepareSbt(target: SbtTarget, kind: WorkflowSbtValidation.Kind): ExecUowM[SbtExecutionResult] = kind match {
      case WorkflowSbtValidation.Kind.Compile => sbt_compile(target)
      case WorkflowSbtValidation.Kind.TestCompile => sbt_test_compile(target)
      case WorkflowSbtValidation.Kind.Test => sbt_test(target, target.testScope)
      case WorkflowSbtValidation.Kind.TestOnly => sbt_test_only(target)
      case WorkflowSbtValidation.Kind.FixCheck => sbt_fix_check(target)
    }
    def runSbtC(program: ExecUowM[SbtExecutionResult]): Consequence[SbtExecutionResult] = executeProgram(program)
    def prepareSbtAttempt(target: SbtTarget, kind: WorkflowSbtValidation.Kind): ExecUowM[SbtExecutionAttempt] = kind match {
      case WorkflowSbtValidation.Kind.Compile => sbt_compile_attempt(target)
      case WorkflowSbtValidation.Kind.TestCompile => sbt_test_compile_attempt(target)
      case WorkflowSbtValidation.Kind.Test => sbt_test_attempt(target, target.testScope)
      case WorkflowSbtValidation.Kind.TestOnly => sbt_test_only_attempt(target)
      case WorkflowSbtValidation.Kind.FixCheck => sbt_fix_check_attempt(target)
    }
    def runSbtAttemptC(program: ExecUowM[SbtExecutionAttempt]): Consequence[SbtExecutionAttempt] = executeProgram(program)
    def runDurableSbtC(target: SbtTarget, operation: SbtOperation, id: ProcessExecutionId,
      context: WorkflowSbtCompletion.Context): Consequence[SbtDurableExecutionAttempt[WorkflowSbtCompletion.Context]] =
      executeProgram(sbt_exec_durable_attempt(target, operation, id, context.candidateTree.value, Some(context)))
    def readCompletionC(id: StoredProcessExecutionId): Consequence[SbtCompletionState[WorkflowSbtCompletion.Context]] =
      executeProgram(sbt_completion[WorkflowSbtCompletion.Context](id))
    def readOutputC(id: StoredProcessExecutionId, stream: ProcessExecutionStream, offset: Long, length: Int): Consequence[ProcessOutputRange] =
      executeProgram(process_output_range(id, stream, offset, length))
    def runValidationCheckAttemptC(target: ValidationCheckTarget): Consequence[ValidationCheckExecutionAttempt] =
      executeProgram(validation_check_attempt(target))
    def runFlutterAttemptC(target: FlutterTarget): Consequence[FlutterExecutionAttempt] = target match {
      case value: FlutterAnalyzeTarget => executeProgram(flutter_analyze_attempt(value))
      case value: FlutterTestTarget => executeProgram(flutter_test_attempt(value))
      case value: FlutterBuildTarget => executeProgram(flutter_build_attempt(value))
    }
    def prepareGit[A](target: GitTarget, operation: GitOperation[A]): ExecUowM[GitExecutionResult[A]] = operation match {
      case GitOperation.Branch => git_branch(target)
      case GitOperation.Root => git_root(target)
      case GitOperation.Worktrees => git_worktrees(target)
      case GitOperation.RemoteTip => git_remote_tip(target)
      case GitOperation.Head => git_head(target)
      case GitOperation.Tree => git_tree(target)
      case GitOperation.Status => git_status(target)
      case GitOperation.Shallow => git_shallow(target)
      case GitOperation.Replacements => git_replacements(target)
      case GitOperation.MergeHead => git_merge_head(target)
      case GitOperation.TrackingTip => git_tracking_tip(target)
      case GitOperation.Relation => git_relation(target)
      case GitOperation.MergeBase => git_merge_base(target)
      case GitOperation.StageFullState => git_stage_full_state(target)
      case GitOperation.IndexTree => git_index_tree(target)
      case GitOperation.UnmergedIndex => git_unmerged_index(target)
      case GitOperation.Fetch => git_fetch(target)
      case GitOperation.FastForward(tip) => git_fast_forward(target, tip)
      case GitOperation.PendingMerge(tip) => git_pending_merge(target, tip)
      case GitOperation.CommitPending => git_commit_pending(target)
      case GitOperation.Push(tip, branch) => git_push(target, tip, branch)
      case GitOperation.CreateCheckpoint(tree, parent) => git_create_checkpoint(target, tree, parent)
      case GitOperation.InstallCheckpoint(commit, parent) => git_install_checkpoint(target, commit, parent)
      case GitOperation.CommitMetadata(commit) => git_commit_metadata(target, commit)
      case GitOperation.BlobContent(blob) => git_blob_content(target, blob)
      case GitOperation.CheckPendingIndex(parent) => git_check_pending_index(target, parent)
      case GitOperation.PendingDiff(parent) => git_pending_diff(target, parent)
      case GitOperation.PendingPaths(parent) => git_pending_paths(target, parent)
      case GitOperation.CandidateIndexChanges(tree) =>
        ConsequenceT.liftF(Free.liftF(UnitOfWorkOp.GitExec(target, GitOperation.CandidateIndexChanges(tree))))
      case GitOperation.StageSelected(selection) => git_stage_selected(target, selection)
      case GitOperation.StageSelectedAll(selection) => git_stage_selected_all(target, selection)
      case GitOperation.CommitSelected(selection) => git_commit_selected(target, selection)
      case GitOperation.CheckSelectedIndex(selection, parent) => git_check_selected_index(target, selection, parent)
      case GitOperation.SelectedIndexChanges(selection, parent) => git_selected_index_changes(target, selection, parent)
      case GitOperation.TreeEntries(tree, selection) => git_tree_entries(target, tree, selection)
      case GitOperation.CheckIgnore(selection) => git_check_ignore(target, selection)
      case GitOperation.TreeChanges(before, after) => git_tree_changes(target, before, after)
      case GitOperation.PreparePurposeCandidate(id, request) => git_prepare_purpose_candidate(target, id, request)
      case GitOperation.MaterializePurposeCandidate(id, candidate, workspace) => git_materialize_purpose_candidate(target, id, candidate, workspace)
      case GitOperation.CommitPurposeCandidate(id, candidate) => git_commit_purpose_candidate(target, id, candidate)
    }
    def runGitC[A](program: ExecUowM[GitExecutionResult[A]]): Consequence[GitExecutionResult[A]] = executeProgram(program)
    def execute(): Consequence[OperationResponse] =
      Consequence.stateConflict("Workflow managed process projection is not a public Operation")
  }
}
