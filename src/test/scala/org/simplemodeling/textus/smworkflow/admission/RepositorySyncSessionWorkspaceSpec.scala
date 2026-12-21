package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workspace.WorkspaceId
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.GivenWhenThen
import RepositorySyncPurpose as P
import RepositorySyncPurpose.given
import RepositorySyncSessionWorkspaceReceipt as R
import SplitPhaseExplicitPartitionFixture.take

/**
  * @since   Nov. 17, 2026
  * @version Dec.  4, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RepositorySyncSessionWorkspaceSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val progress = RepositorySyncPurposeRepairScopeFixture.progress
  private val candidate = progress.candidate.get
  private val source = take(WorkspaceId.parseC("sm-workflow-repository"))
  private val alias = take(WorkspaceId.parseC("purpose-slot-1"))
  private val id = take(GitSelectionId.parseC("purpose-test"))
  private val paths = candidate.changes.map(row => take(GitPath.parseC(row.path)))
  private val selection = GitSelectionParameters(id, paths, Some(candidate.message))
  private val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(0),
    ProcessExecutionCapture(Vector.empty, 0, false), ProcessExecutionCapture(Vector.empty, 0, false), Vector.empty, 2, "git")
  private val producer = take(P.producerC(candidate))
  private val materialization = GitExecutionResult(GitTarget(source, Some(selection)),
    GitOperation.MaterializePurposeCandidate(id, producer, alias), GitExecutionOutcome.Succeeded, Some(()), process, paths)
  private val root = GitExecutionResult(GitTarget(alias), GitOperation.Root, GitExecutionOutcome.Succeeded,
    Some("/fixture/session/candidate"), process, Vector.empty)
  private val head = GitExecutionResult(GitTarget(alias), GitOperation.Head, GitExecutionOutcome.Succeeded,
    Some(producer.commit), process, Vector.empty)
  private val slot = P.Slot(alias.value, Vector.empty,
    GoalPhaseStepAssessment.Policy("fixture", "code", "required", "off", "off", Vector.empty))

  "Session candidate retention" should {
    "accept only the actual selected Purpose check intent and fresh retry identities" in {
      val expected = "purpose-1-check-1-intent"
      RepositorySyncPurposeRuntime.returnedCheckIntentKey(expected, expected) shouldBe true
      RepositorySyncPurposeRuntime.returnedCheckIntentKey(expected + "-retry-7", expected) shouldBe true
      RepositorySyncPurposeRuntime.returnedCheckIntentKey(expected + "-retry-0", expected) shouldBe false
      RepositorySyncPurposeRuntime.returnedCheckIntentKey("purpose-1-check-2-intent", expected) shouldBe false
      RepositorySyncPurposeRuntime.returnedCheckIntentKey(expected + "-retry-7-other", expected) shouldBe false
    }

    "bind a native check only to an equivalent granted candidate program" in {
      val program = Json.obj("target" -> Json.fromString(source.value), "checkIdentity" -> Json.fromString("python-tests"),
        "identity" -> Json.fromString("python-unittest"), "capability" -> Json.fromString("python"),
        "executable" -> Json.fromString("/usr/bin/python3"), "fixedArguments" -> Json.arr(Json.fromString("-m")))
      val request = WorkflowValidation.Request("python-tests", WorkflowValidation.Purpose.Test,
        WorkflowValidation.Selection(WorkflowValidation.SelectionKind.All, Vector.empty), "python-unittest",
        source.value, None, None, None, "unittest-complete", Some(program))
      val check = RepositorySyncNativeMergeValidation.Check("python-tests", 1,
        workspace = Some(source.value), native = Some(request))
      val candidateProgram = program.mapObject(_.add("target", Json.fromString(alias.value)))
      def host(candidate: Json, granted: Boolean = true) = Json.obj(
        "validationChecks" -> Json.arr(program, candidate),
        "grants" -> Json.arr(Json.obj("componentId" -> Json.fromString("component"),
          "capabilities" -> Json.fromValues(if (granted) Vector(Json.fromString("python")) else Vector.empty))))
      val bound = take(RepositorySyncPurposeWorkspace.nativeCandidateCheckC(host(candidateProgram), "component", alias.value, check))
      bound.workspaceIdentity shouldBe alias.value
      bound.native.get.workspace shouldBe alias.value
      RepositorySyncPurposeWorkspace.nativeCandidateCheckC(host(candidateProgram, false), "component", alias.value, check).isSuccess shouldBe false
      val changed = candidateProgram.mapObject(_.add("executable", Json.fromString("/other/python3")))
      RepositorySyncPurposeWorkspace.nativeCandidateCheckC(host(changed), "component", alias.value, check).isSuccess shouldBe false
      RepositorySyncPurposeWorkspace.nativeCandidateCheckC(host(program), "component", alias.value, check).isSuccess shouldBe false
      val duplicate = host(candidateProgram).mapObject(_.add("validationChecks", Json.arr(program, candidateProgram, candidateProgram)))
      RepositorySyncPurposeWorkspace.nativeCandidateCheckC(duplicate, "component", alias.value, check).isSuccess shouldBe false
      RepositorySyncPurposeTestInterruption.direct(bound) shouldBe false
      RepositorySyncPurposeTestInterruption.direct(RepositorySyncNativeMergeValidation.Check("legacy-test", 1)) shouldBe true
    }
    "retain the candidate slot across native checks after leaving SBT batch admission" in {
      Given("a candidate slot with a typed project check and a host fallback for SBT batching")
      val request = WorkflowValidation.Request("python-tests", WorkflowValidation.Purpose.Test,
        WorkflowValidation.Selection(WorkflowValidation.SelectionKind.All, Vector.empty), "python-unittest",
        alias.value, None, None, None, "unittest-complete")
      val check = RepositorySyncNativeMergeValidation.Check("python-tests", 1,
        workspace = Some(alias.value), native = Some(request))
      val base = slot.copy(checks = Vector(check))
      val compile = RepositorySyncNativeMergeValidation.Check("purpose-compile", 2,
        WorkflowSbtValidation.Kind.Compile, Some(alias.value))
      When("the native batch replaces SBT batching and the workspace binding is resolved again")
      val before = RepositorySyncSessionWorkspace.slots(base, Vector(compile), nativeBatch = true)
      val after = RepositorySyncSessionWorkspace.slots(base, Vector.empty, nativeBatch = true)
      Then("the executable slot stays stable and only the exact old slot can be read as legacy")
      before._1 shouldBe after._1
      before._1.checks shouldBe Vector(check)
      before._2 shouldBe Some(base.copy(checks = Vector(check, compile)))
      RepositorySyncSessionWorkspace.slots(base, Vector(compile), nativeBatch = false) shouldBe
        ((base.copy(checks = Vector(check, compile)), None))
    }
    "replace only an unselected legacy placeholder with a registered candidate-native check" in {
      val unavailable = RepositorySyncNativeMergeValidation.Check("python-unittest", 1, setupRequired = Some("Missing Python binding"))
      val fallback = RepositorySyncNativeMergeValidation.Check("purpose-compile", 1,
        WorkflowSbtValidation.Kind.Compile, Some(alias.value))
      val request = WorkflowValidation.Request("declared-native", WorkflowValidation.Purpose.Test,
        WorkflowValidation.Selection(WorkflowValidation.SelectionKind.All, Vector.empty), "fixed-native",
        alias.value, None, None, None, "fixed-native-complete")
      val native = RepositorySyncNativeMergeValidation.Check(request.check, 1,
        workspace = Some(alias.value), native = Some(request))
      val before = slot.copy(checks = Vector(unavailable, fallback))
      val after = slot.copy(checks = Vector(native))
      val pending = progress.copy(selection = None, receipts = Vector.empty, assessment = None, review = None,
        reusable = Vector.empty, ordinaryGroups = Map.empty)
      RepositorySyncSessionWorkspace.unselectedNativeReplacement(pending, before, after) shouldBe true
      val issued = pending.copy(selection = Some(RepositorySyncProgramImpact.Selection("FULL", "Issued", Vector(native), Vector.empty)))
      RepositorySyncSessionWorkspace.unselectedNativeReplacement(issued, before, after) shouldBe false
      RepositorySyncSessionWorkspace.unselectedNativeReplacement(pending, before.copy(checks = Vector(fallback)), after) shouldBe false
      RepositorySyncSessionWorkspace.unselectedNativeReplacement(pending, before, after.copy(workspace = "other-copy")) shouldBe false
    }
    "round trip actual typed materialization and observations and reject crossed fields" in {
      val material = take(R.materializationC(candidate, materialization))
      val observedRoot = take(R.rootC(root))
      val observedHead = take(R.headC(head))
      val retained = R.Materialized(candidate, material, observedRoot, observedHead)
      retained.asJson.as[R.Materialized] shouldBe Right(retained)
      take(R.restoreC(retained, alias.value)) shouldBe ((materialization, root, head))
      R.restoreC(retained, "other-workspace").isSuccess shouldBe false
      R.restoreC(retained.copy(head = observedHead.copy(operation = "root")), alias.value).isSuccess shouldBe false
      R.materializationC(candidate, materialization.copy(outcome = GitExecutionOutcome.Failed(1))).isSuccess shouldBe false
      R.rootC(root.copy(value = None)).isSuccess shouldBe false
    }
    "retain the session slot and leave historic configured-slot progress readable" in {
      val host = P.SessionWorkspace("org.simplemodeling.textus.SmWorkflow", source.value, "purpose-parent", alias.value,
        "session", "candidate", slot)
      val session = progress.copy(sessionWorkspace = Some(host))
      session.asJson.as[P.Progress] shouldBe Right(session)
      P.slot(Some(P.Policy(Vector(slot.copy(workspace = "legacy-slot")), Vector.empty)), "repository", session) shouldBe Some(slot)
      val old = progress.copy(sessionWorkspace = None)
      old.asJson.hcursor.downField("sessionWorkspace").focus shouldBe None
      old.asJson.as[P.Progress] shouldBe Right(old)
      old.asJson.mapObject(_.add("sessionWorkspace", Json.Null)).as[P.Progress].isLeft shouldBe true
    }
    "retain an unfinished ordinary build without inventing a product result" in {
      val pending = RepositorySyncProgramImpact.Group(candidate.tree, alias.value, pending = Some("build"))
      val retained = progress.copy(ordinaryGroups = Map("ordinary-project-full" -> pending))
      retained.asJson.as[P.Progress] shouldBe Right(retained)
      retained.ordinaryGroups("ordinary-project-full").successful shouldBe false
      retained.receipts shouldBe progress.receipts
      retained.asJson.mapObject(_.add("ordinaryGroups", Json.Null)).as[P.Progress].isLeft shouldBe true
    }
    "preserve the historical managed binding without allocating or changing its evidence" in {
      Given("a historical managed candidate with an unobserved materialization and retained attempt evidence")
      val reference = org.goldenport.cncf.workspace.SessionCandidateWorkspaceRecord(
        "org.simplemodeling.textus.SmWorkflow", source.value, "purpose-parent", alias.value,
        "historical-session", "historical-candidate")
      val binding = RepositorySyncPurposeWorkspace.Binding(reference, slot)
      val retained = progress.copy(managedWorkspace = Some(binding))
      // This is the actual former wire shape: neither new field existed.
      val historical = retained.asJson.mapObject(_.remove("ordinaryGroups").remove("sessionWorkspace"))
      When("the stored historical shape is read by the integrated owner")
      val reopened = historical.as[P.Progress].toOption.get
      Then("the same binding and evidence survive, while a null or mixed binding is refused")
      reopened shouldBe retained
      reopened.effects shouldBe progress.effects
      reopened.receipts shouldBe progress.receipts
      reopened.attempt shouldBe progress.attempt
      reopened.managedWorkspace.get.materialization shouldBe None
      P.slot(None, "repository", reopened) shouldBe Some(slot)
      P.selectedSlot(None, "repository", reopened) shouldBe Some(slot)
      historical.mapObject(_.add("managedWorkspace", Json.Null)).as[P.Progress].isLeft shouldBe true
      val session = P.SessionWorkspace(reference.component, source.value, reference.parent, alias.value,
        reference.session, reference.candidate, slot)
      retained.copy(sessionWorkspace = Some(session)).asJson.as[P.Progress].isLeft shouldBe true
    }
  }
}
