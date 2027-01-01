package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.{Json, JsonObject, parser}
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.{Record, RecordPresentable}
import org.scalatest.{DoNotDiscover, GivenWhenThen}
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

/** Public packaged-host transport with specification-owned return data.
  * @since   Nov.  7, 2026
  *  version Nov. 18, 2026
  * @version Dec. 28, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeDelegateTaskDeliveryCliSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with PackagedDelegateChatFixture with org.simplemodeling.textus.smworkflow.testing.DevelopFixtureValidation {
  private def json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)

  "Public delegate delivery Resource intake" should {
    "retain a complete large typed producer return under the ordinary finite Resource policy" in {
      Given("an isolated requesting chat on the packaged candidate and a finite 16 MiB Resource policy")
      val scenario = requestingChat()
      val root = scenario.root
      updateConfiguration(scenario)(_.add("textus.resource.read.max-bytes", "16777216".asJson))
      def call(service: String, operation: String, args: Vector[String]): F.Result =
        scenario.callService(service, operation, args)
      // The ordinary control omits retained state/work. Read those exact
      // public owners before inspecting delivery, never Advance to fill them.
      extension (output: F.Result) {
        def delegateView: V.DelegateTaskView = {
          withClue(output.boundedDiagnostic) { output.exitCode shouldBe 0 }
          val control = output.businessBounded[V.DelegateTaskView]
          val work = control.retainedWork.map { reference =>
            val selected = call(WorkflowRetainedWork.serviceName, WorkflowRetainedWork.readOperation,
              Vector("--input", json(reference)))
            withClue(selected.boundedDiagnostic) { selected.exitCode shouldBe 0 }
            val retained = selected.businessBounded[V.WorkflowRetainedWorkReadResult]
            retained.availability shouldBe "available"
            retained.reference shouldBe reference
            retained.response
          }.getOrElse(control.toRecord())
          val complete = control.retainedMaterials.foldLeft(work) { (prior, field) =>
            val selected = call(WorkflowRetainedWork.serviceName, WorkflowRetainedSnapshot.readOperation,
              Vector("--input", json(field.reference)))
            withClue(selected.boundedDiagnostic) { selected.exitCode shouldBe 0 }
            val retained = selected.businessBounded[V.WorkflowRetainedSnapshotReadResult]
            retained.availability shouldBe "available"
            retained.reference shouldBe field.reference
            val overlay = control.controlSummary.flatMap(_.getRecord(field.fieldName))
              .getOrElse(org.goldenport.record.Record.empty)
            val material = org.goldenport.record.Record.createFull(retained.material.fields
              .filterNot(value => overlay.getAny(value.key).nonEmpty).map(value => value.key -> value.value.single)) ++ overlay
            org.goldenport.record.Record.createFull(prior.fields.filterNot(_.key == field.fieldName)
              .map(value => value.key -> value.value.single)) ++ org.goldenport.record.Record.data(field.fieldName -> material)
          }
          val view = V.DelegateTaskView.createC(complete).toOption.getOrElse(
            fail("Cannot decode retained delegate detail; " + output.boundedDiagnostic))
          withClue("Missing retained delegate state; " + output.boundedDiagnostic) { view.state.nonEmpty shouldBe true }
          view
        }
      }
      val base = chatRequest("large-resource-fixture")
      val request = base.copy(reviewRequired = false, scalaLint = "off",
        delegation = base.delegation.copy(publicationTarget = None, artifactCoordinates = Vector.empty,
          permittedOperations = cats.data.NonEmptyVector.fromVectorUnsafe(base.delegation.permittedOperations.toVector.filterNot(_ == "publishLocal"))))
      val file = root.resolve("request.json")
      Files.writeString(file, json(request))
      val prepare = V.WorkflowDelegateTaskStartPreparationInput(file.toUri.toASCIIString,
        "selection", "participant", "ExplicitHuman", "key", "entity:smworkflow.cli.goal_selection", None)
      val prepared = call("NativeWorkflowPreparationService", "prepareDelegateTaskStart", Vector("--input", json(prepare)))
      withClue(prepared.boundedDiagnostic) { prepared.exitCode shouldBe 0 }
      scenario.selectPreparedImport(prepared)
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

/** Isolated chats on the packaged candidate, shared by the public delegate specifications. */
private[admission] trait PackagedDelegateChatFixture extends ThreeWorkflowManagedRepositoryFixture {
  protected val chatIssuer = "normal-development-host"
  protected val requesterComponent = "org.example.RequestingChatFixture"
  private val _instructions = "Return the actual checks, commit and publication to the requesting chat"

  protected def chatConfiguration(scenario: F.Scenario): Path = scenario.root.resolve(".textus/config.json")
  protected def updateConfiguration(scenario: F.Scenario)(change: JsonObject => JsonObject): Unit = {
    val file = chatConfiguration(scenario)
    Files.writeString(file, parser.parse(Files.readString(file)).toOption.get.mapObject(change).noSpaces)
    ()
  }

  /** One ordinary packaged host. */
  protected def ordinaryChat(): F.Scenario = {
    val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
    val command = F.candidateCommand(car)
    val scenario = NativeCommonDelegateTaskFixture.fresh(None)
    val assembly = scenario.root.resolve(".textus/assembly.yaml")
    val descriptor = Files.readString(assembly)
    Files.writeString(assembly, descriptor.replaceFirst("subsystem: \\S+", "subsystem: " + chatIssuer))
    scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2))))
    scenario.selectOfflineAiRuntime(isolateHome = true)
    updateConfiguration(scenario)(_.add("textus.ai.profile", "codex-cli".asJson)
      .add("textus.ai.bounded-task.openai", Json.False).add("textus.ai.bounded-task.local-ollama", Json.False))
    scenario
  }

  /** The requesting chat owns another project. Its publication names its own Component. */
  protected def requestingChat(): F.Scenario = {
    val scenario = ordinaryChat()
    val repository = Path.of(scenario.host.target.root)
    val build = repository.resolve("build.sbt")
    Files.writeString(build, Files.readString(build).replace("common-delegate-fixture", "requesting-chat-fixture"))
    take(_run_setup_command_(Vector("-C", repository.toString, "add", "--", "build.sbt")))
    take(_run_setup_command_(Vector("-C", repository.toString, "-c", "user.name=Fixture",
      "-c", "user.email=fixture@example.invalid", "commit", "-m", "Configure the requesting project")))
    updateConfiguration(scenario) { fields =>
      val key = LocalPublicationRuntime.declaration.name
      fields.add(key, fields(key).get.asString.get.replace(NativeCommonDelegateTaskFixture.component, requesterComponent)
        .replace("\"" + NativeCommonDelegateTaskFixture.publication + "\"", "\"requesting-chat-fixture\"").asJson)
    }
    scenario
  }

  protected def chatRequest(identity: String): V.DelegateTaskInput =
    V.DelegateTaskInput("specification-provider", identity,
    "SPECIFICATION-OWNED author the tiny LineWriter behavior and return its published source",
    NonEmptyVector.one(NativeCommonDelegateTaskFixture.testPath), NonEmptyVector.of("compile", "test-only"),
    NonEmptyVector.of("preserve-input-text", "append-one-terminator"),
    NonEmptyVector.one(V.WorkflowArtifactReference("SPECIFICATION-OWNED-original-request", "1")), false, "code", "off", 10,
    "direct-instruction", Vector.empty,
    V.DelegateTaskContract("SPECIFICATION-OWNED-requesting-chat", "SPECIFICATION-OWNED-development-chat",
      "SPECIFICATION-OWNED-requesting-chat", NativeCommonDelegateTaskFixture.component, "requester", "localized",
      NonEmptyVector.of("dispatch", "implement", "validate", "review", "commit", "return", "adopt", "publishLocal"),
      Vector("remote-push"), NonEmptyVector.one(V.WorkflowArtifactReference("SPECIFICATION-OWNED-Human", "1")),
      Some(NativeCommonDelegateTaskFixture.publication),
      Vector("org.example.sm-workflow-common-delegate-fixture:common-delegate-fixture_3:0.0.1-SNAPSHOT"),
      _instructions, None, None, None), Vector.empty, None)
}

