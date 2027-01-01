package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Path, Paths}
import io.circe.Json
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.config.{ComponentInitializationParameters, CncfConfigurationParameterCatalog}
import org.goldenport.configuration.{ConfigurationValue, ResolvedConfiguration}
import RepositorySyncNativeMergeValidation as V
import WorkflowSbtValidation.Kind

/** Shared initialization describes available checks and inputs, not check results.
  * Actual fetched deltas and retained native evidence still select/exempt work.
  * @since   Nov.  9, 2026
  *  version Nov. 28, 2026
  * @version Dec. 22, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowValidationInitialization {
  final case class Repository(program: Option[RepositorySyncProgramImpact.Policy], documents: Option[RepositorySyncDocumentInputs.Policy],
    declarationReadFailure: Option[WorkflowProjectDeclaration.ReadFailure] = None, projectProvidesFixCheck: Boolean = false,
    pythonDefaultInputs: Option[Vector[String]] = None, pythonDefaultUnregistered: Boolean = false,
    ordinaryDiscoveryInputs: Option[Vector[String]] = None)
  final case class Context(configuration: ResolvedConfiguration, parameters: ComponentInitializationParameters) {
    def repositoryC(root: Path, core: ActionCall.Core, fixCheckEnabled: Boolean = true): Consequence[Repository] = for {
      program <- RepositorySyncProgramImpact.resolveC(parameters)
      documents <- RepositorySyncDocumentInputs.resolveC(parameters)
      discovery <- WorkflowProjectDeclaration.readC(root, core)
      plan <- GoalPhaseInputRecordReadPolicy.storedValue(configuration.configuration.values,
        CncfConfigurationParameterCatalog.SUBSYSTEM_PROCESS_EXECUTION_PLAN_KEY) match {
        case Some(ConfigurationValue.StringValue(raw)) => io.circe.parser.parse(raw)
          .fold(e => Consequence.configurationInvalid(e.message), Consequence.success)
        case _ => Consequence.success(Json.obj())
      }
      project = discovery.toOption.flatten
      ordinary <- if (program.nonEmpty || project.exists(p => p.checks.nonEmpty || p.pythonProject)) Consequence.success(None)
        else RepositorySyncProgramImpact.ordinaryPolicyC(parameters, root.toString, plan,
          fixCheckEnabled && project.exists(_.providesFixCheck))
      initialized <- assembleC(root, plan, project, program.orElse(ordinary), documents, fixCheckEnabled, repositorySync = true)
      bound <- initialized.program match {
        case Some(policy) if policy.checks.exists(check => check.ordinaryDiscovery || check.metadata.nonEmpty) =>
          RepositorySyncProgramImpact.bindOrdinaryC(policy, plan, root.toString)
            .map(value => initialized.copy(program = Some(value)))
        case _ => Consequence.success(initialized)
      }
      _ <- if (bound.program.toVector.flatMap(_.checks).flatMap(_.native).forall(request =>
          request.profile.nonEmpty || request.environment.isEmpty || request.fixedBinding.exists(fixed =>
            WorkflowValidation.pythonEnvironmentHostValid(request.environment, fixed)))) Consequence.unit
        else Consequence.configurationInvalid("Named Python environment does not resolve to its registered environment interpreter")
    } yield bound.copy(declarationReadFailure = discovery.swap.toOption,
      ordinaryDiscoveryInputs = project.filter(_ => ordinary.exists(_.fullChecks.exists(_.ordinaryDiscovery))).map(_.inputs))
  }

  /** A definition's fixed whole-repository Test is its own FULL declaration.
    * Resolve its exact host slots without selecting inferred project checks.
    */
  private[admission] def bindFixedRepositoryC(policy: V.Policy, root: Path, core: ActionCall.Core): Consequence[V.Policy] =
    if (policy.mode != "required" || policy.impact.nonEmpty || policy.skipUnregistered) Consequence.success(policy)
    else if (!policy.checks.exists(c => c.sbtKind.contains(Kind.Test) && c.testScope.isEmpty) ||
      policy.checks.exists(_.testScope.nonEmpty)) Consequence.success(policy.copy(setupRequired = Some(
        s"ValidationSetupRequired: repository policy ${policy.identity} @${policy.revision} has no fixed FULL check plan for $root. " +
          "Select a whole-repository Test or declare program impact for the configured checks, then resume this Session.")))
    else for {
      plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(core)
      checks <- policy.checks.foldLeft(Consequence.success(Vector.empty[V.Check])) { (prior, check) => for {
        selected <- prior
        bound <- check.sbtKind.fold(Consequence.success(check)) { kind =>
          WorkflowManagedProcessExecution.preflightFixedSbtC(plan, root.toString, check.workspaceIdentity,
            kind, s"Repository policy ${policy.identity} @${policy.revision}, check '${check.identity}'")
            .map(_ => check).recover(cause => check.copy(setupRequired = Some(
              ("ValidationSetupRequired: " + cause.show + ". Correct the host binding and resume this Session.")
                .map(character => if (character.isControl) ' ' else character))))
        }
      } yield selected :+ bound }
      impact = RepositorySyncProgramImpact.Policy(Vector.empty, checks, Vector.empty, policy.reason, Vector.empty)
      _ <- RepositorySyncProgramImpact.validateC(impact)
    } yield policy.copy(checks = checks, impact = Some(impact))

  /** This inventory narrows existing declarations. Managed execution remains the
    * authority boundary, including workspace, capability and process limits.
    */
  private def _checks(root: Path, plan: Json, fixcheck: Boolean): Vector[V.Check] = {
    def array(key: String) = plan.hcursor.get[Vector[Json]](key).getOrElse(Vector.empty)
    def text(value: Json, key: String) = value.hcursor.get[String](key).toOption
    val component = "org.simplemodeling.textus.SmWorkflow"
    val capabilities = array("grants").filter(text(_, "componentId").contains(component))
      .flatMap(_.hcursor.get[Vector[String]]("capabilities").getOrElse(Vector.empty)).toSet
    val workspaces = array("workspaces").filter(w => text(w, "root").exists(value =>
      Paths.get(value).normalize == root.normalize)).flatMap(text(_, "identity")).toSet
    val writable = array("workspaceGrants").filter(w => text(w, "componentId").contains(component) &&
      text(w, "access").contains("manage")).flatMap(text(_, "workspaceId")).toSet
    val prefix = "sm-workflow-repository-validation-"
    val available = array("sbtPrograms").flatMap { p => for {
      target <- text(p, "target").filter(t => workspaces(t) && writable(t) && t.startsWith(prefix))
      ordinal <- target.drop(prefix.length).toIntOption.filter(_ > 0)
      capability <- text(p, "capability").filter(capabilities)
      operation <- text(p, "operation")
    } yield (ordinal, operation) }
    Vector("compile" -> Kind.Compile, "fix-check" -> Kind.FixCheck, "test" -> Kind.Test)
      .filter((_, kind) => kind != Kind.FixCheck || fixcheck)
      .foldLeft(Vector.empty[V.Check]) { case (selected, (name, kind)) =>
        available.filter((ordinal, operation) => operation == name && !selected.exists(_.ordinal == ordinal))
          .sortBy(_._1).headOption.fold(selected)(value => selected :+ V.Check(name, value._1, kind))
      }
  }

  /** A post-review native check also runs with every FULL selection. Recording those
    * inputs keeps its coverage valid when a Session drops the post-review binding.
    * The affected paths, which decide selection, stay as declared. */
  private def _with_full_run_inputs(policy: RepositorySyncProgramImpact.Policy): RepositorySyncProgramImpact.Policy =
    policy.postReviewValidation.fold(policy) { binding =>
      val native = binding.nativeChecks.map(_.checkIdentity).toSet
      policy.copy(coverage = policy.coverage.map { coverage =>
        val inputs = coverage.inputPaths ++ policy.fullPaths.filterNot(RepositorySyncProgramImpact.covers(coverage.inputPaths, _))
        if (native(coverage.check.identity) && inputs.size <= 128) coverage.copy(inputPaths = inputs) else coverage
      })
    }

  def assembleC(root: Path, plan: Json, project: Option[WorkflowProjectDeclaration.Project],
    explicitProgram: Option[RepositorySyncProgramImpact.Policy], explicitDocuments: Option[RepositorySyncDocumentInputs.Policy],
    fixCheckEnabled: Boolean = true, repositorySync: Boolean = false): Consequence[Repository] = {
    val inferred = project.flatMap { p =>
      val selected = _checks(root, plan, fixCheckEnabled && p.providesFixCheck)
      Option.when(selected.exists(_.kind == Kind.Compile) && selected.exists(_.kind == Kind.Test)) {
        val reason = p.reason + "; no declared narrower test coverage, use actual managed FULL checks"
        RepositorySyncProgramImpact.Policy(selected.map(c => RepositorySyncProgramImpact.Coverage(c, p.inputs, p.inputs, reason)),
          selected, p.inputs, reason, Vector.empty)
      }
    }
    val explicitChecks = project.toVector.flatMap(_.checks)
    val pythonDefault = project.exists(p => p.pythonProject && p.checks.isEmpty) && explicitProgram.isEmpty
    val workspaces = plan.hcursor.get[Vector[Json]]("workspaces").getOrElse(Vector.empty)
    val pythonInputs = Vector("src", "tests", "pyproject.toml", "uv.lock")
    val candidates = plan.hcursor.get[Vector[Json]]("validationChecks").getOrElse(Vector.empty).filter(
      _.hcursor.get[String]("identity").contains("python-unittest"))
    val localCandidates = candidates.filter(row => row.hcursor.get[String]("target").toOption.exists(target =>
      workspaces.exists(w => w.hcursor.get[String]("identity").contains(target) && w.hcursor.get[String]("root").contains(root.toString))))
    val defaults = localCandidates.flatMap { row => for {
      workspace <- row.hcursor.get[String]("target").toOption
      check <- row.hcursor.get[String]("checkIdentity").toOption
      if row.hcursor.get[String]("purpose").contains("behavior")
      if row.hcursor.get[Vector[String]]("fixedArguments").contains(Vector("-m", "unittest", "discover"))
      if workspaces.count(w =>
        w.hcursor.get[String]("identity").contains(workspace) && w.hcursor.get[String]("root").contains(root.toString)) == 1
    } yield WorkflowValidation.Declaration(check, pythonInputs, "python-unittest", workspace,
      None, Vector.empty, "unittest-complete", Some(WorkflowValidation.Purpose.Test), Some(WorkflowValidation.SelectionKind.All)) }
    val selectedChecks = if (pythonDefault) defaults else explicitChecks
    def deferred(check: String, ordinal: Int, inputs: Vector[String], scope: String, problem: String) = {
      val tool = if (pythonDefault || scope.startsWith("python-")) "Python " else ""
      val reason = s"ValidationSetupRequired: ${tool}check $check ($scope): $problem. " +
        s"Correct the fixed ${tool}binding in the host. For a different layout, configure sm-workflow.repository-sync.program-inputs " +
        "for the current candidate, then resume this Session."
      RepositorySyncProgramImpact.Coverage(V.Check(check, ordinal, setupRequired = Some(reason)), inputs, inputs, "Python validation setup")
    }
    val hasDefaultBinding = localCandidates.nonEmpty || candidates.exists(row => !workspaces.exists(workspace =>
      workspace.hcursor.get[String]("identity").toOption.exists(row.hcursor.get[String]("target").contains(_))))
    val defaultProblem = if (defaults.size > 1) "ambiguous unittest discovery bindings"
      else if (hasDefaultBinding)
        "unittest discovery binding does not match the checkout, purpose or fixed command"
      else "missing unittest discovery binding"
    val declaredCoverage: Consequence[Vector[RepositorySyncProgramImpact.Coverage]] = if (pythonDefault && defaults.size != 1) {
      if (repositorySync) Consequence.success(Vector(deferred("python-unittest", 1, pythonInputs, "default discovery", defaultProblem)))
      else Consequence.configurationInvalid("Python default requires one registered unittest discovery binding")
    }
      else if (explicitProgram.nonEmpty || selectedChecks.isEmpty) Consequence.success(Vector.empty)
      else selectedChecks.zipWithIndex.foldLeft(Consequence.success(Vector.empty[RepositorySyncProgramImpact.Coverage])) {
        case (prior, (declaration, index)) => prior.flatMap { values =>
          val bound = for {
            purpose <- declaration.purpose.map(Consequence.success).getOrElse(Consequence.configurationInvalid("Declared validation requires purpose"))
            selection <- declaration.selection.map(Consequence.success).getOrElse(Consequence.configurationInvalid("Declared validation requires selection"))
            _ <- if (purpose == WorkflowValidation.Purpose.Test &&
                ((selection == WorkflowValidation.SelectionKind.All && declaration.targets.isEmpty) ||
                  (selection == WorkflowValidation.SelectionKind.Selected && declaration.targets.nonEmpty)) ||
                purpose != WorkflowValidation.Purpose.Test && selection == WorkflowValidation.SelectionKind.NotApplicable &&
                  declaration.targets.isEmpty) Consequence.unit
              else Consequence.configurationInvalid("Declared validation selection conflicts with targets")
            nativePurpose = purpose match {
              case WorkflowValidation.Purpose.Compile => "compilation"
              case WorkflowValidation.Purpose.Test => "behavior"
              case WorkflowValidation.Purpose.FixCheck | WorkflowValidation.Purpose.Analyze => "lint"
              case _ => "unsupported"
            }
            flutter = declaration.profile.nonEmpty
            flutterOperation = purpose match {
              case WorkflowValidation.Purpose.Analyze => "analyze"
              case WorkflowValidation.Purpose.Test => "test"
              case WorkflowValidation.Purpose.Build => "build"
              case _ => "unsupported"
            }
            selectedWorkspaces = workspaces.filter(row =>
              row.hcursor.get[String]("identity").contains(declaration.workspace) && row.hcursor.get[String]("root").contains(root.toString))
            programs = if (flutter) plan.hcursor.get[Vector[Json]]("flutterPrograms").getOrElse(Vector.empty).filter(row =>
              row.hcursor.get[String]("target").contains(declaration.workspace) &&
              row.hcursor.get[String]("identity").contains(declaration.binding) &&
              row.hcursor.get[String]("profile").toOption == declaration.profile &&
              row.hcursor.get[String]("operation").contains(flutterOperation))
            else plan.hcursor.get[Vector[Json]]("validationChecks").getOrElse(Vector.empty).filter(row =>
              row.hcursor.get[String]("target").contains(declaration.workspace) &&
              row.hcursor.get[String]("checkIdentity").contains(declaration.check) &&
              row.hcursor.get[String]("identity").contains(declaration.binding) &&
              row.hcursor.get[String]("purpose").contains(nativePurpose))
            bindingProblem = if (selectedWorkspaces.size > 1 || programs.size > 1) "ambiguous fixed host check or workspace"
              else if (selectedWorkspaces.isEmpty || programs.isEmpty) "missing or mismatched fixed host check or workspace"
              else "invalid purpose or input scope"
            _ <- if (selectedWorkspaces.size == 1 && programs.size == 1 && (if (flutter) flutterOperation != "unsupported" else nativePurpose != "unsupported") &&
                declaration.applicableInputs.forall(RepositorySyncNativeConflictInput.relative)) Consequence.unit
              else Consequence.configurationInvalid(bindingProblem)
            _ <- if ((flutter && declaration.environment.isEmpty) || declaration.environment.isEmpty ||
                (Set("python-unittest", "python-pytest")(declaration.binding) &&
                  WorkflowValidation.pythonEnvironmentValid(declaration.environment, programs.head))) Consequence.unit
              else Consequence.configurationInvalid("Named Python environment requires an explicit matching host venv interpreter binding")
            _ <- if (declaration.successPolicy != "unittest-complete" ||
                (purpose == WorkflowValidation.Purpose.Test && selection == WorkflowValidation.SelectionKind.All && declaration.binding == "python-unittest" &&
                  programs.head.hcursor.get[Vector[String]]("fixedArguments").toOption.exists(args =>
                    WorkflowValidation.pythonArgumentsValid(declaration.binding, WorkflowValidation.Selection(selection, declaration.targets), args)) &&
                  programs.head.hcursor.get[String]("executable").toOption.exists(WorkflowValidation.pythonExecutableValid))) Consequence.unit
              else Consequence.configurationInvalid("unittest-complete requires a fixed discovery command or exact verbose selected cases")
            _ <- if (!Set("pytest-complete", "pytest-complete-v2")(declaration.successPolicy) ||
                (purpose == WorkflowValidation.Purpose.Test && selection == WorkflowValidation.SelectionKind.All && declaration.binding == "python-pytest" &&
                  programs.head.hcursor.get[Vector[String]]("fixedArguments").toOption.exists(args =>
                    WorkflowValidation.pythonArgumentsValid(declaration.binding, WorkflowValidation.Selection(selection, declaration.targets), args)) &&
                  programs.head.hcursor.get[String]("executable").toOption.exists(WorkflowValidation.pythonExecutableValid))) Consequence.unit
              else Consequence.configurationInvalid("pytest-complete requires an explicitly selected fixed pytest discovery or exact verbose cases")
            _ <- if (!Set("unittest-selected-v1", "pytest-selected-v1")(declaration.successPolicy) ||
                (purpose == WorkflowValidation.Purpose.Test && selection == WorkflowValidation.SelectionKind.Selected &&
                  ((declaration.successPolicy == "unittest-selected-v1" && declaration.binding == "python-unittest") ||
                   (declaration.successPolicy == "pytest-selected-v1" && declaration.binding == "python-pytest")) &&
                  programs.head.hcursor.get[Vector[String]]("fixedArguments").toOption.exists(args =>
                    WorkflowValidation.pythonArgumentsValid(declaration.binding, WorkflowValidation.Selection(selection, declaration.targets), args)) &&
                  programs.head.hcursor.get[String]("executable").toOption.exists(WorkflowValidation.pythonExecutableValid))) Consequence.unit
              else Consequence.configurationInvalid("Python selected policy requires exact verbose fixed cases and an explicit Python interpreter")
            request = WorkflowValidation.Request(declaration.check, purpose,
              WorkflowValidation.Selection(selection, declaration.targets), declaration.binding, declaration.workspace,
              declaration.environment, declaration.profile, declaration.target, declaration.successPolicy, Some(programs.head))
            _ <- if (!flutter || WorkflowFlutterValidation.bindingValid(request)) Consequence.unit
              else Consequence.configurationInvalid("Invalid Flutter declaration or host binding")
            _ <- if (!repositorySync || request.profile.nonEmpty || request.environment.isEmpty ||
                WorkflowValidation.pythonEnvironmentHostValid(request.environment, programs.head)) Consequence.unit
              else Consequence.configurationInvalid("Named Python environment does not resolve to its registered interpreter")
            check = V.Check(declaration.check, index + 1, workspace = Some(declaration.workspace), native = Some(request))
          } yield RepositorySyncProgramImpact.Coverage(check, declaration.applicableInputs, declaration.applicableInputs, "Declared fixed validation")
          val check = if (repositorySync && (pythonDefault || explicitChecks.nonEmpty))
            bound.recover(conclusion => deferred(declaration.check, index + 1, declaration.applicableInputs,
              s"${declaration.binding} in workspace ${declaration.workspace}, inputs=${declaration.applicableInputs.mkString(",")}",
              conclusion.show.map(c => if (c.isControl) ' ' else c)))
          else bound
          check.map(values :+ _)
        }
      }
    val declaredChecks = declaredCoverage.map { coverage =>
        val inputs = coverage.flatMap(_.inputPaths).distinct
        val broad = if (repositorySync && explicitChecks.nonEmpty && !coverage.forall(c =>
            inputs.forall(RepositorySyncProgramImpact.covers(c.inputPaths, _)))) Vector.empty else inputs
        Option.when(coverage.nonEmpty)(RepositorySyncProgramImpact.Policy(coverage, coverage.map(_.check), broad,
          if (pythonDefault) "Default Python unittest discovery" else "Explicit project validation", Vector.empty))
    }
    val declaredProgramC = declaredChecks.map(checks => explicitProgram.orElse(checks).orElse(inferred))
    def documentsFor(declaredProgram: Option[RepositorySyncProgramImpact.Policy]) = explicitDocuments.orElse(project.flatMap { p =>
      val consumed = (p.inputs ++ declaredProgram.toVector.flatMap(policy =>
        policy.coverage.flatMap(_.inputPaths) ++ policy.fullPaths)).distinct
      // Never let a document convention exempt an explicitly consumed input.
      // If the optional default cannot fit the existing scope model, keep it
      // unknown rather than refusing light synchronization or truncating inputs.
      if (consumed.size > 128) None else Some(RepositorySyncDocumentInputs.Policy(p.documents, consumed, p.reason))
    })
    for {
      declaredProgram <- declaredProgramC
      _ <- declaredProgram.fold(Consequence.unit)(RepositorySyncProgramImpact.validateC)
      actualProgram = declaredProgram.map(_with_full_run_inputs)
      documents = documentsFor(actualProgram)
      _ <- actualProgram.fold(Consequence.unit)(RepositorySyncProgramImpact.validateC)
      program = if (fixCheckEnabled) actualProgram else actualProgram.flatMap(RepositorySyncProgramImpact.withoutFixCheck)
      _ <- if (!fixCheckEnabled || !project.exists(_.requiresSharedScalaLint) ||
        program.exists(_.checks.exists(_.kind == Kind.FixCheck)) ||
        _checks(root, plan, fixcheck = true).exists(_.kind == Kind.FixCheck)) Consequence.unit
        else Consequence.configurationInvalid("The candidate's shared Scala lint policy requires an authorized FixCheck in its checkout")
      _ <- if (fixCheckEnabled) Consequence.unit else program.fold(Consequence.unit)(RepositorySyncProgramImpact.validateC)
      _ <- documents.fold(Consequence.unit)(RepositorySyncDocumentInputs.validateC)
    } yield Repository(program, documents, projectProvidesFixCheck = fixCheckEnabled && project.exists(_.providesFixCheck),
      pythonDefaultInputs = Option.when(repositorySync && pythonDefault)(pythonInputs),
      pythonDefaultUnregistered = repositorySync && pythonDefault && !hasDefaultBinding)
  }
}
