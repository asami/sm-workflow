package org.simplemodeling.textus.smworkflow.admission

import cats.syntax.all.*
import java.nio.charset.StandardCharsets.UTF_8
import io.circe.{Json, Encoder, Decoder}
import io.circe.generic.semiauto.{deriveEncoder, deriveDecoder}
import io.circe.syntax.*
import org.goldenport.{Conclusion, Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, ProcedureActionCall}
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.resource.ResourceReadLimits
import org.goldenport.cncf.workspace.{WorkspaceId, WorkspaceFilePath, WorkspaceRelativePath, FileTarget, FileReadPolicy, FileRepresentation}
import org.goldenport.configuration.ConfigurationValue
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
  * @version Dec. 28, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object ScalaMetalsProcess {
  private val _diagnostic_limit = 16
  private val _metals = "metals"
  private val _scalafix = "scalafix"

  final case class ToolSkip(tool: String, reason: String) derives io.circe.Codec.AsObject
  final case class Fallback(step: String, candidate: String, validationRevision: String, check: String,
    summary: String, skips: Vector[ToolSkip], omitted: Int,
    planning: Option[GoalPhaseRepairPlanningContinuation.Proof] = None,
    readOnlyDiscovery: Option[String] = None) derives io.circe.Codec.AsObject
  final case class SavedFallback(record: InstanceRecord, value: Fallback)

  val fallbackCause = "ordered-scala-diagnostic:fallback"
  private val _skip_limit = 32
  private val _fallback_codec = new WorkflowResultJsonV1.PayloadCodec[Fallback] {
    val typeIdentity = "ScalaDiagnosticFallback"
    def encode(value: Fallback): Json = value.asJson.mapObject { fields =>
      val planning = if (value.planning.isEmpty) fields.remove("planning") else fields
      if (value.readOnlyDiscovery.isEmpty) planning.remove("readOnlyDiscovery") else planning
    }
    def decode(raw: Json): Either[String, Fallback] = for {
      value <- raw.as[Fallback].left.map(_.message)
      _ <- Either.cond(encode(value) == raw && value.step.nonEmpty && value.check.nonEmpty &&
          GitObjectId.parseC(value.candidate).isSuccess && value.validationRevision.toLongOption.exists(_ > 0) &&
          boundedObservation(value.summary, 1024).contains(value.summary) &&
          _valid_skips(value.skips) && value.omitted >= 0 && value.omitted <= 128 &&
          value.readOnlyDiscovery.forall(ref => value.planning.isEmpty && boundedObservation(ref, 4096).contains(ref)),
        (), "invalid retained Scala diagnostic fallback")
    } yield value
  }

  private def _valid_skips(skips: Vector[ToolSkip]): Boolean =
    skips.nonEmpty && skips.size <= _skip_limit && skips.distinct == skips &&
      skips.forall(skip => Set(_metals, _scalafix)(skip.tool) &&
        boundedObservation(skip.reason, 1024).contains(skip.reason))

  private[admission] def boundedObservation(value: String, limit: Int): Option[String] = {
    val text = value.iterator.map { character =>
      if ((character.isControl && character != '\n' && character != '\t') || Character.isSurrogate(character)) ' '
      else character
    }.take(limit).mkString.trim
    Option.when(text.nonEmpty)(text)
  }

  private def _fallback_reference(from: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(from.identity.value + ":scala-diagnostic:" + from.revision.value + ":fallback", "1")

  def fallbackCheck(payload: GoalPhaseNativeValidation.Payload): Option[String] =
    compilerLocators(payload).headOption.map(_.checkIdentity).orElse(
      payload.receipts.find(_.exitCode.exists(_ != 0)).map(_.identity)
        .filter(identity => payload.selected.exists(_.identity == identity)))

  def retainedFallbackC(session: GoalPhaseNativeRun.Session, core: ActionCall.Core,
    from: InstanceRecord): Consequence[SavedFallback] = for {
    adapter <- session.storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, _fallback_codec)
    found <- adapter.loadRetainedC(_fallback_reference(from))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(GoalPhaseNativeRun.invalid("Scala diagnostic fallback absent")))
    value <- _fallback_codec.decode(_fallback_codec.encode(found.receipt.payload.value))
      .fold(GoalPhaseNativeRun.invalid, Consequence.success)
    next <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, from, found.receipt.next, fallbackCause)
  } yield SavedFallback(next, value)

  private final case class DiagnosticLog(core: ActionCall.Core, declaration: GoalPhaseNativeRun.Declaration,
    source: InstanceRecord, step: String, candidate: String, request: String, attemptrevision: String,
    skips: scala.collection.mutable.LinkedHashSet[ToolSkip] = scala.collection.mutable.LinkedHashSet.empty) {
    def record(tool: String, event: String, reason: String, evidence: Option[String] = None,
      alternative: Option[String] = None): Unit = {
      val session = source.identity.value
      GoalPhaseRepairExecutionLog.record(core, declaration, session, step, candidate, request,
        session + ":scala-metals:" + attemptrevision, tool, event, reason, evidence,
        workKind = Some("RepairStep"), alternative = alternative)
      if (event == "skip" || event == "configuration-continue") noteSkip(tool, reason)
    }

    def noteSkip(tool: String, reason: String): Unit =
      boundedObservation(reason, 1024).foreach(value => skips.add(ToolSkip(tool, value)))

    def priorSkips: Option[Vector[ToolSkip]] =
      Option.when(skips.nonEmpty)(skips.iterator.take(_skip_limit).toVector)

    def skipMetals(reason: String): Unit = record(_metals, "skip", reason, Some(request))

    def retainedResult(tool: String, reason: String, evidence: String): Unit =
      record(tool, "result", reason, Some(evidence))
  }

  def repairC(source: GoalPhaseNativeRun.Session, frontier: InstanceRecord,
    controller: GoalPhaseOrderedProgression.State, candidate: Option[GoalPhaseNativeCandidate.Saved],
    validation: Option[GoalPhaseNativeValidation.Saved], repaired: Set[String], core: ActionCall.Core,
    declaration: GoalPhaseNativeRun.Declaration,
    fallback: => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult],
    after: org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult],
    remainingAfterMetals: Boolean = false, protectedPlanningPaths: Vector[String] = Vector.empty):
    Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
    def _fallback_(reason: String): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
      fallback.map(value => value.copy(message = "Scala diagnostic repair (" + reason + "). " + value.message))
    DeterministicRepair.stepContext(controller, candidate, validation) match {
      case None => _fallback_("no-bound-step-candidate-validation")
      case Some((step, selected, checked)) =>
        val request = GoalPhaseCompilePackage.validationSource(checked.record.identity.value, checked.payload).identity
        val tree = checked.payload.candidate.tree
        val allowPreparation = fallbackCheck(checked.payload).exists(check =>
          controller.resumeReservedCheckValidationC(checked.payload.candidate, step.identity, check).isSuccess) &&
          GoalPhaseNativeValidation.selectedChecksC(declaration, controller.plan, Some(step.identity),
            stepFixCheckSuppression = controller.stepFixCheckSuppression).toOption.contains(checked.payload.selected) &&
          !frontier.history.exists(entry => entry.revision.value > selected.record.revision.value &&
            entry.causation.value.startsWith(GoalPhaseToolchainValidationRecovery.metalsCause))
        val log = DiagnosticLog(core, declaration, frontier, step.identity, tree, request,
          frontier.revision.value.toString)
        def _retain_fallback_(reason: String, planning: Option[GoalPhaseRepairPlanningContinuation.Proof] = None,
          readOnlyDiscovery: Option[String] = None):
            Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
          (fallbackCheck(checked.payload), boundedObservation(reason, 1024), log.priorSkips) match {
            case (Some(check), Some(summary), Some(skips)) => for {
              adapter <- source.storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, _fallback_codec)
              payload = Fallback(step.identity, tree, checked.record.revision.value.toString, check, summary,
                skips, log.skips.size - skips.size, planning, readOnlyDiscovery)
              pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
              retained <- adapter.executeC(WorkflowMechanicalTransition.Intent(declaration.configuration,
                _fallback_reference(frontier), frontier, frontier.revision,
                GoalPhaseNativeRun.history(frontier, "phase.Repair", fallbackCause),
                TypedValue(_fallback_codec.typeIdentity, payload)), pure)(using core.executionContext)
              next <- GoalPhaseNativeRun.waitC(retained.receipt.next, "Scala diagnostic fallback retained", summary).flatMap(after)
            } yield next
            case _ => _fallback_(reason)
          }
        def _after_tools_(reason: String): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = {
          GoalPhaseRepairExecutionLog.reportLocalRepairFallback(step.identity, reason)
          _retain_fallback_(reason)
        }
        def _metals_outcome_(saved: Saved): String = {
          val value = saved.value
          val outcome = progressOutcome(value)
          val explanation = value.diagnostic.filter(_ =>
            outcome.exists(Set("no-action", "incompatible", "timed-out", "unavailable", "failed")))
            .flatMap(boundedObservation(_, 512))
            .map(" (" + _ + ")").getOrElse("")
          _metals + "=" + outcome.getOrElse("unknown") + explanation
        }
        def _current_discovery_input_(locator: CompilerLocator, material: CompilerMaterial): Consequence[Unit] = for {
          selected <- _compiler_discovery_evidence_c(core, checked.payload, locator.checkIdentity, material)
          _ <- selected match {
            case Some((evidence, _)) if _scoped_compiler_evidence(evidence) =>
              WorkspaceId.parseC(evidence.workspaceId).flatMap(id => SbtCompilerEvidence.verifyWorkspaceC(core.executionContext, id, evidence))
            case _ => Consequence.unit
          }
        } yield ()
        def _refresh_needed_(reason: String): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] =
          GoalPhaseNativeRun.waitC(frontier, "Compiler input requires current validation",
            "Keep the original diagnostic. Refresh its affected check before repair: " +
              boundedObservation(reason, 512).getOrElse("candidate inputs could not be re-observed"))
        DeterministicRepair.compilerEligibility(checked.payload) match {
          case Left(reason) =>
            if (retainedPrefix(selected.record, checked.record) && retainedPrefix(checked.record, frontier))
              log.skipMetals(reason)
            _after_tools_(reason)
          case Right(_) if repaired.contains(step.identity) && !remainingAfterMetals =>
            log.skipMetals("local-correction-already-evaluated")
            _retain_fallback_("local-correction-already-evaluated")
          case Right(locators) => attemptsSinceC(source, core, frontier, checked.record, step.identity, tree,
            checked.record.revision.value.toString + ":" + locators.head.checkIdentity).flatMap { attempts =>
          attempts.lastOption match {
            case Some(saved) if saved.record == frontier && readOnlyDiscoveryReference(saved.value, checked).nonEmpty => for {
              discovery <- saved.value.discovery.map(Consequence.success)
                .getOrElse(GoalPhaseNativeRun.invalid("Retained BSP discovery evidence absent"))
              locator <- saved.value.diagnosticOrdinal.flatMap(ordinal => locators.lift(ordinal - 1))
                .map(Consequence.success).getOrElse(GoalPhaseNativeRun.invalid("Retained BSP discovery has no matching compiler diagnostic"))
              admitted <- DeterministicRepair.compilerMaterialEligibilityC(source, declaration, core, frontier,
                selected, checked, step.ownedPaths.toSet, locator)
              material <- admitted.fold(reason => GoalPhaseNativeRun.invalid("Retained BSP discovery cannot continue: " + reason),
                Consequence.success)
              _ <- if (_matches_discovery_source(discovery, material)) Consequence.unit
                else GoalPhaseNativeRun.invalid("Retained BSP discovery crosses its compiler source or workspace")
              status <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.Status).flatMap(_.valueC)
              dirty = status.map(value => RepositorySyncManagedGitObservation.DirtyPath(
                value.indexCode, value.worktreeCode, value.path.value, value.renamedFrom.map(_.value)))
              _ <- if (GoalPhaseNativeCandidateBoundary.scopedDirty(dirty, step.ownedPaths, true)) Consequence.unit
                else GoalPhaseNativeRun.invalid("Retained BSP discovery cannot continue: staged worktree scope changed")
              result <- _current_discovery_input_(locator, material) match {
                case Consequence.Failure(reason) => _refresh_needed_(reason.show)
                case Consequence.Success(_) =>
                  val reference = readOnlyDiscoveryReference(saved.value, checked)
                  val reason = "Read-only BSP discovery exited before any repair could be applied; original UNKNOWN retained"
                  log.record(_metals, "skip", reason, reference)
                  log.record(_scalafix, "skip", "Continue repair after the retained BSP discovery without rerunning diagnostic tools", reference)
                  _retain_fallback_(reason, readOnlyDiscovery = reference)
              }
            } yield result
            case Some(saved) if saved.record == frontier &&
                (knownDiscoveryStopBeforeEdit(saved.value) || _preparation_nonstart(saved.value)) => for {
              locator <- saved.value.diagnosticOrdinal.flatMap(ordinal => locators.lift(ordinal - 1))
                .map(Consequence.success).getOrElse(GoalPhaseNativeRun.invalid("Retained BSP refusal has no matching compiler diagnostic"))
              admitted <- DeterministicRepair.compilerMaterialEligibilityC(source, declaration, core, frontier,
                selected, checked, step.ownedPaths.toSet, locator)
              result <- admitted match {
                case Left(reason) => _refresh_needed_(reason)
                case Right(material) => _current_discovery_input_(locator, material) match {
                  case Consequence.Failure(reason) => _refresh_needed_(reason.show)
                  case Consequence.Success(_) if saved.value.discovery.forall(_matches_discovery_source(_, material)) =>
                    val reason = _metals_outcome_(saved)
                    val reference = _reference(saved.value.session, saved.value.sourceRevision, "result").identity
                    log.record(_metals, "skip", reason, Some(reference))
                    _after_tools_(reason)
                  case Consequence.Success(_) =>
                    GoalPhaseNativeRun.invalid("Retained BSP refusal crosses its compiler source or workspace")
                }
              }
            } yield result
            case Some(saved) if saved.value.outcome.contains("completed") && java.util.Objects.equals(saved.record, frontier) => for {
              proposal <- saved.value.proposal.map(Consequence.success).getOrElse(GoalPhaseNativeRun.invalid("Scala diagnostic proposal absent"))
              observed = verifiedApplied(saved.value)
              materials <- _materials_c(source, declaration, core, frontier, selected, checked, step.ownedPaths.toSet, locators, log, observed)
              _ <- if (materials.exists { case (ordinal, current) => saved.value.diagnosticOrdinal.forall(_ == ordinal) &&
                  java.util.Objects.equals(current.document.text, proposal.expected) && java.util.Objects.equals(current.path, proposal.path) &&
                  java.util.Objects.equals(current.workspace, proposal.workspace) && renderRetainedProposal(current, saved.value).contains(proposal.patched) })
                Consequence.unit else GoalPhaseNativeRun.invalid("Scala diagnostic proposal is no longer bound to its staged source")
              applied <- DeterministicRepair.applyC(source, declaration, core, frontier,
                proposal.copy(sourceRevision = frontier.revision.value.toString), step.ownedPaths.toSet,
                Option.when(observed.nonEmpty)(saved.value))
              _ = _log_adoption(log, saved, applied)
              title = if (saved.value.tool.isEmpty) "Metals correction observed" else "Scalafix diagnostic correction observed"
              result <- GoalPhaseNativeRun.waitC(applied.record, title, "Continue with normal candidate inspection and validation.").flatMap(after)
            } yield result
            case Some(saved) if legacySnapshotNonStart(saved.value) && java.util.Objects.equals(saved.record, frontier) => for {
              ordinal <- saved.value.diagnosticOrdinal.filter(value => locators.lift(value - 1).nonEmpty)
                .map(Consequence.success).getOrElse(GoalPhaseNativeRun.invalid("Retained Metals non-start has no matching compiler diagnostic"))
              planning <- GoalPhaseRepairPlanningContinuation.captureC(declaration, core, selected, checked,
                step, protectedPlanningPaths)
              materials <- _materials_c(source, declaration, core, frontier, selected, checked, step.ownedPaths.toSet,
                locators, log, requiredordinal = Some(ordinal), planning = planning)
              status <- WorkflowManagedProcessExecution.executeGitC(core, GitOperation.Status).flatMap(_.valueC)
              dirty = status.map(value => RepositorySyncManagedGitObservation.DirtyPath(
                value.indexCode, value.worktreeCode, value.path.value, value.renamedFrom.map(_.value)))
              _ <- if (GoalPhaseNativeCandidateBoundary.scopedDirty(dirty, step.ownedPaths, true)) Consequence.unit
                else GoalPhaseNativeRun.invalid("Retained Metals non-start cannot continue: staged worktree scope changed")
              evidence = _reference(frontier.identity.value, saved.value.sourceRevision, "result").identity
              _ = log.record(_metals, "skip", "bsp-workspace-bind-not-started: " + evidence + " " + _legacy_snapshot_non_start, Some(evidence))
              result <- planning match {
                case Some(proof) =>
                  val reason = "planning commits preserved the staged Step; the failed check remains bound to its original tree"
                  log.record(_scalafix, "skip", reason, Some(evidence))
                  _retain_fallback_(reason, Some(proof))
                case None => _after_tools_(attempts.map(_metals_outcome_).mkString(", "))
              }
            } yield result
            case Some(saved) if saved.value.outcome.forall(_ == "unknown") =>
              GoalPhaseNativeRun.waitC(saved.record, "Scala diagnostic attempt pending",
                "The retained tool effect is unknown. Collect its outcome before selecting another route.")
            case Some(saved) if saved.value.tool.nonEmpty || saved.value.outcome.contains("completed") =>
              _after_tools_(attempts.map(result => if (result.value.tool.isEmpty) _metals_outcome_(result)
                else _scalafix + "=" + result.value.outcome.getOrElse("unknown")).mkString(", "))
            case previous => for {
              materials <- _materials_c(source, declaration, core, frontier, selected, checked, step.ownedPaths.toSet,
                locators, log, rejectChangedInput = true)
              required = _metals_required(core, materials.headOption.map(_._2.workspace))
              stopped = previous.filter(saved => required && notWorking(saved.value))
              _ <- if (attempts.count(saved => notWorking(saved.value)) >= _retry_limit && stopped.nonEmpty)
                _metals_not_working(stopped.flatMap(_.value.diagnostic).getOrElse("the retry limit is reached")) else Consequence.unit
              metals = materials.find { case (ordinal, _) => previous.forall(saved =>
                saved.value.diagnosticOrdinal.exists(last => last < ordinal || last == ordinal && stopped.nonEmpty) &&
                  (_other_metals_diagnostic(saved.value) || stopped.nonEmpty)) }
              result <- if (materials.isEmpty) {
                if (previous.isEmpty && !remainingAfterMetals) log.skipMetals("no-admitted-compiler-material")
                _after_tools_("no-admitted-compiler-material")
              } else if (metals.nonEmpty) {
                val (ordinal, material) = metals.get
                log.record(_metals, "candidate", "concrete-compiler-diagnostic", Some(request))
                val policy = policyC(core, material.workspace)
                discoveryOptInC(core, material.workspace).flatMap { optedIn =>
                val missing = if (optedIn) Consequence.success(Option.empty[String]) else
                  policy.toOption.filter(value => value.enabled && value.serverIdentity.forall(_ == serverIdentity))
                    .fold(Consequence.success(Option.empty[String]))(_ => _missing_executable_c(log, _metals, capability))
                missing.flatMap {
                  case Some(executable) if required => _metals_not_working(executable + " is not on the PATH")
                  case Some(executable) => _after_tools_(_metals + "=unavailable (" + executable + " is not on the PATH)")
                  case None => (if (optedIn) originatingCheckKind(checked.payload, locators(ordinal - 1).checkIdentity) match {
                    case Some(kind) => _discover_c(source, declaration, core, frontier, step.identity, material, ordinal,
                      request, kind, checked.payload, locators(ordinal - 1).checkIdentity, policy, log, allowPreparation)
                    case None => GoalPhaseNativeRun.invalid("BSP discovery lacks its originating compiler check")
                  }
                    else _execute_c(source, declaration, core, frontier, step.identity, material, ordinal, request, policy)).flatMap(saved =>
                    if (required && notWorking(saved.value) && !knownDiscoveryStopBeforeEdit(saved.value) &&
                        saved.value.preparation.isEmpty) _metals_not_working(saved.value.diagnostic.getOrElse(
                      saved.value.outcome.getOrElse("no result")))
                    else
                    GoalPhaseNativeRun.waitC(saved.record, "Metals attempt retained", "Continue using the actual bounded process outcome.").flatMap(after))
                }
                }
              } else _after_tools_(if (attempts.isEmpty) "no-further-metals-diagnostic" else attempts.map(_metals_outcome_).mkString(", "))
            } yield result
          }
          }
        }
    }
  }

  private val _retry_limit = 64
  private val _not_working_outcomes = Set("unavailable", "incompatible", "failed")

  /** A bounded discovery failure before Apply may hand the same failed check to ordinary repair. */
  private[admission] def knownDiscoveryStopBeforeEdit(attempt: Attempt): Boolean =
    attempt.diagnosticOrdinal.nonEmpty && attempt.tool.isEmpty && attempt.application.isEmpty &&
      attempt.process.isEmpty && attempt.proposal.isEmpty && attempt.scalafix.isEmpty &&
      (attempt.outcome.contains("unavailable") && attempt.discovery.isEmpty && attempt.diagnostic.exists(value =>
        value.startsWith("bsp-workspace-bind-not-started:") || value.startsWith("bsp-discovery-admission-rejected:")) ||
        attempt.outcome.exists(Set("unavailable", "failed", "incompatible", "timed-out")) &&
          attempt.discovery.exists(value => !value.bound && value.sourceCandidateMembership.contains(true) &&
            value.receiptBinding.contains("unavailable") &&
            (value.confirmedNonStart.contains(true) && value.terminations.isEmpty ||
              value.terminations.nonEmpty && !value.terminations.contains("TerminationUnconfirmed"))))

  /** What CNCF reports when Metals answered for this source, but the answer cannot be applied. */
  private val _answer_reasons = Set("command-only-actions-not-executed", "unselected-edit-source",
    "edit-outside-authorized-paths", "resource-operation-not-admitted", "stale-diagnostic-version",
    "diagnostic-not-current-or-ambiguous", "unsupported-edit-shape", "invalid-edit-changes", "missing-edit-document",
    "stale-edit-version", "invalid-text-edits", "missing-edit-range", "invalid-or-overlapping-text-edits",
    "invalid-edited-source", "invalid-code-actions", "code-action-count-limit", "source-input-limit",
    "source-changed-before-apply")

  /** A result about one source is no failure of the tool: a timeout, an answer that
    * cannot be applied, or a source without a single build target. */
  private[admission] def notWorking(attempt: Attempt): Boolean =
    attempt.tool.isEmpty && progressOutcome(attempt).exists(_not_working_outcomes) &&
      !attempt.application.exists(evidence => _answer_reasons(evidence.reason)) &&
      !attempt.discovery.exists(evidence => Set("Absent", "Ambiguous")(evidence.disposition))

  /** A project with a `project.yaml` uses Metals unless it switches it off. A
    * project without that file selected no tool, so there Metals is optional. */
  private def _metals_required(core: ActionCall.Core, workspace: Option[String]): Boolean =
    workspace.exists(value => _project_text_c(core, value).toOption.exists(text =>
      text.nonEmpty && WorkflowProjectDeclaration.metalsTextC(text).toOption.exists(_.enabled)))

  private def _metals_not_working[A](reason: String): Consequence[A] =
    Consequence.configurationInvalid("Metals is switched on but does not work: " +
      boundedObservation(reason, 1024).getOrElse("no reason was reported") +
      ". Repair it and advance again, or set validation.metals.enabled to false in project.yaml.")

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

  private def _materials_c(source: GoalPhaseNativeRun.Session, declaration: GoalPhaseNativeRun.Declaration,
    core: ActionCall.Core, frontier: InstanceRecord, candidate: GoalPhaseNativeCandidate.Saved,
    validation: GoalPhaseNativeValidation.Saved, owned: Set[String], locators: Vector[CompilerLocator], log: DiagnosticLog,
    observed: Option[Transaction] = None, requiredordinal: Option[Int] = None,
    planning: Option[GoalPhaseRepairPlanningContinuation.Proof] = None, rejectChangedInput: Boolean = false):
      Consequence[Vector[(Int, CompilerMaterial)]] = {
    if (locators.size > _diagnostic_limit) log.record(_metals, "diagnostic-excluded", "bounded-diagnostic-limit", Some(log.request))
    locators.take(_diagnostic_limit).zipWithIndex.foldLeft(Consequence.success(Vector.empty[(Int, CompilerMaterial)])) {
      case (previous, (locator, index)) =>
      previous.flatMap(materials =>
        DeterministicRepair.compilerMaterialEligibilityC(source, declaration, core, frontier, candidate, validation, owned, locator,
          observed.filter(t => declaration.target.root.resolve(t.path).toString == locator.path), planning)
          .flatMap {
            case Right(material) => Consequence.success(materials :+ (index + 1 -> material))
            case Left(reason) if requiredordinal.contains(index + 1) =>
              GoalPhaseNativeRun.invalid("Retained Metals non-start cannot verify its compiler diagnostic: " + reason)
            case Left(reason) if rejectChangedInput && DeterministicRepair.compilerInputChanged(reason) =>
              GoalPhaseNativeRun.invalid("Retained compiler input no longer applies to the current candidate: " + reason)
            case Left(reason) =>
              log.record(_metals, "diagnostic-excluded", reason, Some(log.request))
              Consequence.success(materials)
          })
    }
  }

  private[admission] def originatingCheckKind(payload: GoalPhaseNativeValidation.Payload, identity: String): Option[String] = {
    val matches = payload.receipts.zip(payload.selected).collect {
      case (receipt, check) if receipt.identity == identity && check.identity == identity => check.kind
    }
    matches match {
      case Vector(WorkflowSbtValidation.Kind.Compile) => Some("Compile")
      case Vector(WorkflowSbtValidation.Kind.TestCompile) => Some("TestCompile")
      case Vector(WorkflowSbtValidation.Kind.Test) => Some("Test")
      case Vector(WorkflowSbtValidation.Kind.TestOnly) => Some("TestOnly")
      case _ => None
    }
  }

  def fewerCompilerErrors(before: GoalPhaseNativeValidation.Payload, after: GoalPhaseNativeValidation.Payload): Boolean = {
    val earlier = DeterministicRepair.compilerLocators(before)
    val remaining = DeterministicRepair.compilerLocators(after)
    val prior = earlier.groupMapReduce(diagnosticIdentity)(_ => 1)(_ + _)
    before.selected == after.selected && remaining.nonEmpty && remaining.size < earlier.size &&
      remaining.groupMapReduce(diagnosticIdentity)(_ => 1)(_ + _).forall { case (identity, count) =>
        prior.get(identity).exists(_ >= count)
      }
  }

  private[admission] def diagnosticIdentity(value: CompilerLocator): (String, String, String) = {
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

  /** Routing hint only: the typed operation still performs CNCF admission. */
  private[admission] def discoveryOptInC(core: ActionCall.Core, workspace: String): Consequence[Boolean] =
    _tool_opt_in_c(core, workspace, "bsp-target-discovery")

  private def _tool_opt_in_c(core: ActionCall.Core, workspace: String, selected: String): Consequence[Boolean] =
    core.executionContext.resolvedParameters.get("textus.subsystem.process-execution.plan") match {
      case None => Consequence.success(false)
      case Some(parameter) => parameter.value match {
        case ConfigurationValue.StringValue(text) if text.length <= 4194304 =>
          io.circe.jawn.JawnParser(allowDuplicateKeys = false).parse(text).toOption match {
            case Some(json) => json.hcursor.get[String]("schema").toOption match {
              case Some("cncf.runtime-process-execution.v10" | "cncf.runtime-process-execution.v11") =>
                json.hcursor.get[Vector[Json]]("scalaToolPrograms").toOption match {
                  case Some(rows) if rows.size <= 1024 =>
                    val triples = rows.map(row => for {
                      target <- row.hcursor.get[String]("target").toOption
                      profile <- row.hcursor.get[String]("profile").toOption
                      operation <- row.hcursor.get[String]("operation").toOption
                    } yield (target, profile, operation))
                    if (triples.exists(_.isEmpty)) GoalPhaseNativeRun.invalid("Malformed Scala tool routing declarations")
                    else triples.flatten.count(_ == ((workspace, "local", selected))) match {
                      case 0 => Consequence.success(false)
                      case 1 => Consequence.success(true)
                      case _ => GoalPhaseNativeRun.invalid("Ambiguous Scala tool routing declarations for " + selected)
                    }
                  case _ => GoalPhaseNativeRun.invalid("Malformed Scala tool routing array")
                }
              case Some(schema) if Set("cncf.runtime-process-execution.v1", "cncf.runtime-process-execution.v2",
                  "cncf.runtime-process-execution.v3", "cncf.runtime-process-execution.v4", "cncf.runtime-process-execution.v5",
                  "cncf.runtime-process-execution.v6", "cncf.runtime-process-execution.v7", "cncf.runtime-process-execution.v8",
                  "cncf.runtime-process-execution.v9").contains(schema) => Consequence.success(false)
              case _ => GoalPhaseNativeRun.invalid("Unsupported process plan routing schema")
            }
            case None => GoalPhaseNativeRun.invalid("Malformed process plan routing JSON")
          }
        case _ => GoalPhaseNativeRun.invalid("Invalid process plan routing value")
      }
    }

  private enum DiscoveryAttempt {
    case NotStarted(reason: Conclusion)
    case Uncertain(reason: Conclusion)
    case Returned(attempt: ScalaToolExecutionAttempt)
  }

  private final class DiscoveryExecution(val core: ActionCall.Core) extends ProcedureActionCall {
    def run(material: CompilerMaterial, validation: GoalPhaseNativeValidation.Payload, check: String,
      workspace: WorkspaceId, source: WorkspaceRelativePath): DiscoveryAttempt = {
      val target = ScalaToolWorkspaceTarget(workspace, material.candidate)
      val bound = _compiler_discovery_evidence_c(core, validation, check, material).flatMap {
        case Some((evidence, process)) if _scoped_compiler_evidence(evidence) =>
          executeProgram(scala_tool_bind(target, evidence, process))
        case _ => GoalPhaseNativeRun.invalid("No authoritative failed compiler configuration with resolved output scope")
      }
      bound match {
        case Consequence.Failure(reason) => DiscoveryAttempt.NotStarted(reason)
        case Consequence.Success(binding) =>
          executeProgram(scala_bsp_target_discovery_attempt(ScalaToolBspDiscoveryTarget(binding, "local", source))) match {
            case Consequence.Success(attempt) => DiscoveryAttempt.Returned(attempt)
            case Consequence.Failure(reason) => DiscoveryAttempt.Uncertain(reason)
          }
      }
    }
    def execute(): Consequence[org.goldenport.protocol.operation.OperationResponse] =
      Consequence.stateConflict("Scala BSP discovery is not a public Operation")
  }

  private final class ApplicationExecution(val core: ActionCall.Core) extends ProcedureActionCall {
    def runC(target: ScalaToolApplyTarget): Consequence[ScalaToolExecutionAttempt] =
      executeProgram(metals_apply_attempt(target))
    def prepareC(workspace: ScalaToolWorkspaceTarget): Consequence[MetalsPreparationResult] = for {
      reference <- executeProgram(scala_tool_bind(workspace))
      result <- executeProgram(metals_prepare(MetalsPreparationTarget(reference, "local")))
    } yield result
    def execute(): Consequence[org.goldenport.protocol.operation.OperationResponse] =
      Consequence.stateConflict("Scala Metals application is not a public Operation")
  }

  val capability = "sm-workflow-metals"
  val serverIdentity = "scala-metals-1-5-3"
  val intentCause = "ordered-scala-metals:intent"
  private val _result_cause = "ordered-scala-metals:result"
  private val _max_bytes = 1048576
  private val _discovery_failure_limit = 4096

  final case class Observation(termination: String, program: String, elapsedMillis: Long,
    stdout: String, stderr: String, truncated: Boolean)
  final case class DiagnosticTool(name: String, inputHash: String, engine: String, program: Option[String])
  final case class DiscoveryTarget(uri: String, name: String, sourceSet: String, scalaVersion: String,
    compilerOptions: Vector[String], classpath: Vector[String])
  final case class DiscoveryEvidence(validationReference: String, validationRequest: String, checkKind: String, candidate: String,
    workspace: String, inventorySha256: String, disposition: String, reason: String, source: String,
    sourceUri: String, sourceSha256: String, targets: Vector[DiscoveryTarget], terminations: Vector[String], bound: Boolean,
    sourceCandidateMembership: Option[Boolean] = None, receiptBinding: Option[String] = None,
    workspaceComparisonFailure: Option[String] = None, protocolFailure: Option[String] = None,
    confirmedNonStart: Option[Boolean] = None)
  final case class DirectEdit(path: String, sourceSha256: String, range: Range, replacement: String)
  final case class DirectAction(title: String, kind: Option[String], edits: Vector[DirectEdit])
  final case class FileEffect(path: String, originalBase64: Option[String], originalSha256: Option[String],
    postSha256: Option[String], appliedDiff: String)
  final case class UnobservedFile(path: String, originalBase64: String, originalSha256: String)
  final case class DirectInput(workspace: String, candidate: String, root: String, inventorySha256: String,
    source: String, sourceUri: String, sourceSha256: String, target: DiscoveryTarget)
  /** Serializable observations never reconstruct CNCF's opaque receipt or grant. */
  final case class ApplicationEvidence(diagnostic: DeterministicRepair.Diagnostic, policy: ScalaMetalsRepair.Policy, actions: Vector[DirectAction],
    changes: Vector[FileEffect], unobserved: Vector[UnobservedFile], complete: Boolean,
    disposition: String, reason: String, input: Option[DirectInput], processes: Vector[Observation],
    protocolFailure: Option[String], alreadyApplied: Boolean)
  final case class ScalafixSemantic(path: String, sha256: String, targetRoot: String,
    documentUri: String, sourceMd5: String)
  final case class ScalafixInvocation(rule: String, scalaVersion: String, compilerOptions: Vector[String],
    classpath: Vector[String], semanticdb: Option[ScalafixSemantic], termination: String)
  final case class ScalafixApplication(diagnostic: DeterministicRepair.Diagnostic, rule: String,
    changes: Vector[FileEffect], unobserved: Vector[UnobservedFile], complete: Boolean,
    disposition: String, reason: String, input: Option[DirectInput], invocation: Option[ScalafixInvocation],
    files: Vector[(String, String, Option[String])], processes: Vector[Observation],
    protocolFailure: Option[String], alreadyApplied: Boolean, engineVersion: Option[String] = None)
  final case class Preparation(disposition: String, reason: String, created: Vector[(String, String)],
    termination: Option[String], inputs: Vector[(String, String)], createdDirectories: Vector[String],
    unconfirmedPaths: Vector[String], conclusion: Option[String])

  final case class Attempt(session: String, sourceRevision: String, step: String, candidate: String,
    validationReference: String, outcome: Option[String], diagnostic: Option[String],
    proposal: Option[Transaction], process: Option[Observation], tool: Option[DiagnosticTool] = None,
    diagnosticOrdinal: Option[Int] = None, discovery: Option[DiscoveryEvidence] = None,
    application: Option[ApplicationEvidence] = None, scalafix: Option[ScalafixApplication] = None,
    priorSkips: Option[Vector[ToolSkip]] = None, preparation: Option[Preparation] = None)
  final case class Saved(record: InstanceRecord, value: Attempt)
  private given Encoder[Observation] = deriveEncoder
  private given Decoder[Observation] = deriveDecoder
  private given Encoder[DiagnosticTool] = deriveEncoder
  private given Decoder[DiagnosticTool] = deriveDecoder
  private given Encoder[DiscoveryTarget] = deriveEncoder
  private given Decoder[DiscoveryTarget] = deriveDecoder
  private given Encoder[DiscoveryEvidence] = deriveEncoder[DiscoveryEvidence].mapJsonObject(fields =>
    fields.filter { case (key, value) =>
      !(Set("sourceCandidateMembership", "receiptBinding", "workspaceComparisonFailure", "protocolFailure", "confirmedNonStart")(key) && value.isNull)
    })
  private given Decoder[DiscoveryEvidence] = deriveDecoder
  private given Encoder[Position] = deriveEncoder
  private given Decoder[Position] = deriveDecoder
  private given Encoder[Range] = deriveEncoder
  private given Decoder[Range] = deriveDecoder
  private given Encoder[DeterministicRepair.Diagnostic] = deriveEncoder
  private given Decoder[DeterministicRepair.Diagnostic] = deriveDecoder
  private given Encoder[DirectEdit] = deriveEncoder
  private given Decoder[DirectEdit] = deriveDecoder
  private given Encoder[DirectAction] = deriveEncoder
  private given Decoder[DirectAction] = deriveDecoder
  private given Encoder[FileEffect] = deriveEncoder
  private given Decoder[FileEffect] = deriveDecoder
  private given Encoder[UnobservedFile] = deriveEncoder
  private given Decoder[UnobservedFile] = deriveDecoder
  private given Encoder[DirectInput] = deriveEncoder
  private given Decoder[DirectInput] = deriveDecoder
  private given Encoder[ScalaMetalsRepair.Policy] = deriveEncoder
  private given Decoder[ScalaMetalsRepair.Policy] = deriveDecoder
  private given Encoder[ApplicationEvidence] = deriveEncoder
  private given Decoder[ApplicationEvidence] = deriveDecoder
  private given Encoder[ScalafixSemantic] = deriveEncoder
  private given Decoder[ScalafixSemantic] = deriveDecoder
  private given Encoder[ScalafixInvocation] = deriveEncoder
  private given Decoder[ScalafixInvocation] = deriveDecoder
  private given Encoder[ScalafixApplication] = deriveEncoder
  private given Decoder[ScalafixApplication] = deriveDecoder
  private given Encoder[Preparation] = deriveEncoder
  private given Decoder[Preparation] = deriveDecoder
  private given Encoder[Attempt] = deriveEncoder[Attempt].mapJson(_.mapObject(fields =>
    fields.filter { case (key, value) =>
      !(Set("tool", "diagnosticOrdinal", "discovery", "application", "scalafix", "priorSkips", "preparation")(key) && value.isNull)
    }))
  private given Decoder[Attempt] = deriveDecoder

  val codec: WorkflowResultJsonV1.PayloadCodec[Attempt] = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "ScalaMetalsAttempt"
    def encode(value: Attempt): Json = Json.obj("schemaVersion" -> Json.fromString(
      if (value.preparation.nonEmpty) "sm-workflow.scala-metals-attempt.v9"
      else if (value.priorSkips.nonEmpty) "sm-workflow.scala-diagnostic-tool-attempt.v8"
      else if (value.scalafix.nonEmpty || value.tool.exists(_.name == "scalafix-project-aware")) "sm-workflow.scala-diagnostic-tool-attempt.v7"
      else if (value.application.nonEmpty) "sm-workflow.scala-metals-attempt.v6"
      else if (value.discovery.exists(_.receiptBinding.nonEmpty)) "sm-workflow.scala-metals-attempt.v5"
      else if (value.discovery.nonEmpty) "sm-workflow.scala-metals-attempt.v4"
      else if (value.diagnosticOrdinal.nonEmpty) "sm-workflow.scala-metals-attempt.v3"
      else if (value.tool.isEmpty) "sm-workflow.scala-metals-attempt.v1" else "sm-workflow.scala-diagnostic-tool-attempt.v2"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, Attempt] = for {
      result <- value.hcursor.get[Attempt]("payload").left.map(_.message)
      _ <- Either.cond(encode(result) == value && Vector(result.session, result.step, result.validationReference)
        .forall(text => text.nonEmpty && text.length <= 4096 && !text.exists(_.isControl)) &&
        result.sourceRevision.toLongOption.exists(_ > 0) && GitObjectId.parseC(result.candidate).isSuccess &&
        result.priorSkips.forall(skips => result.tool.nonEmpty && _valid_skips(skips)) &&
        result.diagnosticOrdinal.forall(ordinal => ordinal > 0 && ordinal <= _diagnostic_limit) &&
        result.outcome.forall(Set("completed", "disabled", "unavailable", "timed-out", "incompatible", "no-action", "unknown", "ambiguous", "advisory", "failed")) &&
        result.preparation.forall(value => _valid_preparation(result, value)) &&
        result.outcome.contains("completed") == result.proposal.nonEmpty &&
        result.proposal.forall(p => validTransaction(p) && p.session == result.session && p.candidate == result.candidate &&
          p.sourceRevision == result.sourceRevision && p.validationReference == result.validationReference) &&
        result.diagnostic.forall(_.length <= 4096) && result.process.forall(p => p.stdout.getBytes(UTF_8).length <= _max_bytes &&
          p.stderr.getBytes(UTF_8).length <= 65536 && p.elapsedMillis >= 0) &&
        result.discovery.forall(d => d.asJson.noSpaces.getBytes(UTF_8).length <= _max_bytes &&
          d.validationReference == result.validationReference && d.candidate == result.candidate &&
          d.validationRequest.nonEmpty && d.validationRequest.length <= 4096 && !d.validationRequest.exists(_.isControl) &&
          Set("Compile", "TestCompile", "Test", "TestOnly")(d.checkKind) &&
          d.inventorySha256.matches("[0-9a-f]{64}") && d.sourceSha256.matches("[0-9a-f]{64}") &&
          d.targets.size <= 512 && d.terminations.size <= 16 && result.outcome.nonEmpty &&
          d.workspaceComparisonFailure.forall(text => boundedObservation(text, _discovery_failure_limit).contains(text)) &&
          d.protocolFailure.forall(text => boundedObservation(text, _discovery_failure_limit).contains(text)) &&
          d.confirmedNonStart.forall(value => value && d.terminations.isEmpty && !d.bound &&
            d.receiptBinding.contains("unavailable") && result.outcome.exists(Set("unavailable", "unknown"))) &&
          ((d.receiptBinding.isEmpty && d.sourceCandidateMembership.isEmpty) ||
            (d.receiptBinding.contains("unavailable") && d.sourceCandidateMembership.nonEmpty && !d.bound &&
              !result.outcome.contains("no-action")) ||
            (d.receiptBinding.contains("verified") && d.sourceCandidateMembership.contains(true) && d.bound &&
              (result.outcome.contains("no-action") || result.application.nonEmpty ||
                result.tool.nonEmpty || result.preparation.nonEmpty)))) &&
        result.application.forall(a => result.tool.isEmpty && result.diagnosticOrdinal.nonEmpty &&
          result.discovery.exists(d => d.bound && d.receiptBinding.contains("verified")) &&
          a.processes.size <= 16 && a.processes.forall(p => p.elapsedMillis >= 0 &&
            p.stdout.getBytes(UTF_8).length <= _max_bytes && p.stderr.getBytes(UTF_8).length <= 65536) &&
          a.actions.size <= 256 && a.actions.forall(_.edits.size <= 256) &&
          a.changes.map(_.path).distinct.size == a.changes.size &&
          a.changes.forall(e => e.originalBase64.forall(text => scala.util.Try(java.util.Base64.getDecoder.decode(text)).toOption
            .exists(bytes => e.originalSha256.contains(_hash(bytes.toVector)))) &&
            e.originalSha256.forall(_.matches("[0-9a-f]{64}")) && e.postSha256.forall(_.matches("[0-9a-f]{64}"))) &&
          a.unobserved.forall(e => scala.util.Try(java.util.Base64.getDecoder.decode(e.originalBase64)).toOption
            .exists(bytes => e.originalSha256 == _hash(bytes.toVector))) &&
          (result.outcome.contains("completed") == a.alreadyApplied) &&
          (!a.alreadyApplied || result.proposal.exists(p => _direct_render(p, result).contains(p.patched)))) &&
        (result.outcome.nonEmpty || (result.proposal.isEmpty && result.diagnostic.isEmpty && result.process.isEmpty)) &&
        result.scalafix.forall(a => result.application.isEmpty && result.process.isEmpty &&
          result.tool.exists(_.name == "scalafix-project-aware") && result.diagnosticOrdinal.nonEmpty &&
          result.discovery.exists(d => d.bound && d.receiptBinding.contains("verified")) &&
          a.asJson.noSpaces.getBytes(UTF_8).length <= 4 * _max_bytes && a.rule == "RemoveUnused" &&
          a.processes.size <= 16 && a.processes.forall(p => p.elapsedMillis >= 0 &&
            p.stdout.getBytes(UTF_8).length <= _max_bytes && p.stderr.getBytes(UTF_8).length <= 65536) &&
          a.changes.size <= 1 && a.unobserved.size <= 1 &&
          (a.alreadyApplied == result.outcome.contains("completed")) &&
          (!a.alreadyApplied || result.proposal.exists(p => _direct_render(p, result).contains(p.patched)))) &&
        result.tool.forall(tool => (if (tool.name == "scalafix-project-aware") result.process.isEmpty &&
          result.application.isEmpty && result.diagnosticOrdinal.nonEmpty &&
          tool.inputHash.isEmpty && tool.engine.isEmpty && tool.program.isEmpty
        else tool.name == "scalafix-procedure-syntax" && result.process.isEmpty &&
          (result.outcome.isEmpty && tool.inputHash.isEmpty && tool.engine.isEmpty && tool.program.isEmpty ||
            result.outcome.nonEmpty && ((!result.outcome.contains("completed") && tool.inputHash.isEmpty && tool.engine.isEmpty && tool.program.isEmpty) ||
              (tool.inputHash.matches("[0-9a-f]{64}") &&
              (tool.engine == "0.12.1" || tool.engine == "unreported" && tool.program.forall(_ == WorkflowScalaToolProcess.packagedScalafixProgram)) &&
              tool.program.forall(program => program.nonEmpty && program.length <= 256 && !program.exists(_.isControl)) &&
              (!result.outcome.contains("completed") || tool.program.nonEmpty)))))),
        (), "invalid retained Metals attempt")
    } yield result
  }

  private def _reference(source: InstanceRecord, kind: String): WorkflowMechanicalTransition.Reference =
    _reference(source.identity.value, source.revision.value.toString, kind)

  private def _reference(session: String, revision: String, kind: String): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(session + ":scala-metals:" + revision + ":" + kind, "1")

  private val _legacy_snapshot_non_start =
    "Conclusion(argument.invalid[argument:workspace;policy:scala-tool.execution.snapshot;expected:bounded regular project input without symlinks;actual:unavailable;source:ScalaToolExecution.scala[370,35]])"

  /** This v3 receipt predates the separation of workspace binding from BSP dispatch. */
  private[admission] def legacySnapshotNonStart(attempt: Attempt): Boolean =
    attempt.outcome.contains("unknown") && attempt.diagnostic.contains(_legacy_snapshot_non_start) &&
      attempt.diagnosticOrdinal.exists(ordinal => ordinal > 0 && ordinal <= _diagnostic_limit) &&
      attempt.process.isEmpty && attempt.discovery.isEmpty && attempt.application.isEmpty &&
      attempt.proposal.isEmpty && attempt.scalafix.isEmpty && attempt.tool.isEmpty && attempt.priorSkips.isEmpty

  private[admission] def progressOutcome(attempt: Attempt): Option[String] =
    if (legacySnapshotNonStart(attempt)) Some("unavailable") else attempt.outcome

  /** CNCF returned a terminal Discover observation. Apply requires a verified binding
    * and has its own effect evidence. Keep the original outcome when resuming.
    */
  private[admission] def readOnlyDiscoveryReference(attempt: Attempt, validation: GoalPhaseNativeValidation.Saved): Option[String] =
    for {
      discovery <- attempt.discovery
      ordinal <- attempt.diagnosticOrdinal
      locator <- compilerLocators(validation.payload).lift(ordinal - 1)
      if attempt.outcome.contains("unknown") && attempt.tool.isEmpty && attempt.process.isEmpty &&
        attempt.application.isEmpty && attempt.scalafix.isEmpty && attempt.proposal.isEmpty &&
        attempt.sourceRevision == validation.record.revision.value.toString &&
        attempt.validationReference == (attempt.sourceRevision + ":" + locator.checkIdentity) &&
        attempt.candidate == validation.payload.candidate.tree && discovery.candidate == attempt.candidate &&
        discovery.validationReference == attempt.validationReference &&
        discovery.validationRequest == GoalPhaseCompilePackage.validationSource(attempt.session, validation.payload).identity &&
        originatingCheckKind(validation.payload, locator.checkIdentity).contains(discovery.checkKind) &&
        discovery.disposition == "Stale" && discovery.reason == "stale-workspace-after-bsp-discovery" &&
        discovery.terminations == Vector("Exited(0)") && discovery.targets.isEmpty && !discovery.bound &&
        discovery.sourceCandidateMembership.contains(true) && discovery.receiptBinding.contains("unavailable")
    } yield _reference(attempt.session, attempt.sourceRevision, "result").identity

  private def _matches_discovery_source(discovery: DiscoveryEvidence, material: CompilerMaterial): Boolean =
    discovery.source == material.path && discovery.workspace == material.workspace &&
      discovery.validationReference == material.validationReference &&
      sameOrderedLocalClasspath(Vector(discovery.sourceUri), Vector(material.document.uri)) &&
      discovery.sourceSha256 == _hash(material.document.text.getBytes(UTF_8).toVector)

  private def _discovery_stop(initial: Attempt, outcome: String, stage: String, reason: Conclusion): Attempt =
    initial.copy(outcome = Some(outcome), diagnostic = boundedObservation(stage + ": " + reason.show, 4096))

  private def _discovery_failure(initial: Attempt, attempt: DiscoveryAttempt): Attempt = attempt match {
    case DiscoveryAttempt.NotStarted(reason) =>
      _discovery_stop(initial, "unavailable", "bsp-workspace-bind-not-started", reason)
    case DiscoveryAttempt.Uncertain(reason) =>
      _discovery_stop(initial, "unknown", "bsp-discovery-outcome-uncertain", reason)
    case DiscoveryAttempt.Returned(ScalaToolExecutionAttempt.Uncertain(_, _, reason)) =>
      _discovery_stop(initial, "unknown", "bsp-discovery-outcome-uncertain", reason)
    case _ => initial.copy(outcome = Some("unknown"), diagnostic = Some("BSP discovery returned an unexpected attempt"))
  }

  private def _log_discovery_result(log: DiagnosticLog, tool: String, source: InstanceRecord, result: Attempt): Unit = {
    val reason = result.outcome.getOrElse("unknown") + result.diagnostic.flatMap(boundedObservation(_, 512))
      .fold("")(": " + _)
    log.retainedResult(tool, reason, _reference(source, "result").identity)
  }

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
        _ <- if (value.copy(outcome = None, diagnostic = None, proposal = None, process = None, tool = initialtool, discovery = None, application = None, scalafix = None, preparation = None) == initial && value.outcome.nonEmpty)
          Consequence.unit else GoalPhaseNativeRun.invalid("Metals result crosses its intent")
        next <- GoalPhaseSourceHistoryRecovery._adjacent_c(session.current, intended, found.receipt.next, _result_cause)
      } yield Saved(next, value)
    }
  } yield saved

  def renderRetainedProposal(material: CompilerMaterial, attempt: Attempt): Option[String] =
    if (attempt.application.nonEmpty || attempt.scalafix.nonEmpty) attempt.proposal.filter(p => p.expected == material.document.text &&
      p.path == material.path && p.workspace == material.workspace && p.candidate == material.candidate &&
      p.validationReference == material.validationReference).flatMap { proposal =>
        _direct_render(proposal, attempt).filter(_ => (attempt.application.exists(_.diagnostic == material.diagnostic) || attempt.scalafix.exists(_.diagnostic == material.diagnostic)))
      }
    else if (attempt.tool.nonEmpty) ScalaLintRepair.procedureRendered(material)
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

  /** Resolve the bounded tool attempts for one failure in the existing history.
    * Attempts of a Scalafix stage occur only in older histories. */
  def attemptsSinceC(session: GoalPhaseNativeRun.Session, core: ActionCall.Core, frontier: InstanceRecord,
    validation: InstanceRecord, step: String, candidate: String, reference: String): Consequence[Vector[Saved]] = for {
    prefix <- GoalPhaseNativeHistory.prefixC(session.current, frontier.revision)
    _ <- if (java.util.Objects.equals(prefix, frontier) && java.util.Objects.equals(validation.identity, frontier.identity) &&
        validation.revision.value <= frontier.revision.value) Consequence.unit
      else GoalPhaseNativeRun.invalid("Scala diagnostic history crosses its validation frontier")
    intents = prefix.history.filter(entry => entry.revision.value > validation.revision.value &&
      java.util.Objects.equals(entry.causation.value, intentCause))
    _ <- if (intents.size <= 2 * _diagnostic_limit + 1 + _retry_limit) Consequence.unit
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
    attempt.outcome.exists(Set("no-action", "incompatible", "timed-out", "ambiguous", "advisory", "failed"))

  private def _hash(bytes: Vector[Byte]): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(bytes.toArray).map(byte => f"${byte & 0xff}%02x").mkString

  private def _target_evidence(target: ScalaToolBspTargetEvidence): DiscoveryTarget =
    DiscoveryTarget(target.buildTargetUri, target.displayName, target.sourceSet.toString,
      target.scalaVersion, target.compilerOptions, target.classpath)

  private def _process_evidence(result: ProcessExecutionResult): Observation = Observation(
    result.termination.toString, result.safeProgramIdentity, result.elapsedMillis,
    new String(result.stdout.content.toArray, UTF_8), new String(result.stderr.content.toArray, UTF_8),
    result.stdout.truncated || result.stderr.truncated)

  private def _effect_evidence(effect: ScalaToolFileEffect): FileEffect = FileEffect(effect.path.value,
    effect.originalBytes.map(bytes => java.util.Base64.getEncoder.encodeToString(bytes.toArray)),
    effect.originalSha256, effect.postSha256, effect.appliedDiff)

  private def _direct_diff(transaction: Transaction): String = {
    def _lines_(text: String, prefix: String): String = text.linesIterator.map(prefix + _ + "\n").mkString +
      (if (text.nonEmpty && !text.endsWith("\n")) "\\ No newline at end of file\n" else "")
    val before = transaction.expected.linesIterator.size
    val after = transaction.patched.linesIterator.size
    "--- a/" + transaction.path + "\n+++ b/" + transaction.path +
      s"\n@@ -${if (before == 0) 0 else 1},$before +${if (after == 0) 0 else 1},$after @@\n" +
      _lines_(transaction.expected, "-") + _lines_(transaction.patched, "+")
  }

  private def _scalafix_render(transaction: Transaction, attempt: Attempt): Option[String] = for {
    evidence <- attempt.scalafix
    discovery <- attempt.discovery if discovery.bound && discovery.receiptBinding.contains("verified") &&
      discovery.sourceCandidateMembership.contains(true) && discovery.targets.size == 1
    input <- evidence.input
    invocation <- evidence.invocation
    semantic <- invocation.semanticdb
    if evidence.complete && evidence.unobserved.isEmpty && evidence.protocolFailure.isEmpty &&
      evidence.disposition == "Proposed" && evidence.rule == "RemoveUnused" &&
      invocation.rule == evidence.rule && invocation.termination == "Exited(0)" &&
      invocation.scalaVersion == input.target.scalaVersion && invocation.compilerOptions == input.target.compilerOptions &&
      sameOrderedLocalClasspath(invocation.classpath, input.target.classpath) && semantic.sha256.matches("[0-9a-f]{64}") &&
      semantic.sourceMd5.equalsIgnoreCase(java.security.MessageDigest.getInstance("MD5")
        .digest(transaction.expected.getBytes(UTF_8)).map(b => f"${b & 255}%02x").mkString) &&
      semantic.documentUri == transaction.path &&
      scala.util.Try(java.nio.file.Path.of(input.root).resolve(semantic.path).normalize ==
        java.nio.file.Path.of(semantic.targetRoot).resolve("META-INF/semanticdb/" + transaction.path + ".semanticdb").normalize).getOrElse(false) &&
      evidence.processes.nonEmpty && evidence.processes.forall(p => p.termination == "Exited(0)" && !p.truncated) &&
      input.workspace == transaction.workspace && input.candidate == transaction.candidate &&
      input.inventorySha256 == discovery.inventorySha256 && input.source == transaction.path &&
      input.source == discovery.source && input.sourceUri == discovery.sourceUri &&
      input.sourceSha256 == discovery.sourceSha256 && input.target == discovery.targets.head &&
      scala.util.Try(java.nio.file.Path.of(java.net.URI.create(input.sourceUri)).normalize ==
        java.nio.file.Path.of(input.root).resolve(transaction.path).normalize).getOrElse(false) &&
      discovery.workspace == transaction.workspace && discovery.candidate == transaction.candidate &&
      discovery.validationReference == transaction.validationReference
    document = Document(input.sourceUri, transaction.candidate, 0, transaction.expected)
    material = CompilerMaterial(transaction.session, transaction.sourceRevision, transaction.candidate,
      transaction.validationReference, transaction.path, transaction.workspace, document, evidence.diagnostic)
    rendered <- ScalaLintRepair.unusedImportRendered(material)
    if rendered == transaction.patched && input.sourceSha256 == _hash(transaction.expected.getBytes(UTF_8).toVector) &&
      evidence.files == Vector((transaction.path, "changed", Some(transaction.patched)))
    effect <- evidence.changes match { case Vector(value) => Some(value); case _ => None }
    if effect.path == transaction.path && effect.originalBase64.contains(java.util.Base64.getEncoder
      .encodeToString(transaction.expected.getBytes(UTF_8))) && effect.originalSha256.contains(input.sourceSha256) &&
      effect.postSha256.contains(_hash(transaction.patched.getBytes(UTF_8).toVector)) && effect.appliedDiff == _direct_diff(transaction)
  } yield transaction.patched

  private def _scalafix_result(initial: Attempt, material: CompilerMaterial, evidence: ScalafixApplication): Attempt = {
    val proposal = ScalaLintRepair.unusedImportRendered(material).map(text => Transaction(material.session,
      initial.sourceRevision, material.candidate, material.validationReference, material.path, material.document.text, text, material.workspace))
      .filter(validTransaction)
    val candidate = initial.copy(scalafix = Some(evidence), proposal = proposal)
    val applied = proposal.exists(p => _scalafix_render(p, candidate).contains(p.patched))
    val outcome = if (applied) "completed"
      else if (!evidence.complete || evidence.changes.nonEmpty || evidence.unobserved.nonEmpty ||
        evidence.processes.exists(_.termination == "TerminationUnconfirmed")) "unknown"
      else if (evidence.processes.exists(_.termination == "TimedOut") || evidence.disposition == "TimedOut") "timed-out"
      else if (evidence.disposition == "Empty") "no-action"
      else if (evidence.disposition == "Unavailable" || evidence.disposition == "AdmissionRejected") "unavailable"
      else "failed"
    initial.copy(outcome = Some(outcome), proposal = Option.when(applied)(proposal.get),
      diagnostic = Some(evidence.reason.take(4096)), scalafix = Some(evidence.copy(alreadyApplied = applied)))
  }

  private def _scalafix_evidence(material: CompilerMaterial, result: ScalaToolExecutionResult): ScalafixApplication = {
    val input = result.directInputEvidence.map(e => DirectInput(e.workspace.workspaceId.value, e.workspace.candidate,
      e.workspaceRoot, e.workspaceDigest, e.source.path.value, e.sourceUri, e.source.sha256, _target_evidence(e.buildTarget)))
    val invocation = result.directInputEvidence.flatMap(_.scalafix).map(e => ScalafixInvocation(e.rule,
      e.dialect.scalaVersion, e.dialect.compilerOptions, e.classpath, e.semanticDb.map(m =>
        ScalafixSemantic(m.identity.path.value, m.identity.sha256, m.targetRoot, m.documentUri, m.sourceMd5)), e.termination.toString))
    val effects = result.effectReceipt
    ScalafixApplication(material.diagnostic, "RemoveUnused", effects.toVector.flatMap(_.changes.map(_effect_evidence)),
      effects.toVector.flatMap(_.unobservedFiles.map(e => UnobservedFile(e.path.value,
        java.util.Base64.getEncoder.encodeToString(e.originalBytes.toArray), e.originalSha256))),
      effects.exists(_.complete), result.observation.disposition.toString, result.observation.reason, input, invocation,
      result.observation.files.map(f => (f.path.value, f.disposition, f.proposedText)), result.processReceipts.map(_process_evidence),
      result.protocolFailure.map(_.show), alreadyApplied = false, engineVersion = result.observation.engineVersion)
  }

  /** The same source, candidate and compiler-receipt binding used by Metals
    * qualifies the semantic rule; CNCF independently verifies current metadata
    * and observes any effect on the actual development worktree. */
  private[admission] def discoverAndApplyScalafixC(core: ActionCall.Core, initial: Attempt, material: CompilerMaterial,
    validationRequest: String, checkKind: String, validation: GoalPhaseNativeValidation.Payload, checkIdentity: String,
    config: WorkflowScalaLintAction.Rewrite): Consequence[Attempt] = for {
    workspace <- WorkspaceId.parseC(material.workspace)
    path <- WorkspaceRelativePath.parseC(material.path)
    result <- new DiscoveryExecution(core).run(material, validation, checkIdentity, workspace, path) match {
      case DiscoveryAttempt.Returned(ScalaToolExecutionAttempt.Observed(discovered)) => discovered.targetDiscovery match {
        case Some(observation) =>
          val qualified = _discovery_result(initial, material, workspace, validationRequest, checkKind, observation,
            discovered.processReceipts, discovered.protocolFailure, false,
            compilerBspBinding(core, validation, checkIdentity, material, workspace, observation), discovered.workspaceComparisonFailure)
          (qualified.discovery.filter(_.bound), observation.selection) match {
            case (Some(_), Some(selection)) if ScalaLintRepair.unusedImportRendered(material).nonEmpty &&
                selection.evidence.scalaVersion == config.scalaVersion =>
              val scope = if (selection.evidence.sourceSet == ScalaToolSourceSet.Test) "test" else "compile"
              val metadata = config.semanticdbRoots.get(scope).toRight("semanticdb-root-unavailable").flatMap { root =>
                val relative = root + "/META-INF/semanticdb/" + material.path + ".semanticdb"
                val read = for {
                  file <- WorkspaceFilePath.parseC(relative)
                  bytes <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), file, FileRepresentation.Identity,
                    FileReadPolicy(ResourceReadLimits(16 * 1024 * 1024)))
                } yield bytes.bytes
                read.toOption.flatten.filter(_.nonEmpty).map(bytes => relative -> _hash(bytes)).toRight("semanticdb-unavailable")
              }
              metadata match {
                case Left(reason) => Consequence.success(qualified.copy(outcome = Some("unavailable"), diagnostic = Some(reason)))
                case Right((relative, digest)) => for {
                  metadatapath <- WorkspaceRelativePath.parseC(relative)
                  range = material.diagnostic.range
                  diagnostic = ScalaToolDiagnostic(ScalaToolRange(ScalaToolPosition(range.start.line, range.start.character),
                    ScalaToolPosition(range.end.line, range.end.character)), material.diagnostic.message)
                  target = ScalafixPreviewTarget(selection.target.workspace, selection.target.profile,
                    ScalaToolProjectSelection(path, selection.evidence.displayName, selection.evidence.sourceSet), diagnostic,
                    "RemoveUnused", Some(ScalaToolSemanticDb(metadatapath, digest)))
                  applied <- WorkflowScalaToolProcess.scalafixApplyC(core, ScalaToolApplyTarget(target, Vector(path))) match {
                    case Consequence.Success(ScalaToolExecutionAttempt.Observed(value)) =>
                      Consequence.success(_scalafix_result(qualified, material, _scalafix_evidence(material, value)))
                    case Consequence.Success(ScalaToolExecutionAttempt.AdmissionRejected(_, _, reason)) =>
                      Consequence.success(qualified.copy(outcome = Some("unavailable"), diagnostic = Some(reason.show.take(4096))))
                    case Consequence.Success(ScalaToolExecutionAttempt.UncertainEffects(_, _, reason, receipt, processes)) =>
                      Consequence.success(_scalafix_result(qualified, material, ScalafixApplication(material.diagnostic, "RemoveUnused",
                        receipt.changes.map(_effect_evidence), receipt.unobservedFiles.map(e => UnobservedFile(e.path.value,
                          java.util.Base64.getEncoder.encodeToString(e.originalBytes.toArray), e.originalSha256)), false,
                        "Unverified", reason.show, None, None, Vector.empty, processes.map(_process_evidence), Some(reason.show), false)))
                    case Consequence.Success(ScalaToolExecutionAttempt.Uncertain(_, _, reason)) =>
                      Consequence.success(qualified.copy(outcome = Some("unknown"), diagnostic = Some(reason.show.take(4096))))
                    case Consequence.Failure(reason) =>
                      Consequence.success(qualified.copy(outcome = Some("unknown"), diagnostic = Some(reason.show.take(4096))))
                    case _ => GoalPhaseNativeRun.invalid("Scalafix application returned discovery-only evidence")
                  }
                } yield applied
              }
            case (Some(_), Some(_)) => Consequence.success(qualified.copy(outcome = Some("unavailable"),
              diagnostic = Some("scalafix-dialect-or-diagnostic-not-applicable")))
            case _ => Consequence.success(qualified)
          }
        case None => Consequence.success(initial.copy(outcome = Some("unknown"), diagnostic = Some("BSP discovery returned no observation")))
      }
      case DiscoveryAttempt.Returned(ScalaToolExecutionAttempt.AdmissionRejected(_, _, reason)) =>
        Consequence.success(_discovery_stop(initial, "unavailable", "bsp-discovery-admission-rejected", reason))
      case DiscoveryAttempt.Returned(ScalaToolExecutionAttempt.DiscoveryNotStarted(observation, reason)) =>
        Consequence.success(_discovery_result(initial, material, workspace, validationRequest, checkKind, observation,
          Vector.empty, Some(reason), true))
      case other => Consequence.success(_discovery_failure(initial, other))
    }
  } yield result

  /** Authenticate the observed effect against the original compiler material.
    * Neither serialized actions nor hashes supply a CNCF execution capability. */
  private def _direct_render(transaction: Transaction, attempt: Attempt): Option[String] =
    if (attempt.scalafix.nonEmpty) _scalafix_render(transaction, attempt) else for {
    application <- attempt.application
    discovery <- attempt.discovery if discovery.bound && discovery.receiptBinding.contains("verified") &&
      discovery.sourceCandidateMembership.contains(true) && discovery.targets.size == 1
    input <- application.input
    if application.complete && application.unobserved.isEmpty && application.protocolFailure.isEmpty &&
      application.disposition == "Proposed" && application.processes.nonEmpty &&
      application.processes.forall(p => p.termination == "Exited(0)" && !p.truncated) &&
      input.workspace == transaction.workspace && input.candidate == transaction.candidate &&
      input.inventorySha256 == discovery.inventorySha256 && input.source == transaction.path &&
      input.source == discovery.source && input.sourceUri == discovery.sourceUri &&
      input.sourceSha256 == discovery.sourceSha256 && input.target == discovery.targets.head &&
      scala.util.Try(java.nio.file.Path.of(java.net.URI.create(input.sourceUri)).normalize ==
        java.nio.file.Path.of(input.root).resolve(transaction.path).normalize).getOrElse(false)
    document = Document(input.sourceUri, transaction.candidate, 0, transaction.expected)
    if application.diagnostic.uri == document.uri && application.diagnostic.revision == document.revision &&
      application.diagnostic.version == document.version && discovery.workspace == transaction.workspace &&
      discovery.candidate == transaction.candidate && discovery.validationReference == transaction.validationReference
    material = CompilerMaterial(transaction.session, transaction.sourceRevision, transaction.candidate,
      transaction.validationReference, transaction.path, transaction.workspace, document, application.diagnostic)
    proposal <- ScalaMetalsRepair.directTransaction(material, application.policy, application.actions)
    if proposal == transaction && input.sourceSha256 == _hash(transaction.expected.getBytes(UTF_8).toVector)
    effect <- application.changes match { case Vector(value) => Some(value); case _ => None }
    if effect.path == transaction.path && effect.originalBase64.contains(java.util.Base64.getEncoder
      .encodeToString(transaction.expected.getBytes(UTF_8))) && effect.originalSha256.contains(input.sourceSha256) &&
      effect.postSha256.contains(_hash(transaction.patched.getBytes(UTF_8).toVector)) &&
      effect.appliedDiff == _direct_diff(transaction)
  } yield transaction.patched

  def verifiedApplied(attempt: Attempt): Option[Transaction] = for {
    proposal <- attempt.proposal if attempt.outcome.contains("completed") && (attempt.application.exists(_.alreadyApplied) || attempt.scalafix.exists(_.alreadyApplied))
    _ <- _direct_render(proposal, attempt)
  } yield proposal

  /** Classification also covers actual partial effects: any unqualified change
    * stays UNKNOWN and cannot reach another tool or automatic reapplication. */
  private[admission] def completeDirect(initial: Attempt, material: CompilerMaterial,
    evidence: ApplicationEvidence): Attempt = {
    val proposal = ScalaMetalsRepair.directTransaction(material, evidence.policy, evidence.actions)
    val candidate = initial.copy(application = Some(evidence), proposal = proposal)
    val applied = proposal.exists(p => _direct_render(p, candidate).contains(p.patched))
    val outcome = if (applied) "completed"
      else if (!evidence.complete || evidence.changes.nonEmpty || evidence.unobserved.nonEmpty) "unknown"
      else if (evidence.processes.exists(_.termination == "TerminationUnconfirmed")) "unknown"
      else if (evidence.processes.exists(_.termination == "TimedOut") || evidence.disposition == "TimedOut") "timed-out"
      else if (evidence.protocolFailure.nonEmpty || evidence.processes.exists(p => p.termination != "Exited(0)") ||
        Set("Failed", "Ineligible", "Unverified")(evidence.disposition)) "failed"
      else if (evidence.actions.size > 1) "ambiguous"
      else if (evidence.actions.nonEmpty) "advisory"
      else if (evidence.disposition == "Empty") "no-action"
      else "unavailable"
    initial.copy(outcome = Some(outcome), proposal = Option.when(applied)(proposal.get),
      diagnostic = Some(evidence.reason.take(4096)), application = Some(evidence.copy(alreadyApplied = applied)))
  }

  private def _application_result(initial: Attempt, material: CompilerMaterial, policy: ScalaMetalsRepair.Policy,
    result: ScalaToolExecutionResult): Attempt = {
    val observation = result.observation
    val actions = observation.actions.map(a => DirectAction(a.title, a.kind, a.edits.map(e => DirectEdit(
      e.path.value, e.sourceSha256, Range(Position(e.range.start.line, e.range.start.character),
        Position(e.range.end.line, e.range.end.character)), e.newText))))
    val input = result.directInputEvidence.map(e => DirectInput(e.workspace.workspaceId.value, e.workspace.candidate,
      e.workspaceRoot, e.workspaceDigest, e.source.path.value, e.sourceUri, e.source.sha256, _target_evidence(e.buildTarget)))
    val effects = result.effectReceipt
    completeDirect(initial, material, ApplicationEvidence(material.diagnostic, policy, actions,
      effects.toVector.flatMap(_.changes.map(_effect_evidence)), effects.toVector.flatMap(_.unobservedFiles.map(e =>
        UnobservedFile(e.path.value, java.util.Base64.getEncoder.encodeToString(e.originalBytes.toArray), e.originalSha256))),
      effects.exists(_.complete), observation.disposition.toString, observation.reason, input,
      result.processReceipts.map(_process_evidence), result.protocolFailure.map(_.show), alreadyApplied = false))
  }

  private[admission] def procedurePreviewEligible(attempt: Attempt, scalaVersion: String): Boolean =
    attempt.discovery.exists(d => d.bound && d.receiptBinding.contains("verified") &&
      d.sourceCandidateMembership.contains(true) && d.targets.exists(_.scalaVersion == scalaVersion))

  private[admission] def procedureDiscoveryRejected(initial: Attempt, reason: String): Attempt =
    initial.copy(outcome = Some("unavailable"), diagnostic = Some(reason.take(4096)))

  /** Compare wire identities without consulting mutable filesystem state during replay. */
  private[admission] def sameOrderedLocalClasspath(left: Vector[String], right: Vector[String]): Boolean = {
    def local(value: String): Option[java.nio.file.Path] = scala.util.Try {
      val path = if (value.startsWith("/")) java.nio.file.Path.of(value)
        else {
          val uri = new java.net.URI(value)
          require(uri.getScheme.equalsIgnoreCase("file") && uri.getAuthority == null &&
            uri.getQuery == null && uri.getFragment == null && !uri.isOpaque)
          java.nio.file.Path.of(uri)
        }
      require(path.isAbsolute)
      path.normalize()
    }.toOption
    val a = left.map(local)
    val b = right.map(local)
    a.forall(_.nonEmpty) && b.forall(_.nonEmpty) && a == b
  }

  private def _conclusive_unchanged(attempt: Attempt): Boolean =
    attempt.outcome.exists(Set("no-action", "unavailable", "disabled", "incompatible", "timed-out", "ambiguous", "advisory", "failed")) &&
      attempt.scalafix.forall(a => a.complete && a.changes.isEmpty && a.unobserved.isEmpty &&
        !a.processes.exists(_.termination == "TerminationUnconfirmed"))

  private[admission] def permitsAttemptAfter(previous: Option[Attempt], next: Attempt): Boolean = previous match {
    case None => true
    case Some(last) if next.tool.nonEmpty =>
      if (last.tool.isEmpty) progressOutcome(last).exists(outcome => outcome != "unknown" && outcome != "completed")
      else _conclusive_unchanged(last) && next.diagnosticOrdinal.exists(ordinal =>
        last.diagnosticOrdinal.exists(_ < ordinal))
    case Some(last) =>
      _other_metals_diagnostic(last) &&
        next.diagnosticOrdinal.exists(ordinal => last.diagnosticOrdinal.exists(_ < ordinal)) ||
        // A tool that did not work is tried again for the same diagnostic after its repair.
        notWorking(last) && next.diagnosticOrdinal.nonEmpty && next.diagnosticOrdinal == last.diagnosticOrdinal
  }

  def permitsAttempt(previous: Vector[Saved], next: Attempt): Boolean =
    permitsAttemptAfter(previous.lastOption.map(_.value), next)

  private def _discovery_result(initial: Attempt, material: CompilerMaterial, workspace: WorkspaceId,
    validationrequest: String, checkkind: String, observation: ScalaToolBspDiscoveryObservation,
    processes: Vector[ProcessExecutionResult], failure: Option[Conclusion], notstarted: Boolean,
    binding: => Option[String] = None, workspacefailure: Option[Conclusion] = None): Attempt = {
    import ProcessExecutionTermination as Termination
    import ScalaToolBspDiscoveryDisposition as Disposition
    val terminations = processes.map(_.termination)
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(material.document.text.getBytes(UTF_8))
      .map(byte => f"${byte & 0xff}%02x").mkString
    val sameFile = scala.util.Try(java.nio.file.Path.of(java.net.URI.create(observation.sourceUri)).toRealPath() ==
      java.nio.file.Path.of(java.net.URI.create(material.document.uri)).toRealPath()).getOrElse(false)
    val membership = observation.source.path.value == material.path && observation.source.sha256 == digest &&
      sameFile && observation.target.workspace.target.workspaceId == workspace &&
      observation.target.workspace.target.candidate == material.candidate
    val success = !notstarted && failure.isEmpty && terminations.nonEmpty && terminations.forall(_ == Termination.Exited(0)) &&
      observation.disposition == Disposition.Unique && observation.selection.nonEmpty && membership
    val verifiedbinding = if (success) binding else None
    val verified = verifiedbinding.nonEmpty
    val comparison = workspacefailure.flatMap(value => boundedObservation(value.show, _discovery_failure_limit))
    val protocol = if (notstarted) None else failure.flatMap(value => boundedObservation(value.show, _discovery_failure_limit))
    val detail = DiscoveryEvidence(material.validationReference, validationrequest, checkkind, material.candidate,
      material.workspace, observation.target.workspace.digest, observation.disposition.toString, observation.reason,
      observation.source.path.value, observation.sourceUri, observation.source.sha256,
      observation.candidates.map(e => DiscoveryTarget(e.buildTargetUri, e.displayName, e.sourceSet.toString,
        e.scalaVersion, e.compilerOptions, e.classpath)), terminations.map(_.toString), bound = verified,
      sourceCandidateMembership = Some(membership), receiptBinding = Some(if (verified) "verified" else "unavailable"),
      workspaceComparisonFailure = comparison, protocolFailure = protocol,
      confirmedNonStart = Option.when(notstarted)(true))
    val stopped = terminations.nonEmpty && !terminations.contains(Termination.TerminationUnconfirmed)
    val launched = stopped && terminations.exists(t => t != Termination.NotStarted && t != Termination.LaunchFailed)
    val outcome = if (verified) "no-action"
      else if (success || notstarted && membership) "unavailable"
      else if (!membership || observation.disposition == Disposition.Stale ||
        observation.disposition == Disposition.Unverified ||
        terminations.contains(Termination.TerminationUnconfirmed)) "unknown"
      else if (notstarted) "unavailable"
      else if (stopped && observation.disposition == Disposition.TimedOut) "timed-out"
      else if (stopped && observation.disposition == Disposition.Failed) {
        if (launched) "failed" else "unavailable"
      }
      else if (failure.nonEmpty || !stopped || terminations.exists(_ != Termination.Exited(0)) ||
        observation.disposition == Disposition.Unique) "unknown"
      else if (observation.disposition == Disposition.Absent || observation.disposition == Disposition.Ambiguous) "incompatible"
      else "unavailable"
    val reason = if (verified) "Compiler receipt and BSP target verified: " + verifiedbinding.get + "; no repair applied"
      else if (success) "BSP source membership discovered; failed compiler configuration binding unavailable; no repair applied"
      else "BSP discovery: " + observation.reason
    val comparisontext = comparison.fold("")(value => "; workspace comparison failed: " + value)
    val failuretext = if (success) "" else failure.fold("")(value => ": " + value.show)
    if (detail.asJson.noSpaces.getBytes(UTF_8).length > _max_bytes)
      initial.copy(outcome = Some("unknown"), diagnostic = Some("BSP discovery evidence exceeds retention bound"))
    else initial.copy(outcome = Some(outcome), discovery = Some(detail),
      diagnostic = boundedObservation(reason + comparisontext + failuretext, 4096))
  }

  private def _scoped_compiler_evidence(evidence: SbtCompilerEvidence): Boolean =
    evidence.disposition == SbtCompilerEvidenceDisposition.Authoritative &&
      evidence.configurations.size == 1 && evidence.diagnostics.nonEmpty && evidence.outputScope.nonEmpty

  private def _compiler_discovery_evidence_c(core: ActionCall.Core, validation: GoalPhaseNativeValidation.Payload, check: String,
    material: CompilerMaterial): Consequence[Option[(SbtCompilerEvidence, ProcessExecutionResult)]] = {
    def matches(evidence: SbtCompilerEvidence, receipt: RepositorySyncNativeMergeValidation.Receipt): Boolean =
      validation.selected.exists(selected => selected.identity == check &&
        GoalPhaseNativeValidation.compilerEvidenceEligible(selected) &&
        evidence.operation == WorkflowManagedProcessExecution.validationOperation(selected.kind)) &&
        receipt.executionWorkspace.contains(evidence.workspaceId)

    validation.receipts.find(_.identity == check) match {
      case None => GoalPhaseNativeRun.invalid("Compiler discovery evidence has no matching validation receipt")
      case Some(_) if material.candidate != validation.candidate.tree =>
        GoalPhaseNativeRun.invalid("Compiler discovery evidence crosses the validation candidate")
      case Some(receipt) => receipt.managedSbt match {
        case Some(reference) if reference.intent.target.compilerEvidenceRequested =>
          val owner = reference.intent.ownerContext
          for {
            _ <- if (owner.session.value == material.session && owner.step.contains(validation.step) &&
                owner.sourceRevision.value.toString == validation.sourceRevision && owner.check == check &&
                owner.candidateTree.value == validation.candidate.tree && owner.candidateHead.value == validation.candidate.head)
              Consequence.unit else GoalPhaseNativeRun.invalid("Managed compiler evidence crosses its Session, Step, check or candidate")
            observed <- WorkflowManagedProcessExecution.readSbtCompletionC(core, reference.intent)
            result <- observed.flatMap(actual => actual.evidence.compilerEvidence.map(actual -> _)) match {
              case Some((actual, evidence)) if matches(evidence, receipt) =>
                WorkflowSbtCompletion.processResultC(core, actual.completion).map(process => Some(evidence -> process))
              case Some(_) => GoalPhaseNativeRun.invalid("Managed compiler evidence crosses the validation workspace or operation")
              case None => Consequence.success(None)
            }
          } yield result
        case _ => validation.compilerEvidence.filter(_.check == check) match {
          case Vector() => Consequence.success(None)
          case Vector(retained) => for {
            _ <- if (retained.candidate == validation.candidate) Consequence.unit
              else GoalPhaseNativeRun.invalid("Compiler discovery evidence crosses the validation candidate")
            process <- receipt.processObservation.map(Consequence.success).getOrElse(
              GoalPhaseNativeRun.invalid("Compiler discovery evidence has no retained validation process"))
            evidence <- SbtCompilerEvidence.decodeRetainedC(retained.sidecar, process)
            _ <- if (matches(evidence, receipt)) Consequence.unit
              else GoalPhaseNativeRun.invalid("Compiler discovery evidence crosses the validation workspace or operation")
          } yield Some((evidence, process))
          case _ => GoalPhaseNativeRun.invalid("Ambiguous retained compiler discovery evidence")
        }
      }
    }
  }

  /** The independent BSP query can qualify only the original failed process inputs. */
  private[admission] def compilerBspBinding(core: ActionCall.Core, validation: GoalPhaseNativeValidation.Payload,
    check: String, material: CompilerMaterial, workspace: WorkspaceId,
    observation: ScalaToolBspDiscoveryObservation): Option[String] = {
    def physical(value: String): java.nio.file.Path = {
      val path = if (value.startsWith("file:")) java.nio.file.Paths.get(java.net.URI.create(value)) else java.nio.file.Paths.get(value)
      def resolve(p: java.nio.file.Path): java.nio.file.Path =
        if (java.nio.file.Files.exists(p)) p.toRealPath() else resolve(p.getParent).resolve(p.getFileName)
      resolve(path.toAbsolutePath.normalize())
    }
    scala.util.Try {
      val (evidence, _) = _compiler_discovery_evidence_c(core, validation, check, material).toOption.flatten.get
      require(evidence.disposition == SbtCompilerEvidenceDisposition.Authoritative)
      val receiptWorkspace = WorkspaceId.parseC(evidence.workspaceId).toOption.get
      require(observation.target.workspace.target.workspaceId == workspace && workspace.value == material.workspace)
      require(evidence.candidateDigest == observation.target.workspace.digest)
      require(observation.disposition == ScalaToolBspDiscoveryDisposition.Unique && observation.selection.nonEmpty && observation.candidates.size == 1)
      require(SbtCompilerEvidence.verifyWorkspaceC(core.executionContext, receiptWorkspace, evidence).isSuccess)
      require(evidence.configurations.size == 1)
      val compiler = evidence.configurations.head
      val bsp = observation.candidates.head
      val source = physical(material.document.uri)
      require(physical(observation.sourceUri) == source && source.startsWith(physical(evidence.workspaceRoot)) &&
        physical(compiler.moduleRoot).startsWith(physical(evidence.workspaceRoot)) &&
        physical(compiler.classesDirectory).startsWith(physical(compiler.moduleRoot)))
      val diagnostic = material.diagnostic
      require(diagnostic != null && diagnostic.range != null && diagnostic.range.start != null &&
        diagnostic.message != null && diagnostic.message.trim.nonEmpty)
      def normalized(value: String): String = value.trim.replaceAll("\\s+", " ")
      require(evidence.diagnostics.exists { d =>
        val message = normalized(d.message)
        val selected = normalized(diagnostic.message)
        physical(d.source.path) == source && d.source.sha256 == observation.source.sha256 &&
          d.line.contains(diagnostic.range.start.line + 1) && message.nonEmpty &&
          (message == selected || message.contains(selected) || selected.contains(message))
      })
      val targetUri = java.net.URI.create(bsp.buildTargetUri)
      val buildUri = java.net.URI.create(compiler.buildUri)
      require(physical(new java.net.URI(targetUri.getScheme, targetUri.getAuthority, targetUri.getPath, null, null).toString) == physical(buildUri.toString))
      val scope = if (compiler.sourceSet.equalsIgnoreCase("main")) "Compile" else if (compiler.sourceSet.equalsIgnoreCase("test")) "Test" else ""
      require(targetUri.getFragment == compiler.projectId + "/" + scope)
      require(bsp.sourceSet.toString.equalsIgnoreCase(compiler.sourceSet) && bsp.scalaVersion == compiler.scalaVersion && bsp.compilerOptions == compiler.scalacOptions)
      require(SbtCompilerEvidence.matchesBspClasspathC(compiler, bsp.classpath).toOption.contains(true))
      "ordered-dependencies-with-qualified-own-output"
    }.toOption
  }

  private def _discover_c(session: GoalPhaseNativeRun.Session, declaration: GoalPhaseNativeRun.Declaration,
    core: ActionCall.Core, source: InstanceRecord, step: String, material: CompilerMaterial, ordinal: Int,
    validationrequest: String, checkkind: String, validation: GoalPhaseNativeValidation.Payload, checkidentity: String,
    policy: Consequence[ScalaMetalsRepair.Policy], log: DiagnosticLog, allowPreparation: Boolean): Consequence[Saved] = for {
    adapter <- session.storage.bindMechanicalC(GoalPhaseNativeRun.advanceOperation, codec)
    initial = Attempt(material.session, source.revision.value.toString, step, material.candidate,
      material.validationReference, None, None, None, None, diagnosticOrdinal = Some(ordinal))
    intended <- _save_c(adapter, declaration, core, source, source, initial, "intent")
    result <- policy match {
      case Consequence.Failure(reason) => Consequence.success(initial.copy(outcome = Some("unavailable"), diagnostic = Some(reason.show.take(4096))))
      case Consequence.Success(value) if !value.enabled => Consequence.success(initial.copy(outcome = Some("disabled")))
      case Consequence.Success(value) => discoverAndApplyC(core, initial, material, value,
        validationrequest, checkkind, validation, checkidentity, allowPreparation)
    }
    next <- _save_c(adapter, declaration, core, source, intended, result, "result")
    _ = _log_discovery_result(log, _metals, source, result)
  } yield Saved(next, result)

  /** The native caller saves its intent before this finite operation. The
    * explicit live consumer fixture calls this same production path. */
  private[admission] def discoverAndApplyC(core: ActionCall.Core, initial: Attempt, material: CompilerMaterial,
    policy: ScalaMetalsRepair.Policy, validationRequest: String, checkKind: String,
    validation: GoalPhaseNativeValidation.Payload, checkIdentity: String,
    allowPreparation: Boolean = true): Consequence[Attempt] = for {
    workspace <- WorkspaceId.parseC(material.workspace)
    path <- WorkspaceRelativePath.parseC(material.path)
    attempted = new DiscoveryExecution(core).run(material, validation, checkIdentity, workspace, path)
    recorded <- attempted match {
      case DiscoveryAttempt.Returned(ScalaToolExecutionAttempt.Observed(result)) => result.targetDiscovery match {
        case Some(observation) =>
          val qualified = _discovery_result(initial, material, workspace, validationRequest, checkKind, observation,
            result.processReceipts, result.protocolFailure, false,
            compilerBspBinding(core, validation, checkIdentity, material, workspace, observation), result.workspaceComparisonFailure)
          (qualified.discovery.filter(_.bound), ScalaMetalsRepair.productionDiagnostic(material), observation.selection) match {
            case (Some(_), Some(diagnostic), Some(selection)) =>
              val range = diagnostic.range
              val selected = ScalaToolDiagnostic(ScalaToolRange(ScalaToolPosition(range.start.line, range.start.character),
                ScalaToolPosition(range.end.line, range.end.character)), diagnostic.message)
              val preparation = if (allowPreparation && GoalPhaseToolchainValidationRecovery.metalsPreparationScope(validation))
                _prepare_if_needed_c(core, workspace, qualified) else Consequence.success(Option.empty[Attempt])
              preparation.flatMap {
                case Some(prepared) => Consequence.success(prepared)
                case None => selection.metalsTargetC(selected).flatMap { target =>
                  new ApplicationExecution(core).runC(ScalaToolApplyTarget(target, Vector(path))) match {
                    case Consequence.Success(ScalaToolExecutionAttempt.Observed(applied)) =>
                      Consequence.success(_application_result(qualified, material, policy, applied))
                    case Consequence.Success(ScalaToolExecutionAttempt.AdmissionRejected(_, _, reason)) =>
                      Consequence.success(completeDirect(qualified, material, ApplicationEvidence(material.diagnostic, policy,
                        Vector.empty, Vector.empty, Vector.empty, true, "AdmissionRejected", reason.show, None,
                        Vector.empty, None, alreadyApplied = false)))
                    case Consequence.Success(ScalaToolExecutionAttempt.UncertainEffects(_, _, reason, receipt, processes)) =>
                      Consequence.success(completeDirect(qualified, material, ApplicationEvidence(material.diagnostic, policy,
                        Vector.empty, receipt.changes.map(_effect_evidence), receipt.unobservedFiles.map(e =>
                          UnobservedFile(e.path.value, java.util.Base64.getEncoder.encodeToString(e.originalBytes.toArray), e.originalSha256)),
                        false, "Unverified", reason.show, None, processes.map(_process_evidence), Some(reason.show), alreadyApplied = false)))
                    case Consequence.Success(ScalaToolExecutionAttempt.Uncertain(_, _, reason)) =>
                      Consequence.success(qualified.copy(outcome = Some("unknown"), diagnostic = Some(reason.show.take(4096)),
                        application = Some(ApplicationEvidence(material.diagnostic, policy, Vector.empty, Vector.empty, Vector.empty,
                          false, "Unverified", reason.show, None, Vector.empty, Some(reason.show), alreadyApplied = false))))
                    case Consequence.Failure(reason) =>
                      Consequence.success(qualified.copy(outcome = Some("unknown"), diagnostic = Some(reason.show.take(4096)),
                        application = Some(ApplicationEvidence(material.diagnostic, policy, Vector.empty, Vector.empty, Vector.empty,
                          false, "Unverified", reason.show, None, Vector.empty, Some(reason.show), alreadyApplied = false))))
                    case _ => GoalPhaseNativeRun.invalid("Metals application returned a discovery-only attempt")
                  }
                }
              }
            case _ => Consequence.success(qualified)
          }
        case None => Consequence.success(initial.copy(outcome = Some("unknown"), diagnostic = Some("BSP discovery returned no observation")))
      }
      case DiscoveryAttempt.Returned(ScalaToolExecutionAttempt.AdmissionRejected(_, _, reason)) =>
        Consequence.success(_discovery_stop(initial, "unavailable", "bsp-discovery-admission-rejected", reason))
      case DiscoveryAttempt.Returned(ScalaToolExecutionAttempt.DiscoveryNotStarted(observation, reason)) =>
        Consequence.success(_discovery_result(initial, material, workspace, validationRequest, checkKind,
          observation, Vector.empty, Some(reason), true))
      case other => Consequence.success(_discovery_failure(initial, other))
    }
  } yield recorded

  private val _metals_inputs = Vector("project/metals.sbt", "project/project/metals.sbt")
  private val _metals_directories = Set("project", "project/project")

  private def _valid_preparation(attempt: Attempt, value: Preparation): Boolean = {
    def files(rows: Vector[(String, String)]): Boolean =
      rows.map(_._1).distinct.size == rows.size &&
        rows.forall((path, hash) => _metals_inputs.contains(path) && hash.matches("[0-9a-f]{64}"))
    attempt.discovery.exists(d => d.bound && d.sourceCandidateMembership.contains(true)) &&
      attempt.application.isEmpty && attempt.proposal.isEmpty && attempt.process.isEmpty && attempt.tool.isEmpty &&
      Set("AlreadyPrepared", "Prepared", "Refused", "Failed", "Unconfirmed")(value.disposition) &&
      boundedObservation(value.reason, 4096).contains(value.reason) &&
      value.conclusion.forall(text => boundedObservation(text, 4096).contains(text)) &&
      files(value.created) && files(value.inputs) &&
      value.createdDirectories.distinct == value.createdDirectories && value.createdDirectories.forall(_metals_directories) &&
      value.unconfirmedPaths.distinct == value.unconfirmedPaths &&
      value.unconfirmedPaths.forall(path => _metals_directories(path) || _metals_inputs.contains(path) ||
        path.matches("project/(?:project/)?[.]cncf-metals-setup-[0-9]{1,32}[.]tmp")) &&
      (value.inputs.isEmpty || value.inputs.map(_._1) == _metals_inputs && value.created.forall(value.inputs.contains)) &&
      (!attempt.outcome.contains("unavailable") || preparedBuild(attempt) || _preparation_nonstart(attempt))
  }

  private[admission] def preparedBuild(attempt: Attempt): Boolean =
    attempt.outcome.contains("unavailable") && attempt.preparation.exists(value =>
      value.disposition == "Prepared" && value.created.nonEmpty && value.unconfirmedPaths.isEmpty &&
        value.termination.forall(_ == "Exited(0)") && value.inputs.map(_._1) == _metals_inputs)

  private def _preparation_nonstart(attempt: Attempt): Boolean =
    attempt.outcome.contains("unavailable") && attempt.preparation.exists(value =>
      Set("Refused", "Failed")(value.disposition) && value.created.isEmpty && value.createdDirectories.isEmpty &&
        value.unconfirmedPaths.isEmpty && !value.termination.contains("TerminationUnconfirmed"))

  private def _read_metals_inputs_c(core: ActionCall.Core, workspace: WorkspaceId): Consequence[Vector[(String, Option[String])]] =
    _metals_inputs.foldLeft(Consequence.success(Vector.empty[(String, Option[String])])) { (previous, path) =>
      for {
        observed <- previous
        file <- WorkspaceFilePath.parseC(path)
        bytes <- WorkflowFileExecution.readBytesC(core, FileTarget(workspace), file, FileRepresentation.Identity,
          FileReadPolicy(ResourceReadLimits(16384)))
      } yield observed :+ (path -> bytes.bytes.map(_hash))
    }

  private[admission] def preparedInputsCurrentC(core: ActionCall.Core, workspace: String,
    inputs: Vector[(String, String)]): Consequence[Unit] = for {
    id <- WorkspaceId.parseC(workspace)
    actual <- _read_metals_inputs_c(core, id)
    _ <- if (actual.flatMap((path, hash) => hash.map(path -> _)) == inputs && inputs.map(_._1) == _metals_inputs)
      Consequence.unit else GoalPhaseNativeRun.invalid("Prepared Metals build inputs have changed before validation")
  } yield ()

  private def _prepare_if_needed_c(core: ActionCall.Core, workspace: WorkspaceId,
    attempt: Attempt): Consequence[Option[Attempt]] = for {
    registered <- _tool_opt_in_c(core, workspace.value, "metals-prepare")
    result <- if (!registered) Consequence.success(Option.empty[Attempt]) else
      _read_metals_inputs_c(core, workspace) match {
        case Consequence.Success(inputs) if inputs.exists(_._2.isEmpty) =>
          _prepare_c(core, workspace, attempt).map(Some(_))
        case Consequence.Success(_) => Consequence.success(Option.empty[Attempt])
        case Consequence.Failure(reason) =>
          val summary = boundedObservation(reason.show, 4096).getOrElse("Cannot observe the fixed Metals preparation inputs")
          Consequence.success(Some(attempt.copy(outcome = Some("unavailable"), diagnostic = Some(summary),
            preparation = Some(Preparation("Refused", summary, Vector.empty, None, Vector.empty,
              Vector.empty, Vector.empty, None)))))
      }
  } yield result

  private def _prepare_c(core: ActionCall.Core, workspace: WorkspaceId, attempt: Attempt): Consequence[Attempt] =
    new ApplicationExecution(core).prepareC(ScalaToolWorkspaceTarget(workspace, attempt.candidate)) match {
      case Consequence.Success(value) =>
        val summary = boundedObservation(value.reason, 4096).getOrElse("Metals preparation returned no reason")
        val termination = value.processResult.map(_.termination.toString)
        val created = value.created.map(file => file.path.value -> file.sha256)
        val observed = value.disposition == MetalsPreparationDisposition.Prepared && value.requiresFreshCompilerEvidence &&
          value.unconfirmedPaths.isEmpty && termination.forall(_ == "Exited(0)")
        val current = if (observed) _read_metals_inputs_c(core, workspace).toOption.toVector.flatten
          .flatMap((path, hash) => hash.map(path -> _)) else Vector.empty
        val inputs = if (current.map(_._1) == _metals_inputs && created.forall(current.contains)) current else Vector.empty
        val evidence = Preparation(value.disposition.toString, summary, created, termination, inputs,
          value.createdDirectories.map(_.value), value.unconfirmedPaths.map(_.value),
          value.conclusion.flatMap(reason => boundedObservation(reason.show, 4096)))
        val settled = Set(MetalsPreparationDisposition.Refused, MetalsPreparationDisposition.Failed)(value.disposition) &&
          created.isEmpty && value.createdDirectories.isEmpty && value.unconfirmedPaths.isEmpty &&
          !termination.contains("TerminationUnconfirmed")
        Consequence.success(attempt.copy(outcome = Some(if (inputs.nonEmpty || settled) "unavailable" else "unknown"),
          diagnostic = Some(summary), preparation = Some(evidence)))
      case Consequence.Failure(reason) =>
        val summary = boundedObservation(reason.show, 4096).getOrElse("Metals preparation has no confirmed result")
        Consequence.success(attempt.copy(outcome = Some("unknown"), diagnostic = Some(summary),
          preparation = Some(Preparation("Unconfirmed", summary, Vector.empty, None, Vector.empty,
            Vector.empty, Vector.empty, None))))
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

  def policyC(core: ActionCall.Core, workspaceIdentity: String): Consequence[ScalaMetalsRepair.Policy] =
    _project_text_c(core, workspaceIdentity).flatMap(WorkflowProjectDeclaration.metalsTextC)

  private def _project_text_c(core: ActionCall.Core, workspaceIdentity: String): Consequence[Option[String]] = for {
    workspace <- WorkspaceId.parseC(workspaceIdentity)
    path <- WorkspaceFilePath.parseC("project.yaml")
    result <- WorkflowFileExecution.readTextC(core, FileTarget(workspace), path, FileReadPolicy(ResourceReadLimits(65536)))
  } yield result.text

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

  private[admission] def actionTitles(value: Attempt): Vector[String] =
    value.application.map(_.actions.map(_.title)).getOrElse {
      (for {
        process <- value.process if value.tool.isEmpty && !process.truncated && process.termination == "Exited(0)"
        if value.outcome.exists(Set("completed", "no-action"))
        actions <- _metals_actions(process.stdout).flatMap(_.asArray)
      } yield actions.flatMap(_.hcursor.get[String]("title").toOption)).getOrElse(Vector.empty)
    }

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
