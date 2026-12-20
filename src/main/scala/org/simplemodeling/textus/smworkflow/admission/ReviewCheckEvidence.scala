package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.processexecution.ProcessExecutionCapture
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
  private val _maximumExcerptBytes = 16384
  final case class Owner(session: String, tree: String, validation: String, revision: String)
  final case class Range(check: String, stream: String, firstLine: Int, lastLine: Int,
    validationReceipt: Option[String] = None)

  def rangeC(raw: String): Consequence[Range] = {
    val value = for {
      json <- Option(raw).filter(_.length <= 4096).flatMap(io.circe.parser.parse(_).toOption)
      fields <- json.asObject.filter(value => value.keys.toSet - "validationReceipt" == Set("check", "stream", "firstLine", "lastLine"))
      validation <- fields("validationReceipt").fold(Option(Option.empty[String]))(_.asString.filter(s =>
        s.nonEmpty && s.length <= 512 && s.trim == s && !s.exists(_.isControl)).map(Some(_)))
      check <- fields("check").flatMap(_.asString).filter(s =>
        s.nonEmpty && s.length <= 512 && s.trim == s && !s.exists(_.isControl))
      stream <- fields("stream").flatMap(_.asString).filter(Set("stdout", "stderr"))
      first <- fields("firstLine").flatMap(_.asNumber).flatMap(_.toInt).filter(_ > 0)
      last <- fields("lastLine").flatMap(_.asNumber).flatMap(_.toInt).filter(n => n >= first && n - first < 128)
    } yield Range(check, stream, first, last, validation)
    value.map(Consequence.success).getOrElse(Consequence.stateConflict("Review excerpt requires an exact check, stream and at most 128 ordered lines"))
  }

  private def _stream(capture: ProcessExecutionCapture): Json = Json.obj(
    "status" -> (if (capture.truncated) "prefix" else "captured").asJson,
    "byteCount" -> capture.byteCount.asJson,
    "retainedByteCount" -> capture.content.size.asJson)

  def delegateOwner(session: String, revision: String, state: StandaloneFixExecution.State): Option[Owner] =
    state.candidate.map(candidate => Owner(session, candidate.tree, session + ":standalone-state:" + revision, revision))

  def delegateAttestation(work: StandaloneFixExecution.Work): Json =
    work.copy(state = work.state.copy(receipts = Vector.empty)).asJson

  def delegateSummary(owner: Owner, receipt: Receipt): Json =
    summaryJson(owner, receipt).mapObject(fields => fields.add("identity", receipt.identity.asJson)
      .add("exitCode", receipt.exitCode.asJson).add("facts", receipt.sbt.asJson))

  def summary(owner: Owner, receipt: Receipt): Record = GoalPhaseNativeMetadata.record(summaryJson(owner, receipt))

  def summaryJson(owner: Owner, receipt: Receipt): Json = {
    val streams = receipt.processObservation.orElse(receipt.carLint.map(_.process)) match {
      case Some(process) => Json.obj("stdout" -> _stream(process.stdout), "stderr" -> _stream(process.stderr))
      case None => receipt.externalCapture.fold(Json.obj(
        "stdout" -> _legacy_stream(receipt.stdout), "stderr" -> _legacy_stream(receipt.stderr))) { ref =>
        def stream(bytes: Long, truncated: Boolean) =
          Json.obj("status" -> (if (truncated) "prefix" else "referenced").asJson, "byteCount" -> bytes.asJson)
        Json.obj("stdout" -> stream(ref.stdoutBytes, ref.stdoutTruncated),
          "stderr" -> stream(ref.stderrBytes, ref.stderrTruncated))
      }
    }
    val facts = receipt.sbt
    val native = receipt.native.map(_.attempt)
    val passed = facts.exists(f => Set(WorkflowSbtValidation.Outcome.Succeeded, WorkflowSbtValidation.Outcome.AdmissionEmpty)(f.outcome)) ||
      receipt.carLint.exists(_.passed) || native.exists(_.verdict == WorkflowValidation.Verdict.Passed) ||
      (receipt.group.nonEmpty && receipt.termination == "group-completed")
    val diagnostic = if (passed) None else Vector(receipt.stderr, receipt.stdout).find(s => s != null && s.nonEmpty).map(_prefix)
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
      "checkIdentity" -> receipt.identity.asJson, "termination" -> receipt.termination.asJson,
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
      diagnostic.fold(located)(text => located.add("diagnostic", text.asJson))
    }
  }

  // Historical text-only receipts carry no byte transport or completeness flag.
  private def _legacy_stream(value: String): Json =
    Json.obj("status" -> (if (Option(value).exists(_.nonEmpty)) "legacy-text" else "unavailable").asJson)

  private def _prefix(value: String): String = value.substring(0, value.offsetByCodePoints(0,
    math.min(512, value.codePointCount(0, math.min(value.length, 1024)))))

  def excerptC(core: ActionCall.Core, owner: Owner, checks: Vector[Receipt], range: Range): Consequence[Record] = {
    val selected = checks.filter(r => r.identity == range.check && range.validationReceipt.forall(_ == owner.validation)) match {
      case Vector(value) => Some(value)
      case _ => None
    }
    val actual = selected.flatMap { receipt =>
      val external = receipt.externalCapture.filter(ref => ref.association.session == owner.session &&
        ref.association.candidateTree == owner.tree && ref.association.check == receipt.identity)
      if (receipt.processObservation.nonEmpty || receipt.carLint.nonEmpty || receipt.externalCapture.isEmpty) Some(receipt)
      else external.flatMap(ref => RepositorySyncNativeMergeValidation.hydrateExternalC(core, receipt, ref.association,
        ResourceReadLimits(WorkflowSbtCapture.maximumArtifactBytes)).toOption)
    }
    val capture = actual.flatMap(receipt => receipt.processObservation.orElse(receipt.carLint.map(_.process)))
      .map(process => if (range.stream == "stdout") process.stdout else process.stderr)
    val text = capture.flatMap(GoalPhaseNativeReviewAttempt.checkCaptureSlice(_, range.firstLine, range.lastLine))
      .orElse(if (capture.nonEmpty || selected.exists(_.externalCapture.nonEmpty)) None
        else selected.flatMap { receipt =>
          val legacy = if (range.stream == "stdout") receipt.stdout else receipt.stderr
          Option(legacy).filter(_.nonEmpty).flatMap { value =>
            val lines = value.linesIterator.drop(range.firstLine - 1).take(range.lastLine - range.firstLine + 1).toVector
            Option.when(lines.size == range.lastLine - range.firstLine + 1)(lines.mkString("\n")).filter(_.nonEmpty)
          }
        }).filter(_.getBytes(UTF_8).length <= _maximumExcerptBytes)
    val fields = Json.obj("status" -> (if (text.nonEmpty) "available" else "unavailable").asJson,
      "sessionId" -> owner.session.asJson, "candidateTree" -> owner.tree.asJson,
      "validationReceipt" -> owner.validation.asJson, "receiptRevision" -> owner.revision.asJson,
      "check" -> range.check.asJson, "stream" -> range.stream.asJson,
      "firstLine" -> range.firstLine.asJson, "lastLine" -> range.lastLine.asJson)
    val result = text.fold(fields)(value => fields.mapObject(_.add("text", value.asJson)
      .add("completeness", (if (capture.nonEmpty) "complete-capture-range" else "legacy-text-range").asJson)))
    Consequence.success(GoalPhaseNativeMetadata.record(result))
  }
}
