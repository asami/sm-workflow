package org.simplemodeling.textus.smworkflow.admission

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Decoder, DecodingFailure, Encoder, HCursor, Json, JsonObject}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.component.ComponentId
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceRelativePath}
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{InstanceIdentity, InstanceRevision}
import org.goldenport.cncf.processexecution.*

/** The workflow owns attempt identity and the checks for adopting a saved result. */
private[smworkflow] object WorkflowSbtCompletion {
  final case class Intent(executionId: StoredProcessExecutionId, ownerContext: Context, target: Target) {
    val operation = SbtOperation.Test
    def valid: Boolean = executionId != null && ownerContext != null && target != null

    def matches(completion: ProcessExecutionCompletion[Context], facts: SbtExecutionFacts): Boolean = {
      val provenance = completion.provenance
      provenance.executionId == executionId && completion.callerContext.contains(ownerContext) &&
        provenance.candidateIdentity.contains(ownerContext.candidateTree.value) &&
        facts.operation == operation && facts.target == target.identity
    }
  }

  final case class Context(session: InstanceIdentity, step: Option[String], sourceRevision: InstanceRevision,
    candidateHead: GitObjectId, candidateTree: GitObjectId, check: String, attempt: Int)

  object Context {
    private final case class Fields(session: String, step: Option[String], sourceRevision: String,
      candidateHead: String, candidateTree: String, check: String, attempt: Int)
    private given Encoder[Fields] = deriveEncoder
    private given Decoder[Fields] = deriveDecoder

    def createC(session: InstanceIdentity, step: Option[String], sourceRevision: String,
      candidate: GoalPhaseOrderedProgression.Snapshot, check: String, attempt: Int): Consequence[Context] = for {
      revision <- sourceRevision.toLongOption.filter(n => n > 0 && n.toString == sourceRevision)
        .map(n => Consequence.success(InstanceRevision(n))).getOrElse(_invalid_c[InstanceRevision]("source revision"))
      head <- GitObjectId.parseC(candidate.head)
      tree <- GitObjectId.parseC(candidate.tree)
      _ <- if (_id_text(session.value) && step.forall(_id_text) && _id_text(check) && attempt >= 0) Consequence.unit
        else _invalid_c[Unit]("caller context")
    } yield Context(session, step, revision, head, tree, check, attempt)

    private def _id_text(value: String): Boolean =
      value != null && value.nonEmpty && !value.exists(_.isControl)

    given Encoder[Context] = Encoder.instance(c => Fields(c.session.value, c.step, c.sourceRevision.value.toString,
      c.candidateHead.value, c.candidateTree.value, c.check, c.attempt).asJson)
    given Decoder[Context] = Decoder.instance(cursor => cursor.as[Fields].flatMap { f =>
      _decoded_c(cursor, createC(InstanceIdentity(f.session), f.step, f.sourceRevision,
        GoalPhaseOrderedProgression.Snapshot(f.candidateHead, f.candidateTree), f.check, f.attempt))
    })

    given ProcessCompletionContextCodec[Context] with {
      def schema: String = "sm-workflow.sbt-execution-context.v1"
      def encode(value: Context): Consequence[Json] = Consequence.success(value.asJson)
      def decode(value: Json): Consequence[Context] =
        value.as[Context].fold(e => _invalid_c(e.message), Consequence.success)
      override def decodeLegacy(value: JsonObject): Consequence[Context] = decode(Json.fromJsonObject(value))
    }
  }

  /** The currently adopted route is ordinary FULL Test, with an optional bound input. */
  final case class Target(workspace: WorkspaceId, scopedInput: Option[SbtScopedInput]) {
    def identity: SbtCompletionTargetIdentity =
      SbtCompletionTargetIdentity.from(SbtTarget(workspace, scopedInput = scopedInput))
  }

  object Target {
    private final case class Scoped(component: String, buildWorkspace: String, ownerWorkspace: String,
      scope: String, selection: String, input: String)
    private given Encoder[Scoped] = deriveEncoder
    private given Decoder[Scoped] = deriveDecoder

    def fromC(target: SbtTarget): Consequence[Target] = {
      val selected = Target(target.workspaceId, target.scopedInput)
      if (target.scopedInput.forall(i => i.buildWorkspace == target.workspaceId && i.publication.isEmpty) &&
          selected.identity == SbtCompletionTargetIdentity.from(target)) Consequence.success(selected)
      else _invalid_c("ordinary FULL Test target")
    }

    given Encoder[Target] = Encoder.instance(t => Json.obj("workspace" -> t.workspace.value.asJson,
      "scopedInput" -> t.scopedInput.map(i => Scoped(i.component.name, i.buildWorkspace.value, i.ownerWorkspace.value,
        i.scope, i.selection, i.input.value)).asJson))
    given Decoder[Target] = Decoder.instance(cursor => _decode(cursor, legacy = false))

    def legacy(cursor: HCursor): Decoder.Result[Target] = _decode(cursor, legacy = true)

    private def _decode(cursor: HCursor, legacy: Boolean): Decoder.Result[Target] = for {
      workspace <- cursor.get[String]("workspace").flatMap(w => _decoded_c(cursor, WorkspaceId.parseC(w)))
      raw <- if (legacy) cursor.get[Option[Vector[Json]]]("scopedInput").flatMap {
        case None => Right(None)
        case Some(Vector(component, build, owner, scope, selection, input, publication)) if publication.isNull =>
          Vector(component, build, owner, scope, selection, input).map(_.asString) match {
            case Vector(Some(c), Some(b), Some(o), Some(s), Some(k), Some(i)) => Right(Some(Scoped(c, b, o, s, k, i)))
            case _ => Left(DecodingFailure("Invalid previous scoped SBT input", cursor.history))
          }
        case _ => Left(DecodingFailure("Invalid previous scoped SBT input", cursor.history))
      } else cursor.get[Option[Scoped]]("scopedInput")
      selected <- _decoded_c(cursor, raw.fold(Consequence.success(Option.empty[SbtScopedInput])) { s => for {
        _ <- if (s.buildWorkspace == workspace.value && s.component.nonEmpty && s.scope.nonEmpty && s.selection.nonEmpty)
          Consequence.unit else _invalid_c[Unit]("scoped SBT input")
        owner <- WorkspaceId.parseC(s.ownerWorkspace)
        path <- WorkspaceRelativePath.parseC(s.input)
        component <- Consequence(ComponentId(s.component))
      } yield Some(SbtScopedInput(component, workspace, owner, s.scope, s.selection, path)) })
      _ <- if (!legacy || _legacy_full(cursor)) Right(())
        else Left(DecodingFailure("Previous durable SBT target is not ordinary FULL Test", cursor.history))
    } yield Target(workspace, selected)

    private def _legacy_full(cursor: HCursor): Boolean =
      cursor.get[String]("testScope").contains("Full") && cursor.get[Boolean]("validationDiscovery").contains(false) &&
        cursor.get[Boolean]("compilerEvidenceRequested").contains(false) &&
        cursor.get[Vector[Json]]("validationBatch").contains(Vector.empty) &&
        Vector("scenario", "validationEstimate", "validationMode", "validationProvider", "lintInput").forall(k =>
          cursor.get[Option[Json]](k).contains(None))
  }

  object Intent {
    given Encoder[Intent] = Encoder.instance(i => Json.obj("executionId" -> i.executionId.value.asJson,
      "ownerContext" -> i.ownerContext.asJson, "target" -> i.target.asJson, "operation" -> i.operation.toString.asJson))
    given Decoder[Intent] = Decoder.instance { cursor => for {
      id <- cursor.get[String]("executionId").flatMap(value => _decoded_c(cursor, StoredProcessExecutionId.parseC(value)))
      context <- cursor.get[Context]("ownerContext")
      operation <- cursor.get[Option[String]]("operation")
      legacy = operation.isEmpty
      _ <- Either.cond(!legacy || id.isInstanceOf[StoredProcessExecutionId.LegacyUuid], (),
        DecodingFailure("Previous intent format requires a UUID", cursor.history))
      target <- if (legacy) cursor.downField("target").success.toRight(
        DecodingFailure("Previous intent lacks a target", cursor.history)).flatMap(Target.legacy)
        else cursor.get[Target]("target")
      prior = cursor.downField("ownerContext")
      _ <- Either.cond(operation.orElse(prior.get[String]("operation").toOption).contains(SbtOperation.Test.toString) &&
        (!legacy || prior.get[String]("workspace").contains(target.workspace.value)), (),
        DecodingFailure("Invalid managed SBT operation and workspace", cursor.history))
    } yield Intent(id, context, target) }

    def freshC(core: ActionCall.Core, context: Context, target: SbtTarget): Consequence[Intent] = for {
      selected <- Target.fromC(target)
      id <- ProcessExecutionId.generateC(core.executionContext.clock.instant(), core.executionContext.idGeneration)
    } yield Intent(id, context, selected)
  }

  private def _decoded_c[A](cursor: HCursor, value: Consequence[A]): Decoder.Result[A] = value match {
    case Consequence.Success(a) => Right(a)
    case Consequence.Failure(cause) => Left(DecodingFailure(cause.show, cursor.history))
  }

  private def _invalid_c[A](field: String): Consequence[A] =
    Consequence.stateConflict(s"Invalid durable SBT ${field}")

  final case class Observed(completion: ProcessExecutionCompletion[Context], evidence: SbtCompletionEvidence)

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

  def reference(intent: Intent, completion: ProcessExecutionCompletion[Context]): Reference = {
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

  def excerptC(core: ActionCall.Core, ref: Reference, range: ReviewCheckEvidence.Range): Consequence[Option[String]] = {
    val id = ref.intent.executionId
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
    def readC(id: StoredProcessExecutionId, stream: ProcessExecutionStream, count: Long): Consequence[String] =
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
      stdout <- readC(ref.intent.executionId, ProcessExecutionStream.Stdout, ref.stdoutBytes)
      stderr <- readC(ref.intent.executionId, ProcessExecutionStream.Stderr, ref.stderrBytes)
    } yield stdout -> stderr
  }

  def observedC(intent: Intent, state: SbtCompletionState[Context]): Consequence[Option[Observed]] = {
    def observationC(completion: ProcessExecutionCompletion[Context]): Consequence[Option[Observed]] = state.sbt match {
      case Some(facts) if intent.matches(completion, facts) =>
        Consequence.success(Some(Observed(completion, facts.evidence)))
      case _ => Consequence.stateConflict("SBT completion crosses its original execution, candidate or check intent")
    }
    state.process match {
      case ProcessCompletionState.Completed(completion) => observationC(completion)
      case ProcessCompletionState.Partial(Some(completion)) => observationC(completion)
      case ProcessCompletionState.Absent | ProcessCompletionState.Unfinished => Consequence.success(None)
      case ProcessCompletionState.Partial(None) | ProcessCompletionState.Unconfirmed(_) =>
        Consequence.serviceUnavailable("SBT execution has no confirmed result for " + intent.executionId.value)
      case ProcessCompletionState.Corrupt | ProcessCompletionState.Mismatch | ProcessCompletionState.Unreadable =>
        Consequence.serviceUnavailable("SBT completion is " + state.process.toString.toLowerCase(java.util.Locale.ROOT) +
          " for " + intent.executionId.value)
    }
  }
}
