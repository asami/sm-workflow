package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Decoder, Encoder}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.cncf.processexecution.GitObjectId
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.cncf.workspace.WorkspaceId
import org.simplemodeling.textus.smworkflow.{value as V}
import GoalPhaseNativeValidation.Check
import RepositorySyncNativeMergeValidation.Receipt
import GoalPhaseRuntimeRepairControl as R

/** One bounded business request over the existing execution and repair policy.
  * It is neither a Phase Plan nor a second mechanical command runner.
  * @since   Oct. 26, 2026
  *  version Oct. 27, 2026
  *  version Nov. 29, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object StandaloneFixExecution {
  val compatibilityReviewKind = "compatibility-review"

  final case class Input(repositoryIdentity: String, requestIdentity: String, objective: String,
    ownedPaths: Vector[String], checks: Vector[String], conditions: Vector[String],
    sourceReferences: Vector[ContextReference], reviewRequired: Boolean,
    kind: String = "code", scalaLint: String = "required", repairLimit: Int = R.ceiling, task: Option[Task] = None,
    reviewOrigin: Option[StandaloneReviewFix.Origin] = None, delegation: Option[DelegateTask.Contract] = None,
    submissionConditions: Option[Vector[String]] = None, workClassification: Option[GoalPhaseWorkClassification.Assignment] = None,
    commitSelection: Option[CommitExisting.Selection] = None,
    requirementAdoption: Option[RequirementAdoption.Adoption] = None,
    composition: Option[TaskComposition.Composition] = None,
    compatibilityReview: Option[CompatibilityReview] = None)
  final case class CompatibilityCheck(identity: String, workspace: String, program: Option[String],
    testClasses: Vector[String]) derives Codec.AsObject
  final case class CompatibilityReview(head: String, tree: String, checks: Vector[CompatibilityCheck]) derives Codec.AsObject {
    def matchesCandidate(head: String, tree: String): Boolean = this.head == head && this.tree == tree

    def matchesChecks(selected: Vector[Check]): Boolean =
      checks.size == selected.size && checks.zip(selected).forall { (expected, actual) =>
        expected.identity == actual.identity && expected.workspace == actual.workspaceIdentity &&
          expected.testClasses == actual.testOnlySuites.fold(Vector.empty[String])(_.classes)
      }
  }
  final case class Task(sourceKind: String, dependencies: Vector[String])
  final case class CommitExecution(outcome: String, selectedPaths: Vector[String], termination: String,
    exitCode: Option[Int], stdout: String, stderr: String)
  final case class Commit(identity: String, parent: String, tree: String)
  /** Produced only by matching-commit collection, after the native owner has
    * observed the actual commit. It binds the unchanged candidate and original
    * execution, including failed or missing/UNKNOWN execution evidence. This is
    * attributable result data, not independent authentication of foreign storage.
    */
  final case class CommitReconciliation(sourceStage: String, candidateHead: String,
    candidateTree: String, candidatePaths: Vector[String], commit: Commit,
    execution: Option[CommitExecution])
  final case class Candidate(head: String, tree: String, paths: Vector[String], diff: String)
  final case class Condition(identity: String, satisfied: Boolean, detail: String)
  final case class Result(outcome: String, summary: String, findings: Vector[String],
    conditions: Vector[Condition], unresolvedQuestions: Vector[String],
    diagnosticRepair: Option[IncrementalSbtDiagnosisRepair.Manifest] = None,
    fixAssessment: Option[GoalPhaseFixAssessment.Report] = None,
    reviewDispositions: Option[Vector[StandaloneReviewFix.Disposition]] = None)
  final case class State(input: Input, participant: String, stage: String, generation: Long,
    selected: Vector[Check], candidate: Option[Candidate], receipts: Vector[Receipt],
    automaticCount: Int, ordinaryCount: Int, repairControl: R.Context,
    pendingCheck: Option[String] = None, findings: Vector[String] = Vector.empty,
    unresolvedQuestions: Vector[String] = Vector.empty,
    conditionReport: Vector[Condition] = Vector.empty,
    evidenceReferences: Vector[ContextReference] = Vector.empty,
    semanticReference: Option[ContextReference] = None,
    reviewReference: Option[ContextReference] = None,
    priorReview: Option[Result] = None,
    priorReviewCandidate: Option[Candidate] = None,
    message: String = "Selected validation has not executed", commit: Option[Commit] = None, commitExecution: Option[CommitExecution] = None, projectionWarning: Option[String] = None,
    reviewDispositions: Option[Vector[StandaloneReviewFix.Disposition]] = None,
    delivery: Option[DelegateTask.Delivery] = None,
    commitReconciliation: Option[CommitReconciliation] = None,
    recoveredValidation: Option[StandaloneFixValidationRecovery.Direction] = None,
    fixCheckSuppressedChecks: Option[Vector[String]] = None,
    validationExecutionError: Option[RepositorySyncNativeProgressStore.ValidationExecutionError] = None,
    repairWindowStart: Option[Int] = None,
    acceptanceRevisions: Option[Vector[DelegateTaskAcceptanceRevision.Amendment]] = None,
    finishedUnits: Option[Vector[TaskComposition.Finished]] = None) {
    def effectiveScalaLint: String = if (fixCheckSuppressedChecks.nonEmpty) "off" else input.scalaLint
    def effectiveRepairLimit: Int = repairWindowStart.fold(repairControl.effectiveLimit)(repairControl.limitFrom(_).getOrElse(0))
  }
  /** Full original work/context stays in its native issued record. Only the
    * completion and clarification needed by the successor reviewer accompany
    * this detail body; control responses still carry a retained-work reference.
    */
  final case class ReviewReevaluation(originalWork: V.WorkflowRetainedWorkReference,
    originalResult: Result, clarification: DelegateTaskReviewContinuation.Direction)
  final case class DeliveryReevaluation(admissions: Vector[DelegateTaskDeliveryContinuation.Admission], originalResult: Result)
  /** Applicability is separate from individual finding links. These fields are
    * derived from the admitted owner checkpoint and grant no effect authority. */
  final case class FindingReceipt(position: Int, check: String, source: ContextReference,
    attempt: Option[Int], termination: String, candidate: Option[WorkflowDevelopmentController.Candidate])
  final case class FindingApplicability(source: ContextReference, selected: Vector[Check],
    candidate: Option[WorkflowDevelopmentController.Candidate], receipts: Vector[FindingReceipt],
    taskDependencies: Vector[String], conditions: Vector[String], dueConditions: Vector[String],
    amendments: Vector[DelegateTaskAcceptanceRevision.Amendment])
  final case class Work(session: String, sourceRevision: String, kind: String, state: State,
    operatingProfile: Option[GoalPhaseOperatingProfiles.Capture] = None,
    reviewReevaluation: Option[ReviewReevaluation] = None,
    deliveryReevaluation: Option[DeliveryReevaluation] = None,
    dispatchRoot: Option[String] = None, validationProof: Option[ReviewCheckEvidence.Reference] = None) {
    /** Read-only projection of the native work record; source records continue
      * to own admission, history and delivery decisions. */
    def findingApplicability: FindingApplicability = {
      val current = ContextReference(session, sourceRevision)
      val candidate = state.candidate.map(x => WorkflowDevelopmentController.Candidate(x.head, x.tree))
      val receipts = state.receipts.zipWithIndex.map { case (receipt, position) =>
        val context = receipt.managedSbt.map(_.intent.ownerContext)
        val capture = receipt.externalCapture.map(_.association)
        FindingReceipt(position, receipt.identity,
          context.map(c => ContextReference(c.session.value, c.sourceRevision.value.toString))
            .orElse(capture.map(c => ContextReference(c.session, c.intentRevision.toString))).getOrElse(current),
          context.map(_.attempt), receipt.externalCapture.map(_.termination).getOrElse(receipt.termination),
          context.map(c => WorkflowDevelopmentController.Candidate(c.candidateHead.value, c.candidateTree.value))
            .orElse(capture.map(c => WorkflowDevelopmentController.Candidate(c.baseHead, c.candidateTree))).orElse(candidate))
      }
      FindingApplicability(current, state.selected, candidate, receipts,
        state.input.task.toVector.flatMap(_.dependencies), state.input.conditions,
        TaskComposition.due(state).orElse(state.input.submissionConditions).getOrElse(state.input.conditions),
        state.acceptanceRevisions.getOrElse(Vector.empty))
    }

    def findingApplicabilityC: Consequence[FindingApplicability] = {
      val value = findingApplicability
      val selected = value.selected.map(_.identity)
      val receiptBindings = value.receipts.forall(r => selected.lift(r.position).contains(r.check) &&
        r.source.identity == session &&
        r.source.revision.toLongOption.exists(_ <= sourceRevision.toLongOption.getOrElse(-1L)))
      val revisions = value.amendments
      val conditionsBound = revisions.isEmpty || (revisions.last.revised == value.conditions &&
        revisions.forall(a => a.session == session && a.participant == state.participant) &&
        revisions.sliding(2).forall(pair => pair.size < 2 || pair.head.revised == pair.last.previous))
      if (receiptBindings && conditionsBound && value.dueConditions.forall(value.conditions.contains)) Consequence.success(value)
      else invalid("finding applicability crosses the admitted candidate, receipt, check or condition history")
    }
    def findingInventory: WorkflowDevelopmentController.FindingInventory = {
      val c = WorkflowDevelopmentController
      val original = state.input.reviewOrigin.toVector.flatMap { origin =>
        origin.findings.map { finding =>
          val source = origin.originalReview
          c.FindingEvidence(Some(c.FindingKey("ReviewFix", source.identity + "@" + source.revision, finding.identity)),
            c.OccurrenceKey(source.identity, source.revision, finding.identity, None, None),
            None, None, None,
            (Vector(source.identity + "@" + source.revision) ++ finding.sourceReferences.map(r => r.identity + "@" + r.revision)),
            Vector.empty, Vector.empty)
        }
      }
      val failed = state.receipts.zip(findingApplicability.receipts).collect {
        case (receipt, binding) if binding.termination == "exited" &&
            receipt.exitCode.orElse(receipt.externalCapture.flatMap(_.exitCode)).exists(_ != 0) =>
          c.FindingEvidence(None, c.OccurrenceKey(binding.source.identity, binding.source.revision,
            "receipt-position:" + binding.position, Some(receipt.identity), binding.attempt.map(_.toString)),
            binding.candidate, None, None, Vector(binding.source.identity + "@" + binding.source.revision),
            Vector.empty, Vector.empty)
      }
      val prior = (for (report <- state.priorReview; reference <- state.reviewReference) yield (report, reference)).toVector.flatMap { case (report, reference) =>
        report.findings.zipWithIndex.map { case (_, index) =>
          c.FindingEvidence(None, c.OccurrenceKey(reference.identity, reference.revision,
            "review-position:" + index, None, None),
            state.priorReviewCandidate.map(v => c.Candidate(v.head, v.tree)), None, None,
            Vector(reference.identity + "@" + reference.revision), Vector.empty, Vector.empty)
        }
      }
      c.findingInventory(original ++ failed ++ prior)
    }

    def referenceValidation: Work = {
      if (!Set("Review", "DeliveryAcceptance")(kind) || !state.input.delegation.exists(_.role == "destination") ||
          state.receipts.isEmpty) this
      else ReviewCheckEvidence.delegateOwner(session, sourceRevision, state).fold(this)(owner =>
        copy(state = state.copy(receipts = Vector.empty), validationProof = Some(ReviewCheckEvidence.reference(owner, state.receipts))))
    }

    def matchesCheckpoint(actual: State): Boolean = validationProof match {
      case None => actual.asJson == state.asJson
      case Some(_) => copy(state = actual, validationProof = None).referenceValidation == this
    }
  }

  private given Encoder[ContextReference] = deriveEncoder
  private given Decoder[ContextReference] = deriveDecoder
  given Encoder[Task] = deriveEncoder
  given Decoder[Task] = deriveDecoder
  given Encoder[CommitExecution] = deriveEncoder
  given Decoder[CommitExecution] = deriveDecoder
  given Encoder[Commit] = deriveEncoder
  given Decoder[Commit] = deriveDecoder
  given Encoder[CommitReconciliation] = deriveEncoder
  given Decoder[CommitReconciliation] = deriveDecoder
  given Encoder[DeliveryReevaluation] = deriveEncoder
  given Decoder[DeliveryReevaluation] = deriveDecoder
  given Encoder[Input] = deriveEncoder[Input].mapJson(_.mapObject(_.filter {
    case ("task" | "reviewOrigin" | "delegation" | "submissionConditions" | "workClassification" | "commitSelection" |
      "requirementAdoption" | "composition" | "compatibilityReview", value) => !value.isNull
    case _ => true
  }))
  given Decoder[Input] = deriveDecoder
  given Encoder[Candidate] = deriveEncoder
  given Decoder[Candidate] = deriveDecoder
  given Encoder[Condition] = deriveEncoder
  given Decoder[Condition] = deriveDecoder
  given Encoder[Result] = deriveEncoder[Result].mapJson(_.mapObject(_.filter {
    case ("diagnosticRepair" | "fixAssessment" | "reviewDispositions", value) => !value.isNull
    case _ => true
  }))
  given Decoder[Result] = deriveDecoder
  // Encode fields individually to avoid Scala 3 inline-depth limits for this wide state.
  given Encoder[State] = Encoder.instance { value =>
    val fields = Vector(
      "input" -> value.input.asJson,
      "participant" -> value.participant.asJson,
      "stage" -> value.stage.asJson,
      "generation" -> value.generation.asJson,
      "selected" -> value.selected.asJson,
      "candidate" -> value.candidate.asJson,
      "receipts" -> value.receipts.asJson,
      "automaticCount" -> value.automaticCount.asJson,
      "ordinaryCount" -> value.ordinaryCount.asJson,
      "repairControl" -> value.repairControl.asJson,
      "pendingCheck" -> value.pendingCheck.asJson,
      "findings" -> value.findings.asJson,
      "unresolvedQuestions" -> value.unresolvedQuestions.asJson,
      "conditionReport" -> value.conditionReport.asJson,
      "evidenceReferences" -> value.evidenceReferences.asJson,
      "semanticReference" -> value.semanticReference.asJson,
      "reviewReference" -> value.reviewReference.asJson,
      "priorReview" -> value.priorReview.asJson,
      "priorReviewCandidate" -> value.priorReviewCandidate.asJson,
      "message" -> value.message.asJson,
      "commit" -> value.commit.asJson,
      "commitExecution" -> value.commitExecution.asJson,
      "projectionWarning" -> value.projectionWarning.asJson,
      "reviewDispositions" -> value.reviewDispositions.asJson,
      "delivery" -> value.delivery.asJson,
      "commitReconciliation" -> value.commitReconciliation.asJson,
      "recoveredValidation" -> value.recoveredValidation.asJson,
      "fixCheckSuppressedChecks" -> value.fixCheckSuppressedChecks.asJson,
      "validationExecutionError" -> value.validationExecutionError.asJson,
      "repairWindowStart" -> value.repairWindowStart.asJson,
      "acceptanceRevisions" -> value.acceptanceRevisions.asJson,
      "finishedUnits" -> value.finishedUnits.asJson
    )
    io.circe.Json.obj(fields.filterNot { case (name, json) =>
      json.isNull && Set("commit", "commitExecution", "projectionWarning", "reviewDispositions", "delivery", "commitReconciliation", "recoveredValidation", "fixCheckSuppressedChecks", "validationExecutionError", "repairWindowStart", "acceptanceRevisions", "finishedUnits").contains(name)
    }*)
  }
  given Decoder[State] = Decoder.instance { cursor =>
    for {
      input <- cursor.get[Input]("input")
      participant <- cursor.get[String]("participant")
      stage <- cursor.get[String]("stage")
      generation <- cursor.get[Long]("generation")
      selected <- cursor.get[Vector[Check]]("selected")
      candidate <- cursor.get[Option[Candidate]]("candidate")
      receipts <- cursor.get[Vector[Receipt]]("receipts")
      automaticCount <- cursor.get[Int]("automaticCount")
      ordinaryCount <- cursor.get[Int]("ordinaryCount")
      repairControl <- cursor.get[R.Context]("repairControl")
      pendingCheck <- cursor.get[Option[String]]("pendingCheck")
      findings <- cursor.get[Vector[String]]("findings")
      unresolvedQuestions <- cursor.get[Vector[String]]("unresolvedQuestions")
      conditionReport <- cursor.get[Vector[Condition]]("conditionReport")
      evidenceReferences <- cursor.get[Vector[ContextReference]]("evidenceReferences")
      semanticReference <- cursor.get[Option[ContextReference]]("semanticReference")
      reviewReference <- cursor.get[Option[ContextReference]]("reviewReference")
      priorReview <- cursor.get[Option[Result]]("priorReview")
      priorReviewCandidate <- cursor.get[Option[Candidate]]("priorReviewCandidate")
      message <- cursor.get[String]("message")
      commit <- cursor.get[Option[Commit]]("commit")
      commitExecution <- cursor.get[Option[CommitExecution]]("commitExecution")
      projectionWarning <- cursor.get[Option[String]]("projectionWarning")
      reviewDispositions <- cursor.get[Option[Vector[StandaloneReviewFix.Disposition]]]("reviewDispositions")
      delivery <- cursor.get[Option[DelegateTask.Delivery]]("delivery")
      commitReconciliation <- cursor.get[Option[CommitReconciliation]]("commitReconciliation")
      recoveredValidation <- cursor.get[Option[StandaloneFixValidationRecovery.Direction]]("recoveredValidation")
      fixCheckSuppressedChecks <- cursor.get[Option[Vector[String]]]("fixCheckSuppressedChecks")
      validationExecutionError <- cursor.get[Option[RepositorySyncNativeProgressStore.ValidationExecutionError]]("validationExecutionError")
      repairWindowStart <- cursor.get[Option[Int]]("repairWindowStart")
      acceptanceRevisions <- cursor.get[Option[Vector[DelegateTaskAcceptanceRevision.Amendment]]]("acceptanceRevisions")
      finishedUnits <- cursor.get[Option[Vector[TaskComposition.Finished]]]("finishedUnits")
      _ <- Either.cond(repairWindowStart.forall(start => input.delegation.exists(_.role == "destination") &&
        start >= repairControl.effectiveLimit && repairControl.limitFrom(start).exists(automaticCount <= _) &&
        automaticCount >= start), (), io.circe.DecodingFailure("Invalid DelegateTask repair window", cursor.history))
      state = State(
      input = input,
      participant = participant,
      stage = stage,
      generation = generation,
      selected = selected,
      candidate = candidate,
      receipts = receipts,
      automaticCount = automaticCount,
      ordinaryCount = ordinaryCount,
      repairControl = repairControl,
      pendingCheck = pendingCheck,
      findings = findings,
      unresolvedQuestions = unresolvedQuestions,
      conditionReport = conditionReport,
      evidenceReferences = evidenceReferences,
      semanticReference = semanticReference,
      reviewReference = reviewReference,
      priorReview = priorReview,
      priorReviewCandidate = priorReviewCandidate,
      message = message,
      commit = commit,
      commitExecution = commitExecution,
      projectionWarning = projectionWarning,
      reviewDispositions = reviewDispositions,
      delivery = delivery,
      commitReconciliation = commitReconciliation,
      recoveredValidation = recoveredValidation,
      fixCheckSuppressedChecks = fixCheckSuppressedChecks,
      validationExecutionError = validationExecutionError,
      repairWindowStart = repairWindowStart,
      acceptanceRevisions = acceptanceRevisions,
      finishedUnits = finishedUnits
      )
      _ <- Either.cond(TaskComposition.valid(state), (), io.circe.DecodingFailure("Invalid finished work units", cursor.history))
    } yield state
  }
  private given Encoder[V.WorkflowRetainedWorkReference] = deriveEncoder
  private given Decoder[V.WorkflowRetainedWorkReference] = deriveDecoder
  given Encoder[ReviewReevaluation] = deriveEncoder
  given Decoder[ReviewReevaluation] = deriveDecoder
  given Encoder[Work] = deriveEncoder[Work].mapJson(_.mapObject(_.filter {
    case ("operatingProfile" | "reviewReevaluation" | "deliveryReevaluation" | "dispatchRoot" | "validationProof", value) => !value.isNull
    case _ => true
  }))
  private val _work_decoder: Decoder[Work] = deriveDecoder
  given Decoder[Work] = Decoder.instance { cursor =>
    if (cursor.downField("operatingProfile").focus.exists(_.isNull))
      Left(io.circe.DecodingFailure("operatingProfile must be absent or a valid retained capture", cursor.history))
    else _work_decoder(cursor).flatMap(value =>
      if (value.operatingProfile != null && value.operatingProfile.forall(GoalPhaseOperatingProfiles.captureValid) &&
          value.validationProof.forall(proof => value.state.receipts.isEmpty && value.state.stage == value.kind &&
            Set("Review", "DeliveryAcceptance")(value.kind) && value.state.input.delegation.exists(_.role == "destination") &&
            ReviewCheckEvidence.delegateOwner(value.session, value.sourceRevision, value.state).exists(owner =>
              ReviewCheckEvidence.referenceValid(proof, owner, value.state.selected.map(_.identity))))) Right(value)
      else Left(io.circe.DecodingFailure("Invalid bounded operating profile or validation proof", cursor.history)))
  }

  def goalTaskInputC(value: V.GoalTaskInput): Consequence[Input] = for {
    classification <- GoalPhaseWorkClassification.taskInputC(value.workClassification)
    input = Input(value.repositoryIdentity, value.requestIdentity, value.objective, value.ownedPaths.toVector,
      value.checks.toVector, value.conditions.toVector, value.sourceReferences.toVector.map(r => ContextReference(r.identity, r.revision)),
      value.reviewRequired, value.kind, value.scalaLint, value.repairLimit, Some(Task(value.sourceKind, value.dependencies.toVector)),
      workClassification = classification, requirementAdoption = value.requirementAdoption.map(RequirementAdoption.fromPublic),
      composition = value.composition.map(TaskComposition.fromPublic))
    _ <- inputC(input)
    _ <- RequirementAdoption.startC(input)
  } yield input

  def standaloneFixInputC(value: V.StandaloneFixInput): Consequence[Input] = {
    val compatibility = value.compatibilityReview.map(binding => CompatibilityReview(binding.head, binding.tree,
      binding.checks.toVector.map(check => CompatibilityCheck(check.identity, check.workspace, check.program,
        check.testClasses.toVector))))
    val input = Input(value.repositoryIdentity, value.requestIdentity, value.objective, value.ownedPaths.toVector,
      value.checks.toVector, value.conditions.toVector, value.sourceReferences.toVector.map(r => ContextReference(r.identity, r.revision)),
      value.reviewRequired, value.kind, value.scalaLint, value.repairLimit,
      requirementAdoption = value.requirementAdoption.map(RequirementAdoption.fromPublic), compatibilityReview = compatibility)
    for {
      _ <- inputC(input)
      _ <- RequirementAdoption.startC(input)
    } yield input
  }

  def inputC(input: Input): Consequence[Unit] = {
    val valid = try input != null && Vector(input.repositoryIdentity, input.requestIdentity, input.objective).forall(text) &&
      paths(input.ownedPaths) && strings(input.checks, !input.commitSelection.exists(_.skippedChecks.nonEmpty)) &&
      input.commitSelection.forall(c => CommitExisting.valid(c, input.checks) && input.task.isEmpty && input.delegation.isEmpty &&
        input.reviewOrigin.isEmpty && input.kind != "validation" && input.reviewRequired == (c.route == CommitExisting.reviewRoute)) &&
      strings(input.conditions, true) && input.conditions.size <= 64 && input.sourceReferences != null &&
      input.sourceReferences.nonEmpty && input.sourceReferences.size <= 128 && input.sourceReferences.forall(r => r != null && text(r.identity) && text(r.revision)) &&
      Set("code", "documentation", "validation", compatibilityReviewKind)(input.kind) && Set("off", "required")(input.scalaLint) &&
      input.repairLimit > 0 && input.repairLimit <= R.ceiling && input.task != null &&
      input.delegation != null && input.delegation.forall(c => DelegateTask.valid(c) && input.task.nonEmpty && input.reviewOrigin.isEmpty) &&
      input.submissionConditions != null && input.submissionConditions.forall(ids => input.delegation.nonEmpty && input.task.nonEmpty &&
        strings(ids) && ids.size <= input.conditions.size && ids == input.conditions.filter(ids.contains)) &&
      input.reviewOrigin != null && input.requirementAdoption != null && input.compatibilityReview != null &&
      input.task.forall(t => t != null &&
        (RequirementAdoption.sourceKinds(t.sourceKind) || t.sourceKind == RequirementAdoption.combinedKind) && strings(t.dependencies)) &&
      (input.kind != "validation" || (input.task.isEmpty && input.delegation.isEmpty && input.reviewOrigin.isEmpty && !input.reviewRequired))
      catch { case scala.util.control.NonFatal(_) => false }
    if (!valid) invalid("adopted objective, ownership, checks, conditions or repair policy is invalid")
    else if (input.kind == compatibilityReviewKind && !(input.task.isEmpty && input.delegation.isEmpty &&
        input.reviewOrigin.isEmpty && input.commitSelection.isEmpty && input.reviewRequired &&
        input.scalaLint == "off" && WorkflowRepairAssessment.compatibilityCheckNames(input.checks)))
      invalid("Compatibility review requires a standalone request with independent review, lint off and TestOnly with optional preceding Compile")
    else if (input.kind == compatibilityReviewKind &&
        !input.compatibilityReview.exists(binding => _valid_compatibility_review(binding, input.checks)))
      invalid("Compatibility review requires its exact committed successor and ordered check bindings")
    else if (input.kind != compatibilityReviewKind && input.compatibilityReview.nonEmpty)
      invalid("Only compatibility review can bind a successor and its checks")
    else for {
      _ <- input.workClassification match {
        case None => Consequence.unit
        case Some(value) if value != null && input.task.nonEmpty && input.reviewOrigin.isEmpty => value.validateTaskC(input.kind).map(_ => ())
        case _ => invalid("Work classification requires an admitted semantic Task")
      }
      _ <- StandaloneReviewFix.inputC(input)
      _ <- RequirementAdoption.inputC(input)
      _ <- TaskComposition.inputC(input)
    } yield ()
  }

  private def _valid_compatibility_review(binding: CompatibilityReview, checknames: Vector[String]): Boolean =
    binding != null && GitObjectId.parseC(binding.head).toOption.exists(_.value == binding.head) &&
      GitObjectId.parseC(binding.tree).toOption.exists(_.value == binding.tree) &&
      binding.checks != null && binding.checks.forall(check => check != null &&
        WorkspaceId.parseC(check.workspace).toOption.exists(_.value == check.workspace) &&
        check.program != null && check.program.forall(program => text(program) && program == program.trim) &&
        (if (check.identity == "test-only") WorkflowSbtValidation.TestOnlySuites.validClasses(check.testClasses)
          else check.testClasses != null && check.testClasses.isEmpty)) &&
      binding.checks.map(_.identity) == checknames

  /** Later obligations remain false until post-publication semantic acceptance.
    * Checks and review still execute normally; this only separates evaluation time.
    */
  def submissionSatisfied(state: State, report: Vector[Condition]): Boolean = {
    val due = TaskComposition.due(state).orElse(state.input.submissionConditions).getOrElse(state.input.conditions)
    report.map(_.identity) == state.input.conditions && report.forall(condition =>
      condition.satisfied == due.contains(condition.identity))
  }

  def deliveryPending(state: State): Boolean = state.input.submissionConditions.nonEmpty &&
    !(state.conditionReport.map(_.identity) == state.input.conditions && state.conditionReport.forall(_.satisfied))

  def effectiveValidationInput(input: Input, suppressedChecks: Option[Vector[String]]): Input =
    suppressedChecks.fold(input)(ids => input.copy(checks = input.checks.filterNot(ids.contains), scalaLint = "off"))

  def startC(input: Input, participant: String, selected: Vector[Check],
    fixCheckSuppressedChecks: Option[Vector[String]] = None): Consequence[State] = for {
    _ <- inputC(input)
    _ <- RequirementAdoption.startC(input)
    _ <- if (fixCheckSuppressedChecks != null && fixCheckSuppressedChecks.forall(ids =>
        ids != null && ids == input.checks.filter(ids.contains) && (ids.nonEmpty || input.scalaLint == "required")))
      Consequence.unit else invalid("FixCheck suppression differs from its adopted input checks")
    effective = effectiveValidationInput(input, fixCheckSuppressedChecks)
    _ <- if (text(participant) && selected != null && selected.forall(c => c != null && c.ordinal > 0 && c.dependency.isEmpty) &&
        (if (input.delegation.nonEmpty) DelegateTask.selectedChecksValid(effective, selected)
          else selected.map(_.identity) == effective.checks) &&
        (fixCheckSuppressedChecks.isEmpty || !selected.exists(_.kind == WorkflowSbtValidation.Kind.FixCheck)))
      Consequence.unit
      else invalid("checks must resolve exactly to the admitted host bindings")
    _ <- if (fixCheckSuppressedChecks.isEmpty || selected.nonEmpty) Consequence.unit
      else invalid("The workflow FixCheck setting suppresses all selected checks")
    _ <- if (input.kind == compatibilityReviewKind) WorkflowRepairAssessment.standaloneSelectionC(input, selected)
      else Consequence.unit
    _ <- if (input.compatibilityReview.forall(_.matchesChecks(selected))) Consequence.unit
      else invalid("Selected checks differ from the accepted compatibility review bindings")
    _ <- input.delegation.fold(Consequence.unit)(_ => DelegateTask.checksC(effective, selected))
  } yield State(input, participant, if (input.task.nonEmpty) "Implement" else "Inspect", 1, selected, None, Vector.empty, 0, 0,
    R.Context(R.version, input.repairLimit), fixCheckSuppressedChecks = fixCheckSuppressedChecks)

  def candidateC(state: State, candidate: Candidate): Consequence[State] =
    if (state == null || state.stage != "Inspect" || !validCandidate(candidate) ||
        !candidate.paths.forall(permitted(_, state.input))) invalid("candidate crosses its actual selected source scope")
    else if (state.input.kind == compatibilityReviewKind && (candidate.paths.nonEmpty || candidate.diff.nonEmpty ||
        !state.input.compatibilityReview.exists(_.matchesCandidate(candidate.head, candidate.tree))))
      invalid("Compatibility review requires its exact clean committed successor")
    else if (state.input.reviewOrigin.nonEmpty && state.semanticReference.isEmpty) {
      val origin = state.input.reviewOrigin.get
      val findings = origin.findings.map(f => f.identity + ": " + f.summary)
      val control = state.repairControl.observe(state.input.requestIdentity,
        origin.originalReview.identity + "@" + origin.originalReview.revision, findings)
      Consequence.success(state.copy(stage = if (control.stop.nonEmpty) "Human" else "Repair", candidate = Some(candidate),
        findings = findings, repairControl = control, message = control.stop.getOrElse(
          "Repair only the identified original review findings; retain original sources and attribute changes/checks")))
    }
    else if (state.input.commitSelection.nonEmpty && candidate.paths.isEmpty) Consequence.success(state.copy(
      stage = "NoChange", candidate = Some(candidate), message = "The selection contains no change; no commit was created"))
    else if (state.input.commitSelection.nonEmpty && state.selected.isEmpty) Consequence.success(state.copy(
      stage = "Assess", candidate = Some(candidate), message = "No check was selected; the skipped checks were not executed"))
    else if (!StandaloneReviewFix.attributionValid(state, candidate)) Consequence.success(state.copy(stage = "Human", candidate = Some(candidate),
      message = "Observed candidate differs from the exact original-finding change attribution; no successful disposition is recorded"))
    else if (state.candidate.contains(candidate) && state.receipts.size == state.selected.size &&
        WorkflowRepairAssessment.checksC(state.input.kind, state.effectiveScalaLint, state.selected, state.receipts).isSuccess)
      Consequence.success(state.copy(stage = "Assess", pendingCheck = None,
        message = "Unchanged candidate retains its applicable complete successful check batch before assessment"))
    else Consequence.success(state.copy(stage = "Validate", candidate = Some(candidate), receipts = Vector.empty,
      pendingCheck = None, message = if (state.input.kind == compatibilityReviewKind) "Runtime observed the clean committed candidate"
        else "Runtime observed the selected uncommitted candidate"))

  /** Called only by a later native Advance after existing candidate freshness.
    * The predecessor checkpoint retains the removed incomplete raw receipt.
    */
  def continueTerminatedValidationC(state: State): Consequence[State] =
    if (TerminatedValidationContinuation.eligible(state)) Consequence.success(state.copy(
      stage = "Validate", receipts = state.receipts.dropRight(1),
      message = "Confirmed terminated incomplete attempt retained in history; continue only its selected check"))
    else invalid("Validation continuation requires the original confirmed terminal incomplete observation")

  /** The common recovery owner alone admits this projection. The immutable
    * predecessor retains the unsuccessful receipt and every earlier fact.
    */
  def validationRecoveryIndexC(state: State): Consequence[Int] = {
    val index = if (state.stage == "ValidationIntent") state.receipts.size else state.receipts.size - 1
    val pending = state.stage == "ValidationIntent" && state.selected.lift(index).exists(c => state.pendingCheck.contains(c.identity))
    val ended = state.stage == "Wait" && TerminatedValidationContinuation.eligible(state)
    if ((pending || ended) && state.selected.lift(index).exists(c =>
        Set(WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Kind.TestOnly)(c.kind)) &&
        state.receipts.take(index).zip(state.selected).forall((r, c) => r.identity == c.identity &&
          RepositorySyncNativeMergeValidation.productSuccessful(r, c.repositoryCheck))) Consequence.success(index)
    else invalid("Recovery requires a selected Test/TestOnly unresolved intent or confirmed ended Incomplete result with successful prefix")
  }

  def validationRecoveryReadyC(state: State): Consequence[State] = validationRecoveryIndexC(state).map { index =>
    state.copy(stage = "ValidationRecoveryReady", receipts = state.receipts.take(index), pendingCheck = None,
      message = "Prior validation retained in native history; an independently attested direction awaits separate Advance")
  }

  /** Only a returned native error permits an ordinary new attempt; an intent
    * without a returned result remains unknown and cannot be replayed. */
  def returnedValidationRetryC(state: State, intent: String): Consequence[State] = {
    val error = Option(state).flatMap(_.validationExecutionError)
    if (state != null && state.stage == "ValidationIntent" && state.candidate.nonEmpty &&
        state.receipts.size <= state.selected.size && state.receipts.zip(state.selected).forall((receipt, check) =>
          receipt.identity == check.identity && RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.repositoryCheck)) && error.exists(e =>
        state.pendingCheck.contains(e.check) && state.selected.lift(state.receipts.size).exists(c =>
          c.identity == e.check && c.native.nonEmpty && RepositorySyncNativeProgressStore.validExecutionError(e, c.native)) &&
        e.intent == intent))
      Consequence.success(state.copy(stage = "Validate", pendingCheck = None, validationExecutionError = None,
        message = "Returned execution error retained; retry only the original selected check"))
    else invalid("Returned validation error crosses its original selected intent")
  }

  /** The public adoption owner has independently admitted the new selected
    * attempt. Its predecessor checkpoint keeps the original Unverified receipt.
    */
  def continueUnverifiedValidationC(state: State): Consequence[State] =
    if (TerminatedValidationContinuation.unverified(state)) Consequence.success(state.copy(
      stage = "Validate", receipts = state.receipts.dropRight(1),
      message = "Admitted new selected check attempt; original Unverified retained in native history"))
    else invalid("Selected validation continuation requires a confirmed ended unverified check without failed assertions")

  /** An intent is retained before its typed SBT effect. Redisplay of an intent
    * is uncertainty/collection work, never permission to run it again. */
  def intentC(state: State): Consequence[State] =
    if (state == null || state.stage != "Validate" || state.pendingCheck.nonEmpty ||
        state.receipts.size >= state.selected.size || state.candidate.isEmpty)
      invalid("validation has no new unexecuted selected check")
    else Consequence.success(state.copy(stage = "ValidationIntent",
      pendingCheck = Some(state.selected(state.receipts.size).identity),
      message = "Selected SBT intent retained; missing result must not be replayed"))

  val exhaustedRepairMessage = "The existing automatic repair limit is exhausted"

  def observedC(state: State, receipt: Receipt, admittedRepairLimit: Option[Int] = None): Consequence[State] =
    _observed_c(state, receipt, preparation = false, admittedRepairLimit = admittedRepairLimit)

  private[admission] def observedPreparationFailureC(state: State, receipt: Receipt,
    admittedRepairLimit: Option[Int] = None): Consequence[State] =
    _observed_c(state, receipt, preparation = true, admittedRepairLimit = admittedRepairLimit)

  private def _observed_c(state: State, receipt: Receipt, preparation: Boolean,
    admittedRepairLimit: Option[Int]): Consequence[State] = for {
    _ <- if (admittedRepairLimit != null && admittedRepairLimit.forall(limit => state != null &&
          state.repairWindowStart.isEmpty && limit > state.repairControl.effectiveLimit)) Consequence.unit
      else invalid("Renewed validation limit is invalid")
    check <- Option(state).filter(_.stage == (if (preparation) "ValidationPreparationIntent" else "ValidationIntent")).flatMap(s => s.selected.lift(s.receipts.size))
      .map(Consequence.success).getOrElse(invalid("Validation has no retained selected intent"))
    matches = if (receipt == null) false else if (preparation) check.kind == WorkflowSbtValidation.Kind.TestOnly &&
      receipt.sbt.exists(_.kind == WorkflowSbtValidation.Kind.TestCompile) &&
      receipt.managedSbt.nonEmpty && !RepositorySyncNativeMergeValidation.productSuccessful(receipt,
        WorkflowSbtValidation.Kind.TestCompile)
      else RepositorySyncNativeMergeValidation.receiptMatches(receipt, check.repositoryCheck)
    _ <- if (state.pendingCheck.contains(receipt.identity) && receipt.identity == check.identity && matches &&
      (check.native.nonEmpty || (receipt.sbt.exists(f => f != null && f.valid) &&
        RepositorySyncNativeMergeValidation.storedProductOutputValid(receipt))))
      Consequence.unit else invalid("Validation observation differs from its retained selected intent")
    all = state.receipts :+ receipt
    compatibility = state.input.kind == compatibilityReviewKind
    passed = if (compatibility)
      WorkflowRepairAssessment.compatibilityCheckPassed(check, receipt)
      else RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.repositoryCheck)
    terminalFailure = receipt.termination == "exited" && receipt.exitCode.exists(_ != 0) &&
      (receipt.sbt.exists(_.outcome == WorkflowSbtValidation.Outcome.Failed) ||
        receipt.native.exists(_.attempt.verdict == WorkflowValidation.Verdict.Failed))
    candidate <- state.candidate.fold(invalid[Candidate]("Validation requires the current candidate"))(Consequence.success)
    _ <- if (receipt.compilerEvidence.forall(e => e.head == candidate.head && e.tree == candidate.tree))
      Consequence.unit else invalid("Compiler evidence crosses the current candidate")
    binding = WorkflowDevelopmentController.Candidate(candidate.head, candidate.tree)
    action <- WorkflowDevelopmentController.validationC(WorkflowDevelopmentController.Stage.Validation, binding,
      WorkflowDevelopmentController.ValidationReceipt(binding, receipt.identity,
        if (passed) WorkflowDevelopmentController.ValidationVerdict.Passed
        else if (terminalFailure) WorkflowDevelopmentController.ValidationVerdict.Failed
        else WorkflowDevelopmentController.ValidationVerdict.Incomplete))
    next <- if (compatibility && !passed && receipt.termination == "exited" && receipt.exitCode.nonEmpty &&
      receipt.managedSbt.forall(ref => ref.stdoutComplete && ref.stderrComplete) &&
      receipt.processObservation.forall(process => !process.stdout.truncated && !process.stderr.truncated) &&
      receipt.sbt.exists(f => Set(WorkflowSbtValidation.Outcome.Failed, WorkflowSbtValidation.Outcome.Unverified,
        WorkflowSbtValidation.Outcome.Succeeded)(f.outcome)))
      Consequence.success(state.copy(stage = "Human", receipts = all, pendingCheck = None,
        message = s"Selected ${check.identity} did not establish successful compatibility; Human direction is required"))
    else if (action == WorkflowDevelopmentController.Next.Decision || compatibility && !passed) Consequence.success(state.copy(stage = "Wait", receipts = all,
      pendingCheck = None, message = if (receipt.native.exists(_.attempt.evidence.toolFacts.hcursor
        .get[String]("unavailablePrerequisite").isRight))
        "Python validation prerequisite unavailable or unverified; the original execution receipt is retained and no source repair is inferred"
      else "Incomplete or unverified validation retained; observe before any new attempt"))
    else if (action == WorkflowDevelopmentController.Next.Repair) {
      val diagnostic = check.sbtKind.map(_ => diagnosticFor(state, receipt, check,
        state.generation.toString, state.candidate.get))
      val finding = diagnostic.toVector.flatMap(_.groups.map(g => "check:" + check.identity + ":" + g.kind + ":" + g.message)).distinct match {
        case Vector() => Vector("check:" + check.identity + ":unclassified-failure")
        case observed => observed
      }
      val control = state.repairControl.observe(state.input.requestIdentity,
        state.input.requestIdentity + ":generation:" + state.generation + ":" + check.identity,
        diagnostic.toVector.flatMap(IncrementalSbtFailureDiagnosis.trendFindings))
      val reason = control.stop.orElse(Option.when(state.automaticCount >= admittedRepairLimit.getOrElse(state.effectiveRepairLimit))(
        exhaustedRepairMessage))
      if (state.input.commitSelection.nonEmpty) Consequence.success(state.copy(stage = "NotCommitted", receipts = all,
        pendingCheck = None, findings = finding,
        message = "A selected check failed; the changes remain uncommitted and no repair was started"))
      else Consequence.success(state.copy(stage = if (reason.nonEmpty || state.input.kind == "validation") "Human" else "Repair", receipts = all,
        pendingCheck = None, findings = finding, repairControl = control,
        message = reason.getOrElse(if (state.input.kind == "validation")
          "Selected qualification failed; Human direction is required and no source repair is authorized"
          else if (diagnostic.exists(_.testExecution.compilationBlocked.nonEmpty))
          "Compilation failed; affected remaining tests were not executed. Repair uses this retained failure."
          else "An actual failed selected check requires diagnosis and bounded repair")))
    } else if (all.size < state.selected.size) Consequence.success(state.copy(stage = "Validate", receipts = all,
      pendingCheck = None, message = "Actual selected check succeeded"))
    else Consequence.success(state.copy(stage = "Assess", receipts = all, pendingCheck = None))
  } yield next

  def assessC(state: State): Consequence[State] =
    if (state != null && state.input.commitSelection.nonEmpty) _assess_commit_c(state) else _assess_c(state)

  /** The caller selects the checks of a commit. Every selected check must have
    * passed on this candidate; skipped checks are reported, never inferred. */
  private def _assess_commit_c(state: State): Consequence[State] = for {
    _ <- inputC(state.input)
    _ <- if (state.stage == "Assess" && state.candidate.exists(_.paths.nonEmpty) &&
        state.receipts.map(_.identity) == state.selected.map(_.identity) &&
        state.selected.zip(state.receipts).forall((check, receipt) =>
          RepositorySyncNativeMergeValidation.productSuccessful(receipt, check.repositoryCheck))) Consequence.unit
      else invalid("Commit assessment requires every selected check to pass on the selected candidate")
    reviewed = state.input.reviewRequired
  } yield state.copy(stage = if (reviewed) "Review" else "CommitReady", findings = Vector.empty,
    message = if (reviewed) "Independent review of the selected changes is required before commit"
      else "Direct commit was requested; no AI review was performed")

  private def _assess_c(state: State): Consequence[State] = _assess_checks_c(state).flatMap(assessed =>
    if (assessed.stage != "Review") Consequence.success(assessed)
    else TaskComposition.passedC(assessed))

  private def _assess_checks_c(state: State): Consequence[State] = for {
    _ <- if (state != null && state.stage == "Assess" && state.candidate.nonEmpty) Consequence.unit
      else invalid("assessment has no current candidate")
    _ <- inputC(state.input)
    _ <- if (state.recoveredValidation.nonEmpty) StandaloneFixValidationRecovery.assessC(state)
      else WorkflowRepairAssessment.checksC(state.input.kind, state.effectiveScalaLint, state.selected, state.receipts)
    _ <- StandaloneReviewFix.verifiedC(state)
    _ <- if (state.input.kind != "validation" || state.semanticReference.isEmpty) Consequence.unit
      else invalid("Validation-only qualification cannot accept a semantic source completion")
    required = state.input.kind != "validation" && (StandaloneReviewFix.needsReview(state) || (state.input.task.nonEmpty && state.input.delegation.isEmpty) || state.input.reviewRequired || state.unresolvedQuestions.nonEmpty || state.priorReview.exists(_.outcome == "repair"))
    // An initially passing validation is a truthful no-change outcome. A repair
    // completion must evaluate every adopted condition before it can be accepted.
    _ <- if (state.semanticReference.isEmpty || submissionSatisfied(state, state.conditionReport)) Consequence.unit
      else invalid("successful checks cannot replace the adopted semantic conditions")
  } yield state.copy(stage = if (required) "Review" else if (state.input.delegation.nonEmpty) {
      if (state.candidate.exists(_.paths.isEmpty)) "NoChange" else "CommitReady"
    } else if (state.semanticReference.isEmpty) "NoChange" else "Accepted",
    // Every selected check passed and no review is pending, so earlier check
    // failures and answered decisions leave no open finding.
    findings = if (required) state.findings else Vector.empty,
    message = if (state.input.kind == "validation")
      "Only selected checks of the retained candidate were qualified; no code repair, commit or publication was accepted; business conditions remain unassessed"
      else if (required) "Independent scoped review is required by selected policy or unresolved meaning"
      else if (state.semanticReference.isEmpty) "Selected checks already passed; no repair was requested or implicitly committed"
      else "Selected checks and adopted conditions satisfied; independent review not required; changes remain uncommitted")

  def admitResultC(work: Work, result: Result): Consequence[Unit] = for {
    _ <- if (work != null && work.state != null && work.state.input.kind != "validation") Consequence.unit
      else invalid("Validation-only qualification cannot authorize implementation, repair or review work")
    _ <- inputC(work.state.input)
    _ <- if (work.state.input.kind != compatibilityReviewKind) Consequence.unit
      else if (work.kind == "Review" && work.state.candidate.exists(c =>
          validCandidate(c) && c.paths.isEmpty && c.diff.isEmpty))
        WorkflowRepairAssessment.checksC(work.state.input.kind, work.state.effectiveScalaLint,
          work.state.selected, work.state.receipts)
      else invalid("Compatibility qualification admits only independent review of the clean committed candidate")
    _ <- if (work != null && work.state != null && work.kind == work.state.stage && result != null && text(result.summary) &&
      strings(result.findings) && strings(result.unresolvedQuestions) && result.conditions != null &&
      result.conditions.forall(c => c != null && text(c.identity) && text(c.detail)) &&
      result.conditions.map(_.identity) == work.state.input.conditions &&
      Set("completed", "accept", "repair", "decision-needed")(result.outcome) &&
      (if (Set("Repair", "Implement")(work.kind)) Set("completed", "decision-needed")(result.outcome)
       else if (Set("Review", "DeliveryAcceptance")(work.kind)) Set("accept", "repair", "decision-needed")(result.outcome) else false) &&
      (!Set("completed", "accept")(result.outcome) || (result.findings.isEmpty && (if (work.kind == "DeliveryAcceptance") result.conditions.forall(_.satisfied)
        else submissionSatisfied(work.state, result.conditions)))) &&
      (result.outcome != "repair" || result.findings.nonEmpty) &&
      (result.outcome != "accept" || result.unresolvedQuestions.isEmpty)) Consequence.unit
      else invalid("semantic result does not cover the actual work and adopted conditions")
    _ <- if (work.kind != "DeliveryAcceptance" || (work.state.input.submissionConditions.nonEmpty &&
      Set("accept", "decision-needed")(result.outcome) && result.fixAssessment.isEmpty && result.diagnosticRepair.isEmpty &&
      result.reviewDispositions.isEmpty)) Consequence.unit else invalid("delivery acceptance requires deferred timing and cannot request a repair")
    _ <- if (work.kind != "DeliveryAcceptance") Consequence.unit else for {
      _ <- DelegateTask.deliveryEffectsC(work.state)
      _ <- if (result.outcome != "decision-needed" || (result.conditions.exists(!_.satisfied) && result.unresolvedQuestions.nonEmpty)) Consequence.unit
        else invalid("delivery decision requires an unresolved condition and precise retained explanation")
    } yield ()
    _ <- if (work.kind != "Implement" || (work.state.input.task.nonEmpty && work.state.stage == "Implement" &&
      result.fixAssessment.isEmpty && result.diagnosticRepair.isEmpty)) Consequence.unit
      else invalid("initial Task implementation is not a failure repair")
    _ <- StandaloneReviewFix.resultC(work, result)
    _ <- GoalPhaseFixAssessment.validateOptionC(result.fixAssessment)
    _ <- if (result.fixAssessment.exists(_.convergence.status == "BLOCKED") && result.outcome != "decision-needed")
      invalid("BLOCKED assessment requires an explicit decision") else Consequence.unit
    _ <- IncrementalSbtDiagnosisRepair.validateOptionC(result.diagnosticRepair)
    _ <- if (work.kind == "Review" && (result.fixAssessment.nonEmpty || result.diagnosticRepair.nonEmpty))
      invalid("independent review cannot supply implementation or a diagnostic repair manifest") else Consequence.unit
    _ <- result.diagnosticRepair.fold(Consequence.unit) { m =>
      val s = work.state
      val actual = s.candidate.map(snapshot)
      if (m.candidate == actual.orNull && m.sourceRevision == work.sourceRevision &&
        m.ownedPaths.forall(owned(_, s.input.ownedPaths)) && m.checks.forall(s.input.checks.contains) &&
        s.selected.filter(_.kind == WorkflowSbtValidation.Kind.Compile).forall(c => m.checks.contains(c.identity)) &&
        s.selected.exists(c => m.checks.contains(c.identity) && Set(WorkflowSbtValidation.Kind.Test, WorkflowSbtValidation.Kind.TestOnly)(c.kind)) &&
        m.evidence.forall(e => s.receipts.find(_.identity == e.check).exists { r =>
          val failed = s.selected.find(_.identity == r.identity).exists(c =>
            !RepositorySyncNativeMergeValidation.productSuccessful(r, c.repositoryCheck))
          val raw = if (e.stream == "stdout") r.stdout else r.stderr
          val lines = r.managedSbt.flatMap(_.diagnosis).flatMap(_.sources.find(source => source.stream == e.stream &&
            source.textStatus == "complete")).map(_.retainedLines).getOrElse(if (raw.isEmpty) 0 else raw.split("\\r?\\n", -1).length)
          failed && e.lastLine <= lines
        })) Consequence.unit else invalid("diagnostic manifest crosses retained failure evidence, checks or ownership")
    }
  } yield ()

  /** Called only by the native completion owner after actual independent
    * provenance admission for Review. There is no caller repair loop/counter. */
  def completedC(work: Work, result: Result, reference: ContextReference,
    scopedAllowance: Option[BoundedWorkRepairAllowance.Allowance] = None,
    admittedRepairLimit: Option[Int] = None): Consequence[State] = for {
    _ <- admitResultC(work, result)
    _ <- if (reference != null && text(reference.identity) && text(reference.revision)) Consequence.unit
      else invalid("semantic completion lacks its actual result reference")
    limit <- scopedAllowance.fold(Consequence.success(work.state.effectiveRepairLimit))(_.limitForC(work))
    s = work.state.copy(reviewDispositions = result.reviewDispositions.orElse(work.state.reviewDispositions))
    reviewAction <- if (work.kind != "Review" || result.outcome == "decision-needed") Consequence.success(None)
      else (s.candidate, s.receipts.lastOption) match {
      case (Some(candidate), Some(receipt)) =>
        val validation = receipt.identity
        val binding = WorkflowDevelopmentController.Candidate(candidate.head, candidate.tree)
        WorkflowDevelopmentController.reviewC(WorkflowDevelopmentController.Stage.Review, binding, validation,
          WorkflowDevelopmentController.ReviewFinding(binding, validation, reference.identity,
            if (result.outcome == "accept") WorkflowDevelopmentController.ReviewVerdict.Accept
            else WorkflowDevelopmentController.ReviewVerdict.Repair)).map(Some(_))
      // Historical states can lack a receipt projection; preserve their existing
      // admission contract rather than inventing a candidate-bound receipt.
      case _ => Consequence.success(Some(if (result.outcome == "accept") WorkflowDevelopmentController.Next.Accept
        else WorkflowDevelopmentController.Next.Repair))
      }
    next <- if (result.outcome == "decision-needed") Consequence.success(s.copy(stage = "Human",
      findings = result.findings, message = result.summary,
      semanticReference = if (Set("Repair", "Implement")(work.kind)) Some(reference) else s.semanticReference,
      reviewReference = if (work.kind == "Review") Some(reference) else s.reviewReference))
    else if (work.kind == "DeliveryAcceptance") Consequence.success(s.copy(stage = "ReturnReady",
      conditionReport = result.conditions, evidenceReferences = (s.evidenceReferences :+ reference).distinct,
      findings = Vector.empty,
      message = "All retained delivery conditions evaluated after actual validation, commit and publication; return remains distinct"))
    else if (reviewAction.contains(WorkflowDevelopmentController.Next.Accept)) Consequence.success(s.copy(stage = if (s.input.commitSelection.nonEmpty) "CommitReady" else if (s.input.task.isEmpty) "Accepted" else if (s.candidate.exists(_.paths.isEmpty)) "NoChange" else "CommitReady",
      reviewReference = Some(reference), priorReview = Some(result), priorReviewCandidate = s.candidate, conditionReport = result.conditions, findings = Vector.empty, unresolvedQuestions = Vector.empty,
      message = if (s.input.commitSelection.nonEmpty) "Independent review accepted the selected changes; the local commit remains to be created"
        else if (s.input.kind == compatibilityReviewKind) "Independent compatibility review accepted the clean committed candidate"
        else if (s.input.task.isEmpty) "Independent scoped review accepted; standalone changes remain uncommitted"
        else "Integrated Task review accepted; actual selected commit is still required unless there is no change"))
    else if (reviewAction.contains(WorkflowDevelopmentController.Next.Repair) && s.input.kind == compatibilityReviewKind)
      Consequence.success(s.copy(stage = "Human", findings = result.findings, priorReview = Some(result),
        priorReviewCandidate = s.candidate, reviewReference = Some(reference),
        unresolvedQuestions = result.unresolvedQuestions, message = result.summary))
    else if (reviewAction.contains(WorkflowDevelopmentController.Next.Repair) && s.input.commitSelection.nonEmpty)
      Consequence.success(s.copy(stage = "NotCommitted", findings = result.findings, priorReview = Some(result),
        priorReviewCandidate = s.candidate, reviewReference = Some(reference), unresolvedQuestions = result.unresolvedQuestions,
        message = "Review requested changes; the selected changes remain uncommitted: " + result.summary))
    else if (reviewAction.contains(WorkflowDevelopmentController.Next.Repair)) {
      val control = s.repairControl.observe(s.input.requestIdentity, reference.identity + "@" + reference.revision, result.findings)
      Consequence.success(s.copy(stage = if (control.stop.nonEmpty || s.automaticCount >= admittedRepairLimit.getOrElse(s.effectiveRepairLimit)) "Human" else "Repair",
        findings = result.findings, priorReview = Some(result), priorReviewCandidate = s.candidate, reviewReference = Some(reference), repairControl = control,
        unresolvedQuestions = result.unresolvedQuestions, message = control.stop.getOrElse(result.summary)))
    } else if (work.kind == "Implement") {
      Consequence.success(s.copy(stage = "Inspect", semanticReference = Some(reference),
        conditionReport = result.conditions, unresolvedQuestions = TaskComposition.questions(s, result.unresolvedQuestions),
        message = result.summary))
    } else {
      val exempt = result.fixAssessment.exists(GoalPhaseFixAssessment.ordinaryCountExempt)
      if (s.generation == Long.MaxValue) invalid("repair generation is exhausted")
      else R.admitBatchC(s.automaticCount, s.ordinaryCount, limit, exempt).map(counts =>
        s.copy(stage = "Inspect", generation = s.generation + 1,
          automaticCount = counts.automatic, ordinaryCount = counts.ordinary,
          semanticReference = Some(reference), conditionReport = result.conditions,
          unresolvedQuestions = TaskComposition.questions(s, result.unresolvedQuestions), message = result.summary))
    }
  } yield next

  def committedC(state: State, actual: Commit): Consequence[State] =
    if (state == null || (state.input.task.isEmpty && state.input.commitSelection.isEmpty) || !reconcilable(state.stage, state.commitExecution) ||
      (state.reviewReference.isEmpty && !state.input.commitSelection.exists(_.route == CommitExisting.directRoute) && (state.input.delegation.isEmpty || state.input.reviewRequired || state.priorReview.nonEmpty || state.unresolvedQuestions.nonEmpty)) || actual == null || !Vector(actual.identity, actual.parent, actual.tree).forall(v =>
        v != null && v.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) ||
      !state.candidate.exists(c => c.paths.nonEmpty && c.head == actual.parent && c.tree == actual.tree && actual.identity != c.head))
      invalid("Task completion requires the actual reviewed single-parent selected commit")
    else Consequence.success(state.copy(stage = "Completed", commit = Some(actual),
      commitReconciliation = state.candidate.map(c => CommitReconciliation(state.stage,
        c.head, c.tree, c.paths, actual, state.commitExecution)),
      message = state.input.commitSelection.fold("Integrated Task review, selected validation and actual local commit are complete")(c =>
        if (c.route == CommitExisting.directRoute) "The selected changes were committed without AI review as commit " + actual.identity
        else "The selected changes were reviewed and committed as commit " + actual.identity)))

  /** Returned results share the owning Task commit contract. An old ordinary
    * successful execution remains readable; a failed/UNKNOWN execution needs
    * the native matching-commit observation and is never rewritten as success.
    */
  def committedResultValid(state: State): Boolean = state != null && state.input != null && (state.input.task.nonEmpty || state.input.commitSelection.nonEmpty) &&
    state.commitReconciliation != null && state.commitExecution != null &&
    state.commit.exists(commit => Vector(commit.identity, commit.parent, commit.tree).forall(v =>
      v != null && v.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) && state.candidate.exists { candidate =>
      validCandidate(candidate) && candidate.paths.forall(permitted(_, state.input)) && candidate.tree == commit.tree &&
        (if (candidate.paths.isEmpty) candidate.head == commit.identity && state.commitReconciliation.isEmpty
         else candidate.head == commit.parent && commit.identity != commit.parent && state.commitExecution.forall(e =>
           e != null && e.selectedPaths != null && e.selectedPaths.nonEmpty &&
             e.selectedPaths.forall(owned(_, state.input.ownedPaths)) && candidate.paths.forall(owned(_, e.selectedPaths))) &&
           state.commitReconciliation.fold(state.commitExecution.exists(e =>
             e.termination == "exited" && e.exitCode.contains(0))) { observed =>
             observed != null && observed.commit == commit && observed.candidateHead == candidate.head &&
               observed.candidateTree == candidate.tree && observed.candidatePaths == candidate.paths &&
               observed.execution == state.commitExecution && reconcilable(observed.sourceStage, observed.execution)
           })
    })

  private def reconcilable(stage: String, execution: Option[CommitExecution]): Boolean =
    Set("CommitIntent", "CommitUnknown")(stage) || (stage == "CommitFailed" && execution.exists(e =>
      e.termination == "exited" && e.exitCode.exists(_ != 0)))

  def diagnostics(state: State, revision: String): Vector[IncrementalSbtFailureDiagnosis.View] =
    state.candidate.toVector.flatMap(c => state.receipts.flatMap(r => state.selected.find(_.identity == r.identity)
      .filter(check => check.sbtKind.nonEmpty && !RepositorySyncNativeMergeValidation.productSuccessful(r, check.repositoryCheck))
      .map(check => diagnosticFor(state, r, check, revision, c))))
  private[admission] def diagnosticFor(state: State, receipt: Receipt, check: GoalPhaseNativeValidation.Check,
    revision: String, candidate: Candidate): IncrementalSbtFailureDiagnosis.View =
    receipt.managedSbt.flatMap(_.diagnosis).fold(_diagnostic_for(state, receipt, check, revision, candidate))(_.copy(sourceRevision = revision))

  private def _diagnostic_for(state: State, receipt: Receipt, check: GoalPhaseNativeValidation.Check,
    revision: String, candidate: Candidate): IncrementalSbtFailureDiagnosis.View = {
    val remainingTests = state.selected.dropWhile(_.identity != check.identity).drop(1).exists(c =>
      c.kind == WorkflowSbtValidation.Kind.Test || c.kind == WorkflowSbtValidation.Kind.TestOnly)
    IncrementalSbtFailureDiagnosis.extract(receipt, check.kind, revision, snapshot(candidate), remainingTests)
  }
  def snapshot(candidate: Candidate): GoalPhaseOrderedProgression.Snapshot = GoalPhaseOrderedProgression.Snapshot(candidate.head, candidate.tree)
  def validCandidate(c: Candidate): Boolean = c != null && Vector(c.head, c.tree).forall(v => v != null &&
    v.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) && c.paths != null && c.paths.distinct == c.paths &&
    c.paths.forall(GoalPhasePurposeRepair.path) && c.diff != null
  def permitted(path: String, input: Input): Boolean = owned(path, input.ownedPaths) &&
    input.delegation.forall(c => !c.exclusions.filter(GoalPhasePurposeRepair.path).exists(excluded => owned(path, Vector(excluded))))
  def owned(path: String, owners: Vector[String]): Boolean = owners.exists(p => path == p || path.startsWith(p + "/"))
  private def paths(values: Vector[String]): Boolean = strings(values, true) && values.forall(GoalPhasePurposeRepair.path)
  private def strings(values: Vector[String], nonempty: Boolean = false): Boolean = values != null &&
    (!nonempty || values.nonEmpty) && values.size <= 256 && values.distinct == values && values.forall(text)
  private def text(value: String): Boolean = value != null && value.trim.nonEmpty && !value.exists(_.isControl)
  private def invalid[A](message: String): Consequence[A] = Consequence.stateConflict("Standalone repair: " + message)
}
