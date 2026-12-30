package org.simplemodeling.textus.smworkflow.admission

import cats.data.NonEmptyVector
import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import RequirementAdoption as A
import StandaloneFixExecution as S
import StandaloneFixExecution.given

/** Attribution of adopted requirements and the approved scope of a proposal.
  * All sources and approvals are specification-owned references.
  * @since   Dec. 23, 2026
  * @version Dec. 23, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class RequirementAdoptionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private type Sources = Vector[(String, String)]
  private type Requirements = Vector[(String, Vector[String])]

  private def _take[A](value: Consequence[A]): A = value match {
    case Consequence.Success(result) => result
    case other => fail("Requirement fixture admission failed: " + other)
  }
  private def _refusal(value: Consequence[?]): String = value match {
    case Consequence.Failure(conclusion) => conclusion.displayMessage
    case other => fail("Expected a refusal: " + other)
  }
  private def _property(prop: Prop): Unit =
    Test.check(Test.Parameters.default.withMinSuccessfulTests(100), prop).passed shouldBe true
  private def _vector[A](values: Seq[A]): NonEmptyVector[A] = NonEmptyVector.fromVectorUnsafe(values.toVector)
  private def _reference(name: String) = V.WorkflowArtifactReference(name, "1")
  private def _approval(proposal: String, paths: Vector[String], conditions: Vector[String], approval: String = "approval") =
    V.WorkflowProposalApproval(_reference(proposal), _reference(approval), _vector(paths), _vector(conditions))
  private def _adoption(sources: Sources, requirements: Requirements, approvals: Vector[V.WorkflowProposalApproval] = Vector.empty) =
    V.WorkflowRequirementAdoption(_vector(sources.map((kind, name) => V.WorkflowRequirementSource(kind, _reference(name)))),
      _vector(requirements.map((condition, names) => V.WorkflowAdoptedRequirement(condition, _vector(names.map(_reference))))), approvals)
  private def _task(kind: String, sources: Vector[String], conditions: Vector[String], adoption: Option[V.WorkflowRequirementAdoption],
    paths: Vector[String] = Vector("docs/guide.md")) = V.GoalTaskInput("sm-workflow", "adopted-task", "Implement the adopted conditions",
    _vector(paths), NonEmptyVector.one("test"), _vector(conditions), _vector(sources.map(_reference)), false, "documentation", "off", 10,
    kind, Vector.empty, None, adoption, None)
  private def _fix(sources: Vector[String], conditions: Vector[String], adoption: Option[V.WorkflowRequirementAdoption],
    paths: Vector[String] = Vector("docs/guide.md")) = V.StandaloneFixInput("sm-workflow", "adopted-fix", "Repair the adopted conditions",
    _vector(paths), NonEmptyVector.one("test"), _vector(conditions), _vector(sources.map(_reference)), false, "documentation", "off", 10, adoption, compatibilityReview = None)
  /** Both entries adopt the same sources through their own public input. */
  private def _both(kind: String, sources: Sources, requirements: Requirements,
    approvals: Vector[V.WorkflowProposalApproval] = Vector.empty, paths: Vector[String] = Vector("docs/guide.md")): Vector[Consequence[S.Input]] = {
    val adoption = Some(_adoption(sources, requirements, approvals))
    Vector(S.goalTaskInputC(_task(kind, sources.map(_._2), requirements.map(_._1), adoption, paths)),
      S.standaloneFixInputC(_fix(sources.map(_._2), requirements.map(_._1), adoption, paths)))
  }
  private def _delegate(kind: String): V.DelegateTaskInput = {
    val authority = NonEmptyVector.one(_reference("source"))
    V.DelegateTaskInput("sm-workflow", "adopted-delegate", "Implement the adopted conditions", NonEmptyVector.one("docs/guide.md"),
      NonEmptyVector.one("test"), NonEmptyVector.one("term"), authority, true, "documentation", "off", 10, kind, Vector.empty,
      V.DelegateTaskContract("SPEC-requester", "SPEC-destination", "SPEC-requester", "SPEC-component", "destination", "localized",
        NonEmptyVector.of("dispatch", "implement", "validate", "review", "commit", "return", "adopt"), Vector.empty, authority,
        None, Vector.empty, "SPEC-only", None, None, None), Vector("term"), None)
  }
  private val _combined: Sources = Vector("specification" -> "spec", "issue" -> "issue-7", "review" -> "review-3")
  private val _conditions: Requirements = Vector("term" -> Vector("spec", "review-3"), "example" -> Vector("issue-7"))
  private val _proposal: Sources = Vector("investigation-proposal" -> "proposal")
  private val _proposed: Requirements = Vector("term" -> Vector("proposal"))

  "Attribution of adopted requirements" should {
    "retain which source states each condition for a Task and a FIX" in {
      Given("one request from a specification, an Issue and a review")
      When("both entries adopt it")
      val inputs = _both("combined", _combined, _conditions).map(_take)
      Then("each condition keeps its sources, and only the Task has a source kind")
      inputs.foreach { input =>
        input.requirementAdoption.get.requirements.map(r => r.condition -> r.sources.map(_.identity)) shouldBe _conditions
        input.requirementAdoption.get.sources.map(s => s.kind -> s.reference.identity) shouldBe _combined
        input.conditions shouldBe _conditions.map(_._1)
      }
      inputs.map(_.task.map(_.sourceKind)) shouldBe Vector(Some("combined"), None)
      And("the retained form decodes to the same request")
      inputs.foreach(input => input.asJson.as[S.Input].toOption shouldBe Some(input))
    }

    "derive the kind of a Task from all listed sources" in {
      Given("any combination of source kinds")
      Then("only the derived kind is accepted")
      _property(Prop.forAll(Gen.nonEmptyListOf(Gen.oneOf(A.sourceKinds.toVector.sorted))) { kinds =>
        val sources = kinds.toVector.zipWithIndex.map((kind, index) => kind -> ("source-" + index))
        val names = sources.map(_._2)
        val approvals = sources.filter(_._1 == A.proposalKind).map((_, name) => _approval(name, Vector("docs"), Vector("term")))
        val expected = if (kinds.distinct.size == 1) kinds.head else "combined"
        def _adopt_(kind: String) =
          S.goalTaskInputC(_task(kind, names, Vector("term"), Some(_adoption(sources, Vector("term" -> names), approvals))))
        (A.sourceKinds + "combined").forall(kind => _adopt_(kind).isSuccess == (kind == expected))
      })
    }

    "accept an attribution only when it covers exactly the conditions and the sources" in {
      Given("arbitrary links between three conditions and three sources")
      val names = _combined.map(_._2)
      val conditions = Vector("first", "second", "third")
      val links = Gen.listOfN(3, Gen.someOf(names).map(_.toVector))
      _property(Prop.forAll(links) { selected =>
        val adoption = A.Adoption(_combined.map((kind, name) => A.Source(kind, _context(name))),
          conditions.zip(selected).map((condition, sources) => A.Requirement(condition, sources.map(_context))), Vector.empty)
        val input = _take(S.goalTaskInputC(_task("journal", names, conditions, None)))
          .copy(task = Some(S.Task("combined", Vector.empty)), requirementAdoption = Some(adoption))
        val complete = selected.forall(_.nonEmpty) && selected.flatten.toSet == names.toSet
        S.inputC(input).isSuccess == complete
      })
    }

    "refuse sources or conditions that the request did not adopt" in {
      def _refused_(sources: Vector[String], conditions: Vector[String], adoption: V.WorkflowRequirementAdoption): Vector[String] =
        Vector(S.goalTaskInputC(_task("combined", sources, conditions, Some(adoption))),
          S.standaloneFixInputC(_fix(sources, conditions, Some(adoption)))).map(_refusal)
      val names = _combined.map(_._2)
      val conditions = _conditions.map(_._1)
      Given("an additional source, an additional condition, a changed order, an unlisted source and an unknown kind")
      Then("each one is refused with its reason by both entries")
      all (_refused_(names.take(2), conditions, _adoption(_combined, _conditions))) should include ("must equal the source references")
      all (_refused_(names, conditions.take(1), _adoption(_combined, _conditions))) should include ("exactly one entry")
      all (_refused_(names, conditions, _adoption(_combined, _conditions.reverse))) should include ("original order")
      all (_refused_(names, conditions, _adoption(_combined, _conditions.map((c, s) => c -> (s :+ "other"))))) should include ("must name listed sources")
      all (_refused_(names, conditions, _adoption(_combined.updated(0, "rumor" -> "spec"), _conditions))) should include ("unsupported kind")
      all (_refused_(names, conditions, _adoption(_combined, _conditions.map((c, _) => c -> Vector("spec"))))) should include (
        "every source must support an adopted condition")
    }

    "require attribution for the wider kinds and keep the plain kinds as they were" in {
      Given("a Task of each kind without attribution")
      Then("only the plain kinds are accepted")
      A.sourceKinds.foreach { kind =>
        val adopted = S.goalTaskInputC(_task(kind, Vector("source"), Vector("term"), None))
        adopted.isSuccess shouldBe A.plainKinds(kind)
        if (!adopted.isSuccess) _refusal(adopted) should include ("requires the source of each adopted condition")
      }
      Given("a stored request from before the attribution existed")
      val stored = _take(S.goalTaskInputC(_task("journal", Vector("source"), Vector("term"), None)))
      Then("its form has no new field and it decodes unchanged")
      stored.asJson.asObject.get.contains("requirementAdoption") shouldBe false
      stored.asJson.as[S.Input].toOption shouldBe Some(stored)
      A.packet(stored) shouldBe None
    }

    "stay outside DelegateTask" in {
      Given("a delegated request with each source kind")
      When("the kind needs attribution, which a DelegateTask cannot carry")
      Then("only the plain kinds are accepted")
      A.plainKinds.foreach(kind => DelegateTask.inputC(_delegate(kind)).isSuccess shouldBe true)
      (A.sourceKinds -- A.plainKinds + A.combinedKind).foreach(kind =>
        _refusal(DelegateTask.inputC(_delegate(kind))) should include ("requires the source of each adopted condition"))
      And("a retained delegation with an attribution is refused too")
      val adoption = A.fromPublic(_adoption(Vector("specification" -> "source"), Vector("term" -> Vector("source"))))
      val delegated = _take(DelegateTask.inputC(_delegate("journal")))
      _refusal(S.inputC(delegated.copy(task = Some(S.Task("specification", Vector.empty)), requirementAdoption = Some(adoption)))) should include (
        "only a Task or an ordinary FIX")
    }

    "stay outside review-origin repairs and commit requests" in {
      Given("an attributed FIX")
      val fix = _both("specification", _combined.take(1), Vector("term" -> Vector("spec"))).map(_take).last
      val commit = CommitExisting.Selection(CommitExisting.directRoute, "Explain the term", Vector.empty)
      val origin = StandaloneReviewFix.Origin(_context("review"), "Original review", Vector(StandaloneReviewFix.Finding("finding",
        "Correct the term", Vector("docs/guide.md"), Vector.empty)))
      S.inputC(fix).isSuccess shouldBe true
      When("it also claims a commit selection or a review origin")
      Then("both combinations are refused")
      _refusal(S.inputC(fix.copy(commitSelection = Some(commit)))) should include ("only a Task or an ordinary FIX")
      _refusal(S.inputC(fix.copy(reviewOrigin = Some(origin)))) should include ("only a Task or an ordinary FIX")
    }
  }

  "An investigation proposal" should {
    "start no work before its approval" in {
      Given("a recorded proposal without an approval, and one that names itself as its approval")
      val missing = _both(A.proposalKind, _proposal, _proposed)
      val self = _both(A.proposalKind, _proposal, _proposed, Vector(_approval("proposal", Vector("docs"), Vector("term"), "proposal")))
      Then("no entry adopts it")
      all (missing.map(_refusal)) should include ("needs its own approval before work starts")
      all (self.map(_refusal)) should include ("cannot approve itself")
      And("an approval without a proposal is refused too")
      all (_both("specification", Vector("specification" -> "spec"), Vector("term" -> Vector("spec")),
        Vector(_approval("proposal", Vector("docs"), Vector("term")))).map(_refusal)) should include ("needs its own approval")
    }

    "start only with the approved conditions" in {
      Given("a proposal that states two conditions")
      Then("both conditions need the approval")
      val requirements = Vector("term" -> Vector("proposal"), "example" -> Vector("proposal"))
      def _adopt_(approved: Vector[String]) = _both(A.proposalKind, _proposal, requirements, Vector(_approval("proposal", Vector("docs"), approved)))
      _adopt_(Vector("term", "example", "later")).forall(_.isSuccess) shouldBe true
      all (_adopt_(Vector("term")).map(_refusal)) should include ("is not approved")
      Given("another source that states the condition which the approval leaves out")
      val sources = _proposal :+ ("specification" -> "spec")
      val attributed = Vector("term" -> Vector("proposal"), "example" -> Vector("spec"))
      Then("that condition does not need the approval of the proposal")
      _both("combined", sources, attributed, Vector(_approval("proposal", Vector("docs"), Vector("term")))).forall(_.isSuccess) shouldBe true
    }

    "start only inside the approved paths" in {
      Given("any selection of owned and approved paths")
      Then("the start is accepted only when every owned path is inside an approved path")
      val candidates = Vector("docs", "docs/guide.md", "docs/guide.md.bak", "src/main", "src/main/Library.scala", "src/test")
      _property(Prop.forAll(Gen.atLeastOne(candidates), Gen.atLeastOne(candidates)) { (owned, approved) =>
        val inside = owned.forall(path => approved.exists(root => path == root || path.startsWith(root + "/")))
        _both(A.proposalKind, _proposal, _proposed, Vector(_approval("proposal", approved.toVector, Vector("term"))), owned.toVector)
          .forall(_.isSuccess == inside)
      })
      _refusal(_both(A.proposalKind, _proposal, _proposed, Vector(_approval("proposal", Vector("docs"), Vector("term"))),
        Vector("src/main")).head) should include ("outside the approved scope")
    }

    "need one approval for each proposal of a combined request" in {
      Given("two proposals with separate approvals")
      Then("the request needs both of them")
      val sources = Vector("investigation-proposal" -> "first", "investigation-proposal" -> "second")
      val requirements = Vector("term" -> Vector("first"), "example" -> Vector("second"))
      val first = _approval("first", Vector("docs"), Vector("term"), "approval-1")
      val second = _approval("second", Vector("src/main"), Vector("example"), "approval-2")
      _both(A.proposalKind, sources, requirements, Vector(first, second), Vector("docs", "src/main")).forall(_.isSuccess) shouldBe true
      all (_both(A.proposalKind, sources, requirements, Vector(first), Vector("docs")).map(_refusal)) should include ("needs its own approval")
    }

    "keep its recorded approval when a person later extends the paths" in {
      Given("an admitted Task inside the approved scope")
      val input = _both(A.proposalKind, _proposal, _proposed, Vector(_approval("proposal", Vector("docs"), Vector("term")))).map(_take).head
      When("the separate scope correction adds a path")
      val corrected = input.copy(ownedPaths = input.ownedPaths :+ "src/main")
      Then("the running request stays valid with the same approval, but a new start would be refused")
      S.inputC(corrected).isSuccess shouldBe true
      corrected.requirementAdoption shouldBe input.requirementAdoption
      A.startC(corrected).isSuccess shouldBe false
    }
  }

  "A provider request" should {
    "name the adopted sources and limit the request to the adopted conditions" in {
      Given("an attributed Task")
      When("its provider request is prepared")
      Then("it contains the attribution and the limit")
      val input = _both("combined", _combined, _conditions).map(_take).head
      val (text, sources) = A.packet(input).get
      text should include ("is not a requirement")
      sources.hcursor.downField("requirements").downArray.get[String]("condition").toOption shouldBe Some("term")
      sources.hcursor.get[Vector[Json]]("sources").toOption.map(_.size) shouldBe Some(3)
    }
  }

  private def _context(name: String) = org.goldenport.cncf.workflow.ContextReference(name, "1")
}
