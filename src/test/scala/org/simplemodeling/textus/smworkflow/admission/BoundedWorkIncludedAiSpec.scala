package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.wordspec.AnyWordSpec

/** Connected executable specification for runtime-owned included AI in a local managed delivery.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec.  5, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class BoundedWorkIncludedAiSpec extends AnyWordSpec {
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
}

object BoundedWorkIncludedAiSpec {
  private[admission] enum Scenario {
    case Repair, Exhausted, MissingBinding, UnresolvedReference, Uncertain, CodexAdmission
  }
}
