package org.simplemodeling.textus.smworkflow.admission

import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Json, Encoder, Decoder}
import io.circe.generic.semiauto.{deriveEncoder, deriveDecoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, ProcedureActionCall}
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceFilePath, FileTarget, FileReadPolicy}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.observation.Taxonomy
import DeterministicRepair.*

/** One finite request to an admitted fixed companion. The companion owns LSP;
  * CNCF owns process admission, WorkArea, limits and process-tree termination.
  * @since   Nov. 24, 2026
  *  version Nov. 28, 2026
  * @version Dec.  3, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object ScalaMetalsProcess {
  private val _diagnostic_limit = 16
  private val _metals = "metals"
  private val _scalafix = "scalafix"

  private final case class DiagnosticLog(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    source: InstanceRecord, step: String, candidate: String, request: String, attemptrevision: String) {
    def record(tool: String, event: String, reason: String, evidence: Option[String] = None,
      alternative: Option[String] = None): Unit = {
      val session = source.identity.value
      GoalPhaseRepairExecutionLog.record(core, declaration, session, step, candidate, request,
        session + ":scala-metals:" + attemptrevision, tool, event, reason, evidence,
        workKind = Some("RepairStep"), alternative = alternative)
    }

    def skipBoth(reason: String): Unit = {
      val evidence = Some(request)
      record(_metals, "skip", reason, evidence)
      record(_scalafix, "skip", reason, evidence)
    }

    def retainedResult(tool: String, reason: String, evidence: String): Unit =
      record(tool, "result", reason, Some(evidence))
  }

  def repairC(source: GoalPhaseNativeRun.Session, frontier: InstanceRecord,
    controller: GoalPhaseOrderedProgression.State, candidate: Option[GoalPhaseNativeCandidate.Saved],
    validation: Option[GoalPhaseNativeValidation.Saved], repaired: Set[String], core: ActionCall.Core,
    declaration: GoalPhaseNativeRun.Declaration,
    fallback: => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult],
    after: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult],
    remainingAfterMetals: Boolean = false):
    Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
    def _fallback_(reason: String): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      fallback.map(value => value.copy(message = "Scala diagnostic repair (" + reason + "). " + value.message))
    DeterministicRepair.stepContext(controller, candidate, validation) match {
      case None => _fallback_("no-bound-step-candidate-validation")
      case Some((step, selected, checked)) =>
        val request = GoalPhaseCompilePackage.validationSource(checked.record.identity.value, checked.payload).identity
        val tree = checked.payload.candidate.tree
        val log = DiagnosticLog(core, declaration, frontier, step.identity, tree, request,
          frontier.revision.value.toString)
        def _after_tools_(reason: String): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
          GoalPhaseRepairExecutionLog.reportLocalRepairFallback(step.identity, reason)
          _fallback_(reason)
        }
        def _metals_outcome_(saved: Saved): String = {
          val value = saved.value
          val explanation = value.diagnostic.filter(_ => value.outcome.exists(Set("no-action", "incompatible", "timed-out")))
            .map(" (" + _ + ")").getOrElse("")
          _metals + "=" + value.outcome.getOrElse("unknown") + explanation
        }
        def _scalafix_(materials: Vector[(Int, CompilerMaterial)], prior: Vector[Saved]):
            Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
          val selected = materials.iterator.map(_._2).find(ScalaLintRepair.procedureRendered(_).nonEmpty)
          val attempt: Consequence[Either[String, Saved]] = selected match {
            case Some(material) => _procedure_c(source, declaration, core, frontier, step.identity, material, log)
            case None =>
              val reason = "procedure-syntax-diagnostic-not-applicable"
              log.record(_scalafix, "skip", reason, Some(request))
              Consequence.success(Left(reason))
          }
          attempt.flatMap {
            case Left(reason) => _after_tools_((prior.map(_metals_outcome_) :+ (_scalafix + "=" + reason)).mkString(", "))
            case Right(saved) => GoalPhaseNativeRun.waitC(saved.record, "Scalafix diagnostic attempt retained",
              "Continue using the actual bounded process outcome.").flatMap(after)
          }
        }
        DeterministicRepair.compilerEligibility(checked.payload) match {
          case Left(reason) =>
            if (retainedPrefix(selected.record, checked.record) && retainedPrefix(checked.record, frontier))
              log.skipBoth(reason)
            _after_tools_(reason)
          case Right(_) if repaired.contains(step.identity) && !remainingAfterMetals =>
            log.skipBoth("local-correction-already-evaluated")
            _fallback_("local-correction-already-evaluated")
          case Right(locators) => attemptsSinceC(source, core, frontier, checked.record, step.identity, tree,
            checked.record.revision.value.toString + ":" + locators.head.checkIdentity).flatMap { attempts =>
          attempts.lastOption match {
            case Some(saved) if saved.value.outcome.contains("completed") && java.util.Objects.equals(saved.record, frontier) => for {
              proposal <- saved.value.proposal.map(Consequence.success).getOrElse(GoalPhaseNativeRun.invalid("Scala diagnostic proposal absent"))
              materials <- _materials_c(source, declaration, core, frontier, selected, checked, step.ownedPaths.toSet, locators, log)
              _ <- if (materials.exists { case (ordinal, current) => saved.value.diagnosticOrdinal.forall(_ == ordinal) &&
                  java.util.Objects.equals(current.document.text, proposal.expected) && java.util.Objects.equals(current.path, proposal.path) &&
                  java.util.Objects.equals(current.workspace, proposal.workspace) && renderRetainedProposal(current, saved.value).contains(proposal.patched) })
                Consequence.unit else GoalPhaseNativeRun.invalid("Scala diagnostic proposal is no longer bound to its staged source")
              applied <- DeterministicRepair.applyC(source, declaration, core, frontier,
                proposal.copy(sourceRevision = frontier.revision.value.toString), step.ownedPaths.toSet)
              _ = _log_adoption(log, saved, applied)
              title = if (saved.value.tool.isEmpty) "Metals correction observed" else "Scalafix diagnostic correction observed"
              result <- GoalPhaseNativeRun.waitC(applied.record, title, "Continue with normal candidate inspection and validation.").flatMap(after)
            } yield result
            case Some(saved) if saved.value.outcome.forall(_ == "unknown") =>
              GoalPhaseNativeRun.waitC(saved.record, "Scala diagnostic attempt pending",
                "The retained tool effect is unknown. Collect its outcome before selecting another route.")
            case Some(saved) if saved.value.tool.nonEmpty || saved.value.outcome.contains("completed") =>
              _after_tools_(attempts.map(result => if (result.value.tool.isEmpty) _metals_outcome_(result)
                else _scalafix + "=" + result.value.outcome.getOrElse("unknown")).mkString(", "))
            case previous => for {
              materials <- _materials_c(source, declaration, core, frontier, selected, checked, step.ownedPaths.toSet, locators, log)
              metals = materials.find { case (ordinal, _) => previous.forall(saved =>
                saved.value.diagnosticOrdinal.exists(_ < ordinal) && _other_metals_diagnostic(saved.value)) }
              result <- if (materials.isEmpty) {
                if (previous.isEmpty && !remainingAfterMetals) log.skipBoth("no-admitted-compiler-material")
                else log.record(_scalafix, "skip", "no-admitted-compiler-material", Some(request))
                _after_tools_("no-admitted-compiler-material")
              } else if (metals.nonEmpty) {
                val (ordinal, material) = metals.get
                log.record(_metals, "candidate", "concrete-compiler-diagnostic", Some(request))
                val policy = policyC(core, material.workspace)
                val missing = policy.toOption.filter(value => value.enabled && value.serverIdentity.forall(_ == serverIdentity))
                  .fold(Consequence.success(Option.empty[String]))(_ => _missing_executable_c(log, _metals, capability))
                missing.flatMap {
                  case Some(executable) =>
                    _missing_tool_c(log, _metals, executable,
                      WorkflowConfigurationRecovery.Alternative("ordered-scalafix-or-ordinary-repair", () => _scalafix_(materials, attempts)))
                  case None => _execute_c(source, declaration, core, frontier, step.identity, material, ordinal, request, policy).flatMap(saved =>
                    GoalPhaseNativeRun.waitC(saved.record, "Metals attempt retained", "Continue using the actual bounded process outcome.").flatMap(after))
                }
              } else _scalafix_(materials, attempts)
            } yield result
          }
          }
        }
    }
  }

  private def _missing_executable_c(log: DiagnosticLog, tool: String, capability: String): Consequence[Option[String]] =
    ProcessCapabilityId.parseC(capability).flatMap { id =>
      ProcessExecutionAdmission.resolveC(log.core.executionContext.scope, ProcessExecutionRequest(id)) match {
        case Consequence.Failure(reason) => PackagedScalaToolUnavailable.missingExecutable(reason) match {
          case Some(executable) => Consequence.success(Some(executable))
          case None if reason.observation.taxonomy.category == Taxonomy.Category.Configuration =>
            log.record(tool, "configuration-error", "invalid-executable-configuration", Some(log.request))
            WorkflowConfigurationRecovery.report(WorkflowConfigurationRecovery.Missing(
              "scala-compiler-repair-" + tool, capability, "invalid-executable-configuration"), "error", None)
            Consequence.Failure(reason)
          case None => Consequence.success(None)
        }
        case _ => Consequence.success(None)
      }
    }

  private def _missing_tool_c[A](log: DiagnosticLog, tool: String, executable: String,
    alternative: WorkflowConfigurationRecovery.Alternative[A]): Consequence[A] =
    WorkflowConfigurationRecovery.resolveC(log.core,
      WorkflowConfigurationRecovery.Missing("scala-compiler-repair-" + tool, executable + "-on-path", "not-on-path"),
      Some(alternative), (decision, fallback) => log.record(tool, "configuration-" + decision, "not-on-path", Some(log.request), fallback))

  private def _materials_c(source: GoalPhaseNativeRun.Session, declaration: GoalPhaseNativeRun.Declaration,
    core: ActionCall.Core, frontier: InstanceRecord, candidate: GoalPhaseNativeCandidate.Saved,
    validation: GoalPhaseNativeValidation.Saved, owned: Set[String], locators: Vector[CompilerLocator], log: DiagnosticLog):
      Consequence[Vector[(Int, CompilerMaterial)]] = {
    if (locators.size > _diagnostic_limit) log.record(_metals, "diagnostic-excluded", "bounded-diagnostic-limit", Some(log.request))
    locators.take(_diagnostic_limit).zipWithIndex.foldLeft(Consequence.success(Vector.empty[(Int, CompilerMaterial)])) {
      case (previous, (locator, index)) =>
      previous.flatMap(materials =>
        DeterministicRepair.compilerMaterialEligibilityC(source, declaration, core, frontier, candidate, validation, owned, locator)
          .map {
            case Right(material) => materials :+ (index + 1 -> material)
            case Left(reason) =>
              log.record(_metals, "diagnostic-excluded", reason, Some(log.request))
              log.record(_scalafix, "diagnostic-excluded", reason, Some(log.request))
              materials
          })
    }
  }

  def fewerCompilerErrors(before: GoalPhaseNativeValidation.Payload, after: GoalPhaseNativeValidation.Payload): Boolean = {
    val earlier = DeterministicRepair.compilerLocators(before)
    val remaining = DeterministicRepair.compilerLocators(after)
    val prior = earlier.groupMapReduce(_diagnostic_identity)(_ => 1)(_ + _)
    before.selected == after.selected && remaining.nonEmpty && remaining.size < earlier.size &&
      remaining.groupMapReduce(_diagnostic_identity)(_ => 1)(_ + _).forall { case (identity, count) =>
        prior.get(identity).exists(_ >= count)
      }
  }

  private def _diagnostic_identity(value: CompilerLocator): (String, String, String) = {
    val lines = value.message.linesIterator.filterNot(
      _.matches("\\[error\\] +(?:[0-9]+|one|two|three|four|five|six|seven|eight|nine|ten) errors? found *"))
    val text = lines.map(line =>
      if (line.startsWith("[error] -- ")) line.replaceFirst(":\\d+:\\d+ *$", "")
      else line.replaceFirst("^(\\[error\\] +)\\d+( *\\|)", "$1$2")).mkString("\n")
    (value.checkIdentity, value.path, text)
  }

  enum MetalsAttempt {
    case Observed(result: ProcessExecutionResult)
    case AdmissionRejected(reason: org.goldenport.Conclusion)
    case Uncertain(reason: org.goldenport.Conclusion)
  }

  /** The component submits finite data to one host-fixed, argument-free recipe.
    * Admission and unknown execution remain separate observations. */
  def metalsAttemptC(core: ActionCall.Core, request: ProcessExecutionRequest): Consequence[MetalsAttempt] =
    _metals_attempt_c(core, request, () => ())

  private def _metals_attempt_c(core: ActionCall.Core, request: ProcessExecutionRequest,
    ondispatch: () => Unit): Consequence[MetalsAttempt] =
    if (!java.util.Objects.equals(request.capability.value, ScalaMetalsProcess.capability) || request.arguments.nonEmpty ||
        request.workingDirectory.nonEmpty || request.inputFiles.nonEmpty || request.resourceTrees.nonEmpty || request.outputs.nonEmpty)
      Consequence.stateConflict("Metals request crosses its fixed process recipe")
    else ProcessExecutionAdmission.resolveC(core.executionContext.scope, request) match {
      case Consequence.Failure(reason) => Consequence.success(MetalsAttempt.AdmissionRejected(reason))
      case Consequence.Success(execution) =>
        ondispatch()
        new MetalsExecution(core).runC(execution) match {
          case Consequence.Success(result) => Consequence.success(MetalsAttempt.Observed(result))
          case Consequence.Failure(reason) => Consequence.success(MetalsAttempt.Uncertain(reason))
        }
    }
  private final class MetalsExecution(val core: ActionCall.Core) extends ProcedureActionCall {
    def runC(execution: ResolvedProcessExecution): Consequence[ProcessExecutionResult] =
      executeProgram(process_exec(execution))
    def execute(): Consequence[org.goldenport.protocol.operation.OperationResponse] =
      Consequence.stateConflict("Metals process projection is not a public Operation")
  }

  val capability = "sm-workflow-metals"
  val serverIdentity = "scala-metals-1-5-3"
  val intentCause = "ordered-scala-metals:intent"
  private val _result_cause = "ordered-scala-metals:result"
  private val _max_bytes = 1048576

  final case class Observation(termination: String, program: String, elapsedMillis: Long,
    stdout: String, stderr: String, truncated: Boolean)
  final case class DiagnosticTool(name: String, inputHash: String, engine: String, program: Option[String])
  final case class Attempt(session: String, sourceRevision: String, step: String, candidate: String,
    validationReference: String, outcome: Option[String], diagnostic: Option[String],
    proposal: Option[Transaction], process: Option[Observation], tool: Option[DiagnosticTool] = None,
    diagnosticOrdinal: Option[Int] = None)
  final case class Saved(record: InstanceRecord, value: Attempt)
  private given Encoder[Observation] = deriveEncoder
  private given Decoder[Observation] = deriveDecoder
  private given Encoder[DiagnosticTool] = deriveEncoder
  private given Decoder[DiagnosticTool] = deriveDecoder
  private given Encoder[Attempt] = deriveEncoder[Attempt].mapJson(_.mapObject(fields =>
    fields.filter { case (key, value) => !(Set("tool", "diagnosticOrdinal")(key) && value.isNull) }))
  private given Decoder[Attempt] = deriveDecoder

  val codec: WorkflowResultJsonV1.PayloadCodec[Attempt] = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "ScalaMetalsAttempt"
    def encode(value: Attempt): Json = Json.obj("schemaVersion" -> Json.fromString(
      if (value.diagnosticOrdinal.nonEmpty) "sm-workflow.scala-metals-attempt.v3"
      else if (value.tool.isEmpty) "sm-workflow.scala-metals-attempt.v1" else "sm-workflow.scala-diagnostic-tool-attempt.v2"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, Attempt] = for {
      result <- value.hcursor.get[Attempt]("payload").left.map(_.message)
      _ <- Either.cond(encode(result) == value && Vector(result.session, result.step, result.validationReference)
        .forall(text => text.nonEmpty && text.length <= 4096 && !text.exists(_.isControl)) &&
        result.sourceRevision.toLongOption.exists(_ > 0) && GitObjectId.parseC(result.candidate).isSuccess &&
        result.diagnosticOrdinal.forall(ordinal => result.tool.isEmpty && ordinal > 0 && ordinal <= _diagnostic_limit) &&
        result.outcome.forall(Set("completed", "disabled", "unavailable", "timed-out", "incompatible", "no-action", "unknown")) &&
        result.outcome.contains("completed") == result.proposal.nonEmpty &&
        result.proposal.forall(p => validTransaction(p) && p.session == result.session && p.candidate == result.candidate &&
          p.sourceRevision == result.sourceRevision && p.validationReference == result.validationReference) &&
        result.diagnostic.forall(_.length <= 4096) && result.process.forall(p => p.stdout.getBytes(UTF_8).length <= _max_bytes &&
          p.stderr.getBytes(UTF_8).length <= 65536 && p.elapsedMillis >= 0) &&
        (result.outcome.nonEmpty || (result.proposal.isEmpty && result.diagnostic.isEmpty && result.process.isEmpty)) &&
        result.tool.forall(tool => tool.name == "scalafix-procedure-syntax" && result.process.isEmpty &&
          (result.outcome.isEmpty && tool.inputHash.isEmpty && tool.engine.isEmpty && tool.program.isEmpty ||
            result.outcome.nonEmpty && tool.inputHash.matches("[0-9a-f]{64}") &&
              (tool.engine == "0.12.1" || tool.engine == "unreported" && tool.program.forall(_ == WorkflowScalaToolProcess.packagedScalafixProgram)) &&
              tool.program.forall(program => program.nonEmpty && program.length <= 256 && !program.exists(_.isControl)) &&
              (!result.outcome.contains("completed") || tool.program.nonEmpty))),
        (), "invalid retained Metals attempt")
    } yield result
  }

  private def _reference(source: InstanceRecord, kind: String): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(source.identity.value + ":scala-metals:" + source.revision.value + ":" + kind, "1")

  private def _save_c(adapter: WorkflowManagedMechanicalTransition[Attempt], declaration: GoalPhaseNativeRun.Declaration,
    core: ActionCall.Core, source: InstanceRecord, previous: InstanceRecord, payload: Attempt, kind: String): Consequence[InstanceRecord] = {
    val pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration, _reference(source, kind), previous,
      previous.revision, GoalPhaseNativeRun.history(previous, "phase.Repair", if (kind == "intent") intentCause else _result_cause),
      TypedValue(codec.typeIdentity, payload)), pure)(using core.executionContext).map(_.receipt.next)
  }

  def retainedC(session: GoalPhaseNativeRun.Session, core: ActionCall.Core, source: InstanceRecord): Consequence[Saved] = for {
    adapter <- session.storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, codec)
    intent <- adapter.loadRetainedC(_reference(source, "intent"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(GoalPhaseNativeRun.invalid("Metals intent absent")))
    initial <- codec.decode(codec.encode(intent.receipt.payload.value)).fold(GoalPhaseNativeRun.invalid, Consequence.success)
    _ <- if (java.util.Objects.equals(initial.session, source.identity.value) && initial.sourceRevision == source.revision.value.toString && initial.outcome.isEmpty)
      Consequence.unit else GoalPhaseNativeRun.invalid("Metals intent crosses its source")
    intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, source, intent.receipt.next, intentCause)
    result <- adapter.loadRetainedC(_reference(source, "result"))(using core.executionContext)
    saved <- result match {
      case None => Consequence.success(Saved(intended, initial))
      case Some(found) => for {
        value <- codec.decode(codec.encode(found.receipt.payload.value)).fold(GoalPhaseNativeRun.invalid, Consequence.success)
        initialtool = value.tool.map(_.copy(inputHash = "", engine = "", program = None))
        _ <- if (value.copy(outcome = None, diagnostic = None, proposal = None, process = None, tool = initialtool) == initial && value.outcome.nonEmpty)
          Consequence.unit else GoalPhaseNativeRun.invalid("Metals result crosses its intent")
        next <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, intended, found.receipt.next, _result_cause)
      } yield Saved(next, value)
    }
  } yield saved

  def renderRetainedProposal(material: CompilerMaterial, attempt: Attempt): Option[String] =
    if (attempt.tool.nonEmpty) ScalaLintRepair.procedureRendered(material)
    else if (attempt.diagnosticOrdinal.isEmpty) ScalaMetalsRepair.productionRendered(material)
    else for {
      process <- attempt.process if !process.truncated && process.termination == "Exited(0)"
      actions <- _metals_actions(process.stdout)
      transaction <- ScalaMetalsRepair.productionTransaction(material, ScalaMetalsRepair.Policy(), actions)
    } yield transaction.patched

  private def _log_adoption(log: DiagnosticLog, attempt: Saved, applied: TransactionObservation): Unit = {
    val kind = if (applied.value.outcome.isDefined) "result" else "intent"
    val evidence = applied.record.identity.value + ":deterministic-repair:" +
      applied.value.transaction.sourceRevision + ":apply:" + kind
    val tool = if (attempt.value.tool.isEmpty) _metals else _scalafix
    val original = log.copy(attemptrevision = attempt.value.sourceRevision)
    original.record(tool, "adoption", applied.value.outcome.getOrElse("unknown"), Some(evidence))
  }

  private def _procedure_c(session: GoalPhaseNativeRun.Session, declaration: GoalPhaseNativeRun.Declaration,
    core: ActionCall.Core, frontier: InstanceRecord, step: String, material: CompilerMaterial,
    log: DiagnosticLog): Consequence[Either[String, Saved]] = {
    log.record(_scalafix, "candidate", "bounded-procedure-syntax", Some(log.request))
    WorkflowScalaLintAction.rewriteEligibilityC(core, declaration.target.root, material.workspace, "ProcedureSyntax") match {
      case Left(reason) =>
        log.record(_scalafix, "skip", reason, Some(log.request))
        Consequence.success(Left(reason))
      case Right(config) => _missing_executable_c(log, _scalafix, WorkflowScalaToolProcess.scalafixCapability).flatMap {
        case Some(executable) =>
          _missing_tool_c(log, _scalafix, executable, WorkflowConfigurationRecovery.Alternative("ordinary-repair",
            () => Consequence.success[Either[String, Saved]](Left("not-on-path"))))
        case None => for {
          adapter <- session.storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, codec)
          initial = Attempt(material.session, frontier.revision.value.toString, step, material.candidate,
            material.validationReference, None, None, None, None, Some(DiagnosticTool("scalafix-procedure-syntax", "", "", None)))
          intended <- _save_c(adapter, declaration, core, frontier, frontier, initial, "intent")
          evidenceref = Some(_reference(frontier, "intent").identity)
          _ = log.record(_scalafix, "selected", "procedure-syntax", evidenceref)
          preview <- WorkflowScalaToolProcess.scalafixC(core, WorkflowScalaToolProcess.Input(material.path,
            material.document.text, Map(".scalafix.conf" -> config.configuration)), "ProcedureSyntax", config.scalaVersion,
            onDispatch = () => log.record(_scalafix, "dispatch", "fixed-process-admitted", evidenceref)) match {
            case failure @ Consequence.Failure(_) =>
              log.record(_scalafix, "failure", "preview-rejected", evidenceref)
              failure
            case success => success
          }
          _ = preview.termination.foreach(termination => _log_termination(log, _scalafix, termination, evidenceref))
          proposal = for {
            replacement <- preview.replacement
            if ScalaLintRepair.procedureRendered(material).contains(replacement)
            transaction = Transaction(material.session, frontier.revision.value.toString, material.candidate,
              material.validationReference, material.path, material.document.text, replacement, material.workspace)
            if validTransaction(transaction)
          } yield transaction
          outcome = preview.status match {
            case WorkflowScalaToolProcess.PreviewStatus.Applied if proposal.nonEmpty => "completed"
            case WorkflowScalaToolProcess.PreviewStatus.Unavailable => "unavailable"
            case WorkflowScalaToolProcess.PreviewStatus.Uncertain => "unknown"
            case _ => "no-action"
          }
          recorded = initial.copy(outcome = Some(outcome), diagnostic = preview.diagnostic, proposal = proposal,
            tool = initial.tool.map(_.copy(inputHash = preview.inputHash, engine = preview.engineVersion, program = preview.programIdentity)))
          next <- _save_c(adapter, declaration, core, frontier, intended, recorded, "result")
          reason = preview.status match {
            case WorkflowScalaToolProcess.PreviewStatus.FormalFailure => "formal-failure"
            case WorkflowScalaToolProcess.PreviewStatus.Unavailable if preview.programIdentity.isEmpty => "fixed-process-admission-rejected"
            case WorkflowScalaToolProcess.PreviewStatus.Applied if proposal.isEmpty => "edit-outside-allowed-diagnostic-recipe"
            case WorkflowScalaToolProcess.PreviewStatus.Unchanged => "no-actionable-edit"
            case _ => outcome
          }
          _ = log.retainedResult(_scalafix, reason, _reference(frontier, "result").identity)
        } yield Right(Saved(next, recorded))
      }
    }
  }

  /** Resolve the bounded Metals → Scalafix sequence in the existing history. */
  def attemptsSinceC(session: GoalPhaseNativeRun.Session, core: ActionCall.Core, frontier: InstanceRecord,
    validation: InstanceRecord, step: String, candidate: String, reference: String): Consequence[Vector[Saved]] = for {
    prefix <- GoalPhaseNativeHistory.prefixC(session.current, frontier.revision)
    _ <- if (java.util.Objects.equals(prefix, frontier) && java.util.Objects.equals(validation.identity, frontier.identity) &&
        validation.revision.value <= frontier.revision.value) Consequence.unit
      else GoalPhaseNativeRun.invalid("Scala diagnostic history crosses its validation frontier")
    intents = prefix.history.filter(entry => entry.revision.value > validation.revision.value &&
      java.util.Objects.equals(entry.causation.value, intentCause))
    _ <- if (intents.size <= _diagnostic_limit + 1) Consequence.unit
      else GoalPhaseNativeRun.invalid("Scala diagnostic intents exceed their bounded order for the failed validation")
    saved <- intents.foldLeft(Consequence.success(Vector.empty[Saved])) { (previous, entry) => for {
      seen <- previous
      predecessor <- GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(entry.revision.value - 1))
      found <- retainedC(session, core, predecessor)
      _ <- if (found.value.step == step && found.value.candidate == candidate &&
          found.value.validationReference == reference && found.record.revision.value <= frontier.revision.value &&
          permitsAttempt(seen, found.value)) Consequence.unit
        else GoalPhaseNativeRun.invalid("Scala diagnostic attempt crosses its failed validation or bounded route order")
    } yield seen :+ found }
  } yield saved

  private def _other_metals_diagnostic(attempt: Attempt): Boolean = attempt.tool.isEmpty &&
    attempt.outcome.exists(Set("no-action", "incompatible", "timed-out"))

  def permitsAttempt(previous: Vector[Saved], next: Attempt): Boolean = previous.lastOption match {
    case None => true
    case Some(last) if next.tool.nonEmpty => last.value.tool.isEmpty &&
      last.value.outcome.exists(outcome => outcome != "unknown" && outcome != "completed")
    case Some(last) => _other_metals_diagnostic(last.value) &&
      next.diagnosticOrdinal.exists(ordinal => last.value.diagnosticOrdinal.exists(_ < ordinal))
  }

  private def _execute_c(session: GoalPhaseNativeRun.Session, declaration: GoalPhaseNativeRun.Declaration, core: ActionCall.Core,
    source: InstanceRecord, step: String, material: CompilerMaterial, ordinal: Int,
    validationRequest: String, policySelection: Consequence[ScalaMetalsRepair.Policy]): Consequence[Saved] = for {
    adapter <- session.storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, codec)
    log = DiagnosticLog(core, declaration, source, step, material.candidate, validationRequest, source.revision.value.toString)
    initial = Attempt(material.session, source.revision.value.toString, step, material.candidate,
      material.validationReference, None, None, None, None, diagnosticOrdinal = Some(ordinal))
    intended <- _save_c(adapter, declaration, core, source, source, initial, "intent")
    evidenceref = Some(_reference(source, "intent").identity)
    result <- policySelection match {
      case Consequence.Failure(reason) =>
        log.record(_metals, "skip", "project-policy-unavailable", evidenceref)
        Consequence.success(initial.copy(outcome = Some("unavailable"), diagnostic = Some(reason.show.take(4096))))
      case Consequence.Success(policy) if !policy.enabled =>
        log.record(_metals, "skip", "project-policy-disabled", evidenceref)
        Consequence.success(initial.copy(outcome = Some("disabled")))
      case Consequence.Success(policy) if !policy.serverIdentity.forall(_ == serverIdentity) =>
        log.record(_metals, "skip", "fixed-provider-unavailable", evidenceref)
        Consequence.success(initial.copy(outcome = Some("unavailable"), diagnostic = Some("No supported fixed Metals provider selected")))
      case Consequence.Success(policy) => requestC(material, policy) match {
        case Consequence.Failure(reason) =>
          log.record(_metals, "skip", "fixed-request-rejected", evidenceref)
          Consequence.success(initial.copy(outcome = Some("unavailable"), diagnostic = Some(reason.show.take(4096))))
        case Consequence.Success(request) =>
          log.record(_metals, "selected", "concrete-compiler-diagnostic", evidenceref)
          _metals_attempt_c(core, request, () => log.record(_metals, "dispatch", "fixed-process-admitted", evidenceref)).map {
            case MetalsAttempt.AdmissionRejected(reason) =>
              log.record(_metals, "skip", "fixed-process-admission-rejected", evidenceref)
              initial.copy(outcome = Some("unavailable"), diagnostic = Some(reason.show.take(4096)))
            case MetalsAttempt.Uncertain(reason) =>
              initial.copy(outcome = Some("unknown"), diagnostic = Some(reason.show.take(4096)))
            case MetalsAttempt.Observed(process) =>
              _log_termination(log, _metals, process.termination.toString, evidenceref)
              complete(initial, material, policy, process)
          }
      }
    }
    next <- _save_c(adapter, declaration, core, source, intended, result, "result")
    _ = result.outcome.foreach(outcome => log.retainedResult(_metals, outcome, _reference(source, "result").identity))
  } yield Saved(next, result)

  private def _log_termination(log: DiagnosticLog, tool: String, termination: String,
    evidence: Option[String]): Unit = {
    val (event, reason) = GoalPhaseRepairExecutionLog.processTermination(termination)
    log.record(tool, event, reason, evidence)
  }

  def policyC(core: ActionCall.Core, workspaceIdentity: String): Consequence[ScalaMetalsRepair.Policy] = for {
    workspace <- WorkspaceId.parseC(workspaceIdentity)
    path <- WorkspaceFilePath.parseC("project.yaml")
    result <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), path, FileReadPolicy(ResourceReadLimits(65536)))
    policy <- WorkflowProjectDeclaration.metalsTextC(result.text)
  } yield policy

  def requestC(material: CompilerMaterial, policy: ScalaMetalsRepair.Policy): Consequence[ProcessExecutionRequest] = {
    def _position_(position: Position) = Json.obj("line" -> position.line.asJson, "character" -> position.character.asJson)
    val diagnostic = ScalaMetalsRepair.productionDiagnostic(material).getOrElse {
      compilerDiagnosticSelection(material).fold(material.diagnostic) { case (range, _) =>
        material.diagnostic.copy(range = range)
      }
    }
    val input = Json.obj("schemaVersion" -> "sm-workflow.metals-input.v1".asJson,
      "serverIdentity" -> serverIdentity.asJson, "timeoutMillis" -> policy.timeoutMillis.asJson,
      "document" -> Json.obj("uri" -> material.document.uri.asJson, "version" -> material.document.version.asJson,
        "text" -> material.document.text.asJson),
      "diagnostic" -> Json.obj("code" -> diagnostic.code.asJson, "message" -> diagnostic.message.asJson,
        "range" -> Json.obj("start" -> _position_(diagnostic.range.start), "end" -> _position_(diagnostic.range.end))))
      .noSpaces.getBytes(UTF_8).toVector
    for {
      _ <- if (input.size <= _max_bytes) Consequence.unit else Consequence.stateConflict("Metals input exceeds finite bound")
      id <- ProcessCapabilityId.parseC(capability)
    } yield ProcessExecutionRequest(id, input = ProcessExecutionInput.Bytes(input), requestedLimits = ProcessExecutionLimits(
      launchTimeoutMillis = Some(5000), executionTimeoutMillis = Some(policy.timeoutMillis.toLong + 5000),
      terminationGraceMillis = Some(1000), stdinBytes = Some(_max_bytes.toLong), stdoutBytes = Some(_max_bytes.toLong),
      stderrBytes = Some(65536), argumentCount = Some(16), argumentBytes = Some(4096),
      artifactCount = Some(1), artifactBytes = Some(1), workAreaBytes = Some(4194304)))
  }

  def complete(initial: Attempt, material: CompilerMaterial, policy: ScalaMetalsRepair.Policy,
    result: ProcessExecutionResult): Attempt = {
    val output = new String(result.stdout.content.toArray, UTF_8)
    val error = new String(result.stderr.content.toArray, UTF_8)
    val observed = Observation(result.termination.toString, result.safeProgramIdentity, result.elapsedMillis, output, error,
      result.stdout.truncated || result.stderr.truncated)
    val base = initial.copy(process = Some(observed))
    result.termination match {
      case ProcessExecutionTermination.TerminationUnconfirmed => base.copy(outcome = Some("unknown"))
      case ProcessExecutionTermination.TimedOut => base.copy(outcome = Some("timed-out"))
      case ProcessExecutionTermination.NotStarted | ProcessExecutionTermination.LaunchFailed => base.copy(outcome = Some("unavailable"))
      case ProcessExecutionTermination.Exited(0) if !observed.truncated =>
        val parsed = scala.util.Try(UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(result.stdout.content.toArray)).toString)
          .toOption.flatMap(text => io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption)
        val fields = Set("schemaVersion", "serverIdentity", "status", "actions")
        val valid = parsed.filter(json => json.asObject.exists(obj =>
          obj.keys.toSet == fields || obj.keys.toSet == fields + "lsp") &&
          json.hcursor.get[String]("schemaVersion").contains("sm-workflow.metals-output.v1") &&
          json.hcursor.get[String]("serverIdentity").contains(serverIdentity))
        valid match {
          case Some(json) if json.hcursor.get[String]("status").contains("completed") =>
            val actions = json.hcursor.downField("actions").focus.getOrElse(Json.Null)
            ScalaMetalsRepair.productionOutcome(material, policy, actions) match {
              case ScalaMetalsRepair.Malformed(reason) => base.copy(outcome = Some("incompatible"), diagnostic = Some(reason.take(4096)))
              case _ => ScalaMetalsRepair.productionTransaction(material, policy, actions) match {
                case Some(proposal) => base.copy(outcome = Some("completed"), proposal = Some(proposal))
                case None => base.copy(outcome = Some("no-action"), diagnostic = Some(_action_summary(material, policy, actions)))
              }
            }
          case Some(json) =>
            val status = json.hcursor.get[String]("status").toOption
              .filter(Set("timed-out", "unavailable", "incompatible", "termination-unconfirmed"))
              .map(value => if (value == "termination-unconfirmed") "unknown" else value)
            val diagnostic = _lsp_failure(json).orElse(error.linesIterator.collectFirst {
              case _bridge_diagnostic(stage, reason) => s"$stage $reason"
            })
            base.copy(outcome = Some(status.getOrElse("incompatible")), diagnostic = diagnostic)
          case None => base.copy(outcome = Some("incompatible"), diagnostic = Some("Malformed companion response"))
        }
      case _ => base.copy(outcome = Some("incompatible"))
    }
  }

  private val _bridge_diagnostic = "metals-bridge: (initialize|code-action|resolve-actions|shutdown) (deadline|protocol)".r

  private def _lsp_failure(json: Json): Option[String] = for {
    trace <- json.hcursor.downField("lsp").focus
    failure = trace.hcursor.downField("failure")
    stage <- failure.get[String]("stage").toOption.filter(Set("initialize", "code-action", "resolve-actions", "shutdown", "output"))
    kind <- failure.get[String]("kind").toOption.filter(Set("timeout", "rpc-error", "early-eof", "provider-output-limit",
      "malformed-or-incompatible", "shutdown-failure", "companion-output-limit", "termination-unconfirmed"))
    method = Map("initialize" -> "initialize", "code-action" -> "textDocument/codeAction",
      "resolve-actions" -> "codeAction/resolve", "shutdown" -> "shutdown").get(stage)
    requests = trace.hcursor.get[Vector[Json]]("requests").getOrElse(Vector.empty)
    code = requests.reverseIterator.map(_.hcursor).find(entry =>
      entry.get[String]("outcome").contains("rpc-error") && entry.get[String]("method").toOption == method)
      .flatMap(_.get[Int]("code").toOption).filter(_ => kind == "rpc-error")
  } yield s"$stage $kind" + code.fold("")(value => s" (JSON-RPC $value)")

  private def _metals_actions(output: String): Option[Json] = for {
    json <- io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(output).toOption
    if json.hcursor.get[String]("schemaVersion").contains("sm-workflow.metals-output.v1") &&
      json.hcursor.get[String]("serverIdentity").contains(serverIdentity) &&
      json.hcursor.get[String]("status").contains("completed")
    actions <- json.hcursor.downField("actions").focus
  } yield actions

  private def _action_summary(material: CompilerMaterial, policy: ScalaMetalsRepair.Policy, actions: Json): String = {
    val values = actions.asArray.getOrElse(Vector.empty)
    val quick = values.count(_.hcursor.get[String]("kind").contains("quickfix"))
    val reason = ScalaMetalsRepair.productionOutcome(material, policy, actions) match {
      case ScalaMetalsRepair.Unavailable(reason) => reason
      case _ if quick == 0 => "no quickfix returned"
      case _ => "no safe edit for this diagnostic"
    }
    s"$reason (available actions: ${values.size}, quickfix: $quick)"
  }
}
