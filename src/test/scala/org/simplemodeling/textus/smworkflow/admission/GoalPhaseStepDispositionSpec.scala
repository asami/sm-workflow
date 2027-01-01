package org.simplemodeling.textus.smworkflow.admission

import io.circe.syntax.*
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

final class GoalPhaseStepDispositionSpec extends AnyWordSpec with Matchers {
  import GoalPhaseStepDisposition.*

  private val _scope = Scope(ContextReference("phase-plan", "1"), "step-2", Vector("A", "B", "C"))
  private val _authority = ContextReference("directive", "1")
  private val _accepted = Acceptance("A", ContextReference("accepted-review", "4"))
  private val _transfer = Transfer(_scope, ContextReference("follow-up-phase", "1"), "Move unresolved work",
    Vector.empty, _scope.conditions, Vector.empty, Vector.empty)

  "Step disposition" should {
    "defer the complete scope without a candidate, worker, or accepted result" in {
      val recorded = recordC(_scope, _transfer, _authority, Vector.empty).toOption.get
      recorded.kind shouldBe Kind.Deferred
      recorded.transfer shouldBe _transfer
      recorded.directive shouldBe _authority
      recorded.asJson.as[Recorded] shouldBe Right(recorded)
    }

    "credit independently accepted conditions and leave open checks in the revised Step" in {
      val draft = ContextReference("preserved-worktree-delta", "1")
      val partial = _transfer.copy(accepted = Vector(_accepted), deferred = Vector("B"), open = Vector("C"),
        preserved = Vector(draft))
      val recorded = recordC(_scope, partial, _authority, Vector(_accepted)).toOption.get
      recorded.kind shouldBe Kind.PartiallyDeferred
      recorded.transfer.open shouldBe Vector("C")
      recorded.transfer.preserved shouldBe Vector(draft)
      recorded.asJson.as[Recorded] shouldBe Right(recorded)
      recorded.copy(kind = Kind.Deferred).asJson.as[Recorded].isLeft shouldBe true
    }

    "keep a saved draft separate from acceptance" in {
      val draft = ContextReference("preserved-worktree-delta", "1")
      val declined = _transfer.copy(accepted = Vector(Acceptance("A", draft)), deferred = Vector("B", "C"),
        preserved = Vector(draft))
      recordC(_scope, declined, _authority, Vector.empty).isSuccess shouldBe false
      val preserved = _transfer.copy(preserved = Vector(draft))
      recordC(_scope, preserved, _authority, Vector.empty).toOption.get.kind shouldBe Kind.Deferred
    }

    "refuse missing, overlapping, unrelated and crossed conditions" in {
      val invalid = Vector(
        _transfer.copy(deferred = Vector("A", "B")),
        _transfer.copy(open = Vector("A")),
        _transfer.copy(deferred = Vector("A", "B", "unrelated")),
        _transfer.copy(scope = _scope.copy(plan = ContextReference("phase-plan", "2"))),
        _transfer.copy(scope = _scope.copy(step = "step-3")),
        _transfer.copy(accepted = Vector(_accepted.copy(evidence = ContextReference("accepted-review", "3"))),
          deferred = Vector("B", "C"))
      )
      invalid.foreach(value => recordC(_scope, value, _authority, Vector(_accepted)).isSuccess shouldBe false)
    }
  }
}
