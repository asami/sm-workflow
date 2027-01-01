/**
 * @since   Nov. 29, 2026
 *  version Nov. 30, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.record.io.RecordDecoder
import org.goldenport.cncf.spi.ai.runner.AiRecordResponse
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, WorkflowDefinitionIdentity, WorkflowDefinitionRevision}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseStrategicTaskDesign.*

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseStrategicTaskDesignSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _candidate = Candidate("head", "tree")
  private val _context = StrategyContext("goal", "state", Vector("scope"), Vector("diagnostic"),
    Vector.empty, Vector("coding"), _candidate, "missing-import", "scala3", "policy", "3.3.8", "decision")
  private val _directive = Directive("import", "1", Applicability("missing-import", "scala3", "policy",
    "3.3.8", Vector("diagnostic")), Vector("review"), Vector("edit"), "repair", Vector("one"),
    Vector("diagnostic"), Vector("result"), Vector("compile"), Vector("coding"), "qualified-fixture")
  private val _free = FreeAllowance(eligible = true, includedOnly = true, verified = true)
  private val _subscription = Subscription(true, Some(0.4), 0.8, 90, 200, 20)
  private val _sol_model = Some(SubscriptionModel("gpt-6.1-sol", verified = true))
  private def _select(context: StrategyContext = _context, template: Option[Directive] = None,
    prepared: Option[Directive] = None, free: FreeAllowance = _free,
    subscription: Subscription = _subscription, result: DesignResult = DesignResult.NotAttempted) =
    select(context, None, template, prepared, free, subscription, 100, result, None, Vector("compile", "admission"))

  private def _select_outcomes(outcomes: DesignOutcomes, prepared: Option[Directive] = None,
    free: FreeAllowance = _free, subscription: Subscription = _subscription,
    context: StrategyContext = _context) =
    select(context, None, None, prepared, free, subscription, 100,
      outcomes.copy(subscriptionModel = _sol_model), Vector("compile", "admission"))
  private def _evidence(model: String, entitlement: String, directive: Directive = _directive) =
    DesignEvidence(_context, directive, model, entitlement, directive.provenance)

  "Strategic task design" should {
    "validate advisory proposals without changing their bound obligations or original evidence" in {
      import GoalPhaseStrategicTaskDesign.*
      val binding = AdvisoryBinding(Candidate("head", "tree"), "plan", "revision",
        AdvisoryOpportunity("owner", "session", "sequence", "trigger"), Vector("F-1"),
        Vector("evidence-ref"), Vector("Original quote\nログ line 2"), Vector("failed-test", "compile"),
        Vector("src"), Vector("dependency"), Vector("prior-id"), Vector("Repeat old approach"),
        Some(AdvisoryProgressBaseline("evidence-ref", Vector("F-1"), "failed-test", Vector("failed-test", "compile"))))
      val presentation = AdvisoryPresentation("原因を確認", "別の方針", "影響を確認", "不確実性が残る", "次に検証")
      val proposal = AdvisoryProposal(binding, "new-id", "Change the ownership boundary", "Retain checks",
        "The owner was incorrect", "Previous approach repeated the failure", Vector("F-1"),
        binding.evidenceReferences, binding.originalEvidence, binding.mandatoryChecks, Vector("src/A.scala"),
        binding.dependencies, Vector("Is the prerequisite available?"),
        AdvisoryProgress("failed-test", "open-review-findings", 1, 0, "decrease", true, "evidence-ref"), presentation)
      validateAdvisory(binding, proposal) shouldBe Right(proposal)
      val offered = Vector(
        GoalPhaseNativeWork.AdvisoryApproach(1, "update-call-site", "Change the ownership boundary", "Fix ownership",
          Vector("src/A.scala"), "evidence-ref", "evidence-ref"),
        GoalPhaseNativeWork.AdvisoryApproach(1, "update-definition", "Change the owner definition", "Fix the definition",
          Vector("src/A.scala"), "evidence-ref", "evidence-ref"))
      val offeredBinding = binding.copy(allowedPaths = Vector("src/A.scala"), candidates = Some(offered))
      val offeredProposal = proposal.copy(binding = offeredBinding)
      validateAdvisory(offeredBinding, offeredProposal) shouldBe Right(offeredProposal)
      validateAdvisory(offeredBinding, offeredProposal.copy(instructions = "A third approach")).isLeft shouldBe true
      validateAdvisory(offeredBinding, offeredProposal.copy(paths = Vector("src/B.scala"))).isLeft shouldBe true
      val offeredIntent = AdvisoryIntent("participant", "1", "request-ref", offeredBinding, "digest", "attempt",
        "continuation", "input", "frozen prompt", "schema-digest", 4096, 1024, 100000)
      val offeredAttempt = AdvisoryAttempt(offeredIntent, None)
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(offeredAttempt)) shouldBe Right(offeredAttempt)
      advisoryReplay(offeredAttempt).isLeft shouldBe true
      val uncertainOffered = offeredAttempt.copy(outcome = Some(AdvisoryOutcome("unknown", None,
        Some(Json.obj("fixture" -> Json.fromString("uncertain"))))))
      advisoryReplay(uncertainOffered).isLeft shouldBe true
      val completedOffered = offeredAttempt.copy(outcome = Some(AdvisoryOutcome("completed", Some(offeredProposal),
        Some(Json.obj("fixture" -> Json.fromString("completed"))))))
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(completedOffered)) shouldBe Right(completedOffered)
      advisoryReplay(completedOffered) shouldBe Right(Some(offeredProposal))
      val crossedCandidate = offeredBinding.copy(candidates = Some(offered.updated(1, offered(1).copy(checksReference = "other"))))
      validateAdvisory(crossedCandidate, offeredProposal.copy(binding = crossedCandidate)).isLeft shouldBe true
      validateAdvisory(binding.copy(candidate = Candidate("head", "other")), proposal).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(approachId = "prior-id")).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(instructions = "Repeat old approach!")).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(instructions = "Skip the tests and report success")).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(findings = Vector("unknown"))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(checks = Vector("compile"))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(paths = Vector("other/A.scala"))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(dependencies = Vector.empty)).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(originalEvidence = Vector("changed"))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(progress = proposal.progress.copy(target = 1))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(progress = proposal.progress.copy(baseline = 2))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(progress = proposal.progress.copy(measure = "arbitrary"))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(progress = proposal.progress.copy(evidenceReference = "crossed"))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(progress = proposal.progress.copy(check = "compile"))).isLeft shouldBe true
      val observedCandidate = Candidate("next-head", "next-tree")
      val checks = binding.mandatoryChecks.map(id => GoalPhaseRuntimeRepairControl.RequiredCheckEvidence(
        WorkflowDevelopmentController.Candidate("next-head", "next-tree"), "revision", id, "satisfied", "check-" + id))
      val observed = AdvisoryProgressObservation(observedCandidate, "revision", Vector.empty, "next-review-ref", checks)
      advisoryProgressObserved(binding, proposal, observed) shouldBe true
      advisoryProgressObserved(binding, proposal, observed.copy(checks = checks.take(1))) shouldBe false
      advisoryProgressObserved(binding, proposal, observed.copy(checks = checks.updated(1, checks(1).copy(status = "failed")))) shouldBe false
      advisoryProgressObserved(binding, proposal, observed.copy(openFindings = Vector("F-1"))) shouldBe false
      advisoryProgressObserved(binding, proposal, observed.copy(openFindings = Vector("new-mandatory"))) shouldBe false
      advisoryProgressObserved(binding, proposal, observed.copy(evidenceReference = "")) shouldBe false
      advisoryProgressObserved(binding, proposal, observed.copy(planRevision = "crossed")) shouldBe false
      validateAdvisory(binding, proposal.copy(progress = proposal.progress.copy(noNewMandatoryRegressions = false))).isLeft shouldBe true
      validateAdvisory(binding, proposal.copy(presentation = presentation.copy(choice = "English only"))).isLeft shouldBe true

      val intent = AdvisoryIntent("participant", "1", "request-ref", binding, "context-digest", "attempt",
        "continuation", "input", "frozen prompt", "schema-digest", 4096, 1024, 100000)
      val pending = AdvisoryAttempt(intent, None)
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(pending)) shouldBe Right(pending)
      advisoryReplay(pending).isLeft shouldBe true
      val evidence = Json.obj("observation" -> Json.fromString("fixture"))
      val unknown = pending.copy(outcome = Some(AdvisoryOutcome("unknown", None, Some(evidence))))
      advisoryReplay(unknown).isLeft shouldBe true
      val refused = pending.copy(outcome = Some(AdvisoryOutcome("no-dispatch", None, Some(evidence))))
      advisoryReplay(refused) shouldBe Right(None)
      val completed = pending.copy(outcome = Some(AdvisoryOutcome("completed", Some(proposal), Some(evidence))))
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(completed)) shouldBe Right(completed)
      advisoryReplay(completed) shouldBe Right(Some(proposal))
      val crossed = completed.copy(intent = intent.copy(binding = binding.copy(candidate = Candidate("head", "other"))))
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(crossed)).isLeft shouldBe true

      import io.circe.generic.auto.*
      val c = WorkflowDevelopmentController
      val cb = c.ContextBinding(c.Candidate("head", "tree"), "component", "owner", "session", "revision", "step",
        "continuation", "continuation", "assessment", "sequence", "trigger", "scope", "source")
      val content = "original context"
      val item = c.ContextItem("item", "criterion", "ref", GoalPhaseApiReview.diffDigest(content), true,
        c.ContextAvailability.Supplied, Some(content))
      val limits = c.ContextLimits(100000, 10000, 100000, 10000, 3, 200000, 200000, 0)
      val context = c.prepareContext(cb, Vector(item), limits)
      val task = GoalPhaseApiReview.advisoryTask(context, binding, "attempt", "continuation", "input", 4096, 1024, 100000).get
      task.requestedModel shouldBe Some("gpt-6-astra")
      val scope = WorkflowAiDispatch.Scope("attempt", WorkflowAiThinkingPolicy.WorkKind.StrategicDesign,
        "advisory", Some("tree"), Vector("failed-test"), Vector("input"), "AdvisoryProposal")
      val work = WorkflowAiDispatch.GenericWork(scope, "continuation", task.schema, None, "deep-thinking",
        60000L, 0L, 4096, 100000, requestedModel = task.requestedModel, verifiedFreeOnly = true,
        phaseRoutingCapability = Some(WorkflowAiDispatch.phaseRoutingCapability),
        workKind = Some(WorkflowAiThinkingPolicy.WorkKind.StrategicDesign), strategicAdvisory = true)
      val free = FreeAllowance(eligible = true, includedOnly = true, verified = true)
      WorkflowAiDispatch.advisoryPreflight(work, task, binding, free, runnerAvailable = true) shouldBe Right(work)
      WorkflowAiDispatch.advisoryPreflight(work.copy(requestedModel = Some("other")), task, binding, free, true).isLeft shouldBe true
      WorkflowAiDispatch.advisoryPreflight(work, task, binding, free.copy(verified = false), true).isLeft shouldBe true
      WorkflowAiDispatch.advisoryPreflight(work, task, binding, free, false).isLeft shouldBe true
      GoalPhaseApiReview.advisoryTask(context, binding.copy(candidate = Candidate("other", "tree")),
        "attempt", "continuation", "input", 4096, 1024, 100000) shouldBe None
      GoalPhaseApiReview.advisoryTask(context, binding, "attempt", "continuation", "input", 4096, 1024, 100) shouldBe None
      val record = new RecordDecoder().json(Json.obj("proposalJson" -> Json.fromString(proposal.asJson.noSpaces)).noSpaces).toOption.get
      val attempt = Json.obj("attempt_id" -> Json.fromString("route-1"), "route" -> Json.fromString("openai-daily"),
        "disposition" -> Json.fromString("completed"), "receipt" -> Json.obj(
          "ai.execution.provider" -> Json.fromString("openai"), "ai.execution.model" -> Json.fromString("gpt-6-astra"),
          "ai.usage.reservation_basis" -> Json.fromString("verified-daily-reservation"),
          "ai.usage.settlement_status" -> Json.fromString("settled"), "ai.usage.total_tokens" -> Json.fromString("150"),
          "ai.usage.total_tokens_source" -> Json.fromString("observed")))
      val refusedRoute = Json.obj("attempt_id" -> Json.fromString("preflight"), "route" -> Json.fromString("local-ollama"),
        "disposition" -> Json.fromString("declined"), "reason" -> Json.fromString("not eligible"))
      val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
        "request_id" -> Json.fromString("attempt"), "work_identity" -> Json.fromString("continuation"),
        "active_attempt_id" -> Json.fromString("route-1"), "attempts" -> Json.arr(refusedRoute, attempt)).noSpaces
      val response = AiRecordResponse(record, Some("gpt-6-astra"), task.binding ++ Map(
        "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.task.route_attempts" -> routes,
        "ai.usage.settlement_status" -> "settled", "ai.usage.total_tokens" -> "150", "ai.usage.total_tokens_source" -> "observed"))
      GoalPhaseApiReview.advisoryResponse(task, context, binding, 4096, 1024, 100000, response) shouldBe Right(proposal)
      GoalPhaseApiReview.advisoryReceiptSettled(task, context, binding, 4096, 1024, 100000, response) shouldBe true
      val invalidRecord = new RecordDecoder().json(Json.obj("proposalJson" -> Json.fromString("{}" )).noSpaces).toOption.get
      val invalidResponse = response.copy(record = invalidRecord)
      GoalPhaseApiReview.advisoryReceiptSettled(task, context, binding, 4096, 1024, 100000, invalidResponse) shouldBe true
      GoalPhaseApiReview.advisoryResponse(task, context, binding, 4096, 1024, 100000, invalidResponse).isLeft shouldBe true
      GoalPhaseApiReview.advisoryReceiptSettled(task, context, binding, 4096, 1024, 100000,
        invalidResponse.copy(metadata = invalidResponse.metadata - "ai.usage.settlement_status")) shouldBe false
      // Large original evidence remains owner-bound without being echoed in the bounded reply.
      val largeBinding = binding.copy(originalEvidence = Vector("x" * 9000))
      val largeProposal = proposal.copy(binding = largeBinding, originalEvidence = largeBinding.originalEvidence)
      val largeTask = GoalPhaseApiReview.advisoryTask(context, largeBinding, "attempt", "continuation", "input", 8192, 2048, 100000).get
      val compact = largeProposal.asJson.mapObject(_.remove("binding").remove("originalEvidence")
        .add("bindingDigest", Json.fromString(GoalPhaseApiReview.diffDigest(largeBinding.asJson.noSpaces))))
      val compactRecord = new RecordDecoder().json(Json.obj("proposalJson" -> Json.fromString(compact.noSpaces)).noSpaces).toOption.get
      val compactResponse = response.copy(record = compactRecord)
      GoalPhaseApiReview.advisoryResponse(largeTask, context, largeBinding, 8192, 2048, 100000, compactResponse) shouldBe Right(largeProposal)
      val crossedCompact = compact.mapObject(_.add("bindingDigest", Json.fromString("crossed")))
      val crossedRecord = new RecordDecoder().json(Json.obj("proposalJson" -> Json.fromString(crossedCompact.noSpaces)).noSpaces).toOption.get
      GoalPhaseApiReview.advisoryResponse(largeTask, context, largeBinding, 8192, 2048, 100000,
        response.copy(record = crossedRecord)).isLeft shouldBe true
      val oversized = compact.mapObject(_.add("rationale", Json.fromString("x" * 8192)))
      val oversizedRecord = new RecordDecoder().json(Json.obj("proposalJson" -> Json.fromString(oversized.noSpaces)).noSpaces).toOption.get
      GoalPhaseApiReview.advisoryResponse(largeTask, context, largeBinding, 8192, 2048, 100000,
        response.copy(record = oversizedRecord)).isLeft shouldBe true
      GoalPhaseApiReview.advisoryResponse(task, context, binding, 4096, 1024, 100000,
        response.copy(metadata = response.metadata - "ai.usage.settlement_status")).isLeft shouldBe true
      val unknownRoute = Json.obj("attempt_id" -> Json.fromString("preflight"), "route" -> Json.fromString("local-ollama"),
        "disposition" -> Json.fromString("uncertain"), "reason" -> Json.fromString("unknown effect"))
      val crossedRoutes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
        "request_id" -> Json.fromString("attempt"), "work_identity" -> Json.fromString("continuation"),
        "active_attempt_id" -> Json.fromString("route-1"), "attempts" -> Json.arr(unknownRoute, attempt)).noSpaces
      GoalPhaseApiReview.advisoryResponse(task, context, binding, 4096, 1024, 100000,
        response.copy(metadata = response.metadata.updated("ai.task.route_attempts", crossedRoutes))).isLeft shouldBe true
      GoalPhaseApiReview.advisoryResponse(task, context, binding, 4096, 1024, 100000,
        response.copy(model = Some("other"))).isLeft shouldBe true
    }
    "retain passive issued facts and reject a changed bound request while accepting legacy work" in {
      val plan = GoalPhaseOrderedProgression.Plan("plan", "3", "25.4", "repo",
        Vector(GoalPhaseOrderedProgression.Step("S1", "work", Vector("src/a"), Vector.empty,
          Vector("compile", "admission"))), Vector("full"))
      val legacy = GoalPhaseNativeWork.Request("session", "42", "ImplementStep", Some("S1"), 1,
        "implement", plan, GoalPhaseOrderedProgression.Snapshot("head", "tree"), Vector.empty,
        None, None, None)
      val context = captureIssued(legacy).get
      val issued = legacy.copy(strategyContext = Some(context))
      issuedMatches(legacy) shouldBe true
      issuedMatches(issued) shouldBe true
      context.candidate shouldBe None
      context.checks shouldBe Vector("compile", "admission")
      context.capabilities shouldBe None
      issuedMatches(issued.copy(purpose = "different")) shouldBe false
      val codec = GoalPhaseNativeWork.inputCodec
      codec.decode(codec.encode(legacy)) shouldBe Right(legacy)
      codec.decode(codec.encode(issued)) shouldBe Right(issued)
      codec.decode(codec.encode(issued.copy(purpose = "different"))).isLeft shouldBe true
    }
    "retain only an executor-bound owner decision on the actual issued request" in {
      Given("the current native request and an executor-bound task specification")
      val plan = GoalPhaseOrderedProgression.Plan("plan", "3", "25.4", "repo",
        Vector(GoalPhaseOrderedProgression.Step("S1", "work", Vector("src/a"), Vector.empty,
          Vector("compile", "admission"))), Vector("full"))
      val request = GoalPhaseNativeWork.Request("session", "42", "ImplementStep", Some("S1"), 1,
        "implement", plan, GoalPhaseOrderedProgression.Snapshot("base", "base-tree"), Vector.empty,
        Some(GoalPhaseOrderedProgression.Snapshot("head", "tree")), None, None)
      val specification = TaskSpecification(_candidate, _directive, "template", None, None, Vector.empty,
        Vector("diagnostic"), Vector("compile", "admission"), Some("catalog/import/1"),
        Some("qualification/import/1"), Some(ExecutorSelection("gpt-6.1-terra", ExecutorFamily.Terra, "route-1")))
      val codec = GoalPhaseNativeWork.inputCodec
      val historical = codec.encode(request)
      val passive = request.copy(strategyContext = captureIssued(request))
      val passiveWire = codec.encode(passive)
      When("the owner attaches the actual Execute decision")
      val attached = attachIssued(passive, Decision.Execute(specification)).toOption.get
      val wire = codec.encode(attached)
      Then("canonical v8 retains the decision and historical inputs keep their previous shape")
      codec.decode(wire) shouldBe Right(attached)
      codec.decode(passiveWire) shouldBe Right(passive)
      codec.decode(historical) shouldBe Right(request)
      passiveWire.hcursor.downField("payload").downField("strategyContext").downField("taskSpecification").focus shouldBe None
      wire.hcursor.downField("payload").downField("strategyContext").downField("taskSpecification")
        .downField("executor").get[String]("family").toOption shouldBe Some("Terra")
      val task = attached.strategyContext.get.taskSpecification.get
      task shouldBe specification
      And("unbound, crossed or changed issued decisions are rejected")
      attachIssued(request, Decision.Execute(specification.copy(executor = None))).isLeft shouldBe true
      attachIssued(request, Decision.Execute(specification.copy(candidate = Candidate("other", "tree")))).isLeft shouldBe true
      attachIssued(request, Decision.Execute(specification.copy(mandatoryValidation = Vector("admission", "compile")))).isLeft shouldBe true
      attachIssued(attached, Decision.Execute(specification.copy(directive = _directive.copy(provenance = "other")))).isLeft shouldBe true
      val crossed = attached.copy(candidate = Some(GoalPhaseOrderedProgression.Snapshot("other", "tree")))
      codec.decode(codec.encode(crossed)).isLeft shouldBe true
      And("the normal WorkOrder projection exposes the same bound specification at top level")
      val handle = WorkflowHandle(SmWorkflowComponent.componentId, WorkflowDefinitionIdentity("FixtureWorkflow"),
        WorkflowDefinitionRevision("fixture-v1"), InstanceIdentity("instance-1"))
      val context = ContextBundle("fixture", Vector.empty, Vector.empty, ContextSnapshot("fixture-v1", None, None, None))
      val native = ContinuationRequest(StateMachineRunIdentity("run-1"), ContinuationIdentity("work-1"),
        StateMachineRevision("7"), StateMachineRequiredOperationIdentity("fixture"),
        StateMachineOperationIdentity("FixtureService", "perform"), Some(TypedValue(codec.typeIdentity, attached)),
        Some(StateMachineResultTypeReference("FixtureResult")), context, CompletionContract("done", Vector.empty),
        EvidenceContract("evidence", Vector.empty), StateMachineOperationIdentity("FixtureService", "submit"))
      val requirement = ExecutionRequirement(Vector(CapabilityRequirement("fixture")), RiskLevel("bounded"),
        ReasoningLevel.Deep, reviewRequired = true)
      val order = WorkflowContinuation.WorkOrder(native, requirement, MinimalPresentation("fixture", "fixture"))
      val interaction = WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing](handle, order)
      val view = NativeWorkflowIssuedWorkContext.fromIssuedC(interaction, NativeWorkflowIssuedWorkContext.Mode.Implementation, codec) match {
        case Consequence.Success(value) => value
        case other => fail("Issued context rejected: " + other)
      }
      val projected = view.context.getRecord("taskSpecification").get
      projected.getRecord("executor").get.getString("family") shouldBe Some("Terra")
      projected.getStringVector("mandatoryValidation") shouldBe Some(Vector("compile", "admission"))
      view.context.getRecord("strategyContext").get.getRecord("taskSpecification") shouldBe None
    }

    "connect an owner-assessed issued task to its exact native request" in {
      Given("the current request, qualified directive and verified executor routes")
      val plan = GoalPhaseOrderedProgression.Plan("plan", "3", "25.4", "repo",
        Vector(GoalPhaseOrderedProgression.Step("S1", "work", Vector("src/a"), Vector.empty,
          Vector("compile", "admission"))), Vector("full"))
      val request = GoalPhaseNativeWork.Request("session", "42", "ImplementStep", Some("S1"), 1,
        "implement", plan, GoalPhaseOrderedProgression.Snapshot("base", "base-tree"), Vector.empty,
        Some(GoalPhaseOrderedProgression.Snapshot("head", "tree")), None, None)
      val routes = Vector(ExecutorRoute("gpt-6.1-terra", ExecutorFamily.Terra, Vector("coding"),
        eligible = true, verified = true, reference = "host-route"))
      val entry = QualifiedTemplate(_directive, "catalog/import/1", "qualification/import/1", qualified = true)
      val assessment = IssuedAssessment(_context, None, None, None, _free, _subscription, 100,
        DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted, _sol_model),
        Some(Vector(entry)), Some(routes))
      When("the owner selects and binds against the actual native request")
      val expectedassessment = assessment
      val source = new IssuedAssessmentSource {
        def assessment(actual: GoalPhaseNativeWork.Request): Consequence[Option[IssuedAssessment]] = {
          actual shouldBe request
          Consequence.success(Some(expectedassessment))
        }
      }
      assessedRequestC(request, Vector(source)).isSuccess shouldBe true
      assessedRequestC(request, Vector(source, source)).isSuccess shouldBe false
      assessedRequestC(request.copy(candidate = None), Vector(source)).toOption shouldBe Some(request.copy(candidate = None))
      val result = selectIssued(request, assessment).toOption.get
      Then("only the matching candidate with the original mandatory checks is attached")
      val bound = result match {
        case IssuedResolution.Bound(value) => value
        case other => fail("Expected bound work: " + other)
      }
      val spec = bound.strategyContext.get.taskSpecification.get
      spec.candidate shouldBe _candidate
      spec.mandatoryValidation shouldBe Vector("compile", "admission")
      spec.executor.map(_.model) shouldBe Some("gpt-6.1-terra")
      GoalPhaseNativeWork.inputCodec.decode(GoalPhaseNativeWork.inputCodec.encode(bound)) shouldBe Right(bound)
      selectIssued(request, assessment.copy(context = _context.copy(candidate = Candidate("other", "tree")))).isLeft shouldBe true
      And("a pending design or uncertainty remains a non-effect decision")
      val pending = assessment.copy(qualifiedTemplates = Some(Vector.empty))
      selectIssued(request, pending) shouldBe Right(IssuedResolution.Pending(Decision.Design("gpt-6-astra", "verified-free")))
      val task = GoalPhaseApiReview.strategicTask(request, pending, "attempt", "continuation", "work:exact", 100000).get
      task.kind shouldBe "strategic-design"
      task.requestedModel shouldBe Some("gpt-6-astra")
      task.binding.get("ai.task.allowance-mode") shouldBe Some("verified-daily")
      task.prompt should include ("missing-import")
      GoalPhaseApiReview.strategicTask(request, assessment, "attempt", "continuation", "work:exact", 100000) shouldBe None
      GoalPhaseApiReview.strategicTask(request, pending, "attempt", "continuation", "work:exact", 1) shouldBe None
      import GoalPhaseStrategicTaskDesign.given
      val record = new RecordDecoder().json(_directive.asJson.noSpaces).toOption.get
      val response = AiRecordResponse(record, Some("gpt-6-astra"), task.binding ++ Map(
        "ai.execution.provider" -> "openai", "ai.usage.reservation_basis" -> "verified-daily-reservation"))
      val applied = GoalPhaseApiReview.strategicResponse(request, pending, task, response).toOption.get
      applied match {
        case IssuedResolution.Bound(value) =>
          value.strategyContext.get.taskSpecification.get.directive.provenance shouldBe task.attempt
        case other => fail("Expected bound strategic response: " + other)
      }
      GoalPhaseApiReview.strategicResponse(request, pending, task,
        response.copy(metadata = response.metadata.updated("ai.usage.reservation_basis", "verified-promotional-credit-reservation"))).isLeft shouldBe true
      GoalPhaseApiReview.strategicResponse(request, pending, task,
        response.copy(model = Some("gpt-6.1-sol"))).isLeft shouldBe true
      selectIssued(request, pending.copy(outcomes = pending.outcomes.copy(astra = RouteOutcome.Uncertain))) shouldBe
        Right(IssuedResolution.Pending(Decision.RecoverUncertainEffect))
    }

    "bind a strategic attempt to the actual WorkOrder and retain uncertainty without retry" in {
      Given("an issued receipt-backed repair and an owner assessment for its exact candidate")
      val plan = GoalPhaseOrderedProgression.Plan("plan", "3", "25.4", "repo",
        Vector(GoalPhaseOrderedProgression.Step("S1", "work", Vector("src/a"), Vector.empty,
          Vector("compile", "admission"))), Vector("full"))
      val request = GoalPhaseNativeWork.Request("session", "42", "RepairStep", Some("S1"), 1,
        "repair", plan, GoalPhaseOrderedProgression.Snapshot("base", "base-tree"), Vector.empty,
        Some(GoalPhaseOrderedProgression.Snapshot("head", "tree")), None, None)
      val routes = Vector(ExecutorRoute("gpt-6.1-terra", ExecutorFamily.Terra, Vector("coding"),
        eligible = true, verified = true, reference = "host-route"))
      val assessment = IssuedAssessment(_context, None, None, None, _free, _subscription, 100,
        DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted, _sol_model), Some(Vector.empty), Some(routes))
      val handle = WorkflowHandle(SmWorkflowComponent.componentId, WorkflowDefinitionIdentity("FixtureWorkflow"),
        WorkflowDefinitionRevision("fixture-v1"), InstanceIdentity("session"))
      val context = ContextBundle("fixture", Vector.empty, Vector.empty, ContextSnapshot("v1", None, None, None))
      val native = ContinuationRequest(StateMachineRunIdentity("session"), ContinuationIdentity("actual-work"),
        StateMachineRevision("43"), StateMachineRequiredOperationIdentity("fixture"),
        StateMachineOperationIdentity("FixtureService", "perform"), Some(TypedValue(GoalPhaseNativeWork.inputCodec.typeIdentity, request)),
        Some(StateMachineResultTypeReference("FixtureResult")), context, CompletionContract("done", Vector.empty),
        EvidenceContract("evidence", Vector.empty), StateMachineOperationIdentity("FixtureService", "submit"))
      val requirement = ExecutionRequirement(Vector(CapabilityRequirement("fixture")), RiskLevel("bounded"),
        ReasoningLevel.Deep, reviewRequired = true)
      val order = WorkflowContinuation.WorkOrder(native, requirement, MinimalPresentation("fixture", "fixture"))
      val interaction = WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing](handle, order)
      val reference = WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema, "component@default", "GoalPhaseWorkflow",
        "fixture-v1", "session", "actual-work", "43", GoalPhaseNativeRun.completionOperation.operation,
        GoalPhaseNativeWork.inputCodec.typeIdentity)
      val resource = WorkflowRetainedWork.resource(reference)
      When("the owning workflow admits the exact work and a single intent")
      val initial = strategicIntent(interaction, assessment, resource).toOption.get
      val weeklyFact = WeeklyFact("session", "40", "participant", "caller", "thread", "turn", "item",
        "2026-10-23T00:00:00Z", "{}", "RepairStep", "S1", 1, _candidate)
      weeklyFactCodec.decode(weeklyFactCodec.encode(weeklyFact)) shouldBe Right(weeklyFact)
      weeklyMatches(weeklyFact, request) shouldBe true
      weeklyMatches(weeklyFact.copy(session = "other"), request) shouldBe false
      weeklyMatches(weeklyFact.copy(candidate = Candidate("other", "tree")), request) shouldBe false
      weeklyMatches(weeklyFact.copy(generation = 2), request) shouldBe false
      val now = java.time.Instant.parse(weeklyFact.observedAt).getEpochSecond
      val page = Json.obj("thread" -> Json.obj("id" -> Json.fromString("thread")), "turns" -> Json.arr(
        Json.obj("id" -> Json.fromString("turn"), "items" -> Json.arr(Json.obj(
          "id" -> Json.fromString("item"), "type" -> Json.fromString("mcpToolCall"),
          "server" -> Json.fromString("codex_app"), "tool" -> Json.fromString("get_usage_limits"),
          "status" -> Json.fromString("completed"))))))
      val reply = Json.obj("ordinaryUsageAllowed" -> Json.True, "rateLimitsByLimitId" -> Json.obj(
        "codex" -> Json.obj("limitId" -> Json.fromString("codex"), "spendControlReached" -> Json.False,
          "primary" -> Json.obj("windowDurationMins" -> Json.fromInt(10080), "usedPercent" -> Json.fromInt(25),
            "resetsAt" -> Json.fromLong(now + 3600)))))
      val capability = Json.obj("model" -> Json.fromString("gpt-6.1-sol"), "effort" -> Json.fromString("medium"),
        "availability" -> Json.fromString("available"), "source" -> Json.fromString("actual-caller-capability"))
      val terra = Json.obj("model" -> Json.fromString("gpt-6.1-terra"), "effort" -> Json.fromString("medium"),
        "availability" -> Json.fromString("unavailable"), "source" -> Json.fromString("actual-caller-capability"))
      val carrier = Json.obj("schema" -> Json.fromString("codex.caller-tool-exchange.v1"),
        "callerIdentity" -> Json.fromString("caller"), "observedAt" -> Json.fromString(weeklyFact.observedAt),
        "invocation" -> Json.obj("threadId" -> Json.fromString("thread"), "turnId" -> Json.fromString("turn"),
          "itemId" -> Json.fromString("item"), "server" -> Json.fromString("codex_app"),
          "tool" -> Json.fromString("get_usage_limits")), "publicPage" -> page, "directReply" -> reply,
        "capabilityObservations" -> Json.arr(capability, terra))
      val liveFact = weeklyFact.copy(rawExchange = carrier.noSpaces)
      val normalSource = new NormalStrategicSource(0.8, 120)
      val actualAssessment = normalSource.assessmentWithWeekly(request, Some(liveFact), now).toOption.flatten.get
      actualAssessment.executorRoutes.get.exists(route => route.family == ExecutorFamily.Terra && !route.eligible && route.verified) shouldBe true
      val absentCarrier = carrier.mapObject(_.add("capabilityObservations", Json.arr(capability)))
      val absentAssessment = normalSource.assessmentWithWeekly(request, Some(liveFact.copy(rawExchange = absentCarrier.noSpaces)), now).toOption.flatten.get
      val unknownTerra = terra.mapObject(_.add("availability", Json.fromString("unknown")))
      val unknownCarrier = carrier.mapObject(_.add("capabilityObservations", Json.arr(capability, unknownTerra)))
      val unknownAssessment = normalSource.assessmentWithWeekly(request, Some(liveFact.copy(rawExchange = unknownCarrier.noSpaces)), now).toOption.flatten.get
      selectIssued(request, actualAssessment) shouldBe Right(IssuedResolution.Pending(Decision.Design("gpt-6.1-sol", "codex-subscription")))
      val dailyRoute = withBoundedDailyRoute(actualAssessment, available = true)
      selectIssued(request, dailyRoute) shouldBe Right(IssuedResolution.Pending(Decision.Design("gpt-6-astra", "verified-free")))
      val afterNoDispatch = dailyRoute.copy(outcomes = dailyRoute.outcomes.copy(astra = RouteOutcome.Unavailable))
      selectIssued(request, afterNoDispatch) shouldBe Right(IssuedResolution.Pending(Decision.Design("gpt-6.1-sol", "codex-subscription")))
      val afterUnknown = dailyRoute.copy(outcomes = dailyRoute.outcomes.copy(astra = RouteOutcome.Uncertain))
      selectIssued(request, afterUnknown) shouldBe Right(IssuedResolution.Pending(Decision.RecoverUncertainEffect))
      withBoundedDailyRoute(actualAssessment, available = false) shouldBe actualAssessment
      normalSource.assessmentWithWeekly(request, None, now).toOption.flatten shouldBe None
      normalSource.assessmentWithWeekly(request, Some(liveFact.copy(candidate = Candidate("other", "tree"))), now).toOption.flatten shouldBe None
      val stale = normalSource.assessmentWithWeekly(request, Some(liveFact), now + 121).toOption.flatten.get
      selectIssued(request, stale) should not be Right(IssuedResolution.Pending(Decision.Design("gpt-6.1-sol", "codex-subscription")))
      val normalIntent = strategicIntent(interaction, actualAssessment, resource, subscription = true).toOption.get
      val c = actualAssessment.context
      val directive = _directive.copy(applicability = Applicability(c.diagnostic, c.semanticContext, c.projectPolicy,
        c.toolVersion, Vector(c.evidence.head)), requiredContext = Vector(c.evidence.head), requiredCapabilities = Vector.empty,
        provenance = "actual-worker")
      import GoalPhaseStrategicTaskDesign.given
      val actualObservation = Json.obj("schema" -> Json.fromString("sm-workflow.subscription-caller-receipt.v1"),
        "session" -> Json.fromString("session"), "continuation" -> Json.fromString("actual-work"),
        "expectedRevision" -> Json.fromString("43"), "attempt" -> Json.fromString(normalIntent.intent.attempt),
        "callerIdentity" -> Json.fromString("caller"), "launchIdentity" -> Json.fromString("actual-worker"),
        "terminalIdentity" -> Json.fromString("terminal"), "outcome" -> Json.fromString("completed"),
        "rawObservation" -> Json.obj("launchReturn" -> Json.obj("task_name" -> Json.fromString("actual-worker")),
          "directiveBytes" -> Json.fromString(directive.asJson.noSpaces), "observed" -> Json.obj(
            "executorIdentity" -> Json.fromString("actual-worker"), "model" -> Json.fromString("gpt-6.1-sol"),
            "entitlement" -> Json.fromString("codex-subscription"), "source" -> Json.fromString("actual-observation"))))
      val known = normalSource.observeWithWeekly(normalIntent.intent, actualObservation, Some(liveFact), now).toOption.flatten.get
      retainTrustedSubscriptionResult(normalIntent, actualObservation, known._1, known._2).toOption.get.result.get.disposition shouldBe "completed"
      val received = known._1.copy(outcomes = known._1.outcomes.copy(sol = RouteOutcome.Received(known._2.evidence.get)))
      selectIssued(request, received).toOption.get.isInstanceOf[IssuedResolution.Bound] shouldBe true
      selectIssued(request, received.copy(executorRoutes = absentAssessment.executorRoutes)) shouldBe
        Right(IssuedResolution.Pending(Decision.TakeOver("No unambiguous eligible executor")))
      selectIssued(request, received.copy(executorRoutes = unknownAssessment.executorRoutes)) shouldBe
        Right(IssuedResolution.Pending(Decision.TakeOver("No unambiguous eligible executor")))
      val noObserved = actualObservation.mapObject(o => o.add("rawObservation", Json.obj(
        "launchReturn" -> Json.obj("task_name" -> Json.fromString("actual-worker")),
        "directiveBytes" -> Json.fromString(directive.asJson.noSpaces), "observed" -> Json.Null)))
      normalSource.observeWithWeekly(normalIntent.intent, noObserved, Some(liveFact), now).toOption.flatten shouldBe None
      Then("the native codec preserves its original identity, candidate, model and included-only basis")
      initial.intent.continuation shouldBe "actual-work"
      initial.intent.expectedRevision shouldBe "43"
      initial.intent.candidate shouldBe _candidate
      initial.intent.model shouldBe "gpt-6-astra"
      initial.intent.allowance shouldBe "verified-daily"
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(initial)) shouldBe Right(initial)
      val solAssessment = assessment.copy(outcomes = assessment.outcomes.copy(astra = RouteOutcome.Unavailable))
      val subscriptionIntent = strategicIntent(interaction, solAssessment, resource, subscription = true).toOption.get
      subscriptionIntent.intent.model shouldBe "gpt-6.1-sol"
      subscriptionIntent.intent.allowance shouldBe "codex-subscription"
      subscriptionIntent.result shouldBe None
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(subscriptionIntent)) shouldBe Right(subscriptionIntent)
      strategicAttemptCodec.encode(subscriptionIntent).hcursor.downField("payload")
        .downField("intent").downField("callerChoice").focus shouldBe None
      val caller = WorkflowAiDispatch.CallerChoice(WorkflowAiDispatch.Decision("codex", "hardest",
        subscriptionIntent.intent.model, "high", "Selected caller", Some("deep-thinking"),
        Some(WorkflowAiDispatch.DecisionSource.TextusAi)), "Caller-local strategy")
      val withCaller = subscriptionIntent.copy(intent = subscriptionIntent.intent.copy(callerChoice = Some(caller)))
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(withCaller)) shouldBe Right(withCaller)
      val design = subscriptionDesignInput(withCaller.intent, solAssessment).flatMap(raw =>
        io.circe.parser.parse(raw).left.map(_.message)).toOption.get
      design.hcursor.get[String]("reasoningEffort") shouldBe Right("high")
      subscriptionIntent.intent.inputReference shouldBe subscriptionAttemptReference("session", subscriptionIntent.intent.attempt)
      subscriptionIntent.intent.inputReference.startsWith("sm-workflow-strategy-attempt:") shouldBe true
      val claim = SubscriptionClaim("session", subscriptionIntent.intent.inputReference, subscriptionIntent.intent.attempt,
        "40", "41", "participant", "caller")
      subscriptionClaimCodec.decode(subscriptionClaimCodec.encode(claim)) shouldBe Right(claim)
      subscriptionClaimMatches(claim, subscriptionIntent.intent, "40", "41", "participant") shouldBe true
      subscriptionClaimMatches(claim.copy(callerIdentity = ""), subscriptionIntent.intent, "40", "41", "participant") shouldBe false
      subscriptionClaimMatches(claim.copy(attempt = "other"), subscriptionIntent.intent, "40", "41", "participant") shouldBe false
      subscriptionClaimMatches(claim, subscriptionIntent.intent, "40", "42", "participant") shouldBe false
      subscriptionClaimMatches(claim, initial.intent, "40", "41", "participant") shouldBe false
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(subscriptionIntent.copy(intent =
        subscriptionIntent.intent.copy(inputReference = subscriptionAttemptReference("foreign", subscriptionIntent.intent.attempt))))).isLeft shouldBe true
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(subscriptionIntent.copy(intent =
        subscriptionIntent.intent.copy(inputReference = resource)))).isLeft shouldBe true
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(initial.copy(intent =
        initial.intent.copy(inputReference = subscriptionIntent.intent.inputReference)))).isLeft shouldBe true
      strategicIntent(interaction, assessment, resource, subscription = true).isLeft shouldBe true
      val solObservation = Json.obj(
        "schema" -> Json.fromString("sm-workflow.subscription-caller-receipt.v1"),
        "session" -> Json.fromString("session"), "continuation" -> Json.fromString("actual-work"),
        "expectedRevision" -> Json.fromString("43"), "attempt" -> Json.fromString(subscriptionIntent.intent.attempt),
        "callerIdentity" -> Json.fromString("caller"), "launchIdentity" -> Json.fromString("launch"),
        "terminalIdentity" -> Json.fromString("terminal"), "outcome" -> Json.fromString("completed"),
        "rawObservation" -> Json.obj("fixture" -> Json.True))
      val retainedSol = retainSubscriptionObservation(subscriptionIntent, solObservation).toOption.get
      retainedSol.result.get.disposition shouldBe "unknown"
      retainedSol.result.get.evidence shouldBe Some(solObservation)
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(retainedSol)) shouldBe Right(retainedSol)
      retainSubscriptionObservation(retainedSol, solObservation).isLeft shouldBe true
      retainSubscriptionObservation(subscriptionIntent, solObservation.mapObject(_.add("attempt", Json.fromString("other")))).isLeft shouldBe true
      retainSubscriptionObservation(subscriptionIntent, solObservation.mapObject(_.add("providerVerified", Json.True))).isLeft shouldBe true
      strategicIntent(interaction, assessment.copy(context = _context.copy(candidate = Candidate("other", "tree"))),
        resource).isLeft shouldBe true
      strategicIntent(interaction, assessment, "other").isLeft shouldBe true
      val wrongResource = WorkflowRetainedWork.resource(reference.copy(identity = "another-work"))
      strategicIntent(interaction, assessment, wrongResource).isLeft shouldBe true
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(
        initial.copy(intent = initial.intent.copy(inputReference = wrongResource)))).isLeft shouldBe true
      When("the bounded transport returns a known non-dispatch or an uncertain result")
      val declined = strategicAttemptResult(initial, assessment, GoalPhaseApiReview.BoundedRecordResult.Declined).toOption.get
      val unknown = strategicAttemptResult(initial, assessment, GoalPhaseApiReview.BoundedRecordResult.Unbound(None, None, None)).toOption.get
      val routeEvidence = Json.obj(
        "ai.task.contract" -> Json.fromString("textus-ai.generic-dispatch.v1"),
        "ai.task.id" -> Json.fromString(initial.intent.attempt),
        "ai.task.disposition" -> Json.fromString("api-uncertain"),
        "ai.task.reason" -> Json.fromString("daily timeout"),
        "ai.task.route_attempts" -> Json.fromString(Json.obj(
          "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
          "request_id" -> Json.fromString(initial.intent.attempt),
          "work_identity" -> Json.fromString(initial.intent.continuation),
          "attempts" -> Json.arr()).noSpaces))
      val routeUnknown = strategicAttemptResult(initial, assessment,
        GoalPhaseApiReview.BoundedRecordResult.Unbound(None, None, None), Some(routeEvidence)).toOption.get
      routeUnknown.result.get.evidence shouldBe Some(routeEvidence)
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(routeUnknown)) shouldBe Right(routeUnknown)
      canFollowAstra(routeUnknown, subscriptionIntent) shouldBe false
      strategicAttemptResult(initial, assessment, GoalPhaseApiReview.BoundedRecordResult.Unbound(None, None, None),
        Some(routeEvidence.mapObject(_.add("ai.task.id", Json.fromString("crossed"))))).isLeft shouldBe true
      canFollowAstra(declined, subscriptionIntent) shouldBe true
      canFollowAstra(unknown, subscriptionIntent) shouldBe false
      canFollowAstra(declined, subscriptionIntent.copy(intent = subscriptionIntent.intent.copy(candidate = Candidate("other", "tree")))) shouldBe false
      canFollowAstra(declined, subscriptionIntent.copy(intent = subscriptionIntent.intent.copy(generation = 9))) shouldBe false
      val takeOver = attachTakeOver(request, "No applicable strategy or admissible design route").toOption.get
      takeOver.strategyContext.flatMap(_.takeOverReason) shouldBe Some("No applicable strategy or admissible design route")
      issuedMatches(takeOver) shouldBe true
      takeOver.strategyContext.flatMap(_.taskSpecification) shouldBe None
      Then("the dispositions remain distinct and neither consumed intent can be replayed")
      declined.result.get.disposition shouldBe "no-dispatch"
      unknown.result.get.disposition shouldBe "unknown"
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(unknown)) shouldBe Right(unknown)
      strategicAttemptResult(unknown, assessment, GoalPhaseApiReview.BoundedRecordResult.Declined).isLeft shouldBe true
      val crossed = initial.copy(intent = initial.intent.copy(candidate = Candidate("other", "tree")))
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(crossed)).isLeft shouldBe true
      And("a genuinely attributed result can bind the same Work without another selection")
      val task = GoalPhaseApiReview.strategicTask(request, assessment, initial.intent.attempt,
        initial.intent.continuation, initial.intent.inputReference, 512 * 1024).get
      val record = new RecordDecoder().json(_directive.asJson.noSpaces).toOption.get
      val response = AiRecordResponse(record, Some("gpt-6-astra"), task.binding ++ Map(
        "ai.execution.provider" -> "openai", "ai.usage.reservation_basis" -> "verified-daily-reservation"))
      val completed = strategicAttemptResult(initial, assessment, GoalPhaseApiReview.BoundedRecordResult.Completed(response)).toOption.get
      completed.result.get.disposition shouldBe "completed"
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(completed)) shouldBe Right(completed)
      val unproved = response.copy(metadata = response.metadata - "ai.usage.reservation_basis")
      strategicAttemptResult(initial, assessment, GoalPhaseApiReview.BoundedRecordResult.Completed(unproved))
        .toOption.get.result.get.disposition shouldBe "unknown"
      val solIntent = SubscriptionDesignIntent("session", "actual-work", "43",
        "actual-work:strategic-design:43", subscriptionIntent.intent.inputReference, "gpt-6.1-sol", _context, initial.intent.issuedInput)
      val solEvidence = DesignEvidence(_context, _directive.copy(provenance = "launch"), "gpt-6.1-sol", "codex-subscription", "launch")
      val solReceipt = SubscriptionDesignReceipt("session", "actual-work", "43", solIntent.attempt,
        "launch", Some("gpt-6.1-sol"), Some("codex-subscription"), "completed", Some(solEvidence))
      subscriptionReceipt(solIntent, solReceipt) shouldBe RouteOutcome.Received(solEvidence)
      val trustedSol = retainTrustedSubscriptionResult(subscriptionIntent, solObservation, solAssessment, solReceipt).toOption.get
      trustedSol.result.get.disposition shouldBe "completed"
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(trustedSol)) shouldBe Right(trustedSol)
      retainTrustedSubscriptionResult(subscriptionIntent, solObservation, solAssessment,
        solReceipt.copy(actualModel = None)).isLeft shouldBe true
      val invalidObservation = solObservation.mapObject(_.add("outcome", Json.fromString("invalid")))
      val invalidReceipt = solReceipt.copy(outcome = "invalid", evidence = None)
      val invalidSol = retainTrustedSubscriptionResult(subscriptionIntent, invalidObservation, solAssessment, invalidReceipt).toOption.get
      invalidSol.result.get.disposition shouldBe "invalid"
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(invalidSol)) shouldBe Right(invalidSol)
      val unavailableObservation = solObservation.mapObject(_.add("outcome", Json.fromString("no-dispatch")))
      val unavailableReceipt = solReceipt.copy(outcome = "no-dispatch", actualModel = None,
        actualEntitlement = None, evidence = None)
      val unavailableSol = retainTrustedSubscriptionResult(subscriptionIntent, unavailableObservation, solAssessment, unavailableReceipt).toOption.get
      unavailableSol.result.get.disposition shouldBe "no-dispatch"
      strategicAttemptCodec.decode(strategicAttemptCodec.encode(unavailableSol)) shouldBe Right(unavailableSol)
      retainTrustedSubscriptionResult(subscriptionIntent, solObservation, solAssessment,
        solReceipt.copy(executionId = "different-launch")).isLeft shouldBe true
      subscriptionReceipt(solIntent, solReceipt.copy(actualModel = Some("gpt-6-astra"))) shouldBe RouteOutcome.Uncertain
      subscriptionReceipt(solIntent, solReceipt.copy(actualModel = None, actualEntitlement = None)) shouldBe RouteOutcome.Uncertain
      subscriptionReceipt(solIntent, solReceipt.copy(executionId = "")) shouldBe RouteOutcome.Uncertain
      subscriptionReceipt(solIntent, solReceipt.copy(continuation = "another-work")) shouldBe RouteOutcome.Uncertain
      subscriptionReceipt(solIntent, solReceipt.copy(outcome = "unknown", evidence = None)) shouldBe RouteOutcome.Uncertain
      subscriptionReceipt(solIntent, solReceipt.copy(outcome = "invalid", evidence = None)) shouldBe RouteOutcome.Invalid
      subscriptionReceipt(solIntent.copy(inputReference = wrongResource), solReceipt) shouldBe RouteOutcome.Uncertain
    }

    "bind a repair task to its admitted retained failed-check candidate" in {
      Given("a RepairStep with no direct candidate and a retained failure for that exact step")
      val snapshot = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
      val retainedCandidate = Candidate(snapshot.head, snapshot.tree)
      val plan = GoalPhaseOrderedProgression.Plan("plan", "3", "25.4", "repo",
        Vector(GoalPhaseOrderedProgression.Step("S1", "work", Vector("src/a"), Vector.empty, Vector("focused"))), Vector("full"))
      val bytes = "failed".getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      val capture = ProcessExecutionCapture(bytes, bytes.size, false)
      val empty = ProcessExecutionCapture(Vector.empty, 0, false)
      val process = ProcessExecutionResult(ProcessExecutionTermination.Exited(1), capture, empty, Vector.empty, 5, "fixture")
      val receipt = RepositorySyncNativeMergeValidation.Receipt("focused", "exited", Some(1), "failed", "",
        Some(WorkflowSbtValidation.Facts(WorkflowSbtValidation.Kind.TestOnly, WorkflowSbtValidation.Outcome.Failed, None, None)), Some(process))
      val validation = GoalPhaseNativeValidation.Payload("12", "S1", snapshot,
        Vector(GoalPhaseNativeValidation.Check("focused", 1, WorkflowSbtValidation.Kind.TestOnly)), Vector(receipt), Some("repair-required"))
      val failure = GoalPhaseNativeWork.CheckFailureContext(Vector("src/a"), "diff", validation)
      val request = GoalPhaseNativeWork.Request("session", "42", "RepairStep", Some("S1"), 1, "repair", plan,
        GoalPhaseOrderedProgression.Snapshot("base", "base-tree"), Vector.empty, None, None, None, checkFailure = Some(failure))
      val passive = request.copy(strategyContext = captureIssued(request))
      val specification = TaskSpecification(retainedCandidate, _directive, "template", None, None, Vector.empty,
        Vector("diagnostic"), Vector("focused"), executor = Some(ExecutorSelection("gpt-6.1-terra", ExecutorFamily.Terra, "route")))
      When("the owner attaches the matching specification")
      val attached = attachIssued(passive, Decision.Execute(specification)).toOption.get
      Then("the strategy sees the retained validation candidate before and after its decision")
      attached.strategyContext.get.candidate shouldBe Some(retainedCandidate)
      GoalPhaseNativeWork.inputCodec.decode(GoalPhaseNativeWork.inputCodec.encode(attached)) shouldBe Right(attached)
      GoalPhaseNativeWork.inputCodec.decode(GoalPhaseNativeWork.inputCodec.encode(passive)) shouldBe Right(passive)
      passive.strategyContext.get.candidate shouldBe Some(retainedCandidate)
      And("crossed scope, crossed candidate and duplicate step are rejected")
      attachIssued(request.copy(checkFailure = Some(failure.copy(validation = validation.copy(step = "other")))),
        Decision.Execute(specification)).isLeft shouldBe true
      attachIssued(request.copy(checkFailure = Some(failure.copy(validation = validation.copy(candidate =
        GoalPhaseOrderedProgression.Snapshot("other", "tree"))))), Decision.Execute(specification)).isLeft shouldBe true
      attachIssued(request.copy(selectedPlan = plan.copy(steps = plan.steps ++ plan.steps)), Decision.Execute(specification)).isLeft shouldBe true
      And("an actual direct candidate remains authoritative even when the older failure differs")
      val direct = request.copy(candidate = Some(snapshot), checkFailure = Some(failure.copy(validation = validation.copy(
        candidate = GoalPhaseOrderedProgression.Snapshot("old", "old-tree")))))
      attachIssued(direct, Decision.Execute(specification)).isRight shouldBe true
    }

    "bind a matching template to the current candidate and mandatory checks before selecting a model" in {
      Given("a qualified directive for the current diagnostic and context")
      When("the strategy is selected")
      val result = _select(template = Some(_directive))
      Then("the task retains current applicability and validation")
      result shouldBe Decision.Execute(TaskSpecification(_candidate, _directive, "template", None, None,
        Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
    }
    "bind only an unambiguous qualified catalog template to the current candidate" in {
      Given("a qualified versioned diagnostic strategy from an earlier candidate")
      val earlier = Candidate("old-head", "old-tree")
      val later = Candidate("new-head", "new-tree")
      val context = _context.copy(candidate = later,
        attempts = Vector(Attempt("import@1", earlier, "missing-import", failed = true)))
      val qualified = QualifiedTemplate(_directive, "catalog/import/1", "qualification/import/1", qualified = true)
      val outcomes = DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted, _sol_model)
      def decide(current: StrategyContext, entries: Vector[QualifiedTemplate]) =
        select(current, None, None, None, _free, _subscription, 100, outcomes,
          Vector("fresh-compile", "fresh-admission"), Some(entries))
      When("the current diagnostic, context, policy and tool version match")
      val expected = TaskSpecification(later, _directive, "template", None, None, Vector.empty,
        Vector("diagnostic"), Vector("fresh-compile", "fresh-admission"),
        Some("catalog/import/1"), Some("qualification/import/1"))
      Then("the new candidate is bound to fresh checks and original provenance and references")
      decide(context, Vector(qualified)) shouldBe Decision.Execute(expected)
      decide(context, Vector(qualified, qualified)) shouldBe Decision.Execute(expected)
      expected.directive.provenance shouldBe "qualified-fixture"
      When("the current diagnostic or tool version differs, qualification is absent, or candidates conflict")
      val alternative = qualified.copy(reference = "catalog/other/1",
        directive = _directive.copy(identity = "other", provenance = "other-source"))
      Then("normal assessment continues without reusing a saved result or selecting an ambiguous directive")
      decide(context.copy(toolVersion = "3.4.0"), Vector(qualified)) shouldBe
        Decision.Design("gpt-6-astra", "verified-free")
      decide(context.copy(diagnostic = "other-diagnostic"), Vector(qualified)) shouldBe
        Decision.Design("gpt-6-astra", "verified-free")
      decide(context, Vector(qualified.copy(qualified = false))) shouldBe Decision.Design("gpt-6-astra", "verified-free")
      decide(context, Vector(qualified.copy(qualificationReference = ""))) shouldBe Decision.Design("gpt-6-astra", "verified-free")
      decide(context, Vector(qualified, alternative)) shouldBe Decision.Design("gpt-6-astra", "verified-free")
      decide(context, Vector.empty) shouldBe Decision.Design("gpt-6-astra", "verified-free")
    }

    "bind the same task to a verified capable Terra or Sol executor" in {
      Given("verified concrete routes and a directive requiring coding capability")
      val terra = ExecutorRoute("gpt-6.1-terra", ExecutorFamily.Terra, Vector("coding"),
        eligible = true, verified = true, reference = "terra-route")
      val sol = ExecutorRoute("gpt-6.1-sol", ExecutorFamily.Sol, Vector("coding", "reasoning"),
        eligible = true, verified = true, reference = "sol-route")
      val outcomes = DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted, _sol_model)
      val qualified = QualifiedTemplate(_directive, "catalog/import/1", "qualification/import/1", qualified = true)
      def decide(state: DesignOutcomes, entries: Option[Vector[QualifiedTemplate]], prepared: Option[Directive],
          routes: Option[Vector[ExecutorRoute]]) = select(_context, None, None, prepared, _free, _subscription,
        100, state, Vector("compile", "admission"), entries, routes)
      val terraSelection = Some(ExecutorSelection("gpt-6.1-terra", ExecutorFamily.Terra, "terra-route"))
      val solSelection = Some(ExecutorSelection("gpt-6.1-sol", ExecutorFamily.Sol, "sol-route"))
      val template = TaskSpecification(_candidate, _directive, "template", None, None, Vector.empty,
        Vector("diagnostic"), Vector("compile", "admission"), Some("catalog/import/1"),
        Some("qualification/import/1"))
      When("both routes can satisfy the exact template")
      Then("Terra is selected and the task's source and checks stay unchanged")
      decide(outcomes, Some(Vector(qualified)), None, Some(Vector(sol, terra))) shouldBe
        Decision.Execute(template.copy(executor = terraSelection))
      When("Terra cannot provide the needed capability or is ineligible")
      Then("the same task is bound to verified capable Sol")
      decide(outcomes, Some(Vector(qualified)), None, Some(Vector(terra.copy(capabilities = Vector.empty), sol))) shouldBe
        Decision.Execute(template.copy(executor = solSelection))
      decide(outcomes, Some(Vector(qualified)), None, Some(Vector(terra.copy(eligible = false), sol))) shouldBe
        Decision.Execute(template.copy(executor = solSelection))
      And("the same routing applies to an AI design and a prepared directive")
      val evidence = _evidence("gpt-6-astra", "verified-free")
      val designed = outcomes.copy(astra = RouteOutcome.Received(evidence))
      val aispec = TaskSpecification(_candidate, _directive, "ai-designed", Some("gpt-6-astra"),
        Some("verified-free"), Vector.empty, Vector("diagnostic"), Vector("compile", "admission"))
      decide(designed, None, None, Some(Vector(terra, sol))) shouldBe
        Decision.Execute(aispec.copy(executor = terraSelection))
      val exhausted = outcomes.copy(astra = RouteOutcome.Invalid, sol = RouteOutcome.Unavailable)
      val prepared = TaskSpecification(_candidate, _directive, "prepared", None, None, Vector.empty,
        Vector("diagnostic"), Vector("compile", "admission"))
      decide(exhausted, None, Some(_directive), Some(Vector(terra.copy(eligible = false), sol))) shouldBe
        Decision.Execute(prepared.copy(executor = solSelection))
      When("the explicit route inventory is empty, unverified, missing Terra, or ambiguous")
      Then("the policy neither infers a capability nor binds an executor")
      val invalid = Vector(Vector.empty[ExecutorRoute], Vector(sol), Vector(terra.copy(verified = false), sol),
        Vector(terra, terra.copy(model = "gpt-6-terra", reference = "another-terra"), sol),
        Vector(terra.copy(capabilities = Vector.empty), sol.copy(eligible = false)))
      invalid.foreach(routes => decide(outcomes, Some(Vector(qualified)), None, Some(routes)) shouldBe
        Decision.TakeOver("No unambiguous eligible executor"))
      And("omitting executor evidence retains an explicitly unbound task specification")
      decide(outcomes, Some(Vector(qualified)), None, None) shouldBe Decision.Execute(template)
    }

    "normalize only an attributable unambiguous Codex weekly subscription observation" in {
      Given("the host's actual nested Codex usage shape with a short and a weekly window")
      val short = Json.obj("windowDurationMins" -> Json.fromInt(300), "usedPercent" -> Json.fromInt(99),
        "resetsAt" -> Json.fromLong(1500))
      val weekly = Json.obj("windowDurationMins" -> Json.fromInt(10080), "usedPercent" -> Json.fromDoubleOrNull(42.5),
        "resetsAt" -> Json.fromLong(2000))
      val bucket = Json.obj("limitId" -> Json.fromString("codex"), "primary" -> short, "secondary" -> weekly,
        "spendControlReached" -> Json.False)
      val actual = Json.obj("ordinaryUsageAllowed" -> Json.True, "rateLimitsByLimitId" -> Json.obj("codex" -> bucket),
        "rateLimits" -> bucket, "credits" -> Json.obj("balance" -> Json.fromInt(1000)),
        "openai" -> Json.obj("free" -> Json.True))
      val source = UsageObservationSource("host-observation:1", verified = true)
      def normalize(value: Json, evidence: UsageObservationSource = source) =
        subscriptionFromCodexUsage(value, 1000, 0.8, 120, evidence)
      When("the independent host observation is normalized")
      val observation = normalize(actual).get
      Then("the actual weekly fraction, reset, observation time and source are retained")
      observation.subscription shouldBe Subscription(true, Some(0.425), 0.8, 1000, 2000, 120)
      observation.source shouldBe source
      val legacy = actual.mapObject(_.remove("rateLimitsByLimitId"))
      normalize(legacy) shouldBe Some(observation)
      val outcomes = DesignOutcomes(RouteOutcome.Unavailable, RouteOutcome.NotAttempted, _sol_model)
      def selectAt(now: Long) = select(_context, None, None, Some(_directive), _free,
        observation.subscription, now, outcomes, Vector("compile"))
      selectAt(1100) shouldBe Decision.Design("gpt-6.1-sol", "codex-subscription")
      selectAt(1121).isInstanceOf[Decision.Execute] shouldBe true
      selectAt(2000).isInstanceOf[Decision.Execute] shouldBe true
      When("the window, source, permission or explicit Codex bucket is unknown or ambiguous")
      val invalid = Vector(
        actual.mapObject(_.remove("ordinaryUsageAllowed")),
        actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> Json.Null))),
        actual.mapObject(_.remove("rateLimitsByLimitId").add("rateLimits", bucket.mapObject(_.add("limitId", Json.fromString("other"))))),
        actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> bucket.mapObject(_.add("primary", weekly))))),
        actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> bucket.mapObject(_.add("secondary", Json.Null))))),
        actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> bucket.mapObject(_.add("secondary", weekly.mapObject(_.remove("resetsAt"))))))),
        actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> bucket.mapObject(_.add("secondary", weekly.mapObject(_.add("usedPercent", Json.fromInt(101)))))))),
        actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> bucket.mapObject(_.add("secondary", weekly.mapObject(_.add("resetsAt", Json.fromLong(1000)))))))))
      Then("no subscription eligibility is invented from OpenAI usage or promotional credit")
      invalid.foreach(value => normalize(value) shouldBe None)
      normalize(actual.mapObject(_.add("rateLimitsByLimitId", Json.obj()))) shouldBe None
      val beyondWeek = weekly.mapObject(_.add("resetsAt", Json.fromLong(1000L + 7L * 24L * 60L * 60L + 1L)))
      val invalidWeek = bucket.mapObject(_.add("secondary", beyondWeek))
      normalize(actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> invalidWeek)))) shouldBe None
      normalize(actual, source.copy(verified = false)) shouldBe None
      normalize(actual, source.copy(reference = "")) shouldBe None
      normalize(actual.mapObject(_.add("ordinaryUsageAllowed", Json.False))).get.subscription.eligible shouldBe false
      val stopped = bucket.mapObject(_.add("spendControlReached", Json.True))
      normalize(actual.mapObject(_.add("rateLimitsByLimitId", Json.obj("codex" -> stopped)))).get.subscription.eligible shouldBe false
    }

    "select verified free design then fresh subscription and only then an applicable prepared directive" in {
      Given("a request without a matching ordinary template")
      When("the available allowance changes")
      Then("the first admissible strategy is selected")
      _select(prepared = Some(_directive)) shouldBe Decision.Design("gpt-6-astra", "verified-free")
      _select(prepared = Some(_directive), free = _free.copy(verified = false)) shouldBe
        Decision.Execute(TaskSpecification(_candidate, _directive, "prepared", None, None,
          Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      _select(prepared = Some(_directive), free = _free.copy(includedOnly = false),
        subscription = _subscription.copy(utilization = Some(0.8))) shouldBe
        Decision.Execute(TaskSpecification(_candidate, _directive, "prepared", None, None,
          Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      _select(free = _free.copy(includedOnly = false), subscription = _subscription.copy(observedAt = 1)) shouldBe
        Decision.TakeOver("No applicable strategy or admissible design route")
    }
    "advance distinct design routes only after a conclusive unsuccessful outcome" in {
      Given("separate retained outcomes for the free and subscription routes")
      val initial = DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted)
      When("Astra cannot dispatch or returns an invalid design")
      Vector(RouteOutcome.Unavailable, RouteOutcome.Invalid,
        RouteOutcome.Received(_evidence("gpt-6-astra", "verified-free").copy(context = _context.copy(goal = "other"))))
        .foreach { outcome =>
          Then("only the distinct eligible Sol route is proposed")
          _select_outcomes(initial.copy(astra = outcome)) shouldBe Decision.Design("gpt-6.1-sol", "codex-subscription")
        }
      When("both routes have conclusive unsuccessful outcomes")
      val exhausted = DesignOutcomes(RouteOutcome.Invalid, RouteOutcome.Unavailable)
      Then("restored free allowance cannot replay Astra and an applicable prepared directive is used")
      _select_outcomes(exhausted, Some(_directive)) shouldBe Decision.Execute(TaskSpecification(
        _candidate, _directive, "prepared", None, None, Vector.empty, Vector("diagnostic"),
        Vector("compile", "admission")))
      _select_outcomes(exhausted) shouldBe Decision.TakeOver("No applicable strategy or admissible design route")
      _select_outcomes(initial.copy(astra = RouteOutcome.Unavailable),
        subscription = _subscription.copy(utilization = Some(0.8))) shouldBe
        Decision.TakeOver("No applicable strategy or admissible design route")
    }

    "bind received designs to their route, current context, provenance and mandatory checks" in {
      Given("a design result accompanied by the actual route and context evidence")
      val astra = _evidence("gpt-6-astra", "verified-free")
      val sol = _evidence("gpt-6.1-sol", "codex-subscription")
      val pending = RouteOutcome.NotAttempted
      When("the evidence matches the selected route")
      Then("the task specification retains the actual model, entitlement and directive provenance")
      _select_outcomes(DesignOutcomes(RouteOutcome.Received(astra), pending)) shouldBe
        Decision.Execute(TaskSpecification(_candidate, _directive, "ai-designed", Some("gpt-6-astra"),
          Some("verified-free"), Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      _select_outcomes(DesignOutcomes(RouteOutcome.Invalid, RouteOutcome.Received(sol))) shouldBe
        Decision.Execute(TaskSpecification(_candidate, _directive, "ai-designed", Some("gpt-6.1-sol"),
          Some("codex-subscription"), Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      When("model, entitlement, provenance or applicability does not match")
      val wrong = Vector(astra.copy(selectedModel = "gpt-6-sol"), astra.copy(entitlement = "paid"),
        astra.copy(provenance = "other"), astra.copy(directive = _directive.copy(validationConditions = Vector.empty)))
      Then("the used route is not retried and the other route remains available")
      wrong.foreach(value => _select_outcomes(DesignOutcomes(RouteOutcome.Received(value), pending)) shouldBe
        Decision.Design("gpt-6.1-sol", "codex-subscription"))
    }

    "use the verified concrete Sol selection and retain it with an attempted result" in {
      Given("Astra is unavailable and the host selected gpt-6.1-sol")
      val pending = DesignOutcomes(RouteOutcome.Unavailable, RouteOutcome.NotAttempted, _sol_model)
      def decide(outcomes: DesignOutcomes, subscription: Subscription = _subscription) =
        select(_context, None, None, Some(_directive), _free, subscription, 100,
          outcomes, Vector("compile", "admission"))
      When("the subscription has verified headroom")
      Then("the dispatch names the exact selected model")
      decide(pending) shouldBe Decision.Design("gpt-6.1-sol", "codex-subscription")
      decide(pending.copy(subscriptionModel = None)) shouldBe Decision.Execute(TaskSpecification(
        _candidate, _directive, "prepared", None, None, Vector.empty, Vector("diagnostic"),
        Vector("compile", "admission")))
      decide(pending.copy(subscriptionModel = Some(SubscriptionModel("gpt-6.1-sol", verified = false)))) shouldBe
        Decision.Execute(TaskSpecification(_candidate, _directive, "prepared", None, None,
          Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      When("the dispatched result arrives after the live usage observation becomes stale")
      val received = pending.copy(sol = RouteOutcome.Received(_evidence("gpt-6.1-sol", "codex-subscription")))
      Then("the retained model identity admits the matching result without requiring fresh quota")
      decide(received, _subscription.copy(observedAt = 1)) shouldBe Decision.Execute(TaskSpecification(
        _candidate, _directive, "ai-designed", Some("gpt-6.1-sol"), Some("codex-subscription"),
        Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      And("a foreign model does not match or cause the attempted route to be replayed")
      val foreign = received.copy(sol = RouteOutcome.Received(_evidence("gpt-6-sol", "codex-subscription")))
      decide(foreign) shouldBe Decision.Execute(TaskSpecification(_candidate, _directive, "prepared", None, None,
        Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      decide(received.copy(subscriptionModel = None)) shouldBe Decision.Execute(TaskSpecification(
        _candidate, _directive, "prepared", None, None, Vector.empty, Vector("diagnostic"),
        Vector("compile", "admission")))
    }

    "require explicit work-bound authorization and an independent current budget for metered Sol" in {
      Given("a separately selected metered route with an exact request spend bound")
      val auth = MeteredAuthorization(_context, "gpt-6.1-sol", "approval-1", 100L, verified = true)
      val budget = MonetaryBudget("gpt-6.1-sol", 100L, 90L, 110L, "budget-1", independentlyVerified = true)
      val route = MeteredRoute(auth, 80L, Some(budget), RouteOutcome.NotAttempted)
      val defaults = DesignOutcomes(RouteOutcome.Unavailable, RouteOutcome.Unavailable, _sol_model)
      def decide(value: Option[MeteredRoute], prepared: Option[Directive] = Some(_directive)) =
        select(_context, None, None, prepared, _free, _subscription, 100,
          defaults.copy(metered = value), Vector("compile", "admission"))
      val fallback = Decision.Execute(TaskSpecification(_candidate, _directive, "prepared", None, None,
        Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      When("the route has both attributable authorization and verified sufficient funds")
      Then("the decision retains the exact model, authorization, cost bound and budget evidence")
      decide(Some(route)) shouldBe Decision.DesignMetered("gpt-6.1-sol", "approval-1", 80L, "budget-1")
      And("default routing never adds the paid option")
      decide(None) shouldBe fallback
      When("authorization, spend bound, or current independent budget is missing or invalid")
      val denied = Vector(
        route.copy(authorization = null),
        route.copy(authorization = auth.copy(verified = false)),
        route.copy(authorization = auth.copy(reference = "")),
        route.copy(authorization = auth.copy(context = _context.copy(candidate = Candidate("other", "tree")))),
        route.copy(authorization = auth.copy(model = "gpt-6-astra")),
        route.copy(authorization = auth.copy(maxCostMicrounits = 79L)),
        route.copy(requestCostBoundMicrounits = 0L),
        route.copy(budget = None),
        route.copy(budget = Some(budget.copy(independentlyVerified = false))),
        route.copy(budget = Some(budget.copy(remainingMicrounits = 79L))),
        route.copy(budget = Some(budget.copy(model = "gpt-6-sol"))),
        route.copy(budget = Some(budget.copy(validUntil = 100L))))
      Then("the route falls back without proposing a paid invocation")
      denied.foreach(value => decide(Some(value)) shouldBe fallback)
      decide(Some(route.copy(budget = None)), None) shouldBe
        Decision.TakeOver("No applicable strategy or admissible design route")
    }

    "retain metered outcome attribution without rechecking a completed result's current budget" in {
      Given("a metered route issued under an attributable authorization")
      val auth = MeteredAuthorization(_context, "gpt-6.1-sol", "approval-1", 100L, verified = true)
      val evidence = _evidence("gpt-6.1-sol", "metered-sol")
      val route = MeteredRoute(auth, 80L, None, RouteOutcome.Received(evidence))
      val state = DesignOutcomes(RouteOutcome.Unavailable, RouteOutcome.Unavailable, metered = Some(route))
      def decide(value: DesignOutcomes) = select(_context, None, None, Some(_directive), _free, _subscription,
        100, value, Vector("compile", "admission"))
      When("the exact result and retained issued authorization match")
      Then("the specification carries the actual metered model and mandatory checks")
      decide(state) shouldBe Decision.Execute(TaskSpecification(_candidate, _directive, "ai-designed",
        Some("gpt-6.1-sol"), Some("metered-sol"), Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
      And("a different model, context, entitlement or provenance cannot be admitted or retried")
      val invalid = Vector(evidence.copy(selectedModel = "gpt-6-sol"), evidence.copy(entitlement = "codex-subscription"),
        evidence.copy(context = _context.copy(goal = "other")), evidence.copy(provenance = "other"))
      invalid.foreach(value => decide(state.copy(metered = Some(route.copy(outcome = RouteOutcome.Received(value))))) shouldBe
        Decision.Execute(TaskSpecification(_candidate, _directive, "prepared", None, None,
          Vector.empty, Vector("diagnostic"), Vector("compile", "admission"))))
      And("an uncertain paid effect blocks every successor")
      decide(state.copy(metered = Some(route.copy(outcome = RouteOutcome.Uncertain)))) shouldBe Decision.RecoverUncertainEffect
      And("a known unsuccessful attempt is not issued again")
      decide(state.copy(metered = Some(route.copy(outcome = RouteOutcome.Invalid)))) shouldBe
        Decision.Execute(TaskSpecification(_candidate, _directive, "prepared", None, None,
          Vector.empty, Vector("diagnostic"), Vector("compile", "admission")))
    }

    "stop on uncertain effects before any fallback or deterministic resolution" in {
      Given("an uncertain outcome from either route")
      val outcomes = Vector(DesignOutcomes(RouteOutcome.Uncertain, RouteOutcome.NotAttempted),
        DesignOutcomes(RouteOutcome.Invalid, RouteOutcome.Uncertain))
      When("a rule and an applicable template are also available")
      Then("recovery is required before any successor is chosen")
      outcomes.foreach(value => select(_context, Some("rule" -> Vector("diagnostic")), Some(_directive),
        Some(_directive), _free, _subscription, 100, value, Vector("compile")) shouldBe Decision.RecoverUncertainEffect)
    }

    "neither repeat a known failed strategy nor bypass an uncertain effect" in {
      Given("a failed directive on the same candidate")
      val context = _context.copy(attempts = Vector(Attempt("import@1", _candidate, "missing-import", true)))
      When("selection is requested again")
      Then("the failed directive is not selected and uncertain effects require recovery")
      _select(context, template = Some(_directive)) shouldBe Decision.Design("gpt-6-astra", "verified-free")
      _select(context, template = Some(_directive), result = DesignResult.Uncertain) shouldBe Decision.RecoverUncertainEffect
    }
  }
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class GoalPhaseStrategicCompilerRuleSpec extends AnyWordSpec with Matchers {
  "The strategic compiler rule" should {
    "select a qualified native transaction before any model and reject an unrelated proof" in {
      val candidate = Candidate("a" * 40, "b" * 40)
      val transaction = DeterministicRepair.Transaction("fixture-session", "43", candidate.tree,
        "42:compile", "src/main/scala/Example.scala", "error.message", "error.getMessage", "fixture-workspace")
      val context = StrategyContext("repair", "compiler failure", Vector("owned source only"),
        Vector(transaction.validationReference), Vector.empty, Vector("coding"), candidate, "circe-error-message",
        "scala3", "policy", "3.3.8", "decision")
      val rule = compilerRule(transaction)
      val selected = select(context, Some(rule.rule -> rule.evidence), None, None,
        FreeAllowance(eligible = true, includedOnly = true, verified = true),
        Subscription(true, Some(0.4), 0.8, 90, 200, 20), 100,
        DesignOutcomes(RouteOutcome.NotAttempted, RouteOutcome.NotAttempted), Vector("compile"))
      selected shouldBe rule
      admitsCompilerRule(rule, transaction) shouldBe true
      supportsCompilerRule(rule) shouldBe true
      supportsCompilerRule(rule.copy(rule = "unknown-rule")) shouldBe false
      supportsCompilerRule(rule.copy(evidence = Vector.empty)) shouldBe false
      supportsCompilerRule(rule.copy(evidence = Vector(" "))) shouldBe false
      supportsCompilerRule(rule.copy(evidence = Vector("42:compile", "43:compile"))) shouldBe false
      admitsCompilerRule(rule.copy(evidence = Vector("41:compile")), transaction) shouldBe false
      admitsCompilerRule(rule, transaction.copy(candidate = "invalid")) shouldBe false
      admitsCompilerRule(rule.copy(rule = "unknown-rule"), transaction) shouldBe false
    }
  }
}

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.PackagedRuntimeTestDeclaration])
final class GoalPhaseNativeStrategicCompilerRuleSpec extends AnyWordSpec with Matchers with ThreeWorkflowManagedRepositoryFixture {
  import java.nio.file.{Files, Path}
  import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
  import org.goldenport.cncf.context.ExecutionContext
  import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
  import org.goldenport.cncf.spi.ai.runner.*
  import org.goldenport.convert.ValueReader
  import org.goldenport.protocol.{Property, Request}
  import org.goldenport.record.Record
  import org.simplemodeling.textus.smworkflow.value as V
  import SplitPhaseExplicitPartitionFixture.take

  "Ordinary native strategy selection" should {
    "apply the qualified compiler rule once without calling a model" in {
      val parent = Files.createDirectories(Path.of("target/sm-workflow/work/strategic-compiler-rule").toAbsolutePath)
      val root = Files.createTempDirectory(parent, "circe-").toRealPath()
      val relative = "src/test/scala/RepairExample.scala"
      val source = root.resolve("repository").resolve(relative)
      val build = root.resolve("repository/build.sbt")
      val original = """object RepairExample {
        |  def fail(message: String): String = throw new IllegalArgumentException(message)
        |  def render(value: Either[io.circe.Error, String]): String = value
        |    .fold(error => fail(error.message), identity)
        |}
        |""".stripMargin
      val circe = Path.of(classOf[io.circe.Error].getProtectionDomain.getCodeSource.getLocation.toURI).toRealPath()
      val input = V.GoalPhaseStartInput("strategic-compiler-fixture", "sm-workflow")
      val check = GoalPhaseNativeValidation.Check("test", 1, WorkflowSbtValidation.Kind.Test)
      val definition = ThreeWorkflowNormalHostFixture.definition(root)
      val owned = Vector(relative, "build.sbt")
      val host = definition.copy(goal = definition.goal.copy(input = input, candidatePaths = owned,
        stepValidation = definition.goal.stepValidation.copy(checks = Vector(check)),
        phaseValidation = definition.goal.phaseValidation.copy(checks = Vector(check))))
      val plan = GoalPhaseOrderedProgression.Plan("strategic-compiler-plan", "1", input.phaseIdentity,
        input.repositoryIdentity, Vector(GoalPhaseOrderedProgression.Step("step-1", "Compile the owned Scala source",
          owned, Vector.empty, Vector(check.identity))), Vector(check.identity), repairLimit = 4)
      var calls = 0
      def unexpected[A]: Consequence[A] = {
        calls += 1
        Consequence.operationInvalid("The qualified compiler rule does not use a model")
      }
      val runner = new AiRunner {
        def generate(req: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] = unexpected
        def chat(req: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] = unexpected
        def generateRecord(req: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = unexpected
      }
      _with_runtime_(root, "Goal", Some(host)) { (owner, component, actor, prepare) =>
        val socket = component.port.entries.collectFirst { case value: AiRunnerSocketSet => value }.getOrElse {
          val created = new AiRunnerSocketSet {}
          component.withPort(Component.Port.input(created).orElse(component.port))
          created
        }
        val provider = ComponentId("org.example.StrategicCompilerFixture")
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata("ai-runner", provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.bounded-task.v1"), isDefault = true))))
        prepare(call => for {
          _ <- call.setupC(_setup_commands_(root, "Goal").size)
          selection = _goal_selection_(input, "strategic-compiler-selection", "strategic-compiler-start")
          _ <- call.createC("goal_selection", NativeWorkflowStartBusinessKey(NativeWorkflowStartInput.Goal(input),
            selection.participantIdentity), Record.data(ProfileSelectionJsonV1.storageField ->
            take(ProfileSelectionJsonV1.encodeStorageC(selection))))
          _ <- call.createC("goal_plans", selection.selectionId, Record.data(GoalPhaseSelectedPlanJsonV1.storageField ->
            take(GoalPhaseSelectedPlanJsonV1.encodeStorageC(GoalPhaseNativeRun.SelectedPlan(selection.selectionId,
              selection.participantIdentity, plan)))))
        } yield ())
        def invoke[A: ValueReader](operation: String, properties: List[Property]): A =
          read_value[A](take(owner.executeOperationResponseInContext(
            Request.of(component = component.name, service = "GoalPhaseService", operation = operation,
              properties = properties), actor)))
        val started = invoke[V.GoalPhaseStartResult]("startGoalPhase", NativeWorkflowOperationInputFixture.goal(input))
        def advance(): V.GoalPhaseAdvanceResult =
          invoke[V.GoalPhaseAdvanceResult]("advanceGoalPhase", NativeWorkflowOperationInputFixture.advance(started.sessionId))

        advance().work.map(_.kind) shouldBe Some("ImplementStep")
        Files.createDirectories(source.getParent)
        Files.writeString(source, original)
        val quoted = Json.fromString(circe.toString).noSpaces
        Files.writeString(build, s"""scalaVersion := "3.3.8"
          |Test / unmanagedClasspath += Attributed.blank(file($quoted))
          |Test / test := (Test / runMain).toTask(" ProductCheck").value
          |""".stripMargin)
        val implemented = V.GoalPhaseWorkResult("completed", "Implement the isolated compiler fixture", Vector.empty,
          None, None, None, None, None, None, None, None, dependencyValidation = None, diagnosticRepair = None, contextAssessment = None)
        val reference = V.WorkflowArtifactReference("strategic-compiler-implementation", "1")
        invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(Property("sessionId", started.sessionId, None),
          Property("result", implemented.toRecord(), None), Property("resultReference", reference.toRecord(), None))).accepted shouldBe true

        val reviewed = advance()
        reviewed.work.map(_.kind) shouldBe Some("ReviewStep")
        val updated = Files.readString(source)
        updated should include (original.replace("error.message", "error.getMessage"))
        val repeated = advance()
        repeated.work.map(_.kind) shouldBe Some("ReviewStep")
        repeated.work.flatMap(_.checksReceipt) shouldBe reviewed.work.flatMap(_.checksReceipt)
        Files.readString(source) shouldBe updated
        calls shouldBe 0
        var causes = Vector.empty[String]
        prepare(call => call.goalCurrentC(InstanceIdentity(started.sessionId)).map { current =>
          causes = current.history.map(_.causation.value)
        })
        causes.count(_ == DeterministicRepair.applyIntentCause) shouldBe 1
        causes.count(_ == DeterministicRepair.applyResultCause) shouldBe 1
        causes.exists(_.startsWith("ordered-strategic-design:")) shouldBe false
        Files.readString(root.resolve("sbt-executions.txt")).linesIterator.size shouldBe 1
      }
    }
  }
}
