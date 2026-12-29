package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, HCursor, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.{CodingErrorAction, StandardCharsets}
import java.security.{DigestOutputStream, MessageDigest}
import java.util.Base64
import org.goldenport.cncf.processexecution.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.workspace.*

/** Closed persistence adapter for actual CNCF results. Captures are stored once.
  * @since   Oct. 24, 2026
  * @version Nov. 26, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object WorkflowSbtCapture {
  val schema = "sm-workflow.native-sbt-validation-receipt.v2"
  val externalSchema = "sm-workflow.native-sbt-validation-artifact.v1"
  val externalReceiptSchema = "sm-workflow.native-sbt-validation-receipt.v3"
  val maximumArtifactBytes = 128 * 1024 * 1024
  def selectedKind(kind: WorkflowSbtValidation.Kind): Boolean =
    Set(WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Kind.TestOnly)(kind)
  final case class Text(value: String, textStatus: String, trailingUndecodedBytes: Int)

  /** Stable association with one native intent; it is not process success authority. */
  final case class Association(component: String, session: String, intentRevision: Long, participant: String,
    check: String, ordinal: Int, root: String, branch: String, baseHead: String, candidateTree: String)
  object Association {
    given Encoder[Association] = deriveEncoder
    private val decoder: Decoder[Association] = deriveDecoder
    given Decoder[Association] = Decoder.instance(cursor => decoder.tryDecode(cursor).flatMap(value =>
      Either.cond(value.asJson == cursor.value && associationValid(value), value,
        DecodingFailure("Invalid closed external capture association", cursor.history))))
  }
  final case class ExternalReference(workspace: String, path: String, association: Association,
    encodedBytes: Long, contentSha256: String, stdoutBytes: Long, stderrBytes: Long,
    stdoutTruncated: Boolean, stderrTruncated: Boolean, termination: String, exitCode: Option[Int])
  object ExternalReference {
    given Encoder[ExternalReference] = deriveEncoder
    private val decoder: Decoder[ExternalReference] = deriveDecoder
    given Decoder[ExternalReference] = Decoder.instance(cursor => decoder.tryDecode(cursor).flatMap { value =>
      val normalized = cursor.value.mapObject(fields =>
        if (fields.contains("exitCode")) fields else fields.add("exitCode", Json.Null))
      Either.cond(value.asJson == normalized && externalReferenceValid(value), value,
        DecodingFailure("Invalid closed external capture reference", cursor.history))
    })
  }
  private def exact(value: String, max: Int = 4096): Boolean = value != null && value.nonEmpty &&
    value.length <= max && value.trim == value && !value.exists(_.isControl)
  def associationValid(a: Association): Boolean = a != null && a.intentRevision > 0 && a.ordinal > 0 &&
    Vector(a.component, a.session, a.participant, a.check, a.root, a.branch, a.baseHead, a.candidateTree).forall(exact(_))
  def externalReferenceValid(r: ExternalReference): Boolean = r != null &&
    WorkspaceId.parseC(r.workspace).isSuccess && r.workspace != "sm-workflow-repository" &&
    WorkspaceFilePath.parseC(r.path).isSuccess && exact(r.workspace, 256) && exact(r.path) &&
    associationValid(r.association) && r.encodedBytes > 0 && r.encodedBytes <= maximumArtifactBytes &&
    r.contentSha256 != null && r.contentSha256.matches("[0-9a-f]{64}") &&
    r.stdoutBytes >= 0 && r.stderrBytes >= 0 && exact(r.termination, 64) && r.exitCode != null

  private[admission] def artifactHeader(a: Association, facts: WorkflowSbtValidation.Facts): String =
    Json.obj("schemaVersion" -> externalSchema.asJson, "association" -> a.asJson, "facts" -> facts.asJson)
      .noSpaces.dropRight(1) + ",\"process\":{"

  private def _write_artifact(a: Association, facts: WorkflowSbtValidation.Facts,
    process: ProcessExecutionResult, output: OutputStream): Unit = {
    val buffer = new Array[Byte](65536)
    def write(value: String): Unit = output.write(value.getBytes(StandardCharsets.UTF_8))
    def capture(value: ProcessExecutionCapture): Unit = {
      write("{\"contentBase64\":\"")
      val encoded = Base64.getEncoder.wrap(new OutputStream {
        override def write(value: Int): Unit = output.write(value)
        override def write(bytes: Array[Byte], offset: Int, length: Int): Unit = output.write(bytes, offset, length)
      })
      val source = value.content.iterator
      while (source.hasNext) encoded.write(buffer, 0, source.copyToArray(buffer))
      encoded.close()
      write(s"""","byteCount":${value.byteCount},"truncated":${value.truncated}}""")
    }
    write(artifactHeader(a, facts))
    write("\"termination\":" + _termination_json(process.termination).noSpaces + ",\"stdout\":")
    capture(process.stdout)
    write(",\"stderr\":")
    capture(process.stderr)
    write(s""","artifacts":[],"elapsedMillis":${process.elapsedMillis},"safeProgramIdentity":${process.safeProgramIdentity.asJson.noSpaces}""")
    process.admissionEvents.foreach(events => write(",\"admissionEvents\":" + _admission_events(events).noSpaces))
    write("}}")
  }

  private final class ArtifactBytes(limit: Int) extends OutputStream {
    private val _result = Vector.newBuilder[Byte]
    private var _size = 0
    private def _check(length: Int): Unit = {
      if (length > limit - _size) throw new java.io.IOException("External SBT capture exceeds its artifact policy")
      _size += length
    }
    override def write(value: Int): Unit = {
      _check(1)
      _result += value.toByte
    }
    override def write(bytes: Array[Byte], offset: Int, length: Int): Unit = {
      _check(length)
      var index = offset
      while (index < offset + length) {
        _result += bytes(index)
        index += 1
      }
    }
    def result(): Vector[Byte] = _result.result()
  }

  private def _fingerprint(a: Association, facts: WorkflowSbtValidation.Facts, process: ProcessExecutionResult,
    sink: OutputStream): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    _write_artifact(a, facts, process, new DigestOutputStream(sink, digest))
    java.util.HexFormat.of().formatHex(digest.digest())
  }

  private def _archive_bytes_c(a: Association, facts: WorkflowSbtValidation.Facts, process: ProcessExecutionResult,
    limit: Int): Consequence[(Vector[Byte], String)] = {
    val target = new ArtifactBytes(limit)
    try {
      val fingerprint = _fingerprint(a, facts, process, target)
      Consequence.success((target.result(), fingerprint))
    } catch {
      case _: java.io.IOException =>
        Consequence.stateConflict("Actual complete external capture exceeds its finite artifact policy")
    }
  }
  private def hash(bytes: Array[Byte]): String = java.util.HexFormat.of()
    .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
  private def _capture_matches(r: ExternalReference, facts: WorkflowSbtValidation.Facts, p: ProcessExecutionResult): Boolean =
    externalReferenceValid(r) && structurallyValid(p, facts) && r.stdoutBytes == p.stdout.byteCount &&
    r.stderrBytes == p.stderr.byteCount && r.stdoutTruncated == p.stdout.truncated &&
    r.stderrTruncated == p.stderr.truncated && r.termination == termination(p) && r.exitCode == exitCode(p)

  def externalMatches(r: ExternalReference, facts: WorkflowSbtValidation.Facts, p: ProcessExecutionResult): Boolean =
    _capture_matches(r, facts, p) && {
      var size = 0L
      val sink = new OutputStream {
        override def write(value: Int): Unit = size += 1
        override def write(bytes: Array[Byte], offset: Int, length: Int): Unit = size += length
      }
      _fingerprint(r.association, facts, p, sink) == r.contentSha256 && size == r.encodedBytes
    }

  /** The owning File operation writes and forces the complete staging file,
    * then links those exact bytes at the admitted create-only destination.
    */
  def archiveC(core: ActionCall.Core, workspace: String, path: String, association: Association,
    facts: WorkflowSbtValidation.Facts, process: ProcessExecutionResult,
    limits: ResourceReadLimits): Consequence[ExternalReference] = for {
    _ <- if (associationValid(association) && structurallyValid(process, facts) && selectedKind(facts.kind) && limits != null &&
      limits.maximumBytes > 0 && limits.maximumBytes <= maximumArtifactBytes && workspace != "sm-workflow-repository")
      Consequence.unit else Consequence.stateConflict("External capture requires valid actual observation and finite owned artifact policy")
    target <- WorkspaceId.parseC(workspace)
    file <- WorkspaceFilePath.parseC(path)
    prepared <- _archive_bytes_c(association, facts, process, limits.maximumBytes)
    (expected, fingerprint) = prepared
    written <- WorkflowFileExecution.writeBytesC(core, FileTarget(target), file, expected,
      FileRepresentation.Identity, FileWritePolicy(limits))
    _ <- if (written.outcome == FileWriteOutcome.Created) Consequence.unit
      else Consequence.stateConflict("External capture path already exists or was not created")
    reference = ExternalReference(workspace, path, association, expected.length.toLong, fingerprint,
      process.stdout.byteCount, process.stderr.byteCount, process.stdout.truncated, process.stderr.truncated,
      termination(process), exitCode(process))
    _ <- if (_capture_matches(reference, facts, process)) Consequence.unit
      else Consequence.stateConflict("External capture reference does not bind actual observation")
  } yield reference

  /** Reopen only the exact scoped canonical artifact; a missing or changed file is not success. */
  def hydrateC(core: ActionCall.Core, reference: ExternalReference, expected: Association,
    facts: WorkflowSbtValidation.Facts, limits: ResourceReadLimits,
    readWorkspace: Option[String] = None, verifyEmission: Boolean = false): Consequence[ProcessExecutionResult] = for {
    bytes <- _read_verified_c(core, reference, expected, limits, readWorkspace)
    process <- _decode_artifact_c(bytes, reference, expected, facts)
    _ <- if (!verifyEmission || WorkflowSbtExcerpt.canonicalLayout(bytes, reference, facts) ||
      externalMatches(reference, facts, process)) Consequence.unit
      else Consequence.stateConflict("External capture differs from the canonical typed emission")
  } yield process

  private def _read_verified_c(core: ActionCall.Core, reference: ExternalReference, expected: Association,
    limits: ResourceReadLimits, readWorkspace: Option[String]): Consequence[Vector[Byte]] = for {
    _ <- if (externalReferenceValid(reference) && reference.association == expected && limits != null &&
      limits.maximumBytes > 0 && limits.maximumBytes <= maximumArtifactBytes && reference.encodedBytes <= limits.maximumBytes)
      Consequence.unit else Consequence.stateConflict("External capture scope or finite read policy differs")
    target <- WorkspaceId.parseC(readWorkspace.getOrElse(reference.workspace))
    file <- WorkspaceFilePath.parseC(reference.path)
    read <- WorkflowFileExecution.readBytesC(core, FileTarget(target), file, FileRepresentation.Identity,
      FileReadPolicy(ResourceReadLimits(reference.encodedBytes.toInt)))
    bytes <- read.bytes.map(Consequence.success).getOrElse(Consequence.stateConflict("External capture is unavailable"))
    _ <- if (bytes.size.toLong == reference.encodedBytes && _digest_bytes(bytes) == reference.contentSha256)
      Consequence.unit else Consequence.stateConflict("External capture bytes differ from their retained reference")
  } yield bytes

  private def _digest_bytes(bytes: Vector[Byte]): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = new Array[Byte](65536)
    val source = bytes.iterator
    while (source.hasNext) digest.update(buffer, 0, source.copyToArray(buffer))
    java.util.HexFormat.of().formatHex(digest.digest())
  }

  private def _decode_artifact_c(bytes: Vector[Byte], reference: ExternalReference, expected: Association,
    facts: WorkflowSbtValidation.Facts): Consequence[ProcessExecutionResult] = for {
    raw <- Consequence.success(bytes.toArray)
    json <- io.circe.parser.parse(new String(raw, StandardCharsets.UTF_8))
      .fold(e => Consequence.stateConflict(e.message), Consequence.success)
    processJson <- json.hcursor.get[Json]("process").fold(e => Consequence.stateConflict(e.message), Consequence.success)
    process <- decode(processJson).fold(Consequence.stateConflict(_), Consequence.success)
    _ <- if (_artifact_matches(json, raw, expected, facts, processJson) &&
      _capture_matches(reference, facts, process))
      Consequence.unit else Consequence.stateConflict("External capture is malformed, noncanonical or contradictory")
  } yield process

  /** Legacy encoded artifacts use their existing owner File verification. */
  private[admission] def rangeC(core: ActionCall.Core, reference: ExternalReference,
    facts: WorkflowSbtValidation.Facts, stream: ProcessExecutionStream,
    offset: Long, length: Int): Consequence[WorkflowProcessOutput.Slice] = {
    val stdout = stream == ProcessExecutionStream.Stdout
    val retained = if (stdout) reference.stdoutBytes else reference.stderrBytes
    for {
      count <- WorkflowProcessOutput.sliceSizeC(retained, offset, length)
      _ <- WorkflowProcessOutput.requireCompleteC(reference.termination, reference.stdoutTruncated || reference.stderrTruncated)
      bytes <- _read_verified_c(core, reference, reference.association, ResourceReadLimits(maximumArtifactBytes), None)
      result <- WorkflowSbtExcerpt.range(bytes, reference, facts, stdout, offset.toInt, count) match {
        case Some(selected) => Consequence.success(WorkflowProcessOutput.Slice(retained, selected))
        case None => _decode_artifact_c(bytes, reference, reference.association, facts)
          .flatMap(process => WorkflowProcessOutput.inlineRangeC(if (stdout) process.stdout else process.stderr, offset, length))
      }
    } yield result
  }

  private[admission] final case class Excerpt(text: Option[String], encodedBytesRead: Long,
    decodedBytesScanned: Long, returnedBytes: Int, legacyHydration: Boolean)

  private[admission] def excerptC(core: ActionCall.Core, reference: ExternalReference,
    facts: WorkflowSbtValidation.Facts, range: ReviewCheckEvidence.Range): Consequence[Excerpt] = for {
    _ <- if (reference != null && facts != null && selectedKind(facts.kind)) Consequence.unit
      else Consequence.stateConflict("Review excerpt requires its retained SBT capture and facts")
    bytes <- _read_verified_c(core, reference, reference.association, ResourceReadLimits(maximumArtifactBytes), None)
    result <- WorkflowSbtExcerpt.read(bytes, reference, facts, range) match {
      case Some(value) => Consequence.success(value)
      // Preserve the legacy verification route if the bounded reader cannot
      // recognize the layout. The owning receipt still requires emitted bytes.
      case None => _decode_artifact_c(bytes, reference, reference.association, facts).flatMap { process =>
        if (!externalMatches(reference, facts, process) || !valid(process, facts))
          Consequence.stateConflict("External capture text contradicts its observation")
        else {
          val capture = if (range.stream == "stdout") process.stdout else process.stderr
          val value = ReviewCheckEvidence.captureRange(capture, range.firstLine, range.lastLine)
          Consequence.success(Excerpt(value, bytes.size.toLong, process.stdout.byteCount + process.stderr.byteCount,
            value.fold(0)(_.getBytes(StandardCharsets.UTF_8).length), legacyHydration = true))
        }
      }
    }
  } yield result

  /** A retained native intent may name a previously created artifact whose receipt save failed.
    * Discovery never runs a process; the exact association and entire closed artifact are required.
    */
  def discoverC(core: ActionCall.Core, workspace: String, path: String, expected: Association,
    limits: ResourceReadLimits): Consequence[(ExternalReference, WorkflowSbtValidation.Facts, ProcessExecutionResult)] = for {
    _ <- if (associationValid(expected) && limits != null && limits.maximumBytes > 0 &&
      limits.maximumBytes <= maximumArtifactBytes && workspace != "sm-workflow-repository") Consequence.unit
      else Consequence.stateConflict("External capture discovery requires an exact owner and finite policy")
    target <- WorkspaceId.parseC(workspace)
    file <- WorkspaceFilePath.parseC(path)
    read <- WorkflowFileExecution.readBytesC(core, FileTarget(target), file, FileRepresentation.Identity, FileReadPolicy(limits))
    bytes <- read.bytes.map(Consequence.success).getOrElse(Consequence.stateConflict("External capture is unavailable"))
    bytesArray = bytes.toArray
    json <- io.circe.parser.parse(new String(bytesArray, StandardCharsets.UTF_8))
      .fold(e => Consequence.stateConflict(e.message), Consequence.success)
    facts <- json.hcursor.get[WorkflowSbtValidation.Facts]("facts").fold(e => Consequence.stateConflict(e.message), Consequence.success)
    raw <- json.hcursor.get[Json]("process").fold(e => Consequence.stateConflict(e.message), Consequence.success)
    process <- decode(raw).fold(Consequence.stateConflict(_), Consequence.success)
    _ <- if (selectedKind(facts.kind) && structurallyValid(process, facts) &&
      _artifact_matches(json, bytesArray, expected, facts, raw))
      Consequence.unit else Consequence.stateConflict("External capture discovery found foreign or contradictory data")
    reference = ExternalReference(workspace, path, expected, bytesArray.length.toLong, hash(bytesArray),
      process.stdout.byteCount, process.stderr.byteCount, process.stdout.truncated, process.stderr.truncated,
      termination(process), exitCode(process))
    _ <- if (_capture_matches(reference, facts, process)) Consequence.unit
      else Consequence.stateConflict("External capture discovery is noncanonical")
  } yield (reference, facts, process)

  // The caller has verified the closed process JSON. Reuse that JSON for the
  // canonical byte comparison instead of Base64-encoding both streams again.
  private def _artifact_matches(json: Json, raw: Array[Byte], association: Association,
    facts: WorkflowSbtValidation.Facts, process: Json): Boolean = {
    val expected = Json.obj("schemaVersion" -> externalSchema.asJson, "association" -> association.asJson,
      "facts" -> facts.asJson, "process" -> process)
    json == expected && java.util.Arrays.equals(raw, json.noSpaces.getBytes(StandardCharsets.UTF_8))
  }

  /** Upper bound for the canonical process JSON, not for its enclosing receipt.
    * The caller must separately account for its artifact wrapper and the complete
    * current/next mechanical transition envelopes. Use arbitrary precision while
    * calculating so an oversized configured policy cannot wrap into an admission.
    */
  def maximumEncodedProcessBytes(stdoutBytes: Long, stderrBytes: Long): Option[Long] = {
    if (stdoutBytes < 0 || stderrBytes < 0) None
    else {
      def capture = Json.obj("contentBase64" -> Json.fromString(""),
        "byteCount" -> Json.fromLong(Long.MaxValue), "truncated" -> Json.False)
      val fixed = Json.obj(
        "termination" -> Json.obj("kind" -> "output-limit-exceeded".asJson, "stream" -> "stdout".asJson),
        "stdout" -> capture, "stderr" -> capture,
        "artifacts" -> Json.arr(), "elapsedMillis" -> Json.fromLong(Long.MaxValue),
        "safeProgramIdentity" -> Json.fromString("a" * 64)).noSpaces.getBytes(StandardCharsets.UTF_8).length
      def base64(n: Long): BigInt = ((BigInt(n) + 2) / 3) * 4
      val total = BigInt(fixed) + base64(stdoutBytes) + base64(stderrBytes)
      Option.when(total.isValidLong)(total.toLong)
    }
  }

  def text(capture: ProcessExecutionCapture): Text = {
    if (!_capture_valid(capture)) return Text("", "unavailable", 0)
    val decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    val input = ByteBuffer.wrap(capture.content.toArray)
    val output = CharBuffer.allocate(capture.content.size)
    val result = decoder.decode(input, output, !capture.truncated)
    output.flip()
    val decoded = output.toString
    if (result.isError || decoded.contains('\u0000') || input.remaining > 3 ||
        (!capture.truncated && input.hasRemaining)) Text("", "unavailable", 0)
    else Text(decoded, if (capture.truncated) "prefix" else "complete", input.remaining)
  }

  def termination(result: ProcessExecutionResult): String = result.termination match {
    case ProcessExecutionTermination.Exited(_) => "exited"
    case ProcessExecutionTermination.NotStarted => "not-started"
    case ProcessExecutionTermination.LaunchFailed => "launch-failed"
    case ProcessExecutionTermination.TimedOut => "timed-out"
    case ProcessExecutionTermination.Cancelled => "cancelled"
    case ProcessExecutionTermination.TerminationUnconfirmed => "termination-unconfirmed"
    case ProcessExecutionTermination.OutputLimitExceeded(_) => "output-limit-exceeded"
    case ProcessExecutionTermination.ArtifactLimitExceeded => "artifact-limit-exceeded"
  }
  def exitCode(result: ProcessExecutionResult): Option[Int] = result.termination match {
    case ProcessExecutionTermination.Exited(code) => Some(code)
    case _ => None
  }

  /** Raw structural validity permits retaining non-text bytes; it does not make
    * those bytes usable as diagnostic text or a successful observation. */
  def structurallyValid(result: ProcessExecutionResult, facts: WorkflowSbtValidation.Facts): Boolean =
    result != null && facts != null && facts.valid && result.termination != null &&
      result.admissionEvents != null && result.admissionEvents.forall(events =>
        events != null && events.valid && facts.effectiveTestScope == SbtTestScope.Admission) &&
      _capture_valid(result.stdout) && _capture_valid(result.stderr) && result.artifacts != null &&
      result.artifacts.isEmpty && result.elapsedMillis >= 0 && result.safeProgramIdentity != null &&
      result.safeProgramIdentity.matches("[a-z][a-z0-9-]{0,63}") && {
        val incomplete = facts.outcome == WorkflowSbtValidation.Outcome.Incomplete
        val truncation = result.stdout.truncated || result.stderr.truncated
        val terminal = result.termination match {
          case ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout) => incomplete && result.stdout.truncated
          case ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stderr) => incomplete && result.stderr.truncated
          case ProcessExecutionTermination.TerminationUnconfirmed => incomplete
          case ProcessExecutionTermination.Exited(code) => !truncation && (facts.outcome match {
            case WorkflowSbtValidation.Outcome.Succeeded | WorkflowSbtValidation.Outcome.AdmissionEmpty => code == 0
            case WorkflowSbtValidation.Outcome.Failed => code != 0 ||
              (facts.kind == WorkflowSbtValidation.Kind.TestOnly && WorkflowSbtValidation.formalTestFailure(facts.reason))
            case WorkflowSbtValidation.Outcome.Unverified => code == 0
            case _ => false
          })
          case ProcessExecutionTermination.NotStarted => !truncation && facts.outcome == WorkflowSbtValidation.Outcome.NotExecuted
          case _ => !truncation && incomplete
        }
        terminal
      }

  def valid(result: ProcessExecutionResult, facts: WorkflowSbtValidation.Facts): Boolean =
    structurallyValid(result, facts) && Vector(result.stdout, result.stderr)
      .forall(c => c.truncated || text(c).textStatus == "complete")

  def encode(result: ProcessExecutionResult): Json = Json.obj(
    "termination" -> _termination_json(result.termination),
    "stdout" -> _capture_json(result.stdout), "stderr" -> _capture_json(result.stderr),
    "artifacts" -> Json.arr(), "elapsedMillis" -> result.elapsedMillis.asJson,
    "safeProgramIdentity" -> result.safeProgramIdentity.asJson).mapObject(fields =>
      result.admissionEvents.fold(fields)(events => fields.add("admissionEvents", _admission_events(events))))

  def projection(result: ProcessExecutionResult): Json = encode(result).mapObject { fields =>
    Vector("stdout" -> result.stdout, "stderr" -> result.stderr).foldLeft(fields) { case (prior, (key, capture)) =>
      val derived = text(capture)
      prior.add(key, _capture_json(capture).mapObject(_.add("textStatus", derived.textStatus.asJson)
        .add("trailingUndecodedBytes", derived.trailingUndecodedBytes.asJson)))
    }
  }

  def decode(value: Json): Either[String, ProcessExecutionResult] = for {
    _ <- _keys(value, Set("termination", "stdout", "stderr", "artifacts", "elapsedMillis", "safeProgramIdentity") ++
      value.hcursor.downField("admissionEvents").focus.map(_ => "admissionEvents"))
    terminal <- value.hcursor.get[Json]("termination").left.map(_.message).flatMap(_decode_termination)
    out <- value.hcursor.get[Json]("stdout").left.map(_.message).flatMap(_decode_capture)
    err <- value.hcursor.get[Json]("stderr").left.map(_.message).flatMap(_decode_capture)
    artifacts <- value.hcursor.get[Vector[Json]]("artifacts").left.map(_.message)
    _ <- Either.cond(artifacts.isEmpty, (), "Tagged SBT artifacts must be empty")
    elapsed <- _long(value.hcursor, "elapsedMillis")
    program <- value.hcursor.get[String]("safeProgramIdentity").left.map(_.message)
    events <- value.hcursor.downField("admissionEvents").focus match {
      case None => Right(None)
      case Some(data) => _decode_admission_events(data).map(Some(_))
    }
    result = ProcessExecutionResult(terminal, out, err, Vector.empty, elapsed, program, events)
    _ <- Either.cond(value.hcursor.downField("elapsedMillis").focus.contains(elapsed.asJson),
      (), "Noncanonical process observation")
  } yield result

  private def _admission_events(events: SbtAdmissionEventCapture): Json = Json.obj(
    "invocation" -> events.invocation.asJson,
    "payload" -> Base64.getEncoder.encodeToString(events.payload.toArray).asJson)

  private def _decode_admission_events(value: Json): Either[String, SbtAdmissionEventCapture] = for {
    _ <- _keys(value, Set("invocation", "payload"))
    invocation <- value.hcursor.get[String]("invocation").left.map(_.message)
    encoded <- value.hcursor.get[String]("payload").left.map(_.message)
    _ <- Either.cond(encoded.length.toLong <= (SbtAdmissionEventCapture.maximumBytes.toLong + 2L) / 3L * 4L,
      (), "Admission event data is too large")
    bytes <- scala.util.Try(Base64.getDecoder.decode(encoded)).toEither.left.map(_ => "Invalid Base64 Admission event data")
    result = SbtAdmissionEventCapture(invocation, bytes.toVector)
    _ <- Either.cond(result.valid && _admission_events(result) == value, (), "Invalid or noncanonical Admission event data")
  } yield result

  private def _capture_valid(value: ProcessExecutionCapture): Boolean = value != null && value.content != null &&
    value.byteCount >= 0 && value.byteCount == value.content.size.toLong
  private def _capture_json(value: ProcessExecutionCapture): Json = Json.obj(
    "contentBase64" -> Base64.getEncoder.encodeToString(value.content.toArray).asJson,
    "byteCount" -> value.byteCount.asJson, "truncated" -> value.truncated.asJson)
  private def _decode_capture(value: Json): Either[String, ProcessExecutionCapture] = for {
    _ <- _keys(value, Set("contentBase64", "byteCount", "truncated"))
    encoded <- value.hcursor.get[String]("contentBase64").left.map(_.message)
    count <- _long(value.hcursor, "byteCount")
    _ <- Either.cond(value.hcursor.downField("byteCount").focus.contains(count.asJson) &&
      count <= Int.MaxValue && _canonical_padding(encoded.length, count.toInt, index => encoded.charAt(index).toInt),
      (), "Invalid or noncanonical capture/count")
    bytes <- scala.util.Try(Base64.getDecoder.decode(encoded).toVector).toEither.left.map(_ => "Invalid Base64 capture")
    truncated <- value.hcursor.get[Boolean]("truncated").left.map(_.message)
    result = ProcessExecutionCapture(bytes, count, truncated)
    _ <- Either.cond(_capture_valid(result), (), "Invalid capture/count")
  } yield result
  private[admission] def _canonical_padding(encodedLength: Int, byteCount: Int, at: Int => Int): Boolean = {
    val expected = ((byteCount.toLong + 2) / 3) * 4
    if (encodedLength != expected) false
    else byteCount % 3 match {
      case 0 => encodedLength == 0 || at(encodedLength - 1) != '='.toInt
      case 1 => at(encodedLength - 1) == '='.toInt && at(encodedLength - 2) == '='.toInt &&
        _padding_bits(at(encodedLength - 3), 15)
      case _ => at(encodedLength - 1) == '='.toInt && _padding_bits(at(encodedLength - 2), 3)
    }
  }

  private def _padding_bits(byte: Int, mask: Int): Boolean = {
    val value = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".indexOf(byte)
    value >= 0 && (value & mask) == 0
  }
  private def _termination_json(value: ProcessExecutionTermination): Json = value match {
    case ProcessExecutionTermination.Exited(code) => Json.obj("kind" -> "exited".asJson, "exitCode" -> code.asJson)
    case ProcessExecutionTermination.OutputLimitExceeded(stream) => Json.obj("kind" -> "output-limit-exceeded".asJson,
      "stream" -> (if (stream == ProcessExecutionStream.Stdout) "stdout" else "stderr").asJson)
    case other => Json.obj("kind" -> termination(ProcessExecutionResult(other, null, null, Vector.empty, 0, "")).asJson)
  }
  private def _decode_termination(value: Json): Either[String, ProcessExecutionTermination] = for {
    kind <- value.hcursor.get[String]("kind").left.map(_.message)
    terminal <- kind match {
      case "exited" => value.hcursor.get[Int]("exitCode").left.map(_.message).map(ProcessExecutionTermination.Exited(_))
      case "output-limit-exceeded" => value.hcursor.get[String]("stream").left.map(_.message).flatMap {
        case "stdout" => Right(ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stdout))
        case "stderr" => Right(ProcessExecutionTermination.OutputLimitExceeded(ProcessExecutionStream.Stderr))
        case _ => Left("Unknown output-limit stream")
      }
      case "not-started" => Right(ProcessExecutionTermination.NotStarted)
      case "launch-failed" => Right(ProcessExecutionTermination.LaunchFailed)
      case "timed-out" => Right(ProcessExecutionTermination.TimedOut)
      case "cancelled" => Right(ProcessExecutionTermination.Cancelled)
      case "termination-unconfirmed" => Right(ProcessExecutionTermination.TerminationUnconfirmed)
      case "artifact-limit-exceeded" => Right(ProcessExecutionTermination.ArtifactLimitExceeded)
      case _ => Left("Unknown process termination")
    }
    _ <- Either.cond(_termination_json(terminal) == value, (), "Invalid closed termination")
  } yield terminal
  private def _keys(value: Json, keys: Set[String]): Either[String, Unit] =
    Either.cond(value != null && value.asObject.exists(o => o.keys.toSet == keys && o.values.forall(!_.isNull)),
      (), "Process observation requires its exact non-null fields")
  private def _long(cursor: HCursor, key: String): Either[String, Long] =
    cursor.downField(key).focus.flatMap(_.asNumber).flatMap(_.toLong).filter(_ >= 0)
      .toRight("Process observation requires a nonnegative integer " + key)
}
