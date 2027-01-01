package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.{ContextReference, WorkflowInstanceRecordJsonV1}
import org.goldenport.protocol.Property
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseOrderedProgression as O
import NativeSemanticResultProjection.{correctionC, rejectedPrefix}
import SplitPhaseExplicitPartitionFixture.take

/** Correction of a refused submission against its original issued work.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseSubmissionCorrectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _business(outcome: String, summary: String): Json = Json.obj("outcome" -> Json.fromString(outcome),
    "summary" -> Json.fromString(summary), "findings" -> Json.arr())
  private def _envelope(work: String, result: Json): String = Json.obj(
    "schemaVersion" -> Json.fromString("sm-workflow.public-worker-return.v1"),
    "resultType" -> Json.fromString("GoalPhaseWorkResult"), "workResource" -> Json.fromString(work),
    "result" -> result).noSpaces

  private trait CorrectedSession extends GoalPhaseStepReviewRequestFixture {
    override protected def recoveryStrategyFixture: Boolean = true
    override protected def _recovery_plan: O.Plan = {
      val selected = super._recovery_plan
      selected.copy(steps = selected.steps.take(2).map(_.copy(actionPolicy = None)))
    }
    protected def submit(episode: ReviewEpisode, request: V.GoalPhaseAdvanceResult, outcome: String, summary: String,
      rejected: Vector[String] = Vector.empty): Consequence[org.goldenport.protocol.operation.OperationResponse] = {
      val reference = V.WorkflowArtifactReference("corrected-implementation", "1")
      val result = V.GoalPhaseWorkResult(outcome, summary, Vector.empty, None, None, None, None, None, None, None, None,
        dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
      val evidence = V.WorkflowExecutionEvidence(reference +: rejected.map(value =>
        V.WorkflowArtifactReference(rejectedPrefix + value, "1")), Some("fixture-worker"), None, None)
      episode.native.call(request.submitOperation.get, List(Property("sessionId", request.submitSessionId.get, None),
        Property("result", result.toRecord(), None), Property("resultReference", reference.toRecord(), None),
        Property("executionEvidence", evidence.toRecord(), None)))
    }
    protected def record(episode: ReviewEpisode, session: String): String =
      take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session)))
    /** Saved continuation rows that contain every given text. */
    protected def savedRows(root: Path, texts: Vector[String]): Int = {
      val connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("operation.sqlite"))
      try {
        val statement = connection.createStatement()
        try {
          val rows = statement.executeQuery("SELECT * FROM continuations")
          val columns = rows.getMetaData.getColumnCount
          var count = 0
          while (rows.next()) {
            val content = (1 to columns).flatMap(index => Option(rows.getString(index))).mkString("\n")
            if (texts.forall(content.contains(_))) count += 1
          }
          count
        } finally statement.close()
      } finally connection.close()
    }
  }

  "A corrected submission" should {
    "replace a refused result of the same issued work exactly once" in new CorrectedSession {
      Given("P37-02-AC-05: a real assigned implementation whose first result was refused")
      val root = new_review_root("submission-correction")
      review_episode(root, initialize = true) { episode =>
        val session = episode.start()
        val request = episode.advance(session)
        var work = ""
        episode.native.prepare(call => WorkflowRetainedWork.confirmedC(request.issuedWorkContext.get, call.core)
          .map(value => { work = value.resource; () }))
        Files.writeString(root.resolve("repository/value.txt"), "Corrected boundary\n")
        def _file_(name: String, text: String): String =
          Files.writeString(root.resolve(name), text).toUri.toString
        val refusedfile = _file_("refused.json", _envelope(work, _business("accept", "Implementation is complete")))
        val before = record(episode, session)
        submit(episode, request, "accept", "Implementation is complete").isSuccess shouldBe false
        record(episode, session) shouldBe before

        When("a correction names a missing, crossed or identical refused result")
        val crossedfile = _file_("crossed.json", _envelope(work + "x", _business("accept", "Implementation is complete")))
        val samefile = _file_("same.json", _envelope(work, _business("completed", "Implementation is complete")))
        val fabricated = Vector(root.resolve("absent.json").toUri.toString, crossedfile, samefile)
          .map(value => submit(episode, request, "completed", "Implementation is complete", Vector(value)))
        Then("each is refused and the Session keeps its assignment")
        fabricated.map(_.isSuccess) shouldBe Vector(false, false, false)
        record(episode, session) shouldBe before

        When("the corrected result names the actual refused one")
        val revision = episode.current(session).revision.value
        take(submit(episode, request, "completed", "Implementation is complete", Vector(refusedfile)))
        Then("one effective result is saved with the references of both versions")
        val accepted = record(episode, session)
        episode.current(session).revision.value should be > revision
        savedRows(root, Vector("corrected-implementation", refusedfile)) should be >= 1
        Files.readString(root.resolve("refused.json")) should include ("\"accept\"")

        When("the same correction is repeated, and a different late one is submitted")
        submit(episode, request, "completed", "Implementation is complete", Vector(refusedfile))
        val late = submit(episode, request, "completed", "A different late result", Vector(refusedfile))
        Then("the accepted work is neither duplicated nor overwritten")
        late.isSuccess shouldBe false
        record(episode, session) shouldBe accepted

        When("the ordinary checks finish")
        val review = episode.advance(session)
        Then("the first review follows without a second worker or a counted repair")
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        review.work.flatMap(_.stepIdentity) shouldBe Some("step-1")
        episode.generation(review) shouldBe 1L
        review_executions(root).size shouldBe 1

        Given("P37-02-AC-06: the review finds that the Step needs more implementation")
        episode.review(review, "repair", "first-review")
        When("ordinary Advance continues")
        val repair = episode.advance(session)
        Then("the work returns to its owning Step and the finding stays open")
        repair.work.map(_.kind) shouldBe Some("RepairStep")
        repair.work.flatMap(_.stepIdentity) shouldBe Some("step-1")
        var open = Vector.empty[GoalPhaseFixIssues.Issue]
        episode.native.prepare(call => call.goalWorkC(
          org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity(session)).map { value =>
            open = value.current.asInstanceOf[org.goldenport.cncf.workflow.WorkflowProtocolV1.WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]]
              .request.input.get.value.issues.toVector.flatMap(_.issues)
            ()
          })
        open.map(issue => (issue.step, issue.status)) shouldBe Vector("step-1" -> "OPEN")
      }
    }

    "accept a malformed refused result but no unrelated artifact" in {
      Given("P37-02-AC-05: refused artifacts of one issued work")
      val work = WorkflowRetainedWork.resourcePrefix + "selected"
      val submitted = GoalPhaseNativeWork.Result("completed", "Corrected", Vector.empty)
      val file = "file:///refused.json"
      def _correct_(text: String, resource: String = file): Consequence[Unit] = correctionC(work,
        Vector(ContextReference("ordinary-evidence", "1"), ContextReference(rejectedPrefix + resource, "1")), submitted,
        _ => Consequence.success(text))
      When("the refused business value is invalid, or the artifact is not a refused result of this work")
      val malformed = _correct_(_envelope(work, Json.obj("outcome" -> Json.fromInt(1))))
      val refused = Vector(_correct_("{"), _correct_(_business("accept", "No envelope").noSpaces),
        _correct_(_envelope(work + "other", _business("accept", "Other work"))),
        _correct_(_envelope(work, _business("completed", "Corrected"))),
        _correct_(_envelope(work, _business("accept", "Remote")), "https://example.invalid/refused.json"))
      Then("only the invalid result of the same work is corrected")
      malformed.isSuccess shouldBe true
      refused.map(_.isSuccess).distinct shouldBe Vector(false)
      And("an ordinary submission needs no refused result")
      correctionC(work, Vector(ContextReference("ordinary-evidence", "1")), submitted,
        _ => Consequence.stateConflict("nothing may be read")).isSuccess shouldBe true
    }
  }
}
