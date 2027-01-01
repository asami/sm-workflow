package org.simplemodeling.textus.smworkflow.admission

import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import scala.util.control.NonFatal
import io.circe.Json
import io.circe.generic.auto.*
import io.circe.syntax.*
import org.goldenport.{Conclusion, Consequence, ConsequenceT}
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.spi.ai.runner.{AiRecordResponse, AiRunner}
import org.goldenport.cncf.unitofwork.UnitOfWorkOp
import org.goldenport.cncf.workflow.*
import org.goldenport.cncf.workflow.WorkflowInstancePersistence.*
import org.goldenport.cncf.workflow.WorkflowProtocolV1.TypedValue

/** Retains the provider attempt at the owning native workflow frontier.
  * @since   Nov. 29, 2026
  *  version Nov. 30, 2026
  * @version Dec. 29, 2026
  */
private[admission] object NativeIncludedWorkAttempt {
  final case class Binding(session: String, sourceRevision: Long, kind: String, continuation: String,
    candidate: String, input: Json, decision: Option[WorkflowAiDispatch.Decision] = None,
    requestSuffix: Option[String] = None, evidence: Option[Json] = None)
  private given io.circe.Encoder.AsObject[Binding] = io.circe.generic.semiauto.deriveEncoder[Binding]
    .mapJsonObject(_.filter { case (key, value) => !Set("decision", "requestSuffix", "evidence")(key) || !value.isNull })
  private given io.circe.Decoder[Binding] = io.circe.generic.semiauto.deriveDecoder[Binding]
  /** One send of a slot that did not give the outcome. `result` is its request for evidence. */
  final case class EarlierSend(suffix: String, status: String, reason: String, evidence: Option[Json], result: Option[Json])
  /** `answered` is the part that the answering send adds to the identity of the slot. `earlier` holds the sends before
    * it. Both are absent when the first send gave the outcome. */
  final case class Outcome(status: String, reason: String, evidence: Option[Json] = None, result: Option[Json] = None,
    answered: Option[String] = None, earlier: Option[Vector[EarlierSend]] = None)
  object Outcome {
    /** The four parts of the result itself. The sends before it are read by name. */
    def unapply(value: Outcome): Some[(String, String, Option[Json], Option[Json])] =
      Some((value.status, value.reason, value.evidence, value.result))

    given io.circe.Encoder[Outcome] = io.circe.generic.semiauto.deriveEncoder[Outcome].mapJson(_.mapObject(_.filter { case (key, value) =>
      !Set("answered", "earlier")(key) || !value.isNull }))
    given io.circe.Decoder[Outcome] = io.circe.generic.semiauto.deriveDecoder[Outcome]
  }
  val correctionSend = ":correction-1"
  /** Only attempts of earlier versions have this send. The follow-up slot now supplies the evidence. */
  val evidenceSend = ":evidence-1"
  /** Only attempts of earlier versions sent a request with an unknown result again. The part follows that send. */
  val resendPart = ":resend-1"
  final case class Retained(record: InstanceRecord, binding: Binding, outcome: Option[Outcome])
  private final case class Attempt(binding: Binding, outcome: Option[Outcome])

  def identity(binding: Binding): String = _identity(binding.session, binding.kind, binding.continuation) +
    binding.requestSuffix.fold("")(":" + _)

  /** The request identity of the send that gave this outcome. */
  def answeringIdentity(binding: Binding, outcome: Outcome): String = identity(binding) + Option(outcome).flatMap(_.answered).getOrElse("")

  private def _answered_by(suffix: String, earlier: Vector[(String, Outcome)], outcome: Outcome): Outcome =
    if (earlier.isEmpty) outcome else outcome.copy(answered = Some(suffix), earlier = Some(earlier.map((id, value) =>
      EarlierSend(id, value.status, value.reason, value.evidence, value.result))))

  private def _sends_valid(binding: Binding, outcome: Outcome): Boolean = (outcome.answered, outcome.earlier) match {
    case (None, None) => true
    case (Some(suffix), Some(sends)) if sends != null && sends.nonEmpty =>
      val order = sends.map(_.suffix) :+ suffix
      val requests = order.map(_.stripSuffix(resendPart)).distinct
      val (lost, asking) = sends.zip(order.tail).partition((send, next) => next == send.suffix + resendPart)
      val asked = asking.map(_._1)
      order.distinct == order && order.count(_.endsWith(resendPart)) == lost.size && lost.size <= 1 && requests.head.isEmpty &&
        requests.tail == Vector(correctionSend, evidenceSend).filter(requests.contains) && asked.size == requests.tail.size &&
        (requests.tail.isEmpty || binding.kind == "phase-repair") && sends.forall(_.evidence.forall(_.isObject)) &&
        lost.forall((send, _) => send.status == "uncertain" && send.reason == _unconfirmed_result && send.result.isEmpty) &&
        asked.forall(send => send.status == "returned-unusable" && Set("provider-context-incomplete", _no_usable_answer)(send.reason) &&
          send.result.forall(missingEvidence(binding, _).nonEmpty)) &&
        // Evidence is only sent as the answer to a valid request.
        (!requests.contains(evidenceSend) || asked.last.result.nonEmpty) && (!requests.contains(correctionSend) || asked.head.result.isEmpty)
    case _ => false
  }

  private val _unconfirmed_result = "provider-result-unconfirmed"

  /** The call returned, but nobody knows whether the provider worked on the request. */
  private[admission] def unconfirmed(outcome: Outcome): Boolean = outcome.status == "uncertain" && outcome.reason == _unconfirmed_result &&
    !_proved_preparation_no_send(outcome)

  private def _unusable_request(outcome: Outcome): Boolean = outcome.status == "returned-unusable" && outcome.result.isEmpty &&
    (outcome.reason == "provider-context-incomplete" && responseIdentity(outcome).nonEmpty ||
      outcome.reason == _no_usable_answer && outcome.evidence.toVector.flatMap(WorkflowAiDispatch.refusedAnswers).lastOption
        .exists(answer => _range_refusals(answer.reason)))

  /** The original input can have used all its room. Then nothing can be added to it. */
  private def _correction_fits(binding: Binding, correction: String): Boolean = {
    val input = binding.input.hcursor
    input.get[Int]("maximumBytes").toOption.zip(input.get[String]("issuedPrompt").toOption).forall((maximum, prompt) =>
      prompt.getBytes(UTF_8).length + correction.getBytes(UTF_8).length <= maximum)
  }

  /** Tells what a request needs. It names no evidence that the first input did not name. */
  private def _request_correction(binding: Binding): Option[String] =
    Option.when(binding.kind == "phase-repair" && binding.input.hcursor.get[String]("promptForm").toOption.contains("bounded") &&
      (binding.requestSuffix.isEmpty || binding.requestSuffix.exists(Set("followup-1", "repair-daily-1"))) &&
      GoalPhaseNativeProgramRepair.groupCount(binding.input.hcursor.get[Option[Int]]("followupSlotsVersion").toOption.flatten).isEmpty) {
      val offered = offeredEvidence(binding).keys.toVector.sorted
      "\nYour last request for evidence could not be used. Return the repair, or return insufficient-context with missingEvidence that has exactly: " +
        "candidate " + Json.fromString(binding.candidate).noSpaces + ", continuation " + Json.fromString(binding.continuation).noSpaces +
        ", a reason, and ranges with 1 to 10 existing line ranges of candidatePaths, each of at most 200 lines and not yet supplied." +
        (if (offered.isEmpty) "" else " missingEvidence may also have evidence with these ids: " + Json.fromValues(offered.map(Json.fromString)).noSpaces +
          ". ranges is then an empty array when you need no other lines.")
    }

  /** Sends the task of one slot. An unusable request is returned once with the reason. A valid request for evidence is
    * answered by the follow-up slot. A request without a confirmed result ends the slot, and nothing is sent again. */
  private[admission] def sendRounds(binding: Binding, corrects: Boolean = true)(send: (String, String) => Outcome): Outcome = {
    val first = "" -> send("", "")
    val sends = Vector(first) ++ Option.when(corrects && _unusable_request(first._2))(_request_correction(binding)).flatten
      .filter(_correction_fits(binding, _)).map(text => correctionSend -> send(correctionSend, text))
    _answered_by(sends.last._1, sends.init, sends.last._2)
  }

  def resultReference(binding: Binding): ContextReference = {
    val reference = if (binding.requestSuffix.contains("followup-1"))
      _reference(identity(binding.copy(requestSuffix = None)), "followup-result")
    else _reference(identity(binding), "result")
    ContextReference(reference.identity, reference.revision)
  }

  def responseIdentity(outcome: Outcome): Option[String] = outcome.evidence.flatMap { facts =>
    val cursor = facts.hcursor
    val legacy = cursor.get[String]("openai.response_id").toOption.filter(_.matches("(?:resp_|chatcmpl-)[A-Za-z0-9_-]{1,128}"))
      .orElse(cursor.downField("providerHttp").get[String]("requestId").toOption.filter(_.matches("req_[A-Za-z0-9_-]{1,128}")))
    val metadata = facts.asObject.toVector.flatMap(_.toVector).flatMap { case (key, value) => value.asString.map(key -> _) }.toMap
    val phase = metadata.get("ai.task.route_attempts").flatMap(io.circe.parser.parse(_).toOption).flatMap { json =>
      val c = json.hcursor
      for {
        request <- c.get[String]("request_id").toOption
        work <- c.get[String]("work_identity").toOption
        if WorkflowAiDispatch.phaseReceiptValid(metadata, request, work, metadata.get("ai.execution.model"))
        id <- metadata.get("ai.provider.http.request-id").filter(_text).orElse(
          Option.when(metadata.get("ai.execution.provider").contains("ollama"))(c.get[String]("active_attempt_id").toOption).flatten)
      } yield id
    }
    if (GoalPhaseCoreRepair.retainedEntry(outcome).nonEmpty) GoalPhaseCoreRepair.responseIdentity(outcome)
    else phase.orElse(legacy)
  }

  def workerIdentity(outcome: Outcome): Option[String] = for {
    id <- responseIdentity(outcome)
    provider = outcome.evidence.flatMap(_.hcursor.get[String]("ai.execution.provider").toOption).getOrElse("openai")
    if Set("openai", "ollama")(provider) ||
      (provider == "claude-code" && GoalPhaseCoreRepair.responseIdentity(outcome).contains(id))
  } yield provider + ":" + id

  def interrupted(outcome: Outcome): Boolean = outcome.status == "uncertain"

  def timeout(retained: Retained, terminalOnly: Boolean = false): Option[String] = retained.outcome.filter(_.status == "timed-out")
    .flatMap(_.evidence).flatMap(WorkflowAiDispatch.providerTimeout(_, answeringIdentity(retained.binding, retained.outcome.get), retained.binding.continuation,
      terminalOnly || _uses_prepaid(retained.binding)))

  def summary(retained: Retained): String = {
    val provider = retained.outcome.flatMap(_.evidence).flatMap(_.hcursor.get[String]("ai.execution.provider").toOption)
      .filter(Set("openai", "ollama", "claude-code")).getOrElse("OpenAI")
    val work = provider + " " + retained.binding.kind + " " + retained.binding.continuation
    retained.outcome match {
      case None => work + " remains uncertain after its retained intent."
      case Some(outcome) =>
        val facts = outcome.evidence.toVector.flatMap(GoalPhaseApiReview.boundedUsageSummary)
        val prior = outcome.evidence.toVector.flatMap(_.hcursor.get[String]("ai.task.api_disposition").toOption)
          .map("prior API=" + _)
        val missing = outcome.result.toVector.flatMap(result => missingEvidence(retained.binding, result))
          .map(value => "missing evidence=" + value.reason)
        val rejected = repairRangeRefusal(outcome).toVector ++
          outcome.evidence.toVector.flatMap(WorkflowRejectedProviderRecord.diagnostics)
        val ended = outcome.evidence.toVector.filter(_ => _ended_reasons(outcome.reason)).flatMap(value =>
          value.hcursor.get[String]("ai.task.reason").toOption.toVector ++
            WorkflowAiDispatch.refusedAnswers(value).map(answer => s"${answer.route} answer refused: ${answer.reason}"))
        work + " " + outcome.status + " (" + (Vector(outcome.reason) ++ ended ++ missing ++ prior ++ facts ++ rejected).mkString(", ") + ")." +
          (if (outcome.status == "returned") "" else WorkflowAiDispatch.earlierRequests(
            outcome.earlier.toVector.flatten.map(send => send.reason -> send.evidence)))
    }
  }

  /** One request of an attempt, ready to go to the routes of its work. `admission` names why a returned result cannot be
    * used by its owner. */
  final case class Send(runner: AiRunner, work: WorkflowAiDispatch.GenericWork, input: String,
    admission: Json => Option[String] = _ => None,
    materials: Option[GoalPhaseProviderMaterials.Context] = None,
    workOrder: Option[GoalPhaseCoreRepair.Dispatch] = None)

  private def _last_round(binding: Binding): Boolean =
    binding.requestSuffix.exists(suffix => suffix == "followup-1" || _daily_slot(suffix))

  /** The reason why a request for evidence cannot be answered. */
  private def _request_refusal(binding: Binding, result: Json): Option[String] = {
    val request = missingEvidence(binding, result)
    if (request.nonEmpty) Option.when(_last_round(binding))("followup-range-round-exhausted")
    else if (result.hcursor.downField("missingEvidence").focus.exists(!_.isNull)) Some("followup-requested-ranges-invalid")
    else Some("followup-requested-ranges-missing")
  }

  private[admission] def judge(binding: Binding, admission: Json => Option[String]): WorkflowAiDispatch.Judge = record => {
    import WorkflowAiDispatch.Judgement
    WorkflowRejectedProviderRecord.snapshot(record) match {
      case None => Judgement.Rejected("unsupported-provider-result")
      case Some(result) if _asks_for_context(result) =>
        if (binding.kind != "phase-repair") Judgement.Rejected("provider-context-incomplete")
        else _request_refusal(binding, result).fold(Judgement.NeedsContext)(Judgement.Rejected(_))
      case Some(result) => admission(result).fold(Judgement.Accepted)(Judgement.Rejected(_))
    }
  }

  private def _asks_for_context(result: Json): Boolean =
    result.hcursor.get[String]("outcome").toOption.contains("insufficient-context")

  /** Keeps the intent, sends the request and keeps the result. `Left` names why nothing is sent. */
  def startC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    configuration: Configuration, core: ActionCall.Core, original: InstanceRecord, binding: Binding,
    selected: Either[String, Send], onDispatch: InstanceRecord => Unit = _ => (), retainRejected: RejectionCapture = _skip_capture): Consequence[Retained] = for {
    _ <- if (_valid_binding(binding) && original.identity.value == binding.session &&
        original.revision.value == binding.sourceRevision && selected.fold(_skip_reasons, send =>
          _valid_send(binding, send) && (send.workOrder.isEmpty || binding.requestSuffix.isEmpty))) Consequence.unit
      else _conflict("dispatch crosses its source or task binding")
    adapter <- storage.bindMechanicalC(operation, _codec)
    initial = Attempt(binding, None)
    intended <- _save_c(adapter, configuration, core, original, initial, "intent")
    // Only the verified conditional transition above grants this call its send.
    outcome = selected match {
      case Left(reason) => Outcome("not-dispatched", reason)
      case Right(send) =>
        try onDispatch(intended) catch { case NonFatal(_) => () }
        _send_rounds(core, send, binding, retainRejected)
    }
    saved <- _save_c(adapter, configuration, core, intended, initial.copy(outcome = Some(outcome)), "result")
  } yield Retained(saved, binding, Some(outcome))

  private def _valid_send(binding: Binding, send: Send): Boolean =
    send.work.scope.identity == identity(binding) && send.work.workIdentity == binding.continuation &&
      send.work.scope.candidate.contains(binding.candidate) && !binding.requestSuffix.exists(_daily_slot) &&
      (if (GoalPhaseCoreRepair.applies(binding)) send.workOrder.exists(GoalPhaseCoreRepair.matches(binding, _))
       else send.workOrder.isEmpty && (!_uses_prepaid(binding) || _prepaid_work(send.work)))

  private def _send_rounds(core: ActionCall.Core, send: Send, binding: Binding, retainRejected: RejectionCapture,
    corrects: Boolean = true): Outcome =
    sendRounds(binding, corrects && send.workOrder.isEmpty) { (suffix, addition) =>
      // The first request owns the continuation of the provider. A later request repeats the complete input.
      val work = if (suffix.isEmpty) send.work else send.work.again(identity(binding) + suffix)
      _send(core, send.copy(work = work, input = send.input + addition), binding, retainRejected)
    }

  /** Sends the saved attempt through the selected dispatch contract. */
  private def _send(core: ActionCall.Core, send: Send, binding: Binding, retainRejected: RejectionCapture): Outcome =
    try {
      val context = send.materials.filter(value => binding.kind == "phase-repair" &&
        value.kind == "RepairStep" && value.session == binding.session &&
        value.work == binding.continuation && value.candidate.tree == binding.candidate)
      val input = send.workOrder.fold(send.input)(_.wire.text)
      val evaluate = if (GoalPhaseCoreRepair.usesDirectEdit(binding)) GoalPhaseCoreRepair.directJudge(binding)
        else judge(binding, send.admission)
      var observed = Option.empty[Outcome]
      def _dispatch_(supply: () => Consequence[String]): Consequence[WorkflowAiDispatch.GenericOutcome] = send.workOrder match {
        case Some(dispatch) =>
          GoalPhaseCoreRepair.executeC(send.runner, dispatch, binding, evaluate, supply, retainRejected)(using core.executionContext)
            .map { (outcome, reflection) =>
              observed = Some(outcome)
              reflection
            }
        case None => WorkflowAiDispatch.dispatchRetainedC(send.runner, send.work, supply, core, Some(evaluate))(using core.executionContext)
      }
      val result = context.fold(_dispatch_(() => Consequence.success(input)))(value =>
        GoalPhaseProviderMaterials.observeC(core, value, send.work.scope.identity, input)(_dispatch_))
      result match {
        case Consequence.Success(_) if send.workOrder.nonEmpty =>
          observed.getOrElse(Outcome("uncertain", "provider-result-unconfirmed"))
        case Consequence.Success(value) => _outcome(value, send.work, binding, retainRejected)
        case Consequence.Failure(conclusion) if send.workOrder.nonEmpty =>
          val noSend = send.workOrder.exists(value =>
            GoalPhaseReviewRouteAdmission.confirmedNotStarted(value.wire.request, value.store))
          val evidence = Some(Json.obj("workOrderFailure" -> WorkflowAiDispatch.conclusionEvidence(conclusion)))
          if (noSend) Outcome("not-dispatched", "core-repair-work-order-refused-before-send", evidence)
          else Outcome("uncertain", "provider-result-unconfirmed", evidence)
        case Consequence.Failure(conclusion) => _dispatch_failure(binding, conclusion)
      }
    } catch { case NonFatal(_) => Outcome("uncertain", "provider-result-unconfirmed") }

  def retainedC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity, core: ActionCall.Core,
    current: InstanceRecord, kind: String, continuation: String,
    requestSuffix: Option[String] = None): Consequence[Option[Retained]] = for {
    _ <- current.validateC
    _ <- if (_task_kinds.contains(kind) && _text(continuation)) Consequence.unit
      else _conflict("retained lookup crosses its work kind or continuation")
    key = _identity(current.identity.value, kind, continuation) + requestSuffix.fold("")(":" + _)
    intentref = _reference(key, "intent")
    resultref = _reference(key, "result")
    adapter <- storage.bindMechanicalC(operation, _codec)
    intent <- adapter.loadRetainedC(intentref)(using core.executionContext)
    saved <- adapter.loadRetainedC(resultref)(using core.executionContext)
    retained <- intent match {
      case None if saved.isEmpty && !current.history.exists(_.causation.value == intentref.identity) =>
        Consequence.success(Option.empty[Retained])
      case None => _conflict("retained result or history has no native intent")
      case Some(found) =>
        val initial = found.receipt.payload.value
        val binding = initial.binding
        for {
          _ <- if (binding.session == current.identity.value && binding.kind == kind && binding.continuation == continuation &&
              binding.requestSuffix == requestSuffix && initial.outcome.isEmpty) Consequence.unit
            else _conflict("retained intent crosses its lookup")
          original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(binding.sourceRevision))
          _ <- if (found.receipt.current == original && original.suspension.isEmpty) Consequence.unit
            else _conflict("retained intent crosses its actual source")
          intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, original, found.receipt.next, intentref.identity)
          result <- saved match {
            case None if current == intended && found.current == intended => Consequence.success(Retained(intended, binding, None))
            case None => _conflict("native history crossed an incomplete provider attempt")
            case Some(completion) =>
              val actual = completion.receipt.payload.value
              for {
                _ <- if (actual.binding == binding && actual.outcome.nonEmpty && completion.receipt.current == intended)
                  Consequence.unit else _conflict("retained result crosses its actual intent")
                record <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, completion.receipt.next, resultref.identity)
              } yield Retained(record, binding, actual.outcome)
          }
        } yield Some(result)
    }
  } yield retained

  /** Only a conclusively unsent provider outcome is eligible. In particular,
    * caller-execution may conceal an uncertain earlier send and is not enough. */
  def claudeRepairEligible(prior: Retained): Boolean = prior != null &&
    _valid_binding(prior.binding) && prior.binding.kind == "phase-repair" &&
    prior.outcome.exists(outcome => _valid_outcome(prior.binding, outcome) && (
      outcome.status == "not-dispatched" &&
        Set("provider-declined", "provider-budget-blocked", "no-verified-candidate", "known-exhausted")(outcome.reason) ||
      timeout(prior, terminalOnly = true).nonEmpty ||
      outcome.status == "returned-unusable" && (outcome.reason == _no_usable_answer ||
        outcome.reason == "provider-terminal-failure" && workerIdentity(outcome).nonEmpty)))

  /** The provider ended with a known outcome that cannot start the Claude slot.
    * An uncertain or timed-out outcome is not finished in this sense. */
  def repairFinishedWithoutClaude(prior: Retained): Boolean = prior != null &&
    _valid_binding(prior.binding) && prior.binding.kind == "phase-repair" && !claudeRepairEligible(prior) &&
    prior.outcome.exists(outcome => _valid_outcome(prior.binding, outcome) &&
      Set("returned", "returned-unusable", "not-dispatched")(outcome.status))

  /** A distinct process-backed slot; its result is proposal data only. */
  final case class ClaudeAttempt(binding: Binding, program: String, requestDigest: String, outcome: Option[ClaudeCode.RepairObservation])
  final case class RetainedClaude(record: InstanceRecord, value: ClaudeAttempt)
  private val _claudeCodec: WorkflowResultJsonV1.PayloadCodec[ClaudeAttempt] = new WorkflowResultJsonV1.PayloadCodec[ClaudeAttempt] {
    val typeIdentity = "NativeClaudeRepairAttempt"
    def encode(value: ClaudeAttempt): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-claude-repair-attempt.v1"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, ClaudeAttempt] = for {
      attempt <- value.hcursor.get[ClaudeAttempt]("payload").left.map(_.message)
      _ <- Either.cond(encode(attempt) == value && _valid_claude(attempt), (), "invalid native Claude repair attempt")
    } yield attempt
  }

  private def _valid_claude(value: ClaudeAttempt): Boolean = value != null && _valid_binding(value.binding) &&
    value.binding.kind == "phase-repair" && value.binding.requestSuffix.exists(_claude_slot) &&
    value.binding.decision.isEmpty && Option(value.program).exists(_.matches("[a-z][a-z0-9-]{0,63}")) &&
    Option(value.requestDigest).exists(_.matches("[0-9a-f]{64}")) && value.outcome != null && value.outcome.forall { o =>
      o != null && o.program.forall(_ == value.program) && o.elapsedMillis.forall(_ >= 0) &&
      ((o.status, o.reason) match {
        case ("skipped", "prior-proposal-admissible" | "prior-not-eligible") => o.program.isEmpty && o.elapsedMillis.isEmpty && o.exitCode.isEmpty && o.result.isEmpty
        case ("completed", "structured-proposal" | "structured-assignment") => o.program.contains(value.program) && o.elapsedMillis.nonEmpty &&
          o.exitCode.contains(0) && o.result.exists(_.isObject)
        case ("refused", "invalid-response") => o.program.contains(value.program) && o.elapsedMillis.nonEmpty && o.exitCode.contains(0) && o.result.isEmpty
        case ("refused", "process-failed" | "authentication" | "usage-limit") =>
          o.program.contains(value.program) && o.elapsedMillis.nonEmpty && o.exitCode.exists(_ != 0) && o.result.isEmpty
        case ("timed-out", "timed-out") => o.program.contains(value.program) && o.elapsedMillis.nonEmpty && o.exitCode.isEmpty && o.result.isEmpty
        case ("not-started", "not-started") => o.exitCode.isEmpty && o.result.isEmpty && (o.program.isEmpty == o.elapsedMillis.isEmpty)
        case ("uncertain", "unconfirmed" | "incomplete-capture") => o.exitCode.isEmpty && o.result.isEmpty && (o.program.isEmpty == o.elapsedMillis.isEmpty)
        case _ => false
      })
    }

  private def _claude_request_digest(request: org.goldenport.cncf.processexecution.ProcessExecutionRequest): Option[String] =
    Option(request).flatMap { value => value.input match {
      case org.goldenport.cncf.processexecution.ProcessExecutionInput.Bytes(data) if data.nonEmpty =>
        Some(java.security.MessageDigest.getInstance("SHA-256").digest(data.toArray).map(b => f"${b & 0xff}%02x").mkString)
      case _ => None
    }}

  private def _save_claude_c(adapter: WorkflowManagedMechanicalTransition[ClaudeAttempt], configuration: Configuration,
    core: ActionCall.Core, previous: InstanceRecord, value: ClaudeAttempt, boundary: String): Consequence[InstanceRecord] = for {
    progression <- previous.currentProgression.filter(_ => previous.lifecycle == Lifecycle.Active && previous.suspension.isEmpty)
      .map(Consequence.success).getOrElse(_conflict("Claude attempt requires an active unsuspended frontier"))
    _ <- _claudeCodec.decode(_claudeCodec.encode(value)).fold(_conflict, _ => Consequence.unit)
    reference = _reference(identity(value.binding), boundary)
    entry = GoalPhaseNativeRun.history(previous, progression.value, reference.identity)
    expected <- previous.appendC(previous.revision, entry)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration, reference, previous, previous.revision,
      entry, TypedValue(_claudeCodec.typeIdentity, value)), pure)(using core.executionContext)
    _ <- if (saved.receipt.current == previous && saved.receipt.next == expected && saved.receipt.payload.value == value)
      Consequence.unit else _conflict("Claude checkpoint did not retain the exact native transition")
  } yield saved.receipt.next

  def startClaudeC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    configuration: Configuration, core: ActionCall.Core, original: InstanceRecord, binding: Binding,
    program: String, request: org.goldenport.cncf.processexecution.ProcessExecutionRequest,
    selected: InstanceRecord => Unit, observed: ClaudeCode.Execution => Unit): Consequence[RetainedClaude] = for {
    digest <- _claude_request_digest(request).map(Consequence.success).getOrElse(_conflict("invalid Claude request input"))
    initial = ClaudeAttempt(binding, program, digest, None)
    _ <- if (_valid_claude(initial) && original.identity.value == binding.session && original.revision.value == binding.sourceRevision)
      Consequence.unit else _conflict("Claude dispatch crosses its source or binding")
    registered <- ClaudeCode.registeredProgramC(core, request)
    _ <- if (registered == program) Consequence.unit else _conflict("Claude registered program changed")
    adapter <- storage.bindMechanicalC(operation, _claudeCodec)
    intended <- _save_claude_c(adapter, configuration, core, original, initial, "intent")
    _ = selected(intended)
    execution = ClaudeCode.executeC(core, request, Some(program)) match {
      case Consequence.Success(value) => value
      case Consequence.Failure(reason) => ClaudeCode.Execution.Uncertain(reason)
    }
    _ = observed(execution)
    outcome <- ClaudeCode.repairObservationC(program, execution, request.capability.value == ClaudeCode.assignedEditCapability)
    value = initial.copy(outcome = Some(outcome))
    saved <- _save_claude_c(adapter, configuration, core, intended, value, "result")
  } yield RetainedClaude(saved, value)

  /** Reserve and close the optional process slot without launching anything.
    * The reason is an observed decision of the caller, not execution evidence. */
  def skipClaudeC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    configuration: Configuration, core: ActionCall.Core, original: InstanceRecord, binding: Binding,
    program: String, request: org.goldenport.cncf.processexecution.ProcessExecutionRequest,
    reason: String): Consequence[RetainedClaude] = for {
    _ <- if (Set("prior-proposal-admissible", "prior-not-eligible")(reason)) Consequence.unit
      else _conflict("invalid Claude skip reason")
    digest <- _claude_request_digest(request).map(Consequence.success).getOrElse(_conflict("invalid Claude request input"))
    initial = ClaudeAttempt(binding, program, digest, None)
    _ <- if (_valid_claude(initial) && original.identity.value == binding.session && original.revision.value == binding.sourceRevision)
      Consequence.unit else _conflict("Claude skip crosses its source or binding")
    adapter <- storage.bindMechanicalC(operation, _claudeCodec)
    intended <- _save_claude_c(adapter, configuration, core, original, initial, "intent")
    observation = ClaudeCode.RepairObservation("skipped", reason, None, None, None, None)
    value = initial.copy(outcome = Some(observation))
    saved <- _save_claude_c(adapter, configuration, core, intended, value, "result")
  } yield RetainedClaude(saved, value)

  def retainedClaudeC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity, core: ActionCall.Core,
    current: InstanceRecord, binding: Binding, request: org.goldenport.cncf.processexecution.ProcessExecutionRequest): Consequence[Option[RetainedClaude]] = for {
    digest <- _claude_request_digest(request).map(Consequence.success).getOrElse(_conflict("invalid Claude request input"))
    _ <- current.validateC
    _ <- if (_valid_binding(binding) && binding.kind == "phase-repair" && binding.requestSuffix.exists(_claude_slot) &&
      binding.session == current.identity.value) Consequence.unit else _conflict("invalid Claude lookup binding")
    intentref = _reference(identity(binding), "intent")
    resultref = _reference(identity(binding), "result")
    adapter <- storage.bindMechanicalC(operation, _claudeCodec)
    intent <- adapter.loadRetainedC(intentref)(using core.executionContext)
    result <- adapter.loadRetainedC(resultref)(using core.executionContext)
    found <- intent match {
      case None if result.isEmpty && !current.history.exists(_.causation.value == intentref.identity) => Consequence.success(None)
      case None => _conflict("Claude result or history has no intent")
      case Some(saved) => for {
        initial <- Consequence.success(saved.receipt.payload.value)
        _ <- if (initial.binding == binding && initial.requestDigest == digest && initial.outcome.isEmpty) Consequence.unit else _conflict("Claude intent crosses its binding")
        original <- GoalPhaseNativeHistory.prefixC(current, InstanceRevision(binding.sourceRevision))
        _ <- if (saved.receipt.current == original && original.suspension.isEmpty) Consequence.unit else _conflict("Claude intent crosses its source")
        intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, original, saved.receipt.next, intentref.identity)
        retained <- result match {
          case None if current == intended && saved.current == intended => Consequence.success(RetainedClaude(intended, initial))
          case None => _conflict("native history crossed an incomplete Claude attempt")
          case Some(completion) => for {
            value <- Consequence.success(completion.receipt.payload.value)
            _ <- if (value.binding == binding && value.program == initial.program && value.requestDigest == digest && value.outcome.nonEmpty && completion.receipt.current == intended)
              Consequence.unit else _conflict("Claude result crosses its intent")
            record <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, completion.receipt.next, resultref.identity)
          } yield RetainedClaude(record, value)
        }
      } yield Some(retained)
    }
  } yield found

  /** Two fixed optional repair slots, kept separate from the legacy initial
    * attempt. Creating this value neither sends nor applies an edit. */
  final case class RepairFollowup(first: Binding, firstOutcome: Outcome, second: Binding,
    phase: String, result: Option[Outcome], editEvidenceSha256: Option[String] = None,
    verifiedDailyTerra: Option[Boolean] = None)
  object RepairFollowup {
    given io.circe.Encoder[RepairFollowup] = io.circe.generic.semiauto.deriveEncoder[RepairFollowup].mapJson(
      _.mapObject(_.filter { case (name, value) =>
        !Set("editEvidenceSha256", "verifiedDailyTerra")(name) || !value.isNull
      }))
    given io.circe.Decoder[RepairFollowup] = io.circe.generic.semiauto.deriveDecoder
  }
  final case class RetainedRepairFollowup(record: InstanceRecord, value: RepairFollowup)

  private[admission] def repairFollowupIntent(first: Retained, editEvidenceSha256: Option[String] = None,
    verifiedDailyTerra: Boolean = false): Either[String, RepairFollowup] = {
    if (first == null || first.binding == null || first.binding.kind != "phase-repair" ||
      first.binding.requestSuffix.nonEmpty || !_valid_binding(first.binding) || first.outcome == null ||
      !first.outcome.exists(_valid_outcome(first.binding, _))) Left("repair-first-result-invalid")
    else {
      val second = first.binding.copy(requestSuffix = Some("followup-1"))
      if (!_valid_binding(second) || identity(second) == identity(first.binding)) Left("repair-followup-identity-invalid")
      else if (editEvidenceSha256 == null || !editEvidenceSha256.forall(_.matches("[0-9a-f]{64}"))) Left("repair-followup-evidence-invalid")
      else {
        val intent = RepairFollowup(first.binding, first.outcome.get, second, "intent", None, editEvidenceSha256,
          Option.when(verifiedDailyTerra)(true))
        Either.cond(validRepairFollowup(intent), intent, "repair-followup-intent-invalid")
      }
    }
  }

  private[admission] def localRepairNeedsContext(first: Retained): Boolean =
    first.outcome.exists(_local_repair_needs_context(first.binding, _))

  private def _local_repair_answered(binding: Binding, outcome: Outcome): Boolean =
    _local_repair_needs_context(binding, outcome) || (outcome.status == "returned" &&
      outcome.evidence.exists(_.hcursor.get[String]("ai.execution.provider").contains("ollama")) &&
      _phase_receipt(binding, outcome) && responseIdentity(outcome).nonEmpty)

  private def _local_repair_needs_context(binding: Binding, outcome: Outcome): Boolean =
    outcome.status == "returned-unusable" && outcome.reason == "provider-context-incomplete" &&
      outcome.evidence.exists(_.hcursor.get[String]("ai.execution.provider").contains("ollama")) &&
      _phase_receipt(binding, outcome) && responseIdentity(outcome).nonEmpty

  /** Call only after the owner has saved this exact follow-up intent. */
  private[admission] def sendRepairFollowup(core: ActionCall.Core, intent: RepairFollowup, send: Send,
    retainRejected: RejectionCapture = _skip_capture): Outcome =
    if (!validRepairFollowup(intent) || intent.phase != "intent" || GoalPhaseCoreRepair.usesDirectEdit(intent.first) ||
        !_valid_send(intent.second, send) || intent.verifiedDailyTerra.contains(true))
      Outcome("not-dispatched", "followup-evidence-unavailable")
    else if (send.workOrder.exists(dispatch => !dispatch.wire.request.continuation.exists(value =>
        GoalPhaseCoreRepair.continuation(intent.first, intent.firstOutcome, identity(intent.second)).contains(value) &&
          GoalPhaseCoreRepair.retainedEntry(intent.firstOutcome).contains(dispatch.entry))))
      Outcome("not-dispatched", "followup-evidence-unavailable")
    else if (!repairFirstUsageKnown(intent)) Outcome("not-dispatched", "followup-first-usage-unavailable")
    // The provider keeps the first part of a continued exchange, so its request cannot be repeated without it.
    else if (send.workOrder.nonEmpty || send.work.continuationExchange.nonEmpty) _send(core, send, intent.second, retainRejected)
    else _send_rounds(core, send, intent.second, retainRejected, corrects = false)

  private def _daily_repair_receipt(value: RepairFollowup, outcome: Outcome): Boolean =
    !value.verifiedDailyTerra.contains(true) || !Set("returned", "caller-execution")(outcome.status) ||
      (outcome.status == "returned" && _included_receipt(value.second, outcome))

  /** The tokens of all sends of the slot. A send without usage makes the sum unknown. */
  private def _repairUsage(outcome: Outcome): Option[(Long, Long)] =
    (outcome.earlier.toVector.flatten.map(_.evidence) :+ outcome.evidence).foldLeft(Option(0L -> 0L)) { (sum, facts) => for {
      (in, out) <- sum
      (more, extra) <- _send_usage(facts)
    } yield (in + more, out + extra) }

  private def _repairTokens(outcome: Outcome): Option[Long] = {
    val sends = outcome.earlier.toVector.flatten.map(_.evidence) :+ outcome.evidence
    val counted = sends.flatMap(_.flatMap(WorkflowAiDispatch.reportedTokens))
    Option.when(counted.size == sends.size)(counted.sum)
  }

  private[admission] def repairCombinedTokens(value: RepairFollowup): Option[Long] = for {
    first <- _repairTokens(value.firstOutcome)
    second <- value.result.flatMap(_repairTokens)
  } yield first + second

  private def _send_usage(facts: Option[Json]): Option[(Long, Long)] = for {
    evidence <- facts
    in <- evidence.hcursor.get[String]("ai.usage.input_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
    out <- evidence.hcursor.get[String]("ai.usage.output_tokens").toOption.flatMap(_.toLongOption).filter(_ >= 0)
    total <- scala.util.Try(Math.addExact(in, out)).toOption
    reported = evidence.hcursor.get[String]("ai.usage.total_tokens").toOption
    if reported.forall(_.toLongOption.contains(total))
  } yield (in, out)

  private[admission] def repairFirstUsageKnown(value: RepairFollowup): Boolean =
    validRepairFollowup(value) && value.phase == "intent" && value.firstOutcome.status == "returned-unusable" &&
      value.firstOutcome.reason == "provider-context-incomplete" && responseIdentity(value.firstOutcome).nonEmpty &&
      _repairTokens(value.firstOutcome).nonEmpty

  private val _range_request_refusal = "repair.followup.range-refusal"
  private val _range_refusals = Set("followup-requested-ranges-missing", "followup-requested-ranges-invalid",
    "followup-range-round-exhausted")
  type RejectionCapture = (Binding, String, Json) => Option[String]
  private val _skip_capture: RejectionCapture = (_, _, _) => None

  def repairRangeRefusal(outcome: Outcome): Option[String] =
    Option.when(outcome.reason == "provider-context-incomplete")(outcome.evidence)
      .flatten.flatMap(_.hcursor.get[String](_range_request_refusal).toOption).filter(_range_refusals)

  private[admission] def contextIncomplete(binding: Binding, result: Json, evidence: Option[Json],
    retainRejected: RejectionCapture = _skip_capture): Outcome = {
    val request = missingEvidence(binding, result)
    val observed = evidence.map(_.mapObject { facts =>
      val clean = facts.remove(_range_request_refusal).remove(WorkflowRejectedProviderRecord.referenceKey)
        .remove(WorkflowRejectedProviderRecord.unavailableKey)
      Option.when(binding.kind == "phase-repair")(_request_refusal(binding, result)).flatten.fold(clean) { reason =>
        val classified = clean.add(_range_request_refusal, Json.fromString(reason))
        WorkflowRejectedProviderRecord.mark(classified, retainRejected(binding, reason, result))
      }
    })
    Outcome("returned-unusable", "provider-context-incomplete", observed, request.map(_ => result))
  }

  private[admission] def repairCombinedUsage(value: RepairFollowup): Option[(Long, Long)] = for {
    first <- _repairUsage(value.firstOutcome)
    second <- value.result.flatMap(_repairUsage)
    in <- scala.util.Try(Math.addExact(first._1, second._1)).toOption
    out <- scala.util.Try(Math.addExact(first._2, second._2)).toOption
    _ <- scala.util.Try(Math.addExact(in, out)).toOption
  } yield (in, out)

  private[admission] def repairFollowupResult(intent: RepairFollowup, result: Outcome): Either[String, RepairFollowup] =
    if (!validRepairFollowup(intent) || intent.phase != "intent") Left("repair-followup-intent-invalid")
    else if (result == null || !_valid_outcome(intent.second, result) || !_daily_repair_receipt(intent, result)) Left("repair-followup-result-invalid")
    else Right(intent.copy(phase = "result", result = Some(result)))

  private[admission] def validRepairFollowup(value: RepairFollowup): Boolean =
    value != null && value.first != null && value.second != null && value.firstOutcome != null && value.result != null &&
      value.editEvidenceSha256 != null && value.editEvidenceSha256.forall(_.matches("[0-9a-f]{64}")) &&
      value.first.kind == "phase-repair" && value.first.requestSuffix.isEmpty && _valid_binding(value.first) &&
      _valid_outcome(value.first, value.firstOutcome) && value.second == value.first.copy(requestSuffix = Some("followup-1")) &&
      _valid_binding(value.second) && value.verifiedDailyTerra != null && value.verifiedDailyTerra.forall(enabled =>
        enabled && value.editEvidenceSha256.isEmpty && _local_repair_answered(value.first, value.firstOutcome)) &&
      ((value.phase == "intent" && value.result.isEmpty) ||
        (value.phase == "result" && value.result.exists(result =>
          _valid_outcome(value.second, result) && _daily_repair_receipt(value, result))))

  private[admission] val repairFollowupCodec: WorkflowResultJsonV1.PayloadCodec[RepairFollowup] =
    new WorkflowResultJsonV1.PayloadCodec[RepairFollowup] {
      val typeIdentity = "NativeIncludedRepairFollowup"
      def encode(value: RepairFollowup): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-repair-followup.v2"),
        "payload" -> value.asJson)
      def decode(value: Json): Either[String, RepairFollowup] = for {
        result <- value.hcursor.get[RepairFollowup]("payload").left.map(_.message)
        _ <- Either.cond(validRepairFollowup(result) && encode(result) == value, (), "invalid native repair follow-up")
      } yield result
    }

  private[admission] def saveRepairFollowupC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    configuration: Configuration, core: ActionCall.Core, first: Retained, previous: InstanceRecord,
    value: RepairFollowup): Consequence[InstanceRecord] = for {
    _ <- repairFollowupCodec.decode(repairFollowupCodec.encode(value)).fold(_conflict, _ => Consequence.unit)
    _ <- if (first != null && first.binding == value.first && first.outcome.contains(value.firstOutcome) &&
      first.record.identity.value == value.first.session && first.record.revision.value == value.first.sourceRevision + 2 &&
      previous.identity == first.record.identity) Consequence.unit else _conflict("repair follow-up crosses first result")
    originalAdapter <- storage.bindMechanicalC(operation, _codec)
    original <- originalAdapter.loadRetainedC(_reference(identity(value.first), "result"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(_conflict("repair first result is missing")))
    _ <- if (original.receipt.next == first.record && original.receipt.payload.value == Attempt(value.first, Some(value.firstOutcome)))
      Consequence.unit else _conflict("repair first result does not match storage")
    adapter <- storage.bindMechanicalC(operation, repairFollowupCodec)
    kind = value.phase
    _ <- if (kind == "intent" && previous == first.record) Consequence.unit
      else if (kind == "result") for {
        saved <- adapter.loadRetainedC(_reference(identity(value.first), "followup-intent"))(using core.executionContext)
          .flatMap(_.map(Consequence.success).getOrElse(_conflict("repair follow-up intent is missing")))
        intent = saved.receipt.payload.value
        _ <- if (saved.receipt.next == previous && intent.phase == "intent" && intent.first == value.first &&
          intent.firstOutcome == value.firstOutcome && intent.second == value.second &&
          intent.editEvidenceSha256 == value.editEvidenceSha256 && intent.verifiedDailyTerra == value.verifiedDailyTerra) Consequence.unit
          else _conflict("repair follow-up result crosses intent")
      } yield () else _conflict("repair follow-up is not adjacent to first result")
    progression <- previous.currentProgression.filter(_ => previous.suspension.isEmpty)
      .map(Consequence.success).getOrElse(_conflict("repair follow-up requires active frontier"))
    reference = _reference(identity(value.first), "followup-" + kind)
    entry = GoalPhaseNativeRun.history(previous, progression.value, reference.identity)
    expected <- previous.appendC(previous.revision, entry)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration, reference, previous, previous.revision,
      entry, TypedValue(repairFollowupCodec.typeIdentity, value)), pure)(using core.executionContext)
    _ <- if (saved.receipt.current == previous && saved.receipt.next == expected && saved.receipt.payload.value == value)
      Consequence.unit else _conflict("repair follow-up receipt differs from adjacent transition")
  } yield saved.receipt.next

  private[admission] def retainedRepairFollowupC(storage: WorkflowComponentStorage, operation: StateMachineOperationIdentity,
    core: ActionCall.Core, current: InstanceRecord, first: Retained): Consequence[Option[RetainedRepairFollowup]] = for {
    originalAdapter <- storage.bindMechanicalC(operation, _codec)
    original <- originalAdapter.loadRetainedC(_reference(identity(first.binding), "result"))(using core.executionContext)
      .flatMap(_.map(Consequence.success).getOrElse(_conflict("repair first result is missing")))
    _ <- if (original.receipt.next == first.record && original.receipt.payload.value == Attempt(first.binding, first.outcome))
      Consequence.unit else _conflict("repair first result differs from storage")
    adapter <- storage.bindMechanicalC(operation, repairFollowupCodec)
    saved <- adapter.loadRetainedC(_reference(identity(first.binding), "followup-intent"))(using core.executionContext)
    result <- saved match {
      case None => GoalPhaseNativeHistory.nextC(current, first.record).flatMap { next =>
        if (next.isEmpty) Consequence.success(None) else _conflict("repair history crossed absent follow-up intent")
      }
      case Some(record) => for {
        intent <- repairFollowupCodec.decode(repairFollowupCodec.encode(record.receipt.payload.value)).fold(_conflict, Consequence.success)
        _ <- if (intent.phase == "intent" && intent.first == first.binding && first.outcome.contains(intent.firstOutcome))
          Consequence.unit else _conflict("repair follow-up intent crosses first result")
        intended <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, first.record, record.receipt.next,
          _reference(identity(first.binding), "followup-intent").identity)
        following <- GoalPhaseNativeHistory.nextC(current, intended)
        completed <- adapter.loadRetainedC(_reference(identity(first.binding), "followup-result"))(using core.executionContext)
        value <- completed match {
          case None if following.isEmpty => Consequence.success(Some(RetainedRepairFollowup(intended, intent)))
          case None => _conflict("repair history crossed unfinished follow-up intent")
          case Some(savedResult) => for {
            result <- repairFollowupCodec.decode(repairFollowupCodec.encode(savedResult.receipt.payload.value)).fold(_conflict, Consequence.success)
            _ <- if (result.phase == "result" && result.first == intent.first && result.firstOutcome == intent.firstOutcome &&
              result.second == intent.second && result.editEvidenceSha256 == intent.editEvidenceSha256 &&
              result.verifiedDailyTerra == intent.verifiedDailyTerra) Consequence.unit else _conflict("repair follow-up result crosses intent")
            actual <- GoalPhaseSourceHistoryRecovery._adjacent_c(current, intended, savedResult.receipt.next,
              _reference(identity(first.binding), "followup-result").identity)
          } yield Some(RetainedRepairFollowup(actual, result))
        }
      } yield value
    }
  } yield result

  private val _task_kinds = Map("repository-review" -> "independent-review", "phase-review" -> "independent-review",
    "repository-repair" -> "program-repair", "phase-repair" -> "program-repair")
  private val _skip_reasons = Set("bounded-runner-unavailable", "incomplete-context", "package-size-limit",
    "unsupported-work-shape", "scope-unavailable", "independence-unavailable", "followup-not-required", "followup-evidence-unavailable", "followup-first-usage-unavailable", "followup-input-limit-exceeded") ++ _range_refusals
  private val _refusal_reasons = Set("no-verified-candidate", "known-exhausted", "provider-declined", "provider-budget-blocked",
    "core-repair-work-order-refused-before-send")
  private val _no_usable_answer = WorkflowAiDispatch.Disposition.NoUsableAnswer.wire
  /** The request ended without a result, and the reason is the disposition that the producer gave. */
  private val _ended_reasons = Set(_no_usable_answer, WorkflowAiDispatch.Disposition.EvaluationFailed.wire,
    WorkflowAiDispatch.Disposition.RoutePreparationFailed.wire)
  private val _unusable_reasons = Set("provider-terminal-failure", "unsupported-provider-result", "provider-context-incomplete") ++ _ended_reasons
  private val _uncertain_reasons = Set("provider-result-unbound", "provider-result-unconfirmed")
  private val _configuration_error = "provider-preflight-configuration-error"
  private val _preparation_not_dispatched = "provider-preparation-not-dispatched"

  private def _repair_preparation_scope(binding: Binding): Boolean =
    binding.kind == "phase-repair" && binding.requestSuffix.isEmpty

  private def _proved_preparation_no_send(outcome: Outcome): Boolean =
    outcome.result.isEmpty && outcome.evidence.exists { evidence =>
      evidence.hcursor.get[Vector[Json]]("conclusionCauses").exists { causes =>
        evidence == Json.obj("conclusionCauses" -> Json.fromValues(causes)) &&
          causes.forall(cause => cause.hcursor.get[String]("code").exists(code =>
            WorkflowAiDispatch._conclusion_codes(code) && cause == Json.obj("code" -> Json.fromString(code)))) &&
          WorkflowAiDispatch.preparationCodesNotDispatched(causes.flatMap(_.hcursor.get[String]("code").toOption))
      }
    }

  private def _dispatch_failure(binding: Binding, conclusion: Conclusion): Outcome =
    Option.when(binding.kind == "phase-repair")(WorkflowAiDispatch.configurationPreflight(conclusion)).flatten
      .map(value => Outcome("configuration-error", _configuration_error, Some(value.asJson)))
      .getOrElse {
        val evidence = Some(WorkflowAiDispatch.conclusionEvidence(conclusion))
        if (!WorkflowAiDispatch.preparationNotDispatched(conclusion) || binding.kind != "phase-repair")
          Outcome("uncertain", "provider-result-unconfirmed", evidence)
        else if (_repair_preparation_scope(binding)) Outcome("not-dispatched", _preparation_not_dispatched, evidence)
        else Outcome("not-dispatched", "no-verified-candidate", evidence)
      }

  def repairPreparationNotDispatched(retained: Retained): Boolean =
    _repair_preparation_scope(retained.binding) && retained.outcome.exists { outcome =>
      ((outcome.status == "not-dispatched" && outcome.reason == _preparation_not_dispatched) ||
        (outcome.status == "uncertain" && outcome.reason == "provider-result-unconfirmed")) &&
        _proved_preparation_no_send(outcome)
    }

  private def _configuration(outcome: Outcome): Option[WorkflowAiDispatch.ConfigurationPreflight] =
    if (outcome.status != "configuration-error" || outcome.reason != _configuration_error || outcome.result.nonEmpty) None
    else outcome.evidence.flatMap(facts => facts.as[WorkflowAiDispatch.ConfigurationPreflight].toOption
      .filter(value => value.valid && value.asJson == facts))

  def configurationStopC(retained: Retained): Consequence[Unit] =
    retained.outcome.flatMap(_configuration).fold(Consequence.unit) { value =>
      val setting = value.property.fold("")(key => s", property=$key")
      Consequence.Failure(value.conclusion(s"GoalPhase repair provider configuration error " +
        s"(stage=${value.stage}$setting, attempt=${identity(retained.binding)}, dispatch effect=${value.dispatchEffect})."))
    }

  private val _codec: WorkflowResultJsonV1.PayloadCodec[Attempt] = new WorkflowResultJsonV1.PayloadCodec[Attempt] {
    val typeIdentity = "NativeIncludedWorkAttempt"
    def encode(value: Attempt): Json = Json.obj("schemaVersion" -> Json.fromString("sm-workflow.native-included-work-attempt.v1"),
      "payload" -> value.asJson)
    def decode(value: Json): Either[String, Attempt] = for {
      attempt <- value.hcursor.get[Attempt]("payload").left.map(_.message)
      _ <- Either.cond(encode(attempt) == value && _valid_binding(attempt.binding) && !attempt.binding.requestSuffix.exists(_claude_slot) && attempt.outcome.forall(outcome =>
        _valid_outcome(attempt.binding, outcome) && (outcome.status != "caller-execution" || _generic_caller(attempt.binding, outcome)) &&
          (outcome.status != "returned" || GoalPhaseCoreRepair.applies(attempt.binding) || _phase_receipt(attempt.binding, outcome) || attempt.binding.decision.forall(decision =>
          outcome.evidence.flatMap(_.hcursor.get[String]("ai.execution.model").toOption).contains(decision.model)))),
        (), "invalid native included work attempt")
    } yield attempt
  }

  private def _valid_binding(binding: Binding): Boolean =
    binding.sourceRevision > 0 && binding.sourceRevision <= Long.MaxValue - 2 && _task_kinds.contains(binding.kind) &&
      Vector(binding.session, binding.continuation, binding.candidate).forall(_text) && binding.input != null &&
      GoalPhaseCoreRepair.directBindingValid(binding) &&
      binding.requestSuffix != null && binding.requestSuffix.forall(suffix => binding.kind == "phase-repair" &&
        (suffix == "followup-1" || _claude_slot(suffix) && _claude_slot_in_material(binding, suffix) || _daily_slot(suffix) ||
          (2 to GoalPhaseNativeProgramRepair.maximumUnits).exists(n => suffix == s"repair-unit-$n"))) &&
      binding.decision != null && binding.decision.forall(d => WorkflowAiDispatch.decisionValid(
        GoalPhaseDispatchPolicy.Capture(GoalPhaseDispatchPolicy.revision, d.role, GoalPhaseDispatchPolicy.chain(d.role),
          "DELEGATED", None, GoalPhaseDispatchPolicy.defaultEdges), d)) &&
      WorkflowMechanicalTransition.keyC(_reference(identity(binding), "result")).isSuccess

  private def _daily_slot(suffix: String): Boolean =
    (1 to GoalPhaseNativeProgramRepair.maximumUnits).exists(n => suffix == s"repair-daily-$n")

  private def _uses_prepaid(binding: Binding): Boolean =
    binding.kind == "phase-repair" && GoalPhaseNativeProgramRepair.usesPrepaidRouting(binding.input)

  private def _prepaid_work(work: WorkflowAiDispatch.GenericWork): Boolean =
    work.phaseRoutingCapability.contains(WorkflowAiDispatch.phaseRoutingCapability) &&
      !work.verifiedFreeOnly && work.caller.isEmpty

  private def _claude_slot(suffix: String): Boolean = suffix == "repair-claude-1" ||
    (1 to GoalPhaseNativeProgramRepair.maximumUnits).exists(n => suffix == s"repair-claude-group-$n")

  private def _claude_slot_in_material(binding: Binding, suffix: String): Boolean =
    suffix == "repair-claude-1" || {
      val version = binding.input.hcursor.get[Option[Int]]("followupSlotsVersion").toOption.flatten
      GoalPhaseNativeProgramRepair.hasGroupedClaude(version) &&
        GoalPhaseNativeProgramRepair.groupCount(version).exists(count =>
          (1 to count).exists(n => suffix == s"repair-claude-group-$n"))
    }

  private def _valid_outcome(binding: Binding, outcome: Outcome): Boolean = outcome.evidence.forall(_.isObject) &&
    (if (GoalPhaseCoreRepair.applies(binding)) outcome.answered.isEmpty && outcome.earlier.isEmpty else _sends_valid(binding, outcome)) &&
    (!GoalPhaseCoreRepair.usesDirectEdit(binding) || Set("not-dispatched", "returned", "uncertain")(outcome.status)) &&
    (outcome.status match {
    case "not-dispatched" if outcome.reason == _preparation_not_dispatched =>
      _repair_preparation_scope(binding) && _proved_preparation_no_send(outcome)
    case "not-dispatched" => (_skip_reasons(outcome.reason) || _refusal_reasons(outcome.reason)) && outcome.result.isEmpty
    case "returned" if GoalPhaseCoreRepair.usesDirectEdit(binding) =>
      GoalPhaseCoreRepair.directEdit(binding, outcome).nonEmpty
    case "returned" => outcome.reason == "included-provider-result" && outcome.result.exists(_.isObject) &&
      (if (GoalPhaseCoreRepair.applies(binding)) GoalPhaseCoreRepair.receiptValid(binding, outcome)
       else if (binding.requestSuffix.exists(_daily_slot)) _included_receipt(binding, outcome)
       else _included_receipt(binding, outcome) || _phase_receipt(binding, outcome))
    case "returned-unusable" if outcome.reason == "provider-execution-uncertain" =>
      GoalPhaseCoreRepair.terminalUncertaintyValid(binding, outcome)
    case "returned-unusable" => _unusable_reasons(outcome.reason) &&
      (outcome.result.isEmpty || (outcome.reason == "provider-context-incomplete" &&
        outcome.result.exists(missingEvidence(binding, _).nonEmpty))) &&
      (outcome.reason == "provider-terminal-failure" || (if (GoalPhaseCoreRepair.applies(binding))
        GoalPhaseCoreRepair.receiptValid(binding, outcome)
      else _ended_reasons(outcome.reason) && _ended(binding, outcome) || _included_receipt(binding, outcome) || _phase_receipt(binding, outcome)))
    case "timed-out" => outcome.reason == "provider-timeout" && outcome.result.isEmpty &&
      outcome.evidence.exists(WorkflowAiDispatch.providerTimeout(_, answeringIdentity(binding, outcome), binding.continuation,
        terminalOnly = _uses_prepaid(binding)).nonEmpty)
    case "uncertain" => _uncertain_reasons(outcome.reason) && outcome.result.isEmpty
    case "configuration-error" => binding.kind == "phase-repair" && _configuration(outcome).nonEmpty
    case "caller-execution" => !GoalPhaseCoreRepair.applies(binding) && _text(outcome.reason) && outcome.result.isEmpty && outcome.evidence.nonEmpty
    case _ => false
  })

  private def _ended(binding: Binding, outcome: Outcome): Boolean = outcome.evidence.exists { facts =>
    val cursor = facts.hcursor
    cursor.get[String]("ai.task.contract").contains("textus-ai.generic-dispatch.v1") &&
      cursor.get[String]("ai.task.id").contains(answeringIdentity(binding, outcome)) &&
      cursor.get[String]("ai.task.disposition").contains(outcome.reason) &&
      (outcome.reason != _no_usable_answer || WorkflowAiDispatch.refusedAnswers(facts).nonEmpty)
  }

  private def _generic_caller(binding: Binding, outcome: Outcome): Boolean = outcome.evidence.exists { facts =>
    val cursor = facts.hcursor
    cursor.get[String]("ai.task.contract").contains("textus-ai.generic-dispatch.v1") &&
      cursor.get[String]("ai.task.id").contains(answeringIdentity(binding, outcome)) &&
      cursor.get[String]("ai.task.disposition").contains("caller-execution") &&
      cursor.get[String]("ai.task.reason").contains(outcome.reason) &&
      cursor.get[String]("ai.task.caller_model").toOption.exists(_text) &&
      cursor.get[String]("ai.task.caller_effort").toOption.exists(_text) &&
      cursor.get[Option[String]]("ai.task.api_disposition").toOption.flatten.forall(
        Set("api-declined", "api-failed", "api-uncertain")) &&
      ((cursor.get[Option[String]]("ai.task.api_disposition").toOption.flatten,
        cursor.get[Option[String]]("ai.task.api_result").toOption.flatten) match {
      case (None, None) => true
      case (Some(disposition), Some(raw)) =>
        io.circe.parser.parse(raw).toOption.exists { value =>
          val result = value.hcursor
          result.get[String]("schema_version").contains("textus-ai.api-observation.v1") &&
            result.get[String]("request_id").contains(answeringIdentity(binding, outcome)) &&
            result.get[String]("work_identity").contains(binding.continuation) &&
            result.get[String]("result_identity").contains("GoalPhaseWorkResult") &&
            result.get[String]("disposition").contains(disposition) &&
            result.get[String]("reason").contains(outcome.reason)
        }
      case _ => false
      })
  }

  private def _outcome(value: WorkflowAiDispatch.GenericOutcome, work: WorkflowAiDispatch.GenericWork, binding: Binding,
    retainRejected: RejectionCapture): Outcome = {
    val requested = work.scope.identity
    val facts = _facts(value)
    val evidence = Some(facts)
    val version = binding.input.hcursor.get[Int]("followupSlotsVersion").toOption
    val prepaid = _uses_prepaid(binding)
    val unresolved = WorkflowAiDispatch.unresolvedApi(value)
    // A route that timed out before another route answered or was refused does not decide the outcome.
    if (value.disposition == WorkflowAiDispatch.Disposition.NoUsableAnswer) {
      val reference = WorkflowAiDispatch.refusedAnswers(value).lastOption.map(last => retainRejected(binding, last.reason, last.answer))
      return Outcome("returned-unusable", value.disposition.wire, Some(facts.mapObject(fields =>
        reference.fold(fields)(WorkflowRejectedProviderRecord.mark(fields, _)))))
    }
    if (_ended_reasons(value.disposition.wire)) return Outcome("returned-unusable", value.disposition.wire, evidence)
    if (prepaid && unresolved) return Outcome("uncertain", "provider-result-unconfirmed", evidence)
    if (binding.kind == "phase-repair" && !value.disposition.answered &&
        WorkflowAiDispatch.providerTimeout(facts, requested, binding.continuation,
          terminalOnly = prepaid || GoalPhaseNativeProgramRepair.verifiedFree(version)).nonEmpty)
      return Outcome("timed-out", "provider-timeout", evidence)
    if (binding.kind == "phase-repair" &&
        (GoalPhaseNativeProgramRepair.groupCount(version).nonEmpty || version.exists(Set(3, 5, 6, 7))) && unresolved)
      return Outcome("uncertain", "provider-result-unconfirmed", evidence)
    if (binding.kind == "phase-repair" && value.disposition == WorkflowAiDispatch.Disposition.Unavailable) {
      val unavailable = if (prepaid) WorkflowAiDispatch.prepaidNoSend(value, requested, binding.continuation)
        else !GoalPhaseNativeProgramRepair.verifiedFree(version) ||
          value.reason.exists(reason => Set("no-verified-candidate", "known-exhausted")(reason.wire))
      if (!unavailable) return Outcome("uncertain", "provider-result-unconfirmed", evidence)
    }
    value.disposition match {
      case WorkflowAiDispatch.Disposition.CallerExecution => Outcome("caller-execution", value.reason.map(_.wire).getOrElse("missing reason"), evidence)
      case WorkflowAiDispatch.Disposition.ApiCompleted | WorkflowAiDispatch.Disposition.NeedsAdditionalContext =>
        val bound = Outcome("uncertain", "provider-result-unbound", evidence)
        if (!_included_receipt(binding, bound) && !value.metadata.contains("ai.task.route_attempts")) bound
        else _completed(value, binding, evidence, retainRejected)
      case WorkflowAiDispatch.Disposition.Unavailable | WorkflowAiDispatch.Disposition.ApiDeclined =>
        Outcome("not-dispatched", value.reason.map(_.wire).filter(Set("no-verified-candidate", "known-exhausted"))
          .getOrElse("provider-declined"), evidence)
      case WorkflowAiDispatch.Disposition.ApiFailed => Outcome("returned-unusable", "provider-terminal-failure", evidence)
      case _ => Outcome("uncertain", "provider-result-unconfirmed", evidence)
    }
  }

  private def _phase_receipt(binding: Binding, outcome: Outcome): Boolean = outcome.evidence.exists { evidence =>
    val metadata = evidence.asObject.toVector.flatMap(_.toVector).flatMap { case (key, value) => value.asString.map(key -> _) }.toMap
    WorkflowAiDispatch.phaseReceiptValid(metadata, answeringIdentity(binding, outcome), binding.continuation, metadata.get("ai.execution.model"))
  }

  /** The prepaid credit counts only for work that is bound to its route. */
  private def _included_receipt(binding: Binding, outcome: Outcome): Boolean = responseIdentity(outcome).nonEmpty && outcome.evidence.exists { facts =>
    val cursor = facts.hcursor
    cursor.get[String]("ai.execution.provider").toOption.contains("openai") &&
      cursor.get[String]("ai.execution.model").toOption.exists(_text) &&
      cursor.get[String]("ai.usage.reservation_basis").toOption.exists(Set("verified-daily-reservation",
        "verified-promotional-credit-reservation") ++ Option.when(_uses_prepaid(binding))("provider-prepaid-balance"))
  }

  private def _facts(value: WorkflowAiDispatch.GenericOutcome): Json = Json.obj(value.metadata.iterator.filterNot { case (key, _) =>
    key == "ai.provider.http.body" || key.startsWith("ai.provider.http.headers") ||
      key == WorkflowRejectedProviderRecord.referenceKey || key == WorkflowRejectedProviderRecord.unavailableKey
  }.map { case (key, entry) => key -> Json.fromString(entry) }.toVector*)

  private def _completed(value: WorkflowAiDispatch.GenericOutcome, binding: Binding, evidence: Option[Json],
    retainRejected: RejectionCapture): Outcome = WorkflowRejectedProviderRecord.snapshot(value.record) match {
    case Some(result) if _asks_for_context(result) =>
      contextIncomplete(binding, result, evidence, retainRejected)
    case Some(result) => Outcome("returned", "included-provider-result", evidence, Some(result))
    case None => Outcome("returned-unusable", "unsupported-provider-result", evidence)
  }

  final case class MissingRange(path: String, firstLine: Int, lastLine: Int)
  /** `readOnly` lines are of files that the repair does not own. They give no permission to edit. */
  final case class MissingEvidence(reason: String, ranges: Vector[MissingRange], readOnly: Vector[MissingRange] = Vector.empty)

  /** The evidence that the issued request offered by id, each with its place in the candidate. */
  private[admission] def offeredEvidence(binding: Binding): Map[String, Vector[MissingRange]] = (for {
    prompt <- binding.input.hcursor.get[String]("issuedPrompt").toOption
    packet <- prompt.linesIterator.toVector.lastOption.flatMap(io.circe.parser.parse(_).toOption)
    check = packet.hcursor.downField("failedCheck")
    rows = Vector(check.downField("testEvidence"), check.downField("compilerCause").downField("evidence"))
      .flatMap(_.get[Vector[Json]]("available").toOption).flatten
  } yield rows.flatMap(row => for {
    id <- row.hcursor.get[String]("id").toOption
    path <- row.hcursor.get[String]("path").toOption
    lines <- row.hcursor.get[Vector[(Int, Int)]]("lines").toOption
  } yield id -> lines.map((first, last) => MissingRange(path, first, last))).toMap).getOrElse(Map.empty)

  /** Lines that are named twice are supplied once. */
  private def _joined(ranges: Vector[MissingRange]): Vector[MissingRange] = ranges.sortBy(r => (r.path, r.firstLine, r.lastLine))
    .foldLeft(Vector.empty[MissingRange]) { (kept, range) => kept.lastOption match {
      case Some(last) if last.path == range.path && range.firstLine <= last.lastLine + 1 =>
        kept.init :+ last.copy(lastLine = math.max(last.lastLine, range.lastLine))
      case _ => kept :+ range
    } }

  /** Validate against retained source, not a provider-supplied path inventory. */
  def missingEvidence(binding: Binding, result: Json): Option[MissingEvidence] = for {
    _ <- Option.when(binding.kind == "phase-repair")(())
    if binding.input.hcursor.get[String]("tree").toOption.contains(binding.candidate)
    if result.noSpaces.getBytes(UTF_8).length <= 16384
    _ <- result.asObject.filter(obj => obj.keys.toSet.subsetOf(Set("outcome", "summary", "files", "issues", "acceptance", "missingEvidence")))
    if result.hcursor.get[String]("outcome").toOption.contains("insufficient-context")
    request <- result.hcursor.downField("missingEvidence").focus
    fields <- request.asObject.filter(o => (o.keys.toSet - "evidence") == Set("candidate", "continuation", "reason", "ranges"))
    ids <- fields("evidence").filterNot(_.isNull).fold(Option(Vector.empty[String]))(_.as[Vector[String]].toOption)
    offered = offeredEvidence(binding)
    if ids.distinct == ids && ids.size <= 20 && ids.forall(offered.contains)
    if fields("candidate").flatMap(_.asString).contains(binding.candidate)
    if fields("continuation").flatMap(_.asString).contains(binding.continuation)
    reason <- fields("reason").flatMap(_.asString).filter(s => _text(s) && s.length <= 1024)
    files <- binding.input.hcursor.get[Vector[Json]]("files").toOption
    sources <- files.foldLeft(Option(Map.empty[String, String])) { (acc, file) => for {
      prior <- acc
      path <- file.hcursor.get[String]("path").toOption.filter(_text)
      text <- file.hcursor.get[String]("text").toOption
      if !prior.contains(path)
    } yield prior.updated(path, text) }
    values <- fields("ranges").flatMap(_.asArray).filter(v => (v.nonEmpty || ids.nonEmpty) && v.size <= 10)
    ranges <- values.foldLeft(Option(Vector.empty[MissingRange])) { (acc, value) => for {
      prior <- acc
      obj <- value.asObject.filter(_.keys.toSet == Set("path", "firstLine", "lastLine"))
      path <- obj("path").flatMap(_.asString)
      source <- sources.get(path)
      first <- obj("firstLine").flatMap(_.asNumber).flatMap(_.toInt)
      last <- obj("lastLine").flatMap(_.asNumber).flatMap(_.toInt)
      if first >= 1 && last >= first && last <= source.split("\\n", -1).length && last - first < 200
    } yield prior :+ MissingRange(path, first, last) }
    (named, readonly) = ids.flatMap(offered).partition(r => sources.contains(r.path))
    if named.forall(r => r.firstLine >= 1 && r.lastLine >= r.firstLine && r.lastLine <= sources(r.path).split("\\n", -1).length)
    owned = if (named.isEmpty) ranges else _joined(ranges ++ named)
    others = _joined(readonly)
    if ranges.distinct == ranges && (owned ++ others).map(r => r.lastLine - r.firstLine + 1).sum <= 500
  } yield MissingEvidence(reason, owned, others)

  private def _save_c(adapter: WorkflowManagedMechanicalTransition[Attempt], configuration: Configuration,
    core: ActionCall.Core, previous: InstanceRecord, attempt: Attempt, boundary: String): Consequence[InstanceRecord] = for {
    progression <- previous.currentProgression.filter(_ => previous.lifecycle == Lifecycle.Active && previous.suspension.isEmpty)
      .map(Consequence.success).getOrElse(_conflict("provider attempt requires an active unsuspended frontier"))
    _ <- _codec.decode(_codec.encode(attempt)).fold(_conflict, _ => Consequence.unit)
    reference = _reference(identity(attempt.binding), boundary)
    entry = GoalPhaseNativeRun.history(previous, progression.value, reference.identity)
    expected <- previous.appendC(previous.revision, entry)
    pure = ConsequenceT.pure[[X] =>> org.goldenport.cncf.Program[UnitOfWorkOp, X], Unit](())
    saved <- adapter.executeC(WorkflowMechanicalTransition.Intent(configuration, reference, previous, previous.revision,
      entry, TypedValue(_codec.typeIdentity, attempt)), pure)(using core.executionContext)
    _ <- if (saved.receipt.current == previous && saved.receipt.next == expected && saved.receipt.payload.value == attempt)
      Consequence.unit else _conflict("provider checkpoint did not retain the exact native transition")
  } yield saved.receipt.next

  private def _identity(session: String, kind: String, continuation: String): String =
    "native-included-work:" + URLEncoder.encode(session, UTF_8) + ":" + kind + ":" + URLEncoder.encode(continuation, UTF_8)

  private def _reference(attempt: String, boundary: String): WorkflowMechanicalTransition.Reference =
    WorkflowMechanicalTransition.Reference(attempt + ":" + boundary, "1")

  private def _text(value: String): Boolean =
    Option(value).exists(text => text.nonEmpty && text.length <= 4096 && text.trim == text && !text.exists(_.isControl))

  private def _conflict[A](reason: String): Consequence[A] = Consequence.stateConflict("Native included work: " + reason)
}
