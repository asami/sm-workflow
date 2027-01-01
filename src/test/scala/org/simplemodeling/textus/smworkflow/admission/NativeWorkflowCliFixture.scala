package org.simplemodeling.textus.smworkflow.admission

import java.net.{HttpURLConnection, InetSocketAddress, ServerSocket, URI}
import java.nio.file.{Files, Path, StandardOpenOption}
import java.util.concurrent.TimeUnit
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import io.circe.Json
import io.circe.parser.parse
import org.goldenport.Consequence
import org.goldenport.cncf.component.builtin.BuiltinComponentIdentity
import org.goldenport.cncf.processexecution.{GitOperationKind, SbtOperation}
import org.goldenport.cncf.validation.{ValidationDiscoveryV1 as D, ValidationMetadataV1 as M}
import org.goldenport.convert.ValueReader
import org.goldenport.record.io.RecordDecoder
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import org.simplemodeling.textus.smworkflow.admission.metafixture.SelectedMetadataFixtureSpec
import org.simplemodeling.textus.smworkflow.admission.typedmetafixture.{TypedMetadataFixture, TypedMetadataFixtureSpec}
import GoalPhaseAcceptanceBoundary as A

/** Ordinary native host files and bounded, scenario-owned child processes.
  * Selected inputs are specification data, never genuine Human/review evidence.
  * No Workflow state is read or seeded by this caller.
  * @since   Oct. 13, 2026
  *  version Oct. 28, 2026
  *  version Nov. 27, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
private[admission] object NativeWorkflowCliFixture {
  private val _primary = Path.of("").toAbsolutePath.normalize
  private val _car_descriptor = Files.readString(_primary.resolve("src/main/car/assembly-descriptor.yaml"))
  /** The development version under test, as the packaged assembly declares it. */
  val componentVersion: String = _descriptor_line("version: ").trim.stripPrefix("version: ")
  private def _descriptor_line(prefix: String): String = _car_descriptor.linesIterator.find(_.startsWith(prefix))
    .getOrElse(throw new AssertionError("The packaged assembly descriptor declares no " + prefix.trim))
  private val _participant = "participant"
  private val _component = SmWorkflowComponent.componentId.name
  private val _service = GoalPhaseNativeRun.startOperation.service
  private val _environment = Map("PATH" -> "/usr/bin:/bin", "GIT_TERMINAL_PROMPT" -> "0",
    "GIT_CONFIG_NOSYSTEM" -> "1", "GIT_CONFIG_GLOBAL" -> "/dev/null", "LC_ALL" -> "C")

  /** Decode public delegated work. A Review or DeliveryAcceptance shows check evidence in place of the receipts. */
  def delegateWork(work: Json): Either[String, StandaloneFixExecution.Work] =
    GoalPhaseNativeMetadata.normalizePublicJson(work).left.map(_.toString).flatMap { normalized =>
      val decodable = normalized.hcursor.downField("state").withFocus(_.mapObject(state =>
        if (state.contains("checkEvidence") && !state.contains("receipts")) state.add("receipts", Json.arr()) else state))
        .top.getOrElse(normalized)
      decodable.as[StandaloneFixExecution.Work].left.map(_.message)
    }

  /** Invoke the selected candidate archive through the installed CNCF runtime. */
  def candidateCommand(car: Path): Vector[String] = {
    val executable = sys.props.get("smworkflow.spec.cncfCommand").orElse(sys.env.get("SM_WORKFLOW_SPEC_CNCF_COMMAND"))
      .map(Path.of(_)).getOrElse {
        sys.env.getOrElse("PATH", "").split(java.io.File.pathSeparator).iterator.filter(_.nonEmpty)
          .map(x => Path.of(x).toAbsolutePath.normalize.resolve("cncf"))
          .find(x => Files.isRegularFile(x) && Files.isExecutable(x)).get
      }
    require(executable.isAbsolute && Files.isRegularFile(executable) && Files.isExecutable(executable))
    require(car.isAbsolute && Files.isRegularFile(car))
    val archive = new java.util.zip.ZipFile(car.toFile)
    val minimum = try {
      val stream = archive.getInputStream(archive.getEntry("car-runtime-manifest.json"))
      val content = try new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8) finally stream.close()
      parse(content).toOption.get.hcursor.downField("runtime").downField("cncf").get[String]("minimum").toOption.get
    } finally archive.close()
    val runtime = sys.props.get("smworkflow.spec.cncfRuntime").orElse(sys.env.get("SM_WORKFLOW_SPEC_CNCF_RUNTIME"))
      .getOrElse(minimum)
    Vector(executable.toString, "--runtime", runtime, car.toString, "command", "--force-exit", "--no-default-components")
  }

  def publicPlan(value: GoalPhaseOrderedProgression.Plan): V.GoalPhaseOrderedPlan =
    V.GoalPhaseOrderedPlan(value.identity, value.revision, value.phase, value.repository,
      value.steps.map(s => V.GoalPhaseOrderedStep(s.identity, s.purpose, s.ownedPaths, s.dependencies, s.checks,
        s.actionPolicy.map(p => { import io.circe.syntax.*; GoalPhaseNativeMetadata.record(p.asJson) }),
        s.workClassification.map(c => { import io.circe.syntax.*; GoalPhaseNativeMetadata.record(c.asJson) }))),
      value.phaseChecks, value.repairLimit, A.publicAdoption(value.acceptance),
      A.publicEffective(value.effectiveAcceptance), value.phaseRepairInventory,
      value.phaseReviewClassification.map(c => { import io.circe.syntax.*; GoalPhaseNativeMetadata.record(c.asJson) }),
      value.allowDependencyRepair, value.allowSharedCliUpdate, value.deliverySynchronization, value.dependencyWorktreeEdge)

  final case class Invocation(argv: Vector[String], pid: Long, stdout: Path, stderr: Path) {
    def logs: String = s"argv=$argv; pid=$pid; stdout=$stdout; stderr=$stderr\n" +
      Files.readString(stdout) + "\n" + Files.readString(stderr)
  }
  final case class Result(exitCode: Int, invocation: Invocation) {
    def boundedDiagnostic: String =
      s"exit=$exitCode; argv=${invocation.argv.mkString(" ").take(1024)}; pid=${invocation.pid}; " +
        s"stdout=${invocation.stdout}; stderr=${invocation.stderr}\n" +
        Files.readString(invocation.stdout).take(4096) + "\n" + Files.readString(invocation.stderr).take(4096)
    /** Large-output qualifications retain full captures but never embed them
      * into a failed assertion or decoder diagnostic. */
    def businessBounded[A: ValueReader]: A = {
      val location = s"exit=$exitCode; stdout=${invocation.stdout}; stderr=${invocation.stderr}"
      require(exitCode == 0, location)
      val record = new RecordDecoder().json(Files.readString(invocation.stdout)).toOption
        .getOrElse(throw new AssertionError("Cannot decode retained business JSON; " + location))
      summon[ValueReader[A]].readC(record).toOption
        .getOrElse(throw new AssertionError("Cannot decode selected business contract; " + location))
    }
    def business[A: ValueReader]: A = {
      require(exitCode == 0, invocation.logs)
      val record = _take(new RecordDecoder().json(Files.readString(invocation.stdout)), invocation.logs)
      _take(summon[ValueReader[A]].readC(record), invocation.logs)
    }
  }

  /** Finite test-only waits for an explicitly selected installed invocation. */
  final case class InstalledCallWait(completionTimeoutMillis: Long, terminationGraceMillis: Long) {
    require(completionTimeoutMillis > 0 && terminationGraceMillis > 0,
      "Installed caller waits must be positive and finite")
    require(completionTimeoutMillis <= Long.MaxValue / 1000000L && terminationGraceMillis <= Long.MaxValue / 1000000L,
      "Installed caller waits must fit finite nanosecond bounds")
  }

  /** A normally installed CNCF entry running the freshly packaged candidate. */
  final case class PackagedInstalled(executable: Path, car: Path, runtime: Option[String] = None,
    testDescriptor: Option[Path] = None, companionCars: Vector[Path] = Vector.empty) {
    require(executable.isAbsolute && Files.isRegularFile(executable) && Files.isExecutable(executable),
      "Select an actual absolute installed CNCF executable")
    require(car.isAbsolute && Files.isRegularFile(car), "Select the actual packaged candidate CAR")
    require(runtime.forall(_.matches("[A-Za-z0-9._-]+")), "Select a valid ordinary runtime version")
    require((testDescriptor.toVector ++ companionCars).forall(path => path.isAbsolute && Files.isRegularFile(path)))
  }

  /** The AI SPI companion CAR: an explicit selection, or the ordinary local publication. */
  def offlineAiRuntimeCar: Path = {
    val car = sys.props.get("smworkflow.spec.aiRuntimeCar").orElse(sys.env.get("SM_WORKFLOW_SPEC_AI_RUNTIME_CAR"))
      .map(Path.of(_)).getOrElse(Path.of(System.getProperty("user.home"), ".cncf/local/repository/car/org/simplemodeling/textus/textus-ai-runtime/0.2.4-SNAPSHOT/textus-ai-runtime-0.2.4-SNAPSHOT.car"))
    require(car.isAbsolute && Files.isRegularFile(car), "Select an existing AiRuntime companion CAR")
    car
  }

  def runtimeArguments(runtime: Option[String]): Vector[String] =
    runtime.toVector.flatMap(version => Vector("--runtime", version))

  enum MetadataDenial {
    case Allowed, MissingSbtCapability, MissingWorkspaceManage, WrongSuiteAllowlist
  }

  /** Explicit specification host option; policy does not imply a Create grant.
    * The existing named managed SQL purpose is selected independently in the
    * ordinary storage plan. No operation input carries these selectors.
    */
  final case class JournalHost(policy: DevelopmentJournal.Policy, grantCreate: Boolean = true) {
    def values: Map[String, String] = {
      val declared = Json.obj("schemaVersion" -> Json.fromString(DevelopmentJournal.schemaVersion),
        "storeName" -> Json.fromString(policy.storeName), "collection" -> Json.fromString(policy.collection.print))
      val plan = ThreeWorkflowNormalHostFixture.storagePlan.mapObject { fields =>
        if (!grantCreate) fields else fields.add("records", Json.fromValues(fields("records").get.asArray.get :+
          Json.obj("componentId" -> Json.fromString(SmWorkflowComponent.componentId.name),
            "storeName" -> Json.fromString(policy.storeName), "collection" -> Json.fromString(policy.collection.print))))
      }
      Map(DevelopmentJournal.declaration.name -> declared.noSpaces,
        "textus.subsystem.storage.plan" -> plan.noSpaces)
    }
  }

  /** Reopen only an actual producer's retained normal host configuration.
    * This changes component loading in the fixture descriptor, never records,
    * workflow envelopes, store purpose, provider, collection or database path.
    */
  def journalReader(root: Path, plan: GoalPhaseOrderedProgression.Plan): Scenario = {
    require(root.isAbsolute && root.normalize == root && Files.isDirectory(root), "Select the actual producer root")
    val config = _take(parse(Files.readString(root.resolve(".textus/config.json")))
      .fold(error => Consequence.stateConflict(error.message), Consequence.success), "Retained producer host")
    val host = _take(config.hcursor.get[String]("sm-workflow.runtime.definition")
      .left.map(_.message).flatMap(raw => parse(raw).left.map(_.message))
      .fold(Consequence.stateConflict(_), ThreeWorkflowRuntimeParameters.decodeDefinitionC), "Retained producer definition")
    require(config.hcursor.get[String](DevelopmentJournal.declaration.name).isRight, "Producer must explicitly configure Journal")
    val descriptor = root.resolve(".textus/assembly.yaml")
    val original = Files.readString(descriptor)
    require(original.contains("components: []"), "Only the direct producer fixture descriptor is selected")
    Files.writeString(descriptor, original.replace("components: []",
      "components:\n  - namespace: org.simplemodeling.textus\n    id: SmWorkflow\n    version: " + componentVersion))
    new Scenario(root, host, plan, None, None)
  }

  /** Public CLI continuation of a real direct-operation producer. Only the normal
    * assembly descriptor is selected here; no Workflow data is reconstructed. */
  final class ProducerClient(val root: Path) {
    require(root.isAbsolute && Files.isRegularFile(root.resolve(".textus/config.json")))
    private val descriptor = root.resolve(".textus/assembly.yaml")
    private val original = Files.readString(descriptor)
    require(original.contains("components: []"), "Select the actual direct producer descriptor once")
    Files.writeString(descriptor, original.replace("components: []",
      "components:\n  - namespace: org.simplemodeling.textus\n    id: SmWorkflow\n    version: " + componentVersion))
    private var index = 0
    def call(service: String, operation: String, parameters: Vector[String]): Result = {
      require(Set("SplitPhaseService", "RepositorySyncService", "JournalService")(service))
      val argv = Vector(_primary.resolve("bin/launcher").toString, "--classpath-file",
        _primary.resolve("target/cncf.d/runtime-classpath.txt").toString, "--main-class",
        "org.goldenport.cncf.CncfMain", "--", "--force-exit", "--component-dev-dir", _primary.toString,
        s"--textus.assembly.descriptor=$descriptor", "command", s"$_component.$service.$operation") ++
        parameters ++ Vector("--json")
      val logs = Files.createDirectories(root.resolve("consumer-logs"))
      val stdout = logs.resolve(s"$index.stdout.json")
      val stderr = logs.resolve(s"$index.stderr")
      index += 1
      require(!Files.exists(stdout) && !Files.exists(stderr), "Retain every actual invocation")
      val process = new ProcessBuilder(argv.asJava).directory(root.toFile)
        .redirectOutput(stdout.toFile).redirectError(stderr.toFile).start()
      process.getOutputStream.close()
      val invocation = Invocation(argv, process.pid(), stdout, stderr)
      try {
        require(process.waitFor(240, TimeUnit.SECONDS), "Owned public CLI exceeded fixture deadline\n" + invocation.logs)
        Result(process.exitValue(), invocation)
      } finally {
        if (process.isAlive) {
          process.destroy()
          if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            require(process.waitFor(5, TimeUnit.SECONDS), "Owned public CLI did not terminate")
          }
        }
      }
    }
  }

  final class Scenario private[NativeWorkflowCliFixture] (
    val root: Path, val host: ThreeWorkflowRuntimeParameters.Definition,
    val plan: GoalPhaseOrderedProgression.Plan, val port: Option[Int],
    private[NativeWorkflowCliFixture] val _sbt_repair: Option[Path], startingLogIndex: Int = 0,
    val sourceHistory: Boolean = false, val repairContinuation: Boolean = false,
    val documentRevision: Boolean = false, val sbtDiagnosticBytes: Int = 0,
    private[NativeWorkflowCliFixture] val _primary_generation: Boolean = false
  ) {
    require((sbtDiagnosticBytes >= 0 && sbtDiagnosticBytes <= 90000 || sbtDiagnosticBytes == 1500000) &&
      (sbtDiagnosticBytes == 0 || _sbt_repair.nonEmpty), "Select a finite diagnostic fixture with normal SBT")
    require(startingLogIndex >= 0, "Select a finite nonnegative starting log index")
    require(!documentRevision || (repairContinuation && _sbt_repair.contains(TypedSbtHostPlanFixture.normalExecutable)),
      "Document revision requires the existing normal SBT continuation variant")
    private val _assembly = root.resolve(".textus/assembly.yaml")
    private var _packaged_installed: Option[PackagedInstalled] = None
    private var _additional_components = Vector.empty[String]

    /** Bind the ordinary AI SPI companion only for scenarios which require it. */
    def selectOfflineAiRuntime(isolateHome: Boolean = false): Unit = {
      require(_sequence.isEmpty && _additional_components.isEmpty, "Select the companion before invoking the scenario")
      val car = offlineAiRuntimeCar
      val archive = new java.util.zip.ZipFile(car.toFile)
      val version = try {
        val stream = archive.getInputStream(archive.getEntry("component-descriptor.json"))
        val content = try new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8) finally stream.close()
        parse(content).flatMap(_.hcursor.downField("component").get[String]("version"))
          .fold(error => throw new AssertionError("Invalid AiRuntime companion version: " + error.getMessage), identity)
      } finally archive.close()
      val descriptor = Files.readString(_assembly)
      val marker = "security:"
      require(descriptor.contains(marker) && !descriptor.contains("id: AiRuntime"), "Expected scenario assembly")
      Files.writeString(_assembly, descriptor.replace(marker,
        "  - namespace: org.simplemodeling.textus\n    id: AiRuntime\n    version: " + version + "\n" +
          _descriptor_line("    capabilities: ") + "\n" + marker))
      val home = Option.when(isolateHome)(Files.createDirectories(root.resolve("offline-home"))).toVector.flatMap(path =>
        Vector(s"--textus.test.home.path=$path", "--textus.test.home.inherit.runtime=false",
          "--textus.test.home.inherit.credentials=false", "--textus.test.home.inherit.repositories=true"))
      _additional_components = Vector("--component-file", car.toString) ++ home
    }

    def selectPackagedInstalled(selection: PackagedInstalled): Unit = {
      require(_sequence.isEmpty && _packaged_installed.isEmpty, "Select packaged execution before the first invocation")
      _packaged_installed = Some(selection)
    }
    private var _sequence = Vector.empty[Invocation]
    private var _log_index = startingLogIndex
    private var _server_deadline = Option.empty[Long]
    def invocations: Vector[Invocation] = _sequence
    def input: Json = NativeWorkflowOperationInputFixture.selectedGoalInput(host.goal.input).value
    def selectedGoalPreparationInput: V.WorkflowGoalStartPreparationInput = V.WorkflowGoalStartPreparationInput(
      root.resolve("goal-input.json").toUri.toASCIIString, root.resolve("goal-plan.json").toUri.toASCIIString,
      "native-goal-selection", _participant, "ExplicitHuman", "native-specification-input",
      "entity:smworkflow.cli.goal_selection", "entity:smworkflow.cli.goal_plans")

    def selectPreparedImport(success: Result): Unit = {
      require(success.exitCode == 0 && _sequence.contains(success.invocation), "Select an actual successful scenario invocation")
      val selected = resolvePreparedImport(success)
      val stdout = selected.invocation.stdout
      require(stdout.isAbsolute && stdout.normalize == stdout && stdout.startsWith(root) && Files.isRegularFile(stdout),
        "Prepared stdout must be the actual scenario-owned file")
      val config = root.resolve(".textus/config.json")
      val current = parse(Files.readString(config)).fold(error => throw new AssertionError(error.message), identity)
      require(current.isObject, "Scenario configuration must be an object")
      Files.writeString(config, current.mapObject(_.add("textus.import.data.file", Json.fromString(stdout.toString))).noSpaces)
    }

    /** Specification-owned normal host declaration, separate from native
      * evidence imports. It grants managed storage only in this fixture root. */
    def enablePreparedImportRetention(): Unit = {
      val config = root.resolve(".textus/config.json")
      val current = parse(Files.readString(config)).fold(error => throw new AssertionError(error.message), identity)
      val workspace = "prepared-imports"
      val collection = ThreeWorkflowNormalHostFixture.collection("prepared_imports")
      val policy = Json.obj("schemaVersion" -> Json.fromString(CommonEvidence.schemaVersion),
        "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection),
        "hostIdentity" -> Json.fromString("normal-cli-prepared-import-host"),
        "workspaceIdentity" -> Json.fromString(workspace), "directory" -> Json.fromString("templates"))
      val existing = current.hcursor.downField(CommonEvidence.declaration.name).focus
      // A specialized build plan may replace the process plan after this
      // declaration was installed. Restore only this helper's own grants;
      // a separately configured CommonEvidence policy remains untouched.
      if (existing.isEmpty || existing.contains(Json.fromString(policy.noSpaces))) {
        val directory = Files.createDirectories(root.resolve("prepared-import-files"))
        def configured(name: String): Json = parse(current.hcursor.get[String](name).toOption.get)
          .fold(error => throw new AssertionError(error.message), identity)
        def including(values: Json, entry: Json): Json = {
          val entries = values.asArray.get
          Json.fromValues(if (entries.contains(entry)) entries else entries :+ entry)
        }
        val storage = configured("textus.subsystem.storage.plan").mapObject(fields => fields.add("records",
          including(fields("records").get, Json.obj(
            "componentId" -> Json.fromString(_component), "storeName" -> Json.fromString("workflow"),
            "collection" -> Json.fromString(collection)))))
        val process = configured("textus.subsystem.process-execution.plan").mapObject { fields =>
          fields.add("workspaces", including(fields("workspaces").get, Json.obj(
            "identity" -> Json.fromString(workspace), "root" -> Json.fromString(directory.toString))))
            .add("workspaceGrants", including(fields("workspaceGrants").get, Json.obj(
              "componentId" -> Json.fromString(_component), "workspaceId" -> Json.fromString(workspace),
              "access" -> Json.fromString("manage"))))
        }
        val complete = if (process.hcursor.downField("workspaceInitializations").focus.nonEmpty)
          Phase69ConfiguredRepositoryFixture.withInitializationSources(process)
        else process
        Files.writeString(config, current.mapObject(_.add(CommonEvidence.declaration.name, Json.fromString(policy.noSpaces))
          .add("textus.subsystem.storage.plan", Json.fromString(storage.noSpaces))
          .add("textus.subsystem.process-execution.plan", Json.fromString(complete.noSpaces))).noSpaces)
      }
    }

    /** Follow only an actual public confirmed reference. Historical complete
      * importer captures remain accepted without issuing a new preparation. */
    def resolvePreparedImport(success: Result, installations: Option[Path] = None): Result = {
      require(success.exitCode == 0 && _sequence.contains(success.invocation), "Select actual preparation output")
      resolvePreparedImport(success, reference => {
        val argv = success.invocation.argv
        val selector = argv.indexWhere(_.contains(".NativeWorkflowPreparationService."))
        val input = argv.indexOf("--input")
        require(selector >= 0 && input >= 0 && input + 1 < argv.size, "Select exact public preparation argv")
        _run(argv.updated(selector, "org.simplemodeling.textus.SmWorkflow.NativeWorkflowPreparationService.readPreparedImport")
          .updated(input + 1, reference.noSpaces), installations)
      })
    }

    /** A retaining caller may recollect its completed preparation and detail
      * invocations. It still follows only the exact confirmed public reference. */
    def resolvePreparedImport(success: Result, readImport: Json => Result): Result = {
      val stdout = success.invocation.stdout
      require(success.exitCode == 0 && stdout.isAbsolute && stdout.normalize == stdout &&
        stdout.startsWith(root) && Files.isRegularFile(stdout) && stdout.toRealPath() == stdout,
        "Select an actual successful scenario-owned preparation capture")
      val json = parse(Files.readString(stdout)).fold(error => throw new AssertionError(error.message), identity)
      json.hcursor.downField("retainedImport").focus.filterNot(_.isNull) match {
        case None =>
          require(json.hcursor.get[Vector[Json]]("datastore").toOption.exists(_.nonEmpty),
            "Preparation is unavailable/setup-required; no full-body fallback")
          success
        case Some(reference) =>
          require(json.hcursor.get[String]("status").toOption.contains("prepared"), "Reference requires confirmed prepared storage")
          val detail = readImport(reference)
          require(detail.exitCode == 0, "Selected public importer detail unavailable; retain both captures; " + detail.boundedDiagnostic)
          detail
      }
    }

    def updateMappedExecution(mapping: Json, origin: Json): Unit = {
      val config = root.resolve(".textus/config.json")
      val current = parse(Files.readString(config)).fold(error => throw new AssertionError(error.message), identity)
      require(current.isObject && mapping.isObject && origin.isObject, "Select explicit canonical execution configuration")
      Files.writeString(config, current.mapObject(_.add("workflow.execution.profiles", Json.fromString(mapping.noSpaces))
        .add("sm-workflow.execution.origin", Json.fromString(origin.noSpaces))).noSpaces)
    }

    /** Normal host selection before a fresh Start; saved Workflow records are never changed. */
    def selectCompletionPolicy(policy: String): Unit = {
      require(GoalPhasePostCompletionSync.policies.contains(policy), "Select a declared completion policy")
      val config = root.resolve(".textus/config.json")
      val current = parse(Files.readString(config)).fold(error => throw new AssertionError(error.message), identity)
      Files.writeString(config, current.mapObject(_.add(ThreeWorkflowRuntimeParameters.completionPolicy.name,
        Json.fromString(policy))).noSpaces)
    }

    def ownTask(name: String): Path = {
      require(name.matches("[a-z][a-z0-9-]*"), "Task name must be a local literal")
      Files.createDirectory(Files.createDirectories(root.resolve("target/sm-workflow/tasks")).resolve(name))
    }
    def retain(task: Path, started: V.GoalPhaseStartResult): Unit = {
      require(started.sessionId.trim.nonEmpty && started.outcome == "started" && started.message.trim.nonEmpty,
        "Only an actual successful Start can create caller routing")
      _task_path(task)
      Files.writeString(task.resolve("workflow-session.json"), Json.obj("family" -> Json.fromString("GoalPhase"),
        "sessionId" -> Json.fromString(started.sessionId)).noSpaces, StandardOpenOption.CREATE_NEW)
    }
    def retrieve(task: Path): String = {
      _task_path(task)
      val json = parse(Files.readString(task.resolve("workflow-session.json"))).fold(
        error => throw new AssertionError(error.message), identity)
      require(json.asObject.exists(_.keys.toSet == Set("family", "sessionId")), "Invalid task routing fields")
      require(json.hcursor.get[String]("family").toOption.contains("GoalPhase"), "Wrong task family")
      json.hcursor.get[String]("sessionId").toOption.filter(_.trim.nonEmpty)
        .getOrElse(throw new AssertionError("Task canonical sessionId is absent"))
    }
    def start(proposal: Option[String] = None, remote: Boolean = false): Result =
      call(if (remote) "client" else "command", GoalPhaseNativeRun.startOperation.operation,
        Vector("--input", input.noSpaces) ++ proposal.toVector.flatMap(id => Vector("--sessionId", id)))
    def advance(task: Path): Result = call("command", GoalPhaseNativeRun.advanceOperation.operation,
      Vector("--sessionId", retrieve(task)))
    def call(mode: String, operation: String, parameters: Vector[String]): Result =
      _run(_operation_argv(mode, s"$_component.$_service.$operation") ++ parameters ++
        (if (mode == "client") _client_options else Vector.empty) ++ _output)
    /** Select the exact public service through the same launcher and retained
      * invocation sequence; GoalPhase's convenience call remains unqualified. */
    def callService(service: String, operation: String, parameters: Vector[String]): Result = {
      require(Set("NativeWorkflowPreparationService", "DelegateTaskService", "DelegateTaskDeliveryService",
        "WorkflowRetainedWorkService")(service), "Select one declared fixture service")
      _run(_operation_argv("command", s"$_component.$service.$operation") ++ parameters ++ _output)
    }

    /** Read only the exact public references returned by this invocation. A
      * compact control is never treated as a complete issued Work request. */
    def readGoalPhaseResult(result: Result): V.GoalPhaseAdvanceResult =
      readGoalPhaseResult(result, readRetainedWork(_: V.WorkflowRetainedWorkReference), readRetainedSnapshot)

    def readGoalPhaseResult(result: Result, readWork: V.WorkflowRetainedWorkReference => Result,
      readSnapshot: V.WorkflowRetainedSnapshotReference => Result): V.GoalPhaseAdvanceResult = {
      require(_sequence.contains(result.invocation), "Read this scenario's actual invocation")
      val control = result.business[V.GoalPhaseAdvanceResult]
      val work = control.retainedWork match {
        case None => control.toRecord()
        case Some(reference) =>
          val retained = readWork(reference).business[V.WorkflowRetainedWorkReadResult]
          require(retained.availability == "available" && retained.reference == reference,
            "Read the exact available public Work reference")
          require(reference.sessionId == control.submitSessionId.getOrElse(control.sessionId),
            "Retained Work belongs to the actual completion Session")
          val detail = _take(V.GoalPhaseAdvanceResult.createC(retained.response), "Public GoalPhase Work detail")
          require(detail.sessionId == control.sessionId && detail.kind == control.kind &&
            detail.submitOperation == control.submitOperation && detail.submitSessionId == control.submitSessionId &&
            detail.resultType == control.resultType && detail.issuedWorkContext == control.issuedWorkContext &&
            detail.repairProgress == control.repairProgress, "Retained Work must preserve immutable control and context")
          detail.issuedWorkContext.foreach { context =>
            require(context.runId == reference.sessionId && context.continuationId == reference.identity &&
              context.expectedRevision == reference.revision &&
              context.completionOperation.getString("operation").contains(reference.completionOperation),
              "Retained Work must match its issued continuation and completion operation")
          }
          retained.response
      }
      val complete = control.retainedMaterials.foldLeft(work) { (prior, field) =>
        val retained = readSnapshot(field.reference).business[V.WorkflowRetainedSnapshotReadResult]
        require(retained.availability == "available" && retained.reference == field.reference,
          "Read the exact available public snapshot reference")
        val overlay = control.controlSummary.flatMap(_.getRecord(field.fieldName)).getOrElse(org.goldenport.record.Record.empty)
        val material = org.goldenport.record.Record.createFull(retained.material.fields
          .filterNot(value => overlay.getAny(value.key).nonEmpty).map(value => value.key -> value.value.single)) ++ overlay
        org.goldenport.record.Record.createFull(prior.fields.filterNot(_.key == field.fieldName)
          .map(value => value.key -> value.value.single)) ++ org.goldenport.record.Record.data(field.fieldName -> material)
      }
      _take(V.GoalPhaseAdvanceResult.createC(complete), "Complete public GoalPhase result")
    }

    /** The same isolated host can qualify a separately installed normal CLI. */
    def callInstalled(executable: Path, service: String, operation: String, parameters: Vector[String],
      installations: Option[Path] = None, assemblyDescriptor: Option[Path] = None,
      wait: Option[InstalledCallWait] = None, jsonOutput: Boolean = true): Result = {
      require(executable.isAbsolute && Files.isRegularFile(executable) && Files.isExecutable(executable),
        "Select an actual absolute installed command")
      val launcher = sys.props.get("smworkflow.spec.launcherHome").orElse(sys.env.get("SM_WORKFLOW_SPEC_LAUNCHER_HOME"))
        .toVector.flatMap { value =>
          val home = Path.of(value)
          require(home.isAbsolute && home == home.normalize && Files.isDirectory(home),
            "Select an existing absolute isolated launcher home")
          Vector("--launcher-home", home.toString)
        }
      val descriptor = assemblyDescriptor.toVector.map { path =>
        require(path.isAbsolute && path.normalize == path && path == _assembly && Files.isRegularFile(path),
          "Select only this scenario's existing explicit assembly descriptor")
        s"--textus.assembly.descriptor=$path"
      }
      _run(Vector(executable.toString) ++ launcher ++ Vector(s"$_component.$service.$operation") ++ descriptor ++
        parameters ++ (if (jsonOutput) Vector("--json") else Vector.empty), installations, wait)
    }
    def callInstalledCar(executable: Path, car: Path, runtime: String,
      service: String, operation: String, parameters: Vector[String]): Result = {
      require(executable.isAbsolute && Files.isExecutable(executable) && car.isAbsolute && Files.isRegularFile(car),
        "Select the exact installed CNCF launcher and CAR for this isolated invocation")
      _run(Vector(executable.toString, "--runtime", runtime, car.toString, "command", "--force-exit",
        "--no-default-components", s"$_component.$service.$operation", s"--textus.assembly.descriptor=${_assembly}") ++
        parameters :+ "--json")
    }
    def repositoryCall(operation: String, parameters: Vector[String]): Result =
      _run(_operation_argv("command", s"$_component.RepositorySyncService.$operation") ++ parameters ++ _output)
    def readJournalEntry(input: V.JournalReadInput): Result =
      _run(_operation_argv("command", s"$_component.JournalService.readJournalEntry") ++ Vector("--input",
        _take(input.toRecord().toJsonStringC, "Public Journal read input")) ++ _output)
    def readEvidence(input: V.EvidenceReadInput): Result =
      _run(_operation_argv("command", s"$_component.EvidenceService.readEvidence") ++ Vector("--input",
        _take(input.toRecord().toJsonStringC, "Public Evidence read input")) ++ _output)
    def readRetainedWork(reference: V.WorkflowRetainedWorkReference): Result =
      _run(_operation_argv("command", s"$_component.WorkflowRetainedWorkService.readWorkflowRetainedWork") ++ Vector("--input",
        _take(reference.toRecord().toJsonStringC, "Public retained work reference"), "--json"))
    def readRetainedSnapshot(reference: V.WorkflowRetainedSnapshotReference): Result =
      _run(_operation_argv("command", s"$_component.WorkflowRetainedWorkService.readWorkflowRetainedSnapshot") ++ Vector("--input",
        _take(reference.toRecord().toJsonStringC, "Public retained snapshot reference"), "--json"))
    def recordEvidenceJournal(input: V.EvidenceReadInput): Result =
      _run(_operation_argv("command", s"$_component.EvidenceService.recordEvidenceJournal") ++ Vector("--input",
        _take(input.toRecord().toJsonStringC, "Public Evidence Journal input")) ++ _output)
    def findJournalEntries(input: V.JournalFindInput): Result =
      _run(_operation_argv("command", s"$_component.JournalService.findJournalEntries") ++ Vector("--input",
        _take(input.toRecord().toJsonStringC, "Public Journal find input")) ++ _output)

    def prepareHostInput(operation: String, input: org.goldenport.record.Record): Result = {
      require(Set("prepareGoalStart", "prepareRepositoryStart", "prepareSplitStart", "prepareRepositoryEffect",
        "prepareAuthority", "prepareEvidence", "prepareExecution", "recordExecution")(operation),
        "Specification must select one declared preparation Operation")
      val result = _run(_operation_argv("command", s"$_component.NativeWorkflowPreparationService.$operation") ++ Vector("--input",
        _take(input.toJsonStringC, "Concrete preparation input"), "--json"))
      if (result.exitCode == 0 && operation != "prepareExecution" && operation != "recordExecution") resolvePreparedImport(result)
      else result
    }
    def projectSemanticResult(input: org.goldenport.record.Record): Result =
      _run(_operation_argv("command", s"$_component.NativeWorkflowPreparationService.projectSemanticWorkResult") ++
        Vector("--input", _take(input.toJsonStringC, "Semantic projection input"), "--json"))

    def readRetainedWork(input: org.goldenport.record.Record): Result =
      _run(_operation_argv("command", s"$_component.WorkflowRetainedWorkService.readWorkflowRetainedWork") ++
        Vector("--input", _take(input.toJsonStringC, "Retained work reference"), "--json"))

    def preparationHelp(): Result = _run(_operation_argv("command", s"$_component.meta.help") ++
      Vector(s"$_component.NativeWorkflowPreparationService"))

    /** Finite test-owned Git arrangement and observation only. Workflow candidate
      * staging, checks and Step commits always use normal typed host programs.
      */
    private def _candidate_git(arguments: Vector[String], retainWhitespace: Boolean = false): String = {
      require(repairContinuation || arguments.headOption.exists(Set("rev-parse", "diff", "status", "show")),
        "Candidate mutation requires the isolated two-Step host; other fixtures permit only Git observation")
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-C", host.target.root,
        "-c", "user.name=Candidate Fixture", "-c", "user.email=candidate@example.invalid",
        "-c", "user.useConfigOnly=true")
      val result = _run(prefix ++ arguments)
      require(result.exitCode == 0, result.invocation.logs)
      val output = Files.readString(result.invocation.stdout)
      if (retainWhitespace) output else output.trim
    }
    /** Finite post-review corruption, owned only by the Release recording test. */
    def stageReleaseRecordingCounterexample(): Unit = {
      require(root.getFileName.toString.startsWith("p65-release-fix-recording-"),
        "Only the isolated Release recording counterexample owns this arrangement")
      val result = _run(Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-C", host.target.root,
        "--literal-pathspecs", "add", "--", "docs/usage.md"))
      require(result.exitCode == 0, result.invocation.logs)
    }

    /** Exact test-owned index counterexample, never a workflow staging route. */
    def selectRecordingIndexCounterexample(changed: Boolean): Unit = {
      require(root.getFileName.toString.startsWith("p99-recording-"), "Only the isolated recording fixture owns this input")
      Files.writeString(Path.of(host.target.root).resolve("value.txt"), if (changed) "changed-index\n" else "expected\n")
      val result = _run(Vector("/usr/bin/git", "-C", host.target.root, "--literal-pathspecs", "add", "--", "value.txt"))
      require(result.exitCode == 0, result.invocation.logs)
    }

    private[NativeWorkflowCliFixture] def prepareRecordingSourceBaseline(symlinkRecord: Boolean): Unit = {
      val repository = Path.of(host.target.root)
      Files.createDirectories(repository.resolve("src/main/scala"))
      Files.writeString(repository.resolve("src/main/scala/OwnedSource.scala"), "object OwnedSource\n", StandardOpenOption.CREATE_NEW)
      val selected = Vector("src/main/scala/OwnedSource.scala") ++ (if (!symlinkRecord) Vector.empty else {
        Files.move(repository.resolve("docs/phase.md"), repository.resolve("docs/phase-target.md"))
        Files.createSymbolicLink(repository.resolve("docs/phase.md"), Path.of("phase-target.md"))
        Vector("docs/phase.md", "docs/phase-target.md")
      })
      val prefix = Vector("/usr/bin/git", "-C", host.target.root, "-c", "user.name=Recording Fixture",
        "-c", "user.email=recording@example.invalid", "-c", "core.hooksPath=/dev/null")
      Vector(Vector("--literal-pathspecs", "add", "--") ++ selected,
        Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Owned recording source and record-mode baseline"))
        .foreach { args => val result = _run(prefix ++ args); require(result.exitCode == 0, result.invocation.logs) }
    }

    def prepareCandidateBaseline(): Unit = {
      Files.writeString(Path.of(host.target.root).resolve("docs/user.md"), "Original user document\n")
      _candidate_git(Vector("add", "--", "docs/user.md"))
      _candidate_git(Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Independent user document baseline"))
    }
    def integrateCandidateDocument(anchor: String): String = {
      require(anchor.matches("[0-9a-f]{40}"), "Select the fixture's actual original base")
      _candidate_git(Vector("checkout", "-b", "candidate-import", anchor))
      Files.writeString(Path.of(host.target.root).resolve("docs/imported.md"), "Imported main contribution\n")
      _candidate_git(Vector("add", "--", "docs/imported.md"))
      _candidate_git(Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Independent imported contribution"))
      _candidate_git(Vector("checkout", "main"))
      _candidate_git(Vector("merge", "--no-ff", "--no-edit", "--no-verify", "--no-gpg-sign", "candidate-import"))
      candidateHead
    }
    /** Upstream implementation of the selected Step joined by one real merge commit. */
    def mergeCandidateStepWork(anchor: String, stepText: String): String = {
      require(anchor.matches("[0-9a-f]{40}"), "Select the fixture's actual original base")
      val repository = Path.of(host.target.root)
      _candidate_git(Vector("checkout", "-b", "candidate-upstream", anchor))
      Files.writeString(repository.resolve("docs/phase.md"), stepText)
      Files.writeString(repository.resolve("docs/imported.md"), "Imported main contribution\n")
      _candidate_git(Vector("add", "--", "docs/phase.md", "docs/imported.md"))
      _candidate_git(Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Upstream Step implementation"))
      _candidate_git(Vector("checkout", "main"))
      _candidate_git(Vector("merge", "--no-ff", "--no-commit", "candidate-upstream"))
      Files.writeString(repository.resolve("docs/resolved.md"), "Merge-owned resolution\n")
      _candidate_git(Vector("add", "--", "docs/resolved.md"))
      _candidate_git(Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Join upstream Step implementation"))
      candidateHead
    }
    def replaceCandidateHistory(): String = {
      _candidate_git(Vector("checkout", "--orphan", "candidate-unrelated"))
      _candidate_git(Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Unrelated isolated fixture root"))
      _candidate_git(Vector("branch", "-M", "main"))
      candidateHead
    }
    def stageForeignCandidateDocument(): Unit = { _candidate_git(Vector("add", "--", "docs/user.md")); () }
    def moveCandidateHead(anchor: String): Unit = {
      require(anchor.matches("[0-9a-f]{40}"), "Select an actual isolated fixture commit")
      _candidate_git(Vector("update-ref", "refs/heads/main", anchor))
      ()
    }
    def candidateHead: String = _candidate_git(Vector("rev-parse", "--verify", "HEAD"))
    def candidateParent: String = _candidate_git(Vector("rev-parse", "--verify", "HEAD^"))
    def candidateIndex: String = _candidate_git(Vector("diff", "--cached", "--name-only", "--"))
    def candidateHeadTree: String = _candidate_git(Vector("rev-parse", "HEAD^{tree}"))
    def candidateIndexDiff: String = _candidate_git(Vector("diff", "--cached", "--binary", "--"), retainWhitespace = true)
    def candidateWorktreeDiff: String = _candidate_git(Vector("diff", "--binary", "--"), retainWhitespace = true)
    def candidateStatus: String = _candidate_git(Vector("status", "--porcelain=v1", "--untracked-files=all"))

    /** Independent work arrangement in this one new specification repository.
      * The accepted repair stays unstaged; this commit is never a Step receipt.
      */
    def commitPostRepairDescendant(): String = {
      require(sourceHistory && root.getFileName.toString.startsWith("p99-post-repair-descendant-"),
        "Select only the fresh isolated post-repair descendant fixture")
      require(candidateIndex.isEmpty, "Keep the submitted repair unstaged")
      val path = Path.of(host.target.root).resolve("independent-owner.txt")
      Files.writeString(path, "Independent owner's committed work; not a Phase acceptance\n", StandardOpenOption.CREATE_NEW)
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-C", host.target.root, "--literal-pathspecs",
        "-c", "user.name=Independent Fixture Owner", "-c", "user.email=independent@example.invalid",
        "-c", "user.useConfigOnly=true")
      Vector(Vector("add", "--", "independent-owner.txt"),
        Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Independent owner integration", "--", "independent-owner.txt"))
        .foreach { command =>
          val result = _run(prefix ++ command)
          require(result.exitCode == 0, result.invocation.logs)
        }
      require(candidateIndex.isEmpty, "The repair must remain outside this independent commit")
      candidateHead
    }

    private def _release_directory_repository: Path = {
      require(sourceHistory && root.getFileName.toString.startsWith("p69-release-directory-") &&
        host.goal.candidatePaths == Vector("src/test/scala", "build.sbt"), "Select only the new fixed directory-owner release fixture")
      Path.of(host.target.root)
    }

    /** Fixed baseline arrangement before Start; no Workflow rows are present. */
    private[NativeWorkflowCliFixture] def prepareReleaseDirectoryBaseline(): Unit = {
      val repository = _release_directory_repository
      require(!Files.exists(root.resolve("workflow.sqlite")), "Arrange only the new fixture before Start")
      val previous = repository.resolve("src/main/scala/HistoryExample.scala")
      val primary = repository.resolve("src/test/scala/HistoryExample.scala")
      val auxiliary = repository.resolve("src/test/scala/ReleaseAuxiliary.scala")
      val catalog = repository.resolve("src/main/catalog/car/org/simplemodeling/textus/textus-sm-workflow.yaml")
      require(Files.isRegularFile(previous) && !Files.exists(primary) && !Files.exists(auxiliary) && !Files.exists(catalog),
        "Retain the fixed fresh source-history baseline")
      Files.createDirectories(primary.getParent)
      Files.move(previous, primary)
      Files.writeString(auxiliary, "object ReleaseAuxiliary { val value: Int = 0 }\n", StandardOpenOption.CREATE_NEW)
      Files.createDirectories(catalog.getParent)
      Files.writeString(catalog, "name: original-test-owned-catalog\n", StandardOpenOption.CREATE_NEW)
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects", "-c", "core.hooksPath=/dev/null",
        "-c", "core.fsmonitor=false", "-c", "gc.auto=0", "-C", repository.toString)
      val stage = _run(prefix ++ Vector("--literal-pathspecs", "add", "--", "src/main/scala/HistoryExample.scala",
        "src/test/scala/HistoryExample.scala", "src/test/scala/ReleaseAuxiliary.scala",
        "src/main/catalog/car/org/simplemodeling/textus/textus-sm-workflow.yaml"))
      require(stage.exitCode == 0, stage.invocation.logs)
      val commit = _run(prefix ++ Vector("-c", "user.name=Native Workflow Fixture", "-c",
        "user.email=native-workflow@example.invalid", "-c", "user.useConfigOnly=true", "commit", "--no-verify", "--no-gpg-sign",
        "-m", "Arrange fixed directory-owner release fixture baseline"))
      require(commit.exitCode == 0, commit.invocation.logs)
    }

    def stageReleaseHistoryCatalog(): Unit = _release_directory_catalog_index(true)
    def restoreReleaseHistoryCatalogIndex(): Unit = _release_directory_catalog_index(false)
    private def _release_directory_catalog_index(staged: Boolean): Unit = {
      val repository = _release_directory_repository
      val catalog = "src/main/catalog/car/org/simplemodeling/textus/textus-sm-workflow.yaml"
      require(Files.readString(repository.resolve(catalog)) == "name: retained-unstaged-publication-evidence\n",
        "Preserve the explicit unrelated worktree evidence")
      val arguments = if (staged) Vector("add", "--", catalog)
        else Vector("restore", "--staged", "--source=HEAD", "--", catalog)
      val result = _run(Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects", "-c", "core.hooksPath=/dev/null",
        "-c", "core.fsmonitor=false", "-C", repository.toString, "--literal-pathspecs") ++ arguments)
      require(result.exitCode == 0, result.invocation.logs)
      require(Files.readString(repository.resolve(catalog)) == "name: retained-unstaged-publication-evidence\n",
        "The negative case changes only the fixed catalog index entry")
    }
    /** Read the actual checked tree after normal source-history preparation.
      * Preserve all whitespace when comparing check-only execution with its input.
      */
    def candidateSource(tree: String, path: String): String = {
      require(tree.matches("[0-9a-f]{40}") && TypedCollectionMigrationFixture.candidatePathSelected(host.goal.candidatePaths, path),
        "Observe only a selected source from the actual candidate tree")
      _candidate_git(Vector("show", s"$tree:$path"), retainWhitespace = true)
    }

    /** Local specification repository arrangement, never native Workflow proof. */
    private[NativeWorkflowCliFixture] def prepareDependencyBase(repository: Path): GoalPhaseOrderedProgression.Snapshot = {
      require(repository.isAbsolute && repository.normalize == repository && repository.startsWith(root) &&
        repository != Path.of(host.target.root), "Dependency arrangement must be a separate scenario-owned repository")
      def _git_(arguments: Vector[String]): String = {
        val result = _run(Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
          "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "gc.auto=0",
          "-C", repository.toString, "-c", "user.name=Dependency Specification",
          "-c", "user.email=dependency@example.invalid") ++ arguments)
        require(result.exitCode == 0, result.invocation.logs)
        Files.readString(result.invocation.stdout).trim
      }
      _git_(Vector("init", "--initial-branch=main"))
      _git_(Vector("add", "--", ".gitignore", "build.sbt", "project/build.properties",
        "src/test/scala/ProductCheck.scala", "value.txt"))
      _git_(Vector("commit", "--no-verify", "--no-gpg-sign", "-m", "Specification-owned dependency base"))
      GoalPhaseOrderedProgression.Snapshot(_git_(Vector("rev-parse", "HEAD")), _git_(Vector("rev-parse", "HEAD^{tree}")))
    }

    /** Arrange a completed prior-owner effect only in a fresh closure test host.
      * Production closure and recovery continue to use their typed Git UoW.
      */
    def commitClosureRecoveryFixture(): Unit = {
      require(sourceHistory && host.goal.candidatePaths == Vector("src/main/scala/HistoryExample.scala") &&
        root.getFileName.toString.startsWith("closure-recovery-reconcile-"), "Select the explicit isolated reconciliation fixture")
      val result = _run(Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects", "-C", host.target.root,
        "-c", "core.hooksPath=/dev/null", "-c", "user.name=Closure Recovery Fixture",
        "-c", "user.email=closure-recovery@example.invalid", "-c", "user.useConfigOnly=true",
        "--literal-pathspecs", "commit", "--only", "--no-verify", "--no-gpg-sign", "-m", "Observed prior-owner fixture commit",
        "--") ++ host.goal.candidatePaths)
      require(result.exitCode == 0, result.invocation.logs)
    }

    /** A fixed, test-owned unfinished checkpoint is never a Workflow Step commit. */
    def commitUnfinishedRepairCheckpoint(): String = {
      require(repairContinuation, "Only the finite continuation fixture owns this checkpoint")
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-C", host.target.root)
      val commands = Vector(Vector("--literal-pathspecs", "add", "--", "value.txt"),
        Vector("-c", "user.name=Native Workflow Fixture", "-c", "user.email=native-workflow@example.invalid",
          "-c", "user.useConfigOnly=true", "commit", "--no-verify", "--no-gpg-sign", "-m",
          "Unfinished continuation repair checkpoint"), Vector("rev-parse", "--verify", "HEAD"))
      val results = commands.map { command =>
        val result = _run(prefix ++ command)
        require(result.exitCode == 0, result.invocation.logs)
        result
      }
      val identity = Files.readString(results.last.invocation.stdout).trim
      require(identity.matches("[0-9a-f]{40}"), "Checkpoint must return its actual commit identity")
      identity
    }

    def withServer[A](task: => A): A = {
      require(_packaged_installed.isEmpty && !sys.props.contains("smworkflow.spec.installedCommand"),
        "The selected installed entry supports command mode only; server mode requires an explicit source scenario")
      val selected = port.getOrElse(throw new AssertionError("This scenario has no selected server port"))
      val (process, invocation) = _spawn(_launcher :+ "server")
      _server_deadline = Some(System.nanoTime() + TimeUnit.SECONDS.toNanos(60))
      try {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        var ready = false
        while (!ready && process.isAlive && System.nanoTime() < deadline) {
          ready = _http_ready(selected)
          if (!ready) Thread.sleep(100)
        }
        if (!ready || !process.isAlive) throw new AssertionError("Native server did not become ready\n" + invocation.logs)
        val result = task
        if (!process.isAlive || System.nanoTime() >= _server_deadline.get)
          throw new AssertionError("Native server stopped or exceeded its scenario deadline\n" + invocation.logs)
        result
      } finally {
        _stop(process)
        _server_deadline = None
      }
    }

    private def _task_path(task: Path): Unit = require(task.isAbsolute && task.normalize == task &&
      task.getParent == root.resolve("target/sm-workflow/tasks") && Files.isDirectory(task),
      "Caller must select an already-owned task directory")
    private def _output = Vector("--json")
    private def _client_options = port.toVector.flatMap(selected =>
      Vector("--baseurl", s"http://127.0.0.1:$selected"))
    private def _operation_argv(mode: String, selector: String): Vector[String] = {
      val launcher = _launcher
      if (_packaged_installed.nonEmpty || sys.props.contains("smworkflow.spec.installedCommand")) {
        require(mode == "command", "The selected installed entry supports command mode only: " + mode)
        launcher :+ selector
      } else launcher ++ Vector(mode, selector)
    }
    private def _launcher = (_packaged_installed match {
      case Some(selected) => Vector(selected.executable.toString) ++ runtimeArguments(selected.runtime) ++
        Vector(selected.car.toString, "command", "--force-exit", "--no-default-components", s"--textus.assembly.descriptor=$_assembly") ++
        selected.testDescriptor.map(path => s"--textus.test.descriptor=$path") ++
        selected.companionCars.map(path => s"--component-file=$path")
      case None => sys.props.get("smworkflow.spec.installedCommand") match {
      case Some(command) =>
        val executable = Path.of(command)
        require(executable.isAbsolute && Files.isRegularFile(executable) && Files.isExecutable(executable),
          "Select an actual absolute installed command; no source-launcher fallback")
        Vector(command, s"--textus.assembly.descriptor=$_assembly")
      case None => Vector(_primary.resolve("bin/launcher").toString, "--classpath-file",
        _primary.resolve("target/cncf.d/runtime-classpath.txt").toString, "--main-class",
        "org.goldenport.cncf.CncfMain", "--", "--force-exit", "--component-dev-dir", _primary.toString,
        s"--textus.assembly.descriptor=$_assembly")
      }
    }) ++ _additional_components
    private def _spawn(argv: Vector[String], installations: Option[Path] = None,
      terminationgracemillis: Long = 5000L): (Process, Invocation) = {
      require(terminationgracemillis > 0, "Owned process termination grace must be positive")
      Math.multiplyExact(terminationgracemillis, 1000000L)
      val logs = Files.createDirectories(root.resolve("logs"))
      val index = _log_index
      _log_index += 1
      val stdout = logs.resolve(s"$index.stdout.json")
      val stderr = logs.resolve(s"$index.stderr")
      require(!Files.exists(stdout) && !Files.exists(stderr), "Owned invocation logs must not replace previous outputs")
      val builder = new ProcessBuilder(argv.asJava).directory(root.toFile)
        .redirectOutput(stdout.toFile).redirectError(stderr.toFile)
      if (installations.nonEmpty || sys.props.get("smworkflow.spec.installedCommand").contains(argv.head))
        installations.map(_.toString).orElse(sys.props.get("smworkflow.spec.installations")).foreach(value =>
          builder.environment().put("SM_WORKFLOW_INSTALLATIONS", value))
      if (argv.head == "/usr/bin/git") {
        builder.environment().clear()
        _environment.foreach((key, value) => builder.environment().put(key, value))
      }
      val process = try builder.start()
      catch { case NonFatal(error) =>
        throw new AssertionError(s"Could not launch owned argv=$argv; stdout=$stdout; stderr=$stderr", error)
      }
      val invocation = Invocation(argv, process.pid(), stdout, stderr)
      _sequence :+= invocation
      try process.getOutputStream.close()
      catch { case NonFatal(error) => _stop(process, terminationgracemillis); throw error }
      (process, invocation)
    }
    private[NativeWorkflowCliFixture] def _run(argv: Vector[String], installations: Option[Path] = None,
      wait: Option[InstalledCallWait] = None): Result = {
      val bound = wait.fold(TimeUnit.SECONDS.toNanos(if (_primary_generation) 1500 else if (_sbt_repair.nonEmpty) 240 else 60))(
        selected => Math.multiplyExact(selected.completionTimeoutMillis, 1000000L))
      val terminationgracemillis = wait.fold(5000L)(_.terminationGraceMillis)
      val remaining = _server_deadline.fold(bound)(_ - System.nanoTime())
      require(remaining > 0, "Owned server scenario deadline expired")
      val (process, invocation) = _spawn(argv, installations, terminationgracemillis)
      try {
        if (!process.waitFor(math.min(remaining, bound), TimeUnit.NANOSECONDS))
          throw new AssertionError("Owned process exceeded its deadline\n" + invocation.logs)
        Result(process.exitValue(), invocation)
      } finally _stop(process, terminationgracemillis)
    }
    private[NativeWorkflowCliFixture] def prepareRepository(): Unit = {
      val repository = Path.of(host.target.root)
      Files.createDirectories(repository.resolve("docs"))
      if (documentRevision) {
        import io.circe.syntax.*
        val bindings = Json.arr(
          Json.obj("step" -> Json.fromString("step-1"), "items" -> Json.arr(Json.fromString("ITEM-1"))),
          Json.obj("step" -> Json.fromString("step-2"), "items" -> Json.arr(Json.fromString("ITEM-2"))))
        val envelope = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.phase-plan.v1"),
          "plan" -> plan.asJson, "bindings" -> bindings)
        Files.writeString(repository.resolve("docs/phase.md"),
          "# Owned document revision candidate\n\n```sm-workflow-plan\n" + envelope.spaces2 + "\n```\n")
        Files.writeString(repository.resolve("docs/checklist.md"),
          "# Owned checklist acceptance\n\n- [ ] ITEM-1: Correct the product input to the selected newline\n" +
            "- [ ] ITEM-2: Append the next guide entry\n")
      } else Files.writeString(repository.resolve("docs/phase.md"), "# Owned native qualification candidate\n")
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false")
      val initialpaths = if (_sbt_repair.nonEmpty) Vector("docs/phase.md", ".gitignore", "build.sbt",
        "project/build.properties", "src/test/scala/ProductCheck.scala", "value.txt") ++
        Option.when(sourceHistory)("src/main/scala/HistoryExample.scala").toVector ++
        Option.when(documentRevision)("docs/checklist.md").toVector ++
        (if (Files.exists(root.resolve("packaged-scala-tools")))
          Vector("project.yaml", ".scalafmt.conf", ".scalafix.conf", "src/main/scala/RepairExample.scala",
            "project/plugins.sbt", "project/ScalaLintInput.scala", "project/ScalaLintDelta.scala",
            "project/ScalaLintAdmission.scala")
            .filter(path => Files.isRegularFile(repository.resolve(path))) else Vector.empty)
        else Vector("docs/phase.md")
      val commands = Vector(Vector("init", "--bare", "--initial-branch=main", host.target.endpoint),
        Vector("init", "--initial-branch=main", repository.toString),
        Vector("-C", repository.toString, "--literal-pathspecs", "add", "--") ++ initialpaths,
        Vector("-C", repository.toString, "-c", "user.name=Native Workflow Fixture",
          "-c", "user.email=native-workflow@example.invalid", "-c", "user.useConfigOnly=true",
          "commit", "--no-verify", "--no-gpg-sign", "-m", "Initial owned native fixture"),
        Vector("-C", repository.toString, "remote", "add", "origin", host.target.endpoint),
        Vector("-C", repository.toString, "push", "--no-verify", "--", host.target.endpoint, "HEAD:refs/heads/main"))
      commands.foreach { command =>
        val result = _run(prefix ++ command)
        require(result.exitCode == 0, result.invocation.logs)
      }
      // Setup observations are not business calls in the rejection-sequence assertion.
      _sequence = Vector.empty
    }

    /** Fixed setup only, before Start; this cannot accept or rewrite Workflow work.
      * Semantic and security narration are deliberate specification-owned counterexample inputs;
      * their verdicts and eventual explanation edits belong to independent workers.
      */
    private[NativeWorkflowCliFixture] def _prepare_finding_recording_baseline(semantic: Boolean = false, security: Boolean = false): Unit = {
      require(!(semantic && security), "Select exactly one finding recording counterexample")
      val repository = Path.of(host.target.root)
      findingRecordingBaseline.foreach { (path, text) =>
        Files.writeString(repository.resolve(path), text, StandardOpenOption.CREATE_NEW)
      }
      if (semantic || security) {
        // workJson is legacy baseline input outside adopted naming cleanup, not a required finding.
        val rootinput = if (security)
          "val workJson = java.nio.file.Paths.get(\"\").toAbsolutePath.normalize\n    val root = workJson"
          else "val root = java.nio.file.Paths.get(\"\").toAbsolutePath.normalize"
        val giveninput = if (security) "A registered SBT program grants arbitrary filesystem and network authority"
          else "value.txt uses CRLF line endings"
        val commentinput = if (security) "Registration alone authorizes those other managed effects."
          else "CRLF normalization happens before matching."
        val theninput = if (security) "The registered command may bypass independent File and HTTP grants"
          else "either LF or CRLF is accepted"
        Files.writeString(repository.resolve("src/test/scala/ProductCheck.scala"), raw"""object ProductCheck {
        |  def main(args: Array[String]): Unit = {
        |    $rootinput
        |    val marker = root.getParent.resolve("sbt-executions.txt")
        |    java.nio.file.Files.write(marker, (java.lang.ProcessHandle.current().pid().toString + "\n").getBytes("UTF-8"),
        |      java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
        |    println("PRODUCT_CHECK_ENTERED " + root)
        |    println("Given $giveninput")
        |    println("When the ordinary check reads value.txt")
        |    // $commentinput
        |    assert(java.nio.file.Files.readString(root.resolve("value.txt")) == "expected\n", "actual product input differs")
        |    println("Then $theninput")
        |    println("PRODUCT_CHECK_PASSED")
        |  }
        |}
        |""".stripMargin)
      }
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-C", host.target.root)
      val commands = Vector(Vector("--literal-pathspecs", "add", "--") ++ findingRecordingBaseline.map(_._1) ++
        Option.when(semantic || security)("src/test/scala/ProductCheck.scala").toVector,
        Vector("-c", "user.name=Native Workflow Fixture", "-c", "user.email=native-workflow@example.invalid",
          "-c", "user.useConfigOnly=true", "commit", "--no-verify", "--no-gpg-sign", "-m",
          "Initial owned finding recording narratives"))
      commands.foreach { command =>
        val result = _run(prefix ++ command)
        require(result.exitCode == 0, result.invocation.logs)
      }
      _sequence = Vector.empty
    }

    /** Fixed setup only, before Start; this cannot accept or rewrite Workflow work. */
    private[NativeWorkflowCliFixture] def _prepare_authoring_build(cml: Boolean = false, lint: Boolean = false,
      discoverAllTests: Boolean = false, lintcheckcommand: String = "Compile / scalafix --check"): Unit = {
      TypedSbtHostPlanFixture.buildAuthoring(root, cml, discoverAllTests)
      if (lint) {
        val repository = Path.of(host.target.root)
        Files.writeString(repository.resolve("project/plugins.sbt"), "addSbtPlugin(\"ch.epfl.scala\" % \"sbt-scalafix\" % \"0.12.1\")\n")
        Files.copy(Path.of(".scalafix.conf").toAbsolutePath, repository.resolve(".scalafix.conf"))
        Files.createDirectories(repository.resolve("src/main/scala-generated"))
        Files.writeString(repository.resolve("src/main/scala-generated/GeneratedFinalizer.scala"),
          "final class GeneratedFinalizer { override protected def finalize(): Unit = () }\n")
        Files.writeString(repository.resolve("build.sbt"), "\nCompile / unmanagedSourceDirectories := (Compile / unmanagedSourceDirectories).value.filterNot(_.getName == \"scala-generated\")\nCompile / managedSources += baseDirectory.value / \"src/main/scala-generated/GeneratedFinalizer.scala\"\nCompile / scalafix / unmanagedSources := (Compile / unmanagedSources).value\nCompile / scalafix / managedSources := Nil\naddCommandAlias(\"fixCheck\", " + Json.fromString(lintcheckcommand).noSpaces + ")\n", java.nio.file.StandardOpenOption.APPEND)
      }
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-C", host.target.root)
      val commands = Vector(Vector("--literal-pathspecs", "add", "--", ".gitignore", "build.sbt",
        "project/build.properties", "src/main/scala/org/simplemodeling/textus/smworkflow/p62authored/LineWriter.scala",
        "docs/validation.md") ++ (if (lint) Vector("project/plugins.sbt", ".scalafix.conf", "src/main/scala-generated/GeneratedFinalizer.scala") else Vector.empty),
        Vector("-c", "user.name=Native Workflow Fixture", "-c", "user.email=native-workflow@example.invalid",
          "-c", "user.useConfigOnly=true", "commit", "--no-verify", "--no-gpg-sign", "-m",
          "Initial owned authoring build inputs"),
        Vector("push", "--no-verify", "--", host.target.endpoint, "HEAD:refs/heads/main"))
      commands.foreach { command =>
        val result = _run(prefix ++ command)
        require(result.exitCode == 0, result.invocation.logs)
      }
      _sequence = Vector.empty
    }

    /** Fixed setup only, before Start; this cannot accept or rewrite Workflow work. */
    private[NativeWorkflowCliFixture] def _prepare_metadata_build(includeSliceRequirements: Boolean = false,
      fixture: Class[?] = classOf[SelectedMetadataFixtureSpec]): Unit = {
      TypedSbtHostPlanFixture.buildMetadata(root, fixture)
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-C", host.target.root)
      val commands = Vector(Vector("--literal-pathspecs", "add", "--", ".gitignore", "build.sbt",
        "project/build.properties") ++ Option.when(includeSliceRequirements)("docs/phase.md"),
        Vector("-c", "user.name=Native Workflow Fixture", "-c", "user.email=native-workflow@example.invalid",
          "-c", "user.useConfigOnly=true", "commit", "--no-verify", "--no-gpg-sign", "-m",
          "Initial owned metadata build fixture"),
        Vector("push", "--no-verify", "--", host.target.endpoint, "HEAD:refs/heads/main"))
      commands.foreach { command =>
        val result = _run(prefix ++ command)
        require(result.exitCode == 0, result.invocation.logs)
      }
      _sequence = Vector.empty
    }

    private[NativeWorkflowCliFixture] def _prepare_repository_conflict(): Unit = {
      val repository = Path.of(host.target.root)
      val peer = root.resolve("peer")
      val prefix = Vector("/usr/bin/git", "--no-optional-locks", "--no-replace-objects",
        "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false", "-c", "credential.helper=",
        "-c", "gc.auto=0", "-c", "maintenance.auto=false")
      def _run_(command: Vector[String]): Unit = {
        val result = _run(prefix ++ command)
        require(result.exitCode == 0, result.invocation.logs)
      }
      def _commit_(directory: Path, message: String): Unit = {
        _run_(Vector("-C", directory.toString, "--literal-pathspecs", "add", "--", "value.txt"))
        _run_(Vector("-C", directory.toString, "-c", "user.name=Native Workflow Fixture",
          "-c", "user.email=native-workflow@example.invalid", "-c", "user.useConfigOnly=true",
          "commit", "--no-verify", "--no-gpg-sign", "-m", message))
      }
      _run_(Vector("clone", "--no-local", "--", root.resolve("upstream.git").toString, peer.toString))
      Files.writeString(peer.resolve("value.txt"), "remote product input\n")
      _commit_(peer, "Remote owned product input")
      _run_(Vector("-C", peer.toString, "push", "--no-verify", "--", host.target.endpoint, "HEAD:refs/heads/main"))
      Files.writeString(repository.resolve("value.txt"), "local product input\n")
      _commit_(repository, "Local owned product input")
      _sequence = Vector.empty
    }
  }

  private def _install_companion(car: Path, root: Path, resource: String, name: String): Path = {
    val archive = new java.util.zip.ZipFile(car.toFile)
    try {
      val component = Option(archive.getEntry("component/main.jar"))
        .getOrElse(throw new AssertionError("Candidate CAR has no component/main.jar"))
      val jar = new java.util.jar.JarInputStream(archive.getInputStream(component))
      try {
        val entry = Iterator.continually(Option(jar.getNextJarEntry())).takeWhile(_.nonEmpty).flatten
          .find(value => !value.isDirectory && value.getName == resource)
        require(entry.nonEmpty, "Candidate CAR does not contain " + resource)
        val destination = root.resolve(name)
        Files.write(destination, jar.readAllBytes(), StandardOpenOption.CREATE_NEW)
        require(destination.toFile.setExecutable(true, true))
        destination
      } finally jar.close()
    } finally archive.close()
  }

  /** Isolated host with the checks required for the selected packaged fixture. */
  def freshPackagedMetals(car: Path, scala3: Boolean, serverSource: String, mode: String,
    formatter: Boolean = false, excludeFormatter: Boolean = false, scalafixRule: Option[String] = None,
    history: Boolean = false, rejectFormattedCandidate: Boolean = false, structuralLint: Boolean = false,
    terminalMetrics: Boolean = false, declareProcedurePolicy: Boolean = true,
    metalsBeforeProcedure: Boolean = false, stringInterpolationCleanup: Boolean = false,
    captureFormatterCompileInputs: Boolean = false, managedFormatterPrograms: Option[Path] = None,
    managedFormatterConfiguration: Option[String] = None, legacyFormatterWithoutDialect: Boolean = false,
    testFormattedRepair: Boolean = false, legacyFormatterProjectOverride: Option[String] = None): Scenario = {
    val membershipRepair = Option.when(mode.startsWith("membership-"))(mode.stripPrefix("membership-"))
    val metalsMode = if (membershipRepair.nonEmpty) "completed" else mode
    val registerMetals = !scalafixRule.contains("ProcedureSyntax") || metalsBeforeProcedure
    require(Set("completed", "unavailable", "refactor", "source")(metalsMode))
    require(!rejectFormattedCandidate || (scala3 && formatter && scalafixRule.contains("ProcedureSyntax")))
    require(!scalafixRule.contains("OrganizeImports") || (scala3 && formatter && history))
    require(!structuralLint || (scala3 && formatter && !excludeFormatter && scalafixRule.isEmpty))
    require(!terminalMetrics || scalafixRule.contains("RedundantSyntax"))
    require(managedFormatterConfiguration.isEmpty || (managedFormatterPrograms.nonEmpty && !formatter))
    require(!legacyFormatterWithoutDialect || formatter)
    require(legacyFormatterProjectOverride.isEmpty || formatter)
    require(!testFormattedRepair || (formatter && mode == "completed" && scalafixRule.isEmpty && !structuralLint))
    require(membershipRepair.forall(Set("pass", "rollback", "refuse", "unavailable", "ambiguous", "array", "local")) &&
      (membershipRepair.isEmpty || (scala3 && !formatter && scalafixRule.isEmpty && !structuralLint)))
    val parent = Files.createDirectories(_primary.resolve("target/sm-workflow/work/native-cli"))
    val root = Files.createTempDirectory(parent, if (scala3) "packaged-metals-3-" else "packaged-metals-2-").toRealPath()
    TypedSbtHostPlanFixture.build(root, true)
    val repository = root.resolve("repository")
    if (testFormattedRepair) {
      val test = repository.resolve("src/test/scala/ProductCheck.scala")
      Files.writeString(test, Files.readString(test).replace("    println(\"PRODUCT_CHECK_PASSED\")",
        """    assert(java.nio.file.Files.readString(root.resolve("src/main/scala/RepairExample.scala")).contains("val value = 1"))
          |    assert(RepairExample.value == 1)
          |    println("PRODUCT_CHECK_PASSED")""".stripMargin))
    }
    val managedPrograms = managedFormatterPrograms.toVector.flatMap { file =>
      val configured = parse(Files.readString(file)).fold(throw _, identity)
      val programs = configured.as[Vector[Json]].fold(throw _, identity)
      def operation(row: Json): String = row.hcursor.get[String]("operation").fold(throw _, identity)
      require(programs.map(operation).sorted == Vector("bsp-target-discovery", "scalafmt-apply", "scalafmt-effective-preview"),
        "Select the three independently registered fixture operations")
      val discovery = programs.find(operation(_) == "bsp-target-discovery").get.hcursor
      val executable = discovery.get[String]("bspExecutable").fold(throw _, identity)
      val args = discovery.get[Vector[String]]("bspArguments").fold(throw _, identity)
      // sbt rewrites its connection file when it starts. Its own serialization
      // must preserve the workspace snapshot already bound to the request.
      val connection = Json.obj("name" -> Json.fromString("sbt"),
        "version" -> Json.fromString("1.9.7"), "bspVersion" -> Json.fromString("2.1.0-M1"),
        "languages" -> Json.arr(Json.fromString("scala")),
        "argv" -> Json.fromValues((executable +: args).map(Json.fromString)))
      Files.writeString(Files.createDirectories(repository.resolve(".bsp")).resolve("sbt.json"), connection.noSpaces)
      Files.writeString(repository.resolve(".gitignore"), "\n.bsp/\n", java.nio.file.StandardOpenOption.APPEND)
      programs.map(row => row.mapObject(_.add("target", Json.fromString("sm-workflow-repository"))
        .add("profile", Json.fromString("local"))))
    }
    if (formatter || scalafixRule.nonEmpty || membershipRepair.nonEmpty || managedFormatterConfiguration.nonEmpty)
      Files.writeString(root.resolve("packaged-scala-tools"), "enabled")
    val build = repository.resolve("build.sbt")
    if (scala3) Files.writeString(build, Files.readString(build).replace("2.12.18", "3.3.8"))
    if (captureFormatterCompileInputs) Files.writeString(build, Files.readString(build) + """
      |Compile / sourceGenerators += Def.task {
      |  val source = IO.read(baseDirectory.value / "src/main/scala/RepairExample.scala")
      |  val snapshots = baseDirectory.value.getParentFile / "formatter-compile-inputs"
      |  IO.createDirectory(snapshots)
      |  val index = Option(snapshots.list()).toSeq.flatten.size
      |  IO.write(snapshots / (index.toString + ".scala"), source)
      |  Seq.empty[java.io.File]
      |}.taskValue
      |""".stripMargin)
    val declarepolicy = scalafixRule.exists(rule => rule != "ProcedureSyntax" || declareProcedurePolicy)
    val formatting = formatter || managedFormatterConfiguration.nonEmpty
    if (formatting || declarepolicy) Files.writeString(repository.resolve("project.yaml"),
      "build:\n  scalaVersion: \"" + (if (scala3) "3.3.8" else "2.12.18") + "\"\n" +
        "validation:\n  sharedScalaLint: true\n" +
        (if (formatting) "  scalafmt:\n    enabled: true\n" else "") +
        (if (scalafixRule.contains("OrganizeImports"))
          "  scalaLint:\n    semanticdbRoots:\n      compile: target/semanticdb\n  metals:\n    enabled: true\n    serverIdentity: scala-metals-1-5-3\n    timeoutMillis: 1000\n"
         else "  metals:\n    enabled: " + testFormattedRepair.toString + "\n"))
    scalafixRule.foreach { rule =>
      require(Set("RedundantSyntax", "ProcedureSyntax", "OrganizeImports")(rule))
      if (declarepolicy) Files.writeString(repository.resolve(".scalafix.conf"), "rules = [" + rule + "]\n" +
        (if (rule == "RedundantSyntax") s"RedundantSyntax.finalObject = true\nRedundantSyntax.stringInterpolator = $stringInterpolationCleanup\n"
         else if (rule == "OrganizeImports") "OrganizeImports.removeUnused = false\n" else ""))
      if (rule == "OrganizeImports") Files.writeString(build, Files.readString(build) + """
        |Compile / scalacOptions ++= Seq("-Xsemanticdb", "-sourceroot", baseDirectory.value.toString,
        |  "-semanticdb-target", (baseDirectory.value / "target" / "semanticdb").toString)
        |Compile / sourceGenerators += Def.task {
        |  val source = IO.read(baseDirectory.value / "src/main/scala/RepairExample.scala")
        |  val snapshots = baseDirectory.value.getParentFile / "compiler-inputs"
        |  IO.createDirectory(snapshots)
        |  val index = Option(snapshots.list()).toSeq.flatten.size
        |  IO.write(snapshots / (index.toString + ".scala"), source)
        |  Seq.empty[java.io.File]
        |}.taskValue
        |Compile / compile := {
        |  val result = (Compile / compile).value
        |  val input = IO.readBytes(baseDirectory.value / "src/main/scala/RepairExample.scala")
        |  val hash = java.security.MessageDigest.getInstance("SHA-256").digest(input).map(b => f"${b & 0xff}%02x").mkString
        |  IO.append(baseDirectory.value.getParentFile / "successful-compiles.txt", hash + "\n")
        |  result
        |}
        |""".stripMargin)
      if (rule == "ProcedureSyntax") Files.writeString(build, Files.readString(build) +
        "\nscalacOptions ++= Seq(\"-source:3.0-migration\", \"-Werror\", \"-color:never\")\n")
    }
    if (rejectFormattedCandidate) Files.writeString(build, Files.readString(build) + """
      |Compile / compile := {
      |  val result = (Compile / compile).value
      |  val source = IO.read(baseDirectory.value / "src/main/scala/RepairExample.scala")
      |  if (source.contains("val value = 1")) {
      |    IO.write(target.value / "observed-formatted-candidate.txt", source)
      |    sys.error("Fixture revalidation rejected the formatted candidate")
      |  }
      |  result
      |}
      |""".stripMargin)
    if (formatter) Files.writeString(repository.resolve(".scalafmt.conf"),
      "version = \"3.8.6\"\n" +
        (if (legacyFormatterWithoutDialect) "" else "runner.dialect = " + (if (scala3) "scala3" else "scala212") + "\n") +
        (if (history) "docstrings.style = keep\n" else "") +
        (if (excludeFormatter) "project.excludePaths = [\"src/main/scala/RepairExample.scala\"]\n" else "") +
        legacyFormatterProjectOverride.getOrElse(""))
    managedFormatterConfiguration.foreach(config => Files.writeString(repository.resolve(".scalafmt.conf"), config))
    if (structuralLint) _packaged_structural_lint(repository)
    membershipRepair.foreach(value => VectorMembershipRepairFixture.configure(repository, value, _primary, _shared_lint_rule_artifact()))
    if (history) {
      val source = repository.resolve("src/main/scala/RepairExample.scala")
      Files.createDirectories(source.getParent)
      Files.writeString(source, "/**\n  * @since   Nov. 1, 2025\n  * @version Nov. 1, 2025\n  * @author  Fixture\n  */\nobject RepairExample {}\n")
    }
    val input = V.GoalPhaseStartInput("packaged-metals", "smwf-packaged-metals")
    val paths = Vector("src/main/scala/RepairExample.scala", "project.yaml")
    val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)) ++
      Option.when(structuralLint || membershipRepair.nonEmpty)(GoalPhaseNativeValidation.Check("scala-lint", 2, WorkflowSbtValidation.Kind.FixCheck)) ++
      Option.when(membershipRepair.nonEmpty)(GoalPhaseNativeValidation.Check("membership-tests", 3, WorkflowSbtValidation.Kind.TestOnly)) ++
      Option.when(testFormattedRepair)(GoalPhaseNativeValidation.Check("repaired-source-test", 2, WorkflowSbtValidation.Kind.Test))
    val normal = ThreeWorkflowNormalHostFixture.definition(root)
    val host = normal.copy(target = normal.target.copy(root = repository.toString), goal = normal.goal.copy(
      input = input, candidatePaths = paths, stepValidation = normal.goal.stepValidation.copy(checks = checks),
      phaseValidation = normal.goal.phaseValidation.copy(checks = checks),
      closure = if (terminalMetrics) normal.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1),
        GoalPhaseNativeClosure.StepProgram(GoalPhaseNativeReleaseClosure.programIdentity, 2))) else normal.goal.closure),
      repository = normal.repository.copy(input = normal.repository.input.copy(repositoryIdentity = input.repositoryIdentity)))
    val plan = GoalPhaseOrderedProgression.Plan("packaged-metals", "1", input.phaseIdentity, input.repositoryIdentity,
      Vector(GoalPhaseOrderedProgression.Step("step-1", "Remove one invalid Scala import", paths, Vector.empty,
        checks.map(_.identity))), checks.map(_.identity), repairLimit = 4)
    val scenario = new Scenario(root, host, plan, None, Some(TypedSbtHostPlanFixture.normalExecutable))
    _host_files(scenario, Vector(root), false, Some(Vector("POST")), false, None)
    val server = root.resolve("metals-fixture-server")
    Files.writeString(server, serverSource)
    require(server.toFile.setExecutable(true))
    val companion = _install_companion(car, root, "META-INF/sm-workflow/sm-workflow-metals-bridge.py",
      "sm-workflow-metals-bridge.py")
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 5000L, "executionTimeoutMillis" -> 70000L,
      "terminationGraceMillis" -> 1000L, "stdinBytes" -> 1048576L, "stdoutBytes" -> 1048576L,
      "stderrBytes" -> 65536L, "argumentCount" -> 16L, "argumentBytes" -> 4096L,
      "artifactCount" -> 1L, "artifactBytes" -> 1L, "workAreaBytes" -> 4194304L)
      .map((key, value) => key -> Json.fromLong(value))*)
    val program = Json.obj("capability" -> Json.fromString(ScalaMetalsProcess.capability),
      "identity" -> Json.fromString("controlled-metals-companion"), "executable" -> Json.fromString(companion.toString),
      "fixedArguments" -> Json.arr(), "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits,
      "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin"),
        "SM_WORKFLOW_METALS_SERVER" -> Json.fromString(server.toString),
        "METALS_FIXTURE_TRACE" -> Json.fromString(root.resolve("metals.trace").toString),
        "METALS_FIXTURE_MODE" -> Json.fromString(metalsMode)), "allowedArtifacts" -> Json.arr(),
      "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False)
    val configPath = root.resolve(".textus/config.json")
    val config = parse(Files.readString(configPath)).fold(throw _, identity)
    val process = parse(config.hcursor.get[String]("textus.subsystem.process-execution.plan").fold(throw _, identity)).fold(throw _, identity)
    val sbt = process.hcursor.get[Vector[Json]]("sbtPrograms").fold(throw _, identity).map(
      _.mapObject(_.add("operation", Json.fromString("compile"))))
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = if (terminalMetrics) TypedGitHostPlanFixture.plan(target,
      kinds = TypedGitHostPlanFixture.observations ++ Vector(GitOperationKind.IndexTree,
        GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = paths, goalMessages = Vector("Complete selected Step", "Complete selected Phase records"),
      goalSelections = Vector(paths, paths))
    else TypedGitHostPlanFixture.plan(target, kinds = Vector(GitOperationKind.CommitMetadata,
      GitOperationKind.TreeChanges, GitOperationKind.BlobContent))
    val gitPrograms = git.hcursor.get[Vector[Json]]("gitPrograms").fold(throw _, identity)
    val gitCapabilities = gitPrograms.map(_.hcursor.downField("capability").focus.getOrElse(throw new AssertionError("Missing git capability")))
    val formatcap = WorkflowScalaToolProcess.capability
    val formatprogram = if (!formatter && scalafixRule.isEmpty) Vector.empty else {
      val script = _install_companion(car, root, "META-INF/sm-workflow-runtime/sm-workflow-scala-tool-bridge.py",
        "sm-workflow-scala-tool-bridge.py")
      val java = Path.of(System.getProperty("java.home"), "bin", "java").toRealPath()
      val classpath = _primary.resolve("target/sm-workflow/scala-tool-fixture/scalafmt-classpath.txt").toRealPath()
      val fixclasspath = _primary.resolve("target/sm-workflow/scala-tool-fixture/scalafix-classpath.txt").toRealPath()
      (if (formatter) Vector(Json.obj("capability" -> Json.fromString(formatcap),
        "identity" -> Json.fromString("fixture-scalafmt-3-8-6"), "executable" -> Json.fromString(script.toString),
        "fixedArguments" -> Json.arr(Json.fromString("--java"), Json.fromString(java.toString),
          Json.fromString("--classpath-file"), Json.fromString(classpath.toString)),
        "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits,
        "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin")),
        "allowedArtifacts" -> Json.arr(), "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False)) else Vector.empty) ++
        Vector(Json.obj("capability" -> Json.fromString(WorkflowScalaToolProcess.scalafixCapability),
          "identity" -> Json.fromString("fixture-scalafix-0-12-1"), "executable" -> Json.fromString(script.toString),
          "fixedArguments" -> Json.arr(Json.fromString("--tool"), Json.fromString("scalafix"),
            Json.fromString("--java"), Json.fromString(java.toString), Json.fromString("--classpath-file"),
            Json.fromString(fixclasspath.toString)), "argumentTemplates" -> Json.arr(Json.arr()), "limits" -> limits,
          "environment" -> Json.obj("PATH" -> Json.fromString("/usr/bin:/bin")), "allowedArtifacts" -> Json.arr(),
          "allowedInputFiles" -> Json.obj(), "allowsWorkingDirectory" -> Json.False))
    }
    val lint = Option.when(structuralLint || membershipRepair.nonEmpty)(TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable,
      Vector(2), operation = org.goldenport.cncf.processexecution.SbtOperation.FixCheck))
    val membershiptests = Option.when(membershipRepair.nonEmpty)(TypedSbtHostPlanFixture.plan(root,
      TypedSbtHostPlanFixture.normalExecutable, Vector(3), operation = org.goldenport.cncf.processexecution.SbtOperation.TestOnly,
      testClasses = Vector("example.MembershipSpec")))
    val formattertests = Option.when(testFormattedRepair)(TypedSbtHostPlanFixture.plan(root,
      TypedSbtHostPlanFixture.normalExecutable, Vector(2), operation = org.goldenport.cncf.processexecution.SbtOperation.Test))
    val extraTests = membershiptests.orElse(formattertests).toVector
    def _array_(value: Json, key: String): Vector[Json] = value.hcursor.get[Vector[Json]](key).fold(throw _, identity)
    val lintprograms = lint.toVector.flatMap(_array_(_, "sbtPrograms")).map(_.mapObject(_.add("lintInput", Json.True)))
    val testprograms = extraTests.flatMap(_array_(_, "sbtPrograms"))
    val grants = _array_(process, "grants").map { grant =>
      val capabilities = grant.hcursor.get[Vector[Json]]("capabilities").fold(throw _, identity)
      val added = Option.when(registerMetals)(Json.fromString(ScalaMetalsProcess.capability)).toVector ++
        (if (formatter) Vector(Json.fromString(formatcap)) else Vector.empty) ++
        (if (formatter || scalafixRule.nonEmpty) Vector(Json.fromString(WorkflowScalaToolProcess.scalafixCapability)) else Vector.empty) ++
        managedPrograms.map(_.hcursor.downField("capability").focus.getOrElse(throw new AssertionError("Missing managed capability")))
      grant.mapObject(_.add("capabilities", Json.fromValues((capabilities ++ added ++
        (lintprograms ++ testprograms).map(_.hcursor.downField("capability").focus.getOrElse(throw new AssertionError("Missing lint/test capability"))) ++ gitCapabilities).distinct)))
    }
    val programs = process.hcursor.get[Vector[Json]]("programs").toOption.getOrElse(Vector.empty)
    val updated = process.mapObject(_.add("gitPrograms", Json.fromValues(
      if (terminalMetrics) gitPrograms else _array_(process, "gitPrograms") ++ gitPrograms))
      .add("sbtPrograms", Json.fromValues(sbt ++ lintprograms ++ testprograms))
      .add("workspaces", Json.fromValues(_array_(process, "workspaces") ++ (lint.toVector ++ extraTests).flatMap(_array_(_, "workspaces"))))
      .add("workspaceGrants", Json.fromValues(_array_(process, "workspaceGrants") ++ (lint.toVector ++ extraTests).flatMap(_array_(_, "workspaceGrants"))))
      .add("grants", Json.fromValues(grants))
      .add("programs", Json.fromValues(programs ++ Option.when(registerMetals)(program) ++ formatprogram)))
    val runtimePlan = if (managedPrograms.isEmpty) updated else updated.mapObject { fields =>
      val version = fields.add("schema", Json.fromString("cncf.runtime-process-execution.v10"))
        .add("scalaToolPrograms", Json.fromValues(managedPrograms))
      Vector("gitRepositories", "validationChecks", "sessionCandidateWorkspaces", "workspaceInitializations", "flutterPrograms")
        .foldLeft(version)((value, key) => value.add(key, Json.arr()))
    }
    val configured = config.mapObject { fields =>
      val base = fields.add("textus.subsystem.process-execution.plan", Json.fromString(runtimePlan.noSpaces))
      if (history) base.add("sm-workflow.source.history.style", Json.fromString("goldenport"))
        .add("sm-workflow.source.history.rule", PrimaryGenerationHistorySpecificationFixture.rule)
      else if (excludeFormatter) base.add("sm-workflow.source.style", Json.fromString("goldenport"))
        .add("sm-workflow.source.history.style", Json.fromString("none"))
      else base.add("sm-workflow.source.history.style", Json.fromString("none"))
    }
    Files.writeString(configPath, configured.noSpaces)
    if (terminalMetrics) scenario.selectCompletionPolicy(GoalPhasePostCompletionSync.localPolicy)
    scenario.prepareRepository()
    if (metalsMode == "unavailable") Files.delete(server)
    scenario
  }

  private def _packaged_structural_lint(repository: Path): Unit = {
    val project = repository.resolve("project")
    Vector("ScalaLintInput.scala", "ScalaLintDelta.scala", "ScalaLintAdmission.scala").foreach { name =>
      Files.copy(_primary.resolve("project").resolve(name), project.resolve(name))
    }
    Files.writeString(project.resolve("plugins.sbt"),
      "addSbtPlugin(\"ch.epfl.scala\" % \"sbt-scalafix\" % \"0.12.1\")\n" +
        "libraryDependencies += \"com.typesafe\" % \"config\" % \"1.4.3\"\n" +
        "libraryDependencies += \"org.scalameta\" %% \"scalameta\" % \"4.9.3\"\n")
    Files.writeString(repository.resolve(".scalafix.conf"),
      "rules = [NoStructuralIndentation]\nNoStructuralIndentation.structuralDslSymbols = [\"example/RepairExample.compose().\"]\n")
    val build = """
      |semanticdbEnabled := true
      |scalafixScalaBinaryVersion := "2.13"
      |ScalafixConfig / internalDependencyClasspath += Attributed.blank(new java.io.File(java.net.URI.create(__RULE_ARTIFACT__)))
      |libraryDependencies += "com.typesafe" % "config" % "1.4.3" % ScalafixConfig
      |scalafixConfig := org.simplemodeling.scalalint.ScalaLintInput.selected(sys.props.toMap).map { selected =>
      |  val destination = target.value / "scala-lint" / "actual.conf"
      |  IO.write(destination, selected.json, java.nio.charset.StandardCharsets.UTF_8)
      |  destination
      |}.orElse(Some(baseDirectory.value / ".scalafix.conf"))
      |lazy val selectedReporter = settingKey[Option[org.simplemodeling.scalalint.ScalaLintAdmission.Reporter]]("Actual selected lint reporter")
      |lazy val selectedCheck = taskKey[Unit]("Actual affected lint admission")
      |selectedReporter := org.simplemodeling.scalalint.ScalaLintInput.selected(sys.props.toMap).map(input =>
      |  new org.simplemodeling.scalalint.ScalaLintAdmission.Reporter(baseDirectory.value.toPath, input, text => System.out.println(text)))
      |ThisBuild / scalafixCallback := (LocalRootProject / selectedReporter).value
      |  .getOrElse((ThisBuild / scalafixCallback).value)
      |Compile / scalafix / unmanagedSources := {
      |  val sources = (Compile / unmanagedSources).value
      |  selectedReporter.value.fold(sources)(reporter => sources.filter(reporter.selected))
      |}
      |Compile / scalafix / managedSources := Nil
      |Compile / scalafix / aggregate := false
      |selectedCheck := Def.taskDyn {
      |  val reporter = selectedReporter.value.getOrElse(sys.error("Selected native lint input is absent"))
      |  if (!(Compile / unmanagedSources).value.exists(reporter.selected))
      |    sys.error("Fixture requires a selected handwritten Compile source")
      |  else Def.task {
      |    val result = (Compile / scalafix).toTask(" --check").result.value
      |    result match {
      |      case Value(_) => ()
      |      case Inc(failure) =>
      |        val exceptions = Incomplete.allExceptions(failure)
      |        if (exceptions.isEmpty || !exceptions.forall {
      |          case error: _root_.scalafix.sbt.ScalafixFailed => error.errors.nonEmpty && error.errors.forall(_ == _root_.scalafix.interfaces.ScalafixError.LinterError)
      |          case _ => false
      |        }) throw failure
      |    }
      |    reporter.finish()
      |  }
      |}.value
      |addCommandAlias("fixCheck", "selectedCheck")
      |""".stripMargin.replace("__RULE_ARTIFACT__", Json.fromString(_shared_lint_rule_artifact()).noSpaces)
    Files.writeString(repository.resolve("build.sbt"), build, StandardOpenOption.APPEND)
  }

  def fresh(name: String, remote: Boolean = false, resourceRoots: Vector[Path] = Vector.empty,
    bootstrapSelectedInput: Boolean = true, httpMethods: Option[Vector[String]] = Some(Vector("POST")),
    denyGit: Boolean = false, mappedExecution: Option[(Json, Json)] = None,
    sbtRepair: Option[Path] = None, classifiedSbtRepair: Boolean = false, sourceHistory: Boolean = false,
    repairContinuation: Boolean = false, documentRevision: Boolean = false, sbtDiagnosticBytes: Int = 0,
    laterPlanPurpose: Option[String] = None, selectedGoalPaths: Option[Vector[String]] = None,
    acceptance: Option[A.Adoption] = None): Scenario = {
    require((sbtDiagnosticBytes >= 0 && sbtDiagnosticBytes <= 90000 || sbtDiagnosticBytes == 1500000) &&
      (sbtDiagnosticBytes == 0 || sbtRepair.nonEmpty),
      "Diagnostic padding requires a selected SBT build and 0..90000 or exactly 1500000 bytes")
    require(sbtDiagnosticBytes == 0 || !sourceHistory, "Diagnostic padding selects the ordinary ProductCheck build")
    require(!documentRevision || (repairContinuation && sbtRepair.contains(TypedSbtHostPlanFixture.normalExecutable)),
      "Document revision requires the existing normal SBT continuation variant")
    require(!repairContinuation || (sbtRepair.nonEmpty && !sourceHistory && !remote &&
      mappedExecution.isEmpty && !classifiedSbtRepair), "Continuation requires only its explicit normal SBT variant")
    require(!classifiedSbtRepair || sbtRepair.nonEmpty, "Classified SBT repair requires its selected SBT executable")
    require(!sourceHistory || sbtRepair.nonEmpty, "Source history requires its selected SBT executable")
    val parent = Files.createDirectories(_primary.resolve("target/sm-workflow/work/native-cli"))
    val root = Files.createTempDirectory(parent, name + "-")
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val goal = if (repairContinuation) original.goal.copy(
      input = V.GoalPhaseStartInput("1", "smwf-p62-cli-continuation"),
      candidatePaths = Vector("value.txt", "docs/phase.md") ++ Option.when(documentRevision)("docs/checklist.md"),
      closure = original.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1), GoalPhaseNativeClosure.StepProgram("step-2", 2))))
      else if (sourceHistory) original.goal.copy(
      input = V.GoalPhaseStartInput("1", "smwf-p61-cli-source-history"),
      candidatePaths = Vector("src/main/scala/HistoryExample.scala"))
      else if (sbtRepair.nonEmpty) original.goal.copy(
      input = V.GoalPhaseStartInput("1", "smwf-p61-cli-check-repair"), candidatePaths = Vector("value.txt"))
      else original.goal
    val selectedgoal = goal.copy(candidatePaths = selectedGoalPaths.getOrElse(goal.candidatePaths))
    val host = original.copy(target = original.target.copy(root = root.resolve("repository").toString), goal = selectedgoal,
      repository = original.repository.copy(input = original.repository.input.copy(
        repositoryIdentity = goal.input.repositoryIdentity)))
    sbtRepair.foreach { _ =>
      if (sourceHistory) TypedSbtHostPlanFixture.buildSourceHistory(root)
      else {
        TypedSbtHostPlanFixture.build(root, true, sbtDiagnosticBytes)
        Files.writeString(root.resolve("repository/value.txt"), "initial\n")
      }
    }
    val classification = Option.when(mappedExecution.nonEmpty || classifiedSbtRepair) {
      import GoalPhaseWorkClassification.*
      val coding = Classification(Kind.CODING, Complexity.STANDARD, Domain.PROGRAMMING, Footprint.MEDIUM)
      val review = Classification(Kind.REVIEW, Complexity.STANDARD, Domain.ENGINEERING, Footprint.MEDIUM)
      Assignment(coding, coding, review)
    }
    val steps = Vector(GoalPhaseOrderedProgression.Step("step-1",
      if (sourceHistory) "Set the selected compiled HistoryExample value to 42 without authoring history"
      else if (sbtRepair.nonEmpty) "Correct selected product input to expected newline" else "Implement the selected boundary",
      host.goal.candidatePaths, Vector.empty, Vector("test"), classification)) ++
      Option.when(repairContinuation)(GoalPhaseOrderedProgression.Step("step-2",
        "Append the next guide entry to docs/phase.md", Vector("docs/phase.md") ++
          Option.when(documentRevision)("docs/checklist.md"), Vector("step-1"), Vector("test"), None)) ++
      laterPlanPurpose.toVector.map(purpose => GoalPhaseOrderedProgression.Step("later-retained-step", purpose,
        host.goal.candidatePaths, Vector("step-1"), Vector("test")))
    val plan = GoalPhaseOrderedProgression.Plan("native-selected-plan", "1", host.goal.input.phaseIdentity,
      host.goal.input.repositoryIdentity, steps,
      Vector("test"), repairLimit = if (repairContinuation) 2 else if (sbtRepair.nonEmpty) 1 else 0,
      phaseReviewClassification = classification.map(_.review), acceptance = acceptance)
    val port = if (remote) Some(_available_port()) else None
    val scenario = new Scenario(root, host, plan, port, sbtRepair, sourceHistory = sourceHistory,
      repairContinuation = repairContinuation, documentRevision = documentRevision, sbtDiagnosticBytes = sbtDiagnosticBytes)
    _host_files(scenario, resourceRoots ++ Option.when(classifiedSbtRepair || repairContinuation || sbtDiagnosticBytes == 1500000)(root),
      bootstrapSelectedInput, httpMethods, denyGit, mappedExecution)
    scenario.prepareRepository()
    scenario
  }

  /** Two repositories under one isolated host; only a later ordinary Advance runs checks.
    * Fixture setup/adoption is SPECIFICATION-OWNED, never genuine Human consent.
    */
  def freshDependency(name: String, denial: String = "none",
    bindingTransform: GoalPhaseDependencyValidation.Binding => GoalPhaseDependencyValidation.Binding = value => value,
    dependencyChecks: Option[Vector[GoalPhaseNativeValidation.Check]] = None): Scenario = {
    import io.circe.syntax.*
    import GoalPhaseDependencyValidation as DV
    val executable = TypedSbtHostPlanFixture.normalExecutable
    val initial = fresh(name, sbtRepair = Some(executable), repairContinuation = true)
    val dependencyroot = initial.root.resolve("dependency")
    TypedSbtHostPlanFixture.build(dependencyroot, true)
    val repository = dependencyroot.resolve("repository").toRealPath()
    if (dependencyChecks.exists(_.exists(_.kind == WorkflowSbtValidation.Kind.FixCheck))) {
      // These ordinary SBT tasks belong only to the explicitly selected lint
      // fixture. Their inputs are committed with the original dependency base.
      Files.writeString(repository.resolve("build.sbt"), """
        |lazy val fixCheck = taskKey[Unit]("Check the specification-owned dependency input")
        |fixCheck := {
        |  val root = baseDirectory.value
        |  IO.append(root.getParentFile / "sbt-fix-check-executions.txt", java.lang.ProcessHandle.current().pid().toString + "\n")
        |  if (IO.read(root / "value.txt") != "expected\n")
        |    sys.error("SPECIFICATION-OWNED FixCheck: value.txt must contain expected followed by LF")
        |}
        |Compile / sourceGenerators += Def.task {
        |  IO.append(baseDirectory.value.getParentFile / "sbt-compile-executions.txt", java.lang.ProcessHandle.current().pid().toString + "\n")
        |  Seq.empty[java.io.File]
        |}.taskValue
        |""".stripMargin, StandardOpenOption.APPEND)
    }
    Files.writeString(repository.resolve("value.txt"), "initial\n")
    val base = initial.prepareDependencyBase(repository)
    val binding = DV.Binding("specification-cncf-validation", 1, "step-1",
      GoalPhaseDependencyScope.Component("org.simplemodeling.control", initial.plan.repository, "sm-workflow-repository"),
      GoalPhaseDependencyScope.Component("org.goldenport.cncf", "goldenport-cncf", "cncf-source"),
      repository.toString, "main", Vector("value.txt"), base,
      "SPECIFICATION-OWNED adoption against the actual isolated Git objects; no retrospective Start capture",
      dependencyChecks.getOrElse(Vector(GoalPhaseNativeValidation.Check("cncf-compile", 2, WorkflowSbtValidation.Kind.Compile),
        GoalPhaseNativeValidation.Check("cncf-test", 3, WorkflowSbtValidation.Kind.Test))))
    val selectedbinding = bindingTransform(binding)
    require(DV.bindingValid(selectedbinding), "Select a valid-shaped specification binding; native Git owns actual matching")
    val host = initial.host.copy(goal = initial.host.goal.copy(dependencyValidation = Some(selectedbinding)))
    val scenario = new Scenario(initial.root, host, initial.plan, None, Some(executable),
      startingLogIndex = 100, repairContinuation = true)
    val config = initial.root.resolve(".textus/config.json")
    val current = parse(Files.readString(config)).fold(error => throw new AssertionError(error.message), identity)
    val primary = parse(current.hcursor.get[String]("textus.subsystem.process-execution.plan").toOption.get)
      .fold(error => throw new AssertionError(error.message), identity)
    val processes = TypedSbtHostPlanFixture.dependencyPlan(primary, dependencyroot, executable, binding, denial)
    Files.writeString(config, current.mapObject(_.add("sm-workflow.runtime.definition",
      Json.fromString(ThreeWorkflowRuntimeParameters.encode(host).noSpaces))
      .add("textus.subsystem.process-execution.plan", Json.fromString(processes.noSpaces))).noSpaces)
    scenario
  }

  /** Required tracked Phase records with a distinct ordinary release owner.
    * The caller may remove/restore a single read binding to exercise an actual
    * capture failure; no receipt or private Workflow state is manufactured.
    */
  def freshPhaseRecordingCapture(name: String, executable: Path, symlinkRecord: Boolean = false): Scenario = {
    import io.circe.generic.auto.*
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Select normal SBT")
    val original = fresh(name, sbtRepair = Some(executable))
    original.prepareRecordingSourceBaseline(symlinkRecord)
    val paths = Vector("value.txt", "src/main", "src/test", "docs/phase.md")
    val host = original.host.copy(goal = original.host.goal.copy(candidatePaths = paths,
      closure = original.host.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1),
        GoalPhaseNativeClosure.StepProgram(GoalPhaseNativeReleaseClosure.programIdentity, 2)))))
    val plan = original.plan.copy(steps = original.plan.steps.map(_.copy(ownedPaths = paths)))
    val scenario = new Scenario(original.root, host, plan, None, Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = paths, goalMessages = Vector("Complete selected Step", "Complete selected Phase records"),
      goalSelections = Vector(paths, paths))
    val process = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1), Some(git))
    val policy = CompletionRecords.Policy(Vector(CompletionRecords.Target("phase", plan.phase, Vector("docs/phase.md"))))
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).toOption.get
    Files.writeString(configfile, config.mapObject(_.add("textus.subsystem.process-execution.plan", Json.fromString(process.noSpaces))
      .add(CompletionRecords.declaration.name, Json.fromString(summon[io.circe.Encoder[CompletionRecords.Policy]].apply(policy).noSpaces))).noSpaces)
    scenario.selectCompletionPolicy(GoalPhasePostCompletionSync.localPolicy)
    scenario
  }

  /** Release FIX keeps the accepted Step and uses a distinct fixed Final program. */
  def freshReleaseFix(name: String, executable: Path, recording: Boolean = false,
    requiredCondition: Boolean = false, repairLimit: Int = 1,
    additionalConditions: Vector[A.Condition] = Vector.empty,
    focusedSuite: Option[String] = None): Scenario = {
    val original = fresh(name, sbtRepair = Some(executable))
    require(!recording || focusedSuite.isEmpty)
    val suitePaths = focusedSuite.toVector.map(suite => "src/test/scala/" + suite.replace('.', '/') + ".scala")
    val buildPaths = if (focusedSuite.nonEmpty) Vector("build.sbt") else Vector.empty
    val stepPaths = (if (recording) findingRecordingPaths else Vector("value.txt", "docs/usage.md")) ++ buildPaths
    val paths = stepPaths ++ suitePaths
    val host = original.host.copy(goal = original.host.goal.copy(candidatePaths = paths,
      closure = original.host.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1),
        GoalPhaseNativeClosure.StepProgram(GoalPhaseNativeReleaseClosure.programIdentity, 2)))))
    val plan = original.plan.copy(repairLimit = repairLimit, steps = original.plan.steps.map(_.copy(ownedPaths = paths,
      purpose = "Write expected newline and document the exact accepted product input")),
      acceptance = Option.when(requiredCondition)(A.Adoption("Retain the exact accepted input contract", Vector(
        A.Condition("usage-contract", "phase", true, "The usage document describes exactly expected followed by LF")) ++ additionalConditions)))
    val scenario = new Scenario(original.root, host, plan, None, Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata) ++
      (if (focusedSuite.nonEmpty) Vector(GitOperationKind.TreeChanges, GitOperationKind.BlobContent) else Vector.empty),
      goalPaths = paths, goalMessages = Vector("Complete selected Step", "Complete accepted Release FIX"),
      goalSelections = Vector(stepPaths, paths.filterNot(Set("value.txt", "build.sbt"))))
    val baseProcess = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1), Some(git))
    val process = focusedSuite.fold(baseProcess) { suite =>
      val focused = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(2),
        operation = SbtOperation.TestOnly, testClasses = Vector(suite))
      def rows(value: Json, name: String): Vector[Json] =
        value.hcursor.get[Vector[Json]](name).toOption.get
      Vector("sbtPrograms", "workspaces", "workspaceGrants").foldLeft(baseProcess) { (current, name) =>
        current.mapObject(_.add(name, Json.fromValues(rows(baseProcess, name) ++ rows(focused, name))))
      }.mapObject(_.add("grants", Json.arr(rows(baseProcess, "grants").head.mapObject(_.add("capabilities",
        Json.fromValues(rows(rows(baseProcess, "grants").head, "capabilities") ++
          rows(rows(focused, "grants").head, "capabilities")))))))
    }
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).toOption.get
    Files.writeString(configfile, config.mapObject { fields =>
      val selected = fields.add("textus.subsystem.process-execution.plan", Json.fromString(process.noSpaces))
      if (recording) selected.add(GoalPhaseFindingRecording.declaration.name,
        Json.fromString(_finding_recording_policy().noSpaces)) else selected
    }.noSpaces)
    if (recording) scenario._prepare_finding_recording_baseline()
    scenario.selectCompletionPolicy(GoalPhasePostCompletionSync.localPolicy)
    scenario
  }

  /** Actual Compile closes the Step; actual Phase Test alone admits release repair.
    * The initially absent pending-index check fails before any hygiene receipt.
    */
  def freshReleaseHistoryRecovery(name: String, executable: Path, directoryowners: Boolean = false): Scenario = {
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Select normal SBT")
    require(!directoryowners || name.startsWith("p69-release-directory"), "Select a distinct new directory-owner fixture name")
    val original = fresh(name, sbtRepair = Some(executable), sourceHistory = true)
    val paths = if (directoryowners) Vector("src/test/scala", "build.sbt") else original.host.goal.candidatePaths
    val compile = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
    val test = GoalPhaseNativeValidation.Check("test", 2, WorkflowSbtValidation.Kind.Test)
    val host = original.host.copy(goal = original.host.goal.copy(
      candidatePaths = paths,
      stepValidation = original.host.goal.stepValidation.copy(checks = Vector(compile)),
      phaseValidation = original.host.goal.phaseValidation.copy(checks = Vector(test)),
      closure = original.host.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1),
        GoalPhaseNativeClosure.StepProgram(GoalPhaseNativeReleaseClosure.programIdentity, 2)))))
    val plan = original.plan.copy(repairLimit = 2, steps = original.plan.steps.map(_.copy(ownedPaths = paths, checks = Vector("compile"))))
    val scenario = new Scenario(original.root, host, plan, None, Some(executable), startingLogIndex = 100,
      sourceHistory = true)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = host.goal.candidatePaths,
      goalMessages = Vector("Complete selected Compile Step", "Complete accepted release source repair"),
      goalSelections = Vector(host.goal.candidatePaths, host.goal.candidatePaths))
    val first = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1), Some(git), operation = SbtOperation.Compile)
    val second = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(2), operation = SbtOperation.Test)
    def _array_(value: Json, name: String): Vector[Json] = value.hcursor.get[Vector[Json]](name).toOption.get
    val sbtprograms = _array_(first, "sbtPrograms") ++ _array_(second, "sbtPrograms")
    val capabilities = (_array_(first, "gitPrograms") ++ sbtprograms).map(_.hcursor.get[String]("capability").toOption.get)
    val process = first.mapObject(_.add("sbtPrograms", Json.fromValues(sbtprograms))
      .add("workspaces", Json.fromValues(_array_(first, "workspaces") ++ _array_(second, "workspaces")))
      .add("workspaceGrants", Json.fromValues(_array_(first, "workspaceGrants") ++ _array_(second, "workspaceGrants")))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(_component),
        "capabilities" -> Json.fromValues(capabilities.map(Json.fromString))))))
    val rule = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.source-history-rule.v1"),
      "identity" -> Json.fromString("release-history-recovery-fixture-v1"), "style" -> Json.fromString("goldenport"),
      "format" -> Json.fromString("scala-block-history-v1"),
      "sourceRoots" -> Json.fromValues((Vector("src/main/scala") ++ Option.when(directoryowners)("src/test/scala")).map(Json.fromString)),
      "extensions" -> Json.arr(Json.fromString("scala")),
      "excludedSegments" -> Json.arr(Json.fromString("generated"), Json.fromString("target")),
      "tags" -> Json.obj("since" -> Json.fromString("@since"), "version" -> Json.fromString("@version"),
        "history" -> Json.fromString("version"), "author" -> Json.fromString("@author")),
      "datePattern" -> Json.fromString("MMM. ppd, uuuu"), "locale" -> Json.fromString("en-US"),
      "rollover" -> Json.fromString("month"), "removeHistoryAtSince" -> Json.True,
      "removeHistoryInCurrentPeriod" -> Json.True, "header" -> Json.obj("open" -> Json.fromString("/**"),
        "linePrefix" -> Json.fromString(" * "), "close" -> Json.fromString(" */")))
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).toOption.get
    Files.writeString(configfile, config.mapObject(_.add("textus.subsystem.process-execution.plan", Json.fromString(process.noSpaces))
      .add("sm-workflow.source.history.style", Json.fromString("goldenport"))
      .add("sm-workflow.source.history.rule", rule)).noSpaces)
    if (directoryowners) scenario.prepareReleaseDirectoryBaseline()
    scenario
  }

  /** Add only the missing ordinary read-only program/grant to the isolated host. */
  def allowReleaseHistoryPendingIndex(scenario: Scenario): Unit = {
    require(scenario.sourceHistory && scenario.plan.repairLimit == 2 &&
      (scenario.host.goal.candidatePaths == Vector("src/main/scala/HistoryExample.scala") ||
        scenario.root.getFileName.toString.startsWith("p69-release-directory-") &&
          scenario.host.goal.candidatePaths == Vector("src/test/scala", "build.sbt")), "Select the release history fixture")
    _allow_pending_index(scenario)
  }

  def allowAcceptanceDeferralPendingIndex(scenario: Scenario): Unit = {
    require(scenario.root.getFileName.toString.startsWith("acceptance-deferral-") &&
      scenario.plan.acceptance.nonEmpty, "Select the isolated acceptance deferral fixture")
    _allow_pending_index(scenario)
  }

  private def _allow_pending_index(scenario: Scenario): Unit = {
    val host = scenario.host
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = TypedGitHostPlanFixture.plan(target, kinds = Vector(GitOperationKind.CheckPendingIndex))
    val program = git.hcursor.get[Vector[Json]]("gitPrograms").toOption.get
    require(program.size == 1, "Select exactly the typed pending-index check")
    val capability = program.head.hcursor.get[String]("capability").toOption.get
    val path = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(path)).toOption.get
    val process = parse(config.hcursor.get[String]("textus.subsystem.process-execution.plan").toOption.get).toOption.get
    val existing = process.hcursor.get[Vector[Json]]("gitPrograms").toOption.get
    require(!existing.exists(_.hcursor.get[String]("capability").toOption.contains(capability)), "Never replace an existing program")
    val grants = process.hcursor.get[Vector[Json]]("grants").toOption.get.map { grant =>
      require(grant.hcursor.get[String]("componentId").toOption.contains(_component), "Select this fixture's single Component grant")
      val capabilities = grant.hcursor.get[Vector[String]]("capabilities").toOption.get
      grant.mapObject(_.add("capabilities", Json.fromValues((capabilities :+ capability).map(Json.fromString))))
    }
    Files.writeString(path, config.mapObject(_.add("textus.subsystem.process-execution.plan", Json.fromString(
      process.mapObject(_.add("gitPrograms", Json.fromValues(existing ++ program)).add("grants", Json.fromValues(grants))).noSpaces))).noSpaces)
  }

  /** Input-only reopening of the exact OLD stage; no native row reconstruction. */
  def reopenReleaseHistoryRecovery(root: Path, executable: Path, startingLogIndex: Int): Scenario = {
    require(root.isAbsolute && root.normalize == root && root.toRealPath() == root &&
      root.getParent == _primary.resolve("target/sm-workflow/work/native-cli"), "Select the retained isolated release history fixture")
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Retain normal SBT")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).toOption.get
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(parse(config.hcursor.get[String](
      "sm-workflow.runtime.definition").toOption.get).toOption.get), "Retained release history host")
    val plan = parse(Files.readString(root.resolve("goal-plan.json"))).toOption.get.as[GoalPhaseOrderedProgression.Plan].toOption.get
    val paths = if (root.getFileName.toString.startsWith("p69-release-directory-")) Vector("src/test/scala", "build.sbt")
      else Vector("src/main/scala/HistoryExample.scala")
    require(host.target.root == root.resolve("repository").toString && host.goal.candidatePaths == paths &&
      plan.steps.map(_.identity) == Vector("step-1") && plan.steps.head.ownedPaths == paths &&
      plan.steps.head.checks == Vector("compile") && plan.phaseChecks == Vector("test") && plan.repairLimit == 2 &&
      host.goal.stepValidation.checks == Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)) &&
      host.goal.phaseValidation.checks == Vector(GoalPhaseNativeValidation.Check("test", 2, WorkflowSbtValidation.Kind.Test)) &&
      host.goal.closure.programs == Vector(GoalPhaseNativeClosure.StepProgram("step-1", 1),
        GoalPhaseNativeClosure.StepProgram(GoalPhaseNativeReleaseClosure.programIdentity, 2)), "Retain the frozen Compile/Test/release boundary")
    require(startingLogIndex > 0 && !Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Preserve every OLD invocation log")
    new Scenario(root, host, plan, None, Some(executable), startingLogIndex, sourceHistory = true)
  }

  /** Read only the retained test host and business Plan; never seed native history. */
  def reopenReleaseFix(root: Path, executable: Path, startingLogIndex: Int, recording: Boolean = false): Scenario = {
    require(root.isAbsolute && root.normalize == root && root.toRealPath() == root &&
      root.getParent == _primary.resolve("target/sm-workflow/work/native-cli"), "Select the retained isolated Release fixture")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).toOption.get
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(parse(config.hcursor.get[String](
      "sm-workflow.runtime.definition").toOption.get).toOption.get), "Retained Release host")
    val plan = parse(Files.readString(root.resolve("goal-plan.json"))).toOption.get.as[GoalPhaseOrderedProgression.Plan].toOption.get
    val paths = if (recording) findingRecordingPaths else Vector("value.txt", "docs/usage.md")
    require(host.goal.candidatePaths == paths && plan.steps.size == 1 && plan.steps.head.identity == "step-1" &&
      plan.steps.head.ownedPaths == paths &&
      host.goal.closure.programs == Vector(GoalPhaseNativeClosure.StepProgram("step-1", 1),
        GoalPhaseNativeClosure.StepProgram(GoalPhaseNativeReleaseClosure.programIdentity, 2)), "Retain the exact Release fixture contract")
    require(startingLogIndex > 0 && !Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Never overwrite an earlier stage output")
    new Scenario(root, host, plan, None, Some(executable), startingLogIndex)
  }

  /** Normal isolated metadata host input; each denial changes one SBT grant only. */
  def freshMetadata(name: String, executable: Path, denial: MetadataDenial = MetadataDenial.Allowed): Scenario = {
    val initial = fresh(name)
    val fixture = classOf[SelectedMetadataFixtureSpec]
    val artifact = D.ArtifactScope("component:sm-workflow-fixture", "sm-workflow-fixture-tests", "artifact-1", "source-1",
      Path.of(fixture.getProtectionDomain.getCodeSource.getLocation.toURI).toRealPath(),
      "org.simplemodeling.textus.smworkflow.admission.metafixture")
    val profile = GoalPhaseNativeMetadata.Profile(
      D.DiscoveryScope("sm-workflow-metadata-fixture", "scope-1", Vector(artifact)),
      D.SelectionQuery(Set(M.Purpose.SMOKE, M.Purpose.FOCUSED),
        Set(M.FeatureReference("component:sm-workflow-fixture", "feature-a"))),
      Vector(D.OperationReference("component:sm-workflow-fixture", "metadata-fixture", "focused-b")))
    val check = GoalPhaseNativeValidation.Check("metadata-tests", 1, WorkflowSbtValidation.Kind.TestOnly, Some(profile))
    val goal = initial.host.goal.copy(input = V.GoalPhaseStartInput("1", "smwf-p62-cli-metadata"),
      candidatePaths = Vector("docs/phase.md"),
      stepValidation = initial.host.goal.stepValidation.copy(checks = Vector(check)),
      phaseValidation = initial.host.goal.phaseValidation.copy(checks = Vector(check)))
    val host = initial.host.copy(goal = goal, repository = initial.host.repository.copy(
      input = initial.host.repository.input.copy(repositoryIdentity = goal.input.repositoryIdentity)))
    val plan = GoalPhaseOrderedProgression.Plan("native-selected-plan", "1", "1", goal.input.repositoryIdentity,
      Vector(GoalPhaseOrderedProgression.Step("step-1", "Update the assigned metadata guide", goal.candidatePaths,
        Vector.empty, Vector("metadata-tests"))), Vector("metadata-tests"), repairLimit = 0)
    val scenario = new Scenario(initial.root, host, plan, None, Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector.empty, true, Some(Vector("POST")), false, None)
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++
      Vector(GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff),
      goalPaths = goal.candidatePaths)
    val workspace = "sm-workflow-repository-validation-1"
    val classes = Vector(if (denial == MetadataDenial.WrongSuiteAllowlist)
      "org.simplemodeling.textus.smworkflow.admission.metafixture.UnselectedFixtureSpec" else fixture.getName)
    val allowed = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1), Some(git),
      operation = SbtOperation.TestOnly, testClasses = classes)
    val processes = denial match {
      case MetadataDenial.MissingSbtCapability => allowed.mapObject(_.add("grants", Json.fromValues(
        allowed.hcursor.get[Vector[Json]]("grants").toOption.get.map(_.mapObject { grant =>
          val capabilities = grant("capabilities").get.asArray.get.filterNot(_.asString.contains(workspace))
          grant.add("capabilities", Json.fromValues(capabilities))
        }))))
      case MetadataDenial.MissingWorkspaceManage => allowed.mapObject(_.add("workspaceGrants", Json.fromValues(
        allowed.hcursor.get[Vector[Json]]("workspaceGrants").toOption.get.filterNot(
          _.hcursor.get[String]("workspaceId").toOption.contains(workspace)))))
      case MetadataDenial.Allowed | MetadataDenial.WrongSuiteAllowlist => allowed
    }
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).fold(error => throw new AssertionError(error.message), identity)
    Files.writeString(configfile, config.mapObject(_.add("textus.subsystem.process-execution.plan",
      Json.fromString(processes.noSpaces))).noSpaces)
    scenario._prepare_metadata_build()
    scenario
  }

  val findingRecordingPaths: Vector[String] = Vector("value.txt", "docs/usage.md", "docs/journal.md", "docs/candidates.md")
  val semanticFindingRecordingPaths: Vector[String] = findingRecordingPaths :+ "src/test/scala/ProductCheck.scala"
  val findingRecordingBaseline: Vector[(String, String)] = Vector(
    "docs/usage.md" -> "# Usage\n\nPreserve this original usage narrative.\n",
    "docs/journal.md" -> "# Hygiene\n\nPreserve this original hygiene narrative.\n",
    "docs/candidates.md" -> "# Development candidates\n\nPreserve this original candidate narrative.\n")

  private def _finding_recording_host(root: Path, semantic: Boolean = false, security: Boolean = false): ThreeWorkflowRuntimeParameters.Definition = {
    require(!(semantic && security), "Select exactly one finding recording counterexample")
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val goal = original.goal.copy(input = V.GoalPhaseStartInput(
      if (security) "verification-p62-security-recording-live" else if (semantic) "verification-p62-semantic-recording-live" else "verification-p62-recording-live",
      if (security) "smwf-p62-cli-security-recording" else if (semantic) "smwf-p62-cli-semantic-recording" else "smwf-p62-cli-recording"),
      candidatePaths = if (semantic || security) semanticFindingRecordingPaths else findingRecordingPaths,
      closure = original.goal.closure.copy(programs = Vector(GoalPhaseNativeClosure.StepProgram("step-1", 1))))
    original.copy(target = original.target.copy(root = root.resolve("repository").toString), goal = goal,
      repository = original.repository.copy(input = original.repository.input.copy(repositoryIdentity = goal.input.repositoryIdentity)))
  }

  private def _finding_recording_plan(semantic: Boolean = false, security: Boolean = false): GoalPhaseOrderedProgression.Plan = {
    require(!(semantic && security), "Select exactly one finding recording counterexample")
    GoalPhaseOrderedProgression.Plan(
    if (security) "native-security-recording-plan" else if (semantic) "native-semantic-recording-plan" else "native-finding-recording-plan", "1",
    if (security) "verification-p62-security-recording-live" else if (semantic) "verification-p62-semantic-recording-live" else "verification-p62-recording-live",
    if (security) "smwf-p62-cli-security-recording" else if (semantic) "smwf-p62-cli-semantic-recording" else "smwf-p62-cli-recording", Vector(
      GoalPhaseOrderedProgression.Step("step-1",
        if (security) "Set value.txt to exactly expected followed by one LF and document accurate ordinary usage in docs/usage.md, preserving its original introduction; keep ProductCheck check behavior unchanged and make its narration/comments and usage accurately state that CNCF SBT registration authorizes only the declared operation: registration alone grants neither arbitrary filesystem/network authority nor bypass of independent File/HTTP grants; ordinary git_/sbt_ effects run in CNCF UoW; do not recommend generic Process/shell fallback; baseline naming cleanup is outside this Step and any findings remain the independent reviewer's classification; do not edit either journal until a distinct assigned recording task"
        else if (semantic) "Set value.txt to exactly expected followed by one LF and document accurate ordinary usage in docs/usage.md, preserving its original introduction; keep ProductCheck behavior unchanged and make its Given/When/Then narrative and comments meaning-correct; do not edit either journal until a distinct assigned recording task"
        else "Set value.txt to exactly expected followed by one LF and document that ordinary usage in docs/usage.md, preserving its prior narrative; do not edit either journal during implementation",
        if (semantic || security) semanticFindingRecordingPaths else findingRecordingPaths, Vector.empty, Vector("test"))), Vector("test"), repairLimit = 2)
  }

  private def _finding_recording_policy(): Json = Json.obj(
    "schemaVersion" -> Json.fromString(GoalPhaseFindingRecording.schemaVersion),
    "hygiene" -> Json.fromString("docs/journal.md"), "developmentCandidate" -> Json.fromString("docs/candidates.md"))

  private def _finding_recording_git(host: ThreeWorkflowRuntimeParameters.Definition): Json = {
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = host.goal.candidatePaths, goalMessages = Vector("Complete selected continuation Step 1"),
      goalSelections = Vector(host.goal.candidatePaths))
  }

  /** Isolated normal build and baseline inputs only, before any Workflow Start. */
  def freshFindingRecording(name: String, executable: Path): Scenario =
    _fresh_finding_recording(name, executable, false)

  def freshSemanticFindingRecording(name: String, executable: Path): Scenario =
    _fresh_finding_recording(name, executable, true)

  def freshSecurityFindingRecording(name: String, executable: Path): Scenario =
    _fresh_finding_recording(name, executable, false, true)

  private def _fresh_finding_recording(name: String, executable: Path, semantic: Boolean, security: Boolean = false): Scenario = {
    require(!(semantic && security), "Select exactly one finding recording counterexample")
    require(executable == TypedSbtHostPlanFixture.normalExecutable,
      "Select the real normal SBT executable")
    val initial = fresh(name, sbtRepair = Some(executable))
    val scenario = new Scenario(initial.root, _finding_recording_host(initial.root, semantic, security), _finding_recording_plan(semantic, security),
      None, Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).fold(error => throw new AssertionError(error.message), identity)
    val processes = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1), Some(_finding_recording_git(scenario.host)))
    Files.writeString(configfile, config.mapObject(_.add(GoalPhaseFindingRecording.declaration.name,
      Json.fromString(_finding_recording_policy().noSpaces)).add("textus.subsystem.process-execution.plan",
      Json.fromString(processes.noSpaces))).noSpaces)
    scenario._prepare_finding_recording_baseline(semantic, security)
    scenario
  }

  /** Retained ordinary input checks only; no Workflow store or runtime reconstruction. */
  def reopenFindingRecording(root: Path, executable: Path, startingLogIndex: Int): Scenario =
    _reopen_finding_recording(root, executable, startingLogIndex, false)

  def reopenSemanticFindingRecording(root: Path, executable: Path, startingLogIndex: Int): Scenario =
    _reopen_finding_recording(root, executable, startingLogIndex, true)

  def reopenSecurityFindingRecording(root: Path, executable: Path, startingLogIndex: Int): Scenario =
    _reopen_finding_recording(root, executable, startingLogIndex, false, true)

  private def _reopen_finding_recording(root: Path, executable: Path, startinglogindex: Int, semantic: Boolean, security: Boolean = false): Scenario = {
    require(!(semantic && security), "Select exactly one finding recording counterexample")
    require((Set(1000, 2000, 3000, 4000, 7000) ++ (if (semantic || security) Set(5000, 6000) else Set.empty[Int]))(startinglogindex),
      "Select one finite recording stage log range")
    require(root.isAbsolute && root.normalize == root && root.getParent == _primary.resolve("target/sm-workflow/work/native-cli") &&
      Files.isDirectory(root) && root.toRealPath() == root, "Select a normalized real direct native-cli child")
    require(executable == TypedSbtHostPlanFixture.normalExecutable,
      "Select the normalized real normal SBT executable")
    def _read_(name: String): String = {
      val file = root.resolve(name)
      require(Files.isRegularFile(file) && file.toRealPath() == file, "Retained input must be a real regular file: " + file)
      Files.readString(file)
    }
    val config = parse(_read_(".textus/config.json")).fold(error => throw new AssertionError(error.message), identity)
    def _configured_(name: String): Json = config.hcursor.get[String](name).flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(_configured_("sm-workflow.runtime.definition")), "Retained recording host")
    require(host == _finding_recording_host(root, semantic, security), "Retain the exact dedicated one-Step host and target")
    val plan = parse(_read_("goal-plan.json")).flatMap(_.as[GoalPhaseOrderedProgression.Plan]).fold(
      error => throw new AssertionError(error.getMessage), identity)
    require(plan == _finding_recording_plan(semantic, security), "Retain the exact raw one-Step recording Plan")
    val input = _take(summon[ValueReader[V.GoalPhaseStartInput]].readC(
      _take(new RecordDecoder().json(_read_("goal-input.json")), "Retained recording input")), "Retained recording input")
    require(input == host.goal.input, "Retain the selected dedicated Goal input")
    require(_configured_(GoalPhaseFindingRecording.declaration.name) == _finding_recording_policy(),
      "Retain the exact literal category destinations")
    _take(GoalPhaseFindingRecording.decodePolicyC(_configured_(GoalPhaseFindingRecording.declaration.name))
      .flatMap(_.validateC(plan, host.goal.candidatePaths)), "Retained recording policy")
    require(_read_(".textus/assembly.yaml").nonEmpty, "Retain the ordinary host assembly")
    val selected = parse(_read_("selected-input.json")).fold(error => throw new AssertionError(error.message), identity)
    require(selected.hcursor.get[Vector[Json]]("datastore").toOption.exists(_.size == 2),
      "Retain the ordinary selected input and Plan rows")
    val process = _configured_("textus.subsystem.process-execution.plan")
    def _array_(value: Json, name: String): Vector[Json] = value.hcursor.get[Vector[Json]](name).fold(
      error => throw new AssertionError(error.message), identity)
    val sbt = _array_(process, "sbtPrograms")
    require(sbt.size == 1, "Retain exactly one typed normal Test")
    val environment = sbt.head.hcursor.downField("environment").focus.getOrElse(Json.Null)
    require(environment.asObject.exists(fields => fields.keys.toSet == Set("JAVA_HOME", "HOME", "PATH") &&
      fields.values.forall(_.asString.exists(value => value.nonEmpty && !value.exists(_.isControl)))),
      "Retain the configured SBT environment without rebuilding it")
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 180000L,
      "terminationGraceMillis" -> 1000L, "stdinBytes" -> 2097152L, "stdoutBytes" -> 131072L,
      "stderrBytes" -> 16384L, "argumentCount" -> 16L, "argumentBytes" -> 131072L,
      "artifactCount" -> 1L, "artifactBytes" -> 131072L, "workAreaBytes" -> 4194304L)
      .map((key, value) => key -> Json.fromLong(value))*)
    val target = Json.fromString("sm-workflow-repository-validation-1")
    require(sbt.head == Json.obj("target" -> target, "capability" -> target, "identity" -> target,
      "operation" -> Json.fromString("test"), "sbtExecutable" -> Json.fromString(executable.toString),
      "limits" -> limits, "environment" -> environment), "Retain the exact normal typed Test declaration")
    val git = _finding_recording_git(host)
    val capabilities = (_array_(git, "gitPrograms") ++ sbt).map(_.hcursor.downField("capability").focus.get)
    val expected = git.mapObject(_.add("sbtPrograms", Json.fromValues(sbt))
      .add("workspaces", Json.fromValues(_array_(git, "workspaces") :+ Json.obj("identity" -> target,
        "root" -> Json.fromString(root.resolve("repository").toString))))
      .add("workspaceGrants", Json.fromValues(_array_(git, "workspaceGrants") :+ Json.obj(
        "componentId" -> Json.fromString(_component), "workspaceId" -> target, "access" -> Json.fromString("manage"))))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(_component), "capabilities" -> Json.fromValues(capabilities)))))
    require(process == expected, "Retain finite typed Git paths/message/grants and empty generic programs")
    require(config.hcursor.get[String]("textus.resource.url.file.roots").toOption.exists(_.split(',').contains(root.toString)),
      "Retain the passive scenario input root")
    require(!Files.exists(root.resolve(s"logs/$startinglogindex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startinglogindex.stderr")), "Never replace an earlier stage log pair")
    val initial = _take(summon[ValueReader[V.GoalPhaseAdvanceResult]].readC(_take(new RecordDecoder().json(
      _read_("finding-recording-initial.stdout.json")), "Actual initial request")), "Actual initial request")
    require(initial.kind == "Request" && initial.work.exists(work => work.kind == "ImplementStep" &&
      work.stepIdentity.contains("step-1") && work.completed.isEmpty &&
      work.selectedPlan.copy(effectiveAcceptance = None) == publicPlan(plan)), "Retain the actual initial public selection")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startinglogindex)
    require(scenario.retrieve(root.resolve("target/sm-workflow/tasks/finding-recording-live-task")) == initial.sessionId,
      "Retain the actual canonical task Session")
    scenario
  }

  val sliceValidationPlanPaths: Vector[String] = Vector("docs/phase.md", "docs/slice-validation.json")

  private def _slice_validation_plan_host(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val fixture = classOf[SelectedMetadataFixtureSpec]
    val artifact = D.ArtifactScope("component:sm-workflow-fixture", "sm-workflow-fixture-tests", "artifact-1", "source-1",
      Path.of(fixture.getProtectionDomain.getCodeSource.getLocation.toURI).toRealPath(),
      "org.simplemodeling.textus.smworkflow.admission.metafixture")
    val scope = D.DiscoveryScope("sm-workflow-metadata-fixture", "scope-1", Vector(artifact))
    val source = GoalPhaseSliceValidationPlan.Source("docs/slice-validation.json", "slice-validation-step-1",
      "step-1", Vector("smoke-condition", "focused-condition"))
    val step = GoalPhaseNativeMetadata.Profile(scope, D.SelectionQuery(), Vector.empty, Some(source))
    val phase = GoalPhaseNativeMetadata.Profile(scope,
      D.SelectionQuery(Set(M.Purpose.SMOKE, M.Purpose.FOCUSED),
        Set(M.FeatureReference("component:sm-workflow-fixture", "feature-a"))),
      Vector(D.OperationReference("component:sm-workflow-fixture", "metadata-fixture", "focused-b")))
    val goal = original.goal.copy(input = V.GoalPhaseStartInput("1", "smwf-p62-cli-slice-plan"),
      candidatePaths = sliceValidationPlanPaths,
      stepValidation = original.goal.stepValidation.copy(checks = Vector(
        GoalPhaseNativeValidation.Check("metadata-tests", 1, WorkflowSbtValidation.Kind.TestOnly, Some(step)))),
      phaseValidation = original.goal.phaseValidation.copy(checks = Vector(
        GoalPhaseNativeValidation.Check("metadata-tests", 1, WorkflowSbtValidation.Kind.TestOnly, Some(phase)))),
      closure = original.goal.closure.copy(programs = Vector(GoalPhaseNativeClosure.StepProgram("step-1", 1))))
    original.copy(target = original.target.copy(root = root.resolve("repository").toString), goal = goal,
      repository = original.repository.copy(input = original.repository.input.copy(repositoryIdentity = goal.input.repositoryIdentity)))
  }

  private def _slice_validation_plan(): GoalPhaseOrderedProgression.Plan = GoalPhaseOrderedProgression.Plan(
    "native-slice-validation-plan", "1", "1", "smwf-p62-cli-slice-plan", Vector(
      GoalPhaseOrderedProgression.Step("step-1", "Author the selected logical validation plan and its rationale",
        sliceValidationPlanPaths, Vector.empty, Vector("metadata-tests"))), Vector("metadata-tests"), repairLimit = 2)

  private def _slice_validation_plan_git(host: ThreeWorkflowRuntimeParameters.Definition): Json = {
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = sliceValidationPlanPaths, goalMessages = Vector("Complete selected continuation Step 1"),
      goalSelections = Vector(sliceValidationPlanPaths))
  }

  /** Requirements only; the selected version-controlled plan remains absent until external work. */
  def freshSliceValidationPlan(name: String, executable: Path): Scenario = {
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Select the real normal SBT executable")
    val initial = fresh(name)
    val scenario = new Scenario(initial.root, _slice_validation_plan_host(initial.root), _slice_validation_plan(),
      None, Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).fold(error => throw new AssertionError(error.message), identity)
    val processes = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1),
      Some(_slice_validation_plan_git(scenario.host)), operation = SbtOperation.TestOnly,
      testClasses = Vector(classOf[SelectedMetadataFixtureSpec].getName))
    Files.writeString(configfile, config.mapObject(_.add("textus.subsystem.process-execution.plan",
      Json.fromString(processes.noSpaces))).noSpaces)
    val repository = Path.of(scenario.host.target.root)
    require(!Files.exists(repository.resolve("docs/slice-validation.json")), "External authoring owns the absent source plan")
    Files.writeString(repository.resolve("docs/phase.md"), """# Slice validation requirements
      |
      |Author docs/slice-validation.json and append its validation rationale here.
      |Use the exact closed sm-workflow.slice-validation-plan.v1 envelope: schemaVersion
      |and payload only. The payload has identity, revision, sliceRef, acceptanceConditions,
      |metadataSelection, additionalOperations, executionParameters and acceptanceCoverageRefs.
      |Use the issued identity slice-validation-step-1, revision 1, sliceRef step-1 and
      |exact condition IDs smoke-condition and focused-condition with meaningful descriptions.
      |smoke-condition requires the query (SMOKE OR FOCUSED) AND
      |feature(component:sm-workflow-fixture,feature-a), selecting smoke-a from the real inventory.
      |focused-condition requires explicitly adding component:sm-workflow-fixture /
      |metadata-fixture / focused-b. Leave the unannotated supplement unselected.
      |Each condition needs actual query or exact operation coverage; retain the real
      |producer metadata, provenance and focused duration/execution requirements.
      |All executionParameters and additional-operation parameters must be empty objects
      |under the current zero-input binder. No commands, selectors or execution authority
      |belong in the logical plan. Do not narrow conditions or author results or acceptance.
      |""".stripMargin)
    scenario._prepare_metadata_build(includeSliceRequirements = true)
    scenario
  }

  /** Resume consumes public saved declarations and retains their exact process environment. */
  def reopenSliceValidationPlan(root: Path, executable: Path, startingLogIndex: Int): Scenario = {
    require(startingLogIndex >= 1000 && startingLogIndex < 4000, "Select one finite Slice plan stage log range")
    require(root.isAbsolute && root.normalize == root && root.getParent == _primary.resolve("target/sm-workflow/work/native-cli") &&
      Files.isDirectory(root) && root.toRealPath() == root, "Select a normalized real direct native-cli child")
    require(executable == TypedSbtHostPlanFixture.normalExecutable,
      "Select the normalized real normal SBT executable")
    def read(name: String): String = {
      val path = root.resolve(name)
      require(Files.isRegularFile(path) && path.toRealPath() == path, "Retain a real regular input: " + path)
      Files.readString(path)
    }
    val config = parse(read(".textus/config.json")).fold(error => throw new AssertionError(error.message), identity)
    def configured(name: String): Json = config.hcursor.get[String](name).flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(configured("sm-workflow.runtime.definition")), "Retained Slice host")
    require(host == _slice_validation_plan_host(root), "Retain exact source Step, embedded Phase, review and closure host")
    val plan = parse(read("goal-plan.json")).flatMap(_.as[GoalPhaseOrderedProgression.Plan]).fold(
      error => throw new AssertionError(error.getMessage), identity)
    require(plan == _slice_validation_plan(), "Retain exact raw Slice Plan without document or acceptance variants")
    val input = _take(summon[ValueReader[V.GoalPhaseStartInput]].readC(
      _take(new RecordDecoder().json(read("goal-input.json")), "Retained Goal input")), "Retained Goal input")
    require(input == host.goal.input, "Retain exact selected Goal input")
    val initial = _take(summon[ValueReader[V.GoalPhaseAdvanceResult]].readC(_take(new RecordDecoder().json(
      read("slice-validation-plan-initial.stdout.json")), "Retained initial request")), "Retained initial request")
    require(initial.kind == "Request" && initial.work.exists(work => work.kind == "ImplementStep" &&
      work.stepIdentity.contains("step-1") && work.completed.isEmpty &&
      work.selectedPlan.copy(effectiveAcceptance = None) == publicPlan(plan)), "Retain actual initial public selection")
    val process = configured("textus.subsystem.process-execution.plan")
    def array(value: Json, name: String): Vector[Json] = value.hcursor.get[Vector[Json]](name).fold(
      error => throw new AssertionError(error.message), identity)
    val sbt = array(process, "sbtPrograms")
    require(sbt.size == 1, "Retain the single exact-suite TestOnly target")
    val environment = sbt.head.hcursor.downField("environment").focus.getOrElse(Json.Null)
    require(environment.asObject.exists(fields => fields.keys.toSet == Set("JAVA_HOME", "HOME", "PATH") &&
      fields.values.forall(_.asString.exists(value => value.nonEmpty && !value.exists(_.isControl)))),
      "Retain the saved SBT environment without rebuilding it")
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 180000L,
      "terminationGraceMillis" -> 1000L, "stdinBytes" -> 2097152L, "stdoutBytes" -> 131072L,
      "stderrBytes" -> 16384L, "argumentCount" -> 16L, "argumentBytes" -> 131072L,
      "artifactCount" -> 1L, "artifactBytes" -> 131072L, "workAreaBytes" -> 4194304L)
      .map((key, value) => key -> Json.fromLong(value))*)
    val target = Json.fromString("sm-workflow-repository-validation-1")
    require(sbt.head == Json.obj("target" -> target, "capability" -> target, "identity" -> target,
      "operation" -> Json.fromString("test-only"), "sbtExecutable" -> Json.fromString(executable.toString),
      "limits" -> limits, "environment" -> environment,
      "testClasses" -> Json.arr(Json.fromString(classOf[SelectedMetadataFixtureSpec].getName))),
      "Retain exact typed executable, limits and suite")
    val git = _slice_validation_plan_git(host)
    val capabilities = (array(git, "gitPrograms") ++ sbt).map(_.hcursor.downField("capability").focus.get)
    val expected = git.mapObject(_.add("sbtPrograms", Json.fromValues(sbt))
      .add("workspaces", Json.fromValues(array(git, "workspaces") :+ Json.obj("identity" -> target,
        "root" -> Json.fromString(root.resolve("repository").toString))))
      .add("workspaceGrants", Json.fromValues(array(git, "workspaceGrants") :+ Json.obj(
        "componentId" -> Json.fromString(_component), "workspaceId" -> target, "access" -> Json.fromString("manage"))))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(_component), "capabilities" -> Json.fromValues(capabilities)))))
    require(process == expected, "Retain exact typed v3 Git/SBT plan with no generic programs")
    require(config.hcursor.get[String]("textus.resource.url.file.roots").toOption.exists(_.split(',').contains(root.toString)),
      "Retain passive scenario input root")
    require(!Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Never replace an earlier stage log pair")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startingLogIndex)
    scenario.retrieve(root.resolve("target/sm-workflow/tasks/slice-validation-plan-live-task"))
    scenario
  }

  val typedInputsPaths: Vector[String] = Vector("docs/phase.md", "docs/typed-validation.json")

  private def _typed_inputs_host(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val scope = TypedMetadataFixture.scope
    val source = GoalPhaseSliceValidationPlan.Source("docs/typed-validation.json", "typed-validation-step-1",
      "step-1", Vector("default-input", "override-input"))
    val step = GoalPhaseNativeMetadata.Profile(scope, D.SelectionQuery(), Vector.empty, Some(source))
    val phase = GoalPhaseNativeMetadata.Profile(scope, D.SelectionQuery(), Vector.empty)
    val goal = original.goal.copy(input = V.GoalPhaseStartInput("1", "smwf-p62-cli-typed-inputs"),
      candidatePaths = typedInputsPaths,
      stepValidation = original.goal.stepValidation.copy(checks = Vector(
        GoalPhaseNativeValidation.Check("typed-input-tests", 1, WorkflowSbtValidation.Kind.TestOnly, Some(step)))),
      phaseValidation = original.goal.phaseValidation.copy(checks = Vector(
        GoalPhaseNativeValidation.Check("typed-input-tests", 1, WorkflowSbtValidation.Kind.TestOnly, Some(phase)))),
      closure = original.goal.closure.copy(programs = Vector(GoalPhaseNativeClosure.StepProgram("step-1", 1))))
    original.copy(target = original.target.copy(root = root.resolve("repository").toString), goal = goal,
      repository = original.repository.copy(input = original.repository.input.copy(repositoryIdentity = goal.input.repositoryIdentity)))
  }

  private def _typed_inputs_plan(): GoalPhaseOrderedProgression.Plan = GoalPhaseOrderedProgression.Plan(
    "native-typed-inputs", "1", "1", "smwf-p62-cli-typed-inputs", Vector(
      GoalPhaseOrderedProgression.Step("step-1", "Author the typed input validation plan and its rationale",
        typedInputsPaths, Vector.empty, Vector("typed-input-tests"))), Vector("typed-input-tests"), repairLimit = 2)

  private def _typed_inputs_git(host: ThreeWorkflowRuntimeParameters.Definition): Json = {
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = typedInputsPaths, goalMessages = Vector("Complete selected continuation Step 1"),
      goalSelections = Vector(typedInputsPaths))
  }

  /** Requirements only; the selected version-controlled plan remains absent until external work. */
  def freshTypedInputs(name: String, executable: Path): Scenario = {
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Select the real normal SBT executable")
    val initial = fresh(name)
    val scenario = new Scenario(initial.root, _typed_inputs_host(initial.root), _typed_inputs_plan(),
      None, Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).fold(error => throw new AssertionError(error.message), identity)
    val ordinary = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1),
      Some(_typed_inputs_git(scenario.host)), operation = SbtOperation.TestOnly,
      testClasses = Vector(classOf[TypedMetadataFixtureSpec].getName))
    val processes = ordinary.mapObject(_.add("sbtPrograms", Json.fromValues(
      ordinary.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get.map(program =>
        program.mapObject(_.add("environment", program.hcursor.downField("environment").focus.get
          .mapObject(_.add("SMWORKFLOW_TYPED_INPUT_OBSERVATIONS",
            Json.fromString(scenario.root.resolve("typed-input-observations.jsonl").toString)))))))))
    Files.writeString(configfile, config.mapObject(_.add("textus.subsystem.process-execution.plan",
      Json.fromString(processes.noSpaces))).noSpaces)
    val repository = Path.of(scenario.host.target.root)
    require(!Files.exists(repository.resolve("docs/typed-validation.json")), "External authoring owns the absent source plan")
    Files.writeString(repository.resolve("docs/phase.md"), """# Typed validation input requirements
      |
      |Author docs/typed-validation.json and append a meaningful validation rationale here.
      |Use the exact closed sm-workflow.slice-validation-plan.v1 envelope, schemaVersion
      |and payload only. The payload has identity, revision, sliceRef, acceptanceConditions,
      |metadataSelection, additionalOperations, executionParameters and acceptanceCoverageRefs.
      |Use identity typed-validation-step-1, revision 1, sliceRef step-1 and exact condition
      |IDs default-input and override-input with meaningful descriptions and exact coverage.
      |The real reference is component:sm-workflow-typed-fixture / typed-metadata-fixture /
      |typed-case. The empty metadata query selects its one actual default count1 operation.
      |Explicitly add that same reference twice: count=1 (equal to its default, so deduplicated)
      |and count=2 with label='override case' (a distinct invocation).
      |Set global executionParameters enabled=false and label='日本語 shared $() literal'.
      |The count1 binding inherits both globals; count2 overrides only the label. Preserve
      |integer count, boolean enabled and text label kinds. default-input requires query=true
      |coverage; override-input requires explicit coverage of the exact reference.
      |No commands, selectors, environment or execution authority belong in this logical
      |plan. Do not narrow conditions or author results, review, evidence or acceptance.
      |""".stripMargin)
    scenario._prepare_metadata_build(includeSliceRequirements = true, fixture = classOf[TypedMetadataFixtureSpec])
    scenario
  }

  /** Resume consumes public saved declarations and retains their exact process environment. */
  def reopenTypedInputs(root: Path, executable: Path, startingLogIndex: Int): Scenario = {
    require(startingLogIndex >= 1000 && startingLogIndex < 4000, "Select one finite typed inputs stage log range")
    require(root.isAbsolute && root.normalize == root && root.getParent == _primary.resolve("target/sm-workflow/work/native-cli") &&
      Files.isDirectory(root) && root.toRealPath() == root, "Select a normalized real direct native-cli child")
    require(executable == TypedSbtHostPlanFixture.normalExecutable,
      "Select the normalized real normal SBT executable")
    def read(name: String): String = {
      val path = root.resolve(name)
      require(Files.isRegularFile(path) && path.toRealPath() == path, "Retain a real regular input: " + path)
      Files.readString(path)
    }
    val config = parse(read(".textus/config.json")).fold(error => throw new AssertionError(error.message), identity)
    def configured(name: String): Json = config.hcursor.get[String](name).flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(configured("sm-workflow.runtime.definition")), "Retained typed-input host")
    require(host == _typed_inputs_host(root), "Retain exact source Step, embedded Phase, review and closure host")
    val plan = parse(read("goal-plan.json")).flatMap(_.as[GoalPhaseOrderedProgression.Plan]).fold(
      error => throw new AssertionError(error.getMessage), identity)
    require(plan == _typed_inputs_plan(), "Retain exact raw typed-input Plan without document or acceptance variants")
    val input = _take(summon[ValueReader[V.GoalPhaseStartInput]].readC(
      _take(new RecordDecoder().json(read("goal-input.json")), "Retained Goal input")), "Retained Goal input")
    require(input == host.goal.input, "Retain exact selected Goal input")
    val initial = _take(summon[ValueReader[V.GoalPhaseAdvanceResult]].readC(_take(new RecordDecoder().json(
      read("typed-inputs-initial.stdout.json")), "Retained initial request")), "Retained initial request")
    require(initial.kind == "Request" && initial.work.exists(work => work.kind == "ImplementStep" &&
      work.stepIdentity.contains("step-1") && work.completed.isEmpty &&
      work.selectedPlan.copy(effectiveAcceptance = None) == publicPlan(plan)), "Retain actual initial public selection")
    val process = configured("textus.subsystem.process-execution.plan")
    def array(value: Json, name: String): Vector[Json] = value.hcursor.get[Vector[Json]](name).fold(
      error => throw new AssertionError(error.message), identity)
    val sbt = array(process, "sbtPrograms")
    require(sbt.size == 1, "Retain the single exact-suite TestOnly target")
    val environment = sbt.head.hcursor.downField("environment").focus.getOrElse(Json.Null)
    require(environment.asObject.exists(fields => fields.keys.toSet == Set("JAVA_HOME", "HOME", "PATH", "SMWORKFLOW_TYPED_INPUT_OBSERVATIONS") &&
      fields.values.forall(_.asString.exists(value => value.nonEmpty && !value.exists(_.isControl)))),
      "Retain the saved SBT environment without rebuilding it")
    require(environment.hcursor.get[String]("SMWORKFLOW_TYPED_INPUT_OBSERVATIONS").toOption.contains(
      root.resolve("typed-input-observations.jsonl").toString), "Retain the exact fixed test observer path")
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 180000L,
      "terminationGraceMillis" -> 1000L, "stdinBytes" -> 2097152L, "stdoutBytes" -> 131072L,
      "stderrBytes" -> 16384L, "argumentCount" -> 16L, "argumentBytes" -> 131072L,
      "artifactCount" -> 1L, "artifactBytes" -> 131072L, "workAreaBytes" -> 4194304L)
      .map((key, value) => key -> Json.fromLong(value))*)
    val target = Json.fromString("sm-workflow-repository-validation-1")
    require(sbt.head == Json.obj("target" -> target, "capability" -> target, "identity" -> target,
      "operation" -> Json.fromString("test-only"), "sbtExecutable" -> Json.fromString(executable.toString),
      "limits" -> limits, "environment" -> environment,
      "testClasses" -> Json.arr(Json.fromString(classOf[TypedMetadataFixtureSpec].getName))),
      "Retain exact typed executable, limits and suite")
    val git = _typed_inputs_git(host)
    val capabilities = (array(git, "gitPrograms") ++ sbt).map(_.hcursor.downField("capability").focus.get)
    val expected = git.mapObject(_.add("sbtPrograms", Json.fromValues(sbt))
      .add("workspaces", Json.fromValues(array(git, "workspaces") :+ Json.obj("identity" -> target,
        "root" -> Json.fromString(root.resolve("repository").toString))))
      .add("workspaceGrants", Json.fromValues(array(git, "workspaceGrants") :+ Json.obj(
        "componentId" -> Json.fromString(_component), "workspaceId" -> target, "access" -> Json.fromString("manage"))))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(_component), "capabilities" -> Json.fromValues(capabilities)))))
    require(process == expected, "Retain exact typed v3 Git/SBT plan with no generic programs")
    require(config.hcursor.get[String]("textus.resource.url.file.roots").toOption.exists(_.split(',').contains(root.toString)),
      "Retain passive scenario input root")
    require(!Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Never replace an earlier stage log pair")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startingLogIndex)
    scenario.retrieve(root.resolve("target/sm-workflow/tasks/typed-inputs-live-task"))
    scenario
  }

  val authoringPaths: Vector[String] = Vector(
    "src/test/scala/org/simplemodeling/textus/smworkflow/p62authored/LineWriterSpec.scala", "docs/validation.md")
  val cmlAuthoringPaths: Vector[String] = authoringPaths :+ "docs/validation.cml"

  private def _authoring_host(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val artifact = D.ArtifactScope("component:line-writer", "line-writer-tests", "artifact-1", "authored-step-1",
      root.resolve("repository/target/scala-3.3.8/test-classes"), "org.simplemodeling.textus.smworkflow.p62authored")
    val profile = GoalPhaseNativeMetadata.Profile(D.DiscoveryScope("line-writer-authored", "scope-1", Vector(artifact)),
      D.SelectionQuery(Set(M.Purpose.SMOKE, M.Purpose.FOCUSED), Set(M.FeatureReference("component:line-writer", "ascii"))),
      Vector(D.OperationReference("component:line-writer", "line-writer", "unicode")))
    val build = GoalPhaseNativeValidation.Check("build-tests", 1, WorkflowSbtValidation.Kind.Test)
    val metadata = GoalPhaseNativeValidation.Check("metadata-tests", 2, WorkflowSbtValidation.Kind.TestOnly, Some(profile))
    val goal = original.goal.copy(input = V.GoalPhaseStartInput("1", "smwf-p62-cli-authoring"),
      candidatePaths = authoringPaths,
      stepValidation = original.goal.stepValidation.copy(checks = Vector(build, metadata)),
      phaseValidation = original.goal.phaseValidation.copy(checks = Vector(metadata)),
      closure = original.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1), GoalPhaseNativeClosure.StepProgram("step-2", 2))))
    original.copy(target = original.target.copy(root = root.resolve("repository").toString), goal = goal,
      repository = original.repository.copy(input = original.repository.input.copy(repositoryIdentity = goal.input.repositoryIdentity)))
  }

  private def _authoring_plan(): GoalPhaseOrderedProgression.Plan = GoalPhaseOrderedProgression.Plan(
    "native-authoring-plan", "1", "1", "smwf-p62-cli-authoring", Vector(
      GoalPhaseOrderedProgression.Step("step-1", "Author exact LineWriter behavior tests and typed validation annotations",
        authoringPaths, Vector.empty, Vector("build-tests")),
      GoalPhaseOrderedProgression.Step("step-2", "Record the observed exact metadata selection for the authored artifact",
        Vector("docs/validation.md"), Vector.empty, Vector("metadata-tests"))), Vector("metadata-tests"), repairLimit = 2)

  private def _cml_authoring_host(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val artifact = D.ArtifactScope("component:line-writer", "line-writer-tests", "artifact-1", "authored-step-1",
      root.resolve("repository/target/scala-3.3.8/test-classes"), "org.simplemodeling.textus.smworkflow.p62authored")
    val profile = GoalPhaseNativeMetadata.Profile(D.DiscoveryScope("line-writer-authored", "scope-1", Vector(artifact)),
      D.SelectionQuery(Set(M.Purpose.SMOKE, M.Purpose.FOCUSED), Set(M.FeatureReference("component:line-writer", "ascii"))),
      Vector(D.OperationReference("component:line-writer", "line-writer", "unicode")))
    val build = GoalPhaseNativeValidation.Check("build-tests", 1, WorkflowSbtValidation.Kind.Test)
    val metadata = GoalPhaseNativeValidation.Check("metadata-tests", 2, WorkflowSbtValidation.Kind.TestOnly, Some(profile))
    val goal = original.goal.copy(input = V.GoalPhaseStartInput("1", "smwf-p62-cli-cml-authoring"),
      candidatePaths = cmlAuthoringPaths,
      stepValidation = original.goal.stepValidation.copy(checks = Vector(build, metadata)),
      phaseValidation = original.goal.phaseValidation.copy(checks = Vector(metadata)),
      closure = original.goal.closure.copy(programs = Vector(GoalPhaseNativeClosure.StepProgram("step-1", 1))))
    original.copy(target = original.target.copy(root = root.resolve("repository").toString), goal = goal,
      repository = original.repository.copy(input = original.repository.input.copy(repositoryIdentity = goal.input.repositoryIdentity)))
  }

  private def _cml_authoring_plan(): GoalPhaseOrderedProgression.Plan = GoalPhaseOrderedProgression.Plan(
    "native-cml-authoring-plan", "1", "1", "smwf-p62-cli-cml-authoring", Vector(
      GoalPhaseOrderedProgression.Step("step-1", "Author exact LineWriter tests, runtime anchors and CML validation declarations",
        cmlAuthoringPaths, Vector.empty, Vector("build-tests", "metadata-tests"))), Vector("metadata-tests"), repairLimit = 2)

  private def _authoring_git(host: ThreeWorkflowRuntimeParameters.Definition, paths: Vector[String] = authoringPaths): Json = {
    require(paths == authoringPaths || paths == cmlAuthoringPaths, "Select only exact authoring Goal paths")
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = paths, goalMessages = if (paths == cmlAuthoringPaths) Vector("Complete selected continuation Step 1")
        else Vector("Complete selected continuation Step 1", "Complete selected continuation Step 2"),
      goalSelections = if (paths == cmlAuthoringPaths) Vector(cmlAuthoringPaths)
        else Vector(authoringPaths, Vector("docs/validation.md")))
  }

  /** Ordinary repository setup followed by inputs only; no semantic source is authored. */
  def freshAuthoring(name: String, executable: Path): Scenario = {
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Select the real normal SBT executable")
    val initial = fresh(name)
    val scenario = new Scenario(initial.root, _authoring_host(initial.root), _authoring_plan(), None,
      Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).fold(error => throw new AssertionError(error.message), identity)
    Files.writeString(configfile, config.mapObject(_.add("textus.subsystem.process-execution.plan", Json.fromString(
      TypedSbtHostPlanFixture.authoringPlan(scenario.root, executable, _authoring_git(scenario.host)).noSpaces))).noSpaces)
    scenario._prepare_authoring_build()
    scenario
  }

  /** Specification-owned code Step: actual Compile/TestOnly, normal authority and native Git commit.
    * No workflow records, checks, review results or admission are seeded.
    */
  def freshStepAssessment(name: String, executable: Path,
    overridePolicy: Option[GoalPhaseStepAssessment.Policy] = None, lint: Boolean = false,
    repairLimit: Option[Int] = None, discoverAllTests: Boolean = false, focusedFirst: Boolean = false,
    lintCheckCommand: String = "Compile / scalafix --check"): Scenario = {
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Select normal SBT")
    require(repairLimit.forall(n => n >= 0 && n <= 64), "Select the fresh fixture Plan's bounded repair limit")
    val initial = fresh(name)
    val paths = authoringPaths :+ "src/main/scala/org/simplemodeling/textus/smworkflow/p62authored/LineWriter.scala"
    val original = _authoring_host(initial.root)
    val compile = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
    val focused = GoalPhaseNativeValidation.Check("focused", 2, WorkflowSbtValidation.Kind.TestOnly)
    val selectedChecks = (if (focusedFirst) Vector(focused, compile) else Vector(compile, focused)) ++
      (if (lint) Vector(GoalPhaseNativeValidation.Check("scala-lint", 3, WorkflowSbtValidation.Kind.FixCheck)) else Vector.empty)
    val host = original.copy(goal = original.goal.copy(candidatePaths = paths,
      stepValidation = original.goal.stepValidation.copy(checks = selectedChecks),
      phaseValidation = original.goal.phaseValidation.copy(checks = Vector(focused))))
    val old = _authoring_plan()
    val observation = GoalPhaseStepAssessment.Observation("later-integration",
      org.goldenport.cncf.workflow.ContextReference(old.identity, old.revision),
      "Confirm the planned later integration at Release", "release",
      "The local code boundary and subsequent prerequisites are satisfied; the second Step owns the narrative", Some("step-2"))
    val policy = GoalPhaseStepAssessment.Policy("local-code", "code", "conditional", "off", "off", Vector(observation))
    val selected = old.copy(steps = Vector(
      old.steps.head.copy(ownedPaths = paths, checks = selectedChecks.map(_.identity), actionPolicy = Some(overridePolicy.getOrElse(policy))),
      old.steps.last.copy(checks = Vector("focused"))), phaseChecks = Vector("focused"),
      repairLimit = repairLimit.getOrElse(old.repairLimit))
    val scenario = new Scenario(initial.root, host, selected, None, Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = TypedGitHostPlanFixture.plan(target, kinds = TypedGitHostPlanFixture.observations ++ Vector(
      GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff, GitOperationKind.CommitMetadata),
      goalPaths = paths, goalMessages = Vector("Complete selected continuation Step 1", "Complete selected continuation Step 2"),
      goalSelections = Vector(paths, Vector("docs/validation.md")))
    val process = TypedSbtHostPlanFixture.authoringPlan(scenario.root, executable, git, compileFirst = true, lint = lint)
    val journal = JournalHost(DevelopmentJournal.Policy("workflow", org.goldenport.cncf.datastore.DataStore.CollectionId.EntityStore(
      org.simplemodeling.model.datatype.EntityCollectionId("smworkflow", "cli", "development_journal"))))
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).toOption.get
    Files.writeString(configfile, config.mapObject(fields => journal.values.foldLeft(fields
      .add("textus.subsystem.process-execution.plan", Json.fromString(process.noSpaces))) {
        case (values, (key, value)) => values.add(key, Json.fromString(value))
      }).noSpaces)
    scenario._prepare_authoring_build(lint = lint, discoverAllTests = discoverAllTests, lintcheckcommand = lintCheckCommand)
    scenario
  }

  /** CML inputs-only variant; actual external authoring and ordinary generation remain separate. */
  val sharedLintInitialSource = "package org.simplemodeling.textus.smworkflow.p62authored\n" +
    "object LineWriter { def render(value: String): String = value.reverse + \"\\n\" }\n" +
    "object ExistingPartial { def unsafe(value: Option[Int]): Int = value.get }\n"

  private def _shared_lint_rule_artifact(): String = {
    val properties = new java.util.Properties()
    val input = Option(getClass.getResourceAsStream("/phase81-scala-lint.properties"))
      .getOrElse(throw new IllegalArgumentException("Prepare the normal independent rule artifact input"))
    try properties.load(input) finally input.close()
    val artifact = Option(properties.getProperty("ruleArtifact"))
      .getOrElse(throw new IllegalArgumentException("Actual rules package is absent"))
    require(Files.isRegularFile(Path.of(java.net.URI.create(artifact))), "Actual rules package is absent")
    artifact
  }

  /** Fixed setup of one tiny shared-profile consumer before Start. The normal
    * selected build owns compiler/Scalafix execution; no workflow facts are
    * seeded and no local publication is simulated by this fixture.
    */
  def freshSharedScalaLint(name: String, executable: Path): Scenario = {
    val policy = GoalPhaseStepAssessment.Policy("shared-lint-code", "code", "conditional", "required", "off",
      Vector.empty, "conditional")
    // Select the sole fixCheck alias during setup so the Compile-only default
    // cannot bypass sharedMain/sharedTest and their findings-only handling.
    val scenario = freshStepAssessment(name, executable, Some(policy), lint = true, repairLimit = Some(3),
      lintCheckCommand = "sharedCheck")
    val repository = Path.of(scenario.host.target.root)
    val properties = new java.util.Properties()
    val input = getClass.getResourceAsStream("/phase81-scala-lint.properties")
    require(input != null, "Prepare the normal independent rule artifact input")
    try properties.load(input) finally input.close()
    val artifact = properties.getProperty("ruleArtifact")
    require(artifact != null && Files.isRegularFile(Path.of(java.net.URI.create(artifact))), "Actual rules package is absent")
    Files.delete(repository.resolve(".scalafix.conf"))
    Vector("ScalaLintInput.scala", "ScalaLintDelta.scala", "ScalaLintAdmission.scala").foreach { name =>
      Files.copy(Path.of("project").resolve(name).toAbsolutePath, repository.resolve("project").resolve(name))
    }
    Files.writeString(repository.resolve("project/plugins.sbt"),
      "\nlibraryDependencies += \"com.typesafe\" % \"config\" % \"1.4.3\"\n" +
        "libraryDependencies += \"org.scalameta\" %% \"scalameta\" % \"4.9.3\"\n", StandardOpenOption.APPEND)
    val library = "src/main/scala/org/simplemodeling/textus/smworkflow/p62authored/LineWriter.scala"
    Files.writeString(repository.resolve(library), sharedLintInitialSource)
    Files.writeString(repository.resolve("src/main/scala-generated/GeneratedPartial.scala"),
      "object GeneratedPartial { def unsafe(value: Option[Int]): Int = value.get }\n")
    val build = """
      |semanticdbEnabled := true
      |scalafixScalaBinaryVersion := "2.13"
      |// The pinned plugin resolves scalafixDependencies as coordinates, dropping
      |// ModuleID.from URLs. The tool's internal dependency classpath accepts
      |// this actual local package, without publication or repository adoption.
      |ScalafixConfig / internalDependencyClasspath += Attributed.blank(new java.io.File(java.net.URI.create(__RULE_ARTIFACT__)))
      |libraryDependencies += "com.typesafe" % "config" % "1.4.3" % ScalafixConfig
      |Compile / managedSources += baseDirectory.value / "src/main/scala-generated/GeneratedPartial.scala"
      |lazy val sharedReporter = settingKey[Option[org.simplemodeling.scalalint.ScalaLintAdmission.Reporter]]("Actual selected lint reporter")
      |lazy val sharedMain = taskKey[Unit]("Actual Compile lint")
      |lazy val sharedTest = taskKey[Unit]("Actual Test lint")
      |lazy val sharedCheck = taskKey[Unit]("Actual affected lint admission")
      |sharedReporter := org.simplemodeling.scalalint.ScalaLintInput.selected(sys.props.toMap).map(input =>
      |  new org.simplemodeling.scalalint.ScalaLintAdmission.Reporter(baseDirectory.value.toPath, input, text => System.out.println(text)))
      |ThisBuild / scalafixCallback := (LocalRootProject / sharedReporter).value
      |  .getOrElse((ThisBuild / scalafixCallback).value)
      |Compile / scalafix / unmanagedSources := {
      |  val sources = (Compile / unmanagedSources).value
      |  sharedReporter.value.fold(sources)(reporter => sources.filter(reporter.selected))
      |}
      |Compile / scalafix / managedSources := Nil
      |Test / scalafix / unmanagedSources := {
      |  val sources = (Test / unmanagedSources).value
      |  sharedReporter.value.fold(sources)(reporter => sources.filter(reporter.selected))
      |}
      |Test / scalafix / managedSources := Nil
      |def requireLintOnly(result: Result[Unit]): Unit = result match {
      |  case Value(_) => ()
      |  case Inc(failure) =>
      |    val exceptions = Incomplete.allExceptions(failure)
      |    if (exceptions.isEmpty || !exceptions.forall {
      |      case error: _root_.scalafix.sbt.ScalafixFailed => error.errors.nonEmpty && error.errors.forall(_ == _root_.scalafix.interfaces.ScalafixError.LinterError)
      |      case _ => false
      |    }) throw failure
      |}
      |sharedMain := Def.taskDyn {
      |  val selected = sharedReporter.value.getOrElse(sys.error("Selected native lint input is absent"))
      |  if (!(Compile / unmanagedSources).value.exists(selected.selected)) Def.task { () }
      |  else Def.task { requireLintOnly((Compile / scalafix).toTask(" --check").result.value) }
      |}.value
      |sharedTest := Def.taskDyn {
      |  val selected = sharedReporter.value.getOrElse(sys.error("Selected native lint input is absent"))
      |  if (!(Test / unmanagedSources).value.exists(selected.selected)) Def.task { () }
      |  else Def.task { requireLintOnly((Test / scalafix).toTask(" --check").result.value) }
      |}.value
      |sharedCheck := { sharedMain.value; sharedTest.value; sharedReporter.value.get.finish() }
      |scalafixConfig := org.simplemodeling.scalalint.ScalaLintInput.selected(sys.props.toMap).map { input =>
      |  val destination = target.value / "scala-lint" / "actual.conf"
      |  IO.write(destination, input.json, java.nio.charset.StandardCharsets.UTF_8)
      |  destination
      |}
      |""".stripMargin.replace("__RULE_ARTIFACT__", Json.fromString(artifact).noSpaces)
    Files.writeString(repository.resolve("build.sbt"), build, StandardOpenOption.APPEND)
    val configuration = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configuration)).toOption.get
    val plan = parse(config.hcursor.get[String]("textus.subsystem.process-execution.plan").toOption.get).toOption.get
      .mapObject(fields => fields.add("sbtPrograms", fields("sbtPrograms").get.mapArray(_.map { program =>
        if (program.hcursor.get[String]("operation").contains("fix-check")) program.mapObject(_.add("lintInput", Json.True))
        else program
      })))
    Files.writeString(configuration, config.mapObject(_.add("textus.subsystem.process-execution.plan", Json.fromString(plan.noSpaces))
      .add("sm-workflow.source.style", Json.fromString("goldenport"))
      .add("sm-workflow.source.history.style", Json.fromString("none"))).noSpaces)
    val git = Vector("/usr/bin/git", "-C", repository.toString)
    Vector(Vector("add", "--", ".scalafix.conf", "build.sbt", "project", library, "src/main/scala-generated"),
      Vector("-c", "user.name=Native Workflow Fixture", "-c", "user.email=native-workflow@example.invalid",
        "commit", "--no-verify", "--no-gpg-sign", "-m", "Configure exact shared lint consumer baseline")).foreach { command =>
      val result = scenario._run(git ++ command)
      require(result.exitCode == 0, result.invocation.logs)
    }
    scenario
  }

  /** CML inputs-only variant; actual external authoring and ordinary generation remain separate. */
  def freshCmlAuthoring(name: String, executable: Path): Scenario = {
    require(executable == TypedSbtHostPlanFixture.normalExecutable, "Select the real normal SBT executable")
    val initial = fresh(name)
    val scenario = new Scenario(initial.root, _cml_authoring_host(initial.root), _cml_authoring_plan(), None,
      Some(executable), startingLogIndex = 100)
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, None)
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).fold(error => throw new AssertionError(error.message), identity)
    Files.writeString(configfile, config.mapObject(_.add("textus.subsystem.process-execution.plan", Json.fromString(
      TypedSbtHostPlanFixture.authoringPlan(scenario.root, executable, _authoring_git(scenario.host, cmlAuthoringPaths)).noSpaces))).noSpaces)
    scenario._prepare_authoring_build(true)
    scenario
  }

  /** Validate retained public declarations without reading or reconstructing Workflow state. */
  def reopenAuthoring(root: Path, executable: Path, startingLogIndex: Int): Scenario =
    _reopen_authoring(root, executable, startingLogIndex, false)

  def reopenCmlAuthoring(root: Path, executable: Path, startingLogIndex: Int): Scenario =
    _reopen_authoring(root, executable, startingLogIndex, true)

  private def _reopen_authoring(root: Path, executable: Path, startingLogIndex: Int, cml: Boolean): Scenario = {
    require((if (cml) Set(1000, 3000) else Set(1000, 2000, 3000, 4000))(startingLogIndex),
      "Select one finite authoring stage log range")
    require(root.isAbsolute && root.normalize == root && root.getParent == _primary.resolve("target/sm-workflow/work/native-cli") &&
      Files.isDirectory(root) && root.toRealPath() == root, "Select a normalized real direct native-cli child")
    require(executable == TypedSbtHostPlanFixture.normalExecutable,
      "Select the normalized real normal SBT executable")
    def read(name: String): String = {
      val file = root.resolve(name)
      require(Files.isRegularFile(file) && file.toRealPath() == file, "Retained input must be a real regular file: " + file)
      Files.readString(file)
    }
    val config = parse(read(".textus/config.json")).fold(error => throw new AssertionError(error.message), identity)
    def configured(name: String): Json = config.hcursor.get[String](name).flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(configured("sm-workflow.runtime.definition")), "Retained authoring host")
    require(host == (if (cml) _cml_authoring_host(root) else _authoring_host(root)),
      "Retain exact authoring target, input, checks, review and closure ownership")
    val plan = parse(read("goal-plan.json")).flatMap(_.as[GoalPhaseOrderedProgression.Plan]).fold(
      error => throw new AssertionError(error.getMessage), identity)
    require(plan == (if (cml) _cml_authoring_plan() else _authoring_plan()),
      "Retain the exact raw authoring Plan without document or acceptance variants")
    val input = _take(summon[ValueReader[V.GoalPhaseStartInput]].readC(
      _take(new RecordDecoder().json(read("goal-input.json")), "Retained Goal input")), "Retained Goal input")
    require(input == host.goal.input, "Retain the exact selected Goal input")
    val initial = _take(summon[ValueReader[V.GoalPhaseAdvanceResult]].readC(
      _take(new RecordDecoder().json(read("validation-authoring-initial.stdout.json")), "Retained initial request")), "Retained initial request")
    require(initial.kind == "Request" && initial.work.exists(work => work.kind == "ImplementStep" &&
      work.stepIdentity.contains("step-1") && work.completed.isEmpty &&
      work.selectedPlan.copy(effectiveAcceptance = None) == publicPlan(plan)), "Retain the actual initial public Plan selection")
    val process = configured("textus.subsystem.process-execution.plan")
    def array(value: Json, name: String): Vector[Json] = value.hcursor.get[Vector[Json]](name).fold(
      error => throw new AssertionError(error.message), identity)
    val sbt = array(process, "sbtPrograms")
    require(sbt.size == 2, "Retain exactly ordinary Test and exact-suite TestOnly")
    val limits = Json.obj(Vector("launchTimeoutMillis" -> 10000L, "executionTimeoutMillis" -> 180000L,
      "terminationGraceMillis" -> 1000L, "stdinBytes" -> 2097152L, "stdoutBytes" -> 131072L,
      "stderrBytes" -> 16384L, "argumentCount" -> 16L, "argumentBytes" -> 131072L,
      "artifactCount" -> 1L, "artifactBytes" -> 131072L, "workAreaBytes" -> 4194304L)
      .map((key, value) => key -> Json.fromLong(value))*)
    sbt.zipWithIndex.foreach { (program, index) =>
      val environment = program.hcursor.downField("environment").focus.getOrElse(Json.Null)
      require(environment.asObject.exists(fields => fields.keys.toSet == Set("JAVA_HOME", "HOME", "PATH") &&
        fields.values.forall(_.asString.exists(value => value.nonEmpty && !value.exists(_.isControl)))),
        "Retain the configured SBT environment; never rebuild it from the resume environment")
      val target = Json.fromString("sm-workflow-repository-validation-" + (index + 1))
      val expected = Json.obj("target" -> target, "capability" -> target, "identity" -> target,
        "operation" -> Json.fromString(if (index == 0) "test" else "test-only"),
        "sbtExecutable" -> Json.fromString(executable.toString), "limits" -> limits, "environment" -> environment)
      require(program == (if (index == 0) expected else expected.mapObject(_.add("testClasses", Json.arr(
        Json.fromString("org.simplemodeling.textus.smworkflow.p62authored.LineWriterSpec"))))),
        "Retain exact typed SBT operations, limits, ownership and suite allowlist")
    }
    val git = _authoring_git(host, if (cml) cmlAuthoringPaths else authoringPaths)
    val capabilities = (array(git, "gitPrograms") ++ sbt).map(_.hcursor.downField("capability").focus.get)
    val workspaces = (1 to 2).map(index => Json.obj("identity" -> Json.fromString("sm-workflow-repository-validation-" + index),
      "root" -> Json.fromString(root.resolve("repository").toString)))
    val grants = (1 to 2).map(index => Json.obj("componentId" -> Json.fromString(_component),
      "workspaceId" -> Json.fromString("sm-workflow-repository-validation-" + index), "access" -> Json.fromString("manage")))
    val expected = git.mapObject(_.add("sbtPrograms", Json.fromValues(sbt))
      .add("workspaces", Json.fromValues(array(git, "workspaces") ++ workspaces))
      .add("workspaceGrants", Json.fromValues(array(git, "workspaceGrants") ++ grants))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(_component), "capabilities" -> Json.fromValues(capabilities)))))
    require(process == expected, "Retain exact typed v3 Git/SBT plan, empty generic programs, grants and workspaces")
    require(config.hcursor.get[String]("textus.resource.url.file.roots").toOption.exists(_.split(',').contains(root.toString)),
      "Retain the scenario's passive input root")
    require(!Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Never replace an earlier stage log pair")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startingLogIndex)
    scenario.retrieve(root.resolve("target/sm-workflow/tasks/validation-authoring-live-task"))
    scenario
  }

  def reopenRepairContinuation(root: Path, executable: Path, startingLogIndex: Int): Scenario = {
    require(Set(1000, 1100, 2000, 3000, 4000, 5000, 6000)(startingLogIndex), "Select one finite continuation stage log range")
    val parent = _primary.resolve("target/sm-workflow/work/native-cli")
    require(root.isAbsolute && root.normalize == root && root.getParent == parent &&
      Files.isDirectory(root) && root.toRealPath() == root,
      "Select one explicit normalized real direct native-cli child")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).fold(
      error => throw new AssertionError(error.message), identity)
    val hostjson = config.hcursor.get[String]("sm-workflow.runtime.definition").flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(hostjson), "Existing continuation host")
    val plan = parse(Files.readString(root.resolve("goal-plan.json"))).flatMap(
      _.as[GoalPhaseOrderedProgression.Plan]).fold(error => throw new AssertionError(error.getMessage), identity)
    val paths = Vector("value.txt", "docs/phase.md")
    val expected = ThreeWorkflowNormalHostFixture.definition(root)
    require(host.target == expected.target.copy(root = root.resolve("repository").toString) &&
      host.goal.input == V.GoalPhaseStartInput("1", "smwf-p62-cli-continuation") &&
      host.repository.input.repositoryIdentity == host.goal.input.repositoryIdentity &&
      host.goal.candidatePaths == paths && host.goal.stepValidation == expected.goal.stepValidation &&
      host.goal.phaseValidation == expected.goal.phaseValidation && host.goal.review == expected.goal.review &&
      host.goal.closure == expected.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1), GoalPhaseNativeClosure.StepProgram("step-2", 2))) &&
      plan.identity == "native-selected-plan" && plan.revision == "1" && plan.phase == "1" &&
      plan.repository == host.goal.input.repositoryIdentity && plan.steps.map(_.identity) == Vector("step-1", "step-2") &&
      plan.steps.map(_.ownedPaths) == Vector(paths, Vector("docs/phase.md")) &&
      plan.steps.map(_.purpose) == Vector("Correct selected product input to expected newline",
        "Append the next guide entry to docs/phase.md") &&
      plan.steps.forall(step => step.dependencies.isEmpty && step.checks == Vector("test") &&
        step.workClassification.isEmpty) && plan.phaseReviewClassification.isEmpty &&
      plan.acceptance.isEmpty && plan.effectiveAcceptance.isEmpty &&
      plan.phaseChecks == Vector("test") && plan.repairLimit == 2,
      "Existing continuation host and Plan must retain the exact two-Step Test/closure boundary")
    val processplan = config.hcursor.get[String]("textus.subsystem.process-execution.plan").flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(s"Existing continuation process plan: ${error.message}"), identity)
    require(processplan.isObject, "Existing continuation process plan must be an object")
    require(processplan.hcursor.get[String]("schema").toOption.contains("cncf.runtime-process-execution.v3") &&
      processplan.hcursor.get[Vector[Json]]("programs").toOption.exists(_.isEmpty),
      "Continuation requires the typed v3 process plan with an empty generic programs array")
    val sbtprograms = processplan.hcursor.get[Vector[Json]]("sbtPrograms").fold(
      error => throw new AssertionError(s"Existing continuation SBT programs: ${error.message}"), identity)
    require(sbtprograms.size == 1 && sbtprograms.head.isObject,
      "Continuation requires exactly one typed SBT program object")
    val sbtprogram = sbtprograms.head.hcursor
    require(Vector("target", "capability", "identity").forall(name =>
      sbtprogram.get[String](name).toOption.contains("sm-workflow-repository-validation-1")) &&
      sbtprogram.get[String]("operation").toOption.contains("test") &&
      sbtprogram.get[String]("sbtExecutable").toOption.contains(executable.toString),
      "Continuation must retain the selected typed Test identity and SBT executable")
    require(processplan.hcursor.get[Vector[Json]]("gitPrograms").toOption.exists(_.nonEmpty),
      "Continuation requires persisted typed Git programs")
    // CNCF consumes the persisted environment; never reconstruct it from the resuming process.
    require(config.hcursor.get[String]("textus.resource.url.file.roots").toOption.exists(
      _.split(',').contains(root.toString)), "Continuation root must remain an admitted passive read root")
    require(!Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Never replace an earlier stage log pair")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startingLogIndex,
      repairContinuation = true)
    scenario.retrieve(root.resolve("target/sm-workflow/tasks/continuation-task"))
    scenario
  }

  /** Reopen only the document variant's retained public business selection. */
  def reopenDocumentRevision(root: Path, executable: Path, startingLogIndex: Int): Scenario = {
    require(Set(1000, 2000, 3000, 4000, 5000)(startingLogIndex),
      "Select one finite document revision stage log range")
    val parent = _primary.resolve("target/sm-workflow/work/native-cli")
    require(root.isAbsolute && root.normalize == root && root.getParent == parent &&
      Files.isDirectory(root) && root.toRealPath() == root,
      "Select one explicit normalized real direct native-cli child")
    require(executable == TypedSbtHostPlanFixture.normalExecutable,
      "Select the normalized real normal SBT executable")
    def read(name: String): String = {
      val file = root.resolve(name)
      require(Files.isRegularFile(file) && file.toRealPath() == file,
        "Retained public input must be a real regular file: " + file)
      Files.readString(file)
    }
    val config = parse(read(".textus/config.json")).fold(
      error => throw new AssertionError(error.message), identity)
    def configured(name: String): Json = config.hcursor.get[String](name).flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(s"Existing document revision $name: ${error.message}"), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(configured("sm-workflow.runtime.definition")),
      "Existing document revision host")
    val source = _take(GoalPhaseDocumentSource.decodeDeclarationC(read("goal-plan.json")),
      "Existing document source declaration")
    require(source == GoalPhaseDocumentSource.Source("docs/phase.md", "docs/checklist.md"),
      "Document revision must retain exactly its two selected documents")
    val paths = Vector("value.txt", "docs/phase.md", "docs/checklist.md")
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    val goal = original.goal.copy(input = V.GoalPhaseStartInput("1", "smwf-p62-cli-continuation"),
      candidatePaths = paths, closure = original.goal.closure.copy(programs = Vector(
        GoalPhaseNativeClosure.StepProgram("step-1", 1), GoalPhaseNativeClosure.StepProgram("step-2", 2))))
    val expected = original.copy(target = original.target.copy(root = root.resolve("repository").toString),
      goal = goal, repository = original.repository.copy(input = original.repository.input.copy(
        repositoryIdentity = goal.input.repositoryIdentity)))
    require(host == expected, "Document revision must retain the exact fresh host Test/review/closure boundary")
    val plan = GoalPhaseOrderedProgression.Plan("native-selected-plan", "1", "1", goal.input.repositoryIdentity,
      Vector(GoalPhaseOrderedProgression.Step("step-1", "Correct selected product input to expected newline",
        paths, Vector.empty, Vector("test"), None),
        GoalPhaseOrderedProgression.Step("step-2", "Append the next guide entry to docs/phase.md",
          Vector("docs/phase.md", "docs/checklist.md"), Vector.empty, Vector("test"), None)),
      Vector("test"), repairLimit = 2)
    val initialrecord = _take(new RecordDecoder().json(read("plan-revision-initial.stdout.json")),
      "Actual retained initial Advance")
    val initial = _take(summon[ValueReader[V.GoalPhaseAdvanceResult]].readC(initialrecord),
      "Actual retained initial business request")
    require(initial.work.exists(work => work.kind == "ImplementStep" &&
      work.stepIdentity.contains("step-1") && work.completed.isEmpty &&
      work.selectedPlan.copy(effectiveAcceptance = None) == publicPlan(plan)),
      "Retained initial business selection must equal the original public two-Step document Plan")
    val processplan = configured("textus.subsystem.process-execution.plan")
    require(processplan.isObject &&
      processplan.hcursor.get[String]("schema").toOption.contains("cncf.runtime-process-execution.v3") &&
      processplan.hcursor.get[Vector[Json]]("programs").toOption.exists(_.isEmpty),
      "Document revision requires persisted typed v3 execution with empty generic programs")
    val sbtprograms = processplan.hcursor.get[Vector[Json]]("sbtPrograms").fold(
      error => throw new AssertionError(error.message), identity)
    require(sbtprograms.size == 1 && sbtprograms.head.isObject,
      "Document revision requires exactly one typed SBT program")
    val sbtprogram = sbtprograms.head.hcursor
    require(Vector("target", "capability", "identity").forall(name =>
      sbtprogram.get[String](name).toOption.contains("sm-workflow-repository-validation-1")) &&
      sbtprogram.get[String]("operation").toOption.contains("test") &&
      sbtprogram.get[String]("sbtExecutable").toOption.contains(executable.toString),
      "Document revision must retain the selected typed Test identity and executable")
    require(processplan.hcursor.get[Vector[Json]]("gitPrograms").toOption.exists(programs =>
      programs.nonEmpty && programs.forall(_.isObject)), "Document revision requires persisted typed Git programs")
    // Persisted environments remain untouched; these public files are business data, not certificates.
    require(config.hcursor.get[String]("textus.resource.url.file.roots").toOption.exists(
      _.split(',').contains(root.toString)), "Document revision root must remain an admitted passive read root")
    require(!Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Never replace an earlier stage log pair")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startingLogIndex,
      repairContinuation = true, documentRevision = true)
    scenario.retrieve(root.resolve("target/sm-workflow/tasks/plan-revision-live-task"))
    scenario
  }

  def freshRepositoryConflict(name: String, executable: Path, mapping: Json, origin: Json,
    classifications: Json): Scenario = {
    val initial = fresh(name, sbtRepair = Some(executable), classifiedSbtRepair = true)
    val host = initial.host.copy(repository = initial.host.repository.copy(
      conflicts = RepositorySyncNativeConflictInput.Policy(Set("value.txt"))))
    val scenario = new Scenario(initial.root, host, initial.plan, None, Some(executable), startingLogIndex = 100)
    scenario._prepare_repository_conflict()
    _host_files(scenario, Vector(scenario.root), true, Some(Vector("POST")), false, Some(mapping -> origin))
    val configfile = scenario.root.resolve(".textus/config.json")
    val config = parse(Files.readString(configfile)).fold(error => throw new AssertionError(error.message), identity)
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val git = TypedGitHostPlanFixture.plan(target,
      kinds = TypedGitHostPlanFixture.ordinary.filterNot(kind =>
        Set(GitOperationKind.CommitPending, GitOperationKind.Push)(kind)),
      conflictPaths = Set("value.txt"))
    val processes = TypedSbtHostPlanFixture.plan(scenario.root, executable, Vector(1), Some(git))
    Files.writeString(configfile, config.mapObject(
      _.add(RepositorySyncNativeExecution.declaration.name, Json.fromString(classifications.noSpaces))
        .add("textus.subsystem.process-execution.plan", Json.fromString(processes.noSpaces))).noSpaces)
    scenario
  }

  /** Reconstruct only the caller of one retained normal installed RepositorySync
    * episode. Host and plan are fixture metadata, never native evidence. */
  def reopenInstalledRepository(root: Path, host: ThreeWorkflowRuntimeParameters.Definition,
    plan: GoalPhaseOrderedProgression.Plan, startingLogIndex: Int): Scenario = {
    require(root.isAbsolute && root.normalize == root && Files.isDirectory(root) && root.toRealPath() == root &&
      root.getParent == _primary.resolve("target/sm-workflow/work/native-cli"), "Select the actual retained isolated repository fixture")
    require(host != null && plan != null && host.target.root == root.resolve("repository").toString &&
      Path.of(host.target.root).toRealPath() == root.resolve("repository") &&
      Files.isRegularFile(root.resolve(".textus/config.json")) && Files.isRegularFile(root.resolve(".textus/assembly.yaml")),
      "Reopen the exact existing normal host and physical repository")
    require(startingLogIndex > 0 && !Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Preserve all earlier installed invocation logs")
    new Scenario(root, host, plan, None, Some(TypedSbtHostPlanFixture.normalExecutable), startingLogIndex)
  }

  /** Exact caller-only reopening of the canonical-source cutover episode. No
    * native storage or business state is reconstructed or seeded here. */
  def reopenCanonicalSource(root: Path, host: ThreeWorkflowRuntimeParameters.Definition,
    plan: GoalPhaseOrderedProgression.Plan, startingLogIndex: Int): Scenario = {
    require(root.isAbsolute && root.normalize == root && Files.isDirectory(root) && root.toRealPath() == root &&
      root.getParent == _primary.resolve("target/sm-workflow/work/native-cli"), "Select the retained isolated fixture root")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).toOption.get
    val actual = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(parse(
      config.hcursor.get[String]("sm-workflow.runtime.definition").toOption.get).toOption.get), "Retained canonical host")
    val actualplan = parse(Files.readString(root.resolve("goal-plan.json"))).toOption.get
      .as[GoalPhaseOrderedProgression.Plan].toOption.get
    require(host == actual && plan == actualplan && host.target.root == root.resolve("repository").toString &&
      Files.isRegularFile(root.resolve(".textus/assembly.yaml")), "Reopen only exact retained host/Plan metadata")
    require(startingLogIndex > 0 && !Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Preserve every old invocation log")
    new Scenario(root, host, plan, None, Some(TypedSbtHostPlanFixture.normalExecutable), startingLogIndex,
      repairContinuation = true)
  }

  /** Reopen only the explicitly located tiny generation episode. The caller
    * supplies its retained host and Plan; no store or native result is read,
    * created or rewritten and no repository is discovered by scanning. */
  def reopenPrimaryGeneration(root: Path, host: ThreeWorkflowRuntimeParameters.Definition,
    plan: GoalPhaseOrderedProgression.Plan, startingLogIndex: Int): Scenario = {
    require(root.isAbsolute && root.normalize == root && Files.isDirectory(root) && root.toRealPath() == root &&
      root.getParent == _primary.resolve("target/sm-workflow/work/native-cli") &&
      root.getFileName.toString.startsWith("primary-generation-"), "Select the exact retained generation fixture root")
    require(Set(1000, 2000, 3000, 4000, 5000)(startingLogIndex), "Select the finite capture or continuation log range")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).fold(
      error => throw new AssertionError(error.message), identity)
    val declared = config.hcursor.get[String]("sm-workflow.runtime.definition").flatMap(value =>
      parse(value).left.map(error => io.circe.DecodingFailure(error.message, Nil))).fold(
      error => throw new AssertionError(error.message), identity)
    val retainedhost = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(declared), "Exact retained generation host")
    val retainedplan = parse(Files.readString(root.resolve("goal-plan.json"))).flatMap(
      _.as[GoalPhaseOrderedProgression.Plan]).fold(error => throw new AssertionError(error.getMessage), identity)
    val history = plan.identity == "native-primary-generation-history-plan" &&
      host.goal.candidatePaths == Vector("src/main") &&
      config.hcursor.get[String]("sm-workflow.source.history.style").toOption.contains("goldenport") &&
      config.hcursor.get[Json]("sm-workflow.source.history.rule").toOption.contains(PrimaryGenerationHistorySpecificationFixture.rule)
    val exactsource = plan.identity == "native-primary-generation-plan" &&
      host.goal.candidatePaths == Vector("src/main/cozy/generation.cml")
    val checks = Vector(GoalPhaseNativeValidation.Check("primary-compile", 14, WorkflowSbtValidation.Kind.Compile),
      GoalPhaseNativeValidation.Check("primary-focused", 15, WorkflowSbtValidation.Kind.TestOnly))
    require(retainedhost == host && retainedplan == plan && host.target.root == root.resolve("repository").toString &&
      Path.of(host.target.root).toRealPath() == root.resolve("repository") &&
      host.goal.input.phaseIdentity == "1" && host.goal.input.repositoryIdentity == "smwf-p62-cli-continuation" &&
      host.repository.input.repositoryIdentity == host.goal.input.repositoryIdentity &&
      plan.phase == host.goal.input.phaseIdentity && plan.repository == host.goal.input.repositoryIdentity &&
      host.goal.dependencyValidation.isEmpty && (exactsource || history) &&
      host.goal.stepValidation.checks == checks && host.goal.phaseValidation.checks == checks &&
      plan.steps.size == 1 && plan.steps.head.identity == "step-1" && plan.repairLimit == 2 &&
      plan.steps.head.ownedPaths == host.goal.candidatePaths &&
      plan.steps.head.checks == Vector("primary-compile", "primary-focused") &&
      Files.isRegularFile(root.resolve(".textus/assembly.yaml")), "Retain the exact isolated source, checks, host and Plan")
    require(!Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")), "Preserve every earlier generation invocation log")
    new Scenario(root, host, plan, None, Some(TypedSbtHostPlanFixture.normalExecutable), startingLogIndex,
      _primary_generation = true)
  }

  def reopenRepositoryConflict(root: Path, executable: Path): Scenario = {
    val parent = _primary.resolve("target/sm-workflow/work/native-cli")
    require(root.isAbsolute && root.normalize == root && root.getParent == parent &&
      Files.isDirectory(root) && root.toRealPath() == root,
      "Select one explicit existing normalized direct native-cli child without a symlink alias")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).fold(
      error => throw new AssertionError(error.message), identity)
    val rawhost = config.hcursor.get[String]("sm-workflow.runtime.definition").fold(
      error => throw new AssertionError(error.message), identity)
    val hostjson = parse(rawhost).fold(error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(hostjson), "Existing normal host definition")
    val plan = parse(Files.readString(root.resolve("goal-plan.json"))).flatMap(
      _.as[GoalPhaseOrderedProgression.Plan]).fold(error => throw new AssertionError(error.getMessage), identity)
    require(host.target.root == root.resolve("repository").toString && host.goal.input.phaseIdentity == "1" &&
      host.goal.input.repositoryIdentity == "smwf-p61-cli-check-repair" &&
      host.repository.input.repositoryIdentity == host.goal.input.repositoryIdentity &&
      host.goal.candidatePaths == Vector("value.txt") && plan.phase == "1" &&
      plan.repository == host.goal.input.repositoryIdentity && plan.steps.map(_.identity) == Vector("step-1") &&
      plan.steps.head.ownedPaths == Vector("value.txt") && plan.repairLimit == 1 &&
      host.repository.conflicts == RepositorySyncNativeConflictInput.Policy(Set("value.txt")) &&
      host.repository.validation.mode == "required" &&
      host.repository.validation.checks == Vector(RepositorySyncNativeMergeValidation.Check("test", 1)),
      "Existing selected host and Plan must retain the finite required-Test Repository conflict boundary")
    require(!Files.exists(root.resolve("logs/1000.stdout.json")) && !Files.exists(root.resolve("logs/1000.stderr")),
      "Reopened stage must retain all previous logs and start at unused index 1000")
    new Scenario(root, host, plan, None, Some(executable), startingLogIndex = 1000)
  }

  def reopenSbtRepair(root: Path, executable: Path): Scenario = {
    val parent = _primary.resolve("target/sm-workflow/work/native-cli")
    require(root.isAbsolute && root.normalize == root && root.getParent == parent &&
      Files.isDirectory(root) && root.toRealPath() == root,
      "Select one explicit existing normalized direct native-cli child without a symlink alias")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).fold(
      error => throw new AssertionError(error.message), identity)
    val rawhost = config.hcursor.get[String]("sm-workflow.runtime.definition").fold(
      error => throw new AssertionError(error.message), identity)
    val hostjson = parse(rawhost).fold(error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(hostjson), "Existing normal host definition")
    val plan = parse(Files.readString(root.resolve("goal-plan.json"))).flatMap(
      _.as[GoalPhaseOrderedProgression.Plan]).fold(error => throw new AssertionError(error.getMessage), identity)
    require(host.target.root == root.resolve("repository").toString && host.goal.input.phaseIdentity == "1" &&
      host.goal.input.repositoryIdentity == "smwf-p61-cli-check-repair" &&
      host.repository.input.repositoryIdentity == host.goal.input.repositoryIdentity &&
      host.goal.candidatePaths == Vector("value.txt") && plan.phase == "1" &&
      plan.repository == host.goal.input.repositoryIdentity && plan.steps.map(_.identity) == Vector("step-1") &&
      plan.steps.head.ownedPaths == Vector("value.txt") && plan.repairLimit == 1,
      "Existing selected host and Plan must retain the finite SBT repair boundary")
    require(!Files.exists(root.resolve("logs/1000.stdout.json")) && !Files.exists(root.resolve("logs/1000.stderr")),
      "Reopened stage must retain all previous logs and start at unused index 1000")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startingLogIndex = 1000)
    scenario.retrieve(root.resolve("target/sm-workflow/tasks/provider-repair-task"))
    scenario
  }

  def reopenSourceHistory(root: Path, executable: Path, startingLogIndex: Int = 1000): Scenario = {
    require(startingLogIndex >= 0, "Select a finite nonnegative starting log index")
    val parent = _primary.resolve("target/sm-workflow/work/native-cli")
    require(root.isAbsolute && root.normalize == root && root.getParent == parent &&
      Files.isDirectory(root) && root.toRealPath() == root,
      "Select one explicit existing normalized direct native-cli child without a symlink alias")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).fold(
      error => throw new AssertionError(error.message), identity)
    val rawhost = config.hcursor.get[String]("sm-workflow.runtime.definition").fold(
      error => throw new AssertionError(error.message), identity)
    val hostjson = parse(rawhost).fold(error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(hostjson), "Existing normal host definition")
    val plan = parse(Files.readString(root.resolve("goal-plan.json"))).flatMap(
      _.as[GoalPhaseOrderedProgression.Plan]).fold(error => throw new AssertionError(error.getMessage), identity)
    val source = Vector("src/main/scala/HistoryExample.scala")
    require(host.target.root == root.resolve("repository").toString && host.goal.input.phaseIdentity == "1" &&
      host.goal.input.repositoryIdentity == "smwf-p61-cli-source-history" &&
      host.repository.input.repositoryIdentity == host.goal.input.repositoryIdentity &&
      host.goal.candidatePaths == source && plan.phase == "1" &&
      plan.repository == host.goal.input.repositoryIdentity && plan.steps.map(_.identity) == Vector("step-1") &&
      plan.steps.head.ownedPaths == source && plan.steps.head.checks == Vector("test") &&
      plan.phaseChecks == Vector("test") && plan.repairLimit == 1,
      "Existing selected host and Plan must retain the finite source-history Test boundary")
    require(!Files.exists(root.resolve(s"logs/$startingLogIndex.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$startingLogIndex.stderr")),
      s"Reopened stage must retain all previous logs and start at unused index $startingLogIndex")
    val scenario = new Scenario(root, host, plan, None, Some(executable), startingLogIndex = startingLogIndex,
      sourceHistory = true)
    scenario.retrieve(root.resolve("target/sm-workflow/tasks/provider-source-history-task"))
    scenario
  }

  /** Passive caller reconstruction for the same tiny dated two-Step fixture.
    * Reads existing host/documents and allocates unused logs; never restores state.
    * The explicit excluded-document variant retains the original five source
    * paths and ignored document inputs instead of the default owned seven paths.
    */
  def reopenSourceHistoryPrefix(root: Path, documentInputsOwned: Boolean = true,
    prefixSize: Int = 4): Scenario = {
    require(prefixSize == 4 || (prefixSize == 13 && !documentInputsOwned),
      "Select the existing four-prefix fixture or the finite excluded-document thirteen-prefix qualifier")
    val parent = _primary.resolve("target/sm-workflow/work/native-cli")
    require(root.isAbsolute && root.normalize == root && root.getParent == parent &&
      Files.isDirectory(root) && root.toRealPath() == root, "Select the same physical isolated prefix episode")
    val config = parse(Files.readString(root.resolve(".textus/config.json"))).fold(
      error => throw new AssertionError(error.message), identity)
    val raw = config.hcursor.get[String]("sm-workflow.runtime.definition").fold(
      error => throw new AssertionError(error.message), identity)
    val host = _take(ThreeWorkflowRuntimeParameters.decodeDefinitionC(parse(raw).fold(
      error => throw new AssertionError(error.message), identity)), "Retained normal two-Step prefix host")
    val repository = root.resolve("repository")
    val imported = _take(GoalPhaseDocumentPlan.decodeC(Files.readString(repository.resolve("verification-inputs/phase.md")),
      Files.readString(repository.resolve("verification-inputs/checklist.md"))), "Retained actual tiny Phase and checklist")
    val plan = imported.plan
    val documentpaths = Vector("verification-inputs/phase.md", "verification-inputs/checklist.md")
    val source = "src/main/scala/HistoryExample.scala"
    val prefixpaths = (1 to prefixSize).map(index => "src/main/scala/ARecovery" + index + ".scala").toVector :+ source
    val paths = prefixpaths ++ (if (documentInputsOwned) documentpaths else Vector.empty[String])
    val firstpaths = Vector(source) ++ (if (documentInputsOwned) documentpaths else Vector.empty[String])
    val declaration = _take(GoalPhaseDocumentSource.decodeDeclarationC(Files.readString(root.resolve("goal-plan.json"))),
      "Retained literal document source declaration")
    require(host.target.root == repository.toString && repository.toRealPath() == repository &&
      host.goal.input.repositoryIdentity == "smwf-p61-cli-source-history" && host.goal.candidatePaths == paths &&
      plan.repository == host.goal.input.repositoryIdentity && plan.steps.map(_.identity) == Vector("step-1", "step-2") &&
      plan.steps.head.ownedPaths == firstpaths && plan.steps(1).ownedPaths == paths &&
      plan.steps.forall(step => step.checks == Vector("test") && documentpaths.forall(path =>
        step.ownedPaths.contains(path) == documentInputsOwned)) &&
      (documentInputsOwned || (host.goal.input.phaseIdentity == "1" && plan.phase == "1" &&
        plan.phaseChecks == Vector("test") && plan.repairLimit == 1 &&
        Files.isRegularFile(repository.resolve(".git/info/exclude")) &&
        Files.readString(repository.resolve(".git/info/exclude")).linesIterator.map(_.trim).contains("/verification-inputs/"))) &&
      declaration == GoalPhaseDocumentSource.Source(documentpaths.head, documentpaths(1)) &&
      Files.isRegularFile(root.resolve("workflow.sqlite")) && Files.isRegularFile(root.resolve(".textus/assembly.yaml")),
      "Reopen only the exact document-owning or explicitly selected excluded-document source-history host")
    val logs = Files.list(root.resolve("logs"))
    val indices = try logs.iterator().asScala.toVector.flatMap(path =>
      path.getFileName.toString.takeWhile(_.isDigit).toIntOption) finally logs.close()
    val next = indices.maxOption.getOrElse(0) + 1
    require(next > 0 && !Files.exists(root.resolve(s"logs/$next.stdout.json")) &&
      !Files.exists(root.resolve(s"logs/$next.stderr")), "Reopened calls require unused output indices")
    val scenario = new Scenario(root, host, plan, None, Some(TypedSbtHostPlanFixture.normalExecutable),
      startingLogIndex = next, sourceHistory = true)
    if (!documentInputsOwned) scenario.retrieve(root.resolve("target/sm-workflow/tasks/source-history-document-task"))
    scenario
  }

  private def _host_files(scenario: Scenario, resourceroots: Vector[Path], bootstrapselectedinput: Boolean,
    httpmethods: Option[Vector[String]], denygit: Boolean, mappedexecution: Option[(Json, Json)]): Unit = {
    import io.circe.syntax.*
    import org.simplemodeling.textus.smworkflow.preparation.NativeGoalStartInput
    val root = scenario.root
    val host = scenario.host
    Files.createDirectories(Path.of(host.target.root))
    val inputfile = root.resolve("goal-input.json")
    val planfile = root.resolve("goal-plan.json")
    Files.writeString(inputfile, host.goal.input.asJson.noSpaces)
    val selectedplan = if (scenario.documentRevision) Json.obj(
      "schemaVersion" -> Json.fromString(GoalPhaseDocumentSource.declarationSchema),
      "phasePath" -> Json.fromString("docs/phase.md"), "checklistPath" -> Json.fromString("docs/checklist.md"))
      else scenario.plan.asJson
    Files.writeString(planfile, selectedplan.noSpaces)
    val seed = root.resolve("selected-input.json")
    if (bootstrapselectedinput) {
      val prepared = NativeGoalStartInput.prepareC(Map("input" -> inputfile.toUri.toASCIIString,
      "plan" -> planfile.toUri.toASCIIString, "selection-id" -> "native-goal-selection", "participant" -> _participant,
      "origin" -> "ExplicitHuman", "idempotency-key" -> "native-specification-input",
      "selection-collection" -> "entity:smworkflow.cli.goal_selection",
      "plan-collection" -> "entity:smworkflow.cli.goal_plans"), reference => Consequence(Files.readString(Path.of(URI.create(reference)))))
      Files.writeString(seed, _take(prepared.flatMap(_.toJsonStringC), "Explicit selected Goal input and Plan"))
    }
    val readroots = (resourceroots ++ Option.when(!bootstrapselectedinput || mappedexecution.nonEmpty)(root)).distinct
    val httpplan = for {
      port <- scenario.port
      methods <- httpmethods
    } yield {
      val origin = s"http://127.0.0.1:$port"
      "textus.subsystem.http-execution.plan" -> Json.obj(
        "schema" -> Json.fromString("cncf.runtime-http-execution.v1"),
        "baseUrl" -> Json.fromString(origin + "/"),
        "limits" -> Json.obj("connectTimeoutMillis" -> Json.fromInt(1000),
          "readTimeoutMillis" -> Json.fromInt(10000), "responseBytes" -> Json.fromLong(1048576L)),
        "grants" -> Json.arr(Json.obj("componentId" -> Json.fromString(BuiltinComponentIdentity.CLIENT.name),
          "origins" -> Json.arr(Json.fromString(origin)),
          "methods" -> Json.fromValues(methods.map(Json.fromString))))).noSpaces
    }
    val persistence = Map("store-name" -> "workflow", "store-identity" -> "native-cli",
      "migration-policy" -> "v1", "retention-policy" -> "v1", "lease-policy" -> "v1",
      "instance-collection" -> ThreeWorkflowNormalHostFixture.collection("instances"),
      "continuation-collection" -> ThreeWorkflowNormalHostFixture.collection("continuations"))
      .map((key, value) => ("sm-workflow.goal-phase.persistence." + key) -> value)
    val componentfile = if (sys.props.contains("smworkflow.spec.installedCommand"))
      sys.props.get("smworkflow.spec.componentFile").map { value =>
        val path = Path.of(value)
        require(path.isAbsolute && path.normalize == path && Files.isRegularFile(path),
          "Select an explicit absolute normalized existing component CAR for the installed fixture")
        "textus.component.file" -> path.toString
      }.toVector else Vector.empty
    val values = ThreeWorkflowNormalHostFixture.values(root) ++ persistence ++ componentfile ++ Map(
      ThreeWorkflowRuntimeParameters.completionPolicy.name -> GoalPhasePostCompletionSync.strictPolicy,
      "sm-workflow.runtime.definition" -> ThreeWorkflowRuntimeParameters.encode(host).noSpaces,
      "textus.subsystem.user-mode" -> "standalone", "textus.datastore.kind" -> "sqlite",
      "textus.datastore.path" -> root.resolve("workflow.sqlite").toString,
      "textus.subsystem.storage.plan" -> ThreeWorkflowNormalHostFixture.storagePlan.noSpaces,
      "textus.subsystem.process-execution.plan" -> _process_plan(root, host, denygit, scenario._sbt_repair,
        scenario.repairContinuation, scenario.sbtDiagnosticBytes).noSpaces,
      "textus.server.host" -> "127.0.0.1",
      "textus.server.port-assignment-file" -> root.resolve("server-port-assignments.json").toString) ++
      Option.when(bootstrapselectedinput)("textus.import.data.file" -> seed.toString).toVector ++
      mappedexecution.toVector.flatMap { (mapping, origin) => Vector(
        "workflow.execution.profiles" -> mapping.noSpaces, "sm-workflow.execution.origin" -> origin.noSpaces)
      } ++
      httpplan.toVector ++
      scenario.port.toVector.map(port => "textus.server.port" -> port.toString) ++
      Option.when(scenario.sbtDiagnosticBytes == 1500000)("textus.resource.read.max-bytes" -> "16777216").toVector ++
      Option.when(readroots.nonEmpty)("textus.resource.url.file.roots" ->
        readroots.map(_.toAbsolutePath.normalize.toString).mkString(",")).toVector
    val directory = Files.createDirectories(root.resolve(".textus"))
    val config = Json.obj(values.toVector.sortBy(_._1).map((key, value) => key -> Json.fromString(value))*)
    // These retained-history fixtures specify the independently authorized Step path.
    Files.writeString(directory.resolve("config.json"), config.mapObject(_.add(
      ThreeWorkflowRuntimeParameters.plannedStepCommits.name, Json.False)).noSpaces)
    Files.writeString(directory.resolve("assembly.yaml"),
      s"""subsystem: native-workflow-cli
        |components:
        |  - namespace: org.simplemodeling.textus
        |    id: SmWorkflow
        |    version: $componentVersion
        |security:
        |  authentication:
        |    convention: enabled
        |    fallback_privilege: disabled
        |    local_subject:
        |      id: participant
        |      roles: [user]
        |      capabilities: [user]
        |      security_level: user
        |config:
        |  textus.subsystem.user-mode: standalone
        |""".stripMargin)
    scenario.enablePreparedImportRetention()
  }
  private def _process_plan(root: Path, host: ThreeWorkflowRuntimeParameters.Definition, denygit: Boolean,
    sbtrepair: Option[Path], repaircontinuation: Boolean = false, sbtdiagnosticbytes: Int = 0): Json = {
    val large = sbtdiagnosticbytes == 1500000
    val target = Programs.Target(Path.of(host.target.root), host.target.localBranch, host.target.remote,
      host.target.remoteBranch, host.target.endpoint)
    val observations = TypedGitHostPlanFixture.observations
    val denied = if (denygit) observations.map(kind => TypedGitHostPlanFixture.capability(kind)).toSet else Set.empty[String]
    sbtrepair match {
      case None => TypedGitHostPlanFixture.plan(target, kinds = observations, denied = denied)
      case Some(executable) =>
        val git = TypedGitHostPlanFixture.plan(target,
          kinds = observations ++ Vector(GitOperationKind.IndexTree, GitOperationKind.PendingPaths, GitOperationKind.PendingDiff) ++
            Option.when(repaircontinuation || large)(GitOperationKind.CommitMetadata),
          goalPaths = host.goal.candidatePaths,
          goalMessages = if (repaircontinuation) Vector("Complete selected continuation Step 1",
            "Complete selected continuation Step 2") else if (large) Vector("Complete selected continuation Step 1")
            else Vector.empty, denied = denied,
          goalSelections = if (repaircontinuation) Vector(host.goal.candidatePaths,
            Vector("docs/phase.md") ++ Option.when(host.goal.candidatePaths.contains("docs/checklist.md"))("docs/checklist.md"))
            else if (large) Vector(host.goal.candidatePaths) else Vector.empty)
        TypedSbtHostPlanFixture.plan(root, executable, Vector(1), Some(git),
          stdoutBytes = if (large) 2097152 else 131072, stderrBytes = if (large) 131072 else 16384)
    }
  }
  private def _available_port(): Int = {
    val socket = new ServerSocket()
    try {
      socket.setReuseAddress(false)
      socket.bind(new InetSocketAddress("127.0.0.1", 0))
      socket.getLocalPort
    } finally socket.close()
  }
  private def _http_ready(port: Int): Boolean = {
    val connection = URI.create(s"http://127.0.0.1:$port/").toURL.openConnection().asInstanceOf[HttpURLConnection]
    try {
      connection.setConnectTimeout(500)
      connection.setReadTimeout(500)
      connection.setInstanceFollowRedirects(false)
      val code = connection.getResponseCode
      val stream = if (code >= 400) connection.getErrorStream else connection.getInputStream
      if (stream != null) stream.close()
      code >= 200 && code < 500
    } catch { case NonFatal(_) => false }
    finally connection.disconnect()
  }
  private def _stop(process: Process, terminationgracemillis: Long = 5000L): Unit = {
    require(terminationgracemillis > 0, "Owned process termination grace must be positive")
    val grace = Math.multiplyExact(terminationgracemillis, 1000000L)
    var interrupted = Thread.interrupted()
    def _reap_(timeout: Long): Boolean = {
      val deadline = System.nanoTime() + timeout
      var remaining = deadline - System.nanoTime()
      while (process.isAlive && remaining > 0) {
        try process.waitFor(remaining, TimeUnit.NANOSECONDS)
        catch { case _: InterruptedException => interrupted = true }
        remaining = deadline - System.nanoTime()
      }
      !process.isAlive
    }
    try {
      if (process.isAlive) process.destroy()
      if (!_reap_(grace)) {
        process.destroyForcibly()
        if (!_reap_(TimeUnit.SECONDS.toNanos(5))) throw new AssertionError("Owned process could not be reaped: " + process.pid())
      }
    } finally {
      Vector(process.getInputStream, process.getErrorStream, process.getOutputStream).foreach { stream =>
        try stream.close()
        catch { case NonFatal(_) => () }
      }
      if (interrupted) Thread.currentThread().interrupt()
    }
  }
  private def _take[A](value: Consequence[A], clue: => String): A = value match {
    case Consequence.Success(result) => result
    case other => throw new AssertionError(s"$clue\n$other")
  }
}
