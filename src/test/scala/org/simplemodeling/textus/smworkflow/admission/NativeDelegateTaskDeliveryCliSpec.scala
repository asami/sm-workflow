package org.simplemodeling.textus.smworkflow.admission

import io.circe.syntax.*
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.RecordPresentable
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import NativeWorkflowCliFixture as F
import SplitPhaseExplicitPartitionFixture.take
import StandaloneFixExecution as S
import S.given
import WorkflowSbtValidation as T
import RepositorySyncNativeMergeValidation as R
import scala.jdk.CollectionConverters.*

/** Public CLI transport with specification-owned return data.
  * @since   Nov.  7, 2026
  * @version Nov. 18, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeDelegateTaskDeliveryCliSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with org.simplemodeling.textus.smworkflow.testing.DevelopFixtureValidation {
  private def json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)

  "Public delegate delivery Resource intake" should {
    "retain a complete large typed producer return under the ordinary finite Resource policy" in {
      Given("an isolated CLI host and specification-owned requester selection")
      val scenario = F.fresh("delegate-large-return", bootstrapSelectedInput = false,
        sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable), sbtDiagnosticBytes = 1500000)
      val root = scenario.root
      DelegateTaskRequesterRoutingFixture.selectCurrentAssembly(root)
      val installed = sys.props.get("smworkflow.spec.installedCommand")
        .orElse(sys.env.get("SM_WORKFLOW_SPEC_INSTALLED_COMMAND")).map(Path.of(_))
      val repo = Path.of(sys.props("user.dir")).toAbsolutePath
      var sequence = 0
      def call(service: String, operation: String, args: Vector[String]): F.Result = installed.fold {
        val argv = Vector(repo.resolve("bin/launcher").toString, "--classpath-file",
          repo.resolve("target/cncf.d/runtime-classpath.txt").toString, "--main-class",
          "org.goldenport.cncf.CncfMain", "--", "--force-exit", "--component-dev-dir", repo.toString,
          s"--textus.assembly.descriptor=${root.resolve(".textus/assembly.yaml")}", "command",
          s"org.simplemodeling.textus.SmWorkflow.$service.$operation") ++ args ++ Vector("--json")
        val out = root.resolve(s"delivery-$sequence.json")
        val err = root.resolve(s"delivery-$sequence.err")
        sequence += 1
        val process = new ProcessBuilder(argv.asJava).directory(root.toFile)
          .redirectOutput(out.toFile).redirectError(err.toFile).start()
        process.getOutputStream.close()
        val invocation = F.Invocation(argv, process.pid(), out, err)
        try {
          withClue(s"stdout=$out; stderr=$err; pid=${invocation.pid}") { process.waitFor(240, TimeUnit.SECONDS) shouldBe true }
          F.Result(process.exitValue(), invocation)
        } finally if (process.isAlive) process.destroyForcibly()
      }(executable => scenario.callInstalled(executable, service, operation,
        args ++ DelegateTaskRequesterRoutingFixture.isolatedReceiptHome(root),
        assemblyDescriptor = Some(root.resolve(".textus/assembly.yaml"))))
      // The ordinary control omits retained state/work. Read those exact
      // public owners before inspecting delivery, never Advance to fill them.
      extension (output: F.Result)
        def delegateView: V.DelegateTaskView = DelegateTaskRequesterRoutingFixture.installedView(output, call)
      val base = DelegateTaskRequesterRoutingFixture.assignedRequest("large-resource-fixture")
      val request = base.copy(reviewRequired = false, scalaLint = "off", checks = cats.data.NonEmptyVector.of("compile", "test-only"),
        delegation = base.delegation.copy(publicationTarget = None, artifactCoordinates = Vector.empty,
          permittedOperations = cats.data.NonEmptyVector.fromVectorUnsafe(base.delegation.permittedOperations.toVector.filterNot(_ == "publishLocal"))))
      val file = root.resolve("request.json")
      Files.writeString(file, json(request))
      val prepare = V.WorkflowDelegateTaskStartPreparationInput(file.toUri.toASCIIString,
        "selection", "participant", "ExplicitHuman", "key", "entity:smworkflow.cli.goal_selection")
      val prepared = call("NativeWorkflowPreparationService", "prepareDelegateTaskStart", Vector("--input", json(prepare)))
      withClue(prepared.boundedDiagnostic) { prepared.exitCode shouldBe 0 }
      val importer = scenario.resolvePreparedImport(prepared, reference =>
        call("NativeWorkflowPreparationService", "readPreparedImport", Vector("--input", reference.noSpaces)))
      val preparedStdout = importer.invocation.stdout
      require(preparedStdout.isAbsolute && preparedStdout.normalize == preparedStdout &&
        preparedStdout.startsWith(root) && Files.isRegularFile(preparedStdout),
        "Prepared stdout must be the actual host-owned file")
      val config = root.resolve(".textus/config.json")
      val current = io.circe.parser.parse(Files.readString(config))
        .fold(error => throw new AssertionError(error.message), identity)
      require(current.isObject, "Host configuration must be an object")
      Files.writeString(config, current.mapObject(_.add("textus.import.data.file",
        io.circe.Json.fromString(preparedStdout.toString))).noSpaces)
      val started = call("DelegateTaskService", "startDelegateTask", Vector("--input", json(request),
        "--selectionId", "selection", "--participant", "participant", "--idempotencyKey", "key"))
        .delegateView
      call("DelegateTaskService", "advanceDelegateTask", Vector("--sessionId", started.sessionId)).delegateView
      val destination = "SPECIFICATION-OWNED-destination-session"
      def observation(event: String, result: Option[org.goldenport.record.Record]) = V.DelegateTaskObservationInput(
        started.sessionId, event, V.WorkflowArtifactReference("SPECIFICATION-OWNED-" + event, "1"), Some(destination),
        result, None, "SPECIFICATION-OWNED transport observation", None)
      val dispatch = observation("dispatch-observed", None)
      val dispatchFile = root.resolve("dispatch-observation.json")
      Files.writeString(dispatchFile, json(dispatch))
      val dispatched = call("DelegateTaskDeliveryService", "observeDelegateTaskDelivery",
        Vector("--inputResource", dispatchFile.toUri.toASCIIString)).delegateView
      val guidance = dispatched.controlSummary.get.getRecord("delivery_receipt").get
      guidance.getString("event") shouldBe Some("completion-received")
      guidance.getBoolean("preferred") shouldBe Some(true)
      // Transport ambiguity and a crossed destination refuse before observation
      // effects. Exact recollection keeps the original Session and counters.
      call("DelegateTaskDeliveryService", "observeDelegateTaskDelivery",
        Vector("--input", json(dispatch), "--inputResource", dispatchFile.toUri.toASCIIString)).exitCode should not be 0
      val crossedFile = root.resolve("crossed-dispatch.json")
      Files.writeString(crossedFile, json(dispatch.copy(destinationSessionId = Some("crossed-destination"))))
      call("DelegateTaskDeliveryService", "observeDelegateTaskDelivery",
        Vector("--inputResource", crossedFile.toUri.toASCIIString)).exitCode should not be 0
      val recollected = call("DelegateTaskDeliveryService", "observeDelegateTaskDelivery",
        Vector("--inputResource", dispatchFile.toUri.toASCIIString)).delegateView
      DelegateTaskRequesterRoutingFixture.state(recollected) shouldBe DelegateTaskRequesterRoutingFixture.state(dispatched)
      val requester = take(DelegateTask.inputC(request))
      val producerInput = requester.copy(delegation = requester.delegation.map(_.copy(role = "destination")),
        ownedPaths = requester.ownedPaths :+ "src/extra.scala", sourceReferences = requester.sourceReferences :+ ContextReference("specification-correction", "1"))
      val checks = Vector(GoalPhaseNativeValidation.Check(requester.checks(0), 1, T.Kind.Compile),
        GoalPhaseNativeValidation.Check(requester.checks(1), 2, T.Kind.TestOnly))
      val bytes = Vector.fill(1600000)('x'.toByte)
      val out = ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      val empty = ProcessExecutionCapture(Vector.empty, 0L, false)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), out, empty, Vector.empty, 1L, "specification-check")
      val receipts = checks.map { check =>
        val facts = T.Facts(check.kind, T.Outcome.Succeeded,
          Option.when(check.kind == T.Kind.TestOnly)(T.Selection(Vector("example.FixtureSpec"), 1, 1L)), None)
        R.Receipt(check.identity, "exited", Some(0), "", "", Some(facts), Some(process))
      }
      val head = "a" * 40
      val tree = "b" * 40
      val producer = take(S.startC(producerInput, "participant", checks)).copy(stage = "ReturnReady",
        candidate = Some(S.Candidate(head, tree, Vector.empty, "")), receipts = receipts,
        conditionReport = producerInput.conditions.map(id => S.Condition(id, true, "SPECIFICATION-OWNED acceptance")),
        commit = Some(S.Commit(head, "c" * 40, tree)), delivery = Some(DelegateTask.Delivery(destinationSessionId = Some(destination))))
      val input = observation("result-received", Some(GoalPhaseNativeMetadata.record(producer.asJson)))
      val resource = root.resolve("large-observation.json")
      val text = json(input)
      Files.writeString(resource, text)
      text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length should be > 2000000
      When("the normal public operation reads the full observation DTO through its authorized Resource")
      val delivered = call("DelegateTaskDeliveryService", "observeDelegateTaskDelivery",
        Vector("--inputResource", resource.toUri.toASCIIString))
      val result = delivered.delegateView
      val received = DelegateTaskRequesterRoutingFixture.state(result)
      Then("the requester retains the complete captured bytes and corrected inventory without claiming adoption")
      received.stage shouldBe "ResultReceived"
      val returned = received.delivery.flatMap(_.returned)
        .getOrElse(fail("Missing actual retained delegate return; " + delivered.boundedDiagnostic))
      val retained = take(DelegateTask.returnedC(requester, returned))
      retained.input shouldBe producerInput
      val observations = retained.receipts.map(receipt => receipt.processObservation.getOrElse(
        fail("Missing retained process observation for " + receipt.identity + "; " + delivered.boundedDiagnostic)))
      observations.map(_.stdout.content) shouldBe Vector(bytes, bytes)
      observations.map(_.stdout.byteCount) shouldBe Vector(bytes.size.toLong, bytes.size.toLong)
    }
  }
}
