/**
 * @since   Dec. 21, 2026
 * @version Dec. 23, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{SbtDurableExecutionAttempt, SbtOperation}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.{NativeDelegateTaskStartInput, NativeStandaloneFixStartInput}
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

final class BoundedWorkDurableSbtOperationSpec extends AnyWordSpec with ThreeWorkflowManagedRepositoryFixture {
  override def run(testName: Option[String], args: org.scalatest.Args): org.scalatest.Status =
    if (sys.env.get("SM_WORKFLOW_SPEC_DELEGATE_RECOVERY_ONLY").contains("true") && testName.isEmpty) {
      val selected = testNames.filter(_.contains("DelegateTask Advance"))
      require(selected.size == 1, "Select the DelegateTask completion recovery case")
      super.run(selected.headOption, args)
    } else super.run(testName, args)

  "Bounded workflow managed validation" should {
    for ((delegate, label) <- Vector(false -> "Standalone Fix", true -> "DelegateTask")) {
      s"recover an actual sealed FULL Test through ordinary ${label} Advance" in {
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/durable-bounded").toAbsolutePath)
        val root = Files.createTempDirectory(parent, if (delegate) "delegate-" else "standalone-").toRealPath()
        val kind = WorkflowSbtValidation.Kind.Test
        val ownedPath = if (delegate) "docs" else "src"
        val checks = Vector(GoalPhaseNativeValidation.Check("test", 1, kind))
        val original = ThreeWorkflowNormalHostFixture.definition(root)
        val host = original.copy(goal = original.goal.copy(candidatePaths = Vector(ownedPath),
          stepValidation = original.goal.stepValidation.copy(checks = checks)))
        val authority = NonEmptyVector.one(V.WorkflowArtifactReference("fixture-authority", "1"))
        val standalone = V.StandaloneFixInput("sm-workflow", "durable-bounded-request", "Qualify the retained candidate",
          NonEmptyVector.one(ownedPath), NonEmptyVector.one("test"), NonEmptyVector.one("behavior"),
          authority, false, "validation", "off", 10, None)
        val destination = V.DelegateTaskInput("sm-workflow", "durable-bounded-request", "Qualify the retained candidate",
          NonEmptyVector.one(ownedPath), NonEmptyVector.one("test"), NonEmptyVector.one("behavior"), authority, true, "documentation", "off", 10,
          "direct-instruction", Vector.empty, V.DelegateTaskContract("SPEC-requester", "SPEC-destination", "SPEC-requester",
            "SPEC-component", "destination", "documentation", NonEmptyVector.of("dispatch", "implement", "validate", "review",
              "commit", "return", "adopt"), Vector.empty, authority, None, Vector.empty, "SPEC-only", None, None, None),
          Vector("behavior"), None)
        val parameters = BoundedWorkExecutionAdmissionFixture.parameters
        val bounded = if (delegate) DelegateTaskNativeRun else StandaloneFixNativeRun
        val service = if (delegate) "DelegateTaskService" else "StandaloneFixService"
        val start = if (delegate) "startDelegateTask" else "startStandaloneFix"
        val advance = if (delegate) "advanceDelegateTask" else "advanceStandaloneFix"
        val source = Map("input" -> "selected.json", "selection-id" -> "bounded-selection",
          "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> "bounded-start",
          "selection-collection" -> "entity:smworkflow.cli.goal_selection")
        val selection = if (delegate)
          take(NativeDelegateTaskStartInput.prepareC(source, _ => destination.toRecord().toJsonStringC))
        else take(NativeStandaloneFixStartInput.prepareC(source, _ => standalone.toRecord().toJsonStringC))
        val settings = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
          "sm-workflow", root.resolve("repository").toString, "main", Vector(ownedPath), checks,
          None, None, None, None, None)
        var session = ""
        var revision = 0L
        var retained = Option.empty[WorkflowSbtCompletion.Intent]

        _with_runtime_(root, "Equal", Some(host), parameters) { (owner, component, actor, prepare) =>
          prepare { call => call.setupC(_setup_commands_(root, "Equal").size).flatMap { _ =>
            val row = selection.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
            call.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
          } }
          val input = if (delegate) destination.toRecord() else standalone.toRecord()
          val started = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
            service = service, operation = start, properties = List(Property("input", input, None),
              Property("selectionId", "bounded-selection", None), Property("participant", "participant", None),
              Property("idempotencyKey", "bounded-start", None))), actor))
          session = if (delegate) read_value[V.DelegateTaskView](started).sessionId
            else read_value[V.StandaloneFixView](started).sessionId

          // Model the loss of the caller acknowledgement just after CNCF sealed
          // the actual selected run. The fixture owns this local native checkpoint.
          prepare { call => for {
            definition <- if (delegate) DelegateTaskRuntimeCatalog.loadC() else StandaloneFixRuntimeCatalog.loadC()
            store <- bounded.storageC(settings, definition, call.core)
            instances <- store.bindInstancesC()(using call.core.executionContext)
            current <- instances.loadC(InstanceIdentity(session))(using call.core.executionContext)
              .flatMap(_.map(Consequence.success).getOrElse(Consequence.stateConflict("Fixture Start is absent")))
            payload <- bounded.loadPayloadC(store, session, current.revision.value, call.core)
            observed <- call.observeC()
            tree <- RepositorySyncManagedGitObservation.indexTreeC(call.core)
            candidate = StandaloneFixExecution.Candidate(observed.head, tree, Vector.empty, "")
            state <- StandaloneFixExecution.intentC(payload.state.copy(stage = "Validate", candidate = Some(candidate)))
            context <- WorkflowSbtCompletion.Context.createC(current.identity, None, current.revision.value.toString,
              StandaloneFixExecution.snapshot(candidate), checks.head.identity, 0)
            target <- WorkflowManagedProcessExecution.managedValidationTargetC(call.core, 1, kind, None)
            intent <- WorkflowSbtCompletion.Intent.freshC(call.core, context, target, SbtOperation.Test)
            saved <- bounded.saveC(settings, store, current,
              payload.copy(state = state, validationSbtIntent = Some(intent)), call.core)
            result <- WorkflowManagedProcessExecution.launchSbtCompletionC(call.core, intent, None)
            _ <- result match {
              case SbtDurableExecutionAttempt.Observed(actual) =>
                WorkflowSbtCompletion.observedC(intent, actual).map(o => o.get.completion.termination.toString shouldBe "Exited(0)")
              case _ => Consequence.stateConflict("Fixture has no actual FULL Test result")
            }
            _ = revision = saved.revision.value
            _ = retained = Some(intent)
          } yield () }
        }

        val marker = root.resolve("sbt-executions.txt")
        val launched = Files.readString(marker)
        launched.linesIterator.size shouldBe 1
        _with_runtime_(root, "Equal", Some(host), parameters) { (owner, component, actor, prepare) =>
          def resume = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
            service = service, operation = advance, properties = List(Property("sessionId", session, None))), actor))
          resume
          prepare { call => for {
            definition <- if (delegate) DelegateTaskRuntimeCatalog.loadC() else StandaloneFixRuntimeCatalog.loadC()
            store <- bounded.storageC(settings, definition, call.core)
            payload <- bounded.loadPayloadC(store, session, revision + 1, call.core)
            receipt = payload.state.receipts.head
            _ = receipt.managedSbt.map(_.intent) shouldBe retained
            _ = receipt.processObservation shouldBe None
            _ = receipt.stdout shouldBe empty
            _ = payload.validationSbtIntent shouldBe None
            output <- WorkflowSbtCompletion.diagnosticsC(call.core, receipt.managedSbt.get, 16384)
            _ = _assert_product_check_(root, output._1)
          } yield () }
          resume
          Files.readString(marker) shouldBe launched
        }
      }
    }
  }
}
