package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.Path
import org.goldenport.cncf.config.ComponentInitializationParameters
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.matchers.should.Matchers
import SplitPhaseExplicitPartitionFixture.take

/** Shared defaults never create grants, precise coverage or successful results.
  * @since   Nov.  9, 2026
  *  version Nov. 28, 2026
  * @version Dec. 22, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowValidationInitializationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import WorkflowValidationInitialization as I
  private val root = Path.of("/project")
  private val component = "org.simplemodeling.textus.SmWorkflow"
  private def plan(programs: Vector[(Int, String)], grant: Boolean = true, otherRoot: Boolean = false): Json = {
    def workspace(n: Int) = "sm-workflow-repository-validation-" + n
    def cap(n: Int, kind: String) = kind + "-" + n
    Json.obj("sbtPrograms" -> Json.fromValues(programs.map((n, kind) => Json.obj(
      "target" -> Json.fromString(workspace(n)), "operation" -> Json.fromString(kind), "capability" -> Json.fromString(cap(n, kind))))),
      "grants" -> Json.arr(Json.obj("componentId" -> Json.fromString(component), "capabilities" ->
        Json.fromValues(if (grant) programs.map((n, kind) => Json.fromString(cap(n, kind))) else Vector.empty))),
      "workspaces" -> Json.fromValues(programs.map(_._1).distinct.map(n => Json.obj("identity" -> Json.fromString(workspace(n)),
        "root" -> Json.fromString(if (otherRoot) "/other" else root.toString)))),
      "workspaceGrants" -> Json.fromValues(programs.map(_._1).distinct.map(n => Json.obj("componentId" -> Json.fromString(component),
        "workspaceId" -> Json.fromString(workspace(n)), "access" -> Json.fromString("manage")))))
  }
  private val normal = plan(Vector(1 -> "compile", 1 -> "fix-check", 2 -> "fix-check", 3 -> "test"))
  private val project = take(WorkflowProjectDeclaration.fromC(Some("scalaVersion := \"3.3.8\""), Some("cml:\n  source: models/public.cml\n")))
  private def assessment(paths: String*) = RepositorySyncDocumentInputs.Assessment(paths.toVector, Vector.empty, paths.toVector, Vector.empty, "actual merge delta")

  "Shared validation initialization" should {
    "register exact packaged resources with ordinary sbt validation" in {
      Given("a Markdown resource packaged by the build and a sibling document")
      val path = "docs/spec/embedded.md"
      val yaml = s"build:\n  packagedResources:\n    - $path\n"
      val declared = take(WorkflowProjectDeclaration.fromC(Some("fixture build"), Some(yaml)))
      When("the runtime initializes the ordinary repository checks")
      val initialized = take(I.assembleC(root, normal, declared, None, None, repositorySync = true))
      Then("the exact packaged source is consumed by registered checks")
      initialized.documents.get.consumedPaths should contain (path)
      initialized.documents.get.consumedPaths should not contain "docs/spec"
      initialized.program.get.fullPaths should contain (path)
      initialized.program.get.coverage.foreach(_.inputPaths should contain (path))
      WorkflowProjectDeclaration.fromC(Some(""), Some("build:\n  packagedResources: [../escape.md]\n")).isSuccess shouldBe false
    }

    "bind Flutter declarations to exactly one matching host profile and workspace" in {
      import WorkflowValidation.*
      // Given a declared web build and a matching v9 program
      val declaration = Declaration("web", Vector("lib", "web"), "flutter-web", "project", None,
        Vector.empty, "flutter-verified", Some(Purpose.Build), Some(SelectionKind.NotApplicable), Some("local"), Some("web/release"))
      val candidate = WorkflowProjectDeclaration.Project(Vector("lib", "web"), Vector("README.md"), "Flutter project", false,
        checks = Vector(declaration))
      val program = Json.obj("target" -> "project".asJson, "profile" -> "local".asJson,
        "operation" -> "build".asJson, "identity" -> "flutter-web".asJson)
      val host = Json.obj("workspaces" -> Json.arr(Json.obj("identity" -> "project".asJson, "root" -> root.toString.asJson)),
        "flutterPrograms" -> Json.arr(program))
      // When initialization resolves the declaration
      val request = take(I.assembleC(root, host, Some(candidate), None, None)).program.get.checks.head.native.get
      // Then the exact profile, target and host binding are retained
      request.target shouldBe Some("web/release")
      request.fixedBinding shouldBe Some(program)
      I.assembleC(root, host.mapObject(_.add("flutterPrograms", Json.arr(program, program))), Some(candidate), None, None).isSuccess shouldBe false
      I.assembleC(root, host, Some(candidate.copy(checks = Vector(declaration.copy(profile = Some("other"))))), None, None).isSuccess shouldBe false
    }
    "select a Python marker default only from a matching fixed host program" in {
      val marker = WorkflowProjectDeclaration.Project(Vector("src", "tests", "pyproject.toml"), Vector("README.md"),
        "Python marker", false, pythonProject = true)
      val host = Json.obj(
        "workspaces" -> Json.arr(Json.obj("identity" -> Json.fromString("project"), "root" -> Json.fromString(root.toString))),
        "validationChecks" -> Json.arr(Json.obj("target" -> Json.fromString("project"),
          "checkIdentity" -> Json.fromString("python-tests"), "identity" -> Json.fromString("python-unittest"),
          "purpose" -> Json.fromString("behavior"), "executable" -> Json.fromString("/usr/bin/python3"),
          "fixedArguments" -> Json.arr(Json.fromString("-m"), Json.fromString("unittest"), Json.fromString("discover")))))
      val selected = take(I.assembleC(root, host, Some(marker), None, None)).program.get.checks.head
      selected.native.get.purpose shouldBe WorkflowValidation.Purpose.Test
      selected.native.get.selection.kind shouldBe WorkflowValidation.SelectionKind.All
      selected.native.get.successPolicy shouldBe "unittest-complete"
      selected.sbtKind shouldBe None
      I.assembleC(root, Json.obj(), Some(marker), None, None).isSuccess shouldBe false
      val duplicate = host.mapObject(fields => fields.add("validationChecks",
        fields("validationChecks").get.mapArray(rows => rows ++ rows)))
      I.assembleC(root, duplicate, Some(marker), None, None).isSuccess shouldBe false
    }
    "defer Python discovery setup until RepositorySync observes an applicable candidate" in {
      val marker = WorkflowProjectDeclaration.Project(Vector("src", "tests", "pyproject.toml"), Vector("README.md"),
        "Python marker", false, pythonProject = true)
      val workspace = Json.obj("identity" -> "project".asJson, "root" -> root.toString.asJson)
      val row = Json.obj("target" -> "project".asJson, "checkIdentity" -> "python-tests".asJson,
        "identity" -> "python-unittest".asJson, "purpose" -> "behavior".asJson,
        "executable" -> "/usr/bin/python3".asJson, "fixedArguments" -> Vector("-m", "unittest", "discover").asJson)
      def _policy_for_(workspaces: Vector[Json], rows: Vector[Json]) = {
        val host = Json.obj("workspaces" -> Json.arr(workspaces*), "validationChecks" -> Json.arr(rows*))
        val initialized = take(I.assembleC(root, host, Some(marker), None, None, repositorySync = true))
        StandardWorkflowRuntime.normalRepositoryValidation(initialized.program, pythonDefaultInputs = initialized.pythonDefaultInputs,
          pythonDefaultUnregistered = initialized.pythonDefaultUnregistered)
      }
      def policy(rows: Json*) = _policy_for_(Vector(workspace), rows.toVector)
      def assessment(changed: String, consumed: Boolean = false, unknown: Boolean = false) =
        RepositorySyncDocumentInputs.Assessment(Vector(changed), Vector(changed).filter(_ => consumed),
          Vector(changed).filter(_ => unknown), Vector.empty, "Observed paths")
      def setup(policy: RepositorySyncNativeMergeValidation.Policy, input: RepositorySyncDocumentInputs.Assessment) =
        RepositorySyncNativeMergeValidation.setupReason(policy, input)
      def selection(policy: RepositorySyncNativeMergeValidation.Policy, input: RepositorySyncDocumentInputs.Assessment) =
        RepositorySyncNativeMergeValidation.ordinarySelection(policy, input).get
      val docs = assessment("README.md")
      val source = assessment("src/example.py", consumed = true)
      val distributed = assessment("scripts/test/example_spec.py", unknown = true)
      val lisp = assessment("machines/mac-mini/emacs/workbench.el", unknown = true)
      setup(policy(), docs) shouldBe None
      setup(policy(), source) shouldBe None
      selection(policy(), source).skippedAll shouldBe true
      setup(policy(row, row), source).get should include ("ambiguous")
      setup(policy(row.mapObject(_.add("target", "other".asJson))), source).get should include ("does not match")
      val foreign = Json.obj("identity" -> "other".asJson, "root" -> root.resolveSibling("other").toString.asJson)
      val foreignRow = row.mapObject(_.add("target", "other".asJson))
      selection(_policy_for_(Vector(workspace, foreign), Vector(foreignRow)), source).skippedAll shouldBe true
      val working = policy(row)
      working.checks.head.native.get.binding shouldBe "python-unittest"
      setup(working, source) shouldBe None
      val rootTest = assessment("test_example.py", unknown = true)
      setup(working, rootTest) shouldBe None
      selection(working, rootTest).checks shouldBe working.checks
      selection(working, assessment("test-bad-name.py", unknown = true)).skippedAll shouldBe true
      selection(working, assessment("tests/nested/example_spec.py", consumed = true)).skippedAll shouldBe true
      selection(working, distributed).skippedInputs shouldBe Some(distributed.changedPaths)
      selection(policy(), lisp).skippedAll shouldBe true
      selection(working, lisp).skippedAll shouldBe true
      val mixed = source.copy(changedPaths = source.changedPaths ++ lisp.changedPaths, unknownPaths = lisp.unknownPaths)
      selection(working, mixed).skippedInputs shouldBe Some(lisp.changedPaths)
      selection(working, mixed).checks shouldBe working.checks
      val custom = row.mapObject(_.add("checkIdentity", "targeted-discovery".asJson)
        .add("fixedArguments", Vector("-m", "unittest", "discover", "-s", "tests").asJson))
      setup(policy(row, custom), source) shouldBe None

      val declaration = WorkflowValidation.Declaration("distributed-tests", Vector("scripts", "common"), "python-unittest", "project",
        None, Vector.empty, "unittest-complete", Some(WorkflowValidation.Purpose.Test), Some(WorkflowValidation.SelectionKind.All))
      val explicitRow = row.mapObject(_.add("checkIdentity", "distributed-tests".asJson)
        .add("fixedArguments", Vector("-m", "unittest", "discover", "-s", "scripts/test", "-p", "*_spec.py").asJson))
      def explicit(rows: Json*) = {
        val host = Json.obj("workspaces" -> Json.arr(workspace), "validationChecks" -> Json.arr(rows*))
        val initialized = take(I.assembleC(root, host, Some(marker.copy(checks = Vector(declaration))), None, None,
          repositorySync = true))
        StandardWorkflowRuntime.normalRepositoryValidation(initialized.program, pythonDefaultInputs = initialized.pythonDefaultInputs)
      }
      setup(explicit(), docs) shouldBe None
      setup(explicit(), distributed).get should include ("distributed-tests")
      setup(explicit(), lisp) shouldBe None
      selection(explicit(), lisp).skippedAll shouldBe true
      setup(explicit(explicitRow), distributed) shouldBe None
      explicit(explicitRow).checks.head.native.get.fixedBinding shouldBe Some(explicitRow)
    }
    "reproduce a Python project whose skill tests are distributed outside standard discovery" in {
      import WorkflowValidation.*
      Given("a development-workstation layout with pyproject.toml, a declared skill check and a separate Scala check")
      val workspace = Json.obj("identity" -> "project".asJson, "root" -> root.toString.asJson)
      def _row_(check: String, arguments: String*) = Json.obj("target" -> "project".asJson, "checkIdentity" -> check.asJson,
        "identity" -> "python-unittest".asJson, "purpose" -> "behavior".asJson, "executable" -> "/usr/bin/python3".asJson,
        "fixedArguments" -> (Vector("-m", "unittest", "discover") ++ arguments).asJson)
      def _declaration_(check: String, inputs: String*) = Declaration(check, inputs.toVector, "python-unittest", "project",
        None, Vector.empty, "unittest-complete", Some(Purpose.Test), Some(SelectionKind.All))
      val marker = WorkflowProjectDeclaration.Project(Vector("src", "tests", "pyproject.toml"), Vector("README.md", "docs"),
        "Python marker", false, pythonProject = true)
      val declared = marker.copy(checks = Vector(_declaration_("mail-skill", "skills/mail"), _declaration_("calendar-skill", "skills/calendar")))
      val rows = Vector(_row_("mail-skill", "-s", "skills/mail/tests"), _row_("calendar-skill", "-s", "skills/calendar/tests"))
      def _policy_(project: WorkflowProjectDeclaration.Project, bindings: Vector[Json]) = {
        val initialized = take(I.assembleC(root, Json.obj("workspaces" -> Json.arr(workspace),
          "validationChecks" -> Json.arr(bindings*)), Some(project), None, None, repositorySync = true))
        StandardWorkflowRuntime.normalRepositoryValidation(initialized.program, pythonDefaultInputs = initialized.pythonDefaultInputs,
          pythonDefaultUnregistered = initialized.pythonDefaultUnregistered)
      }
      def _changed_(path: String, consumed: Boolean) = RepositorySyncDocumentInputs.Assessment(Vector(path),
        Vector(path).filter(_ => consumed), Vector.empty, Vector.empty, "Observed path")
      def _setup_(bindings: Vector[Json], path: String, consumed: Boolean = true) =
        RepositorySyncNativeMergeValidation.setupReason(_policy_(declared, bindings), _changed_(path, consumed))
      val script = "skills/mail/scripts/send.py"
      When("documents, one skill script and incorrect host rows are evaluated")
      val selected = RepositorySyncNativeMergeValidation.ordinarySelection(_policy_(declared, rows), _changed_(script, consumed = true)).get
      val standard = RepositorySyncNativeMergeValidation.ordinarySelection(
        _policy_(marker, Vector(_row_("python-tests"))), _changed_(script, consumed = true)).get
      Then("the changed skill selects its own check, and the project marker alone claims no skill coverage")
      selected.checks.map(_.identity) shouldBe Vector("mail-skill")
      standard.skippedInputs shouldBe Some(Vector(script))
      _setup_(Vector.empty, "docs/guide.md", consumed = false) shouldBe None
      _setup_(rows, script) shouldBe None
      And("each applicable binding problem is an actionable setup result that a corrected host resolves")
      Vector(rows.tail, rows :+ rows.head, rows.updated(0, _row_("mail-skill", "-s", "../other"))).foreach { bindings =>
        val reason = _setup_(bindings, script).getOrElse(fail("The applicable binding problem was not reported"))
        reason should include ("mail-skill")
        reason should include ("resume this Session")
      }
    }
    "keep an added Python check valid when FixCheck is disabled for the Session" in {
      Given("a broad source policy whose added check covers only two examples")
      val python = RepositorySyncAddedPythonCheckFixture.python
      val examples = RepositorySyncAddedPythonCheckFixture.examples
      val existing = Vector(RepositorySyncNativeMergeValidation.Check("compile1", 1, WorkflowSbtValidation.Kind.Compile),
        RepositorySyncNativeMergeValidation.Check("lint2", 2, WorkflowSbtValidation.Kind.FixCheck),
        RepositorySyncNativeMergeValidation.Check("test3", 3, WorkflowSbtValidation.Kind.Test))
      val policy = RepositorySyncProgramImpact.Policy(existing.map(RepositorySyncProgramImpact.Coverage(_, Vector("src"), Vector("src"),
        "Existing source coverage")) :+ RepositorySyncProgramImpact.Coverage(python, examples, examples, "Both examples are read"),
        existing :+ python, Vector("src"), "Source changes need every check", Vector.empty,
        postReviewValidation = Some(RepositorySyncAddedPythonCheckFixture.binding))
      When("the policy is initialized with and without FixCheck")
      val enabled = take(I.assembleC(root, normal, project, Some(policy), None)).program.get
      val disabled = take(I.assembleC(root, normal, project, Some(policy), None, fixCheckEnabled = false)).program.get
      Then("both policies are valid and only the disabled Session loses the post-review binding")
      enabled.postReviewValidation shouldBe policy.postReviewValidation
      disabled.postReviewValidation shouldBe None
      RepositorySyncProgramImpact.withoutFixCheck(enabled) shouldBe Some(disabled)
      RepositorySyncProgramImpact.validateC(disabled).isSuccess shouldBe true
      And("the examples still select the Python check while source changes select every remaining check")
      def _checks_(path: String) = RepositorySyncProgramImpact.select(disabled,
        RepositorySyncDocumentInputs.Assessment(Vector(path), Vector(path), Vector.empty, Vector.empty, "Observed path")).checks.map(_.identity)
      examples.foreach(path => _checks_(path) shouldBe Vector(python.identity))
      _checks_("src/Main.scala") shouldBe Vector("compile1", "test3", python.identity)
    }
    "surface an attributed prelaunch Python admission failure without classifying uncertainty as setup" in {
      val request = WorkflowValidation.Request("python-tests", WorkflowValidation.Purpose.Test,
        WorkflowValidation.Selection(WorkflowValidation.SelectionKind.All, Vector.empty), "python-unittest", "project",
        None, None, None, "unittest-complete")
      val check = RepositorySyncNativeMergeValidation.Check(request.check, 1, workspace = Some("project"), native = Some(request))
      val prefix = Vector("index-local", "index-remote").map(RepositorySyncNativeMergeValidation.Receipt(_, "exited", Some(0), "", ""))
      val validation = RepositorySyncNativeMergeValidation.State("required", "Tests", Vector(check), "3", prefix)
      val error = RepositorySyncNativeProgressStore.ValidationExecutionError(check.identity, "exact-intent", "admission-rejected",
        Json.obj("interpretation" -> "Argument policy violation".asJson, "policy" -> "process.execution.capability-grant".asJson,
          "parameter" -> "validation-check".asJson, "capability" -> "python-test".asJson))
      val before = RepositorySyncManagedGitObservation.Observed("main", "a" * 40, "b" * 40, Vector.empty, None, None)
      val payload = RepositorySyncNativeProgressStore.Payload("ValidationChecking", root.toString, before,
        validation = Some(validation), validationExecutionError = Some(error))
      val setup = RepositorySyncNativeMergeValidation.pythonAdmissionSetup(payload).get
      setup should include ("python-tests in workspace project")
      setup should include ("policy=process.execution.capability-grant")
      setup should include ("capability=python-test")
      RepositorySyncNativeMergeValidation.mayRunCheck(payload.copy(validationExecutionError = None), 2, merge = true) shouldBe true
      RepositorySyncNativeMergeValidation.mayRunCheck(payload, 2, merge = true) shouldBe false
      RepositorySyncNativeMergeValidation.pythonAdmissionSetup(payload.copy(
        validationExecutionError = Some(error.copy(kind = "uncertain")))) shouldBe None
      RepositorySyncNativeMergeValidation.pythonAdmissionSetup(payload.copy(
        validationExecutionError = Some(error.copy(check = "other-check")))) shouldBe None
    }
    "read explicit validation check declarations without granting execution" in {
      val declaration = """validation:
        |  checks:
        |    - check: python-tests
        |      applicableInputs: [src, tests]
        |      binding: python-unittest
        |      workspace: project
        |      environment: project-venv
        |      targets: [tests]
        |      successPolicy: nonempty
        |""".stripMargin
      val checks = take(WorkflowProjectDeclaration.validationDeclarationsTextC(Some(declaration)))
      checks.map(_.check) shouldBe Vector("python-tests")
      checks.head.binding shouldBe "python-unittest"
      checks.head.environment shouldBe Some("project-venv")
      take(WorkflowProjectDeclaration.validationDeclarationsTextC(None)) shouldBe empty
      WorkflowProjectDeclaration.validationDeclarationsTextC(Some(declaration.replace("binding: python-unittest", "binding: python-unittest\n      command: arbitrary"))).isSuccess shouldBe false
      WorkflowProjectDeclaration.validationDeclarationsTextC(Some(declaration.replace("binding: python-unittest", "binding: ''"))).isSuccess shouldBe false
    }
    "initialize declared non-test checks with non-applicable selection" in {
      import WorkflowValidation.*
      def check(purpose: Purpose, nativePurpose: String, selection: SelectionKind, targets: Vector[String]) = {
        val declaration = Declaration("fixed-check", Vector("src"), "fixed-binding", "project", None,
          targets, "exit-zero", Some(purpose), Some(selection))
        val project = WorkflowProjectDeclaration.Project(Vector("src"), Vector("README.md"), "fixed checks", false,
          checks = Vector(declaration))
        val host = Json.obj(
          "workspaces" -> Json.arr(Json.obj("identity" -> "project".asJson, "root" -> root.toString.asJson)),
          "validationChecks" -> Json.arr(Json.obj("target" -> "project".asJson, "checkIdentity" -> "fixed-check".asJson,
            "identity" -> "fixed-binding".asJson, "purpose" -> nativePurpose.asJson)))
        I.assembleC(root, host, Some(project), None, None)
      }
      Vector(Purpose.Compile -> "compilation", Purpose.Analyze -> "lint", Purpose.FixCheck -> "lint").foreach {
        case (purpose, nativePurpose) =>
          val request = take(check(purpose, nativePurpose, SelectionKind.NotApplicable, Vector.empty)).program.get.checks.head.native.get
          request.purpose shouldBe purpose
          request.selection shouldBe Selection(SelectionKind.NotApplicable, Vector.empty)
          check(purpose, nativePurpose, SelectionKind.NotApplicable, Vector("unexpected")).isSuccess shouldBe false
          check(purpose, nativePurpose, SelectionKind.All, Vector.empty).isSuccess shouldBe false
      }
      check(Purpose.Test, "behavior", SelectionKind.NotApplicable, Vector.empty).isSuccess shouldBe false
      check(Purpose.Test, "behavior", SelectionKind.Selected, Vector.empty).isSuccess shouldBe false
      check(Purpose.Test, "behavior", SelectionKind.All, Vector("unexpected")).isSuccess shouldBe false
    }
    "bind project discovery and exact case overrides to the actual fixed host arguments" in {
      import WorkflowValidation.*
      def host(binding: String, args: Vector[String]) = Json.obj(
        "workspaces" -> Json.arr(Json.obj("identity" -> "project".asJson, "root" -> root.toString.asJson)),
        "validationChecks" -> Json.arr(Json.obj("target" -> "project".asJson, "checkIdentity" -> "python-tests".asJson,
          "identity" -> binding.asJson, "purpose" -> "behavior".asJson,
          "executable" -> "/project/.venv/bin/python3".asJson, "fixedArguments" -> args.asJson)))
      def project(binding: String, selection: SelectionKind, targets: Vector[String], policy: String) =
        WorkflowProjectDeclaration.Project(Vector("src", "tests"), Vector("README.md"), "Python configuration", false,
          checks = Vector(Declaration("python-tests", Vector("src", "tests"), binding, "project", None,
            targets, policy, Some(Purpose.Test), Some(selection))))
      val discover = Vector("-m", "unittest", "discover", "-s", "tests/unit", "-p", "test_*.py")
      val all = project("python-unittest", SelectionKind.All, Vector.empty, "unittest-complete")
      take(I.assembleC(root, host("python-unittest", discover), Some(all), None, None)).program.get.checks.head.native.get
        .fixedBinding.get.hcursor.get[Vector[String]]("fixedArguments") shouldBe Right(discover)
      val cases = Vector("tests.unit.Case.test_first", "tests.unit.Case.test_second")
      val selected = project("python-unittest", SelectionKind.Selected, cases, "unittest-selected-v1")
      val args = Vector("-m", "unittest", "-v") ++ cases
      take(I.assembleC(root, host("python-unittest", args), Some(selected), None, None)).program.get.checks.head.native.get
        .selection.targets shouldBe cases
      I.assembleC(root, host("python-unittest", args.dropRight(1)), Some(selected), None, None).isSuccess shouldBe false
      val named = selected.copy(checks = selected.checks.map(_.copy(environment = Some("project-venv"))))
      def namedHost(label: String, venv: String, executable: String = "/project/.venv/bin/python3") = {
        val original = host("python-unittest", args)
        val rows = original.hcursor.get[Vector[Json]]("validationChecks").toOption.get
        val updated = rows.map(_.mapObject(row => row.add("executable", executable.asJson).add("environment", Json.obj(
          "SM_WORKFLOW_PYTHON_ENVIRONMENT" -> label.asJson, "VIRTUAL_ENV" -> venv.asJson))))
        original.mapObject(_.add("validationChecks", Json.fromValues(updated)))
      }
      val namedBinding = namedHost("project-venv", "/project/.venv")
      val namedRequest = take(I.assembleC(root, namedBinding, Some(named), None, None)).program.get.checks.head.native.get
      namedRequest.environment shouldBe Some("project-venv")
      I.assembleC(root, host("python-unittest", args), Some(named), None, None).isSuccess shouldBe false
      I.assembleC(root, namedHost("different", "/project/.venv"), Some(named), None, None).isSuccess shouldBe false
      I.assembleC(root, namedHost("project-venv", "/other/.venv", "/other/.venv/bin/python3"), Some(named), None, None).isSuccess shouldBe true
      I.assembleC(root, namedHost("project-venv", "/project/.venv", "/usr/bin/python3"), Some(named), None, None).isSuccess shouldBe false
      val nodes = Vector("tests/test_math.py::test_add")
      val pytest = project("python-pytest", SelectionKind.Selected, nodes, "pytest-selected-v1")
      val pytestArgs = Vector("-m", "pytest", "-v") ++ nodes
      I.assembleC(root, host("python-pytest", pytestArgs), Some(pytest), None, None).isSuccess shouldBe true
      val relativePython = host("python-pytest", pytestArgs).mapObject(fields => fields.add("validationChecks",
        fields("validationChecks").get.mapArray(_.map(_.mapObject(_.add("executable", "python3".asJson))))))
      I.assembleC(root, relativePython, Some(pytest), None, None).isSuccess shouldBe false
      I.assembleC(root, host("python-pytest", Vector("-m", "pytest")), Some(pytest), None, None).isSuccess shouldBe false
      val broad = Vector("tests/test_math.py::TestMath")
      I.assembleC(root, host("python-pytest", Vector("-m", "pytest", "-v") ++ broad),
        Some(project("python-pytest", SelectionKind.Selected, broad, "pytest-selected-v1")), None, None).isSuccess shouldBe false
      val parameterized = Vector("tests/test_math.py::test_add[one]")
      I.assembleC(root, host("python-pytest", Vector("-m", "pytest", "-v") ++ parameterized),
        Some(project("python-pytest", SelectionKind.Selected, parameterized, "pytest-selected-v1")), None, None).isSuccess shouldBe true
      val unknownParameter = Vector("tests/test_math.py::test_add[one two]")
      I.assembleC(root, host("python-pytest", Vector("-m", "pytest", "-v") ++ unknownParameter),
        Some(project("python-pytest", SelectionKind.Selected, unknownParameter, "pytest-selected-v1")), None, None).isSuccess shouldBe false
      I.assembleC(root, host("python-unittest", Vector("-m", "unittest", "discover", "-s", "../other")),
        Some(all), None, None).isSuccess shouldBe false
    }
    "refuse a named venv whose registered interpreter resolves outside that environment" in {
      val root = java.nio.file.Files.createTempDirectory("named-python-binding-").toRealPath()
      val env = java.nio.file.Files.createDirectories(root.resolve("external-env"))
      val bin = java.nio.file.Files.createDirectory(env.resolve("bin"))
      val python = bin.resolve("python3")
      val outside = java.nio.file.Files.createFile(root.resolve("base-python"))
      def fixed = Json.obj("executable" -> python.toString.asJson, "environment" -> Json.obj(
        "SM_WORKFLOW_PYTHON_ENVIRONMENT" -> "project-venv".asJson, "VIRTUAL_ENV" -> env.toString.asJson))
      try {
        java.nio.file.Files.createFile(python)
        python.toFile.setExecutable(true) shouldBe true
        WorkflowValidation.pythonEnvironmentHostValid(Some("project-venv"), fixed) shouldBe true
        java.nio.file.Files.delete(python)
        java.nio.file.Files.createSymbolicLink(python, outside)
        WorkflowValidation.pythonEnvironmentValid(Some("project-venv"), fixed) shouldBe true
        WorkflowValidation.pythonEnvironmentHostValid(Some("project-venv"), fixed) shouldBe false
      } finally {
        java.nio.file.Files.deleteIfExists(python)
        java.nio.file.Files.deleteIfExists(outside)
        java.nio.file.Files.deleteIfExists(bin)
        java.nio.file.Files.deleteIfExists(env)
        java.nio.file.Files.deleteIfExists(root)
      }
    }
    "require a fresh FixCheck for a new candidate when only coverage equivalence is known" in {
      Given("a prior successful check reference for an equivalent declared input scope")
      val lint = RepositorySyncNativeMergeValidation.Check("fix-check", 2, WorkflowSbtValidation.Kind.FixCheck)
      val compile = RepositorySyncNativeMergeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val prior = RepositorySyncProgramImpact.Reuse(lint.identity, "validation", "closure", None)
      When("validation considers reusing the prior reference for a newly selected check")
      RepositorySyncProgramImpact.reusableProductCheck(lint, prior, Vector.empty) shouldBe false
      RepositorySyncProgramImpact.reusableProductCheck(compile, prior.copy(check = compile.identity), Vector.empty) shouldBe true
      Then("reconstruction preserves only the exact previously selected FixCheck reference")
      RepositorySyncProgramImpact.reusableProductCheck(lint, prior, Vector(prior)) shouldBe true
      RepositorySyncProgramImpact.reusableProductCheck(lint, prior, Vector(prior.copy(validation = "other"))) shouldBe false
    }
    "connect a shared-lint project to an authorized FixCheck without a host lint flag" in {
      val declared = take(WorkflowProjectDeclaration.fromC(Some("existing fixed check-only build"),
        Some("validation:\n  fixCheck: true\n")))
      declared.get.lint.enabled shouldBe true
      val actual = take(I.assembleC(root, normal, declared, None, None))
      actual.program.get.checks.map(c => c.identity -> c.ordinal) shouldBe Vector("compile" -> 1, "fix-check" -> 2, "test" -> 3)
      I.assembleC(root, plan(Vector(1 -> "compile", 2 -> "fix-check", 3 -> "test"), grant = false), declared, None, None)
        .isSuccess shouldBe false
      take(I.assembleC(root, normal, project, None, None)).program.get.checks.map(_.identity) shouldBe Vector("compile", "test")
      // Selection/description neither mutates the supplied plan nor claims a
      // runtime execution, installation or consumer adoption.
      normal.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get.forall(p => !p.hcursor.downField("lintInput").succeeded) shouldBe true
    }
    "omit only FixCheck when the host disables it" in {
      Given("a Scala project that declares FixCheck and an existing explicit program policy")
      val declared = take(WorkflowProjectDeclaration.fromC(Some("existing fixed check-only build"),
        Some("validation:\n  fixCheck: true\n")))
      val original = take(I.assembleC(root, normal, declared, None, None)).program.get
      val explicit = original.copy(coverage = original.coverage.filter(_.check.kind == WorkflowSbtValidation.Kind.FixCheck))
      val host = plan(Vector(1 -> "compile", 3 -> "test"))
      When("the retained start setting disables FixCheck")
      val selected = Vector(
        take(I.assembleC(root, host, declared, None, None, fixCheckEnabled = false)),
        take(I.assembleC(root, host, declared, Some(explicit), None, fixCheckEnabled = false)))
      Then("both policies still select actual Compile and Test even without a fixed FixCheck binding")
      selected.foreach { initialized =>
        initialized.projectProvidesFixCheck shouldBe false
        val validation = StandardWorkflowRuntime.normalRepositoryValidation(initialized.program,
          projectProvidesFixCheck = initialized.projectProvidesFixCheck)
        validation.assessment.get.requiresLint(Vector("src/main/scala/Example.scala")) shouldBe false
        RepositorySyncProgramImpact.select(initialized.program.get, assessment("src/main/scala/Example.scala")).checks
          .map(c => c.identity -> c.ordinal) shouldBe Vector("compile" -> 1, "test" -> 3)
      }
      explicit.fullChecks.map(_.identity) should contain("fix-check")
    }
    "retain focused coverage when disabled FixCheck was the only FULL check" in {
      import RepositorySyncProgramImpact as P
      import RepositorySyncNativeMergeValidation.Check
      import WorkflowSbtValidation.Kind
      Given("explicit Compile and Test coverage for sources and a FixCheck-only FULL declaration")
      val focused = Vector(Check("compile", 1, Kind.Compile), Check("test", 3))
      val lint = Check("fix-check", 2, Kind.FixCheck)
      val explicit = P.Policy(focused.map(P.Coverage(_, Vector("src"), Vector("src", "build.sbt"), "Declared source coverage")),
        Vector(lint), Vector("build.sbt"), "Declared FULL coverage", Vector.empty)
      When("a disabled Session projects the admitted policy and reads it back")
      val projected = take(I.assembleC(root, normal, project, Some(explicit), None, fixCheckEnabled = false)).program.get
      val retained = take(P.decodeC(projected.asJson))
      Then("focused source changes select the original Compile and Test")
      val selected = P.select(retained, assessment("src/main/scala/Product.scala"))
      selected.depth shouldBe "FOCUSED"
      selected.checks shouldBe focused
      selected.setupReason shouldBe None
      And("an actual FULL requirement waits without promoting focused coverage")
      val broad = P.select(retained, assessment("build.sbt"))
      broad.checks shouldBe empty
      broad.setupReason.get should include("requires FULL coverage")
      RepositorySyncNativeMergeValidation.setupReason(StandardWorkflowRuntime.normalRepositoryValidation(Some(retained)),
        assessment("build.sbt")) shouldBe broad.setupReason
    }
    "reject a configured raw FULL policy without coverage with the default or explicit setting" in {
      Given("an explicit Test declaration without focused coverage or ordinary discovery")
      val explicit = take(I.assembleC(root, normal, project, None, None)).program.get.copy(coverage = Vector.empty)
      When("the declaration is decoded and initialized")
      val decoded = RepositorySyncProgramImpact.decodeC(explicit.asJson)
      val default = I.assembleC(root, normal, project, Some(explicit), None)
      val disabled = I.assembleC(root, normal, project, Some(explicit), None, fixCheckEnabled = false)
      Then("empty configured coverage is refused before any runtime projection")
      decoded.isSuccess shouldBe false
      default.isSuccess shouldBe false
      disabled.isSuccess shouldBe false
    }
    "derive runnable FULL checks and declared input scopes without per-run JSON" in {
      Given("an ordinary SBT/CML project and its existing managed execution declarations")
      When("common initialization assembles available validation information")
      val initialized = take(I.assembleC(root, normal, project, None, None))
      Then("actual ordinal bindings and declared CML consumption reach delta selection")
      val p = initialized.program.get
      p.checks.map(c => c.identity -> c.ordinal) shouldBe Vector("compile" -> 1, "test" -> 3)
      initialized.documents.get.consumedPaths should contain("models/public.cml")
      RepositorySyncProgramImpact.select(p, assessment("src/main/scala/Product.scala")).depth shouldBe "FULL"
      RepositorySyncProgramImpact.select(p, assessment("custom/resource.conf")).checks shouldBe p.fullChecks
      p.priorEvidence shouldBe empty
    }
    "select inferred lint only for a project that declares its command and has a managed binding" in {
      Given("a project advertising its fixCheck command and a separate host execution profile")
      val lintproject = take(WorkflowProjectDeclaration.fromC(Some("addCommandAlias(\"fixCheck\", \"Compile / scalafix --check\")"),
        Some("validation:\n  fixCheck: true\n  sharedScalaLint: false\n")))
      val nolintbinding = plan(Vector(1 -> "compile", 3 -> "test"))
      When("fallback selection resolves each execution profile")
      val bound = take(I.assembleC(root, normal, lintproject, None, None)).program.get
      val unbound = take(I.assembleC(root, nolintbinding, lintproject, None, None)).program.get
      Then("the project and binding together select the applicable lint ordinal")
      bound.checks.map(c => c.identity -> c.ordinal) shouldBe Vector("compile" -> 1, "fix-check" -> 2, "test" -> 3)
      unbound.checks.map(_.identity) shouldBe Vector("compile", "test")
      take(I.assembleC(root, normal, project, Some(bound), None)).program shouldBe Some(bound)
    }
    "apply the same project declaration to inferred framework discovery" in {
      Given("framework discovery and lint sharing one admitted project workspace")
      val managed = plan(Vector(1 -> "test-only", 1 -> "fix-check")).mapObject(fields =>
        fields.add("sbtPrograms", fields("sbtPrograms").get.mapArray(rows =>
          rows.updated(0, rows.head.mapObject(_.add("discoveredTests", Json.True))))))
      val parameters = ComponentInitializationParameters.empty
      When("ordinary discovery is resolved with and without a project lint declaration")
      val declared = take(RepositorySyncProgramImpact.ordinaryPolicyC(parameters, root.toString, managed, providesFixCheck = true))
      val absent = take(RepositorySyncProgramImpact.ordinaryPolicyC(parameters, root.toString, managed, providesFixCheck = false))
      Then("only the declared project receives a lint check alongside its discovered tests")
      declared.get.fullChecks.map(_.identity) shouldBe Vector("ordinary-project-full", "scala-lint")
      declared.get.coverage.map(_.check.identity) shouldBe Vector("scala-lint")
      absent.get.checks.map(_.identity) shouldBe Vector("ordinary-project-full")
    }
    "preserve independent explicit policy and evidence overrides" in {
      Given("a declared coverage policy with genuine native record locators")
      val inferred = take(I.assembleC(root, normal, project, None, None))
      val prior = RepositorySyncProgramImpact.Prior("session", "session:ordered-validation:1:validation", "session:ordered-step-closure:1")
      val explicit = inferred.program.get.copy(reason = "Explicit project coverage", priorEvidence = Vector(prior),
        coverage = inferred.program.get.coverage.map(c => c.copy(inputPaths = c.inputPaths :+ "README.md")))
      val documents = RepositorySyncDocumentInputs.Policy(Vector("manual"), Vector("README.md"), "README is consumed in this project")
      When("each override is initialized independently")
      val programOnly = take(I.assembleC(root, normal, project, Some(explicit), None))
      val documentOnly = take(I.assembleC(root, normal, project, None, Some(documents)))
      Then("an explicit declaration wins without dropping existing evidence or guessing PASS")
      programOnly.program shouldBe Some(explicit)
      programOnly.documents.get.documentPaths should contain("README.md")
      programOnly.documents.get.consumedPaths should contain("README.md")
      documentOnly.documents shouldBe Some(documents)
      documentOnly.program shouldBe inferred.program
    }
    "leave unknown projects and unavailable execution declarations unresolved" in {
      Given("a missing project marker or checks from a different target or without grants")
      When("defaults are considered without executing any checks")
      val results = Vector(take(I.assembleC(root, normal, None, None, None)),
        take(I.assembleC(root, plan(Vector(1 -> "compile", 2 -> "test"), grant = false), project, None, None)),
        take(I.assembleC(root, plan(Vector(1 -> "compile", 2 -> "test"), otherRoot = true), project, None, None)))
      Then("no runnable program policy, authority or result is invented")
      results.foreach(_.program shouldBe None)
    }
    "preserve unknown declaration semantics without exempting possibly consumed documents" in {
      Given("a present malformed declaration or an unsupported CML source")
      When("optional project discovery cannot establish its consumed inputs")
      val malformed = take(WorkflowProjectDeclaration.fromC(Some("build"), Some("cml: [")))
      val unsupported = take(WorkflowProjectDeclaration.fromC(Some("build"), Some("cml:\n  source: ../outside.md\n")))
      Then("neither a runnable policy nor a document exemption is inferred")
      Vector(malformed, unsupported).foreach { declaration =>
        val initialized = take(I.assembleC(root, normal, declaration, None, None))
        initialized.program shouldBe None
        initialized.documents shouldBe None
      }
    }
  }
}
