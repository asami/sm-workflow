package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.jawn.JawnParser
import scala.util.control.NonFatal
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.Record

/** Archives the Record presented to result admission, without provider HTTP metadata. */
private[admission] object WorkflowRejectedProviderRecord {
  val referenceKey = "workflow.provider-record.evidence"
  val unavailableKey = "workflow.provider-record.evidence-unavailable"
  private val _output = "provider-result-rejection"
  private val _schema = "sm-workflow.rejected-provider-record.v1"
  private val _parser = JawnParser(allowDuplicateKeys = false)

  def snapshot(record: Record): Option[Json] =
    Option(record).flatMap(_.toJsonStringC.toOption).flatMap(_parser.parse(_).toOption).filter(_.isObject)

  final case class Binding(session: String, repository: String, phase: String, step: Option[String],
    attempt: String, continuation: String, revision: Long, candidate: String, qualification: Option[String],
    expectedCriteria: Vector[String]) {
    def source: CommonEvidence.Source = CommonEvidence.Source(ContextReference(attempt, revision.toString),
      repository, phase, step, session, _output, "failed")
  }

  def content(binding: Binding, reason: String, record: Json): Json = Json.obj(
    "schemaVersion" -> Json.fromString(_schema),
    "session" -> Json.fromString(binding.session),
    "attempt" -> Json.fromString(binding.attempt),
    "continuation" -> Json.fromString(binding.continuation),
    "candidate" -> Json.fromString(binding.candidate),
    "qualification" -> binding.qualification.fold(Json.Null)(Json.fromString),
    "expectedCriteria" -> Json.fromValues(binding.expectedCriteria.map(Json.fromString)),
    "reason" -> Json.fromString(reason),
    "record" -> record
  )

  def replayRecord(text: String, binding: Binding, reason: String): Option[Json] = for {
    saved <- _parser.parse(text).toOption
    raw <- saved.hcursor.downField("record").focus.filter(_.isObject)
    if saved == content(binding, reason, raw)
  } yield raw

  def mark(facts: io.circe.JsonObject, reference: Option[String]): io.circe.JsonObject =
    reference.filter(CommonEvidence.validIdentity).fold(
      facts.add(unavailableKey, Json.fromString("confirmed-storage-unavailable"))
    )(value => facts.add(referenceKey, Json.fromString(value)))

  def diagnostics(facts: Json): Vector[String] =
    facts.hcursor.get[String](referenceKey).toOption.filter(CommonEvidence.validIdentity).map("evidence=" + _).toVector ++
      Option.when(facts.hcursor.get[String](unavailableKey).contains("confirmed-storage-unavailable"))(
        "provider Record evidence storage unconfirmed")

  def retain(policy: Option[CommonEvidence.Policy], core: ActionCall.Core, binding: Binding,
    reason: String, record: Json): Option[String] =
    try {
      for {
        selected <- policy
        store = CommonEvidence.storage(core, selected)
        expected = content(binding, reason, record).noSpaces
        saved <- CommonEvidence.archiveManagedC(store, selected, binding.source, expected,
          "identity", core.executionContext.clock).toOption
        (allocation, observation) <- saved._2
        if observation.status == "stored" && allocation.source == binding.source
        if CommonEvidence.payloadC(store, allocation).toOption.flatten.contains(expected)
      } yield allocation.identity
    } catch { case NonFatal(_) => None }
}
