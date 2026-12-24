package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import java.nio.file.{Files, Path}
import org.goldenport.Consequence
import org.goldenport.cncf.action.{ActionCall, CommandAction}
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.protocol.Request
import org.scalatest.GivenWhenThen
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeCandidate as C
import GoalPhaseOrderedProgression as O
import SplitPhaseExplicitPartitionFixture.take

/** A Session retained at Closing by an earlier runtime, which checked and
  * reviewed an empty merge checkpoint. Native records come from the normal
  * owners; only the omitted qualification step is arranged by this fixture.
  * @since   Dec. 22, 2026
  * @version Dec. 22, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseCommittedMergeOperationSpec extends AnyWordSpec with GivenWhenThen
    with GoalPhaseValidationRecoveryOperationFixture {
  override protected def recoveryStrategyFixture: Boolean = true
  private var _declaration = Option.empty[GoalPhaseNativeRun.Declaration]
  override protected def goal_declaration_selected(declaration: GoalPhaseNativeRun.Declaration): Unit =
    _declaration = Some(declaration)

  private def _git(root: Path, arguments: String*): Unit = take(_run_setup_command_(Vector("-C",
    root.resolve("repository").toString, "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid") ++ arguments))

  /** One real merge whose second parent implements the owned Step path. */
  private def _merge(root: Path): Unit = {
    val repository = root.resolve("repository")
    _git(root, "checkout", "-b", "upstream-work")
    Files.writeString(repository.resolve("value.txt"), "selected semantic change\n")
    Files.writeString(repository.resolve("imported.md"), "Imported upstream contribution\n")
    _git(root, "add", "--", "value.txt", "imported.md")
    _git(root, "commit", "--no-verify", "--no-gpg-sign", "-m", "Upstream Step implementation")
    _git(root, "checkout", "main")
    _git(root, "merge", "--no-ff", "--no-commit", "upstream-work")
    Files.writeString(repository.resolve("resolved.md"), "Merge-owned resolution\n")
    _git(root, "add", "--", "resolved.md")
    _git(root, "commit", "--no-verify", "--no-gpg-sign", "-m", "Join upstream Step implementation")
  }

  private def _candidate_c(session: GoalPhaseNativeRun.Session, call: Setup, cause: String): Consequence[C.Saved] =
    session.storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, C.codec).flatMap { adapter =>
      val key = cause.stripPrefix("ordered-candidate:")
      val source = session.current.history.find(_.causation.value == cause).map(_.revision.value - 1)
      def _load_(revision: Long): Consequence[Option[C.Saved]] = adapter.loadRetainedC(
        WorkflowMechanicalTransition.Reference(session.current.identity.value + ":ordered-candidate:" + revision + ":" + key, "1"))(
        using call.executionContext).map(_.map(value => C.Saved(value.receipt.next, value.receipt.payload.value)))
      (1L to source.getOrElse(session.current.revision.value)).toVector.reverse
        .foldLeft(Consequence.success(Option.empty[C.Saved])) { (found, revision) =>
          found.flatMap(value => if (value.nonEmpty) Consequence.success(value) else _load_(revision))
        }.flatMap(_.map(Consequence.success).getOrElse(
          Consequence.stateConflict("Specification has no retained candidate for " + cause)))
    }

  /** Native Goal storage admits only its owning operation; this read-through selects that identity. */
  private def _advance_core(call: Setup): ActionCall.Core = call.core.copy(action = new CommandAction {
    val request = Request.of(component = call.core.component.get.name, service = "GoalPhaseService",
      operation = GoalPhaseNativeRun.advanceOperation.operation)
    def createCall(core: ActionCall.Core): ActionCall = throw new IllegalStateException("Specification context is never executed")
  })

  private def _session_c(call: Setup, identity: String): Consequence[GoalPhaseNativeRun.Session] =
    GoalPhaseRuntimeCatalog.loadC().flatMap(catalog =>
      GoalPhaseNativeRun.retainedSessionC(identity, _declaration.get, catalog.definition, _advance_core(call)))

  /** The checks an earlier runtime selected directly after the empty observation. */
  private def _validate_unqualified(episode: RecoveryEpisode, identity: String): Unit = episode.prepare(call => for {
    session <- _session_c(call, identity)
    candidate <- _candidate_c(session, call, "ordered-candidate:candidate")
    started = session.started.receipt.payload.value
    initial <- O.startC(started.plan, started.base, started.repairPolicy)
    ready <- initial.acceptC(O.SemanticCompleted(initial.next.asInstanceOf[O.Semantic].key, "Fixture implementation"))
    controller <- C.observedStateC(ready, candidate.payload, None)
    _ = candidate.payload.committedWork shouldBe None
    _ = candidate.payload.diff shouldBe Some("")
    _ <- GoalPhaseNativeValidation.advanceC(session, _declaration.get, _advance_core(call), candidate, controller,
      _ => Consequence.unit, Some(session.current))
  } yield ())

  private def _head(episode: RecoveryEpisode): String = {
    var selected = ""
    episode.prepare(call => call.observeC().map(value => { selected = value.head; () }))
    selected
  }

  "A Session retained at Closing with an empty merge checkpoint" should {
    "return once to checks and independent review of the committed change, then close with the same merge" in {
      Given("an accepted review whose changed paths and diff were empty although the merge implements the Step")
      val root = freshRecoveryRoot("committed-merge")
      var session = ""
      var merge = ""
      val interruption: String => Consequence[Unit] = point =>
        if (point == "goal-candidate-observed") Consequence.stateConflict("Fixture stops before merge qualification")
        else Consequence.unit
      withRecoveryEpisode(root, initialize = true, acknowledgement = Some(interruption)) { episode =>
        session = episode.start().sessionId
        val implementation = episode.advance(session)
        _merge(root)
        merge = _head(episode)
        episode.submitImplementation(implementation).accepted shouldBe true
        episode.call("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(session)).isSuccess shouldBe false
        episode.current(session).causation.value shouldBe "ordered-candidate:candidate"
        _validate_unqualified(episode, session)
      }
      var before = Option.empty[InstanceRecord]
      withRecoveryEpisode(root) { episode =>
        val unqualified = episode.advance(session)
        unqualified.work.get.kind shouldBe "ReviewStep"
        unqualified.work.get.review.get.changedPaths shouldBe empty
        unqualified.work.get.review.get.diff shouldBe ""
        episode.acceptReview(unqualified, "empty-merge-review")
        before = Some(episode.current(session))
      }
      compileExecutions(root).size shouldBe 1
      withRecoveryEpisode(root) { episode =>
        When("the current runtime resumes the retained Session")
        val review = episode.advance(session)
        val again = episode.advance(session)
        Then("the owned change receives fresh checks and review while the earlier history stays unchanged")
        review.work.get.kind shouldBe "ReviewStep"
        review.work.get.candidate.get.head shouldBe merge
        review.work.get.review.get.changedPaths shouldBe Vector("value.txt")
        review.work.get.review.get.diff should include("+selected semantic change")
        review.work.get.review.get.diff should not include "Imported upstream contribution"
        review.work.get.review.get.diff should not include "Merge-owned resolution"
        review.repairProgress.get.automaticCount shouldBe 0
        again.issuedWorkContext shouldBe review.issuedWorkContext
        again.work.get.candidate shouldBe review.work.get.candidate
        compileExecutions(root).size shouldBe 2
        val requalified = episode.current(session)
        requalified.history.take(before.get.history.size) shouldBe before.get.history
        requalified.history.count(_.causation.value == GoalPhaseCommittedStepWork.closingCause) shouldBe 1
        episode.prepare(call => for {
          native <- _session_c(call, session)
          saved <- _candidate_c(native, call, GoalPhaseCommittedStepWork.closingCause)
          upstream = saved.payload.committedWork.get.upstream.get
          _ = upstream.adopted shouldBe Vector("value.txt")
          _ = upstream.imported shouldBe Vector("imported.md")
          _ = upstream.resolved shouldBe Vector("resolved.md")
        } yield ())
        When("the new review is accepted and the exact existing work receives Step authority")
        _accept_existing(episode, review)
        val closed = episode.advance(session)
        Then("the merge itself is the Step result and no commit is added")
        closed.work.get.kind shouldBe "ReviewPhase"
        closed.work.get.completed.map(_.commit.identity) shouldBe Vector(merge)
        _head(episode) shouldBe merge
      }
    }
  }

  "A Step implemented by one committed merge" should {
    "qualify before its first checks and close with that merge" in {
      Given("a new Session whose assigned implementation reached the branch as a real merge")
      val root = freshRecoveryRoot("committed-merge-first")
      withRecoveryEpisode(root, initialize = true) { episode =>
        val session = episode.start().sessionId
        val implementation = episode.advance(session)
        _merge(root)
        val merge = _head(episode)
        episode.submitImplementation(implementation).accepted shouldBe true
        When("ordinary Advance observes the clean merge")
        val review = episode.advance(session)
        Then("one check run and one review cover the owned change")
        review.work.get.kind shouldBe "ReviewStep"
        review.work.get.review.get.changedPaths shouldBe Vector("value.txt")
        review.work.get.review.get.diff should include("+selected semantic change")
        review.work.get.review.get.diff should not include "Imported upstream contribution"
        compileExecutions(root).size shouldBe 1
        When("the review is accepted and the existing work receives Step authority")
        _accept_existing(episode, review)
        val closed = episode.advance(session)
        Then("the merge is the Step result")
        closed.work.get.kind shouldBe "ReviewPhase"
        closed.work.get.completed.map(_.commit.identity) shouldBe Vector(merge)
        _head(episode) shouldBe merge
      }
    }
  }

  private def _accept_existing(episode: RecoveryEpisode, review: V.GoalPhaseAdvanceResult): Unit = {
    episode.acceptReview(review, "committed-merge-review")
    val waiting = episode.advance(review.sessionId)
    waiting.kind shouldBe "Wait"
    val target = waiting.authorityContext.get
    target.purpose shouldBe NativeExternalEvidence.Purpose.StepClosure.identity
    val scope = NativeCallerExecutionFixture.json(target.scope)
    val binding = Json.obj("componentInstance" -> Json.fromString(target.componentInstance), "scope" -> scope)
    episode.prepare(call => call.evidenceC(NativeExternalEvidence.Purpose.StepClosure,
      ThreeWorkflowExternalEvidencePorts.key(review.sessionId, scope.hcursor.get[String]("sourceRevision").toOption.get),
      ContextReference("fixture-existing-work-authority", "1"), "participant", binding))
  }
}
