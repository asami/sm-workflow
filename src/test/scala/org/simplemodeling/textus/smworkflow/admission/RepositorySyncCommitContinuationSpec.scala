package org.simplemodeling.textus.smworkflow.admission

import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult, ProcessExecutionTermination}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import RepositorySyncNativeConvergence as C
import RepositorySyncNativeProgressStore as N
import RepositorySyncLegacyCommitFailure as K
import SplitPhaseExplicitPartitionFixture.take

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class RepositorySyncCommitContinuationSpec extends AnyWordSpec with Matchers {
  "Commit continuation after examined coverage" should {
    "select the adjacent admitted candidate instead of the old review source" in {
      val initial = InstanceRecord(InstanceIdentity("session"), take(RepositorySyncDefinitionBinding.bindC), initialRevision,
        Lifecycle.NotStarted, None, CorrelationReference("correlation"), CausationReference("start"), None, None, None, Vector.empty)
      def _advance_(from: InstanceRecord, stage: String, key: String): InstanceRecord = take(from.appendC(from.revision,
        HistoryEntry(HistorySequence(from.history.size.toLong + 1), from.revision.next, Lifecycle.Active,
          Some(ProgressionReference("sync." + stage)), from.correlation, CausationReference("native-repository:session:" + key),
          None, None, None)))
      val fixture = RepositorySyncReviewInputContinuationFixture
      val source = fixture.target
      val direction = RepositorySyncReviewInputContinuation.Direction(source, fixture.answer.choice,
        fixture.answer.rationale, source.context.participantIdentity, source.review.result, false, false)
      val revisedRecord = _advance_(initial, "MergeValidated", "review-inputs-validated")
      val revised = N.Stage(revisedRecord, N.Payload("MergeValidated", source.root, source.candidate.before,
        indexTree = Some(source.indexTree), mergeHead = Some(source.candidate.mergeHead), reviewInputs = Some(direction)))
      val assessment = RepositorySyncMergeAssessment.Result(
        RepositorySyncMergeAssessment.Policy("conditional", "not-applicable", "off", "fixture", Vector.empty),
        revisedRecord.revision.value.toString, "admit", "complete independent scope", Vector.empty, Vector.empty, false)
      val admitted = N.Stage(_advance_(revised.record, "MergeAdmitted", "merge-admitted"),
        revised.payload.copy(stage = "MergeAdmitted", assessment = Some(assessment)))
      val intent = N.Stage(_advance_(admitted.record, "NativeCommitPreparing", "commit-intent"),
        admitted.payload.copy(stage = "NativeCommitPreparing"))

      C.matchesExaminedCommit(intent.record, revised, admitted, intent) shouldBe true
      C.matchesExaminedCommit(revised.record, revised, admitted, intent) shouldBe false
      C.matchesExaminedCommit(intent.record, revised, admitted,
        intent.copy(payload = intent.payload.copy(indexTree = Some("b" * 40)))) shouldBe false
      C.matchesExaminedCommit(intent.record, revised.copy(payload = revised.payload.copy(reviewInputs = None)), admitted, intent) shouldBe false
    }

    "retain the exact failed process capture and refuse unrelated termination" in {
      val stderr = "fatal: unable to prepare the pending merge commit\n".getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      val result = ProcessExecutionResult(ProcessExecutionTermination.Exited(128),
        ProcessExecutionCapture(Vector.empty, 0, false), ProcessExecutionCapture(stderr, stderr.size.toLong, false),
        Vector.empty, 60, "commit-pending-fixture")
      val encoded = WorkflowSbtCapture.encode(result)
      C.failedCommitCapture(encoded) shouldBe true
      WorkflowSbtCapture.decode(encoded).toOption.map(_.stderr.content) shouldBe Some(stderr)
      C.failedCommitCapture(WorkflowSbtCapture.encode(result.copy(termination = ProcessExecutionTermination.Exited(0)))) shouldBe false
      C.failedCommitCapture(WorkflowSbtCapture.encode(result.copy(termination = ProcessExecutionTermination.TerminationUnconfirmed))) shouldBe false
    }

    "associate a legacy CNCF failure with its exact original pending merge" in {
      val scope = K.Scope("component", "session", "caller", "native-repository:session:commit-intent",
        45L, "/fixture/repository", "a" * 40, "b" * 40, "c" * 40)
      val trace = "file:///fixture/commit.stderr"
      val started = """[cncf-runtime-event] {"state":"runtime-started","pid":42196}"""
      val terminal = "[Enum(Warn):warn] status=400;actual:operation=commit-pending;outcome=failed(exitCode=128);" +
        "termination=exited(exitCode=128);stdout={byteCount=0,retainedBytes=0,truncated=false};" +
        "stderr={byteCount=184,retainedBytes=184,truncated=false};source:GitExecution.scala[486,15]"
      val observation = take(K.observedC(scope, trace, started + "\n" + terminal))
      observation.launcherPid shouldBe 42196L
      observation.exitCode shouldBe 128
      observation.scope shouldBe scope
      K.observedC(scope, trace, started).isSuccess shouldBe false
      K.observedC(scope, trace, started + "\n" + terminal.replace("exited(exitCode=128)", "termination-unconfirmed")).isSuccess shouldBe false
      K.observedC(scope, trace, started + "\n" + terminal + "\n" + terminal).isSuccess shouldBe false
      K.observedC(scope.copy(session = "different"), trace, started + "\n" + terminal).isSuccess shouldBe false
    }

    "retain review inputs for the exact push-refresh candidate and unchanged programs" in {
      val fixture = RepositorySyncReviewInputContinuationFixture
      val target = fixture.target
      val namespace = "push-continuation-49"
      def _reference_(stage: String): String = target.sessionId + ":native-" + namespace + "-" + stage
      val selected = target.copy(namespace = namespace, candidate = target.candidate.copy(
        pending = target.candidate.pending.copy(reference =
          target.candidate.pending.reference.copy(identity = _reference_("pending-merge")))),
        validated = target.validated.copy(reference = target.validated.reference.copy(identity = _reference_("merge-validated"))))
      RepositorySyncReviewInputContinuation.validTarget(selected) shouldBe true
      RepositorySyncReviewInputContinuation.validTarget(selected.copy(namespace = "push-continuation-50")) shouldBe false
      val old = target.validationPolicy
      val impact = old.impact.get
      val recorded = old.copy(impact = Some(impact.copy(coverage = impact.coverage.updated(1,
        impact.coverage(1).copy(inputPaths = impact.coverage(1).inputPaths :+ "docs/packaged.md")))))
      val compare = RepositorySyncPushContinuation.reviewInputPolicyMatches
      compare(old, recorded) shouldBe true
      compare(old, recorded.copy(checks = recorded.checks.dropRight(1))) shouldBe false
      compare(recorded, old) shouldBe false
    }
  }
}
