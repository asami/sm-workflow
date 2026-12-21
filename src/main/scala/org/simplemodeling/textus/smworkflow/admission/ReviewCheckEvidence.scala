package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.ByteBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.HexFormat
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.{ProcessExecutionCapture, StoredProcessExecutionId}
import org.goldenport.record.Record
import RepositorySyncNativeMergeValidation.Receipt
import StandaloneFixExecution.given
import WorkflowSbtValidation.given

/** Public check evidence describes the exact retained observation.
  * It supplies no replacement verdict and does not copy process captures.
  */
private[admission] object ReviewCheckEvidence {
  val view = "review-check-excerpt"
  val legacyView = "legacy-review-body"
  private[admission] val maximumExcerptBytes = 16384
  final case class Owner(session: String, tree: String, validation: String, revision: String)
  final case class Range(check: String, stream: String, firstLine: Int, lastLine: Int,
    validationReceipt: Option[String] = None, executionId: Option[StoredProcessExecutionId] = None)
  /** Only issued work carries this projection. Validation continues to own the actual receipts. */
  final case class Reference(validation: String, checks: Vector[Json])
  given Encoder[Reference] = deriveEncoder
  given Decoder[Reference] = deriveDecoder

  def reference(owner: Owner, checks: Vector[Receipt]): Reference = Reference(owner.validation, checks.map { receipt =>
    val summary = delegateSummary(owner, receipt)
    if (receipt.externalCapture.nonEmpty || receipt.managedSbt.nonEmpty) summary
    else receipt.processObservation.orElse(receipt.carLint.map(_.process)) match {
      case Some(process) => summary.mapObject(_.add("streamSha256", Json.obj(
        "stdout" -> _digest(process.stdout).asJson, "stderr" -> _digest(process.stderr).asJson)))
      case None if receipt.native.isEmpty && receipt.group.isEmpty => summary.mapObject(_.add("legacyTextSha256", Json.obj(
        "stdout" -> _digest_text(receipt.stdout).asJson, "stderr" -> _digest_text(receipt.stderr).asJson)))
      case None => summary
    }
  })

  private def _digest_text(value: String): String = HexFormat.of().formatHex(
    MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)))

  private def _digest(capture: ProcessExecutionCapture): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    capture.content.grouped(65536).foreach(chunk => digest.update(chunk.toArray))
    HexFormat.of().formatHex(digest.digest())
  }

  def attestationCheck(check: Json): Json = {
    val cursor = check.hcursor
    val fields = Json.obj("identity" -> cursor.downField("identity").focus.getOrElse(Json.Null),
      "termination" -> cursor.downField("termination").focus.getOrElse(Json.Null),
      "exitCode" -> cursor.downField("exitCode").focus.getOrElse(Json.Null))
    cursor.downField("facts").focus.filterNot(_.isNull).fold(fields)(facts => fields.mapObject(_.add("sbt", facts)))
  }

  def referenceValid(ref: Reference, owner: Owner, selected: Vector[String]): Boolean =
    ref != null && ref.validation == owner.validation && ref.checks != null && ref.checks.nonEmpty &&
      ref.checks.map(_.hcursor.get[String]("checkIdentity").toOption) == selected.take(ref.checks.size).map(Some(_)) &&
      ref.checks.forall { json =>
        val check = json.hcursor
        check.get[String]("schemaVersion").contains("sm-workflow.review-check-evidence.v1") &&
          check.get[String]("sessionId").contains(owner.session) && check.get[String]("candidateTree").contains(owner.tree) &&
          check.get[String]("validationReceipt").contains(owner.validation) && check.get[String]("receiptRevision").contains(owner.revision)
      }

  def rangeC(raw: String): Consequence[Range] = {
    val value = for {
      json <- Option(raw).filter(_.length <= 4096).flatMap(io.circe.parser.parse(_).toOption)
      fields <- json.asObject.filter(value => (value.keys.toSet -- Set("validationReceipt", "executionId")) == Set("check", "stream", "firstLine", "lastLine"))
      validation <- fields("validationReceipt").fold(Option(Option.empty[String]))(_.asString.filter(s =>
        s.nonEmpty && s.length <= 512 && s.trim == s && !s.exists(_.isControl)).map(Some(_)))
      execution <- fields("executionId").fold(Option(Option.empty[StoredProcessExecutionId]))(_.asString
        .flatMap(value => StoredProcessExecutionId.parseC(value).toOption).map(Some(_)))
      check <- fields("check").flatMap(_.asString).filter(s =>
        s.nonEmpty && s.length <= 512 && s.trim == s && !s.exists(_.isControl))
      stream <- fields("stream").flatMap(_.asString).filter(Set("stdout", "stderr"))
      first <- fields("firstLine").flatMap(_.asNumber).flatMap(_.toInt).filter(_ > 0)
      last <- fields("lastLine").flatMap(_.asNumber).flatMap(_.toInt).filter(n => n >= first && n - first < 128)
    } yield Range(check, stream, first, last, validation, execution)
    value.map(Consequence.success).getOrElse(Consequence.stateConflict("Review excerpt requires an exact check, stream and at most 128 ordered lines"))
  }

  private def _stream(capture: ProcessExecutionCapture): Json = Json.obj(
    "status" -> (if (capture.truncated) "prefix" else "captured").asJson,
    "byteCount" -> capture.byteCount.asJson,
    "retainedByteCount" -> capture.content.size.asJson)

  def delegateOwner(session: String, revision: String, state: StandaloneFixExecution.State): Option[Owner] =
    state.candidate.map(candidate => Owner(session, candidate.tree, session + ":standalone-state:" + revision, revision))

  def delegateAttestation(work: StandaloneFixExecution.Work): Json =
    work.copy(state = work.state.copy(receipts = Vector.empty), validationProof = None).asJson

  def delegateSummary(owner: Owner, receipt: Receipt): Json =
    summaryJson(owner, receipt).mapObject(fields => fields.add("identity", receipt.identity.asJson)
      .add("exitCode", receipt.externalCapture.fold(receipt.exitCode)(_.exitCode).asJson).add("facts", receipt.sbt.asJson))

  private def _managed_occurrences(receipt: Receipt): Vector[WorkflowSbtCompletion.Reference] =
    receipt.managedSbt.toVector ++ receipt.group.toVector.flatMap(group =>
      group.build.flatMap(_.managed).toVector ++ group.batches.flatMap(_.managed))

  def summary(owner: Owner, receipt: Receipt): Record = GoalPhaseNativeMetadata.record(summaryJson(owner, receipt))

  def summaryJson(owner: Owner, receipt: Receipt): Json = {
    val streams = receipt.externalCapture match {
      case Some(ref) =>
        def stream(bytes: Long, truncated: Boolean) =
          Json.obj("status" -> (if (truncated) "prefix" else "referenced").asJson, "byteCount" -> bytes.asJson)
        Json.obj("stdout" -> stream(ref.stdoutBytes, ref.stdoutTruncated),
          "stderr" -> stream(ref.stderrBytes, ref.stderrTruncated))
      case None if receipt.managedSbt.nonEmpty =>
        val ref = receipt.managedSbt.get
        def stream(bytes: Long, complete: Boolean) = Json.obj("status" -> (if (complete) "referenced" else "prefix").asJson,
          "byteCount" -> bytes.asJson)
        Json.obj("stdout" -> stream(ref.stdoutBytes, ref.stdoutComplete), "stderr" -> stream(ref.stderrBytes, ref.stderrComplete))
      case None => receipt.processObservation.orElse(receipt.carLint.map(_.process)) match {
        case Some(process) => Json.obj("stdout" -> _stream(process.stdout), "stderr" -> _stream(process.stderr))
        case None => Json.obj("stdout" -> _legacy_stream(receipt.stdout), "stderr" -> _legacy_stream(receipt.stderr))
      }
    }
    val facts = receipt.sbt
    val native = receipt.native.map(_.attempt)
    val passed = facts.exists(f => Set(WorkflowSbtValidation.Outcome.Succeeded, WorkflowSbtValidation.Outcome.AdmissionEmpty)(f.outcome)) ||
      receipt.carLint.exists(_.passed) || native.exists(_.verdict == WorkflowValidation.Verdict.Passed) ||
      (receipt.group.nonEmpty && receipt.termination == "group-completed")
    val diagnostic = if (passed || receipt.externalCapture.nonEmpty) None
      else _managed_occurrences(receipt).iterator.flatMap(_.diagnosis).flatMap(_.groups).map(_.message)
        .find(_.nonEmpty).orElse(Vector(receipt.stderr, receipt.stdout).find(s => s != null && s.nonEmpty)).map(_prefix)
    val verdict = facts.map(_.outcome.wire).orElse(native.map(_.verdict.toString))
      .orElse(Option.when(receipt.carLint.nonEmpty)(if (passed) "succeeded" else "failed"))
      .orElse(receipt.group.map(_ => receipt.termination match {
        case "group-completed" => "succeeded"
        case "group-failed" => "failed"
        case _ => "incomplete"
      }))
      .getOrElse("unverified")
    val caseFacts = facts.toVector ++ receipt.group.toVector.flatMap(_.batches.map(_.facts))
    val cases = caseFacts.iterator.flatMap(_.batch.iterator.flatten).filter(_.status != "passed").take(8)
      .map(r => _prefix(r.selected.selector.testName)).toVector
    val summary = Json.obj(
      "schemaVersion" -> "sm-workflow.review-check-evidence.v1".asJson,
      "sessionId" -> owner.session.asJson, "candidateTree" -> owner.tree.asJson,
      "validationReceipt" -> owner.validation.asJson, "receiptRevision" -> owner.revision.asJson,
      "checkIdentity" -> receipt.identity.asJson, "termination" -> receipt.externalCapture.fold(receipt.termination)(_.termination).asJson,
      "verdict" -> verdict.asJson, "streams" -> streams,
      "readOperation" -> (WorkflowRetainedWork.serviceName + "." + WorkflowRetainedWork.readOperation).asJson,
      "view" -> view.asJson)
    summary.mapObject { fields =>
      val counts = facts.flatMap(_.selection).fold(fields)(value => fields.add("testsRun", value.testsRun.asJson)
        .add("completedSuites", value.completedSuites.asJson))
      val inventory = facts.flatMap(_.admissionInventory).fold(counts)(value => counts
        .add("selectedAdmissionCases", value.selected.asJson).add("admissionInventoryCoverage", value.coverage.asJson))
      val admission = facts.fold(inventory) { value =>
        if (value.outcome == WorkflowSbtValidation.Outcome.AdmissionEmpty) inventory.add("testsRun", 0.asJson)
        else if (value.outcome == WorkflowSbtValidation.Outcome.Succeeded)
          value.admissionCases.fold(inventory)(rows => inventory.add("testsRun", rows.size.asJson)
            .add("completedSuites", rows.map(_.suite).distinct.size.asJson))
        else inventory
      }
      val failure = if (cases.isEmpty) admission else admission.add("failedCases", cases.asJson)
      val located = receipt.externalCapture.fold(failure)(ref => failure.add("managedCapture", Json.obj(
        "workspace" -> ref.workspace.asJson, "path" -> ref.path.asJson, "intentRevision" -> ref.association.intentRevision.asJson,
        "contentSha256" -> ref.contentSha256.asJson, "ordinal" -> ref.association.ordinal.asJson)))
      val managed = receipt.managedSbt.fold(located)(ref => located.add("executionId", ref.intent.executionId.value.asJson))
      val occurrences = if (receipt.group.isEmpty) managed else {
        val refs = _managed_occurrences(receipt).map(ref => Json.obj(
          "executionId" -> ref.intent.executionId.value.asJson, "occurrence" -> ref.intent.ownerContext.step.asJson,
          "termination" -> ref.termination.asJson, "exitCode" -> ref.exitCode.asJson,
          "stdoutBytes" -> ref.stdoutBytes.asJson, "stderrBytes" -> ref.stderrBytes.asJson,
          "stdoutComplete" -> ref.stdoutComplete.asJson, "stderrComplete" -> ref.stderrComplete.asJson))
        if (refs.isEmpty) managed else managed.add("executions", refs.asJson)
      }
      diagnostic.fold(occurrences)(text => occurrences.add("diagnostic", text.asJson))
    }
  }

  // Historical text-only receipts carry no byte transport or completeness flag.
  private def _legacy_stream(value: String): Json =
    Json.obj("status" -> (if (Option(value).exists(_.nonEmpty)) "legacy-text" else "unavailable").asJson)

  private def _prefix(value: String): String = value.substring(0, value.offsetByCodePoints(0,
    math.min(512, value.codePointCount(0, math.min(value.length, 1024)))))

  private[admission] def captureRange(capture: ProcessExecutionCapture, first: Int, last: Int): Option[String] = {
    if (capture == null || capture.truncated || capture.byteCount != capture.content.size || first < 1 || last < first) return None
    val bytes = new Array[Byte](maximumExcerptBytes)
    val source = capture.content.iterator
    var line = 1L
    var size = 0
    while (source.hasNext && line <= last) {
      val byte = source.next()
      if (line >= first) {
        if (size == bytes.length || byte == 0) return None
        bytes(size) = byte
        size += 1
      }
      if (byte == '\n'.toByte) line += 1
    }
    if (line < last || size == 0) None
    else scala.util.Try(UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, 0, size)).toString).toOption
  }

  def excerptC(core: ActionCall.Core, owner: Owner, checks: Vector[Receipt], range: Range): Consequence[Record] = {
    val selected = checks.filter(r => r.identity == range.check && range.validationReceipt.forall(_ == owner.validation)) match {
      case Vector(value) => Some(value)
      case _ => None
    }
    val legacySelected = selected.filter(r => range.executionId.isEmpty && _managed_occurrences(r).isEmpty)
    val external = legacySelected.flatMap { receipt =>
      val reference = receipt.externalCapture.filter(ref => ref.association.session == owner.session &&
        ref.association.candidateTree == owner.tree && ref.association.check == receipt.identity)
      for {
        ref <- reference
        facts <- receipt.sbt
        excerpt <- WorkflowSbtCapture.excerptC(core, ref, facts, range).toOption
        text <- excerpt.text
      } yield text
    }
    val managedRef = selected.toVector.flatMap(_managed_occurrences).filter(ref =>
      ref.intent.ownerContext.session.value == owner.session && ref.intent.ownerContext.candidateTree.value == owner.tree &&
        ref.intent.ownerContext.check == range.check && range.executionId.forall(_ == ref.intent.executionId)) match {
      case Vector(ref) => Some(ref)
      case _ => None
    }
    val managed = managedRef.flatMap(ref => WorkflowSbtCompletion.excerptC(core, ref, range).toOption.flatten)
    val capture = legacySelected.filter(_.externalCapture.isEmpty)
      .flatMap(receipt => receipt.processObservation.orElse(receipt.carLint.map(_.process)))
      .map(process => if (range.stream == "stdout") process.stdout else process.stderr)
    val text = managed.orElse(external).orElse(capture.flatMap(captureRange(_, range.firstLine, range.lastLine)))
      .orElse(if (capture.nonEmpty || selected.exists(r => r.externalCapture.nonEmpty || r.managedSbt.nonEmpty)) None
        else legacySelected.flatMap { receipt =>
          val legacy = if (range.stream == "stdout") receipt.stdout else receipt.stderr
          Option(legacy).filter(_.nonEmpty).flatMap { value =>
            val lines = value.linesIterator.drop(range.firstLine - 1).take(range.lastLine - range.firstLine + 1).toVector
            Option.when(lines.size == range.lastLine - range.firstLine + 1)(lines.mkString("\n")).filter(_.nonEmpty)
          }
        }).filter(_.getBytes(UTF_8).length <= maximumExcerptBytes)
    val fields = Json.obj("status" -> (if (text.nonEmpty) "available" else "unavailable").asJson,
      "sessionId" -> owner.session.asJson, "candidateTree" -> owner.tree.asJson,
      "validationReceipt" -> owner.validation.asJson, "receiptRevision" -> owner.revision.asJson,
      "check" -> range.check.asJson, "stream" -> range.stream.asJson,
      "firstLine" -> range.firstLine.asJson, "lastLine" -> range.lastLine.asJson)
    val identified = managedRef.fold(fields)(ref => fields.mapObject(_.add("executionId", ref.intent.executionId.value.asJson)))
    val result = text.fold(identified)(value => identified.mapObject(_.add("text", value.asJson)
      .add("completeness", (if (capture.nonEmpty || external.nonEmpty || managed.nonEmpty) "complete-capture-range" else "legacy-text-range").asJson)))
    Consequence.success(GoalPhaseNativeMetadata.record(result))
  }
}
