package org.simplemodeling.textus.smworkflow.admission

import io.circe.{Codec, Json}
import io.circe.jawn.JawnParser
import io.circe.syntax.*
import java.nio.charset.StandardCharsets.UTF_8
import java.text.Normalizer
import java.util.{Base64, Locale}
import java.util.function.Function
import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.datastore.{ComponentRecordStorage, DataStore}
import org.goldenport.cncf.workspace.{WorkspaceFilePath, WorkspaceId}
import org.goldenport.record.Record

/** Workflow-owned reservations and observed provider effects for an issued review. */
private[admission] object GoalPhaseReviewRouteAdmission {
  val capability = "textus-ai.independent-review.v1"
  val property = "textus-ai.independent-review.state-owner"
  private val _contract = "textus-ai.review-state-owner.v1"
  private val _schema = "sm-workflow.review-route-admission.v1"
  private val _payload = "commonEvidencePayload"
  private val _maximum_attempts = 64
  private val _parser = JawnParser(allowDuplicateKeys = false)

  final case class Work(session: String, work: String, candidate: String, revision: String) {
    def record: Json = Json.obj("session" -> Json.fromString(session), "work" -> Json.fromString(work),
      "candidate" -> Json.fromString(candidate), "revision" -> Json.fromString(revision))
  }
  final case class Continuation(request: String, attempt: String, route: String, model: String, reference: String)
  final case class FileReference(path: String, kind: String, editable: Boolean) derives Codec.AsObject {
    private[GoalPhaseReviewRouteAdmission] def valid: Boolean =
      WorkspaceFilePath.parseC(path).isSuccess && !path.exists(value => value == '\\' || value == ':' || value.isControl) &&
        !path.split("/").exists(value => Set(".git", ".claude")(value.toLowerCase(Locale.ROOT))) &&
        Set("source", "diff", "evidence")(kind) && (!editable || kind == "source")
  }
  final case class FileScope(workspaceId: String, originalWorkBytes: Long,
    files: Vector[FileReference]) derives Codec.AsObject {
    def manifest: Json = this.asJson

    def valid: Boolean =
      WorkspaceId.parseC(workspaceId).isSuccess && originalWorkBytes > WorkflowAiDispatch.reviewMaximumBytes &&
        files != null && files.nonEmpty && files.forall(value => value != null && value.valid) &&
        files.map(value => Normalizer.normalize(value.path, Normalizer.Form.NFC).toLowerCase(Locale.ROOT))
          .distinct.size == files.size
  }
  final case class Request(work: Work, identity: String, continuation: Option[Continuation] = None,
    allowPrepaid: Boolean = false, fileScope: Option[FileScope] = None)
  final case class Effect(route: String, model: String, attempt: String, disposition: String, receipt: Json)

  private final case class Entry(index: Int, binding: Json, observation: Option[Json]) {
    def matches(other: Json): Boolean = binding == other
    def disposition(value: String): Boolean =
      observation.exists(_.hcursor.get[String]("disposition").contains(value))
    def releasesRoute: Boolean = disposition("not-started") ||
      (binding.hcursor.get[String]("route").contains("local-ollama") &&
        binding.hcursor.get[Option[String]]("evidence_continuation").contains(None) && disposition("failed"))
  }

  private[admission] trait Store {
    def loadC(key: String): Consequence[Option[Json]]
    /** Atomically creates a previously absent key. */
    def createC(key: String, value: Json): Consequence[Unit]
  }

  def managed(core: ActionCall.Core, policy: GoalPhaseSuspendedReviewRoute.Storage): Store = new Store {
    private def _storage(key: String): Consequence[ComponentRecordStorage] =
      ComponentRecordStorage.bindForCallC(core, policy.storeName, policy.collection, DataStore.StringEntryId(key))
    def loadC(key: String): Consequence[Option[Json]] = _storage(key).flatMap(_.loadC()).flatMap {
      case None => Consequence.success(None)
      case Some(row) => row.getString(_payload).flatMap(_parser.parse(_).toOption)
        .map(value => Consequence.success(Some(value))).getOrElse(_invalid("Malformed review route record"))
    }
    def createC(key: String, value: Json): Consequence[Unit] = for {
      store <- _storage(key)
      _ <- store.createC(Record.data(_payload -> value.noSpaces))
      actual <- loadC(key)
      _ <- if (actual.contains(value)) Consequence.unit else _invalid("Review route write was not confirmed")
    } yield ()
  }

  final class Callback private[GoalPhaseReviewRouteAdmission] (
    request: Request, store: Store, current: () => Consequence[Boolean],
    candidateCheck: Option[() => Consequence[Unit]]) extends Function[String, String] {
    private val _owner = Thread.currentThread()
    @volatile private var _refusal: Option[String] = None

    def refusal: Option[String] = _refusal

    def apply(text: String): String = {
      val limit = if (request.fileScope.nonEmpty) 256 * 1024 else 65536
      val parsed = Option(text).filter(_.length <= limit).flatMap(_parser.parse(_).toOption)
      val operation = parsed.flatMap(_.hcursor.get[String]("operation").toOption)
      val response = if (operation.contains("observe")) "recorded" else "admitted"
      // The captured workflow and component storage belong to the dispatch lease.
      val result = if (Thread.currentThread() ne _owner) Left("callback-outside-dispatch-thread")
      else try {
        parsed.toRight("callback-malformed").flatMap { value =>
          if (!_request_matches(request, value)) Left(_binding_refusal(request, value))
          else if (operation.contains("observe"))
            _observe_c(request.work, store, value).toOption.toRight("observation-history-or-persistence")
          else _admit(request, store, current, candidateCheck, value)
        }
      } catch { case scala.util.control.NonFatal(_) => Left("callback-execution-failed") }
      _refusal = result.left.toOption
      Json.obj(response -> Json.fromBoolean(result.isRight)).noSpaces
    }
  }

  def callback(request: Request, store: Store, current: () => Consequence[Boolean],
    candidateCheck: Option[() => Consequence[Unit]] = None): Callback =
    new Callback(request, store, current, candidateCheck)

  private val _refusal_reasons = Set("callback-malformed", "callback-request", "callback-work", "callback-candidate",
    "callback-candidate-revision", "callback-continuation", "callback-file-scope", "callback-route", "callback-contract",
    "callback-attempt", "callback-execution-failed", "callback-outside-dispatch-thread", "current-session-unavailable", "current-work-revision",
    "current-candidate-refused", "admission-history-unavailable", "admission-history-conflict", "admission-persistence-failed",
    "observation-history-or-persistence")

  private[admission] def refusalCode(reason: String): String = "sm.workflow.route-admission." + reason
  private[admission] val refusalCodes: Set[String] = _refusal_reasons.map(refusalCode)

  def effectC(request: Request, store: Store): Consequence[Option[Effect]] =
    _history_c(request.work, store).flatMap(_.findLast(entry =>
      !entry.disposition("not-started") && entry.binding.hcursor.get[String]("request_id").contains(request.identity) &&
        (request.fileScope.nonEmpty || _same_continuation(request, entry.binding))) match {
      case None => Consequence.success(None)
      case Some(entry) =>
        val claim = entry.binding.hcursor
        val actual = for {
          route <- claim.get[String]("route").toOption.filter(_route_allowed(request, _))
          model <- claim.get[String]("model").toOption
          attempt <- claim.get[String]("attempt_id").toOption
          if _same_file_scope(request, entry.binding) && _same_continuation(request, entry.binding)
        } yield Effect(route, model, attempt,
          entry.observation.flatMap(_.hcursor.get[String]("disposition").toOption).getOrElse("uncertain"),
          entry.observation.flatMap(_.hcursor.downField("receipt").focus).getOrElse(Json.Null))
        actual.fold(_invalid[Option[Effect]]("Retained route crosses the WorkOrder authorization"))(
          value => Consequence.success(Some(value)))
    })

  /** A readable history with no applicable claim confirms that this round never sent. */
  def confirmedNotStarted(request: Request, store: Store): Boolean =
    effectC(request, store).toOption.contains(None)

  private val _common = Set("contract", "operation", "request_id", "work_identity", "candidate_identity",
    "candidate_revision", "route", "model", "attempt_id", "evidence_continuation")
  private val _file_fields = Set("workspace_id", "original_work_bytes", "file_scope", "admitted_text")
  private val _routes = Set("local-ollama", "openai-daily", "openai-complimentary-monthly", "claude-cli")
  private val _dispositions = Set("not-started", "completed", "failed", "uncertain", "needs-evidence")
  private def _route_allowed(request: Request, route: String): Boolean =
    if (request.fileScope.nonEmpty) route == "claude-cli"
    else _routes(route) || (request.allowPrepaid && route == "openai-prepaid-credit")

  private def _same_file_scope(request: Request, binding: Json): Boolean = request.fileScope match {
    case Some(scope) =>
      val fields = binding.hcursor
      scope.valid && fields.get[String]("workspace_id").contains(scope.workspaceId) &&
        fields.get[Long]("original_work_bytes").contains(scope.originalWorkBytes) &&
        fields.get[Boolean]("admitted_text").contains(true) &&
        fields.downField("file_scope").focus.contains(scope.files.asJson)
    case None => binding.asObject.exists(fields => !_file_fields.exists(fields.contains))
  }

  private def _same_continuation(request: Request, binding: Json): Boolean =
    binding.hcursor.get[Option[String]]("evidence_continuation").contains(request.continuation.map(_.reference))

  private def _request_matches(request: Request, value: Json): Boolean = {
    val c = value.hcursor
    val operation = c.get[String]("operation").toOption
    val observing = operation.contains("observe")
    val fields = if (request.fileScope.nonEmpty) _common ++ _file_fields else _common
    val schema = if (observing) fields ++ Set("disposition", "receipt") else fields
    value.asObject.exists(_.keys.toSet == schema) &&
      (observing || operation.contains("admit")) && c.get[String]("contract").contains(_contract) &&
      c.get[String]("request_id").contains(request.identity) &&
      c.get[String]("work_identity").contains(request.work.work) &&
      c.get[String]("candidate_identity").contains(request.work.candidate) &&
      c.get[String]("candidate_revision").contains(request.work.revision) &&
      c.get[String]("route").toOption.exists(_route_allowed(request, _)) &&
      _same_file_scope(request, value) &&
      (request.fileScope.isEmpty || c.get[String]("attempt_id").contains(request.identity)) &&
      Vector("model", "attempt_id").forall(field => c.get[String](field).toOption.exists(WorkflowAiDispatch.WorkflowAiId.isValidValue)) &&
      _same_continuation(request, value) &&
      request.continuation.forall(prior =>
        c.get[String]("route").contains(prior.route) && c.get[String]("model").contains(prior.model)) &&
      (!observing || (c.get[String]("disposition").toOption.exists(_dispositions) &&
        c.downField("receipt").focus.exists(receipt => receipt.isNull || receipt.isObject)))
  }

  private def _binding_refusal(request: Request, value: Json): String = {
    val c = value.hcursor
    if (!c.get[String]("request_id").contains(request.identity)) "callback-request"
    else if (!c.get[String]("work_identity").contains(request.work.work)) "callback-work"
    else if (!c.get[String]("candidate_identity").contains(request.work.candidate)) "callback-candidate"
    else if (!c.get[String]("candidate_revision").contains(request.work.revision)) "callback-candidate-revision"
    else if (!_same_continuation(request, value)) "callback-continuation"
    else if (!_same_file_scope(request, value)) "callback-file-scope"
    else if (!c.get[String]("route").toOption.exists(_route_allowed(request, _))) "callback-route"
    else "callback-contract"
  }

  private def _binding(value: Json): Json =
    value.mapObject(_.remove("operation").remove("disposition").remove("receipt"))

  private def _admit(request: Request, store: Store, current: () => Consequence[Boolean],
    candidateCheck: Option[() => Consequence[Unit]], value: Json): Either[String, Unit] = for {
    latest <- current().toOption.toRight("current-session-unavailable")
    _ <- Either.cond(latest, (), "current-work-revision")
    _ <- candidateCheck.fold[Either[String, Unit]](Right(()))(
      check => check().toOption.toRight("current-candidate-refused"))
    history <- _history_c(request.work, store).toOption.toRight("admission-history-unavailable")
    binding = _binding(value)
    ended = history.dropWhile(_.releasesRoute)
    allowed = request.continuation match {
      case None => ended.isEmpty
      case Some(prior) => ended match {
        case Vector(entry) => entry.disposition("needs-evidence") &&
          entry.binding.hcursor.get[String]("request_id").contains(prior.request) &&
          entry.binding.hcursor.get[String]("attempt_id").contains(prior.attempt) &&
          entry.binding.hcursor.get[String]("route").contains(prior.route) &&
          entry.binding.hcursor.get[String]("model").contains(prior.model) &&
          _same_file_scope(request, entry.binding)
        case _ => false
      }
    }
    attempt <- binding.hcursor.get[String]("attempt_id").left.map(_ => "callback-attempt")
    distinct = !history.exists(_.binding.hcursor.get[String]("attempt_id").contains(attempt))
    _ <- Either.cond(allowed && distinct && history.size < _maximum_attempts, (), "admission-history-conflict")
    _ <- store.createC(_key(request.work, history.size, "admission"), _record(request.work, binding))
      .toOption.toRight("admission-persistence-failed")
  } yield ()

  private def _observe_c(work: Work, store: Store, value: Json): Consequence[Unit] = for {
    history <- _history_c(work, store)
    entry <- history.find(_.matches(_binding(value))).fold(_invalid[Entry]("Review outcome has no exact admission"))(
      Consequence.success)
    _ <- entry.observation match {
      case None => store.createC(_key(work, entry.index, "observation"), _record(work, value))
      case Some(previous) if previous == value => Consequence.unit
      case Some(_) if entry.disposition("uncertain") =>
        val key = _key(work, entry.index, "late-observation")
        store.loadC(key).flatMap {
          case None => store.createC(key, _record(work, value))
          case Some(previous) if previous == _record(work, value) => Consequence.unit
          case _ => _invalid("Late review outcome crosses the retained observation")
        }
      case _ => _invalid("Review outcome changes its retained observation")
    }
  } yield ()

  private def _history_c(work: Work, store: Store, existing: Vector[Entry] = Vector.empty): Consequence[Vector[Entry]] = {
    val index = existing.size
    if (index >= _maximum_attempts) Consequence.success(existing)
    else store.loadC(_key(work, index, "admission")).flatMap {
      case None => Consequence.success(existing)
      case Some(saved) => for {
        binding <- _read_c(work, saved)
        observation <- store.loadC(_key(work, index, "observation")).flatMap {
          case None => Consequence.success(None)
          case Some(value) => _read_c(work, value).flatMap { message =>
            if (_binding(message) == binding) Consequence.success(Some(message))
            else _invalid("Retained review observation crosses its reservation")
          }
        }
        history <- _history_c(work, store, existing :+ Entry(index, binding, observation))
      } yield history
    }
  }

  private def _key(work: Work, index: Int, field: String): String =
    "goal-phase-review-route:" + Base64.getUrlEncoder.withoutPadding.encodeToString(work.record.noSpaces.getBytes(UTF_8)) +
      ":" + index + ":" + field

  private def _record(work: Work, message: Json): Json = Json.obj("schemaVersion" -> Json.fromString(_schema),
    "issuedWork" -> work.record, "message" -> message)

  private def _read_c(work: Work, record: Json): Consequence[Json] =
    record.hcursor.downField("message").focus.filter(message => record == _record(work, message))
      .fold(_invalid[Json]("Stored review route crosses its issued work"))(Consequence.success)

  private def _invalid[A](reason: String): Consequence[A] = Consequence.stateConflict(reason)
}
