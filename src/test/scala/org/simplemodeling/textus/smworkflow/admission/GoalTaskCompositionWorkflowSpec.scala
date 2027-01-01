package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as _, *}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.NativeGoalTaskStartInput
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import StandaloneFixExecution as S

/** Public Task operations over an isolated repository and its managed store.
  * Accepted checks, commits and destination Sessions are specification-owned
  * checkpoints. No AI, SBT, network or commit runs here.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalTaskCompositionWorkflowSpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _path = "docs/phase.md"
  private val _repositories = Vector("related-one" -> "delivery-one", "related-two" -> "delivery-two")
  private val _checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile),
    GoalPhaseNativeValidation.Check("focused", 2, WorkflowSbtValidation.Kind.TestOnly))

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    TypedGitHostPlanFixture.plan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString), goalPaths = goal.candidatePaths)

  private def _take[A](result: Consequence[A]): A = result match {
    case Consequence.Success(value) => value
    case other => fail("Composition workflow fixture failed: " + other)
  }
  private def _refusal(result: Consequence[?]): String = result match {
    case Consequence.Failure(conclusion) => conclusion.displayMessage
    case other => fail("Expected a refusal: " + other)
  }
  /** Independent observation of the fixture repository, outside the product. */
  private def _git(directory: Path, arguments: String*): String = {
    val process = new ProcessBuilder(("/usr/bin/git" +: "--no-optional-locks" +: "-C" +: directory.toString +: arguments)*)
      .redirectErrorStream(true).start()
    val text = new String(process.getInputStream.readAllBytes(), UTF_8)
    withClue(text)(process.waitFor() shouldBe 0)
    text
  }

  private def _unit(name: String, dependencies: String*) = V.GoalTaskWorkUnit(name, "Explain " + name, NonEmptyVector.one(_path),
    NonEmptyVector.one(name + "-explained"), dependencies.toVector)
  private val _units = Vector(_unit("example", "term"), _unit("term"))
  private val _related = _repositories.map((repository, request) => V.GoalTaskRelatedRepository(repository, request))
  private def _input(name: String, composition: Option[V.GoalTaskComposition]) = V.GoalTaskInput("sm-workflow", name,
    "Explain the adopted term with an example", NonEmptyVector.one(_path), NonEmptyVector.one("test"),
    NonEmptyVector.of("term-explained", "example-explained"), NonEmptyVector.one(V.WorkflowArtifactReference("request", "1")),
    false, "documentation", "off", 10, "direct-instruction", Vector.empty, None, None, composition)
  private def _prepare_c(name: String, input: V.GoalTaskInput): Consequence[Record] =
    NativeGoalTaskStartInput.prepareC(Map("input" -> "adopted.json", "selection-id" -> (name + "-selection"),
      "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> (name + "-start"),
      "selection-collection" -> "entity:smworkflow.cli.goal_selection"), _ => input.toRecord().toJsonStringC)

  private final class Episode(root: Path, call: (String, List[Property]) => Consequence[OperationResponse],
    prepare: (Setup => Consequence[Unit]) => Unit) {
    private val _repository = root.resolve("repository")
    private val _settings = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
      "sm-workflow", _repository.toString, "main", Vector(_path), Vector.empty, None, None, None, None, None)
    val head: String = _git(_repository, "rev-parse", "HEAD").trim
    val tree: String = _git(_repository, "rev-parse", "HEAD^{tree}").trim
    def observed: Vector[String] = Vector(_git(_repository, "rev-parse", "HEAD"), _git(_repository, "write-tree"),
      _git(_repository, "status", "--porcelain=v1", "--untracked-files=all"))
    def startC(name: String, input: V.GoalTaskInput): Consequence[V.GoalTaskView] =
      call("startGoalTask", List(Property("input", input, None), Property("sessionId", name, None),
        Property("selectionId", name + "-selection", None), Property("participant", "participant", None),
        Property("idempotencyKey", name + "-start", None))).map(read_value[V.GoalTaskView](_))
    def start(name: String, composition: Option[V.GoalTaskComposition]): V.GoalTaskView = {
      val input = _input(name, composition)
      val row = _take(_prepare_c(name, input)).getVector("datastore").get.head.asInstanceOf[Record]
        .getVector("records").get.head.asInstanceOf[Record]
      prepare(_.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id"))))
      _take(startC(name, input))
    }
    def advance(name: String): V.GoalTaskView =
      read_value[V.GoalTaskView](_take(call("advanceGoalTask", List(Property("sessionId", name, None)))))
    def reportC(name: String, sessions: (String, String)*): Consequence[V.GoalTaskRelatedDeliveryReport] =
      call("describeGoalTaskRelatedDelivery", List(Property("input", V.GoalTaskRelatedDeliveryInput(name,
        sessions.toVector.map((request, session) => V.GoalTaskRelatedDeliverySession(request, session))), None)))
        .map(read_value[V.GoalTaskRelatedDeliveryReport](_))

    /** Retain a specification-owned checkpoint on an existing or a new Session. */
    private def _retain(native: BoundedWorkNativeRun, session: String, delegate: Boolean)(
      change: Option[BoundedWorkRuntime.Payload] => Consequence[BoundedWorkRuntime.Payload]): Unit = prepare { setup =>
      given org.goldenport.cncf.context.ExecutionContext = setup.core.executionContext
      for {
        definition <- if (delegate) DelegateTaskRuntimeCatalog.loadC() else GoalTaskRuntimeCatalog.loadC()
        store <- native.storageC(_settings, definition, setup.core)
        instances <- store.bindInstancesC()
        found <- instances.loadC(InstanceIdentity(session))
        prior <- found.fold(Consequence.success(Option.empty[BoundedWorkRuntime.Payload]))(record =>
          native.loadPayloadC(store, session, record.revision.value, setup.core).map(Some(_)))
        record <- found.fold(for {
          initial <- InstanceRecord(InstanceIdentity(session), definition, initialRevision, Lifecycle.NotStarted, None,
            CorrelationReference("specification-checkpoint"), CausationReference("specification-checkpoint"), None, None, None,
            Vector.empty).validateC
          _ <- instances.createC(initial)
          active <- instances.appendC(initial.identity, initial.revision, native.history(initial, "specification-retained-checkpoint"))
        } yield active)(Consequence.success)
        next <- change(prior)
        _ <- native.saveC(_settings, store, record, next, setup.core)
      } yield ()
    }
    def retainTask(session: String)(change: S.State => Consequence[S.State]): Unit =
      _retain(GoalTaskNativeRun, session, false)(prior => change(prior.get.state).map(state => prior.get.copy(state = state)))
    def retainDelivery(repository: String, request: String)(change: S.State => S.State): String = {
      val input = _delivery(repository, request)
      val session = DelegateTask.sessionIdentity(input)
      _retain(DelegateTaskNativeRun, session, true)(_ => S.startC(input, "participant", _checks).map(state =>
        BoundedWorkRuntime.Payload(change(state), "/specification/" + repository, "main", "a" * 40)))
      session
    }
    /** The stored revision shows whether a later read changed the Session. */
    def revision(session: String, delegate: Boolean): Long = {
      var actual = 0L
      prepare { setup =>
        for {
          definition <- if (delegate) DelegateTaskRuntimeCatalog.loadC() else GoalTaskRuntimeCatalog.loadC()
          store <- (if (delegate) DelegateTaskNativeRun else GoalTaskNativeRun).storageC(_settings, definition, setup.core)
          instances <- store.bindInstancesC()(using setup.core.executionContext)
          found <- instances.loadC(InstanceIdentity(session))(using setup.core.executionContext)
        } yield { actual = found.get.revision.value; () }
      }
      actual
    }
  }

  private def _delivery(repository: String, request: String): S.Input = S.Input(repository, request, "Deliver the related change",
    Vector("value.txt"), _checks.map(_.identity), Vector("behavior"), Vector(ContextReference("specification-source", "1")), false,
    scalaLint = "off", task = Some(S.Task("direct-instruction", Vector.empty)), delegation = Some(DelegateTask.Contract(
      "specification-requester", "specification-destination", "specification-requester", "org.example.Related", "destination", "localized",
      Vector("dispatch", "implement", "validate", "commit", "review", "return", "adopt"), Vector("remote-push"),
      Vector(ContextReference("specification-only-direction", "1")), None, Vector.empty, "Specification-owned delivery facts only")))
  private def _committed(state: S.State, path: String, head: String, stage: String): S.State = state.copy(stage = stage,
    message = "SPECIFICATION-OWNED retained outcome",
    candidate = Some(S.Candidate(head, "b" * 40, Vector(path), "Specification-owned candidate")),
    semanticReference = Some(ContextReference("specification-implementation", "1")),
    conditionReport = state.input.conditions.map(S.Condition(_, true, "Specification-owned condition")),
    commit = Some(S.Commit("c" * 40, head, "b" * 40)),
    commitExecution = Some(S.CommitExecution("Succeeded", Vector(path), "exited", Some(0), "", "")))
  private def _delivered(state: S.State): S.State = _committed(state, "value.txt", "a" * 40, "ReturnReady").copy(
    receipts = _checks.map(check => RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(0), "", "",
      Some(WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Succeeded,
        Option.when(check.kind == WorkflowSbtValidation.Kind.TestOnly)(
          WorkflowSbtValidation.Selection(Vector("example.SpecificationBehaviorSpec"), 1, 1L)), None)))),
    delivery = Some(DelegateTask.Delivery()))

  private def _root(name: String): Path = Files.createTempDirectory(
    Files.createDirectories(Path.of("target/sm-workflow/work/task-composition").toAbsolutePath), name + "-").toRealPath()
  private def _episode(root: Path, setup: Boolean = true)(task: Episode => Unit): Unit =
    _with_runtime_(root, "Composition", hostParameters = BoundedWorkExecutionAdmissionFixture.parameters) { (owner, component, actor, prepare) =>
      if (setup) prepare(_.setupC(_setup_commands_(root, "Composition").size))
      task(new Episode(root, (operation, properties) => owner.executeOperationResponseInContext(Request.of(component = component.name,
        service = "GoalTaskService", operation = operation, properties = properties), actor), prepare))
    }

  "A public Task with ordered work units" should {
    "continue with the next unit after a restart without repeating the finished unit" in {
      val root = _root("restart")
      val composition = V.GoalTaskComposition(_units, Vector.empty)
      var issued = Option.empty[V.WorkflowIssuedWorkContext]
      _episode(root) { episode =>
        Given("a started Task whose first unit passed its checks")
        episode.start("units", Some(composition)).kind shouldBe "Started"
        episode.retainTask("units")(state => TaskComposition.passedC(state.copy(
          semanticReference = Some(ContextReference("specification-implementation", "1")),
          candidate = Some(S.Candidate(episode.head, episode.tree, Vector.empty, "")), automaticCount = 1, ordinaryCount = 1)))
        When("ordinary Advance requests the next work")
        val view = episode.advance("units")
        Then("the request names the dependent unit of the same Session")
        view.kind shouldBe "Request"
        view.sessionId shouldBe "units"
        view.message should include ("Work only on unit 2, example: Explain example")
        view.message should include ("term-explained, example-explained")
        issued = view.issuedWorkContext
        issued should not be empty
      }
      _episode(root, setup = false) { episode =>
        When("another runtime continues the Session")
        val view = episode.advance("units")
        Then("it returns the same issued unit and keeps the finished unit and the repair counts")
        view.issuedWorkContext shouldBe issued
        val state = GoalPhaseNativeMetadata.normalizePublicJson(io.circe.parser.parse(
          _take(view.state.get.toJsonStringC)).toOption.get).toOption.get.hcursor
        state.downField("finishedUnits").downArray.get[String]("identity").toOption shouldBe Some("term")
        state.get[Int]("automaticCount").toOption shouldBe Some(1)
      }
    }

    "start only the exact units that the person selected" in {
      _episode(_root("selection")) { episode =>
        Given("a selected request with two units")
        val composition = V.GoalTaskComposition(_units, Vector.empty)
        episode.start("selected", Some(composition))
        val before = episode.observed
        When("a request with another order or a dependency cycle uses that selection")
        val reordered = _input("selected", Some(composition.copy(units = _units.map(_.copy(dependencies = Vector.empty)))))
        val cycle = _input("selected", Some(composition.copy(units = Vector(_units.head, _unit("term", "example")))))
        Then("neither starts and the repository is unchanged")
        episode.startC("selected", reordered).isSuccess shouldBe false
        _refusal(_prepare_c("cycle", cycle)) should include ("form a cycle")
        _refusal(episode.startC("cycle", cycle)) should include ("form a cycle")
        episode.observed shouldBe before
      }
    }
  }

  "The related delivery report of a Task" should {
    "list finished, stopped and unobserved repositories separately without changing any Session" in {
      _episode(_root("report")) { episode =>
        Given("a Task that names two related repositories")
        episode.start("reported", Some(V.GoalTaskComposition(Vector.empty, _related)))
        val before = episode.observed
        def _status_(report: V.GoalTaskRelatedDeliveryReport) =
          (report.outcome, report.task.status, report.relatedRepositories.toVector.map(_.status))
        When("no delivery Session is known")
        Then("both repositories are reported as not observed")
        _status_(_take(episode.reportC("reported"))) shouldBe (("open", "in-progress", Vector("not-observed", "not-observed")))
        When("the first delivery finished and the second one stopped, committed or finished")
        val first = episode.retainDelivery("related-one", "delivery-one")(_delivered)
        val stages = Vector[(String, S.State => S.State)](("in-progress", state => state),
          ("stopped", state => state.copy(stage = "Human", message = "A person must decide")),
          ("committed", state => _committed(state, "value.txt", "a" * 40, "PublicationWait")), ("delivered", _delivered(_)))
        stages.foreach { (status, change) =>
          val second = episode.retainDelivery("related-two", "delivery-two")(change)
          val revisions = Vector(episode.revision("reported", false), episode.revision(first, true), episode.revision(second, true))
          val report = _take(episode.reportC("reported", "delivery-one" -> first, "delivery-two" -> second))
          Then("the outcome is partial while the Task is open, and each repository keeps its own state: " + status)
          _status_(report) shouldBe (("partial", "in-progress", Vector("delivered", status)))
          report.relatedRepositories.toVector.map(_.commit.nonEmpty) shouldBe Vector(true, Set("committed", "delivered")(status))
          report.relatedRepositories.toVector.map(_.sessionId) shouldBe Vector(Some(first), Some(second))
          report.message should include ("there is no common commit across repositories")
          And("the report wrote nothing")
          Vector(episode.revision("reported", false), episode.revision(first, true), episode.revision(second, true)) shouldBe revisions
          episode.observed shouldBe before
        }
        When("the Task has its own local commit")
        episode.retainTask("reported")(state => Consequence.success(_committed(state, _path, episode.head, "Completed")))
        val second = DelegateTask.sessionIdentity(_delivery("related-two", "delivery-two"))
        val complete = _take(episode.reportC("reported", "delivery-one" -> first, "delivery-two" -> second))
        Then("only the report that includes every repository is complete")
        _status_(complete) shouldBe (("complete", "committed", Vector("delivered", "delivered")))
        _status_(_take(episode.reportC("reported", "delivery-one" -> first))) shouldBe
          (("partial", "committed", Vector("delivered", "not-observed")))
      }
    }

    "refuse a Session that the Task does not name" in {
      _episode(_root("mismatch")) { episode =>
        Given("a Task with two related repositories and one of their Sessions")
        episode.start("named", Some(V.GoalTaskComposition(Vector.empty, _related)))
        episode.start("plain", None)
        val first = episode.retainDelivery("related-one", "delivery-one")(_delivered)
        val foreign = episode.retainDelivery("related-three", "delivery-two")(_delivered)
        When("a report names another request, another repository, the same request twice or no related repository")
        Then("the report is refused and claims no delivery")
        _refusal(episode.reportC("named", "delivery-three" -> first)) should include ("exactly one related repository")
        _refusal(episode.reportC("named", "delivery-one" -> first, "delivery-one" -> first)) should include ("exactly one related repository")
        _refusal(episode.reportC("named", "delivery-two" -> first)) should include ("another repository, request or role")
        _refusal(episode.reportC("named", "delivery-two" -> foreign)) should include ("another repository, request or role")
        _refusal(episode.reportC("plain")) should include ("names no related repository")
        _refusal(episode.reportC("absent")) should include ("Session is absent")
      }
    }
  }
}
