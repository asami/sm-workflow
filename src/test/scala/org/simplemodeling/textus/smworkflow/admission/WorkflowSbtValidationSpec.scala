package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.WorkspaceId
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowSbtValidation.*
import RepositorySyncNativeMergeValidation as V
import SplitPhaseExplicitPartitionFixture.take

/** Typed-result projection and admission, without launching a build.
  * @since   Oct. 15, 2026
  *  version Oct. 25, 2026
  *  version Nov. 29, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowSbtValidationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private final class AdmissionReporterFixture extends AnyWordSpec {
    "fixture" should { "pass" in { assert(true) } }
  }
  private final class FailingReporterFixtureSpec extends AnyWordSpec with Matchers {
    "fixture" should {
      "pass first" in { 1 shouldBe 1 }
      "compare" in { 5 should be > 5 }
      "stop" in { throw new IllegalStateException("fixture stopped") }
    }
  }
  private val _classes = Vector("example.FirstSpec", "example.SecondSpec")
  private def _capture(text: String): ProcessExecutionCapture = {
    val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
    ProcessExecutionCapture(bytes, bytes.size.toLong, false)
  }
  private def _result(operation: SbtOperation, termination: ProcessExecutionTermination = ProcessExecutionTermination.Exited(0),
    selection: Option[SbtTestSelectionResult] = None): SbtExecutionResult = SbtExecutionResult(
    SbtTarget(take(WorkspaceId.parseC("sm-workflow-repository-validation-1"))), operation,
    ProcessExecutionResult(termination, _capture("actual output\r\n日本語\n"), _capture("actual diagnostic\n"),
      Vector.empty, 7L, "selected-sbt"), selection)

  "The common SBT projection" should {
    "round trip literal selected suites without changing fixed check records" in {
      import GoalPhaseNativeValidation.Check
      val fixed = Check("focused-tests", 2, Kind.TestOnly)
      val selected = fixed.copy(testOnlySuites = Some(TestOnlySuites(_classes)))
      fixed.asJson.hcursor.downField("testClasses").succeeded shouldBe false
      fixed.asJson.as[Check] shouldBe Right(fixed)
      selected.asJson.as[Check] shouldBe Right(selected)
      selected.repositoryCheck.asJson.as[V.Check] shouldBe Right(selected.repositoryCheck)
      selected.copy(kind = Kind.Test).asJson.as[Check].isLeft shouldBe true
      selected.repositoryCheck.copy(ordinaryDiscovery = true).asJson.as[V.Check].isLeft shouldBe true
      Vector(Vector.empty, Vector("example.*"), Vector("example.FirstSpec", "other.FirstSpec")).foreach { names =>
        Json.fromValues(names.map(Json.fromString)).as[TestOnlySuites].isLeft shouldBe true
      }
    }
    "require successful typed results to report the exact requested suites and positive test count" in {
      val requested = TestOnlySuites(_classes)
      val result = Facts(Kind.TestOnly, Outcome.Succeeded, Some(Selection(_classes, 2, 3)), None)
      requested.matches(result) shouldBe true
      requested.matches(result.copy(selection = Some(Selection(_classes.reverse, 2, 3)))) shouldBe false
      requested.matches(result.copy(selection = Some(Selection(_classes, 2, 0)))) shouldBe false
      requested.matches(result.copy(selection = None)) shouldBe false
      requested.matches(Facts(Kind.TestOnly, Outcome.Unverified, None, Some("ZeroTests"))) shouldBe true
    }
    "separate a bound execution from its position without equating different workspaces or suites" in {
      import GoalPhaseNativeValidation.Check
      val fixed = Check("focused-tests", 2, Kind.TestOnly)
      fixed.sameExecutionAs(fixed.copy(ordinal = 3)) shouldBe false
      val bound = fixed.copy(managedWorkspace = Some("test-workspace"), testOnlySuites = Some(TestOnlySuites(_classes)))
      bound.sameExecutionAs(bound.copy(ordinal = 3)) shouldBe true
      bound.sameExecutionAs(bound.copy(managedWorkspace = Some("other-workspace"))) shouldBe false
      bound.sameExecutionAs(bound.copy(testOnlySuites = Some(TestOnlySuites(Vector("example.OtherSpec"))))) shouldBe false
    }
    "bind Compile and two requested suites by operation under the same host declaration" in {
      val root = "/specification/project"
      val target = "project-build"
      val owner = org.simplemodeling.textus.smworkflow.SmWorkflowComponent.componentId.name
      val compile = Json.obj("target" -> target.asJson, "operation" -> "compile".asJson, "capability" -> "compile".asJson)
      val test = Json.obj("target" -> target.asJson, "operation" -> "test-only".asJson, "capability" -> "focused".asJson,
        "suitePackage" -> "example".asJson, "testClasses" -> Vector.empty[String].asJson)
      val plan = Json.obj(
        "workspaces" -> Vector(Json.obj("identity" -> target.asJson, "root" -> root.asJson)).asJson,
        "workspaceGrants" -> Vector(Json.obj("componentId" -> owner.asJson, "workspaceId" -> target.asJson, "access" -> "manage".asJson)).asJson,
        "grants" -> Vector(Json.obj("componentId" -> owner.asJson, "capabilities" -> Vector("compile", "focused").asJson)).asJson,
        "sbtPrograms" -> Vector(compile, test).asJson)
      def bind(names: String*) = StandardWorkflowRuntime.standardChecksC(names.toVector)
        .flatMap(StandardWorkflowRuntime.bindSuitePlanC(plan, root, _, None))
      val first = take(bind("compile", "test-only.example.FirstSpec"))
      val next = take(bind("test-only.example.SecondSpec", "compile"))
      first.map(_.workspaceIdentity) shouldBe Vector(target, target)
      next.map(_.workspaceIdentity) shouldBe Vector(target, target)
      first.head.sameExecutionAs(next.last) shouldBe true
      first.last.testOnlySuites shouldBe Some(TestOnlySuites(Vector("example.FirstSpec")))
      next.head.testOnlySuites shouldBe Some(TestOnlySuites(Vector("example.SecondSpec")))
      bind("compile", "test-only.examples.OutsideSpec").isSuccess shouldBe false
      WorkflowManagedProcessExecution.preflightBoundedSbtC(plan, root + "-elsewhere", first.last).isSuccess shouldBe false
      WorkflowManagedProcessExecution.preflightBoundedSbtC(plan.mapObject(_.remove("workspaceGrants")), root, first.last)
        .isSuccess shouldBe false
      WorkflowManagedProcessExecution.testOnlyProgramAccepts(test, None) shouldBe false
      WorkflowManagedProcessExecution.testOnlyProgramAccepts(
        test.mapObject(_.add("discoveredTests", Json.True)), first.last.testOnlySuites) shouldBe true
      val fixed = test.mapObject(_.remove("suitePackage").add("testClasses", Vector("example.FirstSpec").asJson))
      WorkflowManagedProcessExecution.testOnlyProgramAccepts(fixed, None) shouldBe true
      WorkflowManagedProcessExecution.testOnlyProgramAccepts(fixed, first.last.testOnlySuites) shouldBe true
      WorkflowManagedProcessExecution.testOnlyProgramAccepts(fixed, next.head.testOnlySuites) shouldBe false
    }
    "retain an actual scoped input reference without inventing selected test cases" in {
      import WorkflowValidation as W
      import org.goldenport.cncf.workspace.WorkspaceRelativePath
      import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
      val workspace = take(WorkspaceId.parseC("build-workspace"))
      val owner = take(WorkspaceId.parseC("selection-owner"))
      val input = take(WorkspaceRelativePath.parseC("inputs/tests.json"))
      val target = SbtTarget(workspace, scopedInput = Some(SbtScopedInput(
        SmWorkflowComponent.componentId, workspace, owner, "scope", "selection", input, None)))
      val selection = commonSelectionForTarget(Kind.TestOnly, target)
      selection.targets shouldBe Vector.empty
      selection.input shouldBe Some(W.SelectionInput("selection-owner", "inputs/tests.json"))
      selection.asJson.as[W.Selection].toOption shouldBe Some(selection)
      val legacy = W.Selection(W.SelectionKind.Selected, Vector("example.Spec"))
      legacy.asJson.hcursor.downField("input").focus shouldBe None
      legacy.asJson.as[W.Selection].toOption shouldBe Some(legacy)
      val actual = _result(SbtOperation.TestOnly, ProcessExecutionTermination.TerminationUnconfirmed).copy(target = target)
      val request = W.Request("test-only", W.Purpose.Test, selection, "selected-sbt", "build-workspace",
        None, None, None, "native-sbt")
      val projected = take(commonAttemptC(request, Kind.TestOnly, actual))
      projected.request.selection.input shouldBe selection.input
      projected.evidence.coverage shouldBe None
      commonAttemptC(request.copy(selection = selection.copy(input = None)), Kind.TestOnly, actual).isSuccess shouldBe false
    }
    "reject removed or crossed scoped input on a successful retained TestOnly" in {
      import WorkflowValidation as W
      import org.goldenport.cncf.workspace.WorkspaceRelativePath
      import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
      val workspace = take(WorkspaceId.parseC("build-workspace"))
      val owner = take(WorkspaceId.parseC("selection-owner"))
      val input = take(WorkspaceRelativePath.parseC("inputs/tests.json"))
      val target = SbtTarget(workspace, scopedInput = Some(SbtScopedInput(
        SmWorkflowComponent.componentId, workspace, owner, "scope", "selection", input, None)))
      val actual = _result(SbtOperation.TestOnly, selection = Some(SbtTestSelectionResult.Verified(_classes, 2, 9L))).copy(target = target)
      val legacy = take(V.sbtReceiptC("focused", Kind.TestOnly, actual))
      val observed = observedTarget(Kind.TestOnly, target)
      val request = nativeRequest("focused", legacy.sbt.get, actual.processResult, observed)
      val attempt = take(commonAttemptC(request, Kind.TestOnly, actual))
      val receipt = legacy.copy(common = Some(attempt), executionWorkspace = Some(observed.workspace), observedTarget = Some(observed))
      val check = GoalPhaseNativeValidation.Check("focused", 1, Kind.TestOnly)
      receipt.asJson.as[V.Receipt].toOption shouldBe Some(receipt)
      GoalPhaseNativeValidation.successful(Vector(receipt), Vector(check)) shouldBe true
      Vector(None, Some(W.SelectionInput("other-owner", "inputs/other.json"))).foreach { input =>
        val altered = receipt.copy(common = Some(attempt.copy(request = request.copy(selection = request.selection.copy(input = input)))))
        altered.asJson.as[V.Receipt].isLeft shouldBe true
        GoalPhaseNativeValidation.successful(Vector(altered), Vector(check)) shouldBe false
      }
      legacy.asJson.as[V.Receipt].toOption shouldBe Some(legacy)
      GoalPhaseNativeValidation.successful(Vector(legacy), Vector(check)) shouldBe true
    }
    "bind the common attempt to the actual workspace and operation while retaining native evidence" in {
      import WorkflowValidation as W
      val request = W.Request("compile", W.Purpose.Compile,
        W.Selection(W.SelectionKind.NotApplicable, Vector.empty), "selected-sbt",
        "sm-workflow-repository-validation-1", None, None, None, "native-sbt")
      val actual = _result(SbtOperation.Compile)
      val projected = take(commonAttemptC(request, Kind.Compile, actual))
      projected.request shouldBe request
      projected.process shouldBe W.Process(W.ProcessState.Exited, Some(0))
      projected.verdict shouldBe W.Verdict.Passed
      projected.evidence.toolFacts shouldBe take(factsC(Kind.Compile, actual)).asJson
      val legacy = take(V.sbtReceiptC("compile", Kind.Compile, actual))
      val retained = legacy.copy(common = Some(projected), executionWorkspace = Some(actual.target.workspaceId.value),
        observedTarget = Some(observedTarget(Kind.Compile, actual.target)))
      legacy.asJson.hcursor.downField("common").focus shouldBe None
      retained.asJson.as[V.Receipt].toOption shouldBe Some(retained)
      val check = GoalPhaseNativeValidation.Check("compile", 1, Kind.Compile)
      GoalPhaseNativeValidation.successful(Vector(legacy), Vector(check)) shouldBe true
      GoalPhaseNativeValidation.successful(Vector(retained), Vector(check)) shouldBe true
      GoalPhaseNativeValidation.successful(Vector(retained.copy(common = Some(
        projected.copy(verdict = W.Verdict.Failed)))), Vector(check)) shouldBe false
      val changed = retained.asJson.mapObject(fields => fields.add("common",
        projected.copy(verdict = W.Verdict.Failed).asJson))
      changed.as[V.Receipt].isLeft shouldBe true
      val crossed = retained.copy(common = Some(projected.copy(request = request.copy(workspace = "other"))))
      crossed.asJson.as[V.Receipt].isLeft shouldBe true
      GoalPhaseNativeValidation.successful(Vector(crossed), Vector(check)) shouldBe false
      val failedFacts = legacy.sbt.get.copy(outcome = Outcome.Failed)
      val corrected = V.withSbtFacts(retained, failedFacts)
      corrected.processObservation shouldBe retained.processObservation
      corrected.common.get.verdict shouldBe W.Verdict.Failed
      corrected.common.get.evidence.toolFacts shouldBe failedFacts.asJson
      retained.common.get.verdict shouldBe W.Verdict.Passed
      commonAttemptC(request.copy(workspace = "other"), Kind.Compile, actual).isSuccess shouldBe false
      commonAttemptC(request.copy(purpose = W.Purpose.Test), Kind.Compile, actual).isSuccess shouldBe false
      commonAttemptC(request, Kind.Compile, actual.copy(operation = SbtOperation.Test)).isSuccess shouldBe false
      val uncertain = take(commonAttemptC(request, Kind.Compile,
        _result(SbtOperation.Compile, ProcessExecutionTermination.TerminationUnconfirmed)))
      uncertain.process.state shouldBe W.ProcessState.Unconfirmed
      uncertain.verdict shouldBe W.Verdict.Incomplete
    }
    "preserve each native verdict, including empty and unverified" in {
      import WorkflowValidation as W
      commonProcess(ProcessExecutionTermination.Exited(0)) shouldBe W.Process(W.ProcessState.Exited, Some(0))
      commonProcess(ProcessExecutionTermination.TerminationUnconfirmed).state shouldBe W.ProcessState.Unconfirmed
      commonProcess(ProcessExecutionTermination.ArtifactLimitExceeded).state shouldBe W.ProcessState.ArtifactLimitExceeded
      commonVerdict(Outcome.Succeeded) shouldBe W.Verdict.Passed
      commonVerdict(Outcome.Failed) shouldBe W.Verdict.Failed
      commonVerdict(Outcome.NotExecuted) shouldBe W.Verdict.NotExecuted
      commonVerdict(Outcome.Incomplete) shouldBe W.Verdict.Incomplete
      commonVerdict(Outcome.Unverified) shouldBe W.Verdict.Unverified
      commonVerdict(Outcome.AdmissionEmpty) shouldBe W.Verdict.Empty
      commonPurpose(Kind.TestCompile) shouldBe W.Purpose.Compile
      commonPurpose(Kind.TestOnly) shouldBe W.Purpose.Test
      commonPurpose(Kind.FixCheck) shouldBe W.Purpose.FixCheck
      commonSelection(Kind.Test, SbtTestScope.Full, Vector.empty).kind shouldBe W.SelectionKind.All
      commonSelection(Kind.Test, SbtTestScope.Admission, Vector("case")).kind shouldBe W.SelectionKind.Selected
      commonSelection(Kind.TestOnly, SbtTestScope.Full, _classes).targets shouldBe _classes
      val facts = Facts(Kind.TestOnly, Outcome.Succeeded, Some(Selection(_classes, 2, 3L)), None)
      commonEvidence(facts).toolFacts shouldBe facts.asJson
      commonEvidence(facts).coverage.get.executed shouldBe Some(3L)
    }
  }

  "Actual typed SBT receipts" should {
    "classify an attributable nonpassing fixed TestOnly report without promoting it or naming a failing case" in {
      import SbtTestSelectionFailure.FailedTests
      Given("a fixed selection whose typed report counts succeeded and failed tests separately from cancellations")
      val raw = _result(SbtOperation.TestOnly)
      val classes = Vector("One", "Two", "Three", "Four", "Five", "Six").map(name => s"example.${name}Spec")
      val headers = classes.map(name => s"[info] ${name.split('.').last}:\n").mkString
      val scenarios = Vector(
        ("canceled only", 69L, 0L, 1L),
        ("multiple cancellations", 69L, 0L, 2L),
        ("real failure", 68L, 1L, 0L),
        ("mixed failures and cancellations", 68L, 1L, 2L))

      When("the retained CNCF dispositions and aggregate observations are compared to their projected facts")
      scenarios.foreach { (label, succeeded, failed, canceled) =>
        withClue(label + " ") {
          val report = headers + "[info] Total number of tests run: 69\n" +
            "[info] Suites: completed 6, aborted 0\n" +
            s"[info] Tests: succeeded $succeeded, failed $failed, canceled $canceled, ignored 0, pending 0\n"
          val result = SbtTestReassessment.reassess(raw.target, classes, raw.processResult.copy(stdout = _capture(report)))
          val facts = take(factsC(Kind.TestOnly, result))
          val evidence = SbtCompletionEvidence(result.outcome, result.testSelection, result.testObservation,
            None, None, None, None, None, None, None)
          val counts = evidence.testObservation.get

          Then("the report is eligible for repair and its original verdict stays Unverified")
          result.outcome shouldBe SbtExecutionOutcome.TestValidationFailed(FailedTests)
          counts.succeeded shouldBe Some(succeeded)
          counts.failed shouldBe Some(failed)
          counts.canceled shouldBe Some(canceled)
          testReportFailure(facts) shouldBe Some(FailedTests)
          verifiedTestReportFailure(facts, evidence) shouldBe true
          facts.outcome shouldBe Outcome.Unverified
          facts.selection shouldBe None
          terminalTestProcessFailure(facts, Some(0)) shouldBe false

          val contradictions = Vector(
            "canceled included in tests run" -> evidence.copy(testObservation = Some(counts.copy(testsRun = Some(70L)))),
            "negative aborted suite count" -> evidence.copy(testObservation = Some(counts.copy(abortedSuites = Some(-1L)))),
            "missing canceled count" -> evidence.copy(testObservation = Some(counts.copy(canceled = None))),
            "incomplete observation" -> evidence.copy(testObservation = Some(counts.copy(captureComplete = false))),
            "missing observation" -> evidence.copy(testObservation = None),
            "missing typed rejection" -> evidence.copy(testSelection = None),
            "crossed typed rejection" -> evidence.copy(testSelection = Some(
              SbtTestSelectionResult.Rejected(SbtTestSelectionFailure.SuiteMismatch))),
            "crossed producer disposition" -> evidence.copy(outcome = SbtExecutionOutcome.UnverifiedTests(
              SbtTestSelectionFailure.InvalidReport)),
            "unconfirmed effect" -> evidence.copy(outcome = SbtExecutionOutcome.Incomplete(
              ProcessExecutionTermination.TerminationUnconfirmed)),
            "nonstart" -> evidence.copy(outcome = SbtExecutionOutcome.NotExecuted),
            "reported success" -> evidence.copy(outcome = SbtExecutionOutcome.Succeeded))
          contradictions.foreach { (condition, alternative) =>
            withClue(condition + " ") { verifiedTestReportFailure(facts, alternative) shouldBe false }
          }
        }
      }
    }

    "recognize a confirmed failed FULL report carried by an exited-zero producer result" in {
      import SbtTestSelectionFailure.{FailedTests, InvalidReport}
      Given("complete ScalaTest output for a FULL Test process that exited zero with a canceled test")
      val raw = _result(SbtOperation.Test)
      val canceled = "[info] FirstSpec:\n[info] - guarded case *** CANCELED ***\n" +
        "[info] Total number of tests run: 1\n[info] Suites: completed 1, aborted 0\n" +
        "[info] Tests: succeeded 1, failed 0, canceled 1, ignored 0, pending 0\n[info] All tests passed.\n"
      val clean = canceled.replace("[info] - guarded case *** CANCELED ***\n", "").replace("canceled 1", "canceled 0")
      def _execution_(output: String): SbtExecutionResult = raw.copy(processResult = raw.processResult.copy(stdout = _capture(output)))
      def _sealed_(result: SbtExecutionResult): SbtCompletionEvidence = SbtCompletionEvidence(result.outcome,
        result.testSelection, result.testObservation, None, Some(SbtTestReassessment.assessFull(result.processResult)),
        None, None, None, None, None)

      When("the recorded process and report dispositions are assessed separately")
      val ended = _execution_(canceled)
      val evidence = _sealed_(ended)
      val positive = _sealed_(_execution_(clean))
      val unsupported = _sealed_(_execution_("[info] unsupported reporter output\n"))
      val incomplete = evidence.copy(outcome = SbtExecutionOutcome.Incomplete(ended.processResult.termination))
      val nonpass = Facts(Kind.Test, Outcome.Unverified, None, Some(FailedTests.toString))

      Then("only confirmed typed FULL FailedTests evidence justifies the projected report failure")
      ended.processResult.termination shouldBe ProcessExecutionTermination.Exited(0)
      evidence.outcome shouldBe SbtExecutionOutcome.Succeeded
      evidence.fullReport shouldBe Some(Left(FailedTests))
      nonpass.effectiveTestScope shouldBe SbtTestScope.Full
      testReportFailure(nonpass) shouldBe Some(FailedTests)
      confirmedFullReportFailure(evidence) shouldBe true
      verifiedTestReportFailure(nonpass, evidence) shouldBe true
      terminalTestProcessFailure(nonpass, Some(0)) shouldBe false
      positive.fullReport.exists(_.isRight) shouldBe true
      unsupported.fullReport shouldBe Some(Left(InvalidReport))
      Vector(positive, unsupported, incomplete, evidence.copy(fullReport = None)).foreach { other =>
        confirmedFullReportFailure(other) shouldBe false
        verifiedTestReportFailure(nonpass, other) shouldBe false
      }
      testReportFailure(nonpass.copy(reason = Some(InvalidReport.toString))) shouldBe None
    }

    "accept failed explicit multi-suite TestOnly evidence without inventing aggregate counts" in {
      import SbtTestSelectionFailure.FailedTests
      Given("a literal two-suite selection whose TestOnly invocation emits a separate report for each suite")
      val raw = _result(SbtOperation.TestOnly)
      val requested = TestOnlySuites(_classes)
      val target = SbtTarget(raw.target.workspaceId, suiteClasses = Some(requested.classes))
      val passed = "[info] FirstSpec:\n[info] Total number of tests run: 1\n" +
        "[info] Suites: completed 1, aborted 0\n[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0\n" +
        "[info] All tests passed.\n"
      val canceled = "[info] SecondSpec:\n[info] - guarded case *** CANCELED ***\n[info] Total number of tests run: 1\n" +
        "[info] Suites: completed 1, aborted 0\n[info] Tests: succeeded 1, failed 0, canceled 1, ignored 0, pending 0\n" +
        "[info] All tests passed.\n"

      When("CNCF assesses the literal selection and workflow repair checks the retained result")
      val result = SbtTestReassessment.reassess(target, requested.classes,
        raw.processResult.copy(stdout = _capture(passed + canceled)))
      val facts = take(factsC(Kind.TestOnly, result))
      val evidence = SbtCompletionEvidence(result.outcome, result.testSelection, result.testObservation,
        None, None, None, None, None, None, None)
      val observation = evidence.testObservation.get

      Then("the typed nonpass is usable with the exact suite coverage and unavailable aggregate counts")
      result.target.suiteClasses shouldBe Some(requested.classes)
      evidence.outcome shouldBe SbtExecutionOutcome.TestValidationFailed(FailedTests)
      observation.nameConfirmation shouldBe SbtSuiteNameConfirmation.Complete
      observation.suiteNames shouldBe Vector("FirstSpec", "SecondSpec")
      observation.testsRun shouldBe None
      observation.succeeded shouldBe None
      observation.failed shouldBe None
      observation.canceled shouldBe None
      facts.outcome shouldBe Outcome.Unverified
      verifiedTestReportFailure(facts, evidence, Some(requested)) shouldBe true
      verifiedTestReportFailure(facts, evidence) shouldBe false
      verifiedTestReportFailure(facts, evidence, Some(TestOnlySuites(_classes.take(1)))) shouldBe false
      val different = TestOnlySuites(Vector("example.FirstSpec", "example.OtherSpec"))
      verifiedTestReportFailure(facts, evidence, Some(different)) shouldBe false

      val partial = observation.copy(suiteNames = Vector("FirstSpec"), nameConfirmation = SbtSuiteNameConfirmation.Partial)
      verifiedTestReportFailure(facts, evidence.copy(testObservation = Some(partial)), Some(requested)) shouldBe true
      val unsuitable = Vector(
        observation.copy(captureComplete = false),
        observation.copy(nameConfirmation = SbtSuiteNameConfirmation.Contradictory),
        observation.copy(testsRun = Some(2L)))
      verifiedTestReportFailure(facts, evidence.copy(testObservation = None), Some(requested)) shouldBe false
      unsuitable.foreach { other =>
        verifiedTestReportFailure(facts, evidence.copy(testObservation = Some(other)), Some(requested)) shouldBe false
      }
    }

    "distinguish known selection and report failures from an absent or incomplete execution" in {
      import SbtTestSelectionFailure.*
      Given("the producer report for an ordinary TestOnly selection")
      val raw = _result(SbtOperation.TestOnly)
      val zero = GoalPhaseStepTestReportRepairFixture.zeroTestOutput
      val mismatch = "[info] FirstSpec:\n[info] Total number of tests run: 1\n" +
        "[info] Suites: completed 1, aborted 0\n[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0\n" +
        "[info] All tests passed.\n"
      val cases = Vector(
        (InvalidReport, _capture("[info] no complete report\n"), true),
        (ZeroTests, _capture(zero), true),
        (SuiteMismatch, _capture(mismatch), true),
        (IncompleteCapture, _capture(zero).copy(truncated = true), false))

      cases.foreach { (reason, capture, eligible) =>
        When(s"CNCF assesses the $reason report fixture")
        val result = SbtTestReassessment.reassess(raw.target, _classes, raw.processResult.copy(stdout = capture))
        val facts = take(factsC(Kind.TestOnly, result))
        val outcome = if (capture.truncated) SbtExecutionOutcome.Incomplete(ProcessExecutionTermination.Exited(0))
          else result.outcome
        val evidence = SbtCompletionEvidence(outcome, result.testSelection, result.testObservation,
          None, None, None, None, None, None, None)

        Then("only known report failures have matching typed repair evidence")
        facts.reason shouldBe Some(reason.toString)
        testReportFailure(facts) shouldBe Option.when(eligible)(reason)
        verifiedTestReportFailure(facts, evidence) shouldBe eligible
      }
    }

    "keep nonzero Test, TestOnly and ADMISSION results on process failure and require typed ADMISSION report agreement" in {
      import SbtTestSelectionFailure.InventoryMismatch
      Given("a Test operation with either full or ADMISSION scope and an attributable process exit")
      val raw = _result(SbtOperation.Test)
      val admission = raw.target.copy(testScope = SbtTestScope.Admission)
      val target = take(WorkflowSbtCompletion.Target.fromC(admission))
      val row = "example.FirstSpec" -> "selected case"
      val sample = SbtCompletionEvidence(SbtExecutionOutcome.UnverifiedTests(InventoryMismatch), None, None,
        Some(SbtAdmissionTestReport(Vector(row), Some(InventoryMismatch))), None, None, None, None, None, None)

      for (selected <- Vector(raw.target, admission)) {
        When(s"a ${selected.testScope} Test process exits nonzero")
        val failed = take(factsC(Kind.Test, raw.copy(target = selected,
          processResult = raw.processResult.copy(termination = ProcessExecutionTermination.Exited(1)))))

        Then("the actual exit authorizes terminal process failure handling")
        failed.outcome shouldBe Outcome.Failed
        terminalTestProcessFailure(failed, Some(1)) shouldBe true
        terminalTestProcessFailure(failed, None) shouldBe false
        testReportFailure(failed) shouldBe None
        for (termination <- Vector(ProcessExecutionTermination.NotStarted, ProcessExecutionTermination.TerminationUnconfirmed)) {
          When(s"a ${selected.testScope} Test process returns $termination")
          val unresolved = take(factsC(Kind.Test, raw.copy(target = selected,
            processResult = raw.processResult.copy(termination = termination))))

          Then("neither terminal process failure nor a confirmed report failure is available")
          terminalTestProcessFailure(unresolved, None) shouldBe false
          testReportFailure(unresolved) shouldBe None
        }
      }
      When("the unscoped Test process succeeds")
      val full = take(factsC(Kind.Test, raw))

      Then("the passing process does not enter either failure route")
      full.outcome shouldBe Outcome.Succeeded
      testReportFailure(full) shouldBe None
      terminalTestProcessFailure(full, Some(0)) shouldBe false

      val focused = _result(SbtOperation.TestOnly, ProcessExecutionTermination.Exited(1),
        Some(SbtTestSelectionResult.Rejected(SbtTestSelectionFailure.FailedTests)))
      val diagnostic = focused.copy(processResult = focused.processResult.copy(stderr = _capture("[error] assertion failed\n")))
      When("the focused assertion failure is projected from a nonzero TestOnly exit")
      val focusedfailure = take(factsC(Kind.TestOnly, diagnostic))

      Then("the known exit uses ordinary process failure handling")
      focusedfailure.outcome shouldBe Outcome.Failed
      terminalTestProcessFailure(focusedfailure, Some(1)) shouldBe true
      testReportFailure(focusedfailure) shouldBe None

      When("the ADMISSION report retains a typed inventory mismatch")
      val failed = take(WorkflowSbtCompletion.admissionFactsC(Kind.Test, target, SbtOperation.Test, sample, raw.processResult))._1

      Then("the report failure depends on the same retained ADMISSION inventory")
      testReportFailure(failed) shouldBe Some(InventoryMismatch)
      verifiedTestReportFailure(failed, sample) shouldBe true
      verifiedTestReportFailure(failed, sample.copy(admissionReport = None)) shouldBe false
      verifiedTestReportFailure(failed, sample.copy(admissionReport = Some(
        SbtAdmissionTestReport(Vector.empty, Some(InventoryMismatch))))) shouldBe false

      val success = sample.copy(outcome = SbtExecutionOutcome.Succeeded,
        admissionReport = Some(SbtAdmissionTestReport(Vector(row), None)))
      When("the structured ADMISSION report verifies the selected case")
      val passed = take(WorkflowSbtCompletion.admissionFactsC(Kind.Test, target, SbtOperation.Test, success, raw.processResult))._1

      Then("the successful selection does not enter either failure route")
      passed.outcome shouldBe Outcome.Succeeded
      testReportFailure(passed) shouldBe None
      terminalTestProcessFailure(passed, Some(0)) shouldBe false
    }

    "resume a known terminal FixCheck failure without refunding the reserved repair" in {
      import GoalPhaseNativeValidation.{Check, Payload}
      import GoalPhaseOrderedProgression as O
      Given("a Step with a successful Compile and a known failed FixCheck receipt")
      val base = O.Snapshot("a" * 40, "b" * 40)
      val candidate = O.Snapshot(base.head, "c" * 40)
      val ids = Vector("compile", "fix-check", "test")
      val step = O.Step("step", "Make the product change", Vector("a.scala"), Vector.empty, ids)
      val plan = O.Plan("plan", "1", "phase", "repository", Vector(step), Vector("test"), repairLimit = 2)
      val started = take(O.startC(plan, base))
      val implementation = started.next.asInstanceOf[O.Semantic]
      val inspected = take(take(started.acceptC(O.SemanticCompleted(implementation.key, "Implementation ready")))
        .acceptC(O.CandidateObserved(candidate)))
      val selected = Vector(Check("compile", 1, Kind.Compile), Check("fix-check", 2, Kind.FixCheck), Check("test", 3, Kind.Test))
      val compile = take(V.sbtReceiptC("compile", Kind.Compile, _result(SbtOperation.Compile)))
      val failed = take(V.sbtReceiptC("fix-check", Kind.FixCheck, _result(SbtOperation.FixCheck,
        ProcessExecutionTermination.Exited(1))))
      val batch = Payload("1", "step", candidate, selected, Vector(compile, failed), Some("repair-required"))
      val repair = take(GoalPhaseNativeValidation.observedStateC(inspected, batch, "failed-fix-check"))
      When("the same controller resumes after the host disables the failed check")
      val resumed = take(repair.resumeSuppressedStepFixCheckC(candidate, base, Vector("fix-check")))
      Then("the independent review is still required and the original failure has no synthetic success")
      GoalPhaseNativeValidation.failedOnlyFixCheck(batch) shouldBe true
      resumed.stepValidationChecks shouldBe Vector("compile", "test")
      resumed.stage shouldBe O.Stage.Validation
      resumed.repairs shouldBe repair.repairs
      resumed.ordinaryRepairs shouldBe repair.ordinaryRepairs
      resumed.generation shouldBe repair.generation
      resumed.stepReviewRequired shouldBe true
      val lost = take(V.sbtReceiptC("fix-check", Kind.FixCheck,
        _result(SbtOperation.FixCheck, ProcessExecutionTermination.TerminationUnconfirmed)))
      GoalPhaseNativeValidation.failedOnlyFixCheck(batch.copy(receipts = Vector(compile, lost))) shouldBe false
    }

    "finish the native Step from the remaining successful checks after FixCheck was suppressed" in {
      import GoalPhaseNativeValidation.{Check, Payload}
      import GoalPhaseOrderedProgression as O
      Given("the selected Plan, real-shaped Compile and Full receipts, and a recorded FixCheck exclusion")
      val base = O.Snapshot("a" * 40, "b" * 40)
      val candidate = O.Snapshot(base.head, "c" * 40)
      val raw = Vector("compile", "fix-check", "test")
      val step = O.Step("step", "Make the product change", Vector("a.scala"), Vector.empty, raw)
      val plan = O.Plan("plan", "1", "phase", "repository", Vector(step), Vector("test"), repairLimit = 2)
      val started = take(O.startC(plan, base))
      val implementation = started.next.asInstanceOf[O.Semantic]
      val inspected = take(take(started.acceptC(O.SemanticCompleted(implementation.key, "Implementation ready")))
        .acceptC(O.CandidateObserved(candidate)))
      val filtered = take(inspected.suppressStepFixCheckC(Vector("fix-check")))
      val selected = Vector(Check("compile", 1, Kind.Compile), Check("test", 3, Kind.Test))
      val receipts = Vector(take(V.sbtReceiptC("compile", Kind.Compile, _result(SbtOperation.Compile))),
        take(V.sbtReceiptC("test", Kind.Test, _result(SbtOperation.Test))))
      val successful = Payload("1", "step", candidate, selected, receipts, Some("passed"))
      When("native validation evaluates the same receipts with and without the recorded exclusion")
      val review = take(GoalPhaseNativeValidation.observedStateC(filtered, successful, "retained-validation"))
      Then("the applicable candidate reaches review while missing required checks still reject the original selection")
      review.stage shouldBe O.Stage.Review
      review.plan.steps.head.checks shouldBe raw
      GoalPhaseNativeValidation.observedStateC(inspected, successful, "retained-validation").isSuccess shouldBe false
    }

    "emit Admission identities only for genuine ScalaTest success events" in {
      val fixture = new AdmissionReporterFixture
      val output = new java.io.ByteArrayOutputStream()
      val reporter = new org.simplemodeling.textus.smworkflow.testing.AdmissionSuccessReporter
      Console.withOut(new java.io.PrintStream(output, true, "UTF-8")) {
        fixture.run(Some("fixture should pass"), org.scalatest.Args(reporter)).waitUntilCompleted()
      }
      def token(value: String): String = java.util.Base64.getUrlEncoder.withoutPadding()
        .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      output.toString("UTF-8").linesIterator.toVector shouldBe Vector(
        "CNCF-ADMISSION-V1 succeeded " + token(fixture.getClass.getName) + ":" + token("fixture should pass"))
    }
    "print each failed Admission test so that its repair knows the test, the message and the line" in {
      Given("a suite with a passed test, a failed comparison and an unexpected exception")
      val fixture = new FailingReporterFixtureSpec
      val output = new java.io.ByteArrayOutputStream()
      When("the Admission reporter observes the run")
      Console.withOut(new java.io.PrintStream(output, true, "UTF-8")) {
        fixture.run(None, org.scalatest.Args(new org.simplemodeling.textus.smworkflow.testing.AdmissionSuccessReporter)).waitUntilCompleted()
      }
      val text = output.toString("UTF-8")
      Then("the failures are read from the text, and no line repeats the ScalaTest summary")
      val failures = IncrementalSbtFailureDiagnosis.consoleFailures(text)
      failures.map(_.test) shouldBe Vector("fixture should compare", "fixture should stop")
      failures.map(_.suite).distinct shouldBe Vector(fixture.getClass.getName)
      failures.head.message should include ("5 was not greater than 5")
      failures.head.site.map(_.file) shouldBe Some("WorkflowSbtValidationSpec.scala")
      failures.last.calls.headOption.map(_.file) shouldBe Some("WorkflowSbtValidationSpec.scala")
      failures.last.message should include ("fixture stopped")
      text.linesIterator.count(_.startsWith("CNCF-ADMISSION-V1 succeeded ")) shouldBe 1
      Vector("Run completed", "Tests: succeeded", "Suites: completed", "Total number of tests").foreach(text should not include _)
    }
    "retain and recheck the selected Admission scope without reusing legacy Full receipts" in {
      import GoalPhaseNativeValidation.Check
      Given("an actual-shaped producer report for one selected ScalaTest case")
      def token(value: String): String = java.util.Base64.getUrlEncoder.withoutPadding()
        .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      val suite = "org.example.SelectedSpec"
      val test = "fixture case"
      val row = token(suite) + ":" + token(test)
      val output = Vector("CNCF-ADMISSION-V1 selected " + row,
        "CNCF-ADMISSION-V1 succeeded " + row, "[info] org.example.SelectedSpec:",
        "[info] Total number of tests run: 1", "[info] Suites: completed 1, aborted 0",
        "[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0",
        "[info] All tests passed.", "CNCF-ADMISSION-V1 completed").mkString("\n")
      val raw = _result(SbtOperation.Test)
      val process = raw.processResult.copy(stdout = _capture(output), stderr = _capture(""))
      val actual = raw.copy(target = raw.target.copy(testScope = SbtTestScope.Admission), processResult = process)
      val receipt = take(V.sbtReceiptC("test-admission", Kind.Test, actual))
      val selected = Check("test-admission", 1, Kind.Test, testScope = Some("admission"))
      val full = Check("test-admission", 1, Kind.Test)
      When("the result is persisted and compared to the selected check")
      val retained = receipt.asJson.as[V.Receipt].fold(throw _, identity)
      Then("Admission preserves exact cases and cannot satisfy or reuse Full")
      retained.sbt.map(_.testScope) shouldBe Some(Some("admission"))
      retained.sbt.map(_.admissionCases) shouldBe Some(Some(Vector(AdmissionCase(suite, test))))
      GoalPhaseNativeValidation.successful(Vector(retained), Vector(selected)) shouldBe true
      GoalPhaseNativeValidation.successful(Vector(retained), Vector(full)) shouldBe false
      val legacy = take(V.sbtReceiptC("test-admission", Kind.Test, raw))
      GoalPhaseNativeValidation.successful(Vector(legacy), Vector(selected)) shouldBe false
      val wrongOutput = output.replace("CNCF-ADMISSION-V1 succeeded " + row,
        "CNCF-ADMISSION-V1 succeeded " + token("org.example.OtherSpec") + ":" + token(test))
      val forged = retained.copy(stdout = wrongOutput,
        processObservation = Some(process.copy(stdout = _capture(wrongOutput))))
      GoalPhaseNativeValidation.successful(Vector(forged), Vector(selected)) shouldBe false
      val unavailable = actual.copy(processResult = process.copy(stdout = _capture("CNCF-ADMISSION-V1 unavailable")))
      val failed = take(V.sbtReceiptC("test-admission", Kind.Test, unavailable))
      failed.sbt.map(_.outcome) shouldBe Some(Outcome.Unverified)
      GoalPhaseNativeValidation.successful(Vector(failed), Vector(selected)) shouldBe false
      full.asJson.hcursor.downField("testScope").succeeded shouldBe false
      full.asJson.as[Check].map(_.effectiveTestScope) shouldBe Right(SbtTestScope.Full)
      selected.asJson.as[Check] shouldBe Right(selected)
      val checks = take(StandardWorkflowRuntime.standardChecksC(Vector("compile", "test-admission", "test-only")))
      checks(1).effectiveTestScope shouldBe SbtTestScope.Admission
      take(StandardWorkflowRuntime.standardChecksC(Vector("test"))).head.effectiveTestScope shouldBe SbtTestScope.Full
    }
    "reassess retained Admission with recorded or omitted cases while preserving the Compile receipt and pending checks" in {
      import GoalPhaseNativeValidation.{Check, Payload}
      Given("a failed native validation prefix with an old InvalidReport for two equal-count Admission suites")
      val cases = Vector(AdmissionCase("org.example.FirstSpec", "first case"),
        AdmissionCase("org.example.SecondSpec", "second case"))
      def _token_(value: String): String = java.util.Base64.getUrlEncoder.withoutPadding()
        .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      val rows = cases.map(row => _token_(row.suite) + ":" + _token_(row.test))
      val events = rows.map("CNCF-ADMISSION-V1 succeeded " + _)
      val summary = Vector("[info] Total number of tests run: 1", "[info] Suites: completed 1, aborted 0",
        "[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0", "[info] All tests passed.")
      val output = (Vector("CNCF-ADMISSION-V1 selected " + rows.mkString(","), events.head) ++ summary ++
        Vector(events.last) ++ summary :+ "CNCF-ADMISSION-V1 completed").mkString("\n")
      val raw = _result(SbtOperation.Test)
      val process = raw.processResult.copy(stdout = _capture(output), stderr = _capture("retained diagnostic\n"))
      val historical = Facts(Kind.Test, Outcome.Unverified, None, Some("InvalidReport"),
        testScope = Some("admission"), admissionCases = Some(cases))
      val admission = V.Receipt("test-admission", "exited", Some(0), output, "retained diagnostic\n",
        Some(historical), Some(process))
      val compile = take(V.sbtReceiptC("compile", Kind.Compile, _result(SbtOperation.Compile)))
      val selected = Vector(Check("compile", 1, Kind.Compile),
        Check("test-admission", 2, Kind.Test, testScope = Some("admission")), Check("fix-check", 3, Kind.FixCheck))
      val original = Payload("37", "S1", GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40),
        selected, Vector(compile, admission), Some("failed"))
      val omitted = historical.copy(admissionCases = None)
      val omittedreceipt = admission.copy(sbt = Some(omitted))
      val legacy = original.copy(receipts = Vector(compile, omittedreceipt))

      When("the historical receipt is reopened and the same retained capture is reassessed")
      val reopened = Vector(original, legacy).map { previous =>
        val wire = GoalPhaseNativeValidation.codec.encode(previous)
        val retained = GoalPhaseNativeValidation.codec.decode(wire).fold(fail(_), identity)
        val successor = GoalPhaseNativeValidation.reassessedAdmissionPrefix(retained, "39").getOrElse(
          fail("The complete retained Admission prefix should support a successor"))
        (wire, retained, successor)
      }

      Then("the original failure remains readable and only the separate successor accepts the retained report")
      reopened.zip(Vector(historical, omitted)).foreach { case ((wire, retained, successor), facts) =>
        val corrected = Some(historical.copy(outcome = Outcome.Succeeded, reason = None))
        GoalPhaseNativeValidation.codec.encode(retained) shouldBe wire
        retained.receipts.last.sbt shouldBe Some(facts)
        GoalPhaseNativeValidation.successful(retained.receipts, selected) shouldBe false
        reassessAdmission(facts, process) shouldBe corrected
        successor.copy(sourceRevision = "37", receipts = retained.receipts, outcome = Some("failed")) shouldBe retained
        successor.sourceRevision shouldBe "39"
        successor.outcome shouldBe None
        successor.receipts.head.asJson.noSpaces shouldBe retained.receipts.head.asJson.noSpaces
        successor.receipts.last shouldBe admission.copy(sbt = corrected)
        successor.selected.drop(successor.receipts.size) shouldBe Vector(selected.last)
        GoalPhaseNativeValidation.successful(successor.receipts, selected) shouldBe true
      }
      scopeReceiptValid(Some(omitted), Some(process), SbtTestScope.Admission) shouldBe false
      omitted.copy(outcome = Outcome.Succeeded, reason = None).asJson.as[Facts].isLeft shouldBe true
      SbtTestReassessment.assessFull(process) shouldBe Left(SbtTestSelectionFailure.InvalidReport)

      When("the capture, historical selection or current validation frontier differs")
      val foreign = _token_("org.example.ForeignSpec") + ":" + _token_("second case")
      val alteredoutputs = Vector(output.replace(events.last, events.head), output.replace(events.last + "\n", ""),
        output.replace(events.last, "CNCF-ADMISSION-V1 succeeded " + foreign))
      val alteredprocesses = alteredoutputs.map(value => process.copy(stdout = _capture(value))) ++ Vector(
        process.copy(stdout = process.stdout.copy(truncated = true)),
        process.copy(stderr = process.stderr.copy(truncated = true)),
        process.copy(termination = ProcessExecutionTermination.Exited(1)),
        process.copy(termination = ProcessExecutionTermination.TerminationUnconfirmed))
      val later = take(V.sbtReceiptC("fix-check", Kind.FixCheck, _result(SbtOperation.FixCheck)))

      Then("reassessment refuses mismatches and never supersedes a later check result")
      alteredprocesses.foreach { value =>
        reassessAdmission(historical, value) shouldBe None
        reassessAdmission(omitted, value) shouldBe None
      }
      scopeReceiptValid(Some(omitted), None, SbtTestScope.Admission, allowHistoricalInvalidAdmission = true) shouldBe false
      val mismatched = historical.copy(admissionCases = Some(cases.take(1)))
      reassessAdmission(mismatched, process) shouldBe None
      scopeReceiptValid(Some(mismatched), Some(process), SbtTestScope.Admission, allowHistoricalInvalidAdmission = true) shouldBe false
      reassessAdmission(historical.copy(reason = Some("InventoryMismatch")), process) shouldBe None
      GoalPhaseNativeValidation.reassessedAdmissionPrefix(original.copy(receipts = original.receipts :+ later),
        "39") shouldBe None
    }
    "retain structured Admission evidence and carry only the proven prefix of a legacy report failure" in {
      import GoalPhaseNativeValidation.{Check, Payload}
      Given("a retained zero-exit legacy report failure and a separate complete structured result")
      val invocation = "cncf-admission-11a02774-797e-49d6-9f6e-717a799744ba.bin"
      val bytes = new java.io.ByteArrayOutputStream()
      val stream = new java.io.DataOutputStream(bytes)
      stream.writeUTF("cncf.sbt.admission.events.v2")
      stream.writeUTF(invocation)
      Vector(1, 1).zipWithIndex.foreach { case (count, section) =>
        stream.writeInt(count)
        stream.writeUTF("org.example.EventSpec")
        stream.writeUTF("selected case")
        if (section == 1) stream.writeUTF("Success")
      }
      stream.writeBoolean(true)
      stream.close()
      val raw = _result(SbtOperation.Test)
      val target = raw.target.copy(testScope = SbtTestScope.Admission)
      val mixed = raw.processResult.copy(stdout = _capture("legacy marker[info] unrelated console output"))
      val recorded = mixed.copy(admissionEvents = Some(SbtAdmissionEventCapture(invocation, bytes.toByteArray.toVector)))
      val historic = take(V.sbtReceiptC("test-admission", Kind.Test, raw.copy(target = target, processResult = mixed)))
      val compile = take(V.sbtReceiptC("compile", Kind.Compile, _result(SbtOperation.Compile)))
      val checks = Vector(Check("compile", 1, Kind.Compile),
        Check("test-admission", 2, Kind.Test, testScope = Some("admission")))
      val old = Payload("37", "S1", GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40),
        checks, Vector(compile, historic), Some("failed"))

      When("the legacy prefix is selected for a structured rerun and the new process is retained")
      val seed = GoalPhaseNativeValidation.reassessedAdmissionPrefix(old, "39", structuredRerun = true)
        .getOrElse(fail("Expected the proven successful Compile prefix"))
      val fresh = take(V.sbtReceiptC("test-admission", Kind.Test, raw.copy(target = target, processResult = recorded)))
      val wire = WorkflowSbtCapture.encode(recorded)

      Then("the historical failure stays failed, and the new capture is an independently verifiable result")
      historic.sbt.flatMap(_.reason) shouldBe Some("InvalidReport")
      seed shouldBe old.copy(sourceRevision = "39", receipts = Vector(compile), outcome = None)
      WorkflowSbtCapture.decode(wire) shouldBe Right(recorded)
      fresh.sbt.map(_.outcome) shouldBe Some(Outcome.Succeeded)
      scopeReceiptValid(fresh.sbt, Some(recorded), SbtTestScope.Admission) shouldBe true
      scopeReceiptValid(fresh.sbt, Some(mixed), SbtTestScope.Admission) shouldBe false
      GoalPhaseNativeValidation.reassessedAdmissionPrefix(old.copy(receipts = Vector(compile, fresh)),
        "39", structuredRerun = true) shouldBe None

      def token(value: String): String = java.util.Base64.getUrlEncoder.withoutPadding()
        .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      val legacyRow = token("org.example.EventSpec") + ":" + token("selected case")
      val legacyOutput = Vector("CNCF-ADMISSION-V1 selected " + legacyRow,
        "CNCF-ADMISSION-V1 succeeded " + legacyRow, "[info] org.example.EventSpec:",
        "[info] Total number of tests run: 1", "[info] Suites: completed 1, aborted 0",
        "[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0",
        "[info] All tests passed.", "CNCF-ADMISSION-V1 completed").mkString("\n")
      val legacyProcess = mixed.copy(stdout = _capture(legacyOutput))
      val legacy = take(V.sbtReceiptC("test-admission", Kind.Test, raw.copy(target = target, processResult = legacyProcess)))
      legacy.sbt.map(_.outcome) shouldBe Some(Outcome.Succeeded)

      val failed = take(V.sbtReceiptC("test-admission", Kind.Test, raw.copy(target = target,
        processResult = legacyProcess.copy(termination = ProcessExecutionTermination.Exited(1)))))
      val cause = GoalPhaseNativeValidation.admissionRerunCause + "37"
      for (receipt <- Vector(fresh, failed))
        GoalPhaseNativeValidation.structuredAdmissionEvidenceC(cause, seed.copy(receipts = Vector(compile, receipt))).isSuccess shouldBe true
      val legacyOnly = seed.copy(receipts = Vector(compile, legacy))
      GoalPhaseNativeValidation.structuredAdmissionEvidenceC(cause, legacyOnly).isSuccess shouldBe false
      GoalPhaseNativeValidation.structuredAdmissionEvidenceC("ordinary", legacyOnly).isSuccess shouldBe true
    }
    "adopt the sealed structured Admission report of a managed result over its console output" in {
      import GoalPhaseNativeValidation.{Check, Payload}
      Given("a managed result whose console has no complete Admission report")
      val process = _result(SbtOperation.Test).processResult.copy(stdout = _capture("[info] interleaved output"))
      val target = take(WorkflowSbtCompletion.Target.fromC(
        _result(SbtOperation.Test).target.copy(testScope = SbtTestScope.Admission)))
      val row = "org.example.EventSpec" -> "selected case"
      def _evidence_(outcome: SbtExecutionOutcome, report: SbtAdmissionTestReport) =
        SbtCompletionEvidence(outcome, None, None, Some(report), None, None, None, None, None, None)
      def _facts_(evidence: SbtCompletionEvidence, observed: ProcessExecutionResult = process) =
        take(WorkflowSbtCompletion.admissionFactsC(Kind.Test, target, SbtOperation.Test, evidence, observed))

      When("the sealed typed report confirms or refuses the selected events")
      val passed = _facts_(_evidence_(SbtExecutionOutcome.Succeeded, SbtAdmissionTestReport(Vector(row), None)))
      val refused = _facts_(_evidence_(SbtExecutionOutcome.UnverifiedTests(SbtTestSelectionFailure.InventoryMismatch),
        SbtAdmissionTestReport(Vector.empty, Some(SbtTestSelectionFailure.InventoryMismatch))))
      val legacy = _facts_(_evidence_(SbtExecutionOutcome.UnverifiedTests(SbtTestSelectionFailure.InvalidReport),
        SbtAdmissionTestReport.assess(process)))

      Then("the managed facts follow that report and never reassess the console")
      passed._1.outcome shouldBe Outcome.Succeeded
      passed._1.effectiveTestScope shouldBe SbtTestScope.Admission
      passed._1.admissionCases shouldBe Some(Vector(AdmissionCase(row._1, row._2)))
      refused._1.outcome shouldBe Outcome.Unverified
      refused._1.reason shouldBe Some("InventoryMismatch")
      legacy._1.reason shouldBe Some("InvalidReport")
      Vector(passed, refused, legacy).map(_._2) shouldBe Vector(None, None, None)

      And("a managed InvalidReport is not selected for the one-time legacy rerun")
      val compile = take(V.sbtReceiptC("compile", Kind.Compile, _result(SbtOperation.Compile)))
      val receipt = V.Receipt("test-admission", "exited", Some(0), "", "", Some(legacy._1))
      GoalPhaseNativeValidation.reassessedAdmissionPrefix(Payload("37", "S1",
        GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40), Vector(Check("compile", 1, Kind.Compile),
          Check("test-admission", 2, Kind.Test, testScope = Some("admission"))), Vector(compile, receipt), Some("failed")),
        "39", structuredRerun = true) shouldBe None
    }
    "retain only bounded same-pass Admission inventory from a complete capture" in {
      Given("one selected case and a separate same-pass inventory marker")
      def token(value: String): String = java.util.Base64.getUrlEncoder.withoutPadding()
        .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      val row = token("org.example.InventorySpec") + ":" + token("case")
      val marker = "SM-WORKFLOW-ADMISSION-INVENTORY-V1 complete 3 1"
      val selection = Vector("CNCF-ADMISSION-V1 selected " + row,
        "CNCF-ADMISSION-V1 succeeded " + row, "[info] org.example.InventorySpec:",
        "[info] Total number of tests run: 1",
        "[info] Suites: completed 1, aborted 0", "[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0",
        "[info] All tests passed.", "CNCF-ADMISSION-V1 completed").mkString("\n")
      val raw = _result(SbtOperation.Test)
      val admission = raw.copy(target = raw.target.copy(testScope = SbtTestScope.Admission))
      def receipt(text: String, truncated: Boolean = false) = {
        val capture = _capture(text).copy(truncated = truncated)
        val termination = if (truncated) ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout)
          else admission.processResult.termination
        take(V.sbtReceiptC("test-admission", Kind.Test, admission.copy(processResult =
          admission.processResult.copy(stdout = capture, stderr = _capture(""), termination = termination))))
      }
      When("the native result retains and replays the observation")
      val saved = receipt(marker + "\n" + selection)
      val roundtrip = saved.asJson.as[V.Receipt].fold(throw _, identity)
      Then("the selected case and complete denominator agree and survive the receipt")
      roundtrip.sbt.flatMap(_.admissionInventory) shouldBe Some(AdmissionInventory(3, 1, "complete"))
      GoalPhaseNativeValidation.successful(Vector(roundtrip), Vector(
        GoalPhaseNativeValidation.Check("test-admission", 1, Kind.Test, testScope = Some("admission")))) shouldBe true
      val partial = receipt(marker.replace("complete", "partial") + "\n" + selection)
      partial.sbt.flatMap(_.admissionInventory) shouldBe Some(AdmissionInventory(3, 1, "partial"))
      for (invalid <- Vector(selection, marker + "\n" + marker + "\n" + selection,
        marker.replace("3 1", "0 1") + "\n" + selection, marker.replace("3 1", "3 2") + "\n" + selection)) {
        receipt(invalid).sbt.flatMap(_.admissionInventory) shouldBe None
      }
      val truncated = receipt(marker + "\n" + selection, truncated = true)
      val retainedTruncated = truncated.asJson.as[V.Receipt].fold(throw _, identity)
      retainedTruncated.sbt.map(_.outcome) shouldBe Some(Outcome.Incomplete)
      retainedTruncated.sbt.flatMap(_.admissionInventory) shouldBe None
      GoalPhaseNativeValidation.successful(Vector(retainedTruncated), Vector(
        GoalPhaseNativeValidation.Check("test-admission", 1, Kind.Test, testScope = Some("admission")))) shouldBe false
      val empty = receipt("SM-WORKFLOW-ADMISSION-INVENTORY-V1 complete 0 0\nCNCF-ADMISSION-V1 empty")
      empty.sbt.flatMap(_.admissionInventory) shouldBe Some(AdmissionInventory(0, 0, "complete"))
      val partialempty = receipt("SM-WORKFLOW-ADMISSION-INVENTORY-V1 partial 0 0\nCNCF-ADMISSION-V1 empty")
      partialempty.sbt.flatMap(_.admissionInventory) shouldBe Some(AdmissionInventory(0, 0, "partial"))
      val unavailable = receipt("SM-WORKFLOW-ADMISSION-INVENTORY-V1 complete 0 0\nCNCF-ADMISSION-V1 unavailable")
      unavailable.sbt.flatMap(_.admissionInventory) shouldBe None
    }
    "satisfy empty Admission only after Compile and keep independent focused obligations" in {
      import GoalPhaseNativeValidation.Check
      val raw = _result(SbtOperation.Test)
      val admission = raw.copy(target = raw.target.copy(testScope = SbtTestScope.Admission))
      def observed(text: String, terminal: ProcessExecutionTermination = ProcessExecutionTermination.Exited(0)) =
        take(V.sbtReceiptC("test-admission", Kind.Test, admission.copy(processResult =
          admission.processResult.copy(stdout = _capture(text), termination = terminal))))
      val empty = observed("[info] CNCF-ADMISSION-V1 empty")
      val compile = take(V.sbtReceiptC("compile", Kind.Compile, _result(SbtOperation.Compile)))
      val badCompile = take(V.sbtReceiptC("compile", Kind.Compile,
        _result(SbtOperation.Compile, ProcessExecutionTermination.Exited(1))))
      val focused = take(V.sbtReceiptC("focused", Kind.TestOnly, _result(SbtOperation.TestOnly,
        selection = Some(SbtTestSelectionResult.Rejected(SbtTestSelectionFailure.ZeroTests)))))
      val compileCheck = Check("compile", 1, Kind.Compile)
      val admissionCheck = Check("test-admission", 2, Kind.Test, testScope = Some("admission"))
      val focusedCheck = Check("focused", 3, Kind.TestOnly)
      val selected = Vector(compileCheck, admissionCheck, focusedCheck)

      empty.sbt.map(_.outcome) shouldBe Some(Outcome.AdmissionEmpty)
      V.productSuccessful(empty, Kind.Test) shouldBe false
      GoalPhaseNativeValidation.successful(Vector(compile, empty), selected) shouldBe true
      GoalPhaseNativeValidation.successful(Vector(empty), Vector(admissionCheck)) shouldBe false
      GoalPhaseNativeValidation.successful(Vector(badCompile, empty), selected) shouldBe false
      GoalPhaseNativeValidation.successful(Vector(compile, empty, focused), selected) shouldBe false
      GoalPhaseNativeValidation.successful(Vector(compile, empty),
        Vector(compileCheck, admissionCheck.copy(testScope = None))) shouldBe false
      Vector(
        observed("[error] CNCF-ADMISSION-V1 unavailable"),
        observed("[error] CNCF-ADMISSION-V1 empty"),
        observed("no producer observation"),
        observed("[info] CNCF-ADMISSION-V1 empty\n[info] CNCF-ADMISSION-V1 completed"),
        observed("[info] CNCF-ADMISSION-V1 empty\n[error] CNCF-ADMISSION-V1 completed"),
        observed("[error] CNCF-ADMISSION-V1 empty", ProcessExecutionTermination.Exited(1))
      ).foreach { receipt =>
        receipt.sbt.map(_.outcome) should not be Some(Outcome.AdmissionEmpty)
        GoalPhaseNativeValidation.successful(Vector(compile, receipt), selected) shouldBe false
      }
      val mergeChecks = Vector(V.Check("compile", 1, Kind.Compile),
        V.Check("test-admission", 2, Kind.Test, testScope = Some("admission")), V.Check("focused", 3, Kind.TestOnly))
      val local = V.Receipt("index-local", "exited", Some(0), "", "")
      val remote = V.Receipt("index-remote", "exited", Some(0), "", "")
      V.successful(Vector(local, remote, compile, empty), selected = mergeChecks) shouldBe true
      V.successful(Vector(local, remote, empty), selected = mergeChecks.tail) shouldBe false
      V.successful(Vector(local, remote, compile, empty, focused), selected = mergeChecks) shouldBe false
    }
    "retain admitted immutable lint input and reject echoed, missing or crossed provenance" in {
      Given("a selected typed FixCheck result and its actual producer-admitted input")
      val input = SbtLintInput("shared-scala-lint", "1", "{\"rules\":[\"NoOptionGet\"]}")
      val raw = _result(SbtOperation.FixCheck)
      val actual = raw.copy(target = raw.target.copy(lintInput = Some(input)), lintInput = Some(input))
      val receipt = take(V.sbtReceiptC("lint", Kind.FixCheck, actual))
      receipt.sbt.get.lintInput shouldBe Some(input)
      val retained = receipt.asJson.as[V.Receipt].toOption.get
      retained shouldBe receipt
      retained.sbt.get.lintInput shouldBe Some(input)
      When("only a target echo is supplied, or actual provenance crosses the requested input")
      factsC(Kind.FixCheck, actual.copy(lintInput = None)).isSuccess shouldBe false
      factsC(Kind.FixCheck, actual.copy(lintInput = Some(input.copy(revision = "2")))).isSuccess shouldBe false
      factsC(Kind.FixCheck, raw.copy(lintInput = Some(input))).isSuccess shouldBe false
      factsC(Kind.Compile, actual.copy(operation = SbtOperation.Compile)).isSuccess shouldBe false
      Facts(Kind.FixCheck, Outcome.Succeeded, None, None, lintInput = Some(input.copy(configJson = "[]"))).valid shouldBe false
      Facts(Kind.FixCheck, Outcome.Succeeded, None, None, lintInput = Some(input.copy(configJson = "{\"rules\":[],\"rules\":[]}"))).valid shouldBe false
      Then("old receipts remain unchanged and gain no invented input")
      val old = Facts(Kind.FixCheck, Outcome.Succeeded, None, None)
      old.asJson.hcursor.downField("lintInput").succeeded shouldBe false
      old.asJson.as[Facts].toOption.get shouldBe old
      retained.sbt.get.lintInput shouldBe Some(input)
    }
    "retain TestCompile DiscoveryUnavailable as unverified zero exit without broadening other preparatory facts" in {
      Given("a typed discovery request with an actual-shaped zero-exit unavailable observation, used only as a negative fixture")
      val original = _result(SbtOperation.TestCompile)
      val unavailable = original.copy(target = original.target.copy(validationDiscovery = true),
        discovery = Some(SbtValidationDiscovery.Result.Unavailable("negative fixture: missing exports")))
      When("the receipt boundary projects the owning CNCF unavailable result")
      val receipt = take(V.sbtReceiptC("qualification-build", Kind.TestCompile, unavailable))
      Then("the original process survives without a successful product or selected test claim")
      receipt.exitCode shouldBe Some(0)
      receipt.processObservation shouldBe Some(original.processResult)
      receipt.sbt shouldBe Some(Facts(Kind.TestCompile, Outcome.Unverified, None, Some("DiscoveryUnavailable")))
      receipt.asJson.as[V.Receipt] shouldBe Right(receipt)
      V.productSuccessful(receipt, Kind.TestCompile) shouldBe false
      Vector(Kind.Compile, Kind.FixCheck).foreach(kind =>
        Facts(kind, Outcome.Unverified, None, Some("DiscoveryUnavailable")).valid shouldBe false)
      Facts(Kind.TestCompile, Outcome.Unverified, None, Some("MissingSelection")).valid shouldBe false
      Facts(Kind.TestCompile, Outcome.Unverified, Some(Selection(_classes, 2, 3L)), Some("DiscoveryUnavailable")).valid shouldBe false
    }

    "retain only estimate field presence as nonsemantic wire provenance" in {
      Given("historical omitted and explicit-null estimates and a populated valid estimate")
      val fresh = Facts(Kind.TestOnly, Outcome.Incomplete, None, None)
      val absent = fresh.asJson
      val explicit = absent.mapObject(_.add("estimate", Json.Null))
      val estimate = SbtValidationEstimate("changed leaf", "candidate-tree",
        Vector(SbtValidationEstimate.Leaf("fixture.ExampleSpec", "selected", 1000000000L, true)),
        SbtValidationEstimate.Preparation(1000000000L, 0L, 0L, 1000000000L), BigDecimal("1.5"))
      val populated = fresh.copy(estimate = Some(estimate)).asJson
      When("each representation is decoded and copied")
      val decoded = Vector(absent, explicit, populated).map(_.as[Facts].toOption.get)
      Then("the exact representation survives while equivalent business facts retain equality and hash equality")
      decoded.map(_.asJson) shouldBe Vector(absent, explicit, populated)
      decoded.map(_.copy().asJson) shouldBe Vector(absent, explicit, populated)
      decoded(0) shouldBe decoded(1)
      decoded(0).hashCode shouldBe decoded(1).hashCode
      decoded(2).estimate shouldBe Some(estimate)
      decoded.foreach(_.validateC.isSuccess shouldBe true)
      Facts(Kind.Compile, Outcome.Incomplete, None, None, Some(estimate)).validateC.isSuccess shouldBe false
    }
    "preserve B2 mode and batch business facts independently of historical estimate presence" in {
      Given("source-shaped mode and exact batch facts with omitted or explicit-null estimates")
      val mode = Mode("develop", Some("develop"), Some("fixture"), None)
      val selected = SbtValidationMode.Case(SbtScenarioSelection("fixture.ExampleSpec", "selected"), "develop")
      val observation = org.goldenport.cncf.validation.ValidationExecutionModeV1.Observation(
        "fixture.ExampleSpec", "selected", "develop", "fixture")
      val batch = Vector(SbtValidationMode.CaseResult(selected, "passed", Some(observation)))
      val modern = Vector(Facts(Kind.TestOnly, Outcome.Incomplete, None, None, mode = Some(mode)),
        Facts(Kind.TestOnly, Outcome.Succeeded, None, None, batch = Some(batch)))
      When("the merged codec roundtrips both historical estimate representations")
      modern.foreach { facts =>
        val absent = facts.asJson
        val explicit = absent.mapObject(_.add("estimate", Json.Null))
        val restored = Vector(absent, explicit).map(_.as[Facts].toOption.get)
        Then("wire provenance stays exact without dropping mode or batch fields from semantic identity")
        restored.map(_.copy().asJson) shouldBe Vector(absent, explicit)
        restored.foreach { value =>
          value.mode shouldBe facts.mode
          value.batch shouldBe facts.batch
          value.validateC.isSuccess shouldBe true
        }
        restored.head shouldBe restored.last
        restored.head.hashCode shouldBe restored.last.hashCode
      }
      modern.head should not be modern.head.copy(mode = None)
      val other = batch.head.copy(selected = selected.copy(selector = selected.selector.copy(testName = "other")),
        observation = Some(observation.copy(test = "other")))
      modern.last should not be modern.last.copy(batch = Some(Vector(other)))
    }

    "retain confirmed nonexecution for every selected kind without a product result or repair" in {
      Given("actual-shaped typed NotStarted results for Compile, Test and TestOnly with no process captures")
      val kinds = Vector(Kind.Compile -> SbtOperation.Compile, Kind.Test -> SbtOperation.Test,
        Kind.TestOnly -> SbtOperation.TestOnly)
      val results = kinds.map { (kind, operation) =>
        val result = _result(operation, ProcessExecutionTermination.NotStarted)
        kind -> result.copy(processResult = result.processResult.copy(stdout = _capture(""), stderr = _capture(""), elapsedMillis = 0L))
      }
      When("the typed result boundary retains each actual stopped receipt and its canonical wire facts")
      val receipts = results.map { (kind, result) => take(V.sbtReceiptC("selected", kind, result)) }
      Then("not-executed stays distinct from failed or incomplete and cannot pass or allocate a semantic repair")
      receipts.zip(kinds).foreach { (receipt, selected) =>
        receipt.termination shouldBe "not-started"
        receipt.exitCode shouldBe None
        receipt.stdout shouldBe ""
        receipt.stderr shouldBe ""
        receipt.sbt shouldBe Some(Facts(selected._1, Outcome.NotExecuted, None, None))
        receipt.asJson.as[V.Receipt] shouldBe Right(receipt)
        receipt.sbt.get.asJson.hcursor.get[String]("outcome").toOption shouldBe Some("not-executed")
        V.productSuccessful(receipt, selected._1) shouldBe false
        val payload = GoalPhaseNativeValidation.Payload("1", "S1", GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40),
          Vector(GoalPhaseNativeValidation.Check("selected", 1, selected._1)), Vector.empty, None, stopped = Vector(receipt))
        GoalPhaseNativeValidation.repairable(payload) shouldBe false
      }
    }

    "keep launch failure cancellation timeout and unconfirmed termination incomplete for every selected kind" in {
      Given("actual-shaped LaunchFailed, Cancelled, TimedOut and TerminationUnconfirmed typed results for each selected SBT operation")
      val kinds = Vector(Kind.Compile -> SbtOperation.Compile, Kind.Test -> SbtOperation.Test,
        Kind.TestOnly -> SbtOperation.TestOnly)
      When("native receipts project those actual uncertain terminations")
      val receipts = kinds.flatMap { (kind, operation) =>
        Vector(ProcessExecutionTermination.LaunchFailed -> "launch-failed", ProcessExecutionTermination.Cancelled -> "cancelled",
          ProcessExecutionTermination.TimedOut -> "timed-out", ProcessExecutionTermination.TerminationUnconfirmed -> "termination-unconfirmed")
          .map { (termination, expected) => take(V.sbtReceiptC("selected", kind, _result(operation, termination))) -> expected }
      }
      Then("each retains its actual termination and captured text without success or confirmed nonexecution")
      receipts.foreach { (receipt, expected) =>
        receipt.termination shouldBe expected
        receipt.exitCode shouldBe None
        receipt.sbt.get.outcome shouldBe Outcome.Incomplete
        receipt.stdout shouldBe "actual output\r\n日本語\n"
        receipt.stderr shouldBe "actual diagnostic\n"
        V.productSuccessful(receipt, receipt.sbt.get.kind) shouldBe false
      }
    }

    "preserve actual Compile success failure and timeout through the canonical receipt codec" in {
      Given("actual typed Compile results with zero, nonzero and timed-out termination")
      val results = Vector(_result(SbtOperation.Compile), _result(SbtOperation.Compile, ProcessExecutionTermination.Exited(7)),
        _result(SbtOperation.Compile, ProcessExecutionTermination.TimedOut))
      When("the native boundary projects each Compile result and its receipt is encoded and decoded")
      val receipts = results.map(result => take(V.sbtReceiptC("compile", Kind.Compile, result)))
      val restored = receipts.map(_.asJson.as[V.Receipt].toOption.get)
      Then("only successful Compile passes its selected kind and all raw evidence and negative outcomes survive")
      restored shouldBe receipts
      restored.map(V.productSuccessful(_, Kind.Compile)) shouldBe Vector(true, false, false)
      restored.map(_.sbt.get.outcome) shouldBe Vector(Outcome.Succeeded, Outcome.Failed, Outcome.Incomplete)
      restored.map(_.termination) shouldBe Vector("exited", "exited", "timed-out")
      restored.map(_.exitCode) shouldBe Vector(Some(0), Some(7), None)
      restored.foreach { receipt =>
        receipt.sbt.get.kind shouldBe Kind.Compile
        receipt.sbt.get.selection shouldBe None
        receipt.sbt.get.reason shouldBe None
        receipt.stdout shouldBe "actual output\r\n日本語\n"
        receipt.stderr shouldBe "actual diagnostic\n"
        V.productSuccessful(receipt, Kind.Test) shouldBe false
        V.productSuccessful(receipt, Kind.TestOnly) shouldBe false
      }
    }

    "reject every crossed selected operation and legacy Test receipt for Compile" in {
      Given("one actual successful result for each of Compile, Test and verified TestOnly")
      val results = Vector(Kind.Compile -> _result(SbtOperation.Compile), Kind.Test -> _result(SbtOperation.Test),
        Kind.TestOnly -> _result(SbtOperation.TestOnly,
          selection = Some(SbtTestSelectionResult.Verified(_classes, 2, 9L))))
      val raw = take(V.receiptC("selected", _result(SbtOperation.Test).processResult))
      When("each selected kind consumes each actual operation and the canonical product gate consumes its receipt")
      val projected = results.map { case (actualkind, result) =>
        (actualkind, results.map { case (selectedkind, _) =>
          (selectedkind, V.sbtReceiptC("selected", selectedkind, result)) })
      }
      val receipts = results.map { case (actualkind, result) =>
        actualkind -> take(V.sbtReceiptC("selected", actualkind, result))
      }
      Then("only exact operation matches are admitted and no pair or historical absence can cross kinds")
      projected.foreach { case (actualkind, selected) => selected.foreach { case (selectedkind, receipt) =>
        receipt.isSuccess shouldBe (selectedkind == actualkind)
      }}
      receipts.foreach { case (actualkind, receipt) =>
        results.foreach { case (selectedkind, _) =>
          V.productSuccessful(receipt, selectedkind) shouldBe (selectedkind == actualkind)
        }
      }
      V.productSuccessful(raw, Kind.Test) shouldBe true
      V.productSuccessful(raw, Kind.Compile) shouldBe false
    }

    "reject Compile selection and unverified facts before admission or persistence" in {
      Given("Compile results carrying TestOnly selection and constructed Compile facts with selection reason or unverified outcome")
      val selections = Vector(SbtTestSelectionResult.Verified(_classes, 2, 9L),
        SbtTestSelectionResult.Rejected(SbtTestSelectionFailure.MissingSelection))
      val invalid = Vector(Facts(Kind.Compile, Outcome.Unverified, None, Some("MissingSelection")),
        Facts(Kind.Compile, Outcome.Succeeded, Some(Selection(_classes, 2, 9L)), None),
        Facts(Kind.Compile, Outcome.Succeeded, None, Some("MissingSelection")),
        Facts(Kind.Compile, Outcome.Unverified, None, None))
      When("the actual-result boundary and canonical facts decoder consume those contradictory values")
      val receipts = selections.map(selection => V.sbtReceiptC("compile", Kind.Compile,
        _result(SbtOperation.Compile, selection = Some(selection))))
      val decoded = invalid.map(_.asJson.as[Facts])
      Then("Compile admits neither actual selected-test metadata nor persisted selection reason or unverified facts")
      receipts.foreach(_.isSuccess shouldBe false)
      invalid.foreach(_.validateC.isSuccess shouldBe false)
      decoded.foreach(_.isLeft shouldBe true)
    }

    "preserve Test success failure and incomplete output meaning" in {
      Given("actual Test results with zero, nonzero and timed-out termination")
      val results = Vector(_result(SbtOperation.Test), _result(SbtOperation.Test, ProcessExecutionTermination.Exited(7)),
        _result(SbtOperation.Test, ProcessExecutionTermination.TimedOut))
      When("the native receipt consumes the typed result and its exact raw capture")
      val receipts = results.map(result => take(V.sbtReceiptC("test", Kind.Test, result)))
      Then("only the zero Test passes and raw text and exit semantics survive")
      receipts.map(V.productSuccessful(_)) shouldBe Vector(true, false, false)
      receipts.map(_.sbt.get.outcome) shouldBe Vector(Outcome.Succeeded, Outcome.Failed, Outcome.Incomplete)
      receipts.foreach { receipt =>
        receipt.stdout shouldBe "actual output\r\n日本語\n"
        receipt.stderr shouldBe "actual diagnostic\n"
        receipt.sbt.get.selection shouldBe None
        receipt.sbt.get.reason shouldBe None
      }
      receipts.map(_.exitCode) shouldBe Vector(Some(0), Some(7), None)
    }

    "require verified nonzero exact TestOnly selection facts for success" in {
      Given("a zero TestOnly result whose CNCF selection names two completed suites and nine actual tests")
      val result = _result(SbtOperation.TestOnly, selection = Some(SbtTestSelectionResult.Verified(_classes, 2, 9L)))
      When("the actual result is converted and roundtripped through the canonical receipt codec")
      val receipt = take(V.sbtReceiptC("focused", Kind.TestOnly, result))
      val restored = receipt.asJson.as[V.Receipt].toOption.get
      Then("the selected kind, exact counts and classes pass only the matching product gate")
      restored shouldBe receipt
      restored.sbt shouldBe Some(Facts(Kind.TestOnly, Outcome.Succeeded, Some(Selection(_classes, 2, 9L)), None))
      V.productSuccessful(restored, Kind.TestOnly) shouldBe true
      V.productSuccessful(restored, Kind.Test) shouldBe false
      restored.stdout shouldBe "actual output\r\n日本語\n"
      restored.stderr shouldBe "actual diagnostic\n"
    }

    "retain raw zero with absent or any rejected selection as durable negative facts" in {
      Given("zero TestOnly results with absent selection and every actual CNCF selection refusal reason")
      val selections = Vector(None) ++ SbtTestSelectionFailure.values.toVector.map(reason => Some(SbtTestSelectionResult.Rejected(reason)))
      When("native receipts preserve these actual results without interpreting stdout again")
      val receipts = selections.map(selection => take(V.sbtReceiptC("focused", Kind.TestOnly,
        _result(SbtOperation.TestOnly, selection = selection))))
      Then("all raw exits stay zero while rejected selection remains unverified and cannot pass")
      receipts.foreach { receipt =>
        receipt.exitCode shouldBe Some(0)
        receipt.sbt.get.outcome shouldBe Outcome.Unverified
        receipt.sbt.get.selection shouldBe None
        V.productSuccessful(receipt, Kind.TestOnly) shouldBe false
        receipt.asJson.as[V.Receipt] shouldBe Right(receipt)
      }
      receipts.map(_.sbt.get.reason.get) shouldBe Vector("MissingSelection") ++ SbtTestSelectionFailure.values.toVector.map(_.toString)
    }

    "refuse zero-exit failure without the producer's confirmed TestOnly selection reason" in {
      Given("a complete zero-exit observation and invented failure facts without a confirmed selected-test reason")
      val process = _result(SbtOperation.TestOnly).processResult
      val invalid = Vector(
        Facts(Kind.TestOnly, Outcome.Failed, None, None),
        Facts(Kind.TestOnly, Outcome.Failed, None, Some("InvalidReport")),
        Facts(Kind.TestOnly, Outcome.Failed, None, Some("ModeObservationMismatch")),
        Facts(Kind.Compile, Outcome.Failed, None, Some("FailedTests")),
        Facts(Kind.Test, Outcome.Failed, None, Some("FailedTests")))
      When("the retained receipt checks actual process termination against typed facts")
      val admitted = invalid.map(WorkflowSbtCapture.valid(process, _))
      Then("exit zero alone cannot certify a formal failure and compile or Test cannot borrow TestOnly evidence")
      admitted shouldBe Vector.fill(invalid.size)(false)
    }

    "refuse TestOnly success after failure timeout cancellation or output limit" in {
      Given("actual TestOnly negative and incomplete process terminations")
      val terminations = Vector(ProcessExecutionTermination.Exited(1), ProcessExecutionTermination.TimedOut,
        ProcessExecutionTermination.Cancelled, ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout))
      When("bounded captures with the actual output-limit truncation are retained as typed negative receipts")
      val receipts = terminations.map { termination =>
        val result = _result(SbtOperation.TestOnly, termination)
        val observed = if (termination == ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout))
          result.copy(processResult = result.processResult.copy(stdout = result.processResult.stdout.copy(truncated = true)))
        else result
        take(V.sbtReceiptC("focused", Kind.TestOnly, observed))
      }
      Then("none passes and failed or incomplete facts carry no positive selection or reason")
      receipts.map(_.sbt.get.outcome) shouldBe Vector(Outcome.Failed, Outcome.Incomplete, Outcome.Incomplete, Outcome.Incomplete)
      receipts.foreach { receipt =>
        V.productSuccessful(receipt, Kind.TestOnly) shouldBe false
        receipt.sbt.get.selection shouldBe None
        receipt.sbt.get.reason shouldBe None
      }
    }

    "reject incompatible operation malformed selections and incomplete captures before admission" in {
      Given("mismatched operations and invalid constructed actual selection facts")
      val invalid = Vector(SbtTestSelectionResult.Verified(_classes, 1, 9L),
        SbtTestSelectionResult.Verified(_classes, 2, 0L), SbtTestSelectionResult.Verified(Vector("not-a-class"), 1, 1L),
        SbtTestSelectionResult.Verified(Vector("a.Same", "b.Same"), 2, 1L),
        SbtTestSelectionResult.Verified(Vector.fill(17)("a.Spec"), 17, 1L),
        SbtTestSelectionResult.Verified(Vector("a." + "S" * 255), 1, 1L))
      val result = _result(SbtOperation.TestOnly)
      When("the typed native boundary consumes the actual operation and complete capture")
      val malformed = invalid.map(selection => V.sbtReceiptC("focused", Kind.TestOnly, result.copy(testSelection = Some(selection))))
      Then("no malformed fact, incompatible operation, null kind or incomplete raw capture is admitted")
      malformed.foreach(_.isSuccess shouldBe false)
      V.sbtReceiptC("focused", Kind.Test, result).isSuccess shouldBe false
      V.sbtReceiptC("focused", Kind.TestOnly, _result(SbtOperation.Compile)).isSuccess shouldBe false
      V.sbtReceiptC("focused", null, result).isSuccess shouldBe false
      V.sbtReceiptC("focused", Kind.TestOnly, result.copy(processResult = result.processResult.copy(
        stdout = result.processResult.stdout.copy(truncated = true)))).isSuccess shouldBe false
    }

    "validate constructed and persisted facts and never promote a raw receipt to TestOnly" in {
      Given("raw historical Test receipt and contradictory constructed typed facts")
      val raw = take(V.receiptC("focused", _result(SbtOperation.TestOnly).processResult))
      val invalid = Vector(Facts(Kind.TestOnly, Outcome.Succeeded, None, None),
        Facts(Kind.Test, Outcome.Unverified, None, Some("unknown")),
        Facts(Kind.TestOnly, Outcome.Unverified, None, Some("unknown")),
        Facts(Kind.TestOnly, Outcome.Failed, Some(Selection(_classes, 2, 1L)), None))
      When("the pure product gate and canonical facts decoder consume those values")
      val accepted = invalid.map(facts => V.productSuccessful(raw.copy(sbt = Some(facts)), Kind.TestOnly))
      val valid = Facts(Kind.TestOnly, Outcome.Succeeded, Some(Selection(_classes, 2, 1L)), None).asJson
      val unverified = Facts(Kind.Test, Outcome.Unverified, None, Some("MissingSelection"))
      Then("a typed unverified Test is retained without becoming a successful product")
      unverified.validateC.isSuccess shouldBe true
      unverified.asJson.as[Facts] shouldBe Right(unverified)
      V.productSuccessful(raw.copy(sbt = Some(unverified))) shouldBe false
      Then("raw Test compatibility stays explicit and invalid constructed or numeric facts fail")
      V.productSuccessful(raw) shouldBe true
      V.productSuccessful(raw, Kind.TestOnly) shouldBe false
      accepted shouldBe Vector.fill(invalid.size)(false)
      invalid.foreach { facts =>
        facts.validateC.isSuccess shouldBe false
        facts.asJson.as[Facts].isLeft shouldBe true
      }
      valid.as[Facts] shouldBe Right(Facts(Kind.TestOnly, Outcome.Succeeded, Some(Selection(_classes, 2, 1L)), None))
      Vector(Json.fromLong(-1), Json.fromString("1"), Json.fromBigDecimal(BigDecimal("9223372036854775808")),
        Json.fromBoolean(true), Json.Null, Json.fromBigDecimal(BigDecimal("1.5"))).foreach { number =>
        valid.mapObject(_.add("selection", valid.hcursor.downField("selection").focus.get.mapObject(
          _.add("testsRun", number)))).as[Facts].isLeft shouldBe true
      }
      Vector(Json.fromInt(-1), Json.fromString("2"), Json.fromLong(2147483648L),
        Json.fromBoolean(true), Json.Null, Json.fromBigDecimal(BigDecimal("1.5"))).foreach { number =>
        valid.mapObject(_.add("selection", valid.hcursor.downField("selection").focus.get.mapObject(
          _.add("completedSuites", number)))).as[Facts].isLeft shouldBe true
      }
    }
  }
}
