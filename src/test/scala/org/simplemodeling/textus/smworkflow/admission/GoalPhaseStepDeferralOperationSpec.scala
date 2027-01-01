package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.wordspec.AnyWordSpec

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseStepDeferralOperationSpec extends AnyWordSpec {
  "Step deferral through native GoalPhase Operations" should {
    "record deferral before superseding an unanswered question and reopen the same Session" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyStepDeferral()
    }
    "hold an issued WorkOrder until its writer observation is admitted, then refuse a late result" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyIssuedWorkDeferral()
    }
    "run ordinary Phase validation and review after deferring every unstarted Step" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyPhaseOnlyDeferral()
    }
    "finish an unchanged current Step with its existing checks before deferring the next Step" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyFutureStepDeferral()
    }
    "carry a failed Step check into the transferred scope without blocking Phase review acceptance" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyPhaseOnlyDeferral(failedFirstStep = true)
    }
    "continue from the actual committed tree supporting partial acceptance when the Step has no open obligations" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyPartialStepDeferral()
    }
  }
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseStepDeferralGitAdmissionSpec extends AnyWordSpec {
  "Step deferral Git admission" should {
    "preflight the revised Git selection before recording or activating the deferred Step" in {
      new GoalPhaseRemainingPlanOperationSpec().qualifyStepDeferral(boundedGitArguments = true)
    }
  }
}
