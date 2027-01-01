package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermission
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner, AiRunnerSocketSet}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.datatype.EntityCollectionId
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.preparation.{NativeCommitStartInput, NativeReviewPreparation, NativeStandaloneFixStartInput}
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import RepositorySyncManagedGitObservation as G
import StandaloneFixExecution as S
import StandaloneFixExecution.given

/** Public commit starts over isolated real repositories. Review verdicts are
  * specification-owned results of a separate worker or an offline provider. No
  * external AI, SBT or network runs, and the local bare remote must never move.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class CommitExistingWorkflowSpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _guide = "docs/guide.md"
  private val _other = "docs/other.md"
  private val _notes = "docs/notes.md"
  private val _reviewer = "specification-independent-reviewer"
  private val _message = "Explain the selected behavior"
  private val _removed = "docs/old/removed.md"
  private val _script = "docs/run.sh"
  private val _set = "docs/set"
  private val _paths = Vector(_guide, _removed, _script, _set)

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val target = Programs.Target(root.resolve("repository"), "main", "origin", "main", root.resolve("upstream.git").toString)
    if (scenario.startsWith("Fix")) TypedGitHostPlanFixture.plan(target, goalPaths = goal.candidatePaths)
    else if (scenario.startsWith("CommitCheck")) _with_test_check(root, TypedGitHostPlanFixture.repositoryPlan(target))
    else TypedGitHostPlanFixture.repositoryPlan(target)
  }

  /** The configured "test" check runs as a real SBT process in the temporary repository. */
  private def _with_test_check(root: Path, repository: Json): Json = {
    val sbt = TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(1))
    def _array_(plan: Json, name: String): Vector[Json] = plan.hcursor.get[Vector[Json]](name).toOption.getOrElse(Vector.empty)
    def _capabilities_(plan: Json): Vector[Json] =
      _array_(plan, "grants").flatMap(_.hcursor.get[Vector[Json]]("capabilities").toOption.getOrElse(Vector.empty))
    repository.mapObject(fields => Vector("workspaces", "workspaceGrants").foldLeft(fields)((value, name) =>
        value.add(name, Json.fromValues(_array_(repository, name) ++ _array_(sbt, name))))
      .add("sbtPrograms", Json.fromValues(_array_(sbt, "sbtPrograms")))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(SmWorkflowComponent.componentId.name),
        "capabilities" -> Json.fromValues(_capabilities_(repository) ++ _capabilities_(sbt))))))
  }

  private def _take[A](result: Consequence[A]): A = result match {
    case Consequence.Success(value) => value
    case other => fail("Commit workflow fixture failed: " + other)
  }
  private def _refusal(result: Consequence[?]): String = result match {
    case Consequence.Failure(conclusion) => conclusion.displayMessage
    case other => fail("Expected a refusal: " + other)
  }

  /** Independent observation of the fixture repository, outside the product. */
  private def _git(directory: Path, arguments: String*): String = {
    val builder = new ProcessBuilder(("/usr/bin/git" +: "--no-optional-locks" +: "-C" +: directory.toString +: arguments)*)
      .redirectErrorStream(true)
    val process = builder.start()
    val text = new String(process.getInputStream.readAllBytes(), UTF_8)
    withClue(text)(process.waitFor() shouldBe 0)
    text
  }

  private final class Episode(val root: Path, call: (String, List[Property]) => Consequence[V.StandaloneFixView],
    prepare: (Setup => Consequence[Unit]) => Unit) {
    val repository: Path = root.resolve("repository")
    def core(task: Setup => Consequence[Unit]): Unit = prepare(task)
    def write(path: String, text: String): Unit = {
      Files.createDirectories(repository.resolve(path).getParent)
      Files.writeString(repository.resolve(path), text)
    }
    def read(path: String): String = Files.readString(repository.resolve(path))
    def stage(path: String): Unit = _take(_run_setup_command_(Vector("-C", repository.toString, "add", "--", path)))
    def commitAll(message: String): Unit = {
      _take(_run_setup_command_(Vector("-C", repository.toString, "add", "--all")))
      _take(_run_setup_command_(Vector("-C", repository.toString, "-c", "user.name=Fixture",
        "-c", "user.email=fixture@example.invalid", "commit", "-m", message)))
    }
    def executable(path: String): Unit = {
      val file = repository.resolve(path)
      val modes = Files.getPosixFilePermissions(file)
      modes.add(PosixFilePermission.OWNER_EXECUTE)
      Files.setPosixFilePermissions(file, modes)
    }
    /** Delete one specification-owned directory of this temporary repository. */
    def deleteDirectory(path: String): Unit = {
      val directory = repository.resolve(path)
      if (Files.exists(directory)) {
        val files = Files.walk(directory)
        try files.sorted(java.util.Comparator.reverseOrder[Path]()).forEach(file => Files.delete(file)) finally files.close()
      }
    }
    def head: String = _git(repository, "rev-parse", "HEAD").trim
    def remote: String = _git(root.resolve("upstream.git"), "rev-parse", "refs/heads/main").trim
    def status: String = _git(repository, "status", "--porcelain=v1", "--untracked-files=all")
    def committedPaths: Vector[String] =
      _git(repository, "diff-tree", "--no-commit-id", "--name-only", "-r", "HEAD").linesIterator.toVector
    def blob(revision: String, path: String): String = _git(repository, "show", revision + ":" + path)

    private def _select(record: Record): Unit = prepare { setup =>
      val row = record.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
      setup.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id")))
    }
    private def _options(name: String): Map[String, String] = Map("input" -> "adopted.json", "selection-id" -> (name + "-selection"),
      "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> (name + "-start"),
      "selection-collection" -> "entity:smworkflow.cli.goal_selection")
    private def _start(operation: String, input: Any, name: String): Consequence[V.StandaloneFixView] =
      call(operation, List(Property("input", input, None), Property("selectionId", name + "-selection", None),
        Property("participant", "participant", None), Property("idempotencyKey", name + "-start", None)))

    def startCommitC(route: String, name: String, path: String = _guide,
      reference: V.WorkflowArtifactReference = V.WorkflowArtifactReference("adopted-request", "1"),
      checks: Vector[String] = Vector.empty): Consequence[V.StandaloneFixView] = {
      val input = V.CommitExistingInput("sm-workflow", name, "Commit the existing guide change", _message,
        NonEmptyVector.of(path), checks, Vector("compile", "full-test"), NonEmptyVector.of("behavior"),
        NonEmptyVector.of(reference), "documentation")
      _select(_take(NativeCommitStartInput.prepareC(route, _options(name), _ => input.toRecord().toJsonStringC)))
      _start(if (route == CommitExisting.directRoute) "startDirectCommit" else "startReviewedCommit", input, name)
    }
    def startFixC(name: String): Consequence[V.StandaloneFixView] = {
      val adopted = V.StandaloneFixInput("sm-workflow", name, "Repair only the guide", NonEmptyVector.of(_guide),
        NonEmptyVector.of("test"), NonEmptyVector.of("behavior"),
        NonEmptyVector.of(V.WorkflowArtifactReference("adopted-request", "1")), false, "documentation", "off", 10, None, compatibilityReview = None)
      _select(_take(NativeStandaloneFixStartInput.prepareC(_options(name), _ => adopted.toRecord().toJsonStringC)))
      _start("startStandaloneFix", adopted, name)
    }
    def advanceC(session: String): Consequence[V.StandaloneFixView] =
      call("advanceStandaloneFix", List(Property("sessionId", session, None)))
    def advance(session: String): V.StandaloneFixView = _take(advanceC(session))
    /** Ordinary Advance until the request ends or asks for work. */
    def advanceToEnd(session: String): V.StandaloneFixView =
      Iterator.iterate(advance(session))(view => if (view.kind == "Terminal" || view.work.nonEmpty) view else advance(session))
        .take(6).find(view => view.kind == "Terminal" || view.work.nonEmpty)
        .getOrElse(fail("The commit request did not end within six Advance calls"))
    /** One line for each real check process. */
    def checkRuns: Int = {
      val file = root.resolve("sbt-executions.txt")
      if (Files.exists(file)) Files.readAllLines(file).size else 0
    }
    /** A source document of the base commit that the shared route can read. */
    def source: V.WorkflowArtifactReference =
      V.WorkflowArtifactReference(repository.toRealPath().resolve(_other).toUri.toString, head)
    /** The retained state of the Session, optionally replaced as an interrupted runtime left it. */
    def retained(session: String, change: BoundedWorkRuntime.Payload => Option[BoundedWorkRuntime.Payload] = _ => None):
        BoundedWorkRuntime.Payload = {
      var actual = Option.empty[BoundedWorkRuntime.Payload]
      prepare { call =>
        val settings = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
          "sm-workflow", repository.toString, "main", _paths, Vector.empty, None, None, None, None, None)
        for {
          definition <- StandaloneFixRuntimeCatalog.loadC()
          store <- StandaloneFixNativeRun.storageC(settings, definition, call.core)
          instances <- store.bindInstancesC()(using call.core.executionContext)
          found <- instances.loadC(InstanceIdentity(session))(using call.core.executionContext)
          record = found.get
          // Issuing work can follow the checkpoint that an Advance saved.
          value <- (record.revision.value to (record.revision.value - 3).max(1L) by -1L).iterator.map(number =>
            StandaloneFixNativeRun.loadPayloadC(store, session, number, call.core)).find(_.isSuccess)
            .getOrElse(StandaloneFixNativeRun.loadPayloadC(store, session, record.revision.value, call.core))
          _ <- change(value).fold(Consequence.unit)(next =>
            StandaloneFixNativeRun.saveC(settings, store, record, next, call.core).map(_ => ()))
        } yield { actual = Some(value); () }
      }
      actual.get
    }
    /** The outcome that the host archived for the end of this request. */
    def archivedOutcomes(session: String): Vector[String] = {
      val config = io.circe.parser.parse(Files.readString(root.resolve(".textus/config.json"))).toOption.get
      val policy = _take(CommonEvidence.decodePolicyC(io.circe.parser.parse(
        config.hcursor.get[String](CommonEvidence.declaration.name).toOption.get).toOption.get))
      val references = retained(session).state.evidenceReferences.map(_.identity).filter(CommonEvidence.validIdentity)
      var actual = Vector.empty[String]
      prepare(call => references.foldLeft(Consequence.success(Vector.empty[String])) { (prior, identity) => for {
        values <- prior
        loaded <- CommonEvidence.loadedC(CommonEvidence.storage(call.core, policy), identity)
      } yield values ++ loaded.toVector.map(_._1.source).filter(_.output == "completion").map(_.actionOutcome) }
        .map { values => actual = values; () })
      actual
    }
    def work(view: V.StandaloneFixView): S.Work =
      GoalPhaseNativeMetadata.normalizePublicJson(io.circe.parser.parse(_take(view.work.get.toJsonStringC)).toOption.get)
        .toOption.get.as[S.Work].fold(error => fail(error.message), identity)
    def stageOf(view: V.StandaloneFixView): String = view.state.flatMap(_.getString("stage")).getOrElse(fail("State has no stage"))

    /** The reviewer is a separate specification-owned worker with admitted host evidence. */
    def reviewC(issued: V.StandaloneFixView, outcome: String, name: String): Consequence[V.StandaloneFixView] = {
      val role = work(issued).operatingProfile.flatMap(_.dispatchDecision).getOrElse(fail("Review has no dispatch decision")).role
      val reference = V.WorkflowArtifactReference(name, "1")
      val result = V.StandaloneFixWorkResult(outcome, "Specification review of the supplied candidate",
        if (outcome == "repair") Vector("The guide contradicts the selected behavior") else Vector.empty,
        NonEmptyVector.of(V.StandaloneFixCondition("behavior", outcome == "accept", "Reviewed against the supplied candidate")),
        if (outcome == "decision-needed") Vector("The expected behavior is not established") else Vector.empty, None, None, Vector.empty)
      val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some(_reviewer), None,
        Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", _reviewer, role)))
      prepare(setup => for {
        prepared <- NativeReviewPreparation.standaloneC(issued.reviewContext.get, result, reference, evidence,
          "normal-development-host", setup.executionContext.clock.instant().minusSeconds(1))
        _ <- setup.createC("host_evidence", prepared.recordIdentity, prepared.record)
      } yield ())
      call("submitStandaloneFixWorkResult", List(Property("sessionId", issued.sessionId, None),
        Property("issuedWorkContext", issued.issuedWorkContext.get, None), Property("result", result, None),
        Property("resultReference", reference, None), Property("executionEvidence", evidence, None)))
    }
  }

  private enum Route { case Local, Daily, Declined }
  /** An offline provider behind the ordinary shared dispatch. It returns one review verdict. */
  private final class Provider(route: Route, outcome: String) extends AiRunner {
    val requests = scala.collection.mutable.ArrayBuffer.empty[Map[String, String]]
    val prompts = scala.collection.mutable.ArrayBuffer.empty[String]
    def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
      Consequence.operationInvalid("The commit review fixture supports structured records only")
    def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
      Consequence.operationInvalid("The commit review fixture supports structured records only")
    def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
      val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
      val id = wire.get[String]("id").toOption.get
      requests += request.metadata
      prompts += _take(request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
        .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get())
      val base = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> id) ++
        wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _) ++
        wire.get[String]("thinkingModel").toOption.map("ai.task.thinking_model" -> _)
      def _attempt_(name: String, kind: String, disposition: String, extra: (String, Json)*): Json =
        Json.obj((Vector("attempt_id" -> Json.fromString(id + ":" + name), "route" -> Json.fromString(kind),
          "disposition" -> Json.fromString(disposition)) ++ extra)*)
      def _routes_(active: Option[String], attempts: Json*): String = Json.obj(
        "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"), "request_id" -> Json.fromString(id),
        "work_identity" -> Json.fromString(wire.get[String]("workIdentity").toOption.get),
        "active_attempt_id" -> active.fold(Json.Null)(name => Json.fromString(id + ":" + name)),
        "attempts" -> Json.fromValues(attempts)).noSpaces
      val refused = _attempt_("local", "local-ollama", "declined", "reason" -> Json.fromString("no-verified-candidate"))
      if (route == Route.Declined)
        Consequence.success(AiRecordResponse(Record.empty, None, base ++ Map("ai.task.disposition" -> "api-declined",
          "ai.task.reason" -> "known-exhausted", "ai.task.route_attempts" -> _routes_(None, refused,
            _attempt_("daily", "openai-daily", "declined", "reason" -> Json.fromString("known-exhausted"))))))
      else {
        val local = route == Route.Local
        val model = if (local) "fixture-local" else "gpt-6-astra"
        val observed = Map("ai.execution.provider" -> (if (local) "ollama" else "openai"), "ai.execution.model" -> model) ++
          (if (local) Map.empty else Map("ai.usage.reservation_basis" -> "verified-daily-reservation",
            "ai.provider.http.request-id" -> ("req_commit_review_" + requests.size)))
        val receipt = Json.obj(observed.toVector.map((key, value) => key -> Json.fromString(value))*)
        val completed = _attempt_(if (local) "local" else "daily", if (local) "local-ollama" else "openai-daily",
          "completed", "receipt" -> receipt)
        val record = Record.dataAuto("outcome" -> outcome, "summary" -> "Specification-owned review of the selected change",
          "findings" -> (if (outcome == "repair") Vector("The guide contradicts the selected behavior") else Vector.empty[String]),
          "conditions" -> Vector(Record.dataAuto("identity" -> "behavior", "satisfied" -> (outcome == "accept"),
            "detail" -> "Reviewed against the supplied candidate")), "unresolvedQuestions" -> Vector.empty[String])
        Consequence.success(AiRecordResponse(record, Some(model), base ++ observed ++ Map("ai.task.disposition" -> "api-completed",
          "ai.usage.input_tokens" -> "21", "ai.usage.output_tokens" -> "8",
          "ai.task.route_attempts" -> (if (local) _routes_(Some("local"), completed) else _routes_(Some("daily"), refused, completed)))))
      }
    }
  }

  private def _install(component: Component, provider: Provider): Unit = {
    val identity = ComponentId("org.example.CommitReviewAi")
    val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
      val created = new AiRunnerSocketSet {}
      component.withPort(Component.Port.input(created).orElse(component.port))
      created
    }
    socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](provider,
      SpiMemberMetadata("ai-runner", identity.name, ComponentInstanceId.default(identity),
        capabilities = Set("textus-ai.generic-dispatch.v1", "textus-ai.phase-25.4-routing.v1"), isDefault = true))))
  }

  /** The shared route retains the source document that it sends for review. */
  private def _evidence(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Map[String, String] = {
    Files.createDirectories(root.resolve("repository"))
    val path = Files.createDirectories(root.resolve("evidence")).toRealPath()
    val collection = EntityCollectionId("smworkflow", "cli", "commit_review_evidence").print
    val component = Json.fromString(SmWorkflowComponent.componentId.name)
    val workspace = Json.fromString("commit-review-evidence")
    def _added_(fields: io.circe.JsonObject, name: String, value: Json): io.circe.JsonObject =
      fields.add(name, Json.fromValues(fields(name).get.asArray.get :+ value))
    val storage = ThreeWorkflowNormalHostFixture.storagePlan.mapObject(fields => _added_(fields, "records", Json.obj(
      "componentId" -> component, "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection))))
    val process = process_plan(root, scenario, goal).mapObject(fields => _added_(_added_(fields, "workspaces",
      Json.obj("identity" -> workspace, "root" -> Json.fromString(path.toString))), "workspaceGrants",
      Json.obj("componentId" -> component, "workspaceId" -> workspace, "access" -> Json.fromString("manage"))))
    Map(CommonEvidence.declaration.name -> Json.obj("schemaVersion" -> Json.fromString(CommonEvidence.schemaVersion),
      "storeName" -> Json.fromString("workflow"), "collection" -> Json.fromString(collection),
      "hostIdentity" -> Json.fromString("spec-host"), "workspaceIdentity" -> workspace,
      "directory" -> Json.fromString("entries")).noSpaces,
      "textus.subsystem.storage.plan" -> storage.noSpaces, "textus.subsystem.process-execution.plan" -> process.noSpaces)
  }

  private def _episode(scenario: String, parameters: Map[String, String] = Map.empty, retain: Boolean = false,
    provider: Option[Provider] = None)(task: Episode => Unit): Unit = {
    val root = Files.createTempDirectory(
      Files.createDirectories(Path.of("target/sm-workflow/work/commit-existing").toAbsolutePath), "episode-").toRealPath()
    val host = ThreeWorkflowNormalHostFixture.definition(root)
    val goal = host.goal.copy(candidatePaths = if (scenario.startsWith("Fix")) Vector(_guide) else _paths)
    _with_runtime_(root, scenario, Some(host.copy(goal = goal)),
      hostParameters = BoundedWorkExecutionAdmissionFixture.logicalParameters ++ parameters ++
        (if (retain) _evidence(root, scenario, goal) else Map.empty[String, String])) { (owner, component, actor, prepare) =>
      provider.foreach(_install(component, _))
      prepare(_.setupC(_setup_commands_(root, scenario).size))
      val episode = new Episode(root, (operation, properties) => owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "StandaloneFixService", operation = operation, properties = properties), actor)
        .map(read_value[V.StandaloneFixView]), prepare)
      if (scenario.startsWith("CommitCheck")) TypedSbtHostPlanFixture.build(root, true)
      Vector(_guide, _other, _notes).foreach(path => episode.write(path, "original " + path + "\n"))
      episode.commitAll("shared original documents")
      task(episode)
    }
  }

  /** One staged, one unstaged and one untracked change outside the selection. */
  private def _unrelated(episode: Episode): Unit = {
    episode.write(_other, "staged elsewhere\n")
    episode.stage(_other)
    episode.write(_other, "staged elsewhere\nand edited again\n")
    episode.write(_notes, "unstaged elsewhere\n")
    episode.write("scratch.txt", "untracked elsewhere\n")
  }
  private def _unrelated_kept(episode: Episode): Unit = {
    episode.status shouldBe s" M $_notes\nMM $_other\n?? scratch.txt\n"
    _git(episode.repository, "show", ":" + _other) shouldBe "staged elsewhere\n"
    episode.read(_other) shouldBe "staged elsewhere\nand edited again\n"
    episode.read(_notes) shouldBe "unstaged elsewhere\n"
    episode.read("scratch.txt") shouldBe "untracked elsewhere\n"
  }

  "The direct commit start" should {
    "commit only the selected change with the supplied message and without review" in {
      _episode("CommitDirect") { episode =>
        Given("a selected change among staged, unstaged and untracked unrelated work")
        episode.write(_guide, "explained guide\n")
        _unrelated(episode)
        val base = episode.head
        val remote = episode.remote
        When("the direct start is advanced once")
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "direct-commit"))
        val completed = episode.advance(started.sessionId)
        Then("one commit holds the selected path and the exact supplied message")
        completed.kind shouldBe "Terminal"
        episode.stageOf(completed) shouldBe "Completed"
        completed.work shouldBe None
        episode.head should not be base
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
        _git(episode.repository, "log", "-1", "--format=%B").trim shouldBe _message
        episode.committedPaths shouldBe Vector(_guide)
        episode.blob("HEAD", _guide) shouldBe "explained guide\n"
        And("unrelated work and the remote are unchanged")
        _unrelated_kept(episode)
        episode.remote shouldBe remote
        And("the result says what was not reviewed and not executed")
        completed.message should include ("without AI review")
        completed.message should include ("No check was executed")
        completed.message should include ("Not executed: compile, full-test")
        And("another Advance returns the same commit")
        val head = episode.head
        episode.stageOf(episode.advance(started.sessionId)) shouldBe "Completed"
        episode.head shouldBe head
      }
    }

    "create no commit when the selection has no change" in {
      _episode("CommitEmpty") { episode =>
        _unrelated(episode)
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "empty-commit"))
        episode.stageOf(episode.advance(started.sessionId)) shouldBe "NoChange"
        episode.head shouldBe base
        _unrelated_kept(episode)
      }
    }

    "be refused when the host requires review" in {
      _episode("CommitPolicy", Map(CommitExisting.reviewPolicy.name -> CommitExisting.reviewRequired)) { episode =>
        episode.write(_guide, "explained guide\n")
        val base = episode.head
        _refusal(episode.startCommitC(CommitExisting.directRoute, "refused-direct")) should include ("requires review")
        And("the reviewed start remains available and issues the review")
        val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "required-review"))
        episode.work(episode.advance(started.sessionId)).kind shouldBe "Review"
        episode.head shouldBe base
      }
    }

    "refuse an installed hook that the typed commit would not run" in {
      _episode("CommitHook") { episode =>
        episode.write(_guide, "explained guide\n")
        Files.createDirectories(episode.repository.resolve(".git/hooks"))
        Files.writeString(episode.repository.resolve(".git/hooks/pre-commit"), "#!/bin/sh\nexit 1\n")
        val base = episode.head
        _refusal(episode.startCommitC(CommitExisting.directRoute, "hooked-commit")) should include ("pre-commit")
        episode.head shouldBe base
      }
    }

    "commit a deletion whose directory is gone, in a repository without a hook directory" in {
      _episode("CommitDeletion") { episode =>
        Given("the only file of a directory is deleted with that directory")
        episode.write(_removed, "obsolete\n")
        episode.commitAll("obsolete document")
        episode.deleteDirectory("docs/old")
        episode.deleteDirectory(".git/hooks")
        val base = episode.head
        When("the deletion is committed")
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "deleted-file", _removed))
        episode.stageOf(episode.advance(started.sessionId)) shouldBe "Completed"
        Then("the commit contains only the deletion")
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
        episode.committedPaths shouldBe Vector(_removed)
        _git(episode.repository, "ls-tree", "-r", "--name-only", "HEAD").linesIterator.toVector should not contain _removed
        episode.status shouldBe ""
      }
    }

    "refuse a file mode change instead of dropping it" in {
      _episode("CommitMode") { episode =>
        Given("a new executable file and an edited file that became executable")
        episode.write(_script, "#!/bin/sh\nexit 0\n")
        episode.executable(_script)
        episode.write(_guide, "explained guide\n")
        episode.executable(_guide)
        val base = episode.head
        Then("neither is committed without its mode")
        Vector(_script, _guide).foreach { path =>
          val started = _take(episode.startCommitC(CommitExisting.directRoute, "mode-" + path.replaceAll("[^a-z]", "-"), path))
          _refusal(episode.advanceC(started.sessionId)) should include ("file mode change cannot be committed: " + path)
        }
        And("a mode change without a content change is refused as well")
        episode.write(_guide, "original " + _guide + "\n")
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "mode-only"))
        _refusal(episode.advanceC(started.sessionId)) should include ("file mode change cannot be committed: " + _guide)
        episode.head shouldBe base
      }
    }

    "commit every kind of ordinary file in one selected directory" in {
      _episode("CommitDirectory") { episode =>
        Given("a directory with an executable script and a document without a final newline")
        val script = _set + "/run.sh"
        val document = _set + "/plain.md"
        val named = _set + "/説明 書.md"
        val empty = _set + "/empty.md"
        episode.write(script, "#!/bin/sh\nexit 0\n")
        episode.executable(script)
        episode.write(document, "first\nlast")
        episode.commitAll("directory")
        And("edits of both, an empty new file, a new file with a space and Japanese characters, and unrelated work")
        episode.write(script, "#!/bin/sh\nexit 1\n")
        episode.write(document, "changed\nlast")
        episode.write(empty, "")
        episode.write(named, "説明\n")
        episode.write(_notes, "unstaged elsewhere\n")
        val base = episode.head
        When("the directory is committed directly")
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "directory", _set))
        val completed = episode.advance(started.sessionId)
        episode.stageOf(completed) shouldBe "Completed"
        completed.message should include ("without AI review as commit " + episode.head)
        Then("exactly those four files are committed with their content and mode")
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
        _git(episode.repository, "-c", "core.quotepath=false", "diff-tree", "-r", "--no-commit-id", "--name-only", "HEAD")
          .linesIterator.toSet shouldBe Set(script, document, named, empty)
        _git(episode.repository, "show", "HEAD:" + script) shouldBe "#!/bin/sh\nexit 1\n"
        _git(episode.repository, "show", "HEAD:" + document) shouldBe "changed\nlast"
        _git(episode.repository, "show", "HEAD:" + named) shouldBe "説明\n"
        _git(episode.repository, "show", "HEAD:" + empty) shouldBe ""
        _git(episode.repository, "ls-tree", "HEAD", script) should startWith ("100755")
        And("the unrelated edit is the only remaining change")
        episode.status.trim shouldBe "M " + _notes
      }
    }

    "refuse a detached HEAD" in {
      _episode("CommitDetached") { episode =>
        episode.write(_guide, "explained guide\n")
        _git(episode.repository, "checkout", "-q", "--detach")
        val base = episode.head
        episode.startCommitC(CommitExisting.directRoute, "detached").isSuccess shouldBe false
        episode.head shouldBe base
        episode.read(_guide) shouldBe "explained guide\n"
      }
    }

    "commit a selection of only new files" in {
      _episode("CommitNew") { episode =>
        episode.write(_script, "#!/bin/sh\nexit 0\n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "new-file", _script))
        episode.stageOf(episode.advance(started.sessionId)) shouldBe "Completed"
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
        episode.committedPaths shouldBe Vector(_script)
        episode.status shouldBe ""
      }
    }

    "refuse a staged file mode change, alone, beside an edit or with reverted content" in {
      _episode("CommitMode") { episode =>
        Given("a committed script whose executable mode is staged")
        episode.write(_script, "#!/bin/sh\nexit 0\n")
        episode.commitAll("script")
        episode.executable(_script)
        episode.stage(_script)
        val base = episode.head
        def _refused_(name: String): Unit = {
          val started = _take(episode.startCommitC(CommitExisting.directRoute, name, _script))
          _refusal(episode.advanceC(started.sessionId)) should include ("file mode change cannot be committed: " + _script)
          episode.head shouldBe base
        }
        Then("the request does not end as if nothing had changed")
        _refused_("staged-mode")
        And("an edited script does not lose its mode")
        episode.write(_script, "#!/bin/sh\nexit 1\n")
        val edited = _take(episode.startCommitC(CommitExisting.directRoute, "staged-mode-edit", _script))
        episode.advanceC(edited.sessionId).isSuccess shouldBe false
        And("neither does one whose staged content the worktree reverted")
        episode.stage(_script)
        episode.write(_script, "#!/bin/sh\nexit 0\n")
        _refused_("staged-mode-reverted")
        _git(episode.repository, "ls-files", "--stage", _script) should startWith ("100755")
      }
    }

    "refuse staged and unstaged edits of the same line" in {
      _episode("CommitOverlap") { episode =>
        episode.write(_guide, "staged line\n")
        episode.stage(_guide)
        episode.write(_guide, "unstaged line\n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "overlap"))
        episode.advanceC(started.sessionId).isSuccess shouldBe false
        episode.head shouldBe base
        _git(episode.repository, "show", ":" + _guide) shouldBe "staged line\n"
        episode.read(_guide) shouldBe "unstaged line\n"
      }
    }

    "commit only after a selected check really passed" in {
      _episode("CommitCheck") { episode =>
        Given("an existing change and a selected check that the unrelated worktree content makes fail")
        episode.write(_guide, "explained guide\n")
        episode.write("value.txt", "incorrect\n")
        val base = episode.head
        When("the check fails")
        val failing = _take(episode.startCommitC(CommitExisting.directRoute, "failing-check", checks = Vector("test")))
        episode.stageOf(episode.advanceToEnd(failing.sessionId)) shouldBe "NotCommitted"
        Then("nothing is committed")
        episode.checkRuns shouldBe 1
        episode.head shouldBe base
        When("the same selection is requested again and its check passes")
        episode.write("value.txt", "expected\n")
        val passing = _take(episode.startCommitC(CommitExisting.directRoute, "passing-check", checks = Vector("test")))
        episode.stageOf(episode.advanceToEnd(passing.sessionId)) shouldBe "Completed"
        Then("the check ran once and only the selection is committed")
        episode.checkRuns shouldBe 2
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
        episode.committedPaths shouldBe Vector(_guide)
      }
    }

    "refuse a file that changed after its check and review" in {
      _episode("CommitCheck") { episode =>
        episode.write(_guide, "explained guide\n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "checked-review", checks = Vector("test")))
        val issued = episode.advanceToEnd(started.sessionId)
        episode.checkRuns shouldBe 1
        episode.work(issued).kind shouldBe "Review"
        _take(episode.reviewC(issued, "accept", "checked-acceptance"))
        episode.write(_guide, "changed after the check\n")
        episode.stageOf(episode.advance(started.sessionId)) shouldBe "NotCommitted"
        episode.head shouldBe base
        episode.checkRuns shouldBe 1
      }
    }

    "name the file and line that Git refuses" in {
      _episode("CommitWhitespace") { episode =>
        episode.write(_guide, "explained guide  \n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "whitespace"))
        _refusal(episode.advanceC(started.sessionId)) should include (_guide + ":1: trailing whitespace")
        episode.head shouldBe base
      }
    }

    "treat a staged edit that the worktree reverted as no change" in {
      _episode("CommitReverted") { episode =>
        episode.write(_guide, "staged only\n")
        episode.stage(_guide)
        episode.write(_guide, "original " + _guide + "\n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "reverted"))
        episode.stageOf(episode.advance(started.sessionId)) shouldBe "NoChange"
        episode.head shouldBe base
        _git(episode.repository, "show", ":" + _guide) shouldBe "staged only\n"
      }
    }

    "refuse a path outside the host scope and an unfinished merge" in {
      _episode("CommitScope") { episode =>
        episode.write(_other, "outside the host scope\n")
        _refusal(episode.startCommitC(CommitExisting.directRoute, "outside", _other)) should include ("exceed the configured host bindings")
        episode.write(_other, "original " + _other + "\n")
        Given("a started request and a merge that then stops at a conflict in the selected file")
        _git(episode.repository, "branch", "side")
        episode.write(_guide, "main text\n")
        episode.commitAll("main edit")
        _git(episode.repository, "checkout", "-q", "side")
        episode.write(_guide, "side text\n")
        episode.commitAll("side edit")
        _git(episode.repository, "checkout", "-q", "main")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.directRoute, "merged"))
        _run_setup_command_(Vector("-C", episode.repository.toString, "-c", "user.name=Fixture",
          "-c", "user.email=fixture@example.invalid", "merge", "side")).isSuccess shouldBe false
        episode.status should include ("UU " + _guide)
        Then("neither the started request nor a new start commits anything")
        _refusal(episode.advanceC(started.sessionId)) should include ("merge is unfinished")
        _refusal(episode.startCommitC(CommitExisting.directRoute, "during-merge")) should include ("unmerged index")
        episode.head shouldBe base
        episode.status should include ("UU " + _guide)
      }
    }
  }

  "The reviewed commit start" should {
    "commit exactly the tree that the reviewer accepted" in {
      _episode("CommitReview") { episode =>
        Given("a selected change among unrelated work")
        episode.write(_guide, "explained guide\n")
        _unrelated(episode)
        val base = episode.head
        val remote = episode.remote
        val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "reviewed-commit"))
        When("Advance issues the review")
        val issued = episode.advance(started.sessionId)
        val work = episode.work(issued)
        Then("the reviewer receives only the selected change and nothing is committed yet")
        work.kind shouldBe "Review"
        val candidate = work.state.candidate.get
        candidate.paths shouldBe Vector(_guide)
        candidate.diff should include ("+explained guide")
        candidate.diff should not include "elsewhere"
        issued.issuedWorkContext.get.executionRequirement.getRecord("disposition").flatMap(_.getString("independence")) shouldBe Some("REQUIRED")
        episode.head shouldBe base
        When("a different worker accepts it and Advance continues")
        _take(episode.reviewC(issued, "accept", "accepted-review")).kind shouldBe "Submitted"
        val completed = episode.advance(started.sessionId)
        Then("the commit tree is the reviewed tree")
        episode.stageOf(completed) shouldBe "Completed"
        _git(episode.repository, "rev-parse", "HEAD^{tree}").trim shouldBe candidate.tree
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
        episode.committedPaths shouldBe Vector(_guide)
        _unrelated_kept(episode)
        episode.remote shouldBe remote
      }
    }

    "leave the change uncommitted when the review does not accept it" in {
      Vector("repair" -> "NotCommitted", "decision-needed" -> "Human").foreach { (outcome, stage) =>
        _episode("CommitReview") { episode =>
          episode.write(_guide, "explained guide\n")
          val base = episode.head
          val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "unaccepted-commit"))
          _take(episode.reviewC(episode.advance(started.sessionId), outcome, "unaccepted-review"))
          val ended = episode.advance(started.sessionId)
          withClue(outcome) {
            episode.stageOf(ended) shouldBe stage
            ended.work shouldBe None
            episode.head shouldBe base
            episode.read(_guide) shouldBe "explained guide\n"
          }
        }
      }
    }

    "never commit content that differs from the reviewed candidate" in {
      _episode("CommitReview") { episode =>
        Given("an issued review whose selected file is edited before the result arrives")
        episode.write(_guide, "explained guide\n")
        val base = episode.head
        val early = _take(episode.startCommitC(CommitExisting.reviewRoute, "stale-review"))
        val issued = episode.advance(early.sessionId)
        episode.write(_guide, "changed before the result\n")
        Then("the result is refused")
        episode.reviewC(issued, "accept", "stale-result").isSuccess shouldBe false
        episode.head shouldBe base
        And("an edit after acceptance ends that request without a commit")
        val late = _take(episode.startCommitC(CommitExisting.reviewRoute, "late-edit"))
        _take(episode.reviewC(episode.advance(late.sessionId), "accept", "late-result"))
        episode.write(_guide, "changed after acceptance\n")
        episode.stageOf(episode.advance(late.sessionId)) shouldBe "NotCommitted"
        episode.head shouldBe base
        episode.read(_guide) shouldBe "changed after acceptance\n"
      }
    }

    "use the shared dispatch and retain its route, usage and independence" in {
      Vector(Route.Local -> "local-ollama", Route.Daily -> "openai-daily").foreach { (route, name) =>
        val provider = new Provider(route, "accept")
        _episode("CommitReview", retain = true, provider = Some(provider)) { episode =>
          Given("a selected change among unrelated work, and a provider that accepts through " + name)
          episode.write(_guide, "explained guide\n")
          episode.write(_notes, "unstaged elsewhere\n")
          val base = episode.head
          val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "provider-review", reference = episode.source))
          When("ordinary Advance requests the review")
          val reviewed = episode.advance(started.sessionId)
          Then("the change is not committed before the verdict is admitted, and no work is returned to the caller")
          reviewed.work shouldBe None
          episode.head shouldBe base
          val payload = episode.retained(started.sessionId)
          withClue(payload.state.message) { payload.state.stage shouldBe "CommitReady" }
          And("one request used the generic contract that GoalPhase uses")
          provider.requests.size shouldBe 1
          val wire = io.circe.parser.parse(provider.requests.head("ai.task.generic")).toOption.get.hcursor
          wire.get[String]("workKind").toOption shouldBe Some(WorkflowAiThinkingPolicy.WorkKind.IndependentReview.wire)
          provider.prompts.head should include ("+explained guide")
          provider.prompts.head should not include "unstaged elsewhere"
          provider.prompts.head should include ("not-executed")
          And("the route, usage and separate reviewer stay attributable")
          val attempt = payload.includedAi.get
          val facts = attempt.evidence.get.hcursor
          facts.get[String]("ai.task.route_attempts").toOption.get should include (name)
          facts.get[String]("ai.usage.input_tokens").toOption shouldBe Some("21")
          payload.state.reviewReference shouldBe Some(attempt.resultReference)
          attempt.origin should not be empty
          When("the next Advance commits")
          episode.stageOf(episode.advance(started.sessionId)) shouldBe "Completed"
          Then("the reviewed tree is committed without another provider request")
          _git(episode.repository, "rev-parse", "HEAD^{tree}").trim shouldBe payload.state.candidate.get.tree
          episode.committedPaths shouldBe Vector(_guide)
          provider.requests.size shouldBe 1
        }
      }
    }

    "review and commit new, edited and deleted files of one directory together" in {
      val provider = new Provider(Route.Local, "accept")
      _episode("CommitReview", retain = true, provider = Some(provider)) { episode =>
        Given("a directory with a new, an edited and a deleted file among unrelated work")
        val edited = _set + "/edited.md"
        val deleted = _set + "/deleted.md"
        val created = _set + "/created.md"
        episode.write(edited, "original text\n")
        episode.write(deleted, "obsolete text\n")
        episode.commitAll("directory")
        episode.write(edited, "revised text\n")
        Files.delete(episode.repository.resolve(deleted))
        episode.write(created, "created text\n")
        episode.write(_notes, "unstaged elsewhere\n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "directory-review", _set, episode.source))
        When("the review accepts the candidate")
        episode.advance(started.sessionId)
        val payload = episode.retained(started.sessionId)
        withClue(payload.state.message) { payload.state.stage shouldBe "CommitReady" }
        Then("the reviewer received all three changes and nothing else")
        Vector("+revised text", "-obsolete text", "+created text").foreach(text => provider.prompts.head should include (text))
        provider.prompts.head should not include "unstaged elsewhere"
        payload.state.candidate.get.paths.toSet shouldBe Set(edited, deleted, created)
        When("the next Advance commits")
        val completed = episode.advance(started.sessionId)
        episode.stageOf(completed) shouldBe "Completed"
        Then("the answer names the commit, also when the request is advanced again")
        completed.message should include ("reviewed and committed as commit " + episode.head)
        episode.advance(started.sessionId).message should include (episode.head)
        episode.archivedOutcomes(started.sessionId) shouldBe Vector("passed")
        And("the reviewed tree is the committed one")
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
        _git(episode.repository, "rev-parse", "HEAD^{tree}").trim shouldBe payload.state.candidate.get.tree
        episode.committedPaths.toSet shouldBe Set(edited, deleted, created)
        _git(episode.repository, "show", "HEAD:" + edited) shouldBe "revised text\n"
        _git(episode.repository, "show", "HEAD:" + created) shouldBe "created text\n"
        episode.status.trim shouldBe "M " + _notes
        provider.requests.size shouldBe 1
      }
    }

    "retain the findings of a provider without a commit or a repair" in {
      val provider = new Provider(Route.Local, "repair")
      _episode("CommitReview", retain = true, provider = Some(provider)) { episode =>
        episode.write(_guide, "explained guide\n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "provider-findings", reference = episode.source))
        episode.advance(started.sessionId)
        val payload = episode.retained(started.sessionId)
        payload.state.stage shouldBe "NotCommitted"
        payload.state.findings should not be empty
        episode.archivedOutcomes(started.sessionId) shouldBe Vector("failed")
        provider.requests.size shouldBe 1
        episode.head shouldBe base
      }
    }

    "return the review to the caller with the reason when no provider can take it" in {
      Vector(None -> "typed-dispatch-runner-unavailable",
        Some(new Provider(Route.Declined, "accept")) -> "allowance-exhausted").foreach { (provider, reason) =>
        _episode("CommitReview", retain = true, provider = provider) { episode =>
          Given("no provider, or one whose included allowance is exhausted")
          episode.write(_guide, "explained guide\n")
          val base = episode.head
          val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "unavailable-review", reference = episode.source))
          When("the review is requested")
          val issued = episode.advance(started.sessionId)
          Then("the caller receives the same independent review work and the reason")
          val work = episode.work(issued)
          work.kind shouldBe "Review"
          work.state.message should include (reason)
          And("repeating Advance neither calls the provider again nor commits directly")
          episode.work(episode.advance(started.sessionId)).kind shouldBe "Review"
          provider.foreach(_.requests.size shouldBe 1)
          episode.head shouldBe base
          And("the review of the caller completes the request")
          _take(episode.reviewC(issued, "accept", "fallback-review"))
          episode.stageOf(episode.advance(started.sessionId)) shouldBe "Completed"
        }
      }
    }

    "collect an interrupted commit through Advance without repeating it" in {
      val provider = new Provider(Route.Local, "accept")
      _episode("CommitReview", retain = true, provider = Some(provider)) { episode =>
        Given("an accepted review and a runtime that stops after Git installed the commit")
        episode.write(_guide, "explained guide\n")
        val base = episode.head
        val started = _take(episode.startCommitC(CommitExisting.reviewRoute, "resumed-commit", reference = episode.source))
        episode.advance(started.sessionId)
        val accepted = episode.retained(started.sessionId, value =>
          Some(value.copy(state = value.state.copy(stage = "CommitIntent"))))
        accepted.state.stage shouldBe "CommitReady"
        val prepared = accepted.commitCandidate.get
        episode.core(setup => CommitExisting.commitC(setup.core, prepared).flatMap(_.valueC).map(_ => ()))
        episode.head shouldBe prepared.commit
        And("the index still holds the content from before the commit")
        _git(episode.repository, "read-tree", prepared.index)
        When("Advance observes the repository")
        val unfinished = episode.advance(started.sessionId)
        Then("it reports the index instead of completion")
        unfinished.kind shouldBe "Incomplete"
        unfinished.message should include ("the index still holds other content")
        When("the staged content is corrected")
        _git(episode.repository, "read-tree", "HEAD")
        val completed = episode.advance(started.sessionId)
        Then("the same commit completes the request")
        episode.stageOf(completed) shouldBe "Completed"
        episode.head shouldBe prepared.commit
        _git(episode.repository, "rev-parse", "HEAD^").trim shouldBe base
      }
    }
  }

  "The prepared Git commit" should {
    "preserve every combination of unrelated work" in {
      _episode("CommitProperty") { episode =>
        var counter = 0
        val property = Prop.forAll(Gen.oneOf(true, false), Gen.oneOf(true, false), Gen.oneOf(true, false)) {
          (staged, unstaged, untracked) =>
            counter += 1
            val text = "revision " + counter + "\n"
            episode.write(_guide, text)
            if (staged) { episode.write(_other, "staged " + text); episode.stage(_other) }
            if (unstaged) episode.write(_notes, "unstaged " + text)
            if (untracked) episode.write("scratch-" + counter + ".txt", text)
            val base = episode.head
            val before = episode.status.linesIterator.filterNot(_.endsWith(_guide)).toVector
            episode.core { setup => for {
              observed <- G.observeC(setup.core)
              prepared <- CommitExisting.prepareC(setup.core, observed, Vector(_guide), "Revision " + counter)
              _ = episode.head shouldBe base
              result <- CommitExisting.commitC(setup.core, prepared)
              _ <- result.valueC
              installed <- CommitExisting.installedC(setup.core, prepared)
              _ = installed shouldBe CommitExisting.Installed.Committed
            } yield () }
            episode.committedPaths == Vector(_guide) && episode.blob("HEAD", _guide) == text &&
              episode.status.linesIterator.toVector == before
        }
        Test.check(Test.Parameters.default.withMinSuccessfulTests(12).withWorkers(1), property).passed shouldBe true
      }
    }

    "be observed instead of repeated after an interruption" in {
      _episode("CommitInterrupted") { episode =>
        Given("a prepared candidate that is not installed")
        episode.write(_guide, "explained guide\n")
        val base = episode.head
        episode.core { setup => for {
          observed <- G.observeC(setup.core)
          prepared <- CommitExisting.prepareC(setup.core, observed, Vector(_guide), _message)
          absent <- CommitExisting.installedC(setup.core, prepared)
          _ = absent shouldBe CommitExisting.Installed.Absent
          _ = episode.head shouldBe base
          first <- CommitExisting.commitC(setup.core, prepared)
          _ <- first.valueC
          _ = episode.head shouldBe prepared.commit
          _ = CommitExisting.commitC(setup.core, prepared).flatMap(_.valueC).isSuccess shouldBe false
          repeated <- CommitExisting.installedC(setup.core, prepared)
          _ = repeated shouldBe CommitExisting.Installed.Committed
          _ = episode.head shouldBe prepared.commit
        } yield () }
      }
    }
  }

  "The standalone FIX start" should {
    "keep unrelated unstaged and untracked work and refuse unrelated staged work" in {
      _episode("FixUnrelated") { episode =>
        Given("unrelated unstaged and untracked work")
        episode.write(_notes, "unstaged elsewhere\n")
        episode.write("scratch.txt", "untracked elsewhere\n")
        val status = episode.status
        val base = episode.head
        When("a FIX for another path starts")
        _take(episode.startFixC("fix-with-unrelated")).kind shouldBe "Started"
        Then("the unrelated work is unchanged")
        episode.status shouldBe status
        episode.head shouldBe base
        And("unrelated staged content is refused before any effect, so it stays staged")
        episode.write(_other, "staged elsewhere\n")
        episode.stage(_other)
        _refusal(episode.startFixC("fix-with-staged")) should include ("unrelated work")
        _git(episode.repository, "show", ":" + _other) shouldBe "staged elsewhere\n"
      }
    }
  }
}
