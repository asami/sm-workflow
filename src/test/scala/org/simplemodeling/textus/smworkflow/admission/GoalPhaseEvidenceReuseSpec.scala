package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.file.{Files, Path}
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination, SbtTarget}
import org.goldenport.cncf.workflow.WorkflowInstanceRecordJsonV1
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workspace.WorkspaceId
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseNativeValidation as N
import GoalPhaseOrderedProgression as O
import SplitPhaseExplicitPartitionFixture.take
import WorkflowSbtValidation.{Facts, Kind, Outcome}

/** Reuse of check and review evidence after management data, the Plan or a check
  * changed. One case uses a real Session; the others use typed retained facts.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseEvidenceReuseSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _candidate = O.Snapshot("a" * 40, "b" * 40)
  private val _compile = N.Check("compile", 1, Kind.Compile)
  private val _format = N.Check("format", 2, Kind.FixCheck)
  private val _suite = N.Check("suite", 3, Kind.Test)
  private val _added = N.Check("added-suite", 4, Kind.Test)
  private def _program(check: N.Check): String = check.identity + "-program"
  private def _receipt(check: N.Check, passed: Boolean = true): RepositorySyncNativeMergeValidation.Receipt = {
    val empty = ProcessExecutionCapture(Vector.empty, 0L, false)
    val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(if (passed) 0 else 1), empty, empty,
      Vector.empty, 1L, _program(check))
    RepositorySyncNativeMergeValidation.Receipt(check.identity, WorkflowSbtCapture.termination(process),
      WorkflowSbtCapture.exitCode(process), "", "",
      Some(Facts(check.kind, if (passed) Outcome.Succeeded else Outcome.Failed, None, None)), Some(process))
  }
  private val _record: InstanceRecord = take(InstanceRecord(InstanceIdentity("reuse-session"),
    take(GoalPhaseRuntimeCatalog.loadC()).definition, InstanceRevision(0), Lifecycle.NotStarted, None,
    CorrelationReference("reuse"), CausationReference("start"), None, None, None, Vector.empty).validateC)
  /** The first checks passed. The next one failed when failed is true. */
  private def _source(checks: Vector[N.Check], passed: Int, failed: Boolean = false): N.Saved = {
    val receipts = checks.take(passed).map(_receipt(_)) ++
      Option.when(failed)(checks(passed)).map(_receipt(_, passed = false))
    N.Saved(_record, N.Payload("4", "step-1", _candidate, checks, receipts, Some(if (failed) "failed" else "passed")))
  }
  private def _current(checks: Vector[N.Check], candidate: O.Snapshot = _candidate): N.Payload =
    N.Payload("9", "step-1", candidate, checks, Vector.empty, None)
  private def _carried(source: N.Saved, checks: Vector[N.Check]): Vector[String] =
    take(N.reconstructionPrefixC(source, _current(checks))).receipts.map(_.identity)

  private trait ReviewedSession extends GoalPhaseStepReviewRequestFixture {
    override protected def recoveryStrategyFixture: Boolean = true
    override protected def _recovery_plan: O.Plan = {
      val selected = super._recovery_plan
      selected.copy(steps = selected.steps.take(2).map(_.copy(actionPolicy = None)))
    }
  }

  "Reuse of retained evidence" should {
    "carry exactly the unchanged successes before the first changed check" in {
      Given("P37-02-AC-04: any number of successful checks, one changed definition and any added checks")
      val property = Prop.forAll(Gen.choose(1, 6), Gen.choose(0, 6), Gen.choose(0, 3)) { (size, changed, added) =>
        val checks = Vector.range(1, size + 1).map(index => N.Check("check-" + index, index, Kind.Compile))
        val additions = Vector.range(size + 1, size + added + 1).map(index => N.Check("check-" + index, index, Kind.Compile))
        val current = checks.zipWithIndex.map { case (check, index) =>
          if (index == changed) check.copy(kind = Kind.Test) else check } ++ additions
        _carried(_source(checks, size), current) == checks.take(changed.min(size)).map(_.identity)
      }
      When("the retained successes are matched with the current selection")
      val checked = Test.check(Test.Parameters.default, property)
      Then("only the checks from the first difference run again")
      checked.passed shouldBe true
    }

    "keep successful checks when a FixCheck is removed or a later check failed" in {
      Given("P37-02-AC-03: a FixCheck between two successes, and one that failed after a success")
      val between = _source(Vector(_compile, _format, _suite), 3)
      val failed = _source(Vector(_compile, _format, _suite), 1, failed = true)
      val last = _source(Vector(_compile, _suite, _format), 2, failed = true)
      When("the strategy revision no longer selects the FixCheck")
      val results = Vector(between, failed, last).map(_carried(_, Vector(_compile, _suite)))
      Then("every success is kept and only a check that never succeeded remains")
      results shouldBe Vector(Vector("compile", "suite"), Vector("compile"), Vector("compile", "suite"))
      N.mayRunCheck(take(N.reconstructionPrefixC(failed, _current(Vector(_compile, _suite)))).receipts,
        Vector(_compile, _suite), 1) shouldBe true
    }

    "run only an added suite or a changed check and never reuse another candidate" in {
      Given("P37-02-AC-04: two successful checks of one candidate")
      val source = _source(Vector(_compile, _suite), 2)
      When("a suite is added, the suite is redefined, or the first check is redefined")
      val added = _carried(source, Vector(_compile, _suite, _added))
      val redefined = _carried(source, Vector(_compile, _suite.copy(ordinal = 7)))
      val first = _carried(source, Vector(_compile.copy(ordinal = 7), _suite))
      Then("the unchanged checks before the difference are carried")
      Vector(added, redefined, first) shouldBe Vector(Vector("compile", "suite"), Vector("compile"), Vector.empty)
      And("equal check names of another candidate or Step prove nothing")
      N.reconstructionPrefixC(source, _current(Vector(_compile, _suite), O.Snapshot("a" * 40, "c" * 40))).isSuccess shouldBe false
      N.reconstructionPrefixC(source, _current(Vector(_compile, _suite)).copy(step = "step-2")).isSuccess shouldBe false
      And("a source without any success supplies nothing")
      N.reconstructionSource(_source(Vector(_compile, _suite), 0, failed = true)) shouldBe false
    }

    "carry a check only while its program is unchanged" in {
      Given("P37-02-AC-04: the registered programs of two carried checks")
      val source = _source(Vector(_compile, _suite), 2).payload
      def _row_(check: N.Check, program: String): Json = Json.obj("target" -> Json.fromString(check.workspaceIdentity),
        "operation" -> Json.fromString(check.kind.wire), "identity" -> Json.fromString(program))
      def _mismatch_(check: N.Check, programs: Vector[Json]): Option[String] = N.reconstructionMismatch(check,
        _receipt(check), SbtTarget(take(WorkspaceId.parseC(check.workspaceIdentity))), programs)
      When("one program is unchanged, replaced, missing or registered twice")
      val same = _mismatch_(_suite, Vector(_row_(_compile, "other"), _row_(_suite, _program(_suite))))
      val refused = Vector(Vector(_row_(_suite, "other")), Vector.empty,
        Vector(_row_(_suite, _program(_suite)), _row_(_suite, "other"))).map(_mismatch_(_suite, _))
      Then("only the unchanged program confirms the check, and the others say why they do not")
      same shouldBe None
      refused.foreach(_.getOrElse("") should include ("program changed or is unavailable for suite"))
      And("the carried run is cut before that check without losing the earlier one")
      N.carriedPrefix(source, 1).receipts.map(_.identity) shouldBe Vector("compile")
      N.carriedPrefix(source, 0).receipts shouldBe empty
    }

    "resume a real review after the regenerable workspace is removed" in new ReviewedSession {
      Given("P37-02-AC-01: a checked candidate that waits for its review, with generated files and notes")
      val root = new_review_root("evidence-reuse")
      val generated: Path = root.resolve("repository/target")
      var session = ""
      var issued = ""
      var before = ""
      review_episode(root, initialize = true) { episode =>
        session = episode.start()
        episode.complete(episode.advance(session), "First accepted boundary\n", "first-implementation")
        val review = episode.advance(session)
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        issued = review.issuedWorkContext.get.continuationId
        before = take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session)))
      }
      val executions = review_executions(root)
      Files.createDirectories(generated)
      Files.writeString(generated.resolve("intermediate-reasoning.txt"), "Specification-owned intermediate notes\n")
      _remove(generated)
      review_episode(root) { episode =>
        val observed = episode.observation()
        When("ordinary Advance continues the same Session")
        val resumed = episode.advance(session)
        Then("the same review is issued again without a question, a check or a new revision")
        resumed.issuedWorkContext.get.continuationId shouldBe issued
        take(WorkflowInstanceRecordJsonV1.encodeC(episode.current(session))) shouldBe before
        review_executions(root) shouldBe executions
        And("the source edits and the Git index are unchanged")
        episode.observation() shouldBe observed
        Files.readString(root.resolve("repository/value.txt")) shouldBe "First accepted boundary\n"
        When("the independent review accepts the candidate")
        episode.authorizeReviewed(resumed, episode.review(resumed, "accept", "first-review"), "first-authority")
        val next = episode.advance(session)
        Then("the Step closes with its original checks and the next Step starts")
        next.work.flatMap(_.stepIdentity) shouldBe Some("step-2")
        review_executions(root) shouldBe executions
      }
    }
  }

  private def _remove(directory: Path): Unit = {
    val files = Files.walk(directory)
    try files.sorted(java.util.Comparator.reverseOrder[Path]()).forEach(file => { Files.deleteIfExists(file); () })
    finally files.close()
  }
}
