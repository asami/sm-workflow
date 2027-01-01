package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.spi.ai.runner.{AiChatRequest, AiChatResponse, AiGenerateRequest, AiGenerateResponse,
  AiRecordRequest, AiRecordResponse, AiRunner}
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeReviewAttempt as A

/**
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  *  version Dec.  5, 2026
  * @version Dec. 15, 2026
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseNativeReviewAttemptSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "A retained native review attempt" should {
    "recognize each returned rejection only with the exact complete provider receipt" in {
      Given("a historic rejection with a retained provider route and no admitted result or original Record")
      val model = "gpt-6-astra"
      val execution = Json.obj("ai.execution.provider" -> "openai".asJson,
        "ai.execution.model" -> model.asJson, "ai.usage.reservation_basis" -> "verified-daily-reservation".asJson)
      val entry = Json.obj("route" -> "openai-daily".asJson, "attempt_id" -> "daily-completed".asJson,
        "disposition" -> "completed".asJson, "receipt" -> execution)
      val routes = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson,
        "request_id" -> _binding.attempt.asJson, "work_identity" -> _binding.continuation.asJson,
        "active_attempt_id" -> "daily-completed".asJson, "attempts" -> Vector(entry).asJson)
      val facts = execution.mapObject(_.add("ai.task.contract", "textus-ai.generic-dispatch.v1".asJson)
        .add("ai.task.id", _binding.attempt.asJson).add("ai.task.disposition", "api-completed".asJson)
        .add("review.result.rejection-stage", "canonical-result".asJson).add("ai.task.route_attempts", routes.noSpaces.asJson))
      val receipt = A.Receipt(Some("openai"), Some(model), facts)
      val outcome = A.Outcome("uncertain", "typed-result-not-admitted", Some(receipt))
      val attempt = A.Attempt(_binding, Some(outcome))
      def _with_fact_(key: String, value: String): A.Attempt = {
        val changed = receipt.copy(facts = facts.mapObject(_.add(key, value.asJson)))
        attempt.copy(outcome = Some(outcome.copy(receipt = Some(changed))))
      }

      When("the public reissue boundary checks the retained provider facts")
      Then("the retained stage is actionable only for a concluded matching response")
      A.returnedResultRejection(attempt) shouldBe true
      A.returnedResultRejection(attempt.copy(outcome = None)) shouldBe false
      A.returnedResultRejection(attempt.copy(binding = _binding.copy(continuation = "other-review"))) shouldBe false
      A.returnedResultRejection(attempt.copy(binding = _binding.copy(origin = None))) shouldBe false
      Vector("public-result", "typed-conversion", "canonical-result").foreach { stage =>
        val historical = _with_fact_("review.result.rejection-stage", stage)
        val decoded = A.codec.decode(A.codec.encode(historical)).toOption.get
        A.returnedResultRejection(decoded) shouldBe true
        A.summary(decoded) should include ("returned an unusable review")
      }
      A.returnedResultRejection(_with_fact_("review.result.rejection-stage", "unknown-stage")) shouldBe false
      A.returnedResultRejection(_with_fact_("ai.task.disposition", "api-uncertain")) shouldBe false
      val unfinished = entry.mapObject(_.add("disposition", "uncertain".asJson))
      val unresolved = routes.mapObject(_.add("attempts", Vector(unfinished).asJson))
      A.returnedResultRejection(_with_fact_("ai.task.route_attempts", unresolved.noSpaces)) shouldBe false

      val receiptHistory = A.Retained(null, attempt)
      val successor = _binding.copy(sourceRevision = 20, attempt = "session:native-review-api:20",
        continuation = "session:ordered-review:22", revision = 23)
      A.reissueSuccessorMatches(receiptHistory, successor) shouldBe true
      A.reissueSuccessorMatches(receiptHistory, successor.copy(origin = Some("foreign-origin"))) shouldBe false
      A.reissueSuccessorMatches(receiptHistory, successor.copy(checksReceipt = "other-checks")) shouldBe false
      A.reissueSuccessorMatches(receiptHistory, successor.copy(candidate = _binding.candidate.copy(tree = "other-tree"))) shouldBe false

      When("the ordinary continuation checks the producer's verified daily receipt and the retained follow-up slot")
      val bound = _binding.copy(followupSlotsVersion = Some(2), verifiedFreePolicy = Some(true))
      val daily = outcome.copy(receipt = Some(receipt.copy(facts = facts.mapObject(
        _.add("ai.task.routing_policy", "verified-free-v1".asJson)))))
      val request = A.followupRequestId(bound)
      def _retained_(result: A.Outcome): A.Retained = {
        val closed = A.FollowupCheckpoint(bound, result, request, "result", Some(A.skippedFollowup(result)))
        A.Retained(null, A.Attempt(bound, Some(result)), Some(A.RetainedFollowup(null, closed)))
      }
      val retained = _retained_(daily)
      Then("a completed active daily route qualifies and an unresolved or unverified result does not")
      A.automaticReturnedDailyReissue(retained) shouldBe true
      A.automaticReturnedDailyReissue(retained.copy(value = retained.value.copy(outcome = None))) shouldBe false
      A.automaticReturnedDailyReissue(_retained_(outcome)) shouldBe false
      val wrongbasis = daily.copy(receipt = daily.receipt.map(value => value.copy(facts =
        value.facts.mapObject(_.add("ai.usage.reservation_basis", "provider-prepaid-balance".asJson)))))
      A.automaticReturnedDailyReissue(_retained_(wrongbasis)) shouldBe false
      A.automaticReturnedDailyReissue(retained.copy(followup = None)) shouldBe false
      val first = daily.copy(status = "context-request", reason = "review-evidence-requested")
      val secondroutes = routes.mapObject(_.add("request_id", request.asJson))
      val second = daily.copy(receipt = daily.receipt.map(value => value.copy(facts = value.facts.mapObject(
        _.add("ai.task.id", request.asJson).add("ai.task.route_attempts", secondroutes.noSpaces.asJson)))))
      def _after_followup_(result: A.Outcome): A.Retained =
        A.Retained(null, A.Attempt(bound, Some(result)), Some(A.RetainedFollowup(null,
          A.FollowupCheckpoint(bound, first, request, "result", Some(result)))))
      A.automaticReturnedDailyReissue(_after_followup_(second)) shouldBe true
      A.automaticReturnedDailyReissue(_after_followup_(daily)) shouldBe false
      And("work with the prepaid route gets the same correction after an answer of the daily allowance or of the credit")
      def _with_prepaid_(result: A.Outcome): A.Retained = {
        val value = _retained_(result)
        value.copy(value = value.value.copy(binding = bound.copy(verifiedFreePolicy = None, prepaidRouting = Some(true))))
      }
      A.automaticReturnedDailyReissue(_with_prepaid_(outcome)) shouldBe true
      val credit = outcome.copy(receipt = outcome.receipt.map(value => value.copy(facts = io.circe.parser.parse(
        value.facts.noSpaces.replace("openai-daily", "openai-prepaid-credit").replace("verified-daily-reservation", "provider-prepaid-balance"))
        .fold(error => fail(error.message), identity))))
      A.automaticReturnedDailyReissue(_with_prepaid_(credit)) shouldBe true
      A.automaticReturnedDailyReissue(_retained_(credit)) shouldBe false

      When("the prior runtime saved a reissue after an active completion and a separate unresolved route")
      val earlier = Json.obj("route" -> "local-ollama".asJson, "attempt_id" -> "local-uncertain".asJson,
        "disposition" -> "uncertain".asJson)
      val priorRoutes = routes.mapObject(_.add("attempts", Vector(earlier, entry).asJson))
      val historical = _with_fact_("ai.task.route_attempts", priorRoutes.noSpaces)
      val oldBinding = historical.binding.copy(followupSlotsVersion = Some(2))
      val oldOutcome = historical.outcome.get
      val followup = A.FollowupCheckpoint(oldBinding, oldOutcome, A.followupRequestId(oldBinding),
        "result", Some(A.skippedFollowup(oldOutcome)))
      val saved = A.Retained(null, historical.copy(binding = oldBinding), Some(A.RetainedFollowup(null, followup)))
      Then("only an already recorded successor proceeds from the historical reissue")
      A.reissuable(saved) shouldBe false
      A.retainedReissuable(saved) shouldBe true
      A.canResumeRetainedReissue(saved, None) shouldBe false
      A.canResumeRetainedReissue(saved, Some(A.intentCause)) shouldBe true
      A.canResumeRetainedReissue(saved, Some(A.resultCause)) shouldBe false
      A.retainedReissuable(saved.copy(followup = None)) shouldBe false
      A.retainedReissuable(saved.copy(value = saved.value.copy(binding = oldBinding.copy(origin = None)))) shouldBe false
      A.reissueSuccessorMatches(saved, successor) shouldBe true
      A.reissueSuccessorMatches(saved, successor.copy(checksReceipt = "foreign-checks")) shouldBe false
    }

    "admit the OpenAI HTTP identity only from the exact active included route receipt" in {
      Given("OpenAI supplied request metadata but no legacy response identifier")
      val key = "ai.provider.http.request-id"
      val request = "req_native_review"
      val execution = Json.obj("ai.execution.provider" -> "openai".asJson,
        "ai.execution.model" -> "gpt-6-astra".asJson, "ai.usage.reservation_basis" -> "verified-daily-reservation".asJson,
        key -> request.asJson)
      val routes = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson,
        "request_id" -> _binding.attempt.asJson, "work_identity" -> _binding.continuation.asJson,
        "active_attempt_id" -> "daily-completed".asJson, "attempts" -> Vector(Json.obj(
          "route" -> "openai-daily".asJson, "attempt_id" -> "daily-completed".asJson,
          "disposition" -> "completed".asJson, "receipt" -> execution)).asJson)
      val receipt = A.Receipt(Some("openai"), Some("gpt-6-astra"), execution.mapObject(_.add(
        "ai.task.contract", "textus-ai.generic-dispatch.v1".asJson).add("ai.task.id", _binding.attempt.asJson)
        .add("ai.task.route_attempts", routes.noSpaces.asJson)))

      When("admission reuses the returned route receipt")
      Then("the genuine HTTP identity is used and crossed identities are refused")
      receipt.responseIdentity shouldBe None
      A.reviewExecutor(_binding, receipt) shouldBe Some(("openai:" + request, "native-openai-included-review"))
      A.reviewExecutor(_binding, receipt.copy(facts = receipt.facts.mapObject(_.add(key, "req_foreign".asJson)))) shouldBe None
      A.reviewExecutor(_binding.copy(attempt = "different-attempt"), receipt) shouldBe None
      A.reviewExecutor(_binding, receipt.copy(facts = receipt.facts.mapObject(_.remove(key)))) shouldBe None
    }

    "attribute a completed Ollama result to its retained active route without an HTTP response id" in {
      Given("the original provider route receipt bound to this exact review")
      val routeId = "retained-ollama-execution"
      val execution = Json.obj("ai.execution.provider" -> "ollama".asJson, "ai.execution.model" -> "gpt-oss:20b".asJson)
      val routes = Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson,
        "request_id" -> _binding.attempt.asJson, "work_identity" -> _binding.continuation.asJson,
        "active_attempt_id" -> routeId.asJson, "attempts" -> Vector(Json.obj(
          "route" -> "local-ollama".asJson, "attempt_id" -> routeId.asJson,
          "disposition" -> "completed".asJson, "receipt" -> execution)).asJson)
      val receipt = A.Receipt(Some("ollama"), Some("gpt-oss:20b"), execution.mapObject(_.add(
        "ai.task.contract", "textus-ai.generic-dispatch.v1".asJson).add("ai.task.id", _binding.attempt.asJson)
        .add("ai.task.route_attempts", routes.noSpaces.asJson)))

      When("the same receipt is read for the original review and for a different WorkOrder")
      Then("only the exact completed attempt supplies an Ollama execution identity")
      receipt.responseIdentity shouldBe None
      A.reviewExecutor(_binding, receipt) shouldBe Some(("ollama:" + routeId, "native-ollama-included-review"))
      A.reviewExecutor(_binding.copy(continuation = "different-review"), receipt) shouldBe None
      val wrong = routes.mapObject(_.add("active_attempt_id", "unknown-attempt".asJson))
      A.reviewExecutor(_binding, receipt.copy(facts = receipt.facts.mapObject(_.add("ai.task.route_attempts",
        wrong.noSpaces.asJson)))) shouldBe None
    }

    "retain a preparation configuration failure without exposing provider messages" in {
      Given("an ordered producer configuration cause with preparation and adapter stages")
      val property = "textus.ai.bounded-task.openai-daily-local-policy"
      val secret = "private-sentinel"
      val failure = Consequence.configurationInvalid(s"Invalid $property: $secret").conclusion ++
        Consequence.operationIllegal("ai.task.generic.preparation", "preparation detail: " + secret).conclusion ++
        Consequence.operationIllegal("ai.dispatch.adapter", "generic dispatch failed").conclusion

      When("the result is encoded, decoded and used at the same review frontier")
      val outcome = A.dispatchFailure(failure)
      val stored = A.codec.encode(A.Attempt(_binding, Some(outcome)))
      val retained = A.codec.decode(stored).toOption.get
      val stopped = A.configurationStopC(_binding, retained.outcome) match {
        case Consequence.Failure(conclusion) => conclusion
        case _ => fail("Expected a typed provider configuration stop")
      }

      Then("the cause order and safe property survive and a genuine unclassified failure stays uncertain")
      retained.outcome.map(_.status) shouldBe Some("configuration-error")
      val facts = outcome.receipt.get.facts.hcursor
      facts.get[String]("property").toOption shouldBe Some(property)
      facts.get[String]("dispatchEffect").toOption shouldBe Some("unconfirmed")
      facts.get[Vector[Json]]("causes").toOption.get.flatMap(_.hcursor.get[String]("code").toOption) shouldBe
        Vector("unclassified", "ai.task.generic.preparation", "ai.dispatch.adapter")
      stored.noSpaces should not include (secret)
      stopped.observation.taxonomy.category shouldBe org.goldenport.observation.Taxonomy.Category.Configuration
      stopped.causes.take(3).map(_.observation.taxonomy) shouldBe failure.causes.map(_.observation.taxonomy)
      stopped.display should include (property)
      stopped.display should not include (secret)
      A.route(retained) shouldBe A.Route.Wait
      val unconfirmed = A.dispatchFailure(Consequence.configurationInvalid(secret).conclusion ++
        Consequence.operationIllegal("ai.dispatch.adapter", "generic dispatch failed").conclusion)
      unconfirmed.status shouldBe "uncertain"
      A.configurationStopC(_binding, Some(unconfirmed)).isSuccess shouldBe true

      val base = Consequence.configurationInvalid(s"Invalid $property: $secret").conclusion ++
        Consequence.operationIllegal("ai.task.generic.preparation", "Preparation failed").conclusion
      val noSend = Consequence.operationIllegal(WorkflowAiDispatch.preparationNoSendCode,
        "No route dispatched this request").conclusion
      val adapter = Consequence.operationIllegal("ai.dispatch.adapter", "Generic dispatch failed").conclusion
      val certified = A.dispatchFailure(base ++ noSend ++ adapter)
      certified.status shouldBe "not-dispatched"
      certified.reason shouldBe "provider-preparation-not-dispatched"
      val certifiedFacts = certified.receipt.get.facts
      certifiedFacts.hcursor.get[Vector[Json]]("conclusionCauses").toOption.get
        .flatMap(_.hcursor.get[String]("code").toOption) shouldBe
        Vector("unclassified", "ai.task.generic.preparation", WorkflowAiDispatch.preparationNoSendCode, "ai.dispatch.adapter")
      certifiedFacts.noSpaces should not include (secret)
      A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(certified)))).toOption.get.outcome shouldBe Some(certified)
      A.dispatchFailure(base ++ noSend ++ noSend ++ adapter).status shouldBe "uncertain"
      A.dispatchFailure(noSend ++ base ++ adapter).status shouldBe "uncertain"
    }

    "retain corrected and recurring findings with the complete immutable candidate delta" in {
      val priorCandidate = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
      val currentCandidate = GoalPhaseOrderedProgression.Snapshot("a" * 40, "c" * 40)
      val dispositions = GoalPhaseFixIssues.Report(Vector(
        GoalPhaseFixIssues.Disposition("issue-1", "RESOLVED", "Corrected after review", None),
        GoalPhaseFixIssues.Disposition("issue-2", "RECURRING", "Still observed", Some(1))))
      val result = GoalPhaseNativeWork.Result("repair", "Independent review", Vector("Recurring issue"),
        issueReport = Some(dispositions))
      val prior = GoalPhaseNativeReview.Prior("ReviewStep", Some("step"), 1, priorCandidate,
        "prior-checks", "prior-result", "1", result)
      val evidence = GoalPhaseNativeReview.InterveningEvidence(priorCandidate, currentCandidate,
        "prior-result", "prior-checks", "retained-checks", Some(Vector(
          GoalPhaseNativeReview.ChangedBlob("first.scala", "100644", "100644", Some("d" * 40), Some("e" * 40), "M"),
          GoalPhaseNativeReview.ChangedBlob("outside-first.scala", "100644", "100644", Some("f" * 40), Some("1" * 40), "M"))), None)
      val context = GoalPhaseNativeReview.Context(Vector("first.scala", "outside-first.scala"),
        "complete candidate diff", Vector.empty, priorReviews = Vector(prior), intervening = Some(evidence))
      val binding = _binding.copy(candidate = currentCandidate, intervening = Some(evidence))

      val restored = context.asJson.as[GoalPhaseNativeReview.Context].toOption.getOrElse(fail("context must round trip"))
      restored.priorReviews.head.result.issueReport shouldBe Some(dispositions)
      restored.intervening.flatMap(_.changes).toVector.flatten.map(_.path) shouldBe Vector("first.scala", "outside-first.scala")
      val saved = A.codec.encode(A.Attempt(binding, Some(A.skipped("complete-review-package-unavailable"))))
      val retained = A.codec.decode(saved).toOption.getOrElse(fail("binding must round trip"))
      retained.binding.intervening shouldBe Some(evidence)
      A.route(retained) shouldBe A.Route.Codex
      A.codec.decode(A.codec.encode(A.Attempt(binding.copy(candidate = priorCandidate), None))).isLeft shouldBe true
      val unavailable = evidence.copy(changes = None, unavailableReason = Some("immutable tree changes unavailable"))
      val fallback = A.codec.decode(A.codec.encode(A.Attempt(binding.copy(intervening = Some(unavailable)),
        Some(A.skipped("complete-review-package-unavailable"))))).toOption.getOrElse(fail("gap must round trip"))
      fallback.binding.intervening.flatMap(_.unavailableReason) shouldBe unavailable.unavailableReason
      A.route(fallback) shouldBe A.Route.Codex
    }

    "keep a saved intent or an uncertain result away from both dispatch routes" in {
      Given("the exact attempt was already recorded before contacting the provider")
      val intent = A.Attempt(_binding, None)

      When("the runtime rereads the intent or receives an unconfirmed transport outcome")
      val uncertain = A.observation(_binding, _resource, Consequence.stateConflict("transport uncertain"))
      val crossed = A.observation(_binding, _resource, Consequence.success(
        _reply("DECLINED").copy(attemptIdentity = "another-attempt")))

      Then("a repeat read cannot select the provider again or assign Codex")
      Vector(intent, intent.copy(outcome = Some(uncertain)), intent.copy(outcome = Some(crossed))).foreach { attempt =>
        val retained = A.codec.decode(A.codec.encode(attempt)).toOption.getOrElse(fail("Expected retained attempt"))
        A.route(retained) shouldBe A.Route.Wait
      }
    }

    "retain an unbound caller recommendation without selecting it" in {
      Given("an included review with a captured independent Codex fallback")
      val policy = GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, "ordinary",
        GoalPhaseDispatchPolicy.chain("ordinary"), "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges)
      val standard = WorkflowAiDispatch.standardDecision(policy).get
      val fallback = standard.copy(codexLaunch = Some(WorkflowCodexLaunch.resolve(
        Some(standard.model), Some(standard.effort), None, None)))
      val selection = GoalPhaseOperatingProfiles.resolveC(None, None).toOption.get
      val profile = GoalPhaseOperatingProfiles.Capture(selection, None, None, None, None, None,
        dispatch = Some(policy), dispatchDecision = WorkflowAiDispatch.includedReviewDecision(policy, true, true, true),
        fallbackDecision = Some(fallback))
      val binding = _binding.copy(profile = Some(profile))

      When("a bound generic response reports either the issued model or a different caller model")
      given ExecutionContext = ExecutionContext.create()
      val reason = "bounded API binding is unavailable"
      val scope = WorkflowAiDispatch.Scope(binding.attempt, WorkflowAiThinkingPolicy.WorkKind.ReviewStep, "Independent review",
        Some(binding.candidate.tree), Vector.empty, Vector(binding.checksReceipt), "GoalPhaseWorkResult")
      val work = WorkflowAiDispatch.GenericWork(scope, binding.continuation, Record.dataAuto("type" -> "object"),
        fallback.codexRoute, "standard-work", 1000L, 0L, 1024, 4096)
      val intent = WorkflowAiDispatch._retained_work_c(work,
        Some(WorkflowAiThinkingPolicy.ThinkingModel.IndependentTechnicalReview)).toOption.get
      val observations = Vector(fallback.model, "gpt-6.1-sol").map { model =>
        val facts = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> binding.attempt,
          "ai.task.disposition" -> "caller-execution", "ai.task.reason" -> reason,
          "ai.task.thinking_model" -> "independent-technical-review", "ai.task.caller_model" -> model,
          "ai.task.caller_effort" -> fallback.effort)
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            fail("unexpected generate")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            fail("unexpected chat")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] =
            Consequence.success(AiRecordResponse(Record.empty, None, facts))
        }
        val response = WorkflowAiDispatch.dispatchC(runner, intent, () =>
          fail("a caller recommendation needs no provider payload")).toOption.get
        val attempt = A.Attempt(binding, Some(A.genericObservation(binding, response, requireAcceptance = false)))
        A.codec.decode(A.codec.encode(attempt)).fold(error => fail(error), identity)
      }

      Then("the matching assignment proceeds and the unbound observation is retained without authorizing review")
      observations.map(A.route) shouldBe Vector(A.Route.Codex, A.Route.Wait)
      observations(1).outcome.map(_.reason) shouldBe Some("provider-result-unbound")
      observations(1).outcome.flatMap(_.receipt).flatMap(_.facts.hcursor.get[String]("ai.task.caller_model").toOption) shouldBe
        Some("gpt-6.1-sol")
    }

    "route only confirmed pre-dispatch exits and terminal provider failures to Codex" in {
      Given("a review request prepared for its own provider attempt")
      val reasons = Map("DECLINED" -> "included-allowance-declined", "UNAVAILABLE" -> "bounded-runner-unavailable",
        "BLOCKED" -> "provider-budget-blocked", "FAILED" -> "provider-terminal-failure")

      When("the provider returns a finite outcome and the runtime rereads it")
      val outcomes = reasons.toVector.map { case (status, expected) =>
        val result = A.observation(_binding, _resource, Consequence.success(_reply(status)))
        val attempt = A.Attempt(_binding, Some(result))
        expected -> A.codec.decode(A.codec.encode(attempt)).toOption.getOrElse(fail("Expected retained result"))
      }

      Then("the Codex route retains the exact reason and has no synthetic provider judgment")
      outcomes.foreach { case (reason, attempt) =>
        A.route(attempt) shouldBe A.Route.Codex
        attempt.outcome.map(_.reason) shouldBe Some(reason)
        attempt.outcome.flatMap(_.result) shouldBe None
      }
    }

    "retain an early common package lower bound and preserve the release of an unstarted review" in {
      Given("a historical package-only refusal and a lower bound known before rendering the full prompt")
      val limit = WorkflowAiDispatch.reviewMaximumBytes
      val minimum = limit.toLong + 3L
      val oversized = A.packageOversized(minimum, limit)
      val old = A.skipped("complete-review-package-unavailable")
      val invalid = A.packageOversized(limit.toLong, limit)

      When("the runtime rereads the outcome and projects it to the opportunity log")
      val retained = A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(oversized)))).toOption
        .getOrElse(fail("Expected retained package refusal"))
      val receipt = retained.outcome.flatMap(_.receipt).getOrElse(fail("Expected lower-bound facts"))
      val (reason, details) = GoalPhaseRepairExecutionLog.providerReason(oversized.reason, Some(receipt.facts))

      Then("the lower bound has its historical wire shape and the review remains eligible for Codex")
      receipt shouldBe A.Receipt(None, None, Json.obj(
        "reviewPackageMinimumBytes" -> minimum.asJson, "reviewPackageLimitBytes" -> limit.asJson))
      A.summary(retained) should include (s"at least $minimum UTF-8 bytes, limit $limit bytes")
      reason shouldBe "complete-review-package-too-large"
      details shouldBe GoalPhaseRepairExecutionLog.Details(maximumBytes = Some(limit.toLong), minimumBytes = Some(minimum))
      retained.outcome.flatMap(_.result) shouldBe None
      A.route(retained) shouldBe A.Route.Codex
      retained.outcome.exists(A.packageNonstart) shouldBe true
      A.packageNonstart(old) shouldBe true
      A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(invalid)))).isLeft shouldBe true
    }

    "retain the exact UTF-8 size of a rendered prompt refused before dispatch" in {
      Given("a rendered review prompt containing multibyte text and a prior-attempt correction")
      val packet = """{"summary":"修正内容"}"""
      val correction = Some("前回の結果形式を修正する")
      val (prompt, _) = GoalPhaseApiReview.includedReviewPrompt(packet, WorkflowAiDispatch.reviewMaximumBytes, correction)
        .toOption.getOrElse(fail("Expected rendered prompt"))
      val expected = prompt.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
      val limit = expected.toInt - 1

      When("the same complete prompt is measured over its configured limit")
      val measured = GoalPhaseApiReview.includedReviewPrompt(packet, limit, correction).left.toOption
        .getOrElse(fail("Expected measured oversize refusal"))
      val oversized = A.measuredPackageOversized(measured, limit)
      val retained = A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(oversized)))).toOption
        .getOrElse(fail("Expected retained measured refusal"))
      val receipt = retained.outcome.flatMap(_.receipt).getOrElse(fail("Expected measured size facts"))
      val (reason, details) = GoalPhaseRepairExecutionLog.providerReason(oversized.reason, Some(receipt.facts))

      Then("the exact encoded size is visible, with no provider or review judgment, and Codex remains eligible")
      measured shouldBe expected
      measured should be > prompt.length.toLong
      receipt shouldBe A.Receipt(None, None, Json.obj(
        "reviewPackageEncodedBytes" -> measured.asJson, "reviewPackageLimitBytes" -> limit.asJson))
      A.noSendDetail(oversized) shouldBe s"complete-review-package-too-large, $measured UTF-8 bytes, limit $limit bytes"
      reason shouldBe "complete-review-package-too-large"
      details shouldBe GoalPhaseRepairExecutionLog.Details(encodedBytes = Some(measured), maximumBytes = Some(limit.toLong))
      retained.outcome.flatMap(_.result) shouldBe None
      retained.outcome.exists(A.packageNonstart) shouldBe true
      A.route(retained) shouldBe A.Route.Codex
    }

    "refuse invalid or provider-attributed measurements for a common review package nonstart" in {
      Given("a measured refusal and a receipt that mixes measured and lower-bound facts")
      val oversized = A.measuredPackageOversized(1200L, 1000)
      val receipt = oversized.receipt.getOrElse(fail("Expected measured size facts"))
      val mixed = receipt.copy(facts = receipt.facts.mapObject(_.add("reviewPackageMinimumBytes", 1100L.asJson)))
      val invalid = Vector(A.measuredPackageOversized(1000L, 1000), oversized.copy(receipt = Some(mixed)),
        oversized.copy(receipt = Some(receipt.copy(provider = Some("openai")))),
        oversized.copy(receipt = Some(receipt.copy(model = Some("fixture-model")))))

      When("the retained decoder and package nonstart classifier read the invalid outcomes")
      val decoded = invalid.map(outcome => A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(outcome)))))
      val classified = invalid.map(A.packageNonstart)
      val (_, details) = GoalPhaseRepairExecutionLog.providerReason(oversized.reason, Some(mixed.facts))

      Then("none can represent a package nonstart or project mixed byte evidence")
      all(decoded.map(_.isLeft)) shouldBe true
      all(classified) shouldBe false
      details shouldBe GoalPhaseRepairExecutionLog.Details()
    }

    "retain the bound typed review, included usage and original execution identity without provider content" in {
      Given("a bound provider judgment with complimentary allowance, usage and unneeded body fields")
      val reply = _completed(_resource, "verified-daily-reservation")

      When("the result is serialized and read back at continuation")
      val result = A.observation(_binding, _resource, Consequence.success(reply))
      val saved = A.codec.encode(A.Attempt(_binding, Some(result)))
      val retained = A.codec.decode(saved).toOption.getOrElse(fail("Expected retained native result"))

      Then("the native route owns the same typed judgment and actual response identity")
      A.route(retained) shouldBe A.Route.Native
      retained.outcome.flatMap(_.result).map(_.outcome) shouldBe Some("accept")
      retained.outcome.flatMap(_.receipt).flatMap(_.responseIdentity) shouldBe Some("resp_native_test")
      retained.outcome.flatMap(_.receipt).flatMap(_.facts.hcursor.get[String]("ai.usage.input_tokens").toOption) shouldBe Some("42")
      saved.noSpaces should not include ("sensitive unneeded body")
    }

    "wait after a completed API dispatch returns an invalid typed review" in {
      Given("a completed generic dispatch bound to this review with an invalid business verdict")
      val record = Record.dataAuto("outcome" -> "accepted", "summary" -> "unretained provider finding",
        "findings" -> Vector.empty[String])
      val facts = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> _binding.attempt,
        "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_native_test",
        "ai.provider.http.body" -> "unretained provider body")
      val response = WorkflowAiDispatch.GenericOutcome(WorkflowAiDispatch.Disposition.ApiCompleted, None, None,
        None, record, None, facts)

      When("the runtime rejects the result once and rereads its saved observation")
      var observed = Option.empty[(String, Json)]
      val outcome = A.genericObservation(_binding, response, requireAcceptance = false,
        retainRejected = (reason, raw) => { observed = Some(reason -> raw); None })
      observed shouldBe Some("invalid-public-outcome" -> WorkflowRejectedProviderRecord.snapshot(record).get)
      val saved = A.codec.encode(A.Attempt(_binding, Some(outcome)))
      val retained = A.codec.decode(saved).toOption.getOrElse(fail("Expected retained rejection"))

      Then("the original failure reason and one closed stage survive without any provider content or new dispatch")
      A.route(retained) shouldBe A.Route.Wait
      retained.outcome.map(_.reason) shouldBe Some("typed-result-not-admitted")
      retained.outcome.flatMap(_.result) shouldBe None
      retained.outcome.flatMap(_.receipt).flatMap(_.responseIdentity) shouldBe Some("resp_native_test")
      val stage = "review.result.rejection-stage"
      retained.outcome.flatMap(_.receipt).flatMap(_.facts.hcursor.get[String](stage).toOption) shouldBe Some("public-result")
      A.summary(retained) should include ("rejection stage=public-result")
      saved.noSpaces should not include ("unretained provider")

      When("a historical receipt has no rejection stage")
      val historical = outcome.copy(receipt = outcome.receipt.map(receipt => receipt.copy(
        facts = receipt.facts.mapObject(_.remove(stage)))))
      val old = A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(historical)))).toOption
        .getOrElse(fail("Expected historical rejection to remain readable"))

      Then("the original summary and wait route remain available")
      A.summary(old) shouldBe "Native provider review remains UNKNOWN (typed-result-not-admitted)."
      A.route(old) shouldBe A.Route.Wait
    }

    "keep an API verdict without its required acceptance report pending" in {
      Given("a provider sends a valid verdict without the report required by the issued review")
      val facts = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> _binding.attempt,
        "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_native_test")
      val verdict = Record.dataAuto("outcome" -> "accept", "summary" -> "Review complete", "findings" -> Vector.empty[String])
      val response = WorkflowAiDispatch.GenericOutcome(WorkflowAiDispatch.Disposition.ApiCompleted, None, None,
        None, verdict, None, facts)

      When("the runtime checks the same verdict with and without the report requirement")
      val rejected = A.genericObservation(_binding, response, requireAcceptance = true)
      val unconfigured = A.genericObservation(_binding, response, requireAcceptance = false)
      val retained = A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(rejected)))).toOption
        .getOrElse(fail("Expected the rejected verdict to remain observable"))

      Then("only the configured review stays pending and the response identity is retained")
      unconfigured.status shouldBe "completed"
      A.route(retained) shouldBe A.Route.Wait
      retained.outcome.map(_.reason) shouldBe Some("typed-result-not-admitted")
      retained.outcome.flatMap(_.result) shouldBe None
      retained.outcome.flatMap(_.receipt).flatMap(_.responseIdentity) shouldBe Some("resp_native_test")
    }

    "distinguish conflicting condition IDs from an empty issued condition list without retaining the provider result" in {
      val facts = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> _binding.attempt,
        "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_native_test")
      val plain = Record.dataAuto("outcome" -> "accept", "summary" -> "Reviewer authored text",
        "findings" -> Vector.empty[String])
      def response(ids: Option[Vector[String]]) = {
        val record = ids.fold(plain)(conditions => Record.dataAuto(
          "outcome" -> "accept", "summary" -> "Reviewer authored text", "findings" -> Vector.empty[String],
          "acceptance" -> Record.dataAuto("conditions" -> conditions.map(id => Record.dataAuto(
            "identity" -> id, "status" -> "satisfied", "detail" -> "Fixture only")), "advisories" -> Vector.empty[String])))
        WorkflowAiDispatch.GenericOutcome(WorkflowAiDispatch.Disposition.ApiCompleted, None, None,
          None, record, None, facts)
      }
      def rejected(expected: Vector[String], actual: Vector[String], reason: String): Unit = {
        val observed = A.genericObservation(_binding, response(Some(actual)), requireAcceptance = true, expectedCriteria = Some(expected))
        val wire = A.codec.encode(A.Attempt(_binding, Some(observed)))
        val retained = A.codec.decode(wire).fold(error => fail(error), identity)
        A.summary(retained) should include ("rejection reason=" + reason)
        retained.outcome.flatMap(_.result) shouldBe None
        wire.noSpaces should not include "Reviewer authored text"
      }
      rejected(Vector.empty, Vector("foreign"), "unexpected-condition-ids")
      rejected(Vector("one", "two"), Vector("one"), "missing-condition-ids")
      rejected(Vector("one"), Vector("foreign"), "missing-and-unexpected-condition-ids")
      A.genericObservation(_binding, response(None), requireAcceptance = true,
        expectedCriteria = Some(Vector.empty)).status shouldBe "completed"
      A.genericObservation(_binding, response(Some(Vector.empty)), requireAcceptance = true,
        expectedCriteria = Some(Vector.empty)).status shouldBe "completed"

      val incoming = response(Some(Vector("foreign")))
      val capture = WorkflowRejectedProviderRecord.Binding(_binding.session, _binding.repository, _binding.phase,
        _binding.step, _binding.attempt, _binding.continuation, _binding.revision, _binding.candidate.tree,
        Some(_binding.checksReceipt), Vector.empty)
      val store = new CommonEvidenceLifecycleFixture.Memory
      val policy = CommonEvidenceLifecycleFixture.policy
      val clock = CommonEvidenceLifecycleFixture.clock
      val outcome = A.genericObservation(_binding, incoming, requireAcceptance = true, expectedCriteria = Some(Vector.empty),
        retainRejected = (reason, raw) => {
          val text = WorkflowRejectedProviderRecord.content(capture, reason, raw).noSpaces
          CommonEvidence.archiveManagedC(store, policy, capture.source, text, "identity", clock).toOption
            .flatMap(_._2).filter(_._2.status == "stored").map(_._1.identity)
        })
      val id = outcome.receipt.flatMap(_.facts.hcursor.get[String](WorkflowRejectedProviderRecord.referenceKey).toOption).get
      val allocation = CommonEvidence.loadedC(store, id).toOption.flatten.get._1
      val text = CommonEvidence.payloadC(store, allocation).toOption.flatten.get
      val reason = "unexpected-condition-ids"
      val replay = WorkflowRejectedProviderRecord.replayRecord(text, capture, reason).get
      replay shouldBe WorkflowRejectedProviderRecord.snapshot(incoming.record).get
      WorkflowRejectedProviderRecord.replayRecord(text, capture.copy(qualification = Some("another-check")), reason) shouldBe None
      A.genericObservation(_binding, incoming.copy(record = GoalPhaseNativeMetadata.record(replay)),
        requireAcceptance = true, expectedCriteria = Some(Vector.empty)).status shouldBe "uncertain"
      store.writes shouldBe 1
    }

    "retain the original Record when typed conversion refuses the public result" in {
      Given("a bound public result whose internal review follow-up cannot be decoded")
      val reply = _completed(_resource, "verified-daily-reservation").copy(
        providerRecord = Some(Record.dataAuto("reviewFollowup" -> "malformed")))
      val raw = Json.obj("unrecognized" -> Json.Null, "summary" -> "Original provider text".asJson)
      var observed = Option.empty[(String, Json)]

      When("native review attempts to convert the returned Record")
      val outcome = A.observation(_binding, _resource, Consequence.success(reply), rawRecord = Some(raw),
        retainRejected = (reason, value) => { observed = Some(reason -> value); None })
      val result = A.Attempt(_binding, Some(outcome))

      Then("the typed conversion reason and exact Record are kept and no verdict is admitted")
      A.rejectionStage(result) shouldBe Some("typed-conversion")
      observed shouldBe Some("typed-conversion" -> raw)
      A.returnedResultRejection(result) shouldBe true
      result.outcome.flatMap(_.result) shouldBe None
      A.rejectedResultRetryCorrection(A.Retained(null, result)).get should include ("typed fields")
      A.codec.encode(result).noSpaces should not include ("Original provider text")
    }

    "distinguish a verified allowance refusal from an unspecified decline" in {
      Given("typed before-dispatch refusals from the included-allowance producer")
      val reasons = Vector("no-verified-candidate", "known-exhausted")

      When("the runtime projects their retained outcomes")
      val outcomes = reasons.map { reason =>
        val metadata = GoalPhaseNativeMetadata.record(Json.obj("ai.usage.allowance_refusal" -> Json.fromString(reason)))
        A.observation(_binding, _resource, Consequence.success(_reply("DECLINED").copy(metadata = Some(metadata))))
      }

      Then("each reason stays attributable on the Codex route")
      outcomes.map(_.reason) shouldBe reasons
      outcomes.foreach(result => A.route(A.Attempt(_binding, Some(result))) shouldBe A.Route.Codex)
    }

    "wait on an unbound or paid result even when its outcome would be accepted" in {
      Given("otherwise complete provider results with a crossed WorkOrder resource or paid reservation basis")
      val crossed = _completed(_resource + "crossed", "verified-daily-reservation")
      val paid = _completed(_resource, "authorized-paid")

      When("the runtime receives them for the issued WorkOrder")
      val routes = Vector(crossed, paid).map { reply =>
        A.Attempt(_binding, Some(A.observation(_binding, _resource, Consequence.success(reply))))
      }

      Then("neither result transfers review ownership or starts a fallback")
      routes.foreach { attempt =>
        A.route(attempt) shouldBe A.Route.Wait
        attempt.outcome.flatMap(_.result) shouldBe None
      }
    }
  }

  private val _binding = A.Binding("session", 10, "ReviewStep", Some("step"), ContextReference("plan", "2"),
    "25.4", "repository", 1, GoalPhaseOrderedProgression.Snapshot("head", "tree"), "retained-checks",
    "session:native-review-api:10", "session:ordered-review:12", 13, Some("issuing-context"), None)

  private val _resource = WorkflowRetainedWork.resource(WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema,
    "sm-workflow", "GoalPhaseWorkflow", "1", _binding.session, _binding.continuation, _binding.revision.toString,
    GoalPhaseNativeRun.completionOperation.operation, GoalPhaseNativeWork.inputCodec.typeIdentity))

  private def _reply(status: String): V.GoalPhaseApiReviewResult = V.GoalPhaseApiReviewResult(status,
    _binding.attempt, _binding.continuation, None, None, None, None, "Provider result", None)

  private def _completed(resource: String, basis: String): V.GoalPhaseApiReviewResult = {
    val judgment = Record.dataAuto("outcome" -> "accept", "summary" -> "Exact retained review", "findings" -> Vector.empty[String])
    val initial = GoalPhaseApiReview.providerResult(_binding.attempt, _binding.continuation, judgment, Some("gpt-6-astra"),
      Map("ai.execution.provider" -> "openai"))
    val facts = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
      "ai.usage.reservation_basis" -> basis, "ai.usage.input_tokens" -> "42", "openai.response_id" -> "resp_native_test",
      "ai.task.contract" -> "textus-ai.bounded-included-task.v1", "ai.task.kind" -> "independent-review",
      "ai.task.id" -> _binding.attempt, "ai.task.continuation" -> _binding.continuation, "ai.task.input-reference" -> resource)
    val metadata = Json.obj((facts.toVector.map((key, value) => key -> Json.fromString(value)) :+
      ("providerHttp" -> Json.obj("status" -> Json.fromInt(200), "body" -> Json.fromString("sensitive unneeded body"))))*)
    initial.copy(metadata = Some(GoalPhaseNativeMetadata.record(metadata)), providerRecord = Some(judgment))
  }
}
