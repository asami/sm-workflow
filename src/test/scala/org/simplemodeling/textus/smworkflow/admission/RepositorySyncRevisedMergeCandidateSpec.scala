package org.simplemodeling.textus.smworkflow.admission

import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workflow.ContextReference
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import RepositorySyncManagedGitObservation as G
import RepositorySyncMergeCheckContinuation as M
import RepositorySyncNativeMergeValidation as C
import RepositorySyncNativeProgressStore as N
import RepositorySyncRevisedMergeCandidate as R
import RepositorySyncValidationContinuation as V
import SplitPhaseExplicitPartitionFixture.take

/** Executable specification of a revised candidate after an ended FixCheck.
  * @since   Dec. 14, 2026
  * @version Dec. 24, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RepositorySyncRevisedMergeCandidateSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import RepositorySyncMergeCheckContinuationFixture.*

  "Revised pending merge validation after an ended FixCheck" should {
    "bind a separate staged tree and start fresh validation with the old history retained" in {
      Given("an actual-shaped retained FixCheck timeout target and a separately staged amendment")
      val nooutput = ProcessExecutionCapture(Vector.empty, 0, false)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), nooutput, nooutput, Vector.empty, 1, "fixture-compile")
      val compile = SbtExecutionAttempt.Observed(SbtExecutionResult(take(C.productTargetC(checks.head)),
        SbtOperation.Compile, process))
      val compilecheck = checks(0)
      val compiled = take(C.productAttemptPayloadC(intent, compilecheck, compile))
      val receipts = compiled.validation.fold(Vector.empty[C.Receipt])(_.receipts) :+ C.Receipt("test", "exited", Some(0), "", "")
      val lintintentkey = N.candidateKey(sourceNamespace, "validation-intent-4")
      val lintresultkey = N.candidateKey(sourceNamespace, "validation-result-4")
      val lintintent = intent.copy(validation = Some(state.copy(receipts = receipts)))
      val oldtarget = target.copy(frontierRevision = "26", frontierCause = "native-repository:session:" + lintresultkey,
        intentKey = lintintentkey, intentReference = ContextReference("session:native-" + lintintentkey, "1"),
        intentPayload = N.codec.encode(lintintent), checkIndex = 4, check = checks(2), successfulPrefix = receipts, timedOut = true)
      val path = "src/main/scala/Added.scala"
      val next = actual.copy(observed = actual.observed.copy(dirty = actual.observed.dirty :+ G.DirtyPath('A', ' ', path, None)))
      val amendment = R.RevisedCandidate(next, "f" * 40, Vector(path))
      val revised = oldtarget.copy(revised = Some(amendment))
      val decision = direction.copy(target = revised, choice = R.revisedChoice)

      When("the public continuation binds the independently selected revision")
      val binding = M.bindingC(revised.componentInstance, revised, decision.choice, decision.rationale,
        context.participantIdentity, reference, ended = true, accepted = true)
      val successor = R.successorPayload(candidate, decision)

      Then("the same parents, conflict resolution method and push direction remain with a fresh validation prefix")
      binding.isSuccess shouldBe true
      M.targetC(M.targetRecord(revised)).toOption shouldBe Some(revised)
      R.availableChoices(revised) shouldBe Vector(R.revisedChoice, "Defer")
      R.successfulSeed(oldtarget) shouldBe receipts
      R.successfulSeed(revised) shouldBe empty
      successor.before shouldBe candidate.before
      successor.mergeHead shouldBe candidate.mergeHead
      successor.method shouldBe candidate.method
      successor.pushContinuation shouldBe candidate.pushContinuation
      successor.indexTree shouldBe Some(amendment.indexTree)
      successor.after shouldBe Some(next.observed)
      successor.mergeCheckContinuation shouldBe Some(decision)
      successor.validation shouldBe None

      And("a changed parent, unstaged input, missing timeout or ordinary same-tree authorization cannot select the revised candidate")
      val wrongparent = next.copy(mergeHead = Some("c" * 40))
      val dirty = next.copy(observed = next.observed.copy(dirty = Vector(G.DirtyPath('A', 'M', path, None))))
      Vector(revised.copy(revised = Some(amendment.copy(actual = wrongparent))),
        revised.copy(revised = Some(amendment.copy(actual = dirty))),
        revised.copy(revised = Some(amendment.copy(paths = Vector("../outside.scala")))),
        revised.copy(timedOut = false)).foreach(value => M.validTarget(value) shouldBe false)
      V.decodeAnyAnswer(V.MergeCheckTarget(revised), answer.asJson).isLeft shouldBe true
      V.decodeAnyAnswer(V.MergeCheckTarget(oldtarget),
        answer.copy(choice = R.revisedChoice).asJson).isLeft shouldBe true
    }

    "leave the staged tree to continuation admission when resolving service paths" in {
      Given("a retained check awaiting an explicit direction and a subsequent admitted continuation")
      val checking = Some("sync.ValidationChecking")
      val admitted = Some("sync.MergeCheckContinuationAdmitted")
      val validated = Some("sync.MergeValidated")

      When("standard RepositorySync resolves the paths needed by the public operation")

      Then("describing and adopting the check need no conflict inventory, and Advance leaves the index check to the continuation")
      R.checkDirectionUsesNoConflictPaths(V.describeOperation, checking) shouldBe true
      R.checkDirectionUsesNoConflictPaths(V.adoptionOperation, checking) shouldBe true
      R.checkDirectionUsesNoConflictPaths(V.describeOperation, Some("sync.RepairDecisionRequired")) shouldBe true
      R.checkDirectionUsesNoConflictPaths(V.adoptionOperation, Some("sync.RepairDecisionRequired")) shouldBe true
      R.checkDirectionUsesNoConflictPaths("advanceRepositorySync", checking) shouldBe false
      R.checkDirectionUsesNoConflictPaths(V.describeOperation, validated) shouldBe false
      R.pathDiscoveryRequiresOriginalIndex(admitted) shouldBe false
      R.pathDiscoveryRequiresOriginalIndex(validated) shouldBe true
    }

    "continue a staged version amendment after a FixCheck preparation refusal and a submodule refresh" in {
      Given("a pending merge observed before its already selected gitlink was checked out")
      val stale = actual.copy(observed = actual.observed.copy(dirty = actual.observed.dirty :+
        G.DirtyPath('M', 'M', "ai/directive", None)))
      val refreshed = stale.copy(observed = stale.observed.copy(dirty = stale.observed.dirty.init :+
        G.DirtyPath('M', ' ', "ai/directive", None)))
      val saved = candidate.copy(after = Some(stale.observed))
      val lint = checks(2)
      val capture = ProcessExecutionCapture(Vector.empty, 0, false)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), capture, capture, Vector.empty, 1, "fixture-compile")
      val compile = SbtExecutionAttempt.Observed(SbtExecutionResult(take(C.productTargetC(checks.head)),
        SbtOperation.Compile, process))
      val compiled = take(C.productAttemptPayloadC(intent, checks.head, compile))
      val receipts = compiled.validation.toVector.flatMap(_.receipts) :+ C.Receipt("test", "exited", Some(0), "", "")
      val prepared = saved.copy(stage = "ValidationChecking", validation = Some(state.copy(receipts = receipts)))
      val key = N.candidateKey(sourceNamespace, "validation-intent-4")
      val refusal = M.PreparationRefusal(lint.workspaceIdentity, lint.kind, "Complete pending diff exceeded stdout capacity")
      val recovered = target.copy(frontierRevision = "26",
        frontierCause = "native-repository:session:" + N.candidateKey(sourceNamespace, "validation-preparation-rejected-4"),
        candidatePayload = N.codec.encode(saved), intentPayload = N.codec.encode(prepared), intentKey = key,
        intentReference = ContextReference("session:native-" + key, "1"), checkIndex = 4, check = lint,
        successfulPrefix = receipts, actual = refreshed, preparationRefusal = Some(refusal))

      When("the exact gitlink is checked out and the separately authorized version change is staged")
      val path = "project.yaml"
      val amended = refreshed.copy(observed = refreshed.observed.copy(dirty = refreshed.observed.dirty :+
        G.DirtyPath('M', ' ', path, None)))
      val revised = recovered.copy(actual = stale, revised = Some(R.RevisedCandidate(amended, "f" * 40, Vector(path))))

      Then("the current resolved tree can be qualified without erasing the old candidate or inventing an execution")
      M.preparationMessage(Some(refusal)) should include (refusal.diagnostic)
      M.validTarget(recovered) shouldBe true
      M.validTarget(revised) shouldBe true
      M.admitsAnswer(revised, R.revisedChoice, ended = true, accepted = false) shouldBe true
      M.admitsAnswer(revised, R.revisedChoice, ended = true, accepted = true) shouldBe false
      R.successfulSeed(revised) shouldBe empty
      M.validTarget(recovered.copy(actual = stale)) shouldBe false
    }

    "require the scoped nonzero FixCheck context, a repaired tree and authority for a known failure" in {
      Given("a staged repair after the native deterministic lint stop")
      val path = "src/main/scala/Repair.scala"
      val lint = checks(2).copy(lintPaths = Some(Vector(path)))
      val selected = checks.updated(2, lint)
      val capture = ProcessExecutionCapture(Vector.empty, 0, false)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), capture, capture, Vector.empty, 1, "fixture-compile")
      val observed = SbtExecutionAttempt.Observed(SbtExecutionResult(take(C.productTargetC(checks.head)),
        SbtOperation.Compile, process))
      val compiled = take(C.productAttemptPayloadC(intent, selected(0), observed))
      val receipts = compiled.validation.toVector.flatMap(_.receipts) :+ C.Receipt("test", "exited", Some(0), "", "")
      val lintintent = intent.copy(validation = Some(state.copy(selected = selected, receipts = receipts)))
      val lintkey = N.candidateKey(sourceNamespace, "validation-intent-4")
      val amended = actual.copy(observed = actual.observed.copy(dirty = actual.observed.dirty :+ G.DirtyPath('A', ' ', path, None)))
      val stopped = target.copy(frontierRevision = (target.intentRevision.toLong + 3L).toString,
        frontierCause = "native-repository:session:repair-" + (target.intentRevision.toLong + 2L) + "-deterministic-lint-blocked",
        intentKey = lintkey, intentReference = ContextReference("session:native-" + lintkey, "1"),
        intentPayload = N.codec.encode(lintintent), checkIndex = 4, check = lint, selectedChecks = selected,
        successfulPrefix = receipts, preparationRefusal = None, repairStopped = true,
        revised = Some(R.RevisedCandidate(amended, "f" * 40, Vector(path))))
      val approved = answer.copy(choice = R.revisedChoice, acceptOriginalUncertainty = false)

      When("the public operation decodes the retained stop and the operator's direction")
      val decoded = M.targetC(M.targetRecord(stopped))
      val decision = V.decodeAnyAnswer(V.MergeCheckTarget(stopped), approved.asJson)

      Then("it uses the existing revision choice and starts with no prior receipts")
      decoded.toOption shouldBe Some(stopped)
      decision shouldBe Right(approved)
      R.successfulSeed(stopped) shouldBe empty
      val unchanged = stopped.copy(revised = None)
      M.validTarget(unchanged) shouldBe true
      R.availableChoices(unchanged) shouldBe Vector(M.deferFailedFixCheck, "Defer")
      V.decodeAnyAnswer(V.MergeCheckTarget(unchanged), approved.asJson).isLeft shouldBe true
      val deferred = approved.copy(choice = M.deferFailedFixCheck)
      V.decodeAnyAnswer(V.MergeCheckTarget(unchanged), deferred.asJson) shouldBe Right(deferred)
      V.decodeAnyAnswer(V.MergeCheckTarget(stopped), deferred.asJson).isLeft shouldBe true
      V.decodeAnyAnswer(V.MergeCheckTarget(unchanged), deferred.copy(priorExecutionEnded = false).asJson).isLeft shouldBe true
      V.decodeAnyAnswer(V.MergeCheckTarget(unchanged), deferred.copy(acceptOriginalUncertainty = true).asJson).isLeft shouldBe true
      M.validTarget(stopped.copy(timedOut = true)) shouldBe false
      M.validTarget(stopped.copy(frontierCause = "native-repository:session:unrelated-repair")) shouldBe false
      V.decodeAnyAnswer(V.MergeCheckTarget(stopped), approved.copy(acceptOriginalUncertainty = true).asJson).isLeft shouldBe true
    }

    "qualify ordinary additions and same-mode edits from the actual tree diff" in {
      Given("Git tree changes for a Scala edit and an added specification")
      val prior = take(GitObjectId.parseC("a" * 40))
      val current = take(GitObjectId.parseC("b" * 40))
      val code = take(GitPath.parseC("src/Rule.scala"))
      val spec = take(GitPath.parseC("src/RuleSpec.scala"))
      val edit = GitTreeChange("100644", "100644", Some(prior), Some(current), "M", code)
      val addition = GitTreeChange("000000", "100644", None, Some(current), "A", spec)

      When("the staged delta is qualified for revision")

      Then("ordinary amendments are accepted and deletions, new modes, and duplicate paths are refused")
      R.amendmentPathsC(Vector(addition, edit)).toOption shouldBe Some(Vector(code.value, spec.value))
      R.amendmentPathsC(Vector(edit.copy(newMode = "100755"))).isSuccess shouldBe false
      R.amendmentPathsC(Vector(edit.copy(newMode = "000000", newBlob = None, status = "D"))).isSuccess shouldBe false
      R.amendmentPathsC(Vector(addition.copy(newMode = "120000"))).isSuccess shouldBe false
      R.amendmentPathsC(Vector(edit, edit)).isSuccess shouldBe false
    }
  }
}
