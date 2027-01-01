package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.processexecution.{ProcessCompletionContextCodec, SbtOperation, SbtTestScope, StoredProcessExecutionId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import SplitPhaseExplicitPartitionFixture.take

final class WorkflowSbtCompletionSpec extends AnyWordSpec with Matchers {
  import WorkflowSbtCompletion.{Context, Intent}

  private val id = "619786cb-62bd-478f-af40-b25fe87b3e11"
  private val workspace = "full-workspace"
  private val caller = Json.obj(
    "session" -> "session".asJson, "step" -> "step-1".asJson, "sourceRevision" -> "16".asJson,
    "candidateHead" -> ("1" * 40).asJson, "candidateTree" -> ("2" * 40).asJson,
    "check" -> "test".asJson, "attempt" -> 0.asJson, "operation" -> "Test".asJson, "workspace" -> workspace.asJson)
  private val target = Json.obj(
    "workspace" -> workspace.asJson, "testScope" -> "Full".asJson,
    "validationDiscovery" -> Json.False, "compilerEvidenceRequested" -> Json.False, "validationBatch" -> Json.arr(),
    "scopedInput" -> Json.arr("org.simplemodeling.textus.SmWorkflow".asJson, workspace.asJson, "source-workspace".asJson,
      "source".asJson, "selected".asJson, "src/main/scala".asJson, Json.Null))
  private val previous = Json.obj("executionId" -> id.asJson, "ownerContext" -> caller, "target" -> target)

  "The durable SBT workflow boundary" should {
    "keep the exact suite selection in the managed target across a reload" in {
      val original = previous.as[Intent].fold(error => fail(error.toString), identity)
      val suites = WorkflowSbtValidation.TestOnlySuites(Vector("org.example.FirstSpec", "org.example.SecondSpec"))
      val typed = original.copy(operation = SbtOperation.TestOnly,
        target = original.target.copy(testOnlySuites = Some(suites), compilerEvidenceRequested = true))
      typed.asJson.as[Intent] shouldBe Right(typed)
      typed.target.sbt.suiteClasses shouldBe Some(suites.classes)
      typed.target.sbt.compilerEvidenceRequested shouldBe true
      val evidenceTarget = original.target.copy(compilerEvidenceRequested = true)
      original.copy(target = evidenceTarget).asJson.as[Intent].isRight shouldBe true
      val admission = original.copy(target = evidenceTarget.copy(testScope = SbtTestScope.Admission))
      admission.asJson.as[Intent] shouldBe Right(admission)
      admission.target.sbt.testScope shouldBe SbtTestScope.Admission
      admission.target.sbt.compilerEvidenceRequested shouldBe true
      original.copy(operation = SbtOperation.FixCheck, target = evidenceTarget).asJson.as[Intent].isLeft shouldBe true
      typed.target.identity.suiteClasses shouldBe Some(suites.classes)
      typed.copy(operation = SbtOperation.Test).asJson.as[Intent].isLeft shouldBe true
    }
    "read the stored UUID intent and prior caller record into the same typed identities" in {
      val intent = previous.as[Intent].fold(error => fail(error.toString), identity)
      intent.executionId shouldBe take(StoredProcessExecutionId.parseC(id))
      intent.executionId shouldBe a[StoredProcessExecutionId.LegacyUuid]
      intent.operation shouldBe SbtOperation.Test
      intent.target.workspace.value shouldBe workspace
      intent.target.scopedInput.get.input.value shouldBe "src/main/scala"
      val codec = summon[ProcessCompletionContextCodec[Context]]
      val oldContext = caller.asObject.get.add("annotation", "irrelevant legacy metadata".asJson)
      take(codec.decodeLegacy(oldContext)) shouldBe intent.ownerContext
      take(codec.decode(take(codec.encode(intent.ownerContext)))) shouldBe intent.ownerContext
      intent.asJson.as[Intent] shouldBe Right(intent)
    }

    "disambiguate repeated managed checks only within their admitted candidate and Step" in {
      import WorkflowValidationOutput.{Scope, Selector, Subject, Selected}
      val intent = previous.as[Intent].toOption.get
      val retry = intent.copy(executionId = take(StoredProcessExecutionId.parseC("619786cb-62bd-478f-af40-b25fe87b3e12")),
        ownerContext = intent.ownerContext.copy(attempt = 1))
      val failed = WorkflowSbtValidation.Facts(WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Outcome.Failed, None, None)
      def _receipt_(value: Intent) = RepositorySyncNativeMergeValidation.managedSbtReceipt("test", failed,
        WorkflowSbtCompletion.Reference(value, "fixture", 123L, 0L, true, true, 1L, "exited", Some(1)))
      val original = _receipt_(intent)
      val second = _receipt_(retry)
      val subject = Subject("session", "2" * 40, Some("1" * 40), Scope.Snapshot(Some("step-1"), 20))
      WorkflowValidationOutput.selectC(subject, Vector(original, second), Selector("test")).isSuccess shouldBe false
      take(WorkflowValidationOutput.selectC(subject, Vector(original, second), Selector("test", Some(retry.executionId)))) shouldBe
        Selected.Managed(second.managedSbt.get)
      take(WorkflowValidationOutput.selectC(subject, Vector(second, second), Selector("test"))) shouldBe
        Selected.Managed(second.managedSbt.get)
      for (foreign <- Vector(subject.copy(session = "foreign"), subject.copy(tree = "3" * 40),
        subject.copy(head = Some("4" * 40)), subject.copy(scope = Scope.Snapshot(Some("foreign-step"), 20)),
        subject.copy(scope = Scope.Snapshot(Some("step-1"), 16)))) {
        WorkflowValidationOutput.selectC(foreign, Vector(second), Selector("test", Some(retry.executionId))).isSuccess shouldBe false
      }
    }

    "reject a historical intent with a different operation, workspace or check scope" in {
      val otherOperation = caller.mapObject(_.add("operation", "Compile".asJson))
      previous.mapObject(_.add("ownerContext", otherOperation)).as[Intent].isLeft shouldBe true
      val otherWorkspace = caller.mapObject(_.add("workspace", "other".asJson))
      previous.mapObject(_.add("ownerContext", otherWorkspace)).as[Intent].isLeft shouldBe true
      val otherScope = target.mapObject(_.add("testScope", "Admission".asJson))
      previous.mapObject(_.add("target", otherScope)).as[Intent].isLeft shouldBe true
    }
  }
}
