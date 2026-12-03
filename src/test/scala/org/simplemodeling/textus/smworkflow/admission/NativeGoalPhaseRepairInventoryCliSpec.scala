package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import java.time.{Instant, LocalDate}
import java.util.concurrent.TimeUnit
import scala.jdk.CollectionConverters.*
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.Consequence
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.RecordPresentable
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseOrderedProgression as O
import GoalPhaseRepairInventoryContinuation as K
import GoalPhaseSourceHistoryAutomatic as A
import GoalPhaseSourceHistoryNormalization as H
import GoalPhaseWorkClassification as C
import NativeWorkflowCliFixture as F
import SplitPhaseExplicitPartitionFixture.take

/** Isolated real Git/Compile/Test and public native Operations. Optional installed
  * selection uses the same fixture, with no production Human/provider claim.
  * @since   Oct. 27, 2026
  *  version Nov.  6, 2026
  * @version Dec.  3, 2026
  * @author  ASAMI, Tomoharu
  */
private[admission] abstract class GoalPhaseRepairInventoryCliFixture extends AnyWordSpec with GivenWhenThen
    with GoalPhaseKnownFailedPhaseValidationFixture {
  private val _product = "src/test/scala/ProductCheck.scala"
  private val _historypaths = Vector("src/test/scala/ReleaseHistoryMissing.scala", "src/test/scala/ReleaseHistorySuffix.scala")
  private val _primary = Path.of("").toAbsolutePath.normalize
  protected def packaged_component: Option[Path] = None
  private val _coding = C.Classification(C.Kind.CODING, C.Complexity.STANDARD, C.Domain.PROGRAMMING, C.Footprint.SMALL)
  private val _review = _coding.copy(kind = C.Kind.REVIEW)
  private val _assignment = C.Assignment(_coding, _coding, _review)
  protected val focusedSuite = "fixture.KnownFailedProductSpec"
  protected val focusedSource = "src/test/scala/fixture/KnownFailedProductSpec.scala"
  protected val mixedSource = "src/main/scala/CompileConsumer.scala"
  protected def focusedFixture(root: Path): Boolean = root.getFileName.toString.startsWith("phase-inventory-focused")
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    val target = root.resolve("repository").resolve(focusedSource)
    if (focusedFixture(root) && !Files.exists(target)) {
      val original = root.resolve("repository").resolve(_product)
      Files.createDirectories(target.getParent)
      Files.writeString(target, "package fixture\n\nprivate[fixture] object SharedFixture { val unchanged = true }\n\n" +
        Files.readString(original))
      Files.writeString(original, "// The fixture suite is in fixture/KnownFailedProductSpec.scala.\n")
      val product = root.resolve("repository").resolve(mixedSource)
      Files.writeString(product, Files.readString(product).replace("object CompileConsumer { val value = 42 }",
        "object CompileConsumer {\n  val value = 42\n}"))
    }
  }
  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
    val commands = super._setup_commands_(root, scenario)
    if (!focusedFixture(root)) commands
    else commands.patch(commands.indexWhere(_.contains("commit")), Vector(Vector("-C",
      root.resolve("repository").toString, "--literal-pathspecs", "add", "--", focusedSource, mixedSource)), 0)
  }
  override protected def _recovery_plan: O.Plan = {
    val original = super._recovery_plan
    original.copy(steps = original.steps.map(_.copy(workClassification = Some(_assignment))),
      phaseReviewClassification = Some(_review))
  }
  override protected def known_repair_limit: Int = 1
  override protected def goal_completion_policy: String = GoalPhasePostCompletionSync.localPolicy
  override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = super.recoveryHost(root)
    val directory = Option.when(root.getFileName.toString.startsWith("phase-inventory-directory"))("new-tests").toVector
    val history = if (root.getFileName.toString.startsWith("phase-inventory-release-history")) _historypaths else Vector.empty
    val focused = if (focusedFixture(root)) Vector(focusedSource, mixedSource) else Vector.empty
    original.copy(goal = original.goal.copy(candidatePaths = Vector("value.txt", _product) ++ directory ++ history ++ focused,
      closure = original.goal.closure.copy(programs = Vector(GoalPhaseNativeClosure.StepProgram("step-1", 1),
        GoalPhaseNativeClosure.StepProgram(GoalPhaseNativeReleaseClosure.programIdentity, 2)))))
  }
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val git = TypedGitHostPlanFixture.plan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString), goalPaths = goal.candidatePaths,
      goalMessages = Vector("Accepted original Step", "Commit the exact repaired Phase inventory"),
      goalSelections = Vector(Vector("value.txt"), Vector(_product)))
    val compile = TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(1), Some(git),
      executionTimeoutMillis = 1200000L, operation = SbtOperation.Compile)
    val test = TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable, Vector(2),
      executionTimeoutMillis = 1200000L, operation = SbtOperation.Test)
    def array(value: Json, key: String): Vector[Json] = value.hcursor.get[Vector[Json]](key).toOption.get
    val focus = Option.when(focusedFixture(root))(TypedSbtHostPlanFixture.plan(root, TypedSbtHostPlanFixture.normalExecutable,
      Vector(3), executionTimeoutMillis = 1200000L, operation = SbtOperation.TestOnly, testClasses = Vector(focusedSuite))).toVector
    val validation = Vector(test) ++ focus
    val programs = array(compile, "sbtPrograms") ++ validation.flatMap(array(_, "sbtPrograms"))
    compile.mapObject(_.add("sbtPrograms", Json.fromValues(programs))
      .add("workspaces", Json.fromValues(array(compile, "workspaces") ++ validation.flatMap(array(_, "workspaces"))))
      .add("workspaceGrants", Json.fromValues(array(compile, "workspaceGrants") ++ validation.flatMap(array(_, "workspaceGrants"))))
      .add("grants", Json.arr(Json.obj("componentId" -> SmWorkflowComponent.componentId.name.asJson,
        "capabilities" -> Json.fromValues((array(compile, "gitPrograms") ++ programs)
          .map(_.hcursor.downField("capability").focus.get))))))
  }
  protected def _json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)
  protected def _read(path: Path): Json = parse(Files.readString(path)).toOption.get
  protected def _result(outcome: String, proposal: Option[GoalPhasePlanRevision.Proposal] = None): V.GoalPhaseWorkResult =
    V.GoalPhaseWorkResult(outcome, "SPECIFICATION-OWNED exact Phase repair result", Vector.empty,
      None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      .copy(planRevision = GoalPhasePlanRevision.publicProposal(proposal))
  protected def _issued_result(issued: V.GoalPhaseAdvanceResult, result: V.GoalPhaseWorkResult): V.GoalPhaseWorkResult = {
    val work = issued.work.get
    if (work.kind != "RepairStep") result
    else {
      work.stepIdentity shouldBe None
      val unresolved = work.issues.toVector.flatMap(_.issues).filter(_.status != "RESOLVED")
      val assigned = unresolved.filter(_.repository == work.selectedPlan.repository)
      assigned should have size 1
      assigned shouldBe unresolved
      assigned.head.step shouldBe "phase:" + work.selectedPlan.phase
      assigned.head.identity should not be empty
      Set("TEST", "REVIEW") should contain(assigned.head.source)
      val disposition = result.outcome match {
        case "decision-needed" => "BLOCKED"
        case "completed" => "FIXED"
        case other => fail("Unexpected fixture RepairStep outcome: " + other)
      }
      val rationale = if (disposition == "BLOCKED")
        "SPECIFICATION-OWNED assigned repair requires the exact inventory or Human direction before completion"
      else "SPECIFICATION-OWNED assigned correction is submitted for fresh native checks and independent review"
      result.copy(issueReport = Some(V.GoalPhaseIssueReport(assigned.map(issue =>
        V.GoalPhaseIssueDisposition(issue.identity, disposition, rationale, None)), Vector.empty)))
    }
  }

  protected final class Cli(val root: Path, val session: String) {
    private var _ordinal = 0
    private val _deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(40)
    def call(service: String, operation: String, args: Vector[String],
      installed: Option[String] = sys.props.get("smworkflow.spec.installedCommand")): F.Result = {
      require(_ordinal < 80 && System.nanoTime() < _deadline, "Finite inventory fixture operation budget exhausted")
      val index = _ordinal
      _ordinal += 1
      val logs = Files.createDirectories(root.resolve("inventory-cli-logs"))
      val stdout = logs.resolve(index + ".json")
      val stderr = logs.resolve(index + ".log")
      val launcher = installed match {
        case Some(executable) =>
          val selected = Path.of(executable)
          require(selected.isAbsolute && Files.isExecutable(selected), "Select an absolute installed CLI")
          Vector(selected.toString, "--runtime-root", root.toString,
            "--textus.assembly.descriptor=" + root.resolve(".textus/assembly.yaml"))
        case None =>
          val component = packaged_component.fold(Vector("--component-dev-dir", _primary.toString)) { car =>
            val repository = Path.of(sys.props("user.home"), ".cncf", "local", "repository", "car")
            Vector("--no-default-components", s"--component-file=$car", s"--repository-dir=$repository")
          }
          Vector(_primary.resolve("bin/launcher").toString, "--classpath-file",
            _primary.resolve("target/cncf.d/runtime-classpath.txt").toString, "--main-class", "org.goldenport.cncf.CncfMain",
            "--", "--force-exit") ++ component ++ Vector("--textus.assembly.descriptor=" + root.resolve(".textus/assembly.yaml"))
      }
      val argv = launcher ++ Vector("command", SmWorkflowComponent.componentId.name + "." + service + "." + operation) ++ args ++ Vector("--json")
      val builder = new ProcessBuilder(argv.asJava).directory(root.toFile).redirectOutput(stdout.toFile).redirectError(stderr.toFile)
      sys.props.get("smworkflow.spec.runtimeRoot").orElse(sys.props.get("smworkflow.spec.installations"))
        .foreach(value => builder.environment().put("SM_WORKFLOW_INSTALLATIONS", value))
      val process = builder.start()
      try {
        process.getOutputStream.close()
        withClue(Files.readString(stderr)) {
          process.waitFor(math.min(_deadline - System.nanoTime(), TimeUnit.MINUTES.toNanos(22)), TimeUnit.NANOSECONDS) shouldBe true
        }
        F.Result(process.exitValue(), F.Invocation(argv, process.pid(), stdout, stderr))
      } finally {
        if (process.isAlive) {
          val stream = process.toHandle.descendants()
          val descendants = try stream.iterator().asScala.toVector finally stream.close()
          process.destroy()
          descendants.filter(_.isAlive).foreach(_.destroy())
          if (!process.waitFor(10L, TimeUnit.SECONDS)) process.destroyForcibly()
          descendants.filter(_.isAlive).foreach(_.destroyForcibly())
          process.waitFor(10L, TimeUnit.SECONDS) shouldBe true
        }
        process.getInputStream.close()
        process.getErrorStream.close()
      }
    }
    def goal(operation: String, args: Vector[String]): F.Result = call("GoalPhaseService", operation, args)
    def advance(): F.Result = goal("advanceGoalPhase", Vector("--sessionId", session))
    def view(result: F.Result): V.GoalPhaseAdvanceResult = {
      val control = result.business[V.GoalPhaseAdvanceResult]
      control.retainedWork.fold(control) { reference =>
        val retained = call(WorkflowRetainedWork.serviceName, WorkflowRetainedWork.readOperation,
          Vector("--input", _json(reference))).business[V.WorkflowRetainedWorkReadResult]
        retained.availability shouldBe "available"
        retained.reference shouldBe reference
        take(V.GoalPhaseAdvanceResult.createC(retained.response))
      }
    }
    def file(name: String, value: RecordPresentable): String = {
      val path = Files.createTempDirectory(root, name + "-").resolve("input.json")
      Files.writeString(path, _json(value))
      path.toUri.toASCIIString
    }
    def prepare(operation: String, value: RecordPresentable): Unit = {
      val result = call("NativeWorkflowPreparationService", operation,
        Vector("--input", _json(value), "--preparationFormat", "legacy-full"))
      withClue(result.invocation.logs) { result.exitCode shouldBe 0 }
      _read(result.invocation.stdout).hcursor.downField("datastore").focus.get.asArray.get should not be empty
      val config = root.resolve(".textus/config.json")
      Files.writeString(config, _read(config).mapObject(_.add("textus.import.data.file", result.invocation.stdout.toString.asJson)).noSpaces)
    }
    def submit(work: V.GoalPhaseAdvanceResult, result: V.GoalPhaseWorkResult, name: String,
      execution: Option[V.WorkflowExecutionEvidence] = None): Unit = {
      goal(work.submitOperation.get, Vector("--sessionId", work.submitSessionId.get, "--result", _json(_issued_result(work, result)),
        "--resultReference", _json(V.WorkflowArtifactReference(name, "1"))) ++ execution.toVector.flatMap(value =>
        Vector("--executionEvidence", _json(value)))).business[V.GoalPhaseWorkSubmissionResult].accepted shouldBe true
    }
    def answer(issued: F.Result, choice: String): Unit = {
      val question = view(issued)
      val answer = V.GoalPhaseOrderedDecisionAnswer(choice, "SPECIFICATION-OWNED actual " + choice)
      val reference = V.WorkflowArtifactReference("inventory-human-" + choice, "1")
      val execution = V.WorkflowExecutionEvidence(Vector(reference), Some("fixture-human"), None, None)
      prepare("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "human", file("issued-human", question),
        file("answer", answer), file("reference", reference), file("execution", execution), "normal-development-host",
        Instant.now().minusSeconds(1).toString, "entity:smworkflow.cli.host_evidence", Some("participant")))
      goal(question.submitOperation.get, Vector("--sessionId", question.submitSessionId.get, "--answer", _json(answer),
        "--resultReference", _json(reference), "--executionEvidence", _json(execution)))
        .business[V.GoalPhaseOrderedDecisionSubmissionResult].accepted shouldBe true
    }
    def describe(proposal: GoalPhasePlanRevision.Proposal): F.Result = goal(GoalPhaseRemainingPlanAdoption.describeOperation,
      Vector("--input", _json(V.GoalPhaseRemainingPlanDescriptionInput(session, GoalPhasePlanRevision.publicProposal(Some(proposal)).get))))
    def input(description: V.GoalPhaseRemainingPlanDescriptionResult, proposal: GoalPhasePlanRevision.Proposal,
      name: String): V.GoalPhaseRemainingPlanAdoptionInput = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target,
      GoalPhasePlanRevision.publicProposal(Some(proposal)).get, "SPECIFICATION-OWNED independently observed inventory direction",
      V.WorkflowArtifactReference(name, "1"))
    def direction(described: F.Result, input: V.GoalPhaseRemainingPlanAdoptionInput): Unit =
      prepare("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "remaining-plan-adoption",
        described.invocation.stdout.toUri.toASCIIString, file("direction", input), file("reference", input.reference),
        file("execution", V.WorkflowExecutionEvidence(Vector(input.reference), Some("participant"), None, None)),
        "normal-development-host", Instant.now().minusSeconds(1).toString, "entity:smworkflow.cli.host_evidence", Some("participant")))
    def adopt(input: V.GoalPhaseRemainingPlanAdoptionInput): F.Result = goal(GoalPhaseRemainingPlanAdoption.adoptionOperation, Vector("--input", _json(input)))
    def review(issued: F.Result, outcome: String = "accept", findings: Vector[String] = Vector.empty): Unit = {
      val reference = V.WorkflowArtifactReference("inventory-independent-phase-review", "1")
      val execution = V.WorkflowExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer"), None, None)
      val work = view(issued)
      val known = work.work.get.issues.toVector.flatMap(_.issues).filter(issue =>
        issue.repository == work.work.get.selectedPlan.repository && issue.source == "REVIEW")
      val result = _result(outcome).copy(findings = findings, issueReport = Option.when(outcome == "accept" && known.nonEmpty)(
        V.GoalPhaseIssueReport(known.map(issue => V.GoalPhaseIssueDisposition(issue.identity, "RESOLVED",
          "SPECIFICATION-OWNED independent Phase review confirms the issued finding is resolved", None)), Vector.empty)))
      prepare("prepareEvidence", V.WorkflowEvidencePreparationInput("GoalPhase", "review", file("issued-review", work),
        file("review", result), file("reference", reference), file("execution", execution), "normal-development-host",
        Instant.now().minusSeconds(1).toString, "entity:smworkflow.cli.host_evidence", None))
      submit(work, result, reference.identity, Some(execution))
    }
    def authority(issued: F.Result, name: String): Unit = prepare("prepareAuthority", V.WorkflowAuthorityPreparationInput(
      file("issued-authority", view(issued)), file("authority", V.WorkflowArtifactReference(name, "1")), "participant",
      "normal-development-host", Instant.now().minusSeconds(1).toString, "entity:smworkflow.cli.host_evidence"))
    def git(args: Vector[String]): String = {
      val stdout = Files.createTempFile(root, "git-read-", ".txt")
      val stderr = Files.createTempFile(root, "git-read-", ".log")
      val process = new ProcessBuilder((Vector("/usr/bin/git", "-C", root.resolve("repository").toString) ++ args).asJava)
        .redirectOutput(stdout.toFile).redirectError(stderr.toFile).start()
      try {
        process.waitFor(15L, TimeUnit.SECONDS) shouldBe true
        withClue(Files.readString(stderr)) { process.exitValue() shouldBe 0 }
        Files.readString(stdout).trim
      } finally { if (process.isAlive) { process.destroyForcibly(); process.waitFor(10L, TimeUnit.SECONDS) }; () }
    }
  }

  protected final case class Episode(root: Path, cli: Cli, original: V.GoalPhaseAdvanceResult, repair: V.GoalPhaseAdvanceResult,
    closedtip: String, history: InstanceRecord)
  protected def _episode(name: String, integratedReviewRepair: Boolean = false): Episode = {
    val root = newKnownRoot(name)
    var session = ""
    var original = Option.empty[V.GoalPhaseAdvanceResult]
    inKnownEpisode(root, initialize = true, componentInstance = "default") { episode =>
      session = episode.start().sessionId
      original = Some(episode.advance(session))
      episode.submitImplementation(original.get).accepted shouldBe true
      episode.acceptStep(episode.advance(session))
    }
    val config = root.resolve(".textus/config.json")
    val settings = _read(_primary.resolve("examples/source-history/goldenport-config.json")).asObject.get
    if (!focusedFixture(root))
      Files.writeString(config, _read(config).mapObject(fields => settings.toVector.foldLeft(fields)((saved, entry) => saved.add(entry._1, entry._2))).noSpaces)
    if (packaged_component.nonEmpty)
      Files.writeString(config, _read(config).mapObject(_
        .add("textus.ai.profile", "codex-cli".asJson)
        .add("textus.ai.bounded-task.openai", "false".asJson)
        .add("textus.ai.bounded-task.local-ollama", "false".asJson)).noSpaces)
    if (sys.props.contains("smworkflow.spec.installedCommand")) Files.writeString(config, Vector(1, 2).foldLeft(_read(config))((value, ordinal) =>
      value.mapObject(_.add("cncf.sbt.runtime-binding.sm-workflow-repository-validation-" + ordinal, "installed".asJson))).noSpaces)
    val cli = new Cli(root, session)
    if (integratedReviewRepair) {
      Files.writeString(root.resolve("phase-ready"), "SPECIFICATION-OWNED ready input\n")
      val phase = cli.advance()
      cli.view(phase).work.get.kind shouldBe "ReviewPhase"
      cli.review(phase, "repair", Vector("The accepted product needs a further in-scope correction"))
    }
    val repair = cli.view(cli.advance())
    repair.work.get.kind shouldBe "RepairStep"
    repair.work.get.stepIdentity shouldBe None
    repair.work.get.completed.map(_.step) shouldBe Vector("step-1")
    repair.repairProgress.get.automaticCount shouldBe 1
    phaseExecutions(root).size shouldBe 1
    var history = Option.empty[InstanceRecord]
    inKnownEpisode(root, componentInstance = "default")(episode => history = Some(episode.current(session)))
    Episode(root, cli, original.get, repair, cli.git(Vector("rev-parse", "HEAD")), history.get)
  }
  protected def _proposal: GoalPhasePlanRevision.Proposal = GoalPhasePlanRevision.Proposal("phase-inventory", "1",
    "The product check itself must be corrected inside the assigned Phase repair",
    _recovery_plan.copy(revision = "inventory-2", phaseRepairInventory = Vector(_product)))
  protected def _bounded_target(target: K.Target): Unit = {
    target.schemaVersion shouldBe "sm-workflow.phase-repair-inventory.v2"
    val record = K.targetRecord(target)
    take(record.toJsonStringC).getBytes(java.nio.charset.StandardCharsets.UTF_8).length should be < (64 * 1024)
    take(K.targetC(record)) shouldBe target
    Vector("semanticRequest", "semanticResult", "pendingPrefix", "deferredAnswer").foreach(field =>
      target.asJson.hcursor.downField(field).succeeded shouldBe false)
  }
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class NativeGoalPhaseFollowupRepairInventoryCliSpec extends GoalPhaseRepairInventoryCliFixture {
  override protected def known_repair_limit: Int = 2
  override protected lazy val packaged_component: Option[Path] =
    Some(Path.of(Files.readString(Path.of("target/sm-workflow/packaged-test-car.txt")).trim))
  override protected def _recovery_plan: O.Plan = {
    val plan = super._recovery_plan
    plan.copy(steps = plan.steps.map(step => step.copy(ownedPaths = step.ownedPaths :+ focusedSource)))
  }

  override protected def _issued_result(issued: V.GoalPhaseAdvanceResult, result: V.GoalPhaseWorkResult): V.GoalPhaseWorkResult =
    if (result.outcome != "decision-needed") super._issued_result(issued, result)
    else {
      val issues = issued.work.get.issues.get.issues.filterNot(_.status == "RESOLVED")
      issues.map(_.source).toSet shouldBe Set("REVIEW", "TEST")
      result.copy(issueReport = Some(V.GoalPhaseIssueReport(issues.map(issue =>
        V.GoalPhaseIssueDisposition(issue.identity, "BLOCKED", "The repair requires the exact test helper path", None)), Vector.empty)))
    }

  "A reserved follow-up Release repair" should afterWord(
    "in spec:goal-phase-repair-inventory-continuation, example:E6, rules:R2,R3") {
    "continue an inventory append after an admitted Phase review and failed supplemental TestOnly" in {
      Given("a real successful FULL and an independent Phase review that reserved the first Release repair")
      val episode = _episode("phase-inventory-focused-followup", integratedReviewRepair = true)
      val cli = episode.cli
      val suite = episode.root.resolve("repository").resolve(focusedSource)
      val sentinel = "val ready = Files.isRegularFile(root.resolve(\"phase-ready\"))"
      Files.readString(suite) should include(sentinel)
      Files.writeString(suite, Files.readString(suite).replace(sentinel, "val ready = false"))
      cli.submit(episode.repair, _result("completed"), "release-review-repair-complete")

      val failed = cli.advance()
      Files.readString(failed.invocation.stderr).linesIterator.exists(line =>
        line.contains("\"operation\":\"test-only\"") && line.contains("\"termination\":\"Exited(1)\"")) shouldBe true
      val followup = cli.view(failed)
      followup.work.get.review shouldBe episode.repair.work.get.review
      followup.work.get.checkFailure should not be empty
      followup.repairProgress.get.ordinaryCount shouldBe 2
      val executions = phaseExecutions(episode.root)
      executions.size shouldBe 2

      When("the follow-up assignment returns a typed append to its existing Phase inventory")
      cli.submit(followup, _result("decision-needed", Some(_proposal)), "followup-inventory-proposal")
      sys.props.get("smworkflow.spec.inventoryPreviousCommand").foreach { previous =>
        val refused = cli.call("GoalPhaseService", "advanceGoalPhase", Vector("--sessionId", cli.session), Some(previous))
        refused.exitCode should not be 0
        Files.readString(refused.invocation.stderr) should include(
          "source crosses its actual phase repair request, failure, result, base, progress or generation")
      }
      val next = cli.view(cli.advance())
      Then("ordinary Advance preserves the exact review, check failure, and repair reservation")
      next.kind shouldBe "Request"
      next.submitSessionId shouldBe followup.submitSessionId
      next.work.get.kind shouldBe "RepairStep"
      next.work.get.selectedPlan.phaseRepairInventory shouldBe _proposal.plan.phaseRepairInventory
      next.work.get.originalBase shouldBe followup.work.get.originalBase
      next.work.get.completed shouldBe followup.work.get.completed
      next.work.get.checkFailure shouldBe followup.work.get.checkFailure
      next.work.get.review shouldBe followup.work.get.review
      next.repairProgress shouldBe followup.repairProgress
      cli.view(cli.advance()) shouldBe next
      phaseExecutions(episode.root) shouldBe executions
      cli.git(Vector("rev-parse", "HEAD")) shouldBe episode.closedtip
      inKnownEpisode(episode.root, componentInstance = "default") { opened =>
        val current = opened.current(cli.session)
        current.history.take(episode.history.history.size) shouldBe episode.history.history
        current.history.count(_.causation.value == K.causation) shouldBe 1
      }
    }
  }
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class NativeGoalPhaseRepairInventoryCliSpec extends GoalPhaseRepairInventoryCliFixture {
  private val _product = "src/test/scala/ProductCheck.scala"
  private val _historypaths = Vector("src/test/scala/ReleaseHistoryMissing.scala", "src/test/scala/ReleaseHistorySuffix.scala")
  private val _review = C.Classification(C.Kind.REVIEW, C.Complexity.STANDARD, C.Domain.PROGRAMMING, C.Footprint.SMALL)
  "E3 automatic inventory continuation" should afterWord(
    "in spec:goal-phase-repair-inventory-continuation, example:E3, rules:R2,R3,R6, phase:P99-INVENTORY-01") {
    "admit the actual typed proposal without a Human then perform fresh checks independent review and actual release commit" in {
      Given("docs/spec/goal-phase-repair-inventory-continuation.md R2,R3,R6 E3: a NEW isolated Session with one accepted Step and a real failed Phase Test")
      val episode = _episode("phase-inventory-automatic")
      val cli = episode.cli
      When("the assigned phase repair returns the inventory-only typed planRevision")
      val legacy = _proposal.copy(plan = _proposal.plan.copy(
        steps = _proposal.plan.steps.map(_.copy(workClassification = None)), phaseReviewClassification = None))
      episode.repair.work.get.selectedPlan.steps.head.workClassification should not be empty
      episode.repair.work.get.selectedPlan.phaseReviewClassification should not be empty
      cli.submit(episode.repair, _result("decision-needed", Some(legacy)), "inventory-proposal-result")
      val continued = cli.view(cli.advance())
      Then("ordinary Advance issues the same phase Repair once without another Human or batch")
      continued.kind shouldBe "Request"
      continued.work.get.kind shouldBe "RepairStep"
      continued.work.get.stepIdentity shouldBe None
      continued.work.get.selectedPlan.steps shouldBe episode.repair.work.get.selectedPlan.steps
      continued.work.get.selectedPlan.phaseRepairInventory shouldBe Vector(_product)
      continued.work.get.originalBase shouldBe episode.original.work.get.originalBase
      continued.work.get.completed shouldBe episode.repair.work.get.completed
      continued.repairProgress shouldBe episode.repair.repairProgress
      continued.submitSessionId shouldBe episode.repair.submitSessionId
      continued.issuedWorkContext.get.continuationId should not be episode.repair.issuedWorkContext.get.continuationId
      cli.view(cli.advance()) shouldBe continued
      phaseExecutions(episode.root).size shouldBe 1
      val source = episode.root.resolve("repository").resolve(_product)
      val predicate = "val ready = Files.isRegularFile(root.resolve(\"phase-ready\"))"
      Files.readString(source) should include(predicate)
      Files.writeString(source, Files.readString(source).replace(predicate, "val ready = true"))
      cli.submit(continued, _result("completed"), "inventory-repair-completed")
      val reviewcall = cli.advance()
      val review = cli.view(reviewcall)
      Then("the admitted product file is the only staged repair and fresh normal Test succeeds before independent Phase review")
      review.work.get.kind shouldBe "ReviewPhase"
      review.work.get.review.get.changedPaths should contain(_product)
      review.work.get.review.get.checks.head.exitCode shouldBe Some(0)
      review.work.get.review.get.checks.head.sbt.get.outcome shouldBe "succeeded"
      cli.git(Vector("diff", "--cached", "--name-only")) shouldBe _product
      phaseExecutions(episode.root).size shouldBe 2
      cli.review(reviewcall)
      var finalresult = cli.advance()
      var rounds = 0
      while (cli.view(finalresult).authorityContext.nonEmpty && rounds < 4) {
        cli.authority(finalresult, "inventory-release-authority-" + rounds)
        rounds += 1
        finalresult = cli.advance()
      }
      val terminal = cli.view(finalresult)
      Then("the native release commit selects the inventory file and retains the accepted Step and original failed check history")
      terminal.kind shouldBe "Terminal"
      cli.git(Vector("rev-parse", "HEAD^")) shouldBe episode.closedtip
      cli.git(Vector("diff-tree", "--no-commit-id", "--name-only", "-r", "HEAD")) shouldBe _product
      cli.git(Vector("status", "--porcelain=v1", "--untracked-files=all")) shouldBe ""
      inKnownEpisode(episode.root, componentInstance = "default") { reopened =>
        val current = reopened.current(cli.session)
        current.history.take(episode.history.history.size) shouldBe episode.history.history
        current.history.count(_.causation.value == K.causation) shouldBe 1
        current.history.count(_.causation.value == "ordered-release-closure:committed") shouldBe 1
        val inventoryentry = current.history.find(_.causation.value == K.causation).get
        val releaseentry = current.history.find(_.causation.value == "ordered-release-closure:intent").get
        reopened.prepare(call => for {
          catalog <- GoalPhaseRuntimeCatalog.loadC()
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
          inventoryreader <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, K.codec)
          inventory <- inventoryreader.loadRetainedC(WorkflowMechanicalTransition.Reference(cli.session + ":ordered-phase-repair-inventory:" +
            (inventoryentry.revision.value - 1), "1"))(using call.executionContext)
          releasereader <- storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, GoalPhaseNativeReleaseClosure.codec)
          release <- releasereader.loadRetainedC(WorkflowMechanicalTransition.Reference(cli.session + ":ordered-release-closure:" +
            (releaseentry.revision.value - 1) + ":committed", "1"))(using call.executionContext)
          _ = {
            val target = inventory.get.receipt.payload.value.target
            _bounded_target(target)
            target.plan.steps shouldBe _recovery_plan.steps
            target.captured.proposal shouldBe legacy
            target.captured.plan.steps shouldBe target.plan.steps
            target.captured.plan.phaseReviewClassification shouldBe target.plan.phaseReviewClassification
            target.captured.plan.acceptance shouldBe target.plan.acceptance
            target.captured.plan.effectiveAcceptance shouldBe target.plan.effectiveAcceptance
            take(GoalPhasePlanRevision.validateCapturedScopeC(target.plan, target.plan.steps.size, target.captured)) shouldBe ()
            target.repairProgress.automaticCount shouldBe 1
            target.requestingWork shouldBe ContextReference(episode.history.suspension.get.continuationIdentity.value,
              (episode.history.revision.value - 1).toString)
            target.requestingResult shouldBe ContextReference("inventory-proposal-result", "1")
            target.sourceRevision shouldBe (episode.history.revision.value + 1).toString
            target.frontierRevision shouldBe target.sourceRevision
            target.questionIdentity shouldBe None
            target.pendingRevision shouldBe None
            target.deferredResult shouldBe None
            target.deferredChoice shouldBe None
            release.get.receipt.payload.value.execution.get.selectedPaths shouldBe Vector(_product)
            release.get.receipt.payload.value.input.plan.phaseRepairInventory shouldBe Vector(_product)
            release.get.receipt.payload.value.commit.get.parent shouldBe episode.closedtip
            release.get.receipt.payload.value.commit.get.identity shouldBe cli.git(Vector("rev-parse", "HEAD"))
          }
        } yield ())
      }
      phaseExecutions(episode.root).size shouldBe 2
    }
  }
  "SHR-RELEASE-01 incomplete Release history" should afterWord(
    "in spec:goal-phase-source-history-recovery, example:E8, rules:SHR-RELEASE-01, phase:common-repair") {
    "observe only the missing comment and validate the same Release without replaying its successful prefix" in {
      Given("an all-closed Phase with an accepted ordinary Release repair and a later malformed managed comment")
      val episode = _episode("phase-inventory-release-history")
      val cli = episode.cli
      val repo = episode.root.resolve("repository")
      val proposal = _proposal.copy(plan = _proposal.plan.copy(phaseRepairInventory = _product +: _historypaths))
      cli.submit(episode.repair, _result("decision-needed", Some(proposal)), "release-history-inventory")
      val continued = cli.view(cli.advance())
      continued.work.get.selectedPlan.phaseRepairInventory shouldBe (_product +: _historypaths)
      val product = repo.resolve(_product)
      val original = Files.readString(product)
      val predicate = "val ready = Files.isRegularFile(root.resolve(\"phase-ready\"))"
      original should include(predicate)
      Files.writeString(product, original.replace(predicate, "val ready = true"))
      val missing = repo.resolve(_historypaths.head)
      val suffix = repo.resolve(_historypaths.last)
      val block = "/**\n * @since Oct. 20, 2026\n * @version Oct. 21, 2026\n */\n"
      val body = "object ReleaseHistoryMissing\n"
      Files.writeString(missing, block + block + body)
      Files.writeString(suffix, "object ReleaseHistorySuffix\n")
      cli.submit(continued, _result("completed"), "release-history-repair")
      val failed = cli.advance()
      failed.exitCode should not be 0
      failed.invocation.logs should include("multiple managed block comments")
      phaseExecutions(episode.root).size shouldBe 1
      cli.git(Vector("diff", "--cached", "--name-only")) shouldBe ""

      When("the same existing host reads the original Release frontier and corrects only the malformed fixture comment")
      val described = cli.goal(H.describeOperation, Vector("--sessionId", cli.session))
      val description = described.business[V.GoalPhaseSourceHistoryNormalizationDescriptionResult]
      description.outcome shouldBe "observation-required"
      description.choices shouldBe empty
      val target = take(H.targetC(description.target))
      target.recovery.step shouldBe ("phase:" + continued.work.get.selectedPlan.phase)
      target.recovery.completedPrefix.map(_.intent.path) shouldBe Vector(_product)
      target.recovery.intent.path shouldBe _historypaths.head
      val rule = take(WorkflowSourceHistoryRule.decodeC(target.recovery.historyPolicy))
      val corrected = take(WorkflowSourceHistoryRule.applyC(rule, WorkflowSourceHistoryRule.Input(_historypaths.head,
        block + body, LocalDate.parse(target.recovery.intent.updatedOn), None, None, true))).text
      Files.writeString(missing, corrected)
      val retained = Vector(product, missing).map(path => (path, Files.readString(path), Files.getLastModifiedTime(path)))
      val invocation = Files.readString(failed.invocation.stderr).linesIterator.flatMap(line => parse(line).toOption)
        .find(_.hcursor.get[String]("event").contains("goal-source-history-invocation")).get
        .hcursor.get[A.Invocation]("invocation").toOption.get
      target.recovery.intent.invocation shouldBe Some(invocation)
      val wire = Json.obj("schemaVersion" -> A.observationSchema.asJson, "target" -> _read(described.invocation.stdout).hcursor
        .downField("target").focus.get, "invocation" -> invocation.asJson,
        "sourceReference" -> ContextReference(failed.invocation.stderr.toUri.toASCIIString, "1").asJson,
        "observedAt" -> Instant.now().toString.asJson, "termination" -> "exited".asJson, "exitCode" -> failed.exitCode.asJson)
      val resource = episode.root.resolve("release-history-caller-observation.json")
      def observe(value: Json): F.Result = {
        Files.writeString(resource, value.noSpaces)
        cli.goal("advanceGoalPhase", Vector("--sessionId", cli.session, "--sourceHistoryObservationResource", resource.toUri.toASCIIString))
      }
      val waiting = cli.view(cli.advance())
      waiting.kind shouldBe "Wait"
      waiting.human shouldBe None

      Then("unconfirmed or crossed observations and a changed index admit no new history effect")
      observe(wire.mapObject(_.remove("exitCode").add("termination", "live".asJson))).exitCode should not be 0
      observe(wire.mapObject(_.add("invocation", invocation.copy(identity = "0" * 32).asJson))).exitCode should not be 0
      cli.git(Vector("add", "--", _product))
      observe(wire).exitCode should not be 0
      cli.git(Vector("restore", "--staged", "--", _product))
      phaseExecutions(episode.root).size shouldBe 1
      retained.foreach { (path, bytes, timestamp) =>
        Files.readString(path) shouldBe bytes
        Files.getLastModifiedTime(path) shouldBe timestamp
      }

      When("the exact terminal observation is admitted and ordinary Advance runs under the retained authority")
      observe(wire).business[V.GoalPhaseAdvanceResult].kind shouldBe "Wait"
      cli.git(Vector("diff", "--cached", "--name-only")) shouldBe ""
      val config = episode.root.resolve(".textus/config.json")
      val assembly = episode.root.resolve(".textus/assembly.yaml")
      val settings = Files.readString(config)
      val descriptor = Files.readString(assembly)
      val parameters = _read(config).asObject.get.toVector.map { (key, value) =>
        key -> value.asString.getOrElse(value.noSpaces)
      }.toMap
      var reconciled = false
      val interrupt: String => Consequence[Unit] = point => {
        if (point == "goal-source-history-automatic-recorded") {
          reconciled = true
          Consequence.stateConflict("Specification interruption after recording the reconciliation")
        } else Consequence.unit
      }
      try _with_runtime_(episode.root, "Goal", Some(recoveryHost(episode.root)), hostParameters = parameters,
        goalAcknowledgement = Some(interrupt), componentInstance = "default") { (owner, component, actor, _) =>
        val opened = new RecoveryEpisode(episode.root, owner, component, actor, _ => ())
        opened.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(cli.session)).isSuccess shouldBe false
        reconciled shouldBe true
      } finally {
        Files.writeString(config, settings)
        Files.writeString(assembly, descriptor)
      }
      cli.git(Vector("add", "--", _product))
      cli.advance().exitCode should not be 0
      Files.readString(suffix) shouldBe "object ReleaseHistorySuffix\n"
      phaseExecutions(episode.root).size shouldBe 1
      cli.git(Vector("restore", "--staged", "--", _product))
      val review = cli.view(cli.advance())
      Then("only the remaining history work runs before ordinary staging and Phase validation")
      review.work.get.kind shouldBe "ReviewPhase"
      review.work.get.completed shouldBe continued.work.get.completed
      review.repairProgress shouldBe episode.repair.repairProgress
      review.work.get.review.get.checks.head.sbt.get.outcome shouldBe "succeeded"
      cli.git(Vector("diff", "--cached", "--name-only")).linesIterator.toSet shouldBe (_product +: _historypaths).toSet
      Files.readString(suffix) should include("@version")
      retained.foreach { (path, bytes, timestamp) =>
        Files.readString(path) shouldBe bytes
        Files.getLastModifiedTime(path) shouldBe timestamp
      }
      phaseExecutions(episode.root).size shouldBe 2
      cli.view(cli.advance()) shouldBe review
      phaseExecutions(episode.root).size shouldBe 2
      inKnownEpisode(episode.root, componentInstance = "default") { opened =>
        val current = opened.current(cli.session)
        val causes = current.history.map(_.causation.value)
        causes.count(_ == "ordered-candidate:source-history-intent-1") shouldBe 1
        causes.count(_ == "ordered-candidate:source-history-result-1") shouldBe 0
        causes.count(_ == "ordered-candidate:source-history-result-0") shouldBe 2
        causes.count(_ == "ordered-source-history-automatic:reconciliation:result") shouldBe 1
        current.history.take(episode.history.history.size) shouldBe episode.history.history
      }
    }
  }

  "E4 actual unanswered and accepted-Defer recovery" should afterWord(
    "in spec:goal-phase-repair-inventory-continuation, example:E4, rules:R4,R5, phase:P99-INVENTORY-01") {
    "retain ordinary integrated-review phase Repair Human resumption without an inventory receipt" in {
      Given("docs/spec/goal-phase-repair-inventory-continuation.md R4,R5 E4: an integrated Phase review reserved the ordinary phase repair")
      val episode = _episode("phase-inventory-ordinary-resume", integratedReviewRepair = true)
      val cli = episode.cli
      episode.repair.work.get.review should not be empty
      cli.submit(episode.repair, _result("decision-needed"), "ordinary-review-repair-decision")
      val question = cli.advance()
      cli.view(question).kind shouldBe "Human"
      When("the actual Human accepts ResumeAssignedWork and owning Advance reopens its retained successor")
      cli.answer(question, "ResumeAssignedWork")
      val resumed = cli.view(cli.advance())
      Then("the ordinary owner reissues the same phase Repair and never probes inventory provenance")
      resumed.work.get.kind shouldBe "RepairStep"
      resumed.work.get.stepIdentity shouldBe None
      resumed.work.get.review shouldBe episode.repair.work.get.review
      resumed.work.get.selectedPlan.phaseRepairInventory shouldBe Vector.empty
      resumed.work.get.completed shouldBe episode.repair.work.get.completed
      resumed.work.get.originalBase shouldBe episode.repair.work.get.originalBase
      resumed.repairProgress shouldBe episode.repair.repairProgress
      cli.view(cli.advance()) shouldBe resumed
      inKnownEpisode(episode.root, componentInstance = "default") { reopened =>
        val current = reopened.current(cli.session)
        val ordinary = current.history.filter(_.causation.value == "inventory-human-ResumeAssignedWork")
        ordinary.size shouldBe 1
        ordinary.head.currentProgression shouldBe Some(ProgressionReference("phase.Repair"))
        current.history.exists(_.causation.value.startsWith(K.humanCausationPrefix)) shouldBe false
        current.history.exists(_.causation.value == K.causation) shouldBe false
      }
      phaseExecutions(episode.root).size shouldBe 1
      cli.git(Vector("rev-parse", "HEAD")) shouldBe episode.closedtip
    }

    "refuse a registered directory inventory before source history or staging can expand it" in {
      Given("docs/spec/goal-phase-repair-inventory-continuation.md R1,R6 E4: the host registers a directory-shaped literal and two dirty descendants")
      val episode = _episode("phase-inventory-directory")
      val cli = episode.cli
      val proposal = _proposal.copy(plan = _proposal.plan.copy(phaseRepairInventory = Vector("new-tests")))
      cli.submit(episode.repair, _result("decision-needed", Some(proposal)), "directory-inventory-proposal")
      val continued = cli.view(cli.advance())
      continued.work.get.selectedPlan.phaseRepairInventory shouldBe Vector("new-tests")
      val directory = Files.createDirectories(episode.root.resolve("repository/new-tests"))
      val first = directory.resolve("A.scala")
      val second = directory.resolve("B.scala")
      Files.writeString(first, "object A\n")
      Files.writeString(second, "object B\n")
      var before = Option.empty[InstanceRecord]
      inKnownEpisode(episode.root, componentInstance = "default")(opened => before = Some(opened.current(cli.session)))
      val index = cli.git(Vector("write-tree"))
      When("semantic completion asks the native owner to admit those actual dirty descendant paths")
      val rejected = cli.goal(continued.submitOperation.get, Vector("--sessionId", continued.submitSessionId.get,
        "--result", _json(_issued_result(continued, _result("completed"))),
        "--resultReference", _json(V.WorkflowArtifactReference("directory-repair-completed", "1"))))
      Then("the native ownership check refuses before any new history or selected stage effect")
      rejected.exitCode should not be 0
      cli.git(Vector("write-tree")) shouldBe index
      cli.git(Vector("diff", "--cached", "--name-only")) shouldBe ""
      Files.readString(first) shouldBe "object A\n"
      Files.readString(second) shouldBe "object B\n"
      inKnownEpisode(episode.root, componentInstance = "default")(opened =>
        take(WorkflowInstanceRecordJsonV1.encodeC(opened.current(cli.session))) shouldBe
          take(WorkflowInstanceRecordJsonV1.encodeC(before.get)))
      phaseExecutions(episode.root).size shouldBe 1
    }

    Vector("unanswered", "Defer", "Cancel").foreach { choice =>
      ("preserve the actual " + choice + " frontier and reject stale duplicate crossed or unproved recovery") in {
        Given("docs/spec/goal-phase-repair-inventory-continuation.md R4,R5 E4: an actual phase repair Human frontier with choice " + choice)
        val episode = _episode("phase-inventory-" + choice.toLowerCase)
        val cli = episode.cli
        cli.submit(episode.repair, _result("decision-needed"), "ordinary-inventory-decision")
        val question = cli.advance()
        cli.view(question).kind shouldBe "Human"
        var humanpending = Option.empty[InstanceRecord]
        inKnownEpisode(episode.root, componentInstance = "default")(opened => humanpending = Some(opened.current(cli.session)))
        val prior = if (choice == "Defer") Some(cli.describe(_proposal).business[V.GoalPhaseRemainingPlanDescriptionResult]) else None
        if (choice != "unanswered") cli.answer(question, choice)
        val describedcall = cli.describe(_proposal)
        if (choice == "Cancel") {
          Then("an actual Cancel never becomes inventory permission or a resumable source")
          describedcall.exitCode should not be 0
        } else {
          val description = describedcall.business[V.GoalPhaseRemainingPlanDescriptionResult]
          val target = take(K.targetC(description.target))
          _bounded_target(target)
          take(description.target.toJsonStringC).getBytes(java.nio.charset.StandardCharsets.UTF_8).length should be < (64 * 1024)
          target.requestingWork shouldBe ContextReference(episode.history.suspension.get.continuationIdentity.value,
            (episode.history.revision.value - 1).toString)
          target.requestingResult shouldBe ContextReference("ordinary-inventory-decision", "1")
          target.sourceRevision shouldBe (episode.history.revision.value + 1).toString
          target.questionIdentity shouldBe Some(humanpending.get.suspension.get.continuationIdentity.value)
          target.pendingRevision shouldBe Some(humanpending.get.revision.value.toString)
          target.frontierRevision shouldBe (humanpending.get.revision.value + (if (choice == "Defer") 1 else 0)).toString
          target.deferredResult shouldBe Option.when(choice == "Defer")(ContextReference("inventory-human-Defer", "1"))
          target.deferredChoice shouldBe Option.when(choice == "Defer")("Defer")
          val unregistered = _proposal.copy(plan = _proposal.plan.copy(phaseRepairInventory = Vector("src/test/Unregistered.scala")))
          cli.describe(unregistered).exitCode should not be 0
          val changedclassification = _proposal.copy(plan = _proposal.plan.copy(
            phaseReviewClassification = Some(_review.copy(complexity = C.Complexity.COMPLEX))))
          cli.describe(changedclassification).exitCode should not be 0
          prior.foreach(value => cli.adopt(cli.input(value, _proposal, "stale-before-defer")).exitCode should not be 0)
          target.deferredResult.nonEmpty shouldBe (choice == "Defer")
          target.questionIdentity should not be empty
          target.pendingRevision should not be empty
          target.plan.steps shouldBe _recovery_plan.steps
          val input = cli.input(description, _proposal, "inventory-independent-direction")
          cli.adopt(input).exitCode should not be 0
          val crossed = input.copy(target = K.targetRecord(target.copy(generation = target.generation + 1)))
          cli.adopt(crossed).exitCode should not be 0
          val forgedcapture = input.copy(target = K.targetRecord(target.copy(captured = target.captured.copy(
            plan = target.captured.plan.copy(phaseReviewClassification = Some(_review.copy(complexity = C.Complexity.COMPLEX)))))))
          cli.adopt(forgedcapture).exitCode should not be 0
          val foreignsource = input.copy(target = K.targetRecord(target.copy(requestingResult = ContextReference("foreign-semantic-source", "1"))))
          cli.adopt(foreignsource).exitCode should not be 0
          val malformed = input.copy(target = GoalPhaseNativeMetadata.record(target.asJson.mapObject(_.add("extra", Json.True))))
          cli.adopt(malformed).exitCode should not be 0
          val explicitnull = input.copy(target = GoalPhaseNativeMetadata.record(target.asJson.mapObject(_.add("deferredResult", Json.Null))))
          cli.adopt(explicitnull).exitCode should not be 0
          val wrongproposal = input.copy(proposal = GoalPhasePlanRevision.publicProposal(Some(_proposal.copy(reason = "Crossed rationale"))).get)
          val mismatched = cli.call("NativeWorkflowPreparationService", "prepareEvidence", Vector("--input", _json(
            V.WorkflowEvidencePreparationInput("GoalPhase", "remaining-plan-adoption", describedcall.invocation.stdout.toUri.toASCIIString,
              cli.file("crossed-direction", wrongproposal), cli.file("crossed-reference", input.reference),
              cli.file("crossed-execution", V.WorkflowExecutionEvidence(Vector(input.reference), Some("participant"), None, None)),
              "normal-development-host", Instant.now().minusSeconds(1).toString, "entity:smworkflow.cli.host_evidence", Some("participant")))))
          mismatched.exitCode should not be 0
          val stale = cli.input(description, _proposal, "inventory-before-defer")
          if (choice == "unanswered") {
            // Prove unanswered supersession directly; this old question remains
            // in native history with no fabricated answer.
            target.deferredChoice shouldBe None
          }
          When("public passive preparation imports independently attributable exact direction and adoption appends one guarded receipt")
          cli.direction(describedcall, input)
          cli.adopt(input).business[V.GoalPhaseRemainingPlanAdoptionResult].accepted shouldBe true
          cli.adopt(input).exitCode should not be 0
          cli.adopt(stale).exitCode should not be 0
          val resumed = cli.view(cli.advance())
          Then("reopening issues only same-phase Repair with original base prefix and counts")
          resumed.work.get.kind shouldBe "RepairStep"
          resumed.work.get.stepIdentity shouldBe None
          resumed.work.get.completed shouldBe episode.repair.work.get.completed
          resumed.work.get.originalBase shouldBe episode.original.work.get.originalBase
          resumed.repairProgress shouldBe episode.repair.repairProgress
          cli.view(cli.advance()) shouldBe resumed
          cli.git(Vector("rev-parse", "HEAD")) shouldBe episode.closedtip
          phaseExecutions(episode.root).size shouldBe 1
          inKnownEpisode(episode.root, componentInstance = "default") { reopened =>
            val current = reopened.current(cli.session)
            current.history.take(episode.history.history.size) shouldBe episode.history.history
            val deferred = current.history.filter(_.causation.value == "inventory-human-Defer")
            current.history.find(_.revision.value.toString == target.pendingRevision.get).get.suspension.get.continuationIdentity.value shouldBe
              target.questionIdentity.get
            deferred.size shouldBe (if (choice == "Defer") 1 else 0)
            if (deferred.nonEmpty) current.history.find(_.causation.value == K.causation).get.revision.value shouldBe deferred.head.revision.next.value
            if (choice == "unanswered") current.history.count(_.causation.value == K.humanCausationPrefix + input.reference.identity) shouldBe 1
          }
        }
      }
    }
  }
}
