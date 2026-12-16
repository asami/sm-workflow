/**
 * @since   Dec. 10, 2026
 * @version Dec. 16, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatest.GivenWhenThen
import io.circe.Json

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class ClaudeCodeSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "The Claude Code response boundary" should {
    "use the shared structured observation for workflow and diagnostic evidence" in {
      Given("a schema-checked Claude Code reply from Textus AI")
      val observation = io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(
        """{"disposition":"completed","reason":"completed","program":"textus-ai-claude-no-tools","provider":"claude-code","elapsedMillis":12,"exitCode":0,"output":{"reply":"pong"},"model":"claude-fixture","inputTokens":4}""").toOption.get
      val execution = ClaudeCode.Execution.Shared(observation)

      When("the workflow projects the admitted producer result")
      val diagnostic = ClaudeCode.diagnosticResult(execution, None, true).hcursor
      val workflow = ClaudeCode.repairObservationC("textus-ai-claude-no-tools", execution).toOption.get

      Then("both retain the actual result and the workflow binds it to the selected program")
      diagnostic.get[String]("disposition").toOption shouldBe Some("completed")
      diagnostic.get[String]("model").toOption shouldBe Some("claude-fixture")
      diagnostic.get[Long]("inputTokens").toOption shouldBe Some(4L)
      workflow.program shouldBe Some("textus-ai-claude-no-tools")
      workflow.exitCode shouldBe Some(0)
      workflow.result.flatMap(_.hcursor.get[String]("reply").toOption) shouldBe Some("pong")
      ClaudeCode.wasLaunched(execution) shouldBe true
      ClaudeCode.repairObservationC("other-program", execution).isSuccess shouldBe false
    }

    "construct only the bounded no-tools capability request" in {
      val request = ClaudeCode.requestC("Review this candidate", Json.obj("type" -> Json.fromString("object"))).toOption.get
      request.capability.value shouldBe ClaudeCode.capability
      request.arguments shouldBe empty
      request.workingDirectory shouldBe empty
      request.inputFiles shouldBe empty
      request.resourceTrees shouldBe empty
      request.outputs shouldBe empty
      ClaudeCode.requestC("", Json.obj()).isSuccess shouldBe false
      ClaudeCode.requestC("x" * 524289, Json.obj()).isSuccess shouldBe false
      ClaudeCode.requestC("prompt", Json.Null).isSuccess shouldBe false
    }
    "validate pinned diagnostic responses and require an actual pong" in {
      import org.goldenport.cncf.processexecution.*
      import org.goldenport.record.Record
      val schema = Record.dataAuto("type" -> "object")
      val shape = WorkflowAiOutputSchema._read_c(schema, diagnostic = true).toOption.get
      def execution(text: String, code: Int = 0): ClaudeCode.Execution = {
        val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        val stdout = ProcessExecutionCapture(bytes, bytes.size.toLong, false)
        val empty = ProcessExecutionCapture(Vector.empty, 0L, false)
        ClaudeCode.Execution.Observed(ProcessExecutionResult(ProcessExecutionTermination.Exited(code), stdout, empty, Vector.empty, 42L, "claude-code"))
      }
      val valid = execution("""{"type":"result","subtype":"success","is_error":false,"structured_output":{"reply":"pong"}}""")
      ClaudeCode.diagnosticResult(valid, None, true).hcursor.get[String]("disposition").toOption shouldBe Some("completed")
      ClaudeCode.diagnosticResult(valid, Some(shape), false).hcursor.get[String]("disposition").toOption shouldBe Some("completed")
      val bounded = Record.dataAuto("type" -> "object", "properties" -> Record.dataAuto(
        "n" -> Record.dataAuto("type" -> "integer", "minimum" -> 1)),
        "required" -> Vector("n"), "additionalProperties" -> false)
      val boundedShape = WorkflowAiOutputSchema._read_c(bounded, diagnostic = true).toOption.get
      ClaudeCode.diagnosticResult(valid, Some(boundedShape), false).hcursor.get[String]("reason").toOption shouldBe Some("schema-mismatch")
      val authentication = execution("""{"type":"result","subtype":"error_authentication","is_error":true}""")
      ClaudeCode.diagnosticResult(authentication, None, true).hcursor.get[String]("reason").toOption shouldBe Some("authentication")
      val refused = Vector("error_authentication" -> "authentication", "error_rate_limit" -> "usage-limit")
      refused.foreach { (subtype, reason) =>
        val response = execution(s"""{"type":"result","subtype":"$subtype","is_error":true}""", 1)
        val observed = ClaudeCode.repairObservationC("claude-code", response).toOption.get
        observed.status shouldBe "refused"
        observed.reason shouldBe reason
        observed.exitCode shouldBe Some(1)
      }
      val withModel = execution("""{"type":"result","subtype":"success","is_error":false,"modelUsage":{"claude-sonnet":{"inputTokens":4}},"usage":{"input_tokens":4,"output_tokens":2,"cache_read_input_tokens":17},"structured_output":{"reply":"pong"}}""")
      val observedModel = ClaudeCode.diagnosticResult(withModel, None, true).hcursor
      observedModel.get[String]("model").toOption shouldBe Some("claude-sonnet")
      observedModel.get[Long]("inputTokens").toOption shouldBe Some(4L)
      observedModel.get[Long]("outputTokens").toOption shouldBe Some(2L)
      observedModel.get[Long]("cacheReadInputTokens").toOption shouldBe Some(17L)
      observedModel.downField("cacheCreationInputTokens").focus shouldBe Some(Json.Null)
      observedModel.downField("totalTokens").focus shouldBe Some(Json.Null)
      val mixedModel = execution("""{"type":"result","subtype":"success","is_error":false,"modelUsage":{"model-a":{},"model-b":{}},"structured_output":{"reply":"pong"}}""")
      ClaudeCode.diagnosticResult(mixedModel, None, true).hcursor.downField("model").focus shouldBe Some(Json.Null)
      val wrong = execution("""{"type":"result","subtype":"success","is_error":false,"structured_output":{"reply":"hello"}}""")
      ClaudeCode.diagnosticResult(wrong, None, true).hcursor.get[String]("reason").toOption shouldBe Some("unexpected-ping-response")
      val required = WorkflowAiOutputSchema.Shape.ObjectValue(Vector(
        WorkflowAiOutputSchema.Field(WorkflowAiOutputSchema.FieldName("n"),
          WorkflowAiOutputSchema.Shape.Numeric(true, Some(BigDecimal(1)), None), true)), false)
      ClaudeCode.diagnosticMatches(Json.obj("n" -> Json.fromInt(2)), required) shouldBe true
      ClaudeCode.diagnosticMatches(Json.obj("n" -> Json.fromInt(0)), required) shouldBe false
      ClaudeCode.diagnosticMatches(Json.obj("extra" -> Json.True), required) shouldBe false
    }
    "preserve a structured response for subsequent native admission" in {
      val text = """{"type":"result","subtype":"success","is_error":false,"structured_output":{"outcome":"accept"}}"""
      ClaudeCode.classify(Some(0), true, text) match {
        case ClaudeCode.Result.Completed(record) => record.hcursor.get[String]("outcome").toOption shouldBe Some("accept")
        case other => fail(s"unexpected result: $other")
      }
    }
    "separate incomplete execution from terminal refusal and invalid output" in {
      ClaudeCode.classify(None, false, "") shouldBe a[ClaudeCode.Result.Uncertain]
      ClaudeCode.classify(Some(0), false,
        """{"type":"result","subtype":"success","is_error":false,"structured_output":{"outcome":"accept"}}""") shouldBe a[ClaudeCode.Result.Uncertain]
      ClaudeCode.classify(Some(1), true, "") shouldBe a[ClaudeCode.Result.Refused]
      ClaudeCode.classify(Some(0), true, """{"type":"result","subtype":"error_max_turns","is_error":true}""") shouldBe a[ClaudeCode.Result.Refused]
      ClaudeCode.classify(Some(0), true, """{"type":"result","subtype":"success","is_error":true,"structured_output":{"outcome":"accept"}}""") shouldBe a[ClaudeCode.Result.Refused]
      ClaudeCode.classify(Some(0), true, """{"type":"result","type":"result"}""") shouldBe a[ClaudeCode.Result.Refused]
      ClaudeCode.classify(Some(0), true, """{"type":"result","subtype":"success","is_error":false,"structured_output":null}""") shouldBe a[ClaudeCode.Result.Refused]
      import org.goldenport.cncf.processexecution.*
      val empty = ProcessExecutionCapture(Vector.empty, 0L, false)
      val timed = ProcessExecutionResult(ProcessExecutionTermination.TimedOut, empty, empty, Vector.empty, 30000L, "claude-code")
      ClaudeCode.observe(ClaudeCode.Execution.Observed(timed)) shouldBe a[ClaudeCode.Result.Refused]
      ClaudeCode.observe(ClaudeCode.Execution.Observed(timed.copy(termination = ProcessExecutionTermination.TerminationUnconfirmed))) shouldBe a[ClaudeCode.Result.Uncertain]
      ClaudeCode.observe(ClaudeCode.Execution.Observed(timed.copy(stdout = empty.copy(truncated = true)))) shouldBe a[ClaudeCode.Result.Uncertain]
    }
    "retain process-derived repair facts without treating a proposal as acceptance" in {
      import org.goldenport.cncf.processexecution.*
      val text = """{"type":"result","subtype":"success","is_error":false,"structured_output":{"outcome":"completed"}}"""
      val bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      val stdout = ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      val empty = ProcessExecutionCapture(Vector.empty, 0L, false)
      val completed = ProcessExecutionResult(ProcessExecutionTermination.Exited(0), stdout, empty, Vector.empty, 42L, "claude-code")
      val value = ClaudeCode.repairObservationC("claude-code", ClaudeCode.Execution.Observed(completed)).toOption.get
      value.status shouldBe "completed"
      value.reason shouldBe "structured-proposal"
      value.program shouldBe Some("claude-code")
      value.result.flatMap(_.hcursor.get[String]("outcome").toOption) shouldBe Some("completed")
      ClaudeCode.repairObservationC("other", ClaudeCode.Execution.Observed(completed)).isSuccess shouldBe false
      val timed = completed.copy(termination = ProcessExecutionTermination.TimedOut, stdout = empty)
      ClaudeCode.repairObservationC("claude-code", ClaudeCode.Execution.Observed(timed)).toOption.get.status shouldBe "timed-out"
      val unknown = completed.copy(termination = ProcessExecutionTermination.TerminationUnconfirmed)
      ClaudeCode.repairObservationC("claude-code", ClaudeCode.Execution.Observed(unknown)).toOption.get.status shouldBe "uncertain"
    }
    "use the native review validation without claiming execution provenance" in {
      val record = Json.obj("outcome" -> Json.fromString("accept"),
        "summary" -> Json.fromString("The candidate meets the supplied review scope."), "findings" -> Json.arr())
      GoalPhaseNativeReviewAttempt.claudeReviewResult(record, "attempt-1", "work-1", Vector.empty).isRight shouldBe true
      GoalPhaseNativeReviewAttempt.claudeReviewResult(record, "attempt-1", "work-1", Vector("required-1")).isLeft shouldBe true
      val wrong = record.mapObject(_.add("outcome", Json.fromString("accepted")))
      GoalPhaseNativeReviewAttempt.claudeReviewResult(wrong, "attempt-1", "work-1", Vector.empty).isLeft shouldBe true
    }
  }

  "A Claude review claim" should {
    "bind its prior outcome and input to a single immutable claim and terminal record" in {
      import org.goldenport.cncf.workflow.ContextReference
      val binding = GoalPhaseNativeReviewAttempt.Binding("session", 10, "ReviewStep", Some("step"),
        ContextReference("plan", "2"), "phase", "repo", 1,
        GoalPhaseOrderedProgression.Snapshot("head", "tree"), "checks",
        "session:native-review-api:10", "session:ordered-review:12", 13, Some("origin"), None)
      val prior = GoalPhaseNativeReviewAttempt.Attempt(binding,
        Some(GoalPhaseNativeReviewAttempt.skipped("known-exhausted")))
      val legacy = GoalPhaseNativeReviewAttempt.codec.encode(prior)
      legacy.hcursor.downField("payload").downField("binding").downField("claudeProgram").focus shouldBe None
      GoalPhaseNativeReviewAttempt.codec.decode(legacy) shouldBe Right(prior)
      val selected = prior.copy(binding = binding.copy(claudeProgram = Some("claude-code")))
      GoalPhaseNativeReviewAttempt.codec.decode(GoalPhaseNativeReviewAttempt.codec.encode(selected)) shouldBe Right(selected)
      val reference = WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema, "sm-workflow",
        "GoalPhaseWorkflow", "1", binding.session, binding.continuation, binding.revision.toString,
        GoalPhaseNativeRun.completionOperation.operation, GoalPhaseNativeWork.inputCodec.typeIdentity)
      val resource = WorkflowRetainedWork.resource(reference)
      val store = ClaudeCode.ReviewStore
      val scope = store.scopeC(resource, selected, "review", Json.obj("type" -> Json.fromString("object")),
        Vector.empty, "claude-code").toOption.get
      val claim = store.claimRecord(scope, "nonce-1")
      store.reconcileC(scope, None, None).toOption shouldBe Some(store.State.Absent)
      store.reconcileC(scope, Some(claim), None).toOption shouldBe Some(store.State.Claimed("nonce-1"))
      val terminal = store.Terminal("refused", "process-failed", None, Some("claude-code"), Some(20L), Some(1))
      val result = store.terminalRecord(scope, "nonce-1", terminal)
      store.reconcileC(scope, Some(claim), Some(result)).toOption shouldBe Some(store.State.Finished("nonce-1", terminal))
      val timed = store.Terminal("timed-out", "timed-out", None, Some("claude-code"), Some(30000L), None)
      store.reconcileC(scope, Some(claim), Some(store.terminalRecord(scope, "nonce-1", timed))).toOption shouldBe
        Some(store.State.Finished("nonce-1", timed))
      store.reconcileC(scope, None, Some(result)).isSuccess shouldBe false
      store.reconcileC(scope, Some(claim), Some(store.terminalRecord(scope, "nonce-2", terminal))).isSuccess shouldBe false
      store.reconcileC(scope.copy(promptDigest = "a" * 64), Some(claim), Some(result)).isSuccess shouldBe false
      store.reconcileC(scope, Some(claim), Some(store.terminalRecord(scope, "nonce-1",
        terminal.copy(status = "passed")))).isSuccess shouldBe false
      store.scopeC(WorkflowRetainedWork.resource(reference.copy(identity = "different")), selected,
        "review", Json.obj(), Vector.empty, "claude-code").isSuccess shouldBe false
      store.eligible(prior.copy(outcome = Some(GoalPhaseNativeReviewAttempt.Outcome("uncertain", "provider-result-unconfirmed")))) shouldBe false
      store.eligible(prior.copy(outcome = Some(GoalPhaseNativeReviewAttempt.Outcome("configuration-error", "provider-preflight-configuration-error")))) shouldBe false
    }
  }
}
