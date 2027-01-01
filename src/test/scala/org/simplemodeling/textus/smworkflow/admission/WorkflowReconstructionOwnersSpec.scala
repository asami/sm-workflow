package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.{Json, parser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.{ContextReference, WorkflowComponentStorage}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.{NativeGoalTaskStartInput, NativeStandaloneFixStartInput,
  NativeStandaloneReviewFixStartInput}
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import BoundedWorkReconstruction as B
import RepositorySyncManagedGitObservation as G
import StandaloneFixExecution as S
import StandaloneFixExecution.given
import WorkflowReconstructionOwner as Owner

/** The bounded workflows and their public Advance. */
private[admission] enum WorkflowReconstructionOwner(val native: BoundedWorkNativeRun, val service: String, val advance: String) {
  case Task extends WorkflowReconstructionOwner(GoalTaskNativeRun, "GoalTaskService", "advanceGoalTask")
  case Delegate extends WorkflowReconstructionOwner(DelegateTaskNativeRun, "DelegateTaskService", "advanceDelegateTask")
  case Fix extends WorkflowReconstructionOwner(StandaloneFixNativeRun, "StandaloneFixService", "advanceStandaloneFix")
}

/** Recovery of a lost checkpoint through the public Operations of GoalTask,
  * DelegateTask and both Standalone Fix entries. Check results and semantic
  * answers are specification data. Git, the store and Advance are actual.
  * No AI, SBT or network runs here.
  * @since   Dec. 24, 2026
  * @version Dec. 31, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowReconstructionOwnersSpec extends AnyWordSpec with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _path = "docs/phase.md"
  private val _checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile),
    GoalPhaseNativeValidation.Check("focused", 2, WorkflowSbtValidation.Kind.TestOnly))
  private val _implementation = ContextReference("specification-implementation", "1")

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    TypedGitHostPlanFixture.plan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString), goalPaths = goal.candidatePaths)

  private def _take[A](result: Consequence[A]): A = result match {
    case Consequence.Success(value) => value
    case other => fail("Reconstruction fixture failed: " + other)
  }
  private def _git(directory: Path, arguments: String*): String = {
    val process = new ProcessBuilder(("/usr/bin/git" +: "-C" +: directory.toString +: "-c" +: "user.name=Fixture" +:
      "-c" +: "user.email=fixture@example.invalid" +: arguments)*).redirectErrorStream(true).start()
    val text = new String(process.getInputStream.readAllBytes(), UTF_8)
    withClue(text)(process.waitFor() shouldBe 0)
    text
  }
  private def _receipt(check: GoalPhaseNativeValidation.Check, passed: Boolean = true) =
    RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(if (passed) 0 else 1),
      if (passed) "" else "[error] (Compile / compileIncremental) Compilation failed", "", Some(WorkflowSbtValidation.Facts(check.kind,
        if (passed) WorkflowSbtValidation.Outcome.Succeeded else WorkflowSbtValidation.Outcome.Failed,
        Option.when(passed && check.kind == WorkflowSbtValidation.Kind.TestOnly)(
          WorkflowSbtValidation.Selection(Vector("example.SpecificationBehaviorSpec"), 1, 1L)), None)))
  private def _state(record: Option[Record]): S.State = _take(GoalPhaseNativeMetadata.normalizePublicJson(
    parser.parse(_take(record.get.toJsonStringC)).toOption.get).flatMap(_.as[S.State].left.map(_.message))
    .fold(Consequence.stateConflict(_), Consequence.success))

  /** One repository and store. Each run opens a fresh runtime over them. */
  private final class Episode(name: String, parameters: Map[String, String] = BoundedWorkExecutionAdmissionFixture.parameters) {
    val root: Path = Files.createTempDirectory(
      Files.createDirectories(Path.of("target/sm-workflow/work/reconstruction-owners").toAbsolutePath), name + "-").toRealPath()
    val repository: Path = root.resolve("repository")
    private val _host = {
      val original = ThreeWorkflowNormalHostFixture.definition(root)
      original.copy(goal = original.goal.copy(candidatePaths = Vector(_path),
        stepValidation = original.goal.stepValidation.copy(checks = _checks)))
    }
    private val _settings = BoundedWorkRuntime.Host(_configuration_, _collection_("instances"), _collection_("continuations"),
      "sm-workflow", repository.toString, "main", Vector(_path), _checks, None, None, None, None, None)
    private var _calls: (String, String, List[Property]) => Consequence[OperationResponse] = null
    private var _prepare: (Setup => Consequence[Unit]) => Unit = null
    private var _ready = false

    def run(body: => Unit): Unit = _with_runtime_(root, "Reconstruction", Some(_host), parameters) { (owner, component, actor, prepare) =>
      _prepare = prepare
      _calls = (service, operation, properties) => owner.executeOperationResponseInContext(Request.of(component = component.name,
        service = service, operation = operation, properties = properties), actor)
      if (!_ready) prepare(_.setupC(_setup_commands_(root, "Reconstruction").size))
      _ready = true
      body
    }
    def call[A: ValueReader](service: String, operation: String, properties: Property*): A =
      read_value[A](_take(_calls(service, operation, properties.toList)))
    def callC(service: String, operation: String, properties: Property*): Consequence[OperationResponse] =
      _calls(service, operation, properties.toList)
    /** A large state is returned as a reference to its saved form. */
    def whole(view: V.DelegateTaskView): V.DelegateTaskView = view.retainedMaterials.find(_.fieldName == "state").fold(view)(field =>
      view.copy(state = Some(call[V.WorkflowRetainedSnapshotReadResult]("WorkflowRetainedWorkService", "readWorkflowRetainedSnapshot",
        Property("input", field.reference, None)).material)))
    def delegate(session: String): V.DelegateTaskView = whole(advance[V.DelegateTaskView](Owner.Delegate, session))
    def head: String = _git(repository, "rev-parse", "HEAD").trim
    def tree: String = _git(repository, "write-tree").trim
    def observed: Vector[String] = Vector(head, tree, _git(repository, "status", "--porcelain=v1", "--untracked-files=all"))
    def write(text: String): Unit = {
      Files.createDirectories(repository.resolve(_path).getParent)
      Files.writeString(repository.resolve(_path), text)
      _git(repository, "add", "--", _path)
      ()
    }

    def select(record: Record): Unit = {
      val row = record.getVector("datastore").get.head.asInstanceOf[Record].getVector("records").get.head.asInstanceOf[Record]
      _prepare(_.createC("goal_selection", row.getString("id").get, row.removeKeys(Set("id"))))
    }
    def options(session: String): Map[String, String] = Map("input" -> "adopted.json", "selection-id" -> (session + "-selection"),
      "participant" -> "participant", "origin" -> "ExplicitHuman", "idempotency-key" -> (session + "-start"),
      "selection-collection" -> "entity:smworkflow.cli.goal_selection")
    def started(session: String, input: Any): Vector[Property] = Vector(Property("input", input, None),
      Property("selectionId", session + "-selection", None), Property("participant", "participant", None),
      Property("idempotencyKey", session + "-start", None))
    def advanceC(owner: Owner, session: String): Consequence[OperationResponse] =
      _calls(owner.service, owner.advance, List(Property("sessionId", session, None)))
    def advance[A: ValueReader](owner: Owner, session: String): A = read_value[A](_take(advanceC(owner, session)))
    /** Every message of a refused ordinary Advance. */
    def refusal(owner: Owner, session: String): Vector[String] = advanceC(owner, session) match {
      case Consequence.Failure(conclusion) => conclusion.causes.map(_.displayMessage).toVector
      case other => fail("Advance must be refused: " + other)
    }

    private def _definition_c(owner: Owner): Consequence[DefinitionBinding] = owner match {
      case Owner.Task => GoalTaskRuntimeCatalog.loadC()
      case Owner.Delegate => DelegateTaskRuntimeCatalog.loadC()
      case Owner.Fix => StandaloneFixRuntimeCatalog.loadC()
    }
    private def _load_c(owner: Owner, session: String, core: ActionCall.Core): Consequence[(WorkflowComponentStorage, Option[InstanceRecord])] = for {
      definition <- _definition_c(owner)
      store <- owner.native.storageC(_settings, definition, core)
      instances <- store.bindInstancesC()(using core.executionContext)
      found <- instances.loadC(InstanceIdentity(session))(using core.executionContext)
    } yield (store, found)
    def record(owner: Owner, session: String): InstanceRecord = {
      var actual = Option.empty[InstanceRecord]
      _prepare(setup => _load_c(owner, session, setup.core).map { found => actual = found._2; () })
      actual.get
    }
    def revision(owner: Owner, session: String): Long = record(owner, session).revision.value
    def payload(owner: Owner, session: String, revision: Option[Long] = None): BoundedWorkRuntime.Payload = {
      var actual = Option.empty[BoundedWorkRuntime.Payload]
      _prepare(setup => for {
        found <- _load_c(owner, session, setup.core)
        value <- owner.native.loadPayloadC(found._1, session, revision.getOrElse(found._2.get.revision.value), setup.core)
      } yield { actual = Some(value); () })
      actual.get
    }
    /** Save the next checkpoint as the owner does. The first one creates the Session. */
    def save(owner: Owner, session: String, input: Option[S.Input] = None)(
      change: BoundedWorkRuntime.Payload => BoundedWorkRuntime.Payload): Long = {
      _prepare { setup =>
        given org.goldenport.cncf.context.ExecutionContext = setup.core.executionContext
        for {
          found <- _load_c(owner, session, setup.core)
          (store, existing) = found
          instances <- store.bindInstancesC()
          current <- existing.fold(for {
            definition <- _definition_c(owner)
            initial <- InstanceRecord(InstanceIdentity(session), definition, initialRevision, Lifecycle.NotStarted, None,
              CorrelationReference("specification-checkpoint"), CausationReference("specification-checkpoint"), None, None, None,
              Vector.empty).validateC
            _ <- instances.createC(initial)
            active <- instances.appendC(initial.identity, initial.revision, owner.native.history(initial, "specification-retained-checkpoint"))
          } yield active)(Consequence.success)
          prior <- input.fold(owner.native.loadPayloadC(store, session, current.revision.value, setup.core))(value => for {
            state <- S.startC(value, "participant", _checks)
            native <- G.observeC(setup.core)
          } yield BoundedWorkRuntime.Payload(state, repository.toString, "main", native.head,
            unrelated = Some(native.dirty.filterNot(_.path == _path))))
          _ <- owner.native.saveC(_settings, store, current, change(prior), setup.core)
        } yield ()
      }
      revision(owner, session)
    }

    private def _sql[A](body: java.sql.Connection => A): A = {
      val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
      try body(connection) finally connection.close()
    }
    private def _identity(session: String, revision: Long): String = "mechanical:" +
      java.net.URLEncoder.encode(session + ":standalone-state:" + revision, "UTF-8") + "@1"
    def stored(session: String, revision: Long): String = _sql { connection =>
      val query = connection.prepareStatement("SELECT mechanicalPayload FROM continuations WHERE id = ?")
      try {
        query.setString(1, _identity(session, revision))
        val rows = query.executeQuery()
        rows.next() shouldBe true
        rows.getString(1)
      } finally query.close()
    }
    /** Damage exactly one saved checkpoint between two runtimes. */
    def damage(session: String, revision: Long): Unit = _sql { connection =>
      val update = connection.prepareStatement("UPDATE continuations SET mechanicalPayload = ? WHERE id = ?")
      try {
        update.setString(1, _damaged)
        update.setString(2, _identity(session, revision))
        update.executeUpdate() shouldBe 1
      } finally update.close()
    }
  }
  private val _damaged = "damaged fixture record"

  private val _finding = "finding-1"
  private def _review_fix(episode: Episode, session: String): String = {
    val input = V.StandaloneReviewFixInput("sm-workflow", session, "Repair only the original finding", NonEmptyVector.one(_path),
      NonEmptyVector.of("compile", "focused"), NonEmptyVector.one("behavior"),
      NonEmptyVector.one(V.WorkflowArtifactReference("adopted-request", "1")), false, "documentation", "off", 10,
      V.WorkflowArtifactReference("original-review", "7"), "Keep the original review context",
      NonEmptyVector.one(V.StandaloneReviewFixFinding(_finding, "Explain the behavior", NonEmptyVector.one(_path), Vector.empty)))
    episode.select(_take(NativeStandaloneReviewFixStartInput.prepareC(episode.options(session), _ => input.toRecord().toJsonStringC)))
    episode.call[V.StandaloneFixView]("StandaloneFixService", "startStandaloneReviewFix",
      episode.started(session, input)*).sessionId
  }
  private def _work(view: Option[Record]): S.Work = _take(GoalPhaseNativeMetadata.normalizePublicJson(
    parser.parse(_take(view.get.toJsonStringC)).toOption.get).flatMap(_.as[S.Work].left.map(_.message))
    .fold(Consequence.stateConflict(_), Consequence.success))

  private def _candidate(episode: Episode, paths: Vector[String] = Vector.empty): S.Candidate =
    S.Candidate(episode.head, episode.tree, paths, if (paths.isEmpty) "" else "Specification-owned candidate")
  private def _on_state(change: S.State => S.State)(payload: BoundedWorkRuntime.Payload): BoundedWorkRuntime.Payload =
    payload.copy(state = change(payload.state))
  private def _task_input(session: String): V.GoalTaskInput = {
    def _unit_(name: String, dependencies: String*) = V.GoalTaskWorkUnit(name, "Explain " + name, NonEmptyVector.one(_path),
      NonEmptyVector.one(name + "-explained"), dependencies.toVector)
    V.GoalTaskInput("sm-workflow", session, "Explain the adopted term with an example", NonEmptyVector.one(_path),
      NonEmptyVector.of("compile", "focused"), NonEmptyVector.of("term-explained", "example-explained"),
      NonEmptyVector.one(V.WorkflowArtifactReference("request", "1")), false, "documentation", "off", 10, "direct-instruction",
      Vector.empty, None, None, Some(V.GoalTaskComposition(Vector(_unit_("example", "term"), _unit_("term")), Vector.empty)))
  }
  private def _start_task(episode: Episode, session: String): Unit = {
    val input = _task_input(session)
    episode.select(_take(NativeGoalTaskStartInput.prepareC(episode.options(session), _ => input.toRecord().toJsonStringC)))
    episode.call[V.GoalTaskView]("GoalTaskService", "startGoalTask",
      (Property("sessionId", session, None) +: episode.started(session, input))*).kind shouldBe "Started"
  }
  /** The first unit has passed its checks. Its assessment is still to come. */
  private def _assessed_unit(episode: Episode)(state: S.State): S.State = state.copy(stage = "Assess",
    candidate = Some(_candidate(episode)), receipts = _checks.map(_receipt(_)), semanticReference = Some(_implementation),
    conditionReport = state.input.conditions.map(name => S.Condition(name, name == "term-explained", "Specification-owned condition")),
    automaticCount = 1, ordinaryCount = 1)
  private def _delegation(role: String): S.Input = S.Input("sm-workflow", "delivery-one", "Deliver the related change",
    Vector(_path), _checks.map(_.identity), Vector("behavior"), Vector(ContextReference("specification-source", "1")), false,
    scalaLint = "off", task = Some(S.Task("direct-instruction", Vector.empty)), delegation = Some(DelegateTask.Contract(
      "specification-requester", "specification-destination", "specification-requester", "org.example.Related", role, "localized",
      Vector("dispatch", "implement", "validate", "commit", "review", "return", "adopt"), Vector("remote-push"),
      Vector(ContextReference("specification-only-direction", "1")), None, Vector.empty, "Specification-owned delivery facts only")))
  private def _accepted(episode: Episode, stage: String)(state: S.State): S.State = state.copy(stage = stage,
    candidate = Some(_candidate(episode, Vector(_path))), receipts = _checks.map(_receipt(_)), semanticReference = Some(_implementation),
    conditionReport = Vector(S.Condition("behavior", true, "Specification-owned condition")))

  "Saved bounded checkpoints" should {
    "say from the readable checkpoint whether an effect may have started" in {
      Given("any checkpoint stage and one later checkpoint that is lost")
      val payload = BoundedWorkRuntime.Payload(_take(S.startC(_delegation("destination"), "participant", _checks)),
        "/specification", "main", "a" * 40)
      def _entry_(revision: Long, cause: String) = HistoryEntry(HistorySequence(revision), InstanceRevision(revision), Lifecycle.Active, None,
        CorrelationReference("specification"), CausationReference(cause), None, None, None)
      def _loss_(stage: String, causes: String*): B.Loss = B.loss(payload.copy(state = payload.state.copy(stage = stage)), 5,
        causes.toVector.zipWithIndex.map((cause, index) => _entry_(6L + index, cause)))
      val effects = Vector("FormattingReady", "FormattingIntent", "HygieneReady", "RecordsReady", "Validate", "ValidationIntent",
        "ValidationPreparationIntent", "Implement", "Repair", "Review", "DeliveryAcceptance", "DispatchReady", "Adopted", "NoChange")
      When("the loss is classified")
      val property = Prop.forAll(Gen.oneOf(effects)) { stage => _loss_(stage, "standalone-state:6") == B.Loss.Uncertain }
      Then("a possible effect is never treated as absent")
      Test.check(Test.Parameters.default, property).passed shouldBe true
      And("an unknown stage is also uncertain, and the other losses keep their own meaning")
      _loss_("Later", "standalone-state:6") shouldBe B.Loss.Uncertain
      _loss_("Assess", "standalone-state:6") shouldBe B.Loss.Transition
      _loss_("CandidateIntent", "standalone-state:6") shouldBe B.Loss.Capture
      _loss_("CommitIntent", "standalone-state:6") shouldBe B.Loss.Commit
      And("a formatted candidate continues from its completed formatting")
      val formatted = payload.copy(formatting = Some(BoundedWorkRuntime.FormattingProgress("b" * 40, "specification", Vector.empty, 0, Vector.empty)))
      Vector("FormattingComplete", "CandidateIntent").foreach { stage =>
        B.resumed(formatted.copy(state = payload.state.copy(stage = stage)), B.Loss.Capture).state.stage shouldBe "FormattingComplete"
      }
      _loss_("Assess", "standalone-state:6", "standalone-state:7") shouldBe B.Loss.Uncertain
      _loss_("Repair", "standalone-issued:Repair", "standalone-completed:5:work", "standalone-state:8") shouldBe B.Loss.Completion
      _loss_("Repair", "standalone-issued:Repair", "standalone-completed:4:work", "standalone-state:8") shouldBe B.Loss.Unsupported
    }
    "keep the saved form of a Session that was never recovered" in {
      Given("a checkpoint without a recovery, and the same checkpoint after one")
      val payload = BoundedWorkRuntime.Payload(_take(S.startC(_delegation("requester"), "participant", _checks)),
        "/specification", "main", "a" * 40)
      val recovery = B.Recovery(5, Vector(6), 7, "request delivery-one", "Continue", WorkflowObligationReconstruction.Effort(0, 0, 0))
      val recovered = payload.copy(recoveries = Some(Vector(recovery)))
      When("both are encoded and decoded")
      val codec = DelegateTaskNativeRun.stateCodec
      Then("only the recovered one has the new field, and both keep their values")
      codec.encode(payload).noSpaces should not include "recoveries"
      codec.decode(codec.encode(payload)) shouldBe Right(payload)
      codec.decode(codec.encode(recovered)) shouldBe Right(recovered)
      And("a later owner finds the revision that first saved the checkpoint")
      B.original(recovered, 7) shouldBe 5
      B.original(recovered, 8) shouldBe 8
      B.original(payload, 7) shouldBe 7
    }
  }

  "GoalTask Advance" should {
    "continue with the affected unit and keep the finished checks after a lost checkpoint" in {
      Given("P37-04-AC-01: a unit that passed its checks, whose assessment was saved and then damaged")
      val episode = new Episode("task")
      val session = "units"
      var lost = 0L
      var before = Vector.empty[String]
      var issuedContext = Option.empty[V.WorkflowIssuedWorkContext]
      var recoveredRevision = 0L
      episode.run {
        _start_task(episode, session)
        val verified = episode.save(Owner.Task, session)(_on_state(_assessed_unit(episode)))
        lost = episode.save(Owner.Task, session)(_on_state(state => _take(S.assessC(state))))
        lost shouldBe verified + 1
        before = episode.observed
      }
      episode.damage(session, lost)
      episode.run {
        When("ordinary Advance continues the Session")
        val history = episode.record(Owner.Task, session).history
        val response = _take(episode.advanceC(Owner.Task, session))
        val view = read_value[V.GoalTaskView](response)
        Then("it derives the same assessment again and asks for the next unit only")
        view.kind shouldBe "Request"
        view.sessionId shouldBe session
        view.message should include ("Work only on unit 2, example")
        // The fixture reads the full view from the retained work. The caller also gets the note.
        read_control_value[V.GoalTaskView](response).message should include ("Recovered from revision " + (lost - 1) + " with Continue for unit term")
        val state = _state(view.state)
        state.finishedUnits.get.map(_.identity) shouldBe Vector("term")
        state.finishedUnits.get.head.result shouldBe _implementation
        state.automaticCount shouldBe 1
        val saved = episode.record(Owner.Task, session).history.filter(_.causation.value.startsWith(B.stateCause)).last
        episode.payload(Owner.Task, session, Some(saved.revision.value)).state.receipts shouldBe _checks.map(_receipt(_))
        And("the history and the damaged record are kept, and the repository is unchanged")
        episode.record(Owner.Task, session).history.take(history.size) shouldBe history
        episode.stored(session, lost) shouldBe _damaged
        episode.observed shouldBe before
        When("Advance runs again")
        val again = episode.advance[V.GoalTaskView](Owner.Task, session)
        Then("the same issued work returns")
        again.issuedWorkContext shouldBe view.issuedWorkContext
        issuedContext = again.issuedWorkContext
        recoveredRevision = episode.revision(Owner.Task, session)
      }
      (1 to 2).foreach { _ =>
        episode.run {
          val history = episode.record(Owner.Task, session).history
          val view = episode.advance[V.GoalTaskView](Owner.Task, session)
          view.issuedWorkContext shouldBe issuedContext
          episode.revision(Owner.Task, session) shouldBe recoveredRevision
          episode.record(Owner.Task, session).history shouldBe history
          episode.observed shouldBe before
        }
      }
    }
    "stop when the lost checkpoint may hide a check, or when a recovery made no progress" in {
      Given("one Session that had selected its checks and one that was already recovered at the readable checkpoint")
      val cases = Vector(
        ("selected", "UncertainEffect", (payload: BoundedWorkRuntime.Payload, _: Long) =>
          _on_state(_.copy(stage = "Validate", receipts = Vector.empty))(payload)),
        ("repeated", "NoNewEvidence", (payload: BoundedWorkRuntime.Payload, next: Long) => payload.copy(recoveries = Some(Vector(
          B.Recovery(next - 2, Vector(next - 1), next, "unit term", "Continue", WorkflowObligationReconstruction.Effort(0, 0, 0)))))))
      cases.foreach { (name, reason, change) =>
        val episode = new Episode("task-" + name)
        var lost = 0L
        episode.run {
          _start_task(episode, name)
          val first = episode.save(Owner.Task, name)(_on_state(_assessed_unit(episode)))
          episode.save(Owner.Task, name)(change(_, first + 1)) shouldBe first + 1
          lost = episode.save(Owner.Task, name)(identity)
        }
        episode.damage(name, lost)
        episode.run {
          val saved = episode.record(Owner.Task, name).history
          val before = episode.observed
          When("ordinary Advance runs twice: " + name)
          val refusals = Vector.fill(2)(episode.refusal(Owner.Task, name))
          Then("the original refusal comes first and one assessment names the owner")
          refusals.distinct.size shouldBe 1
          val reports = refusals.head.filter(_.contains("Session reconstruction assessment: "))
          reports.size shouldBe 1
          refusals.head.filterNot(_.contains("Session reconstruction assessment: ")) should not be empty
          Vector("Missing: ", "Owner: ", "are unchanged").foreach(reports.head should include (_))
          reports.head should include ("Recovery stopped: " + reason)
          And("nothing is written or run")
          episode.record(Owner.Task, name).history shouldBe saved
          episode.observed shouldBe before
        }
      }
    }
  }

  "DelegateTask Advance" should {
    "return an existing commit once and leave adoption to the requester" in {
      Given("P37-04-AC-02: a destination that made its commit and a requester that received it, both with a lost checkpoint")
      val episode = new Episode("delegate")
      val destination = DelegateTask.sessionIdentity(_delegation("destination"))
      val requester = DelegateTask.sessionIdentity(_delegation("requester"))
      var completed = 0L
      var received = 0L
      var commit = ""
      var returned = Option.empty[Record]
      var receivedAgain = Option.empty[S.State]
      var receivedAgainRevision = 0L
      def _observation_(event: String, result: Option[Record] = None) = V.DelegateTaskObservationInput(requester, event,
        V.WorkflowArtifactReference("specification-transport-" + event, "1"), Some(destination), result, None,
        "Specification-owned observation", None)
      def _observe_(input: V.DelegateTaskObservationInput): V.DelegateTaskView =
        episode.whole(episode.call[V.DelegateTaskView]("DelegateTaskDeliveryService", "observeDelegateTaskDelivery",
          Property("input", input, None)))
      episode.run {
        episode.write("delivered text\n")
        episode.save(Owner.Delegate, destination, Some(_delegation("destination")))(_on_state(_accepted(episode, "CommitIntent")))
        episode.save(Owner.Delegate, requester, Some(_delegation("requester")))(_on_state(_.copy(stage = "DispatchReady")))
        completed = episode.save(Owner.Delegate, destination)(identity)
        _git(episode.repository, "commit", "-m", "delivered text")
        commit = episode.head
        _state(_observe_(_observation_("dispatch-observed")).state).stage shouldBe "AwaitResult"
      }
      episode.damage(destination, completed)
      episode.run {
        When("the destination advances after its acknowledgment was lost")
        val view = episode.delegate(destination)
        Then("it returns the commit that Git shows, without another commit")
        view.kind shouldBe "Return"
        val state = _state(view.state)
        state.stage shouldBe "ReturnReady"
        state.commit.map(_.identity) shouldBe Some(commit)
        state.receipts shouldBe _checks.map(_receipt(_))
        view.message should include ("with Continue for request delivery-one")
        episode.head shouldBe commit
        returned = view.state
        val repeated = episode.delegate(destination)
        _state(repeated.state) shouldBe state
        repeated.message should not include "Recovered from revision"
        _state(_observe_(_observation_("result-received", returned)).state).stage shouldBe "ResultReceived"
        received = episode.revision(Owner.Delegate, requester)
      }
      episode.damage(requester, received)
      episode.run {
        When("the requester advances after it lost the received result")
        val waiting = episode.delegate(requester)
        Then("it waits for that result again and claims no adoption")
        waiting.kind shouldBe "Wait"
        waiting.message should include ("Recovered from revision")
        _state(waiting.state).stage shouldBe "AwaitResult"
        _state(waiting.state).delivery.get.returned shouldBe None
        When("the same result is observed again")
        val state = _state(_observe_(_observation_("result-received", returned)).state)
        Then("it is attached once, adoption is still open, and the destination is unchanged")
        state.stage shouldBe "ResultReceived"
        state.delivery.get.artifactSelection shouldBe None
        _state(episode.delegate(destination).state) shouldBe _state(returned)
        episode.head shouldBe commit
        receivedAgain = Some(state)
        receivedAgainRevision = episode.revision(Owner.Delegate, requester)
      }
      (1 to 2).foreach { _ =>
        episode.run {
          val history = episode.record(Owner.Delegate, requester).history
          val before = episode.observed
          val view = episode.delegate(requester)
          _state(view.state) shouldBe receivedAgain.get
          episode.revision(Owner.Delegate, requester) shouldBe receivedAgainRevision
          episode.record(Owner.Delegate, requester).history shouldBe history
          episode.observed shouldBe before
          episode.head shouldBe commit
        }
      }
    }
    "keep the assigned work until a corrected result replaces a refused one" in {
      Given("P37-04-AC-02: a destination with issued work")
      val episode = new Episode("delegate-corrected", BoundedWorkExecutionAdmissionFixture.logicalParameters)
      val session = DelegateTask.sessionIdentity(_delegation("destination"))
      episode.run {
        episode.save(Owner.Delegate, session, Some(_delegation("destination")))(identity)
        val issued = episode.advance[V.DelegateTaskView](Owner.Delegate, session)
        issued.kind shouldBe "Request"
        val work = _work(issued.work)
        val role = work.operatingProfile.flatMap(_.dispatchDecision).fold("ordinary")(_.role)
        def _submit_(name: String, satisfied: Boolean, summary: String): Consequence[OperationResponse] = {
          val reference = V.WorkflowArtifactReference(name, "1")
          episode.callC("DelegateTaskService", "submitDelegateTaskWorkResult", Property("sessionId", session, None),
            Property("issuedWorkContext", issued.issuedWorkContext.get, None),
            Property("result", V.DelegateTaskWorkResult("completed", summary, Vector.empty,
              NonEmptyVector.one(V.DelegateTaskCondition("behavior", satisfied, "Specification-owned condition")), Vector.empty, None, None), None),
            Property("resultReference", reference, None),
            Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(reference), Some("fixture-worker"), None,
              Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", "fixture-worker", role))), None))
        }
        val before = episode.record(Owner.Delegate, session).history
        When("its result is refused")
        _submit_("refused-result", false, "Incomplete result").isSuccess shouldBe false
        Then("nothing is recorded and the same work stays assigned")
        episode.record(Owner.Delegate, session).history shouldBe before
        episode.advance[V.DelegateTaskView](Owner.Delegate, session).issuedWorkContext shouldBe issued.issuedWorkContext
        When("the corrected result uses the same assignment")
        read_value[V.DelegateTaskView](_take(_submit_("corrected-result", true, "Corrected result"))).kind shouldBe "Submitted"
        Then("it completes that work once")
        val completed = episode.record(Owner.Delegate, session)
        completed.history.dropRight(1) shouldBe before
        completed.causation.value should startWith (B.completedCause + work.sourceRevision + ":")
        And("a different late result is refused")
        _submit_("late-result", true, "Another result").isSuccess shouldBe false
        episode.record(Owner.Delegate, session).history shouldBe completed.history
      }
    }
    "wait for the owner when Git does not show the selected commit" in {
      Given("a lost checkpoint after a commit was selected, with only the staged change in Git")
      val episode = new Episode("delegate-uncertain")
      val session = DelegateTask.sessionIdentity(_delegation("destination"))
      var lost = 0L
      episode.run {
        episode.write("undelivered text\n")
        episode.save(Owner.Delegate, session, Some(_delegation("destination")))(_on_state(_accepted(episode, "CommitReady")))
        lost = episode.save(Owner.Delegate, session)(_on_state(_.copy(stage = "CommitIntent")))
      }
      episode.damage(session, lost)
      episode.run {
        val before = episode.observed
        When("ordinary Advance runs")
        val refusal = episode.refusal(Owner.Delegate, session)
        Then("the commit is reported as uncertain and is not made")
        refusal.exists(_.contains("Session reconstruction assessment: ")) shouldBe true
        refusal.exists(_.contains("UncertainEffect")) shouldBe true
        episode.revision(Owner.Delegate, session) shouldBe lost
        episode.observed shouldBe before
      }
    }
  }

  "Standalone Fix Advance" should {
    "retain the last repair decision and exhausted limit across fresh runtimes" in {
      // Receipts here are deterministic specification inputs; no SBT process runs.
      Vector(9, 10).foreach { spent =>
        val episode = new Episode("repair-limit-" + spent, BoundedWorkExecutionAdmissionFixture.logicalParameters)
        var session = ""
        var saved = Option.empty[BoundedWorkRuntime.Payload]
        var revision = 0L
        var checkpointRevision = 0L
        var repository = Vector.empty[String]
        var work = Option.empty[V.WorkflowIssuedWorkContext]
        episode.run {
          val name = "limit-" + spent
          val input = V.StandaloneFixInput("sm-workflow", name, "Repair only the guide", NonEmptyVector.one(_path),
            NonEmptyVector.of("compile", "focused"), NonEmptyVector.one("behavior"),
            NonEmptyVector.one(V.WorkflowArtifactReference("adopted-request", "1")), false, "documentation", "off", 10, None, compatibilityReview = None)
          episode.select(_take(NativeStandaloneFixStartInput.prepareC(episode.options(name), _ => input.toRecord().toJsonStringC)))
          session = episode.call[V.StandaloneFixView]("StandaloneFixService", "startStandaloneFix",
            episode.started(name, input)*).sessionId
          episode.save(Owner.Fix, session)(_on_state { state =>
            _take(for {
              candidate <- S.candidateC(state.copy(automaticCount = spent, ordinaryCount = spent), _candidate(episode))
              first <- S.intentC(candidate)
              passed <- S.observedC(first, _receipt(_checks.head))
              second <- S.intentC(passed)
              failed <- S.observedC(second, _receipt(_checks.last, false))
            } yield failed)
          })
          val view = episode.advance[V.StandaloneFixView](Owner.Fix, session)
          view.kind shouldBe (if (spent == 9) "Request" else "Human")
          if (spent == 9) view.issuedWorkContext should not be None
          else view.issuedWorkContext shouldBe None
          work = view.issuedWorkContext
          checkpointRevision = episode.record(Owner.Fix, session).history.reverse
            .find(_.causation.value.startsWith(B.stateCause)).get.revision.value
          saved = Some(episode.payload(Owner.Fix, session, Some(checkpointRevision)))
          saved.get.state.automaticCount shouldBe spent
          saved.get.state.ordinaryCount shouldBe spent
          saved.get.state.receipts shouldBe Vector(_receipt(_checks.head), _receipt(_checks.last, false))
          if (spent == 10) saved.get.state.message shouldBe S.exhaustedRepairMessage
          revision = episode.revision(Owner.Fix, session)
          repository = episode.observed
        }
        (1 to 2).foreach { _ =>
          episode.run {
            val history = episode.record(Owner.Fix, session).history
            val view = episode.advance[V.StandaloneFixView](Owner.Fix, session)
            view.kind shouldBe (if (spent == 9) "Request" else "Human")
            view.issuedWorkContext shouldBe work
            episode.payload(Owner.Fix, session, Some(checkpointRevision)) shouldBe saved.get
            episode.revision(Owner.Fix, session) shouldBe revision
            episode.record(Owner.Fix, session).history shouldBe history
            episode.observed shouldBe repository
          }
        }
      }
    }
    "retain one last repair reservation and its outcome across fresh runtimes" in {
      // The prior count, check receipts and worker answer are specification data.
      val episode = new Episode("last-repair-sequence", BoundedWorkExecutionAdmissionFixture.logicalParameters)
      var session = ""
      var issued = Option.empty[V.StandaloneFixView]
      var pendingRevision = 0L
      var pendingRecord = Option.empty[InstanceRecord]
      var pendingRepository = Vector.empty[String]
      var pendingCheckpoint = 0L
      var pendingPayload = Option.empty[BoundedWorkRuntime.Payload]
      val reference = V.WorkflowArtifactReference("fixture-last-repair-outcome", "1")
      episode.run {
        val name = "last-repair-sequence"
        val input = V.StandaloneFixInput("sm-workflow", name, "Repair only the guide", NonEmptyVector.one(_path),
          NonEmptyVector.of("compile", "focused"), NonEmptyVector.one("behavior"),
          NonEmptyVector.one(V.WorkflowArtifactReference("adopted-request", "1")), false, "documentation", "off", 10, None, compatibilityReview = None)
        episode.select(_take(NativeStandaloneFixStartInput.prepareC(episode.options(name), _ => input.toRecord().toJsonStringC)))
        session = episode.call[V.StandaloneFixView]("StandaloneFixService", "startStandaloneFix",
          episode.started(name, input)*).sessionId
        episode.save(Owner.Fix, session)(_on_state { state =>
          _take(for {
            candidate <- S.candidateC(state.copy(automaticCount = 9, ordinaryCount = 9), _candidate(episode))
            first <- S.intentC(candidate)
            passed <- S.observedC(first, _receipt(_checks.head))
            second <- S.intentC(passed)
            failed <- S.observedC(second, _receipt(_checks.last, false))
          } yield failed)
        })
        issued = Some(episode.advance[V.StandaloneFixView](Owner.Fix, session))
        issued.get.kind shouldBe "Request"
        _work(issued.get.work).kind shouldBe "Repair"
        pendingRevision = episode.revision(Owner.Fix, session)
        pendingRecord = Some(episode.record(Owner.Fix, session))
        pendingCheckpoint = pendingRecord.get.history.reverse.find(_.causation.value.startsWith(B.stateCause)).get.revision.value
        pendingPayload = Some(episode.payload(Owner.Fix, session, Some(pendingCheckpoint)))
        pendingPayload.get.state.automaticCount shouldBe 9
        pendingPayload.get.state.ordinaryCount shouldBe 9
        pendingRepository = episode.observed
      }
      (1 to 2).foreach { _ =>
        episode.run {
          val again = episode.advance[V.StandaloneFixView](Owner.Fix, session)
          again.kind shouldBe "Request"
          again.issuedWorkContext shouldBe issued.get.issuedWorkContext
          _work(again.work) shouldBe _work(issued.get.work)
          episode.payload(Owner.Fix, session, Some(pendingCheckpoint)) shouldBe pendingPayload.get
          episode.revision(Owner.Fix, session) shouldBe pendingRevision
          episode.record(Owner.Fix, session).history shouldBe pendingRecord.get.history
          episode.observed shouldBe pendingRepository
        }
      }
      var settled = Option.empty[BoundedWorkRuntime.Payload]
      var settledRevision = 0L
      var settledCheckpoint = 0L
      var settledRecord = Option.empty[InstanceRecord]
      episode.run {
        val work = _work(issued.get.work)
        val result = V.StandaloneFixWorkResult("completed", "Fixture repair completed", Vector.empty,
          NonEmptyVector.one(V.StandaloneFixCondition("behavior", true, "Fixture result; validation remains")),
          Vector.empty, None, None, Vector.empty)
        def submit() = episode.callC("StandaloneFixService", "submitStandaloneFixWorkResult",
          Property("sessionId", session, None), Property("issuedWorkContext", issued.get.issuedWorkContext.get, None),
          Property("result", result, None), Property("resultReference", reference, None),
          Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(reference), Some("fixture-fix-worker"), None,
            Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", "fixture-fix-worker",
              work.operatingProfile.get.dispatchDecision.get.role))), None))
        read_value[V.StandaloneFixView](_take(submit())).kind shouldBe "Submitted"
        episode.advance[V.StandaloneFixView](Owner.Fix, session).kind shouldBe "Wait"
        val currentRecord = episode.record(Owner.Fix, session)
        settledCheckpoint = currentRecord.history.reverse.find(_.causation.value.startsWith(B.stateCause)).get.revision.value
        val current = episode.payload(Owner.Fix, session, Some(settledCheckpoint))
        current.state.automaticCount shouldBe 10
        current.state.ordinaryCount shouldBe 10
        current.state.semanticReference shouldBe Some(ContextReference(reference.identity, reference.revision))
        submit().isSuccess shouldBe false
        settled = Some(current)
        settledRevision = episode.revision(Owner.Fix, session)
        settledRecord = Some(episode.record(Owner.Fix, session))
      }
      (1 to 2).foreach { _ =>
        episode.run {
          // Reopen the retained completed repair through the public owner path. Admission may
          // prepare validation work, so retain repair facts rather than requiring no history delta.
          episode.payload(Owner.Fix, session, Some(settledCheckpoint)) shouldBe settled.get
          episode.advance[V.StandaloneFixView](Owner.Fix, session).kind shouldBe "Wait"
          val state = episode.payload(Owner.Fix, session).state
          state.automaticCount shouldBe 10
          state.ordinaryCount shouldBe 10
          state.semanticReference shouldBe Some(ContextReference(reference.identity, reference.revision))
          episode.observed shouldBe pendingRepository
        }
      }
      var exhaustedCheckpoint = 0L
      var exhaustedState = Option.empty[S.State]
      episode.run {
        // Model the next selected check's failure without running SBT.
        exhaustedCheckpoint = episode.save(Owner.Fix, session)(_on_state { state =>
          val intent = _take(S.intentC(state.copy(stage = "Validate", receipts = Vector.empty, pendingCheck = None)))
          _take(S.observedC(intent, _receipt(_checks.head, false)))
        })
        val exhausted = episode.advance[V.StandaloneFixView](Owner.Fix, session)
        exhausted.kind shouldBe "Human"
        exhausted.issuedWorkContext shouldBe None
        val state = episode.payload(Owner.Fix, session, Some(exhaustedCheckpoint)).state
        episode.revision(Owner.Fix, session) should be >= exhaustedCheckpoint
        state.automaticCount shouldBe 10
        state.ordinaryCount shouldBe 10
        state.semanticReference shouldBe Some(ContextReference(reference.identity, reference.revision))
        state.receipts shouldBe Vector(_receipt(_checks.head, false))
        state.message shouldBe S.exhaustedRepairMessage
        exhaustedState = Some(state)
      }
      (1 to 2).foreach { _ =>
        episode.run {
          episode.payload(Owner.Fix, session, Some(exhaustedCheckpoint)).state shouldBe exhaustedState.get
          val exhausted = episode.advance[V.StandaloneFixView](Owner.Fix, session)
          exhausted.kind shouldBe "Human"
          exhausted.issuedWorkContext shouldBe None
          val state = episode.payload(Owner.Fix, session).state
          state.automaticCount shouldBe 10
          state.ordinaryCount shouldBe 10
          state.semanticReference shouldBe Some(ContextReference(reference.identity, reference.revision))
          state.receipts shouldBe Vector(_receipt(_checks.head, false))
          state.message shouldBe S.exhaustedRepairMessage
        }
      }
    }
    "capture a formatted candidate again without formatting it again" in {
      Given("P37-04-AC-04: a candidate that was formatted and staged, whose capture record was lost")
      val stages = Vector("FormattingComplete", "CandidateIntent")
      stages.foreach { readable =>
        val episode = new Episode("capture", BoundedWorkExecutionAdmissionFixture.logicalParameters)
        var session = ""
        var lost = 0L
        var captured = Option.empty[BoundedWorkRuntime.Payload]
        var capturedRevision = 0L
        var checkpointRevision = 0L
        var capturedWork = Option.empty[V.WorkflowIssuedWorkContext]
        var capturedRepository = Vector.empty[String]
        episode.run {
          session = _review_fix(episode, "capture")
          val progress = BoundedWorkRuntime.FormattingProgress(episode.tree, "sm-workflow-repository", Vector.empty, 0, Vector.empty)
          episode.save(Owner.Fix, session)(payload =>
            _on_state(_.copy(stage = readable))(payload).copy(formatting = Some(progress)))
          episode.write("formatted text\n")
          lost = episode.save(Owner.Fix, session)(_on_state(_.copy(stage = "CandidateIntent")))
        }
        episode.damage(session, lost)
        episode.run {
          val before = episode.observed
          When("ordinary Advance continues from the readable stage " + readable)
          val response = _take(episode.advanceC(Owner.Fix, session))
          Then("the candidate is captured from its completed formatting")
          val recoveredView = read_control_value[V.StandaloneFixView](response)
          recoveredView.message should include ("Recovered from revision " + (lost - 1))
          recoveredView.kind shouldBe "Request"
          capturedWork = recoveredView.issuedWorkContext
          capturedWork should not be None
          val revisions = episode.record(Owner.Fix, session).history.filter(entry => entry.revision.value > lost &&
            entry.causation.value.startsWith(B.stateCause)).map(_.revision.value)
          val saved = revisions.map(revision => episode.payload(Owner.Fix, session, Some(revision)))
          saved.map(_.state.stage).distinct shouldBe Vector("FormattingComplete", "CandidateIntent", "Repair")
          saved.last.state.candidate.map(value => (value.tree, value.paths)) shouldBe Some((episode.tree, Vector(_path)))
          And("the original finding is kept and the repository is unchanged")
          saved.last.state.findings shouldBe Vector(_finding + ": Explain the behavior")
          episode.observed shouldBe before
          checkpointRevision = revisions.last
          captured = Some(episode.payload(Owner.Fix, session, Some(checkpointRevision)))
          capturedRevision = episode.revision(Owner.Fix, session)
          capturedRepository = before
        }
        (1 to 2).foreach { _ =>
          episode.run {
            val history = episode.record(Owner.Fix, session).history
            val view = episode.advance[V.StandaloneFixView](Owner.Fix, session)
            view.kind shouldBe "Request"
            view.issuedWorkContext shouldBe capturedWork
            episode.payload(Owner.Fix, session, Some(checkpointRevision)) shouldBe captured.get
            episode.revision(Owner.Fix, session) shouldBe capturedRevision
            episode.record(Owner.Fix, session).history shouldBe history
            episode.observed shouldBe capturedRepository
          }
        }
      }
    }
    "apply a retained answer again and keep the original failure or finding" in {
      Given("P37-04-AC-04: a failed check and an original review finding, each answered with a needed decision")
      def _fix_(episode: Episode, session: String): String = {
        val input = V.StandaloneFixInput("sm-workflow", session, "Repair only the guide", NonEmptyVector.one(_path),
          NonEmptyVector.of("compile", "focused"), NonEmptyVector.one("behavior"),
          NonEmptyVector.one(V.WorkflowArtifactReference("adopted-request", "1")), false, "documentation", "off", 10, None, compatibilityReview = None)
        episode.select(_take(NativeStandaloneFixStartInput.prepareC(episode.options(session), _ => input.toRecord().toJsonStringC)))
        val started = episode.call[V.StandaloneFixView]("StandaloneFixService", "startStandaloneFix", episode.started(session, input)*)
        episode.save(Owner.Fix, started.sessionId)(_on_state(state => _take(for {
          candidate <- S.candidateC(state, _candidate(episode))
          intent <- S.intentC(candidate)
          failed <- S.observedC(intent, _receipt(_checks.head, false))
        } yield failed)))
        started.sessionId
      }
      val entries = Vector[(String, Vector[V.StandaloneReviewFixDisposition], (Episode, String) => String)](
        ("fix", Vector.empty, _fix_),
        ("review-fix", Vector(V.StandaloneReviewFixDisposition(_finding, "unresolved", "semantic", "A person must decide",
          Vector.empty, Vector.empty)), _review_fix(_, _)))
      entries.foreach { (name, dispositions, start) =>
        val episode = new Episode(name, BoundedWorkExecutionAdmissionFixture.logicalParameters)
        var session = ""
        var expected = Option.empty[BoundedWorkRuntime.Payload]
        var recovered = Option.empty[BoundedWorkRuntime.Payload]
        var recoveredRevision = 0L
        var recoveredRepository = Vector.empty[String]
        var lost = 0L
        episode.run {
          session = start(episode, name)
          val issued = episode.advance[V.StandaloneFixView](Owner.Fix, session)
          issued.kind shouldBe "Request"
          val work = _work(issued.work)
          work.kind shouldBe "Repair"
          val reference = V.WorkflowArtifactReference(name + "-answer", "1")
          val result = V.StandaloneFixWorkResult("decision-needed", "A person must choose the wording", Vector("The wording is open"),
            NonEmptyVector.one(V.StandaloneFixCondition("behavior", false, "Not decided")), Vector("Which wording applies?"),
            None, None, dispositions)
          episode.call[V.StandaloneFixView]("StandaloneFixService", "submitStandaloneFixWorkResult",
            Property("sessionId", session, None), Property("issuedWorkContext", issued.issuedWorkContext.get, None),
            Property("result", result, None), Property("resultReference", reference, None),
            Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(reference), Some("fixture-fix-worker"), None,
              Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", "fixture-fix-worker",
                work.operatingProfile.get.dispatchDecision.get.role))), None)).kind shouldBe "Submitted"
          episode.advance[V.StandaloneFixView](Owner.Fix, session).kind shouldBe "Human"
          expected = Some(episode.payload(Owner.Fix, session))
          lost = episode.revision(Owner.Fix, session)
        }
        episode.damage(session, lost)
        episode.run {
          val before = episode.observed
          When("ordinary Advance continues after the applied answer was lost: " + name)
          val view = episode.advance[V.StandaloneFixView](Owner.Fix, session)
          Then("the retained answer gives the same open decision without new work")
          view.kind shouldBe "Human"
          view.issuedWorkContext shouldBe None
          view.message should include ("Recovered from revision")
          val actual = episode.payload(Owner.Fix, session)
          actual.copy(recoveries = None) shouldBe expected.get
          And("the original failure or finding, its checks and the counts are kept")
          if (name == "fix") actual.state.receipts shouldBe Vector(_receipt(_checks.head, false))
          else actual.state.input.reviewOrigin.get.findings.map(_.identity) shouldBe Vector(_finding)
          actual.state.selected shouldBe _checks
          actual.state.commit shouldBe None
          actual.recoveries.get.map(value => (value.damaged, value.saved)) shouldBe Vector((Vector(lost), lost + 1))
          episode.observed shouldBe before
          recovered = Some(actual)
          recoveredRevision = episode.revision(Owner.Fix, session)
          recoveredRepository = before
        }
        // Each call opens a new runtime over the same SQLite store and checkout.
        // The receipt and the semantic decision above are fixture data, not SBT or provider results.
        (1 to 2).foreach { _ =>
          episode.run {
            val history = episode.record(Owner.Fix, session).history
            val view = episode.advance[V.StandaloneFixView](Owner.Fix, session)
            view.kind shouldBe "Human"
            view.issuedWorkContext shouldBe None
            episode.payload(Owner.Fix, session) shouldBe recovered.get
            episode.revision(Owner.Fix, session) shouldBe recoveredRevision
            episode.record(Owner.Fix, session).history shouldBe history
            episode.observed shouldBe recoveredRepository
          }
        }
      }
    }
  }
}
