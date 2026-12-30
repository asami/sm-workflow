package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.syntax.*
import io.circe.{Json, parser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.sql.{Connection, DriverManager}
import org.goldenport.cncf.subsystem.GenericSubsystemDescriptor
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.{Record, RecordPresentable}
import org.goldenport.record.io.RecordDecoder
import org.scalatest.{BeforeAndAfterAll, GivenWhenThen}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseAcceptanceBoundary as A
import NativeSessionReconstructionCases.*
import NativeWorkflowCliFixture as F
import SplitPhaseExplicitPartitionFixture.take

/** The vocabulary of the recovery cases. A case is data only: it names an
  * episode, a saved moment, the retained record where the readable history ends,
  * the loss, and the required actions.
  */
private[admission] object NativeSessionReconstructionCases {
  /** Interrupted: the history ends at the selected record. Damaged: that record
    * also cannot be decoded. Removed: the Session record does not exist. */
  enum Loss { case Interrupted, Damaged, Removed }
  /** The last retained record whose label contains every text. earlier skips that
    * many later matches. */
  final case class Point(texts: Vector[String], earlier: Int = 0)
  /** Finishes: ordinary Advance continues at once. Stops: Advance reports the text
    * without an effect, and continues after the owner restores the record. Both then
    * need exactly the listed issued works and number of started checks. */
  enum Expected(val works: Vector[String], val checks: Int) {
    case Finishes(required: Vector[String], started: Int) extends Expected(required, started)
    case Stops(reason: String, required: Vector[String], started: Int) extends Expected(required, started)
  }
  /** repository selects the moment of the source when it differs from the records.
    * observed is the actual behavior where the prepared expectation is not met. */
  final case class Case(name: String, episode: String, moment: String, point: Point, loss: Loss, expected: Expected,
    repository: Option[String] = None, observed: Option[Expected] = None)
  /** One answer of an ordinary Advance. */
  final case class Reply(exitCode: Int, kind: String, work: Option[String], human: Boolean, text: String, result: F.Result)
  /** The facts of a finished episode that every recovery must reproduce. */
  final case class Outcome(kind: String, commits: Int, tree: String, status: String, pushed: Boolean,
    publications: Int)
  /** The compact answer of a bounded workflow and its references to details. */
  final case class Control(kind: String, work: Option[Record], retained: Option[V.WorkflowRetainedWorkReference],
    summary: Option[Record], materials: Vector[V.WorkflowRetainedFieldReference], view: RecordPresentable)
  /** The complete answer after its details were read. */
  final case class Detail(work: Option[Record], issued: Option[V.WorkflowIssuedWorkContext], view: RecordPresentable)
  final case class Run(works: Vector[String], checks: Int, prompts: Int, confirmations: Int, designs: Int, outcome: Outcome)
  /** An authority confirmation of the host. It is neither semantic work nor a question. */
  val authority = "Authority"
  /** A Phase or Step design that the caller supplies before the implementation. */
  val design = "Design"
  final case class Observation(selected: Case, set: String, stopped: Option[String], run: Option[Run], intact: Option[Outcome])
}

/** Setup of retained records in one isolated store. No product code uses it. */
private[admission] object NativeSessionReconstructionStore {
  /** The designs that the retained history of a GoalPhase Session already asked for. */
  def designs(root: Path, session: String): Int = labels(root, session).count(_.contains(GoalPhaseStrategy.intentCause))
  private val _prefix = "cncf.workflow-json.v1:"
  private val _damaged = "damaged fixture record"
  private final case class Entry(revision: Long, label: String, suspended: Boolean)
  private final case class Mechanical(id: String, revision: Long, label: String)
  private final case class Issued(id: String, issued: Long)

  private def _with[A](root: Path)(body: Connection => A): A = {
    val connection = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("workflow.sqlite"))
    try body(connection) finally connection.close()
  }
  private def _query(connection: Connection, sql: String): Vector[Vector[Option[String]]] = {
    val statement = connection.createStatement()
    try {
      val rows = statement.executeQuery(sql)
      val columns = rows.getMetaData.getColumnCount
      Iterator.continually(rows).takeWhile(_.next()).map(row =>
        (1 to columns).toVector.map(index => Option(row.getString(index)))).toVector
    } finally statement.close()
  }
  private def _update(connection: Connection, sql: String, values: Any*): Unit = {
    val statement = connection.prepareStatement(sql)
    try {
      values.zipWithIndex.foreach((value, index) => statement.setObject(index + 1, value.asInstanceOf[AnyRef]))
      require(statement.executeUpdate() == 1, "Setup changes exactly one retained record: " + sql)
    } finally statement.close()
  }
  private def _json(payload: String): Json = parser.parse(payload.drop(payload.indexOf('{'))).fold(throw _, identity)
  private def _find(json: Json, name: String): Option[Json] = json.asObject.flatMap(fields =>
    fields(name).orElse(fields.values.iterator.flatMap(_find(_, name)).nextOption()))
  private def _record(connection: Connection, session: String): Json =
    _query(connection, "SELECT id, recordPayload FROM instances").collectFirst {
      case Vector(Some(`session`), Some(payload)) => _json(payload)
    }.getOrElse(throw new IllegalArgumentException("The store holds no Session " + session))
  private def _revision(json: Json, name: String): Long = json.hcursor.downField(name).focus
    .flatMap(value => value.asNumber.flatMap(_.toLong).orElse(value.asString.flatMap(_.toLongOption)))
    .getOrElse(throw new IllegalArgumentException("A retained record needs " + name))
  private def _mechanical(connection: Connection, session: String): Vector[Mechanical] =
    _query(connection, "SELECT id, mechanicalPayload FROM continuations WHERE mechanicalPayload IS NOT NULL").collect {
      case Vector(Some(id), Some(payload)) if payload.startsWith(_prefix) => id -> _json(payload)
    }.filter(_._2.hcursor.get[String]("instance").toOption.contains(session)).map { (id, json) =>
      val body = json.hcursor.downField("payload").focus.getOrElse(Json.Null)
      val stage = _find(body, "stage").flatMap(_.asString).map(name =>
        name + "/" + _find(body, "receipts").flatMap(_.asArray).fold(0)(_.size))
      Mechanical(id, _revision(json, "nextRevision"),
        (json.hcursor.downField("reference").get[String]("identity").toOption.toVector ++ stage).mkString(" "))
    }
  private def _history(connection: Connection, session: String): Vector[Entry] = {
    val labels = _mechanical(connection, session).groupMap(_.revision)(_.label)
    val entries = _record(connection, session).hcursor.get[Vector[Json]]("history").fold(throw _, identity)
    val suspended = entries.filter(_.hcursor.downField("suspension").focus.exists(!_.isNull)).map(_revision(_, "revision")).toSet
    entries.map { json =>
      val revision = _revision(json, "revision")
      val role = if (suspended(revision)) Vector("issued") else if (suspended(revision - 1)) Vector("answered") else Vector.empty
      Entry(revision, (Vector("progression", "causation").flatMap(name => json.hcursor.get[String](name).toOption) ++
        role ++ labels.getOrElse(revision, Vector.empty)).mkString(" ").replace(session, "<S>"), suspended(revision))
    }
  }
  /** An issued work is retained by the first suspended entry from its number on. */
  private def _issued(connection: Connection, session: String, history: Vector[Entry]): Vector[Issued] =
    _query(connection, "SELECT id FROM continuations WHERE mechanicalPayload IS NULL").flatMap(_.head)
      .filter(_.startsWith(session + ":")).flatMap { id =>
        id.drop(id.lastIndexOf(':') + 1).toLongOption.flatMap(number =>
          history.find(entry => entry.suspended && entry.revision >= number)).map(entry => Issued(id, entry.revision))
      }

  def labels(root: Path, session: String): Vector[String] = _with(root)(connection =>
    _history(connection, session).map(entry => entry.revision.toString + " " + entry.label))
  /** Every retained row, for a comparison before and after a refused Advance. */
  def rows(root: Path): Vector[Vector[Option[String]]] = _with(root)(connection =>
    Vector("instances", "continuations").flatMap(table => _query(connection, "SELECT * FROM " + table + " ORDER BY id")))

  def lose(root: Path, session: String, point: Point, loss: Loss): Unit = _with(root) { connection =>
    if (loss == Loss.Removed) _update(connection, "DELETE FROM instances WHERE id = ?", session)
    else {
      val history = _history(connection, session)
      val last = history.reverse.filter(entry => point.texts.forall(entry.label.contains(_))).drop(point.earlier).headOption
        .getOrElse(throw new IllegalArgumentException("No retained record has " + point + " in:\n" +
          history.map(entry => entry.revision.toString + " " + entry.label).mkString("\n"))).revision
      val mechanical = _mechanical(connection, session)
      val issued = _issued(connection, session, history)
      val record = _record(connection, session)
      val entries = record.hcursor.get[Vector[Json]]("history").fold(throw _, identity).filter(_revision(_, "revision") <= last)
      _update(connection, "UPDATE instances SET recordPayload = ?, cncf_revision = ? WHERE id = ?",
        _prefix + record.mapObject(_.add("history", entries.asJson).add("current", entries.last)).noSpaces, last + 1, session)
      (mechanical.filter(_.revision > last).map(_.id) ++ issued.filter(_.issued > last).map(_.id))
        .foreach(id => _update(connection, "DELETE FROM continuations WHERE id = ?", id))
      issued.filter(_.issued == last).foreach(value => _update(connection,
        "UPDATE continuations SET completionPayload = NULL, cncf_revision = 1 WHERE id = ?", value.id))
      if (loss == Loss.Damaged) {
        val answered = issued.filter(_.issued == last - 1).map(_.id)
        if (answered.nonEmpty) answered.foreach(id =>
          _update(connection, "UPDATE continuations SET completionPayload = ? WHERE id = ?", _damaged, id))
        else {
          val lost = mechanical.filter(_.revision == last).map(_.id)
          require(lost.size == 1, "Only a result or a transition record can be damaged: " + point)
          _update(connection, "UPDATE continuations SET mechanicalPayload = ? WHERE id = ?", _damaged, lost.head)
        }
      }
    }
  }
  /** The form that an earlier version saved: a start without a repair policy. */
  def legacyStart(root: Path, session: String): Unit = _with(root) { connection =>
    val (id, payload) = _query(connection, "SELECT id, mechanicalPayload FROM continuations WHERE mechanicalPayload IS NOT NULL").collectFirst {
      case Vector(Some(id), Some(text)) if id.endsWith("ordered-start@1") => id -> _json(text)
    }.getOrElse(throw new IllegalArgumentException("The GoalPhase Session has no start record"))
    val policy = payload.hcursor.downField("payload").downField("value").downField("payload").downField("repairPolicy")
    require(policy.focus.nonEmpty, "The start record has no repair policy to omit")
    _update(connection, "UPDATE continuations SET mechanicalPayload = ? WHERE id = ?",
      _prefix + policy.delete.top.get.noSpaces, id)
  }
}

