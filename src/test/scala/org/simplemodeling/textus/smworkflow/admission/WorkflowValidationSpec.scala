/**
 * @since   Dec.  4, 2026
 * @version Dec. 15, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.decode
import io.circe.syntax.*
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowValidation.*

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowValidationSpec extends AnyWordSpec with Matchers {
  "A common validation attempt" should {
    "retain optional compiler facts without enrichment and reject a crossed candidate" in {
      val candidate = WorkflowDevelopmentController.Candidate("head", "tree")
      val observed = CompilerEvidenceInput(candidate, "build-target", Vector("first line\nsecond line"),
        Vector("source-reference"))
      val provider = new CompilerEvidenceProvider {
        def evidenceC(value: WorkflowDevelopmentController.Candidate) =
          org.goldenport.Consequence.success(Some(observed))
      }
      compilerEvidenceC(candidate, None).toOption shouldBe Some(None)
      compilerEvidenceC(candidate, Some(provider)).toOption shouldBe Some(Some(observed))
      compilerEvidenceC(candidate.copy(tree = "other"), Some(provider)).isSuccess shouldBe false
      val unavailable = new CompilerEvidenceProvider {
        def evidenceC(value: WorkflowDevelopmentController.Candidate) =
          org.goldenport.Consequence.success(Option.empty[CompilerEvidenceInput])
      }
      compilerEvidenceC(candidate, Some(unavailable)).toOption shouldBe Some(None)
    }
    "return the original command failure without replacing its conclusion" in {
      val failure = org.goldenport.Consequence.failure[Unit]("native driver failed")
      val original = failure match {
        case org.goldenport.Consequence.Failure(conclusion) => conclusion
        case _ => fail("fixture must be a failure")
      }
      WorkflowManagedProcessExecution.validationExecutionError[Unit](original) match {
        case org.goldenport.Consequence.Failure(actual) => (actual eq original) shouldBe true
        case _ => fail("execution failure must remain a failure")
      }
    }
    "retain termination independently of verdict and preserve unknown coverage and tool evidence" in {
      val request = Request("tests", Purpose.Test, Selection(SelectionKind.Selected, Vector("suite")),
        "registered", "workspace", Some("project-env"), None, None, "nonempty")
      val attempt = Attempt(request, Process(ProcessState.Exited, Some(0)), Verdict.Unverified,
        Evidence(Vector("diagnostic"), Vector.empty, Vector("capture"),
          Some(Coverage(None, Some(0L), None, Some(false))), "sbt", Json.obj("native" -> Json.True)))
      decode[Attempt](attempt.asJson.noSpaces) shouldBe Right(attempt)
      attempt.verdict shouldBe Verdict.Unverified
      attempt.evidence.coverage.get.skipped shouldBe None
    }
    "retain a declaration and reject unknown enum values" in {
      val declaration = Declaration("test", Vector("**/*.py"), "python", "project", Some("venv"),
        Vector("tests"), "nonempty")
      decode[Declaration](declaration.asJson.noSpaces) shouldBe Right(declaration)
      decode[Verdict]("\"invented\"").isLeft shouldBe true
    }
    "require complete observed coverage and selected-test evidence for new test checks" in {
      // Given a successful process and a requested selection
      val process = Process(ProcessState.Exited, Some(0))
      val selection = Selection(SelectionKind.Selected, Vector("suite"))
      val observed = Coverage(Some(3), Some(3), Some(1), Some(true))
      // When the observed facts are assessed
      testVerdict(process, true, selection, Some(observed), false) shouldBe Verdict.Passed
      // Then missing, conflicting, empty and unverified facts do not pass implicitly
      testVerdict(process, true, selection, None, false) shouldBe Verdict.Unverified
      testVerdict(process, true, selection, Some(observed.copy(discovered = None)), false) shouldBe Verdict.Unverified
      testVerdict(process, true, selection, Some(observed.copy(skipped = Some(4))), false) shouldBe Verdict.Unverified
      testVerdict(process, true, selection, Some(observed.copy(selectionVerified = Some(false))), false) shouldBe Verdict.Unverified
      testVerdict(process, true, selection, Some(Coverage(Some(0), Some(0), Some(0), Some(true))), false) shouldBe Verdict.Empty
      testVerdict(process, true, selection, Some(Coverage(Some(2), Some(2), Some(2), Some(true))), false) shouldBe Verdict.Empty
      testVerdict(process, true, selection, Some(Coverage(Some(0), Some(0), Some(0), Some(true))), true) shouldBe Verdict.Passed
      testVerdict(process, false, selection, Some(observed), false) shouldBe Verdict.Incomplete
      testVerdict(Process(ProcessState.Unconfirmed, None), true, selection, Some(observed), false) shouldBe Verdict.Incomplete
      testVerdict(Process(ProcessState.Exited, Some(1)), true, selection, Some(observed), false) shouldBe Verdict.Failed
    }
    "retain only counts actually reported by a complete unittest summary" in {
      val all = Selection(SelectionKind.All, Vector.empty)
      val selected = Selection(SelectionKind.Selected, Vector("tests.Example"))
      val summary = "...s\n----------------------------------------------------------------------\nRan 4 tests in 0.012s\n\nOK (skipped=1)\n"
      unittestCoverage(summary, all) shouldBe Some(Coverage(None, Some(4), Some(1), None))
      unittestCoverage(summary, selected) shouldBe Some(Coverage(None, Some(4), Some(1), Some(false)))
      testVerdict(Process(ProcessState.Exited, Some(0)), true, all, unittestCoverage(summary, all), false) shouldBe Verdict.Unverified
      unittestCoverage("Ran 1 test in 0.001s\nOK (skipped=2)\n", all) shouldBe None
      unittestCoverage("Ran 1 test in 0.001s\nFAILED (failures=1)\n", all) shouldBe None
      unittestCoverage("Ran 1 test in 0.001s\nRan 1 test in 0.001s\nOK\n", all) shouldBe None
      pytestCoverage("================ 2 passed, 1 skipped in 0.02s ================\n", all) shouldBe
        Some(Coverage(None, Some(3), Some(1), None))
      pytestCoverage("================ 0 passed, 2 skipped in 0.02s ================\n", all).get.executed shouldBe Some(2)
      pytestCoverage("================ 1 failed, 2 passed in 0.02s ================\n", all) shouldBe None
    }
    "roundtrip an attributable fixed native check without treating it as SBT" in {
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.cncf.workspace.WorkspaceId
      def capture(text: String): ProcessExecutionCapture = {
        val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      }
      val request = Request("python-tests", Purpose.Test, Selection(SelectionKind.All, Vector.empty),
        "python-unittest", "project", None, None, None, "nonempty")
      val raw = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), capture(""),
        capture("Ran 2 tests in 0.001s\nOK\n"), Vector.empty, 1L, "python-unittest")
      val target = ValidationCheckTarget(WorkspaceId.parseC("project").toOption.get,
        ValidationCheckId.parseC("python-tests").toOption.get)
      val result = ValidationCheckExecutionResult(target, ValidationCheckOperation.Run, raw, ValidationCheckPurpose.Behavior)
      val observed = nativeObservationC(request, result).toOption.get
      observed.attempt.verdict shouldBe Verdict.Unverified
      decode[NativeObservation](observed.asJson.noSpaces) shouldBe Right(observed)
      decode[NativeObservation](observed.asJson.mapObject(_.add("extra", Json.True)).noSpaces).isLeft shouldBe true
      val receipt = RepositorySyncNativeMergeValidation.nativeReceipt("python-tests", observed)
      decode[RepositorySyncNativeMergeValidation.Receipt](receipt.asJson.noSpaces) shouldBe Right(receipt)
      val subject = WorkflowValidationOutput.Subject("session", "2" * 40, Some("1" * 40),
        WorkflowValidationOutput.Scope.Snapshot(None, 9L))
      val selection = WorkflowValidationOutput.Selector("python-tests")
      val output = WorkflowValidationOutput.selectC(subject, Vector(receipt), selection).toOption.get
      val bytes = WorkflowValidationOutput.rangeC(null, output, ProcessExecutionStream.Stderr, 4L, 2).toOption.get
      bytes.bytes shouldBe "2 ".getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      for (unavailable <- Vector(raw.copy(termination = ProcessExecutionTermination.TerminationUnconfirmed),
        raw.copy(stdout = raw.stdout.copy(truncated = true)))) {
        WorkflowValidationOutput.rangeC(null, WorkflowValidationOutput.Selected.Inline(unavailable),
          ProcessExecutionStream.Stderr, 0L, 2).isSuccess shouldBe false
      }
      val selected = RepositorySyncNativeMergeValidation.Check("python-tests", 1,
        workspace = Some("project"), native = Some(request))
      decode[RepositorySyncNativeMergeValidation.Check](selected.asJson.noSpaces) shouldBe Right(selected)
      selected.sbtKind shouldBe None
      selected.asJson.hcursor.downField("kind").focus shouldBe None
      RepositorySyncNativeMergeValidation.productTargetC(selected).isSuccess shouldBe false
      val sbtCheck = RepositorySyncNativeMergeValidation.Check("sbt-test", 2)
      sbtCheck.sbtKind shouldBe Some(WorkflowSbtValidation.Kind.Test)
      decode[RepositorySyncNativeMergeValidation.Check](sbtCheck.asJson.noSpaces) shouldBe Right(sbtCheck)
      RepositorySyncNativeMergeValidation.productSuccessful(receipt, selected) shouldBe false
      RepositorySyncNativeMergeValidation.receiptMatches(receipt, selected.copy(identity = "other")) shouldBe false
      nativeObservationC(request.copy(binding = "other"), result).isSuccess shouldBe false
      nativeObservationC(request.copy(workspace = "other"), result).isSuccess shouldBe false
      val complete = nativeObservationC(request.copy(successPolicy = "unittest-complete"), result).toOption.get
      complete.attempt.verdict shouldBe Verdict.Passed
      val goalCheck = GoalPhaseNativeValidation.Check("python-tests", 1,
        managedWorkspace = Some("project"), native = Some(complete.request))
      val goalReceipt = RepositorySyncNativeMergeValidation.nativeReceipt("python-tests", complete)
      goalCheck.sbtKind shouldBe None
      goalCheck.wireKind shouldBe "native"
      decode[GoalPhaseNativeValidation.Check](goalCheck.asJson.noSpaces) shouldBe Right(goalCheck)
      WorkflowRepairAssessment.purposeMixedChecksC("off", Vector(goalCheck), Vector(goalReceipt)).isSuccess shouldBe true
      WorkflowRepairAssessment.purposeMixedChecksC("required", Vector(goalCheck), Vector(goalReceipt)).isSuccess shouldBe false
      WorkflowRepairAssessment.purposeMixedChecksC("off", Vector(goalCheck), Vector(receipt)).isSuccess shouldBe false
      WorkflowRepairAssessment.checksC("code", "off", Vector(goalCheck), Vector(goalReceipt)).isSuccess shouldBe true
      complete.attempt.evidence.coverage.get.discovered shouldBe None
      val empty = result.copy(processResult = raw.copy(stderr = capture("Ran 0 tests in 0.001s\nOK\n")))
      nativeObservationC(request.copy(successPolicy = "unittest-complete"), empty).toOption.get.attempt.verdict shouldBe Verdict.Unverified
      val pytestBinding = Json.obj("fixedArguments" -> Vector("-m", "pytest").asJson,
        "target" -> "project".asJson, "checkIdentity" -> "python-tests".asJson, "identity" -> "python-pytest".asJson,
        "purpose" -> "behavior".asJson, "executable" -> "/project/.venv/bin/python3".asJson)
      val environment = pytestBinding.mapObject(_.add("environment", Json.obj(
        "SM_WORKFLOW_PYTHON_ENVIRONMENT" -> "project-venv".asJson, "VIRTUAL_ENV" -> "/project/.venv".asJson)))
      pythonEnvironmentValid(Some("project-venv"), environment) shouldBe true
      pythonEnvironmentValid(Some("other"), environment) shouldBe false
      val pytestRequest = request.copy(binding = "python-pytest", successPolicy = "pytest-complete-v2", fixedBinding = Some(pytestBinding))
      val missingRaw = raw.copy(termination = ProcessExecutionTermination.Exited(1), safeProgramIdentity = "python-pytest",
        stdout = capture(""), stderr = capture("/project/.venv/bin/python3: No module named pytest\n"))
      val missing = nativeObservationC(pytestRequest, result.copy(processResult = missingRaw)).toOption.get
      missing.attempt.verdict shouldBe Verdict.NotExecuted
      WorkflowValidation.prerequisiteConclusion(missing).nonEmpty shouldBe true
      val retainedError = RepositorySyncNativeProgressStore.ValidationExecutionError("python-tests", "intent:1",
        "prerequisite-unavailable", Json.obj("reason" -> "pytest missing".asJson), Some(missing.asJson))
      RepositorySyncNativeProgressStore.validExecutionError(retainedError, Some(pytestRequest)) shouldBe true
      decode[RepositorySyncNativeProgressStore.ValidationExecutionError](retainedError.asJson.noSpaces) shouldBe Right(retainedError)
      val retainedPayload = RepositorySyncNativeProgressStore.Payload("IntegrationValidationChecking", "/project",
        RepositorySyncValidationContinuationFixture.observed, validationExecutionError = Some(retainedError))
      val retainedWire = RepositorySyncNativeProgressStore.codec.encode(retainedPayload)
      RepositorySyncNativeProgressStore.codec.decode(retainedWire) shouldBe Right(retainedPayload)
      RepositorySyncNativeMergeValidation.mayRunCheck(retainedPayload, 1, merge = false) shouldBe false
      RepositorySyncNativeProgressStore.validExecutionError(retainedError.copy(observation = None), Some(pytestRequest)) shouldBe false
      RepositorySyncNativeProgressStore.validExecutionError(retainedError, Some(pytestRequest.copy(workspace = "other"))) shouldBe false
      val falsified = missing.asJson.mapObject(_.add("attempt", missing.attempt.asJson.mapObject(_.add("verdict", "Passed".asJson))))
      RepositorySyncNativeProgressStore.validExecutionError(retainedError.copy(observation = Some(falsified)), Some(pytestRequest)) shouldBe false
      val nativeCheck = RepositorySyncNativeMergeValidation.Check("python-tests", 1, workspace = Some("project"), native = Some(pytestRequest))
      val missingReceipt = RepositorySyncNativeMergeValidation.nativeReceipt("python-tests", missing)
      RepositorySyncPurposeRuntime.checkResultStage(missingReceipt) shouldBe "PurposeMaterialized"
      RepositorySyncFormalFailureContinuation.completeFailure(missingReceipt, nativeCheck) shouldBe false
      missing.attempt.evidence.toolFacts.hcursor.get[String]("unavailablePrerequisite") shouldBe Right("pytest-module")
      decode[NativeObservation](missing.asJson.noSpaces) shouldBe Right(missing)
      val ordinaryFailure = missingRaw.copy(stderr = capture("FAILED tests/test_behavior.py::test_bad\n"))
      val failed = nativeObservationC(pytestRequest, result.copy(processResult = ordinaryFailure)).toOption.get
      failed.attempt.verdict shouldBe Verdict.Failed
      WorkflowValidation.prerequisiteConclusion(failed) shouldBe None
      val failedReceipt = RepositorySyncNativeMergeValidation.nativeReceipt("python-tests", failed)
      RepositorySyncPurposeRuntime.checkResultStage(failedReceipt) shouldBe "PurposeRepairRequired"
      RepositorySyncFormalFailureContinuation.completeFailure(failedReceipt, nativeCheck) shouldBe true
      val wrongPython = missingRaw.copy(stderr = capture("/usr/bin/python3: No module named pytest\n"))
      val ambiguous = nativeObservationC(pytestRequest, result.copy(processResult = wrongPython)).toOption.get
      ambiguous.attempt.verdict shouldBe Verdict.Unverified
      WorkflowValidation.prerequisiteConclusion(ambiguous) shouldBe None
      RepositorySyncNativeProgressStore.validExecutionError(retainedError.copy(observation = Some(ambiguous.asJson)), Some(pytestRequest)) shouldBe false
      nativeObservationC(pytestRequest.copy(successPolicy = "pytest-complete"), result.copy(processResult = missingRaw)).toOption.get
        .attempt.verdict shouldBe Verdict.Failed
    }
    "retain exact native termination and read historical collapsed observations" in {
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.cncf.workspace.WorkspaceId
      // Given native checks with identical captured evidence but distinct terminal states
      val capture = ProcessExecutionCapture(Vector.empty, 0L, false)
      val target = ValidationCheckTarget(WorkspaceId.parseC("project").toOption.get,
        ValidationCheckId.parseC("check").toOption.get)
      val states = Vector(
        (ProcessExecutionTermination.LaunchFailed, ProcessState.LaunchFailed),
        (ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout), ProcessState.OutputLimitExceeded),
        (ProcessExecutionTermination.ArtifactLimitExceeded, ProcessState.ArtifactLimitExceeded),
        (ProcessExecutionTermination.TerminationUnconfirmed, ProcessState.Unconfirmed))
      for {
        (termination, state) <- states
        (purpose, nativePurpose) <- Vector((Purpose.Test, ValidationCheckPurpose.Behavior),
          (Purpose.Compile, ValidationCheckPurpose.Compilation))
      } {
        val request = Request("check", purpose, Selection(SelectionKind.All, Vector.empty),
          "registered", "project", None, None, None, "exit-zero")
        val raw = ProcessExecutionResult(termination, capture, capture, Vector.empty, 1L, "registered")
        val result = ValidationCheckExecutionResult(target, ValidationCheckOperation.Run, raw, nativePurpose)
        // When the native result is assessed and serialized
        val observed = nativeObservationC(request, result).toOption.get
        // Then the exact state, native process and purpose-specific verdict survive readback
        observed.attempt.process shouldBe Process(state, None)
        observed.attempt.verdict shouldBe (if (state == ProcessState.LaunchFailed)
          Verdict.NotExecuted else Verdict.Incomplete)
        decode[NativeObservation](observed.asJson.noSpaces) shouldBe Right(observed)
        if (state != ProcessState.Unconfirmed) {
          val historical = observed.copy(attempt = observed.attempt.copy(
            process = Process(ProcessState.Unconfirmed, None), verdict = Verdict.Incomplete))
          decode[NativeObservation](historical.asJson.noSpaces) shouldBe Right(historical)
          val forged = historical.copy(attempt = historical.attempt.copy(verdict = Verdict.Passed))
          decode[NativeObservation](forged.asJson.noSpaces).isLeft shouldBe true
        }
      }
    }
    "verify actual selected Python cases without inventing a discovery count" in {
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.cncf.workspace.WorkspaceId
      def capture(text: String) = {
        val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      }
      def run(binding: String, policy: String, targets: Vector[String], args: Vector[String], output: String,
        truncated: Boolean = false) = {
        val request = Request("python-tests", Purpose.Test, Selection(SelectionKind.Selected, targets),
          binding, "project", None, None, None, policy,
          Some(Json.obj("fixedArguments" -> args.asJson, "target" -> "project".asJson,
            "checkIdentity" -> "python-tests".asJson, "identity" -> binding.asJson,
            "purpose" -> "behavior".asJson, "executable" -> "/project/.venv/bin/python3".asJson)))
        val raw0 = ProcessExecutionResult(ProcessExecutionTermination.Exited(0),
          capture(if (binding == "python-pytest") output else ""),
          capture(if (binding == "python-unittest") output else ""), Vector.empty, 1L, binding)
        val raw = if (truncated && binding == "python-unittest") raw0.copy(stderr = raw0.stderr.copy(truncated = true))
          else if (truncated) raw0.copy(stdout = raw0.stdout.copy(truncated = true)) else raw0
        val target = ValidationCheckTarget(WorkspaceId.parseC("project").toOption.get,
          ValidationCheckId.parseC("python-tests").toOption.get)
        nativeObservationC(request, ValidationCheckExecutionResult(target, ValidationCheckOperation.Run, raw,
          ValidationCheckPurpose.Behavior)).toOption.get
      }
      val tests = Vector("example.Case.test_first", "example.Case.test_second")
      val unittest = "test_first (example.Case.test_first) ... ok\ntest_second (example.Case.test_second) ... ok\nRan 2 tests in 0.01s\nOK\n"
      val args = Vector("-m", "unittest", "-v") ++ tests
      val actual = run("python-unittest", "unittest-selected-v1", tests, args, unittest)
      actual.attempt.verdict shouldBe Verdict.Passed
      actual.attempt.evidence.coverage shouldBe Some(Coverage(None, Some(2), Some(0), Some(true)))
      actual.attempt.evidence.toolFacts.hcursor.get[Vector[String]]("observedSelectedCases") shouldBe Right(tests)
      decode[NativeObservation](actual.asJson.noSpaces) shouldBe Right(actual)
      run("python-unittest", "unittest-selected-v1", tests, args, unittest.replace("test_second", "test_other"))
        .attempt.verdict shouldBe Verdict.Unverified
      run("python-unittest", "unittest-selected-v1", tests, args,
        unittest.replace("test_second (example.Case.test_second)", "test_second (example.Case.test_other)"))
        .attempt.verdict shouldBe Verdict.Unverified
      run("python-unittest", "unittest-selected-v1", tests, args.dropRight(1), unittest).attempt.verdict shouldBe Verdict.Unverified
      run("python-unittest", "unittest-selected-v1", tests, args, "Ran 0 tests in 0.01s\nOK\n").attempt.verdict shouldBe Verdict.Unverified
      run("python-unittest", "unittest-selected-v1", tests, args, unittest, truncated = true).attempt.verdict shouldBe Verdict.Incomplete
      val pytestCases = Vector("tests/test_math.py::test_add", "tests/test_math.py::test_sub")
      val pytestArgs = Vector("-m", "pytest", "-v") ++ pytestCases
      val pytest = "tests/test_math.py::test_add PASSED [ 50%]\ntests/test_math.py::test_sub PASSED [100%]\n=== 2 passed in 0.02s ===\n"
      val actualPytest = run("python-pytest", "pytest-selected-v1", pytestCases, pytestArgs, pytest)
      actualPytest.attempt.verdict shouldBe Verdict.Passed
      actualPytest.attempt.evidence.coverage.get.discovered shouldBe None
      val param = Vector("tests/test_math.py::test_add[one]")
      val paramArgs = Vector("-m", "pytest", "-v") ++ param
      val paramOutput = "tests/test_math.py::test_add[one] PASSED [100%]\n=== 1 passed in 0.02s ===\n"
      run("python-pytest", "pytest-selected-v1", param, paramArgs, paramOutput).attempt.verdict shouldBe Verdict.Passed
      run("python-pytest", "pytest-selected-v1", param, paramArgs, paramOutput.replace("[one]", "[two]"))
        .attempt.verdict shouldBe Verdict.Unverified
      run("python-pytest", "pytest-selected-v1", pytestCases, pytestArgs,
        "=== 2 passed in 0.02s ===\n").attempt.verdict shouldBe Verdict.Unverified
      run("python-pytest", "pytest-selected-v1", pytestCases, pytestArgs,
        "=== 0 passed, 2 skipped in 0.02s ===\n").attempt.verdict shouldBe Verdict.Unverified
    }
  }
}
