package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Decoder, Encoder, Json}
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Clock
import java.util.Base64
import scala.util.control.NonFatal
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.security.SecuritySubject
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.Record
import GoalPhaseOrderedProgression.Snapshot

/** Records the semantic prompt at the typed runner input boundary of one native attempt.
  * @since   Dec. 30, 2026
  * @version Dec. 30, 2026
  */
private[admission] object GoalPhaseProviderMaterials {
  val viewPrefix = "native-provider-materials:"
  val sourcePrefix = "goal-phase-provider-materials:"
  private val _phase = "goal-phase-provider-materials"
  private val _prompt = "semantic-prompt"
  private val _observation = "runner-observation"
  private val _repair_scope = "step-repair-generation"
  private val _review_kinds = Set("ReviewStep", "ReviewPhase")
  private val _body_states = Set("archived", "omitted", "unavailable")
  private val _boundaries = Set("prepared", "runner-input-accessed", "runner-reply-bound")
  private val _credential_formats =
    """(?i)(?:-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----|\b(?:sk-(?:proj-)?[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]{16,}|AKIA[A-Z0-9]{16})\b|\b(?:Bearer|Basic)\s+[A-Za-z0-9+/_.=-]{12,}|(?:https?|ssh)://[^\s:/@]+:[^\s/@]+@)""".r
  private val _credential_assignment =
    """(?i)\b(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|password|authorization)\b[\\"']*\s*[:=]\s*[\\"']*[A-Za-z0-9+/_.=-]{8,}""".r

  final case class Context(session: String, work: String, kind: String, candidate: Snapshot, checksReceipt: String,
    step: Option[String] = None, generation: Option[Long] = None,
    repository: Option[String] = None, phase: Option[String] = None)
  private[admission] final case class Owner(component: String, participant: String, context: Context, attempt: String)
  private final case class Observation(bodyStatus: String, bodyOmission: Option[String],
    boundary: String, disposition: Option[String], runnerWorkIdentity: Option[String] = None)
  private type Archived = Option[(CommonEvidence.Allocation, Option[CommonEvidence.Observation])]
  private given Encoder[Snapshot] = deriveEncoder
  private given Decoder[Snapshot] = deriveDecoder
  private given Encoder[Context] = deriveEncoder[Context].mapJson(_.mapObject(_.filter { (key, value) =>
    !Set("step", "generation", "repository", "phase")(key) || !value.isNull
  }))
  private given Decoder[Context] = deriveDecoder
  private given Encoder[Owner] = deriveEncoder
  private given Decoder[Owner] = deriveDecoder
  private given Encoder[Observation] = deriveEncoder[Observation].mapJson(_.mapObject(_.filter { (key, value) =>
    key != "runnerWorkIdentity" || !value.isNull
  }))
  private given Decoder[Observation] = deriveDecoder

  def validAttempt(attempt: String): Boolean =
    WorkflowAiDispatch.WorkflowAiId.isValidValue(attempt) &&
      attempt.matches("[A-Za-z0-9](?:[A-Za-z0-9._:+~*-]|%[A-F0-9]{2})*")

  def contextForWork(work: String, input: GoalPhaseNativeWork.Request): Option[Context] = {
    val direct = input.candidate.zip(input.checksReceipt)
    val subject = if (_review_kinds(input.kind)) direct
    else if (input.kind == "RepairStep") {
      val retained = input.checkFailure match {
        case Some(failure) => Option.when(failure.initialPhaseRepair.isEmpty && failure.stepTestReportRepair.isEmpty &&
          input.stepIdentity.contains(failure.validation.step) && GoalPhaseNativeValidation.repairable(failure.validation))(
          failure.validation.candidate -> GoalPhaseCompilePackage.validationSource(input.instanceIdentity, failure.validation).identity)
        case None => input.stepIdentity.flatMap { step =>
          val reviews = input.review.toVector.flatMap(_.priorReviews)
            .filter(prior => prior.kind == "ReviewStep" && prior.step.contains(step))
          val latest = reviews.map(_.generation).maxOption.toVector.flatMap(generation =>
            reviews.filter(_.generation == generation)).distinct
          latest match {
            case Vector(prior) if prior.result.outcome == "repair" => Some(prior.candidate -> prior.checksReceipt)
            case _ => None
          }
        }
      }
      retained.filter((candidate, receipt) => input.candidate.forall(_ == candidate) && input.checksReceipt.forall(_ == receipt))
    } else None
    subject.map { (candidate, receipt) =>
      val repair = input.kind == "RepairStep" && input.stepIdentity.nonEmpty
      Context(input.instanceIdentity, work, input.kind, candidate, receipt, input.stepIdentity.filter(_ => repair),
        Option.when(repair)(input.generation), Some(input.selectedPlan.repository), Some(input.selectedPlan.phase))
    }
  }

  def observeC(core: ActionCall.Core, context: Context, attempt: String, prompt: String)(
    run: (() => Consequence[String]) => Consequence[WorkflowAiDispatch.GenericOutcome]
  ): Consequence[WorkflowAiDispatch.GenericOutcome] = {
    val resolved = _best_effort { (for {
      owner <- _owner_c(core, context, attempt)
      policy <- _policy_c(core)
    } yield policy.map(p => (owner, CommonEvidence.storage(core, p), p, core.executionContext.clock))).toOption.flatten }
    resolved.fold(run(() => Consequence.success(prompt))) { (owner, store, policy, clock) =>
      observeWithStorageC(store, policy, owner, prompt, clock)(run)
    }
  }

  private[admission] def observeWithStorageC(store: CommonEvidence.Storage, policy: CommonEvidence.Policy,
    owner: Owner, prompt: String, clock: Clock)(
    run: (() => Consequence[String]) => Consequence[WorkflowAiDispatch.GenericOutcome]
  ): Consequence[WorkflowAiDispatch.GenericOutcome] = {
    val key = _archive_owner(owner)
    val prepared = _best_effort {
      val observation = _archives_c(store, policy, owner).map { (body, previous) =>
        if (body.nonEmpty || previous.nonEmpty) None else Some(_prepare(store, policy, key, prompt, clock))
      }
      observation.toOption.flatten
    }
    val accessed = new java.util.concurrent.atomic.AtomicBoolean(false)
    var outcome = Option.empty[WorkflowAiDispatch.GenericOutcome]
    try {
      val result = run(() => {
        accessed.set(true)
        Consequence.success(prompt)
      })
      outcome = result.toOption
      result
    } finally {
      prepared.foreach { value =>
        _best_effort {
          val reply = accessed.get() && outcome.exists(response => response.disposition.answered &&
            !WorkflowAiDispatch.unresolvedApi(response) && response.metadata.get("ai.task.id").contains(owner.attempt))
          val status = value.copy(
            boundary = if (reply) "runner-reply-bound" else if (accessed.get()) "runner-input-accessed" else "prepared",
            disposition = outcome.map(_.disposition.wire),
            runnerWorkIdentity = Option.when(_logical_repair(owner.context))(owner.context.work))
          CommonEvidence.archiveManagedC(store, policy, _source(key, _observation), status.asJson.noSpaces, "identity", clock).toOption
        }
      }
    }
  }

  private def _prepare(store: CommonEvidence.Storage, policy: CommonEvidence.Policy,
    owner: Owner, prompt: String, clock: Clock): Observation =
    if (!CommonEvidence.validText(prompt))
      Observation("omitted", Some("invalid-semantic-prompt"), "prepared", None)
    else if (prompt.length > WorkflowAiDispatch.reviewMaximumBytes ||
        prompt.getBytes(UTF_8).length > WorkflowAiDispatch.reviewMaximumBytes)
      Observation("omitted", Some("semantic-prompt-size-limit"), "prepared", None)
    else if (!GoalPhaseReviewMaterial.maySupply(prompt) || _credential_formats.findFirstIn(prompt).nonEmpty ||
        _credential_assignment.findFirstIn(prompt).nonEmpty)
      Observation("omitted", Some("credential-bearing-material"), "prepared", None)
    else {
      val archived = CommonEvidence.archiveManagedC(store, policy, _source(owner, _prompt), prompt, "identity", clock)
        .toOption.exists { case (state, confirmed) =>
          state.status == "stored" && confirmed.exists(_._2.status == "stored")
        }
      if (archived) Observation("archived", None, "prepared", None)
      else Observation("unavailable", Some("managed-archive-unconfirmed"), "prepared", None)
    }

  private def _best_effort[A](body: => Option[A]): Option[A] =
    try body catch { case NonFatal(_) => None }

  def admitSourceC(source: CommonEvidence.Source, core: ActionCall.Core): Consequence[Unit] = for {
    owner <- _source_owner_c(source)
    _ <- if (core.action.request.operation == "archiveEvidenceBatch")
      Consequence.securityPermissionDenied("Provider materials can only be archived by the GoalPhase runner observer")
      else Consequence.unit
    component <- core.component.map(Consequence.success).getOrElse(_invalid("Component is unavailable"))
    _ <- if (component.core.instanceId.canonicalKey == owner.component) Consequence.unit
      else Consequence.securityPermissionDenied("Provider materials belong to another Component")
    _ <- GoalPhaseParticipantAdmission.admitC(owner.participant, core.executionContext)
  } yield ()

  def readC(core: ActionCall.Core, context: Context, attempt: String): Consequence[Record] = for {
    owner <- _owner_c(core, context, attempt)
    record <- _policy_c(core).flatMap {
      case Some(policy) => readWithStorageC(CommonEvidence.storage(core, policy), policy, owner)
      case None => Consequence.success(unavailable(attempt, "managed-evidence-disabled"))
    }.recoverWith(_ => Consequence.success(unavailable(attempt, "managed-evidence-unavailable")))
  } yield record

  private[admission] def readWithStorageC(store: CommonEvidence.Storage, policy: CommonEvidence.Policy,
    owner: Owner): Consequence[Record] = for {
    records <- _archives_c(store, policy, owner)
    (body, retained) = records
    payload <- retained.filter(_._2.exists(_.status == "stored")).fold(Consequence.success(Option.empty[String]))(
      value => CommonEvidence.payloadC(store, value._1))
    observed <- payload.fold(Consequence.success(Option.empty[Observation])) { value =>
      io.circe.parser.decode[Observation](value).fold(_ => _invalid("observation is malformed"), observation =>
        if (observation.asJson.noSpaces == value && _body_states(observation.bodyStatus) &&
          _boundaries(observation.boundary) && observation.runnerWorkIdentity.forall(_exact) && observation.disposition.forall(wire =>
            WorkflowAiDispatch.Disposition.values.exists(_.wire == wire))) Consequence.success(Some(observation))
        else _invalid("observation is invalid"))
    }
  } yield {
    val reference = body.filter(_._2.exists(_.status == "stored")).map { (allocation, _) =>
      Json.obj("identity" -> allocation.identity.asJson, "revision" -> "1".asJson)
    }
    if (body.isEmpty && retained.isEmpty) unavailable(owner.attempt, "no-observation-for-this-work-and-attempt")
    else {
      val archived = reference.nonEmpty && observed.forall(_.bodyStatus == "archived")
      val status = observed.map(_.bodyStatus).getOrElse(if (archived) "archived" else "unavailable")
      val bodystatus = if (status == "archived" && !archived) "unavailable" else status
      val reason = observed.flatMap(_.bodyOmission)
        .orElse(Option.when(bodystatus == "unavailable")("managed-archive-unconfirmed"))
      val storage = body.orElse(retained).map(_._1.source).toVector.flatMap { source =>
        val scope = Vector("repository" -> (owner.context.repository -> source.repository), "phase" -> (owner.context.phase -> source.phase))
        val fallback = scope.flatMap { case (name, (expected, actual)) => expected match {
          case None => Some(name + "-unavailable")
          case Some(value) if !_segment(value) => Some(name + "-not-a-literal-segment")
          case Some(value) if value != actual => Some(name + "-legacy-storage-scope")
          case _ => None
        } }
        Vector("storageRepository" -> source.repository.asJson, "storagePhase" -> source.phase.asJson) ++
          Option.when(fallback.nonEmpty)("storageScopeFallback" -> fallback.asJson).toVector
      }
      val fields = Vector(
        "view" -> viewPrefix.stripSuffix(":").asJson,
        "status" -> "observed".asJson,
        "attemptIdentity" -> owner.attempt.asJson,
        "workIdentity" -> owner.context.work.asJson,
        "candidate" -> owner.context.candidate.asJson,
        "checksReceipt" -> owner.context.checksReceipt.asJson,
        "dispatchBoundary" -> observed.map(_.boundary).getOrElse("prepared").asJson,
        "runnerDisposition" -> observed.flatMap(_.disposition).asJson,
        "transportDelivery" -> "unobserved".asJson,
        "bodyStatus" -> bodystatus.asJson,
        "bodyOmission" -> reason.asJson,
        "bodyKind" -> _prompt.asJson
      ) ++ storage ++ observed.flatMap(_.runnerWorkIdentity).toVector.map(work => "runnerWorkIdentity" -> work.asJson) ++
        reference.filter(_ => archived).toVector.flatMap(value => Vector(
        "bodyEvidence" -> value,
        "bodyReadOperation" -> "EvidenceService.readEvidence".asJson,
        "bodyRangeOperation" -> "EvidenceService.readEvidenceRange".asJson
      ))
      GoalPhaseNativeMetadata.record(Json.obj(fields*))
    }
  }

  def unavailable(attempt: String, reason: String): Record = GoalPhaseNativeMetadata.record(Json.obj(
    "view" -> viewPrefix.stripSuffix(":").asJson,
    "status" -> "unavailable".asJson,
    "attemptIdentity" -> attempt.asJson,
    "reason" -> reason.asJson,
    "transportDelivery" -> "unobserved".asJson))

  private def _logical_repair(context: Context): Boolean =
    context.kind == "RepairStep" && context.step.nonEmpty && context.generation.nonEmpty

  private def _legacy_owner(owner: Owner): Owner = owner.copy(context = owner.context.copy(step = None, generation = None,
    repository = None, phase = None))

  private def _archive_owner(owner: Owner): Owner =
    if (_logical_repair(owner.context)) owner.copy(context = owner.context.copy(work = _repair_scope))
    else owner.copy(context = owner.context.copy(step = None, generation = None))

  private def _archives_c(store: CommonEvidence.Storage, policy: CommonEvidence.Policy, owner: Owner): Consequence[(Archived, Archived)] = {
    def _read_(key: Owner): Consequence[(Archived, Archived)] = for {
      body <- _loaded_c(store, policy, key, _prompt)
      observation <- _loaded_c(store, policy, key, _observation)
    } yield body -> observation
    val key = _archive_owner(owner)
    val legacy = _legacy_owner(owner)
    _read_(key).flatMap {
      case (None, None) if key != legacy => _read_(legacy)
      case pair => Consequence.success(pair)
    }
  }

  private def _loaded_c(store: CommonEvidence.Storage, policy: CommonEvidence.Policy, owner: Owner,
    output: String): Consequence[Option[(CommonEvidence.Allocation, Option[CommonEvidence.Observation])]] = {
    val source = _source(owner, output)
    for {
      _ <- store.admitSourceC(source)
      retained <- CommonEvidence.loadedC(store, CommonEvidence.identity(source))
      _ <- if (retained.forall { (allocation, _) =>
        allocation.source == source && allocation.host == policy.hostIdentity && allocation.workspace == policy.workspaceIdentity
      }) Consequence.unit else _invalid("archive crosses its retained source or host")
    } yield retained
  }

  private def _owner_c(core: ActionCall.Core, context: Context, attempt: String): Consequence[Owner] = for {
    component <- core.component.map(Consequence.success).getOrElse(_invalid("Component is unavailable"))
    participant = SecuritySubject.from(core.executionContext.security).subjectId
    _ <- GoalPhaseParticipantAdmission.admitC(participant, core.executionContext)
    owner = Owner(component.core.instanceId.canonicalKey, participant, context, attempt)
    _ <- if (_valid_owner(owner) && CommonEvidence.validIdentity(CommonEvidence.identity(_source(_archive_owner(owner), _prompt))))
      Consequence.unit else _invalid("scope is malformed")
  } yield owner

  private def _valid_owner(owner: Owner): Boolean =
    owner != null && owner.context != null && owner.context.candidate != null && validAttempt(owner.attempt) &&
      (_review_kinds(owner.context.kind) || owner.context.kind == "RepairStep") &&
      Vector(owner.component, owner.participant, owner.context.session, owner.context.work, owner.context.checksReceipt).forall(_exact) &&
      owner.context.step != null && owner.context.step.forall(_exact) &&
      owner.context.generation != null && owner.context.generation.forall(_ >= 0L) &&
      owner.context.repository != null && owner.context.repository.forall(_ != null) &&
      owner.context.phase != null && owner.context.phase.forall(_ != null) &&
      Vector(owner.context.candidate.head, owner.context.candidate.tree)
        .forall(value => Option(value).exists(_.matches("(?:[0-9a-f]{40}|[0-9a-f]{64})")))

  private def _exact(value: String): Boolean = value != null && value.nonEmpty && value == value.trim && !value.exists(_.isControl)

  private def _segment(value: String): Boolean = value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,255}")

  private def _policy_c(core: ActionCall.Core): Consequence[Option[CommonEvidence.Policy]] = core.component match {
    case Some(component) => CommonEvidence.resolveForCallC(component.initializationParameters, Vector.empty,
      core.executionContext, component.subsystem.map(_.configuration.configuration.values).getOrElse(Map.empty))
    case None => _invalid("Component is unavailable")
  }

  private def _source(owner: Owner, output: String): CommonEvidence.Source = {
    val encoded = Base64.getUrlEncoder.withoutPadding.encodeToString(owner.asJson.noSpaces.getBytes(UTF_8))
    val context = owner.context
    CommonEvidence.Source(ContextReference(sourcePrefix + encoded, "1"), context.repository.filter(_segment).getOrElse("sm-workflow"),
      context.phase.filter(_segment).getOrElse(_phase), context.step, context.session, output, "prepared")
  }

  private def _source_owner_c(source: CommonEvidence.Source): Consequence[Owner] = {
    val parsed = _best_effort {
      val encoded = source.reference.identity.stripPrefix(sourcePrefix)
      val bytes = Base64.getUrlDecoder.decode(encoded)
      io.circe.parser.decode[Owner](new String(bytes, UTF_8)).toOption.filter { owner =>
        _valid_owner(owner) && _archive_owner(owner) == owner && Set(_prompt, _observation)(source.output) &&
          _source(owner, source.output) == source
      }
    }
    parsed.map(Consequence.success).getOrElse(_invalid("source association is noncanonical"))
  }

  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict("GoalPhase provider materials " + reason)
}
