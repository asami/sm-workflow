package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.protocol.Request
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

final class RepositorySyncDurableSbtOperationSpec extends AnyWordSpec with ThreeWorkflowManagedRepositoryFixture {
  "RepositorySync durable SBT validation" should {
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
