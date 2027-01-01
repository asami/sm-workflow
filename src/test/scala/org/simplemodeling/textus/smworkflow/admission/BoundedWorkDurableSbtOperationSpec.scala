/**
 * @since   Dec. 21, 2026
 * @version Dec. 23, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import scala.jdk.CollectionConverters.*
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.processexecution.{ProcessOutputRange, SbtDurableExecutionAttempt, SbtOperation}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.{NativeDelegateTaskStartInput, NativeGoalTaskStartInput, NativeStandaloneFixStartInput}
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms
import org.simplemodeling.textus.smworkflow.value as V
import SplitPhaseExplicitPartitionFixture.take

final class BoundedWorkDurableSbtOperationSpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _suite = "fixture.RetainedOutputSpec"

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    if (scenario == "RetainedCompile" || scenario == "RetainedTestOnly") {
      val target = RepositoryGitRuntimePrograms.Target(root.resolve("repository"), "main", "origin", "main",
        root.resolve("upstream.git").toString)
      val testonly = scenario == "RetainedTestOnly"
      TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(1),
        Some(TypedGitHostPlanFixture.plan(target, goalPaths = goal.candidatePaths)),
        operation = if (testonly) SbtOperation.TestOnly else SbtOperation.Compile,
        testClasses = if (testonly) Vector(_suite) else Vector.empty, stdoutBytes = 2097152)
    } else super.process_plan(root, scenario, goal)

  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
    val commands = super._setup_commands_(root, scenario)
    if (scenario == "RetainedCompile" || scenario == "RetainedTestOnly") {
      val beforecommit = commands.indexWhere(_.contains("commit"))
      commands.patch(beforecommit, Vector(Vector("-C", root.resolve("repository").toString, "add", "--", "src")), 0)
    } else commands
  }

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val repository = root.resolve("repository")
    if (!Files.exists(repository.resolve("build.sbt"))) {
      if (scenario == "RetainedBoundedFailure") TypedSbtHostPlanFixture.build(root, successful = false)
      else super._prepare_sbt_build_(root, scenario)
      scenario match {
      case "RetainedCompile" => TypedSbtHostPlanFixture.buildCompile(root, successful = false)
      case "RetainedTestOnly" =>
        val tests = repository.resolve("src/test/scala")
        Files.writeString(repository.resolve("build.sbt"), """scalaVersion := "2.12.18"
          |libraryDependencies += "org.scalatest" %% "scalatest" % "3.2.19" % Test
          |Test / logBuffered := false
          |""".stripMargin)
        Files.writeString(tests.resolve("RetainedOutputSpec.scala"), """package fixture
          |import org.scalatest.funsuite.AnyFunSuite
          |class RetainedOutputSpec extends AnyFunSuite {
          |  test("emit retained output and fail") {
          |    val file = java.nio.file.Paths.get("").toAbsolutePath.getParent.resolve("sbt-executions.txt")
          |    java.nio.file.Files.writeString(file, "ran\n", java.nio.file.StandardOpenOption.CREATE,
          |      java.nio.file.StandardOpenOption.APPEND)
          |    println("RANGE MARKER あ END")
          |    (1 to 1200).foreach(_ => println("X" * 1000))
          |    fail("fixture selected TestOnly failed")
          |  }
          |}
          |""".stripMargin)
      case _ =>
      }
    }
  }

  override def run(testName: Option[String], args: org.scalatest.Args): org.scalatest.Status =
    if (sys.env.get("SM_WORKFLOW_SPEC_DELEGATE_RECOVERY_ONLY").contains("true") && testName.isEmpty) {
      val selected = testNames.filter(_.contains("DelegateTask Advance"))
      require(selected.size == 1, "Select the DelegateTask completion recovery case")
      super.run(selected.headOption, args)
    } else super.run(testName, args)

  "Bounded workflow managed validation" should {
    for ((scenario, kind, check, marker) <- Vector(
      ("RetainedCompile", WorkflowSbtValidation.Kind.Compile, "compile", "compile-generations.txt"),
      ("RetainedTestOnly", WorkflowSbtValidation.Kind.TestOnly, "test-only", "sbt-executions.txt"))) {
      s"read a bounded public byte range from failed ${kind} before any review or repair" in {
        Given("a validation-only StandaloneFix with a typed check that actually fails")
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/durable-bounded").toAbsolutePath)
        val root = Files.createTempDirectory(parent, scenario + "-").toRealPath()
        val original = ThreeWorkflowNormalHostFixture.definition(root)
        val checks = Vector(GoalPhaseNativeValidation.Check(check, 1, kind))
        val host = original.copy(goal = original.goal.copy(candidatePaths = Vector("src"),
          stepValidation = original.goal.stepValidation.copy(checks = checks)))
        val parameters = BoundedWorkExecutionAdmissionFixture.parameters
        val input = V.StandaloneFixInput("sm-workflow", "retained-capture-request", "Qualify existing input",
          NonEmptyVector.one("src"), NonEmptyVector.one(check), NonEmptyVector.one("behavior"),
          NonEmptyVector.one(V.WorkflowArtifactReference("fixture-authority", "1")), false, "validation", "off", 10, None, compatibilityReview = None)
        val selection = take(NativeStandaloneFixStartInput.prepareC(Map("input" -> "selected.json",
          "selection-id" -> "capture-selection", "participant" -> "participant", "origin" -> "ExplicitHuman",
          "idempotency-key" -> "capture-start", "selection-collection" -> "entity:smworkflow.cli.goal_selection"),
          _ => input.toRecord().toJsonStringC))
        val reference = _start_failed_capture(root, scenario, host, parameters, input, selection)
        val executions = Files.readString(root.resolve(marker))
        executions.linesIterator.size shouldBe 1

        When("the original participant reopens the exact snapshot and selects one stream")
        _with_runtime_(root, scenario, Some(host), parameters) { (owner, component, actor, _) =>
          def _read_(selected: V.WorkflowRetainedSnapshotReference, range: Option[V.WorkflowRetainedCaptureRange],
            context: ExecutionContext = actor) =
            owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = WorkflowRetainedWork.serviceName, operation = WorkflowRetainedSnapshot.readOperation,
              properties = List(Property("input", selected.toRecord(), None)) ++
                range.toList.map(value => Property("outputRange", value.toRecord(), None))), context)
          def _range_(stream: String, offset: Long, length: Int) =
            _read_(reference, Some(V.WorkflowRetainedCaptureRange(check, stream, offset, length, None)))
          def _material_(result: Consequence[org.goldenport.protocol.operation.OperationResponse]) = {
            val value = read_control_value[V.WorkflowRetainedSnapshotReadResult](take(result))
            value.reference shouldBe reference
            value.availability shouldBe "available"
            value.material
          }
          def _bytes_(value: Record): Vector[Byte] =
            Base64.getDecoder.decode(value.getString("contentBase64").get).toVector

          Then("the public offset and count select exact bytes, including UTF-8 split points and EOF")
          val state = _material_(_read_(reference, None))
          state.getString("stage") shouldBe Some("Human")
          val retained = take(io.circe.parser.parse(take(state.toJsonStringC)).fold(
            e => Consequence.stateConflict(e.message), Consequence.success)).hcursor.downField("receipts").downArray
          val capture = retained.downField("completion")
          val identity = capture.downField("intent").get[String]("execution_id").orElse(
            capture.downField("intent").get[String]("executionId")).toOption.get
          val output = _material_(_range_("stdout", 0L, ProcessOutputRange.maximumBytes))
          val size = output.getLong("retainedBytes").get
          val raw = _bytes_(output)
          output.getInt("returnedBytes").get shouldBe raw.size
          raw.size.toLong shouldBe math.min(size, ProcessOutputRange.maximumBytes.toLong)
          if (kind == WorkflowSbtValidation.Kind.TestOnly) {
            raw.size shouldBe ProcessOutputRange.maximumBytes
            val utf8 = "あ".getBytes(UTF_8).toVector
            val split = raw.indexOfSlice(utf8)
            split should be >= 0
            _bytes_(_material_(_range_("stdout", split.toLong + 1L, 1))) shouldBe utf8.slice(1, 2)
          } else new String(raw.toArray, UTF_8) should include("COMPILE_GENERATOR_ENTERED")
          _bytes_(_material_(_range_("stdout", size, 1))) shouldBe empty
          _bytes_(_material_(_range_("stdout", size - 1L, 9))).size shouldBe 1
          val stderr = _material_(_range_("stderr", 0L, 1))
          _bytes_(_material_(_range_("stderr", stderr.getLong("retainedBytes").get, 1))) shouldBe empty

          And("invalid references and ranges are refused without returning output")
          _range_("stdout", size + 1L, 1).isSuccess shouldBe false
          _range_("stdout", -1L, 1).isSuccess shouldBe false
          _range_("stdout", 0L, ProcessOutputRange.maximumBytes + 1).isSuccess shouldBe false
          _range_("stdin", 0L, 1).isSuccess shouldBe false
          val range = Some(V.WorkflowRetainedCaptureRange(check, "stdout", 0L, 1, None))
          val exact = take(WorkflowRetainedSnapshot.fromPublicC(reference))
          for (crossed <- Vector(exact.copy(componentInstance = "foreign@component"),
            exact.copy(sessionId = "another-session"), exact.copy(instanceRevision = "1"),
            exact.copy(owner = "DelegateTaskWorkflow"))) {
            _read_(WorkflowRetainedSnapshot.publicReference(crossed), range).isSuccess shouldBe false
          }
          val untrusted = ExecutionContext.withSecurityContext(actor, actor.security.copy())
          _read_(reference, range, untrusted).isSuccess shouldBe false
          _read_(reference, Some(V.WorkflowRetainedCaptureRange("unselected", "stdout", 0L, 1, None))).isSuccess shouldBe false

          And("missing and inconsistent files never appear as verified EOF")
          val directory = _fixture_completion_directory(identity)
          val terminal = directory.resolve("terminal.json")
          val saved = Files.readString(terminal)
          val metadata = io.circe.parser.parse(saved).toOption.get
          val body = metadata.hcursor.downField("terminal").focus.get
          val incomplete = body.hcursor.downField("stderr").focus.get.mapObject(_.add("complete", Json.False))
          def _refuse_terminal_(field: String, value: Json, reason: String): Unit = {
            val changed = metadata.mapObject(_.add("terminal", body.mapObject(_.add(field, value))))
            Files.writeString(terminal, changed.noSpaces)
            try {
              val failure = _range_("stdout", 0L, 1).toString
              failure should include(reason)
              failure should not include (directory.toString)
              failure should not include "foreign-capture-participant"
            } finally Files.writeString(terminal, saved)
          }
          _refuse_terminal_("stderr", incomplete, "retained-output-partial")
          val provenance = body.hcursor.downField("provenance").focus.get
          val foreign = provenance.hcursor.downField("owner").focus.get
            .mapObject(_.add("principal", Json.fromString("foreign-capture-participant")))
          _refuse_terminal_("provenance", provenance.mapObject(_.add("owner", foreign)), "retained-output-mismatch")
          val stdout = directory.resolve("stdout")
          val preserved = directory.resolve("fixture-original-stdout")
          Files.move(stdout, preserved)
          try {
            _range_("stdout", size, 1).toString should include("retained-output-partial")
            Files.writeString(stdout, "short")
            Files.setPosixFilePermissions(stdout, PosixFilePermissions.fromString("rw-r--r--"))
            _range_("stdout", 0L, 1).toString should include("retained-output-unreadable")
            Files.setPosixFilePermissions(stdout, Files.getPosixFilePermissions(preserved))
            _range_("stdout", 0L, 1).toString should include("retained-output-corrupt")
          } finally {
            Files.deleteIfExists(stdout)
            Files.move(preserved, stdout)
          }
          _bytes_(_material_(_range_("stdout", 0L, ProcessOutputRange.maximumBytes))) shouldBe raw
          _material_(_read_(reference, None)) shouldBe state
          Files.readString(root.resolve(marker)) shouldBe executions
        }
      }
    }

    for ((family, failing) <- Vector("StandaloneFix" -> false, "DelegateTask" -> false,
      "GoalTask" -> true, "DelegateTask" -> true)) {
      val delegate = family == "DelegateTask"
      val task = family == "GoalTask"
      val scenario = if (failing) "RetainedBoundedFailure" else "Equal"
      val expectation = if (failing) s"read the retained failed FULL Test through ${family}'s public snapshot"
        else s"recover an actual sealed FULL Test through ordinary ${family} Advance"
      expectation in {
        val parent = Files.createDirectories(Path.of("target/sm-workflow/work/durable-bounded").toAbsolutePath)
        val root = Files.createTempDirectory(parent, if (delegate) "delegate-" else "standalone-").toRealPath()
        val kind = WorkflowSbtValidation.Kind.Test
        val ownedPath = if (delegate || task) "docs" else "src"
        val checks = Vector(GoalPhaseNativeValidation.Check("test", 1, kind))
        val original = ThreeWorkflowNormalHostFixture.definition(root)
        val host = original.copy(goal = original.goal.copy(candidatePaths = Vector(ownedPath),
          stepValidation = original.goal.stepValidation.copy(checks = checks)))
        val authority = NonEmptyVector.one(V.WorkflowArtifactReference("fixture-authority", "1"))
        val standalone = V.StandaloneFixInput("sm-workflow", "durable-bounded-request", "Qualify the retained candidate",
          NonEmptyVector.one(ownedPath), NonEmptyVector.one("test"), NonEmptyVector.one("behavior"),
          authority, false, "validation", "off", 10, None, compatibilityReview = None)
        val destination = V.DelegateTaskInput("sm-workflow", "durable-bounded-request", "Qualify the retained candidate",
          NonEmptyVector.one(ownedPath), NonEmptyVector.one("test"), NonEmptyVector.one("behavior"), authority, true, "documentation", "off", 10,
          "direct-instruction", Vector.empty, V.DelegateTaskContract("SPEC-requester", "SPEC-destination", "SPEC-requester",
            "SPEC-component", "destination", "documentation", NonEmptyVector.of("dispatch", "implement", "validate", "review",
              "commit", "return", "adopt"), Vector.empty, authority, None, Vector.empty, "SPEC-only", None, None, None),
          Vector("behavior"), None)
        val goal = V.GoalTaskInput("sm-workflow", "durable-bounded-request", "Qualify the retained candidate",
          NonEmptyVector.one(ownedPath), NonEmptyVector.one("test"), NonEmptyVector.one("behavior"), authority,
          true, "documentation", "off", 10, "direct-instruction", Vector.empty, None, None, None)
        val parameters = BoundedWorkExecutionAdmissionFixture.parameters
        val bounded = if (delegate) DelegateTaskNativeRun else if (task) GoalTaskNativeRun else StandaloneFixNativeRun
        def _definition_c_ = if (delegate) DelegateTaskRuntimeCatalog.loadC()
          else if (task) GoalTaskRuntimeCatalog.loadC() else StandaloneFixRuntimeCatalog.loadC()
        val service = family + "Service"
        val start = "start" + family
        val advance = "advance" + family
        val source = Map("input" -> "selected.json", "selection-id" -> "bounded-selection",
          "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> "bounded-start",
          "selection-collection" -> "entity:smworkflow.cli.goal_selection")
        val selection = if (delegate)
          take(NativeDelegateTaskStartInput.prepareC(source, _ => destination.toRecord().toJsonStringC))
        else if (task) take(NativeGoalTaskStartInput.prepareC(source, _ => goal.toRecord().toJsonStringC))
        else take(NativeStandaloneFixStartInput.prepareC(source, _ => standalone.toRecord().toJsonStringC))
        val settings = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
          "sm-workflow", root.resolve("repository").toString, "main", Vector(ownedPath), checks,
          None, None, None, None, None)
        var session = ""
        var revision = 0L
        var retained = Option.empty[WorkflowSbtCompletion.Intent]

        _with_runtime_(root, scenario, Some(host), parameters) { (owner, component, actor, prepare) =>
          prepare { call => call.setupC(_setup_commands_(root, scenario).size).flatMap { _ =>
            val row = selection.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
            call.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
          } }
          val input = if (delegate) destination.toRecord() else if (task) goal.toRecord() else standalone.toRecord()
          val started = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
            service = service, operation = start, properties = List(Property("input", input, None),
              Property("selectionId", "bounded-selection", None), Property("participant", "participant", None),
              Property("idempotencyKey", "bounded-start", None))), actor))
          session = if (delegate) read_value[V.DelegateTaskView](started).sessionId
            else if (task) read_value[V.GoalTaskView](started).sessionId
            else read_value[V.StandaloneFixView](started).sessionId

          // Model the loss of the caller acknowledgement just after CNCF sealed
          // the actual selected run. The fixture owns this local native checkpoint.
          prepare { call => for {
            definition <- _definition_c_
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
                WorkflowSbtCompletion.observedC(intent, actual).map(o =>
                  o.get.completion.termination.toString shouldBe (if (failing) "Exited(1)" else "Exited(0)"))
              case _ => Consequence.stateConflict("Fixture has no actual FULL Test result")
            }
            _ = revision = saved.revision.value
            _ = retained = Some(intent)
          } yield () }
        }

        val marker = root.resolve("sbt-executions.txt")
        val launched = Files.readString(marker)
        launched.linesIterator.size shouldBe 1
        _with_runtime_(root, scenario, Some(host), parameters) { (owner, component, actor, prepare) =>
          def resume = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
            service = service, operation = advance, properties = List(Property("sessionId", session, None))), actor))
          val response = resume
          if (failing) {
            val materials = if (delegate) read_control_value[V.DelegateTaskView](response).retainedMaterials
              else read_control_value[V.GoalTaskView](response).retainedMaterials
            val reference = materials.find(_.fieldName == "state").get.reference
            val range = V.WorkflowRetainedCaptureRange("test", "stdout", 0L, 16384, retained.map(_.executionId.value))
            val read = take(owner.executeOperationResponseInContext(Request.of(component = component.name,
              service = WorkflowRetainedWork.serviceName, operation = WorkflowRetainedSnapshot.readOperation,
              properties = List(Property("input", reference.toRecord(), None), Property("outputRange", range.toRecord(), None))), actor))
            val material = read_control_value[V.WorkflowRetainedSnapshotReadResult](read).material
            val text = new String(Base64.getDecoder.decode(material.getString("contentBase64").get), UTF_8)
            text should include("actual product input differs")
          }
          prepare { call => for {
            definition <- _definition_c_
            store <- bounded.storageC(settings, definition, call.core)
            payload <- bounded.loadPayloadC(store, session, revision + 1, call.core)
            receipt = payload.state.receipts.head
            _ = receipt.managedSbt.map(_.intent) shouldBe retained
            _ = receipt.processObservation shouldBe None
            _ = receipt.stdout shouldBe empty
            _ = payload.validationSbtIntent shouldBe None
            output <- WorkflowSbtCompletion.diagnosticsC(call.core, receipt.managedSbt.get, 16384)
            _ = if (failing) output._1 should include("actual product input differs") else _assert_product_check_(root, output._1)
          } yield () }
          if (!failing) resume
          Files.readString(marker) shouldBe launched
        }
      }
    }
  }

  private def _start_failed_capture(root: Path, scenario: String, host: ThreeWorkflowRuntimeParameters.Definition,
    parameters: Map[String, String], input: V.StandaloneFixInput, selection: Record): V.WorkflowRetainedSnapshotReference = {
    var reference = Option.empty[V.WorkflowRetainedSnapshotReference]
    _with_runtime_(root, scenario, Some(host), parameters) { (owner, component, actor, prepare) =>
      prepare { call => call.setupC(_setup_commands_(root, scenario).size).flatMap { _ =>
        val row = selection.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
        call.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
      } }
      def _call_(operation: String, properties: List[Property]) =
        read_control_value[V.StandaloneFixView](take(owner.executeOperationResponseInContext(Request.of(
          component = component.name, service = "StandaloneFixService", operation = operation, properties = properties), actor)))
      val start = _call_("startStandaloneFix", List(Property("input", input.toRecord(), None),
        Property("selectionId", "capture-selection", None), Property("participant", "participant", None),
        Property("idempotencyKey", "capture-start", None)))
      val result = _call_("advanceStandaloneFix", List(Property("sessionId", start.sessionId, None)))
      result.kind shouldBe "Human"
      reference = Some(result.retainedMaterials.find(_.fieldName == "state").get.reference)
    }
    reference.get
  }

  private def _fixture_completion_directory(identity: String): Path = {
    val owners = Files.list(Path.of(System.getProperty("user.home"), ".cncf", "process-completions-v2"))
    val found = try owners.iterator().asScala.map(_.resolve(identity)).filter(Files.isDirectory(_)).toVector
      finally owners.close()
    found should have size 1
    found.head
  }
}
