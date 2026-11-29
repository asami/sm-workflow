package org.simplemodeling.textus.smworkflow.admission

import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseAdmissionResumeCandidate as R
import GoalPhaseOrderedProgression as O

/** @since   Nov. 29, 2026
  * @version Nov. 29, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseAdmissionResumeCandidateSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _steps = Vector("S-01", "S-02", "S-03")
  private val _protected_ids = Set("S-02", "C-RETAINED")
  private val _phase = """# Phase
    |
    |## Goal
    |Preserve the ordinary default.
    |
    |## Delivery
    |
    |### S-01 — Accepted
    |An earlier specification.
    |
    |### S-02 — Active
    |Require the original acceptance condition.
    |
    |### S-03 — Later
    |A later specification.
    |`provider-core` owns charge policy.
    |Billing records support charge attribution.
    |
    |#### Design
    |A later design detail.
    |
    |## Ownership and boundaries
    |The workflow owns admission and verification.
    |provider-core owns charge attribution. Reuse existing validation evidence.
    |Do not duplicate release work. Planning does not start a Session.
    |""".stripMargin
  private val _checklist = """# Checklist
    |
    |- [ ] Apply the ordinary defaults.
    |- [x] S-01: Recorded acceptance.
    |- [ ] S-02: Require original scope.
    |  Includes C-RETAINED.
    |- [ ] S-03: Prepare a later isolated case.
    |  Retain the resulting notes.
    |
    |- [ ] Confirm local publication.
    |""".stripMargin

  "Planning document applicability for retained Step checks" should {
    "admit later Phase design and scoped ownership details" in {
      Given("An active Step with independent later design and ownership sections.")
      val next = _phase.replace("A later specification.", "An expanded later specification.")
        .replace("A later design detail.", "A revised later design detail.")
        .replace("provider-core owns charge attribution.", "provider-core owns charge attribution, including billing records.")
      When("The retained and current Phase documents are compared for the active Step.")
      val result = R.phaseCompatible(_phase, next, _steps, 1, _protected_ids)
      Then("The Step keeps its original acceptance inputs.")
      result shouldBe true
    }

    "preserve ownership and express obligations across a later descriptive replacement" in {
      Given("An unchanged first ownership sentence and the same obligations wrapped around updated provider prose.")
      val next = _phase.replace("provider-core owns charge attribution. Reuse existing validation evidence.\n" +
        "Do not duplicate release work. Planning does not start a Session.",
        "provider-core owns charge attribution, including billing records. Reuse existing\n" +
          "validation evidence. Do not duplicate release work. Planning does not start\n" +
          "a Session.")
      When("The Phase variants are compared with and without a change to the existing obligation.")
      val weakened = next.replace("Do not duplicate release work.", "Release work may be duplicated.")
      val results = Vector(next, weakened).map(R.phaseCompatible(_phase, _, _steps, 1, _protected_ids))
      Then("The descriptive replacement preserves applicability and the altered obligation prevents it.")
      results shouldBe Vector(true, false)
    }

    "recognize a lowercase provider sentence in the original ownership prose" in {
      Given("The original ownership prose, committed provider wording and a further unstaged provider edit.")
      val ownership = "The workflow owns admission and verification."
      val opening = "sm-workflow owns task semantics, context assessment, Workflow and Admission."
      val base = _phase.replace(ownership, opening).replace("`provider-core` owns charge policy.",
        "A provider will supply later capacity.")
      val original = base.replace("provider-core owns charge attribution.",
        "textus-ai owns provider capability descriptors, generic execution and quota\nadmission.")
      val committed = original.replace("textus-ai owns provider capability descriptors, generic execution and quota\nadmission.",
        "`textus-ai-core` owns provider capability descriptors, generic execution and quota\n" +
          "admission, including daily-evidence refresh and daily/monthly route selection,\n" +
          "reservation and settlement. Phase 25.4 sm-workflow is a consumer of that new\nfunctionality.")
        .replace("A provider will supply later capacity.", "`textus-ai-core` owns and provides later capacity.\n" +
          "Daily-evidence refresh and daily/monthly route selection require organization and user accounting,\n" +
          "reservation and settlement.")
      val unstaged = committed.replace("reservation and settlement. Phase 25.4 sm-workflow is a consumer of that new",
        "organization and user accounting, reservation and settlement.\nPhase 25.4 sm-workflow is a consumer of that new")
      val changedownership = unstaged.replace(opening, "sm-workflow owns context assessment only.")
      When("The three retained and current versions are compared alongside a changed first ownership sentence.")
      val comparisons = Vector(original -> committed, committed -> unstaged, original -> unstaged, original -> changedownership)
      val results = comparisons.map { (before, after) => R.phaseCompatible(before, after, _steps, 1, _protected_ids) }
      Then("Provider prose may change across the commit and worktree while the original opening remains protected.")
      results shouldBe Vector(true, true, true, false)
    }

    "preserve acceptance sentences without imperative wording" in {
      Given("The ownership section also states how acceptance is established and who owns its evidence.")
      val before = _phase.replace("provider-core owns charge attribution.",
        "Compile and ADMISSION establish acceptance. provider-core owns acceptance evidence.")
      val after = Vector(
        before.replace("Compile and ADMISSION establish acceptance.", "A smoke test establishes acceptance."),
        before.replace("provider-core owns acceptance evidence.", "provider-core owns charge attribution."),
        before.replace("provider-core owns acceptance evidence.", "provider-core owns C-RETAINED."))
      When("Those statements are replaced inside the ownership section.")
      val admitted = after.filter(R.phaseCompatible(before, _, _steps, 1, _protected_ids))
      Then("The replacements cannot change how the active Step is accepted or where its evidence belongs.")
      admitted shouldBe empty
    }

    "preserve final approval and unscoped ownership statements" in {
      Given("The ownership section assigns final approval and contains an unrelated ownership statement.")
      val before = _phase.replace("provider-core owns charge attribution.",
        "requester owns final approval. requester owns phase reporting. provider-core owns final approval evidence.")
      val after = Vector(
        before.replace("requester owns final approval.", "implementer owns final approval."),
        before.replace("requester owns phase reporting.", "implementer owns phase reporting."),
        before.replace("provider-core owns final approval evidence.", "provider-core owns charge attribution."),
        before.replace("requester owns phase reporting.",
          "requester owns phase reporting. Phase 25.4 sm-workflow is a consumer of that new functionality."))
      When("The ownership projection is compared with each proposed change.")
      val admitted = after.filter(R.phaseCompatible(before, _, _steps, 1, _protected_ids))
      Then("Approval and unrelated ownership stay fixed, and a consumer claim requires an adjacent scoped producer.")
      admitted shouldBe empty
    }

    "require a paired responsibility and unfenced later evidence for ownership edits" in {
      Given("The later Step establishes one producer, while other producer claims and responsibilities are unproven.")
      val responsibility = "provider-core owns charge attribution."
      val withpush = _phase.replace("A later design detail.", "Repository synchronization and push are discussed later.")
      val fenced = _phase.replace("`provider-core` owns charge policy.\nBilling records support charge attribution.",
        "```markdown\n`provider-core` owns charge policy.\nBilling records support charge attribution.\n```")
      val nested = _phase.replace("`provider-core` owns charge policy.\nBilling records support charge attribution.",
        "- ```\n  `provider-core` owns billing records.\n  ```\n- ```\n  example\n  ```")
      val withdetails = _phase.replace(responsibility, "provider-core owns charge attribution, including billing records.")
      val edits = Vector(
        _phase.replace(responsibility, responsibility + " provider-core owns settlement reporting."),
        withpush.replace(responsibility, responsibility + " provider-core owns repository synchronization and push."),
        withpush.replace(responsibility, "provider-core owns charge attribution, including repository synchronization and push."),
        _phase.replace(responsibility, "provider-core owns charge attribution, including procurement records."),
        fenced.replace(responsibility, "provider-core owns charge attribution, including billing records."),
        nested.replace(responsibility, "provider-core owns charge attribution, including billing records."))
      When("The edited ownership statements are compared with their original responsibilities.")
      val admitted = edits.filter(R.phaseCompatible(_phase, _, _steps, 1, _protected_ids))
      val stripped = R.phaseCompatible(withdetails, _phase, _steps, 1, _protected_ids)
      Then("A new responsibility, protected effect, unsupported suffix or fenced-only producer cannot justify the change.")
      admitted shouldBe empty
      stripped shouldBe false
    }

    "preserve the Phase preamble, global requirements, current Step and earlier work" in {
      Given("An active Step and a selection of non-later planning changes.")
      val originals = Vector("# Phase", "Preserve the ordinary default.", "An earlier specification.",
        "Require the original acceptance condition.", "### S-03 — Later", "## Ownership and boundaries")
      val edits = Gen.oneOf(originals)
      When("The comparison encounters a changed protected part of the Phase document.")
      val property = Prop.forAll(edits) { original =>
        !R.phaseCompatible(_phase, _phase.replace(original, "Altered requirement"), _steps, 1, _protected_ids)
      }
      Then("The document cannot establish use of the retained checks for the new candidate.")
      Test.check(Test.Parameters.default, property).passed shouldBe true
    }

    "refuse a later edit that refers to active work or embeds a selected plan" in {
      Given("Three superficially later changes with an active Step, acceptance identity or plan definition.")
      val introduced = Vector("This changes S-02.", "Also remove C-RETAINED.",
        "```sm-workflow-plan\n{}\n```")
      val edits = introduced.map(line => _phase.replace("A later design detail.", line))
      When("Each changed document is compared with the original active Step scope.")
      val admitted = edits.filter(R.phaseCompatible(_phase, _, _steps, 1, _protected_ids))
      Then("None of those changes qualify as independent later-Step prose.")
      admitted shouldBe empty
    }

    "admit later checklist items and their indentation continuations" in {
      Given("A checklist with protected entries and a later Step item.")
      val next = _checklist.replace("Prepare a later isolated case.\n  Retain the resulting notes.",
        "Prepare two later cases.\n\n  Retain the resulting notes and decisions.\n- [ ] S-03: Record follow-up.")
      When("The original and current checklist are projected on active scope.")
      val result = R.checklistCompatible(_checklist, next, _steps, 1, _protected_ids)
      Then("The active, earlier and global entries match.")
      result shouldBe true
    }

    "protect global checklist text, active continuations and references from later items" in {
      Given("Proposed changes to general, previous, active and crossed checklist content.")
      val edits = Vector(
        _checklist.replace("Apply the ordinary defaults.", "Skip a required check."),
        _checklist.replace("Recorded acceptance.", "Tentative acceptance."),
        _checklist.replace("  Includes C-RETAINED.", "  Drops C-RETAINED."),
        _checklist.replace("  Retain the resulting notes.", "  Reassign C-RETAINED."),
        _checklist.replace("- [ ] Confirm local publication.", "- [ ] Unknown: Confirm local publication."))
      When("The comparison tests those changes for the active Step.")
      val admitted = edits.filter(R.checklistCompatible(_checklist, _, _steps, 1, _protected_ids))
      Then("The changes cannot authorize a replacement candidate.")
      admitted shouldBe empty
    }
  }

  "Retained planning proof" should {
    "bind the new index to a linear successor of the original HEAD and the exact Step tip" in {
      Given("A new document-only checkpoint above the original HEAD and an older accepted tip.")
      val tip = O.Snapshot(_oid('a'), _oid('b'))
      val original = O.Snapshot(_oid('c'), _oid('d'))
      val parent = O.Snapshot(_oid('e'), _oid('f'))
      val lineage = Vector(O.HistoryCommit(parent.head, parent.tree, Vector(original.head)),
        O.HistoryCommit(original.head, tip.tree, Vector(tip.head)), O.HistoryCommit(tip.head, tip.tree, Vector.empty))
      val phase = "docs/planning/delivery.md"
      val checklist = "docs/planning/criteria.md"
      val proof = R.Proof(O.Snapshot(parent.head, _oid('1')), O.CandidateContinuation(parent, lineage),
        Vector(R.Document(phase, _oid('2'), _oid('3'))), phase, checklist)
      When("The saved shape is checked with the actual anchors and document paths, and with crossed evidence.")
      val merged = proof.copy(continuation = proof.continuation.copy(lineage =
        lineage.updated(0, lineage.head.copy(parents = Vector(original.head, _oid('4'))))))
      val results = Vector(R.valid(proof, tip, original), R.valid(merged, tip, original),
        R.valid(proof, tip.copy(tree = _oid('5')), original), R.valid(proof, tip, original.copy(head = _oid('6'))),
        R.valid(proof.copy(phasePath = checklist), tip, original),
        R.valid(proof.copy(phasePath = "docs/planning/other.md"), tip, original))
      Then("Only the linear proof with its actual anchors and distinct bound paths is eligible.")
      results shouldBe Vector(true, false, false, false, false, false)
    }
  }

  private def _oid(value: Char): String = value.toString * 40
}
