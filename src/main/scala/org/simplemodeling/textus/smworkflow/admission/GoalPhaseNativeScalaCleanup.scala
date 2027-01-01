package org.simplemodeling.textus.smworkflow.admission

import cats.syntax.all.*
import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, ProcedureActionCall}
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{HistoryEntry, InstanceRecord, InstanceRevision, ProgressionReference}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.cncf.workspace.*
import org.goldenport.configuration.ConfigurationValue
import GoalPhaseNativeRun as F
import RepositorySyncManagedGitObservation as Git
import WorkflowScalaToolProcess as Tool

/** Ordered formatter effects in the candidate inspection that owns the selected sources.
  * @since   Nov. 24, 2026
  *  version Nov. 27, 2026
  * @version Dec. 29, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseNativeScalaCleanup {
  private val _config_path = ".scalafmt.conf"
  private val _lint_path = ".scalafix.conf"
  private val _cleanup_rule = "RedundantSyntax"
  private val _format_provider = Tool.capability
  private val _lint_provider = "sm-workflow-scalafix-preview"
  private val _source_limit = 1048576
  private val _inspection = "ordered-candidate:inspection"
  private val _tool_result = "ordered-candidate:(scala-cleanup:(?:scalafix|scalafix-imports|scalafmt):[0-9]+:apply)-result".r
  private val _preview_result = "ordered-candidate:(scala-cleanup:(?:scalafix|scalafix-imports|scalafmt):[0-9]+:preview)-result".r
  private val _zero_batch_result = "ordered-candidate:(scala-cleanup:(?:scalafix|scalafmt):zero-batch)-result".r
  private val _history_result = "ordered-candidate:source-history-result-([0-9]+)".r
  private val _compile_result = "ordered-candidate:(scala-cleanup:semantic-compile:([1-9][0-9]*):(compile|test)):result".r

  final case class ByteChange(path: String, before: String, after: String) {
    def valid: Boolean = Option(path).exists(value => GoalPhasePurposeRepair.path(value) && value.endsWith(".scala")) &&
      Option(before).exists(_digest) && Option(after).exists(_digest) && before != after
  }
  object ByteChange {
    given Encoder[ByteChange] = deriveEncoder
    given Decoder[ByteChange] = deriveDecoder
  }

  def recordedAfter(original: InstanceRecord, current: InstanceRecord): Boolean =
    current.history.drop(original.history.size).exists(entry => _is_cleanup(entry.causation.value))

  /** Whether the inspection stopped inside its cleanup. A finished cleanup that is followed by the first source-history
    * effect does not count: the source-history owner then knows the stopped effect and its recovery. */
  def stoppedInside(original: InstanceRecord, current: InstanceRecord): Boolean = {
    val causes = _own_inspection(current.history.drop(original.history.size).map(_.causation.value))
    val following = causes.drop(causes.indexWhere(_is_cleanup))
    causes.exists(_is_cleanup) && !(_finished_steps(following).exists(size =>
      following.lift(size).contains("ordered-candidate:source-history-intent-0") && !following.drop(size).exists(_is_cleanup)))
  }

  /** The record after the finished cleanup that directly follows an inspection, or the inspection itself. */
  def finishedAfterC(current: InstanceRecord, inspected: InstanceRecord): Consequence[InstanceRecord] = {
    val following = current.history.drop(inspected.history.size)
    _finished_steps(following.map(_.causation.value)) match {
      case Some(0) => Consequence.success(inspected)
      case Some(size) => GoalPhaseNativeHistory.prefixC(current, following(size - 1).revision)
      case None => F.invalid("Scala cleanup has a step without its result")
    }
  }

  /** The records up to the next inspection. A later inspection has its own cleanup, which says nothing about this one. */
  private def _own_inspection(causes: Vector[String]): Vector[String] = {
    val next = causes.indexOf(_inspection, causes.indexOf(_inspection) + 1)
    if (next < 0) causes else causes.take(next)
  }

  private def _is_cleanup(cause: String): Boolean = cause.startsWith("ordered-candidate:scala-cleanup:")

  /** The number of leading cleanup records, if every intent is directly followed by its own result. */
  private def _finished_steps(causes: Vector[String]): Option[Int] = {
    val steps = causes.takeWhile(_is_cleanup)
    Option.when(steps.grouped(2).forall {
      case Vector(intent, result) => intent.endsWith("intent") && result == intent.stripSuffix("intent") + "result"
      case _ => false
    })(steps.size)
  }

  def configured(core: ActionCall.Core): Boolean = _registered(core, _format_provider) || _registered(core, _lint_provider) ||
    _managed_formatter_c(core, "sm-workflow-repository").toOption.contains(true)

  /** Routing hint only; CNCF still admits each operation independently. */
  private def _managed_formatter_c(core: ActionCall.Core, workspace: String): Consequence[Boolean] =
    core.executionContext.resolvedParameters.get("textus.subsystem.process-execution.plan") match {
      case None => Consequence.success(false)
      case Some(parameter) => parameter.value match {
        case ConfigurationValue.StringValue(text) if text.length <= 4194304 =>
          io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption match {
            case Some(json) if json.hcursor.get[String]("schema").exists(Set(
                "cncf.runtime-process-execution.v10", "cncf.runtime-process-execution.v11")) =>
              json.hcursor.get[Vector[Json]]("scalaToolPrograms").toOption match {
                case Some(rows) if rows.size <= 1024 =>
                  val triples = rows.map(row => for {
                    target <- row.hcursor.get[String]("target").toOption
                    profile <- row.hcursor.get[String]("profile").toOption
                    operation <- row.hcursor.get[String]("operation").toOption
                  } yield (target, profile, operation))
                  if (triples.exists(_.isEmpty)) F.invalid("Malformed Scala tool routing declarations")
                  else {
                    val values = triples.flatten
                    val preview = values.count(_ == ((workspace, "local", "scalafmt-effective-preview")))
                    val apply = values.count(_ == ((workspace, "local", "scalafmt-apply")))
                    if (preview > 1 || apply > 1) F.invalid("Ambiguous managed formatter routing declarations")
                    else if ((preview == 1) != (apply == 1)) F.invalid("Managed formatter requires preview and apply declarations")
                    else Consequence.success(preview == 1)
                  }
                case _ => F.invalid("Malformed Scala tool routing array")
              }
            case Some(_) => Consequence.success(false)
            case None => F.invalid("Malformed process plan routing JSON")
          }
        case _ => F.invalid("Invalid process plan routing value")
      }
    }

  /** Only adjacent, actual managed-write results can extend the rollback proof.
    * Preview bytes, repository observations and historical receipts without
    * byte provenance never supply an attributable extra edit. */
  def rollbackChangesC(session: F.Session, core: ActionCall.Core, original: InstanceRecord,
    candidate: InstanceRecord, step: String, index: String): Consequence[Vector[ByteChange]] = for {
    _ <- if (DeterministicRepair.retainedPrefix(original, candidate) &&
        DeterministicRepair.retainedPrefix(candidate, session.current)) Consequence.unit
      else F.invalid("Scala cleanup rollback crosses native candidate ancestry")
    tools <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    histories <- session.storage.bindMechanicalC(F.advanceOperation, GoalPhaseNativeSourceHistory.codec)
    changes <- candidate.history.drop(original.history.size).foldLeft(Consequence.success(Vector.empty[ByteChange])) {
      (prior, entry) => prior.flatMap { values =>
        entry.causation.value match {
          case _tool_result(prefix) => for {
            pair <- _result_pair_c(tools, session, core, original, entry, prefix + "-intent", prefix + "-result")
            (intent, result) = pair
            digest <- result.outputHash.map(Consequence.success).getOrElse(F.invalid("Scala cleanup write lost its output digest"))
            change = ByteChange(result.path, result.inputHash, digest)
            _ <- if (result.copy(outcome = None, application = None) == intent && intent.outcome.isEmpty &&
                result.outcome.contains("updated") && result.stage == "apply" && result.step == step &&
                result.sourceRevision == original.revision.value.toString && result.index == index && change.valid)
              Consequence.unit else F.invalid("Scala cleanup write does not prove its candidate bytes")
          } yield values :+ change
          case _history_result(ordinal) => for {
            pair <- _result_pair_c(histories, session, core, original, entry,
              "source-history-intent-" + ordinal, "source-history-result-" + ordinal)
            (intent, result) = pair
            _ <- if (result.copy(outcome = None) == intent && intent.outcome.isEmpty &&
                result.step == step && result.sourceRevision == original.revision.value.toString &&
                result.outcome.nonEmpty && result.change.forall(_.valid))
              Consequence.unit else F.invalid("Source history write does not prove its candidate bytes")
          } yield values ++ result.change
          case _ => Consequence.success(values)
        }
      }
    }
  } yield changes

  /** Typed writes grouped by the actual tool invocation in one inspection. A
    * result is only a write observation; the consumer must separately establish
    * successful validation and retention in the accepted candidate. */
  final case class AppliedTool(identity: String, tool: String, step: String,
    sourceRevision: String, index: String, changes: Vector[ByteChange], references: Vector[String])

  def appliedToolsC(session: F.Session, core: ActionCall.Core, original: InstanceRecord,
    candidate: InstanceRecord, step: String): Consequence[Vector[AppliedTool]] = for {
    _ <- if (DeterministicRepair.retainedPrefix(original, candidate) &&
        DeterministicRepair.retainedPrefix(candidate, session.current)) Consequence.unit
      else F.invalid("Scala cleanup metric crosses native candidate ancestry")
    tools <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    writes <- candidate.history.drop(original.history.size).foldLeft(Consequence.success(Vector.empty[(String, String, ByteChange, String)])) {
      (prior, entry) => prior.flatMap { values => entry.causation.value match {
        case _tool_result(prefix) => for {
          pair <- _result_pair_c(tools, session, core, original, entry, prefix + "-intent", prefix + "-result")
          (intent, result) = pair
          _ <- if (result.copy(outcome = None, application = None) == intent && intent.outcome.isEmpty &&
              result.stage == "apply" && prefix.startsWith("scala-cleanup:" + result.tool + ":") && result.step == step &&
              result.sourceRevision == original.revision.value.toString)
            Consequence.unit else F.invalid("Scala cleanup metric write crosses its intent or candidate")
          change = result.outputHash.map(ByteChange(result.path, result.inputHash, _)).filter(_.valid)
          _ <- if (!result.outcome.contains("updated") || change.nonEmpty) Consequence.unit
            else F.invalid("Scala cleanup metric write has no changed-byte proof")
        } yield values ++ (if (result.outcome.contains("updated")) change.toVector.map(c =>
          (result.tool, result.index, c, original.identity.value + ":ordered-candidate:" + original.revision.value + ":" + prefix + "-result"))
          else Vector.empty)
        case _ => Consequence.success(values)
      }}
    }
    _ <- if (writes.map(_._2).distinct.size <= 1) Consequence.unit
      else F.invalid("Scala cleanup metrics cross different pinned indexes")
  } yield writes.map(_._1).distinct.map { tool =>
    val rows = writes.filter(_._1 == tool)
    AppliedTool(original.identity.value + ":scala-cleanup:" + original.revision.value + ":" + tool,
      tool, step, original.revision.value.toString, rows.head._2, rows.map(_._3), rows.map(_._4))
  }

  /** Retain actual preview decisions, including unchanged and unavailable; a
    * preview is not proof of a retained edit or full Phase-wide coverage. */
  final case class PreviewObservation(identity: String, tool: String, outcome: String)

  def previewObservationsC(session: F.Session, core: ActionCall.Core, original: InstanceRecord,
    candidate: InstanceRecord, step: String): Consequence[Vector[PreviewObservation]] = for {
    _ <- if (DeterministicRepair.retainedPrefix(original, candidate) &&
      DeterministicRepair.retainedPrefix(candidate, session.current)) Consequence.unit
      else F.invalid("Scala preview observation crosses native candidate ancestry")
    tools <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
    rows <- candidate.history.drop(original.history.size).foldLeft(Consequence.success(Vector.empty[PreviewObservation])) {
      (prior, entry) => prior.flatMap { values => entry.causation.value match {
        case _preview_result(prefix) => for {
          pair <- _result_pair_c(tools, session, core, original, entry, prefix + "-intent", prefix + "-result")
          (intent, result) = pair
          _ <- if (intent.outcome.isEmpty && result.outcome.nonEmpty && intent.sourceRevision == result.sourceRevision &&
            intent.sourceRevision == original.revision.value.toString && intent.step == step && result.step == step &&
            intent.index == result.index && intent.path == result.path && intent.tool == result.tool &&
            intent.stage == "preview" && result.stage == "preview" &&
            prefix.startsWith("scala-cleanup:" + result.tool + ":")) Consequence.unit
            else F.invalid("Scala preview observation crosses its issued intent")
          tool = if (result.tool == "scalafix-imports") "scalafix" else result.tool
          id = original.identity.value + ":ordered-candidate:" + original.revision.value + ":" + prefix + "-result"
        } yield values :+ PreviewObservation(id, tool, result.outcome.get)
        case _ => Consequence.success(values)
      }}
    }
  } yield rows

  /** One completed selected-file pass. This proves no applied edit only for
    * the named pass, not for other inspections or an entire Phase. */
  final case class ZeroBatchObservation(identity: String, tool: String, step: String,
    sourceRevision: String, index: String, paths: Vector[String])
  private final case class ZeroBatch(sourceRevision: String, step: String, tool: String, index: String,
    paths: Vector[String], completed: Boolean)
  private given Encoder[ZeroBatch] = deriveEncoder
  private given Decoder[ZeroBatch] = deriveDecoder
  private val _zero_batch_codec = new WorkflowResultJsonV1.PayloadCodec[ZeroBatch] {
    val typeIdentity = "GoalPhaseNativeScalaCleanupZeroBatch"
    def encode(value: ZeroBatch): Json = Json.obj("schemaVersion" -> "sm-workflow.scala-cleanup-zero-batch.v1".asJson,
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, ZeroBatch] = for {
      payload <- value.hcursor.get[ZeroBatch]("payload").left.map(_.message)
      _ <- Either.cond(Option(payload.sourceRevision).exists(_.toLongOption.exists(_ > 0)) &&
        Option(payload.step).exists(_text(_, 256)) && Option(payload.tool).exists(Set("scalafix", "scalafmt")) &&
        Option(payload.index).exists(value => GitObjectId.parseC(value).isSuccess) && Option(payload.paths).exists(paths =>
          paths.nonEmpty && paths.size <= 4096 && paths.distinct == paths && paths.forall(path => Option(path).exists(_handwritten))) &&
        encode(payload) == value, (), "Invalid cleanup zero batch")
    } yield payload
  }

  def zeroBatchesC(session: F.Session, core: ActionCall.Core, original: InstanceRecord,
    candidate: InstanceRecord, step: String): Consequence[Vector[ZeroBatchObservation]] = for {
    _ <- if (DeterministicRepair.retainedPrefix(original, candidate) && DeterministicRepair.retainedPrefix(candidate, session.current))
      Consequence.unit else F.invalid("Scala cleanup zero batch crosses native candidate ancestry")
    batches <- session.storage.bindMechanicalC(F.advanceOperation, _zero_batch_codec)
    result <- candidate.history.drop(original.history.size).foldLeft(Consequence.success(Vector.empty[ZeroBatchObservation])) {
      (prior, entry) => prior.flatMap { values => entry.causation.value match {
        case _zero_batch_result(prefix) => for {
          pair <- _result_pair_c(batches, session, core, original, entry, prefix + "-intent", prefix + "-result")
          (intent, done) = pair
          _ <- if (!intent.completed && done.completed && done.copy(completed = false) == intent &&
            done.sourceRevision == original.revision.value.toString && done.step == step &&
            prefix == "scala-cleanup:" + done.tool + ":zero-batch") Consequence.unit
            else F.invalid("Scala cleanup zero batch crosses its intent")
          identity = original.identity.value + ":ordered-candidate:" + original.revision.value + ":" + prefix + "-result"
        } yield values :+ ZeroBatchObservation(identity, done.tool, done.step, done.sourceRevision, done.index, done.paths)
        case _ => Consequence.success(values)
      }}
    }
  } yield result

  private def _result_pair_c[A](adapter: WorkflowManagedMechanicalTransition[A], session: F.Session,
    core: ActionCall.Core, original: InstanceRecord, entry: HistoryEntry, intentKey: String,
    resultKey: String): Consequence[(A, A)] = {
    def _reference_(key: String) = WorkflowMechanicalTransition.Reference(original.identity.value + ":ordered-candidate:" +
      original.revision.value + ":" + key, "1")
    for {
      intent <- adapter.loadRetainedC(_reference_(intentKey))(using core.executionContext).flatMap(
        _.map(Consequence.success).getOrElse(F.invalid("Scala cleanup intent is missing")))
      observed <- adapter.loadRetainedC(_reference_(resultKey))(using core.executionContext).flatMap(
        _.map(Consequence.success).getOrElse(F.invalid("Scala cleanup result is missing")))
      predecessor <- GoalPhaseNativeHistory.prefixC(session.current, intent.receipt.next.revision)
      _ <- if (predecessor == intent.receipt.next && predecessor.causation.value == "ordered-candidate:" + intentKey &&
          observed.receipt.next.revision == entry.revision) Consequence.unit
        else F.invalid("Scala cleanup receipt does not match actual candidate history")
      _ <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, predecessor, observed.receipt.next,
        "ordered-candidate:" + resultKey)
    } yield (intent.receipt.payload.value, observed.receipt.payload.value)
  }

  private final case class FormatterFileEffect(path: String, originalBase64: Option[String], originalSha256: Option[String],
    postSha256: Option[String], appliedDiff: Option[String])
  private object FormatterFileEffect {
    given Encoder[FormatterFileEffect] = deriveEncoder
    given Decoder[FormatterFileEffect] = deriveDecoder
  }

  private final case class FormatterProcess(identity: String, termination: String, elapsedMillis: Long)
  private object FormatterProcess {
    given Encoder[FormatterProcess] = deriveEncoder
    given Decoder[FormatterProcess] = deriveDecoder
  }

  private final case class FormatterApplication(complete: Boolean, disposition: String, engine: Option[String],
    configurationSha256: Option[String], changes: Vector[FormatterFileEffect], unobserved: Vector[FormatterFileEffect],
    processes: Vector[FormatterProcess], diagnostic: Option[String])
  private object FormatterApplication {
    given Encoder[FormatterApplication] = deriveEncoder
    given Decoder[FormatterApplication] = deriveDecoder
  }

  private final case class Receipt(sourceRevision: String, step: String, index: String, path: String,
    tool: String, stage: String, inputHash: String, outputHash: Option[String], outcome: Option[String],
    engine: Option[String], program: Option[String], diagnostic: Option[String],
    effectiveConfiguration: Option[String] = None, sourceHash: Option[String] = None,
    targetScalaVersion: Option[String] = None, application: Option[FormatterApplication] = None)
  private given Encoder[Receipt] = deriveEncoder[Receipt].mapJsonObject { fields =>
    Vector("effectiveConfiguration", "sourceHash", "targetScalaVersion", "application").foldLeft(fields) { (current, key) =>
      if (current(key).contains(Json.Null)) current.remove(key) else current
    }
  }
  private given Decoder[Receipt] = deriveDecoder

  private val _codec = new WorkflowResultJsonV1.PayloadCodec[Receipt] {
    val typeIdentity = "GoalPhaseNativeScalaCleanupReceipt"
    def encode(value: Receipt): Json = Json.obj(
      "schemaVersion" -> "sm-workflow.goal-phase-native-scala-cleanup.v1".asJson, "payload" -> value.asJson)
    def decode(value: Json): Either[String, Receipt] = for {
      receipt <- value.hcursor.get[Receipt]("payload").left.map(_.message)
      _ <- Either.cond(encode(receipt) == value && _valid(receipt), (), "Invalid native Scala cleanup receipt")
    } yield receipt
  }

  private def _valid(receipt: Receipt): Boolean =
    receipt.sourceRevision.toLongOption.exists(_ > 0) && _text(receipt.step, 256) &&
      GitObjectId.parseC(receipt.index).isSuccess && _handwritten(receipt.path) &&
      Set("scalafmt", "scalafix", "scalafix-imports")(receipt.tool) &&
      Set("preview", "recheck", "apply", "restore")(receipt.stage) &&
      _digest(receipt.inputHash) && receipt.outputHash.forall(_digest) &&
      receipt.engine.forall(_text(_, 128)) && receipt.program.forall(_text(_, 256)) &&
      receipt.diagnostic.forall(_.length <= 4096) &&
      receipt.effectiveConfiguration.forall(_.getBytes(UTF_8).length <= 65536) &&
      receipt.sourceHash.forall(_digest) && receipt.targetScalaVersion.forall(_text(_, 128)) &&
      receipt.application.forall(_ => receipt.tool == "scalafmt" && receipt.stage == "apply" && receipt.outcome.nonEmpty) &&
      receipt.outcome.forall(Set("applied", "unchanged", "excluded", "unavailable", "metadata-required",
        "failed", "uncertain", "updated", "conflict", "restored"))

  private def _text(value: String, limit: Int): Boolean =
    value.nonEmpty && value.length <= limit && !value.exists(_.isControl)

  private def _digest(value: String): Boolean = value.matches("[0-9a-f]{64}")

  private[admission] def hashBytes(value: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(value).map(byte => f"${byte & 0xff}%02x").mkString

  def hashText(value: String): String = hashBytes(value.getBytes(UTF_8))

  private def _handwritten(path: String): Boolean =
    GoalPhasePurposeRepair.path(path) && path.endsWith(".scala") &&
      (path.startsWith("src/main/scala/") || path.startsWith("src/test/scala/") ||
        path.contains("/src/main/scala/") || path.contains("/src/test/scala/")) &&
      !path.split('/').exists(Set("generated", "src_managed", "target"))

  private[admission] def boundedFormatterPath(path: String): Boolean = path != null && _handwritten(path)
  private[admission] def boundedFormatterConfiguredC(core: ActionCall.Core, root: java.nio.file.Path,
    workspace: String): Consequence[Boolean] = for {
    managed <- _managed_formatter_c(core, workspace)
    enabled <- if (managed) Consequence.success(false)
      else WorkflowScalaLintAction.formatterEnabledC(core, root, workspace)
    _ <- if (enabled) _not_working("scalafmt", "scalafmt-effective-preview and scalafmt-apply are not registered for this workspace")
      else Consequence.unit
  } yield managed

  private val _probe_path = "src/main/scala/ToolProbe.scala"
  private val _probe_source = "object ToolProbe {}\n"

  private def _not_working[A](tool: String, reason: String): Consequence[A] =
    Consequence.configurationInvalid(tool + " is switched on but does not work: " + reason.take(1024) +
      ". Repair it and advance again, or set validation." + tool + ".enabled to false in project.yaml.")

  private def _reason[A](value: Consequence[A]): String = value match {
    case Consequence.Failure(conclusion) => conclusion.show
    case Consequence.Success(_) => "no reason was reported"
  }

  private def _probed_c(tool: String, preview: Consequence[Tool.Preview]): Consequence[Unit] = preview match {
    case Consequence.Success(value) if Set(Tool.PreviewStatus.Applied, Tool.PreviewStatus.Unchanged)(value.status) => Consequence.unit
    case Consequence.Success(value) => _not_working(tool, value.diagnostic.filter(_.trim.nonEmpty).getOrElse(value.status.toString))
    case failure => _not_working(tool, _reason(failure))
  }

  /** Runs each selected tool on a fixed correct source before any work of this
    * candidate is recorded. A failure is therefore about the tool, never about a
    * source with a syntax error. A project without `project.yaml` selects no tool. */
  def readyC(core: ActionCall.Core, root: java.nio.file.Path, candidate: String, paths: Vector[String]): Consequence[Unit] = {
    val workspace = "sm-workflow-repository"
    paths.find(_handwritten).fold(Consequence.unit) { path => for {
      declared <- WorkflowScalaLintAction.projectDeclaredC(core, root, workspace)
      _ <- if (declared) _scalafix_ready_c(core, root, workspace) else Consequence.unit
      _ <- if (declared) _scalafmt_ready_c(core, root, workspace, candidate, path) else Consequence.unit
    } yield () }
  }

  private def _scalafix_ready_c(core: ActionCall.Core, root: java.nio.file.Path, workspace: String): Consequence[Unit] =
    WorkflowScalaLintAction.rewriteEligibilityC(core, root, workspace, _cleanup_rule) match {
      case Left("scala-dialect-unset") => _not_working("scalafix", "project.yaml has no build.scalaVersion")
      // Any other refusal means that the project selected no such cleanup, or is reported by the cleanup itself.
      case Left(_) => Consequence.unit
      case Right(config) => _probed_c("scalafix", Tool.scalafixC(core,
        Tool.Input(_probe_path, _probe_source, Map(_lint_path -> config.configuration)), "RedundantSyntax.configured", config.scalaVersion))
    }

  private def _scalafmt_ready_c(core: ActionCall.Core, root: java.nio.file.Path, workspace: String,
    candidate: String, path: String): Consequence[Unit] = for {
    enabled <- WorkflowScalaLintAction.formatterEnabledC(core, root, workspace)
    managed <- if (enabled) _managed_formatter_c(core, workspace) else Consequence.success(false)
    _ <- if (!enabled) Consequence.unit
      else if (managed) boundedFormatterTargetC(core, root, workspace, candidate, path) match {
        case Consequence.Success(_) => Consequence.unit
        case failure => _not_working("scalafmt", _reason(failure))
      }
      else WorkflowScalaLintAction.explicitFormatterConfigurationC(core, root, workspace).flatMap {
        case None => _not_working("scalafmt", "the project has no runner.dialect in .scalafmt.conf, and no build target discovery is registered")
        case Some(config) => _probed_c("scalafmt", Tool.previewC(core,
          Tool.Input(_probe_path, _probe_source, Map(_config_path -> config))))
      }
  } yield ()

  /** Read-only target preparation for owners with their own checkpoint protocol.
    * The returned target is bound to the admitted workspace and source bytes;
    * the caller must retain its own intent before the typed apply effect. */
  private[admission] def boundedFormatterTargetC(core: ActionCall.Core, root: java.nio.file.Path,
    workspace: String, candidate: String, path: String): Consequence[Option[ScalafmtEffectivePreviewTarget]] = for {
    managed <- _managed_formatter_c(core, workspace)
    target <- if (!managed) Consequence.success(None) else for {
      enabled <- WorkflowScalaLintAction.formatterEnabledC(core, root, workspace)
      selected <- if (!enabled) Consequence.success(None) else for {
        id <- WorkspaceId.parseC(workspace)
        selected <- _formatter_target_c(core, id, candidate, path)
        config <- WorkflowScalaLintAction.formatterConfigurationC(core, root, workspace,
          selected.evidence.scalaVersion, verifyVersionByEngine = true)
        files = Vector(selected.source.path)
        resolved <- ScalafmtResolvedConfiguration.createC(selected.target.workspace, files, config.getBytes(UTF_8).toVector)
      } yield Some(ScalafmtEffectivePreviewTarget(selected.target.workspace, "local", files, resolved))
    } yield selected
  } yield target

  /** The caller passes only paths owned by its current Step and actually selected
    * for staging. Same-workspace File reads and conditional writes own the source. */
  def formatC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
    source: InstanceRecord, current: InstanceRecord, step: String, paths: Vector[String],
    inspect: () => Consequence[Unit], history: Option[GoalPhaseNativeSourceHistory.Prepared]): Consequence[InstanceRecord] =
    _managed_formatter_c(core, "sm-workflow-repository").flatMap { managed =>
      _run_c(session, declaration, core, source, current, step, paths, inspect, _format_provider, "scalafmt", (workspace, path) => {
        val root = declaration.target.root
        val candidate = source.identity.value + ":ordered-candidate:" + source.revision.value
        def explicitC = WorkflowScalaLintAction.explicitFormatterConfigurationC(core, root, workspace.value)
        def effectiveC(version: String) =
          WorkflowScalaLintAction.formatterConfigurationC(core, root, workspace.value, version, verifyVersionByEngine = managed)
        val preservesHistory = (path: String, original: String, replacement: String) =>
          GoalPhaseNativeSourceHistory.formattedC(history, path, original, replacement)
        WorkflowScalaLintAction.formatterEnabledC(core, root, workspace.value).flatMap {
          case false => Consequence.success(None)
          case true if !managed => explicitC.flatMap {
            case Some(config) => Consequence.success(Some(Selection("scalafmt", _config_path, config,
              input => Tool.previewC(core, input), () => explicitC.map(_.contains(config)), preservesHistory)))
            case None => Consequence.success(Some(Selection("scalafmt", _config_path, "",
              input => Consequence.success(Tool.Preview(Tool.PreviewStatus.Unavailable, input.path,
                hashText(input.source), "unreported", None, None,
                Some("formatter requires an explicit project runner.dialect when managed target discovery is unavailable"))),
              () => explicitC.map(_.isEmpty), preservesHistory, configurationAvailable = false)))
          }
          case true => for {
            selected <- _formatter_target_c(core, workspace, candidate, path)
            config <- effectiveC(selected.evidence.scalaVersion)
            files = Vector(selected.source.path)
            resolved <- ScalafmtResolvedConfiguration.createC(selected.target.workspace, files, config.getBytes(UTF_8).toVector)
            target = ScalafmtEffectivePreviewTarget(selected.target.workspace, "local", files, resolved)
          } yield Some(Selection("scalafmt", _config_path, config, input => _managed_preview_c(core, target, input),
            () => effectiveC(selected.evidence.scalaVersion).map(_ == config), preservesHistory,
            Some(selected.source.sha256), Some(selected.evidence.scalaVersion), effectiveTarget = Some(target)))
        }
      }, managed)
    }

  private def _formatter_target_c(core: ActionCall.Core, workspace: WorkspaceId, candidate: String,
    path: String): Consequence[ScalaToolBspTargetSelection] = for {
    relative <- WorkspaceRelativePath.parseC(path)
    attempt <- new FormatterDiscovery(core).runC(workspace, candidate, relative)
    target <- attempt match {
      case ScalaToolExecutionAttempt.Observed(result) if result.protocolFailure.isEmpty &&
          result.processReceipts.nonEmpty && result.processReceipts.forall(_.termination == ProcessExecutionTermination.Exited(0)) =>
        result.targetDiscovery match {
          case Some(observation) if observation.disposition == ScalaToolBspDiscoveryDisposition.Unique &&
              observation.target.workspace.target.workspaceId == workspace &&
              observation.target.workspace.target.candidate == candidate && observation.source.path == relative =>
            observation.selection.map(Consequence.success).getOrElse(F.invalid("Unique formatter target has no selection"))
          case Some(observation) => F.invalid("Formatter build target discovery: " + observation.reason.take(1000))
          case None => F.invalid("Formatter build target discovery returned no observation")
        }
      case ScalaToolExecutionAttempt.Observed(result) =>
        val reason = result.protocolFailure.map(_.show).orElse(result.targetDiscovery.map(_.reason)).getOrElse("no terminal receipt")
        val terminations = result.processReceipts.map(_.termination.toString).mkString(", ")
        F.invalid("Formatter build target discovery did not finish successfully (" + terminations + "): " + reason.take(1000))
      case ScalaToolExecutionAttempt.DiscoveryNotStarted(observation, _) =>
        F.invalid("Formatter build target discovery did not start: " + observation.reason.take(1000))
      case ScalaToolExecutionAttempt.AdmissionRejected(_, _, reason) =>
        F.invalid("Formatter build target discovery admission rejected: " + reason.show.take(1000))
      case ScalaToolExecutionAttempt.Uncertain(_, _, reason) =>
        F.invalid("Formatter build target discovery termination uncertain: " + reason.show.take(1000))
      case _ => F.invalid("Formatter build target discovery returned an unrelated attempt")
    }
  } yield target

  private final class FormatterDiscovery(val core: ActionCall.Core) extends ProcedureActionCall {
    def runC(workspace: WorkspaceId, candidate: String, path: WorkspaceRelativePath): Consequence[ScalaToolExecutionAttempt] =
      executeProgram(for {
        binding <- scala_tool_bind(ScalaToolWorkspaceTarget(workspace, candidate))
        result <- scala_bsp_target_discovery_attempt(ScalaToolBspDiscoveryTarget(binding, "local", path))
      } yield result)
    def execute(): Consequence[org.goldenport.protocol.operation.OperationResponse] =
      Consequence.stateConflict("Formatter discovery is not a public Operation")
  }

  private final class EffectiveFormatterPreview(val core: ActionCall.Core) extends ProcedureActionCall {
    def runC(target: ScalafmtEffectivePreviewTarget): Consequence[ScalaToolExecutionAttempt] =
      executeProgram(scalafmt_preview_attempt(target))
    def execute(): Consequence[org.goldenport.protocol.operation.OperationResponse] =
      Consequence.stateConflict("Effective formatter preview is not a public Operation")
  }

  private def _managed_preview_c(core: ActionCall.Core, target: ScalafmtEffectivePreviewTarget,
    input: Tool.Input): Consequence[Tool.Preview] = {
    val base = Tool.Preview(Tool.PreviewStatus.FormalFailure, input.path, hashText(input.source),
      "unreported", None, None, None)
    if (target.files.size != 1 || target.files.head.value != input.path ||
        !target.configuration.sources.exists(source => source.path.value == input.path && source.sha256 == hashText(input.source)))
      F.invalid("Managed formatter input crosses its bound source")
    else new EffectiveFormatterPreview(core).runC(target).map {
      case ScalaToolExecutionAttempt.Observed(result) =>
        val observation = result.observation
        val observed = base.copy(engineVersion = observation.engineVersion.getOrElse("unreported"),
          programIdentity = Some(result.processResult.safeProgramIdentity), diagnostic = Some(observation.reason.take(4096)),
          termination = Some(result.processResult.termination.toString))
        val valid = result.protocolFailure.isEmpty && observation.configurationSha256.contains(target.configuration.sha256) &&
          observation.files.size == 1 && observation.files.head.path.value == input.path &&
          observation.files.head.sourceSha256 == hashText(input.source)
        if (result.processReceipts.exists(_.termination == ProcessExecutionTermination.TerminationUnconfirmed))
          observed.copy(status = Tool.PreviewStatus.Uncertain)
        else if (observation.disposition == ScalaToolDisposition.Unavailable)
          observed.copy(status = Tool.PreviewStatus.Unavailable)
        else if (!valid) observed
        else observation.files.head.disposition match {
          case "changed" if observation.disposition == ScalaToolDisposition.Proposed &&
              observation.files.head.proposedText.nonEmpty =>
            observed.copy(status = Tool.PreviewStatus.Applied, replacement = observation.files.head.proposedText)
          case "unchanged" if observation.disposition == ScalaToolDisposition.Empty =>
            observed.copy(status = Tool.PreviewStatus.Unchanged)
          case "excluded" if observation.disposition == ScalaToolDisposition.Empty =>
            observed.copy(status = Tool.PreviewStatus.Unavailable, diagnostic = Some("formatter-excluded"))
          case _ => observed
        }
      case ScalaToolExecutionAttempt.AdmissionRejected(_, _, reason) =>
        base.copy(status = Tool.PreviewStatus.Unavailable, diagnostic = Some(reason.show.take(4096)))
      case ScalaToolExecutionAttempt.Uncertain(_, _, reason) =>
        base.copy(status = Tool.PreviewStatus.Uncertain, diagnostic = Some(reason.show.take(4096)))
      case _ => base.copy(status = Tool.PreviewStatus.Uncertain, diagnostic = Some("Unexpected formatter attempt"))
    }
  }

  def cleanupC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
    source: InstanceRecord, current: InstanceRecord, step: String, paths: Vector[String],
    inspect: () => Consequence[Unit]): Consequence[InstanceRecord] =
    _run_c(session, declaration, core, source, current, step, paths, inspect, _lint_provider, "scalafix", (workspace, _) => {
      def _configuration_() = WorkflowScalaLintAction.rewriteC(core, declaration.target.root, workspace.value, _cleanup_rule)
      _configuration_().map(_.map(config => Selection("scalafix", _lint_path, config.configuration,
        input => Tool.scalafixC(core, input,
          if (config.syntaxRewrites == Set("finalObject")) "RedundantSyntax.finalObject" else "RedundantSyntax.configured",
          config.scalaVersion),
        () => _configuration_().map(_.exists(value =>
          value.scalaVersion == config.scalaVersion && value.configuration == config.configuration)),
        (_, original, replacement) => Consequence.success(_redundant_syntax(original, replacement, config.syntaxRewrites)))))
    })

  /** A semantic rule reads a single compiler snapshot for its entire selection.
    * The candidate is observed again before applying any proposal from it. */
  def organizeImportsC(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
    source: InstanceRecord, current: InstanceRecord, plan: GoalPhaseOrderedProgression.Plan, step: String,
    paths: Vector[String], inspect: () => Consequence[Git.Observed]): Consequence[InstanceRecord] = {
    val selected = paths.filter(_handwritten).distinct
    if (selected.isEmpty || !_registered(core, _lint_provider)) Consequence.success(current)
    else for {
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      configuration <- WorkflowScalaLintAction.rewriteC(core, declaration.target.root, workspace.value, "OrganizeImports")
      result <- configuration.filter(_.semanticdbRoots.nonEmpty).fold(Consequence.success(current)) { config => for {
        checks <- GoalPhaseNativeValidation.selectedChecksC(declaration, plan, Some(step))
        edits <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
        builds <- session.storage.bindMechanicalC(F.advanceOperation, _compile_codec)
        index <- Git.indexTreeC(core)
        compiler = new SemanticInspection(session, declaration, core, source, step,
          FileTarget(workspace), index, config, inspect, edits, builds)
        prepared <- compiler.prepareC(current, selected, checks)
        applied <- compiler.applyC(prepared)
      } yield applied }
    } yield result
  }

  private val _named_import = raw"import (?:_root_\.)?(?:[a-z][A-Za-z0-9_]*\.)+([A-Z][A-Za-z0-9_]*)(?:[ \t]*)".r
  private final case class ImportRegion(prefix: Vector[String], names: Vector[String], suffix: Vector[String])

  private def _import_region(source: String): Option[ImportRegion] = {
    val lines = source.split("\\n", -1).toVector
    val first = lines.indexWhere(_.startsWith("import "))
    val last = lines.lastIndexWhere(_.startsWith("import "))
    if (first < 0 || source.contains('\r')) None
    else {
      val region = lines.slice(first, last + 1).filterNot(_.isBlank)
      val names = region.collect { case _named_import(name) => name }
      Option.when(names.size >= 2 && names.size == region.size && names.distinct == names &&
        lines.indices.filter(index => index >= first && index <= last && !lines(index).isBlank)
          .forall(DeterministicRepair.codeAtLine(lines, _)))(
        ImportRegion(lines.take(first), region.map(_.stripTrailing()).sorted, lines.drop(last + 1)))
    }
  }

  private val _plain_interpolated_val = "( *(?:private )?val [A-Za-z_][A-Za-z0-9_]*(?:: String)? = )s(\"[A-Za-z0-9 .,!?_-]*\")".r

  private def _redundant_syntax(original: String, replacement: String, enabled: Set[String]): Boolean = {
    val before = original.split("\\n", -1).toVector
    val after = replacement.split("\\n", -1).toVector
    before.size == after.size && !original.contains('\r') && original != replacement &&
      before.zip(after).zipWithIndex.forall { case ((previous, next), ordinal) =>
        if (previous == next) true
        else if (!DeterministicRepair.codeAtLine(before, ordinal)) false
        else {
          val offset = previous.takeWhile(_ == ' ').length
          val finalobject = enabled("finalObject") && previous.matches(" *final object [A-Za-z_][A-Za-z0-9_]* \\{\\}?") &&
            next == previous.patch(offset, "", 6)
          val plainstring = enabled("stringInterpolator") && (previous match {
            case _plain_interpolated_val(prefix, literal) => next == prefix + literal
            case _ => false
          })
          finalobject || plainstring
        }
      }
  }

  private final case class Selection(tool: String, configPath: String, configuration: String,
    preview: Tool.Input => Consequence[Tool.Preview], sameConfiguration: () => Consequence[Boolean],
    admits: (String, String, String) => Consequence[Boolean], sourceHash: Option[String] = None,
    targetScalaVersion: Option[String] = None,
    effectiveTarget: Option[ScalafmtEffectivePreviewTarget] = None, configurationAvailable: Boolean = true)

  private final case class CompileRecord(sourceRevision: String, step: String, scope: String,
    check: String, fingerprint: String, outcome: Option[String], program: Option[String],
    metadata: Map[String, String], materialStatus: Option[String], diagnostic: Option[String])
  private given Encoder[CompileRecord] = deriveEncoder
  private given Decoder[CompileRecord] = deriveDecoder
  private val _compile_codec = new WorkflowResultJsonV1.PayloadCodec[CompileRecord] {
    val typeIdentity = "GoalPhaseSemanticCleanupCompile"
    def encode(value: CompileRecord): Json = Json.obj(
      "schemaVersion" -> "sm-workflow.goal-phase-semantic-cleanup-compile.v1".asJson, "payload" -> value.asJson)
    def decode(value: Json): Either[String, CompileRecord] = for {
      record <- value.hcursor.get[CompileRecord]("payload").left.map(_.message)
      _ <- Either.cond(encode(record) == value && record.sourceRevision.toLongOption.exists(_ > 0) &&
        _text(record.step, 256) && _text(record.check, 256) && Set("compile", "test")(record.scope) &&
        _digest(record.fingerprint) && record.outcome.forall(Set("built", "failed", "unavailable", "uncertain")) &&
        record.program.forall(_text(_, 256)) && record.diagnostic.forall(_.length <= 4096) &&
        record.metadata.forall((path, digest) => _handwritten(path) && _digest(digest)) &&
        record.materialStatus.forall(Set("matched", "changed", "unavailable")) &&
        (record.outcome.contains("built") == record.materialStatus.nonEmpty) &&
        (record.materialStatus.contains("matched") || record.metadata.isEmpty),
        (), "Invalid Scala cleanup compiler receipt")
    } yield record
  }

  private final case class SemanticFile(path: WorkspaceFilePath, text: String, ordinal: Int)
  private final case class SemanticEdit(file: SemanticFile, preview: Tool.Preview,
    replacement: String, formatter: Formatter)
  private final case class SemanticBatch(record: InstanceRecord, edits: Vector[SemanticEdit], fingerprint: String)

  private final class SemanticInspection(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
    source: InstanceRecord, step: String, target: FileTarget, index: String, config: WorkflowScalaLintAction.Rewrite,
    inspect: () => Consequence[Git.Observed], edits: WorkflowManagedMechanicalTransition[Receipt],
    builds: WorkflowManagedMechanicalTransition[CompileRecord]) {

    def prepareC(current: InstanceRecord, paths: Vector[String], checks: Vector[GoalPhaseNativeValidation.Check]):
      Consequence[SemanticBatch] = for {
      fingerprint <- _fingerprint_c
      files <- paths.zipWithIndex.foldLeft(Consequence.success(Vector.empty[SemanticFile])) { case (previous, (path, ordinal)) => for {
        accumulated <- previous
        file <- WorkspaceFilePath.parseC(path)
        read <- WorkflowFileExecution.readTextC(core, target, file, FileReadPolicy(ResourceReadLimits(_source_limit)))
      } yield accumulated ++ read.text.filter(_import_region(_).nonEmpty).map(SemanticFile(file, _, ordinal)) }
      batch <- if (files.isEmpty) Consequence.success(SemanticBatch(current, Vector.empty, "")) else for {
        latest <- _fingerprint_c
        _ <- if (latest == fingerprint) Consequence.unit else F.invalid("The candidate changed while selecting semantic cleanup sources")
        prepared <- Vector("compile", "test").foldLeft(Consequence.success(SemanticBatch(current, Vector.empty, fingerprint))) {
          (prior, scope) => prior.flatMap { batch =>
            val selected = files.filter(file => file.path.value.startsWith("src/test/") == (scope == "test"))
            val kind = if (scope == "test") WorkflowSbtValidation.Kind.TestCompile else WorkflowSbtValidation.Kind.Compile
            val direct = checks.filter(check => check.kind == kind && check.operation.isEmpty && check.dependency.isEmpty &&
              !check.carLint && check.metadata.isEmpty)
            (config.semanticdbRoots.get(scope), direct) match {
              case (Some(root), Vector(check)) if selected.nonEmpty => _scope_c(batch, scope, root, check, selected)
              case _ => Consequence.success(batch)
            }
          }
        }
      } yield prepared
    } yield batch

    def applyC(batch: SemanticBatch): Consequence[InstanceRecord] =
      if (batch.edits.isEmpty) Consequence.success(batch.record)
      else for {
        latest <- _fingerprint_c
        _ <- if (latest == batch.fingerprint) Consequence.unit
          else F.invalid("The compiler candidate changed before applying the semantic cleanup proposals")
        applied <- batch.edits.foldLeft(Consequence.success(batch.record)) { (previous, edit) =>
          previous.flatMap(record => edit.formatter.applyProposalC(record, edit.file.ordinal, edit.file.path,
            edit.file.text, edit.replacement, edit.preview))
        }
      } yield applied

    private def _scope_c(batch: SemanticBatch, scope: String, root: String, check: GoalPhaseNativeValidation.Check,
      files: Vector[SemanticFile]): Consequence[SemanticBatch] = for {
      fingerprint <- _fingerprint_c
      _ <- if (fingerprint == batch.fingerprint) Consequence.unit
        else F.invalid("The semantic cleanup compiler inputs changed")
      keyinput = Vector(fingerprint.asJson, root.asJson, check.identity.asJson, check.ordinal.asJson,
        check.hostIdentity.asJson, config.scalaVersion.asJson, config.configuration.asJson) ++
        check.managedWorkspace.toVector.map(_.asJson)
      key = hashText(Json.fromValues(keyinput).noSpaces)
      proof <- _reuse_c(scope, check.identity, key, files)
      available = proof.flatMap { expected =>
        _metadata_c(root, files) match {
          case Consequence.Success(bytes) if _digests(bytes) == expected => Some(bytes)
          case _ => None
        }
      }
      material <- available.fold(_refresh_c(batch.record, fingerprint, key, scope, root, check, files))(
        bytes => Consequence.success(batch.record -> bytes))
      prepared <- files.foldLeft(Consequence.success(batch.copy(record = material._1))) { (prior, file) => prior.flatMap { active =>
        material._2.get(file.path.value).fold(Consequence.success(active)) { bytes =>
          val metadatahash = hashBytes(bytes.toArray)
          val settings = Selection("scalafix-imports", _lint_path, config.configuration,
            input => Tool.semanticScalafixC(core, input, config.scalaVersion, bytes).flatMap { preview =>
              if (preview.metadataHash.contains(metadatahash)) Consequence.success(preview)
              else F.invalid("Semantic cleanup preview crossed its compiler metadata")
            },
            () => WorkflowScalaLintAction.rewriteC(core, declaration.target.root, target.workspaceId.value, "OrganizeImports")
              .map(_.contains(config)),
            (_, original, replacement) => Consequence.success(_import_region(original) == _import_region(replacement)))
          val formatter = new Formatter(declaration, core, source, step, target, index, settings, () => inspect().map(_ => ()), edits)
          val input = Tool.Input(file.path.value, file.text, Map(_lint_path -> config.configuration))
          formatter.previewC(active.record, file.ordinal, "preview", input).map { (record, preview) =>
            val admissible = preview.replacement.filter(text => _import_region(text) == _import_region(file.text))
            active.copy(record = record, edits = active.edits ++ admissible.map(SemanticEdit(file, preview, _, formatter)))
          }
        }
      }}
    } yield prepared

    private def _metadata_c(root: String, files: Vector[SemanticFile]): Consequence[Map[String, Vector[Byte]]] =
      files.foldLeft(Consequence.success(Map.empty[String, Vector[Byte]])) { (prior, file) => for {
        entries <- prior
        relative <- WorkspaceFilePath.parseC(root + "/META-INF/semanticdb/" + file.path.value + ".semanticdb")
        artifact <- WorkflowFileExecution.readBytesC(core, target, relative, FileRepresentation.Identity,
          FileReadPolicy(ResourceReadLimits(_source_limit)))
      } yield entries ++ artifact.bytes.filter(_.nonEmpty).map(file.path.value -> _) }

    private def _digests(metadata: Map[String, Vector[Byte]]): Map[String, String] =
      metadata.map((path, bytes) => path -> hashBytes(bytes.toArray))

    private def _reuse_c(scope: String, check: String, fingerprint: String,
      files: Vector[SemanticFile]): Consequence[Option[Map[String, String]]] =
      source.history.reverseIterator.foldLeft(Consequence.success(Option.empty[Map[String, String]])) { (previous, entry) =>
        previous.flatMap { matched => (matched, entry.causation.value) match {
          case (None, _compile_result(prefix, revision, entryScope)) if entryScope == scope => for {
            number <- revision.toLongOption.map(Consequence.success).getOrElse(F.invalid("Invalid semantic compiler source revision"))
            original <- GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(number))
            pair <- _result_pair_c(builds, session, core, original, entry, prefix + ":intent", prefix + ":result")
            (initial, actual) = pair
            _ <- if (actual.copy(outcome = None, program = None, metadata = Map.empty, materialStatus = None,
                diagnostic = None) == initial &&
                initial.sourceRevision == revision && initial.outcome.isEmpty) Consequence.unit
              else F.invalid("Semantic compiler result differs from its admitted intent")
          } yield Option.when(actual.outcome.contains("built") && actual.materialStatus.contains("matched") &&
            actual.check == check && actual.step == step && actual.scope == scope && actual.fingerprint == fingerprint &&
            files.forall(file => actual.metadata.contains(file.path.value)))(
              actual.metadata.filter((path, _) => files.exists(_.path.value == path)))
          case _ => Consequence.success(matched)
        }}
      }

    private def _refresh_c(current: InstanceRecord, fingerprint: String, key: String, scope: String, root: String,
      check: GoalPhaseNativeValidation.Check, files: Vector[SemanticFile]): Consequence[(InstanceRecord, Map[String, Vector[Byte]])] = for {
      initial <- Consequence.success(CompileRecord(source.revision.value.toString, step, scope, check.identity,
        key, None, None, Map.empty, None, None))
      before <- _save_build_c(current, initial, "intent")
      attempt <- WorkflowManagedProcessExecution.repositoryValidationAttemptC(core, check.ordinal, check.kind,
        check.managedWorkspace.orElse(check.hostIdentity), expectedWorkspaceRoot = Some(declaration.target.root))
      terminal = attempt match {
        case SbtExecutionAttempt.Observed(result) =>
          val outcome = result.processResult.termination match {
            case ProcessExecutionTermination.TerminationUnconfirmed => "uncertain"
            case _ if result.outcome == SbtExecutionOutcome.Succeeded => "built"
            case _ => "failed"
          }
          initial.copy(outcome = Some(outcome), program = Some(result.processResult.safeProgramIdentity))
        case SbtExecutionAttempt.AdmissionRejected(_, _, reason) =>
          initial.copy(outcome = Some("unavailable"), diagnostic = Some(reason.show.take(4096)))
        case SbtExecutionAttempt.Uncertain(_, _, reason) =>
          initial.copy(outcome = Some("uncertain"), diagnostic = Some(reason.show.take(4096)))
      }
      captured = if (!terminal.outcome.contains("built")) {
        terminal -> Map.empty[String, Vector[Byte]]
      } else (for {
        latest <- _fingerprint_c
        material <- if (latest == fingerprint) _metadata_c(root, files)
          else Consequence.success(Map.empty[String, Vector[Byte]])
      } yield (latest == fingerprint) -> material) match {
        case Consequence.Success((true, material)) =>
          terminal.copy(materialStatus = Some("matched"), metadata = _digests(material)) -> material
        case Consequence.Success((false, _)) =>
          terminal.copy(materialStatus = Some("changed")) -> Map.empty[String, Vector[Byte]]
        case Consequence.Failure(reason) =>
          terminal.copy(materialStatus = Some("unavailable"), diagnostic = Some(reason.show.take(4096))) ->
            Map.empty[String, Vector[Byte]]
      }
      (record, material) = captured
      saved <- _save_build_c(before, record, "result")
      _ <- if (record.materialStatus.contains("changed")) F.invalid("The semantic compiler input changed during the selected Compile")
        else if (terminal.outcome.contains("uncertain")) F.invalid("Semantic compiler termination is unresolved; do not replay")
        else Consequence.unit
    } yield saved -> material

    private def _save_build_c(current: InstanceRecord, record: CompileRecord, label: String): Consequence[InstanceRecord] = {
      val key = "scala-cleanup:semantic-compile:" + source.revision.value + ":" + record.scope + ":" + label
      _save_effect_c(builds, declaration, core, source, current, _compile_codec.typeIdentity, key, record)
    }

    private def _fingerprint_c: Consequence[String] = for {
      observed <- inspect()
      selectedIndex <- Git.indexTreeC(core)
      _ <- if (selectedIndex == index) Consequence.unit else F.invalid("Semantic cleanup inspection index changed")
      files <- observed.dirty.sortBy(_.path).foldLeft(Consequence.success(Vector.empty[Json])) { (prior, selected) => for {
        accumulated <- prior
        path <- WorkspaceFilePath.parseC(selected.path)
        input <- WorkflowFileExecution.readBytesC(core, target, path, FileRepresentation.Identity,
          FileReadPolicy(ResourceReadLimits(_source_limit)))
        _ <- if (input.bytes.nonEmpty || selected.worktree == 'D' || selected.index == 'D') Consequence.unit
          else F.invalid("A selected semantic compiler input is missing")
      } yield accumulated :+ Json.arr(selected.path.asJson, selected.index.toString.asJson, selected.worktree.toString.asJson,
        selected.renamedFrom.asJson, input.bytes.map(bytes => hashBytes(bytes.toArray)).asJson) }
    } yield hashText(Json.arr(declaration.target.root.toString.asJson, observed.branch.asJson, observed.head.asJson,
      selectedIndex.asJson, files.asJson).noSpaces)
  }

  private def _run_c(session: F.Session, declaration: F.Declaration, core: ActionCall.Core,
    source: InstanceRecord, current: InstanceRecord, step: String, paths: Vector[String],
    inspect: () => Consequence[Unit], capability: String, tool: String,
    select: (WorkspaceId, String) => Consequence[Option[Selection]], managed: Boolean = false): Consequence[InstanceRecord] = {
    val pathsselected = paths.filter(_handwritten).distinct
    if (pathsselected.isEmpty || (!managed && !_registered(core, capability))) Consequence.success(current)
    else for {
      _ <- inspect()
      workspace <- WorkspaceId.parseC("sm-workflow-repository")
      formatted <- {
        for {
        adapter <- session.storage.bindMechanicalC(F.advanceOperation, _codec)
        index <- RepositorySyncManagedGitObservation.indexTreeC(core)
        evaluated <- pathsselected.zipWithIndex.foldLeft(Consequence.success(current -> true)) { case (previous, (path, ordinal)) =>
          previous.flatMap { case (prior, unchanged) => for {
            _ <- inspect()
            selected <- select(workspace, path)
            result <- selected.fold(Consequence.success(prior -> false)) { selection =>
              new Formatter(declaration, core, source, step, FileTarget(workspace), index, selection, inspect, adapter)
                .formatC(prior, path, ordinal)
            }
          } yield result._1 -> (unchanged && result._2) }
        }
        (result, unchanged) = evaluated
        observed <- if (!unchanged || pathsselected.size > 4096) Consequence.success(result) else for {
          batches <- session.storage.bindMechanicalC(F.advanceOperation, _zero_batch_codec)
          batch = ZeroBatch(source.revision.value.toString, step, tool, index, pathsselected, false)
          key = "scala-cleanup:" + tool + ":zero-batch"
          intent <- _save_effect_c(batches, declaration, core, source, result, _zero_batch_codec.typeIdentity, key + "-intent", batch)
          done <- _save_effect_c(batches, declaration, core, source, intent, _zero_batch_codec.typeIdentity,
            key + "-result", batch.copy(completed = true))
        } yield done
      } yield observed }
    } yield formatted
  }

  private def _registered(core: ActionCall.Core, capability: String): Boolean =
    ProcessCapabilityId.parseC(capability).toOption.exists(identity =>
      ProcessExecutionAdmission.resolveC(core.executionContext.scope, ProcessExecutionRequest(identity)).isSuccess)

  private def _save_effect_c[A](adapter: WorkflowManagedMechanicalTransition[A], declaration: F.Declaration,
    core: ActionCall.Core, source: InstanceRecord, current: InstanceRecord, identity: String,
    key: String, payload: A): Consequence[InstanceRecord] = for {
    _ <- if (current.currentProgression.contains(ProgressionReference("phase.InspectCandidate")) &&
        DeterministicRepair.retainedPrefix(source, current)) Consequence.unit
      else F.invalid("Scala tool effect crosses its admitted inspection")
    reference = WorkflowMechanicalTransition.Reference(source.identity.value + ":ordered-candidate:" +
      source.revision.value + ":" + key, "1")
    previous <- adapter.loadRetainedC(reference)(using core.executionContext)
    _ <- if (previous.isEmpty) Consequence.unit else F.invalid("Scala cleanup effect is already recorded")
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, reference, current,
      current.revision, F.history(current, "phase.InspectCandidate", "ordered-candidate:" + key), TypedValue(identity, payload)),
      ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
  } yield saved.receipt.next

  private final class Formatter(declaration: F.Declaration, core: ActionCall.Core,
    source: InstanceRecord, step: String, target: FileTarget, index: String, selection: Selection,
    inspect: () => Consequence[Unit],
    adapter: WorkflowManagedMechanicalTransition[Receipt]) {

    def formatC(current: InstanceRecord, path: String, ordinal: Int): Consequence[(InstanceRecord, Boolean)] = for {
      _ <- _pinned_c
      file <- WorkspaceFilePath.parseC(path)
      read <- WorkflowFileExecution.readTextC(core, target, file, FileReadPolicy(ResourceReadLimits(_source_limit)))
      result <- read.text.fold(Consequence.success(current -> false)) { original => for {
        _ <- if (selection.sourceHash.forall(_ == hashText(original))) Consequence.unit
          else F.invalid("Formatter source changed after build target discovery")
        input <- Consequence.success(Tool.Input(path, original,
          if (selection.configurationAvailable) Map(selection.configPath -> selection.configuration) else Map.empty))
        first <- previewC(current, ordinal, "preview", input)
        formatted <- first._2.replacement.fold(Consequence.success(first._1)) { replacement =>
          selection.effectiveTarget match {
            case Some(effective) =>
              selection.admits(path, original, replacement).flatMap {
                case true => applyEffectiveC(first._1, ordinal, file, original, replacement, first._2, effective)
                case false => Consequence.success(first._1)
              }
            case None => for {
              second <- previewC(first._1, ordinal, "recheck", input.copy(source = replacement))
              verified = second._2.status == Tool.PreviewStatus.Unchanged &&
                first._2.engineVersion == second._2.engineVersion && first._2.programIdentity == second._2.programIdentity
              preserves <- if (verified) selection.admits(path, original, replacement) else Consequence.success(false)
              result <- if (preserves) applyProposalC(second._1, ordinal, file, original, replacement, first._2)
                else Consequence.success(second._1)
            } yield result
          }
        }
      } yield formatted -> (first._2.status == Tool.PreviewStatus.Unchanged && first._2.replacement.isEmpty &&
        first._2.programIdentity.nonEmpty) }
    } yield result

    def previewC(current: InstanceRecord, ordinal: Int, stage: String,
      input: Tool.Input): Consequence[(InstanceRecord, Tool.Preview)] = for {
      initial <- Consequence.success(Receipt(source.revision.value.toString, step, index, input.path, selection.tool, stage,
        hashText(input.source), None, None, None, None, None,
        Option.when(selection.tool == "scalafmt" && selection.configurationAvailable)(selection.configuration),
        Option.when(selection.tool == "scalafmt")(hashText(input.source)), selection.targetScalaVersion))
      intended <- _save_c(current, ordinal, stage + "-intent", initial)
      actual <- selection.preview(input)
      _ <- if (actual.path == input.path) Consequence.unit
        else F.invalid("Scala formatter result crosses its admitted source path")
      outcome = actual.status match {
        case Tool.PreviewStatus.Applied => "applied"
        case Tool.PreviewStatus.Unchanged => "unchanged"
        case Tool.PreviewStatus.Unavailable if actual.diagnostic.contains("formatter-excluded") => "excluded"
        case Tool.PreviewStatus.Unavailable => "unavailable"
        case Tool.PreviewStatus.MetadataRequired => "metadata-required"
        case Tool.PreviewStatus.FormalFailure => "failed"
        case Tool.PreviewStatus.Uncertain => "uncertain"
      }
      observed <- _save_c(intended, ordinal, stage + "-result", initial.copy(inputHash = actual.inputHash,
        outputHash = actual.replacement.map(hashText),
        outcome = Some(outcome), engine = Some(actual.engineVersion), program = actual.programIdentity,
        diagnostic = actual.diagnostic))
      _ <- actual.status match {
        case Tool.PreviewStatus.Uncertain =>
          F.invalid("Scala tool termination is unresolved. Its retained attempt cannot be replayed automatically.")
        case _ => Consequence.unit
      }
    } yield (observed, actual)

    private def applyEffectiveC(current: InstanceRecord, ordinal: Int, file: WorkspaceFilePath, original: String,
      replacement: String, opinion: Tool.Preview, effective: ScalafmtEffectivePreviewTarget): Consequence[InstanceRecord] = for {
      _ <- _pinned_c
      same <- selection.sameConfiguration()
      _ <- if (same) Consequence.unit else F.invalid("Scala tool configuration changed during preview")
      application = ScalaToolApplyTarget(effective, effective.files)
      initial = Receipt(source.revision.value.toString, step, index, file.value, selection.tool, "apply", hashText(original),
        Some(hashText(replacement)), None, Some(opinion.engineVersion), opinion.programIdentity, None,
        Some(selection.configuration), selection.sourceHash, selection.targetScalaVersion)
      prepared <- _save_c(current, ordinal, "apply-intent", initial)
      attempt <- Tool.scalafmtApplyC(core, application)
      effect = _effect_(attempt)
      matched = _matches_(attempt, application, initial, original, replacement)
      outcome = if (matched) "updated" else if (effect.complete) "failed" else "uncertain"
      retained <- _save_c(prepared, ordinal, "apply-result", initial.copy(outcome = Some(outcome), application = Some(effect)))
      next <- if (matched) _pinned_c.map(_ => retained)
        else _restore_unexpected_c(retained, ordinal, initial, attempt, application)
    } yield next

    private def _effect_(attempt: ScalaToolExecutionAttempt): FormatterApplication = {
      def encoded(bytes: Vector[Byte]): String = java.util.Base64.getEncoder.encodeToString(bytes.toArray)
      def observed(receipt: Option[ScalaToolEffectReceipt], processes: Vector[ProcessExecutionResult],
        disposition: String, engine: Option[String], digest: Option[String], diagnostic: Option[String]): FormatterApplication =
        FormatterApplication(receipt.exists(_.complete), disposition, engine, digest,
          receipt.toVector.flatMap(_.changes.map(change => FormatterFileEffect(change.path.value,
            change.originalBytes.map(encoded), change.originalSha256, change.postSha256, Some(change.appliedDiff)))),
          receipt.toVector.flatMap(_.unobservedFiles.map(file => FormatterFileEffect(file.path.value,
            Some(encoded(file.originalBytes)), Some(file.originalSha256), None, None))),
          processes.map(value => FormatterProcess(value.safeProgramIdentity, value.termination.toString, value.elapsedMillis)),
          diagnostic.map(_.take(4096)))
      attempt match {
        case ScalaToolExecutionAttempt.Observed(result) =>
          observed(result.effectReceipt, result.processReceipts, result.observation.disposition.toString,
            result.observation.engineVersion, result.observation.configurationSha256,
            result.protocolFailure.map(_.show).orElse(Some(result.observation.reason)))
        case ScalaToolExecutionAttempt.UncertainEffects(_, _, reason, receipt, processes) =>
          observed(Some(receipt), processes, "uncertain", None, None, Some(reason.show))
        case ScalaToolExecutionAttempt.Uncertain(_, _, reason) =>
          observed(None, Vector.empty, "uncertain", None, None, Some(reason.show))
        case ScalaToolExecutionAttempt.AdmissionRejected(_, _, reason) =>
          observed(None, Vector.empty, "admission-rejected", None, None, Some(reason.show)).copy(complete = true)
        case _ => observed(None, Vector.empty, "unverified", None, None, None)
      }
    }

    private def _matches_(attempt: ScalaToolExecutionAttempt, application: ScalaToolApplyTarget,
      expected: Receipt, original: String, replacement: String): Boolean = attempt match {
      case ScalaToolExecutionAttempt.Observed(result) =>
        val observation = result.observation
        result.target == application && result.operation == ScalaToolOperation.ScalafmtApply &&
          result.protocolFailure.isEmpty && result.processReceipts.nonEmpty &&
          result.processReceipts.forall(_.termination == ProcessExecutionTermination.Exited(0)) &&
          observation.disposition == ScalaToolDisposition.Proposed && observation.engineVersion == expected.engine &&
          observation.configurationSha256 == expected.effectiveConfiguration.map(hashText) &&
          observation.files == Vector(ScalaToolFilePreview(application.authorizedPaths.head, "changed",
            expected.inputHash, Some(replacement))) &&
          result.effectReceipt.exists(receipt => receipt.target == application &&
            receipt.operation == ScalaToolOperation.ScalafmtApply && receipt.complete && receipt.unobservedFiles.isEmpty &&
            receipt.changes.size == 1 && receipt.changes.headOption.exists(change =>
              change.path.value == expected.path && change.originalBytes.contains(original.getBytes(UTF_8).toVector) &&
              change.originalSha256.contains(expected.inputHash) && change.postSha256 == expected.outputHash &&
              change.appliedDiff.nonEmpty))
      case _ => false
    }

    private def _restore_unexpected_c(current: InstanceRecord, ordinal: Int, initial: Receipt,
      attempt: ScalaToolExecutionAttempt, application: ScalaToolApplyTarget): Consequence[InstanceRecord] = {
      val attributable = attempt match {
        case ScalaToolExecutionAttempt.Observed(result) if result.target == application &&
            result.operation == ScalaToolOperation.ScalafmtApply =>
          result.effectReceipt.filter(receipt => receipt.target == application && receipt.complete &&
            receipt.unobservedFiles.isEmpty && receipt.changes.nonEmpty && receipt.changes.forall(change =>
              change.path.value == initial.path && change.originalSha256.contains(initial.inputHash) &&
              change.postSha256.nonEmpty))
        case _ => None
      }
      attributable match {
        case None => F.invalid("CNCF formatter application did not match its preview; effect observation retained")
        case Some(effect) => for {
          _ <- _pinned_c
          restore = initial.copy(stage = "restore")
          intended <- _save_c(current, ordinal, "restore-intent", restore)
          returned <- Tool.restoreScalaToolC(core, effect)
          restored = returned.disposition == ScalaToolRestorationDisposition.Restored &&
            returned.restoredPaths.map(_.value) == Vector(initial.path) && returned.conflictPaths.isEmpty
          _ <- _save_c(intended, ordinal, "restore-result", restore.copy(outcome = Some(
            if (restored) "restored" else if (returned.conflictPaths.nonEmpty) "conflict" else "uncertain")))
          stopped <- F.invalid[InstanceRecord](if (restored) "CNCF formatter output disagreed with its preview and was restored"
            else "CNCF formatter restoration did not confirm the original source")
        } yield stopped
      }
    }

    def applyProposalC(current: InstanceRecord, ordinal: Int, file: WorkspaceFilePath,
      original: String, replacement: String, opinion: Tool.Preview): Consequence[InstanceRecord] = for {
      _ <- _pinned_c
      same <- selection.sameConfiguration()
      _ <- if (same) Consequence.unit else F.invalid("Scala tool configuration changed during preview")
      initial = Receipt(source.revision.value.toString, step, index, file.value, selection.tool, "apply", hashText(original),
        Some(hashText(replacement)), None, Some(opinion.engineVersion), opinion.programIdentity, None)
      prepared <- _save_c(current, ordinal, "apply-intent", initial)
      written <- WorkflowFileExecution.writeTextC(core, target, file, replacement, FileWriteMode.UpdateExisting(original))
      outcome <- written.outcome match {
        case FileWriteOutcome.Updated => Consequence.success("updated")
        case FileWriteOutcome.Conflict(_) => Consequence.success("conflict")
        case _ => F.invalid("Scala formatter write has no known conditional replacement outcome")
      }
      retained <- _save_c(prepared, ordinal, "apply-result", initial.copy(outcome = Some(outcome)))
      _ <- if (outcome == "updated") Consequence.unit else F.invalid("Scala formatter source changed before the conditional write")
    } yield retained

    private def _pinned_c: Consequence[Unit] = for {
      _ <- inspect()
      actual <- RepositorySyncManagedGitObservation.indexTreeC(core)
      _ <- if (actual == index) Consequence.unit else F.invalid("Scala formatter inspection index changed")
    } yield ()

    private def _save_c(current: InstanceRecord, ordinal: Int, key: String, payload: Receipt): Consequence[InstanceRecord] =
      if (_valid(payload)) _save_effect_c(adapter, declaration, core, source, current, _codec.typeIdentity,
        "scala-cleanup:" + selection.tool + ":" + ordinal + ":" + key, payload)
      else F.invalid("Malformed Scala cleanup effect")
  }
}
