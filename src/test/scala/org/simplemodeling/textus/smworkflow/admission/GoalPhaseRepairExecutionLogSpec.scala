package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.cncf.processexecution.{ProcessExecutionStream, ProcessExecutionTermination}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Executable specification for the finite projection of provider route evidence.
  * @since   Dec.  3, 2026
  * @version Dec. 11, 2026
  * @author  ASAMI, Tomoharu
  */
@org.goldenport.cncf.validation.annotation.ValidationSpecification(
  declaration = classOf[org.simplemodeling.textus.smworkflow.testing.LocalTestDeclaration])
final class GoalPhaseRepairExecutionLogSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  import GoalPhaseRepairExecutionLog.*

  private def _stream(rows: Json*): String = Json.obj(
    "schema_version" -> Json.fromString("textus-ai.route-attempts.v1"),
    "attempts" -> Json.arr(rows*)).noSpaces

  private def _entry(attempt: String, route: String, disposition: String, fields: (String, Json)*): Json = Json.obj(
    (Vector("attempt_id" -> Json.fromString(attempt), "route" -> Json.fromString(route),
      "disposition" -> Json.fromString(disposition), "elapsed_millis" -> Json.fromLong(7)) ++ fields)*)

  "The AI opportunity projection" should {
    "project route evidence into CallTree without publishing private references" in {
      val observation = Json.obj(
        "workflow" -> Json.fromString("goal-phase"),
        "session" -> Json.fromString("private-fixture-run"),
        "continuation" -> Json.fromString("private-fixture-work"),
        "attempt" -> Json.fromString("private-fixture-attempt"),
        "evidence" -> Json.fromString("file:///private/fixture.json"),
        "tool" -> Json.fromString("local-ollama"),
        "event" -> Json.fromString("route-result"),
        "reason" -> Json.fromString("provider response contains private content"),
        "disposition" -> Json.fromString("completed"),
        "details" -> Json.obj("httpStatus" -> Json.fromInt(200), "elapsedMillis" -> Json.fromInt(7)))
      val attributes = _calltree_attributes(observation)

      attributes("ai.route.tool") shouldBe "local-ollama"
      attributes("ai.route.event") shouldBe "route-result"
      attributes("ai.route.disposition") shouldBe "completed"
      attributes("ai.route.httpStatus") shouldBe "200"
      attributes("ai.route.elapsedMillis") shouldBe "7"
      attributes("ai.route.run.sha256") should fullyMatch regex "[a-f0-9]{64}"
      attributes("ai.route.work.sha256") should not equal (attributes("ai.route.run.sha256"))
      attributes should not contain key("ai.route.reason")
      attributes.values.mkString should not include "private"
      attributes.values.mkString should not include "file:///"
    }

    "identify tool launches from each bounded process termination" in {
      Given("the fixed tool's retained termination values and malformed observations")
      import ProcessExecutionTermination.*
      val terminations = Vector(Exited(0), Exited(-1), TimedOut, Cancelled, ArtifactLimitExceeded,
        OutputLimitExceeded(ProcessExecutionStream.Stdout), OutputLimitExceeded(ProcessExecutionStream.Stderr),
        NotStarted, LaunchFailed, TerminationUnconfirmed)
      val malformed = Vector("Exited(secret text)", "Exited(9999999999)", "Exited(0) followed by prose", "OutputLimitExceeded(other)")

      When("terminations are projected onto the tool execution log")
      val events = terminations.map(value => processTermination(value.toString))
      val unrecognized = malformed.map(processTermination)

      Then("started processes retain their exact or normalized reason and other outcomes remain distinguishable")
      events shouldBe Vector("launched" -> "Exited(0)", "launched" -> "Exited(-1)", "launched" -> "TimedOut",
        "launched" -> "Cancelled", "launched" -> "ArtifactLimitExceeded", "launched" -> "output-limit-exceeded-stdout",
        "launched" -> "output-limit-exceeded-stderr", "not-started" -> "NotStarted", "not-started" -> "LaunchFailed",
        "launch-unconfirmed" -> "TerminationUnconfirmed")
      unrecognized.distinct shouldBe Vector("launch-unconfirmed" -> "termination-unrecognized")
    }

    "report validated limit and eligibility declines without inferring provider launch" in {
      Given("a local size refusal and a daily eligibility decline with no transport receipt")
      val raw = _stream(
        _entry("local-1", "local-ollama", "declined", "input_limit" -> Json.obj(
          "encoded_bytes" -> Json.fromInt(4000), "maximum_bytes" -> Json.fromInt(3000),
          "model" -> Json.fromString("fixture-private-model"))),
        _entry("daily-1", "openai-daily", "declined",
          "reason" -> Json.fromString("No candidate has verified eligibility and budget")))

      When("the retained route evidence is projected")
      val events = providerEvents(raw)

      Then("each route reports a candidate, a skip, and a declined result with finite details")
      events.map(_.event) shouldBe Vector("candidate", "skip", "route-result", "candidate", "skip", "route-result")
      events.map(_.disposition).distinct shouldBe Vector("declined")
      events(1).reason shouldBe "provider-input-size-limit"
      events(1).details shouldBe Details(Some(4000L), Some(3000L), elapsedMillis = Some(7L))
      events(4).reason shouldBe "no-verified-candidate"
      events.mkString should not include "fixture-private-model"
    }

    "preserve attributable positive receipt proof and a terminal failed disposition" in {
      Given("a completed local attempt and remote refusal with concrete HTTP receipt fields")
      val raw = _stream(
        _entry("local-2", "local-ollama", "completed", "receipt" -> Json.obj(
          "ai.execution.provider" -> Json.fromString("ollama"))),
        _entry("daily-2", "openai-daily", "failed", "reason" -> Json.fromString("Provider output failed the structured result contract"),
          "receipt" -> Json.obj("ai.provider.http.status" -> Json.fromString("429"),
            "ai.provider.http.request-id" -> Json.fromString("req_fixture"),
            "ai.provider.http.body" -> Json.fromString("secret-response-content"))),
        _entry("monthly-2", "openai-complimentary-monthly", "failed", "receipt" -> Json.obj(
          "ai.provider.http.request-id" -> Json.fromString("req_monthly_fixture"))))

      When("the route facts are reduced to lifecycle events")
      val events = providerEvents(raw)

      Then("each positive receipt reports selection and launch, with the original attempt and disposition")
      events.groupBy(_.attempt).values.foreach(_.map(_.event) shouldBe Vector("candidate", "selected", "launched", "route-result"))
      val failed = events.filter(_.attempt == "daily-2").last
      failed.disposition shouldBe "failed"
      failed.reason shouldBe "provider-structured-result-contract-failed"
      failed.details.httpStatus shouldBe Some(429)
      events.filter(_.attempt == "monthly-2").last.details.httpStatus shouldBe None
      events.mkString should not include "req_fixture"
      events.mkString should not include "secret-response-content"
    }

    "report how each answer was judged, without the answer" in {
      Given("a refused local answer with much text, an answer that could not be judged, and an adopted one")
      def _evaluation_(disposition: String, fields: (String, Json)*) = "evaluation" -> Json.obj(
        (Vector("disposition" -> Json.fromString(disposition), "elapsed_millis" -> Json.fromLong(3)) ++ fields)*)
      val answer = "answer" -> Json.obj("summary" -> Json.fromString("private-answer " * 6000))
      val raw = _stream(
        _entry("local-5", "local-ollama", "failed", _evaluation_("rejected", "reason_id" -> Json.fromString("no-edit"), answer)),
        _entry("daily-5", "openai-daily", "failed", _evaluation_("failed", "reason_id" -> Json.fromString("invalid-evaluation"), answer)),
        _entry("daily-6", "openai-daily", "completed", "receipt" -> Json.obj("ai.execution.provider" -> Json.fromString("openai")),
          _evaluation_("accepted")))
      When("the route facts are reduced to lifecycle events")
      val events = providerEvents(raw)
      Then("every judged route was launched, and its result has the judgement and the time")
      events.groupBy(_.attempt).values.foreach(_.map(_.event) shouldBe Vector("candidate", "selected", "launched", "route-result"))
      events.filter(_.event == "route-result").map(event => (event.reason, event.details.evaluation)) shouldBe Vector(
        "provider-answer-refused" -> Some(Evaluation("rejected", Some("no-edit"), Some(3L))),
        "evaluation-failed" -> Some(Evaluation("failed", Some("invalid-evaluation"), Some(3L))),
        "completed" -> Some(Evaluation("accepted", None, Some(3L))))
      events.mkString should not include "private-answer"
    }

    "name the refusal of an answer that does not have the requested form" in {
      Given("each message of the provider's form check, and other text that only resembles one")
      val refusals = Vector("missing required fields: acceptance", "findings[0] missing required fields: path,line",
        "missing array field: files", "files must be an array", "files[2] must be an object",
        "expected a Record value at $.private, found null")
      val others = Vector("missing required fields", "the array is private", "")
      When("the reasons are reduced to codes")
      val codes = refusals.map(providerReason(_, None)._1)
      Then("the form has its own code, other text stays unclassified, and no field name is logged")
      codes.distinct shouldBe Vector("provider-structured-result-contract-failed")
      others.map(providerReason(_, None)._1).distinct shouldBe Vector("provider-reason-unclassified")
    }

    "retain ambiguous evidence while discarding arbitrary provider prose and malformed input" in {
      Given("a failed attempt with invalid HTTP evidence, a mismatched completed receipt, and invalid envelopes")
      val raw = _stream(
        _entry("daily-3", "openai-daily", "failed", "reason" -> Json.fromString("diagnostic with private fixture prose"),
          "receipt" -> Json.obj("ai.provider.http.status" -> Json.fromString("999"),
            "ai.provider.http.request-id" -> Json.fromString("diagnostic with private identifier"))),
        _entry("local-3", "local-ollama", "completed", "receipt" -> Json.obj(
          "ai.execution.provider" -> Json.fromString("openai"))),
        _entry("sk-private-fixture", "openai-daily", "completed"))
      val large = _stream(Vector.fill(17)(_entry("daily-4", "openai-daily", "declined"))*)

      When("the valid, malformed, and excessive inputs are projected")
      val events = providerEvents(raw)
      val rejected = Vector(providerEvents("{"), providerEvents(large), providerEvents(raw + (" " * 1048576)))

      Then("only the two bounded attempts remain, and neither has a confirmed launch")
      events.map(_.event) shouldBe Vector("candidate", "launch-unconfirmed", "route-result",
        "candidate", "launch-unconfirmed", "route-result")
      events(2).reason shouldBe "provider-reason-unclassified"
      events(2).details.httpStatus shouldBe None
      events.map(_.attempt).distinct shouldBe Vector("daily-3", "local-3")
      events.mkString should not include "private"
      all(rejected) shouldBe empty
    }

    "project package-size bounds without retaining arbitrary free text" in {
      Given("the typed minimum for an oversized review and the measured compiler-independent encoding refusal")
      val review = Json.obj("reviewPackageMinimumBytes" -> Json.fromLong(1200), "reviewPackageLimitBytes" -> Json.fromInt(1000))

      When("the native review and program repair refusals are projected")
      val minimum = providerReason("complete-review-package-too-large", Some(review))
      val encoded = providerReason("Serialized AI packet exceeds limit: 1200 > 1000 bytes", None)
      val arbitrary = providerReason("Serialized AI packet exceeds limit: fixture prompt", None)

      Then("only the established categories and typed byte bounds are retained")
      minimum shouldBe ("complete-review-package-too-large" -> Details(maximumBytes = Some(1000L), minimumBytes = Some(1200L)))
      encoded shouldBe ("package-size-limit" -> Details(encodedBytes = Some(1200L), maximumBytes = Some(1000L)))
      arbitrary shouldBe ("provider-reason-unclassified" -> Details())
    }

    "attribute a legacy launch only to a known provider with typed completion or transport evidence" in {
      Given("legacy facts identifying a provider with and without a concrete receipt")
      val provider = Json.obj("ai.execution.provider" -> Json.fromString("openai"))
      val received = provider.mapObject(_.add("providerHttp", Json.obj("status" -> Json.fromInt(403))))
      val reservation = provider.mapObject(_.add("ai.usage.reservation_basis", Json.fromString("verified-daily-reservation")))

      When("legacy dispositions are projected")
      val failed = legacyProviderEvents(received, "legacy-1", "failed", "provider-terminal-failure")
      val completed = legacyProviderEvents(reservation, "legacy-2", "completed", "included-provider-result")
      val unknown = legacyProviderEvents(provider, "legacy-3", "failed", "provider-terminal-failure")

      Then("the failed receipt and verified completed route have launch evidence, and the incomplete one has none")
      failed.map(_.route).distinct shouldBe Vector("openai")
      failed.map(_.event) shouldBe Vector("candidate", "selected", "launched", "route-result")
      failed.last.disposition shouldBe "failed"
      completed.map(_.route).distinct shouldBe Vector("openai-daily")
      completed.map(_.event) should contain ("launched")
      unknown shouldBe empty
    }
  }
}
