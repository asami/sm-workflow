package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.component.ComponentCreate
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as NativeIdentity, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.protocol.{Argument, Request as ProtocolRequest}
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as S
import GoalPhaseOrderedProgression as O
import GoalPhasePlanRevision as R
import GoalPhaseDevelopmentReconstruction as X
import DependencyDevelopmentDelivery as D

/** Human direction for a genuine retained ordered semantic decision. Answer
  * completion records direction only; owning advance issues any subsequent work.
  * The older closure-Human contract is deliberately not used for ordered work.
  * @since   Oct.  7, 2026
  *  version Oct. 28, 2026
  *  version Nov. 23, 2026
  * @version Dec. 30, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseOrderedHumanDecision {
  val completionOperation = StateMachineOperationIdentity("GoalPhaseService", "submitGoalPhaseOrderedDecision")
  val closingType = StateMachineResultTypeReference("GoalPhaseOrderedDecisionSubmissionResult")
  val purpose = "goal-phase-ordered-human-answer"
  val holdRepairChoice = "RenewRepairWindowAndHold"
  val deferStepEvidenceChoice = "DeferStepEvidenceToPhase"
  val authorizeSelectedRepairChoice = "AuthorizeSelectedRepair"
  val choices = Vector("ResumeAssignedWork", "ContinueRepairs", "AdoptPlanRevision", "RejectPlanRevision", "ApproveDependencyScope", "RejectDependencyScope", "AuthorizeNewAttempt", "Defer", "Cancel") ++
    X.choices.filterNot(Set("Defer", "Cancel")) ++ D.routeChoices ++ Vector(holdRepairChoice, deferStepEvidenceChoice, authorizeSelectedRepairChoice)
  private val _ordinary_choices = Vector("ResumeAssignedWork", "Defer", "Cancel")
  private val _step_evidence_choices = _ordinary_choices.patch(1, Vector(deferStepEvidenceChoice), 0)
  private val _repair_choices = Vector("ContinueRepairs", "Defer", "Cancel")
  private val _selected_repair_choices = Vector(authorizeSelectedRepairChoice, "ContinueRepairs", "Defer", "Cancel")
  private val _hold_choices = Vector("ContinueRepairs", holdRepairChoice, "Defer", "Cancel")
  private val _stopped_choices = Vector("Defer", "Cancel")
  private val _revision_choices = Vector("AdoptPlanRevision", "RejectPlanRevision", "Defer", "Cancel")
  private val _inventory_revision_choices = Vector("RejectPlanRevision", "Defer", "Cancel")
  private val _inventory_revision_notice = "Use describeGoalPhaseRemainingPlan and adoptGoalPhaseRemainingPlan for the saved current Step inventory. " +
    "The exact additional paths require the existing candidate registration and independent direction. " +
    "RejectPlanRevision keeps the original Plan. Every reported issue and its verification obligation remain."
  private[admission] def inventoryRevisionNotice(input: Input): Option[String] =
    Option.when(input.planRevision.exists(_.inventoryRevisionSource.nonEmpty))(_inventory_revision_notice)
  private val _dependency_choices = Vector("ApproveDependencyScope", "RejectDependencyScope", "Defer", "Cancel")
  def choicesFor(controller: O.State): Vector[String] =
    if (controller.pendingRepair.nonEmpty) _repair_choices
    else if (controller.stage == O.Stage.Decision && !controller.documentDecision &&
      controller.decisionSource.contains(O.Stage.InspectCandidate) && controller.cursor < controller.plan.steps.size)
      _stopped_choices
    else _ordinary_choices
  private def _choices(source: Source, input: Input): Vector[String] = {
    val controller = source.controller
    if (input.developmentReconstruction.nonEmpty) X.choicesFor(input.developmentReconstruction.get)
    else if (input.sourceHistoryRecovery.nonEmpty) GoalPhaseSourceHistoryRecovery.choices
    else if (input.dependencyDelivery.nonEmpty) _delivery_choices(input.dependencyDelivery.get)
    else if (input.result.dependencyProposal.nonEmpty) _dependency_choices
    else if (input.planRevision.exists(_.inventoryRevisionSource.nonEmpty)) _inventory_revision_choices
    else if (input.planRevision.nonEmpty) _revision_choices
    else if (input.selectedRepairOffer.nonEmpty) _selected_repair_choices
    else if (controller.canHoldPhaseRepair && input.work.kind == "ReviewPhase" && input.result.outcome == "repair" &&
        input.work.candidate == controller.candidate && input.work.checksReceipt == controller.checksReceipt &&
        input.work.completed == controller.completed && input.work.selectedPlan == controller.plan)
      _hold_choices
    else if (source.stepEvidenceGaps.nonEmpty) _step_evidence_choices
    else choicesFor(controller)
  }

  private def _delivery_choices(offer: D.Offer): Vector[String] = offer.choices ++ _dependency_choices.tail

  /** Display only the exact choices captured by the owning issued question.
    * Neither presentation nor this projection supplies Human consent.
    */
  def issuedChoicesC(question: WorkflowInteraction[Input, Nothing]): Consequence[Vector[String]] = {
    val declared: Either[String, Vector[String]] = Option(question).map(_.current) match {
      case Some(value: WorkflowContinuation.Decision[Input]) => for {
        raw <- Option(value.presentation).flatMap(p => Option(p.currentSituation)).toRight("ordered Human presentation is absent")
        json <- io.circe.parser.parse(raw).left.map(_.message)
        values <- json.hcursor.get[Vector[String]]("choices").left.map(_.message)
        input <- value.request.input.map(_.value).toRight("ordered Human input is absent")
        admitted <- Either.cond(if (input.developmentReconstruction.nonEmpty) values == X.choicesFor(input.developmentReconstruction.get)
          else if (input.sourceHistoryRecovery.nonEmpty) values == GoalPhaseSourceHistoryRecovery.choices
          else if (input.dependencyDelivery.nonEmpty) values == _delivery_choices(input.dependencyDelivery.get)
          else if (input.planRevision.exists(_.inventoryRevisionSource.nonEmpty)) values == _inventory_revision_choices
          else if (input.selectedRepairOffer.nonEmpty) values == _selected_repair_choices && selectedRepairOfferValid(input)
          else values == _ordinary_choices || values == _repair_choices || values == _stopped_choices ||
            values == _revision_choices || values == _dependency_choices ||
            (values == _step_evidence_choices && GoalPhaseFixIssues.stepEvidenceGaps(input.work, input.result).nonEmpty) ||
            (values == _hold_choices && input.work.kind == "ReviewPhase" && input.result.outcome == "repair"), values,
          "ordered Human issued choices differ from a declared question")
      } yield admitted
      case _ => Left("ordered Human issued choices require an actual Decision")
    }
    declared.fold(F.invalid, Consequence.success)
  }
  /** A retained advisory is a proposed action, not repair authority. The
    * native owner must authenticate the attempt and current frontier before
    * installing this offer and again before admitting its answer. */
  final case class SelectedRepairOffer(attempt: GoalPhaseStrategicTaskDesign.AdvisoryAttempt,
    participant: String, step: String, originalStop: String, requestingResultIdentity: String,
    requestingResultRevision: String, generation: Long, progress: GoalPhaseRepairProgress.Snapshot)
  object SelectedRepairOffer {
    given io.circe.Encoder[SelectedRepairOffer] = io.circe.generic.semiauto.deriveEncoder
    given io.circe.Decoder[SelectedRepairOffer] = io.circe.generic.semiauto.deriveDecoder
  }
  private[admission] def selectedDirective(attempt: GoalPhaseStrategicTaskDesign.AdvisoryAttempt,
      original: O.RepairDirective): Option[O.RepairDirective] =
    GoalPhaseStrategicTaskDesign.advisoryReplay(attempt).toOption.flatten.map { proposal =>
      O.RepairDirective("Selected repair action: " + proposal.instructions.replace('\n', ' ').replace('\r', ' ') +
        "; selection: " + attempt.intent.requestReference + "; approach: " + proposal.approachId +
        "; allowed paths: " + proposal.paths.mkString(", ") +
        "; finding identities: " + proposal.findings.mkString(", ") +
        "; required checks: " + proposal.checks.mkString(", ") +
        "; progress: " + proposal.progress.measure + " " + proposal.progress.baseline + " -> " + proposal.progress.target +
        " (" + proposal.progress.evidenceReference + ")", original.findings)
    }
  private[smworkflow] def selectedRepairOfferValid(input: Input): Boolean = {
    if (input == null || input.selectedRepairOffer == null || input.work == null || input.requestingResult == null ||
        input.repairProgress == null || input.selectedRepairOffer.isEmpty) false
    else {
      val offer = input.selectedRepairOffer.get
      Option(offer).exists { o =>
        val proposal = Option(o.attempt).flatMap(a => GoalPhaseStrategicTaskDesign.advisoryReplay(a).toOption.flatten)
        proposal.exists { p =>
          val b = p.binding
          val w = input.work
          Vector(o.participant, o.step, o.originalStop, o.requestingResultIdentity, o.requestingResultRevision)
            .forall(_text) && o.attempt.intent.participant == o.participant &&
            b.opportunity.owner == "GoalPhaseWorkflow" && b.opportunity.session == w.instanceIdentity &&
            Vector(b.opportunity.sequence, b.opportunity.trigger, o.attempt.intent.attempt,
              o.attempt.intent.continuation, o.attempt.intent.requestReference).forall(_text) &&
            b.planIdentity == w.selectedPlan.identity && b.planRevision == w.selectedPlan.revision &&
            w.stepIdentity.contains(o.step) && w.candidate.exists(c => c.head == b.candidate.head && c.tree == b.candidate.tree) &&
            o.requestingResultIdentity == input.requestingResult.identity && o.requestingResultRevision == input.requestingResult.revision &&
            o.generation >= 0 && o.progress != null && GoalPhaseRepairProgress.validateC(o.progress).isSuccess &&
            input.repairProgress.contains(o.progress) && o.progress.automaticCount < o.progress.effectiveLimit.getOrElse(o.progress.limit)
        }
      }
    }
  }
  final case class Input(work: S.Request, requestingResult: ContextReference, result: S.Result, reason: String,
    repairProgress: Option[GoalPhaseRepairProgress.Snapshot] = None,
    planRevision: Option[R.Captured] = None,
    sourceHistoryRecovery: Option[GoalPhaseSourceHistoryRecovery.RecoveryTarget] = None,
    developmentOccurredAt: Option[String] = None,
    developmentReconstruction: Option[X.Payload] = None,
    dependencyDelivery: Option[D.Offer] = None, selectedRepairOffer: Option[SelectedRepairOffer] = None)
  final case class Answer(choice: String, rationale: String)
  private[admission] def stepEvidenceNotice(input: Input): String =
    "Choose DeferStepEvidenceToPhase only if every listed item is an evidence gap. " +
      "The Step can close with its existing checks and review. The Phase must evaluate these unresolved items: " +
      GoalPhaseFixIssues.stepEvidenceGaps(input.work, input.result).map(gap =>
        gap.issueIdentity + " — " + gap.rationale).mkString(" | ")

  private[admission] def projectExtendedQuestionC(
    prior: WorkflowInteraction[Input, Nothing],
    offered: WorkflowInteraction[Input, Nothing],
    previousChoices: Vector[String]
  ): Consequence[WorkflowInteraction[Input, Nothing]] =
    issuedChoicesC(prior).map { captured =>
      if (captured != previousChoices) prior
      else (prior.current, offered.current) match {
        // Preserve the issued request and update only its public choices.
        case (old: WorkflowContinuation.Decision[Input], fresh: WorkflowContinuation.Decision[Input]) =>
          prior.copy(current = old.copy(presentation = fresh.presentation))
        case _ => prior
      }
    }

  private[smworkflow] def evidenceDirection(choice: String, rationale: String): Json =
    if (choice == deferStepEvidenceChoice || choice == authorizeSelectedRepairChoice)
      Json.obj("choice" -> Json.fromString(choice), "rationale" -> Json.fromString(rationale))
    else Json.obj("choice" -> Json.fromString(choice))
  trait EvidencePort {
    def admitC(core: ActionCall.Core, question: WorkflowInteraction[Input, Nothing],
      result: ContinuationResult[Answer], participant: String): Consequence[Unit]
  }
  final case class Installation(evidence: EvidencePort) {
    def validateC: Consequence[Unit] = if (evidence != null) Consequence.unit
      else F.invalid("ordered Human answer requires its independent host evidence port")
  }
  final case class Source(session: F.Session, input: S.Request, controller: O.State,
    from: InstanceRecord, result: ContinuationResult[S.Result], candidate: Option[GoalPhaseNativeCandidate.Saved],
    documents: Option[GoalPhaseDocumentSource.Bound] = None,
    sourceHistoryRecovery: Option[GoalPhaseSourceHistoryRecovery.RecoveryTarget] = None,
    dependencyInventoryReason: Option[String] = None,
    developmentReconstruction: Option[X.Payload] = None,
    completedCandidates: Vector[GoalPhaseNativeCandidate.Payload] = Vector.empty,
    managementPaths: Vector[String] = Vector.empty,
    stepValidation: Option[GoalPhaseNativeValidation.Saved] = None,
    documentPolicy: Option[GoalPhaseDocumentProgress.Policy] = None,
    dependencyChain: Option[GoalPhaseNativeWorkContinuation.DependencyChain] = None,
    reopenedPlanning: Option[Input] = None, selectedRepairOffer: Option[SelectedRepairOffer] = None) {
    def deferralPredecessorsC: Consequence[Option[GoalPhaseNativeCandidate.DeferralPredecessors]] =
      GoalPhaseNativeCandidate.deferralPredecessorsC(controller, input, candidate.map(_.payload),
        completedCandidates, managementPaths)

    def stepEvidenceGaps: Vector[GoalPhaseFixIssues.Disposition] =
      if (sourceHistoryRecovery.nonEmpty || developmentReconstruction.nonEmpty ||
          !controller.closeStepWithEvidenceGapsC(input, result.resultReference.identity).isSuccess ||
          !candidate.exists(_.payload.candidate == input.candidate) ||
          !stepValidation.exists { saved =>
            val payload = saved.payload
            input.stepIdentity.contains(payload.step) && input.candidate.contains(payload.candidate) &&
              input.checksReceipt.contains(input.instanceIdentity + ":ordered-validation:" + payload.sourceRevision + ":validation") &&
              payload.outcome.contains("passed") &&
              payload.receipts.size == payload.selected.size &&
              controller.stepValidationChecks.forall(id => payload.selected.exists(_.identity == id)) &&
              GoalPhaseNativeValidation.successful(payload.receipts, payload.selected)
          }) Vector.empty
      else GoalPhaseFixIssues.stepEvidenceGaps(input, result.result.value)
  }

  private[admission] def admitRevisionSourceC(controller: O.State, kind: String, result: S.Result,
    documents: Option[GoalPhaseDocumentSource.Bound]): Consequence[Unit] = {
    val phase = controller != null && controller.stage == O.Stage.Decision &&
      controller.decisionSource.contains(O.Stage.PhaseReview) && kind == "ReviewPhase"
    if (documents == null) F.invalid("ordered Human document Option is null")
    else if (phase && documents.nonEmpty)
      F.invalid("document-backed Phase corrective-Step Plan revision is unsupported; selected document bindings must be retained")
    else if (result != null && result.outcome == "decision-needed" &&
        (Set("ImplementStep", "RepairStep")(kind) || (phase && result.findings != null && result.findings.nonEmpty)))
      Consequence.unit
    else F.invalid("Plan revision requires an implementation, repair or whole-Phase review decision-needed result")
  }
  private final case class Prepared(source: Source, question: WorkflowInteraction[Input, Nothing],
    intent: WorkflowInstanceAtomicTransitionV1.SuspensionIntent, pending: InstanceRecord)

  private final case class PlanQuestionBinding(work: S.Request, requestingResult: ContextReference,
    result: S.Result, reason: Option[String], repairProgress: Option[GoalPhaseRepairProgress.Snapshot]) {
    def validateC(input: Input): Consequence[Unit] = {
      val proposal = result.planRevision
      if (input.result.planRevision != proposal)
        F.invalid("Plan question semantic proposal differs from its original result")
      else if (input.planRevision.map(_.proposal) != proposal)
        F.invalid("Plan question capture differs from its original proposal")
      else if (proposal.isEmpty) Consequence.unit
      else if (input.work != work)
        F.invalid("Plan question work differs from its original request")
      else if (input.requestingResult == null || input.requestingResult.identity != requestingResult.identity)
        F.invalid("Plan question requesting-result identity differs from its original result")
      else if (input.requestingResult.revision != requestingResult.revision)
        F.invalid("Plan question requesting-result revision differs from its original result")
      else if (input.result != result)
        F.invalid("Plan question semantic result differs from its original result")
      else if (!reason.contains(input.reason))
        F.invalid("Plan question reason differs from its original decision")
      else if (input.repairProgress != repairProgress)
        F.invalid("Plan question repair progress differs from its original decision")
      else Consequence.unit
    }
  }

  val inputCodec: WorkflowResultJsonV1.PayloadCodec[Input] = new WorkflowResultJsonV1.PayloadCodec[Input] {
    val typeIdentity = "GoalPhaseOrderedDecisionRequest"
    def encode(value: Input) = Json.obj("work" -> S.inputCodec.encode(value.work),
      "requestingResult" -> Json.obj("identity" -> Json.fromString(value.requestingResult.identity),
        "revision" -> Json.fromString(value.requestingResult.revision)),
      "result" -> S.resultCodec.encode(value.result), "reason" -> Json.fromString(value.reason)).mapObject { fields =>
        val progress = value.repairProgress.fold(fields)(progress => fields.add("repairProgress",
          summon[io.circe.Encoder[GoalPhaseRepairProgress.Snapshot]].apply(progress)))
        val revision = value.planRevision.fold(progress)(captured => progress.add("planRevision", summon[io.circe.Encoder[R.Captured]].apply(captured)))
        val recovery = value.sourceHistoryRecovery.fold(revision)(target => revision.add("sourceHistoryRecovery",
          summon[io.circe.Encoder[GoalPhaseSourceHistoryRecovery.RecoveryTarget]].apply(target)))
        val occurred = value.developmentOccurredAt.fold(recovery)(at => recovery.add("developmentOccurredAt", Json.fromString(at)))
        val reconstruction = value.developmentReconstruction.fold(occurred)(context =>
          occurred.add("developmentReconstruction", X.codec.encode(context)))
        val delivery = value.dependencyDelivery.fold(reconstruction)(offer => reconstruction.add("dependencyDelivery",
          summon[io.circe.Encoder[D.Offer]].apply(offer)))
        value.selectedRepairOffer.fold(delivery)(offer => delivery.add("selectedRepairOffer",
          summon[io.circe.Encoder[SelectedRepairOffer]].apply(offer)))
      }
    def decode(value: Json): Either[String, Input] = for {
      fields <- Option(value).flatMap(_.asObject)
        .toRight("ordered Decision input fields differ")
      workJson <- fields("work").toRight("ordered Decision work is absent")
      work <- S.inputCodec.decode(workJson)
      reference <- fields("requestingResult").flatMap(_.asObject)
        .toRight("ordered Decision result reference differs")
      identity <- reference("identity").flatMap(_.asString).filter(_text).toRight("requesting result identity is absent")
      revision <- reference("revision").flatMap(_.asString).filter(_text).toRight("requesting result revision is absent")
      resultJson <- fields("result").toRight("ordered Decision result is absent")
      result <- S.resultCodec.decode(resultJson)
      reason <- fields("reason").flatMap(_.asString).filter(_text).toRight("ordered Decision reason is absent")
      progress <- GoalPhaseRepairProgress.decodeOption(fields)
      captured <- fields("planRevision") match {
        case None => Right(None)
        case Some(value) => value.as[R.Captured].left.map(_.message).map(Some(_))
      }
      recovery <- fields("sourceHistoryRecovery") match {
        case None => Right(None)
        case Some(value) => GoalPhaseSourceHistoryRecovery.decodeTarget(value).map(Some(_))
      }
      occurred <- fields("developmentOccurredAt") match {
        case None => Right(None)
        case Some(value) => value.asString.filter(at => scala.util.Try(java.time.Instant.parse(at)).isSuccess)
          .toRight("Invalid development occurrence time").map(Some(_))
      }
      reconstruction <- fields("developmentReconstruction") match {
        case None => Right(None)
        case Some(value) => X.codec.decode(value).map(Some(_))
      }
      delivery <- fields("dependencyDelivery") match {
        case None => Right(None)
        case Some(value) => value.as[D.Offer].left.map(_.message).map(Some(_))
      }
      selectedOffer <- fields("selectedRepairOffer") match {
        case None => Right(None)
        case Some(value) => value.as[SelectedRepairOffer].left.map(_.message).map(Some(_))
      }
      _ <- Either.cond(delivery.forall(offer => captured.isEmpty && recovery.isEmpty && reconstruction.isEmpty &&
        D.offerValid(offer, work, result)), (), "ordered Decision delivery offer crosses its exact semantic proposal")
      _ <- Either.cond(reconstruction.forall(context => context.semanticResult.contains(ContextReference(identity, revision)) &&
        context.sessionId == work.instanceIdentity && captured.isEmpty && recovery.isEmpty), (),
        "development reconstruction context crosses its genuine retained semantic result")
      _ <- Either.cond(reconstruction.nonEmpty || captured.map(_.proposal) == result.planRevision, (),
        "ordered Decision capture differs from its requesting proposal")
      _ <- Either.cond(captured.forall(selected => R.validateCapturedScopeC(work.selectedPlan,
        work.completed.size, selected).isSuccess), (), "ordered Decision capture crosses its saved scope")
      _ <- Either.cond(captured.forall(R.validateRetainedInventoryC(work, result, _).isSuccess), (),
        "ordered Decision inventory revision crosses its actual requesting work")
      _ <- captured.filter(_.revisionScope.contains(R.remainingPurposeScope)).fold[Either[String, Unit]](Right(())) { selected =>
        val cursor = work.completed.size
        Either.cond(Set("ImplementStep", "RepairStep")(work.kind) && result.outcome == "decision-needed" &&
          work.stepIdentity == work.selectedPlan.steps.lift(cursor).map(_.identity) &&
          R.validateRemainingPurposeC(work.selectedPlan, cursor, selected.plan).isSuccess, (),
          "ordered Decision remaining-purpose capture differs from its actual semantic work")
      }
      _ <- captured.fold[Either[String, Unit]](Right(()))(selected =>
        Either.cond(R.validatePhaseAcceptanceDeferralSourceC(work, result, selected).isSuccess, (),
          "ordered Decision Phase acceptance deferral differs from its actual review result"))
      input = Input(work, ContextReference(identity, revision), result, reason, progress, captured, recovery, occurred, reconstruction, delivery, selectedOffer)
      _ <- Either.cond(selectedOffer.isEmpty || (delivery.isEmpty && captured.isEmpty && recovery.isEmpty &&
        reconstruction.isEmpty && result.dependencyProposal.isEmpty && selectedRepairOfferValid(input)), (),
        "selected repair offer crosses its saved decision")
    } yield input
  }
  val answerCodec: WorkflowResultJsonV1.PayloadCodec[Answer] = new WorkflowResultJsonV1.PayloadCodec[Answer] {
    val typeIdentity = "GoalPhaseOrderedDecisionAnswer"
    def encode(value: Answer) = Json.obj("choice" -> Json.fromString(value.choice), "rationale" -> Json.fromString(value.rationale))
    def decode(value: Json): Either[String, Answer] = for {
      fields <- Option(value).flatMap(_.asObject)
        .toRight("ordered Human answer fields differ")
      choice <- fields("choice").flatMap(_.asString).filter(choices.contains).toRight("ordered Human choice is unknown")
      rationale <- fields("rationale").flatMap(_.asString).filter(_text).toRight("ordered Human rationale is absent")
    } yield Answer(choice, rationale)
  }

  def identity(source: Source): ContinuationIdentity =
    ContinuationIdentity(source.from.identity.value + ":ordered-human:" + source.from.revision.value)
  def resumedC(source: Source, result: ContinuationResult[Answer]): Consequence[O.State] =
    if (!GoalPhaseDependencyScope.validateOptionC(source.result.result.value.dependencyProposal).isSuccess ||
        source.result.result.value.dependencyProposal.nonEmpty)
      F.invalid("Dependency scope direction requires its actual saved question and explicit answer")
    else if (!R.validateOptionC(source.result.result.value.planRevision).isSuccess || source.result.result.value.planRevision.nonEmpty)
      F.invalid("Plan revision direction requires its actual saved captured question")
    else if (!choicesFor(source.controller).contains(result.result.value.choice))
      F.invalid("ordered Human choice is not admitted for this actual question")
    else result.result.value.choice match {
      case "ResumeAssignedWork" => source.controller.acceptC(O.DecisionResumptionAdmitted(result.resultReference.identity))
      case "ContinueRepairs" => source.controller.acceptC(O.RepairContinuationAdmitted(result.resultReference.identity))
      case _ => F.invalid("a deferred or cancelled decision cannot select new work")
    }

  final class Port(d: F.Declaration, definition: DefinitionBinding,
    installation: Installation,
    sourceReader: (String, ContinuationIdentity, ActionCall.Core) => Consequence[Source],
    resume: (Source, O.State, InstanceRecord, Answer, ActionCall.Core) => Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult],
    acknowledgement: String => Consequence[Unit]) {
    def advanceC(source: Source, core: ActionCall.Core): Consequence[org.simplemodeling.textus.smworkflow.value.GoalPhaseAdvanceResult] = for {
      questions <- source.session.storage.bindDecisionC(completionOperation, inputCodec)
      existing <- questions.loadC(identity(source))(using core.executionContext)
      projected <- _prepare_c(source, existing, core)
      plan <- existing match {
        case Some(_) => Consequence.success(projected)
        case None => for {
          offered <- issuedChoicesC(projected.question)
          events <- if (offered.exists(choice => D.humanScopeApproval(choice) ||
            Set("AdoptPlanRevision", "AdoptDevelopmentReconstruction")(choice)))
            NativeWorkflowOperationOutput.decisionInputC(projected.question).flatMap(input =>
              GoalPhaseDevelopmentEvents.recordsC(d.developmentObservation, source.from.identity.value,
                projected.pending.revision.value, "ApprovalRequested", identity(source).value, core,
                input.developmentOccurredAt.map(java.time.Instant.parse)))
            else Consequence.success(Vector.empty[org.goldenport.cncf.event.EventRecord])
          saved <- questions.suspendC(projected.intent, projected.question, events)(using core.executionContext)
          _ <- acknowledgement("ordered-human-issued")
        } yield projected.copy(pending = saved.instance)
      }
      retained <- _retained_for_plan_c(plan, core)
      wire <- retained match {
        case None => NativeWorkflowOperationOutput.goalHumanC(plan.question, core)
        case Some((state, next, result)) => if (continues(result.result.value.choice))
          resume(source, state, next, result.result.value, core)
        else _wait_c(next, result)
      }
    } yield wire

    /** Read-only traversal of the actual answer, never publication or effects. */
    def retainedC(source: Source, core: ActionCall.Core):
        Consequence[Option[(O.State, InstanceRecord, ContinuationResult[Answer], Input)]] = for {
      questions <- source.session.storage.bindDecisionC(completionOperation, inputCodec)
      issued <- questions.loadC(identity(source))(using core.executionContext).flatMap {
        case Some(value) => Consequence.success(value)
        case None => F.invalid("ordered Human answer has no actual issued question")
      }
      plan <- _prepare_c(source, Some(issued), core)
      observed <- _retained_for_plan_c(plan, core)
      input <- NativeWorkflowOperationOutput.decisionInputC(plan.question)
    } yield observed.map { (state, next, answer) => (state, next, answer, input) }

    private def _retained_for_plan_c(plan: Prepared, core: ActionCall.Core):
        Consequence[Option[(O.State, InstanceRecord, ContinuationResult[Answer])]] = for {
      native <- _completion_c(plan.source.session.storage)
      saved <- native.loadRetainedC(identity(plan.source))(using core.executionContext)
      observed <- saved match {
        case None => Consequence.success(None)
        case Some(value) => for {
          _ <- _issued_answer_c(plan, value.completion.result)
          state <- _answer_state_c(plan, value.completion.result)
          following <- GoalPhaseNativeHistory.nextC(plan.source.session.current, plan.source.from)
          entry <- following match {
            case Some(value) if value.suspension.exists(boundary =>
                boundary.continuationIdentity.value == identity(plan.source).value &&
                boundary.completion.value == "goal-phase-ordered-human-completion-v1") => Consequence.success(value)
            case _ => F.invalid("ordered Human answer has no exact actual pending predecessor")
          }
          pending <- GoalPhaseNativeHistory.prefixC(plan.source.session.current, entry.revision)
          next <- GoalPhaseNativeHistory.completionC(plan.source.session.current, pending,
            value.completion.result.resultReference, state.stage.toString)
        } yield Some((state, next, value.completion.result))
      }
    } yield observed

    def bindCompletionC(params: ComponentCreate): Consequence[spec.OperationDefinition] = for {
      _ <- installation.validateC
      storage <- WorkflowComponentStorage.bindC(params, SmWorkflowComponent.componentId, d.configuration,
        Vector(definition), d.instances, d.continuations)
      _ <- storage.bindDecisionC(completionOperation, inputCodec)
      _ <- _completion_c(storage)
      provided <- S.providedDefinition.providedOperations.find(o => o.service == completionOperation.service &&
        o.name == completionOperation.operation)
        .map(Consequence.success).getOrElse(F.invalid("ordered Human completion Operation is absent"))
    } yield new NativeWorkflowResultInput.Receiver {
      val specification = NativeWorkflowDescriptionMetadata.operation(
        SmWorkflowComponent.GoalPhaseServiceService.SubmitGoalPhaseOrderedDecisionOperation)
      def createResultOperationRequestC(incoming: ProtocolRequest,
        result: ContinuationResult[NativeWorkflowResultInput.Value]): Consequence[OperationRequest] = NativeWorkflowResultInput.typedC(result, answerCodec).map { submitted =>
        new CommandAction {
          val request = incoming
          override def commandExecutionMode = CommandExecutionMode.Sync
          def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
            val core = c
            private var delegate = Option.empty[ActionCall]
            def execute(): Consequence[OperationResponse] = for {
              source <- sourceReader(submitted.handle.instanceIdentity.value, submitted.continuationId, core)
              questions <- source.session.storage.bindDecisionC(completionOperation, inputCodec)
              issued <- questions.loadC(submitted.continuationId)(using core.executionContext)
              question <- issued.map(Consequence.success).getOrElse(F.invalid("ordered Human answer has no actual issued question"))
              plan <- _prepare_c(source, Some(question), core)
              response <- for {
                  _ <- GoalPhaseParticipantAdmission.admitC(source.session.participantIdentity, core.executionContext)
                  _ <- installation.evidence.admitC(core, plan.question, submitted, source.session.participantIdentity)
                  bound <- _fresh_c(core, provided, plan, submitted)
                  action <- bound.createOperationRequest(core.action.request).flatMap {
                    case value: CommandAction => Consequence.success(value)
                    case _ => F.invalid("ordered Human completion is not its canonical CommandAction")
                  }
                  call = action.createCall(core.copy(action = action))
                  result <- { delegate = Some(call); call.execute() }
                } yield result
            } yield response
            override def afterCommitResponseC(response: OperationResponse): Consequence[OperationResponse] = {
              val selected = delegate; delegate = None
              selected.fold(Consequence.success(response))(_.afterCommitResponseC(response))
            }
          }
        }
      }
    }

    private def _fresh_c(core: ActionCall.Core, provided: GeneratedProvidedApiAbi.Operation,
      plan: Prepared, submitted: ContinuationResult[Answer]): Consequence[spec.OperationDefinition] = for {
      questions <- plan.source.session.storage.bindDecisionC(completionOperation, inputCodec)
      instances <- plan.source.session.storage.bindInstancesC()(using core.executionContext)
      expected <- _completed_c(plan, submitted)
      _ <- if (submitted.result.value.choice != deferStepEvidenceChoice) Consequence.unit else {
        val source = plan.source
        val state = source.controller
        if (!GoalPhaseQualification.satisfied(d, state, source.stepValidation, core))
          F.invalid("Step evidence deferral requires the applicable successful qualification")
        else source.candidate.map(GoalPhaseNativeValidation.preconditionsC(source.session, d, core, _, state,
          documentPolicy = source.documentPolicy, recordingPaths = source.managementPaths,
          dependencyChain = source.dependencyChain, retainedReview = source.stepValidation))
          .getOrElse(F.invalid("Step evidence deferral has no current candidate"))
      }
      _ <- if (D.routeChoices.contains(submitted.result.value.choice)) for {
        native <- _completion_c(plan.source.session.storage)
        retained <- native.loadRetainedC(identity(plan.source))(using core.executionContext)
        _ <- if (retained.nonEmpty) Consequence.unit else for {
          input <- NativeWorkflowOperationOutput.decisionInputC(plan.question)
          offer <- input.dependencyDelivery.flatMap(_.route(submitted.result.value.choice)).map(Consequence.success)
            .getOrElse(F.invalid("selected dependency route was unavailable on the issued question"))
          policy <- d.managedDevelopment.map(Consequence.success)
            .getOrElse(F.invalid("selected dependency route has no current managed registration"))
          _ <- D.readmittedC(offer, input.result.dependencyProposal.get, policy, core, d.localPublication)
        } yield ()
      } yield () else Consequence.unit
      events <- submitted.result.value.choice match {
          case choice if choice == "AdoptPlanRevision" || D.humanScopeApproval(choice) =>
            GoalPhaseDevelopmentEvents.recordsC(d.developmentObservation, plan.pending.identity.value,
              expected.revision.value, "ApprovalAccepted", submitted.resultReference.identity, core)
          case "RejectPlanRevision" | "RejectDependencyScope" =>
            GoalPhaseDevelopmentEvents.recordsC(d.developmentObservation, plan.pending.identity.value,
              expected.revision.value, "ApprovalRejected", submitted.resultReference.identity, core)
          case _ => Consequence.success(Vector.empty[org.goldenport.cncf.event.EventRecord])
        }
      native <- plan.source.session.storage.bindDecisionCompletionC(completionOperation, inputCodec, answerCodec, closingType,
        (_, _) => Consequence.success(events))
      bound <- {
        val codec = new WorkflowCompletionServiceOperation.Codec[Answer] {
          val resultTypeIdentity = answerCodec.typeIdentity
          def decodeC(request: ProtocolRequest) = Consequence.success(submitted)
          def encodeC(resume: ContinuationRuntime.Resume) = F.invalid("ordered Human acknowledgement requires committed readback")
          override def encodeAfterCommitC(resume: ContinuationRuntime.Resume, result: ContinuationResult[Answer],
            completed: Option[InstanceRecord]): Consequence[OperationResponse] = for {
            actual <- completed.map(Consequence.success).getOrElse(_uncertain("ordered Human completion has no committed instance"))
            _ <- acknowledgement("ordered-human-completed")
            // Managed completion supplies authoritative committed state. The
            // response performs no second store/body/semantic admission.
          } yield NativeWorkflowOperationOutput.response(NativeWorkflowOperationOutput.accepted(result, actual))
        }
        val closing = new WorkflowCompletionServiceOperation.ClosingProgram[Answer] {
          def selectC(result: ContinuationResult[Answer], current: InstanceRecord) = {
            val program = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], ActionExecution](
              ActionExecution.Completed(StateMachineOperationResult(closingType, result.resultReference)))
            Consequence.success(WorkflowCompletionServiceOperation.SelectedClosing(program, Some(expected)))
          }
        }
        WorkflowDecisionCompletionServiceOperation.bindC(S.providedDefinition, provided, SmWorkflowComponent.GoalPhaseServiceService.SubmitGoalPhaseOrderedDecisionOperation.specification.request,
          SmWorkflowComponent.GoalPhaseServiceService.SubmitGoalPhaseOrderedDecisionOperation.specification.response, codec, questions, instances, closing, native,
          SmWorkflowComponent.GoalPhaseServiceService.SubmitGoalPhaseOrderedDecisionOperation.specification.content.descriptiveAttributes)
      }
    } yield bound

    private def _prepare_c(source: Source,
      selected: Option[WorkflowInteraction[Input, Nothing]], core: ActionCall.Core): Consequence[Prepared] = for {
      _ <- installation.validateC
      _ <- GoalPhaseRepairProgress.validateOptionC(source.input.repairProgress)
      _ <- GoalPhaseRepairProgress.validateC(GoalPhaseRepairProgress.snapshot(source.controller))
      _ <- if (source.developmentReconstruction.nonEmpty) {
        val context = source.developmentReconstruction.get
        if (X.valid(context) && source.controller.stage == O.Stage.Decision &&
            context.semanticResult.contains(source.result.resultReference) && context.sessionId == source.from.identity.value &&
            source.from.currentProgression.contains(ProgressionReference("phase.Decision")) && source.from.suspension.isEmpty &&
            source.sourceHistoryRecovery.isEmpty) Consequence.unit
          else F.invalid("ordered reconstruction Human source differs from its actual native selection")
      } else if (source.sourceHistoryRecovery == null) F.invalid("ordered Human recovery Option is null")
        else source.sourceHistoryRecovery match {
          case Some(target) => if (GoalPhaseSourceHistoryRecovery.validTarget(target) &&
              source.controller.stage == O.Stage.InspectCandidate && source.controller.cursor < source.controller.plan.steps.size &&
              source.from.identity.value == target.sessionId && source.from.revision.value.toString == target.frontierRevision &&
              source.from.causation.value == "ordered-candidate:source-history-intent-" + target.intentIndex &&
              source.from.definition.workflowIdentity.value == target.definitionIdentity &&
              source.from.definition.workflowRevision.value == target.definitionRevision &&
              source.session.participantIdentity == target.participant &&
              source.controller.plan.identity == target.planIdentity && source.controller.plan.revision == target.planRevision &&
              source.controller.plan.steps(source.controller.cursor).identity == target.step &&
              source.controller.tipSnapshot == target.controllerTip && source.input.originalBase == target.base &&
              source.input.stepIdentity.contains(target.step) && source.result.result.value.outcome == "completed" &&
              Set("ImplementStep", "RepairStep")(source.input.kind) &&
              source.from.currentProgression.contains(ProgressionReference("phase.InspectCandidate")) && source.from.suspension.isEmpty)
            Consequence.unit else F.invalid("ordered Human recovery differs from its original unresolved intent")
          case None => if (source.controller.stage == O.Stage.Decision && source.controller.decisionSource.exists(stage =>
          if (source.controller.documentDecision) stage != O.Stage.Decision && stage != O.Stage.Closed
          else (source.controller.pendingRepair.nonEmpty && Set(O.Stage.Validation, O.Stage.Review,
            O.Stage.PhaseValidation, O.Stage.PhaseReview)(stage)) ||
            (stage == O.Stage.InspectCandidate && source.controller.cursor < source.controller.plan.steps.size &&
              source.controller.cursor == source.controller.completed.size) ||
            Set(O.Stage.Implementation, O.Stage.Repair, O.Stage.Review, O.Stage.PhaseReview)(stage)) &&
          source.from.currentProgression.contains(ProgressionReference("phase.Decision")) && source.from.suspension.isEmpty) Consequence.unit
        else F.invalid("ordered Human source is not a retained semantic decision")
        }
      input <- _input_c(source, selected, core)
      required <- requiredC
      bundle = ContextBundle(if (input.developmentReconstruction.nonEmpty) input.reason
        else if (input.sourceHistoryRecovery.nonEmpty) GoalPhaseSourceHistoryRecovery.message
        else if (input.dependencyDelivery.nonEmpty) "Choose the delivery route for this exact bounded dependency proposal"
        else if (input.result.dependencyProposal.nonEmpty) "Answer only the saved exact bounded dependency scope proposal"
        else if (input.planRevision.exists(_.inventoryRevisionSource.nonEmpty)) _inventory_revision_notice
        else if (input.planRevision.exists(_.revisionScope.contains(R.phaseAcceptanceDeferralScope))) _phase_acceptance_deferral_notice(input)
        else if (input.planRevision.exists(_.revisionScope.contains(R.remainingPurposeScope))) _remaining_purpose_notice(input)
        else if (input.planRevision.nonEmpty) "Answer only the saved complete bounded Plan revision proposal"
        else if (input.selectedRepairOffer.nonEmpty) "Answer only the exact retained selected repair offer for this unchanged owner frontier"
        else if (source.controller.pendingRepair.nonEmpty) "Answer only the runtime repair budget or convergence stop for this unchanged Step or Release scope"
        else if (source.controller.documentDecision) "Answer only the retained document acceptance conflict"
        else "Answer only the retained ordered semantic decision", Vector(source.result.resultReference), Vector.empty,
        ContextSnapshot(source.from.definition.workflowRevision.value, evidenceRevision = Some(source.from.revision.value.toString)))
      continuation = Continuation(StateMachineRunIdentity(source.from.identity.value), identity(source),
        StateMachineRevision(source.from.revision.next.value.toString), required, bundle)
      entry = HistoryEntry(HistorySequence(source.from.history.size.toLong + 1), source.from.revision.next, Lifecycle.Active,
        source.from.currentProgression, source.from.correlation, CausationReference(identity(source).value + ":issued"),
        source.from.derivedCompositeOccurrence, source.from.committedPredecessor,
        Some(SuspensionBoundary(NativeIdentity(identity(source).value), source.from.revision.next,
          ContextSnapshotReference(bundle.snapshot.workflowRevision), CompletionReference(required.metadata.completionContract.identity),
          EvidenceReference(required.metadata.evidenceContract.identity), source.from.correlation)))
      intent = WorkflowInstanceAtomicTransitionV1.SuspensionIntent(WorkflowInstanceAtomicTransitionV1.schemaVersion,
        d.configuration, source.from, source.from.revision, entry,
        ContinuationRuntimePersistence.Record(continuation, ContinuationRuntimePersistence.Status.Available))
      pending <- source.from.appendC(source.from.revision, entry)
      handle <- WorkflowHandle.fromRecordC(SmWorkflowComponent.componentId, source.from)
      choices = _choices(source, input)
      question = WorkflowInteraction[Input, Nothing](handle, WorkflowContinuation.Decision(
        ContinuationRequest(continuation.runId, continuation.continuationId, continuation.expectedRevision, required.identity,
          required.operation, Some(TypedValue(inputCodec.typeIdentity, input)), required.resultType, bundle,
          required.metadata.completionContract, required.metadata.evidenceContract, completionOperation),
        MinimalPresentation("Ordered GoalPhase needs Human direction", Json.obj("choices" -> Json.arr(choices.map(Json.fromString)*),
          "notice" -> Json.fromString(if (input.developmentReconstruction.nonEmpty) input.reason
          else if (input.sourceHistoryRecovery.nonEmpty) GoalPhaseSourceHistoryRecovery.message
          else if (input.dependencyDelivery.nonEmpty)
            "Select an available route for this exact dependency. The worktree default is for display. Existing owner, source, effect and acceptance authorities still apply."
          else if (input.result.dependencyProposal.nonEmpty)
            "ApproveDependencyScope selects only this exact proposed linked work unit, its acceptance and dependent work. RejectDependencyScope rejects that proposal. Both resume the same semantic frontier with the actual answer reference; all effect, target and acceptance authorities still apply. Review remains read-only and neither direction executes dependency work."
          else if (input.planRevision.exists(_.inventoryRevisionSource.nonEmpty)) _inventory_revision_notice
          else if (input.planRevision.exists(_.revisionScope.contains(R.phaseAcceptanceDeferralScope)))
            _phase_acceptance_deferral_notice(input) + " AdoptPlanRevision selects only this exact saved deferral. RejectPlanRevision retains the original Plan. Defer and Cancel keep the decision paused."
          else if (input.planRevision.exists(_.revisionScope.contains(R.remainingPurposeScope)))
            _remaining_purpose_notice(input) + " AdoptPlanRevision selects this exact saved remaining-purpose capture. RejectPlanRevision retains the original Plan. Both preserve history and counts; subsequent work, checks and independent review retain their existing authorities."
          else if (input.planRevision.nonEmpty)
            "AdoptPlanRevision selects only this saved complete Plan revision. RejectPlanRevision retains the original Plan and resumes its same semantic work. Both retain history and counts; execution, source permissions, checks, review and closure require their existing authority."
          else if (input.selectedRepairOffer.nonEmpty)
            "AuthorizeSelectedRepair selects only the retained proposal in this question, within the original remaining allowance. Its rationale and the complete offer are independently attested. Existing effect permissions, checks, independent review and owner closure remain required."
          else if (source.controller.pendingRepair.nonEmpty)
            "ContinueRepairs explicitly opens a new window for the same positive Step or Release repair scope after its actual runtime budget or convergence stop, and reserves its first batch. Original failure evidence and cumulative history remain; commands, scope, review acceptance and closure need their existing authority."
          else if (source.controller.documentDecision)
            "Resume rechecks current documents at the same frontier; it grants no amendment, command, review acceptance or repair allowance."
          else if (choices == _step_evidence_choices)
            stepEvidenceNotice(input)
          else "Resume requests the same semantic work; it grants no commands, review acceptance, Plan amendment or repair allowance.")).noSpaces)))
      _ <- if (!Set(_hold_choices, _step_evidence_choices)(choices) ||
          (input.work == source.input && input.result == source.result.result.value &&
            input.requestingResult == source.result.resultReference &&
            input.repairProgress.contains(GoalPhaseRepairProgress.snapshot(source.controller)))) Consequence.unit
        else F.invalid("Extended Human choice crosses its actual review or saved repair window")
      actual <- selected match {
        case Some(prior) if Set(_hold_choices, _step_evidence_choices)(choices) =>
          projectExtendedQuestionC(prior, question, if (choices == _hold_choices) _repair_choices else _ordinary_choices)
        case _ => Consequence.success(selected.getOrElse(question))
      }
      offered <- issuedChoicesC(actual)
      _ <- if (offered == choices) Consequence.unit
        else F.invalid("ordered Human issued choices differ from the saved business input")
    } yield Prepared(source, actual, intent, pending)

    private def _input_c(source: Source,
      selected: Option[WorkflowInteraction[Input, Nothing]], core: ActionCall.Core): Consequence[Input] =
      source.developmentReconstruction match {
        case Some(context) => for {
          input <- selected.fold(Consequence.success(Input(source.input, source.result.resultReference,
            source.result.result.value, X.notice(context, source.controller.plan),
            Some(GoalPhaseRepairProgress.snapshot(source.controller)),
            developmentOccurredAt = d.developmentObservation.map(_ => core.executionContext.clock.instant().toString),
            developmentReconstruction = Some(context))))(NativeWorkflowOperationOutput.decisionInputC)
          _ <- if (input.developmentReconstruction.contains(context) && input.work == source.input &&
              input.requestingResult == source.result.resultReference && input.result == source.result.result.value &&
              input.reason == X.notice(context, source.controller.plan) && input.planRevision.isEmpty &&
              input.sourceHistoryRecovery.isEmpty && input.repairProgress == Some(GoalPhaseRepairProgress.snapshot(source.controller)))
            Consequence.unit else F.invalid("saved reconstruction question differs from its actual native assessment or semantic source")
        } yield input
        case None => _ordinary_input_c(source, selected, core)
      }

    private def _ordinary_input_c(source: Source,
      selected: Option[WorkflowInteraction[Input, Nothing]], core: ActionCall.Core): Consequence[Input] = for {
      _ <- if (source.dependencyInventoryReason != null && source.dependencyInventoryReason.forall(reason =>
          _text(reason) && source.result.result.value.dependencyProposal.exists(_.scopeUpdate.nonEmpty))) Consequence.unit
        else F.invalid("inventory Human reason requires its native typed scope update")
      _ <- R.validateOptionC(source.result.result.value.planRevision)
      _ <- GoalPhaseDependencyScope.admitResultC(source.input.kind, source.result.result.value.outcome,
        source.result.result.value.dependencyProposal)
      _ <- if (source.result.result.value.planRevision.isEmpty || source.result.result.value.dependencyProposal.isEmpty) Consequence.unit
        else F.invalid("Only one proposal kind may request a decision")
      _ <- if (source.documents != null) Consequence.unit else F.invalid("ordered Human document Option is null")
      binding = PlanQuestionBinding(source.input, source.result.resultReference, source.result.result.value,
        source.controller.decision, Some(GoalPhaseRepairProgress.snapshot(source.controller)))
      input <- selected match {
        case Some(question) => NativeWorkflowOperationOutput.decisionInputC(question)
        case None if source.reopenedPlanning.nonEmpty => Consequence.success(source.reopenedPlanning.get.copy(
          developmentOccurredAt = d.developmentObservation.map(_ => core.executionContext.clock.instant().toString)))
        case None => for {
          captured <- source.result.result.value.planRevision match {
            case None => Consequence.success(Option.empty[R.Captured])
            case Some(proposal) => for {
              _ <- admitRevisionSourceC(source.controller, source.input.kind, source.result.result.value, source.documents)
              retained <- R.captureRetainedInventoryC(source.controller, source.input, source.result.result.value, proposal, source.documents)
              captured <- (retained, source.documents) match {
                case (Some(value), None) => Consequence.success(value)
                case (Some(value), Some(previous)) => for {
                  imported <- GoalPhaseDocumentSource.loadForCallC(previous.source, core)
                  _ <- if (imported.plan == proposal.plan &&
                    previous == GoalPhaseDocumentSource.Bound(previous.source, imported.bindings, imported.items)) Consequence.unit
                    else F.invalid("current inventory differs from its exact raw Plan or previous document acceptance")
                } yield value
                case (None, None) => R.captureSemanticProposalC(source.controller, proposal, d.projectAcceptance,
                  predecessors = source.deferralPredecessorsC)
                case (None, Some(previous)) => for {
                  imported <- GoalPhaseDocumentSource.loadForCallC(previous.source, core)
                  captured <- R.captureDocumentsC(source.controller, proposal, d.projectAcceptance, previous, imported)
                } yield captured
              }
              _ <- R.validatePhaseAcceptanceDeferralSourceC(source.input, source.result.result.value, captured)
              phasedeferral = captured.revisionScope.contains(R.phaseAcceptanceDeferralScope)
              checks = if (phasedeferral) captured.plan.phaseChecks else captured.plan.steps(source.controller.cursor).checks
              policy = if (phasedeferral) d.phaseValidationPolicy else d.validationPolicy
              _ <- if (checks.nonEmpty && policy.exists(policy =>
                  checks.forall(identity => policy.checks.exists(_.identity == identity)))) Consequence.unit
                else F.invalid("Plan revision checks must match the declared selected-Step validation policy")
            } yield Some(captured)
          }
        } yield Input(source.input, source.result.resultReference, source.result.result.value,
          source.sourceHistoryRecovery.fold(source.dependencyInventoryReason.getOrElse(source.controller.decision.get))(
            _ => GoalPhaseSourceHistoryRecovery.message),
          binding.repairProgress, captured, source.sourceHistoryRecovery,
          d.developmentObservation.map(_ => core.executionContext.clock.instant().toString),
          dependencyDelivery = D.offer(source.input, source.result.result.value, d.managedDevelopment, core, d.localPublication),
          selectedRepairOffer = source.selectedRepairOffer)
      }
      _ <- if (input != null && input.result != null) Consequence.unit
        else F.invalid("saved Human question has no actual business input")
      _ <- if (input.sourceHistoryRecovery != null && input.sourceHistoryRecovery == source.sourceHistoryRecovery &&
          (input.sourceHistoryRecovery.isEmpty || (input.work == source.input && input.requestingResult == source.result.resultReference &&
            input.result == source.result.result.value && input.reason == GoalPhaseSourceHistoryRecovery.message &&
            input.repairProgress == Some(GoalPhaseRepairProgress.snapshot(source.controller)) &&
            input.planRevision.isEmpty && input.result.planRevision.isEmpty && input.result.dependencyProposal.isEmpty))) Consequence.unit
        else F.invalid("saved Human recovery differs from its actual original target and accepted work")
      _ <- R.validateCapturedOptionC(input.planRevision)
      _ <- GoalPhaseRepairProgress.validateOptionC(input.repairProgress)
      _ <- R.validateOptionC(input.result.planRevision)
      _ <- GoalPhaseDependencyScope.admitResultC(input.work.kind, input.result.outcome, input.result.dependencyProposal)
      _ <- if (input.dependencyDelivery.forall(offer => D.offerValid(offer, input.work, input.result))) Consequence.unit
        else F.invalid("saved dependency delivery offer differs from its actual semantic proposal")
      _ <- if (source.selectedRepairOffer != null && input.selectedRepairOffer == source.selectedRepairOffer &&
          input.selectedRepairOffer.forall(offer => selectedRepairOfferValid(input) &&
            source.controller.stage == O.Stage.Decision && source.controller.pendingRepair.nonEmpty &&
            !source.controller.documentDecision && source.from.suspension.isEmpty &&
            source.session.participantIdentity == offer.participant &&
            source.controller.generation == offer.generation &&
            GoalPhaseRepairProgress.snapshot(source.controller) == offer.progress &&
            source.controller.candidate == input.work.candidate && source.controller.plan == input.work.selectedPlan &&
            source.controller.decision.contains(offer.originalStop))) Consequence.unit
        else F.invalid("selected repair offer differs from its retained owner frontier")
      _ <- if (input.result.dependencyProposal == source.result.result.value.dependencyProposal &&
          (input.result.dependencyProposal.isEmpty || (input.planRevision.isEmpty && input.result.planRevision.isEmpty &&
            input.work == source.input && input.requestingResult == source.result.resultReference &&
            input.result == source.result.result.value &&
            input.reason == source.dependencyInventoryReason.getOrElse(source.controller.decision.get) &&
            input.repairProgress == Some(GoalPhaseRepairProgress.snapshot(source.controller))))) Consequence.unit
        else F.invalid("Saved dependency question differs from its requesting semantic result")
      _ <- binding.validateC(input)
      _ <- source.reopenedPlanning.fold(Consequence.unit) { prior => for {
        _ <- binding.validateC(prior)
        _ <- if (prior.planRevision.nonEmpty && input.planRevision == prior.planRevision) Consequence.unit
          else F.invalid("Reopened planning capture differs from the accepted deferred question")
        _ <- if (input.sourceHistoryRecovery == prior.sourceHistoryRecovery &&
            input.developmentReconstruction == prior.developmentReconstruction && input.dependencyDelivery == prior.dependencyDelivery &&
            input.selectedRepairOffer == prior.selectedRepairOffer)
          Consequence.unit else F.invalid("Reopened planning question context differs from the accepted deferred question")
      } yield () }
      _ <- input.planRevision.fold(Consequence.unit) { captured => for {
        _ <- admitRevisionSourceC(source.controller, source.input.kind, input.result, source.documents)
        _ <- R.validateDocumentsC(source.controller, captured, source.documents)
        _ <- R.validateRetainedInventoryC(source.input, input.result, captured)
        _ <- R.validateInventoryFrontierC(captured, source.from.identity.value,
          source.from.revision.value.toString, source.reopenedPlanning.flatMap(_.planRevision))
        _ <- R.validatePhaseAcceptanceDeferralSourceC(input.work, input.result, captured)
        // Saved questions consume their own acceptance selection, never later host defaults/check policy.
        _ <- R.eligibleC(source.controller, captured, source.deferralPredecessorsC)
      } yield () }
    } yield input

    private def _answer_state_c(plan: Prepared, result: ContinuationResult[Answer]): Consequence[O.State] = for {
      _ <- _admit_answer_c(result.result.value)
      input <- NativeWorkflowOperationOutput.decisionInputC(plan.question)
      source = plan.source
      _ <- if (_choices(source, input).contains(result.result.value.choice)) Consequence.unit
        else F.invalid("ordered Human choice is not admitted for this actual question")
      state <- result.result.value.choice match {
        case "AdoptDevelopmentReconstruction" | "KeepCurrentRequirements" if input.developmentReconstruction.nonEmpty =>
          Consequence.success(source.controller)
        case "AuthorizeNewAttempt" if input.sourceHistoryRecovery.nonEmpty => Consequence.success(source.controller)
        case `authorizeSelectedRepairChoice` => for {
          offer <- input.selectedRepairOffer.map(Consequence.success).getOrElse(F.invalid("selected repair offer is absent"))
          original <- source.controller.pendingRepair.map(Consequence.success).getOrElse(F.invalid("original repair is absent"))
          selected <- selectedDirective(offer.attempt, original).map(Consequence.success)
            .getOrElse(F.invalid("selected repair proposal is absent"))
          candidate <- source.controller.candidate.map(Consequence.success).getOrElse(F.invalid("selected repair candidate is absent"))
          state <- source.controller.acceptC(O.SelectedRepairAdmitted(result.resultReference.identity, original,
            selected, candidate, offer.generation, offer.progress.automaticCount, offer.progress.ordinaryCount))
        } yield state
        case "AdoptPlanRevision" => input.planRevision.map(
          R.adoptedC(source.controller, _, result.resultReference.identity, source.deferralPredecessorsC))
          .getOrElse(F.invalid("Plan revision adoption has no saved captured proposal"))
        case choice if D.humanScopeApproval(choice) || Set("RejectPlanRevision", "RejectDependencyScope")(choice) =>
          source.controller.acceptC(O.DecisionResumptionAdmitted(result.resultReference.identity))
        case "ResumeAssignedWork" | "ContinueRepairs" => resumedC(source, result)
        case `deferStepEvidenceChoice` =>
          source.controller.closeStepWithEvidenceGapsC(input.work, input.requestingResult.identity)
        case `holdRepairChoice` => source.controller.acceptC(O.RepairWindowHoldAdmitted(result.resultReference.identity))
        case _ => Consequence.success(source.controller)
      }
      event = result.result.value.choice match {
        case choice if input.developmentReconstruction.nonEmpty => "human-development-reconstruction-" + choice
        case "AuthorizeNewAttempt" => "human-source-history-new-attempt"
        case "Defer" if input.sourceHistoryRecovery.nonEmpty => "human-source-history-deferred"
        case "AdoptPlanRevision" if input.planRevision.exists(_.revisionScope.contains(R.phaseAcceptanceDeferralScope)) =>
          "human-phase-acceptance-deferral-adopted"
        case "AdoptPlanRevision" => "human-plan-revision-adopted"
        case choice if D.humanScopeApproval(choice) ||
            Set("ResumeAssignedWork", "ContinueRepairs", "RejectPlanRevision", "RejectDependencyScope", authorizeSelectedRepairChoice)(choice) =>
          (if (source.controller.documentDecision) "human-document-resumed-"
          else "human-semantic-resumed-") + state.stage.toString
        case "Defer" => "human-semantic-deferred"
        case `holdRepairChoice` => "human-phase-repair-window-held"
        case `deferStepEvidenceChoice` => "human-step-evidence-deferred"
        case _ => "human-semantic-cancelled"
      }
      _ <- if (domain.statemachine.GoalPhaseRunLifecycle.permits(
          if (input.sourceHistoryRecovery.nonEmpty) "InspectCandidate" else "Decision", event, state.stage.toString))
        Consequence.unit else F.invalid("ordered Human successor is absent from CML")
    } yield state

    private def _completed_c(plan: Prepared, result: ContinuationResult[Answer]): Consequence[InstanceRecord] = for {
      _ <- _issued_answer_c(plan, result)
      state <- _answer_state_c(plan, result)
      next <- plan.pending.appendC(plan.pending.revision, F.history(plan.pending, "phase." + state.stage.toString,
        result.resultReference.identity))
    } yield next

    private def _issued_answer_c(plan: Prepared, result: ContinuationResult[Answer]): Consequence[Unit] = for {
      actual <- issuedChoicesC(plan.question)
      input <- NativeWorkflowOperationOutput.decisionInputC(plan.question)
      _ <- if (actual == _choices(plan.source, input) && actual.contains(result.result.value.choice)) Consequence.unit
        else F.invalid("ordered Human answer differs from its actual issued question and controller")
    } yield ()
  }

  def requiredC: Consequence[StateMachineRequiredOperation] = {
    val matches = domain.statemachine.workflow.GoalPhaseWorkflowStateMachineWorkflow1.workflow.requiredOperations
      .filter(_.identity.capability == "goal-phase-ordered-human-capability")
    if (matches.size != 1)
      F.invalid("ordered Human Required capability is absent or ambiguous")
    else {
      val r = matches.head
      Consequence.success(StateMachineRequiredOperation(StateMachineRequiredOperationIdentity(r.identity.capability), r.actionIdentity,
        StateMachineOperationIdentity(r.operation.service, r.operation.operation), r.inputType.map(v => StateMachineInputTypeReference(v.value)),
        r.resultType.map(v => StateMachineResultTypeReference(v.value)), StateMachineRequiredOperationMetadata(
          ContextContract("goal-phase-ordered-human-context-v1", Vector.empty, Vector.empty),
          CompletionContract("goal-phase-ordered-human-completion-v1", Vector.empty),
          EvidenceContract("independent-ordered-human-answer-v1", Vector.empty), Vector.empty)))
    }
  }
  private def _completion_c(storage: WorkflowComponentStorage): Consequence[WorkflowManagedDecisionCompletion[Answer]] =
    storage.bindDecisionCompletionC(completionOperation, inputCodec, answerCodec, closingType, (_, _) => Consequence.success(Vector.empty))
  private def _admit_answer_c(answer: Answer): Consequence[Unit] =
    if (answer != null && choices.contains(answer.choice) && _text(answer.rationale)) Consequence.unit
    else F.invalid("ordered Human answer choice or rationale is invalid")
  def continues(choice: String): Boolean =
    D.humanScopeApproval(choice) || Set("ResumeAssignedWork", "ContinueRepairs", "AdoptPlanRevision", "RejectPlanRevision",
      "RejectDependencyScope", "AuthorizeNewAttempt", "AdoptDevelopmentReconstruction", "KeepCurrentRequirements",
      holdRepairChoice, deferStepEvidenceChoice, authorizeSelectedRepairChoice)(choice)
  private def _phase_acceptance_deferral_notice(input: Input): String = {
    val ids = O.phaseAcceptanceDeferralConditionsC(input.work.selectedPlan, input.planRevision.get.plan).toOption.get
    "Answer only the saved Phase acceptance deferral; exact deferred condition IDs: " + ids.mkString(", ") +
      ". Excluded conditions remain unverified. Prior unmet observations and successful checks are retained. " +
      "Fresh independent Phase review and normal closure are still owed."
  }
  private def _remaining_purpose_notice(input: Input): String = {
    val selected = input.planRevision.get
    val changed = input.work.selectedPlan.steps.zip(selected.plan.steps).drop(input.work.completed.size)
      .collect { case (prior, next) if prior.purpose != next.purpose => next.identity }
    "Answer only the saved remaining-purpose Plan revision; changed unaccepted Step purposes: " + changed.mkString(", ") + "."
  }
  private def _wait_c(next: InstanceRecord, result: ContinuationResult[Answer]) = F.waitC(next,
    "Ordered Human answer retained", result.result.value.choice match {
      case "ResumeAssignedWork" => "Direction retained; only owning advance may issue the same semantic work. No command or closure is authorized."
      case "ContinueRepairs" => "Continuation retained; owning advance may issue the first reserved batch of the renewed Step repair window."
      case `holdRepairChoice` => O.repairWindowHeldMessage
      case `deferStepEvidenceChoice` => "Unverified Step evidence is retained for Phase evaluation. Ordinary Advance owns Step closure."
      case "AdoptPlanRevision" => "Revision adoption retained; only owning Advance may issue implementation of the saved Plan."
      case "RejectPlanRevision" => "Revision rejection retained; only owning Advance may resume the original Plan with the explicit rejection context."
      case "ApproveDependencyScope" => "Exact dependency scope direction retained; owning Advance resumes the same semantic work. Effect, target and acceptance authorities still apply; review remains read-only."
      case choice if D.routeChoices.contains(choice) => "Exact dependency route retained; owning Advance resumes the same semantic work. Destination Start and effect authority remain separate."
      case "RejectDependencyScope" => "Dependency proposal rejected; owning Advance resumes the same semantic work with its explicit rejection and actual answer reference."
      case "AuthorizeNewAttempt" => "Independent Human direction retained; only owning Advance may start the fresh candidate attempt. The original source normalization effect remains UNKNOWN."
      case "AdoptDevelopmentReconstruction" => "Actual Human document selection retained. Separate ordinary Advance appends the common reconstruction; unresolved effects remain pending observation/Human."
      case "KeepCurrentRequirements" => "Original requirements and current source retained; the document choice is resolved. Separate ordinary Advance appends the common selection and continues when native effects are determinate. Real unresolved effects and consumed repair allowance remain."
      case "Defer" => "Human deferred this decision. No automatic question, work, command or closure follows."
      case _ => "Human cancelled this decision path. Repository state and history remain; the Phase is not completed."
    })
  private def _text(value: String) = value != null && value.trim.nonEmpty && !value.contains('\u0000')
  private def _uncertain[A](reason: String): Consequence[A] =
    org.goldenport.cncf.datastore.DataStoreConditionalTransitionFailure.transactionIndeterminate(reason)
}
