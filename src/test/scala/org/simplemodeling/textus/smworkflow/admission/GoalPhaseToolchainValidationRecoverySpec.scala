package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardOpenOption}
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.Program
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.goldenport.cncf.spi.ai.runner.*
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.{WorkflowComponentStorage, WorkflowMechanicalTransition, WorkflowWorkOrderJsonV1}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRecord, ProgressionReference}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.protocol.Property
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as Public
import GoalPhaseNativeProgramRepair as Repair
import GoalPhaseNativeRun as Native
import GoalPhaseNativeValidation as Validation
import GoalPhaseToolchainValidationRecovery as Recovery
import NativeIncludedWorkAttempt as Attempt

/** @since Dec. 14, 2026 */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseToolchainValidationRecoverySpec extends AnyWordSpec with GivenWhenThen
    with GoalPhaseValidationRecoveryOperationFixture {
  private val _phase_selection = "phase-selection.md"
  private val _checklist_selection = "phase-checklist.md"

  override protected def recoveryStrategyFixture: Boolean = true

  override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = super.recoveryHost(root)
    if (!Files.isRegularFile(root.resolve("admission-case"))) original
    else {
      val goal = original.goal
      val paths = goal.candidatePaths ++ Option.when(Files.isRegularFile(root.resolve("expanded-scope")))("build-settings.sbt")
      original.copy(goal = goal.copy(candidatePaths = paths, stepValidation = goal.stepValidation.copy(checks =
        goal.stepValidation.checks.map(check => if (check.ordinal == 2)
          check.copy(kind = WorkflowSbtValidation.Kind.Test, testScope = Some("admission")) else check))))
    }
  }

  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val original = super.process_plan(root, scenario, goal)
    if (!Files.isRegularFile(root.resolve("admission-case"))) original
    else original.mapObject(fields => fields.add("sbtPrograms", Json.fromValues(fields("sbtPrograms").flatMap(_.asArray).get.map { program =>
      if (program.hcursor.get[String]("target").contains("sm-workflow-repository-validation-2")) program.mapObject(row =>
        row.add("operation", Json.fromString("test")))
      else program
    })))
  }

  override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
    val commands = super._setup_commands_(root, scenario)
    if (Files.isRegularFile(root.resolve("admission-case"))) commands.patch(commands.indexWhere(_.contains("commit")),
      Vector(Vector("-C", root.resolve("repository").toString, "--literal-pathspecs", "add", "--",
        "project/LabelledTests.scala", "src/test/scala/ProductCheck.scala", _phase_selection, _checklist_selection)), 0)
    else commands
  }

  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val build = root.resolve("repository/build.sbt")
    if (!Files.exists(build)) {
      super._prepare_sbt_build_(root, scenario)
      if (Files.isRegularFile(root.resolve("admission-case"))) {
        val compile = Files.readString(build).linesIterator.drop(1).mkString("\n")
        _prepare_admission_build(root, build, compile)
        val plan = _expanded_plan(_recovery_plan)
        val document = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.phase-plan.v1"), "plan" -> plan.asJson,
          "bindings" -> Json.arr(Json.obj("step" -> Json.fromString(plan.steps.head.identity),
            "items" -> Json.arr(Json.fromString("fixture-admission")))))
        Files.writeString(build.getParent.resolve(_phase_selection), "```sm-workflow-plan\n" + document.noSpaces + "\n```\n")
        Files.writeString(build.getParent.resolve(_checklist_selection), "- [ ] fixture-admission: Run the registered checks.\n")
      }
      Files.writeString(build, """
        |Compile / sourceGenerators += Def.task {
        |  val fixture = baseDirectory.value.getParentFile
        |  IO.append(fixture / "toolchain-invocations.txt", "compile\n")
        |  if (!(fixture / "cozy-ready").isFile) {
        |    streams.value.log.error("[sbt-cozy] cozy delegate failed (1)")
        |    streams.value.log.error("[sbt-cozy] recovery: publish-or-select-the-exact-project-owned-Cozy-generator-coordinate")
        |    sys.error("org/simplemodeling/SimpleModeler/generator/scala/model/ScalaModel$DocumentationMode")
        |  }
        |  Seq.empty[File]
        |}.taskValue
        |""".stripMargin, StandardOpenOption.APPEND)
    }
  }

  private def _expanded_plan(plan: GoalPhaseOrderedProgression.Plan): GoalPhaseOrderedProgression.Plan =
    plan.copy(revision = "2", steps = plan.steps.map(step => step.copy(ownedPaths = step.ownedPaths :+ "build-settings.sbt")))

  private def _prepare_admission_build(root: Path, build: Path, compile: String): Unit = {
    val fixture = classOf[GoalPhaseToolchainValidationRecoverySpec]
    TypedSbtHostPlanFixture.buildMetadata(root, fixture)
    TypedSbtHostPlanFixture.appendAdmissionTask(build.getParent)
    val suite = "org.simplemodeling.textus.smworkflow.fixture.ToolchainAdmissionSpec"
    Files.writeString(build, Files.readString(build).replace(fixture.getName, suite)
      .replace("testAdmission", "fixtureAdmission") + "\n" + compile + "\n")
    Files.writeString(build.getParent.resolve("src/test/scala/ProductCheck.scala"), """package org.simplemodeling.textus.smworkflow.fixture
      |
      |final class ToolchainAdmissionDeclaration
      |    extends org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration
      |
      |@org.goldenport.cncf.validation.annotation.ValidationSpecification(declaration = classOf[ToolchainAdmissionDeclaration])
      |final class ToolchainAdmissionSpec extends org.scalatest.wordspec.AnyWordSpec
      |    with org.scalatest.matchers.should.Matchers with org.scalatest.GivenWhenThen {
      |  "the recovered candidate" should {
      |    "contain the required build settings" in {
      |      Given("the primary repository and its staged build settings")
      |      val path = java.nio.file.Path.of("build-settings.sbt")
      |      When("the admitted test reads the active build settings")
      |      val settings = java.nio.file.Files.readString(path)
      |      Then("the expected Admission task alias is available")
      |      settings should include("fixtureAdmission")
      |    }
      |  }
      |}
      |""".stripMargin)
  }

  private def _invocations(root: Path): Int = Files.readString(root.resolve("toolchain-invocations.txt")).linesIterator.size

  private class UnknownProvider extends AiRunner {
    private var _calls = 0
    def calls: Int = _calls
    def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
      Consequence.stateConflict("Fixture defines only record execution")
    def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
      Consequence.stateConflict("Fixture defines only record execution")
    def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
      _calls += 1
      Consequence.stateConflict("Fixture provider returned no determinate result")
    }
  }


  // Use the actual native Compile receipt. The fixture retains it as the old
  // workflow's Repair transition, then records the result of an offline provider.
  private def _retain_legacy_repair(episode: RecoveryEpisode, session: String, work: String,
      provider: UnknownProvider, resultIndex: Int = 0): (InstanceRecord, Attempt.Retained) = {
    val current = episode.current(session)
    val candidate = current.history.find(_.causation.value == "ordered-candidate:candidate").get.revision.value
    val check = episode.retained(session, candidate.toString, "check-result-" + resultIndex).get
    val snapshot = check.payload.candidate
    val path = "value.txt"
    var observed = Option.empty[(InstanceRecord, Attempt.Retained)]
    episode.prepare { call =>
      given ExecutionContext = call.executionContext
      for {
        catalog <- GoalPhaseRuntimeCatalog.loadC()
        storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
          SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
        adapter <- storage.bindMechanicalC(Native.advanceOperation, Validation.codec)
        payload = check.payload.copy(outcome = Some("repair-required"))
        reference = WorkflowMechanicalTransition.Reference(session + ":ordered-validation:" + candidate + ":validation", "1")
        saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(_configuration_, reference, check.record,
          check.record.revision, Native.history(check.record, "phase.Repair", "ordered-validation:validation"),
          TypedValue(Validation.codec.typeIdentity, payload)), ConsequenceT.pure[[X] =>> Program[UnitOfWorkOp, X], Unit](()))
        failure = saved.receipt.next
        git <- RepositorySyncManagedGitObservation.observeC(call.core)
        material = Repair.Material(snapshot.head, snapshot.tree, candidate, failure.revision.value, git.dirty,
          Vector(Repair.SourceFile(path, Files.readString(episode.root.resolve("repository").resolve(path)))),
          work, 65536, Some("full"), followupSlotsVersion = Some(7))
        binding = Attempt.Binding(session, failure.revision.value, Repair.kind, Repair.continuation(failure, Some(7)),
          snapshot.tree, material.asJson)
        attempt <- Attempt.startC(storage, Native.advanceOperation, _configuration_, call.core, failure, binding,
          Right(Attempt.Send(provider, WorkflowAiDispatch.GenericWork(WorkflowAiDispatch.Scope(Attempt.identity(binding),
            WorkflowAiThinkingPolicy.WorkKind.ProgramRepair, "Program repair", Some(binding.candidate), Vector.empty, Vector.empty,
            "GoalPhaseWorkResult"), binding.continuation, Repair.task(binding, "").schema, None, "standard-work", 86400000L, 0L, 65536,
            WorkflowAiDispatch.reviewMaximumBytes), "Offline historic proposal attempt")))
      } yield { observed = Some(failure -> attempt); () }
    }
    observed.get
  }

  "GoalPhase generator linkage recovery" should {
    "preserve the failed compile and review the same Step after an explicitly selected retry" in {
      Given("an isolated GoalPhase Session with a registered Compile and a source generator linkage failure")
      val root = freshRecoveryRoot("toolchain-retry")
      var stopped = Option.empty[InstanceRecord]
      var snapshot = ""
      withRecoveryEpisode(root, initialize = true) { episode =>
        val session = episode.start().sessionId
        episode.submitImplementation(episode.advance(session)).accepted shouldBe true
        val failure = episode.advance(session)
        failure.kind shouldBe "Wait"
        failure.work shouldBe None
        failure.message should include("before Scala compilation")
        val current = episode.current(session)
        current.currentProgression shouldBe Some(ProgressionReference("phase.Decision"))
        stopped = Some(current)
        snapshot = Files.readString(root.resolve("repository/value.txt"))
        _invocations(root) shouldBe 1
      }
      val failure = stopped.get
      val session = failure.identity.value
      val selection = session + "@" + failure.revision.value

      When("the launcher input is corrected but the reported failure revision has not been selected")
      Files.createFile(root.resolve("cozy-ready"))
      withRecoveryEpisode(root, additionalParameters = Map(Recovery.setting -> (session + "@0"))) { episode =>
        episode.advance(session).kind shouldBe "Wait"
        episode.current(session).history shouldBe failure.history
        _invocations(root) shouldBe 1
      }

      Then("selection alone records a continuation and ordinary Advance runs just one fresh Compile before review")
      withRecoveryEpisode(root, additionalParameters = Map(Recovery.setting -> selection)) { episode =>
        episode.advance(session).kind shouldBe "Wait"
        val directed = episode.current(session)
        directed.identity shouldBe failure.identity
        directed.history.take(failure.history.size) shouldBe failure.history
        directed.revision.value shouldBe (failure.revision.value + 1)
        _invocations(root) shouldBe 1
      }
      withRecoveryEpisode(root) { episode =>
        val review = episode.advance(session)
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        episode.advance(session).work.map(_.kind) shouldBe Some("ReviewStep")
        _invocations(root) shouldBe 2
        Files.readString(root.resolve("repository/value.txt")) shouldBe snapshot
      }
    }

    "continue a retained unknown legacy provider attempt without reissuing it or accepting a changed candidate" in {
      Given("a historical Repair with the actual failed Compile and one unconfirmed included proposal")
      val root = freshRecoveryRoot("toolchain-legacy")
      val provider = new UnknownProvider
      var failure = Option.empty[InstanceRecord]
      var history = Option.empty[InstanceRecord]
      val interrupt: String => Consequence[Unit] = point =>
        if (point == "goal-check-recorded:compile") Consequence.stateConflict("Use the historical transition for this fixture")
        else Consequence.unit
      withRecoveryEpisode(root, initialize = true, acknowledgement = Some(interrupt)) { episode =>
        val session = episode.start().sessionId
        val implementation = episode.advance(session)
        var work = ""
        episode.prepare(call => call.goalWorkC(InstanceIdentity(session)).flatMap(
          WorkflowWorkOrderJsonV1.encodeC(_, GoalPhaseNativeWork.inputCodec)).map(value => { work = value; () }))
        episode.submitImplementation(implementation).accepted shouldBe true
        episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)).isSuccess shouldBe false
        val (failed, attempt) = _retain_legacy_repair(episode, session, work, provider)
        attempt.outcome.map(_.reason) shouldBe Some("provider-result-unconfirmed")
        attempt.outcome.flatMap(_.result) shouldBe None
        failure = Some(failed)
        history = Some(attempt.record)
        provider.calls shouldBe 1
        _invocations(root) shouldBe 1
      }
      val previous = history.get
      val session = previous.identity.value
      val path = root.resolve("repository/value.txt")
      val original = Files.readString(path)
      val selection = Map(Recovery.setting -> (session + "@" + failure.get.revision.value))
      When("a retry is selected first with changed source bytes and then with the original staged files")
      Files.createFile(root.resolve("cozy-ready"))
      Files.writeString(path, original + "unexpected worktree bytes\n")
      withRecoveryEpisode(root, additionalParameters = selection) { episode =>
        episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)).isSuccess shouldBe false
        episode.current(session).history shouldBe previous.history
        _invocations(root) shouldBe 1
      }
      Files.writeString(path, original)
      var repairprogress = Option.empty[org.simplemodeling.textus.smworkflow.value.GoalPhaseRepairProgress]
      withRecoveryEpisode(root) { episode =>
        val waiting = episode.advance(session)
        waiting.message should include("before Scala compilation")
        repairprogress = waiting.repairProgress
        repairprogress should not be empty
        episode.current(session).history shouldBe previous.history
      }
      withRecoveryEpisode(root, additionalParameters = selection) { episode =>
        episode.advance(session).kind shouldBe "Wait"
        episode.current(session).history.take(previous.history.size) shouldBe previous.history
        _invocations(root) shouldBe 1
      }

      Then("the same Session runs Compile once more, retains the old outcome and proceeds to independent review")
      withRecoveryEpisode(root) { episode =>
        val review = episode.advance(session)
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        review.repairProgress shouldBe repairprogress
        val causes = episode.current(session).history.map(_.causation.value)
        causes.count(_.contains(":phase-repair:")) shouldBe 2
        causes.count(_ == "ordered-validation:validation") shouldBe 2
        episode.current(session).history.take(previous.history.size) shouldBe previous.history
        provider.calls shouldBe 1
        _invocations(root) shouldBe 2
        Files.readString(path) shouldBe original
      }
    }

    "distinguish the generator failure from ordinary Scala errors and a generic Cozy failure" in {
      Given("the documented recovery line and outputs from different failure modes")
      val hint = "[sbt-cozy] recovery: publish-or-select-the-exact-project-owned-Cozy-generator-coordinate"
      val delegate = "[sbt-cozy] cozy delegate failed (1)"
      When("GoalPhase recognizes the captured generator failure")
      val linkage = Recovery.generatorLinkageFailure(hint, delegate + "\njava.lang.NoSuchMethodError: generator")
      Then("the typed failure classification requires both the Cozy context and an observed linkage symptom")
      linkage shouldBe true
      Recovery.generatorLinkageFailure(hint, delegate + "\n[error] model syntax error") shouldBe false
      Recovery.generatorLinkageFailure("", "java.lang.NoClassDefFoundError: application.Type") shouldBe false
      val mixed = hint + "\n" + delegate + "\njava.lang.NoSuchMethodError: generator\n" +
        "[error] /work/src/main/scala/A.scala:2:7: not found: value missing\n"
      val bytes = mixed.getBytes(UTF_8).toVector
      val check = Validation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1),
        ProcessExecutionCapture(bytes, bytes.size.toLong, false), ProcessExecutionCapture(Vector.empty, 0L, false),
        Vector.empty, 1L, "fixture-toolchain-diagnostics")
      val receipt = RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(1), mixed, "",
        Some(WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
      val payload = Validation.Payload("1", "step-1",
        GoalPhaseOrderedProgression.Snapshot("b" * 40, "a" * 40), Vector(check), Vector(receipt), None)
      Validation.repairable(payload) shouldBe true
      Recovery.failed(payload) shouldBe false
    }

    "reconstruct a changed, explicitly expanded candidate after a missing task without dispatching provider work" in {
      Given("a staged Step with an actual passing Compile and SBT rejecting the configured Admission task")
      val root = freshRecoveryRoot("missing-build-task")
      Files.createFile(root.resolve("admission-case"))
      Files.createFile(root.resolve("cozy-ready"))
      val provider = new UnknownProvider
      var failed = Option.empty[InstanceRecord]
      var previous = Option.empty[InstanceRecord]
      var initialplan = Option.empty[GoalPhaseOrderedProgression.Plan]
      val interrupt: String => Consequence[Unit] = point =>
        if (point == "goal-check-recorded:compile-second") Consequence.stateConflict("Replay historical approval for the fixture")
        else Consequence.unit
      withRecoveryEpisode(root, initialize = true, sequential = true, acknowledgement = Some(interrupt)) { episode =>
        val session = episode.start().sessionId
        initialplan = Some(_recovery_plan)
        val implementation = episode.advance(session)
        var work = ""
        episode.prepare(call => call.goalWorkC(InstanceIdentity(session)).flatMap(
          WorkflowWorkOrderJsonV1.encodeC(_, GoalPhaseNativeWork.inputCodec)).map(value => { work = value; () }))
        episode.submitImplementation(implementation).accepted shouldBe true
        episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)).isSuccess shouldBe false
        val current = episode.current(session)
        val source = current.history.find(_.causation.value == "ordered-candidate:candidate").get.revision.value.toString
        val checks = episode.retained(session, source, "check-result-1").get.payload
        checks.receipts.size shouldBe 2
        Validation.successful(checks.receipts.dropRight(1), checks.selected) shouldBe true
        Recovery.failure(checks) shouldBe Some(Recovery.Failure.MissingBuildTask)
        val (failure, attempt) = _retain_legacy_repair(episode, session, work, provider, 1)
        failed = Some(failure)
        previous = Some(attempt.record)
      }

      When("the participant selects validation recovery and reconstructs the newly authorized source inventory")
      val failure = failed.get
      val session = failure.identity.value
      var repairprogress = Option.empty[Public.GoalPhaseRepairProgress]
      withRecoveryEpisode(root, sequential = true) { episode =>
        repairprogress = episode.advance(session).repairProgress
        repairprogress should not be empty
      }
      withRecoveryEpisode(root, sequential = true, additionalParameters = Map(Recovery.setting -> (session + "@" + failure.revision.value))) { episode =>
        episode.advance(session).kind shouldBe "Wait"
        _invocations(root) shouldBe 1
      }
      Then("reconstruction reads the selected Phase and checklist outside the candidate scope")
      val expanded = _expanded_plan(initialplan.get)
      val proposal = GoalPhasePlanRevision.Proposal("spec-toolchain-inventory", "1", "Select the missing build setting", expanded)
      val input = Public.GoalPhaseDevelopmentReconstructionInput(session, _phase_selection, _checklist_selection,
        GoalPhaseNativeMetadata.record(proposal.asJson), "Select the file necessary to restore the existing required build check")
      Files.createFile(root.resolve("expanded-scope"))
      val checklist = root.resolve("repository").resolve(_checklist_selection)
      val text = Files.readString(checklist)
      withRecoveryEpisode(root, sequential = true) { episode =>
        val before = episode.current(session).history
        val unrelated = proposal.copy(plan = expanded.copy(steps = expanded.steps.map(step =>
          step.copy(ownedPaths = step.ownedPaths :+ "unrelated.txt"))))
        val crossed = input.copy(phasePath = "value.txt", checklistPath = "project/build.properties",
          proposal = GoalPhaseNativeMetadata.record(unrelated.asJson))
        episode.call(GoalPhaseDevelopmentReconstruction.operation,
          List(Property("input", crossed.toRecord(), None))).isSuccess shouldBe false
        episode.current(session).history shouldBe before
        val reconstructed = episode.invoke[Public.GoalPhaseAdvanceResult](GoalPhaseDevelopmentReconstruction.operation,
          List(Property("input", input.toRecord(), None)))
        reconstructed.sessionId shouldBe session
        reconstructed.kind shouldBe "Wait"
        reconstructed.repairProgress shouldBe repairprogress
      }

      When("a new runtime call recollects the retained selection before applying the build fix")
      withRecoveryEpisode(root, sequential = true) { episode =>
        val selected = episode.current(session).history
        episode.invoke[Public.GoalPhaseAdvanceResult](GoalPhaseDevelopmentReconstruction.operation,
          List(Property("input", input.toRecord(), None))).kind shouldBe "Wait"
        episode.current(session).history shouldBe selected
        Files.writeString(root.resolve("repository/build-settings.sbt"), "addCommandAlias(\"testAdmission\", \"fixtureAdmission\")\n")
        val review = episode.advance(session)
        Then("Compile and Admission run on the new candidate and ordinary review is issued")
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        review.repairProgress shouldBe repairprogress
        val commandlines = Files.readString(root.resolve("sbt-command-lines.txt")).linesIterator.toVector
        commandlines.count(_ == "testAdmission") shouldBe 2
        provider.calls shouldBe 1
        val history = episode.current(session).history
        history.take(previous.get.history.size) shouldBe previous.get.history
        history.count(_.causation.value == GoalPhaseDevelopmentReconstruction.causation) shouldBe 1
        history.exists(_.causation.value.startsWith("ordered-document-progress-")) shouldBe false
        Files.readString(checklist) shouldBe text
        history.count(_.causation.value == "ordered-validation:validation") shouldBe 2
        // The changed Plan adopts its current design after capture, so that result is the validation source.
        val source = history.filter(_.causation.value == "ordered-phase-strategy:result").last.revision.value.toString
        val validation = episode.retained(session, source, "validation").get.payload
        validation.receipts.map(_.identity) shouldBe Vector("compile", "compile-second")
        Validation.successful(validation.receipts, validation.selected) shouldBe true
      }
    }
  }
}
