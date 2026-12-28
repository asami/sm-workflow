package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.nio.file.attribute.FileTime
import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}
import scala.jdk.CollectionConverters.*
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.unitofwork.{UnitOfWork, UnitOfWorkInterpreter, UnitOfWorkOp}
import org.goldenport.cncf.workspace.*
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import WorkflowEvidenceBaseline.CompilerParity as P

/** BSP diagnostics beside the sbt verdict, and the workspace that binds both.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class CompilerDiagnosticParitySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import CompilerDiagnosticParityFixture.*

  private val _run = P.Run("connection-a", "compile-1", "tree-1", Vector("app/Compile"))
  private val _first = P.Diagnostic("app/A.scala", 3, P.Severity.Error, "Not found: x")
  private val _second = P.Diagnostic("app/B.scala", 5, P.Severity.Error, "Not found: y")

  private def _published(diagnostics: Vector[P.Diagnostic], source: String = "app/A.scala", reset: Boolean = true,
    connection: String = "connection-a", request: Option[String] = Some("compile-1"),
    target: String = "app/Compile"): P.Event = P.Event.Published(connection, request, target, source, reset, diagnostics)
  private val _failed: P.Event = P.Event.Completed("connection-a", "compile-1", succeeded = false)

  "Notifications of one compile request" should {
    "replace the diagnostics of a source on reset and add to them otherwise" in {
      P.collect(_run, Vector(_published(Vector(_first)), _published(Vector(_first.copy(line = 9)), reset = false),
        _published(Vector(_second), "app/B.scala"), _failed), "tree-1").diagnostics.map(_.line) shouldBe Vector(3, 9, 5)
      P.collect(_run, Vector(_published(Vector(_first)), _published(Vector.empty),
        _published(Vector(_second), "app/B.scala"), _failed), "tree-1").diagnostics shouldBe Vector(_second)
    }

    "leave out a notification that arrives after the result" in {
      val collected = P.collect(_run, Vector(_published(Vector(_first)), _failed,
        _published(Vector(_second), "app/B.scala")), "tree-1")
      collected.diagnostics shouldBe Vector(_first)
      collected.ignored shouldBe Vector(P.Ignored.Late)
      collected.verdict shouldBe P.Verdict.Failed
    }

    "supply nothing after a timeout, without a result, or for changed targets or files" in {
      val published = _published(Vector(_first))
      val cases = Vector(
        "timeout" -> P.collect(_run, Vector(published, P.Event.TimedOut("connection-a", "compile-1"), _failed), "tree-1"),
        "no-result" -> P.collect(_run, Vector(published), "tree-1"),
        "targets-changed" -> P.collect(_run,
          Vector(published, _failed, P.Event.TargetsChanged("connection-a", Vector("app/Compile"))), "tree-1"),
        "candidate-changed" -> P.collect(_run, Vector(published, _failed), "tree-2"))
      cases.foreach { case (reason, collected) =>
        collected.verdict shouldBe P.Verdict.Unavailable(reason)
        collected.diagnostics shouldBe Vector.empty
      }
      P.collect(_run, Vector(published, P.Event.TargetsChanged("connection-a", Vector("model/Compile")), _failed),
        "tree-1").diagnostics shouldBe Vector(_first)
    }

    "not depend on another checkout, request or target, in any order of arrival" in {
      val own = Vector(_published(Vector(_first)), _published(Vector(_second), "app/B.scala", request = None), _failed)
      val foreign = Gen.oneOf(
        _published(Vector(_second), connection = "connection-b"),
        _published(Vector(_second), request = Some("compile-0")),
        _published(Vector(_second), target = "model/Compile"),
        P.Event.Completed("connection-b", "compile-1", succeeded = true),
        P.Event.Completed("connection-a", "compile-0", succeeded = true),
        P.Event.TimedOut("connection-b", "compile-1"))
      val mixed = for {
        gaps <- Gen.listOfN(own.size + 1, Gen.listOf(foreign))
      } yield gaps.map(_.toVector).toVector.zipAll(own.map(Vector(_)), Vector.empty, Vector.empty)
        .flatMap { case (others, mine) => others ++ mine }
      val expected = P.collect(_run, own, "tree-1")
      val property = Prop.forAllNoShrink(mixed) { events =>
        val collected = P.collect(_run, events, "tree-1")
        collected.verdict == expected.verdict && collected.diagnostics == expected.diagnostics
      }
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }
  }

  "The comparison with sbt" should {
    "match one renderer's message inside the other and report a different line" in {
      val rendered = _first.copy(message = "[error] 3 |  Not found:   x")
      val bsp = P.collect(_run, Vector(_published(Vector(_first)),
        _published(Vector(_second.copy(line = 6)), "app/B.scala"), _failed), "tree-1")
      val comparison = P.compare(P.Verdict.Failed, Vector(rendered, _second), bsp)
      comparison.matched shouldBe Vector(rendered)
      comparison.moved shouldBe Vector(P.Moved(_second, _second.copy(line = 6)))
      comparison.agrees shouldBe false
      P.compare(P.Verdict.Failed, Vector(rendered), P.collect(_run, Vector(_published(Vector(_first)), _failed),
        "tree-1")).agrees shouldBe true
    }

    "not take a longer name for the same message" in {
      val bsp = P.collect(_run, Vector(_published(Vector(_first.copy(message = "Not found: x2"))), _failed), "tree-1")
      val comparison = P.compare(P.Verdict.Failed, Vector(_first), bsp)
      comparison.matched shouldBe Vector.empty
      comparison.sbtOnly shouldBe Vector(_first)
      comparison.bspOnly.map(_.message) shouldBe Vector("Not found: x2")
    }

    "count equal diagnostics as often as they occur" in {
      val bsp = P.collect(_run, Vector(_published(Vector(_first)), _failed), "tree-1")
      val comparison = P.compare(P.Verdict.Failed, Vector(_first, _first), bsp)
      comparison.matched shouldBe Vector(_first)
      comparison.sbtOnly shouldBe Vector(_first)
    }

    "keep the sbt failure and its diagnostics whatever BSP reports" in {
      val event = Gen.oneOf(_published(Vector.empty), _published(Vector(_first)), _published(Vector(_second), "app/B.scala"),
        P.Event.Completed("connection-a", "compile-1", succeeded = true), _failed,
        P.Event.TimedOut("connection-a", "compile-1"), P.Event.TargetsChanged("connection-a", Vector("app/Compile")))
      val property = Prop.forAllNoShrink(Gen.listOf(event), Gen.oneOf("tree-1", "tree-2")) { (events, candidate) =>
        val comparison = P.compare(P.Verdict.Failed, Vector(_first, _second), P.collect(_run, events.toVector, candidate))
        comparison.verdict == P.Verdict.Failed &&
          (comparison.matched ++ comparison.moved.map(_.sbt) ++ comparison.sbtOnly).toSet == Set(_first, _second)
      }
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }
  }

  "The bound workspace of an app and a model module" should {
    "stay the same after timestamp refreshes of module streams and change with every tracked input" in {
      Given("two modules, a 65 MiB unrelated file, a nested Git checkout, links and the six recorded stream files")
      val base = newDirectory("workspace-")
      val root = Files.createDirectories(base.resolve("repository"))
      val app = write(root, "app/src/main/scala/sample/App.scala", "package sample\nobject App\n")
      write(root, "model/src/main/scala/sample/Model.scala", "package sample\nobject Model\n")
      write(root, "build.sbt", "lazy val model = project\nlazy val app = project.dependsOn(model)\n")
      val configuration = write(root, "target/application.conf", "limit = 1\n")
      val other = write(root, "src/main/scala/target/Other.scala", "object Other\n")
      git(root, "init", "-q")
      git(root, "add", "-f", ".")
      val streams = Vector(
        "app/target/streams/compile/externalDependencyClasspath/_global/streams/export",
        "app/target/streams/compile/managedClasspath/_global/streams/export",
        "app/target/streams/compile/unmanagedClasspath/_global/streams/export",
        "app/target/streams/compile/unmanagedJars/_global/streams/export",
        "model/target/streams/_global/ivyConfiguration/_global/streams/out",
        "model/target/streams/compile/unmanagedJars/_global/streams/export").map(write(root, _, "recorded\n"))
      val large = new java.io.RandomAccessFile(root.resolve("unrelated.data").toFile, "rw")
      try large.setLength(65L * 1024L * 1024L) finally large.close()
      val nested = write(root, "vendor/nested/Nested.scala", "object Nested\n")
      Files.createDirectory(root.resolve("vendor/nested/.git"))
      val link = Files.createSymbolicLink(root.resolve("linked"), app)

      withCore(base, plan(root, Vector.empty, Vector.empty)) { core =>
        def _digest_(): String = interpret(core, UnitOfWorkOp.ScalaToolBind(ScalaToolWorkspaceTarget(workspace, "tree-1"))).digest
        val bound = _digest_()

        When("sbt writes the same bytes to the stream files at a later time")
        streams.foreach { path =>
          val bytes = Files.readAllBytes(path)
          val modified = Files.getLastModifiedTime(path)
          Files.write(path, bytes)
          Files.setLastModifiedTime(path, FileTime.fromMillis(modified.toMillis + 5000L))
          Files.getLastModifiedTime(path) should not be modified
          Files.readAllBytes(path).toVector shouldBe bytes.toVector
        }
        Files.writeString(nested, "object NestedChanged\n")

        Then("the candidate is the same, and the nested checkout does not belong to it")
        _digest_() shouldBe bound

        When("tracked inputs or a link change")
        Vector(app, configuration, other, root.resolve("build.sbt")).foreach { path =>
          val before = _digest_()
          Files.writeString(path, Files.readString(path) + "// changed\n")
          withClue(root.relativize(path).toString + ": ") { _digest_() should not be before }
        }
        val before = _digest_()
        Files.delete(link)
        Files.createSymbolicLink(link, other)

        Then("each change gives another candidate")
        _digest_() should not be before
      }
    }
  }
}

/** Compiles one small build with sbt and through its BSP server. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
@org.scalatest.tags.Slow
final class CompilerDiagnosticParityLiveSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import CompilerDiagnosticParityFixture.*
  import GoalPhaseNativeValidation as N
  import WorkflowSbtValidation as T

  private final case class LiveCase(identity: String, operation: SbtOperation, source: String, text: String,
    edited: String, errors: Int)

  "sbt and its BSP server" should {
    "agree on the verdict, place and message of each paired case, bound to one candidate" in {
      Given("a build whose app module and tests use a definition of its model module")
      val base = newDirectory("live-")
      val root = Files.createDirectories(base.resolve("repository"))
      val model = "model/src/main/scala/sample/Model.scala"
      val app = "app/src/main/scala/sample/App.scala"
      val test = "app/src/test/scala/sample/AppCheck.scala"
      val modeltext = "package sample\nobject Model {\n  def label(value: Int): String = value.toString\n" +
        "  def size(value: String): Int = value.length\n}\n"
      write(root, "project/build.properties", "sbt.version=1.9.7\n")
      write(root, "build.sbt", "ThisBuild / scalaVersion := \"3.3.8\"\nlazy val model = project\n" +
        "lazy val app = project.dependsOn(model)\n")
      write(root, ".gitignore", "target/\n.bsp/\n")
      write(root, model, modeltext)
      write(root, app, "package sample\nobject App {\n  val first = Model.label(1)\n  val second = Model.label(2)\n}\n")
      write(root, test, "package sample\nobject AppCheck {\n  val first = Model.size(\"a\")\n  val second = Model.size(\"b\")\n}\n")
      git(root, "init", "-q")
      git(root, "add", ".")
      val prepared = new ProcessBuilder(TypedSbtHostPlanFixture.normalExecutable.toString, ";bspConfig;Test/compile")
        .directory(root.toFile).redirectErrorStream(true).redirectOutput(base.resolve("prepare.log").toFile).start()
      withClue(base.resolve("prepare.log").toString + ": ") {
        try prepared.waitFor(300, TimeUnit.SECONDS) shouldBe true finally prepared.destroy()
        prepared.exitValue() shouldBe 0
      }
      val arguments = io.circe.parser.parse(Files.readString(root.resolve(".bsp/sbt.json"))).toOption.get
        .hcursor.get[Vector[String]]("argv").toOption.get
      val cases = Vector(
        LiveCase("compile-local", SbtOperation.Compile, app, "Model.label(2)", "Model.missing(2)", 1),
        LiveCase("compile-shared", SbtOperation.Compile, model, "label(value: Int)", "label(value: Boolean)", 2),
        LiveCase("test-compile-local", SbtOperation.TestCompile, test, "Model.size(\"b\")", "Model.missing(2)", 1),
        LiveCase("test-compile-shared", SbtOperation.TestCompile, model, "size(value: String)", "size(value: Boolean)", 2))

      val programs = plan(root, Vector(SbtOperation.Compile, SbtOperation.TestCompile), arguments)
      val outcomes = try withCore(base, programs) { core =>
        // One run reports every case, because each run starts several sbt processes.
        cases.map { value => value.identity -> scala.util.Try {
          val original = Files.readString(root.resolve(value.source))
          val reported = if (value.operation == SbtOperation.Compile) app else test
          val edited = original.replace(value.text, value.edited)
            .replace("Boolean): Int = value.length", "Boolean): Int = 0")
          edited should not be original
          Files.writeString(root.resolve(value.source), edited)
          // The binding admits the output directory of the failed target in another
          // classpath position only when the compiler started without that directory.
          if (value.operation == SbtOperation.TestCompile) deleteTree(root.resolve("app/target/scala-3.3.8/test-classes"))
          try {
            When("the retained check of case " + value.identity + " fails in sbt")
            val kind = if (value.operation == SbtOperation.Compile) T.Kind.Compile else T.Kind.TestCompile
            val candidate = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
            val check = N.Check("check", 1, kind, managedWorkspace = Some(workspace.value))
            val attempt = interpret(core, UnitOfWorkOp.SbtExecAttempt(SbtTarget(workspace, compilerEvidenceRequested = true),
              value.operation))
            val payload = N.attemptPayloadC(N.Payload("12", "S1", candidate, Vector(check), Vector.empty, None),
              check, 0, attempt).toOption.get
            val receipt = payload.receipts.head
            receipt.exitCode shouldBe Some(1)
            val evidence = SbtCompilerEvidence.decodeRetainedC(payload.compilerEvidence.head.sidecar,
              receipt.processObservation.get).toOption.get
            evidence.disposition shouldBe SbtCompilerEvidenceDisposition.Authoritative
            val sbt = evidence.diagnostics.map(x => P.Diagnostic(root.toRealPath().relativize(Path.of(x.source.path)).toString,
              x.line.get, P.Severity.Error, x.message))
            sbt.size shouldBe value.errors
            sbt.map(_.source).distinct shouldBe Vector(reported)

            Then("target discovery binds the failed check to one BSP target of the same candidate")
            val reference = interpret(core, UnitOfWorkOp.ScalaToolBind(ScalaToolWorkspaceTarget(workspace, candidate.tree)))
            val path = WorkspaceRelativePath.parseC(reported).toOption.get
            val discovery = interpret(core, UnitOfWorkOp.ScalaToolExecAttempt(ScalaToolBspDiscoveryTarget(reference, "local", path),
              ScalaToolOperation.BspTargetDiscovery)) match {
              case ScalaToolExecutionAttempt.Observed(x) => x.targetDiscovery.getOrElse(fail("No target: " + x.observation))
              case x => fail("BSP discovery did not return: " + x)
            }
            val uri = root.resolve(reported).toUri.toString
            val point = DeterministicRepair.Position(sbt.head.line - 1, 0)
            val material = DeterministicRepair.CompilerMaterial("fixture", "12", candidate.tree, "12:check", reported,
              workspace.value, DeterministicRepair.Document(uri, "1", 1, Files.readString(root.resolve(reported))),
              DeterministicRepair.Diagnostic("scala-compiler", uri, "1", 1, "compiler-error",
                DeterministicRepair.Range(point, point), sbt.head.message))
            ScalaMetalsProcess.compilerBspBinding(core, payload, "check", material, workspace, discovery).nonEmpty shouldBe true

            And("the BSP server reports the same failure for that target")
            val target = discovery.candidates.head.buildTargetUri
            BspSession.use(root, arguments, base.resolve(value.identity + ".log")) { session =>
              val bsp = session.compile(target, "compile-1", reference.digest)
              val comparison = P.compare(P.Verdict.Failed, sbt, bsp)
              Files.writeString(base.resolve(value.identity + "-comparison.txt"), comparison.toString + "\n" + bsp)
              withClue(comparison.toString + ": ") { comparison.agrees shouldBe true }

              When("the source is restored and compiled in the same session")
              Files.writeString(root.resolve(value.source), original)
              val repaired = session.compile(target, "compile-2", "restored")
              repaired.verdict shouldBe P.Verdict.Succeeded
              repaired.diagnostics shouldBe Vector.empty
            }

            And("the restored source no longer belongs to the failed check")
            ScalaMetalsProcess.compilerBspBinding(core, payload, "check", material, workspace, discovery) shouldBe None
          } finally Files.writeString(root.resolve(value.source), original)
        } }
      } finally stopServer(root, arguments, base.resolve("shutdown.log"))

      Then("every case agrees, and the server that target discovery started has ended")
      outcomes.collect { case (identity, scala.util.Failure(e)) => identity + ": " + e } shouldBe Vector.empty
      withClue(base.toString + ": ") { serverRuns(root) shouldBe false }
    }
  }
}

private[admission] object CompilerDiagnosticParityFixture {
  val workspace: WorkspaceId = WorkspaceId.parseC("compiler-parity").toOption.get

  def newDirectory(prefix: String): Path = Files.createTempDirectory(
    Files.createDirectories(Path.of("target/sm-workflow/work/compiler-parity").toAbsolutePath), prefix).toRealPath()

  def write(root: Path, name: String, text: String): Path = {
    val path = root.resolve(name)
    Files.createDirectories(path.getParent)
    Files.writeString(path, text)
  }

  /** sbt keeps this file while the server of the build runs. */
  def serverRuns(root: Path): Boolean = Files.exists(root.resolve("project/target/active.json"))

  /** Ends the sbt server of this build only, through the command line of its own connection file. */
  def stopServer(root: Path, bsp: Vector[String], log: Path): Unit = if (serverRuns(root)) {
    val command = bsp.filterNot(_ == "-bsp") ++ Vector("--java-client", "shutdown")
    val process = new ProcessBuilder(command*).directory(root.toFile).redirectErrorStream(true)
      .redirectOutput(log.toFile).start()
    if (!process.waitFor(60, TimeUnit.SECONDS)) process.destroy()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
    while (serverRuns(root) && System.nanoTime() < deadline) Thread.sleep(200)
  }

  def deleteTree(path: Path): Unit = if (Files.exists(path)) {
    val entries = Files.walk(path)
    try entries.sorted(java.util.Comparator.reverseOrder[Path]()).iterator().asScala.foreach(Files.delete)
    finally entries.close()
  }

  def git(root: Path, arguments: String*): Unit = {
    val process = new ProcessBuilder(("git" +: arguments)*).directory(root.toFile).inheritIO().start()
    require(process.waitFor() == 0, "The fixture repository is unavailable")
  }

  def withCore[A](base: Path, plan: Json)(task: ActionCall.Core => A): A =
    P34CompilerEvidenceFixture.withFixtureCore(Files.createDirectories(base.resolve("host")), plan.noSpaces)(task)

  def interpret[A](core: ActionCall.Core, operation: UnitOfWorkOp[A]): A = {
    val uow = new UnitOfWork(core.executionContext)
    try {
      val result = new UnitOfWorkInterpreter(uow).interpret(operation)
      result.toOption.getOrElse(throw new IllegalStateException("Typed operation failed: " + result))
    } finally uow.dispose()
  }

  /** `bsp` is the command line of the connection file that sbt wrote for this build. */
  def plan(root: Path, checks: Vector[SbtOperation], bsp: Vector[String]): Json = {
    val owner = Json.fromString(SmWorkflowComponent.componentId.name)
    val identity = Json.fromString(workspace.value)
    def _strings_(values: Vector[String]): Json = Json.fromValues(values.map(Json.fromString))
    val environment = Json.obj("HOME" -> Json.fromString(System.getProperty("user.home")),
      "JAVA_HOME" -> Json.fromString(System.getProperty("java.home")),
      "PATH" -> Json.fromString(Path.of(System.getProperty("java.home"), "bin").toString + java.io.File.pathSeparator +
        sys.env.getOrElse("PATH", "/usr/bin:/bin")))
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 30000L, "executionTimeoutMillis" -> 180000L,
      "terminationGraceMillis" -> 5000L, "stdinBytes" -> 1048576L, "stdoutBytes" -> 1048576L, "stderrBytes" -> 1048576L,
      "argumentCount" -> 128L, "argumentBytes" -> 2097152L, "artifactCount" -> 16L, "artifactBytes" -> 2097152L,
      "workAreaBytes" -> 134217728L).map { case (name, value) => name -> Json.fromLong(value) }*)
    val sbt = checks.map { operation =>
      val wire = if (operation == SbtOperation.Compile) "compile" else "test-compile"
      Json.obj("target" -> identity, "operation" -> Json.fromString(wire), "capability" -> Json.fromString("parity-" + wire),
        "identity" -> Json.fromString("parity-" + wire), "sbtExecutable" ->
          Json.fromString(TypedSbtHostPlanFixture.normalExecutable.toString), "limits" -> limits, "environment" -> environment)
    }
    val tools = Option.when(bsp.nonEmpty)(Json.obj("target" -> identity, "profile" -> Json.fromString("local"),
      "operation" -> Json.fromString("bsp-target-discovery"), "capability" -> Json.fromString("parity-bsp"),
      "identity" -> Json.fromString("parity-bsp"), "toolExecutable" -> Json.fromString(bsp.head),
      "toolArguments" -> _strings_(bsp.tail), "bspExecutable" -> Json.fromString(bsp.head), "bspArguments" -> _strings_(bsp.tail),
      "rules" -> Json.arr(), "writableCaches" -> _strings_(Vector(".sbt", ".ivy2", "Library/Caches/Coursier")
        .map(Path.of(System.getProperty("user.home")).resolve(_)).filter(Files.isDirectory(_)).map(_.toString)),
      "limits" -> limits, "environment" -> environment)).toVector
    val capabilities = (sbt ++ tools).map(_.hcursor.get[String]("capability").toOption.get)
    val empty = Vector("programs", "gitPrograms", "gitRepositories", "validationChecks", "sessionCandidateWorkspaces",
      "workspaceInitializations", "flutterPrograms").map(_ -> Json.arr())
    Json.obj((Vector("schema" -> Json.fromString("cncf.runtime-process-execution.v11"),
      "grants" -> (if (capabilities.isEmpty) Json.arr()
        else Json.arr(Json.obj("componentId" -> owner, "capabilities" -> _strings_(capabilities)))),
      "workspaces" -> Json.arr(Json.obj("identity" -> identity, "root" -> Json.fromString(root.toString))),
      "workspaceGrants" -> Json.arr(Json.obj("componentId" -> owner, "workspaceId" -> identity,
        "access" -> Json.fromString("manage"))),
      "sbtPrograms" -> Json.fromValues(sbt), "scalaToolPrograms" -> Json.fromValues(tools)) ++ empty)*)
  }

  /** One connection to the BSP server of a build. The shared bridge asks for
    * targets only, so this specification reads the diagnostics itself. */
  final class BspSession private (root: Path, process: Process) {
    private val _messages = new LinkedBlockingQueue[Json]()
    private val _wait_millis = 180000L
    private var _identity = 0

    private val _reader = new Thread(() => {
      val input = new java.io.BufferedInputStream(process.getInputStream)
      def _line_(): Option[String] = {
        val bytes = new java.io.ByteArrayOutputStream()
        var next = input.read()
        while (next >= 0 && next != '\n') { bytes.write(next); next = input.read() }
        Option.when(next >= 0 || bytes.size > 0)(bytes.toString(UTF_8).trim)
      }
      var open = true
      try while (open) {
        val headers = Iterator.continually(_line_()).takeWhile(_.exists(_.nonEmpty)).flatten.toVector
        headers.collectFirst { case x if x.toLowerCase.startsWith("content-length:") => x.drop(15).trim.toInt } match {
          case Some(length) => io.circe.parser.parse(new String(input.readNBytes(length), UTF_8)).foreach(_messages.put)
          case None => open = false
        }
      } catch { case _: java.io.IOException => () }
    }, "compiler-parity-bsp")
    _reader.setDaemon(true)
    _reader.start()

    private def _send(fields: (String, Json)*): Unit = {
      val body = Json.obj((("jsonrpc" -> Json.fromString("2.0")) +: fields)*).noSpaces.getBytes(UTF_8)
      val output = process.getOutputStream
      output.write(s"Content-Length: ${body.length}\r\n\r\n".getBytes(UTF_8))
      output.write(body)
      output.flush()
    }

    /** The response, or none after the timeout, and the notifications that came before it. */
    private def _call(method: String, parameters: Json): (Option[Json], Vector[Json]) = {
      _identity += 1
      _send("id" -> Json.fromInt(_identity), "method" -> Json.fromString(method), "params" -> parameters)
      val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(_wait_millis)
      val notifications = Vector.newBuilder[Json]
      var result = Option.empty[Json]
      var waiting = true
      while (waiting) Option(_messages.poll(math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) match {
        case None => waiting = false
        case Some(message) if message.hcursor.downField("method").succeeded => notifications += message
        case Some(message) if message.hcursor.downField("id").focus
            .exists(id => id.asString.orElse(id.asNumber.map(_.toString)).contains(_identity.toString)) =>
          result = Some(message)
          waiting = false
        case Some(_) => ()
      }
      result -> notifications.result()
    }

    private def _initialize(): Unit = {
      val (result, _) = _call("build/initialize", Json.obj("displayName" -> Json.fromString("sm-workflow specification"),
        "version" -> Json.fromString("1"), "bspVersion" -> Json.fromString("2.1.0"),
        "rootUri" -> Json.fromString(root.toUri.toString),
        "capabilities" -> Json.obj("languageIds" -> Json.arr(Json.fromString("scala")))))
      require(result.exists(_.hcursor.downField("result").succeeded), "The BSP server did not start: " + result)
      _send("method" -> Json.fromString("build/initialized"), "params" -> Json.obj())
    }

    def compile(target: String, request: String, candidate: String): P.Collected = {
      val identity = Json.obj("uri" -> Json.fromString(target))
      val (result, notifications) = _call("buildTarget/compile", Json.obj("targets" -> Json.arr(identity),
        "originId" -> Json.fromString(request)))
      // BSP numbers lines from 0 and names files by URI.
      val published = notifications.filter(_.hcursor.get[String]("method").toOption.contains("build/publishDiagnostics"))
        .map(_.hcursor.downField("params")).map { value =>
          val source = root.relativize(Path.of(java.net.URI.create(value.downField("textDocument").get[String]("uri")
            .toOption.get)).toRealPath()).toString
          P.Event.Published(root.toString, value.get[String]("originId").toOption,
            value.downField("buildTarget").get[String]("uri").toOption.get, source,
            value.get[Boolean]("reset").toOption.contains(true),
            value.get[Vector[Json]]("diagnostics").toOption.get.map(_.hcursor).map(x => P.Diagnostic(source,
              x.downField("range").downField("start").get[Int]("line").toOption.get + 1,
              x.get[Int]("severity").toOption match {
                case Some(1) => P.Severity.Error
                case Some(2) => P.Severity.Warning
                case _ => P.Severity.Information
              }, x.get[String]("message").toOption.get)))
        }
      val end = result.fold(P.Event.TimedOut(root.toString, request): P.Event)(x =>
        P.Event.Completed(root.toString, request, _succeeded(x)))
      P.collect(P.Run(root.toString, request, candidate, Vector(target)), published :+ end, candidate)
    }

    /** sbt 1.9.7 answers a failed compilation with an error, not with a status code.
      * Another error says nothing about the source, so it is no verdict. */
    private def _succeeded(response: Json): Boolean = {
      val error = response.hcursor.downField("error")
      if (error.succeeded) {
        if (!error.get[String]("message").toOption.exists(_.endsWith("Compilation failed")))
          throw new IllegalStateException("The BSP compilation gave no verdict: " + response.noSpaces)
        false
      } else response.hcursor.downField("result").get[Int]("statusCode").toOption.contains(1)
    }

    private def _close(): Unit = {
      // The sbt server outlives its clients. `stopServer` ends it after the last session.
      try {
        _call("build/shutdown", Json.Null)
        _send("method" -> Json.fromString("build/exit"))
      } catch { case _: java.io.IOException => () }
      if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroy()
    }
  }

  object BspSession {
    def use[A](root: Path, command: Vector[String], log: Path)(task: BspSession => A): A = {
      val process = new ProcessBuilder(command*).directory(root.toFile).redirectError(log.toFile).start()
      val session = new BspSession(root, process)
      try {
        session._initialize()
        task(session)
      } finally session._close()
    }
  }
}
