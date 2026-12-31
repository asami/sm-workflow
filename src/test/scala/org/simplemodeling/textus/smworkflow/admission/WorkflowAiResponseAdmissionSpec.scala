package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.workflow.ContextReference
import org.scalacheck.{Gen, Prop, Test}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import GoalPhaseNativeReviewAttempt as A
import GoalPhaseOrderedProgression as O

/** Tells a returned answer, a converted result and an admitted result apart, and names the reason of each refusal.
  * The records have the form of real answers that were refused in Phases 17, 34, 36 and 37.
  * @since   Dec. 28, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.AdmissionTestDeclaration])
final class WorkflowAiResponseAdmissionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _binding = A.Binding("session", 10, "ReviewStep", Some("step"), ContextReference("plan", "2"),
    "36", "repository", 1, O.Snapshot("head", "tree"), "retained-checks",
    "session:native-review-api:10", "session:ordered-review:12", 13, Some("issuing-context"), None)
  /** The receipt of the one completed attempt on the free route. */
  private def _routes: String = {
    val execution = Json.obj("ai.execution.provider" -> "openai".asJson, "ai.execution.model" -> "model".asJson,
      "ai.usage.reservation_basis" -> "verified-daily-reservation".asJson)
    Json.obj("schema_version" -> "textus-ai.route-attempts.v1".asJson, "request_id" -> _binding.attempt.asJson,
      "work_identity" -> _binding.continuation.asJson, "active_attempt_id" -> "daily".asJson,
      "attempts" -> Json.arr(Json.obj("route" -> "openai-daily".asJson, "attempt_id" -> "daily".asJson,
        "disposition" -> "completed".asJson, "receipt" -> execution))).noSpaces
  }
  private val _facts = Map("ai.task.contract" -> "textus-ai.generic-dispatch.v1", "ai.task.id" -> _binding.attempt,
    "ai.execution.provider" -> "openai", "ai.execution.model" -> "model",
    "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_native_test",
    "ai.task.disposition" -> "api-completed", "ai.task.route_attempts" -> _routes)
  private def _packet(criteria: Vector[String]): String = Json.obj("schema" -> "sm-workflow.supplied-review.v3".asJson, "kind" -> "ReviewStep".asJson,
    "continuationId" -> "work".asJson, "candidate" -> Json.obj("tree" -> "tree".asJson), "checksReceipt" -> "checks".asJson,
    "coverage" -> Json.obj("groups" -> Json.arr(Json.obj("criteria" -> criteria.asJson, "paths" -> Vector("a.scala").asJson))),
    "evidence" -> Json.obj("conditions" -> criteria.map(id => Json.obj("id" -> id.asJson, "decidable" -> true.asJson)).asJson)).noSpaces
  private val _finding = "A rejected start is reported as unknown"

  private def _json(text: String): Json = io.circe.parser.parse(text).fold(error => fail(error.toString), identity)
  private def _judge(record: Json, criteria: Vector[String] = Vector.empty,
    disposition: WorkflowAiDispatch.Disposition = WorkflowAiDispatch.Disposition.ApiCompleted, packet: Option[String] = None,
    retain: (String, Json) => Option[String] = (_, _) => None): A.Outcome =
    A.genericObservation(_binding, WorkflowAiDispatch.GenericOutcome(disposition, None, None, None,
      GoalPhaseNativeMetadata.record(record), None, _facts), requireAcceptance = true, expectedCriteria = Some(criteria), packet = packet, retainRejected = retain)
  private def _reason(outcome: A.Outcome): Option[String] =
    outcome.receipt.flatMap(_.facts.hcursor.get[String]("review.result.rejection-reason").toOption)
  private def _saved(outcome: A.Outcome): A.Attempt =
    A.codec.decode(A.codec.encode(A.Attempt(_binding, Some(outcome)))).fold(error => fail(error), identity)
  private def _correction(outcome: A.Outcome): String = A.rejectedResultRetryCorrection(A.Retained(null, _saved(outcome))).getOrElse("")

  private def _condition(id: String, status: String = "satisfied"): Json =
    Json.obj("identity" -> id.asJson, "status" -> status.asJson, "detail" -> "The check passed".asJson)
  private def _report(conditions: Json*): Json = Json.obj("conditions" -> conditions.asJson, "advisories" -> Json.arr())
  private val _accept = Json.obj("outcome" -> "accept".asJson, "summary" -> "Reviewed".asJson, "findings" -> Json.arr())
  private def _with(record: Json, fields: (String, Json)*): Json = record.mapObject(all => fields.foldLeft(all)((o, f) => o.add(f._1, f._2)))
  private def _repair(category: String): Json = Json.obj("outcome" -> "repair".asJson, "summary" -> "One defect remains".asJson,
    "findings" -> Vector(_finding).asJson,
    "repairFindingSources" -> Json.obj("sources" -> Json.arr(Json.obj("kind" -> "step-purpose".asJson, "findingOrdinal" -> 1.asJson,
      "stepIdentity" -> "step".asJson, "rationale" -> "The purpose names it".asJson, "affectedPaths" -> Vector("src/Order.scala").asJson))),
    "reviewObservations" -> Json.obj("items" -> Json.arr(Json.obj("identity" -> "live-qualification".asJson, "category" -> category.asJson,
      "summary" -> "Not demonstrated".asJson, "rationale" -> "No receipt".asJson))))

  "A review answer" should {
    "be refused for an unknown observation category by that name, and be admitted when it is corrected" in {
      Given("complete repair verdicts whose observations have an invented category")
      val invented = Vector("evidence-gap", "missing-evidence", "check-evidence", "hygiene", "")
      When("they are converted")
      Then("each one is refused at the typed conversion with the name of the field")
      invented.foreach { category =>
        val outcome = _judge(_repair(category))
        outcome.result shouldBe None
        A.rejectionStage(_saved(outcome)) shouldBe Some("typed-conversion")
        _reason(outcome) shouldBe Some("invalid-review-observations")
        _correction(outcome) should (include("typed fields") and include("HYGIENE") and include("DEVELOPMENT_CANDIDATE"))
      }
      And("the same verdict with a declared category is an admitted result")
      Vector("HYGIENE", "DEVELOPMENT_CANDIDATE").foreach { category =>
        val outcome = _judge(_repair(category))
        outcome.status shouldBe "completed"
        outcome.result.map(_.outcome) shouldBe Some("repair")
      }
      And("an admitted repair verdict is not the acceptance of the candidate")
      _judge(_repair("HYGIENE")).result.map(_.findings) shouldBe Some(Vector(_finding))
    }

    "name each other field that cannot be converted" in {
      Given("one valid verdict and one malformed optional field at a time")
      val fields = Vector(
        "issueReport" -> _json("""{"dispositions":[{"issueIdentity":"issue-1","disposition":"SOLVED","rationale":"text"}]}""") -> "invalid-issue-report",
        "contextAssessment" -> _json("""{"sufficiency":"SESSION_DEPENDENT","requiredEvidence":["a"],"missingEvidence":["b"],
          "provenance":"p","requirementProvenance":"r","acquisitionSlots":7,"maxSelectionsPerSlot":1}""") -> "invalid-context-assessment")
      When("the answers are judged")
      Then("the reason and the correction name the field")
      fields.foreach { case ((name, value), reason) =>
        val outcome = _judge(_with(_accept, name -> value))
        outcome.result shouldBe None
        _reason(outcome) shouldBe Some(reason)
        _correction(outcome) should include (name)
      }
      And("the verdict without the field is admitted")
      _judge(_accept).status shouldBe "completed"
    }

    "carry exactly the issued condition identities" in {
      Given("issued conditions, and reports with a correct, missing, extra or repeated identity")
      val issued = Vector("AC-01", "AC-02", "AC-03")
      val reported = Gen.listOf(Gen.oneOf(issued :+ "AC-09")).map(_.toVector)
      When("the reports are judged")
      val outcome = Test.check(Test.Parameters.default.withMinSuccessfulTests(300), Prop.forAll(reported, Gen.choose(0, 3)) { (ids, count) =>
        val expected = issued.take(count)
        val judged = _judge(_with(_accept, "acceptance" -> _report(ids.map(_condition(_))*)), expected)
        val reason = if (ids.distinct.size != ids.size) Some("repeated-condition-ids")
          else (expected.exists(!ids.contains(_)), ids.exists(!expected.contains(_))) match {
            case (true, true) => Some("missing-and-unexpected-condition-ids")
            case (true, false) => Some("missing-condition-ids")
            case (false, true) => Some("unexpected-condition-ids")
            case _ => None
          }
        _reason(judged) == reason && judged.result.isEmpty == reason.nonEmpty
      })
      Then("only the exact identities pass, and each other report has its own reason")
      withClue(outcome.status.toString)(outcome.passed shouldBe true)
      And("a status that is not declared is no result")
      val status = _judge(_with(_accept, "acceptance" -> _report(_condition("AC-01", "not-demonstrated"))), Vector("AC-01"))
      status.result shouldBe None
      _reason(status) should not be empty
    }

    "be refused at once when the workflow could not admit it later" in {
      Given("a Step review and a Phase review with one required condition and its issued package")
      def _issued_(kind: String, split: Option[String] = None): String = _json(_packet(Vector("AC-01"))).mapObject(o =>
        split.fold(o)(role => o.add("split", Json.obj("role" -> role.asJson))).add("kind", kind.asJson).add("contract", Json.obj(
          "effectiveAcceptance" -> Json.obj("usage" -> Json.Null, "conditions" -> Json.arr(Json.obj("identity" -> "AC-01".asJson,
            "scope" -> "all".asJson, "required" -> true.asJson, "description" -> "It works".asJson, "source" -> "adopted".asJson))),
          "purposeRepair" -> (if (kind == "ReviewStep") Json.obj("identity" -> GoalPhasePurposeRepair.identity.asJson, "stepIdentity" -> "step".asJson,
            "purpose" -> "Do it".asJson, "ownedPaths" -> Vector("src/Order.scala").asJson) else Json.Null)))).noSpaces
      def _verdict_(record: Json, status: String): Json = _with(record, "acceptance" -> _report(_condition("AC-01", status)))
      def _answer_(record: Json, status: String, kind: String, split: Option[String] = None): A.Outcome =
        _judge(_verdict_(record, status), Vector("AC-01"), packet = Some(_issued_(kind, split)))
      val sourced = _repair("HYGIENE")
      val plain = sourced.mapObject(_.remove("repairFindingSources"))
      When("a verdict breaks a rule of the later admission")
      val refused = Vector(
        _answer_(sourced, "satisfied", "ReviewPhase") -> ("finding-sources-in-phase-review" -> "Omit repairFindingSources"),
        _answer_(sourced, "unsatisfied", "ReviewStep") -> ("finding-sources-not-admitted" -> "required-condition source"),
        _answer_(plain, "satisfied", "ReviewPhase") -> ("verdict-differs-from-conditions" -> "exactly the details"),
        _answer_(_accept, "unsatisfied", "ReviewStep") -> ("verdict-differs-from-conditions" -> "Accept only when"))
      Then("it is no result, and its correction names the rule")
      refused.foreach { case (outcome, (reason, correction)) =>
        outcome.result shouldBe None
        _reason(outcome) shouldBe Some(reason)
        _correction(outcome) should include (correction)
      }
      And("the verdicts that keep the rules are results")
      _answer_(sourced, "satisfied", "ReviewStep").status shouldBe "completed"
      _answer_(_with(plain, "findings" -> Vector("The check passed").asJson), "unsatisfied", "ReviewPhase").status shouldBe "completed"
      _answer_(_accept, "satisfied", "ReviewPhase").status shouldBe "completed"
      And("the answer of one part is left to the review that joins the parts")
      _answer_(plain, "satisfied", "ReviewPhase", Some("group")).status shouldBe "completed"
      And("the form of a Phase review does not offer the sources")
      def _offers_(kind: String): Boolean = _json(GoalPhaseApiReview.packageReviewSchema(_issued_(kind)).toJsonStringC.toOption.get)
        .hcursor.downField("properties").downField("repairFindingSources").succeeded
      _offers_("ReviewStep") shouldBe true
      _offers_("ReviewPhase") shouldBe false
      A.claudeReviewResult(_verdict_(sourced, "satisfied"), "attempt", "work", Vector("AC-01"), Some("ReviewPhase")) shouldBe
        Left("finding-sources-in-phase-review")
    }

    "share the typed verdict instructions and retain a refused reference-only review" in {
      import org.goldenport.cncf.spi.ai.runner.AiRecordResponse
      val review = _binding.copy(coreRouting = Some(true), workOrderRouting = Some(true), verifiedFreePolicy = Some(true),
        reviewRouting = Some(WorkflowAiThinkingPolicy.reviewRouting(WorkflowAiThinkingPolicy.ReviewPurpose.Implementation)))
      val packet = _json(_packet(Vector("AC-01"))).mapObject(_.add("contract", Json.obj(
        "effectiveAcceptance" -> Json.obj("usage" -> Json.Null, "conditions" -> Json.arr(Json.obj(
          "identity" -> "AC-01".asJson, "scope" -> "all".asJson, "required" -> true.asJson,
          "description" -> "It works".asJson, "source" -> "adopted".asJson))))))
        .noSpaces
      val inlinePrompt = GoalPhaseApiReview.nativeReviewPrompt(packet, 524288).toOption.get._1
      val referenced = GoalPhaseApiReview.referencedReviewPrompt(packet)
      Vector("AC-01", "exactly the details", "required-condition", "step-purpose", "1-based findingOrdinal",
        "issueReport.dispositions").foreach { rule =>
        inlinePrompt should include (rule)
        referenced should include (rule)
      }
      referenced should not include (packet)
      val sourceItems = _json(GoalPhaseApiReview.packageReviewSchema(packet, referenced = true).toJsonStringC.toOption.get)
        .hcursor.downField("properties").downField("repairFindingSources").downField("properties")
        .downField("sources").downField("items")
      sourceItems.get[Vector[Json]]("anyOf").toOption.get.map(_.hcursor.get[Vector[String]]("required").toOption.get) shouldBe
        Vector(Vector("kind", "findingOrdinal", "conditionIdentity"),
          Vector("kind", "findingOrdinal", "stepIdentity", "rationale", "affectedPaths"))

      val model = "claude-sonnet"
      val metadata = Map("ai.task.contract" -> GoalPhaseCoreReview.fileWorkOrderCapability,
        "ai.task.id" -> review.attempt, "ai.task.attempt_id" -> review.attempt, "ai.task.work_identity" -> review.continuation,
        "ai.task.candidate_revision" -> review.revision.toString, "ai.task.candidate_identity" -> review.candidate.tree,
        "ai.task.disposition" -> "no-usable-answer", "ai.task.route" -> "claude-cli",
        "ai.execution.provider" -> "claude-code", "ai.execution.model" -> model)
      val effect = GoalPhaseReviewRouteAdmission.Effect("claude-cli", model, review.attempt, "failed",
        Json.obj("provider" -> "claude-code".asJson, "model" -> model.asJson))
      val malformed = _with(_repair("HYGIENE"),
        "repairFindingSources" -> _json("""{"sources":[{"kind":"required-condition","findingOrdinal":2,"conditionIdentity":"AC-01"}]}"""))
      val invalidVerdict = _with(_accept, "acceptance" -> _report(_condition("AC-01", "unsatisfied")))
      val expected = A.Expected(requireAcceptance = true, criteria = Some(Vector("AC-01")), packet = Some(packet))
      val cases = Vector(
        _with(malformed, "acceptance" -> _report(_condition("AC-01"))) -> "invalid-finding-sources",
        invalidVerdict -> "verdict-differs-from-conditions")
      cases.foreach { case (raw, reason) =>
        val response = AiRecordResponse(GoalPhaseNativeMetadata.record(raw), Some(model), metadata)
        var retained = Option.empty[(String, Json)]
        val refused = A.coreObservation(review, response, Some(effect), expected, retainRejected = (why, value) => {
          retained = Some(why -> value)
          Some("retained-provider-answer")
        })
        refused.status shouldBe "terminated-failure"
        A.validOutcome(review, refused) shouldBe true
        val attempt = A.Attempt(review, Some(refused))
        val saved = A.codec.decode(A.codec.encode(attempt)).fold(fail(_), identity)
        saved shouldBe attempt
        A.summary(saved) should include ("Native provider returned an unusable review")
        refused.result shouldBe None
        _reason(refused) shouldBe Some(reason)
        retained.map(_._2) shouldBe Some(raw)
        val unowned = A.coreObservation(review, response, None, expected,
          retainRejected = (_, _) => fail("A response without its actual claim must not be retained as attributable"))
        _reason(unowned) shouldBe None
      }
    }

    "have no report on conditions when none was issued" in {
      Given("answers to a review without an issued condition")
      val statuses = Vector("satisfied", "unsatisfied", "not-evaluated")
      When("they report a condition with any status")
      Then("each verdict is refused by name, and the correction asks for no report")
      for (verdict <- Vector(_accept, _repair("HYGIENE")); status <- statuses) {
        val judged = _judge(_with(verdict, "acceptance" -> _report(_condition("AC-01", status))), packet = Some(_packet(Vector.empty)))
        judged.result shouldBe None
        _reason(judged) shouldBe Some("unexpected-condition-ids")
        _correction(judged) should include ("omit acceptance")
      }
      And("an empty report is refused by its own name")
      val empty = _judge(_with(_accept, "acceptance" -> _report()), packet = Some(_packet(Vector.empty)))
      empty.result shouldBe None
      _reason(empty) shouldBe Some("unexpected-acceptance-report")
      _correction(empty) should include ("Omit acceptance")
      And("every other route judges it in the same way")
      def _direct_(record: Json): A.Outcome =
        A.observation(_binding, "resource", Consequence.success(GoalPhaseApiReview.providerResult(_binding.attempt, _binding.continuation,
          GoalPhaseNativeMetadata.record(record), Some("model"), _facts, includedOnly = true)
          .copy(provider = Some("openai"), metadata = Some(GoalPhaseNativeMetadata.record(_facts.asJson)))), Some(Vector.empty),
          packet = Some(_packet(Vector.empty)))
      def _claude_(record: Json): Either[String, GoalPhaseNativeWork.Result] = A.claudeReviewResult(record, "attempt", "work", Vector.empty)
      val reported = _with(_accept, "acceptance" -> _report())
      _claude_(reported) shouldBe Left("unexpected-acceptance-report")
      _claude_(_accept).map(_.outcome) shouldBe Right("accept")
      _direct_(reported).result shouldBe None
      _reason(_direct_(reported)) shouldBe Some("unexpected-acceptance-report")
      _direct_(_accept).result.map(_.outcome) shouldBe Some("accept")
      And("the same verdict without a report is admitted")
      _judge(_accept, packet = Some(_packet(Vector.empty))).result.map(_.outcome) shouldBe Some("accept")
    }

    "leave older admitted results readable that a new answer could not have" in {
      Given("an admitted result, and the same result with a repeated condition or an undeclared status")
      val admitted = _judge(_with(_accept, "acceptance" -> _report(_condition("AC-01"))), Vector("AC-01"))
      def _older_(ids: String*)(status: String): A.Attempt = A.Attempt(_binding, Some(admitted.copy(result = admitted.result.map(_.copy(
        acceptance = Some(GoalPhaseAcceptanceBoundary.Report(ids.toVector.map(GoalPhaseAcceptanceBoundary.Observation(_, status, "Checked")), Vector.empty)))))))
      When("the retained attempts are read")
      Then("each one is read as it was written")
      Vector(_older_("AC-01")("satisfied"), _older_("AC-01", "AC-01")("satisfied"), _older_("AC-01")("not-demonstrated")).foreach { older =>
        A.codec.decode(A.codec.encode(older)) shouldBe Right(older)
      }
    }

    "tell a request without evidence and a contradictory request apart from an unknown verdict" in {
      Given("answers that ask for evidence without naming it, name it wrongly, or judge and ask at the same time")
      val request = Json.obj("candidate" -> "tree".asJson, "continuation" -> "other".asJson, "criterion" -> "step".asJson,
        "checksReceipt" -> "retained-checks".asJson, "path" -> "docs/a.md".asJson, "firstLine" -> 1.asJson, "lastLine" -> 9.asJson, "blob" -> "".asJson)
      val asked = _with(_accept, "outcome" -> "insufficient-context".asJson)
      val cases = Vector(
        _with(asked, "contextAssessment" -> Json.obj("sufficiency" -> "SESSION_DEPENDENT".asJson)) -> "insufficient-context-without-request",
        _with(asked, "missingEvidence" -> request) -> "unusable-evidence-request",
        _with(_accept, "missingEvidence" -> request) -> "unexpected-missing-evidence",
        _with(_accept, "outcome" -> "accepted".asJson) -> "invalid-public-outcome")
      When("they are judged")
      Then("none is a verdict, and each has its own reason and correction")
      cases.foreach { (record, reason) =>
        val outcome = _judge(record)
        outcome.result shouldBe None
        _reason(outcome) shouldBe Some(reason)
      }
      cases.map((record, _) => _correction(_judge(record))).distinct.size shouldBe cases.size
    }

    "stay refused after it was saved, with its reason and its original record" in {
      Given("a refused answer")
      var kept = Vector.empty[(String, Json)]
      val record = _repair("evidence-gap")
      val outcome = _judge(record, retain = (reason, raw) => { kept :+= reason -> raw; None })
      When("the attempt is written and read")
      val saved = _saved(outcome)
      Then("stage and reason are the same, no text of the answer is in the attempt, and the raw answer was given to the evidence store")
      saved.outcome shouldBe Some(outcome)
      A.returnedResultRejection(saved) shouldBe true
      A.codec.encode(saved).noSpaces should not include _finding
      kept shouldBe Vector("typed-conversion" -> record)
      And("a reason that no rule has is not read back")
      val foreign = outcome.copy(receipt = outcome.receipt.map(r => r.copy(facts = r.facts.mapObject(
        _.add("review.result.rejection-reason", "invented".asJson)))))
      _correction(foreign) should not include "HYGIENE"
    }

    "exist only when the provider completed the call" in {
      Given("a valid verdict in the record of a call that failed, was declined, was unavailable or is uncertain")
      val open = WorkflowAiDispatch.Disposition.values.toVector.filterNot(_.answered)
      When("the outcomes are read")
      Then("no such call has a result or counts as completed")
      open.foreach { disposition =>
        val outcome = _judge(_accept, disposition = disposition)
        withClue(disposition.wire) {
          outcome.status should not be "completed"
          outcome.result shouldBe None
        }
      }
      _judge(_accept).status shouldBe "completed"
    }
  }

  "The request for a review" should {
    def _schema_(packet: String): io.circe.HCursor = _json(GoalPhaseApiReview.packageReviewSchema(packet).toJsonStringC.toOption.get).hcursor
    def _prompt_(packet: String): String = GoalPhaseApiReview.nativeReviewPrompt(packet, WorkflowAiDispatch.reviewMaximumBytes).toOption.get._1

    "tell the only two observation categories" in {
      Given("a package")
      val packet = _packet(Vector("AC-01"))
      When("its schema and text are built")
      Then("both name the categories that the conversion accepts")
      _schema_(packet).downField("properties").downField("reviewObservations").downField("properties").downField("items").downField("items")
        .downField("properties").downField("category").get[Vector[String]]("enum") shouldBe Right(Vector("HYGIENE", "DEVELOPMENT_CANDIDATE"))
      _prompt_(packet) should (include("\"HYGIENE\"") and include("\"DEVELOPMENT_CANDIDATE\""))
    }

    "ask for a report on conditions only when conditions are issued" in {
      Given("one package with a condition, and one that lists none")
      When("their schemas and texts are built")
      Then("the first requires the report, and the second does not offer it")
      _schema_(_packet(Vector("AC-01"))).get[Vector[String]]("required").toOption.get should contain ("acceptance")
      val none = _schema_(_packet(Vector.empty))
      none.get[Vector[String]]("required").toOption.get should not contain "acceptance"
      none.downField("properties").downField("acceptance").focus shouldBe None
      none.get[Boolean]("additionalProperties") shouldBe Right(false)
      _prompt_(_packet(Vector.empty)) should include ("Omit acceptance.")
      _prompt_(_packet(Vector("AC-01"))) should not include "Omit acceptance."
    }
  }

  "A review that is too large for one input" should {
    "keep the routes of its attempt when it is divided" in {
      Given("a review with prepaid routing and one without it")
      val prepaid = _binding.copy(prepaidRouting = Some(true), followupSlotsVersion = None)
      val free = _binding.copy(verifiedFreePolicy = Some(true), followupSlotsVersion = None)
      When("the attempt of each is kept and read again")
      Then("both keep their own routes")
      Vector(prepaid, free).foreach { binding =>
        A.codec.decode(A.codec.encode(A.Attempt(binding, None))).map(_.binding) shouldBe Right(binding)
      }
      A.automaticReissueBinding(prepaid) shouldBe A.automaticReissueBinding(free)
    }
  }

  "A repair that is too large for the room before a follow-up" should {
    import GoalPhaseBoundedContext.{Budget, FirstRequest, decidable, prepareFirst, prepareRepair}
    import WorkflowEvidenceForm.*
    import WorkflowEvidenceSelection.*
    val path = "src/main/scala/sample/Large.scala"
    val source = "package sample\n\nobject Large {\n" + (1 to 900).map(i => s"  def step$i(value: Int): Int = value + $i // " + "x" * 60 + "\n").mkString + "}\n"
    val lines = source.stripSuffix("\n").split("\n", -1).toVector
    val diff = s"diff --git a/$path b/$path\nnew file mode 100644\nindex 0000000..abcdef0\n--- /dev/null\n+++ b/$path\n@@ -0,0 +1,${lines.size} @@\n" +
      lines.map("+" + _ + "\n").mkString
    val index = Index.of(Vector(SourceFile(path, "blob:large", source)))
    val candidate = Candidate("sm-workflow", "tree")
    val input = ReviewEvidenceSelection.Input(candidate, Vector(ReviewEvidenceSelection.Condition("AC-01", "The steps are right")), Vector(path), diff,
      Vector(ReviewEvidenceSelection.Check("compile", Verdict.Passed, "checks:1")))
    def _request_ : FirstRequest = ReviewEvidenceSelection.select(input, new Lookups[Found](candidate, LookupLimits(20000, 100000), () => 0L), index)
      .fold(f => fail(f.toString), found => FirstRequest(found.collection, changes(diff).fold(fail(_), identity), index, "Repair it."))

    "use the reserve when it needs no follow-up" in {
      Given("a complete input, and limits around its size")
      val request = _request_
      val bytes = prepareFirst(request, Budget(10000000, 0, 10000000, 22000)).fold(u => fail(u.toString), identity).bytes
      When("it is prepared for the free route")
      val limits = Vector(bytes * 2, bytes + bytes / 10, bytes / 2)
      val prepared = limits.map(prepareRepair(request, _))
      Then("it is sent whole with a reserve, whole without a reserve, or not at all")
      prepared.map(_.toOption.map(_.budget.reserveBytes > 0)) shouldBe Vector(Some(true), Some(false), None)
      prepared.flatMap(_.toOption).forall(decidable) shouldBe true
      prepared.zip(limits).foreach((result, limit) => result.foreach(_.bytes should be <= limit))
    }
  }

  "A returned repair" should {
    import GoalPhaseFixIssues.{Issue, State}
    import GoalPhaseNativeProgramRepair.given
    import NativeIncludedWorkAttempt as N
    val tree = "a" * 40
    val order = "src/main/scala/sample/Order.scala"
    val text = "package sample\n\nobject Order {\n  def total(value: Int): Int = value\n  def twice(value: Int): Int = value\n" + "  // other line\n" * 100 + "}\n"
    val wrong = order + ":4: The total is wrong"
    val blob = GoalPhaseBoundedContext.blobId(tree, text).get
    val packet = Json.obj("candidate" -> tree.asJson, "continuation" -> "work".asJson,
      "failedCheck" -> Json.obj("identity" -> "test".asJson), "candidatePaths" -> Vector(order).asJson,
      "sourceRanges" -> Json.arr(Json.obj("path" -> order.asJson, "blob" -> blob.asJson, "firstLine" -> 3.asJson, "lastLine" -> 5.asJson,
        "text" -> text.split("\n", -1).slice(2, 5).mkString("\n").asJson)))
    val material = GoalPhaseNativeProgramRepair.Material("head", tree, 1, 2, Vector.empty,
      Vector(GoalPhaseNativeProgramRepair.SourceFile(order, text)), "retained-work", 100000, Some("bounded"),
      Some("instructions\n" + packet.noSpaces), followupSlotsVersion = Some(7))
    val binding = N.Binding("session", 1, "phase-repair", "work", tree, material.asJson)
    val plan = O.Plan("plan", "1", "36", "repository", Vector(O.Step("S1", "Correct the total", Vector(order), Vector.empty, Vector("test"))), Vector("test"))
    val issue = Issue("issue-1", "repository", "S1", "REVIEW", None, wrong, "checks", "OPEN", None)
    val input = GoalPhaseNativeWork.Request("session", "1", "RepairStep", Some("S1"), 1, "Correct the total", plan, O.Snapshot("head", tree),
      Vector.empty, None, None, Some(O.RepairDirective("Correct the finding", Vector(wrong))),
      review = Some(GoalPhaseNativeReview.Context(Vector(order), "Reviewed diff", Vector.empty)), issues = Some(State(Vector(issue), Vector.empty, None)))
    val edit = Json.obj("path" -> order.asJson, "blob" -> blob.asJson, "firstLine" -> 4.asJson, "lastLine" -> 4.asJson,
      "expected" -> "Int = value".asJson, "replacement" -> "Int = value + 1".asJson)
    val fixed = Json.arr(Json.obj("issueIdentity" -> "issue-1".asJson, "disposition" -> "FIXED".asJson, "rationale" -> "Corrected".asJson))
    val answer = Json.obj("outcome" -> "completed".asJson, "summary" -> "Corrected the total".asJson, "files" -> Json.arr(edit), "issues" -> fixed)
    def _refusal_(result: Json, status: String = "returned"): Option[String] = GoalPhaseNativeProgramRepair.proposalRefusal(
      GoalPhaseNativeProgramRepair.Progress(N.Retained(null, binding, Some(N.Outcome(status, "included-provider-result", None, Some(result)))), material), input)
    def _edited_(fields: (String, Json)*): Json = _with(answer, "files" -> Json.arr(_with(edit, fields*)))

    "have a named reason when it is no proposal" in {
      Given("a valid answer, and the same answer with one defect that a real answer had")
      _refusal_(answer) shouldBe None
      val cases = Vector(
        _with(answer, "files" -> Json.arr(Json.obj("path" -> order.asJson, "replacement" -> "x".asJson))) -> "edit-1:lines-and-original-text-missing",
        _with(answer, "files" -> Json.arr(edit.mapObject(_.remove("lastLine").remove("firstLine")))) -> "edit-1:fields-differ",
        _edited_("expected" -> "def absent".asJson) -> "edit-1:original-text-is-not-in-the-lines",
        _edited_("firstLine" -> 90.asJson, "lastLine" -> 90.asJson) -> "edit-1:lines-are-outside-the-issued-ranges",
        _edited_("blob" -> ("b" * 40).asJson) -> "edit-1:blob-differs",
        _edited_("path" -> "src/main/scala/sample/Tax.scala".asJson) -> "edit-1:path-is-not-owned",
        _edited_("replacement" -> "Int = value".asJson) -> "invalid-edit",
        _with(answer, "files" -> Json.arr()) -> "no-edit",
        _with(answer, "issues" -> Json.arr()) -> "issues-differ-from-the-assignment",
        answer.mapObject(_.remove("issues")) -> "missing-fields:issues",
        _with(answer, "note" -> "text".asJson) -> "unexpected-fields",
        _with(answer, "missingEvidence" -> Json.obj("evidence" -> Vector("x").asJson)) -> "evidence-request-in-completed-result",
        _with(answer, "outcome" -> "insufficient-context".asJson) -> "outcome-is-not-completed")
      When("the answers are judged")
      Then("each defect has its own reason, and the reason holds no text of the answer")
      cases.foreach { (result, reason) => _refusal_(result) shouldBe Some(reason) }
      cases.map(_._2).distinct.size shouldBe cases.size
    }

    "still match the record that an earlier rule wrote" in {
      Given("a repair that leaves out an issue which an earlier repair reported FIXED, and reports conditions that do not apply")
      val earlier = issue.copy(identity = "issue-2", latestDisposition = Some("FIXED"))
      val named = Vector(GoalPhaseFixIssues.Disposition("issue-1", "FIXED", "Corrected", None))
      val report = GoalPhaseAcceptanceBoundary.Report(Vector.empty, Vector("not used"))
      val current = GoalPhaseNativeWork.Result("completed", "Corrected the total", Vector.empty, issueReport =
        Some(GoalPhaseFixIssues.Report(GoalPhaseNativeProgramRepair.withEarlierFixes(Vector(issue, earlier), named))))
      When("the forms of its record are listed")
      val forms = GoalPhaseNativeProgramRepair.recordedForms(current, Vector(Json.obj(), Json.obj("acceptance" -> report.asJson)))
      Then("the present form and the form of the earlier rule are both known, and no other result is")
      val older = current.copy(acceptance = Some(report), issueReport = Some(GoalPhaseFixIssues.Report(named)))
      current.issueReport.map(_.dispositions.size) shouldBe Some(2)
      forms should (contain(current) and contain(older))
      forms should not contain older.copy(summary = "another")
      GoalPhaseNativeProgramRepair.recordedForms(current, Vector.empty).flatMap(_.acceptance) shouldBe Vector.empty
    }

    "show the reason to the next worker" in {
      Given("an answer whose edit is outside the issued lines")
      val progress = GoalPhaseNativeProgramRepair.Progress(N.Retained(null, binding, Some(N.Outcome("returned", "included-provider-result", None,
        Some(_edited_("firstLine" -> 90.asJson, "lastLine" -> 90.asJson))))), material)
      When("the fallback message is written")
      Then("it names the reason")
      progress.notice("S1", Some(input)) should include ("not admitted at repair proposal (edit-1:lines-are-outside-the-issued-ranges)")
      progress.notice("S1") should include ("not admitted at repair proposal. ")
    }

    "have no reason and no result when the call did not return" in {
      Given("the same answer in an uncertain, a failed and a timed-out call")
      When("they are read")
      Then("nothing is judged")
      Vector("uncertain", "not-dispatched", "timed-out", "returned-unusable").foreach(_refusal_(answer, _) shouldBe None)
    }

    "get one correction for every request that names no usable evidence" in {
      Given("the five missing and six invalid requests of the retained repairs")
      def _asked_(value: Option[Json]): Json = Json.obj("outcome" -> "insufficient-context".asJson, "summary" -> "Need more".asJson,
        "files" -> Json.arr(), "issues" -> Json.arr()).mapObject(all => value.fold(all)(all.add("missingEvidence", _)))
      def _ranges_(rows: (String, Int, Int)*): Json = Json.obj("candidate" -> tree.asJson, "continuation" -> "work".asJson, "reason" -> "need lines".asJson,
        "ranges" -> rows.map((path, first, last) => Json.obj("path" -> path.asJson, "firstLine" -> first.asJson, "lastLine" -> last.asJson)).asJson)
      val missing = Vector(_asked_(None), _with(_asked_(None), "issues" -> fixed), _with(_asked_(None), "files" -> Json.arr(edit)),
        _with(_asked_(None), "acceptance" -> _report()), _asked_(Some(Json.Null)))
      val invalid = Vector(_ranges_(), _ranges_((order, 5, 4)), _ranges_((order, 0, 2)), _ranges_(("src/main/scala/sample/Tax.scala", 1, 2)),
        _with(_ranges_((order, 1, 2)), "continuation" -> "Provide the file".asJson), _with(_ranges_((order, 1, 2)), "candidate" -> "other".asJson))
        .map(value => _asked_(Some(value)))
      val valid = _asked_(Some(_ranges_((order, 1, 2))))
      val facts = Some(Json.obj("openai.response_id" -> "resp_a".asJson))
      def _route_(first: Json): (N.Outcome, Vector[String]) = {
        var sent = Vector.empty[String]
        val outcome = N.sendRounds(binding) { (suffix, _) =>
          sent :+= suffix
          N.contextIncomplete(binding, if (suffix.isEmpty) first else valid, facts)
        }
        outcome -> sent
      }
      When("each one is answered, and the corrected request is valid")
      Then("it is refused before its admission, corrected once, and then usable for the follow-up slot")
      (missing ++ invalid).foreach { first =>
        N.missingEvidence(binding, first) shouldBe None
        val (outcome, sent) = _route_(first)
        sent shouldBe Vector("", N.correctionSend)
        outcome.reason shouldBe "provider-context-incomplete"
        outcome.result.flatMap(N.missingEvidence(binding, _)) should not be empty
      }
      And("no correction is sent when the original input left no room for it")
      val full = binding.copy(input = material.copy(maximumBytes = material.issuedPrompt.get.length + 10).asJson)
      var count = 0
      N.sendRounds(full) { (_, _) => count += 1; N.contextIncomplete(full, missing.head, facts) }.status shouldBe "returned-unusable"
      count shouldBe 1
      And("a request without a confirmed result ends the slot, and nothing is sent again")
      val property = org.scalacheck.Prop.forAll(org.scalacheck.Gen.listOfN(2, org.scalacheck.Gen.oneOf(true, false))) { lost =>
        var sent = Vector.empty[String]
        val outcome = N.sendRounds(binding) { (suffix, _) =>
          sent :+= suffix
          if (lost(sent.size - 1)) N.Outcome("uncertain", "provider-result-unconfirmed")
          else if (suffix.startsWith(N.correctionSend)) N.Outcome("returned", "included-provider-result", facts, Some(answer))
          else N.contextIncomplete(binding, missing.head, facts)
        }
        sent == (if (lost.head) Vector("") else Vector("", N.correctionSend)) &&
          outcome.status == (if (lost.take(sent.size).contains(true)) "uncertain" else "returned") &&
          outcome.answered == Option.when(sent.size > 1)(sent.last) && outcome.earlier.toVector.flatten.map(_.suffix) == sent.init
      }
      val checked = org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default, property)
      withClue(checked.status.toString)(checked.passed shouldBe true)
      And("a valid request ends the slot after one send")
      _route_(valid)._2 shouldBe Vector("")
    }
  }

  "A request that ended before the last one" should {
    import NativeIncludedWorkAttempt as N
    val material = GoalPhaseNativeProgramRepair.Material("head", "tree", 1, 1, Vector.empty, Vector.empty, "{}", 100)
    val identities = Gen.choose(1, 8).flatMap(size => Gen.listOfN(size, Gen.alphaLowerChar).map(_.mkString("reason-", "", "")))
    val routes = Gen.oneOf("local-ollama", "openai-daily", "openai-prepaid-credit")
    /** The receipt of a request in which the workflow refused these answers. */
    def _refused_(answers: Vector[(String, String)]): Json = Json.obj("ai.task.route_attempts" -> Json.obj(
      "attempts" -> answers.zipWithIndex.map { case ((route, reason), index) => Json.obj("attempt_id" -> s"attempt-$index".asJson,
        "route" -> route.asJson, "evaluation" -> Json.obj("disposition" -> "rejected".asJson, "reason_id" -> reason.asJson,
          "answer" -> _accept)) }.asJson).noSpaces.asJson)
    val refusals = Gen.choose(1, 3).flatMap(size => Gen.listOfN(size, Gen.zip(routes, identities)).map(_.toVector))
    val unanswered = Gen.oneOf("not-dispatched", "timed-out", "terminated-failure", "uncertain")
    def _check_(property: Prop): Unit = {
      val checked = Test.check(Test.Parameters.default, property)
      withClue(checked.status.toString)(checked.passed shouldBe true)
    }

    "stay reported with its refused answers when the last request of a review gives no answer" in {
      Given("a first request with refused answers, and any second request without an answer")
      When("the review is summarized")
      Then("it names the end of the first request and every refused answer in it")
      _check_(Prop.forAll(refusals, unanswered) { (answers, status) =>
        val first = A.Outcome("context-request", "review-evidence-requested", Some(A.Receipt(None, None, _refused_(answers))))
        val text = A.summary(A.Attempt(_binding, Some(A.answeredBy(A.followupSend, Vector("" -> first), A.Outcome(status, "known-exhausted")))))
        text.contains("The request before it ended (review-evidence-requested") &&
          answers.forall((route, reason) => text.contains(s"$route answer refused: $reason"))
      })
      And("a review with an answer reports that answer only")
      val first = A.Outcome("context-request", "review-evidence-requested")
      A.summary(A.Attempt(_binding, Some(A.answeredBy(A.followupSend, Vector("" -> first), A.Outcome("completed", "included-provider-result"))))) should
        not include "The request before it"
    }

    "stay reported for a repair, also when the follow-up is a slot of its own" in {
      Given("an unusable first answer, and any correction or follow-up without an answer")
      val binding = N.Binding("session", 1, "phase-repair", "continuation", "tree", material.asJson)
      def _retained_(outcome: N.Outcome): N.Retained = N.Retained(null, binding, Some(outcome))
      When("the notice for the next worker is written")
      Then("it names the refused answers of the correction round")
      _check_(Prop.forAll(refusals, unanswered) { (answers, status) =>
        val outcome = N.Outcome(status, "known-exhausted", answered = Some(N.correctionSend),
          earlier = Some(Vector(N.EarlierSend("", "returned-unusable", "provider-context-incomplete", Some(_refused_(answers)), None))))
        val text = GoalPhaseNativeProgramRepair.Progress(_retained_(outcome), material).notice("step")
        text.contains("The request before it ended (provider-context-incomplete") &&
          answers.forall((route, reason) => text.contains(s"$route answer refused: $reason"))
      })
      And("it names the first answer before a follow-up that was not sent, and only then")
      val first = N.Outcome("returned-unusable", "provider-context-incomplete")
      def _notice_(second: N.Outcome): String = GoalPhaseNativeProgramRepair.Progress(_retained_(second), material,
        followup = Some(N.RepairFollowup(binding, first, binding, "result", Some(second)))).notice("step")
      _notice_(N.Outcome("not-dispatched", "known-exhausted")) should include ("returned-unusable (provider-context-incomplete")
      _notice_(N.Outcome("returned", "included-provider-result")) should not include "returned-unusable"
    }
  }
}
