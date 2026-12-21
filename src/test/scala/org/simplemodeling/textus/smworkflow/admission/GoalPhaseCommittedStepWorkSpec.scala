package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseNativeCandidate as C
import GoalPhaseCommittedStepWork as W
import GoalPhaseOrderedProgression as O
import SplitPhaseExplicitPartitionFixture.take

/** Specification-owned native-shaped values, never installed Git or authority evidence.
  * @since   Nov.  9, 2026
  * @version Nov.  9, 2026
  */
private[admission] object CommittedStepWorkSpecificationFixture {
  val base = O.Snapshot("a" * 40, "b" * 40)
  val intermediate = O.Snapshot("c" * 40, "d" * 40)
  val checkpoint = O.Snapshot("e" * 40, "f" * 40)
  val proof = O.CandidateContinuation(checkpoint, Vector(
    O.HistoryCommit(checkpoint.head, checkpoint.tree, Vector(intermediate.head)),
    O.HistoryCommit(intermediate.head, intermediate.tree, Vector(base.head)),
    O.HistoryCommit(base.head, base.tree, Vector.empty)))
  val commit = O.Commit(checkpoint.head, intermediate.head, checkpoint.tree)
  val paths = Vector("src/one.scala")
  val diff = "diff --git a/src/one.scala b/src/one.scala\n--- a/src/one.scala\n+++ b/src/one.scala\n@@ -1 +1 @@\n-old\n+new\n"
  val plan = O.Plan("checkpoint-plan", "1", "CHECKPOINT-A", "sm-workflow", Vector(
    O.Step("S1", "Accept existing selected work after current checks and review", Vector("src"), Vector.empty, Vector("focused")),
    O.Step("S2", "Continue remaining work", Vector("docs"), Vector("S1"), Vector("focused"))), Vector("phase"))
  val started = take(O.startC(plan, base))
  val inspecting = take(started.acceptC(O.SemanticCompleted(started.next.asInstanceOf[O.Semantic].key, "Specification implementation")))
  val validation = take(inspecting.acceptC(O.CandidateContinuationObserved(checkpoint, proof)))
  private val _empty = take(InstanceRecord(InstanceIdentity("checkpoint-spec-session"),
    take(GoalPhaseRuntimeCatalog.loadC()).definition, initialRevision, Lifecycle.NotStarted, None,
    CorrelationReference("checkpoint-spec-correlation"), CausationReference("checkpoint-spec-start"),
    None, None, None, Vector.empty).validateC)
  private val _inspection = take(_empty.appendC(_empty.revision,
    GoalPhaseNativeRun.history(_empty, "phase.InspectCandidate", "specification-implementation")))
  val originalRecord = take(_inspection.appendC(_inspection.revision,
    GoalPhaseNativeRun.history(_inspection, "phase.Validation", "ordered-candidate:candidate")))
  val original = C.Payload("1", "S1", Vector("src"), Vector("src"), Some(checkpoint), Vector.empty, Some(""), Some(proof))
  val work = W.Work(ContextReference(originalRecord.identity.value, originalRecord.revision.value.toString), base, proof, paths, diff)
  val qualified = original.copy(committedWork = Some(work))
  val requiredReview = take(validation.requireCommittedWorkReviewC)
  val reviewed = {
    val checked = take(requiredReview.acceptC(O.ChecksObserved(checkpoint, Vector("focused"), "spec-current-checks", true)))
    take(checked.acceptC(O.ReviewAdmitted(checked.next.asInstanceOf[O.Semantic].key, checkpoint,
      "spec-current-checks", "spec-independent-review", O.ReviewOutcome.Accept)))
  }
  val closed = take(reviewed.acceptC(O.ExistingStepWorkAccepted(commit, proof, paths)))
  val upstream = O.Snapshot("1" * 40, "2" * 40)
  val mergeProof = proof.copy(lineage = proof.lineage.updated(0,
    proof.lineage.head.copy(parents = Vector(intermediate.head, upstream.head))))
  val mergeOriginal = original.copy(continuation = Some(mergeProof))
  val mergeWork = work.copy(continuation = mergeProof,
    upstream = Some(W.Upstream(upstream, paths, Vector("docs/imported.md"), Vector("lib/resolved.scala"))))
  val mergeQualified = mergeOriginal.copy(committedWork = Some(mergeWork))
}

