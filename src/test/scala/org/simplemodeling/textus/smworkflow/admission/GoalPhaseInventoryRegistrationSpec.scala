package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseOrderedProgression as O
import GoalPhaseRemainingPlanAdoption.InventoryRegistration
import SplitPhaseExplicitPartitionFixture.take

/** Pure host registration contract for a retained current-Step inventory proposal.
  * @since   Dec. 30, 2026
  * @version Dec. 30, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseInventoryRegistrationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _session = "actual-session"
  private val _step = O.Step("S1", "Complete the selected implementation", Vector("src/Product.scala"),
    Vector.empty, Vector("compile"))
  private val _shared = "docs/shared.md"
  private val _paths = Vector("build.sbt", _shared, "src/Supporting.scala", "src/Contract.scala",
    "tests/ProductSpec.scala", "tests/ContractSpec.scala", "docs/product.md", "docs/example.md")
  private val _current = O.Plan("goal-plan", "plan-1", "phase-1", "repository",
    Vector(_step, O.Step("S2", "Document the accepted behavior", Vector(_shared), Vector("S1"), Vector("test"))),
    Vector("test"))
  private val _proposed_revision = "plan-1-inventory-actual-session-27"
  private val _base = O.Snapshot("1" * 40, "2" * 40)
  private val _batch = InventoryRegistration.Batch(_session, _step.identity, _current.revision,
    _proposed_revision, _base, _paths)
  private val _registration_fields = Json.obj(
    "sessionId" -> _session.asJson,
    "stepIdentity" -> _step.identity.asJson,
    "currentRevision" -> _current.revision.asJson,
    "proposedRevision" -> _proposed_revision.asJson)
  private val _batch_json = _registration_fields.mapObject(_.add("base", _base.asJson).add("paths", _paths.asJson))

  private def _proposed(paths: Vector[String]): O.Plan =
    _current.copy(revision = _proposed_revision, steps = _current.steps.updated(0,
      _step.copy(ownedPaths = _step.ownedPaths ++ paths)))

  private def _select(registration: InventoryRegistration.Batch): Consequence[Vector[String]] =
    registration.selectC(_session, _step.identity, _current, _proposed(_paths), _base, retainedProposalMatches = true)

  "Current-Step inventory registration" should afterWord("in spec:goal-phase-remaining-plan-adoption, rule:R14") {
    "retain the scalar form and admit only its exact single-path append" in {
      Given("the original scalar host registration for a retained current Step")
      val wire = _registration_fields.mapObject(_.add("path", _paths.head.asJson))
      val legacy = InventoryRegistration(_session, _step.identity, _current.revision, _proposed_revision, _paths.head)

      When("the existing registration is decoded and used for matching and broader appends")
      val decoded = wire.as[InventoryRegistration]
      val selected = legacy.selectC(_session, _step.identity, _current, _proposed(_paths.take(1)))
      val broader = legacy.selectC(_session, _step.identity, _current, _proposed(_paths.take(2)))

      Then("the original wire shape and the single-path scope remain usable")
      decoded shouldBe Right(legacy)
      take(selected) shouldBe _paths.take(1)
      broader.isSuccess shouldBe false
    }

    "select the complete ordered append including the path owned by another Step" in {
      Given("eight exact Step additions and an existing candidate path owned by the later Step")
      _current.phaseOwnedPaths.filter(_paths.contains) shouldBe Vector(_shared)
      val decoded = _batch_json.as[InventoryRegistration]

      When("the matching batch selects the actual retained proposal on its original base")
      val selected = _select(_batch)

      Then("the Step append stays complete and ordered, with seven new host paths")
      decoded shouldBe Right(_batch)
      take(selected) shouldBe _paths
      take(selected).filterNot(_current.phaseOwnedPaths.contains).size shouldBe 7
    }

    "refuse an omitted, extra or reordered path in either side of an otherwise bound registration" in {
      Given("a retained append and valid literal scope variants")
      val variants = Vector(_paths.dropRight(1), _paths :+ "docs/extra.md", _paths.reverse)

      When("the variants are registered against the retained eight, or submitted against its exact registration")
      val registrations = variants.map(paths => _select(_batch.copy(paths = paths)))
      val proposals = variants.map(paths =>
        _batch.selectC(_session, _step.identity, _current, _proposed(paths), _base, retainedProposalMatches = true))

      Then("partial, broader and reordered matches cannot supply candidate paths")
      (registrations ++ proposals).foreach(_.isSuccess shouldBe false)
    }

    "keep the batch inactive across a different Session, Step, predecessor, effective revision or original base" in {
      Given("the same eight literal paths declared for another host binding")
      val variants = Vector(
        _batch.copy(sessionId = "another-session"),
        _batch.copy(stepIdentity = "S2"),
        _batch.copy(currentRevision = "older-plan"),
        _batch.copy(proposedRevision = "another-effective-revision"),
        _batch.copy(base = _base.copy(head = "3" * 40)),
        _batch.copy(base = _base.copy(tree = "4" * 40)))

      When("each declaration is considered from the actual retained Decision")
      val selected = variants.map(_select)

      Then("none contributes paths to the host scope")
      selected.map(take(_)) shouldBe Vector.fill(variants.size)(Vector.empty[String])
    }

    "refuse a different proposal even when it repeats the registered paths and effective revision" in {
      Given("the exact registered paths on the exact original base")
      val proposed = _proposed(_paths)

      When("the submitted proposal is not the one retained by the native Decision")
      val selected = _batch.selectC(_session, _step.identity, _current, proposed, _base, retainedProposalMatches = false)

      Then("the host setting supplies no authority to substitute the proposal")
      selected.isSuccess shouldBe false
    }

    "reject malformed and ambiguous registrations before they can project candidate paths" in {
      Given("the batch wire shape and variants that violate its closed literal contract")
      val invalidpaths = Vector(
        Vector.empty[String], _paths :+ _paths.head, _paths :+ "src/*.scala",
        _paths :+ "../outside.scala", _paths :+ "/absolute.scala", _paths :+ "src/.git/config")
        .map(paths => _batch_json.mapObject(_.add("paths", paths.asJson)))
      val invalidfields = Vector(
        _batch_json.mapObject(_.add("path", _paths.head.asJson)),
        _batch_json.mapObject(_.add("extra", true.asJson)),
        _batch_json.mapObject(_.remove("base")),
        _batch_json.mapObject(_.add("paths", Json.arr(Json.Null))),
        _batch_json.mapObject(_.add("base", _base.asJson.mapObject(_.add("extra", true.asJson)))),
        _batch_json.mapObject(_.add("base", _base.copy(tree = "not-a-git-object").asJson))) ++
        Vector("base", "paths", "sessionId", "stepIdentity", "currentRevision", "proposedRevision")
          .map(key => _batch_json.mapObject(_.add(key, Json.Null)))

      When("the host decoder reads these malformed declarations")
      val decoded = (invalidpaths ++ invalidfields).map(_.as[InventoryRegistration])

      Then("every declaration refuses without falling back to legacy registration")
      decoded.foreach(_.isLeft shouldBe true)
    }
  }
}
