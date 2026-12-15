package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import org.goldenport.Consequence
import org.goldenport.protocol.Property
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.RecordPresentable
import org.goldenport.record.io.RecordDecoder
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration
import org.simplemodeling.textus.smworkflow.value as V
import scala.jdk.CollectionConverters.*
import NativeWorkflowCliFixture as F
import SplitPhaseExplicitPartitionFixture.take

/** Native Start and the first assignment use the packaged defaults and the active Git checkout.
  * @since   Dec. 13, 2026
  * @version Dec. 13, 2026
  */
@org.scalatest.tags.Slow
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[PackagedRuntimeTestDeclaration])
final class NativeGoalPhaseCarDefaultsCliSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _project = Path.of("").toAbsolutePath.normalize()
  private val _service = SmWorkflowComponent.componentId.name
  private val _source = "Fixture.scala"
  private val _caller = "strategy-fixture-caller"

  "Packaged GoalPhase Start using Home settings" should {
    "issue the first ImplementStep in a Git checkout with no .textus directory" in {
      _exercise("checkout-absent", linked = false, textus = false)
    }

    "issue the first ImplementStep in a Git checkout with an empty .textus directory" in {
      _exercise("checkout-empty", linked = false, textus = true)
    }

    "issue the first ImplementStep in a linked worktree with no .textus directory" in {
      _exercise("worktree-absent", linked = true, textus = false)
    }

    "issue the first ImplementStep in a linked worktree with an empty .textus directory" in {
      _exercise("worktree-empty", linked = true, textus = true)
    }

    "diagnose a malformed Home process plan before starting a Session" in {
      Given("a fresh Git checkout with an explicit malformed process plan in its isolated Home configuration")
      val root = _fresh_case("invalid-home")
      val episode = new Episode(root)
      val checkout = _primary_checkout(root, episode)
      val home = Files.createDirectories(root.resolve("home/.textus"))
      val malformed = "fixture-incomplete-process-plan"
      Files.writeString(home.resolve("config.json"), Json.obj(
        "textus.subsystem.process-execution.plan" -> Json.fromString(malformed)).noSpaces)
      val input = V.GoalPhaseStartInput("PHASE-CAR-DEFAULTS", "fixture-invalid-home")
      val plan = _plan(input)
      val planfile = Files.writeString(checkout.resolve("plan.json"), plan.asJson.noSpaces)
      episode.git(checkout, "add", "--", "plan.json")
      episode.git(checkout, "commit", "--no-verify", "--no-gpg-sign", "-m", "Select the ordinary Phase Plan")
      val intent = V.GoalPhaseStartIntent(planfile.toUri.toASCIIString, "fixture-selection", "sm-workflow-local",
        "ExplicitHuman", "fixture-invalid-start")

      When("the packaged CLI attempts an ordinary Start with the selected Plan")
      val refused = episode.call(checkout, _cli(home.getParent), "GoalPhaseService.startGoalPhase",
        Vector("--input", _json(input), "--intent", _json(intent)))

      Then("the configuration diagnostic omits the setting value and no Session is returned")
      withClue(refused.boundedDiagnostic) { refused.exitCode should not be 0 }
      val output = Files.readString(refused.invocation.stdout)
      val diagnostic = output + Files.readString(refused.invocation.stderr)
      diagnostic should include("Invalid runtime process JSON")
      diagnostic should not include malformed
      output should not include "sessionId"
    }
  }

  private def _exercise(name: String, linked: Boolean, textus: Boolean): Unit = {
    Given("an isolated Git checkout, a selected Plan, and only common Home configuration")
    val root = _fresh_case(name)
    val episode = new Episode(root)
    val primary = _primary_checkout(root, episode)
    val branch = if (linked) "fixture-worktree" else "main"
    val checkout = if (linked) {
      val path = root.resolve("linked")
      episode.git(primary, "worktree", "add", "-b", branch, path.toString)
      Files.writeString(path.resolve(_source), "object Fixture { val value = 2 }\n")
      episode.git(path, "add", "--", _source)
      episode.git(path, "commit", "--no-verify", "--no-gpg-sign", "-m", "Select the linked worktree base")
      episode.git(path, "push", "--no-verify", "--set-upstream", "origin", branch)
      Files.isRegularFile(path.resolve(".git")) shouldBe true
      episode.git(path, "rev-parse", "--path-format=absolute", "--git-common-dir") shouldBe primary.resolve(".git").toString
      path
    } else primary
    val textusdir = checkout.resolve(".textus")
    if (textus) Files.createDirectory(textusdir)
    Files.exists(textusdir) shouldBe textus
    episode.git(checkout, "branch", "--show-current") shouldBe branch
    val head = episode.git(checkout, "rev-parse", "HEAD")
    val tree = episode.git(checkout, "rev-parse", "HEAD^{tree}")
    if (linked) head should not be episode.git(primary, "rev-parse", "HEAD")

    val input = V.GoalPhaseStartInput("PHASE-CAR-DEFAULTS", "fixture-" + name)
    val plan = _plan(input)
    val inputs = Files.createDirectory(root.resolve("inputs"))
    val inputfile = Files.writeString(inputs.resolve("start-input.json"), _json(input))
    val planfile = Files.writeString(inputs.resolve("start-plan.json"), plan.asJson.noSpaces)
    val home = Files.createDirectories(root.resolve("home/.textus"))
    // The input directory is outside RuntimeRoot. Preparation needs the Home resource binding to read it.
    Files.writeString(home.resolve("config.json"), Json.obj(
      "textus.resource.url.file.roots" -> Json.fromString(root.toString),
      GoalPhaseNativeExecution.logicalOrigin.name -> Json.fromString(_caller),
      "textus.ai.bounded-task.openai" -> Json.False,
      "textus.ai.bounded-task.local-ollama" -> Json.False).noSpaces)
    val cli = _cli(home.getParent)
    val preparation = V.WorkflowGoalStartPreparationInput(inputfile.toUri.toASCIIString, planfile.toUri.toASCIIString,
      "fixture-selection", "sm-workflow-local", "ExplicitHuman", "fixture-prepare",
      "entity:smworkflow.local.goal_selection", "entity:smworkflow.local.goal_plans")

    When("the packaged CLI prepares the selected inputs and starts GoalPhase using the resulting import")
    val prepared = episode.call(checkout, cli, "NativeWorkflowPreparationService.prepareGoalStart",
      Vector("--input", _json(preparation))).business[V.WorkflowPreparationResult]
    withClue(prepared.message.toString) { prepared.status shouldBe Some("prepared") }
    val importref = prepared.retainedImport.getOrElse(fail("Preparation did not retain the selected Plan import"))
    val imported = episode.call(checkout, cli, "NativeWorkflowPreparationService.readPreparedImport",
      Vector("--input", _json(importref)))
    withClue(imported.boundedDiagnostic) { imported.exitCode shouldBe 0 }
    val started = episode.call(checkout, cli, "GoalPhaseService.startGoalPhase", Vector("--input", _json(input),
      s"--textus.import.data.file=${imported.invocation.stdout}")).business[V.GoalPhaseStartResult]

    Then("Start returns the actual Session for the active checkout")
    started.outcome shouldBe "started"
    started.sessionId.trim should not be empty
    Files.isRegularFile(checkout.resolve(".codex-workflow/storage/workflow.sqlite")) shouldBe true
    if (linked) Files.notExists(primary.resolve(".codex-workflow")) shouldBe true

    When("fresh CLI processes advance the same Session and the design caller reports both outstanding designs")
    def _advance_(): V.GoalPhaseAdvanceResult = episode.call(checkout, cli, "GoalPhaseService.advanceGoalPhase",
      Vector("--sessionId", started.sessionId)).business[V.GoalPhaseAdvanceResult]
    Vector("phase", "step").foreach { kind =>
      val pending = _advance_()
      pending.sessionId shouldBe started.sessionId
      val normalized = pending.copy(controlSummary = pending.controlSummary.map(summary =>
        GoalPhaseNativeMetadata.record(_normalize_summary(NativeCallerExecutionFixture.json(summary)))))
      GoalPhaseStrategyCallerFixture.adopt(root, kind, normalized, _caller) { (operation, properties) =>
        _design_call(episode, checkout, cli, operation, properties)
      }
    }
    val issued = _advance_()

    Then("the retained native request assigns the first ImplementStep at the active branch's original base")
    issued.sessionId shouldBe started.sessionId
    issued.kind shouldBe "Request"
    issued.submitOperation shouldBe Some("submitGoalPhaseWorkResult")
    issued.submitSessionId shouldBe Some(started.sessionId)
    val reference = issued.retainedWork.getOrElse(fail("Advance did not return the issued work reference"))
    reference.sessionId shouldBe started.sessionId
    val retained = episode.call(checkout, cli, "WorkflowRetainedWorkService.readWorkflowRetainedWork",
      Vector("--input", _json(reference))).business[V.WorkflowRetainedWorkReadResult]
    retained.availability shouldBe "available"
    retained.reference shouldBe reference
    val detail = take(V.GoalPhaseAdvanceResult.createC(retained.response))
    detail.sessionId shouldBe started.sessionId
    val work = detail.work.getOrElse(fail("The retained response has no issued GoalPhase work"))
    work.kind shouldBe "ImplementStep"
    work.stepIdentity shouldBe Some(plan.steps.head.identity)
    work.selectedPlan.copy(effectiveAcceptance = None) shouldBe F.publicPlan(plan)
    work.originalBase shouldBe V.GoalPhaseNativeSnapshot(head, tree)
    episode.git(checkout, "branch", "--show-current") shouldBe branch
    episode.git(checkout, "status", "--porcelain") shouldBe ""
    Files.exists(textusdir) shouldBe textus
    if (textus) {
      val entries = Files.list(textusdir)
      try entries.count() shouldBe 0L finally entries.close()
    }
  }

  private def _normalize_summary(value: Json): Json =
    GoalPhaseNativeMetadata.normalizePublicJson(value).fold(error => fail(error), identity)

  private def _design_call(episode: Episode, checkout: Path, cli: Vector[String], operation: String,
    properties: List[Property]): Consequence[OperationResponse] = {
    val input = properties.map(_.value) match {
      case List(value: RecordPresentable) => _json(value)
      case _ => fail("Expected one typed design input")
    }
    val result = episode.call(checkout, cli, s"GoalPhaseService.$operation", Vector("--input", input))
    withClue(result.boundedDiagnostic) { result.exitCode shouldBe 0 }
    val output = parse(Files.readString(result.invocation.stdout)).fold(error => fail(error.message), identity)
    val normalized = output.mapObject { fields =>
      Vector("control_summary", "controlSummary").foldLeft(fields) { (current, key) =>
        current(key).fold(current)(summary => current.add(key, _normalize_summary(summary)))
      }
    }
    new RecordDecoder().json(normalized.noSpaces).map(OperationResponse.RecordResponse(_))
  }

  private def _fresh_case(name: String): Path = {
    // Keep linked worktrees outside the source project's ancestor configuration.
    val root = Files.createTempDirectory("sm-workflow-goal-phase-" + name + "-").toRealPath()
    info(s"Fixture directory $root")
    root
  }

  private def _primary_checkout(root: Path, episode: Episode): Path = {
    val primary = Files.createDirectory(root.resolve("primary"))
    val upstream = root.resolve("upstream.git")
    episode.git(root, "init", "--bare", "--initial-branch=main", upstream.toString)
    episode.git(primary, "init", "--initial-branch=main")
    episode.git(primary, "config", "user.name", "Packaged GoalPhase Specification")
    episode.git(primary, "config", "user.email", "goal-phase-spec@example.invalid")
    episode.git(primary, "remote", "add", "origin", upstream.toString)
    Files.writeString(primary.resolve(_source), "object Fixture { val value = 1 }\n")
    Files.writeString(primary.resolve(".gitignore"),
      "/.codex-workflow/\n/target/sm-workflow/logs/ai-opportunities.jsonl\n")
    episode.git(primary, "add", "--", _source, ".gitignore")
    episode.git(primary, "commit", "--no-verify", "--no-gpg-sign", "-m", "Initialize primary checkout")
    episode.git(primary, "push", "--no-verify", "--set-upstream", "origin", "main")
    primary
  }

  private def _plan(input: V.GoalPhaseStartInput): GoalPhaseOrderedProgression.Plan = {
    val checks = Vector("test")
    val step = GoalPhaseOrderedProgression.Step("step-1", "Implement the selected fixture Step",
      Vector(_source), Vector.empty, checks)
    GoalPhaseOrderedProgression.Plan("fixture-plan", "2", input.phaseIdentity, input.repositoryIdentity,
      Vector(step), checks)
  }

  private def _cli(home: Path): Vector[String] =
    F.candidateCommand(_packaged_car) ++ Vector(s"--component-file=${_ai_runtime_car}",
      s"--textus.test.home.path=$home", "--textus.test.home.inherit.runtime=false",
      "--textus.test.home.inherit.repositories=false", "--textus.test.home.inherit.credentials=false",
      "--textus.test.home.inherit.local-data=false")

  private def _packaged_car: Path =
    Path.of(Files.readString(_project.resolve("target/sm-workflow/packaged-test-car.txt")).trim)

  private def _ai_runtime_car: Path = {
    val path = sys.props.get("smworkflow.spec.aiRuntimeCar").orElse(sys.env.get("SM_WORKFLOW_SPEC_AI_RUNTIME_CAR"))
      .map(Path.of(_)).getOrElse(Path.of(sys.props("user.home"),
        ".cncf/local/repository/car/org/simplemodeling/textus/textus-ai-runtime/0.2.3-SNAPSHOT/textus-ai-runtime-0.2.3-SNAPSHOT.car"))
    require(path.isAbsolute && Files.isRegularFile(path), "Select the installed AiRuntime companion CAR")
    path
  }

  private def _json(value: RecordPresentable): String = take(value.toRecord().toJsonStringC)

  private final class Episode(root: Path) {
    private val _logs = Files.createDirectory(root.resolve("logs"))
    private var _ordinal = 0

    def git(cwd: Path, arguments: String*): String = {
      val result = _run(cwd, "git-" + arguments.head, Vector("git") ++ arguments, "stdout")
      withClue(s"cwd=$cwd\n${result.boundedDiagnostic}") { result.exitCode shouldBe 0 }
      Files.readString(result.invocation.stdout).trim
    }

    def call(cwd: Path, cli: Vector[String], operation: String, arguments: Vector[String]): F.Result =
      _run(cwd, operation, cli ++ Vector(s"$_service.$operation") ++ arguments :+ "--json", "stdout.json")

    private def _run(cwd: Path, name: String, argv: Vector[String], outputext: String): F.Result = {
      _ordinal += 1
      val stdout = _logs.resolve(s"${_ordinal}-$name.$outputext")
      val stderr = _logs.resolve(s"${_ordinal}-$name.stderr")
      val builder = new ProcessBuilder(argv.asJava).directory(cwd.toFile)
        .redirectOutput(stdout.toFile).redirectError(stderr.toFile)
      val environment = builder.environment()
      environment.put("GIT_CONFIG_NOSYSTEM", "1")
      environment.put("GIT_CONFIG_GLOBAL", "/dev/null")
      environment.put("GIT_TERMINAL_PROMPT", "0")
      val process = builder.start()
      val invocation = F.Invocation(argv, process.pid(), stdout, stderr)
      try {
        process.getOutputStream.close()
        if (!process.waitFor(120, TimeUnit.SECONDS))
          fail(s"Fixture process exceeded its deadline in $cwd\n${invocation.logs}")
        F.Result(process.exitValue(), invocation)
      } finally if (process.isAlive) {
        process.destroyForcibly()
        process.waitFor(10, TimeUnit.SECONDS)
      }
    }
  }
}
