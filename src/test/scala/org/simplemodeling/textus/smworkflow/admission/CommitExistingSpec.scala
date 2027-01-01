package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import StandaloneFixExecution as S
import StandaloneFixExecution.given
import RepositorySyncManagedGitObservation as G
import RepositorySyncNativeMergeValidation as B
import WorkflowSbtValidation as T

/** Admission rules of the two commit entry points. Candidates, receipts and
  * review results are fixture values; no Git, SBT or AI process runs here.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class CommitExistingSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _take[A](value: Consequence[A]): A = value match {
    case Consequence.Success(result) => result
    case other => fail("Commit fixture admission failed: " + other)
  }
  private def _message(value: Consequence[?]): String = value match {
    case Consequence.Failure(conclusion) => conclusion.displayMessage
    case other => fail("Expected a refusal: " + other)
  }
  private def _property(prop: Prop): Unit =
    Test.check(Test.Parameters.default.withMinSuccessfulTests(100), prop).passed shouldBe true

  private val _compile = GoalPhaseNativeValidation.Check("compile", 1, T.Kind.Compile)
  private val _head = "a" * 40
  private val _tree = "b" * 40
  private val _candidate = S.Candidate(_head, _tree, Vector("docs/guide.md"), "fixture-owned selected change")
  private def _public(checks: Vector[String] = Vector("compile"), skipped: Vector[String] = Vector.empty,
    message: String = "Explain the selected behavior", paths: NonEmptyVector[String] = NonEmptyVector.of("docs/guide.md")) =
    V.CommitExistingInput("sm-workflow", "commit-guide", "Commit the existing guide change", message, paths, checks, skipped,
      NonEmptyVector.of("behavior"), NonEmptyVector.of(V.WorkflowArtifactReference("request", "1")), "documentation")
  private def _input(route: String, checks: Vector[String] = Vector("compile"), skipped: Vector[String] = Vector.empty): S.Input =
    _take(CommitExisting.fromPublicC(route, _public(checks, skipped)))
  private def _candidate_state(route: String, checks: Vector[String] = Vector("compile"), skipped: Vector[String] = Vector.empty): S.State =
    _take(S.candidateC(_take(S.startC(_input(route, checks, skipped), "human", if (checks.isEmpty) Vector.empty else Vector(_compile))), _candidate))
  private def _receipt(success: Boolean): B.Receipt = B.Receipt("compile", "exited", Some(if (success) 0 else 1),
    if (success) "" else "[error] retained failure", "",
    Some(T.Facts(T.Kind.Compile, if (success) T.Outcome.Succeeded else T.Outcome.Failed, None, None)))
  private def _checked(route: String): S.State =
    _take(S.assessC(_take(S.observedC(_take(S.intentC(_candidate_state(route))), _receipt(true)))))
  private def _review(outcome: String): S.Result = S.Result(outcome, "Fixture review summary",
    if (outcome == "repair") Vector("The guide contradicts the selected behavior") else Vector.empty,
    Vector(S.Condition("behavior", outcome == "accept", "Reviewed against the supplied candidate")),
    if (outcome == "decision-needed") Vector("The reviewer could not establish the expected behavior") else Vector.empty)
  private def _reviewed(outcome: String): S.State = _take(S.completedC(
    S.Work("commit-fixture", "7", "Review", _checked(CommitExisting.reviewRoute)), _review(outcome), ContextReference("fixture-review", "1")))

  "Commit of existing changes" should {
    "take its route only from the selected start" in {
      Given("one public value")
      When("each start adopts it")
      val reviewed = _input(CommitExisting.reviewRoute)
      val direct = _input(CommitExisting.directRoute)
      Then("the review obligation follows the start and cannot be mixed")
      reviewed.reviewRequired shouldBe true
      direct.reviewRequired shouldBe false
      S.inputC(direct.copy(reviewRequired = true)).isSuccess shouldBe false
      S.inputC(reviewed.copy(reviewRequired = false)).isSuccess shouldBe false
      S.inputC(direct.copy(commitSelection = direct.commitSelection.map(_.copy(route = "automatic")))).isSuccess shouldBe false
    }

    "refuse a direct commit when the host requires review" in {
      val direct = _input(CommitExisting.directRoute).commitSelection.get
      val reviewed = _input(CommitExisting.reviewRoute).commitSelection.get
      CommitExisting.policyC(direct, CommitExisting.reviewOptional).isSuccess shouldBe true
      CommitExisting.policyC(reviewed, CommitExisting.reviewRequired).isSuccess shouldBe true
      _message(CommitExisting.policyC(direct, CommitExisting.reviewRequired)) should include ("requires review")
      CommitExisting.policyC(direct, "unknown").isSuccess shouldBe false
    }

    "refuse a message, scope or check selection that is not exact" in {
      def _refused_(value: V.CommitExistingInput): Unit =
        CommitExisting.fromPublicC(CommitExisting.directRoute, value).isSuccess shouldBe false
      Vector("", " padded", "padded ", "control\u0000text").foreach(text => _refused_(_public(message = text)))
      Vector("/absolute.md", "../outside.md", ".git/config").foreach(path => _refused_(_public(paths = NonEmptyVector.of(path))))
      And("having no check requires naming the skipped checks")
      _refused_(_public(checks = Vector.empty))
      _refused_(_public(checks = Vector("compile"), skipped = Vector("compile")))
      _input(CommitExisting.directRoute, Vector.empty, Vector("compile")).checks shouldBe empty
    }

    "require every selected check before review or commit" in {
      Given("a prepared candidate with one selected check")
      When("the check passes")
      Then("the reviewed route waits for a review and the direct route may commit")
      _checked(CommitExisting.reviewRoute).stage shouldBe "Review"
      _checked(CommitExisting.directRoute).stage shouldBe "CommitReady"
      _checked(CommitExisting.directRoute).reviewReference shouldBe None
      And("a failed check ends the request without repair")
      Vector(CommitExisting.reviewRoute, CommitExisting.directRoute).foreach { route =>
        val failed = _take(S.observedC(_take(S.intentC(_candidate_state(route))), _receipt(false)))
        failed.stage shouldBe "NotCommitted"
        failed.automaticCount shouldBe 0
        failed.commit shouldBe None
        S.intentC(failed).isSuccess shouldBe false
      }
    }

    "report a request without a selected check as not executed" in {
      val state = _candidate_state(CommitExisting.directRoute, Vector.empty, Vector("compile", "full-test"))
      state.stage shouldBe "Assess"
      state.message should include ("not executed")
      val ready = _take(S.assessC(state))
      ready.stage shouldBe "CommitReady"
      ready.receipts shouldBe empty
      ready.input.commitSelection.get.skippedChecks shouldBe Vector("compile", "full-test")
    }

    "allow a commit only after the reviewer accepts" in {
      Given("a checked candidate on the reviewed route")
      When("the review accepts, requests changes or stays inconclusive")
      val outcomes = Vector("accept", "repair", "decision-needed").map(name => name -> _reviewed(name)).toMap
      Then("only acceptance reaches the commit, and no outcome starts a repair")
      outcomes("accept").stage shouldBe "CommitReady"
      outcomes("repair").stage shouldBe "NotCommitted"
      outcomes("repair").findings should not be empty
      outcomes("repair").message should include ("remain uncommitted")
      outcomes("decision-needed").stage shouldBe "Human"
      outcomes.values.map(_.automaticCount).toSet shouldBe Set(0)
      outcomes.values.map(_.commit).toSet shouldBe Set(None)
      And("a checked candidate without a review result cannot be recorded as committed")
      val waiting = _checked(CommitExisting.reviewRoute).copy(stage = "CommitIntent")
      S.committedC(waiting, S.Commit("c" * 40, _head, _tree)).isSuccess shouldBe false
    }

    "record only the exact prepared commit" in {
      val intended = _checked(CommitExisting.directRoute).copy(stage = "CommitIntent")
      val actual = S.Commit("c" * 40, _head, _tree)
      val committed = _take(S.committedC(intended, actual))
      committed.stage shouldBe "Completed"
      committed.commit shouldBe Some(actual)
      committed.message should include ("without AI review")
      S.committedResultValid(committed) shouldBe true
      S.committedC(intended, actual.copy(parent = "d" * 40)).isSuccess shouldBe false
      S.committedC(intended, actual.copy(tree = "d" * 40)).isSuccess shouldBe false
      And("an interrupted commit is classified from the observed branch")
      val prepared = RepositorySyncPurpose.Candidate(_head, "e" * 40, "c" * 40, _tree, "f" * 40, Vector.empty, Vector.empty, "message")
      CommitExisting.installed("c" * 40, "f" * 40, Vector.empty, prepared) shouldBe CommitExisting.Installed.Committed
      CommitExisting.installed(_head, "e" * 40, Vector.empty, prepared) shouldBe CommitExisting.Installed.Absent
      CommitExisting.installed("9" * 40, "f" * 40, Vector.empty, prepared) shouldBe CommitExisting.Installed.Different
    }

    "not call a commit complete while the index holds other content for its files" in {
      Given("a prepared commit that is HEAD")
      val change = RepositorySyncPurpose.Content("docs/guide.md", Some("explained"))
      val prepared = RepositorySyncPurpose.Candidate(_head, "e" * 40, "c" * 40, _tree, "f" * 40, Vector(change), Vector(change), "message")
      def _observed_(index: String, dirty: G.DirtyPath*) = CommitExisting.installed("c" * 40, index, dirty.toVector, prepared)
      Then("its projected index completes it, also with a retained staged remainder")
      _observed_("f" * 40, G.DirtyPath('M', 'M', "docs/guide.md", None)) shouldBe CommitExisting.Installed.Committed
      And("a different index is accepted only when the committed files are not staged differently")
      _observed_("e" * 40, G.DirtyPath('M', ' ', "docs/other.md", None)) shouldBe CommitExisting.Installed.Committed
      _observed_("e" * 40, G.DirtyPath('M', ' ', "docs/guide.md", None)) shouldBe CommitExisting.Installed.IndexDiffers
      _observed_("e" * 40, G.DirtyPath('R', ' ', "docs/new.md", Some("docs/guide.md"))) shouldBe CommitExisting.Installed.IndexDiffers
    }

    "tell a deleted file and a mode change from an ordinary edit" in {
      val path = "docs/guide.md"
      def _dirty_(index: Char, worktree: Char) = Vector(G.DirtyPath(index, worktree, path, None))
      Vector(' ' -> 'D', 'D' -> ' ', 'A' -> 'D', 'M' -> 'D').foreach((index, worktree) =>
        CommitExisting.absent(_dirty_(index, worktree), path) shouldBe true)
      Vector(' ' -> 'M', 'M' -> ' ', '?' -> '?', 'A' -> ' ').foreach((index, worktree) =>
        CommitExisting.absent(_dirty_(index, worktree), path) shouldBe false)
      CommitExisting.absent(Vector.empty, path) shouldBe false
      CommitExisting.absent(Vector(G.DirtyPath('R', ' ', "docs/new.md", Some(path))), path) shouldBe true
      And("a deleted path that exists again as an untracked file is present")
      CommitExisting.absent(_dirty_('D', ' ') ++ _dirty_('?', '?'), path) shouldBe false
      val text = Some("content")
      CommitExisting.change(_dirty_(' ', 'M'), path, text, Some("edited")) shouldBe CommitExisting.Change.Content
      CommitExisting.change(_dirty_(' ', 'M'), path, text, text) shouldBe CommitExisting.Change.ModeOnly
      CommitExisting.change(_dirty_('M', ' '), path, text, text) shouldBe CommitExisting.Change.ModeOnly
      CommitExisting.change(_dirty_('M', 'M'), path, text, text) shouldBe CommitExisting.Change.Same
      CommitExisting.change(_dirty_('A', 'D'), path, None, None) shouldBe CommitExisting.Change.Same
      And("a deleted file without readable original text is still a change")
      CommitExisting.change(_dirty_(' ', 'D'), path, None, None) shouldBe CommitExisting.Change.Content
    }

    "end without a commit when the selection has no change" in {
      val state = _take(S.candidateC(_take(S.startC(_input(CommitExisting.directRoute), "human", Vector(_compile))),
        _candidate.copy(paths = Vector.empty, diff = "")))
      state.stage shouldBe "NoChange"
      state.commit shouldBe None
    }

    "keep the stored form of requests without a commit selection" in {
      val ordinary = S.Input("repo", "fix", "Correct behavior", Vector("src"), Vector("compile"), Vector("behavior"),
        Vector(ContextReference("issue", "1")), false)
      ordinary.asJson.asObject.get.contains("commitSelection") shouldBe false
      ordinary.asJson.as[S.Input].toOption shouldBe Some(ordinary)
      val selected = _input(CommitExisting.reviewRoute)
      selected.asJson.as[S.Input].toOption shouldBe Some(selected)
    }

    "recognize a configured hook directory in any spelling" in {
      Vector("[core]\n\thooksPath = .githooks\n", "[core]\n  HOOKSPATH=/shared\n", "[core] hooksPath = x")
        .foreach(text => CommitExisting.configuresHooks(text) shouldBe true)
      Vector("", "[core]\n\tbare = false\n", "[remote \"origin\"]\n\turl = hookspath\n")
        .foreach(text => CommitExisting.configuresHooks(text) shouldBe false)
    }
  }

  "The selected difference" should {
    "describe both contents exactly for every edit" in {
      val line = Gen.oneOf("alpha\n", "beta\n", "gamma\n", "日本語\n", "\n")
      val content = for {
        lines <- Gen.listOf(line)
        last <- Gen.oneOf("", "unterminated")
      } yield lines.mkString + last
      _property(Prop.forAll(content, content) { (before, after) =>
        val text = CommitExisting.unifiedDiff("docs/guide.md", Some(before), Some(after), "100644", "100644", Some("1" * 40), Some("2" * 40))
        if (before == after) !text.contains("@@") else {
          val range = "@@ -(\\d+),(\\d+) \\+(\\d+),(\\d+) @@".r
          val lines = text.split("(?<=\n)").toVector.filter(_.nonEmpty)
          val at = lines.indexWhere(_.startsWith("@@"))
          val body = lines.drop(at + 1).foldLeft(Vector.empty[String])((all, value) =>
            if (value.startsWith("\\")) all.init :+ all.last.stripSuffix("\n") else all :+ value)
          def _side_(marks: Set[Char]): Vector[String] = body.filter(value => marks(value.head)).map(_.drop(1))
          def _slice_(source: String, start: Int, count: Int): Vector[String] =
            source.split("(?<=\n)", -1).toVector.filter(_.nonEmpty).slice(if (count == 0) start else start - 1, (if (count == 0) start else start - 1) + count)
          lines(at).trim match {
            case range(oldstart, oldcount, newstart, newcount) =>
              _side_(Set(' ', '-')) == _slice_(before, oldstart.toInt, oldcount.toInt) &&
                _side_(Set(' ', '+')) == _slice_(after, newstart.toInt, newcount.toInt) &&
                (_side_(Set('-')).nonEmpty || _side_(Set('+')).nonEmpty)
            case _ => false
          }
        }
      })
    }

    "identify created and deleted files" in {
      val created = CommitExisting.unifiedDiff("a.md", None, Some("text\n"), "000000", "100644", None, Some("2" * 40))
      created should include ("new file mode 100644")
      created should include ("--- /dev/null\n+++ b/a.md\n@@ -0,0 +1,1 @@\n+text\n")
      val deleted = CommitExisting.unifiedDiff("a.md", Some("text\n"), None, "100644", "000000", Some("1" * 40), None)
      deleted should include ("deleted file mode 100644")
      deleted should include ("--- a/a.md\n+++ /dev/null\n@@ -1,1 +0,0 @@\n-text\n")
    }
  }
}
