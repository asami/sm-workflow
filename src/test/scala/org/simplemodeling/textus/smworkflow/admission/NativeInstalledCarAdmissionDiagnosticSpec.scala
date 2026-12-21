package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import java.io.File
import java.nio.file.{Files, Path, StandardOpenOption}
import java.time.Instant
import java.util.concurrent.TimeUnit
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import org.scalatest.{GivenWhenThen}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Opt-in evidence for ordinary CAR admission against one materialized runtime.
  * This diagnostic neither selects an installation nor operates on a Session.
  * @since   Oct. 22, 2026
  *  version Oct. 24, 2026
  * @version Dec. 16, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeInstalledCarAdmissionDiagnosticSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private final case class Cleanup(terminated: Boolean, evidence: Json)
  private final case class StackCapture(evidence: Json, failure: Option[String])

  private def _required_path(property: String): Path = {
    val path = Path.of(sys.props.getOrElse(property,
      throw new IllegalArgumentException("Missing system property " + property)))
    require(path.isAbsolute, property + " must be absolute")
    path.normalize()
  }

  private def _json(path: Path): Json = parse(Files.readString(path)).fold(
    error => throw new IllegalArgumentException(path.toString + ": " + error.message), identity)

  private def _error(cause: Throwable): String =
    cause.getClass.getName + ": " + Option(cause.getMessage).getOrElse("")

  private def _exit(process: Process): Json =
    if (process.isAlive) Json.Null else Json.fromInt(process.exitValue())

  private def _strings(values: Vector[String]): Json = Json.arr(values.map(Json.fromString)*)

  private def _pause_until(handles: Vector[ProcessHandle], deadline: Long): Unit = {
    while (handles.exists(_.isAlive) && System.nanoTime() < deadline) {
      val remaining = deadline - System.nanoTime()
      if (remaining > 0L) TimeUnit.NANOSECONDS.sleep(math.min(remaining, TimeUnit.MILLISECONDS.toNanos(25L)))
    }
  }

  /** Snapshot and terminate only this exact Process and its own descendants. */
  private def _cleanup(process: Process, includeDescendants: Boolean): Cleanup = {
    val started = Instant.now().toString
    var errors = Vector.empty[String]
    var descendants = Vector.empty[ProcessHandle]
    if (includeDescendants) {
      try {
        val stream = process.toHandle.descendants()
        try descendants = stream.iterator().asScala.toVector
        finally stream.close()
      } catch {
        case NonFatal(cause) => errors :+= _error(cause)
      }
    }
    val handles = (descendants.reverse :+ process.toHandle).distinctBy(_.pid())
    var graceful = Vector.empty[Long]
    var forced = Vector.empty[Long]
    handles.foreach { handle =>
      try {
        if (handle.isAlive) {
          graceful :+= handle.pid()
          handle.destroy()
        }
      } catch {
        case NonFatal(cause) => errors :+= _error(cause)
      }
    }
    try _pause_until(handles, System.nanoTime() + TimeUnit.SECONDS.toNanos(2L))
    catch { case NonFatal(cause) => errors :+= _error(cause) }
    handles.foreach { handle =>
      try {
        if (handle.isAlive) {
          forced :+= handle.pid()
          handle.destroyForcibly()
        }
      } catch {
        case NonFatal(cause) => errors :+= _error(cause)
      }
    }
    try _pause_until(handles, System.nanoTime() + TimeUnit.SECONDS.toNanos(10L))
    catch { case NonFatal(cause) => errors :+= _error(cause) }
    var reaped = false
    try reaped = process.waitFor(2L, TimeUnit.SECONDS)
    catch { case NonFatal(cause) => errors :+= _error(cause) }
    val alive = handles.filter(_.isAlive).map(_.pid())
    val terminated = reaped && alive.isEmpty && errors.isEmpty
    Cleanup(terminated, Json.obj(
      "started_at" -> Json.fromString(started),
      "finished_at" -> Json.fromString(Instant.now().toString),
      "descendant_pids" -> Json.arr(descendants.map(p => Json.fromLong(p.pid()))*),
      "graceful_requested_pids" -> Json.arr(graceful.map(Json.fromLong)*),
      "force_requested_pids" -> Json.arr(forced.map(Json.fromLong)*),
      "remaining_alive_pids" -> Json.arr(alive.map(Json.fromLong)*),
      "reaped" -> Json.fromBoolean(reaped),
      "terminated" -> Json.fromBoolean(terminated),
      "errors" -> _strings(errors)))
  }

  private def _stack(jstack: Path, child: Process, cwd: Path, evidence: Path, ordinal: Int): StackCapture = {
    val argv = Vector(jstack.toString, child.pid().toString)
    val stdout = evidence.resolve(s"jstack-$ordinal.stdout.log")
    val stderr = evidence.resolve(s"jstack-$ordinal.stderr.log")
    val started = Instant.now().toString
    var owned = Option.empty[Process]
    var failure = Option.empty[String]
    var timedout = false
    var exitBeforeCleanup = Json.Null
    var cleanup = Option.empty[Cleanup]
    try {
      val process = new ProcessBuilder(argv.asJava).directory(cwd.toFile)
        .redirectOutput(stdout.toFile).redirectError(stderr.toFile).start()
      owned = Some(process)
      process.getOutputStream.close()
      timedout = !process.waitFor(10L, TimeUnit.SECONDS)
      exitBeforeCleanup = _exit(process)
    } catch {
      case NonFatal(cause) => failure = Some(_error(cause))
    } finally {
      cleanup = owned.map(process => _cleanup(process, includeDescendants = false))
    }
    val cleanupFailed = cleanup.exists(!_.terminated)
    val outcomeFailure = failure.orElse(Option.when(cleanupFailed)("jstack cleanup did not complete"))
    StackCapture(Json.obj(
      "argv" -> _strings(argv),
      "cwd" -> Json.fromString(cwd.toString),
      "target_pid" -> Json.fromLong(child.pid()),
      "owned_pid" -> owned.fold(Json.Null)(p => Json.fromLong(p.pid())),
      "started_at" -> Json.fromString(started),
      "finished_at" -> Json.fromString(Instant.now().toString),
      "stdout" -> Json.fromString(stdout.toString),
      "stderr" -> Json.fromString(stderr.toString),
      "timed_out" -> Json.fromBoolean(timedout),
      "exit_before_cleanup" -> exitBeforeCleanup,
      "exit_after_cleanup" -> owned.fold(Json.Null)(_exit),
      "cleanup" -> cleanup.fold(Json.Null)(_.evidence),
      "failure" -> outcomeFailure.fold(Json.Null)(Json.fromString)), outcomeFailure)
  }

  "An explicitly supplied installed CAR" should {
    "retain bounded admission output and owned-process stacks before reporting its result" in {
      Given("an existing manifest and a fresh absolute evidence directory supplied through system properties")
      val producer = _required_path("user.dir").toRealPath()
      val target = producer.resolve("target").toRealPath()
      val manifest = _required_path("smworkflow.spec.admissionManifest")
      Files.isRegularFile(manifest) shouldBe true
      val directory = manifest.getParent
      val description = _json(manifest)
      val modules = description.hcursor.get[Vector[Json]]("modules").fold(
        error => throw new IllegalArgumentException(error.message), identity)
      val classpath = modules.map { module =>
        val relative = Path.of(module.hcursor.get[String]("path").fold(
          error => throw new IllegalArgumentException(error.message), identity))
        relative.isAbsolute shouldBe false
        val path = directory.resolve(relative).normalize()
        path.startsWith(directory) shouldBe true
        Files.isRegularFile(path) shouldBe true
        path
      }
      classpath should not be empty
      val componentRelative = Path.of(description.hcursor.downField("component").get[String]("path").fold(
        error => throw new IllegalArgumentException(error.message), identity))
      componentRelative.isAbsolute shouldBe false
      val component = directory.resolve(componentRelative).normalize()
      component.startsWith(directory) shouldBe true
      Files.isRegularFile(component) shouldBe true

      val suppliedEvidence = _required_path("smworkflow.spec.admissionEvidence")
      val evidence = suppliedEvidence.getParent.toRealPath().resolve(suppliedEvidence.getFileName)
      evidence.startsWith(target) shouldBe true
      evidence should not be target
      Files.exists(evidence) shouldBe false
      Files.createDirectory(evidence)
      val host = Files.createDirectory(evidence.resolve("isolated-host"))
      val textus = Files.createDirectory(host.resolve(".textus"))
      val producerConfig = producer.resolve(".textus/config.json")
      val producerAssembly = producer.resolve(".textus/assembly.yaml")
      Files.isRegularFile(producerConfig) shouldBe true
      Files.isRegularFile(producerAssembly) shouldBe true
      val config = _json(producerConfig).asObject.getOrElse(
        throw new IllegalArgumentException("Producer config must be a JSON object"))
        .remove("textus.import.data.file")
        .add("textus.datastore.path", Json.fromString(host.resolve("workflow.sqlite").toString))
      Files.writeString(textus.resolve("config.json"), Json.fromJsonObject(config).spaces2,
        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
      val assembly = Files.copy(producerAssembly, textus.resolve("assembly.yaml"))
      val javaHome = _required_path("java.home")
      val java = javaHome.resolve("bin/java")
      val jstack = javaHome.resolve("bin/jstack")
      Files.isRegularFile(java) shouldBe true
      Files.isExecutable(java) shouldBe true
      Files.isRegularFile(jstack) shouldBe true
      Files.isExecutable(jstack) shouldBe true
      val argv = Vector(java.toString, "-Dcncf.installed-runtime.manifest=" + manifest,
        "-cp", classpath.mkString(File.pathSeparator), "org.goldenport.cncf.CncfMain",
        "--force-exit", "--cncf.installed-runtime.manifest=" + manifest,
        "--no-default-components", "--component-file", component.toString,
        "--textus.assembly.descriptor=" + assembly, "command", "meta.help",
        "org.simplemodeling.textus.SmWorkflow")
      val stdout = evidence.resolve("admission.stdout.log")
      val stderr = evidence.resolve("admission.stderr.log")
      val started = Instant.now().toString
      var child = Option.empty[Process]
      var childStarted = Option.empty[String]
      var timedout = false
      var exitBeforeCleanup = Json.Null
      var stacks = Vector.empty[Json]
      var stackFailures = Vector.empty[String]
      var failure = Option.empty[String]
      var cleanup = Option.empty[Cleanup]

      When("ordinary meta.help runs with a 120 second admission budget and bounded owned-child jstack captures")
      try {
        val process = new ProcessBuilder(argv.asJava).directory(host.toFile)
          .redirectOutput(stdout.toFile).redirectError(stderr.toFile).start()
        child = Some(process)
        childStarted = Some(Instant.now().toString)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120L)
        process.getOutputStream.close()
        if (!process.waitFor(15L, TimeUnit.SECONDS)) {
          val first = _stack(jstack, process, host, evidence, 1)
          stacks :+= first.evidence
          stackFailures ++= first.failure.toVector
          val remaining = deadline - System.nanoTime()
          if (remaining > 0L) process.waitFor(remaining, TimeUnit.NANOSECONDS)
          timedout = process.isAlive
          if (timedout) {
            val last = _stack(jstack, process, host, evidence, 2)
            stacks :+= last.evidence
            stackFailures ++= last.failure.toVector
          }
        }
        exitBeforeCleanup = _exit(process)
      } catch {
        case NonFatal(cause) => failure = Some(_error(cause))
      } finally {
        cleanup = child.map(process => _cleanup(process, includeDescendants = true))
        Files.writeString(evidence.resolve("diagnostic.json"), Json.obj(
          "kind" -> Json.fromString("smworkflow.installed-car-admission-diagnostic.v1"),
          "manifest" -> Json.fromString(manifest.toString),
          "component" -> Json.fromString(component.toString),
          "argv" -> _strings(argv),
          "cwd" -> Json.fromString(host.toString),
          "owned_pid" -> child.fold(Json.Null)(p => Json.fromLong(p.pid())),
          "started_at" -> Json.fromString(started),
          "child_started_at" -> childStarted.fold(Json.Null)(Json.fromString),
          "finished_at" -> Json.fromString(Instant.now().toString),
          "admission_budget_seconds" -> Json.fromInt(120),
          "stdout" -> Json.fromString(stdout.toString),
          "stderr" -> Json.fromString(stderr.toString),
          "timed_out" -> Json.fromBoolean(timedout),
          "exit_before_cleanup" -> exitBeforeCleanup,
          "exit_after_cleanup" -> child.fold(Json.Null)(_exit),
          "jstack" -> Json.arr(stacks*),
          "cleanup" -> cleanup.fold(Json.Null)(_.evidence),
          "failure" -> failure.fold(Json.Null)(Json.fromString)).spaces2,
          StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
      }

      Then("diagnostic evidence precedes assertions about actual termination, cleanup and exit status")
      withClue("Diagnostic evidence: " + evidence + " ") {
        failure shouldBe empty
        stackFailures shouldBe empty
        cleanup.map(_.terminated) shouldBe Some(true)
        timedout shouldBe false
        exitBeforeCleanup shouldBe Json.fromInt(0)
      }
    }
  }
}

