package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.generic.auto.*
import io.circe.parser.parse
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.{GitObjectId, GitPath, GitTreeChange}
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import RepositorySyncReviewInputContinuation as R
import RepositorySyncValidationContinuation as N
import RepositorySyncNativeMergeValidation as C
import RepositorySyncNativeMergeReview as M
import RepositorySyncDocumentInputs as D
import RepositorySyncProgramImpact as P
import RepositorySyncNativeProgressStore as S
import RepositorySyncManagedGitObservation as G
import RepositorySyncPostReviewValidation as V
import SplitPhaseExplicitPartitionFixture.take

/** Pure specification facts only: none of these values proves native effects,
  * genuine successful processes, independent live judgment or stored history.
  * The installed two-stage specification supplies actual lifecycle evidence.
  */
private[admission] object RepositorySyncReviewInputContinuationFixture {
  val checks = Vector(C.Check("compile1", 1, WorkflowSbtValidation.Kind.Compile),
    C.Check("test2", 2, WorkflowSbtValidation.Kind.Test), C.Check("lint3", 3, WorkflowSbtValidation.Kind.FixCheck))
  val paths = Vector("README.md", "docs/guide.md", "scripts/probe.py", "skills/probe/SKILL.md", "src/Input.scala", "value.txt")
  val scopes = Vector("scripts", "skills", "src", "value.txt")
  val original = D.Assessment(paths, Vector("src/Input.scala", "value.txt"),
    Vector("README.md", "scripts/probe.py", "skills/probe/SKILL.md"), Vector.empty, "Pure original host mapping")
  val proposed = D.Assessment(paths, Vector("scripts/probe.py", "skills/probe/SKILL.md", "src/Input.scala", "value.txt"),
    Vector.empty, Vector.empty, "Pure corrected host mapping")
  val mapping = D.Policy(Vector("README.md", "docs"), scopes, "Explicit pure fixture documentation and consumption")
  val impact = P.Policy(checks.map(check => P.Coverage(check, scopes, scopes, "Pure existing consumed input coverage")),
    checks, Vector("src", "value.txt"), "Actual-shaped source delta requires existing full checks", Vector.empty)
  val validation = C.Policy("review-input-fixture", 1, "required", "Pure retained ordered selection", checks, impact = Some(impact))
  val context = RepositorySyncManagedFetch.StartContext("selection", "invocation", "participant", "repository",
    "main", "origin", "main", "owned-upstream", "FULL_STATE")
  val observed = G.Observed("main", "a" * 40, "d" * 40,
    Vector(G.DirtyPath('M', ' ', "src/Input.scala", None)), Some("b" * 40), Some(G.Counts(1, 1)), Some("c" * 40))
  val reference = ContextReference("fixture-independent-classification-direction", "1")
  val answer = N.Answer("AdoptInputClassificationAndContinueReview", "Pure fixture classification direction", false, false)
  val target = R.Target("session", context, "component", "/specification/repository", "/specification/upstream.git",
    "20", "fixture-original-review-result", "",
    R.Candidate(R.NativeReference(ContextReference("session:native-pending-merge", "1"), "6"), observed, observed,
      observed.tree, "b" * 40, "merge", ""),
    R.NativeReference(ContextReference("session:native-merge-validated", "1"), "17"),
    R.Review("session:native-review:17", ContextReference("fixture-original-review-result", "1"), "20", "decision-needed"),
    original, Some(mapping), proposed, validation, checks, observed, observed.tree, Vector.empty, R.policy)
  val receipts = (Vector("index-local", "index-remote") ++ checks.map(_.identity)).zipWithIndex.map { (identity, index) =>
    C.Receipt(identity, "exited", Some(0), "", "", checks.lift(index - 2).map(check =>
      WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Succeeded, None, None)))
  }
  val request = M.Request("session", "17", observed.head, "b" * 40, observed.tree, paths,
    "complete local candidate diff\n", "complete remote candidate diff\n", "required", "Pure selected checks", checks.map(_.identity), receipts,
    uncertainties = original.unknownPaths.map("Unexamined unknown input: " + _))
  def binding(selected: R.Target = target, component: String = "component", participant: String = "participant",
    direction: String = answer.choice, ended: Boolean = false, accepted: Boolean = false,
    ref: ContextReference = reference) = R.bindingC(component, selected, direction, answer.rationale, participant, ref, ended, accepted)
}

/** Added registered Python coverage for two checked-in JSON examples, in a
  * candidate whose SBT checks already succeeded. The rows are pure declarations;
  * no process runs here.
  */
private[admission] object RepositorySyncAddedPythonCheckFixture {
  import org.goldenport.cncf.processexecution.*
  import org.goldenport.cncf.workspace.WorkspaceId
  import RepositorySyncReviewInputContinuationFixture as F

  val examples = Vector("examples/ai-profiles/live-review-diagnostic.json", "examples/ai-profiles/live-review-profiles.json")
  val root = java.nio.file.Path.of(F.target.root)
  val cases = Vector("LiveAiProfileCheckerSpec.test_checked_in_local_profile_configures_the_requested_caller",
    "LiveAiProfileCheckerSpec.test_checked_in_diagnostic_requests_the_expected_acceptance_condition")
    .map("scripts.tests.test_live_ai_profile." + _)
  def row(check: String): Json = Json.obj("target" -> "python-project".asJson, "checkIdentity" -> check.asJson,
    "purpose" -> "behavior".asJson, "identity" -> "python-unittest".asJson, "executable" -> "/usr/bin/python3".asJson,
    "fixedArguments" -> (Vector("-m", "unittest", "-v") ++ cases).asJson)
  def host(rows: Json*): Json = Json.obj("workspaces" -> Json.arr(Json.obj(
    "identity" -> "python-project".asJson, "root" -> root.toString.asJson)), "validationChecks" -> Json.arr(rows*))
  def check(identity: String, ordinal: Int): C.Check = C.Check(identity, ordinal, workspace = Some("python-project"),
    native = Some(WorkflowValidation.Request(identity, WorkflowValidation.Purpose.Test,
      WorkflowValidation.Selection(WorkflowValidation.SelectionKind.Selected, cases), "python-unittest", "python-project",
      None, None, None, "unittest-selected-v1", Some(row(identity)))))
  val python = check("live-profile-tests", 4)
  val binding = V.Binding.native(Vector(V.NativeObligation(python.identity, examples)))
  val plan = V.Plan(binding, python)
  private def _added(paths: Vector[String]) = (paths ++ examples).sorted
  val original = F.original.copy(changedPaths = _added(F.original.changedPaths), unknownPaths = _added(F.original.unknownPaths))
  val proposed = F.proposed.copy(changedPaths = _added(F.proposed.changedPaths), consumedPaths = _added(F.proposed.consumedPaths))
  val coverage = P.Coverage(python, examples, examples, "The selected cases read both checked-in examples")
  val impact = F.impact.copy(coverage = F.impact.coverage :+ coverage, fullChecks = F.checks :+ python,
    postReviewValidation = Some(binding))
  val validation = F.validation.copy(checks = F.checks :+ python, impact = Some(impact))
  val target = F.target.copy(originalInputs = original, proposedInputs = proposed,
    proposedPolicy = Some(F.mapping.copy(consumedPaths = F.mapping.consumedPaths :+ "examples")),
    validationPolicy = validation, applicabilityIssues = Vector.empty,
    continuationPolicy = R.supplementalPolicy, supplemental = Some(plan))
  private def _capture(text: String) = {
    val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
    ProcessExecutionCapture(bytes, bytes.size.toLong, false)
  }
  def summary(names: Vector[String], tail: String): String = names.map { name =>
    val method = name.split('.').last
    method + " (" + name + ") ... ok\n"
  }.mkString + "\n----------------------------------------------------------------------\n" + tail
  val passed = summary(cases, "Ran 2 tests in 0.010s\n\nOK\n")
  def receipt(added: C.Check, exit: Int, stderr: String): C.Receipt = {
    val request = added.native.get
    val selected = ValidationCheckTarget(take(WorkspaceId.parseC(request.workspace)), take(ValidationCheckId.parseC(request.check)))
    val raw = ProcessExecutionResult(ProcessExecutionTermination.Exited(exit), _capture(""), _capture(stderr),
      Vector.empty, 1L, request.binding)
    C.nativeReceipt(added.identity, take(WorkflowValidation.nativeObservationC(request,
      ValidationCheckExecutionResult(selected, ValidationCheckOperation.Run, raw, ValidationCheckPurpose.Behavior))))
  }
}

