package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.action.CommandAction
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.subsystem.GenericSubsystemDescriptor
import org.goldenport.cncf.workflow.{ContextReference, WorkflowInstanceRecordJsonV1}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{HistoryEntry, InstanceIdentity}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.{ContinuationResult, ExecutionEvidence, TypedValue,
  WorkflowContinuation, WorkflowInteraction}
import org.goldenport.protocol.{Property, Request}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseObligationReconstruction as G
import GoalPhaseCurrentInventoryContinuation as L
import GoalPhaseDevelopmentReconstruction as X
import GoalPhaseNativeWork as W
import GoalPhaseOrderedProgression as O
import GoalPhasePlanRevision as P
import SplitPhaseExplicitPartitionFixture.take
import WorkflowObligationReconstruction as R

/** Real Sessions whose saved records are damaged between two processes. Every
  * Step is reviewed, so the retained facts contain an actual review.
  */
private[admission] trait GoalPhaseReconstructionFixture extends GoalPhaseStepReviewRequestFixture {
  override protected def recoveryStrategyFixture: Boolean = true
  override protected def _recovery_plan: O.Plan = {
    val selected = super._recovery_plan
    selected.copy(steps = selected.steps.take(2).map(_.copy(actionPolicy = None)))
  }
  /** Registers the same check at another ordinal, as a changed host setting would. */
  protected var registrationChanged = false
  override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
    val original = super.recoveryHost(root)
    if (!registrationChanged) original
    else {
      val checks = Vector("compile-other", "compile").zipWithIndex.map((name, index) =>
        GoalPhaseNativeValidation.Check(name, index + 1, WorkflowSbtValidation.Kind.Compile))
      original.copy(goal = original.goal.copy(stepValidation = original.goal.stepValidation.copy(checks = checks),
        phaseValidation = original.goal.phaseValidation.copy(checks = checks)))
    }
  }
  protected def writeDocuments(root: Path, checked: Boolean = false): Unit = {
    val plan = _recovery_plan
    val mark = if (checked) "x" else " "
    val directory = Files.createDirectories(root.resolve("repository/docs/phase"))
    Files.writeString(directory.resolve("phase-2.md"), "# Phase 2: Example\n\n```sm-workflow-plan\n" + Json.obj(
      "schemaVersion" -> Json.fromString("sm-workflow.phase-plan.v1"), "plan" -> plan.asJson,
      "bindings" -> Json.fromValues(plan.steps.map(step => Json.obj("step" -> Json.fromString(step.identity),
        "items" -> Json.arr(Json.fromString(step.identity + "-item")))))).noSpaces + "\n```\n")
    Files.writeString(directory.resolve("phase-2-checklist.md"), "# Phase 2 acceptance checklist\n\n" +
      plan.steps.map(step => s"- [$mark] ${step.identity}-item: Keep the result.\n").mkString)
    ()
  }
  /** Replaces one saved record and returns its previous content. */
  protected def replaceRecord(root: Path, value: String, column: String, selection: String): String = {
    val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
    try {
      val statement = connection.createStatement()
      try {
        val rows = statement.executeQuery("SELECT " + column + " FROM continuations WHERE " + selection)
        val before = try { rows.next() shouldBe true; rows.getString(1) } finally rows.close()
        val update = connection.prepareStatement("UPDATE continuations SET " + column + " = ? WHERE " + selection)
        try { update.setString(1, value); update.executeUpdate() shouldBe 1 } finally update.close()
        before
      } finally statement.close()
    } finally connection.close()
  }
  protected def damageReview(root: Path, review: V.GoalPhaseAdvanceResult): String = replaceRecord(root,
    "damaged fixture record", "completionPayload", reviewSelection(review))
  protected def reviewSelection(review: V.GoalPhaseAdvanceResult): String =
    "id LIKE '%" + review.issuedWorkContext.get.continuationId + "%' AND completionPayload IS NOT NULL"
  protected def damageClosure(root: Path): String = replaceRecord(root, "damaged fixture record", "mechanicalPayload",
    "id LIKE '%ordered-step-closure%committed@1'")
  protected def saved(episode: ReviewEpisode, session: String): String =
    take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session)))
  protected def recoveries(episode: ReviewEpisode, session: String): Int =
    episode.current(session).history.count(_.causation.value.startsWith(G.recoveryCause))
  /** Every message of a refused ordinary Advance. */
  protected def refusal(episode: ReviewEpisode, session: String): Vector[String] =
    episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)) match {
      case Consequence.Failure(conclusion) => conclusion.causes.map(_.displayMessage).toVector
      case _ => fail("Advance must be refused")
    }
  /** The text that a command prints for a refused ordinary Advance: its first cause only. */
  protected def printed(episode: ReviewEpisode, session: String): String =
    episode.native.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)) match {
      case Consequence.Failure(conclusion) => conclusion.observation.cause.descriptor.print
      case _ => fail("Advance must be refused")
    }
  /** The same refusal through the runtime of the installed command. It selects the
    * handler of the configured host in the call itself, before the handler runs. */
  protected def installed(episode: ReviewEpisode, session: String): String = {
    var output = Option.empty[String]
    episode.native.prepare { call =>
      val component = episode.native.component
      val request = Request.of(component = component.name, service = "GoalPhaseService", operation = "advanceGoalPhase",
        properties = NativeWorkflowOperationInputFixture.advance(session))
      val services = take(ThreeWorkflowRuntimeParameters.bindServicesC(ComponentCreate(call.core.component.get.subsystem.get,
        ComponentOrigin.Builtin), component.initializationParameters, call.core.executionContext))
      val operation = services.find(_.name == "GoalPhaseService").get.operations.operations.toVector
        .find(_.name == "advanceGoalPhase").get
      val command = take(operation.createOperationRequest(request)).asInstanceOf[CommandAction]
      command.createCall(call.core.copy(action = command)).execute() match {
        case Consequence.Failure(conclusion) => output = Some(conclusion.observation.cause.descriptor.print)
        case _ => fail("Advance must be refused")
      }
      Consequence.unit
    }
    output.get
  }
  /** Removes the Session record and keeps every other record. */
  protected def removeSession(root: Path, session: String): Unit = {
    val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
    try {
      val removal = connection.prepareStatement("DELETE FROM instances WHERE id = ?")
      try { removal.setString(1, session); removal.executeUpdate() shouldBe 1 } finally removal.close()
    } finally connection.close()
    ()
  }
  /** A command that a person runs in the repository. */
  protected def git(root: Path, arguments: String*): String = scala.sys.process.Process(
    Vector("/usr/bin/git", "-c", "core.hooksPath=/dev/null", "-c", "commit.gpgSign=false",
      "-c", "user.name=Specification", "-c", "user.email=specification@example.invalid") ++ arguments,
    root.resolve("repository").toFile).!!.trim
  /** A consistent copy of the store, also while an episode has it open. */
  protected def copyStore(root: Path, target: Path): Unit = {
    val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
    try connection.createStatement().execute("VACUUM INTO '" + target + "'") finally connection.close()
    ()
  }
  protected def rows(root: Path): Vector[Int] = {
    val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
    try {
      val statement = connection.createStatement()
      try Vector("instances", "continuations").map { table =>
        val result = statement.executeQuery("SELECT COUNT(*) FROM " + table)
        try { result.next() shouldBe true; result.getInt(1) } finally result.close()
      } finally statement.close()
    } finally connection.close()
  }
  /** Reopens the Session with a lower limit for the size of one saved receipt. */
  protected def limitedEpisode(root: Path, bytes: Int)(task: ReviewEpisode => Unit): Unit =
    withRecoveryEpisode(root, additionalParameters = Map("workflow.mechanical-receipt.max-bytes" -> bytes.toString))(native =>
      task(new ReviewEpisode(native)))
  /** Start grants the ordinary commits of planned Steps, which is the default of a host. */
  protected def plannedEpisode(root: Path)(task: ReviewEpisode => Unit): Unit =
    withRecoveryEpisode(root, initialize = true, additionalParameters = Map(
      ThreeWorkflowRuntimeParameters.plannedStepCommits.name -> "true"))(native => task(new ReviewEpisode(native)))
  protected def interrupted(point: String): Option[String => Consequence[Unit]] = Some(actual =>
    if (actual == point) Consequence.stateConflict("Specification-owned interruption at " + point) else Consequence.unit)
}