/** Offline CLI qualification using the candidate CAR selected by native TestOnly. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeInstalledClaudeDiagnosticSpec extends AnyWordSpec with Matchers {
  "The installed Claude diagnostic" should {
    "use only the registered fake for fixed ping and structured prompt" in {
      val producer = Path.of("").toAbsolutePath.normalize()
      val evidence = Files.createTempDirectory(Files.createDirectories(producer.resolve("target/sm-workflow/claude-diagnostic-spec")), "case-").toRealPath()
      val host = Files.createDirectory(evidence.resolve("host"))
      val home = Files.createDirectory(evidence.resolve("home"))
      val textus = Files.createDirectory(host.resolve(".textus"))
      val candidate = host.resolve("candidate.scala")
      Files.writeString(candidate, "unchanged candidate\n")
      val trace = evidence.resolve("claude.trace")
      val fake = evidence.resolve("fake-claude")
      val received = evidence.resolve("claude-request.jsonl")
      val fakeResponse = evidence.resolve("fake-response.json")
      Files.writeString(fake, "#!/bin/sh\ncat >> '" + received + "'\nprintf '\\n' >> '" + received +
        "'\nprintf '%s\\n' called >> '" + trace + "'\ncat '" + fakeResponse + "'\n")
      fake.toFile.setExecutable(true) shouldBe true
      val limits = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 180000L,
        "terminationGraceMillis" -> 1000L, "stdinBytes" -> 524288L, "stdoutBytes" -> 1048576L,
        "stderrBytes" -> 65536L, "argumentCount" -> 1L, "argumentBytes" -> 1L,
        "artifactCount" -> 1L, "artifactBytes" -> 1L, "workAreaBytes" -> 4194304L)
        .map((key, value) => key -> Json.fromLong(value))*)
      val program = Json.obj("capability" -> Json.fromString(ClaudeCode.capability),
        "identity" -> Json.fromString("fixture-claude-diagnostic"), "executable" -> Json.fromString(fake.toString),
        "fixedArguments" -> Json.arr(), "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits,
        "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin")), "allowedArtifacts" -> Json.arr(),
        "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False)
      val descriptor = SplitPhaseExplicitPartitionFixture.take(
        org.goldenport.cncf.subsystem.GenericSubsystemDescriptor.loadComponentArchive(producer.resolve("src/main/car")))
      val template = parse(descriptor.config("textus.subsystem.process-execution.plan")).toOption.get
      val grant = Json.obj("componentId" -> Json.fromString("org.simplemodeling.textus.SmWorkflow"),
        "capabilities" -> Json.arr(Json.fromString(ClaudeCode.capability)))
      val plan = template.mapObject { source =>
        Vector("workspaces", "workspaceGrants", "sbtPrograms", "gitPrograms", "gitRepositories", "validationChecks",
          "sessionCandidateWorkspaces", "workspaceInitializations").foldLeft(source) { (o, key) =>
          if (o.contains(key)) o.add(key, Json.arr()) else o
        }.add("programs", Json.arr(program)).add("grants", Json.arr(grant))
      }
      // Resolve the packaged assembly's dependencies while keeping runtime settings and dispatch isolated.
      val config = Json.obj("textus.subsystem.process-execution.plan" -> Json.fromString(plan.noSpaces),
        "textus.datastore.path" -> Json.fromString(host.resolve("workflow.sqlite").toString),
        "textus.ai.bounded-task.openai" -> Json.fromString("false"),
        "textus.ai.bounded-task.local-ollama" -> Json.fromString("false"),
        "textus.ai.codex.enabled" -> Json.fromString("false"))
      Files.writeString(textus.resolve("config.json"), config.spaces2)
      val car = Path.of(Files.readString(producer.resolve("target/sm-workflow/packaged-test-car.txt")).trim).toAbsolutePath.normalize()
      Files.isRegularFile(car) shouldBe true
      val ai = sys.props.get("smworkflow.spec.aiRuntimeCar").orElse(sys.env.get("SM_WORKFLOW_SPEC_AI_RUNTIME_CAR"))
        .map(Path.of(_)).getOrElse(Path.of(sys.props("user.home"),
          ".cncf/local/repository/car/org/simplemodeling/textus/textus-ai-runtime/0.2.3-SNAPSHOT/textus-ai-runtime-0.2.3-SNAPSHOT.car"))
      withClue("Published AiRuntime companion CAR ") { Files.isRegularFile(ai) shouldBe true }
      val prefix = Vector(producer.resolve("bin/launcher").toString, "--classpath-file",
        producer.resolve("target/cncf.d/runtime-classpath.txt").toString, "--main-class", "org.goldenport.cncf.CncfMain",
        "--", "--force-exit", "--no-default-components", "--component-file", car.toString,
        "--component-file", ai.toString,
        "--textus.test.home.path=" + home, "--textus.test.home.inherit.runtime=false",
        "--textus.test.home.inherit.repositories=true", "command", "org.simplemodeling.textus.SmWorkflow.AiRecordDiagnosticService.generateRecord")
      val ping = Json.obj("target" -> Json.fromString("claude-code"), "workKind" -> Json.fromString("ping"))
      val prompt = Json.obj("target" -> Json.fromString("claude-code"), "workKind" -> Json.fromString("independent-review"),
        "prompt" -> Json.fromString("Return a reply."), "schema" -> Json.obj("type" -> Json.fromString("object"),
          "properties" -> Json.obj("reply" -> Json.obj("type" -> Json.fromString("string"))),
          "required" -> Json.arr(Json.fromString("reply")), "additionalProperties" -> Json.False))
      val success = """{"type":"result","subtype":"success","is_error":false,"structured_output":{"reply":"pong"},"modelUsage":{"fixture-model":{}},"usage":{"total_tokens":37}}"""
      val authentication = """{"type":"result","subtype":"error_authentication","is_error":true}"""
      val invalid = """{"type":"result","subtype":"success","is_error":false,"structured_output":{"reply":42}}"""
      val cases = Vector((ping, success, "completed", "completed"), (prompt, success, "completed", "completed"),
        (ping, authentication, "refused", "authentication"), (prompt, invalid, "refused", "schema-mismatch"))
      def _run_(input: Json, index: Int): io.circe.HCursor = {
        val stdout = evidence.resolve(s"result-$index.json")
        val stderr = evidence.resolve(s"result-$index.stderr")
        val builder = new ProcessBuilder((prefix ++ Vector("--input", input.noSpaces, "--json")).asJava)
          .directory(host.toFile).redirectOutput(stdout.toFile).redirectError(stderr.toFile)
        val process = builder.start()
        process.getOutputStream.close()
        try {
          if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            process.waitFor(10, TimeUnit.SECONDS)
            fail("Installed diagnostic timed out; see " + stderr)
          }
          withClue("Installed diagnostic stderr: " + stderr + " ") { process.exitValue() shouldBe 0 }
        } finally if (process.isAlive) {
          process.destroyForcibly()
          process.waitFor(10, TimeUnit.SECONDS)
        }
        parse(Files.readString(stdout)).fold(e => fail(e.message), identity).hcursor
      }
      cases.zipWithIndex.foreach { case ((input, response, disposition, reason), index) =>
        Files.writeString(fakeResponse, response)
        val output = _run_(input, index)
        output.get[String]("target").toOption shouldBe Some("claude-code")
        output.get[String]("workKind").toOption shouldBe input.hcursor.get[String]("workKind").toOption
        output.get[String]("program").toOption shouldBe Some("fixture-claude-diagnostic")
        output.get[String]("provider").toOption shouldBe Some("claude-code")
        output.get[String]("disposition").toOption shouldBe Some(disposition)
        output.get[String]("reason").toOption shouldBe Some(reason)
        if (disposition == "completed") {
          output.get[String]("model").toOption shouldBe Some("fixture-model")
          output.get[Long]("totalTokens").toOption shouldBe Some(37L)
          output.downField("output").get[String]("reply").toOption shouldBe Some("pong")
        } else output.downField("output").focus shouldBe Some(Json.Null)
        output.get[String]("requestId").toOption.filter(_.nonEmpty) should not be empty
        output.get[Vector[Json]]("attempts").toOption shouldBe Some(Vector.empty)
        Files.readAllLines(trace).size shouldBe index + 1
        Files.readString(candidate) shouldBe "unchanged candidate\n"
        Files.exists(host.resolve(".codex-workflow")) shouldBe false
        val database = host.resolve("workflow.sqlite")
        if (Files.exists(database)) Files.size(database) shouldBe 0L
      }
      Files.readAllLines(trace).size shouldBe 4
      val requests = Files.readAllLines(received).asScala.toVector.map(line => parse(line).toOption.get.hcursor)
      requests.map(_.get[String]("prompt").toOption) shouldBe Vector(
        Some("Respond with the single field reply set to pong."), Some("Return a reply."),
        Some("Respond with the single field reply set to pong."), Some("Return a reply."))
      requests.head.downField("schema").downField("properties").downField("reply").get[Vector[String]]("enum").toOption shouldBe
        Some(Vector("pong"))
      val homeClaude = Files.writeString(home.resolve("claude"),
        "#!/bin/sh\n[ \"$USER\" = \"$(/usr/bin/id -un)\" ] || exit 10\ncat >/dev/null\ncat '" + fakeResponse + "'\n")
      homeClaude.toFile.setExecutable(true) shouldBe true
      Files.writeString(Files.createDirectory(home.resolve(".textus")).resolve("config.json"),
        Json.obj("textus.ai.claude-code.executable" -> Json.fromString(homeClaude.toString)).noSpaces)
      Files.writeString(fakeResponse, success)
      val homeResult = _run_(prompt, cases.size)
      homeResult.get[String]("program").toOption shouldBe Some("textus-ai-claude-no-tools")
      homeResult.get[String]("disposition").toOption shouldBe Some("completed")
      homeResult.downField("output").get[String]("reply").toOption shouldBe Some("pong")
      Files.readAllLines(trace).size shouldBe cases.size
      Files.readString(candidate) shouldBe "unchanged candidate\n"
      Files.exists(host.resolve(".codex-workflow")) shouldBe false
      val database = host.resolve("workflow.sqlite")
      if (Files.exists(database)) Files.size(database) shouldBe 0L
    }
  }
}
