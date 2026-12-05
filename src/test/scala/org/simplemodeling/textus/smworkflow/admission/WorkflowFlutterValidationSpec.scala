/**
 * @since   Dec.  5, 2026
 * @version Dec.  5, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.decode
import io.circe.syntax.*
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceRelativePath}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowValidation.*

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowFlutterValidationSpec extends AnyWordSpec with Matchers {
  "Flutter validation" should {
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
