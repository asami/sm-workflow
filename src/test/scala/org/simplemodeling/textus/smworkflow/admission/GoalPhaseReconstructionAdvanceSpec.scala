package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.WorkflowInstanceRecordJsonV1
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseObligationReconstruction as G
import GoalPhaseOrderedProgression as O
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
  /** Reopens the Session with a lower limit for the size of one saved receipt. */
  protected def limitedEpisode(root: Path, bytes: Int)(task: ReviewEpisode => Unit): Unit =
    withRecoveryEpisode(root, additionalParameters = Map("workflow.mechanical-receipt.max-bytes" -> bytes.toString))(native =>
      task(new ReviewEpisode(native)))
  protected def interrupted(point: String): Option[String => Consequence[Unit]] = Some(actual =>
    if (actual == point) Consequence.stateConflict("Specification-owned interruption at " + point) else Consequence.unit)
}

/** Automatic continuation of a damaged Session on ordinary Advance.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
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

  "Ordinary Advance over damaged history" should {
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
  }
}
