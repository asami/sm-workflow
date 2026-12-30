package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.syntax.*
import io.circe.{Json, parser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import org.goldenport.record.{Record, RecordPresentable}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import NativeWorkflowCliFixture as F
import SplitPhaseExplicitPartitionFixture.take
import StandaloneFixExecution as S
import S.given

/** One representative trace for each entry point that Phase 17 added or changed.
  * The packaged candidate runs every Operation in its own process, in an
  * isolated host and repository. Requests, edits and review judgments are
  * SPECIFICATION-OWNED. Checks and local commits are real. No AI provider,
  * network, push or publication is used.
  * @since   Dec. 24, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativePhase17EntryPointsCliSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with PackagedDelegateChatFixture {
  private val _repository = "specification-provider"
  private val _guide = "docs/guide.md"
  private val _other = "docs/other.md"
  private val _notes = "docs/notes.md"
  private val _spec_path = NativeCommonDelegateTaskFixture.testPath
  private val _counter_path = "src/main/scala/org/simplemodeling/textus/smworkflow/p62authored/LineCounter.scala"

  private final case class View(session: String, kind: String, message: String, state: S.State, work: Option[S.Work],
    issued: Option[V.WorkflowIssuedWorkContext], complete: RecordPresentable)
  private enum Entry(val service: String, val advance: String, val submit: String, val family: String) {
    case Task extends Entry("GoalTaskService", "advanceGoalTask", "submitGoalTaskWorkResult", "GoalTask")
    case Fix extends Entry("StandaloneFixService", "advanceStandaloneFix", "submitStandaloneFixWorkResult", "StandaloneFix")
  }

  private def _json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)
  /** A public answer can replace the check receipts with their summary. */
  private def _receipts(state: Json): Json = state.mapObject(fields =>
    if (fields.contains("checkEvidence") && !fields.contains("receipts")) fields.add("receipts", Json.arr()) else fields)
  private def _wire[A: io.circe.Decoder](record: Record): A = {
    val normalized = GoalPhaseNativeMetadata.normalizePublicJson(parser.parse(take(record.toJsonStringC)).toOption.get)
      .fold(error => fail(error.toString), identity)
    val complete = _receipts(normalized.mapObject(fields => fields("state").fold(fields)(state => fields.add("state", _receipts(state)))))
    complete.as[A].fold(error => fail(error.message + ": " + error.history), identity)
  }

  private final class Host(entry: Entry) {
    private val _scenario = ordinaryChat()
    private val _car = Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim)
    private val _command = F.candidateCommand(_car)
    // The same offline AI companion and isolated home that ordinaryChat selected.
    private val _companion = Vector("--component-file", sys.props.get("smworkflow.spec.aiRuntimeCar")
      .orElse(sys.env.get("SM_WORKFLOW_SPEC_AI_RUNTIME_CAR")).getOrElse(Path.of(System.getProperty("user.home"),
        ".cncf/local/repository/car/org/simplemodeling/textus/textus-ai-runtime/0.2.4-SNAPSHOT/textus-ai-runtime-0.2.4-SNAPSHOT.car").toString),
      "--textus.test.home.path=" + _scenario.root.resolve("offline-home"), "--textus.test.home.inherit.runtime=false",
      "--textus.test.home.inherit.credentials=false", "--textus.test.home.inherit.repositories=true")
    val root: Path = _scenario.root
    val repository: Path = Path.of(_scenario.host.target.root)

    def git(arguments: String*): String = _git(repository, arguments)
    private def _git(directory: Path, arguments: Seq[String]): String = {
      val process = new ProcessBuilder((Vector("/usr/bin/git", "--no-optional-locks", "-C", directory.toString) ++ arguments)*)
        .redirectErrorStream(true).start()
      val text = new String(process.getInputStream.readAllBytes(), UTF_8)
      withClue(text)(process.waitFor() shouldBe 0)
      text
    }
    def head: String = git("rev-parse", "HEAD").trim
    def remote: String = _git(root.resolve("upstream.git"), Vector("rev-parse", "refs/heads/main")).trim
    def status: String = git("status", "--porcelain=v1", "--untracked-files=all")
    def write(path: String, text: String): Unit = {
      Files.createDirectories(repository.resolve(path).getParent)
      Files.writeString(repository.resolve(path), text)
      ()
    }
    def stage(path: String): Unit = take(_run_setup_command_(Vector("-C", repository.toString, "add", "--", path)))
    def commit(message: String): Unit = {
      stage("docs")
      take(_run_setup_command_(Vector("-C", repository.toString, "-c", "user.name=Fixture",
        "-c", "user.email=fixture@example.invalid", "commit", "-m", message)))
    }
    def lines(name: String): Int = {
      val file = root.resolve(name)
      if (Files.exists(file)) Files.readAllLines(file).size else 0
    }
    def processes: Vector[Long] = _scenario.invocations.map(_.pid)
    def file(name: String, value: RecordPresentable): String = {
      val path = Files.createTempFile(root, name + "-", ".json")
      Files.writeString(path, _json(value))
      path.toUri.toASCIIString
    }

    def call(service: String, operation: String, arguments: Vector[String]): F.Result =
      _scenario.callInstalledCar(Path.of(_command.head), _car, _command(2), service, operation, _companion ++ arguments)
    private def _accepted(result: F.Result): F.Result = {
      withClue(result.boundedDiagnostic) { result.exitCode shouldBe 0 }
      result
    }
    private def _prepared(operation: String, input: RecordPresentable): Unit =
      _scenario.selectPreparedImport(_accepted(_scenario.callService("NativeWorkflowPreparationService", operation,
        Vector("--input", _json(input)))))

    /** The control answer refers to details. Read them through their public operations. */
    private def _complete(control: RecordPresentable, work: Option[V.WorkflowRetainedWorkReference], summary: Option[Record],
      materials: Vector[V.WorkflowRetainedFieldReference]): Record = {
      def _fields_(record: Record, omitted: String => Boolean): Record = Record.createFull(
        record.fields.filterNot(field => omitted(field.key)).map(field => field.key -> field.value.single))
      val issued = work.fold(control.toRecord())(reference => _accepted(_scenario.callService(WorkflowRetainedWork.serviceName,
        WorkflowRetainedWork.readOperation, Vector("--input", _json(reference)))).business[V.WorkflowRetainedWorkReadResult].response)
      materials.foldLeft(issued) { (prior, field) =>
        val detail = _accepted(_scenario.callService(WorkflowRetainedWork.serviceName, WorkflowRetainedSnapshot.readOperation,
          Vector("--input", _json(field.reference)))).business[V.WorkflowRetainedSnapshotReadResult]
        val overlay = summary.flatMap(_.getRecord(field.fieldName)).getOrElse(Record.empty)
        _fields_(prior, _ == field.fieldName) ++
          Record.data(field.fieldName -> (_fields_(detail.material, key => overlay.getAny(key).nonEmpty) ++ overlay))
      }
    }
    private def _view(result: F.Result): View = {
      _accepted(result)
      entry match {
        case Entry.Task =>
          val c = result.business[V.GoalTaskView]
          val v = take(V.GoalTaskView.createC(_complete(c, c.retainedWork, c.controlSummary, c.retainedMaterials)))
          View(v.sessionId, v.kind, v.message, _wire[S.State](v.state.get), v.work.map(_wire[S.Work]), v.issuedWorkContext, v)
        case Entry.Fix =>
          val c = result.business[V.StandaloneFixView]
          val v = take(V.StandaloneFixView.createC(_complete(c, c.retainedWork, c.controlSummary, c.retainedMaterials)))
          View(v.sessionId, v.kind, v.message, _wire[S.State](v.state.get), v.work.map(_wire[S.Work]), v.issuedWorkContext, v)
      }
    }

    def prepare(operation: String, preparation: RecordPresentable): Unit = _prepared(operation, preparation)
    def startResult(operation: String, input: RecordPresentable, name: String): F.Result =
      call(entry.service, operation, Vector("--input", _json(input), "--selectionId", name + "-selection",
        "--participant", "participant", "--idempotencyKey", name + "-key"))
    def start(operation: String, input: RecordPresentable, name: String): String = _accepted(startResult(operation, input, name)) match {
      case result if entry == Entry.Task => result.business[V.GoalTaskView].sessionId
      case result => result.business[V.StandaloneFixView].sessionId
    }
    def advance(session: String): View = _view(call(entry.service, entry.advance, Vector("--sessionId", session)))
    /** Ordinary Advance until the request issues work or ends. */
    def next(session: String): View = Iterator.continually(advance(session)).take(8)
      .find(view => view.work.nonEmpty || Set("Terminal", "Human")(view.kind)).getOrElse(fail("The request reached no result"))

    private def _result(outcome: String, summary: String, conditions: Vector[(String, Boolean)]): RecordPresentable = entry match {
      case Entry.Task => V.GoalTaskWorkResult(outcome, summary, Vector.empty, NonEmptyVector.fromVectorUnsafe(
        conditions.map((name, holds) => V.GoalTaskCondition(name, holds, "SPECIFICATION-OWNED judgment"))), Vector.empty, None, None)
      case Entry.Fix => V.StandaloneFixWorkResult(outcome, summary, Vector.empty, NonEmptyVector.fromVectorUnsafe(
        conditions.map((name, holds) => V.StandaloneFixCondition(name, holds, "SPECIFICATION-OWNED judgment"))), Vector.empty, None, None, Vector.empty)
    }
    def submit(view: View, name: String, outcome: String, conditions: Vector[(String, Boolean)]): Unit = {
      val worker = "SPECIFICATION-OWNED-" + name
      val reference = V.WorkflowArtifactReference(worker, "1")
      val review = view.work.exists(_.kind == "Review")
      val role = Option.when(review)(view.work.flatMap(_.operatingProfile).flatMap(_.dispatchDecision).map(_.role)).flatten.getOrElse("ordinary")
      val result = _result(outcome, "SPECIFICATION-OWNED " + name, conditions)
      val execution = V.WorkflowExecutionEvidence(Vector(reference), Some(worker), None,
        Some(V.WorkflowExecutionObservation("DELEGATED", "bounded-spec-caller", worker, role)))
      if (review) _prepared("prepareEvidence", V.WorkflowEvidencePreparationInput(entry.family, "review",
        file("review-request", view.complete), file("review-result", result), file("review-reference", reference),
        file("review-execution", execution), chatIssuer, java.time.Instant.now().minusSeconds(60).toString,
        "entity:smworkflow.cli.host_evidence", None))
      _accepted(call(entry.service, entry.submit, Vector("--sessionId", view.session, "--issuedWorkContext", _json(view.issued.get),
        "--result", _json(result), "--resultReference", _json(reference), "--executionEvidence", _json(execution))))
      ()
    }
  }

  private def _reference(name: String) = V.WorkflowArtifactReference("SPECIFICATION-OWNED-" + name, "1")

  /** A focused behavior test of the existing writer. */
  private def _writer_spec(host: Host): Unit =
    host.write(_spec_path, """package org.simplemodeling.textus.smworkflow.p62authored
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
      |    rendered shouldBe input + "\n"
      |  }}
      |}
      |""".stripMargin)

  /** A counter whose first version does not compile. */
  private def _counter(host: Host, compiles: Boolean): Unit = host.write(_counter_path,
    "package org.simplemodeling.textus.smworkflow.p62authored\n" +
      "object LineCounter { def count(value: String): Int = " + (if (compiles) "value.linesIterator.size" else "missing(value)") + " }\n")

  /** One staged, one unstaged and one untracked change outside the selection. */
  private def _unrelated(host: Host): String = {
    host.write(_other, "staged elsewhere\n")
    host.stage(_other)
    host.write(_other, "staged elsewhere\nand edited again\n")
    host.write(_notes, "unstaged elsewhere\n")
    host.write("scratch.txt", "untracked elsewhere\n")
    s" M $_notes\nMM $_other\n?? scratch.txt\n"
  }
  private def _commit_host(): Host = {
    val host = new Host(Entry.Fix)
    Vector(_guide, _other, _notes).foreach(path => host.write(path, "original " + path + "\n"))
    host.commit("Add the original documents")
    host.write(_guide, "explained guide\n")
    host
  }
  private def _start_commit(host: Host, reviewed: Boolean): (String, V.CommitExistingInput) = {
    val name = if (reviewed) "reviewed-commit" else "direct-commit"
    val input = V.CommitExistingInput(_repository, name, "Commit the existing guide change", "Explain the guide",
      NonEmptyVector.one(_guide), Vector.empty, Vector("compile", "test-only"), NonEmptyVector.one("guide-explained"),
      NonEmptyVector.one(_reference("adopted-request")), "documentation")
    host.prepare(if (reviewed) "prepareReviewedCommitStart" else "prepareDirectCommitStart",
      V.WorkflowCommitExistingStartPreparationInput(host.file("input", input), name + "-selection", "participant", "ExplicitHuman",
        name + "-key", "entity:smworkflow.cli.goal_selection"))
    host.start(if (reviewed) "startReviewedCommit" else "startDirectCommit", input, name) -> input
  }

  "The packaged direct commit" should {
    "commit the selected change once and keep all other work" in {
      Given("one selected edit beside staged, unstaged and untracked work")
      val host = _commit_host()
      val unrelated = _unrelated(host)
      val (base, remote) = (host.head, host.remote)
      When("the request starts and advances in separate processes")
      val (session, input) = _start_commit(host, reviewed = false)
      val ended = host.next(session)
      Then("one local commit holds only the selected file and the supplied message")
      ended.kind shouldBe "Terminal"
      ended.work shouldBe None
      host.git("rev-parse", "HEAD^").trim shouldBe base
      host.git("log", "-1", "--format=%B").trim shouldBe input.message
      host.git("diff-tree", "--no-commit-id", "--name-only", "-r", "HEAD").trim shouldBe _guide
      ended.state.commit.map(_.identity) shouldBe Some(host.head)
      host.status shouldBe unrelated
      And("repeating the Start and the Advance adds no commit, check or push")
      val committed = host.head
      host.startResult("startDirectCommit", input, input.requestIdentity)
      host.advance(session).state.commit shouldBe ended.state.commit
      host.head shouldBe committed
      host.remote shouldBe remote
      host.lines("sbt-executions.txt") shouldBe 0
      host.processes.distinct shouldBe host.processes
    }
  }

  "The packaged reviewed commit" should {
    "commit exactly the tree that an independent reviewer accepted" in {
      Given("one selected edit beside unrelated work and no available AI provider")
      val host = _commit_host()
      val unrelated = _unrelated(host)
      val (base, remote) = (host.head, host.remote)
      val (session, _) = _start_commit(host, reviewed = true)
      When("the request advances")
      val issued = host.next(session)
      Then("the review goes to the caller with only the selected change")
      issued.work.map(_.kind) shouldBe Some("Review")
      val candidate = issued.state.candidate.get
      candidate.paths shouldBe Vector(_guide)
      candidate.diff should include("+explained guide")
      candidate.diff should not include "elsewhere"
      host.head shouldBe base
      When("another worker accepts the candidate")
      host.submit(issued, "independent-reviewer", "accept", Vector("guide-explained" -> true))
      val ended = host.next(session)
      Then("the commit has the reviewed tree and nothing is pushed")
      ended.kind shouldBe "Terminal"
      host.git("rev-parse", "HEAD^{tree}").trim shouldBe candidate.tree
      host.git("rev-parse", "HEAD^").trim shouldBe base
      host.status shouldBe unrelated
      host.remote shouldBe remote
    }
  }

  "The packaged standalone FIX" should {
    "route a compiler failure to a bounded repair and leave the result uncommitted" in {
      Given("an existing edit that does not compile, with a focused test")
      val host = new Host(Entry.Fix)
      val base = host.head
      _counter(host, compiles = false)
      _writer_spec(host)
      val input = V.StandaloneFixInput(_repository, "compiler-fix", "Count the lines of a text",
        NonEmptyVector.of(_counter_path, _spec_path), NonEmptyVector.of("compile", "test-only"),
        NonEmptyVector.one("count-lines"), NonEmptyVector.one(_reference("adopted-request")),
        false, "code", "off", 10, None, compatibilityReview = None)
      host.prepare("prepareStandaloneFixStart", V.WorkflowStandaloneFixStartPreparationInput(host.file("input", input),
        "compiler-fix-selection", "participant", "ExplicitHuman", "compiler-fix-key", "entity:smworkflow.cli.goal_selection"))
      When("the request starts and its compilation fails")
      val session = host.start("startStandaloneFix", input, "compiler-fix")
      val repairing = host.next(session)
      Then("the first issued work is a repair that names the actual cause, and the test has not run")
      withClue(repairing.message) { repairing.work.map(_.kind) shouldBe Some("Repair") }
      repairing.state.receipts.exists(receipt => receipt.stdout.contains("missing") || receipt.stderr.contains("missing") ||
        receipt.managedSbt.flatMap(_.diagnosis).exists(_.toString.contains("missing"))) shouldBe true
      host.lines("sbt-executions.txt") shouldBe 1

      Given("a diagnostic history request containing the exact issued repair context")
      val issued = repairing.issued.get
      val diagnostic = V.GoalPhaseDiagnosticInformationInput(issued, "compiler-repair-history", Vector.empty, Vector.empty, None)
      val resource = Vector("--inputResource", host.file("compiler-repair-history", diagnostic))
      val inlineArguments = Vector("--input", _json(diagnostic))
      def _diagnostic_call_(arguments: Vector[String]): F.Result =
        host.call(Entry.Fix.service, StandaloneFixService.diagnosticOperation, arguments)

      When("the packaged diagnostic operation receives the typed file or inline input")
      val fromresource = _diagnostic_call_(resource)
      val frominline = _diagnostic_call_(inlineArguments)
      Then("both requests resolve history for the same issued repair without running validation")
      withClue(fromresource.boundedDiagnostic) { fromresource.exitCode shouldBe 0 }
      withClue(frominline.boundedDiagnostic) { frominline.exitCode shouldBe 0 }
      val history = fromresource.business[V.GoalPhaseDiagnosticInformationResult]
      history.status shouldBe "history"
      history.requestIdentity shouldBe diagnostic.requestIdentity
      history.issuedWorkContext.runId shouldBe session
      history.issuedWorkContext.continuationId shouldBe issued.continuationId
      history.issuedWorkContext.expectedRevision shouldBe issued.expectedRevision
      _json(frominline.business[V.GoalPhaseDiagnosticInformationResult]) shouldBe _json(history)

      When("the same operation receives an ambiguous input or a crossed work context")
      val ambiguous = _diagnostic_call_(inlineArguments ++ resource)
      val crossedrun = diagnostic.copy(issuedWorkContext = issued.copy(runId = session + "-other"))
      val crossedwork = diagnostic.copy(issuedWorkContext = issued.copy(continuationId = issued.continuationId + "-other"))
      val wrongrun = _diagnostic_call_(Vector("--inputResource", host.file("crossed-repair-run", crossedrun)))
      val wrongwork = _diagnostic_call_(Vector("--inputResource", host.file("crossed-repair-work", crossedwork)))
      Then("none can read the repair history or start another check")
      ambiguous.exitCode should not be 0
      wrongrun.exitCode should not be 0
      wrongwork.exitCode should not be 0
      host.lines("sbt-executions.txt") shouldBe 1

      When("the repair corrects the cause")
      _counter(host, compiles = true)
      host.submit(repairing, "repairer", "completed", Vector("count-lines" -> true))
      val ended = host.next(session)
      Then("compilation and the test pass and the result stays uncommitted")
      withClue(ended.message) { ended.kind shouldBe "Terminal" }
      ended.state.automaticCount shouldBe 1
      ended.state.ordinaryCount shouldBe 1
      ended.state.commit shouldBe None
      host.lines("sbt-executions.txt") shouldBe 3
      host.head shouldBe base
      host.status shouldBe s"A  $_counter_path\nA  $_spec_path\n"

      When("the original diagnostic file is submitted after the repair completes")
      val closed = _diagnostic_call_(resource)
      Then("the closed work is refused without starting another check")
      closed.exitCode should not be 0
      host.lines("sbt-executions.txt") shouldBe 3
    }
  }

  "The packaged Task" should {
    "carry combined sources through two dependent units to one review and one commit" in {
      Given("a specification and an issue, two ordered units and one related repository")
      val host = new Host(Entry.Task)
      val (base, remote) = (host.head, host.remote)
      val conditions = Vector("one-terminator", "count-lines")
      val sources = Vector("specification", "issue").map { kind =>
        val document = host.root.resolve(kind + ".md")
        Files.writeString(document, s"# SPECIFICATION-OWNED $kind\n")
        V.WorkflowRequirementSource(kind, V.WorkflowArtifactReference(document.toUri.toASCIIString, "1"))
      }
      val adoption = V.WorkflowRequirementAdoption(NonEmptyVector.fromVectorUnsafe(sources), NonEmptyVector.fromVectorUnsafe(
        conditions.zip(sources).map((condition, source) => V.WorkflowAdoptedRequirement(condition, NonEmptyVector.one(source.reference)))),
        Vector.empty)
      val composition = V.GoalTaskComposition(Vector(
        V.GoalTaskWorkUnit("counter", "Count the lines of a text", NonEmptyVector.one(_counter_path), NonEmptyVector.one("count-lines"), Vector("writer")),
        V.GoalTaskWorkUnit("writer", "Specify the line writer", NonEmptyVector.one(_spec_path), NonEmptyVector.one("one-terminator"), Vector.empty)),
        Vector(V.GoalTaskRelatedRepository("related-repository", "related-delivery")))
      val input = V.GoalTaskInput(_repository, "combined-task", "Specify the writer and count lines",
        NonEmptyVector.of(_spec_path, _counter_path), NonEmptyVector.of("compile", "test-only"), NonEmptyVector.fromVectorUnsafe(conditions),
        NonEmptyVector.fromVectorUnsafe(sources.map(_.reference)), true, "code", "off", 10, "combined", Vector.empty, None,
        Some(adoption), Some(composition))
      host.prepare("prepareGoalTaskStart", V.WorkflowGoalTaskStartPreparationInput(host.file("input", input),
        "combined-task-selection", "participant", "ExplicitHuman", "combined-task-key", "entity:smworkflow.cli.goal_selection"))
      val session = host.start("startGoalTask", input, "combined-task")

      When("the first unit is implemented")
      val writing = host.next(session)
      writing.work.map(_.kind) shouldBe Some("Implement")
      TaskComposition.active(writing.state).map(_.identity) shouldBe Some("writer")
      _writer_spec(host)
      host.submit(writing, "writer", "completed", Vector("one-terminator" -> true, "count-lines" -> false))
      val counting = host.next(session)
      Then("the dependent unit follows in the same Session without a review or commit")
      withClue(counting.message) { counting.work.map(_.kind) shouldBe Some("Implement") }
      TaskComposition.active(counting.state).map(_.identity) shouldBe Some("counter")
      host.head shouldBe base

      When("the second unit first fails to compile and is then repaired")
      _counter(host, compiles = false)
      host.submit(counting, "counter", "completed", Vector("one-terminator" -> true, "count-lines" -> true))
      val repairing = host.next(session)
      withClue(repairing.message) { repairing.work.map(_.kind) shouldBe Some("Repair") }
      _counter(host, compiles = true)
      host.submit(repairing, "repairer", "completed", Vector("one-terminator" -> true, "count-lines" -> true))
      val reviewing = host.next(session)
      Then("one review covers both units and their attributed conditions")
      withClue(reviewing.message) { reviewing.work.map(_.kind) shouldBe Some("Review") }
      reviewing.state.finishedUnits.toVector.flatten.map(_.identity) shouldBe Vector("writer", "counter")
      reviewing.state.candidate.get.paths.sorted shouldBe Vector(_counter_path, _spec_path).sorted
      val attribution = reviewing.state.input.asJson.hcursor.downField("requirementAdoption").focus.getOrElse(Json.Null).noSpaces
      sources.foreach(source => attribution should include(source.reference.identity))
      host.head shouldBe base

      When("an independent reviewer accepts the integrated candidate")
      host.submit(reviewing, "independent-reviewer", "accept", conditions.map(_ -> true))
      val ended = host.next(session)
      Then("one local commit closes the Task")
      withClue(ended.message) { ended.kind shouldBe "Terminal" }
      ended.state.commit.map(_.identity) shouldBe Some(host.head)
      host.git("rev-parse", "HEAD^").trim shouldBe base
      host.git("diff-tree", "--no-commit-id", "--name-only", "-r", "HEAD").linesIterator.toVector.sorted shouldBe
        Vector(_counter_path, _spec_path).sorted
      host.remote shouldBe remote
      And("the unobserved related delivery is reported and not claimed as finished")
      val report = host.call("GoalTaskService", "describeGoalTaskRelatedDelivery", Vector("--input",
        _json(V.GoalTaskRelatedDeliveryInput(session, Vector.empty))))
      withClue(report.boundedDiagnostic) { report.exitCode shouldBe 0 }
      val text = Files.readString(report.invocation.stdout)
      text should include("related-delivery")
      text should include(GoalTaskRelatedDelivery.notobserved)
      text should not include ("\"" + GoalTaskRelatedDelivery.delivered + "\"")
    }
  }
}
