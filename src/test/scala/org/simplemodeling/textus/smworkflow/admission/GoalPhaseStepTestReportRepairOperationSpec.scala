package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.processexecution.{ProcessExecutionTermination, SbtExecutionOutcome, SbtOperation,
  SbtSuiteNameConfirmation, SbtTestSelectionFailure}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.Property
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.GivenWhenThen
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.preparation.NativeHumanDecisionPreparation
import org.simplemodeling.textus.smworkflow.runtime.RepositoryGitRuntimePrograms as Programs
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseStepTestReportRepair as A
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeValidation as N
import GoalPhaseNativeRun as F
import GoalPhaseOrderedHumanDecision as H
import SplitPhaseExplicitPartitionFixture.take

/** Real isolated managed host/SQLite and native typed process capture. The
  * executable supplies report fixtures without running actual tests.
  * @since   Oct. 27, 2026
  *  version Nov. 19, 2026
  * @version Dec. 30, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseStepTestReportRepairOperationSpec extends AnyWordSpec with GoalPhaseValidationRecoveryOperationFixture with GivenWhenThen {
  override protected def recoveryStrategyFixture = true
  private val _classes = Vector("fixture.OneSpec", "fixture.TwoSpec")
  private val _canceled_classes = _classes ++ Vector("fixture.ThreeSpec", "fixture.FourSpec", "fixture.FiveSpec",
    "fixture.ProtectedSpec")
  private var _repair_limit = 1
  private var _compile_prefix = false
  private val _focused_check = N.Check("focused", 1, WorkflowSbtValidation.Kind.TestOnly)
  private val _compile_check = N.Check("compile", 3, WorkflowSbtValidation.Kind.Compile)
  private def _step_checks: Vector[N.Check] =
    if (_compile_prefix) Vector(_compile_check, _focused_check) else Vector(_focused_check)
  override protected def _recovery_plan = O.Plan("step-report-operation", "2", "phase-2", "sm-workflow",
    Vector(O.Step("step-1", "Correct only the fixture report", Vector("value.txt"), Vector.empty, _step_checks.map(_.identity))),
    Vector("phase-test"), repairLimit = _repair_limit)
  override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = super.recoveryHost(root)
    original.copy(goal = original.goal.copy(stepValidation = N.Policy("step-report", 1, _step_checks),
      phaseValidation = N.Policy("phase-report", 1, Vector(N.Check("phase-test", 2, WorkflowSbtValidation.Kind.Test)))))
  }
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val repository = root.resolve("repository")
    // Shared setup stages these ordinary build inputs before its initial
    // commit; the inherited recovery setup also stages CompileConsumer.
    // Preparing them does not execute SBT: only the explicit report fixture
    // process below is selected by this fixture's native validation policy.
    if (!Files.exists(repository.resolve("build.sbt"))) TypedSbtHostPlanFixture.build(root, true)
    val file = repository.resolve("src/main/scala/CompileConsumer.scala")
    Files.createDirectories(file.getParent)
    if (!Files.exists(file)) Files.writeString(file, "object CompileConsumer // inert fixture setup\n")
    require(Vector(".gitignore", "build.sbt", "project/build.properties", "src/test/scala/ProductCheck.scala",
      "value.txt", "src/main/scala/CompileConsumer.scala").forall(path => Files.isRegularFile(repository.resolve(path))),
      "The report-restoration fixture must prepare every shared and inherited initial staging input")
  }
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val canceled = Files.exists(root.resolve("fixture-canceled-tests"))
    val classes = if (!canceled) _classes
      else if (Files.exists(root.resolve("fixture-approved-five-suites"))) _canceled_classes.dropRight(1)
      else _canceled_classes
    val executable = root.resolve(if (canceled) "canceled-report-fixture.sh" else "invalid-report-fixture.sh")
    if (!Files.exists(executable)) {
      val marker = "'" + root.resolve("report-processes.txt").toString.replace("'", "'\\''") + "'"
      val zeromode = "'" + root.resolve("fixture-zero-tests").toString.replace("'", "'\\''") + "'"
      val report = _classes.map(name => "[info] " + name.split('.').last + ":\n[info] Total number of tests run: 1\n" +
        "[info] Suites: completed 1, aborted 0\n[info] Tests: succeeded 1, failed 0, canceled 0, ignored 0, pending 0\n[info] All tests passed.\n").mkString
      val body = if (canceled) _canceled_report_script else "if [ -f " + zeromode + " ]; then\ncat <<'FIXTURE_ZERO_TESTS'\n" +
        GoalPhaseStepTestReportRepairFixture.zeroTestOutput + "FIXTURE_ZERO_TESTS\nelse\ncat <<'FIXTURE_INVALID_REPORT'\n" +
        report + "FIXTURE_INVALID_REPORT\nfi\nexit 0\n"
      Files.writeString(executable, "#!/bin/sh\nprintf 'fixture-process\\n' >> " + marker + "\n" + body)
      Files.setPosixFilePermissions(executable, PosixFilePermissions.fromString("rwx------"))
    }
    require(goal.candidatePaths == Vector("value.txt") && goal.closure.programs.map(_.step) == Vector("step-1"),
      "The report-restoration fixture owns exactly step-1 and value.txt")
    val git = TypedGitHostPlanFixture.plan(Programs.Target(root.resolve("repository"), "main", "origin", "main",
      root.resolve("upstream.git").toString), goalPaths = Vector("value.txt"),
      goalMessages = Vector("Goal Step step-1"), goalSelections = Vector(Vector("value.txt")))
    val focused = TypedSbtHostPlanFixture.plan(root, executable, Vector(_focused_check.ordinal), Some(git),
      operation = SbtOperation.TestOnly, testClasses = classes)
    if (_compile_prefix) _with_compile_registration(root, focused) else focused
  }

  private def _with_compile_registration(root: Path, focused: Json): Json = {
    val executable = root.resolve("compile-report-fixture.sh")
    if (!Files.exists(executable)) {
      val marker = "'" + root.resolve("compile-generations.txt").toString.replace("'", "'\\''") + "'"
      Files.writeString(executable, "#!/bin/sh\nfor arg in \"$@\"; do\n" +
        "if [ \"$arg\" = compile ]; then\nprintf '1\\n' >> " + marker + "\nexit 0\nfi\ndone\nexit 2\n")
      Files.setPosixFilePermissions(executable, PosixFilePermissions.fromString("rwx------"))
    }
    val timeout = if (Files.exists(root.resolve("fixture-changed-compile-registration"))) 179000L else 180000L
    val compile = TypedSbtHostPlanFixture.plan(root, executable, Vector(_compile_check.ordinal),
      executionTimeoutMillis = timeout, operation = SbtOperation.Compile)
    def _array_(plan: Json, field: String): Vector[Json] = plan.hcursor.get[Vector[Json]](field).toOption.get
    val programs = _array_(focused, "sbtPrograms") ++ _array_(compile, "sbtPrograms")
    val capabilities = (_array_(focused, "gitPrograms") ++ programs).map(_.hcursor.downField("capability").focus.get)
    focused.mapObject(_.add("sbtPrograms", Json.fromValues(programs))
      .add("workspaces", Json.fromValues(_array_(focused, "workspaces") ++ _array_(compile, "workspaces")))
      .add("workspaceGrants", Json.fromValues(_array_(focused, "workspaceGrants") ++ _array_(compile, "workspaceGrants")))
      .add("grants", Json.arr(Json.obj("componentId" -> Json.fromString(SmWorkflowComponent.componentId.name),
        "capabilities" -> Json.fromValues(capabilities)))))
  }

  private def _canceled_report_script: String = {
    def _report_(classes: Vector[String], canceled: Int): String = {
      val headers = classes.map(name => s"[info] ${name.split('.').last}:\n").mkString
      val detail = if (canceled == 0) "" else "[info] - guarded fixture case !!! CANCELED !!!\n"
      headers + detail + "[info] Run completed in 1 second.\n" +
        "[info] Total number of tests run: 69\n" +
        s"[info] Suites: completed ${classes.size}, aborted 0\n" +
        s"[info] Tests: succeeded 69, failed 0, canceled $canceled, ignored 0, pending 0\n" +
        "[info] All tests passed.\n"
    }
    val corrected = _canceled_classes.dropRight(1)
    // Match the issued command argument so a stale six-suite registration
    // cannot obtain the positive output for the five-suite correction.
    "for arg in \"$@\"; do\ncase \"$arg\" in\n" +
      s"'testOnly ${_canceled_classes.mkString(" ")}')\ncat <<'FIXTURE_CANCELED'\n" +
      _report_(_canceled_classes, 1) + "FIXTURE_CANCELED\nexit 0;;\n" +
      s"'testOnly ${corrected.mkString(" ")}')\ncat <<'FIXTURE_SUCCESS'\n" +
      _report_(corrected, 0) + "FIXTURE_SUCCESS\nexit 0;;\nesac\ndone\nexit 2\n"
  }
  private def _native(record: InstanceRecord): Json = io.circe.parser.parse(take(WorkflowInstanceRecordJsonV1.encodeC(record))).toOption.get
  private def _processes(root: Path): Int = Files.readString(root.resolve("report-processes.txt")).linesIterator.size

  private def _with_repair_limit(limit: Int, compileprefix: Boolean = false)(test: => Unit): Unit = {
    val previous = _repair_limit
    val previouscompile = _compile_prefix
    _repair_limit = limit
    _compile_prefix = compileprefix
    try test finally {
      _repair_limit = previous
      _compile_prefix = previouscompile
    }
  }

  private def _submit_report_repair(e: RecoveryEpisode, repair: V.GoalPhaseAdvanceResult, number: Int, update: Boolean = true): Unit = {
    if (update) Files.writeString(e.root.resolve("repository/value.txt"), s"fixture correction $number\n")
    val entries = repair.work.get.issues.toVector.flatMap(_.issues).map(issue =>
      V.GoalPhaseIssueDisposition(issue.identity, "UNRESOLVED", "The report problem persists in the fixture", None))
    val result = V.GoalPhaseWorkResult("completed", "Fixture repair submitted", Vector.empty, None, None,
      Option.when(entries.nonEmpty)(V.GoalPhaseIssueReport(entries, Vector.empty)), None, None, None, None, None,
      dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
    e.invoke[V.GoalPhaseWorkSubmissionResult](repair.submitOperation.get,
      fixture_goal_submission(e.prepare, repair, result, s"fixture-report-repair-$number")).accepted shouldBe true
  }

  private def _answer(e: RecoveryEpisode, question: V.GoalPhaseAdvanceResult): Unit = {
    var saved = Option.empty[WorkflowInteraction[H.Input, Nothing]]
    e.prepare(call => call.goalQuestionC(InstanceIdentity(question.sessionId)).map(value => { saved = Some(value); () }))
    val actual = saved.get
    val order = actual.current.asInstanceOf[WorkflowContinuation.Decision[H.Input]].request
    val reference = ContextReference("fixture-report-budget-human", order.expectedRevision.value)
    val answer = H.Answer("ContinueRepairs", "Open the existing fixture repair window")
    val result = ContinuationResult(actual.handle, order.runId, order.continuationId, order.expectedRevision,
      order.context.snapshot, TypedValue(H.answerCodec.typeIdentity, answer), reference,
      Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-human")))
    e.prepare(call => for {
      proof <- NativeHumanDecisionPreparation.goalC(question.human.get.humanDecisionContext.get,
        V.GoalPhaseOrderedDecisionAnswer(answer.choice, answer.rationale),
        V.WorkflowArtifactReference(reference.identity, reference.revision),
        V.WorkflowExecutionEvidence(Vector.empty, Some("fixture-human"), None, None),
        "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(1))
      _ <- call.createC("host_evidence", proof.recordIdentity, proof.record)
    } yield ())
    e.invoke[V.GoalPhaseOrderedDecisionSubmissionResult](question.submitOperation.get,
      take(NativeWorkflowOperationInputFixture.submissionC(result))).accepted shouldBe true
  }
  private def _required_c[A](value: Option[A], fact: String): Consequence[A] = value match {
    case Some(actual) => Consequence.success(actual)
    case None => Consequence.stateConflict("Report-restoration fixture is missing " + fact)
  }
  private def _source(e: RecoveryEpisode, identity: String, original: InstanceRecord): A.Source = {
    var result = Option.empty[A.Source]
    e.prepare(call => for {
      catalog <- GoalPhaseRuntimeCatalog.loadC()
      component <- _required_c(call.core.component, "the actual setup component")
      owner <- _required_c(component.subsystem, "the actual setup subsystem")
      storage <- WorkflowComponentStorage.bindC(ComponentCreate(owner, ComponentOrigin.Builtin),
        SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
      instances <- storage.bindInstancesC()(using call.executionContext)
      loaded <- instances.loadC(InstanceIdentity(identity))(using call.executionContext)
      current <- _required_c(loaded, "the current native instance " + identity)
      _ = _native(current) shouldBe _native(original)
      starts <- storage.bindMechanicalC(F.startOperation, F.codec)
      startreference = WorkflowMechanicalTransition.Reference(identity + ":ordered-start", "1")
      start <- starts.loadRetainedC(startreference)(using call.executionContext)
      started <- _required_c(start, "the retained start receipt " + startreference)
      candidatereader <- storage.bindMechanicalC(F.advanceOperation, GoalPhaseNativeCandidate.codec)
      inspection <- _required_c(current.history.findLast(_.causation.value == "ordered-candidate:inspection"),
        "the native ordered-candidate:inspection history entry")
      // Store._reference anchors all inspection/staging/candidate receipts to
      // the initial frontier, before its inspection entry. Later records also
      // remain in InspectCandidate and cannot identify that receipt namespace.
      frontier <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(inspection.revision.value - 1))
      _ = frontier.currentProgression shouldBe Some(ProgressionReference("phase.InspectCandidate"))
      candidatereference = WorkflowMechanicalTransition.Reference(identity + ":ordered-candidate:" + frontier.revision.value + ":candidate", "1")
      candidate <- candidatereader.loadRetainedC(candidatereference)(using call.executionContext)
      retainedcandidate <- _required_c(candidate, "the retained candidate receipt " + candidatereference)
      savedcandidate = GoalPhaseNativeCandidate.Saved(retainedcandidate.receipt.next, retainedcandidate.receipt.payload.value)
      _ = savedcandidate.payload.sourceRevision shouldBe frontier.revision.value.toString
      candidateprefix <- GoalPhaseNativeHistory.prefixC(current, savedcandidate.record.revision)
      _ = _native(candidateprefix) shouldBe _native(savedcandidate.record)
      reader <- storage.bindMechanicalC(F.advanceOperation, N.codec)
      validationreference = WorkflowMechanicalTransition.Reference(identity + ":ordered-validation:" +
        savedcandidate.record.revision.value + ":validation", "1")
      validation <- reader.loadRetainedC(validationreference)(using call.executionContext)
      retainedvalidation <- _required_c(validation, "the retained terminal validation receipt " + validationreference)
      _ = retainedvalidation.receipt.payload.value.sourceRevision shouldBe savedcandidate.record.revision.value.toString
      _ = _native(retainedvalidation.receipt.next) shouldBe _native(current)
      initial <- O.startC(_recovery_plan, started.receipt.payload.value.base, Some(GoalPhaseRuntimeRepairControl.version))
      semantic <- initial.next match {
        case value: O.Semantic => Consequence.success(value)
        case value => Consequence.stateConflict("Report-restoration fixture start has no semantic implementation: " + value)
      }
      implemented <- initial.acceptC(O.SemanticCompleted(semantic.key, "Fixture completed"))
      observedcandidate <- _required_c(savedcandidate.payload.candidate, "the actual observed candidate in " + candidatereference)
      inspected <- implemented.acceptC(O.CandidateObserved(observedcandidate))
      failed <- N.observedStateC(inspected, retainedvalidation.receipt.payload.value,
        validationreference.identity, savedcandidate.payload.changedPaths)
      selected <- A.selectC(current, failed, Some(savedcandidate), Some(N.Saved(retainedvalidation.receipt.next,
        retainedvalidation.receipt.payload.value)), recoveryHost(e.root).goal.stepValidation.checks)
      actual <- _required_c(selected, "eligibility from the exact retained candidate/validation/controller Decision")
      _ = result = Some(actual)
    } yield ())
    result.getOrElse(fail("Report-restoration fixture source callback produced no actual source"))
  }

  private def _retained_validation(e: RecoveryEpisode, decision: InstanceRecord): N.Payload = {
    var result = Option.empty[N.Payload]
    e.prepare(call => for {
      catalog <- GoalPhaseRuntimeCatalog.loadC()
      component <- _required_c(call.core.component, "the actual setup component")
      owner <- _required_c(component.subsystem, "the actual setup subsystem")
      storage <- WorkflowComponentStorage.bindC(ComponentCreate(owner, ComponentOrigin.Builtin),
        SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
      candidate <- _required_c(decision.history.findLast(_.causation.value == "ordered-candidate:candidate"),
        "the last admitted candidate history entry")
      reader <- storage.bindMechanicalC(F.advanceOperation, N.codec)
      reference = WorkflowMechanicalTransition.Reference(decision.identity.value + ":ordered-validation:" +
        candidate.revision.value + ":validation", "1")
      saved <- reader.loadRetainedC(reference)(using call.executionContext)
      retained <- _required_c(saved, "the exact retained validation receipt " + reference)
      _ = _native(retained.receipt.next) shouldBe _native(decision)
      _ = result = Some(retained.receipt.payload.value)
    } yield ())
    result.getOrElse(fail("Report-restoration fixture did not read the retained validation"))
  }

  "Ordinary managed Step report restoration" should {
    "reuse Compile only with the matching registration and issue independent ReviewStep after fresh five-suite success" in {
      _with_repair_limit(3, compileprefix = true) {
        Given("a pending Step candidate with Compile followed by a fixed six-suite TestOnly registration")
        val root = freshRecoveryRoot("step-report-fixed-canceled")
        Files.writeString(root.resolve("fixture-canceled-tests"), "use the canceled-report fixture\n")
        var source = Option.empty[(InstanceRecord, N.Payload)]
        val stop: String => Consequence[Unit] = point =>
          if (point == "goal-checks-admitted") Consequence.stateConflict("Fixture stops after retaining the canceled report")
          else Consequence.unit
        withRecoveryEpisode(root, initialize = true, acknowledgement = Some(stop)) { e =>
          val identity = e.start().sessionId
          val implementation = e.advance(identity)
          implementation.work.get.kind shouldBe "ImplementStep"
          implementation.repairProgress.get.ordinaryCount shouldBe 0
          Files.writeString(root.resolve("repository/value.txt"), "pending Step implementation\n")
          e.invoke[V.GoalPhaseWorkSubmissionResult](implementation.submitOperation.get,
            fixture_goal_implementation(e.prepare, implementation)).accepted shouldBe true

          When("the canceled report is retained and its caller loses the acknowledgement")
          val interrupted = e.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(identity))
          val decision = e.current(identity)
          val validation = _retained_validation(e, decision)

          Then("the original Decision retains the successful Compile and the complete typed nonpass for TestOnly")
          interrupted.toString should include("GoalPhase validation acknowledgement interrupted; retained intent is not replayed: goal-checks-admitted")
          decision.currentProgression shouldBe Some(ProgressionReference("phase.Decision"))
          validation.qualification shouldBe None
          validation.selected.map(_.identity) shouldBe Vector("compile", "focused")
          validation.selected.last.testOnlySuites shouldBe None
          val compile = validation.receipts.find(_.identity == "compile").get
          compile.sbt.get.outcome shouldBe WorkflowSbtValidation.Outcome.Succeeded
          compile.managedSbt.get.intent.registrationInputKey should not be empty
          val receipt = validation.receipts.find(_.identity == "focused").get
          receipt.sbt.get.outcome shouldBe WorkflowSbtValidation.Outcome.Unverified
          receipt.sbt.get.reason shouldBe Some("FailedTests")
          receipt.sbt.get.selection shouldBe None
          val completion = receipt.managedSbt.get
          completion.exitCode shouldBe Some(0)
          completion.stdoutComplete shouldBe true
          completion.stderrComplete shouldBe true
          e.prepare(call => for {
            retained <- WorkflowManagedProcessExecution.readSbtCompletionC(call.core, completion.intent)
            observed <- _required_c(retained, "the retained typed canceled completion")
          } yield {
            observed.evidence.outcome shouldBe SbtExecutionOutcome.TestValidationFailed(SbtTestSelectionFailure.FailedTests)
            val report = observed.evidence.testObservation.get
            report.captureComplete shouldBe true
            report.suiteNames shouldBe _canceled_classes.map(_.split('.').last)
            report.nameConfirmation shouldBe SbtSuiteNameConfirmation.Complete
            report.testsRun shouldBe Some(69L)
            report.completedSuites shouldBe Some(6L)
            report.succeeded shouldBe Some(69L)
            report.failed shouldBe Some(0L)
            report.canceled shouldBe Some(1L)
          })
          compileExecutions(root) shouldBe Vector(1L)
          _processes(root) shouldBe 1
          source = Some(decision -> validation)
        }

        val (decision, original) = source.get
        val identity = decision.identity.value
        var issued = Option.empty[V.GoalPhaseAdvanceResult]
        withRecoveryEpisode(root) { e =>
          When("the owner restarts and invokes ordinary Advance")
          val repair = e.advance(identity)

          Then("one RepairStep reserves one slot and reuses the original failure without a new process")
          withClue(repair.message) { repair.work.map(_.kind) shouldBe Some("RepairStep") }
          repair.repairProgress.get.automaticCount shouldBe 1
          repair.repairProgress.get.ordinaryCount shouldBe 1
          repair.repairProgress.get.effectiveLimit shouldBe Some(3)
          val context = repair.work.get.checkFailure.get
          context.stepTestReportRepair shouldBe Some(V.WorkflowArtifactReference(
            s"$identity:ordered-step-test-report-repair:${decision.revision.value}", "1"))
          context.validation.checks.last.sbt.get.reason shouldBe Some("FailedTests")
          val current = e.current(identity)
          current.history.count(_.causation.value == A.causation) shouldBe 1
          _native(take(GoalPhaseNativeHistory.prefixC(current, decision.revision))) shouldBe _native(decision)
          _retained_validation(e, decision) shouldBe original

          When("ordinary Advance collects the pending repair again")
          val repeated = e.advance(identity)

          Then("the reservation, retained history and process count stay the same")
          repeated.issuedWorkContext shouldBe repair.issuedWorkContext
          repeated.repairProgress shouldBe repair.repairProgress
          _native(e.current(identity)) shouldBe _native(current)
          compileExecutions(root) shouldBe Vector(1L)
          _processes(root) shouldBe 1
          issued = Some(repair)
        }

        Given("the fixture operator explicitly approves the five-suite fixed registration for the same check")
        Files.writeString(root.resolve("fixture-approved-five-suites"), "exclude only fixture.ProtectedSpec\n")
        val stopaftercarry: String => Consequence[Unit] = point =>
          if (point == "goal-checks-carried") Consequence.stateConflict("Fixture stops after carrying the successful Compile")
          else Consequence.unit
        withRecoveryEpisode(root, acknowledgement = Some(stopaftercarry)) { e =>
          When("ordinary Advance reopens with the corrected registration")
          val repair = e.advance(identity)

          Then("it returns the original pending repair without starting validation")
          repair.issuedWorkContext shouldBe issued.get.issuedWorkContext
          repair.repairProgress shouldBe issued.get.repairProgress
          compileExecutions(root) shouldBe Vector(1L)
          _processes(root) shouldBe 1

          When("the owner submits the unchanged pending source and loses acknowledgement after the Compile is carried")
          _submit_report_repair(e, repair, 1, update = false)
          val interrupted = e.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(identity))
          val current = e.current(identity)
          val seed = e.retained(identity, current.revision.value.toString, "reconstructed-validation").get.payload

          Then("only Compile has been carried and neither check has run again")
          interrupted.isSuccess shouldBe false
          current.causation.value should startWith (N.reconstructionReuseCause)
          current.causation.value should endWith (":report-repair")
          seed.receipts shouldBe original.receipts.filter(_.identity == "compile")
          compileExecutions(root) shouldBe Vector(1L)
          _processes(root) shouldBe 1
        }

        Given("the carried Compile registration now has a different execution timeout under the same program identity")
        val changed = root.resolve("fixture-changed-compile-registration")
        Files.writeString(changed, "change only Compile's registered timeout\n")
        withRecoveryEpisode(root) { e =>
          val current = e.current(identity)

          When("ordinary Advance tries to resume the carried validation under that registration")
          val refused = e.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(identity))

          Then("the carried Compile is refused before TestOnly or ReviewStep")
          refused.isSuccess shouldBe false
          refused.toString should include("Report repair has no applicable successful registration input for compile")
          _native(e.current(identity)) shouldBe _native(current)
          compileExecutions(root) shouldBe Vector(1L)
          _processes(root) shouldBe 1
        }

        Given("the fixture operator restores the Compile registration in the same task host")
        Files.delete(changed)
        withRecoveryEpisode(root) { e =>
          When("ordinary Advance reopens under the matching Compile registration and approved TestOnly selection")
          val review = e.advance(identity)
          val current = e.current(identity)
          val carried = current.history.findLast(entry => entry.causation.value.startsWith(N.reconstructionReuseCause) &&
            entry.causation.value.endsWith(":report-repair")).get
          val fresh = e.retained(identity, carried.revision.value.toString, "validation").get.payload

          Then("a fresh exact five-suite success on the same candidate issues independent ReviewStep")
          withClue(review.message) { review.work.map(_.kind) shouldBe Some("ReviewStep") }
          fresh.candidate shouldBe original.candidate
          fresh.selected shouldBe original.selected
          fresh.outcome shouldBe Some("passed")
          fresh.receipts.find(_.identity == "compile") shouldBe original.receipts.find(_.identity == "compile")
          val receipt = fresh.receipts.find(_.identity == "focused").get
          receipt.sbt.get.outcome shouldBe WorkflowSbtValidation.Outcome.Succeeded
          receipt.sbt.get.selection shouldBe Some(WorkflowSbtValidation.Selection(_canceled_classes.dropRight(1), 5, 69L))
          val prior = original.receipts.find(_.identity == "focused").get.managedSbt.get.intent
          val actual = receipt.managedSbt.get.intent
          actual.executionId should not be prior.executionId
          actual.target.workspace shouldBe prior.target.workspace
          actual.operation shouldBe prior.operation
          actual.ownerContext.check shouldBe prior.ownerContext.check
          Files.readString(root.resolve("repository/value.txt")) shouldBe "pending Step implementation\n"
          _retained_validation(e, decision) shouldBe original
          current.history.count(_.causation.value == A.causation) shouldBe 1
          compileExecutions(root) shouldBe Vector(1L)
          _processes(root) shouldBe 2

          When("ordinary Advance collects the pending independent ReviewStep again")
          val repeated = e.advance(identity)

          Then("the review remains pending with the same work reference and no new validation or repair")
          repeated.issuedWorkContext shouldBe review.issuedWorkContext
          repeated.repairProgress shouldBe review.repairProgress
          _native(e.current(identity)) shouldBe _native(current)
          compileExecutions(root) shouldBe Vector(1L)
          _processes(root) shouldBe 2
        }
      }
    }

    "issue the third repair from a reopened ordinary fixed ZeroTests Decision without another process or debit" in {
      Given("an isolated three-repair window with two real invalid reports and an ordinary fixed TestOnly program")
      _with_repair_limit(3) {
        val root = freshRecoveryRoot("step-report-fixed-zero")
        var source = Option.empty[(InstanceRecord, N.Payload)]
        var checks = 0
        val stopafterthird: String => Consequence[Unit] = point => {
          if (point == "goal-checks-admitted") checks += 1
          if (point == "goal-checks-admitted" && checks == 3)
            Consequence.stateConflict("Fixture stops after the fixed zero-test report is retained")
          else Consequence.unit
        }
        withRecoveryEpisode(root, initialize = true, acknowledgement = Some(stopafterthird)) { e =>
          val identity = e.start().sessionId
          val implementation = e.advance(identity)
          implementation.work.get.kind shouldBe "ImplementStep"
          Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
          e.invoke[V.GoalPhaseWorkSubmissionResult](implementation.submitOperation.get,
            fixture_goal_implementation(e.prepare, implementation)).accepted shouldBe true

          Vector(1, 2).foreach { number =>
            val repair = e.advance(identity)
            repair.work.get.kind shouldBe "RepairStep"
            repair.work.get.checkFailure.get.validation.checks.last.sbt.get.reason shouldBe Some("InvalidReport")
            repair.repairProgress.get.automaticCount shouldBe number
            repair.repairProgress.get.ordinaryCount shouldBe number
            _submit_report_repair(e, repair, number)
          }

          When("the third selected validation durably records an exited-zero ZeroTests report before acknowledgement")
          Files.writeString(root.resolve("fixture-zero-tests"), "emit complete zero counts\n")
          val interrupted = e.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(identity))
          interrupted.toString should include("GoalPhase validation acknowledgement interrupted; retained intent is not replayed: goal-checks-admitted")

          Then("the original Decision holds a complete managed result with the fixed selected check and no qualification")
          val decision = e.current(identity)
          decision.currentProgression shouldBe Some(ProgressionReference("phase.Decision"))
          val validation = _retained_validation(e, decision)
          validation.qualification shouldBe None
          validation.selected.map(_.identity) shouldBe Vector("focused")
          validation.selected.last.testOnlySuites shouldBe None
          val receipt = validation.receipts.last
          receipt.sbt.get.outcome shouldBe WorkflowSbtValidation.Outcome.Unverified
          receipt.sbt.get.reason shouldBe Some("ZeroTests")
          val completion = receipt.managedSbt.get
          completion.program shouldBe "sm-workflow-repository-validation-1"
          completion.intent.ownerContext.attempt shouldBe 0
          completion.exitCode shouldBe Some(0)
          completion.stdoutComplete shouldBe true
          completion.stderrComplete shouldBe true
          e.prepare(call => for {
            retained <- WorkflowManagedProcessExecution.readSbtCompletionC(call.core, completion.intent)
            observed <- _required_c(retained, "the actual typed fixed TestOnly completion")
          } yield {
            A.ordinaryZeroTestEvidenceValid(completion, observed) shouldBe true
            val terminal = observed.completion
            val evidence = observed.evidence
            val observation = evidence.testObservation.get
            val contradictions = Vector(
              "different program" -> observed.copy(completion = terminal.copy(provenance =
                terminal.provenance.copy(programIdentity = "fixture-other-program"))),
              "nonzero exit" -> observed.copy(completion = terminal.copy(termination = ProcessExecutionTermination.Exited(1))),
              "unconfirmed termination" -> observed.copy(completion = terminal.copy(
                termination = ProcessExecutionTermination.TerminationUnconfirmed)),
              "truncated stdout" -> observed.copy(completion = terminal.copy(stdout = terminal.stdout.copy(complete = false))),
              "different retained byte length" -> observed.copy(completion = terminal.copy(
                stderr = terminal.stderr.copy(retainedBytes = terminal.stderr.retainedBytes + 1))),
              "missing typed selection" -> observed.copy(evidence = evidence.copy(testSelection = None)),
              "missing typed observation" -> observed.copy(evidence = evidence.copy(testObservation = None)),
              "nonzero typed test count" -> observed.copy(evidence = evidence.copy(
                testObservation = Some(observation.copy(testsRun = Some(1L))))),
              "reported suite" -> observed.copy(evidence = evidence.copy(
                testObservation = Some(observation.copy(suiteNames = Vector("fixture.OneSpec"))))))
            contradictions.foreach { (label, alternative) =>
              withClue(label + ": ") { A.ordinaryZeroTestEvidenceValid(completion, alternative) shouldBe false }
            }
          })
          _processes(root) shouldBe 3
          source = Some(decision -> validation)
        }

        val (decision, validation) = source.get
        val identity = decision.identity.value
        withRecoveryEpisode(root) { e =>
          When("the reopened owner invokes ordinary Advance on that retained Decision")
          val repair = e.advance(identity)

          Then("one ordinary repair consumes the third allowance and preserves the exact failed candidate and receipt")
          withClue(repair.message) { repair.kind shouldBe "Request" }
          repair.work.get.kind shouldBe "RepairStep"
          repair.work.get.stepIdentity shouldBe Some("step-1")
          val failure = repair.work.get.checkFailure.get
          failure.stepTestReportRepair shouldBe Some(V.WorkflowArtifactReference(
            s"$identity:ordered-step-test-report-repair:${decision.revision.value}", "1"))
          failure.validation.candidate shouldBe V.GoalPhaseNativeSnapshot(validation.candidate.head, validation.candidate.tree)
          failure.validation.sourceRevision shouldBe validation.sourceRevision
          failure.validation.checks.last.sbt.get.reason shouldBe Some("ZeroTests")
          repair.repairProgress.get.automaticCount shouldBe 3
          repair.repairProgress.get.ordinaryCount shouldBe 3
          repair.repairProgress.get.effectiveLimit shouldBe Some(3)
          val current = e.current(identity)
          _native(take(GoalPhaseNativeHistory.prefixC(current, decision.revision))) shouldBe _native(decision)
          _retained_validation(e, decision) shouldBe validation
          current.history.count(_.causation.value == A.causation) shouldBe 3
          _processes(root) shouldBe 3

          When("ordinary Advance is repeated before repair is submitted")
          val repeated = e.advance(identity)

          Then("it returns the same reservation without another execution or debit")
          repeated.issuedWorkContext shouldBe repair.issuedWorkContext
          repeated.repairProgress shouldBe repair.repairProgress
          _native(e.current(identity)) shouldBe _native(current)
          _processes(root) shouldBe 3
        }

        withRecoveryEpisode(root) { e =>
          Given("the third repair remains pending at the effective limit after another restart")
          val repair = e.advance(identity)
          repair.work.get.kind shouldBe "RepairStep"
          repair.repairProgress.get.ordinaryCount shouldBe 3
          _processes(root) shouldBe 3

          When("the genuine third repair is submitted and a new candidate also produces a fixed ZeroTests report")
          _submit_report_repair(e, repair, 3)
          val question = e.advance(identity)

          Then("the existing budget route asks for Human direction without an additional repair or execution")
          withClue(question.message) { question.kind shouldBe "Human" }
          question.human.get.choices shouldBe Vector("ContinueRepairs", "Defer", "Cancel")
          question.repairProgress.get.automaticCount shouldBe 3
          question.repairProgress.get.ordinaryCount shouldBe 3
          val current = e.current(identity)
          current.history.count(_.causation.value == A.causation) shouldBe 3
          current.history.count(_.causation.value == A.budgetCausation) shouldBe 1
          e.advance(identity).human shouldBe question.human
          _native(e.current(identity)) shouldBe _native(current)
          _processes(root) shouldBe 4
        }
      }
    }

    "issue the retained budget question once and resume the same Step without replaying its failed report" in {
      Given("a positive one-batch window and an exited-zero report that cannot verify the selected tests")
      val root = freshRecoveryRoot("step-report")
      var identity = ""
      var failed = Option.empty[InstanceRecord]
      var checks = 0
      val stopAfterSecondReport: String => Consequence[Unit] = point => {
        if (point == "goal-checks-admitted") checks += 1
        if (point == "goal-checks-admitted" && checks == 2)
          Consequence.stateConflict("Fixture stops after the exhausted report was recorded")
        else Consequence.unit
      }
      withRecoveryEpisode(root, initialize = true, acknowledgement = Some(stopAfterSecondReport)) { e =>
        identity = e.start().sessionId
        val implementation = e.advance(identity)
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        e.invoke[V.GoalPhaseWorkSubmissionResult](implementation.submitOperation.get,
          fixture_goal_implementation(e.prepare, implementation)).accepted shouldBe true
        val repair = e.advance(identity)
        repair.work.get.kind shouldBe "RepairStep"
        Files.writeString(root.resolve("repository/value.txt"), "fixture still has an invalid report\n")
        val entries = repair.work.get.issues.toVector.flatMap(_.issues).map(issue =>
          V.GoalPhaseIssueDisposition(issue.identity, "UNRESOLVED", "The report problem persists in the fixture", None))
        val result = V.GoalPhaseWorkResult("completed", "Fixture repair submitted", Vector.empty, None, None,
          Option.when(entries.nonEmpty)(V.GoalPhaseIssueReport(entries, Vector.empty)), None, None, None, None, None,
          dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        e.invoke[V.GoalPhaseWorkSubmissionResult](repair.submitOperation.get,
          fixture_goal_submission(e.prepare, repair, result, "fixture-report-first-repair"))
          .accepted shouldBe true
        e.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(identity)).isSuccess shouldBe false
        failed = Some(e.current(identity))
        failed.get.currentProgression shouldBe Some(ProgressionReference("phase.Decision"))
        _processes(root) shouldBe 2
      }
      withRecoveryEpisode(root) { e =>
        When("ordinary Advance reads the already saved exhausted Decision")
        val question = e.advance(identity)
        withClue(question.message) { question.kind shouldBe "Human" }
        question.human.get.choices shouldBe Vector("ContinueRepairs", "Defer", "Cancel")
        question.repairProgress.get.automaticCount shouldBe 1
        question.repairProgress.get.ordinaryCount shouldBe 1
        val pending = e.current(identity)
        pending.history.count(_.causation.value == A.budgetCausation) shouldBe 1
        e.advance(identity) shouldBe question
        _native(e.current(identity)) shouldBe _native(pending)
        Then("actual fixture Human submission admits one ordinary same-Step repair and no additional process")
        _answer(e, question)
        val repair = e.advance(identity)
        repair.work.get.kind shouldBe "RepairStep"
        repair.work.get.stepIdentity shouldBe Some("step-1")
        repair.work.get.checkFailure.get.validation.checks.last.sbt.get.reason shouldBe Some("InvalidReport")
        repair.work.get.checkFailure.get.stepTestReportRepair should not be empty
        repair.repairProgress.get.automaticCount shouldBe 1
        repair.repairProgress.get.ordinaryCount shouldBe 1
        _processes(root) shouldBe 2
        val current = e.current(identity)
        _native(take(GoalPhaseNativeHistory.prefixC(current, failed.get.revision))) shouldBe _native(failed.get)
        current.history.count(_.causation.value == A.causation) shouldBe 1
        current.history.count(_.causation.value == A.budgetCausation) shouldBe 1
        e.advance(identity) shouldBe repair
        _native(e.current(identity)) shouldBe _native(current)
        _processes(root) shouldBe 2
      }
    }

    "leave failed preparation unchanged, reopen the retained Decision and issue one counted repair without replaying the process" in {
      Given("an actual isolated managed Session with an explicitly invalid fixture report and no successful test claim")
      val root = freshRecoveryRoot("step-report")
      var identity = ""
      var source = Option.empty[A.Source]
      var issued = Option.empty[V.GoalPhaseAdvanceResult]
      var preserved = Option.empty[Json]
      var interruptions = Vector.empty[(String, Consequence[Unit])]
      val stop: String => Consequence[Unit] = point =>
        if (point == "goal-checks-admitted") {
          val failure = Consequence.stateConflict[Unit]("Fixture interruption after durable failed validation")
          interruptions = interruptions :+ (point -> failure)
          failure
        } else Consequence.unit
      withRecoveryEpisode(root, initialize = true, acknowledgement = Some(stop)) { e =>
        identity = e.start().sessionId
        val implementation = e.advance(identity)
        implementation.work.get.kind shouldBe "ImplementStep"
        Files.writeString(root.resolve("repository/value.txt"), "selected semantic change\n")
        e.invoke[V.GoalPhaseWorkSubmissionResult](implementation.submitOperation.get,
          fixture_goal_implementation(e.prepare, implementation)).accepted shouldBe true
        When("native validation durably records the report and fixture acknowledgement interrupts response collection")
        val interrupted = e.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(identity))
        interrupted.isSuccess shouldBe false
        // acknowledgeC exposes the canonical stage wrapper, while the actual
        // callback result establishes the injected interruption's source.
        interrupted.toString should include("GoalPhase validation acknowledgement interrupted; retained intent is not replayed: goal-checks-admitted")
        interruptions.map(_._1) shouldBe Vector("goal-checks-admitted")
        interruptions.head._2.isSuccess shouldBe false
        interruptions.head._2.toString should include("Fixture interruption after durable failed validation")
        Then("the original failed validation and exact native candidate are retained")
        val decision = e.current(identity)
        decision.currentProgression shouldBe Some(ProgressionReference("phase.Decision"))
        _processes(root) shouldBe 1
        source = Some(_source(e, identity, decision))
        source.get.validation.payload.outcome shouldBe Some("failed")
        source.get.validation.payload.receipts.last.sbt.get.reason shouldBe Some("InvalidReport")
        // Reject failed program preparation before committing a disposition.
        // This is not a datastore commit/UNKNOWN fault-injection claim.
        e.prepare(call => for {
          catalog <- GoalPhaseRuntimeCatalog.loadC()
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
          adapter <- storage.bindMechanicalC(F.advanceOperation, A.codec)
          failed = adapter.executeC(WorkflowMechanicalTransition.Intent(_configuration_, source.get.reference,
            decision, decision.revision, F.history(decision, "phase.Repair", A.causation), TypedValue(A.codec.typeIdentity, A.payload(source.get))),
            ConsequenceT[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](
              cats.free.Free.pure(Consequence.stateConflict[Unit]("Fixture transaction preparation failed"))))(using call.executionContext)
          _ = failed.isSuccess shouldBe false
          _ = failed.toString should include("Fixture transaction preparation failed")
          retained <- adapter.loadRetainedC(source.get.reference)(using call.executionContext)
          _ = retained shouldBe None
        } yield ())
        _native(e.current(identity)) shouldBe _native(decision)
      }
      withRecoveryEpisode(root) { e =>
        // Corrected bytes may exist before the new repair is issued. They must
        // remain owned and cannot be certified as the old accepted candidate.
        Files.writeString(root.resolve("repository/value.txt"), "fixture corrected report preparation\n")
        When("a reopened native owner advances the original Decision")
        val repair = e.advance(identity)
        Then("one counted report repair is issued with its exact failure provenance and no second process")
        withClue(s"Actual restoration ${repair.kind}: ${repair.message}. ") { repair.kind shouldBe "Request" }
        repair.work.get.kind shouldBe "RepairStep"
        repair.work.get.stepIdentity shouldBe Some("step-1")
        repair.work.get.candidate shouldBe None
        repair.work.get.checksReceipt shouldBe None
        repair.work.get.review shouldBe None
        repair.completion shouldBe None
        repair.work.get.checkFailure.get.initialPhaseRepair shouldBe None
        repair.work.get.checkFailure.get.stepTestReportRepair shouldBe Some(V.WorkflowArtifactReference(source.get.reference.identity, "1"))
        repair.work.get.checkFailure.get.validation.outcome shouldBe Some("failed")
        repair.repairProgress.get.automaticCount shouldBe 1
        repair.repairProgress.get.ordinaryCount shouldBe 1
        _processes(root) shouldBe 1
        val current = e.current(identity)
        current.history.count(_.causation.value == A.causation) shouldBe 1
        _native(take(GoalPhaseNativeHistory.prefixC(current, source.get.from.revision))) shouldBe _native(source.get.from)
        e.advance(identity).issuedWorkContext shouldBe repair.issuedWorkContext
        _native(e.current(identity)) shouldBe _native(current)
        issued = Some(repair)
        preserved = Some(_native(current))
      }
      withRecoveryEpisode(root) { e =>
        When("a second reopen recollects the issued repair and a competing stale transition is attempted")
        e.advance(identity).issuedWorkContext shouldBe issued.get.issuedWorkContext
        Then("the original native reservation and failed observation remain exact")
        _native(e.current(identity)) shouldBe preserved.get
        e.prepare(call => for {
          catalog <- GoalPhaseRuntimeCatalog.loadC()
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
          adapter <- storage.bindMechanicalC(F.advanceOperation, A.codec)
          competing = WorkflowMechanicalTransition.Reference(source.get.reference.identity + ":competing", "1")
          attempted = adapter.executeC(WorkflowMechanicalTransition.Intent(_configuration_, competing,
            source.get.from, source.get.from.revision, F.history(source.get.from, "phase.Repair", A.causation),
            TypedValue(A.codec.typeIdentity, A.payload(source.get))),
            ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using call.executionContext)
          _ = attempted.isSuccess shouldBe false
          absent <- adapter.loadRetainedC(competing)(using call.executionContext)
          _ = absent shouldBe None
        } yield ())
        _native(e.current(identity)) shouldBe preserved.get
        _processes(root) shouldBe 1
        source.get.validation.payload.receipts.last.sbt.get.outcome shouldBe WorkflowSbtValidation.Outcome.Unverified
      }
    }
  }
}