/** Strict v3 classification continuation, preserved historical codecs and real
  * production eligibility predicates. Native process evidence is separate.
  * @since   Nov.  3, 2026
  *  version Nov. 26, 2026
  * @version Dec. 22, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RepositorySyncReviewInputContinuationSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import RepositorySyncReviewInputContinuationFixture.*

  "formatted candidate reference" should {
    "retain original compatibility and reject crossed namespaces" in {
      val formatted = target.copy(candidate = target.candidate.copy(pending = target.candidate.pending.copy(reference = ContextReference("session:native-format-pending-merge", "1"))))
      R.decodeTarget(target.asJson) shouldBe Right(target)
      R.decodeTarget(formatted.asJson) shouldBe Right(formatted)
      R.decodeTarget(formatted.copy(candidate = formatted.candidate.copy(pending = formatted.candidate.pending.copy(reference = ContextReference("session:native-repair-1-format-pending-merge", "1")))).asJson).isLeft shouldBe true
    }
  }

  "Retained input classification" should {
    "retain the actual full checks for corrected documents without adding unselected lint" in {
      val documents = (1 to 20).map(i => s"docs/guide-$i.md").toVector.sorted
      val unclassified = D.Assessment(documents, Vector.empty, documents, Vector.empty, "Unclassified documents")
      val classified = unclassified.copy(unknownPaths = Vector.empty)
      val successfulChecks = checks.filterNot(_.kind == WorkflowSbtValidation.Kind.FixCheck)

      R.eligibilityIssues(unclassified, classified, validation, successfulChecks) shouldBe empty
      val retained = P.selectRetained(impact, classified, successfulChecks)
      retained.depth shouldBe "FULL"
      retained.checks shouldBe successfulChecks
      R.eligibilityIssues(unclassified, classified.copy(unknownPaths = documents.take(1)), validation, successfulChecks)
        .exists(_.startsWith("Unknown or unavailable inputs remain:")) shouldBe true
    }

    "require authenticated complete examined scope before reusing semantic coverage" in {
      val twenty = (1 to 20).map(i => s"input-$i.scala").toVector
      val issued = request.copy(changedPaths = twenty,
        uncertainties = twenty.map("Unexamined unknown input: " + _))
      val fourConflicts = twenty.take(4)
      val scope = M.ExaminedScope(twenty, Vector("local", "remote"), Vector.empty)
      val reviewed = M.Result("decision-needed", "Classify the twenty inputs", Vector.empty,
        Some(mapping), Some(scope))
      M.admitC(issued, reviewed, M.Policy("fixture", 1)).isSuccess shouldBe true
      M.fullyExamined(issued, reviewed) shouldBe true
      val encoded = M.resultCodec.encode(reviewed)
      M.resultCodec.decode(encoded) shouldBe Right(reviewed)
      val legacy = reviewed.copy(examinedScope = None)
      M.resultCodec.decode(M.resultCodec.encode(legacy)) shouldBe Right(legacy)
      M.fullyExamined(issued, legacy) shouldBe false
      M.fullyExamined(issued, reviewed.copy(examinedScope = Some(scope.copy(paths = twenty.drop(1))))) shouldBe false
      val question = M.OutstandingQuestion("conflict-1", fourConflicts, "Was the conflict resolved correctly?")
      M.fullyExamined(issued, reviewed.copy(examinedScope = Some(scope.copy(outstandingQuestions = Vector(question))))) shouldBe false
      M.fullyExamined(issued.copy(changedPaths = twenty :+ "new.scala"), reviewed) shouldBe false
      M.admitC(issued, reviewed.copy(examinedScope = Some(scope.copy(paths = twenty :+ "foreign.scala"))),
        M.Policy("fixture", 1)).isSuccess shouldBe false
      M.fullyExamined(issued.copy(uncertainties = Vector("Unexamined binary input: x")), reviewed) shouldBe false
    }

    "extend known documents and consumed paths with a partial review proposal" in {
      Given("a retained review classification of known inputs")
      val partial = D.Policy(Vector("README.md"), Vector("scripts", "skills"), "Classify the unknown inputs")
      When("the admitted review submits classifications only for the previously unknown inputs")
      val effective = D.withRetainedClassification(original, partial)
      Then("the effective mapping retains the original known inputs and the direction keeps the submitted policy")
      effective.documentPaths shouldBe Vector("README.md", "docs/guide.md")
      effective.consumedPaths shouldBe Vector("scripts", "skills", "src/Input.scala", "value.txt")
      val direction = take(R.semanticDirectionC(target.copy(proposedPolicy = Some(partial)),
        M.Result("decision-needed", "The exact submitted partial proposal", Vector.empty, Some(partial)), target.review.result))
      direction.target.proposedPolicy shouldBe Some(partial)
      direction.assessmentPolicy(None) shouldBe Some(effective)
    }

    "retain explicit conflicts and distinguish missing coverage from missing classification" in {
      Given("an explicit demotion and a newly consumed path outside the admitted validation scope")
      val partial = D.Policy(Vector("README.md", "value.txt"), Vector("scripts", "skills"), "A conflicting proposal")
      val effective = D.withRetainedClassification(original, partial)
      effective.documentPaths should contain("value.txt")
      effective.consumedPaths should not contain "value.txt"
      val uncovered = impact.copy(coverage = impact.coverage.map(c =>
        c.copy(affectedPaths = Vector("src", "value.txt", "skills"), inputPaths = Vector("src", "value.txt", "skills"))))
      When("the continuation checks the complete effective classification")
      val conflicts = R.eligibilityIssues(original, proposed.copy(consumedPaths = proposed.consumedPaths.filterNot(_ == "value.txt")),
        validation.copy(impact = Some(uncovered)), checks)
      Then("demotion and coverage are reported separately without inventing unknown paths")
      conflicts should contain("Previously consumed input was demoted: value.txt")
      conflicts should contain("New consumed input has no actual selected program input coverage: scripts/probe.py")
      conflicts.exists(_.startsWith("Unknown or unavailable inputs remain:")) shouldBe false
    }
  }

  "Retained candidate Test scope" should {
    "refuse Admission reuse after a document becomes a consumed program input" in {
      Given("an issued source Admission check and a newly classified build-consumed document")
      val check = C.Check("source-test", 1, testScope = Some("admission"))
      val full = C.Check("full-test", 2)
      val policy = P.Policy(Vector(P.Coverage(check.copy(testScope = None), Vector("src", "docs"),
        Vector("src", "docs"), "Declared coverage")), Vector(full), Vector.empty, "Full for wider inputs", Vector.empty)
      val original = D.Assessment(Vector("docs/schema.md", "src/Input.scala"), Vector("src/Input.scala"),
        Vector("docs/schema.md"), Vector.empty, "Retained candidate")
      val proposed = original.copy(consumedPaths = original.changedPaths, unknownPaths = Vector.empty)
      When("review-input reconstruction compares the proposed inputs to the issued scoped checks")
      val selected = P.selectRetained(policy, proposed, Vector(check))
      Then("the stronger Full requirement cannot be fulfilled by the retained Admission observation")
      selected.depth shouldBe "FULL"
      selected.checks shouldBe Vector(full)
      R.eligibilityIssues(original, proposed, C.Policy("scope-policy", 1, "required", policy.reason,
        policy.checks, impact = Some(policy)), Vector(check)).exists(_.contains("different ordered checks")) shouldBe true
    }

    "retain a required Full check across bounded repair or input reclassification" in {
      Given("the original full candidate requirement and a separate exact TestOnly repair duty")
      val full = C.Check("full-test", 2)
      val repair = C.Check("focused-repair", 3, WorkflowSbtValidation.Kind.TestOnly)
      val policy = P.Policy(Vector(P.Coverage(repair, Vector("src"), Vector("src"), "Affected repair")),
        Vector(full), Vector.empty, "Full candidate coverage", Vector.empty)
      val inputs = D.Assessment(Vector("src/Input.scala"), Vector("src/Input.scala"), Vector.empty, Vector.empty, "Same candidate")
      When("the original issued selection is reconstructed after the bounded behavior check")
      val selected = P.selectRetained(policy, inputs, Vector(full))
      Then("focused repair stays separate and cannot replace the candidate's Full requirement")
      selected.checks shouldBe Vector(full)
      repair.effectiveTestScope shouldBe org.goldenport.cncf.processexecution.SbtTestScope.Full
      selected.checks should not contain repair
    }
  }

  "Retained Git submodule references" should {
    "reclassify a covered pointer update with the same successful check selection" in {
      Given("an old assessment that treated a consumed submodule's two commit IDs as unavailable blobs")
      val path = "ai/directive"
      val before = Some(take(GitObjectId.parseC("1" * 40)))
      val after = Some(take(GitObjectId.parseC("2" * 40)))
      val change = GitTreeChange("160000", "160000", before, after, "M", take(GitPath.parseC(path)))
      val old = D.Assessment(Vector(path), Vector(path), Vector(path), Vector.empty, "Historical file-only classifier")
      val policy = mapping.copy(consumedPaths = Vector("ai"))
      val selected = validation.copy(impact = Some(impact.copy(fullPaths = Vector("ai"), coverage = impact.coverage.map(c =>
        c.copy(affectedPaths = Vector("ai"), inputPaths = Vector("ai"))))))
      When("the actual entry modes are used to build the proposed assessment")
      val current = take(D.assessChangesC(Vector(change), Some(policy), _ => fail("Gitlink commit IDs are never read as blobs")))
      val described = target.copy(originalInputs = old, proposedPolicy = Some(policy), proposedInputs = current, validationPolicy = selected)
      Then("the unchanged consumed input gains a detailed-review reference with the original checks still applicable")
      current.consumedPaths shouldBe Vector(path)
      current.gitlinkPaths shouldBe Vector(path)
      current.unknownPaths shouldBe empty
      R.eligibilityIssues(old, current, selected, checks) shouldBe empty
      R.availableChoices(described) should contain("AdoptInputClassificationAndContinueReview")
      R.decodeTarget(described.asJson) shouldBe Right(described)
      old.asJson.hcursor.downField("gitlinkPaths").focus shouldBe None
      old.asJson.as[D.Assessment] shouldBe Right(old)
    }

    "classify link additions updates and removals across arbitrary paths while preserving file checks" in {
      Given("a mixed-mode path, several unmapped links, a Git submodule configuration and a binary file")
      val before = Some(take(GitObjectId.parseC("1" * 40)))
      val after = Some(take(GitObjectId.parseC("2" * 40)))
      val blob = take(GitObjectId.parseC("3" * 40))
      val config = take(GitObjectId.parseC("4" * 40))
      val mixed = take(GitPath.parseC("ai/mixed"))
      val changes = Vector(GitTreeChange("160000", "160000", before, after, "M", mixed),
        GitTreeChange("100644", "160000", Some(blob), after, "T", mixed),
        GitTreeChange("160000", "160000", before, after, "M", take(GitPath.parseC("docs/external"))),
        GitTreeChange("000000", "160000", None, after, "A", take(GitPath.parseC("components/new"))),
        GitTreeChange("160000", "000000", before, None, "D", take(GitPath.parseC("vendor/removed"))),
        GitTreeChange("000000", "100644", None, Some(config), "A", take(GitPath.parseC(".gitmodules"))),
        GitTreeChange("000000", "100644", None, Some(blob), "A", take(GitPath.parseC("ai/file"))))
      When("the current assessment reads its ordinary file objects")
      val assessed = take(D.assessChangesC(changes, Some(mapping.copy(consumedPaths = Vector("ai"))), oid => {
        Vector(blob, config) should contain(oid)
        Consequence.success(Some(oid == config))
      }))
      Then("typed link changes are consumed at every location and only mixed-mode input remains unknown")
      assessed.gitlinkPaths shouldBe Vector("components/new", "docs/external", "vendor/removed")
      assessed.consumedPaths shouldBe assessed.changedPaths
      assessed.unknownPaths shouldBe Vector("ai/mixed")
      assessed.binaryPaths shouldBe Vector("ai/file", "ai/mixed")
      assessed.submoduleChanges shouldBe true
    }
  }

  "P8-03 phase-bound review-input targets" should {
    "preserve absent legacy phase and bind candidate references to the exact current phase" in {
      Given("a closed legacy target and the same prospective remote-phase candidate")
      target.asJson.hcursor.downField("phase").focus shouldBe None
      R.decodeTarget(target.asJson) shouldBe Right(target)
      val phase = Some("local-main-remote")
      val remote = target.copy(phase = phase,
        candidate = target.candidate.copy(pending = target.candidate.pending.copy(reference = ContextReference(
          "session:native-" + S.phaseKey(phase, target.namespace, "pending-merge"), "1"))),
        validated = target.validated.copy(reference = ContextReference(
          "session:native-" + S.phaseKey(phase, target.namespace, "merge-validated"), "1")))
      When("the existing public target decoder checks its explicit phase coordinate")
      R.decodeTarget(remote.asJson) shouldBe Right(remote)
      val result = M.Result("decision-needed", "Technical mapping only", Vector.empty, Some(mapping))
      take(R.semanticDirectionC(remote, result, remote.review.result)).target.phase shouldBe phase
      Then("crossed, removed, unknown and explicitly null phase claims cannot borrow the remote candidate")
      R.decodeTarget(remote.copy(phase = Some("local-main-local")).asJson).isLeft shouldBe true
      R.decodeTarget(remote.copy(phase = None).asJson).isLeft shouldBe true
      R.decodeTarget(target.copy(phase = phase).asJson).isLeft shouldBe true
      R.decodeTarget(remote.copy(phase = Some("other-phase")).asJson).isLeft shouldBe true
      R.decodeTarget(target.asJson.mapObject(_.add("phase", Json.Null))).isLeft shouldBe true
    }

    "continue a local-main repair review with tracked worktree changes confined to its historical candidate" in {
      Given("a local-main-local repair-614 candidate with historical MM and UU entries and a staged-only repaired observation")
      val phase = Some("local-main-local")
      val namespace = "repair-614"
      val modified = G.DirtyPath('M', 'M', "ai/directive", None)
      val conflict = G.DirtyPath('U', 'U', "src/Input.scala", None)
      val before = observed.copy(dirty = Vector(modified, conflict))
      val repaired = target.copy(phase = phase, namespace = namespace,
        candidate = target.candidate.copy(before = before, pending = target.candidate.pending.copy(
          reference = ContextReference("session:native-" + S.phaseKey(phase, namespace, "pending-merge"), "1"))),
        validated = target.validated.copy(reference = ContextReference(
          "session:native-" + S.phaseKey(phase, namespace, "merge-validated"), "1")))
      val result = M.Result("decision-needed", "Technical mapping only", Vector.empty, Some(mapping))
      val dirtylive = observed.copy(dirty = observed.dirty :+ modified)
      val invalidstatus = Vector(('?', '?'), ('!', '!'), ('D', 'M')).map { (index, worktree) =>
        val invalidbefore = before.copy(dirty = Vector(modified.copy(index = index, worktree = worktree), conflict))
        repaired.copy(candidate = repaired.candidate.copy(before = invalidbefore))
      }
      val crossed = Vector(repaired.copy(namespace = "repair-615"), repaired.copy(phase = Some("local-main-remote")))
      val invalid = Vector(repaired.copy(candidate = repaired.candidate.copy(after = dirtylive), actual = dirtylive)) ++
        invalidstatus ++ crossed

      When("the target decoder and retained semantic review classify the exact candidate and crossed variants")
      val wire = repaired.asJson
      val decoded = R.decodeTarget(wire)
      val direction = take(R.semanticDirectionC(repaired, result, repaired.review.result))
      val invalidtargets = invalid.map(value => R.decodeTarget(value.asJson))
      val invaliddirections = invalid.map(value => R.semanticDirectionC(value, result, value.review.result))

      Then("the canonical target and technical direction preserve the historical entries and refuse current dirt and crossed sources")
      decoded shouldBe Right(repaired)
      decoded.map(_.asJson) shouldBe Right(wire)
      direction.target shouldBe repaired
      direction.reference shouldBe repaired.review.result
      direction.asJson.as[R.Direction] shouldBe Right(direction)
      invalidtargets.foreach(_.isLeft shouldBe true)
      invaliddirections.foreach(_.isSuccess shouldBe false)
    }

    "continue technical input review after a retained merge check continuation" in {
      Given("a staged successor with its own pending and validated references")
      def _with_namespace_(namespace: String): R.Target = {
        val pending = target.candidate.pending.copy(reference =
          ContextReference("session:native-" + S.phaseKey(target.phase, namespace, "pending-merge"), "1"))
        val validated = target.validated.copy(reference =
          ContextReference("session:native-" + S.phaseKey(target.phase, namespace, "merge-validated"), "1"))
        target.copy(namespace = namespace, candidate = target.candidate.copy(pending = pending), validated = validated)
      }
      val successor = _with_namespace_("merge-check-continuation-614")
      val result = M.Result("decision-needed", "Technical mapping for the successor", Vector.empty, Some(mapping))

      When("the saved review is bound to the actual successor and the same original validation")
      val direction = take(R.semanticDirectionC(successor, result, successor.review.result))

      Then("the successor is accepted and crossed or malformed namespaces are rejected")
      direction.target shouldBe successor
      direction.reference shouldBe successor.review.result
      R.decodeTarget(successor.asJson) shouldBe Right(successor)
      R.decodeTarget(successor.copy(validated = target.validated).asJson).isLeft shouldBe true
      R.decodeTarget(_with_namespace_("merge-check-continuation-0").asJson).isLeft shouldBe true
    }
  }

  "P8-03 prospective technical classification" should {
    "retain the actual semantic mapping through the public result and independent evidence binding" in {
      Given("a specification-owned independent decision-needed review proposing only technical input classification")
      val result = M.Result("decision-needed", "Only input classification remains unresolved", Vector.empty, Some(mapping))
      val publicResult = org.simplemodeling.textus.smworkflow.value.RepositorySyncNativeMergeReviewResult(
        result.decision, result.rationale, Vector.empty, Some(GoalPhaseNativeMetadata.record(mapping.asJson)))
      When("the public result, retained codec and independent evidence selector consume the proposal")
      take(M.fromPublicC(publicResult)) shouldBe result
      val scope = M.ExaminedScope(Vector("README.md"), Vector("local", "remote"), Vector.empty)
      val scopeJson = Json.obj("paths" -> Json.arr(Json.fromString("README.md")),
        "parentDiffs" -> Json.arr(Json.fromString("local"), Json.fromString("remote")),
        "outstandingQuestions" -> Json.arr())
      val envelope = Json.obj("classification" -> mapping.asJson, "examinedScope" -> scopeJson)
      val withScope = publicResult.copy(inputClassification = Some(GoalPhaseNativeMetadata.record(envelope)))
      take(M.fromPublicC(withScope)) shouldBe result.copy(examinedScope = Some(scope))
      val scopeOnly = publicResult.copy(inputClassification = Some(GoalPhaseNativeMetadata.record(
        Json.obj("examinedScope" -> scopeJson))))
      take(M.fromPublicC(scopeOnly)) shouldBe result.copy(inputClassification = None, examinedScope = Some(scope))
      take(M.fromPublicC(publicResult.copy(inputClassification = None))) shouldBe result.copy(inputClassification = None)
      Vector(Json.Null, Json.obj("paths" -> Json.fromString("invalid"))).foreach { bad =>
        val invalid = publicResult.copy(inputClassification = Some(GoalPhaseNativeMetadata.record(
          Json.obj("examinedScope" -> bad))))
        M.fromPublicC(invalid).isSuccess shouldBe false
      }
      M.resultCodec.decode(M.resultCodec.encode(result)) shouldBe Right(result)
      take(M.admitC(request, result, M.Policy("technical-review", 1))) shouldBe ()
      val verdict = ThreeWorkflowExternalEvidencePorts.repositoryReviewVerdict(result)
      verdict.hcursor.get[Json]("inputClassification") shouldBe Right(mapping.asJson)
      val purpose = NativeExternalEvidence.Purpose.RepositoryReview
      val binding = NativeReviewEvidenceFixture.binding(purpose, verdict = Some(verdict))
      val selected = NativeReviewScope.select(purpose, binding).toOption.get
      selected.hcursor.downField("attestation").downField("result").downField("verdict")
        .get[Json]("inputClassification") shouldBe Right(mapping.asJson)
      val scopedVerdict = ThreeWorkflowExternalEvidencePorts.repositoryReviewVerdict(result.copy(examinedScope = Some(scope)))
      scopedVerdict.hcursor.get[Json]("examinedScope") shouldBe Right(scopeJson)
      val scopedBinding = NativeReviewEvidenceFixture.binding(purpose, verdict = Some(scopedVerdict))
      val scopedEvidence = NativeReviewScope.select(purpose, scopedBinding).toOption.get
      scopedEvidence.hcursor.downField("attestation").downField("result").downField("verdict")
        .get[Json]("examinedScope") shouldBe Right(scopeJson)
      scopedEvidence should not be selected
      val altered = NativeReviewEvidenceFixture.binding(purpose, verdict = Some(verdict.mapObject(_.add(
        "inputClassification", mapping.copy(consumedPaths = Vector("value.txt")).asJson))))
      NativeReviewScope.select(purpose, altered).toOption.get should not be selected
      NativeReviewScope.select(purpose, NativeReviewEvidenceFixture.binding(purpose,
        verdict = Some(verdict.mapObject(_.add("inputClassification", Json.Null))))).isLeft shouldBe true
      val classified = take(R.semanticDirectionC(target, result, target.review.result))
      Then("the existing direction points to the actual review result and keeps the original UNKNOWN inputs and successful check selection")
      classified.reference shouldBe target.review.result
      classified.target.originalInputs shouldBe original
      classified.target.proposedInputs shouldBe proposed
      classified.target.selectedChecks shouldBe checks
      classified.priorExecutionEnded shouldBe false
      classified.acceptOriginalUncertainty shouldBe false
      classified.asJson.as[R.Direction] shouldBe Right(classified)
      R.semanticDirectionC(target, result, reference).isSuccess shouldBe false
      Vector(result.copy(decision = "accept"), result.copy(inputClassification = None),
        result.copy(inputClassification = Some(mapping.copy(consumedPaths = Vector("value.txt")))),
        result.copy(findings = Vector(M.Finding("ownership-risk", Vector("README.md"), "Human must resolve ownership"))))
        .foreach(value => R.semanticDirectionC(target, value, target.review.result).isSuccess shouldBe false)
    }

    "select the admitted technical mapping for merge assessment while retaining the current host mapping for a Human direction" in {
      Given("a retained independently classified merge and its original host mapping")
      val result = M.Result("decision-needed", "Technical mapping only", Vector.empty, Some(mapping))
      val technical = take(R.semanticDirectionC(target, result, target.review.result))
      val host = Some(D.Policy(Vector("docs/guide.md"), Vector("src", "value.txt"), "Original host mapping"))
      val human = technical.copy(reference = reference)

      When("merge assessment selects which mapping to recapture")
      val technicalpolicy = technical.assessmentPolicy(host)
      val humanpolicy = human.assessmentPolicy(host)

      Then("technical review uses the admitted proposal and a Human continuation uses its current host declaration")
      technicalpolicy shouldBe Some(mapping)
      humanpolicy shouldBe host
    }

    "reject reuse when actual consumption candidate selection or evidence ceases to match" in {
      Given("an eligible prior semantic mapping and actual-shaped original successful selection")
      val result = M.Result("decision-needed", "Technical mapping only", Vector.empty, Some(mapping))
      val failures = Vector(
        R.eligibilityIssues(original, proposed.copy(consumedPaths = proposed.consumedPaths.filterNot(_ == "src/Input.scala")), validation, checks),
        R.eligibilityIssues(original, proposed.copy(changedPaths = proposed.changedPaths :+ "other.txt"), validation, checks),
        R.eligibilityIssues(original, proposed.copy(unknownPaths = Vector("README.md")), validation, checks),
        R.eligibilityIssues(original, proposed, validation.copy(checks = checks.dropRight(1)), checks))
      When("the existing owning predicates compare each changed fact with the retained source")
      failures.foreach(_.nonEmpty shouldBe true)
      failures.foreach(issues => R.semanticDirectionC(target.copy(applicabilityIssues = issues), result,
        target.review.result).isSuccess shouldBe false)
      Then("classification never turns incomplete evidence into validation or review acceptance")
      M.admitC(request, result.copy(decision = "accept"), M.Policy("technical-review", 1)).isSuccess shouldBe false
      val legacy = M.Result("decision-needed", "Genuine unresolved choice", Vector.empty)
      M.resultCodec.encode(legacy).hcursor.downField("payload").downField("inputClassification").focus shouldBe None
      M.resultCodec.decode(M.resultCodec.encode(legacy)) shouldBe Right(legacy)
      R.semanticDirectionC(target, legacy, target.review.result).isSuccess shouldBe false
    }
  }

  "RRI-02 explicit versioned continuation contracts" should {
    "select v3 explicitly while preserving the original v1 and required-lint v2 branches and their boolean meanings" in {
      Given("distinct pure v1 resultless intent v2 missing lint and v3 retained decision-needed targets")
      val old = RepositorySyncValidationContinuationFixture.target
      val lint = RepositorySyncRequiredLintContinuationFixture.target
      val oldanswer = N.Answer("AuthorizeNewValidation", "Original terminal uncertainty direction", true, true)
      val lintanswer = RepositorySyncRequiredLintContinuationFixture.answer
      When("the public facade dispatches each target by its explicit continuation policy")
      val current = N.decodeAnyTarget(target.asJson).toOption.get
      val previous = N.decodeAnyTarget(old.asJson).toOption.get
      val required = N.decodeAnyTarget(lint.asJson).toOption.get
      Then("v3 has its own typed branch and cannot silently fall back to either historical contract")
      current shouldBe N.ReviewInputsTarget(target)
      previous shouldBe N.OriginalTarget(old)
      required shouldBe N.RequiredLintTarget(lint)
      N.decodeAnyAnswer(current, answer.asJson) shouldBe Right(answer)
      N.decodeAnyAnswer(previous, oldanswer.asJson) shouldBe Right(oldanswer)
      N.decodeAnyAnswer(required, lintanswer.asJson) shouldBe Right(lintanswer)
      N.decodeAnyAnswer(current, oldanswer.asJson).isLeft shouldBe true
      N.decodeAnyAnswer(current, lintanswer.asJson).isLeft shouldBe true
      N.decodeAnyAnswer(previous, answer.asJson).isLeft shouldBe true
      N.decodeAnyAnswer(required, answer.asJson).isLeft shouldBe true
      N.decodeTarget(old.asJson) shouldBe Right(old)
      RepositorySyncRequiredLintContinuation.decodeTarget(lint.asJson) shouldBe Right(lint)
      Vector(N.policy, RepositorySyncRequiredLintContinuation.policy, "unknown-policy").foreach { discriminator =>
        N.decodeAnyTarget(target.asJson.mapObject(_.add("continuationPolicy", discriminator.asJson))).isLeft shouldBe true
      }
    }

    "normalize real public Record snake case keys without accepting conflicting duplicate fields" in {
      Given("a canonical pure v3 target in the generated description DTO and a generated false false answer DTO")
      val canonicaltarget = parse(take(R.targetRecord(target).toJsonStringC)).toOption.get
      val description = org.simplemodeling.textus.smworkflow.value.RepositorySyncValidationContinuationDescriptionResult(
        target.sessionId, "adoption-required", R.message, target.componentInstance, R.targetRecord(target), R.choices, N.adoptionOperation)
      val answerdto = org.simplemodeling.textus.smworkflow.value.RepositorySyncValidationContinuationAnswer(
        answer.choice, answer.rationale, answer.priorExecutionEnded, answer.acceptOriginalUncertainty)
      When("the normal runtime response context renders the DTO Records and public codecs normalize their snake case transport")
      val rendered = org.goldenport.cncf.context.RuntimeContext.Context.default.transformRecord(description.toRecord())
      val publictarget = parse(take(rendered.toJsonStringC)).toOption.get.hcursor.get[Json]("target").toOption.get
      val publicanswer = parse(take(org.goldenport.cncf.context.RuntimeContext.Context.default
        .transformRecord(answerdto.toRecord()).toJsonStringC)).toOption.get
      val restored = R.decodePublicTarget(publictarget)
      val restoredanswer = R.decodePublicAnswer(publicanswer)
      Then("the same exact contract returns through the public facade and preserves false false lifecycle flags")
      canonicaltarget.hcursor.get[String]("continuationPolicy") shouldBe Right(R.policy)
      R.decodeTarget(canonicaltarget) shouldBe Right(target)
      publictarget.hcursor.get[String]("continuation_policy") shouldBe Right(R.policy)
      publicanswer.hcursor.get[Boolean]("prior_execution_ended") shouldBe Right(false)
      publicanswer.hcursor.get[Boolean]("accept_original_uncertainty") shouldBe Right(false)
      restored shouldBe Right(target)
      restoredanswer shouldBe Right(answer)
      N.anyTargetC(R.targetRecord(target)).toOption shouldBe Some(N.ReviewInputsTarget(target))
      R.decodeTarget(publictarget).isLeft shouldBe true
      R.decodePublicTarget(publictarget.mapObject(_.add("continuationPolicy", "foreign".asJson))).isLeft shouldBe true
      R.decodePublicAnswer(publicanswer.mapObject(_.add("priorExecutionEnded", Json.True))).isLeft shouldBe true
    }

    "refuse every missing null extra malformed or foreign target answer and persisted direction field" in {
      Given("one canonical v3 target false false answer and adopting direction containing pure native-shaped references")
      val wire = target.asJson
      val answerwire = answer.asJson
      val direction = R.Direction(target, answer.choice, answer.rationale, context.participantIdentity, reference, false, false)
      val directionwire = direction.asJson
      def _corrupt_(value: Json): Vector[Json] = value.asObject.get.keys.toVector.flatMap(key =>
        Vector(value.mapObject(_.remove(key)), value.mapObject(_.add(key, Json.Null)))) :+
        value.mapObject(_.add("unobservedAuthority", Json.True))
      When("required top-level or nested native identity fields are missing null extended or crossed")
      val badtargets = _corrupt_(wire) ++ Vector("candidate", "validated", "review", "context", "originalInputs", "proposedInputs")
        .flatMap(key => _corrupt_(wire.hcursor.get[Json](key).toOption.get).map(value => wire.mapObject(_.add(key, value))))
      val invalididentities = Vector(target.copy(sessionId = "foreign-session"), target.copy(componentInstance = ""),
        target.copy(frontierRevision = "020"), target.copy(frontierRevision = "19"), target.copy(frontierCause = "foreign-result"),
        target.copy(review = target.review.copy(continuationId = "foreign-review")),
        target.copy(review = target.review.copy(result = ContextReference("foreign-result", "1"))),
        target.copy(review = target.review.copy(decision = "accept")),
        target.copy(validated = target.validated.copy(reference = ContextReference("foreign-source", "1"))),
        target.copy(candidate = target.candidate.copy(pending = target.candidate.pending.copy(nativeRevision = "21"))),
        target.copy(indexTree = "e" * 40))
      Then("strict decoders reject all malformed meanings and persisted Defer or lifecycle assertions")
      R.decodeTarget(wire) shouldBe Right(target)
      R.decodeAnswer(answerwire) shouldBe Right(answer)
      directionwire.as[R.Direction] shouldBe Right(direction)
      badtargets.foreach(value => R.decodeTarget(value).isLeft shouldBe true)
      invalididentities.foreach(value => R.decodeTarget(value.asJson).isLeft shouldBe true)
      _corrupt_(answerwire).foreach(value => R.decodeAnswer(value).isLeft shouldBe true)
      _corrupt_(directionwire).foreach(value => value.as[R.Direction].isLeft shouldBe true)
      Vector(answer.copy(choice = "AuthorizeNewValidation"), answer.copy(priorExecutionEnded = true),
        answer.copy(acceptOriginalUncertainty = true), answer.copy(rationale = answer.rationale + "\n"))
        .foreach(value => R.decodeAnswer(value.asJson).isLeft shouldBe true)
      direction.copy(choice = "Defer").asJson.as[R.Direction].isLeft shouldBe true
      direction.copy(participant = "foreign").asJson.as[R.Direction].isLeft shouldBe true
      direction.copy(priorExecutionEnded = true).asJson.as[R.Direction].isLeft shouldBe true
      direction.copy(acceptOriginalUncertainty = true).asJson.as[R.Direction].isLeft shouldBe true
    }

    "bind only the installed component actual participant exact choice and reference with false false flags" in {
      Given("one eligible pure target and its independent direction reference")
      When("binding is requested for the exact or crossed component participant choice reference and lifecycle claims")
      val exact = take(binding())
      val bad = Vector(binding(component = "foreign"), binding(participant = "foreign"), binding(direction = "accept"),
        binding(ended = true), binding(accepted = true), binding(ref = ContextReference("", "1")))
      Then("only the explicit binding passes and the public selector retains its exact independent answer")
      N.selectBinding(exact) shouldBe Right(exact)
      bad.foreach(_.isSuccess shouldBe false)
      exact.hcursor.downField("repositoryValidationContinuation").downField("answer").get[ContextReference]("reference") shouldBe Right(reference)
      val crossed = exact.mapObject(_.add("componentInstance", "foreign".asJson))
      N.selectBinding(crossed).isLeft shouldBe true
      val changedreference = exact.mapObject(fields => fields.add("repositoryValidationContinuation",
        fields("repositoryValidationContinuation").get.mapObject(inner => inner.add("answer", inner("answer").get
          .mapObject(_.add("reference", ContextReference("changed-independent-reference", "2").asJson))))))
      N.selectBinding(changedreference).toOption should not be Some(exact)
      R.decodeAnswer(answer.copy(choice = "Defer").asJson).isRight shouldBe true
    }
  }

  "RRI-02 actual production input qualification" should {
    "preserve CATALOG-APPLICABILITY known documents under broad selected consumed coverage while rejecting new misclassification" in {
      Given("an already-known catalog document under unchanged broad src program coverage and old unknown README script and skill inputs")
      val catalog = "src/main/catalog/probe.yaml"
      val knownpaths = (paths :+ catalog).sorted
      val knownoriginal = original.copy(changedPaths = knownpaths)
      val knownproposed = proposed.copy(changedPaths = knownpaths)
      val knownmapping = mapping.copy(documentPaths = mapping.documentPaths :+ catalog,
        consumedPaths = mapping.consumedPaths.filterNot(_ == "src") :+ "src/Input.scala")
      val knowntarget = target.copy(originalInputs = knownoriginal, proposedInputs = knownproposed, proposedPolicy = Some(knownmapping))
      val retained = C.State("required", "Pure unchanged original selection", checks, target.candidate.pending.nativeRevision,
        receipts, Some(knownoriginal), Some(P.select(impact, knownoriginal)))
      val demotedprograms = knownproposed.copy(consumedPaths = knownproposed.consumedPaths.filterNot(path =>
        path.startsWith("scripts/") || path.startsWith("skills/")))
      val newdocument = "src/main/catalog/new.yaml"
      val newpaths = (knownpaths :+ newdocument).sorted
      val neworiginal = knownoriginal.copy(changedPaths = newpaths, unknownPaths = (knownoriginal.unknownPaths :+ newdocument).sorted)
      val newproposed = knownproposed.copy(changedPaths = newpaths)
      val changedknown = knownproposed.copy(consumedPaths = (knownproposed.consumedPaths :+ catalog).sorted)
      When("the actual production predicates qualify the preserved known document and compare only proposed new classifications")
      val eligible = R.eligibilityIssues(knownoriginal, knownproposed, validation, checks)
      val current = R.currentApplicabilityIssues(retained, knowntarget, validation, knownproposed)
      val programissues = R.eligibilityIssues(knownoriginal, demotedprograms, validation, checks)
      val newissues = R.eligibilityIssues(neworiginal, newproposed, validation, checks)
      val knownissues = R.eligibilityIssues(knownoriginal, changedknown, validation, checks)
      Then("the known catalog retains its classification without weakening unknown script skill or newly documented src input guards")
      eligible shouldBe empty
      current shouldBe empty
      R.validTarget(knowntarget) shouldBe true
      R.availableChoices(knowntarget) shouldBe R.choices
      knownoriginal.changedPaths should contain(catalog)
      knownoriginal.consumedPaths should not contain catalog
      knownoriginal.unknownPaths should not contain catalog
      knownproposed.consumedPaths should not contain catalog
      knownproposed.unknownPaths should not contain catalog
      impact.coverage.foreach(coverage => P.covers(coverage.inputPaths, catalog) shouldBe true)
      programissues shouldBe Vector("Proposed document is a selected consumed program input: scripts/probe.py",
        "Proposed document is a selected consumed program input: skills/probe/SKILL.md")
      newissues shouldBe Vector("Proposed document is a selected consumed program input: " + newdocument)
      knownissues shouldBe Vector("Previously known document classification changed: " + catalog)
      knowntarget.originalInputs shouldBe knownoriginal
      knowntarget.proposedInputs shouldBe knownproposed
      knowntarget.validationPolicy shouldBe validation
      retained.receipts shouldBe receipts
      target.originalInputs shouldBe original
      original.changedPaths shouldBe paths
    }

    "refuse to reuse an ordinary classification if current policy no longer permits its skips" in {
      val unregistered = ".gitignore"
      val pending = original.copy(changedPaths = unregistered +: original.changedPaths,
        unknownPaths = unregistered +: original.unknownPaths,
        ordinaryUnknownPaths = Some(unregistered +: original.unknownPaths))
      val classified = proposed.copy(changedPaths = pending.changedPaths,
        consumedPaths = unregistered +: proposed.consumedPaths, ordinaryUnknownPaths = Some(Vector.empty))
      val configured = validation.copy(skipUnregistered = true)
      val ordinaryTarget = target.copy(originalInputs = pending, proposedInputs = classified, validationPolicy = configured,
        continuationPolicy = R.ordinaryPolicy)
      val retained = C.State("required", "Original checks", checks, target.candidate.pending.nativeRevision,
        receipts, Some(pending), C.ordinarySelection(configured, pending, Some(checks)))
      R.decodeTarget(ordinaryTarget.asJson) shouldBe Right(ordinaryTarget)
      R.currentApplicabilityIssues(retained, ordinaryTarget, configured, classified) shouldBe empty
      R.currentApplicabilityIssues(retained, ordinaryTarget, configured.copy(skipUnregistered = false), classified) should
        contain("Current merge policy no longer permits ordinary unregistered-input skips")
    }

    "refuse CB-RRI-01 current mode check effect order and consumed coverage drift while allowing unrelated metadata" in {
      Given("pure retained validation state and an adopted target with the original selected check objects and consumed scopes")
      val retained = C.State("required", "Pure original retained selection", checks, target.candidate.pending.nativeRevision,
        receipts, Some(original), Some(P.select(impact, original)))
      def _changed_checks_(selected: Vector[C.Check]): C.Policy = validation.copy(checks = selected,
        impact = Some(impact.copy(fullChecks = selected, coverage = impact.coverage.zip(selected).map {
          (coverage, check) => coverage.copy(check = check)
        })))
      val kind = checks.updated(0, checks.head.copy(kind = WorkflowSbtValidation.Kind.Test))
      val ordinal = checks.updated(0, checks.head.copy(ordinal = 4))
      val consumedcoverage = validation.copy(impact = Some(impact.copy(coverage = impact.coverage.map(coverage =>
        coverage.copy(inputPaths = coverage.inputPaths :+ "another-consumed-input")))))
      val affectedcoverage = validation.copy(impact = Some(impact.copy(coverage = impact.coverage.map(coverage =>
        coverage.copy(affectedPaths = coverage.affectedPaths :+ "another-consumed-input",
          inputPaths = coverage.inputPaths :+ "another-consumed-input")))))
      val metadata = validation.copy(identity = "current-metadata", revision = 2, reason = "Updated explanation only",
        impact = Some(impact.copy(reason = "Updated impact explanation only", coverage = impact.coverage.map(coverage =>
          coverage.copy(reason = "Updated coverage explanation only")))))
      When("the actual production current-applicability helper compares current effects and scopes against retained validation")
      val exact = R.currentApplicabilityIssues(retained, target, validation, proposed)
      val refusals = Vector(validation.copy(mode = "explicit-no-product-tests", checks = Vector.empty),
        _changed_checks_(kind), _changed_checks_(ordinal), _changed_checks_(checks.reverse),
        consumedcoverage, affectedcoverage).map(current => R.currentApplicabilityIssues(retained, target, current, proposed))
      val retaineddrift = R.currentApplicabilityIssues(retained.copy(selected = checks.reverse), target, validation, proposed)
      val metadataonly = R.currentApplicabilityIssues(retained, target, metadata, proposed.copy(reason = "Updated classification explanation only"))
      Then("every effect or consumed-scope drift exposes issues without new receipts while inert metadata leaves applicability intact")
      exact shouldBe empty
      refusals.foreach(_ should not be empty)
      retaineddrift should not be empty
      metadataonly shouldBe empty
      retained.receipts shouldBe receipts
      retained.selected shouldBe checks
    }

    "classify an old unknown README as documentation only outside every selected consumed input scope" in {
      Given("old unknown README script and skill paths and unchanged selected program coverage")
      When("the production eligibility function compares exact original and proposed assessments")
      val qualified = R.eligibilityIssues(original, proposed, validation, checks)
      val coveredreadme = impact.copy(coverage = impact.coverage.map(value => value.copy(inputPaths = value.inputPaths :+ "README.md")))
      val refused = R.eligibilityIssues(original, proposed, validation.copy(impact = Some(coveredreadme)), checks)
      Then("README documentation passes only when selected inputPaths do not consume it")
      qualified shouldBe empty
      refused.exists(_.contains("README.md")) shouldBe true
      P.select(impact, proposed).checks shouldBe checks
      target.originalInputs shouldBe original
      target.proposedInputs shouldBe proposed
    }

    "retain script and skill consumption regardless of md suffix and refuse all previously known demotions" in {
      Given("old unknown scripts and SKILL.md under real selected program input scopes plus already known consumed and document paths")
      val demoted = proposed.copy(consumedPaths = proposed.consumedPaths.filterNot(path =>
        path.startsWith("scripts/") || path.startsWith("skills/")))
      val oldconsumed = proposed.copy(consumedPaths = proposed.consumedPaths.filterNot(_ == "src/Input.scala"))
      val olddocument = proposed.copy(consumedPaths = (proposed.consumedPaths :+ "docs/guide.md").sorted)
      When("the production predicate compares each attempted mapping with actual selected coverage")
      val scriptissues = R.eligibilityIssues(original, demoted, validation, checks)
      val sourceissues = R.eligibilityIssues(original, oldconsumed, validation, checks)
      val documentissues = R.eligibilityIssues(original, olddocument, validation, checks)
      Then("script and skill demotion expose exact issues and no known input changes meaning")
      Vector("scripts/probe.py", "skills/probe/SKILL.md").foreach(path => scriptissues.exists(_.contains(path)) shouldBe true)
      sourceissues.exists(_.contains("src/Input.scala")) shouldBe true
      documentissues.exists(_.contains("docs/guide.md")) shouldBe true
      R.eligibilityIssues(original, proposed, validation, checks) shouldBe empty
    }

    "expose changed binary unavailable unknown missing coverage and selection drift as ineligible without new success" in {
      Given("one eligible pure old unknown classification and complete original-shaped successful receipts")
      val missingcoverage = impact.copy(coverage = impact.coverage.map(value => value.copy(
        affectedPaths = Vector("src", "value.txt"), inputPaths = Vector("src", "value.txt"))))
      val cases = Vector(
        R.eligibilityIssues(original, proposed.copy(changedPaths = proposed.changedPaths :+ "z-new.txt"), validation, checks),
        R.eligibilityIssues(original, proposed.copy(binaryPaths = Vector("scripts/probe.py")), validation, checks),
        R.eligibilityIssues(original.copy(binaryPaths = Vector("scripts/probe.py")), proposed.copy(binaryPaths = Vector("scripts/probe.py")), validation, checks),
        R.eligibilityIssues(original, proposed.copy(unknownPaths = Vector("README.md")), validation, checks),
        R.eligibilityIssues(original, proposed, validation.copy(impact = Some(missingcoverage)), checks),
        R.eligibilityIssues(original, proposed, validation.copy(impact = None), checks),
        R.eligibilityIssues(original, proposed, validation.copy(checks = checks.dropRight(1)), checks),
        R.eligibilityIssues(original, proposed, validation, checks.reverse))
      When("those exact issue vectors are exposed in passive ineligible targets")
      val ineligible = cases.map(issues => target.copy(applicabilityIssues = issues))
      Then("only Defer remains available while adoption fails and the original receipt objects are retained")
      cases.foreach(_ should not be empty)
      cases(1).mkString should include("binary")
      cases(3).mkString should include("Unknown or unavailable")
      cases(4).mkString should include("coverage")
      ineligible.foreach { selected =>
        R.availableChoices(selected) shouldBe Vector("Defer")
        binding(selected = selected).isSuccess shouldBe false
        binding(selected = selected, direction = "Defer").isSuccess shouldBe true
      }
      request.checks shouldBe receipts
      request.checks.zip(receipts).foreach { (retained, originalreceipt) => (retained eq originalreceipt) shouldBe true }
      request.selectedChecks shouldBe checks.map(_.identity)
      target.asJson.noSpaces should not include "stdout"
      target.asJson.noSpaces should not include "stderr"
      target.asJson.noSpaces should not include "complete local candidate diff"
    }

    "allow registered recognition of the same independently classified packaged input" in {
      Given("a previously unknown skill and the independent classification on the original candidate")
      val path = "skills/probe/SKILL.md"
      val initial = original.copy(ordinaryUnknownPaths = Some(original.unknownPaths))
      val host = initial.copy(consumedPaths = (initial.consumedPaths :+ path).sorted,
        unknownPaths = initial.unknownPaths.filterNot(_ == path),
        ordinaryUnknownPaths = initial.ordinaryUnknownPaths.map(_.filterNot(_ == path)))
      When("the host now recognizes exactly that resource as a consumed input")
      Then("the technical result can be reused while conflicting or crossed classifications still refuse")
      R.technicalHostCompatible(host, initial, proposed) shouldBe true
      R.technicalHostCompatible(host, initial, proposed.copy(consumedPaths = proposed.consumedPaths.filterNot(_ == path))) shouldBe false
      R.technicalHostCompatible(host.copy(changedPaths = host.changedPaths :+ "unrelated"), initial, proposed) shouldBe false
      R.technicalHostCompatible(host.copy(unknownPaths = host.unknownPaths.filterNot(_ == "README.md")), initial, proposed) shouldBe false
    }
  }

  "Added registered checks after successful SBT checks" should {
    import RepositorySyncAddedPythonCheckFixture as A
    import R.SupplementalStep as Step
    import R.SupplementalTransition as Next

    "offer one adoption that appends Python coverage of both examples to the retained checks" in {
      Given("a decision-needed candidate with successful SBT checks and two uncovered JSON examples")
      val before = R.eligibilityIssues(A.original, A.proposed, A.validation, checks)
      When("the current policy declares one registered Python check that consumes both examples")
      val selected = take(V.selectC(A.validation, checks, A.examples))
      Then("the native target is eligible and names only the added check")
      A.examples.foreach(path => before.exists(_.endsWith(path)) shouldBe true)
      selected shouldBe Some(A.plan)
      P.validateC(A.impact).isSuccess shouldBe true
      R.validTarget(A.target) shouldBe true
      R.availableChoices(A.target) shouldBe Vector("AuthorizeAdditionalValidationAndContinueReview", "Defer")
      A.target.selectedChecks shouldBe checks
      R.decodeTarget(A.target.asJson) shouldBe Right(A.target)
      R.decodePublicTarget(parse(take(R.targetRecord(A.target).toJsonStringC)).toOption.get) shouldBe Right(A.target)
    }

    "accept the described target unchanged when its host binding sets environment variables" in {
      Given("environment names that the public naming rule would rewrite, including a named Python environment")
      val names = org.scalacheck.Gen.listOfN(3, org.scalacheck.Gen.oneOf("PYTHONDONTWRITEBYTECODE", "VIRTUAL_ENV", "PATH",
        "SM_WORKFLOW_PYTHON_ENVIRONMENT", "lower_case", "mixedCase", "_LEADING")).map(_.distinct.toVector)
      def _target_(environment: Vector[(String, String)]) = {
        val row = A.row(A.python.identity).mapObject(_.add("environment", Json.obj(environment.map((name, value) => name -> value.asJson)*)))
        val added = A.python.copy(native = A.python.native.map(_.copy(fixedBinding = Some(row))))
        A.target.copy(supplemental = Some(V.Plan(A.binding, added)), validationPolicy = A.validation.copy(checks = checks :+ added,
          impact = Some(A.impact.copy(coverage = A.impact.coverage.init :+ A.coverage.copy(check = added), fullChecks = checks :+ added))))
      }
      When("the described record is supplied for adoption")
      def _supplied_(target: R.Target) = parse(take(R.targetRecord(target).toJsonStringC)).toOption.get
      val property = org.scalacheck.Prop.forAll(names) { selected =>
        val target = _target_(selected.map(name => name -> ("value of " + name)))
        R.validTarget(target) && R.decodePublicTarget(_supplied_(target)) == Right(target) &&
          R.decodePublicTarget(target.asJson) == Right(target)
      }
      Then("adoption reads the same literal environment, and a repeated name is refused")
      org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default.withMinSuccessfulTests(50), property).passed shouldBe true
      R.decodePublicTarget(_supplied_(_target_(Vector.empty))) shouldBe Right(_target_(Vector.empty))
      val supplied = _supplied_(_target_(Vector("PATH" -> "/usr/bin"))).noSpaces
      val entry = Json.obj("name" -> "PATH".asJson, "value" -> "/usr/bin".asJson).noSpaces
      supplied should include (entry)
      R.decodePublicTarget(parse(supplied.replace(entry, entry + "," + entry)).toOption.get).isLeft shouldBe true
    }

    "bind prepared direction evidence and the adoption input to the same described target" in {
      Given("described targets whose environment names the public naming rule would rewrite or keep")
      import org.simplemodeling.textus.smworkflow.value as W
      import org.simplemodeling.textus.smworkflow.preparation.NativeRepositoryValidationContinuationPreparation as Preparation
      val row = A.row(A.python.identity).mapObject(_.add("environment", Json.obj(
        "PYTHONDONTWRITEBYTECODE" -> "1".asJson, "VIRTUAL_ENV" -> "/opt/python".asJson, "lowercase" -> "kept".asJson)))
      val added = A.python.copy(native = A.python.native.map(_.copy(fixedBinding = Some(row))))
      val described = A.target.copy(supplemental = Some(V.Plan(A.binding, added)), validationPolicy = A.validation.copy(checks = checks :+ added,
        impact = Some(A.impact.copy(coverage = A.impact.coverage.init :+ A.coverage.copy(check = added), fullChecks = checks :+ added))))
      val direction = W.RepositorySyncValidationContinuationAnswer("AuthorizeAdditionalValidationAndContinueReview",
        "Run the registered Python check for the same candidate", false, false)
      val artifact = W.WorkflowArtifactReference(reference.identity, reference.revision)
      val execution = W.WorkflowExecutionEvidence(Vector(artifact), Some("participant"), None, None)
      val transport = org.goldenport.cncf.context.RuntimeContext.Context.default
      val records = Vector(R.targetRecord(described), transport.transformRecord(R.targetRecord(described)))
      When("direction evidence is prepared from each public form and the same form is supplied for adoption")
      val expected = take(R.bindingC("component", described, direction.choice, direction.rationale, "participant", reference, false, false))
      val evidence = records.map { record =>
        val prepared = take(Preparation.prepareC(W.RepositorySyncValidationContinuationDescriptionResult(described.sessionId,
          "adoption-required", R.message, described.componentInstance, record, R.availableChoices(described), N.adoptionOperation),
          direction, artifact, execution, "participant", "normal-development-host", java.time.Instant.parse("2026-12-22T00:00:00Z")))
        take(NativeExternalEvidence.decodeStorageC(prepared.record.getString(NativeExternalEvidence.storageField).get)).binding
      }
      val adopted = records.map(record => take(N.adoptionInputC(W.RepositorySyncValidationContinuationAdoptionInput(described.sessionId,
        record, direction.choice, direction.rationale, artifact, false, false, execution).toRecord())))
      Then("the evidence binding equals the adoption binding and every public decoder reads the same target")
      evidence shouldBe Vector(expected, expected)
      adopted.map(input => take(N.anyTargetC(input.target))) shouldBe Vector.fill(2)(N.ReviewInputsTarget(described))
    }

    "require each retained check intent to hold the execution intent that its own receipt reports" in {
      Given("a complete validation whose Compile and Test ran as managed SBT and whose FixCheck did not")
      import org.goldenport.cncf.processexecution.{SbtOperation, SbtTarget, StoredProcessExecutionId}
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
      val session = InstanceIdentity("session")
      def _managed_(check: C.Check, operation: SbtOperation, execution: String, revision: String): C.Receipt = {
        val owner = take(WorkflowSbtCompletion.Context.createC(session, None, revision,
          GoalPhaseOrderedProgression.Snapshot(observed.head, observed.tree), check.identity, 0))
        val sbt = take(WorkflowSbtCompletion.Target.fromC(SbtTarget(
          take(org.goldenport.cncf.workspace.WorkspaceId.parseC(check.workspaceIdentity)))))
        val intent = WorkflowSbtCompletion.Intent(take(StoredProcessExecutionId.parseC(execution)), owner, sbt, operation)
        C.managedSbtReceipt(check.identity, WorkflowSbtValidation.Facts(check.kind, WorkflowSbtValidation.Outcome.Succeeded, None, None),
          WorkflowSbtCompletion.Reference(intent, "fixture-" + check.identity, 0L, 0L, true, true, 1L, "exited", Some(0)))
      }
      val compile = _managed_(checks(0), SbtOperation.Compile, "619786cb-62bd-478f-af40-b25fe87b3e11", "6")
      val test = _managed_(checks(1), SbtOperation.Test, "719786cb-62bd-478f-af40-b25fe87b3e11", "6")
      val reused = _managed_(checks(1), SbtOperation.Test, "819786cb-62bd-478f-af40-b25fe87b3e11", "5")
      val state = C.State("required", "Pure managed selection", checks, "6", receipts.take(2) ++ Vector(compile, test, receipts.last))
      When("the expected intent rows are derived from the completed state")
      val rows = state.receipts.indices.toVector.map(N.intentState(state, _, session))
      Then("only the managed checks of this validation carry an execution intent, and each row keeps its receipt prefix")
      rows.map(_.sbtIntent) shouldBe Vector(None, None, compile.managedSbt.map(_.intent), test.managedSbt.map(_.intent), None)
      rows.map(_.receipts) shouldBe state.receipts.indices.toVector.map(state.receipts.take(_))
      rows.map(_.copy(receipts = Vector.empty, sbtIntent = None)).distinct shouldBe Vector(state.copy(receipts = Vector.empty))
      And("a reused receipt or another Session never supplies an execution intent for this row")
      N.intentState(state.copy(receipts = state.receipts.updated(3, reused)), 3, session).sbtIntent shouldBe None
      N.intentState(state, 2, InstanceIdentity("other-session")).sbtIntent shouldBe None
    }

    "keep the original FULL selection when no broad input remains" in {
      Given("a FULL run for one document and two examples, none of which is a broad input")
      val paths = ("README.md" +: A.examples).sorted
      val original = A.original.copy(changedPaths = paths, consumedPaths = Vector.empty, unknownPaths = paths)
      val proposed = A.proposed.copy(changedPaths = paths, consumedPaths = A.examples, unknownPaths = Vector.empty)
      When("the exact Python coverage makes the focused selection contain only the added check")
      val focused = P.select(A.impact, proposed)
      val target = A.target.copy(originalInputs = original, proposedInputs = proposed)
      Then("the retained checks and the added check are still offered for adoption")
      focused.checks shouldBe Vector(A.python)
      R.validTarget(target) shouldBe true
      R.availableChoices(target) shouldBe Vector("AuthorizeAdditionalValidationAndContinueReview", "Defer")
    }

    "refuse coverage that is partial, crossed, repeated or claimed by an existing check" in {
      Given("policies that leave an example uncovered or change which check covers it")
      def _policy_(binding: V.Binding, coverage: Vector[P.Coverage] = A.impact.coverage, added: Vector[C.Check] = Vector(A.python)) =
        A.validation.copy(checks = checks ++ added, impact = Some(A.impact.copy(coverage = coverage,
          fullChecks = checks ++ added, postReviewValidation = Some(binding))))
      val one = V.Binding.native(Vector(V.NativeObligation(A.python.identity, A.examples.take(1))))
      val other = V.Binding.native(Vector(V.NativeObligation("other-tests", A.examples)))
      val candidates = Vector(_policy_(one), _policy_(other),
        _policy_(A.binding, A.impact.coverage.init),
        _policy_(A.binding, A.impact.coverage.init :+ A.coverage.copy(inputPaths = A.examples.take(1), affectedPaths = A.examples.take(1))),
        _policy_(A.binding, added = Vector.empty),
        _policy_(A.binding, added = Vector(A.python.copy(setupRequired = Some("Correct the host binding")))),
        _policy_(A.binding, added = Vector(A.python.copy(native = A.python.native.map(_.copy(successPolicy = "accept-empty"))))),
        _policy_(A.binding, added = Vector(A.python.copy(native = A.python.native.map(_.copy(fixedBinding = None))))))
      When("each policy is matched with the same uncovered examples")
      val selected = candidates.map(policy => take(V.selectC(policy, checks, A.examples)))
      Then("no plan exists, and a check that already ran cannot be registered again")
      selected.flatten shouldBe empty
      take(V.selectC(A.validation, checks :+ A.python, A.examples)) shouldBe None
      R.validTarget(A.target.copy(supplemental = None)) shouldBe false
    }

    "keep existing bindings and evidence canonical while adding ordered native checks" in {
      Given("the original four-field binding and declarations with one to four added checks")
      val lint = V.Binding("fixture-ignore", ".gitignore", Vector(".scalafix.conf"), "lint3")
      val native = org.scalacheck.Gen.choose(1, 4).flatMap(size =>
        org.scalacheck.Gen.pick(size, Vector("a-tests", "b-tests", "c-tests", "d-tests")).flatMap(names =>
          org.scalacheck.Gen.oneOf(names.toVector, names.toVector.reverse)))
      When("each declaration is written, read and changed to an invalid form")
      val property = org.scalacheck.Prop.forAll(native, org.scalacheck.Gen.oneOf(true, false)) { (names, paired) =>
        val obligations = names.map(V.NativeObligation(_, A.examples))
        val binding = (if (paired) lint else V.Binding.withoutLint).copy(nativeChecks = obligations)
        val repeated = binding.copy(nativeChecks = obligations :+ obligations.head)
        val added = names.zipWithIndex.map((name, index) => A.check(name, index + 4))
        val planned = (if (paired) checks.last +: added else added)
        val plan = V.Plan(binding, planned.head, planned.tail)
        binding.asJson.as[V.Binding] == Right(binding) && repeated.asJson.as[V.Binding].isLeft &&
          plan.asJson.as[V.Plan] == Right(plan) && plan.checks == planned &&
          (planned.size == 1 || V.Plan(binding, planned.last, planned.init).asJson.as[V.Plan].isLeft)
      }
      val checked = org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default.withMinSuccessfulTests(50), property)
      Then("order and identity survive, repeats and reordering are refused, and the old wire has no new field")
      checked.passed shouldBe true
      lint.asJson shouldBe Json.obj("ignoreSelection" -> "fixture-ignore".asJson, "ignoreFile" -> ".gitignore".asJson,
        "lintInputs" -> Vector(".scalafix.conf").asJson, "lintCheckIdentity" -> "lint3".asJson)
      lint.asJson.as[V.Binding] shouldBe Right(lint)
      V.Plan(lint, checks.last).asJson.asObject.get.keys.toSet shouldBe Set("binding", "check")
      Vector(Json.obj(), Json.obj("nativeChecks" -> Json.arr()), lint.asJson.mapObject(_.add("nativeChecks", Json.arr())),
        lint.asJson.mapObject(_.add("nativeChecks", Json.Null)), lint.asJson.mapObject(_.remove("ignoreFile")))
        .foreach(_.as[V.Binding].isLeft shouldBe true)
      val git = V.GitReceipt("exited", Some(0), Vector.empty)
      val old = R.SupplementalEvidence(Some(git), None)
      old.asJson shouldBe Json.obj("git" -> git.asJson)
      old.asJson.as[R.SupplementalEvidence] shouldBe Right(old)
      old.asJson.mapObject(_.add("native", Json.arr())).as[R.SupplementalEvidence].isLeft shouldBe true
      val recorded = R.SupplementalEvidence(None, None, native = Vector(A.receipt(A.python, 0, A.passed)))
      recorded.asJson.as[R.SupplementalEvidence] shouldBe Right(recorded)
    }

    "require one matching host binding before any launch" in {
      Given("the registered row and hosts where it is missing, repeated or different")
      val row = A.row(A.python.identity)
      val broken = Vector("missing" -> A.host(), "duplicate" -> A.host(row, row),
        "other workspace" -> A.host(row.mapObject(_.add("target", "other".asJson))),
        "other arguments" -> A.host(row.mapObject(_.add("fixedArguments", Vector("-m", "unittest", "discover").asJson))),
        "other purpose" -> A.host(row.mapObject(_.add("purpose", "lint".asJson))),
        "other root" -> A.host(row).mapObject(_.add("workspaces", Json.arr(Json.obj(
          "identity" -> "python-project".asJson, "root" -> "/other".asJson)))))
      When("the added check is matched with each host")
      val accepted = broken.collect { case (label, host) if V.nativeBindingMatches(host, A.root, A.python) => label }
      Then("only the exact unique row qualifies, including after the host is corrected")
      accepted shouldBe empty
      V.nativeBindingMatches(A.host(row), A.root, A.python) shouldBe true
    }

    "run each added check once and continue only from an attributable success" in {
      Given("one adopted check and results that passed, failed, collected nothing or skipped a case")
      val intent = Next(Step.NativeIntent(0))
      val result = Next(Step.NativeResult(0))
      def _after_(receipt: C.Receipt, refusal: Option[R.SupplementalRefusal] = None) =
        R.nextTransition(result, Some(R.SupplementalEvidence(None, None, refusal, Vector(receipt))), "30", A.plan)
      val unsuccessful = Vector(A.receipt(A.python, 1, A.summary(A.cases, "Ran 2 tests in 0.010s\n\nFAILED (failures=1)\n")),
        A.receipt(A.python, 0, "Ran 0 tests in 0.000s\n\nOK\n"),
        A.receipt(A.python, 0, A.summary(A.cases.take(1), "Ran 1 test in 0.010s\n\nOK\n")))
      When("the next permitted effect is computed from each retained step")
      val successful = A.receipt(A.python, 0, A.passed)
      Then("an intent leads only to its own result, so an interrupted run is never dispatched again")
      R.nextTransition(Next(Step.Adopted), None, "28", A.plan) shouldBe Some(intent)
      R.nextTransition(intent, None, "29", A.plan) shouldBe Some(result)
      C.productSuccessful(successful, A.python) shouldBe true
      _after_(successful) shouldBe None
      unsuccessful.foreach { receipt =>
        C.productSuccessful(receipt, A.python) shouldBe false
        _after_(receipt) shouldBe None
      }
      And("only a refusal before dispatch opens a retry linked to that refusal")
      val refused = R.SupplementalEvidence(None, None, Some(R.SupplementalRefusal(R.RefusalKind.NotDispatched, "Grant absent")))
      R.nextTransition(result, Some(refused), "30", A.plan) shouldBe Some(Next(Step.NativeIntent(0), Some("30")))
      _after_(successful, Some(R.SupplementalRefusal(R.RefusalKind.CandidateDrifted, "Changed tree"))) shouldBe None
    }

    "follow the Git, FixCheck and native order and stop at the first unsuccessful check" in {
      Given("a plan with the Git and FixCheck pair and two Python checks")
      val lint = V.Binding("fixture-ignore", ".gitignore", Vector(".scalafix.conf"), "lint3")
      val added = Vector(A.check("a-tests", 4), A.check("b-tests", 5))
      val binding = lint.copy(nativeChecks = added.map(check => V.NativeObligation(check.identity, A.examples)))
      val plan = V.Plan(binding, checks.last, added)
      val git = V.GitReceipt("exited", Some(0), Vector(V.Ignore(".scalafix.conf", "included-by-exception",
        Some(".gitignore"), Some(1), Some("!/.scalafix.conf"))))
      val evidence = R.SupplementalEvidence(Some(git), None)
      When("the Git result is retained and a native result lacks the FixCheck success")
      val first = R.nextTransition(Next(Step.Adopted), None, "28", plan)
      val second = R.nextTransition(Next(Step.GitResult), Some(evidence), "30", plan)
      val skipped = R.nextTransition(Next(Step.NativeResult(0)),
        Some(evidence.copy(native = Vector(A.receipt(added.head, 0, A.passed)))), "34", plan)
      Then("each step needs every earlier success")
      plan.complete shouldBe true
      first shouldBe Some(Next(Step.GitIntent))
      second shouldBe Some(Next(Step.LintIntent))
      skipped shouldBe None
      val native = V.Plan(V.Binding.native(binding.nativeChecks), added.head, added.tail)
      R.nextTransition(Next(Step.NativeResult(0)), Some(R.SupplementalEvidence(None, None,
        native = Vector(A.receipt(added.head, 0, A.passed)))), "30", native) shouldBe Some(Next(Step.NativeIntent(1)))
    }

    "refuse a changed candidate, binding or coverage after adoption" in {
      Given("the adopted target and its original successful selection")
      val state = C.State("required", "Pure retained ordered selection", checks, "6", receipts, Some(A.original))
      def _issues_(policy: C.Policy = A.validation, inputs: D.Assessment = A.proposed) =
        R.currentApplicabilityIssues(state, A.target, policy, inputs)
      val row = A.row(A.python.identity).mapObject(_.add("executable", "/opt/python/bin/python3".asJson))
      val rebound = A.python.copy(native = A.python.native.map(_.copy(fixedBinding = Some(row))))
      val changedbinding = A.validation.copy(checks = checks :+ rebound, impact = Some(A.impact.copy(
        coverage = A.impact.coverage.init :+ A.coverage.copy(check = rebound), fullChecks = checks :+ rebound)))
      val changedcoverage = A.validation.copy(impact = Some(A.impact.copy(
        coverage = A.impact.coverage.init :+ A.coverage.copy(affectedPaths = Vector("examples"), inputPaths = Vector("examples")))))
      When("the current policy or inputs are compared again before an effect")
      val drifted = Vector(_issues_(changedbinding), _issues_(changedcoverage),
        _issues_(inputs = A.proposed.copy(changedPaths = (A.proposed.changedPaths :+ "z-new.txt").sorted)))
      Then("only the unchanged declaration remains applicable")
      _issues_() shouldBe empty
      drifted.foreach(_ should not be empty)
    }
  }

  "RRI-02 historical progress and independent review compatibility" should {
    "omit absent reviewInputs from old progress canonical wire without manufacturing an adoption or successful check" in {
      Given("the exact old v3 Integrated wire predating retained review input direction")
      val old = Json.obj("schemaVersion" -> S.schema.asJson, "payload" -> Json.obj(
        "stage" -> "Integrated".asJson, "root" -> target.root.asJson, "before" -> observed.asJson,
        "indexTree" -> Json.Null, "checkpoint" -> Json.Null, "after" -> Some(observed).asJson,
        "method" -> "local-ahead".asJson, "mergeHead" -> Json.Null, "validation" -> Json.Null, "finalTip" -> Json.Null))
      When("the current progress codec reads and writes the old historical payload")
      val restored = S.codec.decode(old).toOption.get
      Then("the complete old bytes remain canonical and no direction validation or semantic acceptance appears")
      S.codec.encode(restored) shouldBe old
      restored.reviewInputs shouldBe None
      restored.validation shouldBe None
      S.codec.encode(restored).hcursor.downField("payload").downField("reviewInputs").focus shouldBe None
    }

    "retain original request result codecs and refuse blind accept while any Unexamined input remains" in {
      Given("an original detailed review with complete candidate diffs successful-shaped checks and unresolved unknown inputs")
      val oldrequest = M.inputCodec.encode(request)
      val decision = M.Result("decision-needed", "Original partial observations accept no path; classification and semantic judgment remain unresolved", Vector.empty)
      val oldresult = Json.obj("schemaVersion" -> "sm-workflow.repository-native-merge-review-result.v1".asJson,
        "payload" -> Json.obj("decision" -> decision.decision.asJson, "rationale" -> decision.rationale.asJson, "findings" -> Json.arr()))
      val accept = M.Result("accept", "A blind acceptance cannot erase unknown input", Vector.empty)
      val policy = M.Policy("independent-fixture-review", 1)
      When("the unchanged old codecs roundtrip the issue and result and production admission examines blind acceptance")
      val decodedrequest = M.inputCodec.decode(oldrequest)
      val decodedresult = M.resultCodec.decode(oldresult)
      val blind = M.admitC(request, accept, policy)
      Then("decision-needed remains decision-needed and successful checks create no old accepted semantic coverage")
      decodedrequest shouldBe Right(request)
      decodedrequest.map(M.inputCodec.encode) shouldBe Right(oldrequest)
      decodedresult shouldBe Right(decision)
      M.resultCodec.encode(decision) shouldBe oldresult
      oldrequest.hcursor.downField("payload").downField("followUp").focus shouldBe None
      oldrequest.hcursor.downField("payload").downField("judgmentMode").focus shouldBe None
      blind.isSuccess shouldBe false
      M.admitC(request, decision, policy).isSuccess shouldBe true
      request.changedPaths shouldBe paths
      request.localDiff shouldBe "complete local candidate diff\n"
      request.remoteDiff shouldBe "complete remote candidate diff\n"
      request.checks shouldBe receipts
    }
  }
}
