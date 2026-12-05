/**
 * @since   Dec.  5, 2026
 * @version Dec.  5, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.decode
import io.circe.syntax.*
import io.circe.generic.auto.*
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest
import org.goldenport.protocol.Property
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceRelativePath}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.GivenWhenThen
import org.simplemodeling.textus.smworkflow.value as V
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseNativeValidation as N
import GoalPhaseOrderedProgression as O
import SplitPhaseExplicitPartitionFixture.take
import WorkflowValidation.*

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowFlutterValidationSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with GoalPhaseValidationRecoveryOperationFixture {
  private val liveEnabled = sys.env.contains("SM_WORKFLOW_P18_FLUTTER_SDK") ||
    sys.env.contains("SM_WORKFLOW_P18_FLUTTER_FIXTURE")
  private val flutterWorkspace = "p18-flutter-project"
  private val names = Vector("flutter-analyze", "flutter-widget", "flutter-web")
  private val inputs = Vector("pubspec.yaml", "pubspec.lock", ".dart_tool/package_config.json",
    ".dart_tool/package_graph.json", "lib/main.dart", "test/widget_test.dart", "web/index.html")
  private def sdk = Path.of(sys.env.getOrElse("SM_WORKFLOW_P18_FLUTTER_SDK",
    throw new IllegalArgumentException("SM_WORKFLOW_P18_FLUTTER_SDK is required"))).toRealPath()
  private def fixture = Path.of(sys.env.getOrElse("SM_WORKFLOW_P18_FLUTTER_FIXTURE",
    throw new IllegalArgumentException("SM_WORKFLOW_P18_FLUTTER_FIXTURE is required"))).toRealPath()
  private def verifyCncfJar(): Unit = {
    val expected = sys.env.getOrElse("SM_WORKFLOW_P18_CNCF_SHA256",
      throw new IllegalArgumentException("SM_WORKFLOW_P18_CNCF_SHA256 is required for live Flutter qualification"))
    require(expected.matches("[0-9a-f]{64}"), "SM_WORKFLOW_P18_CNCF_SHA256 must be a lowercase SHA-256 digest")
    val source = Option(classOf[FlutterExecutionResult].getProtectionDomain)
      .flatMap(domain => Option(domain.getCodeSource))
      .flatMap(code => Option(code.getLocation))
      .getOrElse(throw new IllegalStateException("CNCF runtime class has no CodeSource"))
    val jar = Path.of(source.toURI).toRealPath()
    require(Files.isRegularFile(jar), s"CNCF runtime CodeSource is not a JAR file: $jar")
    val actual = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar))
      .map(byte => f"${byte & 0xff}%02x").mkString
    require(actual == expected, s"CNCF runtime JAR SHA-256 mismatch: $jar expected $expected, actual $actual")
  }
  private def program(root: Path, operation: String, identity: String): Json = {
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 30000L, "executionTimeoutMillis" -> 600000L,
      "terminationGraceMillis" -> 5000L, "stdinBytes" -> 65536L, "stdoutBytes" -> 4194304L,
      "stderrBytes" -> 4194304L, "argumentCount" -> 64L, "argumentBytes" -> 65536L,
      "artifactCount" -> 128L, "artifactBytes" -> 100663296L, "workAreaBytes" -> 134217728L)
      .map { case (name, value) => name -> Json.fromLong(value) }*)
    Json.obj("target" -> flutterWorkspace.asJson, "profile" -> "local".asJson,
      "operation" -> operation.asJson, "capability" -> identity.asJson, "identity" -> identity.asJson,
      "executable" -> sdk.toString.asJson, "limits" -> limits,
      "environment" -> Json.obj("PATH" -> (sdk.getParent.toString + ":/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin").asJson,
        "HOME" -> root.resolve("flutter-home").toString.asJson, "CI" -> "true".asJson,
        "FLUTTER_SUPPRESS_ANALYTICS" -> "true".asJson))
  }
  private def checks(root: Path): Vector[N.Check] = {
    def check(name: String, ordinal: Int, purpose: Purpose, selection: Selection, operation: String,
      target: Option[String] = None): N.Check = {
      val binding = program(root, operation, name)
      val request = Request(name, purpose, selection, name, flutterWorkspace, None, Some("local"), target,
        "flutter-verified", Some(binding))
      N.Check(name, ordinal, managedWorkspace = Some(flutterWorkspace), native = Some(request))
    }
    Vector(check(names(0), 1, Purpose.Analyze, Selection(SelectionKind.NotApplicable, Vector.empty), "analyze"),
      check(names(1), 2, Purpose.Test, Selection(SelectionKind.Selected, Vector("test/widget_test.dart")), "test"),
      check(names(2), 3, Purpose.Build, Selection(SelectionKind.NotApplicable, Vector.empty), "build", Some("web/release")))
  }
  override protected def _recovery_plan = O.Plan("flutter-live-plan", "1", "phase-2", "sm-workflow",
    Vector(O.Step("step-1", "Repair and qualify the selected Flutter app", Vector("lib/main.dart"), Vector.empty, names)),
    names, repairLimit = 2)
  override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = super.recoveryHost(root)
    val policy = N.Policy("flutter-live", 1, checks(root))
    original.copy(goal = original.goal.copy(candidatePaths = Vector("lib/main.dart"),
      stepValidation = policy, phaseValidation = policy))
  }
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    val repository = root.resolve("repository")
    inputs.foreach { relative =>
      val destination = repository.resolve(relative)
      Files.createDirectories(destination.getParent)
      if (!Files.exists(destination)) Files.copy(fixture.resolve(relative), destination, StandardCopyOption.COPY_ATTRIBUTES)
    }
    Files.createDirectories(root.resolve("flutter-home"))
  }
  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
    val commands = super._setup_commands_(root, scenario)
    commands.patch(commands.indexWhere(_.contains("commit")), Vector(Vector("-C", root.resolve("repository").toString,
      "add", "-f", "--") ++ inputs), 0)
  }
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val git = TypedGitHostPlanFixture.plan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString), goalPaths = goal.candidatePaths,
      goalMessages = goal.closure.programs.map(p => "Goal Step " + p.step), goalSelections = Vector(goal.candidatePaths))
    val programs = Vector(program(root, "analyze", names(0)), program(root, "test", names(1)), program(root, "build", names(2)))
    def array(name: String): Vector[Json] = git.hcursor.get[Vector[Json]](name).getOrElse(Vector.empty)
    val owner = SmWorkflowComponent.componentId.name
    val capabilities = array("gitPrograms").map(_.hcursor.get[Json]("capability").toOption.get) ++ names.map(_.asJson)
    git.mapObject(_.add("schema", "cncf.runtime-process-execution.v9".asJson)
      .add("flutterPrograms", Json.fromValues(programs)).add("gitRepositories", Json.arr())
      .add("validationChecks", Json.arr()).add("sessionCandidateWorkspaces", Json.arr())
      .add("workspaceInitializations", Json.arr())
      .add("workspaces", Json.fromValues(array("workspaces") :+ Json.obj("identity" -> flutterWorkspace.asJson,
        "root" -> root.resolve("repository").toString.asJson)))
      .add("workspaceGrants", Json.fromValues(array("workspaceGrants") :+ Json.obj("componentId" -> owner.asJson,
        "workspaceId" -> flutterWorkspace.asJson, "access" -> "manage".asJson)))
      .add("grants", Json.arr(Json.obj("componentId" -> owner.asJson, "capabilities" -> Json.fromValues(capabilities)))))
  }
  "Flutter validation" should {
    if (liveEnabled) "qualify the real Flutter consumer across repair and reopening" in {
      Given("a private GoalPhase Session with the selected offline Flutter app and SDK")
      verifyCncfJar()
      sdk.isAbsolute shouldBe true
      fixture.isAbsolute shouldBe true
      val root = freshRecoveryRoot("flutter-live")
      var identity = ""
      var failedSource = ""
      var successfulSource = ""
      var retainedFailure = Option.empty[N.Payload]
      var retainedSuccess = Option.empty[N.Payload]
      var initialtip = ""
      var closedtip = ""
      var closedprogression = Option.empty[String]
      val original = Files.readString(fixture.resolve("lib/main.dart"))
      def submit(e: RecoveryEpisode, work: V.GoalPhaseAdvanceResult, message: String): Unit = {
        val issueReport = work.work.get.issues.map(value => V.GoalPhaseIssueReport(
          value.issues.filter(_.status != "RESOLVED").map(issue =>
            V.GoalPhaseIssueDisposition(issue.identity, "FIXED", message, None)), Vector.empty))
        val result = V.GoalPhaseWorkResult("completed", message, Vector.empty, None, None, issueReport, None,
          None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        e.invoke[V.GoalPhaseWorkSubmissionResult](work.submitOperation.get, List(
          Property("sessionId", work.submitSessionId.get, None), Property("result", result.toRecord(), None),
          Property("resultReference", V.WorkflowArtifactReference("flutter-live-" + work.work.get.kind, "1").toRecord(), None)))
          .accepted shouldBe true
      }
      withRecoveryEpisode(root, initialize = true) { e =>
        initialtip = Files.readString(root.resolve("repository/.git/refs/heads/main")).trim
        identity = e.start().sessionId
        val implementation = e.advance(identity)
        implementation.work.get.kind shouldBe "ImplementStep"
        Files.writeString(root.resolve("repository/lib/main.dart"), original + "\nthis is not valid Dart;\n")
        submit(e, implementation, "Introduce an invalid Dart declaration for the bounded repair fixture")
        When("the normal managed validation runs real Flutter analyze on the invalid candidate")
        val repair = e.advance(identity)
        repair.work.get.kind shouldBe "RepairStep"
        failedSource = repair.work.get.checkFailure.get.validation.sourceRevision
        val failed = e.retained(identity, failedSource, "validation").get.payload
        retainedFailure = Some(failed)
        failed.outcome shouldBe Some("repair-required")
        failed.receipts.map(_.identity) shouldBe Vector(names.head)
        failed.receipts.head.identity shouldBe names.head
        failed.receipts.head.exitCode.exists(_ != 0) shouldBe true
        val diagnostic = failed.receipts.head.native.get
        diagnostic.attempt.evidence.toolFacts.noSpaces should include("diagnostics")
        diagnostic.flutter.get.evidence.hcursor.downField("diagnostics").focus.flatMap(_.asArray).get should not be empty
      }
      withRecoveryEpisode(root) { e =>
        Then("reopening preserves the same issued repair and failed attempt")
        val repair = e.advance(identity)
        repair.work.get.kind shouldBe "RepairStep"
        e.retained(identity, failedSource, "validation").get.payload.outcome shouldBe Some("repair-required")
        Files.writeString(root.resolve("repository/lib/main.dart"), original + "\n// Qualified by the managed Flutter fixture.\n")
        submit(e, repair, "Repair the invalid Dart declaration")
        val review = e.advance(identity)
        withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
        val reference = review.work.get.checksReceipt.get
        val prefix = identity + ":ordered-validation:"
        reference should startWith(prefix)
        reference should endWith(":validation")
        successfulSource = reference.stripPrefix(prefix).stripSuffix(":validation")
        val passed = e.retained(identity, successfulSource, "validation").get.payload
        retainedSuccess = Some(passed)
        passed.outcome shouldBe Some("passed")
        passed.receipts.map(_.identity) shouldBe names
        passed.receipts.foreach(_.exitCode shouldBe Some(0))
        val observations = passed.receipts.map(_.native.get)
        val analyze = observations(0).flutter.get.evidence
        analyze.hcursor.downField("diagnostics").focus.flatMap(_.asArray).get shouldBe empty
        val tests = observations(1).flutter.get.evidence
        tests.hcursor.get[Int]("passed").toOption shouldBe Some(2)
        tests.hcursor.get[Boolean]("selectionCovered").toOption shouldBe Some(true)
        tests.hcursor.get[Int]("failed").toOption shouldBe Some(0)
        tests.hcursor.downField("cases").focus.get.noSpaces should include("shows the qualification label")
        tests.hcursor.downField("cases").focus.get.noSpaces should include("executes a second test case")
        tests.hcursor.downField("cases").focus.get.noSpaces should include("test/widget_test.dart")
        val build = observations(2).flutter.get.evidence
        build.hcursor.get[String]("target").toOption shouldBe Some("Web")
        build.hcursor.get[String]("mode").toOption shouldBe Some("Release")
        build.hcursor.downField("files").focus.get.noSpaces should include("index.html")
        val files = build.hcursor.get[Vector[Json]]("files").toOption.get
        files should not be empty
        files.foreach { file =>
          file.hcursor.get[Long]("size").toOption.get should be >= 0L
          file.hcursor.get[String]("sha256").toOption.get should fullyMatch regex "[0-9a-f]{64}"
        }
        e.acceptStep(review)
        e.advance(identity)
        closedtip = Files.readString(root.resolve("repository/.git/refs/heads/main")).trim
        closedtip should not be initialtip
        closedprogression = e.current(identity).currentProgression.map(_.toString)
        closedprogression should not be empty
      }
      withRecoveryEpisode(root) { e =>
        val retained = e.retained(identity, successfulSource, "validation").get.payload
        retained shouldBe retainedSuccess.get
        retained.outcome shouldBe Some("passed")
        retained.receipts.map(_.identity) shouldBe names
        e.retained(identity, failedSource, "validation").get.payload shouldBe retainedFailure.get
        Files.readString(root.resolve("repository/.git/refs/heads/main")).trim shouldBe closedtip
        e.current(identity).currentProgression.map(_.toString) shouldBe closedprogression
      }
    }
    "retain a selected producer observation and refuse crossed or unverified evidence" in {
      // Given a fixed host binding and an attributed selected test result
      val binding = Json.obj("target" -> "project".asJson, "profile" -> "local".asJson,
        "operation" -> "test".asJson, "identity" -> "flutter-test".asJson)
      val request = Request("widget", Purpose.Test, Selection(SelectionKind.Selected, Vector("test/widget_test.dart")),
        "flutter-test", "project", None, Some("local"), None, "flutter-verified", Some(binding))
      val path = WorkspaceRelativePath.parseC("test/widget_test.dart").toOption.get
      val target = FlutterTestTarget(WorkspaceId.parseC("project").toOption.get, "local", FlutterTestSelection.Files(Vector(path)))
      val capture = ProcessExecutionCapture(Vector.empty, 0L, false)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), capture, capture, Vector.empty, 3L, "flutter-test")
      val observed = FlutterTestObservation(target.selection, Vector(FlutterTestCase(path.value, "shows label", "success")),
        1, 0, 0, true, true)
      val result = FlutterExecutionResult(target, FlutterOperation.Test, process, FlutterOutput.Unavailable,
        FlutterObservation.Test(observed))
      // When the typed result is retained and read back
      val actual = WorkflowFlutterValidation.observedC(request, result).toOption.get
      // Then selection, verdict and producer facts survive the round trip
      actual.attempt.verdict shouldBe Verdict.Passed
      decode[NativeObservation](actual.asJson.noSpaces) shouldBe Right(actual)
      val receipt = RepositorySyncNativeMergeValidation.nativeReceipt("widget", actual)
      val check = GoalPhaseNativeValidation.Check("widget", 1, managedWorkspace = Some("project"), native = Some(request))
      decode[RepositorySyncNativeMergeValidation.Receipt](receipt.asJson.noSpaces) shouldBe Right(receipt)
      GoalPhaseNativeValidation.successful(Vector(receipt), Vector(check)) shouldBe true
      RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.repositoryCheck) shouldBe true
      WorkflowFlutterValidation.observedC(request.copy(profile = Some("other")), result).isSuccess shouldBe false
      val incomplete = result.copy(observation = FlutterObservation.Unverified("missing terminal event"))
      WorkflowFlutterValidation.observedC(request, incomplete).toOption.get.attempt.verdict shouldBe Verdict.Unverified
      val mismatch = result.copy(observation = FlutterObservation.Test(observed.copy(selectionCovered = false)))
      WorkflowFlutterValidation.observedC(request, mismatch).toOption.get.attempt.verdict shouldBe Verdict.Unverified
      val skipped = result.copy(observation = FlutterObservation.Test(observed.copy(
        cases = Vector(FlutterTestCase(path.value, "shows label", "skipped")), passed = 0, skipped = 1)))
      WorkflowFlutterValidation.observedC(request, skipped).toOption.get.attempt.verdict shouldBe Verdict.Unverified
      val truncated = process.copy(
        termination = ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout),
        stdout = ProcessExecutionCapture(Vector('x'.toByte), 1L, true))
      WorkflowFlutterValidation.observedC(request, result.copy(processResult = truncated)).toOption.get.attempt.verdict shouldBe Verdict.Incomplete
    }
    "retain diagnostics and attributable build outputs only for their selected operations" in {
      // Given separate registered analyze and build programs in one workspace
      val workspace = WorkspaceId.parseC("project").toOption.get
      val capture = ProcessExecutionCapture(Vector.empty, 0L, false)
      def _binding_(operation: String): Json = Json.obj("target" -> "project".asJson,
        "profile" -> "local".asJson, "operation" -> operation.asJson, "identity" -> ("flutter-" + operation).asJson)
      def _process_(operation: String): ProcessExecutionResult = ProcessExecutionResult(
        ProcessExecutionTermination.Exited(0), capture, capture, Vector.empty, 1L, "flutter-" + operation)
      val analyze = Request("analyze", Purpose.Analyze, Selection(SelectionKind.NotApplicable, Vector.empty),
        "flutter-analyze", "project", None, Some("local"), None, "flutter-verified", Some(_binding_("analyze")))
      val result = FlutterExecutionResult(FlutterAnalyzeTarget(workspace, "local"), FlutterOperation.Analyze,
        _process_("analyze"), FlutterOutput.AnalysisReport(Vector.empty),
        FlutterObservation.Analysis(FlutterAnalysisObservation(FlutterDiagnosticPolicy.Default, Vector.empty)))
      val build = Request("build", Purpose.Build, Selection(SelectionKind.NotApplicable, Vector.empty),
        "flutter-build", "project", None, Some("local"), Some("web/release"), "flutter-verified", Some(_binding_("build")))
      val file = FlutterBuildFile("index.html", 14L, "a" * 64)
      val built = FlutterExecutionResult(FlutterBuildTarget(workspace, "local"), FlutterOperation.Build,
        _process_("build"), FlutterOutput.BuildFiles(Vector(file)),
        FlutterObservation.Build(FlutterBuildObservation(FlutterBuildTargetKind.Web, FlutterBuildMode.Release, Vector(file))))
      // When the producer observations are retained
      val a = WorkflowFlutterValidation.observedC(analyze, result).toOption.get
      val b = WorkflowFlutterValidation.observedC(build, built).toOption.get
      // Then readback preserves their different evidence and rejects stale/missing output
      a.attempt.verdict shouldBe Verdict.Passed
      b.attempt.verdict shouldBe Verdict.Passed
      decode[NativeObservation](a.asJson.noSpaces) shouldBe Right(a)
      decode[NativeObservation](b.asJson.noSpaces) shouldBe Right(b)
      WorkflowFlutterValidation.observedC(build, built.copy(output = FlutterOutput.Unavailable)).toOption.get.attempt.verdict shouldBe Verdict.Unverified
      WorkflowFlutterValidation.targetC(build.copy(target = Some("android/release"))).isSuccess shouldBe false
    }
  }
}