/** The product Git plan of an ordinary synchronization host. */
private[admission] object NativeSessionReconstructionSyncPlan extends Phase69ConfiguredRepositoryFixture {
  def plan(scenario: F.Scenario): Json = {
    val base = process_plan(scenario.root, "Equal", scenario.host.goal)
    val program = TypedSbtHostPlanFixture.plan(scenario.root, TypedSbtHostPlanFixture.normalExecutable, Vector(1))
      .hcursor.get[Vector[Json]]("sbtPrograms").fold(throw _, identity).head
    val capability = program.hcursor.get[Json]("capability").fold(throw _, identity)
    base.mapObject(fields => fields.add("sbtPrograms", Json.arr(program)).add("grants", fields("grants").get.mapArray(
      _.map(_.mapObject(grant => grant.add("capabilities", grant("capabilities").get.mapArray(_ :+ capability)))))))
  }
}

/** Recovery of every workflow through the installed CNCF command and the packaged
  * candidate. One process runs each public Operation. Every episode runs once for
  * real, and each case then loses a part of its saved record in the same isolated
  * host. The losses, requests, edits and review judgments are SPECIFICATION-OWNED.
  * Checks, commits, the synchronization push and the tiny local publication are real.
  * No AI provider or network is used.
  * @since   Dec. 25, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
private[admission] abstract class NativeSessionReconstructionEpisodes(report: String) extends AnyWordSpec with Matchers
    with GivenWhenThen with BeforeAndAfterAll with PackagedDelegateChatFixture {
  import NativeSessionReconstructionStore as Store
  private val _repository = "specification-provider"
  private val _spec_path = NativeCommonDelegateTaskFixture.testPath
  private val _condition = "one-terminator"
  private val _finding = "finding-1"
  private var _observations = Vector.empty[Observation]

  private def _json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)
  private def _parsed(text: String): Json = parser.parse(text).fold(throw _, identity)
  private def _git(directory: Path, arguments: String*): String = {
    val process = new ProcessBuilder((Vector("/usr/bin/git", "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
      "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null", "-C", directory.toString) ++ arguments)*)
      .redirectErrorStream(true).start()
    val text = new String(process.getInputStream.readAllBytes(), UTF_8)
    withClue(text)(process.waitFor() shouldBe 0)
    text.trim
  }
  private def _copy(source: Path, target: Path): Unit = {
    val process = new ProcessBuilder("/bin/cp", "-Rp", source.toString, target.toString).redirectErrorStream(true).start()
    val text = new String(process.getInputStream.readAllBytes(), UTF_8)
    withClue(text)(process.waitFor() shouldBe 0)
    ()
  }
  private def _delete(path: Path): Unit = if (Files.exists(path)) {
    val stream = Files.walk(path)
    try stream.sorted(java.util.Comparator.reverseOrder[Path]()).forEach(value => Files.delete(value)) finally stream.close()
  }

  /** One real Session of one workflow in its own isolated host. */
  private abstract class Episode(val scenario: F.Scenario) {
    val root: Path = scenario.root
    val repository: Path = root.resolve("repository")
    protected val car: Path = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
    private val _command = F.candidateCommand(car)
    private var _sequence = 0
    var session = ""

    protected def companion: Vector[String] = Vector("--component-file", F.offlineAiRuntimeCar.toString,
      "--textus.test.home.path=" + root.resolve("offline-home"), "--textus.test.home.inherit.runtime=false",
      "--textus.test.home.inherit.credentials=false", "--textus.test.home.inherit.repositories=true")
    def call(service: String, operation: String, arguments: String*): F.Result =
      scenario.callInstalledCar(Path.of(_command.head), car, _command(2), service, operation, companion ++ arguments)
    def accepted(result: F.Result): F.Result = {
      withClue(result.boundedDiagnostic) { result.exitCode shouldBe 0 }
      result
    }
    def next(name: String): String = { _sequence += 1; "SPECIFICATION-OWNED-" + name + "-" + _sequence }
    def file(name: String, text: String): String = {
      _sequence += 1
      Files.writeString(root.resolve(name + "-" + _sequence + ".json"), text).toUri.toASCIIString
    }
    def prepare(operation: String, input: RecordPresentable): Unit = {
      val prepared = accepted(call("NativeWorkflowPreparationService", operation, "--input", _json(input)))
      scenario.selectPreparedImport(scenario.resolvePreparedImport(prepared, reference => accepted(
        call("NativeWorkflowPreparationService", "readPreparedImport", "--input", reference.noSpaces))))
    }
    def evidence(family: String, kind: String, request: String, result: RecordPresentable, reference: V.WorkflowArtifactReference,
      execution: V.WorkflowExecutionEvidence): Unit = prepare("prepareEvidence", V.WorkflowEvidencePreparationInput(family, kind,
      request, file("result", _json(result)), file("reference", _json(reference)), file("execution", _json(execution)),
      chatIssuer, java.time.Instant.now().minusSeconds(1).toString, "entity:smworkflow.cli.host_evidence", None))

    private def _lines(name: String): Int = {
      val log = root.resolve(name)
      if (Files.exists(log)) Files.readAllLines(log).size else 0
    }
    def checks: Int = _lines("sbt-executions.txt")
    protected def advanceCall(): F.Result
    /** The kind, issued work and question of one successful answer. */
    protected def described(result: F.Result): (String, Option[String], Boolean)
    /** Give the issued work the correct answer of its worker or reviewer. */
    def answer(reply: Reply): Unit
    def advance(): Reply = {
      val result = advanceCall()
      val text = Files.readString(result.invocation.stdout) + Files.readString(result.invocation.stderr)
      if (result.exitCode != 0) Reply(result.exitCode, "Refused", None, false, text, result)
      else {
        val (kind, work, human) = described(result)
        Reply(0, kind, work, human, text, result)
      }
    }
    def outcome(kind: String): Outcome = {
      val head = _git(repository, "rev-parse", "HEAD")
      Outcome(kind, _git(repository, "rev-list", "--count", "HEAD").toInt, _git(repository, "write-tree"),
        _git(repository, "status", "--porcelain=v1", "--untracked-files=all"),
        _git(root.resolve("upstream.git"), "rev-parse", "refs/heads/main") == head, _lines("publication-count.txt"))
    }
    /** Ordinary Advance and correct answers until the request ends. */
    def finish(): Run = {
      val started = checks
      var works = Vector.empty[String]
      var prompts = 0
      var confirmations = 0
      var designs = 0
      val last = Iterator.continually(advance()).take(40).map { reply =>
        withClue(reply.text.take(6000)) { reply.exitCode shouldBe 0 }
        if (reply.human) prompts += 1
        reply.work.foreach { work =>
          if (work == authority) confirmations += 1
          else if (work == design) designs += 1
          else works = works :+ work
          answer(reply)
        }
        reply
      }.find(reply => Set("Terminal", "Return", "Human")(reply.kind) && reply.work.isEmpty)
        .getOrElse(fail("The request reached no result"))
      Run(works, checks - started, prompts, confirmations, designs, outcome(last.kind))
    }

    private val _moments = root.resolve("saved-moments")
    private val _saved = Vector("workflow.sqlite", ".textus/config.json", "repository", "upstream.git")
    def save(moment: String): Unit = {
      require(!Files.exists(_moments.resolve(moment)), "A moment is saved once: " + moment)
      val directory = Files.createDirectories(_moments.resolve(moment))
      _saved.foreach { name =>
        Files.createDirectories(directory.resolve(name).getParent)
        _copy(root.resolve(name), directory.resolve(name))
      }
      Files.write(directory.resolve("labels.txt"), Store.labels(root, session).mkString("\n").getBytes(UTF_8))
      ()
    }
    /** Put one saved moment back in place. The source can come from another moment. */
    def restore(moment: String, source: Option[String] = None): Unit = {
      Vector("workflow.sqlite-wal", "workflow.sqlite-shm").foreach(name => Files.deleteIfExists(root.resolve(name)))
      _saved.foreach { name =>
        val owner = if (Set("repository", "upstream.git")(name)) source.getOrElse(moment) else moment
        val saved = _moments.resolve(owner).resolve(name)
        require(Files.exists(saved), "The episode has no moment " + owner)
        _delete(root.resolve(name))
        _copy(saved, root.resolve(name))
      }
    }
    /** Start the request and run it to its end. The saved moments are "issued <work>",
      * "answered <work>" and "ended". Each work occurs once in these episodes. */
    protected def start(): Unit
    lazy val intact: Run = {
      start()
      val started = checks
      var works = Vector.empty[String]
      var confirmations = 0
      var designs = 0
      val last = Iterator.continually(advance()).take(40).map { reply =>
        withClue(reply.text.take(6000)) { reply.exitCode shouldBe 0 }
        reply.human shouldBe false
        reply.work.foreach { work =>
          if (work == authority) confirmations += 1
          else if (work == design) designs += 1
          else {
            works = works :+ work
            save("issued " + work)
          }
          answer(reply)
          if (work != authority && work != design) save("answered " + work)
        }
        reply
      }.find(reply => Set("Terminal", "Return")(reply.kind) && reply.work.isEmpty).getOrElse(fail("The request reached no result"))
      save("ended")
      val run = Run(works, checks - started, 0, confirmations, designs, outcome(last.kind))
      info(getClass.getSimpleName + " episode under " + root + ": " + run)
      run
    }
  }

  /** A focused behavior test of the existing writer. A wrong terminator fails it. */
  private def _writer(repository: Path, terminator: String): Unit = {
    val path = repository.resolve(_spec_path)
    Files.createDirectories(path.getParent)
    Files.writeString(path, s"""package org.simplemodeling.textus.smworkflow.p62authored
      |import org.scalatest.GivenWhenThen
      |import org.scalatest.matchers.should.Matchers
      |import org.scalatest.wordspec.AnyWordSpec
      |final class LineWriterSpec extends AnyWordSpec with Matchers with GivenWhenThen {
      |  "LineWriter" should { "add one terminator" in {
      |    Given("one text")
      |    val input = "expected"
      |    When("it is rendered")
      |    val rendered = LineWriter.render(input)
      |    Then("one terminator follows it")
      |    rendered shouldBe input + "$terminator"
      |  }}
      |}
      |""".stripMargin)
    ()
  }
  private def _reference(name: String) = V.WorkflowArtifactReference(name, "1")

  /** GoalTask, DelegateTask and both Standalone Fix entries share this caller. */
  private abstract class BoundedEpisode(service: String, advanceOperation: String, submitOperation: String, family: String)
      extends Episode(ordinaryChat()) {
    protected def advanceCall(): F.Result = call(service, advanceOperation, "--sessionId", session)
    protected def control(result: F.Result): Control
    protected def detail(record: Record): Detail
    protected def result(work: String, outcome: String): RecordPresentable
    /** The complete answer, read through the public detail operations. */
    private def _complete(answer: F.Result): Detail = {
      val compact = control(answer)
      def _without_(record: Record, omitted: String => Boolean): Record = Record.createFull(
        record.fields.filterNot(field => omitted(field.key)).map(field => field.key -> field.value.single))
      val issued = compact.retained.fold(compact.view.toRecord())(reference => accepted(call(WorkflowRetainedWork.serviceName,
        WorkflowRetainedWork.readOperation, "--input", _json(reference))).business[V.WorkflowRetainedWorkReadResult].response)
      detail(compact.materials.foldLeft(issued) { (prior, field) =>
        val material = accepted(call(WorkflowRetainedWork.serviceName, WorkflowRetainedSnapshot.readOperation,
          "--input", _json(field.reference))).business[V.WorkflowRetainedSnapshotReadResult].material
        val overlay = compact.summary.flatMap(_.getRecord(field.fieldName)).getOrElse(Record.empty)
        _without_(prior, _ == field.fieldName) ++
          Record.data(field.fieldName -> (_without_(material, key => overlay.getAny(key).nonEmpty) ++ overlay))
      })
    }
    private def _work(record: Record): Json = GoalPhaseNativeMetadata.normalizePublicJson(_parsed(take(record.toJsonStringC)))
      .fold(error => fail(error.toString), identity)
    protected def described(answer: F.Result): (String, Option[String], Boolean) = {
      val compact = control(answer)
      val work = if (compact.retained.isEmpty && compact.work.isEmpty) None else _complete(answer).work
      (compact.kind, work.map(value => _work(value).hcursor.get[String]("kind").fold(throw _, identity)), compact.kind == "Human")
    }
    def answer(reply: Reply): Unit = {
      val complete = _complete(reply.result)
      val kind = reply.work.get
      if (kind == "Implement" || kind == "Repair") _writer(repository, "\\n")
      val worker = next(kind)
      val reference = _reference(worker)
      val value = result(kind, if (Set("Review", "DeliveryAcceptance")(kind)) "accept" else "completed")
      val role = Option.when(kind == "Review")(complete.work.flatMap(_work(_).hcursor.downField("operatingProfile")
        .downField("dispatchDecision").get[String]("role").toOption)).flatten.getOrElse("ordinary")
      val execution = V.WorkflowExecutionEvidence(Vector(reference), Some(worker), None,
        Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", worker, role)))
      if (kind == "Review") evidence(family, "review", file("request", _json(complete.view)), value, reference, execution)
      accepted(call(service, submitOperation, "--sessionId", session, "--issuedWorkContext", _json(complete.issued.get),
        "--result", _json(value), "--resultReference", _json(reference), "--executionEvidence", _json(execution)))
      ()
    }
    protected def begin(operation: String, name: String, input: RecordPresentable): F.Result =
      accepted(call(service, operation, "--input", _json(input), "--selectionId", name + "-selection",
        "--participant", "participant", "--idempotencyKey", name + "-key"))
  }

  private final class TaskEpisode extends BoundedEpisode("GoalTaskService", "advanceGoalTask", "submitGoalTaskWorkResult", "GoalTask") {
    protected def control(result: F.Result): Control = {
      val view = result.business[V.GoalTaskView]
      Control(view.kind, view.work, view.retainedWork, view.controlSummary, view.retainedMaterials, view)
    }
    protected def detail(record: Record): Detail = {
      val view = take(V.GoalTaskView.createC(record))
      Detail(view.work, view.issuedWorkContext, view)
    }
    protected def result(work: String, outcome: String): RecordPresentable = V.GoalTaskWorkResult(outcome,
      "SPECIFICATION-OWNED " + work, Vector.empty, NonEmptyVector.one(V.GoalTaskCondition(_condition, true,
        "SPECIFICATION-OWNED judgment")), Vector.empty, None, None)
    protected def start(): Unit = {
      val name = "recovered-task"
      val input = V.GoalTaskInput(_repository, name, "Specify the line writer", NonEmptyVector.one(_spec_path),
        NonEmptyVector.of("compile", "test-only"), NonEmptyVector.one(_condition), NonEmptyVector.one(_reference("adopted-request")),
        true, "code", "off", 10, "direct-instruction", Vector.empty, None, None, None)
      prepare("prepareGoalTaskStart", V.WorkflowGoalTaskStartPreparationInput(file("input", _json(input)), name + "-selection",
        "participant", "ExplicitHuman", name + "-key", "entity:smworkflow.cli.goal_selection"))
      session = begin("startGoalTask", name, input).business[V.GoalTaskView].sessionId
    }
  }

  private final class FixEpisode(review: Boolean) extends BoundedEpisode("StandaloneFixService", "advanceStandaloneFix",
      "submitStandaloneFixWorkResult", "StandaloneFix") {
    protected def control(result: F.Result): Control = {
      val view = result.business[V.StandaloneFixView]
      Control(view.kind, view.work, view.retainedWork, view.controlSummary, view.retainedMaterials, view)
    }
    protected def detail(record: Record): Detail = {
      val view = take(V.StandaloneFixView.createC(record))
      Detail(view.work, view.issuedWorkContext, view)
    }
    protected def result(work: String, outcome: String): RecordPresentable = V.StandaloneFixWorkResult(outcome,
      "SPECIFICATION-OWNED " + work, Vector.empty, NonEmptyVector.one(V.StandaloneFixCondition(_condition, true,
        "SPECIFICATION-OWNED judgment")), Vector.empty, None, None,
      if (review) Vector(V.StandaloneReviewFixDisposition(_finding, "fixed", "mechanical", "SPECIFICATION-OWNED correction",
        Vector(_spec_path), Vector("test-only"))) else Vector.empty)
    protected def start(): Unit = {
      val name = if (review) "recovered-review-fix" else "recovered-fix"
      val paths = NonEmptyVector.one(_spec_path)
      val selected = NonEmptyVector.of("compile", "test-only")
      val request = NonEmptyVector.one(_reference("adopted-request"))
      val selection = name + "-selection"
      val (operation, input) = if (review) {
        val value = V.StandaloneReviewFixInput(_repository, name, "Repair only the original finding", paths, selected,
          NonEmptyVector.one(_condition), request, false, "code", "off", 10, _reference("original-review"),
          "Keep the original review context", NonEmptyVector.one(V.StandaloneReviewFixFinding(_finding,
            "The writer has no specification", paths, Vector.empty)))
        prepare("prepareStandaloneReviewFixStart", V.WorkflowStandaloneReviewFixStartPreparationInput(file("input", _json(value)),
          selection, "participant", "ExplicitHuman", name + "-key", "entity:smworkflow.cli.goal_selection"))
        ("startStandaloneReviewFix", value)
      } else {
        _writer(repository, "!")
        val value = V.StandaloneFixInput(_repository, name, "Correct the failing specification", paths, selected,
          NonEmptyVector.one(_condition), request, false, "code", "off", 10, None, compatibilityReview = None)
        prepare("prepareStandaloneFixStart", V.WorkflowStandaloneFixStartPreparationInput(file("input", _json(value)),
          selection, "participant", "ExplicitHuman", name + "-key", "entity:smworkflow.cli.goal_selection"))
        ("startStandaloneFix", value)
      }
      session = begin(operation, name, input).business[V.StandaloneFixView].sessionId
    }
  }

  /** The destination of a delegated request, which commits and publishes locally. */
  private final class DelegateEpisode extends BoundedEpisode("DelegateTaskService", "advanceDelegateTask",
      "submitDelegateTaskWorkResult", "DelegateTask") {
    private val _name = "recovered-delivery"
    private val _request = chatRequest(_name)
    protected def control(result: F.Result): Control = {
      val view = result.business[V.DelegateTaskView]
      Control(view.kind, view.work, view.retainedWork, view.controlSummary, view.retainedMaterials, view)
    }
    protected def detail(record: Record): Detail = {
      val view = take(V.DelegateTaskView.createC(record))
      Detail(view.work, view.issuedWorkContext, view)
    }
    protected def result(work: String, outcome: String): RecordPresentable = V.DelegateTaskWorkResult(outcome,
      "SPECIFICATION-OWNED " + work, Vector.empty, _request.conditions.map(id => V.DelegateTaskCondition(id,
        outcome == "accept", "SPECIFICATION-OWNED judgment")), Vector.empty, None, None)
    protected def start(): Unit = {
      val input = _request.copy(delegation = _request.delegation.copy(role = "destination"))
      prepare("prepareDelegateTaskStart", V.WorkflowDelegateTaskStartPreparationInput(file("input", _json(input)),
        _name + "-selection", "participant", "ExplicitHuman", _name + "-key", "entity:smworkflow.cli.goal_selection", existingChanges = None))
      session = begin("startDelegateTask", _name, input).business[V.DelegateTaskView].sessionId
    }
  }

  private object GoalHost {
    /** Two Steps under one Phase whose documents name the same Phase as the host. */
    def fresh(standard: Boolean): F.Scenario = {
      val scenario = F.fresh("acceptance-deferral-recovery", sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable), repairContinuation = true,
        acceptance = Some(A.Adoption("Retain the accepted input contract", Vector(
          A.Condition("usage-contract", "phase", true, "The guide describes the accepted input")))))
      val car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
      val command = F.candidateCommand(car)
      scenario.selectPackagedInstalled(F.PackagedInstalled(Path.of(command.head), car, Some(command(2))))
      scenario.selectOfflineAiRuntime(isolateHome = true)
      val phase = "phase-1"
      val goal = scenario.host.goal.copy(input = scenario.host.goal.input.copy(phaseIdentity = phase))
      val plan = scenario.plan.copy(phase = phase)
      Files.writeString(scenario.root.resolve("goal-input.json"), goal.input.asJson.noSpaces)
      Files.writeString(scenario.root.resolve("goal-plan.json"), plan.asJson.noSpaces)
      val config = scenario.root.resolve(".textus/config.json")
      Files.writeString(config, parser.parse(Files.readString(config)).fold(throw _, identity).mapObject(_
        .add("sm-workflow.runtime.definition", ThreeWorkflowRuntimeParameters.encode(scenario.host.copy(goal = goal)).noSpaces.asJson)
        .add("textus.ai.profile", "codex-cli".asJson).add("textus.ai.bounded-task.openai", Json.False)
        .add("textus.ai.bounded-task.local-ollama", Json.False)
        .add(GoalPhaseNativeExecution.logicalOrigin.name, "strategy-fixture-caller".asJson)).noSpaces)
      scenario.selectCompletionPolicy(GoalPhasePostCompletionSync.localPolicy)
      F.allowAcceptanceDeferralPendingIndex(scenario)
      if (standard) _standard(scenario, config)
      val documents = Files.createDirectories(scenario.root.resolve("repository/docs/phase"))
      Files.writeString(documents.resolve("phase-1.md"), "# Phase 1: Example\n\n```sm-workflow-plan\n" + Json.obj(
        "schemaVersion" -> "sm-workflow.phase-plan.v1".asJson, "plan" -> plan.asJson, "bindings" -> plan.steps.map(step =>
          Json.obj("step" -> step.identity.asJson, "items" -> Json.arr((step.identity + "-item").asJson))).asJson).noSpaces + "\n```\n")
      Files.writeString(documents.resolve("phase-1-checklist.md"), "# Phase 1 acceptance checklist\n\n" +
        plan.steps.map(step => "- [ ] " + step.identity + "-item: Keep the result.\n").mkString)
      scenario
    }
    /** The standard configuration: no runtime definition names a Phase, and the
      * shipped process plan declares the Git repository. */
    private def _standard(scenario: F.Scenario, config: Path): Unit = {
      Files.writeString(config, _parsed(Files.readString(config)).mapObject(_
        .remove(ThreeWorkflowRuntimeParameters.definition.name)
        .add("textus.subsystem.process-execution.plan", NativeSessionReconstructionSyncPlan.plan(scenario).noSpaces.asJson)).noSpaces)
      scenario.enablePreparedImportRetention()
    }
  }

  /** legacy starts from the saved form of an earlier version, and its first worker
    * result is refused once and then corrected. */
  private final class GoalEpisode(legacy: Boolean, standard: Boolean = false) extends Episode(GoalHost.fresh(standard)) {
    private def _view(result: F.Result): V.GoalPhaseAdvanceResult = {
      val view = scenario.readGoalPhaseResult(result,
        reference => accepted(call(WorkflowRetainedWork.serviceName, WorkflowRetainedWork.readOperation, "--input", _json(reference))),
        reference => accepted(call(WorkflowRetainedWork.serviceName, WorkflowRetainedSnapshot.readOperation, "--input", _json(reference))))
      view.copy(controlSummary = view.controlSummary.map(value => GoalPhaseNativeMetadata.record(
        GoalPhaseNativeMetadata.normalizePublicJson(_parsed(take(value.toJsonStringC))).fold(error => fail(error.toString), identity))))
    }
    private def _strategy(view: V.GoalPhaseAdvanceResult): Option[String] = view.controlSummary
      .filter(_.getString("disposition").contains("caller-ready")).flatMap(_.getString("strategyKind"))
    /** The caller's observation in the role that the issued work selected. */
    private def _execution(view: V.GoalPhaseAdvanceResult, references: Vector[V.WorkflowArtifactReference],
      worker: String): V.WorkflowExecutionEvidence = {
      val profile = DevelopmentOperationalView.json(view.work.get.operatingProfile.get)
      val role = Vector("dispatchDecision", "dispatch_decision", "dispatch").flatMap(profile.findAllByKey)
        .flatMap(_.hcursor.get[String]("role").toOption).head
      V.WorkflowExecutionEvidence(references, Some(worker), None,
        Some(V.WorkflowExecutionObservation("DELEGATED", "strategy-fixture-caller", worker, role)))
    }
    protected def advanceCall(): F.Result = call("GoalPhaseService", "advanceGoalPhase", "--sessionId", session)
    protected def described(result: F.Result): (String, Option[String], Boolean) = {
      val view = _view(result)
      val work = if (_strategy(view).nonEmpty) Some(design) else if (view.authorityContext.nonEmpty) Some(authority)
        else if (view.kind == "Request") view.work.map(value => (value.kind +: value.stepIdentity.toVector).mkString(" "))
        else None
      (view.kind, work, view.kind == "Human")
    }
    private def _result(work: V.GoalPhaseWorkView, outcome: String): V.GoalPhaseWorkResult = {
      val observations = A.applicable(A.internalEffective(work.selectedPlan.effectiveAcceptance).get, work.kind).map(condition =>
        V.GoalPhaseAcceptanceObservation(condition.identity, "satisfied", "SPECIFICATION-OWNED observed condition"))
      V.GoalPhaseWorkResult(outcome, "SPECIFICATION-OWNED " + work.kind, Vector.empty,
        Some(V.GoalPhaseAcceptanceReport(observations, Vector.empty)), None, None, None, None, None, None, None,
        dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
    }
    private def _submit(view: V.GoalPhaseAdvanceResult, value: V.GoalPhaseWorkResult, reference: V.WorkflowArtifactReference,
      execution: V.WorkflowExecutionEvidence): F.Result =
      call("GoalPhaseService", view.submitOperation.get, "--sessionId", view.submitSessionId.get, "--result", _json(value),
        "--resultReference", _json(reference), "--executionEvidence", _json(execution))
    /** A result that the owner refuses, in the public form that a worker returns. */
    private def _refused(view: V.GoalPhaseAdvanceResult, retained: V.WorkflowRetainedWorkReference): String = {
      val value = _result(view.work.get, "accept")
      val resource = file("refused", Json.obj("schemaVersion" -> "sm-workflow.public-worker-return.v1".asJson,
        "resultType" -> "GoalPhaseWorkResult".asJson, "workResource" -> retained.resource.asJson,
        "result" -> _parsed(_json(value))).noSpaces)
      val reference = _reference(next("refused"))
      val before = Store.rows(root)
      _submit(view, value, reference, _execution(view, Vector(reference), "SPECIFICATION-OWNED worker"))
        .exitCode should not be 0
      Store.rows(root) shouldBe before
      resource
    }
    private var _corrected = false
    def answer(reply: Reply): Unit = {
      val view = _view(reply.result)
      if (reply.work.contains(design)) {
        GoalPhaseStrategyCallerFixture.adopt(root, _strategy(view).get, view) { (operation, parameters) =>
          val answered = accepted(call("GoalPhaseService", operation, "--input", _json(parameters.head.value.asInstanceOf[RecordPresentable])))
          new RecordDecoder().json(Files.readString(answered.invocation.stdout)).map(OperationResponse.RecordResponse(_))
        }
        ()
      } else if (reply.work.contains(authority)) prepare("prepareAuthority", V.WorkflowAuthorityPreparationInput(
        reply.result.invocation.stdout.toUri.toASCIIString, file("authority", _json(_reference(next("authority")))), "participant",
        "normal-development-host", java.time.Instant.now().minusSeconds(1).toString, "entity:smworkflow.cli.host_evidence"))
      else {
        val work = view.work.get
        val review = work.kind.startsWith("Review")
        if (!review && work.stepIdentity.contains("step-1")) Files.writeString(repository.resolve("value.txt"), "expected\n")
        if (!review && work.stepIdentity.contains("step-2")) Files.writeString(repository.resolve("docs/phase.md"),
          "# Owned native qualification candidate\n\nSecond selected contribution.\n")
        val refused = Option.when(legacy && !_corrected && !review)(
          _refused(view, reply.result.business[V.GoalPhaseAdvanceResult].retainedWork.get))
        _corrected = _corrected || refused.nonEmpty
        val value = _result(work, if (review) "accept" else "completed")
        val reference = _reference(next(work.kind))
        val execution = _execution(view, reference +: refused.toVector.map(resource =>
          _reference(NativeSemanticResultProjection.rejectedPrefix + resource)),
          if (review) "SPECIFICATION-OWNED independent reviewer" else "SPECIFICATION-OWNED worker")
        if (review) evidence("GoalPhase", "review", reply.result.business[V.GoalPhaseAdvanceResult].retainedWork.get.resource,
          value, reference, execution)
        accepted(_submit(view, value, reference, execution)).business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
        ()
      }
    }
    protected def start(): Unit = {
      _git(repository, "add", "--", "docs/phase")
      _git(repository, "commit", "-m", "Add the Phase documents")
      prepare("prepareGoalStart", scenario.selectedGoalPreparationInput)
      val input = NativeWorkflowOperationInputFixture.selectedGoalInput(
        scenario.host.goal.input.copy(phaseIdentity = "phase-1")).value
      session = accepted(call("GoalPhaseService", "startGoalPhase", "--input", input.noSpaces)).business[V.GoalPhaseStartResult].sessionId
      if (legacy) Store.legacyStart(root, session)
    }
  }

  /** A clean two-way merge that needs one whole-repository test and one review. */
  private final class SyncEpisode extends Episode(F.fresh("recovered-sync",
      sbtRepair = Some(TypedSbtHostPlanFixture.normalExecutable))) {
    private val _selection = root.resolve("directory-selection.json")
    private val _service = "RepositorySyncService"
    override protected def companion: Vector[String] = super.companion :+ ("--textus.config.file=" + _selection)
    protected def advanceCall(): F.Result = call(_service, "advanceRepositorySync", "--sessionId", session)
    protected def described(result: F.Result): (String, Option[String], Boolean) = {
      val view = result.business[V.RepositorySyncAdvanceResult]
      (view.kind, Option.when(view.submitOperation.contains("submitNativeMergeReview"))("MergeReview"), view.kind == "Human")
    }
    def answer(reply: Reply): Unit = {
      val verdict = V.RepositorySyncNativeMergeReviewResult("accept", "SPECIFICATION-OWNED independent review", Vector.empty, None)
      val reference = _reference(next("merge-review"))
      val execution = V.WorkflowExecutionEvidence(Vector(reference), Some("SPECIFICATION-OWNED independent reviewer"), None, None)
      val issued = accepted(call(WorkflowRetainedWork.serviceName, WorkflowRetainedWork.readOperation, "--input",
        _json(reply.result.business[V.RepositorySyncAdvanceResult].retainedWork.get))).business[V.WorkflowRetainedWorkReadResult]
      evidence("RepositorySync", "review", file("request", take(issued.response.toJsonStringC)), verdict, reference, execution)
      accepted(call(_service, "submitNativeMergeReview", "--sessionId", session, "--result", _json(verdict), "--resultReference",
        _json(reference), "--executionEvidence", _json(execution))).business[V.RepositorySyncNativeMergeReviewSubmissionResult].accepted shouldBe true
      ()
    }
    private def _source(directory: Path, name: String): Unit = {
      Files.writeString(Files.createDirectories(directory.resolve("src/main/scala")).resolve(name + ".scala"),
        s"object $name { def value: Int = 42 }\n")
      _git(directory, "add", "--", "src/main/scala/" + name + ".scala")
      ()
    }
    protected def start(): Unit = {
      val writer = root.resolve("separate-remote-writer")
      _git(root, "clone", scenario.host.target.endpoint, writer.toString)
      _source(repository, "LocalSide")
      Files.writeString(repository.resolve("value.txt"), "expected\n")
      _git(repository, "add", "--", "value.txt")
      _git(repository, "commit", "-m", "Add the local source")
      _source(writer, "RemoteSide")
      _git(writer, "commit", "-m", "Add the remote source")
      _git(writer, "push", "origin", "main")
      val descriptor = take(GenericSubsystemDescriptor.loadComponentArchive(car))
      val (_, version) = take(descriptor.componentDescriptorOverrides.head.requireCanonicalIdentityC)
      val assembly = root.resolve(".textus/assembly.yaml")
      Files.writeString(assembly, Files.readString(assembly).replaceFirst("(?m)^    version: [^\\r\\n]+", "    version: " + version)
        .replace("security:", "  - namespace: org.simplemodeling.textus\n    id: AiRuntime\n    version: 0.2.4-SNAPSHOT\nsecurity:"))
      val policy = RepositorySyncNativeMergeValidation.Policy("recovered-fixed-test", 1, "required",
        "Validate the combined Scala sources with the registered whole-repository Test",
        Vector(RepositorySyncNativeMergeValidation.Check("test", 1)))
      val definition = scenario.host.copy(repository = scenario.host.repository.copy(validation = policy))
      val config = root.resolve(".textus/config.json")
      Files.writeString(config, _parsed(Files.readString(config)).mapObject(_
        .add("textus.component.file", car.toString.asJson)
        .add("textus.resource.url.file.roots", root.toString.asJson)
        .add(ThreeWorkflowRuntimeParameters.definition.name, ThreeWorkflowRuntimeParameters.encode(definition).noSpaces.asJson)
        .add("textus.ai.profile", "codex-cli".asJson).add("textus.ai.bounded-task.openai", Json.False)
        .add("textus.ai.bounded-task.local-ollama", Json.False)
        .add("textus.subsystem.process-execution.plan", NativeSessionReconstructionSyncPlan.plan(scenario).noSpaces.asJson)
        .remove("textus.import.data.file").remove(RepositorySyncDirectoryList.declaration.name)).noSpaces)
      scenario.enablePreparedImportRetention()
      Files.createDirectories(root.resolve("offline-home"))
      Files.writeString(_selection, Json.obj(RepositorySyncDirectoryList.declaration.name ->
        Json.arr(repository.toString.asJson)).noSpaces)
      session = accepted(call(_service, RepositorySyncDirectoryList.syncOperation)).business[V.RepositoryDirectoryBatchResult]
        .repositories.head.sessionId
    }
  }

  private val _episodes = scala.collection.mutable.Map.empty[String, Episode]
  private def _episode(name: String): Episode = _episodes.getOrElseUpdate(name, name match {
    case "GoalPhase" => new GoalEpisode(legacy = false)
    case "GoalPhase legacy" => new GoalEpisode(legacy = true)
    case "GoalPhase standard" => new GoalEpisode(legacy = false, standard = true)
    case "GoalTask" => new TaskEpisode
    case "DelegateTask" => new DelegateEpisode
    case "Standalone Fix" => new FixEpisode(review = false)
    case "Standalone Review Fix" => new FixEpisode(review = true)
    case "RepositorySync" => new SyncEpisode
    case other => fail("Unknown episode " + other)
  })
  /** A failed episode is reported once, and its cases then fail with the same cause. */
  private val _runs = scala.collection.mutable.Map.empty[String, scala.util.Try[Run]]
  private def _intact(name: String): Run = _runs.getOrElseUpdate(name, scala.util.Try(_episode(name).intact)).get

  private def _verify(selected: Case, set: String): Unit = {
    Given(s"a finished ${selected.episode} episode and the saved moment ${selected.moment}")
    val episode = _episode(selected.episode)
    var observation = Observation(selected, set, None, None, None)
    try {
      val intact = _intact(selected.episode)
      observation = observation.copy(intact = Some(intact.outcome))
      episode.restore(selected.moment, selected.repository)
      val started = episode.checks
      And(s"${selected.loss} at ${selected.point.texts.mkString(" ")}")
      Store.lose(episode.root, episode.session, selected.point, selected.loss)
      When("only ordinary public operations continue the same Session")
      val required = selected.observed.getOrElse(selected.expected)
      required match {
        case Expected.Stops(reason, _, _) =>
          val source = episode.outcome("")
          val before = Store.rows(episode.root)
          val replies = Vector.fill(2)(episode.advance())
          observation = observation.copy(stopped = Some(replies.head.kind + ": " + replies.head.text.take(4000)))
          Then("Advance names the reason, asks nothing and starts nothing")
          replies.foreach { reply =>
            withClue(reply.text.take(6000)) {
              (reply.kind + " " + reply.text) should include(reason)
              reply.work shouldBe None
              reply.human shouldBe false
              Store.rows(episode.root) shouldBe before
            }
          }
          episode.checks shouldBe started
          episode.outcome("") shouldBe source
          When("the owner restores the record and Advance continues")
          // An unmet expectation keeps the repository that made Advance stop.
          episode.restore(if (selected.observed.isEmpty) selected.moment else "ended")
        case _ => ()
      }
      val designed = Store.designs(episode.root, episode.session)
      val run = episode.finish()
      observation = observation.copy(run = Some(run))
      Then("exactly the required actions happen, without a question")
      run.works shouldBe required.works
      run.checks shouldBe required.checks
      run.prompts shouldBe 0
      run.designs shouldBe intact.designs - designed
      And("the result equals the result of the undisturbed Session")
      run.outcome shouldBe intact.outcome
    } finally _observations = _observations :+ observation
    ()
  }

  import Loss.*
  import Expected.*
  private def _at(texts: String*): Point = Point(texts.toVector)
  private val _second_step = Vector("ImplementStep step-2", "ReviewStep step-2")
  private val _after_first = _second_step :+ "ReviewPhase"
  /** The cases that the implementation knew. */
  protected def knownCases: Vector[Case] = Vector(
    Case("repeat every check after a lost candidate", "GoalTask", "answered Review", _at("CandidateIntent/0"), Damaged,
      Finishes(Vector("Review"), 2)),
    Case("run every check when none was started", "GoalTask", "answered Review", _at("Validate/0"), Interrupted,
      Finishes(Vector("Review"), 2)),
    Case("collect a started check and run only the other", "GoalTask", "answered Review", _at("ValidationIntent/0"), Interrupted,
      Finishes(Vector("Review"), 1)),
    Case("run only the check that has no receipt", "GoalTask", "answered Review", _at("Validate/1"), Interrupted,
      Finishes(Vector("Review"), 1)),
    Case("collect the last started check", "GoalTask", "answered Review", _at("ValidationIntent/1"), Interrupted,
      Finishes(Vector("Review"), 0)),
    Case("keep passed checks after a lost assessment", "GoalTask", "answered Review", _at("Assess/2"), Damaged,
      Finishes(Vector("Review"), 0)),
    Case("commit after a lost review decision", "GoalTask", "ended", _at("CommitReady/2"), Damaged,
      Finishes(Vector.empty, 0), Some("answered Review")),
    Case("adopt a commit that Git already shows", "GoalTask", "ended", _at("CommitIntent/2"), Interrupted,
      Finishes(Vector.empty, 0)),
    Case("stop at a lost check launch", "GoalTask", "answered Review", _at("ValidationIntent/0"), Damaged,
      Stops("Recovery stopped: UncertainEffect", Vector.empty, 0)),

    Case("repeat every check after a lost candidate", "Standalone Fix", "ended", _at("CandidateIntent/2"), Damaged,
      Finishes(Vector.empty, 2)),
    Case("run only the check whose receipt was lost", "Standalone Fix", "ended", _at("Validate/1"), Damaged,
      Finishes(Vector.empty, 1)),
    Case("collect the last started check", "Standalone Fix", "ended", _at("ValidationIntent/1"), Interrupted,
      Finishes(Vector.empty, 0)),
    Case("stop at a lost check launch", "Standalone Fix", "ended", _at("ValidationIntent/0"), Damaged,
      Stops("Recovery stopped: UncertainEffect", Vector.empty, 0)),

    Case("repeat every check after a lost candidate", "Standalone Review Fix", "ended", _at("CandidateIntent/0"), Damaged,
      Finishes(Vector.empty, 2)),
    Case("run only the check that has no receipt", "Standalone Review Fix", "ended", _at("Validate/1"), Interrupted,
      Finishes(Vector.empty, 1)),
    Case("stop at a lost check launch", "Standalone Review Fix", "ended", _at("ValidationIntent/1"), Damaged,
      Stops("Recovery stopped: UncertainEffect", Vector.empty, 0)),

    Case("return the same commit after a lost acknowledgment", "DelegateTask", "issued DeliveryAcceptance", _at("DeliveryAcceptance/2"), Damaged,
      Finishes(Vector("DeliveryAcceptance"), 0)),
    Case("return an accepted delivery without new work", "DelegateTask", "ended", _at("ReturnReady/2"), Interrupted,
      Finishes(Vector.empty, 0)),
    Case("stop at a lost check launch", "DelegateTask", "issued DeliveryAcceptance", _at("ValidationIntent/1"), Damaged,
      Stops("Recovery stopped: UncertainEffect", Vector("DeliveryAcceptance"), 0)),

    Case("run the check when it was not started", "RepositorySync", "issued MergeReview", _at("sync.PendingMergePrepared"), Interrupted,
      Finishes(Vector("MergeReview"), 1)),
    Case("keep the receipt of a finished check", "RepositorySync", "issued MergeReview",
      _at("sync.ValidationChecking", "validation-result-2"), Interrupted, Finishes(Vector("MergeReview"), 0)),
    Case("stop at a started merge inspection without a receipt", "RepositorySync", "issued MergeReview",
      _at("sync.ValidationChecking", "validation-intent-0"), Interrupted,
      Stops("Validation is indeterminate; no automatic replay", Vector("MergeReview"), 0)),
    Case("collect the started test", "RepositorySync", "issued MergeReview",
      _at("sync.ValidationChecking", "validation-intent-2"), Interrupted, Finishes(Vector("MergeReview"), 0)),
    Case("adopt the merge commit after its saved intent", "RepositorySync", "ended", _at("native-commit-intent"), Interrupted,
      Finishes(Vector.empty, 0)),
    Case("stop at a damaged record", "RepositorySync", "issued MergeReview", _at("merge-validated"), Damaged,
      Stops("payload encoding is unsupported", Vector("MergeReview"), 0)),

    Case("repeat only the lost check of the first Step", "GoalPhase", "issued ReviewStep step-1", _at("ordered-validation:validation"), Damaged,
      Finishes("ReviewStep step-1" +: _after_first, 3)),
    Case("keep the receipt of a finished check", "GoalPhase", "issued ReviewStep step-1", _at("ordered-validation", "check-result-0"), Interrupted,
      Finishes("ReviewStep step-1" +: _after_first, 2)),
    Case("repeat only a lost Step review", "GoalPhase", "answered ReviewStep step-1", _at("answered"), Damaged,
      Finishes("ReviewStep step-1" +: _after_first, 2)),
    Case("repeat only a lost Phase review", "GoalPhase", "answered ReviewPhase", _at("answered"), Damaged,
      Finishes(Vector("ReviewPhase"), 0)),
    Case("adopt a Step commit that Git already shows", "GoalPhase", "issued ImplementStep step-2", _at("ordered-step-closure", "committed"), Damaged,
      Finishes(_after_first, 2)),
    Case("assess an absent Session without an effect", "GoalPhase", "answered ReviewStep step-1", _at("answered"), Removed,
      Stops("Recovery stopped: AbsentSession", _after_first, 2)),
    Case("repeat only a lost review of a legacy Session", "GoalPhase legacy", "answered ReviewStep step-1", _at("answered"), Damaged,
      Finishes("ReviewStep step-1" +: _after_first, 2)))

  /** The cases that the independent reviewer adds after the build is frozen. */
  protected def heldOutCases: Vector[Case] = Vector(
    // Automatic continuation, row "A check result": only the checks of the affected Step run again.
    Case("repeat only the lost check of the second Step", "GoalPhase", "issued ReviewStep step-2", _at("ordered-validation:validation"), Damaged,
      Finishes(Vector("ReviewStep step-2", "ReviewPhase"), 2)),
    // Same row for the Phase: both closed Steps keep their work, checks, reviews and commits.
    Case("repeat only the lost check of the whole Phase", "GoalPhase", "issued ReviewPhase", _at("ordered-validation:validation"), Damaged,
      Finishes(Vector("ReviewPhase"), 1)),
    // Absent Session, last paragraph: an older store copy adopts the commit that matches the accepted candidate.
    Case("adopt the commit that an older store copy does not know", "GoalPhase", "answered ReviewStep step-1", _at("answered"), Interrupted,
      Finishes(_after_first, 2), Some("issued ImplementStep step-2")),
    // When Advance stops, SourceEdits: the lost review cannot be repeated on source that differs from the checked candidate.
    Case("stop at source that differs from the checked candidate", "GoalPhase", "answered ReviewStep step-1", _at("answered"), Damaged,
      Stops("Recovery stopped: SourceEdits", _after_first, 2), Some("issued ImplementStep step-1")),
    // Absent Session while the Phase review is assigned: nothing starts, and the restored Session still needs that review.
    Case("assess an absent Session after every Step commit", "GoalPhase", "issued ReviewPhase", _at("issued"), Removed,
      Stops("Recovery stopped: AbsentSession", Vector("ReviewPhase"), 0)),

    // Legacy start and corrected result: the lost check directly follows the corrected work, which must not be assigned again.
    Case("keep the corrected result after its check was lost", "GoalPhase legacy", "issued ReviewStep step-1",
      _at("ordered-validation:validation"), Damaged, Finishes("ReviewStep step-1" +: _after_first, 3)),
    // Legacy start: the second Step commit is adopted, then the Phase check and the Phase review follow.
    Case("adopt the last Step commit of a legacy Session", "GoalPhase legacy", "issued ReviewPhase",
      _at("ordered-step-closure", "committed"), Damaged, Finishes(Vector("ReviewPhase"), 1)),

    // Other workflow families, row "Issued work whose result is retained": the worker does nothing.
    Case("apply a retained implementation result again", "GoalTask", "answered Review", _at("Inspect/0"), Damaged,
      Finishes(Vector("Review"), 2)),
    // The result itself is lost, so work may have been done without proof. Advance refuses and does not assign it again.
    Case("stop when the implementation result itself is lost", "GoalTask", "answered Implement", _at("answered"), Damaged,
      Stops("Refused", Vector("Review"), 2)),

    // DelegateTask: a destination that lost the acknowledgment of its commit returns that commit once, published once.
    Case("deliver the commit whose record ends at its intent", "DelegateTask", "issued DeliveryAcceptance", _at("CommitIntent/2"), Interrupted,
      Finishes(Vector("DeliveryAcceptance"), 0)),
    // The retained delivery judgment is applied again. It is not asked for again.
    Case("apply a retained delivery acceptance again", "DelegateTask", "ended", _at("ReturnReady/2"), Damaged,
      Finishes(Vector.empty, 0)),

    // RepositorySync: the complete result already exists in every ref. No merge, commit or push is repeated.
    Case("close on a result that all refs already show", "RepositorySync", "answered MergeReview", _at("answered"), Interrupted,
      Finishes(Vector.empty, 0), Some("ended"),
      Some(Stops("actual pending merge cannot establish validation preconditions", Vector.empty, 0))),
    // A record that cannot be decoded during a synchronization returns the storage refusal until its owner restores it.
    Case("stop at a damaged check receipt", "RepositorySync", "issued MergeReview",
      _at("sync.ValidationChecking", "validation-result-0"), Damaged,
      Stops("payload encoding is unsupported", Vector("MergeReview"), 0)),

    // Partial validation: the first check of the repaired candidate is collected and only the second one starts.
    Case("collect the first started check after the repair", "Standalone Fix", "ended", _at("ValidationIntent/0"), Interrupted,
      Finishes(Vector.empty, 1)),
    // Partial validation before the repair: the collected failure leads to one repair and one check of the new candidate each.
    Case("collect the failing check and repair it once", "Standalone Fix", "issued Repair", _at("ValidationIntent/1"), Interrupted,
      Finishes(Vector("Repair"), 2)),

    // Partial validation: the started check is collected and only the other one starts.
    Case("collect a started check and run only the other", "Standalone Review Fix", "ended", _at("ValidationIntent/0"), Interrupted,
      Finishes(Vector.empty, 1)),
    // The retained repair result for the original finding is applied again without a second repair.
    Case("apply a retained repair result again", "Standalone Review Fix", "ended", _at("Inspect/0"), Damaged,
      Finishes(Vector.empty, 2)))

  protected def register(set: String, cases: Vector[Case]): Unit = cases.groupBy(_.episode).toVector.sortBy(_._1).foreach {
    (episode, selected) =>
      s"A $set recovery of $episode" should {
        selected.zipWithIndex.foreach((value, index) =>
          s"${value.name} (${index + 1})${value.observed.fold("")(_ => ", where the prepared expectation is not met")}" in _verify(value, set))
      }
  }
  /** The counts for the qualification record, also when a case fails. */
  override protected def afterAll(): Unit = {
    val counts = Json.obj("cases" -> _observations.map { value =>
      val expected = value.selected.expected
      Json.obj("set" -> value.set.asJson, "episode" -> value.selected.episode.asJson, "name" -> value.selected.name.asJson,
        "loss" -> value.selected.loss.toString.asJson, "point" -> value.selected.point.texts.asJson,
        "met" -> (value.selected.observed.isEmpty && value.run.zip(value.intact).exists((run, intact) =>
          run.works == expected.works && run.checks == expected.checks && run.prompts == 0 && run.outcome == intact)).asJson,
        "observed" -> value.selected.observed.map(_.toString).asJson,
        "stopped" -> value.stopped.asJson, "requiredWorks" -> expected.works.asJson, "requiredChecks" -> expected.checks.asJson,
        "actualWorks" -> value.run.map(_.works).asJson, "actualChecks" -> value.run.map(_.checks).asJson,
        "humanPrompts" -> value.run.map(_.prompts).asJson,
        "duplicateCommits" -> value.run.zip(value.intact).map((run, intact) => run.outcome.commits - intact.commits).asJson,
        "duplicatePublications" -> value.run.zip(value.intact).map((run, intact) =>
          run.outcome.publications - intact.publications).asJson,
        "designs" -> value.run.map(_.designs).asJson,
        "authorityConfirmations" -> value.run.map(_.confirmations).asJson,
        "falseAcceptance" -> value.run.zip(value.intact).map((run, intact) =>
          run.outcome.kind == intact.kind && run.outcome != intact).asJson)
    }.asJson)
    val path = Files.createDirectories(Path.of("target/sm-workflow/work/native-cli")).resolve(report)
    Files.writeString(path, counts.spaces2)
    super.afterAll()
  }
}

/** Every workflow on its usual isolated host. The GoalPhase host names its Phase. */
@org.scalatest.tags.Slow
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeSessionReconstructionCliSpec
    extends NativeSessionReconstructionEpisodes("session-reconstruction-qualification.json") {
  register("known", knownCases)
  register("held-out", heldOutCases)
}

/** The GoalPhase cases again on a host without a runtime definition, which is the
  * standard configuration. The required actions are the same. Only an absent
  * Session differs, because nothing names its Phase. */
@org.scalatest.tags.Slow
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeStandardSessionReconstructionCliSpec
    extends NativeSessionReconstructionEpisodes("standard-session-reconstruction-qualification.json") {
  register("standard host", (knownCases ++ heldOutCases).filter(_.episode == "GoalPhase").map { value =>
    val expected = value.expected match {
      case Expected.Stops(_, works, checks) if value.loss == Loss.Removed =>
        Expected.Stops("Retained mechanical instance is absent", works, checks)
      case other => other
    }
    value.copy(episode = "GoalPhase standard", expected = expected)
  })
}
