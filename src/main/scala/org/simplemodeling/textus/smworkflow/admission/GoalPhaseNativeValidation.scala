package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.file.Path
import GoalPhaseDependencyValidation.given
import org.goldenport.{Conclusion, Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.processexecution.{ProcessExecutionTermination, SbtDurableExecutionAttempt, SbtExecutionAttempt,
  SbtOperation, SbtTarget, SbtTestScope, SbtCompilerEvidence,
  SbtTestReassessment, SbtTestSelectionFailure, SbtTestSelectionResult,
  ValidationCheckExecutionAttempt, ValidationCheckId, ValidationCheckOperation, ValidationCheckPurpose, ValidationCheckTarget}
import org.goldenport.cncf.workspace.WorkspaceId
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E
import RepositorySyncNativeMergeValidation as V
import GoalPhaseNativeCandidateBoundary as B
import org.goldenport.cncf.processexecution.{GitObjectId, GitOperation}
import GoalPhaseNativeMetadata as N
import GoalPhaseSliceValidationPlan as L
import org.goldenport.cncf.validation.ValidationDiscoveryV1 as D
import GoalPhaseCanonicalCheckConsumption as Q

/** Selected native checks only. Executables/argv are fixed in runtime programs;
  * plan check identities select host bindings, never commands from AI. Intent
  * commits precede each external effect. Unknown results are not replayed.
  * @since   Oct.  6, 2026
  *  version Oct. 28, 2026
  *  version Nov. 30, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseNativeValidation {
  final case class Check(identity: String, ordinal: Int, kind: WorkflowSbtValidation.Kind = WorkflowSbtValidation.Kind.Test,
    metadata: Option[N.Profile] = None, hostIdentity: Option[String] = None,
    operation: Option[D.OperationReference] = None,
    dependency: Option[String] = None, carLint: Boolean = false, testScope: Option[String] = None,
    managedWorkspace: Option[String] = None, native: Option[WorkflowValidation.Request] = None,
    testOnlySuites: Option[WorkflowSbtValidation.TestOnlySuites] = None) {
    def sbtKind: Option[WorkflowSbtValidation.Kind] = if (native == null || native.nonEmpty) None else Option(kind)
    def repositoryCheck: RepositorySyncNativeMergeValidation.Check =
      RepositorySyncNativeMergeValidation.Check(identity, ordinal, kind, workspace = managedWorkspace,
        testScope = testScope, native = native, testOnlySuites = testOnlySuites)
    def workspaceIdentity: String = managedWorkspace.getOrElse("sm-workflow-repository-validation-" + ordinal)
    def sameExecutionAs(other: Check): Boolean = other != null && workspaceIdentity == other.workspaceIdentity &&
      copy(ordinal = other.ordinal, managedWorkspace = other.managedWorkspace) == other
    def wireKind: String = if (native.nonEmpty) "native" else if (carLint) "car-lint" else kind.wire
    def effectiveTestScope: org.goldenport.cncf.processexecution.SbtTestScope = if (testScope.contains("admission")) org.goldenport.cncf.processexecution.SbtTestScope.Admission else org.goldenport.cncf.processexecution.SbtTestScope.Full
    def scopeValid: Boolean = kind != null && native != null && managedWorkspace != null && testScope != null && metadata != null &&
      operation != null && hostIdentity != null && dependency != null && native.forall(r => r != null && kind == WorkflowSbtValidation.Kind.Test &&
      r.check == identity && r.workspace == workspaceIdentity && !carLint && metadata.isEmpty && operation.isEmpty &&
      hostIdentity.isEmpty && dependency.isEmpty && testScope.isEmpty) && managedWorkspace.forall(w => WorkspaceId.parseC(w).isSuccess) && testScope.forall(s => kind == WorkflowSbtValidation.Kind.Test &&
      !carLint && metadata.isEmpty && operation.isEmpty && Set("full", "admission")(s)) &&
      testOnlySuites != null && testOnlySuites.forall(suites => suites.valid && kind == WorkflowSbtValidation.Kind.TestOnly &&
        native.isEmpty && !carLint && metadata.isEmpty && operation.isEmpty && hostIdentity.isEmpty && dependency.isEmpty)
    def carLintShape: Boolean = !carLint || (kind == WorkflowSbtValidation.Kind.Test && metadata.isEmpty &&
      hostIdentity.isEmpty && operation.isEmpty && dependency.isEmpty)
  }
  object Check {
    import N.given
    given Encoder[Check] = Encoder.instance(value => {
      val fields = Json.obj("identity" -> value.identity.asJson, "ordinal" -> value.ordinal.asJson)
      val kind = if (value.native.nonEmpty || (!value.carLint && value.kind == WorkflowSbtValidation.Kind.Test)) fields
        else fields.mapObject(_.add("kind", value.wireKind.asJson))
      val metadata = value.metadata.fold(kind)(m => kind.mapObject(_.add("metadata", m.asJson)))
      val host = value.hostIdentity.fold(metadata)(h => metadata.mapObject(_.add("hostIdentity", h.asJson)))
      val operation = value.operation.fold(host)(o => host.mapObject(_.add("operation", o.asJson)))
      val dependency = value.dependency.fold(operation)(d => operation.mapObject(_.add("dependency", d.asJson)))
      val scope = value.testScope.fold(dependency)(s => dependency.mapObject(_.add("testScope", s.asJson)))
      val workspace = value.managedWorkspace.fold(scope)(w => scope.mapObject(_.add("managedWorkspace", w.asJson)))
      val native = value.native.fold(workspace)(r => workspace.mapObject(_.add("native", r.asJson)))
      value.testOnlySuites.fold(native)(s => native.mapObject(_.add("testClasses", s.asJson)))
    })
    given Decoder[Check] = Decoder.instance(cursor => for {
      identity <- cursor.get[String]("identity")
      ordinal <- cursor.get[Int]("ordinal")
      native <- N.optional[WorkflowValidation.Request](cursor, "native")
      _ <- Either.cond(native.isEmpty || cursor.downField("kind").focus.isEmpty, (), DecodingFailure("Native check cannot contain an SBT kind", cursor.history))
      carLint = cursor.get[String]("kind").contains("car-lint")
      kind <- if (carLint) Right(WorkflowSbtValidation.Kind.Test) else WorkflowSbtValidation.checkKind(cursor)
      metadata <- N.optional[N.Profile](cursor, "metadata")
      host <- N.optional[String](cursor, "hostIdentity")
      operation <- N.optional[D.OperationReference](cursor, "operation")
      dependency <- N.optional[String](cursor, "dependency")
      scope <- N.optional[String](cursor, "testScope")
      workspace <- N.optional[String](cursor, "managedWorkspace")
      suites <- N.optional[WorkflowSbtValidation.TestOnlySuites](cursor, "testClasses")
      result = Check(identity, ordinal, kind, metadata, host, operation, dependency, carLint, scope, workspace, native, suites)
      _ <- Either.cond(result.scopeValid, (), io.circe.DecodingFailure("Invalid Test scope", cursor.history))
    } yield result)
  }
  final case class Policy(identity: String, revision: Int, checks: Vector[Check]) {
    def validateC: Consequence[Unit] =
      if (id(identity) && revision > 0 && checks != null && checks.nonEmpty &&
          checks.forall(c => c != null && id(c.identity) && c.kind != null && c.native != null && c.ordinal > 0 &&
            c.metadata != null && c.hostIdentity != null && c.operation != null && c.dependency != null && c.dependency.isEmpty && c.hostIdentity.isEmpty && c.operation.isEmpty &&
            (c.managedWorkspace.isEmpty || (c.metadata.isEmpty && !c.carLint)) &&
            c.carLintShape && c.scopeValid && c.metadata.forall(p => c.kind == WorkflowSbtValidation.Kind.TestOnly && N.profileValid(p))) &&
          checks.map(_.identity).distinct.size == checks.size && checks.map(_.ordinal).distinct.size == checks.size)
        if (N.buildReferencesValid(checks)) Consequence.unit else F.invalid("native metadata build references are crossed")
      else F.invalid("native validation host bindings are incomplete")
  }
  final case class AdmissionFailure(checkIdentity: String, attempt: Int, diagnostic: String)
  final case class Uncertainty(checkIdentity: String, attempt: Int, diagnostic: String,
    returnedError: Option[Boolean] = None)
  object Uncertainty {
    given Encoder[Uncertainty] = deriveEncoder[Uncertainty].mapJsonObject(fields =>
      if (fields("returnedError").contains(Json.Null)) fields.remove("returnedError") else fields)
  }
  final case class NewAttempt(checkIdentity: String, attempt: Int, intentRevision: String,
    evidenceIdentity: String, evidenceRevision: String, participant: String, rationale: String)
  final case class AdmissionReuse(originalRevision: String, reassessmentRevision: String,
    originalCandidate: O.Snapshot, proof: GoalPhaseAdmissionResumeCandidate.Proof)
  object AdmissionReuse {
    given Encoder[AdmissionReuse] = deriveEncoder
    private val _decoder: Decoder[AdmissionReuse] = deriveDecoder
    given Decoder[AdmissionReuse] = Decoder.instance(cursor => _decoder(cursor).flatMap(value =>
      if (value.asJson == cursor.value) Right(value)
      else Left(DecodingFailure("Invalid native Admission reuse proof", cursor.history))))
  }
  final case class FixCheckResumption(validationSourceRevision: String, failedRevision: String, omitted: String)
    derives io.circe.Codec.AsObject
  final case class CompilerEvidence(check: String, candidate: O.Snapshot, sidecar: String) derives io.circe.Codec.AsObject
  final case class ManagedCompilerEvidence(check: String, candidate: O.Snapshot, executionId: String) derives io.circe.Codec.AsObject
  final case class Payload(sourceRevision: String, step: String, candidate: O.Snapshot,
    selected: Vector[Check], receipts: Vector[V.Receipt], outcome: Option[String], metadata: Vector[N.Batch] = Vector.empty,
    stopped: Vector[V.Receipt] = Vector.empty, admissionFailures: Vector[AdmissionFailure] = Vector.empty,
    uncertainties: Vector[Uncertainty] = Vector.empty, newAttempts: Vector[NewAttempt] = Vector.empty,
    dependency: Option[GoalPhaseDependencyValidation.Capture] = None,
    dependencyExecutions: Vector[GoalPhaseDependencyValidation.Execution] = Vector.empty,
    assessment: Option[GoalPhaseStepAssessment.Result] = None,
    dependencySource: Option[GoalPhaseDependencySourceRevision.Capture] = None,
    sourceConsumption: Option[GoalPhaseDependencySourceRevision.ConsumptionRecord] = None,
    qualification: Option[GoalPhaseQualification.Selection] = None,
    lintRepairs: Vector[ScalaLintRepair.Attestation] = Vector.empty,
    admissionReuse: Option[AdmissionReuse] = None,
    fixCheckResumption: Option[FixCheckResumption] = None,
    reviewFollowupFailure: Option[GoalPhaseReviewFollowupFailure.Observation] = None,
    compilerEvidence: Vector[CompilerEvidence] = Vector.empty,
    sbtIntent: Option[WorkflowSbtCompletion.Intent] = None,
    managedCompilerEvidence: Vector[ManagedCompilerEvidence] = Vector.empty)
  object Payload {
    given Encoder[Payload] = deriveEncoder[Payload].mapJson(value => value.mapObject(fields =>
      Vector("metadata", "stopped", "admissionFailures", "uncertainties", "newAttempts", "dependencyExecutions", "lintRepairs", "compilerEvidence", "managedCompilerEvidence").foldLeft(fields) { (prior, key) =>
        if (prior(key).exists(_.asArray.exists(_.isEmpty))) prior.remove(key) else prior
      }.filter { case (key, value) => !Set("dependency", "assessment", "dependencySource", "sourceConsumption", "qualification",
        "admissionReuse", "fixCheckResumption", "reviewFollowupFailure", "sbtIntent")(key) || !value.isNull }))
    private val _decoder: Decoder[Payload] = deriveDecoder
    given Decoder[Payload] = Decoder.instance { cursor =>
      val normalized = Vector("metadata", "stopped", "admissionFailures", "uncertainties", "newAttempts", "dependencyExecutions", "lintRepairs", "compilerEvidence", "managedCompilerEvidence").foldLeft(cursor.value) { (prior, key) =>
        if (cursor.downField(key).focus.isEmpty) prior.mapObject(_.add(key, Json.arr())) else prior
      }
      _decoder.decodeJson(normalized).flatMap(value => if (!Vector("dependency", "dependencySource", "sourceConsumption", "qualification",
          "admissionReuse", "fixCheckResumption", "reviewFollowupFailure", "sbtIntent").exists(name => cursor.downField(name).focus.exists(_.isNull)) &&
          value.admissionReuse.forall(proof => cursor.downField("admissionReuse").focus.contains(proof.asJson)) &&
          value.fixCheckResumption.forall(proof => cursor.downField("fixCheckResumption").focus.contains(proof.asJson)) &&
          _valid_payload(value) && validLintRepairs(value)) Right(value)
        else Left(DecodingFailure("Invalid native validation payload", cursor.history)))
    }

    def validLintRepairs(value: Payload): Boolean =
      Option(value.lintRepairs).exists { attestations =>
        attestations.forall { attestation =>
          ScalaLintRepair.valid(attestation) &&
            value.selected.exists(check => check.identity == attestation.checkIdentity &&
              check.kind == WorkflowSbtValidation.Kind.FixCheck && check.dependency.isEmpty && !check.carLint) &&
            value.receipts.exists(_.identity == attestation.checkIdentity)
        } && {
          val identities = attestations.foldLeft(Set.empty[String])((seen, attestation) => seen.incl(attestation.checkIdentity))
          identities.size == attestations.size
        }
      }
  }
  private[admission] val codec = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "GoalPhaseNativeValidationReceipt"
    def encode(value: Payload): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.goal-phase-native-validation.v2"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, Payload] = for {
      wire <- Option(value).toRight("native Goal validation is missing")
      schema <- wire.hcursor.get[String]("schemaVersion").left.map(_.message)
      _ <- Either.cond(schema == "sm-workflow.goal-phase-native-validation.v2", (), "native Goal validation schema differs")
      payload <- wire.hcursor.get[Payload]("payload").left.map(_.message)
      _ <- Either.cond(_valid_payload(payload), (), "native Goal validation payload is invalid")
    } yield payload
  }
  final case class Saved(record: InstanceRecord, payload: Payload,
    reviewQualification: Option[GoalPhaseQualification.RetainedReview] = None)
  private[admission] final case class SetupRequired(saved: Saved, diagnostic: String)
  private[admission] final case class Attempt(intent: Option[Saved], result: Option[Saved], recovery: Option[Saved] = None,
    observation: Option[Saved] = None)
  private[admission] final case class CheckProgress(saved: Saved, nextAttempt: Option[Int],
    managedPending: Option[(Saved, Int)] = None)
  private[admission] final case class TerminalFailedAttempt(attempt: Int, intent: Saved, result: Saved, validation: Saved)
  private[admission] final case class OutputLimitedAttempt(attempt: Int, intent: Saved, result: Saved, validation: Saved)
  private[admission] enum TerminalOutcome {
    case Failed, TerminatedTimeout
  }
  private[admission] final case class TerminalAttempt(outcome: TerminalOutcome, attempt: Int,
    intent: Saved, result: Saved, validation: Saved)
  private[admission] final case class AdmissionResume(candidate: GoalPhaseNativeCandidate.Saved,
    validation: Saved, controller: O.State)

  private[admission] val admissionReassessmentCause = "ordered-step-admission-report-reassessment:"
  private[admission] val admissionRerunCause = "ordered-step-admission-structured-rerun:"
  private[admission] val admissionReassessmentKey = "admission-reassessment"
  private[admission] val resumeCause = "ordered-step-admission-resume-candidate:"
  private[admission] val resumeKey = "admission-current-candidate"
  private[admission] val fixCheckResumeCause = "ordered-step-fix-check-resumed:"
  private[admission] val fixCheckResumeKey = "fix-check-resumption"
  private[admission] val reconstructionReuseCause = "ordered-step-reconstructed-validation:"
  private val _report_repair_route = "report-repair"
  private val _reconstruction_reuse_key = "reconstructed-validation"

  private[admission] def stepFixCheckUnstartedC(session: F.Session, core: ActionCall.Core,
    from: InstanceRecord, checkCount: Int): Consequence[Unit] = for {
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    _ <- requireUnstartedPrerequisiteC(key => _load_c(adapter, session, core, from, key).map(_.nonEmpty), checkCount)
  } yield ()

  private[admission] def isAdmissionPrefix(cause: String): Boolean =
    cause.startsWith(admissionReassessmentCause) || cause.startsWith(admissionRerunCause) || cause.startsWith(resumeCause)

  private[admission] def isCarriedPrefix(cause: String): Boolean =
    isAdmissionPrefix(cause) || cause.startsWith(fixCheckResumeCause) ||
      cause.startsWith(GoalPhaseReviewFollowup.causePrefix) || cause.startsWith(reconstructionReuseCause)

  private def _ordinary_reconstruction_check(check: Check): Boolean =
    check.sbtKind.exists(kind => kind == WorkflowSbtValidation.Kind.Compile || kind == WorkflowSbtValidation.Kind.Test ||
      (kind == WorkflowSbtValidation.Kind.TestOnly && check.testOnlySuites.nonEmpty)) &&
      check.metadata.isEmpty && check.operation.isEmpty && check.hostIdentity.isEmpty &&
      check.dependency.isEmpty && !check.carLint

  private def _reusable_reconstruction_check(check: Check, receipt: V.Receipt): Boolean =
    _ordinary_reconstruction_check(check) &&
      (receipt.processObservation.exists(_.termination == ProcessExecutionTermination.Exited(0)) ||
        receipt.managedSbt.exists(_.exitCode.contains(0)))

  /** Successes that ended before the first failed or missing result. */
  private def _reusable_reconstruction_checks(payload: Payload): Vector[(Check, V.Receipt)] = {
    val count = payload.receipts.indices.takeWhile(index =>
      successful(payload.receipts.take(index + 1), payload.selected.take(index + 1))).size
    payload.selected.zip(payload.receipts).take(count).filter(_reusable_reconstruction_check(_, _))
  }

  /** A later failed check does not invalidate the successes before it. */
  private[admission] def reconstructionSource(saved: Saved): Boolean = {
    val p = saved.payload
    p.outcome.nonEmpty && p.qualification.isEmpty && p.dependency.isEmpty && p.dependencySource.isEmpty &&
      p.sourceConsumption.isEmpty && p.admissionReuse.isEmpty && p.lintRepairs.isEmpty &&
      _reusable_reconstruction_checks(p).nonEmpty
  }

  /** Carry the longest leading run of current checks that already succeeded with
    * the same execution binding. The position in a plan is not an input to a bound check.
    * Test metadata discovery builds its own selection, so nothing is carried into it. */
  private[admission] def reconstructionPrefixC(original: Saved, current: Payload): Consequence[Payload] = {
    val old = original.payload
    if (!reconstructionSource(original) || old.step != current.step || old.candidate != current.candidate ||
        current.qualification.nonEmpty || current.dependency.nonEmpty || current.dependencySource.nonEmpty ||
        current.sourceConsumption.nonEmpty)
      F.invalid("Reconstructed validation crosses its original successful Step, candidate or binding")
    else if (current.selected.exists(_.metadata.nonEmpty)) Consequence.success(current)
    else {
      val reusable = _reusable_reconstruction_checks(old)
      val positions = current.selected.map(check => reusable.indexWhere(_._1.sameExecutionAs(check)))
      val count = positions.takeWhile(_ >= 0).size
      val receipts = positions.take(count).map(reusable(_)._2)
      val complete = current.copy(receipts = receipts, compilerEvidence = old.compilerEvidence,
        managedCompilerEvidence = old.managedCompilerEvidence)
      Consequence.success((count to 1 by -1).map(carriedPrefix(complete, _))
        .find(value => _valid_payload(value) && successful(value.receipts, value.selected)).getOrElse(current))
    }
  }

  /** The first carried receipts with only their own compiler evidence. */
  private[admission] def carriedPrefix(prefix: Payload, count: Int): Payload = {
    val receipts = prefix.receipts.take(count)
    prefix.copy(receipts = receipts,
      compilerEvidence = prefix.compilerEvidence.filter(entry => receipts.exists(_.identity == entry.check)),
      managedCompilerEvidence = prefix.managedCompilerEvidence.filter(entry => receipts.exists(_.identity == entry.check)))
  }

  /** Why the current host cannot confirm a carried check, or nothing when it can. */
  private[admission] def reconstructionMismatch(check: Check, receipt: V.Receipt, target: SbtTarget,
    programs: Vector[Json]): Option[String] = {
    val workspace = target.workspaceId.value
    val observed = WorkflowSbtValidation.observedTarget(check.kind, target)
    val sametarget = target.scopedInput.isEmpty && receipt.executionWorkspace.forall(_ == workspace) &&
      receipt.observedTarget.forall(old => old.workspace == observed.workspace &&
        old.selectionInput == observed.selectionInput && old.validationMode.forall(observed.validationMode.contains))
    val sameprogram = programs.filter(row => row.hcursor.get[String]("target").contains(workspace) &&
      row.hcursor.get[String]("operation").contains(check.kind.wire)) match {
      case Vector(row) => receipt.sbtProgram.exists(row.hcursor.get[String]("identity").contains(_))
      case _ => false
    }
    if (!sametarget) Some("Reconstructed validation target changed for " + check.identity)
    else Option.when(!sameprogram)(
      "Reconstructed validation program changed or is unavailable for " + check.identity)
  }

  /** Cache input identity for the selected registration. Runtime-only Java selection is not captured here. */
  private[admission] def registrationInputKey(check: Check, target: SbtTarget,
    workspaces: Vector[Json], programs: Vector[Json]): Option[String] = {
    val workspace = target.workspaceId.value
    val selected = (workspaces.filter(_.hcursor.get[String]("identity").contains(workspace)),
      programs.filter(row => row.hcursor.get[String]("target").contains(workspace) &&
        row.hcursor.get[String]("operation").contains(check.kind.wire)))
    selected match {
      case (Vector(location), Vector(program)) if location.hcursor.get[String]("root").exists(_.nonEmpty) &&
          program.hcursor.get[String]("identity").exists(_.nonEmpty) &&
          program.hcursor.get[String]("sbtExecutable").exists(_.nonEmpty) &&
          program.hcursor.get[Map[String, String]]("environment").isRight &&
          program.asObject.exists(!_.contains("useHostJava")) =>
        val inputs = io.circe.Printer.noSpaces.copy(sortKeys = true).print(Json.arr(location, program))
        Some(GoalPhaseStrategy.sha256(inputs))
      case _ => None
    }
  }

  private[admission] def reportRepairReconstructionMismatch(check: Check, receipt: V.Receipt, target: SbtTarget,
    workspaces: Vector[Json], programs: Vector[Json]): Option[String] =
    reconstructionMismatch(check, receipt, target, programs).orElse {
      val expected = registrationInputKey(check, target, workspaces, programs)
      val matching = receipt.managedSbt.exists(ref => !ref.fullPassed.contains(false) &&
        ref.intent.registrationInputKey.exists(expected.contains))
      Option.when(!matching)("Report repair has no applicable successful registration input for " + check.identity)
    }

  /** A corrected interpretation carries the same capture and successful prefix. */
  private[admission] def reassessedAdmissionPrefix(payload: Payload, successorSourceRevision: String,
    structuredRerun: Boolean = false): Option[Payload] = for {
    original <- Option(payload).filter(value => _valid_payload(value) && value.admissionReuse.isEmpty && value.outcome.contains("failed"))
    oldrevision <- _positive_revision(original.sourceRevision)
    newrevision <- _positive_revision(successorSourceRevision).filter(_ > oldrevision)
    index = original.receipts.size - 1
    check <- original.selected.lift(index).filter(_.effectiveTestScope == SbtTestScope.Admission)
    if original.selected.count(_.effectiveTestScope == SbtTestScope.Admission) == 1
    if original.selected.forall(c => c.metadata.isEmpty && c.operation.isEmpty && c.hostIdentity.isEmpty && c.dependency.isEmpty && !c.carLint)
    if original.dependency.isEmpty && original.dependencySource.isEmpty && original.sourceConsumption.isEmpty && original.qualification.isEmpty
    if original.assessment.isEmpty && original.metadata.isEmpty && original.lintRepairs.isEmpty && original.dependencyExecutions.isEmpty
    if original.stopped.isEmpty && original.admissionFailures.isEmpty && original.uncertainties.isEmpty && original.newAttempts.isEmpty
    if original.selected.take(index).exists(_.kind == WorkflowSbtValidation.Kind.Compile) &&
      original.receipts.take(index).forall(r => r.processObservation.nonEmpty || r.managedSbt.nonEmpty) &&
      successful(original.receipts.take(index), original.selected)
    last <- original.receipts.lastOption.filter(r => r.identity == check.identity && r.group.isEmpty && r.externalCapture.isEmpty)
    facts <- last.sbt
    // Only the inline capture shows whether events were collected, so a managed report is never rerun here.
    effectiveReceipts <- if (structuredRerun) last.processObservation.filter(process =>
      facts.outcome == WorkflowSbtValidation.Outcome.Unverified && facts.reason.contains("InvalidReport") &&
        process.admissionEvents.isEmpty && process.termination == ProcessExecutionTermination.Exited(0) &&
        WorkflowSbtCapture.valid(process, facts)).map(_ => original.receipts.take(index))
      else _reassessed_admission(last, facts)
        .map(corrected => original.receipts.updated(index, V.withSbtFacts(last, corrected)))
    effective = original.copy(sourceRevision = newrevision.toString, receipts = effectiveReceipts, outcome = None)
    if _valid_payload(effective) && successful(effective.receipts, effective.selected)
  } yield effective

  private def _reassessed_admission(receipt: V.Receipt,
    facts: WorkflowSbtValidation.Facts): Option[WorkflowSbtValidation.Facts] =
    receipt.processObservation.flatMap(WorkflowSbtValidation.reassessAdmission(facts, _)).orElse {
      receipt.managedSbt.flatMap(_.reassessedAdmission).filter(rows =>
        facts.outcome == WorkflowSbtValidation.Outcome.Unverified && facts.reason.contains("InvalidReport") &&
          facts.admissionCases.forall(_ == rows)).map(rows =>
        facts.copy(outcome = WorkflowSbtValidation.Outcome.Succeeded, reason = None, admissionCases = Some(rows))).filter(_.valid)
    }

  /** Compare the immutable inputs of an already recorded check correction.
    * The original report classification is history. The admitted successor
    * supplies the effective classification without running the report reader again.
    */
  private[admission] def retainedAdmissionCorrectionMatches(original: Payload, corrected: Payload,
    successor: InstanceRevision): Boolean = {
    val index = original.receipts.size - 1
    val prefix = original.receipts.take(index)
    val last = original.receipts.lift(index)
    val replacement = corrected.receipts.lift(index)
    val check = original.selected.lift(index)
    original.outcome.contains("failed") && corrected.outcome.isEmpty &&
      original.sourceRevision.toLongOption.exists(revision => revision > 0 && revision < successor.value) &&
      original.uncertainties.isEmpty && original.newAttempts.isEmpty && original.stopped.isEmpty &&
      original.admissionFailures.isEmpty && original.dependency.isEmpty && original.dependencySource.isEmpty &&
      original.qualification.isEmpty && original.sourceConsumption.isEmpty &&
      check.exists(_.effectiveTestScope == SbtTestScope.Admission) &&
      original.selected.take(index).exists(_.kind == WorkflowSbtValidation.Kind.Compile) &&
      corrected == original.copy(sourceRevision = successor.value.toString, receipts = corrected.receipts, outcome = None) &&
      corrected.receipts.size == original.receipts.size && corrected.receipts.take(index) == prefix &&
      successful(corrected.receipts, corrected.selected) &&
      last.zip(replacement).exists { (before, after) =>
        before.group.isEmpty && before.externalCapture.isEmpty &&
          (before.processObservation.exists { process =>
            process.termination == ProcessExecutionTermination.Exited(0) && !process.stdout.truncated && !process.stderr.truncated
          } || before.managedSbt.exists(ref => ref.valid && ref.reassessedAdmission.exists(rows =>
            after.sbt.exists(_.admissionCases.contains(rows))))) && after.sbt.exists(facts => V.withSbtFacts(before, facts) == after) && before.sbt.zip(after.sbt).exists { (saved, effective) =>
          saved.outcome == WorkflowSbtValidation.Outcome.Unverified &&
          saved.admissionCases.forall(effective.admissionCases.contains) &&
          effective == saved.copy(outcome = effective.outcome, reason = None, admissionCases = effective.admissionCases) &&
          Set(WorkflowSbtValidation.Outcome.Succeeded, WorkflowSbtValidation.Outcome.AdmissionEmpty)(effective.outcome)
        }
      }
  }

  private def _positive_revision(value: String): Option[Long] =
    Option(value).flatMap(_.toLongOption).filter(v => v > 0 && v.toString == value)

  /** Read-only admission for the selector. No partial, unknown or completed
    * original batch may be replaced by a new qualification source namespace.
    */
  def qualificationUnstartedC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord): Consequence[Unit] = for {
    _ <- if (from == session.current && GoalPhaseQualification.noConsumption(candidate.payload) &&
        !from.causation.value.startsWith("ordered-qualification-selected:") && !isCarriedPrefix(from.causation.value)) Consequence.unit
      else F.invalid("Qualification requires the exact current unselected candidate without dependency consumption")
    _ <- if (GoalPhaseQualification.triageCompatible(controller)) Consequence.unit
      else F.invalid("Supplemental qualification does not support a Step policy permitting semantic triage")
    store <- _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from), None, Vector.empty)
    _ <- if (!store.initial.assessment.exists(_.branch == "triage")) Consequence.unit
      else F.invalid("Supplemental qualification does not support an actual triage assessment")
    _ <- if (store.initial.sourceConsumption.isEmpty && store.initial.dependency.isEmpty && store.initial.dependencySource.isEmpty)
      Consequence.unit else F.invalid("Qualification needs its separate dependency/source-consumption owner; original program coverage cannot be enlarged")
    _ <- store.preconditionsC
    _ <- Vector("selection", "check-intent-0", "check-result-0", "validation").foldLeft(Consequence.unit) { (prior, key) => for {
      _ <- prior
      saved <- store.loadC(key)
      _ <- if (saved.isEmpty) Consequence.unit else F.invalid("Qualification cannot supersede an existing validation intent or result")
    } yield () }
  } yield ()

  /** Same host-policy selection for fresh Validation and issued semantic context. */
  private[admission] def selectedChecksC(d: F.Declaration, plan: O.Plan,
    step: Option[String], phaseFixCheckDeferred: Boolean = false,
    stepFixCheckSuppression: Option[Vector[String]] = None,
    phaseFixCheckOmitted: Vector[String] = Vector("fix-check")): Consequence[Vector[Check]] = for {
    policy <- (if (step.isEmpty) d.phaseValidationPolicy else d.validationPolicy)
      .fold[Consequence[Policy]](F.invalid("selected host validation policy is absent"))(Consequence.success)
    _ <- policy.validateC
    identities <- step match {
      case None => Consequence.success(if (phaseFixCheckDeferred) plan.phaseChecks.filterNot(phaseFixCheckOmitted.contains) else plan.phaseChecks)
      case Some(identity) => plan.steps.find(_.identity == identity).map(s =>
        Consequence.success(s.checks.filterNot(id => stepFixCheckSuppression.exists(_.contains(id)))))
        .getOrElse(F.invalid("selected validation Step is absent from the actual Plan"))
    }
    available <- d.selectedSuiteChecks.fold(Consequence.success(policy.checks))(_(identities, policy.checks))
    selected <- identities.foldLeft(Consequence.success(Vector.empty[Check])) { (prior, identity) => prior.flatMap { values =>
      available.find(_.identity == identity).fold[Consequence[Vector[Check]]](
        F.invalid("required plan check has no fixed host program: " + identity))(c => Consequence.success(values :+ c))
    }}
    _ <- if (step.isEmpty && selected.exists(_.effectiveTestScope == org.goldenport.cncf.processexecution.SbtTestScope.Admission))
      F.invalid("Phase closure cannot use Admission in place of Full") else Consequence.unit
    _ <- if (step.flatMap(id => plan.steps.find(_.identity == id)).flatMap(_.actionPolicy).exists(_.kind == "code") &&
        !(selected.exists(c => c.native.isEmpty && c.kind == WorkflowSbtValidation.Kind.Compile) &&
          selected.exists(c => c.native.isEmpty && c.kind == WorkflowSbtValidation.Kind.TestOnly)) &&
        !flutterCodePolicyCompatible(selected, step.flatMap(id => plan.steps.find(_.identity == id)).map(_.ownedPaths)))
      F.invalid("code Step policy requires fixed Compile and focused TestOnly programs before execution") else Consequence.unit
    _ <- if (stepFixCheckSuppression.isEmpty &&
        step.flatMap(id => plan.steps.find(_.identity == id)).flatMap(_.actionPolicy).exists(_.scalaLint == "required") &&
        !selected.exists(_.kind == WorkflowSbtValidation.Kind.FixCheck))
      F.invalid("required Scala lint has no fixed FixCheck program before execution") else Consequence.unit
    _ <- validateCarLintSelectionC(selected, step.flatMap(id => plan.steps.find(_.identity == id)).flatMap(_.actionPolicy))
    _ <- if (d.managedValidationWorkspace.isEmpty || selected.forall(c => c.metadata.isEmpty && !c.carLint))
      Consequence.unit else F.invalid("Managed provider validation does not support metadata or CAR lint bindings")
  } yield selected.map(c => if (c.native.nonEmpty) c
    else c.copy(managedWorkspace = d.managedValidationWorkspace.orElse(c.managedWorkspace)))

  private[admission] def flutterCodePolicyCompatible(selected: Vector[Check], ownedPaths: Option[Vector[String]]): Boolean =
    selected.nonEmpty && selected.forall(_.native.exists(WorkflowFlutterValidation.bindingValid)) &&
      ownedPaths.exists(_.forall(path => !path.endsWith(".scala") && !path.endsWith(".sbt"))) &&
      selected.exists(_.native.exists(_.purpose == WorkflowValidation.Purpose.Analyze)) &&
      selected.exists(_.native.exists(_.purpose == WorkflowValidation.Purpose.Test))

  private[admission] def validateCarLintSelectionC(selected: Vector[Check],
    assessment: Option[GoalPhaseStepAssessment.Policy]): Consequence[Unit] = {
    val lint = selected.filter(_.carLint)
    val prefix = selected.dropRight(1)
    val ordered = lint.isEmpty || (lint.size == 1 && selected.last.carLint &&
      prefix.exists(_.kind == WorkflowSbtValidation.Kind.Compile) &&
      prefix.exists(c => c.kind == WorkflowSbtValidation.Kind.Test || c.kind == WorkflowSbtValidation.Kind.TestOnly))
    if (!ordered) F.invalid("CAR lint must be the final primary check after Compile and behavioral testing")
    else if (assessment.exists(p => (p.carLint == "required") != lint.nonEmpty))
      F.invalid("Step assessment and fixed CAR lint selection differ")
    else Consequence.unit
  }

  private[admission] def sourceInstructionsC(d: F.Declaration, plan: O.Plan,
    step: Option[String], phaseFixCheckDeferred: Boolean = false,
    stepFixCheckSuppression: Option[Vector[String]] = None,
    phaseFixCheckOmitted: Vector[String] = Vector("fix-check")): Consequence[String] = {
    val policy = if (step.isEmpty) d.phaseValidationPolicy else d.validationPolicy
    if (!policy.exists(_.checks.exists(_.metadata.exists(_.source.nonEmpty)))) Consequence.success("")
    else for {
      selected <- selectedChecksC(d, plan, step, phaseFixCheckDeferred, stepFixCheckSuppression, phaseFixCheckOmitted)
      owned = step.fold(plan.phaseOwnedPaths)(identity => plan.steps.find(_.identity == identity).get.ownedPaths)
      instructions <- L.instructionsC(selected, step.getOrElse("phase:" + plan.phase), owned, d.candidatePaths)
    } yield instructions
  }

  def retainedC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State,
    from: Option[InstanceRecord] = None,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    recordingPaths: Vector[String] = Vector.empty,
    allowRepairDirection: Boolean = false,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None,
    historyOnly: Boolean = false): Consequence[Option[Saved]] = for {
    store <- _store_c(session, d, core, candidate, controller, _ => Consequence.unit, from, documentPolicy, recordingPaths,
      dependencyChain, StorePurpose.ReadRetained, historyonly = historyOnly)
    retained <- store.loadC("validation")
    actual <- retained.fold(if (allowRepairDirection)
      store.pendingRepairSelectionC(if (historyOnly) Some(session.current) else None) else store.pendingSelectionC)(x => store.completedC(x).map(Some(_)))
  } yield actual

  /** Read only a terminal pre-binding Release validation at its real historical
    * source. This returns evidence, never authority to select or execute checks.
    */
  private[admission] def historicalReleaseTerminalC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: GoalPhaseNativeWorkContinuation.DependencyChain): Consequence[Saved] = {
    def _refusal_(reason: String, outcome: Option[String] = None): String =
      "explicit phase dependency requires its authenticated successor before validation; an existing check or metadata intent cannot be superseded" +
        "; historical source=" + from.revision.value + " outcome=" + outcome.getOrElse("absent") + " reason=" + reason
    for {
    _ <- if (controller.stage == O.Stage.PhaseValidation && controller.cursor == controller.plan.steps.size &&
        controller.releaseRepairActive && d.phaseDependencyValidation.nonEmpty &&
        dependencyChain.activePhaseCapture.isEmpty && dependencyChain.historicalPhase.isEmpty &&
        candidate.payload.dependency.isEmpty && candidate.payload.dependencySourceCapture.isEmpty) Consequence.unit
      else F.invalid(_refusal_("not the exact pre-binding whole-Phase source"))
    store <- _authenticated_store_c(session, d, core, candidate, controller, _ => Consequence.unit,
      Some(from), documentPolicy, recordingPaths, Some(dependencyChain))
    retained <- store.loadC("validation").flatMap(_.map(Consequence.success).getOrElse(F.invalid(_refusal_("no saved final validation"))))
    terminal = (retained.payload.outcome.contains("passed") && retained.payload.receipts.size == retained.payload.selected.size &&
      successful(retained.payload.receipts, retained.payload.selected)) ||
      (retained.payload.outcome.exists(Set("failed", "repair-required", "repair-limit-reached")) && repairable(retained.payload))
    _ <- if (terminal && retained.payload.dependency.isEmpty && retained.payload.dependencySource.isEmpty) Consequence.unit
      else F.invalid(_refusal_("not an eligible dependency-free terminal validation", retained.payload.outcome))
    completed <- store.completedC(retained)
    instances <- session.storage.bindInstancesC()(using core.executionContext)
    latest <- instances.loadC(session.current.identity)(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("native Validation instance is absent")))
    _ <- latest.validateC
    _ <- if (completed.record.revision.value < latest.revision.value) Consequence.unit
      else F.invalid(_refusal_("saved final validation is not older than the actual latest record", completed.payload.outcome))
  } yield completed
  }

  def preconditionsC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State,
    from: Option[InstanceRecord] = None,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    recordingPaths: Vector[String] = Vector.empty,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None,
    retainedReview: Option[Saved] = None): Consequence[Unit] = {
    val resumption = retainedReview.flatMap(saved => saved.payload.fixCheckResumption.map(fact => (saved, fact)))
    for {
      frontier <- resumption match {
        case None => Consequence.success(from)
        case Some((saved, fact)) => for {
          _ <- if (from.isEmpty && saved.payload.outcome.contains("passed")) Consequence.unit
            else F.invalid("Step FixCheck Review requires a passed validation without an explicit source")
          revision <- _positive_revision(saved.payload.sourceRevision).map(Consequence.success)
            .getOrElse(F.invalid("Step FixCheck Review has no valid retained validation source revision"))
          actual <- GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(revision))
          _ <- if (actual.causation.value == fixCheckResumeCause + fact.failedRevision) Consequence.unit
            else F.invalid("Step FixCheck Review crosses its actual resumption source")
        } yield Some(actual)
      }
      store <- _store_c(session, d, core, candidate, controller, _ => Consequence.unit, frontier, documentPolicy,
        recordingPaths, dependencyChain)
      _ <- resumption.fold(Consequence.unit) { case (saved, _) =>
        store.loadC("validation").flatMap { actual =>
          if (actual.contains(saved)) Consequence.unit
          else F.invalid("Step FixCheck Review differs from the retained validation outcome")
        }
      }
      _ <- store.preconditionsC
    } yield ()
  }

  /** Passive admission for the failed prerequisite frontier. Load every selected
    * original intent namespace, including metadata selection, before direction.
    * Freshness is deliberately checked after the corrected capture, not against
    * the old failed dependency bytes. */
  private[admission] def unstartedPrerequisiteC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: GoalPhaseNativeWorkContinuation.DependencyChain): Consequence[Unit] = for {
    _ <- if (controller.stage == O.Stage.Validation && from == candidate.record && !isCarriedPrefix(from.causation.value)) Consequence.unit
      else F.invalid("Prerequisite recovery requires the original ordinary candidate frontier")
    store <- _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from),
      documentPolicy, recordingPaths, Some(dependencyChain))
    _ <- requireUnstartedPrerequisiteC(key => store.loadC(key).map(_.nonEmpty), store.requested.size)
  } yield ()

  // Default preserves legacy fixture callers only; production must supply the actual selected count.
  private[admission] def requireUnstartedPrerequisiteC(present: String => Consequence[Boolean], checkCount: Int = 16): Consequence[Unit] = {
    if (checkCount <= 0) return F.invalid("Prerequisite recovery requires a positive selected check count")
    val keys = Vector("selection", "validation") ++ (0 until checkCount).toVector.flatMap(index =>
      Vector("check-intent-", "check-result-", "check-recovery-").map(_ + index))
    keys.foldLeft(Consequence.unit)((prior, key) => prior.flatMap(_ => present(key).flatMap(value =>
      if (!value) Consequence.unit else F.invalid("Prerequisite recovery refuses an already started check or selection"))))
  }

  /** The primary operation may have intervening authenticated source/authority
    * facts. Its check namespace still belongs to this actual current frontier. */
  private[admission] def unstartedPrimaryPublicationC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: GoalPhaseNativeWorkContinuation.DependencyChain): Consequence[Unit] =
    if (controller.stage != O.Stage.Validation || candidate.record.revision.value > from.revision.value)
      F.invalid("Primary publication repair has no unstarted current Validation frontier")
    else _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from),
      documentPolicy, recordingPaths, Some(dependencyChain), StorePurpose.UnstartedPrimaryPublication).map(_ => ())

  def advanceC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, acknowledgement: String => Consequence[Unit],
    from: Option[InstanceRecord] = None,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    recordingPaths: Vector[String] = Vector.empty,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None,
    prerequisiteRecovery: Boolean = false,
    qualifiedSuccessor: Option[LocalPublication.QualifiedSuccessor] = None,
    prerequisiteWait: Option[LocalPublication.Result] = None,
    existingArtifactAdoption: Option[GoalPhasePrerequisitePublicationUnknownRecovery.ExistingArtifactAdoption] = None,
    confirmedFailureSuccessor: Option[LocalPublication.ConfirmedFailureSuccessor] = None,
    primaryRepairPublication: Option[LocalPublication.ConfirmedFailureSuccessor] = None,
    hostRecovery: Option[GoalPhasePrerequisitePublicationHostRecovery.Permit] = None,
    sourceAlignment: Option[GoalPhaseDependencyPublicationSourceAlignment.Permit] = None):
      Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
    store <- _store_c(session, d, core, candidate, controller, acknowledgement, from, documentPolicy, recordingPaths, dependencyChain)
    _ <- if (GoalPhaseQualification.configured(d, controller).isEmpty || store.initial.qualification.nonEmpty) Consequence.unit
      else F.invalid("Configured qualification must be selected at the exact unstarted candidate before execution")
    _ <- if (store.initial.qualification.isEmpty || GoalPhaseQualification.triageCompatible(controller)) Consequence.unit
      else F.invalid("Supplemental qualification does not support a Step policy permitting semantic triage")
    retained <- store.loadC("validation")
    _ <- if (retained.isEmpty && store.initial.fixCheckResumption.nonEmpty) store.preconditionsC else Consequence.unit
    existingintent <- store.loadC("check-intent-0")
    unstarted = retained.isEmpty && existingintent.isEmpty && !isCarriedPrefix(store.frontier.causation.value)
    _ <- if ((prerequisiteRecovery || qualifiedSuccessor.nonEmpty || existingArtifactAdoption.nonEmpty || confirmedFailureSuccessor.nonEmpty || primaryRepairPublication.nonEmpty || hostRecovery.nonEmpty || sourceAlignment.nonEmpty) &&
        unstarted) store.preconditionsC else Consequence.unit
    prerequisite <- if (unstarted) LocalPublicationRuntime.beforeChecksC(session, d, core, candidate,
      qualifiedSuccessor, prerequisiteWait, existingArtifactAdoption, confirmedFailureSuccessor, primaryRepairPublication, hostRecovery, sourceAlignment)
      else Consequence.success(None)
    response <- prerequisite match {
      case Some(waiting) => Consequence.success(waiting)
      case None => for {
    checked <- retained match {
      case Some(value) => store.completedC(value).map(Right(_))
      case None => _checks_c(store)
    }
    result <- checked match {
      case Left(setup) => F.waitC(setup.saved.record, "ValidationSetupRequired", setup.diagnostic).map(_.copy(
        validation = Some(NativeWorkflowOperationOutput.goalValidation(setup.saved.payload))))
      case Right(actual) => for {
    evidence <- store.evidenceC(actual.payload)
    repairevidence <- if (controller.repairControl.nonEmpty && repairable(actual.payload) &&
        actual.payload.outcome.exists(Set("repair-required", "repair-limit-reached"))) for {
      inspected <- if (controller.candidate.contains(actual.payload.candidate)) Consequence.success(controller)
        else GoalPhaseNativeCandidate.observedStateC(controller, candidate.payload, documentPolicy, recordingPaths)
      reference = session.current.identity.value + ":ordered-validation:" + actual.payload.sourceRevision + ":validation"
      state <- observedStateC(inspected, actual.payload, reference, GoalPhaseNativeCandidate.workPaths(candidate.payload))
      recorded <- GoalPhaseRuntimeRepairControl.recordC(d, core, session.current.identity.value,
        ContextReference(reference, "1"), "failed", GoalPhaseRuntimeRepairControl.facts(state))
    } yield recorded else Consequence.success(Vector.empty[org.simplemodeling.textus.smworkflow.value.EvidenceRecordingState])
    journal <- DevelopmentJournalAssessment.recordC(d, core, session.current.identity.value, actual.payload)
    wire <- F.waitC(actual.record, if (controller.cursor == controller.plan.steps.size)
      "Whole-Phase native validation" else "Ordered Step native validation", actual.payload.outcome match {
      case Some("passed") if actual.payload.assessment.exists(_.branch == "admit") && !controller.stepReviewRequired =>
        "Actual checks passed and formal Step admission is retained. Triage and detailed review were not executed; native commit authority and closure remain separate."
      case Some("passed") if actual.payload.assessment.exists(_.branch == "triage") =>
        "Actual required native checks passed; selected semantic uncertainty requires bounded triage. Independent review and closure are not accepted."
      case Some("passed") if actual.payload.assessment.exists(_.branch == "decision") =>
        "Actual checks passed; the retained immediate observation requires judgment before continuation."
      case Some("passed") => "Actual required native checks passed. Independent review work, acceptance and Step/Phase closure remain unfinished."
      case Some("repair-required") => "Actual terminated selected Step check failure is retained for assigned semantic repair. Fresh native inspection, checks and independent review remain unfinished."
      case Some("repair-limit-reached") => "Actual terminated selected Step check failure exhausted the positive repair window. Only verified Human ContinueRepairs can renew that window; the original diagnostics remain retained."
      case Some("failed") => "Actual failed or indeterminate checks are retained at Decision. No automatic replay or review acceptance."
      case Some("incomplete") => "Actual output-limited incomplete checks and retained raw prefixes are saved at Decision. Describe validation repair for a concrete independently admitted corrective Plan."
      case _ if continuable(actual) && actual.payload.stopped.lastOption.exists(r =>
          actual.payload.selected.lift(actual.payload.receipts.size).exists(_.identity == r.identity)) =>
        "The selected native check is confirmed not-executed after bounded runtime startup recovery; no product result exists. After preparation correction, the next ordinary Advance uses the standing selected scope."
      case _ if actual.payload.admissionFailures.lastOption.exists(f =>
          actual.payload.selected.lift(actual.payload.receipts.size).exists(_.identity == f.checkIdentity)) =>
        "The owning UoW rejected admission before execution: " + actual.payload.admissionFailures.last.diagnostic +
          ". After host preparation correction, the next ordinary Advance creates a new selected check attempt."
      case _ if actual.payload.uncertainties.nonEmpty =>
        "The owning UoW retained an uncertain check: " + actual.payload.uncertainties.last.diagnostic +
          ". No automatic replay. Describe validation recovery for an explicit independent Human decision about a NEW attempt."
      case _ => "A native check intent has no recorded result. Observe or request a genuine decision; checks are not automatically replayed."
    })
  } yield wire.copy(validation = Some(NativeWorkflowOperationOutput.goalValidation(actual.payload)
    .copy(evidenceRecording = evidence ++ repairevidence, assessmentJournal = journal)))
    }
  } yield result
    }
  } yield response

  private[admission] def recoveryTargetC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None):
    Consequence[GoalPhaseValidationRecovery.RecoveryTarget] =
    _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from), documentPolicy, recordingPaths, dependencyChain)
      .flatMap(_.recoveryTargetC)

  private[admission] def repairRecoveryTargetC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None):
    Consequence[GoalPhaseValidationRecovery.RecoveryTarget] =
    _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from), documentPolicy, recordingPaths, dependencyChain)
      .flatMap(_.repairRecoveryTargetC)

  private[admission] def appendRecoveryC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    expected: GoalPhaseValidationRecovery.RecoveryTarget, authorization: NewAttempt,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None): Consequence[Saved] =
    _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from), documentPolicy, recordingPaths, dependencyChain)
      .flatMap(_.appendRecoveryC(expected, authorization))

  private[admission] def deferrableReviewTestsC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: GoalPhaseNativeWorkContinuation.DependencyChain,
    expected: GoalPhaseValidationRecovery.RecoveryTarget): Consequence[Saved] =
    _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from), documentPolicy, recordingPaths,
      Some(dependencyChain)).flatMap(_.deferrableReviewTestsC(expected))

  private[admission] def observeReviewFollowupFailureC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: GoalPhaseNativeWorkContinuation.DependencyChain, evidence: GoalPhaseReviewFollowupFailure.Evidence):
    Consequence[Saved] =
    _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from), documentPolicy, recordingPaths,
      Some(dependencyChain)).flatMap(_.observeReviewFollowupFailureC(evidence))

  /** Read-only proof for the original Decision, including every retained prior attempt. */
  private[admission] def terminalFailedAttemptC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, failed: Saved,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None): Consequence[TerminalFailedAttempt] =
    terminalAttemptC(session, d, core, candidate, controller, failed, TerminalOutcome.Failed, dependencyChain)
      .map(value => TerminalFailedAttempt(value.attempt, value.intent, value.result, value.validation))

  private def _empty_supplemental_source_c(session: F.Session, failed: Saved): Consequence[InstanceRecord] = for {
    revision <- _positive_revision(failed.payload.sourceRevision).map(Consequence.success)
      .getOrElse(F.invalid("Supplemental TestOnly source revision is invalid"))
    source <- GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(revision))
    _ <- if (source.causation.value.startsWith("ordered-qualification-selected:"))
      Consequence.unit else F.invalid("Supplemental TestOnly must originate in an ordinary qualification only once")
  } yield source

  private[admission] def emptySupplementalAttemptC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, failed: Saved,
    chain: Option[GoalPhaseNativeWorkContinuation.DependencyChain]): Consequence[(Saved, Saved)] = for {
    source <- _empty_supplemental_source_c(session, failed)
    selected <- controller.emptySupplementalValidationSourceC(failed.payload.candidate, _reference(source, "validation").identity)
    store <- _store_c(session, d, core, candidate, selected, _ => Consequence.unit, Some(source), None,
      Vector.empty, chain, StorePurpose.ReadRetained, historyonly = true)
    proof <- store.emptySupplementalC(failed)
  } yield proof

  private[admission] def emptySupplementalSuites(payload: Payload): Option[Vector[String]] = for {
    selected <- Option(payload).filter(p => p.outcome.contains("failed") && p.receipts.size > 1 &&
      p.receipts.size == p.selected.size && successful(p.receipts.dropRight(1), p.selected) &&
      p.metadata.isEmpty && p.lintRepairs.isEmpty)
    qualification <- selected.qualification.map(_.target).filter(t =>
      t.scope.startsWith("phase:") && t.priorReleaseFull.isEmpty &&
        GoalPhaseQualification.orderedChecks(t) == selected.selected)
    check <- selected.selected.lastOption.filter(c => c.kind == WorkflowSbtValidation.Kind.TestOnly &&
      c.metadata.isEmpty && c.dependency.isEmpty && c.operation.isEmpty && qualification.supplemental.contains(c))
    receipt <- selected.receipts.lastOption.filter(r => r.identity == check.identity && V.storedProductOutputValid(r))
    process <- receipt.processObservation.filter(_.termination == ProcessExecutionTermination.Exited(0))
    _ <- receipt.sbt.filter(f => f.kind == check.kind && f.outcome == WorkflowSbtValidation.Outcome.Unverified &&
      f.reason.contains("ZeroTests") && WorkflowSbtCapture.valid(process, f))
    host <- io.circe.parser.parse(qualification.hostPlan).toOption
    program <- GoalPhaseEmptySupplementalRepair.program(host, check).filter(_.hcursor.get[String]("identity")
      .contains(process.safeProgramIdentity))
    classes <- program.hcursor.get[Vector[String]]("testClasses").toOption.filter(_.nonEmpty)
    report = SbtTestReassessment.assess(classes, process)
    if report.selection == SbtTestSelectionResult.Rejected(SbtTestSelectionFailure.ZeroTests) &&
      report.observation.captureComplete && report.observation.testsRun.contains(0L) &&
      report.observation.completedSuites.contains(0L) && report.observation.failed.contains(0L)
  } yield classes

  /** Both repair sources use the ordinary retained intent/result reconciliation.
    * The closed outcome is checked before loading and never inferred from exit 143.
    */
  private[admission] def terminalAttemptC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, failed: Saved,
    expected: TerminalOutcome,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None): Consequence[TerminalAttempt] = for {
    entry <- session.current.history.filter(_.revision.value.toString == failed.payload.sourceRevision) match {
      case Vector(value) => Consequence.success(value)
      case _ => F.invalid("known failed validation source is absent or ambiguous")
    }
    source <- GoalPhaseNativeHistory.prefixC(session.current, entry.revision)
    store <- _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(source), None, Vector.empty, dependencyChain)
    terminal <- store.terminalAttemptC(failed, expected)
  } yield terminal

  private[admission] def outputLimitedAttemptC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, limited: Saved,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None): Consequence[OutputLimitedAttempt] = for {
    entry <- session.current.history.filter(_.revision.value.toString == limited.payload.sourceRevision) match {
      case Vector(value) => Consequence.success(value)
      case _ => F.invalid("output-limited validation source is absent or ambiguous")
    }
    source <- GoalPhaseNativeHistory.prefixC(session.current, entry.revision)
    store <- _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(source), None, Vector.empty, dependencyChain)
    actual <- store.actualTerminalAttemptC(limited, "incomplete", outputLimited(limited.payload))
  } yield OutputLimitedAttempt(actual._1, actual._2, actual._3, actual._4)

  private[admission] def continueAdmissionReassessmentC(session: F.Session, d: F.Declaration,
    core: ActionCall.Core, candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    failed: Saved, documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    dependencyChain: GoalPhaseNativeWorkContinuation.DependencyChain, retained: Option[InstanceRecord] = None,
    structuredRerun: Boolean = false):
    Consequence[(Saved, O.State)] = for {
    originalrevision <- _positive_revision(failed.payload.sourceRevision).filter(_ < from.revision.value)
      .map(Consequence.success).getOrElse(F.invalid("Step Admission reassessment has no earlier actual validation source"))
    original <- GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(originalrevision))
    state <- controller.continueStepAdmissionReassessmentC(_reference(original, "validation").identity)
    _ <- if (failed.record == from && from.lifecycle == Lifecycle.Active && from.suspension.isEmpty &&
        from.currentProgression.contains(ProgressionReference("phase.Decision")) &&
        candidate.payload.step == failed.payload.step && candidate.payload.candidate.contains(failed.payload.candidate) &&
        state.candidate == candidate.payload.candidate && candidate.payload.committedWork.isEmpty &&
        GoalPhaseQualification.configured(d, state).isEmpty &&
        !isAdmissionPrefix(original.causation.value) && from.revision.value < Long.MaxValue)
      Consequence.unit else F.invalid("Step Admission reassessment crosses its actual Step candidate or Decision")
    cause = (if (structuredRerun) admissionRerunCause else admissionReassessmentCause) + originalrevision
    successor <- from.appendC(from.revision, F.history(from, "phase.Validation", cause))
    event = if (structuredRerun) "step-admission-structured-rerun" else "step-admission-report-reassessed"
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits("Decision", event, "Validation"))
      Consequence.unit else F.invalid("Step Admission reassessment is not a declared GoalPhase transition")
    effective <- retained match {
      case Some(record) => for {
        _ <- if (record == successor) Consequence.unit else F.invalid("Step Admission reassessment has an unrelated successor")
        store <- _store_c(session, d, core, candidate, state, _ => Consequence.unit, Some(record), documentPolicy,
          recordingPaths, Some(dependencyChain), historyonly = true)
        expected <- reassessedAdmissionPrefix(failed.payload, record.revision.value.toString, structuredRerun).map(Consequence.success)
          .getOrElse(F.invalid("Retained reassessment has no exact former Admission receipt"))
        _ <- if (store.initial == expected) Consequence.unit else F.invalid("Retained reassessment changes the original validated prefix")
      } yield Saved(record, store.initial)
      case None => for {
        _ <- if (session.current == from) Consequence.unit else F.invalid("Step Admission reassessment omits later actual native history")
        store <- _store_c(session, d, core, candidate, state, _ => Consequence.unit, Some(original), documentPolicy,
          recordingPaths, Some(dependencyChain), historyonly = true)
        expected <- store.reassessedAdmissionC(from, successor.revision.value.toString, structuredRerun)
        actual <- store.loadC("validation")
        _ <- if (actual.contains(failed)) Consequence.unit else F.invalid("Step Admission reassessment crosses its original validation result")
        _ <- if (!structuredRerun) Consequence.unit else for {
          _ <- requireStructuredAdmissionProducerC(core)
          parent <- B.parentC(controller.tipSnapshot, candidate.payload.continuation)
          _ <- _selected_candidate_current_c(d, core, candidate, controller, failed, parent)
          _ <- _reconstruction_programs_c(d, core, expected)
        } yield ()
        adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
        appended <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
          _reference(successor, admissionReassessmentKey), from, from.revision, F.history(from, "phase.Validation", cause),
          TypedValue(codec.typeIdentity, expected)),
          ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
        _ <- if (appended.receipt.next == successor && appended.receipt.payload.value == expected) Consequence.unit
          else F.invalid("Step Admission reassessment changes its actual successor or validated prefix")
      } yield Saved(successor, expected)
    }
  } yield effective -> state

  private[admission] def requireStructuredAdmissionProducerC(core: ActionCall.Core): Consequence[Unit] = for {
    workspace <- WorkspaceId.parseC("sm-workflow-repository")
    path <- org.goldenport.cncf.workspace.WorkspaceFilePath.parseC(
      org.goldenport.cncf.processexecution.SbtAdmissionEventCapture.producerPath)
    observed <- WorkflowFileExecution.readTextC(core, org.goldenport.cncf.workspace.FileTarget(workspace), path)
    _ <- if (observed.text.exists(_.nonEmpty)) Consequence.unit
      else F.invalid("Structured Admission producer is unavailable in the selected repository")
  } yield ()

  /** The old reassessment remains at its exact historical candidate. Its immediate
    * successor binds reuse to a separately observed current Step candidate. */
  private[admission] def associateAdmissionC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord, reassessment: Saved,
    proof: Option[GoalPhaseAdmissionResumeCandidate.Proof], retained: Option[InstanceRecord] = None): Consequence[AdmissionResume] = for {
    _ <- if (from == reassessment.record && from.lifecycle == Lifecycle.Active && from.suspension.isEmpty &&
        from.currentProgression.contains(ProgressionReference("phase.Validation")) && from.revision.value < Long.MaxValue &&
        candidate.payload.step == reassessment.payload.step && candidate.payload.candidate.contains(reassessment.payload.candidate) &&
        candidate.payload.committedWork.isEmpty && controller.candidate == candidate.payload.candidate &&
        GoalPhaseQualification.configured(d, controller).isEmpty) Consequence.unit
      else F.invalid("Step Admission candidate association crosses its original reassessment")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    current <- _actual_record_c(session, core, from)
    source <- _load_admission_reassessment_c(adapter, session, core, current, from)
    _ <- if (source._2 == reassessment) Consequence.unit else F.invalid("Step Admission candidate association differs from its actual reassessment")
    _ <- requireUnstartedPrerequisiteC(key => _load_c(adapter, session, core, from, key).map(_.nonEmpty),
      reassessment.payload.selected.size)
    cause = resumeCause + from.revision.value
    entry = F.history(from, "phase.Validation", cause)
    successor <- from.appendC(from.revision, entry)
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits("Validation", "step-admission-current-candidate", "Validation"))
      Consequence.unit else F.invalid("Step Admission candidate association is not a declared GoalPhase transition")
    existing <- (proof, retained) match {
      case (Some(_), None) if current == from && session.current == from => Consequence.success(Option.empty[Saved])
      case (None, Some(record)) if record == successor =>
        _load_c(adapter, session, core, successor, resumeKey).flatMap(
          _.filter(_.record == successor).map(saved => Consequence.success(Option(saved)))
            .getOrElse(F.invalid("Step Admission candidate association has no exact retained receipt")))
      case _ => F.invalid("Step Admission candidate association has a stale or unrelated frontier")
    }
    captured <- proof.orElse(existing.flatMap(_.payload.admissionReuse.map(_.proof))).map(Consequence.success)
      .getOrElse(F.invalid("Step Admission candidate association has no retained proof"))
    payload <- _resume_payload_c(source._1, reassessment, successor, captured, controller.tipSnapshot)
    state <- controller.continueStepAdmissionCandidateC(reassessment.payload.candidate, captured.continuation, captured.snapshot)
    selected = candidate.copy(record = successor, payload = candidate.payload.copy(candidate = Some(captured.snapshot),
      continuation = Some(captured.continuation)))
    _ <- existing match {
      case Some(saved) => if (saved.payload == payload) Consequence.unit
        else F.invalid("Retained Step Admission candidate association differs from its original checks or proof")
      case None => for {
        _ <- GoalPhaseAdmissionResumeCandidate.currentC(d, core, selected, state, captured, reassessment.payload.candidate)
        appended <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
          _reference(successor, resumeKey), from, from.revision, entry, TypedValue(codec.typeIdentity, payload)),
          ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
        _ <- if (appended.receipt.next == successor && appended.receipt.payload.value == payload) Consequence.unit
          else F.invalid("Step Admission candidate association changed its successor or receipt")
      } yield ()
    }
  } yield AdmissionResume(selected, Saved(successor, payload), state)

  private[admission] def admissionReuseCurrentC(d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, saved: Saved): Consequence[Unit] =
    saved.payload.admissionReuse match {
      case None => Consequence.unit
      case Some(reuse) => for {
        _ <- _admission_reuse_candidate_c(candidate, controller, saved.payload, reuse)
        _ <- GoalPhaseAdmissionResumeCandidate.currentC(d, core, candidate, controller, reuse.proof, reuse.originalCandidate)
      } yield ()
    }

  private def _admission_reuse_candidate_c(candidate: GoalPhaseNativeCandidate.Saved, controller: O.State,
    payload: Payload, reuse: AdmissionReuse): Consequence[Unit] =
    if (candidate.record.revision.value.toString == payload.fixCheckResumption.fold(payload.sourceRevision)(_.validationSourceRevision) &&
        candidate.record.causation.value == resumeCause + reuse.reassessmentRevision &&
        candidate.payload.step == payload.step && candidate.payload.committedWork.isEmpty &&
        candidate.payload.candidate.contains(reuse.proof.snapshot) &&
        candidate.payload.continuation.contains(reuse.proof.continuation) && controller.candidate.contains(reuse.proof.snapshot) &&
        GoalPhaseAdmissionResumeCandidate.valid(reuse.proof, controller.tipSnapshot, reuse.originalCandidate)) Consequence.unit
    else F.invalid("Step Admission reuse crosses its associated native candidate")

  private def _load_admission_reassessment_c(adapter: WorkflowManagedMechanicalTransition[Payload], session: F.Session,
    core: ActionCall.Core, current: InstanceRecord, reassessment: InstanceRecord): Consequence[(Long, Saved)] = for {
    _ <- if (reassessment.causation.value.startsWith(admissionReassessmentCause)) Consequence.unit
      else F.invalid("Step Admission candidate association has no original reassessment")
    revision <- _positive_revision(reassessment.causation.value.stripPrefix(admissionReassessmentCause))
      .filter(_ < reassessment.revision.value - 1).map(Consequence.success)
      .getOrElse(F.invalid("Step Admission reassessment has no earlier original validation source"))
    original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(revision))
    decision <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(reassessment.revision.value - 1))
    _ <- if (!isAdmissionPrefix(original.causation.value) && original.suspension.isEmpty &&
        original.currentProgression.contains(ProgressionReference("phase.Validation")) && decision.suspension.isEmpty &&
        decision.currentProgression.contains(ProgressionReference("phase.Decision"))) Consequence.unit
      else F.invalid("Step Admission candidate association crosses its original validation Decision")
    _ <- _adjacent_record_c(decision, reassessment, admissionReassessmentCause + revision,
      Some(ProgressionReference("phase.Validation")))
    failed <- _load_c(adapter, session, core, original, "validation").flatMap(
      _.filter(_.record == decision).map(Consequence.success)
        .getOrElse(F.invalid("Step Admission candidate association has no original validation result")))
    seed <- _load_c(adapter, session, core, reassessment, admissionReassessmentKey).flatMap(
      _.filter(_.record == reassessment).map(Consequence.success)
        .getOrElse(F.invalid("Step Admission candidate association has no actual reassessment receipt")))
    _ <- if (retainedAdmissionCorrectionMatches(failed.payload, seed.payload, reassessment.revision))
      Consequence.unit else F.invalid("Step Admission candidate association changes its retained validation prefix")
  } yield revision -> seed

  private def _resume_payload_c(originalrevision: Long, reassessment: Saved, successor: InstanceRecord,
    proof: GoalPhaseAdmissionResumeCandidate.Proof, anchor: O.Snapshot): Consequence[Payload] = {
    val original = reassessment.payload.candidate
    if (!GoalPhaseAdmissionResumeCandidate.valid(proof, anchor, original))
      F.invalid("Step Admission candidate association has no valid current candidate proof")
    else {
      val reuse = AdmissionReuse(originalrevision.toString, reassessment.record.revision.value.toString, original, proof)
      val payload = reassessment.payload.copy(sourceRevision = successor.revision.value.toString,
        candidate = proof.snapshot, admissionReuse = Some(reuse))
      if (_valid_payload(payload)) Consequence.success(payload)
      else F.invalid("Step Admission candidate association has an invalid effective validation payload")
    }
  }

  private[admission] def resumeSuppressedFixCheckC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord, failed: Saved,
    retained: Option[InstanceRecord] = None): Consequence[AdmissionResume] = for {
    _ <- if (from.identity == failed.record.identity && from.suspension.isEmpty &&
        failed.record.revision.value <= from.revision.value && candidate.payload.candidate.contains(failed.payload.candidate) &&
        candidate.payload.step == failed.payload.step && controller.plan.steps.lift(controller.cursor).exists(_.identity == failed.payload.step))
      Consequence.unit else F.invalid("Step FixCheck resumption crosses its actual failed candidate or pending work")
    _ <- if (retained.nonEmpty || (session.current == from && GoalPhaseStepFixCheckSuppression.configuration(d).nonEmpty))
      Consequence.unit else F.invalid("Step FixCheck resumption requires a disabled host policy at the current frontier")
    parent <- B.parentC(controller.tipSnapshot, candidate.payload.continuation)
    entry = F.history(from, "phase.Validation", fixCheckResumeCause + failed.record.revision.value)
    successor <- from.appendC(from.revision, entry)
    effective <- _resumed_fix_check_payload_c(failed, successor)
    state <- controller.resumeSuppressedStepFixCheckC(effective.candidate, parent,
      Vector(effective.fixCheckResumption.get.omitted))
    _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits(controller.stage.toString,
      "step-fix-check-resumed", "Validation")) Consequence.unit
      else F.invalid("Step FixCheck resumption is not a declared GoalPhase transition")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    _ <- retained match {
      case Some(record) if record == successor =>
        _load_c(adapter, session, core, successor, fixCheckResumeKey).flatMap {
          case Some(actual) if actual.record == successor && actual.payload == effective => Consequence.unit
          case _ => F.invalid("Step FixCheck resumption has no exact retained successful prefix")
        }
      case Some(_) => F.invalid("Step FixCheck resumption crosses its actual successor")
      case None => for {
        _ <- if (GoalPhaseQualification.configured(d, state).isEmpty) Consequence.unit
          else F.invalid("Step FixCheck resumption would cross a newly configured qualification policy")
        selected <- selectedChecksC(d, controller.plan, Some(effective.step),
          stepFixCheckSuppression = state.stepFixCheckSuppression)
        _ <- if (selected == effective.selected) Consequence.unit
          else F.invalid("The remaining fixed host checks differ from the actual failed Step")
        _ <- _selected_candidate_current_c(d, core, candidate, controller, failed, parent)
        actual <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
          _reference(successor, fixCheckResumeKey), from, from.revision, entry, TypedValue(codec.typeIdentity, effective)),
          ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
        _ <- if (actual.receipt.next == successor && actual.receipt.payload.value == effective) Consequence.unit
          else F.invalid("Step FixCheck resumption changed its successor or evidence")
      } yield ()
    }
  } yield AdmissionResume(candidate, Saved(successor, effective), state)

  private[admission] def reselectReviewTestsC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    failed: Saved, documentpolicy: Option[GoalPhaseDocumentProgress.Policy], paths: Vector[String],
    chain: GoalPhaseNativeWorkContinuation.DependencyChain, supplied: Option[GoalPhaseReviewTestReselection.Direction],
    replay: Option[InstanceRecord]): Consequence[AdmissionResume] = for {
    _ <- if (from == failed.record && from.suspension.isEmpty && from.lifecycle == Lifecycle.Active &&
        candidate.payload.candidate.contains(failed.payload.candidate) &&
        candidate.record.identity == from.identity && GoalPhaseQualification.noConsumption(candidate.payload) &&
        failed.payload.outcome.contains("failed") && failed.payload.selected.size == failed.payload.receipts.size &&
        failed.payload.selected.size > 1 && successful(failed.payload.receipts.dropRight(1), failed.payload.selected) &&
        failed.payload.reviewFollowupFailure.isEmpty && failed.payload.admissionReuse.isEmpty &&
        failed.payload.fixCheckResumption.isEmpty && failed.payload.metadata.isEmpty)
      Consequence.unit else F.invalid("Review TestOnly reselection crosses its completed supplemental Step candidate")
    old <- failed.payload.qualification.map(_.target).map(Consequence.success)
      .getOrElse(F.invalid("Review TestOnly reselection requires an original fixed supplemental selection"))
    program <- GoalPhaseReviewFollowup.captured(old).collect { case Vector(value) => value }
      .map(Consequence.success).getOrElse(F.invalid("Review TestOnly reselection requires one original fixed TestOnly program"))
    _ <- if (failed.payload.selected == (old.required :+ GoalPhaseReviewFollowup.check(program))) Consequence.unit
      else F.invalid("Review TestOnly reselection cannot exclude a required check")
    revision <- _positive_revision(failed.payload.sourceRevision).map(Consequence.success)
      .getOrElse(F.invalid("Review TestOnly reselection has no original source revision"))
    origin <- GoalPhaseNativeHistory.prefixC(from, InstanceRevision(revision))
    state <- controller.continueStepAdmissionReassessmentC(_reference(origin, "validation").identity)
    store <- _store_c(session, d, core, candidate, state, _ => Consequence.unit, Some(origin), documentpolicy,
      paths, Some(chain), StorePurpose.ReadRetained, historyonly = true)
    _ <- store.completedC(failed)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    entry = F.history(from, "phase.Validation", GoalPhaseReviewTestReselection.causePrefix + from.revision.value)
    next <- from.appendC(from.revision, entry)
    saved <- replay match {
      case Some(actual) if actual == next && supplied.isEmpty =>
        _load_c(adapter, session, core, next, GoalPhaseReviewFollowup.seedKey).flatMap(
          _.filter(_.record == next).map(value => Consequence.success(Some(value)))
            .getOrElse(F.invalid("Review TestOnly reselection has no retained direction")))
      case None if session.current == from && supplied.nonEmpty => Consequence.success(Option.empty[Saved])
      case _ => F.invalid("Review TestOnly reselection no longer addresses the current completed Decision")
    }
    kept = saved.flatMap(_.payload.qualification.flatMap(q => GoalPhaseReviewTestReselection.captured(q.target)))
    direction <- supplied.orElse(kept.map(_.direction)).map(Consequence.success)
      .getOrElse(F.invalid("Review TestOnly reselection has no exact named exclusion"))
    _ <- if (direction.sourceRevision == revision && direction.completedRevision == from.revision.value &&
        direction.head == failed.payload.candidate.head && direction.tree == failed.payload.candidate.tree &&
        program.classes.contains(direction.suite)) Consequence.unit
      else F.invalid("Review TestOnly reselection crosses the original check, completed revision or candidate")
    cases <- GoalPhaseReviewTestReselection.remainingCases(direction, program, failed.payload.receipts.last)
    selection <- kept match {
      case Some(value) if value.original == program && value.remainingCases == cases => Consequence.success(value)
      case Some(_) => F.invalid("Retained TestOnly reselection differs from its original complete report")
      case None => for {
        _ <- if (GoalPhaseQualification.configured(d, state).isEmpty && GoalPhaseQualification.triageCompatible(state))
          Consequence.unit else F.invalid("Review TestOnly reselection crosses current qualification or triage")
        current <- selectedChecksC(d, controller.plan, Some(failed.payload.step),
          stepFixCheckSuppression = controller.stepFixCheckSuppression)
        _ <- if (current == old.required) Consequence.unit
          else F.invalid("Required Step checks differ from the authenticated successful prefix")
        _ <- _selected_candidate_current_c(d, core, candidate, controller, failed, controller.candidateBase)
        available <- GoalPhaseReleaseFocusedTests.programsC(d, core)
        _ <- if (available.contains(program)) Consequence.unit
          else Consequence.configurationInvalid("Review TestOnly reselection needs its original exact registered program and workspace")
        suites = program.classes.filterNot(_ == direction.suite)
        programs <- if (suites.isEmpty) Consequence.success(Vector.empty)
          else GoalPhaseReviewFollowup.selectC(suites, failed.payload.selected, available)
        maxOrdinal = (failed.payload.selected.map(_.ordinal) ++ programs.map(_.ordinal)).max
        _ <- if (maxOrdinal < Int.MaxValue - cases.size && (programs.nonEmpty || cases.nonEmpty))
          Consequence.unit else F.invalid("Review TestOnly reselection has no finite positive replacement")
      } yield GoalPhaseReviewTestReselection.Selection(direction, program, programs, cases, maxOrdinal + 1)
    }
    target = old.copy(frontierRevision = from.revision.value, policyRevision = "2",
      hostPlan = GoalPhaseReviewTestReselection.capture(selection), supplemental = selection.supplemental)
    effective = failed.payload.copy(sourceRevision = next.revision.value.toString, selected = GoalPhaseQualification.orderedChecks(target),
      receipts = failed.payload.receipts.dropRight(1), outcome = None, assessment = None,
      qualification = Some(GoalPhaseQualification.Selection(target)))
    _ <- if (GoalPhaseReviewTestReselection.captured(target).contains(selection) && _valid_payload(effective) &&
        domain.statemachine.GoalPhaseRunLifecycle.permits("Decision", "review-test-only-reselected", "Validation"))
      Consequence.unit else F.invalid("Review TestOnly reselection has an invalid retained successor")
    _ <- saved match {
      case Some(value) if value.payload == effective => Consequence.unit
      case Some(_) => F.invalid("Review TestOnly reselection changed its retained prefix")
      case None => adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
        _reference(next, GoalPhaseReviewFollowup.seedKey), from, from.revision, entry, TypedValue(codec.typeIdentity, effective)),
        ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext).flatMap { actual =>
          if (actual.receipt.next == next && actual.receipt.payload.value == effective) Consequence.unit
          else F.invalid("Review TestOnly reselection changed before it was retained")
        }
    }
  } yield AdmissionResume(candidate, Saved(next, effective), state)

  private[admission] def reviewFollowupC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord,
    original: Saved, suites: Vector[String], replay: Option[InstanceRecord] = None,
    evidenceGap: Boolean = false, pendingDecision: Option[GoalPhaseOrderedHumanDecision.Source] = None): Consequence[AdmissionResume] = for {
    previous <- Consequence.success(original.payload.qualification.map(_.target))
    _ <- if (previous.forall(target => target.sessionId == from.identity.value &&
        target.participant == session.participantIdentity && target.planIdentity == controller.plan.identity &&
        target.planRevision == controller.plan.revision && target.generation < controller.generation &&
        target.candidateRevision == candidate.record.revision.value &&
        GoalPhaseReviewTestReselection.captured(target).exists(scope =>
          suites.forall(name => !scope.original.classes.contains(name))) &&
        GoalPhaseQualification.orderedChecks(target) == original.payload.selected)) Consequence.unit
      else F.invalid("Review follow-up requires the exact successful reselection and a newly selected suite")
    _ <- if (pendingDecision.fold(from.suspension.isEmpty)(question => evidenceGap &&
        from.revision == question.from.revision.next && from.suspension.exists(boundary =>
          boundary.continuationIdentity.value == GoalPhaseOrderedHumanDecision.identity(question).value))) Consequence.unit
      else F.invalid("Review validation cannot supersede a different or nontechnical Decision")
    _ <- if ((GoalPhaseReviewFollowup.suitesValid(suites) || (suites.isEmpty && replay.nonEmpty)) &&
        from.lifecycle == Lifecycle.Active && candidate.payload.candidate.contains(original.payload.candidate) &&
        candidate.record.identity == from.identity && original.record.identity == from.identity &&
        original.record.revision.value <= from.revision.value &&
        original.payload.outcome.contains("passed") &&
        original.payload.receipts.size == original.payload.selected.size &&
        successful(original.payload.receipts, original.payload.selected) &&
        original.payload.admissionReuse.isEmpty && original.payload.fixCheckResumption.isEmpty &&
        original.payload.metadata.isEmpty &&
        original.payload.selected.forall(c => c.metadata.isEmpty && c.operation.isEmpty && c.hostIdentity.isEmpty && c.dependency.isEmpty) &&
        original.payload.sourceConsumption.isEmpty && GoalPhaseQualification.noConsumption(candidate.payload))
      Consequence.unit else F.invalid("Review follow-up requires a complete ordinary successful native Step prefix")
    reference = from.identity.value + ":ordered-validation:" + original.payload.sourceRevision + ":validation"
    state <- controller.reviewFollowupValidationC(original.payload.candidate, reference, evidenceGap)
    cause = GoalPhaseReviewFollowup.causePrefix + original.record.revision.value
    entry = F.history(from, "phase.Validation", cause)
    next <- from.appendC(from.revision, entry)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    supersession <- pendingDecision.fold(
      Consequence.success(Option.empty[WorkflowManagedDecisionSupersession[GoalPhaseOrderedHumanDecision.Input, Payload]]))(_ =>
        session.storage.bindDecisionSupersessionC(GoalPhaseOrderedHumanDecision.completionOperation,
          GoalPhaseOrderedHumanDecision.inputCodec, codec).map(Some(_)))
    retained <- replay.fold(Consequence.success(Option.empty[Payload])) { record =>
      if (record != next) F.invalid("Review follow-up crosses its exact successor")
      else _review_followup_seed_c(session, core, adapter, next).map(Some(_))
    }
    programs <- replay match {
      case Some(_) => for {
        captured <- retained.flatMap(_.qualification).flatMap(q => GoalPhaseReviewFollowup.captured(q.target))
          .filter(p => suites.isEmpty || p.flatMap(_.classes).toSet == suites.toSet)
          .map(Consequence.success).getOrElse(F.invalid("Retained review TestOnly selection crosses the independent request"))
      } yield captured
      case None => for {
        _ <- if (session.current == from && GoalPhaseQualification.configured(d, controller).isEmpty &&
            GoalPhaseQualification.triageCompatible(state)) Consequence.unit
          else F.invalid("Review follow-up crosses current qualification, triage or active work")
        selected <- selectedChecksC(d, controller.plan, Some(original.payload.step),
          stepFixCheckSuppression = state.stepFixCheckSuppression)
        _ <- if (selected == previous.fold(original.payload.selected)(_.required)) Consequence.unit
          else F.invalid("Current selected checks differ from the successful review prefix")
        _ <- _selected_candidate_current_c(d, core, candidate, controller, original, controller.candidateBase)
        _ <- if (suites.forall(GoalPhaseReviewFollowup.missingSuite(_, original.payload.receipts))) Consequence.unit
          else F.invalid("Review follow-up suite already has a passed retained check")
        available <- GoalPhaseReleaseFocusedTests.programsC(d, core)
        programs <- GoalPhaseReviewFollowup.selectC(suites, original.payload.selected, available)
      } yield programs
    }
    base = GoalPhaseReviewFollowup.target(session, state, candidate, from, original.payload, programs)
    target = previous.fold(base)(GoalPhaseReviewFollowup.continuedTarget(base, _, programs))
    effective = original.payload.copy(sourceRevision = next.revision.value.toString,
      selected = GoalPhaseQualification.orderedChecks(target), outcome = None, assessment = None,
      qualification = Some(GoalPhaseQualification.Selection(target)))
    _ <- if (_valid_payload(effective) && domain.statemachine.GoalPhaseRunLifecycle.permits(controller.stage.toString,
      "review-followup-validation", "Validation")) Consequence.unit else F.invalid("Native review validation prefix is invalid")
    _ <- replay match {
      case Some(_) => if (retained.contains(effective)) Consequence.unit
        else F.invalid("Retained review validation prefix differs from the original receipts")
      case None if pendingDecision.nonEmpty => supersession.get.executeC(
        GoalPhaseOrderedHumanDecision.identity(pendingDecision.get), from.revision, from, entry,
        TypedValue(codec.typeIdentity, effective))(using core.executionContext).flatMap { actual =>
          if (actual.current == next && actual.receipt.payload == effective) Consequence.unit
          else F.invalid("Review validation supersession changes its exact candidate or successful prefix")
        }
      case None => adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
        _reference(next, GoalPhaseReviewFollowup.seedKey), from, from.revision, entry, TypedValue(codec.typeIdentity, effective)),
        ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext).flatMap { actual =>
          if (actual.receipt.next == next && actual.receipt.payload.value == effective) Consequence.unit
          else F.invalid("Review validation selection changed its exact candidate or retained prefix")
        }
    }
  } yield AdmissionResume(candidate, Saved(next, effective), state)

  private def _review_followup_seed_c(session: F.Session, core: ActionCall.Core,
    adapter: WorkflowManagedMechanicalTransition[Payload], frontier: InstanceRecord): Consequence[Payload] = for {
    prior <- GoalPhaseNativeHistory.prefixC(session.current, InstanceRevision(frontier.revision.value - 1))
    payload <- prior.suspension match {
      case None => _load_c(adapter, session, core, frontier, GoalPhaseReviewFollowup.seedKey).flatMap(
        _.filter(_.record == frontier).map(saved => Consequence.success(saved.payload))
          .getOrElse(F.invalid("Retained review validation prefix is absent")))
      case Some(boundary) if boundary.completion.value == "goal-phase-ordered-human-completion-v1" => for {
        port <- session.storage.bindDecisionSupersessionC(GoalPhaseOrderedHumanDecision.completionOperation,
          GoalPhaseOrderedHumanDecision.inputCodec, codec)
        saved <- port.loadRetainedC(org.goldenport.cncf.workflow.ContinuationIdentity(boundary.continuationIdentity.value),
          prior.identity)(using core.executionContext)
          .flatMap(_.filter(value => value.receipt.sourceRevision == prior.revision &&
            value.receipt.nextRevision == frontier.revision).map(Consequence.success)
            .getOrElse(F.invalid("Retained review validation does not supersede this exact Decision")))
      } yield saved.receipt.payload
      case Some(_) => F.invalid("Retained review validation crosses a non-Human suspension")
    }
  } yield payload

  private def _resumed_fix_check_payload_c(failed: Saved, successor: InstanceRecord): Consequence[Payload] = {
    val old = failed.payload
    if (!failedOnlyFixCheck(old) || old.fixCheckResumption.nonEmpty ||
        !old.outcome.exists(Set("failed", "repair-required", "repair-limit-reached")) ||
        old.selected.count(_.kind == WorkflowSbtValidation.Kind.FixCheck) != 1 ||
        old.selected.exists(c => c.dependency.nonEmpty || c.operation.nonEmpty || c.hostIdentity.nonEmpty || c.metadata.nonEmpty || c.carLint) ||
        old.dependency.nonEmpty || old.dependencySource.nonEmpty || old.sourceConsumption.nonEmpty || old.qualification.nonEmpty ||
        old.stopped.nonEmpty || old.admissionFailures.nonEmpty || old.uncertainties.nonEmpty || old.newAttempts.nonEmpty ||
        old.metadata.nonEmpty || !Payload.validLintRepairs(old) || old.dependencyExecutions.nonEmpty ||
        old.receipts.dropRight(1).exists(r => r.processObservation.isEmpty && r.managedSbt.isEmpty))
      F.invalid("Step FixCheck resumption requires its known typed failure and independent captured checks")
    else {
      val omitted = old.selected(old.receipts.size - 1).identity
      val current = old.copy(sourceRevision = successor.revision.value.toString,
        selected = old.selected.filterNot(_.identity == omitted), receipts = old.receipts.dropRight(1),
        outcome = None, assessment = None, lintRepairs = Vector.empty,
        fixCheckResumption = Some(FixCheckResumption(old.sourceRevision, failed.record.revision.value.toString, omitted)))
      if (current.selected.nonEmpty && _valid_payload(current) && successful(current.receipts, current.selected))
        Consequence.success(current)
      else F.invalid("Step FixCheck resumption must keep the remaining selected checks")
    }
  }

  private def _selected_candidate_current_c(d: F.Declaration, core: ActionCall.Core, candidate: GoalPhaseNativeCandidate.Saved,
    controller: O.State, failed: Saved, parent: O.Snapshot): Consequence[Unit] =
    failed.payload.admissionReuse match {
      case Some(reuse) => GoalPhaseAdmissionResumeCandidate.currentC(d, core, candidate, controller, reuse.proof, reuse.originalCandidate)
      case None => for {
        root <- G.rootC(core)
        actual <- G.observeC(core)
        _ <- GoalPhaseNativeCandidate.requireQualifiedFixturesC(candidate.payload, actual.dirty)
        index <- G.indexTreeC(core)
        _ <- if (root == d.target.root.toString && actual.branch == d.target.localBranch &&
            actual.head == parent.head && actual.tree == parent.tree && index == failed.payload.candidate.tree &&
            B.scopedDirty(actual.dirty, candidate.payload.selectedPaths, true) &&
            B.stepChangesWithinSelection(actual.dirty, controller.step.ownedPaths, candidate.payload.selectedPaths)) Consequence.unit
          else F.invalid("The selected Step source changed; reconcile its partial changes before carrying the prior checks")
      } yield ()
    }

  private enum StorePurpose {
    case Execution, ReadRetained, UnstartedPrimaryPublication
  }

  private[admission] def associateReconstructionC(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, from: InstanceRecord, original: Saved,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy], recordingPaths: Vector[String],
    chain: GoalPhaseNativeWorkContinuation.DependencyChain, replay: Option[InstanceRecord] = None,
    reportRepair: Boolean = false):
      Consequence[Option[Saved]] = for {
    _ <- if (controller.stage == O.Stage.Validation && controller.checksReceipt.isEmpty &&
        original.record.identity == from.identity && original.record.revision.value < candidate.record.revision.value &&
        candidate.payload.candidate.contains(original.payload.candidate) &&
        (replay.nonEmpty || reconstructionScopeAvailable(d, candidate, controller, from))) Consequence.unit
      else F.invalid("Reconstructed validation requires its current ordinary Step candidate and check scope")
    cause = reconstructionReuseCause + original.payload.sourceRevision + ":" + original.record.revision.value +
      (if (reportRepair) ":" + _report_repair_route else "")
    entry = F.history(from, "phase.Validation", cause)
    next <- from.appendC(from.revision, entry)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    result <- replay match {
      case Some(record) if record == next =>
        _load_c(adapter, session, core, next, _reconstruction_reuse_key).flatMap {
          case Some(saved) if saved.record == next && saved.payload.receipts.nonEmpty => Consequence.success(Some(saved))
          case _ => F.invalid("Retained reconstructed validation has no original check association")
        }
      case Some(_) => F.invalid("Reconstructed validation crosses its exact successor")
      // The ordinary run already started because no success could be carried.
      case None if session.current.history.exists(value => value.revision.value == from.revision.value + 1 &&
          value.causation.value.startsWith("ordered-validation:")) => Consequence.success(Option.empty[Saved])
      case None => for {
        _ <- if (session.current == from) Consequence.unit
          else F.invalid("Reconstructed validation has an active successor")
        store <- _store_c(session, d, core, candidate, controller, _ => Consequence.unit, Some(from),
          documentPolicy, recordingPaths, Some(chain), StorePurpose.UnstartedPrimaryPublication)
        matching <- reconstructionPrefixC(original,
          store.initial.copy(sourceRevision = next.revision.value.toString, selected = store.requested))
        mismatches <- _reconstruction_mismatches_c(d, core, matching, reportRepair)
        prefix = carriedPrefix(matching, mismatches.takeWhile(_.isEmpty).size)
        result <- if (prefix.receipts.isEmpty) Consequence.success(Option.empty[Saved])
          else for {
            _ <- store.preconditionsC
            saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration,
              _reference(next, _reconstruction_reuse_key), from, from.revision, entry, TypedValue(codec.typeIdentity, prefix)),
              ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
            _ <- if (saved.receipt.next == next && saved.receipt.payload.value == prefix) Consequence.unit
              else F.invalid("Reconstructed validation changed its original successful check association")
          } yield Some(Saved(next, prefix))
      } yield result
    }
  } yield result

  private[admission] def reconstructionScopeAvailable(d: F.Declaration, candidate: GoalPhaseNativeCandidate.Saved,
    controller: O.State, from: InstanceRecord): Boolean =
    GoalPhaseQualification.noConsumption(candidate.payload) && candidate.payload.committedWork.isEmpty &&
      GoalPhaseQualification.configured(d, controller).isEmpty &&
      !from.causation.value.startsWith("ordered-qualification-selected:") &&
      !isCarriedPrefix(from.causation.value) &&
      !d.localPublication.exists(_.targets.exists(t => t.beforeChecks && t.dependency.isEmpty))

  private def _reconstruction_programs_c(d: F.Declaration, core: ActionCall.Core, prefix: Payload,
    reportrepair: Boolean = false): Consequence[Unit] =
    _reconstruction_mismatches_c(d, core, prefix, reportrepair).flatMap(_.flatten.headOption.fold(Consequence.unit) { reason =>
      F.invalid(if (reportrepair) reason + ". Restore the carried check's selected program and workspace inputs before continuing."
        else reason)
    })

  private def _registration_rows_c(core: ActionCall.Core): Consequence[(Vector[Json], Vector[Json])] = for {
    host <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(core)
    workspaces <- host.hcursor.get[Vector[Json]]("workspaces").fold(e => F.invalid(e.message), Consequence.success)
    programs <- host.hcursor.get[Vector[Json]]("sbtPrograms").fold(e => F.invalid(e.message), Consequence.success)
  } yield workspaces -> programs

  private def _reconstruction_mismatches_c(d: F.Declaration, core: ActionCall.Core,
    prefix: Payload, reportrepair: Boolean = false): Consequence[Vector[Option[String]]] = {
    val rows = _registration_rows_c(core)
    val available = if (reportrepair) Consequence.success(rows.toOption.getOrElse(Vector.empty[Json] -> Vector.empty[Json]))
      else rows
    available.flatMap { (workspaces, programs) =>
      prefix.selected.zip(prefix.receipts).foldLeft(Consequence.success(Vector.empty[Option[String]])) {
        case (prior, (check, receipt)) => prior.flatMap { found =>
          val selected = for {
            workspace <- WorkspaceId.parseC(check.workspaceIdentity)
            target <- RepositorySyncConsumedInputs.targetC(core, SbtTarget(workspace, testScope = check.effectiveTestScope,
              suiteClasses = check.testOnlySuites.map(_.classes)))
            mismatch <- workspaces.filter(_.hcursor.get[String]("identity").contains(workspace.value)) match {
              case Vector(row) => for {
                root <- row.hcursor.get[String]("root").fold(e => F.invalid(e.message), Consequence.success)
                _ <- E.validationWorkspaceRootC(d.target.root, root)
              } yield if (reportrepair) reportRepairReconstructionMismatch(check, receipt, target, workspaces, programs)
                else reconstructionMismatch(check, receipt, target, programs)
              case _ => Consequence.success(Option("Reconstructed validation has no unique workspace for " + check.identity))
            }
          } yield mismatch
          if (reportrepair) Consequence.success(found :+ selected.toOption.getOrElse(
            Some("Report repair cannot confirm the current registration for " + check.identity)))
          else selected.map(found :+ _)
        }
      }
    }
  }

  private[admission] def reconstructionReuseOrigin(cause: String): Option[(Long, Long, Boolean)] = {
    val parts = if (cause.startsWith(reconstructionReuseCause))
      cause.stripPrefix(reconstructionReuseCause).split(":", -1).toVector else Vector.empty
    parts match {
      case Vector(source, completed) => _reconstruction_reuse_origin(source, completed, false)
      case Vector(source, completed, `_report_repair_route`) => _reconstruction_reuse_origin(source, completed, true)
      case _ => None
    }
  }

  private def _reconstruction_reuse_origin(source: String, completed: String, reportrepair: Boolean): Option[(Long, Long, Boolean)] = for {
    start <- _positive_revision(source)
    end <- _positive_revision(completed) if start < end
  } yield (start, end, reportrepair)

  private def _reconstructed_seed_c(adapter: WorkflowManagedMechanicalTransition[Payload], session: F.Session,
    core: ActionCall.Core, current: InstanceRecord, frontier: InstanceRecord, initial: Payload): Consequence[Payload] = for {
    origin <- reconstructionReuseOrigin(frontier.causation.value).filter(_._2 < frontier.revision.value - 1)
      .map(Consequence.success).getOrElse(F.invalid("Reconstructed validation has invalid original source revisions or route"))
    (start, end, _) = origin
    source <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(start))
    original <- _load_c(adapter, session, core, source, "validation").flatMap {
      case Some(saved) if saved.record.revision.value == end => Consequence.success(saved)
      case _ => F.invalid("Reconstructed validation has no original successful check completion")
    }
    matching <- reconstructionPrefixC(original, initial)
    seed <- _load_c(adapter, session, core, frontier, _reconstruction_reuse_key).flatMap {
      // The retained count records which programs still matched when the checks were carried.
      case Some(saved) if saved.record == frontier && saved.payload.receipts.nonEmpty &&
          saved.payload.receipts.size <= matching.receipts.size &&
          saved.payload == carriedPrefix(matching, saved.payload.receipts.size) =>
        Consequence.success(saved.payload)
      case _ => F.invalid("Reconstructed validation differs from its original typed checks")
    }
    _ <- _carried_slots_empty_c(adapter, session, core, frontier, seed.receipts.size)
  } yield seed

  private def _store_c(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, acknowledgement: String => Consequence[Unit],
    from: Option[InstanceRecord], documentpolicy: Option[GoalPhaseDocumentProgress.Policy], recordingpaths: Vector[String],
    dependencychain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None,
    purpose: StorePurpose = StorePurpose.Execution, historyonly: Boolean = false): Consequence[Store] = for {
    _ <- if (controller.cursor != controller.plan.steps.size || !controller.releaseRepairActive ||
        d.phaseDependencyValidation.isEmpty || dependencychain.exists(chain =>
          chain.activePhaseCapture.nonEmpty || chain.historicalPhase.nonEmpty)) Consequence.unit
      else F.invalid("explicit phase dependency requires its authenticated successor before validation; an existing check or metadata intent cannot be superseded")
    store <- _authenticated_store_c(session, d, core, candidate, controller, acknowledgement, from,
      documentpolicy, recordingpaths, dependencychain, purpose, historyonly)
  } yield store

  private def _authenticated_store_c(session: F.Session, d: F.Declaration, core: ActionCall.Core,
    candidate: GoalPhaseNativeCandidate.Saved, controller: O.State, acknowledgement: String => Consequence[Unit],
    from: Option[InstanceRecord], documentpolicy: Option[GoalPhaseDocumentProgress.Policy], recordingpaths: Vector[String],
    dependencychain: Option[GoalPhaseNativeWorkContinuation.DependencyChain],
    purpose: StorePurpose = StorePurpose.Execution, historyonly: Boolean = false): Consequence[Store] = for {
    whole <- Consequence.success(controller.cursor == controller.plan.steps.size)
    _ <- documentpolicy.fold(Consequence.unit)(_.validateC(controller.plan, d.candidatePaths))
    _ <- GoalPhaseNativeFindingRecording.validatePathsC(recordingpaths, controller.plan, d.candidatePaths)
    step = if (whole) None else Some(controller.plan.steps(controller.cursor).identity)
    frontier = from.getOrElse(candidate.record)
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    reviewseed <- if (frontier.causation.value.startsWith(GoalPhaseReviewFollowup.causePrefix))
      _review_followup_seed_c(session, core, adapter, frontier).flatMap { seed =>
        if (seed.qualification.exists(q => GoalPhaseReviewFollowup.applies(q.target))) Consequence.success(Some(seed))
        else F.invalid("Active review follow-up has no exact retained extension")
      } else Consequence.success(Option.empty[Payload])
    qualification <- reviewseed match {
      case Some(seed) => Consequence.success(seed.qualification)
      case None => GoalPhaseQualification.forValidationC(session, d, core, candidate, controller,
        frontier, historyOnly = historyonly || purpose == StorePurpose.ReadRetained ||
          frontier.revision.value < session.current.revision.value)
    }
    primary <- qualification match {
      case Some(q) => Consequence.success(GoalPhaseQualification.orderedChecks(q.target))
      case None => selectedChecksC(d, controller.plan, step, controller.phaseFixCheckDeferral.nonEmpty,
        controller.stepFixCheckSuppression, controller.phaseFixCheckOmitted)
    }
    consumptionbase <- admittedSourceConsumptionC(candidate.payload.dependencySourceCapture, dependencychain)
    phasecapture = if (whole) dependencychain.flatMap(_.activePhaseCapture) else None
    historical = whole && dependencychain.exists(_.historicalPhase.nonEmpty)
    _ <- if (!historical) Consequence.unit else dependencychain.get.historicalPhaseC(d.phaseDependencyValidation,
      session.current.identity.value, controller.plan, controller.base, controller.generation, candidate)
    _ <- if (phasecapture.forall(c => d.phaseDependencyValidation.contains(c.admission.binding) &&
        c.step == "phase:" + controller.plan.phase && c.session == session.current.identity.value &&
        c.plan == ContextReference(controller.plan.identity, controller.plan.revision) &&
        c.primaryBase == controller.base && c.generation == controller.generation &&
        dependencychain.flatMap(_.activePhaseSource).exists(p => p.capture.contains(c) &&
          p.primaryRecordRevision == candidate.record.revision.value.toString &&
          p.primarySourceRevision == candidate.payload.sourceRevision && candidate.payload.candidate.contains(p.primary)) &&
        candidate.payload.dependency.isEmpty && candidate.payload.dependencySourceCapture.isEmpty)) Consequence.unit
      else F.invalid("whole-Phase dependency capture is ambiguous or crosses its actual frontier")
    dependency = candidate.payload.dependency.orElse(phasecapture)
    selected <- GoalPhaseNativeDependencyValidation.checksC(primary, dependency, candidate.payload.dependencySourceCapture)
    scope = step.getOrElse("phase:" + controller.plan.phase)
    owned = if (whole) controller.plan.phaseOwnedPaths else controller.plan.steps(controller.cursor).ownedPaths
    _ <- L.bindingsC(selected, scope, owned, d.candidatePaths)
    _ <- frontier.validateC
    _ <- candidate.record.validateC
    instances <- session.storage.bindInstancesC()(using core.executionContext)
    current <- instances.loadC(session.current.identity)(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("native Validation instance is absent")))
    admitted <- GoalPhaseNativeHistory.prefixC(current, frontier.revision)
    prior <- GoalPhaseNativeHistory.prefixC(current, candidate.record.revision)
    _ <- if (frontier.identity == current.identity &&
        frontier.definition.workflowIdentity == current.definition.workflowIdentity &&
        frontier.definition.workflowRevision == current.definition.workflowRevision &&
        candidate.record.identity == frontier.identity &&
        candidate.record.definition.workflowIdentity == frontier.definition.workflowIdentity &&
        candidate.record.definition.workflowRevision == frontier.definition.workflowRevision &&
        admitted == frontier && admitted.suspension.isEmpty &&
        frontier.suspension.isEmpty && frontier.revision.value >= candidate.record.revision.value &&
        prior == candidate.record &&
        frontier.currentProgression.contains(ProgressionReference(if (whole) "phase.PhaseValidation" else "phase.Validation")))
      Consequence.unit else F.invalid("native checks require their actual admitted Validation source")
    _ <- if (candidate.record.currentProgression.contains(ProgressionReference(
        if (whole) "phase.PhaseValidation" else "phase.Validation")) &&
        candidate.payload.candidate.nonEmpty && candidate.payload.diff.nonEmpty) Consequence.unit
      else F.invalid("native checks require the actual saved candidate")
    routing <- purpose match {
      case StorePurpose.UnstartedPrimaryPublication =>
        if (isCarriedPrefix(frontier.causation.value))
          F.invalid("A retained Step validation prefix already ran before its continuation")
        else requireUnstartedPrerequisiteC(key => _load_c(adapter, session, core, frontier, key).map(_.nonEmpty), selected.size)
          .map(_ => Option.empty[Q.Basis] -> consumptionbase)
      case StorePurpose.Execution | StorePurpose.ReadRetained => for {
        retainedbindings <- Vector("selection", "check-intent-0", "check-result-0", "validation")
          .foldLeft(Consequence.success(Vector.empty[Option[GoalPhaseDependencySourceRevision.ConsumptionRecord]])) { (prior, key) => for {
            values <- prior
            saved <- _load_c(adapter, session, core, frontier, key)
          } yield values ++ saved.toVector.map(_.payload.sourceConsumption) }
        retainedbinding <- Q.retainedBindingC(retainedbindings)
        basis <- canonicalBasisC(consumptionbase, candidate.payload.dependencySourceCapture, dependencychain)
        registrations <- _canonical_registrations_c(consumptionbase, candidate.payload.dependencySourceCapture,
          dependencychain, d.dependencySourceConsumptions)
        consumption <- Q.resolveC(consumptionbase, basis, controller.plan, primary,
          candidate.payload.dependencySourceCapture.nonEmpty, retainedbinding, registrations, d.phaseValidationPolicy)
      } yield basis -> consumption
    }
    basis = routing._1
    consumption = routing._2
    _ <- if (qualification.isEmpty || (consumption.isEmpty && dependency.isEmpty && candidate.payload.dependencySourceCapture.isEmpty))
      Consequence.unit else F.invalid("Supplemental qualification cannot enlarge the original dependency source-consumption program authority")
    prefix = if (selected.exists(_.metadata.nonEmpty)) selected.takeWhile(_.metadata.isEmpty) else Vector.empty
    initial = Payload(frontier.revision.value.toString, scope, candidate.payload.candidate.get,
      if (prefix.nonEmpty) prefix else selected, Vector.empty, None, dependency = dependency,
      dependencySource = candidate.payload.dependencySourceCapture, sourceConsumption = consumption, qualification = qualification)
    effective <- if (reviewseed.nonEmpty) for {
        seed <- reviewseed.map(Consequence.success).getOrElse(F.invalid("Review follow-up seed is absent"))
        scope <- seed.qualification.map(_.target).map(Consequence.success)
          .getOrElse(F.invalid("Review follow-up selection is absent"))
        carried = GoalPhaseReviewFollowup.previousReselection(scope).fold(scope.required)(pair =>
          GoalPhaseQualification.orderedChecks(pair._1))
        _ <- if (!whole && _compatible_payload(initial, seed) &&
            scope.generation == controller.generation && scope.planIdentity == controller.plan.identity &&
            scope.planRevision == controller.plan.revision && scope.candidateRevision == candidate.record.revision.value &&
            GoalPhaseQualification.retainedRequiredMatches(controller, scope.required) &&
            scope.sessionId == frontier.identity.value && scope.participant == session.participantIdentity &&
            seed.outcome.isEmpty && seed.selected.take(carried.size) == carried &&
            seed.receipts.size == carried.size && successful(seed.receipts, carried)) Consequence.unit
          else F.invalid("Review follow-up seed differs from the selected Step")
        _ <- _carried_slots_empty_c(adapter, session, core, frontier, seed.receipts.size)
      } yield seed
      else if (frontier.causation.value.startsWith(reconstructionReuseCause))
        _reconstructed_seed_c(adapter, session, core, current, frontier, initial.copy(selected = selected))
      else if (frontier.causation.value.startsWith(fixCheckResumeCause)) for {
        seed <- _load_c(adapter, session, core, frontier, fixCheckResumeKey).flatMap(
          _.filter(_.record == frontier).map(Consequence.success)
            .getOrElse(F.invalid("Step FixCheck resumption has no retained prefix")))
        fact <- seed.payload.fixCheckResumption.map(Consequence.success)
          .getOrElse(F.invalid("Step FixCheck resumption has no retained failure reference"))
        oldsource <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(fact.validationSourceRevision.toLong))
        old <- _load_c(adapter, session, core, oldsource, "validation").flatMap(
          _.filter(_.record.revision.value.toString == fact.failedRevision).map(Consequence.success)
            .getOrElse(F.invalid("Step FixCheck resumption has no original failed result")))
        expected <- _resumed_fix_check_payload_c(old, frontier)
        _ <- if (!whole && seed.payload == expected &&
            frontier.causation.value == fixCheckResumeCause + fact.failedRevision &&
            controller.stepFixCheckSuppression.contains(Vector(fact.omitted)) &&
            _compatible_payload(initial.copy(admissionReuse = expected.admissionReuse,
              fixCheckResumption = expected.fixCheckResumption), expected)) Consequence.unit
          else F.invalid("Step FixCheck resumption differs from its retained candidate or check selection")
        _ <- _carried_slots_empty_c(adapter, session, core, frontier, expected.receipts.size)
      } yield seed.payload
      else if (frontier.causation.value.startsWith(resumeCause)) for {
        revision <- _positive_revision(frontier.causation.value.stripPrefix(resumeCause))
          .filter(_ == frontier.revision.value - 1).map(Consequence.success)
          .getOrElse(F.invalid("Retained Step Admission candidate association has no adjacent reassessment"))
        reassessment <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(revision))
        _ <- _adjacent_record_c(reassessment, frontier, resumeCause + revision,
          Some(ProgressionReference("phase.Validation")))
        source <- _load_admission_reassessment_c(adapter, session, core, current, reassessment)
        _ <- requireUnstartedPrerequisiteC(key => _load_c(adapter, session, core, reassessment, key).map(_.nonEmpty),
          source._2.payload.selected.size)
        seed <- _load_c(adapter, session, core, frontier, resumeKey).flatMap(
          _.filter(_.record == frontier).map(Consequence.success)
            .getOrElse(F.invalid("Actual Step Admission candidate association has no retained receipt")))
        reuse <- seed.payload.admissionReuse.map(Consequence.success)
          .getOrElse(F.invalid("Actual Step Admission candidate association has no retained proof"))
        expected <- _resume_payload_c(source._1, source._2, frontier, reuse.proof, controller.tipSnapshot)
        _ <- if (!whole && seed.payload == expected && _compatible_payload(initial.copy(admissionReuse = Some(reuse)), seed.payload))
          Consequence.unit else F.invalid("Retained Step Admission candidate association differs from its admitted check selection")
        _ <- _admission_reuse_candidate_c(candidate, controller, seed.payload, reuse)
        _ <- _carried_slots_empty_c(adapter, session, core, frontier, expected.receipts.size)
      } yield seed.payload
      else if (frontier.causation.value.startsWith(admissionReassessmentCause) ||
          frontier.causation.value.startsWith(admissionRerunCause)) for {
        rerun <- Consequence.success(frontier.causation.value.startsWith(admissionRerunCause))
        cause = if (rerun) admissionRerunCause else admissionReassessmentCause
        revision <- _positive_revision(frontier.causation.value.stripPrefix(cause))
          .filter(_ < frontier.revision.value - 1).map(Consequence.success)
          .getOrElse(F.invalid("Retained Admission reassessment has no earlier original validation source"))
        original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(revision))
        decision <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(frontier.revision.value - 1))
        _ <- if (!whole && !isAdmissionPrefix(original.causation.value) &&
            decision.currentProgression.contains(ProgressionReference("phase.Decision")) && decision.suspension.isEmpty &&
            candidate.payload.committedWork.isEmpty) Consequence.unit
          else F.invalid("Retained Admission reassessment crosses its original Step Decision")
        _ <- _adjacent_record_c(decision, frontier, cause + revision,
          Some(ProgressionReference("phase.Validation")))
        owner <- _authenticated_store_c(session, d, core, candidate, controller, acknowledgement, Some(original),
          documentpolicy, recordingpaths, dependencychain, historyonly = true)
        expected <- owner.reassessedAdmissionC(decision, initial.sourceRevision, rerun)
        seed <- _load_c(adapter, session, core, frontier, admissionReassessmentKey)
          .flatMap(_.map(Consequence.success).getOrElse(F.invalid("Actual Admission reassessment has no retained receipt")))
        _ <- if (seed.record == frontier && seed.payload == expected && _compatible_payload(initial, seed.payload))
          Consequence.unit else F.invalid("Retained Admission reassessment differs from its original check chain or selection")
        _ <- _carried_slots_empty_c(adapter, session, core, frontier, expected.receipts.size)
      } yield seed.payload
      else Consequence.success(initial)
    store = new Store(adapter, session, d, core, candidate, frontier, controller, selected, effective,
      None, acknowledgement, documentpolicy, recordingpaths, dependencychain, basis)
    actual <- purpose match {
      case StorePurpose.UnstartedPrimaryPublication => Consequence.success(store)
      case StorePurpose.Execution | StorePurpose.ReadRetained => for {
        retained <- store.loadC("selection")
        value <- retained match {
          case Some(saved) => store.retainedSelectionC(saved)
          case None if selected.exists(_.metadata.nonEmpty) && prefix.isEmpty => for {
            validation <- store.loadC("validation")
            intent <- store.loadC("check-intent-0")
            _ <- if (validation.isEmpty && intent.isEmpty) Consequence.unit
              else F.invalid("Retained metadata validation has no actual saved selection")
          } yield store
          case None => Consequence.success(store)
        }
      } yield value
    }
  } yield actual

  /** Only the native private chain supplies authority for an effective source.
    * Historical captures are retained and authenticated, never normalized. */
  private[admission] def admittedSourceConsumptionC(currentCapture: Option[GoalPhaseDependencySourceRevision.Capture],
    actualPrivateChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain]):
    Consequence[Option[GoalPhaseDependencySourceRevision.ConsumptionRecord]] = {
    import GoalPhaseDependencySourceRevision as R
    val captures = actualPrivateChain.toVector.flatMap(_.acceptedSources.map(_.capture)) ++ currentCapture
    val consumptions = captures.map(R.consumptionOf).distinct
    if (consumptions.size <= 1) Consequence.success(consumptions.headOption)
    else actualPrivateChain match {
      case None => F.invalid("changed source consumption has no actual native dependency chain")
      case Some(chain) => for {
        _ <- captures.foldLeft(Consequence.unit)((prior, capture) => prior.flatMap(_ => chain.sourceCaptureC(capture)))
        selected <- sourceConsumptionSequenceC(chain.acceptedSources.map(a => a.capture -> Some(a.closureRevision)) ++
          currentCapture.toVector.map(_ -> None))
      } yield selected
    }
  }

  /** Structural qualification only; callers must separately authenticate every
    * capture through the actual private native chain before using this result. */
  private[admission] def sourceConsumptionSequenceC(entries: Vector[(GoalPhaseDependencySourceRevision.Capture, Option[String])]):
    Consequence[Option[GoalPhaseDependencySourceRevision.ConsumptionRecord]] = {
    import GoalPhaseDependencySourceRevision as R
    def _boundary_(left: R.Direction, right: R.Direction): Boolean =
      left.target.sessionId == right.target.sessionId && left.target.primaryBase == right.target.primaryBase &&
        left.target.plan.identity == right.target.plan.identity && left.target.plan.phase == right.target.plan.phase &&
        left.target.plan.repository == right.target.plan.repository &&
        left.target.predecessor == right.target.predecessor &&
        left.target.binding.identity == right.target.binding.identity &&
        left.target.binding.requester == right.target.binding.requester &&
        left.target.binding.dependency.identity == right.target.binding.dependency.identity &&
        left.target.binding.dependency.repository == right.target.binding.dependency.repository
    def _linked_(prior: R.Capture, closure: String, direction: R.Direction): Boolean = {
      val expected = GoalPhaseCanonicalDependencySourceSuccession.AcceptedSourcePrefix(
        ContextReference(prior.sessionId, prior.sourceRevision), ContextReference(prior.sessionId, closure),
        prior.step, prior.direction.directive, prior.scope.flatMap(_.consumptionDirection).map(_.directive))
      def _walk_(current: R.Direction): Boolean = R.directionValid(current) && _boundary_(prior.direction, current) &&
        current.target.canonicalOrigin.exists(origin => origin.acceptedSourcePrefix.contains(expected) ||
          origin.originalDirection.exists(previous => BigInt(previous.target.sourceRevision) < BigInt(current.target.sourceRevision) &&
            _boundary_(previous, current) && _walk_(previous)))
      _walk_(direction)
    }
    val valid = entries != null && entries.forall { case (capture, closure) =>
      R.captureValid(capture) && closure != null && closure.forall(value =>
        value.toLongOption.exists(n => n > 0 && n.toString == value && n > capture.sourceRevision.toLong))
    } && entries.zipWithIndex.forall { case ((_, closure), index) => closure.nonEmpty || index == entries.size - 1 } &&
      entries.sliding(2).forall {
        case Vector((prior, Some(closure)), (next, _)) =>
          _boundary_(prior.direction, next.direction) && prior.sessionId == next.sessionId &&
            prior.primaryBase == next.primaryBase && BigInt(closure) < BigInt(next.sourceRevision) &&
            (R.consumptionOf(prior) == R.consumptionOf(next) || _linked_(prior, closure, next.direction))
        case pair => pair.size < 2
      }
    if (valid) Consequence.success(entries.lastOption.map(entry => R.consumptionOf(entry._1)))
    else F.invalid("primary checks have no authenticated ordered canonical source-consumption succession")
  }

  private[admission] def canonicalBasisC(base: Option[GoalPhaseDependencySourceRevision.ConsumptionRecord],
    capture: Option[GoalPhaseDependencySourceRevision.Capture],
    chain: Option[GoalPhaseNativeWorkContinuation.DependencyChain]): Consequence[Option[Q.Basis]] = {
    _canonical_capture(base, capture, chain)
      .fold(Consequence.success(Option.empty[Q.Basis]))(c => Q.basisC(c.direction).map(Some(_)))
  }
  private def _canonical_capture(base: Option[GoalPhaseDependencySourceRevision.ConsumptionRecord],
    capture: Option[GoalPhaseDependencySourceRevision.Capture], chain: Option[GoalPhaseNativeWorkContinuation.DependencyChain]):
    Option[GoalPhaseDependencySourceRevision.Capture] =
    (capture.toVector ++ chain.toVector.flatMap(_.acceptedSources.reverse.map(_.capture))).find(c =>
      base.contains(GoalPhaseDependencySourceRevision.consumptionOf(c)) && c.direction.target.canonicalOrigin.nonEmpty)
  private def _canonical_registrations_c(base: Option[GoalPhaseDependencySourceRevision.ConsumptionRecord],
    capture: Option[GoalPhaseDependencySourceRevision.Capture], chain: Option[GoalPhaseNativeWorkContinuation.DependencyChain],
    declarations: Vector[GoalPhaseDependencySourceRevision.ConsumptionRecord]):
    Consequence[Vector[GoalPhaseDependencySourceRevision.ConsumptionRecord]] =
    _canonical_capture(base, capture, chain).fold(Consequence.success(declarations))(selected =>
      GoalPhaseCanonicalDependencySourceSuccession.currentRegistrationsC(selected.direction, declarations))
  private def _reference(frontier: InstanceRecord, key: String): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(frontier.identity.value + ":ordered-validation:" + frontier.revision.value + ":" + key, "1")
  def reviewReceiptsC(storage: WorkflowComponentStorage, current: InstanceRecord, work: GoalPhaseNativeWork.Request,
    core: ActionCall.Core): Consequence[Vector[V.Receipt]] = for {
    proof <- work.review.flatMap(_.validationProof).map(Consequence.success)
      .getOrElse(F.invalid("Issued review has no stored validation reference"))
    reference = current.identity.value + ":ordered-validation:"
    revision <- Option(proof.validation).filter(s => s.startsWith(reference) && s.endsWith(":validation"))
      .flatMap(_.stripPrefix(reference).stripSuffix(":validation").toLongOption).filter(_ > 0)
      .map(Consequence.success).getOrElse(F.invalid("Issued review has a foreign validation reference"))
    source <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(revision))
    store <- storage.bindMechanicalC(F.advanceOperation, codec)
    stored <- store.loadRetainedC(_reference(source, "validation"))(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("The original review validation receipt is unavailable")))
    saved <- GoalPhaseNativeHistory.prefixC(current, stored.receipt.next.revision)
    payload = stored.receipt.payload.value
    _ <- if (work.instanceIdentity == current.identity.value && work.checksReceipt.contains(proof.validation) &&
        saved == stored.receipt.next && saved.revision.value <= work.sourceRevision.toLongOption.getOrElse(0L) &&
        payload.sourceRevision == revision.toString && work.candidate.contains(payload.candidate) &&
        payload.outcome.contains("passed")) Consequence.unit
      else F.invalid("Review validation reference crosses its original Session, candidate or history")
    checks = payload.receipts.filter(receipt => payload.selected.exists(check => check.identity == receipt.identity && check.dependency.isEmpty))
    _ <- GoalPhaseNativeReview.restoreChecksC(work, checks)
  } yield checks

  private def _actual_record_c(session: F.Session, core: ActionCall.Core, frontier: InstanceRecord): Consequence[InstanceRecord] = for {
    instances <- session.storage.bindInstancesC()(using core.executionContext)
    current <- instances.loadC(frontier.identity)(using core.executionContext).flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("Retained validation instance is absent")))
    _ <- current.validateC
  } yield current
  private def _load_c(adapter: WorkflowManagedMechanicalTransition[Payload], session: F.Session,
    core: ActionCall.Core, frontier: InstanceRecord, key: String): Consequence[Option[Saved]] =
    adapter.loadRetainedC(_reference(frontier, key))(using core.executionContext).flatMap {
      case None => Consequence.success(None)
      case Some(value) => for {
        current <- _actual_record_c(session, core, frontier)
        admitted <- GoalPhaseNativeHistory.prefixC(current, value.receipt.next.revision)
        _ <- if (admitted == value.receipt.next && admitted.identity == frontier.identity &&
            admitted.definition == frontier.definition) Consequence.unit
          else F.invalid("Retained validation record is not its complete actual history prefix")
      } yield Some(Saved(value.receipt.next, value.receipt.payload.value))
    }

  private[admission] def retainedReleaseFullC(session: F.Session, core: ActionCall.Core,
    current: InstanceRecord, required: Vector[Check], scope: String,
    proof: GoalPhaseReleaseFocusedTests.PriorFull): Consequence[Unit] = for {
    original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(proof.sourceRevision))
    _ <- if (original.currentProgression.contains(ProgressionReference("phase.PhaseValidation")) &&
        original.suspension.isEmpty) Consequence.unit else F.invalid("Retained FULL source is outside Phase validation")
    adapter <- session.storage.bindMechanicalC(F.advanceOperation, codec)
    saved <- _load_c(adapter, session, core, original, "validation").flatMap(
      _.map(Consequence.success).getOrElse(F.invalid("Retained FULL outcome is absent")))
    _ <- if (saved.record.revision.value < current.revision.value &&
        GoalPhaseReleaseFocusedTests.priorFull(saved, required, scope).contains(proof))
      Consequence.unit else F.invalid("Release TestOnly coverage crosses its original FULL outcome or failed suites")
  } yield ()

  private def _carried_slots_empty_c(adapter: WorkflowManagedMechanicalTransition[Payload], session: F.Session,
    core: ActionCall.Core, frontier: InstanceRecord, carried: Int): Consequence[Unit] = {
    val keys = Vector("selection") ++ (0 until carried).flatMap(index =>
      Vector("intent", "result", "recovery").map(role => _attempt_key(role, index, 0)))
    keys.foldLeft(Consequence.unit) { (prior, key) => for {
      _ <- prior
      existing <- _load_c(adapter, session, core, frontier, key)
      _ <- if (existing.isEmpty) Consequence.unit else F.invalid("A carried native check has another attempt at its resumed frontier")
    } yield () }
  }

  private def _checks_c(unprepared: Store): Consequence[Either[SetupRequired, Saved]] =
    unprepared.prepareSelectionC.flatMap {
      case Left(setup) => Consequence.success(Left(setup))
      case Right((store, initial)) => for {
        _ <- store.pendingSelectionC
        _ <- _require_phase_lint_c(store, initial)
        current <- _check_loop_c(store, initial)
        selected <- if (store._selection_pending &&
            (current.payload.receipts.size == store.initial.selected.size && successful(current.payload.receipts, store.initial.selected) ||
              store.discoveryUnavailable(current.payload)))
          store.prepareSelectionC.flatMap[Either[SetupRequired, (Store, Saved)]] {
            case Left(setup) => Consequence.success(Left(setup))
            case Right((selectedstore, source)) => _check_loop_c(selectedstore, source).map(value => Right((selectedstore, value)))
          }
          else Consequence.success[Either[SetupRequired, (Store, Saved)]](Right((store, current)))
        saved <- selected match {
          case Left(setup) => Consequence.success(Left(setup))
          case Right((selectedstore, value)) => _outcome_c(selectedstore, value).map(Right(_))
        }
      } yield saved
    }

  private def _require_phase_lint_c(store: Store, initial: Saved): Consequence[Unit] = {
    val needsCheck = store.whole && GoalPhaseFixCheckDeferral.configuration(store.d).isEmpty &&
      store.controller.phaseFixCheckDeferral.isEmpty && initial.payload.receipts.isEmpty &&
      GoalPhaseNativeCandidate.workPaths(store.candidate.payload).exists(_.endsWith(".scala")) &&
      !store.requested.exists(_.kind == WorkflowSbtValidation.Kind.FixCheck)
    if (!needsCheck) Consequence.unit
    else WorkflowScalaLintAction.requiresPhaseCheckC(store.core, store.repositoryRoot).flatMap {
      case true =>
        F.invalid("The Phase candidate's project.yaml requires a FixCheck in phaseChecks")
      case false => Consequence.unit
    }
  }

  private def _check_loop_c(store: Store, initial: Saved): Consequence[Saved] =
    store.initial.selected.zipWithIndex.foldLeft(Consequence.success(initial)) { case (prior, (check, index)) => prior.flatMap { current =>
      if (!mayRunCheck(current.payload.receipts, store.initial.selected, index)) Consequence.success(current)
      else if (check.native.nonEmpty) _run_attempt_c[E.CommonValidationAttempt](check, index, true)(
        () => store._check_progress_c(current, index), () => store.preconditionsC, store.saveC, store.acknowledgeC,
        selected => for {
          plan <- RepositorySyncPurposeMaterializationContinuation.hostPlanC(store.core)
          workspaces = plan.hcursor.get[Vector[Json]]("workspaces").getOrElse(Vector.empty)
          _ <- if (workspaces.count(row => row.hcursor.get[String]("identity").contains(selected.native.get.workspace) &&
            row.hcursor.get[String]("root").contains(store.repositoryRoot.toString)) == 1) Consequence.unit
            else Consequence.configurationInvalid("Native validation workspace differs from the selected candidate")
          programs = plan.hcursor.get[Vector[Json]](if (selected.native.get.profile.nonEmpty) "flutterPrograms" else "validationChecks").getOrElse(Vector.empty)
          _ <- if (selected.native.get.fixedBinding.exists(binding => programs.count(_ == binding) == 1)) Consequence.unit
            else Consequence.configurationInvalid("Native validation binding differs from the selected host")
          result <- E.commonValidationAttemptC(store.core, selected.native.get)
        } yield result,
        nativeAttemptPayloadC, _ => None, payload => store.evidenceC(payload).map(_ => ()))
      else if (check.carLint) runCarLintCheckC(check, index, store.repositoryRoot)(
        () => store._check_progress_c(current, index), () => store.preconditionsC, store.saveC, store.acknowledgeC,
        selected => _car_lint_target_c(selected, store.initial).flatMap(target =>
          _run_car_lint_c(store.core, target, store.repositoryRoot)),
        payload => store.evidenceC(payload).map(_ => ()))
      else if (_managed_sbt_check(store.initial, check) && !(check.effectiveTestScope == SbtTestScope.Admission &&
          store.frontier.causation.value.startsWith(admissionRerunCause)))
        _managed_sbt_check_c(store, current, check, index)
      else runCheckC(check, index, store.frontier.causation.value.startsWith(admissionRerunCause) ||
          store.initial.qualification.exists(q => GoalPhaseReviewFollowup.applies(q.target)) ||
          store.initial.dependency.nonEmpty || store.initial.dependencySource.nonEmpty || store.dependencyChain.exists(_.accepted.nonEmpty),
          verifySuccessBeforeRecording = store.frontier.causation.value.startsWith(admissionRerunCause))(
        () => store._check_progress_c(current, index), () => {
          val disabled = if (store.whole) GoalPhaseFixCheckDeferral.configuration(store.d)
            else GoalPhaseStepFixCheckSuppression.configuration(store.d)
          if (check.kind == WorkflowSbtValidation.Kind.FixCheck && disabled.nonEmpty)
            Consequence.configurationInvalid("FixCheck is disabled by " + disabled.get +
              "; the retained check selection and earlier results remain available")
          else store.preconditionsC.flatMap { _ =>
            if (store.frontier.causation.value.startsWith(admissionRerunCause) &&
                check.effectiveTestScope == SbtTestScope.Admission) requireStructuredAdmissionProducerC(store.core)
            else Consequence.unit
          }.flatMap(_ =>
            GoalPhaseReleaseFocusedTests.beforeCheckC(store.d, store.core, store.initial.qualification, check))
            .flatMap(_ => GoalPhaseReviewFollowup.beforeCheckC(store.d, store.core, store.initial.qualification, check))
        },
        store.saveC, store.acknowledgeC,
        selected => {
          val expected = Option.when(selected.dependency.isEmpty)(store.repositoryRoot)
          if (selected.kind == WorkflowSbtValidation.Kind.TestCompile &&
            store.requested.exists(_.metadata.exists(_.buildCheckIdentity.contains(selected.identity))))
            E.discoveryBuildAttemptC(store.core, "sm-workflow-repository-validation-" + selected.ordinal, expected,
              compilerEvidenceRequested = compilerEvidenceEligible(selected))
          else if (GoalPhaseReviewTestReselection.caseTarget(store.initial, selected).nonEmpty) {
            val (workspace, scenario) = GoalPhaseReviewTestReselection.caseTarget(store.initial, selected).get
            E.reviewTestCaseAttemptC(store.core, workspace, scenario, store.repositoryRoot,
              compilerEvidenceRequested = compilerEvidenceEligible(selected))
          } else if (selected.operation.isEmpty) _workspace_c(selected, store.initial)
            .flatMap(workspace => E.repositoryValidationAttemptC(store.core, selected.ordinal, selected.kind, workspace,
              lintBase = Some(if (store.whole) store.controller.base.head else store.base.head), expectedWorkspaceRoot = expected,
              testScope = selected.effectiveTestScope, compilerEvidenceRequested = compilerEvidenceEligible(selected),
              testOnlySuites = selected.testOnlySuites))
          else N.operationC(selected, store.initial.metadata).flatMap(bound =>
            E.validationOperationAttemptC(store.core, bound, expected, compilerEvidenceRequested = compilerEvidenceEligible(selected)))
        },
        payload => store.evidenceC(payload).map(_ => ())).flatMap { saved =>
          structuredAdmissionEvidenceC(store.frontier.causation.value, saved.payload).map(_ => saved)
        }
    }}

  private[admission] def compilerEvidenceEligible(check: Check): Boolean =
    check != null && check.dependency.isEmpty && check.native.isEmpty && !check.carLint &&
      WorkflowSbtValidation.capturesCompilerEvidence(check.kind)

  private def _managed_sbt_check(payload: Payload, check: Check): Boolean =
    check.native.isEmpty && !check.carLint && check.dependency.isEmpty &&
      payload.qualification.forall(q => !GoalPhaseReviewFollowup.applies(q.target) &&
        !GoalPhaseReviewTestReselection.applies(q.target)) &&
      payload.dependency.isEmpty && payload.dependencySource.isEmpty && payload.sourceConsumption.isEmpty

  private def _managed_sbt_check_c(store: Store, previous: Saved, check: Check, index: Int): Consequence[Saved] = {
    def acceptC(intentRecord: Saved, base: Saved, attempt: Int,
      observation: Option[WorkflowSbtCompletion.Observed]): Consequence[Saved] = observation match {
      case None => store.preconditionsC.map(_ => intentRecord)
      case Some(value) => for {
        intent <- Consequence.success(intentRecord.payload.sbtIntent.get)
        receipt <- WorkflowSbtCompletion.receiptC(store.core, check.kind, intent, value, retainFailedSuites = store.whole)
        buildProfiles = Option.when(intent.target.discovery)(
          store.requested.flatMap(_.metadata).filter(_.buildCheckIdentity.contains(check.identity))).toVector.flatten
        _ <- receipt.managedSbt.flatMap(_.discoveryBuild) match {
          case Some(discovered) => discovered.buildC.flatMap(build => if (buildProfiles.forall(
            profile => N.buildBindingMatches(profile, build, check.ordinal))) Consequence.unit
            else F.invalid("Managed discovery attempt crosses its captured build binding or workspace"))
          case None => Consequence.unit
        }
        _ <- if (value.evidence.compilerEvidence.forall(e => intent.target.compilerEvidenceRequested &&
          e.workspaceId == intent.target.workspace.value && e.operation == intent.operation)) Consequence.unit
          else F.invalid("Managed compiler evidence crosses its execution target")
        managedCompiler = value.evidence.compilerEvidence.toVector.map(_ =>
          ManagedCompilerEvidence(check.identity, base.payload.candidate, intent.executionId.value))
        payload = if (_not_executed(receipt)) base.payload.copy(stopped = base.payload.stopped :+ receipt, sbtIntent = None)
          else base.payload.copy(receipts = base.payload.receipts :+ receipt, sbtIntent = None,
            managedCompilerEvidence = base.payload.managedCompilerEvidence ++ managedCompiler, lintRepairs = base.payload.lintRepairs ++
            intent.target.lintInput.flatMap(input => ScalaLintRepair.attest(check.identity, input)).toVector)
        // Runtime stop closes Git admission too. Save its actual interruption before
        // any new process; _outcome_c settles the same admitted candidate at Decision.
        _ <- if (store.compatible(payload) && _returned_interruption(payload)) Consequence.unit else store.preconditionsC
        saved <- store.saveC(_attempt_key("result", index, attempt), intentRecord.record, payload)
        _ <- store.acknowledgeC("goal-check-recorded:" + check.identity)
        _ <- store.evidenceC(payload)
      } yield saved
    }

    store._check_progress_c(previous, index).flatMap { progress => progress.managedPending match {
      case Some((base, attempt)) => for {
        observed <- E.readSbtCompletionC(store.core, progress.saved.payload.sbtIntent.get)
        saved <- acceptC(progress.saved, base, attempt, observed)
      } yield saved
      case None => progress.nextAttempt match {
        case None => Consequence.success(progress.saved)
        case Some(attempt) => for {
          _ <- store.preconditionsC
          disabled = if (store.whole) GoalPhaseFixCheckDeferral.configuration(store.d)
            else GoalPhaseStepFixCheckSuppression.configuration(store.d)
          _ <- if (check.kind == WorkflowSbtValidation.Kind.FixCheck && disabled.nonEmpty)
            Consequence.configurationInvalid("FixCheck is disabled by " + disabled.get +
              "; the retained check selection and earlier results remain available") else Consequence.unit
          _ <- GoalPhaseReleaseFocusedTests.beforeCheckC(store.d, store.core, store.initial.qualification, check)
          _ <- GoalPhaseReviewFollowup.beforeCheckC(store.d, store.core, store.initial.qualification, check)
          target <- if (check.operation.nonEmpty)
            N.operationC(check, store.initial.metadata).flatMap(E.managedValidationOperationTargetC(store.core, _))
              .map(target => if (compilerEvidenceEligible(check)) target.copy(compilerEvidenceRequested = true) else target)
          else if (check.kind == WorkflowSbtValidation.Kind.TestCompile &&
              store.requested.exists(_.metadata.exists(_.buildCheckIdentity.contains(check.identity))))
            WorkspaceId.parseC(check.workspaceIdentity).flatMap(workspace =>
              RepositorySyncConsumedInputs.targetC(store.core,
                org.goldenport.cncf.processexecution.SbtTarget(workspace, validationDiscovery = true,
                  compilerEvidenceRequested = compilerEvidenceEligible(check))))
          else E.managedValidationTargetC(store.core, check.ordinal, check.kind, check.managedWorkspace,
            lintBase = Some(if (store.whole) store.controller.base.head else store.base.head),
            testScope = check.effectiveTestScope, compilerEvidenceRequested = compilerEvidenceEligible(check),
            testOnlySuites = check.testOnlySuites)
          operation = E.validationOperation(check.kind)
          snapshot = progress.saved.payload.candidate
          context <- WorkflowSbtCompletion.Context.createC(progress.saved.record.identity,
            Option.when(!store.whole)(progress.saved.payload.step), progress.saved.payload.sourceRevision,
            snapshot, check.identity, attempt)
          issued <- WorkflowSbtCompletion.Intent.freshC(store.core, context, target, operation)
          key = if (!store.whole && _ordinary_reconstruction_check(check))
            _registration_rows_c(store.core).toOption.flatMap { (workspaces, programs) =>
              registrationInputKey(check, target, workspaces, programs)
            } else None
          intent = issued.copy(registrationInputKey = key)
          prepared <- store.saveC(_attempt_key("intent", index, attempt), progress.saved.record,
            progress.saved.payload.copy(sbtIntent = Some(intent)))
          _ <- store.acknowledgeC("goal-check-prepared:" + check.identity)
          actual <- E.launchSbtCompletionC(store.core, intent, Some(store.repositoryRoot))
          saved <- actual match {
            case SbtDurableExecutionAttempt.PreLaunchRejected(cause) => for {
              diagnostic <- _diagnostic_c(cause.show)
              base = progress.saved.payload
              _ <- store.saveC(_attempt_key("result", index, attempt), prepared.record,
                base.copy(admissionFailures = base.admissionFailures :+ AdmissionFailure(check.identity, attempt, diagnostic), sbtIntent = None))
              _ <- store.acknowledgeC("goal-check-recorded:" + check.identity)
              stopped <- E.validationExecutionError[Saved](cause)
            } yield stopped
            case SbtDurableExecutionAttempt.Uncertain(_, cause) => E.validationExecutionError[Saved](cause)
            case SbtDurableExecutionAttempt.Observed(state) => for {
              _ <- store.acknowledgeC("goal-check-executed:" + check.identity)
              observed <- WorkflowSbtCompletion.observedC(intent, state)
              recorded <- acceptC(prepared, progress.saved, attempt, observed)
            } yield recorded
          }
        } yield saved
      }
    }}
  }

  private[admission] def structuredAdmissionEvidenceC(cause: String, payload: Payload): Consequence[Unit] = {
    val missing = cause.startsWith(admissionRerunCause) && payload.selected.zip(payload.receipts).exists {
      case (check, receipt) => check.effectiveTestScope == SbtTestScope.Admission &&
        receipt.exitCode.contains(0) && !receipt.processObservation.exists(_.admissionEvents.nonEmpty)
    }
    if (missing) Consequence.configurationInvalid(
      "Structured Admission rerun returned no event capture; inspect the retained result and the CNCF runtime and producer")
    else Consequence.unit
  }

  private[admission] def mayRunCheck(receipts: Vector[V.Receipt], selected: Vector[Check], index: Int): Boolean =
    selected.isDefinedAt(index) && receipts.size == index && successful(receipts, selected)

  /** The production single-check program. Every dispatch reconciles the same
    * admitted prefix, then commits a fresh intent before its owning typed UoW.
    * A returned command error exits after recording. Only a newly saved actual
    * NotStarted observation permits another dispatch within the same call.
    */
  private[admission] def runCheckC(check: Check, index: Int, verifyAfter: Boolean = false,
    verifySuccessBeforeRecording: Boolean = false)(
    progressC: () => Consequence[CheckProgress], preconditionsC: () => Consequence[Unit],
    saveC: (String, InstanceRecord, Payload) => Consequence[Saved],
    acknowledgeC: String => Consequence[Unit], runC: Check => Consequence[SbtExecutionAttempt],
    evidenceC: Payload => Consequence[Unit]): Consequence[Saved] =
    _run_attempt_c[SbtExecutionAttempt](check, index, verifyAfter, verifySuccessBeforeRecording)(
      progressC, preconditionsC, saveC, acknowledgeC, runC, attemptPayloadC,
      actual => if (check.dependency.nonEmpty) None else actual match {
        case SbtExecutionAttempt.Uncertain(_, _, reason) => Some(reason)
        case _ => None
      }, evidenceC)

  private[admission] def runCarLintCheckC(check: Check, index: Int, root: Path)(
    progressC: () => Consequence[CheckProgress], preconditionsC: () => Consequence[Unit],
    saveC: (String, InstanceRecord, Payload) => Consequence[Saved],
    acknowledgeC: String => Consequence[Unit], runC: Check => Consequence[ValidationCheckExecutionAttempt],
    evidenceC: Payload => Consequence[Unit]): Consequence[Saved] =
    _run_attempt_c[ValidationCheckExecutionAttempt](check, index, true)(
      progressC, preconditionsC, saveC, acknowledgeC, runC,
      (payload, selected, ordinal, actual) => carLintAttemptPayloadC(payload, selected, ordinal, root, actual),
      {
        case ValidationCheckExecutionAttempt.Uncertain(_, _, reason) => Some(reason)
        case _ => None
      }, evidenceC)

  private def _run_attempt_c[A](check: Check, index: Int, verifyAfter: Boolean,
    verifySuccessBeforeRecording: Boolean = false)(
    progressC: () => Consequence[CheckProgress], preconditionsC: () => Consequence[Unit],
    saveC: (String, InstanceRecord, Payload) => Consequence[Saved], acknowledgeC: String => Consequence[Unit],
    runC: Check => Consequence[A], payloadC: (Payload, Check, Int, A) => Consequence[Payload],
    commandError: A => Option[Conclusion],
    evidenceC: Payload => Consequence[Unit]): Consequence[Saved] = {
    def _dispatch_(remaining: Int): Consequence[Saved] = progressC().flatMap { progress => progress.nextAttempt match {
          case None => Consequence.success(progress.saved)
          case Some(attempt) => for {
            _ <- preconditionsC()
            prepared <- saveC(_attempt_key("intent", index, attempt), progress.saved.record, progress.saved.payload)
            _ <- acknowledgeC("goal-check-prepared:" + check.identity)
            actual <- runC(check)
            _ <- acknowledgeC("goal-check-executed:" + check.identity)
            payload <- payloadC(progress.saved.payload, check, attempt, actual)
            stopped = payload.stopped.size == progress.saved.payload.stopped.size + 1
            received = payload.receipts.size == progress.saved.payload.receipts.size + 1
            verifySuccess = verifySuccessBeforeRecording && received && successful(payload.receipts, payload.selected)
            // The candidate must still qualify before a successful result can
            // survive Advance. A failure here leaves the intent unresolved.
            _ <- if (verifySuccess) preconditionsC() else Consequence.unit
            saved <- saveC(_attempt_key("result", index, attempt), prepared.record, payload)
            _ <- acknowledgeC("goal-check-recorded:" + check.identity)
            _ <- commandError(actual).fold(Consequence.unit)(Consequence.Failure(_))
            _ <- evidenceC(saved.payload)
            _ <- if ((verifyAfter || check.dependency.nonEmpty) && (stopped || received) && !verifySuccess) preconditionsC()
              else Consequence.unit
            _ <- saved.payload.stopped.lastOption.filter(r => stopped && _native_launch_failed(r)) match {
              case Some(receipt) =>
                val detail = receipt.stderr.filterNot(_.isControl).take(1024)
                Consequence.configurationInvalid[Unit]("Native validation launch failed for " + check.identity +
                  (if (detail.nonEmpty) ": " + detail else ": no launcher diagnostic was captured"))
              case None => Consequence.unit
            }
            next <- if (stopped && remaining > 0 &&
                  saved.payload.stopped.dropRight(1) == progress.saved.payload.stopped &&
                  saved.payload.stopped.lastOption.exists(r => r.identity == check.identity &&
                    r.termination == "not-started" && _not_executed(r)))
                _dispatch_(remaining - 1) else Consequence.success(saved)
          } yield next
    }}
    _dispatch_(1)
  }

  private[admission] def attemptPayloadC(previous: Payload, check: Check, attempt: Int,
    actual: SbtExecutionAttempt): Consequence[Payload] = if (check.carLint)
    F.invalid("CAR lint requires the typed native check observation") else actual match {
    case SbtExecutionAttempt.Observed(result) => for {
      workspace <- _workspace_c(check, previous)
      _ <- _attempt_target_c(check, workspace, result.target, result.operation, previous)
      discoveryChecks = if (check.kind == WorkflowSbtValidation.Kind.TestCompile)
        previous.qualification.toVector.flatMap(_.target.supplemental).flatMap(_.metadata)
          .filter(_.buildCheckIdentity.contains(check.identity))
        else Vector.empty
      _ <- if (discoveryChecks.isEmpty) Consequence.unit
        else if (result.target.validationDiscovery && java.util.Objects.equals(result.target.workspaceId.value,
            "sm-workflow-repository-validation-" + check.ordinal) && result.discovery.exists {
              case org.goldenport.cncf.processexecution.SbtValidationDiscovery.Result.Available(build) =>
                discoveryChecks.forall(metadata =>
                  N.buildBindingMatches(metadata, build, check.ordinal))
              case org.goldenport.cncf.processexecution.SbtValidationDiscovery.Result.Unavailable(_) => true
            }) Consequence.unit else F.invalid("Managed discovery attempt crosses its captured build binding or workspace")
      _ <- if (_source_program(check, previous).forall(p => Option(result.processResult)
          .exists(process => java.util.Objects.equals(p.program, process.safeProgramIdentity)))) Consequence.unit
        else F.invalid("source-consumption check used a different admitted program")
      receipt <- V.sbtReceiptC(check.identity, check.kind, result)
      target = WorkflowSbtValidation.observedTarget(check.kind, result.target)
      facts = receipt.sbt.get
      commonRequest = WorkflowSbtValidation.nativeRequest(check.identity, facts, result.processResult, target)
      common <- WorkflowSbtValidation.commonAttemptC(commonRequest, check.kind, result)
      projected = receipt.copy(common = Some(common), executionWorkspace = Some(target.workspace), observedTarget = Some(target))
      execution = workspace.filter(_ => check.dependency.nonEmpty).map(w => GoalPhaseDependencyValidation.Execution(check.identity, attempt, w, check.kind.wire))
      executions = previous.dependencyExecutions ++ execution
      evidence <- result.compilerEvidenceJson match {
        case Some(sidecar) => SbtCompilerEvidence.decodeRetainedC(sidecar, result.processResult).flatMap(actual =>
          if (compilerEvidenceEligible(check) && actual.operation == result.operation && actual.workspaceId == target.workspace)
            Consequence.success(Vector(CompilerEvidence(check.identity, previous.candidate, sidecar)))
          else F.invalid("Compiler evidence crosses its selected validation operation or workspace"))
        case None => Consequence.success(Vector.empty[CompilerEvidence])
      }
    } yield if (_not_executed(projected)) previous.copy(stopped = previous.stopped :+ projected, dependencyExecutions = executions)
      else previous.copy(receipts = previous.receipts :+ projected, dependencyExecutions = executions,
        compilerEvidence = previous.compilerEvidence ++ evidence, lintRepairs = previous.lintRepairs ++ (if (check.kind == WorkflowSbtValidation.Kind.FixCheck && check.dependency.isEmpty)
          result.target.lintInput.flatMap(input => ScalaLintRepair.attest(check.identity, input)).toVector else Vector.empty))
    case SbtExecutionAttempt.AdmissionRejected(target, operation, conclusion) => for {
      workspace <- _workspace_c(check, previous)
      _ <- _attempt_target_c(check, workspace, target, operation, previous)
      diagnostic <- _diagnostic_c(conclusion.show)
    } yield previous.copy(admissionFailures = previous.admissionFailures :+ AdmissionFailure(check.identity, attempt, diagnostic))
    case SbtExecutionAttempt.Uncertain(target, operation, conclusion) => for {
      workspace <- _workspace_c(check, previous)
      _ <- _attempt_target_c(check, workspace, target, operation, previous)
      diagnostic <- _diagnostic_c(if (check.dependency.isEmpty) _command_diagnostic(conclusion) else conclusion.show)
    } yield previous.copy(uncertainties = previous.uncertainties :+
      Uncertainty(check.identity, attempt, diagnostic, Option.when(check.dependency.isEmpty)(true)))
    case _ => F.invalid("native check has no typed UoW attempt")
  }

  private[admission] def nativeAttemptPayloadC(previous: Payload, check: Check, attempt: Int,
    actual: E.CommonValidationAttempt): Consequence[Payload] = actual match {
    case E.CommonValidationAttempt.Observed(observation) if check.native.contains(observation.request) =>
      val receipt = V.nativeReceipt(check.identity, observation)
      if (_not_executed(receipt)) Consequence.success(previous.copy(stopped = previous.stopped :+ receipt))
      else Consequence.success(previous.copy(receipts = previous.receipts :+ receipt))
    case E.CommonValidationAttempt.AdmissionRejected(reason) =>
      _diagnostic_c(reason.show).map(diagnostic => previous.copy(
        admissionFailures = previous.admissionFailures :+ AdmissionFailure(check.identity, attempt, diagnostic)))
    case E.CommonValidationAttempt.Uncertain(reason) =>
      _diagnostic_c(reason.show).map(diagnostic => previous.copy(
        uncertainties = previous.uncertainties :+ Uncertainty(check.identity, attempt, diagnostic)))
    case _ => F.invalid("Native check result differs from selected request")
  }

  private def _car_lint_target_c(check: Check, payload: Payload): Consequence[ValidationCheckTarget] = for {
    _ <- if (check.carLint && check.carLintShape) Consequence.unit else F.invalid("Invalid CAR lint check selection")
    workspace <- _workspace_c(check, payload)
    id <- WorkspaceId.parseC(workspace.getOrElse("sm-workflow-repository-validation-" + check.ordinal))
    identity <- ValidationCheckId.parseC(check.identity)
  } yield ValidationCheckTarget(id, identity)

  private def _run_car_lint_c(core: ActionCall.Core, target: ValidationCheckTarget,
    root: Path): Consequence[ValidationCheckExecutionAttempt] = {
    val binding = RepositorySyncPurposeMaterializationContinuation.hostPlanC(core).flatMap(plan =>
      GoalPhaseCarLint.hostProgramC(plan, target, root))
    binding match {
      case Consequence.Success(program) => E.validationCheckAttemptC(core, target).flatMap {
        case ValidationCheckExecutionAttempt.Observed(result) if result.purpose != ValidationCheckPurpose.Lint ||
            result.processResult == null || result.processResult.safeProgramIdentity != program =>
          F.invalid("CAR lint observation differs from its resolved host program")
        case observed => Consequence.success(observed)
      }
      case Consequence.Failure(reason) => Consequence.success(
        ValidationCheckExecutionAttempt.AdmissionRejected(target, ValidationCheckOperation.Run, reason))
    }
  }

  private[admission] def carLintAttemptPayloadC(previous: Payload, check: Check, attempt: Int, root: Path,
    actual: ValidationCheckExecutionAttempt): Consequence[Payload] = for {
    expected <- _car_lint_target_c(check, previous)
    next <- actual match {
      case ValidationCheckExecutionAttempt.Observed(result) if result != null && result.target == expected &&
          result.operation == ValidationCheckOperation.Run && result.purpose == ValidationCheckPurpose.Lint &&
          _source_program(check, previous).forall(p => result.processResult != null &&
            p.program == result.processResult.safeProgramIdentity) =>
        V.carLintReceiptC(check.identity, root, result.processResult) match {
          case Consequence.Success(receipt) if _not_executed(receipt) =>
            Consequence.success(previous.copy(stopped = previous.stopped :+ receipt))
          case Consequence.Success(receipt) =>
            Consequence.success(previous.copy(receipts = previous.receipts :+ receipt))
          case Consequence.Failure(reason) => _diagnostic_c(reason.show).map(diagnostic =>
            previous.copy(uncertainties = previous.uncertainties :+
              Uncertainty(check.identity, attempt, diagnostic, Some(false))))
        }
      case ValidationCheckExecutionAttempt.AdmissionRejected(target, ValidationCheckOperation.Run, reason) if target == expected =>
        _diagnostic_c(reason.show).map(diagnostic => previous.copy(
          admissionFailures = previous.admissionFailures :+ AdmissionFailure(check.identity, attempt, diagnostic)))
      case ValidationCheckExecutionAttempt.Uncertain(target, ValidationCheckOperation.Run, reason) if target == expected =>
        _diagnostic_c(_command_diagnostic(reason)).map(diagnostic => previous.copy(
          uncertainties = previous.uncertainties :+ Uncertainty(check.identity, attempt, diagnostic, Some(true))))
      case _ => F.invalid("CAR lint result differs from its selected check, operation or program")
    }
  } yield next

  private def _workspace_c(check: Check, payload: Payload): Consequence[Option[String]] =
    if (GoalPhaseReviewTestReselection.caseTarget(payload, check).nonEmpty)
      Consequence.success(GoalPhaseReviewTestReselection.caseTarget(payload, check).map(_._1))
    else if (check.managedWorkspace.nonEmpty && check.dependency.isEmpty && payload.sourceConsumption.nonEmpty)
      F.invalid("Managed provider check cannot reuse a separate source-consumption binding")
    else if (check.dependency.isEmpty && payload.sourceConsumption.nonEmpty)
      payload.sourceConsumption.get.programs.find(p => p.check == check.identity && p.kind == check.wireKind)
        .map(p => Consequence.success(Some(p.workspace)))
        .getOrElse(F.invalid("primary check has no admitted source-consumption route"))
    else if (check.managedWorkspace.nonEmpty && check.dependency.isEmpty)
      Consequence.success(check.managedWorkspace)
    else GoalPhaseNativeDependencyValidation.workspaceC(check, payload.dependency, payload.dependencySource)

  private def _source_program(check: Check, payload: Payload): Option[GoalPhaseDependencySourceRevision.CheckProgram] =
    (if (check.dependency.isEmpty) payload.sourceConsumption
      else payload.dependencySource.map(GoalPhaseDependencySourceRevision.consumptionOf))
      .flatMap(_.programs.find(p => p.check == check.identity && p.kind == check.wireKind))

  private def _attempt_target_c(check: Check, workspace: Option[String], target: SbtTarget,
    operation: SbtOperation, payload: Payload): Consequence[Unit] =
    if (target != null && operation != null && check.scopeValid && target.testScope == check.effectiveTestScope &&
        target.suiteClasses == check.testOnlySuites.map(_.classes) &&
        GoalPhaseReviewTestReselection.caseTarget(payload, check).forall(value => target.scenario.contains(value._2)) &&
        workspace.forall(w => target.workspaceId.value == w) &&
        (operation match {
          case SbtOperation.Compile => check.kind == WorkflowSbtValidation.Kind.Compile
          case SbtOperation.TestCompile => check.kind == WorkflowSbtValidation.Kind.TestCompile
          case SbtOperation.Test => check.kind == WorkflowSbtValidation.Kind.Test
          case SbtOperation.TestOnly => check.kind == WorkflowSbtValidation.Kind.TestOnly
          case SbtOperation.FixCheck => check.kind == WorkflowSbtValidation.Kind.FixCheck
          case SbtOperation.PublishLocal => false
        })) Consequence.unit
    else F.invalid("native check attempt differs from its exact target or operation")

  private def _diagnostic_c(value: String): Consequence[String] =
    if (_stored_text(value) && value.trim.nonEmpty) Consequence.success(value)
    else F.invalid("native check diagnostic exceeds the retained text policy")

  private def _command_diagnostic(value: Conclusion): String = value.causes.map(_.show).mkString("\n")

  private def _outcome_c(store: Store, current: Saved): Consequence[Saved] =
      if (current.payload.receipts.size == store.initial.selected.size || !successful(current.payload.receipts, store.initial.selected)) for {
        _ <- structuredAdmissionEvidenceC(store.frontier.causation.value, current.payload)
        // A returned interruption settles the already admitted candidate. Runtime
        // stop closes process admission, including Git, before this durable result.
        _ <- if (store.compatible(current.payload) && _returned_interruption(current.payload)) Consequence.unit
          else store.preconditionsC
        passed = successful(current.payload.receipts, store.initial.selected)
        inspected <- if (store.controller.stage.toString == store.validationStage &&
            store.controller.candidate.contains(store.initial.candidate)) Consequence.success(store.controller)
          else GoalPhaseNativeCandidate.observedStateC(store.controller, store.candidate.payload, store.documentPolicy, store.recordingPaths)
        outcome = if (passed) "passed" else if (outputLimited(current.payload)) "incomplete"
        else if (!store.whole && GoalPhaseToolchainValidationRecovery.failed(current.payload)) "failed"
        else if ((!store.whole || inspected.releaseRepairActive) && inspected.effectiveRepairLimit > 0 &&
          inspected.generation < Long.MaxValue && repairable(current.payload)) {
          if (inspected.repairs < inspected.effectiveRepairLimit ||
            current.payload.receipts.lastOption.exists(row => inspected.hasReservedCheckValidation(row.identity)))
            "repair-required" else "repair-limit-reached"
        } else "failed"
        completed = current.payload.copy(outcome = Some(outcome))
        assessment <- if (passed && !store.whole && inspected.plan.steps(inspected.cursor).actionPolicy.nonEmpty)
          GoalPhaseStepAssessment.assessC(inspected, completed, store.reference("validation").identity, GoalPhaseNativeCandidate.workPaths(store.candidate.payload)).map(Some(_))
          else Consequence.success(Option.empty[GoalPhaseStepAssessment.Result])
        payload = completed.copy(assessment = assessment)
        validated <- observedStateC(inspected, payload, store.reference("validation").identity, GoalPhaseNativeCandidate.workPaths(store.candidate.payload))
        target = validated.stage.toString
        event = (if (store.whole) "phase-" else "") + (outcome match {
          case "passed" if assessment.exists(_.branch == "admit") && validated.stage == O.Stage.Closing => "checks-admitted"
          case "passed" if assessment.exists(_.branch == "triage") => "checks-triage-required"
          case "passed" if assessment.exists(_.branch == "decision") => "checks-judgment-required"
          case "passed" => "checks-passed"
          case "incomplete" => "checks-incomplete"
          case "repair-required" if validated.stage == O.Stage.Repair => "checks-repair-required"
          case _ => "checks-failed"
        })
        _ <- if (validated.stage.toString == target && domain.statemachine.GoalPhaseRunLifecycle.permits(store.validationStage, event, target))
          Consequence.unit else F.invalid("native check outcome differs from CML/controller")
        saved <- store.saveC("validation", current.record, payload)
        _ <- store.acknowledgeC("goal-checks-admitted")
      } yield saved else Consequence.success(current)

  private final class Store(adapter: WorkflowManagedMechanicalTransition[Payload], session: F.Session,
    val d: F.Declaration, val core: ActionCall.Core, val candidate: GoalPhaseNativeCandidate.Saved,
    val frontier: InstanceRecord,
    val controller: O.State, val requested: Vector[Check], val initial: Payload,
    val selectionRecord: Option[InstanceRecord], acknowledgement: String => Consequence[Unit],
    val documentPolicy: Option[GoalPhaseDocumentProgress.Policy], val recordingPaths: Vector[String],
    val dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain], val sourceBasis: Option[Q.Basis]) {
    val plan = controller.plan
    val base = candidate.payload.continuation.map(_.parent).getOrElse(controller.candidateBase)
    val whole = controller.cursor == plan.steps.size
    val checks = if (whole) controller.phaseValidationChecks else controller.stepValidationChecks
    val ownedPaths = if (whole) plan.phaseOwnedPaths else plan.steps(controller.cursor).ownedPaths
    val managementPaths = (documentPolicy.toVector.flatMap(_.paths) ++ recordingPaths).distinct
    val validationStage = if (whole) "PhaseValidation" else "Validation"
    val reviewStage = if (whole) "PhaseReview" else "Review"
    val repositoryRoot: Path = d.target.root
    private var _evidence = Option.empty[Vector[org.simplemodeling.textus.smworkflow.value.EvidenceRecordingState]]
    private val _carried_receipts = if (isCarriedPrefix(frontier.causation.value)) initial.receipts.size else 0
    def evidenceC(payload: Payload): Consequence[Vector[org.simplemodeling.textus.smworkflow.value.EvidenceRecordingState]] =
      _evidence.fold(GoalPhaseNativeEvidence.recordC(d, core, session.current.identity.value, payload, _carried_receipts).map { value =>
        if (value.exists(_.evidence.nonEmpty)) _evidence = Some(value)
        value
      })(Consequence.success)
    private val _prefix = if (requested.exists(_.metadata.nonEmpty)) requested.takeWhile(_.metadata.isEmpty) else Vector.empty
    def _selection_pending: Boolean = selectionRecord.isEmpty && requested.exists(_.metadata.nonEmpty)
    private def _prefix_saved_c(complete: Boolean): Consequence[Saved] =
      if (_prefix.isEmpty) Consequence.success(Saved(frontier, initial))
      else for {
        saved <- _chain_saved_c(Saved(frontier, initial.copy(selected = _prefix, receipts = Vector.empty,
          outcome = None, metadata = Vector.empty, stopped = Vector.empty, admissionFailures = Vector.empty,
          uncertainties = Vector.empty, newAttempts = Vector.empty)))
        _ <- if (!complete || (saved.payload.receipts.size == _prefix.size && successful(saved.payload.receipts, _prefix)))
          Consequence.unit else F.invalid("Metadata selection requires the actual complete successful ordinary prefix")
      } yield saved
    def retainedSelectionC(saved: Saved): Consequence[Store] = for {
      prefix <- _prefix_saved_c(true)
      _ <- if (requested.exists(_.metadata.nonEmpty) && Option(saved).exists(value =>
          Option(value.record).nonEmpty && Option(value.payload).nonEmpty) &&
          saved.payload.sourceRevision == frontier.revision.value.toString && saved.payload.step == initial.step &&
          saved.payload.candidate == initial.candidate && saved.payload.qualification == initial.qualification &&
          saved.payload.receipts == prefix.payload.receipts &&
          _same_attempt_facts(saved.payload, prefix.payload) && saved.payload.lintRepairs == prefix.payload.lintRepairs && saved.payload.outcome.isEmpty)
        Consequence.unit else F.invalid("Retained native metadata selection crosses its Validation frontier")
      _ <- _adjacent_record_c(prefix.record, saved.record, "ordered-validation:selection", frontier.currentProgression)
      _ <- N.validateRetainedC(requested, saved.payload.selected, saved.payload.metadata, _authenticated_checks(saved.payload))
    } yield new Store(adapter, session, d, core, candidate, frontier, controller, requested,
      saved.payload, Some(saved.record), acknowledgement, documentPolicy, recordingPaths, dependencyChain, sourceBasis)
    def discoveryUnavailable(payload: Payload): Boolean = payload.receipts.lastOption.exists(receipt =>
      requested.exists(_.metadata.exists(_.buildCheckIdentity.contains(receipt.identity))) &&
        receipt.sbt.exists(f => f.kind == WorkflowSbtValidation.Kind.TestCompile &&
          f.outcome == WorkflowSbtValidation.Outcome.Unverified && f.reason.contains("DiscoveryUnavailable")))
    private def _setup(saved: Saved, diagnostic: String): Either[SetupRequired, (Store, Saved)] =
      Left(SetupRequired(saved, diagnostic.filterNot(_.isControl).take(4096)))
    def prepareSelectionC: Consequence[Either[SetupRequired, (Store, Saved)]] =
      if (selectionRecord.nonEmpty || !requested.exists(_.metadata.nonEmpty))
        Consequence.success(Right((this, Saved(selectionRecord.getOrElse(frontier), initial))))
      else for {
        retained <- _prefix_saved_c(false)
        _ <- requested.indices.drop(_prefix.size).foldLeft(Consequence.unit) { (prior, index) => for {
          _ <- prior
          intent <- loadC(_attempt_key("intent", index, 0))
          result <- loadC(_attempt_key("result", index, 0))
          recovery <- loadC(_attempt_key("recovery", index, 0))
          observation <- loadC(_attempt_key("failure-observation", index, 0))
          _ <- if (intent.isEmpty && result.isEmpty && recovery.isEmpty && observation.isEmpty) Consequence.unit
            else F.invalid("Metadata checks precede their actual retained selection")
        } yield () }
        prepared <- if (discoveryUnavailable(retained.payload)) for {
            _ <- _latest_c(retained)
            _ <- preconditionsC
          } yield _setup(retained, "Managed TestCompile discovery is unavailable: " + retained.payload.receipts.last.stdout +
            " " + retained.payload.receipts.last.stderr)
          else if (_prefix.nonEmpty && (retained.payload.receipts.size != _prefix.size ||
            !successful(retained.payload.receipts, _prefix))) Consequence.success(Right((this, Saved(frontier, initial))))
          else for {
            _ <- _latest_c(retained)
            _ <- preconditionsC
            parent <- Option(classOf[D.Inventory].getClassLoader).map(Consequence.success)
              .getOrElse(F.invalid("Native metadata selection requires the CNCF discovery ABI ClassLoader"))
            captured <- L.captureC(requested, core, initial.step, ownedPaths, d.candidatePaths)
            prepared <- N.buildsC(requested, retained.payload.receipts).flatMap(builds =>
              N.prepareC(requested, parent, captured, builds)) match {
              case Consequence.Success(selected) => for {
                saved <- saveC("selection", retained.record, retained.payload.copy(selected = selected._1, metadata = selected._2))
                store <- retainedSelectionC(saved)
              } yield Right((store, saved))
              case refusal => Consequence.success(_setup(retained, refusal.toString))
            }
          } yield prepared
      } yield prepared
    private def _chain_saved_c(source: Saved): Consequence[Saved] =
      source.payload.selected.indices.drop(source.payload.receipts.size).foldLeft(Consequence.success(source)) { (prior, index) =>
        prior.flatMap { current =>
          if (current.payload.receipts.size == index && successful(current.payload.receipts, source.payload.selected))
            _check_progress_c(current, index, source.payload).map(_.saved)
          else for {
            intent <- loadC(_attempt_key("intent", index, 0))
            result <- loadC(_attempt_key("result", index, 0))
            recovery <- loadC(_attempt_key("recovery", index, 0))
            observation <- loadC(_attempt_key("failure-observation", index, 0))
            _ <- if (intent.isEmpty && result.isEmpty && recovery.isEmpty && observation.isEmpty) Consequence.unit
              else F.invalid("Retained checks have a future noncontiguous original attempt")
          } yield current
        }
      }
    def _check_progress_c(previous: Saved, index: Int, selection: Payload = initial): Consequence[CheckProgress] =
      _verified_attempts_c(previous, index, selection).map(_._1)
    private def _verified_attempts_c(previous: Saved, index: Int, selection: Payload):
      Consequence[(CheckProgress, Vector[Attempt])] = {
      def _load_(attempt: Int, attempts: Vector[Attempt]): Consequence[(CheckProgress, Vector[Attempt])] = for {
        intent <- loadC(_attempt_key("intent", index, attempt))
        result <- loadC(_attempt_key("result", index, attempt))
        recovery <- loadC(_attempt_key("recovery", index, attempt))
        observation <- loadC(_attempt_key("failure-observation", index, attempt))
        pairs = attempts :+ Attempt(intent, result, recovery, observation)
        progress <- reconcileAttemptsC(previous, selection, index, pairs)
        latest <- if (intent.nonEmpty && (result.nonEmpty || recovery.nonEmpty) && progress.nextAttempt.nonEmpty)
          _load_(progress.nextAttempt.get, pairs) else Consequence.success((progress, pairs))
      } yield latest
      _load_(0, Vector.empty)
    }
    def terminalAttemptC(failed: Saved, expected: TerminalOutcome): Consequence[TerminalAttempt] = for {
      actual <- actualTerminalAttemptC(failed, "failed", terminalOutcome(failed.payload).contains(expected))
    } yield TerminalAttempt(expected, actual._1, actual._2, actual._3, actual._4)
    def emptySupplementalC(failed: Saved): Consequence[(Saved, Saved)] = for {
      _ <- if (whole && emptySupplementalSuites(failed.payload).nonEmpty && compatible(failed.payload) &&
          failed.payload.selected == initial.selected) Consequence.unit
        else F.invalid("Final Phase recovery requires an actual terminal zero-test supplemental selection")
      stored <- loadC("validation")
      chain <- _chain_saved_c(Saved(selectionRecord.getOrElse(frontier), initial))
      index = initial.selected.size - 1
      intent <- loadC(_attempt_key("intent", index, 0)).flatMap(
        _.map(Consequence.success).getOrElse(F.invalid("No actual supplemental TestOnly intent")))
      result <- loadC(_attempt_key("result", index, 0)).flatMap(
        _.map(Consequence.success).getOrElse(F.invalid("No actual supplemental TestOnly result")))
      _ <- if (stored.contains(failed) && chain == result && result.payload.copy(outcome = Some("failed")) == failed.payload &&
          intent.payload.receipts == result.payload.receipts.dropRight(1)) Consequence.unit
        else F.invalid("Supplemental TestOnly evidence differs from its actual completed validation chain")
      _ <- _adjacent_record_c(intent.record, result.record, "ordered-validation:" + _attempt_key("result", index, 0),
        Some(ProgressionReference("phase.PhaseValidation")))
      _ <- _adjacent_record_c(result.record, failed.record, "ordered-validation:validation",
        Some(ProgressionReference("phase.Decision")))
    } yield intent -> result
    def actualTerminalAttemptC(failed: Saved, expectedOutcome: String, eligible: Boolean):
      Consequence[(Int, Saved, Saved, Saved)] = for {
      _ <- if (whole && initial.selected.size == 1 && failed.payload.outcome.contains(expectedOutcome) &&
          eligible && failed.payload.receipts.size == 1) Consequence.unit
        else F.invalid("Phase repair requires its exact single typed terminal check")
      verified <- _verified_attempts_c(Saved(selectionRecord.getOrElse(frontier), initial), 0, initial)
      (progress, attempts) = verified
      pair <- attempts.lastOption match {
        case Some(Attempt(Some(intent), Some(result), None, None)) if progress.nextAttempt.isEmpty && progress.saved == result =>
          Consequence.success((intent, result))
        case _ => F.invalid("known failed validation has no final actual intent/result pair")
      }
      (intent, result) = pair
      saved <- loadC("validation").flatMap(_.map(Consequence.success)
        .getOrElse(F.invalid("original failed validation receipt is absent")))
      _ <- if (saved == failed && compatible(saved.payload) &&
          saved.payload == result.payload.copy(outcome = Some(expectedOutcome))) Consequence.unit
        else F.invalid("known failed validation differs from its complete terminal result")
      _ <- _adjacent_record_c(result.record, saved.record, "ordered-validation:validation",
        Some(ProgressionReference("phase.Decision")))
    } yield (attempts.size - 1, intent, result, saved)
    def reassessedAdmissionC(decision: InstanceRecord, successorRevision: String,
      structuredRerun: Boolean): Consequence[Payload] = for {
      failed <- loadC("validation").flatMap(_.map(Consequence.success)
        .getOrElse(F.invalid("Step Admission reassessment has no original final validation")))
      _ <- if (!whole && initial.receipts.isEmpty && failed.record == decision) Consequence.unit
        else F.invalid("Step Admission reassessment is not at its original final Step Decision")
      _ <- completedC(failed)
      corrected <- reassessedAdmissionPrefix(failed.payload, successorRevision, structuredRerun).map(Consequence.success)
        .getOrElse(F.invalid("Original Admission capture does not prove its retained selected cases succeeded"))
      index = failed.payload.receipts.size - 1
      intent <- loadC(_attempt_key("intent", index, 0)).flatMap(_.map(Consequence.success)
        .getOrElse(F.invalid("Step Admission reassessment has no original check intent")))
      result <- loadC(_attempt_key("result", index, 0)).flatMap(_.map(Consequence.success)
        .getOrElse(F.invalid("Step Admission reassessment has no original check result")))
      _ <- if (result.payload.copy(outcome = failed.payload.outcome) == failed.payload &&
          result.payload.receipts.dropRight(1) == intent.payload.receipts) Consequence.unit
        else F.invalid("Step Admission reassessment differs from its original terminal result and intent")
      _ <- _adjacent_record_c(intent.record, result.record, "ordered-validation:" + _attempt_key("result", index, 0),
        Some(ProgressionReference("phase.Validation")))
      _ <- _adjacent_record_c(result.record, decision, "ordered-validation:validation", Some(ProgressionReference("phase.Decision")))
    } yield corrected
    def pendingSelectionC: Consequence[Option[Saved]] =
      for {
        saved <- _chain_saved_c(Saved(selectionRecord.getOrElse(frontier), initial))
        _ <- _latest_c(saved)
      } yield Option.when(saved.record.revision.value > frontier.revision.value)(saved)
    def pendingRepairSelectionC(readThrough: Option[InstanceRecord] = None): Consequence[Option[Saved]] = for {
      saved <- _chain_saved_c(Saved(selectionRecord.getOrElse(frontier), initial))
      current <- _actual_record_c
      next <- GoalPhaseNativeHistory.nextC(current, saved.record)
      bounded <- readThrough.filter(_ == saved.record).filter(_ => completedDevelopmentReconstructionPrefix(saved) &&
        (completedMetadataPreparationPrefix(saved) || next.exists(_.causation.value == GoalPhaseDevelopmentReconstruction.causation)))
        .fold(Consequence.success(false))(record => GoalPhaseNativeHistory.prefixC(current, record.revision).map(_ == record))
      _ <- if (current == saved.record || next.exists(_.causation.value ==
          "ordered-validation-repair-adoption:" + saved.record.revision.value) ||
          GoalPhaseReviewTestDeferral.followed(current, saved.record) || bounded) Consequence.unit
        else F.invalid("Retained pending check has an unrelated later native record")
    } yield Option.when(saved.record.revision.value > frontier.revision.value)(saved)
    private def _unresolved_c(strict: Boolean = true): Consequence[(Saved, Saved, Int, Int)] = for {
      completed <- loadC("validation")
      _ <- if (completed.isEmpty) Consequence.unit else F.invalid("completed validation has no recovery decision")
      saved <- (if (strict) pendingSelectionC else pendingRepairSelectionC()).flatMap(_.map(Consequence.success)
        .getOrElse(F.invalid("validation recovery has no actual unresolved saved intent")))
      index = saved.payload.receipts.size
      _ <- if (index < saved.payload.selected.size && saved.payload.outcome.isEmpty &&
          successful(saved.payload.receipts, saved.payload.selected) && !continuable(saved)) Consequence.unit
        else F.invalid("validation recovery is not at an unresolved selected check")
      selected = saved.payload.selected(index)
      uncertain = saved.payload.uncertainties.lastOption.filter(f => f.checkIdentity == selected.identity &&
        saved.record.causation.value == "ordered-validation:" + _attempt_key("result", index, f.attempt))
      intentPrefix = "ordered-validation:check-intent-" + index
      ordinal <- uncertain.map(f => Consequence.success(f.attempt)).getOrElse {
        val cause = saved.record.causation.value
        if (cause == intentPrefix) Consequence.success(0)
        else if (cause.startsWith(intentPrefix + "-retry-")) {
          val suffix = cause.substring((intentPrefix + "-retry-").length)
          suffix.toIntOption.filter(n => n > 0 && n < Int.MaxValue && n.toString == suffix)
            .map(Consequence.success).getOrElse(F.invalid("validation recovery intent ordinal is invalid"))
        } else F.invalid("validation recovery has no actual unresolved intent or uncertain result")
      }
      intent <- loadC(_attempt_key("intent", index, ordinal)).flatMap(_.map(Consequence.success)
        .getOrElse(F.invalid("validation recovery original intent is absent")))
      result <- loadC(_attempt_key("result", index, ordinal))
      recovery <- loadC(_attempt_key("recovery", index, ordinal))
      _ <- if (recovery.isEmpty && (if (uncertain.nonEmpty) result.contains(saved)
          else result.isEmpty && intent == saved)) Consequence.unit
        else F.invalid("validation recovery is stale or already authorized")
    } yield (saved, intent, index, ordinal)
    def recoveryTargetC: Consequence[GoalPhaseValidationRecovery.RecoveryTarget] = _recovery_target_c(true)
    def repairRecoveryTargetC: Consequence[GoalPhaseValidationRecovery.RecoveryTarget] = _recovery_target_c(false)
    private def _recovery_target_c(strict: Boolean): Consequence[GoalPhaseValidationRecovery.RecoveryTarget] = _unresolved_c(strict).map {
      case (saved, intent, index, ordinal) =>
        val check = saved.payload.selected(index)
        GoalPhaseValidationRecovery.RecoveryTarget(frontier.identity.value, plan.identity, plan.revision,
          session.started.receipt.payload.value.base, initial.candidate, initial.sourceRevision,
          saved.record.revision.value.toString, initial.step, check.identity, check.ordinal, ordinal,
          intent.record.revision.value.toString, dependency = check.dependency.flatMap(_ => initial.dependency).map(GoalPhaseDependencyValidation.subject),
          reviewTests = if (strict && !whole) GoalPhaseReviewTestDeferral.suites(saved.payload) else None)
    }
    /** Confirms the current unresolved selection; the deferral itself starts no check. */
    def deferrableReviewTestsC(expected: GoalPhaseValidationRecovery.RecoveryTarget): Consequence[Saved] = for {
      actual <- recoveryTargetC
      _ <- if (actual == expected && actual.reviewTests.nonEmpty) Consequence.unit
        else F.invalid("Review test deferral crosses its complete current recovery target")
      _ <- preconditionsC
      unresolved <- _unresolved_c()
    } yield unresolved._1
    def appendRecoveryC(expected: GoalPhaseValidationRecovery.RecoveryTarget, authorization: NewAttempt): Consequence[Saved] = for {
      actual <- recoveryTargetC
      _ <- if (actual == expected && authorization != null && authorization.checkIdentity == actual.checkIdentity &&
          authorization.attempt == actual.attempt && authorization.intentRevision == actual.intentRevision)
        Consequence.unit else F.invalid("new-attempt authorization crosses its complete current recovery target")
      unresolved <- _unresolved_c()
      (saved, _, index, ordinal) = unresolved
      payload = saved.payload.copy(newAttempts = saved.payload.newAttempts :+ authorization)
      next <- saveC(_attempt_key("recovery", index, ordinal), saved.record, payload)
    } yield next
    def observeReviewFollowupFailureC(evidence: GoalPhaseReviewFollowupFailure.Evidence): Consequence[Saved] = for {
      actual <- recoveryTargetC
      unresolved <- _unresolved_c()
      (saved, intent, index, ordinal) = unresolved
      check = saved.payload.selected(index)
      program <- saved.payload.qualification.flatMap(q => GoalPhaseReviewFollowup.captured(q.target))
        .flatMap(_.find(p => GoalPhaseReviewFollowup.check(p) == check))
        .filter(_ => !whole && saved == intent && check.dependency.isEmpty && saved.payload.sourceConsumption.isEmpty)
        .map(Consequence.success).getOrElse(F.invalid("No current unmatched fixed Step review TestOnly intent"))
      _ <- preconditionsC
      _ <- GoalPhaseReviewFollowup.beforeCheckC(d, core, saved.payload.qualification, check)
      observation <- GoalPhaseReviewFollowupFailure.observeC(evidence, actual,
        core.component.get.core.instanceId.canonicalKey, session.participantIdentity, program, repositoryRoot.toString,
        "sm-workflow-repository-validation-" + program.ordinal)
      next <- saveC(_attempt_key("failure-observation", index, ordinal), intent.record,
        saved.payload.copy(receipts = saved.payload.receipts :+ GoalPhaseReviewFollowupFailure.receipt(observation),
          reviewFollowupFailure = Some(observation)))
    } yield next
    private def _actual_record_c: Consequence[InstanceRecord] = GoalPhaseNativeValidation._actual_record_c(session, core, frontier)
    private def _latest_c(saved: Saved): Consequence[Unit] = _actual_record_c.flatMap { current =>
      if (current == saved.record) Consequence.unit
      else F.invalid("Retained validation chain omits an actual later native record")
    }
    def reference(key: String) = _reference(frontier, key)
    def loadC(key: String): Consequence[Option[Saved]] = _load_c(adapter, session, core, frontier, key)
    def saveC(key: String, from: InstanceRecord, payload: Payload): Consequence[Saved] = for {
      _ <- if (_valid_payload(payload) && from.suspension.isEmpty &&
          from.currentProgression.contains(ProgressionReference("phase." + validationStage))) Consequence.unit
        else F.invalid("check intent/result has no actual unsuspended Validation frontier")
      target = payload.outcome.map {
        case "passed" if payload.assessment.exists(_.branch == "admit") && !controller.stepReviewRequired => "Closing"
        case "passed" if payload.assessment.exists(_.branch == "triage") => "Triage"
        case "passed" if payload.assessment.exists(_.branch == "decision") => "Decision"
        case "passed" => reviewStage
        case "repair-required" => "Repair"
        case _ => "Decision"
      }.getOrElse(validationStage)
      saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, reference(key), from, from.revision,
        F.history(from, "phase." + target, "ordered-validation:" + key), TypedValue(codec.typeIdentity, payload)),
        ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
    } yield Saved(saved.receipt.next, saved.receipt.payload.value)
    def compatible(payload: Payload): Boolean =
      _compatible_payload(initial, payload)
    def completedC(saved: Saved): Consequence[Saved] = for {
      prefix <- _chain_saved_c(Saved(selectionRecord.getOrElse(frontier), initial))
      _ <- structuredAdmissionEvidenceC(frontier.causation.value, prefix.payload)
      _ <- if (Option(saved).exists(value => compatible(value.payload))) Consequence.unit
        else F.invalid("retained check outcome crosses its selected candidate or binding")
      _ <- if (saved.payload.receipts == prefix.payload.receipts && _same_attempt_facts(saved.payload, prefix.payload) && saved.payload.lintRepairs == prefix.payload.lintRepairs &&
          saved.payload.dependencyExecutions == prefix.payload.dependencyExecutions &&
          (prefix.payload.receipts.size == initial.selected.size || !successful(prefix.payload.receipts, initial.selected)))
        Consequence.unit else F.invalid("retained outcome has no actual complete or failed check chain")
      inspected <- if (controller.stage.toString == validationStage && controller.candidate.contains(initial.candidate))
        Consequence.success(controller)
        else GoalPhaseNativeCandidate.observedStateC(controller, candidate.payload, documentPolicy, recordingPaths)
      state <- observedStateC(inspected, saved.payload, reference("validation").identity, GoalPhaseNativeCandidate.workPaths(candidate.payload))
      _ <- _adjacent_record_c(prefix.record, saved.record, "ordered-validation:validation",
        Some(ProgressionReference("phase." + state.stage.toString)))
    } yield saved
    def preconditionsC: Consequence[Unit] = for {
      _ <- controller.preparedValidationInputs.fold(Consequence.unit) { prepared =>
        if (initial.selected == prepared.selection && initial.qualification.isEmpty)
          ScalaMetalsProcess.preparedInputsCurrentC(core, prepared.workspace, prepared.files)
        else F.invalid("Prepared Metals validation selection differs from the original primary checks")
      }
      _ <- reconstructionReuseOrigin(frontier.causation.value).fold(Consequence.unit) { (_, _, reportrepair) =>
        _reconstruction_programs_c(d, core, initial, reportrepair)
      }
      _ <- initial.qualification.filter(q => GoalPhaseReviewFollowup.applies(q.target)).fold(Consequence.unit) { q =>
        selectedChecksC(d, plan, Some(initial.step), stepFixCheckSuppression = controller.stepFixCheckSuppression).flatMap { selected =>
          if (selected == q.target.required && GoalPhaseQualification.configured(d, controller).isEmpty)
            Consequence.unit else F.invalid("The original Step check selection changed before review validation")
        }
      }
      _ <- admissionReuseCurrentC(d, core, candidate, controller, Saved(frontier, initial))
      _ <- candidate.payload.committedWork.fold(Consequence.unit)(work =>
        GoalPhaseCommittedStepWork.authenticateC(session, core, candidate, controller).flatMap(_ =>
          GoalPhaseCommittedStepWork.observeC(d, core, work)))
      _ <- GoalPhaseDependencySourceRevision.chainFreshnessC(core, dependencyChain,
        initial.dependency.toVector, initial.dependencySource.toVector)
      consumptionbase <- admittedSourceConsumptionC(candidate.payload.dependencySourceCapture, dependencyChain)
      _ <- if (sourceBasis.fold(consumptionbase == initial.sourceConsumption)(basis => consumptionbase.contains(basis.base)))
        Consequence.unit else F.invalid("Current source consumption base differs from its retained native selection")
      registrations <- _canonical_registrations_c(consumptionbase, candidate.payload.dependencySourceCapture,
        dependencyChain, d.dependencySourceConsumptions)
      _ <- sourceBasis.filter(basis => initial.sourceConsumption.exists(_ != basis.base)).fold(Consequence.unit) { basis => for {
        _ <- if (basis.plan == controller.plan) Consequence.unit else F.invalid("Extended check launch crosses its canonical Plan")
        policy <- GoalPhasePrerequisitePublicationRecovery.processPolicyC(d, core)
        _ <- Q.launchC(basis, initial.sourceConsumption.get, initial.selected,
          registrations, d.phaseValidationPolicy, policy)
      } yield () }
      parent <- B.parentC(controller.tipSnapshot, candidate.payload.continuation)
      _ <- if (parent == base && (controller.candidateParent.isEmpty || controller.candidateBase == parent)) Consequence.unit
        else F.invalid("native validation candidate parent differs from its retained proof")
      root <- G.rootC(core)
      actual <- G.observeC(core)
      _ <- GoalPhaseNativeCandidate.requireQualifiedFixturesC(candidate.payload, actual.dirty)
      tree <- G.indexTreeC(core)
      scoped = candidate.payload.selectedPaths
      _ <- if (root == d.target.root.toString && actual.branch == d.target.localBranch &&
          actual.head == parent.head && actual.head == initial.candidate.head && actual.tree == parent.tree &&
          tree == initial.candidate.tree && candidate.payload.selectedPaths == candidate.payload.stagedPaths &&
          (whole || B.pathsOwned(scoped, ownedPaths)) &&
          (!whole || (if (controller.releaseRepairActive) plan.phasePathsOwned(candidate.payload.selectedPaths)
            else candidate.payload.selectedPaths.forall(managementPaths.contains))) &&
          B.scopedDirty(actual.dirty, scoped, true) && (!whole ||
            actual.dirty.filter(B.touches(_, plan.phaseRepairInventory)).forall(p =>
              plan.phasePathsOwned((Vector(p.path) ++ p.renamedFrom.toVector).distinct)))) Consequence.unit
        else F.invalid("actual native candidate cannot establish the selected check preconditions")
      unchangedStepSelection = frontier.causation.value.startsWith(admissionRerunCause) ||
        (initial.fixCheckResumption.nonEmpty && initial.admissionReuse.isEmpty)
      _ <- if (!unchangedStepSelection ||
          B.stepChangesWithinSelection(actual.dirty, ownedPaths, scoped)) Consequence.unit
        else F.invalid("Validation resumption no longer has its unchanged selected Step source")
      oid <- GitObjectId.parseC(parent.head)
      paths <- E.executeGitC(core, GitOperation.PendingPaths(oid)).flatMap(_.valueC)
      _ <- if (B.pathsOwned(paths.map(_.value), scoped) && (!whole || plan.phasePathsOwned(paths.map(_.value)))) Consequence.unit
        else F.invalid("native validation includes an unrelated index delta")
      after <- G.observeC(core)
      _ <- GoalPhaseNativeCandidate.requireQualifiedFixturesC(candidate.payload, after.dirty)
      index <- G.indexTreeC(core)
      afterroot <- G.rootC(core)
      _ <- if (afterroot == root && after.branch == actual.branch && after.head == parent.head && after.tree == parent.tree &&
          index == initial.candidate.tree && B.scopedDirty(after.dirty, scoped, true) &&
          (!unchangedStepSelection ||
            B.stepChangesWithinSelection(after.dirty, ownedPaths, scoped)) && (!whole ||
            after.dirty.filter(B.touches(_, plan.phaseRepairInventory)).forall(p =>
              plan.phasePathsOwned((Vector(p.path) ++ p.renamedFrom.toVector).distinct)))) Consequence.unit
        else F.invalid("native validation frontier drifted during observation")
    } yield ()
    def acknowledgeC(stage: String): Consequence[Unit] = acknowledgement(stage) match {
      case Consequence.Success(_) => Consequence.unit
      case _ => org.goldenport.cncf.datastore.DataStoreConditionalTransitionFailure.transactionIndeterminate(
        "GoalPhase validation acknowledgement interrupted; retained intent is not replayed: " + stage)
    }
  }
  /** Reconcile actual immutable attempts only; missing results never establish execution facts. */
  private[admission] def reconcileAttemptsC(previous: Saved, initial: Payload, index: Int,
    attempts: Vector[Attempt]): Consequence[CheckProgress] = for {
    _ <- if (Option(previous).exists(value => Option(value.record).nonEmpty) && _valid_payload(initial) &&
        _compatible_payload(initial, previous.payload) && initial.outcome.isEmpty && previous.payload.outcome.isEmpty &&
        index >= 0 && index < initial.selected.size && previous.payload.receipts.size == index &&
        successful(previous.payload.receipts, initial.selected) && initial.receipts.size <= index &&
        previous.payload.receipts.take(initial.receipts.size) == initial.receipts &&
        _attempt_facts_prefix(initial, previous.payload) &&
        previous.payload.stopped.forall(_.identity != initial.selected(index).identity) &&
        previous.payload.admissionFailures.forall(_.checkIdentity != initial.selected(index).identity) &&
        previous.payload.uncertainties.forall(_.checkIdentity != initial.selected(index).identity) &&
        previous.payload.newAttempts.forall(_.checkIdentity != initial.selected(index).identity) &&
        previous.record.suspension.isEmpty && previous.record.currentProgression.exists(p =>
          java.util.Objects.equals(p, ProgressionReference("phase.Validation")) ||
            java.util.Objects.equals(p, ProgressionReference("phase.PhaseValidation"))) &&
        initial.sourceRevision.toLongOption.exists(v => v > 0 && v.toString == initial.sourceRevision &&
          v <= previous.record.revision.value) &&
        Option(attempts).nonEmpty) Consequence.unit else F.invalid("Retained attempts have no exact selected Validation input")
    _ <- previous.record.validateC
    progress <- attempts.zipWithIndex.foldLeft(Consequence.success(CheckProgress(previous, Some(0)))) {
      case (prior, (attempt, ordinal)) => prior.flatMap { current =>
        if (!Option(attempt).exists(value => Option(value.intent).nonEmpty && Option(value.result).nonEmpty &&
            Option(value.recovery).nonEmpty && Option(value.observation).nonEmpty) || !current.nextAttempt.contains(ordinal))
          F.invalid("Retained check attempts follow an unresolved or completed attempt")
        else attempt match {
          case Attempt(None, None, None, None) =>
            if (ordinal == attempts.size - 1) Consequence.success(current)
            else F.invalid("Retained check attempts have a missing pair before a later attempt")
          case Attempt(None, _, _, _) => F.invalid("Retained check result or recovery has no matching intent")
          case Attempt(Some(intent), result, recovery, observation) =>
            val check = initial.selected(index)
            for {
            _ <- if (Option(intent).exists(value => value.payload.copy(sbtIntent = None) == current.saved.payload.copy(sbtIntent = None) &&
              value.payload.sbtIntent.forall(sbt => _managed_sbt_check(initial, check) && sbt.valid && {
                val c = sbt.ownerContext
                val step = Option.when(current.saved.record.currentProgression.contains(ProgressionReference("phase.Validation")))(initial.step)
                c.session == current.saved.record.identity && c.sourceRevision.value.toString == initial.sourceRevision &&
                  c.step == step && c.candidateHead.value == initial.candidate.head &&
                  c.candidateTree.value == initial.candidate.tree && c.check == check.identity && c.attempt == ordinal &&
                  sbt.operation == E.validationOperation(check.kind) && sbt.target.workspace.value == check.workspaceIdentity &&
                  sbt.target.testOnlySuites == check.testOnlySuites
              }))) Consequence.unit
              else F.invalid("Retained intent changes its actual prior payload")
            _ <- _adjacent_record_c(current.saved.record, intent.record,
              "ordered-validation:" + _attempt_key("intent", index, ordinal), current.saved.record.currentProgression)
            observed <- result match {
              case None => Consequence.success(CheckProgress(intent, None,
                intent.payload.sbtIntent.map(_ => current.saved -> ordinal)))
              case Some(saved) => for {
                _ <- if (Option(saved).exists(value => _compatible_payload(initial, value.payload) && value.payload.outcome.isEmpty &&
                  value.payload.sbtIntent.isEmpty))
                  Consequence.unit else F.invalid("Retained result crosses its selected metadata or candidate")
                _ <- _adjacent_record_c(intent.record, saved.record,
                  "ordered-validation:" + _attempt_key("result", index, ordinal), intent.record.currentProgression)
                stopped = saved.payload.stopped.size == current.saved.payload.stopped.size + 1 &&
                  saved.payload.stopped.dropRight(1) == current.saved.payload.stopped &&
                  saved.payload.receipts == current.saved.payload.receipts &&
                  saved.payload.admissionFailures == current.saved.payload.admissionFailures &&
                  saved.payload.uncertainties == current.saved.payload.uncertainties &&
                  saved.payload.newAttempts == current.saved.payload.newAttempts &&
                  saved.payload.stopped.lastOption.exists(r => r.identity == initial.selected(index).identity && _not_executed(r)) &&
                  saved.payload.compilerEvidence == current.saved.payload.compilerEvidence &&
                  saved.payload.managedCompilerEvidence == current.saved.payload.managedCompilerEvidence &&
                  saved.payload.lintRepairs == current.saved.payload.lintRepairs
                completed = saved.payload.receipts.size == index + 1 &&
                  saved.payload.receipts.dropRight(1) == current.saved.payload.receipts &&
                  _same_attempt_facts(saved.payload.copy(compilerEvidence = current.saved.payload.compilerEvidence,
                    managedCompilerEvidence = current.saved.payload.managedCompilerEvidence), current.saved.payload) &&
                  saved.payload.managedCompilerEvidence.take(current.saved.payload.managedCompilerEvidence.size) == current.saved.payload.managedCompilerEvidence &&
                  saved.payload.managedCompilerEvidence.drop(current.saved.payload.managedCompilerEvidence.size).forall(_.check == initial.selected(index).identity) &&
                  saved.payload.managedCompilerEvidence.size <= current.saved.payload.managedCompilerEvidence.size + 1 &&
                  saved.payload.compilerEvidence.take(current.saved.payload.compilerEvidence.size) == current.saved.payload.compilerEvidence &&
                  saved.payload.compilerEvidence.drop(current.saved.payload.compilerEvidence.size).forall(_.check == initial.selected(index).identity) &&
                  saved.payload.compilerEvidence.size <= current.saved.payload.compilerEvidence.size + 1 &&
                  ScalaLintRepair.appendValid(current.saved.payload.lintRepairs, saved.payload.lintRepairs, initial.selected(index).identity)
                rejected = saved.payload.admissionFailures.size == current.saved.payload.admissionFailures.size + 1 &&
                  saved.payload.admissionFailures.dropRight(1) == current.saved.payload.admissionFailures &&
                  saved.payload.admissionFailures.lastOption.exists(f => f.checkIdentity == initial.selected(index).identity && f.attempt == ordinal) &&
                  saved.payload.copy(admissionFailures = current.saved.payload.admissionFailures) == current.saved.payload.copy(sbtIntent = None)
                uncertain = saved.payload.uncertainties.size == current.saved.payload.uncertainties.size + 1 &&
                  saved.payload.uncertainties.dropRight(1) == current.saved.payload.uncertainties &&
                  saved.payload.uncertainties.lastOption.exists(f => f.checkIdentity == initial.selected(index).identity && f.attempt == ordinal) &&
                  saved.payload.copy(uncertainties = current.saved.payload.uncertainties) == current.saved.payload
                managed = (saved.payload.receipts.drop(index) ++
                  saved.payload.stopped.drop(current.saved.payload.stopped.size)).flatMap(_.managedSbt).map(_.intent)
                _ <- if (managed == (if (rejected) Vector.empty else intent.payload.sbtIntent.toVector)) Consequence.unit
                  else F.invalid("Retained terminal result differs from the original durable SBT execution UUID")
                workspace <- _workspace_c(initial.selected(index), initial)
                executions <- if (initial.selected(index).dependency.nonEmpty && (stopped || completed))
                  workspace.map(value => Consequence.success(current.saved.payload.dependencyExecutions :+
                    GoalPhaseDependencyValidation.Execution(initial.selected(index).identity, ordinal, value,
                      initial.selected(index).kind.wire)))
                    .getOrElse(F.invalid("Retained dependency execution has no admitted workspace"))
                  else Consequence.success(current.saved.payload.dependencyExecutions)
                _ <- if (Vector(stopped, completed, rejected, uncertain).count(identity) == 1 &&
                    saved.payload.dependencyExecutions == executions) Consequence.unit
                  else F.invalid("Retained result rewrites its prefix or contradicts its single terminal receipt")
                returned = uncertain && saved.payload.uncertainties.lastOption.exists { value =>
                  _retry_returned_error(initial.selected(index), value) &&
                    (value.returnedError.contains(true) || recovery.isEmpty)
                }
                next <- if (!stopped && !rejected && !returned) Consequence.success(Option.empty[Int])
                  else if (ordinal == Int.MaxValue) F.invalid("Retained check attempt ordinal is exhausted")
                  else Consequence.success(Some(ordinal + 1))
              } yield CheckProgress(saved, next)
            }
            latest <- (recovery, observation) match {
              case (None, None) => Consequence.success(observed)
              case (None, Some(saved)) if result.isEmpty =>
                _reconcile_review_failure_c(intent, saved, index, ordinal).map(value => CheckProgress(value, None))
              case (_, Some(_)) => F.invalid("Review follow-up failure observation conflicts with the original result or retry")
              case (Some(saved), None) => for {
                _ <- if (observed.nextAttempt.isEmpty && observed.saved.payload.receipts.size == index &&
                    (result.isEmpty || observed.saved.payload.uncertainties.lastOption.exists(f =>
                      f.checkIdentity == initial.selected(index).identity && f.attempt == ordinal)) &&
                    Option(saved).exists(value => _compatible_payload(initial, value.payload)) &&
                    saved.payload.newAttempts.size == observed.saved.payload.newAttempts.size + 1 &&
                    saved.payload.newAttempts.dropRight(1) == observed.saved.payload.newAttempts &&
                    saved.payload.newAttempts.lastOption.exists(f => f.checkIdentity == initial.selected(index).identity &&
                      f.attempt == ordinal && f.intentRevision == intent.record.revision.value.toString) &&
                    saved.payload.copy(newAttempts = observed.saved.payload.newAttempts) == observed.saved.payload)
                  Consequence.unit else F.invalid("Retained new-attempt authorization has no exact unresolved selected intent")
                _ <- _adjacent_record_c(observed.saved.record, saved.record,
                  "ordered-validation:" + _attempt_key("recovery", index, ordinal), observed.saved.record.currentProgression)
                _ <- if (ordinal < Int.MaxValue) Consequence.unit else F.invalid("Retained check attempt ordinal is exhausted")
              } yield CheckProgress(saved, Some(ordinal + 1))
            }
          } yield latest
        }
      }
    }
  } yield progress

  private def _reconcile_review_failure_c(intent: Saved, saved: Saved, index: Int, ordinal: Int): Consequence[Saved] =
    for {
      observation <- saved.payload.reviewFollowupFailure.map(Consequence.success)
        .getOrElse(F.invalid("Review follow-up failure observation is absent"))
      target = observation.input.target
      _ <- if (_valid_payload(saved.payload) && target.sessionId == intent.record.identity.value &&
          target.intentRevision == intent.record.revision.value.toString && target.attempt == ordinal &&
          intent.payload.selected.lift(index).exists(check => check.identity == target.checkIdentity && check.ordinal == target.checkOrdinal) &&
          intent.payload.reviewFollowupFailure.isEmpty &&
          saved.payload == intent.payload.copy(receipts = intent.payload.receipts :+ GoalPhaseReviewFollowupFailure.receipt(observation),
            reviewFollowupFailure = Some(observation))) Consequence.unit
        else F.invalid("Retained review follow-up failure crosses its exact intent and successful prefix")
      _ <- _adjacent_record_c(intent.record, saved.record,
        "ordered-validation:" + _attempt_key("failure-observation", index, ordinal), intent.record.currentProgression)
    } yield saved

  private def _attempt_key(role: String, index: Int, attempt: Int): String =
    "check-" + role + "-" + index + (if (attempt == 0) "" else "-retry-" + attempt)

  private def _adjacent_record_c(previous: InstanceRecord, saved: InstanceRecord, cause: String,
    progression: Option[ProgressionReference]): Consequence[Unit] = for {
    _ <- if (previous != null && saved != null && previous.revision.value < Long.MaxValue &&
        saved.identity == previous.identity && saved.definition == previous.definition &&
        saved.revision.value == previous.revision.value + 1 && saved.history.size == previous.history.size + 1 &&
        saved.history.dropRight(1) == previous.history && saved.suspension.isEmpty &&
        saved.currentProgression == progression && saved.causation == CausationReference(cause) &&
        saved.lifecycle == Lifecycle.Active && saved.correlation == previous.correlation &&
        saved.derivedCompositeOccurrence == previous.derivedCompositeOccurrence &&
        saved.committedPredecessor == previous.committedPredecessor) Consequence.unit
      else F.invalid("Retained validation record is not its canonical contiguous native successor")
    _ <- previous.validateC
    _ <- saved.validateC
  } yield ()

  /** The Store first admits actual history. This classification supplies no execution authority. */
  private def _discovery_unavailable(payload: Payload): Boolean = payload.receipts.lastOption.exists(receipt =>
    payload.qualification.exists(_.target.supplemental.exists(_.metadata.exists(_.buildCheckIdentity.contains(receipt.identity)))) &&
      receipt.sbt.exists(f => f.kind == WorkflowSbtValidation.Kind.TestCompile &&
        f.outcome == WorkflowSbtValidation.Outcome.Unverified && f.reason.contains("DiscoveryUnavailable")))

  private[admission] def continuable(saved: Saved): Boolean =
    saved != null && saved.record != null && _valid_payload(saved.payload) && saved.payload.outcome.isEmpty &&
      saved.record.validateC.isSuccess && saved.record.suspension.isEmpty &&
      saved.payload.sourceRevision.toLongOption.exists(v => v > 0 && v.toString == saved.payload.sourceRevision &&
        v < saved.record.revision.value && saved.record.history.exists(entry => entry.revision.value == v &&
          entry.currentProgression == saved.record.currentProgression && entry.suspension.isEmpty)) &&
      saved.record.currentProgression.exists(p => p == ProgressionReference("phase.Validation") ||
        p == ProgressionReference("phase.PhaseValidation")) &&
        (successful(saved.payload.receipts, saved.payload.selected) || _discovery_unavailable(saved.payload) ||
          saved.payload.reviewFollowupFailure.exists(o => saved.record.causation.value ==
            "ordered-validation:" + _attempt_key("failure-observation", saved.payload.receipts.size - 1, o.input.target.attempt))) && {
        val payload = saved.payload
        val index = payload.receipts.size
        val pending = payload.selected.lift(index).map(_.identity)
        val recovered = payload.newAttempts.lastOption.exists(f => pending.contains(f.checkIdentity) &&
          saved.record.causation.value == "ordered-validation:" + _attempt_key("recovery", index, f.attempt))
        val rejected = payload.admissionFailures.lastOption.exists(f => pending.contains(f.checkIdentity) &&
          saved.record.causation.value == "ordered-validation:" + _attempt_key("result", index, f.attempt))
        val returned = payload.uncertainties.lastOption.exists(f =>
          payload.selected.lift(index).exists(check => check.identity == f.checkIdentity && _retry_returned_error(check, f)) &&
          saved.record.causation.value == "ordered-validation:" + _attempt_key("result", index, f.attempt))
        val stopped = payload.selected.lift(index).exists { selected =>
          val attempt = _prior_attempts(payload, selected) - 1
          payload.stopped.exists(_.identity == selected.identity) &&
            saved.record.causation.value == "ordered-validation:" + _attempt_key("result", index, attempt)
        }
        val completed = payload.selected.lift(index - 1).exists { check =>
          val attempt = _prior_attempts(payload, check)
          saved.record.causation.value == "ordered-validation:" + _attempt_key("result", index - 1, attempt)
        }
        recovered || rejected || returned || stopped || completed || payload.reviewFollowupFailure.nonEmpty
      }

  // Before the marker, CAR lint still saved a result only after a typed
  // attempt returned. Its particular response class cannot be recovered.
  private def _retry_returned_error(check: Check, value: Uncertainty): Boolean =
    value.returnedError.getOrElse(check.carLint)

  private def _prior_attempts(payload: Payload, check: Check): Int = {
    val manual = payload.newAttempts.filter(_.checkIdentity == check.identity).map(_.attempt).toSet
    payload.stopped.count(_.identity == check.identity) + payload.admissionFailures.count(_.checkIdentity == check.identity) +
      payload.uncertainties.count(f => f.checkIdentity == check.identity && !manual(f.attempt) &&
        _retry_returned_error(check, f)) + manual.size
  }

  /** A complete successful prefix may anchor reconstruction before metadata
    * preparation; no unresolved attempt supplies such a frontier.
    */
  private[admission] def completedMetadataPreparationPrefix(saved: Saved): Boolean =
    continuable(saved) && saved.payload.outcome.isEmpty && saved.payload.metadata.isEmpty &&
      saved.payload.qualification.exists { qualification =>
        val target = qualification.target
        target.supplemental.exists(_.metadata.nonEmpty) &&
          saved.payload.selected == GoalPhaseQualification.orderedChecks(target).takeWhile(_.metadata.isEmpty)
      } && saved.payload.receipts.size == saved.payload.selected.size &&
      successful(saved.payload.receipts, saved.payload.selected) &&
      saved.payload.stopped.isEmpty && saved.payload.admissionFailures.isEmpty &&
      saved.payload.uncertainties.isEmpty && saved.payload.newAttempts.isEmpty

  /** The authenticated native chain ended at a typed result that never launched its check. */
  private[admission] def completedPrelaunchRejectionPrefix(saved: Saved): Boolean =
    continuable(saved) && {
      val payload = saved.payload
      val index = payload.receipts.size
      payload.uncertainties.isEmpty && payload.newAttempts.isEmpty &&
        successful(payload.receipts, payload.selected) && payload.receipts.forall(receipt =>
          receipt.termination == "exited" && receipt.exitCode.contains(0) &&
            (receipt.processObservation.nonEmpty || receipt.carLint.nonEmpty || receipt.managedSbt.nonEmpty)) &&
        payload.admissionFailures.lastOption.exists(failure =>
          payload.selected.lift(index).exists(_.identity == failure.checkIdentity) &&
            saved.record.causation.value == "ordered-validation:" + _attempt_key("result", index, failure.attempt))
    }

  private[admission] def completedDevelopmentReconstructionPrefix(saved: Saved): Boolean =
    completedMetadataPreparationPrefix(saved) || completedPrelaunchRejectionPrefix(saved) ||
      completedSuccessfulStepPrefix(saved)

  /** Only an authenticated result at the end of an ordinary successful prefix
    * can replace the validation source revision as a reconstruction frontier. */
  private[admission] def completedSuccessfulStepPrefix(saved: Saved): Boolean =
    continuable(saved) && saved.record.currentProgression.contains(ProgressionReference("phase.Validation")) && {
      val p = saved.payload
      val count = p.receipts.size
      count > 0 && count < p.selected.size && successful(p.receipts, p.selected) &&
        saved.record.causation.value == "ordered-validation:" + _attempt_key("result", count - 1, 0) &&
        p.qualification.isEmpty && p.metadata.isEmpty && p.stopped.isEmpty && p.admissionFailures.isEmpty &&
        p.uncertainties.isEmpty && p.newAttempts.isEmpty && p.sbtIntent.isEmpty &&
        p.admissionReuse.isEmpty && p.fixCheckResumption.isEmpty && p.reviewFollowupFailure.isEmpty
    }

  /** The Store has admitted the actual chain; only its missing mechanical outcome may settle. */
  private[admission] def completedFailurePending(saved: Saved): Boolean =
    saved != null && saved.record != null && _valid_payload(saved.payload) && saved.payload.outcome.isEmpty &&
      saved.record.validateC.isSuccess && saved.record.suspension.isEmpty &&
      saved.record.currentProgression.contains(ProgressionReference("phase.PhaseValidation")) &&
      saved.payload.sourceRevision.toLongOption.exists(v => v > 0 && v.toString == saved.payload.sourceRevision &&
        v < saved.record.revision.value && saved.record.history.exists(entry => entry.revision.value == v &&
          entry.currentProgression == saved.record.currentProgression && entry.suspension.isEmpty)) &&
      repairable(saved.payload) && {
        val payload = saved.payload
        val index = payload.receipts.size - 1
        index >= 0 && payload.selected.lift(index).exists { check =>
          val attempt = payload.stopped.count(_.identity == check.identity) +
            payload.admissionFailures.count(_.checkIdentity == check.identity) + payload.newAttempts.count(_.checkIdentity == check.identity)
          saved.record.causation.value == "ordered-validation:" + _attempt_key("result", index, attempt)
        }
      }

  private def _native_launch_failed(receipt: V.Receipt): Boolean = receipt != null &&
    receipt.termination == "launch-failed" && receipt.exitCode != null && receipt.exitCode.isEmpty &&
    receipt.native != null && receipt.native.exists(n => n != null && n.process != null &&
      n.process.termination == org.goldenport.cncf.processexecution.ProcessExecutionTermination.LaunchFailed &&
      n.attempt != null && n.attempt.process.state == WorkflowValidation.ProcessState.LaunchFailed &&
      n.attempt.verdict == WorkflowValidation.Verdict.NotExecuted)

  private def _not_executed(receipt: V.Receipt): Boolean = _native_launch_failed(receipt) || (receipt != null && receipt.termination == "not-started" &&
    receipt.exitCode != null && receipt.exitCode.isEmpty && receipt.stdout == "" && receipt.stderr == "" &&
    ((receipt.native != null && receipt.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.NotExecuted)) ||
      (receipt.carLint != null && receipt.carLint.exists(_ => V.storedProductOutputValid(receipt))) ||
      (receipt.sbt != null && receipt.sbt.exists(f => f != null && f.valid && f.outcome == WorkflowSbtValidation.Outcome.NotExecuted))))

  /** Reconcile ordinary records only; this never discovers metadata or executes a check. */
  private[admission] def reconcilePrefixC(frontier: InstanceRecord, initial: Payload,
    records: Vector[(Option[Saved], Option[Saved])], complete: Boolean): Consequence[Saved] = for {
    _ <- frontier.validateC
    _ <- if (_valid_payload(initial) && frontier.suspension.isEmpty &&
        frontier.currentProgression.exists(p => p == ProgressionReference("phase.Validation") ||
          p == ProgressionReference("phase.PhaseValidation")) && initial.sourceRevision == frontier.revision.value.toString &&
        initial.receipts.isEmpty && initial.stopped.isEmpty && initial.outcome.isEmpty && initial.metadata.isEmpty &&
        initial.admissionFailures.isEmpty && initial.uncertainties.isEmpty && initial.newAttempts.isEmpty &&
        initial.selected.forall(c => c.metadata.isEmpty && c.hostIdentity.isEmpty && c.operation.isEmpty) &&
        records != null && records.size == initial.selected.size) Consequence.unit
      else F.invalid("Retained ordinary prefix has no exact Validation input")
    reconciled <- records.zipWithIndex.foldLeft(Consequence.success((Saved(frontier, initial), false))) {
      case (prior, ((intent, result), index)) => prior.flatMap { case (current, stopped) =>
        if (intent.isEmpty && result.isEmpty) Consequence.success((current, true))
        else if (stopped || intent.isEmpty || current.payload.receipts.size != index ||
            !successful(current.payload.receipts, initial.selected))
          F.invalid("Retained ordinary prefix has a missing or noncontiguous intent/result pair")
        else for {
          prepared <- _prefix_record_c(current, intent.get, initial, current.payload.receipts)
          actual <- result match {
            case None => Consequence.success((prepared, true))
            case Some(saved) =>
              if (saved == null || saved.payload == null || saved.payload.receipts == null ||
                  saved.payload.receipts.size != index + 1 || saved.payload.receipts.dropRight(1) != current.payload.receipts)
                F.invalid("Retained ordinary result replaces its actual prior receipts")
              else _prefix_record_c(prepared, saved, initial, saved.payload.receipts).map(value =>
                (value, !successful(value.payload.receipts, initial.selected)))
          }
        } yield actual
      }
    }
    saved = reconciled._1
    _ <- if (!complete || (saved.payload.receipts.size == initial.selected.size &&
        successful(saved.payload.receipts, initial.selected))) Consequence.unit
      else F.invalid("Metadata selection requires the actual complete successful ordinary prefix")
  } yield saved

  private def _prefix_record_c(previous: Saved, saved: Saved, initial: Payload,
    receipts: Vector[V.Receipt]): Consequence[Saved] = for {
    _ <- if (Option(saved).exists(value => Option(value.record).nonEmpty && _compatible_payload(initial, value.payload)) &&
        saved.payload.outcome.isEmpty && saved.payload.receipts == receipts && _same_attempt_facts(saved.payload, previous.payload) &&
        (if (saved.payload.receipts == previous.payload.receipts) saved.payload.lintRepairs == previous.payload.lintRepairs
         else saved.payload.receipts.lastOption.exists(receipt => ScalaLintRepair.appendValid(
           previous.payload.lintRepairs, saved.payload.lintRepairs, receipt.identity))) &&
        java.util.Objects.equals(saved.record.identity, previous.record.identity) &&
        java.util.Objects.equals(saved.record.definition, previous.record.definition) &&
        saved.record.revision.value == previous.record.revision.value + 1 &&
        java.util.Objects.equals(saved.record.currentProgression, previous.record.currentProgression) && saved.record.suspension.isEmpty &&
        saved.record.history.size == previous.record.history.size + 1 &&
        java.util.Objects.equals(saved.record.history.dropRight(1), previous.record.history)) Consequence.unit
      else F.invalid("Retained ordinary prefix crosses its actual source, candidate or native record")
    _ <- saved.record.validateC
  } yield saved

  private def _compatible_payload(initial: Payload, payload: Payload): Boolean =
    _valid_payload(payload) && payload.sourceRevision == initial.sourceRevision && payload.step == initial.step &&
      payload.candidate == initial.candidate && payload.selected == initial.selected && payload.metadata == initial.metadata &&
      payload.qualification == initial.qualification && payload.admissionReuse == initial.admissionReuse &&
      payload.fixCheckResumption == initial.fixCheckResumption &&
      payload.dependency == initial.dependency && payload.dependencySource == initial.dependencySource &&
      payload.sourceConsumption == initial.sourceConsumption &&
      payload.admissionReuse == initial.admissionReuse && payload.fixCheckResumption == initial.fixCheckResumption

  private def _same_attempt_facts(left: Payload, right: Payload): Boolean =
    left.stopped == right.stopped && left.admissionFailures == right.admissionFailures &&
      left.uncertainties == right.uncertainties && left.newAttempts == right.newAttempts &&
      left.reviewFollowupFailure == right.reviewFollowupFailure && left.compilerEvidence == right.compilerEvidence &&
      left.managedCompilerEvidence == right.managedCompilerEvidence

  private def _attempt_facts_prefix(prefix: Payload, value: Payload): Boolean =
    value.compilerEvidence.take(prefix.compilerEvidence.size) == prefix.compilerEvidence &&
    value.managedCompilerEvidence.take(prefix.managedCompilerEvidence.size) == prefix.managedCompilerEvidence &&
    value.dependencyExecutions.take(prefix.dependencyExecutions.size) == prefix.dependencyExecutions &&
    value.lintRepairs.take(prefix.lintRepairs.size) == prefix.lintRepairs &&
    value.stopped.take(prefix.stopped.size) == prefix.stopped &&
      value.admissionFailures.take(prefix.admissionFailures.size) == prefix.admissionFailures &&
      value.uncertainties.take(prefix.uncertainties.size) == prefix.uncertainties &&
      value.newAttempts.take(prefix.newAttempts.size) == prefix.newAttempts &&
    value.reviewFollowupFailure == prefix.reviewFollowupFailure

  /** Only an actual typed interrupted prefix can settle without a fresh host process. */
  private def _returned_interruption(payload: Payload): Boolean =
    _returned_failure(payload) && payload.outcome.isEmpty && payload.receipts.lastOption.exists { last =>
      Set("cancelled", "timed-out", "termination-unconfirmed", "output-limit-exceeded")(last.termination) &&
        last.exitCode.isEmpty && (last.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.Incomplete) ||
          last.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.Incomplete) ||
          last.carLint.exists(_.report.isEmpty))
    }

  private def _returned_failure(payload: Payload): Boolean =
    _valid_payload(payload) && payload.receipts.nonEmpty &&
      payload.receipts.forall(r => r.sbt.nonEmpty || r.carLint.nonEmpty || r.native.nonEmpty) &&
      successful(payload.receipts.dropRight(1), payload.selected) && {
        val last = payload.receipts.last
        if (last.native.nonEmpty) Set(WorkflowValidation.Verdict.Failed, WorkflowValidation.Verdict.Incomplete,
          WorkflowValidation.Verdict.Unverified, WorkflowValidation.Verdict.Empty)(last.native.get.attempt.verdict)
        else last.carLint match {
          case Some(observation) => !observation.passed
          case None =>
            val facts = last.sbt.get
            (last.termination, last.exitCode, facts.outcome) match {
              case ("exited", Some(exit), WorkflowSbtValidation.Outcome.Failed) => exit != 0
              case ("indeterminate" | "cancelled" | "timed-out" | "termination-unconfirmed" | "output-limit-exceeded" | "launch-failed" | "artifact-limit-exceeded", None, WorkflowSbtValidation.Outcome.Incomplete) => true
              case ("exited", Some(0), WorkflowSbtValidation.Outcome.Unverified) =>
                facts.kind == WorkflowSbtValidation.Kind.TestOnly ||
                  (facts.kind == WorkflowSbtValidation.Kind.Test && facts.testScope.contains("admission")) ||
                  (WorkflowSbtValidation.testReportFailure(facts).nonEmpty &&
                    (last.managedSbt.exists(ref => ref.stdoutComplete && ref.stderrComplete) ||
                      last.processObservation.exists(process => !process.stdout.truncated && !process.stderr.truncated)))
              case _ => false
            }
        }
      }

  /** Classification of retained typed facts only; this grants no effect or retry authority. */
  private[admission] def repairable(payload: Payload): Boolean =
    _valid_payload(payload) && payload.receipts.nonEmpty &&
      payload.receipts.zip(payload.selected).forall { (receipt, check) =>
        if (check.native.nonEmpty) receipt.native.exists(_.request == check.native.get)
        else if (check.carLint) receipt.carLint.nonEmpty
        else receipt.sbt.exists(facts => facts != null && facts.valid && facts.kind == check.kind)
      } && successful(payload.receipts.dropRight(1), payload.selected) && {
        val last = payload.receipts.last
        last.termination == "exited" && last.exitCode.exists(_ != 0) &&
          (last.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.Failed) ||
            last.sbt.exists { facts =>
              facts.kind match {
                case WorkflowSbtValidation.Kind.Test | WorkflowSbtValidation.Kind.TestOnly =>
                  WorkflowSbtValidation.terminalTestProcessFailure(facts, last.exitCode)
                case _ => facts.outcome == WorkflowSbtValidation.Outcome.Failed
              }
            } ||
            last.carLint.exists(_.repairable))
      }

  /** TimedOut is the producer's confirmed termination variant. Other incomplete
    * observations grant neither corrective adoption nor same-candidate retry.
    */
  private[admission] def terminalOutcome(payload: Payload): Option[TerminalOutcome] =
    if (payload == null) None
    else if (repairable(payload)) Some(TerminalOutcome.Failed)
    else Option.when(_valid_payload(payload) && payload.receipts.nonEmpty &&
      successful(payload.receipts.dropRight(1), payload.selected) &&
      payload.receipts.zip(payload.selected).forall { (receipt, check) =>
        if (check.native.nonEmpty) receipt.native.exists(_.request == check.native.get)
        else receipt.sbt.exists(facts => facts != null && facts.valid && facts.kind == check.kind)
      } && payload.receipts.last.termination == "timed-out" && payload.receipts.last.exitCode.isEmpty &&
      (payload.receipts.last.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.Incomplete) ||
        payload.receipts.last.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.Incomplete)))(
        TerminalOutcome.TerminatedTimeout)

  private[admission] def failedOnlyFixCheck(payload: Payload): Boolean =
    terminalOutcome(payload).contains(TerminalOutcome.Failed) &&
      payload.selected.lift(payload.receipts.size - 1).exists(_.kind == WorkflowSbtValidation.Kind.FixCheck)

  private[admission] def outputLimited(payload: Payload): Boolean = _valid_payload(payload) &&
    payload.receipts.nonEmpty && successful(payload.receipts.dropRight(1), payload.selected) &&
    (payload.receipts.last.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.Incomplete) ||
      payload.receipts.last.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.Incomplete) ||
      payload.receipts.last.carLint.exists(_.report.isEmpty)) &&
    (payload.receipts.last.managedSbt.exists(_.termination == "output-limit-exceeded") ||
    payload.receipts.last.processObservation.orElse(payload.receipts.last.carLint.map(_.process)).orElse(payload.receipts.last.native.map(_.process)).exists(_.termination match {
      case org.goldenport.cncf.processexecution.ProcessExecutionTermination.OutputLimitExceeded(_) => true
      case _ => false
    }))

  /** One owner reconstructs new and retained outcomes; old failed records stay Decision. */
  private[admission] def observedStateC(controller: O.State, payload: Payload,
    receiptIdentity: String, changedPaths: Vector[String] = Vector.empty): Consequence[O.State] = {
    if (controller == null || !_valid_payload(payload) || !_text(receiptIdentity) ||
        !(controller.stage == O.Stage.Validation || controller.stage == O.Stage.PhaseValidation) ||
        payload.step != (if (controller.cursor == controller.plan.steps.size) "phase:" + controller.plan.phase
          else controller.plan.steps(controller.cursor).identity))
      F.invalid("native check outcome has no matching selected Validation frontier")
    else {
      val required = if (controller.cursor == controller.plan.steps.size) controller.phaseValidationChecks
        else controller.stepValidationChecks
      val declared = GoalPhaseQualification.requiredIdentities(payload)
      val full = declared == required
      val failurecoverage = full || (declared.nonEmpty && declared == required.take(declared.size) &&
        payload.selected.forall(c => c.metadata.isEmpty && c.hostIdentity.isEmpty && c.operation.isEmpty) && _returned_failure(payload))
      payload.outcome match {
      case Some("passed") if full && payload.receipts.size == payload.selected.size && successful(payload.receipts, payload.selected) =>
        if (controller.cursor < controller.plan.steps.size && controller.plan.steps(controller.cursor).actionPolicy.nonEmpty)
          GoalPhaseStepAssessment.assessC(controller, payload, receiptIdentity, changedPaths).flatMap { expected =>
            if (payload.assessment.contains(expected)) controller.acceptC(O.StepAssessed(expected))
            else F.invalid("formal Step assessment differs from the saved Plan and actual validation facts")
          }
        else if (payload.assessment.isEmpty) controller.acceptC(O.ChecksObserved(payload.candidate, required, receiptIdentity, true))
        else F.invalid("unselected assessment cannot replace the saved required-review contract")
      case Some("incomplete") if failurecoverage && outputLimited(payload) =>
        controller.acceptC(O.IncompleteChecksObserved(payload.candidate, required, receiptIdentity))
      case Some("failed") if failurecoverage && payload.receipts.nonEmpty && !successful(payload.receipts, payload.selected) =>
        controller.acceptC(O.ChecksObserved(payload.candidate, required, receiptIdentity, false))
      case Some(outcome) if failurecoverage && repairable(payload) &&
          (controller.cursor < controller.plan.steps.size || controller.releaseRepairActive) &&
          controller.effectiveRepairLimit > 0 && controller.generation < Long.MaxValue &&
          ((outcome == "repair-required" && (controller.repairs < controller.effectiveRepairLimit ||
            controller.hasReservedCheckValidation(payload.receipts.last.identity))) ||
            (outcome == "repair-limit-reached" && controller.repairs >= controller.effectiveRepairLimit &&
              !controller.hasReservedCheckValidation(payload.receipts.last.identity))) =>
        val failed = payload.selected(payload.receipts.size - 1)
        val exit = payload.receipts.last.exitCode.get
        val scope = if (controller.cursor == controller.plan.steps.size) "Release" else "Step"
        val ownership = failed.dependency.flatMap(_ => GoalPhaseDependencySourceRevision.binding(
          payload.dependency, payload.dependencySource)).map(b =>
          "approved linked dependency " + b.dependency.repository + " at " +
            b.paths.mkString(", ")).getOrElse("selected " + scope + " " + payload.step)
        val lintFindings = payload.receipts.last.carLint.toVector.flatMap(_.report.toVector.flatMap(_.blockers))
        val blockerIndices = payload.receipts.last.carLint.toVector.flatMap(_.report.toVector.flatMap(
          _.findings.zipWithIndex.collect { case (finding, index) if finding.level == "FAIL" => index }))
        val managedAttempt = payload.receipts.last.managedSbt.filter { saved =>
          val c = saved.intent.ownerContext
          c.sourceRevision.value.toString == payload.sourceRevision &&
            c.candidateHead.value == payload.candidate.head && c.candidateTree.value == payload.candidate.tree &&
            c.check == failed.identity &&
            c.step == Option.when(controller.cursor < controller.plan.steps.size)(payload.step)
        }
        val priorAttempt = payload.newAttempts.reverseIterator.find(_.checkIdentity == failed.identity)
        val directive = O.RepairDirective("Correct selected " + scope + " check " + failed.identity + " (" + failed.wireKind +
          ") after actual exit " + exit,
          if (lintFindings.nonEmpty) lintFindings.map(f =>
            (f.category + "/" + f.code + " at " + f.path + ":" + f.line).take(512)).distinct.take(24)
          else Vector(if (controller.repairControl.nonEmpty) "Native check " + failed.identity + " (" + failed.wireKind +
            ") failed with actual exit " + exit + " within " + ownership
          else "Correct semantic source within " + ownership + " using the retained actual diagnostics for " +
            failed.identity + "; runtime must inspect the fresh candidate and rerun selected checks before independent review."))
        // A failed check identity and raw output do not provide a complete typed
        // unresolved-finding catalog. Budget applies; convergence stays unknown.
        val findingEvidence = Some(O.ValidationFindingEvidence(receiptIdentity, controller.plan.revision,
            payload.sourceRevision, payload.candidate, declared, failed.identity, lintFindings.size,
            payload.compilerEvidence.zipWithIndex.collect { case (entry, index)
              if entry.check == failed.identity && entry.candidate == payload.candidate =>
                receiptIdentity + " compilerEvidence[" + index + "]"
            } ++ payload.managedCompilerEvidence.collect { case entry
              if entry.check == failed.identity && entry.candidate == payload.candidate =>
                "sbt-completion:" + entry.executionId + "#compilerEvidence"
            },
            managedAttempt.map(_.intent.ownerContext.attempt).orElse(priorAttempt.map(_.attempt)),
            managedAttempt.map(_.intent.executionId.value).orElse(priorAttempt.map(a => a.evidenceIdentity + "@" + a.evidenceRevision)),
            failed.dependency, payload.dependencyExecutions.filter(_.check == failed.identity).map(e =>
              O.FindingDependencyExecution(e.check, e.attempt, e.workspace, e.operation)),
            controller.plan.effectiveAcceptance.toVector.flatMap(_.conditions).filter(c => c.required &&
              (c.scope == "all" || (controller.cursor == controller.plan.steps.size && c.scope == "phase") ||
                (controller.cursor < controller.plan.steps.size && c.scope == "step"))).map(_.identity),
            Some(blockerIndices)))
        if (controller.hasReservedCheckValidation(failed.identity))
          controller.returnToReservedCheckRepairC(payload.candidate, required, failed.identity, directive, findingEvidence)
        else controller.acceptC(O.RepairableChecksObserved(payload.candidate, required, receiptIdentity, directive,
          comparableFindings = false, findingEvidence = findingEvidence))
      case _ => F.invalid("native check outcome is incomplete or contradicts its actual selected receipts")
      }
    }
  }

  private def _authenticated_checks(payload: Payload): Vector[Check] = {
    if (payload == null || payload.dependency == null || payload.dependencySource == null ||
        payload.dependency.exists(c => !GoalPhaseDependencyValidation.captureValid(c)) ||
        payload.dependencySource.exists(c => !GoalPhaseDependencySourceRevision.captureValid(c)) ||
        (payload.dependency.nonEmpty && payload.dependencySource.nonEmpty)) Vector.empty
    else GoalPhaseDependencySourceRevision.binding(payload.dependency, payload.dependencySource).toVector
      .flatMap(b => b.checks.map(_.copy(dependency = Some(b.identity))))
  }

  private def _valid_payload(payload: Payload): Boolean = payload != null && payload.receipts != null &&
    payload.sbtIntent != null && payload.sbtIntent.forall(intent => intent != null && intent.valid && payload.outcome.isEmpty) &&
    payload.selected != null && payload.managedCompilerEvidence != null && payload.managedCompilerEvidence.forall(_ != null) &&
    payload.managedCompilerEvidence.map(_.check).distinct.size == payload.managedCompilerEvidence.size &&
    payload.managedCompilerEvidence.forall { entry =>
      entry.candidate == payload.candidate && payload.selected.exists(check =>
        check.identity == entry.check && compilerEvidenceEligible(check) &&
        payload.receipts.find(_.identity == entry.check).flatMap(_.managedSbt).exists { reference =>
          val intent = reference.intent
          val context = intent.ownerContext
          intent.valid && intent.target.compilerEvidenceRequested && intent.executionId.value == entry.executionId &&
            intent.operation == E.validationOperation(check.kind) && intent.target.workspace.value == check.workspaceIdentity &&
            context.check == entry.check && context.candidateHead.value == entry.candidate.head &&
            context.candidateTree.value == entry.candidate.tree && context.attempt >= 0
        })
    } && payload.compilerEvidence != null && payload.selected != null && payload.compilerEvidence.forall(_ != null) &&
    payload.compilerEvidence.map(_.check).distinct.size == payload.compilerEvidence.size &&
    payload.compilerEvidence.forall { entry =>
      entry != null && entry.candidate == payload.candidate && payload.selected.exists(c => c.identity == entry.check &&
        compilerEvidenceEligible(c)) &&
        payload.receipts.find(_.identity == entry.check).exists(receipt => receipt.processObservation.exists(process =>
          SbtCompilerEvidence.decodeRetainedC(entry.sidecar, process).toOption.exists(e =>
            receipt.executionWorkspace.contains(e.workspaceId) &&
            e.operation == E.validationOperation(payload.selected.find(_.identity == entry.check).get.kind))))
    } && GoalPhaseQualification.payloadValid(payload) && GoalPhaseReleaseFocusedTests.receiptsMatch(payload) && GoalPhaseReviewFollowup.receiptsMatch(payload) && _text(payload.sourceRevision) &&
    _text(payload.step) && payload.candidate != null &&
    Vector(payload.candidate.head, payload.candidate.tree).forall(value => value != null && value.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) &&
    payload.selected != null && payload.selected.nonEmpty && payload.selected.forall(c => c != null && c.scopeValid) &&
    N.validateRuntimeC(payload.selected, payload.metadata, _authenticated_checks(payload)).isSuccess &&
    payload.stopped != null &&
    N.validateBuildReceiptsC(payload.selected, payload.metadata, payload.receipts).isSuccess &&
    payload.dependency != null && payload.dependency.forall(GoalPhaseDependencyValidation.captureValid) &&
    payload.dependencySource != null && payload.dependencySource.forall(GoalPhaseDependencySourceRevision.captureValid) &&
    payload.sourceConsumption != null && payload.sourceConsumption.forall(GoalPhaseDependencySourceRevision.consumptionValid) &&
    payload.dependencySource.forall(c => payload.sourceConsumption.contains(GoalPhaseDependencySourceRevision.consumptionOf(c))) &&
    payload.sourceConsumption.forall(route => payload.selected.filter(_.dependency.isEmpty).forall(check =>
      route.programs.exists(p => p.check == check.identity && p.kind == check.wireKind) &&
      (payload.receipts ++ payload.stopped).filter(_.identity == check.identity).forall(receipt =>
        receipt.processObservation.orElse(receipt.carLint.map(_.process)).orElse(receipt.native.map(_.process)).exists(process => route.programs.exists(p =>
          p.check == check.identity && p.kind == check.wireKind && p.program == process.safeProgramIdentity))))) &&
    payload.selected.forall(check => _source_program(check, payload).forall(program =>
      (payload.receipts ++ payload.stopped).filter(_.identity == check.identity).forall(receipt =>
        receipt.processObservation.orElse(receipt.native.map(_.process)).exists(_.safeProgramIdentity == program.program)))) &&
    !(payload.dependency.nonEmpty && payload.dependencySource.nonEmpty) &&
    payload.selected.forall(c => c.dependency != null && c.dependency.forall(identity =>
      GoalPhaseDependencySourceRevision.binding(payload.dependency, payload.dependencySource).exists(b =>
      b.identity == identity && b.checks.exists(_.copy(dependency = Some(identity)) == c)))) &&
    GoalPhaseDependencySourceRevision.binding(payload.dependency, payload.dependencySource).forall(b =>
      payload.selected.filter(_.dependency.nonEmpty) == b.checks.map(_.copy(dependency = Some(b.identity)))) &&
    payload.dependencyExecutions != null && payload.dependencyExecutions.forall(e =>
      GoalPhaseDependencyValidation.executionValid(e) && GoalPhaseDependencySourceRevision.binding(
        payload.dependency, payload.dependencySource).exists(b =>
        payload.selected.exists(c => c.dependency.nonEmpty && c.identity == e.check && c.kind.wire == e.operation &&
          _workspace_c(c, payload).toOption.contains(Some(e.workspace))))) &&
    payload.dependencyExecutions.map(e => e.check -> e.attempt).distinct.size == payload.dependencyExecutions.size &&
    payload.dependencyExecutions.size == (payload.receipts ++ payload.stopped).count(r =>
      payload.selected.exists(c => c.dependency.nonEmpty && c.identity == r.identity)) &&
    payload.receipts != null && payload.receipts.size <= payload.selected.size && payload.outcome != null &&
    payload.assessment != null && (payload.assessment.isEmpty || payload.outcome.contains("passed")) &&
    payload.outcome.forall(Set("passed", "failed", "incomplete", "repair-required", "repair-limit-reached")) &&
    payload.receipts.zip(payload.selected).forall { (receipt, check) =>
      receipt != null && receipt.identity == check.identity && receipt.exitCode != null && receipt.sbt != null &&
        V.storedProductOutputValid(receipt) &&
        receipt.termination != "not-started" &&
        (if (check.native.nonEmpty) V.receiptMatches(receipt, check.repositoryCheck)
        else if (check.carLint) receipt.carLint.nonEmpty
        else receipt.carLint.isEmpty && check.scopeValid && _scope_receipt_valid(receipt, check) && receipt.sbt.forall(facts => facts != null && facts.valid && facts.kind == check.kind &&
          facts.effectiveTestScope == check.effectiveTestScope &&
          facts.outcome != WorkflowSbtValidation.Outcome.NotExecuted) &&
        (receipt.sbt.nonEmpty || (check.kind == WorkflowSbtValidation.Kind.Test && check.effectiveTestScope == org.goldenport.cncf.processexecution.SbtTestScope.Full)))
    } && payload.stopped != null && {
      val indices = payload.stopped.map(receipt =>
        if (receipt == null) -1 else payload.selected.indexWhere(_.identity == receipt.identity))
      indices.forall(index => index >= 0 && index <= payload.receipts.size &&
        (index < payload.receipts.size || (payload.outcome.isEmpty && successful(payload.receipts, payload.selected)))) &&
        indices.sliding(2).forall(pair => pair.size < 2 || pair.head <= pair.last) &&
        payload.stopped.zip(indices).forall { (receipt, index) => _not_executed(receipt) &&
          (if (payload.selected(index).native.nonEmpty) V.receiptMatches(receipt, payload.selected(index).repositoryCheck)
           else if (payload.selected(index).carLint) receipt.carLint.nonEmpty
           else _scope_receipt_valid(receipt, payload.selected(index)) && receipt.sbt.exists(f => f.kind == payload.selected(index).kind &&
             f.effectiveTestScope == payload.selected(index).effectiveTestScope)) }
    } && payload.admissionFailures != null && payload.uncertainties != null && payload.newAttempts != null && {
      def ordered(keys: Vector[(String, Int)]): Boolean = {
        val indices = keys.map((identity, attempt) => (payload.selected.indexWhere(_.identity == identity), attempt))
        keys.distinct.size == keys.size && indices.forall((index, attempt) => index >= 0 &&
          index <= payload.receipts.size && attempt >= 0 && attempt < Int.MaxValue) &&
          indices.sliding(2).forall(pair => pair.size < 2 || pair.head._1 < pair.last._1 ||
            (pair.head._1 == pair.last._1 && pair.head._2 < pair.last._2)) &&
          indices.forall((index, _) => index < payload.receipts.size ||
            (payload.outcome.isEmpty && successful(payload.receipts, payload.selected)))
      }
      val admission = payload.admissionFailures.map(f => if (f == null) ("", -1) else (f.checkIdentity, f.attempt))
      val uncertain = payload.uncertainties.map(f => if (f == null) ("", -1) else (f.checkIdentity, f.attempt))
      val recovery = payload.newAttempts.map(f => if (f == null) ("", -1) else (f.checkIdentity, f.attempt))
      ordered(admission) && ordered(uncertain) && ordered(recovery) && admission.intersect(uncertain).isEmpty &&
        admission.intersect(recovery).isEmpty &&
        payload.admissionFailures.forall(f => f != null && _stored_text(f.diagnostic) && f.diagnostic.trim.nonEmpty) &&
        payload.uncertainties.forall(f => f != null && _stored_text(f.diagnostic) && f.diagnostic.trim.nonEmpty &&
          f.returnedError != null && f.returnedError.forall(value =>
            payload.selected.exists(c => c.identity == f.checkIdentity && (c.carLint || value && c.dependency.isEmpty)))) &&
        payload.newAttempts.forall(f => f != null && f.intentRevision != null &&
          f.intentRevision.toLongOption.exists(v => v > 0 && v.toString == f.intentRevision) &&
          Vector(f.evidenceIdentity, f.evidenceRevision, f.participant).forall(_text) &&
          _stored_text(f.rationale) && f.rationale.trim.nonEmpty)
    } && _fix_check_resumption_valid(payload) && _admission_reuse_valid(payload) &&
      GoalPhaseReviewFollowupFailure.retainedIn(payload)

  private def _fix_check_resumption_valid(payload: Payload): Boolean =
    Option(payload.fixCheckResumption).exists(_.forall { fact =>
      fact != null && _text(fact.omitted) &&
        !payload.selected.exists(c => c.kind == WorkflowSbtValidation.Kind.FixCheck || c.identity == fact.omitted) &&
        (for {
          original <- _positive_revision(fact.validationSourceRevision)
          failed <- _positive_revision(fact.failedRevision).filter(_ > original)
          resumed <- _positive_revision(payload.sourceRevision).filter(_ > failed)
        } yield resumed).nonEmpty
    })

  private def _admission_reuse_valid(payload: Payload): Boolean =
    Option(payload.admissionReuse).exists(_.forall { reuse =>
      (for {
        value <- Option(reuse)
        original <- _positive_revision(value.originalRevision)
        reassessment <- _positive_revision(value.reassessmentRevision).filter(_ - 1 > original)
        _ <- _positive_revision(payload.fixCheckResumption.fold(payload.sourceRevision)(_.validationSourceRevision))
          .filter(_ - 1 == reassessment)
        proof <- Option(value.proof)
        continuation <- Option(proof.continuation)
        anchor <- Option(continuation.lineage).flatMap(_.lastOption).flatMap(Option(_))
        if payload.candidate == proof.snapshot &&
          GoalPhaseAdmissionResumeCandidate.valid(proof, O.Snapshot(anchor.identity, anchor.tree), value.originalCandidate)
        if payload.selected.forall(c => c.metadata.isEmpty && c.operation.isEmpty && c.hostIdentity.isEmpty && c.dependency.isEmpty && !c.carLint)
        if payload.dependency.isEmpty && payload.dependencySource.isEmpty && payload.sourceConsumption.isEmpty && payload.qualification.isEmpty
        if payload.selected.count(_.effectiveTestScope == SbtTestScope.Admission) == 1
        index = payload.selected.indexWhere(_.effectiveTestScope == SbtTestScope.Admission)
        admission <- payload.receipts.lift(index)
        if admission.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.Succeeded) &&
          payload.selected.take(index).exists(_.kind == WorkflowSbtValidation.Kind.Compile) &&
          payload.receipts.take(index + 1).forall(r => r.processObservation.nonEmpty || r.managedSbt.nonEmpty) &&
          successful(payload.receipts.take(index + 1), payload.selected)
      } yield ()).nonEmpty
    })

  private def _text(value: String): Boolean = value != null && value.trim.nonEmpty &&
    !value.exists(c => c == '\u0000' || c == '\r' || c == '\n')
  private def _stored_text(value: String): Boolean = value != null && !value.contains('\u0000') &&
    java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value)
  private def _scope_receipt_valid(receipt: V.Receipt, check: Check): Boolean =
    V.productScopeMatches(receipt, check.effectiveTestScope, allowHistoricalInvalidAdmission = true) &&
      check.testOnlySuites.forall(suites => receipt.sbt.exists(suites.matches))

  private[admission] def successful(receipts: Vector[V.Receipt], selected: Vector[Check]): Boolean =
    receipts != null && selected != null && receipts.size <= selected.size && receipts.zip(selected).zipWithIndex.forall {
      case ((receipt, check), index) =>
        check != null && receipt != null && receipt.identity == check.identity && receipt.carLint != null &&
          (if (check.native.nonEmpty) V.productSuccessful(receipt, check.repositoryCheck)
           else if (check.carLint) receipt.carLint.exists(_.passed) && V.storedProductOutputValid(receipt)
           else check.scopeValid && receipt.common != null && receipt.common.forall { attempt =>
             receipt.sbt.zip(receipt.processObservation).exists { (facts, process) =>
               WorkflowSbtValidation.commonObservationMatches(attempt, check.identity, facts, process, receipt.executionWorkspace, receipt.observedTarget) &&
                 Set(WorkflowValidation.Verdict.Passed, WorkflowValidation.Verdict.Empty)(attempt.verdict)
             }
           } && _scope_receipt_valid(receipt, check) &&
             (V.productSuccessful(receipt, check.kind) ||
               (V.emptyAdmission(receipt) && receipts.take(index).zip(selected).exists { (prior, compile) =>
                 compile.kind == WorkflowSbtValidation.Kind.Compile && compile.dependency == check.dependency &&
                   V.productSuccessful(prior, WorkflowSbtValidation.Kind.Compile)
               })))
    }
  private def covers(owner: String, path: String): Boolean = path == owner || path.startsWith(owner + "/")
  private def id(value: String): Boolean = value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
}
