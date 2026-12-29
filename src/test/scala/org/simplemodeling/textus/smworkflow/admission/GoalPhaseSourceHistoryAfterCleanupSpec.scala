package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseNativeScalaCleanup as C
import GoalPhaseSourceHistoryRecovery as R
import SplitPhaseExplicitPartitionFixture.take

/** A source-history effect that stops after the Scala cleanup of the same inspection.
  * @since   Dec. 29, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseSourceHistoryAfterCleanupSpec extends AnyWordSpec with NativeGoalSourceHistoryCliFixture {
  private val _prefix = "ordered-candidate:"
  private val _history = _prefix + "source-history-intent-0"
  private val _steps = Vector("scala-cleanup:scalafix:0:preview-", "scala-cleanup:scalafix:1:apply-",
    "scala-cleanup:scalafix:zero-batch-", "scala-cleanup:semantic-compile:7:compile:", "scala-cleanup:scalafix-imports:0:preview-")
  private val _cleanup: Gen[Vector[String]] = Gen.listOf(Gen.oneOf(_steps)).map(_.toVector.flatMap(step =>
    Vector(_prefix + step + "intent", _prefix + step + "result")))

  private def _hold(property: Prop): Unit = {
    val result = Test.check(Test.Parameters.default.withMinSuccessfulTests(60), property)
    withClue(result.status.toString) { result.passed shouldBe true }
  }
  private def _append(from: InstanceRecord, cause: String): InstanceRecord =
    take(from.appendC(from.revision, GoalPhaseNativeRun.history(from, "phase.InspectCandidate", cause)))
  private lazy val _source: InstanceRecord = {
    val definition = take(GoalPhaseRuntimeCatalog.loadC()).definition
    val empty = take(InstanceRecord(InstanceIdentity("session"), definition, InstanceRevision(0), Lifecycle.NotStarted, None,
      CorrelationReference("correlation"), CausationReference("start"), None, None, None, Vector.empty).validateC)
    _append(empty, "ordered-submit:implementation")
  }
  private lazy val _inspected: InstanceRecord = _append(_source, _prefix + "inspection")
  private def _after(causes: Vector[String]): InstanceRecord = causes.foldLeft(_inspected)(_append)

  "An inspection that stopped" should {
    "belong to the source-history owner after any finished cleanup" in {
      _hold(Prop.forAll(_cleanup) { cleanup =>
        Given("a cleanup in which every step has its result, and then the first source-history effect without one")
        val finished = _after(cleanup)
        val current = _append(finished, _history)
        When("the owner of the stopped effect is sought")
        val inside = C.stoppedInside(_source, current)
        val prepared = take(C.finishedAfterC(current, _inspected))
        Then("it is not the cleanup, and the effect directly follows the record that is found")
        inside shouldBe false
        prepared shouldBe finished
        take(GoalPhaseNativeHistory.nextC(current, prepared)).map(_.causation.value) shouldBe Some(_history)
        true
      })
    }

    "stay with the cleanup when one of its steps has no result, or when no other effect followed" in {
      _hold(Prop.forAll(_cleanup.suchThat(_.nonEmpty), Gen.posNum[Int]) { (cleanup, choice) =>
        Given("the same cleanup without one of its results, and the finished cleanup alone")
        val missing = cleanup.patch((choice % (cleanup.size / 2)) * 2 + 1, Nil, 1)
        val broken = _after(missing :+ _history)
        val alone = _after(cleanup)
        When("both are examined")
        Then("neither reaches the source-history recovery, and the missing result is refused")
        C.stoppedInside(_source, broken) shouldBe true
        C.finishedAfterC(broken, _inspected).isSuccess shouldBe false
        C.stoppedInside(_source, alone) shouldBe true
        true
      })
    }

    "keep its owner when later inspections have cleanups of their own" in {
      _hold(Prop.forAll(_cleanup.suchThat(_.nonEmpty), _cleanup, Gen.oneOf(true, false)) { (cleanup, later, finished) =>
        Given("an inspection that stopped at its source history, a recovery, and a later inspection with a cleanup")
        val recovery = Vector("ordered-source-history-automatic:selected", _prefix + "inspection", _prefix + "source-history-intent-0",
          _prefix + "source-history-result-0", _prefix + "candidate", "ordered-submit:repair", _prefix + "inspection")
        val first = if (finished) cleanup else cleanup.dropRight(1)
        val current = _after((first :+ _history) ++ recovery ++ later :+ _history)
        When("the owner of the first stopped effect is sought")
        val inside = C.stoppedInside(_source, current)
        Then("only the cleanup of the first inspection decides")
        inside shouldBe !finished
        true
      })
    }

    "stay with a cleanup that ran after the source history" in {
      Given("a formatter step that has no result, after a source-history effect")
      val current = _after(Vector(_prefix + _steps.head + "intent", _prefix + _steps.head + "result", _history,
        _prefix + "source-history-result-0", _prefix + "scala-cleanup:scalafmt:0:apply-intent"))
      When("the owner of the stopped effect is sought")
      Then("it is the cleanup")
      C.stoppedInside(_source, current) shouldBe true
    }
  }

  "A recovery target" should {
    "admit whole cleanup steps before the source history, and no other distance" in {
      Given("a complete target with two finished source-history effects")
      val path = "src/main/scala/Example.scala"
      val target = SourceHistoryNormalizationSpecificationFixture.target(path, enabledSettings(ruleKey),
        take(WorkflowSourceHistoryRule.decodeC(enabledSettings(ruleKey))).identity, prefixSize = 2, pending = false).recovery
      def _shifted_(distance: Int): R.RecoveryTarget = {
        def _add_(value: String) = (BigInt(value) + distance).toString
        target.copy(intentRecordRevision = _add_(target.intentRecordRevision), frontierRevision = _add_(target.frontierRevision),
          completedPrefix = target.completedPrefix.map(entry => entry.copy(
            intentRecordRevision = _add_(entry.intentRecordRevision), resultRecordRevision = _add_(entry.resultRecordRevision))))
      }
      When("its records move by a number of revisions")
      Then("an even and positive number is valid, because each cleanup step has two records")
      R.validTarget(target) shouldBe true
      _hold(Prop.forAll(Gen.choose(0, 400)) { distance => R.validTarget(_shifted_(distance)) == (distance % 2 == 0) })
      R.validTarget(_shifted_(-2)) shouldBe false
      And("a gap between the source-history effects is refused")
      val moved = _shifted_(2)
      R.validTarget(moved.copy(completedPrefix = target.completedPrefix)) shouldBe false
    }
  }
}
