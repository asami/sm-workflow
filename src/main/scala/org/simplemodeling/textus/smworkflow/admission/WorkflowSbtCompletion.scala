package org.simplemodeling.textus.smworkflow.admission

import java.util.UUID
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Decoder, Encoder, Json, JsonObject}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*

/** The workflow owns attempt identity and the checks for adopting a saved result. */
private[smworkflow] object WorkflowSbtCompletion {
  final case class Intent(executionId: String, ownerContext: Context, target: Json) {
    def valid: Boolean = ProcessExecutionId.parseC(executionId).isSuccess &&
      ownerContext != null && ownerContext.valid && target != null && target.isObject

    def matches(completion: ProcessExecutionCompletion): Boolean = {
      val provenance = completion.provenance
      provenance.executionId.value == executionId && provenance.family == "sbt" &&
        provenance.operation == ownerContext.operation && _logical_target(provenance.target) == _logical_target(target) &&
        provenance.candidateIdentity.contains(ownerContext.candidateTree) &&
        provenance.callerContext.exists(ownerContext.matches) &&
        provenance.workspace.exists(_.identity == ownerContext.workspace)
    }
  }

  private val _selection_fields = Set("scenario", "testScope", "scopedInput", "validationMode", "validationProvider",
    "validationBatch", "validationDiscovery", "lintInput")

  private def _logical_target(target: Json): Json = target.mapObject(_.filter { case (key, _) => _selection_fields(key) })

  final case class Context(session: String, step: Option[String], sourceRevision: String,
    candidateHead: String, candidateTree: String, check: String, attempt: Int,
    operation: String, workspace: String) {
    def json: JsonObject = this.asJson.asObject.get
    def valid: Boolean = Vector(session, sourceRevision, candidateHead, candidateTree, check,
      operation, workspace).forall(s => s != null && s.nonEmpty && !s.exists(_.isControl)) &&
      step != null && step.forall(s => s != null && s.nonEmpty && !s.exists(_.isControl)) && attempt >= 0
    def matches(value: JsonObject): Boolean = {
      val cursor = Json.fromJsonObject(value).hcursor
      cursor.get[String]("session").contains(session) && cursor.get[Option[String]]("step").contains(step) &&
        cursor.get[String]("sourceRevision").contains(sourceRevision) && cursor.get[String]("check").contains(check) &&
        cursor.get[Int]("attempt").contains(attempt)
    }
  }

  object Context {
    given Encoder[Context] = deriveEncoder
    given Decoder[Context] = deriveDecoder
  }

  object Intent {
    given Encoder[Intent] = deriveEncoder
    given Decoder[Intent] = deriveDecoder
    def fresh(context: Context, target: SbtTarget): Intent =
      Intent(UUID.randomUUID().toString, context, SbtCompletionEvidence.targetIdentity(target))
  }

  final case class Observed(completion: ProcessExecutionCompletion, evidence: SbtCompletionEvidence)

  final case class Reference(intent: Intent, program: String, stdoutBytes: Long, stderrBytes: Long,
    stdoutComplete: Boolean, stderrComplete: Boolean, elapsedMillis: Long, termination: String, exitCode: Option[Int]) {
    def valid: Boolean = intent != null && intent.valid && program != null && program.nonEmpty &&
      stdoutBytes >= 0 && stderrBytes >= 0 && elapsedMillis >= 0 && termination != null &&
      exitCode != null && (termination == "exited") == exitCode.nonEmpty
  }

  object Reference {
    given Encoder[Reference] = deriveEncoder
    given Decoder[Reference] = deriveDecoder[Reference].emap(r =>
      Either.cond(r.valid, r, "Invalid managed SBT completion reference"))
  }

  def reference(intent: Intent, completion: ProcessExecutionCompletion): Reference = {
    val (termination, exitCode) = completion.termination match {
      case ProcessExecutionTermination.Exited(code) => ("exited", Some(code))
      case ProcessExecutionTermination.TimedOut => ("timed-out", None)
      case ProcessExecutionTermination.NotStarted => ("not-started", None)
      case ProcessExecutionTermination.LaunchFailed => ("launch-failed", None)
      case ProcessExecutionTermination.Cancelled => ("cancelled", None)
      case ProcessExecutionTermination.TerminationUnconfirmed => ("termination-unconfirmed", None)
      case ProcessExecutionTermination.OutputLimitExceeded(_) => ("output-limit-exceeded", None)
      case ProcessExecutionTermination.ArtifactLimitExceeded => ("artifact-limit-exceeded", None)
    }
    Reference(intent, completion.provenance.programIdentity, completion.stdout.retainedBytes,
      completion.stderr.retainedBytes, completion.stdout.complete, completion.stderr.complete,
      completion.elapsedMillis, termination, exitCode)
  }

  def factsC(kind: WorkflowSbtValidation.Kind, observed: Observed): Consequence[WorkflowSbtValidation.Facts] = {
    import WorkflowSbtValidation.{Facts, Outcome, Selection}
    val evidence = observed.evidence
    val selection = evidence.testSelection.collect {
      case SbtTestSelectionResult.Verified(classes, suites, tests) => Selection(classes, suites, tests)
    }
    val facts = evidence.outcome match {
      case SbtExecutionOutcome.Succeeded => Facts(kind, Outcome.Succeeded, selection, None)
      case SbtExecutionOutcome.Failed(_) => Facts(kind, Outcome.Failed, None, None)
      case SbtExecutionOutcome.NotExecuted => Facts(kind, Outcome.NotExecuted, None, None)
      case SbtExecutionOutcome.Incomplete(_) => Facts(kind, Outcome.Incomplete, None, None)
      case SbtExecutionOutcome.TestValidationFailed(reason) => Facts(kind, Outcome.Unverified, None, Some(reason.toString))
      case SbtExecutionOutcome.UnverifiedTests(reason) => Facts(kind, Outcome.Unverified, None, Some(reason.toString))
    }
    facts.validateC.map(_ => facts)
  }

  def excerptC(core: ActionCall.Core, ref: Reference, range: ReviewCheckEvidence.Range): Consequence[Option[String]] =
    ProcessExecutionId.parseC(ref.intent.executionId).flatMap { id =>
        val stdout = range.stream == "stdout"
        val stream = if (stdout) ProcessExecutionStream.Stdout else ProcessExecutionStream.Stderr
        val count = if (stdout) ref.stdoutBytes else ref.stderrBytes
        val complete = if (stdout) ref.stdoutComplete else ref.stderrComplete
        val bytes = new ByteArrayOutputStream
        val maximum = ReviewCheckEvidence.maximumExcerptBytes
        @scala.annotation.tailrec
        def at(offset: Long, first: Int, hasBytes: Boolean): Consequence[Option[String]] =
          if (first > range.lastLine || offset >= count || bytes.size() > maximum) {
            val enough = first > range.lastLine || (first == range.lastLine && hasBytes)
            Consequence.success(Option.when(enough && bytes.size() <= maximum)(bytes.toByteArray)
              .flatMap(b => scala.util.Try(UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString.replace("\r\n", "\n").stripSuffix("\n")).toOption))
          } else {
            val size = (count - offset).min(65536L).toInt
            WorkflowManagedProcessExecution.readProcessOutputC(core, id, stream, offset, size) match {
              case Consequence.Success(ProcessOutputRange.Bytes(chunk)) if chunk.size == size =>
                var line = first
                var currentHasBytes = hasBytes
                val iterator = chunk.iterator
                while (iterator.hasNext && line <= range.lastLine && bytes.size() <= maximum) {
                  val b = iterator.next()
                  if (line >= range.firstLine) bytes.write(b)
                  if (b == '\n'.toByte) {
                    line += 1
                    currentHasBytes = false
                  } else currentHasBytes = true
                }
                at(offset + size, line, currentHasBytes)
              case Consequence.Failure(cause) => Consequence.Failure(cause)
              case _ => Consequence.serviceUnavailable("Managed SBT output range could not be read")
            }
          }
        if (complete) at(0L, 1, false) else Consequence.success(None)
    }

  def diagnosticsC(core: ActionCall.Core, ref: Reference, maximumBytes: Int): Consequence[(String, String)] = {
    def readC(id: ProcessExecutionId, stream: ProcessExecutionStream, count: Long): Consequence[String] =
      WorkflowManagedProcessExecution.readProcessOutputC(core, id, stream, 0L, count.max(1L).toInt).flatMap {
        case ProcessOutputRange.Bytes(bytes) if bytes.size.toLong == count =>
          Consequence(UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toArray)).toString)
        case _ => Consequence.serviceUnavailable("Managed SBT diagnostic stream could not be read")
      }
    if (ref.stdoutBytes + ref.stderrBytes > maximumBytes ||
        ref.stdoutBytes > ProcessOutputRange.maximumBytes || ref.stderrBytes > ProcessOutputRange.maximumBytes)
      Consequence.serviceUnavailable("Managed SBT diagnostics exceed the repair input limit")
    else if (!ref.stdoutComplete || !ref.stderrComplete)
      Consequence.serviceUnavailable("Managed SBT diagnostic stream is incomplete")
    else for {
      id <- ProcessExecutionId.parseC(ref.intent.executionId)
      stdout <- readC(id, ProcessExecutionStream.Stdout, ref.stdoutBytes)
      stderr <- readC(id, ProcessExecutionStream.Stderr, ref.stderrBytes)
    } yield stdout -> stderr
  }

  def observedC(intent: Intent, state: ProcessCompletionState): Consequence[Option[Observed]] = {
    def observationC(completion: ProcessExecutionCompletion): Consequence[Option[Observed]] =
      if (intent.matches(completion)) SbtCompletionEvidence.fromC(completion).map(evidence => Some(Observed(completion, evidence)))
      else Consequence.stateConflict("SBT completion crosses its original execution, candidate or check intent")
    state match {
      case ProcessCompletionState.Completed(completion) => observationC(completion)
      case ProcessCompletionState.Partial(Some(completion)) => observationC(completion)
      case ProcessCompletionState.Absent | ProcessCompletionState.Unfinished => Consequence.success(None)
      case ProcessCompletionState.Partial(None) | ProcessCompletionState.Unconfirmed(_) =>
        Consequence.serviceUnavailable("SBT execution has no confirmed result for " + intent.executionId)
      case ProcessCompletionState.Corrupt | ProcessCompletionState.Mismatch | ProcessCompletionState.Unreadable =>
        Consequence.serviceUnavailable("SBT completion is " + state.toString.toLowerCase(java.util.Locale.ROOT) +
          " for " + intent.executionId)
    }
  }
}
