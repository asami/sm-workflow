package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.file.Path
import org.goldenport.cncf.validation.{ValidationDiscoveryV1 as D, ValidationMetadataV1 as M}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseNativeMetadata.given
import RepositorySyncNativeMergeValidation as V
import RepositorySyncProgramImpact as P
import SplitPhaseExplicitPartitionFixture.take

/** Consumer binding over explicitly scoped synthetic inventory; no build or merge coverage claim.
 * @since   Nov.  6, 2026
 *  version Nov.  8, 2026
 * @version Dec. 22, 2026
 */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
class RepositorySyncManagedModeSelectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _scope = D.DiscoveryScope("project-tests", "1", Vector(D.ArtifactScope("project", "project-tests", "1",
    "candidate-tree", Path.of("/project/target/test-classes"), "project.spec")))
  private val _reference = D.OperationReference("project", "spec", "case")
  private val _metadata = take(M.resolveC(None, Some(M.Declaration(requiredSemantics = Set("executionModes"),
    executionModes = Some(Set("dev", "production"))))))
  private val _operation = D.Operation(_reference, D.Provenance("project-tests", "1", "candidate-tree", "1"),
    D.ScalaTestSelector("project.spec.ProductSpec", "selected case"), Some(_metadata), Vector.empty,
    Some(D.FrameworkFacts(Set.empty, false)))
  private val _inventory = D.Inventory(_scope, D.Completeness.COMPLETE, Vector(_operation), Vector.empty)
  private val _profile = GoalPhaseNativeMetadata.Profile(_scope, D.SelectionQuery(standardFramework = true), Vector.empty)
  private val _check = V.Check("project-full", 1, WorkflowSbtValidation.Kind.TestOnly,
    workspace = Some("ordinary-project"), metadata = Some(_profile))

  "Ordinary repository metadata selection" should {
    "bind required variants to the registered ordinary workspace without a second test registry" in {
      Given("a scoped synthetic inventory with two required application modes and one ordinary project binding")
      val selected = Vector("develop", "production").zipWithIndex.map { (mode, index) =>
        _check.copy(identity = _check.identity + "-operation-" + (index + 1),
          invocation = Some(V.Invocation(_check.identity, _inventory, _reference, mode)))
      }
      When("retained exact invocations are rebound through the shared producer owner")
      val bound = selected.map(check => take(P.operationC(check)))
      Then("workspace, source, test and required mode remain attributable independently")
      bound.map(_.intent.target.workspaceId.value) shouldBe Vector("ordinary-project", "ordinary-project")
      bound.map(_.intent.target.validationMode) shouldBe Vector(Some("develop"), Some("production"))
      bound.map(_.operation.provenance.sourceRevision) shouldBe Vector("candidate-tree", "candidate-tree")
      selected.foreach(check => P.belongs(check, Vector(_check)) shouldBe true)
      selected.headOption.map(check => P.operationC(check.copy(invocation =
        check.invocation.map(_.copy(mode = "demo")))).isFaillure) shouldBe Some(true)
      selected.headOption.map(check => P.operationC(check.copy(metadata =
        Some(_profile.copy(scope = _scope.copy(revision = "foreign"))))).isFaillure) shouldBe Some(true)
    }

    "retain canonical legacy check bytes and keep missing framework facts out of new standard FULL" in {
      Given("a historical check and an operation without newly captured framework evidence")
      val legacy = V.Check("historical", 1)
      val historical = _inventory.copy(operations = Vector(_operation.copy(framework = None)))
      When("existing codecs and the new opt-in standard selector are used")
      val wire = legacy.asJson
      val selected = take(D.selectC(historical, D.SelectionQuery(standardFramework = true)))
      Then("legacy bytes gain no fabricated facts and cannot become new standard coverage")
      wire shouldBe Json.obj("identity" -> Json.fromString("historical"), "ordinal" -> Json.fromInt(1))
      wire.as[V.Check].toOption shouldBe Some(legacy)
      selected shouldBe empty
      take(D.selectC(historical, D.SelectionQuery())) should have size 1
    }

    "resolve the ordinary declared TestOnly binding and accept raw Test only as a whole-repository FULL policy" in {
      Given("an existing ordinary workspace and normal TestOnly declaration")
      val policy = P.Policy(Vector.empty, Vector(_check), Vector.empty, "Standard project FULL", Vector.empty)
      val plan = Json.obj("workspaces" -> Json.arr(Json.obj("identity" -> Json.fromString("ordinary-project"),
        "root" -> Json.fromString("/project"))), "sbtPrograms" -> Json.arr(Json.obj(
          "target" -> Json.fromString("ordinary-project"), "operation" -> Json.fromString("test-only"))))
      When("normal workspace resolution selects the already configured typed binding")
      val resolved = take(P.bindOrdinaryC(policy, plan, "/project"))
      Then("the exact metadata declaration is retained and no sync-only host alias is installed")
      resolved.checks.map(_.workspace) shouldBe Vector(Some("ordinary-project"))
      resolved.checks.map(_.metadata) shouldBe Vector(Some(_profile))
      Given("an explicitly fixed whole-repository Test and a host with only an ordinary Test binding")
      val fixed = policy.copy(fullChecks = Vector(V.Check("raw-test", 1)))
      val rawplan = plan.mapObject(_.add("sbtPrograms", Json.arr(Json.obj(
        "target" -> Json.fromString("ordinary-project"), "operation" -> Json.fromString("test")))))
      When("fixed validation and ordinary framework selection consume their respective inputs")
      val validated = P.validateC(fixed)
      val ordinary = take(P.bindOrdinaryC(policy, rawplan, "/project"))
      Then("only the explicitly fixed policy can use the whole-repository Test for FULL")
      validated.isSuccess shouldBe true
      ordinary.checks.map(_.setupRequired.exists(_.contains("test-only"))) shouldBe Vector(true)
      And("the raw Test claims no metadata and cannot be scoped or replaced by Compile")
      fixed.fullChecks.map(_.metadata) shouldBe Vector(None)
      P.validateC(fixed.copy(fullPaths = Vector("src"))).isFaillure shouldBe true
      P.validateC(fixed.copy(fullChecks = fixed.fullChecks.map(_.copy(testScope = Some("admission"))))).isFaillure shouldBe true
      P.validateC(fixed.copy(fullChecks = Vector(V.Check("raw-compile", 1, WorkflowSbtValidation.Kind.Compile)))).isFaillure shouldBe true
    }
  }
}
