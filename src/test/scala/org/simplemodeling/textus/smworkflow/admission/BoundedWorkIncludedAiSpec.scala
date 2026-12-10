package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Connected executable specification for runtime-owned included AI in a local managed delivery.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec.  5, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class BoundedWorkIncludedAiSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import BoundedWorkIncludedAiSpec.Scenario

  "The ordinary managed destination's included AI route" should {
    "admit the completed program repair while its daily reservation awaits settlement and revalidate before fresh review" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.Repair)
    }

    "retain and expose verified daily exhaustion before issuing the ordinary alternative" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.Exhausted)
    }

    "retain and expose a missing included provider binding before issuing the ordinary alternative" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.MissingBinding)
    }

    "hold back the API packet when a required external source is unavailable and expose the concrete reason" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.UnresolvedReference)
    }

    "retain one native Codex result admission at the linked DelegateTask checkout" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.CodexAdmission)
    }

    "hold the original unresolved API attempt without sending again or exposing alternative work" in {
      (new Phase7ManagedDevelopmentSpec).exerciseManagedIncludedAi(Scenario.Uncertain)
    }
  }

  "An admitted GoalTask scope document" should {
    "retain the exact source revision once and reuse it for subsequent context assembly" in {
      Given("an authorized file read and ordinary managed evidence storage")
      val store = new CommonEvidenceLifecycleFixture.Memory
      val policy = CommonEvidenceLifecycleFixture.policy
      val clock = CommonEvidenceLifecycleFixture.clock
      val reference = ContextReference("file:///fixture/scope.md", "1")
      val source = CommonEvidence.Source(ContextReference("scope-session:goal-task-source:document", reference.revision),
        "sm-workflow", "goal-task", None, "scope-session", "source-document", "passed")
      var reads = 0
      def _capture_(value: String, limit: Int) =
        BoundedWorkIncludedAi.retainedSourceC(store, policy, source, reference, limit, clock, () => {
          reads += 1
          Consequence.success(value)
        })
      When("review and later repair resolve the same admitted document after its working copy changes")
      val first = _capture_("Original scope 資料", 128).toOption.flatten
      val next = _capture_("Changed working copy", 128).toOption.flatten
      Then("both receive the first exact observation and the same identified revision")
      first.flatMap(_.hcursor.get[String]("content").toOption) shouldBe Some("Original scope 資料")
      first.flatMap(_.hcursor.downField("sourceReference").get[String]("revision").toOption) shouldBe Some("1")
      next shouldBe first
      _capture_("Unused", 1).toOption shouldBe Some(None)
      reads shouldBe 1
      store.writes shouldBe 1
    }

    "refuse unreadable or oversized input before it can be retained for provider dispatch" in {
      Given("a declared source with no previous observation")
      val store = new CommonEvidenceLifecycleFixture.Memory
      val policy = CommonEvidenceLifecycleFixture.policy
      val clock = CommonEvidenceLifecycleFixture.clock
      val reference = ContextReference("file:///fixture/scope.md", "2")
      val source = CommonEvidence.Source(ContextReference("scope-session:goal-task-source:document", reference.revision),
        "sm-workflow", "goal-task", None, "scope-session", "source-document", "passed")
      When("the authorized reader rejects the file or the text exceeds the UTF-8 byte budget")
      val denied = BoundedWorkIncludedAi.retainedSourceC(store, policy, source, reference, 1, clock,
        () => Consequence.securityPermissionDenied("Fixture denied source read"))
      val oversized = BoundedWorkIncludedAi.retainedSourceC(store, policy, source, reference, 1, clock,
        () => Consequence.success("資"))
      Then("neither yields usable provider context or a managed evidence write")
      denied.isSuccess shouldBe false
      oversized.toOption shouldBe Some(None)
      store.writes shouldBe 0
    }
  }
}

object BoundedWorkIncludedAiSpec {
  private[admission] enum Scenario {
    case Repair, Exhausted, MissingBinding, UnresolvedReference, Uncertain, CodexAdmission
  }
}
