/**
 * @since   Dec.  3, 2026
 * @version Dec. 30, 2026
 */
package org.simplemodeling.textus.smworkflow.admission

import org.scalatest.wordspec.AnyWordSpec
import io.circe.Json
import io.circe.syntax.*

@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.RuntimeTestDeclaration])
final class GoalPhaseBoundedContextSpec extends AnyWordSpec with org.scalatest.GivenWhenThen with org.scalatest.matchers.should.Matchers {
  import GoalPhaseBoundedContext.*

  "The bounded review preparation result" should {
    "keep a whole-request non-dispatch distinct from a route-local failure" in {
      import org.goldenport.Consequence
      import GoalPhaseNativeReviewAttempt.dispatchFailure

      Given("a structured failure preparing the local route and the generic adapter boundary")
      val failure = Consequence.configurationInvalid("Fixture local review is unavailable").conclusion ++
        Consequence.operationIllegal[Unit]("ai.task.generic.preparation", "Fixture preparation failed").conclusion
      val adapter = Consequence.operationIllegal[Unit]("ai.dispatch.adapter", "Fixture dispatch ended").conclusion
      val nosend = Consequence.operationIllegal[Unit](WorkflowAiDispatch.preparationNoSendCode,
        "Fixture confirms no route was sent").conclusion
      val typed = Consequence.operationIllegal[Unit]("ai.task.dispatch", "Fixture typed provider dispatch ended").conclusion

      When("the adapter receives a producer result with and without the whole-request attestation")
      val confirmed = dispatchFailure(failure ++ nosend ++ adapter)
      val unresolved = dispatchFailure(failure ++ adapter)
      Then("only the confirmed preparation failure is classified as not dispatched")
      confirmed.status shouldBe "not-dispatched"
      confirmed.reason shouldBe "provider-preparation-not-dispatched"
      dispatchFailure(failure ++ nosend ++ typed ++ adapter).status shouldBe "not-dispatched"
      unresolved.status shouldBe "configuration-error"
      unresolved.receipt.get.facts.hcursor.get[String]("dispatchEffect").toOption shouldBe Some("unconfirmed")
      dispatchFailure(adapter).status shouldBe "uncertain"
    }
  }

