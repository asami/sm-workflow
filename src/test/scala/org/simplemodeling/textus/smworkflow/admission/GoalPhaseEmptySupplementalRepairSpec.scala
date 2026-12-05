package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.cncf.processexecution.SbtOperation
import org.goldenport.protocol.Property
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.preparation.NativeFailedPhaseRepairPreparation
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeValidation as N
import GoalPhaseQualification as Q
import GoalPhaseFailedPhaseRepairAdoption as A
import GoalPhasePlanRevision as P
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[Phase8QualificationConnectionDeclaration])
final class GoalPhaseEmptySupplementalRepairSpec extends AnyWordSpec with Matchers with GivenWhenThen
    with GoalPhaseValidationRecoveryOperationFixture
    with org.simplemodeling.textus.smworkflow.testing.DevelopFixtureValidation {
  private val _full = N.Check("full", 2, WorkflowSbtValidation.Kind.Test, testScope = Some("full"))
  private val _supplemental = N.Check("supplemental-test", 3, WorkflowSbtValidation.Kind.TestOnly)
  private val _suite = classOf[qualificationfixture.QualificationProductSpec]
  private val _live = "p117.fixture.EmptyLiveSpec"
  private val _live_source = "src/test/scala/p117/fixture/CompanionSpec.scala"
  private val _wrong_class_source = "src/test/scala/p117/fixture/WrongClassSpec.scala"
  private val _wrong_package_source = "src/test/scala/p117/foreign/OtherPackageSpec.scala"
  private val _sources = Vector(_live_source, _wrong_class_source, _wrong_package_source)
  private val _step = "step-2"
  private val _source = """package p117.fixture
    |final class CompanionSpec extends org.scalatest.wordspec.AnyWordSpec
    |@org.scalatest.DoNotDiscover
    |final class EmptyLiveSpec extends org.scalatest.wordspec.AnyWordSpec {
    |  "The selected fixture" should {
    |    "run one test through the ordinary TestOnly" in { assert(true) }
    |  }
    |}
    |""".stripMargin

  override protected def _recovery_plan = super._recovery_plan.copy(phaseChecks = Vector("compile", _full.identity))

  override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val host = super.recoveryHost(root)
    host.copy(goal = host.goal.copy(candidatePaths = host.goal.candidatePaths ++ _sources,
      phaseValidation = host.goal.phaseValidation.copy(checks = host.goal.phaseValidation.checks :+ _full),
      closure = host.goal.closure.copy(programs =
        host.goal.closure.programs :+ GoalPhaseNativeClosure.StepProgram(_step, 2))))
  }

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val buildFile = root.resolve("repository/build.sbt")
    if (!Files.exists(buildFile)) {
      super._prepare_sbt_build_(root, scenario)
      val compile = Files.readString(buildFile)
      TypedSbtHostPlanFixture.buildMetadata(root, _suite)
      val metadata = Files.readString(buildFile)
      Files.writeString(buildFile, compile + "\n" + metadata +
        """Test / definedTests += new TestDefinition("p117.fixture.EmptyLiveSpec", new sbt.testing.SubclassFingerprint {
          |  def superclassName(): String = "org.scalatest.Suite"
          |  def isModule(): Boolean = false
          |  def requireNoArgConstructor(): Boolean = true
          |}, true, Array(new sbt.testing.SuiteSelector))
          |""".stripMargin)
      val file = root.resolve("repository").resolve(_live_source)
      Files.createDirectories(file.getParent)
      Files.writeString(file, _source)
      val wrongClass = root.resolve("repository").resolve(_wrong_class_source)
      val wrongPackage = root.resolve("repository").resolve(_wrong_package_source)
      Files.writeString(wrongClass, "package p117.fixture\nfinal class WrongClassSpec extends org.scalatest.wordspec.AnyWordSpec\n")
      Files.createDirectories(wrongPackage.getParent)
      Files.writeString(wrongPackage, "package p117.foreign\nfinal class EmptyLiveSpec extends org.scalatest.wordspec.AnyWordSpec\n")
      val wrapper = root.resolve("supplemental-sbt-fixture")
      val actual = TypedSbtHostPlanFixture.normalExecutable
      // The isolated fixture reproduces the observed complete CNCF zero-test
      // stream for the annotated source. Once edited it runs the real sbt.
      Files.writeString(wrapper, s"""#!/bin/sh
        |if /usr/bin/grep -q '^@org.scalatest.DoNotDiscover' '$file'; then
        |  echo zero >> '$root/supplemental-executions'
        |  echo '[info] Run completed in 1 milliseconds.'
        |  echo '[info] Total number of tests run: 0'
        |  echo '[info] Suites: completed 0, aborted 0'
        |  echo '[info] Tests: succeeded 0, failed 0, canceled 0, ignored 0, pending 0'
        |  echo '[info] No tests were executed.'
        |  exit 0
        |fi
        |echo real >> '$root/supplemental-executions'
        |exec '$actual' "$$@"
        |""".stripMargin)
      wrapper.toFile.setExecutable(true) shouldBe true
    }
  }

  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] =
    super._setup_commands_(root, scenario).map { command =>
      if (command.contains("add") && command.contains("src/main/scala/CompileConsumer.scala")) command ++ _sources
      else command
    }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val executable = TypedSbtHostPlanFixture.normalExecutable
    val target = Programs.Target(root.resolve("repository"), "main", "origin", "main", root.resolve("upstream.git").toString)
    val git = TypedGitHostPlanFixture.plan(target, goalPaths = goal.candidatePaths,
      goalMessages = goal.closure.programs.map(p => "Goal Step " + p.step),
      goalSelections = Vector(Vector("value.txt"), Vector(_live_source)), completionReadPaths = _sources)
    val original = TypedSbtHostPlanFixture.plan(root, executable, goal.stepValidation.checks.map(_.ordinal), Some(git),
      operation = SbtOperation.Compile)
    val full = TypedSbtHostPlanFixture.plan(root, executable, Vector(_full.ordinal), operation = SbtOperation.Test)
    val supplemental = TypedSbtHostPlanFixture.plan(root, root.resolve("supplemental-sbt-fixture"),
      Vector(_supplemental.ordinal), operation = SbtOperation.TestOnly, testClasses = Vector(_live))
    def rows(plan: Json, key: String): Vector[Json] = plan.hcursor.get[Vector[Json]](key).toOption.get
    val programs = rows(original, "sbtPrograms") ++ rows(full, "sbtPrograms") ++ rows(supplemental, "sbtPrograms")
    val grants = rows(original, "grants").map(_.mapObject(_.add("capabilities",
      Json.fromValues((rows(original, "gitPrograms") ++ programs).map(_.hcursor.downField("capability").focus.get)))))
    original.mapObject(_.add("sbtPrograms", Json.fromValues(programs)).add("grants", Json.fromValues(grants))
      .add("workspaces", Json.fromValues(rows(original, "workspaces") ++ rows(full, "workspaces") ++ rows(supplemental, "workspaces")))
      .add("workspaceGrants", Json.fromValues(rows(original, "workspaceGrants") ++ rows(full, "workspaceGrants") ++ rows(supplemental, "workspaceGrants"))))
  }

  private def executions(root: Path): Vector[String] =
    Files.readString(root.resolve("supplemental-executions")).linesIterator.toVector

  private def select(e: RecoveryEpisode, id: String): Unit = {
    val description = e.invoke[V.GoalPhaseQualificationDescriptionResult](Q.describeOperation,
      List(Property("input", V.GoalPhaseQualificationDescriptionInput(id).toRecord(), None)))
    e.invoke[V.GoalPhaseQualificationSelectionResult](Q.selectOperation,
      List(Property("input", V.GoalPhaseQualificationSelectionInput(id, description.target,
        Vector(_supplemental.identity)).toRecord(), None))).accepted shouldBe true
  }

  "Public repair after zero-test Phase qualification" should {
    "adopt one corrective test-source Step and qualify the changed candidate through the same suite" in {
      Given("a Phase with an accepted Step and a terminal zero-test supplemental qualification")
      val root = freshRecoveryRoot("empty-supplemental-source")
      _prepare_sbt_build_(root, "Goal")
      val policy = Q.Policy("empty-supplemental-fixture", "1", Vector(Q.Scope("phase:" + _recovery_plan.phase, Vector(_supplemental))))
      var id = ""
      var old = Option.empty[N.Saved]
      var adopted = Option.empty[V.GoalPhaseFailedPhaseRepairAdoptionInput]
      withRecoveryEpisode(root, initialize = true, qualificationPolicy = Some(policy)) { e =>
        id = e.start().sessionId
        e.submitImplementation(e.advance(id)).accepted shouldBe true
        e.acceptStep(e.advance(id))
        e.advance(id).kind shouldBe "Wait"
        select(e, id)
        val source = e.current(id).revision.value.toString
        val failure = e.advance(id)
        failure.kind shouldBe "Wait"
        old = e.retained(id, source, "validation")
        val before = old.get.payload
        before.outcome shouldBe Some("failed")
        before.receipts.map(_.identity) shouldBe Vector("compile", "full", _supplemental.identity)
        before.receipts.last.sbt.get.reason shouldBe Some("ZeroTests")
        N.successful(before.receipts.dropRight(1), before.selected) shouldBe true
        executions(root) shouldBe Vector("zero")
        val beforeAdoption = e.current(id)
        val step = GoalPhaseOrderedProgression.Step(_step, "Make the selected suite discoverable", Vector(_live_source),
          Vector("step-1"), Vector("compile"))
        def proposal(corrective: GoalPhaseOrderedProgression.Step) = P.publicProposal(Some(P.Proposal("fixture-zero-suite-repair",
          "1", "Bind the corrective source to the actual suite", _recovery_plan.copy(revision = "2",
            steps = _recovery_plan.steps :+ corrective)))).get
        def describe(proposed: org.goldenport.record.Record) = List(Property("input",
          V.GoalPhaseFailedPhaseRepairDescriptionInput(id, proposed).toRecord(), None))
        Vector("value.txt", _wrong_class_source, _wrong_package_source).foreach { path =>
          e.call(A.describeOperation, describe(proposal(step.copy(ownedPaths = Vector(path))))).isSuccess shouldBe false
        }
        val proposed = proposal(step)
        val description = e.invoke[V.GoalPhaseFailedPhaseRepairDescriptionResult](A.describeOperation, describe(proposed))
        val target = take(A.targetC(description.target))
        target.recovery.emptySupplemental.get.suites shouldBe Vector(_live)
        target.suiteSource.map(proof => proof.path -> proof.suites) shouldBe Some(_live_source -> Vector(_live))
        val reference = V.WorkflowArtifactReference("fixture-zero-test-source-adoption", "1")
        val input = V.GoalPhaseFailedPhaseRepairAdoptionInput(id, description.target, proposed, "AdoptRepairPlan",
          "Allow the exact suite source correction", reference)
        val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None)
        val authorization = take(NativeFailedPhaseRepairPreparation.prepareC(description, input, reference, evidence,
          "participant", "normal-development-host", e.actor.clock.instant().minusSeconds(1)))
        e.prepare(call => call.createC("host_evidence", authorization.recordIdentity, authorization.record))
        val accepted = e.invoke[V.GoalPhaseFailedPhaseRepairAdoptionResult](A.adoptionOperation,
          List(Property("input", input.toRecord(), None)))
        accepted.accepted shouldBe true
        accepted.outcome shouldBe "failed-phase-repair-adopted"
        e.current(id).history.dropRight(1) shouldBe beforeAdoption.history
        executions(root) shouldBe Vector("zero")
        adopted = Some(input)
      }

      When("the same Session is reopened and the issued corrective Step changes the test source")
      withRecoveryEpisode(root, qualificationPolicy = Some(policy)) { e =>
        e.call(A.adoptionOperation, List(Property("input", adopted.get.toRecord(), None))).isSuccess shouldBe false
        val requested = e.advance(id)
        requested.work.get.kind shouldBe "ImplementStep"
        requested.work.get.stepIdentity shouldBe Some(_step)
        requested.work.get.completed.map(_.step) shouldBe Vector("step-1")
        requested.repairProgress.get.automaticCount shouldBe 0
        val path = root.resolve("repository").resolve(_live_source)
        Files.writeString(path, _source.replace("@org.scalatest.DoNotDiscover", ""))
        val result = V.GoalPhaseWorkResult("completed", "Restore discovery for the selected suite", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        e.invoke[V.GoalPhaseWorkSubmissionResult](requested.submitOperation.get, List(
          Property("sessionId", requested.submitSessionId.get, None), Property("result", result.toRecord(), None),
          Property("resultReference", V.WorkflowArtifactReference("fixture-discoverable-suite", "1").toRecord(), None))).accepted shouldBe true
        val review = e.advance(id)
        review.work.get.kind shouldBe "ReviewStep"
        e.acceptStep(review, "fixture-independent-suite-correction-review")
        e.advance(id).kind shouldBe "Wait"
        select(e, id)
        val revisedSource = e.current(id).revision.value.toString
        val finalReview = e.advance(id)
        Then("ordinary qualification runs the fixed suite and reaches independent Phase review for the new candidate")
        finalReview.work.get.kind shouldBe "ReviewPhase"
        finalReview.work.get.completed.map(_.step) shouldBe Vector("step-1", _step)
        val qualified = e.retained(id, revisedSource, "validation").get.payload
        qualified.outcome shouldBe Some("passed")
        qualified.candidate should not be old.get.payload.candidate
        qualified.receipts.last.sbt.get.selection.get.testClasses shouldBe Vector(_live)
        val restored = e.retained(id, old.get.payload.sourceRevision, "validation").get
        restored.record.identity shouldBe old.get.record.identity
        restored.record.revision shouldBe old.get.record.revision
        restored.record.history shouldBe old.get.record.history
        N.codec.encode(restored.payload) shouldBe N.codec.encode(old.get.payload)
        e.advance(id).work.get.kind shouldBe "ReviewPhase"
        executions(root) shouldBe Vector("zero", "real")
      }
    }
  }

  "Selection of a suite declaration" should {
    "ignore comments, literals and nested declarations" in {
      val declaration = "final class EmptyLiveSpec extends org.scalatest.wordspec.AnyWordSpec"
      val header = "package p117.fixture\n"
      Vector(
        header + "/*\n" + declaration + "\n*/\n",
        header + "val saved = \"\"\"\n" + declaration + "\n\"\"\"\n",
        header + "object Nested {\n" + declaration + "\n}\n",
        "package p117.foreign\n" + declaration + "\n"
      ).foreach(text => GoalPhaseReleaseFocusedTests.declaresSuite(text, _live) shouldBe false)
      GoalPhaseReleaseFocusedTests.declaresSuite(_source, _live) shouldBe true
    }
  }
}
