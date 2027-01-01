package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.Consequence
import org.goldenport.ConsequenceT
import org.goldenport.cncf.action.{ActionCall, CommandAction, CommandExecutionMode, ProcedureActionCall}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.{OperationRequest, OperationResponse}
import org.goldenport.protocol.spec as spec
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.SmWorkflowComponent
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseNativeRun as F
import GoalPhaseOrderedProgression as O
import GoalPhaseOrderedHumanDecision as H
import GoalPhasePlanRevision as R
import GoalPhaseDocumentSource as D
import GoalPhaseNativeCandidateBoundary as B
import RepositorySyncManagedGitObservation as G

/** New Human direction for future work, separately from the unanswered old
  * question. All effects belong to the owning native guarded transaction.
  * @since   Oct. 20, 2026
  *  version Oct. 28, 2026
  *  version Nov. 19, 2026
  * @version Dec. 27, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseRemainingPlanAdoption {
  val purpose = "goal-phase-remaining-plan-adoption"
  val describeOperation = "describeGoalPhaseRemainingPlan"
  val adoptionOperation = "adoptGoalPhaseRemainingPlan"
  val heldPhaseDeferralCause = "ordered-held-phase-acceptance-deferral:"
  private val _held_message = "Adopt only the described Phase acceptance deferral on the held repair. " +
    "The held issue and its original review stay retained, and the renewed repair window stays at zero. " +
    "Separate ordinary Advance can issue a new independent Phase review of the same checked candidate."
  val message = "Adopt only the remaining unaccepted work using an independently admitted actual Human directive, or a covering retained legacy inventory authority source. " +
    "The original unanswered question is retained as superseded-by-adoption, without an answer. " +
    "Accepted Steps, commits, reviews, base and repair history remain. Review condition adoption adds one required Step condition " +
    "for newly issued and future unaccepted work and consumes one ordinary repair. Current primary-Component inventory adoption " +
    "only appends admitted literal paths to the current Step, preserves all conditions and consumes no repair. " +
    "Ordinary same-purpose inventory-only semantic results use native automatic continuation before Human; this manual contract remains readable for past receipts and actual concerns. No check, Submit, Advance or commit runs here."

  final case class CheckedReview(candidate: O.Snapshot, checksReceipt: String) derives io.circe.Codec.AsObject
  sealed trait InventoryRegistration {
    def sessionId: String
    def stepIdentity: String
    def currentRevision: String
    def proposedRevision: String
  }
  object InventoryRegistration {
    import scala.language.strictEquality

    final case class Single(sessionId: String, stepIdentity: String,
      currentRevision: String, proposedRevision: String, path: String) extends InventoryRegistration {
      def selectC(session: String, step: String, current: O.Plan, proposed: O.Plan): Consequence[Vector[String]] = {
        if (!_matches(this, session, step, current, proposed)) Consequence.success(Vector.empty)
        else _select_paths_c(current, proposed, step, Vector(path), "Current inventory differs from the single registered host path")
      }
    }
    object Single {
      given Encoder.AsObject[Single] = deriveEncoder
    }

    final case class Batch(sessionId: String, stepIdentity: String, currentRevision: String,
      proposedRevision: String, base: O.Snapshot, paths: Vector[String]) extends InventoryRegistration {
      def selectC(session: String, step: String, current: O.Plan, proposed: O.Plan,
        originalBase: O.Snapshot, retainedProposalMatches: Boolean): Consequence[Vector[String]] = {
        if (!_matches(this, session, step, current, proposed) || !O.validSnapshot(originalBase) ||
            base.head != originalBase.head || base.tree != originalBase.tree) Consequence.success(Vector.empty)
        else if (!retainedProposalMatches) F.invalid("Current inventory batch requires its actual retained Plan proposal")
        else _select_paths_c(current, proposed, step, paths, "Current inventory differs from the registered ordered host paths")
      }
    }
    object Batch {
      given Encoder.AsObject[Batch] = deriveEncoder
    }

    def apply(sessionId: String, stepIdentity: String, currentRevision: String, proposedRevision: String,
      path: String): Single = Single(sessionId, stepIdentity, currentRevision, proposedRevision, path)

    private val _binding_fields = Set("sessionId", "stepIdentity", "currentRevision", "proposedRevision")
    private val _single_decoder: Decoder[Single] = deriveDecoder
    private val _batch_decoder: Decoder[Batch] = deriveDecoder

    given Encoder[InventoryRegistration] = Encoder.instance {
      case value: Single => value.asJson
      case value: Batch => value.asJson
    }
    given Decoder[InventoryRegistration] = Decoder.instance { cursor =>
      val fields = cursor.value.asObject.map(_.keys.toSet)
      if (fields.contains(_binding_fields + "path")) {
        _single_decoder(cursor).flatMap { value =>
          if (_valid_binding(value) && _literal_inventory_path(value.path)) Right(value)
          else Left(DecodingFailure("Current inventory single-path registration is invalid", cursor.history))
        }
      } else if (fields.contains(_binding_fields ++ Set("base", "paths")) &&
          cursor.downField("base").focus.flatMap(_.asObject).exists(_.keys.toSet == Set("head", "tree"))) {
        _batch_decoder(cursor).flatMap { value =>
          if (_valid_binding(value) && O.validSnapshot(value.base) && value.paths.nonEmpty &&
              value.paths.size <= 256 && value.paths.distinct == value.paths &&
              value.paths.forall(_literal_inventory_path)) Right(value)
          else Left(DecodingFailure("Current inventory batch registration is invalid", cursor.history))
        }
      } else Left(DecodingFailure("Current inventory registration requires exactly the single-path or batch fields", cursor.history))
    }

    def projectC(registration: InventoryRegistration, source: H.Source, supplied: R.Proposal): Consequence[Vector[String]] =
      resolveRetainedInventoryC(source, supplied).flatMap { selected =>
        val controller = source.controller
        val session = source.from.identity.value
        val step = controller.step.identity
        val plan = selected.map(_.plan).getOrElse(supplied.plan)
        registration match {
          case value: Single => value.selectC(session, step, controller.plan, plan)
          case value: Batch =>
            val retained = selected.nonEmpty || (supplied.plan.revision != controller.plan.revision &&
              source.result.result.value.planRevision.exists(_.equals(supplied)))
            value.selectC(session, step, controller.plan, plan, controller.base, retained)
        }
      }

    private def _valid_binding(value: InventoryRegistration): Boolean =
      Vector(value.sessionId, value.stepIdentity, value.currentRevision, value.proposedRevision).forall(_exact)

    private def _matches(value: InventoryRegistration, session: String, step: String,
      current: O.Plan, proposed: O.Plan): Boolean =
      session == value.sessionId && step == value.stepIdentity &&
        current.revision == value.currentRevision && proposed.revision == value.proposedRevision

    private def _select_paths_c(current: O.Plan, proposed: O.Plan, step: String, paths: Vector[String],
      mismatch: String): Consequence[Vector[String]] =
      O.currentInventoryPathsC(current, proposed.copy(effectiveAcceptance = current.effectiveAcceptance), step).flatMap { added =>
        if (added == paths) Consequence.success(added) else F.invalid(mismatch)
      }
  }

  final case class CurrentInventoryTarget(componentInstance: String, stepIdentity: String,
    appendedPaths: Vector[String], candidatePaths: Vector[String], review: Option[CheckedReview] = None)
  object CurrentInventoryTarget {
    given Encoder[CurrentInventoryTarget] = deriveEncoder[CurrentInventoryTarget].mapJsonObject(fields =>
      if (fields("review").contains(Json.Null)) fields.remove("review") else fields)
    private val _decoder: Decoder[CurrentInventoryTarget] = deriveDecoder
    given Decoder[CurrentInventoryTarget] = Decoder.instance(cursor => _decoder(cursor).flatMap(value =>
      if (_valid_inventory_target(value) && cursor.value.asObject.exists(_.keys.toSet ==
          (Set("componentInstance", "stepIdentity", "appendedPaths", "candidatePaths") ++ value.review.map(_ => "review"))) &&
          value.review.forall(r => cursor.downField("review").focus.contains(r.asJson))) Right(value)
      else Left(DecodingFailure("Current inventory target is incomplete", cursor.history))))
  }

  final case class ReviewRepairTarget(issueIdentity: String, conditionIdentity: String,
    candidate: O.Snapshot, checksReceipt: String)
  object ReviewRepairTarget {
    given Encoder[ReviewRepairTarget] = deriveEncoder
    private val _decoder: Decoder[ReviewRepairTarget] = deriveDecoder
    given Decoder[ReviewRepairTarget] = Decoder.instance(cursor => _decoder(cursor).flatMap(value =>
      if (_valid_review_target(value) && cursor.value.asObject.exists(_.keys.toSet ==
          Set("issueIdentity", "conditionIdentity", "candidate", "checksReceipt"))) Right(value)
      else Left(DecodingFailure("Review repair target is incomplete", cursor.history))))
  }

  final case class Target(sessionId: String, questionIdentity: String, sourceRevision: String, pendingRevision: String,
    plan: O.Plan, base: O.Snapshot, completed: Vector[O.ClosedStep], generation: Long,
    repairProgress: GoalPhaseRepairProgress.Snapshot, requestingResult: ContextReference, captured: R.Captured,
    reviewRepair: Option[ReviewRepairTarget] = None, currentInventory: Option[CurrentInventoryTarget] = None)
  object Target {
    given Encoder[Target] = deriveEncoder[Target].mapJson(_.mapObject(fields =>
      Vector("reviewRepair", "currentInventory").foldLeft(fields)((saved, key) =>
        if (saved(key).exists(_.isNull)) saved.remove(key) else saved)))
    private val _decoder: Decoder[Target] = deriveDecoder
    given Decoder[Target] = Decoder.instance { cursor =>
      if (Vector("reviewRepair", "currentInventory").exists(key => cursor.downField(key).focus.exists(_.isNull)))
        Left(DecodingFailure("Remaining Plan metadata must be omitted or a valid target", cursor.history))
      else _decoder(cursor).flatMap(value => if (_validate_target_c(value).isSuccess) Right(value)
        else Left(DecodingFailure("Remaining Plan target is invalid", cursor.history)))
    }
  }
  final case class Payload(target: Target, directive: ContextReference, participant: String, rationale: String,
    inventoryAuthority: Option[GoalPhaseInventoryAuthority.Boundary] = None)
  final case class Selected(controller: O.State, record: InstanceRecord, documents: Option[D.Bound],
    decisionContext: Option[GoalPhaseNativeWork.DecisionContext] = None,
    dependencySourceDirection: Option[GoalPhaseDependencySourceRevision.Direction] = None,
    currentinventory: Option[CurrentInventoryTarget] = None)
  trait EvidencePort {
    def admitC(core: ActionCall.Core, reference: ContextReference, binding: Json): Consequence[Unit]
    def deferralRecordStorage: Option[(String, org.goldenport.cncf.datastore.DataStore.CollectionId)] = None
    def inventoryAuthorityC(core: ActionCall.Core, reference: ContextReference): Consequence[Option[GoalPhaseInventoryAuthority.Boundary]] =
      Consequence.success(None)
  }
  final case class Installation(evidence: EvidencePort) {
    def validateC: Consequence[Unit] = if (evidence != null) Consequence.unit
      else F.invalid("remaining Plan adoption requires an independent Human directive provider")
  }

  def targetRecord(value: Target): Record = GoalPhaseNativeMetadata.record(value.asJson)
  def targetC(value: Record): Consequence[Target] = if (value == null) F.invalid("remaining Plan target is absent")
    else value.toJsonStringC.flatMap(text => io.circe.parser.parse(text).left.map(_.message)
      .flatMap(GoalPhaseNativeMetadata.normalizePublicJson).flatMap(_.as[Target].left.map(_.message))
      .fold(F.invalid(_), Consequence.success))

  def bindingC(component: String, target: Target, rationale: String, participant: String,
    reference: ContextReference): Consequence[Json] = for {
    _ <- if (_exact(component) && target != null && _text(rationale) && _exact(participant) &&
        reference != null && _exact(reference.identity) && _exact(reference.revision)) Consequence.unit
      else F.invalid("remaining Plan directive requires its actual target, participant, reference and rationale")
    _ <- _validate_target_c(target)
    _ <- if (target.currentInventory.forall(_.componentInstance == component)) Consequence.unit
      else F.invalid("Current inventory directive crosses its actual Component instance")
  } yield Json.obj("componentInstance" -> Json.fromString(component), "remainingPlanAdoption" -> Json.obj(
    "target" -> target.asJson, "directive" -> Json.obj("rationale" -> Json.fromString(rationale),
      "participant" -> Json.fromString(participant), "reference" -> Json.obj(
        "identity" -> Json.fromString(reference.identity), "revision" -> Json.fromString(reference.revision)))))

  def selectBinding(value: Json): Either[String, Json] =
    if (Option(value).exists(GoalPhaseStructuralReplan.matchesBinding))
      GoalPhaseStructuralReplan.selectBinding(value)
    else if (Option(value).exists(GoalPhaseStepDeferral.matchesBinding))
      GoalPhaseStepDeferral.selectBinding(value)
    else if (Option(value).exists(_.hcursor.downField("remainingPlanAdoption").downField("target").downField("schemaVersion").succeeded))
      GoalPhaseRepairInventoryContinuation.selectBinding(value)
    else for {
    supplied <- Option(value).toRight("remaining Plan directive binding is absent")
    component <- supplied.hcursor.get[String]("componentInstance").left.map(_.message)
    target <- supplied.hcursor.downField("remainingPlanAdoption").get[Target]("target").left.map(_.message)
    directive = supplied.hcursor.downField("remainingPlanAdoption").downField("directive")
    rationale <- directive.get[String]("rationale").left.map(_.message)
    participant <- directive.get[String]("participant").left.map(_.message)
    identity <- directive.downField("reference").get[String]("identity").left.map(_.message)
    revision <- directive.downField("reference").get[String]("revision").left.map(_.message)
    binding <- bindingC(component, target, rationale, participant, ContextReference(identity, revision))
      .map[Either[String, Json]](Right(_)).fold(error => Left(error.toString), result => result)
  } yield binding

  private[admission] val codec: WorkflowResultJsonV1.PayloadCodec[Payload] = new WorkflowResultJsonV1.PayloadCodec[Payload] {
    val typeIdentity = "GoalPhaseRemainingPlanAdoption"
    def encode(value: Payload): Json = value.asJson.mapObject(fields =>
      if (value.inventoryAuthority.isEmpty) fields.remove("inventoryAuthority") else fields)
    def decode(value: Json): Either[String, Payload] = for {
      supplied <- Option(value).toRight("remaining Plan adoption is absent")
      payload <- supplied.as[Payload].left.map(_.message)
      _ <- Either.cond(!supplied.hcursor.downField("inventoryAuthority").focus.contains(Json.Null),
        (), "Inventory authority must be omitted or explicit")
      _ <- Either.cond(payload != null && payload.target != null && payload.directive != null &&
        _exact(payload.directive.identity) && _exact(payload.directive.revision) && _exact(payload.participant) && _text(payload.rationale),
        (), "remaining Plan adoption is incomplete")
      _ <- _validate_target_c(payload.target).map[Either[String, Unit]](_ => Right(())).fold(error => Left(error.toString), result => result)
      _ <- Either.cond(payload.inventoryAuthority != null && payload.inventoryAuthority.forall(GoalPhaseInventoryAuthority.valid),
        (), "Retained inventory authority is invalid")
    } yield payload
  }

  def describeC(source: H.Source, d: F.Declaration, core: ActionCall.Core, proposal: Record):
      Consequence[V.GoalPhaseRemainingPlanDescriptionResult] = for {
    target <- if (source.controller.awaitingHeldPhaseDeferral) _held_target_c(source, proposal)
      else _target_c(source, d, core, proposal)
  } yield V.GoalPhaseRemainingPlanDescriptionResult(source.from.identity.value, "adoption-required", message,
    core.component.get.core.instanceId.canonicalKey, targetRecord(target), adoptionOperation).copy(message =
      target.reviewRepair.fold(if (source.controller.awaitingHeldPhaseDeferral) _held_message else message) { review =>
        val condition = target.captured.plan.acceptance.get.conditions.find(_.identity == review.conditionIdentity).get
        message + " Saved independent review " + source.result.resultReference.identity + "@" + source.result.resultReference.revision +
          ": " + source.result.result.value.summary + ". Finding " + review.issueIdentity + ": " + source.result.result.value.findings.head +
          ". Adopt required condition " + condition.identity + ": " + condition.description +
          ". scope=step applies to newly issued and future unaccepted ImplementStep, RepairStep and ReviewStep work; " +
          "historically accepted work keeps its original contract."
      } + target.currentInventory.fold("") { inventory =>
        " Current Component " + inventory.componentInstance + ", Step " + inventory.stepIdentity +
          "; append " + inventory.appendedPaths.mkString(", ") + ". Candidate staging ordinals: " +
          inventory.candidatePaths.zipWithIndex.map((path, index) => (index + 1).toString + "=" + path).mkString(", ") +
          ". Preserve earlier staging ordinals and completed Step receipts. Commit selection follows the accepted candidate within the adopted scope."
      })

  def adoptC(source: H.Source, d: F.Declaration, core: ActionCall.Core, input: V.GoalPhaseRemainingPlanAdoptionInput):
      Consequence[V.GoalPhaseRemainingPlanAdoptionResult] = for {
    supplied <- targetC(input.target)
    held = source.controller.awaitingHeldPhaseDeferral
    actual <- if (held) _held_target_c(source, input.proposal) else _target_c(source, d, core, input.proposal)
    _ <- if (input.sessionId == actual.sessionId && supplied == actual) Consequence.unit
      else F.invalid("remaining Plan adoption crosses its exact described target or captured contract")
    installation <- d.remainingPlanAdoption.map(Consequence.success).getOrElse(
      Consequence.securityPermissionDenied("remaining Plan adoption has no independent Human directive provider"))
    _ <- installation.validateC
    reference = ContextReference(input.reference.identity, input.reference.revision)
    binding <- bindingC(core.component.get.core.instanceId.canonicalKey, actual, input.rationale,
      source.session.participantIdentity, reference)
    authority <- if (actual.currentInventory.nonEmpty) installation.evidence.inventoryAuthorityC(core, reference)
      else Consequence.success(Option.empty[GoalPhaseInventoryAuthority.Boundary])
    _ <- authority match {
      case Some(value) => for {
        _ <- if (source.result.result.value.dependencyProposal.isEmpty &&
          source.result.result.value.planRevision.contains(actual.captured.proposal) &&
          _inventory_authority_eligible(source, actual.captured)) Consequence.unit
          else F.invalid("Retained authority may supersede only its actual inventory-only Plan question; an uncovered business decision remains Human-owned")
        _ <- GoalPhaseInventoryAuthority.coversC(value, actual,
          core.component.get.core.instanceId.canonicalKey, source.session.participantIdentity)
      } yield ()
      case None => installation.evidence.admitC(core, reference, binding)
    }
    state <- _adopted_c(source, actual, reference.identity, input.rationale)
    _ <- GoalPhaseGitPlanAdmission.admitC(d, core, Some(source.controller.plan), state.plan,
      source.controller.candidateBase.head)
    payload = TypedValue(codec.typeIdentity, Payload(actual, reference, source.session.participantIdentity, input.rationale, authority))
    _ <- if (held) for {
      _ <- if (source.from == source.session.current && domain.statemachine.GoalPhaseRunLifecycle.permits(
        "Decision", "held-phase-acceptance-deferral-adopted", "PhaseReview")) Consequence.unit
      else F.invalid("held Phase deferral is no longer current or its transition is unavailable")
      adapter <- source.session.storage.bindMechanicalC(F.advanceOperation, codec)
      _ <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _held_reference(source), source.from,
        source.from.revision, _held_history(source), payload),
        ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
    } yield () else for {
      pending <- _pending_c(source)
      adapter <- source.session.storage.bindDecisionSupersessionC(H.completionOperation, H.inputCodec, codec)
      _ <- adapter.executeC(H.identity(source), pending.revision, pending,
        F.history(pending, "phase." + state.stage.toString, reference.identity), payload)(using core.executionContext)
    } yield ()
  } yield V.GoalPhaseRemainingPlanAdoptionResult(input.sessionId, true, "remaining-plan-adopted",
    if (held) _held_message else message)

  private def _held_reference(source: H.Source): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(source.from.identity.value + ":" + heldPhaseDeferralCause + source.from.revision.value, "1")

  private def _held_history(source: H.Source): HistoryEntry =
    F.history(source.from, "phase.PhaseReview", heldPhaseDeferralCause + source.from.revision.value)

  private[admission] def retainedHeldC(source: H.Source, core: ActionCall.Core): Consequence[Selected] = for {
    adapter <- source.session.storage.bindMechanicalC(F.advanceOperation, codec)
    retained <- adapter.loadRetainedC(_held_reference(source))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(F.invalid("held Phase deferral has no actual retained direction")))
    payload = retained.receipt.payload.value
    actual <- _held_target_from_proposal_c(source, payload.target.captured.proposal)
    _ <- if (actual == payload.target && payload.participant == source.session.participantIdentity &&
        payload.inventoryAuthority.isEmpty) Consequence.unit
      else F.invalid("held Phase deferral crosses its original frontier, proposal or participant")
    state <- _adopted_c(source, actual, payload.directive.identity, payload.rationale)
    expected <- source.from.appendC(source.from.revision, _held_history(source))
    record <- GoalPhaseNativeHistory.prefixC(source.session.current, expected.revision)
    _ <- if (retained.receipt.next == expected && record == expected) Consequence.unit
      else F.invalid("held Phase deferral crosses its actual retained successor")
  } yield Selected(state, record, source.documents)

  private def _held_target_c(source: H.Source, raw: Record): Consequence[Target] =
    R.fromPublicProposalC(Some(raw)).flatMap(_.map(_held_target_from_proposal_c(source, _))
      .getOrElse(F.invalid("held Phase acceptance deferral proposal is absent")))

  private def _held_target_from_proposal_c(source: H.Source, proposal: R.Proposal): Consequence[Target] = for {
    _ <- if (source.controller.awaitingHeldPhaseDeferral && source.from.suspension.isEmpty &&
        source.input.instanceIdentity == source.from.identity.value && source.input.selectedPlan == source.controller.plan &&
        source.input.completed == source.controller.completed && source.input.originalBase == source.controller.base &&
        source.input.candidate == source.controller.candidate && source.input.checksReceipt == source.controller.checksReceipt &&
        source.input.generation == source.controller.generation) Consequence.unit
      else F.invalid("Phase deferral requires the current held repair and its original checked independent review")
    captured <- R.capturePhaseAcceptanceDeferralC(source.controller, proposal, source.documents, source.deferralPredecessorsC)
    _ <- R.validatePhaseAcceptanceDeferralSourceC(source.input, source.result.result.value, captured, fromHeldRepair = true)
    revision = source.from.revision.value.toString
    target = Target(source.from.identity.value, source.from.causation.value, revision, revision,
      source.controller.plan, source.controller.base, source.controller.completed, source.controller.generation,
      GoalPhaseRepairProgress.snapshot(source.controller), source.result.resultReference, captured)
    _ <- _validate_target_c(target)
  } yield target

  /** Only persisted business input resumes the history walker; no directive is
    * recreated, and a retained receipt confers no additional write authority.
    */
  def retainedC(source: H.Source, core: ActionCall.Core,
    declaration: Option[F.Declaration] = None): Consequence[Option[Selected]] = for {
    adapter <- source.session.storage.bindDecisionSupersessionC(H.completionOperation, H.inputCodec,
      GoalPhaseLegacyPurposeRepairContinuation.storageCodec)
    retained <- adapter.loadRetainedC(H.identity(source), source.session.current.identity)(using core.executionContext)
    selected <- retained match {
      case None => Consequence.success(Option.empty[Selected])
      case Some(value) => value.receipt.payload match {
        case GoalPhaseLegacyPurposeRepairContinuation.ExistingRemainingPlan(payload) =>
          reconstructC(source, payload, value.receipt.sourceRevision, value.receipt.nextRevision).map(Some(_))
        case GoalPhaseLegacyPurposeRepairContinuation.LegacyPurposeRepair(payload) =>
          GoalPhaseLegacyPurposeRepairContinuation.reconstructC(source, core, payload,
            value.receipt.sourceRevision, value.receipt.nextRevision).map(Some(_))
        case GoalPhaseLegacyPurposeRepairContinuation.ReleaseRepair(payload) =>
          declaration.map(Consequence.success).getOrElse(F.invalid("Release disposition reconstruction requires the actual host declaration"))
            .flatMap(d => GoalPhaseReleaseRepairContinuation.reconstructC(source, d, core, payload,
              value.receipt.sourceRevision, value.receipt.nextRevision)).map(Some(_))
        case GoalPhaseLegacyPurposeRepairContinuation.DependencySourceRevision(payload) =>
          declaration.map(Consequence.success).getOrElse(F.invalid("Dependency source direction reconstruction requires the actual host declaration"))
            .flatMap(d => GoalPhaseDependencySourceRevision.reconstructC(source, d, core, payload,
              value.receipt.sourceRevision, value.receipt.nextRevision)).map(Some(_))
      }
    }
  } yield selected

  private[admission] def reconstructC(source: H.Source, payload: Payload, sourceRevision: InstanceRevision,
    nextRevision: InstanceRevision): Consequence[Selected] = for {
        target <- Consequence.success(payload.target)
        _ <- _validate_target_c(target)
        pending <- GoalPhaseNativeHistory.prefixC(source.session.current, sourceRevision)
        _ <- if (_matches(source, target, pending) && payload.participant == source.session.participantIdentity)
          Consequence.unit else F.invalid("retained remaining Plan adoption crosses its original actual source")
        _ <- payload.inventoryAuthority.fold(Consequence.unit)(value => GoalPhaseInventoryAuthority.coversC(value,
          target, target.currentInventory.map(_.componentInstance).getOrElse(""), payload.participant))
        _ <- if (payload.inventoryAuthority.isEmpty || (source.result.result.value.dependencyProposal.isEmpty &&
          source.result.result.value.planRevision.contains(target.captured.proposal) &&
          _inventory_authority_eligible(source, target.captured))) Consequence.unit
          else F.invalid("Retained authority cannot supersede a genuine uncovered decision")
        _ <- if (target.captured.inventoryRevisionSource.isEmpty) Consequence.unit else for {
          selected <- resolveRetainedInventoryC(source, target.captured.proposal)
          _ <- if (selected.contains(target.captured)) Consequence.unit
            else F.invalid("retained inventory crosses its source-assigned Plan")
        } yield ()
        _ <- validateDocumentsC(source.controller, target.captured, source.documents)
        _ <- if (target.currentInventory.isEmpty || target.captured.documents == source.documents) Consequence.unit
          else F.invalid("Current inventory adoption cannot revise document acceptance")
        _ <- target.currentInventory match {
          case Some(inventory) => _checked_review_c(source).flatMap { actual =>
            if (actual == inventory.review) Consequence.unit
            else F.invalid("Retained current inventory crosses its actual Review candidate or checks")
          }
          case None => _review_target_c(source, target.captured.plan).flatMap { review =>
            if (review == target.reviewRepair) Consequence.unit
            else F.invalid("retained remaining Plan adoption crosses its actual Review issue, condition, candidate or checks")
          }
        }
        state <- _adopted_c(source, target, payload.directive.identity, payload.rationale)
        next <- GoalPhaseNativeHistory.completionC(source.session.current, pending, payload.directive, state.stage.toString)
        _ <- if (next.revision == nextRevision && nextRevision == sourceRevision.next) Consequence.unit
          else F.invalid("retained remaining Plan adoption crosses its actual native receipt revisions")
  } yield Selected(state, next, target.captured.documents, currentinventory = target.currentInventory)

  /** Pure projection only. The caller must authenticate the retained adoption
    * before using this finite vector to restore a standard runtime binding. */
  private[admission] def currentInventoryPathsC(target: CurrentInventoryTarget, candidatePaths: Vector[String],
    componentInstance: String): Consequence[Vector[String]] = for {
    _ <- if (_valid_inventory_target(target) && _exact(componentInstance) &&
        target.componentInstance == componentInstance && candidatePaths != null &&
        candidatePaths.distinct == candidatePaths && candidatePaths.forall(_literal_inventory_path)) Consequence.unit
      else F.invalid("Current inventory projection requires exact Component identity and literal unique candidate paths")
    paths <- if (target.candidatePaths.startsWith(candidatePaths)) Consequence.success(target.candidatePaths)
      else if (candidatePaths.startsWith(target.candidatePaths)) Consequence.success(candidatePaths)
      else F.invalid("Current inventory projection crosses the recorded ordered candidate prefix")
  } yield paths

  private[admission] def projectReviewInventoryC(source: H.Source, proposed: O.Plan): Consequence[Vector[String]] = for {
    review <- _checked_review_c(source)
    _ <- if (review.nonEmpty) Consequence.unit else F.invalid("Review inventory requires its checked current Step")
    captured = proposed.copy(effectiveAcceptance = source.controller.plan.effectiveAcceptance)
    _ <- _inventory_state_c(source, captured, "review-inventory-projection", checkedreview = true)
    paths <- O.currentInventoryPathsC(source.controller.plan, captured, source.controller.step.identity)
  } yield paths

  private[admission] def resolveRetainedInventoryC(source: H.Source, proposal: R.Proposal): Consequence[Option[R.Captured]] =
    R.captureRetainedInventoryC(source.controller, source.input, source.result.result.value, proposal, source.documents).flatMap {
      case Some(captured) => R.validateInventoryFrontierC(captured, source.from.identity.value,
        source.from.revision.value.toString, source.reopenedPlanning.flatMap(_.planRevision)).map(_ => Some(captured))
      case None => Consequence.success(None)
    }

  private def _inventory_authority_eligible(source: H.Source, captured: R.Captured): Boolean =
    captured.inventoryRevisionSource.isEmpty ||
      GoalPhaseCurrentInventoryContinuation.pureProposal(source.controller, source.input, source.result.result.value)

  private def _target_c(source: H.Source, d: F.Declaration, core: ActionCall.Core, raw: Record): Consequence[Target] = for {
    pending <- _pending_c(source)
    proposal <- R.fromPublicProposalC(Some(raw)).flatMap(_.map(Consequence.success).getOrElse(F.invalid("remaining Plan proposal is absent")))
    retained <- resolveRetainedInventoryC(source, proposal)
    inventorychange = proposal.plan.steps.map(_.ownedPaths) != source.controller.plan.steps.map(_.ownedPaths)
    plan <- if (retained.nonEmpty) Consequence.success(retained.get.plan)
    else if (inventorychange)
      Consequence.success(proposal.plan.copy(effectiveAcceptance = source.controller.plan.effectiveAcceptance))
    else if (source.controller.decisionSource.contains(O.Stage.Review)) for {
      condition <- O.reviewRepairConditionC(source.controller.plan, proposal.plan)
      // This explicit saved capture deliberately does not recapture current host
      // defaults. Every old effective condition, including its source, survives.
    } yield proposal.plan.copy(effectiveAcceptance = source.controller.plan.effectiveAcceptance.map(boundary =>
      boundary.copy(conditions = boundary.conditions :+ GoalPhaseAcceptanceBoundary.EffectiveCondition(
        condition.identity, condition.scope, condition.required, condition.description, "adopted"))))
      else GoalPhaseAcceptanceBoundary.captureC(d.projectAcceptance, proposal.plan)
    documents <- if (inventorychange && source.controller.decisionSource.contains(O.Stage.Review))
      Consequence.success(source.documents)
    else source.documents match {
      case None => Consequence.success(Option.empty[D.Bound])
      case Some(previous) => D.loadForCallC(previous.source, core).flatMap { imported =>
        if (imported.plan == retained.map(_.proposal.plan).getOrElse(proposal.plan))
          Consequence.success(Some(D.Bound(previous.source, imported.bindings, imported.items)))
        else F.invalid("remaining Plan proposal differs from the actual selected document Plan")
      }
    }
    captured = retained.fold(R.Captured(proposal, plan, documents))(_.copy(documents = documents))
    _ <- validateDocumentsC(source.controller, captured, source.documents)
    review <- if (inventorychange) Consequence.success(Option.empty[ReviewRepairTarget]) else _review_target_c(source, plan)
    inventory <- if (!inventorychange)
      Consequence.success(Option.empty[CurrentInventoryTarget]) else for {
      _ <- if (source.controller.cursor == source.controller.completed.size && source.controller.cursor < plan.steps.size &&
          review.isEmpty && d.input.repositoryIdentity == source.controller.plan.repository)
        Consequence.unit else F.invalid("Current inventory requires the actual current Step and same host repository")
      step = source.controller.plan.steps(source.controller.cursor).identity
      added <- O.currentInventoryPathsC(source.controller.plan, plan, step)
      checked <- _checked_review_c(source)
      _ <- checked.fold(Consequence.unit)(value => _review_candidate_current_c(source, d, core, value))
      metadata = CurrentInventoryTarget(core.component.get.core.instanceId.canonicalKey, step, added, d.candidatePaths, checked)
      _ <- if (_valid_inventory_target(metadata)) Consequence.unit
        else F.invalid("Every appended current inventory path must appear in the finite literal candidate-path projection")
    } yield Some(metadata)
    target = Target(source.from.identity.value, H.identity(source).value, source.from.revision.value.toString,
      pending.revision.value.toString, source.controller.plan, source.controller.base, source.controller.completed,
      source.controller.generation, GoalPhaseRepairProgress.snapshot(source.controller), source.result.resultReference, captured, review, inventory)
    _ <- _validate_target_c(target)
    _ <- _adopted_c(source, target, "description-eligibility", "Read-only description eligibility")
    _ <- if (inventory.isEmpty || captured.documents == source.documents) Consequence.unit
      else F.invalid("Current inventory adoption cannot revise document acceptance")
    _ <- plan.steps.drop(source.controller.cursor).foldLeft(Consequence.unit) { (prior, step) =>
      prior.flatMap(_ => GoalPhaseNativeValidation.selectedChecksC(d, plan, Some(step.identity)).map(_ => ()))
    }
    questions <- source.session.storage.bindDecisionC(H.completionOperation, H.inputCodec)
    issued <- questions.loadC(H.identity(source))(using core.executionContext)
    _ <- if (issued.nonEmpty) Consequence.unit else F.invalid("remaining Plan adoption requires its actual issued unanswered question")
  } yield target

  private def _adopted_c(source: H.Source, target: Target, evidence: String, rationale: String): Consequence[O.State] =
    (target.reviewRepair, target.currentInventory) match {
      case (None, None) if target.captured.revisionScope.contains(R.phaseAcceptanceDeferralScope) &&
          source.controller.awaitingHeldPhaseDeferral =>
        R.adoptedC(source.controller, target.captured, evidence, source.deferralPredecessorsC)
      case (None, Some(inventory)) =>
        _inventory_state_c(source, target.captured.plan, evidence, inventory.review.nonEmpty)
      case (Some(_), None) if source.controller.decisionSource.contains(O.Stage.Review) =>
        val result = source.result.result.value
        source.controller.adoptRemainingReviewRevisionC(target.captured.plan, evidence,
          O.RepairDirective(_single_line(result.summary + " / Human remaining Plan direction: " + rationale), result.findings))
      case (None, None) if !source.controller.decisionSource.contains(O.Stage.Review) =>
        source.controller.adoptRemainingRevisionC(target.captured.plan, evidence)
      case _ => F.invalid("remaining Plan adoption requires Review repair metadata exactly on the Review branch")
    }

  private def _inventory_state_c(source: H.Source, plan: O.Plan, evidence: String,
    checkedreview: Boolean): Consequence[O.State] = for {
    state <- source.controller.adoptCurrentInventoryRevisionC(plan, evidence, fromCheckedReview = checkedreview)
    _ <- if (checkedreview) GoalPhaseStrategy.validateBindingC(
      GoalPhaseStrategy.Binding(source.from.identity.value, state.plan, state.base)) else Consequence.unit
  } yield state

  private def _checked_review_c(source: H.Source): Consequence[Option[CheckedReview]] =
    if (!source.controller.decisionSource.contains(O.Stage.Review)) Consequence.success(None)
    else {
      val state = source.controller
      val input = source.input
      val result = source.result.result.value
      if (source.sourceHistoryRecovery.isEmpty && source.developmentReconstruction.isEmpty &&
          input.instanceIdentity == source.from.identity.value && input.kind == "ReviewStep" &&
          source.result.result.typeIdentity == GoalPhaseNativeWork.resultCodec.typeIdentity &&
          state.plan.steps.lift(state.cursor).exists(step => input.stepIdentity.contains(step.identity)) &&
          input.selectedPlan == state.plan && input.originalBase == state.base && input.completed == state.completed &&
          input.generation == state.generation && input.candidate == state.candidate && input.checksReceipt == state.checksReceipt &&
          input.candidate.nonEmpty && input.checksReceipt.exists(_exact) && input.review.nonEmpty && input.checkFailure.isEmpty &&
          source.candidate.exists(saved => saved.record.identity == source.from.identity &&
            saved.payload.candidate == state.candidate && input.stepIdentity.contains(saved.payload.step) &&
            GoalPhaseQualification.noConsumption(saved.payload) && saved.payload.committedWork.isEmpty) &&
          result.outcome == "decision-needed" && result.findings.nonEmpty && result.findings.forall(_text) &&
          result.planRevision.isEmpty && result.dependencyProposal.isEmpty && result.reviewFollowup.isEmpty)
        GoalPhaseAcceptanceBoundary.admitC(state.plan, input.kind, result)
          .map(_ => Some(CheckedReview(input.candidate.get, input.checksReceipt.get)))
      else F.invalid("Review inventory requires its actual current independent decision-needed review, candidate and successful checks")
    }

  private def _review_candidate_current_c(source: H.Source, d: F.Declaration, core: ActionCall.Core,
    review: CheckedReview): Consequence[Unit] = for {
    saved <- source.candidate.map(Consequence.success).getOrElse(F.invalid("Review inventory candidate is absent"))
    root <- G.rootC(core)
    actual <- G.observeC(core)
    index <- G.indexTreeC(core)
    _ <- if (root == d.target.root.toString && actual.branch == d.target.localBranch &&
        actual.head == review.candidate.head && index == review.candidate.tree &&
        B.scopedDirty(actual.dirty, saved.payload.stagedPaths, staged = true)) Consequence.unit
      else F.invalid("Review inventory crosses the actual reviewed worktree candidate")
  } yield ()

  /** Uses the current reconstructed ledger supplied by the walker, rather than
    * the issue set captured before this independent review produced its finding.
    */
  private[admission] def reviewRepairTargetC(controller: O.State, input: GoalPhaseNativeWork.Request,
    result: GoalPhaseNativeWork.Result, reference: ContextReference, proposed: O.Plan): Consequence[ReviewRepairTarget] = for {
    _ <- if (controller != null && input != null && result != null && reference != null &&
        _exact(reference.identity) && _exact(reference.revision) && input.kind == "ReviewStep" &&
        controller.stage == O.Stage.Decision && controller.decisionSource.contains(O.Stage.Review) &&
        controller.cursor < controller.plan.steps.size && input.stepIdentity.contains(controller.plan.steps(controller.cursor).identity) &&
        input.selectedPlan == controller.plan && input.originalBase == controller.base && input.completed == controller.completed &&
        input.generation == controller.generation && input.candidate == controller.candidate &&
        input.checksReceipt == controller.checksReceipt && input.candidate.nonEmpty && input.checksReceipt.exists(_exact) &&
        input.review.exists(_ != null) && input.checkFailure.isEmpty &&
        result.outcome == "decision-needed" && _text(result.summary) && result.findings != null &&
        result.findings.size == 1 && result.findings.forall(_text) && result.planRevision.isEmpty &&
        result.dependencyProposal.isEmpty) Consequence.unit
      else F.invalid("Review continuation requires its actual current issued ReviewStep and single decision-needed finding")
    _ <- GoalPhaseAcceptanceBoundary.admitC(controller.plan, input.kind, result)
    _ <- GoalPhaseFixIssues.validateOptionC(input.issues)
    condition <- O.reviewRepairConditionC(controller.plan, proposed.copy(effectiveAcceptance = None))
    matching = input.issues.toVector.flatMap(_.issues).filter(issue =>
      issue.source == "REVIEW" && issue.status == "OPEN" && issue.repository == controller.plan.repository &&
        input.stepIdentity.contains(issue.step) && issue.evidenceReference == reference.identity &&
        issue.summary == result.findings.head)
    _ <- if (matching.size == 1) Consequence.unit
      else F.invalid("Review continuation requires exactly one corresponding OPEN actual REVIEW issue")
    target = ReviewRepairTarget(matching.head.identity, condition.identity, input.candidate.get, input.checksReceipt.get)
    _ <- controller.adoptRemainingReviewRevisionC(proposed, "review-target-eligibility",
      O.RepairDirective(_single_line(result.summary), result.findings))
  } yield target

  private def _review_target_c(source: H.Source, proposed: O.Plan): Consequence[Option[ReviewRepairTarget]] =
    if (!source.controller.decisionSource.contains(O.Stage.Review)) Consequence.success(None)
    else for {
      _ <- if (source.sourceHistoryRecovery.isEmpty && source.input.instanceIdentity == source.from.identity.value &&
          source.result.result.typeIdentity == GoalPhaseNativeWork.resultCodec.typeIdentity &&
          source.candidate.exists(saved => saved.payload.candidate == source.controller.candidate &&
            source.input.stepIdentity.contains(saved.payload.step))) Consequence.unit
        else F.invalid("Review continuation crosses its native source, candidate or recovery boundary")
      target <- reviewRepairTargetC(source.controller, source.input, source.result.result.value, source.result.resultReference, proposed)
    } yield Some(target)

  private def _validate_target_c(target: Target): Consequence[Unit] = for {
    _ <- if (target != null && target.reviewRepair != null && target.reviewRepair.forall(_valid_review_target) &&
        target.currentInventory != null && target.currentInventory.forall(_valid_inventory_target) &&
        !(target.reviewRepair.nonEmpty && target.currentInventory.nonEmpty)) Consequence.unit
      else F.invalid("remaining Plan target is incomplete")
    _ <- R.validateCapturedC(target.captured)
    _ <- O.validatePlanC(target.plan)
    _ <- if (!target.captured.revisionScope.contains(R.phaseAcceptanceDeferralScope) ||
        (target.reviewRepair.isEmpty && target.currentInventory.isEmpty && target.sourceRevision == target.pendingRevision &&
          target.repairProgress.automaticCount == 0 && target.repairProgress.ordinaryCount == 0)) Consequence.unit
      else F.invalid("held Phase deferral target must retain the zero-count unsuspended frontier")
    _ <- if (target.currentInventory.nonEmpty ||
        target.plan.steps.map(_.ownedPaths) == target.captured.plan.steps.map(_.ownedPaths)) Consequence.unit
      else F.invalid("A changed current inventory requires its exact typed metadata")
    _ <- target.currentInventory.fold(Consequence.unit) { inventory => for {
      _ <- if (target.completed != null && target.completed.size < target.plan.steps.size &&
          target.plan.steps(target.completed.size).identity == inventory.stepIdentity &&
          target.completed.map(_.step) == target.plan.steps.take(target.completed.size).map(_.identity)) Consequence.unit
        else F.invalid("Current inventory target crosses the immutable completed prefix or current Step")
      added <- O.currentInventoryPathsC(target.plan, target.captured.plan, inventory.stepIdentity)
      _ <- if (added == inventory.appendedPaths) Consequence.unit
        else F.invalid("Current inventory target differs from its exact literal Plan append")
      _ <- if (target.captured.inventoryRevisionSource.isEmpty) Consequence.unit
        else R.validateCapturedScopeC(target.plan, target.completed.size, target.captured)
    } yield () }
    _ <- if (target.captured.inventoryRevisionSource.forall(source => target.currentInventory.nonEmpty &&
        source.sessionId == target.sessionId)) Consequence.unit
      else F.invalid("current inventory revision differs from the target Session or inventory scope")
    _ <- target.reviewRepair.fold(Consequence.unit) { review => for {
      condition <- O.reviewRepairConditionC(target.plan, target.captured.proposal.plan)
      _ <- if (condition.identity == review.conditionIdentity) Consequence.unit
        else F.invalid("Review repair target names a different added condition")
    } yield () }
  } yield ()

  private def _valid_inventory_target(value: CurrentInventoryTarget): Boolean = value != null &&
    _exact(value.componentInstance) && _exact(value.stepIdentity) && value.appendedPaths != null &&
    value.appendedPaths.nonEmpty && value.appendedPaths.size <= 256 &&
    value.appendedPaths.distinct == value.appendedPaths && value.candidatePaths != null &&
    value.candidatePaths.nonEmpty && value.candidatePaths.size <= 256 && value.candidatePaths.distinct == value.candidatePaths &&
    value.candidatePaths.forall(_literal_inventory_path) && value.appendedPaths.forall(value.candidatePaths.contains) &&
    value.review != null && value.review.forall(r => r != null && r.candidate != null && _exact(r.checksReceipt) &&
      Vector(r.candidate.head, r.candidate.tree).forall(oid => oid != null && oid.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")))

  private def _valid_review_target(value: ReviewRepairTarget): Boolean = value != null &&
    value.issueIdentity != null && value.issueIdentity.matches("issue-[1-9][0-9]{0,4}") &&
    value.issueIdentity.stripPrefix("issue-").toInt <= 16384 &&
    value.conditionIdentity != null && value.conditionIdentity.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}") &&
    value.candidate != null && Vector(value.candidate.head, value.candidate.tree).forall(oid =>
      oid != null && oid.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")) && _exact(value.checksReceipt)

  private def _single_line(value: String): String = value.replace('\r', ' ').replace('\n', ' ')

  private def _pending_c(source: H.Source): Consequence[InstanceRecord] = for {
    following <- GoalPhaseNativeHistory.nextC(source.session.current, source.from)
    entry <- following match {
      case Some(value) if value.revision == source.session.current.revision && value.suspension.exists(boundary =>
          boundary.continuationIdentity.value == H.identity(source).value &&
          boundary.completion.value == "goal-phase-ordered-human-completion-v1") => Consequence.success(value)
      case _ => F.invalid("remaining Plan adoption requires the exact current unanswered Human frontier")
    }
    pending <- GoalPhaseNativeHistory.prefixC(source.session.current, entry.revision)
  } yield pending

  private def _matches(source: H.Source, target: Target, pending: InstanceRecord): Boolean = target != null &&
    target.sessionId == source.from.identity.value && target.questionIdentity == H.identity(source).value &&
    target.sourceRevision == source.from.revision.value.toString && target.pendingRevision == pending.revision.value.toString &&
    target.plan == source.controller.plan && target.base == source.controller.base && target.completed == source.controller.completed &&
    target.generation == source.controller.generation && target.repairProgress == GoalPhaseRepairProgress.snapshot(source.controller) &&
    target.requestingResult == source.result.resultReference

  private[admission] def validateDocumentsC(controller: O.State, captured: R.Captured, previous: Option[D.Bound]): Consequence[Unit] = for {
    _ <- R.validateCapturedC(captured)
    _ <- (previous, captured.documents) match {
      case (None, None) => Consequence.unit
      case (Some(prior), Some(selected)) =>
        val editable = prior.bindings.drop(controller.cursor).flatMap(_.items).toSet
        if (prior.source == selected.source && prior.bindings == selected.bindings &&
            prior.items.size == selected.items.size && prior.items.forall(item => selected.items.find(_.identity == item.identity).exists(next =>
              next.checked == item.checked && (if (editable(item.identity) && !item.checked) true else next == item)))) Consequence.unit
        else F.invalid("remaining Plan adoption changes document source, membership, checked flags or accepted item content")
      case _ => F.invalid("remaining Plan adoption changes selected document presence")
    }
  } yield ()

  def operations(port: GoalPhaseNativeWorkContinuation.Port): Vector[spec.OperationDefinition] =
    Vector(new Operation(true, port), new Operation(false, port))
  private final class Operation(describe: Boolean, port: GoalPhaseNativeWorkContinuation.Port) extends spec.OperationDefinition {
    val specification = NativeWorkflowDescriptionMetadata.operation(if (describe)
      SmWorkflowComponent.GoalPhaseServiceService.DescribeGoalPhaseRemainingPlanOperation
      else SmWorkflowComponent.GoalPhaseServiceService.AdoptGoalPhaseRemainingPlanOperation)
    def createOperationRequest(request: Request): Consequence[OperationRequest] =
      if (request == null || !request.service.contains("GoalPhaseService") ||
          request.operation != (if (describe) describeOperation else adoptionOperation)) F.invalid("remaining Plan operation identity differs")
      else if (describe) NativeWorkflowOperationInput.valueC[V.GoalPhaseRemainingPlanDescriptionInput](request, "input")
        .map(value => Action(request, value.sessionId, Some(value), None, port))
      else NativeWorkflowOperationInput.valueC[V.GoalPhaseRemainingPlanAdoptionInput](request, "input").flatMap { value =>
        if (value == null || !_exact(value.sessionId) || value.reference == null || !_exact(value.reference.identity) ||
            !_exact(value.reference.revision) || !_text(value.rationale)) F.invalid("remaining Plan adoption requires actual Human direction")
        else Consequence.success(Action(request, value.sessionId, None, Some(value), port))
      }
  }
  private final case class Action(request: Request, sessionId: String, description: Option[V.GoalPhaseRemainingPlanDescriptionInput],
    adoption: Option[V.GoalPhaseRemainingPlanAdoptionInput], port: GoalPhaseNativeWorkContinuation.Port) extends CommandAction {
    override def commandExecutionMode = CommandExecutionMode.Sync
    def createCall(c: ActionCall.Core): ActionCall = new ProcedureActionCall {
      val core = c
      def execute(): Consequence[OperationResponse] = for {
        context <- NativeWorkflowSessionInput.contextC(core.executionContext, Some(sessionId))
        selected = core.copy(executionContext = context)
        result <- description match {
          case Some(value) => port.describeRemainingPlanC(value, selected).map(NativeWorkflowOperationOutput.response(_))
          case None => port.adoptRemainingPlanC(adoption.get, selected).map(NativeWorkflowOperationOutput.response(_))
        }
      } yield result
    }
  }
  private def _exact(value: String): Boolean = value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)
  private def _literal_inventory_path(path: String): Boolean =
    _exact(path) && RepositorySyncNativeConflictInput.relative(path) && !path.exists(c => "*?[]{}".contains(c))
  private def _text(value: String): Boolean = value != null && value.trim.nonEmpty && !value.contains('\u0000') &&
    java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value)
}
