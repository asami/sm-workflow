package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, DecodingFailure, Encoder, Json}
import io.circe.generic.auto.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import org.goldenport.{Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.processexecution.*
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.{ContinuationIdentity as _, *}
import org.goldenport.cncf.workflow.WorkflowProtocolV1.*
import org.goldenport.record.Record
import org.simplemodeling.textus.smworkflow.value as V
import GoalPhaseDependencySourceRevision as R
import GoalPhaseDependencyValidation as D
import GoalPhaseNativeRun as F
import GoalPhaseNativeWork as S
import GoalPhaseOrderedProgression as O
import GoalPhasePublishedDependencySourceAdoption as P
import GoalPhaseFormalReleaseEvidence as Release
import RepositorySyncManagedGitObservation as G
import WorkflowManagedProcessExecution as E
import GoalPhasePrerequisitePrimaryRepair as A
import GoalPhaseDevelopmentReconstruction as X

/** Committed canonical source selection over the existing source direction API.
  * Native traversal, not these records, supplies historical authority. External
  * publication is provenance; no artifact adoption or publication happens here.
  * @since   Nov.  8, 2026
  * @version Nov. 18, 2026
  * @author  ASAMI, Tomoharu
  */
private[smworkflow] object GoalPhaseCanonicalDependencySourceSuccession {
  val proposalSchema = "sm-workflow.goal-phase-canonical-dependency-source-proposal.v1"
  val applicabilityProposalSchema = "sm-workflow.goal-phase-canonical-dependency-source-proposal.v2"
  val formalReleaseProposalSchema = "sm-workflow.goal-phase-canonical-dependency-source-proposal.v3"
  private val _proposalSchemas = Set(proposalSchema, applicabilityProposalSchema, formalReleaseProposalSchema)
  val causation = "ordered-canonical-dependency-source:"
  val choice = "AdoptCanonicalDependencySourceRevision"
  val pendingChoice = "AdoptCanonicalDependencySourceRevisionAcceptingUnknownEffects"

  final case class WorkerLifecycle(priorWorkerEnded: Boolean, acceptsUnknownExternalEffects: Boolean)
  object WorkerLifecycle {
    given Encoder[WorkerLifecycle] = deriveEncoder
    given Decoder[WorkerLifecycle] = _closed(deriveDecoder,
      v => v != null && v.priorWorkerEnded && v.acceptsUnknownExternalEffects)
  }
  enum SourceEvidence {
    case Local(observation: P.PublicationObservation)
    case Formal(reference: ContextReference)
  }
  final case class Proposal(schemaVersion: String, source: R.Proposal,
    evidence: SourceEvidence, adoptedDelivery: ContextReference, workerLifecycle: Option[WorkerLifecycle]) {
    def localPublication: Option[P.PublicationObservation] = evidence match {
      case SourceEvidence.Local(observation) => Some(observation)
      case _ => None
    }
  }
  object Proposal {
    def apply(schemaVersion: String, source: R.Proposal, publication: P.PublicationObservation,
      adoptedDelivery: ContextReference, workerLifecycle: Option[WorkerLifecycle] = None): Proposal =
      Proposal(schemaVersion, source, SourceEvidence.Local(publication), adoptedDelivery, workerLifecycle)

    given Encoder[Proposal] = Encoder.instance { value =>
      val header = Vector("schemaVersion" -> value.schemaVersion.asJson, "source" -> value.source.asJson)
      val field = value.evidence match {
        case SourceEvidence.Local(observation) => "publication" -> observation.asJson
        case SourceEvidence.Formal(reference) => "formalReleaseEvidence" -> reference.asJson
      }
      P.publicJson(Json.fromFields(header ++ Vector(field, "adoptedDelivery" -> value.adoptedDelivery.asJson,
        "workerLifecycle" -> value.workerLifecycle.asJson)))
    }
    given Decoder[Proposal] = _closed(Decoder.instance(c => for {
      schema <- c.get[String]("schemaVersion")
      source <- c.get[R.Proposal]("source")
      evidence <- if (schema == formalReleaseProposalSchema)
        c.get[ContextReference]("formalReleaseEvidence").map(SourceEvidence.Formal(_))
      else c.get[P.PublicationObservation]("publication").map(SourceEvidence.Local(_))
      delivery <- c.get[ContextReference]("adoptedDelivery")
      lifecycle <- c.get[Option[WorkerLifecycle]]("workerLifecycle")
    } yield Proposal(schema, source, evidence, delivery, lifecycle)), proposalValid)
  }
  /** Exact original issued request and native entity revision remain history. */
  final case class Pending(continuation: ContextReference, entityRevision: String, request: S.Request)
  object Pending {
    given Encoder[Pending] = Encoder.instance(v => Json.obj("continuation" -> v.continuation.asJson,
      "entityRevision" -> v.entityRevision.asJson, "request" -> S.inputCodec.encode(v.request).noSpaces.asJson))
    given Decoder[Pending] = _closed(Decoder.instance(c => for {
      continuation <- c.get[ContextReference]("continuation")
      entity <- c.get[String]("entityRevision")
      raw <- c.get[String]("request")
      json <- io.circe.parser.parse(raw).left.map(e => DecodingFailure(e.message, c.history))
      request <- S.inputCodec.decode(json).left.map(DecodingFailure(_, c.history))
    } yield Pending(continuation, entity, request)), v => v != null && R.referenceValid(v.continuation) &&
      _revision(v.entityRevision) && v.request != null && Set("ImplementStep", "RepairStep")(v.request.kind))
  }
  final case class Origin(componentInstance: String, participant: String,
    controller: GoalPhaseCandidateRecovery.Controller, approvals: Vector[D.Approval],
    originalDirection: Option[R.Direction], previousDirection: Option[R.Direction],
    pending: Option[Pending], selection: Proposal, primaryRoot: String, processPolicy: String,
    baseLineage: Vector[O.HistoryCommit], historicalFailure: Option[HistoricalFailure] = None,
    historicalPublicationFailure: Option[HistoricalPublicationFailure] = None,
    acceptedSourcePrefix: Option[AcceptedSourcePrefix] = None,
    inspectionFrontier: Option[InspectionFrontier] = None,
    formalRelease: Option[Release.Observation] = None) {
    private[GoalPhaseCanonicalDependencySourceSuccession] lazy val _validation_failure: Option[String] =
      _evaluate_origin_failure(this)
  }
  /** The native walker authenticates the reconstruction; its primary checkpoint
    * is a source observation and never an accepted Step or validation receipt.
    */
  final case class InspectionFrontier(record: ContextReference, reconstruction: X.Payload)
  object InspectionFrontier {
    given Encoder[InspectionFrontier] = Encoder.instance(v => Json.obj(
      "record" -> v.record.asJson, "reconstruction" -> X.codec.encode(v.reconstruction).noSpaces.asJson))
    given Decoder[InspectionFrontier] = _closed(Decoder.instance(c => for {
      record <- c.get[ContextReference]("record")
      raw <- c.get[String]("reconstruction")
      json <- io.circe.parser.parse(raw).left.map(e => DecodingFailure(e.message, c.history))
      reconstruction <- X.codec.decode(json).left.map(DecodingFailure(_, c.history))
    } yield InspectionFrontier(record, reconstruction)), inspectionFrontierValid)
  }
  def inspectionFrontierValid(v: InspectionFrontier): Boolean = v != null &&
    R.referenceValid(v.record) && _revision(v.record.revision) && X.valid(v.reconstruction) && {
      val payload = v.reconstruction
      v.record.identity == payload.sessionId && _revision(payload.fromRevision) &&
        BigInt(v.record.revision) == BigInt(payload.fromRevision) + 1 &&
        payload.assessment.reasons.isEmpty && payload.semanticResult.exists(R.referenceValid) &&
        _root(payload.observation.root) && (payload.stagedPrimary match {
          case None => payload.observation.dirty.isEmpty && payload.observation.tree == payload.observation.indexTree
          case Some(primary) => X.validStagedPrimary(primary, payload.observation, payload.candidatePaths)
        })
    }
  /** The opaque owner encoding survives public Record conversion verbatim. */
  final case class HistoricalPublicationFailure(repair: ContextReference, fact: A.Fact)
  object HistoricalPublicationFailure {
    given Encoder[HistoricalPublicationFailure] = Encoder.instance(v => Json.obj(
      "repair" -> v.repair.asJson, "fact" -> A.codec.encode(v.fact).noSpaces.asJson))
    given Decoder[HistoricalPublicationFailure] = _closed(Decoder.instance(c => for {
      repair <- c.get[ContextReference]("repair")
      raw <- c.get[String]("fact")
      json <- io.circe.parser.parse(raw).left.map(e => DecodingFailure(e.message, c.history))
      fact <- A.codec.decode(json).left.map(DecodingFailure(_, c.history))
    } yield HistoricalPublicationFailure(repair, fact)), publicationFailureValid)
  }
  def publicationFailureValid(v: HistoricalPublicationFailure): Boolean = v != null &&
    R.referenceValid(v.repair) && _revision(v.repair.revision) && A.factValid(v.fact) &&
    v.repair.identity == v.fact.failure.sessionId &&
    BigInt(v.repair.revision) == BigInt(v.fact.failure.frontierRevision) + 1
  def publicationContext(v: HistoricalPublicationFailure): S.PublicationFailureContext =
    S.PublicationFailureContext(v.repair, v.fact.failure.candidate.changedPaths,
      v.fact.failure.candidate.diff.get, v.fact.failure.failed, testsExecuted = false)
  /** A value describes an accepted source; only the native chain authenticates it. */
  final case class AcceptedSourcePrefix(capture: ContextReference, closure: ContextReference,
    step: String, direction: ContextReference, consumption: Option[ContextReference])
  object AcceptedSourcePrefix {
    given Encoder[AcceptedSourcePrefix] = deriveEncoder[AcceptedSourcePrefix].mapJson(P.publicJson)
    given Decoder[AcceptedSourcePrefix] = _closed(deriveDecoder, acceptedSourcePrefixValid)
  }
  def acceptedSourcePrefixValid(v: AcceptedSourcePrefix): Boolean = v != null &&
    Vector(v.capture, v.closure, v.direction).forall(R.referenceValid) &&
    _revision(v.capture.revision) && _revision(v.closure.revision) &&
    v.capture.identity == v.closure.identity && BigInt(v.capture.revision) < BigInt(v.closure.revision) &&
    _exact(v.step) && v.consumption != null && v.consumption.forall(R.referenceValid)
  final case class HistoricalFailure(candidate: ContextReference, validation: ContextReference,
    context: S.CheckFailureContext)
  object HistoricalFailure {
    import D.given
    private val _context_encoder: Encoder[S.CheckFailureContext] = deriveEncoder
    private val _context_decoder: Decoder[S.CheckFailureContext] = deriveDecoder
    given Encoder[HistoricalFailure] = Encoder.instance(v => Json.obj("candidate" -> v.candidate.asJson,
      "validation" -> v.validation.asJson, "context" -> _context_encoder(v.context).noSpaces.asJson))
    given Decoder[HistoricalFailure] = _closed(Decoder.instance(c => for {
      candidate <- c.get[ContextReference]("candidate")
      validation <- c.get[ContextReference]("validation")
      raw <- c.get[String]("context")
      json <- io.circe.parser.parse(raw).left.map(e => DecodingFailure(e.message, c.history))
      context <- _context_decoder.decodeJson(json)
    } yield HistoricalFailure(candidate, validation, context)), failureValid)
  }
  def failureValid(v: HistoricalFailure): Boolean = v != null && R.referenceValid(v.candidate) &&
    R.referenceValid(v.validation) && _revision(v.candidate.revision) && _revision(v.validation.revision) &&
    v.candidate.identity == v.validation.identity && BigInt(v.candidate.revision) < BigInt(v.validation.revision) &&
    S.admitCheckFailureContextC(v.context).isSuccess &&
    v.context.validation.outcome.exists(Set("repair-required", "repair-limit-reached"))
  private object NativeOriginCodecs {
    val controllerEncoder: Encoder[GoalPhaseCandidateRecovery.Controller] = summon
    val controllerDecoder: Decoder[GoalPhaseCandidateRecovery.Controller] = summon
    val directionEncoder: Encoder[R.Direction] = summon
    val directionDecoder: Decoder[R.Direction] = summon
  }
  object Origin {
    import D.given
    // Native snapshots retain their exact owner codec inside opaque text. Public
    // Record projection must not erase required native null-valued Option keys.
    private given Encoder[GoalPhaseCandidateRecovery.Controller] = Encoder.encodeString.contramap(v =>
      NativeOriginCodecs.controllerEncoder(v).noSpaces)
    private given Decoder[GoalPhaseCandidateRecovery.Controller] = Decoder.decodeString.emap(raw =>
      io.circe.parser.parse(raw).left.map(_.message).flatMap(_.as[GoalPhaseCandidateRecovery.Controller](
        NativeOriginCodecs.controllerDecoder).left.map(_.message)))
    private given Encoder[R.Direction] = Encoder.encodeString.contramap(v => NativeOriginCodecs.directionEncoder(v).noSpaces)
    private given Decoder[R.Direction] = Decoder.decodeString.emap(raw => io.circe.parser.parse(raw).left.map(_.message)
      .flatMap(_.as[R.Direction](NativeOriginCodecs.directionDecoder).left.map(_.message)))
    given Encoder[Origin] = deriveEncoder[Origin].mapJson(P.publicJson)
    given Decoder[Origin] = _closed(deriveDecoder, originValid)
  }
  /** Runtime-derived continuation provenance, never another Human answer. */
  final case class AuthorityReuse(previous: ContextReference, frontier: ContextReference,
    publication: ContextReference)
  object AuthorityReuse {
    given Encoder[AuthorityReuse] = deriveEncoder
    given Decoder[AuthorityReuse] = _closed(deriveDecoder, v => v != null &&
      R.referenceValid(v.previous) && R.referenceValid(v.frontier) && R.referenceValid(v.publication))
  }
  private def _successor_reference(target: R.Target): ContextReference =
    ContextReference(target.sessionId + ":same-purpose-canonical-source:" + target.sourceRevision, "1")

  /** Snapshot changes are implementation conditions within this exact retained
    * boundary. Current target construction still checks declarations, ancestry,
    * actual publication, source inventory and configured process capabilities. */
  private[admission] def authorityReuse(target: R.Target): Option[AuthorityReuse] = for {
    origin <- target.canonicalOrigin
    if origin.pending.isEmpty && origin.inspectionFrontier.isEmpty && targetValid(target)
    prior <- origin.previousDirection.orElse(origin.originalDirection)
    previous <- prior.target.canonicalOrigin
    oldPublication <- previous.selection.localPublication
    publication <- origin.selection.localPublication
    if R.directionValid(prior) && prior.participant == origin.participant &&
      previous.componentInstance == origin.componentInstance && previous.participant == origin.participant &&
      prior.target.sessionId == target.sessionId && prior.target.plan == target.plan &&
      prior.target.step == target.step && prior.target.primaryBase == target.primaryBase &&
      prior.target.completed == target.completed && previous.approvals == origin.approvals &&
      prior.target.binding.identity == target.binding.identity &&
      prior.target.binding.requester == target.binding.requester &&
      prior.target.binding.dependency.identity == target.binding.dependency.identity &&
      prior.target.binding.paths == target.binding.paths && prior.target.binding.checks == target.binding.checks &&
      prior.target.proposal.mode == target.proposal.mode &&
      prior.target.proposal.excludedPaths == target.proposal.excludedPaths &&
      prior.target.proposal.coverage == target.proposal.coverage &&
      oldPublication.result.publication.request.target.identity == publication.result.publication.request.target.identity &&
      oldPublication.result.publication.request.target.component == publication.result.publication.request.target.component &&
      BigInt(prior.target.sourceRevision) < BigInt(target.sourceRevision)
  } yield AuthorityReuse(prior.directive, ContextReference(target.sessionId, target.sourceRevision),
    publication.recollectionReference)

  private[admission] def isAuthorityContinuation(direction: R.Direction): Boolean =
    direction != null && authorityReuse(direction.target).nonEmpty &&
      direction.directive == _successor_reference(direction.target) && direction.choice.contains(choice)

  final case class Checkpoint(direction: R.Direction, authorityReuse: Option[AuthorityReuse] = None)
  object Checkpoint {
    given Encoder[Checkpoint] = deriveEncoder[Checkpoint].mapJson(_.mapObject(fields =>
      if (fields("authorityReuse").exists(_.isNull)) fields.remove("authorityReuse") else fields))
    given Decoder[Checkpoint] = _closed(deriveDecoder, v => v != null && R.directionValid(v.direction) &&
      v.direction.target.canonicalOrigin.nonEmpty && v.authorityReuse != null &&
      (v.authorityReuse match {
        case Some(receipt) => GoalPhaseCanonicalDependencySourceSuccession.authorityReuse(v.direction.target).contains(receipt) &&
          v.direction.directive == _successor_reference(v.direction.target) && v.direction.choice.contains(choice)
        case None => !v.direction.directive.identity.contains(":same-purpose-canonical-source:")
      }))
  }
  val codec: WorkflowResultJsonV1.PayloadCodec[Checkpoint] = new WorkflowResultJsonV1.PayloadCodec[Checkpoint] {
    val typeIdentity = "GoalPhaseCanonicalDependencySourceSuccession"
    def encode(value: Checkpoint): Json = value.asJson
    def decode(value: Json): Either[String, Checkpoint] = value.as[Checkpoint].left.map(_.message)
  }
  final case class Source(session: F.Session, from: InstanceRecord, controller: O.State,
    predecessor: D.Admission, ancestors: Vector[R.Ancestor], approvals: Vector[D.Approval],
    originalDirection: Option[R.Direction], previousDirection: Option[R.Direction],
    requestingResult: ContextReference, pending: Option[Pending], historicalFailure: Option[HistoricalFailure] = None,
    historicalPublicationFailure: Option[HistoricalPublicationFailure] = None,
    acceptedSourcePrefix: Option[AcceptedSourcePrefix] = None,
    inspectionFrontier: Option[InspectionFrontier] = None)
  final case class Saved(direction: R.Direction, state: O.State, record: InstanceRecord)

  private def _closed[A: Encoder](decoder: Decoder[A], valid: A => Boolean): Decoder[A] =
    Decoder.instance(c => decoder(c).flatMap(v =>
      if (valid(v) && v.asJson == c.value) Right(v)
      else Left(DecodingFailure("canonical source value is incomplete, crossed or noncanonical", c.history))))
  private def _exact(v: String): Boolean = v != null && v.nonEmpty && v.trim == v && !v.exists(_.isControl)
  private def _revision(v: String): Boolean = v != null && v.toLongOption.exists(n => n > 0 && n.toString == v)
  private def _root(v: String): Boolean = _exact(v) && scala.util.Try(java.nio.file.Path.of(v)).toOption.exists(p =>
    p.isAbsolute && p.normalize.toString == v)
  private def _oid(v: String): Boolean = v != null && GitObjectId.parseC(v).isSuccess
  private def _check(value: Boolean, message: String): Consequence[Unit] =
    if (value) Consequence.unit else D.invalid(message)
  private def _clause(label: String)(valid: => Boolean): () => Option[String] =
    () => if (valid) None else Some(label)
  private def _first_failure(clauses: Vector[() => Option[String]]): Option[String] =
    clauses.iterator.map(clause => clause()).find(_.nonEmpty).flatten

  def proposalValid(v: Proposal): Boolean = v != null && _proposalSchemas(v.schemaVersion) &&
    R.proposalValid(v.source) && v.source.schemaVersion == R.sourceSchema &&
    v.source.mode == "committed" && v.source.consumption.isInstanceOf[R.Consumption] &&
    (v.evidence match {
      case SourceEvidence.Local(observation) => v.schemaVersion != formalReleaseProposalSchema &&
        P.observationValid(observation) &&
        ((v.schemaVersion == applicabilityProposalSchema) == observation.result.applicability.nonEmpty)
      case SourceEvidence.Formal(reference) => v.schemaVersion == formalReleaseProposalSchema &&
        R.referenceValid(reference) && v.workerLifecycle == None
      case _ => false
    }) &&
    R.referenceValid(v.adoptedDelivery) &&
    v.workerLifecycle != null && v.workerLifecycle.forall(w => w != null && w.priorWorkerEnded && w.acceptsUnknownExternalEffects)
  def proposalC(value: Record): Consequence[Proposal] =
    if (value == null) D.invalid("canonical source proposal is absent") else value.toJsonStringC.flatMap(raw =>
      io.circe.parser.parse(raw).left.map(_.message).flatMap(GoalPhaseNativeMetadata.normalizePublicJson)
        .flatMap(_.as[Proposal].left.map(_.message)).fold(D.invalid(_), Consequence.success))
  def isProposal(value: Record): Boolean = value != null && value.toJsonStringC.toOption.exists(raw =>
    io.circe.parser.parse(raw).toOption.exists(_.hcursor.get[String]("schemaVersion").exists(_proposalSchemas)))
  def choicesFor(v: R.Target): Vector[String] =
    Vector(if (v.canonicalOrigin.exists(_.pending.nonEmpty)) pendingChoice else choice, "Defer")

  /** This representation deliberately has no file identities or changed entries. */
  def guardValid(v: R.Guard): Boolean = v != null && _root(v.root) &&
    GitBranchName.parseC(v.branch).isSuccess && Vector(v.head, v.committedTree, v.indexTree).forall(_oid) &&
    v.indexTree == v.committedTree && v.dirty == Vector.empty && v.selectedFiles == Vector.empty &&
    v.excludedFiles == Vector.empty && v.selectedEntries == Vector.empty && v.excludedEntries == Vector.empty &&
    v.committedInventory != null && v.committedInventory.exists(i => i != null && i.selected != null &&
      i.selected.nonEmpty && i.excluded != null &&
      (i.selected ++ i.excluded).forall(R.committedEntryValid) &&
      (i.selected ++ i.excluded).map(_.path).distinct.size == i.selected.size + i.excluded.size)
  def guardMatches(v: R.Guard, binding: D.Binding, consumption: R.ConsumptionRecord,
    exclusions: Vector[String]): Boolean = guardValid(v) && D.bindingValid(binding) &&
    R.consumptionValid(consumption) && v.root == binding.root && v.branch == binding.branch &&
    v.head == binding.base.head && v.committedTree == binding.base.tree && v.committedInventory.exists(i =>
      i.selected.map(_.path) == binding.paths && i.excluded.map(_.path) == exclusions &&
      i.selected.map(e => R.ExpectedMode(e.path, e.entry.map(_.mode).getOrElse("000000"))) == consumption.expectedModes)

  def originValid(v: Origin): Boolean = _origin_failure(v).isEmpty
  private def _origin_failure(v: Origin): Option[String] =
    if (v == null) Some("native-origin.value") else v._validation_failure
  private def _evaluate_origin_failure(v: Origin): Option[String] = _first_failure(Vector(
      _clause("native-origin.component")(_exact(v.componentInstance)),
      _clause("native-origin.participant")(_exact(v.participant)),
      _clause("native-origin.controller")(v.controller != null),
      _clause("native-origin.plan")(O.validatePlanC(v.controller.plan).isSuccess),
      _clause("native-origin.stage")(Set("Implementation", "Repair", "InspectCandidate")(v.controller.stage)),
      _clause("native-origin.cursor")(v.controller.cursor == v.controller.completed.size &&
        v.controller.cursor < v.controller.plan.steps.size),
      _clause("native-origin.active-candidate")(v.controller.candidate.isEmpty),
      _clause("native-origin.checks")(v.controller.checksReceipt.isEmpty),
      _clause("native-origin.review")(v.controller.reviewEvidence.isEmpty),
      _clause("native-origin.closure")(v.controller.closureIntent.isEmpty),
      _clause("native-origin.decision")(v.controller.decision.isEmpty),
      _clause("native-origin.repository")(v.controller.repositoryReceipt.isEmpty),
      _clause("native-origin.decision-source")(v.controller.decisionSource.isEmpty),
      _clause("native-origin.document-decision")(!v.controller.documentDecision),
      _clause("native-origin.phase-candidate")(v.controller.phaseReviewedCandidate.isEmpty),
      _clause("native-origin.phase-recording")(v.controller.phaseRecordingPaths.isEmpty),
      _clause("native-origin.candidate-parent")(v.controller.candidateParent.isEmpty),
      _clause("native-origin.prefix.acceptance")(v.controller.completed.forall(O.validStepAcceptance)),
      _clause("native-origin.prefix.steps")(v.controller.completed.map(_.step) == v.controller.plan.steps.take(v.controller.cursor).map(_.identity)),
      _clause("native-origin.approvals")(v.approvals != null && v.approvals.forall(D.approvalValid)),
      _clause("native-origin.approval-identity")(v.approvals.map(_.decision).distinct.size == v.approvals.size),
      _clause("native-origin.original-direction")(v.originalDirection != null && v.originalDirection.forall(R.directionValid)),
      _clause("native-origin.previous-direction")(v.previousDirection != null && v.previousDirection.forall(R.directionValid)),
      _clause("native-origin.direction-relation")(v.previousDirection.isEmpty || v.originalDirection.nonEmpty),
      _clause("native-origin.pending")(v.pending != null && v.pending.forall(p => p != null && R.referenceValid(p.continuation) && _revision(p.entityRevision))),
      _clause("native-origin.historical-failure")(v.historicalFailure != null && v.historicalFailure.forall(failureValid)),
      _clause("native-origin.publication-failure")(v.historicalPublicationFailure != null &&
        v.historicalPublicationFailure.forall(publicationFailureValid) &&
        !(v.historicalFailure.nonEmpty && v.historicalPublicationFailure.nonEmpty)),
      _clause("native-origin.accepted-source-prefix")(v.acceptedSourcePrefix != null &&
        v.acceptedSourcePrefix.forall(acceptedSourcePrefixValid)),
      _clause("native-origin.inspection-frontier")(v.inspectionFrontier != null &&
        (v.inspectionFrontier.nonEmpty == (v.controller.stage == "InspectCandidate")) &&
        v.inspectionFrontier.forall(frontier => inspectionFrontierValid(frontier) &&
          frontier.reconstruction.participant == v.participant &&
          frontier.reconstruction.componentInstance == v.componentInstance &&
          frontier.reconstruction.documents.captured.plan == v.controller.plan &&
          frontier.reconstruction.observation.root == v.primaryRoot &&
          v.pending.isEmpty && v.controller.pendingRepair.isEmpty &&
          v.historicalFailure.isEmpty && v.historicalPublicationFailure.isEmpty)),
      _clause("native-origin.selection")(proposalValid(v.selection)),
      _clause("native-origin.formal-release")(v.formalRelease != null && (v.selection.evidence match {
        case SourceEvidence.Local(_) => v.formalRelease.isEmpty
        case SourceEvidence.Formal(reference) => v.inspectionFrontier.nonEmpty && v.pending.isEmpty &&
          v.formalRelease.exists(o => Release.valid(o) && o.reference == reference)
      })),
      _clause("native-origin.worker-lifecycle")(v.selection.workerLifecycle.nonEmpty == v.pending.nonEmpty),
      _clause("native-origin.primary-root")(_root(v.primaryRoot)),
      _clause("native-origin.process-policy")(_exact(v.processPolicy)),
      _clause("native-origin.lineage")(v.baseLineage != null && v.baseLineage.nonEmpty),
      _clause("native-origin.lineage.commits")(v.baseLineage.forall(c => c != null && _oid(c.identity) && _oid(c.tree) &&
        c.parents != null && c.parents.forall(_oid) && c.parents.distinct == c.parents && !c.parents.contains(c.identity))),
      _clause("native-origin.lineage.distinct")(v.baseLineage.map(_.identity).distinct.size == v.baseLineage.size),
      _clause("native-origin.lineage.parents")(v.baseLineage.sliding(2).forall(pair => pair.size == 1 || pair.head.parents.contains(pair.last.identity)))))

  def publicationMatches(v: P.PublicationObservation, binding: D.Binding): Boolean =
    P.observationValid(v) && D.bindingValid(binding) && {
      val request = v.result.publication.request
      request.target.component == binding.dependency.identity && request.source.clean &&
        (v.result.applicability match {
          case None => request.source.head == binding.base.head && request.source.tree == binding.base.tree
          case Some(fact) => LocalPublicationSourceApplicability.matches(fact, v,
            LocalPublication.Source(binding.base.head, binding.base.tree, Vector.empty), binding.root,
            binding.branch, binding.dependency.identity)
        }) &&
        io.circe.parser.parse(v.publisherProcessPolicy).toOption.exists(policy =>
          policy.hcursor.downField("processPlan").get[Vector[Json]]("workspaces").toOption.exists(workspaces => {
            val selected = workspaces.filter(_.hcursor.get[String]("identity").contains(request.target.workspace))
            selected.size == 1 && selected.head.hcursor.get[String]("root").contains(binding.root)
          }))
    }
  private def _previous(v: R.Target, origin: Origin): D.Binding =
    origin.previousDirection.orElse(origin.originalDirection).map(_.target.binding).getOrElse(v.predecessor.binding)
  private def _prior_covered_approvals(v: R.Target, prior: R.Target): Option[Vector[D.Approval]] = {
    val records = (prior.predecessor.approvals ++ prior.ancestors.flatMap(_.capture.admission.approvals) ++
      prior.canonicalOrigin.toVector.flatMap(_.approvals)).distinct
    val selected = prior.proposal.coverage.map { coverage =>
      val matches = records.filter(_.decision == coverage.approval)
      matches match {
        case Vector(approval) if coverage == R.Coverage(approval.decision, approval.proposal.acceptance,
            prior.binding.checks.map(_.identity)) &&
            approval.proposal.requester == prior.binding.requester &&
            approval.proposal.dependency.identity == prior.binding.dependency.identity &&
            approval.proposal.dependency.repository == prior.binding.dependency.repository &&
            prior.predecessor.approvals.map(_.proposal.usageContract.identity).distinct ==
              Vector(approval.proposal.usageContract.identity) &&
            (approval.step == prior.step || prior.completed.exists(_.step == approval.step)) &&
            (approval.step == v.step || v.completed.exists(_.step == approval.step)) => Some(approval)
        case _ => None
      }
    }
    if (selected.forall(_.nonEmpty)) Some(selected.flatten) else None
  }
  private def _boundary_valid(v: R.Target, o: Origin): Boolean = _boundary_failure(v, o).isEmpty
  private def _boundary_failure(v: R.Target, o: Origin): Option[String] = {
    val old = _previous(v, o)
    val oldpaths = (if (o.originalDirection.isEmpty)
      v.predecessor.acceptedPrefix.toVector.flatMap(_.paths) ++ old.paths else old.paths).distinct
    val prior = o.previousDirection.orElse(o.originalDirection)
    val priorcovered = prior.map(d => _prior_covered_approvals(v, d.target)).getOrElse(Some(Vector.empty))
    val inherited = (v.predecessor.approvals ++ v.ancestors.flatMap(_.capture.admission.approvals) ++
      priorcovered.toVector.flatten).distinct
    val added = o.approvals.filter(a => a.step == v.step && !inherited.exists(_.decision == a.decision) &&
      a.proposal.dependency.identity == old.dependency.identity &&
      a.proposal.dependency.repository == old.dependency.repository)
    val paths = oldpaths ++ added.flatMap(_.proposal.paths).filterNot(oldpaths.contains).distinct
    val coverage = (inherited ++ added).distinct
    val original = o.originalDirection
    val oldcoverage = o.previousDirection.orElse(original).map(_.target.proposal.coverage)
    _first_failure(Vector(
      _clause("scope-boundary.prior-covered-approvals")(priorcovered.nonEmpty),
      _clause("scope-boundary.inherited-approvals")(inherited.forall(o.approvals.contains)),
      _clause("scope-boundary.approval-conflicts")((inherited ++ o.approvals).distinct.groupBy(_.decision).values.forall(_.size == 1)),
      _clause("scope-boundary.revision")(v.binding.revision > old.revision),
      _clause("scope-boundary.paths")(v.binding.paths == paths),
      _clause("scope-boundary.component")(v.binding.dependency.identity == old.dependency.identity),
      _clause("scope-boundary.repository")(v.binding.dependency.repository == old.dependency.repository),
      _clause("scope-boundary.binding-copy")(v.binding.copy(revision = old.revision, root = old.root, branch = old.branch,
        base = old.base, paths = old.paths, dependency = old.dependency,
        step = if (o.acceptedSourcePrefix.nonEmpty) old.step else v.binding.step) == old),
      _clause("scope-boundary.added-approvals")(added.forall(a => a.proposal.requester == old.requester &&
        a.proposal.dependency.identity == old.dependency.identity && a.proposal.dependency.repository == old.dependency.repository &&
        inherited.map(_.proposal.usageContract.identity).distinct == Vector(a.proposal.usageContract.identity))),
      _clause("scope-boundary.coverage.approvals")(v.proposal.coverage.map(_.approval).toSet == coverage.map(_.decision).toSet),
      _clause("scope-boundary.coverage.obligations")(coverage.forall(a => v.proposal.coverage.contains(
        R.Coverage(a.decision, a.proposal.acceptance, old.checks.map(_.identity))))),
      _clause("scope-boundary.coverage.prefix")(oldcoverage.forall(prefix => v.proposal.coverage.startsWith(prefix))),
      _clause("scope-boundary.inherited-exclusions")(o.previousDirection.orElse(original).forall(d =>
        v.proposal.excludedPaths == d.target.proposal.excludedPaths)),
      _clause("scope-boundary.original-direction")(original.forall(d => d.target.sessionId == v.sessionId && d.target.predecessor == v.predecessor &&
        (if (o.acceptedSourcePrefix.nonEmpty) v.ancestors.startsWith(d.target.ancestors) else d.target.ancestors == v.ancestors) &&
        d.target.primaryBase == v.primaryBase && (d.target.step == v.step || _accepted_prefix_matches(v, o)) &&
        d.target.plan.identity == v.plan.identity && d.target.plan.phase == v.plan.phase &&
        d.target.plan.repository == v.plan.repository && d.target.plan.steps.take(d.target.completed.size) ==
          v.plan.steps.take(d.target.completed.size) && v.completed.startsWith(d.target.completed) &&
        (o.acceptedSourcePrefix.isEmpty || d.target.plan.steps.take(v.completed.size) == v.plan.steps.take(v.completed.size)))),
      _clause("scope-boundary.previous-direction")(o.previousDirection.forall(d => d.target.sessionId == v.sessionId &&
        d.target.predecessor == v.predecessor && (d.target.step == v.step || _accepted_prefix_matches(v, o)) && d.target.primaryBase == v.primaryBase))))
  }
  private def _accepted_prefix_matches(v: R.Target, o: Origin): Boolean = o.acceptedSourcePrefix.exists { prefix =>
    acceptedSourcePrefixValid(prefix) && prefix.capture.identity == v.sessionId &&
      BigInt(prefix.closure.revision) <= BigInt(v.sourceRevision) && prefix.step != v.step &&
      v.completed.exists(_.step == prefix.step) && o.originalDirection.exists(d =>
        d.target.step == prefix.step && d.directive == prefix.direction && d.target.sessionId == v.sessionId &&
        BigInt(d.target.pendingRevision) < BigInt(prefix.capture.revision)) &&
      prefix.consumption == o.previousDirection.map(_.directive)
  }
  private def _publication_controller_matches(fact: A.Fact, controller: GoalPhaseCandidateRecovery.Controller): Boolean =
    io.circe.parser.parse(fact.successorController).toOption.exists { json =>
      controller.asJson.asObject.exists(_.toVector.filterNot(_._1 == "tip").forall { (key, value) =>
        json.asObject.flatMap(_(key)).contains(value)
      }) && controller.tip == controller.completed.lastOption.map(c => O.Snapshot(c.commit.identity, c.commit.tree)).getOrElse(controller.base)
    }
  def targetValid(v: R.Target): Boolean = _target_failure(v).isEmpty

  /** One ordered lazy validation path serves the Boolean codec contract and the
    * generated-target diagnostic. Labels confer no source or execution authority.
    */
  private def _target_failure(v: R.Target): Option[String] =
    if (v == null) Some("native-origin.target")
    else if (v.canonicalOrigin == null) Some("native-origin.field")
    else v.canonicalValidationFailure
  private[admission] def evaluateCanonicalTargetFailure(v: R.Target): Option[String] =
    if (v == null) Some("native-origin.target")
    else if (v.canonicalOrigin == null) Some("native-origin.field")
    else v.canonicalOrigin match {
      case None => Some("native-origin.missing")
      case Some(o) =>
        val clauses: Vector[() => Option[String]] = Vector(
          () => _origin_failure(o),
          _clause("native-origin.schema")(R.isCanonicalSchema(v.schemaVersion) &&
            Set(R.canonicalSuccessorSchema, R.canonicalApplicabilitySuccessorSchema)(v.schemaVersion) ==
              (o.historicalPublicationFailure.nonEmpty || o.acceptedSourcePrefix.nonEmpty) &&
            Set(R.canonicalApplicabilitySchema, R.canonicalApplicabilitySuccessorSchema)(v.schemaVersion) ==
              (o.selection.schemaVersion == applicabilityProposalSchema)),
          _clause("native-origin.accepted-source-prefix")(o.acceptedSourcePrefix.isEmpty || _accepted_prefix_matches(v, o)),
          _clause("native-origin.discriminators")(v.runtime == None && v.sourceSuccession == None &&
            v.exclusionSuccession == None && v.committedBaseSuccession == None && v.waitOrigin == None &&
            v.primaryFailureOrigin == None && v.initialOrigin == None && v.publishedOrigin == None),
          _clause("native-origin.predecessor-guard")(v.predecessorGuard == o.originalDirection.flatMap(_.target.predecessorGuard)),
          _clause("native-origin.frontier")(_exact(v.sessionId) && v.questionIdentity == "" &&
            _revision(v.sourceRevision) && v.pendingRevision == v.sourceRevision),
          _clause("native-plan")(O.validatePlanC(v.plan).isSuccess && v.plan == o.controller.plan &&
            v.primaryBase == o.controller.base),
          _clause("prefix.completed")(v.completed == o.controller.completed),
          _clause("native-plan.generation")(v.generation == o.controller.generation && v.generation > 0),
          _clause("native-plan.step")(v.plan.steps.lift(o.controller.cursor).exists(_.identity == v.step)),
          _clause("native-plan.repair-progress")(GoalPhaseRepairProgress.validateC(v.repairProgress).isSuccess &&
            v.repairProgress.limit == v.plan.repairLimit && v.repairProgress.automaticCount == o.controller.repairs &&
            v.repairProgress.ordinaryCount == o.controller.ordinaryRepairs),
          _clause("standing-admission.requesting-result")(R.referenceValid(v.requestingResult)),
          _clause("native-origin.inspection-target")(o.inspectionFrontier.forall(frontier =>
            frontier.record == ContextReference(v.sessionId, v.sourceRevision) &&
              frontier.reconstruction.semanticResult.contains(v.requestingResult))),
          _clause("standing-admission")(D.admissionValid(v.predecessor)),
          _clause("standing-admission.approvals")(v.predecessor.approvals.forall(o.approvals.contains)),
          _clause("prefix.ancestors")(v.ancestors != null && v.ancestors.forall(R.ancestorValid)),
          _clause("prefix.ancestor-context")(v.ancestors.forall(a => a.capture.session == v.sessionId &&
            a.capture.primaryBase == v.primaryBase && v.completed.exists(_.step == a.capture.step) &&
            BigInt(a.closureRevision) <= BigInt(v.sourceRevision))),
          _clause("scope-boundary.proposal")(R.proposalValid(v.proposal) && v.proposal == o.selection.source),
          _clause("scope-boundary.binding")(D.bindingValid(v.binding)),
          _clause("scope-boundary.binding-reference")(v.proposal.binding == ContextReference(v.binding.identity, v.binding.revision.toString)),
          _clause("scope-boundary.standing-identity")(v.binding.identity == v.predecessor.binding.identity),
          _clause("scope-boundary.requester")(v.binding.requester == v.predecessor.binding.requester),
          _clause("scope-boundary.step")(v.binding.step == v.step),
          _clause("scope-boundary.source-root")(v.binding.root == v.proposal.consumption.sourceRoot),
          _clause("scope-boundary.primary-workspace")(v.binding.requester.workspace == v.proposal.consumption.primaryWorkspace),
          _clause("scope-boundary.exclusions")(v.proposal.excludedPaths == v.proposal.consumption.nonInputExclusions),
          _clause("scope-boundary.disjoint-paths")(v.binding.paths.toSet.intersect(v.proposal.excludedPaths.toSet).isEmpty),
          () => _boundary_failure(v, o),
          _clause("committed-guard")(guardMatches(v.preStageGuard, v.binding, v.proposal.consumption, v.proposal.excludedPaths)),
          _clause("publication")(o.selection.evidence match {
            case SourceEvidence.Local(observation) => publicationMatches(observation, v.binding)
            case SourceEvidence.Formal(_) => o.formalRelease.exists(Release.matches(_,
              Release.context(o.componentInstance, v.sessionId, o.participant, v.binding), v.binding))
          }),
          _clause("programs.policy")(R.programsValid(v.plan, v.step, v.binding, v.proposal.consumption, o.processPolicy, o.primaryRoot)),
          _clause("programs.coverage")(v.proposal.consumption.programs.map(_.check).toSet ==
            (v.plan.steps(o.controller.cursor).checks ++ v.binding.checks.map(_.identity)).toSet),
          // programsValid requires each exact registered check workspace to have the observed source root.
          _clause("programs.workspace")(o.formalRelease.nonEmpty ||
            v.proposal.consumption.programs.filter(p => v.binding.checks.exists(_.identity == p.check))
              .forall(_.workspace == v.binding.dependency.workspace)),
          _clause("lineage.selected-commit")(o.baseLineage.head.identity == v.binding.base.head),
          _clause("lineage.selected-tree")(o.baseLineage.head.tree == v.binding.base.tree),
          _clause("lineage.previous-commit")(o.baseLineage.last.identity == _previous(v, o).base.head),
          _clause("lineage.previous-tree")(o.baseLineage.last.tree == _previous(v, o).base.tree),
          _clause("pending")(o.pending.forall(p => p.continuation.revision == v.pendingRevision &&
            p.request.instanceIdentity == v.sessionId && p.request.selectedPlan == v.plan &&
            p.request.originalBase == v.primaryBase && p.request.completed == v.completed &&
            p.request.generation == v.generation && p.request.stepIdentity.contains(v.step) &&
            p.request.kind == (if (o.controller.stage == "Implementation") "ImplementStep" else "RepairStep") &&
            o.historicalFailure.forall(f => p.request.checkFailure.contains(f.context)) &&
            o.historicalPublicationFailure.forall(f => p.request.publicationFailure.contains(publicationContext(f)) && p.request.checkFailure.isEmpty))),
          _clause("historical-publication-failure")(o.historicalPublicationFailure.forall(f => {
            val failure = f.fact.failure
            o.controller.stage == "Repair" && failure.componentInstance == o.componentInstance &&
              failure.participant == o.participant && failure.sessionId == v.sessionId && failure.plan == v.plan &&
              failure.base == v.primaryBase && failure.completed == v.completed && failure.candidate.step == v.step &&
              failure.generation + 1 == v.generation && o.controller.repairDirective.contains(f.fact.directive) &&
              BigInt(f.repair.revision) <= BigInt(v.sourceRevision) &&
              (o.pending.isEmpty || BigInt(f.repair.revision) < BigInt(v.sourceRevision)) &&
              _publication_controller_matches(f.fact, o.controller)
          })),
          _clause("historical-failure")(o.historicalFailure.forall(f => o.controller.stage == "Repair" &&
            f.candidate.identity == v.sessionId && BigInt(f.validation.revision) <= BigInt(v.sourceRevision) &&
            (o.pending.isEmpty || BigInt(f.validation.revision) < BigInt(v.sourceRevision)) &&
            f.context.validation.sourceRevision.toLongOption.exists(_ < v.sourceRevision.toLong) &&
            f.context.validation.step == v.step)))
        _first_failure(clauses)
    }

  /** Fixed admitted TreeEntries selection; no managed file read or digest. */
  def observeC(core: ActionCall.Core, binding: D.Binding, exclusions: Vector[String]): Consequence[R.Guard] = {
    def _git_[A](operation: GitOperation[A]): Consequence[A] = E.executeGitC(core, operation,
      binding.dependency.workspace).flatMap(_.valueC)
    def _native_(): Consequence[(String, G.Observed, String, Vector[GitSelectedTreeEntry])] = for {
      actualroot <- _git_(GitOperation.Root)
      observed <- G.observeInWorkspaceC(core, binding.dependency.workspace)
      index <- _git_(GitOperation.IndexTree)
      commit <- GitObjectId.parseC(binding.base.head)
      metadata <- _git_(GitOperation.CommitMetadata(commit))
      _ <- _check(metadata.commit == commit && metadata.tree.value == binding.base.tree,
        "canonical binding is not its exact native commit/tree")
      selection <- GitSelectionId.parseC(R.committedInventorySelection)
      entries <- _git_(GitOperation.TreeEntries(metadata.tree, selection))
    } yield (actualroot, observed, index.value, entries)
    for {
      _ <- _check(D.bindingValid(binding) && exclusions != null && exclusions.distinct == exclusions &&
        exclusions.forall(RepositorySyncNativeConflictInput.relative) &&
        binding.paths.toSet.intersect(exclusions.toSet).isEmpty, "canonical inventory is invalid")
      before <- _native_()
      after <- _native_()
      _ <- _check(before == after && before._4.map(_.path.value) == binding.paths ++ exclusions,
        "canonical observation changed or fixed committed inventory differs from the declaration")
      entries = before._4.map(e => R.CommittedEntry(e.path.value, e.entry.map(v => R.CommittedObject(v.mode, v.blob.value))))
      guard = R.Guard(before._1, before._2.branch, before._2.head, before._2.tree, before._3,
        before._2.dirty.map(d => R.Dirty(d.index.toString, d.worktree.toString, d.path, d.renamedFrom)),
        Vector.empty, Vector.empty, Vector.empty, Vector.empty,
        Some(R.CommittedInventory(entries.take(binding.paths.size), entries.drop(binding.paths.size))))
      _ <- _check(guardValid(guard) && guard.root == binding.root && guard.branch == binding.branch &&
        guard.head == binding.base.head && guard.committedTree == binding.base.tree,
        "canonical source requires its exact clean committed root, branch, HEAD, index and tree")
    } yield guard
  }
  private def _ancestry_c(core: ActionCall.Core, binding: D.Binding, previous: O.Snapshot): Consequence[Vector[O.HistoryCommit]] = {
    def _walk_(queue: Vector[Vector[String]], seen: Map[String, O.HistoryCommit]): Consequence[Vector[O.HistoryCommit]] =
      queue.headOption match {
        case None => D.invalid("canonical commit does not descend from the effective previous native base")
        case Some(path) => for {
          id <- GitObjectId.parseC(path.last)
          metadata <- E.executeGitC(core, GitOperation.CommitMetadata(id), binding.dependency.workspace).flatMap(_.valueC)
          _ <- _check(metadata.commit == id, "canonical ancestry crossed its selected commit")
          value = O.HistoryCommit(id.value, metadata.tree.value, metadata.parents.map(_.value))
          cache = seen.updated(value.identity, value)
          result <- if (value.identity == previous.head) Consequence.success(path.map(cache))
            else _walk_(queue.tail ++ value.parents.filterNot(p => cache.contains(p) || path.contains(p) ||
              queue.tail.exists(_.last == p)).map(path :+ _), cache)
        } yield result
      }
    _walk_(Vector(Vector(binding.base.head)), Map.empty).flatMap(lineage =>
      _check(lineage.head.tree == binding.base.tree && lineage.last.tree == previous.tree,
        "canonical ancestry must prove both exact native commit/tree pairs").map(_ => lineage))
  }
  private def _reference(from: InstanceRecord): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(from.identity.value + ":" + causation + from.revision.value, "1")
  private def _cause(source: Source): String = causation + source.pending.map(_.continuation.identity).getOrElse(source.from.revision.value.toString)

  private def _target_for_c(source: Source, d: F.Declaration, core: ActionCall.Core, proposal: Proposal): Consequence[R.Target] = for {
    _ <- _check(proposalValid(proposal) && source.from == source.session.current,
      "canonical source requires its actual latest native frontier and closed proposal")
    _ <- source.controller.adoptCanonicalDependencySourceC(ContextReference("canonical-description-eligibility", "1"))
    _ <- _check(proposal.workerLifecycle.nonEmpty == source.pending.nonEmpty,
      "pending work requires explicit prior-worker termination and acceptance of unknown external effects")
    binding <- d.dependencySourceRevisions.filter(b => ContextReference(b.identity, b.revision.toString) == proposal.source.binding) match {
      case Vector(value) => Consequence.success(value)
      case _ => D.invalid("canonical source requires one exact independently declared binding identity/revision")
    }
    _ <- _check(d.dependencySourceConsumptions.contains(proposal.source.consumption), "canonical consumption is not declared by this host")
    guard <- observeC(core, binding, proposal.source.excludedPaths)
    component = core.component.get.core.instanceId.canonicalKey
    participant = source.session.participantIdentity
    formal <- proposal.evidence match {
      case SourceEvidence.Local(observation) =>
        LocalPublicationSourceApplicability.currentC(core, observation, binding, d.localPublication)
          .map(_ => Option.empty[Release.Observation])
      case SourceEvidence.Formal(reference) => for {
        _ <- _check(source.inspectionFrontier.nonEmpty && source.pending.isEmpty,
          "formal release source requires its unissued reconstructed InspectCandidate frontier")
        installation <- d.dependencySourceRevision.map(Consequence.success).getOrElse(
          Consequence.securityPermissionDenied("formal release source requires the trusted native evidence reader"))
        _ <- installation.validateC
        observation <- installation.evidence.formalReleaseC(core, reference)
        _ <- _check(observation.reference == reference && Release.matches(observation,
          Release.context(component, source.session.current.identity.value, participant, binding), binding),
          "formal release evidence crosses its reference, Session, participant, registered repository/component or source commit/tree")
      } yield Some(observation)
    }
    old = source.previousDirection.orElse(source.originalDirection).map(_.target.binding).getOrElse(source.predecessor.binding)
    lineage <- _ancestry_c(core, binding, old.base)
    process <- GoalPhasePrerequisitePublicationRecovery.processPolicyC(d, core)
    primaryroot <- G.rootC(core)
    _ <- _check(primaryroot == d.target.root.toString, "canonical selection crosses the primary root")
    _ <- source.inspectionFrontier.fold(Consequence.unit)(frontier => X.observeC(d, core).flatMap(observed =>
      _check(inspectionFrontierValid(frontier) && observed == frontier.reconstruction.observation,
        "canonical inspection source requires its exact clean reconstructed primary HEAD, tree and index")))
    origin = Origin(component, participant,
      GoalPhaseCandidateRecovery.controllerSnapshot(source.controller), source.approvals,
      source.originalDirection, source.previousDirection, source.pending, proposal, primaryroot, process, lineage,
      source.historicalFailure, source.historicalPublicationFailure, source.acceptedSourcePrefix, source.inspectionFrontier, formal)
    target = R.Target(if (proposal.schemaVersion == applicabilityProposalSchema) {
      if (source.historicalPublicationFailure.nonEmpty || source.acceptedSourcePrefix.nonEmpty)
        R.canonicalApplicabilitySuccessorSchema else R.canonicalApplicabilitySchema
      } else if (source.historicalPublicationFailure.nonEmpty || source.acceptedSourcePrefix.nonEmpty)
        R.canonicalSuccessorSchema else R.canonicalSchema, source.session.current.identity.value, "", source.from.revision.value.toString,
      source.from.revision.value.toString, source.controller.plan, source.controller.plan.steps(source.controller.cursor).identity,
      source.controller.generation, source.controller.base, source.controller.completed,
      GoalPhaseRepairProgress.snapshot(source.controller), source.requestingResult, source.predecessor, source.ancestors,
      proposal.source, binding, source.originalDirection.flatMap(_.target.predecessorGuard), guard, canonicalOrigin = Some(origin))
    _ <- _target_failure(target) match {
      case None => Consequence.unit
      case Some(clause) => D.invalid("canonical selection crosses actual source, native Plan, approvals, programs or qualification [clause=" + clause + "]")
    }
  } yield target

  def describeC(source: Source, d: F.Declaration, core: ActionCall.Core, raw: Record):
    Consequence[V.GoalPhaseDependencySourceRevisionDescriptionResult] = for {
    proposal <- proposalC(raw)
    target <- _target_for_c(source, d, core, proposal)
  } yield V.GoalPhaseDependencySourceRevisionDescriptionResult(target.sessionId, "direction-required", R.message,
    core.component.get.core.instanceId.canonicalKey, R.targetRecord(target), choicesFor(target), R.adoptionOperation)

  def currentC(direction: R.Direction, d: F.Declaration, core: ActionCall.Core): Consequence[Unit] =
    _current_c(direction, d, core, None)
  /** The caller supplies an actual native-walked host Direction. This relation
    * carries source-policy compatibility through later ordinary review/closure;
    * it grants no further publication and never compares a closed primary HEAD.
    */
  private[admission] def currentC(direction: R.Direction, d: F.Declaration, core: ActionCall.Core,
    host: GoalPhasePrerequisitePublicationHostRecovery.Saved): Consequence[Unit] =
    _current_c(direction, d, core, Some(host))

  /** A current registration view only. Literal historical declarations remain
    * stored, and native traversal must independently authenticate Direction. */
  private[admission] def currentRegistrationsC(direction: R.Direction, declarations: Vector[R.ConsumptionRecord]):
    Consequence[Vector[R.ConsumptionRecord]] = {
    def _children_(current: R.Direction): Vector[R.Direction] = current.target.canonicalOrigin.toVector.flatMap(origin =>
      origin.originalDirection.toVector ++ origin.previousDirection.toVector).distinct
    def _has_successor_(current: R.Direction): Boolean = Set(R.canonicalSuccessorSchema,
      R.canonicalApplicabilitySuccessorSchema)(current.target.schemaVersion) ||
      _children_(current).exists(_has_successor_)
    def _same_boundary_(child: R.Direction, parent: R.Direction): Boolean =
      child.target.sessionId == parent.target.sessionId && child.target.primaryBase == parent.target.primaryBase &&
        child.target.plan.identity == parent.target.plan.identity && child.target.plan.phase == parent.target.plan.phase &&
        child.target.plan.repository == parent.target.plan.repository && child.target.predecessor == parent.target.predecessor &&
        child.target.binding.identity == parent.target.binding.identity && child.target.binding.requester == parent.target.binding.requester &&
        child.target.binding.dependency.identity == parent.target.binding.dependency.identity &&
        child.target.binding.dependency.repository == parent.target.binding.dependency.repository
    def _ancestors_(current: R.Direction): Consequence[Vector[R.ConsumptionRecord]] =
      _children_(current).foldLeft(Consequence.success(Vector.empty[R.ConsumptionRecord])) { (prior, parent) => for {
        values <- prior
        _ <- _check(R.directionValid(parent) && _same_boundary_(current, parent) &&
          BigInt(parent.target.sourceRevision) < BigInt(current.target.sourceRevision),
          "canonical registration view crosses its literal older source lineage")
        ancestors <- _ancestors_(parent)
      } yield values ++ Vector(parent.target.proposal.consumption) ++ ancestors }
    for {
      _ <- _check(R.directionValid(direction), "canonical registration view requires a valid current direction")
      _ <- _check(declarations != null && declarations.forall(R.consumptionValid) && declarations.distinct.size == declarations.size,
        "canonical registration view refuses null, malformed or duplicate declarations")
      result <- if (!_has_successor_(direction)) Consequence.success(declarations) else for {
        ancestors <- _ancestors_(direction)
        historical = ancestors.filterNot(_ == direction.target.proposal.consumption).toSet
      } yield declarations.filterNot(historical.contains)
    } yield result
  }
  private[admission] def currentPublicationC(core: ActionCall.Core, origin: Origin,
    binding: D.Binding, policy: Option[LocalPublicationRuntime.Policy]): Consequence[Unit] =
    origin.selection.localPublication match {
      case Some(observation) => LocalPublicationSourceApplicability.currentC(core, observation, binding, policy)
      case None => Consequence.unit // The finalized Direction carries the admitted facts; live source observation still runs.
    }

  private def _current_c(direction: R.Direction, d: F.Declaration, core: ActionCall.Core,
    host: Option[GoalPhasePrerequisitePublicationHostRecovery.Saved]): Consequence[Unit] = for {
    _ <- _check(R.directionValid(direction) && direction.target.canonicalOrigin.nonEmpty,
      "canonical freshness requires its actual retained direction")
    target = direction.target
    _ <- _check(d.dependencySourceRevisions.contains(target.binding) &&
      d.dependencySourceConsumptions.contains(target.proposal.consumption), "canonical host binding changed")
    guard <- observeC(core, target.binding, target.proposal.excludedPaths)
    _ <- currentPublicationC(core, target.canonicalOrigin.get, target.binding, d.localPublication)
    process <- GoalPhasePrerequisitePublicationRecovery.processPolicyC(d, core)
    expected <- host match {
      case None => Consequence.success(target.canonicalOrigin.get.processPolicy)
      case Some(saved) =>
        val recovery = saved.direction.target
        val correction = recovery.canonicalProgramCorrection
        _check(saved.record != null && saved.direction.choice == GoalPhasePrerequisitePublicationHostRecovery.authorize &&
          GoalPhasePrerequisitePublicationHostRecovery.isCanonicalTargetSchema(recovery.schemaVersion) &&
          GoalPhasePrerequisitePublicationHostRecovery.directionValid(saved.direction) &&
          recovery.candidate.dependencySourceCapture.exists(_.direction == direction) &&
          correction.exists(c => c.oldProcessPolicy == target.canonicalOrigin.get.processPolicy &&
            GoalPhaseCanonicalPublicationProgramCorrection.matches(c, recovery.candidate, recovery.failed.request.target)),
          "canonical source policy correction lacks its exact native host Direction relation")
          .map(_ => correction.get.correctedProcessPolicy)
    }
    _ <- _check(guard == target.preStageGuard,
      "canonical source or actual consumption policy changed")
    basis <- GoalPhaseCanonicalCheckConsumption.basisC(direction)
    registrations <- currentRegistrationsC(direction, d.dependencySourceConsumptions)
    _ <- GoalPhaseCanonicalCheckConsumption.policyC(basis, expected, process,
      registrations, d.phaseValidationPolicy)
  } yield ()

  def adoptC(source: Source, d: F.Declaration, core: ActionCall.Core, input: V.GoalPhaseDependencySourceRevisionAdoptionInput):
    Consequence[V.GoalPhaseDependencySourceRevisionAdoptionResult] = for {
    supplied <- R.targetC(input.target)
    _ <- _check(supplied.canonicalOrigin.nonEmpty && input.sessionId == supplied.sessionId &&
      choicesFor(supplied).contains(input.choice) && _exact(input.rationale) && input.reference != null,
      "canonical direction input is incomplete or crossed")
    result <- if (input.choice == "Defer") Consequence.success(V.GoalPhaseDependencySourceRevisionAdoptionResult(
      input.sessionId, false, "deferred", "No canonical source direction was stored")) else for {
      actual <- _target_for_c(source, d, core, supplied.canonicalOrigin.get.selection)
      _ <- _check(actual == supplied, "canonical source target is stale or changed")
      reused = if (input.choice == choice && source.pending.isEmpty) authorityReuse(actual) else None
      directive <- reused match {
        case Some(_) => Consequence.success(_successor_reference(actual))
        case None => for {
          installation <- d.dependencySourceRevision.map(Consequence.success).getOrElse(
            Consequence.securityPermissionDenied("canonical source requires independent Human evidence"))
          _ <- installation.validateC
          human = ContextReference(input.reference.identity, input.reference.revision)
          binding <- R.bindingC(actual.canonicalOrigin.get.componentInstance, actual, input.choice, input.rationale,
            source.session.participantIdentity, human)
          _ <- installation.evidence.admitC(core, human, binding)
        } yield human
      }
      state <- source.controller.adoptCanonicalDependencySourceC(directive)
      direction = R.Direction(actual, directive, source.session.participantIdentity, input.rationale, Some(input.choice))
      entry = F.history(source.from, "phase." + state.stage.toString, _cause(source))
      _ <- source.pending match {
        case None => for {
          adapter <- source.session.storage.bindMechanicalC(F.advanceOperation, codec)
          _ <- adapter.executeC(WorkflowMechanicalTransition.Intent(d.configuration, _reference(source.from), source.from,
            source.from.revision, entry, TypedValue(codec.typeIdentity, Checkpoint(direction, reused))),
            ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](()))(using core.executionContext)
        } yield ()
        case Some(pending) => for {
          adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, S.inputCodec, codec)
          observed <- adapter.inspectC(ContinuationIdentity(pending.continuation.identity), source.from.identity)(using core.executionContext)
            .flatMap(_.map(Consequence.success).getOrElse(D.invalid("canonical pending work is absent")))
          _ <- _check(observed.current == source.from && observed.entityRevision.value.toString == pending.entityRevision &&
            observed.continuation.status == ContinuationRuntimePersistence.Status.Available && observed.continuation.claimId.isEmpty &&
            observed.issued.current.isInstanceOf[WorkflowContinuation.WorkOrder[?]], "canonical pending work is live, claimed or changed")
          _ <- adapter.executeC(ContinuationIdentity(pending.continuation.identity), source.from.revision,
            observed.entityRevision, source.from, entry, TypedValue(codec.typeIdentity, Checkpoint(direction, reused)))(using core.executionContext)
        } yield ()
      }
    } yield V.GoalPhaseDependencySourceRevisionAdoptionResult(input.sessionId, true, "dependency-source-revision-adopted", R.message)
  } yield result

  /** Read-only reconstruction uses historical native facts, never current bytes. */
  def retainedC(source: Source, d: F.Declaration, core: ActionCall.Core): Consequence[Option[Saved]] = for {
    found <- source.pending match {
      case None => for {
        adapter <- source.session.storage.bindMechanicalC(F.advanceOperation, codec)
        retained <- adapter.loadRetainedC(_reference(source.from))(using core.executionContext)
      } yield retained.map(v => (v.receipt.payload.value, v.receipt.next))
      case Some(pending) => for {
        adapter <- source.session.storage.bindWorkOrderSupersessionC(F.completionOperation, S.inputCodec, codec)
        retained <- adapter.loadRetainedC(ContinuationIdentity(pending.continuation.identity), source.from.identity)(using core.executionContext)
        selected <- retained match {
          case None => Consequence.success(Option.empty[(Checkpoint, InstanceRecord)])
          case Some(v) => GoalPhaseNativeHistory.prefixC(source.session.current, v.receipt.nextRevision)
            .map(record => Some((v.receipt.payload, record)))
        }
      } yield selected
    }
    result <- found match {
      case None => Consequence.success(Option.empty[Saved])
      case Some((checkpoint, record)) => for {
        _ <- _check(codec.decode(codec.encode(checkpoint)).contains(checkpoint), "retained canonical authority relation is invalid")
        direction = checkpoint.direction
        _ <- _check(R.directionValid(direction), "retained canonical direction is invalid")
        t = direction.target
        o = t.canonicalOrigin.get
        _ <- _check(t.sessionId == source.from.identity.value && t.sourceRevision == source.from.revision.value.toString &&
          t.plan == source.controller.plan && t.primaryBase == source.controller.base && t.completed == source.controller.completed &&
          t.generation == source.controller.generation && t.repairProgress == GoalPhaseRepairProgress.snapshot(source.controller) &&
          t.requestingResult == source.requestingResult && t.predecessor == source.predecessor && t.ancestors == source.ancestors &&
          o.controller == GoalPhaseCandidateRecovery.controllerSnapshot(source.controller) && o.approvals == source.approvals &&
          o.originalDirection == source.originalDirection && o.previousDirection == source.previousDirection && o.pending == source.pending &&
          o.historicalFailure == source.historicalFailure &&
          o.historicalPublicationFailure == source.historicalPublicationFailure && o.acceptedSourcePrefix == source.acceptedSourcePrefix &&
          o.inspectionFrontier == source.inspectionFrontier &&
          o.componentInstance == core.component.get.core.instanceId.canonicalKey && o.participant == source.session.participantIdentity &&
          direction.participant == source.session.participantIdentity, "canonical history crosses its actual native predecessor")
        state <- source.controller.adoptCanonicalDependencySourceC(direction.directive)
        expected <- source.from.appendC(source.from.revision, F.history(source.from, "phase." + state.stage.toString, _cause(source)))
        _ <- _check(record == expected, "canonical history is not the actual contiguous native transition")
      } yield Some(Saved(direction, state, record))
    }
  } yield result
}
