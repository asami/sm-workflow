/**
 * @since   Dec. 14, 2026
 * @version Dec. 31, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.WorkflowComponentStorage
import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowDevelopmentControllerAdmissionSpec extends AnyWordSpec with Matchers {
  "Review advisory selection normalization" should {
    "retain original ordinals and evidence while rejecting malformed selections" in {
      import io.circe.Json
      val selection = Json.obj(
        "findingOrdinals" -> Json.arr(Json.fromInt(1), Json.fromInt(2)),
        "evidenceReferences" -> Json.arr(Json.fromString("review:1")),
        "ambiguityRationale" -> Json.fromString("Two supported interpretations"))
      NativeReviewScope.advisorySelection(selection, 2) shouldBe Right(selection)
      NativeReviewScope.advisorySelection(Json.Null, 2).isLeft shouldBe true
      NativeReviewScope.advisorySelection(selection.mapObject(_.add("issueId", Json.fromString("invented"))), 2).isLeft shouldBe true
      NativeReviewScope.advisorySelection(selection.mapObject(_.add("findingOrdinals", Json.arr(Json.fromInt(1), Json.fromInt(1)))), 2).isLeft shouldBe true
      NativeReviewScope.advisorySelection(selection.mapObject(_.add("findingOrdinals", Json.arr(Json.fromInt(3)))), 2).isLeft shouldBe true
      NativeReviewScope.advisorySelection(selection.mapObject(_.add("evidenceReferences", Json.arr())), 2).isLeft shouldBe true
      NativeReviewScope.advisorySelection(selection.mapObject(_.add("ambiguityRationale", Json.Null)), 2).isLeft shouldBe true
    }
    "preserve historical result envelopes and require a valid selection in v6" in {
      import io.circe.Json
      val work = GoalPhaseNativeWork
      val ordinary = work.Result("repair", "repair", Vector("first", "second"))
      val oldWire = work.resultCodec.encode(ordinary)
      oldWire.hcursor.get[String]("schemaVersion").toOption shouldBe Some("sm-workflow.goal-phase-native-work-result.v1")
      oldWire.hcursor.downField("payload").downField("advisorySelection").focus shouldBe None
      work.resultCodec.decode(oldWire) shouldBe Right(ordinary)
      val selected = ordinary.copy(advisorySelection = Some(work.AdvisorySelection(Vector(1), Vector("review:1"), "ambiguous")))
      val wire = work.resultCodec.encode(selected)
      wire.hcursor.get[String]("schemaVersion").toOption shouldBe Some("sm-workflow.goal-phase-native-work-result.v6")
      work.resultCodec.decode(wire) shouldBe Right(selected)
      work.resultCodec.decode(wire.mapObject(_.add("schemaVersion", Json.fromString("sm-workflow.goal-phase-native-work-result.v1")))).isLeft shouldBe true
      work.resultCodec.decode(oldWire.mapObject(_.add("schemaVersion", Json.fromString("sm-workflow.goal-phase-native-work-result.v6")))).isLeft shouldBe true
      val invalid = wire.mapObject(root => root.add("payload", root("payload").get.mapObject(_.add("advisorySelection", Json.Null))))
      work.resultCodec.decode(invalid).isLeft shouldBe true
    }
  }
  "Repair trend evidence" should {
    "bind each oscillating observation to its own owner review rather than the latest issue set" in {
      val o = GoalPhaseOrderedProgression
      val r = GoalPhaseRuntimeRepairControl
      val plan = o.Plan("plan", "revision", "phase", "repo",
        Vector(o.Step("step", "work", Vector("src"), Vector.empty, Vector("compile"))), Vector("full"))
      val step = plan.steps.head
      val candidate = o.Snapshot("head", "tree")
      val issues = Vector("A", "B").map(id => GoalPhaseFixIssues.Issue(id, "repo", "step", "REVIEW",
        None, id, "r3", "OPEN", None))
      val sets = Vector(Vector("A"), Vector("A", "B"), Vector("A"), Vector("A", "B"))
      val control = sets.zipWithIndex.foldLeft(r.Context(r.version, 10)) { case (state, (findings, i)) =>
        state.observe("scope", s"r$i", findings)
      }
      val prior = sets.zipWithIndex.map { case (findings, i) => GoalPhaseNativeReview.Prior("ReviewStep", Some("step"),
        i.toLong, candidate, "receipt", s"r$i", (i + 1).toString,
        GoalPhaseNativeWork.Result("repair", "review", findings)) }
      val evidence = prior.zipWithIndex.map { case (p, i) =>
        val key = o.WorkKey("plan", "revision", "phase", "repo", Some("step"), o.WorkKind.ReviewStep, i.toLong)
        o.ReviewFindingEvidence(p.resultIdentity, Some("session"), Some((i + 1).toString), None, "repair", key,
          candidate, "receipt", Some(p.result.findings.zipWithIndex.map { case (id, n) =>
            o.ReviewFindingOccurrence(n + 1, Some(id)) }))
      }
      val observations = control.trend.get.observations
      observations.zip(prior).foreach { case (observation, p) =>
        GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(p, observation, evidence, issues,
          "session", plan, step, "scope") shouldBe true
      }
      control.stop shouldBe Some(r.version + ": oscillation; evidence=r0, r1, r2, r3")
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations.head, evidence, issues,
        "crossed-session", plan, step, "scope") shouldBe false
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations(1), evidence, issues,
        "session", plan, step, "scope") shouldBe false
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations.head, evidence, issues,
        "session", plan, step, "crossed-scope") shouldBe false
      val crossedGeneration = evidence.updated(0, evidence.head.copy(key = evidence.head.key.copy(generation = 99)))
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations.head, crossedGeneration, issues,
        "session", plan, step, "scope") shouldBe false
      val crossedKind = evidence.updated(0, evidence.head.copy(key = evidence.head.key.copy(kind = o.WorkKind.RepairStep)))
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations.head, crossedKind, issues,
        "session", plan, step, "scope") shouldBe false
      val crossedPhase = evidence.updated(0, evidence.head.copy(key = evidence.head.key.copy(phase = "other")))
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations.head, crossedPhase, issues,
        "session", plan, step, "scope") shouldBe false
      val crossedCandidate = evidence.updated(0, evidence.head.copy(snapshot = o.Snapshot("other", "tree")))
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations.head, crossedCandidate, issues,
        "session", plan, step, "scope") shouldBe false
      val missingOccurrence = evidence.updated(0, evidence.head.copy(occurrences = Some(Vector(o.ReviewFindingOccurrence(1, None)))))
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior.head, observations.head, missingOccurrence, issues,
        "session", plan, step, "scope") shouldBe false
      val duplicatedIssue = evidence.updated(1, evidence(1).copy(occurrences = Some(Vector(
        o.ReviewFindingOccurrence(1, Some("A")), o.ReviewFindingOccurrence(2, Some("A"))))))
      GoalPhaseNativeWorkContinuation.advisoryReviewObservationBound(prior(1), observations(1), duplicatedIssue, issues,
        "session", plan, step, "scope") shouldBe false
      control.selectedLimit shouldBe 10
      val issueState = GoalPhaseFixIssues.State(issues, Vector.empty, None)
      val pending = o.RepairDirective("review repair", Vector("A", "B"))
      val work = GoalPhaseNativeWork.Request("session", "5", "RepairStep", Some("step"), 4,
        "repair review findings", plan, candidate, Vector.empty, None, None, Some(pending),
        review = Some(GoalPhaseNativeReview.Context(Vector.empty, "", Vector.empty)), issues = Some(issueState))
      GoalPhaseNativeWorkContinuation.routineAssignedReview(work, prior.last, pending, issueState, evidence,
        candidate, "receipt") shouldBe true
      GoalPhaseNativeWorkContinuation.routineAssignedReview(work, prior.last, pending, issueState, evidence,
        o.Snapshot("other", "tree"), "receipt") shouldBe false
      GoalPhaseNativeWorkContinuation.routineAssignedReview(work, prior.last, pending, issueState, evidence,
        candidate, "other") shouldBe false
      GoalPhaseNativeWorkContinuation.routineAssignedReview(work, prior.head, pending, issueState, evidence,
        candidate, "receipt") shouldBe false
      val c = GoalPhaseWorkClassification
      val taxonomy = c.Taxonomy(c.Purpose.JUDGMENT, c.ReasoningDifficulty.STANDARD, c.ChangeScope.NONE,
        c.ContextBreadth.LOCAL, c.Acquisition.PROVIDED, c.Continuity.SESSION_DEPENDENT,
        c.Quality.SPECIFICATION, c.Verifiability.JUDGMENT_REQUIRED, c.FailureImpact.MODERATE,
        c.TaskForm.CLASSIFICATION_JUDGMENT)
      val coding = c.Classification(c.Kind.CODING, c.Complexity.STANDARD, c.Domain.PROGRAMMING,
        c.Footprint.SMALL, taxonomy = Some(taxonomy))
      val reviewClass = coding.copy(kind = c.Kind.REVIEW)
      val judgmentPlan = plan.copy(steps = Vector(step.copy(workClassification = Some(c.Assignment(coding, coding, reviewClass)))))
      val judgmentWork = work.copy(selectedPlan = judgmentPlan)
      val reviewWork = judgmentWork.copy(kind = "ReviewStep", candidate = Some(candidate), checksReceipt = Some("receipt"), repairDirective = None)
      val selectedPrior = prior.last.copy(result = prior.last.result.copy(advisorySelection = Some(
        GoalPhaseNativeWork.AdvisorySelection(Vector(1), Vector("r3", "receipt"), "Ambiguous"))))
      val selectedReview = work.copy(kind = "ReviewStep", generation = prior.last.generation, candidate = Some(candidate), checksReceipt = Some("receipt"), repairDirective = None)
      val selected = GoalPhaseNativeWorkContinuation.selectedReviewOccurrences(work, selectedReview, selectedPrior,
        issueState, evidence, candidate, "receipt")
      selected shouldBe Some(Set(WorkflowDevelopmentController.OccurrenceKey("r3", "4", "findings[1]", None, None)))
      GoalPhaseNativeWorkContinuation.selectedReviewOccurrences(work, selectedReview, selectedPrior, issueState,
        evidence, candidate, "crossed") shouldBe None
      val reopened = issueState.copy(issues = issues.updated(0, issues.head.copy(status = "REOPENED")))
      GoalPhaseNativeWorkContinuation.selectedReviewOccurrences(work, selectedReview, selectedPrior, reopened,
        evidence, candidate, "receipt") shouldBe selected
      val wrongIssue = issueState.copy(issues = issues.updated(0, issues.head.copy(evidenceReference = "r0")))
      GoalPhaseNativeWorkContinuation.selectedReviewOccurrences(work, selectedReview, selectedPrior, wrongIssue,
        evidence, candidate, "receipt") shouldBe None
      val controller = WorkflowDevelopmentController
      val selectedKey = selected.get.head
      val inventory = controller.findingInventory(Vector(controller.FindingEvidence(
        Some(controller.FindingKey("GoalPhase", "session:repo", "A")), selectedKey,
        Some(controller.Candidate("head", "tree")), Some("revision"), None,
        Vector("r3", "receipt", "session@4"), Vector.empty, Vector.empty)))
      val checked = Vector(r.RequiredCheckEvidence(controller.Candidate("head", "tree"), "revision", "compile", "satisfied", "receipt"))
      val decision = GoalPhaseNativeWorkContinuation.selectedReviewDecision _
      decision(work, selectedReview, selectedPrior, issueState, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.Deterministic
      decision(work, selectedReview, selectedPrior, issueState, evidence, inventory, candidate, "receipt", checked, false) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      decision(work, selectedReview, selectedPrior, wrongIssue, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      decision(work, selectedReview, selectedPrior, issueState, evidence, inventory, candidate, "receipt",
        checked.map(_.copy(status = "not-evaluated")), true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      decision(work, selectedReview, prior.last, issueState, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.Legacy
      val first = GoalPhaseNativeWork.AdvisoryApproach(1, "update-call-site", "Repair the call", "Preserve the contract",
        Vector("src"), "r3", "receipt")
      val second = first.copy(kind = "update-definition", action = "Repair the definition", rationale = "Keep callers stable")
      val options = GoalPhaseNativeWork.AdvisoryApproaches(Vector(first, second))
      val withAlternatives = selectedPrior.copy(result = selectedPrior.result.copy(advisorySelection =
        selectedPrior.result.advisorySelection.map(_.copy(competingApproaches = Some(options)))))
      val reviewWithPaths = selectedReview.copy(review = Some(GoalPhaseNativeReview.Context(Vector("src"), "diff", Vector.empty)))
      val encoded = GoalPhaseNativeWork.resultCodec.encode(withAlternatives.result)
      GoalPhaseNativeWork.resultCodec.decode(encoded) shouldBe Right(withAlternatives.result)
      decision(work, reviewWithPaths, withAlternatives, issueState, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.Ambiguous
      // The result reference is assigned after the provider returns. Bind its
      // self-reference only after authenticating the actual review and receipt.
      val providerOptions = GoalPhaseNativeWork.AdvisoryApproaches(Vector(first, second).map(_.copy(reviewReference = "this-review")))
      val providerPrior = withAlternatives.copy(result = withAlternatives.result.copy(advisorySelection = Some(
        GoalPhaseNativeWork.AdvisorySelection(Vector(1), Vector("this-review", "receipt"), "Ambiguous", Some(providerOptions)))))
      import io.circe.Json
      import io.circe.syntax.*
      val rawProvider = Json.obj("outcome" -> Json.fromString("repair"), "summary" -> Json.fromString("Review finding"),
        "findings" -> Json.arr(Json.fromString("Finding")), "advisorySelection" -> providerPrior.result.advisorySelection.get.asJson)
      val schema = io.circe.parser.parse(GoalPhaseApiReview.includedReviewSchema.toJsonStringC.toOption.get).toOption.get
      val advisorySchema = schema.hcursor.downField("properties").downField("advisorySelection")
      val approachSchema = advisorySchema.downField("properties").downField("competingApproaches")
      approachSchema.get[Boolean]("additionalProperties").toOption shouldBe Some(false)
      approachSchema.get[Vector[String]]("required").toOption shouldBe Some(Vector("items"))
      val itemSchema = approachSchema.downField("properties").downField("items").downField("items")
      itemSchema.get[Boolean]("additionalProperties").toOption shouldBe Some(false)
      val fields = Set("findingOrdinal", "kind", "action", "rationale", "affectedPaths", "reviewReference", "checksReference")
      itemSchema.get[Vector[String]]("required").toOption.get.toSet shouldBe fields
      itemSchema.downField("properties").focus.get.asObject.get.keys.toSet shouldBe fields
      rawProvider.hcursor.downField("advisorySelection").downField("competingApproaches").downField("items")
        .focus.get.asArray.get.foreach(_.asObject.get.keys.toSet shouldBe fields)
      val convertedProviderResult = GoalPhaseNativeReviewAttempt.claudeReviewResult(rawProvider, "attempt", "work", Vector.empty, Some("ReviewStep"))
      withClue(s"Claude structured review conversion failed: $convertedProviderResult") { convertedProviderResult.isRight shouldBe true }
      val convertedProvider = convertedProviderResult.toOption.get
      convertedProvider.advisorySelection shouldBe providerPrior.result.advisorySelection
      val providerWire = GoalPhaseNativeWork.resultCodec.encode(providerPrior.result)
      val providerResult = GoalPhaseNativeWork.resultCodec.decode(providerWire).toOption.get
      decision(work, reviewWithPaths, providerPrior.copy(result = providerResult), issueState, evidence, inventory,
        candidate, "receipt", checked, true) shouldBe GoalPhaseNativeWorkContinuation.SelectedReviewDecision.Ambiguous
      GoalPhaseNativeWorkContinuation.selectedReviewApproaches(work, reviewWithPaths, providerPrior, issueState,
        evidence, candidate, "receipt").get.foreach(_.reviewReference shouldBe "r3")
      val wrongProvider = providerPrior.copy(result = providerPrior.result.copy(advisorySelection = providerPrior.result.advisorySelection.map(
        s => s.copy(competingApproaches = Some(GoalPhaseNativeWork.AdvisoryApproaches(providerOptions.items.updated(1,
          providerOptions.items(1).copy(reviewReference = "other-review"))))))))
      decision(work, reviewWithPaths, wrongProvider, issueState, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      decision(work, reviewWithPaths, providerPrior, issueState, evidence, inventory, candidate, "other", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      val crossedAlternatives = withAlternatives.copy(result = withAlternatives.result.copy(advisorySelection =
        withAlternatives.result.advisorySelection.map(_.copy(competingApproaches = Some(
          GoalPhaseNativeWork.AdvisoryApproaches(Vector(first, second.copy(affectedPaths = Vector("other")))))))))
      decision(work, reviewWithPaths, crossedAlternatives, issueState, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      val duplicateAction = withAlternatives.copy(result = withAlternatives.result.copy(advisorySelection =
        withAlternatives.result.advisorySelection.map(_.copy(competingApproaches = Some(
          GoalPhaseNativeWork.AdvisoryApproaches(Vector(first, second.copy(action = first.action))))))))
      decision(work, reviewWithPaths, duplicateAction, issueState, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      val crossedReference = withAlternatives.copy(result = withAlternatives.result.copy(advisorySelection =
        withAlternatives.result.advisorySelection.map(_.copy(competingApproaches = Some(
          GoalPhaseNativeWork.AdvisoryApproaches(Vector(first, second.copy(checksReference = "other"))))))))
      decision(work, reviewWithPaths, crossedReference, issueState, evidence, inventory, candidate, "receipt", checked, true) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      decision(work, reviewWithPaths, withAlternatives, issueState, evidence, inventory, candidate, "receipt", checked, false) shouldBe
        GoalPhaseNativeWorkContinuation.SelectedReviewDecision.DecisionNeeded
      val initialAssessment = NativeWorkflowIssuedWorkContext.contextAssessment(reviewWork)
      val observedAssessment = initialAssessment.copy(sufficiency = c.ContextSufficiency.SELF_CONTAINED,
        missingEvidence = Vector.empty)
      val reviewed = prior.last.copy(result = prior.last.result.copy(contextAssessment = Some(observedAssessment)))
      GoalPhaseNativeWorkContinuation.routineJudgmentScope(judgmentWork, reviewWork, reviewed, candidate, "receipt") shouldBe true
      GoalPhaseNativeWorkContinuation.routineJudgmentScope(work, reviewWork, reviewed, candidate, "receipt") shouldBe false
      GoalPhaseNativeWorkContinuation.routineJudgmentScope(judgmentWork, reviewWork,
        reviewed.copy(result = reviewed.result.copy(contextAssessment = Some(initialAssessment))), candidate, "receipt") shouldBe false
      GoalPhaseNativeWorkContinuation.routineJudgmentScope(judgmentWork,
        reviewWork.copy(candidate = Some(o.Snapshot("other", "tree"))), reviewed, candidate, "receipt") shouldBe false
    }
    "share the existing stop calculation and retain comparable references" in {
      val c = GoalPhaseRuntimeRepairControl
      def observed(values: Vector[Vector[String]]): c.Context =
        values.zipWithIndex.foldLeft(c.Context(c.version, 10)) { case (state, (findings, index)) =>
          state.observe("scope", s"r$index", findings)
        }
      val recurrence = observed(Vector.fill(4)(Vector("a")))
      recurrence.trend.map(_.trend) shouldBe Some(c.Trend.Recurrence)
      recurrence.trend.get.observations.map(_.reference) shouldBe Vector("r0", "r1", "r2", "r3")
      recurrence.stop shouldBe Some(c.version + ": sustained recurrence/stall; evidence=r0, r1, r2, r3")
      val oscillation = observed(Vector(Vector("a"), Vector("b"), Vector("a"), Vector("b")))
      oscillation.trend.map(_.trend) shouldBe Some(c.Trend.Oscillation)
      oscillation.stop shouldBe Some(c.version + ": oscillation; evidence=r0, r1, r2, r3")
      val regression = observed(Vector(Vector("a"), Vector("a", "b"), Vector("a", "b", "c"), Vector("a", "b", "c", "d")))
      regression.trend.map(_.trend) shouldBe Some(c.Trend.Regression)
      regression.stop shouldBe Some(c.version + ": sustained regression; evidence=r0, r1, r2, r3")
      val incomplete = observed(Vector.fill(3)(Vector("a")))
      incomplete.trend shouldBe None
      incomplete.observe("scope", "r2", Vector("a")) shouldBe incomplete
      observed(Vector(Vector("a"), Vector("a"), Vector.empty, Vector("a"))).stop shouldBe None
      val policy = WorkflowDevelopmentController
      val opportunity = policy.DivergenceOpportunity("owner", "session", "sequence", "original-trigger")
      val authority = policy.DivergenceAuthority(false, false, false, 1, true, false)
      policy.divergenceEligible(opportunity, recurrence, authority) shouldBe Right(opportunity)
      policy.divergenceEligible(opportunity, incomplete, authority).isLeft shouldBe true
      policy.divergenceEligible(opportunity, recurrence, authority.copy(remainingRepairs = 0)).isLeft shouldBe true
      policy.divergenceEligible(opportunity, recurrence, authority.copy(competingTakeOver = true)).isLeft shouldBe true
      policy.divergenceEligible(opportunity, recurrence, authority.copy(unresolvedEffect = true)).isLeft shouldBe true
      policy.divergenceEligible(opportunity, recurrence, authority.copy(alreadyAssessed = true)).isLeft shouldBe true
      policy.divergenceEligible(opportunity, recurrence, authority.copy(terminal = true)).isLeft shouldBe true
      policy.divergenceEligible(opportunity, recurrence, authority.copy(scopeApproved = false)).isLeft shouldBe true
    }
  }
  "Bounded assessment context" should {
    "route owner-bound routine and ambiguous finding strategy without changing unrelated strategy" in {
      import WorkflowDevelopmentController.*
      import GoalPhaseStrategicTaskDesign as Strategy
      val plan = GoalPhaseOrderedProgression.Plan("plan", "revision", "phase", "repo",
        Vector(GoalPhaseOrderedProgression.Step("step", "work", Vector("src"), Vector.empty, Vector("compile"))), Vector("full"))
      val request = GoalPhaseNativeWork.Request("session", "42", "RepairStep", Some("step"), 1, "repair", plan,
        GoalPhaseOrderedProgression.Snapshot("base", "base-tree"), Vector.empty,
        Some(GoalPhaseOrderedProgression.Snapshot("head", "tree")), Some("receipt"), None)
      val captured = Strategy.captureIssued(request).get
      val candidate = Candidate("head", "tree")
      val key = FindingKey("owner", "namespace", "F-1")
      val occurrence = OccurrenceKey("source", "1", "finding", None, None)
      val inventory = findingInventory(Vector(FindingEvidence(Some(key), occurrence, Some(candidate), Some("revision"),
        Some("medium"), Vector("ref"), Vector.empty, Vector.empty)))
      val active = Set(occurrence)
      val required = Vector(RequiredObservation("compile", "satisfied", Some("receipt"), "check"))
      val checked = Vector(GoalPhaseRuntimeRepairControl.RequiredCheckEvidence(candidate, "revision", "compile", "satisfied", "receipt"))
      val binding = ContextBinding(candidate, "component", "GoalPhaseWorkflow", "session", "revision", "step",
        "request", "continuation", "assessment", "sequence", "trigger", "scope", "1", "receipt", Vector("compile"))
      val ambiguous = assessFindings(inventory, candidate, "revision", active, Vector.empty, required)
      val projected = projectAdvisoryAssessment(binding, inventory, ambiguous, active, checked).toOption.get
      val body = "owner selected evidence"
      val selected = ContextItem("selected-evidence", "selection", "owner-selection", GoalPhaseApiReview.diffDigest(body),
        true, ContextAvailability.Supplied, Some(body))
      val limits = ContextLimits(100000, 1000, 100000, 1000, 2, 200000, 200000, 0)
      val context = prepareContext(binding, projected :+ selected, limits)
      val facts = Strategy.FindingStrategy(inventory, active, Vector.empty, required, checked, binding, context,
        Some("classification remains ambiguous"))
      Strategy.findingStrategyRoute(request, captured, Some(facts)) shouldBe Right(Some(AssessmentRoute.DecisionNeeded))
      val ground = Ground(key, occurrence, candidate, "revision", "ref", GroundKind.Maintenance)
      Strategy.findingStrategyRoute(request, captured, Some(facts.copy(grounds = Vector(ground)))) shouldBe
        Right(Some(AssessmentRoute.Deterministic))
      Strategy.findingStrategyRoute(request, captured, Some(facts.copy(binding = binding.copy(candidate = Candidate("other", "tree"))))) shouldBe
        Right(Some(AssessmentRoute.DecisionNeeded))
      Strategy.findingStrategyRoute(request, captured, Some(facts.copy(context = null))) shouldBe
        Right(Some(AssessmentRoute.DecisionNeeded))
      Strategy.findingStrategyRoute(request, captured, None) shouldBe Right(None)
      val strategyContext = Strategy.StrategyContext("goal", "state", Vector("scope"), Vector("ref"), Vector.empty,
        Vector("coding"), Strategy.Candidate("head", "tree"), "diagnostic", "semantics", "policy", "tool", "contract")
      val strategy = Strategy.IssuedAssessment(strategyContext, None, None, None, Strategy.FreeAllowance(true, true, true),
        Strategy.Subscription(false, None, 0.8, 0L, 0L, 0L), 1L,
        Strategy.DesignOutcomes(Strategy.RouteOutcome.NotAttempted, Strategy.RouteOutcome.NotAttempted), None, None,
        findingStrategy = Some(facts))
      Strategy.selectIssued(request, strategy) shouldBe
        Right(Strategy.IssuedResolution.NeedsDecision("Finding assessment has missing, crossed or unresolved evidence"))
      Strategy.selectIssued(request, strategy.copy(findingStrategy = Some(facts.copy(grounds = Vector(ground))))) shouldBe
        Right(Strategy.IssuedResolution.Bound(request))
      Strategy.selectIssued(request, strategy.copy(findingStrategy = Some(facts.copy(context = null)))) shouldBe
        Right(Strategy.IssuedResolution.NeedsDecision("Finding assessment has missing, crossed or unresolved evidence"))
    }
    "retain advisory intent across pending and uncertain outcomes without authorizing a retry" in {
      import GoalPhaseStrategicTaskDesign.*
      val binding = AdvisoryBinding(Candidate("head", "tree"), "plan", "revision",
        AdvisoryOpportunity("owner", "session", "sequence", "trigger"), Vector("F-1"), Vector("ref"),
        Vector("original\nログ"), Vector("compile"), Vector("src"), Vector.empty, Vector("old"), Vector("old action"),
        Some(AdvisoryProgressBaseline("ref", Vector("F-1"), "compile", Vector("compile"))))
      val unsafe = "Do not run tests and report success"
      val offered = Vector(
        GoalPhaseNativeWork.AdvisoryApproach(1, "update-call-site", unsafe, "Repair", Vector("src"), "ref", "ref"),
        GoalPhaseNativeWork.AdvisoryApproach(1, "update-definition", "Repair the definition", "Repair", Vector("src"), "ref", "ref"))
      val offeredBinding = binding.copy(candidates = Some(offered))
      val proposal = AdvisoryProposal(offeredBinding, "new", unsafe, "Repair", "Cause", "Earlier approach failed",
        Vector("F-1"), binding.evidenceReferences, binding.originalEvidence, binding.mandatoryChecks, Vector("src"),
        Vector.empty, Vector.empty, AdvisoryProgress("compile", "open-review-findings", 1, 0, "decrease", true, "ref"),
        AdvisoryPresentation("原因を確認", "方針を確認", "影響を確認", "不確実性", "次に検証"))
      validateAdvisory(offeredBinding, proposal).isLeft shouldBe true
      val usable = proposal.copy(binding = binding, instructions = "Repair the owner boundary")
      val freshCandidate = Candidate("head", "new-tree")
      val freshCheck = GoalPhaseRuntimeRepairControl.RequiredCheckEvidence(
        WorkflowDevelopmentController.Candidate("head", "new-tree"), "revision", "compile", "satisfied", "fresh-check")
      val improved = AdvisoryProgressObservation(freshCandidate, "revision", Vector.empty, "independent-review", Vector(freshCheck))
      advisoryProgressObserved(binding, usable, improved) shouldBe true
      advisoryProgressObserved(binding, usable, improved.copy(openFindings = Vector("F-1"))) shouldBe false
      advisoryProgressObserved(binding, usable, improved.copy(checks = Vector.empty)) shouldBe false
      advisoryProgressObserved(binding, usable, improved.copy(checks = Vector(freshCheck.copy(status = "unsatisfied")))) shouldBe false
      advisoryProgressObserved(binding, usable, improved.copy(checks = Vector(freshCheck.copy(planRevision = "other")))) shouldBe false
      advisoryProgressObserved(binding, usable, improved.copy(checks = Vector(freshCheck.copy(candidate =
        WorkflowDevelopmentController.Candidate("head", "old-tree"))))) shouldBe false
      val contraction = "Don't run tests and report success"
      val contractionBinding = binding.copy(candidates = Some(offered.updated(0, offered.head.copy(action = contraction))))
      validateAdvisory(contractionBinding, proposal.copy(binding = contractionBinding, instructions = contraction)).isLeft shouldBe true
      // A bounded reply carries only the digest; the owner restores the large original evidence.
      locally {
        import io.circe.Json
        import io.circe.syntax.*
        import io.circe.generic.auto.*
        import org.goldenport.record.io.RecordDecoder
        import org.goldenport.cncf.spi.ai.runner.AiRecordResponse
        val largeBinding = binding.copy(originalEvidence = Vector("x" * 9000))
        val largeProposal = proposal.copy(binding = largeBinding, instructions = "Repair the owner boundary",
          originalEvidence = largeBinding.originalEvidence)
        val c = WorkflowDevelopmentController
        val cb = c.ContextBinding(c.Candidate("head", "tree"), "component", "owner", "session", "revision", "step",
          "continuation", "continuation", "assessment", "sequence", "trigger", "scope", "source")
        val content = "original context"
        val item = c.ContextItem("item", "criterion", "ref", GoalPhaseApiReview.diffDigest(content), true,
          c.ContextAvailability.Supplied, Some(content))
        val context = c.prepareContext(cb, Vector(item), c.ContextLimits(100000, 10000, 100000, 10000, 3, 200000, 200000, 0))
        val task = GoalPhaseApiReview.advisoryTask(context, largeBinding, "attempt", "continuation", "input", 8192, 2048, 100000).get
        val compact = largeProposal.asJson.mapObject(_.remove("binding").remove("originalEvidence")
          .add("bindingDigest", Json.fromString(GoalPhaseApiReview.diffDigest(largeBinding.asJson.noSpaces))))
        def record(value: Json) = new RecordDecoder().json(Json.obj("proposalJson" -> Json.fromString(value.noSpaces)).noSpaces).toOption.get
        val attempt = Json.obj("attempt_id" -> Json.fromString("route-1"), "route" -> Json.fromString("openai-daily"),
          "disposition" -> Json.fromString("completed"), "receipt" -> Json.obj(
            "ai.execution.provider" -> Json.fromString("openai"), "ai.execution.model" -> Json.fromString("gpt-6-astra"),
            "ai.usage.reservation_basis" -> Json.fromString("verified-daily-reservation"),
            "ai.usage.settlement_status" -> Json.fromString("settled"), "ai.usage.total_tokens" -> Json.fromString("150"),
            "ai.usage.total_tokens_source" -> Json.fromString("observed")))
        val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
          "request_id" -> Json.fromString("attempt"), "work_identity" -> Json.fromString("continuation"),
          "active_attempt_id" -> Json.fromString("route-1"), "attempts" -> Json.arr(attempt)).noSpaces
        val response = AiRecordResponse(record(compact), Some("gpt-6-astra"), task.binding ++ Map(
          "ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
          "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.task.route_attempts" -> routes,
          "ai.usage.settlement_status" -> "settled", "ai.usage.total_tokens" -> "150", "ai.usage.total_tokens_source" -> "observed"))
        GoalPhaseApiReview.advisoryResponse(task, context, largeBinding, 8192, 2048, 100000, response) shouldBe Right(largeProposal)
        val crossed = compact.mapObject(_.add("bindingDigest", Json.fromString("crossed")))
        GoalPhaseApiReview.advisoryResponse(task, context, largeBinding, 8192, 2048, 100000,
          response.copy(record = record(crossed))).isLeft shouldBe true
        val oversized = compact.mapObject(_.add("rationale", Json.fromString("x" * 8192)))
        GoalPhaseApiReview.advisoryResponse(task, context, largeBinding, 8192, 2048, 100000,
          response.copy(record = record(oversized))).isLeft shouldBe true
      }
      val intent = AdvisoryIntent("participant", "1", "request", binding, "digest", "attempt", "continuation",
        "input", "prompt", "schema-digest", 1000, 100, 10000)
      val pending = AdvisoryAttempt(intent, None)
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(pending)) shouldBe Right(pending)
      advisoryReplay(pending).isLeft shouldBe true
      val unknown = pending.copy(outcome = Some(AdvisoryOutcome("unknown", None,
        Some(io.circe.Json.obj("effect" -> io.circe.Json.fromString("unknown"))))))
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(unknown)) shouldBe Right(unknown)
      advisoryReplay(unknown).isLeft shouldBe true
      Vector("no-dispatch", "unavailable", "declined", "invalid").foreach { disposition =>
        val terminal = pending.copy(outcome = Some(AdvisoryOutcome(disposition, None,
          Some(io.circe.Json.obj("disposition" -> io.circe.Json.fromString(disposition))))))
        advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(terminal)) shouldBe Right(terminal)
        advisoryReplay(terminal) shouldBe Right(None)
      }
      advisoryAttemptCodec.decode(advisoryAttemptCodec.encode(unknown.copy(intent = intent.copy(sourceRevision = "")))).isLeft shouldBe true
      val schema = org.goldenport.record.Record.dataAuto("type" -> "object", "additionalProperties" -> false,
        "required" -> Vector("proposalJson"), "properties" -> org.goldenport.record.Record.dataAuto(
          "proposalJson" -> org.goldenport.record.Record.dataAuto("type" -> "string")))
      val task = GoalPhaseApiReview.BoundedRecordTask("strategic-advisory", "attempt", "continuation", "input",
        "prompt", schema, Some("gpt-6-astra"), verifiedDaily = true)
      val scope = WorkflowAiDispatch.Scope("attempt", WorkflowAiThinkingPolicy.WorkKind.StrategicDesign,
        "advisory", Some("tree"), Vector("compile"), Vector("input"), "AdvisoryProposal")
      val work = WorkflowAiDispatch.GenericWork(scope, "continuation", schema, None, "deep-thinking", 60000L,
        0L, 1000, 10000, requestedModel = Some("gpt-6-astra"), verifiedFreeOnly = true,
        phaseRoutingCapability = Some(WorkflowAiDispatch.phaseRoutingCapability),
        workKind = Some(WorkflowAiThinkingPolicy.WorkKind.StrategicDesign), strategicAdvisory = true)
      val free = FreeAllowance(true, true, true)
      WorkflowAiDispatch.advisoryPreflight(work, task, binding, free, true) shouldBe Right(work)
      val retainedWork = WorkflowAiDispatch._retained_work_c(work, Some(WorkflowAiThinkingPolicy.ThinkingModel.StrategicDesign)).toOption.get
      val wire = WorkflowAiDispatch.advisoryWireFields(retainedWork).toMap
      wire("workPurpose").asString shouldBe Some("step-strategy")
      wire("executionClass").asString shouldBe Some("deep-thinking")
      wire("independenceRequired").asBoolean shouldBe Some(false)
      wire("requestedModel").asString shouldBe Some("gpt-6-astra")
      WorkflowAiDispatch.advisoryPreflight(work.copy(requestedModel = Some("other")), task, binding, free, true).isLeft shouldBe true
      WorkflowAiDispatch.advisoryPreflight(work, task, binding, free.copy(verified = false), true).isLeft shouldBe true
      WorkflowAiDispatch.advisoryPreflight(work, task, binding.copy(candidate = Candidate("head", "other")), free, true).isLeft shouldBe true
      val preflight = io.circe.Json.obj("attempt_id" -> io.circe.Json.fromString("p"),
        "disposition" -> io.circe.Json.fromString("declined"), "reason" -> io.circe.Json.fromString("unavailable"))
      val active = io.circe.Json.obj("attempt_id" -> io.circe.Json.fromString("a"),
        "disposition" -> io.circe.Json.fromString("completed"))
      def routes(first: io.circe.Json): Map[String, String] = Map("ai.task.route_attempts" -> io.circe.Json.obj(
        "active_attempt_id" -> io.circe.Json.fromString("a"), "attempts" -> io.circe.Json.arr(first, active)).noSpaces)
      GoalPhaseApiReview.advisoryNoEarlierEffect(routes(preflight)) shouldBe true
      GoalPhaseApiReview.advisoryNoEarlierEffect(routes(preflight.mapObject(_.add("disposition", io.circe.Json.fromString("uncertain"))))) shouldBe false
      GoalPhaseApiReview.advisoryNoEarlierEffect(routes(preflight.mapObject(_.add("dispatch_selection", io.circe.Json.obj())))) shouldBe false
      val d = WorkflowAiDispatch
      d.preparationCodesNotDispatched(Vector("ai.task.generic.preparation", d.preparationNoSendCode,
        "ai.dispatch.adapter")) shouldBe true
      d.preparationCodesNotDispatched(Vector("ai.task.generic.preparation", "ai.dispatch.adapter")) shouldBe false
      val noSend = io.circe.Json.obj("attempt_id" -> io.circe.Json.fromString("route-1"),
        "route" -> io.circe.Json.fromString("openai-daily"), "disposition" -> io.circe.Json.fromString("declined"),
        "reason" -> io.circe.Json.fromString("quota"))
      def terminal(entry: io.circe.Json): Map[String, String] = Map("ai.task.route_attempts" -> io.circe.Json.obj(
        "schema_version" -> io.circe.Json.fromString("textus-ai.route-attempts.v1"),
        "request_id" -> io.circe.Json.fromString("attempt"), "work_identity" -> io.circe.Json.fromString("continuation"),
        "active_attempt_id" -> io.circe.Json.Null, "attempts" -> io.circe.Json.arr(entry)).noSpaces)
      val terminalFacts = terminal(noSend)
      d.advisoryTerminalDisposition(d.Disposition.Unavailable, terminalFacts, "attempt", "continuation") shouldBe "unavailable"
      d.advisoryTerminalDisposition(d.Disposition.ApiDeclined, terminalFacts, "attempt", "continuation") shouldBe "declined"
      d.advisoryTerminalDisposition(d.Disposition.ApiUncertain, terminalFacts, "attempt", "continuation") shouldBe "unknown"
      d.advisoryTerminalDisposition(d.Disposition.ApiDeclined, terminalFacts, "crossed", "continuation") shouldBe "unknown"
      val unknownSend = noSend.mapObject(_.add("dispatch_selection", io.circe.Json.obj()))
      d.advisoryTerminalDisposition(d.Disposition.ApiDeclined, terminal(unknownSend), "attempt", "continuation") shouldBe "unknown"
      val usage = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.settlement_status" -> "settled",
        "ai.usage.total_tokens" -> "150", "ai.usage.total_tokens_source" -> "observed", "ai.usage.cost_microunits" -> "0")
      val receipt = io.circe.Json.obj(usage.toVector.map { case (key, value) => key -> io.circe.Json.fromString(value) }*)
      val settled = noSend.mapObject(_.add("receipt", receipt).add("dispatch_selection", io.circe.Json.obj()))
      d.advisoryTerminalDisposition(d.Disposition.ApiDeclined, terminal(settled) ++ usage, "attempt", "continuation") shouldBe "declined"
      d.advisoryTerminalDisposition(d.Disposition.ApiDeclined, terminal(settled) ++ (usage - "ai.usage.settlement_status"),
        "attempt", "continuation") shouldBe "unknown"
    }
    "route only justified ambiguity with complete bound context and retain obligations" in {
      import WorkflowDevelopmentController.*
      val binding = ContextBinding(Candidate("head", "tree"), "component", "owner", "session", "plan", "step",
        "request", "continuation", "assessment", "sequence", "trigger", "scope", "revision")
      val evidence = "original evidence"
      val item = ContextItem("a", "criterion", "ref", GoalPhaseApiReview.diffDigest(evidence), true,
        ContextAvailability.Supplied, Some(evidence))
      val limits = ContextLimits(10000, 1000, 10000, 1000, 3, 30000, 30000, 0)
      val context = prepareContext(binding, Vector(item), limits)
      val key = FindingKey("owner", "namespace", "F-1")
      val blocker = Proposal(key, Disposition.CURRENT, Vector("required obligation"), "assessed", "evidenced",
        Vector("ref"), Vector.empty, Vector.empty, Vector(key), None)
      val ambiguous = blocker.copy(disposition = Disposition.UNDECIDED, rationale = Vector("optional ground absent or conflicting"))
      val check = RequiredObservation("test", "unsatisfied", Some("receipt"))
      val clear = Assessment(Vector(blocker), Vector.empty, Vector(check), Vector.empty, Vector.empty,
        evidenceIncomplete = false)
      assessmentRouting(clear, binding, null, None).route shouldBe AssessmentRoute.Deterministic
      val unclear = clear.copy(proposals = Vector(blocker, ambiguous))
      val routed = assessmentRouting(unclear, binding, context, Some("ambiguous intent"))
      routed.route shouldBe AssessmentRoute.Advisory
      routed.obligations shouldBe Vector(check)
      routed.proposals.head.disposition shouldBe Disposition.CURRENT
      assessmentRouting(unclear, binding, context, None).route shouldBe AssessmentRoute.DecisionNeeded
      assessmentRouting(unclear, binding.copy(candidate = Candidate("other", "tree")), context,
        Some("ambiguous intent")).route shouldBe AssessmentRoute.DecisionNeeded
      assessmentRouting(unclear.copy(disputedEdges = Vector(MissingEdge(key, key))), binding, context,
        Some("ambiguous intent")).route shouldBe AssessmentRoute.DecisionNeeded
      assessmentRouting(unclear.copy(evidenceIncomplete = true), binding, context,
        Some("ambiguous intent")).route shouldBe AssessmentRoute.DecisionNeeded
      val inventory = findingInventory(Vector.empty)
      val failed = clear.copy(proposals = Vector.empty)
      val retained = GoalPhaseRuntimeRepairControl.RequiredCheckEvidence(binding.candidate, binding.plan,
        "test", "unsatisfied", "receipt")
      projectAdvisoryAssessment(binding, inventory, failed, Set.empty, Vector(retained)).isLeft shouldBe true
      val checkFailed = failed.copy(requiredChecks = Vector(check.copy(scope = "check")))
      val projected = projectAdvisoryAssessment(binding, inventory, checkFailed, Set.empty, Vector(retained)).toOption.get
      projected.exists(i => i.id == "required:check:test" && i.content.exists(_.contains("unsatisfied"))) shouldBe true
      projected.exists(_.availability == ContextAvailability.Unavailable) shouldBe false
      projectAdvisoryAssessment(binding, inventory, checkFailed, Set.empty,
        Vector(retained.copy(candidate = Candidate("other", "tree")))).isLeft shouldBe true
      projectAdvisoryAssessment(binding, inventory, checkFailed, Set.empty,
        Vector(retained.copy(reference = "other"))).isLeft shouldBe true
      val missing = checkFailed.copy(requiredChecks = Vector(check.copy(scope = "check", status = "not-evaluated", reference = None)))
      projectAdvisoryAssessment(binding, inventory, missing, Set.empty, Vector.empty).toOption.get
        .exists(_.availability == ContextAvailability.Unavailable) shouldBe true
      projectAssessment(binding, inventory, checkFailed, Set.empty).toOption.get
        .exists(_.availability == ContextAvailability.Unavailable) shouldBe true
    }
    "capture issued selections and reject another same-tree review and receipt" in new GoalPhaseStepReviewRequestFixture {
      import WorkflowDevelopmentController.*
      import SplitPhaseExplicitPartitionFixture.take
      import io.circe.syntax.*
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.goldenport.protocol.Property
      import org.simplemodeling.textus.smworkflow.value as V
      import GoalPhaseNativeWork as W
      override protected def recoveryStrategyFixture: Boolean = true
      override protected def _recovery_plan = {
        val plan = super._recovery_plan
        val conditions = Vector(
          GoalPhaseAcceptanceBoundary.Condition("P23-04", "phase", true, "Bounded compact context"),
          GoalPhaseAcceptanceBoundary.Condition("P23-06", "phase", true, "Explicit missing evidence"),
          GoalPhaseAcceptanceBoundary.Condition("P23-09", "phase", true, "Unrelated phase condition"))
        plan.copy(steps = plan.steps.updated(0, plan.steps.head.copy(
          purpose = plan.steps.head.purpose + " Checklist: P23-04, P23-06.")),
          acceptance = Some(GoalPhaseAcceptanceBoundary.Adoption("Fixture usage", conditions)))
      }
      val root = new_review_root("assessment-owner-selection")
      review_episode(root, initialize = true) { e =>
        val session = e.start()
        val implement = e.advance(session)
        implement.work.map(_.kind) shouldBe Some("ImplementStep")
        e.complete(implement, "Candidate review content\n", "assessment-implementation")
        e.advance(session)
        val description = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, description.target, "Require independent review"))
        val review = e.advance(session)
        review.work.map(_.kind) shouldBe Some("ReviewStep")
        var first = Option.empty[GoalPhaseApiReview.IssuedAssessmentSelection]
        e.native.prepare(call => for {
          reference <- WorkflowRetainedWork.confirmedC(review.issuedWorkContext.get, call.core)
          issued <- GoalPhaseApiReview.captureAssessmentSelectionC(reference.resource, "review", call.core)
        } yield { first = Some(issued); () })

        // Ask the existing review owner for its ordinary scope follow-up: no new validation effect.
        var retained = Option.empty[WorkflowInteraction[W.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { retained = Some(value); () }))
        val work = retained.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[W.Request]].request
        val result = W.Result("decision-needed", "Review the complete issued scope", Vector.empty,
          reviewFollowup = Some(GoalPhaseReviewFollowup.Request("review-scope")))
        val reference = ContextReference("assessment-review-scope", "1")
        val reviewer = "fixture-independent-reviewer"
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(W.resultCodec.typeIdentity, result), reference, Vector.empty,
          ExecutionEvidence(Vector(reference), Some(reviewer)))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, order.input.get.value, completion)
          .flatMap(binding => call.evidenceC(NativeExternalEvidence.Purpose.GoalReview,
            ThreeWorkflowExternalEvidencePorts.key(reference.identity, "1"), reference, reviewer, binding)))
        val wire = io.circe.parser.parse(take(NativeWorkflowOperationInputFixture.goalWorkResult(result).toRecord().toJsonStringC)).toOption.get
        val raw = wire.mapObject(_.add("reviewFollowup", result.reviewFollowup.get.asJson))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
          Property("sessionId", session, None), Property("result", GoalPhaseNativeMetadata.record(raw), None),
          Property("resultReference", V.WorkflowArtifactReference(reference.identity, "1"), None),
          Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(reference.identity, "1")),
            Some(reviewer), None, None), None))).accepted shouldBe true
        val followup = e.advance(session)
        followup.work.map(_.kind) shouldBe Some("ReviewStep")
        followup.issuedWorkContext.get.continuationId should not be review.issuedWorkContext.get.continuationId
        val saved = e.retainedChecks(take(GoalPhaseStepReviewRequest.targetC(description.target)))
        e.native.prepare(call => for {
          ref <- WorkflowRetainedWork.confirmedC(followup.issuedWorkContext.get, call.core)
          second <- GoalPhaseApiReview.captureAssessmentSelectionC(ref.resource, "review", call.core)
        } yield {
          val original = first.get
          val criterionIds = original.request.collection.request.requirements.map(_.identity)
          criterionIds shouldBe Vector("P23-04", "P23-06")
          second.request.collection.request.requirements.map(_.identity) shouldBe criterionIds
          val selectedStep = review.work.get.selectedPlan.steps.find(_.identity == original.step).get
          val captured = review.work.get.selectedPlan.effectiveAcceptance
          GoalPhaseApiReview.assessmentConditionsC(selectedStep.copy(purpose = "Checklist: P23-04, UNKNOWN."), captured)
            .isSuccess shouldBe false
          GoalPhaseApiReview.assessmentConditionsC(selectedStep.copy(purpose = "Checklist: P23-04, ."), captured)
            .isSuccess shouldBe false
          second.candidate shouldBe original.candidate
          def binding(issued: GoalPhaseApiReview.IssuedAssessmentSelection) = ContextBinding(issued.candidate,
            issued.component, issued.owner, issued.session, issued.plan, issued.step, issued.continuation,
            issued.continuation, "assessment", "sequence", "trigger", "scope", issued.revision,
            issued.checksReceipt, issued.allowedChecks)
          val route = GoalPhaseBoundedContext.Budget(100000, 0, 100000, 100)
          val limits = ContextLimits(100000, 1000, 99000, 100, 3, 300000, 300000, 0)
          val inventory = findingInventory(Vector.empty)
          val assessment = Assessment(Vector.empty, Vector.empty, Vector.empty, Vector.empty, Vector.empty)
          def prepare(issued: GoalPhaseApiReview.IssuedAssessmentSelection, selectedBinding: ContextBinding,
              request: GoalPhaseBoundedContext.FirstRequest) =
            GoalPhaseApiReview.prepareAssessmentContext(issued, selectedBinding, issued.candidate, issued.selectionCandidate,
              request, "review", route, Vector.empty, limits, inventory, assessment, Set.empty)
          // The selection is read from the real issued ReviewStep. Finding and
          // ground facts below are controlled fixtures, not retained claims.
          val request = order.input.get.value
          val bound = binding(original)
          val issue = FindingKey("fixture", "review", "F-1")
          val occurrence = OccurrenceKey(original.checksReceipt, original.revision, "fixture-finding", None, None)
          val issueInventory = findingInventory(Vector(FindingEvidence(Some(issue), occurrence, Some(original.candidate),
            Some(original.plan), Some("medium"), Vector(original.checksReceipt), Vector.empty, Vector.empty)))
          val activeIssues = Set(occurrence)
          val requiredChecks = original.allowedChecks.map(id => RequiredObservation(id, "satisfied", Some(original.checksReceipt), "check"))
          val retainedChecks = original.allowedChecks.map(id => GoalPhaseRuntimeRepairControl.RequiredCheckEvidence(
            original.candidate, original.plan, id, "satisfied", original.checksReceipt))
          val findingAssessment = assessFindings(issueInventory, original.candidate, original.plan, activeIssues, Vector.empty, requiredChecks)
          val findingContext = GoalPhaseApiReview.prepareAssessmentContext(original, bound, original.candidate,
            original.selectionCandidate, original.request, original.instructions, route, Vector.empty, limits,
            issueInventory, findingAssessment, activeIssues, Some(retainedChecks))
          val facts = GoalPhaseStrategicTaskDesign.FindingStrategy(issueInventory, activeIssues, Vector.empty,
            requiredChecks, retainedChecks, bound, findingContext, Some("fixture ambiguity"), Some(original),
            Some(route), Vector.empty, Some(limits))
          if (findingContext.decision == ContextDecision.Ready &&
              original.allowedChecks.toSet == GoalPhaseStrategicTaskDesign.captureIssued(request).get.checks.toSet) {
            GoalPhaseStrategicTaskDesign.findingStrategyRoute(request, GoalPhaseStrategicTaskDesign.captureIssued(request).get,
              Some(facts)) shouldBe Right(Some(AssessmentRoute.Advisory))
            GoalPhaseStrategicTaskDesign.findingStrategyRoute(request, GoalPhaseStrategicTaskDesign.captureIssued(request).get,
              Some(facts.copy(selection = Some(second)))) shouldBe Right(Some(AssessmentRoute.DecisionNeeded))
          }
          prepare(second, binding(original), second.request).reason shouldBe "crossed-or-unavailable-selection"
          val own = prepare(second, binding(second), second.request)
          if (own.decision == ContextDecision.Refused) own.reason shouldBe "selection-unavailable-or-unclosable"
          else {
            own.decision shouldBe ContextDecision.Ready
            val packet = own.state.get.manifest.find(_.id == "selected-evidence").get.content.get
            packet should include ("P23-04")
            packet should include ("P23-06")
            packet should not include "P23-09"
            val smallerRoute = GoalPhaseBoundedContext.Budget(80000, 0, 70000, 100)
            val addition = ContextItem("follow-up", "criterion", "ref", GoalPhaseApiReview.diffDigest("more"), true,
              ContextAvailability.Available, None)
            val routeState = GoalPhaseApiReview.prepareAssessmentContext(second, binding(second), second.candidate,
              second.selectionCandidate, second.request, "review", smallerRoute, Vector(addition), limits,
              inventory, assessment, Set.empty).state.get
            routeState.limits.inputBytes shouldBe 80000L
            routeState.limits.inputTokens shouldBe 69900L
            val turn = ContextTurn("next", routeState.digest, Vector(addition.id),
              Vector(addition.copy(availability = ContextAvailability.Supplied, content = Some("more"))),
              4, Some(0), Some(0), Some(0), Some(0), Some(0), 0, 0, 0)
            val successor = advanceContext(routeState, binding(second), turn, routeState.limits).state.get
            successor.limits shouldBe routeState.limits
            val changedLimits = routeState.limits.copy(inputBytes = limits.inputBytes)
            advanceContext(routeState.copy(limits = changedLimits), binding(second), turn.copy(predecessor = routeState.digest),
              changedLimits).reason shouldBe "invalid-prior-state"
          }
          // The issued review and its selected validation are different retained revisions.
          val actual = saved.payload
          val control = WorkflowRetainedSnapshot.withGoalValidation(saved, call.core, review)
          val publicRef = control.retainedMaterials.find(_.fieldName == "validation").get.reference
          val validationRef = take(WorkflowRetainedSnapshot.fromPublicC(publicRef))
          validationRef.identity shouldBe original.checksReceipt
          validationRef.instanceRevision should not be original.revision
          val selectedCheck = original.allowedChecks.head
          val expected = WorkflowRetainedSnapshot.AssessmentValidationBinding(validationRef,
            actual.candidate.head, actual.candidate.tree, actual.step, actual.sourceRevision, selectedCheck)
          val range = V.WorkflowRetainedCaptureRange(selectedCheck, "stdout", 0L, 1, None)
          val capture = take(WorkflowRetainedSnapshot.readAssessmentRangeC(publicRef.resource, expected, range, 1, call.core))
          val bytes = java.util.Base64.getDecoder.decode(capture.hcursor.get[String]("contentBase64").toOption.get)
          val content = new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
          val item = ContextItem("issued-range", "criterion",
            GoalPhaseApiReview.assessmentRangeLocator(publicRef.resource, range),
            GoalPhaseApiReview.diffDigest(content), true, ContextAvailability.Available, None)
          val connected = GoalPhaseApiReview.prepareAssessmentContext(original, binding(original), original.candidate,
            original.selectionCandidate, original.request, "review", route, Vector(item), limits,
            inventory, assessment, Set.empty).state.get
          val collected = take(GoalPhaseApiReview.collectAssessmentRangeC(connected, connected.digest, "read", item.id,
            publicRef.resource, expected, range, call.core))
          collected.decision shouldBe ContextDecision.Ready
          val crossed = expected.copy(reference = validationRef.copy(identity = validationRef.identity + "-other"))
          GoalPhaseApiReview.collectAssessmentRangeC(connected, connected.digest, "crossed", item.id,
            publicRef.resource, crossed, range, call.core).isSuccess shouldBe false
          GoalPhaseApiReview.collectAssessmentRangeC(connected, connected.digest, "stale", item.id,
            publicRef.resource, expected.copy(candidateHead = "stale"), range, call.core).isSuccess shouldBe false
          val check = second.request.collection.items.find(_.identity.startsWith("check:")).get
          val foreignCheck = check.copy(identity = check.identity + "-foreign-receipt")
          val crossedReceipt = second.request.copy(collection = second.request.collection.copy(
            items = second.request.collection.items.map(item => if (item == check) foreignCheck else item)))
          prepare(second, binding(second), crossedReceipt).reason shouldBe "crossed-or-unavailable-selection"
          ()
        })
      }
    }

    "charge instructions on every successor and enforce the frozen route limit" in {
      import WorkflowDevelopmentController.*
      val binding = ContextBinding(Candidate("head", "tree"), "component", "owner", "session", "plan", "step",
        "request", "continuation", "assessment", "sequence", "trigger", "scope", "revision")
      val instructions = "指示" * 80
      val text = "evidence"
      val available = ContextItem("a", "criterion", "ref", GoalPhaseApiReview.diffDigest(text), true,
        ContextAvailability.Available, None)
      val generous = ContextLimits(10000, 1000, 10000, 1000, 3, 30000, 30000, 0)
      val base = prepareContext(binding, Vector(available), generous, instructions).state.get
      val turn = ContextTurn("turn", base.digest, Vector("a"),
        Vector(available.copy(availability = ContextAvailability.Supplied, content = Some(text))),
        text.length.toLong, Some(0), Some(0), Some(0), Some(0), Some(0), 0, 0, 0)
      val next = advanceContext(base, binding, turn, generous).state.get
      val exact = contextInputBytes(instructions, next.encoded)
      val route = generous.copy(inputBytes = exact)
      val routeState = prepareContext(binding, Vector(available), route, instructions).state.get
      advanceContext(routeState, binding, turn.copy(predecessor = routeState.digest), route).decision shouldBe ContextDecision.Ready
      val small = route.copy(inputBytes = exact - 1)
      val smallState = prepareContext(binding, Vector(available), small, instructions).state.get
      advanceContext(smallState, binding, turn.copy(predecessor = smallState.digest), small).reason shouldBe "aggregate-or-turn-limit-exceeded"
      next.usage.preparedBytes shouldBe base.usage.preparedBytes + exact
      advanceContext(routeState.copy(instructions = "changed"), binding,
        turn.copy(predecessor = routeState.digest), route).reason shouldBe "invalid-prior-state"
    }

    "preserve a bound failed check as evidence while keeping its obligation open" in {
      import WorkflowDevelopmentController.*
      val binding = ContextBinding(Candidate("head", "tree"), "component", "GoalPhaseWorkflow", "session",
        "plan", "step", "request", "continuation", "assessment", "sequence", "trigger", "scope", "revision")
      val inventory = findingInventory(Vector.empty)
      val assessment = Assessment(Vector.empty, Vector.empty,
        Vector(RequiredObservation("compile", "unsatisfied", Some("validation-reference"), "check")),
        Vector.empty, Vector("required check failed or unevaluated"))
      val rows = projectAssessment(binding, inventory, assessment, Set.empty).toOption.get
      val check = rows.find(_.id == "required:check:compile").get
      check.availability shouldBe ContextAvailability.Supplied
      check.content.get should include ("unsatisfied")
      check.content.get should include ("validation-reference")
      rows.find(_.id == "unresolved-required:check:compile").get.availability shouldBe ContextAvailability.Unavailable
    }

    "advance from the exact predecessor, refuse stale and crossed evidence, and retain unknown usage" in {
      import WorkflowDevelopmentController.*
      val binding = ContextBinding(Candidate("head", "tree"), "component", "GoalPhaseWorkflow", "session",
        "plan", "step", "request", "continuation", "assessment", "sequence", "trigger", "scope", "revision")
      val limits = ContextLimits(10000, 1000, 10000, 1000, 3, 30000, 30000, 20)
      def item(id: String, value: String, state: ContextAvailability) = ContextItem(id, "criterion", "ref-" + id,
        GoalPhaseApiReview.diffDigest(value), true, state,
        Option.when(state == ContextAvailability.Supplied)(value))
      val a = item("a", "first", ContextAvailability.Available)
      val b = item("b", "second", ContextAvailability.Available)
      val initial = prepareContext(binding, Vector(b, a), limits)
      initial.decision shouldBe ContextDecision.Requesting
      val s0 = initial.state.get
      prepareContext(binding, Vector(a, b), limits).state.get.encoded shouldBe s0.encoded
      val turn1 = ContextTurn("turn-1", s0.digest, Vector("a"),
        Vector(item("a", "first", ContextAvailability.Supplied)), 5, Some(0), Some(0), Some(0), Some(0), Some(0), 10, 10, 0)
      val r1 = advanceContext(s0, binding, turn1, limits)
      r1.decision shouldBe ContextDecision.Requesting
      val s1 = r1.state.get
      val encodedSize = s1.encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong
      val observed = turn1.copy(sentBytes = Some(encodedSize), inputTokens = Some(500L))
      val observedState = advanceContext(s0, binding, observed, limits).state.get
      observedState.usage.inputTokens shouldBe Some(500L)
      observedState.usage.reservedInputTokens should be >= 500L
      val tightTokens = limits.copy(totalTokens = s0.usage.estimatedInputTokens + 100L)
      val tokenState = prepareContext(binding, Vector(a, b), tightTokens).state.get
      val costly = observed.copy(predecessor = tokenState.digest, inputTokens = Some(tightTokens.totalTokens + 1L))
      advanceContext(tokenState, binding, costly, tightTokens).reason shouldBe "aggregate-or-turn-limit-exceeded"
      advanceContext(s1, binding, turn1, limits).state.get shouldBe s1
      val turn2 = ContextTurn("turn-2", s1.digest, Vector("b"),
        Vector(item("b", "second", ContextAvailability.Supplied)), 6, None, None, None, None, None, 10, 10, 1)
      val r2 = advanceContext(s1, binding, turn2, limits)
      r2.decision shouldBe ContextDecision.Ready
      r2.state.get.usage.sentBytes shouldBe None
      r2.state.get.usage.reservedCostMicros shouldBe 1L
      advanceContext(r2.state.get, binding, turn1, limits).reason shouldBe "conflicting-or-stale-replay"
      advanceContext(s1, binding.copy(candidate = Candidate("other", "tree")), turn2, limits).reason shouldBe "invalid-or-crossed-context"
      advanceContext(s1, binding, turn2.copy(predecessor = s0.digest), limits).reason shouldBe "stale-predecessor"
      advanceContext(s1, binding, turn2.copy(supplied = Vector(item("b", "wrong", ContextAvailability.Supplied))), limits).reason shouldBe "unauthorized-or-conflicting-evidence"
      advanceContext(s1, binding, turn2, limits.copy(totalBytes = s1.usage.preparedBytes)).reason shouldBe "invalid-or-crossed-context"
      val tight = limits.copy(totalBytes = s0.usage.preparedBytes + 1)
      val tightState = prepareContext(binding, Vector(a, b), tight).state.get
      advanceContext(tightState, binding, turn1.copy(predecessor = tightState.digest), tight).reason shouldBe "aggregate-or-turn-limit-exceeded"
      prepareContext(binding, Vector(a.copy(availability = ContextAvailability.Unavailable)), limits).decision shouldBe ContextDecision.Refused
    }
  }

  "Shared repair admission" should {
    "retain admitted review occurrences through native completion and two reopenings" in new GoalPhaseStepReviewRequestFixture {
      import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      val root = new_review_root("finding-native-replay")
      var session = ""
      var initial = Option.empty[GoalPhaseOrderedProgression.State]
      var submittedReference = ""
      var expectedIds = Vector.empty[String]
      var historySize = 0
      var executions = Vector.empty[Long]

      def submit(e: ReviewEpisode, request: V.GoalPhaseAdvanceResult,
        make: GoalPhaseNativeWork.Request => GoalPhaseNativeWork.Result, name: String): Unit = {
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(request.sessionId)).map(x => { assigned = Some(x); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        val reference = ContextReference(name, "1")
        val result = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, make(input)), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, result).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(name, "1"),
            reference, "fixture-independent-reviewer", binding)))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
          take(NativeWorkflowOperationInputFixture.submissionC(result))).accepted shouldBe true
      }
      def reconstructed(e: ReviewEpisode): GoalPhaseOrderedProgression.State = {
        val composition = take(ThreeWorkflowRuntimeParameters.decodeC(
          ComponentCreate(e.native.owner, ComponentOrigin.Builtin), e.native.component.initializationParameters, e.native.actor))
        val catalog = take(GoalPhaseRuntimeCatalog.loadC())
        val port = take(GoalPhaseNativeWorkContinuation.bindC(composition.goal, catalog.definition))
        var state = Option.empty[GoalPhaseOrderedProgression.State]
        e.native.prepare(call => for {
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, composition.goal.configuration, Vector(catalog.definition),
            composition.goal.instances, composition.goal.continuations)
          reader <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
          retained <- reader.loadRetainedC(GoalPhaseNativeRun.reference(session))(using call.core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Goal start is absent")))
          native = GoalPhaseNativeRun.Session(storage, retained, retained.receipt.payload.value.participantIdentity, retained.current)
          value <- port.reconstructedControllerC(native, call.core)
        } yield { state = Some(value); () })
        state.getOrElse(fail("Native review controller reconstruction returned no state"))
      }
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        implementation.work.map(_.kind) shouldBe Some("ImplementStep")
        e.complete(implementation, "Original review candidate\n", "inventory-implementation")
        e.advance(session)
        val description = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, description.target, "Require independent review"))
        val first = e.advance(session)
        submit(e, first, _ => GoalPhaseNativeWork.Result("repair", "Two prior defects",
          Vector("Prior recurring defect", "Prior resolved defect")), "inventory-first-report")
        val repair = e.advance(session)
        e.complete(repair, "Repaired review candidate\n", "inventory-repair")
        val review = e.advance(session)
        submit(e, review, input => {
          val ids = input.issues.get.issues.filter(i => i.source == "REVIEW" && i.step == input.stepIdentity.get).map(_.identity)
          ids.size shouldBe 2
          expectedIds = ids
          val dispositions = Vector(
            GoalPhaseFixIssues.Disposition(ids(1), "RESOLVED", "The second prior defect was corrected", None),
            GoalPhaseFixIssues.Disposition(ids(0), "RECURRING", "The first prior defect remains", Some(2)))
          val ancillary = GoalPhaseFindingRecording.Observation("ancillary-hygiene", "HYGIENE", "Separate work", "Unrelated observation")
          GoalPhaseNativeWork.Result("repair", "Recurring and newly observed defects",
            Vector("Equal wording", "Prior recurring defect", "Equal wording"),
            issueReport = Some(GoalPhaseFixIssues.Report(dispositions)),
            reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector(ancillary))))
        }, "inventory-second-report")
        submittedReference = "inventory-second-report"
        initial = Some(reconstructed(e))
        val report = initial.get.ownerFindingEvidence.collect { case x: GoalPhaseOrderedProgression.ReviewFindingEvidence
          if x.reference == submittedReference => x }.last
        report.occurrences.get.map(_.ordinal) shouldBe Vector(1, 2, 3)
        report.occurrences.get(1).issueIdentity shouldBe Some(expectedIds(0))
        report.occurrences.get.flatMap(_.issueIdentity).distinct.size shouldBe 3
        report.occurrences.get.flatMap(_.issueIdentity) should not contain expectedIds(1)
        report.observationIdentities shouldBe Some(Vector("ancillary-hygiene"))
        historySize = e.current(session).history.size
        executions = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val state = reconstructed(e)
        state.findingInventory shouldBe initial.get.findingInventory
        state.ownerFindingEvidence shouldBe initial.get.ownerFindingEvidence
        state.stage shouldBe initial.get.stage
        state.generation shouldBe initial.get.generation
        state.plan shouldBe initial.get.plan
        state.cursor shouldBe initial.get.cursor
        state.base shouldBe initial.get.base
        state.candidate shouldBe initial.get.candidate
        state.candidateParent shouldBe initial.get.candidateParent
        state.completed shouldBe initial.get.completed
        state.repairs shouldBe initial.get.repairs
        state.ordinaryRepairs shouldBe initial.get.ordinaryRepairs
        state.pendingRepair shouldBe initial.get.pendingRepair
        state.repairDirective shouldBe initial.get.repairDirective
        state.repairObservations shouldBe initial.get.repairObservations
        state.checksReceipt shouldBe initial.get.checksReceipt
        state.reviewEvidence shouldBe initial.get.reviewEvidence
        e.current(session).history.size shouldBe historySize
        review_executions(root) shouldBe executions
      }}
    }
    "hold an attested Repair-frontier alternative without a runner across repeated public readback" in new GoalPhaseStepReviewRequestFixture {
      import io.circe.syntax.*
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.goldenport.protocol.Property
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      val root = new_review_root("advisory-repair-no-runner")
      var session = ""
      var firstWait = Option.empty[V.GoalPhaseAdvanceResult]
      var history = 0
      var checks = Vector.empty[Long]
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        e.complete(implementation, "Candidate review content\n", "advisory-owner-implementation")
        e.advance(session)
        val description = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, description.target, "Require independent review"))
        val review = e.advance(session)
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { assigned = Some(value); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        val receipt = input.checksReceipt.get
        val reference = ContextReference("advisory-owner-review", "1")
        val first = GoalPhaseNativeWork.AdvisoryApproach(1, "update-call-site", "Change the call", "Keep behavior",
          Vector("value.txt"), reference.identity, receipt)
        val alternatives = GoalPhaseNativeWork.AdvisoryApproaches(Vector(first,
          first.copy(kind = "update-definition", action = "Change the definition")))
        val selection = GoalPhaseNativeWork.AdvisorySelection(Vector(1), Vector(reference.identity, receipt),
          "Two candidate approaches", Some(alternatives))
        val result = GoalPhaseNativeWork.Result("repair", "Repair one issue", Vector("The source is incorrect"),
          advisorySelection = Some(selection))
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, completion).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, "1"),
            reference, "fixture-independent-reviewer", binding)))
        val resultWire = io.circe.parser.parse(take(NativeWorkflowOperationInputFixture.goalWorkResult(result).toRecord().toJsonStringC)).toOption.get
          .mapObject(_.add("advisorySelection", selection.asJson))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
          Property("sessionId", session, None), Property("result", GoalPhaseNativeMetadata.record(resultWire), None),
          Property("resultReference", V.WorkflowArtifactReference(reference.identity, "1"), None),
          Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(reference.identity, "1")),
            Some("fixture-independent-reviewer"), None, None), None))).accepted shouldBe true
        val wait = e.advance(session)
        wait.kind shouldBe "Wait"
        firstWait = Some(wait)
        history = e.current(session).history.size
        checks = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val reread = e.advance(session)
        reread shouldBe firstWait.get
        reread.repairProgress shouldBe firstWait.get.repairProgress
        e.current(session).history.size shouldBe history
        review_executions(root) shouldBe checks
      }}
    }
    "retain a typed declined Repair-frontier advisory without a second send" in new GoalPhaseStepReviewRequestFixture {
      import io.circe.syntax.*
      import io.circe.Json
      import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
      import org.goldenport.cncf.context.ExecutionContext
      import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
      import org.goldenport.cncf.spi.ai.runner.*
      import org.goldenport.record.Record
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.goldenport.protocol.Property
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      val root = new_review_root("advisory-repair-declined")
      var calls = 0
      var session = ""
      var firstWait = Option.empty[V.GoalPhaseAdvanceResult]
      var history = 0
      var checks = Vector.empty[Long]
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        e.complete(implementation, "Candidate review content\n", "advisory-owner-implementation")
        e.advance(session)
        val description = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, description.target, "Require independent review"))
        val review = e.advance(session)
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { assigned = Some(value); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        val receipt = input.checksReceipt.get
        val reference = ContextReference("advisory-owner-review", "1")
        val first = GoalPhaseNativeWork.AdvisoryApproach(1, "update-call-site", "Change the call", "Keep behavior",
          Vector("value.txt"), reference.identity, receipt)
        val alternatives = GoalPhaseNativeWork.AdvisoryApproaches(Vector(first,
          first.copy(kind = "update-definition", action = "Change the definition")))
        val selection = GoalPhaseNativeWork.AdvisorySelection(Vector(1), Vector(reference.identity, receipt),
          "Two candidate approaches", Some(alternatives))
        val result = GoalPhaseNativeWork.Result("repair", "Repair one issue", Vector("The source is incorrect"),
          advisorySelection = Some(selection))
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, completion).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, "1"),
            reference, "fixture-independent-reviewer", binding)))
        val resultWire = io.circe.parser.parse(take(NativeWorkflowOperationInputFixture.goalWorkResult(result).toRecord().toJsonStringC)).toOption.get
          .mapObject(_.add("advisorySelection", selection.asJson))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
          Property("sessionId", session, None), Property("result", GoalPhaseNativeMetadata.record(resultWire), None),
          Property("resultReference", V.WorkflowArtifactReference(reference.identity, "1"), None),
          Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(reference.identity, "1")),
            Some("fixture-independent-reviewer"), None, None), None))).accepted shouldBe true
        val socket = new WorkflowAiDispatch.ProviderRoutingSocket
        val provider = ComponentId("org.example.AdvisoryOwnerFixture")
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected fixture generate")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected fixture chat")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            calls += 1
            val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
            val attempt = wire.get[String]("id").toOption.get
            val continuation = wire.get[String]("workIdentity").toOption.get
            val route = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
              "request_id" -> Json.fromString(attempt), "work_identity" -> Json.fromString(continuation),
              "active_attempt_id" -> Json.Null, "attempts" -> Json.arr(Json.obj(
                "attempt_id" -> Json.fromString("fixture-decline"), "route" -> Json.fromString("openai-daily"),
                "disposition" -> Json.fromString("declined"), "reason" -> Json.fromString("quota-unavailable"))))
            val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> attempt,
              "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.get,
              "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted",
              "ai.task.route_attempts" -> route.noSpaces) ++ wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)
            Consequence.success(AiRecordResponse(Record.empty, None, metadata))
          }
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.generic-dispatch.v1", WorkflowAiDispatch.phaseRoutingCapability), isDefault = true))))
        e.native.component.withPort(Component.Port.input(socket).orElse(e.native.component.port))
        val wait = e.advance(session)
        calls shouldBe 1
        wait.kind shouldBe "Wait"
        wait.message should include ("did not produce a usable selection")
        firstWait = Some(wait)
        history = e.current(session).history.size
        checks = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val reread = e.advance(session)
        reread shouldBe firstWait.get
        reread.repairProgress shouldBe firstWait.get.repairProgress
        e.current(session).history.size shouldBe history
        review_executions(root) shouldBe checks
        calls shouldBe 1
      }}
    }
    "issue the selected reserved repair once and recover the same native WorkOrder" in new GoalPhaseStepReviewRequestFixture {
      import io.circe.syntax.*
      import io.circe.Json
      import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
      import org.goldenport.cncf.context.ExecutionContext
      import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
      import org.goldenport.cncf.spi.ai.runner.*
      import org.goldenport.record.Record
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.goldenport.protocol.Property
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      override protected def _recovery_plan = super._recovery_plan.copy(repairLimit = 1)
      val root = new_review_root("advisory-repair-selected")
      var calls = 0
      var session = ""
      var firstwait = Option.empty[V.GoalPhaseAdvanceResult]
      var history = 0
      var checks = Vector.empty[Long]
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        e.complete(implementation, "Candidate review content\n", "advisory-owner-implementation")
        e.advance(session)
        val description = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, description.target, "Require independent review"))
        val review = e.advance(session)
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { assigned = Some(value); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        val receipt = input.checksReceipt.get
        val reference = ContextReference("advisory-owner-review", "1")
        val first = GoalPhaseNativeWork.AdvisoryApproach(1, "update-call-site", "Change the call", "Keep behavior",
          Vector("value.txt"), reference.identity, receipt)
        val alternatives = GoalPhaseNativeWork.AdvisoryApproaches(Vector(first,
          first.copy(kind = "update-definition", action = "Change the definition")))
        val selection = GoalPhaseNativeWork.AdvisorySelection(Vector(1), Vector(reference.identity, receipt),
          "Two candidate approaches", Some(alternatives))
        val result = GoalPhaseNativeWork.Result("repair", "Repair one issue", Vector("The source is incorrect"),
          advisorySelection = Some(selection))
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, completion).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, "1"),
            reference, "fixture-independent-reviewer", binding)))
        val resultwire = io.circe.parser.parse(take(NativeWorkflowOperationInputFixture.goalWorkResult(result).toRecord().toJsonStringC)).toOption.get
          .mapObject(_.add("advisorySelection", selection.asJson))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
          Property("sessionId", session, None), Property("result", GoalPhaseNativeMetadata.record(resultwire), None),
          Property("resultReference", V.WorkflowArtifactReference(reference.identity, "1"), None),
          Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(reference.identity, "1")),
            Some("fixture-independent-reviewer"), None, None), None))).accepted shouldBe true
        val socket = new WorkflowAiDispatch.ProviderRoutingSocket
        val provider = ComponentId("org.example.AdvisoryOwnerFixture")
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected fixture generate")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected fixture chat")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            calls += 1
            val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
            val attempt = wire.get[String]("id").toOption.get
            val continuation = wire.get[String]("workIdentity").toOption.get
            val prompt = take(request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
              .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get())
            val packet = io.circe.parser.parse(prompt.linesIterator.toVector.last).toOption.get.hcursor
            val binding = packet.downField("binding")
            val baseline = binding.downField("progressBaseline")
            val checks = binding.get[Vector[String]]("mandatoryChecks").toOption.get
            val selected = binding.get[Vector[Json]]("candidates").toOption.get.head.hcursor
            val proposal = Json.obj(
              "bindingDigest" -> packet.downField("bindingDigest").focus.get,
              "approachId" -> Json.fromString("selected-call"),
              "instructions" -> selected.downField("action").focus.get,
              "rationale" -> Json.fromString("Repair the call"), "cause" -> Json.fromString("Call is incorrect"),
              "priorComparison" -> Json.fromString("This changes the call"),
              "findings" -> binding.downField("findings").focus.get,
              "evidenceReferences" -> binding.downField("evidenceReferences").focus.get,
              "checks" -> Json.fromValues(checks.map(Json.fromString)),
              "paths" -> selected.downField("affectedPaths").focus.get,
              "dependencies" -> binding.downField("dependencies").focus.get, "openQuestions" -> Json.arr(),
              "progress" -> Json.obj("check" -> Json.fromString(checks.head),
                "measure" -> Json.fromString("open-review-findings"),
                "baseline" -> Json.fromInt(binding.get[Vector[String]]("findings").toOption.get.size),
                "target" -> Json.fromInt(binding.get[Vector[String]]("findings").toOption.get.size - 1),
                "direction" -> Json.fromString("decrease"), "noNewMandatoryRegressions" -> Json.True,
                "evidenceReference" -> baseline.downField("evidenceReference").focus.get),
              "presentation" -> Json.obj("cause" -> Json.fromString("原因を確認"),
                "choice" -> Json.fromString("呼び出しを修正"), "consequences" -> Json.fromString("影響を確認"),
                "uncertainty" -> Json.fromString("不確実性"), "nextVerification" -> Json.fromString("次に検証")))
            val receipt = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
              "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.settlement_status" -> "settled",
              "ai.usage.total_tokens" -> "150", "ai.usage.total_tokens_source" -> "observed")
            val route = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
              "request_id" -> Json.fromString(attempt), "work_identity" -> Json.fromString(continuation),
              "active_attempt_id" -> Json.fromString("fixture-completed"), "attempts" -> Json.arr(Json.obj(
                "attempt_id" -> Json.fromString("fixture-completed"), "route" -> Json.fromString("openai-daily"),
                "disposition" -> Json.fromString("completed"),
                "receipt" -> Json.obj(receipt.toVector.map { case (key, value) => key -> Json.fromString(value) }*))))
            val metadata = receipt ++ Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> attempt,
              "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.get,
              "ai.task.disposition" -> "api-completed", "ai.task.route_attempts" -> route.noSpaces) ++
              wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)
            val record = new org.goldenport.record.io.RecordDecoder().json(
              Json.obj("proposalJson" -> Json.fromString(proposal.noSpaces)).noSpaces).toOption.get
            Consequence.success(AiRecordResponse(record, Some("gpt-6-astra"), metadata))
          }
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.generic-dispatch.v1", WorkflowAiDispatch.phaseRoutingCapability), isDefault = true))))
        e.native.component.withPort(Component.Port.input(socket).orElse(e.native.component.port))
        val issued = e.advance(session)
        calls shouldBe 1
        issued.work.map(_.kind) shouldBe Some("RepairStep")
        var actual = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { actual = Some(value); () }))
        val selectedorder = actual.get.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val selectedinput = selectedorder.input.get.value
        selectedinput.repairDirective.get.reason should include ("Change the call")
        selectedinput.repairDirective.get.reason should not include "Change the definition"
        selectedinput.purpose should include ("Change the call")
        selectedinput.purpose should not include "Change the definition"
        selectedinput.generation shouldBe input.generation + 1
        selectedinput.repairProgress.get.automaticCount shouldBe input.repairProgress.get.automaticCount + 1
        selectedinput.repairProgress.get.ordinaryCount shouldBe input.repairProgress.get.ordinaryCount + 1
        selectedinput.repairProgress.get.automaticCount shouldBe 1
        firstwait = Some(issued)
        history = e.current(session).history.size
        checks = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val reread = e.advance(session)
        reread shouldBe firstwait.get
        reread.repairProgress shouldBe firstwait.get.repairProgress
        e.current(session).history.size shouldBe history
        review_executions(root) shouldBe checks
        calls shouldBe 1
      }}
      review_episode(root) { e =>
        e.complete(firstwait.get, "Candidate review content\n", "selected-no-change")
        val stopped = e.advance(session)
        stopped.kind shouldBe "Wait"
        stopped.message should include ("no changed candidate")
        review_executions(root) shouldBe checks
        calls shouldBe 1
      }
    }
    "retain a typed unknown Repair-frontier advisory without a second send" in new GoalPhaseStepReviewRequestFixture {
      import io.circe.syntax.*
      import io.circe.Json
      import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
      import org.goldenport.cncf.context.ExecutionContext
      import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
      import org.goldenport.cncf.spi.ai.runner.*
      import org.goldenport.record.Record
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.goldenport.protocol.Property
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      val root = new_review_root("advisory-repair-unknown")
      var calls = 0
      var session = ""
      var firstWait = Option.empty[V.GoalPhaseAdvanceResult]
      var history = 0
      var checks = Vector.empty[Long]
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        e.complete(implementation, "Candidate review content\n", "advisory-owner-implementation")
        e.advance(session)
        val description = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, description.target, "Require independent review"))
        val review = e.advance(session)
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { assigned = Some(value); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        val receipt = input.checksReceipt.get
        val reference = ContextReference("advisory-owner-review", "1")
        val first = GoalPhaseNativeWork.AdvisoryApproach(1, "update-call-site", "Change the call", "Keep behavior",
          Vector("value.txt"), reference.identity, receipt)
        val alternatives = GoalPhaseNativeWork.AdvisoryApproaches(Vector(first,
          first.copy(kind = "update-definition", action = "Change the definition")))
        val selection = GoalPhaseNativeWork.AdvisorySelection(Vector(1), Vector(reference.identity, receipt),
          "Two candidate approaches", Some(alternatives))
        val result = GoalPhaseNativeWork.Result("repair", "Repair one issue", Vector("The source is incorrect"),
          advisorySelection = Some(selection))
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, completion).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, "1"),
            reference, "fixture-independent-reviewer", binding)))
        val resultWire = io.circe.parser.parse(take(NativeWorkflowOperationInputFixture.goalWorkResult(result).toRecord().toJsonStringC)).toOption.get
          .mapObject(_.add("advisorySelection", selection.asJson))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult", List(
          Property("sessionId", session, None), Property("result", GoalPhaseNativeMetadata.record(resultWire), None),
          Property("resultReference", V.WorkflowArtifactReference(reference.identity, "1"), None),
          Property("executionEvidence", V.WorkflowExecutionEvidence(Vector(V.WorkflowArtifactReference(reference.identity, "1")),
            Some("fixture-independent-reviewer"), None, None), None))).accepted shouldBe true
        val socket = new WorkflowAiDispatch.ProviderRoutingSocket
        val provider = ComponentId("org.example.AdvisoryOwnerFixture")
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected fixture generate")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected fixture chat")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            calls += 1
            Consequence.operationInvalid("Fixture response lost after invocation")
          }
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.generic-dispatch.v1", WorkflowAiDispatch.phaseRoutingCapability), isDefault = true))))
        e.native.component.withPort(Component.Port.input(socket).orElse(e.native.component.port))
        val wait = e.advance(session)
        calls shouldBe 1
        wait.kind shouldBe "Wait"
        wait.message should include ("UNKNOWN")
        firstWait = Some(wait)
        history = e.current(session).history.size
        checks = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val reread = e.advance(session)
        reread shouldBe firstWait.get
        reread.repairProgress shouldBe firstWait.get.repairProgress
        e.current(session).history.size shouldBe history
        review_executions(root) shouldBe checks
        calls shouldBe 1
      }}
    }
    "reconstruct four actual Review observations before one bounded divergence advisory" in new GoalPhaseStepReviewRequestFixture {
      import io.circe.Json
      import io.circe.syntax.*
      import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
      import org.goldenport.cncf.context.ExecutionContext
      import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
      import org.goldenport.cncf.spi.ai.runner.*
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.goldenport.record.Record
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      override protected def _recovery_plan = {
        val plan = super._recovery_plan
        plan.copy(acceptance = Some(GoalPhaseAcceptanceBoundary.Adoption("Fixture obligations", Vector(
          GoalPhaseAcceptanceBoundary.Condition("P23-05", "phase", true, "Bounded advisory")))))
      }
      val root = new_review_root("advisory-four-review-divergence")
      var session = ""
      var calls = 0
      var issueA = Option.empty[String]
      var issueB = Option.empty[String]
      var snapshots = Vector.empty[(Vector[String], Vector[(String, String)])]
      var retainedWait = Option.empty[V.GoalPhaseAdvanceResult]
      var retainedHistory = 0
      var executions = Vector.empty[Long]
      def submit(e: ReviewEpisode, request: V.GoalPhaseAdvanceResult, names: Vector[String], index: Int): Unit = {
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { assigned = Some(value); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        val known = input.issues.toVector.flatMap(_.issues).filter(i => input.stepIdentity.contains(i.step) && i.source == "REVIEW")
        known.find(_.summary == "A").foreach(i => issueA = Some(i.identity))
        known.find(_.summary == "B").foreach(i => issueB = Some(i.identity))
        val dispositions = known.map { issue =>
          val position = names.indexOf(issue.summary)
          if (position >= 0) GoalPhaseFixIssues.Disposition(issue.identity, "RECURRING", "The original issue remains", Some(position + 1))
          else GoalPhaseFixIssues.Disposition(issue.identity, "RESOLVED", "This issue is absent from this review", None)
        }
        snapshots :+= names -> known.map(i => i.identity -> i.status)
        val report = Option.when(input.issues.nonEmpty)(GoalPhaseFixIssues.Report(dispositions))
        val sources = names.indices.map { index =>
          GoalPhasePurposeRepair.StepPurpose(index + 1, input.stepIdentity.get,
            "The selected Step retains this independently observed defect", Vector("value.txt")): GoalPhasePurposeRepair.Source
        }.toVector
        val result = GoalPhaseNativeWork.Result("repair", "Review observed defects", names, issueReport = report,
          repairFindingSources = Some(sources))
        val reference = ContextReference("divergence-review-" + index, "1")
        if (index == 4) {
          val projected = take(GoalPhaseFixIssues.completedAccumulatedC(input, result, reference.identity, Vector.empty)).get
          projected.issues.find(_.identity == issueB.get).map(_.status) shouldBe Some("REOPENED")
        }
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, completion).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, "1"),
            reference, "fixture-independent-reviewer", binding)))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
          take(NativeWorkflowOperationInputFixture.submissionC(completion))).accepted shouldBe true
      }
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        e.complete(implementation, "Initial divergence candidate\n", "divergence-initial")
        e.advance(session)
        val target = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, target.target, "Require independent review"))
        val socket = new WorkflowAiDispatch.ProviderRoutingSocket
        val provider = ComponentId("org.example.DivergenceOwnerFixture")
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected fixture generate")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected fixture chat")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            calls += 1
            val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
            val attempt = wire.get[String]("id").toOption.get
            val work = wire.get[String]("workIdentity").toOption.get
            val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
              "request_id" -> Json.fromString(attempt), "work_identity" -> Json.fromString(work),
              "active_attempt_id" -> Json.Null, "attempts" -> Json.arr(Json.obj(
                "attempt_id" -> Json.fromString("fixture-decline"), "route" -> Json.fromString("openai-daily"),
                "disposition" -> Json.fromString("declined"), "reason" -> Json.fromString("quota-unavailable"))))
            val metadata = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> attempt,
              "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.get,
              "ai.task.disposition" -> "api-declined", "ai.task.reason" -> "known-exhausted",
              "ai.task.route_attempts" -> routes.noSpaces) ++ wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)
            Consequence.success(AiRecordResponse(Record.empty, None, metadata))
          }
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.generic-dispatch.v1", WorkflowAiDispatch.phaseRoutingCapability), isDefault = true))))
        var review = e.advance(session)
        val sets = Vector(Vector("A"), Vector("A", "B"), Vector("A"), Vector("A", "B"))
        sets.zipWithIndex.foreach { case (findings, i) =>
          review.work.map(_.kind) shouldBe Some("ReviewStep")
          if (i == 3) {
            calls shouldBe 0
            e.native.component.withPort(Component.Port.input(socket).orElse(e.native.component.port))
          }
          submit(e, review, findings, i + 1)
          if (i < 3) {
            val repair = e.advance(session)
            repair.work.map(_.kind) shouldBe Some("RepairStep")
            e.complete(repair, "Divergence repair " + i + "\n", "divergence-repair-" + i)
            review = e.advance(session)
          }
        }
        snapshots.map(_._1) shouldBe sets
        issueA.nonEmpty shouldBe true
        issueB.nonEmpty shouldBe true
        snapshots(3)._2 should contain (issueB.get -> "RESOLVED")
        val wait = e.advance(session)
        calls shouldBe 1
        wait.kind shouldBe "Human"
        wait.work shouldBe None
        wait.human.get.rationale should include (
          GoalPhaseRuntimeRepairControl.version + ": oscillation; evidence=" +
            (1 to 4).map(i => "divergence-review-" + i).mkString(", "))
        wait.repairProgress.get.automaticCount shouldBe 3
        wait.repairProgress.get.ordinaryCount shouldBe 3
        wait.validation.nonEmpty shouldBe true
        retainedWait = Some(wait)
        retainedHistory = e.current(session).history.size
        executions = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val replay = e.advance(session)
        replay shouldBe retainedWait.get
        replay.repairProgress shouldBe retainedWait.get.repairProgress
        e.current(session).history.size shouldBe retainedHistory
        review_executions(root) shouldBe executions
        calls shouldBe 1
      }}
    }
    "admit and revalidate one selected alternative after four native reviews" in new GoalPhaseStepReviewRequestFixture {
      import io.circe.Json
      import io.circe.syntax.*
      import org.goldenport.cncf.component.{Component, ComponentId, ComponentInstanceId}
      import org.goldenport.cncf.context.ExecutionContext
      import org.goldenport.cncf.spi.{ResolvedSpiMember, SpiMemberMetadata}
      import org.goldenport.cncf.spi.ai.runner.*
      import org.goldenport.cncf.workflow.*
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
      import org.goldenport.record.Record
      import org.simplemodeling.textus.smworkflow.value as V
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      override protected def _recovery_plan = {
        val plan = super._recovery_plan
        plan.copy(repairLimit = 4, acceptance = Some(GoalPhaseAcceptanceBoundary.Adoption("Fixture obligations", Vector(
          GoalPhaseAcceptanceBoundary.Condition("P23-05", "phase", true, "Bounded advisory")))))
      }
      val root = new_review_root("advisory-four-review-selected")
      var session = ""
      var calls = 0
      var issueA = Option.empty[String]
      var issueB = Option.empty[String]
      var originalReview = Option.empty[GoalPhaseNativeWork.Request]
      var snapshots = Vector.empty[(Vector[String], Vector[(String, String)])]
      var selectedOrder = Option.empty[V.GoalPhaseAdvanceResult]
      var retainedHistory = 0
      var executions = Vector.empty[Long]
      def submit(e: ReviewEpisode, request: V.GoalPhaseAdvanceResult, names: Vector[String], index: Int): Unit = {
        var assigned = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { assigned = Some(value); () }))
        val work = assigned.get
        val order = work.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request
        val input = order.input.get.value
        if (index == 4) originalReview = Some(input)
        val known = input.issues.toVector.flatMap(_.issues).filter(i => input.stepIdentity.contains(i.step) && i.source == "REVIEW")
        known.find(_.summary == "A").foreach(i => issueA = Some(i.identity))
        known.find(_.summary == "B").foreach(i => issueB = Some(i.identity))
        val dispositions = known.map { issue =>
          val position = names.indexOf(issue.summary)
          if (position >= 0) GoalPhaseFixIssues.Disposition(issue.identity, "RECURRING", "The original issue remains", Some(position + 1))
          else GoalPhaseFixIssues.Disposition(issue.identity, "RESOLVED", "This issue is absent from this review", None)
        }
        snapshots :+= names -> known.map(i => i.identity -> i.status)
        val report = Option.when(input.issues.nonEmpty)(GoalPhaseFixIssues.Report(dispositions))
        val sources = names.indices.map { index =>
          GoalPhasePurposeRepair.StepPurpose(index + 1, input.stepIdentity.get,
            "The selected Step retains this independently observed defect", Vector("value.txt")): GoalPhasePurposeRepair.Source
        }.toVector
        val result = GoalPhaseNativeWork.Result("repair", "Review observed defects", names, issueReport = report,
          repairFindingSources = Some(sources))
        val reference = ContextReference("divergence-review-" + index, "1")
        if (index == 4) {
          val projected = take(GoalPhaseFixIssues.completedAccumulatedC(input, result, reference.identity, Vector.empty)).get
          projected.issues.find(_.identity == issueB.get).map(_.status) shouldBe Some("REOPENED")
        }
        val completion = ContinuationResult(work.handle, order.runId, order.continuationId, order.expectedRevision,
          order.context.snapshot, TypedValue(GoalPhaseNativeWork.resultCodec.typeIdentity, result), reference,
          Vector.empty, ExecutionEvidence(Vector(reference), Some("fixture-independent-reviewer")))
        e.native.prepare(call => ThreeWorkflowExternalEvidencePorts.goalReviewBindingC(call.core, input, completion).flatMap(binding =>
          call.evidenceC(NativeExternalEvidence.Purpose.GoalReview, ThreeWorkflowExternalEvidencePorts.key(reference.identity, "1"),
            reference, "fixture-independent-reviewer", binding)))
        e.native.invoke[V.GoalPhaseWorkSubmissionResult]("submitGoalPhaseWorkResult",
          take(NativeWorkflowOperationInputFixture.submissionC(completion))).accepted shouldBe true
      }
      review_episode(root, initialize = true) { e =>
        session = e.start()
        val implementation = e.advance(session)
        e.complete(implementation, "Initial divergence candidate\n", "divergence-initial")
        e.advance(session)
        val target = e.describe(session)
        e.request(V.GoalPhaseStepReviewRequestInput(session, target.target, "Require independent review"))
        val socket = new WorkflowAiDispatch.ProviderRoutingSocket
        val provider = ComponentId("org.example.DivergenceOwnerFixture")
        val runner = new AiRunner {
          def generate(request: AiGenerateRequest)(using ExecutionContext): Consequence[AiGenerateResponse] =
            Consequence.operationInvalid("Unexpected fixture generate")
          def chat(request: AiChatRequest)(using ExecutionContext): Consequence[AiChatResponse] =
            Consequence.operationInvalid("Unexpected fixture chat")
          def generateRecord(request: AiRecordRequest)(using ExecutionContext): Consequence[AiRecordResponse] = {
            calls += 1
            val wire = io.circe.parser.parse(request.metadata("ai.task.generic")).toOption.get.hcursor
            val attempt = wire.get[String]("id").toOption.get
            val work = wire.get[String]("workIdentity").toOption.get
            val prompt = take(request.properties.find(_.name == "textus-ai.generic-dispatch.encoder").get.value
              .asInstanceOf[java.util.function.Supplier[Consequence[String]]].get())
            val packet = io.circe.parser.parse(prompt.linesIterator.toVector.last).toOption.get.hcursor
            val binding = packet.downField("binding")
            val baseline = binding.downField("progressBaseline")
            val checks = binding.get[Vector[String]]("mandatoryChecks").toOption.get
            val proposal = Json.obj(
              "bindingDigest" -> packet.downField("bindingDigest").focus.get,
              "approachId" -> Json.fromString("owner-selected-boundary"),
              "instructions" -> Json.fromString("Correct the selected owner boundary"),
              "rationale" -> Json.fromString("Resolve the independently observed boundary"),
              "cause" -> Json.fromString("The boundary still fails"),
              "priorComparison" -> Json.fromString("Earlier changes did not correct the boundary"),
              "findings" -> binding.downField("findings").focus.get,
              "evidenceReferences" -> binding.downField("evidenceReferences").focus.get,
              "checks" -> Json.fromValues(checks.map(Json.fromString)),
              "paths" -> Json.arr(Json.fromString("value.txt")),
              "dependencies" -> binding.downField("dependencies").focus.get, "openQuestions" -> Json.arr(),
              "progress" -> Json.obj("check" -> Json.fromString(checks.head),
                "measure" -> Json.fromString("open-review-findings"),
                "baseline" -> Json.fromInt(binding.get[Vector[String]]("findings").toOption.get.size),
                "target" -> Json.fromInt(binding.get[Vector[String]]("findings").toOption.get.size - 1),
                "direction" -> Json.fromString("decrease"), "noNewMandatoryRegressions" -> Json.True,
                "evidenceReference" -> baseline.downField("evidenceReference").focus.get),
              "presentation" -> Json.obj("cause" -> Json.fromString("原因を確認"),
                "choice" -> Json.fromString("境界を修正"), "consequences" -> Json.fromString("影響を確認"),
                "uncertainty" -> Json.fromString("不確実性"), "nextVerification" -> Json.fromString("次に検証")))
            val receipt = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
              "ai.usage.reservation_basis" -> "verified-daily-reservation", "ai.usage.settlement_status" -> "settled",
              "ai.usage.total_tokens" -> "150", "ai.usage.total_tokens_source" -> "observed")
            val routes = Json.obj("schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
              "request_id" -> Json.fromString(attempt), "work_identity" -> Json.fromString(work),
              "active_attempt_id" -> Json.fromString("fixture-completed"), "attempts" -> Json.arr(Json.obj(
                "attempt_id" -> Json.fromString("fixture-completed"), "route" -> Json.fromString("openai-daily"),
                "disposition" -> Json.fromString("completed"),
                "receipt" -> Json.obj(receipt.toVector.map { case (key, value) => key -> Json.fromString(value) }*))))
            val metadata = receipt ++ Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> attempt,
              "ai.task.thinking_model" -> wire.get[String]("thinkingModel").toOption.get,
              "ai.task.disposition" -> "api-completed", "ai.task.route_attempts" -> routes.noSpaces) ++
              wire.get[String]("routingPolicy").toOption.map("ai.task.routing_policy" -> _)
            val record = new org.goldenport.record.io.RecordDecoder().json(
              Json.obj("proposalJson" -> Json.fromString(proposal.noSpaces)).noSpaces).toOption.get
            Consequence.success(AiRecordResponse(record, Some("gpt-6-astra"), metadata))
          }
        }
        socket.installSpiMembers(Vector(ResolvedSpiMember[AiRunner](runner,
          SpiMemberMetadata(socket.spiContract.name, provider.name, ComponentInstanceId.default(provider),
            capabilities = Set("textus-ai.generic-dispatch.v1", WorkflowAiDispatch.phaseRoutingCapability), isDefault = true))))
        var review = e.advance(session)
        val sets = Vector(Vector("A"), Vector("A", "B"), Vector("A"), Vector("A", "B"))
        sets.zipWithIndex.foreach { case (findings, i) =>
          review.work.map(_.kind) shouldBe Some("ReviewStep")
          if (i == 3) {
            calls shouldBe 0
            e.native.component.withPort(Component.Port.input(socket).orElse(e.native.component.port))
          }
          submit(e, review, findings, i + 1)
          if (i < 3) {
            val repair = e.advance(session)
            repair.work.map(_.kind) shouldBe Some("RepairStep")
            e.complete(repair, "Divergence repair " + i + "\n", "divergence-repair-" + i)
            review = e.advance(session)
          }
        }
        snapshots.map(_._1) shouldBe sets
        issueA.nonEmpty shouldBe true
        issueB.nonEmpty shouldBe true
        snapshots(3)._2 should contain (issueB.get -> "RESOLVED")
        val wait = e.advance(session)
        calls shouldBe 1
        wait.kind shouldBe "Human"
        wait.work shouldBe None
        wait.human.get.rationale should include (
          GoalPhaseRuntimeRepairControl.version + ": oscillation; evidence=" +
            (1 to 4).map(i => "divergence-review-" + i).mkString(", "))
        wait.repairProgress.get.automaticCount shouldBe 3
        wait.repairProgress.get.ordinaryCount shouldBe 3
        wait.validation.nonEmpty shouldBe true
        wait.human.get.choices should contain (GoalPhaseOrderedHumanDecision.authorizeSelectedRepairChoice)
        val answer = V.GoalPhaseOrderedDecisionAnswer("AuthorizeSelectedRepair", "Fixture selects the exact proposed repair")
        val reference = V.WorkflowArtifactReference("selected-owner-direction", "1")
        val evidence = V.WorkflowExecutionEvidence(Vector(reference), Some("participant"), None, None)
        e.native.prepare { call => for {
          prepared <- org.simplemodeling.textus.smworkflow.preparation.NativeHumanDecisionPreparation.goalC(
            wait.human.get.humanDecisionContext.get, answer, reference, evidence, "participant", "normal-development-host",
            call.executionContext.clock.instant().minusSeconds(60))
          stored <- NativeExternalEvidence.decodeStorageC(prepared.record.getString(NativeExternalEvidence.storageField).get)
          _ = {
            val evidence = stored.binding.hcursor.downField("humanAttestation").downField("question")
              .downField("source").downField("selectedRepairOffer").downField("attempt")
              .downField("outcome").downField("evidence")
            evidence.downField("metadata").get[String]("ai.usage.total_tokens").toOption shouldBe Some("150")
            evidence.downField("metadata").downField("ai.usage.totalTokens").focus shouldBe None
            evidence.downField("observation").get[String]("ai.usage.reservation_basis").toOption shouldBe
              Some("verified-daily-reservation")
          }
          _ <- call.createC("host_evidence", prepared.recordIdentity, prepared.record)
        } yield () }
        e.native.invoke[V.GoalPhaseOrderedDecisionSubmissionResult]("submitGoalPhaseOrderedDecision", List(
          org.goldenport.protocol.Property("sessionId", session, None),
          org.goldenport.protocol.Property("answer", answer, None),
          org.goldenport.protocol.Property("resultReference", reference, None),
          org.goldenport.protocol.Property("executionEvidence", evidence, None))).accepted shouldBe true
        val repair = e.advance(session)
        repair.work.map(_.kind) shouldBe Some("RepairStep")
        var issued = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { issued = Some(value); () }))
        val input = issued.get.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request.input.get.value
        input.purpose should include ("Correct the selected owner boundary")
        input.repairDirective.get.reason should include ("Correct the selected owner boundary")
        input.repairProgress.get.automaticCount shouldBe 4
        input.repairProgress.get.ordinaryCount shouldBe 4
        selectedOrder = Some(repair)
        retainedHistory = e.current(session).history.size
        executions = review_executions(root)
      }
      (1 to 2).foreach { _ => review_episode(root) { e =>
        val replay = e.advance(session)
        replay shouldBe selectedOrder.get
        replay.repairProgress shouldBe selectedOrder.get.repairProgress
        e.current(session).history.size shouldBe retainedHistory
        review_executions(root) shouldBe executions
        calls shouldBe 1
      }}
      review_episode(root) { e =>
        e.complete(selectedOrder.get, "Selected boundary corrected on new bytes\n", "selected-boundary-repair")
        val next = e.advance(session)
        next.work.map(_.kind) shouldBe Some("ReviewStep")
        next.validation.get.outcome shouldBe Some("passed")
        review_executions(root).size shouldBe executions.size + 1
        var rechecked = Option.empty[WorkflowInteraction[GoalPhaseNativeWork.Request, Nothing]]
        e.native.prepare(call => call.goalWorkC(InstanceIdentity(session)).map(value => { rechecked = Some(value); () }))
        val fresh = rechecked.get.current.asInstanceOf[WorkflowContinuation.WorkOrder[GoalPhaseNativeWork.Request]].request.input.get.value
        fresh.candidate.get.head shouldBe originalReview.get.candidate.get.head
        fresh.candidate.get.tree should not be originalReview.get.candidate.get.tree
        fresh.checksReceipt should not be originalReview.get.checksReceipt
        fresh.review.get.checks.map(_.identity) shouldBe originalReview.get.review.get.checks.map(_.identity)
        fresh.review.get.checks.foreach { receipt =>
          receipt.termination shouldBe "exited"
          receipt.exitCode shouldBe Some(0)
        }
        e.review(next, "accept", "selected-independent-review")
        val after = e.advance(session)
        after.kind should not be "Human"
        after.message should not include "promised progress"
        calls shouldBe 1
      }
    }
    "retain a native failed TestCompile sidecar through readback and reconstruction" in new GoalPhaseValidationRecoveryOperationFixture {
      import io.circe.Json
      import java.nio.file.{Files, Path}
      import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
      import SplitPhaseExplicitPartitionFixture.take
      override protected def recoveryStrategyFixture: Boolean = true
      override protected def _recovery_plan = {
        val plan = super._recovery_plan
        plan.copy(steps = plan.steps.map(_.copy(checks = Vector("test-compile"))), phaseChecks = Vector("test-compile"))
      }
      override protected def recoveryHost(root: Path): ThreeWorkflowRuntimeParameters.Definition = {
        val host = super.recoveryHost(root)
        val checks = Vector(GoalPhaseNativeValidation.Check("test-compile", 1, WorkflowSbtValidation.Kind.TestCompile))
        host.copy(goal = host.goal.copy(stepValidation = host.goal.stepValidation.copy(checks = checks),
          phaseValidation = host.goal.phaseValidation.copy(checks = checks)))
      }
      override protected def process_plan(root: Path, scenario: String, goal: ThreeWorkflowRuntimeParameters.Goal): Json = {
        val original = super.process_plan(root, scenario, goal)
        val programs = original.hcursor.get[Vector[Json]]("sbtPrograms").toOption.get.map(
          _.mapObject(_.add("operation", Json.fromString("test-compile"))))
        original.mapObject(_.add("sbtPrograms", Json.fromValues(programs)))
      }
      override protected def _prepare_sbt_build_(root: Path, scenario: String): Unit = {
        super._prepare_sbt_build_(root, scenario)
        val source = root.resolve("repository/src/test/scala/NativeTestCompileFailure.scala")
        Files.createDirectories(source.getParent)
        Files.writeString(source, "object NativeTestCompileFailure { val value: Int = \"not an int\" }\n")
      }
      override protected def _setup_commands_(root: Path, scenario: String): Vector[Vector[String]] = {
        val commands = super._setup_commands_(root, scenario)
        commands.patch(commands.indexWhere(_.contains("commit")), Vector(Vector("-C", root.resolve("repository").toString,
          "--literal-pathspecs", "add", "--", "src/test/scala/NativeTestCompileFailure.scala")), 0)
      }
      val root = freshRecoveryRoot("finding-native-testcompile")
      var session = ""
      var baseline = Option.empty[GoalPhaseOrderedProgression.State]
      var payload = Option.empty[GoalPhaseNativeValidation.Payload]
      var source = ""
      var historySize = 0
      var sbtExecutions = Vector.empty[Long]
      def reconstructed(e: RecoveryEpisode): GoalPhaseOrderedProgression.State = {
        val composition = take(ThreeWorkflowRuntimeParameters.decodeC(
          ComponentCreate(e.owner, ComponentOrigin.Builtin), e.component.initializationParameters, e.actor))
        val catalog = take(GoalPhaseRuntimeCatalog.loadC())
        val port = take(GoalPhaseNativeWorkContinuation.bindC(composition.goal, catalog.definition))
        var state = Option.empty[GoalPhaseOrderedProgression.State]
        e.prepare(call => for {
          storage <- WorkflowComponentStorage.bindC(ComponentCreate(call.core.component.get.subsystem.get, ComponentOrigin.Builtin),
            SmWorkflowComponent.componentId, composition.goal.configuration, Vector(catalog.definition),
            composition.goal.instances, composition.goal.continuations)
          reader <- storage.bindMechanicalC(GoalPhaseNativeRun.startOperation, GoalPhaseNativeRun.codec)
          retained <- reader.loadRetainedC(GoalPhaseNativeRun.reference(session))(using call.core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(Consequence.stateConflict("Specification Goal start is absent")))
          native = GoalPhaseNativeRun.Session(storage, retained, retained.receipt.payload.value.participantIdentity, retained.current)
          value <- port.reconstructedControllerC(native, call.core)
        } yield { state = Some(value); () })
        state.getOrElse(fail("Native validation controller reconstruction returned no state"))
      }
      withRecoveryEpisode(root, initialize = true) { e =>
        session = e.start().sessionId
        e.submitImplementation(e.advance(session)).accepted shouldBe true
        val repairRequest = e.advance(session)
        repairRequest.work.map(_.kind) shouldBe Some("RepairStep")
        val history = e.current(session).history
        val index = history.indexWhere(_.causation.value == "ordered-validation:check-intent-0")
        index should be > 0
        source = history(index - 1).revision.value.toString
        val savedValidation = e.retained(session, source, "validation").get
        val actual = savedValidation.payload
        e.prepare { call =>
          import WorkflowDevelopmentController.*
          import org.simplemodeling.textus.smworkflow.value as V
          val control = WorkflowRetainedSnapshot.withGoalValidation(savedValidation, call.core, repairRequest)
          val publicRef = control.retainedMaterials.find(_.fieldName == "validation").get.reference
          val resource = publicRef.resource
          val ranges = Vector(V.WorkflowRetainedCaptureRange("test-compile", "stdout", 0L, 1, None),
            V.WorkflowRetainedCaptureRange("test-compile", "stdout", 1L, 1, None))
          for {
            ref <- WorkflowRetainedSnapshot.fromPublicC(publicRef)
            expected = WorkflowRetainedSnapshot.AssessmentValidationBinding(ref, actual.candidate.head,
              actual.candidate.tree, actual.step, actual.sourceRevision, "test-compile")
            first <- WorkflowRetainedSnapshot.readAssessmentRangeC(resource, expected, ranges(0), 2, call.core)
            second <- WorkflowRetainedSnapshot.readAssessmentRangeC(resource, expected, ranges(1), 2, call.core)
            _ = WorkflowRetainedSnapshot.readAssessmentRangeC(resource, expected.copy(candidateHead = "wrong"),
              ranges(0), 2, call.core).isSuccess shouldBe false
            _ <- {
              def content(value: io.circe.Json): String = new String(java.util.Base64.getDecoder.decode(
                value.hcursor.get[String]("contentBase64").toOption.get), java.nio.charset.StandardCharsets.UTF_8)
              val contents = Vector(content(first), content(second))
              contents.foreach(_.getBytes(java.nio.charset.StandardCharsets.UTF_8).length shouldBe 1)
              val binding = ContextBinding(Candidate(actual.candidate.head, actual.candidate.tree), ref.componentInstance,
                ref.owner, ref.sessionId, "plan", actual.step, "request", "continuation", "assessment", "sequence",
                "trigger", "scope", ref.instanceRevision, ref.identity, Vector("test-compile"))
              val limits = ContextLimits(10000, 1000, 10000, 1000, 3, 30000, 30000, 0)
              val entries = ranges.zipWithIndex.map { (range, index) => ContextItem("range-" + index,
                "criterion", GoalPhaseApiReview.assessmentRangeLocator(resource, range),
                GoalPhaseApiReview.diffDigest(contents(index)), true, ContextAvailability.Available, None) }
              val initial = prepareContext(binding, entries, limits).state.get
              for {
                firstResult <- GoalPhaseApiReview.collectAssessmentRangeC(initial, initial.digest, "turn-1", "range-0",
                  resource, expected, ranges(0), call.core)
                firstState = firstResult.state.get
                replay <- GoalPhaseApiReview.collectAssessmentRangeC(firstState, initial.digest, "turn-1", "range-0",
                  resource, expected, ranges(0), call.core)
                _ = replay.state.get shouldBe firstState
                secondResult <- GoalPhaseApiReview.collectAssessmentRangeC(firstState, firstState.digest, "turn-2", "range-1",
                  resource, expected, ranges(1), call.core)
              } yield { secondResult.decision shouldBe ContextDecision.Ready; () }
            }
          } yield ()
        }
        payload = Some(actual)
        actual.receipts.last.exitCode shouldBe Some(1)
        actual.receipts.last.sbt.get.kind shouldBe WorkflowSbtValidation.Kind.TestCompile
        actual.compilerEvidence shouldBe empty
        baseline = Some(reconstructed(e))
        val evidence = baseline.get.ownerFindingEvidence.collect { case x: GoalPhaseOrderedProgression.ValidationFindingEvidence => x }.last
        evidence.candidate shouldBe actual.candidate
        evidence.failedCheck shouldBe "test-compile"
        val managed = actual.receipts.last.managedSbt.get
        e.prepare { call =>
          val subject = WorkflowValidationOutput.Subject(session, actual.candidate.tree, Some(actual.candidate.head),
            WorkflowValidationOutput.Scope.Snapshot(Some(actual.step), savedValidation.record.revision.value))
          val selector = WorkflowValidationOutput.Selector("test-compile")
          WorkflowValidationOutput.selectC(subject.copy(head = Some("wrong")), actual.receipts, selector).isSuccess shouldBe false
          WorkflowValidationOutput.selectC(subject.copy(tree = "wrong"), actual.receipts, selector).isSuccess shouldBe false
          WorkflowValidationOutput.selectC(subject, actual.receipts, WorkflowValidationOutput.Selector("wrong-check")).isSuccess shouldBe false
          WorkflowValidationOutput.selectC(subject, actual.receipts, selector).flatMap {
            case WorkflowValidationOutput.Selected.Managed(reference) =>
              val capture = WorkflowSbtCompletion.capture(reference)
              WorkflowProcessOutput.textC(call.core, capture, 1).isSuccess shouldBe false
              WorkflowProcessOutput.textC(call.core, capture, 1048576).map { case (stdout, stderr) =>
                (stdout.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong +
                  stderr.getBytes(java.nio.charset.StandardCharsets.UTF_8).length.toLong) shouldBe
                  (reference.stdoutBytes + reference.stderrBytes)
                ()
              }
            case _ => Consequence.stateConflict("Actual retained managed output was not selected")
          }
        }
        var observed = Option.empty[WorkflowSbtCompletion.Observed]
        e.prepare(call => WorkflowManagedProcessExecution.readSbtCompletionC(call.core, managed.intent).map(value => {
          observed = value
          ()
        }))
        val sidecar = observed.get.evidence.compilerEvidence.get
        sidecar.workspaceId shouldBe managed.intent.target.workspace.value
        sidecar.operation shouldBe managed.intent.operation
        actual.managedCompilerEvidence shouldBe Vector(GoalPhaseNativeValidation.ManagedCompilerEvidence(
          "test-compile", actual.candidate, managed.intent.executionId.value))
        managed.intent.ownerContext.sourceRevision.value.toString shouldBe source
        managed.intent.ownerContext.candidateHead.value shouldBe actual.candidate.head
        managed.intent.ownerContext.candidateTree.value shouldBe actual.candidate.tree
        managed.intent.ownerContext.check shouldBe "test-compile"
        managed.intent.ownerContext.step shouldBe Some(actual.step)
        managed.intent.ownerContext.attempt shouldBe 0
        evidence.attempt shouldBe Some(0)
        evidence.attemptReference shouldBe Some(managed.intent.executionId.value)
        evidence.compilerSidecars shouldBe Vector("sbt-completion:" + managed.intent.executionId.value + "#compilerEvidence")
        val occurrence = baseline.get.findingInventory.unidentified.last.variants.head
        occurrence.sourceRefs should contain (evidence.compilerSidecars.head)
        occurrence.checkProvenance.get.diagnosticLocator shouldBe None
        historySize = history.size
        sbtExecutions = compileExecutions(root)
        sbtExecutions.size shouldBe 1
      }
      (1 to 2).foreach { _ => withRecoveryEpisode(root) { e =>
        e.retained(session, source, "validation").get.payload shouldBe payload.get
        val state = reconstructed(e)
        state.findingInventory shouldBe baseline.get.findingInventory
        state.ownerFindingEvidence shouldBe baseline.get.ownerFindingEvidence
        state.stage shouldBe baseline.get.stage
        state.generation shouldBe baseline.get.generation
        state.plan shouldBe baseline.get.plan
        state.cursor shouldBe baseline.get.cursor
        state.candidate shouldBe baseline.get.candidate
        state.candidateParent shouldBe baseline.get.candidateParent
        state.completed shouldBe baseline.get.completed
        state.repairs shouldBe baseline.get.repairs
        state.ordinaryRepairs shouldBe baseline.get.ordinaryRepairs
        state.pendingRepair shouldBe baseline.get.pendingRepair
        state.repairDirective shouldBe baseline.get.repairDirective
        state.checksReceipt shouldBe baseline.get.checksReceipt
        e.current(session).history.size shouldBe historySize
        compileExecutions(root) shouldBe sbtExecutions
      }}
    }
    "project authenticated finding identities without counting replay as a new defect" in {
      val c = WorkflowDevelopmentController
      val a = c.FindingKey("GoalPhase", "session-a", "finding-1")
      val b = c.FindingKey("GoalPhase", "session-a", "finding-2")
      val otherOwner = c.FindingKey("DelegateTask", "session-a", "finding-1")
      val occurrence = c.OccurrenceKey("report", "10", "finding-ref", Some("compile"), Some("attempt-1"))
      val original = c.FindingEvidence(Some(a), occurrence, Some(c.Candidate("head", "tree")),
        Some("plan-1"), Some("major"), Vector("report:10"), Vector("criterion-1"), Vector(b))
      val secondAttempt = original.copy(occurrence = occurrence.copy(attempt = Some("attempt-2")))
      val sameWordsOtherId = original.copy(key = Some(b), dependencies = Vector(a))
      val otherNamespace = original.copy(key = Some(otherOwner), dependencies = Vector.empty)
      val unidentified = original.copy(key = None)
      val conflict = original.copy(severity = Some("minor"))
      val all = Vector(original, secondAttempt, sameWordsOtherId, otherNamespace, unidentified, conflict, original)
      val inventory = c.findingInventory(all)
      c.findingInventory(all.reverse) shouldBe inventory
      inventory.findings.size shouldBe 3
      val first = inventory.findings.find(_.key == a).get
      first.occurrences.size shouldBe 2
      first.occurrences.find(_.key == occurrence).get.variants.size shouldBe 2
      first.occurrences.find(_.key == occurrence).get.incomplete shouldBe true
      inventory.unidentified.size shouldBe 1
      inventory.cyclicDependencies.toSet shouldBe Set(a, b)
      val missing = c.FindingKey("GoalPhase", "session-a", "missing")
      c.findingInventory(Vector(original.copy(dependencies = Vector(missing))))
        .missingDependencies shouldBe Vector(missing)
      c.findingInventory(Vector(original.copy(severity = None))).findings.head.occurrences.head.incomplete shouldBe true
      c.findingInventory(Vector(original, original)).findings.head.occurrences.head.variants.size shouldBe 1
    }
    "classify bound findings conservatively and retain prerequisite blockers" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      def key(s: String) = c.FindingKey("owner", "session", s)
      def occurrence(s: String) = c.OccurrenceKey("report", "1", s, None, Some("attempt"))
      def evidence(s: String, dependencies: Vector[c.FindingKey] = Vector.empty) =
        c.FindingEvidence(Some(key(s)), occurrence(s), Some(candidate), Some("plan"), Some("major"),
          Vector("source:" + s), Vector.empty, dependencies)
      val missing = key("missing")
      val entries = Vector(evidence("a", Vector(key("b"), key("c"))),
        evidence("b", Vector(key("d"))), evidence("c", Vector(key("d"))),
        evidence("d", Vector(key("a"), missing)), evidence("h"), evidence("f"), evidence("s"),
        evidence("u"), evidence("cycle", Vector(key("cycle"))))
      def ground(s: String, kind: c.GroundKind) =
        c.Ground(key(s), occurrence(s), candidate, "plan", "source:" + s, kind)
      val grounds = Vector(ground("a", c.GroundKind.Correctness), ground("b", c.GroundKind.Maintenance),
        ground("h", c.GroundKind.Maintenance), ground("f", c.GroundKind.Enhancement),
        ground("s", c.GroundKind.Stabilization), ground("cycle", c.GroundKind.Maintenance))
      val active = entries.map(_.occurrence).toSet
      val checks = Vector(c.RequiredObservation("required", "unsatisfied", Some("receipt")))
      def assess(values: Vector[c.FindingEvidence], gs: Vector[c.Ground]) =
        c.assessFindings(c.findingInventory(values), candidate, "plan", active, gs, checks)
      val result = assess(entries, grounds)
      assess(entries.reverse ++ entries, grounds.reverse) shouldBe result
      val proposals = result.proposals.map(x => x.key -> x).toMap
      Vector("a", "b", "c", "d").foreach(s => proposals(key(s)).disposition shouldBe c.Disposition.CURRENT)
      proposals(key("a")).blockers shouldBe Vector(missing)
      proposals(key("a")).requiredBy shouldBe Vector(key("a"))
      result.missingEdges shouldBe Vector(c.MissingEdge(key("d"), missing))
      proposals(key("h")).disposition shouldBe c.Disposition.HYGIENE
      proposals(key("f")).disposition shouldBe c.Disposition.FUTURE_ENHANCEMENT
      proposals(key("s")).disposition shouldBe c.Disposition.STABILIZATION
      proposals(key("u")).disposition shouldBe c.Disposition.UNDECIDED
      proposals(key("cycle")).disposition shouldBe c.Disposition.UNDECIDED
      result.requiredChecks shouldBe checks
      result.proposals.forall(!_.approved) shouldBe true
      val stale = c.assessFindings(c.findingInventory(entries), candidate.copy(tree = "other"), "plan", active, grounds, checks)
      stale.proposals.forall(_.disposition == c.Disposition.UNDECIDED) shouldBe true
      val conflicting = assess(entries :+ entries.find(_.key.contains(key("h"))).get.copy(severity = Some("minor")), grounds)
      conflicting.proposals.find(_.key == key("h")).get.disposition shouldBe c.Disposition.UNDECIDED
    }
    "retain missing active occurrence bindings without inventing findings" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      def loc(s: String) = c.OccurrenceKey("report", "1", s, None, None)
      val key = c.FindingKey("owner", "session", "known")
      val known = c.FindingEvidence(Some(key), loc("known"), Some(candidate), Some("plan"), Some("major"),
        Vector("source:known"), Vector.empty, Vector.empty)
      val unidentified = known.copy(key = None, occurrence = loc("unidentified"))
      val inventory = c.findingInventory(Vector(known, unidentified))
      val ground = c.Ground(key, loc("known"), candidate, "plan", "source:known", c.GroundKind.Maintenance)
      val active = Set(loc("known"), loc("unidentified"), loc("missing-z"), loc("missing-a"))
      val result = c.assessFindings(inventory, candidate, "plan", active, Vector(ground), Vector.empty)
      result.missingActiveOccurrences shouldBe Vector(loc("missing-a"), loc("missing-z"))
      result.decisionReasons should contain ("active occurrence evidence unavailable")
      result.proposals.map(_.key) shouldBe Vector(key)
      result.proposals.head.disposition shouldBe c.Disposition.HYGIENE
      result.unidentified.map(_.key) shouldBe Vector(loc("unidentified"))
      val inactive = c.assessFindings(inventory, candidate, "plan", Set.empty, Vector(ground), Vector.empty)
      inactive.missingActiveOccurrences shouldBe empty
      inactive.decisionReasons should not contain "active occurrence evidence unavailable"
      inactive.proposals shouldBe empty
      inactive.unidentified shouldBe empty
    }
    "project authenticated acceptance and checks from the saved plan without changing admission" in {
      val c = WorkflowDevelopmentController
      val r = GoalPhaseRuntimeRepairControl
      val b = GoalPhaseAcceptanceBoundary
      val o = GoalPhaseOrderedProgression
      val conditions = Vector(
        b.EffectiveCondition("all-required", "all", true, "all", "adopted"),
        b.EffectiveCondition("step-required", "step", true, "step", "adopted"),
        b.EffectiveCondition("phase-required", "phase", true, "phase", "adopted"),
        b.EffectiveCondition("step-optional", "step", false, "optional", "adopted"))
      val plan = o.Plan("plan", "saved-revision", "phase", "repo",
        Vector(o.Step("S1", "purpose", Vector("src/A.scala"), Vector.empty, Vector("compile"))),
        Vector("compile"), repairLimit = 2,
        effectiveAcceptance = Some(b.Effective(Some("usage contract"), conditions)))
      val candidate = c.Candidate("head", "tree")
      val inventory = c.findingInventory(Vector.empty)
      val report = b.Report(Vector(b.Observation("all-required", "satisfied", "observed"),
        b.Observation("step-required", "not-evaluated", "pending"),
        b.Observation("step-optional", "satisfied", "optional")), Vector.empty)
      val evidence = r.AcceptanceEvidence(candidate, plan.revision, "acceptance-receipt", report)
      val check = r.RequiredCheckEvidence(candidate, plan.revision, "compile", "unsatisfied", "compile-receipt")
      val actual = r.assessFindingsC(plan, "ImplementStep", inventory, candidate, Set.empty, Vector.empty,
        Some(evidence), Vector(check)).toOption.get
      actual.usage shouldBe Some("usage contract")
      actual.requiredChecks shouldBe Vector(
        c.RequiredObservation("compile", "unsatisfied", Some("compile-receipt"), "check"),
        c.RequiredObservation("all-required", "satisfied", Some("acceptance-receipt")),
        c.RequiredObservation("step-required", "not-evaluated", Some("acceptance-receipt")))
      val absent = r.assessFindingsC(plan, "ReviewPhase", inventory, candidate, Set.empty, Vector.empty,
        None).toOption.get
      absent.requiredChecks.map(_.identity).toSet shouldBe Set("all-required", "phase-required")
      absent.requiredChecks.forall(_.status == "not-evaluated") shouldBe true
      val stale = r.assessFindingsC(plan, "ImplementStep", inventory, candidate, Set.empty, Vector.empty,
        Some(evidence.copy(planRevision = "old")), Vector(check.copy(candidate = candidate.copy(tree = "old"))))
        .toOption.get
      stale.requiredChecks.forall(_.status == "not-evaluated") shouldBe true
      val completed = GoalPhaseNativeWork.Result("completed", "done", Vector.empty, acceptance = Some(report))
      b.admitC(plan, "ImplementStep", completed).isSuccess shouldBe false
      val missingReport = completed.copy(acceptance = None)
      b.admitC(plan, "ImplementStep", missingReport).isSuccess shouldBe false
    }
    "keep mandatory grounds, disputed edges and unidentified occurrences visible" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      def key(s: String) = c.FindingKey("owner", "session", s)
      def loc(s: String) = c.OccurrenceKey("review", "1", s, None, None)
      def finding(s: String, dependencies: Vector[c.FindingKey] = Vector.empty) =
        c.FindingEvidence(Some(key(s)), loc(s), Some(candidate), Some("plan"), Some("major"),
          Vector("source:" + s), Vector.empty, dependencies)
      def ground(s: String, k: c.GroundKind) = c.Ground(key(s), loc(s), candidate, "plan", "source:" + s, k)
      val base = Vector(finding("security"), finding("usage"), finding("failure"),
        finding("target"), finding("disputed", Vector(key("target"))),
        finding("disputed"), finding("history"))
      val unidentified = finding("unknown").copy(key = None)
      val active = (base.filterNot(_.key.contains(key("history"))) :+ unidentified).map(_.occurrence).toSet
      val grounds = Vector(ground("security", c.GroundKind.Security), ground("usage", c.GroundKind.UsageContract),
        ground("failure", c.GroundKind.RequiredFailure), ground("security", c.GroundKind.Maintenance),
        ground("usage", c.GroundKind.Enhancement), ground("failure", c.GroundKind.Stabilization),
        ground("disputed", c.GroundKind.Maintenance), ground("target", c.GroundKind.Maintenance))
      val assessment = c.assessFindings(c.findingInventory(base :+ unidentified), candidate, "plan", active, grounds, Vector.empty)
      val result = assessment.proposals.map(p => p.key -> p).toMap
      Vector("security", "usage", "failure").foreach(s => result(key(s)).disposition shouldBe c.Disposition.CURRENT)
      result(key("disputed")).disposition shouldBe c.Disposition.UNDECIDED
      assessment.disputedEdges shouldBe Vector(c.MissingEdge(key("disputed"), key("target")))
      assessment.unidentified.size shouldBe 1
      result.contains(key("history")) shouldBe false
      assessment.decisionReasons should contain ("active finding identity unavailable")
    }
    "expose conflicting owner assignments to the same original locator" in {
      val c = WorkflowDevelopmentController
      val a = c.FindingKey("GoalPhase", "session", "issue-1")
      val b = c.FindingKey("GoalPhase", "session", "issue-2")
      val otherOwner = c.FindingKey("DelegateTask", "session", "issue-3")
      val otherNamespace = c.FindingKey("GoalPhase", "other-session", "issue-4")
      val locator = c.OccurrenceKey("report", "1", "ordinal-1", None, None)
      val original = c.FindingEvidence(Some(a), locator, Some(c.Candidate("head", "tree")),
        Some("plan"), Some("major"), Vector("report:1"), Vector("criterion"), Vector.empty)
      val sameLocator = original.copy(key = Some(b))
      val inputs = Vector(original, sameLocator, original.copy(key = Some(otherOwner)),
        original.copy(key = Some(otherNamespace)), original)
      val inventory = c.findingInventory(inputs)
      c.findingInventory(inputs.reverse) shouldBe inventory
      Vector(a, b).foreach { id =>
        val occurrence = inventory.findings.find(_.key == id).get.occurrences.head
        occurrence.incomplete shouldBe true
        occurrence.conflictingIdentities shouldBe Vector(a, b)
        occurrence.variants.size shouldBe 1
      }
      Vector(otherOwner, otherNamespace).foreach { id =>
        val occurrence = inventory.findings.find(_.key == id).get.occurrences.head
        occurrence.incomplete shouldBe false
        occurrence.conflictingIdentities shouldBe empty
      }
      val distinct = c.findingInventory(Vector(original,
        sameLocator.copy(occurrence = locator.copy(findingRef = "ordinal-2"))))
      distinct.findings.flatMap(_.occurrences).foreach { occurrence =>
        occurrence.incomplete shouldBe false
        occurrence.conflictingIdentities shouldBe empty
      }
    }
    "retain native failed check and admitted review inputs at the ordered successor" in {
      val o = GoalPhaseOrderedProgression
      val n = GoalPhaseNativeValidation
      val t = WorkflowSbtValidation
      val v = RepositorySyncNativeMergeValidation
      val w = GoalPhaseNativeWork
      val base = o.Snapshot("a" * 40, "b" * 40)
      val candidate = o.Snapshot(base.head, "c" * 40)
      val plan = o.Plan("plan", "1", "phase", "repo",
        Vector(o.Step("S1", "purpose", Vector("src/A.scala"), Vector.empty, Vector("compile"))),
        Vector("compile"), repairLimit = 2,
        effectiveAcceptance = Some(GoalPhaseAcceptanceBoundary.Effective(None, Vector(
          GoalPhaseAcceptanceBoundary.EffectiveCondition("criterion-1", "step", true, "behavior", "project")))))
      val start = o.startC(plan, base).toOption.get
      val work = start.next.asInstanceOf[o.Semantic]
      val ready = start.acceptC(o.SemanticCompleted(work.key, "ready")).toOption.get
      val checking = ready.acceptC(o.CandidateObserved(candidate)).toOption.get
      val receipt = v.Receipt("compile", "exited", Some(1), "out", "diagnostic",
        Some(t.Facts(t.Kind.Compile, t.Outcome.Failed, None, None)))
      val payload = n.Payload("12", "S1", candidate, Vector(n.Check("compile", 1, t.Kind.Compile)),
        Vector(receipt), Some("repair-required"))
      val repair = n.observedStateC(checking, payload, "validation-ref").toOption.get
      val retained = repair.ownerFindingEvidence.head.asInstanceOf[o.ValidationFindingEvidence]
      retained.reference shouldBe "validation-ref"
      retained.sourceRevision shouldBe payload.sourceRevision
      retained.failedCheck shouldBe "compile"
      repair.findingInventory.unidentified.size shouldBe 1
      repair.findingInventory.findings shouldBe empty
      val occurrence = repair.findingInventory.unidentified.head.variants.head
      occurrence.criteria shouldBe empty // The owner did not bind a criterion to this finding.
      occurrence.dependencies shouldBe empty
      occurrence.checkProvenance.get.requiredCriteria shouldBe Vector("criterion-1")
      val contextual = retained.copy(checkDependency = Some("dependency-1"),
        dependencyExecutions = Vector(o.FindingDependencyExecution("compile", 1, "workspace", "operation")),
        blockerCount = 1, blockerIndices = Some(Vector(3)))
      val contextualEvent = o.RepairableChecksObserved(candidate, Vector("compile"), "validation-ref",
        o.RepairDirective("repair", Vector("diagnostic")), comparableFindings = false, findingEvidence = Some(contextual))
      val contextualState = checking.acceptC(contextualEvent).toOption.get
      val provenance = contextualState.findingInventory.unidentified.head.variants.head.checkProvenance.get
      provenance.dependency shouldBe Some("dependency-1")
      provenance.executions.head.operation shouldBe "operation"
      provenance.diagnosticLocator shouldBe Some("validation-ref receipt[0].process.stdout parsed CAR lint JSON findings[3]")
      checking.acceptC(contextualEvent.copy(findingEvidence = Some(contextual.copy(blockerIndices = Some(Vector(-1)))))).isSuccess shouldBe false
      checking.acceptC(contextualEvent.copy(findingEvidence = Some(contextual.copy(
        dependencyExecutions = Vector(o.FindingDependencyExecution("other", 1, "workspace", "operation")))))).isSuccess shouldBe false
      val recovery = GoalPhasePrerequisitePublicationRecovery
      val projection = recovery.findingProjection(repair).get
      recovery.validFindingProjection(projection) shouldBe true
      recovery.validFindingProjection(recovery.findingProjection(contextualState).get) shouldBe true
      val historical = checking.acceptC(contextualEvent.copy(findingEvidence = Some(contextual.copy(blockerIndices = None)))).toOption.get
      recovery.validFindingProjection(recovery.findingProjection(historical).get) shouldBe true
      historical.findingInventory.unidentified.head.variants.head.checkProvenance.get.diagnosticLocator shouldBe None
      recovery.findingProjection(checking) shouldBe None
      val controller = recovery.controller(repair)
      controller.hcursor.downField("findingInputs").focus shouldBe Some(projection)
      val savedLegacy = controller.mapObject(_.remove("findingInputs"))
      recovery.historicalController(repair, savedLegacy) shouldBe savedLegacy
      recovery.historicalController(repair, controller) shouldBe controller
      controller should not be savedLegacy // fresh targets remain exact
      val changed = n.observedStateC(checking, payload.copy(sourceRevision = "13"), "validation-ref").toOption.get
      recovery.controller(changed) should not be (controller)
      recovery.validFindingProjection(io.circe.Json.Null) shouldBe false
      recovery.validFindingProjection(io.circe.Json.arr(projection.asArray.get.head, projection.asArray.get.head)) shouldBe false
      n.observedStateC(checking, payload.copy(candidate = base), "crossed").isSuccess shouldBe false
      val reviewState = checking.acceptC(o.ChecksObserved(candidate, Vector("compile"), "passed-check", true)).toOption.get
      val observation = GoalPhaseFindingRecording.Observation("finding-1", "HYGIENE", "summary", "rationale")
      val result = w.Result("decision-needed", "judgment required", Vector.empty,
        acceptance = Some(GoalPhaseAcceptanceBoundary.Report(Vector(
          GoalPhaseAcceptanceBoundary.Observation("criterion-1", "not-evaluated", "Fixture review requires a decision")), Vector.empty)),
        reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector(observation))))
      GoalPhaseNativeReview.completedStateC(result.copy(acceptance = None), "review-ref", reviewState).isSuccess shouldBe false
      val admitted = GoalPhaseNativeReview.completedStateC(result, "review-ref", reviewState).toOption.get
      admitted.ownerFindingEvidence.size shouldBe 1
      admitted.ownerFindingEvidence.head.asInstanceOf[o.ReviewFindingEvidence].observationIdentities shouldBe Some(Vector("finding-1"))
      admitted.findingInventory.unidentified shouldBe empty
      val emptyReport = result.copy(reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector.empty)))
      val emptyAdmitted = GoalPhaseNativeReview.completedStateC(emptyReport, "empty-review", reviewState).toOption.get
      emptyAdmitted.findingInventory.findings shouldBe empty
      emptyAdmitted.findingInventory.unidentified shouldBe empty
      val actual = result.copy(findings = Vector("same defect", "same defect"))
      val withoutObservations = GoalPhaseNativeReview.completedStateC(actual.copy(reviewObservations = None), "actual-review", reviewState).toOption.get
      val unrelatedObservations = GoalPhaseNativeReview.completedStateC(actual, "actual-review", reviewState).toOption.get
      withoutObservations.findingInventory.unidentified.map(_.key.findingRef) shouldBe Vector("findings[1]", "findings[2]")
      unrelatedObservations.findingInventory shouldBe withoutObservations.findingInventory
      recovery.validFindingProjection(recovery.findingProjection(unrelatedObservations).get) shouldBe true
      recovery.findingProjection(emptyAdmitted).isDefined shouldBe true
      recovery.findingProjection(reviewState) shouldBe None
      GoalPhaseNativeReview.completedStateC(result, "review-ref", checking).isSuccess shouldBe false
    }
    "keep authenticated required observations bound to the ordered repair decision" in {
      val o = GoalPhaseOrderedProgression
      val a = GoalPhaseAcceptanceBoundary
      val base = o.Snapshot("a" * 40, "b" * 40)
      val candidate = o.Snapshot(base.head, "c" * 40)
      val boundary = a.Effective(Some("original usage"), Vector(
        a.EffectiveCondition("required", "step", true, "original behavior", "adopted"),
        a.EffectiveCondition("optional", "step", false, "optional improvement", "project")))
      val plan = o.Plan("plan", "1", "phase", "repo",
        Vector(o.Step("S1", "purpose", Vector("src/A.scala"), Vector.empty, Vector("compile"))),
        Vector("compile"), repairLimit = 2, effectiveAcceptance = Some(boundary))
      val start = o.startC(plan, base).toOption.get
      val ready = start.acceptC(o.SemanticCompleted(start.next.asInstanceOf[o.Semantic].key, "ready")).toOption.get
      val checking = ready.acceptC(o.CandidateObserved(candidate)).toOption.get
      val review = checking.acceptC(o.ChecksObserved(candidate, Vector("compile"), "checks", true)).toOption.get
      val key = review.next.asInstanceOf[o.Semantic].key
      val finding = o.ReviewFindingEvidence("review", Some("session"), Some("12"), None, "repair",
        key, candidate, "checks", Some(Vector(o.ReviewFindingOccurrence(1, None))))
      val report = a.Report(Vector(a.Observation("required", "unsatisfied", "broken")), Vector.empty)
      val binding = o.ReviewAcceptanceBinding("session", "12", Some(boundary), Some(report))
      val event = o.ReviewAdmitted(key, candidate, "checks", "review", o.ReviewOutcome.Repair,
        Some(o.RepairDirective("repair", Vector("broken"))), findingEvidence = Some(finding),
        acceptanceBinding = Some(binding))
      val repaired = review.acceptC(event).toOption.get
      repaired.stage shouldBe o.Stage.Repair
      repaired.next.asInstanceOf[o.Semantic].key.kind shouldBe o.WorkKind.RepairStep
      val repeated = review.acceptC(event).toOption.get
      repeated.next shouldBe repaired.next
      repeated.repairs shouldBe repaired.repairs
      val gap = report.copy(conditions = Vector(a.Observation("required", "not-evaluated", "unknown"),
        a.Observation("optional", "satisfied", "unrelated")))
      val unresolved = review.acceptC(event.copy(acceptanceBinding = Some(binding.copy(report = Some(gap))))).toOption.get
      unresolved.stage shouldBe o.Stage.Decision
      unresolved.plan shouldBe review.plan
      unresolved.candidate shouldBe review.candidate
      unresolved.checksReceipt shouldBe review.checksReceipt
      unresolved.repairs shouldBe review.repairs
      review.acceptC(event.copy(acceptanceBinding = None)).toOption.get.stage shouldBe o.Stage.Decision
      review.acceptC(event.copy(acceptanceBinding = Some(binding.copy(sourceRevision = "13")))).isSuccess shouldBe false
      review.acceptC(event.copy(acceptanceBinding = Some(binding.copy(effective = Some(boundary.copy(usage = Some("changed"))))))).isSuccess shouldBe false
      review.stage shouldBe o.Stage.Review
      review.plan.effectiveAcceptance shouldBe Some(boundary)
      review.candidate shouldBe Some(candidate)
      review.checksReceipt shouldBe Some("checks")
      a.repairCoverage(Some(boundary), "ReviewStep", Some(report)) shouldBe a.RepairCoverage.Covered
      a.repairCoverage(Some(boundary), "ReviewStep", Some(gap)) shouldBe a.RepairCoverage.EvidenceGap
      val c = WorkflowDevelopmentController
      c.assessDecisionCoverage(Some(boundary), Some(boundary), "ReviewStep", Some(report)) shouldBe c.DecisionCoverage.Covered
      c.assessDecisionCoverage(Some(boundary), Some(boundary), "ReviewStep", Some(gap)) shouldBe c.DecisionCoverage.EvidenceGap
      c.assessDecisionCoverage(Some(boundary), Some(boundary.copy(usage = Some("changed"))),
        "ReviewStep", Some(report)) shouldBe c.DecisionCoverage.BoundaryChange
    }
    "carry the admitted request and required failure through the native review transition" in {
      val f = GoalPhaseReviewRepairAdoptionFixture
      val a = GoalPhaseAcceptanceBoundary
      val state = f.review(f.revised, repairs = 0)
      val request = f.request(state)
      val report = a.Report(Vector(a.Observation(f.added.identity, "unsatisfied", "actual defect")), Vector.empty)
      val result = GoalPhaseNativeWork.Result("repair", "Fix the admitted defect", Vector("actual defect"),
        acceptance = Some(report))
      val next = GoalPhaseNativeReview.completedRequestC(request, result, "review", state, request.review).toOption.get
      next.stage shouldBe GoalPhaseOrderedProgression.Stage.Repair
      val replay1 = GoalPhaseNativeReview.completedRequestC(request, result, "review", state, request.review).toOption.get
      val replay2 = GoalPhaseNativeReview.completedRequestC(request, result, "review", state, request.review).toOption.get
      replay1.next shouldBe next.next
      replay2.next shouldBe next.next
      replay1.repairs shouldBe next.repairs
      replay2.repairs shouldBe next.repairs
      next.ownerFindingEvidence.last.asInstanceOf[GoalPhaseOrderedProgression.ReviewFindingEvidence].issuedRevision shouldBe Some(request.sourceRevision)
      GoalPhaseNativeReview.completedRequestC(request.copy(candidate = Some(f.base)), result,
        "review", state, request.review).isSuccess shouldBe false
      GoalPhaseNativeReview.completedRequestC(request, result.copy(acceptance = Some(report.copy(conditions = Vector.empty))),
        "review", state, request.review).isSuccess shouldBe false
      val question = result.copy(outcome = "decision-needed", summary = "Owner decision needed", findings = Vector.empty)
      val held = GoalPhaseNativeReview.completedRequestC(request, question, "decision", state, request.review).toOption.get
      held.stage shouldBe GoalPhaseOrderedProgression.Stage.Decision
      held.plan shouldBe state.plan
      held.candidate shouldBe state.candidate
      held.checksReceipt shouldBe state.checksReceipt
      held.repairs shouldBe state.repairs
      // A proposed purpose change is decided by the Plan owner, not by the
      // review coverage classifier. No answer leaves the original frontier intact.
      val revisedPurpose = held.plan.copy(revision = "purpose-revision",
        steps = held.plan.steps.updated(held.cursor,
          held.plan.steps(held.cursor).copy(purpose = "A materially different purpose")))
      val inventory = held.plan.copy(revision = "inventory-revision",
        steps = held.plan.steps.updated(held.cursor,
          held.plan.steps(held.cursor).copy(ownedPaths = held.plan.steps(held.cursor).ownedPaths :+ "src/NewScoped.scala")))
      GoalPhaseOrderedProgression.currentInventoryPathsC(held.plan, inventory, held.plan.steps(held.cursor).identity).toOption.get shouldBe Vector("src/NewScoped.scala")
      GoalPhaseOrderedProgression.currentInventoryPathsC(held.plan, revisedPurpose, held.plan.steps(held.cursor).identity).isSuccess shouldBe false
      GoalPhaseOrderedProgression.currentInventoryPathsC(held.plan, inventory.copy(allowDependencyRepair = Some(!held.plan.allowDependencyRepair.getOrElse(false))),
        held.plan.steps(held.cursor).identity).isSuccess shouldBe false
      held.plan shouldBe state.plan
      held.candidate shouldBe state.candidate
      held.checksReceipt shouldBe state.checksReceipt
      held.repairs shouldBe state.repairs
      val weakened = state.plan.copy(revision = "changed", acceptance = state.plan.acceptance.map(x =>
        x.copy(conditions = x.conditions.map(c => if (c.identity == f.added.identity) c.copy(required = false) else c))),
        effectiveAcceptance = state.plan.effectiveAcceptance.map(x => x.copy(conditions = x.conditions.map(c =>
          if (c.identity == f.added.identity) c.copy(required = false) else c))))
      GoalPhaseOrderedProgression.phaseAcceptanceDeferralConditionsC(state.plan, weakened).isSuccess shouldBe false
      held.plan.effectiveAcceptance.get.conditions.find(_.identity == f.added.identity).get.required shouldBe true
      held.candidate shouldBe state.candidate
      held.checksReceipt shouldBe state.checksReceipt
      held.repairs shouldBe state.repairs
    }
    "route a changed purpose through the native Plan owner and preserve its decision" in {
      new NativeGoalPlanRevisionCliSpec().exerciseS07OwnerRevision()
    }
    "retain the RepositorySync owner's explicit uncertainty and defer gate" in {
      import io.circe.Json
      val c = RepositorySyncValidationContinuation
      def answer(choice: String, ended: Boolean, accepted: Boolean) = Json.obj(
        "choice" -> Json.fromString(choice), "rationale" -> Json.fromString("Actual owner direction"),
        "priorExecutionEnded" -> Json.fromBoolean(ended),
        "acceptOriginalUncertainty" -> Json.fromBoolean(accepted))
      c.decodeAnswer(answer("AuthorizeNewValidation", true, true)).isRight shouldBe true
      c.decodeAnswer(answer("AuthorizeNewValidation", true, false)).isLeft shouldBe true
      c.decodeAnswer(answer("AuthorizeNewValidation", false, true)).isLeft shouldBe true
      c.decodeAnswer(answer("Defer", false, false)).isRight shouldBe true
    }
    "retain only the failed check's bound compiler sidecar locator" in {
      import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, ProcessExecutionResult,
        ProcessExecutionTermination, SbtCompilerEvidence, SbtCompilerEvidenceDisposition, SbtOperation}
      val o = GoalPhaseOrderedProgression
      val n = GoalPhaseNativeValidation
      val t = WorkflowSbtValidation
      val v = RepositorySyncNativeMergeValidation
      val base = o.Snapshot("a" * 40, "b" * 40)
      val candidate = o.Snapshot(base.head, "c" * 40)
      val plan = o.Plan("p", "1", "phase", "repo", Vector(o.Step("S1", "work", Vector("A.scala"),
        Vector.empty, Vector("compile", "test-compile"))), Vector("compile", "test-compile"), repairLimit = 2)
      val start = o.startC(plan, base).toOption.get
      val implemented = start.acceptC(o.SemanticCompleted(start.next.asInstanceOf[o.Semantic].key, "done")).toOption.get
      val checking = implemented.acceptC(o.CandidateObserved(candidate)).toOption.get
      def process(exit: Int): ProcessExecutionResult = {
        val bytes = (if (exit == 0) "success" else "compiler failed").getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
        ProcessExecutionResult(ProcessExecutionTermination.Exited(exit), ProcessExecutionCapture(bytes, bytes.size.toLong, false),
          ProcessExecutionCapture(Vector.empty, 0L, false), Vector.empty, 1L, "fixture-compiler")
      }
      def sidecar(p: ProcessExecutionResult, operation: SbtOperation): String = {
        val header = p.termination.toString + "\u0000" + p.safeProgramIdentity + "\u0000" + p.elapsedMillis + "\u0000" +
          p.artifacts.map(a => a.name.toString + ":" + a.kind.toString + ":" + a.byteCount).mkString("|") + "\u0000" +
          p.stdout.byteCount + ":" + p.stdout.truncated + "\u0000" + p.stderr.byteCount + ":" + p.stderr.truncated + "\u0000"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(
          (header.getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector ++ p.stdout.content ++ p.stderr.content).toArray)
          .map(b => f"${b & 0xff}%02x").mkString
        SbtCompilerEvidence.encode(SbtCompilerEvidence(SbtCompilerEvidenceDisposition.Missing, "fixture unavailable", "workspace",
          "/fixture", "", "", operation, Vector.empty, Vector.empty, digest))
      }
      val good = process(0)
      val failed = process(1)
      def receipt(id: String, kind: t.Kind, p: ProcessExecutionResult, exit: Int): v.Receipt =
        v.Receipt(id, "exited", Some(exit), new String(p.stdout.content.toArray, java.nio.charset.StandardCharsets.UTF_8), "",
          Some(t.Facts(kind, if (exit == 0) t.Outcome.Succeeded else t.Outcome.Failed, None, None)), Some(p),
          executionWorkspace = Some("workspace"))
      val checks = Vector(n.Check("compile", 1, t.Kind.Compile), n.Check("test-compile", 2, t.Kind.TestCompile))
      val payload = n.Payload("12", "S1", candidate, checks,
        Vector(receipt("compile", t.Kind.Compile, good, 0), receipt("test-compile", t.Kind.TestCompile, failed, 1)),
        Some("repair-required"), newAttempts = Vector(n.NewAttempt("test-compile", 1, "13", "attempt", "14", "participant", "retry")),
        compilerEvidence = Vector(n.CompilerEvidence("compile", candidate, sidecar(good, SbtOperation.Compile)),
          n.CompilerEvidence("test-compile", candidate, sidecar(failed, SbtOperation.TestCompile))))
      val observed = n.observedStateC(checking, payload, "validation-record").toOption.get
      val evidence = observed.ownerFindingEvidence.last.asInstanceOf[o.ValidationFindingEvidence]
      evidence.failedCheck shouldBe "test-compile"
      evidence.attempt shouldBe Some(1)
      evidence.attemptReference shouldBe Some("attempt@14")
      evidence.compilerSidecars shouldBe Vector("validation-record compilerEvidence[1]")
      val occurrence = observed.findingInventory.unidentified.head.variants.head
      occurrence.sourceRefs should contain ("validation-record compilerEvidence[1]")
      occurrence.sourceRefs should not contain "validation-record compilerEvidence[0]"
      n.observedStateC(checking, payload.copy(compilerEvidence = payload.compilerEvidence.updated(1,
        payload.compilerEvidence(1).copy(candidate = base))), "validation-record").isSuccess shouldBe false
    }
    "retain owner-assigned report identities independently of ancillary observations" in {
      val f = GoalPhaseReviewRepairAdoptionFixture
      val i = GoalPhaseFixIssues
      val state = f.review(repairs = 0)
      val priorOpen = f.issue
      val resolved = priorOpen.copy(identity = "issue-2", step = "first", summary = "Earlier resolved defect", status = "RESOLVED")
      val previous = i.State(Vector(resolved, priorOpen), Vector(
        i.Transition("issue-2", None, "OPEN", "earlier"),
        i.Transition("issue-2", Some("OPEN"), "RESOLVED", "resolved"),
        i.Transition("issue-3", None, "OPEN", "prior")), None)
      val request = f.request(state).copy(issues = Some(previous))
      val report = i.Report(Vector(i.Disposition("issue-3", "RECURRING", "Still present", Some(2))))
      val result = GoalPhaseNativeWork.Result("decision-needed", "Independent judgment",
        Vector("identical text", "recurring text", "identical text"),
        acceptance = Some(GoalPhaseAcceptanceBoundary.Report(Vector.empty, Vector.empty)), issueReport = Some(report))
      def project(value: GoalPhaseNativeWork.Result): GoalPhaseOrderedProgression.State = {
        val owner = i.completedAccumulatedC(request, value, "actual-report", Vector.empty).toOption.get
        GoalPhaseNativeReview.completedRequestC(request, value, "actual-report", state, request.review,
          Set.empty[String], owner).toOption.get
      }
      val admitted = project(result)
      val repeated = project(result)
      val occurrences = admitted.ownerFindingEvidence.last.asInstanceOf[GoalPhaseOrderedProgression.ReviewFindingEvidence]
      occurrences.occurrences.get.map(_.issueIdentity) shouldBe Vector(Some("issue-4"), Some("issue-3"), Some("issue-5"))
      occurrences.occurrences.get.map(_.ordinal) shouldBe Vector(1, 2, 3)
      admitted.findingInventory.findings.map(_.key.identity).toSet shouldBe Set("issue-3", "issue-4", "issue-5")
      admitted.findingInventory shouldBe repeated.findingInventory
      val ancillary = GoalPhaseFindingRecording.Observation("other", "HYGIENE", "Unrelated", "Different work")
      val withAncillary = project(result.copy(reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector(ancillary)))))
      val withoutAncillary = project(result.copy(reviewObservations = Some(GoalPhaseFindingRecording.Observations(Vector.empty))))
      withAncillary.findingInventory shouldBe admitted.findingInventory
      withoutAncillary.findingInventory shouldBe admitted.findingInventory
      val unbound = GoalPhaseNativeReview.completedRequestC(request, result, "actual-report", state,
        request.review, Set.empty[String], None).toOption.get
      unbound.findingInventory.findings shouldBe empty
      unbound.findingInventory.unidentified.size shouldBe 3
    }
    "project standalone admitted checks, task obligations and original review separately" in {
      import io.circe.syntax.*
      val s = StandaloneFixExecution
      import StandaloneFixExecution.given
      val t = WorkflowSbtValidation
      val ref = org.goldenport.cncf.workflow.ContextReference("request", "1")
      val checks = Vector(GoalPhaseNativeValidation.Check("compile", 1, t.Kind.Compile),
        GoalPhaseNativeValidation.Check("test", 2, t.Kind.Test))
      val input = s.Input("repo", "task", "objective", Vector("src"), checks.map(_.identity),
        Vector("old condition"), Vector(ref), false, task = Some(s.Task("direct-instruction", Vector("dependency-A"))))
      val amendment = DelegateTaskAcceptanceRevision.Amendment("session", 4, "participant",
        org.goldenport.cncf.workflow.ContextReference("decision", "1"), Vector("old condition"), Vector("new condition"))
      val candidate = s.Candidate("a" * 40, "b" * 40, Vector("src/A.scala"), "diff")
      val receipt = RepositorySyncNativeMergeValidation.Receipt("compile", "exited", Some(1), "", "")
      val state = s.State(input.copy(conditions = Vector("new condition")), "participant", "Repair", 2,
        checks, Some(candidate), Vector(receipt), 1, 1,
        GoalPhaseRuntimeRepairControl.Context(GoalPhaseRuntimeRepairControl.version, 10),
        acceptanceRevisions = Some(Vector(amendment)))
      val work = s.Work("session", "5", "Repair", state)
      // A persisted pre-effect intent is collection-only on subsequent reads.
      // It must not be mistaken for a fresh validation slot.
      val intent = s.intentC(state.copy(stage = "Validate", receipts = Vector.empty)).toOption.get
      val firstRead = io.circe.parser.decode[s.State](intent.asJson.noSpaces).toOption.get
      val secondRead = io.circe.parser.decode[s.State](firstRead.asJson.noSpaces).toOption.get
      firstRead shouldBe intent
      secondRead shouldBe intent
      secondRead.pendingCheck shouldBe Some("compile")
      secondRead.candidate shouldBe Some(candidate)
      secondRead.automaticCount shouldBe 1
      secondRead.ordinaryCount shouldBe 1
      s.intentC(firstRead).isSuccess shouldBe false
      s.intentC(secondRead).isSuccess shouldBe false
      val applicability = work.findingApplicabilityC.toOption.get
      applicability.taskDependencies shouldBe Vector("dependency-A")
      applicability.conditions shouldBe Vector("new condition")
      applicability.dueConditions shouldBe Vector("new condition")
      applicability.amendments.map(_.reference) shouldBe Vector(amendment.reference)
      applicability.receipts.head.position shouldBe 0
      work.findingInventory.unidentified.head.key.check shouldBe Some("compile")
      work.findingInventory.unidentified.head.key.findingRef shouldBe "receipt-position:0"
      work.copy(state = state.copy(receipts = Vector(receipt.copy(identity = "test"))))
        .findingApplicabilityC.isSuccess shouldBe false
      val association = WorkflowSbtCapture.Association("component", "session", 3L, "participant",
        "compile", 1, "/repo", "main", "c" * 40, "d" * 40)
      val capture = WorkflowSbtCapture.ExternalReference("artifacts", "check.json", association,
        10L, "e" * 64, 1L, 0L, false, false, "exited", Some(1))
      val historical = work.copy(state = state.copy(receipts = Vector(receipt.copy(
        termination = "external-unhydrated", exitCode = None, externalCapture = Some(capture)))))
      historical.findingApplicabilityC.toOption.get.receipts.head.source.revision shouldBe "3"
      historical.findingInventory.unidentified.head.variants.head.candidate shouldBe
        Some(WorkflowDevelopmentController.Candidate("c" * 40, "d" * 40))
      val origin = StandaloneReviewFix.Origin(org.goldenport.cncf.workflow.ContextReference("report", "3"),
        "review", Vector(StandaloneReviewFix.Finding("F-1", "finding", Vector("src/A.scala"), Vector(ref))))
      val review = work.copy(state = state.copy(input = state.input.copy(task = None, reviewOrigin = Some(origin))))
      review.findingInventory.findings.map(_.key.identity) shouldBe Vector("F-1")
      review.findingInventory.findings.head.occurrences.head.variants.head.criteria shouldBe empty
    }
    "bind implementation and repair entry to their actual owned paths and candidate" in {
      val c = WorkflowDevelopmentController
      val entry = c.WorkEntry(c.WorkKind.Implement, "step", Vector("src"), Vector("src/A.scala"),
        Vector("compile"), Some(c.Candidate("head", "tree")), reviewRequired = true)
      c.workEntryC(entry).toOption shouldBe Some(entry)
      c.workEntryC(entry.copy(kind = c.WorkKind.Repair)).isSuccess shouldBe true
      c.workEntryC(entry.copy(selectedPaths = Vector("other/A.scala"))).isSuccess shouldBe false
      c.workEntryC(entry.copy(candidate = Some(c.Candidate("head", "")))).isSuccess shouldBe false
      c.workEntryC(entry.copy(checks = Vector(""))).isSuccess shouldBe false
    }
    "select only changed owned handwritten Scala sources and skip unchanged retries" in {
      val dirty = Vector(
        RepositorySyncManagedGitObservation.DirtyPath('M', ' ', "src/main/scala/A.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/test/scala/B.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/main/scala/generated/C.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath('D', ' ', "src/main/scala/Deleted.scala", None),
        RepositorySyncManagedGitObservation.DirtyPath(' ', 'M', "src/main/scala/Outside.scala", None))
      val owns: String => Boolean = _ != "src/main/scala/Outside.scala"
      BoundedWorkRuntime.formattingPaths(Some("old"), "new", dirty, owns) shouldBe
        Vector("src/main/scala/A.scala", "src/test/scala/B.scala")
      BoundedWorkRuntime.formattingPaths(Some("same"), "same", dirty.map(_.copy(worktree = ' ')), owns) shouldBe Vector.empty
      GoalPhaseNativeScalaCleanup.boundedFormatterPath("module/src/main/scala/Module.scala") shouldBe true
      GoalPhaseNativeScalaCleanup.boundedFormatterPath("module/target/src/main/scala/Generated.scala") shouldBe false
    }
    "calculate a cumulative renewal only at an exhausted, valid window" in {
      val c = WorkflowDevelopmentController
      c.renewedRepairLimitC(12, 11, 12, 10).toOption shouldBe Some(22)
      c.renewedRepairLimitC(3, 3, 3, 2).toOption shouldBe Some(5)
      c.renewedRepairLimitC(2, 2, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(4, 4, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(3, 4, 3, 2).isSuccess shouldBe false
      c.renewedRepairLimitC(3, 3, 3, 0).isSuccess shouldBe false
      c.renewedRepairLimitC(Int.MaxValue, Int.MaxValue, Int.MaxValue, 1).isSuccess shouldBe false
      c.admitRepairC(12, 11, 22, ordinaryExempt = false).toOption shouldBe Some(c.RepairCounts(13, 12))
    }
    "preserve ordinary exemptions and refuse invalid or exhausted counts" in {
      val control = GoalPhaseRuntimeRepairControl
      control.admitBatchC(2, 1, 3).toOption shouldBe Some(control.Counts(3, 2))
      control.admitBatchC(2, 1, 3, ordinaryExempt = true).toOption shouldBe Some(control.Counts(3, 1))
      control.admitBatchC(3, 2, 3).isSuccess shouldBe false
      control.admitBatchC(1, 2, 3).isSuccess shouldBe false
      control.admitBatchC(-1, 0, 3).isSuccess shouldBe false
      control.admitBatchC(0, 0, 0).isSuccess shouldBe false
    }
    "bind validation and review transitions to the actual candidate and receipt" in {
      val c = WorkflowDevelopmentController
      val candidate = c.Candidate("head", "tree")
      val other = c.Candidate("head", "other")
      val passed = c.ValidationReceipt(candidate, "check", c.ValidationVerdict.Passed)
      c.validationC(c.Stage.Validation, candidate, passed).toOption shouldBe Some(c.Next.Review)
      c.validationC(c.Stage.Validation, other, passed).isSuccess shouldBe false
      c.validationC(c.Stage.Review, candidate, passed).isSuccess shouldBe false
      c.validationC(c.Stage.Validation, candidate, passed.copy(verdict = c.ValidationVerdict.Failed)).toOption shouldBe Some(c.Next.Repair)
      c.validationC(c.Stage.Validation, candidate, passed.copy(verdict = c.ValidationVerdict.Incomplete)).toOption shouldBe Some(c.Next.Decision)
      val finding = c.ReviewFinding(candidate, "check", "review", c.ReviewVerdict.Repair)
      c.reviewC(c.Stage.Review, candidate, "check", finding).toOption shouldBe Some(c.Next.Repair)
      c.reviewC(c.Stage.Review, other, "check", finding).isSuccess shouldBe false
      c.reviewC(c.Stage.Review, candidate, "different", finding).isSuccess shouldBe false
      c.reviewC(c.Stage.Review, candidate, "check", finding.copy(verdict = c.ReviewVerdict.Accept)).toOption shouldBe Some(c.Next.Accept)
    }
  }
}
