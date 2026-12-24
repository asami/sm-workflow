package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.cncf.workflow.ContextReference
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowObligationReconstruction as R

/** The decision shared by every workflow owner, without any owner's storage.
  * @since   Dec. 24, 2026
  * @version Dec. 24, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowObligationReconstructionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _proofs = Vector(R.Proof.Check, R.Proof.Review, R.Proof.Commit)
  private def _obligation(step: Int, recorded: Option[Boolean] = None): R.Obligation = R.Obligation("item-" + step,
    "step-" + step, Vector.range(1, step).map("step-" + _), _proofs, recorded)
  private def _fact(step: Int, proof: R.Proof, state: R.FactState = R.FactState.Verified): R.Fact =
    R.Fact("step-" + step, proof, state, if (proof == R.Proof.Commit) R.commitReference("commit-" + step)
      else ContextReference("evidence-" + step + "-" + proof, "1"))
  private def _complete(step: Int): Vector[R.Fact] = _proofs.map(_fact(step, _))

  "Workflow obligation reconstruction" should {
    "select the earliest unmet obligation whatever the order of the facts" in {
      Given("a Plan of ordered Steps, any completed prefix, and one proof missing from the next Step")
      val property = Prop.forAll(Gen.choose(1, 6), Gen.choose(0, 5), Gen.oneOf(_proofs), Gen.long) { (size, done, missing, seed) =>
        val prefix = done.min(size - 1)
        val facts = Vector.range(1, prefix + 1).flatMap(_complete) ++ _complete(prefix + 1).filterNot(_.proof == missing)
        val obligations = Vector.range(1, size + 1).map(_obligation(_))
        val expected = R.assess(obligations, facts)
        val shuffled = R.assess(obligations, new scala.util.Random(seed).shuffle(facts ++ facts.take(2)))
        shuffled == expected && expected.earliest.map(_.obligation.identity).contains("item-" + (prefix + 1)) &&
          expected.earliest.exists(_.uncovered == Vector(missing)) &&
          expected.items.count(_.status == R.Status.Satisfied) == prefix
      }
      When("the same facts arrive in another order or more than once")
      val checked = Test.check(Test.Parameters.default, property)
      Then("the result is identical and names exactly the missing proof")
      checked.passed shouldBe true
    }

    "never accept recorded progress as proof" in {
      Given("one item recorded as done without evidence and one proven item that was never recorded")
      val obligations = Vector(_obligation(1, Some(false)), _obligation(2, Some(true)))
      When("only the first Step has verified facts")
      val assessment = R.assess(obligations, _complete(1))
      Then("each contradiction between record and proof keeps its own reason")
      assessment.items.map(_.status) shouldBe Vector(R.Status.Satisfied, R.Status.Outstanding)
      assessment.items.head.findings.map(_.reason) shouldBe Vector(R.Reason.ProvenButUnrecorded)
      assessment.items.last.findings.map(_.reason) shouldBe Vector(R.Reason.MissingProof, R.Reason.RecordedWithoutProof)
      assessment.completedEffects shouldBe Vector(R.commitReference("commit-1"))
    }

    "distinguish crossed changed unreadable failed and uncertain evidence" in {
      Given("the same Step with one unusable check fact of each kind")
      val expected = Vector(
        (R.FactState.CrossedWork, R.Status.Outstanding, R.Reason.CrossedWork),
        (R.FactState.ChangedPurpose, R.Status.Contradicted, R.Reason.ChangedPurpose),
        (R.FactState.Unreadable, R.Status.Unresolved, R.Reason.UnreadableEvidence),
        (R.FactState.Failed, R.Status.Outstanding, R.Reason.FailedProof),
        (R.FactState.Uncertain, R.Status.Unresolved, R.Reason.UncertainEffect))
      When("each fact is assessed beside a verified review and commit")
      val results = expected.map { case (state, _, _) =>
        R.assess(Vector(_obligation(1)), _complete(1).drop(1) :+ _fact(1, R.Proof.Check, state)) }
      Then("every kind has a distinct reason and none supplies the missing check")
      results.zip(expected).foreach { case (result, (_, status, reason)) =>
        result.items.head.status shouldBe status
        result.reasons should contain (reason)
        result.items.head.uncovered shouldBe Vector(R.Proof.Check)
      }
      And("only an unresolved effect or a changed purpose stops the common management decision")
      results.map(value => WorkflowManagementReconstruction.requireReconstructibleC(value.management).isSuccess) shouldBe
        Vector(true, false, false, true, false)
    }

    "ignore unusable evidence once an equivalent proof is verified" in {
      Given("a complete Step that also has an unreadable copy of its check")
      val facts = _complete(1) :+ _fact(1, R.Proof.Check, R.FactState.Unreadable)
      When("the obligation is assessed")
      val assessment = R.assess(Vector(_obligation(1, Some(true))), facts)
      Then("the readable proof satisfies it without a question")
      assessment.items.head.status shouldBe R.Status.Satisfied
      assessment.items.head.findings shouldBe empty
      assessment.earliest shouldBe None
    }

    "exclude facts of unrelated work" in {
      Given("complete facts that belong to a Step outside this Plan")
      val foreign = _complete(9)
      When("they are supplied with an unproven Step")
      val assessment = R.assess(Vector(_obligation(1)), foreign)
      Then("they stay listed as unrelated and prove nothing")
      assessment.unrelated.toSet shouldBe foreign.toSet
      assessment.items.head.uncovered shouldBe _proofs
      assessment.completedEffects shouldBe empty
    }

    "advise the least work that closes each gap" in {
      Given("P37-02-AC-02 and AC-06: one Step with each kind of gap")
      val obligations = Vector(_obligation(1))
      def _response_(facts: Vector[R.Fact], open: Vector[R.OpenFinding] = Vector.empty,
        works: Map[String, R.Work] = Map.empty): R.Response = {
        val assessment = R.assess(obligations, facts, open = open, works = works)
        assessment.response(assessment.items.head)
      }
      val check = _fact(1, R.Proof.Check)
      When("the review receipt, the checks, the work or nothing is missing")
      val missing = Vector(_response_(Vector(check)), _response_(Vector(_fact(1, R.Proof.Review))),
        _response_(Vector.empty), _response_(Vector.empty, works = Map("step-1" -> R.Work.Candidate)),
        _response_(_complete(1).dropRight(1)), _response_(_complete(1)))
      Then("only the missing part is requested")
      missing shouldBe Vector(R.Response.ReviewOnly, R.Response.RunChecks, R.Response.AssignWork, R.Response.RunChecks,
        R.Response.Close, R.Response.Continue)
      When("an effect is uncertain or unreadable, a proof failed, or the purpose changed")
      val stopped = Vector(R.FactState.Uncertain, R.FactState.Unreadable, R.FactState.Failed, R.FactState.ChangedPurpose)
        .map(state => _response_(_complete(1).dropRight(1) :+ _fact(1, R.Proof.Commit, state)))
      Then("an effect is observed before it is repeated")
      stopped shouldBe Vector(R.Response.ObserveEffect, R.Response.ObserveEffect, R.Response.Repair,
        R.Response.StopForChangedPurpose)
      When("a damaged record held only a check or a review")
      val lost = Vector(_response_(Vector(_fact(1, R.Proof.Check, R.FactState.Lost)), works = Map("step-1" -> R.Work.Candidate)),
        _response_(Vector(check, _fact(1, R.Proof.Review, R.FactState.Lost))))
      Then("only that check or review is repeated")
      lost shouldBe Vector(R.Response.RunChecks, R.Response.ReviewOnly)
      When("a review finding is open, or already answered by a repair")
      val findings = Vector(true, false).map(needswork =>
        _response_(Vector(check), Vector(R.OpenFinding("issue-1", "step-1", needswork))))
      Then("the Step is repaired first and reviewed again only after the answer")
      findings shouldBe Vector(R.Response.Repair, R.Response.ReviewOnly)
      And("the report names the response and keeps the finding")
      val summary = R.summary(R.assess(obligations, Vector(check), open = Vector(R.OpenFinding("issue-1", "step-1", true))))
      summary should include ("Next response: Repair")
      summary should include ("Open findings to keep: issue-1 of step-1")
    }
  }
}
