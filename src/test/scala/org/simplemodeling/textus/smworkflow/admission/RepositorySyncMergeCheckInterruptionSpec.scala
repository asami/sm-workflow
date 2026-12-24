package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.LocalProcessExecutionDriver
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.protocol.{Property, Request}
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

/** A runtime stop during a real pending-merge check, with a real SBT process.
  * @since   Dec. 22, 2026
  * @version Dec. 22, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class RepositorySyncMergeCheckInterruptionSpec extends AnyWordSpec with GivenWhenThen
    with ThreeWorkflowManagedRepositoryFixture {
  override protected def distinct_reopen_ids: Boolean = true
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit =
    if (!Files.exists(root.resolve("repository/build.sbt"))) {
      super._prepare_sbt_build_(root, scenario)
      val check = root.resolve("repository/src/test/scala/ProductCheck.scala")
      Files.writeString(check, Files.readString(check).replace("    println(\"PRODUCT_CHECK_PASSED\")",
        """    java.nio.file.Files.write(root.getParent.resolve("cancel-ready.txt"), "ready".getBytes("UTF-8"))
          |    Thread.sleep(60000L)
          |    println("PRODUCT_CHECK_PASSED")""".stripMargin))
    }

  "A pending merge check" should {
    "save its interruption in the stopped runtime and never replay it" in {
      Given("docs/spec/repository-sync-native-merge-validation.md: a diverged repository whose selected Test waits")
      val work = Files.createDirectories(Path.of("target/sm-workflow/work/merge-check-interruption").toAbsolutePath)
      val root = Files.createTempDirectory(work, "episode-")
      val input = ThreeWorkflowNormalHostFixture.definition(root).repository.input
      val selection = _repository_selection_(input, "selected-repository", "direct-repository-start")
      var id = ""
      var interrupted = Option.empty[InstanceRecord]
      for (session <- Vector("stop", "reopen")) _with_runtime_(root, "Diverged") { (owner, component, actor, prepare) =>
        def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
          Request.of(component = component.name, service = "RepositorySyncService", operation = operation,
            properties = properties), actor)
        def _advance_(): V.RepositorySyncAdvanceResult = read_value[V.RepositorySyncAdvanceResult](
          take(_call_("advanceRepositorySync", NativeWorkflowOperationInputFixture.advance(id))))
        def _current_(): InstanceRecord = {
          var state = Option.empty[InstanceRecord]
          prepare(call => call.currentC(InstanceIdentity(id)).map(value => { state = Some(value); () }))
          state.get
        }
        def _runs_(): Int = Files.readString(root.resolve("sbt-executions.txt")).linesIterator.size
        if (session == "stop") {
          prepare(call => call.setupC(_setup_commands_(root, "Diverged").size, Some(root))
            .flatMap(_ => _prepare_input_(call, input, selection, root, merged = true)))
          id = read_value[V.RepositorySyncStartResult](take(_call_("startRepositorySync",
            NativeWorkflowOperationInputFixture.repository(input)))).sessionId
          val driver = actor.scope.processExecutionDriverOption.get match {
            case local: LocalProcessExecutionDriver => local
            case other => fail("Normal fixture requires its actual local process driver: " + other.safeIdentity)
          }
          val stopped = new java.util.concurrent.atomic.AtomicReference[Option[Consequence[Unit]]](None)
          val finished = new java.util.concurrent.atomic.AtomicBoolean(false)
          val stopper = new Thread(() => {
            while (!finished.get && !Files.exists(root.resolve("cancel-ready.txt"))) Thread.sleep(25L)
            if (!finished.get) stopped.set(Some(driver.requestStopC()))
          }, "test-owned-merge-check-stop")
          stopper.setDaemon(true)
          stopper.start()
          When("the runtime stops while the real Test is running")
          val waiting = try _advance_() finally { finished.set(true); stopper.join(5000L) }
          Then("that same Advance saves the interrupted check and returns Wait")
          stopped.get.map(_.isSuccess) shouldBe Some(true)
          driver.terminationConfirmed shouldBe true
          waiting.kind shouldBe "Wait"
          val state = _current_()
          state.history.toVector.last.causation.value should endWith(":validation-result-2")
          state.lifecycle shouldBe Lifecycle.Active
          _runs_() shouldBe 1
          interrupted = Some(state)
        } else {
          When("a fresh runtime advances the same Session")
          val waiting = _advance_()
          Then("the saved interruption stays unsuccessful without a replay")
          waiting.kind shouldBe "Wait"
          _current_().history shouldBe interrupted.get.history
          _runs_() shouldBe 1
        }
      }
    }
  }
}
