package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.processexecution.{ProcessCompletionContextCodec, SbtOperation, StoredProcessExecutionId}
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
      val typed = original.copy(operation = SbtOperation.TestOnly, target = original.target.copy(testOnlySuites = Some(suites)))
      typed.asJson.as[Intent] shouldBe Right(typed)
      typed.target.sbt.suiteClasses shouldBe Some(suites.classes)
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
