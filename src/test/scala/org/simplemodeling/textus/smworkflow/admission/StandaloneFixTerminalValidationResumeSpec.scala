package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.StoredProcessExecutionId
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.InstanceIdentity
import org.goldenport.cncf.workspace.WorkspaceId
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scala.language.strictEquality
import StandaloneFixExecution as S
import StandaloneFixTerminalValidationResume as R
import WorkflowSbtValidation as T
import RepositorySyncNativeMergeValidation as V
import BoundedWorkRuntime.given

/** Selection of a new attempt after an authentic earlier validation failure.
  * @since   Dec. 29, 2026
  * @version Dec. 29, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class StandaloneFixTerminalValidationResumeSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _take[A](value: Consequence[A]): A = value match {
    case Consequence.Success(result) => result
    case other => fail("Fixture setup failed: " + other)
  }

  private val _session = "fixture-validation-session"
  private val _candidate = S.Candidate("a" * 40, "b" * 40, Vector("src/Example.scala"), "retained diff")
  private val _checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, T.Kind.Compile),
    GoalPhaseNativeValidation.Check("first-spec", 2, T.Kind.TestOnly),
    GoalPhaseNativeValidation.Check("second-spec", 3, T.Kind.TestOnly))
  private val _input = S.Input("fixture-repository", "qualify-selected", "Qualify the selected inputs", Vector("src"),
    _checks.map(_.identity), Vector("All selected checks pass"), Vector(ContextReference("request", "1")), reviewRequired = false,
    kind = "validation", scalaLint = "off")
  private val _direction = R.Direction("9", _checks(1).identity, _candidate.head, _candidate.tree,
    "The required generator classpath is now available")

  private def _receipt(check: GoalPhaseNativeValidation.Check, passed: Boolean, session: String = _session): V.Receipt = {
    val id = _take(StoredProcessExecutionId.parseC(s"619786cb-62bd-478f-af40-b25fe87b3e1${check.ordinal}"))
    val revision = if (passed) "5" else "7"
    val owner = _take(WorkflowSbtCompletion.Context.createC(InstanceIdentity(session), None, revision,
      S.snapshot(_candidate), check.identity, 0))
    val target = WorkflowSbtCompletion.Target(_take(WorkspaceId.parseC(check.workspaceIdentity)), None)
    val intent = WorkflowSbtCompletion.Intent(id, owner, target, WorkflowManagedProcessExecution.validationOperation(check.kind))
    val facts = T.Facts(check.kind, if (passed) T.Outcome.Succeeded else T.Outcome.Failed, None, None)
    V.managedSbtReceipt(check.identity, facts, WorkflowSbtCompletion.Reference(intent, "fixture-sbt", 512, 20,
      stdoutComplete = true, stderrComplete = true, elapsedMillis = 200, termination = "exited",
      exitCode = Some(if (passed) 0 else 1)))
  }

  private def _failed(): BoundedWorkRuntime.Payload = {
    val initial = _take(S.startC(_input, "fixture-participant", _checks))
    val selected = _take(S.candidateC(initial, _candidate))
    val compiled = _take(S.observedC(_take(S.intentC(selected)), _receipt(_checks.head, true)))
    val stopped = _take(S.observedC(_take(S.intentC(compiled)), _receipt(_checks(1), false)))
    BoundedWorkRuntime.Payload(stopped.copy(automaticCount = 2, ordinaryCount = 1), "/fixture", "main", _candidate.head)
  }

  "An explicit retry of stopped validation-only work" should {
    "keep the candidate and the successful prefix while selecting only the failed check and its original suffix" in {
      Given("a retained successful Compile and a terminal TestOnly failure with one remaining check")
      val source = _failed()
      source.state.stage shouldBe "Human"
      val original = source.asJson
      When("the exact retained source revision and failed check are selected")
      val selected = _take(R.selectC(_session, 9, source, _direction))
      val intent = _take(S.intentC(selected.state))
      Then("the new checkpoint retains all business state and ordinary Advance sees the original failed check first")
      selected.state.stage shouldBe "Validate"
      java.util.Objects.equals(selected.state.receipts, source.state.receipts.take(1)) shouldBe true
      java.util.Objects.equals(selected.state.selected, _checks) shouldBe true
      intent.pendingCheck shouldBe Some(_checks(1).identity)
      java.util.Objects.equals(selected.state.candidate, source.state.candidate) shouldBe true
      selected.state.generation shouldBe source.state.generation
      selected.state.automaticCount shouldBe source.state.automaticCount
      selected.state.ordinaryCount shouldBe source.state.ordinaryCount
      java.util.Objects.equals(selected.state.repairControl, source.state.repairControl) shouldBe true
      selected.terminalValidationResume shouldBe Some(_direction)
      source.asJson.noSpaces shouldBe original.noSpaces
    }

    "refuse stale targets, altered candidates, and failures without a terminal receipt for that Session" in {
      Given("a stopped checkpoint and directions that cross its original scope")
      val source = _failed()
      val wrongdirections = Vector(_direction.copy(sourceRevision = "8"), _direction.copy(check = _checks.last.identity),
        _direction.copy(head = "e" * 40), _direction.copy(tree = "c" * 40))
      val failed = source.state.receipts.last
      val missing = source.copy(state = source.state.copy(receipts = source.state.receipts.init :+ failed.copy(managedSbt = None)))
      val live = source.copy(state = source.state.copy(stage = "ValidationIntent", pendingCheck = Some(_checks(1).identity)))
      val foreign = source.copy(state = source.state.copy(receipts = source.state.receipts.init :+
        _receipt(_checks(1), passed = false, session = "other-session")))
      val badprefix = source.copy(state = source.state.copy(receipts = Vector(_receipt(_checks.head, false), failed)))
      When("each change is submitted as authorization for another attempt")
      val failures = wrongdirections.map(R.selectC(_session, 9, source, _).isSuccess) ++
        Vector(missing, live, foreign, badprefix).map(R.selectC(_session, 9, _, _direction).isSuccess)
      Then("no such direction can select a retry")
      failures shouldBe Vector.fill(failures.size)(false)
    }

    "retain legacy checkpoint decoding and reject extra or repeated fields in the new direction" in {
      Given("a checkpoint written without a direction and a new exact request")
      val source = _failed()
      val wire = _direction.asJson
      val selected = _take(R.selectC(_session, 9, source, _direction))
      When("each retained checkpoint is decoded and changed input is read")
      val old = source.asJson.as[BoundedWorkRuntime.Payload]
      val accepted = selected.asJson.as[BoundedWorkRuntime.Payload]
      val extra = R.readC(wire.mapObject(_.add("candidate", Json.Null)).noSpaces)
      val repeated = R.readC(wire.noSpaces.dropRight(1) + ",\"check\":\"first-spec\"}")
      Then("old checkpoints stay valid and the new immutable direction round-trips")
      old.toOption.get.terminalValidationResume shouldBe None
      accepted.toOption.get.terminalValidationResume shouldBe Some(_direction)
      _take(R.readC(wire.noSpaces)) shouldBe _direction
      extra.isSuccess shouldBe false
      repeated.isSuccess shouldBe false
    }
  }
}
