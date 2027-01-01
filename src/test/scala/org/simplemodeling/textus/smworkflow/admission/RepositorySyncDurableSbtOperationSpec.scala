package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.Base64
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.protocol.{Property, Request}
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

final class RepositorySyncDurableSbtOperationSpec extends AnyWordSpec with ThreeWorkflowManagedRepositoryFixture {
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit =
    if (scenario == "Diverged" && !Files.exists(root.resolve("repository/build.sbt")))
      TypedSbtHostPlanFixture.build(root, successful = false)
    else super._prepare_sbt_build_(root, scenario)

  "RepositorySync durable SBT validation" should {
    "expose the exact failed merge validation before review without executing it again" in {
      val parent = Files.createDirectories(Path.of("target/sm-workflow/work/durable-repository-sync").toAbsolutePath)
      val root = Files.createTempDirectory(parent, "merge-output-").toRealPath()
      val candidate = ThreeWorkflowNormalHostFixture.definition(root).repository.input
      val selection = _repository_selection_(candidate, "merge-output-selection", "merge-output-start")
      _with_runtime_(root, "Diverged") { (owner, component, actor, prepare) =>
        prepare(call => call.setupC(_setup_commands_(root, "Diverged").size).flatMap(_ =>
          _prepare_input_(call, candidate, selection, root, merged = true)))
        val started = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = "RepositorySyncService", operation = "startRepositorySync",
          properties = NativeWorkflowOperationInputFixture.repository(candidate)), actor))
        val session = read_control_value[V.RepositorySyncStartResult](started).sessionId
        val advance = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = "RepositorySyncService", operation = "advanceRepositorySync",
          properties = NativeWorkflowOperationInputFixture.advance(session)), actor))
        val result = read_control_value[V.RepositorySyncAdvanceResult](advance)
        val ref = result.retainedMaterials.find(_.fieldName == "validation").get.reference
        ref.materialKind shouldBe "native-payload"
        val marker = root.resolve("sbt-executions.txt")
        val launched = Files.readString(marker)
        launched.linesIterator.size shouldBe 1
        val range = V.WorkflowRetainedCaptureRange("test", "stdout", 0L, 16384, None)
        val read = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = WorkflowRetainedWork.serviceName, operation = WorkflowRetainedSnapshot.readOperation,
          properties = List(Property("input", ref.toRecord(), None), Property("outputRange", range.toRecord(), None))), actor))
        val material = read_control_value[V.WorkflowRetainedSnapshotReadResult](read).material
        new String(Base64.getDecoder.decode(material.getString("contentBase64").get), UTF_8) should include("actual product input differs")
        Files.readString(marker) shouldBe launched
      }
    }

    "collect a clean-integration result after losing acknowledgement without starting another SBT process" in {
      val parent = Files.createDirectories(Path.of("target/sm-workflow/work/durable-repository-sync").toAbsolutePath)
      val root = Files.createTempDirectory(parent, "local-ahead-").toRealPath()
      val candidate = ThreeWorkflowNormalHostFixture.definition(root).repository.input
      val selection = _repository_selection_(candidate, "durable-repository-selection", "durable-repository-start")
      val interrupt: String => Consequence[Unit] = point =>
        if (point == "merge-check-executed:test") Consequence.stateConflict("Fixture interrupts after terminal storage")
        else Consequence.unit
      var session = ""
      var original = Option.empty[WorkflowSbtCompletion.Intent]
      def markers = Files.readString(root.resolve("sbt-executions.txt"))

      _with_runtime_(root, "LocalAhead", nativeAcknowledgement = Some(interrupt)) { (owner, component, actor, prepare) =>
        prepare(call => call.setupC(_setup_commands_(root, "LocalAhead").size).flatMap(_ =>
          _prepare_input_(call, candidate, selection, root, merged = false)))
        val start = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = "RepositorySyncService", operation = "startRepositorySync",
          properties = NativeWorkflowOperationInputFixture.repository(candidate)), actor))
        session = read_value[V.RepositorySyncStartResult](start).sessionId
        val stopped = owner.executeOperationResponseInContext(Request.of(component = component.name,
          service = "RepositorySyncService", operation = "advanceRepositorySync",
          properties = NativeWorkflowOperationInputFixture.advance(session)), actor)
        stopped.isSuccess shouldBe false
        prepare { call => for {
          intent <- call.validationC(candidate, InstanceIdentity(session), root, "validation-intent-1")
          missing <- call.nativeStageC(candidate, InstanceIdentity(session), root, "validation-result-1")
          _ = original = intent.sbtIntent
          _ = original should not be empty
          _ = missing shouldBe None
        } yield () }
        markers.linesIterator.size shouldBe 1
      }
      val launched = markers
      _with_runtime_(root, "LocalAhead") { (owner, component, actor, prepare) =>
        def advance = read_value[V.RepositorySyncAdvanceResult](take(owner.executeOperationResponseInContext(Request.of(
          component = component.name, service = "RepositorySyncService", operation = "advanceRepositorySync",
          properties = NativeWorkflowOperationInputFixture.advance(session)), actor)))
        advance.kind shouldBe "Terminal"
        prepare { call => for {
          state <- call.validationC(candidate, InstanceIdentity(session), root)
          receipt = state.receipts.last
          _ = receipt.managedSbt.map(_.intent) shouldBe original
          _ = receipt.stdout shouldBe empty
          _ = receipt.processObservation shouldBe None
          output <- WorkflowSbtCompletion.diagnosticsC(call.core, receipt.managedSbt.get, 16384)
          _ = _assert_product_check_(root, output._1)
        } yield () }
        advance.kind shouldBe "Terminal"
        markers shouldBe launched
      }
    }
  }
}
