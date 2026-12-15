/**
 * @since   Dec. 14, 2026
 * @version Dec. 15, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowDevelopmentControllerAdmissionSpec extends AnyWordSpec with Matchers {
  "Shared repair admission" should {
    "bind implementation and repair entry to their actual owned paths and candidate" in {
      val c = WorkflowDevelopmentController
      val entry = c.WorkEntry(c.WorkKind.Implement, "step", Vector("src"), Vector("src/A.scala"),
        Vector("compile"), Some(c.Candidate("head", "tree")), reviewRequired = true)
      c.workEntryC(entry).toOption shouldBe Some(entry)
      c.workEntryC(entry.copy(kind = c.WorkKind.Repair)).isSuccess shouldBe true
      c.workEntryC(entry.copy(selectedPaths = Vector("other/A.scala"))).isSuccess shouldBe false
      c.workEntryC(entry.copy(candidate = Some(c.Candidate("head", "")))).isSuccess shouldBe false
      c.workEntryC(entry.copy(checks = Vector(""))).isSuccess shouldBe false
    }
    "select only changed owned handwritten Scala sources and skip unchanged retries" in {
      val dirty = Vector(
        RepositorySyncManagedGitObservation.DirtyPath('M', ' ', "src/main/scala/A.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/test/scala/B.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/main/scala/generated/C.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath('D', ' ', "src/main/scala/Deleted.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/main/scala/Outside.scala", None))
      val owns: String => Boolean = _ != "src/main/scala/Outside.scala"
      BoundedWorkRuntime.formattingPaths(Some("old"), "new", dirty, owns) shouldBe
        Vector("src/main/scala/A.scala", "src/test/scala/B.scala")
      BoundedWorkRuntime.formattingPaths(Some("same"), "same", dirty.map(_.copy(worktree = ' ')), owns) shouldBe Vector.empty
      GoalPhaseNativeScalaCleanup.boundedFormatterPath("module/src/main/scala/Module.scala") shouldBe true
      GoalPhaseNativeScalaCleanup.boundedFormatterPath("module/target/src/main/scala/Generated.scala") shouldBe false
    }
    "calculate a cumulative renewal only at an exhausted, valid window" in {
      val c = WorkflowDevelopmentController
      c.renewedRepairLimitC(12, 11, 12, 10).toOption shouldBe Some(22)
      c.renewedRepairLimitC(3, 3, 3, 2).toOption shouldBe Some(5)
      c.renewedRepairLimitC(2, 2, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(4, 4, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(3, 4, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(3, 3, 3, 0).isSuccess shouldBe false
      c.renewedRepairLimitC(Int.MaxValue, Int.MaxValue, Int.MaxValue, 1).isSuccess shouldBe false
      c.admitRepairC(12, 11, 22, ordinaryExempt = false).toOption shouldBe Some(c.RepairCounts(13, 12))
    }
    "preserve ordinary exemptions and refuse invalid or exhausted counts" in {
      val control = GoalPhaseRuntimeRepairControl
      control.admitBatchC(2, 1, 3).toOption shouldBe Some(control.Counts(3, 2))
      control.admitBatchC(2, 1, 3, ordinaryExempt = true).toOption shouldBe Some(control.Counts(3, 1))
      control.admitBatchC(3, 2, 3).isSuccess shouldBe false
      control.admitBatchC(1, 2, 3).isSuccess shouldBe false
      control.admitBatchC(-1, 0, 3).isSuccess shouldBe false
      control.admitBatchC(0, 0, 0).isSuccess shouldBe false
    }
    "bind validation and review transitions to the actual candidate and receipt" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      val other = c.Candidate("head", "other")
      val passed = c.ValidationReceipt(candidate, "check", c.ValidationVerdict.Passed)
      c.validationC(c.Stage.Validation, candidate, passed).toOption shouldBe Some(c.Next.Review)
      c.validationC(c.Stage.Validation, other, passed).isSuccess shouldBe false
      c.validationC(c.Stage.Review, candidate, passed).isSuccess shouldBe false
      c.validationC(c.Stage.Validation, candidate, passed.copy(verdict = c.ValidationVerdict.Failed)).toOption shouldBe Some(c.Next.Repair)
      c.validationC(c.Stage.Validation, candidate, passed.copy(verdict = c.ValidationVerdict.Incomplete)).toOption shouldBe Some(c.Next.Decision)
      val finding = c.ReviewFinding(candidate, "check", "review", c.ReviewVerdict.Repair)
      c.reviewC(c.Stage.Review, candidate, "check", finding).toOption shouldBe Some(c.Next.Repair)
      c.reviewC(c.Stage.Review, other, "check", finding).isSuccess shouldBe false
      c.reviewC(c.Stage.Review, candidate, "different", finding).isSuccess shouldBe false
      c.reviewC(c.Stage.Review, candidate, "check", finding.copy(verdict = c.ReviewVerdict.Accept)).toOption shouldBe Some(c.Next.Accept)
    }
  }
}
