package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination, GitObjectId, GitPath, GitTreeChange}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.convert.ValueReader
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import CompileRepairRestore.{Payload, Route}
import DeterministicRepair.*
import SplitPhaseExplicitPartitionFixture.take

/** What counts as progress of a compile repair, and what a restore records.
  * @since   Dec. 28, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class CompileRepairRestoreSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _a = "/work/src/main/scala/A.scala"
  private val _b = "/work/src/main/scala/B.scala"

  private def _error(path: String, line: Int, text: String): CompilerLocator =
    CompilerLocator("compile", path, line, 1, "[error] " + path + ":" + line + ":1: " + text)

  private def _syntax(path: String, line: Int): CompilerLocator =
    CompilerLocator("compile", path, line, 1, "[error] -- [E040] Syntax Error: " + path + ":" + line + ":1\n[error]   |  '}' expected")

  private def _check(property: Prop): Unit =
    Test.check(Test.Parameters.default.withMinSuccessfulTests(200), property).passed shouldBe true

  "A compile repair" should {
    "count as progress when it leaves fewer errors, and never when it changes nothing" in {
      Given("any set of distinct compiler errors in two files")
      val errors = for {
        size <- Gen.choose(1, 8)
        paths <- Gen.listOfN(size, Gen.oneOf(_a, _b))
      } yield paths.zipWithIndex.map { case (path, index) => _error(path, index + 1, "Not found: name" + index) }.toVector
      When("the repair removes some of them, or none")
      Then("only the removal is progress")
      _check(Prop.forAll(errors, Gen.choose(1, 8)) { (before, removed) =>
        val after = before.drop(removed)
        CompileRepairRestore.fewer(before, before, Set(_a, _b)) == false &&
          (after.isEmpty || CompileRepairRestore.fewer(before, after, Set(_a, _b)))
      })
    }

    "keep an edit whose own errors are gone when other files show their first errors" in {
      Given("an edit of one file which had the only reported error")
      val before = Vector(_error(_a, 1, "Not found: name"))
      val later = Vector(_error(_b, 4, "Found: String"), _error(_b, 9, "Found: Int"))
      When("the compiler gets further and reports another file")
      Then("the edit is progress, but not when the edited file has the new errors")
      CompileRepairRestore.fewer(before, later, Set(_a)) shouldBe true
      CompileRepairRestore.fewer(before, later, Set(_a, _b)) shouldBe false
    }

    "keep the removal of the last syntax error although type errors appear" in {
      Given("one syntax error, which hides every type error")
      val before = Vector(_syntax(_a, 3))
      When("the edited file parses and shows two type errors, or another syntax error")
      Then("only the file that parses is progress")
      CompileRepairRestore.fewer(before, Vector(_error(_a, 5, "Found: Int"), _error(_a, 6, "Found: Int")), Set(_a)) shouldBe true
      CompileRepairRestore.fewer(before, Vector(_syntax(_a, 7), _error(_a, 6, "Found: Int")), Set(_a)) shouldBe false
    }

    "judge a tool edit and an AI edit by the same rule" in {
      Given("a failed compile with one syntax error, and the check after its correction")
      val material = (path: String, text: String) => s"[error] -- [E007] Type Mismatch Error: $path:3:4 \n[error] 3 |    $text\n[error]   |    ^"
      def _payload_(tree: String, output: String): GoalPhaseNativeValidation.Payload = {
        val bytes = output.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
        val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1), ProcessExecutionCapture(bytes, bytes.size.toLong, false),
          ProcessExecutionCapture(Vector.empty, 0L, false), Vector.empty, 1L, "compile-repair-progress")
        GoalPhaseNativeValidation.Payload("1", "step-1", GoalPhaseOrderedProgression.Snapshot("b" * 40, tree), Vector(check),
          Vector(RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1), output, "",
            Some(WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))),
          Some("repair-required"))
      }
      val end = "\n[error] one error found\n[error] (Compile / compileIncremental) Compilation failed\n"
      val before = _payload_("a" * 40, s"[error] -- [E040] Syntax Error: $_a:2:12 \n[error] 2 |  def hello {\n[error]   |            ^\n" +
        "[error]   |            '=' expected, but '{' found" + end)
      val after = _payload_("c" * 40, material(_a, "wrong") + end)
      When("the corrected file parses and shows the type error that was hidden")
      Then("the correction stays, and an unchanged failure does not count")
      DeterministicRepair.compilerLocators(before).size shouldBe 1
      DeterministicRepair.compilerLocators(after).size shouldBe 1
      CompileRepairRestore.reduced(before, after, Set(_a)) shouldBe Some(true)
      CompileRepairRestore.reduced(before, before, Set(_a)) shouldBe Some(false)
    }

    "round-trip its restore record and refuse one that restores nothing" in {
      Given("the record of a restored edit by each route")
      val paths = Gen.choose(1, 5).map(size => (1 to size).map(index => s"src/main/scala/F$index.scala").toVector)
      When("the record is encoded and decoded")
      Then("each valid record survives, and equal trees, reversed checks and unknown routes are refused")
      _check(Prop.forAll(Gen.oneOf(Route.values.toVector), paths, Gen.oneOf(Option.empty[String], Some("restored"), Some("conflict"))) {
        (route, files, outcome) =>
          val value = Payload("P1", route.wire, "a" * 40, "b" * 40, "10", "20", files, outcome)
          val codec = CompileRepairRestore.codec
          codec.decode(codec.encode(value)) == Right(value) &&
            Vector(value.copy(failedTree = value.originTree), value.copy(originValidation = "20"),
              value.copy(route = "other"), value.copy(paths = Vector.empty), value.copy(outcome = Some("other")))
              .forall(invalid => codec.decode(codec.encode(invalid)).isLeft)
      })
    }

    "tell the next repairer which routes were tried" in {
      Given("the purpose of a repair")
      When("no edit, or two edits, were taken back")
      Then("only the second purpose names them")
      CompileRepairRestore.requestPurpose("Repair.", Vector.empty) shouldBe "Repair."
      CompileRepairRestore.requestPurpose("Repair.", Vector(Route.Metals, Route.Local)) should include ("(metals, local)")
    }
  }

  "The rewrite before a compilation" should {
    "remove a redundant final by default, and follow what the project says" in {
      Given("projects that say nothing, select the rule, set its options or remove it")
      val versions = Gen.oneOf(None, Some("3.3.8"), Some("2.12.18"), Some("2.13.16"), Some("3.7.0"))
      val options = Gen.option(Gen.oneOf(true, false))
      val stances = Gen.oneOf("silent", "selected", "removed")
      When("the rewrites are chosen")
      Then("the default needs a version that the tool supports, and a statement of the project wins")
      _check(Prop.forAll(versions, options, options, stances) { (version, finalobject, interpolator, stance) =>
        val rules = Map("silent" -> "rules = [DisableSyntax]\n", "selected" -> "rules = [DisableSyntax, RedundantSyntax]\n",
          "removed" -> "rules = [DisableSyntax, RedundantSyntax]\nsm-workflow.scala-lint.remove-rules = [RedundantSyntax]\n")(stance)
        val text = rules + finalobject.fold("")(value => s"RedundantSyntax.finalObject = $value\n") +
          interpolator.fold("")(value => s"RedundantSyntax.stringInterpolator = $value\n")
        val effective = take(WorkflowScalaLintParameters.resolveSelectionC(
          org.simplemodeling.scalalint.ScalaLintProfiles.selection(None, None), Some(com.typesafe.config.ConfigFactory.parseString(text))))
        val stated = Vector("finalObject" -> finalobject, "stringInterpolator" -> interpolator).collect { case (name, Some(true)) => name }.toSet
        val expected = stance match {
          case "removed" => Set.empty[String]
          case "silent" if !version.exists(Set("3.3.8", "2.12.18")) => Set.empty[String]
          case _ => stated ++ Option.when(finalobject.isEmpty)("finalObject")
        }
        WorkflowScalaLintAction.syntaxRewrites(effective, version)._1 == expected &&
          !effective.rules.diff(Vector("RedundantSyntax")).isEmpty && (stance == "selected") == effective.rules.contains("RedundantSyntax")
      })
    }
  }

  "The fixed rules" should {
    "remove every unused import of a file in one edit and change nothing else" in {
      Given("a source with any selection of its imports reported as unused")
      val selections = Gen.choose(1, 6).flatMap(size => Gen.listOfN(size, Gen.oneOf(true, false)))
      When("the compiler reports them, some of them twice")
      Then("exactly the reported lines are gone")
      _check(Prop.forAll(selections) { unused =>
        val imports = unused.indices.map(index => s"import java.util.Name$index").toVector
        val text = (imports :+ "object A {}").mkString("\n") + "\n"
        val reported = unused.zipWithIndex.collect { case (true, index) => index }.toVector
        val materials = (reported ++ reported.take(1)).map(index => _material(text, index, 0, "[E198] Unused Symbol Warning\nunused import"))
        val kept = (unused.zip(imports).collect { case (false, line) => line }.toVector :+ "object A {}").mkString("\n") + "\n"
        ScalaLintRepair.fixedRendered(materials) == Option.when(reported.nonEmpty)(kept)
      })
    }

    "insert the result type of every old procedure, with or without parameters" in {
      Given("the messages of an ordinary Scala 3 compile for two procedures")
      val text = "object A {\n  def show(value: Int) {\n    println(value)\n  }\n  private def hello {\n    println(1)\n  }\n}\n"
      val materials = Vector(1, 4).map { line =>
        val shown = text.linesIterator.toVector(line)
        val column = shown.indexOf("{")
        _material(text, line, column - 1, s"[error] -- [E040] Syntax Error: $_a:${line + 1}:$column \n[error] ${line + 1} |$shown\n" +
          "[error]   |" + " " * column + "^\n[error]   |" + " " * column + "'=' expected, but '{' found")
      }
      When("the fixed rules read them")
      val rendered = ScalaLintRepair.fixedRendered(materials)
      Then("both procedures get their result type and nothing else changes")
      rendered shouldBe Some(text.replace("(value: Int) {", "(value: Int): Unit = {").replace("hello {", "hello: Unit = {"))
    }

    "tell a tool that does not work from a result about one source" in {
      Given("a Metals attempt with each outcome, and the reasons that CNCF reports")
      val attempt = ScalaMetalsProcess.Attempt("session", "1", "step-1", "a" * 40, "1", None, None, None, None)
      val material = _material("object A {}\n", 0, 0, "Not found: Name")
      def _stopped_(disposition: String, reason: String, protocol: Option[String]): Boolean =
        ScalaMetalsProcess.notWorking(ScalaMetalsProcess.completeDirect(attempt, material,
          ScalaMetalsProcess.ApplicationEvidence(material.diagnostic, ScalaMetalsRepair.Policy(), Vector.empty, Vector.empty,
            Vector.empty, true, disposition, reason, None,
            Vector(ScalaMetalsProcess.Observation("Exited(0)", "metals", 1L, "", "", false)), protocol, false)))
      When("the attempts are classified")
      val stopped = Vector("unavailable", "incompatible", "failed", "timed-out", "no-action", "ambiguous", "advisory")
        .filter(outcome => ScalaMetalsProcess.notWorking(attempt.copy(outcome = Some(outcome))))
      Then("only a missing, refused or broken tool stops the command")
      stopped shouldBe Vector("unavailable", "incompatible", "failed")
      _stopped_("Unavailable", "command-only-actions-not-executed", None) shouldBe false
      _stopped_("Ineligible", "edit-outside-authorized-paths", Some("stopped")) shouldBe false
      _stopped_("Ineligible", "diagnostic-not-current-or-ambiguous", Some("stopped")) shouldBe false
      _stopped_("Failed", "unselected-edit-source", Some("stopped")) shouldBe false
      _stopped_("Ineligible", "unprovisioned-existing-bsp-connection", Some("stopped")) shouldBe true
      _stopped_("Ineligible", "metals-build-target-mismatch", Some("stopped")) shouldBe true
      _stopped_("Unverified", "bsp-connection-observation-unavailable", Some("stopped")) shouldBe true
      _stopped_("Failed", "direct-tool-protocol-failure", Some("stopped")) shouldBe true
    }

    "leave a source alone when the message is not one of theirs" in {
      Given("a type error at an import line")
      val material = _material("import java.util.Name\nobject A {}\n", 0, 0, "Not found: Name")
      When("the fixed rules read it")
      val rendered = ScalaLintRepair.fixedRendered(Vector(material))
      Then("they propose nothing")
      rendered shouldBe None
    }
  }

  private def _material(text: String, line: Int, column: Int, message: String): CompilerMaterial = {
    val document = Document("file://" + _a, "a" * 40, 0, text)
    val point = Position(line, column)
    CompilerMaterial("session", "12", document.revision, "11:compile", "src/main/scala/A.scala", "sm-workflow-repository",
      document, Diagnostic("scala-compiler", document.uri, document.revision, 0, "compiler-error", Range(point, point), message))
  }
}

/** The order of compile repairs in an ordinary Step with a real Scala 3 compiler. */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class CompileRepairOrderSpec extends AnyWordSpec with Matchers with GivenWhenThen with ThreeWorkflowManagedRepositoryFixture {
  private val _source = "src/main/scala/RepairExample.scala"

  private final class Step(val root: Path, advance: () => Consequence[V.GoalPhaseAdvanceResult],
    submit: (String, String, Vector[String]) => Boolean, history: () => Vector[String],
    unchangedC: Vector[GitTreeChange] => Consequence[Boolean]) {
    val repository: Path = root.resolve("repository")
    private var _issues = Vector.empty[String]
    def advanceC(): Consequence[V.GoalPhaseAdvanceResult] = advance()
    def next(): V.GoalPhaseAdvanceResult = {
      val result = take(advance())
      _issues = result.work.toVector.filter(_.kind == "RepairStep").flatMap(_.issues).flatMap(_.issues)
        .filterNot(issue => Set("RESOLVED", "DEFERRED")(issue.status)).map(_.identity)
      result
    }
    def causes: Vector[String] = history()
    def unchanged(changes: Vector[GitTreeChange]): Boolean = take(unchangedC(changes))
    def text: String = Files.readString(repository.resolve(_source))
    def settings(yaml: String): Unit = Files.writeString(repository.resolve("project.yaml"), yaml)
    def finish(text: String, reference: String): Unit = {
      Files.createDirectories(repository.resolve(_source).getParent)
      Files.writeString(repository.resolve(_source), text)
      submit("Fixture source " + reference, reference, _issues) shouldBe true
    }
  }

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    super._prepare_sbt_build_(root, scenario)
    val build = root.resolve("repository/build.sbt")
    Files.writeString(build, Files.readString(build).replace("2.12.18", "3.3.8"))
  }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json =
    super.process_plan(root, scenario, goal).mapObject(fields => fields.add("sbtPrograms",
      fields("sbtPrograms").getOrElse(fail("sbtPrograms absent"))
        .mapArray(_.map(_.mapObject(_.add("operation", Json.fromString("compile")))))))

  private def _with_step(name: String)(body: Step => Unit): Unit = {
    val parent = Files.createDirectories(Path.of("target/sm-workflow/work/compile-repair-order").toAbsolutePath)
    val root = Files.createTempDirectory(parent, name + "-").toRealPath()
    val input = V.GoalPhaseStartInput("compile-repair-order", "sm-workflow")
    val check = GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
    val normal = ThreeWorkflowNormalHostFixture.definition(root)
    val host = normal.copy(goal = normal.goal.copy(input = input, candidatePaths = Vector(_source),
      stepValidation = normal.goal.stepValidation.copy(checks = Vector(check)),
      phaseValidation = normal.goal.phaseValidation.copy(checks = Vector(check))))
    val plan = GoalPhaseOrderedProgression.Plan("compile-repair-order", "1", input.phaseIdentity, input.repositoryIdentity,
      Vector(GoalPhaseOrderedProgression.Step("step-1", "Compile the isolated Scala source", Vector(_source), Vector.empty,
        Vector(check.identity))), Vector(check.identity), repairLimit = 4)
    _with_runtime_(root, "Goal", Some(host), GoalPhaseStrategyCallerFixture.parameters(root)) { (owner, component, actor, prepare) =>
      prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(input, "compile-repair-order-selection", "compile-repair-order-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
            take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
            selection.participantIdentity, plan)))))
      } yield ())
      def _call_(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
        Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
      def _invoke_[A: ValueReader](operation: String, properties: List[Property]): Consequence[A] =
        _call_(operation, properties).map(read_value[A])
      val started = take(_invoke_[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input)))
      def _advance_() = _invoke_[V.GoalPhaseAdvanceResult]("advanceGoalPhase",
        NativeWorkflowOperationInputFixture.advance(started.sessionId))
      def _submit_(summary: String, reference: String, issues: Vector[String]): Boolean = {
        val result = V.GoalPhaseWorkResult("completed", summary, Vector.empty, None, None, None, None, None, None, None, None,
          dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
          .copy(issueReport = Option.when(issues.nonEmpty)(V.GoalPhaseIssueReport(issues.map(issue =>
            V.GoalPhaseIssueDisposition(issue, "FIXED", summary, None)), Vector.empty)))
        take(_invoke_[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
          Property("sessionId", started.sessionId, None), Property("result", result.toRecord(), None),
          Property("resultReference", V.WorkflowArtifactReference(reference, "1").toRecord(), None)))).accepted
      }
      def _history_(): Vector[String] = {
        var causes = Vector.empty[String]
        prepare(call => call.goalCurrentC(InstanceIdentity(started.sessionId)).map(current =>
          { causes = current.history.map(_.causation.value); () }))
        causes
      }
      GoalPhaseStrategyCallerFixture.adopt(root, "phase", take(_advance_()))(_call_)
      GoalPhaseStrategyCallerFixture.adopt(root, "step", take(_advance_()))(_call_)
      take(_advance_()).work.map(_.kind) shouldBe Some("ImplementStep")
      def _unchanged_c_(changes: Vector[GitTreeChange]): Consequence[Boolean] = {
        var result: Consequence[Boolean] = Consequence.success(false)
        prepare { call =>
          result = CompileRepairRestore.unchangedC(call.core, changes)
          Consequence.unit
        }
        result
      }
      body(new Step(root, () => _advance_(), _submit_, () => _history_(), _unchanged_c_))
    }
  }

  "An ordinary Step" should {
    "correct an old procedure by a fixed rule before Metals or any AI is asked" in {
      _with_step("fixed") { step =>
        Given("a source with procedure syntax, and Metals switched on but not installed")
        step.settings("validation:\n  metals:\n    enabled: true\n  scalafix:\n    enabled: false\n")
        step.finish("object RepairExample {\n  def show(value: Int) {\n    println(value)\n  }\n  def hello {\n    println(1)\n  }\n}\n", "implementation")
        When("Advance checks the implementation")
        step.next()
        val review = step.next()
        Then("the corrected source is compiled again and goes to review")
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        step.text should include ("def hello: Unit = {")
        step.causes.count(_ == DeterministicRepair.applyIntentCause) should be >= 1
        step.causes should not contain ScalaMetalsProcess.intentCause
        step.causes should not contain CompileRepairRestore.intentCause
      }
    }

    "stop before any check while Scalafix or scalafmt is on and does not work" in {
      _with_step("cleanup") { step =>
        Given("a correct source, a selected Scalafix rewrite, and a project that installed neither tool")
        Files.writeString(step.repository.resolve(".scalafix.conf"),
          "rules = [RedundantSyntax]\nRedundantSyntax.finalObject = true\nRedundantSyntax.stringInterpolator = false\n")
        val source = "object RepairExample {}\n"
        def _refusal_(yaml: String): String = {
          step.settings(yaml)
          step.advanceC() match {
            case Consequence.Failure(conclusion) => conclusion.show
            case Consequence.Success(value) => fail("Unexpected result: " + value.message)
          }
        }
        step.settings("validation: {}\n")
        step.finish(source, "implementation")
        When("Advance reaches the candidate with each of the tools on")
        val dialect = _refusal_("validation: {}\n")
        val scalafix = _refusal_("build:\n  scalaVersion: \"3.3.8\"\n")
        val scalafmt = _refusal_("build:\n  scalaVersion: \"3.3.8\"\nvalidation:\n  scalafix:\n    enabled: false\n  scalafmt:\n    enabled: true\n")
        Then("every call fails and names the tool, the reason and the setting")
        dialect should include ("scalafix is switched on but does not work: project.yaml has no build.scalaVersion")
        scalafix should include ("scalafix is switched on but does not work")
        scalafix should include ("validation.scalafix.enabled")
        scalafmt should include ("scalafmt is switched on but does not work")
        scalafmt should include ("validation.scalafmt.enabled")
        step.text shouldBe source

        When("the project selects no rewrite of its own")
        Files.delete(step.repository.resolve(".scalafix.conf"))
        val default = _refusal_("build:\n  scalaVersion: \"3.3.8\"\n")
        Then("the default rewrite needs the tool in the same way")
        default should include ("scalafix is switched on but does not work")
        default should include ("validation.scalafix.enabled")
        step.text shouldBe source

        When("the project switches Scalafix off and leaves scalafmt at its default")
        step.settings("validation:\n  metals:\n    enabled: false\n  scalafix:\n    enabled: false\n")
        val review = Iterator.continually(step.next()).take(3).find(_.work.exists(_.kind == "ReviewStep"))
        Then("the unchanged source goes to review")
        review should not be empty
        step.text shouldBe source
      }
    }

    "stop with the tool and the reason while Metals does not work, and go on when it is switched off" in {
      _with_step("metals") { step =>
        Given("a type error, and Metals switched on but not installed")
        val original = "object RepairExample {\n  val value: Int = \"bad\"\n}\n"
        step.settings("validation:\n  metals:\n    enabled: true\n  scalafix:\n    enabled: false\n")
        step.finish(original, "implementation")
        When("Advance reaches the repair, and is called again")
        val refusals = Vector(step.advanceC(), step.advanceC()).map {
          case Consequence.Failure(conclusion) => conclusion.show
          case Consequence.Success(value) => fail("Unexpected result: " + value.message)
        }
        Then("each call fails and names the tool, and the setting that switches it off")
        refusals.foreach { refusal =>
          refusal should include ("Metals is switched on but does not work")
          refusal should include ("validation.metals.enabled")
        }
        step.text shouldBe original

        When("the project switches Metals off")
        step.settings("validation:\n  metals:\n    enabled: false\n  scalafix:\n    enabled: false\n")
        val repair = step.next()
        Then("the repair goes to the next means")
        repair.work.map(_.kind) shouldBe Some("RepairStep")
        repair.work.map(_.purpose).getOrElse("") should not include "were taken back"

        When("the caller submits an edit that leaves the same error")
        step.finish(original.replace("bad", "worse"), "ineffective")
        val again = Iterator.continually(step.next()).take(3).find(_.work.exists(_.kind == "RepairStep"))
          .getOrElse(fail("No second repair was issued"))
        Then("the source is the one right before that edit, and the next request says so")
        step.text shouldBe original
        step.causes.count(_ == CompileRepairRestore.resultCause) shouldBe 1
        again.work.map(_.purpose).getOrElse("") should include ("(caller)")

        When("the checked source is compared with the file before an edit is taken back")
        val process = new ProcessBuilder("git", "hash-object", "-w", _source).directory(step.repository.toFile).start()
        val blob = take(GitObjectId.parseC(new String(process.getInputStream.readAllBytes()).trim))
        val change = GitTreeChange("100644", "100644", Some(blob), Some(blob), "M", take(GitPath.parseC(_source)))
        val same = step.unchanged(Vector(change))
        val newer = Vector("changed since", "a longer text than the checked source has").map { value =>
          Files.writeString(step.repository.resolve(_source), original.replace("bad", value))
          step.unchanged(Vector(change))
        }
        Files.delete(step.repository.resolve(_source))
        val deleted = step.unchanged(Vector(change))
        Then("only the checked content may be taken back")
        same shouldBe true
        newer shouldBe Vector(false, false)
        deleted shouldBe false

        When("the next edit repairs the error")
        step.finish(original.replace("\"bad\"", "42"), "effective")
        val review = Iterator.continually(step.next()).take(3).find(_.work.exists(_.kind == "ReviewStep"))
        Then("the edit stays and goes to review")
        review should not be empty
        step.text shouldBe original.replace("\"bad\"", "42")
        step.causes.count(_ == CompileRepairRestore.resultCause) shouldBe 1
      }
    }
  }
}
