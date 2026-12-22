package org.simplemodeling.textus.smworkflow.admission

import io.circe.Json
import io.circe.jawn.JawnParser
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.datastore.{ComponentRecordStorage, DataStore}
import org.goldenport.cncf.unitofwork.ExecUowM
import org.goldenport.cncf.workflow.ContextReference
import org.goldenport.record.Record
import GoalPhaseNativeReviewAttempt as A
import GoalPhaseNativeWork as W

/** Immutable ownership and outcome retained alongside the unchanged WorkOrder suspension.
  * @since   Nov. 30, 2026
  *  version Nov. 30, 2026
  * @version Dec. 23, 2026
  */
private[admission] object GoalPhaseSuspendedReviewRoute {
  /** The earlier binding identifies records saved before a release kept the
    * API assignment of its unstarted attempt.
    */
  final case class Scope(resource: String, binding: A.Binding, earlier: Option[A.Binding] = None)
  final case class Saved(native: Boolean, outcome: Option[A.Outcome])
  final case class Storage(storeName: String, collection: DataStore.CollectionId)

  /** A caller fallback reissues the same review for Codex. A release still
    * follows the API assignment of the attempt that never started.
    */
  def scope(resource: String, original: A.Binding, input: W.Request): Scope = {
    def _uses_api_(profile: Option[GoalPhaseOperatingProfiles.Capture]) =
      profile.flatMap(_.dispatchDecision).exists(_.transport == "api")
    val current = original.copy(profile = input.operatingProfile)
    if (_uses_api_(original.profile) && !_uses_api_(input.operatingProfile)) Scope(resource, original, Some(current))
    else Scope(resource, current)
  }

  def storage(storeName: String, continuations: DataStore.CollectionId): Option[Storage] = continuations match {
    case DataStore.CollectionId.EntityStore(collection) =>
      Some(Storage(storeName, DataStore.CollectionId.EntityStore(collection.copy(name = "common_evidence"))))
    case _ => None
  }

  private val _schema = "sm-workflow.suspended-review-route.v1"
  private val _prefix = "goal-phase-suspended-review:"
  private val _field = "commonEvidencePayload"
  private val _parser = JawnParser(allowDuplicateKeys = false)

  def resultReference(scope: Scope): ContextReference = ContextReference(_key(scope, "outcome"), "1")
  def correctionReference(scope: Scope): ContextReference = ContextReference(_key(scope, "scope-correction"), "1")
  def ownsReference(reference: ContextReference): Boolean =
    reference.identity.startsWith(_prefix)

  def loadC(core: ActionCall.Core, policy: Storage, scope: Scope): Consequence[Option[Saved]] =
    scope.earlier.map(binding => Scope(scope.resource, binding)).fold(_load_saved_c(core, policy, scope)) { earlier =>
      for {
        selection <- _scope_c(earlier)
        owner <- _load_c(core, policy, _key(scope, "owner"))
        saved <- _load_saved_c(core, policy, if (owner.exists(row => row == _ownership(selection,
          row.hcursor.get[String]("invocation").toOption))) earlier else scope)
      } yield saved
    }

  private def _load_saved_c(core: ActionCall.Core, policy: Storage, scope: Scope): Consequence[Option[Saved]] = for {
    selection <- _scope_c(scope)
    owner <- _load_c(core, policy, _key(scope, "owner"))
    result <- _load_c(core, policy, resultReference(scope).identity)
    retained <- (owner, result) match {
      case (None, None) => Consequence.success(None)
      case (Some(row), evidence) if row == _ownership(selection, None) && evidence.isEmpty =>
        Consequence.success(Some(Saved(native = false, outcome = None)))
      case (Some(row), evidence) => for {
        nonce <- row.hcursor.get[String]("invocation").toOption.filter(_exact)
          .map(Consequence.success).getOrElse(_invalid("saved native ownership has no invocation"))
        _ <- _require_c(row == _ownership(selection, Some(nonce)), "saved ownership crosses the review")
        outcome <- evidence match {
          case None => Consequence.success(None)
          case Some(value) => _decode_outcome_c(scope, selection, nonce, value).map(Some(_))
        }
      } yield Some(Saved(native = true, outcome = outcome))
      case (None, Some(_)) => _invalid("saved outcome has no execution ownership")
    }
  } yield retained

  def claimC(core: ActionCall.Core, policy: Storage, scope: Scope): Consequence[String] = for {
    selection <- _scope_c(scope)
    retained <- loadC(core, policy, scope)
    _ <- _require_c(retained.isEmpty, "execution ownership has already been recorded")
    nonce = core.executionContext.idGeneration.opaqueId("sm-workflow-suspended-review")
    _ <- _require_c(_exact(nonce), "execution invocation is invalid")
    _ <- _create_c(core, policy, _key(scope, "owner"), _ownership(selection, Some(nonce)))
  } yield nonce

  def saveC(core: ActionCall.Core, policy: Storage, scope: Scope,
    outcome: A.Outcome, nonce: String): Consequence[Unit] = for {
    selection <- _scope_c(scope)
    _ <- _require_c(_exact(nonce), "execution invocation is invalid")
    owner <- _load_c(core, policy, _key(scope, "owner"))
    _ <- _require_c(owner.contains(_ownership(selection, Some(nonce))), "result differs from admitted execution ownership")
    record = _outcome(scope, selection, nonce, outcome)
    _ <- _decode_outcome_c(scope, selection, nonce, record)
    _ <- _create_c(core, policy, resultReference(scope).identity, record)
  } yield ()

  def stageExternalC(core: ActionCall.Core, policy: Storage, scope: Scope): Consequence[ExecUowM[Unit]] = for {
    selection <- _scope_c(scope)
    retained <- loadC(core, policy, scope)
    _ <- _require_c(retained.isEmpty, "execution ownership has already been recorded")
    store <- _store_c(core, policy, _key(scope, "owner"))
    staged <- store.stageCreateC(_row(_ownership(selection, None)))
  } yield staged

  /** An independently retained provider result remains immutable. Only the
    * separately verified, deterministic scope projection can be used here.
    */
  def correctionC(core: ActionCall.Core, policy: Storage, scope: Scope, raw: A.Outcome,
    corrected: W.Result, create: Boolean): Consequence[ContextReference] = for {
    selection <- _scope_c(scope)
    original <- loadC(core, policy, scope)
    _ <- _require_c(raw.status == "completed" && original.contains(Saved(native = true, outcome = Some(raw))),
      "scope correction requires its exact retained native result")
    encoded = W.resultCodec.encode(corrected)
    _ <- _require_c(W.resultCodec.decode(encoded).contains(corrected), "scope correction is not a canonical result")
    reference = correctionReference(scope)
    payload = Json.obj("schemaVersion" -> Json.fromString(_schema), "kind" -> Json.fromString("scope-correction"),
      "selection" -> selection, "rawOutcome" -> Json.fromString(resultReference(scope).identity),
      "correctedResult" -> encoded)
    retained <- _load_c(core, policy, reference.identity)
    _ <- retained match {
      case None if create => _create_c(core, policy, reference.identity, payload).recoverWith { _ =>
        _load_c(core, policy, reference.identity)
          .flatMap(value => _require_c(value.contains(payload), "scope correction persistence is unconfirmed"))
      }
      case Some(value) if value == payload => Consequence.unit
      case _ => _invalid("expected retained review scope correction is unavailable or differs")
    }
  } yield reference

  private def _key(scope: Scope, kind: String): String =
    _prefix + Base64.getUrlEncoder.withoutPadding.encodeToString(
      Json.arr(Json.fromString(scope.binding.continuation), Json.fromLong(scope.binding.revision))
        .noSpaces.getBytes(UTF_8)) + ":" + kind

  private def _scope_c(scope: Scope): Consequence[Json] = {
    val attempt = A.codec.encode(A.Attempt(scope.binding, None))
    for {
      _ <- _require_c(_exact(scope.resource), "issued WorkOrder resource is absent")
      _ <- A.codec.decode(attempt).fold(_invalid, _ => Consequence.unit)
    } yield Json.obj("workResource" -> Json.fromString(scope.resource), "attempt" -> attempt)
  }

  private def _ownership(selection: Json, nonce: Option[String]): Json = Json.obj(
    "schemaVersion" -> Json.fromString(_schema),
    "kind" -> Json.fromString(if (nonce.nonEmpty) "native" else "external"),
    "selection" -> selection
  ).mapObject(fields => nonce.fold(fields)(value => fields.add("invocation", Json.fromString(value))))

  private def _outcome(scope: Scope, selection: Json, nonce: String, outcome: A.Outcome): Json = Json.obj(
    "schemaVersion" -> Json.fromString(_schema),
    "kind" -> Json.fromString("outcome"),
    "selection" -> selection,
    "invocation" -> Json.fromString(nonce),
    "attempt" -> A.codec.encode(A.Attempt(scope.binding, Some(outcome)))
  )

  private def _decode_outcome_c(scope: Scope, selection: Json, nonce: String, value: Json): Consequence[A.Outcome] = for {
    attempt <- value.hcursor.downField("attempt").focus.flatMap(A.codec.decode(_).toOption).map(Consequence.success)
      .getOrElse(_invalid("saved outcome has no valid review attempt"))
    outcome <- attempt.outcome.map(Consequence.success).getOrElse(_invalid("saved outcome has no actual result"))
    _ <- _require_c(value == _outcome(scope, selection, nonce, outcome), "saved outcome crosses its review or invocation")
  } yield outcome

  private def _store_c(core: ActionCall.Core, policy: Storage,
    key: String): Consequence[ComponentRecordStorage] =
    ComponentRecordStorage.bindForCallC(core, policy.storeName, policy.collection, DataStore.StringEntryId(key))

  private def _row(value: Json): Record = Record.data(_field -> value.noSpaces)

  private def _load_c(core: ActionCall.Core, policy: Storage, key: String): Consequence[Option[Json]] =
    _store_c(core, policy, key).flatMap(_.loadC()).flatMap {
      case None => Consequence.success(None)
      case Some(row) => row.getString(_field).flatMap(_parser.parse(_).toOption)
        .map(value => Consequence.success(Some(value))).getOrElse(_invalid("saved review record is malformed"))
    }

  private def _create_c(core: ActionCall.Core, policy: Storage, key: String, value: Json): Consequence[Unit] = for {
    store <- _store_c(core, policy, key)
    _ <- store.createC(_row(value))
    saved <- _load_c(core, policy, key)
    _ <- _require_c(saved.contains(value), "recorded review effect has no matching readback")
  } yield ()

  private def _exact(value: String): Boolean =
    value != null && value.nonEmpty && value.trim == value && !value.exists(_.isControl)

  private def _require_c(condition: Boolean, message: String): Consequence[Unit] =
    if (condition) Consequence.unit else _invalid(message)

  private def _invalid[T](message: String): Consequence[T] =
    Consequence.stateConflict("Suspended review: " + message)
}
