package org.simplemodeling.textus.smworkflow.admission

import java.nio.file.{Files, Path}
import io.circe.Json
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.preparation.{NativeAuthorityPreparation, NativeHumanDecisionPreparation, NativeRemainingPlanPreparation, NativeReviewPreparation}
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseOrderedProgression as O
import GoalPhaseNativeWork as S
import GoalPhaseOrderedHumanDecision as H
import GoalPhasePlanRevision as R
import SplitPhaseExplicitPartitionFixture.take

/** Managed SQL, normal Operations and real Git/SBT own the isolated episode.
  * Human direction and semantic responses are specification-owned inputs.
  * @since   Oct. 20, 2026
  *  version Oct. 28, 2026
  *  version Nov. 28, 2026
  * @version Dec. 27, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseRemainingPlanOperationSpec extends AnyWordSpec with GivenWhenThen
    with StandardGoalPhaseHostFixture {
  "Remaining Plan adoption through normal Operations" should {
    "project only the literal path registered for the actual current Step and Plan revisions" in {
      Given("a host registration bound to one Session, Step and exact inventory append")
      val step = _plan.steps.head
      val path = "display-provider.scala"
      val proposed = _plan.copy(revision = "2", steps = _plan.steps.updated(0,
        step.copy(ownedPaths = step.ownedPaths :+ path)))
      val registration = GoalPhaseRemainingPlanAdoption.InventoryRegistration(
        "session", step.identity, _plan.revision, proposed.revision, path)

      When("the host selects candidates for the matching and crossed proposals")
      val selected = registration.selectC("session", step.identity, _plan, proposed)
      val crossed = Vector(
        registration.copy(sessionId = "other"),
        registration.copy(stepIdentity = "other"),
        registration.copy(currentRevision = "0"),
        registration.copy(proposedRevision = "3")
      ).map(_.selectC("session", step.identity, _plan, proposed))
      val broader = proposed.copy(steps = proposed.steps.updated(0,
        proposed.steps.head.copy(ownedPaths = proposed.steps.head.ownedPaths :+ "other.scala")))

      Then("only the matching path is selected and a broader append is refused")
      take(selected) shouldBe Vector(path)
      crossed.map(take(_)) shouldBe Vector.fill(crossed.size)(Vector.empty)
      registration.selectC("session", step.identity, _plan, broader).isSuccess shouldBe false
    }
    "carry retained original-purpose inventory authority through ABI selection and one ordinary commit" in {
      new GoalPhaseNativeFindingRecordingSpec().qualifyRetainedInventoryAuthority(this)
    }
    "keep selected documents outside the candidate scope read-only after an inventory adoption" in {
      new GoalPhaseNativeFindingRecordingSpec().qualifyReadOnlyDocumentInventoryAdoption(this)
    }
    "retain an accepted Step and the old unanswered Human while adopting only remaining work and reopening the same Session" in {
      new GoalPhaseNativeFindingRecordingSpec().qualifyRemainingPlanAdoption(this)
    }
    "retain the actual blocker review and unanswered Human while adopting one new condition and reopening at RepairStep" in {
      new GoalPhaseNativeFindingRecordingSpec().qualifyReviewRepairAdoption(this)
    }
    "replay historical closure ordinals after the standard runtime inserts a Step" in {
      Given("a standard native Session that accepted two Steps and issued its third Implementation")
      val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/structural-replan")
        .toAbsolutePath), "episode-").toRealPath()
      val repository = root.resolve("repository")
      _episode(root, initialize = true) { episode =>
        val session = episode.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
        episode.advance(session)
        _paths.take(2).zipWithIndex.foreach { (path, index) =>
          Files.writeString(repository.resolve(path), "Accepted Step " + (index + 1) + "\n")
          episode.submit(episode.work(session))
          val review = episode.advance(session)
          episode.submit(episode.work(session), "accept", displayed = Some(review))
          episode.authority(session, episode.advance(session))
          episode.advance(session)
        }
        val work = episode.work(session)
        val original = _business(work)
        val before = episode.current(session)
        original.completed.size shouldBe 2
        original.stepIdentity shouldBe Some("step-3")
        val model = O.Step("model", "Qualify the generated model", _plan.steps.head.ownedPaths, Vector("step-1"), Vector("test"))
        val storage = O.Step("storage", "Qualify the revised storage", _plan.steps(1).ownedPaths, Vector("step-2"), Vector("test"))
        val revised = _plan.copy(revision = "structural-2", steps = Vector(_plan.steps.head, model,
          _plan.steps(1).copy(dependencies = Vector("model")), storage, _plan.steps.last.copy(dependencies = Vector("storage"))))
        val proposal = R.Proposal("spec-structural", "1", "SPECIFICATION-OWNED revised execution order", revised)
        val pending = ContextReference(_request(work).continuationId.value, before.revision.value.toString)
        val ended = GoalPhaseStructuralReplan.EndedWork(pending, "spec-ended-editor",
          ContextReference("spec-terminal-editor-observation", "1"), "interrupted", "retained-worktree-only")
        val phase = "structural-phase.md"
        val checklist = "structural-checklist.md"
        Files.writeString(repository.resolve("intervening.txt"), "Intervening producer change\n")
        take(_run_setup_command_(Vector("-C", repository.toString, "add", "intervening.txt")))
        take(_run_setup_command_(Vector("-C", repository.toString, "-c", "user.name=Fixture",
          "-c", "user.email=fixture@example.invalid", "commit", "-m", "Intervening documentation")))
        Files.writeString(repository.resolve(phase), "# Revised Phase\n")
        Files.writeString(repository.resolve(checklist), "# Revised checklist\n")
        Files.writeString(repository.resolve(_paths.last), "Retained staged version\n")
        take(_run_setup_command_(Vector("-C", repository.toString, "add", _paths.last)))
        Files.writeString(repository.resolve(_paths.last), "Retained editor version\n")
        val index = Files.readAllBytes(repository.resolve(".git/index")).toVector

        When("the participant describes and independently adopts the revision against the ended WorkOrder")
        val raw = GoalPhaseStructuralReplan.Proposal(GoalPhaseStructuralReplan.schemaVersion, phase, checklist, proposal, ended)
        def _describe_(value: GoalPhaseStructuralReplan.Proposal) = episode.call(GoalPhaseRemainingPlanAdoption.describeOperation,
          List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session,
            GoalPhaseNativeMetadata.record(value.asJson)).toRecord(), None)))
        _describe_(raw.copy(endedWork = ended.copy(effect = "UNKNOWN"))).isSuccess shouldBe false
        val description = read_value[V.GoalPhaseRemainingPlanDescriptionResult](take(_describe_(raw)))
        val target = take(GoalPhaseStructuralReplan.inputTargetC(description.target))
        val input = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target, GoalPhaseNativeMetadata.record(raw.asJson),
          "SPECIFICATION-OWNED selection of the new order and ended editor observation", V.WorkflowArtifactReference("spec-structural", "1"))
        val properties = List(Property("input", input.toRecord(), None))
        episode.call(GoalPhaseRemainingPlanAdoption.adoptionOperation, properties).isSuccess shouldBe false
        episode.remaining(description, input, Vector(V.WorkflowArtifactReference(
          ended.terminalObservation.identity, ended.terminalObservation.revision)))
        episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation, properties).outcome shouldBe "adopted"
        episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation, properties).outcome shouldBe "already-adopted"

        Then("the old acceptance and index remain intact")
        target.completed shouldBe original.completed
        target.selection.firstStep shouldBe "model"
        target.selection.reused shouldBe original.completed.take(1)
        target.selection.requalify shouldBe original.completed.drop(1)
        target.history.get.changedPaths shouldBe Vector("intervening.txt")
        episode.current(session).history.take(before.history.size) shouldBe before.history
        Files.readAllBytes(repository.resolve(".git/index")).toVector shouldBe index
        Files.readString(repository.resolve(_paths.last)) shouldBe "Retained editor version\n"
        When("ordinary Advance replays the second Step's closure under its original ordinal")
        val next = episode.advance(session)
        val selected = _business(episode.work(session))
        Then("the same Session issues its first inserted Step without executing historical checks again")
        next.sessionId shouldBe session
        selected.stepIdentity shouldBe Some("model")
        selected.originalBase shouldBe original.originalBase
        selected.repairProgress shouldBe original.repairProgress
        _checks(root) shouldBe 2
      }
    }
  }
  "E4 CBD12-PLAN-HUMAN-409 public remaining Plan continuation" should afterWord(
    "in spec:goal-phase-remaining-plan-adoption, example:E4, rules:R17,R18,R19, phase:CBD12-PLAN-HUMAN-409") {
    "make public remaining Plan description and adoption reachable after CBD12-PLAN-HUMAN-409 question issuance" in {
      qualifyRemainingPurpose(this, remaining = true)
    }
  }

  private val _input = V.GoalPhaseStartInput("verification-cbd12-plan-human", "sm-workflow")
  private val _paths = Vector("step-1.txt", "step-2.txt", "step-3.txt")
  private val _plan = O.Plan("verification-cbd12-plan", "1", _input.phaseIdentity, _input.repositoryIdentity,
    _paths.zipWithIndex.map { (path, index) => O.Step("step-" + (index + 1), "Original purpose " + (index + 1),
      Vector(path), if (index == 0) Vector.empty else Vector("step-" + index), Vector("test")) },
    Vector("test"), repairLimit = 2)
  override protected def goal_selected_paths(goal: ThreeWorkflowRuntimeParameters.Goal): Vector[Vector[String]] =
    _plan.steps.map(_.ownedPaths)
  override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
    val configuration = super.process_plan(root, scenario, goal)
    if (!Files.exists(root.resolve("bounded-git-arguments"))) configuration
    else configuration.mapObject { obj =>
      val repositories = obj("gitRepositories").get.mapArray(_.map { repository =>
        if (!repository.hcursor.get[String]("identity").contains("sm-workflow-git")) repository
        else repository.mapObject(r => r.add("limits", r("limits").get.mapObject(
          _.add("argumentBytes", Json.fromInt(512)))))
      })
      obj.add("gitRepositories", repositories)
    }
  }
  override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
    val fresh = !Files.exists(root.resolve("repository/build.sbt"))
    super._prepare_sbt_build_(root, scenario)
    if (fresh && root.getFileName.toString.startsWith("failed-step-deferral-")) {
      val product = root.resolve("repository/src/test/scala/ProductCheck.scala")
      val checked = Files.readString(product).replace(
        "assert(java.nio.file.Files.readString",
        "assert(!java.nio.file.Files.exists(root.resolve(\"step-1.txt\")), \"selected Step failed\")\n" +
          "    assert(java.nio.file.Files.readString")
      Files.writeString(product, checked)
    }
  }
  private def _host(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = ThreeWorkflowNormalHostFixture.definition(root)
    original.copy(goal = original.goal.copy(input = _input, candidatePaths = _paths,
      closure = original.goal.closure.copy(programs = _plan.steps.zipWithIndex.map { (step, index) =>
        GoalPhaseNativeClosure.StepProgram(step.identity, index + 1)
      })))
  }
  private def _episode(root: Path, initialize: Boolean = false, plan: O.Plan = _plan)(task: Episode => Unit): Unit =
    _with_runtime_(root, "Goal", Some(_host(root)), GoalPhaseStrategyCallerFixture.parameters(root)) { (owner, component, actor, prepare) =>
      if (initialize) prepare(call => for {
        _ <- call.setupC(_setup_commands_(root, "Goal").size)
        selection = _goal_selection_(_input, "spec-cbd12-selection", "spec-cbd12-start")
        _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(_input),
          selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField -> take(ProfileSelectionJsonV1.encodeStorageC(selection))))
        _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
          take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId, selection.participantIdentity, plan)))))
      } yield ())
      task(new Episode(root, owner, component, actor, prepare))
    }
  private def _request[A](work: WorkflowInteraction[A, Nothing]): ContinuationRequest[A] =
    work.current.asInstanceOf[WorkflowContinuation.WorkOrder[A]].request
  private def _business[A](work: WorkflowInteraction[A, Nothing]): A = _request(work).input.get.value
  private def _checks(root: Path): Int = {
    val file = root.resolve("sbt-executions.txt")
    if (Files.exists(file)) Files.readString(file).linesIterator.size else 0
  }
  private final class Episode(root: Path, owner: Subsystem, component: Component, actor: ExecutionContext,
    prepare: (Setup => Consequence[Unit]) => Unit) {
    def call(operation: String, properties: List[Property]) = owner.executeOperationResponseInContext(
      Request.of(component = component.name, service = "GoalPhaseService", operation = operation, properties = properties), actor)
    def invoke[A: org.goldenport.convert.ValueReader](operation: String, properties: List[Property]): A = read_value[A](take(call(operation, properties)))
    def advance(id: String): V.GoalPhaseAdvanceResult = advance_with_test_strategy(root, () =>
      invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(id)))(call)
    def current(id: String): InstanceRecord = {
      var saved = Option.empty[InstanceRecord]
      prepare(call => call.goalCurrentC(InstanceIdentity(id)).map(value => { saved = Some(value); () }))
      saved.get
    }
    def work(id: String): WorkflowInteraction[S.Request, Nothing] = {
      var saved = Option.empty[WorkflowInteraction[S.Request, Nothing]]
      prepare(call => call.goalWorkC(InstanceIdentity(id)).map(value => { saved = Some(value); () }))
      saved.get
    }
    def question(id: String): WorkflowInteraction[H.Input, Nothing] = {
      var saved = Option.empty[WorkflowInteraction[H.Input, Nothing]]
      prepare(call => call.goalQuestionC(InstanceIdentity(id)).map(value => { saved = Some(value); () }))
      saved.get
    }
    def retained(id: String): WorkflowInteraction[H.Input, Nothing] = {
      var saved = Option.empty[WorkflowInteraction[H.Input, Nothing]]
      prepare(call => for {
        catalog <- GoalPhaseRuntimeCatalog.loadC()
        storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
          SmWorkflowComponent.componentId, _configuration_, Vector(catalog.definition), _collection_("instances"), _collection_("continuations"))
        reader <- storage.bindDecisionC(H.completionOperation, H.inputCodec)
        value <- reader.loadC(org.goldenport.cncf.workflow.ContinuationIdentity(id))(using call.executionContext)
      } yield { saved = value; () })
      saved.get
    }
    def submit(work: WorkflowInteraction[S.Request, Nothing], outcome: String = "completed",
      proposal: Option[R.Proposal] = None, displayed: Option[V.GoalPhaseAdvanceResult] = None,
      acceptance: Option[GoalPhaseAcceptanceBoundary.Report] = None): ContinuationResult[S.Result] = {
      val order = _request(work)
      val reference = ContextReference("spec-cbd12-" + _business(work).kind, order.expectedRevision.value)
      val value = S.Result(outcome, "SPECIFICATION-OWNED semantic response", Vector.empty, planRevision = proposal,
        acceptance = acceptance)
      val evidence = ExecutionEvidence(Vector(reference), Some(if (_business(work).kind.startsWith("Review")) "spec-reviewer" else "participant"))
      val result = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision, order.context.snapshot,
        TypedValue(S.resultCodec.typeIdentity, value), reference, Vector.empty, evidence)
      displayed.foreach(display => prepare(call => for {
        prepared <- NativeReviewPreparation.goalC(display.work.get.review.get.reviewContext.get,
          V.GoalPhaseWorkResult(outcome, value.summary, Vector.empty, None, None, None, None, None, None, None, None,
            dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
            .copy(acceptance = GoalPhaseAcceptanceBoundary.publicReport(acceptance)),
          V.WorkflowArtifactReference(reference.identity, reference.revision),
          V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(reference.identity, reference.revision)), evidence.workerIdentity, None, None),
          "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
        _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
      } yield ()))
      invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", take(NativeWorkflowOperationInputFixture.submissionC(result))).accepted shouldBe true
      result
    }
    def authority(id: String, displayed: V.GoalPhaseAdvanceResult): Unit = {
      val revision = current(id).revision.value.toString
      prepare(call => for {
      prepared <- NativeAuthorityPreparation.goalC(displayed.authorityContext.get,
        V.WorkflowArtifactReference("spec-cbd12-authority", revision), "participant",
        "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
      _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
      } yield ())
    }
    def human(displayed: V.GoalPhaseAdvanceResult, answer: ContinuationResult[H.Answer]): Unit = prepare(call => for {
      prepared <- NativeHumanDecisionPreparation.goalC(displayed.human.get.humanDecisionContext.get,
        V.GoalPhaseOrderedDecisionAnswer(answer.result.value.choice, answer.result.value.rationale),
        V.WorkflowArtifactReference(answer.resultReference.identity, answer.resultReference.revision),
        V.WorkflowExecutionEvidence(Vector.empty, answer.evidence.workerIdentity, None, None),
        "participant", "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
      _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
    } yield ())
    def exportRetainedReference(display: V.GoalPhaseAdvanceResult): Unit =
      prepare(call => for {
        context <- display.issuedWorkContext.map(Consequence.success)
          .getOrElse(Consequence.stateConflict("Installed qualification requires its issued work context"))
        reference <- WorkflowRetainedWork.confirmedC(context, call.core)
        text <- reference.toRecord().toJsonStringC
      } yield {
        Files.writeString(root.resolve("partial-work-reference.json"), text + "\n")
        ()
      })

    def remaining(description: V.GoalPhaseRemainingPlanDescriptionResult, input: V.GoalPhaseRemainingPlanAdoptionInput,
      observations: Vector[V.WorkflowArtifactReference] = Vector.empty): Unit =
      prepare(call => for {
        prepared <- NativeRemainingPlanPreparation.prepareC(description, input, input.reference,
          V.WorkflowExecutionEvidence(Vector(input.reference) ++ observations, Some("participant"), None, None), "participant",
          "normal-development-host", call.executionContext.clock.instant().minusSeconds(60))
        _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
      } yield ())
  }

  private[admission] def qualifyPartialWork(repair: Boolean, stall: Boolean = false): Unit = {
    val directory = Files.createDirectories(Path.of("target/sm-workflow/work/partial-step").toAbsolutePath)
    val root = Files.createTempDirectory(directory, if (repair) "failed-step-deferral-partial-" else "partial-").toRealPath()
    val repository = root.resolve("repository")
    val paths = Vector(_paths.head, "partial-second.txt", "partial-third.txt")
    val plan = _plan.copy(steps = _plan.steps.updated(0, _plan.steps.head.copy(ownedPaths = paths)))
    var session = ""
    var original = Option.empty[WorkflowInteraction[S.Request, Nothing]]
    var frontier = Option.empty[InstanceRecord]
    var submitted = List.empty[Property]
    def input(work: WorkflowInteraction[S.Request, Nothing], changed: Vector[String]): List[Property] = {
      val order = _request(work)
      val ref = ContextReference("spec-partial-return", order.expectedRevision.value)
      val payload = io.circe.Json.obj("outcome" -> "partial".asJson, "summary" -> "Retain unfinished work".asJson,
        "findings" -> Vector.empty[String].asJson, "partialProgress" ->
          GoalPhasePartialWork.Progress(Vector("Initial edit"), Vector("Finish behavior"), changed, "Safe handoff").asJson)
      List(Property("sessionId", session, None), Property("result", payload.noSpaces, None),
        Property("resultReference", V.WorkflowArtifactReference(ref.identity, ref.revision), None),
        Property("partialWorkReference", V.WorkflowArtifactReference(order.continuationId.value, order.expectedRevision.value), None),
        Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(
          V.WorkflowArtifactReference(ref.identity, ref.revision)), Some("participant"), None, None), None))
    }
    _episode(root, initialize = true, plan = plan) { episode =>
      session = episode.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
      episode.advance(session).kind shouldBe "Request"
      Files.writeString(repository.resolve(paths.head), "Initial implementation\n")
      if (repair) {
        episode.submit(episode.work(session))
        episode.advance(session).kind shouldBe "Request"
        _business(episode.work(session)).kind shouldBe "RepairStep"
      }
      original = Some(episode.work(session))
      paths.zipWithIndex.foreach { case (path, i) =>
        Files.writeString(repository.resolve(path), s"Partial work ${i + 1}\n")
      }
      val before = episode.current(session)
      episode.call("submitGoalPhaseWorkResult", input(original.get, Vector("unowned.txt"))).isSuccess shouldBe false
      episode.current(session).revision shouldBe before.revision
      submitted = input(original.get, paths)
      episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", submitted).accepted shouldBe true
      frontier = Some(episode.current(session))
      frontier.get.suspension shouldBe None
      frontier.get.currentProgression shouldBe before.currentProgression
      _checks(root) shouldBe (if (repair) 1 else 0)
    }
    _episode(root) { episode =>
      episode.call("submitGoalPhaseWorkResult", submitted).isSuccess shouldBe false
      episode.current(session).revision shouldBe frontier.get.revision
      val next = episode.advance(session)
      next.kind shouldBe "Request"
      next.sessionId shouldBe session
      val continued = episode.work(session)
      val before = _business(original.get)
      val after = _business(continued)
      after.partialResume.get.progress.changedPaths shouldBe paths
      next.work.get.partialResume.get.getRecord("progress").get.getString("reason") shouldBe Some("Safe handoff")
      _request(continued).continuationId should not be _request(original.get).continuationId
      after.generation shouldBe (before.generation + 1L)
      after.kind shouldBe before.kind
      after.stepIdentity shouldBe before.stepIdentity
      after.repairProgress shouldBe before.repairProgress
      after.selectedPlan shouldBe before.selectedPlan
      after.originalBase shouldBe before.originalBase
      after.checkFailure shouldBe before.checkFailure
      after.review shouldBe before.review
      episode.current(session).history.take(frontier.get.history.size) shouldBe frontier.get.history
      val issued = episode.current(session).revision
      episode.call("submitGoalPhaseWorkResult", submitted).isSuccess shouldBe false
      episode.current(session).revision shouldBe issued
      episode.advance(session).kind shouldBe "Request"
      episode.current(session).revision shouldBe issued
      paths.zipWithIndex.foreach { case (path, i) =>
        Files.readString(repository.resolve(path)) shouldBe s"Partial work ${i + 1}\n"
      }
      _checks(root) shouldBe (if (repair) 1 else 0)
      if (stall) {
        episode.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", input(continued, paths)).accepted shouldBe true
        val waiting = episode.current(session).revision
        for (_ <- 1 to 2) {
          val output = episode.advance(session)
          output.kind shouldBe "Wait"
          output.message should include ("without verified source progress")
          episode.current(session).revision shouldBe waiting
          _checks(root) shouldBe 0
        }
        Files.writeString(repository.resolve(paths.last), "Genuine additional scoped edit\n")
        val ready = episode.advance(session)
        ready.kind shouldBe "Request"
        val public = take(ready.toRecord().toJsonStringC)
        public should not include ("partialBaseline")
        public should not include ("\"baseline\"")
        episode.exportRetainedReference(ready)
        val recovered = episode.work(session)
        _business(recovered).partialResume.flatMap(_.baseline).isDefined shouldBe true
        _business(recovered).repairProgress shouldBe before.repairProgress
        val resumed = episode.current(session).revision
        episode.advance(session).kind shouldBe "Request"
        episode.current(session).revision shouldBe resumed
      } else if (!repair) {
        episode.submit(continued)
        episode.advance(session).kind shouldBe "Request"
        _business(episode.work(session)).kind shouldBe "ReviewStep"
        _checks(root) shouldBe 1
      }
    }
  }

  private[admission] def qualifyStepDeferral(boundedGitArguments: Boolean = false): Unit = {
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/step-deferral")
      .toAbsolutePath), "episode-").toRealPath()
    var session = ""
    var pending = Option.empty[InstanceRecord]
    var adoption = List.empty[Property]
    val argumentLimit = root.resolve("bounded-git-arguments")
    val successorPath = if (boundedGitArguments)
      Vector.fill(5)("retained-step-directory-" + ("a" * 115)).mkString("/") + "/step-2.txt"
    else _paths(1)
    val initialPlan = _plan.copy(steps = _plan.steps.updated(1, _plan.steps(1).copy(ownedPaths = Vector(successorPath))))
    val nextPlan = initialPlan.copy(revision = "step-deferral-2",
      steps = Vector(initialPlan.steps(1).copy(dependencies = Vector.empty), initialPlan.steps(2)))
    _episode(root, initialize = true, plan = initialPlan) { episode =>
      session = episode.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
      episode.advance(session)
      val original = _business(episode.work(session))
      val rationale = "SPECIFICATION-OWNED future scope proposal"
      val questionPlan = initialPlan.copy(revision = "question-2", steps = initialPlan.steps.map(step =>
        step.copy(purpose = step.purpose + " with the proposed refinement")))
      episode.submit(episode.work(session), "decision-needed", Some(R.Proposal("step-deferral-question", "1", rationale, questionPlan)))
      episode.advance(session).kind shouldBe "Human"
      pending = Some(episode.current(session))

      val scope = GoalPhaseStepDisposition.Scope(ContextReference(_plan.identity, _plan.revision), "step-1",
        Vector("step-purpose", "test"))
      val transfer = GoalPhaseStepDisposition.Transfer(scope, ContextReference("follow-up", "1"),
        "Move the first Step's unresolved work", Vector.empty, scope.conditions, Vector.empty, Vector.empty)
      val raw = GoalPhaseStepDeferral.Proposal(GoalPhaseStepDeferral.schemaVersion,
        R.Proposal("step-deferral", "1", "SPECIFICATION-OWNED scope transfer", nextPlan), None, None, Vector(transfer))
      val public = GoalPhaseNativeMetadata.record(raw.asJson)
      val description = episode.invoke[V.GoalPhaseRemainingPlanDescriptionResult](GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, public).toRecord(), None)))
      val input = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target, public,
        "SPECIFICATION-OWNED authorization of full deferral", V.WorkflowArtifactReference("spec-deferral-directive", "1"))
      adoption = List(Property("input", input.toRecord(), None))
      episode.call(GoalPhaseRemainingPlanAdoption.adoptionOperation, adoption).isSuccess shouldBe false
      episode.remaining(description, input)
      take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session))) shouldBe
        take(WorkflowInstanceRecordJsonV1.encodeC(pending.get))
      original.completed shouldBe Vector.empty
    }
    if (boundedGitArguments) {
      Files.createFile(argumentLimit)
      _episode(root) { episode =>
        val rejected = episode.call(GoalPhaseRemainingPlanAdoption.adoptionOperation, adoption)
        rejected.isSuccess shouldBe false
        rejected.toString should include ("Candidate Git selection needs check-selected-index")
        rejected.toString should include (successorPath)
        episode.current(session).revision shouldBe pending.get.revision
        _checks(root) shouldBe 0
      }
      Files.delete(argumentLimit)
    }
    _episode(root) { episode =>
      episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation, adoption)
        .outcome shouldBe "recorded-awaiting-continuation"
      episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation, adoption)
        .outcome shouldBe "already-recorded"
    }
    if (boundedGitArguments) {
      Files.createFile(argumentLimit)
      _episode(root) { episode =>
        val rejected = episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session))
        rejected.isSuccess shouldBe false
        rejected.toString should include ("Candidate Git selection needs check-selected-index")
        episode.current(session).revision shouldBe pending.get.revision
        _checks(root) shouldBe 0
      }
      Files.delete(argumentLimit)
    }
    _episode(root) { episode =>
      val activation = episode.advance(session)
      activation.sessionId shouldBe session
      activation.kind shouldBe "Wait"
      activation.message should include ("Step deferral activated")
      val adopted = episode.current(session)
      adopted.suspension shouldBe None
      adopted.history.dropRight(1) shouldBe pending.get.history
      _checks(root) shouldBe 0
    }
    _episode(root) { episode =>
      val output = episode.advance(session)
      output.sessionId shouldBe session
      val work = _business(episode.work(session))
      work.stepIdentity shouldBe Some("step-2")
      work.selectedPlan.copy(effectiveAcceptance = None) shouldBe nextPlan
      work.completed shouldBe Vector.empty
      _checks(root) shouldBe 0
    }
  }

  private[admission] def qualifyIssuedWorkDeferral(): Unit = {
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/step-deferral")
      .toAbsolutePath), "issued-work-").toRealPath()
    var session = ""
    var issued = Option.empty[WorkflowInteraction[S.Request, Nothing]]
    var pending = Option.empty[InstanceRecord]
    val scope = GoalPhaseStepDisposition.Scope(ContextReference(_plan.identity, _plan.revision), "step-1",
      Vector("step-purpose", "test"))
    val transfer = GoalPhaseStepDisposition.Transfer(scope, ContextReference("follow-up", "1"),
      "Move the first Step without adopting its WorkOrder result", Vector.empty, scope.conditions, Vector.empty, Vector.empty)
    val nextPlan = _plan.copy(revision = "deferral-work-2",
      steps = Vector(_plan.steps(1).copy(dependencies = Vector.empty), _plan.steps(2)))
    val proposal = GoalPhaseStepDeferral.Proposal(GoalPhaseStepDeferral.schemaVersion,
      R.Proposal("defer-issued-work", "1", "SPECIFICATION-OWNED scope transfer", nextPlan), None, None, Vector(transfer))

    def _adopt(episode: Episode, raw: GoalPhaseStepDeferral.Proposal, directive: String,
      observations: Vector[V.WorkflowArtifactReference]): String = {
      val public = GoalPhaseNativeMetadata.record(raw.asJson)
      val description = episode.invoke[V.GoalPhaseRemainingPlanDescriptionResult](GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, public).toRecord(), None)))
      val input = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target, public,
        "SPECIFICATION-OWNED direction for the exact selected scope", V.WorkflowArtifactReference(directive, "1"))
      episode.remaining(description, input, observations)
      episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation,
        List(Property("input", input.toRecord(), None))).outcome
    }

    _episode(root, initialize = true) { episode =>
      session = episode.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
      episode.advance(session)
      issued = Some(episode.work(session))
      pending = Some(episode.current(session))
      _adopt(episode, proposal, "spec-work-deferral", Vector.empty) shouldBe "recorded-awaiting-continuation"
      val held = episode.advance(session)
      held.kind shouldBe "Wait"
      held.message should include ("no confirmed writer termination or nonexecution")
      episode.current(session).revision shouldBe pending.get.revision
    }
    _episode(root) { episode =>
      val order = _request(issued.get)
      val work = ContextReference(order.continuationId.value, pending.get.revision.value.toString)
      val observation = ContextReference("fixture-workorder-never-launched", "1")
      val proof = GoalPhaseStepDeferral.WriterObservation(work, "fixture-editor", observation, "not-started")
      val crossed = GoalPhaseNativeMetadata.record(proposal.copy(writerObservation =
        Some(proof.copy(work = ContextReference("another-work", work.revision)))).asJson)
      episode.call(GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, crossed).toRecord(), None))).isSuccess shouldBe false
      _adopt(episode, proposal.copy(writerObservation = Some(proof)), "spec-writer-observation",
        Vector(V.WorkflowArtifactReference(observation.identity, observation.revision))) shouldBe "writer-observation-recorded"
      episode.current(session).revision shouldBe pending.get.revision
    }
    _episode(root) { episode =>
      episode.advance(session).message should include ("Step deferral activated")
      val current = episode.current(session)
      current.history.dropRight(1) shouldBe pending.get.history
      current.suspension shouldBe None
      val order = _request(issued.get)
      val lateReference = ContextReference("fixture-late-answer", "1")
      val late = ContinuationResult(issued.get.handle, order.runId, order.continuationId, order.expectedRevision,
        order.context.snapshot, TypedValue(S.resultCodec.typeIdentity, S.Result("completed", "Late draft", Vector.empty)),
        lateReference, Vector.empty, ExecutionEvidence(Vector(lateReference), Some("participant")))
      episode.call("submitGoalPhaseWorkResult", take(NativeWorkflowOperationInputFixture.submissionC(late))).isSuccess shouldBe false
      episode.current(session).history shouldBe current.history
      episode.advance(session).sessionId shouldBe session
      _business(episode.work(session)).stepIdentity shouldBe Some("step-2")
      _checks(root) shouldBe 0
    }
  }

  private[admission] def qualifyPhaseOnlyDeferral(failedFirstStep: Boolean = false): Unit = {
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/step-deferral")
      .toAbsolutePath), if (failedFirstStep) "failed-step-deferral-" else "phase-only-").toRealPath()
    var session = ""
    val nextPlan = _plan.copy(revision = "phase-only-2", steps = Vector.empty)
    val destination = ContextReference("follow-up", "2")
    val transfers = _plan.steps.map { step =>
      val scope = GoalPhaseStepDisposition.Scope(ContextReference(_plan.identity, _plan.revision),
        step.identity, Vector("step-purpose", "test"))
      GoalPhaseStepDisposition.Transfer(scope, destination, "Move the unstarted obligations",
        Vector.empty, scope.conditions, Vector.empty, Vector.empty)
    }
    _episode(root, initialize = true) { episode =>
      session = episode.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
      val writer = if (!failedFirstStep) None else {
        episode.advance(session)
        Files.writeString(root.resolve("repository").resolve(_paths.head), "Source of the fixture failure\n")
        episode.submit(episode.work(session))
        val failure = episode.advance(session)
        _checks(root) shouldBe 1
        if (failure.kind == "Request") {
          val work = _request(episode.work(session))
          work.input.get.value.kind shouldBe "RepairStep"
          val observation = ContextReference("fixture-repair-never-launched", "1")
          Some(GoalPhaseStepDeferral.WriterObservation(
            ContextReference(work.continuationId.value, work.expectedRevision.value.toString),
            "fixture-editor", observation, "not-started"))
        } else {
          failure.kind shouldBe "Human"
          None
        }
      }
      val proposal = GoalPhaseStepDeferral.Proposal(GoalPhaseStepDeferral.schemaVersion,
        R.Proposal("defer-all-steps", "1", "SPECIFICATION-OWNED scope transfer", nextPlan), None, None, transfers, writer)
      val retained = GoalPhaseNativeMetadata.record(proposal.copy(revision =
        proposal.revision.copy(plan = nextPlan.copy(steps = _plan.steps))).asJson)
      episode.call(GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, retained).toRecord(), None))).isSuccess shouldBe false
      val retainedCheck = GoalPhaseNativeMetadata.record(proposal.copy(
        revision = proposal.revision.copy(plan = nextPlan.copy(steps = _plan.steps.take(1))),
        transfers = transfers.updated(0, transfers.head.copy(deferred = Vector("test"), open = Vector("step-purpose")))).asJson)
      episode.call(GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, retainedCheck).toRecord(), None))).isSuccess shouldBe false
      val public = GoalPhaseNativeMetadata.record(proposal.asJson)
      val description = episode.invoke[V.GoalPhaseRemainingPlanDescriptionResult](GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, public).toRecord(), None)))
      val input = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target, public,
        "SPECIFICATION-OWNED authorization of the Phase-only plan", V.WorkflowArtifactReference("spec-phase-only", "1"))
      episode.remaining(description, input, writer.toVector.map(value =>
        V.WorkflowArtifactReference(value.observation.identity, value.observation.revision)))
      episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation,
        List(Property("input", input.toRecord(), None))).outcome shouldBe "recorded-awaiting-continuation"
      if (failedFirstStep) take(_run_setup_command_(Vector("-C", root.resolve("repository").toString,
        "restore", "--source=HEAD", "--staged", "--worktree", "--", _paths.head)))
      Files.writeString(root.resolve("repository").resolve(_paths.last), "Independent unselected draft\n")
      episode.advance(session).message should include ("Step deferral activated")
      _checks(root) shouldBe (if (failedFirstStep) 1 else 0)
    }
    _episode(root) { episode =>
      val reviewDisplay = episode.advance(session)
      reviewDisplay.sessionId shouldBe session
      val work = episode.work(session)
      val issued = _request(work)
      val review = issued.input.get.value
      review.kind shouldBe "ReviewPhase"
      review.selectedPlan.copy(effectiveAcceptance = None) shouldBe nextPlan
      review.completed shouldBe Vector.empty
      Files.readString(root.resolve("repository").resolve(_paths.last)) shouldBe "Independent unselected draft\n"
      _checks(root) shouldBe (if (failedFirstStep) 2 else 1)
      issued.context.summary should include ("follow-up@2")
      _plan.steps.foreach(step => issued.context.summary should include (step.identity + " (Deferred)"))
      if (failedFirstStep) {
        val state = review.issues.get
        val issue = state.issues.find(i => i.step == "step-1" && i.sourceIdentity.contains("test:test")).get
        issue.status shouldBe "DEFERRED"
        state.history.filter(_.issueIdentity == issue.identity).map(_.status) shouldBe Vector("OPEN", "DEFERRED")
        episode.submit(work, "accept", displayed = Some(reviewDisplay))
      }
    }
  }

  private[admission] def qualifyFutureStepDeferral(): Unit = {
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/step-deferral")
      .toAbsolutePath), "future-step-").toRealPath()
    _episode(root, initialize = true) { episode =>
      val session = episode.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
      episode.advance(session)
      Files.writeString(root.resolve("repository").resolve(_paths.head), "Already validated content\n")
      episode.submit(episode.work(session))
      val review = episode.advance(session)
      val issued = episode.work(session)
      _business(issued).kind shouldBe "ReviewStep"
      _checks(root) shouldBe 1
      val scope = GoalPhaseStepDisposition.Scope(ContextReference(_plan.identity, _plan.revision),
        _plan.steps(1).identity, Vector("step-purpose", "test"))
      val transfer = GoalPhaseStepDisposition.Transfer(scope, ContextReference("follow-up", "3"),
        "Move one future Step", Vector.empty, scope.conditions, Vector.empty, Vector.empty)
      val nextPlan = _plan.copy(revision = "future-step-2", steps = Vector(_plan.steps.head,
        _plan.steps.last.copy(dependencies = Vector(_plan.steps.head.identity))))
      val proposal = GoalPhaseStepDeferral.Proposal(GoalPhaseStepDeferral.schemaVersion,
        R.Proposal("defer-future-step", "1", "SPECIFICATION-OWNED future Step deferral", nextPlan),
        None, None, Vector(transfer))
      val public = GoalPhaseNativeMetadata.record(proposal.asJson)
      val description = episode.invoke[V.GoalPhaseRemainingPlanDescriptionResult](GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, public).toRecord(), None)))
      val input = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target, public,
        "SPECIFICATION-OWNED authorization to defer a later Step", V.WorkflowArtifactReference("spec-future-step", "1"))
      episode.remaining(description, input)
      episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation,
        List(Property("input", input.toRecord(), None))).outcome shouldBe "recorded-awaiting-continuation"
      val current = episode.current(session)
      episode.advance(session).sessionId shouldBe session
      episode.current(session).revision shouldBe current.revision
      _request(episode.work(session)).continuationId shouldBe _request(issued).continuationId
      _checks(root) shouldBe 1
      episode.submit(issued, "accept", displayed = Some(review))
      episode.authority(session, episode.advance(session))
      episode.advance(session).message should include ("Step deferral activated")
      episode.advance(session).sessionId shouldBe session
      val next = _business(episode.work(session))
      next.stepIdentity shouldBe Some("step-3")
      next.completed.map(_.step) shouldBe Vector("step-1")
      _checks(root) shouldBe 1
    }
  }

  private[admission] def qualifyPartialStepDeferral(): Unit = {
    import GoalPhaseAcceptanceBoundary as A
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/step-deferral")
      .toAbsolutePath), "partial-step-").toRealPath()
    val file = _paths.head
    val repository = root.resolve("repository")
    val selected = _plan.copy(steps = _plan.steps.take(2), acceptance = Some(A.Adoption("Verify both behaviors",
      Vector(A.Condition("accepted-behavior", "step", true, "Retain accepted source"),
        A.Condition("pending-behavior", "step", true, "Exercise a separate follow-up behavior")))))
    val observations = Vector(A.Observation("accepted-behavior", "satisfied", "Read the actual selected source"),
      A.Observation("pending-behavior", "satisfied", "Implementation claims the pending behavior"))
    val reviewed = A.Report(observations.updated(1, observations(1).copy(status = "not-evaluated",
      detail = "Independent review did not verify the separate behavior")), Vector.empty)
    var session = ""
    var acceptedTree = ""
    _episode(root, initialize = true, plan = selected) { episode =>
      session = episode.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
      episode.advance(session)
      Files.writeString(repository.resolve(file), "The accepted source change\n")
      episode.submit(episode.work(session), acceptance = Some(A.Report(observations, Vector.empty)))
      val review = episode.advance(session)
      val order = episode.work(session)
      acceptedTree = _business(order).candidate.get.tree
      val result = episode.submit(order, "decision-needed", displayed = Some(review), acceptance = Some(reviewed))
      episode.advance(session).kind shouldBe "Human"
      val scope = GoalPhaseStepDisposition.Scope(ContextReference(selected.identity, selected.revision),
        selected.steps.head.identity, Vector("step-purpose", "accepted-behavior", "pending-behavior", "test"))
      val transfer = GoalPhaseStepDisposition.Transfer(scope, ContextReference("follow-up", "4"),
        "Retain one reviewed behavior and transfer the other obligations",
        Vector(GoalPhaseStepDisposition.Acceptance("accepted-behavior", result.resultReference)),
        Vector("step-purpose", "pending-behavior", "test"), Vector.empty, Vector.empty)
      val nextPlan = selected.copy(revision = "partial-step-2",
        steps = Vector(selected.steps(1).copy(dependencies = Vector.empty)), phaseRepairInventory = Vector(file))
      val proposal = GoalPhaseStepDeferral.Proposal(GoalPhaseStepDeferral.schemaVersion,
        R.Proposal("defer-partial-step", "1", "SPECIFICATION-OWNED partial deferral", nextPlan),
        None, None, Vector(transfer))
      def describeWithRetainedStep(purpose: String, deferred: Vector[String], open: Vector[String]): Boolean = {
        val retained = selected.copy(revision = nextPlan.revision,
          steps = selected.steps.updated(0, selected.steps.head.copy(purpose = purpose)))
        val candidate = proposal.copy(revision = proposal.revision.copy(plan = retained),
          transfers = Vector(transfer.copy(deferred = deferred, open = open)))
        episode.call(GoalPhaseRemainingPlanAdoption.describeOperation,
          List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session,
            GoalPhaseNativeMetadata.record(candidate.asJson)).toRecord(), None))).isSuccess
      }
      describeWithRetainedStep(selected.steps.head.purpose,
        Vector("step-purpose"), Vector("pending-behavior", "test")) shouldBe false
      describeWithRetainedStep("Verify the retained part of the Step",
        Vector("step-purpose", "pending-behavior"), Vector("test")) shouldBe false
      describeWithRetainedStep("Verify the retained part of the Step",
        Vector("step-purpose"), Vector("pending-behavior", "test")) shouldBe true
      val public = GoalPhaseNativeMetadata.record(proposal.asJson)
      val description = episode.invoke[V.GoalPhaseRemainingPlanDescriptionResult](GoalPhaseRemainingPlanAdoption.describeOperation,
        List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, public).toRecord(), None)))
      val input = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target, public,
        "SPECIFICATION-OWNED direction for one retained accepted source path", V.WorkflowArtifactReference("spec-partial", "1"))
      episode.remaining(description, input, Vector(V.WorkflowArtifactReference(result.resultReference.identity, result.resultReference.revision)))
      episode.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation,
        List(Property("input", input.toRecord(), None))).outcome shouldBe "recorded-awaiting-continuation"
      take(_run_setup_command_(Vector("-C", repository.toString, "-c", "user.name=Fixture", "-c",
        "user.email=fixture@example.invalid", "commit", "-m", "Retain the reviewed fixture source")))
      episode.advance(session).message should include ("PartiallyDeferred")
    }
    _episode(root, plan = selected) { episode =>
      episode.advance(session)
      _business(episode.work(session)).stepIdentity shouldBe Some("step-2")
      Files.writeString(repository.resolve(_paths(1)), "Following Step content\n")
      val fullAcceptance = Some(A.Report(observations, Vector.empty))
      episode.submit(episode.work(session), acceptance = fullAcceptance)
      val stepReview = episode.advance(session)
      episode.submit(episode.work(session), "accept", displayed = Some(stepReview), acceptance = fullAcceptance)
      episode.authority(session, episode.advance(session))
      episode.advance(session)
      val request = _request(episode.work(session))
      val review = request.input.get.value
      review.kind shouldBe "ReviewPhase"
      review.selectedPlan.phaseRepairInventory shouldBe Vector(file)
      review.completed.map(_.step) shouldBe Vector("step-2")
      request.context.summary should include (acceptedTree)
      request.context.summary should include ("+The accepted source change")
      _checks(root) shouldBe 3
    }
  }

  /** Two distinct public continuations share the accepted-result-before-Human reproducer. */
  private[admission] def qualifyRemainingPurpose(narrator: GivenWhenThen, remaining: Boolean): Unit = {
    narrator.Given("docs/spec/goal-phase-plan-revision.md and goal-phase-remaining-plan-adoption.md R17–R19 E4: an isolated actual accepted prefix and one accepted decision-needed result, with no issued Human")
    val root = Files.createTempDirectory(Files.createDirectories(Path.of("target/sm-workflow/work/cbd12-plan").toAbsolutePath), "episode-").toRealPath()
    var session = ""
    var original = Option.empty[S.Request]
    var accepted = Option.empty[ContinuationResult[S.Result]]
    var before = Option.empty[InstanceRecord]
    var pending = Option.empty[WorkflowInteraction[H.Input, Nothing]]
    var displayed = Option.empty[V.GoalPhaseAdvanceResult]
    val raw = _plan.copy(revision = "remaining-2", steps = _plan.steps.zipWithIndex.map { (step, index) =>
      if (index == 0) step else step.copy(purpose = "New remaining purpose " + step.identity)
    })
    val proposal = R.Proposal("spec-cbd12-proposal", "1", "SPECIFICATION-OWNED remaining purpose decision", raw)
    _episode(root, initialize = true) { e =>
      session = e.invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(_input)).sessionId
      e.advance(session)
      Files.writeString(root.resolve("repository/step-1.txt"), "Accepted first Step\n")
      e.submit(e.work(session))
      val review = e.advance(session)
      e.submit(e.work(session), "accept", displayed = Some(review))
      val authority = e.advance(session)
      e.authority(session, authority)
      e.advance(session).work.get.stepIdentity shouldBe Some("step-2")
      original = Some(_business(e.work(session)))
      original.get.completed.size shouldBe 1
      accepted = Some(e.submit(e.work(session), "decision-needed", Some(proposal)))
      before = Some(e.current(session))
      before.get.suspension shouldBe None
      _checks(root) shouldBe 1
    }
    _episode(root) { e =>
      narrator.When("one ordinary Advance reopens the exact accepted result and issues its scoped Human without another semantic Submit")
      displayed = Some(e.advance(session))
      pending = Some(e.question(session))
      val input = pending.get.current.asInstanceOf[WorkflowContinuation.Decision[H.Input]].request.input.get.value
      narrator.Then("the actual question binds the exact accepted result, changed suffix and immutable counts once")
      displayed.get.kind shouldBe "Human"
      displayed.get.sessionId shouldBe session
      displayed.get.human.get.choices shouldBe Vector("AdoptPlanRevision", "RejectPlanRevision", "Defer", "Cancel")
      input.work shouldBe original.get
      input.result shouldBe accepted.get.result.value
      input.requestingResult shouldBe accepted.get.resultReference
      input.planRevision.get.revisionScope shouldBe Some(R.remainingPurposeScope)
      input.planRevision.get.proposal shouldBe proposal
      input.planRevision.get.plan.effectiveAcceptance shouldBe original.get.selectedPlan.effectiveAcceptance
      val presentation = pending.get.current.asInstanceOf[WorkflowContinuation.Decision[H.Input]].presentation.currentSituation
      presentation should include("remaining-purpose")
      presentation should include("step-2")
      presentation should include("step-3")
      e.current(session).history.take(before.get.history.size) shouldBe before.get.history
      e.advance(session) shouldBe displayed.get
      e.question(session) shouldBe pending.get
      _checks(root) shouldBe 1
    }
    _episode(root) { e =>
      narrator.When("retained readback preserves the saved scope and independently admitted direction adopts through the selected public route")
      e.advance(session) shouldBe displayed.get
      val question = e.question(session)
      question shouldBe pending.get
      val request = question.current.asInstanceOf[WorkflowContinuation.Decision[H.Input]].request
      val answer = ContinuationResult(question.handle, request.runId, request.continuationId, request.expectedRevision, request.context.snapshot,
        TypedValue(H.answerCodec.typeIdentity, H.Answer("AdoptPlanRevision", "SPECIFICATION-OWNED exact remaining-purpose direction")),
        ContextReference("spec-cbd12-answer", "1"), Vector.empty, ExecutionEvidence(Vector.empty, Some("spec-human")))
      def _answer_ = e.call(H.completionOperation.operation, take(NativeWorkflowOperationInputFixture.submissionC(answer)))
      val current = e.current(session)
      _answer_.isSuccess shouldBe false
      take(org.goldenport.cncf.workflow.WorkflowInstanceRecordJsonV1.encodeC(e.current(session))) shouldBe
        take(org.goldenport.cncf.workflow.WorkflowInstanceRecordJsonV1.encodeC(current))
      if (remaining) {
        val public = R.publicProposal(Some(proposal)).get
        val description = e.invoke[V.GoalPhaseRemainingPlanDescriptionResult](GoalPhaseRemainingPlanAdoption.describeOperation,
          List(Property("input", V.GoalPhaseRemainingPlanDescriptionInput(session, public).toRecord(), None)))
        val target = take(GoalPhaseRemainingPlanAdoption.targetC(description.target))
        target.completed shouldBe original.get.completed
        val input = V.GoalPhaseRemainingPlanAdoptionInput(session, description.target, public,
          "SPECIFICATION-OWNED separate remaining Plan directive", V.WorkflowArtifactReference("spec-cbd12-remaining", "1"))
        def _adopt_(value: V.GoalPhaseRemainingPlanAdoptionInput) = e.call(GoalPhaseRemainingPlanAdoption.adoptionOperation,
          List(Property("input", value.toRecord(), None)))
        _adopt_(input).isSuccess shouldBe false
        e.remaining(description, input)
        _adopt_(input.copy(rationale = "Crossed independent evidence")).isSuccess shouldBe false
        e.invoke[V.GoalPhaseRemainingPlanAdoptionResult](GoalPhaseRemainingPlanAdoption.adoptionOperation,
          List(Property("input", input.toRecord(), None))).accepted shouldBe true
        _adopt_(input).isSuccess shouldBe false
      } else {
        e.human(displayed.get, answer)
        val crossed = answer.copy(result = TypedValue(H.answerCodec.typeIdentity, answer.result.value.copy(choice = "RejectPlanRevision")))
        e.call(H.completionOperation.operation, take(NativeWorkflowOperationInputFixture.submissionC(crossed))).isSuccess shouldBe false
        e.invoke[V.GoalPhaseOrderedDecisionSubmissionResult](H.completionOperation.operation,
          take(NativeWorkflowOperationInputFixture.submissionC(answer))).accepted shouldBe true
      }
      _answer_.isSuccess shouldBe false
      e.retained(request.continuationId.value) shouldBe pending.get
      _checks(root) shouldBe 1
    }
    _episode(root) { e =>
      narrator.When("a separate ordinary Advance reopens retained adoption and issues only the same current unaccepted Step")
      val next = e.advance(session)
      val work = _business(e.work(session))
      narrator.Then("generation increments once with the original Session, prefix, base, issues, policies and repair counts")
      next.sessionId shouldBe session
      work.kind shouldBe "ImplementStep"
      work.stepIdentity shouldBe original.get.stepIdentity
      work.selectedPlan.copy(effectiveAcceptance = None) shouldBe raw
      work.selectedPlan.effectiveAcceptance shouldBe original.get.selectedPlan.effectiveAcceptance
      work.selectedPlan.steps.head shouldBe original.get.selectedPlan.steps.head
      work.completed shouldBe original.get.completed
      work.originalBase shouldBe original.get.originalBase
      work.repairProgress shouldBe original.get.repairProgress
      work.issues shouldBe original.get.issues
      work.generation shouldBe original.get.generation + 1
      e.current(session).history.take(before.get.history.size) shouldBe before.get.history
      e.advance(session) shouldBe next
      _checks(root) shouldBe 1
    }
  }
}
