package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.Consequence
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import RepositorySyncManagedGitObservation.DirtyPath
import WorkflowCandidateGitSelection as S

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class WorkflowCandidateGitSelectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "Candidate Git filenames" should {
    "sort and deduplicate actual literal filenames without expanding pattern characters" in {
      Given("owned files, a directory scope and filenames containing spaces and Git pathspec characters")
      val names = Vector("src/with space.scala", "src/[literal]*?.scala", "src/:prefix.scala", "build.sbt")
      val samples = Gen.listOf(Gen.oneOf(names))
      When("the same names arrive in arbitrary order with repetitions")
      val property = Prop.forAll(samples) { values =>
        val selected = S.literalPathsC(values.toVector, Vector("src", "build.sbt"))
        selected.toOption.map(_.map(_.value)).contains(values.distinct.sorted.toVector)
      }
      Then("the selection contains exactly the supplied canonical names in stable order")
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }

    "require ownership of both rename endpoints, mode changes and deletions" in {
      Given("the filenames from a no-renames tree diff and exact ownership of the separately deleted file")
      val paths = Vector("src/old.scala", "src/new.scala", "bin/tool", "retired.txt")
      val owned = Vector("src", "bin", "retired.txt")
      When("the complete difference is selected")
      S.literalPathsC(paths, owned).toOption.map(_.map(_.value)) shouldBe Some(paths.sorted)
      Then("an issued scope missing any one of the four filenames cannot admit that difference")
      paths.foreach { omitted =>
        val remaining = paths.filterNot(_ == omitted)
        S.literalPathsC(paths, remaining).isSuccess shouldBe false
      }
    }

    "refuse traversal or unowned paths and report the exact distinct path limit" in {
      Given("an owned literal directory and 257 different filenames")
      val owned = Vector("src")
      val paths = Vector.tabulate(257)(index => s"src/item-$index.scala")
      When("paths exceed the limit, cross ownership or fail canonical parsing")
      val message = S.literalPathsC(paths, owned) match {
        case Consequence.Failure(cause) => cause.displayMessage
        case Consequence.Success(_) => fail("Oversized selection was admitted")
      }
      message should include("257")
      message should include("256")
      Vector("/src/A.scala", "src/../A.scala", "src//A.scala", "src/.git/A.scala", "src/", "src-other/A.scala")
        .foreach(path => S.literalPathsC(Vector(path), owned).isSuccess shouldBe false)
      Then("the first 256 canonically owned paths remain valid, regardless of duplicate observations")
      val atlimit = paths.take(256)
      S.literalPathsC(atlimit ++ atlimit, owned).toOption.map(_.size) shouldBe Some(256)
      S.literalPathsC(Vector.empty, owned).toOption shouldBe Some(Vector.empty)
    }
  }

  "Selected Git dirty facts" should {
    "permit selected staged changes with unrelated staged, unstaged and untracked files" in {
      Given("a staged rename with both endpoints selected and unrelated working changes")
      val paths = Vector("src/old.scala", "src/new.scala")
      val observed = Vector(DirtyPath('R', ' ', "src/new.scala", Some("src/old.scala")),
        DirtyPath('M', ' ', "src/unrelated-staged.scala", None),
        DirtyPath(' ', 'M', "other/unstaged.scala", None),
        DirtyPath('?', '?', "other/local.txt", None))
      When("preparing the selected commit")
      val ready = S.selectedDirty(observed, paths, requireStaged = true)
      Then("only the issued filenames contribute staged-readiness requirements")
      ready shouldBe true
    }

    "refuse partial staging, crossed renames, overlapping paths and unmerged or malformed observations" in {
      Given("two selected source filenames and an accepted executable path")
      val paths = Vector("src/old.scala", "src/new.scala", "bin/tool")
      val partial = DirtyPath('M', 'M', "src/new.scala", None)
      val rejected = Vector(
        partial,
        DirtyPath('R', ' ', "src/new.scala", Some("other/old.scala")),
        DirtyPath('R', ' ', "other/new.scala", Some("src/old.scala")),
        DirtyPath('A', ' ', "bin/tool/extra", None),
        DirtyPath('U', 'U', "other/merge.scala", None),
        DirtyPath('R', ' ', "other/missing-origin.scala", None),
        DirtyPath('M', ' ', "other/../invalid.scala", None))
      When("checking readiness for the same selected commit")
      val ready = rejected.map(value => S.selectedDirty(Vector(value), paths, requireStaged = true))
      Then("each conflict prevents that effect, while in-scope unstaged edits can still reach preparation")
      ready shouldBe Vector.fill(rejected.size)(false)
      S.selectedDirty(Vector(partial), paths, requireStaged = false) shouldBe true
    }
  }
}