/** Pure candidate qualification and wire compatibility; no live effect proof.
  * @since   Nov.  9, 2026
  *  version Nov.  9, 2026
  * @version Dec. 22, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseCommittedStepWorkSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import CommittedStepWorkSpecificationFixture as F
  "Committed Step work qualification" should {
    "preserve the original empty pending delta and expose complete committed work separately" in {
      Given("P611-CHECKPOINT-A-01: a pure unchecked candidate at a clean linear checkpoint")
      val saved = C.Saved(F.originalRecord, F.original)
      When("qualification eligibility and full-work accessors interpret the original and supplement")
      val eligible = W.eligible(F.validation, saved)
      Then("the original remains literal and only the supplement selects the complete work")
      eligible shouldBe true
      W.bound(F.qualified, F.work) shouldBe true
      F.qualified.copy(committedWork = None) shouldBe F.original
      F.qualified.changedPaths shouldBe Vector.empty
      F.qualified.diff shouldBe Some("")
      C.workPaths(F.original) shouldBe Vector.empty
      C.workDiff(F.original) shouldBe Some("")
      C.workPaths(F.qualified) shouldBe F.paths
      C.workDiff(F.qualified) shouldBe Some(F.diff)
      F.requiredReview.generation shouldBe F.validation.generation
      F.requiredReview.repairs shouldBe F.validation.repairs
      F.requiredReview.ordinaryRepairs shouldBe F.validation.ordinaryRepairs
      F.requiredReview.base shouldBe F.validation.base
      F.requiredReview.completed shouldBe F.validation.completed
    }

    "refuse pending changes, wrong Step, non-linear ancestry and already checked subjects" in {
      Given("the original pure qualification subject and independent crossed variants")
      val merge = F.proof.copy(lineage = F.proof.lineage.updated(1,
        F.proof.lineage(1).copy(parents = Vector(F.base.head, F.upstream.head))))
      val crossed = Vector(F.original.copy(changedPaths = F.paths), F.original.copy(diff = Some(F.diff)),
        F.original.copy(step = "S2"), F.original.copy(candidate = Some(F.checkpoint.copy(tree = F.base.tree))),
        F.original.copy(continuation = Some(merge)), F.qualified)
      val checked = take(F.requiredReview.acceptC(O.ChecksObserved(F.checkpoint, Vector("focused"), "checked", true)))
      When("each variant asks for initial qualification")
      val admitted = crossed.map(p => W.eligible(F.validation, C.Saved(F.originalRecord, p)))
      Then("no existing evidence is reinterpreted as coverage of a new subject")
      admitted shouldBe Vector.fill(crossed.size)(false)
      W.eligible(checked, C.Saved(F.originalRecord, F.original)) shouldBe false
      W.valid(F.work.copy(continuation = merge)) shouldBe false
      W.valid(F.work.copy(paths = Vector.empty)) shouldBe false
      W.valid(F.work.copy(paths = Vector("../outside"))) shouldBe false
      W.bound(F.qualified, F.work.copy(acceptedTip = F.intermediate)) shouldBe false
    }

    "bind the supplemental view to exact adjacent native history, source, Step and ownership" in {
      Given("a specification-owned original record and its canonical adjacent supplement")
      val original = C.Saved(F.originalRecord, F.original)
      val record = take(F.originalRecord.appendC(F.originalRecord.revision,
        GoalPhaseNativeRun.history(F.originalRecord, "phase.Validation", "ordered-candidate:committed-work")))
      val supplement = C.Saved(record, F.qualified)
      val crossedRecord = take(F.originalRecord.appendC(F.originalRecord.revision,
        GoalPhaseNativeRun.history(F.originalRecord, "phase.Validation", "ordered-candidate:unrelated")))
      val invalid = Vector(supplement.copy(record = F.originalRecord), supplement.copy(record = crossedRecord),
        supplement.copy(payload = F.qualified.copy(sourceRevision = "2")),
        supplement.copy(payload = F.qualified.copy(step = "S2")),
        supplement.copy(payload = F.qualified.copy(committedWork = Some(F.work.copy(paths = Vector("docs/foreign.md"))))),
        supplement.copy(payload = F.qualified.copy(committedWork = Some(F.work.copy(originalCandidate =
          ContextReference("crossed-session", F.work.originalCandidate.revision))))))
      When("the pure native relation is checked without loading or appending storage")
      val valid = W.relationC(original, supplement, F.validation)
      val refused = invalid.map(W.relationC(original, _, F.validation))
      Then("only the exact source supplement is structurally eligible; this grants no native effect authority")
      valid.isSuccess shouldBe true
      refused.foreach(_.isSuccess shouldBe false)
      original.payload shouldBe F.original
      original.record shouldBe F.originalRecord
    }
  }

  "A two-parent merge checkpoint" should {
    "qualify with its first-parent ancestry and retain both parents in order" in {
      Given("a clean checkpoint that merges an upstream into the linear Step history")
      val saved = C.Saved(F.originalRecord, F.mergeOriginal)
      When("eligibility, the supplement and the literal Commit interpret the merge")
      val eligible = W.eligible(F.validation, saved)
      Then("the first parent remains the Commit parent and the second remains a distinct import")
      eligible shouldBe true
      W.bound(F.mergeQualified, F.mergeWork) shouldBe true
      F.mergeWork.continuation.lineage.head.parents shouldBe Vector(F.intermediate.head, F.upstream.head)
      O.qualifiedCheckpointValid(F.base, F.mergeProof, F.commit) shouldBe true
      O.qualifiedCheckpointValid(F.base, F.mergeProof, F.commit.copy(parent = F.upstream.head)) shouldBe false
      C.workPaths(F.mergeQualified) shouldBe F.paths
      C.workDiff(F.mergeQualified) shouldBe Some(F.diff)
    }

    "refuse reversed, additional or missing upstream facts" in {
      Given("independent corruptions of the parent order and import")
      def _parents_(values: String*) = F.mergeProof.copy(lineage = F.mergeProof.lineage.updated(0,
        F.mergeProof.lineage.head.copy(parents = values.toVector)))
      val imported = F.mergeWork.upstream.get
      val invalid = Vector(
        F.mergeWork.copy(continuation = _parents_(F.upstream.head, F.intermediate.head)),
        F.mergeWork.copy(continuation = _parents_(F.intermediate.head, F.upstream.head, "3" * 40)),
        F.mergeWork.copy(upstream = None), F.work.copy(upstream = Some(imported)),
        F.mergeWork.copy(upstream = Some(imported.copy(parent = F.base))),
        F.mergeWork.copy(upstream = Some(imported.copy(imported = F.paths))),
        F.mergeWork.copy(upstream = Some(imported.copy(adopted = Vector("src/absent.scala")))),
        F.mergeWork.copy(upstream = Some(imported.copy(resolved = imported.imported))),
        F.mergeWork.copy(upstream = Some(imported.copy(imported = Vector("../outside")))))
      When("each purported work is validated")
      val values = invalid.map(W.valid)
      Then("no crossed parent or import is accepted")
      values shouldBe Vector.fill(invalid.size)(false)
    }

    "attribute every changed path by ownership and upstream content" in {
      Given("owned and foreign paths, each with upstream or merged content")
      val changed = Vector("docs/imported.md", "docs/resolved.md", "src/adopted.scala", "src/merged.scala")
      val distinct = Vector("docs/resolved.md", "src/earlier-step.scala", "src/merged.scala")
      When("the changes since the accepted tip are attributed")
      val value = W.attribute(changed, distinct, Vector("src/adopted.scala", "src/merged.scala"), F.upstream)
      Then("upstream implementation in owned paths stays Step work and foreign paths stay separate")
      value shouldBe W.Upstream(F.upstream, Vector("src/adopted.scala"), Vector("docs/imported.md"), Vector("docs/resolved.md"))
    }

    "select exact owned diff sections and refuse an absent path" in {
      Given("a complete diff whose content mentions another diff header")
      val foreign = "diff --git a/docs/imported.md b/docs/imported.md\n@@ -1 +1 @@\n-a\n+diff --git a/src/one.scala b/src/one.scala\n"
      val complete = foreign + F.diff
      When("the Step paths are selected")
      val selected = W.ownedDiffC(complete, F.paths)
      Then("only the exact Step section remains")
      take(selected) shouldBe F.diff
      W.ownedDiffC(complete, Vector("src/missing.scala")).isSuccess shouldBe false
      W.ownedDiffC(complete, Vector.empty).isSuccess shouldBe false
    }

    "close the Step and remain a readable predecessor for later Steps" in {
      Given("an independently reviewed merge checkpoint")
      val seen = take(F.inspecting.acceptC(O.CandidateContinuationObserved(F.checkpoint, F.mergeProof)))
      val checked = take(take(seen.requireCommittedWorkReviewC).acceptC(
        O.ChecksObserved(F.checkpoint, Vector("focused"), "merge-checks", true)))
      val reviewed = take(checked.acceptC(O.ReviewAdmitted(checked.next.asInstanceOf[O.Semantic].key, F.checkpoint,
        "merge-checks", "merge-review", O.ReviewOutcome.Accept)))
      When("the existing merge is accepted and its closed Step is reread")
      val closed = take(reviewed.acceptC(O.ExistingStepWorkAccepted(F.commit, F.mergeProof, F.paths)))
      val restored = closed.completed.head.asJson.as[O.ClosedStep]
      Then("the next Step starts after the merge with the exact first-parent proof")
      restored shouldBe Right(closed.completed.head)
      closed.stage shouldBe O.Stage.Implementation
      closed.tipSnapshot shouldBe F.checkpoint
      O.acceptedPredecessorValid(closed.completed.head, F.base) shouldBe true
      O.acceptedPredecessorValid(closed.completed.head, F.upstream) shouldBe false
    }
  }
  "Requalification of an accepted empty candidate at Closing" should {
    "return to Validation with a new review assignment and unchanged accounting" in {
      Given("checks and review accepted for the literal empty delta of a merge checkpoint")
      val seen = take(F.inspecting.acceptC(O.CandidateContinuationObserved(F.checkpoint, F.mergeProof)))
      val checked = take(take(seen.requireCommittedWorkReviewC).acceptC(
        O.ChecksObserved(F.checkpoint, Vector("focused"), "empty-checks", true)))
      val closing = take(checked.acceptC(O.ReviewAdmitted(checked.next.asInstanceOf[O.Semantic].key, F.checkpoint,
        "empty-checks", "empty-review", O.ReviewOutcome.Accept)))
      When("the committed work is requalified")
      val current = take(closing.requalifyCommittedWorkC)
      Then("the old acceptance cannot close the Step and no repair is charged")
      W.closingEligible(closing, C.Saved(F.originalRecord, F.mergeOriginal)) shouldBe true
      W.eligible(closing, C.Saved(F.originalRecord, F.mergeOriginal)) shouldBe false
      current.stage shouldBe O.Stage.Validation
      current.checksReceipt shouldBe None
      current.reviewEvidence shouldBe None
      current.stepReviewRequired shouldBe true
      current.generation shouldBe closing.generation + 1
      current.repairs shouldBe closing.repairs
      current.ordinaryRepairs shouldBe closing.ordinaryRepairs
      current.completed shouldBe closing.completed
      current.candidate shouldBe closing.candidate
      current.plan shouldBe closing.plan
    }

    "bind the supplement to the exact Closing record that follows the original candidate" in {
      Given("retained checks and review between the original candidate and Closing")
      def _append_(from: InstanceRecord, stage: String, cause: String): InstanceRecord =
        take(from.appendC(from.revision, GoalPhaseNativeRun.history(from, "phase." + stage, cause)))
      val review = _append_(F.originalRecord, "Review", "ordered-validation:validation")
      val closing = _append_(review, "Closing", "ordered-review:accepted")
      val original = C.Saved(F.originalRecord, F.original)
      val supplement = C.Saved(_append_(closing, "Validation", W.closingCause), F.qualified)
      val attempted = _append_(closing, "Closing", "ordered-step-closure:intent")
      When("the exact and crossed supplements are related")
      val valid = W.closingRelationC(original, closing, supplement, F.reviewed)
      val invalid = Vector(W.closingRelationC(original, attempted, supplement, F.reviewed),
        W.closingRelationC(original, review, supplement, F.reviewed),
        W.closingRelationC(original, closing, supplement.copy(payload = F.original), F.reviewed),
        W.relationC(original, supplement, F.reviewed))
      Then("only the adjacent Closing successor is admitted")
      valid.isSuccess shouldBe true
      invalid.foreach(_.isSuccess shouldBe false)
    }

    "refuse unchecked, attempted and nonempty candidates" in {
      Given("states and candidates without an accepted empty Closing")
      val original = C.Saved(F.originalRecord, F.original)
      val pending = take(F.reviewed.acceptC(O.ClosureIntentSaved(F.checkpoint, "pending-intent")))
      When("requalification is requested")
      val states = Vector(F.validation, pending, F.closed).map(W.closingEligible(_, original))
      val changed = Vector(F.original.copy(changedPaths = F.paths), F.original.copy(diff = Some(F.diff)), F.qualified)
        .map(value => W.closingEligible(F.reviewed, C.Saved(F.originalRecord, value)))
      Then("every subject refuses")
      states shouldBe Vector(false, false, false)
      changed shouldBe Vector(false, false, false)
    }
  }
  "Committed work candidate v6" should {
    "round trip a merge supplement and omit upstream from linear work" in {
      Given("one linear and one merge supplement")
      val values = Vector(F.qualified, F.mergeQualified)
      When("the existing v6 codec retains them")
      val restored = values.map(value => C.codec.decode(C.codec.encode(value)))
      Then("both survive exactly and only the merge carries an import")
      restored shouldBe values.map(Right(_))
      F.work.asJson.asObject.get.contains("upstream") shouldBe false
      F.mergeWork.asJson.asObject.get.contains("upstream") shouldBe true
      F.work.asJson.mapObject(_.add("upstream", Json.Null)).as[W.Work].isLeft shouldBe true
    }

    "round trip the supplement and retain literal old v2 omission" in {
      Given("one old raw candidate and its separate qualified view")
      val old = C.codec.encode(F.original)
      val fresh = C.codec.encode(F.qualified)
      When("the versioned reader consumes both")
      val values = Vector(old, fresh).map(C.codec.decode)
      Then("only v6 carries committedWork and old pending facts do not change")
      old.hcursor.get[String]("schemaVersion").toOption shouldBe Some("sm-workflow.goal-phase-native-candidate.v2")
      old.hcursor.downField("payload").downField("committedWork").focus shouldBe None
      fresh.hcursor.get[String]("schemaVersion").toOption shouldBe Some("sm-workflow.goal-phase-native-candidate.v6")
      values shouldBe Vector(Right(F.original), Right(F.qualified))
    }

    "reject null, unknown, crossed and old-version smuggling without inferring acceptance" in {
      Given("the exact new candidate envelope and independent wire corruptions")
      val fresh = C.codec.encode(F.qualified)
      def _payload_(f: Json => Json): Json = fresh.mapObject(o => o.add("payload", f(o("payload").get)))
      val invalid = Vector(_payload_(_.mapObject(_.add("committedWork", Json.Null))),
        _payload_(_.mapObject(_.add("unknown", Json.True))),
        _payload_(_.mapObject(_.add("changedPaths", F.paths.asJson))),
        _payload_(_.mapObject(_.add("committedWork", F.work.copy(originalCandidate = ContextReference("other", "1")).asJson))),
        fresh.mapObject(_.add("schemaVersion", Json.fromString("sm-workflow.goal-phase-native-candidate.v2"))),
        C.codec.encode(F.original).mapObject(_.add("schemaVersion", Json.fromString("sm-workflow.goal-phase-native-candidate.v6"))))
      When("the candidate decoder reads each purported supplement")
      val values = invalid.map(C.codec.decode)
      Then("every malformed extension is refused")
      values.foreach(_.isLeft shouldBe true)
      F.validation.completed shouldBe empty
    }
  }
}