/** Two controlled chats own separate hosts, repositories and Components. The
  * packaged candidate runs every Operation in its own process. Human choices,
  * chat messages and semantic judgments are SPECIFICATION-OWNED; checks, the
  * local commit and the tiny publication are performed by the destination.
  */
@DoNotDiscover
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeDelegateTaskTwoChatCliSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with PackagedDelegateChatFixture {
  import DelegateTaskRequesterRoutingFixture.state
  private val _handoff_path = "docs/handoff.md"

  private def _json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)
  private def _text(result: F.Result): String =
    Files.readString(result.invocation.stdout) + Files.readString(result.invocation.stderr)
  private def _call(scenario: F.Scenario, service: String, operation: String, arguments: Vector[String]): F.Result =
    scenario.callService(service, operation, arguments)
  private def _view(scenario: F.Scenario, result: F.Result): V.DelegateTaskView = {
    withClue(result.boundedDiagnostic) { result.exitCode shouldBe 0 }
    NativeCommonDelegateTaskFixture.view(scenario, result, _call)
  }
  private def _advance(scenario: F.Scenario, session: String): V.DelegateTaskView =
    _view(scenario, _call(scenario, "DelegateTaskService", "advanceDelegateTask", Vector("--sessionId", session)))
  private def _work(view: V.DelegateTaskView): S.Work = {
    val work = F.delegateWork(parser.parse(take(view.work.get.toJsonStringC)).toOption.get)
    withClue(work) { work.isRight shouldBe true }
    work.toOption.get
  }

  private def _prepare(scenario: F.Scenario, input: V.DelegateTaskInput): F.Result =
    _prepare(scenario, input.delegation.role, _json(input))
  private def _prepare(scenario: F.Scenario, role: String, material: String): F.Result = {
    val file = scenario.root.resolve(role + "-input.json")
    Files.writeString(file, material)
    _call(scenario, "NativeWorkflowPreparationService", "prepareDelegateTaskStart", Vector("--input", _json(
      V.WorkflowDelegateTaskStartPreparationInput(file.toUri.toASCIIString, role + "-selection", "participant",
        "ExplicitHuman", role + "-key", "entity:smworkflow.cli.goal_selection", existingChanges = None))))
  }
  private def _start(scenario: F.Scenario, input: V.DelegateTaskInput): V.DelegateTaskView = {
    val role = input.delegation.role
    _view(scenario, _call(scenario, "DelegateTaskService", "startDelegateTask", Vector("--input", _json(input),
      "--selectionId", role + "-selection", "--participant", "participant", "--idempotencyKey", role + "-key")))
  }
  private def _observe(scenario: F.Scenario, input: V.DelegateTaskObservationInput): F.Result = {
    val file = Files.createTempFile(scenario.root, "observation-", ".json")
    Files.writeString(file, _json(input))
    _call(scenario, "DelegateTaskDeliveryService", "observeDelegateTaskDelivery", Vector("--inputResource", file.toUri.toASCIIString))
  }
  private def _observation(session: String, event: String, destination: String, result: Option[Record] = None,
    artifact: Option[Record] = None): V.DelegateTaskObservationInput =
    V.DelegateTaskObservationInput(session, event, V.WorkflowArtifactReference("SPECIFICATION-OWNED-" + event, "1"),
      Some(destination), result, artifact, "SPECIFICATION-OWNED chat observation", None)

  private def _evidence(scenario: F.Scenario, kind: String, request: RecordPresentable, result: RecordPresentable,
    reference: V.WorkflowArtifactReference, worker: String, participant: Option[String]): Unit = {
    def _write_(name: String, value: RecordPresentable): String = {
      val file = scenario.root.resolve(reference.identity + "-" + name + ".json")
      Files.writeString(file, _json(value))
      file.toUri.toASCIIString
    }
    val execution = _execution(reference, worker)
    val prepared = _call(scenario, "NativeWorkflowPreparationService", "prepareEvidence", Vector("--input", _json(
      V.WorkflowEvidencePreparationInput("DelegateTask", kind, _write_("request", request), _write_("result", result),
        _write_("reference", reference), _write_("execution", execution), chatIssuer,
        java.time.Instant.now().minusSeconds(60).toString, "entity:smworkflow.cli.host_evidence", participant))))
    withClue(prepared.boundedDiagnostic) { prepared.exitCode shouldBe 0 }
    scenario.selectPreparedImport(prepared)
  }
  private def _execution(reference: V.WorkflowArtifactReference, worker: String): V.WorkflowExecutionEvidence =
    V.WorkflowExecutionEvidence(Vector(reference), Some(worker), None,
      Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", worker, "ordinary")))
  private def _submit(scenario: F.Scenario, view: V.DelegateTaskView, result: V.DelegateTaskWorkResult, name: String): Unit = {
    val worker = "SPECIFICATION-OWNED-" + name
    val reference = V.WorkflowArtifactReference(worker, "1")
    val submitted = _call(scenario, "DelegateTaskService", "submitDelegateTaskWorkResult", Vector("--sessionId", view.sessionId,
      "--issuedWorkContext", _json(view.issuedWorkContext.get), "--result", _json(result),
      "--resultReference", _json(reference), "--executionEvidence", _json(_execution(reference, worker))))
    withClue(submitted.boundedDiagnostic) { submitted.exitCode shouldBe 0 }
    ()
  }
  /** Ordinary Advance until the destination issues work, returns or needs a decision. */
  private def _advance_to_frontier(scenario: F.Scenario, session: String): V.DelegateTaskView = {
    Iterator.continually(_advance(scenario, session)).take(12)
      .find(view => view.work.nonEmpty || Set("Return", "Human")(view.kind)).getOrElse(fail("No destination frontier"))
  }

  private def _lines(scenario: F.Scenario, name: String): Vector[String] = {
    val file = scenario.root.resolve(name)
    if (Files.exists(file)) Files.readString(file).linesIterator.toVector else Vector.empty
  }
  private def _imports(scenario: F.Scenario): Set[Path] = {
    val stream = Files.walk(scenario.root.resolve("prepared-import-files"))
    try stream.iterator().asScala.filter(path => Files.isRegularFile(path)).toSet finally stream.close()
  }
  private def _author(scenario: F.Scenario, terminator: String): Unit = {
    val file = Path.of(scenario.host.target.root).resolve(NativeCommonDelegateTaskFixture.testPath)
    Files.createDirectories(file.getParent)
    Files.writeString(file, s"""package org.simplemodeling.textus.smworkflow.p62authored
      |import org.scalatest.GivenWhenThen
      |import org.scalatest.matchers.should.Matchers
      |import org.scalatest.wordspec.AnyWordSpec
      |final class LineWriterSpec extends AnyWordSpec with Matchers with GivenWhenThen {
      |  "LineWriter" should { "preserve the selected text before one terminator" in {
      |    Given("one selected text")
      |    val input = "expected"
      |    When("it is rendered")
      |    val rendered = LineWriter.render(input)
      |    Then("one terminator follows the original text")
      |    rendered shouldBe input + "$terminator"
      |  }}
      |}
      |""".stripMargin)
    ()
  }

  private def _adoption(request: V.DelegateTaskInput, requesting: String, developing: String,
    delivered: S.State): V.DelegateTaskObservationInput =
    _observation(requesting, "adopt", developing, artifact = Some(Record.data(
      "sourceCommit" -> delivered.commit.get.identity, "coordinates" -> request.delegation.artifactCoordinates,
      "selectionReference" -> Record.data("identity" -> "SPECIFICATION-OWNED-selection", "revision" -> "1"),
      "consumerCheckReferences" -> Vector.empty[Record])))
  private def _admit_adoption(requester: F.Scenario, adoption: V.DelegateTaskObservationInput): Unit = {
    val context = _call(requester, "DelegateTaskDeliveryService", "describeDelegateTaskAdoption",
      Vector("--sessionId", adoption.sessionId)).business[V.DelegateTaskAdoptionContext]
    _evidence(requester, "adoption", context, adoption, adoption.sourceReference, "participant", None)
  }

  "Two controlled chats" should {
    "deliver one request from a refused handoff through a reported blocker to one adoption" in {
      Given("separate requester and destination hosts and one complete request for the destination's repository")
      val requester = requestingChat()
      val destination = ordinaryChat()
      val requesterhead = requester.candidateHead
      val basehead = destination.candidateHead
      val request = chatRequest("two-chat-request")
      val conditions = request.conditions
      val handoff = request.copy(delegation = request.delegation.copy(role = "destination"))
      val requesterrepository = requester.host.goal.input.repositoryIdentity
      requesterrepository should not be request.repositoryIdentity
      requesterComponent should not be request.delegation.componentIdentity
      requester.host.target.root should not be destination.host.target.root
      requesterhead should not be basehead
      val ownpublication = parser.parse(Files.readString(chatConfiguration(requester))).toOption.get.hcursor
        .get[String](LocalPublicationRuntime.declaration.name).toOption.get
      ownpublication should include(requesterComponent)
      ownpublication should not include NativeCommonDelegateTaskFixture.component

      When("the destination checks a handoff whose publication or check does not match its host")
      val plankey = "textus.subsystem.process-execution.plan"
      val original = parser.parse(Files.readString(chatConfiguration(destination))).toOption.get
      val plan = parser.parse(original.hcursor.get[String](plankey).toOption.get).toOption.get
      val publisher = plan.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get.find(row =>
        row.hcursor.get[String]("operation").contains("publish-local") &&
          row.hcursor.get[String]("target").contains("sm-workflow-repository")).get.hcursor.get[String]("capability").toOption.get
      val imports = _imports(destination)
      def _refused_(input: V.DelegateTaskInput, diagnostic: String): Unit = {
        val refused = _prepare(destination, input)
        withClue(refused.boundedDiagnostic) {
          refused.exitCode should not be 0
          _text(refused) should include(diagnostic)
        }
        _imports(destination) shouldBe imports
      }
      _refused_(handoff.copy(delegation = handoff.delegation.copy(componentIdentity = "org.example.OtherComponent")),
        "publication target '" + NativeCommonDelegateTaskFixture.publication + "' for Component 'org.example.OtherComponent'")
      _refused_(handoff.copy(checks = NonEmptyVector.of("compile", "unregistered-check")), "Check unregistered-check needs an explicit runtime check binding")
      def _without_publisher_(grant: JsonObject): JsonObject = grant.add("capabilities",
        grant("capabilities").get.mapArray(_.filterNot(_.asString.contains(publisher))))
      val ungranted = plan.mapObject(fields =>
        fields.add("grants", fields("grants").get.mapArray(_.map(_.mapObject(_without_publisher_)))))
      updateConfiguration(destination)(_.add(plankey, ungranted.noSpaces.asJson))
      _refused_(handoff, "needs Component capability " + publisher)
      Then("each mismatch is named and no importer, Session, check, commit or publication exists")
      _call(destination, "DelegateTaskService", "advanceDelegateTask", Vector("--sessionId",
        DelegateTask.sessionIdentity(take(DelegateTask.inputC(handoff))))).exitCode should not be 0
      destination.candidateHead shouldBe basehead
      _lines(destination, "sbt-executions.txt") shouldBe Vector.empty
      Files.writeString(chatConfiguration(destination), original.noSpaces)

      When("the requester starts and dispatches the corrected request once")
      requester.selectPreparedImport(_prepare(requester, request))
      val requesting = _start(requester, request).sessionId
      val dispatch = _advance(requester, requesting)
      Then("the request is ready for the destination without a destination effect")
      dispatch.kind shouldBe "Dispatch"

      When("the destination receives an incomplete handoff and a reply with requester-only records is denied")
      val incomplete = parser.parse(_json(handoff)).toOption.get.mapObject(_.remove("conditions")).noSpaces
      _prepare(destination, "destination", incomplete).exitCode should not be 0
      _imports(destination) shouldBe imports
      // SPECIFICATION-OWNED chat permission: requester Session and local paths stay with their owner.
      def _share_(message: String): Option[String] =
        Option.unless(message.contains(requesting) || message.contains(requester.root.toString))(message)
      _share_(_json(dispatch)) shouldBe None
      Then("the existing request supplies the missing input without another request or authorization")
      val source = _advance(requester, requesting)
      source.sessionId shouldBe requesting
      state(source) shouldBe state(dispatch)
      val recovered = _share_(_json(take(DelegateTask.destinationInputC(state(source).input))))
      recovered shouldBe Some(_json(handoff))
      destination.selectPreparedImport(_prepare(destination, "destination", recovered.get))
      val developing = _start(destination, handoff).sessionId
      developing should not be requesting

      When("the destination sends no Start notice and the requester's wait expires twice")
      state(_view(requester, _observe(requester, _observation(requesting, "dispatch-observed", developing)))).stage shouldBe "AwaitResult"
      val waiting = Vector.fill(2)(_advance(requester, requesting))
      Then("the requester keeps the same request and waits")
      waiting.map(_.kind).distinct shouldBe Vector("Wait")
      state(waiting.last) shouldBe state(waiting.head)

      When("the destination finds one more file necessary for the original purpose")
      val issued = _advance(destination, developing)
      _work(issued).kind shouldBe "Implement"
      val extension = V.DelegateTaskOwnedPathsExtensionInput(developing, issued.issuedWorkContext.get.continuationId,
        NonEmptyVector.one(_handoff_path), "Document the delegated behavior", "not-dispatched")
      val extended = _call(destination, "DelegateTaskService", "extendDelegateTaskOwnedPaths", Vector("--input", _json(extension)))
      withClue(extended.boundedDiagnostic) { extended.exitCode shouldBe 0 }
      val implementing = _advance(destination, developing)
      Then("the same Session continues under the original authority")
      implementing.sessionId shouldBe developing
      _work(implementing).state.input.ownedPaths shouldBe Vector(NativeCommonDelegateTaskFixture.testPath, _handoff_path)

      When("its first implementation fails the focused check and one bounded repair corrects it")
      Files.writeString(Path.of(destination.host.target.root).resolve(_handoff_path), "# LineWriter\n")
      _author(destination, "!")
      val unmet = conditions.map(id => V.DelegateTaskCondition(id, false, "Judged after the actual effects"))
      val completed = V.DelegateTaskWorkResult("completed", "SPECIFICATION-OWNED implementation", Vector.empty, unmet, Vector.empty, None, None)
      _submit(destination, implementing, completed, "implementer")
      val repairing = _advance_to_frontier(destination, developing)
      Then("a repair is issued without another authorization, commit or publication")
      withClue(repairing.message) { _work(repairing).kind shouldBe "Repair" }
      destination.candidateHead shouldBe basehead
      _lines(destination, "publication-count.txt") shouldBe Vector.empty
      _author(destination, "\\n")
      _submit(destination, repairing, completed, "repairer")
      val judging = _advance_to_frontier(destination, developing)
      withClue(judging.message) { _work(judging).kind shouldBe "DeliveryAcceptance" }
      val delivered = _work(judging).state
      val checks = _lines(destination, "sbt-executions.txt")
      destination.candidateHead shouldBe delivered.commit.get.identity
      destination.candidateParent shouldBe basehead
      _lines(destination, "publication-count.txt") should have size 1

      When("qualification fails after publication and the destination reports the blocker once")
      _submit(destination, judging, completed.copy(outcome = "decision-needed",
        findings = Vector("SPECIFICATION-OWNED qualification failed on the target host"),
        unresolvedQuestions = Vector("SPECIFICATION-OWNED qualification is missing")), "failed-qualification")
      val stopped = _advance_to_frontier(destination, developing)
      stopped.kind shouldBe "Human"
      state(stopped).findings should not be empty
      val report = _observation(requesting, "blocker-received", developing, Some(Record.data(
        "summary" -> "Qualification failed after publication", "nextOwner" -> request.delegation.destinationIdentity,
        "requiredAction" -> "Supply the missing qualification evidence")))
      val blocked = _view(requester, _observe(requester, report))
      Then("the requester learns the blocker and next owner on the same request without polling the destination")
      val shown = _advance(requester, requesting)
      shown.kind shouldBe "Wait"
      Vector("Qualification failed after publication", request.delegation.destinationIdentity, "Supply the missing qualification evidence")
        .foreach(value => shown.message should include(value))
      state(shown) shouldBe state(blocked)
      state(shown).stage shouldBe "AwaitResult"
      state(_view(requester, _observe(requester, report))) shouldBe state(blocked)
      _observe(requester, report.copy(destinationSessionId = Some("other-session"))).exitCode should not be 0
      _observe(requester, _observation(requesting, "result-received", developing, stopped.state)).exitCode should not be 0

      When("the user selects notification-only and the requester ends its turn")
      val quiet = requester.invocations.size

      When("the missing evidence is admitted and another worker accepts every condition")
      val description = _call(destination, "DelegateTaskService", "describeDelegateTaskSemanticContinuation", Vector("--input",
        _json(V.DelegateTaskSemanticContinuationDescriptionInput(developing)))).business[V.DelegateTaskSemanticContinuationDescriptionResult]
      val target = take(DelegateTaskDeliveryContinuation.targetC(parser.parse(description.target).toOption.get))
      val direction = V.WorkflowArtifactReference("SPECIFICATION-OWNED-delivery-direction", "1")
      val answer = V.DelegateTaskSemanticContinuationInput(developing, description.target, "ReevaluateDelivery",
        "Admit the qualification for the unresolved conditions", "participant", direction,
        Vector(V.WorkflowArtifactReference("SPECIFICATION-OWNED-qualification", "1")),
        Some(V.DelegateTaskDeliveryQualification(target.sourceCommit, target.sourceTree, conditions, Vector.empty, None, managementCompletion = None)), Vector.empty)
      def _resume_() = _call(destination, "DelegateTaskService", "resumeDelegateTaskSemanticContinuation", Vector("--input", _json(answer)))
      _resume_().exitCode should not be 0
      _evidence(destination, "semantic-continuation", description, answer, direction, "participant", Some("participant"))
      _resume_().business[V.DelegateTaskSemanticContinuationDescriptionResult].outcome shouldBe "resumed-awaiting-advance"
      _submit(destination, _advance_to_frontier(destination, developing), completed.copy(outcome = "accept",
        conditions = conditions.map(id => V.DelegateTaskCondition(id, true, "SPECIFICATION-OWNED judgment of the actual effects"))),
        "qualified-acceptance")
      val ready = _advance_to_frontier(destination, developing)
      Then("a restart at ReturnReady offers the same result without repeating an effect")
      ready.kind shouldBe "Return"
      val returned = _advance(destination, developing)
      state(returned) shouldBe state(ready)
      state(returned).findings shouldBe empty
      state(returned).commit shouldBe delivered.commit
      state(returned).delivery.flatMap(_.publication) shouldBe delivered.delivery.flatMap(_.publication)
      _lines(destination, "sbt-executions.txt") shouldBe checks

      When("the destination sends its result as the only later message")
      requester.invocations.size shouldBe quiet
      _admit_capture(requester, destination, state(returned))
      val crossed = Vector(
        state(returned).input.copy(repositoryIdentity = requesterrepository),
        state(returned).input.copy(delegation = state(returned).input.delegation.map(_.copy(componentIdentity = requesterComponent))))
      crossed.foreach { input =>
        val foreign = GoalPhaseNativeMetadata.record(state(returned).copy(input = input).asJson)
        _observe(requester, _observation(requesting, "result-received", developing, Some(foreign))).exitCode should not be 0
      }
      val receipt = _observation(requesting, "result-received", developing, returned.state)
      val received = _view(requester, _observe(requester, receipt))
      Then("the reply alone resumes the same waiting request, and a result for the requester's own project is refused")
      received.sessionId shouldBe requesting
      state(received).stage shouldBe "ResultReceived"
      state(_view(requester, _observe(requester, receipt))) shouldBe state(received)
      state(_advance(requester, requesting)) shouldBe state(received)
      _view(destination, _observe(destination, _observation(developing, "return-observed", developing))).kind shouldBe "Terminal"

      When("independent evidence admits the exact artifact selection")
      val adoption = _adoption(request, requesting, developing, delivered)
      _observe(requester, adoption).exitCode should not be 0
      _admit_adoption(requester, adoption)
      val adopted = _view(requester, _observe(requester, adoption))
      Then("the request is adopted once, and later observations and Advances change nothing")
      state(adopted).stage shouldBe "Adopted"
      state(_view(requester, _observe(requester, adoption))) shouldBe state(adopted)
      state(_advance(requester, requesting)) shouldBe state(adopted)
      state(adopted).delivery.get.observations.map(_.event) shouldBe
        Vector("dispatch-observed", "blocker-received", "result-received", "adopt")
      state(_advance(destination, developing)).stage shouldBe "Returned"
      destination.candidateHead shouldBe delivered.commit.get.identity
      destination.candidateStatus shouldBe ""
      _lines(destination, "sbt-executions.txt") shouldBe checks
      _lines(destination, "publication-count.txt") should have size 1
      requester.candidateHead shouldBe requesterhead
      requester.candidateStatus shouldBe ""
      _lines(requester, "sbt-executions.txt") shouldBe Vector.empty
      _lines(requester, "publication-count.txt") shouldBe Vector.empty
      info("SPECIFICATION-OWNED two-chat results retained under " + requester.root + " and " + destination.root)
    }

    "adopt a result whose failed check was repaired before a directly accepted delivery" in {
      Given("one dispatched request without independent review")
      val requester = requestingChat()
      val destination = ordinaryChat()
      val request = chatRequest("repaired-check-request")
      val handoff = request.copy(delegation = request.delegation.copy(role = "destination"))
      requester.selectPreparedImport(_prepare(requester, request))
      val requesting = _start(requester, request).sessionId
      _advance(requester, requesting).kind shouldBe "Dispatch"
      destination.selectPreparedImport(_prepare(destination, handoff))
      val developing = _start(destination, handoff).sessionId
      _view(requester, _observe(requester, _observation(requesting, "dispatch-observed", developing)))

      When("one repair corrects the failed check and the delivery is accepted without another decision")
      val completed = V.DelegateTaskWorkResult("completed", "SPECIFICATION-OWNED implementation", Vector.empty,
        request.conditions.map(id => V.DelegateTaskCondition(id, false, "Judged after the actual effects")), Vector.empty, None, None)
      val implementing = _advance(destination, developing)
      _author(destination, "!")
      _submit(destination, implementing, completed, "implementer")
      val repairing = _advance_to_frontier(destination, developing)
      withClue(repairing.message) { _work(repairing).kind shouldBe "Repair" }
      _author(destination, "\\n")
      _submit(destination, repairing, completed, "repairer")
      val judging = _advance_to_frontier(destination, developing)
      withClue(judging.message) { _work(judging).kind shouldBe "DeliveryAcceptance" }
      _submit(destination, judging, completed.copy(outcome = "accept", conditions = request.conditions.map(id =>
        V.DelegateTaskCondition(id, true, "SPECIFICATION-OWNED judgment of the actual effects"))), "acceptance")
      val returned = _advance_to_frontier(destination, developing)
      returned.kind shouldBe "Return"
      state(returned).findings shouldBe empty
      // SPECIFICATION-OWNED form of a result retained before its settled check findings were cleared.
      val delivered = state(returned).copy(findings = Vector("check:test-only:unclassified-failure"))
      _admit_capture(requester, destination, delivered)

      Then("the requester refuses a finding that no passed check settles")
      Vector("review:unresolved", "check:other-check:unclassified-failure").foreach { finding =>
        val unresolved = GoalPhaseNativeMetadata.record(delivered.copy(findings = delivered.findings :+ finding).asJson)
        _observe(requester, _observation(requesting, "result-received", developing, Some(unresolved))).exitCode should not be 0
      }
      And("it receives a result that still carries the passed check's failure text and adopts it once")
      state(_view(requester, _observe(requester, _observation(requesting, "result-received", developing,
        Some(GoalPhaseNativeMetadata.record(delivered.asJson))))))
        .stage shouldBe "ResultReceived"
      val adoption = _adoption(request, requesting, developing, delivered)
      _admit_adoption(requester, adoption)
      val adopted = _view(requester, _observe(requester, adoption))
      state(adopted).stage shouldBe "Adopted"
      state(_view(requester, _observe(requester, adoption))) shouldBe state(adopted)
      _lines(destination, "publication-count.txt") should have size 1
      destination.candidateHead shouldBe delivered.commit.get.identity
    }
  }

  /** The requester reads the destination's referenced check output through its own declared read workspace. */
  private def _admit_capture(requester: F.Scenario, destination: F.Scenario, returned: S.State): Unit = {
    val plankey = "textus.subsystem.process-execution.plan"
    val workspace = "specification-returned-capture"
    NativeCommonDelegateTaskFixture.admitReturnedCapture(requester.root, returned)
    updateConfiguration(requester) { fields =>
      val plan = parser.parse(fields(plankey).get.asString.get).toOption.get
      val captures = destination.root.resolve("validation-captures").toString
      def _select_(row: Json): Json =
        if (row.hcursor.get[String]("identity").contains(workspace)) row.mapObject(_.add("root", captures.asJson)) else row
      val selected = plan.mapObject(value => value.add("workspaces", value("workspaces").get.mapArray(_.map(_select_))))
      fields.add(plankey, selected.noSpaces.asJson)
    }
  }
}
