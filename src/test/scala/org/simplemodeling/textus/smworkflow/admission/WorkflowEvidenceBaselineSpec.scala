package org.simplemodeling.textus.smworkflow.admission

import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import WorkflowEvidenceBaseline as B
import WorkflowEvidenceBaseline.CompilerParity as P

/** Measures earlier inputs and names the recorded compiler failures that later Steps compare with.
  * @since   Dec. 25, 2026
  * @version Dec. 25, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowEvidenceBaselineSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _diagnostics(paths: (String, Int)*): Vector[P.Diagnostic] =
    paths.toVector.map { case (path, line) => P.Diagnostic(path, line, P.Severity.Error, "recorded") }

  // Failures of ordinary checks between December 14 and 23, 2026. The candidate is a Git tree.
  private val _native_run = "src/main/scala/org/simplemodeling/textus/smworkflow/admission/StandaloneFixNativeRun.scala"
  private val _merge_validation = "src/main/scala/org/simplemodeling/textus/smworkflow/admission/RepositorySyncNativeMergeValidation.scala"
  private val _delegate_spec = "src/test/scala/org/simplemodeling/textus/smworkflow/admission/DelegateTaskRepairContinuationOperationSpec.scala"
  private val _cases = Vector(
    B.CompilerCase("compile-local", B.CompilerOperation.Compile, B.CauseScope.Local,
      "3d8c781e5947758ef73bcbce3bbddb0c49da9685", _diagnostics(
        "src/main/scala/org/simplemodeling/textus/smworkflow/admission/RepositorySyncNativeConvergence.scala" -> 183)),
    B.CompilerCase("compile-shared", B.CompilerOperation.Compile, B.CauseScope.SharedDefinition,
      "2b1ac563ff0ec0f7a99a2091ea0567a5732613f1", _diagnostics(
        _merge_validation -> 515, _merge_validation -> 530, _native_run -> 1262)),
    B.CompilerCase("test-compile-local", B.CompilerOperation.TestCompile, B.CauseScope.Local,
      "2f742387cb0558df1d12ac67ba91600b6ba30ce3", _diagnostics(
        "src/test/scala/org/simplemodeling/textus/smworkflow/admission/WorkflowSbtOutputBoundarySpec.scala" -> 77)),
    B.CompilerCase("test-compile-shared", B.CompilerOperation.TestCompile, B.CauseScope.SharedDefinition,
      "3e4eeedaba5860615f853b2677ccb9b49e4493e2", _diagnostics(_delegate_spec -> 42, _delegate_spec -> 48)))

  "The size baseline" should {
    "separate the diff, changed files, unchanged owned files, contract and checks" in {
      Given("a candidate with a changed file, an owned folder, a deleted file and an unrelated file")
      val files = Vector("a/Changed.scala" -> 100L, "a/Same.scala" -> 40L, "ab/Other.scala" -> 7L, "docs/plan.md" -> 9L)

      When("its input is measured")
      val size = B.measure("日本", Vector("a/Changed.scala", "a/Deleted.scala"), Vector("a", "docs/plan.md"), files, "terms", "out")

      Then("each part counts UTF-8 bytes once and a folder does not own its similarly named neighbor")
      size shouldBe B.Size(6L, 100L, 49L, 5L, 3L)
      size.total shouldBe 163L
      size.withoutCompleteFiles shouldBe 14L
    }

    "never count one file as both changed and unchanged" in {
      val paths = Gen.listOf(Gen.oneOf("a/A", "a/B", "b/A", "b/B", "c")).map(_.toVector.distinct)
      val property = Prop.forAll(paths, paths) { (changed, owned) =>
        val files = Vector("a/A", "a/B", "b/A", "b/B", "c").map(_ -> 1L)
        val size = B.measure("", changed, owned, files, "", "")
        size.changedFiles == changed.size && size.unchangedOwnedFiles == owned.filterNot(changed.contains(_)).size
      }
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }

    "report every case of a kind and name those whose inputs are gone" in {
      Given("three reviews, one without its inputs, and a repair without inputs")
      def _case_(identity: String, kind: B.WorkKind, material: B.Material): B.FrozenCase =
        B.FrozenCase(identity, kind, "S1", "tree-" + identity, material)
      val cases = Vector(
        _case_("r1", B.WorkKind.ReviewStep, B.Material.Retained(B.Size(10, 20, 30, 40, 50))),
        _case_("r2", B.WorkKind.ReviewStep, B.Material.Unavailable("tree-pruned")),
        _case_("r3", B.WorkKind.ReviewStep, B.Material.Retained(B.Size(30, 2, 3, 4, 5))),
        _case_("p1", B.WorkKind.RepairStep, B.Material.Unavailable("tree-pruned")))

      When("the cases are summarized")
      val summaries = B.summarize(cases)

      Then("the gone inputs stay listed and do not count as zero bytes")
      summaries.map(x => (x.kind, x.cases, x.unavailable)) shouldBe Vector(
        (B.WorkKind.ReviewStep, 3, Vector("r2")), (B.WorkKind.RepairStep, 1, Vector("p1")))
      summaries.head.diff shouldBe Some(B.Spread(10, 10, 30))
      summaries.head.changedFiles shouldBe Some(B.Spread(2, 2, 20))
      summaries(1).diff shouldBe None
    }
  }

  "The paired compiler cases" should {
    "cover both compile checks, each with a local cause and a shared definition" in {
      B.uncovered(_cases) shouldBe Vector.empty
      _cases.map(_.identity).distinct.size shouldBe 4
      _cases.map(_.candidate).foreach(_ should fullyMatch regex "[0-9a-f]{40}")
      _cases.filter(_.operation == B.CompilerOperation.Compile).flatMap(_.diagnostics).foreach(_.source should startWith("src/main/"))
      _cases.filter(_.operation == B.CompilerOperation.TestCompile).flatMap(_.diagnostics).foreach(_.source should startWith("src/test/"))
    }

    "name an open combination and a shared cause with one diagnostic" in {
      B.uncovered(_cases.tail) shouldBe Vector(B.CompilerOperation.Compile -> B.CauseScope.Local)
      val single = _cases.map(x => if (x.identity == "test-compile-shared") x.copy(diagnostics = x.diagnostics.take(1)) else x)
      B.uncovered(single) shouldBe Vector(B.CompilerOperation.TestCompile -> B.CauseScope.SharedDefinition)
    }
  }
}