/** Automatic continuation of a damaged Session on ordinary Advance.
  * @since   Dec. 24, 2026
  * @version Dec. 30, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseReconstructionAdvanceSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private trait DamagedSession extends GoalPhaseReconstructionFixture {
    protected var session: String = ""
    /** The first Step up to its accepted review. */
    protected def acceptFirst(episode: ReviewEpisode, authorize: Boolean = true): V.GoalPhaseAdvanceResult = {
      session = episode.start()
      episode.complete(episode.advance(session), "First accepted boundary\n", "first-implementation")
      val review = episode.advance(session)
      review.work.map(_.kind) shouldBe Some("ReviewStep")
      val reference = episode.review(review, "accept", "first-review")
      if (authorize) episode.authorizeReviewed(review, reference, "first-authority")
      review
    }
  }

  /** A host without a runtime definition, which is the standard configuration. The
    * shipped process plan declares its programs, and Start grants the Step commits. */
  private trait StandardHost extends DamagedSession {
    override protected def standard_runtime: Boolean = true
    override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
      val repository = root.resolve("repository").toString
      val values = Map("runtime.root" -> repository, "runtime.parent" -> root.toString, "repository.root" -> repository,
        "git.branch" -> "main", "git.remote" -> "origin", "git.remote-branch" -> "main",
        "git.endpoint" -> root.resolve("upstream.git").toString, "git.user-name" -> "Fixture",
        "git.user-email" -> "fixture@example.invalid", "executable.sbt" -> TypedSbtHostPlanFixture.normalExecutable.toString,
        "environment.path" -> sys.env.getOrElse("PATH", ""), "environment.java-home" -> sys.env.getOrElse("JAVA_HOME", ""),
        "environment.ssh-auth-sock" -> "")
      def _expand_(value: Json): Json = value.mapString(text => values.foldLeft(text) { case (prior, (key, selected)) =>
        prior.replace("${" + key + "}", selected) }).mapArray(_.map(_expand_)).mapObject(_.mapValues(_expand_))
      val descriptor = take(GenericSubsystemDescriptor.loadComponentArchive(Path.of("src/main/car").toAbsolutePath))
      _expand_(io.circe.parser.parse(descriptor.config("textus.subsystem.process-execution.plan")).fold(throw _, identity))
    }
    protected def standardEpisode(root: Path, initialize: Boolean = false)(task: ReviewEpisode => Unit): Unit =
      withRecoveryEpisode(root, initialize = initialize, additionalParameters = Map(
        ThreeWorkflowRuntimeParameters.plannedStepCommits.name -> "true"))(native => task(new ReviewEpisode(native)))
  }

  "Ordinary Advance after an already selected inventory reconstruction" should {
    "continue the exact unsuspended Repair Decision once after reopening and refuse a competing reconstruction" in new DamagedSession {
      private val _added = Vector("src/NeededOne.scala", "src/NeededTwo.scala", "src/NeededThree.scala")
      override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
        val original = super.recoveryHost(root)
        original.copy(goal = original.goal.copy(candidatePaths = original.goal.candidatePaths ++ _added))
      }

      Given("a closed first Step and one issued current-Step repair with genuine successful checks and a review finding")
      val root = new_review_root("reconstruct-selected-inventory")
      val phase = "docs/phase.md"
      val checklist = "docs/checklist.md"
      var repair = Option.empty[V.GoalPhaseAdvanceResult]
      var repairgeneration = Option.empty[Long]
      var reconstruction = Option.empty[V.GoalPhaseDevelopmentReconstructionInput]
      var history = Vector.empty[HistoryEntry]
      review_episode(root, initialize = true) { episode =>
        acceptFirst(episode)
        episode.complete(episode.advance(session), "Second Step pending repair\n", "second-implementation")
        val review = episode.advance(session)
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        episode.review(review, "repair", "second-review")
        val assigned = episode.advance(session)
        assigned.work.map(_.kind) shouldBe Some("RepairStep")
        repair = Some(assigned)

        var issued = Option.empty[WorkflowInteraction[W.Request, Nothing]]
        episode.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { issued = Some(value); () }))
        val work = issued.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]].request
        val input = order.input.get.value
        repairgeneration = Some(input.generation)
        val step = input.completed.size
        val raw = input.selectedPlan.copy(revision = "2", effectiveAcceptance = None,
          allowDependencyRepair = Some(false), allowSharedCliUpdate = Some(false),
          steps = input.selectedPlan.steps.updated(step, input.selectedPlan.steps(step).copy(
            ownedPaths = input.selectedPlan.steps(step).ownedPaths ++ _added)))
        val proposal = P.Proposal("pending-inventory", "1", "The same repair needs three existing-purpose files", raw)
        val issues = GoalPhaseFixIssues.assigned(input)
        issues should not be empty
        val report = GoalPhaseFixIssues.Report(issues.map(issue => GoalPhaseFixIssues.Disposition(issue.identity,
          "BLOCKED", "The repair requires the proposed inventory first", None)))
        val result = W.Result("decision-needed", "An exact inventory extension is needed", Vector.empty,
          planRevision = Some(proposal), issueReport = Some(report))
        val reference = ContextReference("actual-inventory-repair-result", "1")
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(W.resultCodec.typeIdentity, result), reference, Vector.empty,
          ExecutionEvidence(Vector(reference), Some("fixture-worker")))
        episode.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
          take(NativeWorkflowOperationInputFixture.submissionC(completion))).accepted shouldBe true
        val repository = root.resolve("repository")
        Files.createDirectories(repository.resolve("docs"))
        Files.writeString(repository.resolve(phase), "# Phase 2\nRetain the current implementation purpose.\n")
        Files.writeString(repository.resolve(checklist), "# Phase 2 checklist\n")
        val selected = proposal.copy(plan = raw.copy(allowDependencyRepair = None, allowSharedCliUpdate = None))
        val change = V.GoalPhaseDevelopmentReconstructionInput(session, phase, checklist,
          P.publicProposal(Some(selected)).get, "Reconstruct the exact current inventory from the selected documents")
        reconstruction = Some(change)

        When("ordinary reconstruction selects the semantically identical Plan at the unsuspended Decision")
        val output = episode.native.invoke[V.GoalPhaseAdvanceResult](X.operation, List(
          Property("input", change.toRecord(), None)))

        Then("the reconstruction is saved with the same repair accounting and no new work or Human answer")
        output.kind shouldBe "Wait"
        output.condition shouldBe Some("phase.Decision")
        output.repairProgress shouldBe assigned.repairProgress
        episode.current(session).suspension shouldBe None
        history = episode.current(session).history
        history.last.causation.value shouldBe X.causation
      }
      val executions = review_executions(root)
      var first = Option.empty[String]

      review_episode(root) { episode =>
        val change = reconstruction.get
        def _reason_(result: Consequence[?]): String = result match {
          case Consequence.Failure(conclusion) => conclusion.causes.map(_.displayMessage).mkString(" ")
          case _ => fail("A competing inventory reconstruction must be refused")
        }

        When("the reopened Session receives the same reconstruction, different Plan content, a higher revision or changed documents")
        val replayed = episode.native.invoke[V.GoalPhaseAdvanceResult](X.operation,
          List(Property("input", change.toRecord(), None)))
        val sameplan = take(X.proposalC(change))
        val different = sameplan.copy(plan = sameplan.plan.copy(steps = sameplan.plan.steps.updated(1,
          sameplan.plan.steps(1).copy(purpose = "A different purpose at the same revision"))))
        val crossed = change.copy(proposal = P.publicProposal(Some(different)).get)
        val refusal = episode.call(X.operation, crossed.toRecord())
        val newer = change.copy(proposal = P.publicProposal(Some(sameplan.copy(
          plan = sameplan.plan.copy(revision = "3")))).get)
        val later = episode.call(X.operation, newer.toRecord())
        val editrefusals = Vector(phase, checklist).map { name =>
          val path = root.resolve("repository").resolve(name)
          val before = Files.readString(path)
          Files.writeString(path, before + "\nThe selected document text was amended.\n")
          try episode.call(X.operation, change.toRecord())
          finally Files.writeString(path, before)
        }

        Then("the exact selection stays idempotent and competing inputs are refused without changing history")
        replayed.kind shouldBe "Wait"
        _reason_(refusal) should include ("conflicts with the selected Plan at the same revision")
        (later +: editrefusals).foreach { result =>
          _reason_(result) should include ("Collect the pending current inventory continuation")
        }
        episode.current(session).history shouldBe history

        When("ordinary Advance consumes the original inventory Decision from the selected reconstruction")
        val next = episode.advance(session)
        first = next.issuedWorkContext.map(_.continuationId)
        var generation = Option.empty[Long]
        episode.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map { value =>
          val order = value.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]].request
          generation = order.input.map(_.value.generation)
        })

        Then("exactly one Implementation is issued using the already selected Plan and the old accounting")
        val previous = repair.get.work.get
        val work = next.work.get
        work.kind shouldBe "ImplementStep"
        work.selectedPlan.revision shouldBe "2"
        work.selectedPlan.allowDependencyRepair shouldBe None
        work.selectedPlan.allowSharedCliUpdate shouldBe None
        work.selectedPlan.steps(1).ownedPaths shouldBe previous.selectedPlan.steps(1).ownedPaths ++ _added
        work.originalBase shouldBe previous.originalBase
        work.completed shouldBe previous.completed
        generation shouldBe Some(repairgeneration.get + 1L)
        next.repairProgress shouldBe repair.get.repairProgress
        episode.current(session).history.take(history.size) shouldBe history
        episode.current(session).history.count(_.causation.value == L.causation) shouldBe 1
        review_executions(root) shouldBe executions
      }

      review_episode(root) { episode =>
        When("ordinary Advance is replayed after another reopen")
        val next = episode.advance(session)
        Then("it returns the same issued implementation without repeating a check or the inventory transition")
        next.issuedWorkContext.map(_.continuationId) shouldBe first
        episode.current(session).history.count(_.causation.value == L.causation) shouldBe 1
        review_executions(root) shouldBe executions
      }
    }
  }

  "Ordinary Advance over damaged history" should {
    "repeat only a lost review on a host without a runtime definition" in new StandardHost {
      Given("P37-05-AC-03: the standard configuration and a Step whose accepted review is damaged")
      val root = new_review_root("recovery-standard-review")
      var reviewed = Option.empty[V.GoalPhaseAdvanceResult]
      standardEpisode(root, initialize = true)(episode => reviewed = Some(acceptFirst(episode, authorize = false)))
      writeDocuments(root)
      val executions = review_executions(root)
      damageReview(root, reviewed.get)
      standardEpisode(root) { episode =>
        val head = episode.observation().head
        When("ordinary Advance continues")
        val again = episode.advance(session)
        Then("only the review is assigned again, without a check or commit")
        again.work.map(_.kind) shouldBe Some("ReviewStep")
        review_executions(root) shouldBe executions
        episode.observation().head shouldBe head
        recoveries(episode, session) shouldBe 1
        When("the new review accepts the Step")
        episode.review(again, "accept", "second-review")
        val next = episode.advance(session)
        Then("the Step is committed and the next one is assigned")
        next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        next.work.get.completed.map(_.step) shouldBe Vector("step-1")
      }
    }

    "report a stopped recovery on a host without a runtime definition" in new StandardHost {
      Given("P37-05-AC-01: the standard configuration and a damaged check whose review is already assigned")
      val root = new_review_root("recovery-standard-stop")
      standardEpisode(root, initialize = true) { episode =>
        session = episode.start()
        episode.complete(episode.advance(session), "First accepted boundary\n", "first-implementation")
        episode.advance(session).work.map(_.kind) shouldBe Some("ReviewStep")
      }
      writeDocuments(root)
      val executions = review_executions(root)
      replaceRecord(root, "damaged fixture record", "mechanicalPayload", "id LIKE '%ordered-validation%3Avalidation@1'")
      standardEpisode(root) { episode =>
        val before = saved(episode, session)
        When("ordinary Advance is called twice")
        val output = Vector(printed(episode, session), printed(episode, session))
        Then("the printed refusal names the next obligation, the reason and its owner, and nothing changes")
        output.distinct.size shouldBe 1
        output.head should include ("Earliest unmet obligation: step-1")
        output.head should include ("Recovery stopped: UncertainEffect")
        output.head should include ("the storage owner")
        saved(episode, session) shouldBe before
        review_executions(root) shouldBe executions
      }
    }

    "keep issued work and its worker when an earlier commit receipt is damaged" in new DamagedSession {
      Given("P37-03-AC-01 and AC-05: a committed Step with a damaged receipt, while the next work is assigned")
      val root = new_review_root("recovery-followed-closure")
      var assigned = Option.empty[V.GoalPhaseAdvanceResult]
      var before = ""
      review_episode(root, initialize = true) { episode =>
        acceptFirst(episode)
        assigned = Some(episode.advance(session))
        assigned.flatMap(_.work).flatMap(_.stepIdentity) shouldBe Some("step-2")
        before = saved(episode, session)
      }
      val issued = assigned.get
      val executions = review_executions(root)
      damageClosure(root)
      review_episode(root) { episode =>
        val observed = episode.observation()
        When("ordinary Advance is called twice")
        val results = Vector(episode.advance(session), episode.advance(session))
        Then("the later verified commit replaces the receipt and the same assignment is returned")
        results.map(_.issuedWorkContext.get.continuationId).distinct shouldBe Vector(issued.issuedWorkContext.get.continuationId)
        results.map(_.kind).distinct shouldBe Vector(issued.kind)
        saved(episode, session) shouldBe before
        episode.observation() shouldBe observed
        review_executions(root) shouldBe executions
        When("the live worker submits its result")
        episode.complete(results.head, "Second accepted boundary\n", "second-implementation")
        val review = episode.advance(session)
        Then("the result is collected and only the second Step is checked")
        review.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        review_executions(root).size shouldBe executions.size + 1
        episode.observation().head shouldBe observed.head
      }
    }

    "adopt a verified commit once when only its receipt was saved last" in new DamagedSession {
      Given("P37-03-AC-01 and AC-04: an Advance that ended right after the commit receipt, which is then damaged")
      val root = new_review_root("recovery-last-closure")
      review_episode(root, initialize = true, acknowledgement = interrupted("goal-step-commit-recorded:step-1")) { episode =>
        acceptFirst(episode)
        refusal(episode, session) should not be empty
      }
      writeDocuments(root)
      val executions = review_executions(root)
      damageClosure(root)
      review_episode(root) { episode =>
        val observed = episode.observation()
        When("ordinary Advance continues")
        val next = episode.advance(session)
        Then("the next Step is assigned without another commit, check or question")
        next.kind shouldBe "Request"
        next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        episode.observation().head shouldBe observed.head
        review_executions(root) shouldBe executions
        recoveries(episode, session) shouldBe 1
        And("another Advance adds nothing")
        val before = saved(episode, session)
        episode.advance(session).issuedWorkContext.get.continuationId shouldBe next.issuedWorkContext.get.continuationId
        saved(episode, session) shouldBe before
      }
    }

    "adopt a verified commit that an older store copy does not know" in new DamagedSession {
      Given("P37-05-AC-03: a committed Step, and a readable store copy from before its commit")
      val root = new_review_root("recovery-older-copy")
      val store = root.resolve("operation.sqlite")
      val source = root.resolve("repository/value.txt")
      val older = root.resolve("older.sqlite")
      review_episode(root, initialize = true, acknowledgement = interrupted("goal-step-commit-recorded:step-1")) { episode =>
        acceptFirst(episode)
        copyStore(root, older)
        refusal(episode, session) should not be empty
      }
      writeDocuments(root)
      Files.copy(older, store, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
      val executions = review_executions(root)
      val accepted = Files.readString(source)
      review_episode(root) { episode =>
        val before = saved(episode, session)
        When("a local edit is mixed with the committed result")
        Files.writeString(source, "Unfinished local edit\n")
        refusal(episode, session) should not be empty
        Then("the commit is not adopted and nothing is saved")
        saved(episode, session) shouldBe before
        recoveries(episode, session) shouldBe 0
        Files.readString(source) shouldBe "Unfinished local edit\n"
        Files.writeString(source, accepted)
      }
      review_episode(root) { episode =>
        val observed = episode.observation()
        When("ordinary Advance continues with the committed result alone")
        val next = episode.advance(session)
        Then("the next Step is assigned without another commit, check, review or question")
        next.kind shouldBe "Request"
        next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        next.human shouldBe None
        episode.observation().head shouldBe observed.head
        review_executions(root) shouldBe executions
        recoveries(episode, session) shouldBe 1
        And("the Step is closed with exactly the commit that Git shows")
        next.work.get.completed.map(value => value.step -> value.commit.identity) shouldBe Vector("step-1" -> observed.head)
        And("another Advance adds nothing")
        val before = saved(episode, session)
        episode.advance(session).issuedWorkContext.get.continuationId shouldBe next.issuedWorkContext.get.continuationId
        saved(episode, session) shouldBe before
      }
    }

    "adopt a commit that a person made only after its closure is granted" in new DamagedSession {
      Given("P37-05-AC-03: an accepted Step without a closure grant, and a complete history")
      val root = new_review_root("recovery-person-commit")
      review_episode(root, initialize = true) { episode =>
        session = episode.start()
        episode.complete(episode.advance(session), "First accepted boundary\n", "first-implementation")
        val review = episode.advance(session)
        val reference = episode.review(review, "accept", "first-review")
        val accepted = review.work.get.candidate.get.tree
        writeDocuments(root)
        val parent = git(root, "rev-parse", "HEAD")
        val before = saved(episode, session)
        val executions = review_executions(root)
        val commit = git(root, "commit-tree", accepted, "-p", parent, "-m", "Commit made by a person")
        val other = git(root, "commit-tree", parent + "^{tree}", "-p", parent, "-m", "Work that nobody accepted")
        val merge = git(root, "commit-tree", accepted, "-p", parent, "-p", other, "-m", "Merge with the accepted tree")

        When("the person commits exactly the accepted candidate and Advance is called without a grant")
        git(root, "update-ref", "refs/heads/main", commit)
        val waiting = episode.advance(session)
        Then("Advance asks for the grant and adopts nothing")
        waiting.kind shouldBe "Wait"
        waiting.authorityContext should not be empty
        saved(episode, session) shouldBe before

        When("the closure is granted, but the commit is a merge with the same tree and first parent")
        episode.authorizeReviewed(review, reference, "first-authority")
        git(root, "update-ref", "refs/heads/main", merge)
        refusal(episode, session) should not be empty
        Then("the merge is not adopted")
        saved(episode, session) shouldBe before

        When("the ordinary commit is the head again")
        git(root, "update-ref", "refs/heads/main", commit)
        val next = episode.advance(session)
        Then("the Step is closed with this commit and the next Step is assigned")
        next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        next.work.get.completed.map(value => value.step -> value.commit.identity) shouldBe Vector("step-1" -> commit)
        episode.observation().head shouldBe commit
        recoveries(episode, session) shouldBe 1
        review_executions(root) shouldBe executions
      }
    }

    "adopt a commit that a person made when Start granted the planned Step commits" in new DamagedSession {
      Given("P37-05-AC-03: an accepted Step of a host with its default setting, and no separate grant")
      val root = new_review_root("recovery-planned-commit")
      plannedEpisode(root) { episode =>
        val review = acceptFirst(episode, authorize = false)
        writeDocuments(root)
        val executions = review_executions(root)
        When("the person commits exactly the accepted candidate and Advance continues")
        val commit = git(root, "commit-tree", review.work.get.candidate.get.tree, "-p", git(root, "rev-parse", "HEAD"),
          "-m", "Commit made by a person")
        git(root, "update-ref", "refs/heads/main", commit)
        val next = episode.advance(session)
        Then("the Step is closed with this commit, without a question or another check")
        next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        next.work.get.completed.map(value => value.step -> value.commit.identity) shouldBe Vector("step-1" -> commit)
        next.authorityContext shouldBe None
        recoveries(episode, session) shouldBe 1
        review_executions(root) shouldBe executions
      }
    }

    "repeat only a lost review and survive every interruption" in new DamagedSession {
      Given("P37-02-AC-02 and P37-03-AC-02: a repaired Step whose second accepted review is damaged, and a checklist that is marked too early")
      val root = new_review_root("recovery-review")
      var reviewed = Option.empty[V.GoalPhaseAdvanceResult]
      var generation = 0L
      var before = ""
      review_episode(root, initialize = true) { episode =>
        session = episode.start()
        episode.complete(episode.advance(session), "First boundary\n", "first-implementation")
        episode.review(episode.advance(session), "repair", "first-review")
        episode.complete(episode.advance(session), "Repaired boundary\n", "first-repair")
        val second = episode.advance(session)
        reviewed = Some(second)
        generation = episode.generation(second)
        episode.review(second, "accept", "second-review")
        before = saved(episode, session)
      }
      val review = reviewed.get
      writeDocuments(root, checked = true)
      val executions = review_executions(root)
      val source = root.resolve("repository/value.txt")
      damageReview(root, review)

      review_episode(root) { episode =>
        When("the checked source has an unfinished local edit")
        Files.writeString(source, "Unfinished local edit\n")
        val messages = refusal(episode, session)
        Then("a recovery error keeps the edit and names the gap, its owner and the restart condition")
        val stopped = messages.find(_.contains("Session reconstruction assessment")).getOrElse(fail(messages.mkString("; ")))
        messages.size should be > 1
        stopped should include ("RecordedWithoutProof")
        stopped should include ("Next response: ReviewOnly")
        stopped should include ("Recovery stopped: SourceEdits")
        stopped should include ("value.txt")
        stopped should include ("Owner: the author of these edits")
        stopped should include ("Explicit restart: possible, and never started automatically")
        Files.readString(source) shouldBe "Unfinished local edit\n"
        saved(episode, session) shouldBe before
        Files.writeString(source, "Repaired boundary\n")
      }
      review_episode(root, acknowledgement = interrupted("goal-recovery-prepared")) { episode =>
        When("P37-03-AC-04: the process ends before the recovery is saved")
        refusal(episode, session)
        Then("nothing is saved")
        saved(episode, session) shouldBe before
      }
      review_episode(root, acknowledgement = interrupted("goal-recovery-saved")) { episode =>
        When("the process ends after the recovery is saved and before the review is assigned")
        refusal(episode, session)
        Then("one recovery is retained")
        recoveries(episode, session) shouldBe 1
      }
      review_episode(root) { episode =>
        val head = episode.observation().head
        When("ordinary Advance continues after the restart")
        val again = episode.advance(session)
        Then("only the review is assigned, with the same generation and repair history")
        again.kind shouldBe "Request"
        again.work.map(_.kind) shouldBe Some("ReviewStep")
        again.work.flatMap(_.stepIdentity) shouldBe Some("step-1")
        again.issuedWorkContext.get.continuationId should not be review.issuedWorkContext.get.continuationId
        episode.generation(again) shouldBe generation
        again.repairProgress shouldBe review.repairProgress
        again.human shouldBe None
        recoveries(episode, session) shouldBe 1
        review_executions(root) shouldBe executions
        episode.advance(session).issuedWorkContext.get.continuationId shouldBe again.issuedWorkContext.get.continuationId
        When("the repeated review accepts the same candidate")
        episode.authorizeReviewed(again, episode.review(again, "accept", "repeated-review"), "repeated-authority")
        val next = episode.advance(session)
        Then("the Step is committed once and the next Step follows")
        next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        episode.observation().head should not be head
        review_executions(root) shouldBe executions
      }
    }

    "keep readable evidence when only host settings changed" in new DamagedSession {
      Given("P37-03-AC-02 and AC-07: readable checks and a readable review that asked for a repair")
      val root = new_review_root("recovery-changed-setting")
      var before = ""
      review_episode(root, initialize = true) { episode =>
        session = episode.start()
        episode.complete(episode.advance(session), "First boundary\n", "first-implementation")
        episode.review(episode.advance(session), "repair", "first-review")
        before = saved(episode, session)
      }
      writeDocuments(root)
      val executions = review_executions(root)
      registrationChanged = true
      review_episode(root) { episode =>
        When("the registration of the check changes and ordinary Advance refuses the replay")
        val messages = refusal(episode, session)
        Then("no recovery is saved and the owner of the original refusal is named")
        val stopped = messages.find(_.contains("Recovery stopped")).getOrElse(fail(messages.mkString("; ")))
        stopped should include ("Recovery stopped: NotDamaged")
        stopped should include ("Owner: the owner of the original refusal")
        saved(episode, session) shouldBe before
        review_executions(root) shouldBe executions
      }
      registrationChanged = false
      val selection = "id LIKE '%ordered-validation_3A%_3Avalidation@1'"
      val receipt = replaceRecord(root, "replaced fixture record", "mechanicalPayload", selection)
      replaceRecord(root, receipt + " " * 20000, "mechanicalPayload", selection)
      limitedEpisode(root, 12000) { episode =>
        When("the receipt limit is lowered below the size of the readable check record")
        val messages = refusal(episode, session)
        Then("the record is still not damaged")
        messages.exists(_.contains("Recovery stopped: NotDamaged")) shouldBe true
        saved(episode, session) shouldBe before
        review_executions(root) shouldBe executions
      }
      review_episode(root) { episode =>
        When("the settings are restored")
        val repair = episode.advance(session)
        Then("the retained review still leads to its repair, without another check or review")
        repair.work.map(_.kind) shouldBe Some("RepairStep")
        recoveries(episode, session) shouldBe 0
        review_executions(root) shouldBe executions
      }
    }

    "give concurrent callers one recovery and one assignment" in new DamagedSession {
      Given("P37-03-AC-04: a damaged review, and a second Advance that runs while the first prepares its recovery")
      val root = new_review_root("recovery-concurrent")
      var reviewed = Option.empty[V.GoalPhaseAdvanceResult]
      review_episode(root, initialize = true) { episode => reviewed = Some(acceptFirst(episode, authorize = false)) }
      writeDocuments(root)
      damageReview(root, reviewed.get)
      var current = Option.empty[ReviewEpisode]
      var nested = Option.empty[V.GoalPhaseAdvanceResult]
      review_episode(root, acknowledgement = Some { point =>
        if (point == "goal-recovery-prepared") current.foreach { episode =>
          current = None
          nested = Some(episode.advance(session))
        }
        Consequence.unit
      }) { episode =>
        current = Some(episode)
        When("both calls finish")
        val outer = episode.advance(session)
        Then("they return the same review and one saved recovery")
        outer.work.map(_.kind) shouldBe Some("ReviewStep")
        nested.map(_.issuedWorkContext.get.continuationId) shouldBe Some(outer.issuedWorkContext.get.continuationId)
        recoveries(episode, session) shouldBe 1
      }
    }

    "run lost checks again once and stop before the recovery costs more than a restart" in new DamagedSession {
      Given("P37-03-AC-02, AC-03 and AC-07: an accepted Step whose check result is damaged")
      val root = new_review_root("recovery-checks")
      review_episode(root, initialize = true) { episode => acceptFirst(episode, authorize = false) }
      writeDocuments(root)
      def _damage_(selection: String): Unit = {
        replaceRecord(root, "damaged fixture record", "mechanicalPayload", "id LIKE '%ordered-validation_3A" + selection + "_3Avalidation@1'")
        ()
      }
      _damage_("%")
      var source = ""
      var before = ""
      review_episode(root) { episode =>
        When("ordinary Advance continues with costs that were never recorded")
        val again = episode.advance(session)
        Then("the checks run once more and a new review follows")
        again.work.map(_.kind) shouldBe Some("ReviewStep")
        again.message should include ("RunChecks for step-1")
        review_executions(root).size shouldBe 2
        episode.review(again, "accept", "second-review")
        val history = episode.current(session).history
        source = history.find(_.causation.value.startsWith(G.recoveryCause)).get.revision.value.toString
        before = saved(episode, session)
      }
      _damage_(source)
      review_episode(root) { episode =>
        When("the repeated result is damaged as well")
        val refusals = Vector(refusal(episode, session), refusal(episode, session)).map(messages =>
          messages.find(_.contains("Recovery stopped")).getOrElse(fail(messages.mkString("; "))))
        Then("the comparison is returned each time, and nothing runs or changes")
        refusals.distinct.size shouldBe 1
        refusals.head should include ("Recovery stopped: Disproportionate")
        refusals.head should include ("Recovery effort: 0 work items, 2 checks, 2 reviews, seconds not recorded")
        refusals.head should include ("Restart effort: 1 work items, 1 checks, 1 reviews")
        refusals.head should include ("step-2-item=Outstanding")
        refusals.head should include ("Explicit restart: possible")
        saved(episode, session) shouldBe before
        review_executions(root).size shouldBe 2
      }
    }

    "run the lost check of the whole Phase again on a host that declares a publication target" in new DamagedSession {
      Given("P37-05-AC-03: two closed Steps and a damaged Phase check that ended the Session, on a host with the shipped publication target")
      val root = new_review_root("recovery-phase-check")
      val publication = Map("sm-workflow.local-publication" -> Json.obj("storeName" -> Json.fromString("workflow"),
        "collection" -> Json.fromString("smworkflow-local-entity_collection-ec1_10_smworkflow_5_local_17_local_publication-0-stable"),
        "targets" -> Json.arr(Json.obj("identity" -> Json.fromString("repository"), "component" -> Json.fromString("repository"),
          "workspace" -> Json.fromString("sm-workflow-repository")))).noSpaces)
      var admitted = 0
      withRecoveryEpisode(root, initialize = true, acknowledgement = Some { point =>
        if (point == "goal-checks-admitted") admitted += 1
        if (admitted == 3) Consequence.stateConflict("Specification-owned interruption after the Phase check") else Consequence.unit
      }, additionalParameters = publication ++ Map(ThreeWorkflowRuntimeParameters.plannedStepCommits.name -> "true")) { native =>
        val episode = new ReviewEpisode(native)
        acceptFirst(episode, authorize = false)
        episode.complete(episode.advance(session), "Second accepted boundary\n", "second-implementation")
        val review = episode.advance(session)
        review.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        episode.review(review, "accept", "second-review")
        refusal(episode, session) should not be empty
        episode.current(session).currentProgression.map(_.value) shouldBe Some("phase.PhaseReview")
      }
      val commits = git(root, "rev-list", "--reverse", "HEAD").linesIterator.toVector.takeRight(2)
      writeDocuments(root)
      val executions = review_executions(root).size
      val checked = "id LIKE '%ordered-validation%3Avalidation@1' AND rowid = (SELECT MAX(rowid) FROM continuations " +
        "WHERE id LIKE '%ordered-validation%3Avalidation@1')"
      replaceRecord(root, "damaged fixture record", "mechanicalPayload", checked) should include ("phase:phase-2")
      withRecoveryEpisode(root, additionalParameters = publication) { native =>
        val episode = new ReviewEpisode(native)
        When("ordinary Advance continues")
        val again = episode.advance(session)
        Then("only the check of the whole Phase runs once more, and its review is assigned again")
        again.work.map(_.kind) shouldBe Some("ReviewPhase")
        again.message should include ("RunChecks for phase-2")
        review_executions(root).size shouldBe executions + 1
        And("both Step commits stay, and one recovery is saved")
        again.work.get.completed.map(_.commit.identity) shouldBe commits
        git(root, "rev-parse", "HEAD") shouldBe commits.last
        recoveries(episode, session) shouldBe 1
      }
    }

    "derive the same next obligation with an intact, a trailing and no Session record" in new DamagedSession {
      Given("P37-05-AC-01: a committed first Step, recorded in the checklist, and a Session that ended right after its commit")
      val root = new_review_root("recovery-equal-evidence")
      review_episode(root, initialize = true, acknowledgement = interrupted("goal-step-commit-recorded:step-1")) { episode =>
        acceptFirst(episode)
        refusal(episode, session) should not be empty
      }
      val store = root.resolve("operation.sqlite")
      val intact = Files.readAllBytes(store)
      val executions = review_executions(root)
      writeDocuments(root, checked = true)
      val evidence = Vector(R.Proof.Check -> "retained-check", R.Proof.Review -> "first-review").map((proof, reference) =>
        R.Fact("step-1", proof, R.FactState.Verified, ContextReference(reference, "1")))
      val next = scala.collection.mutable.ArrayBuffer.empty[String]
      def _absent_(episode: ReviewEpisode, facts: Vector[R.Fact]): R.Assessment = {
        var assessed = Option.empty[R.Assessment]
        episode.native.prepare(call => G.absentC(call.core, "phase-2", "docs/phase/phase-2.md",
          "docs/phase/phase-2-checklist.md", facts).map { value => assessed = Some(value); () })
        assessed.get
      }

      When("the intact Session advances")
      review_episode(root) { episode => next += episode.advance(session).work.flatMap(_.stepIdentity).get }
      When("the readable record of the same Session ends before the commit that Git shows")
      Files.write(store, intact)
      damageClosure(root)
      review_episode(root) { episode => next += episode.advance(session).work.flatMap(_.stepIdentity).get }
      When("no Session record exists and the owner supplies the same check and review")
      Files.write(store, intact)
      removeSession(root, session)
      val retainedrows = rows(root)
      review_episode(root) { episode =>
        val observed = episode.observation()
        val commit = observed.head
        episode.native.prepare(call => RepositorySyncManagedGitObservation.commitC(call.core, commit).map { value =>
          val checklist = root.resolve("repository/docs/phase/phase-2-checklist.md")
          Files.writeString(checklist, Files.readString(checklist) + "\n```sm-workflow-progress\n" +
            GoalPhaseDocumentProgress.Projection("phase-2", Vector(GoalPhaseDocumentProgress.Step("step-1", Vector("step-1-item"),
              O.Commit(value.identity, value.parents.head, value.tree), "first-review"))).asJson.noSpaces + "\n```\n")
          ()
        })
        val complete = _absent_(episode, evidence)
        next += complete.earliest.get.obligation.scope
        Then("all three select the second Step")
        next.toVector shouldBe Vector("step-2", "step-2", "step-2")
        complete.completedEffects shouldBe Vector(R.commitReference(commit))

        When("the evidence of one check is missing")
        val unchecked = _absent_(episode, evidence.filterNot(_.proof == R.Proof.Check))
        Then("only that check is selected, and its review and commit stay")
        unchecked.earliest.map(_.obligation.scope) shouldBe Some("step-1")
        unchecked.earliest.map(_.uncovered) shouldBe Some(Vector(R.Proof.Check))
        unchecked.response(unchecked.earliest.get) shouldBe R.Response.RunChecks

        When("evidence claims a commit that Git does not prove")
        val claimed = _absent_(episode, Vector(R.Fact("step-2", R.Proof.Commit, R.FactState.Verified, ContextReference("claimed", "1"))))
        Then("the claim is not counted")
        claimed.items.find(_.obligation.scope == "step-2").get.uncovered should contain (R.Proof.Commit)

        When("P37-05-AC-01: ordinary Advance is called for the absent Session, twice")
        val messages = refusal(episode, session)
        val output = Vector(printed(episode, session), printed(episode, session))
        Then("the refusal names the gap, and the first printed cause already contains the assessment")
        messages.last should include ("Retained mechanical instance is absent")
        output.distinct.size shouldBe 1
        output.head should include ("Retained mechanical instance is absent")
        output.head should include ("no record of Session " + session + " exists in this store")
        output.head should include ("Earliest unmet obligation: step-1-item")
        output.head should include ("step-1-item=Outstanding without Check/Review")
        output.head should include ("Completed effects to keep: " + R.commitReference(commit).identity)
        output.head should include ("Recovery stopped: AbsentSession")
        output.head should include ("Explicit restart: only after")
        When("ordinary Advance is called with a Session id that this store never held")
        val unknown = printed(episode, "foreign-instance")
        Then("its own refusal stays, with the assessment of the same documents and Git")
        unknown should include ("no actual native ordered Start")
        unknown should include ("no record of Session foreign-instance exists in this store")
        unknown should include ("Recovery stopped: AbsentSession")
        When("the runtime of the installed command receives the same calls")
        val selected = installed(episode, session)
        Then("it reaches the same handler and prints the same assessment")
        selected should include ("Retained mechanical instance is absent")
        selected should include ("no record of Session " + session + " exists in this store")
        selected should include ("The host selects phase-2")
        selected should include ("Recovery stopped: AbsentSession")
        installed(episode, "foreign-instance") should include ("Recovery stopped: AbsentSession")
        And("no Session, record, check, commit or source changes")
        rows(root) shouldBe retainedrows
        episode.observation().head shouldBe commit
        review_executions(root) shouldBe executions
      }
    }

    "print the reason of a stopped recovery with the first cause" in new DamagedSession {
      Given("P37-05-AC-04: a damaged review and an unfinished edit of the checked source")
      val root = new_review_root("recovery-printed-reason")
      var reviewed = Option.empty[V.GoalPhaseAdvanceResult]
      review_episode(root, initialize = true) { episode => reviewed = Some(acceptFirst(episode, authorize = false)) }
      writeDocuments(root)
      damageReview(root, reviewed.get)
      val source = root.resolve("repository/value.txt")
      val checked = Files.readString(source)
      review_episode(root) { episode =>
        Files.writeString(source, "Unfinished local edit\n")
        When("a command prints the refusal of ordinary Advance")
        val output = printed(episode, session)
        Then("the text names the stop reason, its owner and the restart condition")
        output should include ("Recovery stopped: SourceEdits")
        output should include ("Owner: the author of these edits")
        output should include ("Explicit restart: possible")
        When("the edit is finished elsewhere and the checked source is back")
        Files.writeString(source, checked)
        Then("the same Session assigns the lost review again")
        episode.advance(session).work.map(_.kind) shouldBe Some("ReviewStep")
      }
    }
  }
}
