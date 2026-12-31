package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.wordspec.AnyWordSpec

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhasePartialWorkOperationSpec extends AnyWordSpec {
  "Retained partial Step work" should {
    "reopen the same implementation once and validate its eventual completed result" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyPartialWork(repair = false)
    }
    "continue an issued RepairStep with the original check failure and repair reservation" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyPartialWork(repair = true)
    }
  }
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhasePartialResumeReadbackSpec extends AnyWordSpec {
  "Retained partial resume readback" should {
    "retain an unchanged handoff at Wait, then issue and expose authorized work after a scoped edit" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyPartialWork(repair = false, stall = true)
    }
  }
}