  "Intervening review evidence" should {
    val old = GoalPhaseOrderedProgression.Snapshot("a" * 40, "b" * 40)
    val current = GoalPhaseOrderedProgression.Snapshot("a" * 40, "c" * 40)
    val evidence = GoalPhaseNativeReview.InterveningEvidence(old, current, "result@1", "checks@1", "checks@2",
      Some(Vector(GoalPhaseNativeReview.ChangedBlob("a.scala", "100644", "100644", Some("d" * 40), Some("e" * 40), "M"))), None)
    "distinguish a known empty delta from unavailable evidence" in {
      assert(GoalPhaseNativeReview.interveningValid(evidence))
      assert(GoalPhaseNativeReview.interveningValid(evidence.copy(changes = Some(Vector.empty))))
      assert(GoalPhaseNativeReview.interveningValid(evidence.copy(changes = None, unavailableReason = Some("tree unavailable"))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(changes = None)))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(unavailableReason = Some("unknown"))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(changes = Some(evidence.changes.get ++ evidence.changes.get))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(currentCandidate = current.copy(tree = "bad"))))
      assert(!GoalPhaseNativeReview.interveningValid(evidence.copy(changes = Some(Vector(
        GoalPhaseNativeReview.ChangedBlob("b.scala", "000000", "100644", None, Some("bad"), "A"))))))
    }
  }

  "A bounded follow-up packet" should {
    val text = "first\n日本語\nthird"
    val blob = blobId("a" * 40, text).get
    val source = EvidenceSource("a.scala", "tree", blob, text)
    val binding = FollowupBinding("work@1", "tree", "criterion-1", Vector("a.scala"), "earlier context", Vector.empty)
    val request = FollowupRequest("work@1", "tree", "criterion-1", 1, Vector(EvidenceRange("a.scala", 2, 2)))
    "preserve previous context and append only selected pinned lines" in {
      val packet = resolveFollowup(binding, request, Vector(source), 100000).toOption.get
      val parsed = io.circe.parser.parse(packet.encoded).toOption.get.hcursor
      assert(parsed.get[String]("prior").contains(binding.prior))
      val extraOnly = resolveFollowup(binding, request, Vector(source), 100000, includePrior = false).toOption.get
      assert(io.circe.parser.parse(extraOnly.encoded).toOption.get.hcursor.get[String]("prior").isLeft)
      assert(parsed.downField("ranges").downArray.get[String]("text").contains("日本語\n"))
      assert(packet.bytes == packet.encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
    }
    "refuse crossed context, stale sources, duplicates and unavailable ranges" in {
      assert(resolveFollowup(binding, request.copy(work = "other"), Vector(source), 100000) == Left("crossed-context"))
      assert(resolveFollowup(binding, request.copy(candidate = "other"), Vector(source), 100000) == Left("crossed-context"))
      assert(resolveFollowup(binding, request.copy(criterion = "other"), Vector(source), 100000) == Left("crossed-context"))
      assert(resolveFollowup(binding, request.copy(round = 2), Vector(source), 100000) == Left("unsupported-round"))
      assert(resolveFollowup(binding, request, Vector(source.copy(candidate = "other")), 100000) == Left("crossed-source"))
      assert(resolveFollowup(binding, request, Vector(source.copy(text = "changed")), 100000) == Left("source-identity-mismatch"))
      assert(resolveFollowup(binding, request, Vector.empty, 100000) == Left("source-unavailable"))
      assert(resolveFollowup(binding, request.copy(ranges = Vector(EvidenceRange("a.scala", 5, 5))), Vector(source), 100000) == Left("range-unavailable"))
      assert(resolveFollowup(binding.copy(priorRanges = request.ranges), request, Vector(source), 100000) == Left("duplicate-evidence"))
      assert(resolveFollowup(binding, request.copy(ranges = request.ranges ++ request.ranges), Vector(source), 100000) == Left("duplicate-evidence"))
    }
    "gate the complete UTF-8 packet at both route byte boundaries" in {
      val empty = binding.copy(prior = "")
      val overhead = resolveFollowup(empty, request, Vector(source), 600000).toOption.get.bytes
      Vector(100000, 524288).foreach { limit =>
        val exact = empty.copy(prior = "x" * (limit - overhead))
        assert(resolveFollowup(exact, request, Vector(source), limit).toOption.get.bytes == limit)
        assert(resolveFollowup(exact.copy(prior = exact.prior + "x"), request, Vector(source), limit) == Left("encoded-limit-exceeded"))
      }
    }
    "use the limit that the caller read from the configuration" in {
      Given("a packet and limits that are no standard size")
      val bytes = resolveFollowup(binding, request, Vector(source), 100000).map(_.bytes).getOrElse(fail("no packet"))
      When("the limit is the size of the packet, and one byte less")
      Then("only the smaller limit refuses the packet")
      resolveFollowup(binding, request, Vector(source), bytes).map(_.bytes) shouldBe Right(bytes)
      resolveFollowup(binding, request, Vector(source), bytes - 1) shouldBe Left("encoded-limit-exceeded")
    }
  }

  "A review check-evidence request" should {
    "parse only an issued check and reject crossed identities and invalid ranges" in {
      val packet = Json.obj("schema" -> Json.fromString("sm-workflow.supplied-review.v2"),
        "continuationId" -> Json.fromString("work"), "candidate" -> Json.obj("tree" -> Json.fromString("tree")),
        "checksReceipt" -> Json.fromString("checks"),
        "review" -> Json.obj("checks" -> Json.arr(Json.obj("identity" -> Json.fromString("compile")))),
        "coverage" -> Json.obj("groups" -> Json.arr(Json.obj("criteria" -> Json.arr(Json.fromString("C1")))))).noSpaces
      val details = Json.obj("candidate" -> Json.fromString("tree"), "continuation" -> Json.fromString("work"),
        "criterion" -> Json.fromString("C1"), "checksReceipt" -> Json.fromString("checks"),
        "checkIdentity" -> Json.fromString("compile"), "stream" -> Json.fromString("stderr"),
        "firstLine" -> Json.fromInt(2), "lastLine" -> Json.fromInt(5))
      def result(value: Json) = Json.obj("outcome" -> Json.fromString("insufficient-context"),
        "summary" -> Json.fromString("Need the compiler output"), "findings" -> Json.arr(), "missingEvidence" -> value)
      val parsed = GoalPhaseApiReview.reviewMissingEvidence(packet, result(details), "work", "tree", "checks").get
      assert(parsed.asJson.as[GoalPhaseNativeReviewAttempt.CheckEvidenceRequest].toOption.contains(parsed))
      assert(GoalPhaseApiReview.reviewMissingEvidence(packet, result(details), "work", "other", "checks").isEmpty)
      assert(GoalPhaseApiReview.reviewMissingEvidence(packet, result(details), "work", "tree", "other").isEmpty)
      assert(GoalPhaseApiReview.reviewMissingEvidence(packet, result(details.mapObject(_.add("checkIdentity", Json.fromString("other")))), "work", "tree", "checks").isEmpty)
      assert(GoalPhaseApiReview.reviewMissingEvidence(packet, result(details.mapObject(_.add("lastLine", Json.fromInt(600)))), "work", "tree", "checks").isEmpty)
    }
  }

  "Retained check capture slicing" should {
    "keep exact UTF-8 line bytes and refuse truncated and unavailable output" in {
      import org.goldenport.cncf.processexecution.ProcessExecutionCapture
      val bytes = "first\n日本語\nthird".getBytes(java.nio.charset.StandardCharsets.UTF_8).toVector
      val capture = ProcessExecutionCapture(bytes, bytes.size.toLong, false)
      assert(GoalPhaseNativeReviewAttempt.checkCaptureSlice(capture, 2, 2).contains("日本語\n"))
      assert(GoalPhaseNativeReviewAttempt.checkCaptureSlice(capture, 4, 4).isEmpty)
      assert(GoalPhaseNativeReviewAttempt.checkCaptureSlice(capture.copy(truncated = true), 1, 1).isEmpty)
      assert(GoalPhaseNativeReviewAttempt.checkCaptureSlice(capture.copy(content = Vector(0xff.toByte)), 1, 1).isEmpty)
    }
  }

  "Versioned review follow-up checkpoints" should {
    "preserve the first receipt and never treat an intent or uncertainty as a new send" in {
      import org.goldenport.cncf.workflow.ContextReference
      val binding = GoalPhaseNativeReviewAttempt.Binding("session", 10, "ReviewStep", Some("step"),
        ContextReference("plan", "2"), "30", "repo", 1,
        GoalPhaseOrderedProgression.Snapshot("head", "tree"), "checks",
        "session:native-review-api:10", "session:ordered-review:12", 13, Some("origin"), None)
      val v2 = binding.copy(revision = 15, continuation = "session:ordered-review:14", followupSlotsVersion = Some(2))
      val v2Intent = GoalPhaseNativeReviewAttempt.Attempt(v2, None)
      assert(GoalPhaseNativeReviewAttempt.codec.decode(GoalPhaseNativeReviewAttempt.codec.encode(v2Intent)).contains(v2Intent))
      val legacyIntent = GoalPhaseNativeReviewAttempt.Attempt(binding, None)
      assert(GoalPhaseNativeReviewAttempt.codec.decode(GoalPhaseNativeReviewAttempt.codec.encode(legacyIntent)).contains(legacyIntent))
      assert(GoalPhaseNativeReviewAttempt.codec.decode(GoalPhaseNativeReviewAttempt.codec.encode(v2Intent.copy(binding = v2.copy(revision = 13)))).isLeft)
      val resource = WorkflowRetainedWork.resource(WorkflowRetainedWork.Reference(WorkflowRetainedWork.schema,
        "sm-workflow", "GoalPhaseWorkflow", "1", binding.session, binding.continuation, binding.revision.toString,
        GoalPhaseNativeRun.completionOperation.operation, GoalPhaseNativeWork.inputCodec.typeIdentity))
      val facts = Map("ai.execution.provider" -> "openai", "ai.execution.model" -> "gpt-6-astra",
        "ai.usage.reservation_basis" -> "verified-daily-reservation", "openai.response_id" -> "resp_test",
        "ai.task.contract" -> "textus-ai.bounded-included-task.v1", "ai.task.kind" -> "independent-review",
        "ai.task.id" -> binding.attempt, "ai.task.continuation" -> binding.continuation, "ai.task.input-reference" -> resource)
      val receipt = GoalPhaseNativeReviewAttempt.Receipt(Some("openai"), Some("gpt-6-astra"),
        Json.obj(facts.toVector.map((key, value) => key -> Json.fromString(value))*))
      val request = GoalPhaseNativeReviewAttempt.CheckEvidenceRequest("tree", binding.continuation, "C1", "checks", "compile", "stderr", 1, 2)
      val first = GoalPhaseNativeReviewAttempt.Outcome("context-request", "review-evidence-requested", Some(receipt), missingEvidence = Some(request))
      val original = GoalPhaseNativeReviewAttempt.Attempt(binding, Some(first))
      val intent = GoalPhaseNativeReviewAttempt.followupIntent(original).toOption.get
      assert(intent.requestId != binding.attempt)
      assert(GoalPhaseNativeReviewAttempt.followupCodec.decode(GoalPhaseNativeReviewAttempt.followupCodec.encode(intent)).contains(intent))
      val material = Json.obj("schema" -> Json.fromString("sm-workflow.review-check-followup.v1"),
        "request" -> Json.obj(), "evidence" -> Json.obj("text" -> Json.fromString("日本語"))).noSpaces
      val originalPrompt = "fixture-initial-review-only"
      assert(GoalPhaseNativeReviewAttempt.followupPrompt(first, Left("source-unavailable"), originalPrompt, 100000) == Left("followup-first-usage-unavailable"))
      val withUsage = first.copy(receipt = Some(receipt.copy(facts = receipt.facts.mapObject(_.add("ai.usage.input_tokens", Json.fromString("10"))
        .add("ai.usage.output_tokens", Json.fromString("4")).add("ai.usage.total_tokens", Json.fromString("14"))))))
      assert(GoalPhaseNativeReviewAttempt.followupPrompt(withUsage, Left("source-unavailable"), originalPrompt, 100000) == Left("source-unavailable"))
      assert(GoalPhaseNativeReviewAttempt.followupPrompt(withUsage, Left("crossed-context"), originalPrompt, 100000) == Left("crossed-context"))
      val prompt = GoalPhaseNativeReviewAttempt.followupPrompt(withUsage, Right(material), originalPrompt, 100000).toOption.get
      val continued = GoalPhaseNativeReviewAttempt.followupPrompt(withUsage, Right(material), originalPrompt, 100000, retainedByProvider = true).toOption.get
      assert(!continued.contains(originalPrompt) && continued.contains("日本語"))
      assert(prompt.startsWith(originalPrompt) && prompt.contains("日本語"))
      val largeMaterial = Json.obj("schema" -> Json.fromString("sm-workflow.review-check-followup.v1"),
        "request" -> Json.obj(), "evidence" -> Json.obj("text" -> Json.fromString("x" * (250 * 1024)))).noSpaces
      val largePrior = "p" * (300 * 1024)
      assert(GoalPhaseNativeReviewAttempt.followupPrompt(withUsage, Right(largeMaterial), largePrior,
        524288, retainedByProvider = true).isRight)
      assert(GoalPhaseNativeReviewAttempt.followupPrompt(withUsage, Right(largeMaterial), largePrior,
        524288) == Left("followup-input-limit-exceeded"))
      assert(GoalPhaseNativeReviewAttempt.followupPrompt(withUsage, Right(material), originalPrompt, 1) == Left("followup-input-limit-exceeded"))
      val inconsistent = withUsage.copy(receipt = withUsage.receipt.map(r => r.copy(facts = r.facts.mapObject(
        _.add("ai.usage.total_tokens", Json.fromString("15"))))))
      assert(GoalPhaseNativeReviewAttempt.followupPrompt(inconsistent, Right(material), originalPrompt, 100000) == Left("followup-first-usage-unavailable"))
      val totalonly = first.copy(receipt = Some(receipt.copy(facts = receipt.facts.mapObject(
        _.add("ai.usage.total_tokens", Json.fromString("15")).add("ai.usage.total_tokens_source", Json.fromString("observed"))))))
      GoalPhaseNativeReviewAttempt.followupPrompt(totalonly, Right(material), originalPrompt, 100000).isRight shouldBe true
      val estimated = totalonly.copy(receipt = totalonly.receipt.map(r => r.copy(facts = r.facts.mapObject(
        _.add("ai.usage.total_tokens_source", Json.fromString("estimated"))))))
      GoalPhaseNativeReviewAttempt.followupPrompt(estimated, Right(material), originalPrompt, 100000) shouldBe Left("followup-first-usage-unavailable")
      val omitted = GoalPhaseNativeReviewAttempt.followupResult(intent, GoalPhaseNativeReviewAttempt.skippedFollowup(first)).toOption.get
      assert(omitted.binding.continuation == binding.continuation && omitted.first == first)
      assert(omitted.second.exists(_.reason == "followup-not-configured"))
      val finalFirst = GoalPhaseNativeReviewAttempt.Outcome("completed", "included-provider-result", Some(receipt),
        Some(GoalPhaseNativeWork.Result("accept", "review complete", Vector.empty)))
      val finalIntent = GoalPhaseNativeReviewAttempt.followupIntent(GoalPhaseNativeReviewAttempt.Attempt(binding, Some(finalFirst))).toOption.get
      val finalSkipped = GoalPhaseNativeReviewAttempt.followupResult(finalIntent, GoalPhaseNativeReviewAttempt.skippedFollowup(finalFirst)).toOption.get
      assert(finalSkipped.binding.continuation == binding.continuation && finalSkipped.first == finalFirst)
      assert(finalSkipped.second.exists(_.reason == "followup-not-required"))
      val secondFacts = facts.updated("ai.task.id", intent.requestId).updated("openai.response_id", "resp_second")
      val secondReceipt = GoalPhaseNativeReviewAttempt.Receipt(Some("openai"), Some("gpt-6-astra"),
        Json.obj(secondFacts.toVector.map((key, value) => key -> Json.fromString(value))*))
      val secondVerdict = GoalPhaseNativeReviewAttempt.Outcome("completed", "included-provider-result", Some(secondReceipt),
        Some(GoalPhaseNativeWork.Result("accept", "review complete", Vector.empty)))
      val finished = GoalPhaseNativeReviewAttempt.followupResult(intent, secondVerdict).toOption.get
      val usageIntent = GoalPhaseNativeReviewAttempt.followupIntent(GoalPhaseNativeReviewAttempt.Attempt(binding, Some(withUsage))).toOption.get
      val countedReceipt = secondReceipt.copy(facts = secondReceipt.facts.mapObject(_.add("ai.usage.input_tokens", Json.fromString("20"))
        .add("ai.usage.output_tokens", Json.fromString("3"))))
      val counted = GoalPhaseNativeReviewAttempt.followupResult(usageIntent, secondVerdict.copy(receipt = Some(countedReceipt))).toOption.get
      assert(GoalPhaseNativeReviewAttempt.combinedFollowupUsage(counted).contains((30L, 7L)))
      assert(finished.first == first && finished.second.contains(secondVerdict))
      assert(GoalPhaseNativeReviewAttempt.followupResult(intent, secondVerdict.copy(receipt = Some(receipt))).isLeft)
      assert(GoalPhaseNativeReviewAttempt.followupResult(intent, secondVerdict.copy(receipt = Some(secondReceipt.copy(
        facts = secondReceipt.facts.mapObject(_.add("ai.task.continuation", Json.fromString("crossed"))))))).isLeft)
      val uncertain = GoalPhaseNativeReviewAttempt.Outcome("uncertain", "provider-result-unconfirmed")
      val done = GoalPhaseNativeReviewAttempt.followupResult(intent, uncertain).toOption.get
      assert(done.first == first && done.second.contains(uncertain))
      assert(GoalPhaseNativeReviewAttempt.followupResult(done, uncertain).isLeft)
      assert(GoalPhaseNativeReviewAttempt.followupCodec.decode(GoalPhaseNativeReviewAttempt.followupCodec.encode(done)).contains(done))
      assert(GoalPhaseNativeReviewAttempt.followupCodec.decode(GoalPhaseNativeReviewAttempt.followupCodec.encode(intent.copy(requestId = "crossed"))).isLeft)
    }
  }

  "Repair follow-up context" should {
    "retain the actual issued range and resolve only a new range from retained candidate blobs" in {
      import GoalPhaseNativeProgramRepair.given
      val tree = "a" * 40
      val source = "one\ntwo\nthree\nfour"
      val blob = blobId(tree, source).get
      val initial = Json.obj("candidate" -> Json.fromString(tree), "continuation" -> Json.fromString("work"),
        "failedCheck" -> Json.obj("identity" -> Json.fromString("compile")),
        "candidatePaths" -> Json.arr(Json.fromString("a.scala")),
        "sourceRanges" -> Json.arr(Json.obj("path" -> Json.fromString("a.scala"), "blob" -> Json.fromString(blob),
          "firstLine" -> Json.fromInt(1), "lastLine" -> Json.fromInt(2), "text" -> Json.fromString("one\ntwo"))))
      val issued = "bounded instructions\n" + initial.noSpaces
      val material = GoalPhaseNativeProgramRepair.Material("head", tree, 1, 2, Vector.empty,
        Vector(GoalPhaseNativeProgramRepair.SourceFile("a.scala", source)), "retained-work", 100000,
        Some("bounded"), Some(issued))
      val binding = NativeIncludedWorkAttempt.Binding("session", 1, "phase-repair", "work", tree, material.asJson)
      def request(first: Int, last: Int) = Json.obj("outcome" -> Json.fromString("insufficient-context"),
        "missingEvidence" -> Json.obj("candidate" -> Json.fromString(tree), "continuation" -> Json.fromString("work"),
          "reason" -> Json.fromString("need additional source"), "ranges" -> Json.arr(Json.obj(
            "path" -> Json.fromString("a.scala"), "firstLine" -> Json.fromInt(first), "lastLine" -> Json.fromInt(last)))))
      val packet = GoalPhaseNativeProgramRepair.prepareRepairFollowup(binding, material, request(3, 3), 100000).toOption.get
      val json = io.circe.parser.parse(packet.encoded).toOption.get.hcursor
      assert(json.get[String]("prior").contains(issued))
      assert(json.downField("ranges").downArray.get[String]("text").contains("three\n"))
      assert(GoalPhaseNativeProgramRepair.prepareRepairFollowup(binding, material, request(2, 3), 100000) == Left("duplicate-evidence"))
      assert(GoalPhaseNativeProgramRepair.prepareRepairFollowup(binding.copy(candidate = "other"), material, request(3, 3), 100000).isLeft)
      assert(GoalPhaseNativeProgramRepair.prepareRepairFollowup(binding, material.copy(issuedPrompt = None), request(3, 3), 100000).isLeft)
      val extra = GoalPhaseNativeProgramRepair.prepareRepairFollowup(binding, material, request(3, 3), 100000, includePrior = false).toOption.get
      val first = NativeIncludedWorkAttempt.Outcome("returned-unusable", "provider-context-incomplete",
        Some(Json.obj("openai.response_id" -> Json.fromString("resp_first"))), Some(request(3, 3)))
      val second = binding.copy(requestSuffix = Some("followup-1"))
      val result = NativeIncludedWorkAttempt.Outcome("returned", "included-provider-result")
      val retained = NativeIncludedWorkAttempt.Retained(null, second, Some(result))
      val followup = NativeIncludedWorkAttempt.RepairFollowup(binding, first, second, "result", Some(result),
        Some(GoalPhaseNativeProgramRepair.followupEvidenceHash(extra.encoded)))
      val progress = GoalPhaseNativeProgramRepair.Progress(retained, material, followup = Some(followup))
      assert(GoalPhaseNativeProgramRepair.followupEditRanges(progress).map(_.path) == Vector("a.scala"))
      assert(GoalPhaseNativeProgramRepair.followupEditRanges(progress.copy(followup = Some(followup.copy(editEvidenceSha256 = None)))).isEmpty)
      assert(GoalPhaseNativeProgramRepair.followupEditRanges(progress.copy(followup = Some(followup.copy(editEvidenceSha256 = Some("0" * 64))))).isEmpty)
      assert(GoalPhaseNativeProgramRepair.followupEditRanges(progress.copy(material = material.copy(tree = "b" * 40))).isEmpty)
    }
  }

  "Repair follow-up checkpoints" should {
    "round trip distinct request identities and refuse crossed candidates" in {
      val first = NativeIncludedWorkAttempt.Binding("session", 1, "phase-repair", "work", "tree", Json.obj())
      val second = first.copy(requestSuffix = Some("followup-1"))
      val skipped = NativeIncludedWorkAttempt.Outcome("not-dispatched", "followup-not-required")
      val checkpoint = NativeIncludedWorkAttempt.RepairFollowup(first, skipped, second, "intent", None)
      assert(!NativeIncludedWorkAttempt.repairFollowupCodec.encode(checkpoint).hcursor.downField("payload").keys.get.toSet.contains("editEvidenceSha256"))
      assert(NativeIncludedWorkAttempt.identity(first) != NativeIncludedWorkAttempt.identity(second))
      assert(NativeIncludedWorkAttempt.repairFollowupCodec.decode(
        NativeIncludedWorkAttempt.repairFollowupCodec.encode(checkpoint)).contains(checkpoint))
      val done = NativeIncludedWorkAttempt.repairFollowupResult(checkpoint,
        NativeIncludedWorkAttempt.Outcome("not-dispatched", "followup-evidence-unavailable")).toOption.get
      assert(done.first == first && done.second == second)
      assert(NativeIncludedWorkAttempt.repairFollowupResult(done, skipped).isLeft)
      assert(NativeIncludedWorkAttempt.repairFollowupCodec.decode(
        NativeIncludedWorkAttempt.repairFollowupCodec.encode(done.copy(second = second.copy(candidate = "other")))).isLeft)
    }
  }

  "Candidate-bound edits" should {
    val files = Vector("a.scala" -> "alpha beta gamma", "b.scala" -> "delta")
    "apply distinct edits to original text in reverse position order" in {
      assert(applyEdits("tree", "tree", files, Vector(Edit("a.scala", "alpha", "A"),
        Edit("a.scala", "gamma", "G"))) == Right(Vector("a.scala" -> "A beta G")))
    }
    "reject stale candidates, missing and unowned content" in {
      assert(applyEdits("tree", "other", files, Vector(Edit("a.scala", "alpha", "A"))) == Left("stale-candidate"))
      assert(applyEdits("tree", "tree", files, Vector(Edit("a.scala", "missing", "A"))) == Left("stale-edit"))
      assert(applyEdits("tree", "tree", files, Vector(Edit("c.scala", "alpha", "A"))) == Left("unowned-path"))
    }
    "reject ambiguous and overlapping edits before changing any file" in {
      assert(applyEdits("tree", "tree", Vector("a" -> "aaaa"), Vector(Edit("a", "aa", "b"))) == Left("ambiguous-edit"))
      assert(applyEdits("tree", "tree", files, Vector(Edit("a.scala", "alpha beta", "A"),
        Edit("a.scala", "beta gamma", "B"))) == Left("overlapping-edits"))
    }
  }

  "Diagnostic context selection" should {
    val sources = Vector("src/a.scala" -> (1 to 10).map(i => s"line $i").mkString("\n"))
    "retain the indicated candidate lines with their pinned coordinates" in {
      assert(diagnosticRanges(sources, "[error] /repo/src/a.scala:5:7: bad type", 1) ==
        Right(Vector(Range("src/a.scala", 4, 6, "line 4\nline 5\nline 6"))))
    }
    "select a localized diagnostic from a multi-file candidate" in {
      val multi = sources :+ ("src/b.scala" -> "unrelated source")
      assert(diagnosticRanges(multi, "[error] /repo/src/a.scala:5:7: bad type", 1) ==
        Right(Vector(Range("src/a.scala", 4, 6, "line 4\nline 5\nline 6"))))
    }
    "refuse missing and invalid locations rather than invent context" in {
      assert(diagnosticRanges(sources, "[error] compilation failed", 1) == Left("diagnostic-location-unavailable"))
      assert(diagnosticRanges(sources, "src/a.scala:11: bad type", 1) == Left("diagnostic-out-of-range"))
    }
    "resolve a named review finding against unique candidate declarations and reject ambiguity" in {
      Given("an owned validation implementation, its test and an unrelated file")
      val files = Vector(
        "src/main/WorkflowSbtValidation.scala" -> "object WorkflowSbtValidation {\n  def commonObservationMatches = false\n}",
        "src/test/WorkflowSbtValidationSpec.scala" -> "object WorkflowSbtValidationSpec {\n  WorkflowSbtValidation.commonObservationMatches\n}",
        "src/main/Unrelated.scala" -> "object Unrelated")
      val finding = "WorkflowSbtValidation.commonObservationMatches loses the selected scoped input."
      When("the location-free finding is resolved in the immutable candidate")
      val resolved = reviewFindingRanges(files, Vector(finding), 0).get
      Then("the exact declaration and related test are retained, and conflicting definitions are refused")
      resolved.map(r => r.path -> r.firstLine) shouldBe Vector(files(0)._1 -> 2, files(1)._1 -> 2)
      reviewFindingRanges(files, Vector(finding, "Some other issue"), 0) shouldBe None
      reviewFindingRanges(files.updated(0, files(0)._1 -> (files(0)._2 + "\n  def commonObservationMatches = true")),
        Vector(finding), 0) shouldBe None
    }
    "bind source bytes to their Git blob identity" in {
      assert(blobId("a" * 40, "hello\n").contains("ce013625030ba8dba906f756967f9e9ca394464a"))
      assert(blobId("invalid", "hello\n").isEmpty)
    }
    "retain the candidate-bound packet for local or API routing under the common ceiling" in {
      val full = "x" * 150000
      val bounded = "é" * 50000
      val apiSizedBounded = bounded + "x"
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(full, Some(bounded), 524288) == ((bounded, true)))
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(full, Some(apiSizedBounded), 524288) ==
        ((apiSizedBounded, true)))
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(fail("Whole files were assembled"), Some(bounded), 524288) ==
        ((bounded, true)))
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(full, Some(bounded), 99999) == ((full, false)))
      assert(GoalPhaseNativeProgramRepair.selectFirstPrompt(full, None, 524288) == ((full, false)))
    }
  }

  "Bounded declaration evidence" should {
    import WorkflowEvidenceForm.{Candidate, Collection, Item, Origin, Request, TaskKind}
    import WorkflowEvidenceSelection.{Index, SourceFile}

    val path = "src/test/scala/Fixture.scala"
    val body = "  def producerClasspath: String = {\n    val selected = \"release\"\n    selected\n  }"
    val source = "object Fixture {\n" + body + "\n}\n"
    val candidate = Candidate("fixture", "a" * 40)
    val blob = blobId(candidate.revision, source).get

    "send the complete listed declaration and refuse the same body by alias, a crossed candidate, and an oversized answer" in {
      Given("a first-round manifest that lists a symbol signature derived from the retained candidate")
      val index = Index.of(Vector(SourceFile(path, blob, source)))
      val definition = index.named("producerClasspath").head
      val symbol = Item("definition:fixture", Vector.empty, Origin.Inference, candidate,
        WorkflowEvidenceSelection.symbol(definition), Some(WorkflowEvidenceSelection.unconfirmed("definition", blob)))
      val collection = Collection(Request(TaskKind.Review, candidate, Vector.empty), Vector(symbol), Vector.empty)
      val request = FirstRequest(collection, Vector.empty, index, "Review the candidate.")
      val first = prepareFirst(request, Budget.free(100000), Vector.empty).fold(value => fail(value.reason), identity)
      val id = first.manifest.available.head.id

      When("the provider requests the listed entry using its manifest ID")
      val answer = followupById(first, request, candidate, Vector(id), request.instructions).fold(fail(_), identity)
      val fact = io.circe.parser.parse(answer.encoded).toOption.get.hcursor.downField("evidence").downArray.downField("fact")
      Then("the answer contains the body and its exact candidate location")
      fact.downField("content").get[String]("text").toOption shouldBe Some(body)
      fact.downField("location").get[String]("source").toOption shouldBe Some(path)
      fact.downField("location").get[Vector[Int]]("lines").toOption shouldBe Some(Vector(2, 5))
      And("a name or line-range alias of the answered declaration cannot consume another round")
      Vector("Fixture.producerClasspath", path + ":2-5").foreach { alias =>
        followupById(first, request, candidate, Vector(alias), request.instructions, earlier = Vector(answer)) shouldBe Left("duplicate-evidence")
      }
      followupById(first, request, candidate.copy(revision = "b" * 40), Vector(id), request.instructions) shouldBe Left("crossed-context")
      followupById(first, request.copy(index = Index.of(Vector.empty)), candidate, Vector(id), request.instructions) shouldBe Left("source-unavailable")
      val other = Index.of(Vector(SourceFile(path, "b" * 40, source.replace("release", "changed"))))
      followupById(first, request.copy(index = other), candidate, Vector(id), request.instructions) shouldBe Left("unauthorized-evidence")
      val narrow = first.copy(budget = first.budget.copy(inputBytes = answer.bytes - 1, reserveBytes = 0))
      followupById(narrow, request, candidate, Vector(id), request.instructions) shouldBe Left("input-byte-limit-exceeded")
    }

    "project a complete named definition beside the corresponding validation stdout as read-only repair evidence" in {
      Given("a candidate definition named in an independent finding and output attributed to a retained test check")
      val index = Index.of(Vector(SourceFile(path, blob, source)))
      val findings = Vector("Fixture.producerClasspath must bind the selected artifact.")
      val snapshot = GoalPhaseOrderedProgression.Snapshot("b" * 40, candidate.revision)
      val validation = GoalPhaseNativeValidation.Payload("40", "fixture-step", snapshot, Vector.empty, Vector.empty, Some("passed"))
      val review = GoalPhaseNativeReview.Prior("ReviewStep", Some(validation.step), 1L, snapshot,
        "session:ordered-validation:40:validation", "review-result", "1", GoalPhaseNativeWork.Result("repair", "Fixture", findings))
      val check = Json.obj("identity" -> "test-only".asJson, "executionId" -> "retained-id".asJson,
        "stream" -> "stdout".asJson, "stdout" -> "selected release\nSix tests passed.".asJson)

      When("the authorized validation output and named source are projected for the scoped repair")
      val definitions = reviewFindingDefinitions(findings, Right(index), 1024)
      val (subject, matched) = GoalPhaseNativeProgramRepair.reviewEvidenceSource(
        "session", "session", 43L, review.step, validation, Vector(review)).get
      val packet = GoalPhaseNativeProgramRepair.reviewEvidencePacket(matched.checksReceipt, 43L,
        Vector(check), definitions).hcursor
      val declaration = packet.downField("readOnlyDefinitions").downArray

      Then("the provider receives the actual output, receipt, and whole declaration with no editable ranges in this evidence")
      subject shouldBe WorkflowValidationOutput.Subject("session", snapshot.tree, Some(snapshot.head),
        WorkflowValidationOutput.Scope.Snapshot(review.step, 43L))
      packet.get[String]("validationReceipt").toOption shouldBe Some("session:ordered-validation:40:validation")
      packet.get[Long]("validationRevision").toOption shouldBe Some(43L)
      packet.downField("checks").downArray.get[String]("stdout").toOption shouldBe Some("selected release\nSix tests passed.")
      declaration.get[String]("path").toOption shouldBe Some(path)
      declaration.get[String]("blob").toOption shouldBe Some(blob)
      declaration.get[Int]("firstLine").toOption shouldBe Some(2)
      declaration.get[Int]("lastLine").toOption shouldBe Some(5)
      declaration.get[String]("text").toOption shouldBe Some(body)
      packet.downField("sourceRanges").succeeded shouldBe false
      And("a definition that will not fit or whose name is ambiguous gets a reason")
      reviewFindingDefinitions(findings, Right(index), 1).head.hcursor.get[String]("unavailable").toOption shouldBe Some("diagnostic-limit-exceeded")
      val ambiguous = Index.of(Vector(SourceFile(path, blob, source), SourceFile("src/test/other/Fixture.scala", blob, source)))
      reviewFindingDefinitions(findings, Right(ambiguous), 1024).head.hcursor.get[String]("unavailable").toOption shouldBe
        Some("declaration-unavailable-or-ambiguous")
      And("crossed validation owners, receipts, Steps, heads and trees cannot reach capture selection")
      GoalPhaseNativeProgramRepair.reviewEvidenceSource("session", "other", 43L, review.step, validation, Vector(review)) shouldBe None
      Vector(review.copy(checksReceipt = "session:ordered-validation:41:validation"), review.copy(step = Some("other")),
        review.copy(candidate = snapshot.copy(head = "c" * 40)), review.copy(candidate = snapshot.copy(tree = "c" * 40)))
        .foreach(prior => GoalPhaseNativeProgramRepair.reviewEvidenceSource(
          "session", "session", 43L, review.step, validation, Vector(prior)) shouldBe None)
    }

    "admit a finite literal selection and reject unknown fields, duplicate checks and unsafe or overlapping ranges" in {
      import GoalPhaseReviewMaterial.{Selection, SourceRange}

      Given("a typed request for one test check, a named Scala declaration, and exact candidate source lines")
      val range = SourceRange("project/Build.scala", 19, 20)
      val selection = Selection(Vector("test-only"), Vector("Fixture.producerClasspath"), Vector(range))

      When("the request is decoded at the wire boundary")
      val wire = selection.asJson
      val malformed = Vector(wire.mapObject(_.add("unexpected", Json.True)),
        selection.copy(checks = Vector("test-only", "test-only")).asJson,
        selection.copy(sourceRanges = Vector(range.copy(path = "../Build.scala"))).asJson,
        selection.copy(sourceRanges = Vector(range.copy(path = "./project/Build.scala"))).asJson,
        selection.copy(sourceRanges = Vector(range.copy(path = "project/.env"))).asJson,
        selection.copy(sourceRanges = Vector(range.copy(firstLine = 0))).asJson,
        selection.copy(sourceRanges = Vector(range, range.copy(firstLine = 20, lastLine = 22))).asJson,
        selection.copy(sourceRanges = Vector(range.copy(lastLine = 420))).asJson)

      Then("only the exact bounded selection can name evidence")
      wire.as[Selection].toOption shouldBe Some(selection)
      malformed.foreach(value => value.as[Selection].isLeft shouldBe true)
    }

    "bind explicit read-only material to its issued review and disclose unavailable source, output and budget" in {
      import GoalPhaseReviewMaterial.{Selection, SourceRange}
      import org.goldenport.cncf.action.ActionCall
      import org.goldenport.cncf.context.ExecutionContext
      import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
      import GoalPhaseOrderedProgression.{Plan, Snapshot, Step}
      import GoalPhaseNativeValidation.{Check, Payload, Saved}

      Given("an issued review bound to a passed saved validation and candidate source contains its declared function and build binding")
      val session = "session"
      val step = "fixture-step"
      val snapshot = Snapshot("b" * 40, candidate.revision)
      val build = "build.sbt"
      val phase = "docs/fixture-phase.md"
      val missing = "docs/fixture-checklist.md"
      val unrelated = "docs/unrelated.md"
      val component = "project/FixtureBuild.scala"
      val commentonly = "project/CommentOnly.scala"
      val stepplan = Step(step, "Fixture", Vector("src/test/scala", build), Vector.empty, Vector("test-only"))
      val plan = Plan("fixture-plan", "1", "phase", "repo", Vector(stepplan), Vector.empty)
      val receipt = session + ":ordered-validation:40:validation"
      val documents = GoalPhaseDocumentSource.Bound(GoalPhaseDocumentSource.Source(phase, missing),
        Vector(GoalPhaseDocumentPlan.Binding(step, Vector("fixture-criterion"))),
        Vector(GoalPhaseDocumentPlan.Item("fixture-criterion", "Retain the exact review evidence", false)))
      val input = GoalPhaseNativeWork.Request(session, "43", "ReviewStep", Some(step), 1L, "Fixture", plan,
        snapshot, Vector.empty, Some(snapshot), Some(receipt), None, documents = Some(documents))
      val record = InstanceRecord(InstanceIdentity(session), GoalPhaseRuntimeCatalog.loadC().toOption.get.definition,
        InstanceRevision(43), Lifecycle.NotStarted, None, CorrelationReference("fixture"), CausationReference("fixture"),
        None, None, None, Vector.empty)
      val check = Check("test-only", 1, WorkflowSbtValidation.Kind.TestOnly)
      val saved = Saved(record, Payload("40", step, snapshot, Vector(check), Vector.empty, Some("passed")))
      val buildtext = "selectedVersion := \"0.3.9\"\nAPI_KEY=fixture-value-never-send\n" +
        "settings(FixtureBuild.settings)\nval display = \"CommentOnly.settings\"\n// CommentOnly.settings\n"
      val buildblob = blobId(candidate.revision, buildtext).get
      val extras = Vector(phase -> "# Captured Phase document\n", unrelated -> "unrelated tracked bytes\n",
        component -> "object FixtureBuild {\n  val settings = Seq.empty\n}\n",
        commentonly -> "object CommentOnly {\n  val settings = Seq.empty\n}\n",
        "src/external/ExternalBuild.scala" -> "object ExternalBuild {\n  def manifest = \"qualified lineage\"\n  def hiddenBytes = \"unspecified\"\n}\n")
      val index = Index.of(Vector(SourceFile(path, blob, source), SourceFile(build, buildblob, buildtext)) ++
        extras.map((file, text) => SourceFile(file, blobId(candidate.revision, text).get, text)))
      val selection = Selection(Vector("test-only", "crossed-check"),
        Vector("Fixture.producerClasspath", "ExternalBuild.manifest"), Vector(SourceRange(build, 1, 1), SourceRange(build, 2, 2),
          SourceRange(build, 99, 99), SourceRange(missing, 1, 1), SourceRange(component, 2, 2), SourceRange(commentonly, 2, 2),
          SourceRange(phase, 1, 1), SourceRange(unrelated, 1, 1), SourceRange(path, 2, 2)))
      val core = ActionCall.Core(null, ExecutionContext.create(), None, None)

      When("the same typed request is applied to the matching, crossed and smaller-budget subjects")
      val packet = GoalPhaseReviewMaterial.selectC(core, input, saved, Right(index), GoalPhaseReviewMaterial.maximumBytes,
        Some(selection)).toOption.get
      val crossed = Vector(input.copy(instanceIdentity = "other"), input.copy(stepIdentity = Some("other")),
        input.copy(candidate = Some(snapshot.copy(head = "c" * 40))), input.copy(candidate = Some(snapshot.copy(tree = "c" * 40))),
        input.copy(checksReceipt = Some(receipt + "-crossed"))).map(value =>
          GoalPhaseReviewMaterial.selectC(core, value, saved, Right(index), 4096, Some(selection)).toOption.get)
      val small = GoalPhaseReviewMaterial.selectC(core, input, saved, Right(index), 96, Some(selection)).toOption.get
      val nohint = GoalPhaseReviewMaterial.selectC(core, input, saved, Right(index), 4096).toOption.get
      val indexed = GoalPhaseReviewMaterial.explicitSourcePaths(input, selection)

      Then("the packet identifies its candidate and only supplies complete authorized source with contextual provenance")
      packet.hcursor.get[String]("validationReceipt").toOption shouldBe Some(receipt)
      packet.hcursor.downField("candidate").get[String]("head").toOption shouldBe Some(snapshot.head)
      packet.hcursor.downField("candidate").get[String]("tree").toOption shouldBe Some(snapshot.tree)
      packet.hcursor.downField("readOnlyDefinitions").downArray.get[String]("text").toOption shouldBe Some(body)
      val ranges = packet.hcursor.get[Vector[Json]]("sourceRanges").toOption.get
      ranges.head.hcursor.get[String]("text").toOption shouldBe Some("selectedVersion := \"0.3.9\"")
      ranges.head.hcursor.get[String]("blob").toOption shouldBe Some(buildblob)
      ranges.head.hcursor.get[String]("provenance").toOption shouldBe Some("text-only-no-upstream-artifact-attestation")
      ranges.tail.flatMap(_.hcursor.get[String]("unavailable").toOption) shouldBe
        Vector("sensitive-content-omitted", "source-range-unavailable", "source-unavailable", "build-component-not-referenced",
          "source-outside-issued-review-scope")
      ranges.tail.flatMap(_.hcursor.get[String]("text").toOption) shouldBe
        Vector("  val settings = Seq.empty", "# Captured Phase document", "  def producerClasspath: String = {")
      indexed shouldBe Vector(build, missing, phase, path)
      packet.hcursor.get[Vector[Json]]("readOnlyDefinitions").toOption.get(1).hcursor.get[String]("unavailable").toOption shouldBe
        Some("definition-outside-issued-review-scope")
      packet.noSpaces should not include "fixture-value-never-send"
      packet.noSpaces should not include "unrelated tracked bytes"
      And("unavailable checks remain distinct from a successful or substituted execution")
      packet.hcursor.get[Vector[Json]]("checks").toOption.get.flatMap(_.hcursor.get[String]("unavailable").toOption) shouldBe
        Vector("passed-check-receipt-unavailable", "check-not-selected-or-ambiguous")
      crossed.flatMap(_.hcursor.get[String]("unavailable").toOption) shouldBe Vector.fill(5)("review-validation-receipt-mismatch")
      small.hcursor.get[String]("unavailable").toOption shouldBe Some("review-evidence-package-size-limit")
      small.hcursor.get[Int]("budgetBytes").toOption shouldBe Some(96)
      small.noSpaces.length should be <= 96
      nohint shouldBe Json.Null

      When("a same-Step retained independent finding names the declaration in both review and repair")
      val result = GoalPhaseNativeWork.Result("repair", "Needs evidence",
        Vector("Fixture.producerClasspath must bind the selected artifact. Supply ExternalBuild.manifest for qualification."))
      val prior = GoalPhaseNativeReview.Prior("ReviewStep", Some(step), 1L, snapshot, receipt, "review-result", "42", result)
      val context = GoalPhaseNativeReview.Context(Vector(path), "fixture diff", Vector.empty, priorReviews = Vector(prior))
      val rereview = input.copy(review = Some(context))
      val repair = rereview.copy(kind = "RepairStep", candidate = None, checksReceipt = None)
      val reviewed = GoalPhaseReviewMaterial.selectC(core, rereview, saved, Right(index), 4096).toOption.get
      val repaired = GoalPhaseReviewMaterial.selectC(core, repair, saved, Right(index), 4096).toOption.get
      val unbound = Vector(repair.copy(candidate = Some(snapshot.copy(tree = "c" * 40))),
        repair.copy(checksReceipt = Some(receipt + "-crossed")), rereview.copy(candidate = None), rereview.copy(checksReceipt = None))
        .map(value => GoalPhaseReviewMaterial.selectC(core, value, saved, Right(index), 4096).toOption.get)
      val cited = Selection(Vector.empty, Vector("ExternalBuild.manifest", "ExternalBuild.hiddenBytes"), Vector.empty)
      val explicit = GoalPhaseReviewMaterial.selectC(core, rereview, saved, Right(index), 4096, Some(cited)).toOption.get
      val crossedprior = rereview.copy(review = Some(context.copy(priorReviews = Vector(prior.copy(checksReceipt = receipt + "-crossed")))))
      val refused = GoalPhaseReviewMaterial.selectC(core, crossedprior, saved, Right(index), 4096, Some(cited)).toOption.get

      Then("both routes receive the same candidate-bound test and definition packet")
      reviewed shouldBe repaired
      reviewed.hcursor.downField("readOnlyDefinitions").downArray.get[String]("text").toOption shouldBe Some(body)
      And("a conflicting direct repair binding or missing current review binding is refused")
      unbound.flatMap(_.hcursor.get[String]("unavailable").toOption) shouldBe Vector.fill(4)("review-validation-receipt-mismatch")
      And("only a named declaration cited by the authenticated matching review can be selected outside the issued path scope")
      val definitions = explicit.hcursor.get[Vector[Json]]("readOnlyDefinitions").toOption.get
      definitions.head.hcursor.get[String]("text").toOption shouldBe Some("  def manifest = \"qualified lineage\"")
      definitions(1).hcursor.get[String]("unavailable").toOption shouldBe Some("definition-outside-issued-review-scope")
      refused.hcursor.get[Vector[Json]]("readOnlyDefinitions").toOption.get.flatMap(_.hcursor.get[String]("unavailable").toOption) shouldBe
        Vector.fill(2)("definition-outside-issued-review-scope")
    }

    "recognize an oversized named declaration and report the same line limit as its manifest ID" in {
      Given("a declared candidate method longer than a complete bounded source excerpt may be")
      val longsource = source.replace("    selected\n", ("    println(selected)\n" * 401) + "    selected\n")
      val longblob = blobId(candidate.revision, longsource).get
      val index = Index.of(Vector(SourceFile(path, longblob, longsource)))
      val symbol = Item("definition:fixture", Vector.empty, Origin.Inference, candidate,
        WorkflowEvidenceSelection.symbol(index.named("producerClasspath").head))
      val collection = Collection(Request(TaskKind.Review, candidate, Vector.empty), Vector(symbol), Vector.empty)
      val request = FirstRequest(collection, Vector.empty, index, "Review the candidate.")
      val first = prepareFirst(request, Budget.free(100000), Vector.empty).fold(value => fail(value.reason), identity)
      val name = "Fixture.producerClasspath"

      When("the provider asks for the declaration by its name or its listed ID")
      val named = followupFitting(first, request, candidate, Vector(name), request.instructions)
      val listed = followupFitting(first, request, candidate, Vector(first.manifest.available.head.id), request.instructions)
      Then("request admission recognizes the name and both answer routes report the declaration line limit")
      resolvable(request, name) shouldBe true
      named shouldBe Left("declaration-line-limit")
      listed shouldBe Left("declaration-line-limit")
    }
  }

  "Retained repair prompt form" should {
    import GoalPhaseNativeProgramRepair.{Material, SourceFile, given}
    val legacy = Material("head", "tree", 1L, 2L, Vector.empty,
      Vector(SourceFile("a.scala", "source")), "work", 524288)
    "preserve the exact legacy encoding and distinguish new issued forms" in {
      val raw = legacy.asJson
      assert(!raw.asObject.get.contains("promptForm"))
      assert(raw.as[Material].toOption.contains(legacy))
      assert(raw.as[Material].toOption.get.asJson == raw)
      val bounded = legacy.copy(promptForm = Some("bounded"))
      assert(bounded.asJson.hcursor.get[String]("promptForm").toOption.contains("bounded"))
      assert(bounded.asJson.as[Material].toOption.contains(bounded))
      val full = legacy.copy(promptForm = Some("full"))
      assert(full.asJson.as[Material].toOption.contains(full))
    }
    "admit full-prompt scoped edits with or without diagnostic ranges, including legacy material" in {
      val row = Json.obj("path" -> "a.scala".asJson, "expected" -> "source".asJson,
        "replacement" -> "fixed".asJson)
      val diagnostic = Vector(Range("a.scala", 1, 1, "source"))
      for {
        form <- Vector(None, Some("full"))
        ranges <- Vector(Vector.empty[Range], diagnostic)
      } {
        val parsed = GoalPhaseNativeProgramRepair.parseEdit(row, legacy.copy(promptForm = form), ranges)
        assert(parsed.contains(GoalPhaseNativeProgramRepair.ParsedEdit("a.scala", Some("source"), "fixed", None)))
        assert(applyEdits("tree", "tree", Vector("a.scala" -> "source"),
          Vector(Edit(parsed.get.path, parsed.get.expected.get, parsed.get.replacement))) == Right(Vector("a.scala" -> "fixed")))
      }
      assert(GoalPhaseNativeProgramRepair.parseEdit(row, legacy.copy(promptForm = Some("bounded")), diagnostic).isEmpty)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row.deepMerge(Json.obj("path" -> "other".asJson)), legacy, diagnostic).isEmpty)
    }
    "require the pinned blob and issued range for bounded edits" in {
      val material = legacy.copy(tree = "a" * 40, promptForm = Some("bounded"))
      val row = Json.obj("path" -> "a.scala".asJson, "expected" -> "source".asJson,
        "replacement" -> "fixed".asJson, "blob" -> blobId(material.tree, "source").get.asJson,
        "firstLine" -> 1.asJson, "lastLine" -> 1.asJson)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row, material, Vector(Range("a.scala", 1, 1, "source"))).nonEmpty)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row, material, Vector.empty).isEmpty)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row.deepMerge(Json.obj("blob" -> "other".asJson)),
        material, Vector(Range("a.scala", 1, 1, "source"))).isEmpty)
    }
    "admit an edit of a part of an issued range, and none that leaves it" in {
      val line = org.scalacheck.Gen.oneOf("same", "same", "one", "two", "three")
      val cases = for {
        lines <- org.scalacheck.Gen.listOfN(12, line)
        first <- org.scalacheck.Gen.choose(1, 12)
        last <- org.scalacheck.Gen.choose(first, 12)
        from <- org.scalacheck.Gen.choose(1, 12)
        until <- org.scalacheck.Gen.choose(from, 12)
      } yield (lines.toVector, first, last, from, until)
      // Given a file, one issued range and an edit of any lines
      val outcome = org.scalacheck.Test.check(org.scalacheck.Test.Parameters.default.withMinSuccessfulTests(300),
        org.scalacheck.Prop.forAll(cases) { (lines, first, last, from, until) =>
          val text = lines.mkString("\n")
          val material = legacy.copy(tree = "a" * 40, promptForm = Some("bounded"), files = Vector(SourceFile("a.scala", text)))
          val expected = lines.slice(from - 1, until).mkString("\n")
          val row = Json.obj("path" -> "a.scala".asJson, "expected" -> expected.asJson, "replacement" -> "fixed".asJson,
            "blob" -> blobId(material.tree, text).get.asJson, "firstLine" -> from.asJson, "lastLine" -> until.asJson)
          // When it is admitted and applied
          val parsed = GoalPhaseNativeProgramRepair.parseEdit(row, material,
            Vector(Range("a.scala", first, last, lines.slice(first - 1, last).mkString("\n"))))
          val applied = parsed.map(edit => applyEdits("tree", "tree", Vector("a.scala" -> text),
            Vector(Edit(edit.path, edit.expected.get, edit.replacement, edit.lines))))
          // Then exactly the named lines inside the range change
          if (first <= from && until <= last)
            applied.contains(Right(Vector("a.scala" -> (lines.take(from - 1) ++ Vector("fixed") ++ lines.drop(until)).mkString("\n"))))
          else parsed.isEmpty
        })
      assert(outcome.passed, outcome.status.toString)
    }
    "refuse an equal text twice in the named lines, and lines in the wrong order" in {
      val text = "same\nsame\nother"
      assert(applyEdits("tree", "tree", Vector("a.scala" -> text), Vector(Edit("a.scala", "same", "fixed", Some(1 -> 2)))) == Left("ambiguous-edit"))
      assert(applyEdits("tree", "tree", Vector("a.scala" -> text), Vector(Edit("a.scala", "same", "fixed"))) == Left("ambiguous-edit"))
      assert(applyEdits("tree", "tree", Vector("a.scala" -> text), Vector(Edit("a.scala", "same", "fixed", Some(2 -> 2)))) ==
        Right(Vector("a.scala" -> "same\nfixed\nother")))
      val material = legacy.copy(tree = "a" * 40, promptForm = Some("bounded"), files = Vector(SourceFile("a.scala", text)))
      val row = Json.obj("path" -> "a.scala".asJson, "expected" -> "other".asJson, "replacement" -> "fixed".asJson,
        "blob" -> blobId(material.tree, text).get.asJson, "firstLine" -> 3.asJson, "lastLine" -> 2.asJson)
      assert(GoalPhaseNativeProgramRepair.parseEdit(row, material, Vector(Range("a.scala", 1, 3, text))).isEmpty)
    }
  }

  "Retained repair evidence requests" should {
    val binding = NativeIncludedWorkAttempt.Binding("session", 1, "phase-repair", "work", "tree",
      Json.obj("tree" -> "tree".asJson, "files" -> Vector(Json.obj("path" -> "a.scala".asJson, "text" -> "one\ntwo\nthree".asJson)).asJson))
    def response(candidate: String, continuation: String, path: String, first: Int, last: Int): Json =
      Json.obj("outcome" -> "insufficient-context".asJson, "missingEvidence" -> Json.obj(
        "candidate" -> candidate.asJson, "continuation" -> continuation.asJson, "reason" -> "need declaration".asJson,
        "ranges" -> Vector(Json.obj("path" -> path.asJson, "firstLine" -> first.asJson, "lastLine" -> last.asJson)).asJson))
    "retain only bounded requests tied to the same candidate and work" in {
      val valid = response("tree", "work", "a.scala", 1, 2)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, valid).exists(_.reason == "need declaration"))
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("other", "work", "a.scala", 1, 2)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("tree", "other", "a.scala", 1, 2)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("tree", "work", "other", 1, 2)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding, response("tree", "work", "a.scala", 1, 4)).isEmpty)
      assert(NativeIncludedWorkAttempt.missingEvidence(binding.copy(kind = "phase-review"), valid).isEmpty)
    }

    "retain a typed refusal for missing or invalid ranges without copying the result or inventing a usage split" in {
      val total = Some(Json.obj("ai.usage.total_tokens" -> "73136".asJson))
      val missing = NativeIncludedWorkAttempt.contextIncomplete(binding,
        Json.obj("outcome" -> "insufficient-context".asJson), total)
      val invalid = NativeIncludedWorkAttempt.contextIncomplete(binding,
        response("other", "work", "a.scala", 1, 2), total)
      val valid = NativeIncludedWorkAttempt.contextIncomplete(binding,
        response("tree", "work", "a.scala", 1, 2), total)
      assert(NativeIncludedWorkAttempt.repairRangeRefusal(missing).contains("followup-requested-ranges-missing"))
      assert(NativeIncludedWorkAttempt.repairRangeRefusal(invalid).contains("followup-requested-ranges-invalid"))
      assert(NativeIncludedWorkAttempt.repairRangeRefusal(valid).isEmpty)
      val finalRequest = response("tree", "work", "a.scala", 1, 2)
      var finalCapture = Option.empty[Json]
      val terminal = NativeIncludedWorkAttempt.contextIncomplete(binding.copy(requestSuffix = Some("followup-1")),
        finalRequest, total, (_, _, record) => { finalCapture = Some(record); None })
      assert(NativeIncludedWorkAttempt.repairRangeRefusal(terminal).contains("followup-range-round-exhausted"))
      assert(finalCapture.contains(finalRequest))
      assert(terminal.evidence.toVector.flatMap(WorkflowRejectedProviderRecord.diagnostics)
        .contains("provider Record evidence storage unconfirmed"))
      assert(missing.result.isEmpty && invalid.result.isEmpty && valid.result.nonEmpty)
      assert(missing.evidence.flatMap(_.hcursor.get[String]("ai.usage.total_tokens").toOption).contains("73136"))
      assert(missing.evidence.forall(_.hcursor.downField("ai.usage.input_tokens").focus.isEmpty))

      val store = new CommonEvidenceLifecycleFixture.Memory
      val policy = CommonEvidenceLifecycleFixture.policy
      val clock = CommonEvidenceLifecycleFixture.clock
      val capture = WorkflowRejectedProviderRecord.Binding("session", "repository", "phase", Some("step"),
        "repair-attempt", "work", 1L, "tree", Some("check-revision"), Vector.empty)
      val raw = Json.obj("outcome" -> "insufficient-context".asJson, "summary" -> Json.Null,
        "unknown-field" -> Json.obj("optional" -> Json.Null))
      val observed = NativeIncludedWorkAttempt.contextIncomplete(binding, raw, total, (_, reason, record) =>
        CommonEvidence.archiveManagedC(store, policy, capture.source,
          WorkflowRejectedProviderRecord.content(capture, reason, record).noSpaces, "identity", clock)
          .toOption.flatMap(_._2).filter(_._2.status == "stored").map(_._1.identity))
      val id = observed.evidence.flatMap(_.hcursor.get[String](WorkflowRejectedProviderRecord.referenceKey).toOption).get
      val allocation = CommonEvidence.loadedC(store, id).toOption.flatten.get._1
      val text = CommonEvidence.payloadC(store, allocation).toOption.flatten.get
      val reason = "followup-requested-ranges-missing"
      val replay = WorkflowRejectedProviderRecord.replayRecord(text, capture, reason).get
      assert(replay == raw && replay.hcursor.downField("summary").focus.contains(Json.Null))
      assert(replay.hcursor.downField("missingEvidence").focus.isEmpty)
      assert(NativeIncludedWorkAttempt.repairRangeRefusal(NativeIncludedWorkAttempt.contextIncomplete(binding, replay, total)).contains(reason))
      assert(store.writes == 1)
    }
  }
}
