package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.record.io.RecordDecoder
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseFixIssues.*
import GoalPhaseNativeWork as W
import GoalPhaseNativeValidation as N
import GoalPhaseOrderedProgression as O
import WorkflowSbtValidation as T
import RepositorySyncNativeMergeValidation as R

/** Pure business examples use actual-shaped receipts, never genuine host acts.
  * @since   Oct. 18, 2026
  *  version Oct. 26, 2026
  *  version Nov. 18, 2026
  * @version Dec.  1, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseFixIssuesSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _take[A](value: Consequence[A]): A = value match {
    case Consequence.Success(result) => result
    case failure => fail("Unexpected specification consequence: " + failure)
  }
  private val _base = O.Snapshot("a" * 40, "b" * 40)
  private val _candidate = O.Snapshot(_base.head, "c" * 40)
  private val _plan = O.Plan("selected", "1", "PHASE-6.2", "repository",
    Vector(O.Step("S1", "Correct the selected behavior", Vector("one.scala"), Vector.empty, Vector("compile"))), Vector("compile"))
  private def _receipt(name: String = "compile", passed: Boolean = false): R.Receipt =
    R.Receipt(name, "exited", Some(if (passed) 0 else 1), "Actual-shaped stdout", "Actual-shaped diagnostic",
      Some(T.Facts(T.Kind.Compile, if (passed) T.Outcome.Succeeded else T.Outcome.Failed, None, None)))
  private def _validation(passed: Boolean = false, step: String = "S1", name: String = "compile"): N.Payload =
    N.Payload("12", step, _candidate, Vector(N.Check(name, 1, T.Kind.Compile)),
      Vector(_receipt(name, passed)), Some(if (passed) "passed" else "repair-required"))
  private def _test_state: State = _take(validationC("instance", _plan.repository, None, _validation(), "check-failed")).get
  private def _request(kind: String = "RepairStep", state: Option[State] = Some(_test_state)): W.Request =
    W.Request("instance", "14", kind, Some("S1"), 2, "Correct selected behavior", _plan, _base, Vector.empty,
      None, None, Some(O.RepairDirective("Correct actual finding", Vector("Retained finding"))),
      checkFailure = if (kind == "RepairStep") Some(_take(W.checkFailureContextC(
        Vector("one.scala"), "Actual failed candidate diff", _validation()))) else None, issues = state)
  private def _result(dispositions: Vector[Disposition], outcome: String = "completed", findings: Vector[String] = Vector.empty): W.Result =
    W.Result(outcome, "Explicit specification-owned semantic claim", findings, issueReport = Some(Report(dispositions)))
  private def _claim(id: String = "issue-1", disposition: String = "FIXED", ordinal: Option[Int] = None): Disposition =
    Disposition(id, disposition, "Explicit observation of the assigned boundary", ordinal)
  private def _review_state: State = _take(completedC(_request("ReviewStep", None),
    W.Result("repair", "Actual independent finding", Vector("Required behavior missing")), "review-first")).get
  private def _completed(req: W.Request, res: W.Result, evidence: String = "semantic-result"): State =
    _take(completedC(req, res, evidence)).get
  private def _payload(wire: Json, changed: Json): Json = wire.mapObject(_.add("payload", changed))
  private def _review_with_resolved_prefix: W.Request = {
    val resolved = _completed(_request("ReviewStep", Some(_review_state)),
      _result(Vector(_claim(disposition = "RESOLVED")), "accept"), "review-first-resolved")
    val plan = _plan.copy(steps = _plan.steps :+
      O.Step("S2", "Review the next behavior", Vector("two.scala"), Vector.empty, Vector("compile")))
    _request("ReviewStep", Some(resolved)).copy(selectedPlan = plan, stepIdentity = Some("S2"),
      completed = Vector(O.ClosedStep("S1", O.Commit("d" * 40, _base.head, _candidate.tree), "review-first-resolved")))
  }

  "The repair file WorkOrder result schema" should {
    "serialize the completion contract for both issued-issue and no-issue repairs" in {
      import GoalPhaseAcceptanceBoundary as A
      val plan = _take(A.captureC(None, _plan.copy(acceptance = Some(A.Adoption("Selected usage",
        Vector(A.Condition("repair-quality", "step", true, "Selected behavior")))))))
      val assessment = GoalPhaseFixAssessment.Report(
        GoalPhaseFixAssessment.Change("SIMPLE_LOGIC", Vector("selected behavior"), false, true,
          "The existing conditional was inverted", false, false),
        GoalPhaseFixAssessment.Convergence("PROGRESSING", "HIGH", "The owned conditional was corrected"))
      Vector(None, Some(_test_state)).foreach { state =>
        val request = _request(state = state).copy(selectedPlan = if (state.isEmpty) _plan else plan)
        val schemaText = _take(GoalPhaseNativeProgramRepair.directResultSchema(request).toJsonStringC)
        val schema = io.circe.parser.parse(schemaText).fold(error => fail(error.message), identity).hcursor
        val properties = schema.downField("properties")
        val required = Vector("outcome", "summary", "findings") ++
          (if (state.isEmpty) Vector.empty else Vector("acceptance", "issueReport"))
        schema.get[Vector[String]]("required").toOption shouldBe Some(required)
        properties.downField("outcome").get[String]("type").toOption shouldBe Some("string")
        properties.downField("outcome").get[Vector[String]]("enum").toOption shouldBe Some(Vector("completed"))
        properties.downField("fixAssessment").get[Vector[String]]("required").toOption shouldBe
          Some(Vector("change", "convergence"))

        val issues = assigned(request)
        val result = W.Result("completed", "Corrected the selected conditional", Vector.empty,
          acceptance = state.map(_ => A.Report(
            Vector(A.Observation("repair-quality", "satisfied", "The selected conditional covers the issued behavior")),
            Vector.empty)),
          fixAssessment = Some(assessment), issueReport = state.map(_ => Report(issues.map(i => _claim(i.identity)))))
        if (state.isDefined) {
          properties.downField("acceptance").get[Vector[String]]("required").toOption shouldBe
            Some(Vector("conditions", "advisories"))
          val report = properties.downField("issueReport")
          report.get[Vector[String]]("required").toOption shouldBe Some(Vector("dispositions"))
          val item = report.downField("properties").downField("dispositions").downField("items")
          item.downField("properties").downField("issueIdentity").get[Vector[String]]("enum").toOption shouldBe
            Some(issues.map(_.identity))
          item.downField("properties").downField("disposition").get[Vector[String]]("enum").toOption shouldBe
            Some(completedRepairDispositions)
        }
        val decoded = W.resultCodec.decode(W.resultCodec.encode(result)).fold(error => fail(error), identity)
        _take(W.admitSemanticResultC(request, decoded))
      }
    }
  }

  "Native accumulated Phase deferrals" should {
    "retain two adopted findings across a later checked candidate and reject altered attribution" in {
      import GoalPhaseAcceptanceBoundary as A
      import org.goldenport.cncf.workflow.ContextReference
      val conditions = Vector(A.Condition("one", "phase", true, "First condition"),
        A.Condition("two", "phase", true, "Second condition"))
      val raw = _plan.copy(acceptance = Some(A.Adoption("Selected usage", conditions)))
      val plan = _take(A.captureC(None, raw))
      def key(s: O.State): O.WorkKey = s.next.asInstanceOf[O.Semantic].key
      val start = _take(O.startC(plan, _base))
      val implemented = _take(start.acceptC(O.SemanticCompleted(key(start), "Implemented")))
      val candidate = O.Snapshot(_base.head, "d" * 40)
      val observed = _take(implemented.acceptC(O.CandidateObserved(candidate)))
      val checked = _take(observed.acceptC(O.ChecksObserved(candidate, Vector("compile"), "step-check", true)))
      val reviewed = _take(checked.acceptC(O.ReviewAdmitted(key(checked), candidate, "step-check", "step-review", O.ReviewOutcome.Accept)))
      val pending = _take(reviewed.acceptC(O.ClosureIntentSaved(candidate, "step-intent")))
      val closed = _take(pending.acceptC(O.StepCommitObserved("step-intent", O.Commit("e" * 40, _base.head, candidate.tree))))
      val phaseCandidate = closed.tipSnapshot
      val phaseObserved = _take(closed.acceptC(O.CandidateObserved(phaseCandidate)))
      val phase = _take(phaseObserved.acceptC(O.ChecksObserved(phaseCandidate, Vector("compile"), "phase-check", true)))
      def request(s: O.State, ledger: Option[State]): W.Request = W.Request("instance", "17", "ReviewPhase", None,
        s.generation, "Review the phase", s.plan, s.base, s.completed, s.candidate, s.checksReceipt, None, issues = ledger)
      def decision(id: String, finding: String, report: Option[Report] = None): W.Result = W.Result("decision-needed",
        "Unmet condition", Vector(finding), acceptance = Some(A.Report(Vector(A.Observation(id, "unsatisfied", "Observed unmet")), Vector.empty)),
        issueReport = report)
      def adopt(s: O.State, id: String, revision: String): (O.State, O.State) = {
        val paused = _take(s.acceptC(O.ReviewAdmitted(key(s), s.candidate.get, s.checksReceipt.get, "review-" + id, O.ReviewOutcome.Human)))
        val next = s.plan.copy(revision = revision,
          acceptance = s.plan.acceptance.map(a => a.copy(conditions = a.conditions.map(c => if (c.identity == id) c.copy(required = false) else c))),
          effectiveAcceptance = s.plan.effectiveAcceptance.map(a => a.copy(conditions = a.conditions.map(c => if (c.identity == id) c.copy(required = false) else c))))
        (paused, _take(paused.adoptPhaseAcceptanceDeferralC(next, "human-" + id, None)))
      }
      val firstRequest = request(phase, None)
      val firstResult = decision("one", "first finding")
      val firstLedger = _take(completedC(firstRequest, firstResult, "review-one"))
      val (firstPaused, firstAdopted) = adopt(phase, "one", "2")
      val firstProof = _take(adoptedDeferralC(firstRequest, firstResult, ContextReference("review-one", "18"), firstPaused, firstAdopted, firstLedger))
      val firstIssue = firstLedger.get.issues.head
      val firstNotReviewed = Disposition(firstIssue.identity, "NOT_REVIEWED", "Previously deferred", None)
      val secondRequest = request(firstAdopted, firstLedger)
      val secondResult = decision("two", "second finding", Some(Report(Vector(firstNotReviewed))))
      val secondLedger = _take(completedC(secondRequest, secondResult, "review-two"))
      val (secondPaused, secondAdopted) = adopt(firstAdopted, "two", "3")
      val secondProof = _take(adoptedDeferralC(secondRequest, secondResult, ContextReference("review-two", "19"), secondPaused, secondAdopted, secondLedger))
      val issues = secondLedger.get.issues
      val dispositions = issues.map(i => Disposition(i.identity, "NOT_REVIEWED", "Still unmet", None))
      val report = Report(dispositions, Some(Vector(Deferral(issues(0).identity, Vector("one")), Deferral(issues(1).identity, Vector("two")))))
      val acceptance = A.Report(conditions.map(c => A.Observation(c.identity, "unsatisfied", "Still unmet")), Vector.empty)
      val result = W.Result("accept", "Qualified with adopted optional issues", Vector.empty, acceptance = Some(acceptance), issueReport = Some(report))
      val later = request(secondAdopted, secondLedger).copy(generation = secondAdopted.generation + 1,
        candidate = Some(O.Snapshot("f" * 40, "1" * 40)), checksReceipt = Some("later-check"))
      val proofs = Vector(firstProof, secondProof)
      completedAccumulatedC(later, result, "later-review", proofs).isSuccess shouldBe true
      completedAccumulatedC(later, result, "later-review", Vector(secondProof)).isSuccess shouldBe false
      val changed = secondLedger.map(s => s.copy(issues = s.issues.updated(0, s.issues.head.copy(summary = "altered finding"))))
      completedAccumulatedC(later.copy(issues = changed), result, "later-review", proofs).isSuccess shouldBe false
      val requiredPlan = later.selectedPlan.copy(acceptance = later.selectedPlan.acceptance.map(a => a.copy(
        conditions = a.conditions.map(c => if (c.identity == "one") c.copy(required = true) else c))))
      completedAccumulatedC(later.copy(selectedPlan = requiredPlan), result, "later-review", proofs).isSuccess shouldBe false
      completedAccumulatedC(later.copy(instanceIdentity = "other"), result, "later-review", proofs).isSuccess shouldBe false
    }
  }

  "Strict tracked issue contracts" should {
    "roundtrip exact state and reports through current internal codecs and public generated DTOs" in {
      Given("a selected failed-check issue and explicit repair claim in a retained Decision")
      val req = _request()
      val res = _result(Vector(_claim()))
      val displayed = NativeWorkflowOperationOutput.goalWork(req.copy(decisionContext = Some(
        W.DecisionContext(res, "ResumeAssignedWork", "Keep the same selected task"))))
      When("current codecs and strict generated readers carry the exact structured values")
      val requestwire = W.inputCodec.encode(req)
      val resultwire = W.resultCodec.encode(res)
      val publicstate = _take(publicStateC(req.issues)).get
      val publicreport = _take(GoalPhaseFixIssues.publicReportC(res.issueReport)).get
      val readstate = _take(V.GoalPhaseIssueState.createC(_take(new RecordDecoder().json(_take(publicstate.toRecord().toJsonStringC)))))
      val readreport = _take(V.GoalPhaseIssueReport.createC(_take(new RecordDecoder().json(_take(publicreport.toRecord().toJsonStringC)))))
      Then("all business fields survive without schema fallback or lost reports")
      W.inputCodec.decode(requestwire) shouldBe Right(req)
      W.resultCodec.decode(resultwire) shouldBe Right(res)
      _take(internalStateC(Some(readstate))) shouldBe req.issues
      _take(internalReportC(Some(readreport))) shouldBe res.issueReport
      _take(internalStateC(displayed.issues)) shouldBe req.issues
      _take(internalReportC(displayed.decisionContext.get.requestingResult.issueReport)) shouldBe res.issueReport
      requestwire.hcursor.get[String]("schemaVersion") shouldBe Right("sm-workflow.goal-phase-native-work-request.v2")
      resultwire.hcursor.get[String]("schemaVersion") shouldBe Right("sm-workflow.goal-phase-native-work-result.v1")
    }

    "omit absent fields and reject present-null or malformed structured wire values" in {
      Given("current Request and Result wires without optional issue values")
      val req = W.inputCodec.encode(_request("ImplementStep", None))
      val res = W.resultCodec.encode(W.Result("completed", "Selected implementation", Vector.empty))
      val invalid = Vector(Json.Null, Json.obj(), Json.fromString("FIXED"))
      When("each malformed present value replaces an absent optional field")
      val requests = invalid.map(v => W.inputCodec.decode(_payload(req,
        req.hcursor.downField("payload").focus.get.mapObject(_.add("issues", v)))))
      val results = invalid.map(v => W.resultCodec.decode(_payload(res,
        res.hcursor.downField("payload").focus.get.mapObject(_.add("issueReport", v)))))
      Then("absence remains additive while malformed presence rejects")
      req.hcursor.downField("payload").downField("issues").focus shouldBe None
      res.hcursor.downField("payload").downField("issueReport").focus shouldBe None
      requests.foreach(_ shouldBe a[Left[?, ?]])
      results.foreach(_ shouldBe a[Left[?, ?]])
    }

    "reject null nested options closed vocabularies invalid UTF8 and excess collection counts" in {
      Given("one valid bounded issue state and deliberately malformed nested business values")
      val state = _test_state
      val issue = state.issues.head
      val invalid = Vector(state.copy(issues = null), state.copy(history = null), state.copy(movement = null),
        state.copy(issues = Vector(null)), state.copy(issues = Vector(issue.copy(sourceIdentity = null))),
        state.copy(issues = Vector(issue.copy(latestDisposition = Some(null)))),
        state.copy(issues = Vector(issue.copy(source = "UNKNOWN"))), state.copy(issues = Vector(issue.copy(status = "FIXED"))),
        state.copy(issues = Vector(issue.copy(identity = "x" * 4097))),
        state.copy(issues = Vector(issue.copy(summary = "bad\u0000value"))),
        state.copy(issues = Vector(issue.copy(summary = 0xd800.toChar.toString))), state.copy(issues = Vector.fill(16385)(issue)),
        state.copy(history = Vector.fill(65537)(state.history.head)))
      val publicvalue = _take(publicStateC(Some(state))).get
      When("strict model and DTO admission consume each malformed value")
      val rejected = invalid.map(validateC)
      val publicrejected = Vector(internalStateC(null), internalStateC(Some(null)),
        internalStateC(Some(publicvalue.copy(issues = Vector(publicvalue.issues.head.copy(sourceIdentity = null))))))
      Then("no invalid option string nested value or bound becomes absence")
      rejected.foreach(_ shouldBe a[Consequence.Failure[?]])
      publicrejected.foreach(_ shouldBe a[Consequence.Failure[?]])
      state.asJson.mapObject(_.add("movement", Json.Null)).as[State] shouldBe a[Left[?, ?]]
      issue.asJson.mapObject(_.add("sourceIdentity", Json.Null)).as[Issue] shouldBe a[Left[?, ?]]
      val complete = state.copy(issues = Vector(issue.copy(summary = "x" * 65537)))
      validateC(complete) shouldBe Consequence.unit
      complete.asJson.as[State] shouldBe Right(complete)
      _claim().asJson.mapObject(_.add("findingOrdinal", Json.Null)).as[Disposition] shouldBe a[Left[?, ?]]
    }
  }

  "Exact repair accounting" should {
    "keep FIXED unresolved and admit explicit partial progress without granting acceptance" in {
      Given("two current unresolved issues and a completed semantic batch reporting one FIXED and one UNRESOLVED")
      val both = _completed(_request("ReviewStep", Some(_test_state)),
        W.Result("repair", "Independent required issue", Vector("Additional required behavior")))
      val req = _request(state = Some(both))
      val res = _result(Vector(_claim("issue-1"), _claim("issue-2", "UNRESOLVED")))
      When("the assigned repair result is reconciled")
      val next = _completed(req, res)
      val admitted = W.admitSemanticResultC(req, res)
      Then("both issues remain unresolved with honest dispositions and zero invented resolution transitions")
      admitted shouldBe Consequence.unit
      next.issues.map(_.status) shouldBe Vector("OPEN", "OPEN")
      next.issues.map(_.latestDisposition) shouldBe Vector(Some("FIXED"), Some("UNRESOLVED"))
      next.history shouldBe both.history
      next.movement.get.resolvedIssues shouldBe 0
      next.movement.get.openIssues shouldBe 2
    }

    Vector("FIXED", "UNRESOLVED", "DECLINED", "BLOCKED").foreach { disposition =>
      s"retain an explicit $disposition repair disposition" in {
        Given("one issued unresolved check issue")
        val req = _request()
        val res = _result(Vector(_claim(disposition = disposition)),
          if (disposition == "BLOCKED") "decision-needed" else "completed")
        When("the matching semantic repair result is admitted")
        val next = _completed(req, res)
        Then("the exact disposition is retained and only DECLINED changes unresolved status")
        W.admitSemanticResultC(req, res) shouldBe Consequence.unit
        next.issues.head.latestDisposition shouldBe Some(disposition)
        next.issues.head.status shouldBe (if (disposition == "DECLINED") "DECLINED" else "OPEN")
        next.movement.get.resolvedIssues shouldBe 0
      }
    }

    "require BLOCKED to use the existing decision-needed route" in {
      Given("an issued issue and a BLOCKED claim incorrectly reporting completed")
      val req = _request()
      When("native semantic admission consumes the claim")
      val rejected = W.admitSemanticResultC(req, _result(Vector(_claim(disposition = "BLOCKED"))))
      Then("the typed error prevents semantic completion without inventing Human authority")
      rejected shouldBe a[Consequence.Failure[?]]
    }

    "reject missing duplicate unknown unsolicited wrong-vocabulary and ordinal-bearing repair reports" in {
      Given("one current issued unresolved ID and malformed claims against that exact assignment")
      val req = _request()
      val invalid = Vector(W.Result("completed", "No accounting", Vector.empty), _result(Vector.empty),
        _result(Vector(_claim(), _claim())), _result(Vector(_claim("unknown"))), _result(Vector(_claim(), _claim("unsolicited"))),
        _result(Vector(_claim(disposition = "RESOLVED"))), _result(Vector(_claim(ordinal = Some(1)))),
        _result(Vector(_claim().copy(rationale = " "))),
        _result(Vector(_claim().copy(findingOrdinal = null))), _result(Vector(_claim(disposition = "UNKNOWN"))),
        _result(Vector.fill(16385)(_claim())), _result(null), _result(Vector(null)),
        _result(Vector(_claim())).copy(issueReport = null))
      When("native semantic admission checks every supplied report")
      val rejected = invalid.map(W.admitSemanticResultC(req, _))
      Then("absence cannot waive accounting and malformed or invented claims cannot progress")
      rejected.foreach(_ shouldBe a[Consequence.Failure[?]])
      val complete = _result(Vector(_claim().copy(rationale = "x" * 65537)))
      W.admitSemanticResultC(req, complete).isSuccess shouldBe true
      W.resultCodec.decode(W.resultCodec.encode(complete)) shouldBe Right(complete)
    }

    "reject reports on initial implementation and invented FIXED claims without issued IDs" in {
      Given("initial implementation and a repair assignment carrying no tracked issues")
      val initial = _request("ImplementStep", None).copy(repairDirective = None, checkFailure = None)
      val noissues = _request(state = None)
      When("unsolicited reports are submitted")
      val rejected = Vector(W.admitInitialResultC(initial, _result(Vector.empty)),
        W.admitSemanticResultC(noissues, _result(Vector(_claim()))))
      Then("initial work cannot claim issue outcomes and empty assignments cannot manufacture FIXED")
      rejected.foreach(_ shouldBe a[Consequence.Failure[?]])
    }
  }

  "Actual selected check evidence" should {
    "retain dependency issues across source revision and resolve the same issue only through fresh matching checks" in {
      val original = DependencyValidationSpecificationFixture
      val revised = DependencySourceRevisionSpecificationFixture
      Given("an unresolved failed legacy dependency check and a new source for the same Component and check")
      val check = original.check.copy(dependency = Some(original.binding.identity))
      val failed = _validation(name = check.identity).copy(step = original.binding.step,
        selected = Vector(check), dependency = Some(original.capture),
        dependencyExecutions = Vector(GoalPhaseDependencyValidation.Execution(check.identity, 0,
          original.binding.dependency.workspace, check.kind.wire)))
      N.codec.decode(N.codec.encode(failed)) shouldBe Right(failed)
      val previous = _take(validationC("same-session", original.plan.repository, None, failed, "original-dependency-failure")).get
      val issue = previous.issues.head
      val fresh = failed.copy(dependency = None, dependencySource = Some(revised.capture),
        sourceConsumption = Some(revised.proposal.consumption),
        dependencyExecutions = Vector(GoalPhaseDependencyValidation.Execution(check.identity, 0,
          revised.binding.dependency.workspace, check.kind.wire)),
        receipts = Vector(_receipt(check.identity, passed = true)), outcome = Some("passed"))
      N.codec.decode(N.codec.encode(fresh)) shouldBe Right(fresh)
      val repair = _request(state = Some(previous)).copy(selectedPlan = original.plan,
        stepIdentity = Some(original.binding.step), checkFailure = Some(W.CheckFailureContext(
          original.paths, "Revised dependency source", fresh.copy(receipts = failed.receipts, outcome = failed.outcome))))
      val review = repair.copy(kind = "ReviewStep", checkFailure = None,
        review = Some(GoalPhaseNativeReview.Context(original.paths, "Revised source review", fresh.receipts,
          dependencyValidations = Vector(fresh))))
      When("repair and review inspect the revised source before its fresh validation is settled")
      val assignedIds = assigned(repair).map(_.identity)
      val prematureAcceptance = completedC(review, W.Result("accept", "No fresh issue settlement", Vector.empty), "premature-review")
      Then("the dependency issue remains assigned and cannot disappear from independent review")
      issue.repository shouldBe original.binding.dependency.repository
      assignedIds shouldBe Vector(issue.identity)
      relevant(review, issue) shouldBe true
      prematureAcceptance shouldBe a[Consequence.Failure[?]]
      When("fresh actual-shaped matching success and a later supported recurrence are traversed")
      val passed = _take(validationC("same-session", original.plan.repository, Some(previous), fresh, "revised-source-pass")).get
      val recurring = _take(validationC("same-session", original.plan.repository, Some(passed),
        fresh.copy(receipts = failed.receipts, outcome = failed.outcome), "revised-source-failure")).get
      Then("the original dependency identity resolves and reopens without a replacement primary issue")
      passed.issues.map(_.identity) shouldBe Vector(issue.identity)
      passed.issues.head.status shouldBe "RESOLVED"
      passed.history.take(previous.history.size) shouldBe previous.history
      recurring.issues.map(_.identity) shouldBe Vector(issue.identity)
      recurring.issues.head.status shouldBe "REOPENED"
      recurring.issues.head.repository shouldBe issue.repository
    }

    "resolve FIXED only after a fresh matching passed receipt and reopen a later supported recurrence" in {
      Given("a FIXED claim whose original failed check is still unresolved")
      val fixed = _completed(_request(), _result(Vector(_claim())))
      When("fresh same-Step selected passing evidence and then a genuine later failure are traversed")
      val passed = _take(validationC("instance", _plan.repository, Some(fixed), _validation(true), "fresh-pass")).get
      val recurring = _take(validationC("instance", _plan.repository, Some(passed), _validation(), "later-fail")).get
      Then("the same ID resolves once and then reopens with attributable transition counts")
      passed.issues.head.identity shouldBe fixed.issues.head.identity
      passed.issues.head.status shouldBe "RESOLVED"
      passed.movement.get.resolvedIssues shouldBe 1
      recurring.issues.head.status shouldBe "REOPENED"
      recurring.movement.get.reopenedIssues shouldBe 1
      recurring.movement.get.newIssues shouldBe 0
      recurring.history.last.previousStatus shouldBe Some("RESOLVED")
    }

    "leave unrelated unexecuted unknown and provider-error checks unresolved" in {
      Given("one unresolved selected check and boundaries without its actual passed receipt")
      val original = _validation()
      val unsupported = Vector(_validation(true, name = "another"),
        original.copy(receipts = Vector.empty, outcome = None), original.copy(outcome = Some("unknown")),
        original.copy(receipts = Vector(_receipt().copy(termination = "provider-error", exitCode = None, sbt = None)), outcome = Some("failed")))
      When("each boundary is traversed from the same issue state")
      val states = unsupported.map(p => _take(validationC("instance", _plan.repository, Some(_test_state), p, "unrelated")).get)
      Then("unsupported observations establish no resolution or extra transitions")
      states.foreach { state =>
        state.issues.head.status shouldBe "OPEN"
        state.history shouldBe _test_state.history
        state.movement.get.resolvedIssues shouldBe 0
      }
    }

    "resolve only the executed positive prefix while preserving a failed later check" in {
      Given("two existing check issues and a partial actual receipt set ending in the second failure")
      val second = _take(validationC("instance", _plan.repository, Some(_test_state), _validation(name = "later"), "later-failed")).get
      val partial = _validation().copy(selected = Vector(N.Check("compile", 1, T.Kind.Compile), N.Check("later", 2, T.Kind.Compile),
        N.Check("unexecuted", 3, T.Kind.Compile)), receipts = Vector(_receipt(passed = true), _receipt("later")))
      When("the actual completed boundary is traversed")
      val next = _take(validationC("instance", _plan.repository, Some(second), partial, "partial-validation")).get
      Then("only the passed matching issue resolves and the unresolved issue is not counted as new")
      next.issues.map(_.status) shouldBe Vector("RESOLVED", "OPEN")
      next.movement.get.resolvedIssues shouldBe 1
      next.movement.get.newIssues shouldBe 0
    }

    "isolate same-named checks by Step repository and kind while retaining closed-Step history" in {
      Given("one recorded issue and a same-named failure in another Step and repository")
      val first = _test_state
      val otherstep = _take(validationC("instance", _plan.repository, Some(first), _validation(step = "S2"), "step-two")).get
      val otherrepository = _take(validationC("instance", "other-repository", Some(otherstep), _validation(), "other-repository")).get
      val otherkindpayload = _validation().copy(selected = Vector(N.Check("compile", 1, T.Kind.Test)),
        receipts = Vector(_receipt().copy(sbt = Some(T.Facts(T.Kind.Test, T.Outcome.Failed, None, None)))))
      When("another kind fails and a current-Step repair is assigned")
      val next = _take(validationC("instance", _plan.repository, Some(otherrepository), otherkindpayload, "other-kind")).get
      val issued = assigned(_request(state = Some(next)))
      Then("each supported scope has its own monotonic ID and closed-Step issues remain unassigned history")
      next.issues.map(_.identity) shouldBe Vector("issue-1", "issue-2", "issue-3", "issue-4")
      issued.map(_.identity) shouldBe Vector("issue-1", "issue-4")
      next.history.take(first.history.size) shouldBe first.history
    }

    "reconstruct identical metrics and history on every traversal without inflating repeated failure" in {
      Given("the same contiguous actual failed repair and failed-again evidence sequence")
      def _replay_(): State = {
        val first = _test_state
        val fixed = _completed(_request(state = Some(first)), _result(Vector(_claim())), "repair-result")
        _take(validationC("instance", _plan.repository, Some(fixed), _validation(), "failed-again")).get
      }
      When("the complete history is independently reconstructed twice")
      val first = _replay_()
      val second = _replay_()
      Then("IDs metrics and transition history are deterministic and an already-open failure adds no transition")
      second shouldBe first
      first.history.size shouldBe 1
      first.movement.get shouldBe Movement("failed-again", 1, 0, 0, 0, true)
    }
  }

  "Retained Step review scope correction" should {
    "retain an actual verdict, acceptance evidence and finding attribution while removing only earlier resolved dispositions" in {
      Given("a completed Step with a resolved REVIEW issue and an actual finding on the current Step")
      val earlier = _review_with_resolved_prefix
      val issues = _completed(earlier, W.Result("repair", "Current review", Vector("Current finding")), "review-second")
      val request = earlier.copy(issues = Some(issues))
      val current = _claim("issue-2", "RECURRING", Some(1))
      val raw = _result(Vector(_claim(disposition = "RESOLVED"), current), "repair", Vector("Current finding")).copy(
        acceptance = Some(GoalPhaseAcceptanceBoundary.Report(
          Vector(GoalPhaseAcceptanceBoundary.Observation("C1", "unsatisfied", "Current finding")), Vector("Retain evidence"))))
      When("the retained provider report is projected against the issued request")
      val rejected = completedC(request, raw, "provider-evidence")
      val correction = _take(correctRetainedReviewScopeC(request, raw, "provider-evidence")).get
      val admitted = _completed(request, correction, "provider-evidence")
      Then("ordinary admission accepts the exact same result with only the irrelevant disposition removed")
      rejected shouldBe a[Consequence.Failure[?]]
      correction shouldBe raw.copy(issueReport = Some(Report(Vector(current))))
      admitted.issues.head shouldBe issues.issues.head
      admitted.issues(1).evidenceReference shouldBe "provider-evidence"
    }

    "retain an explicitly empty report and leave an already scoped result unchanged" in {
      Given("a retained accept that only restates a resolved issue from a previously completed Step")
      val request = _review_with_resolved_prefix
      val raw = _result(Vector(_claim(disposition = "NOT_REVIEWED")), "accept")
      val scoped = raw.copy(issueReport = Some(Report(Vector.empty)))
      When("the correction is considered for the raw result and for results already within scope")
      val corrected = correctRetainedReviewScopeC(request, raw, "provider-evidence")
      val empty = correctRetainedReviewScopeC(request, scoped, "provider-evidence")
      val absent = correctRetainedReviewScopeC(request, scoped.copy(issueReport = None), "provider-evidence")
      Then("only the surplus disposition is projected and no report is synthesized")
      _take(corrected) shouldBe Some(scoped)
      _take(empty) shouldBe None
      _take(absent) shouldBe None
    }

    "reject dispositions whose removal could conceal a finding, crossed scope or missing coverage" in {
      Given("a resolved earlier issue and an open REVIEW issue owned by this Step")
      val earlier = _review_with_resolved_prefix
      val issues = _completed(earlier, W.Result("repair", "Current review", Vector("Current finding")), "review-second")
      val request = earlier.copy(issues = Some(issues))
      val prior = issues.issues.head
      val current = _claim("issue-2", "RESOLVED")
      val extra = _claim(disposition = "RESOLVED")
      val raw = _result(Vector(extra, current), "accept")
      def _with_prior_(issue: Issue): W.Request =
        request.copy(issues = Some(issues.copy(issues = issues.issues.updated(0, issue))))
      When("the retained report names an ineligible issue or changes the ordinary issue obligations")
      val invalid = Vector(
        _with_prior_(prior.copy(status = "OPEN")) -> raw,
        _with_prior_(prior.copy(repository = "foreign-repository")) -> raw,
        _with_prior_(prior.copy(source = "TEST")) -> raw,
        request.copy(completed = Vector.empty) -> raw,
        request -> _result(Vector(extra.copy(issueIdentity = "issue-99"), current), "accept"),
        request -> _result(Vector(extra.copy(disposition = "RECURRING", findingOrdinal = Some(1)), current),
          "repair", Vector("Earlier finding recurred")),
        request -> _result(Vector(extra.copy(findingOrdinal = Some(1)), current), "accept"),
        request -> _result(Vector(extra, extra, current), "accept"),
        request -> _result(Vector(extra), "accept"),
        request -> _result(Vector(extra, current.copy(disposition = "NOT_REVIEWED")), "accept"),
        request -> raw.copy(issueReport = Some(Report(Vector(extra, current),
          Some(Vector(Deferral(extra.issueIdentity, Vector("C1"))))))))
      Then("no correction turns an independent decision or ordinary rejection into an acceptance")
      invalid.foreach { (req, result) =>
        correctRetainedReviewScopeC(req, result, "provider-evidence") shouldBe a[Consequence.Failure[?]]
      }
    }
  }

  "Explicit independent review coverage" should {
    "derive ordered allowed and required issue identities from the actual review scope" in {
      Given("current TEST and REVIEW issues alongside earlier and unrelated REVIEW issues")
      val original = _review_state.issues.head
      val test = _test_state.issues.head.copy(identity = "issue-2")
      val earlier = original.copy(identity = "issue-3", step = "S0", status = "RESOLVED")
      val foreign = original.copy(identity = "issue-4", repository = "foreign")
      val state = _review_state.copy(issues = Vector(earlier, test, foreign, original))
      val step = _request("ReviewStep", Some(state))
      val phase = step.copy(kind = "ReviewPhase", stepIdentity = None)
      val repair = step.copy(kind = "RepairStep")
      val verdict = _result(Vector(_claim("issue-3", "RESOLVED"), _claim("issue-4", "RESOLVED")), "decision-needed")

      When("the issued scope supplies the contract and validates a result that crosses it")
      val stepcoverage = reviewCoverage(step)
      val phasecoverage = reviewCoverage(phase)
      val refusal = reviewCoverageRefusal(step, verdict).getOrElse(fail("Expected scoped coverage refusal"))

      Then("only relevant REVIEW rows are required and optional TEST rows are still allowed")
      stepcoverage.knownIdentities shouldBe Vector("issue-2", "issue-1")
      stepcoverage.requiredIdentities shouldBe Vector("issue-1")
      phasecoverage.knownIdentities shouldBe Vector("issue-3", "issue-2", "issue-1")
      phasecoverage.requiredIdentities shouldBe Vector("issue-3", "issue-1")
      refusal should include ("Missing required issue IDs [\"issue-1\"]")
      refusal should include ("Unknown issue IDs [\"issue-3\",\"issue-4\"]")
      reviewCoverageRefusal(repair, verdict) shouldBe None
    }

    "preserve NOT_REVIEWED and reject accept until explicit relevant resolution" in {
      Given("one existing REVIEW issue with unknown cross-observation source correspondence")
      val req = _request("ReviewStep", Some(_review_state))
      val report = _result(Vector(_claim(disposition = "NOT_REVIEWED")), "decision-needed")
      When("independent coverage preserves the issue and an accept claims no resolution")
      val preserved = _completed(req, report)
      val rejected = completedC(req, report.copy(outcome = "accept"), "review-accept")
      val resolved = _completed(req, _result(Vector(_claim(disposition = "RESOLVED")), "accept"))
      Then("omission and nonreview never imply resolution but explicit coverage can resolve")
      preserved.issues.head.status shouldBe "OPEN"
      preserved.movement.get.correspondenceKnown shouldBe false
      rejected shouldBe a[Consequence.Failure[?]]
      resolved.issues.head.status shouldBe "RESOLVED"
      completedC(req, W.Result("accept", "No implicit resolution", Vector.empty), "missing") shouldBe a[Consequence.Failure[?]]
    }

    "bind recurring findings by ordinal and create only unclaimed new findings" in {
      Given("one resolved REVIEW issue and two actual new observation findings")
      val resolved = _completed(_request("ReviewStep", Some(_review_state)), _result(Vector(_claim(disposition = "RESOLVED")), "accept"))
      val req = _request("ReviewStep", Some(resolved))
      When("the independent result binds its first finding to that exact prior issue")
      val next = _completed(req, _result(Vector(_claim(disposition = "RECURRING", ordinal = Some(1))),
        "repair", Vector("Required behavior recurred", "A different required finding")))
      Then("the resolved issue reopens and only the unclaimed ordinal creates a new ID")
      next.issues.map(_.identity) shouldBe Vector("issue-1", "issue-2")
      next.issues.map(_.status) shouldBe Vector("REOPENED", "OPEN")
      next.issues.head.summary shouldBe "Required behavior recurred"
      next.movement.get.reopenedIssues shouldBe 1
      next.movement.get.newIssues shouldBe 1
      next.movement.get.correspondenceKnown shouldBe false
    }

    "update recurring unresolved evidence without inventing new or reopened transitions" in {
      Given("one already unresolved REVIEW issue")
      val req = _request("ReviewStep", Some(_review_state))
      When("a supported actual ordinal observes that issue again")
      val next = _completed(req, _result(Vector(_claim(disposition = "RECURRING", ordinal = Some(1))), "repair", Vector("Still missing")))
      Then("the ID and status persist while actual evidence changes with no inflated transition")
      next.issues.head.status shouldBe "OPEN"
      next.issues.head.evidenceReference shouldBe "semantic-result"
      next.history shouldBe _review_state.history
      next.movement.get.newIssues shouldBe 0
      next.movement.get.reopenedIssues shouldBe 0
    }

    "reject invalid coverage unknown IDs wrong vocabulary and unsupported or reused ordinals" in {
      Given("two relevant REVIEW issues including one already resolved issue")
      val both = _completed(_request("ReviewStep", None), W.Result("repair", "Two independent findings", Vector("One", "Two")))
      val resolved = _completed(_request("ReviewStep", Some(both)), _result(Vector(
        _claim("issue-1", "RESOLVED"), _claim("issue-2", "NOT_REVIEWED")), "decision-needed"))
      val req = _request("ReviewStep", Some(resolved))
      val invalid = Vector(
        Vector(_claim("issue-2", "NOT_REVIEWED")) -> "Missing required issue IDs [\"issue-1\"]",
        Vector(_claim("unknown", "RESOLVED")) -> "Unknown issue IDs [\"unknown\"]",
        Vector(_claim("issue-1", "FIXED"), _claim("issue-2", "RESOLVED")) -> "Invalid review dispositions [\"issue-1=FIXED\"]",
        Vector(_claim("issue-1", "RECURRING"), _claim("issue-2", "NOT_REVIEWED")) -> "Invalid finding ordinals [\"issue-1=absent\"]",
        Vector(_claim("issue-1", "RESOLVED", Some(1)), _claim("issue-2", "NOT_REVIEWED")) -> "Invalid finding ordinals [\"issue-1=1\"]",
        Vector(_claim("issue-1", "RECURRING", Some(3)), _claim("issue-2", "NOT_REVIEWED")) -> "Invalid finding ordinals [\"issue-1=3\"]",
        Vector(_claim("issue-1", "RECURRING", Some(1)), _claim("issue-2", "RECURRING", Some(1))) -> "Reused recurrence ordinals [\"1\"]")
      When("each malformed report attempts to cover the actual findings")
      val rejected = invalid.map { (entries, detail) =>
        val result = _result(entries, "repair", Vector("One", "Two"))
        (completedC(req, result, "review"), reviewCoverageRefusal(req, result), detail)
      }
      Then("coverage cannot omit resolved REVIEW IDs invent correspondence or reuse findings")
      rejected.foreach { (admission, refusal, detail) =>
        admission shouldBe a[Consequence.Failure[?]]
        refusal.getOrElse(fail("Expected an actionable coverage refusal")) should include (detail)
      }
    }

    "keep sampled refusal details small with an explicit omitted count" in {
      Given("a verdict with fourteen unissued IDs including one long Unicode ID")
      val ids = ("🙂" * 97 + "hidden-tail") +: (1 to 13).toVector.map(n => s"foreign-$n")
      val req = _request("ReviewStep", None)
      val verdict = _result(ids.map(id => _claim(id, "NOT_REVIEWED")), "decision-needed")

      When("the retained rejection describes the unissued IDs")
      val refusal = reviewCoverageRefusal(req, verdict).getOrElse(fail("Expected bounded coverage refusal"))

      Then("the detail preserves exact short IDs in report order and signals truncation")
      refusal should include ("🙂" * 96 + "…")
      refusal should include ("\"foreign-11\"] (2 more)")
      refusal should not include "foreign-12"
      refusal should not include "hidden-tail"
    }

    "leave omitted TEST issues unresolved and guard all Steps in ReviewPhase" in {
      Given("an unresolved TEST issue from a closed Step and a current review of another Step")
      val state = _test_state
      val current = _request("ReviewStep", Some(state)).copy(stepIdentity = Some("S2"))
      val phase = current.copy(kind = "ReviewPhase", stepIdentity = None)
      val accept = W.Result("accept", "Explicit independent observation", Vector.empty)
      When("Step and Phase reviews inspect their actual relevant issue scope")
      val step = completedC(current, accept, "step-review")
      val whole = completedC(phase, accept, "phase-review")
      val covered = completedC(phase, _result(Vector(_claim(disposition = "RESOLVED")), "accept"), "explicit-test-coverage")
      Then("old-Step history stays while only the whole-Phase unresolved guard sees all Steps")
      _take(step).get.issues shouldBe state.issues
      whole shouldBe a[Consequence.Failure[?]]
      _take(covered).get.issues.head.status shouldBe "RESOLVED"
    }
  }
}
