package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.datastore.DataStore
import org.goldenport.cncf.workflow.ContextReference
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.datatype.EntityCollectionId
import org.simplemodeling.textus.smworkflow.{SmWorkflowComponent, value as V}
import SplitPhaseExplicitPartitionFixture.take
import StandaloneFixExecution as S
import StandaloneFixExecution.given

/** Pure handoff and waiting rules. Every report and binding here is
  * SPECIFICATION-OWNED; no chat delivery, publication or adoption is claimed.
  * @since   Dec. 22, 2026
  * @version Dec. 24, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class DelegateTaskBlockerSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import DelegateTask.given
  private val _destination = "SPECIFICATION-OWNED-destination-session"
  private val _root = "/specification/provider"
  private val _workspace = "sm-workflow-repository"
  private val _text = Gen.nonEmptyListOf(Gen.alphaNumChar).map(_.mkString)

  private def _requester: S.State =
    take(DelegateTask.startRequesterC(take(DelegateTask.inputC(DelegateTaskRequesterRoutingFixture.input("blocked-request"))), "participant"))
  private def _observation(event: String, revision: String, result: Option[Json]): DelegateTask.Observation =
    DelegateTask.Observation(event, ContextReference("SPECIFICATION-OWNED-" + event, revision), Some(_destination), result, None,
      "SPECIFICATION-OWNED transport observation")
  private def _waiting: S.State =
    take(DelegateTask.observeC(_requester.copy(stage = "DispatchReady"), _observation("dispatch-observed", "1", None)))
  private def _report(summary: String, owner: String, action: String): Json =
    DelegateTask.Blocker(summary, owner, action).asJson
  private def _blocked(revision: String, report: Json): DelegateTask.Observation =
    _observation(DelegateTask.blockerReceived, revision, Some(report))

  "A waiting DelegateTask requester" should {
    "show each reported blocker and next owner without changing the delegated work" in {
      Given("one dispatched request and generated reports for every owner retained by that request")
      val waiting = _waiting
      val contract = waiting.input.delegation.get
      val owners = Gen.oneOf(contract.requesterIdentity, contract.destinationIdentity, "Human")
      When("each report is observed and then delivered again")
      val property = Prop.forAll(_text, owners, _text) { (summary, owner, action) =>
        val report = _blocked("1", _report(summary, owner, action))
        val blocked = take(DelegateTask.observeC(waiting, report))
        val repeated = take(DelegateTask.observeC(blocked, report))
        blocked.stage == "AwaitResult" && Vector(summary, owner, action).forall(blocked.message.contains) &&
          blocked.copy(message = waiting.message, delivery = waiting.delivery) == waiting &&
          blocked.delivery.get.returned.isEmpty && blocked.delivery.get.artifactSelection.isEmpty &&
          repeated == blocked && blocked.asJson.as[S.State] == Right(blocked)
      }
      Then("the same request keeps waiting and names the blocker, its next owner and the action")
      Test.check(Test.Parameters.default.withMinSuccessfulTests(50), property).passed shouldBe true
    }

    "retain several reports in order and still receive the later completion" in {
      Given("a request waiting after its first blocker")
      val waiting = _waiting
      val contract = waiting.input.delegation.get
      val first = _blocked("1", _report("Qualification failed after publication", contract.destinationIdentity, "Repair the qualification"))
      val second = _blocked("2", _report("One condition needs a decision", "Human", "Choose the condition"))
      When("a distinct second report and then the completion arrive")
      val twice = take(DelegateTask.observeC(take(DelegateTask.observeC(waiting, first)), second))
      val completed = take(DelegateTask.observeC(twice, _observation("completion-received", "1", None), chatCompletion = true))
      Then("the latest blocker is shown, both stay in history and the same request completes")
      twice.message should include("One condition needs a decision")
      twice.message should not include "Qualification failed"
      twice.delivery.get.observations.takeRight(2) shouldBe Vector(first, second)
      completed.stage shouldBe "Adopted"
      completed.delivery.get.observations.map(_.event) shouldBe
        Vector("dispatch-observed", "blocker-received", "blocker-received", "completion-received")
    }

    "refuse a report that crosses the request or could stand for another event" in {
      Given("one waiting request and its valid report")
      val waiting = _waiting
      val valid = _report("Qualification failed", waiting.input.delegation.get.destinationIdentity, "Repair the qualification")
      val report = _blocked("1", valid)
      val blocked = take(DelegateTask.observeC(waiting, report))
      When("its owner, content, Session, attachment or stage does not match")
      val refused = Vector(
        waiting -> _blocked("1", _report("Qualification failed", "SPECIFICATION-OWNED-stranger", "Repair")),
        waiting -> _blocked("1", _report("", "Human", "Repair")),
        waiting -> _blocked("1", _report("Qualification failed", "Human", " ")),
        waiting -> _blocked("1", valid.mapObject(_.add("accepted", Json.True))),
        waiting -> _blocked("1", valid.mapObject(_.remove("nextOwner"))),
        waiting -> report.copy(result = None),
        waiting -> report.copy(destinationSessionId = Some("other-session")),
        waiting -> report.copy(artifactSelection = Some(Json.obj("sourceCommit" -> ("a" * 40).asJson))),
        blocked -> report.copy(rationale = "Changed transport observation"),
        _requester.copy(stage = "DispatchReady") -> report,
        waiting.copy(stage = "ResultReceived") -> report,
        waiting.copy(input = waiting.input.copy(delegation = waiting.input.delegation.map(_.copy(role = "destination")))) -> report,
        take(DelegateTask.observeC(waiting, _observation("defer", "1", None))) -> report)
      Then("every such report is refused")
      refused.foreach { case (state, observation) =>
        withClue(observation.toString) { DelegateTask.observeC(state, observation).isSuccess shouldBe false }
      }
    }

    "accept every other transport event only once" in {
      Given("a waiting request whose dispatch is already observed")
      val waiting = _waiting
      When("the dispatch is reported again from another source")
      val changed = DelegateTask.observeC(waiting, _observation("dispatch-observed", "2", None))
      Then("the retained observation stays immutable")
      changed.isSuccess shouldBe false
    }
  }

  "A delegated destination whose checks all pass" should {
    "retain no finding from an answered decision unless a review still has to judge it" in {
      Given("implementation decisions with generated findings, with and without a required review")
      val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, WorkflowSbtValidation.Kind.Compile),
        GoalPhaseNativeValidation.Check("focused", 2, WorkflowSbtValidation.Kind.TestOnly))
      val requester = take(DelegateTask.inputC(DelegateTaskRequesterRoutingFixture.input("answered-decision")))
      val input = requester.copy(checks = checks.map(_.identity), scalaLint = "off",
        delegation = requester.delegation.map(_.copy(role = "destination")))
      val candidate = S.Candidate("a" * 40, "b" * 40, Vector("src/test/scala/destination/BehaviorSpec.scala"),
        "SPECIFICATION-OWNED selected diff")
      def _result_(outcome: String, findings: Vector[String]) = S.Result(outcome, "SPECIFICATION-OWNED implementation", findings,
        input.conditions.map(id => S.Condition(id, false, "Judged after the actual delivery")), Vector.empty)
      def _complete_(state: S.State, outcome: String, revision: String, findings: Vector[String]): S.State =
        take(S.completedC(S.Work("answered-decision", revision, "Implement", state), _result_(outcome, findings),
          ContextReference("SPECIFICATION-OWNED-implementation", revision)))
      def _observe_(state: S.State, check: GoalPhaseNativeValidation.Check): S.State = {
        val facts = WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Succeeded,
          Option.when(check.kind == WorkflowSbtValidation.Kind.TestOnly)(
            WorkflowSbtValidation.Selection(Vector("example.BehaviorSpec"), 1, 1L)), None)
        take(S.observedC(take(S.intentC(state)),
          RepositorySyncNativeMergeValidation.Receipt(check.identity, "exited", Some(0), "", "", Some(facts))))
      }
      When("the decision is answered, the work completes and every selected check passes")
      val property = Prop.forAll(_text, Gen.oneOf(true, false)) { (finding, review) =>
        val started = take(S.startC(input.copy(reviewRequired = review), "participant", checks))
        val stopped = _complete_(started, "decision-needed", "1", Vector(finding))
        val completed = _complete_(stopped.copy(stage = "Implement"), "completed", "2", Vector.empty)
        val assessed = take(S.assessC(checks.foldLeft(take(S.candidateC(completed, candidate)))(_observe_)))
        stopped.stage == "Human" && stopped.findings == Vector(finding) &&
          (if (review) assessed.stage == "Review" && assessed.findings == Vector(finding)
           else assessed.stage == "CommitReady" && assessed.findings.isEmpty)
      }
      Then("the finding is settled without a review and stays visible to a required review")
      Test.check(Test.Parameters.default.withMinSuccessfulTests(50), property).passed shouldBe true
    }
  }

  "DelegateTask destination publication preparation" should {
    "require the exact target, program, capability and workspace access" in {
      Given("one adopted destination request and its complete publication bindings")
      val requester = take(DelegateTask.inputC(DelegateTaskRequesterRoutingFixture.input("publication-request")))
      val input = requester.copy(delegation = requester.delegation.map(_.copy(role = "destination")))
      val contract = input.delegation.get
      val target = LocalPublication.Target(contract.publicationTarget.get, contract.componentIdentity, _workspace)
      def _policy_(value: LocalPublication.Target) = Some(LocalPublicationRuntime.Policy("workflow",
        DataStore.CollectionId.EntityStore(EntityCollectionId("spec", "publication", "entries")), Vector(value)))
      val owner = SmWorkflowComponent.componentId.name
      val plan = Json.obj(
        "workspaces" -> Json.arr(Json.obj("identity" -> _workspace.asJson, "root" -> _root.asJson)),
        "sbtPrograms" -> Json.arr(Json.obj("target" -> _workspace.asJson, "operation" -> "publish-local".asJson, "capability" -> "publish".asJson)),
        "grants" -> Json.arr(Json.obj("componentId" -> owner.asJson, "capabilities" -> Vector("publish").asJson)),
        "workspaceGrants" -> Json.arr(Json.obj("componentId" -> owner.asJson, "workspaceId" -> _workspace.asJson, "access" -> "manage".asJson)))
      When("the complete binding is checked")
      Then("preparation admits it")
      DelegateTask.publicationBindingC(input, _policy_(target), plan, _root).isSuccess shouldBe true
      When("one required part is absent or belongs elsewhere")
      Then("preparation refuses it")
      Vector("workspaces", "sbtPrograms", "grants", "workspaceGrants").foreach { field =>
        withClue(field) { DelegateTask.publicationBindingC(input, _policy_(target), plan.mapObject(_.remove(field)), _root).isSuccess shouldBe false }
      }
      DelegateTask.publicationBindingC(input, _policy_(target), plan, "/specification/other").isSuccess shouldBe false
      Vector(None, _policy_(target.copy(identity = "other-target")), _policy_(target.copy(component = "org.example.Other")),
        _policy_(target.copy(workspace = "other-workspace"))).foreach { policy =>
        DelegateTask.publicationBindingC(input, policy, plan, _root).isSuccess shouldBe false
      }
      When("the request needs no publication or belongs to the requester")
      Then("no publication binding is required")
      val unpublished = input.copy(delegation = Some(contract.copy(publicationTarget = None, artifactCoordinates = Vector.empty)))
      Vector(unpublished, requester).foreach { value =>
        DelegateTask.publicationBindingC(value, None, Json.obj(), _root).isSuccess shouldBe true
      }
    }

    "refuse a missing publication setup before the request is handed over" in {
      Given("a destination request, its publication target and a host plan without the publication program")
      val requester = DelegateTaskRequesterRoutingFixture.input("publication-preparation")
      val destination = requester.copy(delegation = requester.delegation.copy(role = "destination"))
      val contract = destination.delegation
      val policy = Some(LocalPublicationRuntime.Policy("workflow",
        DataStore.CollectionId.EntityStore(EntityCollectionId("spec", "publication", "entries")),
        Vector(LocalPublication.Target(contract.publicationTarget.get, contract.componentIdentity, _workspace))))
      val owner = SmWorkflowComponent.componentId.name
      val incomplete = Json.obj(
        "workspaces" -> Json.arr(Json.obj("identity" -> _workspace.asJson, "root" -> _root.asJson)),
        "sbtPrograms" -> Json.arr(),
        "grants" -> Json.arr(Json.obj("componentId" -> owner.asJson, "capabilities" -> Vector("publish").asJson)),
        "workspaceGrants" -> Json.arr(Json.obj("componentId" -> owner.asJson, "workspaceId" -> _workspace.asJson, "access" -> "manage".asJson)))
      val complete = incomplete.mapObject(_.add("sbtPrograms", Json.arr(Json.obj("target" -> _workspace.asJson,
        "operation" -> "publish-local".asJson, "capability" -> "publish".asJson))))
      var reads = 0
      def _prepare_(input: V.DelegateTaskInput, plan: Json) =
        DelegateTask.preparePublicationC(input, policy, _root) { reads += 1; Consequence.success(plan) }
      When("the request is prepared")
      Then("a missing program or capability is refused and a complete setup is admitted")
      _prepare_(destination, incomplete).isSuccess shouldBe false
      _prepare_(destination, complete.mapObject(_.remove("grants"))).isSuccess shouldBe false
      _prepare_(destination, complete).isSuccess shouldBe true
      DelegateTask.preparePublicationC(destination, None, _root)(Consequence.success(complete)).isSuccess shouldBe false
      reads shouldBe 3
      And("a request without a publication, or for the requester, does not read the plan")
      val unpublished = destination.copy(delegation = contract.copy(publicationTarget = None, artifactCoordinates = Vector.empty))
      Vector(unpublished, requester).foreach(input => _prepare_(input, incomplete).isSuccess shouldBe true)
      reads shouldBe 3
    }
  }
}
